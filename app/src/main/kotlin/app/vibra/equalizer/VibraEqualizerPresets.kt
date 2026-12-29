/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.equalizer

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import app.vibra.equalizer.dsp.EqDspParams
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.roundToInt
import moe.rukamori.archivetune.R

@Immutable
data class VibraEqPreset(
    val id: String,
    @StringRes val nameResId: Int,
    val bandLevelsMb: List<Int>,
)

/**
 * Curated 10-band ISO equalizer presets and log2-frequency resampling for migrating legacy
 * 5-band profiles/settings to the 10-band ISO grid.
 */
object VibraEqualizerPresets {
    const val FLAT_ID = "flat"

    val presets: List<VibraEqPreset> =
        listOf(
            VibraEqPreset(
                id = FLAT_ID,
                nameResId = R.string.eq_flat,
                bandLevelsMb = listOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
            ),
            VibraEqPreset(
                id = "preset:bass_boost",
                nameResId = R.string.vibra_eq_preset_bass_boost,
                bandLevelsMb = listOf(550, 450, 300, 100, 0, 0, 0, 50, 100, 100),
            ),
            VibraEqPreset(
                id = "preset:vocal",
                nameResId = R.string.vibra_eq_preset_vocal,
                bandLevelsMb = listOf(-200, -150, -50, 100, 250, 350, 350, 200, 50, -50),
            ),
            VibraEqPreset(
                id = "preset:acoustic",
                nameResId = R.string.vibra_eq_preset_acoustic,
                bandLevelsMb = listOf(200, 200, 150, 50, 100, 100, 150, 250, 250, 150),
            ),
            VibraEqPreset(
                id = "preset:rock",
                nameResId = R.string.vibra_eq_preset_rock,
                bandLevelsMb = listOf(350, 250, 150, -50, -150, -50, 150, 300, 350, 300),
            ),
            VibraEqPreset(
                id = "preset:pop",
                nameResId = R.string.vibra_eq_preset_pop,
                bandLevelsMb = listOf(-100, 150, 300, 250, 50, -50, -50, 100, 200, 250),
            ),
            VibraEqPreset(
                id = "preset:electronic",
                nameResId = R.string.vibra_eq_preset_electronic,
                bandLevelsMb = listOf(450, 400, 150, 0, -150, 100, 50, 150, 350, 400),
            ),
            VibraEqPreset(
                id = "preset:jazz",
                nameResId = R.string.vibra_eq_preset_jazz,
                bandLevelsMb = listOf(250, 150, 50, 150, -100, -100, 0, 150, 250, 300),
            ),
            VibraEqPreset(
                id = "preset:classical",
                nameResId = R.string.vibra_eq_preset_classical,
                bandLevelsMb = listOf(300, 200, 100, 0, -100, -100, 0, 150, 250, 350),
            ),
            VibraEqPreset(
                id = "preset:late_night",
                nameResId = R.string.vibra_eq_preset_late_night,
                bandLevelsMb = listOf(250, 200, 50, -50, -100, -100, -150, -250, -350, -400),
            ),
        )

    private val presetsById: Map<String, VibraEqPreset> = presets.associateBy(VibraEqPreset::id)

    fun findById(id: String): VibraEqPreset? = presetsById[id]

    /**
     * Resamples [sourceLevelsMb] onto [targetFreqsHz] using linear interpolation on a `log2(f)`
     * frequency axis. When [sourceFreqsHz] is missing and [sourceLevelsMb] has 5 bands, falls back
     * to the legacy Android 5-band frequencies `[60, 230, 910, 3600, 14000]` Hz.
     */
    fun resampleBandLevelsByFrequency(
        sourceFreqsHz: List<Int>,
        sourceLevelsMb: List<Int>,
        targetFreqsHz: List<Int> = EqDspParams.ISO_10_BAND_FREQUENCIES_HZ,
    ): List<Int> {
        if (targetFreqsHz.isEmpty()) return emptyList()
        if (sourceLevelsMb.isEmpty()) return List(targetFreqsHz.size) { 0 }

        val effectiveSourceFreqs =
            when {
                sourceFreqsHz.size == sourceLevelsMb.size && sourceFreqsHz.all { it > 0 } -> sourceFreqsHz
                sourceLevelsMb.size == EqDspParams.LEGACY_5_BAND_FREQUENCIES_HZ.size ->
                    EqDspParams.LEGACY_5_BAND_FREQUENCIES_HZ
                sourceLevelsMb.size == targetFreqsHz.size ->
                    return sourceLevelsMb.map {
                        it.coerceIn(EqDspParams.MIN_BAND_LEVEL_MB, EqDspParams.MAX_BAND_LEVEL_MB)
                    }
                else -> return resampleByIndex(sourceLevelsMb, targetFreqsHz.size)
            }

        if (effectiveSourceFreqs == targetFreqsHz && sourceLevelsMb.size == targetFreqsHz.size) {
            return sourceLevelsMb.map {
                it.coerceIn(EqDspParams.MIN_BAND_LEVEL_MB, EqDspParams.MAX_BAND_LEVEL_MB)
            }
        }

        val sorted =
            effectiveSourceFreqs
                .indices
                .map { i -> effectiveSourceFreqs[i].toDouble() to sourceLevelsMb[i].toDouble() }
                .sortedBy { it.first }

        if (sorted.size == 1) {
            val single = sorted[0].second.roundToInt()
                .coerceIn(EqDspParams.MIN_BAND_LEVEL_MB, EqDspParams.MAX_BAND_LEVEL_MB)
            return List(targetFreqsHz.size) { single }
        }

        val logFreqs = DoubleArray(sorted.size) { ln(sorted[it].first) }

        return targetFreqsHz.map { targetHz ->
            val tf = targetHz.toDouble()
            val value =
                when {
                    tf <= sorted.first().first -> sorted.first().second
                    tf >= sorted.last().first -> sorted.last().second
                    else -> {
                        val logTarget = ln(tf)
                        var idx = 0
                        while (idx < sorted.lastIndex - 1 && sorted[idx + 1].first < tf) {
                            idx++
                        }
                        val logLo = logFreqs[idx]
                        val logHi = logFreqs[idx + 1]
                        val span = logHi - logLo
                        val t = if (span > 1e-9) (logTarget - logLo) / span else 0.0
                        sorted[idx].second + (sorted[idx + 1].second - sorted[idx].second) * t
                    }
                }
            value.roundToInt().coerceIn(EqDspParams.MIN_BAND_LEVEL_MB, EqDspParams.MAX_BAND_LEVEL_MB)
        }
    }

    private fun resampleByIndex(levelsMb: List<Int>, targetCount: Int): List<Int> {
        if (targetCount == 1) {
            return listOf(
                levelsMb.average().roundToInt()
                    .coerceIn(EqDspParams.MIN_BAND_LEVEL_MB, EqDspParams.MAX_BAND_LEVEL_MB),
            )
        }
        val lastIndex = levelsMb.lastIndex.toDouble().coerceAtLeast(1.0)
        return List(targetCount) { index ->
            val position = index * lastIndex / (targetCount - 1).toDouble()
            val lower = floor(position).toInt().coerceIn(0, levelsMb.lastIndex)
            val upper = ceil(position).toInt().coerceIn(0, levelsMb.lastIndex)
            val interpolated = levelsMb[lower] + (levelsMb[upper] - levelsMb[lower]) * (position - lower)
            interpolated.roundToInt().coerceIn(EqDspParams.MIN_BAND_LEVEL_MB, EqDspParams.MAX_BAND_LEVEL_MB)
        }
    }
}
