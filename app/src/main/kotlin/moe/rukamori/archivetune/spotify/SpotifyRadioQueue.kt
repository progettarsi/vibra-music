/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package moe.rukamori.archivetune.spotify

import androidx.media3.common.MediaItem
import app.vibra.spotify.db.SpotifyMatchCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.playback.queues.Queue
import moe.rukamori.archivetune.spotify.models.SpotifyTrack
import timber.log.Timber

/**
 * Algorithmic radio/autoplay [Queue] powered by Spotify's Song Radio / Autoplay engine,
 * lazily resolving tracks to YouTube Music for playback and falling back seamlessly to
 * [fallback] (YouTube Music Radio) whenever Spotify is unavailable, rate-limited, or exhausted.
 */
class SpotifyRadioQueue(
    private val seed: MediaMetadata,
    private val spotifyLibrary: SpotifyLibraryRepository,
    private val database: MusicDatabase,
    private val fallback: Queue,
    override val preloadItem: MediaMetadata? = seed,
    private val radioLimit: Int = DEFAULT_RADIO_LIMIT,
) : Queue {
    private val spotifyTracks = mutableListOf<SpotifyTrack>()
    private var resolveOffset = 0
    private var usingFallback = false
    private var fallbackInitialized = false

    override suspend fun getInitialStatus(): Queue.Status =
        withContext(Dispatchers.IO) {
            val loadedSpotify = loadSpotifyRadioTracks()
            if (loadedSpotify.isNotEmpty()) {
                spotifyTracks += loadedSpotify
                val initialItems = resolveNextSpotifyBatch(INITIAL_RESOLVE_BATCH)
                if (initialItems.isNotEmpty()) {
                    return@withContext Queue.Status(
                        title = seed.title,
                        items = initialItems,
                        mediaItemIndex = 0,
                    )
                }
            }

            usingFallback = true
            fallbackInitialized = true
            fallback.getInitialStatus()
        }

    override fun hasNextPage(): Boolean =
        if (!usingFallback && resolveOffset < spotifyTracks.size) {
            true
        } else {
            !fallbackInitialized || fallback.hasNextPage()
        }

    override suspend fun nextPage(): List<MediaItem> =
        withContext(Dispatchers.IO) {
            if (!usingFallback && resolveOffset < spotifyTracks.size) {
                val batch = resolveNextSpotifyBatch(NEXT_RESOLVE_BATCH)
                if (batch.isNotEmpty()) return@withContext batch
            }

            usingFallback = true
            if (!fallbackInitialized) {
                fallbackInitialized = true
                return@withContext runCatching { fallback.getInitialStatus().items }.getOrDefault(emptyList())
            }
            if (fallback.hasNextPage()) {
                runCatching { fallback.nextPage() }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
        }

    private suspend fun loadSpotifyRadioTracks(): List<SpotifyTrack> {
        return try {
            val spotifyTrackId = resolveSeedSpotifyTrackId() ?: return emptyList()
            val seedUri = "spotify:track:$spotifyTrackId"
            spotifyLibrary
                .radioTracks(seedTrackUri = seedUri, limit = radioLimit)
                .filter { it.id.isNotBlank() && it.id != spotifyTrackId && !it.isLocal }
                .distinctBy { it.id }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Timber.d("SpotifyRadioQueue falling back to YouTube Radio (%s)", e.javaClass.simpleName)
            emptyList()
        }
    }

    private suspend fun resolveSeedSpotifyTrackId(): String? {
        seed.spotifyTrackId?.takeIf { it.isNotBlank() }?.let { return it }

        // Fast 0 ms lookup from persistent sync match cache.
        spotifySeedMatchResult {
            database.spotifySync.matchByLocal(SpotifyMatchCache.KIND_TRACK, seed.id)?.sourceId
        }.getOrNull()?.takeIf { it.isNotBlank() }?.let { return it }

        // Last resort: single Spotify search for the seed track.
        val artist = seed.artists.firstOrNull()?.name.orEmpty()
        val query = listOf(artist, seed.title).filter { it.isNotBlank() }.joinToString(" ")
        if (query.isBlank()) return null

        val precomputed =
            SpotifyMapper.precompute(
                title = seed.title,
                artist = seed.artists.joinToString(" ") { it.name },
                durationMs = if (seed.duration > 0) seed.duration * 1000 else 0,
            )
        val candidates =
            runCatching {
                spotifyLibrary.withAuthenticatedCall {
                    Spotify.search(query = query, types = listOf("track"), limit = 5).getOrThrow()
                }
            }.getOrNull()?.tracks?.items.orEmpty()

        return candidates
            .map { candidate ->
                candidate to
                    SpotifyMapper.matchScorePrecomputed(
                        precomputed = precomputed,
                        candidateTitle = candidate.name,
                        candidateArtist = candidate.artists.joinToString(" ") { it.name },
                        candidateDurationSec = if (candidate.durationMs > 0) candidate.durationMs / 1000 else null,
                    )
            }.maxByOrNull { it.second }
            ?.takeIf { it.second >= SEED_MATCH_THRESHOLD }
            ?.first
            ?.id
    }

    private suspend fun resolveNextSpotifyBatch(batchSize: Int): List<MediaItem> {
        val resolved = mutableListOf<MediaItem>()
        while (resolved.isEmpty() && resolveOffset < spotifyTracks.size) {
            val end = (resolveOffset + batchSize).coerceAtMost(spotifyTracks.size)
            val slice = spotifyTracks.subList(resolveOffset, end).toList()
            resolveOffset = end
            val items =
                coroutineScope {
                    slice
                        .map { track ->
                            async {
                                runCatching {
                                    SpotifyPlaybackResolver.resolveToMediaItem(track)
                                }.getOrNull()
                            }
                        }.awaitAll()
                        .filterNotNull()
                        .filter { it.mediaId != seed.id }
                }
            resolved += items
        }
        return resolved
    }

    companion object {
        private const val DEFAULT_RADIO_LIMIT = 30
        private const val INITIAL_RESOLVE_BATCH = 8
        private const val NEXT_RESOLVE_BATCH = 10
        private const val SEED_MATCH_THRESHOLD = 0.55
    }
}

internal suspend fun <T> spotifySeedMatchResult(block: suspend () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        Result.failure(error)
    }
