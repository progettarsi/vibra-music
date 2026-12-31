/*
 * Vibra (2026) — playback engine hardening primitives:
 * deterministic local-first routing, stream URL expiry safety guard,
 * progress-gated next-track preloading, bounded 403/410/network backoff recovery,
 * playback resumption snapshot mapping, and ducking-safe audio micro-fades.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.playback

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.HttpDataSource
import java.io.EOFException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.models.MediaMetadata

/** Deterministic Local-First & Cache-First routing decision for playback DataSpecs. */
enum class LocalFirstSourceRoute {
    /** Device-local URI (content://, file://, android.resource://): zero cache, zero network. */
    LOCAL_URI,

    /** Completed offline user download in Media3 DownloadCache: zero InnerTube resolution. */
    COMPLETE_DOWNLOAD,

    /** Fully cached track in Media3 PlayerCache (not bypassed): direct disk read, zero network. */
    COMPLETE_PLAYER_CACHE,

    /** Bypasses PlayerCache (e.g. relay recovery or explicit HTTP URI), resolves via upstream. */
    DIRECT_STREAMING,

    /** Standard progressive streaming backed by PlayerCache + ResolvingDataSource. */
    CACHED_STREAMING,
}

object LocalFirstDataSourceRouter {
    fun select(
        uriScheme: String?,
        mediaId: String?,
        isDownloadComplete: (String) -> Boolean,
        isPlayerCacheComplete: (String) -> Boolean,
        isCacheBypassed: (String) -> Boolean,
    ): LocalFirstSourceRoute {
        val scheme = uriScheme?.lowercase()
        if (scheme == "content" || scheme == "file" || scheme == "android.resource") {
            return LocalFirstSourceRoute.LOCAL_URI
        }
        val key = mediaId?.takeIf { it.isNotBlank() }
        if (key != null && isDownloadComplete(key)) {
            return LocalFirstSourceRoute.COMPLETE_DOWNLOAD
        }
        val bypassed = key != null && isCacheBypassed(key)
        if (key != null && !bypassed && isPlayerCacheComplete(key)) {
            return LocalFirstSourceRoute.COMPLETE_PLAYER_CACHE
        }
        if (bypassed) {
            return LocalFirstSourceRoute.DIRECT_STREAMING
        }
        return LocalFirstSourceRoute.CACHED_STREAMING
    }
}

/** Validates InnerTube stream URL freshness with an explicit safety margin before `expire`. */
object StreamUrlExpiryGuard {
    /** 90-second safety margin (within the 60–120s window) before URL `expire` timestamp. */
    const val DEFAULT_SAFETY_MARGIN_MS: Long = 90_000L

    private val EXPIRE_PARAM_REGEX = Regex("""(?:[?&]|%3F|%26)expire=(\d+)""", RegexOption.IGNORE_CASE)

    /** Extracts the Unix epoch expiry timestamp in milliseconds from an InnerTube stream URL. */
    fun extractExpireEpochMs(url: String): Long? {
        val match = EXPIRE_PARAM_REGEX.find(url) ?: return null
        val seconds = match.groupValues.getOrNull(1)?.toLongOrNull() ?: return null
        if (seconds <= 0L) return null
        return seconds * 1_000L
    }

    /**
     * Returns true only if both [expiresAtMs] and any embedded `expire=` query parameter
     * remain strictly beyond [nowMs] + [safetyMarginMs].
     */
    fun isFresh(
        url: String,
        expiresAtMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        safetyMarginMs: Long = DEFAULT_SAFETY_MARGIN_MS,
    ): Boolean {
        val threshold = nowMs + safetyMarginMs.coerceAtLeast(0L)
        if (expiresAtMs <= threshold) return false
        val urlExpireMs = extractExpireEpochMs(url)
        if (urlExpireMs != null && urlExpireMs <= threshold) return false
        return true
    }

    /** Returns true if the URL carries an `expire=` timestamp that is expired or within [safetyMarginMs]. */
    fun isUrlExpiredOrNearExpiry(
        url: String,
        nowMs: Long = System.currentTimeMillis(),
        safetyMarginMs: Long = DEFAULT_SAFETY_MARGIN_MS,
    ): Boolean {
        val urlExpireMs = extractExpireEpochMs(url) ?: return false
        return urlExpireMs <= nowMs + safetyMarginMs.coerceAtLeast(0L)
    }
}

/**
 * Determines when to silently pre-resolve the next track in queue:
 * triggers once the current track passes 65% progress OR enters the last 20 seconds.
 */
object NextTrackPreloadTrigger {
    const val PROGRESS_FRACTION: Double = 0.65
    const val REMAINING_THRESHOLD_MS: Long = 20_000L

    fun triggerPositionMs(durationMs: Long): Long {
        if (durationMs <= 0L || durationMs == C.TIME_UNSET) return 0L
        val byProgress = (durationMs * PROGRESS_FRACTION).toLong()
        val byRemaining = (durationMs - REMAINING_THRESHOLD_MS).coerceAtLeast(0L)
        return minOf(byProgress, byRemaining).coerceAtLeast(0L)
    }

    /**
     * Returns `0L` when pre-resolution should run immediately, a positive delay in ms when
     * it should be scheduled ahead, or `null` when duration is unknown.
     */
    fun delayUntilTriggerMs(
        positionMs: Long,
        durationMs: Long,
        playbackSpeed: Float = 1f,
    ): Long? {
        if (durationMs <= 0L || durationMs == C.TIME_UNSET) return null
        val triggerPos = triggerPositionMs(durationMs)
        val clampedPos = positionMs.coerceAtLeast(0L)
        if (clampedPos >= triggerPos) return 0L
        val speed = playbackSpeed.takeIf { it.isFinite() && it > 0.1f } ?: 1f
        return ((triggerPos - clampedPos) / speed).toLong().coerceAtLeast(0L)
    }
}

/** Classification of playback failures for silent recovery vs. clean terminal error. */
data class PlaybackErrorClassification(
    val rejectedHttpStatus: Int?,
    val rejectedStreamUrl: String?,
    val isExpiredOrRejectedStream: Boolean,
    val isTransientTransport: Boolean,
) {
    val isRecoverableStreamOrNetworkError: Boolean
        get() = isExpiredOrRejectedStream || isTransientTransport
}

object PlaybackErrorClassifier {
    private val EXPIRED_STREAM_HTTP_CODES = setOf(403, 410)

    fun classify(error: Throwable): PlaybackErrorClassification {
        var rejectedStatus: Int? = null
        var rejectedUrl: String? = null
        var transientTransport = false

        if (error is PlaybackException) {
            if (error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
                error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED
            ) {
                // Keep inspecting the cause chain to distinguish 403/410 from transient network drops.
                if (error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
                ) {
                    transientTransport = true
                }
            }
        }

        var current: Throwable? = error
        val visited = HashSet<Throwable>(8)
        while (current != null && visited.add(current)) {
            when (current) {
                is HttpDataSource.InvalidResponseCodeException -> {
                    if (current.responseCode in EXPIRED_STREAM_HTTP_CODES) {
                        rejectedStatus = current.responseCode
                        rejectedUrl = current.dataSpec.uri.toString()
                    }
                }

                is HttpDataSource.HttpDataSourceException -> {
                    if (current.type == HttpDataSource.HttpDataSourceException.TYPE_OPEN ||
                        current.type == HttpDataSource.HttpDataSourceException.TYPE_READ
                    ) {
                        transientTransport = true
                    }
                }

                is UnknownHostException,
                is SocketTimeoutException,
                is ConnectException,
                is SocketException,
                is SSLException,
                is EOFException,
                -> {
                    transientTransport = true
                }
            }
            current = current.cause
        }

        val isRejected = rejectedStatus != null
        return PlaybackErrorClassification(
            rejectedHttpStatus = rejectedStatus,
            rejectedStreamUrl = rejectedUrl,
            isExpiredOrRejectedStream = isRejected,
            isTransientTransport = !isRejected && transientTransport,
        )
    }
}

/**
 * Bounded exponential-backoff retry budget for 403/410 expired URLs and Wi-Fi <-> cellular switches.
 * Cancels/resets cleanly on manual track change or confirmed playback success.
 */
class PlaybackRecoveryBackoff(
    private val delaysMs: LongArray = DEFAULT_DELAYS_MS,
) {
    private var activeMediaId: String? = null
    private var consecutiveFailures: Int = 0

    @Synchronized
    fun nextBackoffDelayMs(mediaId: String): Long? {
        if (activeMediaId != mediaId) {
            activeMediaId = mediaId
            consecutiveFailures = 0
        }
        if (consecutiveFailures >= delaysMs.size) return null
        val delayMs = delaysMs[consecutiveFailures]
        consecutiveFailures += 1
        return delayMs
    }

    @Synchronized
    fun attemptsUsed(mediaId: String): Int =
        if (activeMediaId == mediaId) consecutiveFailures else 0

    @Synchronized
    fun onPlaybackRecovered(mediaId: String?) {
        if (mediaId == null || activeMediaId == mediaId) {
            consecutiveFailures = 0
            activeMediaId = null
        }
    }

    @Synchronized
    fun onTrackChanged(newMediaId: String?) {
        if (activeMediaId != newMediaId) {
            activeMediaId = newMediaId
            consecutiveFailures = 0
        }
    }

    @Synchronized
    fun reset() {
        activeMediaId = null
        consecutiveFailures = 0
    }

    companion object {
        const val MAX_ATTEMPTS: Int = PlaybackAttemptController.MAX_SIGNED_IN_TRANSITIONS
        val DEFAULT_DELAYS_MS: LongArray = longArrayOf(300L, 1_000L, 2_500L, 4_000L)
    }
}

/**
 * Serializable-backed playback resumption snapshot produced from [RestoredPlayback]
 * for Media3 `onPlaybackResumption` (Bluetooth headset Play / lockscreen / system widget).
 */
data class ResumptionQueueSnapshot(
    val items: List<MediaMetadata>,
    val startIndex: Int,
    val startPositionMs: Long,
    val repeatMode: Int,
    val shuffleModeEnabled: Boolean,
)

object PlaybackResumptionSnapshotMapper {
    fun fromRestored(restored: RestoredPlayback): ResumptionQueueSnapshot? {
        val canonicalByUid = restored.content.content.canonical.associateBy { it.uid }
        val orderedEntries = restored.content.content.order.mapNotNull { uid -> canonicalByUid[uid] }
        if (orderedEntries.isEmpty()) return null

        val uidIndex =
            restored.checkpoint.currentUid?.let { uid ->
                orderedEntries.indexOfFirst { it.uid == uid }.takeIf { it >= 0 }
            }
        val fallbackIndex =
            restored.checkpoint.player
                ?.currentMediaItemIndex
                ?.takeIf { it in orderedEntries.indices }
        val startIndex = uidIndex ?: fallbackIndex ?: 0
        val startPositionMs = (restored.checkpoint.player?.currentPosition ?: 0L).coerceAtLeast(0L)
        val repeatMode = restored.checkpoint.player?.repeatMode ?: Player.REPEAT_MODE_OFF
        val shuffleModeEnabled = restored.checkpoint.player?.shuffleModeEnabled ?: false

        return ResumptionQueueSnapshot(
            items = orderedEntries.map { it.metadata },
            startIndex = startIndex,
            startPositionMs = startPositionMs,
            repeatMode = repeatMode,
            shuffleModeEnabled = shuffleModeEnabled,
        )
    }

    fun filter(
        snapshot: ResumptionQueueSnapshot,
        hideExplicit: Boolean,
        hideVideo: Boolean,
        blockedArtistIds: Set<String>,
    ): ResumptionQueueSnapshot? {
        if (snapshot.items.isEmpty()) return null
        val safeStart = snapshot.startIndex.coerceIn(snapshot.items.indices)
        val kept = ArrayList<MediaMetadata>(snapshot.items.size)
        var newStartIndex = -1
        var retainedCurrent = false
        for (i in snapshot.items.indices) {
            val item = snapshot.items[i]
            val allowed =
                (!hideExplicit || !item.explicit) &&
                    (!hideVideo || !item.isMusicVideo) &&
                    (blockedArtistIds.isEmpty() || item.artists.none { it.id in blockedArtistIds })
            if (!allowed) continue
            if (i == safeStart) {
                newStartIndex = kept.size
                retainedCurrent = true
            } else if (newStartIndex < 0 && i > safeStart) {
                newStartIndex = kept.size
            }
            kept.add(item)
        }
        if (kept.isEmpty()) return null
        return snapshot.copy(
            items = kept,
            startIndex = if (newStartIndex >= 0) newStartIndex else 0,
            startPositionMs = if (retainedCurrent) snapshot.startPositionMs else 0L,
        )
    }
}

/** Lifecycle phase of [AudioMicroFadeController] for deterministic transition coordination. */
enum class AudioFadePhase {
    IDLE,
    WAITING_FOR_PLAYBACK,
    FADING_IN,
    FADING_OUT_TO_PAUSE,
    FADING_OUT_TO_STOP,
    FADING_SKIP,
    FADING_HOT_SWAP,
}

/**
 * Clean, cancellable audio fade controller for Play / Resume / Pause / Stop / Skip / Hot-Swap.
 * Always queries [resolveTargetVolume] dynamically (e.g. `playerVolume * audioFocusVolumeFactor`)
 * so system audio ducking and ReplayGain/normalization updates are never overwritten, supports
 * seamless mid-fade reversals from [currentScale] without clicks/jumps, and deterministically
 * restores target volume in `finally` even if cancelled mid-ramp.
 */
class AudioMicroFadeController(
    private val scope: CoroutineScope,
    private val fadeInDurationMs: Long = DEFAULT_FADE_IN_MS,
    private val fadeOutDurationMs: Long = DEFAULT_FADE_OUT_MS,
    private val frameIntervalMs: Long = DEFAULT_FRAME_INTERVAL_MS,
    private val clockMs: () -> Long = { SystemClock.elapsedRealtime() },
    private val delayFn: suspend (Long) -> Unit = { delay(it) },
    private val onPhaseChanged: ((AudioFadePhase) -> Unit)? = null,
) {
    private var activeJob: Job? = null
    var currentScale: Float = 1f
        private set
    var phase: AudioFadePhase = AudioFadePhase.IDLE
        private set
    private var pendingSkip: (() -> Unit)? = null
    private var generation = 0L

    val isRunning: Boolean
        get() = activeJob?.isActive == true || phase != AudioFadePhase.IDLE

    val isFadingOutToPauseOrStop: Boolean
        get() =
            isRunning &&
                (phase == AudioFadePhase.FADING_OUT_TO_PAUSE || phase == AudioFadePhase.FADING_OUT_TO_STOP)

    val isFadingIn: Boolean
        get() =
            isRunning &&
                (phase == AudioFadePhase.FADING_IN || phase == AudioFadePhase.WAITING_FOR_PLAYBACK)

    private fun updatePhase(next: AudioFadePhase) {
        if (phase != next) {
            phase = next
            onPhaseChanged?.invoke(next)
        }
    }

    fun cancel(restoreVolume: (() -> Unit)? = null) {
        generation++
        pendingSkip = null
        currentScale = 1f
        activeJob?.cancel()
        activeJob = null
        updatePhase(AudioFadePhase.IDLE)
        restoreVolume?.invoke()
    }

    /**
     * Runs a smooth quadratic fade-in (`startScale -> 1f`) after invoking [startPlayback].
     * When [startFromCurrentScaleIfActive] is true and a fade-out or fade-in is already active,
     * reverses seamlessly from [currentScale] over the proportional remaining duration without
     * dropping to 0f. Always ends by restoring the exact live [resolveTargetVolume].
     */
    fun fadeInPlay(
        resolveTargetVolume: () -> Float,
        applyVolume: (Float) -> Unit,
        startPlayback: () -> Unit,
        durationMs: Long = fadeInDurationMs,
        startFromCurrentScaleIfActive: Boolean = false,
        awaitPlaybackReady: (suspend () -> Boolean)? = null,
    ) {
        val wasRunning = isRunning
        val previousPhase = phase
        val resumeFromCurrent =
            startFromCurrentScaleIfActive &&
                wasRunning &&
                (
                    previousPhase == AudioFadePhase.FADING_OUT_TO_PAUSE ||
                        previousPhase == AudioFadePhase.FADING_OUT_TO_STOP ||
                        previousPhase == AudioFadePhase.FADING_IN
                )
        val startScale = if (resumeFromCurrent) currentScale.coerceIn(0f, 1f) else 0f
        val myGen = ++generation
        activeJob?.cancel()
        activeJob = null
        val flushedSkip = pendingSkip
        pendingSkip = null
        flushedSkip?.invoke()

        if (!scope.isActive) {
            currentScale = 1f
            updatePhase(AudioFadePhase.IDLE)
            applyVolume(resolveTargetVolume().coerceIn(0f, 1f))
            startPlayback()
            return
        }

        currentScale = startScale
        updatePhase(
            if (!resumeFromCurrent && awaitPlaybackReady != null) {
                AudioFadePhase.WAITING_FOR_PLAYBACK
            } else {
                AudioFadePhase.FADING_IN
            },
        )
        if (!resumeFromCurrent) {
            applyVolume(0f)
        }
        try {
            startPlayback()
        } catch (t: Throwable) {
            if (myGen == generation) {
                currentScale = 1f
                updatePhase(AudioFadePhase.IDLE)
                applyVolume(resolveTargetVolume().coerceIn(0f, 1f))
            }
            throw t
        }
        if (myGen != generation) return

        activeJob =
            scope.launch {
                try {
                    if (!resumeFromCurrent && awaitPlaybackReady != null) {
                        val ready = awaitPlaybackReady()
                        if (!ready || myGen != generation) return@launch
                        updatePhase(AudioFadePhase.FADING_IN)
                    }
                    val remainingFraction = (1f - startScale).coerceIn(0f, 1f)
                    val effectiveDuration =
                        if (durationMs <= 0L || remainingFraction <= 0f) {
                            0L
                        } else {
                            (durationMs * remainingFraction).toLong().coerceAtLeast(1L)
                        }
                    ramp(
                        fromScale = startScale,
                        toScale = 1f,
                        durationMs = effectiveDuration,
                        resolveTargetVolume = resolveTargetVolume,
                        applyVolume = applyVolume,
                    )
                } finally {
                    if (myGen == generation) {
                        currentScale = 1f
                        activeJob = null
                        updatePhase(AudioFadePhase.IDLE)
                        applyVolume(resolveTargetVolume().coerceIn(0f, 1f))
                    }
                }
            }
    }

    /**
     * Runs a smooth quadratic fade-out (`currentScale -> 0f`), executes [onFadeOutComplete]
     * (e.g. `player.pause()`), and deterministically restores the live [resolveTargetVolume]
     * immediately afterwards so the player is never left muted.
     */
    fun fadeOutAndPause(
        resolveTargetVolume: () -> Float,
        applyVolume: (Float) -> Unit,
        onFadeOutComplete: () -> Unit,
        durationMs: Long = fadeOutDurationMs,
    ) = fadeOutAndComplete(
        targetPhase = AudioFadePhase.FADING_OUT_TO_PAUSE,
        resolveTargetVolume = resolveTargetVolume,
        applyVolume = applyVolume,
        onFadeOutComplete = onFadeOutComplete,
        durationMs = durationMs,
    )

    /**
     * Runs a smooth quadratic fade-out (`currentScale -> 0f`), executes [onFadeOutComplete]
     * (e.g. `player.stop()`), and deterministically restores the live [resolveTargetVolume].
     */
    fun fadeOutAndStop(
        resolveTargetVolume: () -> Float,
        applyVolume: (Float) -> Unit,
        onFadeOutComplete: () -> Unit,
        durationMs: Long = fadeOutDurationMs,
    ) = fadeOutAndComplete(
        targetPhase = AudioFadePhase.FADING_OUT_TO_STOP,
        resolveTargetVolume = resolveTargetVolume,
        applyVolume = applyVolume,
        onFadeOutComplete = onFadeOutComplete,
        durationMs = durationMs,
    )

    private fun fadeOutAndComplete(
        targetPhase: AudioFadePhase,
        resolveTargetVolume: () -> Float,
        applyVolume: (Float) -> Unit,
        onFadeOutComplete: () -> Unit,
        durationMs: Long,
    ) {
        val wasRunning = isRunning
        if (wasRunning && phase == targetPhase) {
            return
        }
        val startScale = if (wasRunning) currentScale.coerceIn(0f, 1f) else 1f
        val myGen = ++generation
        activeJob?.cancel()
        activeJob = null
        val flushedSkip = pendingSkip
        pendingSkip = null
        flushedSkip?.invoke()

        if (!scope.isActive) {
            currentScale = 1f
            updatePhase(AudioFadePhase.IDLE)
            onFadeOutComplete()
            applyVolume(resolveTargetVolume().coerceIn(0f, 1f))
            return
        }

        currentScale = startScale
        updatePhase(targetPhase)
        activeJob =
            scope.launch {
                try {
                    val effectiveDuration =
                        if (durationMs <= 0L || startScale <= 0f) {
                            0L
                        } else {
                            (durationMs * startScale).toLong().coerceAtLeast(1L)
                        }
                    ramp(
                        fromScale = startScale,
                        toScale = 0f,
                        durationMs = effectiveDuration,
                        resolveTargetVolume = resolveTargetVolume,
                        applyVolume = applyVolume,
                    )
                    onFadeOutComplete()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } finally {
                    // Always restore deterministic volume (1f or current ducked volume) after pause/stop or cancellation.
                    if (myGen == generation) {
                        currentScale = 1f
                        activeJob = null
                        updatePhase(AudioFadePhase.IDLE)
                        applyVolume(resolveTargetVolume().coerceIn(0f, 1f))
                    }
                }
            }
    }

    /**
     * Smoothly fades out current audio (if [wasPlaying]), performs [performSkip], then fades back in.
     * Rapid double-skips cancel the previous fade and immediately perform the new skip cleanly.
     */
    fun fadeSkip(
        wasPlaying: Boolean,
        resolveTargetVolume: () -> Float,
        applyVolume: (Float) -> Unit,
        performSkip: () -> Unit,
    ) {
        val myGen = ++generation
        activeJob?.cancel()
        activeJob = null
        val flushedPrev = pendingSkip
        pendingSkip = null
        flushedPrev?.invoke()

        if (!scope.isActive) {
            currentScale = 1f
            updatePhase(AudioFadePhase.IDLE)
            performSkip()
            applyVolume(resolveTargetVolume().coerceIn(0f, 1f))
            return
        }

        pendingSkip = performSkip
        updatePhase(AudioFadePhase.FADING_SKIP)
        activeJob =
            scope.launch {
                try {
                    if (flushedPrev == null && wasPlaying && currentScale > 0.05f) {
                        val startScale = currentScale.coerceIn(0f, 1f)
                        val duration =
                            if (fadeOutDurationMs <= 0L) {
                                0L
                            } else {
                                (fadeOutDurationMs * startScale).toLong().coerceAtLeast(1L)
                            }
                        ramp(
                            fromScale = startScale,
                            toScale = 0f,
                            durationMs = duration,
                            resolveTargetVolume = resolveTargetVolume,
                            applyVolume = applyVolume,
                        )
                    } else {
                        currentScale = 0f
                        applyVolume(0f)
                    }
                    if (pendingSkip === performSkip) {
                        pendingSkip = null
                        performSkip()
                    }
                    ramp(
                        fromScale = 0f,
                        toScale = 1f,
                        durationMs = fadeInDurationMs,
                        resolveTargetVolume = resolveTargetVolume,
                        applyVolume = applyVolume,
                    )
                } finally {
                    if (myGen == generation) {
                        currentScale = 1f
                        activeJob = null
                        updatePhase(AudioFadePhase.IDLE)
                        applyVolume(resolveTargetVolume().coerceIn(0f, 1f))
                    }
                }
            }
    }

    /**
     * Smoothly fades out (~100–120 ms), executes [performSwap] (e.g. hot-swapping the active source
     * at the saved position), then fades back in (~100–120 ms), always restoring target volume in `finally`.
     */
    fun fadeHotSwap(
        fadeDurationMs: Long = HotSwapGuardrails.HOT_SWAP_MICRO_FADE_MS,
        resolveTargetVolume: () -> Float,
        applyVolume: (Float) -> Unit,
        performSwap: () -> Unit,
    ) {
        val myGen = ++generation
        activeJob?.cancel()
        activeJob = null
        val flushedSkip = pendingSkip
        pendingSkip = null
        flushedSkip?.invoke()

        if (!scope.isActive) {
            currentScale = 1f
            updatePhase(AudioFadePhase.IDLE)
            performSwap()
            applyVolume(resolveTargetVolume().coerceIn(0f, 1f))
            return
        }

        updatePhase(AudioFadePhase.FADING_HOT_SWAP)
        activeJob =
            scope.launch {
                try {
                    val startScale = currentScale.coerceIn(0f, 1f)
                    val outDuration =
                        if (fadeDurationMs <= 0L || startScale <= 0f) {
                            0L
                        } else {
                            (fadeDurationMs * startScale).toLong().coerceAtLeast(1L)
                        }
                    ramp(
                        fromScale = startScale,
                        toScale = 0f,
                        durationMs = outDuration,
                        resolveTargetVolume = resolveTargetVolume,
                        applyVolume = applyVolume,
                    )
                    performSwap()
                    ramp(
                        fromScale = 0f,
                        toScale = 1f,
                        durationMs = fadeDurationMs,
                        resolveTargetVolume = resolveTargetVolume,
                        applyVolume = applyVolume,
                    )
                } finally {
                    if (myGen == generation) {
                        currentScale = 1f
                        activeJob = null
                        updatePhase(AudioFadePhase.IDLE)
                        applyVolume(resolveTargetVolume().coerceIn(0f, 1f))
                    }
                }
            }
    }

    private suspend fun ramp(
        fromScale: Float,
        toScale: Float,
        durationMs: Long,
        resolveTargetVolume: () -> Float,
        applyVolume: (Float) -> Unit,
    ) {
        if (durationMs <= 0L) {
            val clampedTo = toScale.coerceIn(0f, 1f)
            currentScale = clampedTo
            applyVolume((resolveTargetVolume() * clampedTo).coerceIn(0f, 1f))
            return
        }
        val startedAt = clockMs()
        val fadeIn = toScale >= fromScale
        while (scope.isActive) {
            val elapsed = (clockMs() - startedAt).coerceAtLeast(0L)
            val progress = (elapsed.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            // Quadratic curve: ease-in for fade-in (t^2), ease-out for fade-out (1 - (1-t)^2).
            val curved =
                if (fadeIn) {
                    progress * progress
                } else {
                    1f - ((1f - progress) * (1f - progress))
                }
            val scale = (fromScale + (toScale - fromScale) * curved).coerceIn(0f, 1f)
            currentScale = scale
            val liveTarget = resolveTargetVolume().coerceIn(0f, 1f)
            applyVolume((liveTarget * scale).coerceIn(0f, 1f))
            if (progress >= 1f) break
            delayFn(frameIntervalMs)
        }
    }

    companion object {
        const val PLAYBACK_FADE_DURATION_MS: Long = 1_500L
        const val MIN_PLAYBACK_FADE_DURATION_MS: Long = 200L
        const val MAX_PLAYBACK_FADE_DURATION_MS: Long = 2_000L
        const val PLAYBACK_FADE_DEFAULT_SECONDS: Float = 1.5f
        const val PLAYBACK_FADE_MIN_SECONDS: Float = 0.2f
        const val PLAYBACK_FADE_MAX_SECONDS: Float = 2.0f
        const val DEFAULT_FADE_IN_MS: Long = 160L
        const val DEFAULT_FADE_OUT_MS: Long = 150L
        const val DEFAULT_FRAME_INTERVAL_MS: Long = 16L

        fun clampPlaybackFadeDurationMs(durationSeconds: Float): Long {
            val safeSeconds =
                durationSeconds
                    .takeIf { it.isFinite() }
                    ?.coerceIn(PLAYBACK_FADE_MIN_SECONDS, PLAYBACK_FADE_MAX_SECONDS)
                    ?: PLAYBACK_FADE_DEFAULT_SECONDS
            return (safeSeconds * 1_000f)
                .roundToLong()
                .coerceIn(MIN_PLAYBACK_FADE_DURATION_MS, MAX_PLAYBACK_FADE_DURATION_MS)
        }
    }
}
