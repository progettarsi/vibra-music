/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.spotify.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface SpotifySyncDao {
    // ── Playlist Links ───────────────────────────────────────────────────

    @Query("SELECT * FROM spotify_playlist_link WHERE accountId = :accountId AND spotifyPlaylistId = :spotifyPlaylistId LIMIT 1")
    suspend fun playlistLinkBySpotifyId(accountId: String, spotifyPlaylistId: String): SpotifyPlaylistLink?

    @Query("SELECT * FROM spotify_playlist_link WHERE accountId = :accountId AND localPlaylistId = :localPlaylistId AND unlinkedByUser = 0 LIMIT 1")
    suspend fun playlistLinkByLocalId(accountId: String, localPlaylistId: String): SpotifyPlaylistLink?

    @Query("SELECT * FROM spotify_playlist_link WHERE accountId = :accountId")
    suspend fun allPlaylistLinks(accountId: String): List<SpotifyPlaylistLink>

    @Query("SELECT * FROM spotify_playlist_link WHERE accountId = :accountId AND unlinkedByUser = 0")
    fun observeActivePlaylistLinks(accountId: String): Flow<List<SpotifyPlaylistLink>>

    @Query("SELECT DISTINCT localPlaylistId FROM spotify_playlist_link WHERE accountId = :accountId AND unlinkedByUser = 0")
    suspend fun activeLinkedLocalPlaylistIds(accountId: String): List<String>

    @Query("SELECT DISTINCT localPlaylistId FROM spotify_playlist_link WHERE unlinkedByUser = 0")
    suspend fun allActiveLinkedLocalPlaylistIds(): List<String>

    @Query("SELECT DISTINCT localPlaylistId FROM spotify_playlist_link WHERE accountId = :accountId AND unlinkedByUser = 1")
    suspend fun unlinkedLocalPlaylistIds(accountId: String): List<String>

    @Query("SELECT EXISTS(SELECT 1 FROM spotify_playlist_link WHERE localPlaylistId = :localPlaylistId AND unlinkedByUser = 0)")
    suspend fun hasAnyActivePlaylistLinkForLocal(localPlaylistId: String): Boolean

    @Query("SELECT DISTINCT spotifyPlaylistId FROM spotify_playlist_link WHERE accountId = :accountId AND unlinkedByUser = 0")
    fun observeLinkedSpotifyPlaylistIds(accountId: String): Flow<List<String>>

    @Query("SELECT * FROM spotify_playlist_link WHERE accountId = :accountId AND unlinkedByUser = 0 AND lastSeenSyncId < :syncId")
    suspend fun stalePlaylistLinks(accountId: String, syncId: Long): List<SpotifyPlaylistLink>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlaylistLink(link: SpotifyPlaylistLink)

    @Query("UPDATE spotify_playlist_link SET unlinkedByUser = 1, updatedAt = :updatedAt WHERE accountId = :accountId AND localPlaylistId = :localPlaylistId")
    suspend fun markPlaylistUnlinkedByUser(accountId: String, localPlaylistId: String, updatedAt: Long)

    @Query("UPDATE spotify_playlist_link SET localPlaylistId = :toId WHERE localPlaylistId = :fromId")
    suspend fun remapPlaylistLinkLocalId(fromId: String, toId: String)

    @Query("DELETE FROM spotify_playlist_link WHERE accountId = :accountId AND spotifyPlaylistId = :spotifyPlaylistId")
    suspend fun deletePlaylistLink(accountId: String, spotifyPlaylistId: String)

    @Query("DELETE FROM spotify_playlist_link WHERE accountId = :accountId")
    suspend fun clearPlaylistLinks(accountId: String)

    // ── Remote State (Scoped 3-Way Reconciliation) ───────────────────────

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRemoteState(row: SpotifyRemoteState)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRemoteStates(rows: List<SpotifyRemoteState>)

    @Query("SELECT * FROM spotify_remote_state WHERE accountId = :accountId AND kind = :kind AND parentId = :parentId ORDER BY position ASC")
    suspend fun remoteStatesInScope(accountId: String, kind: String, parentId: String = ""): List<SpotifyRemoteState>

    @Query("SELECT COUNT(*) FROM spotify_remote_state WHERE accountId = :accountId AND kind = :kind AND parentId = :parentId")
    suspend fun countRemoteStatesInScope(accountId: String, kind: String, parentId: String = ""): Int

    @Query("SELECT * FROM spotify_remote_state WHERE accountId = :accountId AND kind = :kind AND parentId = :parentId AND lastSeenSyncId < :syncId")
    suspend fun staleRemoteStatesInScope(accountId: String, kind: String, parentId: String, syncId: Long): List<SpotifyRemoteState>

    @Query("SELECT DISTINCT localId FROM spotify_remote_state WHERE accountId = :accountId AND kind = :kind AND parentId = ''")
    suspend fun activeRemoteLocalIds(accountId: String, kind: String): List<String>

    @Query("SELECT * FROM spotify_remote_state WHERE accountId = :accountId AND kind = :kind AND localId = :localId LIMIT 1")
    suspend fun remoteStateByLocalId(accountId: String, kind: String, localId: String): SpotifyRemoteState?

    @Query("SELECT * FROM spotify_remote_state WHERE accountId = :accountId AND kind = :kind AND parentId = :parentId AND localId = :localId LIMIT 1")
    suspend fun remoteStateByScopeAndLocalId(
        accountId: String,
        kind: String,
        parentId: String,
        localId: String,
    ): SpotifyRemoteState?

    @Query("SELECT EXISTS(SELECT 1 FROM spotify_remote_state WHERE kind = :kind AND localId = :localId)")
    suspend fun hasAnyRemoteStateForLocal(kind: String, localId: String): Boolean

    @Query("DELETE FROM spotify_remote_state WHERE accountId = :accountId AND kind = :kind AND parentId = :parentId AND remoteKey = :remoteKey")
    suspend fun deleteRemoteState(accountId: String, kind: String, parentId: String, remoteKey: String)

    @Query("DELETE FROM spotify_remote_state WHERE accountId = :accountId AND kind = :kind AND parentId = :parentId")
    suspend fun deleteRemoteStatesInScope(accountId: String, kind: String, parentId: String)

    @Query("DELETE FROM spotify_remote_state WHERE accountId = :accountId")
    suspend fun clearRemoteState(accountId: String)

    // ── Match Cache ──────────────────────────────────────────────────────

    @Query("SELECT * FROM spotify_match_cache WHERE sourceKind = :sourceKind AND sourceId = :sourceId LIMIT 1")
    suspend fun matchBySource(sourceKind: String, sourceId: String): SpotifyMatchCache?

    @Query("SELECT * FROM spotify_match_cache WHERE sourceKind = :sourceKind")
    suspend fun allMatchesForKind(sourceKind: String): List<SpotifyMatchCache>

    @Query("SELECT * FROM spotify_match_cache WHERE sourceKind = :sourceKind AND localId = :localId ORDER BY confidence DESC, updatedAt DESC LIMIT 1")
    suspend fun matchByLocal(sourceKind: String, localId: String): SpotifyMatchCache?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMatch(entry: SpotifyMatchCache)

    @Query("UPDATE spotify_match_cache SET unmatchedUntil = 0 WHERE localId IS NULL")
    suspend fun clearNegativeMatchCache()

    @Query("DELETE FROM spotify_match_cache WHERE sourceKind = 'track' AND (localId IS NULL OR confidence < :minConfidence)")
    suspend fun invalidateLowConfidenceTrackMatches(minConfidence: Double)

    // ── Library Outbox (Unordered Set-State Coalescing) ──────────────────

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLibraryOutbox(row: SpotifyLibraryOutbox)

    @Query("SELECT * FROM spotify_library_outbox WHERE accountId = :accountId AND kind = :kind AND localId = :localId LIMIT 1")
    suspend fun libraryOutboxRow(accountId: String, kind: String, localId: String): SpotifyLibraryOutbox?

    @Query("SELECT * FROM spotify_library_outbox WHERE accountId = :accountId AND completedAt IS NULL AND blocked = 0 ORDER BY createdAt ASC")
    suspend fun pendingLibraryOutbox(accountId: String): List<SpotifyLibraryOutbox>

    @Query("SELECT COUNT(*) FROM spotify_library_outbox WHERE accountId = :accountId AND completedAt IS NULL AND blocked = 0")
    fun observePendingLibraryOutboxCount(accountId: String): Flow<Int>

    @Query("SELECT COUNT(*) FROM spotify_library_outbox WHERE accountId = :accountId AND completedAt IS NULL AND blocked = 1")
    suspend fun countBlockedLibraryOutbox(accountId: String): Int

    /**
     * Active propagation protection window: excludes permanently `blocked = 1` rows so a
     * permanent failure never freezes reconciliation forever.
     */
    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM spotify_library_outbox
            WHERE accountId = :accountId AND kind = :kind AND localId = :localId
              AND blocked = 0
              AND (completedAt IS NULL OR completedAt >= :since)
        )
        """,
    )
    suspend fun isLibraryItemProtected(accountId: String, kind: String, localId: String, since: Long): Boolean

    @Query(
        """
        SELECT DISTINCT localId FROM spotify_library_outbox
        WHERE accountId = :accountId AND kind = :kind AND desired = 1 AND blocked = 0
          AND (completedAt IS NULL OR completedAt >= :since)
        """,
    )
    suspend fun protectedDesiredLocalIds(accountId: String, kind: String, since: Long): List<String>

    @Query("DELETE FROM spotify_library_outbox WHERE completedAt IS NOT NULL AND completedAt < :before")
    suspend fun pruneCompletedLibraryOutbox(before: Long)

    @Query("DELETE FROM spotify_library_outbox WHERE accountId = :accountId")
    suspend fun clearLibraryOutbox(accountId: String)

    // ── Playlist Outbox (Strictly Ordered FIFO per Playlist) ─────────────

    @Insert
    suspend fun insertPlaylistOutbox(row: SpotifyPlaylistOutbox): Long

    @Update
    suspend fun updatePlaylistOutbox(row: SpotifyPlaylistOutbox)

    @Query("SELECT * FROM spotify_playlist_outbox WHERE id = :id LIMIT 1")
    suspend fun playlistOutboxById(id: Long): SpotifyPlaylistOutbox?

    @Query("SELECT * FROM spotify_playlist_outbox WHERE accountId = :accountId AND localPlaylistId = :localPlaylistId AND completedAt IS NULL ORDER BY id ASC")
    suspend fun pendingPlaylistOutboxForPlaylist(accountId: String, localPlaylistId: String): List<SpotifyPlaylistOutbox>

    @Query("SELECT * FROM spotify_playlist_outbox WHERE accountId = :accountId AND completedAt IS NULL AND blocked = 0 ORDER BY id ASC")
    suspend fun pendingPlaylistOutbox(accountId: String): List<SpotifyPlaylistOutbox>

    @Query("SELECT COUNT(*) FROM spotify_playlist_outbox WHERE accountId = :accountId AND completedAt IS NULL AND blocked = 0")
    fun observePendingPlaylistOutboxCount(accountId: String): Flow<Int>

    @Query("SELECT COUNT(*) FROM spotify_playlist_outbox WHERE accountId = :accountId AND completedAt IS NULL AND blocked = 1")
    suspend fun countBlockedPlaylistOutbox(accountId: String): Int

    @Query(
        """
        SELECT * FROM spotify_playlist_outbox
        WHERE accountId = :accountId AND localPlaylistId = :localPlaylistId
          AND action = 'add' AND songId = :songId
          AND completedAt IS NULL AND blocked = 0 AND attemptCount = 0
        ORDER BY id DESC LIMIT 1
        """,
    )
    suspend fun latestUnattemptedPlaylistAddForSong(
        accountId: String,
        localPlaylistId: String,
        songId: String,
    ): SpotifyPlaylistOutbox?

    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM spotify_playlist_outbox
            WHERE accountId = :accountId
              AND (localPlaylistId = :localPlaylistId OR (:spotifyPlaylistId IS NOT NULL AND spotifyPlaylistId = :spotifyPlaylistId))
              AND blocked = 0
              AND (completedAt IS NULL OR completedAt >= :since)
        )
        """,
    )
    suspend fun isPlaylistProtected(
        accountId: String,
        localPlaylistId: String,
        spotifyPlaylistId: String?,
        since: Long,
    ): Boolean

    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM spotify_playlist_outbox
            WHERE localPlaylistId IN (:localPlaylistIds)
              AND blocked = 0
              AND (completedAt IS NULL OR completedAt >= :since)
        )
        """,
    )
    suspend fun hasProtectedPlaylistOutbox(
        localPlaylistIds: List<String>,
        since: Long,
    ): Boolean

    @Query("DELETE FROM spotify_playlist_outbox WHERE id = :id")
    suspend fun deletePlaylistOutbox(id: Long)

    @Query("DELETE FROM spotify_playlist_outbox WHERE completedAt IS NOT NULL AND completedAt < :before")
    suspend fun pruneCompletedPlaylistOutbox(before: Long)

    @Query("DELETE FROM spotify_playlist_outbox WHERE accountId = :accountId")
    suspend fun clearPlaylistOutbox(accountId: String)
}
