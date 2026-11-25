/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.spotify

import androidx.media3.common.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.extensions.toMediaItem
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.models.toMediaMetadata
import moe.rukamori.archivetune.spotify.models.SpotifyTrack

object SpotifyPlaybackResolver {
    const val MIN_MATCH_THRESHOLD = 0.35
    const val SYNC_MATCH_THRESHOLD = 0.60
    private const val CACHE_MAX_SIZE = 512

    private val mutex = Mutex()
    private val cache =
        object : LinkedHashMap<String, MediaMetadata>(CACHE_MAX_SIZE, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MediaMetadata>?): Boolean = size > CACHE_MAX_SIZE
        }

    suspend fun resolveToMediaItem(track: SpotifyTrack): MediaItem? = resolveToMetadata(track)?.toMediaItem()

    suspend fun resolveToMetadata(
        track: SpotifyTrack,
        minScore: Double = MIN_MATCH_THRESHOLD,
    ): MediaMetadata? =
        withContext(Dispatchers.IO) {
            if (track.id.isNotBlank()) {
                mutex.withLock {
                    cache[track.id]?.let { return@withContext it }
                }
            }

            val precomputed =
                SpotifyMapper.precompute(
                    title = track.name,
                    artist = track.artists.joinToString(" ") { it.name },
                    durationMs = track.durationMs,
                )

            val primaryQuery = SpotifyMapper.buildSearchQuery(track)
            val cleanQuery = SpotifyMapper.buildCleanSearchQuery(track)
            val queries =
                buildList {
                    if (primaryQuery.isNotBlank()) add(primaryQuery)
                    if (cleanQuery.isNotBlank() && cleanQuery != primaryQuery) add(cleanQuery)
                }

            var bestCandidate: SongItem? = null
            var bestScore = -1.0

            for (query in queries) {
                val searchResult =
                    YouTube
                        .search(
                            query = query,
                            filter = YouTube.SearchFilter.FILTER_SONG,
                        ).getOrNull() ?: continue

                val candidates =
                    searchResult.items
                        .filterIsInstance<SongItem>()
                        .distinctBy { it.id }
                if (candidates.isEmpty()) continue

                val (candidate, score) =
                    candidates
                        .map { item ->
                            item to
                                SpotifyMapper.matchScorePrecomputed(
                                    precomputed = precomputed,
                                    candidateTitle = item.title,
                                    candidateArtist = item.artists.joinToString(" ") { it.name },
                                    candidateDurationSec = item.duration,
                                )
                        }.maxByOrNull { it.second } ?: continue

                if (score > bestScore) {
                    bestScore = score
                    bestCandidate = candidate
                }
                if (bestScore >= minScore) break
            }

            val best = bestCandidate ?: return@withContext null
            if (bestScore < minScore) return@withContext null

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

            if (track.id.isNotBlank()) {
                mutex.withLock {
                    cache[track.id] = metadata
                }
            }
            metadata
        }
}
