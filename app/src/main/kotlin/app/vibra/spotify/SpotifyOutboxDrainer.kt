/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.spotify

import app.vibra.spotify.db.SpotifyLibraryOutbox
import app.vibra.spotify.db.SpotifyMatchCache
import app.vibra.spotify.db.SpotifyPlaylistLink
import app.vibra.spotify.db.SpotifyPlaylistOutbox
import app.vibra.spotify.db.SpotifyRemoteState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.spotify.Spotify
import moe.rukamori.archivetune.spotify.SpotifyHashProvider
import moe.rukamori.archivetune.spotify.SpotifyRateLimitedException
import moe.rukamori.archivetune.spotify.SpotifyTransport
import moe.rukamori.archivetune.spotify.SpotifyWriteCapabilities
import timber.log.Timber
import java.io.IOException
import java.util.UUID

/**
 * Result of draining Spotify outbound queues.
 * [rateLimitedUntilMs] > 0 signals callers to persist a cooldown and defer via WorkManager.
 */
data class SpotifyOutboxDrainResult(
    val completedLibrary: Int = 0,
    val completedPlaylist: Int = 0,
    val remainingPending: Int = 0,
    val blockedCount: Int = 0,
    val failedCount: Int = 0,
    val rateLimitedUntilMs: Long = 0L,
    val sessionExpired: Boolean = false,
    val lastError: String? = null,
    val capabilities: SpotifyWriteCapabilities = SpotifyWriteCapabilities(),
)

/**
 * Pure helper computing `rangeStart`, `insertBefore`, and `beforeUid` for Spotify playlist moves
 * (supporting both Pathfinder GQL `beforeUid` and Spotify REST `range_start`/`insert_before`).
 */
internal data class MoveCalculation(
    val sourceIndex: Int,
    val insertBefore: Int,
    val beforeUid: String?,
)

internal fun computeSpotifyMove(
    items: List<Spotify.PlaylistItemRef>,
    sourceIndex: Int,
    anchorSpec: String?,
    anchorUri: String?,
    toEnd: Boolean,
): MoveCalculation? {
    if (sourceIndex !in items.indices) return null
    val rawInsertBefore =
        when {
            toEnd -> items.size
            anchorSpec?.startsWith(MOVE_AFTER_PREFIX) == true && !anchorUri.isNullOrBlank() -> {
                val idx = items.indexOfFirst { it.uri == anchorUri }
                if (idx >= 0) idx else return null
            }
            anchorSpec?.startsWith(MOVE_BEFORE_PREFIX) == true && !anchorUri.isNullOrBlank() -> {
                val idx = items.indexOfFirst { it.uri == anchorUri }
                if (idx >= 0) idx + 1 else return null
            }
            else -> return null
        }
    // No-op if item is already at the desired position.
    if (rawInsertBefore == sourceIndex || rawInsertBefore == sourceIndex + 1) return null
    val beforeUid = items.getOrNull(rawInsertBefore)?.uid?.ifBlank { null }
    return MoveCalculation(sourceIndex = sourceIndex, insertBefore = rawInsertBefore, beforeUid = beforeUid)
}

internal const val MOVE_AFTER_PREFIX = "after:"
internal const val MOVE_BEFORE_PREFIX = "before:"

/**
 * Drains both unordered set-state library toggles ([SpotifyLibraryOutbox]) and strictly ordered
 * per-playlist FIFO edits ([SpotifyPlaylistOutbox]) to Spotify via an injectable [SpotifyTransport].
 *
 * Guarantees:
 * - CAS [revision] verification before marking any outbox row complete.
 * - Idempotent `attempt` UUID check before `CREATE` to guarantee zero duplicate Spotify playlists on crash recovery.
 * - Batched library writes (up to 40 URIs/call) & batched consecutive playlist `ACTION_ADD` writes.
 * - Zero silent drops: unmatched tracks are marked `blocked = true` (never silently completed), transient
 *   errors schedule exponential backoff retry, and 400/409 stale `snapshot_id` conflicts refresh once and retry.
 * - Per-page `authenticatedCall` inside [fetchRemoteSnapshot] so a mid-pagination 401 refresh never duplicates items.
 */
class SpotifyOutboxDrainer internal constructor(
    private val store: SpotifySyncStore,
    private val transport: SpotifyTransport,
    private val authenticatedCall: suspend (suspend () -> Unit) -> Unit = { it() },
    private val now: () -> Long = System::currentTimeMillis,
    private val searchPacingMs: Long = DEFAULT_SEARCH_PACING_MS,
) {
    constructor(
        database: MusicDatabase,
        transport: SpotifyTransport,
        authenticatedCall: suspend (suspend () -> Unit) -> Unit = { it() },
        now: () -> Long = System::currentTimeMillis,
        searchPacingMs: Long = DEFAULT_SEARCH_PACING_MS,
    ) : this(
        store = RoomSpotifySyncStore(database),
        transport = transport,
        authenticatedCall = authenticatedCall,
        now = now,
        searchPacingMs = searchPacingMs,
    )

    suspend fun drain(accountId: String): SpotifyOutboxDrainResult {
        var completedLibrary = 0
        var completedPlaylist = 0
        var failedCount = 0
        var lastError: String? = null
        var capabilities = SpotifyWriteCapabilities()

        // 1. Drain unordered library outbox (likes, albums, artists) in small chunks so partial progress commits before any 429.
        val pendingLibrary = store.pendingLibraryOutbox(accountId).filter { (it.nextAttemptAt ?: 0L) <= now() }

        for (pendingChunk in pendingLibrary.chunked(MAX_RESOLVE_BATCH)) {
            val resolvedBatch = mutableListOf<Pair<SpotifyLibraryOutbox, String>>()
            var hitRateLimit: SpotifyRateLimitedException? = null
            var hitSessionExpired = false

            for (row in pendingChunk) {
                val remoteId =
                    try {
                        row.remoteId?.takeIf { it.isNotBlank() } ?: resolveRemoteIdForLibraryRow(accountId, row)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: SpotifyRateLimitedException) {
                        hitRateLimit = e
                        break
                    } catch (e: Exception) {
                        if ((e as? Spotify.SpotifyException)?.statusCode == 401) {
                            hitSessionExpired = true
                            break
                        }
                        failedCount++
                        lastError = describeError(e)
                        scheduleLibraryRetry(row, e)
                        continue
                    }

                if (remoteId == null) {
                    Timber.w("Spotify library outbox blocked: could not resolve remote ID for kind=%s", row.kind)
                    markLibraryRowBlocked(row)
                    continue
                }
                resolvedBatch += row to toSpotifyUri(row.kind, remoteId)
            }

            for ((desired, entries) in resolvedBatch.groupBy { it.first.desired }) {
                for (chunk in entries.chunked(40)) {
                    val uris = chunk.map { it.second }
                    val failure =
                        runCatching {
                            authenticatedCall {
                                if (desired) transport.saveToLibrary(uris).getOrThrow()
                                else transport.removeFromLibrary(uris).getOrThrow()
                            }
                        }.exceptionOrNull()

                    if (failure is CancellationException) throw failure
                    if (failure is SpotifyRateLimitedException) {
                        return buildResult(
                            accountId = accountId,
                            completedLibrary = completedLibrary,
                            completedPlaylist = completedPlaylist,
                            failedCount = failedCount,
                            rateLimitedUntilMs = now() + failure.retryAfterSeconds * 1000L,
                            lastError = "rate_limited_${failure.retryAfterSeconds}s",
                            capabilities = capabilities,
                        )
                    }
                    if ((failure as? Spotify.SpotifyException)?.statusCode == 401) {
                        return buildResult(
                            accountId = accountId,
                            completedLibrary = completedLibrary,
                            completedPlaylist = completedPlaylist,
                            failedCount = failedCount,
                            sessionExpired = true,
                            lastError = "session_expired",
                            capabilities = capabilities,
                        )
                    }
                    if ((failure as? Spotify.SpotifyException)?.statusCode == 403) {
                        capabilities = capabilities.copy(libraryWrite = false)
                        lastError = "library_write_forbidden_403"
                        Timber.w("Spotify library write returned 403; degrading libraryWrite capability")
                        chunk.forEach { (row, _) -> markLibraryRowBlocked(row) }
                        continue
                    }

                    if (failure == null) {
                        val completedTime = now()
                        store.withTransaction {
                            for ((row, uri) in chunk) {
                                val latest = libraryOutboxRow(row.accountId, row.kind, row.localId)
                                if (latest?.revision == row.revision) {
                                    val remoteId = uri.substringAfterLast(":")
                                    upsertLibraryOutbox(
                                        latest.copy(
                                            remoteId = remoteId,
                                            completedAt = completedTime,
                                            nextAttemptAt = null,
                                            blocked = false,
                                        ),
                                    )
                                    if (latest.desired) {
                                        upsertRemoteState(
                                            SpotifyRemoteState(
                                                accountId = accountId,
                                                kind = latest.kind,
                                                parentId = "",
                                                remoteKey = remoteId,
                                                remoteId = remoteId,
                                                localId = latest.localId,
                                                lastSeenSyncId = 0L,
                                                updatedAt = completedTime,
                                            ),
                                        )
                                    } else {
                                        deleteRemoteState(accountId, latest.kind, "", remoteId)
                                    }
                                    completedLibrary++
                                }
                            }
                        }
                    } else {
                        failedCount += chunk.size
                        lastError = describeError(failure)
                        chunk.forEach { (row, _) -> scheduleLibraryRetry(row, failure) }
                    }
                }
            }

            if (hitSessionExpired) {
                return buildResult(
                    accountId = accountId,
                    completedLibrary = completedLibrary,
                    completedPlaylist = completedPlaylist,
                    failedCount = failedCount,
                    sessionExpired = true,
                    lastError = "session_expired",
                    capabilities = capabilities,
                )
            }
            if (hitRateLimit != null) {
                return buildResult(
                    accountId = accountId,
                    completedLibrary = completedLibrary,
                    completedPlaylist = completedPlaylist,
                    failedCount = failedCount,
                    rateLimitedUntilMs = now() + hitRateLimit.retryAfterSeconds * 1000L,
                    lastError = "rate_limited_${hitRateLimit.retryAfterSeconds}s",
                    capabilities = capabilities,
                )
            }
        }

        // 2. Drain strictly ordered FIFO playlist outbox per playlist (batching consecutive ADDs).
        val allPlaylistEdits = store.pendingPlaylistOutbox(accountId)
        val byPlaylist = allPlaylistEdits.groupBy { it.localPlaylistId }

        for ((localPlaylistId, queue) in byPlaylist) {
            var cachedRemoteSnapshot: RemotePlaylistSnapshot? = null
            var idx = 0
            while (idx < queue.size) {
                val head = queue[idx]
                if ((head.nextAttemptAt ?: 0L) > now()) break

                // Coalesce consecutive due ACTION_ADD rows into small mini-batches so progress commits before hitting 429.
                if (head.action == SpotifyPlaylistOutbox.ACTION_ADD) {
                    val addRun = mutableListOf<SpotifyPlaylistOutbox>()
                    var j = idx
                    while (j < queue.size && addRun.size < MAX_RESOLVE_BATCH) {
                        val candidate = queue[j]
                        if (candidate.action != SpotifyPlaylistOutbox.ACTION_ADD || (candidate.nextAttemptAt ?: 0L) > now()) break
                        addRun += candidate
                        j++
                    }
                    val batchOutcome =
                        try {
                            val addBatchResult = processPlaylistAddBatch(accountId, localPlaylistId, addRun)
                            // Invalidate cached item list since newly added tracks don't yet have GQL uids.
                            cachedRemoteSnapshot = null
                            completedPlaylist += addBatchResult.completedCount
                            failedCount += addBatchResult.failedCount
                            addBatchResult.lastError?.let { lastError = it }
                            addBatchResult.canAdvanceQueue
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: SpotifyRateLimitedException) {
                            return buildResult(
                                accountId = accountId,
                                completedLibrary = completedLibrary,
                                completedPlaylist = completedPlaylist,
                                failedCount = failedCount,
                                rateLimitedUntilMs = now() + e.retryAfterSeconds * 1000L,
                                lastError = "rate_limited_${e.retryAfterSeconds}s",
                                capabilities = capabilities,
                            )
                        } catch (e: Exception) {
                            val status = (e as? Spotify.SpotifyException)?.statusCode
                            if (status == 401) {
                                return buildResult(
                                    accountId = accountId,
                                    completedLibrary = completedLibrary,
                                    completedPlaylist = completedPlaylist,
                                    failedCount = failedCount,
                                    sessionExpired = true,
                                    lastError = "session_expired",
                                    capabilities = capabilities,
                                )
                            }
                            if (status == 403) {
                                capabilities = capabilities.copy(playlistEdit = false)
                                lastError = "playlist_edit_forbidden_403"
                                Timber.w("Spotify playlist ADD returned 403; marking playlist read-only/blocked")
                                markPlaylistLinkReadOnlyIfNeeded(accountId, localPlaylistId)
                                addRun.forEach { markPlaylistEditBlocked(it) }
                            } else {
                                failedCount += addRun.size
                                lastError = describeError(e)
                                addRun.forEach { schedulePlaylistRetry(it, e) }
                            }
                            false
                        }
                    if (!batchOutcome) break
                    idx = j
                    continue
                }

                val result =
                    try {
                        processPlaylistEdit(
                            accountId = accountId,
                            localPlaylistId = localPlaylistId,
                            edit = head,
                            cachedSnapshot = cachedRemoteSnapshot,
                            onSnapshotUpdated = { cachedRemoteSnapshot = it },
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: SpotifyRateLimitedException) {
                        return buildResult(
                            accountId = accountId,
                            completedLibrary = completedLibrary,
                            completedPlaylist = completedPlaylist,
                            failedCount = failedCount,
                            rateLimitedUntilMs = now() + e.retryAfterSeconds * 1000L,
                            lastError = "rate_limited_${e.retryAfterSeconds}s",
                            capabilities = capabilities,
                        )
                    } catch (e: Exception) {
                        val status = (e as? Spotify.SpotifyException)?.statusCode
                        if (status == 401) {
                            return buildResult(
                                accountId = accountId,
                                completedLibrary = completedLibrary,
                                completedPlaylist = completedPlaylist,
                                failedCount = failedCount,
                                sessionExpired = true,
                                lastError = "session_expired",
                                capabilities = capabilities,
                            )
                        }
                        if (status == 403) {
                            capabilities =
                                if (head.action == SpotifyPlaylistOutbox.ACTION_CREATE) {
                                    capabilities.copy(playlistCreate = false)
                                } else {
                                    capabilities.copy(playlistEdit = false)
                                }
                            lastError = "playlist_${head.action}_forbidden_403"
                            Timber.w("Spotify playlist %s returned 403; blocking outbox row", head.action)
                            if (head.action != SpotifyPlaylistOutbox.ACTION_CREATE &&
                                head.action != SpotifyPlaylistOutbox.ACTION_UNFOLLOW &&
                                head.action != SpotifyPlaylistOutbox.ACTION_DELETE
                            ) {
                                markPlaylistLinkReadOnlyIfNeeded(accountId, localPlaylistId)
                            }
                            markPlaylistEditBlocked(head)
                            break
                        }
                        failedCount++
                        lastError = describeError(e)
                        schedulePlaylistRetry(head, e)
                        break
                    }
                if (result) {
                    completedPlaylist++
                    idx++
                } else {
                    break
                }
            }
        }

        store.pruneCompletedLibraryOutbox(now() - COMPLETED_RETENTION_MS)
        store.pruneCompletedPlaylistOutbox(now() - COMPLETED_RETENTION_MS)

        return buildResult(
            accountId = accountId,
            completedLibrary = completedLibrary,
            completedPlaylist = completedPlaylist,
            failedCount = failedCount,
            lastError = lastError,
            capabilities = capabilities,
        )
    }

    private suspend fun buildResult(
        accountId: String,
        completedLibrary: Int,
        completedPlaylist: Int,
        failedCount: Int,
        rateLimitedUntilMs: Long = 0L,
        sessionExpired: Boolean = false,
        lastError: String? = null,
        capabilities: SpotifyWriteCapabilities,
    ): SpotifyOutboxDrainResult =
        SpotifyOutboxDrainResult(
            completedLibrary = completedLibrary,
            completedPlaylist = completedPlaylist,
            remainingPending = countPending(accountId),
            blockedCount = countBlocked(accountId),
            failedCount = failedCount,
            rateLimitedUntilMs = rateLimitedUntilMs,
            sessionExpired = sessionExpired,
            lastError = lastError,
            capabilities = capabilities,
        )

    private data class RemotePlaylistSnapshot(
        val playlistId: String,
        var snapshotId: String?,
        val items: MutableList<Spotify.PlaylistItemRef>,
    )

    private data class AddBatchOutcome(
        val completedCount: Int,
        val failedCount: Int,
        val canAdvanceQueue: Boolean,
        val lastError: String? = null,
    )

    private suspend fun processPlaylistAddBatch(
        accountId: String,
        localPlaylistId: String,
        batch: List<SpotifyPlaylistOutbox>,
    ): AddBatchOutcome {
        val link = store.playlistLinkByLocalId(accountId, localPlaylistId)
        val remotePlaylistId = batch.firstNotNullOfOrNull { it.spotifyPlaylistId } ?: link?.spotifyPlaylistId
        if (remotePlaylistId.isNullOrBlank() || (link != null && !link.writable)) {
            Timber.w("Spotify playlist ADD blocked: playlist missing link or read-only")
            batch.forEach { markPlaylistEditBlocked(it) }
            return AddBatchOutcome(
                completedCount = 0,
                failedCount = 0,
                canAdvanceQueue = false,
                lastError = if (link != null && !link.writable) "playlist_read_only" else "playlist_unlinked",
            )
        }

        val uris = mutableListOf<String>()
        val resolvedEdits = mutableListOf<SpotifyPlaylistOutbox>()
        val unmatchedEdits = mutableListOf<SpotifyPlaylistOutbox>()
        var hitRateLimit: SpotifyRateLimitedException? = null
        var transientFailure: Throwable? = null
        var failedRow: SpotifyPlaylistOutbox? = null

        for (row in batch) {
            val fresh = store.playlistOutboxById(row.id) ?: continue
            if (fresh.completedAt != null || fresh.blocked) continue
            val songId = fresh.songId
            if (songId.isNullOrBlank()) {
                unmatchedEdits += fresh
                continue
            }
            val remoteTrackId =
                try {
                    resolveSpotifyTrackId(accountId, songId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SpotifyRateLimitedException) {
                    hitRateLimit = e
                    break
                } catch (e: Exception) {
                    if ((e as? Spotify.SpotifyException)?.statusCode == 401) throw e
                    transientFailure = e
                    failedRow = fresh
                    break
                }
            if (remoteTrackId != null) {
                uris += "spotify:track:$remoteTrackId"
                resolvedEdits += fresh
            } else {
                Timber.w("Spotify playlist ADD blocked: track could not be matched cleanly on Spotify")
                unmatchedEdits += fresh
            }
        }

        var updatedSnapshot: String? = null
        if (uris.isNotEmpty()) {
            authenticatedCall {
                updatedSnapshot = transport.addTracksToPlaylist(remotePlaylistId, uris).getOrThrow()
            }
        }

        if (resolvedEdits.isNotEmpty() || unmatchedEdits.isNotEmpty()) {
            val ts = now()
            store.withTransaction {
                for (edit in resolvedEdits) {
                    val latest = playlistOutboxById(edit.id) ?: continue
                    if (latest.revision == edit.revision) {
                        updatePlaylistOutbox(latest.copy(completedAt = ts, nextAttemptAt = null, blocked = false))
                    }
                }
                for (edit in unmatchedEdits) {
                    val latest = playlistOutboxById(edit.id) ?: continue
                    if (latest.revision == edit.revision) {
                        updatePlaylistOutbox(latest.copy(blocked = true, nextAttemptAt = null))
                    }
                }
                if (!updatedSnapshot.isNullOrBlank() && link != null) {
                    upsertPlaylistLink(link.copy(snapshotId = updatedSnapshot, updatedAt = ts))
                }
            }
        }

        if (hitRateLimit != null) throw hitRateLimit
        if (transientFailure != null && failedRow != null) {
            schedulePlaylistRetry(failedRow, transientFailure)
            return AddBatchOutcome(
                completedCount = resolvedEdits.size,
                failedCount = 1,
                canAdvanceQueue = false,
                lastError = describeError(transientFailure),
            )
        }
        return AddBatchOutcome(
            completedCount = resolvedEdits.size,
            failedCount = 0,
            canAdvanceQueue = true,
            lastError = if (unmatchedEdits.isNotEmpty()) "unmatched_outbound_track" else null,
        )
    }

    private suspend fun processPlaylistEdit(
        accountId: String,
        localPlaylistId: String,
        edit: SpotifyPlaylistOutbox,
        cachedSnapshot: RemotePlaylistSnapshot?,
        onSnapshotUpdated: (RemotePlaylistSnapshot?) -> Unit,
    ): Boolean {
        val current = store.playlistOutboxById(edit.id) ?: return true
        if (current.completedAt != null || current.blocked) return true

        if (current.action == SpotifyPlaylistOutbox.ACTION_CREATE) {
            val targetName =
                current.value?.takeIf { it.isNotBlank() }
                    ?: store.getPlaylistById(localPlaylistId)?.playlist?.name
                    ?: "vibra"
            val marker = current.attempt ?: "vibra-create:${UUID.randomUUID()}"
            if (current.attempt == null) {
                store.withTransaction {
                    val fresh = playlistOutboxById(current.id) ?: return@withTransaction
                    if (fresh.completedAt == null && fresh.attempt == null) {
                        updatePlaylistOutbox(fresh.copy(attempt = marker))
                    }
                }
            } else {
                var foundExistingId: String? = null
                authenticatedCall {
                    val page = transport.myPlaylists(limit = 50, offset = 0).getOrThrow()
                    foundExistingId = page.items.firstOrNull { it.description?.contains(marker) == true }?.id
                }
                if (foundExistingId != null) {
                    bindCreatedPlaylist(accountId, localPlaylistId, current, foundExistingId!!)
                    return true
                }
            }

            var createdId: String? = null
            var createdSnapshot: String? = null
            authenticatedCall {
                val created = transport.createPlaylist(name = targetName, description = marker, isPublic = false).getOrThrow()
                createdId = created.id
                createdSnapshot = created.snapshotId
            }
            val remoteId = requireNotNull(createdId)
            bindCreatedPlaylist(accountId, localPlaylistId, current, remoteId, createdSnapshot)
            return true
        }

        val link = store.playlistLinkByLocalId(accountId, localPlaylistId)
        val remotePlaylistId = current.spotifyPlaylistId ?: link?.spotifyPlaylistId
        if (remotePlaylistId.isNullOrBlank()) {
            markPlaylistEditBlocked(current)
            return false
        }

        when (current.action) {
            SpotifyPlaylistOutbox.ACTION_UNFOLLOW,
            SpotifyPlaylistOutbox.ACTION_DELETE,
            -> {
                authenticatedCall {
                    transport.unfollowPlaylist(remotePlaylistId).getOrThrow()
                }
                store.withTransaction {
                    val latest = playlistOutboxById(current.id)
                    if (latest?.revision == current.revision) {
                        updatePlaylistOutbox(latest.copy(completedAt = now(), nextAttemptAt = null, blocked = false))
                    }
                    deletePlaylistLink(accountId, remotePlaylistId)
                    deleteRemoteStatesInScope(accountId, SpotifyRemoteState.KIND_PLAYLIST_ITEM, remotePlaylistId)
                }
                onSnapshotUpdated(null)
                return true
            }

            SpotifyPlaylistOutbox.ACTION_RENAME -> {
                if (link != null && !link.writable) {
                    markPlaylistEditBlocked(current)
                    return false
                }
                val newName = current.value.orEmpty()
                if (newName.isNotBlank()) {
                    authenticatedCall {
                        transport.renamePlaylist(remotePlaylistId, newName).getOrThrow()
                    }
                }
                completePlaylistEdit(current)
                return true
            }

            SpotifyPlaylistOutbox.ACTION_REMOVE -> {
                if (link != null && !link.writable) {
                    markPlaylistEditBlocked(current)
                    return false
                }
                // Resolve target Spotify identity BEFORE fetching snapshot so unresolvable songs are blocked, not silently dropped.
                val hasExplicitUid = !current.remoteUid.isNullOrBlank()
                val resolvedTrackId =
                    if (!hasExplicitUid) {
                        current.songId?.let { resolveSpotifyTrackId(accountId, it) }
                    } else {
                        current.songId?.let { runCatching { resolveSpotifyTrackId(accountId, it) }.getOrNull() }
                    }
                if (!hasExplicitUid && resolvedTrackId == null) {
                    Timber.w("Spotify playlist REMOVE blocked: track could not be mapped to Spotify URI")
                    markPlaylistEditBlocked(current)
                    return false
                }

                var snapshot =
                    cachedSnapshot?.takeIf { it.playlistId == remotePlaylistId }
                        ?: fetchRemoteSnapshot(remotePlaylistId).also(onSnapshotUpdated)

                for (snapshotAttempt in 0..1) {
                    val targetRef = resolveRemoveTarget(current.remoteUid, resolvedTrackId, snapshot)
                    if (targetRef == null) {
                        // Track identity is known and is genuinely absent from Spotify playlist -> idempotent completion.
                        completePlaylistEdit(current)
                        return true
                    }

                    val duplicateCount = snapshot.items.count { it.uri == targetRef.uri }
                    val usesGqlUidRemoval = SpotifyHashProvider.hasVerifiedHash("removeFromPlaylist") && targetRef.uid.isNotBlank()
                    var newSnapshotId: String? = null
                    val removeError =
                        runCatching {
                            authenticatedCall {
                                newSnapshotId =
                                    transport.removeTracksFromPlaylist(remotePlaylistId, listOf(targetRef), snapshot.snapshotId).getOrThrow()
                            }
                        }.exceptionOrNull()

                    if (removeError is CancellationException) throw removeError
                    val status = (removeError as? Spotify.SpotifyException)?.statusCode
                    if ((status == 400 || status == 409) && snapshotAttempt == 0) {
                        // Stale snapshot_id conflict: refresh snapshot once and retry cleanly.
                        Timber.w("Spotify playlist REMOVE got %d (possible stale snapshot_id); refreshing snapshot", status)
                        snapshot = fetchRemoteSnapshot(remotePlaylistId).also(onSnapshotUpdated)
                        continue
                    }
                    if (removeError != null) throw removeError

                    if (usesGqlUidRemoval) {
                        snapshot.items.remove(targetRef)
                        if (!newSnapshotId.isNullOrBlank()) snapshot.snapshotId = newSnapshotId
                    } else {
                        // REST DELETE removes all occurrences of the URI; if duplicates existed, re-add surviving copies.
                        snapshot.items.removeAll { it.uri == targetRef.uri }
                        if (duplicateCount > 1) {
                            val survivingCopies = List(duplicateCount - 1) { targetRef.uri }
                            authenticatedCall {
                                newSnapshotId = transport.addTracksToPlaylist(remotePlaylistId, survivingCopies).getOrThrow()
                            }
                        }
                        onSnapshotUpdated(null) // Force fresh snapshot before any subsequent REMOVE/MOVE.
                    }
                    if (!newSnapshotId.isNullOrBlank() && link != null) {
                        store.upsertPlaylistLink(link.copy(snapshotId = newSnapshotId, updatedAt = now()))
                    }
                    completePlaylistEdit(current)
                    return true
                }
                return false
            }

            SpotifyPlaylistOutbox.ACTION_MOVE -> {
                if (link != null && !link.writable) {
                    markPlaylistEditBlocked(current)
                    return false
                }
                val hasExplicitUid = !current.remoteUid.isNullOrBlank()
                val remoteTrackId = current.songId?.let { resolveSpotifyTrackId(accountId, it) }
                if (!hasExplicitUid && remoteTrackId == null) {
                    Timber.w("Spotify playlist MOVE blocked: source track could not be mapped to Spotify URI")
                    markPlaylistEditBlocked(current)
                    return false
                }
                val anchorSongId =
                    current.value
                        ?.removePrefix(MOVE_AFTER_PREFIX)
                        ?.removePrefix(MOVE_BEFORE_PREFIX)
                        ?.takeIf { it.isNotBlank() }
                val anchorUri =
                    anchorSongId?.let { resolveSpotifyTrackId(accountId, it) }?.let { "spotify:track:$it" }

                var snapshot =
                    cachedSnapshot?.takeIf { it.playlistId == remotePlaylistId }
                        ?: fetchRemoteSnapshot(remotePlaylistId).also(onSnapshotUpdated)

                for (snapshotAttempt in 0..1) {
                    val sourceIdx =
                        when {
                            !current.remoteUid.isNullOrBlank() -> snapshot.items.indexOfFirst { it.uid == current.remoteUid }
                            remoteTrackId != null -> snapshot.items.indexOfFirst { it.uri == "spotify:track:$remoteTrackId" }
                            else -> -1
                        }
                    val move =
                        computeSpotifyMove(
                            items = snapshot.items,
                            sourceIndex = sourceIdx,
                            anchorSpec = current.value,
                            anchorUri = anchorUri,
                            toEnd = current.toEnd,
                        )
                    if (move == null) {
                        completePlaylistEdit(current)
                        return true
                    }

                    val source = snapshot.items[move.sourceIndex]
                    var newSnapshotId: String? = null
                    val moveError =
                        runCatching {
                            authenticatedCall {
                                newSnapshotId =
                                    transport.moveItemsInPlaylist(
                                        playlistId = remotePlaylistId,
                                        uids = listOfNotNull(source.uid.ifBlank { null }),
                                        beforeUid = move.beforeUid,
                                        rangeStart = move.sourceIndex,
                                        insertBefore = move.insertBefore,
                                        snapshotId = snapshot.snapshotId,
                                    ).getOrThrow()
                            }
                        }.exceptionOrNull()

                    if (moveError is CancellationException) throw moveError
                    val status = (moveError as? Spotify.SpotifyException)?.statusCode
                    if ((status == 400 || status == 409) && snapshotAttempt == 0) {
                        Timber.w("Spotify playlist MOVE got %d (possible stale snapshot_id); refreshing snapshot", status)
                        snapshot = fetchRemoteSnapshot(remotePlaylistId).also(onSnapshotUpdated)
                        continue
                    }
                    if (moveError != null) throw moveError

                    snapshot.items.removeAt(move.sourceIndex)
                    val adjustedIdx =
                        (if (move.insertBefore > move.sourceIndex) move.insertBefore - 1 else move.insertBefore)
                            .coerceIn(0, snapshot.items.size)
                    snapshot.items.add(adjustedIdx, source)
                    if (!newSnapshotId.isNullOrBlank()) {
                        snapshot.snapshotId = newSnapshotId
                        if (link != null) {
                            store.upsertPlaylistLink(link.copy(snapshotId = newSnapshotId, updatedAt = now()))
                        }
                    }
                    completePlaylistEdit(current)
                    return true
                }
                return false
            }

            else -> {
                markPlaylistEditBlocked(current)
                return false
            }
        }
    }

    private suspend fun markPlaylistLinkReadOnlyIfNeeded(
        accountId: String,
        localPlaylistId: String,
    ) {
        val link = store.playlistLinkByLocalId(accountId, localPlaylistId) ?: return
        if (link.writable) {
            store.upsertPlaylistLink(link.copy(writable = false, updatedAt = now()))
        }
    }

    private suspend fun bindCreatedPlaylist(
        accountId: String,
        localPlaylistId: String,
        edit: SpotifyPlaylistOutbox,
        remotePlaylistId: String,
        snapshotId: String? = null,
    ) {
        val ts = now()
        store.withTransaction {
            upsertPlaylistLink(
                SpotifyPlaylistLink(
                    accountId = accountId,
                    spotifyPlaylistId = remotePlaylistId,
                    localPlaylistId = localPlaylistId,
                    ownerId = accountId,
                    writable = true,
                    snapshotId = snapshotId,
                    lastSyncedTrackCount = 0,
                    lastSeenSyncId = 0L,
                    unlinkedByUser = false,
                    updatedAt = ts,
                ),
            )
            pendingPlaylistOutboxForPlaylist(accountId, localPlaylistId).forEach { pending ->
                if (pending.id == edit.id) {
                    updatePlaylistOutbox(
                        pending.copy(
                            spotifyPlaylistId = remotePlaylistId,
                            completedAt = ts,
                            attempt = null,
                            nextAttemptAt = null,
                            blocked = false,
                        ),
                    )
                } else if (pending.spotifyPlaylistId == null) {
                    updatePlaylistOutbox(pending.copy(spotifyPlaylistId = remotePlaylistId))
                }
            }
        }
    }

    private suspend fun fetchRemoteSnapshot(playlistId: String): RemotePlaylistSnapshot {
        var metaSnapshot: String? = null
        authenticatedCall {
            metaSnapshot = transport.playlist(playlistId).getOrNull()?.snapshotId
        }
        val refs = mutableListOf<Spotify.PlaylistItemRef>()
        var offset = 0
        val limit = 100
        while (true) {
            var pageItems: List<Spotify.PlaylistItemRef> = emptyList()
            var step = 0
            var total = 0
            authenticatedCall {
                val page = transport.playlistTracks(playlistId, limit = limit, offset = offset).getOrThrow()
                step = page.rawCount.coerceAtLeast(page.items.size)
                total = page.total
                pageItems =
                    page.items.mapNotNull { item ->
                        val track = item.track ?: return@mapNotNull null
                        if (track.isLocal || track.id.isBlank()) return@mapNotNull null
                        Spotify.PlaylistItemRef(uri = "spotify:track:${track.id}", uid = item.uid.orEmpty())
                    }
            }
            if (step <= 0) break
            refs += pageItems
            offset += step
            if (total > 0 && offset >= total) break
        }
        return RemotePlaylistSnapshot(playlistId = playlistId, snapshotId = metaSnapshot, items = refs)
    }

    private fun resolveRemoveTarget(
        remoteUid: String?,
        resolvedTrackId: String?,
        snapshot: RemotePlaylistSnapshot,
    ): Spotify.PlaylistItemRef? {
        if (!remoteUid.isNullOrBlank()) {
            snapshot.items.firstOrNull { it.uid == remoteUid }?.let { return it }
        }
        if (resolvedTrackId.isNullOrBlank()) return null
        return snapshot.items.firstOrNull { it.uri == "spotify:track:$resolvedTrackId" }
    }

    private suspend fun resolveRemoteIdForLibraryRow(
        accountId: String,
        row: SpotifyLibraryOutbox,
    ): String? =
        when (row.kind) {
            SpotifyRemoteState.KIND_LIKED_TRACK -> resolveSpotifyTrackId(accountId, row.localId)
            SpotifyRemoteState.KIND_ALBUM -> resolveSpotifyAlbumId(accountId, row.localId)
            SpotifyRemoteState.KIND_ARTIST -> resolveSpotifyArtistId(accountId, row.localId)
            else -> null
        }

    private suspend fun resolveSpotifyTrackId(accountId: String, localSongId: String): String? {
        store.remoteStateByLocalId(accountId, SpotifyRemoteState.KIND_LIKED_TRACK, localSongId)?.remoteId?.let { return it }
        store.remoteStateByLocalId(accountId, SpotifyRemoteState.KIND_PLAYLIST_ITEM, localSongId)?.remoteId?.let { return it }
        store.matchByLocal(SpotifyMatchCache.KIND_TRACK, localSongId)?.sourceId?.let { return it }
        val song = store.getSongLookupInfo(localSongId) ?: return null
        val primaryArtist = song.artists.firstOrNull().orEmpty()
        val query = listOf(primaryArtist, song.title).filter { it.isNotBlank() }.joinToString(" ")
        if (query.isBlank()) return null

        var matchedId: String? = null
        var matchedScore = 0.0
        if (searchPacingMs > 0L) delay(searchPacingMs)
        authenticatedCall {
            val result = transport.search(query = query, types = listOf("track"), limit = 10).getOrThrow()
            val match =
                SpotifyLibraryFusion.findSpotifyTrackMatch(
                    localTitle = song.title,
                    localArtist = song.artists.joinToString(" "),
                    localDurationSec = song.durationSec,
                    candidates = result.tracks?.items.orEmpty(),
                    localArtists = song.artists,
                    localAlbum = song.albumTitle,
                )
            matchedId = match?.id
            matchedScore = match?.confidence ?: 0.0
        }
        if (matchedId != null) {
            store.upsertMatch(
                SpotifyMatchCache(
                    sourceKind = SpotifyMatchCache.KIND_TRACK,
                    sourceId = matchedId!!,
                    localId = localSongId,
                    confidence = matchedScore,
                    unmatchedUntil = 0L,
                    updatedAt = now(),
                ),
            )
        }
        return matchedId
    }

    private suspend fun resolveSpotifyAlbumId(accountId: String, localAlbumId: String): String? {
        store.remoteStateByLocalId(accountId, SpotifyRemoteState.KIND_ALBUM, localAlbumId)?.remoteId?.let { return it }
        store.matchByLocal(SpotifyMatchCache.KIND_ALBUM, localAlbumId)?.sourceId?.let { return it }
        val album = store.albumLookupInfo(localAlbumId) ?: return null
        val query = listOf(album.primaryArtist, album.title).filter { it.isNotBlank() }.joinToString(" ")
        if (query.isBlank()) return null

        var matchedId: String? = null
        var matchedScore = 0.0
        authenticatedCall {
            val result = transport.search(query = query, types = listOf("album"), limit = 10).getOrThrow()
            val match =
                SpotifyLibraryFusion.findSpotifyAlbumMatch(
                    localTitle = album.title,
                    localArtist = album.primaryArtist,
                    localYear = album.year,
                    candidates = result.albums?.items.orEmpty(),
                )
            matchedId = match?.id
            matchedScore = match?.confidence ?: 0.0
        }
        if (matchedId != null) {
            store.upsertMatch(
                SpotifyMatchCache(
                    sourceKind = SpotifyMatchCache.KIND_ALBUM,
                    sourceId = matchedId!!,
                    localId = localAlbumId,
                    confidence = matchedScore,
                    unmatchedUntil = 0L,
                    updatedAt = now(),
                ),
            )
        }
        return matchedId
    }

    private suspend fun resolveSpotifyArtistId(accountId: String, localArtistId: String): String? {
        store.remoteStateByLocalId(accountId, SpotifyRemoteState.KIND_ARTIST, localArtistId)?.remoteId?.let { return it }
        store.matchByLocal(SpotifyMatchCache.KIND_ARTIST, localArtistId)?.sourceId?.let { return it }
        val name = store.artistName(localArtistId)?.takeIf { it.isNotBlank() } ?: return null

        var matchedId: String? = null
        var matchedScore = 0.0
        authenticatedCall {
            val result = transport.search(query = name, types = listOf("artist"), limit = 10).getOrThrow()
            val match =
                SpotifyLibraryFusion.findSpotifyArtistMatch(
                    localName = name,
                    candidates = result.artists?.items.orEmpty(),
                )
            matchedId = match?.id
            matchedScore = match?.confidence ?: 0.0
        }
        if (matchedId != null) {
            store.upsertMatch(
                SpotifyMatchCache(
                    sourceKind = SpotifyMatchCache.KIND_ARTIST,
                    sourceId = matchedId!!,
                    localId = localArtistId,
                    confidence = matchedScore,
                    unmatchedUntil = 0L,
                    updatedAt = now(),
                ),
            )
        }
        return matchedId
    }

    private suspend fun completePlaylistEdit(edit: SpotifyPlaylistOutbox) {
        val ts = now()
        store.withTransaction {
            val latest = playlistOutboxById(edit.id) ?: return@withTransaction
            if (latest.revision == edit.revision) {
                updatePlaylistOutbox(latest.copy(completedAt = ts, nextAttemptAt = null, blocked = false))
            }
        }
    }

    private suspend fun markLibraryRowBlocked(row: SpotifyLibraryOutbox) {
        store.withTransaction {
            val latest = libraryOutboxRow(row.accountId, row.kind, row.localId)
            if (latest?.revision == row.revision) {
                upsertLibraryOutbox(latest.copy(blocked = true, nextAttemptAt = null))
            }
        }
    }

    private suspend fun markPlaylistEditBlocked(edit: SpotifyPlaylistOutbox) {
        store.withTransaction {
            val latest = playlistOutboxById(edit.id) ?: return@withTransaction
            if (latest.revision == edit.revision) {
                updatePlaylistOutbox(latest.copy(blocked = true, nextAttemptAt = null))
            }
        }
    }

    private suspend fun scheduleLibraryRetry(row: SpotifyLibraryOutbox, error: Throwable) {
        val retryable = error.isRetryableSpotifyError() && row.attemptCount < MAX_ATTEMPTS
        val nextCount = row.attemptCount + 1
        val backoff = computeBackoffMs(nextCount)
        Timber.w("Spotify library outbox failed (%s, retryable=%s, attempt=%d)", error.javaClass.simpleName, retryable, nextCount)
        store.withTransaction {
            val latest = libraryOutboxRow(row.accountId, row.kind, row.localId)
            if (latest?.revision == row.revision) {
                upsertLibraryOutbox(
                    latest.copy(
                        attemptCount = nextCount,
                        nextAttemptAt = if (retryable) now() + backoff else null,
                        blocked = !retryable,
                    ),
                )
            }
        }
    }

    private suspend fun schedulePlaylistRetry(edit: SpotifyPlaylistOutbox, error: Throwable) {
        val retryable = error.isRetryableSpotifyError() && edit.attemptCount < MAX_ATTEMPTS
        val nextCount = edit.attemptCount + 1
        val backoff = computeBackoffMs(nextCount)
        Timber.w("Spotify playlist outbox failed (%s, retryable=%s, attempt=%d)", error.javaClass.simpleName, retryable, nextCount)
        store.withTransaction {
            val latest = playlistOutboxById(edit.id) ?: return@withTransaction
            if (latest.revision == edit.revision) {
                updatePlaylistOutbox(
                    latest.copy(
                        attemptCount = nextCount,
                        nextAttemptAt = if (retryable) now() + backoff else null,
                        blocked = !retryable,
                    ),
                )
            }
        }
    }

    private suspend fun countPending(accountId: String): Int =
        store.pendingLibraryOutbox(accountId).size + store.pendingPlaylistOutbox(accountId).size

    private suspend fun countBlocked(accountId: String): Int =
        store.countBlockedLibraryOutbox(accountId) + store.countBlockedPlaylistOutbox(accountId)

    private fun describeError(e: Throwable): String =
        when (e) {
            is Spotify.SpotifyException -> "http_${e.statusCode}"
            is SpotifyRateLimitedException -> "rate_limited_${e.retryAfterSeconds}s"
            else -> e.javaClass.simpleName
        }

    companion object {
        const val PROPAGATION_WINDOW_MS = 5 * 60 * 1_000L
        private const val COMPLETED_RETENTION_MS = 24 * 60 * 60 * 1_000L
        private const val MAX_ATTEMPTS = 6
        private const val MAX_RESOLVE_BATCH = 15
        private const val DEFAULT_SEARCH_PACING_MS = 150L

        internal fun toSpotifyUri(kind: String, remoteId: String): String =
            when (kind) {
                SpotifyRemoteState.KIND_LIKED_TRACK -> "spotify:track:$remoteId"
                SpotifyRemoteState.KIND_ALBUM -> "spotify:album:$remoteId"
                SpotifyRemoteState.KIND_ARTIST -> "spotify:artist:$remoteId"
                else -> "spotify:playlist:$remoteId"
            }

        private fun computeBackoffMs(attempt: Int): Long =
            (30_000L shl (attempt - 1).coerceIn(0, 5)).coerceAtMost(30 * 60 * 1_000L)

        private fun Throwable.isRetryableSpotifyError(): Boolean =
            when (this) {
                is SpotifyRateLimitedException -> true
                is IOException -> true
                is Spotify.SpotifyException -> statusCode == 408 || statusCode == 429 || statusCode in 500..599
                else -> cause?.takeUnless { it === this }?.isRetryableSpotifyError() ?: false
            }
    }
}
