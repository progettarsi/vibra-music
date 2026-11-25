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
import kotlinx.coroutines.flow.first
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
    val rateLimitedUntilMs: Long = 0L,
    val sessionExpired: Boolean = false,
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
 * - Batched library writes (up to 40 URIs/call) & batched consecutive playlist `ACTION_ADD` writes (up to 100 URIs/call).
 * - Fresh `snapshot_id` propagation across playlist mutations and accurate anchor-based `ACTION_MOVE`.
 */
class SpotifyOutboxDrainer(
    private val database: MusicDatabase,
    private val transport: SpotifyTransport,
    private val authenticatedCall: suspend (suspend () -> Unit) -> Unit = { it() },
    private val now: () -> Long = System::currentTimeMillis,
    private val searchPacingMs: Long = DEFAULT_SEARCH_PACING_MS,
) {
    private val dao get() = database.spotifySync

    suspend fun drain(accountId: String): SpotifyOutboxDrainResult {
        var completedLibrary = 0
        var completedPlaylist = 0
        var capabilities = SpotifyWriteCapabilities()

        // 1. Drain unordered library outbox (likes, albums, artists) in small chunks so partial progress commits before any 429.
        val pendingLibrary = dao.pendingLibraryOutbox(accountId).filter { (it.nextAttemptAt ?: 0L) <= now() }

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
                        scheduleLibraryRetry(row, e)
                        continue
                    }

                if (remoteId == null) {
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
                        return SpotifyOutboxDrainResult(
                            completedLibrary = completedLibrary,
                            completedPlaylist = completedPlaylist,
                            remainingPending = countPending(accountId),
                            rateLimitedUntilMs = now() + failure.retryAfterSeconds * 1000L,
                            capabilities = capabilities,
                        )
                    }
                    if ((failure as? Spotify.SpotifyException)?.statusCode == 401) {
                        return SpotifyOutboxDrainResult(
                            completedLibrary = completedLibrary,
                            completedPlaylist = completedPlaylist,
                            remainingPending = countPending(accountId),
                            sessionExpired = true,
                            capabilities = capabilities,
                        )
                    }
                    if ((failure as? Spotify.SpotifyException)?.statusCode == 403) {
                        capabilities = capabilities.copy(libraryWrite = false)
                        chunk.forEach { (row, _) -> markLibraryRowBlocked(row) }
                        continue
                    }

                    if (failure == null) {
                        val completedTime = now()
                        database.withTransaction {
                            for ((row, uri) in chunk) {
                                val latest = dao.libraryOutboxRow(row.accountId, row.kind, row.localId)
                                if (latest?.revision == row.revision) {
                                    val remoteId = uri.substringAfterLast(":")
                                    dao.upsertLibraryOutbox(
                                        latest.copy(
                                            remoteId = remoteId,
                                            completedAt = completedTime,
                                            nextAttemptAt = null,
                                            blocked = false,
                                        ),
                                    )
                                    if (latest.desired) {
                                        dao.upsertRemoteState(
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
                                        dao.deleteRemoteState(accountId, latest.kind, "", remoteId)
                                    }
                                    completedLibrary++
                                }
                            }
                        }
                    } else {
                        chunk.forEach { (row, _) -> scheduleLibraryRetry(row, failure) }
                    }
                }
            }

            if (hitSessionExpired) {
                return SpotifyOutboxDrainResult(
                    completedLibrary = completedLibrary,
                    completedPlaylist = completedPlaylist,
                    remainingPending = countPending(accountId),
                    sessionExpired = true,
                    capabilities = capabilities,
                )
            }
            if (hitRateLimit != null) {
                return SpotifyOutboxDrainResult(
                    completedLibrary = completedLibrary,
                    completedPlaylist = completedPlaylist,
                    remainingPending = countPending(accountId),
                    rateLimitedUntilMs = now() + hitRateLimit.retryAfterSeconds * 1000L,
                    capabilities = capabilities,
                )
            }
        }

        // 2. Drain strictly ordered FIFO playlist outbox per playlist (batching consecutive ADDs up to 100 URIs).
        val allPlaylistEdits = dao.pendingPlaylistOutbox(accountId)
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
                    val batchOk =
                        try {
                            val newSnapshot = processPlaylistAddBatch(accountId, localPlaylistId, addRun)
                            // Invalidate cached item list since newly added tracks don't yet have GQL uids; keep fresh snapshotId.
                            cachedRemoteSnapshot =
                                if (newSnapshot != null) null else null
                            completedPlaylist += addRun.size
                            true
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: SpotifyRateLimitedException) {
                            return SpotifyOutboxDrainResult(
                                completedLibrary = completedLibrary,
                                completedPlaylist = completedPlaylist,
                                remainingPending = countPending(accountId),
                                rateLimitedUntilMs = now() + e.retryAfterSeconds * 1000L,
                                capabilities = capabilities,
                            )
                        } catch (e: Exception) {
                            val status = (e as? Spotify.SpotifyException)?.statusCode
                            if (status == 401) {
                                return SpotifyOutboxDrainResult(
                                    completedLibrary = completedLibrary,
                                    completedPlaylist = completedPlaylist,
                                    remainingPending = countPending(accountId),
                                    sessionExpired = true,
                                    capabilities = capabilities,
                                )
                            }
                            if (status == 403) {
                                capabilities = capabilities.copy(playlistEdit = false)
                                addRun.forEach { markPlaylistEditBlocked(it) }
                            } else {
                                addRun.forEach { schedulePlaylistRetry(it, e) }
                            }
                            false
                        }
                    if (!batchOk) break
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
                        return SpotifyOutboxDrainResult(
                            completedLibrary = completedLibrary,
                            completedPlaylist = completedPlaylist,
                            remainingPending = countPending(accountId),
                            rateLimitedUntilMs = now() + e.retryAfterSeconds * 1000L,
                            capabilities = capabilities,
                        )
                    } catch (e: Exception) {
                        val status = (e as? Spotify.SpotifyException)?.statusCode
                        if (status == 401) {
                            return SpotifyOutboxDrainResult(
                                completedLibrary = completedLibrary,
                                completedPlaylist = completedPlaylist,
                                remainingPending = countPending(accountId),
                                sessionExpired = true,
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
                            markPlaylistEditBlocked(head)
                            break
                        }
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

        dao.pruneCompletedLibraryOutbox(now() - COMPLETED_RETENTION_MS)
        dao.pruneCompletedPlaylistOutbox(now() - COMPLETED_RETENTION_MS)

        return SpotifyOutboxDrainResult(
            completedLibrary = completedLibrary,
            completedPlaylist = completedPlaylist,
            remainingPending = countPending(accountId),
            capabilities = capabilities,
        )
    }

    private data class RemotePlaylistSnapshot(
        val playlistId: String,
        var snapshotId: String?,
        val items: MutableList<Spotify.PlaylistItemRef>,
    )

    private suspend fun processPlaylistAddBatch(
        accountId: String,
        localPlaylistId: String,
        batch: List<SpotifyPlaylistOutbox>,
    ): String? {
        val link = dao.playlistLinkByLocalId(accountId, localPlaylistId)
        val remotePlaylistId = batch.firstNotNullOfOrNull { it.spotifyPlaylistId } ?: link?.spotifyPlaylistId
        if (remotePlaylistId.isNullOrBlank() || (link != null && !link.writable)) {
            batch.forEach { markPlaylistEditBlocked(it) }
            return null
        }

        val uris = mutableListOf<String>()
        val validEdits = mutableListOf<SpotifyPlaylistOutbox>()
        var hitRateLimit: SpotifyRateLimitedException? = null
        for (row in batch) {
            val fresh = dao.playlistOutboxById(row.id) ?: continue
            if (fresh.completedAt != null || fresh.blocked) continue
            val songId = fresh.songId
            if (songId == null) {
                validEdits += fresh
                continue
            }
            val remoteTrackId =
                try {
                    resolveSpotifyTrackId(accountId, songId)
                } catch (e: SpotifyRateLimitedException) {
                    hitRateLimit = e
                    break
                }
            validEdits += fresh
            if (remoteTrackId != null) {
                uris += "spotify:track:$remoteTrackId"
            }
        }

        var updatedSnapshot: String? = null
        if (uris.isNotEmpty()) {
            authenticatedCall {
                updatedSnapshot = transport.addTracksToPlaylist(remotePlaylistId, uris).getOrThrow()
            }
        }

        if (validEdits.isNotEmpty()) {
            val ts = now()
            database.withTransaction {
                for (edit in validEdits) {
                    val latest = dao.playlistOutboxById(edit.id) ?: continue
                    if (latest.revision == edit.revision) {
                        dao.updatePlaylistOutbox(latest.copy(completedAt = ts, nextAttemptAt = null, blocked = false))
                    }
                }
                if (!updatedSnapshot.isNullOrBlank() && link != null) {
                    dao.upsertPlaylistLink(link.copy(snapshotId = updatedSnapshot, updatedAt = ts))
                }
            }
        }
        if (hitRateLimit != null) throw hitRateLimit
        return updatedSnapshot
    }

    private suspend fun processPlaylistEdit(
        accountId: String,
        localPlaylistId: String,
        edit: SpotifyPlaylistOutbox,
        cachedSnapshot: RemotePlaylistSnapshot?,
        onSnapshotUpdated: (RemotePlaylistSnapshot?) -> Unit,
    ): Boolean {
        val current = dao.playlistOutboxById(edit.id) ?: return true
        if (current.completedAt != null || current.blocked) return true

        if (current.action == SpotifyPlaylistOutbox.ACTION_CREATE) {
            val targetName =
                current.value?.takeIf { it.isNotBlank() }
                    ?: database.getPlaylistById(localPlaylistId)?.playlist?.name
                    ?: "vibra"
            val marker = current.attempt ?: "vibra-create:${UUID.randomUUID()}"
            if (current.attempt == null) {
                database.withTransaction {
                    val fresh = dao.playlistOutboxById(current.id) ?: return@withTransaction
                    if (fresh.completedAt == null && fresh.attempt == null) {
                        dao.updatePlaylistOutbox(fresh.copy(attempt = marker))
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

        val link = dao.playlistLinkByLocalId(accountId, localPlaylistId)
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
                database.withTransaction {
                    val latest = dao.playlistOutboxById(current.id)
                    if (latest?.revision == current.revision) {
                        dao.updatePlaylistOutbox(latest.copy(completedAt = now(), nextAttemptAt = null, blocked = false))
                    }
                    dao.deletePlaylistLink(accountId, remotePlaylistId)
                    dao.deleteRemoteStatesInScope(accountId, SpotifyRemoteState.KIND_PLAYLIST_ITEM, remotePlaylistId)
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
                val snapshot =
                    cachedSnapshot?.takeIf { it.playlistId == remotePlaylistId }
                        ?: fetchRemoteSnapshot(remotePlaylistId).also(onSnapshotUpdated)
                val targetRef = resolveRemoveTarget(accountId, current, snapshot)
                if (targetRef != null) {
                    val duplicateCount = snapshot.items.count { it.uri == targetRef.uri }
                    val usesGqlUidRemoval = SpotifyHashProvider.hasVerifiedHash("removeFromPlaylist") && targetRef.uid.isNotBlank()
                    var newSnapshotId: String? = null
                    authenticatedCall {
                        newSnapshotId =
                            transport.removeTracksFromPlaylist(remotePlaylistId, listOf(targetRef), snapshot.snapshotId).getOrThrow()
                    }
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
                        dao.upsertPlaylistLink(link.copy(snapshotId = newSnapshotId, updatedAt = now()))
                    }
                }
                completePlaylistEdit(current)
                return true
            }

            SpotifyPlaylistOutbox.ACTION_MOVE -> {
                if (link != null && !link.writable) {
                    markPlaylistEditBlocked(current)
                    return false
                }
                val snapshot =
                    cachedSnapshot?.takeIf { it.playlistId == remotePlaylistId }
                        ?: fetchRemoteSnapshot(remotePlaylistId).also(onSnapshotUpdated)
                val remoteTrackId = current.songId?.let { resolveSpotifyTrackId(accountId, it) }
                val sourceIdx =
                    when {
                        !current.remoteUid.isNullOrBlank() -> snapshot.items.indexOfFirst { it.uid == current.remoteUid }
                        remoteTrackId != null -> snapshot.items.indexOfFirst { it.uri == "spotify:track:$remoteTrackId" }
                        else -> -1
                    }
                val anchorSongId =
                    current.value
                        ?.removePrefix(MOVE_AFTER_PREFIX)
                        ?.removePrefix(MOVE_BEFORE_PREFIX)
                        ?.takeIf { it.isNotBlank() }
                val anchorUri =
                    anchorSongId?.let { resolveSpotifyTrackId(accountId, it) }?.let { "spotify:track:$it" }
                val move =
                    computeSpotifyMove(
                        items = snapshot.items,
                        sourceIndex = sourceIdx,
                        anchorSpec = current.value,
                        anchorUri = anchorUri,
                        toEnd = current.toEnd,
                    )
                if (move != null) {
                    val source = snapshot.items[move.sourceIndex]
                    var newSnapshotId: String? = null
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
                    snapshot.items.removeAt(move.sourceIndex)
                    val adjustedIdx =
                        (if (move.insertBefore > move.sourceIndex) move.insertBefore - 1 else move.insertBefore)
                            .coerceIn(0, snapshot.items.size)
                    snapshot.items.add(adjustedIdx, source)
                    if (!newSnapshotId.isNullOrBlank()) {
                        snapshot.snapshotId = newSnapshotId
                        if (link != null) {
                            dao.upsertPlaylistLink(link.copy(snapshotId = newSnapshotId, updatedAt = now()))
                        }
                    }
                }
                completePlaylistEdit(current)
                return true
            }

            else -> {
                markPlaylistEditBlocked(current)
                return false
            }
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
        database.withTransaction {
            dao.upsertPlaylistLink(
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
            dao.pendingPlaylistOutboxForPlaylist(accountId, localPlaylistId).forEach { pending ->
                if (pending.id == edit.id) {
                    dao.updatePlaylistOutbox(
                        pending.copy(
                            spotifyPlaylistId = remotePlaylistId,
                            completedAt = ts,
                            attempt = null,
                            nextAttemptAt = null,
                            blocked = false,
                        ),
                    )
                } else if (pending.spotifyPlaylistId == null) {
                    dao.updatePlaylistOutbox(pending.copy(spotifyPlaylistId = remotePlaylistId))
                }
            }
        }
    }

    private suspend fun fetchRemoteSnapshot(playlistId: String): RemotePlaylistSnapshot {
        var metaSnapshot: String? = null
        val refs = mutableListOf<Spotify.PlaylistItemRef>()
        authenticatedCall {
            metaSnapshot = transport.playlist(playlistId).getOrNull()?.snapshotId
            var offset = 0
            val limit = 50
            while (true) {
                val page = transport.playlistTracks(playlistId, limit = limit, offset = offset).getOrThrow()
                val step = page.rawCount.coerceAtLeast(page.items.size)
                if (step <= 0) break
                for (item in page.items) {
                    val track = item.track ?: continue
                    if (track.isLocal || track.id.isBlank()) continue
                    refs += Spotify.PlaylistItemRef(uri = "spotify:track:${track.id}", uid = item.uid.orEmpty())
                }
                offset += step
                if (page.total > 0 && offset >= page.total) break
            }
        }
        return RemotePlaylistSnapshot(playlistId = playlistId, snapshotId = metaSnapshot, items = refs)
    }

    private suspend fun resolveRemoveTarget(
        accountId: String,
        edit: SpotifyPlaylistOutbox,
        snapshot: RemotePlaylistSnapshot,
    ): Spotify.PlaylistItemRef? {
        if (!edit.remoteUid.isNullOrBlank()) {
            snapshot.items.firstOrNull { it.uid == edit.remoteUid }?.let { return it }
        }
        val songId = edit.songId ?: return null
        val remoteTrackId = resolveSpotifyTrackId(accountId, songId) ?: return null
        return snapshot.items.firstOrNull { it.uri == "spotify:track:$remoteTrackId" }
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
        dao.remoteStateByLocalId(accountId, SpotifyRemoteState.KIND_LIKED_TRACK, localSongId)?.remoteId?.let { return it }
        dao.matchByLocal(SpotifyMatchCache.KIND_TRACK, localSongId)?.sourceId?.let { return it }
        val song = database.song(localSongId).first() ?: return null
        val title = song.song.title
        val artist = song.artists.joinToString(" ") { it.name }
        val query = listOf(song.artists.firstOrNull()?.name.orEmpty(), title).filter { it.isNotBlank() }.joinToString(" ")
        if (query.isBlank()) return null

        var matchedId: String? = null
        var matchedScore = 0.0
        if (searchPacingMs > 0L) delay(searchPacingMs)
        authenticatedCall {
            val result = transport.search(query = query, types = listOf("track"), limit = 10).getOrThrow()
            val match =
                SpotifyLibraryFusion.findSpotifyTrackMatch(
                    localTitle = title,
                    localArtist = artist,
                    localDurationSec = song.song.duration.takeIf { it > 0 },
                    candidates = result.tracks?.items.orEmpty(),
                )
            matchedId = match?.id
            matchedScore = match?.confidence ?: 0.0
        }
        if (matchedId != null) {
            dao.upsertMatch(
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
        dao.remoteStateByLocalId(accountId, SpotifyRemoteState.KIND_ALBUM, localAlbumId)?.remoteId?.let { return it }
        dao.matchByLocal(SpotifyMatchCache.KIND_ALBUM, localAlbumId)?.sourceId?.let { return it }
        val albumWithSongs = database.albumWithSongs(localAlbumId).first() ?: return null
        val title = albumWithSongs.album.title
        val artist = albumWithSongs.artists.firstOrNull()?.name.orEmpty()
        val query = listOf(artist, title).filter { it.isNotBlank() }.joinToString(" ")
        if (query.isBlank()) return null

        var matchedId: String? = null
        var matchedScore = 0.0
        authenticatedCall {
            val result = transport.search(query = query, types = listOf("album"), limit = 10).getOrThrow()
            val match =
                SpotifyLibraryFusion.findSpotifyAlbumMatch(
                    localTitle = title,
                    localArtist = artist,
                    localYear = albumWithSongs.album.year,
                    candidates = result.albums?.items.orEmpty(),
                )
            matchedId = match?.id
            matchedScore = match?.confidence ?: 0.0
        }
        if (matchedId != null) {
            dao.upsertMatch(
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
        dao.remoteStateByLocalId(accountId, SpotifyRemoteState.KIND_ARTIST, localArtistId)?.remoteId?.let { return it }
        dao.matchByLocal(SpotifyMatchCache.KIND_ARTIST, localArtistId)?.sourceId?.let { return it }
        val artist = database.artist(localArtistId).first()?.artist ?: return null
        if (artist.name.isBlank()) return null

        var matchedId: String? = null
        var matchedScore = 0.0
        authenticatedCall {
            val result = transport.search(query = artist.name, types = listOf("artist"), limit = 10).getOrThrow()
            val match =
                SpotifyLibraryFusion.findSpotifyArtistMatch(
                    localName = artist.name,
                    candidates = result.artists?.items.orEmpty(),
                )
            matchedId = match?.id
            matchedScore = match?.confidence ?: 0.0
        }
        if (matchedId != null) {
            dao.upsertMatch(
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
        database.withTransaction {
            val latest = dao.playlistOutboxById(edit.id) ?: return@withTransaction
            if (latest.revision == edit.revision) {
                dao.updatePlaylistOutbox(latest.copy(completedAt = ts, nextAttemptAt = null, blocked = false))
            }
        }
    }

    private suspend fun markLibraryRowBlocked(row: SpotifyLibraryOutbox) {
        database.withTransaction {
            val latest = dao.libraryOutboxRow(row.accountId, row.kind, row.localId)
            if (latest?.revision == row.revision) {
                dao.upsertLibraryOutbox(latest.copy(blocked = true, nextAttemptAt = null))
            }
        }
    }

    private suspend fun markPlaylistEditBlocked(edit: SpotifyPlaylistOutbox) {
        database.withTransaction {
            val latest = dao.playlistOutboxById(edit.id) ?: return@withTransaction
            if (latest.revision == edit.revision) {
                dao.updatePlaylistOutbox(latest.copy(blocked = true, nextAttemptAt = null))
            }
        }
    }

    private suspend fun scheduleLibraryRetry(row: SpotifyLibraryOutbox, error: Throwable) {
        val retryable = error.isRetryableSpotifyError() && row.attemptCount < MAX_ATTEMPTS
        val nextCount = row.attemptCount + 1
        val backoff = computeBackoffMs(nextCount)
        Timber.w("Spotify library outbox failed (%s, retryable=%s)", error.javaClass.simpleName, retryable)
        database.withTransaction {
            val latest = dao.libraryOutboxRow(row.accountId, row.kind, row.localId)
            if (latest?.revision == row.revision) {
                dao.upsertLibraryOutbox(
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
        Timber.w("Spotify playlist outbox failed (%s, retryable=%s)", error.javaClass.simpleName, retryable)
        database.withTransaction {
            val latest = dao.playlistOutboxById(edit.id) ?: return@withTransaction
            if (latest.revision == edit.revision) {
                dao.updatePlaylistOutbox(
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
        dao.pendingLibraryOutbox(accountId).size + dao.pendingPlaylistOutbox(accountId).size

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
