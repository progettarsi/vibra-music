/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.motion

import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.SpringSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VibraNavTransitionsTest {
    @Test
    fun resolveProfile_prioritizesActiveFlightsThenExplicitOriginThenDepthZoom() {
        assertEquals(
            VibraNavTransitionProfile.SharedElementFriendly,
            VibraNavTransitions.resolveProfile(
                hasActiveStatsMorph = true,
                hasActiveMoodFlight = false,
                hasExplicitOrigin = true,
            ),
        )
        assertEquals(
            VibraNavTransitionProfile.SharedElementFriendly,
            VibraNavTransitions.resolveProfile(
                hasActiveStatsMorph = false,
                hasActiveMoodFlight = true,
                hasExplicitOrigin = true,
            ),
        )
        assertEquals(
            VibraNavTransitionProfile.OriginExpand,
            VibraNavTransitions.resolveProfile(
                hasActiveStatsMorph = false,
                hasActiveMoodFlight = false,
                hasExplicitOrigin = true,
            ),
        )
        assertEquals(
            VibraNavTransitionProfile.DepthZoom,
            VibraNavTransitions.resolveProfile(
                hasActiveStatsMorph = false,
                hasActiveMoodFlight = false,
                hasExplicitOrigin = false,
            ),
        )
    }

    @Test
    fun reducedMotion_honorsSystemAnimatorDurationScaleZero() {
        assertTrue(VibraNavTransitions.isReducedMotion(animationsDisabled = false, powerSaveMax = false, animatorDurationScale = 0f))
        assertTrue(VibraNavTransitions.isReducedMotion(animationsDisabled = true, powerSaveMax = false, animatorDurationScale = 1f))
        assertTrue(VibraNavTransitions.isReducedMotion(animationsDisabled = false, powerSaveMax = true, animatorDurationScale = 1f))
        assertTrue(VibraNavTransitions.isReducedMotion(animationsDisabled = false, powerSaveMax = false, animatorDurationScale = Float.NaN))
        assertFalse(VibraNavTransitions.isReducedMotion(animationsDisabled = false, powerSaveMax = false, animatorDurationScale = 1f))
        assertFalse(VibraNavTransitions.isReducedMotion(animationsDisabled = false, powerSaveMax = false, animatorDurationScale = 0.5f))
    }

    @Test
    fun depthGeometry_scalesAndScrimsAreBoundedAndSettleCleanlyAtRest() {
        assertEquals(VibraNavTransitions.DepthTopInitialScale, VibraNavTransitions.depthTopScale(0f), 0.0001f)
        assertEquals(1f, VibraNavTransitions.depthTopScale(1f), 0.0001f)
        assertEquals(1f, VibraNavTransitions.depthTopScale(0f, reducedMotion = true), 0.0001f)

        assertEquals(1f, VibraNavTransitions.depthUnderScale(0f, VibraNavTransitionProfile.DepthZoom), 0.0001f)
        assertEquals(VibraNavTransitions.DepthUnderTargetScale, VibraNavTransitions.depthUnderScale(1f, VibraNavTransitionProfile.DepthZoom), 0.0001f)
        assertEquals(VibraNavTransitions.SharedElementUnderTargetScale, VibraNavTransitions.depthUnderScale(1f, VibraNavTransitionProfile.SharedElementFriendly), 0.0001f)
        assertEquals(1f, VibraNavTransitions.depthUnderScale(1f, VibraNavTransitionProfile.DepthZoom, reducedMotion = true), 0.0001f)

        assertEquals(0f, VibraNavTransitions.depthUnderScrim(0f, VibraNavTransitionProfile.DepthZoom), 0.0001f)
        assertEquals(VibraNavTransitions.DepthUnderMaxScrim, VibraNavTransitions.depthUnderScrim(1f, VibraNavTransitionProfile.DepthZoom), 0.0001f)
        assertEquals(VibraNavTransitions.SharedElementUnderMaxScrim, VibraNavTransitions.depthUnderScrim(1f, VibraNavTransitionProfile.SharedElementFriendly), 0.0001f)
        assertEquals(0f, VibraNavTransitions.depthUnderScrim(1f, VibraNavTransitionProfile.DepthZoom, reducedMotion = true), 0.0001f)

        assertEquals(1f, VibraNavTransitions.overlayUnderScale(0f), 0.0001f)
        assertEquals(VibraNavTransitions.OverlayUnderTargetScale, VibraNavTransitions.overlayUnderScale(1f), 0.0001f)
        assertEquals(1f, VibraNavTransitions.overlayUnderScale(1f, reducedMotion = true), 0.0001f)
    }

    @Test
    fun depthSpringSpec_snapsOnReducedMotionAndUsesCriticallyDampedPopFasterThanEnter() {
        assertTrue(VibraNavTransitions.depthSpringSpec(isPop = false, reducedMotion = true) is SnapSpec)
        val enter = VibraNavTransitions.depthSpringSpec(isPop = false, reducedMotion = false) as SpringSpec<Float>
        val pop = VibraNavTransitions.depthSpringSpec(isPop = true, reducedMotion = false) as SpringSpec<Float>
        assertEquals(1.0f, enter.dampingRatio, 0.0001f)
        assertEquals(1.0f, pop.dampingRatio, 0.0001f)
        assertTrue("Pop spring must be stiffer (faster) than enter spring", pop.stiffness > enter.stiffness)
    }
}
