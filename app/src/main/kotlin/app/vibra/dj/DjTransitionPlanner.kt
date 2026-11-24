/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj

import app.vibra.dj.analysis.BeatGrid
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Analysis result for either the tail of an outgoing track or the head of an incoming track.
 *
 * All times are in absolute track milliseconds/seconds.
 */
data class TrackWindowAnalysis(
    val beatGrid: BeatGrid?,
    val firstAudibleMs: Long = 0L,
    val tailQuietStartMs: Long? = null,
)

/**
 * Planned Auto DJ transition between an outgoing and incoming track.
 */
data class DjTransitionPlan(
    val outStartMs: Long,
    val inStartMs: Long,
    val mixDurationMs: Long,
    val beatMatched: Boolean,
    val initialIncomingSpeed: Float,
    val useBassSwap: Boolean,
    val outgoingBpm: Double? = null,
    val incomingBpm: Double? = null,
    val outgoingBeatPeriodMs: Double? = null,
)

/**
 * Pure-Kotlin F1+F2 transition planner for Auto DJ.
 *
 * - **F1 (always available when Auto DJ is enabled):** picks smart exit/entry cue points that
 *   skip dead leading silence and trailing fade-out, and applies a smooth bass-swap curve at 240 Hz.
 * - **F2 (when both tracks have matchable beat grids within ±6% BPM, including 0.5x/2x octave fold):**
 *   aligns exit and entry to bars/beats, sets [DjTransitionPlan.initialIncomingSpeed] to match the
 *   outgoing tempo, ramps smoothly back to 1.0x over the second half of the mix, and provides gentle
 *   ±1.5% speed nudges if player drift exceeds ±8 ms.
 */
object DjTransitionPlanner {
    const val DEFAULT_DJ_DURATION_MS = 8_000L
    const val MIN_DJ_DURATION_MS = 3_500L
    const val MAX_DJ_DURATION_MS = 14_000L
    const val END_GUARD_MS = 350L
    const val MAX_TEMPO_RATIO_DELTA = 0.06
    const val MAX_NUDGE_DELTA = 0.015
    const val PHASE_DEADBAND_MS = 8.0

    fun plan(
        outgoingDurationMs: Long,
        incomingDurationMs: Long?,
        requestedDurationMs: Long,
        outgoing: TrackWindowAnalysis?,
        incoming: TrackWindowAnalysis?,
    ): DjTransitionPlan? {
        if (outgoingDurationMs <= MIN_DJ_DURATION_MS + END_GUARD_MS * 2) return null

        val targetDurationMs = requestedDurationMs.coerceIn(MIN_DJ_DURATION_MS, MAX_DJ_DURATION_MS)
        val outGrid = outgoing?.beatGrid
        val inGrid = incoming?.beatGrid

        // Effective audible end of outgoing track (avoid mixing over dead silence at the end).
        val effectiveOutEndMs =
            outgoing?.tailQuietStartMs
                ?.takeIf { it in (outgoingDurationMs - 20_000L).coerceAtLeast(MIN_DJ_DURATION_MS)..(outgoingDurationMs - END_GUARD_MS) }
                ?: (outgoingDurationMs - END_GUARD_MS)

        // Effective audible start of incoming track (skip leading silence up to 12 s).
        val maxInCueMs = incomingDurationMs?.let { (it / 4L).coerceAtMost(12_000L) } ?: 12_000L
        val safeInCueMs = (incoming?.firstAudibleMs ?: 0L).coerceIn(0L, maxInCueMs)

        // Check F2 beat-match eligibility.
        if (outGrid != null && inGrid != null && outGrid.isBeatMatchable && inGrid.isBeatMatchable) {
            val matchedIncomingBpm = foldTempoToNearestOctave(inGrid.bpm, outGrid.bpm)
            val ratio = outGrid.bpm / matchedIncomingBpm
            if (abs(ratio - 1.0) <= MAX_TEMPO_RATIO_DELTA) {
                val beatPeriodMs = 60_000.0 / outGrid.bpm
                // Choose a bar-aligned mix length (multiple of 4 beats: 8, 12, 16, 24, or 32 beats).
                val rawBeats = (targetDurationMs / beatPeriodMs).roundToInt()
                val barBeats = ((rawBeats + 2) / 4 * 4).coerceIn(8, 32)
                var mixMs = (barBeats * beatPeriodMs).roundToLong()
                    .coerceIn(MIN_DJ_DURATION_MS, MAX_DJ_DURATION_MS)

                val desiredOutStartSec = ((effectiveOutEndMs - mixMs).coerceAtLeast(0L)) / 1000.0
                val snappedOutStartSec = snapToBarOrBeat(outGrid, desiredOutStartSec)
                val outStartMs = (snappedOutStartSec * 1000.0).roundToLong()
                    .coerceIn(0L, (outgoingDurationMs - MIN_DJ_DURATION_MS - END_GUARD_MS).coerceAtLeast(0L))

                // Re-clamp mix duration so it never runs past outgoingDurationMs - END_GUARD_MS.
                mixMs = mixMs.coerceAtMost(outgoingDurationMs - END_GUARD_MS - outStartMs)

                val inStartSec = snapIncomingCue(inGrid, safeInCueMs / 1000.0, maxInCueMs / 1000.0)
                val inStartMs = (inStartSec * 1000.0).roundToLong().coerceIn(0L, maxInCueMs)

                if (mixMs >= MIN_DJ_DURATION_MS) {
                    return DjTransitionPlan(
                        outStartMs = outStartMs,
                        inStartMs = inStartMs,
                        mixDurationMs = mixMs,
                        beatMatched = true,
                        initialIncomingSpeed = ratio.toFloat().coerceIn(0.94f, 1.06f),
                        useBassSwap = true,
                        outgoingBpm = outGrid.bpm,
                        incomingBpm = matchedIncomingBpm,
                        outgoingBeatPeriodMs = beatPeriodMs,
                    )
                }
            }
        }

        // F1 fallback: smart cue points (silence trim + bass swap), no tempo change.
        val mixMs = targetDurationMs.coerceAtMost(effectiveOutEndMs.coerceAtLeast(MIN_DJ_DURATION_MS))
            .coerceAtMost(outgoingDurationMs - END_GUARD_MS)
        if (mixMs < MIN_DJ_DURATION_MS) return null
        val outStartMs = (effectiveOutEndMs - mixMs).coerceAtLeast(0L)

        return DjTransitionPlan(
            outStartMs = outStartMs,
            inStartMs = safeInCueMs,
            mixDurationMs = mixMs,
            beatMatched = false,
            initialIncomingSpeed = 1.0f,
            useBassSwap = true,
            outgoingBpm = outGrid?.bpm,
            incomingBpm = inGrid?.bpm,
            outgoingBeatPeriodMs = outGrid?.let { 60_000.0 / it.bpm },
        )
    }

    /**
     * Folds [candidateBpm] by 0.5x or 2x if that brings it closer to [referenceBpm].
     */
    internal fun foldTempoToNearestOctave(candidateBpm: Double, referenceBpm: Double): Double {
        var best = candidateBpm
        var bestDiff = abs(candidateBpm - referenceBpm)
        for (factor in doubleArrayOf(0.5, 2.0)) {
            val folded = candidateBpm * factor
            val diff = abs(folded - referenceBpm)
            if (diff < bestDiff) {
                bestDiff = diff
                best = folded
            }
        }
        return best
    }

    /**
     * Returns `(outgoingBassGain, incomingBassGain)` for a normalized transition [progress] in `0..1`.
     * Outgoing keeps bass through `0.40`, swaps smoothly over `0.40..0.60`, incoming owns bass after `0.60`.
     */
    fun bassSwapGains(progress: Float): Pair<Float, Float> {
        val p = progress.coerceIn(0f, 1f)
        val swap = ((p - 0.40f) / 0.20f).coerceIn(0f, 1f)
        // Smoothstep S-curve for an inaudible handoff.
        val smooth = swap * swap * (3f - 2f * swap)
        return (1f - smooth) to smooth
    }

    /**
     * Computes incoming deck playback speed at [progress] in `0..1`: holds [initialSpeed] during
     * the beat-matched overlap (`0..0.55`), then smoothly eases back to `1.0f` over `0.55..1.0`.
     */
    fun speedAtProgress(initialSpeed: Float, progress: Float): Float {
        if (abs(initialSpeed - 1f) < 0.001f) return 1f
        val p = progress.coerceIn(0f, 1f)
        if (p <= 0.55f) return initialSpeed
        val t = ((p - 0.55f) / 0.45f).coerceIn(0f, 1f)
        val smooth = t * t * (3f - 2f * t)
        return initialSpeed + (1f - initialSpeed) * smooth
    }

    /**
     * Applies a gentle ±1.5% speed nudge when [phaseErrorMs] exceeds [PHASE_DEADBAND_MS].
     * Positive [phaseErrorMs] means the incoming deck is behind and needs a tiny speedup.
     */
    fun phaseNudgeSpeed(baseSpeed: Float, phaseErrorMs: Double): Float {
        if (abs(phaseErrorMs) <= PHASE_DEADBAND_MS) return baseSpeed
        val nudge = (phaseErrorMs / 800.0).coerceIn(-MAX_NUDGE_DELTA, MAX_NUDGE_DELTA)
        return (baseSpeed * (1.0 + nudge)).toFloat().coerceIn(0.92f, 1.08f)
    }

    private fun snapToBarOrBeat(grid: BeatGrid, targetSec: Double): Double {
        if (grid.beatsSec.isEmpty()) return targetSec
        val downbeatOffset = grid.downbeat.takeIf { it in grid.beatsSec.indices }
        var best = grid.nearestGridBeatSec(targetSec)
        if (downbeatOffset != null) {
            var bestDist = Double.MAX_VALUE
            var i = downbeatOffset
            while (i < grid.beatsSec.size) {
                val t = grid.beatsSec[i]
                val d = abs(t - targetSec)
                if (d < bestDist) {
                    bestDist = d
                    best = t
                }
                i += 4
            }
        }
        return best
    }

    private fun snapIncomingCue(grid: BeatGrid, minCueSec: Double, maxCueSec: Double): Double {
        if (grid.beatsSec.isEmpty()) return minCueSec
        val downbeatOffset = grid.downbeat.takeIf { it in grid.beatsSec.indices }
        if (downbeatOffset != null) {
            var i = downbeatOffset
            while (i < grid.beatsSec.size) {
                val t = grid.beatsSec[i]
                if (t >= minCueSec - 0.15 && t <= maxCueSec) return t.coerceAtLeast(0.0)
                i += 4
            }
        }
        for (t in grid.beatsSec) {
            if (t >= minCueSec - 0.15 && t <= maxCueSec) return t.coerceAtLeast(0.0)
        }
        return minCueSec
    }
}
