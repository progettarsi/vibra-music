/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.spotify.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Links a local/YTM [moe.rukamori.archivetune.db.entities.PlaylistEntity] to a Spotify playlist.
 * Tracks ownership/collaborative writability, `snapshotId` for O(1) delta skipping, and
 * [unlinkedByUser] so manually unlinked playlists are never auto-re-fused.
 *
 * Intentionally has NO foreign-key `ON DELETE CASCADE` onto `playlist` so removing a playlist
 * locally never deletes pending `DELETE`/`UNFOLLOW` outbox or link records in the same transaction.
 */
@Entity(
    tableName = "spotify_playlist_link",
    primaryKeys = ["accountId", "spotifyPlaylistId"],
    indices = [
        Index(value = ["accountId", "localPlaylistId"]),
        Index(value = ["accountId", "lastSeenSyncId"]),
    ],
)
data class SpotifyPlaylistLink(
    val accountId: String,
    val spotifyPlaylistId: String,
    val localPlaylistId: String,
    val ownerId: String = "",
    val writable: Boolean = false,
    val snapshotId: String? = null,
    val lastSyncedTrackCount: Int = 0,
    val lastSeenSyncId: Long = 0L,
    val unlinkedByUser: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis(),
)

/**
 * Last-known Spotify remote membership for 3-way reconciliation across:
 * - [KIND_LIKED_TRACK] (`parentId = ""`, `remoteKey = spotifyTrackId`)
 * - [KIND_ALBUM] (`parentId = ""`, `remoteKey = spotifyAlbumId`)
 * - [KIND_ARTIST] (`parentId = ""`, `remoteKey = spotifyArtistId`)
 * - [KIND_PLAYLIST_ITEM] (`parentId = spotifyPlaylistId`, `remoteKey = uid` or `"$trackId#$occurrenceIndex"`)
 *
 * Sweeps compare [lastSeenSyncId] strictly within `(accountId, kind, parentId)` only when that
 * exact scope completed with `complete = true`.
 */
@Entity(
    tableName = "spotify_remote_state",
    primaryKeys = ["accountId", "kind", "parentId", "remoteKey"],
    indices = [
        Index(value = ["accountId", "kind", "parentId", "lastSeenSyncId"]),
        Index(value = ["accountId", "kind", "localId"]),
    ],
)
data class SpotifyRemoteState(
    val accountId: String,
    val kind: String,
    val parentId: String,
    val remoteKey: String,
    val remoteId: String,
    val localId: String,
    val position: Int = 0,
    val remoteExtra: String? = null,
    val lastSeenSyncId: Long = 0L,
    val updatedAt: Long = System.currentTimeMillis(),
) {
    companion object {
        const val KIND_LIKED_TRACK = "liked_track"
        const val KIND_ALBUM = "album"
        const val KIND_ARTIST = "artist"
        const val KIND_PLAYLIST_ITEM = "playlist_item"
    }
}

/**
 * Persistent bidirectional match cache between Spotify IDs and Vibra/YTM IDs, including
 * negative match TTL ([unmatchedUntil]) so background syncs do not repeatedly re-search
 * unresolvable tracks on YouTube.
 */
@Entity(
    tableName = "spotify_match_cache",
    primaryKeys = ["sourceKind", "sourceId"],
    indices = [
        Index(value = ["sourceKind", "localId"]),
    ],
)
data class SpotifyMatchCache(
    val sourceKind: String,
    val sourceId: String,
    val localId: String? = null,
    val confidence: Double = 0.0,
    val unmatchedUntil: Long = 0L,
    val updatedAt: Long = System.currentTimeMillis(),
) {
    companion object {
        const val KIND_TRACK = "track"
        const val KIND_ALBUM = "album"
        const val KIND_ARTIST = "artist"
    }
}

/**
 * Unordered set-state outbound queue for Spotify likes, saved albums, and followed artists.
 * Coalesces rapid local toggles on `(accountId, kind, localId)` and verifies CAS [revision]
 * before marking [completedAt].
 */
@Entity(
    tableName = "spotify_library_outbox",
    primaryKeys = ["accountId", "kind", "localId"],
    indices = [
        Index(value = ["accountId", "completedAt"]),
    ],
)
data class SpotifyLibraryOutbox(
    val accountId: String,
    val kind: String,
    val localId: String,
    val remoteId: String? = null,
    val desired: Boolean,
    val revision: String,
    val createdAt: Long,
    val attemptCount: Int = 0,
    val nextAttemptAt: Long? = null,
    val completedAt: Long? = null,
    val blocked: Boolean = false,
)

/**
 * Strictly ordered FIFO outbound queue per playlist (mirroring `PlaylistEdit`), supporting
 * idempotent [attempt] markers on `CREATE`, CAS [revision], and batched `uid`/`snapshotId`
 * resolution on `REMOVE`/`MOVE`.
 */
@Entity(
    tableName = "spotify_playlist_outbox",
    indices = [
        Index(value = ["accountId", "localPlaylistId"]),
        Index(value = ["accountId", "completedAt"]),
    ],
)
data class SpotifyPlaylistOutbox(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val accountId: String,
    val localPlaylistId: String,
    val spotifyPlaylistId: String? = null,
    val action: String,
    val value: String? = null,
    val songId: String? = null,
    val entryId: Int? = null,
    val remoteUid: String? = null,
    val beforeEntryId: Int? = null,
    val afterEntryId: Int? = null,
    val toEnd: Boolean = false,
    val attempt: String? = null,
    val revision: String,
    val createdAt: Long,
    val attemptCount: Int = 0,
    val nextAttemptAt: Long? = null,
    val completedAt: Long? = null,
    val blocked: Boolean = false,
) {
    companion object {
        const val ACTION_CREATE = "create"
        const val ACTION_RENAME = "rename"
        const val ACTION_ADD = "add"
        const val ACTION_REMOVE = "remove"
        const val ACTION_MOVE = "move"
        const val ACTION_DELETE = "delete"
        const val ACTION_UNFOLLOW = "unfollow"
    }
}

internal val SPOTIFY_BILATERAL_SYNC_SCHEMA_44: List<String> =
    listOf(
        """
        CREATE TABLE IF NOT EXISTS `spotify_playlist_link` (
            `accountId` TEXT NOT NULL,
            `spotifyPlaylistId` TEXT NOT NULL,
            `localPlaylistId` TEXT NOT NULL,
            `ownerId` TEXT NOT NULL,
            `writable` INTEGER NOT NULL,
            `snapshotId` TEXT,
            `lastSyncedTrackCount` INTEGER NOT NULL,
            `lastSeenSyncId` INTEGER NOT NULL,
            `unlinkedByUser` INTEGER NOT NULL,
            `updatedAt` INTEGER NOT NULL,
            PRIMARY KEY(`accountId`, `spotifyPlaylistId`)
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS `index_spotify_playlist_link_accountId_localPlaylistId` ON `spotify_playlist_link` (`accountId`, `localPlaylistId`)",
        "CREATE INDEX IF NOT EXISTS `index_spotify_playlist_link_accountId_lastSeenSyncId` ON `spotify_playlist_link` (`accountId`, `lastSeenSyncId`)",
        """
        CREATE TABLE IF NOT EXISTS `spotify_remote_state` (
            `accountId` TEXT NOT NULL,
            `kind` TEXT NOT NULL,
            `parentId` TEXT NOT NULL,
            `remoteKey` TEXT NOT NULL,
            `remoteId` TEXT NOT NULL,
            `localId` TEXT NOT NULL,
            `position` INTEGER NOT NULL,
            `remoteExtra` TEXT,
            `lastSeenSyncId` INTEGER NOT NULL,
            `updatedAt` INTEGER NOT NULL,
            PRIMARY KEY(`accountId`, `kind`, `parentId`, `remoteKey`)
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS `index_spotify_remote_state_accountId_kind_parentId_lastSeenSyncId` ON `spotify_remote_state` (`accountId`, `kind`, `parentId`, `lastSeenSyncId`)",
        "CREATE INDEX IF NOT EXISTS `index_spotify_remote_state_accountId_kind_localId` ON `spotify_remote_state` (`accountId`, `kind`, `localId`)",
        """
        CREATE TABLE IF NOT EXISTS `spotify_match_cache` (
            `sourceKind` TEXT NOT NULL,
            `sourceId` TEXT NOT NULL,
            `localId` TEXT,
            `confidence` REAL NOT NULL,
            `unmatchedUntil` INTEGER NOT NULL,
            `updatedAt` INTEGER NOT NULL,
            PRIMARY KEY(`sourceKind`, `sourceId`)
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS `index_spotify_match_cache_sourceKind_localId` ON `spotify_match_cache` (`sourceKind`, `localId`)",
        """
        CREATE TABLE IF NOT EXISTS `spotify_library_outbox` (
            `accountId` TEXT NOT NULL,
            `kind` TEXT NOT NULL,
            `localId` TEXT NOT NULL,
            `remoteId` TEXT,
            `desired` INTEGER NOT NULL,
            `revision` TEXT NOT NULL,
            `createdAt` INTEGER NOT NULL,
            `attemptCount` INTEGER NOT NULL,
            `nextAttemptAt` INTEGER,
            `completedAt` INTEGER,
            `blocked` INTEGER NOT NULL,
            PRIMARY KEY(`accountId`, `kind`, `localId`)
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS `index_spotify_library_outbox_accountId_completedAt` ON `spotify_library_outbox` (`accountId`, `completedAt`)",
        """
        CREATE TABLE IF NOT EXISTS `spotify_playlist_outbox` (
            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            `accountId` TEXT NOT NULL,
            `localPlaylistId` TEXT NOT NULL,
            `spotifyPlaylistId` TEXT,
            `action` TEXT NOT NULL,
            `value` TEXT,
            `songId` TEXT,
            `entryId` INTEGER,
            `remoteUid` TEXT,
            `beforeEntryId` INTEGER,
            `afterEntryId` INTEGER,
            `toEnd` INTEGER NOT NULL,
            `attempt` TEXT,
            `revision` TEXT NOT NULL,
            `createdAt` INTEGER NOT NULL,
            `attemptCount` INTEGER NOT NULL,
            `nextAttemptAt` INTEGER,
            `completedAt` INTEGER,
            `blocked` INTEGER NOT NULL
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS `index_spotify_playlist_outbox_accountId_localPlaylistId` ON `spotify_playlist_outbox` (`accountId`, `localPlaylistId`)",
        "CREATE INDEX IF NOT EXISTS `index_spotify_playlist_outbox_accountId_completedAt` ON `spotify_playlist_outbox` (`accountId`, `completedAt`)",
    )

internal val SPOTIFY_BILATERAL_SYNC_MIGRATION_43_44: Migration =
    object : Migration(43, 44) {
        override fun migrate(db: SupportSQLiteDatabase) {
            SPOTIFY_BILATERAL_SYNC_SCHEMA_44.forEach(db::execSQL)
        }
    }

/**
 * Executed on database restore so restored backups never replay stale outbox edits or
 * infer false deletions from stale sync cursors against a live Spotify or YouTube account.
 */
internal fun clearPendingSyncStateAfterRestore(db: SupportSQLiteDatabase) {
    fun execIfTableExists(table: String, sql: String) {
        db.query("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?", arrayOf(table)).use { c ->
            if (c.moveToFirst()) db.execSQL(sql)
        }
    }
    execIfTableExists("library_mutation", "DELETE FROM library_mutation")
    execIfTableExists("playlist_edit", "DELETE FROM playlist_edit")
    execIfTableExists("spotify_library_outbox", "DELETE FROM spotify_library_outbox")
    execIfTableExists("spotify_playlist_outbox", "DELETE FROM spotify_playlist_outbox")
    execIfTableExists("spotify_match_cache", "UPDATE spotify_match_cache SET unmatchedUntil = 0")
    execIfTableExists("spotify_playlist_link", "UPDATE spotify_playlist_link SET snapshotId = NULL, lastSeenSyncId = 0")
    execIfTableExists("spotify_remote_state", "UPDATE spotify_remote_state SET lastSeenSyncId = 0")
}
