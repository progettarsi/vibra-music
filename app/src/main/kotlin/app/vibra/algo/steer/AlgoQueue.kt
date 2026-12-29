/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.steer

import androidx.media3.common.MediaItem
import app.vibra.algo.AlgoEngine
import app.vibra.algo.AlgoTuning
import app.vibra.playback.lazyMediaItems
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.playback.queues.Queue

/**
 * The engine's own endless queue, behind "For You": press play and it keeps choosing. Each page is
 * picked when it is needed, from what the listener has accepted and rejected so far, so the queue
 * changes direction while it plays. When it has nothing left to offer it ends, and the automatic
 * radio (curated like any other) takes over.
 *
 * [proposals] are YouTube's own recommendations for this listener, kept as one of the sources.
 */
class AlgoQueue internal constructor(
    private val engine: AlgoEngine,
    private val title: String,
    private val first: List<MediaMetadata>,
    private val proposals: List<MediaMetadata>,
) : Queue, AlgoManaged {
    override val preloadItem: MediaMetadata? = null
    private val served = HashSet<String>().apply { first.forEach { add(it.id) } }
    private var exhausted = false

    override suspend fun getInitialStatus() = Queue.Status(title, first.lazyMediaItems { it }, 0)

    override fun hasNextPage() = !exhausted

    override suspend fun nextPage(): List<MediaItem> {
        if (!engine.active) {
            exhausted = true
            return emptyList()
        }
        val page = engine.steering.forYou(proposals, served, AlgoTuning.FOR_YOU_PAGE)
        if (page.size < 3) exhausted = true
        page.forEach { served += it.id }
        return page.lazyMediaItems { it }
    }
}
