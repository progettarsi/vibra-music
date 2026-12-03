/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.stats.db

import androidx.compose.runtime.Immutable
import androidx.room.Entity
import androidx.room.Index
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Provenance tags stored on [moe.rukamori.archivetune.db.entities.Event.source]. */
object EventSource {
    const val LOCAL = "local"
    const val LASTFM = "lastfm"
    const val SPOTIFY_RECENT = "spotify_recent"
    const val YTM_HISTORY = "ytm_history"

    /** Sources that provide exact playback timestamps (used to deduplicate coarse bucket sources). */
    val HIGH_PRECISION_SOURCES: List<String> = listOf(LOCAL, LASTFM, SPOTIFY_RECENT)

    fun precisionRank(source: String): Int =
        when (source) {
            LOCAL -> 4
            LASTFM -> 3
            SPOTIFY_RECENT -> 2
            YTM_HISTORY -> 1
            else -> 0
        }
}

object ExternalStatSource {
    const val SPOTIFY = "spotify"
    const val LASTFM = "lastfm"
}

object ExternalStatType {
    const val TRACK = "track"
    const val ARTIST = "artist"
    const val ALBUM = "album"
}

/**
 * Aggregated external top rankings (Spotify top tracks/artists across short/medium/long_term,
 * Last.fm top tracks/artists per period) stored separately from individual [Event] rows so they
 * enrich Wrapped & recommendations without fabricating listening minutes or hourly distributions.
 */
@Immutable
@Entity(
    tableName = "external_top_stat",
    primaryKeys = ["source", "entityType", "timeRange", "rank"],
    indices = [
        Index(value = ["source", "entityType", "timeRange"]),
        Index(value = ["localId"]),
    ],
)
data class ExternalTopStatEntity(
    val source: String,
    val entityType: String,
    val timeRange: String,
    val rank: Int,
    val externalId: String,
    val localId: String? = null,
    val title: String,
    val subtitle: String? = null,
    val thumbnailUrl: String? = null,
    val playCount: Int? = null,
    val genres: String? = null,
    val fetchedAt: Long,
)

/**
 * Vibra v46 migration:
 * - Adds `source` and `externalKey` columns + deduplication indexes to `event`.
 * - Creates `external_top_stat` table for multi-source Wrapped rankings.
 * Idempotent so repeated/repaired upgrades stay safe.
 */
internal val LISTENING_STATS_IMPORT_MIGRATION_45_46: Migration =
    object : Migration(45, 46) {
        override fun migrate(db: SupportSQLiteDatabase) {
            val eventColumns = HashSet<String>()
            db.query("PRAGMA table_info(event)").use { cursor ->
                val nameIdx = cursor.getColumnIndex("name")
                while (cursor.moveToNext()) {
                    if (nameIdx >= 0) eventColumns.add(cursor.getString(nameIdx))
                }
            }
            if ("source" !in eventColumns) {
                db.execSQL("ALTER TABLE event ADD COLUMN source TEXT NOT NULL DEFAULT 'local'")
            }
            if ("externalKey" !in eventColumns) {
                db.execSQL("ALTER TABLE event ADD COLUMN externalKey TEXT")
            }
            db.execSQL("CREATE INDEX IF NOT EXISTS index_event_songId_timestamp ON event (songId, timestamp)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_event_source_externalKey ON event (source, externalKey)")

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS external_top_stat (
                    source TEXT NOT NULL,
                    entityType TEXT NOT NULL,
                    timeRange TEXT NOT NULL,
                    rank INTEGER NOT NULL,
                    externalId TEXT NOT NULL,
                    localId TEXT,
                    title TEXT NOT NULL,
                    subtitle TEXT,
                    thumbnailUrl TEXT,
                    playCount INTEGER,
                    genres TEXT,
                    fetchedAt INTEGER NOT NULL,
                    PRIMARY KEY(source, entityType, timeRange, rank)
                )
                """.trimIndent(),
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_external_top_stat_source_entityType_timeRange ON external_top_stat (source, entityType, timeRange)",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS index_external_top_stat_localId ON external_top_stat (localId)")
        }
    }
