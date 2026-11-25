/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Idempotent Room migration `42 -> 43` creating the persistent `dj_track_profile` table.
 * Registered in both `InternalDatabase.newInstance()` and `verifyRestoreCandidate()`.
 */
internal val DJ_TRACK_PROFILE_MIGRATION_42_43: Migration =
    object : Migration(42, 43) {
        override fun migrate(db: SupportSQLiteDatabase) {
            DJ_PROFILE_SCHEMA.forEach(db::execSQL)
        }
    }

internal val DJ_PROFILE_SCHEMA =
    listOf(
        "CREATE TABLE IF NOT EXISTS `dj_track_profile` (" +
            "`mediaId` TEXT NOT NULL, `schemaVersion` INTEGER NOT NULL, `analyzedAt` INTEGER NOT NULL, " +
            "`durationMs` INTEGER NOT NULL, `bpm` REAL, `tailBpm` REAL, `headBpm` REAL, " +
            "`tailBeatCount` INTEGER NOT NULL, `headBeatCount` INTEGER NOT NULL, " +
            "`beatConfidence` REAL NOT NULL, `gridJitterMs` REAL NOT NULL, " +
            "`tailFirstBeatSec` REAL, `headFirstBeatSec` REAL, " +
            "`tailDownbeatMod4` INTEGER NOT NULL, `headDownbeatMod4` INTEGER NOT NULL, " +
            "`firstAudibleMs` INTEGER NOT NULL, `inVocalEntryMs` INTEGER, `inFullDropMs` INTEGER, " +
            "`lastVocalEndMs` INTEGER, `outMixableStartMs` INTEGER, `tailQuietStartMs` INTEGER, " +
            "`naturalFadeSlopeDb` REAL NOT NULL, `headLufs` REAL, `tailLufs` REAL, " +
            "`camelotKey` INTEGER NOT NULL, `keyConfidence` REAL NOT NULL, " +
            "`tailCurveStartMs` INTEGER NOT NULL, `headCurveStartMs` INTEGER NOT NULL, " +
            "`tailChroma12` BLOB NOT NULL, `headChroma12` BLOB NOT NULL, " +
            "`tailEnergyCurve` BLOB NOT NULL, `tailVocalCurve` BLOB NOT NULL, `tailPercCurve` BLOB NOT NULL, " +
            "`headEnergyCurve` BLOB NOT NULL, `headVocalCurve` BLOB NOT NULL, `headPercCurve` BLOB NOT NULL, " +
            "PRIMARY KEY(`mediaId`))",
        "CREATE INDEX IF NOT EXISTS `index_dj_track_profile_analyzedAt` ON `dj_track_profile` (`analyzedAt`)",
    )
