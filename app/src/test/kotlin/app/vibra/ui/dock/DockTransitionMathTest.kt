/*
 * Vibra (2026) — deterministic JVM unit tests for Dock ↔ Search & Dock ↔ Player choreography math.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.dock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DockTransitionMathTest {
    private val totalWidth = 1080
    private val pillSize = 180
    private val gap = 24
    private val expandedWidth = totalWidth - 2 * (pillSize + gap) // 672

    @Test
    fun `computeLayout maintains exact gaps and monotonic expansion across Browse to Search`() {
        val browse = DockTransitionMath.computeLayout(totalWidth, pillSize, gap, 0f, 0f, 0f)
        assertEquals(0, browse.leadingX)
        assertEquals(pillSize, browse.leadingWidth)
        assertEquals(pillSize + gap, browse.miniX)
        assertEquals(expandedWidth, browse.miniWidth)
        assertEquals(totalWidth - pillSize, browse.searchX)
        assertEquals(pillSize, browse.searchWidth)

        val search = DockTransitionMath.computeLayout(totalWidth, pillSize, gap, 1f, 0f, 0f)
        assertEquals(0, search.leadingX)
        assertEquals(pillSize, search.leadingWidth)
        assertEquals(pillSize + gap, search.miniX)
        assertEquals(pillSize, search.miniWidth)
        assertEquals(2 * (pillSize + gap), search.searchX)
        assertEquals(expandedWidth, search.searchWidth)

        var prevMiniW = Int.MAX_VALUE
        var prevSearchW = -1
        for (i in 0..100) {
            val sp = i / 100f
            val layout = DockTransitionMath.computeLayout(totalWidth, pillSize, gap, sp, 0f, 0f)
            assertEquals("Leading stays anchored at 0", 0, layout.leadingX)
            assertEquals("Leading stays pillSize", pillSize, layout.leadingWidth)
            assertEquals("Mini stays anchored after leading + gap", pillSize + gap, layout.miniX)
            assertEquals("Exact gap between mini and search at sp=$sp", layout.miniX + layout.miniWidth + gap, layout.searchX)
            assertEquals("Search right edge stays flush to dock width at sp=$sp", totalWidth, layout.searchX + layout.searchWidth)
            assertTrue("Mini width shrinks monotonically at sp=$sp", layout.miniWidth <= prevMiniW)
            assertTrue("Search width grows monotonically at sp=$sp", layout.searchWidth >= prevSearchW)
            assertTrue("Mini never shrinks below pillSize", layout.miniWidth >= pillSize)
            assertTrue("Search never shrinks below pillSize", layout.searchWidth >= pillSize)
            prevMiniW = layout.miniWidth
            prevSearchW = layout.searchWidth
        }
    }

    @Test
    fun `computeLayout handles Confirm and Scrub modes without squishing hidden pills below pillSize`() {
        val confirm = DockTransitionMath.computeLayout(totalWidth, pillSize, gap, 0f, 1f, 0f)
        assertEquals(0, confirm.leadingX)
        assertEquals(pillSize + gap, confirm.miniX)
        assertEquals(totalWidth - (pillSize + gap), confirm.miniWidth)
        assertEquals(pillSize, confirm.searchWidth)
        assertTrue("Search slides off right in Confirm", confirm.searchX >= totalWidth)
        assertEquals(0f, confirm.searchAlpha, 0.0001f)

        val scrub = DockTransitionMath.computeLayout(totalWidth, pillSize, gap, 0f, 0f, 1f)
        assertTrue("Leading slides off left in Scrub", scrub.leadingX + scrub.leadingWidth <= 0)
        assertEquals(pillSize, scrub.leadingWidth)
        assertEquals(0f, scrub.leadingAlpha, 0.0001f)
        assertEquals(0, scrub.miniX)
        assertEquals(totalWidth, scrub.miniWidth)
        assertTrue("Search slides off right in Scrub", scrub.searchX >= totalWidth)
        assertEquals(pillSize, scrub.searchWidth)
        assertEquals(0f, scrub.searchAlpha, 0.0001f)
    }

    @Test
    fun `search synchronization fades miniplayer text early and reveals search field after width threshold`() {
        assertEquals(1f, DockTransitionMath.miniPlayerDetailsAlpha(0f), 0.0001f)
        assertTrue(DockTransitionMath.miniPlayerDetailsAlpha(0.18f) in 0.25f..0.75f)
        assertEquals(0f, DockTransitionMath.miniPlayerDetailsAlpha(0.35f), 0.0001f)
        assertEquals(0f, DockTransitionMath.miniPlayerDetailsAlpha(1f), 0.0001f)

        assertEquals(0f, DockTransitionMath.searchFieldRevealAlpha(0f), 0.0001f)
        assertEquals(0f, DockTransitionMath.searchFieldRevealAlpha(0.42f), 0.0001f)
        assertTrue(DockTransitionMath.searchFieldRevealAlpha(0.67f) in 0.3f..0.7f)
        assertEquals(1f, DockTransitionMath.searchFieldRevealAlpha(0.92f), 0.0001f)
        assertEquals(1f, DockTransitionMath.searchFieldRevealAlpha(1f), 0.0001f)
    }

    @Test
    fun `leadingMorphPose smoothly cross-scales and rotates X from minus 45 to 0 without rotating photo avatar`() {
        val browsePhoto = DockTransitionMath.leadingMorphPose(0f, rotateBrowseIcon = false)
        assertEquals(1f, browsePhoto.browseAlpha, 0.0001f)
        assertEquals(1f, browsePhoto.browseScale, 0.0001f)
        assertEquals(0f, browsePhoto.browseRotationDeg, 0.0001f)
        assertEquals(0f, browsePhoto.closeAlpha, 0.0001f)
        assertEquals(-45f, browsePhoto.closeRotationDeg, 0.0001f)

        val midPhoto = DockTransitionMath.leadingMorphPose(0.55f, rotateBrowseIcon = false)
        assertEquals(0f, midPhoto.browseRotationDeg, 0.0001f)
        assertTrue("Close X fades in mid-transition", midPhoto.closeAlpha > 0f)
        assertTrue("Close X rotates toward 0", midPhoto.closeRotationDeg in -44f..-1f)

        val midIcon = DockTransitionMath.leadingMorphPose(0.30f, rotateBrowseIcon = true)
        assertTrue("Settings/person icon gently rotates out", midIcon.browseRotationDeg > 0f)

        val searchOpen = DockTransitionMath.leadingMorphPose(1f, rotateBrowseIcon = false)
        assertEquals(0f, searchOpen.browseAlpha, 0.0001f)
        assertEquals(1f, searchOpen.closeAlpha, 0.0001f)
        assertEquals(1f, searchOpen.closeScale, 0.0001f)
        assertEquals(0f, searchOpen.closeRotationDeg, 0.0001f)
    }

    @Test
    fun `dockSideExitPose glides pills outward and miniplayer shell coordinates with player handoff`() {
        val slide = 240f
        val leftAtRest = DockTransitionMath.dockSideExitPose(0f, slide, isLeading = true)
        assertEquals(0f, leftAtRest.translationXPx, 0.0001f)
        assertEquals(1f, leftAtRest.alpha, 0.0001f)

        val leftMid = DockTransitionMath.dockSideExitPose(0.24f, slide, isLeading = true)
        val rightMid = DockTransitionMath.dockSideExitPose(0.24f, slide, isLeading = false)
        assertTrue("Profile pill slides left", leftMid.translationXPx < 0f)
        assertTrue("Search pill slides right", rightMid.translationXPx > 0f)
        assertEquals(-leftMid.translationXPx, rightMid.translationXPx, 0.001f)

        val leftGone = DockTransitionMath.dockSideExitPose(0.48f, slide, isLeading = true)
        assertEquals(-slide, leftGone.translationXPx, 0.001f)
        assertEquals(0f, leftGone.alpha, 0.0001f)

        // Miniplayer shell stays opaque through p <= 0.08f, fades across [0.08, 0.16], and is 0f at >= 0.16f.
        assertEquals(1f, DockTransitionMath.dockMiniPlayerShellAlpha(0f), 0.0001f)
        assertEquals(1f, DockTransitionMath.dockMiniPlayerShellAlpha(0.08f), 0.0001f)
        assertTrue(DockTransitionMath.dockMiniPlayerShellAlpha(0.12f) in 0.3f..0.7f)
        assertEquals(0f, DockTransitionMath.dockMiniPlayerShellAlpha(0.16f), 0.0001f)
        assertEquals(0f, DockTransitionMath.dockMiniPlayerShellAlpha(0.50f), 0.0001f)
    }

    @Test
    fun `miniPlayerProgressWidthPx clears circular endcap chord at 2 percent playback`() {
        val pillWidth = 702f // ~234 dp @ 3x
        val pillHeight = 180f // 60 dp @ 3x (radius = 90px)
        assertEquals(0f, DockTransitionMath.miniPlayerProgressWidthPx(0f, pillWidth, pillHeight), 0.0001f)
        val atTwoPercent = DockTransitionMath.miniPlayerProgressWidthPx(0.02f, pillWidth, pillHeight)
        // Must clear the ~42.6px left circular chord so 2% progress is clearly visible.
        assertTrue("2% progress clears circular chord (was $atTwoPercent)", atTwoPercent > 45f)
        assertEquals(pillWidth, DockTransitionMath.miniPlayerProgressWidthPx(1f, pillWidth, pillHeight), 0.001f)
        assertEquals(1f, DockTransitionMath.miniPlayerProgressEdgeAlpha(0.02f), 0.0001f)
    }
}
