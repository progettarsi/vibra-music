/*
 * Vibra (2026) — deterministic JVM unit tests for Player open/close motion & compositing math.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import app.vibra.ui.theme.WindowCornerPixels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerTransitionMathTest {
    @Test
    fun `resolvePlayerScreenCorners uses fallback on zero radii and preserves real display radii`() {
        val fallback = 102f
        val empty = PlayerTransitionMath.resolvePlayerScreenCorners(WindowCornerPixels.Zero, fallback)
        assertEquals(fallback, empty.topLeft, 0.001f)
        assertEquals(fallback, empty.topRight, 0.001f)
        assertEquals(fallback, empty.bottomRight, 0.001f)
        assertEquals(fallback, empty.bottomLeft, 0.001f)

        val partial =
            PlayerTransitionMath.resolvePlayerScreenCorners(
                WindowCornerPixels(topLeft = 96f, topRight = 96f, bottomRight = 0f, bottomLeft = 84f),
                fallback,
            )
        assertEquals(96f, partial.topLeft, 0.001f)
        assertEquals(96f, partial.topRight, 0.001f)
        assertEquals(fallback, partial.bottomRight, 0.001f)
        assertEquals(84f, partial.bottomLeft, 0.001f)
    }

    @Test
    fun `flightStartCornerRounding divides by max side to prevent inward snap at p equals 0_5`() {
        val screenCorners = WindowCornerPixels.uniform(102f)
        val pillCorner = 90f
        // On a 1080x2400 viewport with 147px tall pill, container at p=0.5 is ~856x1273.5.
        val rounding =
            PlayerTransitionMath.flightStartCornerRounding(
                pillCornerPx = pillCorner,
                screenCorners = screenCorners,
                containerMaxSideAtHalfPx = 1273.5f,
            )
        val expectedCornerAtHalf = (90f + 102f) * 0.5f
        assertEquals(expectedCornerAtHalf / 1273.5f, rounding, 0.0005f)
        assertTrue("Rounding stays within [0.05, 0.14]", rounding in 0.05f..0.14f)
        // Verify vertical radius at p=0.5 matches container corner (no inward snap).
        assertTrue(rounding * 1273.5f <= expectedCornerAtHalf + 0.5f)

        // Invalid dimensions fall back safely.
        assertEquals(
            PlayerTransitionMath.DEFAULT_FLIGHT_START_CORNER_ROUNDING,
            PlayerTransitionMath.flightStartCornerRounding(pillCorner, screenCorners, 0f),
            0.0001f,
        )
    }

    @Test
    fun `surfaceColorBlend, backdropFillAlpha, and closingBorderAlpha complete seamlessly at endpoints`() {
        assertEquals(0f, PlayerTransitionMath.surfaceColorBlend(0f), 0.0001f)
        assertEquals(1f, PlayerTransitionMath.surfaceColorBlend(1f), 0.0001f)
        assertEquals(0f, PlayerTransitionMath.surfaceColorBlend(-0.5f), 0.0001f)
        assertEquals(1f, PlayerTransitionMath.surfaceColorBlend(1.5f), 0.0001f)

        // Backdrop stays fully opaque down to p = 0.10 to prevent tall-container ghosting.
        assertEquals(1f, PlayerTransitionMath.backdropFillAlpha(1f), 0.0001f)
        assertEquals(1f, PlayerTransitionMath.backdropFillAlpha(0.10f), 0.0001f)
        assertTrue(PlayerTransitionMath.backdropFillAlpha(0.05f) in 0.3f..0.7f)
        assertEquals(0f, PlayerTransitionMath.backdropFillAlpha(0f), 0.0001f)

        // Closing border appears only below p = 0.25 and vanishes cleanly at both 0f and 0.25f.
        assertEquals(0f, PlayerTransitionMath.closingBorderAlpha(1f), 0.0001f)
        assertEquals(0f, PlayerTransitionMath.closingBorderAlpha(0.25f), 0.0001f)
        assertTrue(PlayerTransitionMath.closingBorderAlpha(0.12f) > 0.3f)
        assertEquals(0f, PlayerTransitionMath.closingBorderAlpha(0f), 0.0001f)

        // Monotonicity across 0..1 for color blend and radial wash.
        var prevBlend = -1f
        var prevWash = -1f
        for (i in 0..100) {
            val p = i / 100f
            val blend = PlayerTransitionMath.surfaceColorBlend(p)
            val wash = PlayerTransitionMath.radialWashAlpha(p)
            assertTrue("surfaceColorBlend non-decreasing at $p", blend >= prevBlend)
            assertTrue("radialWashAlpha non-decreasing at $p", wash >= prevWash)
            prevBlend = blend
            prevWash = wash
        }
    }

    @Test
    fun `chrome poses follow container without colliding and vanish before container collapse`() {
        val viewportH = 2400f
        val statusTop = 108f

        // At rest open (p = 1f): identity transforms and full visibility.
        val openTop = PlayerTransitionMath.topBarPose(1f, containerTopPx = 0f, statusTopPx = statusTop)
        assertEquals(1f, openTop.alpha, 0.0001f)
        assertEquals(0f, openTop.translationYPx, 0.0001f)
        assertEquals(1f, openTop.scale, 0.0001f)

        val openBottom = PlayerTransitionMath.bottomRowPose(1f, containerBottomPx = viewportH, viewportHeightPx = viewportH)
        val openControls = PlayerTransitionMath.controlsPose(1f, containerBottomPx = viewportH, viewportHeightPx = viewportH)
        assertEquals(1f, openBottom.alpha, 0.0001f)
        assertEquals(0f, openBottom.translationYPx, 0.0001f)
        assertEquals(1f, openControls.alpha, 0.0001f)
        assertEquals(0f, openControls.translationYPx, 0.0001f)

        // During early close (p = 0.85f): BottomRow and Controls both move UPWARD (negative Y) so they never collide.
        val containerBottom = 2360f // bottomDelta = -40px
        val midBottom = PlayerTransitionMath.bottomRowPose(0.85f, containerBottomPx = containerBottom, viewportHeightPx = viewportH)
        val midControls = PlayerTransitionMath.controlsPose(0.85f, containerBottomPx = containerBottom, viewportHeightPx = viewportH)
        assertTrue("BottomRow tracks container bottom upward", midBottom.translationYPx < 0f)
        assertTrue("Controls track upward in same direction", midControls.translationYPx < 0f)
        assertTrue("BottomRow moves at least as far upward as Controls", midBottom.translationYPx <= midControls.translationYPx)

        // TopBar sheds status-bar padding as container drops.
        val midTop = PlayerTransitionMath.topBarPose(0.85f, containerTopPx = 320f, statusTopPx = statusTop)
        assertTrue("TopBar moves downward with container", midTop.translationYPx > 0f)
        assertTrue("TopBar sheds part of statusTopPx", midTop.translationYPx < 320f)
        assertTrue("TopBar scales softly", midTop.scale in 0.90f..0.99f)

        // All secondary chrome finishes fading well before container reaches pill height.
        assertEquals(0f, PlayerTransitionMath.lyricsPreviewPose(0.79f, driftPx = 108f).alpha, 0.0001f)
        assertEquals(0f, PlayerTransitionMath.bottomRowPose(0.75f, containerBottomPx = 2200f, viewportHeightPx = viewportH).alpha, 0.0001f)
        assertEquals(0f, PlayerTransitionMath.topBarPose(0.73f, containerTopPx = 500f, statusTopPx = statusTop).alpha, 0.0001f)
        assertEquals(0f, PlayerTransitionMath.controlsPose(0.54f, containerBottomPx = 2200f, viewportHeightPx = viewportH).alpha, 0.0001f)
        assertEquals(0f, PlayerTransitionMath.overlaySubScreenAlpha(0.14f), 0.0001f)
        assertEquals(1f, PlayerTransitionMath.overlaySubScreenAlpha(0.45f), 0.0001f)
    }

    @Test
    fun `flightCircularCornerRadiiPx stays isotropic across portrait bounds and lands on exact circle at tail equals 1`() {
        // Portrait crop rect mid-flight: height > width, corner arcs must stay circular (rx == ry).
        val width = 800f
        val height = 1400f
        val startCorner = 96f
        var prevR = -1f
        for (step in 0..20) {
            val tail = step / 20f
            val (rx, ry) =
                PlayerTransitionMath.flightCircularCornerRadiiPx(
                    tail = tail,
                    boundsWidth = width,
                    boundsHeight = height,
                    startCornerPx = startCorner,
                )
            assertEquals("Isotropic circular corner at tail=$tail", rx, ry, 0.0001f)
            assertTrue("Monotonic radius growth at tail=$tail", rx >= prevR - 0.0001f)
            assertTrue("Never exceeds minDim / 2", rx <= width * 0.5f + 0.0001f)
            prevR = rx
        }

        // At tail = 0f: starts cleanly at startCornerPx.
        val (rStart, _) = PlayerTransitionMath.flightCircularCornerRadiiPx(0f, width, height, startCorner)
        assertEquals(startCorner, rStart, 0.001f)

        // At tail = 1f on the square MiniPlayer target: exact CircleShape radius (size / 2).
        val (rxEnd, ryEnd) = PlayerTransitionMath.flightCircularCornerRadiiPx(1f, 132f, 132f, startCorner)
        assertEquals(66f, rxEnd, 0.001f)
        assertEquals(66f, ryEnd, 0.001f)

        // Extreme / out-of-range inputs clamp safely without NaN.
        val (rxClamp, ryClamp) = PlayerTransitionMath.flightCircularCornerRadiiPx(1.5f, 0f, 0f, 500f)
        assertEquals(rxClamp, ryClamp, 0.0001f)
        assertTrue(rxClamp.isFinite() && rxClamp >= 0f)
    }

    @Test
    fun `DSL cover flight handoff hides CoverBlock during flight and prevents alpha dip at landing`() {
        // Without a measured slot, CoverBlock remains visible (graceful fade fallback).
        assertEquals(1f, PlayerTransitionMath.dslCoverHandoffAlpha(0f, hasSlot = false), 0.0001f)
        assertEquals(1f, PlayerTransitionMath.dslCoverHandoffAlpha(0.5f, hasSlot = false), 0.0001f)
        assertEquals(1f, PlayerTransitionMath.dslCoverHandoffAlpha(1f, hasSlot = false), 0.0001f)

        // With a measured slot: atomic complementary swap at 0.999 (0 double-cover, 0 alpha dip).
        assertEquals(0f, PlayerTransitionMath.dslCoverHandoffAlpha(0f, hasSlot = true), 0.0001f)
        assertEquals(0f, PlayerTransitionMath.dslCoverHandoffAlpha(0.97f, hasSlot = true), 0.0001f)
        assertEquals(0f, PlayerTransitionMath.dslCoverHandoffAlpha(0.998f, hasSlot = true), 0.0001f)
        assertEquals(1f, PlayerTransitionMath.dslCoverHandoffAlpha(0.999f, hasSlot = true), 0.0001f)
        assertEquals(1f, PlayerTransitionMath.dslCoverHandoffAlpha(1f, hasSlot = true), 0.0001f)

        // Flying cover is invisible when parked in mini-player or settled open, visible mid-flight.
        assertEquals(0f, PlayerTransitionMath.dslFlyingCoverAlpha(0f, overlayMode = 0f), 0.0001f)
        assertEquals(0f, PlayerTransitionMath.dslFlyingCoverAlpha(0.001f, overlayMode = 0f), 0.0001f)
        assertEquals(1f, PlayerTransitionMath.dslFlyingCoverAlpha(0.5f, overlayMode = 0f), 0.0001f)
        assertEquals(1f, PlayerTransitionMath.dslFlyingCoverAlpha(0.98f, overlayMode = 0f), 0.0001f)
        assertEquals(0f, PlayerTransitionMath.dslFlyingCoverAlpha(0.999f, overlayMode = 0f), 0.0001f)
        assertEquals(0f, PlayerTransitionMath.dslFlyingCoverAlpha(1f, overlayMode = 0f), 0.0001f)
        assertEquals(0f, PlayerTransitionMath.dslFlyingCoverAlpha(0.5f, overlayMode = 1f), 0.0001f)

        // Circular MiniPlayer -> rounded DSL CoverBlock corner radius interpolation.
        assertEquals(70f, PlayerTransitionMath.dslFlightCornerRadiusPx(0f, 140f, 22f, targetIsCircle = false), 0.001f)
        assertEquals(46f, PlayerTransitionMath.dslFlightCornerRadiusPx(0.5f, 140f, 22f, targetIsCircle = false), 0.001f)
        assertEquals(22f, PlayerTransitionMath.dslFlightCornerRadiusPx(1f, 140f, 22f, targetIsCircle = false), 0.001f)
        assertEquals(70f, PlayerTransitionMath.dslFlightCornerRadiusPx(1f, 140f, 22f, targetIsCircle = true), 0.001f)
    }
}
