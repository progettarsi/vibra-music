/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.ui

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vibra.modules.core.DiagnosticsCapability
import app.vibra.modules.core.ExternalSourceRouter
import app.vibra.modules.core.ExternalTrackQuery
import app.vibra.modules.core.FormatDetector
import app.vibra.modules.core.InstalledModuleEntry
import app.vibra.modules.core.ItemListCapability
import app.vibra.modules.core.ModuleDiagnosticStep
import app.vibra.modules.core.ServerListCapability
import app.vibra.modules.core.SignInCapability
import app.vibra.modules.core.VibraModuleRegistry
import app.vibra.modules.core.VibraPlayerSkinRegistry
import app.vibra.ui.player.PlayerStyleSpec
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.R
import javax.inject.Inject

@Immutable
sealed interface AddModuleState {
    data object Idle : AddModuleState
    data object Checking : AddModuleState
    data class Preview(val detection: FormatDetector.DetectionResult) : AddModuleState
    data class Error(val message: String) : AddModuleState
    data class Installed(val moduleId: String) : AddModuleState
    data class InstalledDisabledBeta(val moduleId: String, val moduleName: String) : AddModuleState
}

@HiltViewModel
class ModulesViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val registry: VibraModuleRegistry,
    private val playerSkinRegistry: VibraPlayerSkinRegistry,
    router: ExternalSourceRouter,
) : ViewModel() {

    val entries: StateFlow<List<InstalledModuleEntry>> = registry.entries
    val playbackOrder: StateFlow<List<String>> = registry.playbackOrder
    val downloadOrder: StateFlow<List<String>> = registry.downloadOrder
    val youtubeEnabled: StateFlow<Boolean> = registry.youtubeEnabled
    val separateDownloadOrder: StateFlow<Boolean> = registry.separateDownloadOrder
    val lastRouteNotes: StateFlow<Map<String, String>> = router.lastRouteNotes
    val skinSettings: StateFlow<Map<String, Map<String, String>>> = playerSkinRegistry.settingsStore.allSettings
    val mochyPlayerModsEnabled: StateFlow<Boolean> = registry.mochyPlayerModsEnabled

    private val _addState = MutableStateFlow<AddModuleState>(AddModuleState.Idle)
    val addState: StateFlow<AddModuleState> = _addState.asStateFlow()

    private val _diagnosticSteps = MutableStateFlow<List<ModuleDiagnosticStep>>(emptyList())
    val diagnosticSteps: StateFlow<List<ModuleDiagnosticStep>> = _diagnosticSteps.asStateFlow()

    private val _isDiagnosing = MutableStateFlow(false)
    val isDiagnosing: StateFlow<Boolean> = _isDiagnosing.asStateFlow()

    fun resetAddState() {
        _addState.value = AddModuleState.Idle
    }

    fun inspectUrl(url: String) {
        viewModelScope.launch {
            _addState.value = AddModuleState.Checking
            val res = registry.inspectUrl(url)
            _addState.value = mapDetectionState(res)
        }
    }

    fun inspectZip(uri: Uri) {
        viewModelScope.launch {
            _addState.value = AddModuleState.Checking
            val res = registry.inspectZip(uri)
            _addState.value = mapDetectionState(res)
        }
    }

    private fun mapDetectionState(res: FormatDetector.DetectionResult): AddModuleState =
        when (res) {
            is FormatDetector.DetectionResult.BlockedUiOnly ->
                AddModuleState.Error(context.getString(R.string.vibra_modules_error_ui_blocked, res.name))
            is FormatDetector.DetectionResult.BlockedAudioFxOnly ->
                AddModuleState.Error(context.getString(R.string.vibra_modules_error_audio_fx_blocked, res.name))
            is FormatDetector.DetectionResult.Unsupported ->
                AddModuleState.Error(res.reason)
            else -> AddModuleState.Preview(res)
        }

    fun confirmInstall(detection: FormatDetector.DetectionResult) {
        viewModelScope.launch {
            _addState.value = AddModuleState.Checking
            registry.install(detection).fold(
                onSuccess = { id ->
                    _addState.value =
                        if (detection is FormatDetector.DetectionResult.ReadyPlayerSkin && !registry.mochyPlayerModsEnabled.value) {
                            AddModuleState.InstalledDisabledBeta(moduleId = id, moduleName = detection.name)
                        } else {
                            AddModuleState.Installed(id)
                        }
                },
                onFailure = { err -> _addState.value = AddModuleState.Error(err.message ?: "Install failed") },
            )
        }
    }

    fun setEnabled(id: String, enabled: Boolean) = registry.setEnabled(id, enabled)
    fun setYouTubeEnabled(enabled: Boolean) = registry.setYouTubeEnabled(enabled)
    fun setSeparateDownloadOrder(enabled: Boolean) = registry.setSeparateDownloadOrder(enabled)
    fun setPlaybackOrder(ids: List<String>) = registry.setPlaybackOrder(ids)
    fun setDownloadOrder(ids: List<String>) = registry.setDownloadOrder(ids)
    fun setPick(id: String, choiceId: String, optionId: String) = registry.setPick(id, choiceId, optionId)
    fun setField(id: String, fieldId: String, value: String) = registry.setField(id, fieldId, value)
    fun remove(id: String) = registry.remove(id)
    fun refresh() = registry.refreshAll()
    fun skinsForModule(id: String): List<PlayerStyleSpec> = playerSkinRegistry.skinsForModule(id)

    fun verifyHealth(id: String) {
        viewModelScope.launch { registry.verifyHealth(id) }
    }

    fun signOut(id: String) {
        (registry.entry(id)?.module as? SignInCapability)?.signOut()
        registry.refreshAll()
    }

    fun addServer(id: String, link: String, onDone: (String?) -> Unit) {
        viewModelScope.launch {
            val cap = registry.entry(id)?.module as? ServerListCapability ?: return@launch
            val problem = cap.addServer(link)
            registry.refreshAll()
            onDone(problem?.name)
        }
    }

    fun removeServer(id: String, url: String) {
        (registry.entry(id)?.module as? ServerListCapability)?.removeServer(url)
        registry.refreshAll()
    }

    fun addItemLink(id: String, link: String) {
        viewModelScope.launch {
            (registry.entry(id)?.module as? ItemListCapability)?.addLink(link)
            registry.refreshAll()
        }
    }

    fun removeItem(id: String, itemId: String) {
        (registry.entry(id)?.module as? ItemListCapability)?.removeItem(itemId)
        registry.refreshAll()
    }

    fun runDiagnostics(id: String, sampleQuery: ExternalTrackQuery) {
        val entry = registry.entry(id) ?: return
        val diag = entry.module as? DiagnosticsCapability ?: return
        viewModelScope.launch {
            _isDiagnosing.value = true
            _diagnosticSteps.value = emptyList()
            val steps = mutableListOf<ModuleDiagnosticStep>()
            runCatching {
                diag.diagnose(sampleQuery, entry.picks) { step ->
                    val idx = steps.indexOfFirst { it.name == step.name }
                    if (idx >= 0) steps[idx] = step else steps.add(step)
                    _diagnosticSteps.value = steps.toList()
                }
            }
            _isDiagnosing.value = false
            registry.refreshAll()
        }
    }
}
