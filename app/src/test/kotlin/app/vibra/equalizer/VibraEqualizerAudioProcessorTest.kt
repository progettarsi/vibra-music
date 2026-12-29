/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.equalizer

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import app.vibra.dj.dsp.DspTestHarness
import app.vibra.equalizer.dsp.BiquadFilter
import app.vibra.equalizer.dsp.EqDspParams
import app.vibra.equalizer.dsp.VibraEqualizerAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import moe.rukamori.archivetune.playback.EqSettings
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@UnstableApi
class VibraEqualizerAudioProcessorTest {

    @Test
    fun configure_alwaysActiveWhenDisabled_andRejectsUnsupportedFormats() {
        val engine = VibraEqualizerEngine()
        val processor = VibraEqualizerAudioProcessor(engine)

        val supported = listOf(
            AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT),
            AudioProcessor.AudioFormat(44_100, 1, C.ENCODING_PCM_16BIT),
            AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_24BIT),
            AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_32BIT),
            AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT),
        )
        for (format in supported) {
            val out = processor.configure(format)
            assertEquals(format, out)
            assertTrue("Processor must stay active even when EQ is disabled", processor.isActive)
        }

        assertEquals(
            AudioProcessor.AudioFormat.NOT_SET,
            processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_24BIT_BIG_ENDIAN)),
        )
        assertEquals(
            AudioProcessor.AudioFormat.NOT_SET,
            processor.configure(AudioProcessor.AudioFormat(48_000, 6, C.ENCODING_PCM_16BIT)),
        )
    }

    @Test
    fun bypass_disabledAndFlat_areBitExact() {
        val engine = VibraEqualizerEngine()
        val processor = VibraEqualizerAudioProcessor(engine)
        val inputBytes = ByteArray(1024) { i -> ((i * 73 + 19) and 0xFF).toByte() }

        // 1. Disabled
        processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        val outDisabled = runSingleBuffer(processor, inputBytes)
        assertArrayEquals("Disabled EQ must be bit-exact bypass", inputBytes, outDisabled)

        // 2. Enabled but Flat
        engine.applyLiveSettings(flatSettings(enabled = true))
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        val outFlat = runSingleBuffer(processor, inputBytes)
        assertArrayEquals("Flat EQ must be bit-exact bypass", inputBytes, outFlat)
    }

    @Test
    fun fftResponse_all10IsoBands_withinHalfDb_at44k1And48k() {
        val sampleRates = listOf(44_100, 48_000)
        val testGainsDb = listOf(6.0, -6.0)
        val fftSize = 16_384

        for (sr in sampleRates) {
            for (bandIdx in 0 until EqDspParams.BAND_COUNT) {
                val freqHz = EqDspParams.ISO_10_BAND_FREQUENCIES_HZ[bandIdx].toDouble()
                for (gainDb in testGainsDb) {
                    val amplitude = if (gainDb > 0.0) 0.35f else 0.7f
                    val impulse = DspTestHarness.stereoImpulse(frames = fftSize, impulseFrame = 256, amplitude = amplitude, sampleRate = sr)
                    val gains = DoubleArray(EqDspParams.BAND_COUNT)
                    gains[bandIdx] = gainDb
                    val params = EqDspParams(
                        enabled = true,
                        bandGainsDb = gains,
                        bassBoostDb = 0.0,
                        virtualizerAmount = 0.0,
                        outputGainDb = 0.0,
                        autoHeadroomEnabled = false,
                    )
                    val processor = VibraEqualizerAudioProcessor { params }
                    val output = DspTestHarness.processStereo(processor, impulse, blockFrames = 512)
                    val measuredDb = DspTestHarness.measureTransferDbAt(impulse, output, freqHz, fftSize)

                    val expectedDb =
                        when (bandIdx) {
                            0 -> BiquadFilter().apply {
                                configureLowShelf(sr.toDouble(), freqHz, EqDspParams.SHELF_Q, gainDb)
                            }.magnitudeDbAt(freqHz, sr.toDouble())
                            EqDspParams.BAND_COUNT - 1 -> BiquadFilter().apply {
                                configureHighShelf(sr.toDouble(), freqHz, EqDspParams.SHELF_Q, gainDb)
                            }.magnitudeDbAt(freqHz, sr.toDouble())
                            else -> gainDb
                        }

                    assertEquals(
                        "Band $bandIdx (${freqHz} Hz) at $sr Hz, target $gainDb dB (expected $expectedDb dB, got $measuredDb dB)",
                        expectedDb,
                        measuredDb,
                        0.5,
                    )
                }
            }
        }
    }

    @Test
    fun bassBoost_boostsLows_preserves1kHz_andApplies15HzSubsonicHpf() {
        val sr = 48_000
        val fftSize = 16_384
        val impulse = DspTestHarness.stereoImpulse(frames = fftSize, impulseFrame = 256, amplitude = 0.2f, sampleRate = sr)
        val params = EqDspParams(
            enabled = true,
            bandGainsDb = DoubleArray(EqDspParams.BAND_COUNT),
            bassBoostDb = 9.0,
            virtualizerAmount = 0.0,
            outputGainDb = 0.0,
            autoHeadroomEnabled = false,
        )
        val processor = VibraEqualizerAudioProcessor { params }
        val output = DspTestHarness.processStereo(processor, impulse, blockFrames = 512)

        val gain60Hz = DspTestHarness.measureTransferDbAt(impulse, output, 60.0, fftSize)
        val gain1kHz = DspTestHarness.measureTransferDbAt(impulse, output, 1000.0, fftSize)
        assertTrue("Expected significant boost at 60 Hz, got $gain60Hz dB", gain60Hz in 5.5..9.5)
        assertEquals("1 kHz must remain flat during Bass Boost", 0.0, gain1kHz, 0.5)

        // Verify analytical 15 Hz HPF attenuation at 31 Hz is tiny (~ -0.23 dB) and strong at 8 Hz
        val hpf = BiquadFilter().apply { configureHighPass(sr.toDouble(), EqDspParams.SUBSONIC_HPF_HZ, EqDspParams.SHELF_Q) }
        assertEquals(-0.23, hpf.magnitudeDbAt(31.0, sr.toDouble()), 0.15)
        assertTrue("Subsonic 8 Hz should be strongly attenuated", hpf.magnitudeDbAt(8.0, sr.toDouble()) < -10.0)
    }

    @Test
    fun virtualizer_widensHighFrequencySide_andKeepsLowBassMonoCoherent() {
        val sr = 48_000
        val highStereo = DspTestHarness.stereoSine(freqHz = 2_000.0, durationSec = 0.3, amplitude = 0.3f, sampleRate = sr, sideGain = 0.4f)
        val lowStereo = DspTestHarness.stereoSine(freqHz = 70.0, durationSec = 0.3, amplitude = 0.3f, sampleRate = sr, sideGain = 0.4f)

        val params = EqDspParams(
            enabled = true,
            bandGainsDb = DoubleArray(EqDspParams.BAND_COUNT),
            bassBoostDb = 0.0,
            virtualizerAmount = 1.0,
            outputGainDb = 0.0,
            autoHeadroomEnabled = false,
        )

        val outHigh = DspTestHarness.processStereo(VibraEqualizerAudioProcessor { params }, highStereo)
        val outLow = DspTestHarness.processStereo(VibraEqualizerAudioProcessor { params }, lowStereo)

        val inHighSide = measureSideRms(highStereo)
        val outHighSide = measureSideRms(outHigh)
        val inLowSide = measureSideRms(lowStereo)
        val outLowSide = measureSideRms(outLow)

        assertTrue(
            "Virtualizer should boost high-frequency Side energy ($outHighSide vs $inHighSide)",
            outHighSide > inHighSide * 1.6,
        )
        val lowRatio = outLowSide / max(inLowSide, 1e-6)
        assertTrue(
            "Virtualizer must keep low bass (<120 Hz) un-widened (ratio=$lowRatio)",
            lowRatio in 0.75..1.10,
        )
    }

    @Test
    fun autoHeadroom_negativeOutputGain_andLimiterCeiling() {
        val sr = 48_000
        val fullScaleSine = DspTestHarness.stereoSine(freqHz = 1_000.0, durationSec = 0.25, amplitude = 0.95f, sampleRate = sr)

        // 1. Auto-Headroom genuinely attenuates a +15 dB boost so peak stays below clipping
        val boostedGains = DoubleArray(EqDspParams.BAND_COUNT).apply { this[5] = 15.0 }
        val autoHeadroomParams = EqDspParams(
            enabled = true,
            bandGainsDb = boostedGains,
            bassBoostDb = 0.0,
            virtualizerAmount = 0.0,
            outputGainDb = 0.0,
            autoHeadroomEnabled = true,
        )
        assertTrue(
            "Precomputed auto-headroom should be around -15 dB",
            autoHeadroomParams.autoHeadroomDbForSampleRate(sr) in -16.0..-14.0,
        )
        val outHeadroom = DspTestHarness.processStereo(VibraEqualizerAudioProcessor { autoHeadroomParams }, fullScaleSine)
        val headroomPeak = measurePeakLinear(outHeadroom)
        assertTrue("Auto-headroom output should stay below 0.98 without hard clipping, got $headroomPeak", headroomPeak <= 0.98)

        // 2. Negative Output Gain genuinely attenuates (unlike legacy LoudnessEnhancer)
        val negGainParams = EqDspParams(
            enabled = true,
            bandGainsDb = DoubleArray(EqDspParams.BAND_COUNT),
            bassBoostDb = 0.0,
            virtualizerAmount = 0.0,
            outputGainDb = -6.0,
            autoHeadroomEnabled = false,
        )
        val inRms = DspTestHarness.measureRmsDbfs(fullScaleSine, startSec = 0.05)
        val outNeg = DspTestHarness.processStereo(VibraEqualizerAudioProcessor { negGainParams }, fullScaleSine)
        val outNegRms = DspTestHarness.measureRmsDbfs(outNeg, startSec = 0.05)
        assertEquals("Negative output gain must attenuate by ~6 dB", -6.0, outNegRms - inRms, 0.4)

        // 3. Extreme boost + positive output gain stays strictly <= -0.2 dBFS (<= 0.977 linear)
        val extremeParams = EqDspParams(
            enabled = true,
            bandGainsDb = boostedGains,
            bassBoostDb = 9.0,
            virtualizerAmount = 0.0,
            outputGainDb = 12.0,
            autoHeadroomEnabled = false,
        )
        val outExtreme = DspTestHarness.processStereo(VibraEqualizerAudioProcessor { extremeParams }, fullScaleSine)
        val extremePeakDbfs = 20.0 * log10(max(measurePeakLinear(outExtreme), 1e-6))
        assertTrue("Limiter must keep peak <= -0.2 dBFS, got $extremePeakDbfs dBFS", extremePeakDbfs <= -0.2)
    }

    @Test
    fun liveTransitions_onOffAndParamJump_areClickFree() {
        val sr = 48_000
        val sine = DspTestHarness.stereoSine(freqHz = 440.0, durationSec = 0.6, amplitude = 0.25f, sampleRate = sr)
        val engine = VibraEqualizerEngine()
        val processor = VibraEqualizerAudioProcessor(engine)

        val boostedSettings = flatSettings(enabled = true).copy(
            bandLevelsMb = listOf(0, 0, 0, 0, 1200, 1200, 0, 0, 0, 0),
        )

        val output = DspTestHarness.processStereo(
            processor = processor,
            input = sine,
            blockFrames = 256,
            onBeforeBlock = { blockIdx, _ ->
                when (blockIdx) {
                    15 -> engine.applyLiveSettings(boostedSettings) // OFF -> ON (+12 dB)
                    55 -> engine.applyLiveSettings(boostedSettings.copy(enabled = false)) // ON -> OFF
                    90 -> engine.applyLiveSettings(boostedSettings) // OFF -> ON again
                }
            },
        )

        val click = DspTestHarness.detectClicks(output, startFrame = 64, endFrame = output.frameCount - 64)
        // A 440 Hz sine at 48 kHz with amplitude 0.25 boosted by +12 dB (~1.0) has max slope ~2*pi*440/48000 ≈ 0.058.
        // Anything under 0.14 guarantees zero step/click discontinuity.
        assertTrue(
            "Live ON<->OFF transitions must be click-free (maxDelta=${click.maxSampleDelta} at frame ${click.maxDeltaFrame})",
            click.maxSampleDelta < 0.14f,
        )
    }

    @Test
    fun onReset_preservesEngineParams() {
        val engine = VibraEqualizerEngine()
        engine.applyLiveSettings(
            flatSettings(enabled = true).copy(bandLevelsMb = listOf(500, 0, 0, 0, 0, 0, 0, 0, 0, 0)),
        )
        val processor = VibraEqualizerAudioProcessor(engine)
        processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        processor.reset()

        assertTrue(engine.currentParams.enabled)
        assertEquals(5.0, engine.currentParams.bandGainsDb[0], 1e-6)
    }

    @Test
    fun multiEncoding_pcm16_24_32_float_monoAndStereo_applyGainCorrectly() {
        val encodings = listOf(
            C.ENCODING_PCM_16BIT,
            C.ENCODING_PCM_24BIT,
            C.ENCODING_PCM_32BIT,
            C.ENCODING_PCM_FLOAT,
        )
        val channels = listOf(1, 2)
        val params = EqDspParams(
            enabled = true,
            bandGainsDb = DoubleArray(EqDspParams.BAND_COUNT),
            bassBoostDb = 0.0,
            virtualizerAmount = 0.0,
            outputGainDb = -6.0,
            autoHeadroomEnabled = false,
        )

        for (encoding in encodings) {
            for (ch in channels) {
                val processor = VibraEqualizerAudioProcessor { params }
                val format = AudioProcessor.AudioFormat(48_000, ch, encoding)
                assertEquals(format, processor.configure(format))
                processor.flush(AudioProcessor.StreamMetadata.DEFAULT)

                val frames = 1024
                val inputSamples = DoubleArray(frames * ch) { idx ->
                    val frame = idx / ch
                    0.5 * sin(2.0 * PI * 1000.0 * frame / 48_000.0)
                }
                val inBuf = encodeSamples(inputSamples, encoding)
                processor.queueInput(inBuf)
                val outBuf = processor.output
                val outputSamples = decodeSamples(outBuf, encoding)
                assertEquals(inputSamples.size, outputSamples.size)

                // Compare RMS on the second half (after any initial transient)
                val half = outputSamples.size / 2
                val inRms = rms(inputSamples, half, inputSamples.size)
                val outRms = rms(outputSamples, half, outputSamples.size)
                val diffDb = 20.0 * log10(max(outRms, 1e-9) / max(inRms, 1e-9))
                assertEquals("Encoding=$encoding ch=$ch expected -6 dB gain", -6.0, diffDb, 0.35)
                assertNotEquals(0.0, outRms, 1e-4)
            }
        }
    }

    private fun runSingleBuffer(processor: AudioProcessor, inputBytes: ByteArray): ByteArray {
        val inBuf = ByteBuffer.allocateDirect(inputBytes.size).order(ByteOrder.LITTLE_ENDIAN)
        inBuf.put(inputBytes).flip()
        processor.queueInput(inBuf)
        val out = processor.output
        val result = ByteArray(out.remaining())
        out.get(result)
        return result
    }

    private fun encodeSamples(samples: DoubleArray, encoding: Int): ByteBuffer {
        val bps = when (encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
            else -> error("Unsupported")
        }
        val buf = ByteBuffer.allocateDirect(samples.size * bps).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) {
            when (encoding) {
                C.ENCODING_PCM_16BIT -> buf.putShort((s * 32767.0).toInt().toShort())
                C.ENCODING_PCM_24BIT -> {
                    val v = (s * 8388607.0).toInt()
                    buf.put((v and 0xFF).toByte())
                    buf.put(((v shr 8) and 0xFF).toByte())
                    buf.put(((v shr 16) and 0xFF).toByte())
                }
                C.ENCODING_PCM_32BIT -> buf.putInt((s * 2147483647.0).toInt())
                C.ENCODING_PCM_FLOAT -> buf.putFloat(s.toFloat())
            }
        }
        buf.flip()
        return buf
    }

    private fun decodeSamples(buf: ByteBuffer, encoding: Int): DoubleArray {
        buf.order(ByteOrder.LITTLE_ENDIAN)
        val bps = when (encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
            else -> error("Unsupported")
        }
        val count = buf.remaining() / bps
        return DoubleArray(count) {
            when (encoding) {
                C.ENCODING_PCM_16BIT -> buf.short.toDouble() / 32768.0
                C.ENCODING_PCM_24BIT -> {
                    val b0 = buf.get().toInt() and 0xFF
                    val b1 = buf.get().toInt() and 0xFF
                    val b2 = buf.get().toInt()
                    (b0 or (b1 shl 8) or (b2 shl 16)).toDouble() / 8388608.0
                }
                C.ENCODING_PCM_32BIT -> buf.int.toDouble() / 2147483648.0
                C.ENCODING_PCM_FLOAT -> buf.float.toDouble()
                else -> 0.0
            }
        }
    }

    private fun rms(samples: DoubleArray, start: Int, end: Int): Double {
        var sumSq = 0.0
        for (i in start until end) {
            sumSq += samples[i] * samples[i]
        }
        return sqrt(sumSq / max(1, end - start))
    }

    private fun measureSideRms(buffer: DspTestHarness.StereoBuffer): Double {
        val start = buffer.frameCount / 4
        var sumSq = 0.0
        for (i in start until buffer.frameCount) {
            val side = 0.5 * (buffer.left[i] - buffer.right[i])
            sumSq += side * side
        }
        return sqrt(sumSq / max(1, buffer.frameCount - start))
    }

    private fun measurePeakLinear(buffer: DspTestHarness.StereoBuffer): Double {
        var peak = 0.0
        for (i in 0 until buffer.frameCount) {
            peak = max(peak, abs(buffer.left[i].toDouble()))
            peak = max(peak, abs(buffer.right[i].toDouble()))
        }
        return peak
    }

    private fun flatSettings(enabled: Boolean): EqSettings =
        EqSettings(
            enabled = enabled,
            bandLevelsMb = List(EqDspParams.BAND_COUNT) { 0 },
            outputGainEnabled = false,
            outputGainMb = 0,
            bassBoostEnabled = false,
            bassBoostStrength = 0,
            virtualizerEnabled = false,
            virtualizerStrength = 0,
            autoHeadroomEnabled = false,
        )
}
