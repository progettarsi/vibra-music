/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.equalizer.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 64-bit (`Double`) stereo Direct Form II Transposed biquad filter with RBJ Audio EQ Cookbook
 * coefficient calculation and analytical frequency-response evaluation.
 *
 * Zero heap allocations during audio processing.
 */
class BiquadFilter {
    private var b0 = 1.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0

    private var z1L = 0.0
    private var z2L = 0.0
    private var z1R = 0.0
    private var z2R = 0.0

    var isBypassed: Boolean = true
        private set

    var outL: Double = 0.0
        private set
    var outR: Double = 0.0
        private set

    fun configureIdentity() {
        b0 = 1.0
        b1 = 0.0
        b2 = 0.0
        a1 = 0.0
        a2 = 0.0
        isBypassed = true
    }

    fun configurePeaking(
        sampleRate: Double,
        centerFreqHz: Double,
        q: Double,
        gainDb: Double,
    ) {
        if (abs(gainDb) < BYPASS_GAIN_EPS_DB) {
            configureIdentity()
            return
        }
        val sr = sampleRate.coerceAtLeast(8_000.0)
        val f0 = centerFreqHz.coerceIn(10.0, sr * MAX_NYQUIST_RATIO)
        val safeQ = q.coerceIn(0.1, 20.0)
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * f0 / sr
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = sinW0 / (2.0 * safeQ)

        val rawB0 = 1.0 + alpha * a
        val rawB1 = -2.0 * cosW0
        val rawB2 = 1.0 - alpha * a
        val rawA0 = 1.0 + alpha / a
        val rawA1 = -2.0 * cosW0
        val rawA2 = 1.0 - alpha / a

        setNormalized(rawB0, rawB1, rawB2, rawA0, rawA1, rawA2)
    }

    fun configureLowShelf(
        sampleRate: Double,
        centerFreqHz: Double,
        q: Double,
        gainDb: Double,
    ) {
        if (abs(gainDb) < BYPASS_GAIN_EPS_DB) {
            configureIdentity()
            return
        }
        val sr = sampleRate.coerceAtLeast(8_000.0)
        val f0 = centerFreqHz.coerceIn(10.0, sr * MAX_NYQUIST_RATIO)
        val safeQ = q.coerceIn(0.1, 10.0)
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * f0 / sr
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = sinW0 / (2.0 * safeQ)
        val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha

        val aPlus1 = a + 1.0
        val aMinus1 = a - 1.0

        val rawB0 = a * (aPlus1 - aMinus1 * cosW0 + twoSqrtAAlpha)
        val rawB1 = 2.0 * a * (aMinus1 - aPlus1 * cosW0)
        val rawB2 = a * (aPlus1 - aMinus1 * cosW0 - twoSqrtAAlpha)
        val rawA0 = aPlus1 + aMinus1 * cosW0 + twoSqrtAAlpha
        val rawA1 = -2.0 * (aMinus1 + aPlus1 * cosW0)
        val rawA2 = aPlus1 + aMinus1 * cosW0 - twoSqrtAAlpha

        setNormalized(rawB0, rawB1, rawB2, rawA0, rawA1, rawA2)
    }

    fun configureHighShelf(
        sampleRate: Double,
        centerFreqHz: Double,
        q: Double,
        gainDb: Double,
    ) {
        if (abs(gainDb) < BYPASS_GAIN_EPS_DB) {
            configureIdentity()
            return
        }
        val sr = sampleRate.coerceAtLeast(8_000.0)
        val f0 = centerFreqHz.coerceIn(10.0, sr * MAX_NYQUIST_RATIO)
        val safeQ = q.coerceIn(0.1, 10.0)
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * f0 / sr
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = sinW0 / (2.0 * safeQ)
        val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha

        val aPlus1 = a + 1.0
        val aMinus1 = a - 1.0

        val rawB0 = a * (aPlus1 + aMinus1 * cosW0 + twoSqrtAAlpha)
        val rawB1 = -2.0 * a * (aMinus1 + aPlus1 * cosW0)
        val rawB2 = a * (aPlus1 + aMinus1 * cosW0 - twoSqrtAAlpha)
        val rawA0 = aPlus1 - aMinus1 * cosW0 + twoSqrtAAlpha
        val rawA1 = 2.0 * (aMinus1 - aPlus1 * cosW0)
        val rawA2 = aPlus1 - aMinus1 * cosW0 - twoSqrtAAlpha

        setNormalized(rawB0, rawB1, rawB2, rawA0, rawA1, rawA2)
    }

    fun configureHighPass(
        sampleRate: Double,
        cutoffHz: Double,
        q: Double,
    ) {
        val sr = sampleRate.coerceAtLeast(8_000.0)
        val f0 = cutoffHz.coerceIn(5.0, sr * MAX_NYQUIST_RATIO)
        val safeQ = q.coerceIn(0.1, 10.0)
        val w0 = 2.0 * PI * f0 / sr
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = sinW0 / (2.0 * safeQ)

        val rawB0 = (1.0 + cosW0) * 0.5
        val rawB1 = -(1.0 + cosW0)
        val rawB2 = (1.0 + cosW0) * 0.5
        val rawA0 = 1.0 + alpha
        val rawA1 = -2.0 * cosW0
        val rawA2 = 1.0 - alpha

        setNormalized(rawB0, rawB1, rawB2, rawA0, rawA1, rawA2)
    }

    fun processStereo(inL: Double, inR: Double) {
        if (isBypassed) {
            outL = inL
            outR = inR
            return
        }
        val yL = b0 * inL + z1L
        z1L = b1 * inL - a1 * yL + z2L
        z2L = b2 * inL - a2 * yL

        val yR = b0 * inR + z1R
        z1R = b1 * inR - a1 * yR + z2R
        z2R = b2 * inR - a2 * yR

        outL = yL
        outR = yR
    }

    fun processMono(input: Double): Double {
        if (isBypassed) return input
        val y = b0 * input + z1L
        z1L = b1 * input - a1 * y + z2L
        z2L = b2 * input - a2 * y
        return y
    }

    /** Analytical magnitude response `20 * log10(|H(e^{jw})|)` in dB at [freqHz]. */
    fun magnitudeDbAt(freqHz: Double, sampleRate: Double): Double {
        if (isBypassed) return 0.0
        val sr = sampleRate.coerceAtLeast(8_000.0)
        val w = 2.0 * PI * freqHz.coerceIn(1.0, sr * 0.499) / sr
        val cosW = cos(w)
        val sinW = sin(w)
        val cos2W = cos(2.0 * w)
        val sin2W = sin(2.0 * w)

        val numRe = b0 + b1 * cosW + b2 * cos2W
        val numIm = -b1 * sinW - b2 * sin2W
        val denRe = 1.0 + a1 * cosW + a2 * cos2W
        val denIm = -a1 * sinW - a2 * sin2W

        val numSq = numRe * numRe + numIm * numIm
        val denSq = max(denRe * denRe + denIm * denIm, 1e-24)
        return 10.0 * log10(max(numSq / denSq, 1e-24))
    }

    fun resetState() {
        z1L = 0.0
        z2L = 0.0
        z1R = 0.0
        z2R = 0.0
    }

    private fun setNormalized(
        rawB0: Double,
        rawB1: Double,
        rawB2: Double,
        rawA0: Double,
        rawA1: Double,
        rawA2: Double,
    ) {
        val invA0 = 1.0 / rawA0
        b0 = rawB0 * invA0
        b1 = rawB1 * invA0
        b2 = rawB2 * invA0
        a1 = rawA1 * invA0
        a2 = rawA2 * invA0
        isBypassed = false
    }

    companion object {
        const val BYPASS_GAIN_EPS_DB = 0.01
        const val MAX_NYQUIST_RATIO = 0.45
    }
}
