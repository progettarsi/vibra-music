/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.viewmodels

import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vibra.equalizer.VibraEqualizerPresets
import app.vibra.equalizer.dsp.EqDspParams
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.equalizer.ApplyEqualizerPresetUseCase
import moe.rukamori.archivetune.equalizer.EqualizerConfiguration
import moe.rukamori.archivetune.equalizer.ManageEqualizerProfilesUseCase
import moe.rukamori.archivetune.equalizer.ObserveEqualizerUseCase
import moe.rukamori.archivetune.equalizer.UpdateEqualizerUseCase
import moe.rukamori.archivetune.playback.EqProfile

sealed interface EqualizerScreenState {
    data object Loading : EqualizerScreenState

    data class Success(
        val model: EqualizerUiModel,
    ) : EqualizerScreenState

    data class Error(
        val messageResId: Int,
    ) : EqualizerScreenState
}

@Immutable
data class EqualizerUiModel(
    val enabled: Boolean,
    val selectedProfileId: String,
    val presets: EqualizerPresetUiModels,
    val bands: EqualizerBandUiModels,
    val minimumBandLevelMb: Int,
    val maximumBandLevelMb: Int,
    val outputGainEnabled: Boolean,
    val outputGainMb: Int,
    val bassBoostEnabled: Boolean,
    val bassBoostStrength: Int,
    val virtualizerEnabled: Boolean,
    val virtualizerStrength: Int,
    val autoHeadroomEnabled: Boolean,
    val isCastActive: Boolean,
    val profiles: EqualizerProfileUiModels,
    val saveProfileDialog: SaveEqualizerProfileUiModel,
    val manageProfilesVisible: Boolean,
)

@Immutable
data class EqualizerPresetUiModels(
    private val values: List<EqualizerPresetUiModel>,
) {
    val size: Int get() = values.size

    operator fun get(index: Int): EqualizerPresetUiModel = values[index]
}

@Immutable
data class EqualizerPresetUiModel(
    val id: String,
    @StringRes val nameResId: Int,
    val isSelected: Boolean,
)

@Immutable
data class EqualizerBandUiModels(
    private val values: List<EqualizerBandUiModel>,
) {
    val size: Int get() = values.size

    operator fun get(index: Int): EqualizerBandUiModel = values[index]
}

@Immutable
data class EqualizerBandUiModel(
    val index: Int,
    val centerFrequencyHz: Int,
    val levelMb: Int,
)

@Immutable
data class EqualizerProfileUiModels(
    private val values: List<EqualizerProfileUiModel>,
) {
    val size: Int get() = values.size

    operator fun get(index: Int): EqualizerProfileUiModel = values[index]
}

@Immutable
data class EqualizerProfileUiModel(
    val id: String,
    val name: String,
    val isSelected: Boolean,
)

@Immutable
data class SaveEqualizerProfileUiModel(
    val visible: Boolean = false,
    val name: String = "",
)

sealed interface EqualizerEffect {
    data class ShowMessage(
        val messageResId: Int,
        val quantity: Int? = null,
    ) : EqualizerEffect

    data object OpenImportDocument : EqualizerEffect

    data class CreateExportDocument(
        val suggestedName: String,
    ) : EqualizerEffect
}

private data class EqualizerDraft(
    val bandLevelsMb: List<Int>? = null,
    val outputGainMb: Int? = null,
    val bassBoostStrength: Int? = null,
    val bassBoostEnabled: Boolean? = null,
    val virtualizerStrength: Int? = null,
    val virtualizerEnabled: Boolean? = null,
)

private sealed interface EqualizerConfigurationResult {
    data object Loading : EqualizerConfigurationResult

    data class Data(
        val configuration: EqualizerConfiguration,
    ) : EqualizerConfigurationResult

    data object Error : EqualizerConfigurationResult
}

@HiltViewModel
class EqualizerViewModel
    @Inject
    constructor(
        observeEqualizer: ObserveEqualizerUseCase,
        private val updateEqualizer: UpdateEqualizerUseCase,
        private val applyPreset: ApplyEqualizerPresetUseCase,
        private val manageProfiles: ManageEqualizerProfilesUseCase,
    ) : ViewModel() {
        private val effectsFlow = MutableSharedFlow<EqualizerEffect>(extraBufferCapacity = 2)
        val effects = effectsFlow.asSharedFlow()

        private val draft = MutableStateFlow(EqualizerDraft())
        private val saveDialog = MutableStateFlow(SaveEqualizerProfileUiModel())
        private val manageProfilesVisible = MutableStateFlow(false)
        private var pendingExportProfileId: String? = null

        @Volatile
        private var latestConfiguration: EqualizerConfiguration? = null

        // Vibra: WhileSubscribed(5_000) + Dispatchers.Default + distinctUntilChanged per PERFORMANCE_ANDROID.md §6.
        private val configurationResult: StateFlow<EqualizerConfigurationResult> =
            observeEqualizer()
                .onEach { latestConfiguration = it }
                .map<EqualizerConfiguration, EqualizerConfigurationResult> { configuration ->
                    EqualizerConfigurationResult.Data(configuration)
                }.catch { throwable ->
                    if (throwable is CancellationException) throw throwable
                    emit(EqualizerConfigurationResult.Error)
                }.flowOn(Dispatchers.Default)
                .distinctUntilChanged()
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EqualizerConfigurationResult.Loading)

        private val configuration: EqualizerConfiguration?
            get() = (configurationResult.value as? EqualizerConfigurationResult.Data)?.configuration ?: latestConfiguration

        private var bandCommitJob: Job? = null
        private var outputGainCommitJob: Job? = null
        private var bassBoostCommitJob: Job? = null
        private var virtualizerCommitJob: Job? = null

        val state: StateFlow<EqualizerScreenState> =
            combine(
                configurationResult,
                draft,
                saveDialog,
                manageProfilesVisible,
            ) { result, currentDraft, profileDialog, profilesVisible ->
                when (result) {
                    EqualizerConfigurationResult.Loading -> {
                        EqualizerScreenState.Loading
                    }

                    EqualizerConfigurationResult.Error -> {
                        EqualizerScreenState.Error(R.string.error_unknown)
                    }

                    is EqualizerConfigurationResult.Data -> {
                        EqualizerScreenState.Success(
                            result.configuration.toUiModel(
                                draft = currentDraft,
                                saveDialog = profileDialog,
                                manageProfilesVisible = profilesVisible,
                            ),
                        )
                    }
                }
            }.flowOn(Dispatchers.Default)
                .distinctUntilChanged()
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EqualizerScreenState.Loading)

        fun setEnabled(enabled: Boolean) {
            configuration?.let { config ->
                updateEqualizer.previewLive(config.withDraft(draft.value).settings.copy(enabled = enabled))
            }
            launchUpdate { updateEqualizer.setEnabled(enabled) }
        }

        fun applyPreset(presetId: String) {
            val preset = VibraEqualizerPresets.findById(presetId) ?: return
            draft.value = EqualizerDraft()
            configuration?.let { config ->
                updateEqualizer.previewLive(
                    config.settings.copy(
                        enabled = true,
                        bandLevelsMb = preset.bandLevelsMb,
                    ),
                )
            }
            launchUpdate { applyPreset.invoke(presetId) }
        }

        fun updateBandDraft(
            index: Int,
            valueMb: Int,
        ) {
            val config = configuration ?: return
            val capabilities = config.capabilities
            if (index !in 0 until capabilities.bandCount) return
            val clamped = valueMb.coerceIn(capabilities.minBandLevelMb, capabilities.maxBandLevelMb)
            var nextDraftSnapshot = draft.value
            draft.update { current ->
                val levels =
                    VibraEqualizerPresets
                        .resampleBandLevelsByFrequency(
                            sourceFreqsHz = emptyList(),
                            sourceLevelsMb = current.bandLevelsMb ?: config.settings.bandLevelsMb,
                            targetFreqsHz = capabilities.centerFreqHz,
                        ).toMutableList()
                levels[index] = clamped
                current.copy(bandLevelsMb = levels).also { nextDraftSnapshot = it }
            }
            updateEqualizer.previewLive(config.withDraft(nextDraftSnapshot).settings)
        }

        fun commitBands() {
            val levels = draft.value.bandLevelsMb ?: return
            bandCommitJob?.cancel()
            bandCommitJob =
                launchUpdate {
                    updateEqualizer.updateBandLevels(levels)
                    // Clear draft only if no newer drag superseded the committed value.
                    draft.update { current ->
                        if (current.bandLevelsMb == levels) current.copy(bandLevelsMb = null) else current
                    }
                }
        }

        fun resetAll() {
            draft.value = EqualizerDraft()
            configuration?.let { config ->
                updateEqualizer.previewLive(
                    config.settings.copy(
                        bandLevelsMb = List(EqDspParams.BAND_COUNT) { 0 },
                        bassBoostEnabled = false,
                        bassBoostStrength = 0,
                        virtualizerEnabled = false,
                        virtualizerStrength = 0,
                        outputGainEnabled = false,
                        outputGainMb = 0,
                    ),
                )
            }
            launchUpdate { updateEqualizer.resetAll() }
        }

        fun setOutputGainEnabled(enabled: Boolean) {
            configuration?.let { config ->
                updateEqualizer.previewLive(
                    config.withDraft(draft.value).settings.copy(outputGainEnabled = enabled),
                )
            }
            launchUpdate { updateEqualizer.setOutputGainEnabled(enabled) }
        }

        fun updateOutputGainDraft(valueMb: Int) {
            val clamped = valueMb.coerceIn(EqDspParams.MIN_BAND_LEVEL_MB, EqDspParams.MAX_BAND_LEVEL_MB)
            var nextDraftSnapshot = draft.value
            draft.update { current ->
                current.copy(outputGainMb = clamped).also { nextDraftSnapshot = it }
            }
            configuration?.let { config ->
                updateEqualizer.previewLive(config.withDraft(nextDraftSnapshot).settings)
            }
        }

        fun commitOutputGain() {
            val value = draft.value.outputGainMb ?: return
            outputGainCommitJob?.cancel()
            outputGainCommitJob =
                launchUpdate {
                    updateEqualizer.setOutputGainMb(value)
                    draft.update { current ->
                        if (current.outputGainMb == value) current.copy(outputGainMb = null) else current
                    }
                }
        }

        fun updateBassBoostDraft(value: Int) {
            val clamped = value.coerceIn(0, 1000)
            val enabled = clamped > 0
            var nextDraftSnapshot = draft.value
            draft.update { current ->
                current
                    .copy(
                        bassBoostStrength = clamped,
                        bassBoostEnabled = enabled,
                    ).also { nextDraftSnapshot = it }
            }
            configuration?.let { config ->
                updateEqualizer.previewLive(config.withDraft(nextDraftSnapshot).settings)
            }
        }

        fun commitBassBoost() {
            val value = draft.value.bassBoostStrength ?: return
            val enabled = draft.value.bassBoostEnabled ?: (value > 0)
            bassBoostCommitJob?.cancel()
            bassBoostCommitJob =
                launchUpdate {
                    updateEqualizer.setBassBoost(enabled, value)
                    draft.update { current ->
                        if (current.bassBoostStrength == value && current.bassBoostEnabled == enabled) {
                            current.copy(bassBoostStrength = null, bassBoostEnabled = null)
                        } else {
                            current
                        }
                    }
                }
        }

        fun updateVirtualizerDraft(value: Int) {
            val clamped = value.coerceIn(0, 1000)
            val enabled = clamped > 0
            var nextDraftSnapshot = draft.value
            draft.update { current ->
                current
                    .copy(
                        virtualizerStrength = clamped,
                        virtualizerEnabled = enabled,
                    ).also { nextDraftSnapshot = it }
            }
            configuration?.let { config ->
                updateEqualizer.previewLive(config.withDraft(nextDraftSnapshot).settings)
            }
        }

        fun commitVirtualizer() {
            val value = draft.value.virtualizerStrength ?: return
            val enabled = draft.value.virtualizerEnabled ?: (value > 0)
            virtualizerCommitJob?.cancel()
            virtualizerCommitJob =
                launchUpdate {
                    updateEqualizer.setVirtualizer(enabled, value)
                    draft.update { current ->
                        if (current.virtualizerStrength == value && current.virtualizerEnabled == enabled) {
                            current.copy(virtualizerStrength = null, virtualizerEnabled = null)
                        } else {
                            current
                        }
                    }
                }
        }

        fun setAutoHeadroomEnabled(enabled: Boolean) {
            configuration?.let { config ->
                updateEqualizer.previewLive(
                    config.withDraft(draft.value).settings.copy(autoHeadroomEnabled = enabled),
                )
            }
            launchUpdate { updateEqualizer.setAutoHeadroomEnabled(enabled) }
        }

        fun showSaveProfileDialog() {
            saveDialog.value = SaveEqualizerProfileUiModel(visible = true)
        }

        fun updateProfileName(name: String) {
            saveDialog.update { it.copy(name = name) }
        }

        fun dismissSaveProfileDialog() {
            saveDialog.value = SaveEqualizerProfileUiModel()
        }

        fun saveProfile() {
            val name = saveDialog.value.name.trim()
            val config = configuration ?: return
            if (name.isBlank()) return
            dismissSaveProfileDialog()
            launchUpdate {
                manageProfiles.save(name, config.withDraft(draft.value))
                effectsFlow.emit(EqualizerEffect.ShowMessage(R.string.eq_profile_saved))
            }
        }

        fun showManageProfiles() {
            manageProfilesVisible.value = true
        }

        fun dismissManageProfiles() {
            manageProfilesVisible.value = false
        }

        fun applyProfile(profileId: String) {
            val profile = findProfile(profileId) ?: return
            draft.value = EqualizerDraft()
            manageProfilesVisible.value = false
            configuration?.let { config ->
                val resampled =
                    VibraEqualizerPresets.resampleBandLevelsByFrequency(
                        sourceFreqsHz = profile.bandCenterFreqHz,
                        sourceLevelsMb = profile.bandLevelsMb,
                        targetFreqsHz = config.capabilities.centerFreqHz,
                    )
                updateEqualizer.previewLive(
                    config.settings.copy(
                        enabled = true,
                        bandLevelsMb = resampled,
                        outputGainMb = profile.outputGainMb.coerceIn(EqDspParams.MIN_BAND_LEVEL_MB, EqDspParams.MAX_BAND_LEVEL_MB),
                        outputGainEnabled = profile.outputGainEnabled ?: (profile.outputGainMb != 0),
                        bassBoostStrength = profile.bassBoostStrength.coerceIn(0, 1000),
                        bassBoostEnabled = profile.bassBoostEnabled ?: (profile.bassBoostStrength != 0),
                        virtualizerStrength = profile.virtualizerStrength.coerceIn(0, 1000),
                        virtualizerEnabled = profile.virtualizerEnabled ?: (profile.virtualizerStrength != 0),
                        autoHeadroomEnabled = profile.autoHeadroomEnabled,
                    ),
                )
            }
            launchUpdate { manageProfiles.apply(profile) }
        }

        fun deleteProfile(profileId: String) = launchUpdate { manageProfiles.delete(profileId) }

        fun requestImport() {
            effectsFlow.tryEmit(EqualizerEffect.OpenImportDocument)
        }

        fun importProfiles(uri: Uri) =
            launchUpdate(errorMessageResId = R.string.eq_import_failed) {
                val count = manageProfiles.import(uri)
                draft.value = EqualizerDraft()
                effectsFlow.emit(EqualizerEffect.ShowMessage(R.string.eq_import_success, count))
            }

        fun requestExport(profileId: String) {
            val profile = findProfile(profileId) ?: return
            pendingExportProfileId = profileId
            val safeName = profile.name.ifBlank { "equalizer" }.replace(UNSAFE_FILE_CHARACTERS, "_")
            effectsFlow.tryEmit(EqualizerEffect.CreateExportDocument("$safeName-eq.json"))
        }

        fun exportProfile(uri: Uri) {
            val profileId = pendingExportProfileId.also { pendingExportProfileId = null } ?: return
            val profile = findProfile(profileId) ?: return
            launchUpdate {
                manageProfiles.export(uri, profile)
                effectsFlow.emit(EqualizerEffect.ShowMessage(R.string.eq_export_success))
            }
        }

        private fun findProfile(profileId: String): EqProfile? = configuration?.profiles?.firstOrNull { it.id == profileId }

        private fun launchUpdate(
            errorMessageResId: Int = R.string.error_unknown,
            block: suspend () -> Unit,
        ): Job =
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    block()
                } catch (throwable: Throwable) {
                    if (throwable is CancellationException) throw throwable
                    effectsFlow.emit(EqualizerEffect.ShowMessage(errorMessageResId))
                }
            }

        private companion object {
            val UNSAFE_FILE_CHARACTERS = Regex("[^a-zA-Z0-9._-]")
        }
    }

private fun EqualizerConfiguration.withDraft(draft: EqualizerDraft): EqualizerConfiguration =
    copy(
        settings =
            settings.copy(
                bandLevelsMb = draft.bandLevelsMb ?: settings.bandLevelsMb,
                outputGainMb = draft.outputGainMb ?: settings.outputGainMb,
                bassBoostStrength = draft.bassBoostStrength ?: settings.bassBoostStrength,
                bassBoostEnabled = draft.bassBoostEnabled ?: settings.bassBoostEnabled,
                virtualizerStrength = draft.virtualizerStrength ?: settings.virtualizerStrength,
                virtualizerEnabled = draft.virtualizerEnabled ?: settings.virtualizerEnabled,
            ),
    )

private fun EqualizerConfiguration.toUiModel(
    draft: EqualizerDraft,
    saveDialog: SaveEqualizerProfileUiModel,
    manageProfilesVisible: Boolean,
): EqualizerUiModel {
    val settings = withDraft(draft).settings
    val bandLevels =
        VibraEqualizerPresets.resampleBandLevelsByFrequency(
            sourceFreqsHz = emptyList(),
            sourceLevelsMb = settings.bandLevelsMb,
            targetFreqsHz = capabilities.centerFreqHz,
        )
    val presets =
        VibraEqualizerPresets.presets.map { preset ->
            EqualizerPresetUiModel(
                id = preset.id,
                nameResId = preset.nameResId,
                isSelected = selectedProfileId == preset.id,
            )
        }
    return EqualizerUiModel(
        enabled = settings.enabled,
        selectedProfileId = selectedProfileId,
        presets = EqualizerPresetUiModels(presets),
        bands =
            EqualizerBandUiModels(
                List(capabilities.bandCount) { index ->
                    EqualizerBandUiModel(index, capabilities.centerFreqHz.getOrElse(index) { 0 }, bandLevels[index])
                },
            ),
        minimumBandLevelMb = capabilities.minBandLevelMb,
        maximumBandLevelMb = maxOf(capabilities.maxBandLevelMb, capabilities.minBandLevelMb + 1),
        outputGainEnabled = settings.outputGainEnabled,
        outputGainMb = settings.outputGainMb,
        bassBoostEnabled = settings.bassBoostEnabled,
        bassBoostStrength = settings.bassBoostStrength,
        virtualizerEnabled = settings.virtualizerEnabled,
        virtualizerStrength = settings.virtualizerStrength,
        autoHeadroomEnabled = settings.autoHeadroomEnabled,
        isCastActive = isCastActive,
        profiles =
            EqualizerProfileUiModels(
                profiles.map { profile ->
                    EqualizerProfileUiModel(profile.id, profile.name, selectedProfileId == "profile:${profile.id}")
                },
            ),
        saveProfileDialog = saveDialog,
        manageProfilesVisible = manageProfilesVisible,
    )
}
