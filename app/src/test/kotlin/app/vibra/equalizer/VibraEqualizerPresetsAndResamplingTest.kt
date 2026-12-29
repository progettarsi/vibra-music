/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.equalizer

import app.vibra.equalizer.dsp.EqDspParams
import moe.rukamori.archivetune.playback.EqProfile
import moe.rukamori.archivetune.playback.EqProfilesPayload
import moe.rukamori.archivetune.playback.EqualizerJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VibraEqualizerPresetsAndResamplingTest {

    @Test
    fun curatedPresets_have10ValidBandsAndUniqueIds() {
        val presets = VibraEqualizerPresets.presets
        assertEquals(10, presets.size)
        assertEquals(presets.size, presets.map { it.id }.distinct().size)

        val flat = VibraEqualizerPresets.findById(VibraEqualizerPresets.FLAT_ID)
        assertNotNull(flat)
        assertEquals(List(10) { 0 }, flat!!.bandLevelsMb)

        for (preset in presets) {
            assertEquals("Preset ${preset.id} must have 10 bands", 10, preset.bandLevelsMb.size)
            assertTrue(
                "Preset ${preset.id} levels out of range",
                preset.bandLevelsMb.all { it in EqDspParams.MIN_BAND_LEVEL_MB..EqDspParams.MAX_BAND_LEVEL_MB },
            )
            assertEquals(preset, VibraEqualizerPresets.findById(preset.id))
        }
        assertNull(VibraEqualizerPresets.findById("system:0"))
    }

    @Test
    fun resampleLegacy5Band_withoutSourceFrequencies_usesFallbackAndLog2Interpolation() {
        val legacy5Levels = listOf(600, 200, 0, -200, 400)
        val resampled =
            VibraEqualizerPresets.resampleBandLevelsByFrequency(
                sourceFreqsHz = emptyList(),
                sourceLevelsMb = legacy5Levels,
            )

        assertEquals(10, resampled.size)
        // 31 Hz <= 60 Hz -> clamps to 600 mB
        assertEquals(600, resampled[0])
        // 62 Hz is just above 60 Hz -> very close to 600 mB
        assertTrue("62 Hz should be near 600 mB, got ${resampled[1]}", resampled[1] in 580..600)
        // 125 Hz is roughly midway in log2 between 60 Hz (600) and 230 Hz (200) -> ~380 mB
        assertTrue("125 Hz should interpolate smoothly, got ${resampled[2]}", resampled[2] in 350..420)
        // 16000 Hz >= 14000 Hz -> clamps to 400 mB
        assertEquals(400, resampled[9])
    }

    @Test
    fun resample_withExplicitFrequencies_matchesExactNodesAndClampsRange() {
        val freqs = listOf(60, 230, 910, 3600, 14000)
        val levels = listOf(2000, 0, -2000, 500, 1000) // out-of-range values should clamp to +-1500
        val resampled =
            VibraEqualizerPresets.resampleBandLevelsByFrequency(
                sourceFreqsHz = freqs,
                sourceLevelsMb = levels,
                targetFreqsHz = EqDspParams.ISO_10_BAND_FREQUENCIES_HZ,
            )
        assertEquals(10, resampled.size)
        assertEquals(1500, resampled[0])
        assertTrue(resampled.all { it in EqDspParams.MIN_BAND_LEVEL_MB..EqDspParams.MAX_BAND_LEVEL_MB })
    }

    @Test
    fun eqProfileJsonRoundtrip_preservesAllFields() {
        val original =
            EqProfile(
                id = "custom-1",
                name = "Studio Warm",
                bandCenterFreqHz = EqDspParams.ISO_10_BAND_FREQUENCIES_HZ,
                bandLevelsMb = listOf(300, 250, 150, 50, 0, -50, 0, 100, 150, 100),
                outputGainMb = -200,
                outputGainEnabled = true,
                bassBoostStrength = 400,
                bassBoostEnabled = true,
                virtualizerStrength = 250,
                virtualizerEnabled = true,
                autoHeadroomEnabled = true,
            )
        val encoded = EqualizerJson.json.encodeToString(EqProfilesPayload(listOf(original)))
        val decoded = EqualizerJson.json.decodeFromString<EqProfilesPayload>(encoded)

        assertEquals(1, decoded.profiles.size)
        assertEquals(original, decoded.profiles.first())
    }
}
