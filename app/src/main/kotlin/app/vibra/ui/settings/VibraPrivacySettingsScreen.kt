/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.settings

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.algo.AlgoEnabledKey
import app.vibra.algo.AlgoExternalKey
import app.vibra.algo.work.AlgoEntryPoint
import app.vibra.ui.components.ConfirmSeverity
import app.vibra.ui.components.VibraConfirmDialog
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.LocalDatabase
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.DisableScreenshotKey
import moe.rukamori.archivetune.constants.PauseListenHistoryKey
import moe.rukamori.archivetune.constants.PauseSearchHistoryKey
import moe.rukamori.archivetune.utils.rememberPreference
import moe.rukamori.archivetune.viewmodels.ResetListeningStatsState
import moe.rukamori.archivetune.viewmodels.ResetListeningStatsViewModel

/**
 * Privacy settings screen (Figma `09 · Settings / Privacy`, Node 59223:5470
 * + Confirm dialogs `59488:6842` & `59488:6882`).
 */
@Composable
fun VibraPrivacySettingsScreen(
    navController: NavController,
    resetStatsViewModel: ResetListeningStatsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val database = LocalDatabase.current
    val scope = rememberCoroutineScope()
    val algoEngine =
        remember(context) {
            EntryPointAccessors.fromApplication(context.applicationContext, AlgoEntryPoint::class.java).algoEngine()
        }

    val resetStatsState by resetStatsViewModel.state.collectAsStateWithLifecycle()

    val (pauseListenHistory, setPauseListenHistory) = rememberPreference(PauseListenHistoryKey, false)
    val (pauseSearchHistory, setPauseSearchHistory) = rememberPreference(PauseSearchHistoryKey, false)
    val (algoEnabled, setAlgoEnabled) = rememberPreference(AlgoEnabledKey, true)
    val (algoExternal, setAlgoExternal) = rememberPreference(AlgoExternalKey, true)
    val (disableScreenshot, setDisableScreenshot) = rememberPreference(DisableScreenshotKey, false)

    LaunchedEffect(algoEnabled) { if (algoEnabled) algoEngine.warm() }

    var showClearListenDialog by rememberSaveable { mutableStateOf(false) }
    var showClearSearchDialog by rememberSaveable { mutableStateOf(false) }
    var showResetAlgoDialog by rememberSaveable { mutableStateOf(false) }

    val resetAlgoDoneMsg = stringResource(R.string.vibra_algo_reset_done)
    val resetStatsSuccessMsg = stringResource(R.string.reset_listening_stats_success)

    LaunchedEffect(resetStatsState) {
        val success = resetStatsState as? ResetListeningStatsState.Success
        if (success != null && !success.showConfirmation) {
            Toast.makeText(context, resetStatsSuccessMsg, Toast.LENGTH_SHORT).show()
            resetStatsViewModel.dismissDialog()
        }
    }

    if (showClearListenDialog) {
        VibraConfirmDialog(
            title = stringResource(R.string.vibra_confirm_clear_listen_title),
            body = stringResource(R.string.vibra_confirm_clear_listen_body),
            confirmLabel = stringResource(R.string.vibra_confirm_clear_action),
            severity = ConfirmSeverity.Moderate,
            onConfirm = {
                showClearListenDialog = false
                database.query { clearListenHistory() }
            },
            onDismiss = { showClearListenDialog = false },
        )
    }

    if (showClearSearchDialog) {
        VibraConfirmDialog(
            title = stringResource(R.string.vibra_confirm_clear_search_title),
            body = stringResource(R.string.vibra_confirm_clear_search_body),
            confirmLabel = stringResource(R.string.vibra_confirm_clear_action),
            severity = ConfirmSeverity.Moderate,
            onConfirm = {
                showClearSearchDialog = false
                database.query { clearSearchHistory() }
            },
            onDismiss = { showClearSearchDialog = false },
        )
    }

    val confirmingStatsReset = (resetStatsState as? ResetListeningStatsState.Success)?.showConfirmation == true
    if (confirmingStatsReset) {
        VibraConfirmDialog(
            title = stringResource(R.string.reset_listening_stats),
            body = stringResource(R.string.reset_listening_stats_confirm),
            confirmLabel = stringResource(R.string.reset),
            severity = ConfirmSeverity.Destructive,
            onConfirm = resetStatsViewModel::confirmReset,
            onDismiss = resetStatsViewModel::dismissDialog,
        )
    }

    if (showResetAlgoDialog) {
        VibraConfirmDialog(
            title = stringResource(R.string.vibra_algo_reset),
            body = stringResource(R.string.vibra_algo_reset_confirm),
            confirmLabel = stringResource(R.string.reset),
            severity = ConfirmSeverity.Moderate,
            onConfirm = {
                showResetAlgoDialog = false
                scope.launch {
                    algoEngine.reset()
                    Toast.makeText(context, resetAlgoDoneMsg, Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { showResetAlgoDialog = false },
        )
    }

    VibraSettingsScaffold(
        title = stringResource(R.string.vibra_settings_privacy),
        onBack = { navController.navigateUp() },
    ) {
        item(key = "history_section", contentType = "section") {
            VibraSettingsSectionHeader(
                title = stringResource(R.string.vibra_settings_section_history),
                topPadding = 2.dp,
            )
            VibraSettingsCard {
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.pause_listen_history),
                        subtitle = stringResource(R.string.vibra_settings_pause_listen_desc),
                        checked = pauseListenHistory,
                        onCheckedChange = setPauseListenHistory,
                    )
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.pause_search_history),
                        checked = pauseSearchHistory,
                        onCheckedChange = setPauseSearchHistory,
                    )
                }
                row {
                    VibraSettingsDestructiveRow(
                        title = stringResource(R.string.clear_listen_history),
                        onClick = { showClearListenDialog = true },
                    )
                }
                row {
                    VibraSettingsDestructiveRow(
                        title = stringResource(R.string.clear_search_history),
                        onClick = { showClearSearchDialog = true },
                    )
                }
                row {
                    VibraSettingsDestructiveRow(
                        title = stringResource(R.string.reset_listening_stats),
                        enabled = resetStatsState !is ResetListeningStatsState.Loading,
                        onClick = resetStatsViewModel::requestReset,
                    )
                }
            }
        }

        item(key = "data_section", contentType = "section") {
            VibraSettingsSectionHeader(title = stringResource(R.string.vibra_settings_section_data))
            VibraSettingsCard {
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.vibra_settings_personalized_recs),
                        subtitle = stringResource(R.string.vibra_algo_enabled_summary),
                        checked = algoEnabled,
                        onCheckedChange = setAlgoEnabled,
                    )
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.vibra_algo_external),
                        subtitle = stringResource(R.string.vibra_algo_external_summary),
                        checked = algoExternal,
                        enabled = algoEnabled,
                        onCheckedChange = setAlgoExternal,
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.vibra_algo_reset),
                        subtitle = stringResource(R.string.vibra_algo_reset_summary),
                        showChevron = false,
                        onClick = { showResetAlgoDialog = true },
                    )
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.disable_screenshot),
                        subtitle = stringResource(R.string.disable_screenshot_desc),
                        checked = disableScreenshot,
                        onCheckedChange = setDisableScreenshot,
                    )
                }
            }
        }
    }
}
