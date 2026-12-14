/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import androidx.compose.ui.geometry.Rect
import app.vibra.ui.shell.VibraHomeAnchors
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VibraBrandLoaderTest {
    @Test
    fun `cold start with cache ready inside 160 ms never shows loader`() =
        runTest {
            val controller =
                VibraBrandLoaderController(
                    scope = this,
                    coldStartGraceMs = 160L,
                    safetyTimeoutMs = 4_500L,
                    logoAnchorWaitMs = 350L,
                )

            // Start cold-start gate while Home is briefly restoring home_cache (~5 ms)
            controller.startColdStartGate(homeReadyNow = false)
            assertEquals(BrandLoaderPhase.PendingColdStart, controller.currentPhase)
            assertFalse("PendingColdStart must never be visible or capture blur", controller.isVisible)

            advanceTimeBy(20L)
            controller.onHomeReadyChanged(ready = true)
            runCurrent()

            assertEquals(BrandLoaderPhase.Hidden, controller.currentPhase)
            assertFalse(controller.isVisible)

            // Advancing past the grace window must NEVER retroactively show the loader
            advanceTimeBy(500L)
            assertEquals(BrandLoaderPhase.Hidden, controller.currentPhase)
            assertFalse(controller.isVisible)
        }

    @Test
    fun `cold start already ready at frame 0 stays hidden immediately`() =
        runTest {
            val controller = VibraBrandLoaderController(scope = this)
            controller.startColdStartGate(homeReadyNow = true)
            assertEquals(BrandLoaderPhase.Hidden, controller.currentPhase)
            assertFalse(controller.isVisible)
        }

    @Test
    fun `uncached cold start shows loader after grace window and flies logo to Home anchor on ready`() =
        runTest {
            val anchors = VibraHomeAnchors()
            val logoRect = Rect(440f, 110f, 640f, 248f)
            anchors.updateHomeLogo(logoRect)

            val controller =
                VibraBrandLoaderController(
                    scope = this,
                    coldStartGraceMs = 160L,
                    safetyTimeoutMs = 4_500L,
                    logoAnchorWaitMs = 350L,
                )
            controller.updateEnvironment(reducedMotion = false, anchors = anchors)
            controller.startColdStartGate(homeReadyNow = false)

            advanceTimeBy(159L)
            assertEquals(BrandLoaderPhase.PendingColdStart, controller.currentPhase)
            assertFalse(controller.isVisible)

            advanceTimeBy(2L)
            assertEquals(BrandLoaderPhase.Showing(BrandLoaderReason.COLD_START), controller.currentPhase)
            assertTrue(controller.isVisible)

            // Content settles -> transitions directly into FlyingLogo with measured logo bounds
            controller.onHomeReadyChanged(ready = true)
            assertEquals(BrandLoaderPhase.FlyingLogo(logoRect), controller.currentPhase)
            assertTrue("Shared blur must freeze while logo is flying out", controller.isFlyingOut)

            controller.onLogoFlightCompleted()
            assertEquals(BrandLoaderPhase.Hidden, controller.currentPhase)
            assertFalse(controller.isVisible)
        }

    @Test
    fun `safety timeout releases loader cleanly even if Home stays loading indefinitely`() =
        runTest {
            val anchors = VibraHomeAnchors()
            val controller =
                VibraBrandLoaderController(
                    scope = this,
                    coldStartGraceMs = 160L,
                    safetyTimeoutMs = 4_500L,
                    logoAnchorWaitMs = 350L,
                )
            controller.updateEnvironment(reducedMotion = false, anchors = anchors)

            // Onboarding exit when Home is not yet ready -> shows immediately
            val shown = controller.startOnboardingExit(homeReadyNow = false)
            assertTrue(shown)
            assertEquals(BrandLoaderPhase.Showing(BrandLoaderReason.ONBOARDING_EXIT), controller.currentPhase)

            // Stalls for 4.5 s -> safety timeout fires, awaits logo anchor (350 ms), then fades out
            advanceTimeBy(4_500L)
            runCurrent()
            assertTrue(controller.currentPhase is BrandLoaderPhase.AwaitingLogoTarget)

            advanceTimeBy(350L)
            runCurrent()
            assertEquals(BrandLoaderPhase.DismissingFade, controller.currentPhase)

            controller.onFadeDismissCompleted()
            assertEquals(BrandLoaderPhase.Hidden, controller.currentPhase)
        }

    @Test
    fun `reducedMotion and LITE disable live blur, disable mesh animation, and dismiss via direct fade`() =
        runTest {
            val litePolicy = VibraBrandLoaderDefaults.resolveRenderPolicy(VibraRenderMode.LITE, reducedMotion = false)
            assertFalse("LITE mode must never run live blur", litePolicy.usesLiveBlur)
            assertFalse("LITE mode must never run mesh animation loop", litePolicy.usesMeshAnimation)
            assertTrue(litePolicy.usesLogoFlight)

            val reducedPolicy = VibraBrandLoaderDefaults.resolveRenderPolicy(VibraRenderMode.FULL, reducedMotion = true)
            assertFalse("ReducedMotion must disable live blur", reducedPolicy.usesLiveBlur)
            assertFalse("ReducedMotion must disable mesh animation", reducedPolicy.usesMeshAnimation)
            assertFalse("ReducedMotion must skip logo flight", reducedPolicy.usesLogoFlight)

            val fullPolicy = VibraBrandLoaderDefaults.resolveRenderPolicy(VibraRenderMode.FULL, reducedMotion = false)
            assertTrue(fullPolicy.usesLiveBlur)
            assertTrue(fullPolicy.usesMeshAnimation)
            assertTrue(fullPolicy.usesLogoFlight)

            // Verify ReducedMotion skips AwaitingLogoTarget / FlyingLogo and jumps straight to DismissingFade
            val anchors = VibraHomeAnchors().apply { updateHomeLogo(Rect(10f, 10f, 110f, 80f)) }
            val controller = VibraBrandLoaderController(scope = this)
            controller.updateEnvironment(reducedMotion = true, anchors = anchors)
            controller.startOnboardingExit(homeReadyNow = false)
            assertEquals(BrandLoaderPhase.Showing(BrandLoaderReason.ONBOARDING_EXIT), controller.currentPhase)

            controller.onHomeReadyChanged(ready = true)
            assertEquals(BrandLoaderPhase.DismissingFade, controller.currentPhase)
            controller.onFadeDismissCompleted()
            assertEquals(BrandLoaderPhase.Hidden, controller.currentPhase)
        }
}
