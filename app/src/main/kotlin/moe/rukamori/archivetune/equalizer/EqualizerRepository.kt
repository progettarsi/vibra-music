/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.equalizer

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.edit
import app.vibra.equalizer.VibraEqualizerPresets
import app.vibra.equalizer.dsp.EqDspParams
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.constants.EqualizerAutoHeadroomEnabledKey
import moe.rukamori.archivetune.constants.EqualizerBandLevelsMbKey
import moe.rukamori.archivetune.constants.EqualizerBassBoostEnabledKey
import moe.rukamori.archivetune.constants.EqualizerBassBoostStrengthKey
import moe.rukamori.archivetune.constants.EqualizerCustomProfilesJsonKey
import moe.rukamori.archivetune.constants.EqualizerEnabledKey
import moe.rukamori.archivetune.constants.EqualizerOutputGainEnabledKey
import moe.rukamori.archivetune.constants.EqualizerOutputGainMbKey
import moe.rukamori.archivetune.constants.EqualizerSelectedProfileIdKey
import moe.rukamori.archivetune.constants.EqualizerVirtualizerEnabledKey
import moe.rukamori.archivetune.constants.EqualizerVirtualizerStrengthKey
import moe.rukamori.archivetune.playback.EqCapabilities
import moe.rukamori.archivetune.playback.EqProfile
import moe.rukamori.archivetune.playback.EqProfilesPayload
import moe.rukamori.archivetune.playback.EqSettings
import moe.rukamori.archivetune.playback.EqualizerJson
import moe.rukamori.archivetune.playback.EqualizerPlaybackController
import moe.rukamori.archivetune.utils.dataStore

// Vibra: deterministic snapshot with non-null 10-band ISO capabilities and Cast state.
data class EqualizerRepositorySnapshot(
    val selectedProfileId: String,
    val settings: EqSettings,
    val capabilities: EqCapabilities,
    val profiles: List<EqProfile>,
    val isCastActive: Boolean = false,
)

// Vibra: abstraction for pure-JVM unit testing of use cases and ViewModel.
interface EqualizerStore {
    fun observe(): Flow<EqualizerRepositorySnapshot>

    fun previewLive(settings: EqSettings)

    suspend fun setEnabled(enabled: Boolean)

    suspend fun updateBandLevels(levelsMb: List<Int>)

    suspend fun setOutputGainEnabled(enabled: Boolean)

    suspend fun setOutputGainMb(gainMb: Int)

    suspend fun setBassBoost(
        enabled: Boolean,
        strength: Int,
    )

    suspend fun setVirtualizer(
        enabled: Boolean,
        strength: Int,
    )

    suspend fun setAutoHeadroomEnabled(enabled: Boolean)

    suspend fun applyBuiltInPreset(presetId: String): Boolean

    suspend fun resetAll()

    suspend fun applyProfile(profile: EqProfile)

    suspend fun saveProfile(
        name: String,
        centerFrequenciesHz: List<Int>,
        settings: EqSettings,
    ): EqProfile

    suspend fun deleteProfile(profileId: String)

    suspend fun importProfiles(uri: Uri): Int

    suspend fun exportProfile(
        uri: Uri,
        profile: EqProfile,
    )
}

@Singleton
class EqualizerRepository
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val playbackController: EqualizerPlaybackController,
    ) : EqualizerStore {
        override fun observe(): Flow<EqualizerRepositorySnapshot> {
            val capabilities = playbackController.capabilities
            return combine(
                context.dataStore.data.map { preferences ->
                    val profiles = decodeProfiles(preferences[EqualizerCustomProfilesJsonKey])
                    val rawSelectedId = preferences[EqualizerSelectedProfileIdKey] ?: FLAT_PROFILE_ID
                    // Vibra: migrate legacy HAL system presets ("system:N") to manual while keeping levels.
                    val normalizedSelectedId =
                        if (rawSelectedId.startsWith(LEGACY_SYSTEM_PREFIX)) {
                            MANUAL_PROFILE_ID
                        } else {
                            rawSelectedId
                        }
                    val rawLevels = decodeLevels(preferences[EqualizerBandLevelsMbKey])
                    val normalizedLevels =
                        VibraEqualizerPresets.resampleBandLevelsByFrequency(
                            sourceFreqsHz = emptyList(),
                            sourceLevelsMb = rawLevels,
                            targetFreqsHz = capabilities.centerFreqHz,
                        )
                    EqualizerRepositorySnapshot(
                        selectedProfileId = normalizedSelectedId,
                        settings =
                            EqSettings(
                                enabled = preferences[EqualizerEnabledKey] ?: false,
                                bandLevelsMb = normalizedLevels,
                                outputGainEnabled = preferences[EqualizerOutputGainEnabledKey] ?: false,
                                outputGainMb = (preferences[EqualizerOutputGainMbKey] ?: 0).coerceIn(
                                    EqDspParams.MIN_BAND_LEVEL_MB,
                                    EqDspParams.MAX_BAND_LEVEL_MB,
                                ),
                                bassBoostEnabled = preferences[EqualizerBassBoostEnabledKey] ?: false,
                                bassBoostStrength = (preferences[EqualizerBassBoostStrengthKey] ?: 0).coerceIn(0, 1000),
                                virtualizerEnabled = preferences[EqualizerVirtualizerEnabledKey] ?: false,
                                virtualizerStrength = (preferences[EqualizerVirtualizerStrengthKey] ?: 0).coerceIn(0, 1000),
                                autoHeadroomEnabled = preferences[EqualizerAutoHeadroomEnabledKey] ?: false,
                            ),
                        capabilities = capabilities,
                        profiles = profiles,
                    )
                },
                playbackController.isCastActive,
            ) { snapshot, castActive ->
                snapshot.copy(isCastActive = castActive)
            }.distinctUntilChanged().flowOn(Dispatchers.IO)
        }

        override fun previewLive(settings: EqSettings) {
            playbackController.previewLive(settings)
        }

        override suspend fun setEnabled(enabled: Boolean) = edit { it[EqualizerEnabledKey] = enabled }

        override suspend fun updateBandLevels(levelsMb: List<Int>) {
            val normalized =
                VibraEqualizerPresets.resampleBandLevelsByFrequency(
                    sourceFreqsHz = emptyList(),
                    sourceLevelsMb = levelsMb,
                    targetFreqsHz = EqDspParams.ISO_10_BAND_FREQUENCIES_HZ,
                )
            edit {
                it[EqualizerBandLevelsMbKey] = EqualizerJson.json.encodeToString(normalized)
                it[EqualizerSelectedProfileIdKey] = MANUAL_PROFILE_ID
            }
        }

        override suspend fun setOutputGainEnabled(enabled: Boolean) = editManual { it[EqualizerOutputGainEnabledKey] = enabled }

        override suspend fun setOutputGainMb(gainMb: Int) =
            editManual {
                it[EqualizerOutputGainMbKey] =
                    gainMb.coerceIn(EqDspParams.MIN_BAND_LEVEL_MB, EqDspParams.MAX_BAND_LEVEL_MB)
            }

        override suspend fun setBassBoost(
            enabled: Boolean,
            strength: Int,
        ) = editManual {
            it[EqualizerBassBoostEnabledKey] = enabled
            it[EqualizerBassBoostStrengthKey] = strength.coerceIn(0, 1000)
        }

        override suspend fun setVirtualizer(
            enabled: Boolean,
            strength: Int,
        ) = editManual {
            it[EqualizerVirtualizerEnabledKey] = enabled
            it[EqualizerVirtualizerStrengthKey] = strength.coerceIn(0, 1000)
        }

        override suspend fun setAutoHeadroomEnabled(enabled: Boolean) = editManual { it[EqualizerAutoHeadroomEnabledKey] = enabled }

        override suspend fun applyBuiltInPreset(presetId: String): Boolean {
            val preset = VibraEqualizerPresets.findById(presetId) ?: return false
            edit { preferences ->
                preferences[EqualizerEnabledKey] = true
                preferences[EqualizerBandLevelsMbKey] = EqualizerJson.json.encodeToString(preset.bandLevelsMb)
                preferences[EqualizerSelectedProfileIdKey] = preset.id
            }
            return true
        }

        // Vibra: resets bands and enhancements to Flat while preserving master ON/OFF and Auto headroom.
        override suspend fun resetAll() =
            edit { preferences ->
                preferences[EqualizerBandLevelsMbKey] =
                    EqualizerJson.json.encodeToString(List(EqDspParams.BAND_COUNT) { 0 })
                preferences[EqualizerSelectedProfileIdKey] = FLAT_PROFILE_ID
                preferences[EqualizerBassBoostStrengthKey] = 0
                preferences[EqualizerBassBoostEnabledKey] = false
                preferences[EqualizerVirtualizerStrengthKey] = 0
                preferences[EqualizerVirtualizerEnabledKey] = false
                preferences[EqualizerOutputGainMbKey] = 0
                preferences[EqualizerOutputGainEnabledKey] = false
            }

        override suspend fun applyProfile(profile: EqProfile) {
            edit { preferences ->
                writeProfileSettings(preferences, profile)
                preferences[EqualizerSelectedProfileIdKey] = "$PROFILE_PREFIX${profile.id}"
            }
        }

        override suspend fun saveProfile(
            name: String,
            centerFrequenciesHz: List<Int>,
            settings: EqSettings,
        ): EqProfile {
            val normalizedLevels =
                VibraEqualizerPresets.resampleBandLevelsByFrequency(
                    sourceFreqsHz = centerFrequenciesHz,
                    sourceLevelsMb = settings.bandLevelsMb,
                    targetFreqsHz = EqDspParams.ISO_10_BAND_FREQUENCIES_HZ,
                )
            val profile =
                EqProfile(
                    id = UUID.randomUUID().toString(),
                    name = name,
                    bandCenterFreqHz = EqDspParams.ISO_10_BAND_FREQUENCIES_HZ,
                    bandLevelsMb = normalizedLevels,
                    outputGainMb = settings.outputGainMb.coerceIn(EqDspParams.MIN_BAND_LEVEL_MB, EqDspParams.MAX_BAND_LEVEL_MB),
                    outputGainEnabled = settings.outputGainEnabled,
                    bassBoostStrength = settings.bassBoostStrength.coerceIn(0, 1000),
                    bassBoostEnabled = settings.bassBoostEnabled,
                    virtualizerStrength = settings.virtualizerStrength.coerceIn(0, 1000),
                    virtualizerEnabled = settings.virtualizerEnabled,
                    autoHeadroomEnabled = settings.autoHeadroomEnabled,
                )
            edit { preferences ->
                val profiles = decodeProfiles(preferences[EqualizerCustomProfilesJsonKey])
                preferences[EqualizerCustomProfilesJsonKey] = encodeProfiles(profiles + profile)
                preferences[EqualizerSelectedProfileIdKey] = "$PROFILE_PREFIX${profile.id}"
            }
            return profile
        }

        override suspend fun deleteProfile(profileId: String) {
            edit { preferences ->
                val profiles = decodeProfiles(preferences[EqualizerCustomProfilesJsonKey])
                preferences[EqualizerCustomProfilesJsonKey] = encodeProfiles(profiles.filterNot { it.id == profileId })
                if (preferences[EqualizerSelectedProfileIdKey] == "$PROFILE_PREFIX$profileId") {
                    preferences[EqualizerSelectedProfileIdKey] = MANUAL_PROFILE_ID
                }
            }
        }

        override suspend fun importProfiles(uri: Uri): Int =
            withContext(Dispatchers.IO) {
                val raw =
                    context.contentResolver
                        .openInputStream(uri)
                        ?.bufferedReader()
                        ?.use { it.readText() }
                        ?: error("Unable to open equalizer profile")
                val imported = decodeImport(raw)
                require(imported.isNotEmpty())
                context.dataStore.edit { preferences ->
                    val existing = decodeProfiles(preferences[EqualizerCustomProfilesJsonKey])
                    val existingIds = existing.mapTo(mutableSetOf()) { it.id }
                    val normalized =
                        imported.map { profile ->
                            val id = profile.id.takeIf { it.isNotBlank() && existingIds.add(it) } ?: uniqueId(existingIds)
                            profile.copy(id = id, name = profile.name.trim())
                        }
                    preferences[EqualizerCustomProfilesJsonKey] = encodeProfiles(existing + normalized)
                    writeProfileSettings(preferences, normalized.first())
                    preferences[EqualizerSelectedProfileIdKey] = "$PROFILE_PREFIX${normalized.first().id}"
                }
                imported.size
            }

        override suspend fun exportProfile(
            uri: Uri,
            profile: EqProfile,
        ) = withContext(Dispatchers.IO) {
            val raw = EqualizerJson.json.encodeToString(EqProfilesPayload(listOf(profile)))
            val output = context.contentResolver.openOutputStream(uri) ?: error("Unable to open equalizer profile")
            output.bufferedWriter().use { it.write(raw) }
        }

        private suspend fun edit(block: suspend (MutablePreferences) -> Unit) {
            withContext(Dispatchers.IO) { context.dataStore.edit(block) }
        }

        private suspend fun editManual(block: suspend (MutablePreferences) -> Unit) {
            edit { preferences ->
                block(preferences)
                preferences[EqualizerSelectedProfileIdKey] = MANUAL_PROFILE_ID
            }
        }

        private fun writeProfileSettings(
            preferences: MutablePreferences,
            profile: EqProfile,
        ) {
            // Vibra: resample legacy 5-band or custom-frequency profiles onto the 10-band ISO grid.
            val resampled =
                VibraEqualizerPresets.resampleBandLevelsByFrequency(
                    sourceFreqsHz = profile.bandCenterFreqHz,
                    sourceLevelsMb = profile.bandLevelsMb,
                    targetFreqsHz = EqDspParams.ISO_10_BAND_FREQUENCIES_HZ,
                )
            preferences[EqualizerEnabledKey] = true
            preferences[EqualizerBandLevelsMbKey] = EqualizerJson.json.encodeToString(resampled)
            preferences[EqualizerOutputGainMbKey] =
                profile.outputGainMb.coerceIn(EqDspParams.MIN_BAND_LEVEL_MB, EqDspParams.MAX_BAND_LEVEL_MB)
            preferences[EqualizerOutputGainEnabledKey] = profile.outputGainEnabled ?: (profile.outputGainMb != 0)
            preferences[EqualizerBassBoostStrengthKey] = profile.bassBoostStrength.coerceIn(0, 1000)
            preferences[EqualizerBassBoostEnabledKey] = profile.bassBoostEnabled ?: (profile.bassBoostStrength != 0)
            preferences[EqualizerVirtualizerStrengthKey] = profile.virtualizerStrength.coerceIn(0, 1000)
            preferences[EqualizerVirtualizerEnabledKey] = profile.virtualizerEnabled ?: (profile.virtualizerStrength != 0)
            preferences[EqualizerAutoHeadroomEnabledKey] = profile.autoHeadroomEnabled
        }

        private fun decodeLevels(raw: String?): List<Int> =
            raw
                ?.takeIf(String::isNotBlank)
                ?.let { runCatching { EqualizerJson.json.decodeFromString<List<Int>>(it) }.getOrNull() }
                .orEmpty()

        private fun decodeProfiles(raw: String?): List<EqProfile> =
            raw
                ?.takeIf(String::isNotBlank)
                ?.let { runCatching { EqualizerJson.json.decodeFromString<EqProfilesPayload>(it).profiles }.getOrNull() }
                .orEmpty()

        private fun decodeImport(raw: String): List<EqProfile> =
            runCatching { EqualizerJson.json.decodeFromString<EqProfilesPayload>(raw).profiles }.getOrNull()
                ?: runCatching { EqualizerJson.json.decodeFromString<List<EqProfile>>(raw) }.getOrDefault(emptyList())

        private fun encodeProfiles(profiles: List<EqProfile>): String =
            EqualizerJson.json.encodeToString(EqProfilesPayload(profiles.distinctBy(EqProfile::id).sortedBy { it.name.lowercase() }))

        private fun uniqueId(existingIds: MutableSet<String>): String =
            generateSequence { UUID.randomUUID().toString() }.first(existingIds::add)

        private companion object {
            const val FLAT_PROFILE_ID = VibraEqualizerPresets.FLAT_ID
            const val MANUAL_PROFILE_ID = "manual"
            const val PROFILE_PREFIX = "profile:"
            const val LEGACY_SYSTEM_PREFIX = "system:"
        }
    }
