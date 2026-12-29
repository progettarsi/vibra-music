/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.backup

import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import moe.rukamori.archivetune.constants.RedownloadOnRestoreKey
import moe.rukamori.archivetune.utils.dataStore
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ScheduledBackupRepository
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) {
        private val updateMutex = Mutex()

        fun observeSettings(): Flow<ScheduledBackupSettings?> =
            context.dataStore.data.map { preferences ->
                if (!preferences.hasScheduledBackupConfiguration()) return@map null
                preferences.toScheduledBackupSettings()
            }

        suspend fun getSettings(): ScheduledBackupSettings? =
            context.dataStore.data.first().let { preferences ->
                if (preferences.hasScheduledBackupConfiguration()) preferences.toScheduledBackupSettings() else null
            }

        suspend fun updateEnabled(enabled: Boolean): ScheduledBackupSettings =
            updateMutex.withLock {
                context.dataStore
                    .edit { preferences ->
                        preferences[ENABLED_KEY] = enabled
                    }.toScheduledBackupSettings()
            }

        suspend fun updateFrequency(frequency: ScheduledBackupFrequency): ScheduledBackupSettings =
            updateMutex.withLock {
                context.dataStore
                    .edit { preferences ->
                        preferences[FREQUENCY_KEY] = frequency.name
                    }.toScheduledBackupSettings()
            }

        suspend fun updateCustomDate(epochDay: Long): ScheduledBackupSettings =
            updateMutex.withLock {
                require(epochDay >= LocalDate.now().toEpochDay()) { "Backup date cannot be in the past" }
                context.dataStore
                    .edit { preferences ->
                        preferences[FREQUENCY_KEY] = ScheduledBackupFrequency.CUSTOM.name
                        preferences[CUSTOM_DATE_KEY] = epochDay
                    }.toScheduledBackupSettings()
            }

        suspend fun updateOverwrite(overwriteExisting: Boolean): ScheduledBackupSettings =
            updateMutex.withLock {
                context.dataStore
                    .edit { preferences ->
                        preferences[OVERWRITE_KEY] = overwriteExisting
                    }.toScheduledBackupSettings()
            }

        suspend fun updateIncludeAccount(includeAccount: Boolean): ScheduledBackupSettings =
            updateMutex.withLock {
                context.dataStore
                    .edit { preferences ->
                        preferences[INCLUDE_ACCOUNT_KEY] = includeAccount
                    }.toScheduledBackupSettings()
            }

        suspend fun updateMaxBackupsToKeep(maxBackupsToKeep: Int): ScheduledBackupSettings =
            updateMutex.withLock {
                val sanitized = maxBackupsToKeep.coerceAtLeast(ScheduledBackupSettings.UNLIMITED_BACKUPS)
                context.dataStore
                    .edit { preferences ->
                        preferences[MAX_BACKUPS_TO_KEEP_KEY] = sanitized
                    }.toScheduledBackupSettings()
            }

        // Vibra: track document IDs created by this scheduler so retention never touches manual or foreign backups.
        suspend fun getManagedBackupDocumentIds(): Set<String> =
            context.dataStore.data.first()[MANAGED_DOCUMENT_IDS_KEY].orEmpty()

        suspend fun recordManagedBackupDocumentId(documentId: String) {
            if (documentId.isBlank()) return
            updateMutex.withLock {
                context.dataStore.edit { preferences ->
                    val current = preferences[MANAGED_DOCUMENT_IDS_KEY].orEmpty()
                    preferences[MANAGED_DOCUMENT_IDS_KEY] = current + documentId
                }
            }
        }

        suspend fun reconcileManagedBackupDocumentIds(retainedDocumentIds: Set<String>) {
            updateMutex.withLock {
                context.dataStore.edit { preferences ->
                    if (retainedDocumentIds.isEmpty()) {
                        preferences.remove(MANAGED_DOCUMENT_IDS_KEY)
                    } else {
                        preferences[MANAGED_DOCUMENT_IDS_KEY] = retainedDocumentIds
                    }
                }
            }
        }

        suspend fun recordRunSuccess(epochMs: Long) {
            updateMutex.withLock {
                context.dataStore.edit { preferences ->
                    preferences[LAST_RUN_EPOCH_MS_KEY] = epochMs
                    preferences[LAST_RUN_STATUS_KEY] = ScheduledBackupRunStatus.SUCCESS.name
                    preferences.remove(LAST_ERROR_KEY)
                }
            }
        }

        suspend fun recordRunFailure(
            status: ScheduledBackupRunStatus,
            errorMessage: String?,
            epochMs: Long,
        ) {
            updateMutex.withLock {
                context.dataStore.edit { preferences ->
                    preferences[LAST_RUN_EPOCH_MS_KEY] = epochMs
                    preferences[LAST_RUN_STATUS_KEY] = status.name
                    val trimmed = errorMessage?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_ERROR_MESSAGE_LENGTH)
                    if (trimmed != null) {
                        preferences[LAST_ERROR_KEY] = trimmed
                    } else {
                        preferences.remove(LAST_ERROR_KEY)
                    }
                }
            }
        }

        suspend fun updateDirectory(uri: Uri): ScheduledBackupSettings =
            updateMutex.withLock {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
                val directoryName = resolveDirectoryName(uri)
                val targetUriString = uri.toString()
                context.dataStore
                    .edit { preferences ->
                        // Vibra: reset tracked scheduler backups when switching to a different folder, preserving them on permission re-grant for the same folder.
                        if (preferences[DIRECTORY_URI_KEY] != targetUriString) {
                            preferences.remove(MANAGED_DOCUMENT_IDS_KEY)
                        }
                        preferences[DIRECTORY_URI_KEY] = targetUriString
                        preferences[DIRECTORY_NAME_KEY] = directoryName
                        if (preferences[LAST_RUN_STATUS_KEY] == ScheduledBackupRunStatus.PERMISSION_REVOKED.name) {
                            preferences.remove(LAST_RUN_STATUS_KEY)
                            preferences.remove(LAST_ERROR_KEY)
                        }
                    }.toScheduledBackupSettings()
            }

        private fun resolveDirectoryName(uri: Uri): String {
            val documentId = DocumentsContract.getTreeDocumentId(uri)
            val documentUri = DocumentsContract.buildDocumentUriUsingTree(uri, documentId)
            return context.contentResolver
                .query(
                    documentUri,
                    arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                    null,
                    null,
                    null,
                )?.use { cursor -> cursor.readDisplayName() }
                ?.takeIf(String::isNotBlank)
                ?: documentId.substringAfterLast(':').ifBlank { documentId }
        }

        private fun Cursor.readDisplayName(): String? =
            if (moveToFirst()) {
                getString(getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME))
            } else {
                null
            }

        companion object {
            private const val MAX_ERROR_MESSAGE_LENGTH = 200

            private val ENABLED_KEY = booleanPreferencesKey("scheduledBackupEnabled")
            private val FREQUENCY_KEY = stringPreferencesKey("scheduledBackupFrequency")
            private val CUSTOM_DATE_KEY = longPreferencesKey("scheduledBackupCustomDateEpochDay")
            private val DIRECTORY_URI_KEY = stringPreferencesKey("scheduledBackupDirectoryUri")
            private val DIRECTORY_NAME_KEY = stringPreferencesKey("scheduledBackupDirectoryName")
            private val OVERWRITE_KEY = booleanPreferencesKey("scheduledBackupOverwriteExisting")
            private val INCLUDE_ACCOUNT_KEY = booleanPreferencesKey("scheduledBackupIncludeAccount")
            private val MAX_BACKUPS_TO_KEEP_KEY = intPreferencesKey("scheduledBackupMaxBackupsToKeep")
            private val LAST_RUN_EPOCH_MS_KEY = longPreferencesKey("scheduledBackupLastRunEpochMs")
            private val LAST_RUN_STATUS_KEY = stringPreferencesKey("scheduledBackupLastRunStatus")
            private val LAST_ERROR_KEY = stringPreferencesKey("scheduledBackupLastError")
            private val MANAGED_DOCUMENT_IDS_KEY = stringSetPreferencesKey("scheduledBackupManagedDocumentIds")

            val NON_PORTABLE_PREFERENCE_KEYS: Set<String> =
                setOf(
                    ENABLED_KEY.name,
                    DIRECTORY_URI_KEY.name,
                    DIRECTORY_NAME_KEY.name,
                    LAST_RUN_EPOCH_MS_KEY.name,
                    LAST_RUN_STATUS_KEY.name,
                    LAST_ERROR_KEY.name,
                    MANAGED_DOCUMENT_IDS_KEY.name,
                    RedownloadOnRestoreKey.name,
                )

            private fun androidx.datastore.preferences.core.Preferences.hasScheduledBackupConfiguration(): Boolean =
                contains(ENABLED_KEY) ||
                    contains(FREQUENCY_KEY) ||
                    contains(DIRECTORY_URI_KEY) ||
                    contains(OVERWRITE_KEY) ||
                    contains(INCLUDE_ACCOUNT_KEY) ||
                    contains(MAX_BACKUPS_TO_KEEP_KEY) ||
                    contains(LAST_RUN_STATUS_KEY)

            private fun androidx.datastore.preferences.core.Preferences.toScheduledBackupSettings(): ScheduledBackupSettings =
                ScheduledBackupSettings(
                    enabled = this[ENABLED_KEY] ?: false,
                    frequency =
                        this[FREQUENCY_KEY]
                            ?.let { stored -> ScheduledBackupFrequency.entries.firstOrNull { it.name == stored } }
                            ?: ScheduledBackupFrequency.WEEKLY,
                    customDateEpochDay = this[CUSTOM_DATE_KEY],
                    directoryUri = this[DIRECTORY_URI_KEY]?.let(Uri::parse),
                    directoryName = this[DIRECTORY_NAME_KEY],
                    overwriteExisting = this[OVERWRITE_KEY] ?: false,
                    includeAccount = this[INCLUDE_ACCOUNT_KEY] ?: false,
                    maxBackupsToKeep =
                        this[MAX_BACKUPS_TO_KEEP_KEY]
                            ?.coerceAtLeast(ScheduledBackupSettings.UNLIMITED_BACKUPS)
                            ?: ScheduledBackupSettings.DEFAULT_MAX_BACKUPS_TO_KEEP,
                    lastRunEpochMs = this[LAST_RUN_EPOCH_MS_KEY],
                    lastRunStatus =
                        this[LAST_RUN_STATUS_KEY]
                            ?.let { stored -> ScheduledBackupRunStatus.entries.firstOrNull { it.name == stored } },
                    lastErrorMessage = this[LAST_ERROR_KEY],
                )
        }
    }
