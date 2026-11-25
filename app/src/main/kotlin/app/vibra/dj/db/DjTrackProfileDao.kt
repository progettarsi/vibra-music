/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface DjTrackProfileDao {
    @Query("SELECT * FROM dj_track_profile WHERE mediaId = :mediaId AND schemaVersion = :schemaVersion LIMIT 1")
    suspend fun get(
        mediaId: String,
        schemaVersion: Int = DjTrackProfileEntity.CURRENT_SCHEMA_VERSION,
    ): DjTrackProfileEntity?

    @Query("SELECT * FROM dj_track_profile WHERE mediaId IN (:mediaIds) AND schemaVersion = :schemaVersion")
    suspend fun getBatch(
        mediaIds: List<String>,
        schemaVersion: Int = DjTrackProfileEntity.CURRENT_SCHEMA_VERSION,
    ): List<DjTrackProfileEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: DjTrackProfileEntity)

    @Query(
        """
        DELETE FROM dj_track_profile
        WHERE mediaId NOT IN (
            SELECT mediaId FROM dj_track_profile ORDER BY analyzedAt DESC LIMIT :maxRows
        )
        """,
    )
    suspend fun trimToLimit(maxRows: Int = DjTrackProfileEntity.MAX_CACHED_PROFILES)

    @Query("SELECT COUNT(*) FROM dj_track_profile")
    suspend fun count(): Int
}
