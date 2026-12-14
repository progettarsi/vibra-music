/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.ui.utils

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.core.net.toUri
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.playback.ExoDownloadService
import moe.rukamori.archivetune.utils.isLocalMediaId

@Immutable
sealed interface HeaderDownloadState {
    data object None : HeaderDownloadState

    data object Completed : HeaderDownloadState

    @Immutable
    data class Partial(
        val progress: Float,
        val paused: Boolean,
    ) : HeaderDownloadState
}

@Immutable
data class HeaderDownloadItem(
    val id: String,
    val title: String,
)

fun headerDownloadState(
    songIds: List<String>,
    downloads: Map<String, Download>,
): HeaderDownloadState {
    val distinctSongIds = songIds.filterNot { it.isLocalMediaId() }.distinct()
    if (distinctSongIds.isEmpty()) return HeaderDownloadState.None

    var completedCount = 0
    var progressTotal = 0f
    var hasRunningDownload = false
    var hasPausedDownload = false

    distinctSongIds.forEach { songId ->
        val download = downloads[songId]
        when (download?.state) {
            Download.STATE_COMPLETED -> {
                completedCount++
                progressTotal += 1f
            }

            Download.STATE_QUEUED,
            Download.STATE_DOWNLOADING,
            Download.STATE_RESTARTING,
            -> {
                val progress =
                    download.percentDownloaded
                        .takeIf { it >= 0f }
                        ?.div(100f)
                        ?: 0f
                progressTotal += progress.coerceIn(0f, 1f)
                hasRunningDownload = true
            }

            Download.STATE_STOPPED -> {
                if (download.stopReason != DOWNLOAD_STOP_REASON_NONE) {
                    val progress =
                        download.percentDownloaded
                            .takeIf { it >= 0f }
                            ?.div(100f)
                            ?: 0f
                    progressTotal += progress.coerceIn(0f, 1f)
                    hasPausedDownload =
                        hasPausedDownload || download.stopReason == COLLECTION_PAUSE_STOP_REASON
                }
            }
        }
    }

    val distinctCount = distinctSongIds.size
    return when {
        completedCount == distinctCount -> {
            HeaderDownloadState.Completed
        }

        hasRunningDownload || hasPausedDownload -> {
            HeaderDownloadState.Partial(
                progress = (progressTotal / distinctCount).coerceIn(0f, 1f),
                paused = hasPausedDownload && !hasRunningDownload,
            )
        }

        else -> {
            HeaderDownloadState.None
        }
    }
}

private val bulkDownloadEnqueueScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

fun sendAddMissingDownloads(
    context: Context,
    songs: List<HeaderDownloadItem>,
    downloads: Map<String, Download>,
) {
    val missing =
        songs
            .distinctBy { it.id }
            .filter { item -> !item.id.isLocalMediaId() && downloads[item.id]?.state.shouldRequestDownload() }
    if (missing.isEmpty()) return
    val appContext = context.applicationContext
    if (missing.size <= BULK_SYNC_DISPATCH_LIMIT) {
        missing.forEach { item -> dispatchAddDownload(appContext, item) }
        return
    }
    // Dispatch large playlist downloads off the Main Thread in paced chunks to avoid IPC/ANR spikes.
    bulkDownloadEnqueueScope.launch {
        missing.chunked(BULK_ENQUEUE_CHUNK_SIZE).forEachIndexed { chunkIndex, chunk ->
            chunk.forEach { item -> dispatchAddDownload(appContext, item) }
            if (chunkIndex > 0) delay(BULK_ENQUEUE_CHUNK_DELAY_MS)
        }
    }
}

private fun dispatchAddDownload(
    context: Context,
    item: HeaderDownloadItem,
) {
    val downloadRequest =
        DownloadRequest
            .Builder(item.id, item.id.toUri())
            .setCustomCacheKey(item.id)
            .setData(item.title.toByteArray())
            .build()
    DownloadService.sendAddDownload(
        context,
        ExoDownloadService::class.java,
        downloadRequest,
        false,
    )
}

fun sendRemoveDownloads(
    context: Context,
    songIds: List<String>,
    downloads: Map<String, Download>? = null,
) {
    val idsToRemove = if (downloads != null) {
        songIds.distinct().filter { id ->
            val download = downloads[id]
            download != null && download.state != Download.STATE_COMPLETED
        }
    } else {
        songIds.distinct()
    }
    idsToRemove.filterNot { it.isLocalMediaId() }.forEach { songId ->
        DownloadService.sendRemoveDownload(
            context,
            ExoDownloadService::class.java,
            songId,
            false,
        )
    }
}

private fun Int?.shouldRequestDownload(): Boolean =
    when (this) {
        Download.STATE_COMPLETED,
        Download.STATE_QUEUED,
        Download.STATE_DOWNLOADING,
        Download.STATE_RESTARTING,
        -> false

        else -> true
    }

private const val DOWNLOAD_STOP_REASON_NONE = 0
private const val COLLECTION_PAUSE_STOP_REASON = 1
private const val BULK_SYNC_DISPATCH_LIMIT = 10
private const val BULK_ENQUEUE_CHUNK_SIZE = 20
private const val BULK_ENQUEUE_CHUNK_DELAY_MS = 40L
