/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.utils.reportException
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

internal data class ScheduledBackupFileEntry(
    val documentId: String,
    val displayName: String,
    val lastModified: Long,
)

internal fun scheduledBackupCategories(includeAccount: Boolean): Set<BackupArchiveCategory> =
    buildSet {
        add(BackupArchiveCategory.LIBRARY)
        add(BackupArchiveCategory.SETTINGS)
        add(BackupArchiveCategory.DOWNLOADS)
        if (includeAccount) {
            add(BackupArchiveCategory.ACCOUNT)
        }
    }

internal fun selectBackupsToPrune(
    entries: List<ScheduledBackupFileEntry>,
    appNamePrefix: String,
    maxToKeep: Int,
    excludeDocumentId: String? = null,
): List<ScheduledBackupFileEntry> {
    if (maxToKeep <= ScheduledBackupSettings.UNLIMITED_BACKUPS) return emptyList()
    val pattern = Regex("^${Regex.escape(appNamePrefix)}_\\d{14}\\.backup$")
    val eligible =
        entries
            .filter { entry ->
                entry.documentId != excludeDocumentId && pattern.matches(entry.displayName)
            }.sortedWith(
                compareByDescending<ScheduledBackupFileEntry> { it.displayName }
                    .thenByDescending { it.lastModified },
            )
    val keepCount =
        if (excludeDocumentId != null) {
            (maxToKeep - 1).coerceAtLeast(0)
        } else {
            maxToKeep
        }
    return eligible.drop(keepCount)
}

class ScheduledBackupWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val dependencies =
            EntryPointAccessors.fromApplication(
                applicationContext,
                ScheduledBackupWorkerEntryPoint::class.java,
            )
        val repository = dependencies.repository()
        val settings = repository.getSettings() ?: return Result.success()
        val treeUri = settings.directoryUri
        if (!settings.enabled || treeUri == null) return Result.success()

        if (!hasPersistedTreePermission(treeUri)) {
            repository.recordRunFailure(
                status = ScheduledBackupRunStatus.PERMISSION_REVOKED,
                errorMessage = null,
                epochMs = System.currentTimeMillis(),
            )
            return Result.failure()
        }

        var createdNewDestination: Uri? = null
        var stagedTempFile: File? = null
        // Vibra: drop staged archives left behind by a killed worker (process death skips `finally`).
        withContext(Dispatchers.IO) {
            val cutoff = System.currentTimeMillis() - STALE_TEMP_AGE_MS
            applicationContext.cacheDir
                .listFiles { f -> f.name.startsWith(STAGED_TEMP_PREFIX) && f.lastModified() < cutoff }
                ?.forEach { runCatching { it.delete() } }
        }
        return try {
            val destination = createDestination(settings)
            if (destination.newlyCreated) {
                createdNewDestination = destination.uri
            }
            if (settings.overwriteExisting || !destination.newlyCreated) {
                // Vibra: stage archive in cacheDir before truncating an existing SAF destination so failures preserve the previous backup.
                val tempFile =
                    withContext(Dispatchers.IO) {
                        File.createTempFile(STAGED_TEMP_PREFIX, STAGED_TEMP_SUFFIX, applicationContext.cacheDir)
                    }
                stagedTempFile = tempFile
                dependencies.createBackupUseCase()(
                    uri = Uri.fromFile(tempFile),
                    categories = scheduledBackupCategories(settings.includeAccount),
                )
                currentCoroutineContext().ensureActive()
                copyTempFileToDestination(tempFile, destination.uri)
            } else {
                dependencies.createBackupUseCase()(
                    uri = destination.uri,
                    categories = scheduledBackupCategories(settings.includeAccount),
                )
            }
            createdNewDestination = null
            if (!settings.overwriteExisting && settings.maxBackupsToKeep > ScheduledBackupSettings.UNLIMITED_BACKUPS) {
                runCatching {
                    pruneOldBackups(
                        treeUri = treeUri,
                        maxToKeep = settings.maxBackupsToKeep,
                        excludeDocumentId = runCatching { DocumentsContract.getDocumentId(destination.uri) }.getOrNull(),
                    )
                }.onFailure(::reportException)
            }
            repository.recordRunSuccess(System.currentTimeMillis())
            dependencies.scheduler().appendNext(settings)
            Result.success()
        } catch (cancellation: CancellationException) {
            cleanupPartialDestination(createdNewDestination)
            throw cancellation
        } catch (security: SecurityException) {
            cleanupPartialDestination(createdNewDestination)
            reportException(security)
            repository.recordRunFailure(
                status = ScheduledBackupRunStatus.PERMISSION_REVOKED,
                errorMessage = security.message,
                epochMs = System.currentTimeMillis(),
            )
            Result.failure()
        } catch (exception: Exception) {
            cleanupPartialDestination(createdNewDestination)
            reportException(exception)
            repository.recordRunFailure(
                status = ScheduledBackupRunStatus.FAILED,
                errorMessage = exception.message,
                epochMs = System.currentTimeMillis(),
            )
            if (runAttemptCount < MAX_RETRY_ATTEMPTS) {
                Result.retry()
            } else {
                // Return success after recording failure and appending the next run so WorkManager
                // promotes the APPEND_OR_REPLACE successor from BLOCKED to ENQUEUED.
                dependencies.scheduler().appendNext(settings)
                Result.success()
            }
        } finally {
            // Vibra: always clean up temporary archive file, including on CancellationException.
            runCatching { stagedTempFile?.delete() }
        }
    }

    private suspend fun copyTempFileToDestination(
        tempFile: File,
        destinationUri: Uri,
    ) = withContext(Dispatchers.IO) {
        val output =
            applicationContext.contentResolver.openOutputStream(destinationUri, "wt")
                ?: throw IllegalStateException("Failed to open scheduled backup destination")
        output.buffered().use { out ->
            tempFile.inputStream().buffered().use { input ->
                input.copyTo(out, COPY_BUFFER_SIZE)
            }
            out.flush()
        }
    }

    private fun hasPersistedTreePermission(treeUri: Uri): Boolean =
        applicationContext.contentResolver.persistedUriPermissions.any { permission ->
            permission.uri == treeUri && permission.isReadPermission && permission.isWritePermission
        }

    private suspend fun cleanupPartialDestination(uri: Uri?) {
        if (uri == null) return
        withContext(NonCancellable) {
            runCatching {
                DocumentsContract.deleteDocument(applicationContext.contentResolver, uri)
            }
        }
    }

    private fun pruneOldBackups(
        treeUri: Uri,
        maxToKeep: Int,
        excludeDocumentId: String?,
    ) {
        val childrenUri =
            DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri,
                DocumentsContract.getTreeDocumentId(treeUri),
            )
        val entries = ArrayList<ScheduledBackupFileEntry>()
        applicationContext.contentResolver
            .query(
                childrenUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                ),
                null,
                null,
                null,
            )?.use { cursor ->
                val idColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val modifiedColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                if (idColumn < 0 || nameColumn < 0) return@use
                while (cursor.moveToNext()) {
                    if (cursor.isNull(idColumn) || cursor.isNull(nameColumn)) continue
                    val docId = cursor.getString(idColumn) ?: continue
                    val displayName = cursor.getString(nameColumn) ?: continue
                    val lastModified =
                        if (modifiedColumn >= 0 && !cursor.isNull(modifiedColumn)) {
                            cursor.getLong(modifiedColumn)
                        } else {
                            0L
                        }
                    entries.add(ScheduledBackupFileEntry(docId, displayName, lastModified))
                }
            }
        val toDelete =
            selectBackupsToPrune(
                entries = entries,
                appNamePrefix = applicationContext.getString(R.string.app_name),
                maxToKeep = maxToKeep,
                excludeDocumentId = excludeDocumentId,
            )
        toDelete.forEach { entry ->
            runCatching {
                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, entry.documentId)
                DocumentsContract.deleteDocument(applicationContext.contentResolver, docUri)
            }
        }
    }

    private data class DestinationFile(
        val uri: Uri,
        val newlyCreated: Boolean,
    )

    private fun createDestination(settings: ScheduledBackupSettings): DestinationFile {
        val treeUri = requireNotNull(settings.directoryUri)
        val fileName =
            if (settings.overwriteExisting) {
                "${applicationContext.getString(R.string.app_name)}.backup"
            } else {
                val timestamp = LocalDateTime.now().format(FILE_TIMESTAMP_FORMATTER)
                "${applicationContext.getString(R.string.app_name)}_$timestamp.backup"
            }

        if (settings.overwriteExisting) {
            findChildDocument(treeUri, fileName)?.let { return DestinationFile(it, newlyCreated = false) }
        }

        val parentDocumentUri =
            DocumentsContract.buildDocumentUriUsingTree(
                treeUri,
                DocumentsContract.getTreeDocumentId(treeUri),
            )
        val createdUri =
            DocumentsContract.createDocument(
                applicationContext.contentResolver,
                parentDocumentUri,
                BACKUP_MIME_TYPE,
                fileName,
            ) ?: throw IllegalStateException("Failed to create scheduled backup file")
        return DestinationFile(createdUri, newlyCreated = true)
    }

    private fun findChildDocument(
        treeUri: Uri,
        displayName: String,
    ): Uri? {
        val childrenUri =
            DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri,
                DocumentsContract.getTreeDocumentId(treeUri),
            )
        return applicationContext.contentResolver
            .query(
                childrenUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                ),
                null,
                null,
                null,
            )?.use { cursor ->
                val idColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                if (idColumn < 0 || nameColumn < 0) return@use null
                while (cursor.moveToNext()) {
                    if (cursor.isNull(idColumn) || cursor.isNull(nameColumn)) continue
                    if (cursor.getString(nameColumn) == displayName) {
                        return@use DocumentsContract.buildDocumentUriUsingTree(treeUri, cursor.getString(idColumn))
                    }
                }
                null
            }
    }

    companion object {
        private const val BACKUP_MIME_TYPE = "application/octet-stream"
        private const val MAX_RETRY_ATTEMPTS = 3
        private const val STAGED_TEMP_PREFIX = "vibra_sched_backup_"
        private const val STALE_TEMP_AGE_MS = 60L * 60L * 1000L
        private const val STAGED_TEMP_SUFFIX = ".tmp"
        private const val COPY_BUFFER_SIZE = 64 * 1024
        private val FILE_TIMESTAMP_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface ScheduledBackupWorkerEntryPoint {
    fun repository(): ScheduledBackupRepository

    fun scheduler(): ScheduledBackupScheduler

    fun createBackupUseCase(): CreateBackupUseCase
}
