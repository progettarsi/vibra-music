/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 *
 * The "ask sources in order, verify, cache misses too" shape follows BitChord's
 * CanvasRepository.kt (GPL-3.0); concurrency, circuit breaking, format priority,
 * prefetching and two-level persistent caching are Vibra's own.
 */

package app.vibra.canvas

import java.io.File
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.utils.isLocalMediaId

/** One catalogue. [find] returns null for "no clip here" and throws for "could not ask". */
interface CanvasProvider {
    val source: CanvasSource

    suspend fun find(query: CanvasQuery): CanvasCandidate?
}

/** A settled answer from the cache; [artwork] is null for a remembered miss. */
class CanvasCached(val artwork: CanvasArtwork?)

/**
 * Multi-provider animated artwork / Canvas orchestrator:
 * - Strict per-provider timeout (`2.8s`) and immediate cancellation on rapid skips.
 * - Per-provider circuit breaker (`401`/`429`/`5xx`/timeouts enter cooldown).
 * - Configurable format priority ([CanvasFormatPriority]).
 * - Two-level cache (in-memory LRU + optional versioned persistent disk cache for positive & negative hits).
 * - Lightweight metadata-only prefetch for the next queued track (zero video decoding).
 */
class CanvasRepository(
    private val providers: List<CanvasProvider>,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val clock: () -> Long = System::currentTimeMillis,
    private val providerTimeoutMs: Long = DEFAULT_PROVIDER_TIMEOUT_MS,
    private val totalTimeoutMs: Long = DEFAULT_TOTAL_TIMEOUT_MS,
    maxConcurrentLookups: Int = 2,
    private val maxEntries: Int = 128,
    private val hitTtlMs: Long = 6L * 60 * 60 * 1000,
    private val missTtlMs: Long = 20L * 60 * 1000,
    private val inconclusiveTtlMs: Long = 2L * 60 * 1000,
    private val circuitBreaker: ProviderCircuitBreaker = ProviderCircuitBreaker(clock),
    persistentStore: CanvasPersistentStore? = null,
    private val extraProviders: () -> List<CanvasProvider> = { emptyList() },
) {
    private class Entry(val artwork: CanvasArtwork?, val storedAt: Long, val ttl: Long, val withAlbum: Boolean)

    private class Flight(val deferred: Deferred<CanvasArtwork?>) {
        var waiters = 0
    }

    private class Outcome(val artwork: CanvasArtwork?, val inconclusive: Boolean)

    private val lock = Any()
    private val limiter = Semaphore(maxConcurrentLookups)
    private val inflight = HashMap<String, Flight>()
    private val cache =
        object : LinkedHashMap<String, Entry>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>) = size > maxEntries
        }

    @Volatile
    private var diskStore: CanvasPersistentStore? = persistentStore

    @Volatile
    private var diskHydrated: Boolean = false

    init {
        if (persistentStore != null) {
            scope.launch { hydrateFromDisk(persistentStore) }
        }
    }

    /** Attaches a persistent disk cache once an Android cache directory is available. */
    fun attachPersistentStore(store: CanvasPersistentStore) {
        if (diskStore != null) return
        diskStore = store
        scope.launch { hydrateFromDisk(store) }
    }

    /** Manually clears RAM and persistent negative/positive cache entries (e.g. from settings/debug). */
    fun clearCache() {
        synchronized(lock) { cache.clear() }
        circuitBreaker.reset()
        val store = diskStore
        if (store != null) {
            scope.launch { store.clear() }
        }
    }

    /** Whatever is already known about [query], without going near the network. */
    fun cached(
        query: CanvasQuery,
        priority: CanvasFormatPriority = CanvasFormatPriority.AUTO,
    ): CanvasCached? {
        val normalized = ArtworkQueryNormalizer.normalize(query)
        if (!normalized.isIdentifiable && !CanvasMatcher.isIdentifiable(query)) return CanvasCached(null)
        val key = cacheKey(query, priority)
        return synchronized(lock) { usable(key, query)?.let { CanvasCached(it.artwork) } }
    }

    fun cached(
        metadata: MediaMetadata,
        priority: CanvasFormatPriority = CanvasFormatPriority.AUTO,
    ): CanvasCached? = metadata.toCanvasQuery()?.let { cached(it, priority) }

    suspend fun canvasFor(
        metadata: MediaMetadata,
        priority: CanvasFormatPriority = CanvasFormatPriority.AUTO,
    ): CanvasArtwork? = metadata.toCanvasQuery()?.let { canvasFor(it, priority) }

    /**
     * Metadata-only background prefetch for the next queued track.
     * Never allocates decoders or downloads video payloads; populates the cache so skips feel instant.
     */
    fun prefetch(
        metadata: MediaMetadata?,
        priority: CanvasFormatPriority = CanvasFormatPriority.AUTO,
    ): Job? {
        val query = metadata?.toCanvasQuery() ?: return null
        if (cached(query, priority) != null) return null
        return scope.launch {
            runCatching { canvasFor(query, priority, recordDiagnostics = false) }
        }
    }

    /** The clip for [query], or null. Cancelling the caller cancels the lookup if nobody else needs it. */
    suspend fun canvasFor(
        query: CanvasQuery,
        priority: CanvasFormatPriority = CanvasFormatPriority.AUTO,
        recordDiagnostics: Boolean = true,
    ): CanvasArtwork? {
        val allProviders = activeProviders()
        val normalized = ArtworkQueryNormalizer.normalize(query)
        if (allProviders.isEmpty() || (!normalized.isIdentifiable && !CanvasMatcher.isIdentifiable(query))) {
            return null
        }
        val key = cacheKey(query, priority)
        val startedNs = System.nanoTime()
        val flight =
            synchronized(lock) {
                usable(key, query)?.let { hit ->
                    if (recordDiagnostics) {
                        val status = if (hit.artwork != null) CanvasCacheStatus.HIT_RAM else CanvasCacheStatus.NEGATIVE_CACHE
                        CanvasDiagnosticsStore.recordLookup(query.mediaId, hit.artwork, status, 0L)
                    }
                    return hit.artwork
                }
                val running = inflight[key] ?: start(key, query, normalized, priority, recordDiagnostics, startedNs).also { inflight[key] = it }
                running.also { it.waiters++ }
            }
        try {
            return flight.deferred.await()
        } finally {
            synchronized(lock) {
                flight.waiters--
                if (flight.waiters == 0 && !flight.deferred.isCompleted) {
                    flight.deferred.cancel()
                    if (inflight[key] === flight) inflight.remove(key)
                }
            }
        }
    }

    private fun activeProviders(): List<CanvasProvider> {
        val extras = extraProviders()
        return if (extras.isEmpty()) providers else providers + extras
    }

    private fun hydrateFromDisk(store: CanvasPersistentStore) {
        if (diskHydrated) return
        val now = clock()
        val persisted = runCatching { store.loadAll(now) }.getOrDefault(emptyMap())
        synchronized(lock) {
            if (diskHydrated) return
            for ((k, item) in persisted) {
                if (cache.containsKey(k) || item.isExpired(now)) continue
                val mediaId = k.substringBefore('|')
                cache[k] = Entry(item.toArtwork(mediaId), item.storedAtMs, item.ttlMs, item.withAlbum)
            }
            diskHydrated = true
        }
    }

    /** A cached entry that still answers [query], refreshed in LRU order. Call with [lock] held. */
    private fun usable(key: String, query: CanvasQuery): Entry? {
        val entry = cache[key] ?: return null
        if (clock() - entry.storedAt > entry.ttl) return null
        val ok =
            if (entry.artwork != null) {
                // A late album can only contradict a clip chosen without it.
                ArtworkQueryNormalizer.albumsMatch(query.album, entry.artwork.album, strict = false)
            } else {
                // A miss reached blind is provisional once the album is known.
                entry.withAlbum || query.album.isNullOrBlank()
            }
        return entry.takeIf { ok }
    }

    private fun start(
        key: String,
        query: CanvasQuery,
        normalized: NormalizedArtworkQuery,
        priority: CanvasFormatPriority,
        recordDiagnostics: Boolean,
        startedNs: Long,
    ): Flight {
        val deferred =
            scope.async {
                val self = coroutineContext[Job]
                try {
                    // Check disk lazily if not hydrated yet (off Main Thread since we're in IO scope),
                    // and always re-check cache in case background hydration completed after canvasFor().
                    val store = diskStore
                    if (store != null) {
                        if (!diskHydrated) {
                            hydrateFromDisk(store)
                        }
                        synchronized(lock) {
                            usable(key, query)?.let { diskHit ->
                                if (recordDiagnostics) {
                                    val status =
                                        if (diskHit.artwork != null) CanvasCacheStatus.HIT_DISK else CanvasCacheStatus.NEGATIVE_CACHE
                                    val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000L
                                    CanvasDiagnosticsStore.recordLookup(query.mediaId, diskHit.artwork, status, elapsedMs)
                                }
                                return@async diskHit.artwork
                            }
                        }
                    }

                    val outcome = limiter.withPermit { resolve(query, normalized, priority) }
                    val now = clock()
                    val ttl =
                        when {
                            outcome.artwork != null -> hitTtlMs
                            outcome.inconclusive -> inconclusiveTtlMs
                            else -> missTtlMs
                        }
                    val hasAlbum = !query.album.isNullOrBlank()
                    synchronized(lock) {
                        cache[key] = Entry(outcome.artwork, now, ttl, hasAlbum)
                    }
                    // Persist definitive hits and definitive misses (never short-lived network outages).
                    if (store != null && !outcome.inconclusive) {
                        val persistedEntry =
                            if (outcome.artwork != null) {
                                PersistedCanvasEntry.fromHit(outcome.artwork, now, ttl, hasAlbum)
                            } else {
                                PersistedCanvasEntry.fromMiss(now, ttl, hasAlbum)
                            }
                        runCatching { store.put(key, persistedEntry) }
                    }
                    if (recordDiagnostics) {
                        val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000L
                        CanvasDiagnosticsStore.recordLookup(
                            mediaId = query.mediaId,
                            artwork = outcome.artwork,
                            cacheStatus = CanvasCacheStatus.MISS_NETWORK,
                            resolutionTimeMs = elapsedMs,
                        )
                    }
                    outcome.artwork
                } finally {
                    synchronized(lock) { if (inflight[key]?.deferred === self) inflight.remove(key) }
                }
            }
        return Flight(deferred)
    }

    private suspend fun resolve(
        query: CanvasQuery,
        normalized: NormalizedArtworkQuery,
        priority: CanvasFormatPriority,
    ): Outcome {
        val ordered = orderProviders(activeProviders(), priority)
        val deadline = System.nanoTime() + totalTimeoutMs * 1_000_000
        var inconclusive = false
        var bestArtwork: CanvasArtwork? = null
        var bestRank = Int.MIN_VALUE

        for (index in ordered.indices) {
            val provider = ordered[index]
            val providerId = providerIdOf(provider)
            if (circuitBreaker.isOpen(providerId)) {
                inconclusive = true
                continue
            }
            if (bestArtwork != null && !canBeat(provider, bestRank, priority)) {
                continue
            }
            val remainingMs = (deadline - System.nanoTime()) / 1_000_000
            if (remainingMs <= 0) {
                inconclusive = true
                break
            }
            var candidate: CanvasCandidate? = null
            try {
                candidate =
                    withTimeout(minOf(providerTimeoutMs, remainingMs)) {
                        if (provider is AnimatedArtworkProvider) {
                            provider.find(query, normalized)
                        } else {
                            provider.find(query)
                        }
                    }
                circuitBreaker.recordSuccess(providerId)
            } catch (_: TimeoutCancellationException) {
                circuitBreaker.recordFailure(providerId)
                inconclusive = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (httpErr: CanvasHttpException) {
                circuitBreaker.recordFailure(providerId, httpCode = httpErr.code, retryAfterSec = httpErr.retryAfterSec)
                inconclusive = true
            } catch (_: Exception) {
                circuitBreaker.recordFailure(providerId)
                inconclusive = true
            }

            val artwork = candidate?.let { verified(provider, query, normalized, it) }
            if (artwork != null) {
                val rank = formatRank(artwork.format, priority)
                if (bestArtwork == null || rank > bestRank) {
                    // If a Spotify Canvas beats an earlier Apple Square cover, keep the Square cover as fallbackUrl!
                    bestArtwork =
                        if (bestArtwork != null && artwork.format == CanvasFormat.SPOTIFY_CANVAS && bestArtwork.portraitUrl == null) {
                            artwork.copy(url = bestArtwork.url, fallbackUrl = bestArtwork.fallbackUrl)
                        } else {
                            artwork
                        }
                    bestRank = rank
                }
                // Stop immediately if no remaining healthy provider can offer a higher-priority format.
                val hasBetterRemaining =
                    (index + 1 until ordered.size).any { nextIdx ->
                        val next = ordered[nextIdx]
                        !circuitBreaker.isOpen(providerIdOf(next)) && canBeat(next, bestRank, priority)
                    }
                if (!hasBetterRemaining) {
                    return Outcome(bestArtwork, false)
                }
            }
        }
        return Outcome(bestArtwork, if (bestArtwork != null) false else inconclusive)
    }

    private fun verified(
        provider: CanvasProvider,
        query: CanvasQuery,
        normalized: NormalizedArtworkQuery,
        candidate: CanvasCandidate,
    ): CanvasArtwork? {
        if (!CanvasUrls.isAcceptable(candidate.url)) return null
        val accepted =
            when {
                candidate.trustedTrackMatch -> true
                provider is AnimatedArtworkProvider ->
                    ArtworkQueryNormalizer.accepts(normalized, candidate, allowAlbumFallback = candidate.albumFallback)
                else -> CanvasMatcher.accepts(query, candidate)
            }
        if (!accepted) return null
        val safePortrait = candidate.portraitUrl?.takeIf { CanvasUrls.isAcceptable(it) }
        val safePortraitFallback = candidate.portraitFallbackUrl?.takeIf { it != safePortrait && CanvasUrls.isAcceptable(it) }
        val effectiveFormat = candidate.format ?: CanvasArtwork.defaultFormat(provider.source, safePortrait)
        val isVerticalFormat =
            effectiveFormat == CanvasFormat.SPOTIFY_CANVAS ||
                effectiveFormat == CanvasFormat.APPLE_TALL ||
                effectiveFormat == CanvasFormat.OTHER_PORTRAIT
        return CanvasArtwork(
            mediaId = query.mediaId,
            url = candidate.url,
            fallbackUrl = candidate.fallbackUrl?.takeIf { it != candidate.url && CanvasUrls.isAcceptable(it) },
            source = provider.source,
            title = candidate.title,
            artist = candidate.artist,
            album = candidate.album,
            portraitUrl = safePortrait?.takeUnless { it == candidate.url && !isVerticalFormat },
            portraitFallbackUrl = safePortraitFallback,
            format = effectiveFormat,
        )
    }

    private fun cacheKey(query: CanvasQuery, priority: CanvasFormatPriority): String {
        val base = CanvasMatcher.identity(query)
        return if (priority == CanvasFormatPriority.AUTO) base else "$base|${priority.storedValue}"
    }

    private fun providerIdOf(provider: CanvasProvider): String =
        (provider as? AnimatedArtworkProvider)?.providerId ?: provider.source.name.lowercase()

    private fun canBeat(
        provider: CanvasProvider,
        currentBestRank: Int,
        priority: CanvasFormatPriority,
    ): Boolean {
        val formats = (provider as? AnimatedArtworkProvider)?.supportedFormats.orEmpty()
        if (formats.isEmpty()) return false
        return formats.maxOf { formatRank(it, priority) } > currentBestRank
    }

    private fun orderProviders(
        list: List<CanvasProvider>,
        priority: CanvasFormatPriority,
    ): List<CanvasProvider> {
        if (list.size <= 1 || list.none { it is AnimatedArtworkProvider }) return list
        return list.withIndex()
            .sortedWith(
                compareByDescending<IndexedValue<CanvasProvider>> { (_, p) ->
                    val formats = (p as? AnimatedArtworkProvider)?.supportedFormats.orEmpty()
                    formats.maxOfOrNull { formatRank(it, priority) } ?: -1
                }.thenBy { it.index },
            ).map { it.value }
    }

    private fun formatRank(
        format: CanvasFormat,
        priority: CanvasFormatPriority,
    ): Int =
        when (priority) {
            CanvasFormatPriority.AUTO ->
                when (format) {
                    CanvasFormat.APPLE_TALL -> 4
                    CanvasFormat.SPOTIFY_CANVAS -> 3
                    CanvasFormat.OTHER_PORTRAIT -> 2
                    CanvasFormat.APPLE_SQUARE -> 1
                    CanvasFormat.OTHER_SQUARE -> 0
                }
            CanvasFormatPriority.FULLSCREEN_CANVAS ->
                when (format) {
                    CanvasFormat.SPOTIFY_CANVAS -> 4
                    CanvasFormat.APPLE_TALL -> 3
                    CanvasFormat.OTHER_PORTRAIT -> 2
                    CanvasFormat.APPLE_SQUARE -> 1
                    CanvasFormat.OTHER_SQUARE -> 0
                }
            CanvasFormatPriority.APPLE_TALL ->
                when (format) {
                    CanvasFormat.APPLE_TALL -> 4
                    CanvasFormat.APPLE_SQUARE -> 3
                    CanvasFormat.SPOTIFY_CANVAS -> 2
                    CanvasFormat.OTHER_PORTRAIT -> 1
                    CanvasFormat.OTHER_SQUARE -> 0
                }
            CanvasFormatPriority.SQUARE_COVER ->
                when (format) {
                    CanvasFormat.APPLE_SQUARE -> 4
                    CanvasFormat.OTHER_SQUARE -> 3
                    CanvasFormat.APPLE_TALL -> 2
                    CanvasFormat.OTHER_PORTRAIT -> 1
                    CanvasFormat.SPOTIFY_CANVAS -> 0
                }
        }

    companion object {
        private const val DEFAULT_PROVIDER_TIMEOUT_MS = 2_800L
        private const val DEFAULT_TOTAL_TIMEOUT_MS = 8_500L
        private const val SHARED_HIT_TTL_MS = 7L * 24 * 60 * 60 * 1000
        private const val SHARED_NEGATIVE_TTL_MS = 48L * 60 * 60 * 1000

        @Volatile
        private var pendingCacheDir: File? = null

        @Volatile
        private var sharedInitialized: Boolean = false

        /** The app's shared repository, with persistent disk cache attached lazily from App/UI context. */
        val shared: CanvasRepository by lazy {
            val initialStore =
                pendingCacheDir?.let { dir ->
                    FileCanvasPersistentStore(File(dir, "vibra_canvas_index_v2.json"))
                }
            CanvasRepository(
                providers = CanvasConfig.providers(),
                providerTimeoutMs = DEFAULT_PROVIDER_TIMEOUT_MS,
                totalTimeoutMs = DEFAULT_TOTAL_TIMEOUT_MS,
                maxEntries = 256,
                hitTtlMs = SHARED_HIT_TTL_MS,
                missTtlMs = SHARED_NEGATIVE_TTL_MS,
                persistentStore = initialStore,
                extraProviders = CanvasConfig::externalProviders,
            ).also { repo ->
                sharedInitialized = true
                if (initialStore == null) {
                    pendingCacheDir?.let { dir ->
                        repo.attachPersistentStore(FileCanvasPersistentStore(File(dir, "vibra_canvas_index_v2.json")))
                    }
                }
            }
        }

        fun ensureDiskCache(cacheDir: File) {
            pendingCacheDir = cacheDir
            if (sharedInitialized) {
                shared.attachPersistentStore(FileCanvasPersistentStore(File(cacheDir, "vibra_canvas_index_v2.json")))
            }
        }
    }
}

/**
 * Null for anything a catalogue could not identify: podcasts, local files, no credits.
 * Cleans channel suffixes (`- Topic`, `VEVO`, `Official`) and YTM video/packaging noise across
 * ALL tracks (not just music videos) and preserves duration + Spotify track id for higher hit-rate.
 */
fun MediaMetadata.toCanvasQuery(): CanvasQuery? {
    if (isPodcast || id.isLocalMediaId()) return null
    val cleanedArtists =
        artists
            .map { ArtworkQueryNormalizer.cleanArtistName(it.name) }
            .filter { it.isNotBlank() }
    val cleanedTitle =
        if (isMusicVideo) {
            app.vibra.player.cleanVideoTitle(title, cleanedArtists)
        } else {
            ArtworkQueryNormalizer.scrubTitle(title, cleanedArtists, stripRemaster = false)
        }.ifBlank { title }
    if (cleanedTitle.isBlank() || cleanedArtists.isEmpty()) return null
    return CanvasQuery(
        mediaId = id,
        title = cleanedTitle,
        artists = cleanedArtists,
        album = album?.title,
        durationSec = duration.takeIf { it > 0 },
        spotifyTrackId = spotifyTrackId?.takeIf { it.isNotBlank() },
    )
}
