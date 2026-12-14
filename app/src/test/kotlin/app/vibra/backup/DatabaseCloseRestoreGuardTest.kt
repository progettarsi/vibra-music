/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.backup

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guards against the restore-time crash where `BackupRestoreViewModel.restore()` closes the
 * singleton [moe.rukamori.archivetune.db.MusicDatabase] and subsequently writes restored settings
 * to DataStore before `exitProcess(0)` — causing `MainActivity` to recompose out of onboarding
 * into the main shell and call `database.likedSongIds()` on the closed Room database.
 */
class DatabaseCloseRestoreGuardTest {
    private fun locate(relativePath: String): File =
        listOf(
            File("src/main/kotlin/$relativePath"),
            File("app/src/main/kotlin/$relativePath"),
        ).firstOrNull { it.isFile } ?: error("Could not locate $relativePath")

    @Test
    fun `BackupRestoreViewModel signals database teardown and drains main thread before closing Room`() {
        val source = locate("moe/rukamori/archivetune/viewmodels/BackupRestoreViewModel.kt").readText()
        val markIdx = source.indexOf("database.markClosingForRestart()")
        val drainIdx = source.indexOf("withContext(Dispatchers.Main) {}", startIndex = markIdx.coerceAtLeast(0))
        val closeIdx = source.indexOf("database.close()", startIndex = markIdx.coerceAtLeast(0))

        assertTrue("BackupRestoreViewModel must call database.markClosingForRestart() before database.close()", markIdx >= 0)
        assertTrue("BackupRestoreViewModel must drain Dispatchers.Main before database.close()", drainIdx > markIdx)
        assertTrue("database.close() must happen after markClosingForRestart() and main-thread drain", closeIdx > drainIdx)
    }

    @Test
    fun `MainActivity short-circuits composition when database is closed and guards likedSongIds`() {
        val source = locate("moe/rukamori/archivetune/MainActivity.kt").readText()
        val closedCollectIdx = source.indexOf("database.isClosedFlow.collectAsStateWithLifecycle()")
        val onboardingBranchIdx = source.indexOf("if (shouldShowOnboarding)")
        val likedSongIdsIdx = source.indexOf("database.likedSongIds()")

        assertTrue("MainActivity must observe database.isClosedFlow", closedCollectIdx >= 0)
        assertTrue("MainActivity must guard closed database before onboarding/shell branching", closedCollectIdx < onboardingBranchIdx)
        assertTrue("MainActivity must guard closed database before calling likedSongIds()", closedCollectIdx < likedSongIdsIdx)
        assertTrue(
            "MainActivity must check database.isClosed around likedSongIds() flow creation",
            source.substring(onboardingBranchIdx, likedSongIdsIdx + 200).contains("if (database.isClosed)"),
        )
    }

    @Test
    fun `MusicDatabase marks itself closed before closing underlying Room delegate`() {
        val source = locate("moe/rukamori/archivetune/db/MusicDatabase.kt").readText()
        val closeBlockStart = source.indexOf("fun close()")
        assertTrue("MusicDatabase.close() not found", closeBlockStart >= 0)
        val closeBlock = source.substring(closeBlockStart, (closeBlockStart + 200).coerceAtMost(source.length))
        val flagIdx = closeBlock.indexOf("_isClosed.value = true")
        val delegateCloseIdx = closeBlock.indexOf("delegate.close()")

        assertTrue("MusicDatabase.close() must set _isClosed.value = true before delegate.close()", flagIdx in 0 until delegateCloseIdx)
    }
}
