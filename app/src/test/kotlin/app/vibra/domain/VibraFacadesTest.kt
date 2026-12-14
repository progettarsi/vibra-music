/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.domain

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.SavedStateHandle
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import app.cash.turbine.test
import app.vibra.domain.library.LibraryFacade
import app.vibra.domain.playback.PlaybackFacade
import app.vibra.domain.settings.SettingsRepository
import app.vibra.playback.PlaybackAttempt
import app.vibra.playback.PlaybackAttemptPhase
import app.vibra.playback.QueueEntry
import app.vibra.ui.library.VibraLibraryViewModel
import app.vibra.ui.library.VibraStatsViewModel
import app.vibra.ui.player.snapshotMiniNowPlaying
import app.vibra.ui.profile.StatsPeriod
import java.lang.reflect.Proxy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.db.entities.Album
import moe.rukamori.archivetune.db.entities.AlbumWithSongs
import moe.rukamori.archivetune.db.entities.Artist
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.db.entities.PlaylistEntity
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.db.entities.SongEntity
import moe.rukamori.archivetune.db.entities.SongWithStats
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.playback.QueueRemoval
import moe.rukamori.archivetune.playback.SleepTimer
import moe.rukamori.archivetune.playback.queues.Queue
import moe.rukamori.archivetune.ui.player.QueueDragInfo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VibraFacadesTest {
    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After
    fun tearDown() {
        testScope.cancel()
    }

    @Test
    fun libraryViewModelStreamsFromLibraryFacade() =
        runBlocking {
            val fakeLibrary = FakeLibraryFacade()
            val viewModel = VibraLibraryViewModel(fakeLibrary, testScope)

            viewModel.likedCount.test {
                assertEquals(0, awaitItem())
                fakeLibrary.likedCountFlow.value = 42
                assertEquals(42, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }

            viewModel.playlists.test {
                assertEquals(emptyList<Playlist>(), awaitItem())
                val playlist =
                    Playlist(
                        playlist = PlaylistEntity(id = "p1", name = "Preferiti"),
                        songCount = 3,
                        songThumbnails = emptyList(),
                    )
                fakeLibrary.playlistsFlow.value = listOf(playlist)
                assertEquals(listOf(playlist), awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun statsViewModelSwitchesPeriodAndQueriesUpdatedTimestamp() =
        runBlocking {
            val fakeLibrary = FakeLibraryFacade()
            val sampleSong =
                Song(
                    song = SongEntity(id = "s1", title = "Track 1"),
                    artists = emptyList(),
                )
            fakeLibrary.mostPlayedSongsFlow.value = listOf(sampleSong)
            val viewModel = VibraStatsViewModel(fakeLibrary, SavedStateHandle(), testScope)

            viewModel.songs.test {
                // Default Week -> stateIn emits initial emptyList or upstream list immediately
                val first = awaitItem()
                if (first.isEmpty()) {
                    assertEquals(listOf(sampleSong), awaitItem())
                } else {
                    assertEquals(listOf(sampleSong), first)
                }

                viewModel.select(StatsPeriod.AllTime)
                assertEquals(StatsPeriod.AllTime, viewModel.period.value)
                assertTrue(fakeLibrary.recordedSongTimestamps.contains(0L))

                viewModel.select(StatsPeriod.Month)
                assertEquals(StatsPeriod.Month, viewModel.period.value)
                assertTrue(fakeLibrary.recordedSongTimestamps.last() > 0L)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun settingsRepositoryContractSupportsReadWriteAndPrefixObservation() =
        runBlocking {
            val settings = InMemorySettingsRepository()
            val toggleKey = booleanPreferencesKey("vibraReorderWobble")
            val coverP1 = stringPreferencesKey("playlistCoverStyle:p1")
            val unrelatedKey = stringPreferencesKey("otherSetting")

            assertTrue(settings.currentOrDefault(toggleKey, true))

            settings.observe(toggleKey, true).test {
                assertTrue(awaitItem())
                settings.set(toggleKey, false)
                assertFalse(awaitItem())
                cancelAndIgnoreRemainingEvents()
            }

            settings.observeStringsByPrefix("playlistCoverStyle:").test {
                assertEquals(emptyMap<String, String>(), awaitItem())
                settings.set(unrelatedKey, "ignored")
                expectNoEvents()
                settings.set(coverP1, "Star")
                assertEquals(mapOf("p1" to "Star"), awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun playbackFacadeSnapshotComputesBufferingOnlyWhenPlayRequested() {
        val playback = FakePlaybackFacade()
        playback.playbackState.value = Player.STATE_BUFFERING
        playback.playWhenReady.value = false
        assertFalse(playback.snapshotMiniNowPlaying().isBuffering)

        playback.playWhenReady.value = true
        assertTrue(playback.snapshotMiniNowPlaying().isBuffering)
        assertTrue(playback.snapshotMiniNowPlaying().isResolvingOrBuffering)
        assertTrue(playback.snapshotMiniNowPlaying().playWhenReady)

        playback.playbackState.value = Player.STATE_READY
        assertFalse(playback.snapshotMiniNowPlaying().isBuffering)
        assertFalse(playback.snapshotMiniNowPlaying().isResolvingOrBuffering)

        playback.playbackAttempt.value = PlaybackAttempt(phase = PlaybackAttemptPhase.RECOVERING)
        assertTrue(playback.snapshotMiniNowPlaying().isBuffering)
        assertTrue(playback.snapshotMiniNowPlaying().isResolvingOrBuffering)

        playback.playWhenReady.value = false
        assertFalse(playback.snapshotMiniNowPlaying().isBuffering)
        assertFalse(playback.snapshotMiniNowPlaying().playWhenReady)
    }

    private class FakeLibraryFacade : LibraryFacade {
        val playlistsFlow = MutableStateFlow<List<Playlist>>(emptyList())
        val likedSongsFlow = MutableStateFlow<List<Song>>(emptyList())
        val likedCountFlow = MutableStateFlow(0)
        val mostPlayedSongsFlow = MutableStateFlow<List<Song>>(emptyList())
        val mostPlayedSongsStatsFlow = MutableStateFlow<List<SongWithStats>>(emptyList())
        val mostPlayedArtistsFlow = MutableStateFlow<List<Artist>>(emptyList())
        val mostPlayedAlbumsFlow = MutableStateFlow<List<Album>>(emptyList())
        val albumsFlow = MutableStateFlow<List<Album>>(emptyList())
        val artistsFlow = MutableStateFlow<List<Artist>>(emptyList())
        val recordedSongTimestamps = mutableListOf<Long>()

        override fun playlistsByUpdatedDateAsc(): Flow<List<Playlist>> = playlistsFlow
        override fun likedSongsPreview(): Flow<List<Song>> = likedSongsFlow
        override fun likedSongsCount(): Flow<Int> = likedCountFlow
        override fun mostPlayedSongs(fromTimeStamp: Long, limit: Int): Flow<List<Song>> {
            recordedSongTimestamps.add(fromTimeStamp)
            return mostPlayedSongsFlow
        }
        override fun mostPlayedSongsStats(fromTimeStamp: Long, limit: Int): Flow<List<SongWithStats>> = mostPlayedSongsStatsFlow
        override fun mostPlayedArtists(fromTimeStamp: Long, limit: Int): Flow<List<Artist>> = mostPlayedArtistsFlow
        override fun mostPlayedAlbums(fromTimeStamp: Long, limit: Int): Flow<List<Album>> = mostPlayedAlbumsFlow
        override fun albumsPreview(): Flow<List<Album>> = albumsFlow
        override fun artistsPreview(): Flow<List<Artist>> = artistsFlow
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

    private class InMemorySettingsRepository : SettingsRepository {
        private val store = MutableStateFlow<Map<String, Any?>>(emptyMap())

        @Suppress("UNCHECKED_CAST")
        override fun <T> observe(key: Preferences.Key<T>, defaultValue: T): Flow<T> =
            store.map { map -> (map[key.name] as? T) ?: defaultValue }.distinctUntilChanged()

        override fun observeStringsByPrefix(prefix: String): Flow<Map<String, String>> =
            store
                .map { map ->
                    map.entries.mapNotNull { (name, value) ->
                        if (name.startsWith(prefix) && value is String) {
                            name.removePrefix(prefix) to value
                        } else {
                            null
                        }
                    }.toMap()
                }
                .distinctUntilChanged()

        @Suppress("UNCHECKED_CAST")
        override fun <T> currentOrDefault(key: Preferences.Key<T>, defaultValue: T): T =
            (store.value[key.name] as? T) ?: defaultValue

        override fun <T> set(key: Preferences.Key<T>, value: T) {
            store.update { current -> current + (key.name to value) }
        }
    }

    private class FakePlaybackFacade : PlaybackFacade {
        override val isDisposed: Boolean = false
        override val player: Player =
            Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, _, _ -> null } as Player
        override val sleepTimer: SleepTimer by lazy { error("Unused in snapshot test") }

        override val mediaMetadata = MutableStateFlow<MediaMetadata?>(null)
        override val resolvedMediaMetadata = MutableStateFlow<MediaMetadata?>(null)
        override val isPlaying = MutableStateFlow(false)
        override val playbackState = MutableStateFlow(Player.STATE_IDLE)
        override val playbackAttempt = MutableStateFlow(PlaybackAttempt())
        override val playWhenReady = MutableStateFlow(false)
        override val isResolvingOrBuffering = MutableStateFlow(false)
        override val repeatMode = MutableStateFlow(Player.REPEAT_MODE_OFF)
        override val shuffleModeEnabled = MutableStateFlow(false)
        override val canSkipPrevious = MutableStateFlow(false)
        override val canSkipNext = MutableStateFlow(false)
        override val queueTitle = MutableStateFlow<String?>(null)
        override val queueRows = MutableStateFlow<List<QueueEntry>>(emptyList())
        override val currentWindowIndex = MutableStateFlow(-1)
        override val currentSong = MutableStateFlow<Song?>(null)
        override val error = MutableStateFlow<PlaybackException?>(null)
        override val activePlaybackQuality = MutableStateFlow<app.vibra.playback.ActivePlaybackQualityState?>(null)
        override val autoDjTransition = MutableStateFlow(app.vibra.domain.playback.AutoDjVisualTransition())

        override fun playQueue(queue: Queue) = Unit
        override fun togglePlayPause() = Unit
        override fun seekTo(positionMs: Long) = Unit
        override fun seekToNext() = Unit
        override fun seekToPrevious() = Unit
        override fun skipBySwipe(forward: Boolean) = Unit
        override fun toggleRepeatMode() = Unit
        override fun setShuffleModeEnabled(enabled: Boolean) = Unit
        override fun toggleLike() = Unit
        override fun startRadioSeamlessly() = Unit
        override fun startSleepTimer(minutes: Int) = Unit
        override fun hasNextMediaItem(): Boolean = false
        override fun retryPlayback() = Unit
        override fun dismissPlaybackError() = Unit
        override fun requestArtworkVideo(mediaId: String) = Unit
        override fun seekToEntry(uid: Long) = Unit
        override fun commitLogicalDrag(windows: List<QueueEntry>, drag: QueueDragInfo): Boolean = false
        override fun removeQueueEntries(entries: List<QueueEntry>): QueueRemoval? = null
        override fun restoreQueueItems(removal: QueueRemoval): Boolean = false
        override fun discardQueueRemoval(removal: QueueRemoval) = Unit
        override fun addToQueue(items: List<androidx.media3.common.MediaItem>, onInserted: (List<Long>) -> Unit) = Unit
        override fun playNext(items: List<androidx.media3.common.MediaItem>, onInserted: (List<Long>) -> Unit) = Unit
        override fun undoQueueInsertion(uids: List<Long>): Boolean = false
    }
}
