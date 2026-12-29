/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.spotify

import androidx.media3.common.MediaItem
import app.vibra.diagnostics.VibraHealthLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import moe.rukamori.archivetune.extensions.toMediaItem
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.classifyInnerTubeError
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.models.toMediaMetadata
import moe.rukamori.archivetune.spotify.models.SpotifyTrack

/** Search abstraction so [SpotifyPlaybackResolver] stays deterministically unit-testable. */
interface SpotifyYouTubeSearcher {
    suspend fun searchSongs(query: String): List<SongItem>
    suspend fun searchVideos(query: String): List<SongItem>
}

object DefaultSpotifyYouTubeSearcher : SpotifyYouTubeSearcher {
    private const val SEARCH_TIMEOUT_MS = 15_000L

    override suspend fun searchSongs(query: String): List<SongItem> =
        withTimeout(SEARCH_TIMEOUT_MS) {
            YouTube
                .search(query = query, filter = YouTube.SearchFilter.FILTER_SONG)
                .getOrThrow()
                .items
                .filterIsInstance<SongItem>()
                .distinctBy { it.id }
        }

    override suspend fun searchVideos(query: String): List<SongItem> =
        withTimeout(SEARCH_TIMEOUT_MS) {
            YouTube
                .search(query = query, filter = YouTube.SearchFilter.FILTER_VIDEO)
                .getOrThrow()
                .items
                .filterIsInstance<SongItem>()
                .distinctBy { it.id }
        }
}

/**
 * Rich resolution result preserving [hadTransientError] so sync engines never poison
 * long-lived negative match caches when YouTube Music had a network/timeout/429 glitch.
 */
data class SpotifyTrackResolveOutcome(
    val metadata: MediaMetadata? = null,
    val confidence: Double = 0.0,
    val hadTransientError: Boolean = false,
)

object SpotifyPlaybackResolver {
    const val MIN_MATCH_THRESHOLD = SpotifyTrackScorer.SONG_MIN_THRESHOLD
    const val SYNC_MATCH_THRESHOLD = SpotifyTrackScorer.SONG_MIN_THRESHOLD
    private const val CACHE_MAX_SIZE = 512

    private val mutex = Mutex()
    private val cache =
        object : LinkedHashMap<String, MediaMetadata>(CACHE_MAX_SIZE, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MediaMetadata>?): Boolean = size > CACHE_MAX_SIZE
        }

    suspend fun clearMemoryCache() {
        mutex.withLock { cache.clear() }
    }

    suspend fun resolveToMediaItem(track: SpotifyTrack): MediaItem? = resolveToMetadata(track)?.toMediaItem()

    suspend fun resolveToMetadata(
        track: SpotifyTrack,
        minScore: Double = MIN_MATCH_THRESHOLD,
    ): MediaMetadata? =
        resolveToOutcome(
            track = track,
            minScore = minScore,
            searcher = DefaultSpotifyYouTubeSearcher,
            useCache = true,
        ).metadata

    /**
     * Cascading anti-cover resolution pipeline:
     * 1. In-memory LRU hit (0 network calls).
     * 2. ISRC search on `FILTER_SONG` (still validated via [SpotifyTrackScorer] against dirty/cover ISRCs).
     * 3. Structured `"$artist $cleanTitle"` (and album-enriched / raw query) on `FILTER_SONG`.
     * 4. Controlled `FILTER_VIDEO` fallback strictly gated by [SpotifyTrackScorer.VIDEO_MIN_THRESHOLD].
     */
    suspend fun resolveToOutcome(
        track: SpotifyTrack,
        minScore: Double = SYNC_MATCH_THRESHOLD,
        searcher: SpotifyYouTubeSearcher = DefaultSpotifyYouTubeSearcher,
        useCache: Boolean = true,
    ): SpotifyTrackResolveOutcome =
        withContext(Dispatchers.IO) {
            if (track.name.isBlank()) return@withContext SpotifyTrackResolveOutcome()

            if (useCache && track.id.isNotBlank()) {
                mutex.withLock {
                    cache[track.id]?.let {
                        return@withContext SpotifyTrackResolveOutcome(metadata = it, confidence = 1.0)
                    }
                }
            }

            val trackSpec =
                SpotifyTrackScorer.TrackSpec(
                    title = track.name,
                    artists = track.artists.map { it.name }.filter { it.isNotBlank() },
                    album = track.album?.name?.takeIf { it.isNotBlank() },
                    durationMs = track.durationMs,
                    isrc = track.isrc,
                )

            val songThreshold = minScore.coerceAtLeast(SpotifyTrackScorer.SONG_MIN_THRESHOLD)
            val videoThreshold = maxOf(songThreshold, SpotifyTrackScorer.VIDEO_MIN_THRESHOLD)

            var bestCandidate: SongItem? = null
            var bestScore = -1.0
            var hadTransientError = false

            fun evaluateCandidates(
                candidates: List<SongItem>,
                isVideo: Boolean,
                fromIsrcQuery: Boolean,
                threshold: Double,
            ) {
                for (item in candidates) {
                    val eval =
                        SpotifyTrackScorer.evaluate(
                            expected = trackSpec,
                            candidate =
                                SpotifyTrackScorer.CandidateSpec(
                                    title = item.title,
                                    artists = item.artists.map { it.name }.filter { it.isNotBlank() },
                                    album = item.album?.name,
                                    durationSec = item.duration,
                                    isVideo = isVideo,
                                    fromIsrcQuery = fromIsrcQuery,
                                ),
                            minThreshold = threshold,
                        )
                    if (eval.accepted && eval.score > bestScore) {
                        bestScore = eval.score
                        bestCandidate = item
                    }
                }
            }

            // ── Pass 1: ISRC on FILTER_SONG (if available) ────────────────────────
            val isrc = track.isrc
            if (!isrc.isNullOrBlank()) {
                val res = runCatchingCancellable { searcher.searchSongs(isrc) }
                if (res.isFailure) {
                    hadTransientError = true
                    res.exceptionOrNull()?.let { logSearchFailure("isrc", it) }
                } else {
                    evaluateCandidates(
                        candidates = res.getOrDefault(emptyList()),
                        isVideo = false,
                        fromIsrcQuery = true,
                        threshold = songThreshold,
                    )
                }
            }

            // ── Pass 2: Structured FILTER_SONG queries ────────────────────────────
            if (bestScore < SpotifyTrackScorer.SONG_FAST_ACCEPT_THRESHOLD) {
                val cleanQuery = SpotifyMapper.buildCleanSearchQuery(track)
                val albumQuery = SpotifyMapper.buildAlbumSearchQuery(track)
                val rawQuery = SpotifyMapper.buildSearchQuery(track)
                val songQueries =
                    buildList {
                        if (cleanQuery.isNotBlank()) add(cleanQuery)
                        if (!albumQuery.isNullOrBlank() && !albumQuery.equals(cleanQuery, ignoreCase = true)) {
                            add(albumQuery)
                        }
                        if (rawQuery.isNotBlank() && none { it.equals(rawQuery, ignoreCase = true) }) {
                            add(rawQuery)
                        }
                    }

                for (query in songQueries) {
                    val res = runCatchingCancellable { searcher.searchSongs(query) }
                    if (res.isFailure) {
                        hadTransientError = true
                        res.exceptionOrNull()?.let { logSearchFailure("song", it) }
                        continue
                    }
                    evaluateCandidates(
                        candidates = res.getOrDefault(emptyList()),
                        isVideo = false,
                        fromIsrcQuery = false,
                        threshold = songThreshold,
                    )
                    if (bestScore >= SpotifyTrackScorer.SONG_FAST_ACCEPT_THRESHOLD) break
                }
            }

            // ── Pass 3: Controlled FILTER_VIDEO fallback (only if no SONG passed) ─
            if (bestCandidate == null) {
                val cleanQuery = SpotifyMapper.buildCleanSearchQuery(track)
                if (cleanQuery.isNotBlank()) {
                    val videoQuery =
                        if (cleanQuery.contains("audio", ignoreCase = true)) cleanQuery else "$cleanQuery official audio"
                    val res = runCatchingCancellable { searcher.searchVideos(videoQuery) }
                    if (res.isFailure) {
                        hadTransientError = true
                        res.exceptionOrNull()?.let { logSearchFailure("video", it) }
                    } else {
                        evaluateCandidates(
                            candidates = res.getOrDefault(emptyList()),
                            isVideo = true,
                            fromIsrcQuery = false,
                            threshold = videoThreshold,
                        )
                    }
                }
            }

            val best = bestCandidate
            if (best == null) {
                return@withContext SpotifyTrackResolveOutcome(
                    metadata = null,
                    confidence = 0.0,
                    hadTransientError = hadTransientError,
                )
            }

            val bestMetadata = best.toMediaMetadata()
            // Vibra: preserve bestMetadata.album (YouTube MPREb_... browseId) instead of overwriting
            // with raw Spotify album IDs, which previously broke "Go to album" navigation.
            val metadata =
                bestMetadata.copy(
                    thumbnailUrl = SpotifyMapper.getTrackThumbnail(track) ?: best.thumbnail,
                    duration = if (track.durationMs > 0) track.durationMs / 1000 else best.duration ?: -1,
                    explicit = track.explicit || best.explicit,
                    album = bestMetadata.album,
                    spotifyTrackId = track.id.takeIf(String::isNotBlank),
                )

            if (useCache && track.id.isNotBlank()) {
                mutex.withLock {
                    cache[track.id] = metadata
                }
            }
            SpotifyTrackResolveOutcome(
                metadata = metadata,
                confidence = bestScore,
                hadTransientError = false,
            )
        }

    // Vibra: log classified search failures during Spotify->YouTube track resolution.
    private fun logSearchFailure(pass: String, error: Throwable) {
        val classified = error.classifyInnerTubeError()
        VibraHealthLogger.warn(
            category = "SPOTIFY_RESOLVE",
            message = "pass=$pass category=${classified.category} status=${classified.httpStatus ?: "none"} cause=${classified.causeName}",
            throwable = error,
        )
    }

    private inline fun <T> runCatchingCancellable(block: () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            Result.failure(t)
        }
}
