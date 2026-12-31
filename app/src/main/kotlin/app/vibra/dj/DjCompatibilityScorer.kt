/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj

import app.vibra.dj.analysis.ChromaKeyEstimator
import app.vibra.dj.db.DjTrackProfileEntity
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Lightweight DJ transition compatibility scoring using strictly pre-cached Room DB
 * `dj_track_profile` rows (`< 1 ms`, zero audio decode):
 * - [bonusBetween] / [scoreBatch]: 1-hop F3 tie-breaker (`0.00 .. 0.10`).
 * - [transitionQualityBetween]: rich multi-dimensional (`0.00 .. 1.00`) pairwise quality
 *   (BPM + beat reliability, Camelot/Chroma harmony, energy & LUFS continuity, vocal clearance,
 *   and percussive texture) used by [DjPlaylistLookahead].
 */
object DjCompatibilityScorer {
    const val MAX_BONUS = 0.10

    fun bonusBetween(
        anchor: DjTrackProfileEntity,
        candidate: DjTrackProfileEntity,
    ): Double {
        var score = 0.0

        // 1. Tempo compatibility (0.00 .. 0.05) after 0.5x / 2.0x octave fold.
        val anchorBpm = anchor.tailBpm ?: anchor.bpm
        val candBpm = candidate.headBpm ?: candidate.bpm
        if (anchorBpm != null && candBpm != null && anchorBpm > 0.0 && candBpm > 0.0) {
            val folded = DjTransitionPlanner.foldTempoToNearestOctave(candBpm, anchorBpm)
            val delta = abs(anchorBpm / folded - 1.0)
            score +=
                when {
                    delta <= DjTransitionPlanner.MAX_DIRECT_TEMPO_DELTA -> 0.05 * (1.0 - delta / DjTransitionPlanner.MAX_DIRECT_TEMPO_DELTA * 0.4)
                    delta <= DjTransitionPlanner.MAX_SHARED_BRIDGE_TEMPO_DELTA -> 0.02
                    else -> 0.0
                }
        }

        // 2. Harmonic compatibility (0.00 .. 0.05) via Camelot Wheel + 12-bin Chroma.
        val harmonic =
            ChromaKeyEstimator.harmonicCompatibility(
                keyA = anchor.camelotKey,
                confA = anchor.keyConfidence,
                chromaA = anchor.tailChroma12,
                keyB = candidate.camelotKey,
                confB = candidate.keyConfidence,
                chromaB = candidate.headChroma12,
            )
        score += 0.05 * ((harmonic - 0.35f) / 0.65f).coerceIn(0f, 1f)

        return score.coerceIn(0.0, MAX_BONUS)
    }

    /**
     * Evaluates overall musical mixability (`0.0 .. 1.0`) from [anchor]'s outro into [candidate]'s
     * intro using pre-cached Room profile fields only (zero audio decoding).
     */
    fun transitionQualityBetween(
        anchor: DjTrackProfileEntity,
        candidate: DjTrackProfileEntity,
        style: AutoDjStyle = AutoDjStyle.DEFAULT,
    ): Double {
        val anchorReliableBeat = isReliableBeatProfile(anchor)
        val candReliableBeat = isReliableBeatProfile(candidate)
        val anchorPerc = tailPercussiveness(anchor)
        val candPerc = headPercussiveness(candidate)

        // 1. Tempo & beatmatch feasibility (0.0 .. 1.0)
        val anchorBpm = anchor.tailBpm ?: anchor.bpm
        val candBpm = candidate.headBpm ?: candidate.bpm
        val tempoScore =
            if (anchorBpm != null && candBpm != null && anchorBpm in 40.0..240.0 && candBpm in 40.0..240.0) {
                val folded = DjTransitionPlanner.foldTempoToNearestOctave(candBpm, anchorBpm)
                val delta = abs(anchorBpm / folded - 1.0)
                val rawTempo =
                    when {
                        delta <= DjTransitionPlanner.MAX_DIRECT_TEMPO_DELTA -> {
                            val slope = if (style == AutoDjStyle.SMOOTH) 0.30 else 0.20
                            1.0 - (delta / DjTransitionPlanner.MAX_DIRECT_TEMPO_DELTA) * slope
                        }
                        delta <= DjTransitionPlanner.MAX_SHARED_BRIDGE_TEMPO_DELTA -> {
                            val frac = (delta - DjTransitionPlanner.MAX_DIRECT_TEMPO_DELTA) /
                                (DjTransitionPlanner.MAX_SHARED_BRIDGE_TEMPO_DELTA - DjTransitionPlanner.MAX_DIRECT_TEMPO_DELTA)
                            0.74 - frac * 0.26
                        }
                        delta <= 0.18 -> {
                            val frac = (delta - DjTransitionPlanner.MAX_SHARED_BRIDGE_TEMPO_DELTA) / 0.08
                            0.44 - frac * 0.28
                        }
                        else -> 0.08
                    }
                if (anchorReliableBeat && candReliableBeat) {
                    rawTempo
                } else {
                    // Unreliable/rubato grid: temper extreme rewards and penalties toward neutral texture match.
                    0.55 * rawTempo + 0.45 * (1.0 - abs(anchorPerc - candPerc).toDouble()).coerceIn(0.15, 0.85)
                }
            } else {
                // Missing BPM on one/both tracks: pair ambient with ambient rather than slamming into club tracks.
                (0.55 - abs(anchorPerc - candPerc) * 0.55).coerceIn(0.15, 0.65)
            }

        // 2. Harmonic compatibility via Camelot Wheel + 12-bin Chroma (0.0 .. 1.0)
        val harmonicScore =
            ChromaKeyEstimator.harmonicCompatibility(
                keyA = anchor.camelotKey,
                confA = anchor.keyConfidence,
                chromaA = anchor.tailChroma12,
                keyB = candidate.camelotKey,
                confB = candidate.keyConfidence,
                chromaB = candidate.headChroma12,
            ).toDouble().coerceIn(0.0, 1.0)

        // 3. Energy & loudness continuity (tail exit -> head entry, 0.0 .. 1.0)
        val outEnergy = tailExitEnergy(anchor)
        val inEnergy = headEntryEnergy(candidate)
        val energyDiff = inEnergy - outEnergy
        val energyContinuity =
            when (style) {
                AutoDjStyle.SMOOTH -> (1.0 - abs(energyDiff) * 1.45).coerceIn(0.10, 1.0)
                AutoDjStyle.DYNAMIC -> {
                    // Rewards continuity or gentle upward lift (+0.00..+0.20), penalizes sudden drops.
                    val effectiveGap = if (energyDiff in 0.0..0.20) energyDiff * 0.45 else abs(energyDiff)
                    (1.0 - effectiveGap * 1.35).coerceIn(0.10, 1.0)
                }
                AutoDjStyle.IMPACT -> {
                    val effectiveGap = if (energyDiff in 0.0..0.30) energyDiff * 0.35 else abs(energyDiff)
                    val dropBonus = if (candidate.inFullDropMs != null && inEnergy >= 0.45) 0.10 else 0.0
                    (1.0 - effectiveGap * 1.25 + dropBonus).coerceIn(0.10, 1.0)
                }
            }
        val lufsPenalty =
            if (anchor.tailLufs != null && candidate.headLufs != null &&
                anchor.tailLufs.isFinite() && candidate.headLufs.isFinite()
            ) {
                ((abs(anchor.tailLufs - candidate.headLufs) - 4.0) / 14.0).coerceIn(0.0, 0.25)
            } else {
                0.0
            }
        val energyScore = (energyContinuity - lufsPenalty).coerceIn(0.0, 1.0)

        // 4. Vocal clearance + percussive texture compatibility (0.0 .. 1.0)
        val outInstMs =
            anchor.lastVocalEndMs?.let { (anchor.durationMs - it).coerceAtLeast(0L) }
                ?: if (anchor.hasTailProfile) 12_000L else 6_000L
        val inInstMs =
            candidate.inVocalEntryMs?.coerceAtLeast(0L)
                ?: if (candidate.hasHeadProfile) 10_000L else 6_000L
        val vocalRoomSec = (outInstMs + inInstMs) / 1_000.0
        val vocalScore =
            when {
                vocalRoomSec >= 10.0 -> 1.0
                vocalRoomSec >= 5.0 -> 0.65 + (vocalRoomSec - 5.0) / 5.0 * 0.35
                else -> (0.25 + (vocalRoomSec / 5.0) * 0.40).coerceIn(0.20, 0.65)
            }
        val textureScore = (1.0 - abs(anchorPerc - candPerc) * 1.35).coerceIn(0.15, 1.0)
        val blendabilityScore = 0.55 * vocalScore + 0.45 * textureScore

        val (wTempo, wHarmonic, wEnergy, wBlend) =
            when (style) {
                AutoDjStyle.SMOOTH -> doubleArrayOf(0.26, 0.26, 0.28, 0.20)
                AutoDjStyle.DYNAMIC -> doubleArrayOf(0.32, 0.24, 0.24, 0.20)
                AutoDjStyle.IMPACT -> doubleArrayOf(0.34, 0.20, 0.28, 0.18)
            }
        return (wTempo * tempoScore + wHarmonic * harmonicScore + wEnergy * energyScore + wBlend * blendabilityScore)
            .coerceIn(0.0, 1.0)
    }

    internal fun tailExitEnergy(profile: DjTrackProfileEntity): Double =
        curveSliceMean(profile.tailEnergyCurve, fromEnd = true, bins = 30, fallback = 0.50)

    internal fun headEntryEnergy(profile: DjTrackProfileEntity): Double =
        curveSliceMean(profile.headEnergyCurve, fromEnd = false, bins = 30, fallback = 0.50)

    internal fun tailPercussiveness(profile: DjTrackProfileEntity): Double =
        curveSliceMean(profile.tailPercCurve, fromEnd = true, bins = 40, fallback = 0.35)

    internal fun headPercussiveness(profile: DjTrackProfileEntity): Double =
        curveSliceMean(profile.headPercCurve, fromEnd = false, bins = 40, fallback = 0.35)

    internal fun isUsefulProfile(profile: DjTrackProfileEntity): Boolean =
        (profile.bpm != null && profile.bpm in 40.0..240.0) ||
            profile.camelotKey >= 0 ||
            profile.headEnergyCurve.isNotEmpty() ||
            profile.tailEnergyCurve.isNotEmpty()

    private fun isReliableBeatProfile(profile: DjTrackProfileEntity): Boolean =
        profile.beatConfidence >= 0.28f && profile.gridJitterMs < 18f

    private fun curveSliceMean(
        curve: ByteArray,
        fromEnd: Boolean,
        bins: Int,
        fallback: Double,
    ): Double {
        if (curve.isEmpty()) return fallback
        val count = min(curve.size, max(1, bins))
        val start = if (fromEnd) curve.size - count else 0
        var sum = 0.0
        for (i in start until start + count) {
            sum += (curve[i].toInt() and 0xFF) / 255.0
        }
        return sum / count
    }

    private operator fun DoubleArray.component1() = this[0]
    private operator fun DoubleArray.component2() = this[1]
    private operator fun DoubleArray.component3() = this[2]
    private operator fun DoubleArray.component4() = this[3]

    fun scoreBatch(
        anchor: DjTrackProfileEntity?,
        candidates: List<DjTrackProfileEntity>,
    ): Map<String, Double> {
        if (anchor == null || candidates.isEmpty()) return emptyMap()
        val result = HashMap<String, Double>(candidates.size)
        for (cand in candidates) {
            if (cand.mediaId == anchor.mediaId) continue
            val b = bonusBetween(anchor, cand)
            if (b > 0.001) result[cand.mediaId] = b
        }
        return result
    }
}
