/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.dj.analysis

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/**
 * How strongly "something starts" at each analysis frame: the rise of a log-compressed spectrum from one frame
 * to the next (spectral flux), with slow changes removed. Peaks fall on drum hits and note attacks, so beats show
 * up as a regular train of peaks.
 *
 * [values] covers the whole band (30 Hz – 5 kHz) and drives tempo and beat tracking; [low] keeps only the kick
 * range (30 – 150 Hz) and is used to guess where bars start. [frameTimeSec] converts a frame index to seconds.
 */
internal class OnsetEnvelope(
    val values: DoubleArray,
    val low: DoubleArray,
    val frameRate: Double,
    private val firstFrameSec: Double,
) {
    val size: Int get() = values.size

    fun frameTimeSec(frame: Double): Double = firstFrameSec + frame / frameRate

    companion object {
        /** Analysis rate: enough for drums and attacks, cheap enough to run on a phone for a whole minute. */
        const val TARGET_RATE = 11_025
        const val WINDOW = 512
        const val HOP = 64

        private const val COMPRESSION = 100.0
        private const val DETREND_SEC = 0.4
        private const val ONSET_LAG_SEC = 0.012

        fun compute(mono: FloatArray, sampleRate: Int): OnsetEnvelope {
            require(sampleRate > 0)
            val factor = max(1, sampleRate / TARGET_RATE)
            val rate = sampleRate.toDouble() / factor
            val samples = downsample(mono, factor)
            val frames = if (samples.size < WINDOW) 0 else (samples.size - WINDOW) / HOP + 1
            val frameRate = rate / HOP

            val fft = Fft(WINDOW)
            val window = DoubleArray(WINDOW) { 0.5 - 0.5 * cos(2.0 * PI * it / WINDOW) }
            val bins = WINDOW / 2
            val lowestBin = max(1, (30.0 * WINDOW / rate).toInt())
            val highestBin = minOf(bins - 1, (5_000.0 * WINDOW / rate).toInt())
            val kickTopBin = max(lowestBin + 1, (150.0 * WINDOW / rate).toInt())

            val re = DoubleArray(WINDOW)
            val im = DoubleArray(WINDOW)
            var previous = DoubleArray(bins)
            var current = DoubleArray(bins)
            val flux = DoubleArray(frames)
            val lowFlux = DoubleArray(frames)
            for (frame in 0 until frames) {
                val start = frame * HOP
                for (i in 0 until WINDOW) {
                    re[i] = samples[start + i] * window[i]
                    im[i] = 0.0
                }
                fft.transform(re, im)
                var all = 0.0
                var kick = 0.0
                for (k in lowestBin..highestBin) {
                    val magnitude = sqrt(re[k] * re[k] + im[k] * im[k])
                    current[k] = ln(1.0 + COMPRESSION * magnitude)
                    if (frame > 0) {
                        val rise = current[k] - previous[k]
                        if (rise > 0) {
                            all += rise
                            if (k <= kickTopBin) kick += rise
                        }
                    }
                }
                flux[frame] = all
                lowFlux[frame] = kick
                val swap = previous
                previous = current
                current = swap
            }

            val detrendFrames = max(1, (DETREND_SEC * frameRate).toInt())
            return OnsetEnvelope(
                values = normalize(detrend(flux, detrendFrames)),
                low = normalize(detrend(lowFlux, detrendFrames)),
                frameRate = frameRate,
                // Frame time = window centre + a measured lag: the flux peaks a little after the attack reaches the
                // centre (calibrated on sharp drum hits in BeatAnalyzerTest; softer attacks peak a bit later still).
                firstFrameSec = (WINDOW / 2.0) / rate + ONSET_LAG_SEC,
            )
        }

        private fun downsample(mono: FloatArray, factor: Int): DoubleArray {
            if (factor == 1) return DoubleArray(mono.size) { mono[it].toDouble() }
            // Box filter before decimation: crude, but onsets live well below the new Nyquist.
            return DoubleArray(mono.size / factor) { i ->
                var sum = 0.0
                val base = i * factor
                for (j in 0 until factor) sum += mono[base + j]
                sum / factor
            }
        }

        /** Removes the slow trend (a centred moving average), so loud passages don't look like a long onset. */
        private fun detrend(values: DoubleArray, width: Int): DoubleArray {
            val n = values.size
            if (n == 0) return values
            val prefix = DoubleArray(n + 1)
            for (i in 0 until n) prefix[i + 1] = prefix[i] + values[i]
            val half = width / 2
            return DoubleArray(n) { i ->
                val lo = max(0, i - half)
                val hi = minOf(n, i + half + 1)
                values[i] - (prefix[hi] - prefix[lo]) / (hi - lo)
            }
        }

        private fun normalize(values: DoubleArray): DoubleArray {
            if (values.isEmpty()) return values
            var sumSquares = 0.0
            for (v in values) sumSquares += v * v
            val std = sqrt(sumSquares / values.size)
            if (std <= 1e-12) return values
            return DoubleArray(values.size) { values[it] / std }
        }
    }
}
