/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.viewmodels

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.common.collect.ImmutableList
import dagger.hilt.android.lifecycle.HiltViewModel
import app.vibra.backup.DetectedBackup
import app.vibra.backup.ExternalBackupPreview
import app.vibra.backup.ExternalBackupReader
import app.vibra.backup.ExternalBackupSource
import app.vibra.backup.ExternalLibraryMerger
import app.vibra.backup.InvalidBackupReason
import app.vibra.backup.RestoreTransaction
import app.vibra.backup.VibraBackupManifest
import app.vibra.library.migrateLegacyPinnedPlaylists
import app.vibra.playback.QueuePersistenceDisk
import app.vibra.playback.QueuePersistenceWriter
import java.io.IOException
import java.io.InputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipException
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.MainActivity
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.RedownloadOnRestoreKey
import moe.rukamori.archivetune.backup.BackupArchiveCategory
import moe.rukamori.archivetune.backup.BackupArchiveRepository
import moe.rukamori.archivetune.backup.BackupOperationCoordinator
import moe.rukamori.archivetune.backup.BackupArchiveStep
import moe.rukamori.archivetune.backup.CreateBackupUseCase
import moe.rukamori.archivetune.backup.ObserveScheduledBackupSettingsUseCase
import moe.rukamori.archivetune.backup.ScheduledBackupFrequency
import moe.rukamori.archivetune.backup.ScheduledBackupRepository
import moe.rukamori.archivetune.backup.ScheduledBackupRunStatus
import moe.rukamori.archivetune.backup.ScheduledBackupSettings
import moe.rukamori.archivetune.backup.UpdateScheduledBackupUseCase
import moe.rukamori.archivetune.db.InternalDatabase
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.ArtistEntity
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.db.entities.SongEntity
import moe.rukamori.archivetune.extensions.zipInputStream
import moe.rukamori.archivetune.playback.MusicService
import moe.rukamori.archivetune.playlistexport.ExportPlaylistAsCsvUseCase
import moe.rukamori.archivetune.playlistexport.ExportablePlaylist
import moe.rukamori.archivetune.playlistexport.ObserveExportablePlaylistsUseCase
import moe.rukamori.archivetune.utils.dataStore
import moe.rukamori.archivetune.utils.reportException
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStreamReader
import java.io.PushbackReader
import java.io.Reader
import java.time.LocalDate
import java.time.format.FormatStyle
import java.util.Locale
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlin.system.exitProcess

data class BackupRestoreProgressUi(
    val title: String,
    val step: String,
    val percent: Int,
    val indeterminate: Boolean,
)

enum class BackupCategory {
    LIBRARY,
    ACCOUNT,
    SETTINGS,
    DOWNLOADS,
}

data class BackupValidationResult(
    val isValid: Boolean,
    val availableCategories: Set<BackupCategory>,
    val errorMessage: String?,
    val externalSource: ExternalBackupSource? = null,
    val externalPreview: ExternalBackupPreview? = null,
    val nativeManifest: VibraBackupManifest? = null,
) {
    val isExternalImport: Boolean
        get() = externalSource != null
}

sealed interface ScheduledBackupScreenState {
    data object Loading : ScheduledBackupScreenState

    @Immutable
    data class Success(
        val data: ScheduledBackupUiData,
    ) : ScheduledBackupScreenState

    data object Empty : ScheduledBackupScreenState

    data class Error(
        @StringRes val messageRes: Int,
    ) : ScheduledBackupScreenState
}

@Immutable
data class ScheduledBackupUiData(
    val enabled: Boolean,
    val frequency: ScheduledBackupFrequency,
    val customDateEpochDay: Long?,
    val customDateLabel: String?,
    val directoryName: String?,
    val overwriteExisting: Boolean,
    val includeAccount: Boolean = false,
    val maxBackupsToKeep: Int = ScheduledBackupSettings.DEFAULT_MAX_BACKUPS_TO_KEEP,
    val lastRunStatus: ScheduledBackupRunStatus? = null,
    val lastRunTimeLabel: String? = null,
    val lastErrorMessage: String? = null,
    val showCustomDatePicker: Boolean,
)

sealed interface ExportPlaylistScreenState {
    data object Loading : ExportPlaylistScreenState

    @Immutable
    data class Success(
        val playlists: ImmutableList<ExportPlaylistUiModel>,
        val isPickerVisible: Boolean,
        val isExporting: Boolean,
    ) : ExportPlaylistScreenState

    data object Empty : ExportPlaylistScreenState

    @Immutable
    data class Error(
        @StringRes val messageRes: Int,
    ) : ExportPlaylistScreenState
}

@Immutable
data class ExportPlaylistUiModel(
    val id: String,
    val name: String,
    val songCount: Int,
)

sealed interface ExportPlaylistEvent {
    @Immutable
    data class CreateDocument(
        val suggestedFileName: String,
    ) : ExportPlaylistEvent

    @Immutable
    data class ShowMessage(
        @StringRes val messageRes: Int,
    ) : ExportPlaylistEvent
}

internal fun readCsvRecords(reader: Reader): Sequence<List<String>> =
    sequence {
        val pushbackReader = if (reader is PushbackReader) reader else PushbackReader(reader, 1)
        val record = ArrayList<String>(8)
        val field = StringBuilder(64)
        var inQuotes = false

        fun endField() {
            record.add(field.toString())
            field.setLength(0)
        }

        suspend fun SequenceScope<List<String>>.endRecord() {
            endField()
            val anyContent = record.any { it.isNotBlank() }
            if (anyContent) {
                yield(record.toList())
            }
            record.clear()
        }

        while (true) {
            val value = pushbackReader.read()
            if (value == -1) {
                if (field.isNotEmpty() || record.isNotEmpty()) {
                    endRecord()
                }
                break
            }

            val ch = value.toChar()
            when (ch) {
                '"' -> {
                    if (inQuotes) {
                        val next = pushbackReader.read()
                        if (next == '"'.code) {
                            field.append('"')
                        } else {
                            inQuotes = false
                            if (next != -1) pushbackReader.unread(next)
                        }
                    } else {
                        if (field.isEmpty()) {
                            inQuotes = true
                        } else {
                            field.append('"')
                        }
                    }
                }

                ',' -> {
                    if (inQuotes) {
                        field.append(',')
                    } else {
                        endField()
                    }
                }

                '\n' -> {
                    if (inQuotes) {
                        field.append('\n')
                    } else {
                        endRecord()
                    }
                }

                '\r' -> {
                    if (inQuotes) {
                        field.append('\r')
                    } else {
                        val next = pushbackReader.read()
                        if (next != '\n'.code && next != -1) pushbackReader.unread(next)
                        endRecord()
                    }
                }

                else -> {
                    field.append(ch)
                }
            }
        }
    }

@HiltViewModel
class BackupRestoreViewModel
    @Inject
    constructor(
        val database: MusicDatabase,
        private val createBackupUseCase: CreateBackupUseCase,
        private val backupOperationCoordinator: BackupOperationCoordinator,
        observeScheduledBackupSettings: ObserveScheduledBackupSettingsUseCase,
        private val updateScheduledBackup: UpdateScheduledBackupUseCase,
        private val observeExportablePlaylists: ObserveExportablePlaylistsUseCase,
        private val exportPlaylistAsCsv: ExportPlaylistAsCsvUseCase,
    ) : ViewModel() {
        private val _backupRestoreProgress = MutableStateFlow<BackupRestoreProgressUi?>(null)
        val backupRestoreProgress: StateFlow<BackupRestoreProgressUi?> = _backupRestoreProgress.asStateFlow()

        private val _backupEvent = MutableSharedFlow<String>(extraBufferCapacity = 1)
        val backupEvent: SharedFlow<String> = _backupEvent.asSharedFlow()

        private val _restoreTerminalEvent = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val restoreTerminalEvent: SharedFlow<Unit> = _restoreTerminalEvent.asSharedFlow()

        private val _scheduledBackupState = MutableStateFlow<ScheduledBackupScreenState>(ScheduledBackupScreenState.Loading)
        val scheduledBackupState: StateFlow<ScheduledBackupScreenState> = _scheduledBackupState.asStateFlow()

        private val _scheduledBackupEvent = MutableSharedFlow<Int>(extraBufferCapacity = 1)
        val scheduledBackupEvent: SharedFlow<Int> = _scheduledBackupEvent.asSharedFlow()

        private val _exportPlaylistState = MutableStateFlow<ExportPlaylistScreenState>(ExportPlaylistScreenState.Loading)
        val exportPlaylistState: StateFlow<ExportPlaylistScreenState> = _exportPlaylistState.asStateFlow()

        private val _exportPlaylistEvent = MutableSharedFlow<ExportPlaylistEvent>(extraBufferCapacity = 1)
        val exportPlaylistEvent: SharedFlow<ExportPlaylistEvent> = _exportPlaylistEvent.asSharedFlow()

        private data class StagedValidatedBackup(
            val uri: Uri,
            val file: File,
            val dir: File,
        )

        private val stagedValidatedBackup = AtomicReference<StagedValidatedBackup?>(null)
        private var scheduledBackupSettings: ScheduledBackupSettings? = null
        private var showCustomDatePicker = false
        private var scheduledBackupUpdateJob: Job? = null
        private var manualBackupJob: Job? = null
        private var restoreJob: Job? = null
        private var exportablePlaylists: ImmutableList<ExportablePlaylist> = ImmutableList.of()
        private var pendingExportPlaylistId: String? = null
        private var exportPlaylistListJob: Job? = null
        private var exportPlaylistJob: Job? = null

        init {
            viewModelScope.launch {
                observeScheduledBackupSettings()
                    .catch {
                        _scheduledBackupState.value =
                            ScheduledBackupScreenState.Error(R.string.scheduled_backup_load_failed)
                    }.collect { settings ->
                        scheduledBackupSettings = settings
                        publishScheduledBackupState()
                    }
            }
            observeExportPlaylists()
        }

        fun onExportPlaylistClick() {
            when (val state = _exportPlaylistState.value) {
                ExportPlaylistScreenState.Loading -> Unit
                ExportPlaylistScreenState.Empty -> {
                    _exportPlaylistEvent.tryEmit(
                        ExportPlaylistEvent.ShowMessage(R.string.export_playlist_empty),
                    )
                }

                is ExportPlaylistScreenState.Error -> observeExportPlaylists()
                is ExportPlaylistScreenState.Success -> {
                    if (!state.isExporting) {
                        _exportPlaylistState.value = state.copy(isPickerVisible = true)
                    }
                }
            }
        }

        fun onExportPlaylistPickerDismissed() {
            val state = _exportPlaylistState.value as? ExportPlaylistScreenState.Success ?: return
            if (state.isPickerVisible) {
                _exportPlaylistState.value = state.copy(isPickerVisible = false)
            }
        }

        fun onExportPlaylistSelected(playlistId: String) {
            val state = _exportPlaylistState.value as? ExportPlaylistScreenState.Success ?: return
            if (state.isExporting) return
            val playlist = exportablePlaylists.firstOrNull { item -> item.id == playlistId } ?: return
            pendingExportPlaylistId = playlist.id
            _exportPlaylistState.value = state.copy(isPickerVisible = false)
            _exportPlaylistEvent.tryEmit(
                ExportPlaylistEvent.CreateDocument(playlist.suggestedFileName),
            )
        }

        fun onExportPlaylistDestinationSelected(destination: Uri?) {
            val playlistId = pendingExportPlaylistId
            pendingExportPlaylistId = null
            if (destination == null || playlistId == null || exportPlaylistJob?.isActive == true) return

            val state = _exportPlaylistState.value as? ExportPlaylistScreenState.Success ?: return
            _exportPlaylistState.value = state.copy(isExporting = true)
            exportPlaylistJob =
                viewModelScope.launch {
                    try {
                        exportPlaylistAsCsv(playlistId = playlistId, destination = destination)
                        _exportPlaylistEvent.emit(
                            ExportPlaylistEvent.ShowMessage(R.string.export_playlist_success),
                        )
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (exception: Exception) {
                        reportException(exception)
                        _exportPlaylistState.value =
                            ExportPlaylistScreenState.Error(R.string.export_playlist_failed_retry)
                        _exportPlaylistEvent.emit(
                            ExportPlaylistEvent.ShowMessage(R.string.export_playlist_failed),
                        )
                    } finally {
                        val currentState = _exportPlaylistState.value
                        if (currentState is ExportPlaylistScreenState.Success && currentState.isExporting) {
                            _exportPlaylistState.value =
                                if (currentState.playlists.isEmpty()) {
                                    ExportPlaylistScreenState.Empty
                                } else {
                                    currentState.copy(isExporting = false)
                                }
                        }
                    }
                }
        }

        private fun observeExportPlaylists() {
            exportPlaylistListJob?.cancel()
            _exportPlaylistState.value = ExportPlaylistScreenState.Loading
            exportPlaylistListJob =
                viewModelScope.launch {
                    observeExportablePlaylists()
                        .catch { exception ->
                            if (exception is CancellationException) throw exception
                            reportException(exception)
                            _exportPlaylistState.value =
                                ExportPlaylistScreenState.Error(R.string.export_playlist_load_failed_retry)
                        }.collect { playlists ->
                            exportablePlaylists = ImmutableList.copyOf(playlists)
                            if (playlists.isEmpty()) {
                                val currentState = _exportPlaylistState.value as? ExportPlaylistScreenState.Success
                                _exportPlaylistState.value =
                                    if (currentState?.isExporting == true) {
                                        currentState.copy(
                                            playlists = ImmutableList.of(),
                                            isPickerVisible = false,
                                        )
                                    } else {
                                        ExportPlaylistScreenState.Empty
                                    }
                            } else {
                                val currentState = _exportPlaylistState.value as? ExportPlaylistScreenState.Success
                                _exportPlaylistState.value =
                                    ExportPlaylistScreenState.Success(
                                        playlists =
                                            ImmutableList.copyOf(
                                                playlists.map { playlist ->
                                                    ExportPlaylistUiModel(
                                                        id = playlist.id,
                                                        name = playlist.name,
                                                        songCount = playlist.songCount,
                                                    )
                                                },
                                            ),
                                        isPickerVisible = currentState?.isPickerVisible == true,
                                        isExporting = currentState?.isExporting == true,
                                    )
                            }
                        }
                }
        }

        private fun emitProgress(
            title: String,
            step: String,
            percent: Int,
            indeterminate: Boolean,
        ) {
            _backupRestoreProgress.value =
                BackupRestoreProgressUi(
                    title = title,
                    step = step,
                    percent = percent.coerceIn(0, 100),
                    indeterminate = indeterminate,
                )
        }

        fun backup(
            context: Context,
            uri: Uri,
            categories: Set<BackupCategory>,
        ) {
            if (manualBackupJob?.isActive == true || restoreJob?.isActive == true) return
            manualBackupJob =
                viewModelScope.launch(Dispatchers.IO) {
                    val title = context.getString(R.string.backup_in_progress)
                    try {
                        createBackupUseCase(
                            uri = uri,
                            categories = categories.mapTo(linkedSetOf()) { BackupArchiveCategory.valueOf(it.name) },
                        ) { progress ->
                            val step =
                                when (progress.step) {
                                    BackupArchiveStep.EXPORT_SETTINGS -> {
                                        context.getString(R.string.backup_step_export_settings)
                                    }

                                    BackupArchiveStep.CHECKPOINT_DATABASE -> {
                                        context.getString(R.string.backup_step_checkpoint_database)
                                    }

                                    BackupArchiveStep.COPY_DATABASE_FILE -> {
                                        context.getString(R.string.backup_step_copying_file, progress.fileName.orEmpty())
                                    }
                                }
                            emitProgress(title, step, progress.percent, progress.indeterminate)
                        }

                        val msg = context.getString(R.string.backup_create_success)
                        _backupEvent.tryEmit(msg)
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (exception: Exception) {
                        reportException(exception)
                        val msg = exception.message ?: context.getString(R.string.backup_create_failed)
                        _backupEvent.tryEmit(msg)
                    } finally {
                        _backupRestoreProgress.value = null
                    }
                }
        }

        fun onScheduledBackupEnabledChanged(enabled: Boolean) {
            updateScheduledBackup { updateScheduledBackup.setEnabled(enabled) }
        }

        fun onScheduledBackupFrequencySelected(frequency: ScheduledBackupFrequency) {
            if (frequency == ScheduledBackupFrequency.CUSTOM) {
                showCustomDatePicker = true
                publishScheduledBackupState(
                    scheduledBackupSettings?.copy(frequency = frequency)
                        ?: ScheduledBackupSettings(frequency = frequency),
                )
                return
            }
            updateScheduledBackup { updateScheduledBackup.setFrequency(frequency) }
        }

        fun onScheduledBackupCustomDateSelected(epochDay: Long) {
            showCustomDatePicker = false
            updateScheduledBackup { updateScheduledBackup.setCustomDate(epochDay) }
        }

        fun onScheduledBackupCustomDateDismissed() {
            showCustomDatePicker = false
            publishScheduledBackupState()
        }

        fun onScheduledBackupDirectorySelected(uri: Uri) {
            updateScheduledBackup(
                successMessageRes = R.string.scheduled_backup_directory_saved,
            ) { updateScheduledBackup.setDirectory(uri) }
        }

        fun onScheduledBackupOverwriteChanged(overwriteExisting: Boolean) {
            updateScheduledBackup { updateScheduledBackup.setOverwrite(overwriteExisting) }
        }

        fun onScheduledBackupIncludeAccountChanged(includeAccount: Boolean) {
            updateScheduledBackup { updateScheduledBackup.setIncludeAccount(includeAccount) }
        }

        fun onScheduledBackupRetentionSelected(maxBackupsToKeep: Int) {
            updateScheduledBackup { updateScheduledBackup.setMaxBackupsToKeep(maxBackupsToKeep) }
        }

        private fun updateScheduledBackup(
            @StringRes successMessageRes: Int? = null,
            update: suspend () -> ScheduledBackupSettings,
        ) {
            scheduledBackupUpdateJob?.cancel()
            scheduledBackupUpdateJob =
                viewModelScope.launch {
                    try {
                        val settings = withContext(Dispatchers.IO) { update() }
                        scheduledBackupSettings = settings
                        publishScheduledBackupState(settings)
                        successMessageRes?.let { _scheduledBackupEvent.emit(it) }
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (exception: Exception) {
                        reportException(exception)
                        _scheduledBackupState.value =
                            ScheduledBackupScreenState.Error(R.string.scheduled_backup_update_failed)
                        _scheduledBackupEvent.emit(R.string.scheduled_backup_update_failed)
                    }
                }
        }

        private fun publishScheduledBackupState(settings: ScheduledBackupSettings? = scheduledBackupSettings) {
            if (settings == null && !showCustomDatePicker) {
                _scheduledBackupState.value = ScheduledBackupScreenState.Empty
                return
            }
            val resolved = settings ?: ScheduledBackupSettings(frequency = ScheduledBackupFrequency.CUSTOM)
            val formattedCustomDate =
                resolved.customDateEpochDay?.let { epochDay ->
                    LocalDate
                        .ofEpochDay(epochDay)
                        .format(
                            java.time.format.DateTimeFormatter
                                .ofLocalizedDate(FormatStyle.MEDIUM)
                                .withLocale(Locale.getDefault()),
                        )
                }
            val formattedLastRunTime =
                resolved.lastRunEpochMs?.let { epochMs ->
                    runCatching {
                        Instant
                            .ofEpochMilli(epochMs)
                            .atZone(ZoneId.systemDefault())
                            .format(
                                DateTimeFormatter
                                    .ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
                                    .withLocale(Locale.getDefault()),
                            )
                    }.getOrNull()
                }
            _scheduledBackupState.value =
                ScheduledBackupScreenState.Success(
                    ScheduledBackupUiData(
                        enabled = resolved.enabled,
                        frequency = resolved.frequency,
                        customDateEpochDay = resolved.customDateEpochDay,
                        customDateLabel = formattedCustomDate,
                        directoryName = resolved.directoryName,
                        overwriteExisting = resolved.overwriteExisting,
                        includeAccount = resolved.includeAccount,
                        maxBackupsToKeep = resolved.maxBackupsToKeep,
                        lastRunStatus = resolved.lastRunStatus,
                        lastRunTimeLabel = formattedLastRunTime,
                        lastErrorMessage = resolved.lastErrorMessage,
                        showCustomDatePicker = showCustomDatePicker,
                    ),
                )
        }

        fun clearStagedBackup() {
            val previous = stagedValidatedBackup.getAndSet(null) ?: return
            cleanupScope.launch {
                runCatching { previous.dir.deleteRecursively() }
            }
        }

        override fun onCleared() {
            super.onCleared()
            clearStagedBackup()
        }

        private fun takeStagedBackup(uri: Uri): StagedValidatedBackup? {
            while (true) {
                val current = stagedValidatedBackup.get() ?: return null
                if (current.uri != uri) return null
                if (stagedValidatedBackup.compareAndSet(current, null)) {
                    return if (current.file.isFile) {
                        current
                    } else {
                        runCatching { current.dir.deleteRecursively() }
                        null
                    }
                }
            }
        }

        private fun cleanupOrphanValidatedDirs(cacheDir: File) {
            val cutoff = System.currentTimeMillis() - ORPHAN_STAGED_MAX_AGE_MS
            cacheDir
                .listFiles { file -> file.isDirectory && file.name.startsWith(VALIDATED_DIR_PREFIX) }
                ?.forEach { dir ->
                    if (dir.lastModified() in 1L until cutoff) {
                        runCatching { dir.deleteRecursively() }
                    }
                }
        }

        fun restore(
            context: Context,
            uri: Uri,
            categories: Set<BackupCategory>,
            onFailed: (() -> Unit)? = null,
        ) {
            if (restoreJob?.isActive == true || manualBackupJob?.isActive == true) return
            restoreJob = viewModelScope.launch(Dispatchers.IO) {
                backupOperationCoordinator.withLock {
                    val title = context.getString(R.string.restore_in_progress)
                    val transaction = RestoreTransaction.forApp(context, InternalDatabase.DB_NAME)
                    val claimedStaged = takeStagedBackup(uri)
                    // Vibra: once the database is closed this process cannot use it again.
                    var databaseClosed = false
                    try {
                        val includeSettings = BackupCategory.SETTINGS in categories
                        val includeAccount = BackupCategory.ACCOUNT in categories
                        val includePreferences = includeSettings || includeAccount
                        val includeLibrary = BackupCategory.LIBRARY in categories
                        val includeDownloads = BackupCategory.DOWNLOADS in categories
                        emitProgress(
                            title = title,
                            step = context.getString(R.string.restore_step_verifying),
                            percent = 0,
                            indeterminate = true,
                        )

                        // Vibra: everything is copied aside and checked first. Until the swap below,
                        // any failure leaves the library and the settings exactly as they were.
                        val stagedNames: Set<String> =
                            if (claimedStaged != null) {
                                stageFromLocalFileWithFallback(
                                    file = claimedStaged.file,
                                    transaction = transaction,
                                    includePreferences = includePreferences,
                                    includeLibrary = includeLibrary,
                                    onEntry = { name, percent ->
                                        emitProgress(
                                            title = title,
                                            step = context.getString(R.string.restore_step_restoring_file, name),
                                            percent = percent,
                                            indeterminate = percent == 0,
                                        )
                                    },
                                )
                            } else {
                                transaction.begin()
                                val stream =
                                    context.applicationContext.contentResolver.openInputStream(uri)
                                        ?: throw IllegalStateException(context.getString(R.string.restore_file_not_found))
                                stream.use { input ->
                                    stageRestoreEntriesSinglePass(
                                        input = input,
                                        transaction = transaction,
                                        includePreferences = includePreferences,
                                        includeLibrary = includeLibrary,
                                        onEntry = { name ->
                                            emitProgress(
                                                title = title,
                                                step = context.getString(R.string.restore_step_restoring_file, name),
                                                percent = 40,
                                                indeterminate = true,
                                            )
                                        },
                                    )
                                }
                            }

                        // Release the validated archive copy right after staging: it is no longer needed
                        // and exitProcess(0) below bypasses finally blocks.
                        runCatching { claimedStaged?.dir?.deleteRecursively() }

                        if (includeLibrary && InternalDatabase.DB_NAME !in stagedNames) {
                            throw IllegalStateException("Backup missing database")
                        }

                        emitProgress(
                            title = title,
                            step = context.getString(R.string.restore_step_verifying),
                            percent = 75,
                            indeterminate = true,
                        )
                        var restoredSettings: Preferences? = null
                        val stagedXml = File(transaction.staging, SETTINGS_XML_FILENAME)
                        val stagedLegacy = File(transaction.staging, SETTINGS_FILENAME)
                        if (includePreferences && stagedXml.isFile) {
                            restoredSettings =
                                stagedXml.inputStream().use {
                                    readSettingsFromXml(it, includeSettings = includeSettings, includeAccount = includeAccount)
                                }
                        } else if (includePreferences && stagedLegacy.isFile) {
                            restoredSettings =
                                readLegacySettings(stagedLegacy, includeSettings = includeSettings, includeAccount = includeAccount)
                        }
                        if (includeLibrary) {
                            check(transaction.stagedDatabaseHasSqliteHeader()) { "Backup database is not valid" }
                            InternalDatabase.verifyRestoreCandidate(context, transaction.stagedDatabase)
                        }

                        currentCoroutineContext().ensureActive()
                        withContext(NonCancellable) {
                            if (includeLibrary) {
                                emitProgress(
                                    title = title,
                                    step = context.getString(R.string.restore_step_stopping_playback),
                                    percent = 85,
                                    indeterminate = true,
                                )
                                context.stopService(Intent(context, MusicService::class.java))
                                database.awaitIdle()
                                database.checkpoint()
                                databaseClosed = true
                                // Signal UI roots before closing Room so Compose unmounts DB observers
                                // and cannot enter the main shell when restored settings update DataStore
                                // (e.g., completing onboarding) prior to process restart.
                                database.markClosingForRestart()
                                withContext(Dispatchers.Main) {}
                                database.close()
                                transaction.commit()
                            }

                            if (restoredSettings != null || includeDownloads) {
                                emitProgress(
                                    title = title,
                                    step = context.getString(R.string.restore_step_restoring_settings),
                                    percent = 95,
                                    indeterminate = true,
                                )
                                // Vibra: migrate legacy pinned playlists from restored backups even if this device already ran the one-time migration.
                                val normalizedSettings =
                                    restoredSettings?.let { settings ->
                                        if (includeSettings) migrateLegacyPinnedPlaylists(settings) else settings
                                    }
                                context.dataStore.edit { prefs ->
                                    normalizedSettings?.let { prefs += it }
                                    if (includeDownloads) {
                                        prefs[RedownloadOnRestoreKey] = true
                                    }
                                }
                            }
                            transaction.discardStaging()

                            emitProgress(
                                title = title,
                                step = context.getString(R.string.restore_step_restarting),
                                percent = 100,
                                indeterminate = true,
                            )

                            withContext(Dispatchers.Main) {
                                Toast.makeText(context, R.string.restore_success, Toast.LENGTH_SHORT).show()
                            }

                            // Vibra: clear both v2 queue checkpoints/content and legacy files via the singleton writer
                            // so a late MusicService.onDestroy() checkpoint cannot resurrect the pre-restore queue.
                            runCatching {
                                clearPersistedQueueForRestore(context.filesDir)
                                app.vibra.widget.VibraWidgetUpdater.clearPersistedPlaybackNow(context)
                            }

                            if (!databaseClosed) {
                                _backupRestoreProgress.value = null
                            }
                            val appContext = context.applicationContext
                            appContext.startActivity(
                                Intent(appContext, MainActivity::class.java)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                            )
                            exitProcess(0)
                        }
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (e: Exception) {
                        reportException(e)
                        withContext(NonCancellable) {
                            if (databaseClosed) {
                                // A settings write or a swap can fail after close; never keep a partial restore.
                                runCatching { transaction.undoSwap() }.onFailure { reportException(it) }
                            }
                            withContext(Dispatchers.Main) {
                                Toast.makeText(context, context.getString(R.string.restore_failed), Toast.LENGTH_LONG).show()
                                if (!databaseClosed) {
                                    _restoreTerminalEvent.tryEmit(Unit)
                                    onFailed?.invoke()
                                }
                            }
                            if (databaseClosed) {
                                val appContext = context.applicationContext
                                appContext.startActivity(
                                    Intent(appContext, MainActivity::class.java)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                                )
                                exitProcess(0)
                            }
                        }
                    } finally {
                        if (!databaseClosed) {
                            _backupRestoreProgress.value = null
                        }
                        runCatching { transaction.discardStaging() }
                        runCatching { claimedStaged?.dir?.deleteRecursively() }
                    }
                }
            }
        }

        private suspend fun stageFromLocalFileWithFallback(
            file: File,
            transaction: RestoreTransaction,
            includePreferences: Boolean,
            includeLibrary: Boolean,
            onEntry: (name: String, percent: Int) -> Unit,
        ): Set<String> {
            return try {
                transaction.begin()
                stageRestoreEntriesFromZipFile(
                    file = file,
                    transaction = transaction,
                    includePreferences = includePreferences,
                    includeLibrary = includeLibrary,
                    onEntry = onEntry,
                )
            } catch (e: IOException) {
                // Non-standard ZIP central directory: reset staging and fall back to single-pass stream.
                if (e is ZipException || e.cause is ZipException) {
                    transaction.begin()
                    file.inputStream().buffered().use { input ->
                        stageRestoreEntriesSinglePass(
                            input = input,
                            transaction = transaction,
                            includePreferences = includePreferences,
                            includeLibrary = includeLibrary,
                            onEntry = { name -> onEntry(name, 0) },
                        )
                    }
                } else {
                    throw e
                }
            }
        }

        /** Vibra: the old raw format gets the same exclusions as settings.xml instead of replacing the file. */
        private suspend fun readLegacySettings(
            file: File,
            includeSettings: Boolean,
            includeAccount: Boolean,
        ): Preferences {
            val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
            try {
                val stored =
                    PreferenceDataStoreFactory
                        .create(scope = scope, produceFile = { file })
                        .data
                        .first()
                val filtered = mutablePreferencesOf()
                stored.asMap().forEach { (key, value) ->
                    if (
                        BackupArchiveRepository.shouldIncludePreference(
                            name = key.name,
                            includeSettings = includeSettings,
                            includeAccount = includeAccount,
                        )
                    ) {
                        @Suppress("UNCHECKED_CAST")
                        filtered[key as Preferences.Key<Any>] = value
                    }
                }
                return filtered
            } finally {
                scope.cancel()
            }
        }

        // Vibra: stream XML with a hard byte bound instead of loading the entire file into heap.
        private fun openBoundedXmlStream(inputStream: InputStream): BufferedInputStream? {
            val bounded = BufferedInputStream(BoundedInputStream(inputStream, RestoreTransaction.MAX_METADATA_ENTRY_BYTES))
            bounded.mark(1)
            if (bounded.read() == -1) return null
            bounded.reset()
            return bounded
        }

        private fun readSettingsFromXml(
            inputStream: java.io.InputStream,
            includeSettings: Boolean,
            includeAccount: Boolean,
        ): Preferences? {
            val bounded = openBoundedXmlStream(inputStream) ?: return null

            val parser = android.util.Xml.newPullParser()
            parser.setInput(bounded, "UTF-8")

            var eventType = parser.eventType
            val booleans = LinkedHashMap<String, Boolean>()
            val ints = LinkedHashMap<String, Int>()
            val longs = LinkedHashMap<String, Long>()
            val floats = LinkedHashMap<String, Float>()
            val strings = LinkedHashMap<String, String>()
            val stringSets = LinkedHashMap<String, Set<String>>()

            while (eventType != XmlPullParser.END_DOCUMENT) {
                if (eventType == XmlPullParser.START_TAG) {
                    val name = parser.name
                    val keyName = parser.getAttributeValue(null, "name")

                    if (
                        keyName != null &&
                        BackupArchiveRepository.shouldIncludePreference(
                            name = keyName,
                            includeSettings = includeSettings,
                            includeAccount = includeAccount,
                        )
                    ) {
                        when (name) {
                            "boolean" -> {
                                val value = parser.getAttributeValue(null, "value")?.toBoolean()
                                if (value != null) {
                                    booleans[keyName] = value
                                }
                            }

                            "int" -> {
                                val value = parser.getAttributeValue(null, "value")?.toIntOrNull()
                                if (value != null) {
                                    ints[keyName] = value
                                }
                            }

                            "long" -> {
                                val value = parser.getAttributeValue(null, "value")?.toLongOrNull()
                                if (value != null) {
                                    longs[keyName] = value
                                }
                            }

                            "float" -> {
                                val value = parser.getAttributeValue(null, "value")?.toFloatOrNull()
                                if (value != null) {
                                    floats[keyName] = value
                                }
                            }

                            "string" -> {
                                val value = parser.getAttributeValue(null, "value")
                                if (value != null) {
                                    strings[keyName] = value
                                }
                            }

                            "string-set" -> {
                                val values = LinkedHashSet<String>()
                                while (true) {
                                    val next = parser.next()
                                    if (next == XmlPullParser.START_TAG && parser.name == "item") {
                                        values.add(parser.nextText())
                                        continue
                                    }
                                    if (next == XmlPullParser.END_TAG && parser.name == "string-set") {
                                        break
                                    }
                                    if (next == XmlPullParser.END_DOCUMENT) {
                                        break
                                    }
                                }
                                stringSets[keyName] = values
                            }
                        }
                    }
                }
                eventType = parser.next()
            }

            if (
                booleans.isEmpty() &&
                ints.isEmpty() &&
                longs.isEmpty() &&
                floats.isEmpty() &&
                strings.isEmpty() &&
                stringSets.isEmpty()
            ) {
                return null
            }

            return mutablePreferencesOf().also { prefs ->
                booleans.forEach { (k, v) -> prefs[booleanPreferencesKey(k)] = v }
                ints.forEach { (k, v) -> prefs[intPreferencesKey(k)] = v }
                longs.forEach { (k, v) -> prefs[longPreferencesKey(k)] = v }
                floats.forEach { (k, v) -> prefs[floatPreferencesKey(k)] = v }
                strings.forEach { (k, v) -> prefs[stringPreferencesKey(k)] = v }
                stringSets.forEach { (k, v) -> prefs[stringSetPreferencesKey(k)] = v }
            }
        }

        private fun normalizeCsvHeaderCell(value: String): String =
            value
                .trim()
                .trimStart('\uFEFF')
                .lowercase()
                .replace(" ", "")
                .replace("_", "")
                .replace("-", "")

        suspend fun importPlaylistFromCsv(
            context: Context,
            uri: Uri,
        ): ArrayList<Song> {
            val songs =
                withContext(Dispatchers.IO) {
                    val out = arrayListOf<Song>()

                    runCatching {
                        context.contentResolver.openInputStream(uri)?.use { stream ->
                            val reader = PushbackReader(InputStreamReader(stream, Charsets.UTF_8), 1)
                            val iterator = readCsvRecords(reader).iterator()
                            if (!iterator.hasNext()) return@use

                            val firstRecord = iterator.next()
                            val normalizedHeader = firstRecord.map(::normalizeCsvHeaderCell)

                            val titleIndex =
                                normalizedHeader.indexOfFirst { it == "title" || it == "tracktitle" || it == "songtitle" }
                            val artistIndex =
                                normalizedHeader.indexOfFirst { it == "artist" || it == "artists" || it == "artistname" }

                            val hasHeader = titleIndex >= 0 && artistIndex >= 0
                            val resolvedTitleIndex = if (hasHeader) titleIndex else 0
                            val resolvedArtistIndex = if (hasHeader) artistIndex else 1

                            fun addFromRecord(record: List<String>) {
                                val titleRaw = record.getOrNull(resolvedTitleIndex).orEmpty()
                                val artistRaw = record.getOrNull(resolvedArtistIndex).orEmpty()

                                val title = titleRaw.trim().trimStart('\uFEFF')
                                if (title.isBlank()) return

                                val artistStr = artistRaw.trim()
                                val artists =
                                    artistStr
                                        .split(';', '|')
                                        .map { it.trim() }
                                        .filter { it.isNotEmpty() }
                                        .map { ArtistEntity(id = "", name = it) }

                                out.add(
                                    Song(
                                        song = SongEntity(id = "", title = title),
                                        artists = if (artists.isEmpty()) listOf(ArtistEntity("", "")) else artists,
                                    ),
                                )
                            }

                            if (!hasHeader) {
                                addFromRecord(firstRecord)
                            }
                            while (iterator.hasNext()) {
                                addFromRecord(iterator.next())
                            }
                        }
                    }.onFailure {
                        reportException(it)
                    }

                    out
                }

            if (songs.isEmpty()) {
                Toast
                    .makeText(
                        context,
                        "No songs found. Invalid file, or perhaps no song matches were found.",
                        Toast.LENGTH_SHORT,
                    ).show()
            }

            return songs
        }

        suspend fun loadM3UOnline(
            context: Context,
            uri: Uri,
        ): ArrayList<Song> {
            val songs =
                withContext(Dispatchers.IO) {
                    val out = ArrayList<Song>()

                    runCatching {
                        context.applicationContext.contentResolver.openInputStream(uri)?.use { stream ->
                            val lines = stream.bufferedReader().readLines()
                            if (lines.firstOrNull()?.startsWith("#EXTM3U") == true) {
                                lines.forEach { rawLine ->
                                    if (rawLine.startsWith("#EXTINF:")) {
                                        val artists =
                                            rawLine
                                                .substringAfter("#EXTINF:")
                                                .substringAfter(',')
                                                .substringBefore(" - ")
                                                .split(';')
                                        val title =
                                            rawLine
                                                .substringAfter("#EXTINF:")
                                                .substringAfter(',')
                                                .substringAfter(" - ")

                                        out.add(
                                            Song(
                                                song = SongEntity(id = "", title = title),
                                                artists = artists.map { ArtistEntity("", it) },
                                            ),
                                        )
                                    }
                                }
                            }
                        }
                    }.onFailure {
                        reportException(it)
                    }

                    out
                }

            if (songs.isEmpty()) {
                Toast
                    .makeText(
                        context,
                        "No songs found. Invalid file, or perhaps no song matches were found.",
                        Toast.LENGTH_SHORT,
                    ).show()
            }

            return songs
        }

        fun importExternalBackup(
            context: Context,
            uri: Uri,
            source: ExternalBackupSource,
            onFinished: ((Boolean) -> Unit)? = null,
        ) {
            if (restoreJob?.isActive == true || manualBackupJob?.isActive == true) return
            restoreJob =
                viewModelScope.launch(Dispatchers.IO) {
                    backupOperationCoordinator.withLock {
                        val title = context.getString(R.string.vibra_external_import_in_progress)
                        val workDir = File(context.cacheDir, "vibra-external-import-${UUID.randomUUID()}")
                        val claimedStaged = takeStagedBackup(uri)
                        try {
                            emitProgress(
                                title = title,
                                step = context.getString(R.string.vibra_external_import_step_reading, source.displayName),
                                percent = 15,
                                indeterminate = true,
                            )
                            val stagedFile =
                                claimedStaged?.file
                                    ?: copyUriToTempFile(context, uri, workDir)
                                    ?: throw IllegalStateException(context.getString(R.string.restore_file_not_found))

                            val snapshot = ExternalBackupReader.readExternalSnapshot(stagedFile, workDir)

                            emitProgress(
                                title = title,
                                step = context.getString(R.string.vibra_external_import_step_merging),
                                percent = 65,
                                indeterminate = true,
                            )
                            val summary =
                                database.withTransaction {
                                    ExternalLibraryMerger.merge(
                                        db = database.openHelper.writableDatabase,
                                        snapshot = snapshot,
                                    )
                                }
                            database.refreshInvalidation()

                            val totalSongsTouched = summary.songsAdded + summary.songsUpdated
                            val historyTouched = summary.eventsAdded + summary.playCountsMerged
                            val msg =
                                if (summary.playlistsImported > 0 || historyTouched == 0) {
                                    context.getString(
                                        R.string.vibra_external_import_success,
                                        summary.source.displayName,
                                        summary.songsAdded,
                                        summary.playlistsImported,
                                    )
                                } else {
                                    context.getString(
                                        R.string.vibra_external_import_success_history,
                                        summary.source.displayName,
                                        totalSongsTouched,
                                        historyTouched,
                                    )
                                }
                            _backupEvent.tryEmit(msg)
                            _restoreTerminalEvent.tryEmit(Unit)
                            withContext(Dispatchers.Main) {
                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                onFinished?.invoke(true)
                            }
                        } catch (cancellation: CancellationException) {
                            throw cancellation
                        } catch (e: Exception) {
                            reportException(e)
                            val msg = context.getString(R.string.vibra_external_import_failed)
                            _backupEvent.tryEmit(msg)
                            _restoreTerminalEvent.tryEmit(Unit)
                            withContext(Dispatchers.Main) {
                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                onFinished?.invoke(false)
                            }
                        } finally {
                            _backupRestoreProgress.value = null
                            workDir.deleteRecursively()
                            runCatching { claimedStaged?.dir?.deleteRecursively() }
                        }
                    }
                }
        }

        private suspend fun copyUriToTempFile(
            context: Context,
            uri: Uri,
            workDir: File,
        ): File? {
            val stream = context.applicationContext.contentResolver.openInputStream(uri) ?: return null
            workDir.mkdirs()
            val target = File(workDir, "backup.input")
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            stream.use { input ->
                target.outputStream().buffered().use { out ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read <= 0) break
                        total += read
                        if (total > MAX_IMPORT_FILE_BYTES) {
                            throw IllegalStateException(context.getString(R.string.vibra_external_import_too_large))
                        }
                        out.write(buffer, 0, read)
                    }
                }
            }
            return target
        }

        suspend fun validateBackup(
            context: Context,
            uri: Uri,
        ): BackupValidationResult =
            withContext(Dispatchers.IO) {
                clearStagedBackup()
                cleanupOrphanValidatedDirs(context.cacheDir)
                val validatedDir = File(context.cacheDir, "$VALIDATED_DIR_PREFIX${UUID.randomUUID()}")
                val inspectDir = File(context.cacheDir, "vibra-backup-inspect-${UUID.randomUUID()}")
                var keepValidatedDir = false
                try {
                    val stagedFile =
                        copyUriToTempFile(context, uri, validatedDir)
                            ?: return@withContext BackupValidationResult(
                                isValid = false,
                                availableCategories = emptySet(),
                                errorMessage = context.getString(R.string.restore_file_not_found),
                            )

                    when (val detected = ExternalBackupReader.inspect(stagedFile, inspectDir)) {
                        is DetectedBackup.NativeVibra -> {
                            currentCoroutineContext().ensureActive()
                            stagedValidatedBackup.getAndSet(StagedValidatedBackup(uri, stagedFile, validatedDir))
                                ?.let { old -> runCatching { old.dir.deleteRecursively() } }
                            keepValidatedDir = true
                            BackupValidationResult(
                                isValid = true,
                                availableCategories =
                                    detected.availableCategories
                                        .mapTo(linkedSetOf()) { BackupCategory.valueOf(it.name) },
                                errorMessage = null,
                                nativeManifest = detected.manifest,
                            )
                        }

                        is DetectedBackup.External -> {
                            currentCoroutineContext().ensureActive()
                            stagedValidatedBackup.getAndSet(StagedValidatedBackup(uri, stagedFile, validatedDir))
                                ?.let { old -> runCatching { old.dir.deleteRecursively() } }
                            keepValidatedDir = true
                            BackupValidationResult(
                                isValid = true,
                                availableCategories = setOf(BackupCategory.LIBRARY),
                                errorMessage = null,
                                externalSource = detected.source,
                                externalPreview = detected.preview,
                            )
                        }

                        is DetectedBackup.Invalid -> {
                            val errorMsg =
                                when (detected.reason) {
                                    InvalidBackupReason.FILE_NOT_FOUND -> context.getString(R.string.restore_file_not_found)
                                    InvalidBackupReason.UNSUPPORTED_FORMAT -> context.getString(R.string.restore_invalid_file)
                                    InvalidBackupReason.MISSING_CONTENT -> context.getString(R.string.restore_missing_content)
                                    InvalidBackupReason.TOO_LARGE -> context.getString(R.string.vibra_external_import_too_large)
                                    InvalidBackupReason.CORRUPTED -> context.getString(R.string.restore_corrupted)
                                }
                            BackupValidationResult(
                                isValid = false,
                                availableCategories = emptySet(),
                                errorMessage = errorMsg,
                            )
                        }
                    }
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (e: Exception) {
                    reportException(e)
                    BackupValidationResult(
                        isValid = false,
                        availableCategories = emptySet(),
                        errorMessage = e.message ?: context.getString(R.string.restore_corrupted),
                    )
                } finally {
                    inspectDir.deleteRecursively()
                    if (!keepValidatedDir) {
                        validatedDir.deleteRecursively()
                    }
                }
            }

        private class BoundedInputStream(
            private val delegate: InputStream,
            private val maxBytes: Long,
        ) : InputStream() {
            private var totalRead = 0L

            override fun read(): Int {
                val value = delegate.read()
                if (value != -1) {
                    totalRead++
                    if (totalRead > maxBytes) {
                        throw IOException("Backup entry exceeds size limit")
                    }
                }
                return value
            }

            override fun read(
                b: ByteArray,
                off: Int,
                len: Int,
            ): Int {
                val count = delegate.read(b, off, len)
                if (count > 0) {
                    totalRead += count
                    if (totalRead > maxBytes) {
                        throw IOException("Backup entry exceeds size limit")
                    }
                }
                return count
            }
        }

        companion object {
            const val SETTINGS_FILENAME = "settings.preferences_pb"
            const val SETTINGS_XML_FILENAME = BackupArchiveRepository.SETTINGS_XML_FILENAME
            private const val MAX_IMPORT_FILE_BYTES = 600L * 1024L * 1024L
            private const val VALIDATED_DIR_PREFIX = "vibra-backup-validated-"
            private const val ORPHAN_STAGED_MAX_AGE_MS = 60L * 60L * 1000L
            private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

            val ACCOUNT_PREF_KEYS: Set<String> = BackupArchiveRepository.ACCOUNT_PREFERENCE_KEYS

            // Vibra: normalize leading '/' while rejecting zip-slip, backslashes, or nested paths.
            internal fun normalizeRestoreEntryName(rawName: String): String? {
                if (rawName.contains('\\')) return null
                val normalized = ExternalBackupReader.normalizeZipEntryName(rawName) ?: return null
                if (normalized.contains('/')) return null
                return normalized
            }

            internal fun maxBytesForRestoreEntry(normalizedName: String): Long =
                when (normalizedName) {
                    SETTINGS_XML_FILENAME,
                    SETTINGS_FILENAME,
                    VibraBackupManifest.FILENAME,
                    -> RestoreTransaction.MAX_METADATA_ENTRY_BYTES
                    else -> RestoreTransaction.DEFAULT_MAX_ENTRY_BYTES
                }

            internal fun isWantedRestoreEntry(
                name: String,
                includePreferences: Boolean,
                includeLibrary: Boolean,
            ): Boolean {
                val normalized = normalizeRestoreEntryName(name) ?: return false
                return (includePreferences && (normalized == SETTINGS_XML_FILENAME || normalized == SETTINGS_FILENAME)) ||
                    (
                        includeLibrary && (
                            normalized == InternalDatabase.DB_NAME ||
                                normalized == "${InternalDatabase.DB_NAME}-wal" ||
                                normalized == "${InternalDatabase.DB_NAME}-journal"
                        )
                    )
            }

            internal suspend fun stageRestoreEntriesFromZipFile(
                file: File,
                transaction: RestoreTransaction,
                includePreferences: Boolean,
                includeLibrary: Boolean,
                onEntry: (name: String, percent: Int) -> Unit = { _, _ -> },
            ): Set<String> {
                val staged = LinkedHashSet<String>()
                ZipFile(file).use { zipFile ->
                    val matchingEntries =
                        zipFile
                            .entries()
                            .asSequence()
                            .mapNotNull { entry ->
                                if (entry.isDirectory) return@mapNotNull null
                                val normalizedName = normalizeRestoreEntryName(entry.name) ?: return@mapNotNull null
                                if (
                                    !isWantedRestoreEntry(
                                        name = normalizedName,
                                        includePreferences = includePreferences,
                                        includeLibrary = includeLibrary,
                                    )
                                ) {
                                    return@mapNotNull null
                                }
                                entry to normalizedName
                            }.toList()
                    val total = matchingEntries.size.coerceAtLeast(1)
                    matchingEntries.forEachIndexed { index, (entry, normalizedName) ->
                        currentCoroutineContext().ensureActive()
                        val percent = (((index + 1).toFloat() / total.toFloat()) * 70f).roundToInt().coerceIn(5, 70)
                        onEntry(normalizedName, percent)
                        zipFile.getInputStream(entry).use { entryStream ->
                            transaction.stage(
                                name = normalizedName,
                                input = entryStream,
                                maxBytes = maxBytesForRestoreEntry(normalizedName),
                            )
                        }
                        staged.add(normalizedName)
                    }
                }
                return staged
            }

            internal suspend fun stageRestoreEntriesSinglePass(
                input: InputStream,
                transaction: RestoreTransaction,
                includePreferences: Boolean,
                includeLibrary: Boolean,
                onEntry: (name: String) -> Unit = {},
            ): Set<String> {
                val staged = LinkedHashSet<String>()
                input.zipInputStream().use { zip ->
                    var entry = zip.nextEntry
                    while (entry != null) {
                        val normalizedName = if (entry.isDirectory) null else normalizeRestoreEntryName(entry.name)
                        if (
                            normalizedName != null &&
                            isWantedRestoreEntry(
                                name = normalizedName,
                                includePreferences = includePreferences,
                                includeLibrary = includeLibrary,
                            )
                        ) {
                            currentCoroutineContext().ensureActive()
                            onEntry(normalizedName)
                            transaction.stage(
                                name = normalizedName,
                                input = zip,
                                maxBytes = maxBytesForRestoreEntry(normalizedName),
                            )
                            staged.add(normalizedName)
                        }
                        entry = zip.nextEntry
                    }
                }
                return staged
            }

            // Vibra: serialize queue wipe with QueuePersistenceWriter and seal against late onDestroy() writes.
            internal suspend fun clearPersistedQueueForRestore(filesDir: File) {
                val writer = QueuePersistenceWriter.get(filesDir)
                writer.clearAndSeal()
                if (!writer.flush()) {
                    QueuePersistenceDisk(filesDir).clear()
                }
            }
        }
    }
