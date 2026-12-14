/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class VibraMarqueeTest {
    @Test
    fun `non-overflowing text always stays at origin even with stale negative offset`() {
        val shown =
            resolveMarqueeShownOffset(
                rawOffset = -450f,
                textWidth = 220,
                containerWidth = 500,
                gapPx = 140f,
                homeFraction = 0f,
            )
        assertEquals(0f, shown, 0.001f)
    }

    @Test
    fun `unmeasured container width always returns zero offset`() {
        val shown =
            resolveMarqueeShownOffset(
                rawOffset = -300f,
                textWidth = 600,
                containerWidth = 0,
                gapPx = 140f,
                homeFraction = 0.5f,
            )
        assertEquals(0f, shown, 0.001f)
    }

    @Test
    fun `overflowing text clamps stale offset from a longer previous track to -travel`() {
        // textWidth=600, gapPx=100 => travel=700; stale rawOffset=-1200 must clamp to -700 (start of copy 2).
        val shown =
            resolveMarqueeShownOffset(
                rawOffset = -1200f,
                textWidth = 600,
                containerWidth = 400,
                gapPx = 100f,
                homeFraction = 0f,
            )
        assertEquals(-700f, shown, 0.001f)
    }

    @Test
    fun `overflowing text clamps positive raw offset to zero`() {
        val shown =
            resolveMarqueeShownOffset(
                rawOffset = 50f,
                textWidth = 600,
                containerWidth = 400,
                gapPx = 100f,
                homeFraction = 0f,
            )
        assertEquals(0f, shown, 0.001f)
    }

    @Test
    fun `pull home in first half interpolates back toward zero`() {
        // travel=700, raw=-200 (> -350), pull=0.5 => -100
        val shown =
            resolveMarqueeShownOffset(
                rawOffset = -200f,
                textWidth = 600,
                containerWidth = 400,
                gapPx = 100f,
                homeFraction = 0.5f,
            )
        assertEquals(-100f, shown, 0.001f)
    }

    @Test
    fun `pull home in second half interpolates forward toward -travel`() {
        // travel=700, raw=-500 (< -350), pull=0.5 => -600
        val shown =
            resolveMarqueeShownOffset(
                rawOffset = -500f,
                textWidth = 600,
                containerWidth = 400,
                gapPx = 100f,
                homeFraction = 0.5f,
            )
        assertEquals(-600f, shown, 0.001f)
    }

    @Test
    fun `shared normalized progress keeps marquees of different font sizes strictly in phase`() {
        val progress = 0.5f
        val gapPx = 150f
        // Standard player title (larger font -> wider text)
        val playerOffset =
            resolveMarqueeShownOffsetForProgress(
                rawProgress = progress,
                textWidth = 1050,
                containerWidth = 800,
                gapPx = gapPx,
                homeFraction = 0f,
            )
        // Compact topbar / queue title (smaller font -> narrower text)
        val topBarOffset =
            resolveMarqueeShownOffsetForProgress(
                rawProgress = progress,
                textWidth = 650,
                containerWidth = 420,
                gapPx = gapPx,
                homeFraction = 0f,
            )
        // Both sit at exact midpoint (-0.5 * travel) of their respective cycles
        assertEquals(-600f, playerOffset, 0.001f)
        assertEquals(-400f, topBarOffset, 0.001f)
    }

    @Test
    fun `shared normalized progress returns zero when follower fits without overflowing`() {
        val shown =
            resolveMarqueeShownOffsetForProgress(
                rawProgress = 0.65f,
                textWidth = 300,
                containerWidth = 500,
                gapPx = 150f,
                homeFraction = 0f,
            )
        assertEquals(0f, shown, 0.001f)
    }

    @Test
    fun `shared normalized progress clamps out-of-range values to full cycle bounds`() {
        val start =
            resolveMarqueeShownOffsetForProgress(
                rawProgress = -0.25f,
                textWidth = 600,
                containerWidth = 400,
                gapPx = 100f,
                homeFraction = 0f,
            )
        val end =
            resolveMarqueeShownOffsetForProgress(
                rawProgress = 1.5f,
                textWidth = 600,
                containerWidth = 400,
                gapPx = 100f,
                homeFraction = 0f,
            )
        assertEquals(0f, start, 0.001f)
        assertEquals(-700f, end, 0.001f)
    }
}
