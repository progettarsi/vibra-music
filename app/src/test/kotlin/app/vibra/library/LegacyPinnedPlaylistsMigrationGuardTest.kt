/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.library

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Architectural guard tests ensuring the one-time migration from legacy [PinnedPlaylistsKey] into
 * [ProfilePinnedShelfKey] stays wired before any UI read/edit or backup restore merge.
 */
class LegacyPinnedPlaylistsMigrationGuardTest {
    private fun locate(relativePath: String): File =
        listOf(
            File("src/main/kotlin/$relativePath"),
            File("app/src/main/kotlin/$relativePath"),
        ).firstOrNull { it.isFile } ?: error("Could not locate $relativePath")

    @Test
    fun `DataStore registers LegacyPinnedPlaylistsDataMigration inside produceMigrations`() {
        val source = locate("moe/rukamori/archivetune/utils/DataStore.kt").readText()
        val produceStart = source.indexOf("produceMigrations =")
        val preferenceStoreStart = source.indexOf("object PreferenceStore")

        assertTrue("produceMigrations not found in DataStore.kt", produceStart >= 0)
        assertTrue("PreferenceStore not found after produceMigrations", preferenceStoreStart > produceStart)
        val migrationsBlock = source.substring(produceStart, preferenceStoreStart)
        assertTrue(
            "Context.dataStore must register LegacyPinnedPlaylistsDataMigration in produceMigrations",
            migrationsBlock.contains("LegacyPinnedPlaylistsDataMigration"),
        )
    }

    @Test
    fun `PlaylistMenu computes next shelf from live DataStore state inside launchEdit`() {
        val source = locate("moe/rukamori/archivetune/ui/menu/PlaylistMenu.kt").readText()
        val pinSectionStart = source.indexOf("Vibra: pin/unpin playlist on the Profile pinned shelf")
        val nextSectionStart = source.indexOf("if (editable && autoPlaylist != true)", startIndex = pinSectionStart.coerceAtLeast(0))
        assertTrue("PlaylistMenu pin section not found", pinSectionStart >= 0)
        assertTrue("PlaylistMenu section after pin handler not found", nextSectionStart > pinSectionStart)
        val pinSection = source.substring(pinSectionStart, nextSectionStart)

        val editStart = pinSection.indexOf("PreferenceStore.launchEdit(context.dataStore)")
        assertTrue("PreferenceStore.launchEdit not found in PlaylistMenu pin handler", editStart >= 0)
        val editBlock = pinSection.substring(editStart)

        assertTrue(
            "PlaylistMenu must decode live this[ProfilePinnedShelfKey] inside launchEdit",
            editBlock.contains("decodePinnedShelf(this[ProfilePinnedShelfKey].orEmpty())"),
        )
        assertTrue(
            "PlaylistMenu must mark LegacyPinnedPlaylistsMigratedKey = true inside launchEdit",
            editBlock.contains("this[LegacyPinnedPlaylistsMigratedKey] = true"),
        )
    }

    @Test
    fun `ProfileLibrarySection marks LegacyPinnedPlaylistsMigratedKey on shelf commit`() {
        val source = locate("app/vibra/ui/profile/ProfileLibrarySection.kt").readText()
        val controllerStart = source.indexOf("internal fun rememberPinnedShelfController")
        val nextFunStart = source.indexOf("private fun Modifier.statsLowerLayer", startIndex = controllerStart.coerceAtLeast(0))
        assertTrue("rememberPinnedShelfController not found", controllerStart >= 0)
        assertTrue("statsLowerLayer not found after rememberPinnedShelfController", nextFunStart > controllerStart)
        val controllerBlock = source.substring(controllerStart, nextFunStart)
        val editStart = controllerBlock.indexOf("PreferenceStore.launchEdit(context.dataStore)")
        assertTrue("PreferenceStore.launchEdit not found in rememberPinnedShelfController", editStart >= 0)
        val editBlock = controllerBlock.substring(editStart)

        assertTrue(
            "rememberPinnedShelfController commit must set LegacyPinnedPlaylistsMigratedKey = true",
            editBlock.contains("this[LegacyPinnedPlaylistsMigratedKey] = true"),
        )
    }

    @Test
    fun `BackupRestoreViewModel migrates legacy pinned playlists before merging restored settings`() {
        val source = locate("moe/rukamori/archivetune/viewmodels/BackupRestoreViewModel.kt").readText()
        val restoreSettingsIdx = source.indexOf("restore_step_restoring_settings")
        assertTrue("restore_step_restoring_settings not found", restoreSettingsIdx >= 0)
        val restoreBlock = source.substring(restoreSettingsIdx, (restoreSettingsIdx + 700).coerceAtMost(source.length))

        val migrateIdx = restoreBlock.indexOf("migrateLegacyPinnedPlaylists(")
        val editIdx = restoreBlock.indexOf("context.dataStore.edit")
        assertTrue("BackupRestoreViewModel must call migrateLegacyPinnedPlaylists before dataStore.edit", migrateIdx in 0 until editIdx)
        assertTrue(
            "BackupRestoreViewModel must guard migrateLegacyPinnedPlaylists behind includeSettings",
            restoreBlock.substring(0, editIdx).contains("if (includeSettings)"),
        )
    }
}
