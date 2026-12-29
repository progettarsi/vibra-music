/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.search

import app.vibra.modules.core.ExternalCatalogTrack
import app.vibra.ui.components.MediaCardKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchBatch3Test {
    private fun sampleItem(
        id: String,
        kind: MediaCardKind = MediaCardKind.Song,
        title: String = "Title $id",
    ): RecentSearchMediaItem =
        RecentSearchMediaItem(
            id = id,
            kind = kind,
            title = title,
            detail = "Artist",
            thumbnailUrl = "https://example.com/$id.jpg",
            timestampMs = 1_000L,
        )

    @Test
    fun `RecentSearchItemsStore loads asynchronously without blocking construction`() =
        runTest {
            val ioScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                val diskGate = CompletableDeferred<List<RecentSearchMediaItem>>()
                val persisted = listOf(sampleItem("disk1"), sampleItem("disk2"))
                val savedSnapshots = mutableListOf<List<RecentSearchMediaItem>>()

                val store =
                    RecentSearchItemsStore(
                        loadItems = { diskGate.await() },
                        saveItems = { savedSnapshots += it },
                        scope = ioScope,
                    )

                assertTrue("Initial state before IO completes must be empty", store.items.value.isEmpty())

                diskGate.complete(persisted)
                advanceUntilIdle()

                assertEquals(listOf("disk1", "disk2"), store.items.value.map { it.id })
                assertTrue("Pure load without mutations should not trigger redundant disk write", savedSnapshots.isEmpty())
            } finally {
                ioScope.cancel()
            }
        }

    @Test
    fun `RecentSearchItemsStore clearAll before initial disk load never resurrects cleared items`() =
        runTest {
            val ioScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                val diskGate = CompletableDeferred<List<RecentSearchMediaItem>>()
                val persisted = listOf(sampleItem("old1"), sampleItem("old2"))
                val savedSnapshots = mutableListOf<List<RecentSearchMediaItem>>()

                val store =
                    RecentSearchItemsStore(
                        loadItems = { diskGate.await() },
                        saveItems = { savedSnapshots += it },
                        scope = ioScope,
                    )

                store.clearAll()
                assertTrue(store.items.value.isEmpty())

                diskGate.complete(persisted)
                advanceUntilIdle()

                assertTrue("Late disk load must not resurrect items after clearAll()", store.items.value.isEmpty())
                assertEquals(1, savedSnapshots.size)
                assertTrue(savedSnapshots.last().isEmpty())
            } finally {
                ioScope.cancel()
            }
        }

    @Test
    fun `RecentSearchItemsStore record before initial disk load merges on top of loaded items`() =
        runTest {
            val ioScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                val diskGate = CompletableDeferred<List<RecentSearchMediaItem>>()
                val persisted = listOf(sampleItem("disk1"), sampleItem("disk2"))
                val savedSnapshots = mutableListOf<List<RecentSearchMediaItem>>()

                val store =
                    RecentSearchItemsStore(
                        loadItems = { diskGate.await() },
                        saveItems = { savedSnapshots += it },
                        scope = ioScope,
                    )

                store.record(sampleItem("fresh"))
                assertEquals(listOf("fresh"), store.items.value.map { it.id })

                diskGate.complete(persisted)
                advanceUntilIdle()

                assertEquals(listOf("fresh", "disk1", "disk2"), store.items.value.map { it.id })
                assertEquals(1, savedSnapshots.size)
                assertEquals(listOf("fresh", "disk1", "disk2"), savedSnapshots.last().map { it.id })
            } finally {
                ioScope.cancel()
            }
        }

    @Test
    fun `RecentSearchItemsStore remove before initial disk load prevents resurrection`() =
        runTest {
            val ioScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                val diskGate = CompletableDeferred<List<RecentSearchMediaItem>>()
                val target = sampleItem("disk1")
                val persisted = listOf(target, sampleItem("disk2"))
                val savedSnapshots = mutableListOf<List<RecentSearchMediaItem>>()

                val store =
                    RecentSearchItemsStore(
                        loadItems = { diskGate.await() },
                        saveItems = { savedSnapshots += it },
                        scope = ioScope,
                    )

                store.remove(target)
                diskGate.complete(persisted)
                advanceUntilIdle()

                assertEquals(listOf("disk2"), store.items.value.map { it.id })
                assertEquals(listOf("disk2"), savedSnapshots.last().map { it.id })
            } finally {
                ioScope.cancel()
            }
        }

    @Test
    fun `RecentSearchItemsStore clearAll then record before initial disk load preserves chronological order`() =
        runTest {
            val ioScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                val diskGate = CompletableDeferred<List<RecentSearchMediaItem>>()
                val persisted = listOf(sampleItem("old1"), sampleItem("old2"))
                val savedSnapshots = mutableListOf<List<RecentSearchMediaItem>>()

                val store =
                    RecentSearchItemsStore(
                        loadItems = { diskGate.await() },
                        saveItems = { savedSnapshots += it },
                        scope = ioScope,
                    )

                store.clearAll()
                store.record(sampleItem("afterClear"))

                diskGate.complete(persisted)
                advanceUntilIdle()

                assertEquals(listOf("afterClear"), store.items.value.map { it.id })
                assertEquals(listOf("afterClear"), savedSnapshots.last().map { it.id })
            } finally {
                ioScope.cancel()
            }
        }

    @Test
    fun `RecentSearchItemsStore post-load mutations persist and survive transient save error`() =
        runTest {
            val ioScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            try {
                var failNextSave = true
                val savedSnapshots = mutableListOf<List<RecentSearchMediaItem>>()

                val store =
                    RecentSearchItemsStore(
                        loadItems = { listOf(sampleItem("disk1")) },
                        saveItems = { payload ->
                            if (failNextSave) {
                                failNextSave = false
                                error("Transient I/O error")
                            }
                            savedSnapshots += payload
                        },
                        scope = ioScope,
                    )

                advanceUntilIdle()
                assertEquals(listOf("disk1"), store.items.value.map { it.id })

                store.record(sampleItem("first"))
                advanceUntilIdle()
                assertTrue("First write threw so no payload recorded yet", savedSnapshots.isEmpty())

                store.record(sampleItem("second"))
                advanceUntilIdle()
                assertEquals(1, savedSnapshots.size)
                assertEquals(listOf("second", "first", "disk1"), savedSnapshots.last().map { it.id })
            } finally {
                ioScope.cancel()
            }
        }

    @Test
    fun `searchArtworkEntityKey scopes keys by entity type and prevents cross-type collisions`() {
        val song =
            SongItem(
                id = "same_id",
                title = "Song",
                artists = listOf(Artist("Artist", null)),
                duration = 180,
                thumbnail = "https://img/song.jpg",
                explicit = false,
            )
        val artist = ArtistItem(id = "same_id", title = "Artist", thumbnail = "https://img/artist.jpg", shuffleEndpoint = null, radioEndpoint = null)
        val album =
            AlbumItem(
                browseId = "same_id",
                playlistId = "OLAK",
                title = "Album",
                artists = emptyList(),
                year = 2025,
                thumbnail = "https://img/album.jpg",
                explicit = false,
            )
        val playlist =
            PlaylistItem(
                id = "same_id",
                title = "Playlist",
                author = null,
                songCountText = null,
                thumbnail = "https://img/pl.jpg",
                playEndpoint = null,
                shuffleEndpoint = null,
                radioEndpoint = null,
            )
        val external =
            ExternalCatalogTrack(
                moduleId = "mod1",
                moduleName = "Mod",
                trackId = "same_id",
                title = "Ext",
                artist = "ExtArtist",
                album = null,
                durationMs = 120_000L,
                artworkUrl = null,
            )
        val recent = sampleItem(id = "same_id", kind = MediaCardKind.Artist)

        val keys =
            listOf(
                searchArtworkEntityKey(song),
                searchArtworkEntityKey(artist),
                searchArtworkEntityKey(album),
                searchArtworkEntityKey(playlist),
                searchArtworkEntityKey(external),
                searchArtworkEntityKey(recent),
            )

        assertEquals(keys.size, keys.toSet().size)
        assertEquals("SongItem:same_id", searchArtworkEntityKey(song))
        assertEquals("ArtistItem:same_id", searchArtworkEntityKey(artist))
        assertEquals("AlbumItem:same_id", searchArtworkEntityKey(album))
        assertEquals("PlaylistItem:same_id", searchArtworkEntityKey(playlist))
        assertEquals("ext:mod1:same_id", searchArtworkEntityKey(external))
        assertEquals("recent:Artist:same_id", searchArtworkEntityKey(recent))
        assertNotEquals(searchArtworkEntityKey(song), searchArtworkEntityKey(artist))
    }

    @Test
    fun `shouldShowSearchMoodGrid hides mood cards on paginated filtered tabs and typing view`() {
        assertTrue(shouldShowSearchMoodGrid(SearchPresentationMode.Idle, hasActiveCategoryFilter = false))
        assertTrue(shouldShowSearchMoodGrid(SearchPresentationMode.ClassicResults, hasActiveCategoryFilter = false))
        assertFalse(shouldShowSearchMoodGrid(SearchPresentationMode.ClassicResults, hasActiveCategoryFilter = true))
        assertFalse(shouldShowSearchMoodGrid(SearchPresentationMode.TypingWithoutTopResult, hasActiveCategoryFilter = false))
        assertFalse(shouldShowSearchMoodGrid(SearchPresentationMode.TypingWithoutTopResult, hasActiveCategoryFilter = true))
    }
}
