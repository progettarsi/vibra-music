/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueSwipeMathTest {
    @Test
    fun `commitThresholdPx clamps to min and max bounds`() {
        assertEquals(96f, QueueSwipeMath.commitThresholdPx(rowWidthPx = 0f, minPx = 96f, maxPx = 156f), 1e-4f)
        assertEquals(96f, QueueSwipeMath.commitThresholdPx(rowWidthPx = 200f, minPx = 96f, maxPx = 156f), 1e-4f)
        assertEquals(136f, QueueSwipeMath.commitThresholdPx(rowWidthPx = 400f, minPx = 96f, maxPx = 156f), 1e-4f)
        assertEquals(156f, QueueSwipeMath.commitThresholdPx(rowWidthPx = 800f, minPx = 96f, maxPx = 156f), 1e-4f)
    }

    @Test
    fun `applyDragDelta clamps rightward drag to zero and applies post-threshold resistance`() {
        // Never overshoots right past 0
        assertEquals(0f, QueueSwipeMath.applyDragDelta(0f, +40f, rowWidthPx = 400f, thresholdPx = 120f), 1e-4f)
        // Tracks 1:1 before threshold
        assertEquals(-50f, QueueSwipeMath.applyDragDelta(0f, -50f, rowWidthPx = 400f, thresholdPx = 120f), 1e-4f)
        // Applies subtle resistance when pulling further left past threshold
        val past = QueueSwipeMath.applyDragDelta(-130f, -20f, rowWidthPx = 400f, thresholdPx = 120f)
        assertEquals(-130f - 20f * QueueSwipeMath.POST_THRESHOLD_RESISTANCE, past, 1e-4f)
        // Pulling back right past threshold tracks 1:1 so cancelling feels instant
        assertEquals(-110f, QueueSwipeMath.applyDragDelta(-130f, +20f, rowWidthPx = 400f, thresholdPx = 120f), 1e-4f)
    }

    @Test
    fun `shouldCommitDismiss triggers on distance or decisive leftward fling`() {
        assertTrue(QueueSwipeMath.shouldCommitDismiss(-120f, 0f, 120f, 820f, 36f))
        assertFalse(QueueSwipeMath.shouldCommitDismiss(-80f, -100f, 120f, 820f, 36f))
        assertTrue(QueueSwipeMath.shouldCommitDismiss(-40f, -900f, 120f, 820f, 36f))
        // Tiny accidental flick doesn't trigger dismiss
        assertFalse(QueueSwipeMath.shouldCommitDismiss(-12f, -1500f, 120f, 820f, 36f))
    }

    @Test
    fun `revealWidthPx stays strictly behind dragged edge and never bleeds into row`() {
        assertEquals(0f, QueueSwipeMath.revealWidthPx(0f, 8f), 1e-4f)
        for (drag in listOf(4f, 16f, 48f, 120f, 320f)) {
            val w = QueueSwipeMath.revealWidthPx(drag, 8f)
            assertTrue("revealWidth ($w) must be >= 0", w >= 0f)
            assertTrue("revealWidth ($w) must never exceed drag ($drag)", w <= drag)
        }
        // Once open, maintains the full 8px breathing gap
        assertEquals(112f, QueueSwipeMath.revealWidthPx(120f, 8f), 1e-4f)
    }

    @Test
    fun `icon fades, scales, and slides smoothly from the right edge with armed pop`() {
        assertEquals(0f, QueueSwipeMath.iconAlpha(0f, 16f, 64f), 1e-4f)
        assertEquals(0f, QueueSwipeMath.iconAlpha(16f, 16f, 64f), 1e-4f)
        val midAlpha = QueueSwipeMath.iconAlpha(40f, 16f, 64f)
        assertTrue("midAlpha ($midAlpha) should be between 0 and 1", midAlpha in 0.1f..0.9f)
        assertEquals(1f, QueueSwipeMath.iconAlpha(64f, 16f, 64f), 1e-4f)

        assertEquals(QueueSwipeMath.ICON_BASE_SCALE_MIN, QueueSwipeMath.iconScale(0f, 16f, 64f, 0f), 1e-4f)
        assertEquals(1f, QueueSwipeMath.iconScale(64f, 16f, 64f, 0f), 1e-4f)
        assertEquals(
            1f + QueueSwipeMath.ICON_ARMED_SCALE_BOOST,
            QueueSwipeMath.iconScale(140f, 16f, 64f, 1f),
            1e-4f,
        )

        assertEquals(18f, QueueSwipeMath.iconSlideOffsetPx(0f, 16f, 64f, 18f), 1e-4f)
        assertEquals(0f, QueueSwipeMath.iconSlideOffsetPx(64f, 16f, 64f, 18f), 1e-4f)
    }

    @Test
    fun `VibraQueue never uses saveable SwipeToDismissBox that traps restored queue entries`() {
        val candidates =
            listOf(
                File("src/main/kotlin/app/vibra/ui/player/VibraQueue.kt"),
                File("app/src/main/kotlin/app/vibra/ui/player/VibraQueue.kt"),
            )
        val queueFile =
            candidates.firstOrNull { it.isFile }
                ?: error("Could not locate VibraQueue.kt from ${File(".").absolutePath}")
        val source = queueFile.readText()
        assertFalse(
            "VibraQueue.kt must not use rememberSwipeToDismissBoxState (rememberSaveable traps undone/re-added songs in EndToStart)",
            source.contains("rememberSwipeToDismissBoxState"),
        )
        assertFalse(
            "VibraQueue.kt must not use Material3 SwipeToDismissBox",
            source.contains("SwipeToDismissBox("),
        )
        assertTrue(
            "VibraQueue.kt must key non-saveable swipe offset on window.uid",
            source.contains("remember(window.uid) { Animatable(0f) }"),
        )
    }
}
