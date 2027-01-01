/*
 * Vibra (2026) — deterministic unit tests for Offline-First Library hardening:
 * 1. Network errors, standby sync failures, and anomalous empty/truncated remote payloads never
 *    wipe or empty the observed Room-backed library state.
 * 2. LibraryReadinessTracker prevents premature "empty library" flashes while other Room queries
 *    are still settling.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.library

import app.vibra.domain.library.LibraryFacade
import app.vibra.ui.library.LibraryReadinessTracker
import app.vibra.ui.library.VibraLibraryViewModel
import app.vibra.ui.library.resilientLibraryFlow
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import moe.rukamori.archivetune.db.entities.Album
import moe.rukamori.archivetune.db.entities.AlbumWithSongs
import moe.rukamori.archivetune.db.entities.Artist
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.db.entities.PlaylistEntity
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.db.entities.SongEntity
import moe.rukamori.archivetune.db.entities.SongWithStats
import moe.rukamori.archivetune.models.MediaMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class LibraryOfflineFirstHardeningTest {
    @Test
    fun fullLibraryReadinessDoesNotDependOnUnusedPreviewQueries() = runTest {
        val library = FakeOfflineLibraryFacade(
            playlistsFlow = MutableStateFlow(emptyList()),
            likedSongsFlow = MutableStateFlow(emptyList()),
            likedCountFlow = MutableStateFlow(0),
        )
        val vm = VibraLibraryViewModel(library, backgroundScope)
        runCurrent()
        assertTrue(vm.loaded.value)
        assertEquals(1, library.likedSongsFlow.subscriptionCount.value)
        assertEquals(0, library.albumPreviewFlow.subscriptionCount.value)
        assertEquals(0, library.artistPreviewFlow.subscriptionCount.value)
        val preview = backgroundScope.launch { vm.likedSongs.collect {} }
        runCurrent()
        assertEquals(2, library.likedSongsFlow.subscriptionCount.value)
        val song = Song(SongEntity(id = "s", title = "Song", liked = true), artists = emptyList())
        library.likedSongsFlow.value = listOf(song)
        runCurrent()
        assertEquals(listOf(song), vm.likedSongs.value)
        assertEquals(listOf(song), vm.allLikedSongs.value)
        preview.cancel()
        advanceTimeBy(5_001)
        assertEquals(1, library.likedSongsFlow.subscriptionCount.value)
    }

    @Test
    fun observedLibraryRetainsPersistedItemsAcrossNetworkErrorsStandbyAndAnomalousEmptyResponses() =
        runTest {
            val playlistA = Playlist(PlaylistEntity(id = "pl-1", name = "Workout"), songCount = 12, songThumbnails = emptyList())
            val playlistB = Playlist(PlaylistEntity(id = "pl-2", name = "Chill"), songCount = 8, songThumbnails = emptyList())
            val likedSong = Song(SongEntity(id = "song-1", title = "Saved Hit", liked = true), artists = emptyList())

            val fakeLibrary =
                FakeOfflineLibraryFacade(
                    playlistsFlow = MutableStateFlow(listOf(playlistA, playlistB)),
                    likedSongsFlow = MutableStateFlow(listOf(likedSong)),
                    likedCountFlow = MutableStateFlow(1),
                )
            val viewModel = VibraLibraryViewModel(fakeLibrary, backgroundScope)
            runCurrent()

            // Initial persisted Room data is visible immediately.
            assertEquals(listOf(playlistA, playlistB), viewModel.playlists.value)
            assertEquals(listOf(likedSong), viewModel.allLikedSongs.value)
            assertTrue(viewModel.loaded.value)

            // Simulate anomalous empty & truncated non-authoritative sync responses (e.g. standby/network glitch):
            // Anti-wipe guard MUST reject all destructive removals, including small 5 -> 1 playlist drops.
            assertFalse(
                "Empty remote response must NEVER wipe local playlists",
                LibrarySyncAntiWipeGuard.shouldAllowStaleRemoval(
                    localCount = 2,
                    remoteCount = 0,
                    staleCount = 2,
                    authoritative = false,
                ),
            )
            assertFalse(
                "Severe truncation on small library (5 -> 1) must be blocked",
                LibrarySyncAntiWipeGuard.shouldAllowStaleRemoval(
                    localCount = 5,
                    remoteCount = 1,
                    staleCount = 4,
                    authoritative = false,
                ),
            )
            assertFalse(
                "Unverified authoritative sync must NEVER wipe local library",
                LibrarySyncAntiWipeGuard.shouldAllowStaleRemoval(
                    localCount = 2,
                    remoteCount = 0,
                    staleCount = 2,
                    authoritative = true,
                    sessionVerified = false,
                ),
            )

            // Simulate a Room flow failing after valid emission -> resilientLibraryFlow preserves last good snapshot.
            val failNow = AtomicBoolean(false)
            val flakyRoomFlow =
                flow {
                    emit(listOf(playlistA, playlistB))
                    if (failNow.get()) throw IOException("SQLITE_IOERR during standby")
                }.resilientLibraryFlow(maxRetries = 2L, retryDelayBaseMs = 50L)

            failNow.set(true)
            val observed = flakyRoomFlow.stateIn(backgroundScope, SharingStarted.Eagerly, emptyList())
            advanceTimeBy(500L)
            runCurrent()

            assertEquals(
                "Observed library must remain intact after sync/DB errors (zero disappearances)",
                listOf(playlistA, playlistB),
                observed.value,
            )
            assertEquals(listOf(playlistA, playlistB), viewModel.playlists.value)
            assertEquals(listOf(likedSong), viewModel.allLikedSongs.value)
        }

    @Test
    fun readinessTrackerPreventsPrematureEmptyFlashUntilAllPrimaryStreamsSettleOrAnyHasData() {
        val tracker = LibraryReadinessTracker()
        assertFalse(tracker.loaded.value)

        // Albums finishes first with emptyList() while playlists/liked/artists are still querying.
        tracker.onEmission(LibraryReadinessTracker.BIT_ALBUMS, isNonEmpty = false)
        assertFalse("Empty albums alone must NOT mark the whole library as loaded+empty", tracker.loaded.value)

        // Artists also empty -> still waiting on playlists & liked songs.
        tracker.onEmission(LibraryReadinessTracker.BIT_ARTISTS, isNonEmpty = false)
        assertFalse(tracker.loaded.value)

        // Playlists arrives with real data -> immediately marks loaded = true!
        tracker.onEmission(LibraryReadinessTracker.BIT_PLAYLISTS, isNonEmpty = true)
        assertTrue(tracker.loaded.value)

        // Genuinely empty library: becomes loaded once all 4 primary streams have settled.
        val emptyTracker = LibraryReadinessTracker()
        emptyTracker.onEmission(LibraryReadinessTracker.BIT_PLAYLISTS, isNonEmpty = false)
        emptyTracker.onEmission(LibraryReadinessTracker.BIT_LIKED, isNonEmpty = false)
        emptyTracker.onEmission(LibraryReadinessTracker.BIT_ALBUMS, isNonEmpty = false)
        assertFalse(emptyTracker.loaded.value)
        emptyTracker.onEmission(LibraryReadinessTracker.BIT_ARTISTS, isNonEmpty = false)
        assertTrue(emptyTracker.loaded.value)
    }

    private class FakeOfflineLibraryFacade(
        val playlistsFlow: MutableStateFlow<List<Playlist>>,
        val likedSongsFlow: MutableStateFlow<List<Song>>,
        val likedCountFlow: MutableStateFlow<Int>,
    ) : LibraryFacade {
        override fun playlistsByUpdatedDateAsc(): Flow<List<Playlist>> = playlistsFlow
        override fun likedSongsPreview(): Flow<List<Song>> = likedSongsFlow
        override fun allLikedSongs(): Flow<List<Song>> = likedSongsFlow
        override fun likedSongsCount(): Flow<Int> = likedCountFlow
        override fun mostPlayedSongs(fromTimeStamp: Long, limit: Int): Flow<List<Song>> = MutableStateFlow(emptyList())
        override fun mostPlayedSongsStats(fromTimeStamp: Long, limit: Int): Flow<List<SongWithStats>> = MutableStateFlow(emptyList())
        override fun mostPlayedArtists(fromTimeStamp: Long, limit: Int): Flow<List<Artist>> = MutableStateFlow(emptyList())
        override fun mostPlayedAlbums(fromTimeStamp: Long, limit: Int): Flow<List<Album>> = MutableStateFlow(emptyList())
        val albumPreviewFlow = MutableStateFlow(emptyList<Album>())
        val artistPreviewFlow = MutableStateFlow(emptyList<Artist>())
        override fun albumsPreview(): Flow<List<Album>> = albumPreviewFlow
        override fun allAlbums(): Flow<List<Album>> = MutableStateFlow(emptyList())
        override fun artistsPreview(): Flow<List<Artist>> = artistPreviewFlow
        override fun allArtists(): Flow<List<Artist>> = MutableStateFlow(emptyList())
        override fun distinctListeningEpochDays(): Flow<List<Long>> = MutableStateFlow(emptyList())
        override fun listeningEventsSince(fromTimeStamp: Long): Flow<List<app.vibra.ui.profile.ListeningEventPoint>> = MutableStateFlow(emptyList())
        override fun songFirstSeenMap(): Flow<Map<String, Long>> = MutableStateFlow(emptyMap())
        override suspend fun getAlbumWithSongs(albumId: String): AlbumWithSongs? = null
        override suspend fun getPlaylistSongs(playlistId: String): List<Song> = emptyList()
        override suspend fun getBlockedArtistIds(): Set<String> = emptySet()
        override suspend fun getDownloadedSongs(): List<Song> = emptyList()
        override suspend fun ensureSongInserted(metadata: MediaMetadata) = Unit
        override fun recordSearchQuery(query: String) = Unit
    }
}
