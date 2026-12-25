/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

// The statements are the ones Room exports in schemas/…/41.json: the database falls back to a
// destructive migration when a table does not match its entity, so they must stay in step.
internal val ALGO_MIGRATION: Migration = object : Migration(40, 41) {
    override fun migrate(db: SupportSQLiteDatabase) {
        ALGO_SCHEMA.forEach(db::execSQL)
        // Room validates every table after a migration, and the playlist entity does not declare
        // this index: left in place, the database fails to open. DatabaseCallback.onOpen creates it
        // again right after validation (the 39 -> 40 migration does the same).
        db.execSQL("DROP INDEX IF EXISTS index_playlist_browseId")
    }
}

internal val ALGO_SCHEMA = listOf(
    "CREATE TABLE IF NOT EXISTS `algo_signal` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "`songId` TEXT NOT NULL, `artistId` TEXT, `at` INTEGER NOT NULL, `playedMs` INTEGER NOT NULL, " +
        "`durationMs` INTEGER NOT NULL, `outcome` INTEGER NOT NULL, `source` INTEGER NOT NULL, " +
        "`discovery` INTEGER NOT NULL, `bucket` INTEGER NOT NULL, `sessionId` INTEGER NOT NULL, `prevSongId` TEXT)",
    "CREATE INDEX IF NOT EXISTS `index_algo_signal_songId` ON `algo_signal` (`songId`)",
    "CREATE INDEX IF NOT EXISTS `index_algo_signal_at` ON `algo_signal` (`at`)",
    "CREATE TABLE IF NOT EXISTS `algo_affinity` (`kind` INTEGER NOT NULL, `ref` TEXT NOT NULL, " +
        "`bucket` INTEGER NOT NULL, `score` REAL NOT NULL, `pos` REAL NOT NULL, `neg` REAL NOT NULL, " +
        "`updatedAt` INTEGER NOT NULL, PRIMARY KEY(`kind`, `ref`, `bucket`))",
    "CREATE TABLE IF NOT EXISTS `algo_explore` (`bucket` INTEGER NOT NULL, `alpha` REAL NOT NULL, " +
        "`beta` REAL NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`bucket`))",
    "CREATE TABLE IF NOT EXISTS `algo_song_feature` (`songId` TEXT NOT NULL, `energy` REAL, `bpm` REAL, " +
        "`loudness` REAL, `mbid` TEXT, `sources` INTEGER NOT NULL, `status` INTEGER NOT NULL, " +
        "`fetchedAt` INTEGER NOT NULL, PRIMARY KEY(`songId`))",
    "CREATE TABLE IF NOT EXISTS `algo_song_tag` (`songId` TEXT NOT NULL, `tag` TEXT NOT NULL, " +
        "`weight` REAL NOT NULL, `source` INTEGER NOT NULL, PRIMARY KEY(`songId`, `tag`))",
    "CREATE INDEX IF NOT EXISTS `index_algo_song_tag_tag` ON `algo_song_tag` (`tag`)",
    "CREATE TABLE IF NOT EXISTS `algo_candidate` (`songId` TEXT NOT NULL, `title` TEXT NOT NULL, " +
        "`artistsJson` TEXT NOT NULL, `albumId` TEXT, `albumTitle` TEXT, `duration` INTEGER NOT NULL, " +
        "`thumbnailUrl` TEXT, `explicit` INTEGER NOT NULL, `source` INTEGER NOT NULL, `seedId` TEXT, " +
        "`weight` REAL NOT NULL, `discovery` INTEGER NOT NULL, `addedAt` INTEGER NOT NULL, `servedAt` INTEGER, " +
        "PRIMARY KEY(`songId`))",
    "CREATE INDEX IF NOT EXISTS `index_algo_candidate_servedAt` ON `algo_candidate` (`servedAt`)",
)

/**
 * Vibra v48 migration: adds persistent Home impression/ignore tracking (`algo_home_impression`).
 * Strictly additive and idempotent so existing user library and algo tables are untouched.
 */
internal val ALGO_HOME_IMPRESSION_MIGRATION_47_48: Migration =
    object : Migration(47, 48) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `algo_home_impression` (" +
                    "`canonicalKey` TEXT NOT NULL, " +
                    "`ignoredCount` INTEGER NOT NULL, " +
                    "`lastShownAt` INTEGER NOT NULL, " +
                    "`lastClickedAt` INTEGER, " +
                    "PRIMARY KEY(`canonicalKey`))",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_algo_home_impression_lastShownAt` " +
                    "ON `algo_home_impression` (`lastShownAt`)",
            )
        }
    }
