/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import app.vibra.dj.db.DjTrackProfileEntity

/** One play from the old history table, as the profile backfill reads it. */
data class HistoryPlay(
    val songId: String,
    val timestamp: Long,
    val playTime: Long,
    val duration: Int,
)

data class SongArtistRef(val songId: String, val artistId: String)

data class LoudnessRow(val id: String, val loudnessDb: Double?)

data class LyricsRow(val id: String, val lyrics: String)

data class PlaylistCountRow(val songId: String, val playlists: Int)

data class ArtistNameRow(val name: String)

data class ArtistIdNameRow(val id: String, val name: String)

data class LikedSongRef(val id: String, val likedDate: Long?)

/** What the engine needs to know about a song row to score it. */
data class SongFactRow(
    val id: String,
    val duration: Int,
    val liked: Boolean,
    val inLibrary: Long?,
    val isLocal: Boolean,
)

@Dao
interface AlgoDao {
    @Insert
    suspend fun insertSignal(signal: AlgoSignal)

    @Query("SELECT * FROM algo_signal WHERE at >= :since ORDER BY at ASC")
    suspend fun signalsSince(since: Long): List<AlgoSignal>

    @Query("SELECT * FROM algo_signal ORDER BY at DESC LIMIT :limit")
    suspend fun latestSignals(limit: Int): List<AlgoSignal>

    @Query("SELECT COUNT(*) FROM algo_signal")
    suspend fun signalCount(): Int

    @Query("DELETE FROM algo_signal WHERE at < :before")
    suspend fun pruneSignals(before: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAffinities(rows: List<AlgoAffinity>)

    @Query("SELECT * FROM algo_affinity")
    suspend fun affinities(): List<AlgoAffinity>

    @Query("DELETE FROM algo_affinity WHERE updatedAt < :before AND ABS(score) < :floor")
    suspend fun pruneAffinities(before: Long, floor: Double)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertExplore(rows: List<AlgoExplore>)

    @Query("SELECT * FROM algo_explore")
    suspend fun explore(): List<AlgoExplore>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFeature(feature: AlgoSongFeature)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertFeaturesIfAbsent(features: List<AlgoSongFeature>)

    @Query("UPDATE algo_song_feature SET sources = sources | :sourceBit WHERE songId IN (:ids)")
    suspend fun addFeatureSourceBit(ids: List<String>, sourceBit: Int)

    @Transaction
    suspend fun markFeatureSourceBit(ids: List<String>, sourceBit: Int) {
        if (ids.isEmpty()) return
        insertFeaturesIfAbsent(
            ids.map { id ->
                AlgoSongFeature(
                    songId = id,
                    energy = null,
                    bpm = null,
                    loudness = null,
                    mbid = null,
                    sources = sourceBit,
                    status = 0,
                    fetchedAt = 0L,
                )
            },
        )
        addFeatureSourceBit(ids, sourceBit)
    }

    @Query("SELECT * FROM algo_song_feature WHERE songId IN (:ids)")
    suspend fun features(ids: List<String>): List<AlgoSongFeature>

    @Query("SELECT * FROM algo_song_tag WHERE songId IN (:ids)")
    suspend fun tags(ids: List<String>): List<AlgoSongTag>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTags(tags: List<AlgoSongTag>)

    @Query("DELETE FROM algo_song_tag WHERE songId = :songId AND source = :source")
    suspend fun deleteTags(songId: String, source: Int)

    @Transaction
    suspend fun replaceTags(songId: String, source: Int, tags: List<AlgoSongTag>) {
        deleteTags(songId, source)
        if (tags.isNotEmpty()) upsertTags(tags)
    }

    @Query("SELECT COUNT(DISTINCT songId) FROM algo_song_tag")
    suspend fun taggedSongCount(): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addCandidates(rows: List<AlgoCandidate>)

    @Query("SELECT * FROM algo_candidate WHERE servedAt IS NULL ORDER BY weight DESC, addedAt DESC LIMIT :limit")
    suspend fun unservedCandidates(limit: Int): List<AlgoCandidate>

    @Query("SELECT COUNT(*) FROM algo_candidate WHERE servedAt IS NULL")
    suspend fun unservedCandidateCount(): Int

    @Query("UPDATE algo_candidate SET servedAt = :at WHERE songId IN (:ids)")
    suspend fun markServed(ids: List<String>, at: Long)

    @Query(
        "DELETE FROM algo_candidate WHERE (servedAt IS NOT NULL AND servedAt < :servedBefore) " +
            "OR (servedAt IS NULL AND addedAt < :addedBefore)",
    )
    suspend fun pruneCandidates(servedBefore: Long, addedBefore: Long)

    @Query(
        "DELETE FROM algo_candidate WHERE servedAt IS NULL AND songId NOT IN " +
            "(SELECT songId FROM algo_candidate WHERE servedAt IS NULL ORDER BY weight DESC, addedAt DESC LIMIT :cap)",
    )
    suspend fun capCandidates(cap: Int)

    // Reads over the library tables the engine does not own.

    @Query(
        "SELECT event.songId AS songId, event.timestamp AS timestamp, event.playTime AS playTime, " +
            "song.duration AS duration FROM event JOIN song ON song.id = event.songId " +
            "WHERE song.isPodcast = 0 ORDER BY event.timestamp ASC",
    )
    suspend fun historyPlays(): List<HistoryPlay>

    @Query("SELECT songId, artistId FROM song_artist_map")
    suspend fun songArtists(): List<SongArtistRef>

    @Query("SELECT songId, artistId FROM song_artist_map WHERE songId IN (:ids)")
    suspend fun songArtistsOf(ids: List<String>): List<SongArtistRef>

    @Query("SELECT id, loudnessDb FROM format WHERE id IN (:ids)")
    suspend fun loudness(ids: List<String>): List<LoudnessRow>

    @Query("SELECT id, lyrics FROM lyrics WHERE id IN (:ids) AND lyrics != 'LYRICS_NOT_FOUND'")
    suspend fun lyrics(ids: List<String>): List<LyricsRow>

    @Query(
        "SELECT l.id AS id, l.lyrics AS lyrics FROM lyrics l " +
            "LEFT JOIN algo_song_feature f ON f.songId = l.id " +
            "WHERE l.lyrics != 'LYRICS_NOT_FOUND' " +
            "AND (f.sources IS NULL OR (f.sources & :source) = 0) " +
            "LIMIT :limit",
    )
    suspend fun unanalyzedLyrics(source: Int, limit: Int): List<LyricsRow>

    @Query("SELECT * FROM dj_track_profile WHERE mediaId IN (:ids)")
    suspend fun djProfiles(ids: List<String>): List<DjTrackProfileEntity>

    @Query("SELECT name FROM artist WHERE id IN (:ids)")
    suspend fun artistNames(ids: List<String>): List<ArtistNameRow>

    @Query("SELECT id, name FROM artist WHERE blockedAt IS NULL")
    suspend fun allArtistIdNames(): List<ArtistIdNameRow>

    @Query("SELECT name FROM artist WHERE blockedAt IS NOT NULL")
    suspend fun blockedArtistNames(): List<ArtistNameRow>

    @Query("SELECT id, likedDate FROM song WHERE liked = 1 AND isPodcast = 0")
    suspend fun likedSongs(): List<LikedSongRef>

    // The library as the engine reads it: likes, saved songs, playlists, follows, saved albums.

    @Query("SELECT id FROM song WHERE inLibrary IS NOT NULL AND isPodcast = 0")
    suspend fun savedSongIds(): List<String>

    @Query(
        "SELECT map.songId AS songId, COUNT(DISTINCT map.playlistId) AS playlists FROM playlist_song_map map " +
            "JOIN playlist ON playlist.id = map.playlistId WHERE playlist.isHidden = 0 GROUP BY map.songId",
    )
    suspend fun playlistSongCounts(): List<PlaylistCountRow>

    @Query("SELECT id FROM artist WHERE bookmarkedAt IS NOT NULL AND blockedAt IS NULL")
    suspend fun followedArtistIds(): List<String>

    @Query(
        "SELECT map.artistId FROM album_artist_map map JOIN album ON album.id = map.albumId " +
            "WHERE album.bookmarkedAt IS NOT NULL OR album.inLibrary IS NOT NULL OR album.likedDate IS NOT NULL",
    )
    suspend fun savedAlbumArtistIds(): List<String>

    @Query("SELECT DISTINCT localId FROM spotify_import WHERE kind = :kind")
    suspend fun spotifyImported(kind: String): List<String>

    @Query("DELETE FROM spotify_import WHERE kind = :kind")
    suspend fun clearSpotifyImported(kind: String)

    /** Changes whenever anything the library prior is computed from is added or removed. */
    @Query(
        "SELECT (SELECT COUNT(*) FROM song WHERE liked = 1) + 7 * (SELECT COUNT(*) FROM song WHERE inLibrary IS NOT NULL) " +
            "+ 31 * (SELECT COUNT(*) FROM playlist_song_map) + 131 * (SELECT COUNT(*) FROM artist WHERE bookmarkedAt IS NOT NULL) " +
            "+ 1031 * (SELECT COUNT(*) FROM album WHERE bookmarkedAt IS NOT NULL) + 7919 * (SELECT COUNT(*) FROM spotify_import)",
    )
    fun librarySignature(): kotlinx.coroutines.flow.Flow<Long>

    @Query("SELECT id, duration, liked, inLibrary, isLocal FROM song WHERE id IN (:ids)")
    suspend fun songFacts(ids: List<String>): List<SongFactRow>

    @Query("DELETE FROM algo_signal")
    suspend fun clearSignals()

    @Query("DELETE FROM algo_affinity")
    suspend fun clearAffinities()

    @Query("DELETE FROM algo_explore")
    suspend fun clearExplore()

    @Query("DELETE FROM algo_candidate")
    suspend fun clearCandidates()

    @Query("SELECT * FROM algo_home_impression WHERE lastShownAt >= :since")
    suspend fun homeImpressionsSince(since: Long): List<AlgoHomeImpression>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHomeImpressions(rows: List<AlgoHomeImpression>)

    @Query("DELETE FROM algo_home_impression WHERE lastShownAt < :before")
    suspend fun pruneHomeImpressions(before: Long)

    @Query("DELETE FROM algo_home_impression")
    suspend fun clearHomeImpressions()

    /** Forgets what was learned about the listener; song tags and features are facts, they stay. */
    @Transaction
    suspend fun clearProfile() {
        clearSignals()
        clearAffinities()
        clearExplore()
        clearCandidates()
        clearHomeImpressions()
    }
}
