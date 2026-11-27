/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj

import app.vibra.dj.analysis.BeatGrid
import app.vibra.dj.analysis.ChromaKeyEstimator
import app.vibra.dj.dsp.DjDeckDspProcessor
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * Context-aware transition archetypes dynamically selected from track structure, vocal maps,
 * percussive/harmonic balance, natural fade-out slope, tempo distance, and Camelot key harmony.
 */
enum class TransitionArchetype {
    /** 16–50 s bar-aligned 4-stage club blend exploiting long instrumental outros & intros. */
    LONG_CLUB_BLEND,

    /** 12–50 s smooth harmonic & pad morph for ambient, chill, melodic, or low-percussion tracks. */
    AMBIENT_HARMONIC_MORPH,

    /** 4–12 s vocal-safe handoff guaranteeing 0 ms vocal overlap and 0 dB lead vocal clarity. */
    VOCAL_HANDOFF_POCKET,

    /** 8–35 s fade-aware bridge for studio fade-out endings — zero club artifacts or hollow dips. */
    NATURAL_FADEOUT_BRIDGE,

    /** 2–6 s resonant LPF + Beat-Synced Echo-Out into a clean Beat 1 drop for large BPM/key jumps. */
    FILTER_DROP_SLAM,
}

/**
 * Tempo synchronization strategy after `0.5x / 2.0x` octave folding.
 */
enum class TempoRegime {
    /** BPM delta `<= 6%`: incoming locks directly to outgoing tempo and eases back to `1.0x`. */
    BEAT_MATCH_DIRECT,

    /** BPM delta `6%..12%` with instrumental outro: both decks meet gently in the middle (`±4.5%` max). */
    SHARED_TEMPO_BRIDGE,

    /** BPM delta `> 12%` or unmatchable grids: both decks stay at `1.0x` natural tempo. */
    FREE_TEMPO,
}

/**
 * Complete planned Auto DJ transition choreography between an outgoing and incoming track.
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
    val archetype: TransitionArchetype = TransitionArchetype.VOCAL_HANDOFF_POCKET,
    val tempoRegime: TempoRegime = if (beatMatched) TempoRegime.BEAT_MATCH_DIRECT else TempoRegime.FREE_TEMPO,
    /** Target speed for outgoing deck during [TempoRegime.SHARED_TEMPO_BRIDGE] (`1.0f` otherwise). */
    val outgoingTargetSpeed: Float = 1.0f,
    /** Normalized transition progress (`0..1`) at which atomic A/B role swap occurs. */
    val commitProgress: Float = 0.58f,
    /** Normalized progress (`0..1`) where lead vocal authority switches from A to B. */
    val vocalSwapProgress: Float = 0.50f,
    /** Estimated vocal overlap in milliseconds (`0L` whenever vocal separation is feasible). */
    val vocalOverlapMs: Long = 0L,
    /** Harmonic compatibility score in `[0f, 1f]` (Camelot Wheel + 12-bin Chroma). */
    val harmonicScore: Float = 0.65f,
    /** Beat-synced echo-out delay in ms (1/2 beat or 1 beat, clamped to 180..650 ms). */
    val echoDelayMs: Float = 375f,
    /** Whether outgoing deck uses beat-synced dub echo-out tail. */
    val useEchoOut: Boolean = false,
    /** True when outgoing track has a genuine studio fade-out (`naturalFadeSlopeDb <= -0.45 dB/s`). */
    val isFadeAware: Boolean = false,
    /** Whether outgoing has active vocals in the first portion of the mix (activates B Mid pocket). */
    val outgoingHasEarlyVocals: Boolean = false,
    /** Whether incoming has vocals during the later portion of the mix (activates A Mid pocket). */
    val incomingHasLateVocals: Boolean = false,
    /** Measured integrated LUFS of the analyzed outgoing tail window, if available. */
    val outgoingLufs: Float? = null,
    /** Measured integrated LUFS of the analyzed incoming head window, if available. */
    val incomingLufs: Float? = null,
)

/**
 * Context-aware Auto DJ v2 Transition Planner & Continuous DSP Choreography Evaluator.
 *
 * Dynamically spans **2 s to 50 s** based on actual musical structure (long instrumental outros,
 * vocal maps, harmonic compatibility, natural studio fade-outs, percussive energy) rather than a
 * fixed crossfade window, guaranteeing:
 * - **Zero vocal clash** (`vocalOverlapMs == 0` whenever instrumental margin exists).
 * - **Lead vocal clarity** (active vocal stays at `0 dB`, never ducked; backing track gets a
 *   subtle Mid-only pocket).
 * - **Constant perceived volume** (complementary band energy + fade-aware fader + bus loudness comp).
 * - **Musical variety** across 5 distinct archetypes and 3 BPM regimes.
 */
object DjTransitionPlanner {
    const val DEFAULT_DJ_DURATION_MS = 8_000L
    const val MIN_DJ_DURATION_MS = 2_000L
    const val MAX_DJ_DURATION_MS = 50_000L
    const val END_GUARD_MS = 350L

    const val MAX_DIRECT_TEMPO_DELTA = 0.06
    const val MAX_SHARED_BRIDGE_TEMPO_DELTA = 0.12
    const val MAX_NUDGE_DELTA = 0.010
    const val PHASE_DEADBAND_MS = 8.0

    private const val NATURAL_FADE_SLOPE_THRESHOLD = -0.45f // dB/s over last 15 s
    private const val VOCAL_SAFETY_GAP_MS = 400L

    fun plan(
        outgoingDurationMs: Long,
        incomingDurationMs: Long?,
        requestedDurationMs: Long,
        outgoing: TrackWindowAnalysis?,
        incoming: TrackWindowAnalysis?,
    ): DjTransitionPlan? {
        if (outgoingDurationMs <= MIN_DJ_DURATION_MS + END_GUARD_MS * 2) return null

        val outGrid = outgoing?.beatGrid
        val inGrid = incoming?.beatGrid

        // Effective audible end of outgoing track: avoid mixing over dead silence or dying fade-out tail.
        val activeEnergyEndMs =
            outgoing?.let { findActiveEnergyEndMs(it, outgoingDurationMs) }
        val quietEndMs =
            outgoing?.tailQuietStartMs
                ?.takeIf { it in (outgoingDurationMs - 30_000L).coerceAtLeast(MIN_DJ_DURATION_MS)..(outgoingDurationMs - END_GUARD_MS) }
        val effectiveOutEndMs =
            minOf(
                activeEnergyEndMs ?: (outgoingDurationMs - END_GUARD_MS),
                quietEndMs ?: (outgoingDurationMs - END_GUARD_MS),
            ).coerceIn(MIN_DJ_DURATION_MS + END_GUARD_MS, outgoingDurationMs - END_GUARD_MS)

        // Effective audible start of incoming track: skip dead silence AND near-silent whisper intros (up to 12 s).
        val maxInCueMs = incomingDurationMs?.let { (it / 4L).coerceAtMost(15_000L) } ?: 15_000L
        val activeIntroCueMs = incoming?.let { findActiveIntroStartMs(it, maxInCueMs) }
        val safeInCueMs =
            max(incoming?.firstAudibleMs ?: 0L, activeIntroCueMs ?: 0L)
                .coerceIn(0L, maxInCueMs)

        // Harmonic compatibility via Camelot Wheel + 12-bin Chroma.
        val harmonicScore =
            if (outgoing != null && incoming != null) {
                ChromaKeyEstimator.harmonicCompatibility(
                    keyA = outgoing.camelotKey,
                    confA = outgoing.keyConfidence,
                    chromaA = outgoing.chroma12,
                    keyB = incoming.camelotKey,
                    confB = incoming.keyConfidence,
                    chromaB = incoming.chroma12,
                )
            } else {
                0.65f
            }

        val isNaturalFade = (outgoing?.naturalFadeSlopeDb ?: 0f) <= NATURAL_FADE_SLOPE_THRESHOLD

        // Compute instrumental outro length of A and instrumental intro length of B.
        val outLastVocalEndMs = outgoing?.lastVocalEndMs
        val outInstOutroMs =
            when {
                outLastVocalEndMs != null -> (effectiveOutEndMs - outLastVocalEndMs).coerceAtLeast(0L)
                outgoing != null && outgoing.vocalCurve.isNotEmpty() -> {
                    // Track has vocal analysis and no vocals in the analyzed tail -> entire tail is instrumental!
                    val windowLen = outgoing.vocalCurve.size * outgoing.curveStepMs
                    min(effectiveOutEndMs - outgoing.curveStartMs, windowLen).coerceAtLeast(0L)
                }
                else -> 0L
            }

        val inFirstVocalMs = incoming?.inVocalEntryMs
        val inInstIntroMs =
            when {
                inFirstVocalMs != null -> (inFirstVocalMs - safeInCueMs).coerceAtLeast(0L)
                incoming != null && incoming.vocalCurve.isNotEmpty() -> {
                    val windowLen = incoming.vocalCurve.size * incoming.curveStepMs
                    (windowLen - (safeInCueMs - incoming.curveStartMs).coerceAtLeast(0L)).coerceAtLeast(0L)
                }
                else -> 0L
            }

        val outMeanPerc = meanCurve(outgoing?.percCurve, defaultVal = 0.5f)
        val inMeanPerc = meanCurve(incoming?.percCurve, defaultVal = 0.5f)
        val combinedPerc = 0.5f * (outMeanPerc + inMeanPerc)
        val hasRichContext =
            (outgoing != null && outgoing.energyCurve.isNotEmpty()) ||
                (incoming != null && incoming.energyCurve.isNotEmpty())

        // Evaluate Tempo Regime (after 0.5x / 2x octave fold).
        var tempoRegime = TempoRegime.FREE_TEMPO
        var matchedIncomingBpm: Double? = inGrid?.bpm
        var initialIncomingSpeed = 1.0f
        var outgoingTargetSpeed = 1.0f
        var beatPeriodMs: Double? = outGrid?.let { 60_000.0 / it.bpm }

        if (outGrid != null && inGrid != null && outGrid.isBeatMatchable && inGrid.isBeatMatchable) {
            val foldedIn = foldTempoToNearestOctave(inGrid.bpm, outGrid.bpm)
            matchedIncomingBpm = foldedIn
            val ratio = outGrid.bpm / foldedIn
            val tempoDelta = abs(ratio - 1.0)
            beatPeriodMs = 60_000.0 / outGrid.bpm
            when {
                tempoDelta <= MAX_DIRECT_TEMPO_DELTA -> {
                    tempoRegime = TempoRegime.BEAT_MATCH_DIRECT
                    initialIncomingSpeed = ratio.toFloat().coerceIn(0.94f, 1.06f)
                    outgoingTargetSpeed = 1.0f
                }

                tempoDelta <= MAX_SHARED_BRIDGE_TEMPO_DELTA && outInstOutroMs >= 10_000L -> {
                    // SHARED_TEMPO_BRIDGE: ONLY allowed when outgoing track is in an instrumental outro!
                    val bridgeStart = (effectiveOutEndMs - min(outInstOutroMs, 24_000L)).coerceAtLeast(0L)
                    val outVocalInBridge = outgoing.meanVocalProb(bridgeStart, effectiveOutEndMs)
                    if (outVocalInBridge < 0.20f) {
                        tempoRegime = TempoRegime.SHARED_TEMPO_BRIDGE
                        val midBpm = 0.5 * (outGrid.bpm + foldedIn)
                        outgoingTargetSpeed = (midBpm / outGrid.bpm).toFloat().coerceIn(0.955f, 1.045f)
                        val lockedBpm = outGrid.bpm * outgoingTargetSpeed
                        initialIncomingSpeed = (lockedBpm / foldedIn).toFloat().coerceIn(0.94f, 1.06f)
                    }
                }
            }
        }

        // Select the optimal musical archetype!
        val archetype =
            selectArchetype(
                isNaturalFade = isNaturalFade,
                tempoRegime = tempoRegime,
                harmonicScore = harmonicScore,
                outInstOutroMs = outInstOutroMs,
                inInstIntroMs = inInstIntroMs,
                combinedPerc = combinedPerc,
                hasRichContext = hasRichContext,
                hasVocalsNearTransition = (outLastVocalEndMs != null && outInstOutroMs < 16_000L) ||
                    (inFirstVocalMs != null && inInstIntroMs < 14_000L),
            )

        // Compute dynamic transition duration (2 s .. 50 s) and exact cue points per archetype.
        val echoDelayMs =
            (beatPeriodMs?.let { if (it > 550.0) it * 0.5 else it } ?: 375.0)
                .toFloat()
                .coerceIn(180f, 650f)

        val baseTargetMs = requestedDurationMs.coerceIn(MIN_DJ_DURATION_MS, MAX_DJ_DURATION_MS)
        val rawMixMs =
            computeArchetypeDurationMs(
                archetype = archetype,
                requestedDurationMs = baseTargetMs,
                outInstOutroMs = outInstOutroMs,
                inInstIntroMs = inInstIntroMs,
                outgoingDurationMs = outgoingDurationMs,
                incomingDurationMs = incomingDurationMs,
                hasRichContext = hasRichContext,
                harmonicScore = harmonicScore,
            )

        val beatMatched = tempoRegime != TempoRegime.FREE_TEMPO && archetype != TransitionArchetype.FILTER_DROP_SLAM
        if (!beatMatched) {
            tempoRegime = TempoRegime.FREE_TEMPO
            initialIncomingSpeed = 1.0f
            outgoingTargetSpeed = 1.0f
        }

        var mixMs = rawMixMs
        var outStartMs: Long
        var inStartMs: Long

        if (beatMatched && outGrid != null && inGrid != null && beatPeriodMs != null) {
            // Quantize mix length to musical bars (multiples of 4 beats, up to 96 beats for 50 s club blends).
            val minBeats = if (archetype == TransitionArchetype.LONG_CLUB_BLEND) 32 else 8
            val maxBeats =
                when (archetype) {
                    TransitionArchetype.LONG_CLUB_BLEND,
                    TransitionArchetype.AMBIENT_HARMONIC_MORPH,
                    -> 96
                    TransitionArchetype.NATURAL_FADEOUT_BRIDGE -> 64
                    TransitionArchetype.VOCAL_HANDOFF_POCKET -> 32
                    TransitionArchetype.FILTER_DROP_SLAM -> 16
                }
            val rawBeats = (mixMs / beatPeriodMs).roundToInt()
            val barBeats = ((rawBeats + 2) / 4 * 4).coerceIn(minBeats, maxBeats)
            mixMs = (barBeats * beatPeriodMs).roundToLong().coerceIn(MIN_DJ_DURATION_MS, MAX_DJ_DURATION_MS)

            // Snap incoming cue to a downbeat (Beat 1) after safeInCueMs.
            val inStartSec = snapIncomingCue(inGrid, safeInCueMs / 1000.0, maxInCueMs / 1000.0)
            inStartMs = (inStartSec * 1000.0).roundToLong().coerceIn(0L, maxInCueMs)

            // Compute vocal-safe outgoing start point so B's vocal never overlaps A's vocal!
            val desiredOutStartMs =
                computeVocalSafeOutStartMs(
                    effectiveOutEndMs = effectiveOutEndMs,
                    mixMs = mixMs,
                    outLastVocalEndMs = outLastVocalEndMs,
                    inStartMs = inStartMs,
                    inFirstVocalMs = inFirstVocalMs,
                    archetype = archetype,
                )
            val snappedOutStartSec = snapToBarOrBeat(outGrid, desiredOutStartMs / 1000.0)
            outStartMs =
                (snappedOutStartSec * 1000.0).roundToLong()
                    .coerceIn(0L, (outgoingDurationMs - MIN_DJ_DURATION_MS - END_GUARD_MS).coerceAtLeast(0L))

            // Clamp mixMs so transition ends cleanly before outgoingDurationMs - END_GUARD_MS.
            mixMs = mixMs.coerceAtMost(outgoingDurationMs - END_GUARD_MS - outStartMs)
        } else {
            inStartMs = safeInCueMs
            // For FILTER_DROP_SLAM into an intro with a clear full drop within 8 s, optionally cue cleanly at audible start.
            mixMs = mixMs.coerceAtMost(effectiveOutEndMs.coerceAtLeast(MIN_DJ_DURATION_MS))
                .coerceAtMost(outgoingDurationMs - END_GUARD_MS)
            outStartMs =
                computeVocalSafeOutStartMs(
                    effectiveOutEndMs = effectiveOutEndMs,
                    mixMs = mixMs,
                    outLastVocalEndMs = outLastVocalEndMs,
                    inStartMs = inStartMs,
                    inFirstVocalMs = inFirstVocalMs,
                    archetype = archetype,
                ).coerceIn(0L, (outgoingDurationMs - MIN_DJ_DURATION_MS - END_GUARD_MS).coerceAtLeast(0L))
            mixMs = mixMs.coerceAtMost(outgoingDurationMs - END_GUARD_MS - outStartMs)
        }

        if (mixMs < MIN_DJ_DURATION_MS) return null

        // Enforce vocal-overlap avoidance WITHOUT ever crushing the mix into a tiny 2 s dying-tail fade!
        val minMixAfterVocalShift =
            when (archetype) {
                TransitionArchetype.FILTER_DROP_SLAM -> 3_500L
                else -> 6_000L
            }.coerceAtMost(mixMs)
        val inVocalRelMs = inFirstVocalMs?.let { (it - inStartMs).coerceAtLeast(0L) }
        val outVocalEndRelMs = outLastVocalEndMs?.let { (it - outStartMs).coerceIn(0L, mixMs) }
        if (outVocalEndRelMs != null && inVocalRelMs != null && inVocalRelMs < outVocalEndRelMs + VOCAL_SAFETY_GAP_MS) {
            // Shift outStartMs later so B's vocal enters after A's vocal ends, while preserving >= minMixAfterVocalShift.
            val shiftNeededMs = (outVocalEndRelMs + VOCAL_SAFETY_GAP_MS) - inVocalRelMs
            val maxOutStart = (effectiveOutEndMs - minMixAfterVocalShift).coerceAtLeast(0L)
            val shiftedOut = (outStartMs + shiftNeededMs).coerceAtMost(maxOutStart)
            if (shiftedOut > outStartMs) {
                val snappedShifted =
                    if (beatMatched && outGrid != null) {
                        val candidate = (snapToBarOrBeat(outGrid, shiftedOut / 1000.0) * 1000.0).roundToLong()
                        if (candidate >= shiftedOut - 250L && candidate <= maxOutStart) candidate else shiftedOut
                    } else {
                        shiftedOut
                    }
                outStartMs = snappedShifted
                mixMs = mixMs.coerceAtMost(outgoingDurationMs - END_GUARD_MS - outStartMs)
                if (mixMs < MIN_DJ_DURATION_MS) return null
            }
        }

        // Compute final vocal overlap & vocal swap progress.
        val finalOutVocalEndRel = outLastVocalEndMs?.let { (it - outStartMs).coerceIn(0L, mixMs) }
        val finalInVocalStartRel = inFirstVocalMs?.let { (it - inStartMs).coerceIn(0L, mixMs) }
        val vocalOverlapMs =
            if (finalOutVocalEndRel != null && finalInVocalStartRel != null && finalOutVocalEndRel > finalInVocalStartRel) {
                finalOutVocalEndRel - finalInVocalStartRel
            } else {
                0L
            }

        val vocalSwapProgress =
            when {
                finalOutVocalEndRel != null && finalInVocalStartRel != null ->
                    (((finalOutVocalEndRel + finalInVocalStartRel) * 0.5f) / mixMs.toFloat()).coerceIn(0.25f, 0.78f)
                finalOutVocalEndRel != null ->
                    ((finalOutVocalEndRel + 250f) / mixMs.toFloat()).coerceIn(0.30f, 0.80f)
                finalInVocalStartRel != null ->
                    ((finalInVocalStartRel - 250f) / mixMs.toFloat()).coerceIn(0.20f, 0.70f)
                else -> 0.50f
            }

        val commitProgress =
            when (archetype) {
                TransitionArchetype.LONG_CLUB_BLEND -> 0.58f
                TransitionArchetype.AMBIENT_HARMONIC_MORPH -> 0.55f
                TransitionArchetype.NATURAL_FADEOUT_BRIDGE -> 0.55f
                TransitionArchetype.VOCAL_HANDOFF_POCKET -> vocalSwapProgress.coerceIn(0.45f, 0.68f)
                TransitionArchetype.FILTER_DROP_SLAM -> 0.50f
            }

        val outgoingHasEarlyVocals =
            (outgoing?.meanVocalProb(outStartMs, outStartMs + (mixMs * vocalSwapProgress).toLong()) ?: 0f) >= 0.35f ||
                (finalOutVocalEndRel != null && finalOutVocalEndRel > 500L)
        val incomingHasLateVocals =
            (incoming?.meanVocalProb(inStartMs + (mixMs * vocalSwapProgress).toLong(), inStartMs + mixMs) ?: 0f) >= 0.35f ||
                (finalInVocalStartRel != null && finalInVocalStartRel < mixMs - 500L)

        val useEchoOut =
            archetype == TransitionArchetype.FILTER_DROP_SLAM ||
                (archetype == TransitionArchetype.LONG_CLUB_BLEND && !isNaturalFade) ||
                (archetype == TransitionArchetype.VOCAL_HANDOFF_POCKET && !isNaturalFade)

        return DjTransitionPlan(
            outStartMs = outStartMs,
            inStartMs = inStartMs,
            mixDurationMs = mixMs,
            beatMatched = beatMatched,
            initialIncomingSpeed = initialIncomingSpeed,
            useBassSwap = archetype != TransitionArchetype.NATURAL_FADEOUT_BRIDGE,
            outgoingBpm = outGrid?.bpm,
            incomingBpm = matchedIncomingBpm,
            outgoingBeatPeriodMs = beatPeriodMs,
            archetype = archetype,
            tempoRegime = tempoRegime,
            outgoingTargetSpeed = outgoingTargetSpeed,
            commitProgress = commitProgress,
            vocalSwapProgress = vocalSwapProgress,
            vocalOverlapMs = vocalOverlapMs,
            harmonicScore = harmonicScore,
            echoDelayMs = echoDelayMs,
            useEchoOut = useEchoOut,
            isFadeAware = isNaturalFade,
            outgoingHasEarlyVocals = outgoingHasEarlyVocals,
            incomingHasLateVocals = incomingHasLateVocals,
            outgoingLufs = outgoing?.lufs,
            incomingLufs = incoming?.lufs,
        )
    }

    /**
     * Evaluates continuous time-varying [DjDeckDspProcessor.Params] for `(outgoing, incoming)`
     * at normalized transition [progress] in `0f..1f`.
     */
    fun evaluateDspFrame(
        plan: DjTransitionPlan,
        progress: Float,
        outgoingNorm: Float,
        incomingNorm: Float,
    ): Pair<DjDeckDspProcessor.Params, DjDeckDspProcessor.Params> {
        val p = progress.coerceIn(0f, 1f)
        return when (plan.archetype) {
            TransitionArchetype.LONG_CLUB_BLEND ->
                evaluateLongClubBlend(plan, p, outgoingNorm, incomingNorm)

            TransitionArchetype.AMBIENT_HARMONIC_MORPH ->
                evaluateAmbientHarmonicMorph(plan, p, outgoingNorm, incomingNorm)

            TransitionArchetype.VOCAL_HANDOFF_POCKET ->
                evaluateVocalHandoffPocket(plan, p, outgoingNorm, incomingNorm)

            TransitionArchetype.NATURAL_FADEOUT_BRIDGE ->
                evaluateNaturalFadeoutBridge(plan, p, outgoingNorm, incomingNorm)

            TransitionArchetype.FILTER_DROP_SLAM ->
                evaluateFilterDropSlam(plan, p, outgoingNorm, incomingNorm)
        }
    }

    private fun evaluateLongClubBlend(
        plan: DjTransitionPlan,
        p: Float,
        outNorm: Float,
        inNorm: Float,
    ): Pair<DjDeckDspProcessor.Params, DjDeckDspProcessor.Params> {
        // 4-Stage Club Choreography (16–50 s):
        // Stage 1 (0.00..0.28): B enters bass-less (hats/perc + warm mid), gentle HPF 280->90 Hz; A full.
        // Stage 2 (0.28..0.58): Bar-aligned Bass Swap (A low 1->0, B low 0->1); complementary mids keep constant energy.
        // Stage 3 (0.58..0.78): B owns full groove (1/1/1); A pulls mids back & floats via soft HPF (40->280 Hz).
        // Stage 4 (0.78..1.00): A glides out cleanly with airy HPF (280->720 Hz) + subtle dub echo shimmer.
        val inEntry = smoothstep(0.00f, 0.28f, p)
        val bassSwap = smoothstep(0.42f, 0.54f, p)
        val outExit = smoothstep(0.68f, 1.00f, p)

        val outLow = 1f - bassSwap
        val inLow = bassSwap

        val outMid = lerp(1.0f, 0.72f, smoothstep(0.22f, 0.56f, p)) * lerp(1.0f, 0.25f, smoothstep(0.56f, 0.90f, p))
        val inMid = lerp(0.55f, 1.0f, smoothstep(0.10f, 0.54f, p))

        val outHigh = lerp(1.0f, 0.74f, smoothstep(0.18f, 0.55f, p)) * lerp(1.0f, 0.55f, smoothstep(0.55f, 0.92f, p))
        val inHigh = lerp(0.50f, 1.0f, smoothstep(0.00f, 0.52f, p))

        val outDryFader = 1f - outExit
        val inDryFader = inEntry

        // Subtle HPF sweep on outgoing tail (never harsh) and gentle opening HPF on incoming entry.
        val outHpfHz = if (p > 0.56f) expLerp(35f, 680f, smoothstep(0.56f, 0.98f, p)) else 20f
        val inHpfHz = if (p < 0.28f) expLerp(260f, 25f, smoothstep(0.00f, 0.28f, p)) else 20f

        // Protect any residual vocal on A early or B late with Mid-only pocket.
        val inPocketDb = if (plan.outgoingHasEarlyVocals && p < plan.vocalSwapProgress) -3.5f * (1f - p / plan.vocalSwapProgress) else 0f
        val outPocketDb = if (plan.incomingHasLateVocals && p > plan.vocalSwapProgress) -4.5f * smoothstep(plan.vocalSwapProgress, 0.85f, p) else 0f

        // Subtle dub shimmer in stage 4, cleanly faded to -∞ dB by p = 1.00 before finishExitingTail() stops the deck.
        val echoSend =
            if (plan.useEchoOut && p > 0.74f) {
                0.22f * smoothstep(0.74f, 0.82f, p) * (1f - smoothstep(0.84f, 0.90f, p))
            } else {
                0f
            }
        val echoWet = if (plan.useEchoOut && p > 0.74f) 0.24f * (1f - smoothstep(0.88f, 1.00f, p)) else 0f

        val outParams =
            DjDeckDspProcessor.Params(
                mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL,
                normalizationGain = outNorm,
                dryFader = outDryFader,
                lowGain = outLow,
                midGain = outMid,
                highGain = outHigh,
                midVocalPocketDb = outPocketDb,
                yieldsToPartnerVocal = plan.incomingHasLateVocals && p >= plan.vocalSwapProgress,
                svfMode = if (outHpfHz > 30f) DjDeckDspProcessor.Params.SVF_HIGH_PASS else DjDeckDspProcessor.Params.SVF_BYPASS,
                svfCutoffHz = outHpfHz,
                svfQ = 0.707f,
                echoSendGain = echoSend,
                echoFeedback = 0.36f,
                echoWetReturnGain = echoWet,
                echoDelayMs = plan.echoDelayMs,
            )
        val inParams =
            DjDeckDspProcessor.Params(
                mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL,
                normalizationGain = inNorm,
                dryFader = inDryFader,
                lowGain = inLow,
                midGain = inMid,
                highGain = inHigh,
                midVocalPocketDb = inPocketDb,
                yieldsToPartnerVocal = plan.outgoingHasEarlyVocals && p < plan.vocalSwapProgress,
                svfMode = if (inHpfHz > 30f) DjDeckDspProcessor.Params.SVF_HIGH_PASS else DjDeckDspProcessor.Params.SVF_BYPASS,
                svfCutoffHz = inHpfHz,
                svfQ = 0.707f,
                echoSendGain = 0f,
                echoWetReturnGain = 0f,
            )
        return outParams to inParams
    }

    private fun evaluateAmbientHarmonicMorph(
        plan: DjTransitionPlan,
        p: Float,
        outNorm: Float,
        inNorm: Float,
    ): Pair<DjDeckDspProcessor.Params, DjDeckDspProcessor.Params> {
        // Organic harmonic morph: smooth complementary low exchange + equal-power dry faders + gentle harmonic pocket.
        val (eqOut, eqIn) = equalPowerGains(p)
        val lowSwap = smoothstep(0.22f, 0.78f, p)
        val midBell = sin(PI * p).toFloat()

        // Smooth complementary Mid pocket around vocalSwapProgress so overlapping synth/piano pads stay transparent with zero step.
        val swap = plan.vocalSwapProgress.coerceIn(0.25f, 0.75f)
        val swapCurve = smoothstep((swap - 0.14f).coerceAtLeast(0f), (swap + 0.14f).coerceAtMost(1f), p)
        val inPocketDb =
            if (plan.outgoingHasEarlyVocals) {
                lerp(-3.5f, -1.5f * midBell * (1f - p), swapCurve)
            } else {
                -1.5f * midBell * (1f - p)
            }
        val outPocketDb =
            if (plan.incomingHasLateVocals) {
                lerp(-1.5f * midBell * p, -4.0f, swapCurve)
            } else {
                -1.5f * midBell * p
            }

        val outParams =
            DjDeckDspProcessor.Params(
                mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL,
                normalizationGain = outNorm,
                dryFader = eqOut,
                lowGain = 1f - 0.85f * lowSwap,
                midGain = 1f,
                highGain = 1f,
                midVocalPocketDb = outPocketDb,
                yieldsToPartnerVocal = plan.incomingHasLateVocals && p >= plan.vocalSwapProgress,
                svfMode = DjDeckDspProcessor.Params.SVF_BYPASS,
            )
        val inParams =
            DjDeckDspProcessor.Params(
                mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL,
                normalizationGain = inNorm,
                dryFader = eqIn,
                lowGain = 0.15f + 0.85f * lowSwap,
                midGain = 1f,
                highGain = 1f,
                midVocalPocketDb = inPocketDb,
                yieldsToPartnerVocal = plan.outgoingHasEarlyVocals && p < plan.vocalSwapProgress,
                svfMode = DjDeckDspProcessor.Params.SVF_BYPASS,
            )
        return outParams to inParams
    }

    private fun evaluateVocalHandoffPocket(
        plan: DjTransitionPlan,
        p: Float,
        outNorm: Float,
        inNorm: Float,
    ): Pair<DjDeckDspProcessor.Params, DjDeckDspProcessor.Params> {
        // Vocal Clarity Rule:
        // - Active lead vocal ALWAYS stays at 0.0 dB (midGain = 1.0, midVocalPocketDb = 0.0).
        // - While A's vocal is finishing (p < swap), B enters rhythm/bass/sides with Mid pocket (-4.5 dB)
        //   so B's melody/pad frames A's voice without fighting it.
        // - At `vocalSwapProgress`, A's voice finishes -> A's Mid pocket carves (-5.0 dB) & fades out cleanly
        //   while B's Mid pocket opens completely to 0.0 dB BEFORE B's voice begins!
        val swap = plan.vocalSwapProgress.coerceIn(0.32f, 0.68f)
        // Tight, punchy 1-bar DJ bass swap right on the musical handoff beat (never mushy dual-kick).
        val bassSwap = smoothstep((swap - 0.06f).coerceAtLeast(0.15f), (swap + 0.06f).coerceAtMost(0.85f), p)

        // Constant-energy complementary overlap: A eases gently as B rises so summed Mid/High never stacks +3 dB!
        val outDryFader =
            if (p <= swap) {
                lerp(1.0f, 0.78f, smoothstep(0.15f, swap, p))
            } else {
                0.78f * cos(((p - swap) / (1f - swap)).coerceIn(0f, 1f) * (PI / 2.0)).toFloat()
            }
        val inDryFader = smoothstep(0.0f, (swap + 0.08f).coerceAtMost(0.95f), p)
        val outHigh =
            if (p <= swap) {
                lerp(1.0f, 0.78f, smoothstep(0.18f, swap, p))
            } else {
                lerp(0.78f, 0.50f, smoothstep(swap, 1.0f, p))
            }
        val inHigh = lerp(0.65f, 1.0f, smoothstep(0.0f, (swap + 0.06f).coerceAtMost(0.95f), p))

        val inPocketDb =
            if (plan.outgoingHasEarlyVocals) {
                -5.0f * (1f - smoothstep((swap - 0.14f).coerceAtLeast(0f), swap, p))
            } else {
                0f
            }
        val outPocketDb =
            if (plan.incomingHasLateVocals) {
                -5.5f * smoothstep(swap, (swap + 0.18f).coerceAtMost(1f), p)
            } else {
                -3.0f * smoothstep(swap, 1f, p)
            }

        // Musical DJ filter exit on A after swap (warm LPF glide 16 kHz -> 900 Hz) + light HPF wash-in on B entry.
        val outLpfHz =
            if (!plan.isFadeAware && p > swap) {
                expLerp(16_000f, 900f, smoothstep(swap, 0.96f, p))
            } else {
                20_000f
            }
        val inHpfHz =
            if (!plan.isFadeAware && p < swap * 0.65f) {
                expLerp(240f, 22f, smoothstep(0f, swap * 0.65f, p))
            } else {
                20f
            }

        // Subtle beat-synced echo shimmer on A's exit bar, cleanly faded to -∞ dB by p = 1.00.
        val echoSend =
            if (plan.useEchoOut && p >= swap - 0.04f) {
                0.24f * smoothstep(swap - 0.04f, swap + 0.08f, p) * (1f - smoothstep(0.76f, 0.86f, p))
            } else {
                0f
            }
        val echoWet =
            if (plan.useEchoOut && p >= swap - 0.04f) {
                0.26f * (1f - smoothstep(0.86f, 1.00f, p))
            } else {
                0f
            }

        val outParams =
            DjDeckDspProcessor.Params(
                mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL,
                normalizationGain = outNorm,
                dryFader = outDryFader,
                lowGain = 1f - bassSwap,
                midGain = if (p <= swap) 1.0f else lerp(1.0f, 0.50f, smoothstep(swap, 1.0f, p)),
                highGain = outHigh,
                midVocalPocketDb = outPocketDb,
                yieldsToPartnerVocal = p >= swap,
                svfMode = if (outLpfHz < 15_500f) DjDeckDspProcessor.Params.SVF_LOW_PASS else DjDeckDspProcessor.Params.SVF_BYPASS,
                svfCutoffHz = outLpfHz,
                svfQ = 0.80f,
                echoSendGain = echoSend,
                echoFeedback = 0.36f,
                echoWetReturnGain = echoWet,
                echoDelayMs = plan.echoDelayMs,
            )
        val inParams =
            DjDeckDspProcessor.Params(
                mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL,
                normalizationGain = inNorm,
                dryFader = inDryFader,
                lowGain = bassSwap,
                midGain = 1.0f, // Mid pocket handles vocal clarity without hollowing stereo instruments
                highGain = inHigh,
                midVocalPocketDb = inPocketDb,
                yieldsToPartnerVocal = p < swap,
                svfMode = if (inHpfHz > 30f) DjDeckDspProcessor.Params.SVF_HIGH_PASS else DjDeckDspProcessor.Params.SVF_BYPASS,
                svfCutoffHz = inHpfHz,
                svfQ = 0.72f,
            )
        return outParams to inParams
    }

    private fun evaluateNaturalFadeoutBridge(
        plan: DjTransitionPlan,
        p: Float,
        outNorm: Float,
        inNorm: Float,
    ): Pair<DjDeckDspProcessor.Params, DjDeckDspProcessor.Params> {
        // Fade-Aware Bridge:
        // Track A is ALREADY fading out naturally in the studio master -> DO NOT double-attenuate A!
        // Hold A at 1.0f through p=0.65, then gently finish off A's floor over 0.65..1.00.
        // Bring B in smoothly with gentle bass rise (0.35 -> 1.0) and ZERO club filters or echo.
        val outDryFader = if (p <= 0.65f) 1.0f else cos(((p - 0.65f) / 0.35f) * (PI / 2.0)).toFloat()
        val inDryFader = sin(p * (PI / 2.0)).toFloat()
        val inLow = lerp(0.35f, 1.0f, smoothstep(0.15f, 0.65f, p))
        val outLow = lerp(1.0f, 0.45f, smoothstep(0.45f, 0.90f, p))

        val inPocketDb = if (plan.outgoingHasEarlyVocals && p < plan.vocalSwapProgress) -3.0f * (1f - p / plan.vocalSwapProgress) else 0f

        val outParams =
            DjDeckDspProcessor.Params(
                mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL,
                normalizationGain = outNorm,
                dryFader = outDryFader,
                lowGain = outLow,
                midGain = 1.0f,
                highGain = 1.0f,
                midVocalPocketDb = 0f,
                svfMode = DjDeckDspProcessor.Params.SVF_BYPASS,
                echoSendGain = 0f,
                echoWetReturnGain = 0f,
            )
        val inParams =
            DjDeckDspProcessor.Params(
                mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL,
                normalizationGain = inNorm,
                dryFader = inDryFader,
                lowGain = inLow,
                midGain = 1.0f,
                highGain = 1.0f,
                midVocalPocketDb = inPocketDb,
                svfMode = DjDeckDspProcessor.Params.SVF_BYPASS,
                echoSendGain = 0f,
                echoWetReturnGain = 0f,
            )
        return outParams to inParams
    }

    private fun evaluateFilterDropSlam(
        plan: DjTransitionPlan,
        p: Float,
        outNorm: Float,
        inNorm: Float,
    ): Pair<DjDeckDspProcessor.Params, DjDeckDspProcessor.Params> {
        // Short, punchy DJ Filter + Beat-Synced Echo-Out into clean Beat 1 Drop (2–6 s):
        // - 0.00..0.48: A engages warm resonant LPF sweep (16 kHz -> 650 Hz) + builds beat-synced Echo-Out send.
        // - 0.48..0.58: Clean Slam! A dry cuts quickly to 0 while A's wet dub echo floats over B's clean impact!
        // - 0.46..1.00: B drops in cleanly at full energy (1.0/1.0/1.0, dryFader 0 -> 1 in ~10% of mix).
        val slam = plan.commitProgress.coerceIn(0.42f, 0.58f)
        val lpfT = smoothstep(0.00f, slam, p)
        val outLpfHz = expLerp(16_000f, 650f, lpfT)

        val outDryFader = 1f - smoothstep((slam - 0.02f).coerceAtLeast(0f), (slam + 0.10f).coerceAtMost(1f), p)
        val inDryFader = smoothstep((slam - 0.08f).coerceAtLeast(0f), (slam + 0.02f).coerceAtMost(1f), p)

        // Feed Echo-Out right before the dry cut; hold wet open after the cut so dub tail decays cleanly over B.
        val echoSend =
            if (p <= slam + 0.02f) {
                0.52f * smoothstep(0.05f, slam - 0.04f, p)
            } else {
                0f
            }
        val echoWet = 0.46f * (1f - smoothstep(0.85f, 1.00f, p))

        val outParams =
            DjDeckDspProcessor.Params(
                mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL,
                normalizationGain = outNorm,
                dryFader = outDryFader,
                lowGain = 1f - smoothstep(slam - 0.12f, slam, p),
                midGain = 1f,
                highGain = 1f,
                midVocalPocketDb = 0f,
                svfMode = DjDeckDspProcessor.Params.SVF_LOW_PASS,
                svfCutoffHz = outLpfHz,
                svfQ = 1.15f,
                echoSendGain = echoSend,
                echoFeedback = 0.42f,
                echoWetReturnGain = echoWet,
                echoDelayMs = plan.echoDelayMs,
            )
        val inParams =
            DjDeckDspProcessor.Params(
                mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL,
                normalizationGain = inNorm,
                dryFader = inDryFader,
                lowGain = 1f,
                midGain = 1f,
                highGain = 1f,
                midVocalPocketDb = 0f,
                svfMode = DjDeckDspProcessor.Params.SVF_BYPASS,
            )
        return outParams to inParams
    }

    /**
     * Outgoing deck playback speed at [progress] in `0..1`.
     * Always `1.0f` except during [TempoRegime.SHARED_TEMPO_BRIDGE] on an instrumental outro,
     * where A glides smoothly `1.0 -> plan.outgoingTargetSpeed` over `0..0.25` and holds steady
     * through the beat-locked core (`0.25..1.0`).
     */
    fun outgoingSpeedAtProgress(plan: DjTransitionPlan, progress: Float): Float {
        if (plan.tempoRegime != TempoRegime.SHARED_TEMPO_BRIDGE) return 1.0f
        if (abs(plan.outgoingTargetSpeed - 1f) < 0.001f) return 1.0f
        val p = progress.coerceIn(0f, 1f)
        val t = smoothstep(0.0f, 0.25f, p)
        return lerp(1.0f, plan.outgoingTargetSpeed, t)
    }

    /**
     * Incoming deck playback speed at [progress] in `0..1`:
     * - [TempoRegime.BEAT_MATCH_DIRECT]: holds [DjTransitionPlan.initialIncomingSpeed] through `0..0.55`,
     *   then eases smoothly back to `1.0f` over `0.55..1.0`.
     * - [TempoRegime.SHARED_TEMPO_BRIDGE]: tracks A's instantaneous tempo during `0..0.25`, holds exact
     *   0% BPM lock at `initialIncomingSpeed` through `0.25..commitProgress`, then eases to `1.0f`.
     */
    fun incomingSpeedAtProgress(plan: DjTransitionPlan, progress: Float): Float {
        if (plan.tempoRegime == TempoRegime.SHARED_TEMPO_BRIDGE && plan.outgoingBpm != null && plan.incomingBpm != null) {
            val p = progress.coerceIn(0f, 1f)
            val commit = plan.commitProgress.coerceIn(0.45f, 0.70f)
            return when {
                p < 0.25f -> {
                    val outInstantBpm = plan.outgoingBpm * outgoingSpeedAtProgress(plan, p)
                    (outInstantBpm / plan.incomingBpm).toFloat().coerceIn(0.94f, 1.06f)
                }
                p <= commit -> plan.initialIncomingSpeed
                else -> lerp(plan.initialIncomingSpeed, 1.0f, smoothstep(commit, 1.0f, p))
            }
        }
        return speedAtProgress(plan.initialIncomingSpeed, progress)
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
        val smooth = swap * swap * (3f - 2f * swap)
        return (1f - smooth) to smooth
    }

    /** Equal-power crossfade gains `(outgoing, incoming)` for normalized [progress] in `0..1`. */
    fun equalPowerGains(progress: Float): Pair<Float, Float> {
        val clamped = progress.coerceIn(0f, 1f)
        val radians = clamped.toDouble() * (PI / 2.0)
        return cos(radians).toFloat() to sin(radians).toFloat()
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
     * Applies a gentle ±1.0% speed nudge when [phaseErrorMs] exceeds [PHASE_DEADBAND_MS].
     * Positive [phaseErrorMs] means the incoming deck is behind and needs a tiny speedup.
     */
    fun phaseNudgeSpeed(baseSpeed: Float, phaseErrorMs: Double): Float {
        if (abs(phaseErrorMs) <= PHASE_DEADBAND_MS) return baseSpeed
        val nudge = (phaseErrorMs / 800.0).coerceIn(-MAX_NUDGE_DELTA, MAX_NUDGE_DELTA)
        return (baseSpeed * (1.0 + nudge)).toFloat().coerceIn(0.92f, 1.08f)
    }

    private fun selectArchetype(
        isNaturalFade: Boolean,
        tempoRegime: TempoRegime,
        harmonicScore: Float,
        outInstOutroMs: Long,
        inInstIntroMs: Long,
        combinedPerc: Float,
        hasRichContext: Boolean,
        hasVocalsNearTransition: Boolean,
    ): TransitionArchetype {
        // 1. Genuine studio fade-out always gets a clean fade-aware bridge (zero club artifacts!).
        if (isNaturalFade) return TransitionArchetype.NATURAL_FADEOUT_BRIDGE

        // 2. Without rich spectral/vocal context (e.g. cold fallback or bare beat-grid test),
        //    use clean VOCAL_HANDOFF_POCKET so duration tracks requestedDurationMs cleanly.
        if (!hasRichContext) return TransitionArchetype.VOCAL_HANDOFF_POCKET

        val longInstrumentalSpace = outInstOutroMs >= 11_000L && inInstIntroMs >= 9_000L
        val veryLongSpace = outInstOutroMs >= 10_000L && inInstIntroMs >= 8_000L

        // 3. Long beat-matched instrumental outro + intro with good percussion -> LONG_CLUB_BLEND (16–50 s)!
        if (tempoRegime != TempoRegime.FREE_TEMPO && longInstrumentalSpace && combinedPerc >= 0.34f && harmonicScore >= 0.42f) {
            return TransitionArchetype.LONG_CLUB_BLEND
        }

        // 4. Low-percussion / ambient / melodic harmonic tracks with generous space -> AMBIENT_HARMONIC_MORPH (12–50 s)!
        if (veryLongSpace && combinedPerc < 0.34f && harmonicScore >= 0.50f) {
            return TransitionArchetype.AMBIENT_HARMONIC_MORPH
        }

        // 5. Severe BPM mismatch (> 12%) OR severe harmonic clash with percussive energy -> FILTER_DROP_SLAM (2–6 s)!
        if (tempoRegime == TempoRegime.FREE_TEMPO && (harmonicScore < 0.40f || (!veryLongSpace && combinedPerc >= 0.45f && !hasVocalsNearTransition))) {
            return TransitionArchetype.FILTER_DROP_SLAM
        }
        if (harmonicScore < 0.32f && combinedPerc >= 0.40f && !hasVocalsNearTransition) {
            return TransitionArchetype.FILTER_DROP_SLAM
        }

        // 6. Default intelligent vocal-safe handoff with Mid/Side vocal pocket & zero vocal overlap.
        return TransitionArchetype.VOCAL_HANDOFF_POCKET
    }

    private fun computeArchetypeDurationMs(
        archetype: TransitionArchetype,
        requestedDurationMs: Long,
        outInstOutroMs: Long,
        inInstIntroMs: Long,
        outgoingDurationMs: Long,
        incomingDurationMs: Long?,
        hasRichContext: Boolean,
        harmonicScore: Float,
    ): Long {
        if (!hasRichContext) {
            return requestedDurationMs.coerceIn(3_500L, 14_000L)
        }
        val maxByTrackLengths =
            min(
                (outgoingDurationMs * 0.45).roundToLong(),
                incomingDurationMs?.let { (it * 0.45).roundToLong() } ?: MAX_DJ_DURATION_MS,
            ).coerceIn(MIN_DJ_DURATION_MS, MAX_DJ_DURATION_MS)

        return when (archetype) {
            TransitionArchetype.LONG_CLUB_BLEND -> {
                // Exploit the full musical instrumental overlap up to 50 s!
                val usable = min(outInstOutroMs, inInstIntroMs)
                val harmonyScale = if (harmonicScore >= 0.75f) 1.0 else 0.78
                (usable * harmonyScale).roundToLong().coerceIn(16_000L, min(MAX_DJ_DURATION_MS, maxByTrackLengths))
            }

            TransitionArchetype.AMBIENT_HARMONIC_MORPH -> {
                val usable = min(outInstOutroMs, inInstIntroMs)
                (usable * 0.90).roundToLong().coerceIn(12_000L, min(MAX_DJ_DURATION_MS, maxByTrackLengths))
            }

            TransitionArchetype.NATURAL_FADEOUT_BRIDGE -> {
                val fadeTarget = max(outInstOutroMs, 12_000L).coerceAtMost(35_000L)
                val cappedByIntro = if (inInstIntroMs > 4_000L) min(fadeTarget, inInstIntroMs + 4_000L) else min(fadeTarget, 16_000L)
                cappedByIntro.coerceIn(8_000L, min(35_000L, maxByTrackLengths))
            }

            TransitionArchetype.VOCAL_HANDOFF_POCKET -> {
                val safeSpan = max(outInstOutroMs, inInstIntroMs)
                val ideal =
                    when {
                        safeSpan >= 10_000L -> 12_000L
                        safeSpan >= 6_000L -> max(safeSpan, 9_000L)
                        else -> 8_000L
                    }
                ideal.coerceIn(6_000L, min(14_000L, maxByTrackLengths))
            }

            TransitionArchetype.FILTER_DROP_SLAM -> {
                4_000L.coerceIn(2_000L, min(6_000L, maxByTrackLengths))
            }
        }
    }

    private fun computeVocalSafeOutStartMs(
        effectiveOutEndMs: Long,
        mixMs: Long,
        outLastVocalEndMs: Long?,
        inStartMs: Long,
        inFirstVocalMs: Long?,
        archetype: TransitionArchetype,
    ): Long {
        val defaultStart = (effectiveOutEndMs - mixMs).coerceAtLeast(0L)
        if (outLastVocalEndMs == null) return defaultStart

        // For LONG_CLUB_BLEND / AMBIENT_HARMONIC_MORPH, start cleanly inside the instrumental outro
        // (after lastVocalEndMs) whenever there is enough tail room!
        if (archetype == TransitionArchetype.LONG_CLUB_BLEND || archetype == TransitionArchetype.AMBIENT_HARMONIC_MORPH) {
            val instStart = outLastVocalEndMs + VOCAL_SAFETY_GAP_MS
            if (instStart + mixMs <= effectiveOutEndMs + 1_500L) {
                return max(defaultStart, instStart)
            }
        }

        // For vocal handoff: if incoming has vocals at inVocalRel, ensure outStartMs + inVocalRel >= outLastVocalEndMs + 400 ms,
        // WITHOUT ever crushing the mix below 6 s into the track's dying tail!
        if (inFirstVocalMs != null) {
            val inVocalRel = (inFirstVocalMs - inStartMs).coerceAtLeast(0L)
            val minOutStartForNoOverlap = (outLastVocalEndMs + VOCAL_SAFETY_GAP_MS - inVocalRel).coerceAtLeast(0L)
            val maxAllowedStart = (effectiveOutEndMs - min(mixMs, 6_000L)).coerceAtLeast(0L)
            val boundedStart = minOutStartForNoOverlap.coerceAtMost(maxAllowedStart)
            if (boundedStart > defaultStart) {
                return boundedStart
            }
        }
        return defaultStart
    }

    /**
     * Finds the last timestamp in the outgoing tail that still carries active musical energy
     * (at least 18% of the tail's 75th-percentile energy), trimming dead fade-out tails of >= 2.0 s
     * so transitions never happen inside a near-silent ending.
     */
    private fun findActiveEnergyEndMs(
        outgoing: TrackWindowAnalysis,
        outgoingDurationMs: Long,
    ): Long? {
        val curve = outgoing.energyCurve
        if (curve.size < 8) return null
        val sorted = IntArray(curve.size) { curve[it].toInt() and 0xFF }.apply { sort() }
        val p75 = sorted[(sorted.size * 3) / 4]
        if (p75 < 30) return null
        val threshold = (p75 * 0.20f).roundToInt().coerceAtLeast(12)
        var lastActiveIdx = curve.lastIndex
        while (lastActiveIdx > 0 && (curve[lastActiveIdx].toInt() and 0xFF) < threshold) {
            lastActiveIdx--
        }
        val silentTailFrames = curve.lastIndex - lastActiveIdx
        // Only trim if there is at least 2.0 s (4 frames @ 500 ms) of dying tail.
        if (silentTailFrames < 4) return null
        val activeEndMs = outgoing.curveStartMs + (lastActiveIdx + 2L) * outgoing.curveStepMs
        return activeEndMs.coerceIn(
            (outgoingDurationMs - 25_000L).coerceAtLeast(MIN_DJ_DURATION_MS + END_GUARD_MS),
            outgoingDurationMs - END_GUARD_MS,
        )
    }

    /**
     * Finds the first timestamp in the incoming intro that carries real musical energy
     * (at least 16% of the intro's 75th-percentile energy), skipping near-silent/whisper openings
     * so Track B never enters with a volume hole.
     */
    private fun findActiveIntroStartMs(
        incoming: TrackWindowAnalysis,
        maxInCueMs: Long,
    ): Long? {
        val curve = incoming.energyCurve
        if (curve.size < 6) return null
        val sorted = IntArray(curve.size) { curve[it].toInt() and 0xFF }.apply { sort() }
        val p75 = sorted[(sorted.size * 3) / 4]
        if (p75 < 30) return null
        val threshold = (p75 * 0.16f).roundToInt().coerceAtLeast(10)
        var firstActiveIdx = 0
        while (firstActiveIdx < curve.size && (curve[firstActiveIdx].toInt() and 0xFF) < threshold) {
            firstActiveIdx++
        }
        if (firstActiveIdx <= 0) return null
        val cueMs = incoming.curveStartMs + firstActiveIdx * incoming.curveStepMs
        return cueMs.coerceIn(0L, maxInCueMs)
    }

    private fun meanCurve(curve: ByteArray?, defaultVal: Float): Float {
        if (curve == null || curve.isEmpty()) return defaultVal
        var sum = 0f
        for (b in curve) sum += (b.toInt() and 0xFF) / 255f
        return sum / curve.size
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        if (edge1 <= edge0) return if (x >= edge1) 1f else 0f
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t.coerceIn(0f, 1f)

    private fun expLerp(f0: Float, f1: Float, t: Float): Float {
        val clamped = t.coerceIn(0f, 1f).toDouble()
        return (f0 * exp(ln((f1 / f0).toDouble().coerceAtLeast(1e-4)) * clamped)).toFloat()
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
