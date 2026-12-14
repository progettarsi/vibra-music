/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.detail

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for [shouldAnimateBlurRevealTransition] covering:
 * - String / Int tab & filter keys (VibraLibrary, VibraSearchLayer, VibraClassicHome)
 * - Boolean loading flags with 0 ms cache-hit suppression (VibraMediaDetailScaffold, VibraMoodScreen)
 * - Initial null -> nonNull mount suppression to avoid frame-1 flashes
 */
class VibraBlurRevealTest {
    @Test
    fun `string key changes animate while identical keys do not`() {
        assertTrue(shouldAnimateBlurRevealTransition("Songs", "Albums"))
        assertTrue(shouldAnimateBlurRevealTransition("loading", "ready_"))
        assertTrue(shouldAnimateBlurRevealTransition("all_loading", "all_ready"))
        assertFalse(shouldAnimateBlurRevealTransition("Songs", "Songs"))
        assertFalse(shouldAnimateBlurRevealTransition("ready_Workout", "ready_Workout"))
    }

    @Test
    fun `int key changes animate while identical keys do not`() {
        assertTrue(shouldAnimateBlurRevealTransition(0, 1))
        assertTrue(shouldAnimateBlurRevealTransition(1, 2))
        assertFalse(shouldAnimateBlurRevealTransition(1, 1))
    }

    @Test
    fun `boolean loading keys animate only when leaving loading and never on cache hit`() {
        assertTrue("Leaving loading (true -> false) must animate", shouldAnimateBlurRevealTransition(true, false))
        assertFalse("Cache hit (false -> false) must not animate", shouldAnimateBlurRevealTransition(false, false))
        assertFalse("Entering loading (false -> true) must not animate", shouldAnimateBlurRevealTransition(false, true))
        assertFalse("Staying loading (true -> true) must not animate", shouldAnimateBlurRevealTransition(true, true))
    }

    @Test
    fun `null initial mount transitions do not trigger frame-1 flash`() {
        assertFalse(shouldAnimateBlurRevealTransition(null, "Songs"))
        assertFalse(shouldAnimateBlurRevealTransition("Songs", null))
        assertFalse(shouldAnimateBlurRevealTransition(null, null))
    }
}
