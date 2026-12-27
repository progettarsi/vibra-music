/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.equalizer.dsp

/**
 * Musical Mid/Side stereo widener with a 180 Hz high-pass crossover on the Side channel so low
 * frequencies remain mono-coherent and punchy without phase cancellation.
 *
 * Zero heap allocations during [processStereoFrame].
 */
internal class StereoWidenerStage {
    private val sideHpf = BiquadFilter()

    var outL: Double = 0.0
        private set
    var outR: Double = 0.0
        private set

    fun configure(sampleRate: Int) {
        sideHpf.configureHighPass(sampleRate.toDouble(), SIDE_HPF_HZ, EqDspParams.SHELF_Q)
        resetState()
    }

    fun resetState() {
        sideHpf.resetState()
    }

    fun processStereoFrame(inL: Double, inR: Double, amount: Double) {
        val clamped = amount.coerceIn(0.0, 1.0)
        if (clamped < EqDspParams.VIRTUALIZER_BYPASS_EPS) {
            outL = inL
            outR = inR
            return
        }
        val mid = 0.5 * (inL + inR)
        val side = 0.5 * (inL - inR)
        val sideHigh = sideHpf.processMono(side)
        val sideLow = side - sideHigh

        val width = 1.0 + WIDTH_BOOST * clamped
        val midComp = 1.0 - MID_COMPENSATION * clamped

        val newMid = mid * midComp
        val newSide = sideLow + sideHigh * width
        outL = newMid + newSide
        outR = newMid - newSide
    }

    companion object {
        private const val SIDE_HPF_HZ = 180.0
        private const val WIDTH_BOOST = 0.85
        private const val MID_COMPENSATION = 0.12
    }
}
