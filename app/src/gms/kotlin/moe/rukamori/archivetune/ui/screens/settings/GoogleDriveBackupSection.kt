/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.ui.screens.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.vibra.ui.components.ConfirmSeverity
import app.vibra.ui.components.VibraConfirmDialog
import app.vibra.ui.settings.VibraSettingsActionButton
import app.vibra.ui.settings.VibraSettingsCard
import app.vibra.ui.settings.VibraSettingsFooterNote
import app.vibra.ui.settings.VibraSettingsOption
import app.vibra.ui.settings.VibraSettingsRow
import app.vibra.ui.settings.VibraSettingsSectionHeader
import app.vibra.ui.settings.VibraSettingsSingleChoiceDialog
import app.vibra.ui.settings.VibraSettingsSwitchRow
import app.vibra.ui.settings.VibraSettingsTokens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraTheme
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.backup.drive.DriveBackupEvent
import moe.rukamori.archivetune.backup.drive.DriveBackupFrequency
import moe.rukamori.archivetune.backup.drive.DriveBackupScreenState
import moe.rukamori.archivetune.backup.drive.DriveBackupUiData
import moe.rukamori.archivetune.backup.drive.DriveBackupViewModel

@Composable
fun GoogleDriveBackupSection(
    enabled: Boolean,
    onRestoreReady: (Uri) -> Unit,
) {
    val viewModel: DriveBackupViewModel = hiltViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val restoreReady by rememberUpdatedState(onRestoreReady)
    val accountLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            viewModel.onAccountResult(it.resultCode, it.data)
        }
    val authorizationLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
            viewModel.onAuthorizationResult(it.resultCode, it.data)
        }
    LaunchedEffect(viewModel, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.events.collect { event ->
                when (event) {
                    is DriveBackupEvent.ChooseAccount ->
                        try {
                            accountLauncher.launch(event.intent)
                        } catch (_: android.content.ActivityNotFoundException) {
                            viewModel.onLaunchFailed()
                        }
                    is DriveBackupEvent.Authorize ->
                        try {
                            authorizationLauncher.launch(IntentSenderRequest.Builder(event.intent).build())
                        } catch (_: android.content.IntentSender.SendIntentException) {
                            viewModel.onLaunchFailed()
                        }
                    is DriveBackupEvent.Restore -> restoreReady(event.uri)
                }
            }
        }
    }
    val actions =
        remember(viewModel) {
            DriveBackupActions(
                chooseAccount = viewModel::chooseAccount,
                disconnect = viewModel::disconnect,
                backup = viewModel::backup,
                restore = viewModel::restore,
                refresh = viewModel::refresh,
                cancel = viewModel::cancel,
                showFrequency = viewModel::showFrequencyPicker,
                dismissFrequency = viewModel::dismissFrequencyPicker,
                selectFrequency = viewModel::selectFrequency,
                setWifiOnly = viewModel::setWifiOnly,
            )
        }
    GoogleDriveBackupContent(state, enabled, actions)
}

@Immutable
private data class DriveBackupActions(
    val chooseAccount: () -> Unit,
    val disconnect: () -> Unit,
    val backup: () -> Unit,
    val restore: () -> Unit,
    val refresh: () -> Unit,
    val cancel: () -> Unit,
    val showFrequency: () -> Unit,
    val dismissFrequency: () -> Unit,
    val selectFrequency: (DriveBackupFrequency) -> Unit,
    val setWifiOnly: (Boolean) -> Unit,
)

@Composable
private fun GoogleDriveBackupContent(
    state: DriveBackupScreenState,
    enabled: Boolean,
    actions: DriveBackupActions,
) {
    val colors = VibraTheme.colors
    val defaults = remember { DriveBackupUiData() }
    val data =
        when (state) {
            is DriveBackupScreenState.Success -> state.data
            is DriveBackupScreenState.Error -> state.data
            DriveBackupScreenState.Empty, DriveBackupScreenState.Loading -> defaults
        }
    val canAct = enabled && !data.busy && state != DriveBackupScreenState.Loading
    val connected = data.account != null
    var showDisconnectConfirm by rememberSaveable { mutableStateOf(false) }

    if (showDisconnectConfirm) {
        VibraConfirmDialog(
            title = stringResource(R.string.drive_backup_disconnect),
            body = stringResource(R.string.drive_backup_disconnect_description),
            confirmLabel = stringResource(R.string.drive_backup_disconnect),
            severity = ConfirmSeverity.Reversible,
            onConfirm = {
                showDisconnectConfirm = false
                actions.disconnect()
            },
            onDismiss = { showDisconnectConfirm = false },
        )
    }

    VibraSettingsSectionHeader(title = stringResource(R.string.drive_backup_title))
    VibraSettingsCard(hasLeadingIcons = true) {
        row {
            VibraSettingsRow(
                title = stringResource(R.string.drive_backup_account),
                subtitle = data.account ?: stringResource(R.string.drive_backup_choose_account),
                iconRes = VibraIcons.UserPlus,
                enabled = canAct,
                onClick = actions.chooseAccount,
            )
        }
        row {
            val details =
                if (data.backupDate != null && data.backupSize != null) {
                    stringResource(R.string.drive_backup_details, data.backupDate, data.backupSize)
                } else {
                    stringResource(R.string.drive_backup_no_backup)
                }
            VibraSettingsRow(
                title = stringResource(R.string.drive_backup_last_backup),
                subtitle = details,
                iconRes = VibraIcons.Folder,
                showChevron = false,
            )
        }
        row(visible = state is DriveBackupScreenState.Error) {
            if (state is DriveBackupScreenState.Error) {
                VibraSettingsRow(
                    title = stringResource(state.failure.messageRes),
                    subtitle = stringResource(R.string.retry),
                    iconRes = VibraIcons.DangerTriangle,
                    titleColor = colors.danger,
                    enabled = canAct,
                    onClick = actions.refresh,
                )
            }
        }
        row(visible = data.busy || state == DriveBackupScreenState.Loading) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(data.statusRes ?: R.string.drive_backup_loading),
                    style = VibraSettingsTokens.RowTitleStyle,
                    color = colors.accent,
                )
                val progress = data.progress
                if (progress == null) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = colors.accent,
                        trackColor = colors.accent.copy(alpha = 0.14f),
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { progress / 100f },
                        modifier = Modifier.fillMaxWidth(),
                        color = colors.accent,
                        trackColor = colors.accent.copy(alpha = 0.14f),
                    )
                }
                if (data.busy) {
                    VibraSettingsActionButton(
                        text = stringResource(android.R.string.cancel),
                        onClick = actions.cancel,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        row {
            VibraSettingsRow(
                title = stringResource(R.string.drive_backup_now),
                iconRes = VibraIcons.Download,
                showChevron = false,
                enabled = canAct && connected,
                onClick = actions.backup,
            )
        }
        row {
            VibraSettingsRow(
                title = stringResource(R.string.drive_backup_restore),
                subtitle = stringResource(R.string.drive_backup_restore_description),
                iconRes = VibraIcons.Restart,
                showChevron = false,
                enabled = canAct && connected && data.hasBackup,
                onClick = actions.restore,
            )
        }
        row {
            VibraSettingsRow(
                title = stringResource(R.string.scheduled_backup_frequency),
                value = stringResource(data.frequency.labelRes),
                iconRes = VibraIcons.Stopwatch,
                enabled = canAct && connected,
                onClick = actions.showFrequency,
            )
        }
        row {
            VibraSettingsSwitchRow(
                title = stringResource(R.string.drive_backup_wifi_only),
                subtitle = stringResource(R.string.drive_backup_wifi_description),
                checked = data.wifiOnly,
                onCheckedChange = actions.setWifiOnly,
                enabled = canAct && connected,
            )
        }
        row(visible = connected) {
            VibraSettingsRow(
                title = stringResource(R.string.drive_backup_disconnect),
                subtitle = stringResource(R.string.drive_backup_disconnect_description),
                showChevron = false,
                enabled = canAct,
                onClick = { showDisconnectConfirm = true },
            )
        }
    }
    VibraSettingsFooterNote(text = stringResource(R.string.drive_backup_contents))

    if (data.showFrequencyPicker) {
        VibraSettingsSingleChoiceDialog(
            title = stringResource(R.string.scheduled_backup_frequency),
            options =
                DriveBackupFrequency.entries.map { frequency ->
                    VibraSettingsOption(
                        value = frequency,
                        title = stringResource(frequency.labelRes),
                    )
                },
            selected = data.frequency,
            onSelect = actions.selectFrequency,
            onDismiss = actions.dismissFrequency,
        )
    }
}
