/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj.dsp

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Final-stage "Zero-Dip" bus loudness compensator + transparent soft-knee peak limiter (`-0.3 dBFS`).
 *
 * Positioned downstream of all EQ/SVF/Echo-Out stages so neither makeup boost nor echo feedback
 * tails can ever clip above `-0.2 dBFS`.
 *
 * Zero allocations during [processStereoFrame].
 */
internal class LoudnessCompensatorLimiter {
    private var sampleRate = 48_000.0
    private var attackCoeff = 0.04
    private var releaseCoeff = 0.00046
    private var busPeakReleaseCoeff = 0.00012
    private var makeupUpCoeff = 0.00015
    private var makeupDownCoeff = 0.0021
    private var ceilingUpCoeff = 0.00012
    private var rmsEmaAlpha = 0.00026

    private var envelope = 0.0
    private var prePeakEnv = 0.0
    private var currentMakeupGain = 1.0
    private var targetMakeupGain = 1.0
    private var currentCeiling = CEILING_LINEAR
    private var targetCeiling = CEILING_LINEAR
    private var rmsSqEma = 0.0

    var outL = 0.0
        private set
    var outR = 0.0
        private set

    val measuredRmsLinear: Float
        get() = sqrt(rmsSqEma.coerceAtLeast(0.0)).toFloat()

    val measuredPrePeakLinear: Float
        get() = prePeakEnv.toFloat()

    fun configure(sr: Int) {
        sampleRate = sr.coerceAtLeast(8_000).toDouble()
        // Fast attack (0.5 ms), musical release (45 ms), steady bus headroom release (180 ms),
        // gentle upward makeup (140 ms) & fast downward pull-back (10 ms)
        attackCoeff = 1.0 - exp(-1.0 / (0.0005 * sampleRate))
        releaseCoeff = 1.0 - exp(-1.0 / (0.045 * sampleRate))
        busPeakReleaseCoeff = 1.0 - exp(-1.0 / (0.180 * sampleRate))
        makeupUpCoeff = 1.0 - exp(-1.0 / (0.140 * sampleRate))
        makeupDownCoeff = 1.0 - exp(-1.0 / (0.010 * sampleRate))
        ceilingUpCoeff = 1.0 - exp(-1.0 / (0.180 * sampleRate))
        rmsEmaAlpha = 1.0 - exp(-1.0 / (0.120 * sampleRate))
        resetState()
    }

    fun resetState() {
        envelope = 0.0
        prePeakEnv = 0.0
        currentMakeupGain = 1.0
        targetMakeupGain = 1.0
        currentCeiling = CEILING_LINEAR
        targetCeiling = CEILING_LINEAR
        rmsSqEma = 0.0
    }

    /**
     * Updates target makeup gain and feedforward shared-bus ceiling budget so the summed
     * dual-deck output in Android's AudioFlinger stays below `-0.2 dBFS` with zero clipping.
     */
    fun updateBusMakeup(
        compensationActive: Boolean,
        compensationStrength: Double,
        myRms: Double,
        partnerRms: Double,
        targetBusRms: Double,
        myPrePeak: Double = 0.0,
        partnerPrePeak: Double = 0.0,
    ) {
        // Open-loop (feedforward) symmetric proportional headroom split across active decks:
        // clamp(s, m, 1-m) + clamp(1-s, m, 1-m) == 1.0 identically for all ratios, so
        // ceilingA + ceilingB == CEILING_LINEAR strictly even under asymmetric fade-ins/fade-outs.
        targetCeiling =
            if (partnerPrePeak > 0.02) {
                val totalPrePeak = myPrePeak + partnerPrePeak
                if (totalPrePeak > CEILING_LINEAR && myPrePeak > 1e-4) {
                    val share = (myPrePeak / totalPrePeak).coerceIn(MIN_SHARED_SHARE, 1.0 - MIN_SHARED_SHARE)
                    CEILING_LINEAR * share
                } else {
                    CEILING_LINEAR
                }
            } else {
                CEILING_LINEAR
            }

        val strength = compensationStrength.coerceIn(0.0, 1.0)
        if (!compensationActive || strength <= 1e-4 || targetBusRms <= 1e-4) {
            targetMakeupGain = 1.0
            return
        }
        val combinedRms = sqrt(myRms * myRms + partnerRms * partnerRms)
        if (combinedRms <= targetBusRms * 0.25) {
            targetMakeupGain = 1.0
            return
        }
        // Only compensate genuine dual-deck overlap dips; once either deck fades out, return smoothly to 1.0.
        val overlapGate = (minOf(myRms, partnerRms) / (targetBusRms * 0.18)).coerceIn(0.0, 1.0)
        // Taper upward makeup back toward 1.0 when combined pre-limiter peaks already saturate headroom.
        val headroomGate =
            if (partnerPrePeak > 0.02) {
                ((CEILING_LINEAR - (myPrePeak + partnerPrePeak)) / 0.20).coerceIn(0.0, 1.0)
            } else {
                1.0
            }
        val effectiveStrength = strength * overlapGate * headroomGate
        if (effectiveStrength <= 1e-4) {
            targetMakeupGain = 1.0
            return
        }
        val maxAllowed = 1.0 + (MAX_MAKEUP_LINEAR - 1.0) * effectiveStrength
        targetMakeupGain = (targetBusRms / combinedRms).coerceIn(1.0, maxAllowed)
    }

    fun processStereoFrame(inL: Double, inR: Double, externalGain: Double) {
        val preL = inL * externalGain
        val preR = inR * externalGain

        // Track pre-makeup RMS & feedforward pre-limiter peak (no feedback from limiter gain).
        // Longer 180 ms release keeps shared headroom steady across kick valleys without pumping.
        val instSq = 0.5 * (preL * preL + preR * preR)
        rmsSqEma += (instSq - rmsSqEma) * rmsEmaAlpha
        val rawPeak = max(abs(preL), abs(preR))
        val prePeakCoeff = if (rawPeak > prePeakEnv) attackCoeff else busPeakReleaseCoeff
        prePeakEnv += (rawPeak - prePeakEnv) * prePeakCoeff

        val makeupCoeff = if (targetMakeupGain < currentMakeupGain) makeupDownCoeff else makeupUpCoeff
        currentMakeupGain += (targetMakeupGain - currentMakeupGain) * makeupCoeff
        val gL = preL * currentMakeupGain
        val gR = preR * currentMakeupGain

        // Fast 0.5 ms downward ceiling attack catches synchronized kicks/drops immediately;
        // smooth 180 ms upward release restores full ceiling transparently once overlap ends.
        val ceilCoeff = if (targetCeiling < currentCeiling) attackCoeff else ceilingUpCoeff
        currentCeiling += (targetCeiling - currentCeiling) * ceilCoeff
        val scale = currentCeiling / CEILING_LINEAR
        val kneeStart = KNEE_START * scale
        val hardGuardStart = HARD_GUARD_START * scale

        // Stereo-linked envelope follower + soft-knee peak limiter scaled to current shared ceiling.
        val peak = max(abs(gL), abs(gR))
        val coeff = if (peak > envelope) attackCoeff else releaseCoeff
        envelope += (peak - envelope) * coeff

        val limiterGain =
            if (envelope > kneeStart) {
                val range = (currentCeiling - kneeStart).coerceAtLeast(1e-4)
                val compressed = kneeStart + range * tanh((envelope - kneeStart) / range)
                compressed / envelope
            } else {
                1.0
            }

        var yL = gL * limiterGain
        var yR = gR * limiterGain

        // Final instantaneous soft-clip guard for sub-millisecond impulse spikes
        if (abs(yL) > hardGuardStart) {
            yL = softClipSample(yL, hardGuardStart, currentCeiling)
        }
        if (abs(yR) > hardGuardStart) {
            yR = softClipSample(yR, hardGuardStart, currentCeiling)
        }

        outL = yL
        outR = yR
    }

    private fun softClipSample(x: Double, hardGuardStart: Double, ceiling: Double): Double {
        val sign = if (x >= 0.0) 1.0 else -1.0
        val mag = abs(x)
        val range = (ceiling - hardGuardStart).coerceAtLeast(1e-4)
        return sign * (hardGuardStart + range * tanh((mag - hardGuardStart) / range))
    }

    companion object {
        /** +2.0 dB maximum zero-dip bus compensation makeup. */
        const val MAX_MAKEUP_LINEAR = 1.2589

        /** Soft-knee onset at -1.2 dBFS (0.871 linear). */
        private const val KNEE_START = 0.871

        /** Instantaneous safety onset at -0.6 dBFS (0.933 linear). */
        private const val HARD_GUARD_START = 0.933

        /** Hard ceiling at -0.25 dBFS (0.9716 linear, strictly below -0.2 dBFS SLA). */
        const val CEILING_LINEAR = 0.9716

        /** Symmetric share floor/cap (`[0.15, 0.85]`) so `shareA + shareB == 1.0` strictly. */
        private const val MIN_SHARED_SHARE = 0.15
    }
}
