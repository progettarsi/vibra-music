/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj

import app.vibra.dj.analysis.BeatGrid
import app.vibra.dj.dsp.DjDeckDspProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToLong

class DjTransitionSimulationTest {
    private fun syntheticGrid(
        bpm: Double,
        startSec: Double,
        beatCount: Int = 60,
        downbeat: Int = 0,
        confidence: Double = 0.85,
        jitterMs: Double = 2.0,
    ): BeatGrid {
        val period = 60.0 / bpm
        val beats = DoubleArray(beatCount) { startSec + it * period }
        return BeatGrid(
            bpm = bpm,
            firstBeatSec = startSec,
            beatsSec = beats,
            gridJitterMs = jitterMs,
            confidence = confidence,
            downbeat = downbeat,
        )
    }

    private fun constantCurve(size: Int, value: Float): ByteArray =
        ByteArray(size) { (value.coerceIn(0f, 1f) * 255f).toInt().toByte() }

    private fun curveFromRanges(
        size: Int,
        curveStartMs: Long,
        stepMs: Long = 500L,
        baseValue: Float = 0.05f,
        ranges: List<Triple<Long, Long, Float>>,
    ): ByteArray =
        ByteArray(size) { idx ->
            val t = curveStartMs + idx * stepMs
            val v = ranges.lastOrNull { (start, end, _) -> t in start until end }?.third ?: baseValue
            (v.coerceIn(0f, 1f) * 255f).toInt().toByte()
        }

    // -------------------------------------------------------------------------
    // P0-2: Full Vocal Curve Analysis
    // -------------------------------------------------------------------------

    @Test
    fun `VocalCurveAnalyzer detects segments, trailing ad-lib, and inter-phrase pockets`() {
        // Window: 140 s .. 180 s (80 bins @ 500 ms)
        // Chorus vocals: 140..160 s (v=0.86)
        // Clean instrumental pocket: 160..170 s (v=0.06)
        // Short soft trailing ad-lib: 170..171.5 s (v=0.56)
        // Clean tail: 171.5..180 s (v=0.05)
        val vocalCurve =
            curveFromRanges(
                size = 80,
                curveStartMs = 140_000L,
                ranges = listOf(
                    Triple(140_000L, 160_000L, 0.86f),
                    Triple(170_000L, 171_500L, 0.56f),
                ),
            )
        val analysis =
            TrackWindowAnalysis(
                beatGrid = syntheticGrid(bpm = 122.0, startSec = 140.0, beatCount = 80),
                lastVocalEndMs = 171_500L,
                vocalCurve = vocalCurve,
                energyCurve = constantCurve(80, 0.78f),
                percCurve = constantCurve(80, 0.62f),
                curveStartMs = 140_000L,
            )

        val profile = VocalCurveAnalyzer.analyze(analysis, 140_000L, 180_000L)
        assertTrue(profile.hasCurveData)
        assertEquals("Expected 2 vocal segments (chorus + ad-lib)", 2, profile.segments.size)
        assertFalse("Main chorus must not be classified as ad-lib", profile.segments[0].isAdLib)
        assertTrue("Short soft trailing phrase must be classified as ad-lib", profile.segments[1].isAdLib)
        assertEquals("Lead vocal end should track main chorus end", 160_000L, profile.leadVocalEndMs)
        assertTrue("Expected at least 2 instrumental pockets (10 s gap + 8.5 s tail)", profile.pockets.size >= 2)
        assertTrue("Expected 10 s inter-phrase pocket", profile.pockets.any { it.durationMs >= 9_500L && it.startMs == 160_000L })
    }

    @Test
    fun `VocalCurveAnalyzer computes optimal swap inside breath pocket and rewards call-and-response`() {
        // Outgoing A sings 165..169.5 s then stops; Incoming B is instrumental 0..5.5 s then sings 5.5..15 s.
        // Over a 10 s mix starting at out=165 s, in=0 s: A finishes at p=0.45, B starts at p=0.55 -> clean 1 s breath!
        val outAnalysis =
            TrackWindowAnalysis(
                beatGrid = null,
                lastVocalEndMs = 169_500L,
                vocalCurve = curveFromRanges(40, 160_000L, ranges = listOf(Triple(160_000L, 169_500L, 0.85f))),
                energyCurve = constantCurve(40, 0.75f),
                percCurve = constantCurve(40, 0.55f),
                curveStartMs = 160_000L,
            )
        val inAnalysis =
            TrackWindowAnalysis(
                beatGrid = null,
                inVocalEntryMs = 5_500L,
                vocalCurve = curveFromRanges(40, 0L, ranges = listOf(Triple(5_500L, 20_000L, 0.85f))),
                energyCurve = constantCurve(40, 0.75f),
                percCurve = constantCurve(40, 0.55f),
                curveStartMs = 0L,
            )

        val outProf = VocalCurveAnalyzer.analyze(outAnalysis, 160_000L, 180_000L)
        val inProf = VocalCurveAnalyzer.analyze(inAnalysis, 0L, 20_000L)
        val report =
            VocalCurveAnalyzer.evaluateOverlap(
                outgoing = outAnalysis,
                incoming = inAnalysis,
                outProfile = outProf,
                inProfile = inProf,
                outStartMs = 165_000L,
                inStartMs = 0L,
                mixDurationMs = 10_000L,
                outSpeed = 1.0f,
                inSpeed = 1.0f,
                commitProgress = 0.50f,
                archetype = TransitionArchetype.VOCAL_HANDOFF_POCKET,
                useOutroLoop = false,
                outroLoopStartProgress = 1.0f,
                outroLoopLengthMs = 0f,
            )

        assertEquals("Expected 0 ms curve vocal overlap", 0L, report.overlapMs)
        assertTrue("Expected optimalSwapProgress inside 0.42..0.58, got ${report.optimalSwapProgress}", report.optimalSwapProgress in 0.42f..0.58f)
        assertTrue("Expected strong call-and-response score (got ${report.callAndResponseScore})", report.callAndResponseScore >= 0.85f)
        assertTrue(report.outgoingHasEarlyVocals)
        assertTrue(report.incomingHasLateVocals)
    }

    @Test
    fun `planner leverages vocal pocket before trailing ad-lib to avoid vocal clash`() {
        val outGrid = syntheticGrid(bpm = 120.0, startSec = 140.0, beatCount = 80)
        val inGrid = syntheticGrid(bpm = 120.0, startSec = 0.0, beatCount = 80)
        // A has chorus ending at 160 s, 12 s clean pocket (160..172 s), then trailing vocal ad-lib at 172..173.5 s,
        // and only 6 s left to 180 s.
        val outVocal =
            curveFromRanges(
                size = 80,
                curveStartMs = 140_000L,
                ranges = listOf(
                    Triple(140_000L, 160_000L, 0.88f),
                    Triple(172_000L, 173_500L, 0.58f),
                ),
            )
        val outAnalysis =
            TrackWindowAnalysis(
                beatGrid = outGrid,
                lastVocalEndMs = 173_500L,
                camelotKey = 7,
                keyConfidence = 0.82f,
                energyCurve = constantCurve(80, 0.78f),
                vocalCurve = outVocal,
                percCurve = constantCurve(80, 0.55f),
                curveStartMs = 140_000L,
            )
        // B starts singing early at 4 s.
        val inAnalysis =
            TrackWindowAnalysis(
                beatGrid = inGrid,
                firstAudibleMs = 0L,
                inVocalEntryMs = 4_000L,
                camelotKey = 7,
                keyConfidence = 0.82f,
                energyCurve = constantCurve(80, 0.78f),
                vocalCurve = curveFromRanges(80, 0L, ranges = listOf(Triple(4_000L, 40_000L, 0.86f))),
                percCurve = constantCurve(80, 0.55f),
                curveStartMs = 0L,
            )

        val plan = DjTransitionPlanner.plan(180_000L, 190_000L, 8_000L, outAnalysis, inAnalysis, AutoDjStyle.DYNAMIC)!!
        assertEquals("Full vocal-curve simulation must eliminate vocal clash", 0L, plan.vocalOverlapMs)
        assertTrue("Expected multiple candidates evaluated (got ${plan.candidatesEvaluated})", plan.candidatesEvaluated >= 8)
        assertTrue("Expected high simulation score (got ${plan.simulationScore})", plan.simulationScore >= 0.75f)
    }

    // -------------------------------------------------------------------------
    // P0-3: Reliability & Intelligent Fallback
    // -------------------------------------------------------------------------

    @Test
    fun `impossible live classical or jazz pair downgrades to NATURAL_CLEAN_FADE with zero club FX`() {
        // High grid jitter (24 ms), low beat confidence (0.20), low percussion (0.16), dissonant key (8B vs 2B), large BPM gap
        val classicalOut =
            TrackWindowAnalysis(
                beatGrid = syntheticGrid(bpm = 74.0, startSec = 150.0, beatCount = 36, confidence = 0.20, jitterMs = 24.0),
                lastVocalEndMs = 172_000L,
                camelotKey = 19, // 8B
                keyConfidence = 0.75f,
                energyCurve = constantCurve(60, 0.55f),
                vocalCurve = constantCurve(60, 0.10f),
                percCurve = constantCurve(60, 0.16f),
                curveStartMs = 150_000L,
            )
        val jazzIn =
            TrackWindowAnalysis(
                beatGrid = syntheticGrid(bpm = 112.0, startSec = 0.0, beatCount = 40, confidence = 0.22, jitterMs = 21.0),
                firstAudibleMs = 0L,
                inVocalEntryMs = 12_000L,
                camelotKey = 13, // 2B tritone clash
                keyConfidence = 0.75f,
                energyCurve = constantCurve(60, 0.58f),
                vocalCurve = constantCurve(60, 0.10f),
                percCurve = constantCurve(60, 0.18f),
                curveStartMs = 0L,
            )

        for (style in AutoDjStyle.entries) {
            val plan = DjTransitionPlanner.plan(180_000L, 195_000L, 12_000L, classicalOut, jazzIn, style)!!
            assertEquals("Expected NATURAL_CLEAN_FADE for classical/live rubato in $style", ReliabilityTier.NATURAL_CLEAN_FADE, plan.reliabilityTier)
            assertTrue("Expected low confidence score (< 0.30, got ${plan.confidenceScore})", plan.confidenceScore < 0.30f)
            assertFalse("Must never beat-match impossible live/classical transition", plan.beatMatched)
            assertEquals(TempoRegime.FREE_TEMPO, plan.tempoRegime)
            assertFalse("Must disable echo-out on NATURAL_CLEAN_FADE", plan.useEchoOut)
            assertFalse("Must disable outro loop on NATURAL_CLEAN_FADE", plan.useOutroLoop)
            assertFalse("Must disable vinyl brake on NATURAL_CLEAN_FADE", plan.useVinylBrake)
            assertTrue("Expected short clean fade <= 6 s (got ${plan.mixDurationMs} ms)", plan.mixDurationMs <= 6_000L)

            val (outMid, inMid) = DjTransitionPlanner.evaluateDspFrame(plan, 0.5f, 1f, 1f)
            assertEquals("Expected SVF_BYPASS on clean fade", DjDeckDspProcessor.Params.SVF_BYPASS, outMid.svfMode)
            assertEquals("Expected SVF_BYPASS on clean fade", DjDeckDspProcessor.Params.SVF_BYPASS, inMid.svfMode)
            assertEquals(0f, outMid.echoSendGain, 1e-6f)
        }
    }

    @Test
    fun `truncated incomplete window caps reliability to SHORT_CONTROLLED and prevents blind 40s blend`() {
        val outGrid = syntheticGrid(bpm = 124.0, startSec = 240.0, beatCount = 120)
        val inGrid = syntheticGrid(bpm = 124.0, startSec = 0.0, beatCount = 96)
        val truncatedOut =
            TrackWindowAnalysis(
                beatGrid = outGrid,
                lastVocalEndMs = 250_000L,
                camelotKey = 7,
                keyConfidence = 0.85f,
                energyCurve = constantCurve(120, 0.80f),
                vocalCurve = constantCurve(120, 0.05f),
                percCurve = constantCurve(120, 0.65f),
                curveStartMs = 240_000L,
                isCompleteWindow = false, // Truncated stream cache!
            )
        val completeIn =
            TrackWindowAnalysis(
                beatGrid = inGrid,
                inVocalEntryMs = 42_000L,
                camelotKey = 7,
                keyConfidence = 0.85f,
                energyCurve = constantCurve(90, 0.80f),
                vocalCurve = constantCurve(90, 0.05f),
                percCurve = constantCurve(90, 0.65f),
                curveStartMs = 0L,
                isCompleteWindow = true,
            )

        val plan = DjTransitionPlanner.plan(300_000L, 300_000L, 8_000L, truncatedOut, completeIn, AutoDjStyle.DYNAMIC)!!
        assertTrue(
            "Truncated window must cap tier to SHORT_CONTROLLED or lower (got ${plan.reliabilityTier})",
            plan.reliabilityTier.ordinal >= ReliabilityTier.SHORT_CONTROLLED.ordinal,
        )
        assertTrue("Truncated window must cap duration <= 12 s (got ${plan.mixDurationMs} ms)", plan.mixDurationMs <= 12_000L)
        assertTrue("Truncated window must not attempt LONG_CLUB_BLEND", plan.archetype != TransitionArchetype.LONG_CLUB_BLEND)
    }

    // -------------------------------------------------------------------------
    // P0-1: Candidate Simulation & Multi-Pair Automated Benchmark (120 pairs)
    // -------------------------------------------------------------------------

    @Test
    fun `simulation evaluates multiple candidates deterministically and prefers cleaner energy continuity`() {
        val outGrid = syntheticGrid(bpm = 124.0, startSec = 140.0, beatCount = 120)
        val inGrid = syntheticGrid(bpm = 124.0, startSec = 0.0, beatCount = 80)
        // Outgoing A has strong energy until 168 s, then a deep hollow dip (0.18) from 174..192 s before ending at 200 s.
        val outEnergy =
            curveFromRanges(
                size = 120,
                curveStartMs = 140_000L,
                baseValue = 0.82f,
                ranges = listOf(Triple(174_000L, 194_000L, 0.18f)),
            )
        val outAnalysis =
            TrackWindowAnalysis(
                beatGrid = outGrid,
                lastVocalEndMs = 160_000L,
                camelotKey = 7,
                keyConfidence = 0.85f,
                energyCurve = outEnergy,
                vocalCurve = curveFromRanges(120, 140_000L, ranges = listOf(Triple(140_000L, 160_000L, 0.85f))),
                percCurve = constantCurve(120, 0.65f),
                curveStartMs = 140_000L,
            )
        val inAnalysis =
            TrackWindowAnalysis(
                beatGrid = inGrid,
                firstAudibleMs = 0L,
                inVocalEntryMs = 18_000L,
                inFullDropMs = 12_000L,
                camelotKey = 8,
                keyConfidence = 0.85f,
                energyCurve = curveFromRanges(80, 0L, baseValue = 0.80f, ranges = listOf(Triple(0L, 12_000L, 0.45f))),
                vocalCurve = curveFromRanges(80, 0L, ranges = listOf(Triple(18_000L, 40_000L, 0.85f))),
                percCurve = constantCurve(80, 0.65f),
                curveStartMs = 0L,
            )

        val planA = DjTransitionPlanner.plan(200_000L, 210_000L, 8_000L, outAnalysis, inAnalysis, AutoDjStyle.DYNAMIC)!!
        val planB = DjTransitionPlanner.plan(200_000L, 210_000L, 8_000L, outAnalysis, inAnalysis, AutoDjStyle.DYNAMIC)!!

        assertEquals("Simulation must be 100% deterministic", planA, planB)
        assertTrue("Expected rich candidate exploration (>= 12, got ${planA.candidatesEvaluated})", planA.candidatesEvaluated >= 12)
        assertTrue("Expected valid simulationScore in 0.5..1.0 (got ${planA.simulationScore})", planA.simulationScore in 0.5f..1.0f)
        assertEquals(ReliabilityTier.HIGH_SYNC, planA.reliabilityTier)
        assertEquals("Expected 0 ms vocal overlap", 0L, planA.vocalOverlapMs)
    }

    @Test
    fun `automated benchmark across 120 diverse track pairs upholds all musical and DSP invariants`() {
        data class PairScenario(
            val name: String,
            val outDurMs: Long,
            val inDurMs: Long?,
            val outAnalysis: TrackWindowAnalysis?,
            val inAnalysis: TrackWindowAnalysis?,
        )

        val scenarios = ArrayList<PairScenario>()
        val bpms = doubleArrayOf(92.0, 105.0, 118.0, 124.0, 128.0, 138.0, 174.0)
        val keys = intArrayOf(7, 8, 19, 13, 2, -1)

        // Build 40 varied track pairs × 3 styles = 120 transitions.
        for (i in 0 until 40) {
            val outBpm = bpms[i % bpms.size]
            val inBpm = bpms[(i * 3 + 1) % bpms.size]
            val outKey = keys[i % keys.size]
            val inKey = keys[(i * 2 + 1) % keys.size]
            val outDur = 180_000L + (i % 5) * 20_000L
            val inDur = if (i % 10 == 9) 14_000L else 190_000L + (i % 4) * 15_000L
            val curveStart = (outDur - 45_000L).coerceAtLeast(0L)

            val isAmbient = i % 8 == 0
            val isNaturalFade = i % 8 == 1
            val isRubato = i % 8 == 2
            val isPocketAdLib = i % 8 == 3
            val isTruncated = i % 8 == 4
            val isCold = i % 8 == 5

            val outAnalysis =
                if (isCold) {
                    null
                } else {
                    val outGrid =
                        when {
                            isAmbient || isNaturalFade -> null
                            isRubato -> syntheticGrid(outBpm, curveStart / 1000.0, 45, confidence = 0.20, jitterMs = 23.0)
                            else -> syntheticGrid(outBpm, curveStart / 1000.0, 90)
                        }
                    val perc = when {
                        isAmbient -> 0.16f
                        isRubato -> 0.18f
                        isNaturalFade -> 0.24f
                        else -> 0.62f
                    }
                    val vocalRanges =
                        when {
                            isPocketAdLib -> listOf(
                                Triple(curveStart, outDur - 18_000L, 0.85f),
                                Triple(outDur - 7_000L, outDur - 5_500L, 0.56f),
                            )
                            isAmbient -> emptyList()
                            else -> listOf(Triple(curveStart, outDur - (6_000L + (i % 4) * 4_000L), 0.84f))
                        }
                    val lastVocal = vocalRanges.lastOrNull()?.second
                    TrackWindowAnalysis(
                        beatGrid = outGrid,
                        lastVocalEndMs = lastVocal,
                        naturalFadeSlopeDb = if (isNaturalFade) -1.1f else -0.15f,
                        camelotKey = outKey,
                        keyConfidence = if (outKey >= 0) 0.80f else 0f,
                        energyCurve = constantCurve(90, if (isAmbient) 0.50f else 0.78f),
                        vocalCurve = curveFromRanges(90, curveStart, ranges = vocalRanges),
                        percCurve = constantCurve(90, perc),
                        curveStartMs = curveStart,
                        isCompleteWindow = !isTruncated,
                    )
                }

            val inAnalysis =
                if (isCold) {
                    null
                } else {
                    val inGrid =
                        when {
                            isAmbient || isNaturalFade -> null
                            isRubato -> syntheticGrid(inBpm, 0.0, 40, confidence = 0.22, jitterMs = 22.0)
                            else -> syntheticGrid(inBpm, 0.0, 80)
                        }
                    val perc = when {
                        isAmbient -> 0.16f
                        isRubato -> 0.18f
                        isNaturalFade -> 0.28f
                        else -> 0.64f
                    }
                    val inVocalStart = if (isAmbient) 26_000L else (4_500L + (i % 4) * 4_000L).coerceAtMost(inDur - 2_000L)
                    TrackWindowAnalysis(
                        beatGrid = inGrid,
                        firstAudibleMs = 0L,
                        inVocalEntryMs = inVocalStart,
                        inFullDropMs = if (!isAmbient && !isRubato && inDur >= 60_000L) 10_000L else null,
                        camelotKey = inKey,
                        keyConfidence = if (inKey >= 0) 0.80f else 0f,
                        energyCurve = curveFromRanges(80, 0L, baseValue = if (isAmbient) 0.52f else 0.80f, ranges = listOf(Triple(0L, 10_000L, 0.45f))),
                        vocalCurve = curveFromRanges(80, 0L, ranges = listOf(Triple(inVocalStart, 40_000L, 0.84f))),
                        percCurve = constantCurve(80, perc),
                        curveStartMs = 0L,
                        isCompleteWindow = true,
                    )
                }

            scenarios.add(PairScenario("pair_$i", outDur, inDur, outAnalysis, inAnalysis))
        }

        val startNs = System.nanoTime()
        var totalTransitions = 0
        var zeroOverlapRichCount = 0
        var richCount = 0

        for (scenario in scenarios) {
            for (style in AutoDjStyle.entries) {
                val plan =
                    DjTransitionPlanner.plan(
                        outgoingDurationMs = scenario.outDurMs,
                        incomingDurationMs = scenario.inDurMs,
                        requestedDurationMs = 8_000L,
                        outgoing = scenario.outAnalysis,
                        incoming = scenario.inAnalysis,
                        style = style,
                    )
                assertNotNull("Plan must not be null for ${scenario.name} ($style)", plan)
                plan!!
                totalTransitions++

                assertTrue(
                    "mixDurationMs out of bounds for ${scenario.name} ($style): ${plan.mixDurationMs}",
                    plan.mixDurationMs in DjTransitionPlanner.MIN_DJ_DURATION_MS..DjTransitionPlanner.MAX_DJ_DURATION_MS,
                )
                val maxEnd =
                    scenario.outDurMs - DjTransitionPlanner.END_GUARD_MS +
                        if (plan.useOutroLoop) DjTransitionPlanner.MAX_OUTRO_LOOP_EXTEND_MS else 0L
                assertTrue(
                    "Plan extends past track bounds for ${scenario.name} ($style): outStart=${plan.outStartMs}, mix=${plan.mixDurationMs}, maxEnd=$maxEnd",
                    plan.outStartMs + plan.mixDurationMs <= maxEnd + 50L,
                )
                assertTrue("commitProgress out of range: ${plan.commitProgress}", plan.commitProgress in 0.25f..0.90f)
                assertTrue("vocalSwapProgress out of range: ${plan.vocalSwapProgress}", plan.vocalSwapProgress in 0.20f..0.82f)
                assertTrue("confidenceScore out of range: ${plan.confidenceScore}", plan.confidenceScore in 0f..1f)
                assertTrue("simulationScore out of range: ${plan.simulationScore}", plan.simulationScore in 0f..1f)

                if (plan.useOutroLoop) {
                    val commitAbsMs = plan.outStartMs + (plan.mixDurationMs * plan.commitProgress).roundToLong()
                    assertTrue(
                        "Outro loop commit ($commitAbsMs) must precede natural EOF (${scenario.outDurMs - DjTransitionPlanner.END_GUARD_MS})",
                        commitAbsMs <= scenario.outDurMs - DjTransitionPlanner.END_GUARD_MS,
                    )
                }

                if (plan.reliabilityTier == ReliabilityTier.NATURAL_CLEAN_FADE) {
                    assertFalse("NATURAL_CLEAN_FADE must disable beatMatched", plan.beatMatched)
                    assertFalse("NATURAL_CLEAN_FADE must disable useEchoOut", plan.useEchoOut)
                    assertFalse("NATURAL_CLEAN_FADE must disable useOutroLoop", plan.useOutroLoop)
                    assertFalse("NATURAL_CLEAN_FADE must disable useVinylBrake", plan.useVinylBrake)
                }

                if (style == AutoDjStyle.SMOOTH) {
                    assertFalse("SMOOTH must never enable useVinylBrake", plan.useVinylBrake)
                    assertFalse("SMOOTH must never enable useOutroLoop", plan.useOutroLoop)
                    assertFalse("SMOOTH must never enable dropAlignedCue", plan.dropAlignedCue)
                    assertFalse("SMOOTH must never enable structuralExitUsed", plan.structuralExitUsed)
                }

                if (scenario.outAnalysis != null && scenario.inAnalysis != null) {
                    richCount++
                    if (plan.vocalOverlapMs == 0L) zeroOverlapRichCount++
                }

                // Verify DSP evaluation produces finite, sane parameters across the whole transition.
                for (step in 0..4) {
                    val p = step / 4f
                    val (outP, inP) = DjTransitionPlanner.evaluateDspFrame(plan, p, 1f, 1f)
                    assertTrue(outP.dryFader.isFinite() && outP.dryFader in 0f..1.05f)
                    assertTrue(inP.dryFader.isFinite() && inP.dryFader in 0f..1.05f)
                    assertTrue(outP.lowGain.isFinite() && inP.lowGain.isFinite())
                }
            }
        }

        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        assertEquals(120, totalTransitions)
        assertTrue("120 transition simulations should run fast (< 3000 ms, took $elapsedMs ms)", elapsedMs < 3_000L)
        val zeroOverlapRate = zeroOverlapRichCount.toFloat() / richCount.coerceAtLeast(1).toFloat()
        assertTrue(
            "Expected >= 90% zero-vocal-overlap rate across diverse rich pairs (got ${(zeroOverlapRate * 100).toInt()}%)",
            zeroOverlapRate >= 0.90f,
        )
    }

    // -------------------------------------------------------------------------
    // Audit Regression Tests (cold fallback, rubato unknown-key, curve bounds, SMOOTH contract)
    // -------------------------------------------------------------------------

    @Test
    fun `DYNAMIC cold fallback without analysis preserves VOCAL_HANDOFF_POCKET without blind vinyl brake`() {
        val plan = DjTransitionPlanner.plan(180_000L, null, 8_000L, null, null, AutoDjStyle.DYNAMIC)!!
        assertEquals(TransitionArchetype.VOCAL_HANDOFF_POCKET, plan.archetype)
        assertFalse("Cold fallback in DYNAMIC must never fire blind vinyl brake", plan.useVinylBrake)
        assertFalse(plan.beatMatched)
    }

    @Test
    fun `erratic live rubato pair with unknown or compatible key still downgrades to NATURAL_CLEAN_FADE`() {
        val rubatoOut =
            TrackWindowAnalysis(
                beatGrid = syntheticGrid(bpm = 74.0, startSec = 150.0, beatCount = 36, confidence = 0.20, jitterMs = 24.0),
                camelotKey = -1, // Unknown key -> harmonicScore = 0.65f
                keyConfidence = 0f,
                energyCurve = constantCurve(60, 0.55f),
                vocalCurve = constantCurve(60, 0.08f),
                percCurve = constantCurve(60, 0.16f),
                curveStartMs = 150_000L,
            )
        val rubatoIn =
            TrackWindowAnalysis(
                beatGrid = syntheticGrid(bpm = 112.0, startSec = 0.0, beatCount = 40, confidence = 0.22, jitterMs = 21.0),
                camelotKey = -1,
                keyConfidence = 0f,
                energyCurve = constantCurve(60, 0.58f),
                vocalCurve = constantCurve(60, 0.08f),
                percCurve = constantCurve(60, 0.18f),
                curveStartMs = 0L,
            )

        val plan = DjTransitionPlanner.plan(180_000L, 195_000L, 12_000L, rubatoOut, rubatoIn, AutoDjStyle.DYNAMIC)!!
        assertEquals(ReliabilityTier.NATURAL_CLEAN_FADE, plan.reliabilityTier)
        assertFalse(plan.beatMatched)
        assertFalse(plan.useEchoOut)
        assertTrue("Expected short clean fade <= 6 s, got ${plan.mixDurationMs}", plan.mixDurationMs <= 6_000L)
    }

    @Test
    fun `VocalCurveAnalyzer handles partial window end and non-overlapping windows without inverted segments`() {
        val outVocal = curveFromRanges(80, 140_000L, ranges = listOf(Triple(169_500L, 175_000L, 0.85f)))
        val outAnalysis =
            TrackWindowAnalysis(
                beatGrid = null,
                vocalCurve = outVocal,
                energyCurve = constantCurve(80, 0.70f),
                percCurve = constantCurve(80, 0.50f),
                curveStartMs = 140_000L,
            )
        val partialProfile = VocalCurveAnalyzer.analyze(outAnalysis, 140_000L, 170_200L)
        for (seg in partialProfile.segments) {
            assertTrue("Segment bounds must not invert (${seg.startMs}..${seg.endMs})", seg.endMs > seg.startMs)
            assertTrue("Segment end must stay within window (${seg.endMs})", seg.endMs <= 170_200L)
        }

        val disjointIn =
            TrackWindowAnalysis(
                beatGrid = null,
                vocalCurve = constantCurve(20, 0.85f), // covers 0..10_000 ms
                energyCurve = constantCurve(20, 0.70f),
                percCurve = constantCurve(20, 0.50f),
                curveStartMs = 0L,
            )
        val disjointProfile = VocalCurveAnalyzer.analyze(disjointIn, 12_000L, 25_000L)
        assertFalse(disjointProfile.hasCurveData)
        assertTrue(disjointProfile.segments.isEmpty())
    }

    @Test
    fun `SMOOTH style never uses early vocal-pocket structural exit even with trailing ad-lib`() {
        val outGrid = syntheticGrid(bpm = 120.0, startSec = 140.0, beatCount = 80)
        val inGrid = syntheticGrid(bpm = 120.0, startSec = 0.0, beatCount = 80)
        val outAnalysis =
            TrackWindowAnalysis(
                beatGrid = outGrid,
                lastVocalEndMs = 176_500L,
                camelotKey = 7,
                keyConfidence = 0.82f,
                energyCurve = constantCurve(80, 0.78f),
                vocalCurve = curveFromRanges(
                    80,
                    140_000L,
                    ranges = listOf(
                        Triple(140_000L, 160_000L, 0.86f),
                        Triple(175_000L, 176_500L, 0.56f),
                    ),
                ),
                percCurve = constantCurve(80, 0.55f),
                curveStartMs = 140_000L,
            )
        val inAnalysis =
            TrackWindowAnalysis(
                beatGrid = inGrid,
                firstAudibleMs = 0L,
                inVocalEntryMs = 2_000L,
                camelotKey = 7,
                keyConfidence = 0.82f,
                energyCurve = constantCurve(80, 0.78f),
                vocalCurve = curveFromRanges(80, 0L, ranges = listOf(Triple(2_000L, 40_000L, 0.86f))),
                percCurve = constantCurve(80, 0.55f),
                curveStartMs = 0L,
            )

        val smoothPlan = DjTransitionPlanner.plan(180_000L, 190_000L, 8_000L, outAnalysis, inAnalysis, AutoDjStyle.SMOOTH)!!
        assertFalse("SMOOTH must never cut early structurally", smoothPlan.structuralExitUsed)
    }

    @Test
    fun `LyricsVocalPrior clamps and drops LRC and TTML intervals beyond track durationMs`() {
        val overlongLrc = """
            [00:10.00] First line
            [02:38.00] Near end line
            [03:10.00] Past audio end line
            [03:20.00] Way past end
        """.trimIndent()
        val lrcPrior = app.vibra.dj.analysis.LyricsVocalPrior.parse(overlongLrc, durationMs = 160_000L)
        assertTrue(lrcPrior.hasSyncedLyrics)
        assertTrue("lastVocalEndMs (${lrcPrior.lastVocalEndMs}) must not exceed durationMs", (lrcPrior.lastVocalEndMs ?: 0L) <= 160_000L)
        assertTrue("All intervals must end <= durationMs", lrcPrior.vocalIntervals.all { it.startMs < 160_000L && it.endMs <= 160_000L })

        val overlongTtml = """
            <p begin="00:10.000" end="00:15.000">Hello</p>
            <p begin="02:39.000" end="02:45.000">Clamped</p>
            <p begin="03:05.000" end="03:10.000">Dropped</p>
        """.trimIndent()
        val ttmlPrior = app.vibra.dj.analysis.LyricsVocalPrior.parse(overlongTtml, durationMs = 160_000L)
        assertTrue(ttmlPrior.hasSyncedLyrics)
        assertEquals(2, ttmlPrior.vocalIntervals.size)
        assertEquals(160_000L, ttmlPrior.lastVocalEndMs)
    }

    @Test
    fun `NATURAL_FADEOUT_BRIDGE brings incoming deck to full equal-power level by p=0_65 with zero drop-cue bias`() {
        val outAnalysis =
            TrackWindowAnalysis(
                beatGrid = null,
                naturalFadeSlopeDb = -1.2f,
                energyCurve = constantCurve(80, 0.70f),
                vocalCurve = constantCurve(80, 0.0f),
                percCurve = constantCurve(80, 0.15f),
                curveStartMs = 140_000L,
            )
        val inAnalysis =
            TrackWindowAnalysis(
                beatGrid = null,
                inFullDropMs = 8_000L,
                energyCurve = constantCurve(80, 0.72f),
                vocalCurve = constantCurve(80, 0.0f),
                percCurve = constantCurve(80, 0.20f),
                curveStartMs = 0L,
            )
        val plan = DjTransitionPlanner.plan(180_000L, 190_000L, 8_000L, outAnalysis, inAnalysis, AutoDjStyle.DYNAMIC)!!
        assertEquals(TransitionArchetype.NATURAL_FADEOUT_BRIDGE, plan.archetype)
        val (outAtQuarter, inAtQuarter) = DjTransitionPlanner.evaluateDspFrame(plan, 0.25f, 1f, 1f)
        assertEquals(1.0f, outAtQuarter.dryFader, 1e-4f)
        assertTrue("Expected fuller incoming equal-power entry at p=0.25 (> 0.50), got ${inAtQuarter.dryFader}", inAtQuarter.dryFader > 0.50f)
        val (_, inAt65) = DjTransitionPlanner.evaluateDspFrame(plan, 0.65f, 1f, 1f)
        assertEquals(1.0f, inAt65.dryFader, 1e-3f)
    }
}
