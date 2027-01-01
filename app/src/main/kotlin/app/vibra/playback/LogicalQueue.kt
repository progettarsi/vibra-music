/* Vibra (2026) — GPL-3.0. Derived from ArchiveTune © Rukamori. */
package app.vibra.playback

import androidx.compose.runtime.Immutable
import java.io.Serializable
import java.util.concurrent.atomic.AtomicLong
import moe.rukamori.archivetune.models.MediaMetadata

@Immutable
class LogicalQueueRows internal constructor(
    val queueId: Long,
    val revision: Long,
    private val order: List<Long>,
    private val entries: Map<Long, QueueEntry>,
) : AbstractList<QueueEntry>() {
    override val size: Int
        get() = order.size

    override fun get(index: Int): QueueEntry = entries.getValue(order[index])

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other is LogicalQueueRows) {
            return queueId == other.queueId && revision == other.revision
        }
        if (other !is List<*> || size != other.size) return false
        return super.equals(other)
    }

    override fun hashCode(): Int = 31 * queueId.hashCode() + revision.hashCode()
}

data class QueueEntry(val uid: Long, val metadata: MediaMetadata) : Serializable {
    companion object {
        private const val serialVersionUID = 2L
    }
}

data class QueueContent(
    val queueId: Long,
    val revision: Long,
    val canonical: List<QueueEntry>,
    val order: List<Long>,
    val shuffled: Boolean,
) : Serializable {
    companion object {
        private const val serialVersionUID = 2L
    }
}

/** Android-free occurrence model. All published lists are immutable snapshots. */
class LogicalQueue {
    companion object {
        private val ids = AtomicLong(System.currentTimeMillis())
    }

    var content = QueueContent(ids.incrementAndGet(), 0, emptyList(), emptyList(), false)
        private set

    var currentUid: Long? = null
    private var byId = emptyMap<Long, QueueEntry>()
    private var indices = emptyMap<Long, Int>()
    val size
        get() = content.order.size

    val index
        get() = indices[currentUid] ?: 0

    var rows: List<QueueEntry> = LogicalQueueRows(content.queueId, content.revision, content.order, byId)
        private set

    fun indexOf(uid: Long) = indices[uid] ?: -1

    fun indexSnapshot(): Map<Long, Int> = indices

    fun entry(uid: Long) = byId[uid]

    fun select(index: Int) {
        currentUid = content.order.getOrNull(index)
    }

    fun reset(metadata: List<MediaMetadata>, index: Int) {
        val entries = metadata.map { QueueEntry(ids.incrementAndGet(), it) }
        publish(QueueContent(ids.incrementAndGet(), 0, entries, entries.map { it.uid }, false))
        select(index.coerceIn(0, (size - 1).coerceAtLeast(0)))
    }

    fun restore(content: QueueContent, selectedUid: Long?) {
        publish(content, validate = true)
        val highestUid = content.canonical.maxOfOrNull { it.uid } ?: 0L
        ids.updateAndGet { maxOf(it, highestUid, content.queueId) }
        currentUid = selectedUid?.takeIf { it in byId } ?: content.order.firstOrNull()
    }

    private fun publish(next: QueueContent, validate: Boolean = false) {
        // A shuffle changes traversal only. Existing views keep their immutable lookup tables.
        val entries =
            if (!validate && content.canonical === next.canonical) byId
            else next.canonical.associateBy { it.uid }
        val positions = HashMap<Long, Int>(next.order.size + next.order.size / 3 + 1)
        next.order.forEachIndexed { index, uid -> positions[uid] = index }
        if (validate) {
            // Validate a persisted queue against the two indices before exposing either one.
            require(entries.size == next.canonical.size && positions.size == next.order.size)
            require(entries.keys == positions.keys)
        }
        content = next
        byId = entries
        indices = positions
        rows = LogicalQueueRows(next.queueId, next.revision, next.order, entries)
    }

    fun setShuffle(enabled: Boolean, random: kotlin.random.Random = kotlin.random.Random.Default) {
        if (enabled == content.shuffled || size == 0) return
        val start = index + 1
        val pending = content.order.subList(start, start + userCount())
        val pendingSet = pending.toHashSet()
        val rest = content.canonical.map { it.uid }.filterNot { it in pendingSet }
        val order =
            if (enabled) {
                listOfNotNull(currentUid) +
                    pending +
                    rest.filterNot { it == currentUid }.shuffled(random)
            } else {
                val at = rest.indexOf(currentUid).coerceAtLeast(0) + 1
                rest.take(at) + pending + rest.drop(at)
            }
        publish(content.copy(revision = content.revision + 1, order = order, shuffled = enabled))
    }

    fun move(from: Int, to: Int) {
        if (from !in 0 until size || to !in 0 until size || from == to) return
        val order = content.order.toMutableList().apply { add(to, removeAt(from)) }
        val canonical = if (content.shuffled) content.canonical else order.map { byId.getValue(it) }
        publish(content.copy(revision = content.revision + 1, canonical = canonical, order = order))
    }

    fun moveRange(from: Int, until: Int, destination: Int) {
        require(from in 0..until && until <= size)
        val order = content.order.toMutableList()
        order.subList(from, until).clear()
        order.addAll(destination.coerceIn(0, order.size), content.order.subList(from, until))
        val canonical = if (content.shuffled) content.canonical else order.map { byId.getValue(it) }
        publish(content.copy(revision = content.revision + 1, canonical = canonical, order = order))
    }

    fun replace(from: Int, until: Int, metadata: List<MediaMetadata>) {
        require(from in 0..until && until <= size)
        val old = content.order.subList(from, until).map { byId.getValue(it) }
        val selected = currentUid
        val added =
            metadata.mapIndexed { index, data ->
                old.getOrNull(index)?.takeIf { it.metadata.id == data.id }?.copy(metadata = data)
                    ?: QueueEntry(ids.incrementAndGet(), data)
            }
        val replaced = old.map { it.uid }.toHashSet()
        val order = content.order.take(from) + added.map { it.uid } + content.order.drop(until)
        val canonical =
            if (!content.shuffled) {
                val all = byId + added.associateBy { it.uid }
                order.map { all.getValue(it) }
            } else {
                val at =
                    old.firstOrNull()?.let { item ->
                        content.canonical.indexOfFirst { it.uid == item.uid }
                    } ?: content.canonical.size
                val remaining = content.canonical.filterNot { it.uid in replaced }
                remaining.take(at) + added + remaining.drop(at)
            }
        publish(content.copy(revision = content.revision + 1, canonical = canonical, order = order))
        currentUid =
            selected?.takeIf { it in byId }
                ?: order.getOrNull(from.coerceAtMost((size - 1).coerceAtLeast(0)))
    }

    /**
     * Replaces [targetUids] only when every occurrence still exists in [content] and remains
     * contiguous in the exact same traversal order. Returns false without modifying the queue if
     * a concurrent removal or reorder invalidated the range.
     */
    fun replaceOccurrences(targetUids: List<Long>, metadata: List<MediaMetadata>): Boolean {
        if (targetUids.isEmpty()) return false
        val firstIndex = indices[targetUids[0]] ?: return false
        val until = firstIndex + targetUids.size
        if (until > content.order.size) return false
        for (offset in 1 until targetUids.size) {
            if (content.order[firstIndex + offset] != targetUids[offset]) return false
        }
        replace(firstIndex, until, metadata)
        return true
    }

    fun moveBefore(uids: List<Long>, anchor: Long?) {
        val selected = uids.filter { it in byId }
        val selectedSet = selected.toHashSet()
        val rest = content.order.filterNot { it in selectedSet }
        val at = anchor?.let { rest.indexOf(it).takeIf { index -> index >= 0 } } ?: rest.size
        val order = rest.take(at) + selected + rest.drop(at)
        val canonical = if (content.shuffled) content.canonical else order.map { byId.getValue(it) }
        publish(content.copy(revision = content.revision + 1, canonical = canonical, order = order))
    }

    /**
     * Re-orders [uids] among the slots they already occupy, all of them after [after]; every other
     * entry keeps its place. Entries the listener queued by hand are never moved.
     */
    fun permute(uids: List<Long>, after: Int): Boolean {
        if (uids.size < 2 || uids.toHashSet().size != uids.size) return false
        val slots = uids.map { indices[it] ?: return false }.sorted()
        if (slots.first() <= after) return false
        if (uids.any { byId.getValue(it).metadata.userQueued }) return false
        val order = content.order.toMutableList()
        slots.forEachIndexed { position, slot -> order[slot] = uids[position] }
        if (order == content.order) return false
        val canonical = if (content.shuffled) content.canonical else order.map { byId.getValue(it) }
        publish(content.copy(revision = content.revision + 1, canonical = canonical, order = order))
        return true
    }

    fun insert(metadata: List<MediaMetadata>, at: Int, userQueued: Boolean = false): List<Long> {
        if (metadata.isEmpty()) return emptyList()
        val added =
            metadata.map {
                QueueEntry(
                    ids.incrementAndGet(),
                    if (userQueued) it.copy(userQueued = true) else it,
                )
            }
        val index = at.coerceIn(0, size)
        val uids = added.map { it.uid }
        val order = content.order.take(index) + uids + content.order.drop(index)
        val canonicalAt =
            content.order.getOrNull(index)?.let { uid ->
                content.canonical.indexOfFirst { it.uid == uid }
            } ?: content.canonical.size
        val canonical =
            content.canonical.take(canonicalAt) + added + content.canonical.drop(canonicalAt)
        publish(content.copy(revision = content.revision + 1, canonical = canonical, order = order))
        if (currentUid == null) select(0)
        return uids
    }

    fun insertUser(metadata: List<MediaMetadata>, next: Boolean): List<Long> {
        val at = if (size == 0) 0 else index + 1 + if (next) 0 else userCount()
        return insert(metadata, at, true)
    }

    /**
     * Inserts [metadata] shuffled into the upcoming tail strictly after the current entry and any
     * user-queued entries right after it, leaving already-played, current, and user-queued entries
     * untouched.
     */
    fun mergeShuffledUpcoming(
        metadata: List<MediaMetadata>,
        random: kotlin.random.Random = kotlin.random.Random.Default,
    ) {
        if (metadata.isEmpty()) return
        val added = metadata.map { QueueEntry(ids.incrementAndGet(), it) }
        val split = if (size == 0) 0 else (index + 1 + userCount()).coerceAtMost(size)
        val prefix = content.order.take(split)
        val existingTail = content.order.drop(split)
        val mergedTail = (existingTail + added.map { it.uid }).shuffled(random)
        val order = prefix + mergedTail
        val canonical =
            if (!content.shuffled) {
                val all = byId + added.associateBy { it.uid }
                order.map { all.getValue(it) }
            } else {
                content.canonical + added
            }
        publish(content.copy(revision = content.revision + 1, canonical = canonical, order = order))
        if (currentUid == null) select(0)
    }

    fun userCount(): Int {
        val order = content.order
        val start = index + 1
        var end = start
        while (end < order.size && byId.getValue(order[end]).metadata.userQueued) end++
        return end - start
    }

    data class Removal(val original: QueueContent, val removed: Set<Long>, val currentUid: Long?)

    fun remove(uids: Set<Long>): Removal? {
        val removed = uids.intersect(byId.keys)
        if (removed.isEmpty()) return null
        val old = content
        val oldIndex = index
        val oldUid = currentUid
        val nextUid =
            if (oldUid !in byId || oldUid in removed) {
                old.order.subList(oldIndex + 1, old.order.size).firstOrNull { it !in removed }
                    ?: old.order.subList(0, oldIndex).lastOrNull { it !in removed }
            } else oldUid
        publish(
            old.copy(
                revision = old.revision + 1,
                canonical = old.canonical.filterNot { it.uid in removed },
                order = old.order.filterNot { it in removed },
            )
        )
        currentUid = nextUid
        return Removal(old, removed, oldUid)
    }

    fun retain(keep: (MediaMetadata) -> Boolean) {
        val rejected = rows.filterNot { keep(it.metadata) }.mapTo(mutableSetOf()) { it.uid }
        if (rejected.isNotEmpty()) remove(rejected)
    }

    fun undo(removal: Removal): Boolean {
        if (removal.original.queueId != content.queueId || removal.removed.any { it in byId })
            return false
        fun merge(original: List<Long>, now: List<Long>): List<Long> {
            val survivors = now.toHashSet()
            val after = mutableMapOf<Long?, MutableList<Long>>()
            var preceding: Long? = null
            original.forEach { uid ->
                if (uid in removal.removed) after.getOrPut(preceding) { mutableListOf() }.add(uid)
                else if (uid in survivors) preceding = uid
            }
            return buildList {
                addAll(after[null].orEmpty())
                now.forEach { uid ->
                    add(uid)
                    addAll(after[uid].orEmpty())
                }
            }
        }

        val restored =
            removal.original.canonical.filter { it.uid in removal.removed }.associateBy { it.uid }
        val all = byId + restored
        val canonical =
            merge(removal.original.canonical.map { it.uid }, content.canonical.map { it.uid }).map {
                all.getValue(it)
            }
        publish(
            content.copy(
                revision = content.revision + 1,
                canonical = canonical,
                order = merge(removal.original.order, content.order),
            )
        )
        if (currentUid == null)
            currentUid = removal.currentUid?.takeIf { it in byId } ?: content.order.firstOrNull()
        return true
    }

    /** At most 100 occurrences in traversal order, including wrap only for repeat-all. */
    fun window(repeatAll: Boolean): List<Long> {
        if (size <= 100) return content.order
        val cursor = index
        return if (repeatAll)
            List(100) { offset -> content.order[Math.floorMod(cursor - 20 + offset, size)] }
        else {
            val start = (cursor - 20).coerceIn(0, size - 100)
            content.order.subList(start, start + 100)
        }
    }
}
