/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

@file:OptIn(ExperimentalMaterial3Api::class)

package moe.rukamori.archivetune.ui.screens.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.backup.ExternalBackupPreview
import app.vibra.backup.ExternalBackupSource
import app.vibra.ui.components.VibraDialogButton
import app.vibra.ui.settings.VibraSettingsCard
import app.vibra.ui.settings.VibraSettingsModalSheet
import app.vibra.ui.settings.VibraSettingsOption
import app.vibra.ui.settings.VibraSettingsRow
import app.vibra.ui.settings.VibraSettingsScaffold
import app.vibra.ui.settings.VibraSettingsSectionHeader
import app.vibra.ui.settings.VibraSettingsSingleChoiceDialog
import app.vibra.ui.settings.VibraSettingsSwitchRow
import app.vibra.ui.settings.VibraSettingsTokens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraTheme
import com.google.common.collect.ImmutableList
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.backup.ScheduledBackupFrequency
import moe.rukamori.archivetune.constants.ImportSourcePriorityKey
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.ui.menu.AddToPlaylistDialogOnline
import moe.rukamori.archivetune.ui.menu.LoadingScreen
import moe.rukamori.archivetune.utils.rememberPreference
import moe.rukamori.archivetune.viewmodels.BackupCategory
import moe.rukamori.archivetune.viewmodels.BackupRestoreViewModel
import moe.rukamori.archivetune.viewmodels.ExportPlaylistEvent
import moe.rukamori.archivetune.viewmodels.ExportPlaylistScreenState
import moe.rukamori.archivetune.viewmodels.ExportPlaylistUiModel
import moe.rukamori.archivetune.viewmodels.ScheduledBackupScreenState
import moe.rukamori.archivetune.viewmodels.ScheduledBackupUiData

private val CSV_MIME_TYPES =
    arrayOf(
        "text/csv",
        "text/x-csv",
        "text/comma-separated-values",
        "text/x-comma-separated-values",
        "application/csv",
        "application/x-csv",
        "application/vnd.ms-excel",
        "text/plain",
        "text/*",
        "application/octet-stream",
    )

@Composable
fun BackupAndRestore(
    navController: NavController,
    viewModel: BackupRestoreViewModel = hiltViewModel(),
) {
    val importedSongs = remember { mutableStateListOf<Song>() }
    var showChoosePlaylistDialogOnline by rememberSaveable { mutableStateOf(false) }
    var isProgressStarted by rememberSaveable { mutableStateOf(false) }
    var progressStatus by remember { mutableStateOf("") }
    var progressPercentage by rememberSaveable { mutableIntStateOf(0) }
    var showBackupOptionsDialog by rememberSaveable { mutableStateOf(false) }
    var showRestoreOptionsDialog by rememberSaveable { mutableStateOf(false) }
    var showRestoreValidationError by rememberSaveable { mutableStateOf(false) }
    var showFrequencyDialog by rememberSaveable { mutableStateOf(false) }
    var showImportPriorityDialog by rememberSaveable { mutableStateOf(false) }
    var restoreValidationErrorMessage by remember { mutableStateOf("") }
    var pendingBackupCategories by remember { mutableStateOf(BackupCategory.entries.toSet()) }
    var pendingRestoreCategories by remember { mutableStateOf(BackupCategory.entries.toSet()) }
    var pendingRestoreUri by remember { mutableStateOf<Uri?>(null) }
    var pendingExternalSource by remember { mutableStateOf<ExternalBackupSource?>(null) }
    var pendingExternalPreview by remember { mutableStateOf<ExternalBackupPreview?>(null) }

    val backupRestoreProgress by viewModel.backupRestoreProgress.collectAsStateWithLifecycle()
    val scheduledBackupState by viewModel.scheduledBackupState.collectAsStateWithLifecycle()
    val exportPlaylistState by viewModel.exportPlaylistState.collectAsStateWithLifecycle()
    val (importLocalFirst, onImportLocalFirstChange) = rememberPreference(ImportSourcePriorityKey, false)
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        viewModel.backupEvent.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.scheduledBackupEvent.collect { messageRes ->
            snackbarHostState.showSnackbar(context.getString(messageRes))
        }
    }

    val backupLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
            if (uri != null) {
                viewModel.backup(context, uri, pendingBackupCategories)
            }
        }
    val backupDirectoryLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            uri?.let(viewModel::onScheduledBackupDirectorySelected)
        }
    val restoreLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                coroutineScope.launch {
                    val result = viewModel.validateBackup(context, uri)
                    if (result.isValid) {
                        pendingRestoreUri = uri
                        if (result.isExternalImport) {
                            pendingExternalSource = result.externalSource
                            pendingExternalPreview = result.externalPreview
                        } else {
                            pendingExternalSource = null
                            pendingExternalPreview = null
                            pendingRestoreCategories = result.availableCategories
                            showRestoreOptionsDialog = true
                        }
                    } else {
                        restoreValidationErrorMessage = result.errorMessage ?: context.getString(R.string.restore_corrupted)
                        showRestoreValidationError = true
                    }
                }
            }
        }
    val importPlaylistFromCsv =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            coroutineScope.launch {
                val result = viewModel.importPlaylistFromCsv(context, uri)
                importedSongs.clear()
                importedSongs.addAll(result)
                if (importedSongs.isNotEmpty()) {
                    showChoosePlaylistDialogOnline = true
                }
            }
        }
    val importM3uLauncherOnline =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            coroutineScope.launch {
                val result = viewModel.loadM3UOnline(context, uri)
                importedSongs.clear()
                importedSongs.addAll(result)
                if (importedSongs.isNotEmpty()) {
                    showChoosePlaylistDialogOnline = true
                }
            }
        }
    val exportPlaylistLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
            viewModel.onExportPlaylistDestinationSelected(uri)
        }

    LaunchedEffect(viewModel, context, exportPlaylistLauncher) {
        viewModel.exportPlaylistEvent.collect { event ->
            when (event) {
                is ExportPlaylistEvent.CreateDocument -> {
                    exportPlaylistLauncher.launch(event.suggestedFileName)
                }

                is ExportPlaylistEvent.ShowMessage -> {
                    snackbarHostState.showSnackbar(context.getString(event.messageRes))
                }
            }
        }
    }

    val scheduledBackupData =
        when (val state = scheduledBackupState) {
            is ScheduledBackupScreenState.Success -> state.data
            ScheduledBackupScreenState.Loading,
            ScheduledBackupScreenState.Empty,
            is ScheduledBackupScreenState.Error,
            ->
                ScheduledBackupUiData(
                    enabled = false,
                    frequency = ScheduledBackupFrequency.WEEKLY,
                    customDateEpochDay = null,
                    customDateLabel = null,
                    directoryName = null,
                    overwriteExisting = false,
                    showCustomDatePicker = false,
                )
        }

    if (showFrequencyDialog) {
        VibraSettingsSingleChoiceDialog(
            title = stringResource(R.string.scheduled_backup_frequency),
            options =
                ScheduledBackupFrequency.entries.map { freq ->
                    VibraSettingsOption(freq, stringResource(freq.labelRes))
                },
            selected = scheduledBackupData.frequency,
            onSelect = viewModel::onScheduledBackupFrequencySelected,
            onDismiss = { showFrequencyDialog = false },
        )
    }

    if (showImportPriorityDialog) {
        VibraSettingsSingleChoiceDialog(
            title = stringResource(R.string.import_priority_setting_title),
            options =
                listOf(
                    VibraSettingsOption(
                        value = true,
                        title = stringResource(R.string.import_priority_local_first),
                        subtitle = stringResource(R.string.import_priority_local_first_desc),
                    ),
                    VibraSettingsOption(
                        value = false,
                        title = stringResource(R.string.import_priority_youtube_only),
                        subtitle = stringResource(R.string.import_priority_youtube_only_desc),
                    ),
                ),
            selected = importLocalFirst,
            onSelect = onImportLocalFirstChange,
            onDismiss = { showImportPriorityDialog = false },
        )
    }

    VibraSettingsScaffold(
        title = stringResource(R.string.backup_restore),
        onBack = navController::navigateUp,
        bottomOverlay = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(LocalPlayerAwareWindowInsets.current.only(WindowInsetsSides.Bottom))
                        .padding(16.dp),
            )
        },
    ) {
        item(key = "scheduled_backup_section", contentType = "section") {
            val enabled = scheduledBackupState !is ScheduledBackupScreenState.Loading
            VibraSettingsSectionHeader(
                title = stringResource(R.string.scheduled_backup),
                topPadding = 2.dp,
            )
            VibraSettingsCard(hasLeadingIcons = true) {
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.scheduled_backup_enabled),
                        subtitle =
                            stringResource(
                                if (scheduledBackupData.enabled) {
                                    R.string.scheduled_backup_enabled_description
                                } else {
                                    R.string.scheduled_backup_disabled_description
                                },
                            ),
                        iconRes = VibraIcons.Repeat,
                        checked = scheduledBackupData.enabled,
                        onCheckedChange = viewModel::onScheduledBackupEnabledChanged,
                        enabled = enabled,
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.scheduled_backup_frequency),
                        subtitle =
                            if (scheduledBackupData.frequency == ScheduledBackupFrequency.CUSTOM &&
                                scheduledBackupData.customDateLabel != null
                            ) {
                                stringResource(R.string.scheduled_backup_custom_date, scheduledBackupData.customDateLabel)
                            } else {
                                stringResource(R.string.scheduled_backup_frequency_description)
                            },
                        value = stringResource(scheduledBackupData.frequency.labelRes),
                        iconRes = VibraIcons.Stopwatch,
                        enabled = enabled,
                        onClick = { showFrequencyDialog = true },
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.scheduled_backup_directory),
                        subtitle =
                            scheduledBackupData.directoryName
                                ?: stringResource(R.string.scheduled_backup_directory_description),
                        iconRes = VibraIcons.Folder,
                        enabled = enabled,
                        onClick = { backupDirectoryLauncher.launch(null) },
                    )
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.scheduled_backup_overwrite),
                        subtitle = stringResource(R.string.scheduled_backup_overwrite_description),
                        iconRes = VibraIcons.Download,
                        checked = scheduledBackupData.overwriteExisting,
                        onCheckedChange = viewModel::onScheduledBackupOverwriteChanged,
                        enabled = enabled && scheduledBackupData.directoryName != null,
                    )
                }
            }
        }

        item(key = "drive_backup_section", contentType = "section") {
            GoogleDriveBackupSection(
                enabled =
                    backupRestoreProgress == null &&
                        !showRestoreOptionsDialog &&
                        !showBackupOptionsDialog &&
                        pendingExternalSource == null,
                onRestoreReady =
                    remember(viewModel, context) {
                        { uri ->
                            coroutineScope.launch {
                                val result = viewModel.validateBackup(context, uri)
                                if (result.isValid) {
                                    pendingRestoreUri = uri
                                    if (result.isExternalImport) {
                                        pendingExternalSource = result.externalSource
                                        pendingExternalPreview = result.externalPreview
                                    } else {
                                        pendingExternalSource = null
                                        pendingExternalPreview = null
                                        pendingRestoreCategories = result.availableCategories
                                        showRestoreOptionsDialog = true
                                    }
                                } else {
                                    restoreValidationErrorMessage =
                                        result.errorMessage ?: context.getString(R.string.restore_corrupted)
                                    showRestoreValidationError = true
                                }
                            }
                        }
                    },
            )
        }

        item(key = "internal_service_section", contentType = "section") {
            val exportState = exportPlaylistState
            VibraSettingsSectionHeader(title = stringResource(R.string.internal_service))
            VibraSettingsCard(hasLeadingIcons = true) {
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.action_backup),
                        subtitle = stringResource(R.string.backup_create_backup_desc),
                        iconRes = VibraIcons.Download,
                        onClick = { showBackupOptionsDialog = true },
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.action_restore),
                        subtitle = stringResource(R.string.restore_select_backup),
                        iconRes = VibraIcons.Restart,
                        onClick = { restoreLauncher.launch(arrayOf("*/*")) },
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.import_priority_setting_title),
                        subtitle = stringResource(R.string.import_priority_setting_desc),
                        value =
                            stringResource(
                                if (importLocalFirst) {
                                    R.string.import_priority_local_first
                                } else {
                                    R.string.import_priority_youtube_only
                                },
                            ),
                        iconRes = VibraIcons.List,
                        onClick = { showImportPriorityDialog = true },
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.import_online),
                        subtitle = stringResource(R.string.import_m3u_format),
                        iconRes = VibraIcons.Folder,
                        onClick = { importM3uLauncherOnline.launch(arrayOf("audio/*")) },
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.import_csv),
                        subtitle = stringResource(R.string.import_csv_format),
                        iconRes = VibraIcons.AddCircle,
                        onClick = { importPlaylistFromCsv.launch(CSV_MIME_TYPES) },
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.export_playlist_csv),
                        subtitle =
                            stringResource(
                                when (exportState) {
                                    ExportPlaylistScreenState.Loading -> R.string.export_playlist_loading
                                    ExportPlaylistScreenState.Empty -> R.string.export_playlist_empty
                                    is ExportPlaylistScreenState.Error -> exportState.messageRes
                                    is ExportPlaylistScreenState.Success -> R.string.export_playlist_csv_description
                                },
                            ),
                        iconRes = VibraIcons.Share,
                        enabled =
                            exportState !is ExportPlaylistScreenState.Loading &&
                                (exportState as? ExportPlaylistScreenState.Success)?.isExporting != true,
                        onClick = viewModel::onExportPlaylistClick,
                    )
                }
            }
        }
    }

    val activeScheduled = (scheduledBackupState as? ScheduledBackupScreenState.Success)?.data
    if (activeScheduled?.showCustomDatePicker == true) {
        ScheduledBackupDatePickerDialog(
            selectedEpochDay = activeScheduled.customDateEpochDay,
            onDateSelected = viewModel::onScheduledBackupCustomDateSelected,
            onDismiss = viewModel::onScheduledBackupCustomDateDismissed,
        )
    }

    if (showBackupOptionsDialog) {
        BackupOptionsDialog(
            id = "backup_options_dialog",
            title = stringResource(R.string.backup_options_title),
            confirmLabel = stringResource(R.string.action_backup),
            onConfirm = { categories ->
                pendingBackupCategories = categories
                showBackupOptionsDialog = false
                val formatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
                backupLauncher.launch(
                    "${context.getString(R.string.app_name)}_${LocalDateTime.now().format(formatter)}.backup",
                )
            },
            onDismiss = { showBackupOptionsDialog = false },
        )
    }

    val externalSource = pendingExternalSource
    val externalPreview = pendingExternalPreview
    val externalUri = pendingRestoreUri
    if (externalSource != null && externalPreview != null && externalUri != null && !showRestoreOptionsDialog) {
        val summaryLine =
            if (externalPreview.playlistCount > 0 || externalPreview.historyCount == 0) {
                stringResource(
                    R.string.vibra_external_import_preview_songs_playlists,
                    externalPreview.songCount,
                    externalPreview.playlistCount,
                )
            } else {
                stringResource(
                    R.string.vibra_external_import_preview_songs_history,
                    externalPreview.songCount,
                    externalPreview.historyCount,
                )
            }
        VibraSettingsModalSheet(
            id = "external_import_preview",
            title = stringResource(R.string.vibra_external_import_title, externalSource.displayName),
            onDismiss = {
                pendingExternalSource = null
                pendingExternalPreview = null
                pendingRestoreUri = null
            },
            scrollable = false,
            footer = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    VibraDialogButton(
                        onClick = {
                            pendingExternalSource = null
                            pendingExternalPreview = null
                            pendingRestoreUri = null
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(android.R.string.cancel))
                    }
                    VibraDialogButton(
                        primary = true,
                        onClick = {
                            pendingExternalSource = null
                            pendingExternalPreview = null
                            pendingRestoreUri = null
                            viewModel.importExternalBackup(context, externalUri, externalSource)
                        },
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

    if (showRestoreOptionsDialog) {
        val uri = pendingRestoreUri
        if (uri != null) {
            BackupOptionsDialog(
                id = "restore_options_dialog",
                title = stringResource(R.string.restore_options_title),
                confirmLabel = stringResource(R.string.action_restore),
                onConfirm = { categories ->
                    pendingRestoreCategories = categories
                    showRestoreOptionsDialog = false
                    pendingRestoreUri = null
                    viewModel.restore(context, uri, categories)
                },
                onDismiss = {
                    showRestoreOptionsDialog = false
                    pendingRestoreUri = null
                },
            )
        }
    }

    if (showRestoreValidationError) {
        VibraSettingsModalSheet(
            id = "restore_validation_error",
            title = stringResource(R.string.restore_failed),
            onDismiss = { showRestoreValidationError = false },
            scrollable = false,
            footer = {
                VibraDialogButton(
                    primary = true,
                    onClick = { showRestoreValidationError = false },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(android.R.string.ok))
                }
            },
        ) {
            Text(
                text = restoreValidationErrorMessage,
                style = VibraSettingsTokens.RowSubtitleStyle,
                color = VibraTheme.colors.muted,
            )
        }
    }

    val exportState = exportPlaylistState
    if (exportState is ExportPlaylistScreenState.Success && exportState.isPickerVisible) {
        ExportPlaylistPickerDialog(
            playlists = exportState.playlists,
            onPlaylistSelected = viewModel::onExportPlaylistSelected,
            onDismiss = viewModel::onExportPlaylistPickerDismissed,
        )
    }

    AddToPlaylistDialogOnline(
        isVisible = showChoosePlaylistDialogOnline,
        allowSyncing = false,
        songs = importedSongs,
        onDismiss = { showChoosePlaylistDialogOnline = false },
        onProgressStart = { isProgressStarted = it },
        onPercentageChange = { progressPercentage = it },
        onStatusChange = { progressStatus = it },
    )

    LaunchedEffect(progressPercentage, isProgressStarted) {
        if (isProgressStarted && progressPercentage == 99) {
            delay(10_000)
            if (progressPercentage == 99) {
                isProgressStarted = false
                progressPercentage = 0
            }
        }
    }

    val isExportingPlaylist = (exportPlaylistState as? ExportPlaylistScreenState.Success)?.isExporting == true
    LoadingScreen(
        isVisible = backupRestoreProgress != null || isProgressStarted || isExportingPlaylist,
        value = backupRestoreProgress?.percent ?: progressPercentage,
        title =
            backupRestoreProgress?.title
                ?: if (isExportingPlaylist) stringResource(R.string.export_playlist_in_progress) else null,
        stepText =
            backupRestoreProgress?.step
                ?: if (isExportingPlaylist) stringResource(R.string.export_playlist_writing) else progressStatus,
        indeterminate = backupRestoreProgress?.indeterminate ?: isExportingPlaylist,
    )
}

@Composable
private fun ExportPlaylistPickerDialog(
    playlists: ImmutableList<ExportPlaylistUiModel>,
    onPlaylistSelected: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    VibraSettingsModalSheet(
        id = "export_playlist_picker",
        title = stringResource(R.string.export_playlist_picker_title),
        onDismiss = onDismiss,
        scrollable = true,
        footer = {
            VibraDialogButton(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(android.R.string.cancel))
            }
        },
    ) {
        VibraSettingsCard(hasLeadingIcons = true) {
            playlists.forEach { playlist ->
                row {
                    VibraSettingsRow(
                        title = playlist.name,
                        subtitle = pluralStringResource(R.plurals.n_song, playlist.songCount, playlist.songCount),
                        iconRes = VibraIcons.List,
                        onClick = { onPlaylistSelected(playlist.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ScheduledBackupDatePickerDialog(
    selectedEpochDay: Long?,
    onDateSelected: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = VibraTheme.colors
    val todayEpochDay = remember { LocalDate.now().toEpochDay() }
    val initialEpochDay = selectedEpochDay?.coerceAtLeast(todayEpochDay) ?: todayEpochDay + 1
    val datePickerState =
        rememberDatePickerState(
            initialSelectedDateMillis =
                LocalDate
                    .ofEpochDay(initialEpochDay)
                    .atStartOfDay(ZoneOffset.UTC)
                    .toInstant()
                    .toEpochMilli(),
            selectableDates =
                remember(todayEpochDay) {
                    object : androidx.compose.material3.SelectableDates {
                        override fun isSelectableDate(utcTimeMillis: Long): Boolean =
                            Instant
                                .ofEpochMilli(utcTimeMillis)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                                .toEpochDay() >= todayEpochDay
                    }
                },
        )

    VibraSettingsModalSheet(
        id = "scheduled_backup_date_picker",
        title = stringResource(R.string.scheduled_backup_custom_title),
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
                    enabled = datePickerState.selectedDateMillis != null,
                    onClick = {
                        val selectedMillis = datePickerState.selectedDateMillis ?: return@VibraDialogButton
                        val epochDay =
                            Instant
                                .ofEpochMilli(selectedMillis)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                                .toEpochDay()
                        onDateSelected(epochDay)
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(android.R.string.ok))
                }
            }
        },
    ) {
        DatePicker(
            state = datePickerState,
            title = null,
            headline = null,
            showModeToggle = false,
            colors =
                DatePickerDefaults.colors(
                    containerColor = Color.Transparent,
                    titleContentColor = colors.accent,
                    headlineContentColor = colors.accent,
                    weekdayContentColor = colors.muted,
                    subheadContentColor = colors.muted,
                    navigationContentColor = colors.accent,
                    yearContentColor = colors.accent,
                    currentYearContentColor = colors.accent,
                    selectedYearContentColor = colors.onAccent,
                    selectedYearContainerColor = colors.accent,
                    dayContentColor = colors.accent,
                    disabledDayContentColor = colors.accent.copy(alpha = 0.28f),
                    selectedDayContentColor = colors.onAccent,
                    selectedDayContainerColor = colors.accent,
                    todayContentColor = colors.accent,
                    todayDateBorderColor = colors.accent.copy(alpha = 0.55f),
                    dividerColor = colors.hairlineDivider,
                ),
        )
    }
}

private val ScheduledBackupFrequency.labelRes: Int
    get() =
        when (this) {
            ScheduledBackupFrequency.DAILY -> R.string.scheduled_backup_daily
            ScheduledBackupFrequency.WEEKLY -> R.string.scheduled_backup_weekly
            ScheduledBackupFrequency.MONTHLY -> R.string.scheduled_backup_monthly
            ScheduledBackupFrequency.CUSTOM -> R.string.scheduled_backup_custom
        }

@Composable
private fun BackupOptionsDialog(
    id: String,
    title: String,
    confirmLabel: String,
    onConfirm: (Set<BackupCategory>) -> Unit,
    onDismiss: () -> Unit,
) {
    var selected by remember { mutableStateOf(BackupCategory.entries.toSet()) }

    VibraSettingsModalSheet(
        id = id,
        title = title,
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
            BackupCategory.entries.forEach { category ->
                val isChecked = category in selected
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
                        onCheckedChange = { checked ->
                            selected = if (checked) selected + category else selected - category
                        },
                    )
                }
            }
        }
    }
}
