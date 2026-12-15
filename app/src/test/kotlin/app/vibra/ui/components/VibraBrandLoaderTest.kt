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
    fun `option B cold start with warm cache holds briefly then flies to Home logo without double logo`() =
        runTest {
            val anchors = VibraHomeAnchors()
            val logoRect = Rect(440f, 110f, 640f, 248f)
            anchors.updateHomeLogo(logoRect)

            val controller =
                VibraBrandLoaderController(
                    scope = this,
                    coldStartMinHoldMs = 200L,
                    safetyTimeoutMs = 4_500L,
                    logoAnchorWaitMs = 600L,
                )
            controller.updateEnvironment(reducedMotion = false, anchors = anchors)

            // Warm cache: Home is already ready at frame 0 -> still shows signature cold-start beat (~200 ms)
            controller.startColdStartGate(homeReadyNow = true, reducedMotion = false)
            assertEquals(BrandLoaderPhase.Showing(BrandLoaderReason.COLD_START), controller.currentPhase)
            assertTrue(controller.isVisible)
            assertTrue("Underlying Home logo must stay hidden while loader is active", anchors.isHomeLogoHiddenByLoader)
            assertFalse("Shared blur stays live during Showing so Home is captured cleanly", controller.isFlyingOut)

            // Still holding before 200 ms visual beat completes
            advanceTimeBy(150L)
            runCurrent()
            assertEquals(BrandLoaderPhase.Showing(BrandLoaderReason.COLD_START), controller.currentPhase)

            // Right after 200 ms -> transitions straight into FlyingLogo with measured bounds
            advanceTimeBy(55L)
            runCurrent()
            assertEquals(BrandLoaderPhase.FlyingLogo(logoRect), controller.currentPhase)
            assertTrue("Shared blur must freeze while logo is flying out", controller.isFlyingOut)
            assertTrue("Underlying Home logo stays hidden during flight", anchors.isHomeLogoHiddenByLoader)

            // Atomic landing restores Home logo and unmounts overlay
            controller.onLogoFlightCompleted()
            assertEquals(BrandLoaderPhase.Hidden, controller.currentPhase)
            assertFalse(controller.isVisible)
            assertFalse("Underlying Home logo must return to alpha=1f on landing", anchors.isHomeLogoHiddenByLoader)
        }

    @Test
    fun `option B cold start with cache 0 waits for Home content then flies to Home anchor`() =
        runTest {
            val anchors = VibraHomeAnchors()
            val logoRect = Rect(460f, 190f, 620f, 300f)

            val controller =
                VibraBrandLoaderController(
                    scope = this,
                    coldStartMinHoldMs = 200L,
                    safetyTimeoutMs = 4_500L,
                    logoAnchorWaitMs = 600L,
                )
            controller.updateEnvironment(reducedMotion = false, anchors = anchors)
            controller.startColdStartGate(homeReadyNow = false, reducedMotion = false)

            assertEquals(BrandLoaderPhase.Showing(BrandLoaderReason.COLD_START), controller.currentPhase)
            assertTrue(controller.isVisible)

            // Past 200 ms min-hold, Home is still loading -> loader keeps looping smoothly
            advanceTimeBy(800L)
            runCurrent()
            assertEquals(BrandLoaderPhase.Showing(BrandLoaderReason.COLD_START), controller.currentPhase)

            // Home finishes loading before anchor arrives -> awaits anchor, then flies
            controller.onHomeReadyChanged(ready = true)
            assertTrue(controller.currentPhase is BrandLoaderPhase.AwaitingLogoTarget)

            advanceTimeBy(50L)
            anchors.updateHomeLogo(logoRect)
            runCurrent()
            assertEquals(BrandLoaderPhase.FlyingLogo(logoRect), controller.currentPhase)

            controller.onLogoFlightCompleted()
            assertEquals(BrandLoaderPhase.Hidden, controller.currentPhase)
            assertFalse(anchors.isHomeLogoHiddenByLoader)
        }

    @Test
    fun `safety timeout 4_5s releases loader cleanly even if Home stays loading indefinitely`() =
        runTest {
            val anchors = VibraHomeAnchors()
            val controller =
                VibraBrandLoaderController(
                    scope = this,
                    coldStartMinHoldMs = 200L,
                    safetyTimeoutMs = 4_500L,
                    logoAnchorWaitMs = 600L,
                )
            controller.updateEnvironment(reducedMotion = false, anchors = anchors)

            val shown = controller.startOnboardingExit(homeReadyNow = false, reducedMotion = false)
            assertTrue(shown)
            assertEquals(BrandLoaderPhase.Showing(BrandLoaderReason.ONBOARDING_EXIT), controller.currentPhase)

            // Stalls for 4.5 s -> safety timeout fires, awaits logo anchor (600 ms), then fades out
            advanceTimeBy(4_500L)
            runCurrent()
            assertTrue(controller.currentPhase is BrandLoaderPhase.AwaitingLogoTarget)

            advanceTimeBy(600L)
            runCurrent()
            assertEquals(BrandLoaderPhase.DismissingFade, controller.currentPhase)

            controller.onFadeDismissCompleted()
            assertEquals(BrandLoaderPhase.Hidden, controller.currentPhase)
            assertFalse(anchors.isHomeLogoHiddenByLoader)
        }

    @Test
    fun `reducedMotion bypasses cold start immediately and LITE disables live blur and mesh loop`() =
        runTest {
            val litePolicy = VibraBrandLoaderDefaults.resolveRenderPolicy(VibraRenderMode.LITE, reducedMotion = false)
            assertFalse("LITE mode must never run live blur", litePolicy.usesLiveBlur)
            assertFalse("LITE mode must never run mesh animation loop", litePolicy.usesMeshAnimation)
            assertTrue("LITE mode keeps pure graphicsLayer logo flight", litePolicy.usesLogoFlight)

            val reducedPolicy = VibraBrandLoaderDefaults.resolveRenderPolicy(VibraRenderMode.FULL, reducedMotion = true)
            assertFalse("ReducedMotion must disable live blur", reducedPolicy.usesLiveBlur)
            assertFalse("ReducedMotion must disable mesh animation", reducedPolicy.usesMeshAnimation)
            assertFalse("ReducedMotion must skip logo flight", reducedPolicy.usesLogoFlight)

            val fullPolicy = VibraBrandLoaderDefaults.resolveRenderPolicy(VibraRenderMode.FULL, reducedMotion = false)
            assertTrue(fullPolicy.usesLiveBlur)
            assertTrue(fullPolicy.usesMeshAnimation)
            assertTrue(fullPolicy.usesLogoFlight)

            // ReducedMotion bypasses cold start immediately (zero loop, zero flight, Home logo stays visible)
            val anchors = VibraHomeAnchors().apply { updateHomeLogo(Rect(10f, 10f, 110f, 80f)) }
            val controller = VibraBrandLoaderController(scope = this)
            controller.updateEnvironment(reducedMotion = true, anchors = anchors)
            controller.startColdStartGate(homeReadyNow = false, reducedMotion = true)
            assertEquals(BrandLoaderPhase.Hidden, controller.currentPhase)
            assertFalse(controller.isVisible)
            assertFalse(anchors.isHomeLogoHiddenByLoader)

            // Onboarding exit in ReducedMotion also bypasses immediately
            val shown = controller.startOnboardingExit(homeReadyNow = false, reducedMotion = true)
            assertFalse(shown)
            assertEquals(BrandLoaderPhase.Hidden, controller.currentPhase)
        }

    @Test
    fun `toggling reducedMotion mid-flight and forceHide always restore underlying Home logo`() =
        runTest {
            val anchors = VibraHomeAnchors().apply { updateHomeLogo(Rect(440f, 110f, 640f, 248f)) }
            val controller = VibraBrandLoaderController(scope = this, coldStartMinHoldMs = 200L)
            controller.updateEnvironment(reducedMotion = false, anchors = anchors)
            controller.startColdStartGate(homeReadyNow = true, reducedMotion = false)

            advanceTimeBy(205L)
            runCurrent()
            assertTrue(controller.currentPhase is BrandLoaderPhase.FlyingLogo)
            assertTrue(anchors.isHomeLogoHiddenByLoader)

            // Mid-flight reducedMotion toggle immediately hides overlay and restores Home logo
            controller.updateEnvironment(reducedMotion = true, anchors = anchors)
            assertEquals(BrandLoaderPhase.Hidden, controller.currentPhase)
            assertFalse(anchors.isHomeLogoHiddenByLoader)

            // Safety-net forceHide (e.g. unexpected overlay dispose during Showing/FlyingLogo)
            val secondController = VibraBrandLoaderController(scope = this, coldStartMinHoldMs = 200L)
            secondController.updateEnvironment(reducedMotion = false, anchors = anchors)
            secondController.startColdStartGate(homeReadyNow = false, reducedMotion = false)
            assertTrue(anchors.isHomeLogoHiddenByLoader)

            secondController.forceHide()
            assertEquals(BrandLoaderPhase.Hidden, secondController.currentPhase)
            assertFalse(anchors.isHomeLogoHiddenByLoader)
        }

    @Test
    fun `missing anchors fall back to fade and swapping anchors resets previous hidden flag`() =
        runTest {
            // Null anchors -> immediate DismissingFade after hold (never hangs)
            val noAnchorController = VibraBrandLoaderController(scope = this, coldStartMinHoldMs = 200L)
            noAnchorController.updateEnvironment(reducedMotion = false, anchors = null)
            noAnchorController.startColdStartGate(homeReadyNow = true, reducedMotion = false)
            advanceTimeBy(205L)
            runCurrent()
            assertEquals(BrandLoaderPhase.DismissingFade, noAnchorController.currentPhase)
            noAnchorController.onFadeDismissCompleted()
            assertEquals(BrandLoaderPhase.Hidden, noAnchorController.currentPhase)

            // Swapping anchors clears old anchor's hidden flag and applies it to the new anchor
            val oldAnchors = VibraHomeAnchors()
            val newAnchors = VibraHomeAnchors()
            val swapController = VibraBrandLoaderController(scope = this, coldStartMinHoldMs = 200L)
            swapController.updateEnvironment(reducedMotion = false, anchors = oldAnchors)
            swapController.startColdStartGate(homeReadyNow = false, reducedMotion = false)
            assertTrue(oldAnchors.isHomeLogoHiddenByLoader)

            swapController.updateEnvironment(reducedMotion = false, anchors = newAnchors)
            assertFalse("Old anchors must release hidden logo flag on swap", oldAnchors.isHomeLogoHiddenByLoader)
            assertTrue("New anchors must inherit hidden logo flag while loader is visible", newAnchors.isHomeLogoHiddenByLoader)

            swapController.forceHide()
            assertFalse(newAnchors.isHomeLogoHiddenByLoader)
        }

    @Test
    fun `mobileFeedPending holds warm cold-start flight until composedFeed publishes`() =
        runTest {
            val anchors = VibraHomeAnchors().apply { updateHomeLogo(Rect(440f, 110f, 640f, 248f)) }
            val controller = VibraBrandLoaderController(scope = this, coldStartMinHoldMs = 200L)
            controller.updateEnvironment(reducedMotion = false, anchors = anchors)

            // HomeViewModel emitted Success, but Mobile VIBRA's AlgoHomeViewModel is still composing
            anchors.setMobileFeedPending(true)
            assertTrue(anchors.mobileFeedPending.value)
            controller.startColdStartGate(homeReadyNow = !anchors.mobileFeedPending.value, reducedMotion = false)

            advanceTimeBy(350L)
            runCurrent()
            assertEquals(
                "Loader must stay in Showing while Mobile composedFeed is still pending",
                BrandLoaderPhase.Showing(BrandLoaderReason.COLD_START),
                controller.currentPhase,
            )

            anchors.setMobileFeedPending(false)
            controller.onHomeReadyChanged(ready = !anchors.mobileFeedPending.value)
            assertTrue(controller.currentPhase is BrandLoaderPhase.FlyingLogo)

            controller.onLogoFlightCompleted()
            assertEquals(BrandLoaderPhase.Hidden, controller.currentPhase)
            assertFalse(anchors.isHomeLogoHiddenByLoader)
        }

    @Test
    fun `cold start opening animation plays strictly once and never replays on repeat calls`() =
        runTest {
            val anchors = VibraHomeAnchors().apply { updateHomeLogo(Rect(440f, 110f, 640f, 248f)) }
            val controller = VibraBrandLoaderController(scope = this, coldStartMinHoldMs = 300L)
            controller.updateEnvironment(reducedMotion = false, anchors = anchors)

            controller.startColdStartGate(homeReadyNow = true, reducedMotion = false)
            assertEquals(BrandLoaderPhase.Showing(BrandLoaderReason.COLD_START), controller.currentPhase)

            advanceTimeBy(305L)
            runCurrent()
            assertTrue(controller.currentPhase is BrandLoaderPhase.FlyingLogo)

            controller.onLogoFlightCompleted()
            assertEquals(BrandLoaderPhase.Hidden, controller.currentPhase)

            // Re-invoking startColdStartGate later in the same lifecycle must be a strict no-op.
            controller.startColdStartGate(homeReadyNow = false, reducedMotion = false)
            assertEquals(BrandLoaderPhase.Hidden, controller.currentPhase)
            assertFalse(controller.isVisible)
            assertFalse(anchors.isHomeLogoHiddenByLoader)
        }

    @Test
    fun `boot and onboarding frosted logo white alpha stays strictly within 60 to 70 percent brand rule`() {
        assertTrue(
            "BrandLogoFrostedWhiteAlpha ($BrandLogoFrostedWhiteAlpha) must stay within 60%..70%",
            BrandLogoFrostedWhiteAlpha in 0.60f..0.70f,
        )
    }
}
