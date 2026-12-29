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
import app.vibra.backup.VibraBackupManifest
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
import moe.rukamori.archivetune.db.InternalDatabase
import moe.rukamori.archivetune.utils.reportException
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.zip.ZipFile

internal data class ScheduledBackupFileEntry(
    val documentId: String,
    val displayName: String,
    val lastModified: Long,
)

// Vibra: platform-neutral representation of a SAF document for unit-testable staged copy & swap logic.
internal data class ScheduledBackupDocument(
    val documentId: String,
    val displayName: String,
    val lastModified: Long = 0L,
    val supportsRename: Boolean = false,
    val supportsDelete: Boolean = false,
) {
    fun toFileEntry(): ScheduledBackupFileEntry = ScheduledBackupFileEntry(documentId, displayName, lastModified)
}

internal interface ScheduledBackupStorage {
    fun listChildren(): List<ScheduledBackupDocument>

    fun findChildByName(displayName: String): ScheduledBackupDocument? =
        listChildren().firstOrNull { it.displayName == displayName }

    fun createDocument(displayName: String): ScheduledBackupDocument

    fun openOutputStream(documentId: String): OutputStream

    fun openInputStream(documentId: String): InputStream

    fun renameDocument(
        documentId: String,
        newDisplayName: String,
    ): ScheduledBackupDocument?

    fun deleteDocument(documentId: String): Boolean
}

internal data class VerifiedLocalArchive(
    val file: File,
    val sizeBytes: Long,
    val sha256: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VerifiedLocalArchive) return false
        return file == other.file && sizeBytes == other.sizeBytes && sha256.contentEquals(other.sha256)
    }

    override fun hashCode(): Int {
        var result = file.hashCode()
        result = 31 * result + sizeBytes.hashCode()
        result = 31 * result + sha256.contentHashCode()
        return result
    }
}

private const val COPY_BUFFER_SIZE = 64 * 1024
internal const val AUTO_BACKUP_INFIX = "_auto_"
internal const val STAGING_SAF_INFIX = "_staging_"
internal const val PREVIOUS_SAF_INFIX = "_previous_"
internal const val STAGING_SAF_SUFFIX = ".tmp"
private val SQLITE_HEADER = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

internal fun scheduledBackupCategories(includeAccount: Boolean): Set<BackupArchiveCategory> =
    buildSet {
        add(BackupArchiveCategory.LIBRARY)
        add(BackupArchiveCategory.SETTINGS)
        add(BackupArchiveCategory.DOWNLOADS)
        if (includeAccount) {
            add(BackupArchiveCategory.ACCOUNT)
        }
    }

// Vibra: use a distinct `_auto_` infix for dated scheduled backups so they never collide with manual backups.
internal fun scheduledBackupFileName(
    appNamePrefix: String,
    overwriteExisting: Boolean,
    timestamp: String,
): String =
    if (overwriteExisting) {
        "$appNamePrefix.backup"
    } else {
        "$appNamePrefix$AUTO_BACKUP_INFIX$timestamp.backup"
    }

internal fun isStaleSafTempFile(
    displayName: String,
    appNamePrefix: String,
): Boolean {
    val pattern =
        Regex(
            "^${Regex.escape(appNamePrefix)}(?:${Regex.escape(STAGING_SAF_INFIX)}|${Regex.escape(PREVIOUS_SAF_INFIX)})[A-Za-z0-9]+${Regex.escape(STAGING_SAF_SUFFIX)}$",
        )
    return pattern.matches(displayName)
}

// Vibra: restrict retention strictly to scheduler-owned `_auto_` backups tracked in DataStore,
// guaranteeing manual and pre-existing backups in the same folder are never deleted.
internal fun selectBackupsToPrune(
    entries: List<ScheduledBackupFileEntry>,
    appNamePrefix: String,
    maxToKeep: Int,
    managedDocumentIds: Set<String>,
    excludeDocumentId: String? = null,
): List<ScheduledBackupFileEntry> {
    if (maxToKeep <= ScheduledBackupSettings.UNLIMITED_BACKUPS) return emptyList()
    if (managedDocumentIds.isEmpty()) return emptyList()
    val pattern = Regex("^${Regex.escape(appNamePrefix)}${Regex.escape(AUTO_BACKUP_INFIX)}\\d{14}\\.backup$")
    val eligible =
        entries
            .filter { entry ->
                entry.documentId != excludeDocumentId &&
                    entry.documentId in managedDocumentIds &&
                    pattern.matches(entry.displayName)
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

internal fun reconcileManagedIdsAfterPrune(
    managedDocumentIds: Set<String>,
    directoryEntries: List<ScheduledBackupFileEntry>,
    deletedDocumentIds: Set<String>,
    currentDocumentId: String,
): Set<String> {
    val existingIds = directoryEntries.mapTo(HashSet(directoryEntries.size)) { it.documentId }
    // Vibra: only drop missing IDs when the listing includes the newly committed backup,
    // protecting against eventually-consistent cloud SAF providers returning stale listings.
    val base =
        if (currentDocumentId in existingIds) {
            managedDocumentIds.intersect(existingIds)
        } else {
            managedDocumentIds
        }
    return (base - deletedDocumentIds) + currentDocumentId
}

// Vibra: validate local staged archive integrity (ZIP structure, manifest, SQLite header, settings)
// and compute SHA-256 before touching any SAF document.
internal suspend fun verifyLocalBackupArchive(
    file: File,
    expectedCategories: Set<BackupArchiveCategory>,
): VerifiedLocalArchive =
    withContext(Dispatchers.IO) {
        if (!file.isFile || file.length() <= 0L) {
            throw IOException("Staged scheduled backup archive is missing or empty")
        }
        ZipFile(file).use { zip ->
            var entryCount = 0
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                currentCoroutineContext().ensureActive()
                entries.nextElement()
                entryCount++
            }
            if (entryCount == 0) {
                throw IOException("Staged scheduled backup archive contains no entries")
            }

            val manifestEntry =
                zip.getEntry(VibraBackupManifest.FILENAME)
                    ?: throw IOException("Staged scheduled backup archive is missing manifest")
            val manifestText =
                zip.getInputStream(manifestEntry).use { input ->
                    readBoundedUtf8(input, VibraBackupManifest.MAX_BYTES)
                }
            val manifest =
                VibraBackupManifest.decodeOrNull(manifestText)
                    ?: throw IOException("Staged scheduled backup archive has invalid manifest")
            if (!manifest.isVibraApp) {
                throw IOException("Staged scheduled backup archive manifest is not a Vibra backup")
            }

            if (BackupArchiveCategory.LIBRARY in expectedCategories) {
                val dbEntry =
                    zip.getEntry(InternalDatabase.DB_NAME)
                        ?: throw IOException("Staged scheduled backup archive is missing database")
                val header = ByteArray(SQLITE_HEADER.size)
                val read =
                    zip.getInputStream(dbEntry).use { input ->
                        readFullyUpTo(input, header)
                    }
                if (read < SQLITE_HEADER.size || !header.contentEquals(SQLITE_HEADER)) {
                    throw IOException("Staged scheduled backup database does not have a valid SQLite header")
                }
            }

            val expectsPreferences =
                BackupArchiveCategory.SETTINGS in expectedCategories ||
                    BackupArchiveCategory.ACCOUNT in expectedCategories
            if (expectsPreferences) {
                val settingsEntry =
                    zip.getEntry(BackupArchiveRepository.SETTINGS_XML_FILENAME)
                        ?: throw IOException("Staged scheduled backup archive is missing settings")
                val hasContent = zip.getInputStream(settingsEntry).use { input -> input.read() != -1 }
                if (!hasContent) {
                    throw IOException("Staged scheduled backup settings entry is empty")
                }
            }
        }

        val digest = MessageDigest.getInstance("SHA-256")
        var totalBytes = 0L
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(COPY_BUFFER_SIZE)
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
                totalBytes += read
            }
        }
        val expectedLength = file.length()
        if (totalBytes <= 0L || totalBytes != expectedLength) {
            throw IOException("Staged scheduled backup size mismatch during digest verification")
        }
        VerifiedLocalArchive(
            file = file,
            sizeBytes = totalBytes,
            sha256 = digest.digest(),
        )
    }

private fun readBoundedUtf8(
    input: InputStream,
    maxBytes: Long,
): String {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(4096)
    var total = 0L
    while (true) {
        val read = input.read(buffer)
        if (read <= 0) break
        total += read
        if (total > maxBytes) {
            throw IOException("Manifest entry exceeds size limit")
        }
        out.write(buffer, 0, read)
    }
    return out.toString(Charsets.UTF_8.name())
}

private fun readFullyUpTo(
    input: InputStream,
    buffer: ByteArray,
): Int {
    var offset = 0
    while (offset < buffer.size) {
        val read = input.read(buffer, offset, buffer.size - offset)
        if (read <= 0) break
        offset += read
    }
    return offset
}

private suspend fun copyAndVerifyArchive(
    archive: VerifiedLocalArchive,
    storage: ScheduledBackupStorage,
    targetDocumentId: String,
) {
    val buffer = ByteArray(COPY_BUFFER_SIZE)
    storage.openOutputStream(targetDocumentId).buffered().use { out ->
        archive.file.inputStream().buffered().use { input ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read <= 0) break
                out.write(buffer, 0, read)
            }
        }
        out.flush()
    }

    val digest = MessageDigest.getInstance("SHA-256")
    var actualBytes = 0L
    storage.openInputStream(targetDocumentId).buffered().use { input ->
        while (true) {
            currentCoroutineContext().ensureActive()
            val read = input.read(buffer)
            if (read <= 0) break
            digest.update(buffer, 0, read)
            actualBytes += read
        }
    }
    if (actualBytes != archive.sizeBytes || !digest.digest().contentEquals(archive.sha256)) {
        throw IOException(
            "Scheduled backup verification failed (expected ${archive.sizeBytes} bytes, got $actualBytes bytes)",
        )
    }
}

// Vibra: stage-copy + SHA-256 verify on SAF before replacing any destination.
// Uses a 3-phase reversible rename swap when the SAF provider supports FLAG_SUPPORTS_RENAME,
// and falls back to verified in-place overwrite while preserving the verified SAF staging copy on error.
internal suspend fun commitVerifiedArchiveToStorage(
    archive: VerifiedLocalArchive,
    storage: ScheduledBackupStorage,
    appNamePrefix: String,
    overwriteExisting: Boolean,
    timestamp: String,
    stagingToken: String = UUID.randomUUID().toString().replace("-", "").take(12),
): ScheduledBackupDocument =
    withContext(Dispatchers.IO) {
        val targetName = scheduledBackupFileName(appNamePrefix, overwriteExisting, timestamp)
        val stagingName = "$appNamePrefix$STAGING_SAF_INFIX$stagingToken$STAGING_SAF_SUFFIX"
        val previousName = "$appNamePrefix$PREVIOUS_SAF_INFIX$stagingToken$STAGING_SAF_SUFFIX"

        val existingTarget = if (overwriteExisting) storage.findChildByName(targetName) else null

        // Step 1: write and SHA-256 verify a sibling staging file in the target SAF directory.
        // Any failure here leaves an existing target backup completely untouched.
        val stagingDoc = storage.createDocument(stagingName)
        try {
            copyAndVerifyArchive(archive, storage, stagingDoc.documentId)
        } catch (t: Throwable) {
            withContext(NonCancellable) {
                runCatching { storage.deleteDocument(stagingDoc.documentId) }
            }
            throw t
        }

        if (existingTarget == null) {
            // Fresh file (first overwrite backup or dated `_auto_` backup): promote via rename when supported.
            if (stagingDoc.supportsRename) {
                val renamed =
                    try {
                        storage.renameDocument(stagingDoc.documentId, targetName)
                    } catch (t: Throwable) {
                        withContext(NonCancellable) {
                            runCatching { storage.deleteDocument(stagingDoc.documentId) }
                        }
                        throw t
                    }
                if (renamed != null) {
                    if (renamed.displayName == targetName) {
                        return@withContext renamed
                    }
                    withContext(NonCancellable) {
                        runCatching { storage.deleteDocument(renamed.documentId) }
                    }
                    throw IOException(
                        "SAF provider renamed staged backup to unexpected name: ${renamed.displayName}",
                    )
                }
            }

            // Documented fallback when SAF provider does not support FLAG_SUPPORTS_RENAME (or rename returned null):
            // create the target document directly, copy + verify it, then delete the staging file.
            val directDoc =
                try {
                    storage.createDocument(targetName)
                } catch (t: Throwable) {
                    withContext(NonCancellable) {
                        runCatching { storage.deleteDocument(stagingDoc.documentId) }
                    }
                    throw t
                }
            try {
                copyAndVerifyArchive(archive, storage, directDoc.documentId)
            } catch (t: Throwable) {
                withContext(NonCancellable) {
                    runCatching { storage.deleteDocument(directDoc.documentId) }
                    runCatching { storage.deleteDocument(stagingDoc.documentId) }
                }
                throw t
            }
            withContext(NonCancellable) {
                runCatching { storage.deleteDocument(stagingDoc.documentId) }
            }
            return@withContext directDoc
        }

        // Existing target in overwrite mode: prefer 3-phase reversible swap (old -> .prev, staging -> target, delete .prev).
        try {
            currentCoroutineContext().ensureActive()
        } catch (cancellation: CancellationException) {
            withContext(NonCancellable) {
                runCatching { storage.deleteDocument(stagingDoc.documentId) }
            }
            throw cancellation
        }

        if (existingTarget.supportsRename && existingTarget.supportsDelete && stagingDoc.supportsRename) {
            val previousDoc =
                try {
                    storage.renameDocument(existingTarget.documentId, previousName)
                } catch (t: Throwable) {
                    withContext(NonCancellable) {
                        runCatching { storage.deleteDocument(stagingDoc.documentId) }
                    }
                    throw t
                }
            if (previousDoc != null) {
                var promotedDoc: ScheduledBackupDocument? = null
                var phase2Error: Throwable? = null
                withContext(NonCancellable) {
                    try {
                        val candidate = storage.renameDocument(stagingDoc.documentId, targetName)
                        if (candidate != null && candidate.displayName == targetName) {
                            promotedDoc = candidate
                        } else {
                            val stagingIdToClean = candidate?.documentId ?: stagingDoc.documentId
                            phase2Error =
                                IOException("SAF provider failed to promote staged backup to $targetName")
                            val restored =
                                runCatching {
                                    storage.renameDocument(previousDoc.documentId, targetName)
                                }.getOrNull()
                            if (restored != null && restored.displayName == targetName) {
                                runCatching { storage.deleteDocument(stagingIdToClean) }
                            }
                        }
                    } catch (t: Throwable) {
                        phase2Error = t
                        val restored =
                            runCatching {
                                storage.renameDocument(previousDoc.documentId, targetName)
                            }.getOrNull()
                        if (restored != null && restored.displayName == targetName) {
                            runCatching { storage.deleteDocument(stagingDoc.documentId) }
                        }
                    }
                }

                phase2Error?.let { throw it }
                val committed = requireNotNull(promotedDoc)
                withContext(NonCancellable) {
                    runCatching { storage.deleteDocument(previousDoc.documentId) }
                }
                return@withContext committed
            }
        }

        // Documented fallback for SAF providers without FLAG_SUPPORTS_RENAME (or where rename refused):
        // Android SAF has no atomic rename-over-existing; because `stagingDoc` is already durably written
        // and SHA-256 verified in the same folder, we keep `stagingDoc` alive until in-place overwrite
        // of `existingTarget` passes SHA-256 verification. If the in-place copy fails mid-write, `stagingDoc`
        // is intentionally preserved so the user never ends up with zero valid backups.
        try {
            currentCoroutineContext().ensureActive()
        } catch (cancellation: CancellationException) {
            withContext(NonCancellable) {
                runCatching { storage.deleteDocument(stagingDoc.documentId) }
            }
            throw cancellation
        }

        copyAndVerifyArchive(archive, storage, existingTarget.documentId)
        withContext(NonCancellable) {
            runCatching { storage.deleteDocument(stagingDoc.documentId) }
        }
        existingTarget
    }

// Vibra: clean up leftover SAF staging/previous temp files only after a successful commit
// so recovery copies from an interrupted swap are never deleted prematurely.
internal fun cleanupStaleSafTempFiles(
    storage: ScheduledBackupStorage,
    appNamePrefix: String,
    excludeDocumentId: String? = null,
) {
    storage.listChildren().forEach { entry ->
        if (entry.documentId != excludeDocumentId && isStaleSafTempFile(entry.displayName, appNamePrefix)) {
            runCatching { storage.deleteDocument(entry.documentId) }
        }
    }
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

        var stagedTempFile: File? = null
        // Vibra: drop staged archives left behind by a killed worker (process death skips `finally`).
        withContext(Dispatchers.IO) {
            val cutoff = System.currentTimeMillis() - STALE_TEMP_AGE_MS
            applicationContext.cacheDir
                .listFiles { f -> f.name.startsWith(STAGED_TEMP_PREFIX) && f.lastModified() < cutoff }
                ?.forEach { runCatching { it.delete() } }
        }
        return try {
            val categories = scheduledBackupCategories(settings.includeAccount)
            // Vibra: always stage and verify locally in cacheDir before writing to SAF.
            val tempFile =
                withContext(Dispatchers.IO) {
                    File.createTempFile(STAGED_TEMP_PREFIX, STAGED_TEMP_SUFFIX, applicationContext.cacheDir)
                }
            stagedTempFile = tempFile
            dependencies.createBackupUseCase()(
                uri = Uri.fromFile(tempFile),
                categories = categories,
            )
            currentCoroutineContext().ensureActive()
            val verifiedArchive = verifyLocalBackupArchive(tempFile, categories)
            currentCoroutineContext().ensureActive()

            val appName = applicationContext.getString(R.string.app_name)
            val storage = SafScheduledBackupStorage(applicationContext, treeUri)
            val timestamp = LocalDateTime.now().format(FILE_TIMESTAMP_FORMATTER)
            val committed =
                commitVerifiedArchiveToStorage(
                    archive = verifiedArchive,
                    storage = storage,
                    appNamePrefix = appName,
                    overwriteExisting = settings.overwriteExisting,
                    timestamp = timestamp,
                )

            // Vibra: only remove leftover SAF staging/previous temp files after the new backup is committed & verified.
            withContext(Dispatchers.IO) {
                runCatching {
                    cleanupStaleSafTempFiles(
                        storage = storage,
                        appNamePrefix = appName,
                        excludeDocumentId = committed.documentId,
                    )
                }.onFailure(::reportException)
            }

            if (!settings.overwriteExisting) {
                withContext(NonCancellable) {
                    repository.recordManagedBackupDocumentId(committed.documentId)
                }
                if (settings.maxBackupsToKeep > ScheduledBackupSettings.UNLIMITED_BACKUPS) {
                    runCatching {
                        pruneOldBackups(
                            storage = storage,
                            repository = repository,
                            appNamePrefix = appName,
                            maxToKeep = settings.maxBackupsToKeep,
                            currentDocumentId = committed.documentId,
                        )
                    }.onFailure(::reportException)
                }
            }
            repository.recordRunSuccess(System.currentTimeMillis())
            dependencies.scheduler().appendNext(settings)
            Result.success()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (security: SecurityException) {
            reportException(security)
            repository.recordRunFailure(
                status = ScheduledBackupRunStatus.PERMISSION_REVOKED,
                errorMessage = security.message,
                epochMs = System.currentTimeMillis(),
            )
            Result.failure()
        } catch (exception: Exception) {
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

    private fun hasPersistedTreePermission(treeUri: Uri): Boolean =
        applicationContext.contentResolver.persistedUriPermissions.any { permission ->
            permission.uri == treeUri && permission.isReadPermission && permission.isWritePermission
        }

    private suspend fun pruneOldBackups(
        storage: ScheduledBackupStorage,
        repository: ScheduledBackupRepository,
        appNamePrefix: String,
        maxToKeep: Int,
        currentDocumentId: String,
    ) {
        val entries = withContext(Dispatchers.IO) { storage.listChildren().map(ScheduledBackupDocument::toFileEntry) }
        val managedDocumentIds = repository.getManagedBackupDocumentIds()
        val toDelete =
            selectBackupsToPrune(
                entries = entries,
                appNamePrefix = appNamePrefix,
                maxToKeep = maxToKeep,
                managedDocumentIds = managedDocumentIds,
                excludeDocumentId = currentDocumentId,
            )
        val deletedIds = HashSet<String>(toDelete.size)
        withContext(Dispatchers.IO) {
            toDelete.forEach { entry ->
                val deleted = runCatching { storage.deleteDocument(entry.documentId) }.getOrDefault(false)
                if (deleted) {
                    deletedIds.add(entry.documentId)
                }
            }
        }
        val retainedIds =
            reconcileManagedIdsAfterPrune(
                managedDocumentIds = managedDocumentIds,
                directoryEntries = entries,
                deletedDocumentIds = deletedIds,
                currentDocumentId = currentDocumentId,
            )
        repository.reconcileManagedBackupDocumentIds(retainedIds)
    }

    private class SafScheduledBackupStorage(
        private val context: Context,
        private val treeUri: Uri,
    ) : ScheduledBackupStorage {
        private val treeDocumentId: String = DocumentsContract.getTreeDocumentId(treeUri)
        private val parentDocumentUri: Uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocumentId)
        private val childrenUri: Uri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocumentId)

        private fun documentUri(documentId: String): Uri =
            DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)

        override fun listChildren(): List<ScheduledBackupDocument> {
            val entries = ArrayList<ScheduledBackupDocument>()
            context.contentResolver
                .query(
                    childrenUri,
                    DOCUMENT_PROJECTION,
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    val idColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val modifiedColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                    val flagsColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_FLAGS)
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
                        val flags =
                            if (flagsColumn >= 0 && !cursor.isNull(flagsColumn)) {
                                cursor.getInt(flagsColumn)
                            } else {
                                0
                            }
                        entries.add(
                            ScheduledBackupDocument(
                                documentId = docId,
                                displayName = displayName,
                                lastModified = lastModified,
                                supportsRename = (flags and DocumentsContract.Document.FLAG_SUPPORTS_RENAME) != 0,
                                supportsDelete = (flags and DocumentsContract.Document.FLAG_SUPPORTS_DELETE) != 0,
                            ),
                        )
                    }
                }
            return entries
        }

        override fun createDocument(displayName: String): ScheduledBackupDocument {
            val createdUri =
                DocumentsContract.createDocument(
                    context.contentResolver,
                    parentDocumentUri,
                    BACKUP_MIME_TYPE,
                    displayName,
                ) ?: throw IOException("Failed to create scheduled backup file: $displayName")
            return queryDocument(createdUri, fallbackDisplayName = displayName)
        }

        override fun openOutputStream(documentId: String): OutputStream =
            context.contentResolver.openOutputStream(documentUri(documentId), "wt")
                ?: throw IOException("Failed to open scheduled backup destination for writing")

        override fun openInputStream(documentId: String): InputStream =
            context.contentResolver.openInputStream(documentUri(documentId))
                ?: throw IOException("Failed to open scheduled backup destination for verification")

        override fun renameDocument(
            documentId: String,
            newDisplayName: String,
        ): ScheduledBackupDocument? =
            try {
                val renamedUri =
                    DocumentsContract.renameDocument(
                        context.contentResolver,
                        documentUri(documentId),
                        newDisplayName,
                    ) ?: return null
                queryDocument(renamedUri, fallbackDisplayName = newDisplayName)
            } catch (security: SecurityException) {
                throw security
            } catch (_: Exception) {
                null
            }

        override fun deleteDocument(documentId: String): Boolean =
            try {
                DocumentsContract.deleteDocument(context.contentResolver, documentUri(documentId))
            } catch (security: SecurityException) {
                throw security
            } catch (_: Exception) {
                false
            }

        private fun queryDocument(
            uri: Uri,
            fallbackDisplayName: String,
        ): ScheduledBackupDocument {
            val fallbackId = DocumentsContract.getDocumentId(uri)
            return try {
                context.contentResolver
                    .query(
                        uri,
                        DOCUMENT_PROJECTION,
                        null,
                        null,
                        null,
                    )?.use { cursor ->
                        if (!cursor.moveToFirst()) return@use null
                        val idColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                        val nameColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                        val modifiedColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                        val flagsColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_FLAGS)
                        val docId =
                            if (idColumn >= 0 && !cursor.isNull(idColumn)) {
                                cursor.getString(idColumn) ?: fallbackId
                            } else {
                                fallbackId
                            }
                        val displayName =
                            if (nameColumn >= 0 && !cursor.isNull(nameColumn)) {
                                cursor.getString(nameColumn) ?: fallbackDisplayName
                            } else {
                                fallbackDisplayName
                            }
                        val lastModified =
                            if (modifiedColumn >= 0 && !cursor.isNull(modifiedColumn)) {
                                cursor.getLong(modifiedColumn)
                            } else {
                                0L
                            }
                        val flags =
                            if (flagsColumn >= 0 && !cursor.isNull(flagsColumn)) {
                                cursor.getInt(flagsColumn)
                            } else {
                                0
                            }
                        ScheduledBackupDocument(
                            documentId = docId,
                            displayName = displayName,
                            lastModified = lastModified,
                            supportsRename = (flags and DocumentsContract.Document.FLAG_SUPPORTS_RENAME) != 0,
                            supportsDelete = (flags and DocumentsContract.Document.FLAG_SUPPORTS_DELETE) != 0,
                        )
                    }
            } catch (security: SecurityException) {
                throw security
            } catch (_: Exception) {
                null
            } ?: ScheduledBackupDocument(
                documentId = fallbackId,
                displayName = fallbackDisplayName,
            )
        }
    }

    companion object {
        private const val BACKUP_MIME_TYPE = "application/octet-stream"
        private const val MAX_RETRY_ATTEMPTS = 3
        private const val STAGED_TEMP_PREFIX = "vibra_sched_backup_"
        private const val STALE_TEMP_AGE_MS = 60L * 60L * 1000L
        private const val STAGED_TEMP_SUFFIX = ".tmp"
        private val FILE_TIMESTAMP_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
        private val DOCUMENT_PROJECTION =
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                DocumentsContract.Document.COLUMN_FLAGS,
            )
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface ScheduledBackupWorkerEntryPoint {
    fun repository(): ScheduledBackupRepository

    fun scheduler(): ScheduledBackupScheduler

    fun createBackupUseCase(): CreateBackupUseCase
}
