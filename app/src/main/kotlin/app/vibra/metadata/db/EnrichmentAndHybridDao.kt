/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.metadata.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface EnrichmentAndHybridDao {
    @Query("SELECT * FROM metadata_enrichment WHERE expiresAtMs > :nowMs")
    suspend fun getAllValidEnrichments(nowMs: Long): List<MetadataEnrichmentEntity>

    @Query("SELECT * FROM metadata_enrichment WHERE entityKey = :entityKey LIMIT 1")
    suspend fun getEnrichment(entityKey: String): MetadataEnrichmentEntity?

    @Query("SELECT * FROM metadata_enrichment WHERE entityType = :entityType AND lookupAlias = :lookupAlias LIMIT 1")
    suspend fun getEnrichmentByAlias(
        entityType: String,
        lookupAlias: String,
    ): MetadataEnrichmentEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEnrichment(entity: MetadataEnrichmentEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEnrichments(entities: List<MetadataEnrichmentEntity>)

    @Query("DELETE FROM metadata_enrichment WHERE expiresAtMs <= :nowMs")
    suspend fun pruneExpiredEnrichments(nowMs: Long)

    @Query("SELECT * FROM hybrid_album_cache WHERE hybridAlbumId = :hybridAlbumId LIMIT 1")
    suspend fun getHybridAlbum(hybridAlbumId: String): HybridAlbumEntity?

    @Query("SELECT * FROM hybrid_album_cache WHERE artistBrowseId = :artistBrowseId AND expiresAtMs > :nowMs ORDER BY year DESC")
    suspend fun getHybridAlbumsForArtist(
        artistBrowseId: String,
        nowMs: Long,
    ): List<HybridAlbumEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHybridAlbum(entity: HybridAlbumEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHybridAlbums(entities: List<HybridAlbumEntity>)

    @Query("DELETE FROM hybrid_album_cache WHERE expiresAtMs <= :nowMs")
    suspend fun pruneExpiredHybridAlbums(nowMs: Long)

    @Query("SELECT * FROM hybrid_track_resolution WHERE hybridTrackKey = :hybridTrackKey LIMIT 1")
    suspend fun getHybridTrackResolution(hybridTrackKey: String): HybridTrackResolutionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHybridTrackResolution(entity: HybridTrackResolutionEntity)

    @Query("DELETE FROM hybrid_track_resolution WHERE expiresAtMs <= :nowMs")
    suspend fun pruneExpiredHybridTrackResolutions(nowMs: Long)

    @Query("DELETE FROM hybrid_track_resolution")
    suspend fun clearAllHybridTrackResolutions()
}
