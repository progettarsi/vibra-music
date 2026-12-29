/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.C
import androidx.media3.common.Player
import app.vibra.domain.playback.PlaybackFacade
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import moe.rukamori.archivetune.models.MediaMetadata

/**
 * Immutable snapshot of what the player is doing, assembled from the playback domain facade
 * ([PlaybackFacade], backed by the Media3 session in MusicService).
 * The Vibra UI never keeps its own copy of playback state; it only renders this.
 *
 * Playback *position* is deliberately not part of this snapshot: it changes every frame
 * and is exposed separately by [rememberPlaybackPosition] so only the progress bar
 * recomposes.
 */
@Immutable
data class NowPlaying(
    val metadata: MediaMetadata?,
    val isPlaying: Boolean,
    val isBuffering: Boolean,
    val repeatMode: Int,
    val shuffleEnabled: Boolean,
    val canSkipPrevious: Boolean,
    val canSkipNext: Boolean,
    val queueTitle: String?,
    val playWhenReady: Boolean = isPlaying,
    val isResolvingOrBuffering: Boolean = isBuffering,
) {
    val hasMedia: Boolean get() = metadata != null
}

/** Minimal playback snapshot needed by the dock/mini-player (ignores repeat/shuffle/queue title). */
@Immutable
data class MiniNowPlaying(
    val metadata: MediaMetadata?,
    val isPlaying: Boolean,
    val isBuffering: Boolean,
    val hasError: Boolean = false,
    val isOfflineUnavailable: Boolean = false,
    val playWhenReady: Boolean = isPlaying,
    val isResolvingOrBuffering: Boolean = isBuffering,
    val canSkipPrevious: Boolean = true,
    val canSkipNext: Boolean = true,
) {
    val hasMedia: Boolean get() = metadata != null

    companion object {
        val Empty = MiniNowPlaying(metadata = null, isPlaying = false, isBuffering = false)
    }
}

internal fun computeIsBuffering(
    playbackState: Int,
    attemptIsLoading: Boolean,
    playWhenReady: Boolean,
): Boolean = (playbackState == Player.STATE_BUFFERING || attemptIsLoading) && playWhenReady

internal fun PlaybackFacade.snapshotMiniNowPlaying(): MiniNowPlaying {
    val wantPlay = playWhenReady.value
    val resolvingOrBuffering =
        isResolvingOrBuffering.value ||
            computeIsBuffering(
                playbackState = playbackState.value,
                attemptIsLoading = playbackAttempt.value.isLoading,
                playWhenReady = wantPlay,
            )
    return MiniNowPlaying(
        metadata = resolvedMediaMetadata.value,
        isPlaying = isPlaying.value,
        isBuffering = resolvingOrBuffering,
        hasError = error.value != null,
        playWhenReady = wantPlay,
        isResolvingOrBuffering = resolvingOrBuffering,
        canSkipPrevious = canSkipPrevious.value,
        canSkipNext = canSkipNext.value,
    )
}

/** Collects only the flows the dock mini-player needs (lifecycle-aware). */
@Composable
fun PlaybackFacade.collectMiniNowPlaying(): MiniNowPlaying {
    val coalesced = miniNowPlayingState
    if (coalesced != null) {
        return coalesced.collectAsStateWithLifecycle().value
    }
    val metadata by resolvedMediaMetadata.collectAsStateWithLifecycle()
    val playing by isPlaying.collectAsStateWithLifecycle()
    val state by playbackState.collectAsStateWithLifecycle()
    val attempt by playbackAttempt.collectAsStateWithLifecycle()
    val wantPlay by playWhenReady.collectAsStateWithLifecycle()
    val resolving by isResolvingOrBuffering.collectAsStateWithLifecycle()
    val err by error.collectAsStateWithLifecycle()
    val canPrevious by canSkipPrevious.collectAsStateWithLifecycle()
    val canNext by canSkipNext.collectAsStateWithLifecycle()
    val buffering = resolving || computeIsBuffering(state, attempt.isLoading, wantPlay)
    return MiniNowPlaying(
        metadata = metadata,
        isPlaying = playing,
        isBuffering = buffering,
        hasError = err != null,
        playWhenReady = wantPlay,
        isResolvingOrBuffering = buffering,
        canSkipPrevious = canPrevious,
        canSkipNext = canNext,
    )
}

/** Collects the playback flows into a [NowPlaying] snapshot (lifecycle-aware). */
@Composable
fun PlaybackFacade.collectNowPlaying(): NowPlaying {
    val coalesced = nowPlayingState
    if (coalesced != null) {
        return coalesced.collectAsStateWithLifecycle().value
    }
    val metadata by resolvedMediaMetadata.collectAsStateWithLifecycle()
    val playing by isPlaying.collectAsStateWithLifecycle()
    val state by playbackState.collectAsStateWithLifecycle()
    val attempt by playbackAttempt.collectAsStateWithLifecycle()
    val wantPlay by playWhenReady.collectAsStateWithLifecycle()
    val resolving by isResolvingOrBuffering.collectAsStateWithLifecycle()
    val repeat by repeatMode.collectAsStateWithLifecycle()
    val shuffle by shuffleModeEnabled.collectAsStateWithLifecycle()
    val canPrevious by canSkipPrevious.collectAsStateWithLifecycle()
    val canNext by canSkipNext.collectAsStateWithLifecycle()
    val title by queueTitle.collectAsStateWithLifecycle()
    val buffering = resolving || computeIsBuffering(state, attempt.isLoading, wantPlay)
    return NowPlaying(
        metadata = metadata,
        isPlaying = playing,
        // Buffering only matters to the user when they asked to play.
        isBuffering = buffering,
        repeatMode = repeat,
        shuffleEnabled = shuffle,
        canSkipPrevious = canPrevious,
        canSkipNext = canNext,
        queueTitle = title,
        playWhenReady = wantPlay,
        isResolvingOrBuffering = buffering,
    )
}

/** Position/duration pair in milliseconds. */
@Immutable
data class PlaybackProgress(
    val positionMs: Long,
    val durationMs: Long,
) {
    val fraction: Float
        get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
}

/**
 * Holds the sampled playback position. Media3 has no position callback, so the value is
 * polled while playing (250 ms is enough for the seconds display; the bar animates
 * between samples). While paused, position discontinuities update it without polling.
 */
@Stable
class PlaybackPositionState internal constructor(
    private val playerProvider: () -> Player?,
) {
    internal constructor(player: Player) : this({ player })

    var progress by mutableStateOf(sample() ?: PlaybackProgress(0L, 0L))
        private set

    fun resample() {
        sample()?.let { progress = it }
    }

    /** Updates [progress] immediately on user seek to prevent a 1-frame snap-back before ExoPlayer reports the new position. */
    fun updateOptimistic(
        positionMs: Long,
        fallbackDurationMs: Long = 0L,
    ) {
        val duration = if (progress.durationMs > 0L) progress.durationMs else fallbackDurationMs
        val clamped = if (duration > 0L) positionMs.coerceIn(0L, duration) else positionMs.coerceAtLeast(0L)
        progress = progress.copy(positionMs = clamped, durationMs = duration)
    }

    private fun sample(): PlaybackProgress? {
        val player = playerProvider() ?: return null
        return PlaybackProgress(
            positionMs = player.currentPosition.coerceAtLeast(0L),
            durationMs = player.duration.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0L) ?: 0L,
        )
    }
}

/** @param active false while nobody can see the position (e.g. the closed player): no sampling. */
@Composable
fun rememberPlaybackPosition(
    connection: PlaybackFacade,
    isPlaying: Boolean,
    mediaId: String?,
    active: () -> Boolean = { true },
): PlaybackPositionState {
    val state = remember(connection) { PlaybackPositionState { connection.activePlayerOrNull } }
    val shown by rememberUpdatedState(active)
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, state, connection, isPlaying, mediaId) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            snapshotFlow { shown() && !connection.isDisposed }.collectLatest { activeNow ->
                if (!activeNow) return@collectLatest
                val player = connection.activePlayerOrNull ?: return@collectLatest
                val listener = object : Player.Listener {
                    override fun onEvents(player: Player, events: Player.Events) {
                        if (events.containsAny(
                                Player.EVENT_POSITION_DISCONTINUITY,
                                Player.EVENT_TIMELINE_CHANGED,
                                Player.EVENT_PLAYBACK_STATE_CHANGED,
                                Player.EVENT_MEDIA_ITEM_TRANSITION,
                            )
                        ) {
                            state.resample()
                        }
                    }
                }
                player.addListener(listener)
                try {
                    state.resample()
                    if (!isPlaying) awaitCancellation()
                    while (true) {
                        delay(250)
                        state.resample()
                    }
                } finally {
                    player.removeListener(listener)
                }
            }
        }
    }
    return state
}
