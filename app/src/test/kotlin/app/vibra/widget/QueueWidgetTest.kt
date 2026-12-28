/* Vibra (2026) — Queue widget. GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */

package app.vibra.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueWidgetTest {
    @Test
    fun followsPlaybackOrderAndStopsBeforeWrap() {
        val next = listOf(3, 0, 1, 2)
        assertEquals(listOf(3, 2, 1), QueueWidget.upcomingIndices(0, 4) { next[it] })
    }

    @Test
    fun boundedWorkOnLargeAndBrokenQueues() {
        assertEquals((1..12).toList(), QueueWidget.upcomingIndices(0, 100000) { it + 1 })
        assertEquals(listOf(1), QueueWidget.upcomingIndices(0, 8) { 1 })
        assertTrue(QueueWidget.upcomingIndices(0, 0) { error("empty") }.isEmpty())
        assertTrue(QueueWidget.upcomingIndices(2, 3) { -1 }.isEmpty())
    }

    @Test
    fun progressHandlesUnknownDurationAndOutOfBoundsSeeks() {
        assertEquals(0, QueueWidget.progress(100, -1))
        assertEquals(0, QueueWidget.progress(-1, 200))
        assertEquals(375, QueueWidget.progress(75, 200))
        assertEquals(1000, QueueWidget.progress(300, 200))
    }

    @Test
    fun sizesLeaveRoomForTransportAndQueue() {
        assertTrue(QueueWidget.spec(272, 302).isCompact)
        assertFalse(QueueWidget.spec(348, 398).isCompact)
        assertEquals(348, QueueWidget.spec(0, 0).widthDp)
        for (width in 260..509) {
            for (height in listOf(260, 302, 325, 398, 560)) {
                val spec = QueueWidget.spec(width, height)
                val available = width - spec.paddingDp - spec.paddingEndDp - spec.coverSizeDp - spec.coverToColumnGapDp
                assertTrue(available >= if (spec.isCompact) 118 else 142)
                assertTrue(height - spec.coverSizeDp >= 160)
            }
        }
        assertEquals(200, QueueWidget.spec(600, 400).coverSizeDp)
    }
}
