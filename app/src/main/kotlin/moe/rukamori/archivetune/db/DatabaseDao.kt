/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.db

import app.vibra.library.PlaylistEdit
import app.vibra.performance.sortedByArtistKey

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.RewriteQueriesToDropUnusedColumns
import androidx.room.RoomWarnings
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import moe.rukamori.archivetune.constants.AlbumSortType
import moe.rukamori.archivetune.constants.ArtistSongSortType
import moe.rukamori.archivetune.constants.ArtistSortType
import moe.rukamori.archivetune.constants.PlaylistSortType
import moe.rukamori.archivetune.constants.SongSortType
import moe.rukamori.archivetune.db.entities.Album
import moe.rukamori.archivetune.db.entities.AlbumArtistMap
import moe.rukamori.archivetune.db.entities.AlbumEntity
import moe.rukamori.archivetune.db.entities.AlbumWithSongs
import moe.rukamori.archivetune.db.entities.Artist
import moe.rukamori.archivetune.db.entities.ArtistEntity
import moe.rukamori.archivetune.db.entities.Event
import moe.rukamori.archivetune.db.entities.EventWithSong
import moe.rukamori.archivetune.db.entities.FormatEntity
import moe.rukamori.archivetune.db.entities.LibraryTopMixEntity
import moe.rukamori.archivetune.db.entities.LibraryTopMixSongMap
import moe.rukamori.archivetune.db.entities.LikedSongDate
import moe.rukamori.archivetune.db.entities.ListeningBySlot
import moe.rukamori.archivetune.db.entities.ListeningTotals
import moe.rukamori.archivetune.db.entities.LyricsEntity
import moe.rukamori.archivetune.db.entities.LocalMusicAlias
import moe.rukamori.archivetune.db.entities.PlayCountEntity
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.db.entities.PlaylistEntity
import moe.rukamori.archivetune.db.entities.PlaylistPlayCount
import moe.rukamori.archivetune.db.entities.PlaylistSong
import moe.rukamori.archivetune.db.entities.PlaylistSongMap
import moe.rukamori.archivetune.db.entities.PlaylistTagMap
import moe.rukamori.archivetune.db.entities.PodcastEntity
import moe.rukamori.archivetune.db.entities.RelatedSongMap
import moe.rukamori.archivetune.db.entities.SearchHistory
import moe.rukamori.archivetune.db.entities.SetVideoIdEntity
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.db.entities.SongAlbumMap
import moe.rukamori.archivetune.db.entities.SongArtistMap
import moe.rukamori.archivetune.db.entities.SongEntity
import moe.rukamori.archivetune.db.entities.SongWithStats
import moe.rukamori.archivetune.db.entities.TagEntity
import moe.rukamori.archivetune.extensions.reversed
import moe.rukamori.archivetune.extensions.toSQLiteQuery
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.pages.AlbumPage
import moe.rukamori.archivetune.innertube.pages.ArtistPage
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.models.toMediaMetadata
import moe.rukamori.archivetune.ui.utils.YtimgResizePolicy
import moe.rukamori.archivetune.ui.utils.resize
import java.text.Collator
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Locale

@Dao
interface DatabaseDao {
    @Upsert
    suspend fun saveLibraryMutation(mutation: app.vibra.library.LibraryMutation)

    @Query("SELECT * FROM library_mutation WHERE account = :account AND completedAt IS NULL AND rejected = 0 ORDER BY createdAt")
    suspend fun pendingLibraryMutations(account: String): List<app.vibra.library.LibraryMutation>

    @Query("SELECT * FROM library_mutation WHERE account = :account AND target = :target AND targetId = :targetId")
    suspend fun libraryMutation(account: String, target: String, targetId: String): app.vibra.library.LibraryMutation?

    // Vibra: observe active streaming import of a multi-page remote playlist (excluding backed-off retries).
    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM library_mutation
            WHERE account = '' AND target = 'contents' AND localId = :playlistId
              AND desired = 1 AND completedAt IS NULL AND rejected = 0 AND nextAttemptAt IS NULL
        )
        """,
    )
    fun observePlaylistContentsPending(playlistId: String): Flow<Boolean>

    @Query("""
        SELECT EXISTS(SELECT 1 FROM library_mutation
        WHERE account = :account AND (localId = :localId OR (target = :target AND targetId = :targetId))
        AND (completedAt IS NULL OR completedAt >= :protectSince))
    """)
    suspend fun hasProtectedLibraryMutation(
        account: String, localId: String, target: String, targetId: String?, protectSince: Long,
    ): Boolean

    @Query("DELETE FROM library_mutation WHERE completedAt < :before")
    suspend fun deleteCompletedLibraryMutations(before: Long)

    @Insert
    suspend fun enqueuePlaylistEdit(edit: PlaylistEdit): Long

    @Update
    suspend fun updatePlaylistEdit(edit: PlaylistEdit)

    @Query("SELECT * FROM playlist_edit WHERE id = :id")
    suspend fun playlistEdit(id: Long): PlaylistEdit?

    @Query("SELECT * FROM playlist_edit WHERE account = :account AND completedAt IS NULL ORDER BY id")
    suspend fun pendingPlaylistEdits(account: String): List<PlaylistEdit>

    @Query("SELECT * FROM playlist_edit WHERE playlistId = :id AND completedAt IS NULL ORDER BY id")
    suspend fun playlistEdits(id: String): List<PlaylistEdit>

    @Query("SELECT * FROM playlist_edit WHERE playlistId = :id AND completedAt IS NULL ORDER BY id")
    fun observePlaylistEdits(id: String): Flow<List<PlaylistEdit>>

    @Query("""
        SELECT CASE
            WHEN EXISTS (SELECT 1 FROM playlist_edit e
                WHERE e.account = :account AND e.completedAt IS NULL AND (e.blocked OR (e.attempt IS NOT NULL AND e.nextAttemptAt IS NOT NULL))
                AND NOT EXISTS (SELECT 1 FROM playlist p WHERE p.id = e.playlistId)) THEN 3
            WHEN EXISTS (SELECT 1 FROM playlist_edit
                WHERE account = :account AND completedAt IS NULL AND (blocked OR (attempt IS NOT NULL AND nextAttemptAt IS NOT NULL))) THEN 2
            WHEN EXISTS (SELECT 1 FROM playlist_edit WHERE account = :account AND completedAt IS NULL)
                OR EXISTS (SELECT 1 FROM library_mutation WHERE account = :account AND completedAt IS NULL AND rejected = 0) THEN 1
            ELSE 0
        END
    """)
    fun observeLibraryOutboxState(account: String): Flow<Int>

    @Query("""
        UPDATE playlist_edit SET blocked = 0, nextAttemptAt = NULL WHERE account = :account AND completedAt IS NULL
        AND NOT EXISTS (SELECT 1 FROM playlist p WHERE p.id = playlist_edit.playlistId)
    """)
    suspend fun retryRemovedPlaylistEdits(account: String)

    @Query("SELECT value FROM playlist_edit WHERE kind = 'cover' AND completedAt IS NULL AND value IS NOT NULL")
    suspend fun activeCoverFiles(): List<String>

    @Query("SELECT account FROM playlist_edit WHERE playlistId = :id ORDER BY id DESC LIMIT 1")
    suspend fun playlistEditAccount(id: String): String?

    @Query("""
        SELECT EXISTS(SELECT 1 FROM playlist_edit WHERE
            (playlistId = :id OR remoteId = :remoteId)
            AND (completedAt IS NULL OR completedAt >= :since))
    """)
    suspend fun protectsPlaylistEdit(id: String, remoteId: String?, since: Long): Boolean

    @Query("""
        DELETE FROM playlist_edit WHERE completedAt < :before
        AND id NOT IN (SELECT MAX(e.id) FROM playlist_edit e JOIN playlist p ON p.id = e.playlistId GROUP BY e.playlistId)
    """)
    suspend fun prunePlaylistEdits(before: Long)

    @Query("DELETE FROM playlist_edit WHERE id = :id")
    suspend fun deletePlaylistEdit(id: Long)

    @Query("""
        UPDATE playlist_edit SET
            setId = CASE WHEN entryId = :entryId THEN :setId ELSE setId END,
            beforeSetId = CASE WHEN beforeId = :entryId THEN :setId ELSE beforeSetId END,
            afterSetId = CASE WHEN afterId = :entryId THEN :setId ELSE afterSetId END
        WHERE playlistId = :playlistId AND completedAt IS NULL
    """)
    suspend fun bindPlaylistEditEntry(playlistId: String, entryId: Int, setId: String)

    @Query("SELECT * FROM playlist_song_map WHERE playlistId = :id ORDER BY position")
    suspend fun playlistEntries(id: String): List<PlaylistSongMap>

    // Vibra: identify device-local songs inside a playlist so remote YTM sync preserves them in-place.
    @Query(
        "SELECT DISTINCT psm.songId FROM playlist_song_map psm " +
            "INNER JOIN song s ON s.id = psm.songId " +
            "WHERE psm.playlistId = :playlistId AND s.isLocal = 1",
    )
    suspend fun playlistLocalSongIds(playlistId: String): List<String>

    @Insert
    suspend fun insertPlaylistEntry(map: PlaylistSongMap): Long

    @Query("UPDATE playlist_song_map SET setVideoId = :setId WHERE playlistId = :id AND id = :entryId")
    suspend fun bindPlaylistEntry(id: String, entryId: Int, setId: String)

    @Query("SELECT * FROM album WHERE id = :id")
    suspend fun libraryAlbumEntity(id: String): AlbumEntity?

    // Vibra: persistent import provenance, kept separate from YouTube account membership.
    @Query("SELECT * FROM spotify_import WHERE accountId = :accountId AND kind = :kind AND sourceId = :sourceId")
    suspend fun spotifyImport(accountId: String, kind: String, sourceId: String): app.vibra.spotify.SpotifyImportMap?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveSpotifyImport(entry: app.vibra.spotify.SpotifyImportMap)

    @Query("SELECT DISTINCT localId FROM spotify_import WHERE kind = :kind")
    suspend fun spotifyImportedIds(kind: String): List<String>

    @Query("DELETE FROM spotify_import WHERE kind = :kind AND localId = :localId")
    suspend fun deleteSpotifyImport(kind: String, localId: String)

    @Query("SELECT localId FROM spotify_import WHERE kind = :kind AND sourceId = :sourceId LIMIT 1")
    suspend fun spotifyImportValue(kind: String, sourceId: String): String?

    // Vibra: restrict reverse lookup to song/top-song mappings where sourceId differs from localId.
    @Query(
        "SELECT sourceId FROM spotify_import WHERE kind IN ('song', 'top_song') AND localId = :localId AND sourceId != :localId ORDER BY updatedAt DESC LIMIT 1",
    )
    suspend fun spotifyImportSourceIdForLocal(localId: String): String?

    @Query("DELETE FROM spotify_import WHERE kind = :kind AND sourceId = :sourceId")
    suspend fun deleteSpotifyImportBySource(kind: String, sourceId: String)

    // Vibra: preserve Spotify playlist import provenance when deduplicating PL/VLPL playlist rows.
    @Query("UPDATE spotify_import SET localId = :toId WHERE kind = 'playlist' AND localId = :fromId")
    suspend fun remapSpotifyPlaylistImportLocalId(fromId: String, toId: String)

    @Transaction
    @Query("SELECT song.* FROM song INNER JOIN format ON format.id = song.id WHERE song.isLocal = 0")
    fun downloadedSongsList(): List<Song>

    @Transaction
    @Query("SELECT * FROM song WHERE inLibrary IS NOT NULL ORDER BY rowId")
    fun songsByRowIdAsc(): Flow<List<Song>>

    @Query("SELECT id FROM song WHERE inLibrary IS NOT NULL")
    suspend fun librarySongIds(): List<String>

    @Transaction
    @Query("SELECT * FROM song WHERE inLibrary IS NOT NULL ORDER BY inLibrary")
    fun songsByCreateDateAsc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM song WHERE inLibrary IS NOT NULL ORDER BY title")
    fun songsByNameAsc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM song WHERE inLibrary IS NOT NULL ORDER BY totalPlayTime")
    fun songsByPlayTimeAsc(): Flow<List<Song>>

    fun songs(
        sortType: SongSortType,
        descending: Boolean,
        filterVideo: Boolean = false,
    ) = when (sortType) {
        SongSortType.CREATE_DATE -> {
            if (filterVideo) {
                songsByCreateDateAscNoVideo()
            } else {
                songsByCreateDateAsc()
            }
        }

        SongSortType.NAME -> {
            (
                if (filterVideo) {
                    songsByNameAscNoVideo()
                } else {
                    songsByNameAsc()
                }
            ).map { songs ->
                val collator = Collator.getInstance(Locale.getDefault())
                collator.strength = Collator.PRIMARY
                songs.sortedWith(compareBy(collator) { it.song.title })
            }
        }

        SongSortType.ARTIST -> {
            (
                if (filterVideo) {
                    songsByRowIdAscNoVideo()
                } else {
                    songsByRowIdAsc()
                }
            ).map { songs ->
                val collator = Collator.getInstance(Locale.getDefault())
                collator.strength = Collator.PRIMARY
                songs.sortedByArtistKey(collator) { song -> song.artists.joinToString("") { artist -> artist.name } }
            }
        }

        SongSortType.PLAY_TIME -> {
            if (filterVideo) {
                songsByPlayTimeAscNoVideo()
            } else {
                songsByPlayTimeAsc()
            }
        }
    }.map { songs ->
        songs.filter { song -> song.artists.none { it.blockedAt != null } }.reversed(descending)
    }

    @Transaction
    @Query(
        """
        SELECT * FROM song
        WHERE inLibrary IS NOT NULL AND isMusicVideo = 0
        ORDER BY song.id
        """,
    )
    fun songsByRowIdAscNoVideo(): Flow<List<Song>>

    @Transaction
    @Query(
        """
        SELECT * FROM song
        WHERE inLibrary IS NOT NULL AND isMusicVideo = 0
        ORDER BY inLibrary
        """,
    )
    fun songsByCreateDateAscNoVideo(): Flow<List<Song>>

    @Transaction
    @Query(
        """
        SELECT * FROM song
        WHERE inLibrary IS NOT NULL AND isMusicVideo = 0
        ORDER BY title
        """,
    )
    fun songsByNameAscNoVideo(): Flow<List<Song>>

    @Transaction
    @Query(
        """
        SELECT * FROM song
        WHERE inLibrary IS NOT NULL AND isMusicVideo = 0
        ORDER BY totalPlayTime
        """,
    )
    fun songsByPlayTimeAscNoVideo(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM song WHERE liked ORDER BY rowId")
    fun likedSongsByRowIdAsc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM song WHERE liked ORDER BY likedDate, rowId")
    fun likedSongsByCreateDateAsc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM song WHERE liked ORDER BY likedDate DESC, rowId DESC LIMIT :limit")
    fun likedSongsPreview(limit: Int = 8): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM song WHERE liked ORDER BY title")
    fun likedSongsByNameAsc(): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM song WHERE liked ORDER BY totalPlayTime")
    fun likedSongsByPlayTimeAsc(): Flow<List<Song>>

    @Query("SELECT id, likedDate FROM song WHERE liked AND likedDate IS NOT NULL AND id IN (:songIds)")
    suspend fun likedSongDates(songIds: List<String>): List<LikedSongDate>

    @Query("SELECT id FROM song WHERE liked")
    fun likedSongIds(): Flow<List<String>>

    fun likedSongs(
        sortType: SongSortType,
        descending: Boolean,
        filterVideo: Boolean = false,
    ) = when (sortType) {
        SongSortType.CREATE_DATE -> {
            if (filterVideo) {
                likedSongsByCreateDateAscNoVideo()
            } else {
                likedSongsByCreateDateAsc()
            }
        }

        SongSortType.NAME -> {
            (
                if (filterVideo) {
                    likedSongsByNameAscNoVideo()
                } else {
                    likedSongsByNameAsc()
                }
            ).map { songs ->
                val collator = Collator.getInstance(Locale.getDefault())
                collator.strength = Collator.PRIMARY
                songs.sortedWith(compareBy(collator) { it.song.title })
            }
        }

        SongSortType.ARTIST -> {
            (
                if (filterVideo) {
                    likedSongsByRowIdAscNoVideo()
                } else {
                    likedSongsByRowIdAsc()
                }
            ).map { songs ->
                val collator = Collator.getInstance(Locale.getDefault())
                collator.strength = Collator.PRIMARY
                songs.sortedByArtistKey(collator) { song -> song.artists.joinToString("") { artist -> artist.name } }
            }
        }

        SongSortType.PLAY_TIME -> {
            if (filterVideo) {
                likedSongsByPlayTimeAscNoVideo()
            } else {
                likedSongsByPlayTimeAsc()
            }
        }
    }.map { songs ->
        songs.filter { song -> song.artists.none { it.blockedAt != null } }.reversed(descending)
    }

    @Transaction
    @Query(
        """
        SELECT * FROM song
        WHERE liked AND isMusicVideo = 0
        ORDER BY song.rowid
        """,
    )
    fun likedSongsByRowIdAscNoVideo(): Flow<List<Song>>

    @Transaction
    @Query(
        """
        SELECT * FROM song
        WHERE liked AND isMusicVideo = 0
        ORDER BY likedDate, song.rowid
        """,
    )
    fun likedSongsByCreateDateAscNoVideo(): Flow<List<Song>>

    @Transaction
    @Query(
        """
        SELECT * FROM song
        WHERE liked AND isMusicVideo = 0
        ORDER BY title
        """,
    )
    fun likedSongsByNameAscNoVideo(): Flow<List<Song>>

    @Transaction
    @Query(
        """
        SELECT * FROM song
        WHERE liked AND isMusicVideo = 0
        ORDER BY totalPlayTime
        """,
    )
    fun likedSongsByPlayTimeAscNoVideo(): Flow<List<Song>>

    @Transaction
    @Query("SELECT COUNT(1) FROM song WHERE liked")
    fun likedSongsCount(): Flow<Int>

    @Transaction
    @Query("SELECT song.* FROM song JOIN song_album_map ON song.id = song_album_map.songId WHERE song_album_map.albumId = COALESCE((SELECT targetId FROM local_music_alias WHERE sourceId = :albumId AND kind = 'album'), :albumId) ORDER BY COALESCE(song.discNumber, 1), COALESCE(song.trackNumber, song_album_map.`index` + 1), song.isLocal DESC, song.id")
    fun albumSongs(albumId: String): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM playlist_song_map WHERE playlistId = :playlistId ORDER BY position")
    fun playlistSongs(playlistId: String): Flow<List<PlaylistSong>>

    // Vibra: the auto-download decision needs only the IDs, not every Song relation.
    @Query("SELECT songId FROM playlist_song_map WHERE playlistId = :playlistId ORDER BY position")
    fun playlistSongIdsForAutoDownload(playlistId: String): List<String>

    @Transaction
    @Query("SELECT * FROM playlist_song_map WHERE playlistId = :playlistId ORDER BY position")
    suspend fun getPlaylistSongs(playlistId: String): List<PlaylistSong>

    @Transaction
    @Query(
        "SELECT song.* FROM library_song_artist_map JOIN song ON library_song_artist_map.songId = song.id WHERE artistId = COALESCE((SELECT targetId FROM local_music_alias WHERE sourceId = :artistId AND kind = 'artist'), :artistId) AND (inLibrary IS NOT NULL OR song.isLocal = 1) ORDER BY inLibrary",
    )
    fun artistSongsByCreateDateAsc(artistId: String): Flow<List<Song>>

    @Transaction
    @Query(
        "SELECT song.* FROM library_song_artist_map JOIN song ON library_song_artist_map.songId = song.id WHERE artistId = COALESCE((SELECT targetId FROM local_music_alias WHERE sourceId = :artistId AND kind = 'artist'), :artistId) AND (inLibrary IS NOT NULL OR song.isLocal = 1) ORDER BY title",
    )
    fun artistSongsByNameAsc(artistId: String): Flow<List<Song>>

    @Transaction
    @Query(
        "SELECT song.* FROM library_song_artist_map JOIN song ON library_song_artist_map.songId = song.id WHERE artistId = COALESCE((SELECT targetId FROM local_music_alias WHERE sourceId = :artistId AND kind = 'artist'), :artistId) AND (inLibrary IS NOT NULL OR song.isLocal = 1) ORDER BY totalPlayTime",
    )
    fun artistSongsByPlayTimeAsc(artistId: String): Flow<List<Song>>

    fun artistSongs(
        artistId: String,
        sortType: ArtistSongSortType,
        descending: Boolean,
    ) = when (sortType) {
        ArtistSongSortType.CREATE_DATE -> {
            artistSongsByCreateDateAsc(artistId)
        }

        ArtistSongSortType.NAME -> {
            artistSongsByNameAsc(artistId).map { artistSongs ->
                val collator = Collator.getInstance(Locale.getDefault())
                collator.strength = Collator.PRIMARY
                artistSongs.sortedWith(compareBy(collator) { it.song.title })
            }
        }

        ArtistSongSortType.PLAY_TIME -> {
            artistSongsByPlayTimeAsc(artistId)
        }
    }.map { songs ->
        songs.filter { song -> song.artists.none { it.blockedAt != null } }.reversed(descending)
    }

    @Transaction
    @Query(
        "SELECT song.* FROM library_song_artist_map JOIN song ON library_song_artist_map.songId = song.id WHERE artistId = COALESCE((SELECT targetId FROM local_music_alias WHERE sourceId = :artistId AND kind = 'artist'), :artistId) AND (inLibrary IS NOT NULL OR song.isLocal = 1) LIMIT :previewSize",
    )
    fun artistSongsPreview(
        artistId: String,
        previewSize: Int = 3,
    ): Flow<List<Song>>

    @Transaction
    @Query(
        """
        SELECT song.*
        FROM (SELECT *, COUNT(1) AS referredCount
              FROM related_song_map
              GROUP BY relatedSongId) map
                 JOIN song ON song.id = map.relatedSongId
        WHERE songId IN (SELECT songId
                         FROM (SELECT songId
                               FROM event
                               ORDER BY ROWID DESC
                               LIMIT 5)
                         UNION
                         SELECT songId
                         FROM (SELECT songId
                               FROM event
                               WHERE timestamp > :now - 86400000 * 7
                               GROUP BY songId
                               ORDER BY SUM(playTime) DESC
                               LIMIT 5)
                         UNION
                         SELECT id
                         FROM (SELECT id
                               FROM song
                               ORDER BY totalPlayTime DESC
                               LIMIT 10))
        ORDER BY referredCount DESC
        LIMIT 100
    """,
    )
    fun quickPicks(now: Long = System.currentTimeMillis()): Flow<List<Song>>

    @Transaction
    @Query(
        """
        SELECT
            song.*
        FROM
            event
        JOIN
            song ON event.songId = song.id
        WHERE
            event.timestamp > (:now - 86400000 * 7 * 2)
        GROUP BY
            song.albumId
        HAVING
            song.albumId IS NOT NULL
        ORDER BY
            sum(event.playTime) DESC
        LIMIT :limit
        OFFSET :offset
        
        """,
    )
    fun getRecommendationAlbum(
        now: Long = System.currentTimeMillis(),
        limit: Int = 5,
        offset: Int = 0,
    ): Flow<List<Song>>

    @Transaction
    @Query(
        """
             SELECT song.id, song.title, song.thumbnailUrl,
               (SELECT COUNT(1)
                FROM event
                WHERE songId = song.id
                  AND timestamp > :fromTimeStamp AND timestamp <= :toTimeStamp) AS songCountListened,
               (SELECT SUM(event.playTime)
                FROM event
                WHERE songId = song.id
                  AND timestamp > :fromTimeStamp AND timestamp <= :toTimeStamp) AS timeListened
        FROM song
        JOIN (SELECT songId
                     FROM event
                     WHERE timestamp > :fromTimeStamp
                     AND timestamp <= :toTimeStamp
                     GROUP BY songId
                     ORDER BY SUM(playTime) DESC
                     LIMIT :limit)
        ON song.id = songId
        WHERE NOT EXISTS (
            SELECT 1
            FROM song_artist_map
            JOIN artist ON artist.id = song_artist_map.artistId
            WHERE song_artist_map.songId = song.id
              AND artist.blockedAt IS NOT NULL
        )
        ORDER BY songCountListened DESC, timeListened DESC, song.id ASC
        LIMIT :limit
        OFFSET :offset
    """,
    )
    fun mostPlayedSongsStats(
        fromTimeStamp: Long,
        limit: Int = 6,
        offset: Int = 0,
        toTimeStamp: Long? = LocalDateTime.now().toInstant(ZoneOffset.UTC).toEpochMilli(),
    ): Flow<List<SongWithStats>>

    @Transaction
    @RewriteQueriesToDropUnusedColumns
    @Query(
        """
        SELECT song.*,
               (SELECT COUNT(1)
                FROM event
                WHERE songId = song.id
                  AND timestamp > :fromTimeStamp AND timestamp <= :toTimeStamp) AS songCountListened,
               (SELECT SUM(event.playTime)
                FROM event
                WHERE songId = song.id
                  AND timestamp > :fromTimeStamp AND timestamp <= :toTimeStamp) AS timeListened
        FROM song
        JOIN (SELECT songId
                     FROM event
                     WHERE timestamp > :fromTimeStamp
                     AND timestamp <= :toTimeStamp
                     GROUP BY songId
                     ORDER BY SUM(playTime) DESC
                     LIMIT :limit)
        ON song.id = songId
        WHERE NOT EXISTS (
            SELECT 1
            FROM song_artist_map
            JOIN artist ON artist.id = song_artist_map.artistId
            WHERE song_artist_map.songId = song.id
              AND artist.blockedAt IS NOT NULL
        )
        ORDER BY songCountListened DESC, timeListened DESC, song.id ASC
        LIMIT :limit
        OFFSET :offset
    """,
    )
    fun mostPlayedSongs(
        fromTimeStamp: Long,
        limit: Int = 6,
        offset: Int = 0,
        toTimeStamp: Long? = LocalDateTime.now().toInstant(ZoneOffset.UTC).toEpochMilli(),
    ): Flow<List<Song>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        """
        SELECT artist.*,
               (SELECT COUNT(1)
                FROM song_artist_map
                         JOIN event ON song_artist_map.songId = event.songId
                WHERE artistId = artist.id
                  AND timestamp > :fromTimeStamp AND timestamp <= :toTimeStamp) AS songCount,
               (SELECT SUM(event.playTime)
                FROM song_artist_map
                         JOIN event ON song_artist_map.songId = event.songId
                WHERE artistId = artist.id
                  AND timestamp > :fromTimeStamp AND timestamp <= :toTimeStamp) AS timeListened
        FROM artist
                 JOIN(SELECT artistId, SUM(songTotalPlayTime) AS totalPlayTime
                      FROM song_artist_map
                               JOIN (SELECT songId, SUM(playTime) AS songTotalPlayTime
                                     FROM event
                                     WHERE timestamp > :fromTimeStamp
                                     AND timestamp <= :toTimeStamp
                                     GROUP BY songId) AS e
                                    ON song_artist_map.songId = e.songId
                      GROUP BY artistId
                      ORDER BY totalPlayTime DESC
                      LIMIT :limit
                      OFFSET :offset)
                     ON artist.id = artistId
        WHERE artist.blockedAt IS NULL
    """,
    )
    fun mostPlayedArtists(
        fromTimeStamp: Long,
        limit: Int = 6,
        offset: Int = 0,
        toTimeStamp: Long? = LocalDateTime.now().toInstant(ZoneOffset.UTC).toEpochMilli(),
    ): Flow<List<Artist>>

    @Transaction
    @Query(
        """
        SELECT song.id, song.title, song.thumbnailUrl,
               e.songCountListened AS songCountListened,
               e.timeListened AS timeListened
        FROM song
        JOIN (
            SELECT event.songId AS songId,
                   COUNT(1) AS songCountListened,
                   COALESCE(SUM(event.playTime), 0) AS timeListened
            FROM event
            JOIN song s ON s.id = event.songId
            WHERE event.timestamp >= :fromTimeStamp
              AND event.timestamp <= :toTimeStamp
              AND s.isPodcast = 0
              AND NOT EXISTS (
                  SELECT 1 FROM podcast p
                  WHERE p.browseId = s.albumId
                     OR (p.playlistId IS NOT NULL AND s.albumId IS NOT NULL AND p.playlistId = s.albumId)
              )
              AND NOT EXISTS (
                  SELECT 1
                  FROM song_artist_map sam
                  JOIN artist a ON a.id = sam.artistId
                  WHERE sam.songId = s.id
                    AND a.blockedAt IS NOT NULL
              )
            GROUP BY event.songId
            ORDER BY songCountListened DESC, timeListened DESC, event.songId ASC
            LIMIT :limit
            OFFSET :offset
        ) AS e ON song.id = e.songId
        ORDER BY e.songCountListened DESC, e.timeListened DESC, song.id ASC
    """,
    )
    fun mostPlayedMusicSongsStats(
        fromTimeStamp: Long,
        limit: Int = 20,
        offset: Int = 0,
        toTimeStamp: Long = Long.MAX_VALUE,
    ): Flow<List<SongWithStats>>

    @Transaction
    @RewriteQueriesToDropUnusedColumns
    @Query(
        """
        SELECT song.*,
               e.songCountListened AS songCountListened,
               e.timeListened AS timeListened
        FROM song
        JOIN (
            SELECT event.songId AS songId,
                   COUNT(1) AS songCountListened,
                   COALESCE(SUM(event.playTime), 0) AS timeListened
            FROM event
            JOIN song s ON s.id = event.songId
            WHERE event.timestamp >= :fromTimeStamp
              AND event.timestamp <= :toTimeStamp
              AND s.isPodcast = 0
              AND NOT EXISTS (
                  SELECT 1 FROM podcast p
                  WHERE p.browseId = s.albumId
                     OR (p.playlistId IS NOT NULL AND s.albumId IS NOT NULL AND p.playlistId = s.albumId)
              )
              AND NOT EXISTS (
                  SELECT 1
                  FROM song_artist_map sam
                  JOIN artist a ON a.id = sam.artistId
                  WHERE sam.songId = s.id
                    AND a.blockedAt IS NOT NULL
              )
            GROUP BY event.songId
            ORDER BY songCountListened DESC, timeListened DESC, event.songId ASC
            LIMIT :limit
            OFFSET :offset
        ) AS e ON song.id = e.songId
        ORDER BY e.songCountListened DESC, e.timeListened DESC, song.id ASC
    """,
    )
    fun mostPlayedMusicSongs(
        fromTimeStamp: Long,
        limit: Int = 20,
        offset: Int = 0,
        toTimeStamp: Long = Long.MAX_VALUE,
    ): Flow<List<Song>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        """
        SELECT artist.*,
               ranked.songCount AS songCount,
               ranked.timeListened AS timeListened
        FROM artist
        JOIN (
            SELECT song_artist_map.artistId AS artistId,
                   COUNT(1) AS songCount,
                   MIN(COALESCE(SUM(event.playTime), 0), 2147483647) AS timeListened
            FROM song_artist_map
            JOIN event ON song_artist_map.songId = event.songId
            JOIN song ON song.id = song_artist_map.songId
            JOIN artist a ON a.id = song_artist_map.artistId
            WHERE a.blockedAt IS NULL
              AND song.isPodcast = 0
              AND NOT EXISTS (
                  SELECT 1 FROM podcast p
                  WHERE p.browseId = song.albumId
                     OR (p.playlistId IS NOT NULL AND song.albumId IS NOT NULL AND p.playlistId = song.albumId)
              )
              AND event.timestamp >= :fromTimeStamp
              AND event.timestamp <= :toTimeStamp
            GROUP BY song_artist_map.artistId
            HAVING timeListened > 0
            ORDER BY timeListened DESC, song_artist_map.artistId ASC
            LIMIT :limit
            OFFSET :offset
        ) AS ranked ON artist.id = ranked.artistId
        ORDER BY ranked.timeListened DESC, artist.id ASC
    """,
    )
    fun mostPlayedMusicArtists(
        fromTimeStamp: Long,
        limit: Int = 6,
        offset: Int = 0,
        toTimeStamp: Long = Long.MAX_VALUE,
    ): Flow<List<Artist>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        """
        SELECT album.*,
               COUNT(DISTINCT song_album_map.songId) AS downloadCount,
               ranked.songCountListened AS songCountListened,
               ranked.timeListened AS timeListened
        FROM album
        JOIN song_album_map ON album.id = song_album_map.albumId
        JOIN (
            SELECT sam.albumId AS albumId,
                   COUNT(1) AS songCountListened,
                   COALESCE(SUM(e.playTime), 0) AS timeListened
            FROM event e
            JOIN song_album_map sam ON e.songId = sam.songId
            JOIN song s ON s.id = e.songId
            JOIN album al ON al.id = sam.albumId
            WHERE e.timestamp >= :fromTimeStamp
              AND e.timestamp <= :toTimeStamp
              AND s.isPodcast = 0
              AND NOT EXISTS (
                  SELECT 1 FROM podcast p
                  WHERE p.browseId = al.id
                     OR (al.playlistId IS NOT NULL AND p.playlistId IS NOT NULL AND p.playlistId = al.playlistId)
              )
              AND NOT EXISTS (
                  SELECT 1
                  FROM album_artist_map blocked_album_artist
                  JOIN artist a ON a.id = blocked_album_artist.artistId
                  WHERE blocked_album_artist.albumId = al.id
                    AND a.blockedAt IS NOT NULL
              )
            GROUP BY sam.albumId
            HAVING timeListened > 0
            ORDER BY timeListened DESC, sam.albumId ASC
            LIMIT :limit
            OFFSET :offset
        ) AS ranked ON album.id = ranked.albumId
        GROUP BY album.id
        ORDER BY ranked.timeListened DESC, album.id ASC
    """,
    )
    fun mostPlayedMusicAlbums(
        fromTimeStamp: Long,
        limit: Int = 6,
        offset: Int = 0,
        toTimeStamp: Long = Long.MAX_VALUE,
    ): Flow<List<Album>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        """
    SELECT album.*,
           COUNT(DISTINCT song_album_map.songId) as downloadCount,
           (SELECT COUNT(1)
            FROM song_album_map
                     JOIN event e ON song_album_map.songId = e.songId
            WHERE albumId = album.id
              AND e.timestamp > :fromTimeStamp 
              AND e.timestamp <= :toTimeStamp) AS songCountListened,
           (SELECT SUM(e.playTime)
            FROM song_album_map
                     JOIN event e ON song_album_map.songId = e.songId
            WHERE albumId = album.id
              AND e.timestamp > :fromTimeStamp 
              AND e.timestamp <= :toTimeStamp) AS timeListened
    FROM album
    JOIN song_album_map ON album.id = song_album_map.albumId
    WHERE album.id IN (
        SELECT sam.albumId
        FROM event
                 JOIN song_album_map sam ON event.songId = sam.songId
        WHERE event.timestamp > :fromTimeStamp
          AND event.timestamp <= :toTimeStamp
        GROUP BY sam.albumId
        HAVING sam.albumId IS NOT NULL
    )
      AND NOT EXISTS (
          SELECT 1
          FROM album_artist_map blocked_album_artist
          JOIN artist ON artist.id = blocked_album_artist.artistId
          WHERE blocked_album_artist.albumId = album.id
            AND artist.blockedAt IS NOT NULL
      )
    GROUP BY album.id
    ORDER BY timeListened DESC
    LIMIT :limit OFFSET :offset
    """,
    )
    fun mostPlayedAlbums(
        fromTimeStamp: Long,
        limit: Int = 6,
        offset: Int = 0,
        toTimeStamp: Long? = LocalDateTime.now().toInstant(ZoneOffset.UTC).toEpochMilli(),
    ): Flow<List<Album>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        """
        SELECT album.*, count(song.dateDownload) downloadCount
        FROM album_artist_map 
            JOIN album ON album_artist_map.albumId = album.id
            JOIN song ON album_artist_map.albumId = song.albumId
        WHERE artistId = COALESCE((SELECT targetId FROM local_music_alias WHERE sourceId = :artistId AND kind = 'artist'), :artistId)
        GROUP BY album.id
        LIMIT :previewSize
    """,
    )
    fun artistAlbumsPreview(
        artistId: String,
        previewSize: Int = 6,
    ): Flow<List<Album>>

    @Query("SELECT sum(count) from playCount WHERE song = :songId")
    fun getLifetimePlayCount(songId: String?): Flow<Int>

    // Vibra: unified personal listening stats for a single track (ShowMediaInfo).
    @Query(
        """
        SELECT
            (SELECT COUNT(*) FROM event WHERE songId = :songId) AS eventCount,
            (SELECT COALESCE(SUM(playTime), 0) FROM event WHERE songId = :songId) AS eventPlayTimeMs,
            (SELECT MAX(timestamp) FROM event WHERE songId = :songId) AS lastPlayedEpochMillis,
            (SELECT COALESCE(SUM(count), 0) FROM playCount WHERE song = :songId) AS lifetimePlayCount
        """,
    )
    fun observeSongListeningStats(songId: String): Flow<app.vibra.mediainfo.SongListeningStatsRow>

    @Query("SELECT sum(count) from playCount WHERE song = :songId AND year = :year")
    fun getPlayCountByYear(
        songId: String?,
        year: Int,
    ): Flow<Int>

    @Query("SELECT count from playCount WHERE song = :songId AND year = :year AND month = :month")
    fun getPlayCountByMonth(
        songId: String?,
        year: Int,
        month: Int,
    ): Flow<Int>

    @Transaction
    @Query(
        """
        SELECT song.*
        FROM (SELECT n.songId      AS eid,
                     SUM(playTime) AS oldPlayTime,
                     newPlayTime
              FROM event
                       JOIN
                   (SELECT songId, SUM(playTime) AS newPlayTime
                    FROM event
                    WHERE timestamp > (:now - 86400000 * 30 * 1)
                    GROUP BY songId
                    ORDER BY newPlayTime) as n
                   ON event.songId = n.songId
              WHERE timestamp < (:now - 86400000 * 30 * 1)
              GROUP BY n.songId
              ORDER BY oldPlayTime) AS t
                 JOIN song on song.id = t.eid
        WHERE 0.2 * t.oldPlayTime > t.newPlayTime
        LIMIT 100
    """,
    )
    fun forgottenFavorites(now: Long = System.currentTimeMillis()): Flow<List<Song>>

    @Transaction
    @Query(
        """
        SELECT song.*
        FROM event
                 JOIN
             song ON event.songId = song.id
        WHERE event.timestamp > (:now - 86400000 * 7 * 2)
        GROUP BY song.albumId
        HAVING song.albumId IS NOT NULL
        ORDER BY sum(event.playTime) DESC
        LIMIT :limit
        OFFSET :offset
        """,
    )
    fun recommendedAlbum(
        now: Long = System.currentTimeMillis(),
        limit: Int = 5,
        offset: Int = 0,
    ): Flow<List<Song>>

    @Transaction
    @Query("SELECT * FROM song WHERE id = :songId")
    fun song(songId: String?): Flow<Song?>

    @Transaction
    @Query("SELECT * FROM song WHERE id = :songId LIMIT 1")
    suspend fun getSongById(songId: String): Song?

    @Transaction
    @Query("SELECT * FROM song WHERE id = :songId LIMIT 1")
    fun getSongByIdBlocking(songId: String): Song?

    @Transaction
    @Query("SELECT * FROM song WHERE id IN (:songIds)")
    suspend fun getSongsByIds(songIds: List<String>): List<Song>

    @Transaction
    @Query("SELECT * FROM song WHERE id IN (:songIds)")
    fun songsByIds(songIds: List<String>): Flow<List<Song>>

    @Query("SELECT * FROM podcast WHERE browseId = :browseId LIMIT 1")
    fun podcast(browseId: String): Flow<PodcastEntity?>

    @Query("SELECT * FROM podcast WHERE browseId = :browseId LIMIT 1")
    suspend fun getPodcast(browseId: String): PodcastEntity?

    @Query(
        """
        SELECT * FROM podcast
        WHERE localSavedAt IS NOT NULL OR remoteSavedAt IS NOT NULL
        ORDER BY COALESCE(localSavedAt, remoteSavedAt) DESC
        """,
    )
    fun podcasts(): Flow<List<PodcastEntity>>

    @Query("SELECT * FROM podcast")
    suspend fun getAllPodcasts(): List<PodcastEntity>

    @Transaction
    @Query("SELECT * FROM song_artist_map WHERE songId = :songId")
    fun songArtistMap(songId: String): List<SongArtistMap>

    @Transaction
    @Query("SELECT * FROM song")
    fun allSongs(): Flow<List<Song>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query("SELECT * FROM album ORDER BY rowId")
    fun allAlbumsForDownloads(): Flow<List<Album>>

    @Transaction
    @Query(
        "SELECT *, (SELECT COUNT(*) FROM playlist_song_map WHERE playlistId = playlist.id) AS songCount FROM playlist ORDER BY rowId",
    )
    fun allPlaylistsForDownloads(): Flow<List<Playlist>>

    @Query("SELECT * FROM playlist_song_map ORDER BY playlistId, position")
    fun allPlaylistSongMapsForDownloads(): Flow<List<PlaylistSongMap>>

    @Transaction
    @Query("SELECT * FROM song WHERE isLocal = 1 ORDER BY title COLLATE NOCASE, id")
    fun localSongs(): Flow<List<Song>>

    @Query("SELECT id FROM song WHERE isLocal = 1")
    suspend fun localSongIds(): List<String>

    @Query("SELECT * FROM artist WHERE id IN (:ids)")
    suspend fun getArtistEntitiesByIds(ids: List<String>): List<ArtistEntity>

    @Query("SELECT * FROM album WHERE id IN (:ids)")
    suspend fun getAlbumEntitiesByIds(ids: List<String>): List<AlbumEntity>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        """
        SELECT DISTINCT artist.*,
               (SELECT COUNT(1)
                FROM song_artist_map
                         JOIN event ON song_artist_map.songId = event.songId
                WHERE artistId = artist.id) AS songCount
        FROM artist
                 LEFT JOIN(SELECT artistId, SUM(songTotalPlayTime) AS totalPlayTime
                      FROM song_artist_map
                               JOIN (SELECT songId, SUM(playTime) AS songTotalPlayTime
                                     FROM event
                                     GROUP BY songId) AS e
                                    ON song_artist_map.songId = e.songId
                      GROUP BY artistId
                      ORDER BY totalPlayTime DESC) AS artistTotalPlayTime
                     ON artist.id = artistId
                     OR artist.bookmarkedAt IS NOT NULL
                     ORDER BY 
                      CASE 
                        WHEN artistTotalPlayTime.artistId IS NULL THEN 1 
                        ELSE 0 
                      END, 
                      artistTotalPlayTime.totalPlayTime DESC
    """,
    )
    fun allArtistsByPlayTime(): Flow<List<Artist>>

    @Query("SELECT * FROM set_video_id WHERE videoId = :videoId")
    suspend fun getSetVideoId(videoId: String): SetVideoIdEntity?

    @Transaction
    @Query("SELECT * FROM format WHERE id = :id")
    fun format(id: String?): Flow<FormatEntity?>

    @Query("SELECT * FROM format WHERE id = :id LIMIT 1")
    fun getFormatByIdBlocking(id: String): FormatEntity?

    @Transaction
    @Query("SELECT * FROM lyrics WHERE id = :id")
    fun lyrics(id: String?): Flow<LyricsEntity?>

    @Transaction
    @Query("SELECT * FROM lyrics WHERE id = :id LIMIT 1")
    suspend fun getLyricsById(id: String): LyricsEntity?

    @Transaction
    @Query("SELECT * FROM lyrics WHERE id IN (:ids)")
    suspend fun getLyricsByIds(ids: List<String>): List<LyricsEntity>

    @Query("DELETE FROM lyrics")
    fun clearAllLyrics()

    @Query("DELETE FROM lyrics WHERE source = 'REMOTE'")
    fun clearRemoteLyrics()

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        "SELECT *, (SELECT COUNT(1) FROM library_song_artist_map JOIN song ON library_song_artist_map.songId = song.id WHERE artistId = artist.id AND (song.inLibrary IS NOT NULL OR song.isLocal = 1)) AS songCount FROM artist WHERE songCount > 0 ORDER BY rowId",
    )
    fun artistsByCreateDateAsc(): Flow<List<Artist>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        "SELECT *, (SELECT COUNT(1) FROM library_song_artist_map JOIN song ON library_song_artist_map.songId = song.id WHERE artistId = artist.id AND (song.inLibrary IS NOT NULL OR song.isLocal = 1)) AS songCount FROM artist WHERE songCount > 0 ORDER BY name",
    )
    fun artistsByNameAsc(): Flow<List<Artist>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        "SELECT *, (SELECT COUNT(1) FROM library_song_artist_map JOIN song ON library_song_artist_map.songId = song.id WHERE artistId = artist.id AND (song.inLibrary IS NOT NULL OR song.isLocal = 1)) AS songCount FROM artist WHERE songCount > 0 ORDER BY songCount",
    )
    fun artistsBySongCountAsc(): Flow<List<Artist>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        """
        SELECT artist.*,
               (SELECT COUNT(1)
                FROM library_song_artist_map
                         JOIN song ON library_song_artist_map.songId = song.id
                WHERE artistId = artist.id
                  AND (song.inLibrary IS NOT NULL OR song.isLocal = 1)) AS songCount
        FROM artist
                 LEFT JOIN(SELECT artistId, SUM(totalPlayTime) AS totalPlayTime
                      FROM library_song_artist_map
                               JOIN song
                                    ON library_song_artist_map.songId = song.id
                      GROUP BY artistId
                      ORDER BY totalPlayTime)
                     ON artist.id = artistId
        WHERE songCount > 0
        ORDER BY COALESCE(totalPlayTime, 0)
    """,
    )
    fun artistsByPlayTimeAsc(): Flow<List<Artist>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        """
        SELECT artist.*,
               (SELECT COUNT(1)
                FROM library_song_artist_map
                         JOIN song ON library_song_artist_map.songId = song.id
                WHERE artistId = artist.id
                  AND (song.inLibrary IS NOT NULL OR song.isLocal = 1)) AS songCount
        FROM artist
                 LEFT JOIN(SELECT artistId, SUM(totalPlayTime) AS totalPlayTime
                      FROM library_song_artist_map
                               JOIN song
                                    ON library_song_artist_map.songId = song.id
                      GROUP BY artistId
                      ORDER BY totalPlayTime)
                     ON artist.id = artistId
        WHERE songCount > 0
        ORDER BY COALESCE(totalPlayTime, 0) DESC, artist.rowId DESC LIMIT :limit
    """,
    )
    fun artistsPreview(limit: Int = 8): Flow<List<Artist>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        "SELECT *, (SELECT COUNT(1) FROM library_song_artist_map JOIN song ON library_song_artist_map.songId = song.id WHERE artistId = artist.id AND (song.inLibrary IS NOT NULL OR song.isLocal = 1)) AS songCount FROM artist WHERE bookmarkedAt IS NOT NULL ORDER BY bookmarkedAt",
    )
    fun artistsBookmarkedByCreateDateAsc(): Flow<List<Artist>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        "SELECT *, (SELECT COUNT(1) FROM library_song_artist_map JOIN song ON library_song_artist_map.songId = song.id WHERE artistId = artist.id AND (song.inLibrary IS NOT NULL OR song.isLocal = 1)) AS songCount FROM artist WHERE bookmarkedAt IS NOT NULL ORDER BY name",
    )
    fun artistsBookmarkedByNameAsc(): Flow<List<Artist>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        "SELECT *, (SELECT COUNT(1) FROM library_song_artist_map JOIN song ON library_song_artist_map.songId = song.id WHERE artistId = artist.id AND (song.inLibrary IS NOT NULL OR song.isLocal = 1)) AS songCount FROM artist WHERE bookmarkedAt IS NOT NULL ORDER BY songCount",
    )
    fun artistsBookmarkedBySongCountAsc(): Flow<List<Artist>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        """
        SELECT artist.*,
               (SELECT COUNT(1)
                FROM library_song_artist_map
                         JOIN song ON library_song_artist_map.songId = song.id
                WHERE artistId = artist.id
                  AND (song.inLibrary IS NOT NULL OR song.isLocal = 1)) AS songCount
        FROM artist
                 LEFT JOIN(SELECT artistId, SUM(totalPlayTime) AS totalPlayTime
                      FROM library_song_artist_map
                               JOIN song
                                    ON library_song_artist_map.songId = song.id
                      GROUP BY artistId
                      ORDER BY totalPlayTime)
                     ON artist.id = artistId
        WHERE bookmarkedAt IS NOT NULL
        ORDER BY COALESCE(totalPlayTime, 0)
    """,
    )
    fun artistsBookmarkedByPlayTimeAsc(): Flow<List<Artist>>

    fun artists(
        sortType: ArtistSortType,
        descending: Boolean,
    ) = when (sortType) {
        ArtistSortType.CREATE_DATE -> artistsByCreateDateAsc()
        ArtistSortType.NAME -> artistsByNameAsc()
        ArtistSortType.SONG_COUNT -> artistsBySongCountAsc()
        ArtistSortType.PLAY_TIME -> artistsByPlayTimeAsc()
    }.map { artists ->
        artists
            .filter { it.artist.blockedAt == null && (it.artist.isYouTubeArtist || it.artist.isLocal) }
            .reversed(descending)
    }

    fun artistsBookmarked(
        sortType: ArtistSortType,
        descending: Boolean,
    ) = when (sortType) {
        ArtistSortType.CREATE_DATE -> artistsBookmarkedByCreateDateAsc()
        ArtistSortType.NAME -> artistsBookmarkedByNameAsc()
        ArtistSortType.SONG_COUNT -> artistsBookmarkedBySongCountAsc()
        ArtistSortType.PLAY_TIME -> artistsBookmarkedByPlayTimeAsc()
    }.map { artists ->
        artists
            .filter { it.artist.blockedAt == null && (it.artist.isYouTubeArtist || it.artist.isLocal) }
            .reversed(descending)
    }

    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        "SELECT *, (SELECT COUNT(1) FROM library_song_artist_map JOIN song ON library_song_artist_map.songId = song.id WHERE artistId = artist.id AND (song.inLibrary IS NOT NULL OR song.isLocal = 1)) AS songCount FROM artist WHERE id = COALESCE((SELECT targetId FROM local_music_alias WHERE sourceId = :id AND kind = 'artist'), :id)",
    )
    fun artist(id: String): Flow<Artist?>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        "SELECT * FROM album WHERE EXISTS(SELECT * FROM song WHERE song.albumId = album.id AND (song.inLibrary IS NOT NULL OR song.isLocal = 1)) ORDER BY rowId",
    )
    fun albumsByCreateDateAsc(): Flow<List<Album>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        "SELECT * FROM album WHERE EXISTS(SELECT * FROM song WHERE song.albumId = album.id AND (song.inLibrary IS NOT NULL OR song.isLocal = 1)) ORDER BY title",
    )
    fun albumsByNameAsc(): Flow<List<Album>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        "SELECT * FROM album WHERE EXISTS(SELECT * FROM song WHERE song.albumId = album.id AND (song.inLibrary IS NOT NULL OR song.isLocal = 1)) ORDER BY year",
    )
    fun albumsByYearAsc(): Flow<List<Album>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        "SELECT * FROM album WHERE EXISTS(SELECT * FROM song WHERE song.albumId = album.id AND (song.inLibrary IS NOT NULL OR song.isLocal = 1)) ORDER BY songCount",
    )
    fun albumsBySongCountAsc(): Flow<List<Album>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        "SELECT * FROM album WHERE EXISTS(SELECT * FROM song WHERE song.albumId = album.id AND (song.inLibrary IS NOT NULL OR song.isLocal = 1)) ORDER BY duration",
    )
    fun albumsByLengthAsc(): Flow<List<Album>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        """
        SELECT album.*
        FROM album
                 JOIN song
                      ON song.albumId = album.id
        WHERE EXISTS(SELECT * FROM song WHERE song.albumId = album.id AND (song.inLibrary IS NOT NULL OR song.isLocal = 1))
        GROUP BY album.id
        ORDER BY SUM(song.totalPlayTime)
    """,
    )
    fun albumsByPlayTimeAsc(): Flow<List<Album>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        """
        SELECT album.*
        FROM album
                 JOIN song
                      ON song.albumId = album.id
        WHERE EXISTS(SELECT * FROM song WHERE song.albumId = album.id AND (song.inLibrary IS NOT NULL OR song.isLocal = 1))
        GROUP BY album.id
        ORDER BY SUM(song.totalPlayTime) DESC, album.rowId DESC LIMIT :limit
    """,
    )
    fun albumsPreview(limit: Int = 8): Flow<List<Album>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query("SELECT * FROM album WHERE bookmarkedAt IS NOT NULL ORDER BY rowId")
    fun albumsLikedByCreateDateAsc(): Flow<List<Album>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query("SELECT * FROM album WHERE bookmarkedAt IS NOT NULL ORDER BY title")
    fun albumsLikedByNameAsc(): Flow<List<Album>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query("SELECT * FROM album WHERE bookmarkedAt IS NOT NULL ORDER BY year")
    fun albumsLikedByYearAsc(): Flow<List<Album>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query("SELECT * FROM album WHERE bookmarkedAt IS NOT NULL ORDER BY songCount")
    fun albumsLikedBySongCountAsc(): Flow<List<Album>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query("SELECT * FROM album WHERE bookmarkedAt IS NOT NULL ORDER BY duration")
    fun albumsLikedByLengthAsc(): Flow<List<Album>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        """
        SELECT album.*
        FROM album
                 JOIN song
                      ON song.albumId = album.id
        WHERE bookmarkedAt IS NOT NULL
        GROUP BY album.id
        ORDER BY SUM(song.totalPlayTime)
    """,
    )
    fun albumsLikedByPlayTimeAsc(): Flow<List<Album>>

    fun albums(
        sortType: AlbumSortType,
        descending: Boolean,
    ) = when (sortType) {
        AlbumSortType.CREATE_DATE -> {
            albumsByCreateDateAsc()
        }

        AlbumSortType.NAME -> {
            albumsByNameAsc().map { albums ->
                val collator = Collator.getInstance(Locale.getDefault())
                collator.strength = Collator.PRIMARY
                albums.sortedWith(compareBy(collator) { it.album.title })
            }
        }

        AlbumSortType.ARTIST -> {
            albumsByCreateDateAsc().map { albums ->
                val collator = Collator.getInstance(Locale.getDefault())
                collator.strength = Collator.PRIMARY
                albums.sortedByArtistKey(collator) { album -> album.artists.joinToString("") { artist -> artist.name } }
            }
        }

        AlbumSortType.YEAR -> {
            albumsByYearAsc()
        }

        AlbumSortType.SONG_COUNT -> {
            albumsBySongCountAsc()
        }

        AlbumSortType.LENGTH -> {
            albumsByLengthAsc()
        }

        AlbumSortType.PLAY_TIME -> {
            albumsByPlayTimeAsc()
        }
    }.map { albums ->
        albums.filter { album -> album.artists.none { it.blockedAt != null } }.reversed(descending)
    }

    fun albumsLiked(
        sortType: AlbumSortType,
        descending: Boolean,
    ) = when (sortType) {
        AlbumSortType.CREATE_DATE -> {
            albumsLikedByCreateDateAsc()
        }

        AlbumSortType.NAME -> {
            albumsLikedByNameAsc().map { albums ->
                val collator = Collator.getInstance(Locale.getDefault())
                collator.strength = Collator.PRIMARY
                albums.sortedWith(compareBy(collator) { it.album.title })
            }
        }

        AlbumSortType.ARTIST -> {
            albumsLikedByCreateDateAsc().map { albums ->
                val collator = Collator.getInstance(Locale.getDefault())
                collator.strength = Collator.PRIMARY
                albums.sortedByArtistKey(collator) { album -> album.artists.joinToString("") { artist -> artist.name } }
            }
        }

        AlbumSortType.YEAR -> {
            albumsLikedByYearAsc()
        }

        AlbumSortType.SONG_COUNT -> {
            albumsLikedBySongCountAsc()
        }

        AlbumSortType.LENGTH -> {
            albumsLikedByLengthAsc()
        }

        AlbumSortType.PLAY_TIME -> {
            albumsLikedByPlayTimeAsc()
        }
    }.map { albums ->
        albums.filter { album -> album.artists.none { it.blockedAt != null } }.reversed(descending)
    }

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query("SELECT * FROM album WHERE id = COALESCE((SELECT targetId FROM local_music_alias WHERE sourceId = :id AND kind = 'album'), :id)")
    fun album(id: String): Flow<Album?>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query("SELECT * FROM album WHERE id IN (:ids) ORDER BY rowId")
    fun albumsByRowId(ids: Collection<String>): Flow<List<Album>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query("SELECT * FROM album WHERE id IN (:ids) ORDER BY title")
    fun albumsByTitle(ids: Collection<String>): Flow<List<Album>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query("SELECT * FROM album WHERE id IN (:ids) ORDER BY year")
    fun albumsByYear(ids: Collection<String>): Flow<List<Album>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query("SELECT * FROM album WHERE id IN (:ids) ORDER BY songCount")
    fun albumsBySongCount(ids: Collection<String>): Flow<List<Album>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query("SELECT * FROM album WHERE id IN (:ids) ORDER BY duration")
    fun albumsByDuration(ids: Collection<String>): Flow<List<Album>>

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        """
        SELECT album.*
        FROM album
        LEFT JOIN song ON song.albumId = album.id
        WHERE album.id IN (:ids)
        GROUP BY album.id
        ORDER BY COALESCE(SUM(song.totalPlayTime), 0)
        """,
    )
    fun albumsByPlayTime(ids: Collection<String>): Flow<List<Album>>

    fun albumsByIds(
        ids: Collection<String>,
        sortType: AlbumSortType,
        descending: Boolean,
    ): Flow<List<Album>> {
        if (ids.isEmpty()) return kotlinx.coroutines.flow.flowOf(emptyList())
        return when (sortType) {
            AlbumSortType.CREATE_DATE -> {
                albumsByRowId(ids)
            }

            AlbumSortType.NAME -> {
                albumsByTitle(ids).map { albums ->
                    val collator = Collator.getInstance(java.util.Locale.getDefault())
                    collator.strength = Collator.PRIMARY
                    albums.sortedWith(compareBy(collator) { it.album.title })
                }
            }

            AlbumSortType.ARTIST -> {
                albumsByRowId(ids).map { albums ->
                    val collator = Collator.getInstance(java.util.Locale.getDefault())
                    collator.strength = Collator.PRIMARY
                    albums.sortedByArtistKey(collator) { album -> album.artists.joinToString("") { artist -> artist.name } }
                }
            }

            AlbumSortType.YEAR -> {
                albumsByYear(ids)
            }

            AlbumSortType.SONG_COUNT -> {
                albumsBySongCount(ids)
            }

            AlbumSortType.LENGTH -> {
                albumsByDuration(ids)
            }

            AlbumSortType.PLAY_TIME -> {
                albumsByPlayTime(ids)
            }
        }.map { albums ->
            albums.filter { album -> album.artists.none { it.blockedAt != null } }.reversed(descending)
        }
    }

    @Transaction
    @Query("SELECT * FROM album WHERE id = COALESCE((SELECT targetId FROM local_music_alias WHERE sourceId = :albumId AND kind = 'album'), :albumId)")
    fun albumWithUnorderedSongs(albumId: String): Flow<AlbumWithSongs?>

    fun albumWithSongs(albumId: String): Flow<AlbumWithSongs?> =
        combine(albumWithUnorderedSongs(albumId), albumSongs(albumId)) { album, songs ->
            album?.copy(songs = songs)
        }

    @Transaction
    @Query("SELECT * FROM album_artist_map WHERE albumId = :albumId")
    fun albumArtistMaps(albumId: String): List<AlbumArtistMap>

    @Transaction
    @Query(
        "SELECT *, (SELECT COUNT(*) FROM playlist_song_map WHERE playlistId = playlist.id) AS songCount FROM playlist WHERE bookmarkedAt IS NOT NULL ORDER BY rowId",
    )
    fun playlistsByCreateDateAsc(): Flow<List<Playlist>>

    @Transaction
    @Query(
        "SELECT *, (SELECT COUNT(*) FROM playlist_song_map WHERE playlistId = playlist.id) AS songCount FROM playlist WHERE bookmarkedAt IS NOT NULL ORDER BY lastUpdateTime",
    )
    fun playlistsByUpdatedDateAsc(): Flow<List<Playlist>>

    @Transaction
    @Query(
        "SELECT *, (SELECT COUNT(*) FROM playlist_song_map WHERE playlistId = playlist.id) AS songCount FROM playlist WHERE bookmarkedAt IS NOT NULL ORDER BY name",
    )
    fun playlistsByNameAsc(): Flow<List<Playlist>>

    @Transaction
    @Query(
        "SELECT *, (SELECT COUNT(*) FROM playlist_song_map WHERE playlistId = playlist.id) AS songCount FROM playlist WHERE bookmarkedAt IS NOT NULL ORDER BY songCount",
    )
    fun playlistsBySongCountAsc(): Flow<List<Playlist>>

    @Transaction
    @Query(
        "SELECT *, (SELECT COUNT(*) FROM playlist_song_map WHERE playlistId = playlist.id) AS songCount FROM playlist WHERE bookmarkedAt IS NOT NULL ORDER BY COALESCE(customOrder, rowId), rowId",
    )
    fun playlistsByCustomOrderAsc(): Flow<List<Playlist>>

    fun playlists(
        sortType: PlaylistSortType,
        descending: Boolean,
    ) = when (sortType) {
        PlaylistSortType.CREATE_DATE -> {
            playlistsByCreateDateAsc()
        }

        PlaylistSortType.NAME -> {
            playlistsByNameAsc().map { playlists ->
                val collator = Collator.getInstance(Locale.getDefault())
                collator.strength = Collator.PRIMARY
                playlists.sortedWith(compareBy(collator) { it.playlist.name })
            }
        }

        PlaylistSortType.SONG_COUNT -> {
            playlistsBySongCountAsc()
        }

        PlaylistSortType.LAST_UPDATED -> {
            playlistsByUpdatedDateAsc()
        }

        PlaylistSortType.CUSTOM -> {
            playlistsByCustomOrderAsc()
        }
    }.map { list ->
        if (descending && sortType != PlaylistSortType.CUSTOM) list.asReversed() else list
    }

    @Query("UPDATE playlist SET customOrder = :customOrder WHERE id = :playlistId")
    fun setPlaylistCustomOrder(
        playlistId: String,
        customOrder: Int?,
    )

    @Query(
        """
        UPDATE playlist SET thumbnailUrl = :thumbnailUrl
        WHERE browseId = :browseId AND thumbnailUrl = :previousThumbnailUrl
        """,
    )
    fun refreshPlaylistThumbnail(
        browseId: String,
        previousThumbnailUrl: String,
        thumbnailUrl: String,
    )

    @Query("UPDATE playlist SET songSortType = :sortType, songSortDescending = :descending WHERE id = :playlistId")
    fun updatePlaylistSortPreference(
        playlistId: String,
        sortType: String?,
        descending: Boolean?,
    )

    @Query("SELECT MAX(customOrder) FROM playlist WHERE bookmarkedAt IS NOT NULL")
    fun maxPlaylistCustomOrder(): Int?

    @Transaction
    @Query(
        "SELECT *, (SELECT COUNT(*) FROM playlist_song_map WHERE playlistId = playlist.id) AS songCount FROM playlist WHERE id = :playlistId",
    )
    fun playlist(playlistId: String): Flow<Playlist?>

    @Transaction
    @Query(
        "SELECT *, (SELECT COUNT(*) FROM playlist_song_map WHERE playlistId = playlist.id) AS songCount FROM playlist WHERE id = :playlistId LIMIT 1",
    )
    suspend fun getPlaylistById(playlistId: String): Playlist?

    @Transaction
    @Query(
        "SELECT *, (SELECT COUNT(*) FROM playlist_song_map WHERE playlistId = playlist.id) AS songCount FROM playlist WHERE id = :playlistId LIMIT 1",
    )
    fun getPlaylistByIdBlocking(playlistId: String): Playlist?

    @Transaction
    @Query(
        "SELECT *, (SELECT COUNT(*) FROM playlist_song_map WHERE playlistId = playlist.id) AS songCount FROM playlist WHERE isEditable AND bookmarkedAt IS NOT NULL ORDER BY rowId",
    )
    fun editablePlaylistsByCreateDateAsc(): Flow<List<Playlist>>

    @Query(
        """
        SELECT
            playlist_song_map.playlistId AS playlistId,
            COALESCE(SUM(playCount.count), 0) AS playCount
        FROM playlist_song_map
        LEFT JOIN playCount ON playCount.song = playlist_song_map.songId
        GROUP BY playlist_song_map.playlistId
        """,
    )
    fun playlistPlayCounts(): Flow<List<PlaylistPlayCount>>

    @Transaction
    // Vibra: match both canonical browseId and legacy VL-prefixed rows deterministically so Save/Saved state never desyncs.
    @Query(
        """
        SELECT *, (SELECT COUNT(*) FROM playlist_song_map WHERE playlistId = playlist.id) AS songCount
        FROM playlist
        WHERE browseId = :browseId OR browseId = 'VL' || :browseId
        ORDER BY CASE WHEN browseId = :browseId THEN 0 ELSE 1 END, bookmarkedAt DESC
        LIMIT 1
        """,
    )
    fun playlistByBrowseId(browseId: String): Flow<Playlist?>

    @Query("SELECT * FROM playlist WHERE browseId = :browseId LIMIT 1")
    fun playlistEntityByBrowseId(browseId: String): PlaylistEntity?

    // Vibra: fetch all remote-backed playlists (bookmarked or not) so PL/VLPL dedup can merge without losing bookmarked copies.
    @Transaction
    @Query(
        """
        SELECT *, (SELECT COUNT(*) FROM playlist_song_map WHERE playlistId = playlist.id) AS songCount
        FROM playlist
        WHERE browseId IS NOT NULL AND TRIM(browseId) != ''
        ORDER BY name
        """,
    )
    suspend fun playlistsWithBrowseId(): List<Playlist>

    // Vibra: re-read fresh PL/VLPL duplicate rows inside a transaction before merging.
    @Transaction
    @Query(
        """
        SELECT *, (SELECT COUNT(*) FROM playlist_song_map WHERE playlistId = playlist.id) AS songCount
        FROM playlist
        WHERE browseId IS NOT NULL AND (
            TRIM(browseId) = :normalizedBrowseId OR TRIM(browseId) = 'VL' || :normalizedBrowseId
        )
        """,
    )
    suspend fun playlistsByNormalizedBrowseId(normalizedBrowseId: String): List<Playlist>

    @Transaction
    @Query("SELECT COUNT(*) from playlist_song_map WHERE playlistId = :playlistId AND songId = :songId LIMIT 1")
    fun checkInPlaylist(
        playlistId: String,
        songId: String,
    ): Int

    @Query("SELECT songId from playlist_song_map WHERE playlistId = :playlistId AND songId IN (:songIds)")
    fun playlistDuplicates(
        playlistId: String,
        songIds: List<String>,
    ): List<String>

    @Transaction
    fun addSongToPlaylist(
        playlist: Playlist,
        songIds: List<String>,
    ) {
        addSongEntriesToPlaylist(
            playlist = playlist,
            songEntries = songIds.map { songId -> songId to null },
        )
    }

    @Transaction
    fun addSongEntriesToPlaylist(
        playlist: Playlist,
        songEntries: List<Pair<String, String?>>,
    ) {
        var position = playlist.songCount
        songEntries.forEach { (songId, setVideoId) ->
            insert(
                PlaylistSongMap(
                    songId = songId,
                    playlistId = playlist.id,
                    position = position++,
                    setVideoId = setVideoId,
                ),
            )
        }
        if (songEntries.isNotEmpty()) {
            update(playlist.playlist.copy(lastUpdateTime = LocalDateTime.now()))
        }
    }

    @Transaction
    @Query("SELECT * FROM song WHERE title LIKE '%' || :escapedQuery || '%' ESCAPE '\\' AND (inLibrary IS NOT NULL OR isLocal = 1) LIMIT :previewSize")
    fun searchSongsRaw(
        escapedQuery: String,
        previewSize: Int = Int.MAX_VALUE,
    ): Flow<List<Song>>

    // Vibra: single-escape wrapper so LIKE wildcards (%, _, \) match literally across all callers.
    fun searchSongs(
        query: String,
        previewSize: Int = Int.MAX_VALUE,
    ): Flow<List<Song>> = searchSongsRaw(app.vibra.search.escapeSqlLikeQuery(query), previewSize)

    @Transaction
    @Query("SELECT * FROM song WHERE inLibrary IS NOT NULL OR isLocal ORDER BY rowId")
    fun importSongCandidates(): Flow<List<Song>>

    @Query("SELECT COUNT(1) FROM song WHERE title LIKE '%' || :escapedQuery || '%' ESCAPE '\\' AND (inLibrary IS NOT NULL OR isLocal = 1)")
    suspend fun searchSongsCountRaw(escapedQuery: String): Int

    suspend fun searchSongsCount(query: String): Int =
        searchSongsCountRaw(app.vibra.search.escapeSqlLikeQuery(query))

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        "SELECT *, (SELECT COUNT(1) FROM library_song_artist_map JOIN song ON library_song_artist_map.songId = song.id WHERE artistId = artist.id AND (song.inLibrary IS NOT NULL OR song.isLocal = 1)) AS songCount FROM artist WHERE name LIKE '%' || :escapedQuery || '%' ESCAPE '\\' AND songCount > 0 LIMIT :previewSize",
    )
    fun searchArtistsRaw(
        escapedQuery: String,
        previewSize: Int = Int.MAX_VALUE,
    ): Flow<List<Artist>>

    fun searchArtists(
        query: String,
        previewSize: Int = Int.MAX_VALUE,
    ): Flow<List<Artist>> = searchArtistsRaw(app.vibra.search.escapeSqlLikeQuery(query), previewSize)

    @Query(
        "SELECT COUNT(1) FROM artist WHERE name LIKE '%' || :escapedQuery || '%' ESCAPE '\\' AND EXISTS(SELECT 1 FROM library_song_artist_map JOIN song ON library_song_artist_map.songId = song.id WHERE artistId = artist.id AND (song.inLibrary IS NOT NULL OR song.isLocal = 1))",
    )
    suspend fun searchArtistsCountRaw(escapedQuery: String): Int

    suspend fun searchArtistsCount(query: String): Int =
        searchArtistsCountRaw(app.vibra.search.escapeSqlLikeQuery(query))

    @Transaction
    @SuppressWarnings(RoomWarnings.QUERY_MISMATCH)
    @Query(
        "SELECT * FROM album WHERE title LIKE '%' || :escapedQuery || '%' ESCAPE '\\' AND EXISTS(SELECT * FROM song WHERE song.albumId = album.id AND (song.inLibrary IS NOT NULL OR song.isLocal = 1)) LIMIT :previewSize",
    )
    fun searchAlbumsRaw(
        escapedQuery: String,
        previewSize: Int = Int.MAX_VALUE,
    ): Flow<List<Album>>

    fun searchAlbums(
        query: String,
        previewSize: Int = Int.MAX_VALUE,
    ): Flow<List<Album>> = searchAlbumsRaw(app.vibra.search.escapeSqlLikeQuery(query), previewSize)

    @Query(
        "SELECT COUNT(1) FROM album WHERE title LIKE '%' || :escapedQuery || '%' ESCAPE '\\' AND EXISTS(SELECT 1 FROM song WHERE song.albumId = album.id AND (song.inLibrary IS NOT NULL OR song.isLocal = 1))",
    )
    suspend fun searchAlbumsCountRaw(escapedQuery: String): Int

    suspend fun searchAlbumsCount(query: String): Int =
        searchAlbumsCountRaw(app.vibra.search.escapeSqlLikeQuery(query))

    @Transaction
    @Query(
        "SELECT *, (SELECT COUNT(*) FROM playlist_song_map WHERE playlistId = playlist.id) AS songCount FROM playlist WHERE name LIKE '%' || :escapedQuery || '%' ESCAPE '\\' LIMIT :previewSize",
    )
    fun searchPlaylistsRaw(
        escapedQuery: String,
        previewSize: Int = Int.MAX_VALUE,
    ): Flow<List<Playlist>>

    fun searchPlaylists(
        query: String,
        previewSize: Int = Int.MAX_VALUE,
    ): Flow<List<Playlist>> = searchPlaylistsRaw(app.vibra.search.escapeSqlLikeQuery(query), previewSize)

    @Query("SELECT COUNT(1) FROM playlist WHERE name LIKE '%' || :escapedQuery || '%' ESCAPE '\\'")
    suspend fun searchPlaylistsCountRaw(escapedQuery: String): Int

    suspend fun searchPlaylistsCount(query: String): Int =
        searchPlaylistsCountRaw(app.vibra.search.escapeSqlLikeQuery(query))

    // Vibra: lightweight local listening/library affinity queries for client-side search personalization
    // (zero YouTube account history impact).
    @Query(
        """
        SELECT id, liked, (inLibrary IS NOT NULL) AS inLibrary, totalPlayTime
        FROM song
        WHERE liked = 1 OR inLibrary IS NOT NULL OR totalPlayTime > 0
        ORDER BY liked DESC, totalPlayTime DESC
        LIMIT 500
        """,
    )
    suspend fun searchSongAffinityRows(): List<app.vibra.search.SearchSongAffinityRow>

    @Query(
        """
        SELECT artist.id AS id,
               artist.name AS name,
               (artist.bookmarkedAt IS NOT NULL) AS bookmarked,
               COALESCE(SUM(song.totalPlayTime), 0) AS totalPlayTime,
               COALESCE(SUM(CASE WHEN song.liked = 1 THEN 1 ELSE 0 END), 0) AS likedSongs
        FROM artist
        LEFT JOIN song_artist_map ON artist.id = song_artist_map.artistId
        LEFT JOIN song ON song_artist_map.songId = song.id
        WHERE artist.bookmarkedAt IS NOT NULL
           OR song.liked = 1
           OR song.inLibrary IS NOT NULL
           OR song.totalPlayTime > 0
        GROUP BY artist.id
        ORDER BY bookmarked DESC, likedSongs DESC, totalPlayTime DESC
        LIMIT 300
        """,
    )
    suspend fun searchArtistAffinityRows(): List<app.vibra.search.SearchArtistAffinityRow>

    @Query(
        """
        SELECT id, (bookmarkedAt IS NOT NULL OR inLibrary IS NOT NULL) AS saved
        FROM album
        WHERE bookmarkedAt IS NOT NULL OR inLibrary IS NOT NULL
        LIMIT 300
        """,
    )
    suspend fun searchAlbumAffinityRows(): List<app.vibra.search.SearchAlbumAffinityRow>

    @Transaction
    @Query("SELECT * FROM event ORDER BY rowId DESC LIMIT :limit OFFSET :offset")
    suspend fun events(
        limit: Int,
        offset: Int,
    ): List<EventWithSong>

    @Transaction
    @Query(
        """
        SELECT song.*
        FROM song
        JOIN (
            SELECT songId, MAX(rowId) AS latestRowId
            FROM event
            GROUP BY songId
            ORDER BY latestRowId DESC
            LIMIT :limit
        ) recent ON song.id = recent.songId
        ORDER BY recent.latestRowId DESC
        """,
    )
    fun recentSongs(limit: Int = 100): Flow<List<Song>>

    @Query("SELECT * FROM library_top_mix ORDER BY position LIMIT :limit")
    fun libraryTopMixes(limit: Int): Flow<List<LibraryTopMixEntity>>

    @Transaction
    @Query(
        """
        SELECT song.*
        FROM song
        INNER JOIN library_top_mix_song_map ON library_top_mix_song_map.songId = song.id
        WHERE library_top_mix_song_map.mixId = :mixId
        ORDER BY library_top_mix_song_map.position
        """,
    )
    fun libraryTopMixSongs(mixId: String): List<Song>

    @Query(
        """
        SELECT CAST(strftime('%H', datetime(timestamp / 1000, 'unixepoch', 'localtime')) AS INTEGER) AS slot,
               SUM(playTime) AS timeListened
        FROM event
        WHERE timestamp > :fromTimestamp AND timestamp <= :toTimestamp
        GROUP BY slot
        ORDER BY slot
        """,
    )
    fun listeningByHour(
        fromTimestamp: Long,
        toTimestamp: Long,
    ): Flow<List<ListeningBySlot>>

    @Query(
        """
        SELECT CAST(strftime('%w', datetime(timestamp / 1000, 'unixepoch', 'localtime')) AS INTEGER) AS slot,
               SUM(playTime) AS timeListened
        FROM event
        WHERE timestamp > :fromTimestamp AND timestamp <= :toTimestamp
        GROUP BY slot
        ORDER BY slot
        """,
    )
    fun listeningByDayOfWeek(
        fromTimestamp: Long,
        toTimestamp: Long,
    ): Flow<List<ListeningBySlot>>

    @Query(
        """
        SELECT COUNT(1) AS totalPlayCount,
               COALESCE(SUM(playTime), 0) AS totalTimeListened
        FROM event
        WHERE timestamp > :fromTimestamp AND timestamp <= :toTimestamp
        """,
    )
    fun listeningTotals(
        fromTimestamp: Long,
        toTimestamp: Long,
    ): Flow<ListeningTotals>

    @Transaction
    @Query("SELECT * FROM event ORDER BY timestamp ASC LIMIT 1")
    fun firstEvent(): Flow<EventWithSong?>

    @Query("SELECT songId FROM event ORDER BY timestamp DESC LIMIT 1")
    fun lastEventSongId(): Flow<String?>

    // Vibra: timezone-safe stats queries (timestamps are LocalDateTime stored at ZoneOffset.UTC).
    @Query("SELECT DISTINCT timestamp / 86400000 AS epochDay FROM event ORDER BY epochDay DESC LIMIT 400")
    fun distinctListeningEpochDays(): Flow<List<Long>>

    @Query("SELECT songId, timestamp AS timestampUtcMillis, playTime AS playTimeMs FROM event WHERE timestamp >= :fromTimeStamp ORDER BY timestamp ASC")
    fun listeningEventsSince(fromTimeStamp: Long): Flow<List<app.vibra.ui.profile.ListeningEventPoint>>

    @Query("SELECT songId, MIN(timestamp) AS firstTimestampUtcMillis FROM event GROUP BY songId")
    fun songFirstSeenTimestamps(): Flow<List<SongFirstSeenRow>>

    @Query(
        """
        SELECT DISTINCT event.timestamp / 86400000 AS epochDay
        FROM event
        JOIN song ON song.id = event.songId
        WHERE song.isPodcast = 0
          AND NOT EXISTS (
              SELECT 1 FROM podcast p
              WHERE p.browseId = song.albumId
                 OR (p.playlistId IS NOT NULL AND song.albumId IS NOT NULL AND p.playlistId = song.albumId)
          )
        ORDER BY epochDay DESC
        LIMIT 400
    """,
    )
    fun distinctMusicListeningEpochDays(): Flow<List<Long>>

    @Query(
        """
        SELECT event.songId AS songId,
               event.timestamp AS timestampUtcMillis,
               event.playTime AS playTimeMs
        FROM event
        JOIN song ON song.id = event.songId
        WHERE song.isPodcast = 0
          AND NOT EXISTS (
              SELECT 1 FROM podcast p
              WHERE p.browseId = song.albumId
                 OR (p.playlistId IS NOT NULL AND song.albumId IS NOT NULL AND p.playlistId = song.albumId)
          )
          AND event.timestamp >= :fromTimeStamp
        ORDER BY event.timestamp ASC
    """,
    )
    fun musicListeningEventsSince(fromTimeStamp: Long): Flow<List<app.vibra.ui.profile.ListeningEventPoint>>

    @Query(
        """
        SELECT event.songId AS songId,
               MIN(event.timestamp) AS firstTimestampUtcMillis
        FROM event
        JOIN song ON song.id = event.songId
        WHERE song.isPodcast = 0
          AND NOT EXISTS (
              SELECT 1 FROM podcast p
              WHERE p.browseId = song.albumId
                 OR (p.playlistId IS NOT NULL AND song.albumId IS NOT NULL AND p.playlistId = song.albumId)
          )
        GROUP BY event.songId
    """,
    )
    fun musicSongFirstSeenTimestamps(): Flow<List<SongFirstSeenRow>>

    @Transaction
    @Query("DELETE FROM event")
    fun clearListenHistory()

    @Query("UPDATE song SET totalPlayTime = 0 WHERE totalPlayTime != 0")
    suspend fun resetTotalPlayTime()

    @Query("DELETE FROM playCount")
    suspend fun clearPlayCounts()

    @Transaction
    @Query("DELETE FROM event WHERE id IN (:eventIds)")
    fun deleteEventsByIds(eventIds: List<Long>)

    @Transaction
    @Query("SELECT * FROM search_history WHERE `query` LIKE :escapedQuery || '%' ESCAPE '\\' ORDER BY id DESC")
    fun searchHistoryRaw(escapedQuery: String = ""): Flow<List<SearchHistory>>

    // Vibra: single-escape wrapper so search history prefix matching treats %, _, \ literally.
    fun searchHistory(query: String = ""): Flow<List<SearchHistory>> =
        searchHistoryRaw(app.vibra.search.escapeSqlLikeQuery(query))

    // Vibra: atomic case-insensitive search history upsert (prevents "Bresh" vs "bresh" duplicates without schema migration).
    @Query("DELETE FROM search_history WHERE LOWER(`query`) = LOWER(:query)")
    fun deleteSearchHistoryIgnoreCase(query: String)

    @Transaction
    fun upsertSearchHistory(query: String) {
        val normalized = app.vibra.search.normalizeSearchWhitespace(query)
        if (normalized.isEmpty()) return
        deleteSearchHistoryIgnoreCase(normalized)
        insert(SearchHistory(query = normalized))
    }

    @Transaction
    @Query("DELETE FROM search_history")
    fun clearSearchHistory()

    // Vibra: projection for first-seen song timestamps (New discoveries counter).
    data class SongFirstSeenRow(
        val songId: String,
        val firstTimestampUtcMillis: Long,
    )

    @Query("UPDATE song SET totalPlayTime = totalPlayTime + :playTime WHERE id = :songId")
    fun incrementTotalPlayTime(
        songId: String,
        playTime: Long,
    )

    @Query("UPDATE playCount SET count = count + 1 WHERE song = :songId AND year = :year AND month = :month")
    suspend fun incrementPlayCount(
        songId: String,
        year: Int,
        month: Int,
    )

    /**
     * Increment by one the play count with today's year and month.
     */
    suspend fun incrementPlayCount(songId: String) {
        val time = LocalDateTime.now().atOffset(ZoneOffset.UTC)
        val oldCount = getPlayCountByMonth(songId, time.year, time.monthValue).first()

        // add new
        if (oldCount <= 0) {
            insert(PlayCountEntity(songId, time.year, time.monthValue, 0))
        }
        incrementPlayCount(songId, time.year, time.monthValue)
    }

    @Transaction
    @Query("UPDATE song SET inLibrary = :inLibrary WHERE id = :songId")
    fun inLibrary(
        songId: String,
        inLibrary: LocalDateTime?,
    )

    @Transaction
    @Query("SELECT COUNT(1) FROM related_song_map WHERE songId = :songId LIMIT 1")
    fun hasRelatedSongs(songId: String): Boolean

    @Transaction
    @Query(
        "SELECT song.* FROM (SELECT * from related_song_map GROUP BY relatedSongId) map JOIN song ON song.id = map.relatedSongId where songId = :songId",
    )
    fun getRelatedSongs(songId: String): Flow<List<Song>>

    @Transaction
    @Query(
        """
        SELECT song.*
        FROM (SELECT *
              FROM related_song_map
              GROUP BY relatedSongId) map
                 JOIN
             song
             ON song.id = map.relatedSongId
        WHERE songId = :songId
        """,
    )
    fun relatedSongs(songId: String): List<Song>

    @Transaction
    @Query(
        """
        UPDATE playlist_song_map SET position = 
            CASE 
                WHEN position < :fromPosition THEN position + 1
                WHEN position > :fromPosition THEN position - 1
                ELSE :toPosition
            END 
        WHERE playlistId = :playlistId AND position BETWEEN MIN(:fromPosition, :toPosition) AND MAX(:fromPosition, :toPosition)
    """,
    )
    fun move(
        playlistId: String,
        fromPosition: Int,
        toPosition: Int,
    )

    @Transaction
    @Query("DELETE FROM playlist_song_map WHERE playlistId = :playlistId")
    fun clearPlaylist(playlistId: String)

    // Vibra: clear only remote entries during YTM playlist sync, preserving device-local tracks (isLocal = 1).
    @Transaction
    @Query(
        "DELETE FROM playlist_song_map " +
            "WHERE playlistId = :playlistId " +
            "AND NOT EXISTS (SELECT 1 FROM song WHERE song.id = playlist_song_map.songId AND song.isLocal = 1)",
    )
    fun clearRemotePlaylistEntries(playlistId: String)

    @Upsert
    fun upsert(alias: LocalMusicAlias)

    @Query("UPDATE local_music_alias SET targetId = :targetId WHERE targetId = :sourceId AND kind = :kind")
    fun redirectLocalMusicAliases(sourceId: String, targetId: String, kind: String)

    @Query("DELETE FROM local_music_alias WHERE sourceId = :sourceId AND kind = :kind")
    fun deleteLocalMusicAlias(sourceId: String, kind: String)

    @Query("SELECT * FROM album_artist_map")
    fun catalogAlbumArtistMaps(): List<AlbumArtistMap>

    @Query("UPDATE album SET songCount = (SELECT COUNT(*) FROM song_album_map WHERE albumId = album.id), duration = COALESCE((SELECT SUM(song.duration) FROM song JOIN song_album_map ON song.id = song_album_map.songId WHERE song_album_map.albumId = album.id), 0) WHERE isLocal = 1")
    fun refreshLocalAlbumCounts()

    @Query("SELECT thumbnailUrl FROM song WHERE thumbnailUrl IS NOT NULL UNION SELECT thumbnailUrl FROM album WHERE thumbnailUrl IS NOT NULL UNION SELECT thumbnailUrl FROM artist WHERE thumbnailUrl IS NOT NULL")
    fun localArtworkUrls(): List<String>

    @Query("SELECT * FROM artist")
    fun catalogArtistEntities(): List<ArtistEntity>

    @Query("SELECT * FROM album")
    fun catalogAlbumEntities(): List<AlbumEntity>

    @Query("SELECT artist.* FROM artist JOIN album_artist_map ON artist.id = album_artist_map.artistId WHERE albumId = :albumId ORDER BY album_artist_map.`order`")
    fun albumArtistEntities(albumId: String): List<ArtistEntity>

    @Query("SELECT * FROM album WHERE id = :albumId")
    fun albumEntity(albumId: String): AlbumEntity?

    @Query("INSERT OR IGNORE INTO song_artist_map (songId, artistId, position) SELECT songId, :targetId, position FROM song_artist_map WHERE artistId = :sourceId")
    fun copyArtistSongLinks(sourceId: String, targetId: String)

    @Query("INSERT OR IGNORE INTO album_artist_map (albumId, artistId, `order`) SELECT albumId, :targetId, `order` FROM album_artist_map WHERE artistId = :sourceId")
    fun copyArtistAlbumLinks(sourceId: String, targetId: String)

    @Query("INSERT OR IGNORE INTO song_album_map (songId, albumId, `index`) SELECT songId, :targetId, `index` FROM song_album_map WHERE albumId = :sourceId")
    fun copyAlbumSongLinks(sourceId: String, targetId: String)

    @Query("UPDATE song SET albumId = :targetId WHERE albumId = :sourceId AND isLocal = 1")
    fun moveLocalSongsToAlbum(sourceId: String, targetId: String)

    @Transaction
    fun mergeLocalArtist(sourceId: String, targetId: String) {
        if (sourceId == targetId) return
        val source = getArtistById(sourceId)?.takeIf { it.isLocal } ?: return
        val target = getArtistById(targetId) ?: return
        updateArtistEntity(target.copy(
            thumbnailUrl = target.thumbnailUrl ?: source.thumbnailUrl,
            bookmarkedAt = target.bookmarkedAt ?: source.bookmarkedAt,
            blockedAt = target.blockedAt ?: source.blockedAt,
        ))
        copyArtistSongLinks(sourceId, targetId)
        copyArtistAlbumLinks(sourceId, targetId)
        redirectLocalMusicAliases(sourceId, targetId, "artist")
        upsert(LocalMusicAlias(sourceId, targetId, "artist"))
        delete(source)
    }

    @Transaction
    fun mergeLocalAlbum(sourceId: String, targetId: String) {
        if (sourceId == targetId) return
        val source = albumEntity(sourceId)?.takeIf { it.isLocal } ?: return
        val target = albumEntity(targetId) ?: return
        updateAlbumEntity(target.copy(
            thumbnailUrl = target.thumbnailUrl ?: source.thumbnailUrl,
            year = target.year ?: source.year,
            bookmarkedAt = target.bookmarkedAt ?: source.bookmarkedAt,
            likedDate = target.likedDate ?: source.likedDate,
            inLibrary = target.inLibrary ?: source.inLibrary,
        ))
        copyAlbumSongLinks(sourceId, targetId)
        moveLocalSongsToAlbum(sourceId, targetId)
        redirectLocalMusicAliases(sourceId, targetId, "album")
        upsert(LocalMusicAlias(sourceId, targetId, "album"))
        delete(source)
    }

    @Transaction
    fun reconcileLocalArtist(artistId: String) {
        val target = getArtistById(artistId)?.takeIf { !it.isLocal && it.isYouTubeArtist } ?: return
        val key = LocalMusicIdentity.normalize(target.name)
        val candidates = catalogArtistEntities().filter { LocalMusicIdentity.normalize(it.name) == key }
        if (candidates.count { !it.isLocal && it.isYouTubeArtist } != 1) return
        candidates.filter { it.isLocal }.forEach { mergeLocalArtist(it.id, target.id) }
    }

    @Transaction
    fun reconcileLocalAlbum(albumId: String) {
        val target = albumEntity(albumId)?.takeIf { !it.isLocal } ?: return
        val targetArtists = albumArtistEntities(albumId).map { LocalMusicIdentity.normalize(it.name) }.toSet()
        if (targetArtists.isEmpty()) return
        val key = LocalMusicIdentity.normalize(target.title)
        val candidates = catalogAlbumEntities().filter { candidate ->
            LocalMusicIdentity.normalize(candidate.title) == key &&
                (candidate.year == null || target.year == null || candidate.year == target.year) &&
                albumArtistEntities(candidate.id).map { LocalMusicIdentity.normalize(it.name) }.toSet() == targetArtists
        }
        if (candidates.count { !it.isLocal } != 1) return
        candidates.filter { it.isLocal }.forEach { mergeLocalAlbum(it.id, target.id) }
    }

    @Transaction
    @Query("SELECT * FROM artist WHERE name = :name")
    fun artistByName(name: String): ArtistEntity?

    @Query("SELECT * FROM artist WHERE id = :id LIMIT 1")
    fun getArtistById(id: String): ArtistEntity?

    @Query("SELECT id FROM artist WHERE blockedAt IS NOT NULL")
    fun blockedArtistIds(): Flow<List<String>>

    @Query("SELECT id FROM artist WHERE blockedAt IS NOT NULL")
    suspend fun getBlockedArtistIds(): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(song: SongEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertArtistEntity(artist: ArtistEntity)

    @Transaction
    fun insert(artist: ArtistEntity) {
        insertArtistEntity(artist)
        if (!artist.isLocal && artist.isYouTubeArtist) {
            reconcileLocalArtist(artist.id)
        }
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(album: AlbumEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(playlist: PlaylistEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(map: SongArtistMap)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(map: SongAlbumMap)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(map: AlbumArtistMap)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(map: PlaylistSongMap)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(setVideoIdEntity: SetVideoIdEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(searchHistory: SearchHistory)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(event: Event): Long

    @Query("UPDATE event SET playTime = :playTime WHERE id = :eventId")
    fun updateEventPlayTime(
        eventId: Long,
        playTime: Long,
    )

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(map: RelatedSongMap)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(playCountEntity: PlayCountEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(libraryTopMix: LibraryTopMixEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(libraryTopMixSongMap: LibraryTopMixSongMap)

    @Transaction
    fun insert(
        mediaMetadata: MediaMetadata,
        block: (SongEntity) -> SongEntity = { it },
    ) {
        val existing =
            if (insert(mediaMetadata.toSongEntity().let(block)) == -1L) {
                getSongByIdBlocking(mediaMetadata.id)
            } else {
                null
            }
        if (existing?.song?.isLocal == true) return

        if (existing != null) {
            val song = existing.song
            val updatedSong =
                song.copy(
                    title =
                        if (!song.titleOverride && (song.title.isBlank() || song.title == song.id)) {
                            mediaMetadata.title.takeIf { it.isNotBlank() } ?: song.title
                        } else {
                            song.title
                        },
                    duration = mediaMetadata.duration.takeIf { song.duration <= 0 && it > 0 } ?: song.duration,
                    thumbnailUrl = song.thumbnailUrl?.takeIf { it.isNotBlank() } ?: mediaMetadata.thumbnailUrl,
                    albumId = song.albumId ?: mediaMetadata.album?.id,
                    albumName =
                        if (song.albumId == null || song.albumId == mediaMetadata.album?.id) {
                            song.albumName?.takeIf { it.isNotBlank() } ?: mediaMetadata.album?.title
                        } else {
                            song.albumName
                        },
                    albumArtist = song.albumArtist ?: mediaMetadata.albumArtist,
                    trackNumber = song.trackNumber ?: mediaMetadata.trackNumber,
                    discNumber = song.discNumber ?: mediaMetadata.discNumber,
                    year = song.year ?: mediaMetadata.year,
                    explicit = song.explicit || mediaMetadata.explicit,
                    isMusicVideo = song.isMusicVideo || mediaMetadata.isMusicVideo,
                    isPodcast = song.isPodcast || mediaMetadata.isPodcast,
                )
            if (updatedSong != song) update(updatedSong)
        }

        if (existing == null && mediaMetadata.setVideoId != null) {
            insert(
                SetVideoIdEntity(
                    videoId = mediaMetadata.id,
                    setVideoId = mediaMetadata.setVideoId,
                ),
            )
        }

        if (existing?.artists?.any { it.name.isNotBlank() } == true) return
        val artists = mediaMetadata.artists.filter { it.name.isNotBlank() }
        if (artists.isEmpty()) return
        if (existing != null) deleteSongArtistMaps(mediaMetadata.id)

        artists.forEachIndexed { index, artist ->
            val artistId = artist.id ?: artistByName(artist.name)?.id ?: ArtistEntity.generateArtistId()
            val existingArtist = existing?.artists?.firstOrNull { it.id == artistId }
            if (existingArtist != null && existingArtist.name.isBlank()) {
                update(existingArtist.copy(name = artist.name))
            } else {
                insert(
                    ArtistEntity(
                        id = artistId,
                        name = artist.name,
                        channelId = artist.id,
                    ),
                )
            }

            insert(
                SongArtistMap(
                    songId = mediaMetadata.id,
                    artistId = artistId,
                    position = index,
                ),
            )
        }
    }

    @Transaction
    fun insert(albumPage: AlbumPage) {
        if (insert(
                AlbumEntity(
                    id = albumPage.album.browseId,
                    playlistId = albumPage.album.playlistId,
                    title = albumPage.album.title,
                    year = albumPage.album.year,
                    thumbnailUrl = albumPage.album.thumbnail,
                    songCount = albumPage.songs.size,
                    duration = albumPage.songs.sumOf { song -> song.duration ?: 0 },
                    explicit = albumPage.album.explicit || albumPage.songs.any { it.explicit },
                ),
            ) == -1L
        ) {
            return
        }
        albumPage.songs
            .map(SongItem::toMediaMetadata)
            .onEach(::insert)
            .onEach {
                val existingSong = getSongByIdBlocking(it.id)
                if (existingSong != null) {
                    update(existingSong, it)
                }
            }.mapIndexed { index, song ->
                SongAlbumMap(
                    songId = song.id,
                    albumId = albumPage.album.browseId,
                    index = index,
                )
            }.forEach(::upsert)
        albumPage.album.artists
            ?.map { artist ->
                ArtistEntity(
                    id =
                        artist.id ?: artistByName(artist.name)?.id
                            ?: ArtistEntity.generateArtistId(),
                    name = artist.name,
                )
            }?.onEach(::insert)
            ?.mapIndexed { index, artist ->
                AlbumArtistMap(
                    albumId = albumPage.album.browseId,
                    artistId = artist.id,
                    order = index,
                )
            }?.forEach(::insert)
        reconcileLocalAlbum(albumPage.album.browseId)
    }

    @Transaction
    fun update(
        song: Song,
        mediaMetadata: MediaMetadata,
    ) {
        update(
            song.song.copy(
                title = if (song.song.titleOverride) song.song.title else mediaMetadata.title,
                duration = mediaMetadata.duration,
                thumbnailUrl = mediaMetadata.thumbnailUrl,
                albumId = mediaMetadata.album?.id,
                albumName = mediaMetadata.album?.title,
                explicit = mediaMetadata.explicit,
                isMusicVideo = mediaMetadata.isMusicVideo,
                isPodcast = mediaMetadata.isPodcast,
            ),
        )
        songArtistMap(song.id).forEach(::delete)
        mediaMetadata.artists.forEachIndexed { index, artist ->
            val artistId = artist.id ?: artistByName(artist.name)?.id ?: ArtistEntity.generateArtistId()

            insert(
                ArtistEntity(
                    id = artistId,
                    name = artist.name,
                    channelId = artist.id,
                ),
            )
            insert(
                SongArtistMap(
                    songId = song.id,
                    artistId = artistId,
                    position = index,
                ),
            )
        }
    }

    @Update
    fun update(song: SongEntity)

    @Update
    fun updateArtistEntity(artist: ArtistEntity)

    @Transaction
    fun update(artist: ArtistEntity) {
        updateArtistEntity(artist)
        if (!artist.isLocal && artist.isYouTubeArtist) reconcileLocalArtist(artist.id)
    }

    @Update
    fun updateAlbumEntity(album: AlbumEntity)

    @Transaction
    fun update(album: AlbumEntity) {
        updateAlbumEntity(album)
        if (!album.isLocal) reconcileLocalAlbum(album.id)
    }

    @Update
    fun update(playlist: PlaylistEntity)

    @Update
    fun update(map: PlaylistSongMap)

    @Transaction
    fun update(
        artist: ArtistEntity,
        artistPage: ArtistPage,
    ) {
        update(
            artist.copy(
                name = artistPage.artist.title,
                thumbnailUrl =
                    artistPage.artist.thumbnail?.resize(
                        width = 1080,
                        height = 1080,
                        ytimgResizePolicy = YtimgResizePolicy.PreserveOriginal,
                    ),
                lastUpdateTime = LocalDateTime.now(),
            ),
        )
    }

    @Transaction
    fun update(
        album: AlbumEntity,
        albumPage: AlbumPage,
        artists: List<ArtistEntity>? = emptyList(),
    ) {
        update(
            album.copy(
                id = albumPage.album.browseId,
                playlistId = albumPage.album.playlistId,
                title = albumPage.album.title,
                year = albumPage.album.year,
                thumbnailUrl = albumPage.album.thumbnail,
                songCount = albumPage.songs.size,
                duration = albumPage.songs.sumOf { song -> song.duration ?: 0 },
                explicit = albumPage.album.explicit || albumPage.songs.any { it.explicit },
            ),
        )
        clearRemoteAlbumSongs(album.id)
        albumPage.songs
            .map(SongItem::toMediaMetadata)
            .onEach(::insert)
            .onEach {
                val existingSong = getSongByIdBlocking(it.id)
                if (existingSong != null) {
                    update(existingSong, it)
                }
            }.mapIndexed { index, song ->
                SongAlbumMap(
                    songId = song.id,
                    albumId = albumPage.album.browseId,
                    index = index,
                )
            }.forEach(::upsert)

        albumPage.album.artists?.let { artists ->
            // Recreate album artists
            albumArtistMaps(album.id).forEach(::delete)
            artists
                .map { artist ->
                    ArtistEntity(
                        id =
                            artist.id ?: artistByName(artist.name)?.id
                                ?: ArtistEntity.generateArtistId(),
                        name = artist.name,
                    )
                }.onEach(::insert)
                .mapIndexed { index, artist ->
                    AlbumArtistMap(
                        albumId = albumPage.album.browseId,
                        artistId = artist.id,
                        order = index,
                    )
                }.forEach(::insert)
        }
        reconcileLocalAlbum(albumPage.album.browseId)
    }

    @Update
    fun update(
        playlistEntity: PlaylistEntity,
        playlistItem: PlaylistItem,
    ) {
        update(
            playlistEntity.copy(
                name = playlistItem.title,
                browseId = playlistItem.id,
                thumbnailUrl =
                    if (playlistEntity.hasLocalCustomCover) {
                        playlistEntity.thumbnailUrl
                    } else {
                        playlistItem.thumbnail
                    },
                isEditable = playlistItem.isEditable,
                // Vibra: parse localized song counts with thousands separators (e.g. "1,631 songs", "2.145 brani").
                remoteSongCount = app.vibra.library.parseRemoteSongCount(playlistItem.songCountText),
                playEndpointParams = playlistItem.playEndpoint?.params,
                shuffleEndpointParams = playlistItem.shuffleEndpoint?.params,
                radioEndpointParams = playlistItem.radioEndpoint?.params,
            ),
        )
    }

    @Upsert
    fun upsert(map: SongAlbumMap)

    @Upsert
    fun upsert(lyrics: LyricsEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(lyrics: LyricsEntity): Long

    @Transaction
    fun insertLyricsIfAbsent(
        id: String,
        lyrics: String,
        source: String = LyricsEntity.Source.REMOTE.value,
        updatedAt: Long = System.currentTimeMillis(),
    ) {
        insert(
            LyricsEntity(
                id = id,
                lyrics = lyrics,
                source = source,
                updatedAt = updatedAt,
            ),
        )
    }

    @Query(
        """
        UPDATE lyrics
        SET lyrics = :lyrics, source = :source, updatedAt = :updatedAt
        WHERE id = :id AND lyrics = :notFoundLyrics
        """,
    )
    fun replaceLyricsIfNotFound(
        id: String,
        lyrics: String,
        source: String,
        updatedAt: Long,
        notFoundLyrics: String,
    ): Int

    @Query(
        """
        UPDATE lyrics
        SET lyrics = :lyrics, source = :source, updatedAt = :updatedAt
        WHERE id = :id AND lyrics = :notFoundLyrics AND source = :remoteSource
        """,
    )
    fun replaceRemoteNotFoundLyrics(
        id: String,
        lyrics: String,
        source: String,
        updatedAt: Long,
        notFoundLyrics: String,
        remoteSource: String,
    ): Int

    @Transaction
    fun saveFetchedLyrics(
        id: String,
        lyrics: String,
        updatedAt: Long = System.currentTimeMillis(),
    ) {
        val source = LyricsEntity.Source.REMOTE.value
        val insertedRowId =
            insert(
                LyricsEntity(
                    id = id,
                    lyrics = lyrics,
                    source = source,
                    updatedAt = updatedAt,
                ),
            )
        if (insertedRowId == -1L) {
            replaceRemoteNotFoundLyrics(
                id = id,
                lyrics = lyrics,
                source = source,
                updatedAt = updatedAt,
                notFoundLyrics = LyricsEntity.LYRICS_NOT_FOUND,
                remoteSource = source,
            )
        }
    }

    @Transaction
    fun replaceLyricsIfAbsentOrNotFound(
        id: String,
        lyrics: String,
        source: String = LyricsEntity.Source.REMOTE.value,
        updatedAt: Long = System.currentTimeMillis(),
    ) {
        val insertedRowId =
            insert(
                LyricsEntity(
                    id = id,
                    lyrics = lyrics,
                    source = source,
                    updatedAt = updatedAt,
                ),
            )
        if (insertedRowId == -1L) {
            replaceLyricsIfNotFound(
                id = id,
                lyrics = lyrics,
                source = source,
                updatedAt = updatedAt,
                notFoundLyrics = LyricsEntity.LYRICS_NOT_FOUND,
            )
        }
    }

    @Transaction
    fun replaceLyrics(
        id: String,
        lyrics: String,
        source: String,
        updatedAt: Long = System.currentTimeMillis(),
    ) {
        upsert(
            LyricsEntity(
                id = id,
                lyrics = lyrics,
                source = source,
                updatedAt = updatedAt,
            ),
        )
    }

    @Query("UPDATE lyrics SET syncOffsetMs = :syncOffsetMs WHERE id = :id")
    fun updateLyricsSyncOffset(
        id: String,
        syncOffsetMs: Int,
    )

    @Upsert
    fun upsert(format: FormatEntity)

    @Query("UPDATE format SET bitrate = :bitrate, sampleRate = :sampleRate WHERE id = :id")
    suspend fun updateLocalAudioMetadata(
        id: String,
        bitrate: Int,
        sampleRate: Int?,
    )

    @Query("SELECT * FROM format WHERE id IN (:ids)")
    suspend fun getFormatsByIds(ids: List<String>): List<FormatEntity>

    @Upsert
    fun upsert(artist: ArtistEntity)

    @Upsert
    fun upsert(album: AlbumEntity)

    @Upsert
    fun upsert(song: SongEntity)

    @Upsert
    fun upsert(podcast: PodcastEntity)

    @Query("DELETE FROM song WHERE id IN (:songIds)")
    fun deleteSongsByIds(songIds: List<String>)

    @Query("DELETE FROM song WHERE isLocal = 1")
    fun clearLocalSongs()

    @Query("DELETE FROM song_artist_map WHERE songId = :songId")
    fun deleteSongArtistMaps(songId: String)

    @Query("DELETE FROM song_album_map WHERE songId = :songId")
    fun deleteSongAlbumMaps(songId: String)

    @Query("DELETE FROM song_album_map WHERE albumId = :albumId")
    fun clearAlbumSongs(albumId: String)

    @Query("DELETE FROM song_album_map WHERE albumId = :albumId AND songId IN (SELECT id FROM song WHERE isLocal = 0)")
    fun clearRemoteAlbumSongs(albumId: String)

    @Query("DELETE FROM album_artist_map WHERE albumId IN (:albumIds)")
    fun deleteAlbumArtistMapsByAlbumIds(albumIds: List<String>)

    @Query(
        "DELETE FROM album WHERE isLocal = 1 AND bookmarkedAt IS NULL AND id NOT IN (SELECT albumId FROM song_album_map)",
    )
    fun pruneLocalAlbums()

    @Query(
        "DELETE FROM artist WHERE isLocal = 1 AND bookmarkedAt IS NULL AND blockedAt IS NULL AND id NOT IN (SELECT artistId FROM song_artist_map UNION SELECT artistId FROM album_artist_map)",
    )
    fun pruneLocalArtists()

    @Query("DELETE FROM format WHERE id NOT IN (SELECT id FROM song)")
    fun pruneFormats()

    @Query("DELETE FROM playCount WHERE song NOT IN (SELECT id FROM song)")
    fun prunePlayCounts()

    @Delete
    fun delete(song: SongEntity)

    @Delete
    fun delete(songArtistMap: SongArtistMap)

    @Delete
    fun delete(artist: ArtistEntity)

    @Delete
    fun delete(album: AlbumEntity)

    @Delete
    fun delete(albumArtistMap: AlbumArtistMap)

    @Delete
    fun delete(playlist: PlaylistEntity)

    @Delete
    fun delete(playlistSongMap: PlaylistSongMap)

    @Query("DELETE FROM playlist WHERE browseId = :browseId")
    fun deletePlaylistById(browseId: String)

    @Delete
    fun delete(lyrics: LyricsEntity)

    @Delete
    fun delete(searchHistory: SearchHistory)

    @Delete
    fun delete(event: Event)

    @Query("DELETE FROM library_top_mix")
    fun deleteLibraryTopMixes()

    @Transaction
    @Query("SELECT * FROM playlist_song_map WHERE songId = :songId")
    fun playlistSongMaps(songId: String): List<PlaylistSongMap>

    @Transaction
    @Query("SELECT * FROM playlist_song_map WHERE playlistId = :playlistId AND position >= :from ORDER BY position")
    fun playlistSongMaps(
        playlistId: String,
        from: Int,
    ): List<PlaylistSongMap>

    @Query("SELECT MAX(position) FROM playlist_song_map WHERE playlistId = :playlistId")
    fun maxPlaylistSongPosition(playlistId: String): Int?

    @RawQuery
    fun raw(supportSQLiteQuery: SupportSQLiteQuery): Int

    fun checkpoint() {
        raw("PRAGMA wal_checkpoint(FULL)".toSQLiteQuery())
    }

    @Transaction
    @Query("SELECT * FROM tag ORDER BY name")
    fun allTags(): Flow<List<TagEntity>>

    @Transaction
    @Query("SELECT * FROM tag WHERE id = :tagId")
    fun tag(tagId: String): Flow<TagEntity?>

    @Transaction
    @Query("SELECT * FROM tag WHERE id IN (SELECT tagId FROM playlist_tag_map WHERE playlistId = :playlistId)")
    fun playlistTags(playlistId: String): Flow<List<TagEntity>>

    // Vibra: read raw playlist tag mappings inside a transaction so duplicate dedup preserves user tags.
    @Query("SELECT * FROM playlist_tag_map WHERE playlistId = :playlistId")
    suspend fun playlistTagMaps(playlistId: String): List<PlaylistTagMap>

    @Transaction
    @Query("SELECT DISTINCT playlistId FROM playlist_tag_map WHERE tagId IN (:tagIds)")
    fun playlistIdsByTags(tagIds: List<String>): Flow<List<String>>

    @Transaction
    @Query("SELECT COUNT(*) FROM playlist_tag_map WHERE playlistId = :playlistId AND tagId = :tagId")
    fun isPlaylistTagged(
        playlistId: String,
        tagId: String,
    ): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(tag: TagEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(map: PlaylistTagMap)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertAllPlaylistTagMaps(maps: List<PlaylistTagMap>)

    @Update
    fun update(tag: TagEntity)

    @Delete
    fun delete(tag: TagEntity)

    @Transaction
    fun deleteTag(tag: TagEntity) {
        removeAllTagPlaylists(tag.id)
        delete(tag)
    }

    @Delete
    fun delete(playlistTagMap: PlaylistTagMap)

    @Query("DELETE FROM playlist_tag_map WHERE playlistId = :playlistId")
    fun removeAllPlaylistTags(playlistId: String)

    @Query("DELETE FROM playlist_tag_map WHERE tagId = :tagId")
    fun removeAllTagPlaylists(tagId: String)

    @Query("DELETE FROM playlist_tag_map WHERE playlistId = :playlistId AND tagId = :tagId")
    fun removePlaylistTag(
        playlistId: String,
        tagId: String,
    )

    @Transaction
    fun addTagToPlaylist(
        playlistId: String,
        tagId: String,
    ) {
        insert(PlaylistTagMap(playlistId = playlistId, tagId = tagId))
    }

    @Transaction
    fun addTagsToPlaylists(
        playlistIds: List<String>,
        tagIds: List<String>,
    ) {
        if (playlistIds.isEmpty() || tagIds.isEmpty()) return
        val maps =
            playlistIds.flatMap { playlistId ->
                tagIds.map { tagId ->
                    PlaylistTagMap(playlistId = playlistId, tagId = tagId)
                }
            }
        insertAllPlaylistTagMaps(maps)
    }

    @Transaction
    suspend fun togglePlaylistTag(
        playlistId: String,
        tagId: String,
    ) {
        val isTagged = isPlaylistTagged(playlistId, tagId).first()
        if (isTagged > 0) {
            removePlaylistTag(playlistId, tagId)
        } else {
            addTagToPlaylist(playlistId, tagId)
        }
    }
}
