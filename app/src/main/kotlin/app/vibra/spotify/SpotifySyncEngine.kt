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
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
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
import moe.rukamori.archivetune.spotify.SpotifyTrackResolveOutcome
import moe.rukamori.archivetune.spotify.SpotifyTrackScorer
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
    suspend fun resolveTrackOutcome(track: SpotifyTrack): SpotifyTrackResolveOutcome =
        SpotifyTrackResolveOutcome(metadata = resolveTrack(track), confidence = 0.85, hadTransientError = false)
    suspend fun resolveAlbum(album: SpotifyAlbum): AlbumPage?
    suspend fun resolveArtist(artist: SpotifyArtist): ArtistEntity?
}

object DefaultSpotifyExternalResolver : SpotifyExternalResolver {
    override suspend fun resolveTrack(track: SpotifyTrack): MediaMetadata? =
        resolveTrackOutcome(track).metadata

    override suspend fun resolveTrackOutcome(track: SpotifyTrack): SpotifyTrackResolveOutcome =
        SpotifyPlaybackResolver.resolveToOutcome(track, minScore = SpotifyLibraryFusion.INBOUND_TRACK_THRESHOLD)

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

/** Compact resolved-track record stored in per-playlist checkpoints across interruptions. */
@Serializable
data class SpotifyCheckpointTrack(
    val position: Int,
    val spotifyTrackId: String,
    val uid: String? = null,
    val occurrenceIndex: Int = 0,
    val localSongId: String? = null,
)

/**
 * Per-playlist resumable checkpoint persisted in DataStore (under excluded `spotify_sync_` prefix)
 * so large playlists interrupted by 429, network drops, backgrounding, or time budget resume from
 * exact `lastCompletedOffset` without losing resolved tracks or wiping local data.
 */
@Serializable
data class SpotifyPlaylistCheckpoint(
    val spotifyPlaylistId: String,
    val localPlaylistId: String? = null,
    val snapshotId: String? = null,
    val lastCompletedOffset: Int = 0,
    val expectedTotal: Int = 0,
    val resolvedItems: List<SpotifyCheckpointTrack> = emptyList(),
    val status: String = STATUS_IN_PROGRESS,
    val unmatchedCount: Int = 0,
    val errorCount: Int = 0,
    val updatedAt: Long = 0L,
) {
    companion object {
        const val STATUS_IN_PROGRESS = "IN_PROGRESS"
        const val STATUS_COMPLETED = "COMPLETED"
        const val STATUS_PARTIAL = "PARTIAL"
    }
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
    val playlistCheckpoints: Map<String, SpotifyPlaylistCheckpoint> = emptyMap(),
    val matcherVersion: Int = 0,
) {
    fun hasIncompletePlaylists(): Boolean =
        playlistCheckpoints.values.any {
            it.status == SpotifyPlaylistCheckpoint.STATUS_IN_PROGRESS ||
                it.status == SpotifyPlaylistCheckpoint.STATUS_PARTIAL
        }
}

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
    val currentPlaylist: String? = null,
)

data class SpotifySyncOutcome(
    val complete: Boolean,
    val needsContinuation: Boolean = false,
    val processed: Int = 0,
    val imported: Int = 0,
    val unmatched: Int = 0,
    val errors: Int = 0,
    val remainingPendingOutbound: Int = 0,
    val blockedOutbound: Int = 0,
    val rateLimitedUntilMs: Long = 0L,
    val sessionExpired: Boolean = false,
    val massRemovalWarning: String? = null,
    val lastError: String? = null,
    val capabilities: SpotifyWriteCapabilities = SpotifyWriteCapabilities(),
    val updatedCursors: SpotifySyncCursors,
)

/**
 * Bilateral, resumable, checkpointed, delta-first Spotify synchronization and smart
 * Spotify <-> YouTube Music fusion engine.
 */
class SpotifySyncEngine internal constructor(
    private val store: SpotifySyncStore,
    private val transport: SpotifyTransport,
    private val externalResolver: SpotifyExternalResolver = DefaultSpotifyExternalResolver,
    private val ytmMirror: YtmMirrorBridge = object : YtmMirrorBridge {},
    private val authenticatedCall: suspend (suspend () -> Unit) -> Unit = { it() },
    private val now: () -> Long = System::currentTimeMillis,
    private val resolveConcurrency: Int = RESOLVE_CONCURRENCY,
    private val drainerSearchPacingMs: Long = 150L,
) {
    constructor(
        database: MusicDatabase,
        transport: SpotifyTransport,
        externalResolver: SpotifyExternalResolver = DefaultSpotifyExternalResolver,
        ytmMirror: YtmMirrorBridge = object : YtmMirrorBridge {},
        authenticatedCall: suspend (suspend () -> Unit) -> Unit = { it() },
        now: () -> Long = System::currentTimeMillis,
    ) : this(
        store = RoomSpotifySyncStore(database),
        transport = transport,
        externalResolver = externalResolver,
        ytmMirror = ytmMirror,
        authenticatedCall = authenticatedCall,
        now = now,
    )

    private val drainer = SpotifyOutboxDrainer(store, transport, authenticatedCall, now, drainerSearchPacingMs)

    suspend fun runSync(
        accountId: String,
        cursors: SpotifySyncCursors,
        options: SpotifySyncOptions,
        onProgress: (SpotifySyncProgress) -> Unit = {},
        onCheckpointPersist: suspend (SpotifySyncCursors) -> Unit = {},
    ): SpotifySyncOutcome {
        val startedAt = now()
        val syncId = startedAt
        var currentCursors = cursors
        var processed = 0
        var imported = 0
        var unmatched = 0
        var errors = 0
        var lastError: String? = null
        var capabilities = SpotifyWriteCapabilities()
        var massRemovalWarning: String? = null

        fun budgetExceeded(): Boolean = options.timeBudgetMs > 0 && (now() - startedAt) >= options.timeBudgetMs

        fun report(phase: String, total: Int = 0, currentPlaylist: String? = null) {
            onProgress(SpotifySyncProgress(phase, processed, total, imported, unmatched, errors, currentPlaylist))
        }

        suspend fun persistCursors(updated: SpotifySyncCursors) {
            currentCursors = updated
            runCatching { onCheckpointPersist(updated) }
                .onFailure { if (it is CancellationException) throw it }
        }

        // One-time anti-cover matcher upgrade: purge stale low-confidence & negative track cache entries
        // so previously mis-matched cover tracks self-heal on next sync without ever deleting user songs/playlists.
        if (currentCursors.matcherVersion < CURRENT_MATCHER_VERSION) {
            store.invalidateLowConfidenceTrackMatches(SpotifyTrackScorer.SONG_MIN_THRESHOLD)
            persistCursors(currentCursors.copy(matcherVersion = CURRENT_MATCHER_VERSION))
        }

        if (options.forceFullSweep) {
            store.clearNegativeMatchCache()
        }

        // ── Step 1: Drain Outbound Queues First (Drain-Before-Pull) ──────
        if (options.bilateralEnabled) {
            report("pushing")
            val drainResult = drainer.drain(accountId)
            capabilities = drainResult.capabilities
            if (drainResult.lastError != null) lastError = drainResult.lastError
            if (drainResult.sessionExpired) {
                return SpotifySyncOutcome(
                    complete = false,
                    sessionExpired = true,
                    remainingPendingOutbound = drainResult.remainingPending,
                    blockedOutbound = drainResult.blockedCount,
                    lastError = lastError,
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
                    blockedOutbound = drainResult.blockedCount,
                    lastError = lastError,
                    capabilities = capabilities,
                    updatedCursors = currentCursors,
                )
            }
        }

        val ytmSignedIn = runCatching { ytmMirror.isYtmSignedIn() }.getOrDefault(false)
        val protectionSince = startedAt - SpotifyOutboxDrainer.PROPAGATION_WINDOW_MS

        // ── Step 2: One-time Retroactive Duplicate Playlist Cleanup ──────
        if (options.syncPlaylists && !currentCursors.retroactiveFusionDone) {
            val retroOk =
                runCatching { runRetroactivePlaylistFusion(accountId, protectionSince) }
                    .onFailure { if (it is CancellationException) throw it }
                    .isSuccess
            if (retroOk) {
                persistCursors(currentCursors.copy(retroactiveFusionDone = true))
            }
        }

        val resolveGate = Semaphore(resolveConcurrency.coerceIn(1, MAX_RESOLVE_CONCURRENCY))
        val trackMatchCache = ConcurrentHashMap<String, SpotifyMatchCache>()
        store.allMatchesForKind(SpotifyMatchCache.KIND_TRACK).forEach { trackMatchCache[it.sourceId] = it }

        // ── Step 3: Playlists First (Page-by-Page Checkpointed & Resumable) ──
        if (options.syncPlaylists) {
            report("playlists")
            try {
                val plOutcome =
                    syncPlaylists(
                        accountId = accountId,
                        syncId = syncId,
                        protectionSince = protectionSince,
                        ytmSignedIn = ytmSignedIn,
                        cursors = currentCursors,
                        options = options,
                        gate = resolveGate,
                        trackMatchCache = trackMatchCache,
                        budgetExceeded = ::budgetExceeded,
                        onCursorCheckpoint = { updated -> persistCursors(updated) },
                        onPlaylistProgress = { progressProcessed, progressTotal, progressImported, progressUnmatched, playlistName ->
                            onProgress(
                                SpotifySyncProgress(
                                    phase = "playlists",
                                    processed = processed + progressProcessed,
                                    total = progressTotal,
                                    imported = imported + progressImported,
                                    unmatched = unmatched + progressUnmatched,
                                    errors = errors,
                                    currentPlaylist = playlistName,
                                ),
                            )
                        },
                    )
                processed += plOutcome.processed
                imported += plOutcome.imported
                unmatched += plOutcome.unmatched
                errors += plOutcome.errors
                currentCursors = plOutcome.updatedCursors
                plOutcome.massRemovalWarning?.let { massRemovalWarning = it }
                safeLogInfo(
                    "playlists done: processed=${plOutcome.processed} imported=${plOutcome.imported} unmatched=${plOutcome.unmatched} errors=${plOutcome.errors} cont=${plOutcome.needsContinuation}",
                )
                if (plOutcome.needsContinuation) {
                    return continuationOutcome(accountId, processed, imported, unmatched, errors, capabilities, massRemovalWarning, lastError, currentCursors)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SpotifyRateLimitedException) {
                safeLogWarn("playlists rate-limited (${e.retryAfterSeconds}s)")
                return rateLimitedOutcome(accountId, e, processed, imported, unmatched, errors, capabilities, currentCursors)
            } catch (e: Spotify.SpotifyException) {
                if (e.statusCode == 401) {
                    return sessionExpiredOutcome(accountId, processed, imported, unmatched, errors, capabilities, currentCursors)
                }
                errors++
                lastError = "playlists_http_${e.statusCode}"
                safeLogWarn("playlists failed (http=${e.statusCode})")
                Timber.w("Spotify playlists sync failed (%s)", e.statusCode)
            } catch (e: Exception) {
                errors++
                lastError = "playlists_${e.javaClass.simpleName}"
                safeLogWarn("playlists failed (${e.javaClass.simpleName})")
                Timber.w("Spotify playlists sync failed (%s)", e.javaClass.simpleName)
            }
        }

        if (budgetExceeded()) {
            return continuationOutcome(accountId, processed, imported, unmatched, errors, capabilities, massRemovalWarning, lastError, currentCursors)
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
            safeLogInfo(
                "artists done: processed=${artistOutcome.processed} imported=${artistOutcome.imported} unmatched=${artistOutcome.unmatched} errors=${artistOutcome.errors}",
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: SpotifyRateLimitedException) {
            safeLogWarn("artists rate-limited (${e.retryAfterSeconds}s)")
            return rateLimitedOutcome(accountId, e, processed, imported, unmatched, errors, capabilities, currentCursors)
        } catch (e: Spotify.SpotifyException) {
            if (e.statusCode == 401) {
                return sessionExpiredOutcome(accountId, processed, imported, unmatched, errors, capabilities, currentCursors)
            }
            errors++
            lastError = "artists_http_${e.statusCode}"
            safeLogWarn("artists failed (http=${e.statusCode})")
            Timber.w("Spotify artists sync failed (%s)", e.statusCode)
        } catch (e: Exception) {
            errors++
            lastError = "artists_${e.javaClass.simpleName}"
            safeLogWarn("artists failed (${e.javaClass.simpleName})")
            Timber.w("Spotify artists sync failed (%s)", e.javaClass.simpleName)
        }

        if (budgetExceeded()) {
            return continuationOutcome(accountId, processed, imported, unmatched, errors, capabilities, massRemovalWarning, lastError, currentCursors)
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
            safeLogInfo(
                "albums done: processed=${albumOutcome.processed} imported=${albumOutcome.imported} unmatched=${albumOutcome.unmatched} errors=${albumOutcome.errors}",
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: SpotifyRateLimitedException) {
            safeLogWarn("albums rate-limited (${e.retryAfterSeconds}s)")
            return rateLimitedOutcome(accountId, e, processed, imported, unmatched, errors, capabilities, currentCursors)
        } catch (e: Spotify.SpotifyException) {
            if (e.statusCode == 401) {
                return sessionExpiredOutcome(accountId, processed, imported, unmatched, errors, capabilities, currentCursors)
            }
            errors++
            lastError = "albums_http_${e.statusCode}"
            safeLogWarn("albums failed (http=${e.statusCode})")
            Timber.w("Spotify albums sync failed (%s)", e.statusCode)
        } catch (e: Exception) {
            errors++
            lastError = "albums_${e.javaClass.simpleName}"
            safeLogWarn("albums failed (${e.javaClass.simpleName})")
            Timber.w("Spotify albums sync failed (%s)", e.javaClass.simpleName)
        }

        if (budgetExceeded()) {
            return continuationOutcome(accountId, processed, imported, unmatched, errors, capabilities, massRemovalWarning, lastError, currentCursors)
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
                    onCursorCheckpoint = { checkpoint -> persistCursors(checkpoint) },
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
            safeLogInfo(
                "likes done: processed=${likesOutcome.processed} imported=${likesOutcome.imported} unmatched=${likesOutcome.unmatched} errors=${likesOutcome.errors} cont=${likesOutcome.needsContinuation} resumeOffset=${currentCursors.likedResumeOffset}",
            )
            if (likesOutcome.needsContinuation) {
                return continuationOutcome(accountId, processed, imported, unmatched, errors, capabilities, massRemovalWarning, lastError, currentCursors)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SpotifyRateLimitedException) {
            safeLogWarn("likes rate-limited (${e.retryAfterSeconds}s)")
            return rateLimitedOutcome(accountId, e, processed, imported, unmatched, errors, capabilities, currentCursors)
        } catch (e: Spotify.SpotifyException) {
            if (e.statusCode == 401) {
                return sessionExpiredOutcome(accountId, processed, imported, unmatched, errors, capabilities, currentCursors)
            }
            errors++
            lastError = "likes_http_${e.statusCode}"
            safeLogWarn("likes failed (http=${e.statusCode})")
            Timber.w("Spotify liked songs sync failed (%s)", e.statusCode)
        } catch (e: Exception) {
            errors++
            lastError = "likes_${e.javaClass.simpleName}"
            safeLogWarn("likes failed (${e.javaClass.simpleName})")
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
                if (postDrain.lastError != null) lastError = postDrain.lastError
                if (postDrain.rateLimitedUntilMs > now()) {
                    postRateLimitedUntil = postDrain.rateLimitedUntilMs
                }
            }
        }

        val hasIncompleteCheckpoints = currentCursors.likedResumeOffset > 0 || currentCursors.hasIncompletePlaylists()
        return SpotifySyncOutcome(
            complete = errors == 0 && massRemovalWarning == null && !postSessionExpired && postRateLimitedUntil == 0L && !hasIncompleteCheckpoints,
            needsContinuation = postRateLimitedUntil > now() || hasIncompleteCheckpoints,
            processed = processed,
            imported = imported,
            unmatched = unmatched,
            errors = errors,
            remainingPendingOutbound = countPending(accountId),
            blockedOutbound = countBlocked(accountId),
            rateLimitedUntilMs = postRateLimitedUntil,
            sessionExpired = postSessionExpired,
            capabilities = capabilities,
            massRemovalWarning = massRemovalWarning,
            lastError = lastError,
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

    private data class TrackResolution(
        val localSongId: String? = null,
        val metadata: MediaMetadata? = null,
        val hadTransientError: Boolean = false,
    )

    // ── Best-Effort Batched ISRC Enrichment ──────────────────────────────

    private suspend fun enrichTracksWithIsrcIfHelpful(
        tracks: List<SpotifyTrack>,
        trackMatchCache: ConcurrentHashMap<String, SpotifyMatchCache>,
        isrcDisabled: java.util.concurrent.atomic.AtomicBoolean,
    ): List<SpotifyTrack> {
        if (isrcDisabled.get() || tracks.isEmpty()) return tracks
        val missingIsrcIds =
            tracks
                .asSequence()
                .filter { !it.isLocal && it.id.isNotBlank() && it.isrc.isNullOrBlank() && trackMatchCache[it.id]?.localId == null }
                .map { it.id }
                .distinct()
                .toList()
        if (missingIsrcIds.isEmpty()) return tracks

        val enrichedById = HashMap<String, SpotifyTrack>()
        for (chunk in missingIsrcIds.chunked(50)) {
            val result =
                runCatching {
                    var fetched: List<SpotifyTrack> = emptyList()
                    authenticatedCall {
                        fetched = transport.tracksByIds(chunk).getOrThrow()
                    }
                    fetched
                }
            val failure = result.exceptionOrNull()
            if (failure is CancellationException) throw failure
            if (failure != null) {
                // Never stall or fail import on optional ISRC enrichment (e.g. REST 403/429).
                isrcDisabled.set(true)
                break
            }
            val list = result.getOrDefault(emptyList())
            if (list.isEmpty()) {
                isrcDisabled.set(true)
                break
            }
            list.forEach { t ->
                if (t.id.isNotBlank() && !t.isrc.isNullOrBlank()) {
                    enrichedById[t.id] = t
                }
            }
        }
        if (enrichedById.isEmpty()) return tracks
        return tracks.map { track ->
            val extra = enrichedById[track.id]
            if (extra?.externalIds != null && track.externalIds == null) {
                track.copy(externalIds = extra.externalIds)
            } else {
                track
            }
        }
    }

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
        var fetchTruncated = false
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
            if (rawCount <= 0) {
                if (total > 0 && offset < total) fetchTruncated = true
                break
            }
            remoteArtists += pageItems
            offset += rawCount
            if (total > 0 && offset >= total) break
        }
        val distinctArtists = remoteArtists.distinctBy { it.id }
        val prevCount = store.countRemoteStatesInScope(accountId, SpotifyRemoteState.KIND_ARTIST, "")
        if (SpotifyLibraryFusion.isNonEmptyGuardTriggered(prevCount, distinctArtists.size) && !options.confirmMassRemovals) {
            return CategoryResult(massRemovalWarning = "artists")
        }

        val localArtistCandidates =
            store.catalogArtistEntities()
                .filter { !it.isLocal && it.isYouTubeArtist }
                .map { SpotifyLibraryFusion.LocalArtistCandidate(it.id, it.name) }

        var processed = 0
        var imported = 0
        var unmatched = 0
        val errorCount = AtomicInteger(if (fetchTruncated) 1 else 0)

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
        store.withTransaction {
            for ((idx, artist, localId) in resolved) {
                processed++
                if (localId == null) {
                    unmatched++
                    continue
                }
                if (!isLibraryItemProtected(accountId, SpotifyRemoteState.KIND_ARTIST, localId, protectionSince)) {
                    val existing = getArtistById(localId)
                    if (existing != null && existing.bookmarkedAt == null) {
                        updateArtist(existing.copy(bookmarkedAt = nowLdt, lastUpdateTime = nowLdt))
                    }
                }
                upsertRemoteState(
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
        if (errors == 0 && !fetchTruncated) {
            val stale = store.staleRemoteStatesInScope(accountId, SpotifyRemoteState.KIND_ARTIST, "", syncId)
            val removable = stale.filterNot { store.isLibraryItemProtected(accountId, SpotifyRemoteState.KIND_ARTIST, it.localId, protectionSince) }
            if (SpotifyLibraryFusion.isSuspiciousMassRemoval(prevCount, removable.size) && !options.confirmMassRemovals) {
                warning = "artists"
            } else {
                val mirrorToYtm = mutableListOf<String>()
                store.withTransaction {
                    for (row in removable) {
                        deleteRemoteState(accountId, SpotifyRemoteState.KIND_ARTIST, "", row.remoteKey)
                        if (hasAnyRemoteStateForLocal(SpotifyRemoteState.KIND_ARTIST, row.localId)) continue
                        deleteSpotifyImportForAccount(accountId, "artist", row.localId)
                        if (ytmSignedIn && options.mirrorRemovals) {
                            mirrorToYtm += row.localId
                        } else if (!ytmSignedIn) {
                            getArtistById(row.localId)?.takeIf { it.bookmarkedAt != null }?.let { artist ->
                                updateArtist(artist.copy(bookmarkedAt = null, lastUpdateTime = nowLdt))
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
        val cached = store.matchBySource(SpotifyMatchCache.KIND_ARTIST, artist.id)
        if (cached != null) {
            if (cached.localId != null && store.getArtistById(cached.localId) != null) return cached.localId
            if (cached.localId == null && cached.unmatchedUntil > ts) return null
        }

        SpotifyLibraryFusion.findLocalArtistMatch(artist, localCandidates)?.let { match ->
            store.upsertMatch(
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
            store.withTransaction {
                if (getArtistById(resolved.id) == null) insertArtist(resolved)
                upsertMatch(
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

        store.upsertMatch(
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
        var expectedTotal = -1
        var headDigest = ""
        var pagesFetched = 0
        var fetchTruncated = false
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
            if (offset == 0) {
                headDigest = computeHeadDigest(pageItems.map { (a, added) -> "${a.id}|${added.orEmpty()}" })
            }
            if (total > 0) {
                if (expectedTotal > 0 && total != expectedTotal) {
                    fetchTruncated = true
                } else if (expectedTotal <= 0) {
                    expectedTotal = total
                }
            }
            if (rawCount <= 0) {
                val effectiveTotal = if (total > 0) total else expectedTotal
                if (effectiveTotal > 0 && offset < effectiveTotal) fetchTruncated = true
                break
            }
            pagesFetched++
            remoteAlbums += pageItems
            offset += rawCount
            if (total > 0 && offset >= total) break
        }
        val distinctAlbums = remoteAlbums.distinctBy { it.first.id }
        val prevCount = store.countRemoteStatesInScope(accountId, SpotifyRemoteState.KIND_ALBUM, "")
        if (SpotifyLibraryFusion.isNonEmptyGuardTriggered(prevCount, distinctAlbums.size) && !options.confirmMassRemovals) {
            return CategoryResult(massRemovalWarning = "albums")
        }

        val localAlbumCandidates =
            store.catalogAlbumEntities()
                .filter { !it.isLocal && it.songCount > 0 }
                .map { album ->
                    val artistName = store.albumArtistEntities(album.id).firstOrNull()?.name.orEmpty()
                    SpotifyLibraryFusion.LocalAlbumCandidate(album.id, album.title, artistName, album.year)
                }

        var processed = 0
        var imported = 0
        var unmatched = 0
        val errorCount = AtomicInteger(if (fetchTruncated) 1 else 0)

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
        store.withTransaction {
            for ((idx, albumPair, localId) in resolved) {
                val (album, addedAt) = albumPair
                processed++
                if (localId == null) {
                    unmatched++
                    continue
                }
                if (!isLibraryItemProtected(accountId, SpotifyRemoteState.KIND_ALBUM, localId, protectionSince)) {
                    val existing = libraryAlbumEntity(localId)
                    if (existing != null && existing.bookmarkedAt == null) {
                        val bookmarked = SpotifyLibraryFusion.parseIsoToLocalDateTime(addedAt) ?: nowLdt
                        updateAlbum(existing.copy(bookmarkedAt = bookmarked, lastUpdateTime = nowLdt))
                    }
                }
                upsertRemoteState(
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
        if (errors == 0 && !fetchTruncated) {
            val stale = store.staleRemoteStatesInScope(accountId, SpotifyRemoteState.KIND_ALBUM, "", syncId)
            val removable = stale.filterNot { store.isLibraryItemProtected(accountId, SpotifyRemoteState.KIND_ALBUM, it.localId, protectionSince) }
            if (removable.isNotEmpty() && pagesFetched > 1 && headDigest.isNotEmpty()) {
                var freshHeadTotal = -1
                var freshHeadDigest = ""
                authenticatedCall {
                    val headPage = transport.myAlbums(limit = 50, offset = 0).getOrThrow()
                    freshHeadTotal = headPage.total
                    freshHeadDigest = computeHeadDigest(headPage.items.map { "${it.album.id}|${it.addedAt.orEmpty()}" })
                }
                if ((expectedTotal > 0 && freshHeadTotal != expectedTotal) || freshHeadDigest != headDigest) {
                    fetchTruncated = true
                }
            }
            if (!fetchTruncated) {
                if (SpotifyLibraryFusion.isSuspiciousMassRemoval(prevCount, removable.size) && !options.confirmMassRemovals) {
                    warning = "albums"
                } else {
                    val mirrorToYtm = mutableListOf<String>()
                    store.withTransaction {
                        for (row in removable) {
                            deleteRemoteState(accountId, SpotifyRemoteState.KIND_ALBUM, "", row.remoteKey)
                            if (hasAnyRemoteStateForLocal(SpotifyRemoteState.KIND_ALBUM, row.localId)) continue
                            if (ytmSignedIn && options.mirrorRemovals) {
                                mirrorToYtm += row.localId
                            } else if (!ytmSignedIn) {
                                libraryAlbumEntity(row.localId)?.takeIf { it.bookmarkedAt != null }?.let { album ->
                                    updateAlbum(album.copy(bookmarkedAt = null, lastUpdateTime = nowLdt))
                                }
                            }
                        }
                    }
                    mirrorToYtm.forEach { ytmMirror.mirrorUnsaveAlbum(it) }
                }
            }
        }

        return CategoryResult(processed = processed, imported = imported, unmatched = unmatched, errors = errors, massRemovalWarning = warning)
    }

    private suspend fun resolveAlbumToLocalId(
        album: SpotifyAlbum,
        localCandidates: List<SpotifyLibraryFusion.LocalAlbumCandidate>,
    ): String? {
        val ts = now()
        val cached = store.matchBySource(SpotifyMatchCache.KIND_ALBUM, album.id)
        if (cached != null) {
            if (cached.localId != null && store.libraryAlbumEntity(cached.localId) != null) return cached.localId
            if (cached.localId == null && cached.unmatchedUntil > ts) return null
        }

        SpotifyLibraryFusion.findLocalAlbumMatch(album, localCandidates)?.let { match ->
            store.upsertMatch(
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
            store.withTransaction {
                if (libraryAlbumEntity(page.album.browseId) == null) {
                    insertAlbumPage(page)
                }
                upsertMatch(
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

        store.upsertMatch(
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
        onCursorCheckpoint: suspend (SpotifySyncCursors) -> Unit,
        onPageProgress: (processed: Int, total: Int, imported: Int, unmatched: Int) -> Unit,
    ): CategoryResult {
        val prevCount = store.countRemoteStatesInScope(accountId, SpotifyRemoteState.KIND_LIKED_TRACK, "")
        var offset = if (options.forceFullSweep) 0 else cursors.likedResumeOffset.coerceAtLeast(0)
        val resumedFromCheckpoint = offset > 0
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
        var sweepUnstable = false
        var pagesFetched = 0
        var freshTotalObserved = offset
        val isrcDisabled = java.util.concurrent.atomic.AtomicBoolean(false)

        val localSongsSnapshot = store.allNonLocalSongsSnapshot()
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
            } else if (pageTotal > 0) {
                if (pendingTotal > 0 && pageTotal != pendingTotal) {
                    // List mutated mid-sweep: offset pagination may have shifted items across page boundaries.
                    sweepUnstable = true
                } else if (pendingTotal <= 0) {
                    pendingTotal = pageTotal
                }
            }

            if (rawCount <= 0) {
                // Guard: if Spotify claimed more items remain (offset < pendingTotal), do NOT treat as complete sweep!
                val truncated = pendingTotal > 0 && offset < pendingTotal
                if (truncated) {
                    errorCount.incrementAndGet()
                    completeSweep = false
                } else {
                    completeSweep = errorCount.get() == 0 && !sweepUnstable
                }
                break
            }

            pagesFetched++

            freshTotalObserved += pageItems.size
            val enrichedTracks = enrichTracksWithIsrcIfHelpful(pageItems.map { it.first }, trackMatchCache, isrcDisabled)
            val enrichedPairs = pageItems.indices.map { i -> enrichedTracks[i] to pageItems[i].second }

            val pageResolved =
                supervisorScope {
                    enrichedPairs.mapIndexed { idxInPage, (track, addedAt) ->
                        async {
                            gate.withPermit {
                                currentCoroutineContext().ensureActive()
                                val resolution =
                                    runCatching {
                                        resolveTrackToLocal(accountId, track, localSongsSnapshot, trackMatchCache, knownLocalSongIds)
                                    }.getOrElse { err ->
                                        if (err is CancellationException) throw err
                                        TrackResolution(hadTransientError = true)
                                    }
                                if (resolution.hadTransientError) {
                                    errorCount.incrementAndGet()
                                }
                                Triple(offset + idxInPage, track to addedAt, resolution)
                            }
                        }
                    }.awaitAll()
                }

            val ts = now()
            val fallbackTime = LocalDateTime.now()
            store.withTransaction {
                for ((globalPos, trackPair, resolution) in pageResolved) {
                    val (track, addedAt) = trackPair
                    processed++
                    val localId = resolution.localSongId
                    if (localId == null) {
                        if (!resolution.hadTransientError) unmatched++
                        continue
                    }
                    val metadata = resolution.metadata
                    if (metadata != null && !songExists(localId)) {
                        insertSongMetadata(metadata)
                        knownLocalSongIds.add(localId)
                    }
                    val isProtected = isLibraryItemProtected(accountId, SpotifyRemoteState.KIND_LIKED_TRACK, localId, protectionSince)
                    if (!isProtected) {
                        val stored = getSongEntity(localId)
                        if (stored != null) {
                            val likedTime =
                                SpotifyLibraryFusion.parseIsoToLocalDateTime(addedAt)
                                    ?: stored.likedDate
                                    ?: fallbackTime.minusNanos(globalPos.toLong() * 1_000_000L)
                            if (!stored.liked || stored.inLibrary == null) {
                                updateSong(
                                    stored.copy(
                                        liked = true,
                                        likedDate = stored.likedDate ?: likedTime,
                                        inLibrary = stored.inLibrary ?: likedTime,
                                    ),
                                )
                            }
                        }
                    }
                    upsertRemoteState(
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
                completeSweep = errorCount.get() == 0 && !sweepUnstable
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
            val stale = store.staleRemoteStatesInScope(accountId, SpotifyRemoteState.KIND_LIKED_TRACK, "", sweepSyncId)
            val removable = stale.filterNot { store.isLibraryItemProtected(accountId, SpotifyRemoteState.KIND_LIKED_TRACK, it.localId, protectionSince) }
            if (removable.isNotEmpty() && (pagesFetched > 1 || resumedFromCheckpoint) && pendingHeadDigest.isNotEmpty()) {
                var headTotal = -1
                var headDigest = ""
                authenticatedCall {
                    val headPage = transport.likedSongs(limit = 50, offset = 0).getOrThrow()
                    val headItems = headPage.items.filterNot { it.track.isLocal }.map { "${it.track.id}|${it.addedAt.orEmpty()}" }
                    headTotal = headPage.total
                    headDigest = computeHeadDigest(headItems)
                }
                if ((pendingTotal > 0 && headTotal != pendingTotal) || headDigest != pendingHeadDigest) {
                    sweepUnstable = true
                    completeSweep = false
                }
            }
            if (completeSweep) {
                if (SpotifyLibraryFusion.isSuspiciousMassRemoval(prevCount, removable.size) && !options.confirmMassRemovals) {
                    warning = "likes"
                } else {
                    val mirrorToYtm = mutableListOf<String>()
                    store.withTransaction {
                        for (row in removable) {
                            deleteRemoteState(accountId, SpotifyRemoteState.KIND_LIKED_TRACK, "", row.remoteKey)
                            // Preserve local liked state while another Spotify edition/account still maps to the same song.
                            if (hasAnyRemoteStateForLocal(SpotifyRemoteState.KIND_LIKED_TRACK, row.localId)) {
                                continue
                            }
                            deleteSpotifyImportForAccount(accountId, "liked", row.localId)
                            if (ytmSignedIn && options.mirrorRemovals) {
                                mirrorToYtm += row.localId
                            } else if (!ytmSignedIn) {
                                getSongEntity(row.localId)?.let { song ->
                                    updateSong(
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
            } else if (sweepUnstable) {
                // Restart from offset 0 on next pass rather than applying removals from a shifted snapshot.
                workingCursors.copy(
                    likedResumeOffset = 0,
                    activeLikesSweepSyncId = 0L,
                    pendingLikesTotal = -1,
                    pendingLikesHeadDigest = "",
                )
            } else if (pendingTotal > 0 && offset < pendingTotal) {
                // Keep checkpoint offset when truncated mid-sweep so next run continues from where it stopped!
                workingCursors.copy(likedResumeOffset = offset)
            } else {
                workingCursors.copy(
                    likedResumeOffset = 0,
                    activeLikesSweepSyncId = 0L,
                )
            }
        onCursorCheckpoint(updatedCursors)

        return CategoryResult(
            processed = processed,
            imported = imported,
            unmatched = unmatched,
            errors = errors,
            needsContinuation = sweepUnstable || updatedCursors.likedResumeOffset > 0,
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
    ): TrackResolution {
        if (track.id.isBlank() || track.isLocal) return TrackResolution()
        val ts = now()

        val cached = trackMatchCache[track.id] ?: store.matchBySource(SpotifyMatchCache.KIND_TRACK, track.id)?.also {
            trackMatchCache[track.id] = it
        }
        if (cached != null) {
            val cachedLocalId = cached.localId
            if (cachedLocalId != null) {
                if (cachedLocalId in knownLocalSongIds || store.songExists(cachedLocalId)) {
                    knownLocalSongIds.add(cachedLocalId)
                    return TrackResolution(localSongId = cachedLocalId, metadata = null)
                }
            }
            if (cachedLocalId == null && cached.unmatchedUntil > ts) {
                return TrackResolution()
            }
        }

        store.spotifyImport(accountId, "song", track.id)?.let { mapped ->
            if (mapped.localId in knownLocalSongIds || store.songExists(mapped.localId)) {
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
                store.upsertMatch(entry)
                trackMatchCache[track.id] = entry
                return TrackResolution(localSongId = mapped.localId, metadata = null)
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
            store.upsertMatch(entry)
            trackMatchCache[track.id] = entry
            knownLocalSongIds.add(match.id)
            return TrackResolution(localSongId = match.id, metadata = null)
        }

        val outcome = externalResolver.resolveTrackOutcome(track)
        val metadata = outcome.metadata
        if (metadata != null) {
            val entry =
                SpotifyMatchCache(
                    sourceKind = SpotifyMatchCache.KIND_TRACK,
                    sourceId = track.id,
                    localId = metadata.id,
                    confidence = outcome.confidence.coerceAtLeast(SpotifyLibraryFusion.INBOUND_TRACK_THRESHOLD),
                    unmatchedUntil = 0L,
                    updatedAt = ts,
                )
            store.upsertMatch(entry)
            trackMatchCache[track.id] = entry
            return TrackResolution(localSongId = metadata.id, metadata = metadata)
        }

        // CRITICAL: Never poison 7-day negative match cache on transient network/429/timeout errors!
        if (outcome.hadTransientError) {
            return TrackResolution(hadTransientError = true)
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
        store.upsertMatch(miss)
        trackMatchCache[track.id] = miss
        return TrackResolution()
    }

    // ── Playlists (Page-by-Page Checkpointed, Smart Fusion & Scoped 3-Way Reconciliation) ──

    private suspend fun syncPlaylists(
        accountId: String,
        syncId: Long,
        protectionSince: Long,
        ytmSignedIn: Boolean,
        cursors: SpotifySyncCursors,
        options: SpotifySyncOptions,
        gate: Semaphore,
        trackMatchCache: ConcurrentHashMap<String, SpotifyMatchCache>,
        budgetExceeded: () -> Boolean,
        onCursorCheckpoint: suspend (SpotifySyncCursors) -> Unit,
        onPlaylistProgress: (processed: Int, total: Int, imported: Int, unmatched: Int, playlistName: String) -> Unit,
    ): CategoryResult {
        var workingCursors = cursors
        val remotePlaylists = mutableListOf<SpotifyPlaylist>()
        var offset = 0
        var expectedListTotal = -1
        var listHeadDigest = ""
        var listPagesFetched = 0
        var listTruncated = false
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
            if (offset == 0) {
                listHeadDigest = computeHeadDigest(pageItems.map { it.id })
            }
            if (total > 0) {
                if (expectedListTotal > 0 && total != expectedListTotal) {
                    listTruncated = true
                } else if (expectedListTotal <= 0) {
                    expectedListTotal = total
                }
            }
            if (rawCount <= 0) {
                val effectiveTotal = if (total > 0) total else expectedListTotal
                if (effectiveTotal > 0 && offset < effectiveTotal) listTruncated = true
                break
            }
            listPagesFetched++
            remotePlaylists += pageItems
            offset += rawCount
            if (total > 0 && offset >= total) break
        }
        val distinctPlaylists = remotePlaylists.distinctBy { it.id }
        val prevActiveCount = store.activeLinkedLocalPlaylistIds(accountId).size
        safeLogInfo("syncPlaylists fetched remoteCount=${distinctPlaylists.size} prevActiveCount=$prevActiveCount truncated=$listTruncated")
        if (
            !options.confirmMassRemovals &&
            distinctPlaylists.isEmpty() &&
            SpotifyLibraryFusion.isSuspiciousPlaylistListRemoval(
                prevActiveCount = prevActiveCount,
                freshCount = 0,
                removableCount = prevActiveCount,
            )
        ) {
            safeHealthWarn("Spotify syncPlaylists anti-wipe blocked empty response (prevActive=$prevActiveCount)")
            return CategoryResult(
                processed = 0,
                imported = 0,
                unmatched = 0,
                errors = 0,
                massRemovalWarning = "playlists",
                updatedCursors = workingCursors,
            )
        }

        val localSongsSnapshot = store.allNonLocalSongsSnapshot()
        val knownLocalSongIds = ConcurrentHashMap.newKeySet<String>().apply { localSongsSnapshot.forEach { add(it.id) } }
        val isrcDisabled = java.util.concurrent.atomic.AtomicBoolean(false)

        var processed = 0
        var imported = 0
        var unmatched = 0
        val errorCount = AtomicInteger(if (listTruncated) 1 else 0)
        var warning: String? = null

        suspend fun savePlaylistCheckpoint(checkpoint: SpotifyPlaylistCheckpoint) {
            val nextMap = workingCursors.playlistCheckpoints.toMutableMap()
            nextMap[checkpoint.spotifyPlaylistId] = checkpoint
            workingCursors = workingCursors.copy(playlistCheckpoints = nextMap)
            onCursorCheckpoint(workingCursors)
        }

        suspend fun clearPlaylistCheckpoint(spotifyPlaylistId: String) {
            if (spotifyPlaylistId !in workingCursors.playlistCheckpoints) return
            val nextMap = workingCursors.playlistCheckpoints.toMutableMap()
            nextMap.remove(spotifyPlaylistId)
            workingCursors = workingCursors.copy(playlistCheckpoints = nextMap)
            onCursorCheckpoint(workingCursors)
        }

        val expectedTrackTotals =
            IntArray(distinctPlaylists.size) { i ->
                (distinctPlaylists[i].tracks?.total ?: 0).coerceAtLeast(0)
            }

        for ((playlistIndex, source) in distinctPlaylists.withIndex()) {
            currentCoroutineContext().ensureActive()
            if (budgetExceeded()) {
                return CategoryResult(
                    processed = processed,
                    imported = imported,
                    unmatched = unmatched,
                    errors = errorCount.get(),
                    needsContinuation = true,
                    massRemovalWarning = warning,
                    updatedCursors = workingCursors,
                )
            }

            val existingLink = store.playlistLinkBySpotifyId(accountId, source.id)
            if (existingLink?.unlinkedByUser == true) {
                expectedTrackTotals[playlistIndex] = 0
                clearPlaylistCheckpoint(source.id)
                continue
            }

            val writable = source.owner?.id == accountId || source.collaborative
            val remoteTrackCount = source.tracks?.total ?: -1
            val existingLocal = existingLink?.let { store.getPlaylistById(it.localPlaylistId) }
            val existingCheckpoint = workingCursors.playlistCheckpoints[source.id]
            val checkpointIncomplete =
                existingCheckpoint != null &&
                    (existingCheckpoint.status == SpotifyPlaylistCheckpoint.STATUS_IN_PROGRESS ||
                        existingCheckpoint.status == SpotifyPlaylistCheckpoint.STATUS_PARTIAL)

            val canSkipTracks =
                !options.forceFullSweep &&
                    !checkpointIncomplete &&
                    existingLink != null &&
                    existingLocal != null &&
                    (existingLocal.songCount > 0 || remoteTrackCount == 0) &&
                    !source.snapshotId.isNullOrBlank() &&
                    existingLink.snapshotId == source.snapshotId &&
                    (remoteTrackCount < 0 || existingLink.lastSyncedTrackCount == remoteTrackCount) &&
                    existingLocal.playlist.name == source.name
            if (canSkipTracks) {
                expectedTrackTotals[playlistIndex] = 0
                store.upsertPlaylistLink(
                    existingLink.copy(
                        writable = writable,
                        lastSeenSyncId = syncId,
                        updatedAt = now(),
                    ),
                )
                continue
            }

            // Determine whether to resume an IN_PROGRESS playlist checkpoint from exact offset.
            val resumableCheckpoint =
                existingCheckpoint?.takeIf { cp ->
                    !options.forceFullSweep &&
                        cp.status == SpotifyPlaylistCheckpoint.STATUS_IN_PROGRESS &&
                        cp.lastCompletedOffset > 0 &&
                        (cp.snapshotId.isNullOrBlank() ||
                            source.snapshotId.isNullOrBlank() ||
                            cp.snapshotId == source.snapshotId)
                }

            var itemOffset = resumableCheckpoint?.lastCompletedOffset ?: 0
            val initialResumeOffset = itemOffset
            var expectedTotal =
                resumableCheckpoint?.expectedTotal?.coerceAtLeast(remoteTrackCount.coerceAtLeast(0))
                    ?: remoteTrackCount.coerceAtLeast(0)
            var playlistProcessedThisRun = 0
            expectedTrackTotals[playlistIndex] = (expectedTotal - initialResumeOffset).coerceAtLeast(0)
            onPlaylistProgress(
                processed,
                expectedTrackTotals.sum().coerceAtLeast(processed),
                imported,
                unmatched,
                source.name,
            )
            val accumulatedItems =
                resumableCheckpoint?.resolvedItems?.toMutableList() ?: mutableListOf()
            val occurrenceCounter = HashMap<String, Int>()
            for (saved in accumulatedItems) {
                occurrenceCounter[saved.spotifyTrackId] =
                    maxOf(occurrenceCounter.getOrDefault(saved.spotifyTrackId, 0), saved.occurrenceIndex + 1)
            }
            var playlistErrors = resumableCheckpoint?.errorCount ?: 0
            var playlistUnmatched = resumableCheckpoint?.unmatchedCount ?: 0
            var totalObservedItems = accumulatedItems.size
            var fetchIncomplete = false
            var hitBudgetMidPlaylist = false

            // Resolve or reuse checkpointed local playlist target early if already known so incremental commits work.
            var incrementalLocalPlaylistId: String? =
                existingLocal?.playlist?.id
                    ?: existingCheckpoint?.localPlaylistId?.takeIf { store.getPlaylistById(it) != null }

            try {
                while (true) {
                    currentCoroutineContext().ensureActive()
                    var pageRaw = 0
                    var pageTotal = 0
                    var pageEntries: List<Pair<SpotifyTrack, String?>> = emptyList()
                    authenticatedCall {
                        val page = transport.playlistTracks(source.id, limit = PLAYLIST_PAGE_LIMIT, offset = itemOffset).getOrThrow()
                        pageRaw = page.rawCount.coerceAtLeast(page.items.size)
                        pageTotal = page.total
                        pageEntries =
                            page.items
                                .filterNot { it.isLocal || it.track == null || it.track!!.isLocal || it.track!!.id.isBlank() }
                                .map { it.track!! to it.uid }
                    }
                    if (pageTotal > 0) {
                        expectedTotal = maxOf(expectedTotal, pageTotal)
                    }
                    if (pageRaw <= 0) {
                        // CRITICAL Anti-Truncation Guard: never treat an unexpected empty page mid-playlist as complete!
                        if (expectedTotal > 0 && itemOffset < expectedTotal) {
                            safeLogWarn(
                                "playlistTracks truncated early at offset=$itemOffset expected=$expectedTotal; saving IN_PROGRESS checkpoint",
                            )
                            fetchIncomplete = true
                            playlistErrors++
                            errorCount.incrementAndGet()
                            savePlaylistCheckpoint(
                                SpotifyPlaylistCheckpoint(
                                    spotifyPlaylistId = source.id,
                                    localPlaylistId = incrementalLocalPlaylistId,
                                    snapshotId = source.snapshotId,
                                    lastCompletedOffset = itemOffset,
                                    expectedTotal = expectedTotal,
                                    resolvedItems = accumulatedItems.toList(),
                                    status = SpotifyPlaylistCheckpoint.STATUS_IN_PROGRESS,
                                    unmatchedCount = playlistUnmatched,
                                    errorCount = playlistErrors,
                                    updatedAt = now(),
                                ),
                            )
                        }
                        break
                    }

                    val enrichedTracks = enrichTracksWithIsrcIfHelpful(pageEntries.map { it.first }, trackMatchCache, isrcDisabled)
                    val pageNumbered =
                        pageEntries.indices.map { i ->
                            val track = enrichedTracks[i]
                            val uid = pageEntries[i].second
                            val occ = occurrenceCounter.getOrDefault(track.id, 0)
                            occurrenceCounter[track.id] = occ + 1
                            val globalPos = totalObservedItems++
                            Triple(globalPos, track, uid to occ)
                        }

                    val pageResolved =
                        supervisorScope {
                            pageNumbered.map { (globalPos, track, uidAndOcc) ->
                                async {
                                    gate.withPermit {
                                        currentCoroutineContext().ensureActive()
                                        val resolution =
                                            runCatching {
                                                resolveTrackToLocal(accountId, track, localSongsSnapshot, trackMatchCache, knownLocalSongIds)
                                            }.getOrElse { err ->
                                                if (err is CancellationException) throw err
                                                TrackResolution(hadTransientError = true)
                                            }
                                        if (resolution.hadTransientError) {
                                            errorCount.incrementAndGet()
                                        }
                                        ResolvedPlaylistItem(
                                            position = globalPos,
                                            track = track,
                                            uid = uidAndOcc.first,
                                            occurrenceIndex = uidAndOcc.second,
                                            localSongId = resolution.localSongId,
                                            metadata = resolution.metadata,
                                            hadTransientError = resolution.hadTransientError,
                                        )
                                    }
                                }
                            }.awaitAll()
                        }

                    // Persist newly discovered song metadata & SpotifyImportMap immediately per page (zero lost work on crash!).
                    val pageTs = now()
                    store.withTransaction {
                        for (item in pageResolved) {
                            val songId = item.localSongId ?: continue
                            if (item.metadata != null && !songExists(songId)) {
                                insertSongMetadata(item.metadata)
                                knownLocalSongIds.add(songId)
                            }
                            saveSpotifyImport(SpotifyImportMap(accountId, "song", item.track.id, songId, pageTs))
                        }
                    }

                    for (item in pageResolved) {
                        processed++
                        playlistProcessedThisRun++
                        if (item.hadTransientError) {
                            playlistErrors++
                        } else if (item.localSongId == null) {
                            unmatched++
                            playlistUnmatched++
                        }
                        accumulatedItems +=
                            SpotifyCheckpointTrack(
                                position = item.position,
                                spotifyTrackId = item.track.id,
                                uid = item.uid,
                                occurrenceIndex = item.occurrenceIndex,
                                localSongId = item.localSongId,
                            )
                    }

                    itemOffset += pageRaw

                    // Persist IN_PROGRESS checkpoint immediately after every page so 429 / app-kill / Doze resumes seamlessly!
                    val isFinalPage = expectedTotal > 0 && itemOffset >= expectedTotal
                    expectedTrackTotals[playlistIndex] =
                        if (isFinalPage) {
                            playlistProcessedThisRun
                        } else {
                            maxOf(
                                playlistProcessedThisRun,
                                (expectedTotal - initialResumeOffset).coerceAtLeast(0),
                            )
                        }
                    if (!isFinalPage) {
                        savePlaylistCheckpoint(
                            SpotifyPlaylistCheckpoint(
                                spotifyPlaylistId = source.id,
                                localPlaylistId = incrementalLocalPlaylistId,
                                snapshotId = source.snapshotId,
                                lastCompletedOffset = itemOffset,
                                expectedTotal = expectedTotal,
                                resolvedItems = accumulatedItems.toList(),
                                status = SpotifyPlaylistCheckpoint.STATUS_IN_PROGRESS,
                                unmatchedCount = playlistUnmatched,
                                errorCount = playlistErrors,
                                updatedAt = now(),
                            ),
                        )
                    }

                    onPlaylistProgress(
                        processed,
                        expectedTrackTotals.sum().coerceAtLeast(processed),
                        imported,
                        unmatched,
                        source.name,
                    )

                    if (isFinalPage) break

                    if (budgetExceeded()) {
                        hitBudgetMidPlaylist = true
                        break
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SpotifyRateLimitedException) {
                // Save exact offset before propagating 429 so WorkManager cooldown wakeup resumes right here!
                if (itemOffset > 0) {
                    savePlaylistCheckpoint(
                        SpotifyPlaylistCheckpoint(
                            spotifyPlaylistId = source.id,
                            localPlaylistId = incrementalLocalPlaylistId,
                            snapshotId = source.snapshotId,
                            lastCompletedOffset = itemOffset,
                            expectedTotal = expectedTotal,
                            resolvedItems = accumulatedItems.toList(),
                            status = SpotifyPlaylistCheckpoint.STATUS_IN_PROGRESS,
                            unmatchedCount = playlistUnmatched,
                            errorCount = playlistErrors,
                            updatedAt = now(),
                        ),
                    )
                }
                throw e
            } catch (e: Spotify.SpotifyException) {
                if (e.statusCode == 401) {
                    if (itemOffset > 0) {
                        savePlaylistCheckpoint(
                            SpotifyPlaylistCheckpoint(
                                spotifyPlaylistId = source.id,
                                localPlaylistId = incrementalLocalPlaylistId,
                                snapshotId = source.snapshotId,
                                lastCompletedOffset = itemOffset,
                                expectedTotal = expectedTotal,
                                resolvedItems = accumulatedItems.toList(),
                                status = SpotifyPlaylistCheckpoint.STATUS_IN_PROGRESS,
                                unmatchedCount = playlistUnmatched,
                                errorCount = playlistErrors,
                                updatedAt = now(),
                            ),
                        )
                    }
                    throw e
                }
                safeLogWarn("playlistTracks failed (http=${e.statusCode}) at offset=$itemOffset")
                fetchIncomplete = true
                errorCount.incrementAndGet()
                if (itemOffset > 0) {
                    savePlaylistCheckpoint(
                        SpotifyPlaylistCheckpoint(
                            spotifyPlaylistId = source.id,
                            localPlaylistId = incrementalLocalPlaylistId,
                            snapshotId = source.snapshotId,
                            lastCompletedOffset = itemOffset,
                            expectedTotal = expectedTotal,
                            resolvedItems = accumulatedItems.toList(),
                            status = SpotifyPlaylistCheckpoint.STATUS_IN_PROGRESS,
                            unmatchedCount = playlistUnmatched,
                            errorCount = playlistErrors + 1,
                            updatedAt = now(),
                        ),
                    )
                }
            } catch (e: Exception) {
                safeLogWarn("playlistTracks failed (${e.javaClass.simpleName}) at offset=$itemOffset")
                fetchIncomplete = true
                errorCount.incrementAndGet()
                if (itemOffset > 0) {
                    savePlaylistCheckpoint(
                        SpotifyPlaylistCheckpoint(
                            spotifyPlaylistId = source.id,
                            localPlaylistId = incrementalLocalPlaylistId,
                            snapshotId = source.snapshotId,
                            lastCompletedOffset = itemOffset,
                            expectedTotal = expectedTotal,
                            resolvedItems = accumulatedItems.toList(),
                            status = SpotifyPlaylistCheckpoint.STATUS_IN_PROGRESS,
                            unmatchedCount = playlistUnmatched,
                            errorCount = playlistErrors + 1,
                            updatedAt = now(),
                        ),
                    )
                }
            }

            if (hitBudgetMidPlaylist) {
                return CategoryResult(
                    processed = processed,
                    imported = imported,
                    unmatched = unmatched,
                    errors = errorCount.get(),
                    needsContinuation = true,
                    massRemovalWarning = warning,
                    updatedCursors = workingCursors,
                )
            }
            if (fetchIncomplete) continue

            val resolvedIds = accumulatedItems.mapNotNull { it.localSongId }
            val ts = now()
            val nowLdt = LocalDateTime.now()

            val blockedCandidateIds =
                (store.allActiveLinkedLocalPlaylistIds() + store.unlinkedLocalPlaylistIds(accountId)).toSet()
            val targetPlaylist: Pair<PlaylistEntity, Boolean> =
                if (existingLocal != null) {
                    existingLocal.playlist to false
                } else {
                    val legacyLocalId = store.spotifyImport(accountId, "playlist", source.id)?.localId
                    val legacyEntity = legacyLocalId?.let { store.getPlaylistById(it)?.playlist }
                    if (legacyEntity != null && legacyEntity.id !in blockedCandidateIds) {
                        legacyEntity to false
                    } else {
                        val candidates =
                            store.allPlaylistsSnapshot()
                                .filter { it.id !in blockedCandidateIds }
                                .sortedByDescending { it.playlist.browseId != null }
                        var fused: PlaylistEntity? = null
                        for (candidate in candidates) {
                            val candSongs = store.playlistSongIds(candidate.id)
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
                                remoteSongCount = accumulatedItems.size,
                                thumbnailUrl = SpotifyMapper.getPlaylistThumbnail(source),
                            ) to true
                        }
                    }
                }

            val (entity, isNewOrInitialFusion) = targetPlaylist
            val isBrandNew = store.getPlaylistById(entity.id) == null

            // Protect playlists with pending/recent local outbox mutations: NEVER overwrite local tracks OR advance snapshotId!
            if (!isBrandNew && store.isPlaylistProtected(accountId, entity.id, source.id, protectionSince)) {
                store.upsertPlaylistLink(
                    SpotifyPlaylistLink(
                        accountId = accountId,
                        spotifyPlaylistId = source.id,
                        localPlaylistId = entity.id,
                        ownerId = source.owner?.id.orEmpty(),
                        writable = writable,
                        snapshotId = existingLink?.snapshotId,
                        lastSyncedTrackCount = existingLink?.lastSyncedTrackCount ?: accumulatedItems.size,
                        lastSeenSyncId = syncId,
                        unlinkedByUser = false,
                        updatedAt = ts,
                    ),
                )
                clearPlaylistCheckpoint(source.id)
                continue
            }

            val prevRemoteRows = store.remoteStatesInScope(accountId, SpotifyRemoteState.KIND_PLAYLIST_ITEM, source.id)
            val prevRemoteSongIds = prevRemoteRows.map { it.localId }
            val currentEntries = if (isBrandNew) emptyList() else store.playlistEntries(entity.id)
            val currentLocalIds = currentEntries.map { it.songId }

            val canPushToYtm = ytmSignedIn && entity.browseId != null && entity.isEditable
            val isPartialDueToTrackErrors = playlistErrors > 0

            val reconcile =
                if (isPartialDueToTrackErrors) {
                    // Offline-First Anti-Wipe: on partial track resolution errors, ONLY merge additively (never drop existing local songs!).
                    val additiveMerged = mergeImportedPlaylist(resolvedIds, currentLocalIds)
                    SpotifyLibraryFusion.PlaylistReconcilePlan(
                        mergedSongIds = additiveMerged,
                        toPushToSpotify = emptyList(),
                        toPushToYtmAdd = emptyList(),
                        toPushToYtmRemove = emptyList(),
                        removedCount = 0,
                    )
                } else {
                    SpotifyLibraryFusion.reconcilePlaylistTracks(
                        previousRemote = prevRemoteSongIds,
                        freshRemote = resolvedIds,
                        currentLocal = currentLocalIds,
                        isInitialFusion = isNewOrInitialFusion && !isBrandNew,
                        canPushToSpotify = writable && options.bilateralEnabled,
                        canPushToYtm = canPushToYtm,
                    )
                }

            if (!isPartialDueToTrackErrors &&
                !isNewOrInitialFusion &&
                SpotifyLibraryFusion.isSuspiciousMassRemoval(prevRemoteSongIds.size, reconcile.removedCount, isPlaylist = true) &&
                !options.confirmMassRemovals
            ) {
                if (existingLink != null) {
                    store.upsertPlaylistLink(existingLink.copy(lastSeenSyncId = syncId, updatedAt = ts))
                }
                warning = "playlist:${source.name}"
                clearPlaylistCheckpoint(source.id)
                continue
            }

            val finalEntity =
                entity.copy(
                    name = if (!isBrandNew && isNewOrInitialFusion) entity.name else source.name,
                    isLocal = false,
                    isEditable = if (entity.browseId != null) entity.isEditable else writable,
                    bookmarkedAt = entity.bookmarkedAt ?: nowLdt,
                    remoteSongCount = reconcile.mergedSongIds.size,
                    thumbnailUrl = entity.thumbnailUrl ?: SpotifyMapper.getPlaylistThumbnail(source),
                    lastUpdateTime = nowLdt,
                )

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

            val setVideoIdsBySong = HashMap<String, ArrayDeque<String?>>()
            for (entry in currentEntries) {
                setVideoIdsBySong.getOrPut(entry.songId) { ArrayDeque() }.addLast(entry.setVideoId)
            }

            var abortedDueToConcurrentLocalEdit = false
            store.withTransaction {
                // Re-verify outbox protection INSIDE transaction to prevent TOCTOU overwrite if user edited while fetching!
                if (!isBrandNew && isPlaylistProtected(accountId, entity.id, source.id, protectionSince)) {
                    abortedDueToConcurrentLocalEdit = true
                    upsertPlaylistLink(
                        SpotifyPlaylistLink(
                            accountId = accountId,
                            spotifyPlaylistId = source.id,
                            localPlaylistId = entity.id,
                            ownerId = source.owner?.id.orEmpty(),
                            writable = writable,
                            snapshotId = existingLink?.snapshotId,
                            lastSyncedTrackCount = existingLink?.lastSyncedTrackCount ?: accumulatedItems.size,
                            lastSeenSyncId = syncId,
                            unlinkedByUser = false,
                            updatedAt = ts,
                        ),
                    )
                    return@withTransaction
                }

                if (isBrandNew) insertPlaylist(finalEntity) else updatePlaylist(finalEntity)

                if (!canPushToYtm) {
                    clearPlaylist(finalEntity.id)
                    reconcile.mergedSongIds.forEachIndexed { position, songId ->
                        val preservedSetId = setVideoIdsBySong[songId]?.removeFirstOrNull()
                        insertPlaylistEntry(
                            PlaylistSongMap(
                                playlistId = finalEntity.id,
                                songId = songId,
                                position = position,
                                setVideoId = preservedSetId,
                            ),
                        )
                    }
                }

                if (!isPartialDueToTrackErrors) {
                    deleteRemoteStatesInScope(accountId, SpotifyRemoteState.KIND_PLAYLIST_ITEM, source.id)
                }
                val remoteStateRows =
                    accumulatedItems.mapNotNull { item ->
                        val localId = item.localSongId ?: return@mapNotNull null
                        val key = SpotifyLibraryFusion.playlistItemRemoteKey(item.spotifyTrackId, item.uid, item.occurrenceIndex)
                        SpotifyRemoteState(
                            accountId = accountId,
                            kind = SpotifyRemoteState.KIND_PLAYLIST_ITEM,
                            parentId = source.id,
                            remoteKey = key,
                            remoteId = item.spotifyTrackId,
                            localId = localId,
                            position = item.position,
                            remoteExtra = item.uid,
                            lastSeenSyncId = syncId,
                            updatedAt = ts,
                        )
                    }
                if (remoteStateRows.isNotEmpty()) upsertRemoteStates(remoteStateRows)

                upsertPlaylistLink(
                    SpotifyPlaylistLink(
                        accountId = accountId,
                        spotifyPlaylistId = source.id,
                        localPlaylistId = finalEntity.id,
                        ownerId = source.owner?.id.orEmpty(),
                        writable = writable,
                        // Only advance snapshotId when playlist finished with 0 transient track errors!
                        snapshotId = if (isPartialDueToTrackErrors) null else source.snapshotId,
                        lastSyncedTrackCount = accumulatedItems.size,
                        lastSeenSyncId = syncId,
                        unlinkedByUser = false,
                        updatedAt = ts,
                    ),
                )

                val wasImportedFromSpotify = spotifyImport(accountId, "playlist", source.id) != null
                val snapshot =
                    nextImportSnapshot(
                        isNew = isBrandNew,
                        wasMapped = wasImportedFromSpotify,
                        current = currentLocalIds,
                        incoming = resolvedIds,
                        previous =
                            spotifyImportValueForAccount(accountId, PLAYLIST_SNAPSHOT_KIND, finalEntity.id)
                                ?: spotifyImportValue(PLAYLIST_SNAPSHOT_KIND, finalEntity.id),
                    )
                saveSpotifyImport(SpotifyImportMap(accountId, "playlist", source.id, finalEntity.id, ts))
                saveSpotifyImport(SpotifyImportMap(accountId, PLAYLIST_SNAPSHOT_KIND, finalEntity.id, snapshot, ts))

                for (songIdToPush in reconcile.toPushToSpotify) {
                    insertPlaylistOutbox(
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

            if (abortedDueToConcurrentLocalEdit) {
                clearPlaylistCheckpoint(source.id)
                continue
            }

            if (isPartialDueToTrackErrors) {
                savePlaylistCheckpoint(
                    SpotifyPlaylistCheckpoint(
                        spotifyPlaylistId = source.id,
                        localPlaylistId = finalEntity.id,
                        snapshotId = null,
                        lastCompletedOffset = 0,
                        expectedTotal = expectedTotal,
                        resolvedItems = emptyList(),
                        status = SpotifyPlaylistCheckpoint.STATUS_PARTIAL,
                        unmatchedCount = playlistUnmatched,
                        errorCount = playlistErrors,
                        updatedAt = ts,
                    ),
                )
            } else {
                clearPlaylistCheckpoint(source.id)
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

        // Guard stale link cleanup on zero errors, zero truncation, zero mass-removal warnings, and playlist-list circuit breaker.
        val errors = errorCount.get()
        if (errors == 0 && !listTruncated && warning == null) {
            val staleLinks = store.stalePlaylistLinks(accountId, syncId)
            val removable =
                staleLinks.filterNot {
                    store.isPlaylistProtected(accountId, it.localPlaylistId, it.spotifyPlaylistId, protectionSince)
                }
            if (removable.isNotEmpty() && listPagesFetched > 1 && listHeadDigest.isNotEmpty()) {
                var freshHeadTotal = -1
                var freshHeadDigest = ""
                authenticatedCall {
                    val headPage = transport.myPlaylists(limit = 50, offset = 0).getOrThrow()
                    freshHeadTotal = headPage.total
                    freshHeadDigest = computeHeadDigest(headPage.items.map { it.id })
                }
                if ((expectedListTotal > 0 && freshHeadTotal != expectedListTotal) || freshHeadDigest != listHeadDigest) {
                    listTruncated = true
                }
            }
            if (!listTruncated) {
                if (
                    !options.confirmMassRemovals &&
                    SpotifyLibraryFusion.isSuspiciousPlaylistListRemoval(
                        prevActiveCount = prevActiveCount,
                        freshCount = distinctPlaylists.size,
                        removableCount = removable.size,
                    )
                ) {
                    warning = "playlists"
                    safeHealthWarn(
                        "Spotify syncPlaylists anti-wipe blocked truncation (prevActive=$prevActiveCount, remote=${distinctPlaylists.size}, removable=${removable.size})",
                    )
                } else {
                    for (stale in removable) {
                        var cleaned = false
                        store.withTransaction {
                            // Re-verify link state and outbox protection inside transaction to prevent TOCTOU wipes.
                            val freshLink = playlistLinkBySpotifyId(accountId, stale.spotifyPlaylistId)
                            if (freshLink == null || freshLink.unlinkedByUser || freshLink.lastSeenSyncId >= syncId) {
                                return@withTransaction
                            }
                            if (isPlaylistProtected(accountId, stale.localPlaylistId, stale.spotifyPlaylistId, protectionSince)) {
                                return@withTransaction
                            }
                            deletePlaylistLink(accountId, stale.spotifyPlaylistId)
                            deleteRemoteStatesInScope(accountId, SpotifyRemoteState.KIND_PLAYLIST_ITEM, stale.spotifyPlaylistId)
                            val local = getPlaylistById(stale.localPlaylistId)?.playlist
                            val currentSongs = local?.let { playlistEntries(it.id).map { e -> e.songId } }.orEmpty()
                            val snapshot =
                                local?.let {
                                    spotifyImportValueForAccount(accountId, PLAYLIST_SNAPSHOT_KIND, it.id)
                                        ?: spotifyImportValue(PLAYLIST_SNAPSHOT_KIND, it.id)
                                }
                            deleteSpotifyImportForAccount(accountId, "playlist", stale.localPlaylistId)
                            deleteSpotifyImportBySourceForAccount(accountId, PLAYLIST_SNAPSHOT_KIND, stale.localPlaylistId)
                            if (local != null && local.browseId == null && !hasAnyActivePlaylistLinkForLocal(local.id)) {
                                val untouched =
                                    !hasAnySpotifyImportForLocal("playlist", local.id) &&
                                        isUntouchedImport(local.browseId, currentSongs, snapshot)
                                if (untouched) {
                                    deletePlaylist(local)
                                } else if (!local.isLocal) {
                                    updatePlaylist(local.copy(isLocal = true, isEditable = true))
                                }
                            }
                            cleaned = true
                        }
                        if (cleaned) clearPlaylistCheckpoint(stale.spotifyPlaylistId)
                    }
                }
            }
        }

        return CategoryResult(
            processed = processed,
            imported = imported,
            unmatched = unmatched,
            errors = errors,
            massRemovalWarning = warning,
            updatedCursors = workingCursors,
        )
    }

    private suspend fun runRetroactivePlaylistFusion(
        accountId: String,
        protectionSince: Long,
    ) {
        val allPlaylists = store.allPlaylistsSnapshot()
        val ytmPlaylists = allPlaylists.filter { it.playlist.browseId != null }
        val spotifyOnlyPlaylists = allPlaylists.filter { it.playlist.browseId == null }
        if (ytmPlaylists.isEmpty() || spotifyOnlyPlaylists.isEmpty()) return

        val importedIds = store.spotifyImportedIdsForAccount(accountId, "playlist").toSet()
        if (importedIds.isEmpty()) return
        val unlinkedIds = store.unlinkedLocalPlaylistIds(accountId).toSet()
        val activeLinkedIds = store.allActiveLinkedLocalPlaylistIds().toSet()

        for (spPlaylist in spotifyOnlyPlaylists) {
            if (spPlaylist.id !in importedIds) continue
            if (spPlaylist.id in unlinkedIds || spPlaylist.id in activeLinkedIds) continue
            if (store.isPlaylistProtected(accountId, spPlaylist.id, null, protectionSince)) continue

            val spSongs = store.playlistSongIds(spPlaylist.id)
            val snapshot = store.spotifyImportValueForAccount(accountId, PLAYLIST_SNAPSHOT_KIND, spPlaylist.id)
            if (!isUntouchedImport(spPlaylist.playlist.browseId, spSongs, snapshot)) continue

            val match =
                ytmPlaylists.firstOrNull { ytm ->
                    if (ytm.id in unlinkedIds || ytm.id in activeLinkedIds) return@firstOrNull false
                    val ytmSongs = store.playlistSongIds(ytm.id)
                    SpotifyLibraryFusion.shouldAutoFusePlaylist(
                        spotifyName = spPlaylist.playlist.name,
                        localName = ytm.playlist.name,
                        spotifySongIds = spSongs,
                        localSongIds = ytmSongs,
                    )
                } ?: continue

            store.withTransaction {
                if (isPlaylistProtected(accountId, spPlaylist.id, null, protectionSince)) return@withTransaction
                if (hasAnyActivePlaylistLinkForLocal(spPlaylist.id)) return@withTransaction
                val freshLocal = getPlaylistById(spPlaylist.id)?.playlist ?: return@withTransaction
                val freshSongs = playlistEntries(spPlaylist.id).map { it.songId }
                val freshSnapshot = spotifyImportValueForAccount(accountId, PLAYLIST_SNAPSHOT_KIND, spPlaylist.id)
                if (!isUntouchedImport(freshLocal.browseId, freshSongs, freshSnapshot)) return@withTransaction

                val ytmEntries = playlistEntries(match.id)
                val ytmCounts = ytmEntries.groupingBy { it.songId }.eachCount().toMutableMap()
                val extras = mutableListOf<String>()
                for (songId in freshSongs) {
                    val c = ytmCounts[songId] ?: 0
                    if (c > 0) ytmCounts[songId] = c - 1 else extras += songId
                }
                var nextPos = (maxPlaylistSongPosition(match.id) ?: -1) + 1
                extras.forEach { songId ->
                    insertPlaylistEntry(PlaylistSongMap(playlistId = match.id, songId = songId, position = nextPos++))
                }
                deleteSpotifyImportForAccount(accountId, "playlist", spPlaylist.id)
                deleteSpotifyImportBySourceForAccount(accountId, PLAYLIST_SNAPSHOT_KIND, spPlaylist.id)
                if (!hasAnySpotifyImportForLocal("playlist", spPlaylist.id)) {
                    deletePlaylist(freshLocal)
                }
            }
        }
    }

    private suspend fun syncTopTracksForAlgo(
        accountId: String,
        gate: Semaphore,
        trackMatchCache: ConcurrentHashMap<String, SpotifyMatchCache>,
    ) {
        val top = mutableListOf<SpotifyTrack>()
        for (range in listOf("short_term", "medium_term")) {
            var rangeItems: List<SpotifyTrack> = emptyList()
            authenticatedCall {
                rangeItems = transport.topTracks(timeRange = range).getOrThrow().items
            }
            top += rangeItems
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
                            val res = resolveTrackToLocal(accountId, track, emptyList(), trackMatchCache, knownIds)
                            res.localSongId?.let { localId -> Triple(track.id, localId, res.metadata) }
                        }
                    }
                }.awaitAll().filterNotNull()
            }
        if (matched.isNotEmpty()) {
            val ts = now()
            store.withTransaction {
                clearSpotifyTopAlgo()
                matched.forEach { (sourceId, localId, metadata) ->
                    if (metadata != null && !songExists(localId)) insertSongMetadata(metadata)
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
        val hadTransientError: Boolean = false,
    )

    private suspend fun countPending(accountId: String): Int =
        store.pendingLibraryOutbox(accountId).size + store.pendingPlaylistOutbox(accountId).size

    private suspend fun countBlocked(accountId: String): Int =
        store.countBlockedLibraryOutbox(accountId) + store.countBlockedPlaylistOutbox(accountId)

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
        blockedOutbound = countBlocked(accountId),
        rateLimitedUntilMs = now() + e.retryAfterSeconds * 1000L,
        lastError = "rate_limited_${e.retryAfterSeconds}s",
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
        blockedOutbound = countBlocked(accountId),
        sessionExpired = true,
        lastError = "session_expired",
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
        lastError: String?,
        cursors: SpotifySyncCursors,
    ) = SpotifySyncOutcome(
        complete = false,
        needsContinuation = true,
        processed = processed,
        imported = imported,
        unmatched = unmatched,
        errors = errors,
        remainingPendingOutbound = countPending(accountId),
        blockedOutbound = countBlocked(accountId),
        massRemovalWarning = warning,
        lastError = lastError,
        capabilities = capabilities,
        updatedCursors = cursors,
    )

    private fun safeLogInfo(message: String) {
        runCatching { Log.i(TAG, message) }
    }

    private fun safeLogWarn(message: String) {
        runCatching { Log.w(TAG, message) }
    }

    private fun safeHealthWarn(message: String) {
        runCatching { app.vibra.diagnostics.VibraHealthLogger.warn("LIBRARY_SYNC", message) }
    }

    companion object {
        private const val TAG = "VibraSpotifySync"
        internal const val RESOLVE_CONCURRENCY = 3
        private const val MAX_RESOLVE_CONCURRENCY = 3
        private const val PLAYLIST_PAGE_LIMIT = 100
        internal const val CURRENT_MATCHER_VERSION = 2
        private const val FULL_SWEEP_INTERVAL_MS = 6 * 60 * 60 * 1_000L
        private const val NEGATIVE_MATCH_TTL_MS = 7 * 24 * 60 * 60 * 1_000L
        internal const val PLAYLIST_SNAPSHOT_KIND = "playlist_snapshot"

        private fun computeHeadDigest(keys: List<String>): String =
            MessageDigest.getInstance("SHA-256")
                .digest(keys.joinToString("\u0000").toByteArray())
                .joinToString("") { "%02x".format(it) }
    }
}
