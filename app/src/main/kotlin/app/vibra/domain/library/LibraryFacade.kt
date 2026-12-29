/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.domain.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import app.vibra.algo.db.AlgoSongTag
import app.vibra.algo.features.FeatureFetcher
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.LocalDatabase
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.Album
import moe.rukamori.archivetune.db.entities.AlbumWithSongs
import moe.rukamori.archivetune.db.entities.Artist
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.db.entities.SearchHistory
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.db.entities.SongWithStats
import moe.rukamori.archivetune.models.MediaMetadata

/**
 * Domain contract that decouples the Vibra UI and ViewModels from direct [MusicDatabase] /
 * [moe.rukamori.archivetune.db.DatabaseDao] calls.
 */
@Stable
interface LibraryFacade {
    fun playlistsByUpdatedDateAsc(): Flow<List<Playlist>>
    fun likedSongsPreview(): Flow<List<Song>>
    fun allLikedSongs(): Flow<List<Song>> = likedSongsPreview()
    fun likedSongsCount(): Flow<Int>
    fun mostPlayedSongs(fromTimeStamp: Long, limit: Int): Flow<List<Song>>
    fun mostPlayedSongsStats(fromTimeStamp: Long, limit: Int): Flow<List<SongWithStats>>
    fun mostPlayedArtists(fromTimeStamp: Long, limit: Int): Flow<List<Artist>>
    fun mostPlayedAlbums(fromTimeStamp: Long, limit: Int): Flow<List<Album>>
    fun mostPlayedMusicSongs(fromTimeStamp: Long, limit: Int): Flow<List<Song>> = mostPlayedSongs(fromTimeStamp, limit)
    fun mostPlayedMusicSongsStats(fromTimeStamp: Long, limit: Int): Flow<List<SongWithStats>> = mostPlayedSongsStats(fromTimeStamp, limit)
    fun mostPlayedMusicArtists(fromTimeStamp: Long, limit: Int): Flow<List<Artist>> = mostPlayedArtists(fromTimeStamp, limit)
    fun mostPlayedMusicAlbums(fromTimeStamp: Long, limit: Int): Flow<List<Album>> = mostPlayedAlbums(fromTimeStamp, limit)
    fun albumsPreview(): Flow<List<Album>>
    fun allAlbums(): Flow<List<Album>> = albumsPreview()
    fun artistsPreview(): Flow<List<Artist>>
    fun allArtists(): Flow<List<Artist>> = artistsPreview()
    fun distinctListeningEpochDays(): Flow<List<Long>>
    fun listeningEventsSince(fromTimeStamp: Long): Flow<List<app.vibra.ui.profile.ListeningEventPoint>>
    fun songFirstSeenMap(): Flow<Map<String, Long>>
    fun distinctMusicListeningEpochDays(): Flow<List<Long>> = distinctListeningEpochDays()
    fun musicListeningEventsSince(fromTimeStamp: Long): Flow<List<app.vibra.ui.profile.ListeningEventPoint>> = listeningEventsSince(fromTimeStamp)
    fun musicSongFirstSeenMap(): Flow<Map<String, Long>> = songFirstSeenMap()

    suspend fun getAlbumWithSongs(albumId: String): AlbumWithSongs?
    suspend fun getPlaylistSongs(playlistId: String): List<Song>
    suspend fun getArtistSongs(artistId: String): List<Song> = emptyList()
    suspend fun getBlockedArtistIds(): Set<String>
    suspend fun getDownloadedSongs(): List<Song>
    suspend fun getTagsForSongsAndArtists(
        songIds: List<String>,
        artistIds: List<String>,
    ): List<AlgoSongTag> = emptyList()

    suspend fun ensureSongInserted(metadata: MediaMetadata)
    fun recordSearchQuery(query: String)
}

@Singleton
@Stable
class RoomLibraryFacade
    @Inject
    constructor(
        private val database: MusicDatabase,
    ) : LibraryFacade {
        override fun playlistsByUpdatedDateAsc(): Flow<List<Playlist>> =
            database.playlistsByUpdatedDateAsc()

        override fun likedSongsPreview(): Flow<List<Song>> =
            database.likedSongsPreview()

        override fun allLikedSongs(): Flow<List<Song>> =
            database.likedSongsByCreateDateAsc().map { it.asReversed() }

        override fun likedSongsCount(): Flow<Int> =
            database.likedSongsCount()

        override fun mostPlayedSongs(fromTimeStamp: Long, limit: Int): Flow<List<Song>> =
            database.mostPlayedSongs(fromTimeStamp, limit = limit)

        override fun mostPlayedSongsStats(fromTimeStamp: Long, limit: Int): Flow<List<SongWithStats>> =
            database.mostPlayedSongsStats(fromTimeStamp, limit = limit)

        override fun mostPlayedArtists(fromTimeStamp: Long, limit: Int): Flow<List<Artist>> =
            database.mostPlayedArtists(fromTimeStamp, limit = limit)

        override fun mostPlayedAlbums(fromTimeStamp: Long, limit: Int): Flow<List<Album>> =
            database.mostPlayedAlbums(fromTimeStamp, limit = limit)

        override fun mostPlayedMusicSongs(fromTimeStamp: Long, limit: Int): Flow<List<Song>> =
            database.mostPlayedMusicSongs(fromTimeStamp, limit = limit)

        override fun mostPlayedMusicSongsStats(fromTimeStamp: Long, limit: Int): Flow<List<SongWithStats>> =
            database.mostPlayedMusicSongsStats(fromTimeStamp, limit = limit)

        override fun mostPlayedMusicArtists(fromTimeStamp: Long, limit: Int): Flow<List<Artist>> =
            database.mostPlayedMusicArtists(fromTimeStamp, limit = limit)

        override fun mostPlayedMusicAlbums(fromTimeStamp: Long, limit: Int): Flow<List<Album>> =
            database.mostPlayedMusicAlbums(fromTimeStamp, limit = limit)

        override fun albumsPreview(): Flow<List<Album>> =
            database.albumsPreview()

        override fun allAlbums(): Flow<List<Album>> =
            combine(
                database.albumsLikedByCreateDateAsc(),
                database.albumsByPlayTimeAsc(),
            ) { liked, played ->
                (liked.asReversed() + played.asReversed()).distinctBy { it.id }
            }

        override fun artistsPreview(): Flow<List<Artist>> =
            database.artistsPreview()

        override fun allArtists(): Flow<List<Artist>> =
            combine(
                database.artistsBookmarkedByCreateDateAsc(),
                database.artistsByPlayTimeAsc(),
            ) { bookmarked, played ->
                (bookmarked.asReversed() + played.asReversed())
                    .distinctBy { it.id }
                    .filter { it.artist.blockedAt == null }
            }

        override fun distinctListeningEpochDays(): Flow<List<Long>> =
            database.distinctListeningEpochDays()

        override fun listeningEventsSince(fromTimeStamp: Long): Flow<List<app.vibra.ui.profile.ListeningEventPoint>> =
            database.listeningEventsSince(fromTimeStamp)

        override fun songFirstSeenMap(): Flow<Map<String, Long>> =
            database.songFirstSeenTimestamps().map { rows ->
                rows.associate { it.songId to it.firstTimestampUtcMillis }
            }

        override fun distinctMusicListeningEpochDays(): Flow<List<Long>> =
            database.distinctMusicListeningEpochDays()

        override fun musicListeningEventsSince(fromTimeStamp: Long): Flow<List<app.vibra.ui.profile.ListeningEventPoint>> =
            database.musicListeningEventsSince(fromTimeStamp)

        override fun musicSongFirstSeenMap(): Flow<Map<String, Long>> =
            database.musicSongFirstSeenTimestamps().map { rows ->
                rows.associate { it.songId to it.firstTimestampUtcMillis }
            }

        override suspend fun getAlbumWithSongs(albumId: String): AlbumWithSongs? =
            withContext(Dispatchers.IO) {
                database.albumWithSongs(albumId).first()
            }

        override suspend fun getPlaylistSongs(playlistId: String): List<Song> =
            withContext(Dispatchers.IO) {
                database.playlistSongs(playlistId).first().map { it.song }
            }

        override suspend fun getArtistSongs(artistId: String): List<Song> =
            withContext(Dispatchers.IO) {
                database.artistSongsPreview(artistId, previewSize = 12).first()
            }

        override suspend fun getBlockedArtistIds(): Set<String> =
            withContext(Dispatchers.IO) {
                database.getBlockedArtistIds().toSet()
            }

        override suspend fun getDownloadedSongs(): List<Song> =
            withContext(Dispatchers.IO) {
                database.downloadedSongsList()
            }

        override suspend fun getTagsForSongsAndArtists(
            songIds: List<String>,
            artistIds: List<String>,
        ): List<AlgoSongTag> =
            withContext(Dispatchers.IO) {
                val keys = (songIds + artistIds.map(FeatureFetcher::artistKey)).distinct()
                if (keys.isEmpty()) return@withContext emptyList()
                keys.chunked(300).flatMap { chunk -> database.algo.tags(chunk) }
            }

        override suspend fun ensureSongInserted(metadata: MediaMetadata) {
            database.withTransaction { insert(metadata) }
        }

        override fun recordSearchQuery(query: String) {
            val normalized = app.vibra.search.normalizeSearchWhitespace(query)
            if (normalized.isNotEmpty()) {
                database.query { upsertSearchHistory(normalized) }
            }
        }
    }

val LocalLibraryFacade = staticCompositionLocalOf<LibraryFacade?> { null }

@Composable
fun currentLibraryFacade(): LibraryFacade =
    LocalLibraryFacade.current ?: run {
        val database = LocalDatabase.current
        remember(database) { RoomLibraryFacade(database) }
    }
