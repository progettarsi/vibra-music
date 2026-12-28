/*
 * Vibra (2026) — unit tests for portrait video cover-slot geometry in the open player.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PortraitVideoSlotHeightTest {
    @Test
    fun standardArtwork_staysSquareInPortrait() {
        val height =
            portraitCoverSlotHeightPx(
                containerWidthPx = 1080,
                containerHeightPx = 2400,
                bottomColumnHeightPx = 960,
                titleLineHeightPx = 108f,
                videoBelowTitleMidPx = 18f,
                expandedMotionMedia = false,
            )

        assertEquals(1080, height)
    }

    @Test
    fun motionMedia_keepsInvariantSquareSlotRegardlessOfBottomColumnHeight() {
        val withLyrics =
            portraitCoverSlotHeightPx(
                containerWidthPx = 1080,
                containerHeightPx = 2400,
                bottomColumnHeightPx = 960,
                titleLineHeightPx = 108f,
                videoBelowTitleMidPx = 18f,
                expandedMotionMedia = true,
            )
        val withoutLyrics =
            portraitCoverSlotHeightPx(
                containerWidthPx = 1080,
                containerHeightPx = 2400,
                bottomColumnHeightPx = 860,
                titleLineHeightPx = 108f,
                videoBelowTitleMidPx = 18f,
                expandedMotionMedia = true,
            )

        assertEquals(1080, withLyrics)
        assertEquals(1080, withoutLyrics)
    }

    @Test
    fun coverSlot_clampsToViewportBounds() {
        val clampedHigh =
            portraitCoverSlotHeightPx(
                containerWidthPx = 1080,
                containerHeightPx = 900,
                bottomColumnHeightPx = 40,
                titleLineHeightPx = 108f,
                videoBelowTitleMidPx = 18f,
                expandedMotionMedia = true,
            )
        val clampedLow =
            portraitCoverSlotHeightPx(
                containerWidthPx = 0,
                containerHeightPx = 600,
                bottomColumnHeightPx = 900,
                titleLineHeightPx = 0f,
                videoBelowTitleMidPx = 0f,
                expandedMotionMedia = true,
            )

        assertEquals(900, clampedHigh)
        assertEquals(1, clampedLow)
    }

    @Test
    fun swipeZone_alwaysReachesSlightlyBelowTitleMidpointEvenForStandardArtwork() {
        val coverHeight =
            portraitCoverSlotHeightPx(
                containerWidthPx = 1080,
                containerHeightPx = 2400,
                bottomColumnHeightPx = 960,
                titleLineHeightPx = 108f,
                videoBelowTitleMidPx = 18f,
                expandedMotionMedia = false,
            )
        val swipeZoneHeight =
            portraitSwipeZoneHeightPx(
                containerHeightPx = 2400,
                bottomColumnHeightPx = 960,
                titleLineHeightPx = 108f,
                belowTitleMidPx = 18f,
            )

        assertEquals(1080, coverHeight)
        // titleTop = 1440; titleMid = 1494; +18 px = 1512
        assertEquals(1512, swipeZoneHeight)
    }

    @Test
    fun portraitVideoSlot_reachesBelowTitleMidpointWhileCoverStaysSquare() {
        val coverHeight =
            portraitCoverSlotHeightPx(
                containerWidthPx = 1080,
                containerHeightPx = 2400,
                bottomColumnHeightPx = 960,
                titleLineHeightPx = 108f,
                videoBelowTitleMidPx = 18f,
                expandedMotionMedia = true,
            )
        val videoHeight =
            portraitVideoSlotHeightPx(
                containerHeightPx = 2400,
                bottomColumnHeightPx = 960,
                titleLineHeightPx = 108f,
                belowTitleMidPx = 18f,
            )

        assertEquals(1080, coverHeight)
        // titleTop = 1440; titleMid = 1494; +18 px = 1512
        assertEquals(1512, videoHeight)
    }

    @Test
    fun portraitVideoSlot_clampsToViewportBounds() {
        val clampedHigh =
            portraitVideoSlotHeightPx(
                containerHeightPx = 900,
                bottomColumnHeightPx = 20,
                titleLineHeightPx = 108f,
                belowTitleMidPx = 40f,
            )
        val clampedLow =
            portraitVideoSlotHeightPx(
                containerHeightPx = 600,
                bottomColumnHeightPx = 900,
                titleLineHeightPx = 0f,
                belowTitleMidPx = 0f,
            )

        assertEquals(900, clampedHigh)
        assertEquals(1, clampedLow)
    }
}
