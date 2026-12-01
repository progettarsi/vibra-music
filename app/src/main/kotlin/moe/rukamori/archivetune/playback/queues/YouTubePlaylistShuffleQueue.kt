/*
 * Vibra (2026) — shuffle the whole online playlist with instant startup and background expansion.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package moe.rukamori.archivetune.playback.queues

import androidx.media3.common.MediaItem
import app.vibra.playback.lazyMediaItems
import app.vibra.playback.metadataOf
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import moe.rukamori.archivetune.models.MediaMetadata
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random

/**
 * Starts playback immediately from already-loaded songs (or the first page only when opened from a
 * menu without preloaded songs), then streams up to 19 continuation pages in the background and
 * mixes them into the upcoming queue.
 */
internal class YouTubePlaylistShuffleQueue(
    private val playlistId: String,
    private val initialTitle: String? = null,
    private val initialSongs: List<SongItem> = emptyList(),
    private val initialContinuation: String? = null,
    private val random: Random = Random.Default,
) : Queue {
    override val preloadItem: MediaMetadata? = null

    @Volatile
    private var remainingContinuation: String? = null
    private val seenKeys = linkedSetOf<String>()

    override suspend fun getInitialStatus(): Queue.Status {
        val title: String?
        val firstSongs: List<SongItem>
        if (initialSongs.isNotEmpty()) {
            title = initialTitle
            firstSongs = initialSongs
            remainingContinuation = initialContinuation?.takeIf { it.isNotBlank() }
        } else {
            val page = withContext(IO) { YouTube.playlist(playlistId).getOrThrow() }
            title = page.playlist.title ?: initialTitle
            firstSongs = page.songs
            remainingContinuation =
                page.songsContinuation?.takeIf { it.isNotBlank() }
                    ?: page.continuation?.takeIf { it.isNotBlank() }
        }

        val initialUnique =
            buildList(firstSongs.size) {
                for (song in firstSongs) {
                    if (seenKeys.add(playlistEntryKey(song))) add(song)
                }
            }.shuffled(random)

        return Queue.Status(
            title = title,
            items = initialUnique.lazyMediaItems { metadataOf(it) },
            mediaItemIndex = 0,
        )
    }

    fun hasRemainingPages(): Boolean = remainingContinuation != null

    suspend fun expandRemainingPages(
        maxAdditionalPages: Int = DEFAULT_MAX_PAGES - 1,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        onPage: suspend (List<MediaItem>) -> Unit,
    ) {
        val startToken = remainingContinuation?.takeIf { it.isNotBlank() } ?: return
        remainingContinuation = null
        loadRemainingShuffledPages(
            initialContinuation = startToken,
            seenKeys = seenKeys,
            next = { token ->
                val page = withContext(IO) { YouTube.playlistContinuation(token, playlistId).getOrThrow() }
                ShufflePlaylistPage(null, page.songs, page.continuation)
            },
            itemId = ::playlistEntryKey,
            maxPages = maxAdditionalPages,
            timeoutMs = timeoutMs,
            onPage = { songs ->
                if (songs.isNotEmpty()) {
                    onPage(songs.lazyMediaItems { metadataOf(it) })
                }
            },
        )
    }

    override fun hasNextPage(): Boolean = false
    override suspend fun nextPage(): List<MediaItem> = throw UnsupportedOperationException()

    companion object {
        private const val DEFAULT_MAX_PAGES = 20
        private const val DEFAULT_TIMEOUT_MS = 10_000L

        private fun playlistEntryKey(song: SongItem): String =
            song.setVideoId?.takeIf(String::isNotBlank)?.let { entry -> "entry:$entry" } ?: "video:${song.id}"

        fun create(
            playlistId: String,
            endpoint: WatchEndpoint,
            initialTitle: String? = null,
            initialSongs: List<SongItem> = emptyList(),
            initialContinuation: String? = null,
        ): Queue {
            val normalized = playlistId.removePrefix("VL")
            // Radio/mix continuations are generated recommendations, not finite playlists.
            return if (normalized.startsWith("RD")) YouTubeQueue.playlist(endpoint)
            else YouTubePlaylistShuffleQueue(
                playlistId = normalized,
                initialTitle = initialTitle,
                initialSongs = initialSongs,
                initialContinuation = initialContinuation,
            )
        }
    }
}

internal data class ShufflePlaylistPage<T>(val title: String?, val items: List<T>, val continuation: String?)
internal data class ShuffleExpansionResult(val pagesLoaded: Int, val limited: Boolean)

/**
 * Fetches continuation pages up to [maxPages] within [timeoutMs], deduplicating against [seenKeys]
 * and emitting each page's newly discovered items via [onPage]. Caller cancellation propagates.
 */
internal suspend fun <T> loadRemainingShuffledPages(
    initialContinuation: String?,
    seenKeys: MutableSet<String>,
    next: suspend (String) -> ShufflePlaylistPage<T>,
    itemId: (T) -> String,
    maxPages: Int = 19,
    timeoutMs: Long = 10_000L,
    onPage: suspend (List<T>) -> Unit,
): ShuffleExpansionResult {
    require(maxPages >= 0 && timeoutMs > 0)
    var token = initialContinuation?.takeIf { it.isNotBlank() } ?: return ShuffleExpansionResult(0, false)
    if (maxPages == 0) return ShuffleExpansionResult(0, true)

    val visited = mutableSetOf<String>()
    var loaded = 0
    var remaining: String? = token
    val completed = withTimeoutOrNull(timeoutMs) {
        while (true) {
            val current = remaining ?: break
            if (loaded >= maxPages || !visited.add(current)) break
            val page = try {
                next(current)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                break
            }
            loaded++
            val fresh = buildList(page.items.size) {
                for (item in page.items) {
                    if (seenKeys.add(itemId(item))) add(item)
                }
            }
            if (fresh.isNotEmpty()) {
                onPage(fresh)
            }
            remaining = page.continuation?.takeIf { it.isNotBlank() }
        }
        true
    } == true
    return ShuffleExpansionResult(loaded, !completed || remaining != null)
}
