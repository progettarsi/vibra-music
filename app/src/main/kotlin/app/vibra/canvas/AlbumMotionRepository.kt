/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.canvas

import androidx.compose.runtime.Immutable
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

/** Metadata needed to locate an album's looping motion artwork (1:1 cover video). */
data class AlbumMotionQuery(
    val albumId: String,
    val albumTitle: String,
    val artists: List<String>,
)

/** A provider's raw answer before strict [ArtworkQueryNormalizer.acceptsAlbum] and URL verification. */
data class AlbumMotionCandidate(
    val url: String,
    val fallbackUrl: String? = null,
    val artist: String?,
    val album: String?,
)

/** Verified looping cover clip for an album hero backdrop. */
@Immutable
data class AlbumMotionArtwork(
    val albumId: String,
    val url: String,
    val fallbackUrl: String? = null,
    val source: CanvasSource,
    val artist: String? = null,
    val album: String? = null,
)

/** Catalogue provider capable of resolving album-level motion artwork directly. */
interface AlbumMotionProvider {
    val source: CanvasSource

    suspend fun findAlbum(query: AlbumMotionQuery): AlbumMotionCandidate?
}

/**
 * Finds the looping motion cover (Boidu Apple / Apple AMP / M8tec) for an album detail hero.
 * Decoration only: never throws, uses per-provider timeouts + circuit breaker, caches hits and
 * negative misses in RAM + optional disk cache, deduplicates concurrent requests, and cancels
 * in-flight network calls when the last caller leaves the screen.
 */
class AlbumMotionRepository(
    private val providers: List<AlbumMotionProvider>,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val clock: () -> Long = System::currentTimeMillis,
    private val providerTimeoutMs: Long = 2_800,
    private val totalTimeoutMs: Long = 8_000,
    maxConcurrentLookups: Int = 2,
    private val maxEntries: Int = 96,
    private val hitTtlMs: Long = 6L * 60 * 60 * 1000,
    private val missTtlMs: Long = 20L * 60 * 1000,
    private val inconclusiveTtlMs: Long = 2L * 60 * 1000,
    private val circuitBreaker: ProviderCircuitBreaker = ProviderCircuitBreaker(clock),
    persistentStore: CanvasPersistentStore? = null,
) {
    private class Entry(val artwork: AlbumMotionArtwork?, val storedAt: Long, val ttl: Long)

    private class Flight(val deferred: Deferred<AlbumMotionArtwork?>) {
        var waiters = 0
    }

    private class Outcome(val artwork: AlbumMotionArtwork?, val inconclusive: Boolean)

    private val lock = Any()
    private val limiter = Semaphore(maxConcurrentLookups)
    private val inflight = HashMap<String, Flight>()
    private val cache =
        object : LinkedHashMap<String, Entry>(16, 0.75f, true) {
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

    fun attachPersistentStore(store: CanvasPersistentStore) {
        if (diskStore != null) return
        diskStore = store
        scope.launch { hydrateFromDisk(store) }
    }

    fun clearCache() {
        synchronized(lock) { cache.clear() }
        circuitBreaker.reset()
        diskStore?.let { store -> scope.launch { store.clear() } }
    }

    /** Already-cached motion artwork for [albumId], without touching the network. */
    fun cached(albumId: String): AlbumMotionArtwork? {
        if (albumId.isBlank()) return null
        return synchronized(lock) {
            val entry = cache[albumId] ?: return null
            if (clock() - entry.storedAt > entry.ttl) null else entry.artwork
        }
    }

    /** Resolves motion artwork for [query], or null if none exists or providers fail. */
    suspend fun motionFor(query: AlbumMotionQuery): AlbumMotionArtwork? {
        if (providers.isEmpty() || query.albumId.isBlank() || !CanvasMatcher.isAlbumIdentifiable(query.albumTitle, query.artists)) {
            return null
        }
        val key = query.albumId
        val flight =
            synchronized(lock) {
                usable(key)?.let { return it.artwork }
                val running = inflight[key] ?: start(key, query).also { inflight[key] = it }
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

    suspend fun motionFor(
        albumId: String,
        albumTitle: String,
        artists: List<String>,
    ): AlbumMotionArtwork? = motionFor(AlbumMotionQuery(albumId, albumTitle, artists))

    private fun hydrateFromDisk(store: CanvasPersistentStore) {
        if (diskHydrated) return
        val now = clock()
        val persisted = runCatching { store.loadAll(now) }.getOrDefault(emptyMap())
        synchronized(lock) {
            if (diskHydrated) return
            diskHydrated = true
            for ((k, item) in persisted) {
                if (cache.containsKey(k) || item.isExpired(now)) continue
                val artwork =
                    if (item.hit && !item.url.isNullOrBlank()) {
                        val src = runCatching { item.source?.let(CanvasSource::valueOf) }.getOrNull()
                        src?.let {
                            AlbumMotionArtwork(
                                albumId = k,
                                url = item.url,
                                fallbackUrl = item.fallbackUrl,
                                source = it,
                                artist = item.artist,
                                album = item.album,
                            )
                        }
                    } else {
                        null
                    }
                cache[k] = Entry(artwork, item.storedAtMs, item.ttlMs)
            }
        }
    }

    private fun usable(key: String): Entry? {
        val entry = cache[key] ?: return null
        return entry.takeIf { clock() - it.storedAt <= it.ttl }
    }

    private fun start(key: String, query: AlbumMotionQuery): Flight {
        val deferred =
            scope.async {
                val self = coroutineContext[Job]
                try {
                    val store = diskStore
                    if (store != null && !diskHydrated) {
                        hydrateFromDisk(store)
                        synchronized(lock) { usable(key)?.let { return@async it.artwork } }
                    }
                    val outcome = limiter.withPermit { resolve(query) }
                    val now = clock()
                    val ttl =
                        when {
                            outcome.artwork != null -> hitTtlMs
                            outcome.inconclusive -> inconclusiveTtlMs
                            else -> missTtlMs
                        }
                    synchronized(lock) {
                        cache[key] = Entry(outcome.artwork, now, ttl)
                    }
                    if (store != null && !outcome.inconclusive) {
                        val persisted =
                            if (outcome.artwork != null) {
                                PersistedCanvasEntry(
                                    hit = true,
                                    url = outcome.artwork.url,
                                    fallbackUrl = outcome.artwork.fallbackUrl,
                                    source = outcome.artwork.source.name,
                                    artist = outcome.artwork.artist,
                                    album = outcome.artwork.album,
                                    storedAtMs = now,
                                    ttlMs = ttl,
                                )
                            } else {
                                PersistedCanvasEntry.fromMiss(now, ttl, withAlbum = true)
                            }
                        runCatching { store.put(key, persisted) }
                    }
                    outcome.artwork
                } finally {
                    synchronized(lock) { if (inflight[key]?.deferred === self) inflight.remove(key) }
                }
            }
        return Flight(deferred)
    }

    private suspend fun resolve(query: AlbumMotionQuery): Outcome {
        val deadline = System.nanoTime() + totalTimeoutMs * 1_000_000
        var inconclusive = false
        for (provider in providers) {
            val providerId = (provider as? AnimatedArtworkProvider)?.providerId ?: provider.source.name.lowercase()
            if (circuitBreaker.isOpen(providerId)) {
                inconclusive = true
                continue
            }
            val remainingMs = (deadline - System.nanoTime()) / 1_000_000
            if (remainingMs <= 0) {
                inconclusive = true
                break
            }
            var candidate: AlbumMotionCandidate? = null
            try {
                candidate = withTimeout(minOf(providerTimeoutMs, remainingMs)) { provider.findAlbum(query) }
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
            val artwork = candidate?.let { verified(provider.source, query, it) }
            if (artwork != null) return Outcome(artwork, false)
        }
        return Outcome(null, inconclusive)
    }

    private fun verified(
        source: CanvasSource,
        query: AlbumMotionQuery,
        candidate: AlbumMotionCandidate,
    ): AlbumMotionArtwork? {
        if (!CanvasUrls.isAcceptable(candidate.url)) return null
        if (!ArtworkQueryNormalizer.acceptsAlbum(query.albumTitle, query.artists, candidate.album, candidate.artist)) return null
        return AlbumMotionArtwork(
            albumId = query.albumId,
            url = candidate.url,
            fallbackUrl = candidate.fallbackUrl?.takeIf { it != candidate.url && CanvasUrls.isAcceptable(it) },
            source = source,
            artist = candidate.artist,
            album = candidate.album,
        )
    }

    companion object {
        private const val SHARED_HIT_TTL_MS = 7L * 24 * 60 * 60 * 1000
        private const val SHARED_NEGATIVE_TTL_MS = 48L * 60 * 60 * 1000

        @Volatile
        private var pendingCacheDir: File? = null

        @Volatile
        private var sharedInitialized: Boolean = false

        val shared: AlbumMotionRepository by lazy {
            val initialStore =
                pendingCacheDir?.let { dir ->
                    FileCanvasPersistentStore(File(dir, "vibra_album_motion_index_v2.json"))
                }
            AlbumMotionRepository(
                providers = CanvasConfig.albumProviders(),
                hitTtlMs = SHARED_HIT_TTL_MS,
                missTtlMs = SHARED_NEGATIVE_TTL_MS,
                persistentStore = initialStore,
            ).also { repo ->
                sharedInitialized = true
                if (initialStore == null) {
                    pendingCacheDir?.let { dir ->
                        repo.attachPersistentStore(FileCanvasPersistentStore(File(dir, "vibra_album_motion_index_v2.json")))
                    }
                }
            }
        }

        fun ensureDiskCache(cacheDir: File) {
            pendingCacheDir = cacheDir
            if (sharedInitialized) {
                shared.attachPersistentStore(FileCanvasPersistentStore(File(cacheDir, "vibra_album_motion_index_v2.json")))
            }
        }
    }
}
