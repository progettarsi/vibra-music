/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj

import app.vibra.dj.db.DjTrackProfileEntity
import kotlin.math.abs
import kotlin.math.min

/**
 * Candidate track passed from automatic queue steering into [DjPlaylistLookahead].
 *
 * [baseScore] carries the listener-taste score from `AlgoEngine` so musical flow refines the
 * next 3–5 tracks without overriding taste, artist diversity, or discovery pacing.
 */
data class LookaheadCandidate(
    val mediaId: String,
    val baseScore: Double,
    val artistIds: List<String> = emptyList(),
    val discovery: Boolean = false,
)

/** Result of multi-step playlist lookahead planning over the upcoming automatic queue. */
data class LookaheadPlan(
    /** Strict permutation of `0 until candidates.size` (prefix of [horizonCount] optimized, rest preserved). */
    val orderedIndices: List<Int>,
    /** Actual lookahead depth evaluated (0 when profile coverage is insufficient). */
    val horizonCount: Int,
    /** Mean pairwise transition quality (`0.0 .. 1.0`) across the planned path. */
    val meanTransitionQuality: Double,
    /** True when the lookahead path beat the baseline prefix by at least the hysteresis margin. */
    val improved: Boolean,
)

/**
 * P2 Multi-Step Playlist Lookahead (`3–5` upcoming tracks, `< 1 ms`, zero audio decode).
 *
 * Runs a bounded beam search over pre-cached Room [DjTrackProfileEntity] rows for the top
 * `AlgoEngine`-approved candidates, optimizing a continuous musical progression:
 * - Listener taste ([LookaheadCandidate.baseScore]) remains the primary ranking force.
 * - Pairwise transition quality ([DjCompatibilityScorer.transitionQualityBetween]): BPM/octave,
 *   Camelot/Chroma harmony, energy & LUFS continuity, vocal clearance, and percussive texture.
 * - Multi-step arc smoothness: rewards steady or monotonic BPM and energy progression across
 *   3–5 tracks while penalizing tempo/energy whipsaw (`A -> B -> C` zig-zag).
 * - Preserves editorial rules: no same artist back-to-back, no discovery opening or back-to-back,
 *   neutral score for unanalyzed tracks so new songs are never buried, and strict hysteresis to
 *   avoid needless ExoPlayer queue churn.
 *
 * Callers MUST pass only eligible automatic-queue tracks (never current track, next-up track,
 * `userQueued` tracks, or manually ordered playlists).
 */
object DjPlaylistLookahead {
    const val MIN_HORIZON = 3
    const val DEFAULT_HORIZON = 4
    const val MAX_HORIZON = 5
    const val DEFAULT_POOL_SIZE = 14
    const val DEFAULT_BEAM_WIDTH = 10

    /** Neutral transition quality for tracks without a cached DJ profile (never penalizes new tracks). */
    private const val NEUTRAL_QUALITY = 0.48

    /** Calibrated against `AlgoEngine` taste score (~0..2) so DJ flow refines without hijacking taste. */
    private const val DJ_TRANSITION_WEIGHT = 0.14
    private const val ARTIST_CLASH_PENALTY = 1.0
    private const val MIN_IMPROVEMENT_PER_STEP = 0.015
    private const val MIN_QUALITY_GAIN_PER_STEP = 0.035

    private class BeamState(
        val path: IntArray,
        val mask: Long,
        val totalObjective: Double,
        val qualitySum: Double,
        val artistClashes: Int,
        val prevBpm: Double?,
        val prevBpmDir: Int,
        val prevEnergy: Double?,
        val prevEnergyDir: Int,
    )

    fun planIndices(
        anchorProfile: DjTrackProfileEntity?,
        previousArtists: List<String>,
        candidates: List<LookaheadCandidate>,
        profilesById: Map<String, DjTrackProfileEntity>,
        style: AutoDjStyle = AutoDjStyle.DEFAULT,
        horizon: Int = DEFAULT_HORIZON,
        poolSize: Int = DEFAULT_POOL_SIZE,
        beamWidth: Int = DEFAULT_BEAM_WIDTH,
    ): LookaheadPlan {
        val identity = List(candidates.size) { it }
        if (candidates.size < MIN_HORIZON || anchorProfile == null || !DjCompatibilityScorer.isUsefulProfile(anchorProfile)) {
            return LookaheadPlan(identity, horizonCount = 0, meanTransitionQuality = 0.0, improved = false)
        }

        val effPool = min(candidates.size, poolSize.coerceIn(MIN_HORIZON, 24))
        val effHorizon = min(effPool, horizon.coerceIn(MIN_HORIZON, MAX_HORIZON))
        val effBeam = beamWidth.coerceIn(4, 24)

        // Require at least 2 candidates with cached DJ profiles in the active pool before reordering.
        val poolProfiles = Array<DjTrackProfileEntity?>(effPool) { idx ->
            profilesById[candidates[idx].mediaId]?.takeIf(DjCompatibilityScorer::isUsefulProfile)
        }
        var cachedCount = 0
        for (p in poolProfiles) if (p != null) cachedCount++
        if (cachedCount < 2) {
            return LookaheadPlan(identity, horizonCount = 0, meanTransitionQuality = 0.0, improved = false)
        }

        // Precompute anchor -> pool and pool -> pool pairwise transition quality matrices (< 0.2 ms).
        val anchorToPool = DoubleArray(effPool) { j ->
            val p = poolProfiles[j]
            if (p != null) DjCompatibilityScorer.transitionQualityBetween(anchorProfile, p, style) else NEUTRAL_QUALITY
        }
        val pairQuality = Array(effPool) { i ->
            val pi = poolProfiles[i]
            DoubleArray(effPool) { j ->
                if (i == j) {
                    0.0
                } else {
                    val pj = poolProfiles[j]
                    if (pi != null && pj != null) {
                        DjCompatibilityScorer.transitionQualityBetween(pi, pj, style)
                    } else {
                        NEUTRAL_QUALITY
                    }
                }
            }
        }

        // Precompute pool BPMs & tail/head energies for multi-step progression arc continuity.
        val anchorBpm = anchorProfile.tailBpm ?: anchorProfile.bpm
        val anchorEnergy = DjCompatibilityScorer.tailExitEnergy(anchorProfile)
        val poolHeadBpm = Array<Double?>(effPool) { i -> poolProfiles[i]?.let { it.headBpm ?: it.bpm } }
        val poolTailBpm = Array<Double?>(effPool) { i -> poolProfiles[i]?.let { it.tailBpm ?: it.bpm } }
        val poolHeadEnergy = Array<Double?>(effPool) { i -> poolProfiles[i]?.let(DjCompatibilityScorer::headEntryEnergy) }
        val poolTailEnergy = Array<Double?>(effPool) { i -> poolProfiles[i]?.let(DjCompatibilityScorer::tailExitEnergy) }

        // Evaluate the unmodified baseline prefix `0, 1, ..., effHorizon - 1` under the exact same objective.
        val baseline =
            evaluateFixedPath(
                indices = IntArray(effHorizon) { it },
                candidates = candidates,
                previousArtists = previousArtists,
                anchorToPool = anchorToPool,
                pairQuality = pairQuality,
                anchorBpm = anchorBpm,
                anchorEnergy = anchorEnergy,
                poolHeadBpm = poolHeadBpm,
                poolTailBpm = poolTailBpm,
                poolHeadEnergy = poolHeadEnergy,
                poolTailEnergy = poolTailEnergy,
            )

        // Step 0 beam initialization (anchor -> first lookahead slot).
        // Preserve Curation.arrange's exact discovery slot pattern (safe stays safe, discovery stays discovery)
        // and enforce hard artist separation whenever any non-clashing slot-compatible candidate exists.
        val slot0Discovery = candidates[0].discovery
        val slot0BaselineScore = candidates[0].baseScore
        val slot0HasNonClashing =
            hasNonClashingCandidate(
                effPool = effPool,
                mask = 0L,
                candidates = candidates,
                wantDiscovery = slot0Discovery,
                lastArtists = previousArtists,
            )
        var beam = ArrayList<BeamState>(effPool)
        for (idx in 0 until effPool) {
            val cand = candidates[idx]
            if (cand.discovery != slot0Discovery) continue
            if (slot0HasNonClashing && hasArtistOverlap(cand.artistIds, previousArtists)) continue
            val q = anchorToPool[idx]
            val stepScore =
                stepObjective(
                    step = 0,
                    cand = cand,
                    slotBaselineScore = slot0BaselineScore,
                    lastArtists = previousArtists,
                    transitionQuality = q,
                    prevBpm = anchorBpm,
                    nextBpm = poolHeadBpm[idx],
                    prevBpmDir = 0,
                    prevEnergy = anchorEnergy,
                    nextEnergy = poolHeadEnergy[idx],
                    prevEnergyDir = 0,
                )
            beam.add(
                BeamState(
                    path = intArrayOf(idx),
                    mask = 1L shl idx,
                    totalObjective = stepScore.objective,
                    qualitySum = q,
                    artistClashes = if (hasArtistOverlap(cand.artistIds, previousArtists)) 1 else 0,
                    prevBpm = poolTailBpm[idx],
                    prevBpmDir = stepScore.bpmDir,
                    prevEnergy = poolTailEnergy[idx],
                    prevEnergyDir = stepScore.energyDir,
                ),
            )
        }
        beam.sortByDescending { it.totalObjective }
        if (beam.size > effBeam) {
            beam = ArrayList(beam.subList(0, effBeam))
        }

        // Steps 1 .. effHorizon - 1 beam expansion.
        for (step in 1 until effHorizon) {
            val wantDiscovery = candidates[step].discovery
            val slotBaselineScore = candidates[step].baseScore
            val nextBeam = ArrayList<BeamState>(beam.size * effPool)
            for (state in beam) {
                val prevIdx = state.path[step - 1]
                val prevCand = candidates[prevIdx]
                val hasNonClashing =
                    hasNonClashingCandidate(
                        effPool = effPool,
                        mask = state.mask,
                        candidates = candidates,
                        wantDiscovery = wantDiscovery,
                        lastArtists = prevCand.artistIds,
                    )
                for (idx in 0 until effPool) {
                    if ((state.mask and (1L shl idx)) != 0L) continue
                    val cand = candidates[idx]
                    if (cand.discovery != wantDiscovery) continue
                    if (hasNonClashing && hasArtistOverlap(cand.artistIds, prevCand.artistIds)) continue
                    val q = pairQuality[prevIdx][idx]
                    val stepScore =
                        stepObjective(
                            step = step,
                            cand = cand,
                            slotBaselineScore = slotBaselineScore,
                            lastArtists = prevCand.artistIds,
                            transitionQuality = q,
                            prevBpm = state.prevBpm,
                            nextBpm = poolHeadBpm[idx],
                            prevBpmDir = state.prevBpmDir,
                            prevEnergy = state.prevEnergy,
                            nextEnergy = poolHeadEnergy[idx],
                            prevEnergyDir = state.prevEnergyDir,
                        )
                    val newPath = IntArray(step + 1)
                    System.arraycopy(state.path, 0, newPath, 0, step)
                    newPath[step] = idx
                    nextBeam.add(
                        BeamState(
                            path = newPath,
                            mask = state.mask or (1L shl idx),
                            totalObjective = state.totalObjective + stepScore.objective,
                            qualitySum = state.qualitySum + q,
                            artistClashes = state.artistClashes + if (hasArtistOverlap(cand.artistIds, prevCand.artistIds)) 1 else 0,
                            prevBpm = poolTailBpm[idx],
                            prevBpmDir = stepScore.bpmDir,
                            prevEnergy = poolTailEnergy[idx],
                            prevEnergyDir = stepScore.energyDir,
                        ),
                    )
                }
            }
            if (nextBeam.isEmpty()) break
            nextBeam.sortByDescending { it.totalObjective }
            beam = if (nextBeam.size > effBeam) ArrayList(nextBeam.subList(0, effBeam)) else nextBeam
        }

        val best = beam.firstOrNull() ?: return LookaheadPlan(identity, effHorizon, baseline.qualitySum / effHorizon, false)
        if (best.path.size != effHorizon) {
            return LookaheadPlan(identity, effHorizon, baseline.qualitySum / effHorizon, false)
        }
        val margin = MIN_IMPROVEMENT_PER_STEP * effHorizon
        val minQualityGain = MIN_QUALITY_GAIN_PER_STEP * effHorizon
        val sameAsBaseline = best.path.indices.all { best.path[it] == it }
        val resolvesArtistClash =
            best.artistClashes < baseline.artistClashes &&
                best.qualitySum >= baseline.qualitySum - 0.04 * effHorizon
        if (sameAsBaseline ||
            best.totalObjective < baseline.totalObjective + margin ||
            (!resolvesArtistClash && best.qualitySum < baseline.qualitySum + minQualityGain)
        ) {
            return LookaheadPlan(
                orderedIndices = identity,
                horizonCount = effHorizon,
                meanTransitionQuality = baseline.qualitySum / effHorizon,
                improved = false,
            )
        }

        // Strict permutation: chosen K-step lookahead prefix + untouched remainder in original order.
        val used = BooleanArray(candidates.size)
        val ordered = ArrayList<Int>(candidates.size)
        for (idx in best.path) {
            ordered.add(idx)
            used[idx] = true
        }
        for (i in candidates.indices) {
            if (!used[i]) ordered.add(i)
        }
        return LookaheadPlan(
            orderedIndices = ordered,
            horizonCount = effHorizon,
            meanTransitionQuality = best.qualitySum / effHorizon,
            improved = true,
        )
    }

    private data class StepEval(
        val objective: Double,
        val bpmDir: Int,
        val energyDir: Int,
    )

    private fun evaluateFixedPath(
        indices: IntArray,
        candidates: List<LookaheadCandidate>,
        previousArtists: List<String>,
        anchorToPool: DoubleArray,
        pairQuality: Array<DoubleArray>,
        anchorBpm: Double?,
        anchorEnergy: Double,
        poolHeadBpm: Array<Double?>,
        poolTailBpm: Array<Double?>,
        poolHeadEnergy: Array<Double?>,
        poolTailEnergy: Array<Double?>,
    ): BeamState {
        var total = 0.0
        var qSum = 0.0
        var clashes = 0
        var lastArtists = previousArtists
        var prevBpm = anchorBpm
        var prevBpmDir = 0
        var prevEnergy: Double? = anchorEnergy
        var prevEnergyDir = 0
        var mask = 0L

        for (step in indices.indices) {
            val idx = indices[step]
            val cand = candidates[idx]
            val q = if (step == 0) anchorToPool[idx] else pairQuality[indices[step - 1]][idx]
            if (hasArtistOverlap(cand.artistIds, lastArtists)) clashes++
            val eval =
                stepObjective(
                    step = step,
                    cand = cand,
                    slotBaselineScore = candidates[step].baseScore,
                    lastArtists = lastArtists,
                    transitionQuality = q,
                    prevBpm = prevBpm,
                    nextBpm = poolHeadBpm[idx],
                    prevBpmDir = prevBpmDir,
                    prevEnergy = prevEnergy,
                    nextEnergy = poolHeadEnergy[idx],
                    prevEnergyDir = prevEnergyDir,
                )
            total += eval.objective
            qSum += q
            mask = mask or (1L shl idx)
            lastArtists = cand.artistIds
            prevBpm = poolTailBpm[idx]
            prevBpmDir = eval.bpmDir
            prevEnergy = poolTailEnergy[idx]
            prevEnergyDir = eval.energyDir
        }

        return BeamState(indices, mask, total, qSum, clashes, prevBpm, prevBpmDir, prevEnergy, prevEnergyDir)
    }

    private fun hasArtistOverlap(a: List<String>, b: List<String>): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        return a.any { it in b }
    }

    private fun hasNonClashingCandidate(
        effPool: Int,
        mask: Long,
        candidates: List<LookaheadCandidate>,
        wantDiscovery: Boolean,
        lastArtists: List<String>,
    ): Boolean {
        for (idx in 0 until effPool) {
            if ((mask and (1L shl idx)) != 0L) continue
            val c = candidates[idx]
            if (c.discovery == wantDiscovery && !hasArtistOverlap(c.artistIds, lastArtists)) {
                return true
            }
        }
        return false
    }

    private fun stepObjective(
        step: Int,
        cand: LookaheadCandidate,
        slotBaselineScore: Double,
        lastArtists: List<String>,
        transitionQuality: Double,
        prevBpm: Double?,
        nextBpm: Double?,
        prevBpmDir: Int,
        prevEnergy: Double?,
        nextEnergy: Double?,
        prevEnergyDir: Int,
    ): StepEval {
        // Gentle horizon discount keeps earlier slots slightly tighter to listener taste while still
        // looking ahead to avoid dead-end BPM/key/energy corners on tracks 3–5.
        val discount = 1.0 - step * 0.06
        // One-sided taste protection: penalizes demoting a slot to a lower-scoring track without
        // awarding a windfall for undoing Curation.arrange's artist/discovery spacing.
        val tastePenalty = (slotBaselineScore - cand.baseScore).coerceAtLeast(0.0)
        var obj = transitionQuality * DJ_TRANSITION_WEIGHT * discount - tastePenalty * discount

        // Fallback artist-clash penalty (only reachable when every remaining pool track shares an artist).
        if (hasArtistOverlap(cand.artistIds, lastArtists)) {
            obj -= ARTIST_CLASH_PENALTY
        }

        // Multi-step BPM progression arc (rewards smooth monotonic drift, penalizes whipsaw zig-zag).
        var newBpmDir = 0
        if (prevBpm != null && nextBpm != null && prevBpm in 40.0..240.0 && nextBpm in 40.0..240.0) {
            val folded = DjTransitionPlanner.foldTempoToNearestOctave(nextBpm, prevBpm)
            val pctDiff = (folded - prevBpm) / prevBpm
            newBpmDir =
                when {
                    pctDiff > 0.025 -> 1
                    pctDiff < -0.025 -> -1
                    else -> 0
                }
            if (step >= 1 && prevBpmDir != 0 && newBpmDir != 0) {
                if (newBpmDir == prevBpmDir && abs(pctDiff) <= 0.09) {
                    obj += 0.022 * discount
                } else if (newBpmDir == -prevBpmDir && abs(pctDiff) >= 0.05) {
                    obj -= 0.028 * discount
                }
            }
        }

        // Multi-step energy progression arc (rewards smooth energy curve, penalizes sawtooth oscillation).
        var newEnergyDir = 0
        if (prevEnergy != null && nextEnergy != null) {
            val eDiff = nextEnergy - prevEnergy
            newEnergyDir =
                when {
                    eDiff > 0.12 -> 1
                    eDiff < -0.12 -> -1
                    else -> 0
                }
            if (step >= 1 && prevEnergyDir != 0 && newEnergyDir != 0) {
                if (newEnergyDir == prevEnergyDir) {
                    obj += 0.014 * discount
                } else if (newEnergyDir == -prevEnergyDir && abs(eDiff) >= 0.18) {
                    obj -= 0.020 * discount
                }
            }
        }

        return StepEval(obj, newBpmDir, newEnergyDir)
    }
}
