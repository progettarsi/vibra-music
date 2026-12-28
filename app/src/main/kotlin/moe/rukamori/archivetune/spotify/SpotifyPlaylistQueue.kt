/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.spotify

import androidx.media3.common.MediaItem
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.playback.queues.Queue
import moe.rukamori.archivetune.spotify.models.SpotifyPaging
import moe.rukamori.archivetune.spotify.models.SpotifyPlaylistTrack
import moe.rukamori.archivetune.spotify.models.SpotifyTrack

class SpotifyPlaylistQueue internal constructor(
    private val playlistId: String? = null,
    private val title: String? = null,
    private val initialTracks: List<SpotifyTrack> = emptyList(),
    private val startIndex: Int = 0,
    override val preloadItem: MediaMetadata? = null,
    private val trackResolver: suspend (SpotifyTrack) -> MediaItem? = SpotifyPlaybackResolver::resolveToMediaItem,
    private val pageFetcher: suspend (playlistId: String, limit: Int, offset: Int) -> SpotifyPaging<SpotifyPlaylistTrack> = { id, limit, offset ->
        Spotify.playlistTracks(playlistId = id, limit = limit, offset = offset).getOrThrow()
    },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : Queue {
    constructor(
        playlistId: String? = null,
        title: String? = null,
        initialTracks: List<SpotifyTrack> = emptyList(),
        startIndex: Int = 0,
        preloadItem: MediaMetadata? = null,
    ) : this(
        playlistId = playlistId,
        title = title,
        initialTracks = initialTracks,
        startIndex = startIndex,
        preloadItem = preloadItem,
        trackResolver = SpotifyPlaybackResolver::resolveToMediaItem,
    )

    private val allTracks = mutableListOf<SpotifyTrack>()
    private var resolveOffset = 0
    private var apiFetchOffset = 0
    private var apiTotal = 0
    private var apiHasMore = true

    override suspend fun getInitialStatus(): Queue.Status =
        withContext(ioDispatcher) {
            if (initialTracks.isNotEmpty()) {
                allTracks += initialTracks
                apiTotal = initialTracks.size
                apiFetchOffset = apiTotal
                apiHasMore = false
            } else {
                fetchNextApiPage()
            }

            while (startIndex >= allTracks.size && apiHasMore) {
                fetchNextApiPage()
            }

            if (allTracks.isEmpty()) {
                return@withContext Queue.Status(title = title, items = emptyList(), mediaItemIndex = 0)
            }

            // Vibra: progressively resolve a small initial window starting from targetIndex so playback
            // starts quickly without bursting InnerTube search for every track in the playlist/mix.
            val targetIndex = startIndex.coerceIn(allTracks.indices)
            resolveOffset = targetIndex
            val initialItems = resolveNextNonEmptyWindow(INITIAL_RESOLVE_BATCH)
            if (initialItems.isEmpty()) {
                return@withContext Queue.Status(title = title, items = emptyList(), mediaItemIndex = 0)
            }

            Queue.Status(
                title = title,
                items = initialItems,
                mediaItemIndex = 0,
            )
        }

    override fun hasNextPage(): Boolean = resolveOffset < allTracks.size || apiHasMore

    override suspend fun nextPage(): List<MediaItem> =
        withContext(ioDispatcher) {
            resolveNextNonEmptyWindow(RESOLVE_BATCH_SIZE)
        }

    private suspend fun resolveNextNonEmptyWindow(windowSize: Int): List<MediaItem> {
        while (true) {
            while (resolveOffset >= allTracks.size && apiHasMore) {
                fetchNextApiPage()
            }
            if (resolveOffset >= allTracks.size) return emptyList()

            val end = (resolveOffset + windowSize).coerceAtMost(allTracks.size)
            val batch = allTracks.subList(resolveOffset, end).toList()
            resolveOffset = end
            val resolved = resolveTracks(batch)
            if (resolved.isNotEmpty()) return resolved
        }
    }

    private suspend fun resolveTracks(tracks: List<SpotifyTrack>): List<MediaItem> =
        coroutineScope {
            // Vibra: cap concurrent YouTube Music search lookups per batch to avoid triggering 429 throttling.
            val concurrencyGate = Semaphore(MAX_RESOLVE_CONCURRENCY)
            tracks
                .map { track ->
                    async {
                        concurrencyGate.withPermit {
                            trackResolver(track)
                        }
                    }
                }.awaitAll()
                .filterNotNull()
        }

    private suspend fun fetchNextApiPage() {
        if (!apiHasMore) return
        val id = playlistId ?: run {
            apiHasMore = false
            return
        }
        val result = pageFetcher(id, SPOTIFY_PAGE_SIZE, apiFetchOffset)
        apiTotal = result.total
        val fetched = result.items.mapNotNull { it.track?.takeUnless(SpotifyTrack::isLocal) }
        allTracks += fetched
        // Vibra: advance using rawCount so filtered/local items never shift or prematurely truncate pagination.
        val step = result.rawCount.coerceAtLeast(result.items.size)
        apiFetchOffset += step
        apiHasMore = step > 0 && apiFetchOffset < apiTotal
    }

    companion object {
        private const val SPOTIFY_PAGE_SIZE = 50
        internal const val INITIAL_RESOLVE_BATCH = 5
        internal const val RESOLVE_BATCH_SIZE = 10
        internal const val MAX_RESOLVE_CONCURRENCY = 3
    }
}
