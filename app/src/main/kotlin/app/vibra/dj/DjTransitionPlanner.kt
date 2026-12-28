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

    fun plan(
        outgoingDurationMs: Long,
        incomingDurationMs: Long?,
        requestedDurationMs: Long,
        outgoing: TrackWindowAnalysis?,
        incoming: TrackWindowAnalysis?,
        style: AutoDjStyle = AutoDjStyle.DEFAULT,
    ): DjTransitionPlan? {
        if (outgoingDurationMs <= MIN_DJ_DURATION_MS + END_GUARD_MS * 2) return null

        val outGrid = outgoing?.beatGrid
        val inGrid = incoming?.beatGrid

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

        // Select the optimal musical archetype (style-aware).
        val archetype =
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
                hasRichContext = hasRichContext,
                hasVocalsNearTransition = (outLastVocalEndMs != null && outInstOutroMs < 16_000L) ||
                    (inFirstVocalMs != null && inInstIntroMs < 14_000L),
            )

        // When LONG_CLUB_BLEND or AMBIENT_HARMONIC_MORPH rides a genuine long instrumental outro,
        // use the full natural outro room UNLESS we intentionally bypassed a studio fade-out via an
        // early structural exit (which must stay ahead of the fade-out tail).
        val plannedOutEndMs =
            if (!rawStudioFade &&
                (archetype == TransitionArchetype.LONG_CLUB_BLEND || archetype == TransitionArchetype.AMBIENT_HARMONIC_MORPH)
            ) {
                naturalOutEndMs
            } else {
                effectiveOutEndMs
            }
        val finalStructuralExitUsed = plannedOutEndMs < naturalOutEndMs - 2_000L

        // Beat-synced dub echo delay: dotted-8th (0.75x beat) for PHRASE_DROP_SWAP/IMPACT, 0.5x or 1.0x otherwise.
        val echoDelayMs =
            when {
                beatPeriodMs == null -> 375f
                archetype == TransitionArchetype.PHRASE_DROP_SWAP || style == AutoDjStyle.IMPACT ->
                    (beatPeriodMs * 0.75).toFloat().coerceIn(180f, 650f)
                beatPeriodMs > 550.0 -> (beatPeriodMs * 0.5).toFloat().coerceIn(180f, 650f)
                else -> beatPeriodMs.toFloat().coerceIn(180f, 650f)
            }

        val baseTargetMs = requestedDurationMs.coerceIn(MIN_DJ_DURATION_MS, MAX_DJ_DURATION_MS)
        val rawMixMs =
            computeArchetypeDurationMs(
                archetype = archetype,
                style = style,
                requestedDurationMs = baseTargetMs,
                outInstOutroMs = if (plannedOutEndMs == naturalOutEndMs) naturalOutInstOutroMs else outInstOutroMs,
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
        var dropAlignedCue = false

        // Compute drop-aligned incoming cue target (if style permits and incoming has a clear inFullDropMs).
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
        val desiredInCueMs =
            if (dropCueProposal != null) {
                dropAlignedCue = true
                dropCueProposal
            } else {
                safeInCueMs
            }

        if (beatMatched && outGrid != null && inGrid != null && beatPeriodMs != null) {
            // Quantize mix length to musical bars (multiples of 4 beats, up to 96 beats for 50 s club blends).
            val minBeats =
                when (archetype) {
                    TransitionArchetype.LONG_CLUB_BLEND -> if (style == AutoDjStyle.SMOOTH) 32 else 24
                    TransitionArchetype.PHRASE_DROP_SWAP -> 16
                    else -> 8
                }
            val maxBeats =
                when (archetype) {
                    TransitionArchetype.LONG_CLUB_BLEND,
                    TransitionArchetype.AMBIENT_HARMONIC_MORPH,
                    -> 96
                    TransitionArchetype.NATURAL_FADEOUT_BRIDGE -> 64
                    TransitionArchetype.PHRASE_DROP_SWAP -> 40
                    TransitionArchetype.VOCAL_HANDOFF_POCKET -> 32
                    TransitionArchetype.FILTER_DROP_SLAM -> 16
                }
            val rawBeats = (mixMs / beatPeriodMs).roundToInt()
            val barBeats = ((rawBeats + 2) / 4 * 4).coerceIn(minBeats, maxBeats)
            mixMs = (barBeats * beatPeriodMs).roundToLong().coerceIn(MIN_DJ_DURATION_MS, MAX_DJ_DURATION_MS)

            // Snap incoming cue to a phrase/downbeat (Beat 1) after desiredInCueMs, never snapping
            // past early vocals when computeDropAlignedInCueMs clamped to preserve the first verse.
            val inSnapMaxMs =
                if (inFirstVocalMs != null &&
                    (style == AutoDjStyle.DYNAMIC || inFirstVocalMs < (inFullDropMs ?: Long.MAX_VALUE) - 3_000L)
                ) {
                    min(maxInCueMs, (inFirstVocalMs - 500L).coerceAtLeast(safeInCueMs))
                } else {
                    maxInCueMs
                }
            val inStartSec =
                if (hasRichContext && dropAlignedCue) {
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
            inStartMs = (inStartSec * 1000.0).roundToLong().coerceIn(0L, inSnapMaxMs)

            // Compute vocal-safe outgoing start point so B's vocal never overlaps A's vocal.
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

            // Clamp mixMs against natural end (outro loop extension is evaluated immediately below).
            val availableRoomMs = outgoingDurationMs - END_GUARD_MS - outStartMs
            if (mixMs > availableRoomMs) {
                mixMs = availableRoomMs
            }
        } else {
            inStartMs = desiredInCueMs
            mixMs = mixMs.coerceAtMost(plannedOutEndMs.coerceAtLeast(MIN_DJ_DURATION_MS))
                .coerceAtMost(outgoingDurationMs - END_GUARD_MS)
            outStartMs =
                computeVocalSafeOutStartMs(
                    effectiveOutEndMs = plannedOutEndMs,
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
                mixMs = mixMs.coerceAtMost(outgoingDurationMs - END_GUARD_MS - outStartMs)
                if (mixMs < MIN_DJ_DURATION_MS) return null
            }
        }

        // Automatic Beat-Synced Outro Loop (DYNAMIC / IMPACT):
        // When A has a short instrumental outro (< 8.5 s) or ends abruptly while a club/drop-swap mix
        // wants more build room, lock the last clean instrumental bar (4 beats or 2 beats) and ride it
        // through the HPF sweep + echo-out so A never cuts off prematurely!
        var useOutroLoop = false
        var outroLoopStartProgress = 1.0f
        var outroLoopLengthMs = 0f
        if (style != AutoDjStyle.SMOOTH &&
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
                val shortOutro = naturalOutInstOutroMs in (candidateLoopMs.roundToLong() + 400L)..8_500L
                val tightRoom = naturalRoomFromOutStart < rawMixMs - 1_200L && naturalOutInstOutroMs >= candidateLoopMs.roundToLong() + 400L
                if (shortOutro || tightRoom) {
                    // Ensure at least 1 clean instrumental bar plays inside the mix BEFORE locking the loop,
                    // and never capture singing vocals!
                    val cleanInstReadyAbsMs =
                        max(
                            outStartMs + candidateLoopMs.roundToLong() + 300L,
                            (outLastVocalEndMs ?: outStartMs) + VOCAL_SAFETY_GAP_MS + candidateLoopMs.roundToLong(),
                        )
                    // Loop must lock BEFORE the natural audio runs dry so capture is 100% full-energy audio.
                    if (cleanInstReadyAbsMs < naturalOutEndMs - 350L) {
                        val loopRideMs = (candidateLoopMs * 2.0).roundToLong().coerceAtMost(MAX_OUTRO_LOOP_EXTEND_MS)
                        val desiredExtendedMix = max(rawMixMs, (cleanInstReadyAbsMs - outStartMs) + loopRideMs)
                        val extendedMix =
                            min(
                                desiredExtendedMix.coerceIn(8_000L, 20_000L),
                                naturalRoomFromOutStart + MAX_OUTRO_LOOP_EXTEND_MS,
                            )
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

        // Align commitProgress to incoming track's real full drop (`inFullDropMs`) when it lands inside the mix!
        val dropRelProgress =
            inFullDropMs
                ?.let { (it - inStartMs).toFloat() / mixMs.toFloat() }
                ?.takeIf { it in 0.38f..0.76f }

        var commitProgress =
            when (archetype) {
                TransitionArchetype.LONG_CLUB_BLEND -> dropRelProgress?.coerceIn(0.45f, 0.68f) ?: 0.58f
                TransitionArchetype.PHRASE_DROP_SWAP -> dropRelProgress?.coerceIn(0.48f, 0.72f) ?: 0.62f
                TransitionArchetype.AMBIENT_HARMONIC_MORPH -> 0.55f
                TransitionArchetype.NATURAL_FADEOUT_BRIDGE -> 0.55f
                TransitionArchetype.VOCAL_HANDOFF_POCKET -> vocalSwapProgress.coerceIn(0.45f, 0.68f)
                TransitionArchetype.FILTER_DROP_SLAM -> dropRelProgress?.coerceIn(0.44f, 0.60f) ?: 0.50f
            }

        // If outro loop is active, ensure commit happens AFTER loop lock (so the loop rides the build-up)
        // AND BEFORE outgoingPlayer reaches natural EOF (so activeDeck never enters STATE_ENDED mid-mix).
        if (useOutroLoop) {
            val safeNaturalCommitMs = (outgoingDurationMs - END_GUARD_MS - outStartMs - 400L).coerceAtLeast(1_000L)
            val maxSafeCommit = (safeNaturalCommitMs.toFloat() / mixMs.toFloat()).coerceIn(0.35f, 0.84f)
            val minCommitAfterLoop = (outroLoopStartProgress + 0.05f).coerceAtMost(maxSafeCommit)
            commitProgress = commitProgress.coerceIn(minCommitAfterLoop, maxSafeCommit)
        }

        val outgoingHasEarlyVocals =
            (outgoing?.meanVocalProb(outStartMs, outStartMs + (mixMs * vocalSwapProgress).toLong()) ?: 0f) >= 0.35f ||
                (finalOutVocalEndRel != null && finalOutVocalEndRel > 500L)
        val incomingHasLateVocals =
            (incoming?.meanVocalProb(inStartMs + (mixMs * vocalSwapProgress).toLong(), inStartMs + mixMs) ?: 0f) >= 0.35f ||
                (finalInVocalStartRel != null && finalInVocalStartRel < mixMs - 500L)

        val useEchoOut =
            archetype == TransitionArchetype.FILTER_DROP_SLAM ||
                archetype == TransitionArchetype.PHRASE_DROP_SWAP ||
                (archetype == TransitionArchetype.LONG_CLUB_BLEND && !isNaturalFade) ||
                (archetype == TransitionArchetype.VOCAL_HANDOFF_POCKET && !isNaturalFade)

        // Vinyl Brake / Tape Stop on FREE_TEMPO / dissonant FILTER_DROP_SLAM (DYNAMIC & IMPACT).
        val largeBpmJump = tempoDelta >= 0.14 || (outGrid != null && inGrid != null && tempoRegime == TempoRegime.FREE_TEMPO)
        val useVinylBrake =
            archetype == TransitionArchetype.FILTER_DROP_SLAM &&
                !isNaturalFade &&
                !outgoingHasEarlyVocals &&
                (style == AutoDjStyle.IMPACT || (style == AutoDjStyle.DYNAMIC && largeBpmJump && combinedPerc >= 0.36f))
        val brakeTargetMs = if (style == AutoDjStyle.IMPACT) 620f else 520f
        val brakeSpan = (brakeTargetMs / mixMs.toFloat()).coerceIn(0.10f, 0.22f)
        val vinylBrakeEndProgress = if (useVinylBrake) (commitProgress + 0.02f).coerceAtMost(0.95f) else 1.0f
        val vinylBrakeStartProgress = if (useVinylBrake) (vinylBrakeEndProgress - brakeSpan).coerceAtLeast(0.15f) else 1.0f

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
            style = style,
            useOutroLoop = useOutroLoop,
            outroLoopStartProgress = outroLoopStartProgress,
            outroLoopLengthMs = outroLoopLengthMs,
            useVinylBrake = useVinylBrake,
            vinylBrakeStartProgress = vinylBrakeStartProgress,
            vinylBrakeEndProgress = vinylBrakeEndProgress,
            dropAlignedCue = dropAlignedCue,
            structuralExitUsed = finalStructuralExitUsed,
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
        val outLow: Float
        val inLow: Float
        if (isSmooth) {
            val bassSwap = smoothstep(0.42f, 0.54f, p)
            outLow = 1f - bassSwap
            inLow = bassSwap
        } else {
            // Club Punch: A cuts bass slightly before swapCenter, creating a crisp 1-beat sub tension pocket,
            // then B's bass drops in decisively right on swapCenter!
            outLow = 1f - smoothstep((swapCenter - 0.11f).coerceAtLeast(0.25f), (swapCenter - 0.03f).coerceAtLeast(0.30f), p)
            inLow = smoothstep((swapCenter - 0.015f).coerceAtLeast(0.30f), (swapCenter + 0.025f).coerceAtMost(0.75f), p)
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
        val outLow = 1f - smoothstep((drop - 0.16f).coerceAtLeast(0.12f), (drop - 0.05f).coerceAtLeast(0.18f), p)
        val inLow = smoothstep((drop - 0.015f).coerceAtLeast(0.20f), (drop + 0.015f).coerceAtMost(0.95f), p)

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
        val lowSwap = smoothstep(0.22f, 0.78f, p)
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
        // Vocal Clarity Rule (all styles):
        // - Active lead vocal ALWAYS stays at 0.0 dB (midGain = 1.0, midVocalPocketDb = 0.0).
        // - While A's vocal finishes (p < swap), B enters rhythm/sides with Mid pocket (-5 dB).
        // - At `vocalSwapProgress`, A hands off cleanly to B (0 dB untouched).
        // - In DYNAMIC / IMPACT: Wordplay / Vocal-to-Drop handoff catches A's final syllable with
        //   an audible beat-synced echo-out + tighter club bass swap + resonant LPF exit!
        val isSmooth = plan.style == AutoDjStyle.SMOOTH
        val isImpact = plan.style == AutoDjStyle.IMPACT
        val swap = plan.vocalSwapProgress.coerceIn(0.32f, 0.68f)

        val outLow: Float
        val inLow: Float
        if (isSmooth) {
            val bassSwap = smoothstep((swap - 0.06f).coerceAtLeast(0.15f), (swap + 0.06f).coerceAtMost(0.85f), p)
            outLow = 1f - bassSwap
            inLow = bassSwap
        } else {
            // Punchy handoff: A releases bass just before swap so B's rhythm lands firmly on the handoff beat.
            outLow = 1f - smoothstep((swap - 0.08f).coerceAtLeast(0.15f), (swap - 0.01f).coerceAtLeast(0.20f), p)
            inLow = smoothstep((swap - 0.01f).coerceAtLeast(0.20f), (swap + 0.03f).coerceAtMost(0.88f), p)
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

        val outParams =
            DjDeckDspProcessor.Params(
                mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL,
                normalizationGain = outNorm,
                dryFader = outDryFader,
                lowGain = 1f - smoothstep(slam - 0.14f, slam - 0.02f, p),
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

        // 3. Long beat-matched instrumental outro + intro with good percussion -> LONG_CLUB_BLEND (14–50 s)!
        if (tempoRegime != TempoRegime.FREE_TEMPO && longInstrumentalSpace && combinedPerc >= 0.30f && harmonicScore >= 0.40f) {
            return TransitionArchetype.LONG_CLUB_BLEND
        }

        // 4. Low-percussion / ambient / melodic harmonic tracks with generous space -> AMBIENT_HARMONIC_MORPH (12–50 s)!
        if (veryLongSpace && combinedPerc < 0.34f && harmonicScore >= 0.50f) {
            return TransitionArchetype.AMBIENT_HARMONIC_MORPH
        }

        // 5. High-impact PHRASE_DROP_SWAP for DYNAMIC & IMPACT on beat-matched rhythmic tracks.
        if (style != AutoDjStyle.SMOOTH &&
            tempoRegime != TempoRegime.FREE_TEMPO &&
            combinedPerc >= 0.32f &&
            harmonicScore >= 0.34f
        ) {
            val hasDropAnchor = inFullDropMs != null && outInstOutroMs >= 3_500L
            val hasMediumSpace = outInstOutroMs >= 5_500L || inInstIntroMs >= 5_500L
            val impactLoopReady = style == AutoDjStyle.IMPACT && outInstOutroMs >= 2_500L && (inInstIntroMs >= 3_000L || inFullDropMs != null)
            if (hasDropAnchor || hasMediumSpace || impactLoopReady) {
                return TransitionArchetype.PHRASE_DROP_SWAP
            }
        }

        // 6. BPM mismatch (> 12% FREE_TEMPO) OR severe harmonic clash -> FILTER_DROP_SLAM (Echo Freeze + optional Vinyl Brake)!
        //    In IMPACT, ANY non-ambient FREE_TEMPO jump gets a decisive slam instead of an off-beat crossfade;
        //    in DYNAMIC, clear BPM jumps (>= 14%) with rhythm also slam cleanly!
        if (tempoRegime == TempoRegime.FREE_TEMPO &&
            (
                harmonicScore < 0.42f ||
                    (style == AutoDjStyle.IMPACT && combinedPerc >= 0.30f) ||
                    (style == AutoDjStyle.DYNAMIC && tempoDelta >= 0.14 && combinedPerc >= 0.36f) ||
                    (!veryLongSpace && combinedPerc >= 0.45f && !hasVocalsNearTransition)
                )
        ) {
            return TransitionArchetype.FILTER_DROP_SLAM
        }
        if (harmonicScore < 0.32f && combinedPerc >= 0.40f && !hasVocalsNearTransition) {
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
        val threshold = (p75 * 0.20f).roundToInt().coerceAtLeast(12)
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
