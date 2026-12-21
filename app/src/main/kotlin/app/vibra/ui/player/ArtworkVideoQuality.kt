/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import androidx.media3.common.C
import androidx.media3.common.Player
import kotlin.math.abs
import moe.rukamori.archivetune.playback.stream.ArtworkVideoVariant

internal enum class VideoHealthFailure {
    NONE,
    BUFFERING_STALL,
    FRAME_STALL,
    LOW_FPS,
    EXCESSIVE_FRAME_DROPS,
    DRIFT_DIVERGED,
}

internal data class VideoHealthSnapshot(
    val isHealthy: Boolean,
    val measuredFps: Float,
    val failure: VideoHealthFailure,
)

/**
 * Real-time smoothness gate for an artwork video decoder.
 *
 * Keeps the static cover visible until the decoder delivers sustained smooth frames at native
 * cadence (>= 18 fps, low inter-frame jitter, healthy buffer, synced with master audio). If
 * performance later degrades (stutter, rebuffer, freeze, heavy drops), it immediately demotes
 * back to [isHealthy] = false so the player returns cleanly to the cover.
 *
 * Uses only primitive fixed-size buffers (zero allocations per frame).
 */
internal class ArtworkVideoHealthMonitor {
    private val lock = Any()
    private val frameTimesMs = LongArray(FrameWindowCapacity)
    private var frameHead = 0
    private var frameCount = 0

    private val dropTimesMs = LongArray(DropWindowCapacity)
    private val dropCounts = IntArray(DropWindowCapacity)
    private var dropHead = 0
    private var dropEntries = 0

    private var healthy = false
    private var bufferingSinceMs = Long.MIN_VALUE
    private var lastFrameAtMs = Long.MIN_VALUE
    private var wasPausedWhileHealthy = false
    private var resumeGraceUntilMs = Long.MIN_VALUE

    val isHealthy: Boolean
        get() = synchronized(lock) { healthy }

    /** Called on ExoPlayer's playback thread each time a video frame is about to render. */
    fun onFrameRendered(nowMs: Long) {
        synchronized(lock) {
            frameTimesMs[frameHead] = nowMs
            frameHead = (frameHead + 1) % FrameWindowCapacity
            if (frameCount < FrameWindowCapacity) frameCount++
            lastFrameAtMs = nowMs
        }
    }

    /** Called when ExoPlayer reports dropped video frames. */
    fun onFramesDropped(
        nowMs: Long,
        count: Int,
    ) {
        if (count <= 0) return
        synchronized(lock) {
            dropTimesMs[dropHead] = nowMs
            dropCounts[dropHead] = count
            dropHead = (dropHead + 1) % DropWindowCapacity
            if (dropEntries < DropWindowCapacity) dropEntries++
        }
    }

    /** Resets health cleanly on seek, sheet close/reopen, or track reset (cover stays visible). */
    fun reset() {
        synchronized(lock) {
            healthy = false
            frameHead = 0
            frameCount = 0
            dropHead = 0
            dropEntries = 0
            bufferingSinceMs = Long.MIN_VALUE
            lastFrameAtMs = Long.MIN_VALUE
            wasPausedWhileHealthy = false
            resumeGraceUntilMs = Long.MIN_VALUE
        }
    }

    /**
     * Evaluates whether the video decoder is smooth enough to be visible on screen right now.
     */
    fun evaluate(
        nowMs: Long,
        active: Boolean,
        mediaMatches: Boolean,
        seekInFlight: Boolean,
        masterPlaying: Boolean,
        absDriftMs: Long,
        bufferedAheadMs: Long,
        videoPositionMs: Long,
        videoDurationMs: Long,
        videoPlaybackState: Int,
    ): VideoHealthSnapshot =
        synchronized(lock) {
            if (!active || !mediaMatches || seekInFlight) {
                healthy = false
                bufferingSinceMs = Long.MIN_VALUE
                wasPausedWhileHealthy = false
                resumeGraceUntilMs = Long.MIN_VALUE
                return@synchronized VideoHealthSnapshot(false, 0f, VideoHealthFailure.NONE)
            }

            val nearEndOfVideo =
                videoDurationMs != C.TIME_UNSET &&
                    videoDurationMs > 0L &&
                    videoPositionMs >= videoDurationMs - EndOfVideoMarginMs

            // Pause handling: a video already visible pauses cleanly in place; a hidden video
            // stays on the crisp static cover until playback actually runs smoothly.
            if (!masterPlaying) {
                bufferingSinceMs = Long.MIN_VALUE
                if (healthy) {
                    wasPausedWhileHealthy = true
                    return@synchronized VideoHealthSnapshot(true, 0f, VideoHealthFailure.NONE)
                }
                return@synchronized VideoHealthSnapshot(false, 0f, VideoHealthFailure.NONE)
            }

            if (wasPausedWhileHealthy) {
                wasPausedWhileHealthy = false
                // Clear pre-pause timestamps so the pause gap never triggers a false stall.
                frameHead = 0
                frameCount = 0
                lastFrameAtMs = nowMs
                resumeGraceUntilMs = nowMs + PauseResumeGraceMs
            }

            if (videoPlaybackState == Player.STATE_BUFFERING) {
                if (bufferingSinceMs == Long.MIN_VALUE) bufferingSinceMs = nowMs
                if (!healthy) {
                    return@synchronized VideoHealthSnapshot(false, 0f, VideoHealthFailure.NONE)
                }
                if (nowMs - bufferingSinceMs > BufferingGraceMs) {
                    demoteLocked()
                    return@synchronized VideoHealthSnapshot(false, 0f, VideoHealthFailure.BUFFERING_STALL)
                }
                return@synchronized VideoHealthSnapshot(true, 0f, VideoHealthFailure.NONE)
            } else {
                bufferingSinceMs = Long.MIN_VALUE
            }

            if (videoPlaybackState != Player.STATE_READY) {
                if (healthy && !nearEndOfVideo) {
                    demoteLocked()
                    return@synchronized VideoHealthSnapshot(false, 0f, VideoHealthFailure.BUFFERING_STALL)
                }
                return@synchronized VideoHealthSnapshot(healthy && nearEndOfVideo, 0f, VideoHealthFailure.NONE)
            }

            if (nearEndOfVideo) {
                return@synchronized VideoHealthSnapshot(healthy, 0f, VideoHealthFailure.NONE)
            }

            val recentDrops = recentDroppedFramesLocked(nowMs)
            val metrics = computeCadenceLocked(nowMs)

            if (!healthy) {
                val syncedEnough = absDriftMs <= RevealMaxDriftMs
                val bufferedEnough = bufferedAheadMs >= MinRevealBufferMs
                val freshFrame = lastFrameAtMs != Long.MIN_VALUE && nowMs - lastFrameAtMs <= MaxWarmupFrameGapMs
                val smoothEnough =
                    metrics.count >= MinWarmupFrames &&
                        metrics.spanMs >= MinWarmupWindowMs &&
                        metrics.fps >= MinRevealFps &&
                        metrics.maxGapMs <= MaxWarmupFrameGapMs &&
                        freshFrame &&
                        recentDrops <= MaxWarmupDroppedFrames
                if (syncedEnough && bufferedEnough && smoothEnough) {
                    healthy = true
                }
                return@synchronized VideoHealthSnapshot(healthy, metrics.fps, VideoHealthFailure.NONE)
            }

            // Already visible: watch continuously for stalls, low FPS, heavy drops, or large drift.
            val inResumeGrace = resumeGraceUntilMs != Long.MIN_VALUE && nowMs < resumeGraceUntilMs
            if (absDriftMs > SustainedMaxDriftMs) {
                demoteLocked()
                return@synchronized VideoHealthSnapshot(false, metrics.fps, VideoHealthFailure.DRIFT_DIVERGED)
            }
            if (recentDrops >= MaxSustainedDroppedFrames) {
                demoteLocked()
                return@synchronized VideoHealthSnapshot(false, metrics.fps, VideoHealthFailure.EXCESSIVE_FRAME_DROPS)
            }
            if (!inResumeGrace) {
                if (lastFrameAtMs == Long.MIN_VALUE || nowMs - lastFrameAtMs > StallGapMs) {
                    demoteLocked()
                    return@synchronized VideoHealthSnapshot(false, metrics.fps, VideoHealthFailure.FRAME_STALL)
                }
                if (metrics.spanMs >= SustainedFpsWindowMs && metrics.fps < MinSustainedFps) {
                    demoteLocked()
                    return@synchronized VideoHealthSnapshot(false, metrics.fps, VideoHealthFailure.LOW_FPS)
                }
            }
            VideoHealthSnapshot(true, metrics.fps, VideoHealthFailure.NONE)
        }

    private fun demoteLocked() {
        healthy = false
        frameHead = 0
        frameCount = 0
        bufferingSinceMs = Long.MIN_VALUE
        wasPausedWhileHealthy = false
        resumeGraceUntilMs = Long.MIN_VALUE
    }

    private fun recentDroppedFramesLocked(nowMs: Long): Int {
        var total = 0
        val cutoff = nowMs - DropMetricsWindowMs
        for (i in 0 until dropEntries) {
            if (dropTimesMs[i] >= cutoff) {
                total += dropCounts[i]
            }
        }
        return total
    }

    private data class CadenceMetrics(
        val count: Int,
        val spanMs: Long,
        val fps: Float,
        val maxGapMs: Long,
    )

    private fun computeCadenceLocked(nowMs: Long): CadenceMetrics {
        if (frameCount < 2) return CadenceMetrics(frameCount, 0L, 0f, 0L)
        val oldestIndex = if (frameCount == FrameWindowCapacity) frameHead else 0
        val cutoff = nowMs - CadenceWindowMs

        var count = 0
        var firstTime = Long.MIN_VALUE
        var prevTime = Long.MIN_VALUE
        var maxGap = 0L
        for (offset in 0 until frameCount) {
            val ts = frameTimesMs[(oldestIndex + offset) % FrameWindowCapacity]
            if (ts < cutoff) continue
            if (firstTime == Long.MIN_VALUE) {
                firstTime = ts
            } else {
                val gap = (ts - prevTime).coerceAtLeast(0L)
                if (gap > maxGap) maxGap = gap
            }
            prevTime = ts
            count++
        }
        if (count < 2 || prevTime <= firstTime) {
            return CadenceMetrics(count, 0L, 0f, maxGap)
        }
        val spanMs = prevTime - firstTime
        val fps = (count - 1) * 1_000f / spanMs.toFloat()
        return CadenceMetrics(count, spanMs, fps, maxGap)
    }

    companion object {
        private const val FrameWindowCapacity = 64
        private const val DropWindowCapacity = 32
        private const val CadenceWindowMs = 1_000L
        private const val DropMetricsWindowMs = 1_000L

        internal const val RevealMaxDriftMs = 650L
        internal const val SustainedMaxDriftMs = 3_500L
        internal const val MinRevealBufferMs = 1_800L
        internal const val MinWarmupFrames = 10
        internal const val MinWarmupWindowMs = 450L
        internal const val MinRevealFps = 18.0f
        internal const val MaxWarmupFrameGapMs = 150L
        internal const val MaxWarmupDroppedFrames = 1

        internal const val BufferingGraceMs = 350L
        internal const val StallGapMs = 350L
        internal const val SustainedFpsWindowMs = 600L
        internal const val MinSustainedFps = 14.0f
        internal const val MaxSustainedDroppedFrames = 5
        internal const val PauseResumeGraceMs = 450L
        internal const val EndOfVideoMarginMs = 2_500L
    }
}

/**
 * Lightweight EWMA download throughput estimator driven by actual video chunk transfers.
 * Ignores tiny metadata/header fetches so RTT does not distort throughput.
 */
internal class ArtworkVideoBandwidthEstimator {
    private val lock = Any()
    private var activeTransfers = 0
    private var windowStartMs = Long.MIN_VALUE
    private var windowBytes = 0L
    private var ewmaBitrateBps = 0L

    val estimatedBitrateBps: Long
        get() = synchronized(lock) { ewmaBitrateBps }

    fun onTransferStart(nowMs: Long) {
        synchronized(lock) {
            if (activeTransfers == 0) {
                windowStartMs = nowMs
                windowBytes = 0L
            }
            activeTransfers++
        }
    }

    fun onBytesTransferred(
        nowMs: Long,
        bytes: Int,
    ) {
        if (bytes <= 0) return
        synchronized(lock) {
            if (activeTransfers <= 0) return
            windowBytes += bytes.toLong()
            val elapsedMs = nowMs - windowStartMs
            if (windowBytes >= RollingSampleMinBytes && elapsedMs >= RollingSampleMinMs) {
                recordSampleLocked(windowBytes, elapsedMs)
                windowStartMs = nowMs
                windowBytes = 0L
            }
        }
    }

    fun onTransferEnd(nowMs: Long) {
        synchronized(lock) {
            if (activeTransfers <= 0) return
            activeTransfers--
            if (activeTransfers == 0) {
                val elapsedMs = nowMs - windowStartMs
                if (windowBytes >= MinSampleBytes && elapsedMs >= MinSampleMs) {
                    recordSampleLocked(windowBytes, elapsedMs)
                }
                windowStartMs = Long.MIN_VALUE
                windowBytes = 0L
            }
        }
    }

    fun reset() {
        synchronized(lock) {
            activeTransfers = 0
            windowStartMs = Long.MIN_VALUE
            windowBytes = 0L
            ewmaBitrateBps = 0L
        }
    }

    private fun recordSampleLocked(
        bytes: Long,
        elapsedMs: Long,
    ) {
        if (bytes <= 0L || elapsedMs <= 0L) return
        val sampleBps = ((bytes * 8_000L) / elapsedMs).coerceAtMost(MaxSampleBitrateBps)
        ewmaBitrateBps =
            if (ewmaBitrateBps == 0L) {
                sampleBps
            } else {
                (ewmaBitrateBps * (1f - EwmaAlpha) + sampleBps * EwmaAlpha).toLong()
            }
    }

    private companion object {
        const val MinSampleBytes = 16L * 1024L
        const val MinSampleMs = 15L
        const val RollingSampleMinBytes = 64L * 1024L
        const val RollingSampleMinMs = 200L
        const val MaxSampleBitrateBps = 100_000_000L
        const val EwmaAlpha = 0.25f
    }
}

internal sealed interface QualityUpgradeState {
    data object Idle : QualityUpgradeState

    data class Prewarming(
        val targetTier: Int,
        val startedAtMs: Long,
    ) : QualityUpgradeState

    data class Swapping(
        val targetTier: Int,
    ) : QualityUpgradeState
}

internal sealed interface QualityAction {
    data object None : QualityAction

    data class StartPrewarm(
        val targetTier: Int,
    ) : QualityAction

    data class CommitSwap(
        val targetTier: Int,
    ) : QualityAction

    data object AbortStandby : QualityAction

    data class StepDownTo(
        val targetTier: Int,
    ) : QualityAction
}

/**
 * Deterministic, monotonic quality upgrade controller.
 *
 * Always starts on tier 0 (lightest/fastest). Only upgrades one step at a time after sustained
 * smooth playback, healthy buffer, and generous bandwidth headroom. Any upgrade failure or
 * post-upgrade performance degradation permanently lowers [maxAllowedTier] for the rest of the
 * track so quality can NEVER ping-pong up and down.
 */
internal class ArtworkVideoQualityController(
    private val variants: List<ArtworkVideoVariant>,
) {
    var currentTier: Int = 0
        private set
    var maxAllowedTier: Int = (variants.lastIndex).coerceAtLeast(0)
        private set
    var state: QualityUpgradeState = QualityUpgradeState.Idle
        private set

    private var healthySinceMs: Long = Long.MIN_VALUE
    private var lastUpgradeAttemptMs: Long = Long.MIN_VALUE
    private var upgradesCompleted: Int = 0

    val currentVariant: ArtworkVideoVariant
        get() = variants[currentTier.coerceIn(0, variants.lastIndex.coerceAtLeast(0))]

    fun variantAt(tier: Int): ArtworkVideoVariant =
        variants[tier.coerceIn(0, variants.lastIndex.coerceAtLeast(0))]

    /**
     * Handles active player health transitions.
     * - Benign hides (sheet closed, user seek) abort any in-flight prewarm without lowering the ceiling.
     * - Real performance degradation (stall, low FPS, frame drops) latches [maxAllowedTier] down and
     *   steps back one tier while hidden under the cover so the user never sees stutter or ping-pong.
     */
    fun onActiveHealth(
        nowMs: Long,
        isHealthy: Boolean,
        failure: VideoHealthFailure,
    ): QualityAction {
        if (isHealthy) {
            if (healthySinceMs == Long.MIN_VALUE) {
                healthySinceMs = nowMs
            }
            return QualityAction.None
        }

        healthySinceMs = Long.MIN_VALUE
        val hadStandby = state != QualityUpgradeState.Idle
        state = QualityUpgradeState.Idle

        if (failure != VideoHealthFailure.NONE) {
            val cappedTier = (currentTier - 1).coerceAtLeast(0)
            if (cappedTier < maxAllowedTier) {
                maxAllowedTier = cappedTier
            }
            if (currentTier > 0) {
                currentTier -= 1
                return QualityAction.StepDownTo(currentTier)
            }
        }
        return if (hadStandby) QualityAction.AbortStandby else QualityAction.None
    }

    /** Evaluates whether it is safe to pre-warm the next resolution tier in the background. */
    fun evaluateUpgrade(
        nowMs: Long,
        allowUpgrades: Boolean,
        activeHealthy: Boolean,
        masterPlaying: Boolean,
        activeBufferAheadMs: Long,
        remainingTrackMs: Long,
        estimatedBitrateBps: Long,
    ): QualityAction {
        if (!allowUpgrades || !activeHealthy || !masterPlaying) return QualityAction.None
        if (state != QualityUpgradeState.Idle) return QualityAction.None
        if (variants.size <= 1 || currentTier >= maxAllowedTier) return QualityAction.None
        if (upgradesCompleted >= MaxUpgradesPerTrack) return QualityAction.None
        if (healthySinceMs == Long.MIN_VALUE) return QualityAction.None

        val stabilityRequired = stabilityWindowMs(currentTier)
        if (nowMs - healthySinceMs < stabilityRequired) return QualityAction.None
        if (lastUpgradeAttemptMs != Long.MIN_VALUE && nowMs - lastUpgradeAttemptMs < UpgradeCooldownMs) {
            return QualityAction.None
        }
        if (activeBufferAheadMs < UpgradeMinActiveBufferMs) return QualityAction.None
        if (remainingTrackMs != C.TIME_UNSET && remainingTrackMs < UpgradeMinRemainingTrackMs) {
            return QualityAction.None
        }

        val nextTier = currentTier + 1
        val targetVariant = variants[nextTier]
        val safetyFactor = if (targetVariant.height > 520) HighTierBandwidthSafetyFactor else StandardTierBandwidthSafetyFactor
        val requiredBitrate = (targetVariant.estimatedBitrateBps * safetyFactor).toLong()
        if (estimatedBitrateBps < requiredBitrate) return QualityAction.None

        lastUpgradeAttemptMs = nowMs
        state = QualityUpgradeState.Prewarming(targetTier = nextTier, startedAtMs = nowMs)
        return QualityAction.StartPrewarm(nextTier)
    }

    /** Evaluates the standby pre-warming decoder until it is proven smooth+synced or aborted. */
    fun evaluateStandby(
        nowMs: Long,
        standbyHealthy: Boolean,
        standbyAbsDriftMs: Long,
        standbyFailed: Boolean,
    ): QualityAction {
        val prewarming = state as? QualityUpgradeState.Prewarming ?: return QualityAction.None
        if (standbyFailed || nowMs - prewarming.startedAtMs >= StandbyTimeoutMs) {
            maxAllowedTier = currentTier
            state = QualityUpgradeState.Idle
            return QualityAction.AbortStandby
        }
        if (standbyHealthy && abs(standbyAbsDriftMs) <= StandbySwapMaxDriftMs) {
            state = QualityUpgradeState.Swapping(prewarming.targetTier)
            return QualityAction.CommitSwap(prewarming.targetTier)
        }
        return QualityAction.None
    }

    /** Called once the 220ms visual dissolve from old tier to new tier finishes. */
    fun onSwapCompleted(nowMs: Long) {
        val swapping = state as? QualityUpgradeState.Swapping ?: return
        currentTier = swapping.targetTier
        upgradesCompleted++
        healthySinceMs = nowMs
        state = QualityUpgradeState.Idle
    }

    /** Called when playback is parked/released; keeps the learned [maxAllowedTier] ceiling for this track. */
    fun onParked() {
        state = QualityUpgradeState.Idle
        healthySinceMs = Long.MIN_VALUE
        // Re-start at fast-start tier 0 when waking from a cold release so reopen is instant too.
        currentTier = 0
    }

    private fun stabilityWindowMs(tier: Int): Long =
        if (tier == 0) FirstUpgradeStabilityMs else SubsequentUpgradeStabilityMs

    companion object {
        internal const val MaxUpgradesPerTrack = 2
        internal const val FirstUpgradeStabilityMs = 3_500L
        internal const val SubsequentUpgradeStabilityMs = 6_000L
        internal const val UpgradeCooldownMs = 6_000L
        internal const val UpgradeMinActiveBufferMs = 4_000L
        internal const val UpgradeMinRemainingTrackMs = 15_000L
        internal const val StandardTierBandwidthSafetyFactor = 2.2f
        internal const val HighTierBandwidthSafetyFactor = 2.5f
        internal const val StandbyTimeoutMs = 8_000L
        internal const val StandbySwapMaxDriftMs = 150L
    }
}
