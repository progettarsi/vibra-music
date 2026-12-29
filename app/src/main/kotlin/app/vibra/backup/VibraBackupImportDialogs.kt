/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.backup

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vibra.ui.components.VibraDialogButton
import app.vibra.ui.settings.VibraSettingsCard
import app.vibra.ui.settings.VibraSettingsModalSheet
import app.vibra.ui.settings.VibraSettingsSwitchRow
import app.vibra.ui.settings.VibraSettingsTokens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraTheme
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.ui.menu.LoadingScreen
import moe.rukamori.archivetune.viewmodels.BackupCategory
import moe.rukamori.archivetune.viewmodels.BackupRestoreViewModel

sealed interface PendingBackupImportUi {
    data class Validating(
        val uri: Uri,
    ) : PendingBackupImportUi

    data class ExternalReady(
        val uri: Uri,
        val source: ExternalBackupSource,
        val preview: ExternalBackupPreview,
    ) : PendingBackupImportUi

    data class NativeReady(
        val uri: Uri,
        val availableCategories: Set<BackupCategory>,
        val manifest: VibraBackupManifest? = null,
    ) : PendingBackupImportUi

    data class ValidationError(
        val message: String,
    ) : PendingBackupImportUi
}

/**
 * Unified auto-routing backup inspection & confirmation host.
 *
 * Given any user-selected [pendingUri] (from Onboarding, Settings, or an external VIEW intent),
 * automatically inspects the file via [BackupRestoreViewModel.validateBackup] and routes it to:
 * - Non-destructive external library merge (BitChord, Mochy, Metrolist, ArchiveTune, OpenTune,
 *   OuterTune, InnerTune, SimpMusic, Kreate, ViMusic/RiMusic, Prism, etc.), or
 * - Native Vibra restore with only the archive's available categories enabled, or
 * - A clean Noir error sheet if the file is unsupported, empty, or corrupted.
 */
@Composable
fun VibraAutoBackupImportHost(
    pendingUri: Uri?,
    viewModel: BackupRestoreViewModel,
    modalIdPrefix: String,
    onClearPendingUri: () -> Unit,
    onDismissed: () -> Unit = {},
    onNativeRestoreStarted: () -> Unit = {},
    onNativeRestoreFailed: () -> Unit = {},
    onExternalImportFinished: (Boolean) -> Unit = {},
    onValidatingChanged: (Boolean) -> Unit = {},
    onActiveFlowChanged: (Boolean) -> Unit = {},
    showProgressOverlay: Boolean = true,
) {
    val context = LocalContext.current
    val restoreCorruptedMessage = stringResource(R.string.restore_corrupted)
    val androidLabel = stringResource(R.string.vibra_backup_platform_android)
    val desktopLabel = stringResource(R.string.vibra_backup_platform_desktop)
    val backupRestoreProgress by viewModel.backupRestoreProgress.collectAsStateWithLifecycle()
    var uiState by remember { mutableStateOf<PendingBackupImportUi?>(null) }
    val currentOnValidatingChanged by rememberUpdatedState(onValidatingChanged)
    val currentOnActiveFlowChanged by rememberUpdatedState(onActiveFlowChanged)

    LaunchedEffect(uiState) {
        currentOnValidatingChanged(uiState is PendingBackupImportUi.Validating)
        currentOnActiveFlowChanged(uiState != null)
    }

    DisposableEffect(Unit) {
        onDispose {
            currentOnValidatingChanged(false)
            currentOnActiveFlowChanged(false)
        }
    }

    LaunchedEffect(pendingUri) {
        if (pendingUri == null) {
            uiState = null
            return@LaunchedEffect
        }
        uiState = PendingBackupImportUi.Validating(pendingUri)
        val result = viewModel.validateBackup(context, pendingUri)
        uiState =
            if (result.isValid) {
                val externalSource = result.externalSource
                val externalPreview = result.externalPreview
                if (externalSource != null && externalPreview != null) {
                    PendingBackupImportUi.ExternalReady(
                        uri = pendingUri,
                        source = externalSource,
                        preview = externalPreview,
                    )
                } else {
                    PendingBackupImportUi.NativeReady(
                        uri = pendingUri,
                        availableCategories = result.availableCategories,
                        manifest = result.nativeManifest,
                    )
                }
            } else {
                PendingBackupImportUi.ValidationError(
                    message = result.errorMessage ?: restoreCorruptedMessage,
                )
            }
    }

    when (val state = uiState) {
        is PendingBackupImportUi.ExternalReady -> {
            VibraExternalImportPreviewSheet(
                id = "${modalIdPrefix}_external_import_preview",
                source = state.source,
                preview = state.preview,
                onConfirm = {
                    uiState = null
                    onClearPendingUri()
                    viewModel.importExternalBackup(
                        context = context,
                        uri = state.uri,
                        source = state.source,
                        onFinished = onExternalImportFinished,
                    )
                },
                onDismiss = {
                    uiState = null
                    viewModel.clearStagedBackup()
                    onClearPendingUri()
                    onDismissed()
                },
            )
        }

        is PendingBackupImportUi.NativeReady -> {
            val previewSubtitle =
                remember(state.manifest, androidLabel, desktopLabel) {
                    state.manifest?.formatPreviewSubtitle(
                        androidLabel = androidLabel,
                        desktopLabel = desktopLabel,
                    )
                }
            VibraBackupCategoryOptionsSheet(
                id = "${modalIdPrefix}_restore_options",
                title = stringResource(R.string.restore_options_title),
                subtitle = previewSubtitle,
                confirmLabel = stringResource(R.string.action_restore),
                availableCategories = state.availableCategories,
                onConfirm = { categories ->
                    uiState = null
                    onClearPendingUri()
                    onNativeRestoreStarted()
                    viewModel.restore(
                        context = context,
                        uri = state.uri,
                        categories = categories,
                        onFailed = onNativeRestoreFailed,
                    )
                },
                onDismiss = {
                    uiState = null
                    viewModel.clearStagedBackup()
                    onClearPendingUri()
                    onDismissed()
                },
            )
        }

        is PendingBackupImportUi.ValidationError -> {
            VibraBackupValidationErrorSheet(
                id = "${modalIdPrefix}_validation_error",
                message = state.message,
                onDismiss = {
                    uiState = null
                    viewModel.clearStagedBackup()
                    onClearPendingUri()
                    onDismissed()
                },
            )
        }

        is PendingBackupImportUi.Validating,
        null,
        -> Unit
    }

    if (showProgressOverlay) {
        val isValidating = uiState is PendingBackupImportUi.Validating
        LoadingScreen(
            isVisible = isValidating || backupRestoreProgress != null,
            value = backupRestoreProgress?.percent ?: 0,
            title =
                backupRestoreProgress?.title
                    ?: if (isValidating) stringResource(R.string.restore_in_progress) else null,
            stepText =
                backupRestoreProgress?.step
                    ?: if (isValidating) stringResource(R.string.restore_step_verifying) else "",
            indeterminate = backupRestoreProgress?.indeterminate ?: isValidating,
        )
    }
}

@Composable
fun VibraExternalImportPreviewSheet(
    id: String,
    source: ExternalBackupSource,
    preview: ExternalBackupPreview,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val summaryLine =
        if (preview.playlistCount > 0 || preview.historyCount == 0) {
            stringResource(
                R.string.vibra_external_import_preview_songs_playlists,
                preview.songCount,
                preview.playlistCount,
            )
        } else {
            stringResource(
                R.string.vibra_external_import_preview_songs_history,
                preview.songCount,
                preview.historyCount,
            )
        }
    VibraSettingsModalSheet(
        id = id,
        title = stringResource(R.string.vibra_external_import_title, source.displayName),
        onDismiss = onDismiss,
        scrollable = false,
        footer = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                VibraDialogButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
                VibraDialogButton(
                    primary = true,
                    onClick = onConfirm,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.vibra_external_import_confirm))
                }
            }
        },
    ) {
        Text(
            text = summaryLine,
            style = VibraSettingsTokens.RowTitleStyle,
            color = VibraTheme.colors.accent,
        )
        Text(
            text = stringResource(R.string.vibra_external_import_desc),
            style = VibraSettingsTokens.RowSubtitleStyle,
            color = VibraTheme.colors.muted,
        )
    }
}

@Composable
fun VibraBackupValidationErrorSheet(
    id: String,
    message: String,
    onDismiss: () -> Unit,
) {
    VibraSettingsModalSheet(
        id = id,
        title = stringResource(R.string.restore_failed),
        onDismiss = onDismiss,
        scrollable = false,
        footer = {
            VibraDialogButton(
                primary = true,
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(android.R.string.ok))
            }
        },
    ) {
        Text(
            text = message,
            style = VibraSettingsTokens.RowSubtitleStyle,
            color = VibraTheme.colors.muted,
        )
    }
}

@Composable
fun VibraBackupCategoryOptionsSheet(
    id: String,
    title: String,
    confirmLabel: String,
    subtitle: String? = null,
    displayedCategories: List<BackupCategory> = BackupCategory.entries,
    availableCategories: Set<BackupCategory> = displayedCategories.toSet(),
    onConfirm: (Set<BackupCategory>) -> Unit,
    onDismiss: () -> Unit,
) {
    val initialSelected: Set<BackupCategory> =
        remember(displayedCategories, availableCategories) {
            availableCategories.filterTo(linkedSetOf()) { it in displayedCategories }
        }
    var selected by remember(initialSelected) { mutableStateOf(initialSelected) }

    VibraSettingsModalSheet(
        id = id,
        title = title,
        subtitle = subtitle,
        onDismiss = onDismiss,
        scrollable = true,
        footer = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                VibraDialogButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
                VibraDialogButton(
                    primary = true,
                    onClick = { onConfirm(selected) },
                    enabled = selected.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(confirmLabel)
                }
            }
        },
    ) {
        VibraSettingsCard(hasLeadingIcons = true) {
            displayedCategories.forEach { category ->
                val isAvailable = category in availableCategories
                val isChecked = isAvailable && category in selected
                val labelRes =
                    when (category) {
                        BackupCategory.LIBRARY -> R.string.backup_category_library
                        BackupCategory.ACCOUNT -> R.string.backup_category_account
                        BackupCategory.SETTINGS -> R.string.backup_category_settings
                        BackupCategory.DOWNLOADS -> R.string.backup_category_downloads
                    }
                val descRes =
                    when (category) {
                        BackupCategory.LIBRARY -> R.string.backup_category_library_desc
                        BackupCategory.ACCOUNT -> R.string.backup_category_account_desc
                        BackupCategory.SETTINGS -> R.string.backup_category_settings_desc
                        BackupCategory.DOWNLOADS -> R.string.backup_category_downloads_desc
                    }
                val iconRes =
                    when (category) {
                        BackupCategory.LIBRARY -> VibraIcons.MusicNote
                        BackupCategory.ACCOUNT -> VibraIcons.UserPlus
                        BackupCategory.SETTINGS -> VibraIcons.Settings
                        BackupCategory.DOWNLOADS -> VibraIcons.Download
                    }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(labelRes),
                        subtitle = stringResource(descRes),
                        iconRes = iconRes,
                        checked = isChecked,
                        enabled = isAvailable,
                        onCheckedChange = { checked ->
                            if (!isAvailable) return@VibraSettingsSwitchRow
                            selected = if (checked) selected + category else selected - category
                        },
                    )
                }
            }
        }
    }
}
