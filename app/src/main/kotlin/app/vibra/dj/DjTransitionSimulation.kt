/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj

import app.vibra.dj.analysis.BeatGrid
import app.vibra.dj.dsp.DjDeckDspProcessor
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * Overall confidence tier classifying how reliably two tracks can be mixed.
 *
 * Prevents forced long beat-matched club mixes on classical, live rubato, jazz, truncated-cache,
 * or severely incompatible pairs by gracefully downgrading to shorter or cleaner transitions.
 */
enum class ReliabilityTier {
    /** 80–100%: Full synchronized long blends, phrase drop swaps, full creative palette. */
    HIGH_SYNC,

    /** 65–79%: Harmonic EQ mixes & medium phrase blends (capped to <= 28 s). */
    HARMONIC_EQ,

    /** 48–64%: Short controlled transitions (4–12 s); avoids long beat-locked overlaps. */
    SHORT_CONTROLLED,

    /** 30–47%: Echo-out / filter drop slam or brief controlled handoff (3–8 s). */
    ECHO_OR_INSTRUMENTAL,

    /** 0–29%: Clean natural fade or short cut (2.5–6 s); disables beat-match and club FX. */
    NATURAL_CLEAN_FADE,
}

/**
 * Multi-factor reliability assessment for a candidate track pair.
 */
data class TransitionConfidence(
    val overallScore: Float,
    val tier: ReliabilityTier,
    val analysisQuality: Float,
    val rhythmReliability: Float,
    val harmonicReliability: Float,
    val structuralFeasibility: Float,
    val maxRecommendedDurationMs: Long,
    val allowBeatMatch: Boolean,
    val allowClubFx: Boolean,
)

/** Contiguous vocal activity region extracted from `TrackWindowAnalysis.vocalCurve`. */
data class VocalSegment(
    val startMs: Long,
    val endMs: Long,
    val meanProb: Float,
    val peakProb: Float,
    val isAdLib: Boolean,
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

/** Instrumental or breath pocket (`>= 1.5 s`) between or after vocal phrases. */
data class VocalPocket(
    val startMs: Long,
    val endMs: Long,
    val meanVocalProb: Float,
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

/** Structured vocal map extracted from a track's full `vocalCurve` (with scalar fallback). */
data class VocalProfile(
    val segments: List<VocalSegment>,
    val pockets: List<VocalPocket>,
    val leadVocalStartMs: Long?,
    val leadVocalEndMs: Long?,
    val hasCurveData: Boolean,
)

/** Time-aligned vocal interaction metrics for a specific transition candidate. */
data class VocalOverlapReport(
    val overlapMs: Long,
    val weightedClash: Float,
    val optimalSwapProgress: Float,
    val outgoingHasEarlyVocals: Boolean,
    val incomingHasLateVocals: Boolean,
    val callAndResponseScore: Float,
    val usesVocalPocket: Boolean,
)

/**
 * Full-curve vocal analyzer identifying vocal phrases, inter-phrase pauses/pockets, trailing
 * ad-libs, true time-aligned vocal collisions, optimal vocal swap points, and call-and-response
 * handoffs across the entire transition window.
 */
object VocalCurveAnalyzer {
    const val VOCAL_ACTIVE_THRESHOLD = 0.48f
    private const val VOCAL_BRIDGE_THRESHOLD = 0.30f
    private const val POCKET_LOW_THRESHOLD = 0.36f
    private const val MIN_POCKET_MS = 1_500L
    private const val AD_LIB_MAX_DURATION_MS = 2_000L
    private const val AD_LIB_MAX_MEAN_PROB = 0.65f
    private const val AD_LIB_MAX_PEAK_PROB = 0.78f

    fun analyze(
        analysis: TrackWindowAnalysis?,
        windowStartMs: Long,
        windowEndMs: Long,
    ): VocalProfile {
        if (analysis == null || analysis.vocalCurve.isEmpty() || analysis.curveStepMs <= 0L || windowEndMs <= windowStartMs) {
            return VocalProfile(
                segments = emptyList(),
                pockets = emptyList(),
                leadVocalStartMs = analysis?.inVocalEntryMs,
                leadVocalEndMs = analysis?.lastVocalEndMs,
                hasCurveData = false,
            )
        }

        val curve = analysis.vocalCurve
        val step = analysis.curveStepMs
        val curveStart = analysis.curveStartMs
        val curveEndMs = curveStart + curve.size * step
        if (windowEndMs <= curveStart || windowStartMs >= curveEndMs) {
            return VocalProfile(
                segments = emptyList(),
                pockets = emptyList(),
                leadVocalStartMs = analysis.inVocalEntryMs,
                leadVocalEndMs = analysis.lastVocalEndMs,
                hasCurveData = false,
            )
        }
        val firstBin = Math.floorDiv(windowStartMs - curveStart, step).toInt().coerceIn(0, curve.lastIndex)
        val lastBin = Math.floorDiv(windowEndMs - 1L - curveStart, step).toInt().coerceIn(0, curve.lastIndex)
        val len = lastBin - firstBin + 1
        if (len <= 0) {
            return VocalProfile(
                segments = emptyList(),
                pockets = emptyList(),
                leadVocalStartMs = analysis.inVocalEntryMs,
                leadVocalEndMs = analysis.lastVocalEndMs,
                hasCurveData = false,
            )
        }

        val values = FloatArray(len) { i -> (curve[firstBin + i].toInt() and 0xFF) / 255f }
        val active = BooleanArray(len) { i -> values[i] >= VOCAL_ACTIVE_THRESHOLD }

        // Bridge single-bin breaths (<= 500 ms) inside a continuous singing phrase.
        for (i in 1 until len - 1) {
            if (!active[i] && active[i - 1] && active[i + 1] && values[i] >= VOCAL_BRIDGE_THRESHOLD) {
                active[i] = true
            }
        }

        val segments = ArrayList<VocalSegment>()
        var i = 0
        while (i < len) {
            if (!active[i]) {
                i++
                continue
            }
            val startIdx = i
            var sum = 0f
            var peak = 0f
            while (i < len && active[i]) {
                val v = values[i]
                sum += v
                if (v > peak) peak = v
                i++
            }
            val count = i - startIdx
            val mean = sum / count
            val segStartMs = max(windowStartMs, curveStart + (firstBin + startIdx) * step)
            val segEndMs = min(windowEndMs, curveStart + (firstBin + i) * step)
            if (segEndMs > segStartMs) {
                val durMs = segEndMs - segStartMs
                val isAdLib = durMs <= AD_LIB_MAX_DURATION_MS && mean < AD_LIB_MAX_MEAN_PROB && peak < AD_LIB_MAX_PEAK_PROB
                segments.add(
                    VocalSegment(
                        startMs = segStartMs,
                        endMs = segEndMs,
                        meanProb = mean,
                        peakProb = peak,
                        isAdLib = isAdLib,
                    ),
                )
            }
        }

        val pockets = ArrayList<VocalPocket>()
        var pIdx = 0
        while (pIdx < len) {
            if (values[pIdx] >= POCKET_LOW_THRESHOLD) {
                pIdx++
                continue
            }
            val startIdx = pIdx
            var sum = 0f
            while (pIdx < len && values[pIdx] < POCKET_LOW_THRESHOLD) {
                sum += values[pIdx]
                pIdx++
            }
            val count = pIdx - startIdx
            val pStartMs = max(windowStartMs, curveStart + (firstBin + startIdx) * step)
            val pEndMs = min(windowEndMs, curveStart + (firstBin + pIdx) * step)
            if (pEndMs - pStartMs >= MIN_POCKET_MS) {
                pockets.add(
                    VocalPocket(
                        startMs = pStartMs,
                        endMs = pEndMs,
                        meanVocalProb = sum / count,
                    ),
                )
            }
        }

        val firstLead = segments.firstOrNull { !it.isAdLib } ?: segments.firstOrNull()
        val lastLead = segments.lastOrNull { !it.isAdLib } ?: segments.lastOrNull()

        return VocalProfile(
            segments = segments,
            pockets = pockets,
            leadVocalStartMs = firstLead?.startMs ?: analysis.inVocalEntryMs,
            leadVocalEndMs = lastLead?.endMs ?: analysis.lastVocalEndMs,
            hasCurveData = true,
        )
    }

    /**
     * Evaluates time-aligned vocal interaction across the candidate transition window, accounting
     * for playback speeds, outro loop wrapping, and deck dry-fader audibility.
     */
    fun evaluateOverlap(
        outgoing: TrackWindowAnalysis?,
        incoming: TrackWindowAnalysis?,
        outProfile: VocalProfile,
        inProfile: VocalProfile,
        outStartMs: Long,
        inStartMs: Long,
        mixDurationMs: Long,
        outSpeed: Float,
        inSpeed: Float,
        commitProgress: Float,
        archetype: TransitionArchetype,
        useOutroLoop: Boolean,
        outroLoopStartProgress: Float,
        outroLoopLengthMs: Float,
    ): VocalOverlapReport {
        val safeMixMs = mixDurationMs.coerceAtLeast(1L)
        val hasCurves = (outgoing != null && outgoing.vocalCurve.isNotEmpty()) ||
            (incoming != null && incoming.vocalCurve.isNotEmpty())

        val stepMs = max(250L, safeMixMs / 64L)
        val steps = ((safeMixMs / stepMs).toInt() + 1).coerceIn(8, 80)
        val vOutArr = FloatArray(steps)
        val vInArr = FloatArray(steps)
        val wOutArr = FloatArray(steps)
        val wInArr = FloatArray(steps)

        val loopLockMs = outStartMs + (safeMixMs * outroLoopStartProgress * outSpeed).roundToLong()
        val loopLenMs = outroLoopLengthMs.roundToLong().coerceAtLeast(250L)
        val loopCaptureStartMs = (loopLockMs - loopLenMs).coerceAtLeast(0L)

        var overlapSteps = 0
        var weightedClashSum = 0f
        var activeWeightSum = 0f

        for (i in 0 until steps) {
            val p = if (steps > 1) i.toFloat() / (steps - 1).toFloat() else 0.5f
            val tMs = (p * safeMixMs).roundToLong()

            val tOut =
                if (useOutroLoop && p >= outroLoopStartProgress && outroLoopLengthMs > 100f) {
                    val elapsedAfterLock = ((p - outroLoopStartProgress) * safeMixMs * outSpeed).roundToLong().coerceAtLeast(0L)
                    loopCaptureStartMs + (elapsedAfterLock % loopLenMs)
                } else {
                    outStartMs + (tMs * outSpeed).roundToLong()
                }
            val tIn = inStartMs + (tMs * inSpeed).roundToLong()

            val vOut = sampleVocalProbability(outgoing, tOut, isOutgoing = true)
            val vIn = sampleVocalProbability(incoming, tIn, isOutgoing = false)
            val (wOut, wIn) = approxAudibilityWeights(archetype, commitProgress, p)

            vOutArr[i] = vOut
            vInArr[i] = vIn
            wOutArr[i] = wOut
            wInArr[i] = wIn

            val minWeight = min(wOut, wIn)
            if (minWeight > 0.12f) {
                activeWeightSum += minWeight
                weightedClashSum += min(vOut, vIn) * minWeight
                if (vOut >= VOCAL_ACTIVE_THRESHOLD && vIn >= VOCAL_ACTIVE_THRESHOLD) {
                    overlapSteps++
                }
            }
        }

        val curveOverlapMs = overlapSteps * stepMs
        val scalarOutEndRel = outgoing?.lastVocalEndMs?.let { (it - outStartMs).coerceIn(0L, safeMixMs) }
        val scalarInStartRel = incoming?.inVocalEntryMs?.let { (it - inStartMs).coerceIn(0L, safeMixMs) }
        val scalarOverlapMs =
            if (scalarOutEndRel != null && scalarInStartRel != null && scalarOutEndRel > scalarInStartRel) {
                scalarOutEndRel - scalarInStartRel
            } else {
                0L
            }
        val overlapMs = if (hasCurves) curveOverlapMs else scalarOverlapMs
        val weightedClash = if (activeWeightSum > 1e-4f) (weightedClashSum / activeWeightSum).coerceIn(0f, 1f) else 0f

        // Scalar anchor serves as a gentle tie-breaker when vocal curves are flat or absent.
        val scalarSwapAnchor =
            when {
                scalarOutEndRel != null && scalarInStartRel != null ->
                    (((scalarOutEndRel + scalarInStartRel) * 0.5f) / safeMixMs.toFloat()).coerceIn(0.25f, 0.78f)
                scalarOutEndRel != null ->
                    ((scalarOutEndRel + 250f) / safeMixMs.toFloat()).coerceIn(0.30f, 0.80f)
                scalarInStartRel != null ->
                    ((scalarInStartRel - 250f) / safeMixMs.toFloat()).coerceIn(0.20f, 0.70f)
                else -> 0.50f
            }

        // Scan swap index in [0.22..0.78] to minimize A vocal leaking after swap + B vocal entering before swap,
        // preferring a quiet breath/pocket where both decks are non-vocal.
        val minSwapIdx = (0.22f * (steps - 1)).roundToInt().coerceIn(1, steps - 2)
        val maxSwapIdx = (0.78f * (steps - 1)).roundToInt().coerceIn(minSwapIdx, steps - 2)
        var bestSwapIdx = (scalarSwapAnchor * (steps - 1)).roundToInt().coerceIn(minSwapIdx, maxSwapIdx)
        var bestLoss = Float.MAX_VALUE
        for (s in minSwapIdx..maxSwapIdx) {
            var loss = 0f
            for (i in 0 until steps) {
                if (i > s) {
                    loss += vOutArr[i] * wOutArr[i]
                } else if (i < s) {
                    loss += vInArr[i] * wInArr[i]
                }
            }
            val pSwap = s.toFloat() / (steps - 1).toFloat()
            // Prefer swapping in a vocal pocket and break ties smoothly near scalarSwapAnchor.
            loss += 0.35f * (vOutArr[s] + vInArr[s]) + 0.04f * abs(pSwap - scalarSwapAnchor) * steps
            if (loss < bestLoss) {
                bestLoss = loss
                bestSwapIdx = s
            }
        }
        val optimalSwapProgress =
            if (hasCurves) {
                (bestSwapIdx.toFloat() / (steps - 1).toFloat()).coerceIn(0.22f, 0.78f)
            } else {
                scalarSwapAnchor
            }

        // Evaluate whether A sings before swap and B sings after swap.
        var outEarlySum = 0f
        var outEarlyCount = 0
        var lastOutVocalIdx = -1
        var inLateSum = 0f
        var inLateCount = 0
        var firstInVocalIdx = -1
        for (i in 0 until steps) {
            val p = i.toFloat() / (steps - 1).toFloat()
            if (p <= optimalSwapProgress) {
                outEarlySum += vOutArr[i]
                outEarlyCount++
                if (vOutArr[i] >= VOCAL_ACTIVE_THRESHOLD && wOutArr[i] > 0.15f) {
                    lastOutVocalIdx = i
                }
            }
            if (p >= optimalSwapProgress) {
                inLateSum += vInArr[i]
                inLateCount++
                if (firstInVocalIdx < 0 && vInArr[i] >= VOCAL_ACTIVE_THRESHOLD && wInArr[i] > 0.15f) {
                    firstInVocalIdx = i
                }
            }
        }
        val outEarlyMean = if (outEarlyCount > 0) outEarlySum / outEarlyCount else 0f
        val inLateMean = if (inLateCount > 0) inLateSum / inLateCount else 0f

        val outgoingHasEarlyVocals =
            outEarlyMean >= 0.32f ||
                lastOutVocalIdx >= 0 ||
                (scalarOutEndRel != null && scalarOutEndRel > 500L)
        val incomingHasLateVocals =
            inLateMean >= 0.32f ||
                firstInVocalIdx >= 0 ||
                (scalarInStartRel != null && scalarInStartRel < safeMixMs - 500L)

        // Call-and-response score: high when A finishes cleanly right before B enters (250..3000 ms gap, 0 overlap).
        val callAndResponseScore =
            if (overlapMs == 0L && lastOutVocalIdx >= 0 && firstInVocalIdx > lastOutVocalIdx) {
                val gapMs = (firstInVocalIdx - lastOutVocalIdx) * stepMs
                when {
                    gapMs in 250L..2_500L -> 1.0f
                    gapMs in 2_501L..4_500L -> 0.72f
                    gapMs < 250L -> 0.45f
                    else -> 0.35f
                }
            } else {
                0f
            }

        // True when B's incoming vocal lands cleanly inside one of A's vocal pockets (e.g. between
        // chorus and trailing ad-lib) or uses an instrumental breath pocket on A/B with zero clash.
        val outMixEndMs = outStartMs + (safeMixMs * outSpeed).roundToLong()
        val inVocalAbsOnOutTimelineMs =
            inProfile.leadVocalStartMs?.let { inLead ->
                val relInMs = ((inLead - inStartMs) / inSpeed.coerceAtLeast(0.5f)).roundToLong()
                if (relInMs in 0L..safeMixMs) outStartMs + (relInMs * outSpeed).roundToLong() else null
            }
        val landsInOutPocket =
            inVocalAbsOnOutTimelineMs != null &&
                outProfile.pockets.any { pocket ->
                    inVocalAbsOnOutTimelineMs in pocket.startMs..pocket.endMs &&
                        // Genuine inter-phrase or post-lead pocket (not just trivial empty curve)
                        outProfile.segments.isNotEmpty()
                }
        val exitsInsideOutPocket =
            outProfile.segments.size >= 2 &&
                outProfile.pockets.any { pocket ->
                    outMixEndMs in (pocket.startMs + 500L)..(pocket.endMs + 750L) &&
                        outProfile.segments.any { seg -> seg.startMs >= pocket.endMs - 250L }
                }
        val usesVocalPocket = overlapMs == 0L && (landsInOutPocket || exitsInsideOutPocket)

        return VocalOverlapReport(
            overlapMs = overlapMs,
            weightedClash = weightedClash,
            optimalSwapProgress = optimalSwapProgress,
            outgoingHasEarlyVocals = outgoingHasEarlyVocals,
            incomingHasLateVocals = incomingHasLateVocals,
            callAndResponseScore = callAndResponseScore,
            usesVocalPocket = usesVocalPocket,
        )
    }

    private fun sampleVocalProbability(
        analysis: TrackWindowAnalysis?,
        trackMs: Long,
        isOutgoing: Boolean,
    ): Float {
        if (analysis == null) return 0f
        if (analysis.vocalCurve.isNotEmpty()) {
            return analysis.vocalProbAt(trackMs)
        }
        return if (isOutgoing) {
            val endMs = analysis.lastVocalEndMs ?: return 0f
            if (trackMs < endMs) 0.80f else 0f
        } else {
            val startMs = analysis.inVocalEntryMs ?: return 0f
            if (trackMs >= startMs) 0.80f else 0f
        }
    }

    private fun approxAudibilityWeights(
        archetype: TransitionArchetype,
        commitProgress: Float,
        p: Float,
    ): Pair<Float, Float> =
        when (archetype) {
            TransitionArchetype.PHRASE_DROP_SWAP -> {
                val outW = if (p <= commitProgress) 1.0f else ((commitProgress + 0.06f - p) / 0.06f).coerceIn(0f, 1f)
                val inW = if (p < commitProgress) (p / commitProgress.coerceAtLeast(0.1f)).coerceIn(0f, 0.65f) else 1.0f
                outW to inW
            }

            TransitionArchetype.FILTER_DROP_SLAM -> {
                val outW = if (p <= commitProgress) 1.0f else ((commitProgress + 0.06f - p) / 0.06f).coerceIn(0f, 1f)
                val inW = if (p < commitProgress - 0.04f) 0f else ((p - (commitProgress - 0.04f)) / 0.06f).coerceIn(0f, 1f)
                outW to inW
            }

            TransitionArchetype.NATURAL_FADEOUT_BRIDGE -> {
                val outW = if (p <= 0.65f) 1.0f else ((1f - p) / 0.35f).coerceIn(0f, 1f)
                val inW = p.coerceIn(0f, 1f)
                outW to inW
            }

            TransitionArchetype.LONG_CLUB_BLEND -> {
                val outW = (1f - ((p - 0.65f) / 0.35f).coerceIn(0f, 1f))
                val inW = (p / 0.25f).coerceIn(0f, 1f)
                outW to inW
            }

            TransitionArchetype.AMBIENT_HARMONIC_MORPH,
            TransitionArchetype.VOCAL_HANDOFF_POCKET,
            -> {
                val outW = (1f - p * 0.85f).coerceIn(0f, 1f)
                val inW = (p * 1.15f).coerceIn(0f, 1f)
                outW to inW
            }
        }
}

/**
 * Evaluates overall transition reliability from analysis completeness, beat-grid stability/jitter,
 * tempo distance, harmonic confidence, and structural/percussion compatibility.
 */
object TransitionConfidenceEvaluator {
    fun evaluate(
        outgoing: TrackWindowAnalysis?,
        incoming: TrackWindowAnalysis?,
        tempoRegime: TempoRegime,
        tempoDelta: Double,
        harmonicScore: Float,
        outMeanPerc: Float,
        inMeanPerc: Float,
        isNaturalFade: Boolean,
        hasRichContext: Boolean,
        outInstOutroMs: Long,
        inInstIntroMs: Long,
        outMeanBass: Float = 0.5f,
        inMeanBass: Float = 0.5f,
    ): TransitionConfidence {
        val outGrid = outgoing?.beatGrid
        val inGrid = incoming?.beatGrid
        val combinedPerc = 0.5f * (outMeanPerc + inMeanPerc)
        val combinedBass = 0.5f * (outMeanBass + inMeanBass)

        // 1. Analysis quality & window completeness.
        val analysisQuality =
            when {
                outgoing == null && incoming == null -> 0.30f
                outgoing == null || incoming == null -> 0.38f
                !outgoing.isCompleteWindow && !incoming.isCompleteWindow -> 0.25f
                !outgoing.isCompleteWindow || !incoming.isCompleteWindow -> 0.45f
                !hasRichContext -> 0.78f
                else -> 1.0f
            }

        // 2. Rhythm & beat-grid reliability (beatless/steady ambient harmonic tracks are graded on
        //    harmonic smoothness, whereas erratic high-jitter live/classical rubato grids are penalized).
        val outErratic = outGrid != null && (outGrid.gridJitterMs >= 16.0 || outGrid.confidence < 0.25)
        val inErratic = inGrid != null && (inGrid.gridJitterMs >= 16.0 || inGrid.confidence < 0.25)
        val hasErraticGrid = outErratic || inErratic
        val bothGridsErratic = outErratic && inErratic
        // True ambient/beatless tracks have BOTH low HPSS percussion AND low bass punch; mastered
        // trap/pop/latin tracks routinely have HPSS perc in 0.18..0.33 with strong 808 bass (> 0.34).
        val isAmbientLike = hasRichContext && combinedPerc < 0.22f && combinedBass < 0.34f
        val isAmbientHarmonic = isAmbientLike && harmonicScore >= 0.50f && !hasErraticGrid
        val rhythmReliability =
            if (isAmbientHarmonic) {
                if (isNaturalFade || (outInstOutroMs >= 10_000L && inInstIntroMs >= 8_000L)) 0.88f else 0.78f
            } else {
                val outQ = gridQuality(outGrid)
                val inQ = gridQuality(inGrid)
                val combinedGridQ = min(outQ, inQ) * 0.65f + (0.5f * (outQ + inQ)) * 0.35f
                val tempoFit =
                    when (tempoRegime) {
                        TempoRegime.BEAT_MATCH_DIRECT ->
                            (1.0f - (tempoDelta / DjTransitionPlanner.MAX_DIRECT_TEMPO_DELTA).toFloat().coerceIn(0f, 1f) * 0.20f)
                        TempoRegime.SHARED_TEMPO_BRIDGE -> 0.68f
                        TempoRegime.FREE_TEMPO -> if (tempoDelta <= 0.14) 0.35f else 0.15f
                    }
                var r = (0.55f * combinedGridQ + 0.45f * tempoFit).coerceIn(0f, 1f)
                val erraticLowPerc = hasRichContext && combinedPerc < 0.20f && combinedBass < 0.34f && hasErraticGrid
                if (erraticLowPerc) {
                    r *= 0.55f
                }
                r
            }

        // 3. Harmonic reliability.
        val bothKeysConfident =
            outgoing != null && incoming != null &&
                outgoing.camelotKey in 0..23 && incoming.camelotKey in 0..23 &&
                outgoing.keyConfidence >= 0.55f && incoming.keyConfidence >= 0.55f
        val harmonicReliability =
            when {
                bothKeysConfident && harmonicScore <= 0.25f -> harmonicScore * 0.85f
                else -> harmonicScore.coerceIn(0f, 1f)
            }

        // 4. Structural & percussion feasibility.
        val baseStructure =
            if (!hasRichContext) {
                0.75f
            } else {
                val minSpace = min(outInstOutroMs, inInstIntroMs)
                val maxSpace = max(outInstOutroMs, inInstIntroMs)
                when {
                    minSpace >= 8_000L || maxSpace >= 14_000L -> 0.95f
                    maxSpace >= 5_000L -> 0.78f
                    maxSpace >= 2_500L -> 0.60f
                    else -> 0.42f
                }
            }
        val percCompat = 1f - abs(outMeanPerc - inMeanPerc).coerceIn(0f, 1f)
        val structuralFeasibility = (baseStructure * (0.85f + 0.15f * percCompat)).coerceIn(0f, 1f)

        var overall =
            (
                0.20f * analysisQuality +
                    0.35f * rhythmReliability +
                    0.25f * harmonicReliability +
                    0.20f * structuralFeasibility
                ).coerceIn(0f, 1f)

        // Hard safety caps for provably unreliable / impossible transition scenarios.
        val incompleteWindow =
            (outgoing != null && !outgoing.isCompleteWindow) ||
                (incoming != null && !incoming.isCompleteWindow)
        if (incompleteWindow) {
            overall = min(overall, 0.58f)
        }

        val liveRubatoClash =
            hasRichContext &&
                !isNaturalFade &&
                combinedPerc < 0.26f &&
                combinedBass < 0.36f &&
                (
                    (bothGridsErratic && (tempoRegime == TempoRegime.FREE_TEMPO || harmonicScore < 0.68f)) ||
                        (hasErraticGrid && combinedPerc < 0.20f && (tempoRegime == TempoRegime.FREE_TEMPO || harmonicScore < 0.68f)) ||
                        (outGrid == null && inGrid == null && harmonicScore < 0.50f)
                    )
        val extremeNonPercussiveClash =
            hasRichContext &&
                !isNaturalFade &&
                tempoRegime == TempoRegime.FREE_TEMPO &&
                tempoDelta >= 0.20 &&
                harmonicScore < 0.30f &&
                combinedPerc < 0.22f &&
                combinedBass < 0.34f
        if (liveRubatoClash || extremeNonPercussiveClash) {
            overall = min(overall, 0.26f)
        } else if (tempoRegime == TempoRegime.FREE_TEMPO && harmonicScore < 0.35f && !isNaturalFade) {
            // Rhythmic tempo + key clash -> echo-out / slam tier, never a long blend.
            overall = min(overall, 0.45f)
        }

        val tier =
            when {
                overall >= 0.80f -> ReliabilityTier.HIGH_SYNC
                overall >= 0.65f -> ReliabilityTier.HARMONIC_EQ
                overall >= 0.48f -> ReliabilityTier.SHORT_CONTROLLED
                overall >= 0.30f -> ReliabilityTier.ECHO_OR_INSTRUMENTAL
                else -> ReliabilityTier.NATURAL_CLEAN_FADE
            }

        val maxDurationMs =
            when (tier) {
                ReliabilityTier.HIGH_SYNC -> DjTransitionPlanner.MAX_DJ_DURATION_MS
                ReliabilityTier.HARMONIC_EQ -> 28_000L
                ReliabilityTier.SHORT_CONTROLLED -> 12_000L
                ReliabilityTier.ECHO_OR_INSTRUMENTAL -> 8_000L
                ReliabilityTier.NATURAL_CLEAN_FADE -> if (isNaturalFade) 20_000L else 6_000L
            }

        val allowBeatMatch =
            tier == ReliabilityTier.HIGH_SYNC ||
                tier == ReliabilityTier.HARMONIC_EQ ||
                tier == ReliabilityTier.SHORT_CONTROLLED
        val allowClubFx = tier != ReliabilityTier.NATURAL_CLEAN_FADE

        return TransitionConfidence(
            overallScore = overall,
            tier = tier,
            analysisQuality = analysisQuality,
            rhythmReliability = rhythmReliability,
            harmonicReliability = harmonicReliability,
            structuralFeasibility = structuralFeasibility,
            maxRecommendedDurationMs = maxDurationMs,
            allowBeatMatch = allowBeatMatch,
            allowClubFx = allowClubFx,
        )
    }

    private fun gridQuality(grid: BeatGrid?): Float {
        if (grid == null) return 0.20f
        val confTerm = ((grid.confidence - 0.15) / 0.65).coerceIn(0.0, 1.0)
        val jitterTerm = (1.0 - (grid.gridJitterMs / 22.0)).coerceIn(0.0, 1.0)
        return (0.55 * confTerm + 0.45 * jitterTerm).toFloat()
    }
}

/** Breakdown of the 6 virtual-simulation scoring criteria for a candidate transition. */
data class SimulationBreakdown(
    val totalScore: Float,
    val vocalScore: Float,
    val phraseScore: Float,
    val energyScore: Float,
    val rhythmScore: Float,
    val harmonicScore: Float,
    val speedScore: Float,
)

/**
 * Virtually simulates candidate [DjTransitionPlan]s against the analyzed audio curves (`energyCurve`,
 * `vocalCurve`, `percCurve`) and actual DSP choreography (`DjTransitionPlanner.evaluateDspFrame`)
 * without re-decoding audio, picking the highest-scoring musical transition.
 */
object TransitionCandidateSimulator {
    private const val SIM_SAMPLES = 24

    fun scoreCandidate(
        plan: DjTransitionPlan,
        vocalReport: VocalOverlapReport,
        outgoing: TrackWindowAnalysis?,
        incoming: TrackWindowAnalysis?,
        outProfile: VocalProfile,
        inProfile: VocalProfile,
        confidence: TransitionConfidence,
        safeInCueMs: Long,
        naturalOutEndMs: Long,
        outMeanPerc: Float,
        inMeanPerc: Float,
        tempoDelta: Double,
        isNaturalFade: Boolean,
        preferredArchetype: TransitionArchetype,
        outStructure: MusicalStructureProfile? = null,
        inStructure: MusicalStructureProfile? = null,
        preferences: DjPreferenceBias = DjPreferenceBias.NEUTRAL,
    ): SimulationBreakdown {
        val vocalScore = computeVocalScore(plan, vocalReport, outProfile, outgoing)
        val phraseScore = computePhraseScore(plan, outgoing, incoming, safeInCueMs, naturalOutEndMs, preferredArchetype, outStructure, inStructure)
        val energyScore = computeEnergyScore(plan, outgoing, incoming, isNaturalFade)
        val rhythmScore = computeRhythmScore(plan, confidence, outMeanPerc, inMeanPerc)
        val harmonicScore = computeHarmonicScore(plan, confidence)
        val speedScore = computeSpeedScore(plan, tempoDelta)

        // Style-modulated multi-criteria weights (always summing to 1.00).
        val wVocal: Float
        val wPhrase: Float
        val wEnergy: Float
        val wRhythm: Float
        val wHarmonic: Float
        val wSpeed: Float
        when (plan.style) {
            AutoDjStyle.SMOOTH -> {
                wVocal = 0.27f
                wPhrase = 0.17f
                wEnergy = 0.24f
                wRhythm = 0.12f
                wHarmonic = 0.10f
                wSpeed = 0.10f
            }

            AutoDjStyle.DYNAMIC -> {
                wVocal = 0.25f
                wPhrase = 0.20f
                wEnergy = 0.20f
                wRhythm = 0.15f
                wHarmonic = 0.10f
                wSpeed = 0.10f
            }

            AutoDjStyle.IMPACT -> {
                wVocal = 0.23f
                wPhrase = 0.24f
                wEnergy = 0.21f
                wRhythm = 0.16f
                wHarmonic = 0.09f
                wSpeed = 0.07f
            }
        }

        val prefDelta = computePreferenceAdjustment(plan, safeInCueMs, preferences)
        val total =
            (
                wVocal * vocalScore +
                    wPhrase * phraseScore +
                    wEnergy * energyScore +
                    wRhythm * rhythmScore +
                    wHarmonic * harmonicScore +
                    wSpeed * speedScore +
                    prefDelta
                ).coerceIn(0f, 1f)

        return SimulationBreakdown(
            totalScore = total,
            vocalScore = vocalScore,
            phraseScore = phraseScore,
            energyScore = energyScore,
            rhythmScore = rhythmScore,
            harmonicScore = harmonicScore,
            speedScore = speedScore,
        )
    }

    /**
     * Gentle, bounded (`[-0.08, +0.08]`) preference nudge learned locally from user habits (P3).
     * Never overrides core vocal safety, confidence fallbacks, or explicit [AutoDjStyle] bounds.
     */
    private fun computePreferenceAdjustment(
        plan: DjTransitionPlan,
        safeInCueMs: Long,
        preferences: DjPreferenceBias,
    ): Float {
        if (preferences.isNeutral) return 0f
        var delta = 0f

        val introSkippedMs = (plan.inStartMs - safeInCueMs).coerceAtLeast(0L)
        if (preferences.introProtectionBias > 0.05f) {
            if (introSkippedMs >= 3_000L) {
                val frac = ((introSkippedMs - 2_000L) / 10_000f).coerceIn(0.35f, 1f)
                delta -= 0.07f * preferences.introProtectionBias * frac
            } else if (introSkippedMs <= 1_500L) {
                delta += 0.03f * preferences.introProtectionBias
            }
        } else if (preferences.introProtectionBias < -0.05f && plan.dropAlignedCue) {
            delta += 0.02f * (-preferences.introProtectionBias)
        }

        val maxShift = max(abs(plan.initialIncomingSpeed - 1f), abs(plan.outgoingTargetSpeed - 1f))
        if (preferences.speedToleranceBias < -0.05f && maxShift >= 0.02f) {
            delta -= 0.06f * (-preferences.speedToleranceBias) * (maxShift / 0.06f).coerceIn(0f, 1f)
        } else if (preferences.speedToleranceBias > 0.10f && plan.beatMatched && maxShift >= 0.02f) {
            delta += 0.02f * preferences.speedToleranceBias
        }

        val usedFx = plan.useEchoOut || plan.useVinylBrake || plan.useOutroLoop
        if (usedFx) {
            delta += 0.045f * preferences.fxAffinityBias
        }

        if (preferences.durationBias > 0.08f && plan.mixDurationMs >= 12_000L) {
            delta += 0.035f * preferences.durationBias
        } else if (preferences.durationBias < -0.08f) {
            if (plan.mixDurationMs <= 9_000L) {
                delta += 0.035f * (-preferences.durationBias)
            } else if (plan.mixDurationMs >= 16_000L) {
                delta -= 0.035f * (-preferences.durationBias)
            }
        }

        return (delta * preferences.maturity).coerceIn(-0.08f, 0.08f)
    }

    private fun computeVocalScore(
        plan: DjTransitionPlan,
        report: VocalOverlapReport,
        outProfile: VocalProfile,
        outgoing: TrackWindowAnalysis?,
    ): Float {
        val overlapFraction = (report.overlapMs.toFloat() / plan.mixDurationMs.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
        var score = 1.0f - (overlapFraction * 1.4f).coerceIn(0f, 0.85f) - (report.weightedClash * 0.65f).coerceIn(0f, 0.55f)

        if (report.overlapMs == 0L) {
            score = max(score, 0.84f)
            if (report.callAndResponseScore > 0f) {
                score += 0.12f * report.callAndResponseScore
            }
            if (report.usesVocalPocket) {
                score += 0.08f
            }
        }

        // Penalize cutting A's active lead vocal prematurely during a drop cut / early exit.
        val leadEnd = outProfile.leadVocalEndMs ?: outgoing?.lastVocalEndMs
        if (leadEnd != null) {
            val effectiveDryEndMs =
                if (plan.archetype == TransitionArchetype.PHRASE_DROP_SWAP ||
                    plan.archetype == TransitionArchetype.FILTER_DROP_SLAM
                ) {
                    plan.outStartMs + (plan.mixDurationMs * plan.commitProgress).roundToLong()
                } else {
                    plan.outStartMs + plan.mixDurationMs
                }
            if (effectiveDryEndMs < leadEnd - 400L) {
                val cutMs = (leadEnd - effectiveDryEndMs).coerceAtMost(6_000L)
                score -= 0.35f * (cutMs / 6_000f)
            }
        }

        return score.coerceIn(0f, 1f)
    }

    private fun computePhraseScore(
        plan: DjTransitionPlan,
        outgoing: TrackWindowAnalysis?,
        incoming: TrackWindowAnalysis?,
        safeInCueMs: Long,
        naturalOutEndMs: Long,
        preferredArchetype: TransitionArchetype,
        outStructure: MusicalStructureProfile?,
        inStructure: MusicalStructureProfile?,
    ): Float {
        var score = 0.58f

        // 1. Bar & multi-bar phrase alignment on beat grids (4, 8, 16, 32 bars).
        val outGrid = outgoing?.beatGrid
        val inGrid = incoming?.beatGrid
        if (plan.beatMatched && outGrid != null && plan.outgoingBeatPeriodMs != null) {
            val beats = plan.mixDurationMs / plan.outgoingBeatPeriodMs
            val nearestBarBeats = ((beats / 4.0).roundToInt() * 4).coerceAtLeast(4)
            val barResidual = abs(beats - nearestBarBeats)
            if (barResidual <= 0.35) {
                score += 0.10f
                // Reward clean musical phrase lengths (8, 16, 32 bars -> 32, 64, 128 beats; or 4 bars -> 16 beats).
                when {
                    nearestBarBeats % 32 == 0 -> score += 0.10f
                    nearestBarBeats % 16 == 0 -> score += 0.08f
                    nearestBarBeats % 8 == 0 -> score += 0.05f
                }
            }
            if (isNearDownbeat(outGrid, plan.outStartMs / 1000.0)) {
                score += 0.06f
            }
            if (inGrid != null && isNearDownbeat(inGrid, plan.inStartMs / 1000.0)) {
                score += 0.06f
            }
        }

        // 2. Incoming drop alignment near commitProgress (only for archetypes that execute a Beat 1 drop/swap).
        val dropMs = incoming?.inFullDropMs
        val isDropCapableArchetype =
            plan.archetype == TransitionArchetype.PHRASE_DROP_SWAP ||
                plan.archetype == TransitionArchetype.LONG_CLUB_BLEND ||
                plan.archetype == TransitionArchetype.FILTER_DROP_SLAM
        if (dropMs != null && isDropCapableArchetype) {
            val dropRel = (dropMs - plan.inStartMs).toFloat() / plan.mixDurationMs.coerceAtLeast(1L).toFloat()
            val dropError = abs(dropRel - plan.commitProgress)
            if (dropRel in 0.30f..0.80f && dropError <= 0.12f) {
                score += if (plan.style == AutoDjStyle.IMPACT) 0.16f else 0.12f
            }
            // In DYNAMIC/IMPACT, when Track B has a genuinely weak pre-drop intro, reward trimming it
            // to a tight 4-bar tease instead of dragging > 11 s of low-energy intro under Track A.
            if (plan.style != AutoDjStyle.SMOOTH && incoming.energyCurve.isNotEmpty() && dropMs >= 8_000L) {
                val preDropE = incoming.energyAt((dropMs - 3_500L).coerceAtLeast(safeInCueMs))
                val postDropE = incoming.energyAt(dropMs + 1_500L)
                if (postDropE > 0.20f && preDropE < postDropE * 0.72f) {
                    val introDraggedMs = (dropMs - plan.inStartMs).coerceAtLeast(0L)
                    if (plan.dropAlignedCue && introDraggedMs in 3_000L..10_500L) {
                        score += if (plan.style == AutoDjStyle.IMPACT) 0.12f else 0.09f
                    } else if (!plan.dropAlignedCue && introDraggedMs > 11_000L) {
                        score -= if (plan.style == AutoDjStyle.IMPACT) 0.14f else 0.08f
                    }
                }
            }
        }

        // 3. Style-specific structural preferences.
        when (plan.style) {
            AutoDjStyle.SMOOTH -> {
                val introSkippedMs = (plan.inStartMs - safeInCueMs).coerceAtLeast(0L)
                if (introSkippedMs <= 2_500L) score += 0.08f else score -= 0.18f
                if (plan.structuralExitUsed) score -= 0.15f
            }

            AutoDjStyle.DYNAMIC -> {
                if (plan.dropAlignedCue && isDropCapableArchetype) score += 0.06f
                if (plan.structuralExitUsed) score += 0.05f
            }

            AutoDjStyle.IMPACT -> {
                if (plan.dropAlignedCue && isDropCapableArchetype) score += 0.10f
                if (plan.structuralExitUsed) score += 0.10f
                val outEnd = plan.outStartMs + plan.mixDurationMs
                if (naturalOutEndMs - outEnd >= 4_000L && plan.structuralExitUsed) score += 0.04f
            }
        }

        // Gentle prior favoring the context-matched primary archetype when two candidates score equally.
        if (plan.archetype == preferredArchetype) {
            score += 0.05f
        }

        val basePhrase = score.coerceIn(0f, 1f)
        if (outStructure != null && inStructure != null && (outStructure.hasStructure || inStructure.hasStructure)) {
            val pairing = MusicalStructureAnalyzer.scoreStructuralPairing(plan, outStructure, inStructure)
            return (0.65f * basePhrase + 0.35f * pairing).coerceIn(0f, 1f)
        }
        return basePhrase
    }

    private fun computeEnergyScore(
        plan: DjTransitionPlan,
        outgoing: TrackWindowAnalysis?,
        incoming: TrackWindowAnalysis?,
        isNaturalFade: Boolean,
    ): Float {
        if (outgoing == null || incoming == null ||
            outgoing.energyCurve.isEmpty() || incoming.energyCurve.isEmpty()
        ) {
            return 0.72f
        }

        val safeMixMs = plan.mixDurationMs.coerceAtLeast(1L)
        val simEnergy = FloatArray(SIM_SAMPLES)
        val loopLockMs = plan.outStartMs + (safeMixMs * plan.outroLoopStartProgress * plan.outgoingTargetSpeed).roundToLong()
        val loopLenMs = plan.outroLoopLengthMs.roundToLong().coerceAtLeast(250L)
        val loopCaptureStartMs = (loopLockMs - loopLenMs).coerceAtLeast(0L)

        for (i in 0 until SIM_SAMPLES) {
            val p = i.toFloat() / (SIM_SAMPLES - 1).toFloat()
            val tMs = (p * safeMixMs).roundToLong()
            val outSpd = DjTransitionPlanner.outgoingSpeedAtProgress(plan, p)
            val inSpd = DjTransitionPlanner.incomingSpeedAtProgress(plan, p)

            val tOut =
                if (plan.useOutroLoop && p >= plan.outroLoopStartProgress && plan.outroLoopLengthMs > 100f) {
                    val elapsed = ((p - plan.outroLoopStartProgress) * safeMixMs * outSpd).roundToLong().coerceAtLeast(0L)
                    loopCaptureStartMs + (elapsed % loopLenMs)
                } else {
                    plan.outStartMs + (tMs * outSpd).roundToLong()
                }
            val tIn = plan.inStartMs + (tMs * inSpd).roundToLong()

            val (outP, inP) = DjTransitionPlanner.evaluateDspFrame(plan, p, 1f, 1f)
            val effOut = effectiveDeckGain(outP)
            val effIn = effectiveDeckGain(inP)

            val eOut = outgoing.energyAt(tOut)
            val eIn = incoming.energyAt(tIn)
            // Uncorrelated power sum approximates perceived combined RMS loudness.
            val a = eOut * effOut
            val b = eIn * effIn
            simEnergy[i] = sqrt(a * a + b * b)
        }

        val startRef = (simEnergy[0] + simEnergy[1] + simEnergy[2]) / 3f
        val endRef = (simEnergy[SIM_SAMPLES - 3] + simEnergy[SIM_SAMPLES - 2] + simEnergy[SIM_SAMPLES - 1]) / 3f
        val minRef = min(startRef, endRef).coerceAtLeast(0.12f)
        val maxRef = max(startRef, endRef).coerceAtLeast(0.15f)

        var minMid = Float.MAX_VALUE
        var maxMid = 0f
        var deltaSum = 0f
        var deltaCount = 0
        val commitIdx = (plan.commitProgress * (SIM_SAMPLES - 1)).roundToInt()
        val isImpactCut =
            plan.archetype == TransitionArchetype.PHRASE_DROP_SWAP ||
                plan.archetype == TransitionArchetype.FILTER_DROP_SLAM

        for (i in 2 until SIM_SAMPLES - 2) {
            val e = simEnergy[i]
            val p = i.toFloat() / (SIM_SAMPLES - 1).toFloat()
            // PHRASE_DROP_SWAP / FILTER_DROP_SLAM intentionally pull sub-bass & sweep HPF right before
            // commitProgress to create tension -> Beat 1 release; do not penalize that tension pocket as a hole,
            // while still strictly penalizing any post-drop energy collapse (e.g. cutting into a weak intro).
            val inIntentionalTensionPocket =
                isImpactCut && p in (plan.commitProgress - 0.22f)..(plan.commitProgress + 0.04f)
            if (!inIntentionalTensionPocket && e < minMid) minMid = e
            if (e > maxMid) maxMid = e
            val nearIntentionalCut = isImpactCut && abs(i - commitIdx) <= 2
            if (!nearIntentionalCut && !inIntentionalTensionPocket) {
                deltaSum += abs(simEnergy[i] - simEnergy[i - 1])
                deltaCount++
            }
        }
        if (minMid == Float.MAX_VALUE) minMid = minRef

        val meanStepDelta = if (deltaCount > 0) deltaSum / deltaCount else 0f
        val holeRatio = (minMid / minRef).coerceIn(0f, 1.5f)
        val surgeRatio = (maxMid / maxRef).coerceIn(0f, 2.5f)

        var score = 0.92f
        // Penalize hollow mid-transition energy dips.
        val holeFloor = if (isImpactCut) 0.65f else 0.72f
        if (holeRatio < holeFloor) {
            score -= ((holeFloor - holeRatio) * 0.95f).coerceIn(0f, 0.48f)
        }
        // Penalize double-energy mud/surge.
        val surgeCeiling = if (isNaturalFade) 1.38f else 1.28f
        if (surgeRatio > surgeCeiling) {
            score -= ((surgeRatio - surgeCeiling) * 0.65f).coerceIn(0f, 0.35f)
        }
        // Penalize erratic step-to-step energy jumps.
        score -= (meanStepDelta * 1.4f).coerceIn(0f, 0.25f)

        // Reward smooth endpoint continuity (or genuine tension -> drop release impact in PHRASE_DROP_SWAP).
        if (isImpactCut && endRef >= startRef * 0.90f && commitIdx in 3 until SIM_SAMPLES - 3) {
            val preCommit = simEnergy[(commitIdx - 1).coerceAtLeast(0)]
            val postCommit = simEnergy[(commitIdx + 1).coerceAtMost(SIM_SAMPLES - 1)]
            if (postCommit > preCommit * 1.10f && postCommit >= startRef * 0.85f) {
                score += 0.12f
            }
        } else {
            val endpointGap = abs(startRef - endRef)
            score += (0.08f * (1f - (endpointGap / 0.50f).coerceIn(0f, 1f)))
        }

        return score.coerceIn(0f, 1f)
    }

    private fun computeRhythmScore(
        plan: DjTransitionPlan,
        confidence: TransitionConfidence,
        outMeanPerc: Float,
        inMeanPerc: Float,
    ): Float {
        val combinedPerc = 0.5f * (outMeanPerc + inMeanPerc)
        var score =
            when {
                plan.archetype == TransitionArchetype.AMBIENT_HARMONIC_MORPH && combinedPerc < 0.35f -> 0.92f
                plan.archetype == TransitionArchetype.NATURAL_FADEOUT_BRIDGE && plan.isFadeAware -> 0.90f
                plan.tempoRegime == TempoRegime.BEAT_MATCH_DIRECT -> 0.85f + 0.15f * confidence.rhythmReliability
                plan.tempoRegime == TempoRegime.SHARED_TEMPO_BRIDGE -> 0.72f + 0.15f * confidence.rhythmReliability
                plan.archetype == TransitionArchetype.FILTER_DROP_SLAM -> 0.78f // Crisp slam avoids unsynced drum clash
                else -> {
                    // FREE_TEMPO with strong drums penalizes long overlaps (off-beat trainwreck risk).
                    val longUnsyncedPenalty =
                        if (combinedPerc >= 0.42f && plan.mixDurationMs > 9_000L) {
                            ((plan.mixDurationMs - 9_000L) / 16_000f).coerceIn(0f, 0.45f)
                        } else {
                            0f
                        }
                    (0.65f - longUnsyncedPenalty).coerceIn(0.15f, 0.75f)
                }
            }

        if (plan.useOutroLoop && plan.beatMatched) {
            score += 0.05f
        }
        when (plan.bassSwapProfile?.mode) {
            BassSwapMode.PRE_DROP_CLEAR,
            BassSwapMode.PRESERVE_OUTGOING_BASS,
            -> score += 0.04f
            BassSwapMode.TIGHT_KICK_SEPARATION -> if (!plan.beatMatched) score += 0.04f
            else -> Unit
        }
        return score.coerceIn(0f, 1f)
    }

    private fun computeHarmonicScore(
        plan: DjTransitionPlan,
        confidence: TransitionConfidence,
    ): Float {
        val h = plan.harmonicScore.coerceIn(0f, 1f)
        return when (plan.archetype) {
            TransitionArchetype.LONG_CLUB_BLEND,
            TransitionArchetype.AMBIENT_HARMONIC_MORPH,
            -> {
                // Long harmonic overlaps strongly reward key compatibility and penalize clashes.
                if (h < 0.42f) (h * 0.65f) else (0.20f + 0.80f * h)
            }

            TransitionArchetype.FILTER_DROP_SLAM -> {
                // Short slam handles dissonant key jumps gracefully.
                max(0.72f, 0.55f + 0.45f * h)
            }

            else -> (0.25f + 0.75f * h) * (0.85f + 0.15f * confidence.harmonicReliability)
        }.coerceIn(0f, 1f)
    }

    private fun computeSpeedScore(
        plan: DjTransitionPlan,
        tempoDelta: Double,
    ): Float {
        val inStretch = abs(plan.initialIncomingSpeed - 1.0f)
        val outStretch = abs(plan.outgoingTargetSpeed - 1.0f)
        val totalStretch = inStretch + outStretch * 1.35f
        if (!plan.beatMatched) {
            return if (tempoDelta <= 0.12) 0.86f else 0.94f
        }
        val sensitivity =
            when (plan.style) {
                AutoDjStyle.SMOOTH -> 6.5f
                AutoDjStyle.DYNAMIC -> 5.0f
                AutoDjStyle.IMPACT -> 3.8f
            }
        return (1.0f - totalStretch * sensitivity).coerceIn(0.35f, 1.0f)
    }

    private fun effectiveDeckGain(params: DjDeckDspProcessor.Params): Float {
        val bandFactor = (0.30f * params.lowGain + 0.45f * params.midGain + 0.25f * params.highGain).coerceIn(0f, 1.5f)
        val filterFactor =
            when (params.svfMode) {
                DjDeckDspProcessor.Params.SVF_HIGH_PASS -> {
                    if (params.svfCutoffHz > 100f) {
                        val norm = (ln((params.svfCutoffHz / 100f).toDouble()) / ln(32.0)).toFloat().coerceIn(0f, 1f)
                        1f - 0.38f * norm
                    } else {
                        1f
                    }
                }

                DjDeckDspProcessor.Params.SVF_LOW_PASS -> {
                    if (params.svfCutoffHz < 12_000f) {
                        val norm = (ln((params.svfCutoffHz.coerceAtLeast(300f) / 300f).toDouble()) / ln(40.0)).toFloat().coerceIn(0f, 1f)
                        0.55f + 0.45f * norm
                    } else {
                        1f
                    }
                }

                else -> 1f
            }
        val echoBoost = params.echoWetReturnGain * 0.28f
        return (params.dryFader * bandFactor * filterFactor + echoBoost).coerceIn(0f, 1.5f)
    }

    private fun isNearDownbeat(grid: BeatGrid, timeSec: Double): Boolean {
        val downbeatOffset = grid.downbeat.takeIf { it in grid.beatsSec.indices } ?: return false
        var i = downbeatOffset
        while (i < grid.beatsSec.size) {
            if (abs(grid.beatsSec[i] - timeSec) <= 0.12) return true
            i += 4
        }
        return false
    }
}
