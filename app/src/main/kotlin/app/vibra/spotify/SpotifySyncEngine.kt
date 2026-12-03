/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.spotify

import android.util.Log
import app.vibra.spotify.db.SpotifyMatchCache
import app.vibra.spotify.db.SpotifyPlaylistLink
import app.vibra.spotify.db.SpotifyPlaylistOutbox
import app.vibra.spotify.db.SpotifyRemoteState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.ArtistEntity
import moe.rukamori.archivetune.db.entities.PlaylistEntity
import moe.rukamori.archivetune.db.entities.PlaylistSongMap
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.pages.AlbumPage
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.spotify.Spotify
import moe.rukamori.archivetune.spotify.SpotifyMapper
import moe.rukamori.archivetune.spotify.SpotifyPlaybackResolver
import moe.rukamori.archivetune.spotify.SpotifyRateLimitedException
import moe.rukamori.archivetune.spotify.SpotifyTransport
import moe.rukamori.archivetune.spotify.SpotifyWriteCapabilities
import moe.rukamori.archivetune.spotify.models.SpotifyAlbum
import moe.rukamori.archivetune.spotify.models.SpotifyArtist
import moe.rukamori.archivetune.spotify.models.SpotifyPlaylist
import moe.rukamori.archivetune.spotify.models.SpotifyTrack
import timber.log.Timber
import java.security.MessageDigest
import java.time.LocalDateTime
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Callbacks abstracting YouTube resolution & YTM mirroring so [SpotifySyncEngine] stays 100% testable. */
interface SpotifyExternalResolver {
    suspend fun resolveTrack(track: SpotifyTrack): MediaMetadata?
    suspend fun resolveAlbum(album: SpotifyAlbum): AlbumPage?
    suspend fun resolveArtist(artist: SpotifyArtist): ArtistEntity?
}

object DefaultSpotifyExternalResolver : SpotifyExternalResolver {
    override suspend fun resolveTrack(track: SpotifyTrack): MediaMetadata? =
        SpotifyPlaybackResolver.resolveToMetadata(track, minScore = SpotifyLibraryFusion.INBOUND_TRACK_THRESHOLD)

    override suspend fun resolveAlbum(album: SpotifyAlbum): AlbumPage? {
        val artistName = album.artists.firstOrNull()?.name.orEmpty()
        val query = listOf(artistName, album.name).filter { it.isNotBlank() }.joinToString(" ")
        if (query.isBlank()) return null
        val results = YouTube.search(query, YouTube.SearchFilter.FILTER_ALBUM).getOrNull() ?: return null
        val candidates = results.items.filterIsInstance<AlbumItem>().distinctBy { it.browseId }
        val spYear = SpotifyLibraryFusion.parseReleaseYear(album.releaseDate)
        val best =
            candidates
                .map { item ->
                    item to
                        SpotifyMapper.albumMatchScore(
                            titleA = album.name,
                            artistA = artistName,
                            yearA = spYear,
                            titleB = item.title,
                            artistB = item.artists?.firstOrNull()?.name.orEmpty(),
                            yearB = item.year,
                        )
                }.maxByOrNull { it.second }
                ?.takeIf { it.second >= SpotifyLibraryFusion.ALBUM_FUSION_THRESHOLD }
                ?.first
                ?: return null
        return YouTube.album(best.browseId).getOrNull()
    }

    override suspend fun resolveArtist(artist: SpotifyArtist): ArtistEntity? {
        if (artist.name.isBlank()) return null
        val results = YouTube.search(artist.name, YouTube.SearchFilter.FILTER_ARTIST).getOrNull() ?: return null
        val candidates = results.items.filterIsInstance<ArtistItem>().distinctBy { it.id }
        val normTarget = SpotifyMapper.normalizeArtist(artist.name)
        val best =
            candidates.firstOrNull { SpotifyMapper.normalizeArtist(it.title) == normTarget }
                ?: candidates
                    .map { it to SpotifyMapper.artistMatchScore(artist.name, it.title) }
                    .maxByOrNull { it.second }
                    ?.takeIf { it.second >= SpotifyLibraryFusion.ARTIST_FUSION_THRESHOLD }
                    ?.first
                ?: return null
        if (!best.id.startsWith("UC")) return null
        return ArtistEntity(
            id = best.id,
            name = best.title,
            thumbnailUrl = best.thumbnail,
            channelId = best.channelId ?: best.id,
            bookmarkedAt = LocalDateTime.now(),
        )
    }
}

/**
 * Bridge for mirroring confirmed Spotify removals/fusions to YouTube Music via `LibraryActions`.
 * Note: For likes/albums/artists, [SpotifySyncEngine] intentionally leaves the local Room row intact
 * when delegating to [mirrorUnlikeSong] / [mirrorUnsaveAlbum] / [mirrorUnfollowArtist] so `LibraryActions`
 * observes the real state transition and atomically updates Room + enqueues the YTM outbox mutation.
 */
interface YtmMirrorBridge {
    suspend fun isYtmSignedIn(): Boolean = false
    suspend fun mirrorUnlikeSong(songId: String) {}
    suspend fun mirrorUnsaveAlbum(albumId: String) {}
    suspend fun mirrorUnfollowArtist(artistId: String) {}
    suspend fun mirrorAddPlaylistSongs(playlistId: String, songIds: List<String>) {}
    suspend fun mirrorRemovePlaylistEntries(playlistId: String, entryIds: Set<Int>) {}
}

/** Delta fast-path & multi-chunk resumable sweep cursors persisted in DataStore per account (cleared on restore). */
data class SpotifySyncCursors(
    val lastFullLikesSweepAt: Long = 0L,
    val lastLikesTotal: Int = -1,
    val lastLikesHeadDigest: String = "",
    val likedResumeOffset: Int = 0,
    val activeLikesSweepSyncId: Long = 0L,
    val pendingLikesTotal: Int = -1,
    val pendingLikesHeadDigest: String = "",
    val retroactiveFusionDone: Boolean = false,
)

data class SpotifySyncOptions(
    val bilateralEnabled: Boolean = true,
    val mirrorRemovals: Boolean = false,
    val syncPlaylists: Boolean = true,
    val forceFullSweep: Boolean = false,
    val confirmMassRemovals: Boolean = false,
    val includeTopTracks: Boolean = true,
    val timeBudgetMs: Long = DEFAULT_TIME_BUDGET_MS,
) {
    companion object {
        const val DEFAULT_TIME_BUDGET_MS = 5 * 60 * 1_000L
    }
}

data class SpotifySyncProgress(
    val phase: String,
    val processed: Int = 0,
    val total: Int = 0,
    val imported: Int = 0,
    val unmatched: Int = 0,
    val errors: Int = 0,
)

data class SpotifySyncOutcome(
    val complete: Boolean,
    val needsContinuation: Boolean = false,
    val processed: Int = 0,
    val imported: Int = 0,
    val unmatched: Int = 0,
    val errors: Int = 0,
    val remainingPendingOutbound: Int = 0,
    val rateLimitedUntilMs: Long = 0L,
    val sessionExpired: Boolean = false,
    val massRemovalWarning: String? = null,
    val capabilities: SpotifyWriteCapabilities = SpotifyWriteCapabilities(),
    val updatedCursors: SpotifySyncCursors,
)

/**
 * Bilateral, resumable, delta-first Spotify synchronization and smart Spotify <-> YouTube Music
 * fusion engine.
 */
class SpotifySyncEngine(
    private val database: MusicDatabase,
    private val transport: SpotifyTransport,
    private val externalResolver: SpotifyExternalResolver = DefaultSpotifyExternalResolver,
    private val ytmMirror: YtmMirrorBridge = object : YtmMirrorBridge {},
    private val authenticatedCall: suspend (suspend () -> Unit) -> Unit = { it() },
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val dao get() = database.spotifySync
    private val drainer = SpotifyOutboxDrainer(database, transport, authenticatedCall, now)

    suspend fun runSync(
        accountId: String,
        cursors: SpotifySyncCursors,
        options: SpotifySyncOptions,
        onProgress: (SpotifySyncProgress) -> Unit = {},
    ): SpotifySyncOutcome {
        val startedAt = now()
        val syncId = startedAt
        var currentCursors = cursors
        var processed = 0
        var imported = 0
        var unmatched = 0
        var errors = 0
        var capabilities = SpotifyWriteCapabilities()
        var massRemovalWarning: String? = null

        fun budgetExceeded(): Boolean = options.timeBudgetMs > 0 && (now() - startedAt) >= options.timeBudgetMs

        fun report(phase: String, total: Int = 0) {
            onProgress(SpotifySyncProgress(phase, processed, total, imported, unmatched, errors))
        }

        if (options.forceFullSweep) {
            dao.clearNegativeMatchCache()
        }

        // ── Step 1: Drain Outbound Queues First (Drain-Before-Pull) ──────
        if (options.bilateralEnabled) {
            report("pushing")
            val drainResult = drainer.drain(accountId)
            capabilities = drainResult.capabilities
            if (drainResult.sessionExpired) {
                return SpotifySyncOutcome(
                    complete = false,
                    sessionExpired = true,
                    remainingPendingOutbound = drainResult.remainingPending,
                    capabilities = capabilities,
                    updatedCursors = currentCursors,
                )
            }
            if (drainResult.rateLimitedUntilMs > now()) {
                return SpotifySyncOutcome(
                    complete = false,
                    needsContinuation = true,
                    rateLimitedUntilMs = drainResult.rateLimitedUntilMs,
                    remainingPendingOutbound = drainResult.remainingPending,
                    capabilities = capabilities,
                    updatedCursors = currentCursors,
                )
            }
        }

        // ── Step 2: One-time Retroactive Duplicate Playlist Cleanup ──────
        if (!currentCursors.retroactiveFusionDone) {
            val retroOk =
                runCatching { runRetroactivePlaylistFusion(accountId) }
                    .onFailure { if (it is CancellationException) throw it }
                    .isSuccess
            if (retroOk) {
                currentCursors = currentCursors.copy(retroactiveFusionDone = true)
            }
        }

        val ytmSignedIn = runCatching { ytmMirror.isYtmSignedIn() }.getOrDefault(false)
        val protectionSince = startedAt - SpotifyOutboxDrainer.PROPAGATION_WINDOW_MS
        val resolveGate = Semaphore(RESOLVE_CONCURRENCY)
        val trackMatchCache = ConcurrentHashMap<String, SpotifyMatchCache>()
        dao.allMatchesForKind(SpotifyMatchCache.KIND_TRACK).forEach { trackMatchCache[it.sourceId] = it }

        // ── Step 3: Playlists First (so playlists appear in Library immediately, never starved by large Liked Songs)
        if (options.syncPlaylists) {
            report("playlists")
            try {
                val plOutcome =
                    syncPlaylists(
                        accountId = accountId,
                        syncId = syncId,
                        protectionSince = protectionSince,
                        ytmSignedIn = ytmSignedIn,
                        options = options,
                        gate = resolveGate,
                        trackMatchCache = trackMatchCache,
                        budgetExceeded = ::budgetExceeded,
                        onPlaylistProgress = { index, totalPlaylists ->
                            onProgress(
                                SpotifySyncProgress(
                                    phase = "playlists",
                                    processed = index,
                                    total = totalPlaylists,
                                    imported = imported,
                                    unmatched = unmatched,
                                    errors = errors,
                                ),
                            )
                        },
                    )
                processed += plOutcome.processed
                imported += plOutcome.imported
                unmatched += plOutcome.unmatched
                errors += plOutcome.errors
                plOutcome.massRemovalWarning?.let { massRemovalWarning = it }
                Log.i(
                    TAG,
                    "playlists done: processed=${plOutcome.processed} imported=${plOutcome.imported} unmatched=${plOutcome.unmatched} errors=${plOutcome.errors} cont=${plOutcome.needsContinuation}",
                )
                if (plOutcome.needsContinuation) {
                    return continuationOutcome(accountId, processed, imported, unmatched, errors, capabilities, massRemovalWarning, currentCursors)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SpotifyRateLimitedException) {
                Log.w(TAG, "playlists rate-limited (${e.retryAfterSeconds}s)")
                return rateLimitedOutcome(accountId, e, processed, imported, unmatched, errors, capabilities, currentCursors)
            } catch (e: Spotify.SpotifyException) {
                if (e.statusCode == 401) {
                    return sessionExpiredOutcome(accountId, processed, imported, unmatched, errors, capabilities, currentCursors)
                }
                errors++
                Log.w(TAG, "playlists failed (http=${e.statusCode})")
                Timber.w("Spotify playlists sync failed (%s)", e.statusCode)
            } catch (e: Exception) {
                errors++
                Log.w(TAG, "playlists failed (${e.javaClass.simpleName})")
                Timber.w("Spotify playlists sync failed (%s)", e.javaClass.simpleName)
            }
        }

        if (budgetExceeded()) {
            return continuationOutcome(accountId, processed, imported, unmatched, errors, capabilities, massRemovalWarning, currentCursors)
        }

        // ── Step 4: Followed Artists ─────────────────────────────────────
        report("artists")
        try {
            val artistOutcome =
                syncArtists(
                    accountId = accountId,
                    syncId = syncId,
                    protectionSince = protectionSince,
                    ytmSignedIn = ytmSignedIn,
                    options = options,
                    gate = resolveGate,
                )
            processed += artistOutcome.processed
            imported += artistOutcome.imported
            unmatched += artistOutcome.unmatched
            errors += artistOutcome.errors
            artistOutcome.massRemovalWarning?.let { massRemovalWarning = it }
            Log.i(
                TAG,
                "artists done: processed=${artistOutcome.processed} imported=${artistOutcome.imported} unmatched=${artistOutcome.unmatched} errors=${artistOutcome.errors}",
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: SpotifyRateLimitedException) {
            Log.w(TAG, "artists rate-limited (${e.retryAfterSeconds}s)")
            return rateLimitedOutcome(accountId, e, processed, imported, unmatched, errors, capabilities, currentCursors)
        } catch (e: Spotify.SpotifyException) {
            if (e.statusCode == 401) {
                return sessionExpiredOutcome(accountId, processed, imported, unmatched, errors, capabilities, currentCursors)
            }
            errors++
            Log.w(TAG, "artists failed (http=${e.statusCode})")
            Timber.w("Spotify artists sync failed (%s)", e.statusCode)
        } catch (e: Exception) {
            errors++
            Log.w(TAG, "artists failed (${e.javaClass.simpleName})")
            Timber.w("Spotify artists sync failed (%s)", e.javaClass.simpleName)
        }

        if (budgetExceeded()) {
            return continuationOutcome(accountId, processed, imported, unmatched, errors, capabilities, massRemovalWarning, currentCursors)
        }

        // ── Step 5: Saved Albums ─────────────────────────────────────────
        report("albums")
        try {
            val albumOutcome =
                syncAlbums(
                    accountId = accountId,
                    syncId = syncId,
                    protectionSince = protectionSince,
                    ytmSignedIn = ytmSignedIn,
                    options = options,
                    gate = resolveGate,
                )
            processed += albumOutcome.processed
            imported += albumOutcome.imported
            unmatched += albumOutcome.unmatched
            errors += albumOutcome.errors
            albumOutcome.massRemovalWarning?.let { massRemovalWarning = it }
            Log.i(
                TAG,
                "albums done: processed=${albumOutcome.processed} imported=${albumOutcome.imported} unmatched=${albumOutcome.unmatched} errors=${albumOutcome.errors}",
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: SpotifyRateLimitedException) {
            Log.w(TAG, "albums rate-limited (${e.retryAfterSeconds}s)")
            return rateLimitedOutcome(accountId, e, processed, imported, unmatched, errors, capabilities, currentCursors)
        } catch (e: Spotify.SpotifyException) {
            if (e.statusCode == 401) {
                return sessionExpiredOutcome(accountId, processed, imported, unmatched, errors, capabilities, currentCursors)
            }
            errors++
            Log.w(TAG, "albums failed (http=${e.statusCode})")
            Timber.w("Spotify albums sync failed (%s)", e.statusCode)
        } catch (e: Exception) {
            errors++
            Log.w(TAG, "albums failed (${e.javaClass.simpleName})")
            Timber.w("Spotify albums sync failed (%s)", e.javaClass.simpleName)
        }

        if (budgetExceeded()) {
            return continuationOutcome(accountId, processed, imported, unmatched, errors, capabilities, massRemovalWarning, currentCursors)
        }

        // ── Step 6: Liked Songs (Chunked, Resumable, Delta Fast-Path) ────
        report("songs")
        try {
            val likesOutcome =
                syncLikedSongs(
                    accountId = accountId,
                    syncId = syncId,
                    protectionSince = protectionSince,
                    ytmSignedIn = ytmSignedIn,
                    cursors = currentCursors,
                    options = options,
                    gate = resolveGate,
                    trackMatchCache = trackMatchCache,
                    budgetExceeded = ::budgetExceeded,
                    onCursorCheckpoint = { checkpoint -> currentCursors = checkpoint },
                    onPageProgress = { pageProcessed, pageTotal, pageImported, pageUnmatched ->
                        onProgress(
                            SpotifySyncProgress(
                                phase = "songs",
                                processed = processed + pageProcessed,
                                total = pageTotal,
                                imported = imported + pageImported,
                                unmatched = unmatched + pageUnmatched,
                                errors = errors,
                            ),
                        )
                    },
                )
            processed += likesOutcome.processed
            imported += likesOutcome.imported
            unmatched += likesOutcome.unmatched
            errors += likesOutcome.errors
            currentCursors = likesOutcome.updatedCursors
            likesOutcome.massRemovalWarning?.let { massRemovalWarning = it }
            Log.i(
                TAG,
                "likes done: processed=${likesOutcome.processed} imported=${likesOutcome.imported} unmatched=${likesOutcome.unmatched} errors=${likesOutcome.errors} cont=${likesOutcome.needsContinuation} resumeOffset=${currentCursors.likedResumeOffset}",
            )
            if (likesOutcome.needsContinuation) {
                return continuationOutcome(accountId, processed, imported, unmatched, errors, capabilities, massRemovalWarning, currentCursors)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SpotifyRateLimitedException) {
            Log.w(TAG, "likes rate-limited (${e.retryAfterSeconds}s)")
            return rateLimitedOutcome(accountId, e, processed, imported, unmatched, errors, capabilities, currentCursors)
        } catch (e: Spotify.SpotifyException) {
            if (e.statusCode == 401) {
                return sessionExpiredOutcome(accountId, processed, imported, unmatched, errors, capabilities, currentCursors)
            }
            errors++
            Log.w(TAG, "likes failed (http=${e.statusCode})")
            Timber.w("Spotify liked songs sync failed (%s)", e.statusCode)
        } catch (e: Exception) {
            errors++
            Log.w(TAG, "likes failed (${e.javaClass.simpleName})")
            Timber.w("Spotify liked songs sync failed (%s)", e.javaClass.simpleName)
        }

        // ── Step 7: Top Tracks for AlgoEngine (Best-Effort) ──────────────
        if (options.includeTopTracks && !budgetExceeded()) {
            runCatching { syncTopTracksForAlgo(accountId, resolveGate, trackMatchCache) }
                .onFailure { if (it is CancellationException) throw it }
        }

        // Post-pull drain (e.g. first-fusion local-only tracks queued to Spotify), merging its outcome cleanly.
        val pendingAfterPull = countPending(accountId)
        var postRateLimitedUntil = 0L
        var postSessionExpired = false
        if (options.bilateralEnabled && pendingAfterPull > 0 && !budgetExceeded()) {
            val postDrain =
                runCatching { drainer.drain(accountId) }
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrNull()
            if (postDrain != null) {
                capabilities =
                    SpotifyWriteCapabilities(
                        libraryWrite = capabilities.libraryWrite && postDrain.capabilities.libraryWrite,
                        playlistCreate = capabilities.playlistCreate && postDrain.capabilities.playlistCreate,
                        playlistEdit = capabilities.playlistEdit && postDrain.capabilities.playlistEdit,
                    )
                postSessionExpired = postDrain.sessionExpired
                if (postDrain.rateLimitedUntilMs > now()) {
                    postRateLimitedUntil = postDrain.rateLimitedUntilMs
                }
            }
        }

        return SpotifySyncOutcome(
            complete = errors == 0 && massRemovalWarning == null && !postSessionExpired && postRateLimitedUntil == 0L,
            needsContinuation = postRateLimitedUntil > now(),
            processed = processed,
            imported = imported,
            unmatched = unmatched,
            errors = errors,
            remainingPendingOutbound = countPending(accountId),
            rateLimitedUntilMs = postRateLimitedUntil,
            sessionExpired = postSessionExpired,
            capabilities = capabilities,
            massRemovalWarning = massRemovalWarning,
            updatedCursors = currentCursors,
        )
    }

    private data class CategoryResult(
        val processed: Int = 0,
        val imported: Int = 0,
        val unmatched: Int = 0,
        val errors: Int = 0,
        val needsContinuation: Boolean = false,
        val massRemovalWarning: String? = null,
        val updatedCursors: SpotifySyncCursors = SpotifySyncCursors(),
    )

    // ── Artists ──────────────────────────────────────────────────────────

    private suspend fun syncArtists(
        accountId: String,
        syncId: Long,
        protectionSince: Long,
        ytmSignedIn: Boolean,
        options: SpotifySyncOptions,
        gate: Semaphore,
    ): CategoryResult {
        val remoteArtists = mutableListOf<SpotifyArtist>()
        var offset = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            var pageItems: List<SpotifyArtist> = emptyList()
            var rawCount = 0
            var total = 0
            authenticatedCall {
                val page = transport.myArtists(limit = 50, offset = offset).getOrThrow()
                pageItems = page.items
                rawCount = page.rawCount.coerceAtLeast(page.items.size)
                total = page.total
            }
            if (rawCount <= 0) break
            remoteArtists += pageItems
            offset += rawCount
            if (total > 0 && offset >= total) break
        }
        val distinctArtists = remoteArtists.distinctBy { it.id }
        val prevCount = dao.countRemoteStatesInScope(accountId, SpotifyRemoteState.KIND_ARTIST, "")
        if (SpotifyLibraryFusion.isNonEmptyGuardTriggered(prevCount, distinctArtists.size) && !options.confirmMassRemovals) {
            return CategoryResult(massRemovalWarning = "artists")
        }

        val localArtistCandidates =
            database.catalogArtistEntities()
                .filter { !it.isLocal && it.isYouTubeArtist }
                .map { SpotifyLibraryFusion.LocalArtistCandidate(it.id, it.name) }

        var processed = 0
        var imported = 0
        var unmatched = 0
        val errorCount = AtomicInteger(0)

        val resolved =
            supervisorScope {
                distinctArtists.mapIndexed { idx, artist ->
                    async {
                        gate.withPermit {
                            currentCoroutineContext().ensureActive()
                            runCatching {
                                val resolvedId = resolveArtistToLocalId(artist, localArtistCandidates)
                                Triple(idx, artist, resolvedId)
                            }.getOrElse { err ->
                                if (err is CancellationException) throw err
                                errorCount.incrementAndGet()
                                Triple(idx, artist, null)
                            }
                        }
                    }
                }.awaitAll()
            }

        val ts = now()
        val nowLdt = LocalDateTime.now()
        database.withTransaction {
            for ((idx, artist, localId) in resolved) {
                processed++
                if (localId == null) {
                    unmatched++
                    continue
                }
                if (!dao.isLibraryItemProtected(accountId, SpotifyRemoteState.KIND_ARTIST, localId, protectionSince)) {
                    val existing = getArtistById(localId)
                    if (existing != null && existing.bookmarkedAt == null) {
                        update(existing.copy(bookmarkedAt = nowLdt, lastUpdateTime = nowLdt))
                    }
                }
                dao.upsertRemoteState(
                    SpotifyRemoteState(
                        accountId = accountId,
                        kind = SpotifyRemoteState.KIND_ARTIST,
                        parentId = "",
                        remoteKey = artist.id,
                        remoteId = artist.id,
                        localId = localId,
                        position = idx,
                        lastSeenSyncId = syncId,
                        updatedAt = ts,
                    ),
                )
                saveSpotifyImport(SpotifyImportMap(accountId, "artist", artist.id, localId, ts))
                imported++
            }
        }

        var warning: String? = null
        val errors = errorCount.get()
        if (errors == 0) {
            val stale = dao.staleRemoteStatesInScope(accountId, SpotifyRemoteState.KIND_ARTIST, "", syncId)
            val removable = stale.filterNot { dao.isLibraryItemProtected(accountId, SpotifyRemoteState.KIND_ARTIST, it.localId, protectionSince) }
            if (SpotifyLibraryFusion.isSuspiciousMassRemoval(prevCount, removable.size) && !options.confirmMassRemovals) {
                warning = "artists"
            } else {
                val mirrorToYtm = mutableListOf<String>()
                database.withTransaction {
                    for (row in removable) {
                        dao.deleteRemoteState(accountId, SpotifyRemoteState.KIND_ARTIST, "", row.remoteKey)
                        deleteSpotifyImport("artist", row.localId)
                        if (ytmSignedIn && options.mirrorRemovals) {
                            // Leave local bookmarkedAt intact so ytmMirror -> LibraryActions sees the transition and pushes YTM unfollow.
                            mirrorToYtm += row.localId
                        } else if (!ytmSignedIn) {
                            getArtistById(row.localId)?.takeIf { it.bookmarkedAt != null }?.let { artist ->
                                update(artist.copy(bookmarkedAt = null, lastUpdateTime = nowLdt))
                            }
                        }
                    }
                }
                mirrorToYtm.forEach { ytmMirror.mirrorUnfollowArtist(it) }
            }
        }

        return CategoryResult(processed = processed, imported = imported, unmatched = unmatched, errors = errors, massRemovalWarning = warning)
    }

    private suspend fun resolveArtistToLocalId(
        artist: SpotifyArtist,
        localCandidates: List<SpotifyLibraryFusion.LocalArtistCandidate>,
    ): String? {
        val ts = now()
        val cached = dao.matchBySource(SpotifyMatchCache.KIND_ARTIST, artist.id)
        if (cached != null) {
            if (cached.localId != null && database.getArtistById(cached.localId) != null) return cached.localId
            if (cached.localId == null && cached.unmatchedUntil > ts) return null
        }

        SpotifyLibraryFusion.findLocalArtistMatch(artist, localCandidates)?.let { match ->
            dao.upsertMatch(
                SpotifyMatchCache(
                    sourceKind = SpotifyMatchCache.KIND_ARTIST,
                    sourceId = artist.id,
                    localId = match.id,
                    confidence = match.confidence,
                    unmatchedUntil = 0L,
                    updatedAt = ts,
                ),
            )
            return match.id
        }

        val resolved = externalResolver.resolveArtist(artist)
        if (resolved != null && resolved.isYouTubeArtist) {
            database.withTransaction {
                if (getArtistById(resolved.id) == null) insert(resolved)
                dao.upsertMatch(
                    SpotifyMatchCache(
                        sourceKind = SpotifyMatchCache.KIND_ARTIST,
                        sourceId = artist.id,
                        localId = resolved.id,
                        confidence = 0.95,
                        unmatchedUntil = 0L,
                        updatedAt = ts,
                    ),
                )
            }
            return resolved.id
        }

        dao.upsertMatch(
            SpotifyMatchCache(
                sourceKind = SpotifyMatchCache.KIND_ARTIST,
                sourceId = artist.id,
                localId = null,
                confidence = 0.0,
                unmatchedUntil = ts + NEGATIVE_MATCH_TTL_MS,
                updatedAt = ts,
            ),
        )
        return null
    }

    // ── Saved Albums ─────────────────────────────────────────────────────

    private suspend fun syncAlbums(
        accountId: String,
        syncId: Long,
        protectionSince: Long,
        ytmSignedIn: Boolean,
        options: SpotifySyncOptions,
        gate: Semaphore,
    ): CategoryResult {
        val remoteAlbums = mutableListOf<Pair<SpotifyAlbum, String?>>()
        var offset = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            var pageItems: List<Pair<SpotifyAlbum, String?>> = emptyList()
            var rawCount = 0
            var total = 0
            authenticatedCall {
                val page = transport.myAlbums(limit = 50, offset = offset).getOrThrow()
                pageItems = page.items.map { it.album to it.addedAt }
                rawCount = page.rawCount.coerceAtLeast(page.items.size)
                total = page.total
            }
            if (rawCount <= 0) break
            remoteAlbums += pageItems
            offset += rawCount
            if (total > 0 && offset >= total) break
        }
        val distinctAlbums = remoteAlbums.distinctBy { it.first.id }
        val prevCount = dao.countRemoteStatesInScope(accountId, SpotifyRemoteState.KIND_ALBUM, "")
        if (SpotifyLibraryFusion.isNonEmptyGuardTriggered(prevCount, distinctAlbums.size) && !options.confirmMassRemovals) {
            return CategoryResult(massRemovalWarning = "albums")
        }

        val localAlbumCandidates =
            database.catalogAlbumEntities()
                .filter { !it.isLocal && it.songCount > 0 }
                .map { album ->
                    val artistName = database.albumArtistEntities(album.id).firstOrNull()?.name.orEmpty()
                    SpotifyLibraryFusion.LocalAlbumCandidate(album.id, album.title, artistName, album.year)
                }

        var processed = 0
        var imported = 0
        var unmatched = 0
        val errorCount = AtomicInteger(0)

        val resolved =
            supervisorScope {
                distinctAlbums.mapIndexed { idx, (album, addedAt) ->
                    async {
                        gate.withPermit {
                            currentCoroutineContext().ensureActive()
                            runCatching {
                                val localId = resolveAlbumToLocalId(album, localAlbumCandidates)
                                Triple(idx, album to addedAt, localId)
                            }.getOrElse { err ->
                                if (err is CancellationException) throw err
                                errorCount.incrementAndGet()
                                Triple(idx, album to addedAt, null)
                            }
                        }
                    }
                }.awaitAll()
            }

        val ts = now()
        val nowLdt = LocalDateTime.now()
        database.withTransaction {
            for ((idx, albumPair, localId) in resolved) {
                val (album, addedAt) = albumPair
                processed++
                if (localId == null) {
                    unmatched++
                    continue
                }
                if (!dao.isLibraryItemProtected(accountId, SpotifyRemoteState.KIND_ALBUM, localId, protectionSince)) {
                    val existing = libraryAlbumEntity(localId)
                    if (existing != null && existing.bookmarkedAt == null) {
                        val bookmarked = SpotifyLibraryFusion.parseIsoToLocalDateTime(addedAt) ?: nowLdt
                        update(existing.copy(bookmarkedAt = bookmarked, lastUpdateTime = nowLdt))
                    }
                }
                dao.upsertRemoteState(
                    SpotifyRemoteState(
                        accountId = accountId,
                        kind = SpotifyRemoteState.KIND_ALBUM,
                        parentId = "",
                        remoteKey = album.id,
                        remoteId = album.id,
                        localId = localId,
                        position = idx,
                        remoteExtra = addedAt,
                        lastSeenSyncId = syncId,
                        updatedAt = ts,
                    ),
                )
                imported++
            }
        }

        var warning: String? = null
        val errors = errorCount.get()
        if (errors == 0) {
            val stale = dao.staleRemoteStatesInScope(accountId, SpotifyRemoteState.KIND_ALBUM, "", syncId)
            val removable = stale.filterNot { dao.isLibraryItemProtected(accountId, SpotifyRemoteState.KIND_ALBUM, it.localId, protectionSince) }
            if (SpotifyLibraryFusion.isSuspiciousMassRemoval(prevCount, removable.size) && !options.confirmMassRemovals) {
                warning = "albums"
            } else {
                val mirrorToYtm = mutableListOf<String>()
                database.withTransaction {
                    for (row in removable) {
                        dao.deleteRemoteState(accountId, SpotifyRemoteState.KIND_ALBUM, "", row.remoteKey)
                        if (ytmSignedIn && options.mirrorRemovals) {
                            mirrorToYtm += row.localId
                        } else if (!ytmSignedIn) {
                            libraryAlbumEntity(row.localId)?.takeIf { it.bookmarkedAt != null }?.let { album ->
                                update(album.copy(bookmarkedAt = null, lastUpdateTime = nowLdt))
                            }
                        }
                    }
                }
                mirrorToYtm.forEach { ytmMirror.mirrorUnsaveAlbum(it) }
            }
        }

        return CategoryResult(processed = processed, imported = imported, unmatched = unmatched, errors = errors, massRemovalWarning = warning)
    }

    private suspend fun resolveAlbumToLocalId(
        album: SpotifyAlbum,
        localCandidates: List<SpotifyLibraryFusion.LocalAlbumCandidate>,
    ): String? {
        val ts = now()
        val cached = dao.matchBySource(SpotifyMatchCache.KIND_ALBUM, album.id)
        if (cached != null) {
            if (cached.localId != null && database.libraryAlbumEntity(cached.localId) != null) return cached.localId
            if (cached.localId == null && cached.unmatchedUntil > ts) return null
        }

        SpotifyLibraryFusion.findLocalAlbumMatch(album, localCandidates)?.let { match ->
            dao.upsertMatch(
                SpotifyMatchCache(
                    sourceKind = SpotifyMatchCache.KIND_ALBUM,
                    sourceId = album.id,
                    localId = match.id,
                    confidence = match.confidence,
                    unmatchedUntil = 0L,
                    updatedAt = ts,
                ),
            )
            return match.id
        }

        val page = externalResolver.resolveAlbum(album)
        if (page != null && page.songs.isNotEmpty()) {
            database.withTransaction {
                if (libraryAlbumEntity(page.album.browseId) == null) {
                    insert(page)
                }
                dao.upsertMatch(
                    SpotifyMatchCache(
                        sourceKind = SpotifyMatchCache.KIND_ALBUM,
                        sourceId = album.id,
                        localId = page.album.browseId,
                        confidence = 0.90,
                        unmatchedUntil = 0L,
                        updatedAt = ts,
                    ),
                )
            }
            return page.album.browseId
        }

        dao.upsertMatch(
            SpotifyMatchCache(
                sourceKind = SpotifyMatchCache.KIND_ALBUM,
                sourceId = album.id,
                localId = null,
                confidence = 0.0,
                unmatchedUntil = ts + NEGATIVE_MATCH_TTL_MS,
                updatedAt = ts,
            ),
        )
        return null
    }

    // ── Liked Songs (Chunked, Multi-Run Resumable, Delta Fast-Path) ──────

    private suspend fun syncLikedSongs(
        accountId: String,
        syncId: Long,
        protectionSince: Long,
        ytmSignedIn: Boolean,
        cursors: SpotifySyncCursors,
        options: SpotifySyncOptions,
        gate: Semaphore,
        trackMatchCache: ConcurrentHashMap<String, SpotifyMatchCache>,
        budgetExceeded: () -> Boolean,
        onCursorCheckpoint: (SpotifySyncCursors) -> Unit,
        onPageProgress: (processed: Int, total: Int, imported: Int, unmatched: Int) -> Unit,
    ): CategoryResult {
        val prevCount = dao.countRemoteStatesInScope(accountId, SpotifyRemoteState.KIND_LIKED_TRACK, "")
        var offset = if (options.forceFullSweep) 0 else cursors.likedResumeOffset.coerceAtLeast(0)
        // Reuse sweepSyncId across continuation chunks so stale-unlike reconciliation completes cleanly on the final chunk!
        val sweepSyncId =
            if (offset == 0 || cursors.activeLikesSweepSyncId <= 0L) syncId else cursors.activeLikesSweepSyncId
        var pendingTotal = if (offset == 0) 0 else cursors.pendingLikesTotal
        var pendingHeadDigest = if (offset == 0) "" else cursors.pendingLikesHeadDigest
        var workingCursors =
            cursors.copy(
                likedResumeOffset = offset,
                activeLikesSweepSyncId = sweepSyncId,
                pendingLikesTotal = pendingTotal,
                pendingLikesHeadDigest = pendingHeadDigest,
            )

        var processed = 0
        var imported = 0
        var unmatched = 0
        val errorCount = AtomicInteger(0)
        var completeSweep = false
        var freshTotalObserved = offset

        val localSongsSnapshot =
            database.songsByNameAsc().first()
                .filterNot { it.song.isLocal }
                .map { song ->
                    SpotifyLibraryFusion.LocalSongCandidate(
                        id = song.id,
                        title = song.song.title,
                        artist = song.artists.joinToString(" ") { it.name },
                        durationSec = song.song.duration.takeIf { it > 0 },
                    )
                }
        val knownLocalSongIds = ConcurrentHashMap.newKeySet<String>().apply { localSongsSnapshot.forEach { add(it.id) } }

        while (true) {
            currentCoroutineContext().ensureActive()
            var pageItems: List<Pair<SpotifyTrack, String?>> = emptyList()
            var rawCount = 0
            var pageTotal = 0

            authenticatedCall {
                val page = transport.likedSongs(limit = 50, offset = offset).getOrThrow()
                pageItems = page.items.filterNot { it.track.isLocal }.map { it.track to it.addedAt }
                rawCount = page.rawCount.coerceAtLeast(page.items.size)
                pageTotal = page.total
            }

            if (offset == 0) {
                pendingTotal = pageTotal
                if (SpotifyLibraryFusion.isNonEmptyGuardTriggered(prevCount, pageTotal.coerceAtLeast(pageItems.size)) && !options.confirmMassRemovals) {
                    return CategoryResult(massRemovalWarning = "likes", updatedCursors = cursors)
                }
                pendingHeadDigest = computeHeadDigest(pageItems.map { (t, a) -> "${t.id}|${a.orEmpty()}" })
                val canFastPath =
                    !options.forceFullSweep &&
                        cursors.likedResumeOffset == 0 &&
                        cursors.lastLikesTotal == pageTotal &&
                        cursors.lastLikesHeadDigest == pendingHeadDigest &&
                        cursors.lastFullLikesSweepAt > 0L &&
                        (now() - cursors.lastFullLikesSweepAt) < FULL_SWEEP_INTERVAL_MS
                if (canFastPath) {
                    return CategoryResult(updatedCursors = cursors)
                }
                workingCursors =
                    workingCursors.copy(
                        pendingLikesTotal = pendingTotal,
                        pendingLikesHeadDigest = pendingHeadDigest,
                    )
                onCursorCheckpoint(workingCursors)
            }

            if (rawCount <= 0) {
                completeSweep = errorCount.get() == 0
                break
            }

            freshTotalObserved += pageItems.size

            val pageResolved =
                supervisorScope {
                    pageItems.mapIndexed { idxInPage, (track, addedAt) ->
                        async {
                            gate.withPermit {
                                currentCoroutineContext().ensureActive()
                                runCatching {
                                    val resolved = resolveTrackToLocal(accountId, track, localSongsSnapshot, trackMatchCache, knownLocalSongIds)
                                    Triple(offset + idxInPage, track to addedAt, resolved)
                                }.getOrElse { err ->
                                    if (err is CancellationException) throw err
                                    errorCount.incrementAndGet()
                                    Triple(offset + idxInPage, track to addedAt, null)
                                }
                            }
                        }
                    }.awaitAll()
                }

            val ts = now()
            val fallbackTime = LocalDateTime.now()
            database.withTransaction {
                for ((globalPos, trackPair, resolved) in pageResolved) {
                    val (track, addedAt) = trackPair
                    processed++
                    if (resolved == null) {
                        unmatched++
                        continue
                    }
                    val (localId, metadata) = resolved
                    if (metadata != null && getSongByIdBlocking(localId) == null) {
                        insert(metadata)
                    }
                    val isProtected = dao.isLibraryItemProtected(accountId, SpotifyRemoteState.KIND_LIKED_TRACK, localId, protectionSince)
                    if (!isProtected) {
                        val stored = getSongByIdBlocking(localId)?.song
                        if (stored != null) {
                            val likedTime =
                                SpotifyLibraryFusion.parseIsoToLocalDateTime(addedAt)
                                    ?: stored.likedDate
                                    ?: fallbackTime.minusNanos(globalPos.toLong() * 1_000_000L)
                            if (!stored.liked || stored.inLibrary == null) {
                                update(
                                    stored.copy(
                                        liked = true,
                                        likedDate = stored.likedDate ?: likedTime,
                                        inLibrary = stored.inLibrary ?: likedTime,
                                    ),
                                )
                            }
                        }
                    }
                    dao.upsertRemoteState(
                        SpotifyRemoteState(
                            accountId = accountId,
                            kind = SpotifyRemoteState.KIND_LIKED_TRACK,
                            parentId = "",
                            remoteKey = track.id,
                            remoteId = track.id,
                            localId = localId,
                            position = globalPos,
                            remoteExtra = addedAt,
                            lastSeenSyncId = sweepSyncId,
                            updatedAt = ts,
                        ),
                    )
                    saveSpotifyImport(SpotifyImportMap(accountId, "song", track.id, localId, ts))
                    saveSpotifyImport(SpotifyImportMap(accountId, "liked", localId, localId, ts))
                    imported++
                }
            }

            offset += rawCount
            workingCursors = workingCursors.copy(likedResumeOffset = offset)
            onCursorCheckpoint(workingCursors)
            onPageProgress(processed, pendingTotal.coerceAtLeast(offset), imported, unmatched)

            if (pageTotal > 0 && offset >= pageTotal) {
                completeSweep = errorCount.get() == 0
                break
            }

            if (budgetExceeded()) {
                return CategoryResult(
                    processed = processed,
                    imported = imported,
                    unmatched = unmatched,
                    errors = errorCount.get(),
                    needsContinuation = true,
                    updatedCursors = workingCursors,
                )
            }
        }

        val errors = errorCount.get()
        var warning: String? = null
        if (completeSweep) {
            val stale = dao.staleRemoteStatesInScope(accountId, SpotifyRemoteState.KIND_LIKED_TRACK, "", sweepSyncId)
            val removable = stale.filterNot { dao.isLibraryItemProtected(accountId, SpotifyRemoteState.KIND_LIKED_TRACK, it.localId, protectionSince) }
            if (SpotifyLibraryFusion.isSuspiciousMassRemoval(prevCount, removable.size) && !options.confirmMassRemovals) {
                warning = "likes"
            } else {
                val mirrorToYtm = mutableListOf<String>()
                database.withTransaction {
                    for (row in removable) {
                        dao.deleteRemoteState(accountId, SpotifyRemoteState.KIND_LIKED_TRACK, "", row.remoteKey)
                        deleteSpotifyImport("liked", row.localId)
                        if (ytmSignedIn && options.mirrorRemovals) {
                            // Leave SongEntity.liked = true so ytmMirror -> LibraryActions sees the transition and pushes YTM unlike!
                            mirrorToYtm += row.localId
                        } else if (!ytmSignedIn) {
                            getSongByIdBlocking(row.localId)?.song?.let { song ->
                                update(
                                    song.copy(
                                        liked = false,
                                        likedDate = null,
                                        inLibrary = null,
                                    ),
                                )
                            }
                        }
                    }
                }
                mirrorToYtm.forEach { ytmMirror.mirrorUnlikeSong(it) }
            }
        }

        val updatedCursors =
            if (completeSweep && warning == null) {
                workingCursors.copy(
                    lastFullLikesSweepAt = now(),
                    lastLikesTotal = pendingTotal.coerceAtLeast(freshTotalObserved),
                    lastLikesHeadDigest = pendingHeadDigest,
                    likedResumeOffset = 0,
                    activeLikesSweepSyncId = 0L,
                    pendingLikesTotal = -1,
                    pendingLikesHeadDigest = "",
                )
            } else {
                workingCursors.copy(
                    likedResumeOffset = 0,
                    activeLikesSweepSyncId = 0L,
                )
            }

        return CategoryResult(
            processed = processed,
            imported = imported,
            unmatched = unmatched,
            errors = errors,
            massRemovalWarning = warning,
            updatedCursors = updatedCursors,
        )
    }

    private suspend fun resolveTrackToLocal(
        accountId: String,
        track: SpotifyTrack,
        localCandidates: List<SpotifyLibraryFusion.LocalSongCandidate>,
        trackMatchCache: ConcurrentHashMap<String, SpotifyMatchCache>,
        knownLocalSongIds: MutableSet<String>,
    ): Pair<String, MediaMetadata?>? {
        if (track.id.isBlank() || track.isLocal) return null
        val ts = now()

        val cached = trackMatchCache[track.id] ?: dao.matchBySource(SpotifyMatchCache.KIND_TRACK, track.id)?.also {
            trackMatchCache[track.id] = it
        }
        if (cached != null) {
            val cachedLocalId = cached.localId
            if (cachedLocalId != null) {
                if (cachedLocalId in knownLocalSongIds || database.getSongByIdBlocking(cachedLocalId) != null) {
                    knownLocalSongIds.add(cachedLocalId)
                    return cachedLocalId to null
                }
            }
            if (cachedLocalId == null && cached.unmatchedUntil > ts) {
                return null
            }
        }

        database.spotifyImport(accountId, "song", track.id)?.let { mapped ->
            if (mapped.localId in knownLocalSongIds || database.getSongByIdBlocking(mapped.localId) != null) {
                knownLocalSongIds.add(mapped.localId)
                val entry =
                    SpotifyMatchCache(
                        sourceKind = SpotifyMatchCache.KIND_TRACK,
                        sourceId = track.id,
                        localId = mapped.localId,
                        confidence = 1.0,
                        unmatchedUntil = 0L,
                        updatedAt = ts,
                    )
                dao.upsertMatch(entry)
                trackMatchCache[track.id] = entry
                return mapped.localId to null
            }
        }

        SpotifyLibraryFusion.findLocalSongMatch(track, localCandidates)?.let { match ->
            val entry =
                SpotifyMatchCache(
                    sourceKind = SpotifyMatchCache.KIND_TRACK,
                    sourceId = track.id,
                    localId = match.id,
                    confidence = match.confidence,
                    unmatchedUntil = 0L,
                    updatedAt = ts,
                )
            dao.upsertMatch(entry)
            trackMatchCache[track.id] = entry
            knownLocalSongIds.add(match.id)
            return match.id to null
        }

        val metadata = externalResolver.resolveTrack(track)
        if (metadata != null) {
            val entry =
                SpotifyMatchCache(
                    sourceKind = SpotifyMatchCache.KIND_TRACK,
                    sourceId = track.id,
                    localId = metadata.id,
                    confidence = 0.85,
                    unmatchedUntil = 0L,
                    updatedAt = ts,
                )
            dao.upsertMatch(entry)
            trackMatchCache[track.id] = entry
            return metadata.id to metadata
        }

        val miss =
            SpotifyMatchCache(
                sourceKind = SpotifyMatchCache.KIND_TRACK,
                sourceId = track.id,
                localId = null,
                confidence = 0.0,
                unmatchedUntil = ts + NEGATIVE_MATCH_TTL_MS,
                updatedAt = ts,
            )
        dao.upsertMatch(miss)
        trackMatchCache[track.id] = miss
        return null
    }

    // ── Playlists (Smart Fusion + Scoped 3-Way Reconciliation) ───────────

    private suspend fun syncPlaylists(
        accountId: String,
        syncId: Long,
        protectionSince: Long,
        ytmSignedIn: Boolean,
        options: SpotifySyncOptions,
        gate: Semaphore,
        trackMatchCache: ConcurrentHashMap<String, SpotifyMatchCache>,
        budgetExceeded: () -> Boolean,
        onPlaylistProgress: (index: Int, totalPlaylists: Int) -> Unit,
    ): CategoryResult {
        val remotePlaylists = mutableListOf<SpotifyPlaylist>()
        var offset = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            var pageItems: List<SpotifyPlaylist> = emptyList()
            var rawCount = 0
            var total = 0
            authenticatedCall {
                val page = transport.myPlaylists(limit = 50, offset = offset).getOrThrow()
                pageItems = page.items
                rawCount = page.rawCount.coerceAtLeast(page.items.size)
                total = page.total
            }
            if (rawCount <= 0) break
            remotePlaylists += pageItems
            offset += rawCount
            if (total > 0 && offset >= total) break
        }
        val distinctPlaylists = remotePlaylists.distinctBy { it.id }
        Log.i(TAG, "syncPlaylists fetched remoteCount=${distinctPlaylists.size}")

        val localSongsSnapshot =
            database.songsByNameAsc().first()
                .filterNot { it.song.isLocal }
                .map { song ->
                    SpotifyLibraryFusion.LocalSongCandidate(
                        id = song.id,
                        title = song.song.title,
                        artist = song.artists.joinToString(" ") { it.name },
                        durationSec = song.song.duration.takeIf { it > 0 },
                    )
                }
        val knownLocalSongIds = ConcurrentHashMap.newKeySet<String>().apply { localSongsSnapshot.forEach { add(it.id) } }

        var processed = 0
        var imported = 0
        var unmatched = 0
        val errorCount = AtomicInteger(0)
        var warning: String? = null

        for ((playlistIndex, source) in distinctPlaylists.withIndex()) {
            currentCoroutineContext().ensureActive()
            onPlaylistProgress(playlistIndex + 1, distinctPlaylists.size)
            if (budgetExceeded()) {
                return CategoryResult(
                    processed = processed,
                    imported = imported,
                    unmatched = unmatched,
                    errors = errorCount.get(),
                    needsContinuation = true,
                    massRemovalWarning = warning,
                )
            }

            val existingLink = dao.playlistLinkBySpotifyId(accountId, source.id)
            if (existingLink?.unlinkedByUser == true) continue

            val writable = source.owner?.id == accountId || source.collaborative
            val remoteTrackCount = source.tracks?.total ?: -1
            val existingLocal = existingLink?.let { database.getPlaylistById(it.localPlaylistId) }

            val canSkipTracks =
                !options.forceFullSweep &&
                    existingLink != null &&
                    existingLocal != null &&
                    (existingLocal.songCount > 0 || remoteTrackCount == 0) &&
                    !source.snapshotId.isNullOrBlank() &&
                    existingLink.snapshotId == source.snapshotId &&
                    (remoteTrackCount < 0 || existingLink.lastSyncedTrackCount == remoteTrackCount) &&
                    existingLocal.playlist.name == source.name
            if (canSkipTracks) {
                dao.upsertPlaylistLink(
                    existingLink.copy(
                        writable = writable,
                        lastSeenSyncId = syncId,
                        updatedAt = now(),
                    ),
                )
                continue
            }

            val remoteItems = mutableListOf<Triple<SpotifyTrack, String?, Int>>()
            var itemOffset = 0
            val occurrenceCounter = HashMap<String, Int>()
            var fetchFailed = false
            try {
                while (true) {
                    currentCoroutineContext().ensureActive()
                    var pageRaw = 0
                    var pageTotal = 0
                    var pageEntries: List<Pair<SpotifyTrack, String?>> = emptyList()
                    authenticatedCall {
                        val page = transport.playlistTracks(source.id, limit = 100, offset = itemOffset).getOrThrow()
                        pageRaw = page.rawCount.coerceAtLeast(page.items.size)
                        pageTotal = page.total
                        pageEntries =
                            page.items
                                .filterNot { it.isLocal || it.track == null || it.track!!.isLocal || it.track!!.id.isBlank() }
                                .map { it.track!! to it.uid }
                    }
                    if (pageRaw <= 0) break
                    for ((track, uid) in pageEntries) {
                        val occ = occurrenceCounter.getOrDefault(track.id, 0)
                        occurrenceCounter[track.id] = occ + 1
                        remoteItems += Triple(track, uid, occ)
                    }
                    itemOffset += pageRaw
                    if (pageTotal > 0 && itemOffset >= pageTotal) break
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SpotifyRateLimitedException) {
                throw e
            } catch (e: Spotify.SpotifyException) {
                if (e.statusCode == 401) throw e
                Log.w(TAG, "playlistTracks failed (http=${e.statusCode})")
                fetchFailed = true
                errorCount.incrementAndGet()
            } catch (e: Exception) {
                Log.w(TAG, "playlistTracks failed (${e.javaClass.simpleName})")
                fetchFailed = true
                errorCount.incrementAndGet()
            }

            if (fetchFailed) continue

            val resolvedEntries =
                supervisorScope {
                    remoteItems.mapIndexed { idx, (track, uid, occ) ->
                        async {
                            gate.withPermit {
                                currentCoroutineContext().ensureActive()
                                val resolved =
                                    runCatching { resolveTrackToLocal(accountId, track, localSongsSnapshot, trackMatchCache, knownLocalSongIds) }
                                        .getOrElse { err ->
                                            if (err is CancellationException) throw err
                                            errorCount.incrementAndGet()
                                            null
                                        }
                                ResolvedPlaylistItem(idx, track, uid, occ, resolved?.first, resolved?.second)
                            }
                        }
                    }.awaitAll()
                }

            val resolvedIds = resolvedEntries.mapNotNull { it.localSongId }
            processed += resolvedEntries.size
            unmatched += resolvedEntries.count { it.localSongId == null }

            val ts = now()
            val nowLdt = LocalDateTime.now()

            val linkedIds = dao.activeLinkedLocalPlaylistIds(accountId).toSet()
            val targetPlaylist: Pair<PlaylistEntity, Boolean> =
                if (existingLocal != null) {
                    existingLocal.playlist to false
                } else {
                    val legacyLocalId = database.spotifyImport(accountId, "playlist", source.id)?.localId
                    val legacyEntity = legacyLocalId?.let { database.getPlaylistById(it)?.playlist }
                    if (legacyEntity != null && legacyEntity.id !in linkedIds) {
                        legacyEntity to false
                    } else {
                        val candidates =
                            database.playlistsByNameAsc().first()
                                .filter { it.id !in linkedIds }
                                .sortedByDescending { it.playlist.browseId != null }
                        var fused: PlaylistEntity? = null
                        for (candidate in candidates) {
                            val candSongs = database.playlistSongs(candidate.id).first().map { it.song.id }
                            if (SpotifyLibraryFusion.shouldAutoFusePlaylist(
                                    spotifyName = source.name,
                                    localName = candidate.playlist.name,
                                    spotifySongIds = resolvedIds,
                                    localSongIds = candSongs,
                                    unlinkedByUser = false,
                                )
                            ) {
                                fused = candidate.playlist
                                break
                            }
                        }
                        if (fused != null) {
                            fused to true
                        } else {
                            PlaylistEntity(
                                name = source.name,
                                isLocal = false,
                                isEditable = writable,
                                bookmarkedAt = nowLdt,
                                remoteSongCount = remoteItems.size,
                                thumbnailUrl = SpotifyMapper.getPlaylistThumbnail(source),
                            ) to true
                        }
                    }
                }

            val (entity, isNewOrInitialFusion) = targetPlaylist
            val isBrandNew = database.getPlaylistById(entity.id) == null

            if (!isBrandNew && dao.isPlaylistProtected(accountId, entity.id, source.id, protectionSince)) {
                dao.upsertPlaylistLink(
                    SpotifyPlaylistLink(
                        accountId = accountId,
                        spotifyPlaylistId = source.id,
                        localPlaylistId = entity.id,
                        ownerId = source.owner?.id.orEmpty(),
                        writable = writable,
                        snapshotId = source.snapshotId,
                        lastSyncedTrackCount = remoteItems.size,
                        lastSeenSyncId = syncId,
                        unlinkedByUser = false,
                        updatedAt = ts,
                    ),
                )
                continue
            }

            val prevRemoteRows = dao.remoteStatesInScope(accountId, SpotifyRemoteState.KIND_PLAYLIST_ITEM, source.id)
            val prevRemoteSongIds = prevRemoteRows.map { it.localId }
            val currentEntries = if (isBrandNew) emptyList() else database.playlistEntries(entity.id)
            val currentLocalIds = currentEntries.map { it.songId }

            val canPushToYtm = ytmSignedIn && entity.browseId != null && entity.isEditable
            val reconcile =
                SpotifyLibraryFusion.reconcilePlaylistTracks(
                    previousRemote = prevRemoteSongIds,
                    freshRemote = resolvedIds,
                    currentLocal = currentLocalIds,
                    isInitialFusion = isNewOrInitialFusion && !isBrandNew,
                    canPushToSpotify = writable && options.bilateralEnabled,
                    canPushToYtm = canPushToYtm,
                )

            if (!isNewOrInitialFusion &&
                SpotifyLibraryFusion.isSuspiciousMassRemoval(prevRemoteSongIds.size, reconcile.removedCount, isPlaylist = true) &&
                !options.confirmMassRemovals
            ) {
                // P0-2 fix: bump lastSeenSyncId (keeping old snapshotId) so stalePlaylistLinks NEVER deletes this paused playlist!
                if (existingLink != null) {
                    dao.upsertPlaylistLink(existingLink.copy(lastSeenSyncId = syncId, updatedAt = ts))
                }
                warning = "playlist:${source.name}"
                continue
            }

            // Preserve YTM isEditable faithfully when browseId != null so read-only followed YTM playlists never queue 403 edits.
            val finalEntity =
                entity.copy(
                    name = if (entity.browseId != null && isNewOrInitialFusion) entity.name else source.name,
                    isLocal = false,
                    isEditable = if (entity.browseId != null) entity.isEditable else writable,
                    bookmarkedAt = entity.bookmarkedAt ?: nowLdt,
                    remoteSongCount = reconcile.mergedSongIds.size,
                    thumbnailUrl = entity.thumbnailUrl ?: SpotifyMapper.getPlaylistThumbnail(source),
                    lastUpdateTime = nowLdt,
                )

            // Pre-compute exact entryIds to remove on YTM (respecting occurrence count so duplicates are never over-deleted).
            val ytmEntryIdsToRemove = mutableSetOf<Int>()
            if (canPushToYtm && reconcile.toPushToYtmRemove.isNotEmpty() && options.mirrorRemovals) {
                val removeBudget = reconcile.toPushToYtmRemove.groupingBy { it }.eachCount().toMutableMap()
                for (entry in currentEntries) {
                    val left = removeBudget[entry.songId] ?: 0
                    if (left > 0) {
                        ytmEntryIdsToRemove += entry.id
                        removeBudget[entry.songId] = left - 1
                    }
                }
            }

            // Preserve existing setVideoIds per songId occurrence for YTM playlists.
            val setVideoIdsBySong = HashMap<String, ArrayDeque<String?>>()
            for (entry in currentEntries) {
                setVideoIdsBySong.getOrPut(entry.songId) { ArrayDeque() }.addLast(entry.setVideoId)
            }

            database.withTransaction {
                for (item in resolvedEntries) {
                    val songId = item.localSongId ?: continue
                    if (item.metadata != null && getSongByIdBlocking(songId) == null) {
                        insert(item.metadata)
                    }
                    saveSpotifyImport(SpotifyImportMap(accountId, "song", item.track.id, songId, ts))
                }

                if (isBrandNew) insert(finalEntity) else update(finalEntity)

                // For fused editable YTM playlists, delegate delta add/remove to LibraryActions below so YTM PlaylistOutbox
                // receives real mutations with intact setVideoIds; for Spotify-only/read-only playlists, write merged list directly.
                if (!canPushToYtm) {
                    clearPlaylist(finalEntity.id)
                    reconcile.mergedSongIds.forEachIndexed { position, songId ->
                        val preservedSetId = setVideoIdsBySong[songId]?.removeFirstOrNull()
                        insert(
                            PlaylistSongMap(
                                playlistId = finalEntity.id,
                                songId = songId,
                                position = position,
                                setVideoId = preservedSetId,
                            ),
                        )
                    }
                }

                dao.deleteRemoteStatesInScope(accountId, SpotifyRemoteState.KIND_PLAYLIST_ITEM, source.id)
                val remoteStateRows =
                    resolvedEntries.mapNotNull { item ->
                        val localId = item.localSongId ?: return@mapNotNull null
                        val key = SpotifyLibraryFusion.playlistItemRemoteKey(item.track.id, item.uid, item.occurrenceIndex)
                        SpotifyRemoteState(
                            accountId = accountId,
                            kind = SpotifyRemoteState.KIND_PLAYLIST_ITEM,
                            parentId = source.id,
                            remoteKey = key,
                            remoteId = item.track.id,
                            localId = localId,
                            position = item.position,
                            remoteExtra = item.uid,
                            lastSeenSyncId = syncId,
                            updatedAt = ts,
                        )
                    }
                if (remoteStateRows.isNotEmpty()) dao.upsertRemoteStates(remoteStateRows)

                dao.upsertPlaylistLink(
                    SpotifyPlaylistLink(
                        accountId = accountId,
                        spotifyPlaylistId = source.id,
                        localPlaylistId = finalEntity.id,
                        ownerId = source.owner?.id.orEmpty(),
                        writable = writable,
                        snapshotId = source.snapshotId,
                        lastSyncedTrackCount = remoteItems.size,
                        lastSeenSyncId = syncId,
                        unlinkedByUser = false,
                        updatedAt = ts,
                    ),
                )

                val snapshot =
                    nextImportSnapshot(
                        isNew = isBrandNew,
                        wasMapped = existingLink != null,
                        current = currentLocalIds,
                        incoming = resolvedIds,
                        previous = spotifyImportValue(PLAYLIST_SNAPSHOT_KIND, finalEntity.id),
                    )
                saveSpotifyImport(SpotifyImportMap(accountId, "playlist", source.id, finalEntity.id, ts))
                saveSpotifyImport(SpotifyImportMap(accountId, PLAYLIST_SNAPSHOT_KIND, finalEntity.id, snapshot, ts))

                for (songIdToPush in reconcile.toPushToSpotify) {
                    dao.insertPlaylistOutbox(
                        SpotifyPlaylistOutbox(
                            accountId = accountId,
                            localPlaylistId = finalEntity.id,
                            spotifyPlaylistId = source.id,
                            action = SpotifyPlaylistOutbox.ACTION_ADD,
                            songId = songIdToPush,
                            revision = UUID.randomUUID().toString(),
                            createdAt = ts,
                        ),
                    )
                }
            }

            if (canPushToYtm) {
                if (reconcile.toPushToYtmAdd.isNotEmpty()) {
                    ytmMirror.mirrorAddPlaylistSongs(finalEntity.id, reconcile.toPushToYtmAdd)
                }
                if (ytmEntryIdsToRemove.isNotEmpty()) {
                    ytmMirror.mirrorRemovePlaylistEntries(finalEntity.id, ytmEntryIdsToRemove)
                }
            }

            imported++
        }

        // Guard stale link cleanup on zero errors AND zero mass-removal warnings.
        val errors = errorCount.get()
        if (errors == 0 && warning == null) {
            val staleLinks = dao.stalePlaylistLinks(accountId, syncId)
            for (stale in staleLinks) {
                if (dao.isPlaylistProtected(accountId, stale.localPlaylistId, stale.spotifyPlaylistId, protectionSince)) continue
                database.withTransaction {
                    dao.deletePlaylistLink(accountId, stale.spotifyPlaylistId)
                    dao.deleteRemoteStatesInScope(accountId, SpotifyRemoteState.KIND_PLAYLIST_ITEM, stale.spotifyPlaylistId)
                    val local = getPlaylistById(stale.localPlaylistId)?.playlist
                    if (local != null && local.browseId == null) {
                        delete(local)
                        deleteSpotifyImport("playlist", local.id)
                        deleteSpotifyImportBySource(PLAYLIST_SNAPSHOT_KIND, local.id)
                    }
                }
            }
        }

        return CategoryResult(processed = processed, imported = imported, unmatched = unmatched, errors = errors, massRemovalWarning = warning)
    }

    private suspend fun runRetroactivePlaylistFusion(accountId: String) {
        val allPlaylists = database.playlistsByNameAsc().first()
        val ytmPlaylists = allPlaylists.filter { it.playlist.browseId != null }
        val spotifyOnlyPlaylists = allPlaylists.filter { it.playlist.browseId == null }
        if (ytmPlaylists.isEmpty() || spotifyOnlyPlaylists.isEmpty()) return

        val importedIds = database.spotifyImportedIds("playlist").toSet()
        for (spPlaylist in spotifyOnlyPlaylists) {
            if (spPlaylist.id !in importedIds) continue
            val spSongs = database.playlistSongs(spPlaylist.id).first().map { it.song.id }
            val match =
                ytmPlaylists.firstOrNull { ytm ->
                    val ytmSongs = database.playlistSongs(ytm.id).first().map { it.song.id }
                    SpotifyLibraryFusion.shouldAutoFusePlaylist(
                        spotifyName = spPlaylist.playlist.name,
                        localName = ytm.playlist.name,
                        spotifySongIds = spSongs,
                        localSongIds = ytmSongs,
                    )
                } ?: continue

            val ytmEntries = database.playlistEntries(match.id)
            val ytmCounts = ytmEntries.groupingBy { it.songId }.eachCount().toMutableMap()
            val extras = mutableListOf<String>()
            for (songId in spSongs) {
                val c = ytmCounts[songId] ?: 0
                if (c > 0) ytmCounts[songId] = c - 1 else extras += songId
            }
            database.withTransaction {
                var nextPos = (maxPlaylistSongPosition(match.id) ?: -1) + 1
                extras.forEach { songId ->
                    insert(PlaylistSongMap(playlistId = match.id, songId = songId, position = nextPos++))
                }
                deleteSpotifyImport("playlist", spPlaylist.id)
                deleteSpotifyImportBySource(PLAYLIST_SNAPSHOT_KIND, spPlaylist.id)
                delete(spPlaylist.playlist)
            }
        }
    }

    private suspend fun syncTopTracksForAlgo(
        accountId: String,
        gate: Semaphore,
        trackMatchCache: ConcurrentHashMap<String, SpotifyMatchCache>,
    ) {
        val top = mutableListOf<SpotifyTrack>()
        authenticatedCall {
            listOf("short_term", "medium_term").forEach { range ->
                top += transport.topTracks(timeRange = range).getOrThrow().items
            }
        }
        val distinctTop = top.distinctBy { it.id }
        if (distinctTop.isEmpty()) return
        val knownIds = ConcurrentHashMap.newKeySet<String>()
        val matched =
            supervisorScope {
                distinctTop.map { track ->
                    async {
                        gate.withPermit {
                            currentCoroutineContext().ensureActive()
                            val resolved = resolveTrackToLocal(accountId, track, emptyList(), trackMatchCache, knownIds)
                            resolved?.let { (localId, metadata) -> Triple(track.id, localId, metadata) }
                        }
                    }
                }.awaitAll().filterNotNull()
            }
        if (matched.isNotEmpty()) {
            val ts = now()
            database.withTransaction {
                database.algo.clearSpotifyImported(app.vibra.algo.SPOTIFY_TOP_SONG)
                matched.forEach { (sourceId, localId, metadata) ->
                    if (metadata != null && getSongByIdBlocking(localId) == null) insert(metadata)
                    saveSpotifyImport(SpotifyImportMap(accountId, "song", sourceId, localId, ts))
                    saveSpotifyImport(SpotifyImportMap(accountId, app.vibra.algo.SPOTIFY_TOP_SONG, sourceId, localId, ts))
                }
            }
        }
    }

    private data class ResolvedPlaylistItem(
        val position: Int,
        val track: SpotifyTrack,
        val uid: String?,
        val occurrenceIndex: Int,
        val localSongId: String?,
        val metadata: MediaMetadata?,
    )

    private suspend fun countPending(accountId: String): Int =
        dao.pendingLibraryOutbox(accountId).size + dao.pendingPlaylistOutbox(accountId).size

    private suspend fun rateLimitedOutcome(
        accountId: String,
        e: SpotifyRateLimitedException,
        processed: Int,
        imported: Int,
        unmatched: Int,
        errors: Int,
        capabilities: SpotifyWriteCapabilities,
        cursors: SpotifySyncCursors,
    ) = SpotifySyncOutcome(
        complete = false,
        needsContinuation = true,
        processed = processed,
        imported = imported,
        unmatched = unmatched,
        errors = errors,
        remainingPendingOutbound = countPending(accountId),
        rateLimitedUntilMs = now() + e.retryAfterSeconds * 1000L,
        capabilities = capabilities,
        updatedCursors = cursors,
    )

    private suspend fun sessionExpiredOutcome(
        accountId: String,
        processed: Int,
        imported: Int,
        unmatched: Int,
        errors: Int,
        capabilities: SpotifyWriteCapabilities,
        cursors: SpotifySyncCursors,
    ) = SpotifySyncOutcome(
        complete = false,
        processed = processed,
        imported = imported,
        unmatched = unmatched,
        errors = errors,
        remainingPendingOutbound = countPending(accountId),
        sessionExpired = true,
        capabilities = capabilities,
        updatedCursors = cursors,
    )

    private suspend fun continuationOutcome(
        accountId: String,
        processed: Int,
        imported: Int,
        unmatched: Int,
        errors: Int,
        capabilities: SpotifyWriteCapabilities,
        warning: String?,
        cursors: SpotifySyncCursors,
    ) = SpotifySyncOutcome(
        complete = false,
        needsContinuation = true,
        processed = processed,
        imported = imported,
        unmatched = unmatched,
        errors = errors,
        remainingPendingOutbound = countPending(accountId),
        massRemovalWarning = warning,
        capabilities = capabilities,
        updatedCursors = cursors,
    )

    companion object {
        private const val TAG = "VibraSpotifySync"
        private const val RESOLVE_CONCURRENCY = 10
        private const val FULL_SWEEP_INTERVAL_MS = 6 * 60 * 60 * 1_000L
        private const val NEGATIVE_MATCH_TTL_MS = 7 * 24 * 60 * 60 * 1_000L
        internal const val PLAYLIST_SNAPSHOT_KIND = "playlist_snapshot"

        private fun computeHeadDigest(keys: List<String>): String =
            MessageDigest.getInstance("SHA-256")
                .digest(keys.joinToString("\u0000").toByteArray())
                .joinToString("") { "%02x".format(it) }
    }
}
