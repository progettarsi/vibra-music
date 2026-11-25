/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj

import app.vibra.dj.analysis.ChromaKeyEstimator
import app.vibra.dj.db.DjTrackProfileEntity
import kotlin.math.abs

/**
 * Lightweight F3 tie-breaker (`0.00 .. 0.10`) for `custom-algo` queue steering (`QueueSteering.rerankUpcoming`).
 *
 * Uses strictly pre-cached Room DB `dj_track_profile` rows (`< 1 ms`, zero audio decode) to gently
 * favor harmonically and rhythmically compatible upcoming tracks when Auto DJ is enabled, without
 * ever overriding user taste/affinity.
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
