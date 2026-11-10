/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.signal

import app.vibra.algo.AlgoTuning
import app.vibra.playback.QueueEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.models.MediaMetadata

/** What kind of queue is playing, as far as the engine is allowed to act on it. */
enum class QueueKind { LIST, RADIO, FOR_YOU }

/** A fact about one track, before it is turned into an outcome. */
data class RawSignal(
    val metadata: MediaMetadata?,
    val songId: String,
    val playedMs: Long,
    val cause: AdvanceCause?,
    val outcome: Outcome?,
    val source: SignalSource,
    val at: Long,
)

/** Where a track that starts playing came from. */
internal fun sourceOf(metadata: MediaMetadata, firstOfQueue: Boolean, kind: QueueKind): SignalSource =
    when {
        metadata.userQueued || firstOfQueue -> SignalSource.USER_PICK
        metadata.algoOrigin == AlgoOrigin.ENGINE -> SignalSource.ENGINE
        metadata.algoOrigin == AlgoOrigin.FOR_YOU -> SignalSource.FOR_YOU
        metadata.algoOrigin == AlgoOrigin.RADIO || kind == QueueKind.RADIO -> SignalSource.RADIO_YT
        kind == QueueKind.FOR_YOU -> SignalSource.FOR_YOU
        else -> SignalSource.LIST
    }

/**
 * Watches playback and reports how each track ended. It lives on the main thread, next to the
 * player. The transition reason the player reports cannot tell a user's "next" from a crossfade or
 * an error recovery (they are all seeks), so the callers that know announce their intent with
 * [noteAdvance] just before moving on.
 */
class SignalRecorder(
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val sink: (RawSignal) -> Unit,
) {
    private class Playing(val metadata: MediaMetadata, val source: SignalSource)

    private var playing: Playing? = null
    private var cause: AdvanceCause? = null
    private var causeAt = 0L
    private var kind = QueueKind.LIST
    private var firstOfQueue = false
    private var removalJob: Job? = null

    val queueKind get() = kind

    fun noteAdvance(next: AdvanceCause) {
        cause = next
        causeAt = clock()
    }

    fun onQueueStarted(next: QueueKind) {
        kind = next
        firstOfQueue = true
        noteAdvance(AdvanceCause.NEW_QUEUE)
    }

    /** The automatic queue took over after a list ended: what follows is radio, nobody picked it. */
    fun onQueueContinued(next: QueueKind) {
        kind = next
    }

    /**
     * Called when the player moves to another item, before the play-time counter is reset:
     * [playedMs] still belongs to the track that is leaving.
     */
    fun onTransition(playedMs: Long, fallback: AdvanceCause, incoming: MediaMetadata?) {
        val now = clock()
        val announced = cause?.takeIf { now - causeAt <= AlgoTuning.CAUSE_FRESH_MS }
        cause = null
        playing?.let { leaving ->
            sink(
                RawSignal(
                    metadata = leaving.metadata,
                    songId = leaving.metadata.id,
                    playedMs = playedMs,
                    cause = announced ?: fallback,
                    outcome = null,
                    source = leaving.source,
                    at = now,
                ),
            )
        }
        playing =
            incoming?.takeUnless { it.isPodcast }?.let {
                Playing(it, sourceOf(it, firstOfQueue, kind)).also { firstOfQueue = false }
            }
    }

    /** Playback stopped for good (queue cleared): nothing more will be said about the current track. */
    fun onStopped() {
        playing = null
        cause = null
    }

    /**
     * Removing a row from the queue says "not this". The queue offers an undo, and its snackbar is
     * not a reliable end marker, so the signal waits on its own timer and [onRestored] cancels it.
     */
    fun onRemoved(entries: List<QueueEntry>) {
        removalJob?.cancel()
        val current = playing?.metadata?.id
        val removed =
            entries.map { it.metadata }.filter { !it.isPodcast && it.id != current }.distinctBy { it.id }
        // Clearing half the queue at once is tidying up, not a verdict on each song.
        if (removed.isEmpty() || removed.size > AlgoTuning.REMOVAL_BULK_LIMIT) return
        removalJob =
            scope.launch {
                delay(AlgoTuning.REMOVAL_CONFIRM_MS)
                val now = clock()
                removed.forEach {
                    sink(RawSignal(it, it.id, 0L, null, Outcome.QUEUE_REMOVED, sourceOf(it, false, kind), now))
                }
            }
    }

    fun onRestored() {
        removalJob?.cancel()
        removalJob = null
    }

    fun onLikeChanged(songId: String, liked: Boolean) {
        val metadata = playing?.metadata?.takeIf { it.id == songId }
        sink(
            RawSignal(
                metadata = metadata,
                songId = songId,
                playedMs = 0L,
                cause = null,
                outcome = if (liked) Outcome.LIKED else Outcome.UNLIKED,
                source = playing?.takeIf { it.metadata.id == songId }?.source ?: SignalSource.OTHER,
                at = clock(),
            ),
        )
    }
}
