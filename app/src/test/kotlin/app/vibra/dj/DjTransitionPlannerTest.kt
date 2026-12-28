/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj

import app.vibra.dj.analysis.BeatGrid
import app.vibra.dj.dsp.DjDeckDspProcessor
import app.vibra.dj.dsp.DspTestHarness
import app.vibra.dj.dsp.SharedTransitionBus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

class DjTransitionPlannerTest {
    private fun syntheticGrid(
        bpm: Double,
        startSec: Double,
        beatCount: Int = 40,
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

    @Test
    fun `beat-matches two grids within 6 percent BPM and snaps to bar`() {
        val outGrid = syntheticGrid(bpm = 124.0, startSec = 150.0, beatCount = 60)
        val inGrid = syntheticGrid(bpm = 120.0, startSec = 0.5, beatCount = 48)
        val plan = DjTransitionPlanner.plan(
            outgoingDurationMs = 180_000L,
            incomingDurationMs = 200_000L,
            requestedDurationMs = 8_000L,
            outgoing = TrackWindowAnalysis(beatGrid = outGrid),
            incoming = TrackWindowAnalysis(beatGrid = inGrid, firstAudibleMs = 400L),
        )
        assertNotNull(plan)
        plan!!
        assertTrue(plan.beatMatched)
        assertEquals(TempoRegime.BEAT_MATCH_DIRECT, plan.tempoRegime)
        assertTrue(plan.useBassSwap)
        assertEquals(124f / 120f, plan.initialIncomingSpeed, 0.005f)
        assertTrue(plan.mixDurationMs in 7_000L..8_500L)
        assertEquals(500L, plan.inStartMs)
    }

    @Test
    fun `octave-folds half or double tempo when beat matching`() {
        val outGrid = syntheticGrid(bpm = 140.0, startSec = 150.0, beatCount = 64)
        val inGrid = syntheticGrid(bpm = 71.0, startSec = 0.2, beatCount = 40) // 2x = 142 BPM (within 1.4%)
        val plan = DjTransitionPlanner.plan(
            outgoingDurationMs = 180_000L,
            incomingDurationMs = 180_000L,
            requestedDurationMs = 8_000L,
            outgoing = TrackWindowAnalysis(beatGrid = outGrid),
            incoming = TrackWindowAnalysis(beatGrid = inGrid),
        )
        assertNotNull(plan)
        assertTrue(plan!!.beatMatched)
        assertEquals(140f / 142f, plan.initialIncomingSpeed, 0.005f)
    }

    @Test
    fun `falls back to FREE_TEMPO without tempo stretch when BPMs are too far apart`() {
        val outGrid = syntheticGrid(bpm = 128.0, startSec = 150.0, beatCount = 60)
        val inGrid = syntheticGrid(bpm = 96.0, startSec = 0.0, beatCount = 48)
        val plan = DjTransitionPlanner.plan(
            outgoingDurationMs = 180_000L,
            incomingDurationMs = 180_000L,
            requestedDurationMs = 8_000L,
            outgoing = TrackWindowAnalysis(beatGrid = outGrid, tailQuietStartMs = 176_000L),
            incoming = TrackWindowAnalysis(beatGrid = inGrid, firstAudibleMs = 1_500L),
        )
        assertNotNull(plan)
        plan!!
        assertFalse(plan.beatMatched)
        assertEquals(TempoRegime.FREE_TEMPO, plan.tempoRegime)
        assertEquals(1.0f, plan.initialIncomingSpeed, 0.0001f)
        assertEquals(1_500L, plan.inStartMs)
        assertEquals(168_000L, plan.outStartMs)
    }

    @Test
    fun `bass swap curve is smooth and complementary`() {
        val (outStart, inStart) = DjTransitionPlanner.bassSwapGains(0.0f)
        assertEquals(1f, outStart, 1e-4f)
        assertEquals(0f, inStart, 1e-4f)

        val (outMid, inMid) = DjTransitionPlanner.bassSwapGains(0.5f)
        assertEquals(0.5f, outMid, 1e-4f)
        assertEquals(0.5f, inMid, 1e-4f)

        val (outEnd, inEnd) = DjTransitionPlanner.bassSwapGains(1.0f)
        assertEquals(0f, outEnd, 1e-4f)
        assertEquals(1f, inEnd, 1e-4f)
    }

    @Test
    fun `speed ramps back to 1x smoothly in second half and phase nudge respects deadband`() {
        assertEquals(1.04f, DjTransitionPlanner.speedAtProgress(1.04f, 0.3f), 1e-4f)
        assertEquals(1.0f, DjTransitionPlanner.speedAtProgress(1.04f, 1.0f), 1e-4f)
        assertEquals(1.0f, DjTransitionPlanner.phaseNudgeSpeed(1.0f, 5.0), 1e-4f)
        assertTrue(DjTransitionPlanner.phaseNudgeSpeed(1.0f, 20.0) > 1.0f)
        assertTrue(DjTransitionPlanner.phaseNudgeSpeed(1.0f, -20.0) < 1.0f)
    }

    @Test
    fun `scenario 1 - long club outro and intro selects LONG_CLUB_BLEND up to 48s`() {
        val outGrid = syntheticGrid(bpm = 124.0, startSec = 240.0, beatCount = 124)
        val inGrid = syntheticGrid(bpm = 126.0, startSec = 0.0, beatCount = 100)
        // 48 s instrumental outro on A (lastVocalEndMs = 250 s of 300 s track), 44 s instrumental intro on B
        val outAnalysis =
            TrackWindowAnalysis(
                beatGrid = outGrid,
                lastVocalEndMs = 250_000L,
                outMixableStartMs = 250_500L,
                camelotKey = 7, // 8A (Am)
                keyConfidence = 0.85f,
                energyCurve = constantCurve(120, 0.8f),
                vocalCurve = ByteArray(120) { if (it < 20) 210.toByte() else 10 },
                percCurve = constantCurve(120, 0.65f),
                curveStartMs = 240_000L,
            )
        val inAnalysis =
            TrackWindowAnalysis(
                beatGrid = inGrid,
                firstAudibleMs = 0L,
                inVocalEntryMs = 44_000L,
                camelotKey = 8, // 9A (Em, Camelot +1 compatible!)
                keyConfidence = 0.82f,
                energyCurve = constantCurve(90, 0.75f),
                vocalCurve = ByteArray(90) { if (it >= 88) 200.toByte() else 8 },
                percCurve = constantCurve(90, 0.62f),
                curveStartMs = 0L,
            )

        val plan = DjTransitionPlanner.plan(300_000L, 320_000L, 8_000L, outAnalysis, inAnalysis)!!
        assertEquals(TransitionArchetype.LONG_CLUB_BLEND, plan.archetype)
        assertEquals(TempoRegime.BEAT_MATCH_DIRECT, plan.tempoRegime)
        assertTrue("Expected long club blend 36–50 s, got ${plan.mixDurationMs} ms", plan.mixDurationMs in 36_000L..50_000L)
        assertEquals("Expected zero vocal overlap", 0L, plan.vocalOverlapMs)

        // Verify 4-stage DSP choreography: bass killed on B at start, swapped by mid, A HPF opens in stage 3/4
        val (outEarly, inEarly) = DjTransitionPlanner.evaluateDspFrame(plan, 0.15f, 1f, 1f)
        assertEquals(1f, outEarly.lowGain, 0.01f)
        assertEquals(0f, inEarly.lowGain, 0.01f)

        val (outLate, inLate) = DjTransitionPlanner.evaluateDspFrame(plan, 0.70f, 1f, 1f)
        assertEquals(0f, outLate.lowGain, 0.01f)
        assertEquals(1f, inLate.lowGain, 0.01f)
        assertEquals(DjDeckDspProcessor.Params.SVF_HIGH_PASS, outLate.svfMode)
    }

    @Test
    fun `scenario 2 - tight pop vocal-to-vocal selects VOCAL_HANDOFF_POCKET with zero vocal overlap and 0dB lead vocal`() {
        val outGrid = syntheticGrid(bpm = 118.0, startSec = 150.0, beatCount = 60)
        val inGrid = syntheticGrid(bpm = 120.0, startSec = 0.0, beatCount = 60)
        // A's vocal ends at 175.0 s (only 5 s before 180 s end), B's vocal starts at 4.5 s
        val outAnalysis =
            TrackWindowAnalysis(
                beatGrid = outGrid,
                lastVocalEndMs = 175_000L,
                camelotKey = 19, // 8B
                keyConfidence = 0.80f,
                energyCurve = constantCurve(60, 0.75f),
                vocalCurve = ByteArray(60) { if (it < 50) 215.toByte() else 12 },
                percCurve = constantCurve(60, 0.50f),
                curveStartMs = 150_000L,
            )
        val inAnalysis =
            TrackWindowAnalysis(
                beatGrid = inGrid,
                firstAudibleMs = 0L,
                inVocalEntryMs = 4_500L,
                camelotKey = 19,
                keyConfidence = 0.80f,
                energyCurve = constantCurve(60, 0.75f),
                vocalCurve = ByteArray(60) { if (it >= 9) 215.toByte() else 10 },
                percCurve = constantCurve(60, 0.50f),
                curveStartMs = 0L,
            )

        val plan = DjTransitionPlanner.plan(180_000L, 195_000L, 8_000L, outAnalysis, inAnalysis)!!
        assertEquals(TransitionArchetype.VOCAL_HANDOFF_POCKET, plan.archetype)
        assertEquals("Vocals must never overlap", 0L, plan.vocalOverlapMs)

        // While A is singing (before vocalSwapProgress), A's vocal stays untouched at 0 dB (midGain=1, pocket=0),
        // while B carves a Mid pocket (-4.5 dB) to frame A's voice.
        val (outEarly, inEarly) = DjTransitionPlanner.evaluateDspFrame(plan, 0.15f, 1f, 1f)
        assertEquals(1.0f, outEarly.midGain, 1e-4f)
        assertEquals(0.0f, outEarly.midVocalPocketDb, 1e-4f)
        assertTrue("Incoming backing must carve a Mid pocket while A sings", inEarly.midVocalPocketDb <= -2.0f)

        // After vocalSwapProgress, B's vocal enters at 0 dB untouched (midGain=1, pocket=0, dryFader=1)!
        val (outLate, inLate) = DjTransitionPlanner.evaluateDspFrame(plan, (plan.vocalSwapProgress + 0.15f).coerceAtMost(0.95f), 1f, 1f)
        assertEquals(1.0f, inLate.midGain, 1e-4f)
        assertEquals(0.0f, inLate.midVocalPocketDb, 1e-4f)
        assertEquals(1.0f, inLate.dryFader, 1e-4f)
        assertTrue("Outgoing must carve Mid pocket after handoff", outLate.midVocalPocketDb <= -2.0f)
    }

    @Test
    fun `scenario 3 - natural fade-out ballad selects NATURAL_FADEOUT_BRIDGE with zero club artifacts and steady loudness`() {
        val outAnalysis =
            TrackWindowAnalysis(
                beatGrid = null,
                lastVocalEndMs = 185_000L,
                naturalFadeSlopeDb = -1.15f, // studio fade-out!
                camelotKey = 19,
                keyConfidence = 0.75f,
                energyCurve = constantCurve(80, 0.55f),
                vocalCurve = ByteArray(80) { if (it < 30) 190.toByte() else 10 },
                percCurve = constantCurve(80, 0.25f),
                curveStartMs = 170_000L,
            )
        val inAnalysis =
            TrackWindowAnalysis(
                beatGrid = null,
                firstAudibleMs = 0L,
                inVocalEntryMs = 14_000L,
                camelotKey = 7, // 8A relative minor
                keyConfidence = 0.78f,
                energyCurve = constantCurve(60, 0.65f),
                vocalCurve = ByteArray(60) { if (it >= 28) 190.toByte() else 10 },
                percCurve = constantCurve(60, 0.30f),
                curveStartMs = 0L,
            )

        val plan = DjTransitionPlanner.plan(210_000L, 220_000L, 8_000L, outAnalysis, inAnalysis)!!
        assertEquals(TransitionArchetype.NATURAL_FADEOUT_BRIDGE, plan.archetype)
        assertTrue(plan.isFadeAware)
        assertFalse(plan.useEchoOut)
        assertTrue("Expected natural fade bridge 8–35 s, got ${plan.mixDurationMs}", plan.mixDurationMs in 8_000L..35_000L)

        // Verify zero club artifacts across the entire bridge + fade-aware dryFader holds A at 1.0 up to p=0.65.
        for (step in 0..10) {
            val p = step / 10f
            val (outP, inP) = DjTransitionPlanner.evaluateDspFrame(plan, p, 1f, 1f)
            assertEquals(DjDeckDspProcessor.Params.SVF_BYPASS, outP.svfMode)
            assertEquals(DjDeckDspProcessor.Params.SVF_BYPASS, inP.svfMode)
            assertEquals(0f, outP.echoSendGain, 1e-6f)
            assertEquals(0f, outP.echoWetReturnGain, 1e-6f)
            if (p <= 0.60f) assertEquals(1.0f, outP.dryFader, 1e-4f)
        }

        // Offline DSP loudness-stability simulation: render fading A + steady B through two real DjDeckDspProcessors!
        val sr = 48_000
        val mixSec = 6.0
        val frames = (mixSec * sr).toInt()
        val lA = FloatArray(frames)
        val rA = FloatArray(frames)
        val lB = FloatArray(frames)
        val rB = FloatArray(frames)
        for (f in 0 until frames) {
            val t = f.toDouble() / sr
            val fadeGain = 10.0.pow((-1.2 * t) / 20.0)
            val sA = ((0.35 * sin(2.0 * PI * 220.0 * t) + 0.25 * sin(2.0 * PI * 329.63 * t)) * fadeGain).toFloat()
            val sB = (0.35 * sin(2.0 * PI * 261.63 * t) + 0.25 * sin(2.0 * PI * 392.00 * t)).toFloat()
            lA[f] = sA; rA[f] = sA
            lB[f] = sB; rB[f] = sB
        }
        val bufB = DspTestHarness.StereoBuffer(lB, rB, sr)
        val bus = SharedTransitionBus()
        val baselineDbfs = DspTestHarness.measureRmsDbfs(bufB, 0.0, 1.0)
        bus.setTargetBusRms(10.0.pow(baselineDbfs / 20.0).toFloat())
        bus.compensationActive = true
        val dspA = DjDeckDspProcessor(0, bus)
        val dspB = DjDeckDspProcessor(1, bus)
        val fmt = androidx.media3.common.audio.AudioProcessor.AudioFormat(sr, 2, androidx.media3.common.C.ENCODING_PCM_16BIT)
        dspA.configure(fmt)
        dspB.configure(fmt)
        dspA.flush(androidx.media3.common.audio.AudioProcessor.StreamMetadata.DEFAULT)
        dspB.flush(androidx.media3.common.audio.AudioProcessor.StreamMetadata.DEFAULT)

        val sumL = FloatArray(frames)
        val sumR = FloatArray(frames)
        val block = 1024
        val inBufA = java.nio.ByteBuffer.allocateDirect(block * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val inBufB = java.nio.ByteBuffer.allocateDirect(block * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        var cursor = 0
        while (cursor < frames) {
            val len = minOf(block, frames - cursor)
            val p = cursor.toFloat() / frames.toFloat()
            bus.compensationStrength = sin(PI * p).toFloat()
            val (pa, pb) = DjTransitionPlanner.evaluateDspFrame(plan, p, 1f, 1f)
            dspA.setParams(pa)
            dspB.setParams(pb)
            inBufA.clear(); inBufB.clear()
            for (i in 0 until len) {
                inBufA.putShort((lA[cursor + i].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                inBufA.putShort((rA[cursor + i].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                inBufB.putShort((lB[cursor + i].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                inBufB.putShort((rB[cursor + i].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
            }
            inBufA.flip(); inBufB.flip()
            dspA.queueInput(inBufA); dspB.queueInput(inBufB)
            val outA = dspA.output.order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val outB = dspB.output.order(java.nio.ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until len) {
                val al = if (outA.remaining() >= 4) outA.short / 32768f else 0f
                val ar = if (outA.remaining() >= 2) outA.short / 32768f else 0f
                val bl = if (outB.remaining() >= 4) outB.short / 32768f else 0f
                val br = if (outB.remaining() >= 2) outB.short / 32768f else 0f
                sumL[cursor + i] = (al + bl).coerceIn(-1f, 1f)
                sumR[cursor + i] = (ar + br).coerceIn(-1f, 1f)
            }
            cursor += len
        }
        val mixBuf = DspTestHarness.StereoBuffer(sumL, sumR, sr)
        val loudness = DspTestHarness.measureLoudness(mixBuf)
        val endLufs = DspTestHarness.measureLoudness(DspTestHarness.StereoBuffer(sumL.copyOfRange((frames * 3) / 4, frames), sumR.copyOfRange((frames * 3) / 4, frames), sr)).integratedLufs
        assertTrue(
            "Expected no hollow mid-transition dip (minShortTerm=${loudness.minShortTermLufs} LUFS, end=$endLufs LUFS)",
            loudness.minShortTermLufs >= endLufs - 2.0,
        )
    }

    @Test
    fun `ambient harmonic morph and filter drop slam archetypes are selected appropriately`() {
        // 1. Ambient/melodic low-percussion tracks in compatible keys -> AMBIENT_HARMONIC_MORPH (12–50 s)
        val ambOut =
            TrackWindowAnalysis(
                beatGrid = null,
                lastVocalEndMs = 150_000L,
                camelotKey = 7,
                keyConfidence = 0.80f,
                energyCurve = constantCurve(80, 0.50f),
                vocalCurve = constantCurve(80, 0.05f),
                percCurve = constantCurve(80, 0.15f),
                curveStartMs = 150_000L,
            )
        val ambIn =
            TrackWindowAnalysis(
                beatGrid = null,
                inVocalEntryMs = 30_000L,
                camelotKey = 19, // 8B relative major of 8A
                keyConfidence = 0.80f,
                energyCurve = constantCurve(70, 0.50f),
                vocalCurve = ByteArray(70) { if (it >= 60) 180.toByte() else 5 },
                percCurve = constantCurve(70, 0.15f),
                curveStartMs = 0L,
            )
        val ambPlan = DjTransitionPlanner.plan(190_000L, 200_000L, 8_000L, ambOut, ambIn)!!
        assertEquals(TransitionArchetype.AMBIENT_HARMONIC_MORPH, ambPlan.archetype)
        assertTrue("Expected 12–50 s ambient morph, got ${ambPlan.mixDurationMs}", ambPlan.mixDurationMs in 12_000L..50_000L)

        // 2. Large BPM jump (128 -> 92 BPM) + dissonant key clash -> FILTER_DROP_SLAM (2–6 s) with LPF + Echo-Out!
        val slamOut =
            TrackWindowAnalysis(
                beatGrid = syntheticGrid(bpm = 128.0, startSec = 150.0, beatCount = 60),
                camelotKey = 19, // 8B (C)
                keyConfidence = 0.85f,
                energyCurve = constantCurve(60, 0.85f),
                vocalCurve = constantCurve(60, 0.05f),
                percCurve = constantCurve(60, 0.65f),
                curveStartMs = 150_000L,
            )
        val slamIn =
            TrackWindowAnalysis(
                beatGrid = syntheticGrid(bpm = 92.0, startSec = 0.0, beatCount = 48),
                camelotKey = 13, // 2B (F# tritone clash!)
                keyConfidence = 0.85f,
                energyCurve = constantCurve(60, 0.85f),
                vocalCurve = constantCurve(60, 0.05f),
                percCurve = constantCurve(60, 0.65f),
                curveStartMs = 0L,
            )
        val slamPlan = DjTransitionPlanner.plan(180_000L, 180_000L, 8_000L, slamOut, slamIn)!!
        assertEquals(TransitionArchetype.FILTER_DROP_SLAM, slamPlan.archetype)
        assertTrue("Expected 2–6 s slam, got ${slamPlan.mixDurationMs}", slamPlan.mixDurationMs in 2_000L..6_000L)
        assertTrue(slamPlan.useEchoOut)
        val (slamOutP, _) = DjTransitionPlanner.evaluateDspFrame(slamPlan, 0.35f, 1f, 1f)
        assertEquals(DjDeckDspProcessor.Params.SVF_LOW_PASS, slamOutP.svfMode)
        assertTrue("Expected Echo-Out send active before slam", slamOutP.echoSendGain > 0.2f)
    }

    @Test
    fun `shared tempo bridge activates between 6 and 12 percent ONLY on instrumental outro`() {
        val outGrid = syntheticGrid(bpm = 120.0, startSec = 140.0, beatCount = 80)
        val inGrid = syntheticGrid(bpm = 130.0, startSec = 0.0, beatCount = 80) // +8.3% gap

        // Case A: Instrumental outro -> SHARED_TEMPO_BRIDGE allowed, instantaneous BPM locked at p=0.35!
        val instOut =
            TrackWindowAnalysis(
                beatGrid = outGrid,
                lastVocalEndMs = 150_000L,
                camelotKey = 7,
                keyConfidence = 0.80f,
                energyCurve = constantCurve(80, 0.75f),
                vocalCurve = ByteArray(80) { if (it < 20) 200.toByte() else 5 },
                percCurve = constantCurve(80, 0.65f),
                curveStartMs = 140_000L,
            )
        val instIn =
            TrackWindowAnalysis(
                beatGrid = inGrid,
                inVocalEntryMs = 30_000L,
                camelotKey = 7,
                keyConfidence = 0.80f,
                energyCurve = constantCurve(80, 0.75f),
                vocalCurve = ByteArray(80) { if (it >= 60) 200.toByte() else 5 },
                percCurve = constantCurve(80, 0.65f),
                curveStartMs = 0L,
            )
        val bridgePlan = DjTransitionPlanner.plan(180_000L, 200_000L, 8_000L, instOut, instIn)!!
        assertEquals(TempoRegime.SHARED_TEMPO_BRIDGE, bridgePlan.tempoRegime)
        val outSpd = DjTransitionPlanner.outgoingSpeedAtProgress(bridgePlan, 0.35f)
        val inSpd = DjTransitionPlanner.incomingSpeedAtProgress(bridgePlan, 0.35f)
        assertEquals(
            "Expected locked instantaneous BPM at midpoint of SHARED_TEMPO_BRIDGE",
            120.0 * outSpd,
            130.0 * inSpd,
            0.5,
        )

        // Case B: Vocal outro (vocalProb > 0.20) -> SHARED_TEMPO_BRIDGE forbidden (never pitch-bend a singing voice!)
        val vocalOut = instOut.copy(lastVocalEndMs = 176_000L, vocalCurve = constantCurve(80, 0.75f))
        val noBridgePlan = DjTransitionPlanner.plan(180_000L, 200_000L, 8_000L, vocalOut, instIn)!!
        assertEquals(TempoRegime.FREE_TEMPO, noBridgePlan.tempoRegime)
        assertEquals(1.0f, DjTransitionPlanner.outgoingSpeedAtProgress(noBridgePlan, 0.35f), 1e-5f)
    }

    @Test
    fun `VOCAL_HANDOFF_POCKET summed dual-deck loudness has no initial boost surge`() {
        val outGrid = syntheticGrid(bpm = 120.0, startSec = 150.0, beatCount = 60)
        val inGrid = syntheticGrid(bpm = 120.0, startSec = 0.0, beatCount = 60)
        val outAnalysis =
            TrackWindowAnalysis(
                beatGrid = outGrid,
                lastVocalEndMs = 174_000L,
                camelotKey = 7,
                keyConfidence = 0.80f,
                energyCurve = constantCurve(60, 0.75f),
                vocalCurve = ByteArray(60) { if (it < 48) 210.toByte() else 10 },
                percCurve = constantCurve(60, 0.55f),
                curveStartMs = 150_000L,
            )
        val inAnalysis =
            TrackWindowAnalysis(
                beatGrid = inGrid,
                firstAudibleMs = 0L,
                inVocalEntryMs = 5_000L,
                camelotKey = 7,
                keyConfidence = 0.80f,
                energyCurve = constantCurve(60, 0.75f),
                vocalCurve = ByteArray(60) { if (it >= 10) 210.toByte() else 10 },
                percCurve = constantCurve(60, 0.55f),
                curveStartMs = 0L,
            )
        val plan = DjTransitionPlanner.plan(180_000L, 195_000L, 8_000L, outAnalysis, inAnalysis)!!

        val sr = 48_000
        val mixSec = 8.0
        val frames = (mixSec * sr).toInt()
        val lA = FloatArray(frames); val rA = FloatArray(frames)
        val lB = FloatArray(frames); val rB = FloatArray(frames)
        for (f in 0 until frames) {
            val t = f.toDouble() / sr
            val sA = (0.28 * sin(2.0 * PI * 220.0 * t) + 0.18 * sin(2.0 * PI * 880.0 * t)).toFloat()
            val sB = (0.28 * sin(2.0 * PI * 261.63 * t) + 0.18 * sin(2.0 * PI * 1046.5 * t)).toFloat()
            lA[f] = sA; rA[f] = sA
            lB[f] = sB; rB[f] = sB
        }
        val baselineRmsDb = DspTestHarness.measureRmsDbfs(DspTestHarness.StereoBuffer(lA, rA, sr))
        val baselineLufs = DspTestHarness.measureLoudness(DspTestHarness.StereoBuffer(lA, rA, sr)).integratedLufs
        val bus = SharedTransitionBus()
        bus.setTargetBusRms(10.0.pow(baselineRmsDb / 20.0).toFloat())
        bus.compensationActive = true
        val dspA = DjDeckDspProcessor(0, bus)
        val dspB = DjDeckDspProcessor(1, bus)
        val fmt = androidx.media3.common.audio.AudioProcessor.AudioFormat(sr, 2, androidx.media3.common.C.ENCODING_PCM_16BIT)
        dspA.configure(fmt); dspB.configure(fmt)
        dspA.flush(androidx.media3.common.audio.AudioProcessor.StreamMetadata.DEFAULT)
        dspB.flush(androidx.media3.common.audio.AudioProcessor.StreamMetadata.DEFAULT)

        val sumL = FloatArray(frames); val sumR = FloatArray(frames)
        val block = 1024
        val inBufA = java.nio.ByteBuffer.allocateDirect(block * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val inBufB = java.nio.ByteBuffer.allocateDirect(block * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        var cursor = 0
        while (cursor < frames) {
            val len = minOf(block, frames - cursor)
            val p = cursor.toFloat() / frames.toFloat()
            val compPhase = (p / 0.85f).coerceIn(0f, 1f)
            val s = sin(PI * compPhase).toFloat()
            bus.compensationStrength = s * s
            val (pa, pb) = DjTransitionPlanner.evaluateDspFrame(plan, p, 1f, 1f)
            dspA.setParams(pa); dspB.setParams(pb)
            inBufA.clear(); inBufB.clear()
            for (i in 0 until len) {
                inBufA.putShort((lA[cursor + i] * 32767f).toInt().toShort())
                inBufA.putShort((rA[cursor + i] * 32767f).toInt().toShort())
                inBufB.putShort((lB[cursor + i] * 32767f).toInt().toShort())
                inBufB.putShort((rB[cursor + i] * 32767f).toInt().toShort())
            }
            inBufA.flip(); inBufB.flip()
            dspA.queueInput(inBufA); dspB.queueInput(inBufB)
            val outA = dspA.output.order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val outB = dspB.output.order(java.nio.ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until len) {
                val al = if (outA.remaining() >= 4) outA.short / 32768f else 0f
                val ar = if (outA.remaining() >= 2) outA.short / 32768f else 0f
                val bl = if (outB.remaining() >= 4) outB.short / 32768f else 0f
                val br = if (outB.remaining() >= 2) outB.short / 32768f else 0f
                sumL[cursor + i] = (al + bl).coerceIn(-1f, 1f)
                sumR[cursor + i] = (ar + br).coerceIn(-1f, 1f)
            }
            cursor += len
        }
        val mixLoudness = DspTestHarness.measureLoudness(DspTestHarness.StereoBuffer(sumL, sumR, sr))
        assertTrue(
            "Expected no volume boost surge during VOCAL_HANDOFF_POCKET (maxShortTerm=${mixLoudness.maxShortTermLufs}, base=$baselineLufs)",
            mixLoudness.maxShortTermLufs <= baselineLufs + 1.5,
        )
    }

    @Test
    fun `AutoDjStyle preference parsing defaults to DYNAMIC`() {
        assertEquals(AutoDjStyle.SMOOTH, AutoDjStyle.fromPreferenceKey("smooth"))
        assertEquals(AutoDjStyle.DYNAMIC, AutoDjStyle.fromPreferenceKey("DYNAMIC"))
        assertEquals(AutoDjStyle.IMPACT, AutoDjStyle.fromPreferenceKey("impact"))
        assertEquals(AutoDjStyle.DEFAULT, AutoDjStyle.fromPreferenceKey(null))
        assertEquals(AutoDjStyle.DEFAULT, AutoDjStyle.fromPreferenceKey("unknown"))
    }

    @Test
    fun `PHRASE_DROP_SWAP activates on rhythmic tracks in DYNAMIC and IMPACT with resonant HPF, echo freeze, and drop cut`() {
        val outGrid = syntheticGrid(bpm = 124.0, startSec = 140.0, beatCount = 80)
        val inGrid = syntheticGrid(bpm = 125.0, startSec = 0.0, beatCount = 80)
        // Medium outro (7 s) + incoming drop at 14 s -> PHRASE_DROP_SWAP in DYNAMIC/IMPACT, VOCAL_HANDOFF_POCKET in SMOOTH.
        val outAnalysis =
            TrackWindowAnalysis(
                beatGrid = outGrid,
                lastVocalEndMs = 173_000L,
                camelotKey = 7,
                keyConfidence = 0.80f,
                energyCurve = constantCurve(80, 0.80f),
                vocalCurve = ByteArray(80) { if (it < 66) 200.toByte() else 10 },
                percCurve = constantCurve(80, 0.65f),
                curveStartMs = 140_000L,
            )
        val inAnalysis =
            TrackWindowAnalysis(
                beatGrid = inGrid,
                firstAudibleMs = 0L,
                inVocalEntryMs = 16_000L,
                inFullDropMs = 14_000L,
                camelotKey = 8,
                keyConfidence = 0.80f,
                energyCurve = ByteArray(80) { if (it < 28) 90.toByte() else 220.toByte() },
                vocalCurve = ByteArray(80) { if (it >= 32) 200.toByte() else 10 },
                percCurve = constantCurve(80, 0.65f),
                curveStartMs = 0L,
            )

        val dynamicPlan = DjTransitionPlanner.plan(180_000L, 200_000L, 8_000L, outAnalysis, inAnalysis, AutoDjStyle.DYNAMIC)!!
        assertEquals(TransitionArchetype.PHRASE_DROP_SWAP, dynamicPlan.archetype)
        assertTrue("Expected drop-aligned cueing in DYNAMIC", dynamicPlan.dropAlignedCue)
        assertTrue("Expected incoming cue skipped weak intro (got ${dynamicPlan.inStartMs} ms)", dynamicPlan.inStartMs >= 2_000L)

        // Verify resonant HPF tension sweep + echo freeze charge right before commit, then crisp drop cut after commit.
        val preDrop = (dynamicPlan.commitProgress - 0.08f).coerceIn(0.2f, 0.8f)
        val (outPre, inPre) = DjTransitionPlanner.evaluateDspFrame(dynamicPlan, preDrop, 1f, 1f)
        assertEquals(DjDeckDspProcessor.Params.SVF_HIGH_PASS, outPre.svfMode)
        assertTrue("Expected resonant HPF Q > 1.0 during build", outPre.svfQ > 1.0f)
        assertTrue("Expected high echo send during build", outPre.echoSendGain >= 0.30f)
        assertEquals("Incoming sub-bass must wait until Beat 1 drop", 0f, inPre.lowGain, 0.05f)

        val postDrop = (dynamicPlan.commitProgress + 0.08f).coerceAtMost(0.95f)
        val (outPost, inPost) = DjTransitionPlanner.evaluateDspFrame(dynamicPlan, postDrop, 1f, 1f)
        assertEquals("Outgoing dry must drop-cut to 0 after Beat 1", 0f, outPost.dryFader, 0.02f)
        assertTrue("Echo wet tail must float over B's drop", outPost.echoWetReturnGain >= 0.25f)
        assertEquals("Incoming bass must slam to 1.0 on Beat 1", 1f, inPost.lowGain, 0.01f)

        // SMOOTH style must respect the full intro without cue-skipping or PHRASE_DROP_SWAP.
        val smoothPlan = DjTransitionPlanner.plan(180_000L, 200_000L, 8_000L, outAnalysis, inAnalysis, AutoDjStyle.SMOOTH)!!
        assertFalse(smoothPlan.dropAlignedCue)
        assertEquals(TransitionArchetype.VOCAL_HANDOFF_POCKET, smoothPlan.archetype)
    }

    @Test
    fun `structural exit anticipates long post-chorus outro in DYNAMIC and IMPACT without cutting vocals`() {
        val outGrid = syntheticGrid(bpm = 122.0, startSec = 140.0, beatCount = 120)
        val inGrid = syntheticGrid(bpm = 122.0, startSec = 0.0, beatCount = 80)
        // Track A (200 s): chorus peaks until 165 s (lastVocalEndMs = 165 s), followed by 35 s lower-energy outro.
        val outEnergy = ByteArray(120) { idx -> if (idx < 50) 220.toByte() else 140.toByte() }
        val outAnalysis =
            TrackWindowAnalysis(
                beatGrid = outGrid,
                lastVocalEndMs = 165_000L,
                camelotKey = 7,
                keyConfidence = 0.80f,
                energyCurve = outEnergy,
                vocalCurve = ByteArray(120) { if (it < 50) 210.toByte() else 10 },
                percCurve = constantCurve(120, 0.62f),
                curveStartMs = 140_000L,
            )
        val inAnalysis =
            TrackWindowAnalysis(
                beatGrid = inGrid,
                firstAudibleMs = 0L,
                inVocalEntryMs = 8_000L,
                inFullDropMs = 8_000L,
                camelotKey = 7,
                keyConfidence = 0.80f,
                energyCurve = constantCurve(80, 0.80f),
                vocalCurve = ByteArray(80) { if (it >= 16) 210.toByte() else 10 },
                percCurve = constantCurve(80, 0.62f),
                curveStartMs = 0L,
            )

        val impactPlan = DjTransitionPlanner.plan(200_000L, 190_000L, 8_000L, outAnalysis, inAnalysis, AutoDjStyle.IMPACT)!!
        assertTrue("Expected IMPACT to use early structural exit", impactPlan.structuralExitUsed)
        assertTrue(
            "Expected IMPACT to exit well before the final 10 s (outStartMs=${impactPlan.outStartMs})",
            impactPlan.outStartMs <= 178_000L,
        )
        assertEquals("Vocals must never overlap", 0L, impactPlan.vocalOverlapMs)

        val smoothPlan = DjTransitionPlanner.plan(200_000L, 190_000L, 8_000L, outAnalysis, inAnalysis, AutoDjStyle.SMOOTH)!!
        assertFalse("SMOOTH must never cut early structurally", smoothPlan.structuralExitUsed)
    }

    @Test
    fun `recalibrated fade detection keeps DJ effects on percussive club outro with moderate slope`() {
        val outGrid = syntheticGrid(bpm = 126.0, startSec = 150.0, beatCount = 60)
        val inGrid = syntheticGrid(bpm = 126.0, startSec = 0.0, beatCount = 60)
        // Club track dropping layers (-0.58 dB/s) with strong percussion (0.68) -> NOT a studio fade ballad!
        val clubOut =
            TrackWindowAnalysis(
                beatGrid = outGrid,
                lastVocalEndMs = 166_000L,
                naturalFadeSlopeDb = -0.58f,
                camelotKey = 7,
                keyConfidence = 0.80f,
                energyCurve = constantCurve(60, 0.72f),
                vocalCurve = ByteArray(60) { if (it < 32) 200.toByte() else 10 },
                percCurve = constantCurve(60, 0.68f),
                curveStartMs = 150_000L,
            )
        val clubIn =
            TrackWindowAnalysis(
                beatGrid = inGrid,
                inVocalEntryMs = 12_000L,
                inFullDropMs = 8_000L,
                camelotKey = 7,
                keyConfidence = 0.80f,
                energyCurve = constantCurve(60, 0.78f),
                vocalCurve = ByteArray(60) { if (it >= 24) 200.toByte() else 10 },
                percCurve = constantCurve(60, 0.68f),
                curveStartMs = 0L,
            )

        val plan = DjTransitionPlanner.plan(180_000L, 180_000L, 8_000L, clubOut, clubIn, AutoDjStyle.DYNAMIC)!!
        assertFalse("Percussive club outro with -0.58 dB/s must not disable DJ effects", plan.isFadeAware)
        assertTrue(
            "Expected club archetype instead of NATURAL_FADEOUT_BRIDGE, got ${plan.archetype}",
            plan.archetype == TransitionArchetype.LONG_CLUB_BLEND || plan.archetype == TransitionArchetype.PHRASE_DROP_SWAP,
        )
    }

    @Test
    fun `automatic outro beat loop activates on short instrumental outro without capturing vocals`() {
        val outGrid = syntheticGrid(bpm = 120.0, startSec = 150.0, beatCount = 60)
        val inGrid = syntheticGrid(bpm = 120.0, startSec = 0.0, beatCount = 60)
        // Short 4.5 s instrumental outro (lastVocalEndMs = 175.5 s of 180 s), 12 s instrumental intro on B.
        val outAnalysis =
            TrackWindowAnalysis(
                beatGrid = outGrid,
                lastVocalEndMs = 175_500L,
                camelotKey = 7,
                keyConfidence = 0.80f,
                energyCurve = constantCurve(60, 0.80f),
                vocalCurve = ByteArray(60) { if (it < 51) 210.toByte() else 10 },
                percCurve = constantCurve(60, 0.65f),
                curveStartMs = 150_000L,
            )
        val inAnalysis =
            TrackWindowAnalysis(
                beatGrid = inGrid,
                firstAudibleMs = 0L,
                inVocalEntryMs = 12_000L,
                inFullDropMs = 8_000L,
                camelotKey = 7,
                keyConfidence = 0.80f,
                energyCurve = constantCurve(60, 0.80f),
                vocalCurve = ByteArray(60) { if (it >= 24) 200.toByte() else 10 },
                percCurve = constantCurve(60, 0.65f),
                curveStartMs = 0L,
            )

        val plan = DjTransitionPlanner.plan(180_000L, 190_000L, 8_000L, outAnalysis, inAnalysis, AutoDjStyle.DYNAMIC)!!
        assertTrue("Expected automatic outro beat loop for short 4.5 s outro", plan.useOutroLoop)
        assertTrue("Expected loop length around 1 bar (2000 ms @ 120 BPM)", plan.outroLoopLengthMs in 1_800f..2_200f)
        val loopStartAbsMs = plan.outStartMs + (plan.mixDurationMs * plan.outroLoopStartProgress).toLong()
        assertTrue(
            "Outro loop must lock after last vocal + 1 bar (loopStartAbsMs=$loopStartAbsMs)",
            loopStartAbsMs >= 175_500L + 2_000L,
        )

        // Verify DSP params engage outroLoopActive at loopStartProgress and keep it off before!
        val (beforeLoop, _) = DjTransitionPlanner.evaluateDspFrame(plan, (plan.outroLoopStartProgress - 0.10f).coerceAtLeast(0f), 1f, 1f)
        val (duringLoop, _) = DjTransitionPlanner.evaluateDspFrame(plan, (plan.outroLoopStartProgress + 0.05f).coerceAtMost(0.95f), 1f, 1f)
        assertFalse(beforeLoop.outroLoopActive)
        assertTrue(duringLoop.outroLoopActive)
    }

    @Test
    fun `vinyl brake activates on FILTER_DROP_SLAM for large BPM jumps in IMPACT and DYNAMIC`() {
        val slamOut =
            TrackWindowAnalysis(
                beatGrid = syntheticGrid(bpm = 132.0, startSec = 150.0, beatCount = 60),
                camelotKey = 19,
                keyConfidence = 0.85f,
                energyCurve = constantCurve(60, 0.85f),
                vocalCurve = constantCurve(60, 0.05f),
                percCurve = constantCurve(60, 0.70f),
                curveStartMs = 150_000L,
            )
        val slamIn =
            TrackWindowAnalysis(
                beatGrid = syntheticGrid(bpm = 90.0, startSec = 0.0, beatCount = 48),
                camelotKey = 13,
                keyConfidence = 0.85f,
                energyCurve = constantCurve(60, 0.85f),
                vocalCurve = constantCurve(60, 0.05f),
                percCurve = constantCurve(60, 0.70f),
                curveStartMs = 0L,
            )

        val impactPlan = DjTransitionPlanner.plan(180_000L, 180_000L, 8_000L, slamOut, slamIn, AutoDjStyle.IMPACT)!!
        assertEquals(TransitionArchetype.FILTER_DROP_SLAM, impactPlan.archetype)
        assertTrue("Expected vinyl brake on large BPM jump slam", impactPlan.useVinylBrake)
        val midBrake = 0.5f * (impactPlan.vinylBrakeStartProgress + impactPlan.vinylBrakeEndProgress)
        val (outBrake, _) = DjTransitionPlanner.evaluateDspFrame(impactPlan, midBrake, 1f, 1f)
        assertTrue("Expected active vinylBrakeProgress during brake window", outBrake.vinylBrakeProgress in 0.2f..0.8f)

        val smoothPlan = DjTransitionPlanner.plan(180_000L, 180_000L, 8_000L, slamOut, slamIn, AutoDjStyle.SMOOTH)!!
        assertFalse("SMOOTH must never engage vinyl brake", smoothPlan.useVinylBrake)
    }

    @Test
    fun `short incoming interlude with rich context never throws IllegalArgumentException`() {
        val outGrid = syntheticGrid(bpm = 122.0, startSec = 140.0, beatCount = 80)
        val inGrid = syntheticGrid(bpm = 122.0, startSec = 0.0, beatCount = 24)
        val outAnalysis =
            TrackWindowAnalysis(
                beatGrid = outGrid,
                lastVocalEndMs = 155_000L,
                camelotKey = 7,
                keyConfidence = 0.80f,
                energyCurve = constantCurve(80, 0.80f),
                vocalCurve = ByteArray(80) { if (it < 30) 200.toByte() else 10 },
                percCurve = constantCurve(80, 0.65f),
                curveStartMs = 140_000L,
            )
        val shortInAnalysis =
            TrackWindowAnalysis(
                beatGrid = inGrid,
                firstAudibleMs = 0L,
                inVocalEntryMs = 10_000L,
                inFullDropMs = 6_000L,
                camelotKey = 7,
                keyConfidence = 0.80f,
                energyCurve = constantCurve(24, 0.75f),
                vocalCurve = constantCurve(24, 0.05f),
                percCurve = constantCurve(24, 0.65f),
                curveStartMs = 0L,
            )
        for (style in AutoDjStyle.entries) {
            val plan = DjTransitionPlanner.plan(180_000L, 12_000L, 8_000L, outAnalysis, shortInAnalysis, style)
            assertNotNull("Expected valid plan for 12 s interlude in $style", plan)
            assertTrue("Expected mixDurationMs >= 2000 ms", plan!!.mixDurationMs >= DjTransitionPlanner.MIN_DJ_DURATION_MS)
        }
    }

    @Test
    fun `drop-aligned phrase snap never jumps forward past Track B vocal entry in DYNAMIC`() {
        val outGrid = syntheticGrid(bpm = 120.0, startSec = 140.0, beatCount = 80)
        val inGrid = syntheticGrid(bpm = 120.0, startSec = 0.0, beatCount = 80)
        val outAnalysis =
            TrackWindowAnalysis(
                beatGrid = outGrid,
                lastVocalEndMs = 172_000L,
                camelotKey = 7,
                keyConfidence = 0.80f,
                energyCurve = constantCurve(80, 0.80f),
                vocalCurve = ByteArray(80) { if (it < 64) 200.toByte() else 10 },
                percCurve = constantCurve(80, 0.65f),
                curveStartMs = 140_000L,
            )
        // Track B has vocal entry at 13.8 s and full drop at 24.0 s: snap must NOT jump forward to 16.0 s!
        val inEnergy = ByteArray(80) { if (it < 48) 80.toByte() else 225.toByte() }
        val inAnalysis =
            TrackWindowAnalysis(
                beatGrid = inGrid,
                firstAudibleMs = 0L,
                inVocalEntryMs = 13_800L,
                inFullDropMs = 24_000L,
                camelotKey = 7,
                keyConfidence = 0.80f,
                energyCurve = inEnergy,
                vocalCurve = ByteArray(80) { if (it >= 28) 210.toByte() else 10 },
                percCurve = constantCurve(80, 0.65f),
                curveStartMs = 0L,
            )
        val plan = DjTransitionPlanner.plan(180_000L, 210_000L, 8_000L, outAnalysis, inAnalysis, AutoDjStyle.DYNAMIC)!!
        assertTrue(
            "inStartMs (${plan.inStartMs} ms) must never skip past Track B vocal entry (13800 ms)",
            plan.inStartMs <= 13_800L,
        )
    }

    @Test
    fun `IMPACT studio fade-out bypass preserves early structural exit even when LONG_CLUB_BLEND is chosen`() {
        val outGrid = syntheticGrid(bpm = 124.0, startSec = 140.0, beatCount = 120)
        val inGrid = syntheticGrid(bpm = 124.0, startSec = 0.0, beatCount = 80)
        val outEnergy = ByteArray(120) { if (it < 44) 225.toByte() else 140.toByte() }
        val outAnalysis =
            TrackWindowAnalysis(
                beatGrid = outGrid,
                lastVocalEndMs = 162_000L,
                naturalFadeSlopeDb = -0.85f,
                camelotKey = 7,
                keyConfidence = 0.80f,
                energyCurve = outEnergy,
                vocalCurve = ByteArray(120) { if (it < 44) 210.toByte() else 10 },
                percCurve = constantCurve(120, 0.65f),
                curveStartMs = 140_000L,
            )
        val inAnalysis =
            TrackWindowAnalysis(
                beatGrid = inGrid,
                firstAudibleMs = 0L,
                inVocalEntryMs = 20_000L,
                camelotKey = 7,
                keyConfidence = 0.80f,
                energyCurve = constantCurve(80, 0.80f),
                vocalCurve = ByteArray(80) { if (it >= 40) 200.toByte() else 10 },
                percCurve = constantCurve(80, 0.65f),
                curveStartMs = 0L,
            )
        val plan = DjTransitionPlanner.plan(200_000L, 200_000L, 8_000L, outAnalysis, inAnalysis, AutoDjStyle.IMPACT)!!
        assertTrue("Expected structuralExitUsed = true", plan.structuralExitUsed)
        assertTrue(
            "Expected mix to finish ahead of natural fade-out end (outEnd=${plan.outStartMs + plan.mixDurationMs})",
            plan.outStartMs + plan.mixDurationMs <= 186_000L,
        )
    }

    @Test
    fun `IMPACT cold fallback without analysis still delivers a real DJ slam instead of a plain crossfade`() {
        val coldSlam = DjTransitionPlanner.plan(180_000L, 190_000L, 8_000L, null, null, AutoDjStyle.IMPACT)!!
        assertEquals(TransitionArchetype.FILTER_DROP_SLAM, coldSlam.archetype)
        assertTrue("Expected echo-out active on IMPACT cold slam", coldSlam.useEchoOut)

        val outGrid = syntheticGrid(bpm = 124.0, startSec = 150.0, beatCount = 60)
        val inGrid = syntheticGrid(bpm = 124.0, startSec = 0.0, beatCount = 60)
        val gridSwap =
            DjTransitionPlanner.plan(
                180_000L,
                190_000L,
                8_000L,
                TrackWindowAnalysis(beatGrid = outGrid),
                TrackWindowAnalysis(beatGrid = inGrid),
                AutoDjStyle.IMPACT,
            )!!
        assertEquals(TransitionArchetype.PHRASE_DROP_SWAP, gridSwap.archetype)
        // Verify real build-vs-drop contrast: B stays teased/filtered before Beat 1, then explodes to 1.0!
        val (outPre, inPre) = DjTransitionPlanner.evaluateDspFrame(gridSwap, gridSwap.commitProgress - 0.12f, 1f, 1f)
        val (_, inPost) = DjTransitionPlanner.evaluateDspFrame(gridSwap, gridSwap.commitProgress + 0.06f, 1f, 1f)
        assertTrue("Expected B held below 0.70 during build tease (got ${inPre.dryFader})", inPre.dryFader <= 0.70f)
        assertEquals(DjDeckDspProcessor.Params.SVF_HIGH_PASS, inPre.svfMode)
        assertTrue("Expected resonant HPF sweep on A during build (Q=${outPre.svfQ})", outPre.svfQ >= 1.5f)
        assertEquals("Expected B full power on Beat 1 drop", 1.0f, inPost.dryFader, 0.01f)
        assertEquals(DjDeckDspProcessor.Params.SVF_BYPASS, inPost.svfMode)
    }
}
