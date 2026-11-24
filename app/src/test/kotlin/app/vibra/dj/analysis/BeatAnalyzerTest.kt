/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.dj.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

class BeatAnalyzerTest {
    @Test
    fun `finds tempo and phase of steady drum patterns`() {
        for (bpm in listOf(90.0, 100.0, 120.0, 124.0, 128.0, 140.0)) {
            val offset = 0.37
            val audio = DrumMachine(bpm, offsetSec = offset, seconds = 40.0, seed = bpm.toInt()).render()
            val grid = BeatAnalyzer.analyze(audio, DrumMachine.RATE)
            assertNotNull("no grid at $bpm", grid)
            grid!!
            val ratio = grid.bpm / bpm
            assertTrue("bpm $bpm read as ${grid.bpm}", abs(ratio - 1.0) < 0.003)
            assertPhase(grid, bpm, offset, toleranceMs = 12.0)
            assertTrue("jitter ${grid.gridJitterMs} ms at $bpm", grid.gridJitterMs < 8.0)
            assertTrue("steady $bpm not matchable (conf ${grid.confidence})", grid.isBeatMatchable)
        }
    }

    @Test
    fun `fast tempos are found at the tempo or exactly half of it`() {
        for (bpm in listOf(160.0, 174.0)) {
            val audio = DrumMachine(bpm, offsetSec = 0.1, seconds = 40.0, seed = 7).render()
            val grid = BeatAnalyzer.analyze(audio, DrumMachine.RATE)!!
            val ratio = grid.bpm / bpm
            assertTrue("bpm $bpm read as ${grid.bpm}", abs(ratio - 1.0) < 0.003 || abs(ratio - 0.5) < 0.0015)
        }
    }

    @Test
    fun `finds the bar start from the accented kick`() {
        val audio = DrumMachine(122.0, offsetSec = 0.5, seconds = 40.0, seed = 3).render()
        val grid = BeatAnalyzer.analyze(audio, DrumMachine.RATE)!!
        assertTrue(grid.downbeat >= 0)
        val beatIndex = ((grid.beatsSec[grid.downbeat] - 0.5) / (60.0 / 122.0)).roundToInt()
        assertEquals("downbeat lands on beat $beatIndex", 0, beatIndex % 4)
    }

    @Test
    fun `leading silence does not shift the grid`() {
        val audio = DrumMachine(128.0, offsetSec = 3.0, seconds = 35.0, seed = 11).render()
        val grid = BeatAnalyzer.analyze(audio, DrumMachine.RATE)!!
        assertTrue(abs(grid.bpm - 128.0) < 0.3)
        assertTrue("first tracked beat ${grid.beatsSec.first()}", grid.beatsSec.first() > 2.9)
        assertPhase(grid, 128.0, 3.0, toleranceMs = 12.0)
    }

    @Test
    fun `too short or silent audio gives no grid`() {
        assertNull(BeatAnalyzer.analyze(FloatArray(DrumMachine.RATE), DrumMachine.RATE))
        val silent = BeatAnalyzer.analyze(FloatArray(DrumMachine.RATE * 20), DrumMachine.RATE)
        assertTrue(silent == null || !silent.isBeatMatchable)
    }

    @Test
    fun `fft matches a known sine`() {
        val n = 64
        val re = DoubleArray(n) { sin(2 * PI * 5 * it / n) }
        val im = DoubleArray(n)
        Fft(n).transform(re, im)
        assertEquals(n / 2.0, abs(im[5]), 1e-9)
        assertEquals(0.0, re[3], 1e-9)
    }

    private fun assertPhase(grid: BeatGrid, bpm: Double, offset: Double, toleranceMs: Double) {
        val period = 60.0 / bpm
        // Every tracked beat should sit on a true beat (or on every other one when read at half tempo).
        var worst = 0.0
        for (beat in grid.beatsSec) {
            val k = ((beat - offset) / period).roundToInt()
            worst = maxOf(worst, abs(beat - (offset + k * period)))
        }
        assertTrue("beats off by ${worst * 1000} ms at $bpm", worst * 1000 < toleranceMs)
        val gridError = abs(grid.nearestGridBeatSec(offset + 20 * period) - (offset + 20 * period))
        assertTrue("grid off by ${gridError * 1000} ms at $bpm", gridError * 1000 < toleranceMs)
    }
}

/** A tiny drum machine: accented kick on 1, kick on 3, snare on 2 and 4, hi-hat on eighths, a quiet noise bed. */
internal class DrumMachine(
    private val bpm: Double,
    private val offsetSec: Double,
    private val seconds: Double,
    seed: Int,
) {
    private val random = Random(seed)

    fun render(): FloatArray {
        val out = FloatArray((seconds * RATE).toInt())
        for (i in out.indices) out[i] = (random.nextFloat() - 0.5f) * 0.02f
        val period = 60.0 / bpm
        var beat = 0
        while (true) {
            val t = offsetSec + beat * period
            if (t >= seconds) break
            when (beat % 4) {
                0 -> kick(out, t, 1.0)
                2 -> kick(out, t, 0.55)
                else -> snare(out, t)
            }
            hat(out, t, 0.25)
            hat(out, t + period / 2, 0.15)
            beat++
        }
        return out
    }

    private fun kick(out: FloatArray, t: Double, gain: Double) = hit(out, t, 0.15) { s ->
        val freq = 50.0 + 70.0 * exp(-s * 30.0)
        gain * sin(2 * PI * freq * s) * exp(-s * 18.0)
    }

    private fun snare(out: FloatArray, t: Double) = hit(out, t, 0.12) { s ->
        0.5 * (random.nextDouble() * 2 - 1) * exp(-s * 30.0) + 0.2 * sin(2 * PI * 190 * s) * exp(-s * 25.0)
    }

    private fun hat(out: FloatArray, t: Double, gain: Double) {
        var last = 0.0
        hit(out, t, 0.04) { s ->
            val noise = random.nextDouble() * 2 - 1
            val high = noise - last // crude high-pass
            last = noise
            gain * high * exp(-s * 90.0)
        }
    }

    private inline fun hit(out: FloatArray, t: Double, length: Double, sample: (Double) -> Double) {
        val start = (t * RATE).roundToInt()
        val count = (length * RATE).toInt()
        for (i in 0 until count) {
            val index = start + i
            if (index !in out.indices) break
            out[index] += sample(i.toDouble() / RATE).toFloat()
        }
    }

    companion object {
        const val RATE = 44_100
    }
}
