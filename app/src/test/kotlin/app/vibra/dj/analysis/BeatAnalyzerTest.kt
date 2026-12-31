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
    fun `beatless melodic intro followed by quantized drums recovers exact BPM and tight jitter`() {
        val sr = DrumMachine.RATE
        val introSec = 18.0
        val drumSec = 27.0
        val total = ((introSec + drumSec) * sr).toInt()
        val out = FloatArray(total)
        val rng = Random(42)
        // Beatless synth pad/chords for 18 s with non-periodic chord swells (real commercial intro shape).
        val chordChangeSec = doubleArrayOf(0.0, 2.3, 5.1, 8.7, 11.4, 14.9)
        var chordIdx = 0
        for (i in 0 until (introSec * sr).toInt()) {
            val t = i.toDouble() / sr
            while (chordIdx + 1 < chordChangeSec.size && t >= chordChangeSec[chordIdx + 1]) chordIdx++
            val localT = t - chordChangeSec[chordIdx]
            val env = (1.0 - exp(-localT * 12.0)) * exp(-localT * 0.4)
            val baseF = 220.0 * (1.0 + 0.12 * (chordIdx % 3))
            out[i] = (0.28 * env * (sin(2 * PI * baseF * t) + 0.6 * sin(2 * PI * baseF * 1.5 * t)) + (rng.nextDouble() - 0.5) * 0.01).toFloat()
        }
        // Quantized 136 BPM drums starting at 18.0 s.
        val drums = DrumMachine(bpm = 136.0, offsetSec = 0.0, seconds = drumSec, seed = 136).render()
        val offsetFrames = (introSec * sr).toInt()
        for (i in drums.indices) {
            if (offsetFrames + i < out.size) out[offsetFrames + i] += drums[i]
        }

        val grid = BeatAnalyzer.analyze(out, sr)
        assertNotNull("Expected beat grid despite 18 s beatless intro", grid)
        grid!!
        val ratio = grid.bpm / 136.0
        assertTrue("Expected ~136 BPM (or half-time), got ${grid.bpm}", abs(ratio - 1.0) < 0.008 || abs(ratio - 0.5) < 0.008)
        assertTrue("Expected tight jitter < 10 ms on locked drums, got ${grid.gridJitterMs} ms", grid.gridJitterMs < 10.0)
        assertTrue("Expected beatmatchable grid (conf=${grid.confidence}, jitter=${grid.gridJitterMs})", grid.isBeatMatchable)
    }

    @Test
    fun `vocal-heavy quantized track with beatless outro stays beatmatchable`() {
        val sr = DrumMachine.RATE
        val drumSec = 30.0
        val outroSec = 12.0
        val total = ((drumSec + outroSec) * sr).toInt()
        val drums = DrumMachine(bpm = 128.0, offsetSec = 0.25, seconds = drumSec, seed = 99).render()
        val out = FloatArray(total)
        val rng = Random(77)
        for (i in out.indices) {
            val t = i.toDouble() / sr
            val d = if (i < drums.size) drums[i].toDouble() else 0.0
            // Loud non-periodic formant vocal syllables across 350-1800 Hz + trailing vocal pad in outro.
            val syllRate = 4.3 + 1.1 * sin(2 * PI * 0.37 * t)
            val syllEnv = maxOf(0.0, sin(2 * PI * syllRate * t))
            val vocal = 0.42 * syllEnv * (sin(2 * PI * 480.0 * t) + 0.7 * sin(2 * PI * 1150.0 * t)) * (if (t > drumSec) 0.55 else 1.0)
            out[i] = (d + vocal + (rng.nextDouble() - 0.5) * 0.015).toFloat().coerceIn(-1f, 1f)
        }

        val grid = BeatAnalyzer.analyze(out, sr)
        assertNotNull(grid)
        grid!!
        val ratio = grid.bpm / 128.0
        assertTrue("Expected ~128 BPM (or half-time), got ${grid.bpm}", abs(ratio - 1.0) < 0.008 || abs(ratio - 0.5) < 0.008)
        assertTrue("Expected beatmatchable grid on vocal-heavy track (conf=${grid.confidence}, jitter=${grid.gridJitterMs})", grid.isBeatMatchable)
    }

    @Test
    fun `continuously drifting rubato track is not falsely marked beatmatchable`() {
        val sr = DrumMachine.RATE
        val sec = 35.0
        val out = FloatArray((sec * sr).toInt())
        val rng = Random(123)
        // Continuous rubato tempo drift from 92 BPM -> 114 BPM -> 86 BPM (no straight studio grid).
        var t = 0.4
        var idx = 0
        while (t < sec - 0.5) {
            val localBpm = 100.0 + 14.0 * sin(2 * PI * t / 18.0) + (rng.nextDouble() - 0.5) * 5.0
            val start = (t * sr).roundToInt()
            val len = (0.14 * sr).toInt()
            for (i in 0 until len) {
                val pos = start + i
                if (pos !in out.indices) break
                val s = i.toDouble() / sr
                val f = 330.0 * (1.0 + 0.06 * (idx % 4))
                out[pos] += (0.45 * sin(2 * PI * f * s) * exp(-s * 14.0)).toFloat()
            }
            t += 60.0 / localBpm
            idx++
        }
        val grid = BeatAnalyzer.analyze(out, sr)
        assertTrue(
            "Rubato drifting track must NOT be beatmatchable (got bpm=${grid?.bpm}, conf=${grid?.confidence}, jitter=${grid?.gridJitterMs})",
            grid == null || !grid.isBeatMatchable,
        )
    }

    @Test
    fun `high-jitter 25ms gaussian live drummer is not falsely promoted to beatmatchable`() {
        val sr = DrumMachine.RATE
        val sec = 45.0
        val out = FloatArray((sec * sr).toInt())
        val rng = Random(2026)
        val period = 60.0 / 120.0
        var beat = 0
        while (true) {
            // Box-Muller Gaussian timing jitter with sigma = 25 ms
            val u1 = rng.nextDouble().coerceAtLeast(1e-9)
            val u2 = rng.nextDouble()
            val gauss = kotlin.math.sqrt(-2.0 * kotlin.math.ln(u1)) * kotlin.math.cos(2.0 * PI * u2)
            val t = 0.5 + beat * period + gauss * 0.025
            if (t >= sec - 0.2) break
            val start = (t * sr).roundToInt().coerceAtLeast(0)
            val len = (0.12 * sr).toInt()
            for (i in 0 until len) {
                val pos = start + i
                if (pos !in out.indices) break
                val s = i.toDouble() / sr
                val f = 55.0 + 65.0 * exp(-s * 28.0)
                out[pos] += (0.85 * sin(2 * PI * f * s) * exp(-s * 18.0)).toFloat()
            }
            beat++
        }
        val grid = BeatAnalyzer.analyze(out, sr)
        assertTrue(
            "25 ms Gaussian jitter live drummer must NOT be beatmatchable (got conf=${grid?.confidence}, jitter=${grid?.gridJitterMs})",
            grid == null || !grid.isBeatMatchable,
        )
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
