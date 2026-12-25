/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.library

import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.ReadScope
import androidx.datastore.core.Storage
import androidx.datastore.core.StorageConnection
import androidx.datastore.core.WriteScope
import androidx.datastore.core.createSingleProcessCoordinator
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.backup.BackupArchiveRepository
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicReference

class LegacyPinnedPlaylistsMigrationTest {
    /**
     * In-memory [Storage] backed by real [PreferencesSerializer] protobuf bytes so [DataStoreFactory]
     * exercises the exact `DataStoreImpl` + `DataMigrationInitializer` lifecycle across simulated
     * restarts without hitting Windows `File.renameTo` overwrite limits in `FileStorage`.
     */
    private class ByteBackedPreferencesStorage(
        private val bytesRef: AtomicReference<ByteArray?> = AtomicReference(null),
    ) : Storage<Preferences> {
        override fun createConnection(): StorageConnection<Preferences> =
            object : StorageConnection<Preferences> {
                override val coordinator = createSingleProcessCoordinator("in-memory-pinned-shelf-test")

                private suspend fun readCurrent(): Preferences {
                    val raw = bytesRef.get() ?: return emptyPreferences()
                    val buffer = Buffer().write(raw)
                    return PreferencesSerializer.readFrom(buffer)
                }

                override suspend fun <R> readScope(block: suspend ReadScope<Preferences>.(locked: Boolean) -> R): R =
                    block(
                        object : ReadScope<Preferences> {
                            override suspend fun readData(): Preferences = readCurrent()

                            override fun close() {}
                        },
                        false,
                    )

                override suspend fun writeScope(block: suspend WriteScope<Preferences>.() -> Unit) {
                    block(
                        object : WriteScope<Preferences> {
                            override suspend fun readData(): Preferences = readCurrent()

                            override suspend fun writeData(value: Preferences) {
                                val buffer = Buffer()
                                PreferencesSerializer.writeTo(value, buffer)
                                bytesRef.set(buffer.readByteArray())
                            }

                            override fun close() {}
                        },
                    )
                }

                override fun close() {}
            }
    }

    private fun openDataStore(
        bytesRef: AtomicReference<ByteArray?>,
        scope: CoroutineScope,
        withMigration: Boolean,
    ): DataStore<Preferences> =
        DataStoreFactory.create(
            storage = ByteBackedPreferencesStorage(bytesRef),
            migrations = if (withMigration) listOf(LegacyPinnedPlaylistsDataMigration) else emptyList(),
            scope = scope,
        )

    @Test
    fun migratesLegacyPinnedPlaylistsPreservingOrderAndCompactLayout() {
        val legacy = preferencesOf(PinnedPlaylistsKey to "pl-1\npl-2\npl-3")

        assertTrue(shouldMigrateLegacyPinnedPlaylists(legacy))
        val migrated = migrateLegacyPinnedPlaylists(legacy)

        assertFalse(shouldMigrateLegacyPinnedPlaylists(migrated))
        assertEquals(true, migrated[LegacyPinnedPlaylistsMigratedKey])

        val shelf = decodePinnedShelf(migrated[ProfilePinnedShelfKey].orEmpty())
        assertEquals(
            listOf(
                PinnedShelfEntry(PinnedItemKind.Playlist, "pl-1", PinnedTileSize.Compact),
                PinnedShelfEntry(PinnedItemKind.Playlist, "pl-2", PinnedTileSize.Compact),
                PinnedShelfEntry(PinnedItemKind.Playlist, "pl-3", PinnedTileSize.Compact),
            ),
            shelf,
        )
        assertEquals(listOf("pl-1", "pl-2", "pl-3"), decodePinnedPlaylists(migrated[PinnedPlaylistsKey].orEmpty()))

        // Verify 1, 2, and 3 migrated entries pack cleanly with zero orphan cells.
        for (count in 1..3) {
            val placed = layoutPinnedShelf(shelf.take(count)) { it }
            var col = 0
            for (tile in placed) {
                assertTrue(tile.effectiveSpan == 1 || tile.effectiveSpan == 2)
                assertTrue("Orphan gap detected", col + tile.effectiveSpan <= 2)
                col = (col + tile.effectiveSpan) % 2
            }
            assertEquals("Trailing orphan gap for count=$count", 0, col)
        }
    }

    @Test
    fun trimsDeduplicatesDropsMalformedAndCapsAtMaxPinnedShelfItems() {
        val rawIds =
            listOf(
                "",
                "   ",
                "  pl-1  ",
                "pl-2",
                "pl-1",
                "bad\tid",
                "bad\nid",
                "bad\rid",
            ) + (3..15).map { "pl-$it" }

        val entries = migrateLegacyPinnedPlaylistIdsToShelfEntries(rawIds)
        assertEquals(MaxPinnedShelfItems, entries.size)
        assertEquals((1..MaxPinnedShelfItems).map { "pl-$it" }, entries.map { it.id })
        assertTrue(entries.all { it.kind == PinnedItemKind.Playlist && it.size == PinnedTileSize.Compact })
        assertEquals(entries, decodePinnedShelf(encodePinnedShelf(entries)))
    }

    @Test
    fun freshInstallDoesNotPopulateShelfAndMarksMigrated() {
        val empty = emptyPreferences()

        assertTrue(shouldMigrateLegacyPinnedPlaylists(empty))
        val migrated = migrateLegacyPinnedPlaylists(empty)

        assertFalse(shouldMigrateLegacyPinnedPlaylists(migrated))
        assertEquals(true, migrated[LegacyPinnedPlaylistsMigratedKey])
        assertNull(migrated[ProfilePinnedShelfKey])
        assertNull(migrated[PinnedPlaylistsKey])
    }

    @Test
    fun existingNonEmptyShelfIsPreservedWithoutMergingStaleLegacyPins() {
        val existingShelf = encodePinnedShelf(listOf(PinnedShelfEntry(PinnedItemKind.Album, "alb-1", PinnedTileSize.Wide)))
        val prefs =
            preferencesOf(
                ProfilePinnedShelfKey to existingShelf,
                PinnedPlaylistsKey to "legacy-pl-1\nlegacy-pl-2",
            )

        val migrated = migrateLegacyPinnedPlaylists(prefs)
        assertEquals(existingShelf, migrated[ProfilePinnedShelfKey])
        assertEquals(true, migrated[LegacyPinnedPlaylistsMigratedKey])
    }

    @Test
    fun voluntarilyEmptiedShelfDoesNotReimportStaleLegacyPins() {
        val prefs =
            preferencesOf(
                ProfilePinnedShelfKey to "",
                PinnedPlaylistsKey to "stale-pl-1\nstale-pl-2",
            )

        val migrated = migrateLegacyPinnedPlaylists(prefs)
        assertEquals("", migrated[ProfilePinnedShelfKey])
        assertEquals(true, migrated[LegacyPinnedPlaylistsMigratedKey])
    }

    @Test
    fun legacyCustomizedFlagPreventsReimportEvenWithoutShelfKey() {
        val prefs =
            preferencesOf(
                LegacyProfilePinnedShelfCustomizedKey to true,
                PinnedPlaylistsKey to "stale-pl-1",
            )

        val migrated = migrateLegacyPinnedPlaylists(prefs)
        assertNull(migrated[ProfilePinnedShelfKey])
        assertEquals(true, migrated[LegacyPinnedPlaylistsMigratedKey])
    }

    @Test
    fun migrationIsIdempotentAndNeverReimportsAfterMarkerIsSet() {
        val initial = preferencesOf(PinnedPlaylistsKey to "pl-1\npl-2")
        val once = migrateLegacyPinnedPlaylists(initial)
        val twice = migrateLegacyPinnedPlaylists(once)
        assertEquals(once, twice)

        // Even if shelf is later emptied and stale legacy pins were somehow present, marker blocks re-import.
        val emptied =
            preferencesOf(
                ProfilePinnedShelfKey to "",
                PinnedPlaylistsKey to "pl-1",
                LegacyPinnedPlaylistsMigratedKey to true,
            )
        assertFalse(shouldMigrateLegacyPinnedPlaylists(emptied))
        assertEquals(emptied, migrateLegacyPinnedPlaylists(emptied))
    }

    @Test
    fun migratedMarkerKeyIsPortableForSettingsBackupOnly() {
        assertTrue(
            BackupArchiveRepository.shouldIncludePreference(
                LegacyPinnedPlaylistsMigratedKey.name,
                includeSettings = true,
                includeAccount = false,
            ),
        )
        assertFalse(
            BackupArchiveRepository.shouldIncludePreference(
                LegacyPinnedPlaylistsMigratedKey.name,
                includeSettings = false,
                includeAccount = true,
            ),
        )
    }

    @Test
    fun dataStoreMigrationRunsBeforeFirstReadAndDoesNotReimportAfterManualUnpin() = runBlocking {
        val persistedBytes = AtomicReference<ByteArray?>(null)

        // 1. Seed a legacy DataStore with only PinnedPlaylistsKey.
        val seedScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val seedStore = openDataStore(persistedBytes, seedScope, withMigration = false)
            seedStore.edit { prefs ->
                prefs[PinnedPlaylistsKey] = "pl-alpha\npl-beta\npl-alpha"
            }
        } finally {
            seedScope.cancel()
        }

        // 2. Reopen with LegacyPinnedPlaylistsDataMigration: first read must see migrated entries.
        val migratedScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val migratedStore = openDataStore(persistedBytes, migratedScope, withMigration = true)
            val firstRead = migratedStore.data.first()
            assertEquals(true, firstRead[LegacyPinnedPlaylistsMigratedKey])
            assertEquals(
                listOf("pl-alpha", "pl-beta"),
                decodePinnedShelf(firstRead[ProfilePinnedShelfKey].orEmpty()).map { it.id },
            )
            assertEquals("pl-alpha\npl-beta", firstRead[PinnedPlaylistsKey])

            // 3. User voluntarily empties shelf (even if stale legacy key were left behind).
            migratedStore.edit { prefs ->
                prefs[ProfilePinnedShelfKey] = ""
                prefs[PinnedPlaylistsKey] = "pl-alpha"
            }
        } finally {
            migratedScope.cancel()
        }

        // 4. Reopen again: shelf must stay empty and never re-import.
        val reopenScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val reopenStore = openDataStore(persistedBytes, reopenScope, withMigration = true)
            val afterReopen = reopenStore.data.first()
            assertEquals("", afterReopen[ProfilePinnedShelfKey])
            assertEquals(true, afterReopen[LegacyPinnedPlaylistsMigratedKey])
        } finally {
            reopenScope.cancel()
        }
    }

    @Test
    fun dataStoreMigrationRunsBeforeFirstEditPreventingPlaylistMenuOverwrite() = runBlocking {
        val persistedBytes = AtomicReference<ByteArray?>(null)

        val seedScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val seedStore = openDataStore(persistedBytes, seedScope, withMigration = false)
            seedStore.edit { prefs ->
                prefs[PinnedPlaylistsKey] = "legacy-1\nlegacy-2"
            }
        } finally {
            seedScope.cancel()
        }

        // Immediately execute an edit (like PlaylistMenu pinning a new playlist) without any prior read.
        val editScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store = openDataStore(persistedBytes, editScope, withMigration = true)
            store.edit { prefs ->
                val currentShelf = decodePinnedShelf(prefs[ProfilePinnedShelfKey].orEmpty())
                val nextShelf = pinShelfItem(currentShelf, PinnedItemKind.Playlist, "new-3")
                prefs[ProfilePinnedShelfKey] = encodePinnedShelf(nextShelf)
                prefs[PinnedPlaylistsKey] =
                    encodePinnedPlaylists(
                        nextShelf
                            .asSequence()
                            .filter { it.kind == PinnedItemKind.Playlist }
                            .map { it.id }
                            .toList(),
                    )
                prefs[LegacyPinnedPlaylistsMigratedKey] = true
            }

            val finalPrefs = store.data.first()
            assertEquals(
                listOf("legacy-1", "legacy-2", "new-3"),
                decodePinnedShelf(finalPrefs[ProfilePinnedShelfKey].orEmpty()).map { it.id },
            )
            assertEquals(
                listOf("legacy-1", "legacy-2", "new-3"),
                decodePinnedPlaylists(finalPrefs[PinnedPlaylistsKey].orEmpty()),
            )
        } finally {
            editScope.cancel()
        }
    }

    @Test
    fun restoringLegacyBackupOntoMigratedDeviceMigratesBackupPinsAndRespectsPre6f9bc74EmptyShelf() = runBlocking {
        val persistedBytes = AtomicReference<ByteArray?>(null)

        // Device already ran the new version and has migrated marker + old device pin.
        val initialScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store = openDataStore(persistedBytes, initialScope, withMigration = true)
            store.edit { prefs ->
                prefs[ProfilePinnedShelfKey] =
                    encodePinnedShelf(listOf(PinnedShelfEntry(PinnedItemKind.Playlist, "device-old", PinnedTileSize.Compact)))
                prefs[PinnedPlaylistsKey] = "device-old"
                prefs[LegacyPinnedPlaylistsMigratedKey] = true
            }

            // 1. Restore a legacy backup (only PinnedPlaylistsKey, no shelf key, no migration marker).
            val legacyBackup = preferencesOf(PinnedPlaylistsKey to "backup-1\nbackup-2")
            val normalizedLegacy = migrateLegacyPinnedPlaylists(legacyBackup)
            store.edit { prefs -> prefs += normalizedLegacy }
        } finally {
            initialScope.cancel()
        }

        val afterLegacyRestoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store = openDataStore(persistedBytes, afterLegacyRestoreScope, withMigration = true)
            val prefs = store.data.first()
            assertEquals(
                listOf("backup-1", "backup-2"),
                decodePinnedShelf(prefs[ProfilePinnedShelfKey].orEmpty()).map { it.id },
            )
            assertEquals(true, prefs[LegacyPinnedPlaylistsMigratedKey])

            // 2. Restore a pre-6f9bc74 backup where user voluntarily emptied the shelf.
            val emptiedPre6f9bc74Backup =
                preferencesOf(
                    ProfilePinnedShelfKey to "",
                    LegacyProfilePinnedShelfCustomizedKey to true,
                    PinnedPlaylistsKey to "stale-backup-pl",
                )
            val normalizedEmptied = migrateLegacyPinnedPlaylists(emptiedPre6f9bc74Backup)
            store.edit { it += normalizedEmptied }
        } finally {
            afterLegacyRestoreScope.cancel()
        }

        val finalScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store = openDataStore(persistedBytes, finalScope, withMigration = true)
            val prefs = store.data.first()
            assertEquals("", prefs[ProfilePinnedShelfKey])
            assertEquals(true, prefs[LegacyPinnedPlaylistsMigratedKey])
        } finally {
            finalScope.cancel()
        }
    }
}
