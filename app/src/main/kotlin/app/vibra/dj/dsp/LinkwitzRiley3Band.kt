/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Phase-coherent 3-band Linkwitz-Riley 4th-order (LR4, 24 dB/oct) stereo crossover with
 * all-pass phase alignment and zero-notch bypass frequency sweep.
 *
 * Topology (serial split at `f1` and `f2`):
 * - Stage 1 (`f1`, default 130 Hz): `LP4(f1)` → Low candidate, `HP4(f1)` → Mid+High.
 * - Stage 2 (`f2`, default 3800 Hz):
 *   - Low passes through a single 2nd-order All-Pass `A2(f2, Q = 1/sqrt(2))` with identical
 *     bilinear pre-warping so `Low + Mid + High = A2(f2) * A2(f1) * X` (**0.000 dB flat** at
 *     positive polarity `+Low + Mid + High`!).
 *   - Mid+High splits via `LP4(f2)` → Mid and `HP4(f2)` → High.
 *
 * Because `A2(f1) * A2(f2)` has 180° phase shift at `f1` and `f2`, transitioning to/from raw
 * bypass MUST NEVER linearly blend wet and dry (which would create a -∞ dB notch). Instead,
 * [sweepToBypass] smoothly glides `f1 -> 8 Hz` and `f2 -> 0.45 * sr` over 50 ms at unity gains:
 * magnitude stays 1.000 dB everywhere while audible-band phase approaches 0°, allowing an
 * inaudible switch to raw buffer copy.
 *
 * Zero allocations during [processStereoFrame] or [updateCutoffs].
 */
internal class LinkwitzRiley3Band {
    private class StereoBiquad {
        var b0 = 1.0; var b1 = 0.0; var b2 = 0.0; var a1 = 0.0; var a2 = 0.0
        var z1L = 0.0; var z2L = 0.0
        var z1R = 0.0; var z2R = 0.0

        fun copyCoeffsFrom(other: StereoBiquad) {
            b0 = other.b0; b1 = other.b1; b2 = other.b2; a1 = other.a1; a2 = other.a2
        }

        fun resetState() {
            z1L = 0.0; z2L = 0.0; z1R = 0.0; z2R = 0.0
        }

        fun processL(x: Double): Double {
            val y = b0 * x + z1L
            z1L = b1 * x - a1 * y + z2L
            z2L = b2 * x - a2 * y
            return y
        }

        fun processR(x: Double): Double {
            val y = b0 * x + z1R
            z1R = b1 * x - a1 * y + z2R
            z2R = b2 * x - a2 * y
            return y
        }
    }

    private var sampleRate = 48_000.0
    var currentF1Hz = DEFAULT_LOW_CROSSOVER_HZ
        private set
    var currentF2Hz = DEFAULT_HIGH_CROSSOVER_HZ
        private set

    // Stage 1: f1 (cascaded 2nd-order Butterworth pairs = LR4 24 dB/oct)
    private val lp1a = StereoBiquad()
    private val lp1b = StereoBiquad()
    private val hp1a = StereoBiquad()
    private val hp1b = StereoBiquad()

    // Stage 2: f2 (cascaded 2nd-order Butterworth pairs + single 2nd-order All-Pass A2 on Low)
    private val ap2Low = StereoBiquad()
    private val lp2a = StereoBiquad()
    private val lp2b = StereoBiquad()
    private val hp2a = StereoBiquad()
    private val hp2b = StereoBiquad()

    // Output scratch registers (zero allocation)
    var outL = 0.0
        private set
    var outR = 0.0
        private set

    fun configure(sr: Int) {
        sampleRate = sr.coerceAtLeast(8_000).toDouble()
        resetState()
        updateCutoffs(DEFAULT_LOW_CROSSOVER_HZ, DEFAULT_HIGH_CROSSOVER_HZ, force = true)
    }

    fun resetState() {
        lp1a.resetState(); lp1b.resetState()
        hp1a.resetState(); hp1b.resetState()
        ap2Low.resetState()
        lp2a.resetState(); lp2b.resetState()
        hp2a.resetState(); hp2b.resetState()
    }

    fun maxSafeHighCutoffHz(): Double = (sampleRate * 0.45).coerceAtLeast(DEFAULT_HIGH_CROSSOVER_HZ + 500.0)

    fun updateCutoffs(f1Hz: Double, f2Hz: Double, force: Boolean = false) {
        val clampedF1 = f1Hz.coerceIn(MIN_BYPASS_F1_HZ, sampleRate * 0.15)
        val clampedF2 = f2Hz.coerceIn(clampedF1 * 2.0, maxSafeHighCutoffHz())
        if (!force && abs(clampedF1 - currentF1Hz) < 0.05 && abs(clampedF2 - currentF2Hz) < 0.5) return

        currentF1Hz = clampedF1
        currentF2Hz = clampedF2

        computeButterworthLowPass(lp1a, clampedF1)
        lp1b.copyCoeffsFrom(lp1a)
        computeButterworthHighPass(hp1a, clampedF1)
        hp1b.copyCoeffsFrom(hp1a)

        computeButterworthLowPass(lp2a, clampedF2)
        lp2b.copyCoeffsFrom(lp2a)
        computeButterworthHighPass(hp2a, clampedF2)
        hp2b.copyCoeffsFrom(hp2a)
        computeAllPass2(ap2Low, clampedF2)
    }

    fun processStereoFrame(
        inL: Double,
        inR: Double,
        lowGain: Double,
        midGain: Double,
        highGain: Double,
    ) {
        val lowRawL = lp1b.processL(lp1a.processL(inL))
        val lowL = ap2Low.processL(lowRawL)
        val midHighL = hp1b.processL(hp1a.processL(inL))
        val midL = lp2b.processL(lp2a.processL(midHighL))
        val highL = hp2b.processL(hp2a.processL(midHighL))

        val lowRawR = lp1b.processR(lp1a.processR(inR))
        val lowR = ap2Low.processR(lowRawR)
        val midHighR = hp1b.processR(hp1a.processR(inR))
        val midR = lp2b.processR(lp2a.processR(midHighR))
        val highR = hp2b.processR(hp2a.processR(midHighR))

        // Positive-polarity LR4 recombination: +Low + Mid + High
        outL = lowL * lowGain + midL * midGain + highL * highGain
        outR = lowR * lowGain + midR * midGain + highR * highGain
    }

    private fun computeButterworthLowPass(target: StereoBiquad, fc: Double) {
        val w = 2.0 * PI * fc / sampleRate
        val sinW = sin(w)
        val cosW = cos(w)
        val alpha = sinW / SQRT_2
        val a0 = 1.0 + alpha
        target.b0 = ((1.0 - cosW) * 0.5) / a0
        target.b1 = (1.0 - cosW) / a0
        target.b2 = target.b0
        target.a1 = (-2.0 * cosW) / a0
        target.a2 = (1.0 - alpha) / a0
    }

    private fun computeButterworthHighPass(target: StereoBiquad, fc: Double) {
        val w = 2.0 * PI * fc / sampleRate
        val sinW = sin(w)
        val cosW = cos(w)
        val alpha = sinW / SQRT_2
        val a0 = 1.0 + alpha
        target.b0 = ((1.0 + cosW) * 0.5) / a0
        target.b1 = -(1.0 + cosW) / a0
        target.b2 = target.b0
        target.a1 = (-2.0 * cosW) / a0
        target.a2 = (1.0 - alpha) / a0
    }

    /** 2nd-order All-Pass filter `A2(fc, Q = 1/sqrt(2))` matching bilinear pre-warping of LR4. */
    private fun computeAllPass2(target: StereoBiquad, fc: Double) {
        val w = 2.0 * PI * fc / sampleRate
        val sinW = sin(w)
        val cosW = cos(w)
        val alpha = sinW / SQRT_2
        val a0 = 1.0 + alpha
        target.b0 = (1.0 - alpha) / a0
        target.b1 = (-2.0 * cosW) / a0
        target.b2 = (1.0 + alpha) / a0 // = 1.0
        target.a1 = (-2.0 * cosW) / a0
        target.a2 = (1.0 - alpha) / a0
    }

    companion object {
        const val DEFAULT_LOW_CROSSOVER_HZ = 130.0
        const val DEFAULT_HIGH_CROSSOVER_HZ = 3_800.0
        const val MIN_BYPASS_F1_HZ = 8.0
        private val SQRT_2 = sqrt(2.0)
    }
}
