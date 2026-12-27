/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.equalizer.dsp

import androidx.compose.runtime.Immutable
import app.vibra.equalizer.VibraEqualizerPresets
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import moe.rukamori.archivetune.playback.EqSettings

/**
 * Immutable DSP parameter snapshot published atomically from UI/Repository threads and consumed
 * lock-free by [VibraEqualizerAudioProcessor].
 */
@Immutable
class EqDspParams(
    val enabled: Boolean,
    bandGainsDb: DoubleArray,
    val bassBoostDb: Double,
    val virtualizerAmount: Double,
    val outputGainDb: Double,
    val autoHeadroomEnabled: Boolean,
) {
    val bandGainsDb: DoubleArray =
        DoubleArray(BAND_COUNT) { index ->
            bandGainsDb.getOrElse(index) { 0.0 }.coerceIn(MIN_BAND_GAIN_DB, MAX_BAND_GAIN_DB)
        }

    // Precomputed off the audio thread for the two most common sample rates; other rates cached on demand.
    private val autoHeadroom48k: Double =
        if (autoHeadroomEnabled) computeAutoHeadroomInternal(48_000) else 0.0
    private val autoHeadroom44k1: Double =
        if (autoHeadroomEnabled) computeAutoHeadroomInternal(44_100) else 0.0
    private val extraSampleRateCache = ConcurrentHashMap<Int, Double>(2)

    val isFlat: Boolean =
        bandGainsDb.all { abs(it) < BiquadFilter.BYPASS_GAIN_EPS_DB } &&
            bassBoostDb < BiquadFilter.BYPASS_GAIN_EPS_DB &&
            virtualizerAmount < VIRTUALIZER_BYPASS_EPS &&
            abs(outputGainDb) < BiquadFilter.BYPASS_GAIN_EPS_DB

    /**
     * Returns the precalculated Auto-Headroom attenuation in dB (`[-18.0, 0.0]`) for [sampleRate],
     * or `0.0` when Auto-Headroom is disabled.
     */
    fun autoHeadroomDbForSampleRate(sampleRate: Int): Double {
        if (!autoHeadroomEnabled) return 0.0
        return when (sampleRate) {
            48_000 -> autoHeadroom48k
            44_100 -> autoHeadroom44k1
            else -> extraSampleRateCache.computeIfAbsent(sampleRate, ::computeAutoHeadroomInternal)
        }
    }

    /** Effective preamp gain in dB (Auto-Headroom takes priority over manual Output Gain). */
    fun effectivePreampDb(sampleRate: Int): Double =
        if (autoHeadroomEnabled) autoHeadroomDbForSampleRate(sampleRate) else outputGainDb

    private fun computeAutoHeadroomInternal(sampleRate: Int): Double {
        val sr = sampleRate.coerceAtLeast(8_000).toDouble()
        val activeFilters = ArrayList<BiquadFilter>(BAND_COUNT + 1)

        for (i in 0 until BAND_COUNT) {
            val gain = bandGainsDb[i]
            if (abs(gain) < BiquadFilter.BYPASS_GAIN_EPS_DB) continue
            val filter = BiquadFilter()
            val freq = ISO_10_BAND_FREQUENCIES_HZ[i].toDouble()
            when (i) {
                0 -> filter.configureLowShelf(sr, freq, SHELF_Q, gain)
                BAND_COUNT - 1 -> filter.configureHighShelf(sr, freq, SHELF_Q, gain)
                else -> filter.configurePeaking(sr, freq, PEAKING_Q, gain)
            }
            activeFilters.add(filter)
        }

        if (bassBoostDb >= BiquadFilter.BYPASS_GAIN_EPS_DB) {
            val bassFilter = BiquadFilter()
            bassFilter.configureLowShelf(sr, BASS_BOOST_FREQ_HZ, SHELF_Q, bassBoostDb)
            activeFilters.add(bassFilter)
        }

        if (activeFilters.isEmpty()) return 0.0

        val fMin = 25.0
        val fMax = (sr * BiquadFilter.MAX_NYQUIST_RATIO).coerceAtLeast(fMin + 1.0)
        val logMin = ln(fMin)
        val logMax = ln(fMax)
        var maxPeakDb = 0.0

        for (step in 0 until AUTO_HEADROOM_GRID_POINTS) {
            val t = step.toDouble() / (AUTO_HEADROOM_GRID_POINTS - 1).toDouble()
            val freq = exp(logMin + (logMax - logMin) * t)
            var sumDb = 0.0
            for (fIdx in activeFilters.indices) {
                sumDb += activeFilters[fIdx].magnitudeDbAt(freq, sr)
            }
            if (sumDb > maxPeakDb) {
                maxPeakDb = sumDb
            }
        }

        return (-maxPeakDb).coerceIn(MIN_AUTO_HEADROOM_DB, 0.0)
    }

    companion object {
        const val BAND_COUNT = 10
        const val MIN_BAND_LEVEL_MB = -1500
        const val MAX_BAND_LEVEL_MB = 1500
        const val MIN_BAND_GAIN_DB = -15.0
        const val MAX_BAND_GAIN_DB = 15.0
        const val PEAKING_Q = 1.414
        const val SHELF_Q = 0.707
        const val BASS_BOOST_FREQ_HZ = 85.0
        const val BASS_BOOST_MAX_DB = 9.0
        const val SUBSONIC_HPF_HZ = 15.0
        const val MIN_AUTO_HEADROOM_DB = -18.0
        const val VIRTUALIZER_BYPASS_EPS = 0.001
        private const val AUTO_HEADROOM_GRID_POINTS = 96

        val ISO_10_BAND_FREQUENCIES_HZ: List<Int> =
            listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)

        val LEGACY_5_BAND_FREQUENCIES_HZ: List<Int> =
            listOf(60, 230, 910, 3600, 14000)

        val FLAT =
            EqDspParams(
                enabled = false,
                bandGainsDb = DoubleArray(BAND_COUNT),
                bassBoostDb = 0.0,
                virtualizerAmount = 0.0,
                outputGainDb = 0.0,
                autoHeadroomEnabled = false,
            )

        fun fromEqSettings(
            settings: EqSettings,
            sourceFreqsHz: List<Int> = emptyList(),
        ): EqDspParams {
            val normalizedMb =
                VibraEqualizerPresets.resampleBandLevelsByFrequency(
                    sourceFreqsHz = sourceFreqsHz,
                    sourceLevelsMb = settings.bandLevelsMb,
                    targetFreqsHz = ISO_10_BAND_FREQUENCIES_HZ,
                )
            val gainsDb = DoubleArray(BAND_COUNT) { idx ->
                normalizedMb.getOrElse(idx) { 0 }.coerceIn(MIN_BAND_LEVEL_MB, MAX_BAND_LEVEL_MB) / 100.0
            }
            val bassDb =
                if (settings.bassBoostEnabled) {
                    (settings.bassBoostStrength.coerceIn(0, 1000) / 1000.0) * BASS_BOOST_MAX_DB
                } else {
                    0.0
                }
            val virtAmount =
                if (settings.virtualizerEnabled) {
                    settings.virtualizerStrength.coerceIn(0, 1000) / 1000.0
                } else {
                    0.0
                }
            val outGainDb =
                if (settings.outputGainEnabled && !settings.autoHeadroomEnabled) {
                    settings.outputGainMb.coerceIn(MIN_BAND_LEVEL_MB, MAX_BAND_LEVEL_MB) / 100.0
                } else {
                    0.0
                }
            return EqDspParams(
                enabled = settings.enabled,
                bandGainsDb = gainsDb,
                bassBoostDb = bassDb,
                virtualizerAmount = virtAmount,
                outputGainDb = outGainDb,
                autoHeadroomEnabled = settings.autoHeadroomEnabled,
            )
        }
    }
}
