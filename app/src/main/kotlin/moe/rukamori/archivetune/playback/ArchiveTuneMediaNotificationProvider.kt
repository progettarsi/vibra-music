/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.annotation.DrawableRes
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import com.google.common.collect.ImmutableList
import moe.rukamori.archivetune.R
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

// Vibra: keep Media3 delete PendingIntents strictly in-memory behind a per-session secret token
// so exported MusicService never executes an attacker-supplied PendingIntent from Intent extras.
internal class MediaNotificationDeleteIntentStore<T : Any>(
    sessionToken: String = generateSessionToken(),
) {
    private val expectedTokenBytes: ByteArray = sessionToken.toByteArray(Charsets.UTF_8)
    private val pendingDeleteIntents = ConcurrentHashMap<Int, T>()

    internal val token: String = sessionToken

    fun register(
        notificationId: Int,
        deleteIntent: T,
    ): String {
        pendingDeleteIntents[notificationId] = deleteIntent
        return token
    }

    fun consume(
        notificationId: Int,
        providedToken: String?,
    ): T? {
        if (providedToken.isNullOrEmpty()) return null
        val providedBytes = providedToken.toByteArray(Charsets.UTF_8)
        if (!MessageDigest.isEqual(expectedTokenBytes, providedBytes)) {
            return null
        }
        return pendingDeleteIntents.remove(notificationId)
    }

    fun clear() {
        pendingDeleteIntents.clear()
    }

    companion object {
        private const val TOKEN_BYTES = 32
        private val secureRandom = SecureRandom()

        fun generateSessionToken(): String {
            val bytes = ByteArray(TOKEN_BYTES)
            secureRandom.nextBytes(bytes)
            val hex = StringBuilder(TOKEN_BYTES * 2)
            for (b in bytes) {
                val v = b.toInt() and 0xFF
                hex.append(HEX_CHARS[v ushr 4])
                hex.append(HEX_CHARS[v and 0x0F])
            }
            return hex.toString()
        }

        private const val HEX_CHARS = "0123456789abcdef"
    }
}

@UnstableApi
class ArchiveTuneMediaNotificationProvider(
    private val context: Context,
    @DrawableRes smallIconResId: Int,
) : MediaNotification.Provider {
    private val delegate =
        DefaultMediaNotificationProvider(
            context,
            { MusicService.NOTIFICATION_ID },
            MusicService.CHANNEL_ID,
            R.string.music_player,
        ).apply {
            setSmallIcon(smallIconResId)
        }

    // Vibra: session-scoped in-memory store for Media3 delete PendingIntents.
    private val deleteIntentStore = MediaNotificationDeleteIntentStore<PendingIntent>()

    @Volatile
    var latestNotification: MediaNotification? = null
        private set

    fun clearLatestNotification() {
        latestNotification = null
        deleteIntentStore.clear()
    }

    // Vibra: validate the session token and atomically consume the stored Media3 delete PendingIntent.
    fun consumeDeleteIntent(
        notificationId: Int,
        token: String?,
    ): PendingIntent? = deleteIntentStore.consume(notificationId, token)

    override fun createNotification(
        mediaSession: MediaSession,
        mediaButtonPreferences: ImmutableList<CommandButton>,
        actionFactory: MediaNotification.ActionFactory,
        onNotificationChangedCallback: MediaNotification.Provider.Callback,
    ): MediaNotification =
        decorate(
            delegate.createNotification(
                mediaSession,
                mediaButtonPreferences,
                actionFactory,
            ) { updatedNotification ->
                onNotificationChangedCallback.onNotificationChanged(decorate(updatedNotification))
            },
        )

    override fun handleCustomCommand(
        session: MediaSession,
        action: String,
        extras: Bundle,
    ): Boolean = delegate.handleCustomCommand(session, action, extras)

    override fun getNotificationChannelInfo(): MediaNotification.Provider.NotificationChannelInfo = delegate.notificationChannelInfo

    private fun decorate(mediaNotification: MediaNotification): MediaNotification {
        val notification = mediaNotification.notification
        notification.deleteIntent?.let { originalDeleteIntent ->
            // Vibra: store originalDeleteIntent in memory and pass only an opaque per-session token.
            val token = deleteIntentStore.register(mediaNotification.notificationId, originalDeleteIntent)
            notification.deleteIntent =
                PendingIntent.getService(
                    context,
                    mediaNotification.notificationId,
                    Intent(context, MusicService::class.java).apply {
                        action = MusicService.ACTION_MEDIA_NOTIFICATION_DISMISSED
                        putExtra(
                            MusicService.EXTRA_MEDIA_NOTIFICATION_DISMISS_TOKEN,
                            token,
                        )
                        putExtra(
                            MusicService.EXTRA_MEDIA_NOTIFICATION_ID,
                            mediaNotification.notificationId,
                        )
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
        }
        latestNotification = mediaNotification
        return mediaNotification
    }
}
