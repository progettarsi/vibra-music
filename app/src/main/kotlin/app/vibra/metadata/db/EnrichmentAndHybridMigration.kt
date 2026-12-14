/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.metadata.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Vibra v47 migration:
 * - Creates `metadata_enrichment` (global persistent image/metadata enrichment registry).
 * - Creates `hybrid_album_cache` (cached metadata & tracklists for albums absent on YTM).
 * - Creates `hybrid_track_resolution` (lazy playback resolution cache for hybrid tracks).
 * Strictly additive and idempotent so existing user library tables are never touched.
 */
internal val METADATA_ENRICHMENT_AND_HYBRID_MIGRATION_46_47: Migration =
    object : Migration(46, 47) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS metadata_enrichment (
                    entityKey TEXT NOT NULL,
                    entityType TEXT NOT NULL,
                    lookupAlias TEXT,
                    source TEXT NOT NULL,
                    sourcePriority INTEGER NOT NULL,
                    imageUrl TEXT,
                    animatedArtworkUrl TEXT,
                    animatedFallbackUrl TEXT,
                    animatedPortraitUrl TEXT,
                    logoUrl TEXT,
                    logoAspect REAL,
                    externalId TEXT,
                    bgColor INTEGER,
                    accentColor INTEGER,
                    updatedAtMs INTEGER NOT NULL,
                    expiresAtMs INTEGER NOT NULL,
                    PRIMARY KEY(entityKey)
                )
                """.trimIndent(),
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_metadata_enrichment_entityType_lookupAlias ON metadata_enrichment (entityType, lookupAlias)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_metadata_enrichment_expiresAtMs ON metadata_enrichment (expiresAtMs)",
            )

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS hybrid_album_cache (
                    hybridAlbumId TEXT NOT NULL,
                    source TEXT NOT NULL,
                    externalAlbumId TEXT NOT NULL,
                    title TEXT NOT NULL,
                    artistName TEXT NOT NULL,
                    artistBrowseId TEXT,
                    year INTEGER,
                    releaseDate TEXT,
                    albumType TEXT NOT NULL,
                    coverUrl TEXT,
                    explicit INTEGER NOT NULL,
                    tracksJson TEXT NOT NULL,
                    updatedAtMs INTEGER NOT NULL,
                    expiresAtMs INTEGER NOT NULL,
                    PRIMARY KEY(hybridAlbumId)
                )
                """.trimIndent(),
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_hybrid_album_cache_artistBrowseId ON hybrid_album_cache (artistBrowseId)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_hybrid_album_cache_expiresAtMs ON hybrid_album_cache (expiresAtMs)",
            )

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS hybrid_track_resolution (
                    hybridTrackKey TEXT NOT NULL,
                    resolvedVideoId TEXT,
                    resolvedIsVideo INTEGER NOT NULL,
                    resolvedTitle TEXT,
                    resolvedDurationSec INTEGER,
                    matchScore REAL NOT NULL,
                    updatedAtMs INTEGER NOT NULL,
                    expiresAtMs INTEGER NOT NULL,
                    PRIMARY KEY(hybridTrackKey)
                )
                """.trimIndent(),
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_hybrid_track_resolution_expiresAtMs ON hybrid_track_resolution (expiresAtMs)",
            )
        }
    }
