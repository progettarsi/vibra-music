/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.metadata.db

import androidx.compose.runtime.Immutable
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Persistent global single source of truth for enriched artwork and visual metadata
 * resolved from Apple Music / Spotify (strict priority: APPLE_MUSIC > SPOTIFY > YTM).
 *
 * Intentionally separated from [moe.rukamori.archivetune.db.entities.ArtistEntity] and
 * [moe.rukamori.archivetune.db.entities.AlbumEntity] so upgrades never mutate library
 * tables or trigger cascading Room invalidations across Home / Library.
 */
@Immutable
@Entity(
    tableName = "metadata_enrichment",
    indices = [
        Index(value = ["entityType", "lookupAlias"]),
        Index(value = ["expiresAtMs"]),
    ],
)
data class MetadataEnrichmentEntity(
    @PrimaryKey val entityKey: String,
    val entityType: String,
    val lookupAlias: String? = null,
    val source: String,
    val sourcePriority: Int,
    val imageUrl: String? = null,
    val animatedArtworkUrl: String? = null,
    val animatedFallbackUrl: String? = null,
    val animatedPortraitUrl: String? = null,
    val logoUrl: String? = null,
    val logoAspect: Float? = null,
    val externalId: String? = null,
    val bgColor: Int? = null,
    val accentColor: Int? = null,
    val updatedAtMs: Long,
    val expiresAtMs: Long,
)

/**
 * Cached metadata & tracklist for hybrid albums discovered on Spotify or Apple Music
 * that are missing as albums on YouTube Music (e.g. `hybrid:apple:<id>`, `hybrid:spotify:<id>`).
 *
 * Kept out of `AlbumEntity` until all Room library consumers support hybrid IDs.
 */
@Immutable
@Entity(
    tableName = "hybrid_album_cache",
    indices = [
        Index(value = ["artistBrowseId"]),
        Index(value = ["expiresAtMs"]),
    ],
)
data class HybridAlbumEntity(
    @PrimaryKey val hybridAlbumId: String,
    val source: String,
    val externalAlbumId: String,
    val title: String,
    val artistName: String,
    val artistBrowseId: String? = null,
    val year: Int? = null,
    val releaseDate: String? = null,
    val albumType: String,
    val coverUrl: String? = null,
    val explicit: Boolean = false,
    val tracksJson: String,
    val updatedAtMs: Long,
    val expiresAtMs: Long,
)

/**
 * Lazy playback resolution cache mapping an external hybrid track key
 * (`hybridtrk:<source>:<externalTrackId>`) to its matched YouTube Music videoId (song or video).
 */
@Immutable
@Entity(
    tableName = "hybrid_track_resolution",
    indices = [
        Index(value = ["expiresAtMs"]),
    ],
)
data class HybridTrackResolutionEntity(
    @PrimaryKey val hybridTrackKey: String,
    val resolvedVideoId: String? = null,
    val resolvedIsVideo: Boolean = false,
    val resolvedTitle: String? = null,
    val resolvedDurationSec: Int? = null,
    val matchScore: Double = 0.0,
    val updatedAtMs: Long,
    val expiresAtMs: Long,
)
