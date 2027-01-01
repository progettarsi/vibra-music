/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.ui.player

import app.vibra.playback.QueueEntry
import moe.rukamori.archivetune.models.MediaMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueSectionsTest {
    private val track = MediaMetadata("repeated", "Song", emptyList(), 60)

    @Test
    fun largeQueueOnlyReadsTheCurrentOccurrenceAndItsRequestedSuffix() {
        val rows = List(10_000) { QueueEntry(it.toLong(), track) }
        var reads = 0
        val view =
            object : AbstractList<QueueEntry>() {
                override val size = rows.size
                override fun get(index: Int): QueueEntry {
                    reads++
                    return rows[index]
                }
            }
        val sections = queueSections(view, 9_700, 9_700L)
        assertSame(rows[9_700], sections.current)
        assertTrue(sections.requested.isEmpty())
        assertEquals(299, sections.upcoming.size)
        assertTrue("Unexpected prefix scan: $reads reads", reads <= 3)
    }

    @Test
    fun dragPreviewKeepsDuplicatesAndOnlyGroupsAdjacentRequests() {
        val requested = track.copy(userQueued = true)
        val rows = listOf(
            QueueEntry(4, track),
            QueueEntry(1, track),
            QueueEntry(3, requested),
            QueueEntry(2, track),
            QueueEntry(5, requested),
        )
        val sections = queueSections(rows, 0, 1)
        assertSame(rows[1], sections.current)
        assertEquals(rows.subList(2, 3), sections.requested)
        assertEquals(rows.subList(3, 5), sections.upcoming)
        assertTrue(queueSections(rows, 4, 5).upcoming.isEmpty())
        for (uid in listOf(null, 42L)) {
            val absent = queueSections(rows, 0, uid)
            assertNull(absent.current)
            assertTrue(absent.requested.isEmpty() && absent.upcoming.isEmpty())
        }
    }
}
