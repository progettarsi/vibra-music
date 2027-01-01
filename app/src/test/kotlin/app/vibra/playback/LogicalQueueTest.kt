/* Vibra (2026) — GPL-3.0. */
package app.vibra.playback

import moe.rukamori.archivetune.models.MediaMetadata
import org.junit.Assert.*
import org.junit.Test

class LogicalQueueTest {
    private fun songs(size: Int) =
        List(size) { MediaMetadata("id$it", "Song $it", emptyList(), 60) }

    @Test
    fun userCountReadsOnlyTheContiguousRunAfterTheCursor() {
        val queue = LogicalQueue()
        assertEquals(0, queue.userCount())
        queue.reset(songs(10_000), 9_990)
        queue.insert(songs(2), 9_991, userQueued = true)
        queue.insert(songs(1), 9_994, userQueued = true)
        val original = queue.content.order
        var reads = 0
        val counted =
            object : AbstractList<Long>() {
                override val size = original.size
                override fun get(index: Int): Long {
                    reads++
                    return original[index]
                }
            }
        queue.restore(queue.content.copy(order = counted), queue.currentUid)
        reads = 0
        assertEquals(2, queue.userCount())
        assertEquals(3, reads)
        queue.setShuffle(true, kotlin.random.Random(1))
        assertEquals(2, queue.userCount())
        queue.select(queue.size - 1)
        assertEquals(0, queue.userCount())
    }

    @Test
    fun invalidRestoreDoesNotPublishPartialIndices() {
        val queue = LogicalQueue().apply { reset(songs(3), 1) }
        val snapshot = queue.content
        val cursor = queue.currentUid
        val rows = queue.rows
        for (invalid in listOf(
            snapshot.copy(canonical = List(3) { snapshot.canonical[0] }),
            snapshot.copy(order = snapshot.order.dropLast(1) + Long.MIN_VALUE),
            snapshot.copy(order = snapshot.order.dropLast(1)),
        )) {
            assertThrows(IllegalArgumentException::class.java) { queue.restore(invalid, null) }
            assertSame(snapshot, queue.content)
            assertSame(rows, queue.rows)
            assertEquals(cursor, queue.currentUid)
            assertEquals(1, queue.index)
        }
    }

    @Test
    fun boundedWindowsCoverEveryPositionAndWrapWithoutDuplicatingOccurrences() {
        for (size in listOf(0, 1, 100, 1000, 10000)) {
            val queue = LogicalQueue().apply { reset(songs(size), 0) }
            for (index in
                listOf(0, 1, 19, 20, 99, 100, size / 2, size - 1).filter { it in 0 until size }) {
                queue.select(index)
                for (repeat in listOf(false, true)) {
                    val window = queue.window(repeat)
                    assertEquals(minOf(size, 100), window.size)
                    assertEquals(window.size, window.toSet().size)
                    assertTrue(queue.currentUid in window)
                }
            }
        }
    }

    @Test
    fun adjacentRefillKeepsCurrentOccurrence() {
        val queue = LogicalQueue().apply { reset(songs(10000), 0) }
        for (index in 0 until 10000) {
            queue.select(index)
            val window = queue.window(false)
            assertTrue(queue.currentUid in window)
            assertTrue(window.size <= 100)
        }
    }

    @Test
    fun duplicatesHaveSeparateKeysAndUndoRestoresOnlyTheRemovedOccurrence() {
        val duplicate = songs(1).single()
        val queue = LogicalQueue().apply { reset(listOf(duplicate, duplicate, duplicate), 0) }
        val old = queue.content.order
        assertEquals(3, old.toSet().size)
        val removal = queue.remove(setOf(old[1]))!!
        queue.insert(songs(1), 1)
        val added = queue.content.order[1]
        assertTrue(queue.undo(removal))
        assertEquals(listOf(old[0], old[1], added, old[2]), queue.content.order)
    }

    @Test
    fun undoFromAnotherSourceIsRejected() {
        val queue = LogicalQueue().apply { reset(songs(3), 0) }
        val removal = queue.remove(setOf(queue.content.order[1]))!!
        queue.reset(songs(4), 1)
        assertFalse(queue.undo(removal))
        assertEquals(4, queue.size)
    }

    @Test
    fun shuffleIsGlobalKeepsCurrentAndPreservesPendingUserPriority() {
        val queue =
            LogicalQueue().apply {
                reset(songs(1000), 500)
                insertUser(songs(2), true)
            }
        val current = queue.currentUid
        val pending = queue.content.order.drop(queue.index + 1).take(2)
        val all = queue.content.order.toSet()
        queue.setShuffle(true, kotlin.random.Random(12))
        assertEquals(current, queue.content.order.first())
        assertEquals(pending, queue.content.order.drop(1).take(2))
        assertEquals(all, queue.content.order.toSet())
        queue.setShuffle(false)
        assertEquals(current, queue.currentUid)
        assertEquals(pending, queue.content.order.drop(queue.index + 1).take(2))
    }

    @Test
    fun shuffledDragDoesNotOverwriteCanonicalOrder() {
        val queue =
            LogicalQueue().apply {
                reset(songs(1000), 500)
                setShuffle(true, kotlin.random.Random(1))
            }
        val canonical = queue.content.canonical
        val moved = queue.content.order[800]
        queue.move(800, 1)
        assertEquals(moved, queue.content.order[1])
        assertEquals(canonical, queue.content.canonical)
    }

    @Test
    fun removingCurrentSelectsNextAndRemovingEverythingIsEmpty() {
        val queue = LogicalQueue().apply { reset(songs(3), 1) }
        val next = queue.content.order[2]
        queue.remove(setOf(queue.currentUid!!))
        assertEquals(next, queue.currentUid)
        queue.remove(queue.content.order.toSet())
        assertEquals(0, queue.size)
        assertNull(queue.currentUid)
    }

    @Test
    fun restorePreservesOrderOccurrencesAndCursor() {
        val original =
            LogicalQueue().apply {
                reset(songs(10000), 7777)
                setShuffle(true, kotlin.random.Random(42))
                move(3, 8)
            }
        val restored = LogicalQueue().apply { restore(original.content, original.currentUid) }
        assertEquals(original.content, restored.content)
        assertEquals(original.currentUid, restored.currentUid)
        assertEquals(original.window(true), restored.window(true))
    }

    @Test(expected = IllegalArgumentException::class)
    fun corruptDuplicateOrderCannotBeRestored() {
        val queue = LogicalQueue().apply { reset(songs(2), 0) }
        queue.restore(
            queue.content.copy(order = listOf(queue.content.order[0], queue.content.order[0])),
            null,
        )
    }

    @Test
    fun bulkMovePreservesRelativeOrderAndCurrentOccurrence() {
        val queue = LogicalQueue().apply { reset(songs(10000), 5000) }
        val old = queue.content.order
        val current = queue.currentUid
        queue.moveRange(2000, 8000, 0)
        assertEquals(old.subList(2000, 8000), queue.content.order.take(6000))
        assertEquals(old.toSet(), queue.content.order.toSet())
        assertEquals(current, queue.currentUid)
    }

    @Test
    fun replacingMetadataKeepsTheCurrentOccurrenceButReplacingASongDoesNot() {
        val queue = LogicalQueue().apply { reset(songs(3), 1) }
        val uid = queue.currentUid
        queue.replace(1, 2, listOf(songs(3)[1].copy(title = "Edited")))
        assertEquals(uid, queue.currentUid)
        assertEquals("Edited", queue.rows[1].metadata.title)
        queue.replace(1, 2, listOf(songs(3)[2]))
        assertNotEquals(uid, queue.currentUid)
        assertEquals("id2", queue.rows[1].metadata.id)
    }

    @Test
    fun undoAfterLargeRemovalMergesWithSubsequentEdits() {
        val queue = LogicalQueue().apply { reset(songs(10000), 100) }
        val original = queue.content.order
        val removal = queue.remove(original.subList(1000, 9000).toSet())!!
        queue.insert(songs(1), 2)
        val inserted = queue.content.order[2]
        assertTrue(queue.undo(removal))
        assertEquals(10001, queue.size)
        assertEquals(original, queue.content.order.filterNot { it == inserted })
    }

    @Test
    fun navigationReusesTheSameImmutableRowsSnapshot() {
        val queue = LogicalQueue().apply { reset(songs(10000), 0) }
        val rows = queue.rows
        repeat(1000) { queue.select(it) }
        assertSame(rows, queue.rows)
        queue.move(9999, 9998)
        assertNotSame(rows, queue.rows)
        assertEquals("id9999", rows[9999].metadata.id)
    }

    @Test
    fun undoAfterRemovingEverythingRestoresTheSelectedOccurrence() {
        val queue = LogicalQueue().apply { reset(songs(10000), 7777) }
        val selected = queue.currentUid
        val removal = queue.remove(queue.content.order.toSet())!!
        assertNull(queue.currentUid)
        assertTrue(queue.undo(removal))
        assertEquals(selected, queue.currentUid)
        assertEquals(7777, queue.index)
    }

    @Test
    fun removingCurrentAndEarlierRowsSelectsItsOriginalNextSurvivor() {
        val queue = LogicalQueue().apply { reset(songs(10), 5) }
        val order = queue.content.order
        queue.remove(setOf(order[0], order[3], order[5]))
        assertEquals(order[6], queue.currentUid)
    }

    @Test
    fun restoredFiltersKeepOccurrenceKeysAndSelectAnAllowedSuccessor() {
        val original =
            LogicalQueue().apply {
                reset(songs(10000), 5000)
                setShuffle(true, kotlin.random.Random(4))
            }
        val selected = original.currentUid
        val allowed = original.content.order.drop(1).take(5000).toSet()
        val allowedIds = original.rows.filter { it.uid in allowed }.map { it.metadata.id }.toSet()
        val restored = LogicalQueue().apply { restore(original.content, selected) }
        restored.retain { it.id in allowedIds }
        assertEquals(allowed, restored.content.order.toSet())
        assertEquals(original.content.order[1], restored.currentUid)
        assertTrue(restored.content.shuffled)
    }

    @Test
    fun mergeShuffledUpcomingPreservesPlayedCurrentAndUserQueuedPrefix() {
        val queue = LogicalQueue().apply {
            reset(songs(6), 2)
            insertUser(songs(2), next = true)
        }
        val expectedPrefix = queue.rows.take(5).map { it.uid }
        val existingTailIds = queue.rows.drop(5).map { it.metadata.id }
        val extra = (10 until 15).map { idx -> songs(1).first().copy(id = "extra$idx", title = "Extra $idx") }

        queue.mergeShuffledUpcoming(extra, kotlin.random.Random(7))

        assertEquals(13, queue.size)
        assertEquals(2, queue.index)
        assertEquals(expectedPrefix, queue.rows.take(5).map { it.uid })
        val mergedTailIds = queue.rows.drop(5).map { it.metadata.id }
        assertEquals((existingTailIds + extra.map { it.id }).toSet(), mergedTailIds.toSet())
        assertEquals(queue.content.order.toSet(), queue.content.canonical.map { it.uid }.toSet())
    }

    @Test
    fun replaceOccurrencesTracksShiftedIndexAndAbortsSafelyAfterConcurrentRemovalOrSplit() {
        val queue = LogicalQueue().apply { reset(songs(3), 0) }
        val (uid0, uid1, uid2) = queue.content.order
        val replacement = listOf(MediaMetadata("official_2", "Official 2", emptyList(), 60))

        // Removing an earlier item shifts uid2 from index 2 -> 1; UID replacement still updates uid2!
        queue.remove(setOf(uid1))
        assertTrue(queue.replaceOccurrences(listOf(uid2), replacement))
        assertEquals(listOf("id0", "official_2"), queue.rows.map { it.metadata.id })

        // Removing the target occurrence before replacement completes aborts cleanly with no exception.
        val targetUid = queue.content.order[1]
        queue.remove(setOf(targetUid))
        val snapshotBefore = queue.content
        assertFalse(queue.replaceOccurrences(listOf(targetUid), listOf(MediaMetadata("stale", "Stale", emptyList(), 60))))
        assertSame(snapshotBefore, queue.content)
        assertEquals(listOf(uid0), queue.content.order)

        // Splitting a multi-item target range via move aborts cleanly instead of corrupting unrelated entries.
        queue.reset(songs(4), 0)
        val rangeTarget = listOf(queue.content.order[1], queue.content.order[2])
        queue.move(3, 2)
        val splitSnapshot = queue.content
        assertFalse(queue.replaceOccurrences(rangeTarget, listOf(MediaMetadata("x", "X", emptyList(), 60))))
        assertSame(splitSnapshot, queue.content)
    }

    @Test
    fun logicalQueueRowsProvidesO1EqualityAgainstSnapshotsAndValueEqualityAgainstPlainLists() {
        val queue = LogicalQueue().apply { reset(songs(5_000), 0) }
        val originalOrder = queue.content.order
        var reads = 0
        val countedOrder =
            object : AbstractList<Long>() {
                override val size = originalOrder.size
                override fun get(index: Int): Long {
                    reads++
                    return originalOrder[index]
                }
            }
        queue.restore(queue.content.copy(order = countedOrder), queue.currentUid)
        val snapA = queue.rows as LogicalQueueRows
        val cloneSameRevision =
            LogicalQueue().apply { restore(queue.content, queue.currentUid) }.rows as LogicalQueueRows

        // Same (queueId, revision) compares in O(1) without touching elements.
        reads = 0
        assertEquals(snapA, cloneSameRevision)
        assertEquals(snapA.hashCode(), cloneSameRevision.hashCode())
        assertEquals("Expected O(1) equality with zero element reads", 0, reads)

        // Different revision compares unequal in O(1) without scanning elements.
        queue.move(0, 1)
        val snapB = queue.rows as LogicalQueueRows
        reads = 0
        assertNotEquals(snapA, snapB)
        assertEquals("Expected O(1) inequality with zero element reads", 0, reads)

        // Different queueId compares unequal in O(1) even for same content size.
        val otherQueue = LogicalQueue().apply { reset(songs(5_000), 0) }
        val otherSnap = otherQueue.rows as LogicalQueueRows
        reads = 0
        assertNotEquals(snapA, otherSnap)
        assertEquals(0, reads)

        // Generic List<QueueEntry> equality: size mismatch fast-fails without reading elements,
        // matching plain list succeeds in both directions.
        reads = 0
        assertFalse(snapA == emptyList<QueueEntry>())
        assertEquals(0, reads)

        val smallQueue = LogicalQueue().apply { reset(songs(4), 0) }
        val smallRows = smallQueue.rows as LogicalQueueRows
        val plainCopy = smallRows.toList()
        assertTrue(smallRows == plainCopy)
        assertTrue(plainCopy == smallRows)
        assertFalse(smallRows == plainCopy.reversed())
    }

    @Test
    fun revisionBumpsOnEveryMutatingQueueOperation() {
        val queue = LogicalQueue().apply { reset(songs(6), 1) }
        var lastRows = queue.rows as LogicalQueueRows
        assertEquals(0L, lastRows.revision)

        fun assertRevisionIncreased(label: String) {
            val current = queue.rows as LogicalQueueRows
            assertEquals("queueId changed unexpectedly on $label", lastRows.queueId, current.queueId)
            assertTrue("revision did not increase on $label", current.revision > lastRows.revision)
            assertNotEquals("LogicalQueueRows should differ after $label", lastRows, current)
            lastRows = current
        }

        queue.insert(songs(2), 2)
        assertRevisionIncreased("insert")

        queue.insertUser(songs(1), next = true)
        assertRevisionIncreased("insertUser")

        queue.move(0, 1)
        assertRevisionIncreased("move")

        queue.moveRange(0, 2, 4)
        assertRevisionIncreased("moveRange")

        queue.replace(0, 1, listOf(MediaMetadata("rep0", "Rep 0", emptyList(), 60)))
        assertRevisionIncreased("replace")

        val uid0 = queue.content.order[0]
        assertTrue(queue.replaceOccurrences(listOf(uid0), listOf(MediaMetadata("rep1", "Rep 1", emptyList(), 60))))
        assertRevisionIncreased("replaceOccurrences")

        queue.moveBefore(listOf(queue.content.order[2]), queue.content.order[0])
        assertRevisionIncreased("moveBefore")

        queue.select(0)
        val nonUserUids = queue.rows.drop(1 + queue.userCount()).take(2).map { it.uid }
        assertTrue(queue.permute(nonUserUids.reversed(), after = 0))
        assertRevisionIncreased("permute")

        queue.setShuffle(true, kotlin.random.Random(9))
        assertRevisionIncreased("setShuffle(true)")

        queue.mergeShuffledUpcoming(listOf(MediaMetadata("m1", "M1", emptyList(), 60)), kotlin.random.Random(3))
        assertRevisionIncreased("mergeShuffledUpcoming")

        val removal = queue.remove(setOf(queue.content.order.last()))!!
        assertRevisionIncreased("remove")

        assertTrue(queue.undo(removal))
        assertRevisionIncreased("undo")

        val keepId = queue.rows.first().metadata.id
        queue.retain { it.id == keepId }
        assertRevisionIncreased("retain")

        // Reset creates a brand-new queueId with revision 0, distinct from previous LogicalQueueRows.
        val beforeReset = lastRows
        queue.reset(songs(2), 0)
        val afterReset = queue.rows as LogicalQueueRows
        assertNotEquals(beforeReset.queueId, afterReset.queueId)
        assertEquals(0L, afterReset.revision)
        assertNotEquals(beforeReset, afterReset)
    }
}
