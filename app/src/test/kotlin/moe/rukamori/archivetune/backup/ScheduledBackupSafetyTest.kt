/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package moe.rukamori.archivetune.backup

import app.vibra.backup.VibraBackupManifest
import kotlinx.coroutines.test.runTest
import moe.rukamori.archivetune.db.InternalDatabase
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ScheduledBackupSafetyTest {
    @get:Rule val temp = TemporaryFolder()

    // =========================================================================
    // Retention default, naming isolation, ownership tracking & reconciliation
    // =========================================================================

    @Test
    fun defaultRetentionIsUnlimitedToPreventRetroactiveDeletion() {
        assertEquals(
            ScheduledBackupSettings.UNLIMITED_BACKUPS,
            ScheduledBackupSettings.DEFAULT_MAX_BACKUPS_TO_KEEP,
        )
        assertEquals(
            ScheduledBackupSettings.UNLIMITED_BACKUPS,
            ScheduledBackupSettings().maxBackupsToKeep,
        )
        assertTrue(ScheduledBackupSettings.UNLIMITED_BACKUPS in ScheduledBackupSettings.RETENTION_OPTIONS)
    }

    @Test
    fun scheduledBackupFileNameUsesDistinctAutoInfixAndNeverCollidesWithManualBackups() {
        val dated = scheduledBackupFileName("vibra", overwriteExisting = false, timestamp = "20261225020000")
        assertEquals("vibra_auto_20261225020000.backup", dated)

        val overwrite = scheduledBackupFileName("vibra", overwriteExisting = true, timestamp = "20261225020000")
        assertEquals("vibra.backup", overwrite)
    }

    @Test
    fun selectBackupsToPruneNeverDeletesManualLegacyOrUntrackedAutoBackups() {
        val entries =
            listOf(
                // Manual backups (same pattern as VibraBackupRestoreScreen)
                ScheduledBackupFileEntry("manual1", "vibra_20261201120000.backup", 10L),
                ScheduledBackupFileEntry("manual2", "vibra_20261202120000.backup", 20L),
                // Pre-existing `_auto_` backup copied from another device (not in managedDocumentIds)
                ScheduledBackupFileEntry("untracked_auto", "vibra_auto_20261101020000.backup", 30L),
                // Overwrite backup & foreign files
                ScheduledBackupFileEntry("overwrite", "vibra.backup", 40L),
                ScheduledBackupFileEntry("staging", "vibra_staging_abc123.tmp", 45L),
                // Tracked backups created by this scheduler
                ScheduledBackupFileEntry("sched1", "vibra_auto_20261203020000.backup", 100L),
                ScheduledBackupFileEntry("sched2", "vibra_auto_20261204020000.backup", 200L),
                ScheduledBackupFileEntry("sched3", "vibra_auto_20261205020000.backup", 300L),
            )
        // Even if a manual ID somehow existed in managedDocumentIds, the `_auto_` regex still protects it.
        val managed = setOf("manual1", "sched1", "sched2", "sched3")

        val toPrune =
            selectBackupsToPrune(
                entries = entries,
                appNamePrefix = "vibra",
                maxToKeep = 2,
                managedDocumentIds = managed,
                excludeDocumentId = "sched3",
            )
        assertEquals(listOf("sched1"), toPrune.map { it.documentId })

        // Empty managedDocumentIds never deletes anything even with retention enabled
        assertEquals(
            emptyList<ScheduledBackupFileEntry>(),
            selectBackupsToPrune(
                entries = entries,
                appNamePrefix = "vibra",
                maxToKeep = 1,
                managedDocumentIds = emptySet(),
                excludeDocumentId = "sched3",
            ),
        )
    }

    @Test
    fun reconcileManagedIdsDropsDeletedAndMissingIdsOnlyWhenListingIsConsistent() {
        val entries =
            listOf(
                ScheduledBackupFileEntry("doc2", "vibra_auto_20261202020000.backup", 200L),
                ScheduledBackupFileEntry("doc3", "vibra_auto_20261203020000.backup", 300L),
                ScheduledBackupFileEntry("doc4", "vibra_auto_20261204020000.backup", 400L),
            )
        // doc1 was manually deleted outside the app, doc2 was pruned, doc4 is newly created.
        val reconciled =
            reconcileManagedIdsAfterPrune(
                managedDocumentIds = setOf("doc1", "doc2", "doc3"),
                directoryEntries = entries,
                deletedDocumentIds = setOf("doc2"),
                currentDocumentId = "doc4",
            )
        assertEquals(setOf("doc3", "doc4"), reconciled)

        // Eventually-consistent SAF provider: listing does NOT include newly written doc4 yet -> preserve prior IDs except confirmed deletions.
        val staleListingReconciled =
            reconcileManagedIdsAfterPrune(
                managedDocumentIds = setOf("doc1", "doc2", "doc3"),
                directoryEntries = emptyList(),
                deletedDocumentIds = setOf("doc2"),
                currentDocumentId = "doc4",
            )
        assertEquals(setOf("doc1", "doc3", "doc4"), staleListingReconciled)
    }

    // =========================================================================
    // Local staged archive verification
    // =========================================================================

    @Test
    fun verifyLocalBackupArchiveAcceptsValidArchiveAndRejectsCorruptOrIncompleteOnes() =
        runTest {
            val validFile = createValidArchiveFile("valid.tmp", payload = "hello-library")
            val verified =
                verifyLocalBackupArchive(
                    file = validFile,
                    expectedCategories = scheduledBackupCategories(includeAccount = false),
                )
            assertEquals(validFile.length(), verified.sizeBytes)
            assertEquals(32, verified.sha256.size)

            // Empty file
            val emptyFile = temp.newFile("empty.tmp")
            assertThrows(IOException::class.java) {
                kotlinx.coroutines.runBlocking {
                    verifyLocalBackupArchive(emptyFile, scheduledBackupCategories(false))
                }
            }

            // Corrupt ZIP bytes
            val corruptZip = temp.newFile("corrupt.tmp").apply { writeBytes("not a zip".toByteArray()) }
            assertThrows(IOException::class.java) {
                kotlinx.coroutines.runBlocking {
                    verifyLocalBackupArchive(corruptZip, scheduledBackupCategories(false))
                }
            }

            // Missing manifest
            val noManifest =
                createCustomZip("no-manifest.tmp") { zos ->
                    writeZipEntry(zos, InternalDatabase.DB_NAME, "SQLite format 3\u0000db".toByteArray())
                    writeZipEntry(zos, BackupArchiveRepository.SETTINGS_XML_FILENAME, "<ArchiveTuneBackup/>".toByteArray())
                }
            assertThrows(IOException::class.java) {
                kotlinx.coroutines.runBlocking {
                    verifyLocalBackupArchive(noManifest, scheduledBackupCategories(false))
                }
            }

            // Invalid SQLite header
            val badSqlite =
                createCustomZip("bad-sqlite.tmp") { zos ->
                    writeZipEntry(zos, VibraBackupManifest.FILENAME, VibraBackupManifest().encodeToJson().toByteArray())
                    writeZipEntry(zos, InternalDatabase.DB_NAME, "NOT_SQLITE_HEADER".toByteArray())
                    writeZipEntry(zos, BackupArchiveRepository.SETTINGS_XML_FILENAME, "<ArchiveTuneBackup/>".toByteArray())
                }
            assertThrows(IOException::class.java) {
                kotlinx.coroutines.runBlocking {
                    verifyLocalBackupArchive(badSqlite, scheduledBackupCategories(false))
                }
            }

            // Empty settings.xml when SETTINGS is expected
            val emptySettings =
                createCustomZip("empty-settings.tmp") { zos ->
                    writeZipEntry(zos, VibraBackupManifest.FILENAME, VibraBackupManifest().encodeToJson().toByteArray())
                    writeZipEntry(zos, InternalDatabase.DB_NAME, "SQLite format 3\u0000db".toByteArray())
                    writeZipEntry(zos, BackupArchiveRepository.SETTINGS_XML_FILENAME, ByteArray(0))
                }
            assertThrows(IOException::class.java) {
                kotlinx.coroutines.runBlocking {
                    verifyLocalBackupArchive(emptySettings, scheduledBackupCategories(false))
                }
            }
        }

    // =========================================================================
    // Staged SAF copy + SHA-256 verification + reversible swap / fallback
    // =========================================================================

    @Test
    fun overwriteModeWithRenamePerformsThreePhaseSafeSwapAndCleansPreviousTemp() =
        runTest {
            val originalBytes = "old-healthy-backup".toByteArray()
            val storage = FakeScheduledBackupStorage(supportsRename = true)
            storage.seedFile("vibra.backup", originalBytes)

            val newArchiveFile = createValidArchiveFile("new-backup.tmp", payload = "new-version-v2")
            val verified = verifyLocalBackupArchive(newArchiveFile, scheduledBackupCategories(false))

            val committed =
                commitVerifiedArchiveToStorage(
                    archive = verified,
                    storage = storage,
                    appNamePrefix = "vibra",
                    overwriteExisting = true,
                    timestamp = "20261225020000",
                    stagingToken = "tok123",
                )

            assertEquals("vibra.backup", committed.displayName)
            assertArrayEquals(newArchiveFile.readBytes(), storage.bytesByName("vibra.backup"))
            assertEquals(listOf("vibra.backup"), storage.allDisplayNames())
        }

    @Test
    fun overwriteModePreservesOriginalBackupWhenStagingWriteFailsMidCopy() =
        runTest {
            val originalBytes = "old-healthy-backup".toByteArray()
            val storage =
                FakeScheduledBackupStorage(
                    supportsRename = true,
                    failWriteOnName = { it.contains("_staging_") },
                )
            storage.seedFile("vibra.backup", originalBytes)

            val newArchiveFile = createValidArchiveFile("new-midcopy.tmp", payload = "new-payload")
            val verified = verifyLocalBackupArchive(newArchiveFile, scheduledBackupCategories(false))

            assertThrows(IOException::class.java) {
                kotlinx.coroutines.runBlocking {
                    commitVerifiedArchiveToStorage(
                        archive = verified,
                        storage = storage,
                        appNamePrefix = "vibra",
                        overwriteExisting = true,
                        timestamp = "20261225020000",
                        stagingToken = "tokfail",
                    )
                }
            }

            // Original backup is untouched and failed staging file was cleaned up.
            assertArrayEquals(originalBytes, storage.bytesByName("vibra.backup"))
            assertEquals(listOf("vibra.backup"), storage.allDisplayNames())
        }

    @Test
    fun overwriteModePreservesOriginalBackupWhenSafReadbackVerificationFails() =
        runTest {
            val originalBytes = "old-healthy-backup".toByteArray()
            val storage =
                FakeScheduledBackupStorage(
                    supportsRename = true,
                    corruptReadbackOnName = { it.contains("_staging_") },
                )
            storage.seedFile("vibra.backup", originalBytes)

            val newArchiveFile = createValidArchiveFile("new-verify-fail.tmp", payload = "new-payload")
            val verified = verifyLocalBackupArchive(newArchiveFile, scheduledBackupCategories(false))

            assertThrows(IOException::class.java) {
                kotlinx.coroutines.runBlocking {
                    commitVerifiedArchiveToStorage(
                        archive = verified,
                        storage = storage,
                        appNamePrefix = "vibra",
                        overwriteExisting = true,
                        timestamp = "20261225020000",
                        stagingToken = "tokcorrupt",
                    )
                }
            }

            assertArrayEquals(originalBytes, storage.bytesByName("vibra.backup"))
            assertEquals(listOf("vibra.backup"), storage.allDisplayNames())
        }

    @Test
    fun overwriteModeRollsBackOriginalBackupWhenStagingPromotionRenameFails() =
        runTest {
            val originalBytes = "old-healthy-backup".toByteArray()
            val storage =
                FakeScheduledBackupStorage(
                    supportsRename = true,
                    failRenameWhen = { currentName, targetName ->
                        currentName.contains("_staging_") && targetName == "vibra.backup"
                    },
                )
            storage.seedFile("vibra.backup", originalBytes)

            val newArchiveFile = createValidArchiveFile("new-rollback.tmp", payload = "new-payload")
            val verified = verifyLocalBackupArchive(newArchiveFile, scheduledBackupCategories(false))

            assertThrows(IOException::class.java) {
                kotlinx.coroutines.runBlocking {
                    commitVerifiedArchiveToStorage(
                        archive = verified,
                        storage = storage,
                        appNamePrefix = "vibra",
                        overwriteExisting = true,
                        timestamp = "20261225020000",
                        stagingToken = "tokroll",
                    )
                }
            }

            // Rollback restored `_previous_` back to `vibra.backup` and cleaned up staging.
            assertArrayEquals(originalBytes, storage.bytesByName("vibra.backup"))
            assertEquals(listOf("vibra.backup"), storage.allDisplayNames())
        }

    @Test
    fun overwriteModeWithoutRenameSucceedsAndDeletesStagingAfterVerification() =
        runTest {
            val originalBytes = "old-healthy-backup".toByteArray()
            val storage = FakeScheduledBackupStorage(supportsRename = false)
            storage.seedFile("vibra.backup", originalBytes)

            val newArchiveFile = createValidArchiveFile("new-norename.tmp", payload = "new-payload-v3")
            val verified = verifyLocalBackupArchive(newArchiveFile, scheduledBackupCategories(false))

            val committed =
                commitVerifiedArchiveToStorage(
                    archive = verified,
                    storage = storage,
                    appNamePrefix = "vibra",
                    overwriteExisting = true,
                    timestamp = "20261225020000",
                    stagingToken = "norename1",
                )

            assertEquals("vibra.backup", committed.displayName)
            assertArrayEquals(newArchiveFile.readBytes(), storage.bytesByName("vibra.backup"))
            assertEquals(listOf("vibra.backup"), storage.allDisplayNames())
        }

    @Test
    fun overwriteModeWithoutRenamePreservesVerifiedStagingCopyWhenInPlaceOverwriteFailsMidCopy() =
        runTest {
            val originalBytes = "old-healthy-backup".toByteArray()
            val storage =
                FakeScheduledBackupStorage(
                    supportsRename = false,
                    failWriteOnName = { it == "vibra.backup" },
                )
            storage.seedFile("vibra.backup", originalBytes)

            val newArchiveFile = createValidArchiveFile("new-norename-fail.tmp", payload = "verified-safety-copy")
            val verified = verifyLocalBackupArchive(newArchiveFile, scheduledBackupCategories(false))

            assertThrows(IOException::class.java) {
                kotlinx.coroutines.runBlocking {
                    commitVerifiedArchiveToStorage(
                        archive = verified,
                        storage = storage,
                        appNamePrefix = "vibra",
                        overwriteExisting = true,
                        timestamp = "20261225020000",
                        stagingToken = "safety1",
                    )
                }
            }

            // Even though in-place overwrite on `vibra.backup` failed on a non-renaming provider,
            // the already-verified staging copy was preserved in the folder so the user still has a valid archive.
            val preserved = storage.bytesByName("vibra_staging_safety1.tmp")
            assertNotNull("Verified staging safety copy must be preserved when in-place fallback fails", preserved)
            assertArrayEquals(newArchiveFile.readBytes(), preserved)
        }

    @Test
    fun nonOverwriteModeCommitsAutoNamedBackupWithAndWithoutRenameSupport() =
        runTest {
            val archiveFile = createValidArchiveFile("dated.tmp", payload = "dated-payload")
            val verified = verifyLocalBackupArchive(archiveFile, scheduledBackupCategories(false))

            // 1. With rename support
            val renameStorage = FakeScheduledBackupStorage(supportsRename = true)
            val renamedCommit =
                commitVerifiedArchiveToStorage(
                    archive = verified,
                    storage = renameStorage,
                    appNamePrefix = "vibra",
                    overwriteExisting = false,
                    timestamp = "20261225020000",
                    stagingToken = "dated1",
                )
            assertEquals("vibra_auto_20261225020000.backup", renamedCommit.displayName)
            assertArrayEquals(archiveFile.readBytes(), renameStorage.bytesByName("vibra_auto_20261225020000.backup"))
            assertEquals(listOf("vibra_auto_20261225020000.backup"), renameStorage.allDisplayNames())

            // 2. Without rename support (fallback creates target directly & deletes staging)
            val noRenameStorage = FakeScheduledBackupStorage(supportsRename = false)
            val fallbackCommit =
                commitVerifiedArchiveToStorage(
                    archive = verified,
                    storage = noRenameStorage,
                    appNamePrefix = "vibra",
                    overwriteExisting = false,
                    timestamp = "20261225020001",
                    stagingToken = "dated2",
                )
            assertEquals("vibra_auto_20261225020001.backup", fallbackCommit.displayName)
            assertArrayEquals(archiveFile.readBytes(), noRenameStorage.bytesByName("vibra_auto_20261225020001.backup"))
            assertEquals(listOf("vibra_auto_20261225020001.backup"), noRenameStorage.allDisplayNames())
        }

    @Test
    fun overwriteModeWithoutDeleteSupportSkipsParkingPreviousTempFile() =
        runTest {
            val originalBytes = "old-healthy-backup".toByteArray()
            val storage = FakeScheduledBackupStorage(supportsRename = true, supportsDelete = false)
            storage.seedFile("vibra.backup", originalBytes)

            val newArchiveFile = createValidArchiveFile("new-nodelete.tmp", payload = "new-payload-nodelete")
            val verified = verifyLocalBackupArchive(newArchiveFile, scheduledBackupCategories(false))

            val committed =
                commitVerifiedArchiveToStorage(
                    archive = verified,
                    storage = storage,
                    appNamePrefix = "vibra",
                    overwriteExisting = true,
                    timestamp = "20261225020000",
                    stagingToken = "nodelete1",
                )

            assertEquals("vibra.backup", committed.displayName)
            assertArrayEquals(newArchiveFile.readBytes(), storage.bytesByName("vibra.backup"))
            // Never parked an undeletable `_previous_` copy
            assertNull(storage.bytesByName("vibra_previous_nodelete1.tmp"))
        }

    @Test
    fun cleanupStaleSafTempFilesRemovesOnlySchedulerTempFilesAndNeverTouchesBackups() {
        val storage = FakeScheduledBackupStorage(supportsRename = true)
        storage.seedFile("vibra.backup", "live".toByteArray())
        storage.seedFile("vibra_20261225120000.backup", "manual".toByteArray())
        storage.seedFile("vibra_auto_20261225020000.backup", "auto".toByteArray())
        storage.seedFile("vibra_staging_deadbeef1234.tmp", "orphan-staging".toByteArray())
        storage.seedFile("vibra_previous_cafebabe5678.tmp", "orphan-prev".toByteArray())
        storage.seedFile("user_notes.tmp", "user-temp".toByteArray())

        cleanupStaleSafTempFiles(storage, appNamePrefix = "vibra")

        assertNull(storage.bytesByName("vibra_staging_deadbeef1234.tmp"))
        assertNull(storage.bytesByName("vibra_previous_cafebabe5678.tmp"))
        assertNotNull(storage.bytesByName("vibra.backup"))
        assertNotNull(storage.bytesByName("vibra_20261225120000.backup"))
        assertNotNull(storage.bytesByName("vibra_auto_20261225020000.backup"))
        assertNotNull(storage.bytesByName("user_notes.tmp"))
        assertFalse(isStaleSafTempFile("user_notes.tmp", "vibra"))
        assertFalse(isStaleSafTempFile("vibra.backup", "vibra"))
    }

    // =========================================================================
    // Helpers & Fake SAF storage
    // =========================================================================

    private fun createValidArchiveFile(
        name: String,
        payload: String,
    ): File =
        createCustomZip(name) { zos ->
            writeZipEntry(
                zos,
                VibraBackupManifest.FILENAME,
                VibraBackupManifest(
                    appVersion = "2.1.0",
                    dbVersion = InternalDatabase.SCHEMA_VERSION,
                    sections = listOf("downloads", "library", "settings"),
                ).encodeToJson().toByteArray(Charsets.UTF_8),
            )
            writeZipEntry(
                zos,
                BackupArchiveRepository.SETTINGS_XML_FILENAME,
                "<ArchiveTuneBackup><Settings/></ArchiveTuneBackup>".toByteArray(Charsets.UTF_8),
            )
            writeZipEntry(
                zos,
                InternalDatabase.DB_NAME,
                ("SQLite format 3\u0000$payload").toByteArray(Charsets.UTF_8),
            )
        }

    private fun createCustomZip(
        name: String,
        writer: (ZipOutputStream) -> Unit,
    ): File {
        val file = temp.newFile(name)
        ZipOutputStream(file.outputStream().buffered()).use(writer)
        return file
    }

    private fun writeZipEntry(
        zos: ZipOutputStream,
        entryName: String,
        bytes: ByteArray,
    ) {
        zos.putNextEntry(ZipEntry(entryName))
        zos.write(bytes)
        zos.closeEntry()
    }

    private class FakeScheduledBackupStorage(
        private val supportsRename: Boolean,
        private val supportsDelete: Boolean = true,
        private val failWriteOnName: (String) -> Boolean = { false },
        private val corruptReadbackOnName: (String) -> Boolean = { false },
        private val failRenameWhen: (currentName: String, targetName: String) -> Boolean = { _, _ -> false },
    ) : ScheduledBackupStorage {
        private data class Entry(
            var id: String,
            var name: String,
            var bytes: ByteArray,
            var modified: Long,
        )

        private var nextId = 1
        private val entries = LinkedHashMap<String, Entry>()

        fun seedFile(
            displayName: String,
            bytes: ByteArray,
        ): ScheduledBackupDocument {
            val id = "doc-${nextId++}"
            entries[id] = Entry(id, displayName, bytes.copyOf(), System.currentTimeMillis())
            return toDocument(entries[id]!!)
        }

        fun bytesByName(displayName: String): ByteArray? = entries.values.firstOrNull { it.name == displayName }?.bytes?.copyOf()

        fun allDisplayNames(): List<String> = entries.values.map { it.name }.sorted()

        override fun listChildren(): List<ScheduledBackupDocument> = entries.values.map(::toDocument)

        override fun createDocument(displayName: String): ScheduledBackupDocument {
            val id = "doc-${nextId++}"
            entries[id] = Entry(id, displayName, ByteArray(0), System.currentTimeMillis())
            return toDocument(entries[id]!!)
        }

        override fun openOutputStream(documentId: String): OutputStream {
            val entry = entries[documentId] ?: throw IOException("Document not found: $documentId")
            // Simulate SAF "wt" truncation semantics faithfully!
            entry.bytes = ByteArray(0)
            return object : ByteArrayOutputStream() {
                override fun write(
                    b: ByteArray,
                    off: Int,
                    len: Int,
                ) {
                    if (failWriteOnName(entry.name)) {
                        // Simulate partial write before mid-copy failure
                        val partial = (len / 2).coerceAtLeast(1).coerceAtMost(len)
                        super.write(b, off, partial)
                        entry.bytes = toByteArray()
                        throw IOException("Simulated mid-copy write failure on ${entry.name}")
                    }
                    super.write(b, off, len)
                }

                override fun flush() {
                    super.flush()
                    entry.bytes = toByteArray()
                }

                override fun close() {
                    super.close()
                    entry.bytes = toByteArray()
                    entry.modified = System.currentTimeMillis()
                }
            }
        }

        override fun openInputStream(documentId: String): InputStream {
            val entry = entries[documentId] ?: throw IOException("Document not found: $documentId")
            val data = entry.bytes.copyOf()
            if (corruptReadbackOnName(entry.name) && data.isNotEmpty()) {
                data[data.lastIndex] = (data[data.lastIndex].toInt() xor 0xFF).toByte()
            }
            return ByteArrayInputStream(data)
        }

        override fun renameDocument(
            documentId: String,
            newDisplayName: String,
        ): ScheduledBackupDocument? {
            if (!supportsRename) return null
            val entry = entries[documentId] ?: return null
            if (failRenameWhen(entry.name, newDisplayName)) return null
            // Simulate ExternalStorageProvider: refuse overwriting an existing sibling name
            if (entries.values.any { it.id != documentId && it.name == newDisplayName }) {
                return null
            }
            // Simulate SAF issuing a new documentId on rename (like ExternalStorageProvider path-based IDs)
            entries.remove(documentId)
            val newId = "doc-${nextId++}"
            val renamed = Entry(newId, newDisplayName, entry.bytes, System.currentTimeMillis())
            entries[newId] = renamed
            return toDocument(renamed)
        }

        override fun deleteDocument(documentId: String): Boolean {
            if (!supportsDelete) return false
            return entries.remove(documentId) != null
        }

        private fun toDocument(entry: Entry): ScheduledBackupDocument =
            ScheduledBackupDocument(
                documentId = entry.id,
                displayName = entry.name,
                lastModified = entry.modified,
                supportsRename = supportsRename,
                supportsDelete = supportsDelete,
            )
    }
}
