/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.equalizer

import android.net.Uri
import app.vibra.equalizer.VibraEqualizerPresets
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import moe.rukamori.archivetune.playback.EqCapabilities
import moe.rukamori.archivetune.playback.EqProfile
import moe.rukamori.archivetune.playback.EqSettings

// Vibra: removed dead EqualizerControlMode / EqualizerTone; capabilities are always non-null.
data class EqualizerConfiguration(
    val selectedProfileId: String,
    val settings: EqSettings,
    val capabilities: EqCapabilities,
    val profiles: List<EqProfile>,
    val isCastActive: Boolean = false,
)

class ObserveEqualizerUseCase(
    private val store: EqualizerStore,
) {
    @Inject
    constructor(repository: EqualizerRepository) : this(repository as EqualizerStore)

    operator fun invoke(): Flow<EqualizerConfiguration> =
        store.observe().map { snapshot ->
            val normalizedLevels =
                VibraEqualizerPresets.resampleBandLevelsByFrequency(
                    sourceFreqsHz = emptyList(),
                    sourceLevelsMb = snapshot.settings.bandLevelsMb,
                    targetFreqsHz = snapshot.capabilities.centerFreqHz,
                )
            EqualizerConfiguration(
                selectedProfileId = snapshot.selectedProfileId,
                settings = snapshot.settings.copy(bandLevelsMb = normalizedLevels),
                capabilities = snapshot.capabilities,
                profiles = snapshot.profiles,
                isCastActive = snapshot.isCastActive,
            )
        }
}

class UpdateEqualizerUseCase(
    private val store: EqualizerStore,
) {
    @Inject
    constructor(repository: EqualizerRepository) : this(repository as EqualizerStore)

    fun previewLive(settings: EqSettings) = store.previewLive(settings)

    suspend fun setEnabled(enabled: Boolean) = store.setEnabled(enabled)

    suspend fun updateBandLevels(levelsMb: List<Int>) = store.updateBandLevels(levelsMb)

    suspend fun resetAll() = store.resetAll()

    suspend fun setOutputGainEnabled(enabled: Boolean) = store.setOutputGainEnabled(enabled)

    suspend fun setOutputGainMb(value: Int) = store.setOutputGainMb(value)

    suspend fun setBassBoost(
        enabled: Boolean,
        strength: Int,
    ) = store.setBassBoost(enabled, strength)

    suspend fun setVirtualizer(
        enabled: Boolean,
        strength: Int,
    ) = store.setVirtualizer(enabled, strength)

    suspend fun setAutoHeadroomEnabled(enabled: Boolean) = store.setAutoHeadroomEnabled(enabled)
}

class ManageEqualizerProfilesUseCase(
    private val store: EqualizerStore,
) {
    @Inject
    constructor(repository: EqualizerRepository) : this(repository as EqualizerStore)

    suspend fun save(
        name: String,
        configuration: EqualizerConfiguration,
    ): EqProfile =
        store.saveProfile(
            name = name.trim(),
            centerFrequenciesHz = configuration.capabilities.centerFreqHz,
            settings = configuration.settings,
        )

    suspend fun apply(profile: EqProfile) = store.applyProfile(profile)

    suspend fun delete(profileId: String) = store.deleteProfile(profileId)

    suspend fun import(uri: Uri): Int = store.importProfiles(uri)

    suspend fun export(
        uri: Uri,
        profile: EqProfile,
    ) = store.exportProfile(uri, profile)
}

class ApplyEqualizerPresetUseCase(
    private val store: EqualizerStore,
) {
    @Inject
    constructor(repository: EqualizerRepository) : this(repository as EqualizerStore)

    suspend operator fun invoke(presetId: String): Boolean = store.applyBuiltInPreset(presetId)
}
