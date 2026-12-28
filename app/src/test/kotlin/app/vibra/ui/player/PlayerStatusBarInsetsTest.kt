/*
 * Vibra (2026) — unit tests for status bar spacing preservation when hidden in the player.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerStatusBarInsetsTest {
    @Test
    fun `prefers largest live top inset so intermediate animation frames never shrink spacing`() {
        assertEquals(96, resolveStableStatusBarTopPx(visibleTopPx = 96, ignoringVisibilityTopPx = 88, lastKnownNonZeroTopPx = 80))
        assertEquals(96, resolveStableStatusBarTopPx(visibleTopPx = 12, ignoringVisibilityTopPx = 96, lastKnownNonZeroTopPx = 80))
    }

    @Test
    fun `falls back to ignoringVisibility inset when status bar is hidden`() {
        assertEquals(96, resolveStableStatusBarTopPx(visibleTopPx = 0, ignoringVisibilityTopPx = 96, lastKnownNonZeroTopPx = 80))
    }

    @Test
    fun `falls back to last known non-zero inset on pre-R when live and ignoringVisibility report zero`() {
        assertEquals(
            84,
            resolveStableStatusBarTopPx(
                visibleTopPx = 0,
                ignoringVisibilityTopPx = 0,
                lastKnownNonZeroTopPx = 84,
                trustIgnoringVisibilityZero = false,
            ),
        )
    }

    @Test
    fun `respects legitimate zero inset in freeform or multi-window on API 30 plus`() {
        assertEquals(
            0,
            resolveStableStatusBarTopPx(
                visibleTopPx = 0,
                ignoringVisibilityTopPx = 0,
                lastKnownNonZeroTopPx = 96,
                trustIgnoringVisibilityZero = true,
            ),
        )
    }

    @Test
    fun `clamps negative fallback to zero`() {
        assertEquals(0, resolveStableStatusBarTopPx(visibleTopPx = 0, ignoringVisibilityTopPx = 0, lastKnownNonZeroTopPx = -12))
    }
}
