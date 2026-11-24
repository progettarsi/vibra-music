/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.steer

import app.vibra.algo.signal.QueueKind
import moe.rukamori.archivetune.playback.queues.Queue
import moe.rukamori.archivetune.playback.queues.YouTubeQueue

/**
 * Only queues nobody ordered by hand may be steered: a radio (a YouTube queue that follows the
 * automix) and the engine's own queue. Albums, playlists and picked lists are left as they are.
 */
fun queueKindOf(queue: Queue): QueueKind =
    when {
        queue is AlgoManaged -> QueueKind.FOR_YOU
        queue is YouTubeQueue && queue.followAutomixPreview -> QueueKind.RADIO
        else -> QueueKind.LIST
    }

/** Marker for queues built by the engine itself. */
interface AlgoManaged
