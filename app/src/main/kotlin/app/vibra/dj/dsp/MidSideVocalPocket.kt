/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/**
 * Post-summation Mid/Side dynamic vocal pocket EQ (`1.1 kHz`, `Q = 0.7`) acting exclusively on the
 * stereo center (`Mid = (L + R) / 2`) while preserving stereo ambience (`Side = (L - R) / 2`).
 *
 * Includes an automatic **mono-track guard**: on mono / dual-mono tracks (`E_side / E_mid < 0.05`),
 * attenuation on `Mid` is smoothly capped to `-3.0 dB` so the entire mix is never ducked away.
 */
internal class MidSideVocalPocket {
    private var sampleRate = 48_000.0
    private var b0 = 1.0; private var b1 = 0.0; private var b2 = 0.0; private var a1 = 0.0; private var a2 = 0.0
    private var z1 = 0.0; private var z2 = 0.0
    private var currentGainDb = 0.0

    // Running Mid/Side energy tracker for mono-track guard (~80 ms EMA)
    private var midEnergyEma = 1e-6
    private var sideEnergyEma = 1e-6
    private var emaAlpha = 0.00026

    // Bandpass vocal-presence energy probe (~300 Hz - 3.5 kHz proxy on Mid)
    private var vLp = 0.0
    private var vHpPrevIn = 0.0
    private var vHpPrevOut = 0.0
    private var vocalEnergyEma = 0.0
    private var vLpAlpha = 0.35
    private var vHpAlpha = 0.96

    var outL = 0.0
        private set
    var outR = 0.0
        private set

    val measuredVocalRms: Float
        get() = kotlin.math.sqrt(vocalEnergyEma.coerceAtLeast(0.0)).toFloat()

    val stereoWidthRatio: Double
        get() = (sideEnergyEma / (midEnergyEma + 1e-9)).coerceIn(0.0, 2.0)

    fun configure(sr: Int) {
        sampleRate = sr.coerceAtLeast(8_000).toDouble()
        emaAlpha = 1.0 - exp(-1.0 / (0.080 * sampleRate))
        vLpAlpha = 1.0 - exp(-2.0 * PI * 3_400.0 / sampleRate)
        val rcHp = 1.0 / (2.0 * PI * 320.0)
        vHpAlpha = rcHp / (rcHp + 1.0 / sampleRate)
        resetState()
        updateGainDb(0.0, force = true)
    }

    fun resetState() {
        z1 = 0.0; z2 = 0.0
        midEnergyEma = 1e-6
        sideEnergyEma = 1e-6
        vLp = 0.0; vHpPrevIn = 0.0; vHpPrevOut = 0.0
        vocalEnergyEma = 0.0
    }

    /**
     * Updates the peaking EQ gain on `Mid` in dB (typically `0.0` down to `-9.0 dB`), applying the
     * mono-track guard automatically.
     */
    fun updateGainDb(requestedGainDb: Double, force: Boolean = false) {
        val width = stereoWidthRatio
        // Smooth mono-track guard: when width < 0.05 cap cut at -3.0 dB; full cut unlocked by width >= 0.15.
        val monoBlend = ((width - MONO_WIDTH_FLOOR) / (STEREO_WIDTH_FULL - MONO_WIDTH_FLOOR)).coerceIn(0.0, 1.0)
        val maxCutDb = MONO_MAX_CUT_DB + (FULL_MAX_CUT_DB - MONO_MAX_CUT_DB) * monoBlend
        val effectiveDb = requestedGainDb.coerceIn(maxCutDb, 3.0)

        if (!force && abs(effectiveDb - currentGainDb) < 0.05) return
        currentGainDb = effectiveDb

        if (abs(effectiveDb) < 0.02) {
            b0 = 1.0; b1 = 0.0; b2 = 0.0; a1 = 0.0; a2 = 0.0
            return
        }

        val a = 10.0.pow(effectiveDb / 40.0)
        val w0 = 2.0 * PI * VOCAL_CENTER_HZ / sampleRate
        val sinW = sin(w0)
        val cosW = cos(w0)
        val alpha = sinW / (2.0 * VOCAL_Q)
        val norm = 1.0 + alpha / a

        b0 = (1.0 + alpha * a) / norm
        b1 = (-2.0 * cosW) / norm
        b2 = (1.0 - alpha * a) / norm
        a1 = (-2.0 * cosW) / norm
        a2 = (1.0 - alpha / a) / norm
    }

    fun processStereoFrame(inL: Double, inR: Double) {
        val mid = 0.5 * (inL + inR)
        val side = 0.5 * (inL - inR)

        // Update stereo width and vocal-band Mid energy probe
        midEnergyEma += (mid * mid - midEnergyEma) * emaAlpha
        sideEnergyEma += (side * side - sideEnergyEma) * emaAlpha

        val hp = vHpAlpha * (vHpPrevOut + mid - vHpPrevIn)
        vHpPrevIn = mid
        vHpPrevOut = hp
        vLp += (hp - vLp) * vLpAlpha
        vocalEnergyEma += (vLp * vLp - vocalEnergyEma) * emaAlpha

        val processedMid =
            if (abs(currentGainDb) < 0.02) {
                mid
            } else {
                val y = b0 * mid + z1
                z1 = b1 * mid - a1 * y + z2
                z2 = b2 * mid - a2 * y
                y
            }

        outL = processedMid + side
        outR = processedMid - side
    }

    companion object {
        const val VOCAL_CENTER_HZ = 1_100.0
        const val VOCAL_Q = 0.70
        private const val MONO_WIDTH_FLOOR = 0.05
        private const val STEREO_WIDTH_FULL = 0.15
        private const val MONO_MAX_CUT_DB = -3.0
        private const val FULL_MAX_CUT_DB = -10.0
    }
}
