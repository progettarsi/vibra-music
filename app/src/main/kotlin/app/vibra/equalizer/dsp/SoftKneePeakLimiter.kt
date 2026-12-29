/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.equalizer.dsp

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.tanh

/**
 * Stereo-linked 64-bit (`Double`) transparent soft-knee peak limiter (`-1.2 dBFS` knee onset,
 * `-0.25 dBFS` hard ceiling). Bit-transparent for signals below the knee threshold.
 *
 * Zero heap allocations during [processStereoFrame].
 */
internal class SoftKneePeakLimiter {
    private var attackCoeff = 0.04
    private var releaseCoeff = 0.00046
    private var envelope = 0.0

    var outL: Double = 0.0
        private set
    var outR: Double = 0.0
        private set

    fun configure(sampleRate: Int) {
        val sr = sampleRate.coerceAtLeast(8_000).toDouble()
        attackCoeff = 1.0 - exp(-1.0 / (ATTACK_SEC * sr))
        releaseCoeff = 1.0 - exp(-1.0 / (RELEASE_SEC * sr))
        resetState()
    }

    fun resetState() {
        envelope = 0.0
    }

    fun processStereoFrame(inL: Double, inR: Double) {
        val peak = max(abs(inL), abs(inR))
        val coeff = if (peak > envelope) attackCoeff else releaseCoeff
        envelope += (peak - envelope) * coeff

        val gain =
            if (envelope > KNEE_START) {
                val range = CEILING_LINEAR - KNEE_START
                val compressed = KNEE_START + range * tanh((envelope - KNEE_START) / range)
                compressed / envelope
            } else {
                1.0
            }

        var yL = inL * gain
        var yR = inR * gain

        if (abs(yL) > HARD_GUARD_START) {
            yL = softClipSample(yL)
        }
        if (abs(yR) > HARD_GUARD_START) {
            yR = softClipSample(yR)
        }

        outL = yL
        outR = yR
    }

    private fun softClipSample(x: Double): Double {
        val sign = if (x >= 0.0) 1.0 else -1.0
        val mag = abs(x)
        val range = CEILING_LINEAR - HARD_GUARD_START
        return sign * (HARD_GUARD_START + range * tanh((mag - HARD_GUARD_START) / range))
    }

    companion object {
        private const val ATTACK_SEC = 0.0005
        private const val RELEASE_SEC = 0.045

        /** Soft-knee onset at -1.2 dBFS (`10^(-1.2 / 20)`). */
        private const val KNEE_START = 0.871

        /** Instantaneous soft-clip safety guard at -0.6 dBFS. */
        private const val HARD_GUARD_START = 0.933

        /** Hard ceiling at -0.25 dBFS (`0.9716` linear). */
        const val CEILING_LINEAR = 0.9716
    }
}
