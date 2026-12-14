/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.mood

import androidx.media3.common.MediaItem
import app.vibra.playback.lazyMediaItems
import app.vibra.playback.metadataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.models.toMediaMetadata
import moe.rukamori.archivetune.playback.queues.Queue

/**
 * Instant-start Mood playback queue:
 * - Starts immediately with the mood's clean Quick Picks ([preloadItem] set for 0 ms latency).
 * - Always exposes [moodTitle] as [Queue.Status.title] so the Mood Hero Play/Cookie morph
 *   tracks active playback deterministically across navigation.
 * - Seamlessly appends radio tracks via `YouTube.next` when the initial picks finish.
 */
class MoodRadioQueue(
    private val moodTitle: String,
    private val songs: List<SongItem>,
    private val startIndex: Int = 0,
) : Queue {
    private val safeStartIndex = if (songs.isEmpty()) 0 else startIndex.coerceIn(songs.indices)
    private val queuedIds = songs.mapTo(HashSet()) { it.id }
    private var radioEndpoint: WatchEndpoint? =
        songs.getOrNull(safeStartIndex)?.let { WatchEndpoint(videoId = it.id) }
    private var continuation: String? = null
    private var radioSeeded = false

    override val preloadItem: MediaMetadata? = songs.getOrNull(safeStartIndex)?.toMediaMetadata()

    override suspend fun getInitialStatus(): Queue.Status =
        Queue.Status(
            title = moodTitle,
            items = songs.lazyMediaItems { metadataOf(it) },
            mediaItemIndex = safeStartIndex,
        )

    override fun hasNextPage(): Boolean = (!radioSeeded && radioEndpoint != null) || continuation != null

    override suspend fun nextPage(): List<MediaItem> {
        val endpoint = radioEndpoint ?: return emptyList()
        val nextResult =
            withContext(Dispatchers.IO) {
                YouTube
                    .next(
                        endpoint = endpoint,
                        continuation = continuation,
                        followAutomixPreview = true,
                    ).getOrNull()
            } ?: run {
                radioSeeded = true
                continuation = null
                return emptyList()
            }
        radioSeeded = true
        radioEndpoint = nextResult.endpoint
        continuation = nextResult.continuation
        val freshSongs =
            nextResult.items.filter { song ->
                MoodContentParser.isCleanAudioSong(song) && queuedIds.add(song.id)
            }
        return freshSongs.lazyMediaItems { metadataOf(it) }
    }
}

/**
 * Thin [Queue] decorator ensuring fallback queues (e.g. first mood playlist or album)
 * consistently report [overrideTitle] as [Queue.Status.title] while preserving full pagination
 * and auto-load-more semantics.
 */
class MoodTitleOverrideQueue(
    private val delegate: Queue,
    private val overrideTitle: String,
) : Queue {
    override val preloadItem: MediaMetadata?
        get() = delegate.preloadItem

    override suspend fun getInitialStatus(): Queue.Status =
        delegate.getInitialStatus().copy(title = overrideTitle)

    override fun shouldExpandToFullQueueWhenAutoLoadMoreDisabled(): Boolean =
        delegate.shouldExpandToFullQueueWhenAutoLoadMoreDisabled()

    override fun hasNextPage(): Boolean = delegate.hasNextPage()

    override suspend fun nextPage(): List<MediaItem> = delegate.nextPage()
}
