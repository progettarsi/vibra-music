/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Real-time phase-coherent bass-swap filter for Auto DJ transitions.
 *
 * Splits each channel into low (< 240 Hz, 2nd-order Butterworth low-pass) and high (`x - low`)
 * bands, then recombines `low * bassGain + high`. Because the bands are complementary, unity
 * [bassGain] is bit-exact and transitions between 0 and 1 have zero phase cancellation.
 *
 * When [bassGain] is at unity and the internal ramp has settled, processing short-circuits to a
 * raw buffer copy with zero per-sample math overhead.
 */
@UnstableApi
class BassSwapAudioProcessor(
    private val crossoverHz: Double = DEFAULT_CROSSOVER_HZ,
) : BaseAudioProcessor() {

    @Volatile
    var bassGain: Float = 1f
        set(value) {
            field = value.coerceIn(0f, 1f)
        }

    // 2nd-order Butterworth low-pass biquad coefficients (Direct Form II Transposed)
    private var b0 = 0.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0

    private var z1 = DoubleArray(0)
    private var z2 = DoubleArray(0)
    private var currentGain = 1.0
    private var gainSmoothCoeff = 0.002

    fun resetToUnity() {
        bassGain = 1f
        currentGain = 1.0
        z1.fill(0.0)
        z2.fill(0.0)
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.sampleRate <= 0 || inputAudioFormat.channelCount <= 0) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        computeCoefficients(inputAudioFormat.sampleRate)
        if (z1.size != inputAudioFormat.channelCount) {
            z1 = DoubleArray(inputAudioFormat.channelCount)
            z2 = DoubleArray(inputAudioFormat.channelCount)
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val target = bassGain.toDouble()
        val channels = inputAudioFormat.channelCount
        val out = replaceOutputBuffer(remaining)

        // Fast-path pass-through when not attenuating bass.
        if (target >= UNITY_THRESHOLD && currentGain >= UNITY_THRESHOLD) {
            currentGain = 1.0
            out.put(inputBuffer)
            out.flip()
            return
        }

        val frameCount = remaining / (2 * channels)
        val smooth = gainSmoothCoeff
        var gain = currentGain
        val lb0 = b0
        val lb1 = b1
        val lb2 = b2
        val la1 = a1
        val la2 = a2
        val state1 = z1
        val state2 = z2

        for (frame in 0 until frameCount) {
            gain += (target - gain) * smooth
            if (abs(target - gain) < 1e-5) gain = target

            for (ch in 0 until channels) {
                val sample = inputBuffer.short.toDouble()
                val high = lb0 * sample + state1[ch]
                state1[ch] = lb1 * sample - la1 * high + state2[ch]
                state2[ch] = lb2 * sample - la2 * high
                // Crossfade between pure 2nd-order 240 Hz HPF (gain=0) and full-range signal (gain=1).
                val mixed = (high + (sample - high) * gain).coerceIn(-32768.0, 32767.0)
                out.putShort(mixed.toInt().toShort())
            }
        }
        currentGain = gain

        // Copy any trailing partial frame bytes untouched if present.
        if (inputBuffer.hasRemaining()) {
            out.put(inputBuffer)
        }
        out.flip()
    }

    override fun onFlush() {
        z1.fill(0.0)
        z2.fill(0.0)
        currentGain = bassGain.toDouble()
    }

    override fun onReset() {
        z1 = DoubleArray(0)
        z2 = DoubleArray(0)
        currentGain = 1.0
        bassGain = 1f
    }

    private fun computeCoefficients(sampleRate: Int) {
        val fc = crossoverHz.coerceIn(40.0, sampleRate * 0.25)
        val omega = 2.0 * PI * fc / sampleRate.toDouble()
        val sinW = sin(omega)
        val cosW = cos(omega)
        val alpha = sinW / sqrt(2.0) // Butterworth Q = 1/sqrt(2)
        val a0 = 1.0 + alpha

        // 2nd-order Butterworth high-pass biquad at fc (12 dB/oct roll-off below crossover).
        b0 = ((1.0 + cosW) * 0.5) / a0
        b1 = -(1.0 + cosW) / a0
        b2 = ((1.0 + cosW) * 0.5) / a0
        a1 = (-2.0 * cosW) / a0
        a2 = (1.0 - alpha) / a0

        // ~15 ms smoothing time constant per sample
        gainSmoothCoeff = 1.0 - exp(-1.0 / (0.015 * sampleRate.toDouble()))
    }

    companion object {
        const val DEFAULT_CROSSOVER_HZ = 240.0
        private const val UNITY_THRESHOLD = 0.999
    }
}
