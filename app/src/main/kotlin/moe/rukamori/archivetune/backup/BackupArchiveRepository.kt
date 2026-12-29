/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.backup

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.datastore.preferences.core.Preferences
import app.vibra.backup.VibraBackupManifest
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.BuildConfig
import moe.rukamori.archivetune.db.InternalDatabase
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.extensions.zipOutputStream
import moe.rukamori.archivetune.utils.dataStore
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.time.Instant
import java.util.UUID
import java.util.zip.ZipEntry
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

enum class BackupArchiveStep {
    EXPORT_SETTINGS,
    CHECKPOINT_DATABASE,
    COPY_DATABASE_FILE,
}

data class BackupArchiveProgress(
    val step: BackupArchiveStep,
    val fileName: String? = null,
    val percent: Int,
    val indeterminate: Boolean,
)

@Singleton
class BackupArchiveRepository
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val database: MusicDatabase,
        private val operationCoordinator: BackupOperationCoordinator,
    ) {
        suspend fun createBackup(
            uri: Uri,
            categories: Set<BackupArchiveCategory>,
            onProgress: (BackupArchiveProgress) -> Unit = {},
        ) = withContext(Dispatchers.IO) {
            operationCoordinator.withLock {
                require(categories.isNotEmpty()) { "At least one backup category is required" }

                val includeSettings = BackupArchiveCategory.SETTINGS in categories
                val includeAccount = BackupArchiveCategory.ACCOUNT in categories
                val includeLibrary = BackupArchiveCategory.LIBRARY in categories
                val includePreferences = includeSettings || includeAccount
                require(includeLibrary || includePreferences) {
                    "At least one exportable backup category (library, settings, or account) is required"
                }
                val dbFile = context.getDatabasePath(InternalDatabase.DB_NAME)
                val totalUnits = (if (includePreferences) 1 else 0) + (if (includeLibrary) 2 else 0)
                val unitSpan = 100f / totalUnits.coerceAtLeast(1)
                var completedUnits = 0
                var lastProgress: BackupArchiveProgress? = null

                fun emit(
                    step: BackupArchiveStep,
                    fileName: String? = null,
                    unitFraction: Float = 0f,
                    indeterminate: Boolean = false,
                ) {
                    val progress =
                        BackupArchiveProgress(
                            step = step,
                            fileName = fileName,
                            percent =
                                ((completedUnits + unitFraction.coerceIn(0f, 1f)) * unitSpan)
                                    .roundToInt()
                                    .coerceIn(0, 100),
                            indeterminate = indeterminate,
                        )
                    if (progress != lastProgress) {
                        lastProgress = progress
                        onProgress(progress)
                    }
                }

                val snapshotWorkDir = File(context.cacheDir, "vibra-backup-snapshot-${UUID.randomUUID()}")
                try {
                    // Vibra: allow file:// URIs directly so ScheduledBackupWorker can safely stage to cacheDir before overwriting SAF targets.
                    val output =
                        if (uri.scheme == ContentResolver.SCHEME_FILE) {
                            val filePath = uri.path ?: throw IllegalStateException("Invalid file backup destination")
                            FileOutputStream(File(filePath))
                        } else {
                            context.contentResolver.openOutputStream(uri, "wt")
                                ?: throw IllegalStateException("Failed to open backup destination")
                        }
                    output.buffered().zipOutputStream().use { zipStream ->
                        val manifest =
                            VibraBackupManifest(
                                appVersion = BuildConfig.VERSION_NAME,
                                dbVersion = InternalDatabase.SCHEMA_VERSION,
                                exportedAt = Instant.now().toString(),
                                sections = categories.map { it.name.lowercase() }.sorted(),
                            )
                        zipStream.putNextEntry(ZipEntry(VibraBackupManifest.FILENAME))
                        zipStream.write(manifest.encodeToJson().toByteArray(Charsets.UTF_8))
                        zipStream.closeEntry()

                        if (includePreferences) {
                            emit(BackupArchiveStep.EXPORT_SETTINGS, indeterminate = true)
                            zipStream.putNextEntry(ZipEntry(SETTINGS_XML_FILENAME))
                            writeSettingsToXml(
                                outputStream = zipStream,
                                includeSettings = includeSettings,
                                includeAccount = includeAccount,
                            )
                            zipStream.closeEntry()
                            completedUnits++
                        }

                        if (includeLibrary) {
                            emit(BackupArchiveStep.CHECKPOINT_DATABASE, indeterminate = true)
                            database.awaitIdle()
                            database.checkpoint()

                            // Vibra: prefer a clean single-file SQLite snapshot (no -wal sidecar) so the
                            // archive stays self-contained for both Vibra (mobile/desktop) and external readers.
                            val cleanSnapshot = createCleanDatabaseSnapshot(snapshotWorkDir)
                            completedUnits++

                            val buffer = ByteArray(BUFFER_SIZE)
                            if (cleanSnapshot != null) {
                                copyFileToZip(
                                    zipStream = zipStream,
                                    entryName = InternalDatabase.DB_NAME,
                                    file = cleanSnapshot,
                                    buffer = buffer,
                                    onFraction = { fraction ->
                                        emit(
                                            step = BackupArchiveStep.COPY_DATABASE_FILE,
                                            fileName = InternalDatabase.DB_NAME,
                                            unitFraction = fraction,
                                        )
                                    },
                                )
                                completedUnits++
                            } else {
                                val connection = database.openHelper.writableDatabase
                                connection.beginTransactionNonExclusive()
                                try {
                                    val filesToCopy =
                                        listOf(dbFile, dbFile.resolveSibling("${InternalDatabase.DB_NAME}-wal"))
                                            .filter { it.exists() && (it == dbFile || it.length() > 0L) }
                                    val totalBytes = filesToCopy.sumOf { it.length() }.coerceAtLeast(1L)
                                    var totalCopied = 0L
                                    filesToCopy.forEach { file ->
                                        emit(BackupArchiveStep.COPY_DATABASE_FILE, file.name)
                                        zipStream.putNextEntry(ZipEntry(file.name))
                                        FileInputStream(file).use { input ->
                                            while (true) {
                                                currentCoroutineContext().ensureActive()
                                                val read = input.read(buffer)
                                                if (read <= 0) break
                                                zipStream.write(buffer, 0, read)
                                                totalCopied += read
                                                emit(
                                                    step = BackupArchiveStep.COPY_DATABASE_FILE,
                                                    fileName = file.name,
                                                    unitFraction = totalCopied.toFloat() / totalBytes.toFloat(),
                                                )
                                            }
                                        }
                                        zipStream.closeEntry()
                                    }
                                    completedUnits++
                                } finally {
                                    connection.endTransaction()
                                }
                            }
                        }
                    }
                } finally {
                    snapshotWorkDir.deleteRecursively()
                }
            }
        }

        private fun createCleanDatabaseSnapshot(workDir: File): File? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
            if (!workDir.mkdirs() && !workDir.isDirectory) return null
            val target = File(workDir, InternalDatabase.DB_NAME)
            if (target.exists()) target.delete()
            return runCatching {
                val connection = database.openHelper.writableDatabase
                val escapedPath = target.canonicalPath.replace("'", "''")
                connection.execSQL("VACUUM INTO '$escapedPath'")
                target.takeIf { it.isFile && it.length() >= SQLITE_HEADER_BYTES }
            }.getOrNull()
        }

        private suspend fun copyFileToZip(
            zipStream: java.util.zip.ZipOutputStream,
            entryName: String,
            file: File,
            buffer: ByteArray,
            onFraction: (Float) -> Unit,
        ) {
            val fileSize = file.length().coerceAtLeast(1L)
            var bytesCopied = 0L
            onFraction(0f)
            zipStream.putNextEntry(ZipEntry(entryName))
            FileInputStream(file).use { input ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read <= 0) break
                    zipStream.write(buffer, 0, read)
                    bytesCopied += read
                    onFraction(bytesCopied.toFloat() / fileSize.toFloat())
                }
            }
            zipStream.closeEntry()
        }

        private suspend fun writeSettingsToXml(
            outputStream: OutputStream,
            includeSettings: Boolean,
            includeAccount: Boolean,
        ) {
            val preferences =
                context.dataStore.data
                    .first()
                    .asMap()
            val serializer = android.util.Xml.newSerializer()
            serializer.setOutput(outputStream, Charsets.UTF_8.name())
            serializer.startDocument(Charsets.UTF_8.name(), true)
            serializer.startTag(null, "ArchiveTuneBackup")
            serializer.startTag(null, "Settings")

            preferences.forEach { (key, value) ->
                if (shouldIncludePreference(key.name, includeSettings = includeSettings, includeAccount = includeAccount)) {
                    serializer.writePreference(key, value)
                }
            }

            serializer.endTag(null, "Settings")
            serializer.endTag(null, "ArchiveTuneBackup")
            serializer.endDocument()
            serializer.flush()
        }

        private fun org.xmlpull.v1.XmlSerializer.writePreference(
            key: Preferences.Key<*>,
            value: Any,
        ) {
            val tagName =
                when (value) {
                    is Boolean -> "boolean"
                    is Int -> "int"
                    is Long -> "long"
                    is Float -> "float"
                    is String -> "string"
                    is Set<*> -> "string-set"
                    else -> return
                }
            startTag(null, tagName)
            attribute(null, "name", key.name)
            if (value is Set<*>) {
                value.forEach { item ->
                    startTag(null, "item")
                    text(item.toString())
                    endTag(null, "item")
                }
            } else {
                attribute(null, "value", value.toString())
            }
            endTag(null, tagName)
        }

        companion object {
            const val SETTINGS_XML_FILENAME = "settings.xml"
            private const val BUFFER_SIZE = 64 * 1024
            private const val SQLITE_HEADER_BYTES = 16L

            /** Vibra: per-account and runtime Spotify/Last.fm keys carry dynamic suffixes and must never leak into non-account backups. */
            private val ACCOUNT_PREFERENCE_PREFIXES: Set<String> =
                setOf(
                    "spotify_sync_",
                    "spotify_cooldown_",
                    "spotify_hash_",
                    "spotify_session_",
                    // Vibra: exclude per-account Last.fm history and Spotify stats/recent sync keys from non-account backups.
                    "lastfm_history_",
                    "spotify_top_stats_",
                    "spotify_recent_",
                    "spotify_stats_",
                )

            fun isAccountPreference(name: String): Boolean =
                name in ACCOUNT_PREFERENCE_KEYS || ACCOUNT_PREFERENCE_PREFIXES.any { name.startsWith(it) }

            fun shouldIncludePreference(
                name: String,
                includeSettings: Boolean,
                includeAccount: Boolean,
            ): Boolean {
                if (name in ScheduledBackupRepository.NON_PORTABLE_PREFERENCE_KEYS) return false
                return if (isAccountPreference(name)) {
                    includeAccount
                } else {
                    includeSettings
                }
            }

            fun isExcludedPreference(
                name: String,
                excludedKeyNames: Set<String>,
            ): Boolean =
                name in excludedKeyNames ||
                    (excludedKeyNames.isNotEmpty() && ACCOUNT_PREFERENCE_PREFIXES.any { name.startsWith(it) })

            val ACCOUNT_PREFERENCE_KEYS: Set<String> =
                setOf(
                    "innerTubeCookie",
                    "accountSessionIndex",
                    // Vibra: each saved account holds its own cookie, visitorData and dataSyncId.
                    "savedAccounts",
                    "ai_api_key",
                    "visitorData",
                    "dataSyncId",
                    "poToken",
                    "poTokenGvs",
                    "poTokenPlayer",
                    "poTokenSourceUrl",
                    "webClientPoTokenEnabled",
                    "accountName",
                    "accountEmail",
                    "accountChannelHandle",
                    "useLoginForBrowse",
                    "lastfmSession",
                    "lastfmUsername",
                    "lastfmProvider",
                    "lastfmCustomEndpoint",
                    "lastfmApiKeyOverride",
                    "lastfmSecretOverride",
                    "paxsenixApiKey",
                    "listenbrainz_token",
                    "discordToken",
                    "discordUsername",
                    "discordName",
                    "proxyUsername",
                    "proxyPassword",
                    "spotify_sp_dc",
                    "spotify_sp_key",
                    "spotify_access_token",
                    "spotify_access_token_expires_at",
                    "spotify_account_name",
                    "spotify_account_avatar_url",
                    "spotify_library_playlists_cache",
                    "spotify_session_account_id",
                    "spotify_session_expired",
                    "spotify_hash_cache",
                    "spotify_sync_restore_epoch",
                    // Vibra: exclude cached Spotify folders from non-account backups.
                    "spotify_folders_cache_v1",
                )
        }
    }

enum class BackupArchiveCategory {
    LIBRARY,
    ACCOUNT,
    SETTINGS,
    DOWNLOADS,
}
