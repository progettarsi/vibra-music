package app.vibra.dj.playback

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class DualDeckCanonicalTimelineTest {
    @Test
    fun `canonical timeline does not retain DualDeckPlayer reference`() {
        val hasDualDeckField =
            DualDeckCanonicalTimeline::class.java.declaredFields.any { field ->
                field.type == DualDeckPlayer::class.java
            }
        assertFalse(
            "DualDeckCanonicalTimeline must not capture DualDeckPlayer (this$0)",
            hasDualDeckField,
        )
    }

    @Test
    fun `canonical timeline reports window and period counts`() {
        val items = listOf(
            MediaItem.Builder().setMediaId("track-1").build(),
            MediaItem.Builder().setMediaId("track-2").build(),
        )
        val timeline = DualDeckCanonicalTimeline(snapshot = items, currentIdx = 0, activeDurUs = 120_000_000L)
        assertEquals(2, timeline.windowCount)
        assertEquals(2, timeline.periodCount)
        assertEquals(0, timeline.getIndexOfPeriod(0))
        assertEquals(1, timeline.getUidOfPeriod(1))

        val window = Timeline.Window()
        timeline.getWindow(0, window, 0L)
        assertEquals(120_000_000L, window.durationUs)

        timeline.getWindow(1, window, 0L)
        assertEquals(C.TIME_UNSET, window.durationUs)
    }
}
