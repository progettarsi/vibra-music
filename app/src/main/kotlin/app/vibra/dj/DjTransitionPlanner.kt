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
 * percussive/harmonic balance, natural fade-out slope, tempo distance, Camelot key harmony,
 * and the user's [AutoDjStyle].
 */
enum class TransitionArchetype {
    /** 14–50 s phrase-aligned 4-stage club blend exploiting instrumental outros & intros. */
    LONG_CLUB_BLEND,

    /** 6–20 s high-impact phrase-locked build, resonant HPF + echo freeze into Beat 1 drop cut. */
    PHRASE_DROP_SWAP,

    /** 12–50 s smooth harmonic & pad morph for ambient, chill, melodic, or low-percussion tracks. */
    AMBIENT_HARMONIC_MORPH,

    /** 6–16 s vocal-safe handoff guaranteeing 0 ms vocal overlap and 0 dB lead vocal clarity. */
    VOCAL_HANDOFF_POCKET,

    /** 8–35 s fade-aware bridge for genuine studio fade-out endings — zero club artifacts. */
    NATURAL_FADEOUT_BRIDGE,

    /** 2–7 s resonant LPF + Beat-Synced Echo-Out (and optional Vinyl Brake) into clean Beat 1 drop. */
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
    /** Normalized transition progress (`0..1`) at which atomic A/B role swap / Beat 1 drop occurs. */
    val commitProgress: Float = 0.58f,
    /** Normalized progress (`0..1`) where lead vocal authority switches from A to B. */
    val vocalSwapProgress: Float = 0.50f,
    /** Estimated vocal overlap in milliseconds (`0L` whenever vocal separation is feasible). */
    val vocalOverlapMs: Long = 0L,
    /** Harmonic compatibility score in `[0f, 1f]` (Camelot Wheel + 12-bin Chroma). */
    val harmonicScore: Float = 0.65f,
    /** Beat-synced echo-out delay in ms (1/2, 3/4 dotted, or 1 beat, clamped to 180..650 ms). */
    val echoDelayMs: Float = 375f,
    /** Whether outgoing deck uses beat-synced dub echo-out tail. */
    val useEchoOut: Boolean = false,
    /** True when outgoing track has a genuine studio fade-out. */
    val isFadeAware: Boolean = false,
    /** Whether outgoing has active vocals in the first portion of the mix (activates B Mid pocket). */
    val outgoingHasEarlyVocals: Boolean = false,
    /** Whether incoming has vocals during the later portion of the mix (activates A Mid pocket). */
    val incomingHasLateVocals: Boolean = false,
    /** Measured integrated LUFS of the analyzed outgoing tail window, if available. */
    val outgoingLufs: Float? = null,
    /** Measured integrated LUFS of the analyzed incoming head window, if available. */
    val incomingLufs: Float? = null,
    /** User mixing personality used to plan and render this transition. */
    val style: AutoDjStyle = AutoDjStyle.DEFAULT,
    /** True when automatic beat-synced outro looping extends a short instrumental tail on A. */
    val useOutroLoop: Boolean = false,
    /** Normalized progress (`0..1`) where outro looping locks onto the last clean bar (`1f` = off). */
    val outroLoopStartProgress: Float = 1.0f,
    /** Captured outro loop length in milliseconds (typically 4 beats or 2 beats). */
    val outroLoopLengthMs: Float = 0f,
    /** True when a turntable/tape-stop brake fires right before the drop slam on large BPM/key jumps. */
    val useVinylBrake: Boolean = false,
    /** Normalized progress (`0..1`) where vinyl brake starts decelerating (`1f` = off). */
    val vinylBrakeStartProgress: Float = 1.0f,
    /** Normalized progress (`0..1`) where vinyl brake reaches full stop (`1f` = off). */
    val vinylBrakeEndProgress: Float = 1.0f,
    /** Telemetry: true when incoming cue was aligned against `inFullDropMs`. */
    val dropAlignedCue: Boolean = false,
    /** Telemetry: true when outgoing exit jumped early to a structural post-chorus/outro boundary. */
    val structuralExitUsed: Boolean = false,
    /** Overall transition reliability score in `[0f, 1f]` combining analysis, rhythm, harmony & structure. */
    val confidenceScore: Float = 1.0f,
    /** Reliability tier governing allowed archetypes, duration cap, and fallback behavior. */
    val reliabilityTier: ReliabilityTier = ReliabilityTier.HIGH_SYNC,
    /** Virtual simulation composite score in `[0f, 1f]` of the winning transition candidate. */
    val simulationScore: Float = 0f,
    /** Number of distinct candidate transitions virtually simulated before selecting this plan. */
    val candidatesEvaluated: Int = 1,
    /** True when the winning plan leverages a vocal-curve instrumental pocket or call-and-response gap. */
    val vocalPocketUsed: Boolean = false,
    /** Adaptive low-frequency bass swap profile selected for this transition (`null` = archetype default). */
    val bassSwapProfile: BassSwapProfile? = null,
    /** Detected outgoing musical section at the commit point, if available. */
    val outgoingSection: MusicalSectionType? = null,
    /** Detected incoming musical section at the commit point, if available. */
    val incomingSection: MusicalSectionType? = null,
    /** Detected structural phrase length in bars (4, 8, 16, or 32). */
    val phraseLengthBars: Int = 4,
    /** Coarse acoustic context bucket used for local listening-preference adaptation (P3). */
    val acousticBucket: DjAcousticBucket = DjAcousticBucket.POP_URBAN,
    /** Audible incoming intro skipped beyond `safeInCueMs` (0 when full intro is preserved). */
    val introSkippedMs: Long = 0L,
)

/**
 * Context-aware Auto DJ v3 Transition Planner & Continuous DSP Choreography Evaluator.
 *
 * Dynamically spans **2 s to 50 s** based on actual musical structure (phrase grids, post-chorus
 * structural exits, incoming drop alignment via `inFullDropMs`, vocal maps, harmonic compatibility,
 * natural studio fade-outs, percussive energy, and [AutoDjStyle]), guaranteeing:
 * - **Zero vocal clash** (`vocalOverlapMs == 0` whenever instrumental margin exists).
 * - **Lead vocal clarity** (active vocal stays at `0 dB`, never ducked; backing track gets a
 *   subtle Mid-only pocket).
 * - **Constant perceived volume** (complementary band energy + fade-aware fader + bus loudness comp).
 * - **Real DJ impact** across 6 archetypes, 3 styles, beat-synced outro looping, and vinyl brake.
 */
object DjTransitionPlanner {
    const val DEFAULT_DJ_DURATION_MS = 8_000L
    const val MIN_DJ_DURATION_MS = 2_000L
    const val MAX_DJ_DURATION_MS = 50_000L
    const val END_GUARD_MS = 350L
    /** Maximum extra tail time an active outro loop may extend past natural track EOF. */
    const val MAX_OUTRO_LOOP_EXTEND_MS = 4_500L

    const val MAX_DIRECT_TEMPO_DELTA = 0.06
    const val MAX_SHARED_BRIDGE_TEMPO_DELTA = 0.12
    const val MAX_NUDGE_DELTA = 0.010
    const val PHASE_DEADBAND_MS = 8.0

    private const val STUDIO_FADE_STRONG_SLOPE_DB = -0.75f // dB/s: unmistakable linear studio fade
    private const val STUDIO_FADE_SOFT_SLOPE_DB = -0.45f // dB/s: studio fade when low percussion (ballad/acoustic)
    private const val VOCAL_SAFETY_GAP_MS = 400L
    private const val MAX_SIMULATION_CANDIDATES = 40

    private data class CandidatePlanResult(
        val plan: DjTransitionPlan,
        val vocalReport: VocalOverlapReport,
    )

    fun plan(
        outgoingDurationMs: Long,
        incomingDurationMs: Long?,
        requestedDurationMs: Long,
        outgoing: TrackWindowAnalysis?,
        incoming: TrackWindowAnalysis?,
        style: AutoDjStyle = AutoDjStyle.DEFAULT,
        preferences: DjPreferenceBias = DjPreferenceBias.NEUTRAL,
        preferenceLookup: ((DjAcousticBucket) -> DjPreferenceBias)? = null,
    ): DjTransitionPlan? {
        if (outgoingDurationMs <= MIN_DJ_DURATION_MS + END_GUARD_MS * 2) return null

        val outGrid = outgoing?.beatGrid?.takeIf { it.bpm.isFinite() && it.bpm in 40.0..240.0 }
        val inGrid = incoming?.beatGrid?.takeIf { it.bpm.isFinite() && it.bpm in 40.0..240.0 }

        // Effective audible end of outgoing track: avoid mixing over dead silence or dying fade-out tail.
        val activeEnergyEndMs = outgoing?.let { findActiveEnergyEndMs(it, outgoingDurationMs) }
        val quietEndMs =
            outgoing?.tailQuietStartMs
                ?.takeIf { it in (outgoingDurationMs - 30_000L).coerceAtLeast(MIN_DJ_DURATION_MS)..(outgoingDurationMs - END_GUARD_MS) }
        val naturalOutEndMs =
            minOf(
                activeEnergyEndMs ?: (outgoingDurationMs - END_GUARD_MS),
                quietEndMs ?: (outgoingDurationMs - END_GUARD_MS),
            ).coerceIn(MIN_DJ_DURATION_MS + END_GUARD_MS, outgoingDurationMs - END_GUARD_MS)

        val outMeanPerc = meanCurve(outgoing?.percCurve, defaultVal = 0.5f)
        val inMeanPerc = meanCurve(incoming?.percCurve, defaultVal = 0.5f)
        val combinedPerc = 0.5f * (outMeanPerc + inMeanPerc)
        val outMeanBass =
            if (outgoing != null && (outgoing.bassCurve.isNotEmpty() || outgoing.energyCurve.isNotEmpty())) {
                outgoing.meanBassEnergy(outgoing.curveStartMs, naturalOutEndMs)
            } else {
                0.5f
            }
        val inMeanBass =
            if (incoming != null && (incoming.bassCurve.isNotEmpty() || incoming.energyCurve.isNotEmpty())) {
                val inEnd = incoming.curveStartMs + max(incoming.bassCurve.size, incoming.energyCurve.size) * incoming.curveStepMs
                incoming.meanBassEnergy(incoming.curveStartMs, max(incoming.curveStartMs + 500L, inEnd))
            } else {
                0.5f
            }
        val combinedBass = 0.5f * (outMeanBass + inMeanBass)
        val hasRichContext =
            (outgoing != null && outgoing.energyCurve.isNotEmpty()) ||
                (incoming != null && incoming.energyCurve.isNotEmpty())

        // Structural exit point on A (DYNAMIC / IMPACT): exit on post-chorus energy drop or long repetitive outro
        // instead of dragging A all the way to its final 5-10 seconds.
        val structuralEndMs =
            if (hasRichContext && outgoing != null && style != AutoDjStyle.SMOOTH) {
                findStructuralExitEndMs(outgoing, outgoingDurationMs, naturalOutEndMs, style)
            } else {
                null
            }
        val effectiveOutEndMs = (structuralEndMs ?: naturalOutEndMs)
            .coerceIn(MIN_DJ_DURATION_MS + END_GUARD_MS, naturalOutEndMs)
        val structuralExitUsed = structuralEndMs != null && structuralEndMs < naturalOutEndMs - 2_000L

        // Effective audible start of incoming track: skip dead silence AND near-silent whisper intros.
        val baseMaxInCueMs =
            when (style) {
                AutoDjStyle.SMOOTH -> 15_000L
                AutoDjStyle.DYNAMIC -> 26_000L
                AutoDjStyle.IMPACT -> 34_000L
            }
        val maxInCueMs =
            incomingDurationMs?.let { (it / 3L).coerceAtMost(baseMaxInCueMs) } ?: baseMaxInCueMs
        val silentSkipCapMs = incomingDurationMs?.let { (it / 4L).coerceAtMost(15_000L) } ?: 15_000L
        val activeIntroCueMs = incoming?.let { findActiveIntroStartMs(it, silentSkipCapMs) }
        val safeInCueMs =
            max(incoming?.firstAudibleMs ?: 0L, activeIntroCueMs ?: 0L)
                .coerceIn(0L, silentSkipCapMs)

        // Full vocal-curve profiles for both tracks (segments, ad-libs, instrumental pockets).
        val outVocalWindowStartMs = outgoing?.curveStartMs ?: (outgoingDurationMs - 60_000L).coerceAtLeast(0L)
        val outVocalProfile = VocalCurveAnalyzer.analyze(outgoing, outVocalWindowStartMs, naturalOutEndMs)
        val inVocalWindowEndMs =
            incoming?.let {
                if (it.vocalCurve.isNotEmpty()) {
                    it.curveStartMs + it.vocalCurve.size * it.curveStepMs
                } else {
                    incomingDurationMs ?: 45_000L
                }
            } ?: (incomingDurationMs ?: 45_000L)
        val inVocalProfile = VocalCurveAnalyzer.analyze(incoming, safeInCueMs, max(safeInCueMs + 1_000L, inVocalWindowEndMs))

        // P1-1: Multi-bar phrase (8/16/32 bars) and musical section recognition for both tracks.
        val outStructure = MusicalStructureAnalyzer.analyze(outgoing, outVocalWindowStartMs, naturalOutEndMs, isTail = true)
        val inStructure = MusicalStructureAnalyzer.analyze(incoming, safeInCueMs, max(safeInCueMs + 1_000L, inVocalWindowEndMs), isTail = false)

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

        // Recalibrated natural fade-out detection: distinguish true studio master fade-outs from
        // percussive club outros that drop instrumental layers step by step.
        val fadeSlope = outgoing?.naturalFadeSlopeDb ?: 0f
        val rawStudioFade =
            fadeSlope <= STUDIO_FADE_STRONG_SLOPE_DB ||
                (fadeSlope <= STUDIO_FADE_SOFT_SLOPE_DB && outMeanPerc < 0.36f)
        val isNaturalFade =
            if (style == AutoDjStyle.IMPACT && fadeSlope > -1.0f && outMeanPerc >= 0.32f && structuralExitUsed) {
                false
            } else {
                rawStudioFade
            }

        // Compute instrumental outro length of A and instrumental intro length of B.
        val outLastVocalEndMs = outgoing?.lastVocalEndMs
        val outInstOutroMs =
            when {
                outLastVocalEndMs != null -> (effectiveOutEndMs - outLastVocalEndMs).coerceAtLeast(0L)
                outgoing != null && outgoing.vocalCurve.isNotEmpty() -> {
                    val windowLen = outgoing.vocalCurve.size * outgoing.curveStepMs
                    min(effectiveOutEndMs - outgoing.curveStartMs, windowLen).coerceAtLeast(0L)
                }
                else -> 0L
            }
        // Raw outro space to the natural track end (used when deciding if a club blend can ride the full outro).
        val naturalOutInstOutroMs =
            when {
                outLastVocalEndMs != null -> (naturalOutEndMs - outLastVocalEndMs).coerceAtLeast(0L)
                outgoing != null && outgoing.vocalCurve.isNotEmpty() -> {
                    val windowLen = outgoing.vocalCurve.size * outgoing.curveStepMs
                    min(naturalOutEndMs - outgoing.curveStartMs, windowLen).coerceAtLeast(0L)
                }
                else -> 0L
            }

        val inFirstVocalMs = incoming?.inVocalEntryMs
        val inFullDropMs = incoming?.inFullDropMs
        val inInstIntroMs =
            when {
                inFirstVocalMs != null -> (inFirstVocalMs - safeInCueMs).coerceAtLeast(0L)
                incoming != null && incoming.vocalCurve.isNotEmpty() -> {
                    val windowLen = incoming.vocalCurve.size * incoming.curveStepMs
                    (windowLen - (safeInCueMs - incoming.curveStartMs).coerceAtLeast(0L)).coerceAtLeast(0L)
                }
                else -> 0L
            }

        // Evaluate Tempo Regime (after 0.5x / 2x octave fold).
        var tempoRegime = TempoRegime.FREE_TEMPO
        var matchedIncomingBpm: Double? = inGrid?.bpm
        var tempoDelta = 1.0
        var initialIncomingSpeed = 1.0f
        var outgoingTargetSpeed = 1.0f
        var beatPeriodMs: Double? = outGrid?.let { 60_000.0 / it.bpm }

        if (outGrid != null && inGrid != null && outGrid.isBeatMatchable && inGrid.isBeatMatchable) {
            val foldedIn = foldTempoToNearestOctave(inGrid.bpm, outGrid.bpm)
            matchedIncomingBpm = foldedIn
            val ratio = outGrid.bpm / foldedIn
            tempoDelta = abs(ratio - 1.0)
            beatPeriodMs = 60_000.0 / outGrid.bpm
            val minBridgeOutroMs = if (style == AutoDjStyle.IMPACT) 7_000L else 10_000L
            when {
                tempoDelta <= MAX_DIRECT_TEMPO_DELTA -> {
                    tempoRegime = TempoRegime.BEAT_MATCH_DIRECT
                    initialIncomingSpeed = ratio.toFloat().coerceIn(0.94f, 1.06f)
                    outgoingTargetSpeed = 1.0f
                }

                tempoDelta <= MAX_SHARED_BRIDGE_TEMPO_DELTA && naturalOutInstOutroMs >= minBridgeOutroMs -> {
                    // SHARED_TEMPO_BRIDGE: ONLY allowed when outgoing track is in an instrumental outro!
                    val bridgeStart = (naturalOutEndMs - min(naturalOutInstOutroMs, 24_000L)).coerceAtLeast(0L)
                    val outVocalInBridge = outgoing.meanVocalProb(bridgeStart, naturalOutEndMs)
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

        // Evaluate overall transition reliability & intelligent fallback tier (P0-3).
        val confidence =
            TransitionConfidenceEvaluator.evaluate(
                outgoing = outgoing,
                incoming = incoming,
                tempoRegime = tempoRegime,
                tempoDelta = tempoDelta,
                harmonicScore = harmonicScore,
                outMeanPerc = outMeanPerc,
                inMeanPerc = inMeanPerc,
                isNaturalFade = isNaturalFade,
                hasRichContext = hasRichContext,
                outInstOutroMs = naturalOutInstOutroMs,
                inInstIntroMs = inInstIntroMs,
                outMeanBass = outMeanBass,
                inMeanBass = inMeanBass,
            )

        if (!confidence.allowBeatMatch) {
            tempoRegime = TempoRegime.FREE_TEMPO
            initialIncomingSpeed = 1.0f
            outgoingTargetSpeed = 1.0f
        }

        val hasVocalsNearTransition =
            (outLastVocalEndMs != null && outInstOutroMs < 16_000L) ||
                (inFirstVocalMs != null && inInstIntroMs < 14_000L)

        // Select the primary context-aware archetype, gated by reliability tier.
        val rawPrimaryArchetype =
            selectArchetype(
                style = style,
                isNaturalFade = isNaturalFade,
                tempoRegime = tempoRegime,
                tempoDelta = tempoDelta,
                harmonicScore = harmonicScore,
                outInstOutroMs = naturalOutInstOutroMs,
                inInstIntroMs = inInstIntroMs,
                inFullDropMs = inFullDropMs,
                combinedPerc = combinedPerc,
                combinedBass = combinedBass,
                hasRichContext = hasRichContext,
                hasVocalsNearTransition = hasVocalsNearTransition,
            )
        val primaryArchetype =
            constrainArchetypeByConfidence(
                archetype = rawPrimaryArchetype,
                confidence = confidence,
                isNaturalFade = isNaturalFade,
                combinedPerc = combinedPerc,
                combinedBass = combinedBass,
                style = style,
                hasRichContext = hasRichContext,
            )

        val acousticBucket = DjAcousticBucket.classify(outGrid?.bpm ?: inGrid?.bpm, combinedPerc, combinedBass)
        val resolvedPreferences = preferenceLookup?.invoke(acousticBucket) ?: preferences
        val prefDurationScale =
            if (resolvedPreferences.isNeutral) {
                1.0
            } else {
                (1.0 + resolvedPreferences.durationBias * resolvedPreferences.maturity * 0.15).coerceIn(0.85, 1.15)
            }
        val baseTargetMs =
            (requestedDurationMs * prefDurationScale).roundToLong().coerceIn(MIN_DJ_DURATION_MS, MAX_DJ_DURATION_MS)
        val lockEarlyFadeBypass = rawStudioFade && !isNaturalFade && structuralExitUsed

        fun buildCandidate(
            archetype: TransitionArchetype,
            targetOutEndMs: Long,
            targetDurationMs: Long,
            customInCueMs: Long?,
            customDropAligned: Boolean?,
            targetVocalEndMs: Long?,
        ): CandidatePlanResult? =
            buildCandidatePlan(
                archetype = archetype,
                style = style,
                outgoingDurationMs = outgoingDurationMs,
                incomingDurationMs = incomingDurationMs,
                outgoing = outgoing,
                incoming = incoming,
                outGrid = outGrid,
                inGrid = inGrid,
                outVocalProfile = outVocalProfile,
                inVocalProfile = inVocalProfile,
                outStructure = outStructure,
                inStructure = inStructure,
                confidence = confidence,
                plannedOutEndMs = targetOutEndMs,
                naturalOutEndMs = naturalOutEndMs,
                safeInCueMs = safeInCueMs,
                maxInCueMs = maxInCueMs,
                rawMixMs = targetDurationMs.coerceAtMost(confidence.maxRecommendedDurationMs),
                baseTempoRegime = tempoRegime,
                baseIncomingSpeed = initialIncomingSpeed,
                baseOutgoingTargetSpeed = outgoingTargetSpeed,
                matchedIncomingBpm = matchedIncomingBpm,
                tempoDelta = tempoDelta,
                beatPeriodMs = beatPeriodMs,
                harmonicScore = harmonicScore,
                outMeanPerc = outMeanPerc,
                combinedPerc = combinedPerc,
                isNaturalFade = isNaturalFade,
                hasRichContext = hasRichContext,
                naturalOutInstOutroMs = naturalOutInstOutroMs,
                outLastVocalEndMs = targetVocalEndMs,
                inFirstVocalMs = inFirstVocalMs,
                inFullDropMs = inFullDropMs,
                customInCueMs = customInCueMs,
                customDropAligned = customDropAligned,
            )

        val primaryOutEndMs =
            if (!rawStudioFade &&
                (primaryArchetype == TransitionArchetype.LONG_CLUB_BLEND ||
                    primaryArchetype == TransitionArchetype.AMBIENT_HARMONIC_MORPH)
            ) {
                naturalOutEndMs
            } else {
                effectiveOutEndMs
            }
        val primaryDurationMs =
            computeArchetypeDurationMs(
                archetype = primaryArchetype,
                style = style,
                requestedDurationMs = baseTargetMs,
                outInstOutroMs = if (primaryOutEndMs == naturalOutEndMs) naturalOutInstOutroMs else outInstOutroMs,
                inInstIntroMs = inInstIntroMs,
                outgoingDurationMs = outgoingDurationMs,
                incomingDurationMs = incomingDurationMs,
                hasRichContext = hasRichContext,
                harmonicScore = harmonicScore,
            ).coerceAtMost(confidence.maxRecommendedDurationMs)

        val primaryCandidate =
            buildCandidate(
                archetype = primaryArchetype,
                targetOutEndMs = primaryOutEndMs,
                targetDurationMs = primaryDurationMs,
                customInCueMs = null,
                customDropAligned = null,
                targetVocalEndMs = outLastVocalEndMs,
            ) ?: return null

        // When no rich spectral/vocal curves exist (cold fallback or bare beat-grid), return the
        // confidence-gated primary candidate directly.
        if (!hasRichContext) {
            val primaryBreakdown =
                TransitionCandidateSimulator.scoreCandidate(
                    plan = primaryCandidate.plan,
                    vocalReport = primaryCandidate.vocalReport,
                    outgoing = outgoing,
                    incoming = incoming,
                    outProfile = outVocalProfile,
                    inProfile = inVocalProfile,
                    confidence = confidence,
                    safeInCueMs = safeInCueMs,
                    naturalOutEndMs = naturalOutEndMs,
                    outMeanPerc = outMeanPerc,
                    inMeanPerc = inMeanPerc,
                    tempoDelta = tempoDelta,
                    isNaturalFade = isNaturalFade,
                    preferredArchetype = primaryArchetype,
                    outStructure = outStructure,
                    inStructure = inStructure,
                )
            return primaryCandidate.plan.copy(
                confidenceScore = confidence.overallScore,
                reliabilityTier = confidence.tier,
                simulationScore = primaryBreakdown.totalScore,
                candidatesEvaluated = 1,
                vocalPocketUsed = primaryCandidate.vocalReport.usesVocalPocket,
            )
        }

        // P0-1: Generate 20–40 musically grounded transition candidates spanning eligible archetypes,
        // phrase/structural/vocal-pocket exits, intro/drop cues, and quantized durations, then simulate
        // and pick the highest-scoring transition.
        val candidates = ArrayList<CandidatePlanResult>(MAX_SIMULATION_CANDIDATES)
        val seenKeys = HashSet<Long>(MAX_SIMULATION_CANDIDATES * 2)

        fun addCandidate(result: CandidatePlanResult?) {
            if (result == null || candidates.size >= MAX_SIMULATION_CANDIDATES) return
            val p = result.plan
            val key =
                (p.archetype.ordinal.toLong() shl 48) xor
                    (((p.outStartMs / 250L) and 0xFFFFL) shl 32) xor
                    (((p.inStartMs / 250L) and 0xFFFFL) shl 16) xor
                    ((p.mixDurationMs / 250L) and 0xFFFFL)
            if (seenKeys.add(key)) {
                candidates.add(result)
            }
        }

        addCandidate(primaryCandidate)

        val eligibleArchetypes =
            selectEligibleArchetypes(
                primaryArchetype = primaryArchetype,
                style = style,
                confidence = confidence,
                isNaturalFade = isNaturalFade,
                tempoRegime = tempoRegime,
                tempoDelta = tempoDelta,
                harmonicScore = harmonicScore,
                outInstOutroMs = naturalOutInstOutroMs,
                inInstIntroMs = inInstIntroMs,
                inFullDropMs = inFullDropMs,
                combinedPerc = combinedPerc,
                combinedBass = combinedBass,
                hasVocalsNearTransition = hasVocalsNearTransition,
            )

        // Exit endpoint anchors: natural end, structural post-chorus exit, vocal-curve pockets, phrase shift.
        val exitAnchors = LinkedHashSet<Pair<Long, Long?>>()
        if (!lockEarlyFadeBypass) {
            exitAnchors.add(naturalOutEndMs to outLastVocalEndMs)
        }
        exitAnchors.add(effectiveOutEndMs to outLastVocalEndMs)
        if (structuralEndMs != null && style != AutoDjStyle.SMOOTH) {
            exitAnchors.add(structuralEndMs to outLastVocalEndMs)
        }

        // Vocal-curve pocket exit anchors (DYNAMIC / IMPACT only: SMOOTH always preserves full natural outro).
        val minPocketExitMs = (outgoingDurationMs * 0.62).roundToLong()
        val maxPocketExitMs = if (lockEarlyFadeBypass) effectiveOutEndMs else naturalOutEndMs
        if (style != AutoDjStyle.SMOOTH) {
            for (pocket in outVocalProfile.pockets) {
                if (pocket.durationMs < 2_500L) continue
                val candidateEnd = pocket.endMs.coerceAtMost(maxPocketExitMs)
                if (candidateEnd < minPocketExitMs || candidateEnd < MIN_DJ_DURATION_MS + END_GUARD_MS) continue
                val prevVocalEnd = outVocalProfile.segments.lastOrNull { it.endMs <= pocket.startMs + 250L }?.endMs
                exitAnchors.add(candidateEnd to prevVocalEnd)
                if (exitAnchors.size >= 5) break
            }
        }

        // Phrase-shifted exit anchor for long outros when style permits.
        if (!lockEarlyFadeBypass && style != AutoDjStyle.SMOOTH && naturalOutInstOutroMs >= 12_000L) {
            val shiftMs = beatPeriodMs?.let { (it * 8.0).roundToLong() } ?: 4_000L
            val shiftedEnd = (naturalOutEndMs - shiftMs).coerceAtLeast(minPocketExitMs)
            if (shiftedEnd >= (outLastVocalEndMs ?: 0L) + 4_000L && shiftedEnd < naturalOutEndMs - 1_500L) {
                exitAnchors.add(shiftedEnd to outLastVocalEndMs)
            }
        }

        // P1-1: Structural section exit anchors (e.g. aligning A's BUILD_UP culmination into B's DROP,
        // or exiting cleanly at the end of a post-chorus BREAKDOWN/OUTRO phrase boundary).
        if (style != AutoDjStyle.SMOOTH && outStructure.hasStructure) {
            val outBuildUp = outStructure.lastOf(MusicalSectionType.BUILD_UP)
            val inHasDrop = inFullDropMs != null || inStructure.firstOf(MusicalSectionType.DROP) != null
            if (outBuildUp != null && inHasDrop && outBuildUp.endMs in minPocketExitMs..maxPocketExitMs) {
                // Allow a short post-commit tail after the build-up climax so B's drop lands on commitProgress.
                val targetEnd = (outBuildUp.endMs + 4_500L).coerceAtMost(maxPocketExitMs)
                if (targetEnd >= (outLastVocalEndMs ?: 0L) + 1_500L) {
                    exitAnchors.add(targetEnd to outLastVocalEndMs)
                }
            }
        }

        // Incoming cue anchors: safe start, drop-aligned cue, vocal-pocket / ad-lib-skip cue, bar-shifted cue.
        val inCueAnchors = ArrayList<Pair<Long?, Boolean?>>()
        inCueAnchors.add(null to null) // Default archetype-driven cue (may drop-align automatically)
        inCueAnchors.add(safeInCueMs to false) // Explicit full-intro preservation candidate

        if (style != AutoDjStyle.SMOOTH) {
            // P1-1: Cue right at the start of an incoming BUILD_UP that culminates into a DROP.
            val inBuildUp = inStructure.firstOf(MusicalSectionType.BUILD_UP)
            val inLeadVocalStart = inVocalProfile.leadVocalStartMs ?: inFirstVocalMs
            if (inBuildUp != null &&
                inBuildUp.startMs in (safeInCueMs + 1_500L)..maxInCueMs &&
                (style == AutoDjStyle.IMPACT || inLeadVocalStart == null || inBuildUp.startMs <= inLeadVocalStart - 500L)
            ) {
                inCueAnchors.add(inBuildUp.startMs to false)
            }
            // If B starts with a short vocal ad-lib followed by an instrumental pocket, test cueing
            // right into the clean pocket (respecting DYNAMIC lead-vocal protection).
            val firstSeg = inVocalProfile.segments.firstOrNull()
            if (firstSeg != null && firstSeg.isAdLib) {
                val pocketAfterAdLib = inVocalProfile.pockets.firstOrNull { it.startMs >= firstSeg.endMs - 250L && it.durationMs >= 2_500L }
                val leadStart = inVocalProfile.leadVocalStartMs
                if (pocketAfterAdLib != null &&
                    pocketAfterAdLib.startMs <= maxInCueMs &&
                    (style == AutoDjStyle.IMPACT || leadStart == null || pocketAfterAdLib.startMs <= leadStart - 500L)
                ) {
                    inCueAnchors.add(pocketAfterAdLib.startMs to false)
                }
            }
            // Bar/phrase-shifted intro cue when incoming has generous instrumental intro.
            val barShiftMs = beatPeriodMs?.let { (it * 16.0).roundToLong() } ?: 6_000L
            val shiftedIn = safeInCueMs + barShiftMs
            val inLimit =
                if (inFirstVocalMs != null && style == AutoDjStyle.DYNAMIC) {
                    min(maxInCueMs, (inFirstVocalMs - 1_500L).coerceAtLeast(safeInCueMs))
                } else {
                    maxInCueMs
                }
            if (inInstIntroMs >= barShiftMs + 4_000L && shiftedIn <= inLimit) {
                inCueAnchors.add(shiftedIn to false)
            }
        }

        val durationMultipliers = floatArrayOf(1.00f, 0.78f, 1.22f)

        outer@ for (arch in eligibleArchetypes) {
            val archOutRoom = if (arch == TransitionArchetype.LONG_CLUB_BLEND || arch == TransitionArchetype.AMBIENT_HARMONIC_MORPH) {
                naturalOutInstOutroMs
            } else {
                outInstOutroMs
            }
            val nomDur =
                computeArchetypeDurationMs(
                    archetype = arch,
                    style = style,
                    requestedDurationMs = baseTargetMs,
                    outInstOutroMs = archOutRoom,
                    inInstIntroMs = inInstIntroMs,
                    outgoingDurationMs = outgoingDurationMs,
                    incomingDurationMs = incomingDurationMs,
                    hasRichContext = hasRichContext,
                    harmonicScore = harmonicScore,
                ).coerceAtMost(confidence.maxRecommendedDurationMs)

            for ((exitMs, exitVocalEnd) in exitAnchors) {
                val boundedExitMs = if (lockEarlyFadeBypass) min(exitMs, effectiveOutEndMs) else exitMs
                for ((cueMs, dropFlag) in inCueAnchors) {
                    for (mult in durationMultipliers) {
                        if (candidates.size >= MAX_SIMULATION_CANDIDATES) break@outer
                        val targetDur =
                            (nomDur * mult).roundToLong()
                                .coerceIn(MIN_DJ_DURATION_MS, min(MAX_DJ_DURATION_MS, confidence.maxRecommendedDurationMs))
                        addCandidate(
                            buildCandidate(
                                archetype = arch,
                                targetOutEndMs = boundedExitMs,
                                targetDurationMs = targetDur,
                                customInCueMs = cueMs,
                                customDropAligned = dropFlag,
                                targetVocalEndMs = exitVocalEnd,
                            ),
                        )
                    }
                }
            }
        }

        // Virtually simulate every candidate and pick the highest-scoring musical transition.
        var bestCandidate = primaryCandidate
        var bestBreakdown =
            TransitionCandidateSimulator.scoreCandidate(
                plan = primaryCandidate.plan,
                vocalReport = primaryCandidate.vocalReport,
                outgoing = outgoing,
                incoming = incoming,
                outProfile = outVocalProfile,
                inProfile = inVocalProfile,
                confidence = confidence,
                safeInCueMs = safeInCueMs,
                naturalOutEndMs = naturalOutEndMs,
                outMeanPerc = outMeanPerc,
                inMeanPerc = inMeanPerc,
                tempoDelta = tempoDelta,
                isNaturalFade = isNaturalFade,
                preferredArchetype = primaryArchetype,
                outStructure = outStructure,
                inStructure = inStructure,
                preferences = resolvedPreferences,
            )

        for (idx in 1 until candidates.size) {
            val cand = candidates[idx]
            val breakdown =
                TransitionCandidateSimulator.scoreCandidate(
                    plan = cand.plan,
                    vocalReport = cand.vocalReport,
                    outgoing = outgoing,
                    incoming = incoming,
                    outProfile = outVocalProfile,
                    inProfile = inVocalProfile,
                    confidence = confidence,
                    safeInCueMs = safeInCueMs,
                    naturalOutEndMs = naturalOutEndMs,
                    outMeanPerc = outMeanPerc,
                    inMeanPerc = inMeanPerc,
                    tempoDelta = tempoDelta,
                    isNaturalFade = isNaturalFade,
                    preferredArchetype = primaryArchetype,
                    outStructure = outStructure,
                    inStructure = inStructure,
                    preferences = resolvedPreferences,
                )
            val better =
                breakdown.totalScore > bestBreakdown.totalScore + 0.002f ||
                    (abs(breakdown.totalScore - bestBreakdown.totalScore) <= 0.002f &&
                        breakdown.vocalScore > bestBreakdown.vocalScore + 0.01f)
            if (better) {
                bestCandidate = cand
                bestBreakdown = breakdown
            }
        }

        return bestCandidate.plan.copy(
            confidenceScore = confidence.overallScore,
            reliabilityTier = confidence.tier,
            simulationScore = bestBreakdown.totalScore,
            candidatesEvaluated = candidates.size,
            vocalPocketUsed = bestCandidate.vocalReport.usesVocalPocket,
            acousticBucket = acousticBucket,
            introSkippedMs = (bestCandidate.plan.inStartMs - safeInCueMs).coerceAtLeast(0L),
        )
    }

    private fun constrainArchetypeByConfidence(
        archetype: TransitionArchetype,
        confidence: TransitionConfidence,
        isNaturalFade: Boolean,
        combinedPerc: Float,
        combinedBass: Float,
        style: AutoDjStyle,
        hasRichContext: Boolean,
    ): TransitionArchetype =
        when (confidence.tier) {
            ReliabilityTier.NATURAL_CLEAN_FADE ->
                if (isNaturalFade) TransitionArchetype.NATURAL_FADEOUT_BRIDGE else TransitionArchetype.AMBIENT_HARMONIC_MORPH

            ReliabilityTier.ECHO_OR_INSTRUMENTAL ->
                when {
                    isNaturalFade -> TransitionArchetype.NATURAL_FADEOUT_BRIDGE
                    style == AutoDjStyle.SMOOTH -> TransitionArchetype.VOCAL_HANDOFF_POCKET
                    archetype == TransitionArchetype.FILTER_DROP_SLAM -> TransitionArchetype.FILTER_DROP_SLAM
                    !hasRichContext -> archetype
                    (combinedPerc >= 0.24f || (combinedPerc >= 0.18f && combinedBass >= 0.36f)) ->
                        TransitionArchetype.FILTER_DROP_SLAM
                    else -> TransitionArchetype.VOCAL_HANDOFF_POCKET
                }

            ReliabilityTier.SHORT_CONTROLLED ->
                when (archetype) {
                    TransitionArchetype.LONG_CLUB_BLEND ->
                        if (style == AutoDjStyle.SMOOTH) TransitionArchetype.VOCAL_HANDOFF_POCKET else TransitionArchetype.PHRASE_DROP_SWAP
                    else -> archetype
                }

            ReliabilityTier.HARMONIC_EQ,
            ReliabilityTier.HIGH_SYNC,
            -> archetype
        }

    private fun selectEligibleArchetypes(
        primaryArchetype: TransitionArchetype,
        style: AutoDjStyle,
        confidence: TransitionConfidence,
        isNaturalFade: Boolean,
        tempoRegime: TempoRegime,
        tempoDelta: Double,
        harmonicScore: Float,
        outInstOutroMs: Long,
        inInstIntroMs: Long,
        inFullDropMs: Long?,
        combinedPerc: Float,
        combinedBass: Float,
        hasVocalsNearTransition: Boolean,
    ): List<TransitionArchetype> {
        if (confidence.tier == ReliabilityTier.NATURAL_CLEAN_FADE) {
            return listOf(primaryArchetype)
        }
        if (isNaturalFade) {
            return listOf(TransitionArchetype.NATURAL_FADEOUT_BRIDGE)
        }

        val list = LinkedHashSet<TransitionArchetype>()
        list.add(primaryArchetype)

        val isRhythmic = combinedPerc >= 0.22f || (combinedPerc >= 0.16f && combinedBass >= 0.36f)
        val isAmbientLike = combinedPerc < 0.22f && combinedBass < 0.34f

        val clubOutMin =
            when (style) {
                AutoDjStyle.SMOOTH -> 11_000L
                AutoDjStyle.DYNAMIC -> 9_000L
                AutoDjStyle.IMPACT -> 16_000L
            }
        val clubInMin =
            when (style) {
                AutoDjStyle.SMOOTH -> 9_000L
                AutoDjStyle.DYNAMIC -> 7_500L
                AutoDjStyle.IMPACT -> 14_000L
            }

        if (confidence.tier in setOf(ReliabilityTier.HIGH_SYNC, ReliabilityTier.HARMONIC_EQ) &&
            tempoRegime != TempoRegime.FREE_TEMPO &&
            outInstOutroMs >= clubOutMin &&
            inInstIntroMs >= clubInMin &&
            isRhythmic &&
            harmonicScore >= 0.40f
        ) {
            list.add(TransitionArchetype.LONG_CLUB_BLEND)
        }

        if (style != AutoDjStyle.SMOOTH &&
            confidence.allowClubFx &&
            tempoRegime != TempoRegime.FREE_TEMPO &&
            isRhythmic &&
            harmonicScore >= 0.34f
        ) {
            val hasDropAnchor = inFullDropMs != null && outInstOutroMs >= 3_500L
            val hasMediumSpace = outInstOutroMs >= 5_500L || inInstIntroMs >= 5_500L
            val impactLoopReady =
                style == AutoDjStyle.IMPACT && outInstOutroMs >= 2_500L && (inInstIntroMs >= 3_000L || inFullDropMs != null)
            if (hasDropAnchor || hasMediumSpace || impactLoopReady) {
                list.add(TransitionArchetype.PHRASE_DROP_SWAP)
            }
        }

        if (isAmbientLike && harmonicScore >= 0.50f && outInstOutroMs >= 10_000L && inInstIntroMs >= 8_000L) {
            list.add(TransitionArchetype.AMBIENT_HARMONIC_MORPH)
        }

        if (style != AutoDjStyle.SMOOTH &&
            confidence.allowClubFx &&
            (
                (tempoRegime == TempoRegime.FREE_TEMPO &&
                    (harmonicScore < 0.42f ||
                        (style == AutoDjStyle.IMPACT && isRhythmic) ||
                        (style == AutoDjStyle.DYNAMIC && tempoDelta >= 0.14 && isRhythmic))) ||
                    (harmonicScore < 0.32f && isRhythmic && !hasVocalsNearTransition)
                )
        ) {
            list.add(TransitionArchetype.FILTER_DROP_SLAM)
        }

        // Always allow clean vocal handoff as a comparison baseline unless severe FREE_TEMPO clash forces a slam.
        val forcedSlamOnly =
            primaryArchetype == TransitionArchetype.FILTER_DROP_SLAM &&
                tempoRegime == TempoRegime.FREE_TEMPO &&
                (harmonicScore < 0.35f || style == AutoDjStyle.IMPACT)
        if (!forcedSlamOnly) {
            list.add(TransitionArchetype.VOCAL_HANDOFF_POCKET)
        }

        return list.toList()
    }

    private fun buildCandidatePlan(
        archetype: TransitionArchetype,
        style: AutoDjStyle,
        outgoingDurationMs: Long,
        incomingDurationMs: Long?,
        outgoing: TrackWindowAnalysis?,
        incoming: TrackWindowAnalysis?,
        outGrid: BeatGrid?,
        inGrid: BeatGrid?,
        outVocalProfile: VocalProfile,
        inVocalProfile: VocalProfile,
        outStructure: MusicalStructureProfile,
        inStructure: MusicalStructureProfile,
        confidence: TransitionConfidence,
        plannedOutEndMs: Long,
        naturalOutEndMs: Long,
        safeInCueMs: Long,
        maxInCueMs: Long,
        rawMixMs: Long,
        baseTempoRegime: TempoRegime,
        baseIncomingSpeed: Float,
        baseOutgoingTargetSpeed: Float,
        matchedIncomingBpm: Double?,
        tempoDelta: Double,
        beatPeriodMs: Double?,
        harmonicScore: Float,
        outMeanPerc: Float,
        combinedPerc: Float,
        isNaturalFade: Boolean,
        hasRichContext: Boolean,
        naturalOutInstOutroMs: Long,
        outLastVocalEndMs: Long?,
        inFirstVocalMs: Long?,
        inFullDropMs: Long?,
        customInCueMs: Long?,
        customDropAligned: Boolean?,
    ): CandidatePlanResult? {
        val isEarlyExitTarget = plannedOutEndMs < naturalOutEndMs - 2_000L
        val effectiveEndBoundMs =
            if (isEarlyExitTarget) plannedOutEndMs else (outgoingDurationMs - END_GUARD_MS)

        // Beat-synced dub echo delay: dotted-8th (0.75x beat) for PHRASE_DROP_SWAP/IMPACT, 0.5x or 1.0x otherwise.
        val echoDelayMs =
            when {
                beatPeriodMs == null -> 375f
                archetype == TransitionArchetype.PHRASE_DROP_SWAP || style == AutoDjStyle.IMPACT ->
                    (beatPeriodMs * 0.75).toFloat().coerceIn(180f, 650f)
                beatPeriodMs > 550.0 -> (beatPeriodMs * 0.5).toFloat().coerceIn(180f, 650f)
                else -> beatPeriodMs.toFloat().coerceIn(180f, 650f)
            }

        var tempoRegime = baseTempoRegime
        var initialIncomingSpeed = baseIncomingSpeed
        var outgoingTargetSpeed = baseOutgoingTargetSpeed
        val beatMatched =
            confidence.allowBeatMatch &&
                tempoRegime != TempoRegime.FREE_TEMPO &&
                archetype != TransitionArchetype.FILTER_DROP_SLAM
        if (!beatMatched) {
            tempoRegime = TempoRegime.FREE_TEMPO
            initialIncomingSpeed = 1.0f
            outgoingTargetSpeed = 1.0f
        }

        val maxByTrackLengths =
            min(
                (outgoingDurationMs * 0.45).roundToLong(),
                incomingDurationMs?.let { (it * 0.45).roundToLong() } ?: MAX_DJ_DURATION_MS,
            ).coerceIn(MIN_DJ_DURATION_MS, MAX_DJ_DURATION_MS)
        var mixMs = rawMixMs.coerceIn(MIN_DJ_DURATION_MS, min(MAX_DJ_DURATION_MS, confidence.maxRecommendedDurationMs))
        if (hasRichContext) {
            mixMs = mixMs.coerceAtMost(maxByTrackLengths)
        }

        var outStartMs: Long
        var inStartMs: Long
        var dropAlignedCue = false

        val desiredInCueMs =
            if (customInCueMs != null) {
                dropAlignedCue = customDropAligned ?: false
                customInCueMs.coerceIn(safeInCueMs, max(safeInCueMs, maxInCueMs))
            } else {
                val dropCueProposal =
                    if (hasRichContext && incoming != null) {
                        computeDropAlignedInCueMs(
                            incoming = incoming,
                            safeInCueMs = safeInCueMs,
                            maxInCueMs = maxInCueMs,
                            inFirstVocalMs = inFirstVocalMs,
                            mixMs = mixMs,
                            archetype = archetype,
                            style = style,
                            beatPeriodMs = beatPeriodMs,
                        )
                    } else {
                        null
                    }
                if (dropCueProposal != null) {
                    dropAlignedCue = true
                    dropCueProposal
                } else {
                    safeInCueMs
                }
            }

        if (beatMatched && outGrid != null && inGrid != null && beatPeriodMs != null) {
            val minBeats =
                when (archetype) {
                    TransitionArchetype.LONG_CLUB_BLEND -> if (style == AutoDjStyle.SMOOTH) 32 else 24
                    TransitionArchetype.PHRASE_DROP_SWAP -> 16
                    else -> 8
                }
            val maxBeatsCap =
                when (archetype) {
                    TransitionArchetype.LONG_CLUB_BLEND,
                    TransitionArchetype.AMBIENT_HARMONIC_MORPH,
                    -> 96
                    TransitionArchetype.NATURAL_FADEOUT_BRIDGE -> 64
                    TransitionArchetype.PHRASE_DROP_SWAP -> 40
                    TransitionArchetype.VOCAL_HANDOFF_POCKET -> 32
                    TransitionArchetype.FILTER_DROP_SLAM -> 16
                }
            val maxBeatsByConfidence = ((confidence.maxRecommendedDurationMs / beatPeriodMs).toInt() / 4 * 4).coerceAtLeast(8)
            val maxBeats = min(maxBeatsCap, maxBeatsByConfidence).coerceAtLeast(8)
            val effectiveMinBeats = min(minBeats, maxBeats)
            val rawBeats = (mixMs / beatPeriodMs).roundToInt()
            val barBeats = ((rawBeats + 2) / 4 * 4).coerceIn(effectiveMinBeats, maxBeats)
            mixMs = (barBeats * beatPeriodMs).roundToLong().coerceIn(MIN_DJ_DURATION_MS, min(MAX_DJ_DURATION_MS, confidence.maxRecommendedDurationMs))

            val inSnapMaxMs =
                if (inFirstVocalMs != null &&
                    (style == AutoDjStyle.DYNAMIC || inFirstVocalMs < (inFullDropMs ?: Long.MAX_VALUE) - 3_000L)
                ) {
                    min(maxInCueMs, (inFirstVocalMs - 500L).coerceAtLeast(safeInCueMs))
                } else {
                    maxInCueMs
                }
            val inStartSec =
                if (hasRichContext && (dropAlignedCue || customInCueMs != null)) {
                    snapToPhraseOrBar(
                        grid = inGrid,
                        targetSec = desiredInCueMs / 1000.0,
                        analysis = incoming,
                        minSec = safeInCueMs / 1000.0,
                        maxSec = inSnapMaxMs / 1000.0,
                        preferEightBars = archetype == TransitionArchetype.LONG_CLUB_BLEND,
                    )
                } else {
                    snapIncomingCue(inGrid, desiredInCueMs / 1000.0, maxInCueMs / 1000.0)
                }
            inStartMs = (inStartSec * 1000.0).roundToLong().coerceIn(0L, max(0L, inSnapMaxMs))

            val desiredOutStartMs =
                computeVocalSafeOutStartMs(
                    effectiveOutEndMs = plannedOutEndMs,
                    mixMs = mixMs,
                    outLastVocalEndMs = outLastVocalEndMs,
                    inStartMs = inStartMs,
                    inFirstVocalMs = inFirstVocalMs,
                    archetype = archetype,
                )
            val snappedOutStartSec =
                if (hasRichContext && style != AutoDjStyle.SMOOTH) {
                    snapToPhraseOrBar(
                        grid = outGrid,
                        targetSec = desiredOutStartMs / 1000.0,
                        analysis = outgoing,
                        minSec = (outgoingDurationMs * 0.50) / 1000.0,
                        maxSec = (outgoingDurationMs - MIN_DJ_DURATION_MS - END_GUARD_MS).coerceAtLeast(0L) / 1000.0,
                        preferEightBars = archetype == TransitionArchetype.LONG_CLUB_BLEND,
                    )
                } else {
                    snapToBarOrBeat(outGrid, desiredOutStartMs / 1000.0)
                }
            outStartMs =
                (snappedOutStartSec * 1000.0).roundToLong()
                    .coerceIn(0L, (outgoingDurationMs - MIN_DJ_DURATION_MS - END_GUARD_MS).coerceAtLeast(0L))

            val availableRoomMs = effectiveEndBoundMs - outStartMs
            if (mixMs > availableRoomMs) {
                mixMs = availableRoomMs
            }
        } else {
            inStartMs = desiredInCueMs
            mixMs = mixMs.coerceAtMost(plannedOutEndMs.coerceAtLeast(MIN_DJ_DURATION_MS))
                .coerceAtMost(effectiveEndBoundMs)
            outStartMs =
                computeVocalSafeOutStartMs(
                    effectiveOutEndMs = plannedOutEndMs,
                    mixMs = mixMs,
                    outLastVocalEndMs = outLastVocalEndMs,
                    inStartMs = inStartMs,
                    inFirstVocalMs = inFirstVocalMs,
                    archetype = archetype,
                ).coerceIn(0L, (effectiveEndBoundMs - MIN_DJ_DURATION_MS).coerceAtLeast(0L))
            mixMs = mixMs.coerceAtMost(effectiveEndBoundMs - outStartMs)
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
            val shiftNeededMs = (outVocalEndRelMs + VOCAL_SAFETY_GAP_MS) - inVocalRelMs
            val maxOutStart = (plannedOutEndMs - minMixAfterVocalShift).coerceAtLeast(0L)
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
                mixMs = mixMs.coerceAtMost(effectiveEndBoundMs - outStartMs)
                if (mixMs < MIN_DJ_DURATION_MS) return null
            }
        }

        // For PHRASE_DROP_SWAP (which dry-cuts Track A at commitProgress), avoid placing the drop cut
        // inside A's active final vocal phrase when room exists to finish A's vocal right before Beat 1.
        if (archetype == TransitionArchetype.PHRASE_DROP_SWAP && outLastVocalEndMs != null) {
            val estDropRel =
                inFullDropMs
                    ?.let { (it - inStartMs).toFloat() / mixMs.toFloat() }
                    ?.takeIf { it in 0.38f..0.76f }
                    ?.coerceIn(0.48f, 0.72f)
                    ?: 0.62f
            val estCutAbsMs = outStartMs + (mixMs * estDropRel).roundToLong()
            if (estCutAbsMs < outLastVocalEndMs + 250L) {
                val shiftNeededMs = (outLastVocalEndMs + 250L) - estCutAbsMs
                val maxOutStart = (plannedOutEndMs - minMixAfterVocalShift).coerceAtLeast(0L)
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
                    mixMs = mixMs.coerceAtMost(effectiveEndBoundMs - outStartMs)
                    if (mixMs < MIN_DJ_DURATION_MS) return null
                }
            }
        }

        // Automatic Beat-Synced Outro Loop (DYNAMIC / IMPACT, gated by confidence.allowClubFx).
        // Skip outro loop on early structural/pocket exits so the mix never overshoots plannedOutEndMs.
        var useOutroLoop = false
        var outroLoopStartProgress = 1.0f
        var outroLoopLengthMs = 0f
        if (style != AutoDjStyle.SMOOTH &&
            !isEarlyExitTarget &&
            confidence.allowClubFx &&
            beatMatched &&
            beatPeriodMs != null &&
            !isNaturalFade &&
            hasRichContext &&
            outMeanPerc >= 0.30f &&
            (archetype == TransitionArchetype.PHRASE_DROP_SWAP ||
                archetype == TransitionArchetype.LONG_CLUB_BLEND ||
                (style == AutoDjStyle.IMPACT && archetype == TransitionArchetype.VOCAL_HANDOFF_POCKET))
        ) {
            val fourBeatsMs = (beatPeriodMs * 4.0)
            val candidateLoopMs = if (fourBeatsMs <= 3_200.0) fourBeatsMs else (beatPeriodMs * 2.0)
            if (candidateLoopMs in 600.0..3_200.0) {
                val naturalRoomFromOutStart = (outgoingDurationMs - END_GUARD_MS - outStartMs).coerceAtLeast(0L)
                val shortOutro = naturalOutInstOutroMs in (candidateLoopMs.roundToLong() + 400L)..5_500L
                val tightRoom = naturalRoomFromOutStart < rawMixMs - 1_200L && naturalOutInstOutroMs >= candidateLoopMs.roundToLong() + 400L
                if (shortOutro || tightRoom) {
                    val cleanInstReadyAbsMs =
                        max(
                            outStartMs + candidateLoopMs.roundToLong() + 300L,
                            (outLastVocalEndMs ?: outStartMs) + VOCAL_SAFETY_GAP_MS + candidateLoopMs.roundToLong(),
                        )
                    if (cleanInstReadyAbsMs < naturalOutEndMs - 350L) {
                        val loopRideMs = (candidateLoopMs * 2.0).roundToLong().coerceAtMost(MAX_OUTRO_LOOP_EXTEND_MS)
                        val desiredExtendedMix = max(rawMixMs, (cleanInstReadyAbsMs - outStartMs) + loopRideMs)
                        val maxExtendedCap =
                            min(
                                min(20_000L, confidence.maxRecommendedDurationMs).coerceAtLeast(8_000L),
                                naturalRoomFromOutStart + MAX_OUTRO_LOOP_EXTEND_MS,
                            )
                        val rawExtended = desiredExtendedMix.coerceIn(min(8_000L, maxExtendedCap), maxExtendedCap)
                        val barQuantizedExtended =
                            (((rawExtended / beatPeriodMs).roundToInt() / 4) * 4 * beatPeriodMs).roundToLong()
                                .takeIf { it in mixMs..maxExtendedCap }
                                ?: rawExtended
                        val extendedMix = barQuantizedExtended
                        val relLoopStart = (cleanInstReadyAbsMs - outStartMs).toFloat() / extendedMix.toFloat()
                        if (relLoopStart in 0.28f..0.78f && extendedMix >= mixMs) {
                            useOutroLoop = true
                            mixMs = extendedMix
                            outroLoopStartProgress = relLoopStart
                            outroLoopLengthMs = candidateLoopMs.toFloat()
                        }
                    }
                }
            }
        }

        // Initial commitProgress estimate before full vocal-curve evaluation.
        val dropRelProgress =
            inFullDropMs
                ?.let { (it - inStartMs).toFloat() / mixMs.toFloat() }
                ?.takeIf { it in 0.38f..0.76f }
        val finalDropAlignedCue =
            dropAlignedCue ||
                (style != AutoDjStyle.SMOOTH && inFullDropMs != null && inStartMs >= safeInCueMs + 1_500L && dropRelProgress != null)
        val prelimCommitProgress =
            when (archetype) {
                TransitionArchetype.LONG_CLUB_BLEND -> dropRelProgress?.coerceIn(0.45f, 0.68f) ?: 0.58f
                TransitionArchetype.PHRASE_DROP_SWAP -> dropRelProgress?.coerceIn(0.48f, 0.72f) ?: 0.62f
                TransitionArchetype.AMBIENT_HARMONIC_MORPH -> 0.55f
                TransitionArchetype.NATURAL_FADEOUT_BRIDGE -> 0.55f
                TransitionArchetype.VOCAL_HANDOFF_POCKET -> 0.52f
                TransitionArchetype.FILTER_DROP_SLAM -> dropRelProgress?.coerceIn(0.44f, 0.60f) ?: 0.50f
            }

        // P0-2: Full time-aligned vocal-curve overlap, optimal swap point & call-and-response analysis.
        val vocalReport =
            VocalCurveAnalyzer.evaluateOverlap(
                outgoing = outgoing,
                incoming = incoming,
                outProfile = outVocalProfile,
                inProfile = inVocalProfile,
                outStartMs = outStartMs,
                inStartMs = inStartMs,
                mixDurationMs = mixMs,
                outSpeed = outgoingTargetSpeed,
                inSpeed = initialIncomingSpeed,
                commitProgress = prelimCommitProgress,
                archetype = archetype,
                useOutroLoop = useOutroLoop,
                outroLoopStartProgress = outroLoopStartProgress,
                outroLoopLengthMs = outroLoopLengthMs,
            )

        val vocalSwapProgress = vocalReport.optimalSwapProgress
        var commitProgress =
            if (archetype == TransitionArchetype.VOCAL_HANDOFF_POCKET) {
                vocalSwapProgress.coerceIn(0.45f, 0.68f)
            } else {
                prelimCommitProgress
            }

        if (useOutroLoop) {
            val safeNaturalCommitMs = (outgoingDurationMs - END_GUARD_MS - outStartMs - 400L).coerceAtLeast(1_000L)
            val maxSafeCommit = (safeNaturalCommitMs.toFloat() / mixMs.toFloat()).coerceIn(0.35f, 0.84f)
            val minCommitAfterLoop = (outroLoopStartProgress + 0.05f).coerceAtMost(maxSafeCommit)
            commitProgress = commitProgress.coerceIn(minCommitAfterLoop, maxSafeCommit)
        }

        val useEchoOut =
            confidence.allowClubFx &&
                (
                    archetype == TransitionArchetype.FILTER_DROP_SLAM ||
                        archetype == TransitionArchetype.PHRASE_DROP_SWAP ||
                        (archetype == TransitionArchetype.LONG_CLUB_BLEND && !isNaturalFade) ||
                        (archetype == TransitionArchetype.VOCAL_HANDOFF_POCKET && !isNaturalFade)
                    )

        val largeBpmJump =
            outGrid != null &&
                inGrid != null &&
                (tempoDelta >= 0.14 || tempoRegime == TempoRegime.FREE_TEMPO)
        val useVinylBrake =
            hasRichContext &&
                confidence.allowClubFx &&
                archetype == TransitionArchetype.FILTER_DROP_SLAM &&
                !isNaturalFade &&
                !vocalReport.outgoingHasEarlyVocals &&
                (style == AutoDjStyle.IMPACT || (style == AutoDjStyle.DYNAMIC && largeBpmJump && combinedPerc >= 0.36f))
        val brakeTargetMs = if (style == AutoDjStyle.IMPACT) 620f else 520f
        val brakeSpan = (brakeTargetMs / mixMs.toFloat()).coerceIn(0.10f, 0.22f)
        val vinylBrakeEndProgress = if (useVinylBrake) (commitProgress + 0.02f).coerceAtMost(0.95f) else 1.0f
        val vinylBrakeStartProgress = if (useVinylBrake) (vinylBrakeEndProgress - brakeSpan).coerceAtLeast(0.15f) else 1.0f
        val finalStructuralExitUsed =
            style != AutoDjStyle.SMOOTH && (outStartMs + mixMs) < naturalOutEndMs - 2_000L

        // P1-2: Adaptive bass swap choreography based on low-frequency curves, kicks, and drops.
        val bassSwapProfile =
            AdaptiveBassSwapAnalyzer.planBassSwap(
                archetype = archetype,
                style = style,
                beatMatched = beatMatched,
                isNaturalFade = isNaturalFade,
                confidence = confidence,
                outgoing = outgoing,
                incoming = incoming,
                inStructure = inStructure,
                outStartMs = outStartMs,
                inStartMs = inStartMs,
                mixDurationMs = mixMs,
                outSpeed = outgoingTargetSpeed,
                inSpeed = initialIncomingSpeed,
                commitProgress = commitProgress,
                vocalSwapProgress = vocalSwapProgress,
                inFullDropMs = inFullDropMs,
            )

        val outCommitAbsMs = outStartMs + (mixMs * commitProgress).roundToLong()
        val inCommitAbsMs = inStartMs + (mixMs * commitProgress * initialIncomingSpeed).roundToLong()
        val outSectionAtCommit = outStructure.sectionAt(outCommitAbsMs)?.type
        val inSectionAtCommit = inStructure.sectionAt(inCommitAbsMs)?.type
        val resolvedPhraseBars = max(outStructure.phraseLengthBars, inStructure.phraseLengthBars)

        val plan =
            DjTransitionPlan(
                outStartMs = outStartMs,
                inStartMs = inStartMs,
                mixDurationMs = mixMs,
                beatMatched = beatMatched,
                initialIncomingSpeed = initialIncomingSpeed,
                useBassSwap = archetype != TransitionArchetype.NATURAL_FADEOUT_BRIDGE &&
                    confidence.tier != ReliabilityTier.NATURAL_CLEAN_FADE,
                outgoingBpm = outGrid?.bpm,
                incomingBpm = matchedIncomingBpm,
                outgoingBeatPeriodMs = beatPeriodMs,
                archetype = archetype,
                tempoRegime = tempoRegime,
                outgoingTargetSpeed = outgoingTargetSpeed,
                commitProgress = commitProgress,
                vocalSwapProgress = vocalSwapProgress,
                vocalOverlapMs = vocalReport.overlapMs,
                harmonicScore = harmonicScore,
                echoDelayMs = echoDelayMs,
                useEchoOut = useEchoOut,
                isFadeAware = isNaturalFade,
                outgoingHasEarlyVocals = vocalReport.outgoingHasEarlyVocals,
                incomingHasLateVocals = vocalReport.incomingHasLateVocals,
                outgoingLufs = outgoing?.lufs,
                incomingLufs = incoming?.lufs,
                style = style,
                useOutroLoop = useOutroLoop,
                outroLoopStartProgress = outroLoopStartProgress,
                outroLoopLengthMs = outroLoopLengthMs,
                useVinylBrake = useVinylBrake,
                vinylBrakeStartProgress = vinylBrakeStartProgress,
                vinylBrakeEndProgress = vinylBrakeEndProgress,
                dropAlignedCue = finalDropAlignedCue,
                structuralExitUsed = finalStructuralExitUsed,
                bassSwapProfile = bassSwapProfile,
                outgoingSection = outSectionAtCommit,
                incomingSection = inSectionAtCommit,
                phraseLengthBars = resolvedPhraseBars,
            )
        return CandidatePlanResult(plan = plan, vocalReport = vocalReport)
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

            TransitionArchetype.PHRASE_DROP_SWAP ->
                evaluatePhraseDropSwap(plan, p, outgoingNorm, incomingNorm)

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
        // 4-Stage Club Choreography (14–50 s), intensity scaled by AutoDjStyle:
        // - SMOOTH: gentle transparent bass swap, subtle Q=0.707 HPF to 680 Hz, delicate echo shimmer.
        // - DYNAMIC / IMPACT: "Club Punch" bass swap (A drops low 1–2 beats BEFORE B's sub hits for
        //   real tension & release), resonant HPF sweep (Q=1.10..1.30 up to 1.5–2.2 kHz), audible dub tail.
        val isSmooth = plan.style == AutoDjStyle.SMOOTH
        val isImpact = plan.style == AutoDjStyle.IMPACT
        val swapCenter = plan.commitProgress.coerceIn(0.44f, 0.64f)

        val inEntry = smoothstep(0.00f, if (isImpact) 0.22f else 0.28f, p)
        val (outLow, inLow) =
            plan.bassSwapProfile?.evaluate(p)
                ?: if (isSmooth) {
                    val bassSwap = smoothstep(0.42f, 0.54f, p)
                    (1f - bassSwap) to bassSwap
                } else {
                    // Club Punch: A cuts bass slightly before swapCenter, creating a crisp 1-beat sub tension pocket,
                    // then B's bass drops in decisively right on swapCenter!
                    val oL = 1f - smoothstep((swapCenter - 0.11f).coerceAtLeast(0.25f), (swapCenter - 0.03f).coerceAtLeast(0.30f), p)
                    val iL = smoothstep((swapCenter - 0.015f).coerceAtLeast(0.30f), (swapCenter + 0.025f).coerceAtMost(0.75f), p)
                    oL to iL
                }
        val outExit = smoothstep(if (isImpact) 0.62f else 0.68f, 1.00f, p)

        val outMid = lerp(1.0f, 0.72f, smoothstep(0.22f, swapCenter, p)) * lerp(1.0f, 0.22f, smoothstep(swapCenter, 0.90f, p))
        val inMid = lerp(0.55f, 1.0f, smoothstep(0.08f, swapCenter, p))

        val outHigh = lerp(1.0f, 0.74f, smoothstep(0.18f, swapCenter, p)) * lerp(1.0f, 0.50f, smoothstep(swapCenter, 0.92f, p))
        val inHigh = lerp(0.50f, 1.0f, smoothstep(0.00f, swapCenter - 0.02f, p))

        val outDryFader = 1f - outExit
        val inDryFader = inEntry

        val outHpfTopHz =
            when (plan.style) {
                AutoDjStyle.SMOOTH -> 680f
                AutoDjStyle.DYNAMIC -> 1_850f
                AutoDjStyle.IMPACT -> 2_800f
            }
        val outHpfQ =
            when (plan.style) {
                AutoDjStyle.SMOOTH -> 0.707f
                AutoDjStyle.DYNAMIC -> 1.28f
                AutoDjStyle.IMPACT -> 1.52f
            }
        val outHpfStart = if (isSmooth) 0.56f else (swapCenter - 0.08f).coerceAtLeast(0.36f)
        val outHpfHz = if (p > outHpfStart) expLerp(45f, outHpfTopHz, smoothstep(outHpfStart, 0.96f, p)) else 20f
        val inHpfHz = if (p < 0.30f) expLerp(if (isSmooth) 260f else 420f, 25f, smoothstep(0.00f, 0.30f, p)) else 20f

        val inPocketDb = if (plan.outgoingHasEarlyVocals && p < plan.vocalSwapProgress) -3.5f * (1f - p / plan.vocalSwapProgress) else 0f
        val outPocketDb = if (plan.incomingHasLateVocals && p > plan.vocalSwapProgress) -4.5f * smoothstep(plan.vocalSwapProgress, 0.85f, p) else 0f

        val echoSendPeak =
            when (plan.style) {
                AutoDjStyle.SMOOTH -> 0.22f
                AutoDjStyle.DYNAMIC -> 0.44f
                AutoDjStyle.IMPACT -> 0.56f
            }
        val echoWetPeak =
            when (plan.style) {
                AutoDjStyle.SMOOTH -> 0.24f
                AutoDjStyle.DYNAMIC -> 0.44f
                AutoDjStyle.IMPACT -> 0.52f
            }
        val echoFeedback =
            when (plan.style) {
                AutoDjStyle.SMOOTH -> 0.36f
                AutoDjStyle.DYNAMIC -> 0.50f
                AutoDjStyle.IMPACT -> 0.56f
            }
        val echoStart = if (isSmooth) 0.74f else 0.66f
        val echoSend =
            if (plan.useEchoOut && p > echoStart) {
                echoSendPeak * smoothstep(echoStart, echoStart + 0.08f, p) * (1f - smoothstep(0.84f, 0.90f, p))
            } else {
                0f
            }
        val echoWet = if (plan.useEchoOut && p > echoStart) echoWetPeak * (1f - smoothstep(0.88f, 1.00f, p)) else 0f

        val loopActive = plan.useOutroLoop && p >= plan.outroLoopStartProgress && outDryFader > 0.02f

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
                svfQ = outHpfQ,
                echoSendGain = echoSend,
                echoFeedback = echoFeedback,
                echoWetReturnGain = echoWet,
                echoDelayMs = plan.echoDelayMs,
                outroLoopActive = loopActive,
                outroLoopLengthMs = plan.outroLoopLengthMs,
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
                svfQ = if (isSmooth) 0.707f else 0.90f,
                echoSendGain = 0f,
                echoWetReturnGain = 0f,
            )
        return outParams to inParams
    }

    private fun evaluatePhraseDropSwap(
        plan: DjTransitionPlan,
        p: Float,
        outNorm: Float,
        inNorm: Float,
    ): Pair<DjDeckDspProcessor.Params, DjDeckDspProcessor.Params> {
        // High-Impact DJ Phrase Drop Swap (6–20 s) built on real Tension -> Release contrast:
        // - Stage 1 (0.00..buildStart): B slips in filtered (HPF 520->180 Hz, bassless, held at 0.58-0.66)
        //   so B's groove teases underneath without masking A's build-up!
        // - Stage 2 (buildStart..drop): Tension build! A cuts sub-bass 1–2 beats BEFORE Beat 1,
        //   sweeps an unmistakable resonant HPF (60 Hz -> 2.4–3.2 kHz, Q=1.45..1.75), and loads Echo Freeze.
        // - Stage 3 (drop..1.00): DROP CUT! A dry slices cleanly to 0 right on Beat 1 while B explodes
        //   instantaneously from filtered tease to full-bass 1.0/1.0/1.0 and A's dub echo floats on top!
        val isImpact = plan.style == AutoDjStyle.IMPACT
        val drop = plan.commitProgress.coerceIn(0.45f, 0.74f)
        val buildStart = (drop - 0.36f).coerceAtLeast(0.10f)

        // Tension pocket: A pulls sub-bass out 1-2 beats before Beat 1, then B's sub slams instantaneously!
        val (outLow, inLow) =
            plan.bassSwapProfile?.evaluate(p)
                ?: (
                    (1f - smoothstep((drop - 0.16f).coerceAtLeast(0.12f), (drop - 0.05f).coerceAtLeast(0.18f), p)) to
                        smoothstep((drop - 0.015f).coerceAtLeast(0.20f), (drop + 0.015f).coerceAtMost(0.95f), p)
                    )

        // Crisp drop cut on A; B stays teased/filtered until Beat 1, then explodes to 1.0 full power!
        val outDryFader = 1f - smoothstep((drop - 0.008f).coerceAtLeast(0f), (drop + 0.038f).coerceAtMost(0.96f), p)
        val teaseLevel = if (isImpact) 0.58f else 0.66f
        val inDryFader =
            if (p < drop - 0.02f) {
                lerp(0.0f, teaseLevel, smoothstep(0.00f, (drop - 0.06f).coerceAtLeast(0.12f), p))
            } else {
                lerp(teaseLevel, 1.0f, smoothstep((drop - 0.02f).coerceAtLeast(0f), (drop + 0.018f).coerceAtMost(0.95f), p))
            }

        val outMid = lerp(1.0f, 0.82f, smoothstep(buildStart, drop, p))
        val inMid =
            if (p < drop) {
                lerp(0.50f, 0.78f, smoothstep(0.05f, drop, p))
            } else {
                lerp(0.78f, 1.0f, smoothstep(drop, (drop + 0.03f).coerceAtMost(0.96f), p))
            }
        val outHigh = lerp(1.0f, 0.90f, smoothstep(buildStart, drop, p))
        val inHigh = lerp(0.55f, 1.0f, smoothstep(0.00f, drop, p))

        // Unmistakable resonant HPF tension sweep on A during build-up into the drop cut.
        val outHpfTopHz = if (isImpact) 3_200f else 2_350f
        val outHpfHz =
            if (p > buildStart) {
                expLerp(60f, outHpfTopHz, smoothstep(buildStart, (drop + 0.02f).coerceAtMost(0.98f), p))
            } else {
                20f
            }
        // Keep B high-pass filtered until right before Beat 1 so the filter release adds physical impact!
        val inHpfHz =
            if (p < drop + 0.01f) {
                expLerp(520f, 140f, smoothstep(0.00f, (drop - 0.02f).coerceAtLeast(0.10f), p))
            } else {
                20f
            }

        // Beat-Synced Echo Freeze: charge strongly right before the cut, then kill send and float wet dub tail!
        val echoSend =
            if (p >= buildStart && p <= drop + 0.012f) {
                (if (isImpact) 0.68f else 0.56f) * smoothstep(buildStart + 0.04f, drop - 0.02f, p)
            } else {
                0f
            }
        val echoWet =
            if (p >= buildStart) {
                (if (isImpact) 0.58f else 0.48f) * (1f - smoothstep((drop + 0.24f).coerceAtMost(0.90f), 0.99f, p))
            } else {
                0f
            }
        val echoFeedback = if (isImpact) 0.62f else 0.55f

        val inPocketDb =
            if (plan.outgoingHasEarlyVocals && p < plan.vocalSwapProgress) {
                -4.5f * (1f - smoothstep((plan.vocalSwapProgress - 0.14f).coerceAtLeast(0f), plan.vocalSwapProgress, p))
            } else {
                0f
            }
        val outPocketDb =
            if (plan.incomingHasLateVocals && p >= plan.vocalSwapProgress) {
                -5.0f * smoothstep(plan.vocalSwapProgress, (plan.vocalSwapProgress + 0.14f).coerceAtMost(1f), p)
            } else {
                0f
            }

        val loopActive = plan.useOutroLoop && p >= plan.outroLoopStartProgress && p < drop + 0.06f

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
                svfQ = if (isImpact) 1.75f else 1.45f,
                echoSendGain = echoSend,
                echoFeedback = echoFeedback,
                echoWetReturnGain = echoWet,
                echoDelayMs = plan.echoDelayMs,
                outroLoopActive = loopActive,
                outroLoopLengthMs = plan.outroLoopLengthMs,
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
                svfQ = if (isImpact) 1.15f else 0.98f,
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
        val (outLow, inLow) =
            plan.bassSwapProfile?.evaluate(p)
                ?: run {
                    val lowSwap = smoothstep(0.22f, 0.78f, p)
                    (1f - 0.85f * lowSwap) to (0.15f + 0.85f * lowSwap)
                }
        val midBell = sin(PI * p).toFloat()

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
                lowGain = outLow,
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
                lowGain = inLow,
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
        // Vocal Clarity Rule (all styles):
        // - Active lead vocal ALWAYS stays at 0.0 dB (midGain = 1.0, midVocalPocketDb = 0.0).
        // - While A's vocal finishes (p < swap), B enters rhythm/sides with Mid pocket (-5 dB).
        // - At `vocalSwapProgress`, A hands off cleanly to B (0 dB untouched).
        // - In DYNAMIC / IMPACT: Wordplay / Vocal-to-Drop handoff catches A's final syllable with
        //   an audible beat-synced echo-out + tighter club bass swap + resonant LPF exit!
        val isSmooth = plan.style == AutoDjStyle.SMOOTH
        val isImpact = plan.style == AutoDjStyle.IMPACT
        val swap = plan.vocalSwapProgress.coerceIn(0.32f, 0.68f)

        val (outLow, inLow) =
            plan.bassSwapProfile?.evaluate(p)
                ?: if (isSmooth) {
                    val bassSwap = smoothstep((swap - 0.06f).coerceAtLeast(0.15f), (swap + 0.06f).coerceAtMost(0.85f), p)
                    (1f - bassSwap) to bassSwap
                } else {
                    // Punchy handoff: A releases bass just before swap so B's rhythm lands firmly on the handoff beat.
                    val oL = 1f - smoothstep((swap - 0.08f).coerceAtLeast(0.15f), (swap - 0.01f).coerceAtLeast(0.20f), p)
                    val iL = smoothstep((swap - 0.01f).coerceAtLeast(0.20f), (swap + 0.03f).coerceAtMost(0.88f), p)
                    oL to iL
                }

        // Constant-energy complementary overlap: B stays teased/filtered under A's vocal, then opens
        // decisively to 1.0 on the handoff beat while A exits with audible Echo Freeze + resonant filter!
        val outDryFader =
            if (p <= swap) {
                lerp(1.0f, 0.80f, smoothstep(0.15f, swap, p))
            } else {
                val exitPower = if (isImpact) 0.72f else 0.78f
                val exitSpan = if (isImpact) ((1f - swap) * 0.42f).coerceAtLeast(0.08f) else (1f - swap)
                exitPower * cos(((p - swap) / exitSpan).coerceIn(0f, 1f) * (PI / 2.0)).toFloat()
            }
        val inDryFader =
            if (isSmooth) {
                smoothstep(0.0f, (swap + 0.06f).coerceAtMost(0.95f), p)
            } else {
                val tease = if (isImpact) 0.62f else 0.70f
                if (p < swap - 0.03f) {
                    lerp(0.0f, tease, smoothstep(0.0f, (swap - 0.03f).coerceAtLeast(0.12f), p))
                } else {
                    lerp(tease, 1.0f, smoothstep((swap - 0.03f).coerceAtLeast(0f), (swap + 0.04f).coerceAtMost(0.95f), p))
                }
            }
        val outHigh =
            if (p <= swap) {
                lerp(1.0f, 0.78f, smoothstep(0.18f, swap, p))
            } else {
                lerp(0.78f, 0.45f, smoothstep(swap, 1.0f, p))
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
                -5.5f * smoothstep(swap, (swap + 0.16f).coerceAtMost(1f), p)
            } else {
                -3.0f * smoothstep(swap, 1f, p)
            }

        // Musical resonant LPF glide on A after vocal handoff + crisp HPF wash-in on B entry.
        val outLpfBottomHz = if (isSmooth) 900f else if (isImpact) 420f else 620f
        val outLpfQ = if (isSmooth) 0.80f else if (isImpact) 1.48f else 1.22f
        val outLpfHz =
            if (!plan.isFadeAware && p > swap) {
                expLerp(16_000f, outLpfBottomHz, smoothstep(swap, if (isImpact) (swap + 0.35f).coerceAtMost(0.94f) else 0.94f, p))
            } else {
                20_000f
            }
        val inHpfHz =
            if (!plan.isFadeAware && p < swap) {
                val topHz = if (isSmooth) 240f else if (isImpact) 440f else 340f
                val floorHz = if (isSmooth) 22f else 90f
                expLerp(topHz, floorHz, smoothstep(0f, swap, p))
            } else {
                20f
            }

        // Wordplay / Vocal-to-Drop Echo Freeze: catch A's final syllable at swap and float dub echo over B!
        val echoSendPeak = if (isSmooth) 0.24f else if (isImpact) 0.58f else 0.44f
        val echoWetPeak = if (isSmooth) 0.26f else if (isImpact) 0.52f else 0.40f
        val echoFeedback = if (isSmooth) 0.36f else if (isImpact) 0.56f else 0.48f
        val echoSend =
            if (plan.useEchoOut && p >= swap - 0.06f) {
                echoSendPeak * smoothstep(swap - 0.06f, swap + 0.02f, p) * (1f - smoothstep(swap + 0.10f, (swap + 0.20f).coerceAtMost(0.90f), p))
            } else {
                0f
            }
        val echoWet =
            if (plan.useEchoOut && p >= swap - 0.06f) {
                echoWetPeak * (1f - smoothstep(0.86f, 1.00f, p))
            } else {
                0f
            }

        val loopActive = plan.useOutroLoop && p >= plan.outroLoopStartProgress && outDryFader > 0.02f

        val outParams =
            DjDeckDspProcessor.Params(
                mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL,
                normalizationGain = outNorm,
                dryFader = outDryFader,
                lowGain = outLow,
                midGain = if (p <= swap) 1.0f else lerp(1.0f, 0.50f, smoothstep(swap, 1.0f, p)),
                highGain = outHigh,
                midVocalPocketDb = outPocketDb,
                yieldsToPartnerVocal = p >= swap,
                svfMode = if (outLpfHz < 15_500f) DjDeckDspProcessor.Params.SVF_LOW_PASS else DjDeckDspProcessor.Params.SVF_BYPASS,
                svfCutoffHz = outLpfHz,
                svfQ = outLpfQ,
                echoSendGain = echoSend,
                echoFeedback = echoFeedback,
                echoWetReturnGain = echoWet,
                echoDelayMs = plan.echoDelayMs,
                outroLoopActive = loopActive,
                outroLoopLengthMs = plan.outroLoopLengthMs,
            )
        val inParams =
            DjDeckDspProcessor.Params(
                mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL,
                normalizationGain = inNorm,
                dryFader = inDryFader,
                lowGain = inLow,
                midGain = 1.0f,
                highGain = inHigh,
                midVocalPocketDb = inPocketDb,
                yieldsToPartnerVocal = p < swap,
                svfMode = if (inHpfHz > 30f) DjDeckDspProcessor.Params.SVF_HIGH_PASS else DjDeckDspProcessor.Params.SVF_BYPASS,
                svfCutoffHz = inHpfHz,
                svfQ = if (isSmooth) 0.72f else 0.88f,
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
        // Bring B in along an equal-power curve reaching full at p=0.65 (right when A's tail begins)
        // so steep studio fade-outs never leave a mid-transition loudness hole.
        val outDryFader = if (p <= 0.65f) 1.0f else cos(((p - 0.65f) / 0.35f).coerceIn(0f, 1f) * (PI / 2.0)).toFloat().coerceAtLeast(0f)
        val inDryFader = sin((p / 0.65f).coerceIn(0f, 1f) * (PI / 2.0)).toFloat()
        val (outLow, inLow) =
            plan.bassSwapProfile?.evaluate(p)
                ?: (lerp(1.0f, 0.45f, smoothstep(0.45f, 0.90f, p)) to lerp(0.35f, 1.0f, smoothstep(0.15f, 0.65f, p)))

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
        // Short, punchy DJ Filter + Beat-Synced Echo-Out (+ optional Vinyl Brake) into clean Beat 1 Drop (2–7 s):
        // - 0.00..slam: A engages warm resonant LPF sweep (16 kHz -> 550–650 Hz) + loads Beat-Synced Echo-Out.
        // - Optional Vinyl Brake right before slam (last ~450 ms) slows platter into B's Beat 1 impact!
        // - slam..1.00: Clean Slam! A dry cuts quickly to 0 while A's wet dub echo floats over B's clean drop!
        val isImpact = plan.style == AutoDjStyle.IMPACT
        val slam = plan.commitProgress.coerceIn(0.42f, 0.62f)
        val lpfT = smoothstep(0.00f, slam, p)
        val outLpfHz = expLerp(16_000f, if (isImpact) 420f else 580f, lpfT)

        val outDryFader = 1f - smoothstep((slam - 0.015f).coerceAtLeast(0f), (slam + 0.055f).coerceAtMost(1f), p)
        val inDryFader = smoothstep((slam - 0.04f).coerceAtLeast(0f), (slam + 0.015f).coerceAtMost(1f), p)

        // Feed Echo-Out strongly right before the dry cut; hold wet open after the cut so dub tail floats over B.
        val echoSend =
            if (p <= slam + 0.02f) {
                (if (isImpact) 0.66f else 0.56f) * smoothstep(0.05f, slam - 0.04f, p)
            } else {
                0f
            }
        val echoWet = (if (isImpact) 0.58f else 0.48f) * (1f - smoothstep(0.85f, 1.00f, p))
        val echoFeedback = if (isImpact) 0.58f else 0.48f

        val brakeProgress =
            if (plan.useVinylBrake && p >= plan.vinylBrakeStartProgress) {
                val span = (plan.vinylBrakeEndProgress - plan.vinylBrakeStartProgress).coerceAtLeast(0.04f)
                ((p - plan.vinylBrakeStartProgress) / span).coerceIn(0f, 1f)
            } else {
                0f
            }

        val (outLow, inLow) =
            plan.bassSwapProfile?.evaluate(p)
                ?: ((1f - smoothstep(slam - 0.14f, slam - 0.02f, p)) to 1f)

        val outParams =
            DjDeckDspProcessor.Params(
                mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL,
                normalizationGain = outNorm,
                dryFader = outDryFader,
                lowGain = outLow,
                midGain = 1f,
                highGain = 1f,
                midVocalPocketDb = 0f,
                svfMode = DjDeckDspProcessor.Params.SVF_LOW_PASS,
                svfCutoffHz = outLpfHz,
                svfQ = if (isImpact) 1.55f else 1.25f,
                echoSendGain = echoSend,
                echoFeedback = echoFeedback,
                echoWetReturnGain = echoWet,
                echoDelayMs = plan.echoDelayMs,
                vinylBrakeProgress = brakeProgress,
            )
        val inParams =
            DjDeckDspProcessor.Params(
                mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL,
                normalizationGain = inNorm,
                dryFader = inDryFader,
                lowGain = inLow,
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
            val commit = plan.commitProgress.coerceIn(0.45f, 0.72f)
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
        style: AutoDjStyle,
        isNaturalFade: Boolean,
        tempoRegime: TempoRegime,
        tempoDelta: Double,
        harmonicScore: Float,
        outInstOutroMs: Long,
        inInstIntroMs: Long,
        inFullDropMs: Long?,
        combinedPerc: Float,
        combinedBass: Float,
        hasRichContext: Boolean,
        hasVocalsNearTransition: Boolean,
    ): TransitionArchetype {
        // 1. Genuine studio fade-out gets a clean fade-aware bridge (zero club artifacts!).
        if (isNaturalFade) return TransitionArchetype.NATURAL_FADEOUT_BRIDGE

        // 2. Without rich spectral/vocal context (cold fallback or bare beat-grid test):
        //    IMPACT still delivers a real DJ gesture instead of a plain crossfade; SMOOTH/DYNAMIC keep
        //    clean VOCAL_HANDOFF_POCKET tracking requestedDurationMs.
        if (!hasRichContext) {
            return if (style == AutoDjStyle.IMPACT) {
                if (tempoRegime != TempoRegime.FREE_TEMPO) {
                    TransitionArchetype.PHRASE_DROP_SWAP
                } else {
                    TransitionArchetype.FILTER_DROP_SLAM
                }
            } else {
                TransitionArchetype.VOCAL_HANDOFF_POCKET
            }
        }

        val isRhythmic = combinedPerc >= 0.22f || (combinedPerc >= 0.16f && combinedBass >= 0.36f)
        val isAmbientLike = combinedPerc < 0.22f && combinedBass < 0.34f

        val clubOutMin =
            when (style) {
                AutoDjStyle.SMOOTH -> 11_000L
                AutoDjStyle.DYNAMIC -> 9_000L
                AutoDjStyle.IMPACT -> 16_000L // IMPACT prefers punchy PHRASE_DROP_SWAP unless outro/intro are very long
            }
        val clubInMin =
            when (style) {
                AutoDjStyle.SMOOTH -> 9_000L
                AutoDjStyle.DYNAMIC -> 7_500L
                AutoDjStyle.IMPACT -> 14_000L
            }
        val longInstrumentalSpace = outInstOutroMs >= clubOutMin && inInstIntroMs >= clubInMin
        val veryLongSpace = outInstOutroMs >= 10_000L && inInstIntroMs >= 8_000L

        // 3. Long beat-matched instrumental outro + intro with rhythmic drive -> LONG_CLUB_BLEND (14–50 s)!
        if (tempoRegime != TempoRegime.FREE_TEMPO && longInstrumentalSpace && isRhythmic && harmonicScore >= 0.40f) {
            return TransitionArchetype.LONG_CLUB_BLEND
        }

        // 4. Low-percussion / ambient / melodic harmonic tracks with generous space -> AMBIENT_HARMONIC_MORPH (12–50 s)!
        if (veryLongSpace && isAmbientLike && harmonicScore >= 0.50f) {
            return TransitionArchetype.AMBIENT_HARMONIC_MORPH
        }

        // 5. High-impact PHRASE_DROP_SWAP for DYNAMIC & IMPACT on beat-matched rhythmic tracks.
        if (style != AutoDjStyle.SMOOTH &&
            tempoRegime != TempoRegime.FREE_TEMPO &&
            isRhythmic &&
            harmonicScore >= 0.34f
        ) {
            val hasDropAnchor = inFullDropMs != null && outInstOutroMs >= 3_500L
            val hasMediumSpace = outInstOutroMs >= 5_500L || inInstIntroMs >= 5_500L
            val impactLoopReady = style == AutoDjStyle.IMPACT && outInstOutroMs >= 2_500L && (inInstIntroMs >= 3_000L || inFullDropMs != null)
            if (hasDropAnchor || hasMediumSpace || impactLoopReady) {
                return TransitionArchetype.PHRASE_DROP_SWAP
            }
        }

        // 6. BPM mismatch (> 12% FREE_TEMPO) OR severe harmonic clash -> FILTER_DROP_SLAM (DYNAMIC & IMPACT only;
        //    SMOOTH stays transparent with VOCAL_HANDOFF_POCKET!).
        if (style != AutoDjStyle.SMOOTH &&
            tempoRegime == TempoRegime.FREE_TEMPO &&
            (
                harmonicScore < 0.42f ||
                    (style == AutoDjStyle.IMPACT && isRhythmic) ||
                    (style == AutoDjStyle.DYNAMIC && tempoDelta >= 0.14 && isRhythmic) ||
                    (!veryLongSpace && isRhythmic && !hasVocalsNearTransition)
                )
        ) {
            return TransitionArchetype.FILTER_DROP_SLAM
        }
        if (style != AutoDjStyle.SMOOTH && harmonicScore < 0.32f && isRhythmic && !hasVocalsNearTransition) {
            return TransitionArchetype.FILTER_DROP_SLAM
        }

        // 7. Default intelligent vocal-safe handoff with Mid/Side vocal pocket & Wordplay echo-out.
        return TransitionArchetype.VOCAL_HANDOFF_POCKET
    }

    private fun computeArchetypeDurationMs(
        archetype: TransitionArchetype,
        style: AutoDjStyle,
        requestedDurationMs: Long,
        outInstOutroMs: Long,
        inInstIntroMs: Long,
        outgoingDurationMs: Long,
        incomingDurationMs: Long?,
        hasRichContext: Boolean,
        harmonicScore: Float,
    ): Long {
        if (!hasRichContext) {
            return when {
                style == AutoDjStyle.IMPACT && archetype == TransitionArchetype.PHRASE_DROP_SWAP -> 12_000L
                style == AutoDjStyle.IMPACT && archetype == TransitionArchetype.FILTER_DROP_SLAM -> 6_000L
                else -> requestedDurationMs.coerceIn(3_500L, 14_000L)
            }
        }
        val maxByTrackLengths =
            min(
                (outgoingDurationMs * 0.45).roundToLong(),
                incomingDurationMs?.let { (it * 0.45).roundToLong() } ?: MAX_DJ_DURATION_MS,
            ).coerceIn(MIN_DJ_DURATION_MS, MAX_DJ_DURATION_MS)

        fun clampSafe(value: Long, minMs: Long, maxCapMs: Long): Long {
            val hi = min(maxCapMs, maxByTrackLengths).coerceAtLeast(MIN_DJ_DURATION_MS)
            val lo = min(minMs, hi)
            return value.coerceIn(lo, hi)
        }

        return when (archetype) {
            TransitionArchetype.LONG_CLUB_BLEND -> {
                val usable = min(outInstOutroMs, inInstIntroMs)
                val harmonyScale = if (harmonicScore >= 0.75f) 1.0 else 0.78
                val minClub = if (style == AutoDjStyle.SMOOTH) 16_000L else 14_000L
                clampSafe((usable * harmonyScale).roundToLong(), minClub, MAX_DJ_DURATION_MS)
            }

            TransitionArchetype.PHRASE_DROP_SWAP -> {
                val usable = max(outInstOutroMs, inInstIntroMs)
                val ideal =
                    when (style) {
                        AutoDjStyle.IMPACT -> max(usable, 12_000L).coerceIn(10_000L, 18_000L)
                        else -> max(usable, 12_000L).coerceIn(10_000L, 20_000L)
                    }
                clampSafe(ideal, 8_000L, 22_000L)
            }

            TransitionArchetype.AMBIENT_HARMONIC_MORPH -> {
                val usable = min(outInstOutroMs, inInstIntroMs)
                clampSafe((usable * 0.90).roundToLong(), 12_000L, MAX_DJ_DURATION_MS)
            }

            TransitionArchetype.NATURAL_FADEOUT_BRIDGE -> {
                val fadeTarget = max(outInstOutroMs, 12_000L).coerceAtMost(35_000L)
                val cappedByIntro = if (inInstIntroMs > 4_000L) min(fadeTarget, inInstIntroMs + 4_000L) else min(fadeTarget, 16_000L)
                clampSafe(cappedByIntro, 8_000L, 35_000L)
            }

            TransitionArchetype.VOCAL_HANDOFF_POCKET -> {
                val safeSpan = max(outInstOutroMs, inInstIntroMs)
                val ideal =
                    when {
                        safeSpan >= 10_000L -> if (style == AutoDjStyle.SMOOTH) 12_000L else 14_000L
                        safeSpan >= 6_000L -> max(safeSpan, 10_000L)
                        else -> if (style == AutoDjStyle.IMPACT) 10_000L else 8_000L
                    }
                clampSafe(ideal, 6_000L, 16_000L)
            }

            TransitionArchetype.FILTER_DROP_SLAM -> {
                val target = if (style == AutoDjStyle.IMPACT) 5_500L else 4_500L
                clampSafe(target, 2_000L, 7_000L)
            }
        }
    }

    /**
     * Finds a structural post-chorus / long-outro exit endpoint on Track A so Auto DJ exits at the
     * musical conclusion of the last chorus/drop instead of waiting for the final dead seconds.
     * Never cuts into the final singing phrase (`>= lastVocalEndMs + 4 s`) or before 65% of the track.
     */
    private fun findStructuralExitEndMs(
        outgoing: TrackWindowAnalysis,
        outgoingDurationMs: Long,
        naturalOutEndMs: Long,
        style: AutoDjStyle,
    ): Long? {
        val curve = outgoing.energyCurve
        if (curve.size < 30) return null // Require >= 15 s analyzed tail
        val minAllowedEndMs =
            max(
                (outgoingDurationMs * 0.65).roundToLong(),
                (outgoing.lastVocalEndMs ?: 0L) + 4_000L,
            )
        if (minAllowedEndMs >= naturalOutEndMs - 4_000L) return null

        val sorted = IntArray(curve.size) { curve[it].toInt() and 0xFF }.apply { sort() }
        val p80 = sorted[(sorted.size * 4) / 5] / 255f
        if (p80 < 0.25f) return null

        // Case A: Post-vocal outro (final chorus already finished well before track end).
        val lastVocal = outgoing.lastVocalEndMs
        val postVocalOutroMinMs = if (style == AutoDjStyle.IMPACT) 11_000L else 18_000L
        val postVocalTailRoomMs = if (style == AutoDjStyle.IMPACT) 8_000L else 12_000L
        if (lastVocal != null && naturalOutEndMs - lastVocal >= postVocalOutroMinMs) {
            val tailMean = meanEnergyRange(outgoing, lastVocal + 2_000L, naturalOutEndMs)
            // In IMPACT, always exit early on long instrumental outros; in DYNAMIC require a gentle energy dip.
            if (style == AutoDjStyle.IMPACT || tailMean <= p80 * 0.90f) {
                return (lastVocal + postVocalTailRoomMs).coerceIn(minAllowedEndMs, naturalOutEndMs)
            }
        }

        // Case B: Distinct post-drop energy step-down (energy falls >= 16-22% and stays lower for >= 4-6 s).
        val stepDownThreshold = if (style == AutoDjStyle.IMPACT) p80 * 0.84f else p80 * 0.78f
        val sustainFrames = if (style == AutoDjStyle.IMPACT) 8 else 10 // 4-5 s @ 500 ms
        val windowFrames = curve.size
        var peakSeen = false
        for (i in 0 until windowFrames - sustainFrames) {
            val e = (curve[i].toInt() and 0xFF) / 255f
            if (e >= p80 * 0.88f) {
                peakSeen = true
                continue
            }
            if (!peakSeen) continue
            if (e < stepDownThreshold) {
                var sustained = true
                for (k in 1 until sustainFrames) {
                    if ((curve[i + k].toInt() and 0xFF) / 255f > stepDownThreshold + 0.06f) {
                        sustained = false
                        break
                    }
                }
                if (sustained) {
                    val dropOffMs = outgoing.curveStartMs + i * outgoing.curveStepMs
                    val allowAfterDrop = if (style == AutoDjStyle.IMPACT) 8_000L else 13_000L
                    val candidate = dropOffMs + allowAfterDrop
                    if (candidate in minAllowedEndMs..(naturalOutEndMs - 4_000L)) {
                        return candidate
                    }
                }
            }
        }
        return null
    }

    /**
     * Computes a drop-aligned incoming cue timestamp using `incoming.inFullDropMs` so B's full beat
     * or drop lands right on the transition's Beat 1 commit point rather than starting in a long
     * beatless intro.
     */
    private fun computeDropAlignedInCueMs(
        incoming: TrackWindowAnalysis,
        safeInCueMs: Long,
        maxInCueMs: Long,
        inFirstVocalMs: Long?,
        mixMs: Long,
        archetype: TransitionArchetype,
        style: AutoDjStyle,
        beatPeriodMs: Double?,
    ): Long? {
        if (style == AutoDjStyle.SMOOTH) return null
        val dropMs = incoming.inFullDropMs ?: return null
        if (dropMs <= safeInCueMs + 4_500L || dropMs > maxInCueMs + 10_000L) return null

        val preDropEnergy = meanEnergyRange(incoming, safeInCueMs, (dropMs - 1_000L).coerceAtLeast(safeInCueMs + 500L))
        val dropEnergy = meanEnergyRange(incoming, dropMs, dropMs + 4_000L)
        val hasWeakIntro = dropEnergy > 0.15f && preDropEnergy < dropEnergy * 0.72f
        val introLongerThanMix = dropMs - safeInCueMs > (mixMs * 0.80f).roundToLong()

        val shouldCueAhead =
            when (style) {
                AutoDjStyle.IMPACT -> hasWeakIntro || introLongerThanMix || dropMs >= 10_000L
                AutoDjStyle.DYNAMIC -> (hasWeakIntro && dropMs >= 8_000L) || introLongerThanMix
                AutoDjStyle.SMOOTH -> false
            }
        if (!shouldCueAhead) return null

        // Place inStartMs so that `dropMs` arrives right around commitProgress (typically 4–8 bars after cue).
        val desiredLeadMs =
            when (archetype) {
                TransitionArchetype.FILTER_DROP_SLAM -> (mixMs * 0.50f).roundToLong()
                TransitionArchetype.PHRASE_DROP_SWAP -> {
                    val barMs = beatPeriodMs?.let { (it * 4.0).roundToLong() } ?: 2_000L
                    val maxLeadMs = (mixMs * 0.68f).roundToLong().coerceAtLeast(1_500L)
                    (4L * barMs).coerceIn(min(4_000L, maxLeadMs), maxLeadMs)
                }
                else -> (mixMs * 0.58f).roundToLong()
            }
        val safeMaxCueMs = max(safeInCueMs, maxInCueMs)
        var candidate = (dropMs - desiredLeadMs).coerceIn(safeInCueMs, safeMaxCueMs)

        // Never jump past meaningful early vocals in DYNAMIC (preserve the first verse!);
        // in IMPACT allow jumping up to 1.5 s before vocals if vocals start near the drop.
        if (inFirstVocalMs != null && candidate > inFirstVocalMs - 1_000L) {
            if (style == AutoDjStyle.DYNAMIC || inFirstVocalMs < dropMs - 3_000L) {
                candidate = (inFirstVocalMs - 1_500L).coerceIn(safeInCueMs, safeMaxCueMs)
            }
        }

        return if (candidate >= safeInCueMs + 1_500L) candidate else null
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

        if (archetype == TransitionArchetype.LONG_CLUB_BLEND || archetype == TransitionArchetype.AMBIENT_HARMONIC_MORPH) {
            val instStart = outLastVocalEndMs + VOCAL_SAFETY_GAP_MS
            if (instStart + mixMs <= effectiveOutEndMs + 1_500L) {
                return max(defaultStart, instStart)
            }
        }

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
     * (at least 20% of the tail's 75th-percentile energy), trimming dead fade-out tails of >= 2.0 s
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
        val ratio = if (outgoing.naturalFadeSlopeDb <= -1.1f) 0.32f else 0.20f
        val threshold = (p75 * ratio).roundToInt().coerceAtLeast(12)
        var lastActiveIdx = curve.lastIndex
        while (lastActiveIdx > 0 && (curve[lastActiveIdx].toInt() and 0xFF) < threshold) {
            lastActiveIdx--
        }
        val silentTailFrames = curve.lastIndex - lastActiveIdx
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

    private fun meanEnergyRange(analysis: TrackWindowAnalysis, startMs: Long, endMs: Long): Float {
        if (analysis.energyCurve.isEmpty() || endMs <= startMs) return 0.5f
        var sum = 0f
        var count = 0
        var t = startMs
        val step = analysis.curveStepMs.coerceAtLeast(250L)
        while (t <= endMs) {
            sum += analysis.energyAt(t)
            count++
            t += step
        }
        return if (count == 0) 0.5f else sum / count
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

    /**
     * Estimates musical phrase boundaries (4-bar = 16 beats or 8-bar = 32 beats) from structural
     * energy shifts and vocal/drop landmarks, snapping [targetSec] to the nearest phrase boundary
     * within `±2 bars` before falling back to a standard 4-beat bar downbeat.
     */
    internal fun snapToPhraseOrBar(
        grid: BeatGrid,
        targetSec: Double,
        analysis: TrackWindowAnalysis?,
        minSec: Double,
        maxSec: Double,
        preferEightBars: Boolean,
    ): Double {
        val barSnap = snapToBarOrBeat(grid, targetSec).coerceIn(minSec, maxSec.coerceAtLeast(minSec))
        val downbeatOffset = grid.downbeat.takeIf { it in grid.beatsSec.indices } ?: return barSnap
        val phraseBeats = if (preferEightBars && grid.beatsSec.size >= 48) 32 else 16
        if (grid.beatsSec.size < phraseBeats + 4) return barSnap

        // Estimate best phrase phase among downbeats using structural landmarks + energy novelty.
        val numPhases = phraseBeats / 4
        val phaseScores = DoubleArray(numPhases)
        val anchorMs = analysis?.inFullDropMs ?: analysis?.inVocalEntryMs ?: analysis?.lastVocalEndMs

        var barIdx = 0
        var i = downbeatOffset
        while (i < grid.beatsSec.size) {
            val tSec = grid.beatsSec[i]
            val phase = barIdx % numPhases
            if (analysis != null && analysis.energyCurve.isNotEmpty()) {
                val tMs = (tSec * 1_000.0).roundToLong()
                val eBefore = analysis.energyAt(tMs - 1_000L)
                val eAfter = analysis.energyAt(tMs + 1_000L)
                val pBefore = analysis.percussiveRatioAt(tMs - 1_000L)
                val pAfter = analysis.percussiveRatioAt(tMs + 1_000L)
                phaseScores[phase] += abs(eAfter - eBefore) + 0.6 * abs(pAfter - pBefore)
            }
            if (anchorMs != null && abs(tSec * 1_000.0 - anchorMs) <= 450.0) {
                phaseScores[phase] += 1.5
            }
            barIdx++
            i += 4
        }

        val bestPhase = phaseScores.indices.maxByOrNull { phaseScores[it] } ?: return barSnap
        val avgScore = phaseScores.average()
        if (phaseScores[bestPhase] <= avgScore + 0.08) return barSnap

        // Pick nearest phrase boundary within ±2 bars of targetSec and inside [minSec, maxSec].
        val maxDeviationSec = grid.periodSec * 8.0
        var bestPhraseSec = barSnap
        var bestDist = Double.MAX_VALUE
        barIdx = 0
        i = downbeatOffset
        while (i < grid.beatsSec.size) {
            if (barIdx % numPhases == bestPhase) {
                val t = grid.beatsSec[i]
                if (t in minSec..maxSec) {
                    val d = abs(t - targetSec)
                    if (d < bestDist && d <= maxDeviationSec) {
                        bestDist = d
                        bestPhraseSec = t
                    }
                }
            }
            barIdx++
            i += 4
        }
        return bestPhraseSec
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
