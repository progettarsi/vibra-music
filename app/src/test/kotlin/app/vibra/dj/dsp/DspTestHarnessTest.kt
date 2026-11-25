/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj.dsp

import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

@UnstableApi
class DspTestHarnessTest {
    @Test
    fun `sine loudness and transfer measurement are accurate`() {
        val sine = DspTestHarness.stereoSine(freqHz = 1_000.0, durationSec = 2.0, amplitude = 0.5f)
        val rmsDb = DspTestHarness.measureRmsDbfs(sine)
        // 0.5 peak sine -> RMS = 0.5 / sqrt(2) ≈ -9.03 dBFS
        assertEquals(-9.03, rmsDb, 0.15)

        val loudness = DspTestHarness.measureLoudness(sine)
        assertEquals(-6.02, loudness.peakDbfs, 0.1)
        assertTrue(abs(loudness.maxShortTermLufs - loudness.minShortTermLufs) < 0.2)

        val impulse = DspTestHarness.stereoImpulse()
        val unityDb = DspTestHarness.measureTransferDbAt(impulse, impulse, freqHz = 1_000.0)
        assertEquals(0.0, unityDb, 0.01)
    }

    @Test
    fun `click detector flags abrupt step discontinuities`() {
        val clean = DspTestHarness.stereoSine(freqHz = 440.0, durationSec = 0.5, amplitude = 0.5f)
        val cleanClicks = DspTestHarness.detectClicks(clean)
        assertTrue("Clean 440 Hz sine should have tiny sample deltas, got ${cleanClicks.maxSampleDelta}", cleanClicks.maxSampleDelta < 0.05f)

        val popped = DspTestHarness.StereoBuffer(clean.left.copyOf(), clean.right.copyOf(), clean.sampleRate)
        for (i in 10_000 until popped.frameCount) {
            popped.left[i] = (popped.left[i] + 0.65f).coerceIn(-1f, 1f)
        }
        val popClicks = DspTestHarness.detectClicks(popped)
        assertTrue("Artificial pop should be caught, got ${popClicks.maxSampleDelta}", popClicks.maxSampleDelta >= 0.6f)
        assertEquals(10_000, popClicks.maxDeltaFrame)
    }

    @Test
    fun `synthetic scenarios produce expected temporal energy profiles`() {
        val club = DspTestHarness.syntheticClubTrack(bpm = 124.0, durationSec = 10.0, vocalStartSec = 2.0, vocalEndSec = 6.0)
        assertTrue(DspTestHarness.measureRmsDbfs(club, 2.0, 6.0) > DspTestHarness.measureRmsDbfs(club, 7.0, 9.5))

        val ballad = DspTestHarness.syntheticBalladWithNaturalFade(durationSec = 12.0, fadeOutSec = 6.0)
        val bodyDb = DspTestHarness.measureRmsDbfs(ballad, 1.0, 5.0)
        val tailDb = DspTestHarness.measureRmsDbfs(ballad, 9.0, 11.5)
        assertTrue("Natural ballad fade should drop significantly: body=$bodyDb tail=$tailDb", bodyDb - tailDb > 12.0)
    }
}
