/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.backup

import moe.rukamori.archivetune.backup.ScheduledBackupRepository
import moe.rukamori.archivetune.backup.ScheduledBackupSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guard tests preventing regression of GitHub issue #14:
 * 1. Scheduled backup retention defaults to UNLIMITED_BACKUPS (explicit opt-in required).
 * 2. Scheduler-managed document IDs stay non-portable across devices.
 * 3. ScheduledBackupWorker verifies local staged archives and commits via staged SAF swap
 *    instead of directly truncating existing SAF targets in `"wt"` mode.
 */
class ScheduledBackupRetentionGuardTest {
    private fun locate(relativePath: String): File =
        listOf(
            File("src/main/kotlin/$relativePath"),
            File("app/src/main/kotlin/$relativePath"),
        ).firstOrNull { it.isFile } ?: error("Could not locate $relativePath")

    @Test
    fun `scheduled backup retention defaults to unlimited and tracks managed IDs as non-portable`() {
        assertEquals(
            ScheduledBackupSettings.UNLIMITED_BACKUPS,
            ScheduledBackupSettings.DEFAULT_MAX_BACKUPS_TO_KEEP,
        )
        assertTrue(
            "scheduledBackupManagedDocumentIds must be excluded from portable backup settings",
            "scheduledBackupManagedDocumentIds" in ScheduledBackupRepository.NON_PORTABLE_PREFERENCE_KEYS,
        )
    }

    @Test
    fun `ScheduledBackupWorker verifies local archive and commits through staged SAF storage`() {
        val workerSource = locate("moe/rukamori/archivetune/backup/ScheduledBackupWorker.kt").readText()
        val doWorkStart = workerSource.indexOf("override suspend fun doWork()")
        assertTrue("doWork() not found in ScheduledBackupWorker.kt", doWorkStart >= 0)
        val doWorkBody = workerSource.substring(doWorkStart, (doWorkStart + 3500).coerceAtMost(workerSource.length))

        val verifyIdx = doWorkBody.indexOf("verifyLocalBackupArchive(")
        val commitIdx = doWorkBody.indexOf("commitVerifiedArchiveToStorage(")
        val cleanupIdx = doWorkBody.indexOf("cleanupStaleSafTempFiles(")

        assertTrue("doWork() must verify local archive before touching SAF", verifyIdx >= 0)
        assertTrue("doWork() must commit via commitVerifiedArchiveToStorage()", commitIdx > verifyIdx)
        assertTrue("doWork() must clean stale SAF temp files only after commit succeeds", cleanupIdx > commitIdx)
        assertFalse(
            "doWork() must not bypass local staging by writing directly to a SAF URI",
            doWorkBody.contains("uri = destination.uri"),
        )
    }

    @Test
    fun `scheduled backup files use distinct auto infix and LF line endings`() {
        val files =
            listOf(
                locate("moe/rukamori/archivetune/backup/ScheduledBackupModels.kt"),
                locate("moe/rukamori/archivetune/backup/ScheduledBackupRepository.kt"),
                locate("moe/rukamori/archivetune/backup/ScheduledBackupWorker.kt"),
            )
        files.forEach { file ->
            assertFalse("${file.name} must use LF line endings (no CRLF)", file.readText().contains("\r\n"))
        }

        val workerSource = files.last().readText()
        assertTrue(
            "ScheduledBackupWorker must use distinct _auto_ infix for dated scheduled backups",
            workerSource.contains("""AUTO_BACKUP_INFIX = "_auto_""""),
        )
        assertTrue(
            "selectBackupsToPrune must require managedDocumentIds ownership",
            workerSource.contains("entry.documentId in managedDocumentIds"),
        )
    }
}
