/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj.dsp

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class OutroLooperAndVinylBrakeDspTest {
    private val sr = 48_000

    private fun createProcessor(): DjDeckDspProcessor {
        val bus = SharedTransitionBus()
        val proc = DjDeckDspProcessor(deckIndex = 0, bus = bus)
        proc.configure(AudioProcessor.AudioFormat(sr, 2, C.ENCODING_PCM_16BIT))
        proc.flush(AudioProcessor.StreamMetadata.DEFAULT)
        return proc
    }

    @Test
    fun `outro beat looper sustains audio seamlessly across loop wrap and past END_OF_STREAM`() {
        val proc = createProcessor()
        val block = 512
        val inBuf = ByteBuffer.allocateDirect(block * 4).order(ByteOrder.LITTLE_ENDIAN)

        // Feed 1.5 s of steady 440 Hz tone in AUTO_DJ_FULL so the looper captures >= 1 full 500 ms loop.
        proc.setParams(
            DjDeckDspProcessor.Params(
                mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL,
                dryFader = 1f,
                outroLoopActive = false,
            ),
        )
        var phaseIdx = 0
        val warmupFrames = (1.5 * sr).toInt()
        while (phaseIdx < warmupFrames) {
            val len = minOf(block, warmupFrames - phaseIdx)
            inBuf.clear()
            for (i in 0 until len) {
                val s = (0.45 * sin(2.0 * PI * 440.0 * (phaseIdx + i) / sr) * 32767.0).toInt().toShort()
                inBuf.putShort(s)
                inBuf.putShort(s)
            }
            inBuf.flip()
            proc.queueInput(inBuf)
            proc.output // consume
            phaseIdx += len
        }

        // Engage 500 ms loop and feed 1.2 s of SILENCE as input: output MUST remain full-energy looped tone!
        proc.setParams(
            DjDeckDspProcessor.Params(
                mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL,
                dryFader = 1f,
                outroLoopActive = true,
                outroLoopLengthMs = 500f,
            ),
        )
        val loopTestFrames = (1.2 * sr).toInt()
        val rendered = FloatArray(loopTestFrames)
        var written = 0
        while (written < loopTestFrames) {
            val len = minOf(block, loopTestFrames - written)
            inBuf.clear()
            for (i in 0 until len * 2) inBuf.putShort(0) // live input is silent!
            inBuf.flip()
            proc.queueInput(inBuf)
            val out = proc.output.order(ByteOrder.LITTLE_ENDIAN)
            while (out.remaining() >= 4 && written < loopTestFrames) {
                val l = out.short / 32768f
                out.short // R
                rendered[written++] = l
            }
        }

        var sumSq = 0.0
        var maxStep = 0f
        for (i in 1 until rendered.size) {
            val v = rendered[i]
            assertFalse("NaN detected in looped output", v.isNaN())
            sumSq += v * v
            maxStep = maxOf(maxStep, abs(v - rendered[i - 1]))
        }
        val rms = sqrt(sumSq / rendered.size)
        assertTrue("Expected strong looped tone despite silent input (rms=$rms)", rms > 0.20)
        // A 440 Hz tone at 48 kHz with amplitude 0.45 has max sample-to-sample delta ~0.026; ensure zero click spikes!
        assertTrue("Expected click-free loop wrap seams (maxStep=$maxStep)", maxStep < 0.15f)

        // Now signal END_OF_STREAM while loop is active -> processor must keep emitting looped audio past EOF!
        proc.queueEndOfStream()
        assertFalse("Expected processor not immediately ended while outro loop is active", proc.isEnded)
        val eosSamples = ArrayList<Float>()
        for (chunk in 0 until 20) {
            val out = proc.output.order(ByteOrder.LITTLE_ENDIAN)
            while (out.remaining() >= 4) {
                eosSamples.add(out.short / 32768f)
                out.short
            }
        }
        assertTrue("Expected substantial EOS looped audio frames (got ${eosSamples.size})", eosSamples.size >= 4096)
        val eosRms = sqrt(eosSamples.sumOf { it.toDouble() * it.toDouble() } / eosSamples.size)
        assertTrue("Expected audible looped tail after EOS (eosRms=$eosRms)", eosRms > 0.15)
    }

    @Test
    fun `vinyl brake decelerates tone frequency and lands in clean silence`() {
        val proc = createProcessor()
        val block = 512
        val inBuf = ByteBuffer.allocateDirect(block * 4).order(ByteOrder.LITTLE_ENDIAN)

        // Prime 0.3 s of 880 Hz tone.
        proc.setParams(
            DjDeckDspProcessor.Params(
                mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL,
                dryFader = 1f,
                vinylBrakeProgress = 0f,
            ),
        )
        var sampleCursor = 0
        val primeFrames = (0.3 * sr).toInt()
        while (sampleCursor < primeFrames) {
            val len = minOf(block, primeFrames - sampleCursor)
            inBuf.clear()
            for (i in 0 until len) {
                val s = (0.5 * sin(2.0 * PI * 880.0 * (sampleCursor + i) / sr) * 32767.0).toInt().toShort()
                inBuf.putShort(s)
                inBuf.putShort(s)
            }
            inBuf.flip()
            proc.queueInput(inBuf)
            proc.output
            sampleCursor += len
        }

        // Sweep vinylBrakeProgress 0 -> 1 over 0.5 s.
        val brakeFrames = (0.5 * sr).toInt()
        val outSamples = FloatArray(brakeFrames)
        var written = 0
        while (written < brakeFrames) {
            val len = minOf(block, brakeFrames - written)
            val progress = (written.toFloat() / brakeFrames.toFloat()).coerceIn(0.01f, 1f)
            proc.setParams(
                DjDeckDspProcessor.Params(
                    mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL,
                    dryFader = 1f,
                    vinylBrakeProgress = progress,
                ),
            )
            inBuf.clear()
            for (i in 0 until len) {
                val s = (0.5 * sin(2.0 * PI * 880.0 * (sampleCursor + i) / sr) * 32767.0).toInt().toShort()
                inBuf.putShort(s)
                inBuf.putShort(s)
            }
            inBuf.flip()
            proc.queueInput(inBuf)
            val out = proc.output.order(ByteOrder.LITTLE_ENDIAN)
            while (out.remaining() >= 4 && written < brakeFrames) {
                outSamples[written++] = out.short / 32768f
                out.short
            }
            sampleCursor += len
        }

        // Verify pitch slowdown via zero-crossing rate: first quarter must have significantly higher ZCR than third quarter!
        fun zcr(from: Int, to: Int): Int {
            var c = 0
            for (i in from + 1 until to) {
                if ((outSamples[i - 1] <= 0f && outSamples[i] > 0f) || (outSamples[i - 1] >= 0f && outSamples[i] < 0f)) c++
            }
            return c
        }
        val q = brakeFrames / 4
        val earlyZcr = zcr(0, q)
        val lateZcr = zcr(2 * q, 3 * q)
        assertTrue(
            "Expected vinyl brake to decelerate pitch (earlyZcr=$earlyZcr, lateZcr=$lateZcr)",
            earlyZcr > lateZcr * 2,
        )

        // Final 5% should land quietly near zero without NaN or DC offset.
        var tailSq = 0.0
        val tailStart = (brakeFrames * 0.95).toInt()
        for (i in tailStart until brakeFrames) {
            assertFalse(outSamples[i].isNaN())
            tailSq += outSamples[i] * outSamples[i]
        }
        val tailRms = sqrt(tailSq / (brakeFrames - tailStart))
        assertTrue("Expected quiet landing at end of vinyl brake (tailRms=$tailRms)", tailRms < 0.05)
    }

    @Test
    fun `vinyl brake onset never reads stale ring-buffer audio on first engaged frames`() {
        val brake = VinylBrakeEffect()
        brake.configure(sr)
        // Fill entire 1.2 s ring buffer with +0.9 DC so any unwritten-next-slot read would produce a massive +0.9 jump.
        val fillFrames = (1.3 * sr).toInt()
        for (i in 0 until fillFrames) {
            brake.processStereoFrame(0.9, 0.9, 0.0)
        }
        // Switch input smoothly to silence for 20 ms, then engage brake at p = 0.02 (speed ~0.96).
        for (i in 0 until 960) {
            brake.processStereoFrame(0.0, 0.0, 0.0)
        }
        for (i in 0 until 256) {
            brake.processStereoFrame(0.0, 0.0, 0.02)
            assertTrue(
                "Onset frame $i leaked stale ring-buffer audio (outL=${brake.outL})",
                abs(brake.outL) < 0.01,
            )
        }
    }

    @Test
    fun `EOS echo drain after outro loop release does not jump wet return upward`() {
        val proc = createProcessor()
        val block = 512
        val inBuf = ByteBuffer.allocateDirect(block * 4).order(ByteOrder.LITTLE_ENDIAN)

        // Warm up tone with active echo and loop.
        proc.setParams(
            DjDeckDspProcessor.Params(
                mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL,
                dryFader = 1f,
                echoSendGain = 0.5f,
                echoFeedback = 0.5f,
                echoWetReturnGain = 0.4f,
                echoDelayMs = 250f,
                outroLoopActive = false,
            ),
        )
        var cursor = 0
        val warmup = (1.0 * sr).toInt()
        while (cursor < warmup) {
            val len = minOf(block, warmup - cursor)
            inBuf.clear()
            for (i in 0 until len) {
                val s = (0.45 * sin(2.0 * PI * 440.0 * (cursor + i) / sr) * 32767.0).toInt().toShort()
                inBuf.putShort(s); inBuf.putShort(s)
            }
            inBuf.flip()
            proc.queueInput(inBuf)
            proc.output
            cursor += len
        }
        // Engage loop, then hit EOS, then release loop while echoWetReturnGain fades down to 0.02f.
        proc.setParams(
            DjDeckDspProcessor.Params(
                mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL,
                dryFader = 0.5f,
                echoSendGain = 0.3f,
                echoFeedback = 0.5f,
                echoWetReturnGain = 0.02f,
                echoDelayMs = 250f,
                outroLoopActive = true,
                outroLoopLengthMs = 400f,
            ),
        )
        inBuf.clear()
        for (i in 0 until block * 2) inBuf.putShort(0)
        inBuf.flip()
        proc.queueInput(inBuf)
        proc.output

        proc.queueEndOfStream()
        proc.setParams(
            DjDeckDspProcessor.Params(
                mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL,
                dryFader = 0f,
                echoSendGain = 0f,
                echoFeedback = 0.5f,
                echoWetReturnGain = 0.02f,
                echoDelayMs = 250f,
                outroLoopActive = false,
            ),
        )
        // Consume a couple blocks for smoother to settle at 0.02, then assert no +22 dB spike to 0.5!
        var peakAfterSettle = 0f
        for (chunk in 0 until 12) {
            val out = proc.output.order(ByteOrder.LITTLE_ENDIAN)
            while (out.remaining() >= 4) {
                val l = abs(out.short / 32768f)
                out.short
                if (chunk >= 4) peakAfterSettle = maxOf(peakAfterSettle, l)
            }
        }
        assertTrue(
            "Expected EOS echo wet return to stay quiet at 0.02 instead of jumping to 0.5 (peak=$peakAfterSettle)",
            peakAfterSettle < 0.08f,
        )
    }
}
