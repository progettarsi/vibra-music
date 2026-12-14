/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.playback

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import androidx.media3.common.C
import androidx.media3.common.util.NotificationUtil
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.PlatformScheduler
import androidx.media3.exoplayer.scheduler.Scheduler
import dagger.hilt.android.AndroidEntryPoint
import moe.rukamori.archivetune.R
import javax.inject.Inject

@AndroidEntryPoint
class ExoDownloadService :
    DownloadService(
        NOTIFICATION_ID,
        1000L,
        CHANNEL_ID,
        R.string.downloading,
        0,
    ) {
    @Inject
    lateinit var downloadUtil: DownloadUtil

    private data class ForegroundNotificationSignature(
        val activeCount: Int,
        val totalCount: Int,
        val totalPercentage: Int,
        val hasKnownProgress: Boolean,
        val contentText: String,
    )

    @Volatile
    private var lastNotificationSignature: ForegroundNotificationSignature? = null

    @Volatile
    private var lastNotification: Notification? = null

    @Volatile
    private var lastNotificationBuildMs: Long = 0L

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        if (intent?.action == REMOVE_ALL_PENDING_DOWNLOADS) {
            downloadManager.currentDownloads.forEach { download ->
                downloadManager.removeDownload(download.request.id)
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun getDownloadManager() = downloadUtil.downloadManager

    override fun getScheduler(): Scheduler = PlatformScheduler(this, JOB_ID)

    override fun getForegroundNotification(
        downloads: MutableList<Download>,
        notMetRequirements: Int,
    ): Notification {
        val activeDownloads = downloads.filter { it.state != Download.STATE_REMOVING }
        val totalPercentage =
            activeDownloads
                .sumOf { download ->
                    if (download.getPercentDownloaded() != C.PERCENTAGE_UNSET.toFloat()) {
                        download.getPercentDownloaded().toDouble()
                    } else {
                        0.0
                    }
                }.toInt()
        val hasKnownProgress = activeDownloads.any { it.getPercentDownloaded() != C.PERCENTAGE_UNSET.toFloat() }
        val contentText =
            if (downloads.size == 1) {
                Util.fromUtf8Bytes(downloads[0].request.data)
            } else {
                resources.getQuantityString(R.plurals.n_song, downloads.size, downloads.size)
            }
        val signature =
            ForegroundNotificationSignature(
                activeCount = activeDownloads.size,
                totalCount = downloads.size,
                totalPercentage = totalPercentage,
                hasKnownProgress = hasKnownProgress,
                contentText = contentText,
            )
        val nowMs = android.os.SystemClock.elapsedRealtime()
        val cached = lastNotification
        if (cached != null && (signature == lastNotificationSignature || nowMs - lastNotificationBuildMs < NOTIFICATION_THROTTLE_MS)) {
            return cached
        }
        val built =
            Notification
                .Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_solar_download)
                .setContentTitle(getString(R.string.downloading))
                .setContentText(contentText)
                .setProgress(
                    100 * activeDownloads.size,
                    totalPercentage,
                    !hasKnownProgress && activeDownloads.isNotEmpty(),
                ).setOngoing(true)
                .setShowWhen(false)
                .addAction(
                    Notification.Action
                        .Builder(
                            Icon.createWithResource(this, R.drawable.ic_solar_close),
                            getString(android.R.string.cancel),
                            PendingIntent.getService(
                                this,
                                0,
                                Intent(this, ExoDownloadService::class.java).setAction(REMOVE_ALL_PENDING_DOWNLOADS),
                                PendingIntent.FLAG_IMMUTABLE,
                            ),
                        ).build(),
                ).build()
        lastNotificationSignature = signature
        lastNotification = built
        lastNotificationBuildMs = nowMs
        return built
    }

    /**
     * This helper will outlive the lifespan of a single instance of [ExoDownloadService]
     */
    class TerminalStateNotificationHelper(
        private val context: Context,
        private val notificationHelper: DownloadNotificationHelper,
        private var nextNotificationId: Int,
    ) : DownloadManager.Listener {
        override fun onDownloadChanged(
            downloadManager: DownloadManager,
            download: Download,
            finalException: Exception?,
        ) {
            if (download.state == Download.STATE_FAILED) {
                val notification =
                    notificationHelper.buildDownloadFailedNotification(
                        context,
                        R.drawable.ic_solar_danger_triangle_bold,
                        null,
                        Util.fromUtf8Bytes(download.request.data),
                    )
                NotificationUtil.setNotification(context, nextNotificationId++, notification)
            }
        }
    }

    companion object {
        const val CHANNEL_ID = "download"
        const val NOTIFICATION_ID = 1
        const val JOB_ID = 1
        const val REMOVE_ALL_PENDING_DOWNLOADS = "REMOVE_ALL_PENDING_DOWNLOADS"
        private const val NOTIFICATION_THROTTLE_MS = 750L
    }
}
