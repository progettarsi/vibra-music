/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import app.vibra.dj.analysis.BeatGrid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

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
        assertTrue(plan.useBassSwap)
        // 124 / 120 = 1.0333
        assertEquals(124f / 120f, plan.initialIncomingSpeed, 0.005f)
        // Mix duration should be a multiple of 4 beats (~16 beats at 124 BPM ≈ 7742 ms)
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
    fun `falls back to F1 bass-swap without tempo stretch when BPMs are too far apart`() {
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
        assertTrue(plan.useBassSwap)
        assertEquals(1.0f, plan.initialIncomingSpeed, 0.0001f)
        assertEquals(1_500L, plan.inStartMs)
        // Starts 8s before the 176s quiet tail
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
    fun `BassSwapAudioProcessor attenuates 60Hz bass and preserves 2kHz highs`() {
        val sr = 48_000
        val frames = sr / 2 // 0.5 s so filter + 15 ms ramp settle completely
        val processor = BassSwapAudioProcessor()
        processor.configure(AudioProcessor.AudioFormat(sr, 1, C.ENCODING_PCM_16BIT))
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        processor.bassGain = 0f

        fun processSineRms(freqHz: Double): Double {
            processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
            processor.bassGain = 0f
            val buf = ByteBuffer.allocateDirect(frames * 2).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until frames) {
                val s = (sin(2.0 * PI * freqHz * i / sr) * 16_000.0).toInt().toShort()
                buf.putShort(s)
            }
            buf.flip()
            processor.queueInput(buf)
            val out = processor.output
            // Measure RMS on the second half after ramp settles
            var sumSq = 0.0
            val skip = frames / 2
            var count = 0
            for (i in 0 until frames) {
                val v = out.short.toDouble()
                if (i >= skip) {
                    sumSq += v * v
                    count++
                }
            }
            return sqrt(sumSq / count)
        }

        val bassRms = processSineRms(60.0)
        val highRms = processSineRms(2_000.0)
        // 60 Hz should be strongly attenuated (< 15% of 2 kHz amplitude)
        assertTrue("Expected 60Hz ($bassRms) << 2kHz ($highRms)", bassRms < highRms * 0.15)
        // 2 kHz should stay close to input sine RMS (~11313)
        assertTrue("Expected 2kHz ($highRms) preserved near 11313", abs(highRms - 11_313.0) < 1_000.0)
    }
}
