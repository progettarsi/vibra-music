/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.canvas

import androidx.compose.runtime.Immutable
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout

/** Metadata needed to locate an album's looping motion artwork (1:1 cover video). */
data class AlbumMotionQuery(
    val albumId: String,
    val albumTitle: String,
    val artists: List<String>,
)

/** A provider's raw answer before strict [CanvasMatcher.acceptsAlbum] and URL verification. */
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
 * Finds the looping motion cover (Apple Music `editorialVideo` or Tidal `videoCover`) for an
 * album detail hero. Decoration only: never throws, caches hits/misses/inconclusive outcomes
 * separately, deduplicates concurrent requests, and cancels in-flight network calls when the
 * last caller leaves the screen.
 */
class AlbumMotionRepository(
    private val providers: List<AlbumMotionProvider>,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val clock: () -> Long = System::currentTimeMillis,
    private val providerTimeoutMs: Long = 6_000,
    private val totalTimeoutMs: Long = 12_000,
    maxConcurrentLookups: Int = 2,
    private val maxEntries: Int = 64,
    private val hitTtlMs: Long = 6L * 60 * 60 * 1000,
    private val missTtlMs: Long = 20L * 60 * 1000,
    private val inconclusiveTtlMs: Long = 2L * 60 * 1000,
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

    private fun usable(key: String): Entry? {
        val entry = cache[key] ?: return null
        return entry.takeIf { clock() - it.storedAt <= it.ttl }
    }

    private fun start(key: String, query: AlbumMotionQuery): Flight {
        val deferred =
            scope.async {
                val self = coroutineContext[Job]
                try {
                    val outcome = limiter.withPermit { resolve(query) }
                    synchronized(lock) {
                        val ttl =
                            when {
                                outcome.artwork != null -> hitTtlMs
                                outcome.inconclusive -> inconclusiveTtlMs
                                else -> missTtlMs
                            }
                        cache[key] = Entry(outcome.artwork, clock(), ttl)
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
            val remainingMs = (deadline - System.nanoTime()) / 1_000_000
            if (remainingMs <= 0) {
                inconclusive = true
                break
            }
            var candidate: AlbumMotionCandidate? = null
            try {
                candidate = withTimeout(minOf(providerTimeoutMs, remainingMs)) { provider.findAlbum(query) }
            } catch (_: TimeoutCancellationException) {
                inconclusive = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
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
        if (!CanvasMatcher.acceptsAlbum(query.albumTitle, query.artists, candidate.album, candidate.artist)) return null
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
        val shared: AlbumMotionRepository by lazy { AlbumMotionRepository(CanvasConfig.albumProviders()) }
    }
}
