/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.onboarding

import androidx.compose.ui.geometry.Rect
import app.vibra.ui.shell.VibraHomeAnchors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import moe.rukamori.archivetune.constants.HomeStyle
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VibraOnboardingFlowTest {
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun fakeAccount(): OnboardingAccount =
        object : OnboardingAccount {
            override suspend fun youTubeProfile(): Pair<String?, String?> = "Alex" to null

            override suspend fun youTubeArtists(): List<OnboardingArtist> = emptyList()

            override suspend fun spotifyArtists(): List<OnboardingArtist> = emptyList()

            override fun importSpotifyPlaylists() = Unit

            override suspend fun follow(artists: List<OnboardingArtist>) = Unit
        }

    @Test
    fun `option B enforces exact 5 step order Welcome Import Permissions ChooseHome HowItWorks`() =
        runTest(testDispatcher) {
            val vm = VibraOnboardingViewModel(fakeAccount())
            advanceUntilIdle()

            assertEquals(
                listOf(
                    OnboardingStep.Welcome,
                    OnboardingStep.Import,
                    OnboardingStep.Permissions,
                    OnboardingStep.ChooseHome,
                    OnboardingStep.HowItWorks,
                ),
                vm.state.value.steps,
            )

            assertEquals(OnboardingStep.Welcome, vm.state.value.step)
            assertEquals(0, vm.state.value.forYouPreloadEpoch)

            vm.next()
            assertEquals(OnboardingStep.Import, vm.state.value.step)
            assertTrue("Advancing past Welcome should trigger silent For You preload", vm.state.value.forYouPreloadEpoch > 0)

            vm.next()
            assertEquals(OnboardingStep.Permissions, vm.state.value.step)

            vm.next()
            assertEquals(OnboardingStep.ChooseHome, vm.state.value.step)

            vm.next()
            assertEquals(OnboardingStep.HowItWorks, vm.state.value.step)

            // Clamped at last step
            vm.next()
            assertEquals(OnboardingStep.HowItWorks, vm.state.value.step)

            // Back walks exact reverse sequence
            vm.back()
            assertEquals(OnboardingStep.ChooseHome, vm.state.value.step)
            assertTrue(vm.state.value.back)
        }

    @Test
    fun `step 2 CTA adapts from text-only Skip with 0 sources to primary Continue pill when any source is active`() =
        runTest(testDispatcher) {
            val vm = VibraOnboardingViewModel(fakeAccount())
            advanceUntilIdle()

            assertFalse(vm.state.value.anySourceActive)
            assertEquals(OnboardingImportCtaMode.SKIP_TEXT, vm.state.value.importCtaMode)

            // Connecting YouTube switches CTA immediately to CONTINUE_PILL and bumps preload epoch
            vm.onYouTubeSignedIn()
            assertTrue(vm.state.value.anySourceActive)
            assertEquals(OnboardingImportCtaMode.CONTINUE_PILL, vm.state.value.importCtaMode)
            assertTrue(vm.state.value.forYouPreloadEpoch > 0)
            advanceUntilIdle()
            assertEquals(OnboardingImportCtaMode.CONTINUE_PILL, vm.state.value.importCtaMode)

            // Same for Spotify alone
            val spState = OnboardingUiState(spotifyConnected = true)
            assertEquals(OnboardingImportCtaMode.CONTINUE_PILL, spState.importCtaMode)

            // Same for Restore from backup alone
            val backupVm = VibraOnboardingViewModel(fakeAccount())
            advanceUntilIdle()
            backupVm.onBackupRestoreStarted()
            assertTrue(backupVm.state.value.anySourceActive)
            assertEquals(OnboardingImportCtaMode.CONTINUE_PILL, backupVm.state.value.importCtaMode)
        }

    @Test
    fun `step 5 adapts to HomeStyle VIBRA vs CLASSIC and maps morph target to HERO_PLAY vs DOCK_PLAY`() =
        runTest(testDispatcher) {
            val vm = VibraOnboardingViewModel(fakeAccount())
            advanceUntilIdle()

            // Default HomeStyle is VIBRA -> morph lands on Hero Play
            assertEquals(HomeStyle.VIBRA, vm.state.value.selectedHomeStyle)
            assertEquals(OnboardingMorphTarget.HERO_PLAY, vm.state.value.launchMorphTarget)

            // Switching to CLASSIC in Step 4 -> Step 5 card adapts & morph lands on Dock Play/Miniplayer
            vm.setHomeStyle(HomeStyle.CLASSIC)
            assertEquals(HomeStyle.CLASSIC, vm.state.value.selectedHomeStyle)
            assertEquals(OnboardingMorphTarget.DOCK_PLAY, vm.state.value.launchMorphTarget)
        }

    @Test
    fun `launch morph resolves target within 450 ms, falls back on timeout, and skips flight on reducedMotion`() =
        runTest(testDispatcher) {
            val start = Rect(40f, 1800f, 1040f, 1950f)
            val heroTarget = Rect(880f, 760f, 1040f, 920f)

            // 1. ReducedMotion -> direct FallbackCrossfade without ever waiting
            val reducedController = OnboardingLaunchTransitionController(targetTimeoutMs = 450L)
            reducedController.launch(startBounds = start, target = OnboardingMorphTarget.HERO_PLAY, reducedMotion = true)
            assertTrue(reducedController.currentPhase is OnboardingLaunchPhase.FallbackCrossfade)

            // 2. Target measured within 450 ms -> transitions cleanly to Flying with exact targetBounds
            val anchors = VibraHomeAnchors()
            val fastController = OnboardingLaunchTransitionController(targetTimeoutMs = 450L)
            fastController.launch(startBounds = start, target = OnboardingMorphTarget.HERO_PLAY, reducedMotion = false)
            assertTrue(fastController.currentPhase is OnboardingLaunchPhase.WaitingForTarget)

            val resolveJob = launch { fastController.resolveWaitingTarget(anchors = anchors, reducedMotion = false) }
            advanceTimeBy(120L)
            anchors.updateHeroPlay(heroTarget)
            advanceUntilIdle()
            resolveJob.join()

            val flying = fastController.currentPhase as? OnboardingLaunchPhase.Flying
            assertTrue("Expected Flying phase once hero target arrived within 450 ms", flying != null)
            assertEquals(heroTarget, flying?.targetBounds)

            // 3. Target never arrives within 450 ms -> anti-block guard switches to FallbackCrossfade
            val emptyAnchors = VibraHomeAnchors()
            val timeoutController = OnboardingLaunchTransitionController(targetTimeoutMs = 450L)
            timeoutController.launch(startBounds = start, target = OnboardingMorphTarget.DOCK_PLAY, reducedMotion = false)
            val timeoutJob = launch { timeoutController.resolveWaitingTarget(anchors = emptyAnchors, reducedMotion = false) }
            advanceTimeBy(449L)
            assertTrue(timeoutController.currentPhase is OnboardingLaunchPhase.WaitingForTarget)
            advanceTimeBy(2L)
            timeoutJob.join()
            assertTrue(
                "Expected FallbackCrossfade after 450 ms timeout so navigation never freezes",
                timeoutController.currentPhase is OnboardingLaunchPhase.FallbackCrossfade,
            )
        }
}
