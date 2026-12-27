/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.equalizer.dsp

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import app.vibra.equalizer.VibraEqualizerEngine
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * In-process 64-bit (`Double`) 10-band ISO graphic equalizer + Bass Boost + Mid/Side Virtualizer +
 * Auto-Headroom + Soft-Knee Peak Limiter implemented as a Media3 [BaseAudioProcessor].
 *
 * Key invariants:
 * - [onConfigure] always returns `inputAudioFormat` for supported PCM encodings even when the EQ
 *   is disabled, so `DefaultAudioSink` keeps this processor active for instant live `OFF -> ON`.
 * - On `ON -> OFF`, smoothed gains glide to unity (~15 ms EMA) before entering bit-exact fast
 *   bypass (`out.put(inputBuffer)`), eliminating clicks/pops.
 * - Zero heap allocations in [queueInput].
 */
@UnstableApi
class VibraEqualizerAudioProcessor(
    private val paramsProvider: () -> EqDspParams,
) : BaseAudioProcessor() {
    constructor(engine: VibraEqualizerEngine) : this(engine::currentParams)

    private val bandFilters = Array(EqDspParams.BAND_COUNT) { BiquadFilter() }
    private val bassBoostFilter = BiquadFilter()
    private val subsonicHpf = BiquadFilter()
    private val widener = StereoWidenerStage()
    private val limiter = SoftKneePeakLimiter()

    private var sampleRate = 48_000
    private var channelCount = 2
    private var encoding = C.ENCODING_PCM_16BIT
    private var bytesPerSample = 2

    private var smoothCoeff = 0.0014
    private var subBlockCounter = 0
    private var inFastBypass = true

    // Smoothed audio-thread scalar states
    private val curBandGainsDb = DoubleArray(EqDspParams.BAND_COUNT)
    private val appliedBandGainsDb = DoubleArray(EqDspParams.BAND_COUNT) { Double.NaN }
    private var curBassBoostDb = 0.0
    private var appliedBassBoostDb = Double.NaN
    private var curVirtualizer = 0.0
    private var curPreampDb = 0.0

    // Cached target preamp to avoid recomputing on every sample
    private var cachedParamsRef: EqDspParams? = null
    private var cachedTargetPreampDb = 0.0

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val bps = bytesPerSampleForEncoding(inputAudioFormat.encoding)
        if (bps == 0 || inputAudioFormat.sampleRate <= 0 || inputAudioFormat.channelCount !in 1..2) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        sampleRate = inputAudioFormat.sampleRate
        channelCount = inputAudioFormat.channelCount
        encoding = inputAudioFormat.encoding
        bytesPerSample = bps
        smoothCoeff = 1.0 - exp(-1.0 / (SMOOTH_TIME_SEC * sampleRate.toDouble()))

        subsonicHpf.configureHighPass(
            sampleRate = sampleRate.toDouble(),
            cutoffHz = EqDspParams.SUBSONIC_HPF_HZ,
            q = EqDspParams.SHELF_Q,
        )
        widener.configure(sampleRate)
        limiter.configure(sampleRate)

        val p = paramsProvider()
        cachedParamsRef = p
        cachedTargetPreampDb = if (p.enabled) p.effectivePreampDb(sampleRate) else 0.0
        snapToParams(p)
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val bytesPerFrame = bytesPerSample * channelCount
        val frameCount = remaining / bytesPerFrame
        if (frameCount <= 0) return

        val p = paramsProvider()
        if (p !== cachedParamsRef) {
            cachedParamsRef = p
            cachedTargetPreampDb = if (p.enabled) p.effectivePreampDb(sampleRate) else 0.0
        }

        val out = replaceOutputBuffer(remaining)

        val wantBypass = !p.enabled || p.isFlat
        if (wantBypass && isSettledAtUnity()) {
            if (!inFastBypass) {
                resetAllFilterStates()
                inFastBypass = true
            }
            out.put(inputBuffer)
            out.flip()
            return
        }

        if (inFastBypass) {
            inFastBypass = false
            subBlockCounter = 0
        }

        val targetPreampDb = if (p.enabled) cachedTargetPreampDb else 0.0
        val targetBassDb = if (p.enabled) p.bassBoostDb else 0.0
        val targetVirt = if (p.enabled) p.virtualizerAmount else 0.0
        val targetBands = p.bandGainsDb
        val enabled = p.enabled
        val smooth = smoothCoeff
        val stereo = channelCount == 2

        for (frame in 0 until frameCount) {
            curPreampDb += (targetPreampDb - curPreampDb) * smooth
            curBassBoostDb += (targetBassDb - curBassBoostDb) * smooth
            curVirtualizer += (targetVirt - curVirtualizer) * smooth
            for (b in 0 until EqDspParams.BAND_COUNT) {
                val targetBand = if (enabled) targetBands[b] else 0.0
                curBandGainsDb[b] += (targetBand - curBandGainsDb[b]) * smooth
            }

            if (subBlockCounter == 0) {
                updateFilterCoefficients()
            }
            subBlockCounter = (subBlockCounter + 1) and SUB_BLOCK_MASK

            val preampLinear = if (abs(curPreampDb) < 1e-4) 1.0 else 10.0.pow(curPreampDb / 20.0)

            var sampleL = readSample(inputBuffer) * preampLinear
            var sampleR = if (stereo) readSample(inputBuffer) * preampLinear else sampleL

            // 10-band ISO cascade (inactive bands are bypassed at zero cost)
            for (b in 0 until EqDspParams.BAND_COUNT) {
                val filter = bandFilters[b]
                if (!filter.isBypassed) {
                    if (stereo) {
                        filter.processStereo(sampleL, sampleR)
                        sampleL = filter.outL
                        sampleR = filter.outR
                    } else {
                        sampleL = filter.processMono(sampleL)
                    }
                }
            }

            // Dedicated Bass Boost stage (85 Hz Low-Shelf + 15 Hz subsonic HPF when active)
            if (curBassBoostDb > BiquadFilter.BYPASS_GAIN_EPS_DB) {
                if (stereo) {
                    subsonicHpf.processStereo(sampleL, sampleR)
                    bassBoostFilter.processStereo(subsonicHpf.outL, subsonicHpf.outR)
                    sampleL = bassBoostFilter.outL
                    sampleR = bassBoostFilter.outR
                } else {
                    val hp = subsonicHpf.processMono(sampleL)
                    sampleL = bassBoostFilter.processMono(hp)
                }
            }

            // Mid/Side Stereo Widener (stereo only)
            if (stereo && curVirtualizer >= EqDspParams.VIRTUALIZER_BYPASS_EPS) {
                widener.processStereoFrame(sampleL, sampleR, curVirtualizer)
                sampleL = widener.outL
                sampleR = widener.outR
            }

            // Final soft-knee peak limiter (-0.25 dBFS ceiling)
            if (stereo) {
                limiter.processStereoFrame(sampleL, sampleR)
                writeSample(out, limiter.outL)
                writeSample(out, limiter.outR)
            } else {
                limiter.processStereoFrame(sampleL, sampleL)
                writeSample(out, limiter.outL)
            }
        }

        if (inputBuffer.hasRemaining()) {
            out.put(inputBuffer)
        }
        out.flip()
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        val p = paramsProvider()
        cachedParamsRef = p
        cachedTargetPreampDb = if (p.enabled) p.effectivePreampDb(sampleRate) else 0.0
        snapToParams(p)
    }

    override fun onReset() {
        // Never clear engine params on reset; only clear internal delay lines and smoothed state.
        resetAllFilterStates()
        curPreampDb = 0.0
        curBassBoostDb = 0.0
        curVirtualizer = 0.0
        for (b in 0 until EqDspParams.BAND_COUNT) {
            curBandGainsDb[b] = 0.0
            appliedBandGainsDb[b] = Double.NaN
        }
        appliedBassBoostDb = Double.NaN
        cachedParamsRef = null
        cachedTargetPreampDb = 0.0
        subBlockCounter = 0
        inFastBypass = true
    }

    private fun snapToParams(p: EqDspParams) {
        resetAllFilterStates()
        val active = p.enabled && !p.isFlat
        if (active) {
            curPreampDb = cachedTargetPreampDb
            curBassBoostDb = p.bassBoostDb
            curVirtualizer = p.virtualizerAmount
            for (b in 0 until EqDspParams.BAND_COUNT) {
                curBandGainsDb[b] = p.bandGainsDb[b]
                appliedBandGainsDb[b] = Double.NaN
            }
            appliedBassBoostDb = Double.NaN
            updateFilterCoefficients()
            inFastBypass = false
        } else {
            curPreampDb = 0.0
            curBassBoostDb = 0.0
            curVirtualizer = 0.0
            for (b in 0 until EqDspParams.BAND_COUNT) {
                curBandGainsDb[b] = 0.0
                appliedBandGainsDb[b] = 0.0
                bandFilters[b].configureIdentity()
            }
            appliedBassBoostDb = 0.0
            bassBoostFilter.configureIdentity()
            inFastBypass = true
        }
        subBlockCounter = 0
    }

    private fun updateFilterCoefficients() {
        val sr = sampleRate.toDouble()
        for (b in 0 until EqDspParams.BAND_COUNT) {
            val gain = curBandGainsDb[b]
            val prev = appliedBandGainsDb[b]
            if (prev.isNaN() || abs(gain - prev) > COEFF_UPDATE_EPS_DB) {
                val freq = EqDspParams.ISO_10_BAND_FREQUENCIES_HZ[b].toDouble()
                when (b) {
                    0 -> bandFilters[b].configureLowShelf(sr, freq, EqDspParams.SHELF_Q, gain)
                    EqDspParams.BAND_COUNT - 1 -> bandFilters[b].configureHighShelf(sr, freq, EqDspParams.SHELF_Q, gain)
                    else -> bandFilters[b].configurePeaking(sr, freq, EqDspParams.PEAKING_Q, gain)
                }
                appliedBandGainsDb[b] = gain
            }
        }
        if (appliedBassBoostDb.isNaN() || abs(curBassBoostDb - appliedBassBoostDb) > COEFF_UPDATE_EPS_DB) {
            bassBoostFilter.configureLowShelf(sr, EqDspParams.BASS_BOOST_FREQ_HZ, EqDspParams.SHELF_Q, curBassBoostDb)
            appliedBassBoostDb = curBassBoostDb
        }
    }

    private fun isSettledAtUnity(): Boolean {
        if (abs(curPreampDb) >= SETTLE_EPS) return false
        if (abs(curBassBoostDb) >= SETTLE_EPS) return false
        if (abs(curVirtualizer) >= SETTLE_EPS) return false
        for (b in 0 until EqDspParams.BAND_COUNT) {
            if (abs(curBandGainsDb[b]) >= SETTLE_EPS) return false
        }
        return true
    }

    private fun resetAllFilterStates() {
        for (b in 0 until EqDspParams.BAND_COUNT) {
            bandFilters[b].resetState()
        }
        bassBoostFilter.resetState()
        subsonicHpf.resetState()
        widener.resetState()
        limiter.resetState()
    }

    private fun readSample(input: ByteBuffer): Double =
        when (encoding) {
            C.ENCODING_PCM_16BIT -> input.short.toDouble() * INV_PCM16
            C.ENCODING_PCM_24BIT -> {
                val b0 = input.get().toInt() and 0xFF
                val b1 = input.get().toInt() and 0xFF
                val b2 = input.get().toInt()
                val raw = b0 or (b1 shl 8) or (b2 shl 16)
                raw.toDouble() * INV_PCM24
            }
            C.ENCODING_PCM_32BIT -> input.int.toDouble() * INV_PCM32
            C.ENCODING_PCM_FLOAT -> input.float.toDouble()
            else -> 0.0
        }

    private fun writeSample(output: ByteBuffer, sample: Double) {
        when (encoding) {
            C.ENCODING_PCM_16BIT -> {
                val raw = (sample * 32767.0).coerceIn(-32768.0, 32767.0).roundToInt()
                output.putShort(raw.toShort())
            }
            C.ENCODING_PCM_24BIT -> {
                val raw = (sample * 8388607.0).coerceIn(-8388608.0, 8388607.0).roundToInt()
                output.put((raw and 0xFF).toByte())
                output.put(((raw shr 8) and 0xFF).toByte())
                output.put(((raw shr 16) and 0xFF).toByte())
            }
            C.ENCODING_PCM_32BIT -> {
                val raw = (sample * 2147483647.0).coerceIn(-2147483648.0, 2147483647.0).roundToInt()
                output.putInt(raw)
            }
            C.ENCODING_PCM_FLOAT -> {
                output.putFloat(sample.toFloat())
            }
        }
    }

    companion object {
        private const val SMOOTH_TIME_SEC = 0.015
        private const val SUB_BLOCK_FRAMES = 64
        private const val SUB_BLOCK_MASK = SUB_BLOCK_FRAMES - 1
        private const val COEFF_UPDATE_EPS_DB = 0.01
        private const val SETTLE_EPS = 1e-4

        private const val INV_PCM16 = 1.0 / 32768.0
        private const val INV_PCM24 = 1.0 / 8388608.0
        private const val INV_PCM32 = 1.0 / 2147483648.0

        private fun bytesPerSampleForEncoding(encoding: Int): Int =
            when (encoding) {
                C.ENCODING_PCM_16BIT -> 2
                C.ENCODING_PCM_24BIT -> 3
                C.ENCODING_PCM_32BIT -> 4
                C.ENCODING_PCM_FLOAT -> 4
                else -> 0
            }
    }
}
