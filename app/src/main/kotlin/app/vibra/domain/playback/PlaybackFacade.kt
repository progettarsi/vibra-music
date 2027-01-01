/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.domain.playback

import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import app.vibra.playback.PlaybackAttempt
import app.vibra.playback.QueueEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.playback.NeighbourMedia
import moe.rukamori.archivetune.playback.PlayerConnection
import moe.rukamori.archivetune.playback.QueueRemoval
import moe.rukamori.archivetune.playback.SleepTimer
import moe.rukamori.archivetune.playback.queues.Queue
import moe.rukamori.archivetune.ui.player.QueueDragInfo
import moe.rukamori.archivetune.ui.player.commitLogicalDrag

private val EmptyNeighbourMediaFlow: StateFlow<NeighbourMedia> =
    MutableStateFlow(NeighbourMedia()).asStateFlow()

/**
 * Domain contract that decouples the Vibra UI from the concrete engine [PlayerConnection]
 * and [moe.rukamori.archivetune.playback.MusicService].
 */
@Stable
interface PlaybackFacade {
    val isDisposed: Boolean
    val player: Player
    val activePlayerOrNull: Player?
        get() = if (isDisposed) null else player
    val sleepTimer: SleepTimer

    val mediaMetadata: StateFlow<MediaMetadata?>
    val resolvedMediaMetadata: StateFlow<MediaMetadata?>
    val isPlaying: StateFlow<Boolean>
    val playbackState: StateFlow<Int>
    val playbackAttempt: StateFlow<PlaybackAttempt>
    val playWhenReady: StateFlow<Boolean>
    val isResolvingOrBuffering: StateFlow<Boolean>
    val repeatMode: StateFlow<Int>
    val shuffleModeEnabled: StateFlow<Boolean>
    val canSkipPrevious: StateFlow<Boolean>
    val canSkipNext: StateFlow<Boolean>
    val queueTitle: StateFlow<String?>
    val queueRows: StateFlow<List<QueueEntry>>
    val neighbourMedia: StateFlow<NeighbourMedia>
        get() = EmptyNeighbourMediaFlow
    val currentWindowIndex: StateFlow<Int>
    val currentSong: Flow<Song?>
    val error: StateFlow<PlaybackException?>
    val activePlaybackQuality: StateFlow<app.vibra.playback.ActivePlaybackQualityState?>
    val autoDjTransition: StateFlow<AutoDjVisualTransition>
    val miniNowPlayingState: StateFlow<app.vibra.ui.player.MiniNowPlaying>?
        get() = null
    val nowPlayingState: StateFlow<app.vibra.ui.player.NowPlaying>?
        get() = null

    fun playQueue(queue: Queue)
    fun togglePlayPause()
    fun seekTo(positionMs: Long)
    fun seekToNext()
    fun seekToPrevious()
    fun skipBySwipe(forward: Boolean)
    fun toggleRepeatMode()
    fun setShuffleModeEnabled(enabled: Boolean)
    fun toggleLike()
    fun startRadioSeamlessly()
    fun startSleepTimer(minutes: Int)
    fun hasNextMediaItem(): Boolean
    fun retryPlayback()
    fun dismissPlaybackError()
    fun requestArtworkVideo(mediaId: String)

    fun seekToEntry(uid: Long)
    fun commitLogicalDrag(windows: List<QueueEntry>, drag: QueueDragInfo): Boolean
    fun removeQueueEntries(entries: List<QueueEntry>): QueueRemoval?
    fun restoreQueueItems(removal: QueueRemoval): Boolean
    fun discardQueueRemoval(removal: QueueRemoval)
    fun addToQueue(items: List<androidx.media3.common.MediaItem>, onInserted: (List<Long>) -> Unit = {})
    fun playNext(items: List<androidx.media3.common.MediaItem>, onInserted: (List<Long>) -> Unit = {})
    fun undoQueueInsertion(uids: List<Long>): Boolean
}

/** Adapter wrapping an active [PlayerConnection] as a [PlaybackFacade]. */
@Stable
class PlayerConnectionPlaybackFacade(
    val connection: PlayerConnection,
) : PlaybackFacade {
    override val isDisposed: Boolean
        get() = connection.isDisposed

    override val player: Player
        get() = connection.player

    override val activePlayerOrNull: Player?
        get() = connection.activePlayerOrNull

    override val sleepTimer: SleepTimer
        get() = connection.service.sleepTimer

    override val mediaMetadata: StateFlow<MediaMetadata?>
        get() = connection.mediaMetadata

    override val resolvedMediaMetadata: StateFlow<MediaMetadata?>
        get() = connection.resolvedMediaMetadata

    override val isPlaying: StateFlow<Boolean>
        get() = connection.isPlaying

    override val playbackState: StateFlow<Int>
        get() = connection.playbackState

    override val playbackAttempt: StateFlow<PlaybackAttempt>
        get() = connection.playbackAttempt

    override val playWhenReady: StateFlow<Boolean>
        get() = connection.playWhenReady

    override val isResolvingOrBuffering: StateFlow<Boolean>
        get() = connection.isResolvingOrBuffering

    override val repeatMode: StateFlow<Int>
        get() = connection.repeatMode

    override val shuffleModeEnabled: StateFlow<Boolean>
        get() = connection.shuffleModeEnabled

    override val canSkipPrevious: StateFlow<Boolean>
        get() = connection.canSkipPrevious

    override val canSkipNext: StateFlow<Boolean>
        get() = connection.canSkipNext

    override val queueTitle: StateFlow<String?>
        get() = connection.queueTitle

    override val queueRows: StateFlow<List<QueueEntry>>
        get() = connection.queueRows

    override val neighbourMedia: StateFlow<NeighbourMedia>
        get() = connection.neighbourMedia

    override val currentWindowIndex: StateFlow<Int>
        get() = connection.currentWindowIndex

    override val currentSong: Flow<Song?>
        get() = connection.currentSong

    override val error: StateFlow<PlaybackException?>
        get() = connection.error

    override val activePlaybackQuality: StateFlow<app.vibra.playback.ActivePlaybackQualityState?>
        get() = connection.activePlaybackQuality

    override val autoDjTransition: StateFlow<AutoDjVisualTransition>
        get() = connection.autoDjTransition

    override val miniNowPlayingState: StateFlow<app.vibra.ui.player.MiniNowPlaying>
        get() = connection.miniNowPlayingState

    override val nowPlayingState: StateFlow<app.vibra.ui.player.NowPlaying>
        get() = connection.nowPlayingState

    override fun playQueue(queue: Queue) {
        connection.playQueue(queue)
    }

    override fun togglePlayPause() {
        connection.togglePlayPause()
    }

    override fun seekTo(positionMs: Long) {
        connection.seekTo(positionMs)
    }

    override fun seekToNext() {
        connection.seekToNext()
    }

    override fun seekToPrevious() {
        connection.seekToPrevious()
    }

    override fun skipBySwipe(forward: Boolean) {
        connection.skipBySwipe(forward)
    }

    override fun toggleRepeatMode() {
        connection.toggleRepeatMode()
    }

    override fun setShuffleModeEnabled(enabled: Boolean) {
        connection.setShuffleModeEnabled(enabled)
    }

    override fun toggleLike() {
        connection.toggleLike()
    }

    override fun startRadioSeamlessly() {
        connection.startRadioSeamlessly()
    }

    override fun startSleepTimer(minutes: Int) {
        connection.startSleepTimer(minutes)
    }

    override fun hasNextMediaItem(): Boolean = connection.hasNextMediaItem()

    override fun retryPlayback() {
        connection.retryPlayback()
    }

    override fun dismissPlaybackError() {
        connection.dismissPlaybackError()
    }

    override fun requestArtworkVideo(mediaId: String) {
        if (!connection.isDisposed) {
            connection.service.requestArtworkVideo(mediaId)
        }
    }

    override fun seekToEntry(uid: Long) {
        connection.seekToEntry(uid)
    }

    override fun commitLogicalDrag(windows: List<QueueEntry>, drag: QueueDragInfo): Boolean =
        !connection.isDisposed && connection.commitLogicalDrag(windows, drag)

    override fun removeQueueEntries(entries: List<QueueEntry>): QueueRemoval? =
        connection.removeQueueEntries(entries)

    override fun restoreQueueItems(removal: QueueRemoval): Boolean =
        connection.restoreQueueItems(removal)

    override fun discardQueueRemoval(removal: QueueRemoval) {
        connection.discardQueueRemoval(removal)
    }

    override fun addToQueue(
        items: List<androidx.media3.common.MediaItem>,
        onInserted: (List<Long>) -> Unit,
    ) {
        connection.addToQueue(items, onInserted)
    }

    override fun playNext(
        items: List<androidx.media3.common.MediaItem>,
        onInserted: (List<Long>) -> Unit,
    ) {
        connection.playNext(items, onInserted)
    }

    override fun undoQueueInsertion(uids: List<Long>): Boolean {
        if (uids.isEmpty()) return false
        val targetSet = uids.toSet()
        val entries = connection.queueRows.value.filter { it.uid in targetSet }
        if (entries.isEmpty()) return false
        val removal = connection.removeQueueEntries(entries) ?: return false
        connection.discardQueueRemoval(removal)
        return true
    }

    override fun equals(other: Any?): Boolean =
        other is PlayerConnectionPlaybackFacade && other.connection === connection

    override fun hashCode(): Int = System.identityHashCode(connection)
}

val LocalPlaybackFacade = compositionLocalOf<PlaybackFacade?> { null }
