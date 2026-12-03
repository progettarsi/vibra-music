/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.stats.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

data class EventDedupeRow(
    val id: Long,
    val songId: String,
    val timestamp: Long,
    val playTime: Long = 0L,
    val source: String,
    val externalKey: String?,
)

data class LocalSongLookupRow(
    val songId: String,
    val title: String,
    val artistName: String?,
    val duration: Int,
)

@Dao
interface ListeningStatsImportDao {
    @Query("SELECT EXISTS(SELECT 1 FROM event WHERE source = :source AND externalKey = :externalKey LIMIT 1)")
    suspend fun existsBySourceAndExternalKey(
        source: String,
        externalKey: String,
    ): Boolean

    @Query(
        """
        SELECT id, songId, timestamp, playTime, source, externalKey
        FROM event
        WHERE songId = :songId AND timestamp >= :fromMs AND timestamp <= :toMs
        """,
    )
    suspend fun eventsForSongInWindow(
        songId: String,
        fromMs: Long,
        toMs: Long,
    ): List<EventDedupeRow>

    @Query(
        """
        SELECT id, songId, timestamp, playTime, source, externalKey
        FROM event
        WHERE songId = :songId
          AND source = :source
          AND timestamp >= :fromMs
          AND timestamp <= :toMs
        ORDER BY ABS(timestamp - :targetMs) ASC
        LIMIT 1
        """,
    )
    suspend fun findNearestEventBySourceInWindow(
        songId: String,
        source: String,
        fromMs: Long,
        toMs: Long,
        targetMs: Long,
    ): EventDedupeRow?

    @Query(
        """
        UPDATE event
        SET timestamp = :timestampMs,
            playTime = :playTimeMs,
            source = :source,
            externalKey = :externalKey
        WHERE id = :eventId
        """,
    )
    suspend fun upgradeEventInPlace(
        eventId: Long,
        timestampMs: Long,
        playTimeMs: Long,
        source: String,
        externalKey: String,
    )

    @Query(
        """
        SELECT COUNT(*)
        FROM event
        WHERE songId = :songId
          AND timestamp >= :fromMs
          AND timestamp <= :toMs
          AND source IN (:sources)
        """,
    )
    suspend fun countEventsBySourcesInWindow(
        songId: String,
        fromMs: Long,
        toMs: Long,
        sources: List<String>,
    ): Int

    @Query("SELECT COUNT(*) FROM event WHERE source = :source")
    suspend fun countEventsBySource(source: String): Int

    @Query(
        """
        SELECT song.id AS songId, song.title AS title, artist.name AS artistName, song.duration AS duration
        FROM song
        LEFT JOIN song_artist_map ON song_artist_map.songId = song.id AND song_artist_map.position = 0
        LEFT JOIN artist ON artist.id = song_artist_map.artistId
        WHERE song.isPodcast = 0
        """,
    )
    suspend fun localSongLookupRows(): List<LocalSongLookupRow>

    @Query("DELETE FROM event WHERE source = :source")
    suspend fun deleteEventsBySource(source: String)

    // ── External Top Stats (Spotify / Last.fm rankings) ─────────────────

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTopStats(items: List<ExternalTopStatEntity>)

    @Query(
        """
        DELETE FROM external_top_stat
        WHERE source = :source AND entityType = :entityType AND timeRange = :timeRange
        """,
    )
    suspend fun deleteTopStatsSlice(
        source: String,
        entityType: String,
        timeRange: String,
    )

    @Transaction
    suspend fun replaceTopStats(
        source: String,
        entityType: String,
        timeRange: String,
        items: List<ExternalTopStatEntity>,
    ) {
        deleteTopStatsSlice(source, entityType, timeRange)
        if (items.isNotEmpty()) {
            upsertTopStats(items)
        }
    }

    @Query(
        """
        SELECT * FROM external_top_stat
        WHERE source = :source AND entityType = :entityType AND timeRange = :timeRange
        ORDER BY rank ASC
        """,
    )
    fun observeTopStats(
        source: String,
        entityType: String,
        timeRange: String,
    ): Flow<List<ExternalTopStatEntity>>

    @Query("SELECT * FROM external_top_stat WHERE entityType = :entityType ORDER BY rank ASC")
    fun observeAllTopStatsByType(entityType: String): Flow<List<ExternalTopStatEntity>>

    @Query("DELETE FROM external_top_stat WHERE source = :source")
    suspend fun clearTopStatsForSource(source: String)

    @Query("DELETE FROM external_top_stat")
    suspend fun clearAllTopStats()
}
