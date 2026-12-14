/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VibraModalMorphTest {
    private val phoneViewport = Size(width = 1080f, height = 2400f)

    @Test
    fun `computeMorphUnionBounds encloses button origin and floating dialog target`() {
        val topRightButton = Rect(left = 888f, top = 168f, right = 1026f, bottom = 306f)
        val floatingDialog = Rect(left = 36f, top = 1020f, right = 1044f, bottom = 2220f)
        assertEquals(
            Rect(left = 36f, top = 168f, right = 1044f, bottom = 2220f),
            computeMorphUnionBounds(topRightButton, floatingDialog),
        )

        val bottomLeftButton = Rect(left = 54f, top = 1980f, right = 216f, bottom = 2142f)
        assertEquals(
            Rect(left = 36f, top = 1020f, right = 1044f, bottom = 2220f),
            computeMorphUnionBounds(bottomLeftButton, floatingDialog),
        )
    }

    @Test
    fun `computeMorphUnionBounds handles invalid or zero start bounds safely`() {
        val target = Rect(36f, 1000f, 1044f, 2200f)
        assertEquals(target, computeMorphUnionBounds(Rect.Zero, target))
        assertEquals(
            target,
            computeMorphUnionBounds(Rect(Float.NaN, 0f, 10f, 10f), target),
        )
    }

    @Test
    fun `resolveMorphStartRect prefers live on-screen bounds and filters parked offscreen buttons`() {
        val live = Rect(888f, 168f, 1026f, 306f)
        val lastValid = Rect(880f, 160f, 1018f, 298f)
        val fallback = Rect(870f, 150f, 1008f, 288f)

        // Normal case: live on-screen wins
        assertEquals(live, resolveMorphStartRect(live, lastValid, fallback, phoneViewport))

        // Parked Player (2 * width to the right) falls back to lastValid on-screen rect
        val parked = Rect(2160f, 168f, 2298f, 306f)
        assertEquals(lastValid, resolveMorphStartRect(parked, lastValid, fallback, phoneViewport))

        // No lastValid -> fallback on-screen rect
        assertEquals(fallback, resolveMorphStartRect(parked, null, fallback, phoneViewport))

        // All off-screen or NaN -> null (caller degrades gracefully to in-place fade)
        assertNull(
            resolveMorphStartRect(
                liveLocal = parked,
                lastValidLocal = Rect(Float.NaN, 0f, 100f, 100f),
                fallbackLocal = Rect.Zero,
                viewportSize = phoneViewport,
            ),
        )
        assertNull(resolveMorphStartRect(live, lastValid, fallback, Size.Zero))
    }

    @Test
    fun `VibraModalHostState tracks isMorphOriginHidden across active, exiting, and rapid retap`() {
        val hostState = VibraModalHostState()
        val triggerMore = "player_more"
        val triggerAdd = "player_add"
        val originMore = VibraModalMorphOrigin(triggerId = triggerMore, liveBoundsProvider = { null })

        assertFalse(hostState.isMorphOriginHidden(triggerMore))

        // Open dialog from triggerMore
        val entry1 =
            VibraModalEntry(
                id = "e1",
                morphOrigin = originMore,
                onDismiss = {},
                content = { _ -> },
            )
        hostState.show(entry1)
        assertTrue(hostState.isMorphOriginHidden(triggerMore))
        assertFalse(hostState.isMorphOriginHidden(triggerAdd))

        // Dismiss -> moved to exitingEntries; trigger MUST remain hidden during reverse morph
        hostState.dismiss("e1")
        hostState.exitingEntries.add(entry1)
        assertTrue(hostState.isMorphOriginHidden(triggerMore))

        // Rapid re-tap with same triggerId clears stale exiting entry cleanly
        val entry2 =
            VibraModalEntry(
                id = "e2",
                morphOrigin = originMore,
                onDismiss = {},
                content = { _ -> },
            )
        hostState.show(entry2)
        assertTrue(hostState.exitingEntries.isEmpty())
        assertTrue(hostState.isMorphOriginHidden(triggerMore))

        // Complete close cycle unhides trigger immediately
        hostState.dismiss("e2")
        assertFalse(hostState.isMorphOriginHidden(triggerMore))
    }
}
