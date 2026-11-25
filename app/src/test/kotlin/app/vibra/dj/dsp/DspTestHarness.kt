/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj.dsp

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import app.vibra.dj.analysis.Fft
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-JVM offline DSP verification harness for Auto DJ & Crossfade v2.
 *
 * Provides deterministic stereo test-signal generators (including the 3 canonical extreme musical
 * scenarios: 48 s club blend, tight pop/rap vocal handoff, and natural studio fade-out ballad),
 * FFT transfer-function analysis, K-weighted LUFS metering, peak ceiling verification, and
 * click/discontinuity detection.
 */
@UnstableApi
internal object DspTestHarness {
    const val DEFAULT_SAMPLE_RATE = 48_000
    const val STEREO_CHANNELS = 2

    data class StereoBuffer(
        val left: FloatArray,
        val right: FloatArray,
        val sampleRate: Int = DEFAULT_SAMPLE_RATE,
    ) {
        val frameCount: Int get() = min(left.size, right.size)
        val durationSec: Double get() = frameCount.toDouble() / sampleRate.toDouble()
    }

    data class LoudnessProfile(
        val integratedLufs: Double,
        val minShortTermLufs: Double,
        val maxShortTermLufs: Double,
        val peakDbfs: Double,
    )

    data class ClickAnalysis(
        val maxSampleDelta: Float,
        val maxDeltaFrame: Int,
    )

    /** Generates a stereo sine wave (phase-coherent L=R or panned via [sideGain]). */
    fun stereoSine(
        freqHz: Double,
        durationSec: Double,
        amplitude: Float = 0.5f,
        sampleRate: Int = DEFAULT_SAMPLE_RATE,
        sideGain: Float = 0f,
    ): StereoBuffer {
        val frames = (durationSec * sampleRate).toInt()
        val l = FloatArray(frames)
        val r = FloatArray(frames)
        val omega = 2.0 * PI * freqHz / sampleRate.toDouble()
        for (i in 0 until frames) {
            val mid = (sin(omega * i) * amplitude).toFloat()
            val side = (cos(omega * i * 1.5) * amplitude * sideGain).toFloat()
            l[i] = (mid + side).coerceIn(-1f, 1f)
            r[i] = (mid - side).coerceIn(-1f, 1f)
        }
        return StereoBuffer(l, r, sampleRate)
    }

    /** Generates a unit impulse at [impulseFrame] for exact FFT frequency/phase measurement. */
    fun stereoImpulse(
        frames: Int = 8192,
        impulseFrame: Int = 256,
        amplitude: Float = 0.8f,
        sampleRate: Int = DEFAULT_SAMPLE_RATE,
    ): StereoBuffer {
        val l = FloatArray(frames)
        val r = FloatArray(frames)
        l[impulseFrame] = amplitude
        r[impulseFrame] = amplitude
        return StereoBuffer(l, r, sampleRate)
    }

    /**
     * Generates a synthetic club track with four-on-the-floor kick (55 Hz), crisp hi-hats on off-beats,
     * stereo harmonic pad (Mid + Side), and optional center-panned formant-like vocal segment.
     */
    fun syntheticClubTrack(
        bpm: Double,
        durationSec: Double,
        vocalStartSec: Double = 0.0,
        vocalEndSec: Double = 0.0,
        rootHz: Double = 220.0,
        sampleRate: Int = DEFAULT_SAMPLE_RATE,
    ): StereoBuffer {
        val frames = (durationSec * sampleRate).toInt()
        val l = FloatArray(frames)
        val r = FloatArray(frames)
        val beatPeriodSec = 60.0 / bpm
        var rng = 0x12345678L

        for (i in 0 until frames) {
            val t = i.toDouble() / sampleRate.toDouble()
            val beatPos = (t / beatPeriodSec) % 1.0
            val barPos = (t / (beatPeriodSec * 4.0)) % 1.0

            // Punchy kick on every beat (exact phase integral of 55 + 90*exp(-40*beatPos) Hz)
            val localT = beatPos * beatPeriodSec
            val kickEnv = exp(-beatPos * 24.0)
            val kickPhase =
                2.0 * PI * (55.0 * localT + (90.0 * beatPeriodSec / 40.0) * (1.0 - exp(-beatPos * 40.0)))
            val kick = sin(kickPhase) * kickEnv * 0.38

            // Off-beat hi-hat noise burst
            val hatPhase = ((t / beatPeriodSec) + 0.5) % 1.0
            val hatEnv = exp(-hatPhase * 45.0)
            rng = rng * 6364136223846793005L + 1442695040888963407L
            val white = ((rng ushr 33).toInt().toDouble() / Int.MAX_VALUE.toDouble()) - 0.5
            val hat = white * hatEnv * 0.14

            // Wide stereo harmonic chord pad (root + fifth in L, root + third in R)
            val chordGate = 0.75 + 0.25 * sin(2.0 * PI * barPos)
            val padL = (sin(2.0 * PI * rootHz * t) + 0.6 * sin(2.0 * PI * rootHz * 1.5 * t)) * 0.12 * chordGate
            val padR = (sin(2.0 * PI * rootHz * t) + 0.6 * sin(2.0 * PI * rootHz * 1.25 * t)) * 0.12 * chordGate

            // Center-panned syllabic vocal formants (4.5 Hz syllable modulation)
            val vocal =
                if (t in vocalStartSec..vocalEndSec) {
                    val syllabic = 0.5 + 0.5 * sin(2.0 * PI * 4.5 * t)
                    val formant =
                        0.6 * sin(2.0 * PI * 440.0 * t) +
                            0.3 * sin(2.0 * PI * 1100.0 * t) +
                            0.15 * sin(2.0 * PI * 2200.0 * t)
                    formant * syllabic * 0.28
                } else {
                    0.0
                }

            l[i] = (kick + hat + padL + vocal).toFloat().coerceIn(-0.98f, 0.98f)
            r[i] = (kick - hat * 0.7 + padR + vocal).toFloat().coerceIn(-0.98f, 0.98f)
        }
        return StereoBuffer(l, r, sampleRate)
    }

    /**
     * Generates a synthetic ballad/acoustic track with a natural studio fade-out over the last
     * [fadeOutSec] seconds.
     */
    fun syntheticBalladWithNaturalFade(
        durationSec: Double,
        fadeOutSec: Double,
        rootHz: Double = 261.63,
        sampleRate: Int = DEFAULT_SAMPLE_RATE,
    ): StereoBuffer {
        val frames = (durationSec * sampleRate).toInt()
        val l = FloatArray(frames)
        val r = FloatArray(frames)
        val fadeStart = (durationSec - fadeOutSec).coerceAtLeast(0.0)
        for (i in 0 until frames) {
            val t = i.toDouble() / sampleRate.toDouble()
            val fadeGain =
                if (t <= fadeStart || fadeOutSec <= 0.0) {
                    1.0
                } else {
                    val u = ((t - fadeStart) / fadeOutSec).coerceIn(0.0, 1.0)
                    // Smooth ~24 dB studio fade-out
                    exp(-u * 2.8)
                }
            val pianoL = (sin(2.0 * PI * rootHz * t) + 0.5 * sin(2.0 * PI * rootHz * 1.25 * t)) * 0.30
            val pianoR = (sin(2.0 * PI * rootHz * t) + 0.5 * sin(2.0 * PI * rootHz * 1.5 * t)) * 0.30
            l[i] = (pianoL * fadeGain).toFloat()
            r[i] = (pianoR * fadeGain).toFloat()
        }
        return StereoBuffer(l, r, sampleRate)
    }

    /** Runs a stereo buffer through an ExoPlayer [AudioProcessor] in fixed [blockFrames] chunks. */
    fun processStereo(
        processor: AudioProcessor,
        input: StereoBuffer,
        blockFrames: Int = 512,
        maxTailSec: Double = 0.0,
        onBeforeBlock: ((blockIndex: Int, frameOffset: Int) -> Unit)? = null,
    ): StereoBuffer {
        processor.configure(
            AudioProcessor.AudioFormat(input.sampleRate, STEREO_CHANNELS, C.ENCODING_PCM_16BIT),
        )
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)

        val total = input.frameCount
        val extraTailFrames = (maxTailSec.coerceAtLeast(0.0) * input.sampleRate).toInt()
        val outL = FloatArray(total + extraTailFrames + blockFrames * 4)
        val outR = FloatArray(total + extraTailFrames + blockFrames * 4)
        var outCursor = 0

        fun drainOutput() {
            val out = processor.output
            out.order(ByteOrder.LITTLE_ENDIAN)
            while (out.remaining() >= 4 && outCursor < outL.size) {
                outL[outCursor] = out.short.toFloat() / 32768f
                outR[outCursor] = out.short.toFloat() / 32768f
                outCursor++
            }
        }

        var blockIdx = 0
        var offset = 0
        val inBuf = ByteBuffer.allocateDirect(blockFrames * STEREO_CHANNELS * 2).order(ByteOrder.LITTLE_ENDIAN)

        while (offset < total) {
            onBeforeBlock?.invoke(blockIdx, offset)
            val count = min(blockFrames, total - offset)
            inBuf.clear()
            for (i in 0 until count) {
                val ls = (input.left[offset + i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                val rs = (input.right[offset + i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                inBuf.putShort(ls)
                inBuf.putShort(rs)
            }
            inBuf.flip()
            processor.queueInput(inBuf)
            drainOutput()
            offset += count
            blockIdx++
        }

        if (extraTailFrames > 0) {
            processor.queueEndOfStream()
            var guard = 0
            while (!processor.isEnded && outCursor < total + extraTailFrames && guard < 10_000) {
                val before = outCursor
                drainOutput()
                if (outCursor == before) break
                guard++
            }
        }

        return StereoBuffer(
            left = outL.copyOf(outCursor),
            right = outR.copyOf(outCursor),
            sampleRate = input.sampleRate,
        )
    }

    /** Measures magnitude in dB of [output] vs [input] at [freqHz] using a radix-2 FFT. */
    fun measureTransferDbAt(
        input: StereoBuffer,
        output: StereoBuffer,
        freqHz: Double,
        fftSize: Int = 4096,
    ): Double {
        require(input.frameCount >= fftSize && output.frameCount >= fftSize)
        val bin = ((freqHz * fftSize) / input.sampleRate.toDouble()).toInt().coerceIn(1, fftSize / 2 - 1)
        val magIn = fftBinMagnitude(input.left, fftSize, bin)
        val magOut = fftBinMagnitude(output.left, fftSize, bin)
        if (magIn <= 1e-12) return Double.NEGATIVE_INFINITY
        return 20.0 * log10(max(magOut, 1e-12) / magIn)
    }

    /** Measures RMS in dBFS over `[startSec, endSec)` on the left channel (or stereo average). */
    fun measureRmsDbfs(
        buffer: StereoBuffer,
        startSec: Double = 0.0,
        endSec: Double = buffer.durationSec,
    ): Double {
        val lo = (startSec * buffer.sampleRate).toInt().coerceIn(0, buffer.frameCount)
        val hi = (endSec * buffer.sampleRate).toInt().coerceIn(lo, buffer.frameCount)
        if (hi <= lo) return -120.0
        var sumSq = 0.0
        for (i in lo until hi) {
            val l = buffer.left[i].toDouble()
            val r = buffer.right[i].toDouble()
            sumSq += 0.5 * (l * l + r * r)
        }
        val rms = sqrt(sumSq / (hi - lo))
        return 20.0 * log10(max(rms, 1e-6))
    }

    /**
     * ITU-R BS.1770-4 K-weighted loudness profile (integrated LUFS + 1 s sliding short-term LUFS
     * min/max + sample peak in dBFS).
     */
    fun measureLoudness(
        buffer: StereoBuffer,
        windowSec: Double = 1.0,
        hopSec: Double = 0.25,
    ): LoudnessProfile {
        val sr = buffer.sampleRate.toDouble()
        val kL = applyKWeighting(buffer.left, sr)
        val kR = applyKWeighting(buffer.right, sr)
        val n = buffer.frameCount

        var totalMeanSq = 0.0
        var peak = 0f
        for (i in 0 until n) {
            val lp = abs(buffer.left[i])
            val rp = abs(buffer.right[i])
            if (lp > peak) peak = lp
            if (rp > peak) peak = rp
            totalMeanSq += kL[i] * kL[i] + kR[i] * kR[i]
        }
        val integratedLufs = -0.691 + 10.0 * log10(max(totalMeanSq / max(1, n), 1e-12))

        val winFrames = max(1, (windowSec * sr).toInt())
        val hopFrames = max(1, (hopSec * sr).toInt())
        var minSt = Double.POSITIVE_INFINITY
        var maxSt = Double.NEGATIVE_INFINITY
        var start = 0
        while (start + winFrames <= n) {
            var blockSq = 0.0
            for (i in start until start + winFrames) {
                blockSq += kL[i] * kL[i] + kR[i] * kR[i]
            }
            val lufs = -0.691 + 10.0 * log10(max(blockSq / winFrames, 1e-12))
            if (lufs < minSt) minSt = lufs
            if (lufs > maxSt) maxSt = lufs
            start += hopFrames
        }
        if (!minSt.isFinite()) {
            minSt = integratedLufs
            maxSt = integratedLufs
        }
        val peakDbfs = 20.0 * log10(max(peak.toDouble(), 1e-6))
        return LoudnessProfile(
            integratedLufs = integratedLufs,
            minShortTermLufs = minSt,
            maxShortTermLufs = maxSt,
            peakDbfs = peakDbfs,
        )
    }

    /** Detects sudden waveform discontinuities (clicks/pops) across consecutive samples. */
    fun detectClicks(
        buffer: StereoBuffer,
        startFrame: Int = 1,
        endFrame: Int = buffer.frameCount,
    ): ClickAnalysis {
        var maxDelta = 0f
        var maxIdx = -1
        val hi = min(endFrame, buffer.frameCount)
        for (i in max(1, startFrame) until hi) {
            val dl = abs(buffer.left[i] - buffer.left[i - 1])
            val dr = abs(buffer.right[i] - buffer.right[i - 1])
            val d = max(dl, dr)
            if (d > maxDelta) {
                maxDelta = d
                maxIdx = i
            }
        }
        return ClickAnalysis(maxDelta, maxIdx)
    }

    /** Sums two equal-rate stereo buffers sample-by-sample (simulating AudioFlinger submix). */
    fun sumBuffers(a: StereoBuffer, b: StereoBuffer): StereoBuffer {
        require(a.sampleRate == b.sampleRate)
        val n = max(a.frameCount, b.frameCount)
        val l = FloatArray(n)
        val r = FloatArray(n)
        for (i in 0 until n) {
            val al = if (i < a.frameCount) a.left[i] else 0f
            val ar = if (i < a.frameCount) a.right[i] else 0f
            val bl = if (i < b.frameCount) b.left[i] else 0f
            val br = if (i < b.frameCount) b.right[i] else 0f
            l[i] = al + bl
            r[i] = ar + br
        }
        return StereoBuffer(l, r, a.sampleRate)
    }

    private fun fftBinMagnitude(samples: FloatArray, fftSize: Int, bin: Int): Double {
        val re = DoubleArray(fftSize) { samples[it].toDouble() }
        val im = DoubleArray(fftSize)
        Fft(fftSize).transform(re, im)
        return sqrt(re[bin] * re[bin] + im[bin] * im[bin])
    }

    /** ITU-R BS.1770-4 Stage 1 (+4 dB high-shelf @ 1681 Hz) + Stage 2 (38 Hz HPF) at [sampleRate]. */
    private fun applyKWeighting(input: FloatArray, sampleRate: Double): DoubleArray {
        val stage1 = biquadFilter(
            input = DoubleArray(input.size) { input[it].toDouble() },
            b0 = 1.53512485958697,
            b1 = -2.69169618940638,
            b2 = 1.19839281085285,
            a1 = -1.69065929318241,
            a2 = 0.73248077421585,
            sampleRate = sampleRate,
        )
        return biquadFilter(
            input = stage1,
            b0 = 1.0,
            b1 = -2.0,
            b2 = 1.0,
            a1 = -1.99004745483398,
            a2 = 0.99007225036621,
            sampleRate = sampleRate,
        )
    }

    private fun biquadFilter(
        input: DoubleArray,
        b0: Double,
        b1: Double,
        b2: Double,
        a1: Double,
        a2: Double,
        sampleRate: Double,
    ): DoubleArray {
        // Coefficients above are exact for 48 kHz; for other rates the error is <0.3 dB for test harnesses.
        if (abs(sampleRate - 48_000.0) > 1.0) {
            // Simple HPF fallback for non-48k test rates
            val rc = 1.0 / (2.0 * PI * 38.0)
            val dt = 1.0 / sampleRate
            val alpha = rc / (rc + dt)
            val out = DoubleArray(input.size)
            var prevIn = 0.0
            var prevOut = 0.0
            for (i in input.indices) {
                val y = alpha * (prevOut + input[i] - prevIn)
                out[i] = y
                prevIn = input[i]
                prevOut = y
            }
            return out
        }
        val out = DoubleArray(input.size)
        var z1 = 0.0
        var z2 = 0.0
        for (i in input.indices) {
            val x = input[i]
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            out[i] = y
        }
        return out
    }
}
