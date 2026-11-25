/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.tan

/**
 * Andrew Simper / Cytomic Topology-Preserving Transform (TPT) State-Variable Filter (stereo).
 *
 * Unconditionally stable under fast cutoff modulation (HPF wash-in and warm LPF fade-out sweeps),
 * click-free, and zero-allocation. Coefficients are updated per 64-frame sub-block.
 */
internal class CytomicSvf {
    enum class Mode {
        BYPASS,
        LOW_PASS,
        HIGH_PASS,
    }

    private var sampleRate = 48_000.0
    private var mode = Mode.BYPASS
    private var currentCutoffHz = 20_000.0
    private var currentQ = 0.75

    private var a1 = 0.0
    private var a2 = 0.0
    private var a3 = 0.0
    private var k = 1.0 / 0.75

    // Stereo integrator states
    private var ic1L = 0.0; private var ic2L = 0.0
    private var ic1R = 0.0; private var ic2R = 0.0

    var outL = 0.0
        private set
    var outR = 0.0
        private set

    fun configure(sr: Int) {
        sampleRate = sr.coerceAtLeast(8_000).toDouble()
        resetState()
        update(Mode.BYPASS, 20_000.0, 0.75, force = true)
    }

    fun resetState() {
        ic1L = 0.0; ic2L = 0.0
        ic1R = 0.0; ic2R = 0.0
    }

    fun update(newMode: Mode, cutoffHz: Double, q: Double = 0.75, force: Boolean = false) {
        val clampedCutoff = cutoffHz.coerceIn(18.0, sampleRate * 0.45)
        val clampedQ = q.coerceIn(0.5, 2.5)
        val effectiveMode =
            when {
                newMode == Mode.BYPASS -> Mode.BYPASS
                newMode == Mode.LOW_PASS && clampedCutoff >= sampleRate * 0.44 -> Mode.BYPASS
                newMode == Mode.HIGH_PASS && clampedCutoff <= 20.5 -> Mode.BYPASS
                else -> newMode
            }
        if (!force && effectiveMode == mode && abs(clampedCutoff - currentCutoffHz) < 0.5 && abs(clampedQ - currentQ) < 0.01) {
            return
        }
        mode = effectiveMode
        currentCutoffHz = clampedCutoff
        currentQ = clampedQ
        if (mode == Mode.BYPASS) return

        val g = tan(PI * clampedCutoff / sampleRate)
        k = 1.0 / clampedQ
        a1 = 1.0 / (1.0 + g * (g + k))
        a2 = g * a1
        a3 = g * a2
    }

    fun processStereoFrame(inL: Double, inR: Double) {
        if (mode == Mode.BYPASS) {
            outL = inL
            outR = inR
            return
        }

        val v3L = inL - ic2L
        val v1L = a1 * ic1L + a2 * v3L
        val v2L = ic2L + a2 * ic1L + a3 * v3L
        ic1L = 2.0 * v1L - ic1L
        ic2L = 2.0 * v2L - ic2L

        val v3R = inR - ic2R
        val v1R = a1 * ic1R + a2 * v3R
        val v2R = ic2R + a2 * ic1R + a3 * v3R
        ic1R = 2.0 * v1R - ic1R
        ic2R = 2.0 * v2R - ic2R

        when (mode) {
            Mode.LOW_PASS -> {
                outL = v2L
                outR = v2R
            }
            Mode.HIGH_PASS -> {
                outL = inL - k * v1L - v2L
                outR = inR - k * v1R - v2R
            }
            Mode.BYPASS -> {
                outL = inL
                outR = inR
            }
        }
    }
}
