/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package moe.rukamori.archivetune.backup

import app.vibra.backup.RestoreTransaction
import app.vibra.playback.LogicalQueue
import app.vibra.playback.QueueContentV2
import app.vibra.playback.QueuePersistenceDisk
import app.vibra.playback.QueuePersistenceWriter
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import moe.rukamori.archivetune.constants.RedownloadOnRestoreKey
import moe.rukamori.archivetune.db.InternalDatabase
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.models.PersistPlayerState
import moe.rukamori.archivetune.models.PersistQueue
import moe.rukamori.archivetune.viewmodels.BackupRestoreViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupRestoreImprovementsTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun shouldIncludePreferenceHandlesSettingsAccountAndNonPortableMatrix() {
        // 1. SETTINGS only
        assertTrue(BackupArchiveRepository.shouldIncludePreference("customThemeColor", includeSettings = true, includeAccount = false))
        assertFalse(BackupArchiveRepository.shouldIncludePreference("innerTubeCookie", includeSettings = true, includeAccount = false))
        assertFalse(BackupArchiveRepository.shouldIncludePreference("spotify_sync_completed_u1", includeSettings = true, includeAccount = false))

        // 2. ACCOUNT only
        assertFalse(BackupArchiveRepository.shouldIncludePreference("customThemeColor", includeSettings = false, includeAccount = true))
        assertTrue(BackupArchiveRepository.shouldIncludePreference("innerTubeCookie", includeSettings = false, includeAccount = true))
        assertTrue(BackupArchiveRepository.shouldIncludePreference("spotify_sync_completed_u1", includeSettings = false, includeAccount = true))
        assertTrue(BackupArchiveRepository.shouldIncludePreference("spotify_cooldown_u1", includeSettings = false, includeAccount = true))

        // 3. SETTINGS + ACCOUNT
        assertTrue(BackupArchiveRepository.shouldIncludePreference("customThemeColor", includeSettings = true, includeAccount = true))
        assertTrue(BackupArchiveRepository.shouldIncludePreference("innerTubeCookie", includeSettings = true, includeAccount = true))
        assertTrue(BackupArchiveRepository.shouldIncludePreference("spotify_sync_completed_u1", includeSettings = true, includeAccount = true))

        // 4. Neither
        assertFalse(BackupArchiveRepository.shouldIncludePreference("customThemeColor", includeSettings = false, includeAccount = false))
        assertFalse(BackupArchiveRepository.shouldIncludePreference("innerTubeCookie", includeSettings = false, includeAccount = false))

        // 5. NON_PORTABLE_PREFERENCE_KEYS are always excluded regardless of flags
        for (key in ScheduledBackupRepository.NON_PORTABLE_PREFERENCE_KEYS) {
            assertFalse("Key $key must never be portable", BackupArchiveRepository.shouldIncludePreference(key, includeSettings = true, includeAccount = true))
            assertFalse("Key $key must never be portable", BackupArchiveRepository.shouldIncludePreference(key, includeSettings = true, includeAccount = false))
            assertFalse("Key $key must never be portable", BackupArchiveRepository.shouldIncludePreference(key, includeSettings = false, includeAccount = true))
        }
        assertTrue(RedownloadOnRestoreKey.name in ScheduledBackupRepository.NON_PORTABLE_PREFERENCE_KEYS)
        assertTrue("scheduledBackupDirectoryUri" in ScheduledBackupRepository.NON_PORTABLE_PREFERENCE_KEYS)
        assertTrue("scheduledBackupLastRunStatus" in ScheduledBackupRepository.NON_PORTABLE_PREFERENCE_KEYS)
        assertTrue("scheduledBackupLastRunEpochMs" in ScheduledBackupRepository.NON_PORTABLE_PREFERENCE_KEYS)
        assertTrue("scheduledBackupLastError" in ScheduledBackupRepository.NON_PORTABLE_PREFERENCE_KEYS)
        assertTrue("scheduledBackupManagedDocumentIds" in ScheduledBackupRepository.NON_PORTABLE_PREFERENCE_KEYS)
    }

    @Test
    fun readSettingsFromXmlUsesUnifiedShouldIncludePreferenceFilter() {
        val vmFile =
            listOf(
                File("src/main/kotlin/moe/rukamori/archivetune/viewmodels/BackupRestoreViewModel.kt"),
                File("app/src/main/kotlin/moe/rukamori/archivetune/viewmodels/BackupRestoreViewModel.kt"),
            ).firstOrNull { it.isFile }
                ?: error("Could not locate BackupRestoreViewModel.kt")
        val source = vmFile.readText()
        val fnStart = source.indexOf("private fun readSettingsFromXml(")
        assertTrue("readSettingsFromXml not found", fnStart >= 0)
        val fnBody = source.substring(fnStart, (fnStart + 1200).coerceAtMost(source.length))
        assertTrue(
            "readSettingsFromXml must filter keys via BackupArchiveRepository.shouldIncludePreference",
            fnBody.contains("BackupArchiveRepository.shouldIncludePreference("),
        )
    }

    @Test
    fun scheduledBackupCategoriesExcludeAccountByDefaultAndIncludeWhenOptedIn() {
        val defaultCats = scheduledBackupCategories(includeAccount = false)
        assertFalse(BackupArchiveCategory.ACCOUNT in defaultCats)
        assertEquals(
            setOf(BackupArchiveCategory.LIBRARY, BackupArchiveCategory.SETTINGS, BackupArchiveCategory.DOWNLOADS),
            defaultCats,
        )

        val withAccount = scheduledBackupCategories(includeAccount = true)
        assertTrue(BackupArchiveCategory.ACCOUNT in withAccount)
        assertEquals(BackupArchiveCategory.entries.toSet(), withAccount)
    }

    @Test
    fun selectBackupsToPruneKeepsNewestMatchingAndProtectsCurrentAndForeignFiles() {
        val entries =
            listOf(
                ScheduledBackupFileEntry("doc1", "Vibra_auto_20261201020000.backup", 100L),
                ScheduledBackupFileEntry("doc2", "Vibra_auto_20261202020000.backup", 200L),
                ScheduledBackupFileEntry("doc3", "Vibra_auto_20261203020000.backup", 300L),
                ScheduledBackupFileEntry("doc4", "Vibra_auto_20261204020000.backup", 400L),
                ScheduledBackupFileEntry("doc5", "Vibra_auto_20261205020000.backup", 500L),
                ScheduledBackupFileEntry("manual_ts", "Vibra_20261101120000.backup", 40L),
                ScheduledBackupFileEntry("foreign_auto", "Vibra_auto_20261101020000.backup", 45L),
                ScheduledBackupFileEntry("manual", "my_manual_backup.backup", 50L),
                ScheduledBackupFileEntry("single", "Vibra.backup", 60L),
                ScheduledBackupFileEntry("other", "notes.txt", 70L),
            )
        val managed = setOf("doc1", "doc2", "doc3", "doc4", "doc5")

        // Keep 3 total, excluding doc5 (just written) -> keep doc4 & doc3, prune doc2 & doc1
        // Manual timestamped backups and untracked `_auto_` backups are never touched.
        val pruned =
            selectBackupsToPrune(
                entries = entries,
                appNamePrefix = "Vibra",
                maxToKeep = 3,
                managedDocumentIds = managed,
                excludeDocumentId = "doc5",
            )
        assertEquals(listOf("doc2", "doc1"), pruned.map { it.documentId })

        // Unlimited (0) prunes nothing
        assertEquals(
            emptyList<ScheduledBackupFileEntry>(),
            selectBackupsToPrune(entries, "Vibra", ScheduledBackupSettings.UNLIMITED_BACKUPS, managed, "doc5"),
        )

        // Keep 1 excluding newly created -> prunes all other tracked scheduled backups, never manual/untracked/foreign files
        val keepOne = selectBackupsToPrune(entries, "Vibra", 1, managed, "doc5")
        assertEquals(listOf("doc4", "doc3", "doc2", "doc1"), keepOne.map { it.documentId })
    }

    @Test
    fun singlePassAndZipFileStagingExtractOnlyRequestedEntries() =
        runTest {
            val zipFile = temp.newFile("sample.backup")
            ZipOutputStream(zipFile.outputStream().buffered()).use { zos ->
                zos.putNextEntry(ZipEntry("vibra_manifest.json"))
                zos.write("""{"app":"vibra"}""".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry(BackupArchiveRepository.SETTINGS_XML_FILENAME))
                zos.write("<ArchiveTuneBackup><Settings/></ArchiveTuneBackup>".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry(InternalDatabase.DB_NAME))
                zos.write("SQLite format 3\u0000payload".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("${InternalDatabase.DB_NAME}-wal"))
                zos.write("wal".toByteArray())
                zos.closeEntry()
            }

            val root1 = temp.newFolder("tx1")
            val live1 = temp.newFolder("live1")
            val tx1 = RestoreTransaction(root1, live1, InternalDatabase.DB_NAME)
            tx1.begin()
            val stagedZip =
                BackupRestoreViewModel.stageRestoreEntriesFromZipFile(
                    file = zipFile,
                    transaction = tx1,
                    includePreferences = true,
                    includeLibrary = false,
                )
            assertEquals(setOf(BackupArchiveRepository.SETTINGS_XML_FILENAME), stagedZip)
            assertTrue(File(tx1.staging, BackupArchiveRepository.SETTINGS_XML_FILENAME).isFile)
            assertFalse(tx1.stagedDatabase.exists())

            val root2 = temp.newFolder("tx2")
            val live2 = temp.newFolder("live2")
            val tx2 = RestoreTransaction(root2, live2, InternalDatabase.DB_NAME)
            tx2.begin()
            val stagedStream =
                zipFile.inputStream().buffered().use { input ->
                    BackupRestoreViewModel.stageRestoreEntriesSinglePass(
                        input = input,
                        transaction = tx2,
                        includePreferences = false,
                        includeLibrary = true,
                    )
                }
            assertEquals(setOf(InternalDatabase.DB_NAME, "${InternalDatabase.DB_NAME}-wal"), stagedStream)
            assertTrue(tx2.stagedDatabaseHasSqliteHeader())
            assertFalse(File(tx2.staging, BackupArchiveRepository.SETTINGS_XML_FILENAME).exists())
        }

    @Test
    fun restoreTransactionStageRejectsOversizedStreamAndDeletesPartialFile() {
        val root = temp.newFolder("tx-limit")
        val live = temp.newFolder("live-limit")
        val tx = RestoreTransaction(root, live, InternalDatabase.DB_NAME)
        tx.begin()

        val oversized = ByteArray(20 * 1024) { 0x5A }
        val limit = 10L * 1024L
        assertThrows(IOException::class.java) {
            tx.stage(InternalDatabase.DB_NAME, ByteArrayInputStream(oversized), maxBytes = limit)
        }
        assertFalse("Partial staged file must be deleted when entry exceeds maxBytes", tx.stagedDatabase.exists())

        val exact = ByteArray(10 * 1024) { 0x42 }
        tx.stage(InternalDatabase.DB_NAME, ByteArrayInputStream(exact), maxBytes = limit)
        assertTrue(tx.stagedDatabase.isFile)
        assertEquals(limit, tx.stagedDatabase.length())
    }

    @Test
    fun shouldIncludePreferenceExcludesLastFmHistoryAndSpotifyPiiWhenAccountExcluded() {
        val accountPiiKeys =
            listOf(
                "lastfm_history_alice",
                "spotify_top_stats_last_sync_123",
                "spotify_recent_last_sync_123",
                "spotify_stats_cooldown_until_ms",
                "spotify_folders_cache_v1",
            )
        for (key in accountPiiKeys) {
            assertTrue("Expected $key to be classified as account preference", BackupArchiveRepository.isAccountPreference(key))
            assertFalse(
                "Key $key must be excluded when includeAccount=false",
                BackupArchiveRepository.shouldIncludePreference(key, includeSettings = true, includeAccount = false),
            )
            assertTrue(
                "Key $key must be included when includeAccount=true",
                BackupArchiveRepository.shouldIncludePreference(key, includeSettings = false, includeAccount = true),
            )
        }
    }

    @Test
    fun restoreStagingNormalizesLeadingSlashEntriesAndRejectsTraversal() =
        runTest {
            assertTrue(
                BackupRestoreViewModel.isWantedRestoreEntry(
                    name = "/${InternalDatabase.DB_NAME}",
                    includePreferences = false,
                    includeLibrary = true,
                ),
            )
            assertTrue(
                BackupRestoreViewModel.isWantedRestoreEntry(
                    name = "/${BackupArchiveRepository.SETTINGS_XML_FILENAME}",
                    includePreferences = true,
                    includeLibrary = false,
                ),
            )
            assertFalse(
                BackupRestoreViewModel.isWantedRestoreEntry(
                    name = "../${InternalDatabase.DB_NAME}",
                    includePreferences = true,
                    includeLibrary = true,
                ),
            )
            assertFalse(
                BackupRestoreViewModel.isWantedRestoreEntry(
                    name = "\\${InternalDatabase.DB_NAME}",
                    includePreferences = true,
                    includeLibrary = true,
                ),
            )
            assertFalse(
                BackupRestoreViewModel.isWantedRestoreEntry(
                    name = "nested/${InternalDatabase.DB_NAME}",
                    includePreferences = true,
                    includeLibrary = true,
                ),
            )

            val zipFile = temp.newFile("leading-slash.backup")
            ZipOutputStream(zipFile.outputStream().buffered()).use { zos ->
                zos.putNextEntry(ZipEntry("/${BackupArchiveRepository.SETTINGS_XML_FILENAME}"))
                zos.write("<ArchiveTuneBackup><Settings/></ArchiveTuneBackup>".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("/${InternalDatabase.DB_NAME}"))
                zos.write("SQLite format 3\u0000payload".toByteArray())
                zos.closeEntry()
            }

            val txZip = RestoreTransaction(temp.newFolder("tx-slash-zip"), temp.newFolder("live-slash-zip"), InternalDatabase.DB_NAME)
            txZip.begin()
            val stagedZip =
                BackupRestoreViewModel.stageRestoreEntriesFromZipFile(
                    file = zipFile,
                    transaction = txZip,
                    includePreferences = true,
                    includeLibrary = true,
                )
            assertEquals(setOf(BackupArchiveRepository.SETTINGS_XML_FILENAME, InternalDatabase.DB_NAME), stagedZip)
            assertTrue(txZip.stagedDatabaseHasSqliteHeader())
            assertTrue(File(txZip.staging, BackupArchiveRepository.SETTINGS_XML_FILENAME).isFile)

            val txStream =
                RestoreTransaction(temp.newFolder("tx-slash-stream"), temp.newFolder("live-slash-stream"), InternalDatabase.DB_NAME)
            txStream.begin()
            val stagedStream =
                zipFile.inputStream().buffered().use { input ->
                    BackupRestoreViewModel.stageRestoreEntriesSinglePass(
                        input = input,
                        transaction = txStream,
                        includePreferences = true,
                        includeLibrary = true,
                    )
                }
            assertEquals(setOf(BackupArchiveRepository.SETTINGS_XML_FILENAME, InternalDatabase.DB_NAME), stagedStream)
            assertTrue(txStream.stagedDatabaseHasSqliteHeader())
            assertTrue(File(txStream.staging, BackupArchiveRepository.SETTINGS_XML_FILENAME).isFile)
        }

    @Test
    fun clearPersistedQueueForRestoreClearsV2PreviousContentLegacyAndPendingWriterSubmit() =
        runBlocking {
            val filesDir = temp.newFolder("restore-queue-clear")
            val disk = QueuePersistenceDisk(filesDir)

            fun sampleContent(count: Int): QueueContentV2 {
                val queue =
                    LogicalQueue().apply {
                        reset(List(count) { MediaMetadata("s$it", "Song $it", emptyList(), 60) }, 0)
                    }
                return QueueContentV2(
                    content = queue.content,
                    continuation = PersistQueue("Fixture", emptyList(), 0, 0),
                )
            }

            val playerState = PersistPlayerState(false, 0, false, 1f, 500L, 0, 3)
            val first = sampleContent(3)
            val second = sampleContent(4)
            disk.write(first, first.content.order.first(), playerState)
            disk.write(second, second.content.order.first(), playerState)
            File(filesDir, "persistent_queue.data").writeText("legacy-queue")
            File(filesDir, "persistent_player_state.data").writeText("legacy-state")
            File(filesDir, "persistent_automix.data").writeText("legacy-automix")

            val writer = QueuePersistenceWriter.get(filesDir)
            writer.submit(sampleContent(6), null, playerState)

            BackupRestoreViewModel.clearPersistedQueueForRestore(filesDir)

            // Late onDestroy() checkpoint after restore wipe must be ignored.
            writer.submit(sampleContent(8), null, playerState)
            assertTrue(writer.flush())

            assertTrue(disk.isCleared())
            assertNull(disk.read())
            assertFalse(File(filesDir, "queue-checkpoint-v2.previous").exists())
            assertFalse(File(filesDir, "persistent_queue.data").exists())
            assertFalse(File(filesDir, "persistent_player_state.data").exists())
            assertFalse(File(filesDir, "persistent_automix.data").exists())
            assertEquals(0, filesDir.listFiles().orEmpty().count { it.name.startsWith("queue-content-v2-") })
        }

    @Test
    fun restoreClearsPersistedQueueViaClearPersistedQueueForRestoreGuard() {
        val vmFile =
            listOf(
                File("src/main/kotlin/moe/rukamori/archivetune/viewmodels/BackupRestoreViewModel.kt"),
                File("app/src/main/kotlin/moe/rukamori/archivetune/viewmodels/BackupRestoreViewModel.kt"),
            ).firstOrNull { it.isFile }
                ?: error("Could not locate BackupRestoreViewModel.kt")
        val source = vmFile.readText()
        val restoreStart = source.indexOf("fun restore(")
        assertTrue("restore() not found", restoreStart >= 0)
        val restoreEnd = source.indexOf("private suspend fun stageFromLocalFileWithFallback(", restoreStart)
        assertTrue("end of restore() not found", restoreEnd > restoreStart)
        val restoreBody = source.substring(restoreStart, restoreEnd)
        assertTrue(
            "restore() must clear persisted v2 + legacy queue via clearPersistedQueueForRestore(context.filesDir)",
            restoreBody.contains("clearPersistedQueueForRestore(context.filesDir)"),
        )
        assertFalse(
            "restore() must not delete only legacy PERSISTENT_QUEUE_FILE directly",
            restoreBody.contains("PERSISTENT_QUEUE_FILE"),
        )
    }
}
