/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.onboarding

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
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
    fun `step 4 persists HomeStyle VIBRA vs CLASSIC cleanly`() =
        runTest(testDispatcher) {
            val vm = VibraOnboardingViewModel(fakeAccount())
            advanceUntilIdle()

            assertEquals(HomeStyle.VIBRA, vm.state.value.selectedHomeStyle)

            vm.setHomeStyle(HomeStyle.CLASSIC)
            assertEquals(HomeStyle.CLASSIC, vm.state.value.selectedHomeStyle)
        }

    @Test
    fun `launch reveal skips immediately on reducedMotion and resets progress on complete or cancel`() =
        runTest(testDispatcher) {
            // 1. ReducedMotion -> remains Idle with full identity progress (zero motion)
            val reducedController = OnboardingLaunchTransitionController()
            reducedController.launch(reducedMotion = true)
            assertEquals(OnboardingLaunchPhase.Idle, reducedController.currentPhase)
            assertEquals(1f, reducedController.revealProgress.floatValue, 0.001f)

            // 2. Normal launch -> enters Revealing at progress 0f, advances cleanly, and completes to Idle (1f)
            val controller = OnboardingLaunchTransitionController()
            controller.launch(reducedMotion = false)
            val revealing = controller.currentPhase as? OnboardingLaunchPhase.Revealing
            assertTrue("Expected Revealing phase on launch", revealing != null)
            assertEquals(0f, controller.revealProgress.floatValue, 0.001f)

            controller.updateProgress(revealing!!.id, 0.5f)
            assertEquals(0.5f, controller.revealProgress.floatValue, 0.001f)

            controller.complete(revealing.id)
            assertEquals(OnboardingLaunchPhase.Idle, controller.currentPhase)
            assertEquals(1f, controller.revealProgress.floatValue, 0.001f)

            // 3. Cancel mid-reveal (e.g. VibraBrandLoader takeover) resets immediately to Idle + 1f
            controller.launch(reducedMotion = false)
            assertTrue(controller.currentPhase is OnboardingLaunchPhase.Revealing)
            controller.cancel()
            assertEquals(OnboardingLaunchPhase.Idle, controller.currentPhase)
            assertEquals(1f, controller.revealProgress.floatValue, 0.001f)
        }

    @Test
    fun `launch reveal math dissolves veil smoothly and settles Home scale subtly`() {
        assertEquals(1f, OnboardingRevealMath.veilAlpha(0f), 0.001f)
        assertEquals(0.5f, OnboardingRevealMath.veilAlpha(0.5f), 0.001f)
        assertEquals(0f, OnboardingRevealMath.veilAlpha(1f), 0.001f)

        assertEquals(OnboardingRevealMath.HOME_START_SCALE, OnboardingRevealMath.homeScale(0f), 0.001f)
        assertEquals(1f, OnboardingRevealMath.homeScale(1f), 0.001f)
        assertTrue(
            OnboardingRevealMath.homeScale(0.5f) > OnboardingRevealMath.HOME_START_SCALE &&
                OnboardingRevealMath.homeScale(0.5f) < 1f,
        )
    }

    @Test
    fun `first-launch intro zooms out smoothly from magnified video while revealing UI and cross-blending glass logo`() {
        // Starts slightly zoomed in, finishes at 1.0x full frame
        assertEquals(OnboardingIntroMath.INTRO_START_SCALE, OnboardingIntroMath.videoScale(0f), 0.001f)
        assertTrue(OnboardingIntroMath.videoScale(0f) > 1.1f)
        assertEquals(1f, OnboardingIntroMath.videoScale(1f), 0.001f)
        assertTrue(OnboardingIntroMath.videoScale(0.5f) in 1.01f..OnboardingIntroMath.INTRO_START_SCALE)

        // Scrim stays ultra-subtle during pure video hold and blooms to full legibility at end
        assertTrue(OnboardingIntroMath.scrimAlpha(0f) < 0.15f)
        assertEquals(1f, OnboardingIntroMath.scrimAlpha(1f), 0.001f)

        // UI stays hidden during opening zoom beat, then rises monotonically to 1f
        assertEquals(0f, OnboardingIntroMath.uiRevealProgress(0f), 0.001f)
        assertEquals(0f, OnboardingIntroMath.uiRevealProgress(0.25f), 0.001f)
        val midUi = OnboardingIntroMath.uiRevealProgress(0.6f)
        assertTrue("Expected partial UI reveal mid zoom-out, got $midUi", midUi in 0.2f..0.95f)
        assertEquals(1f, OnboardingIntroMath.uiRevealProgress(1f), 0.001f)

        // Logo transitions cleanly from translucent blurred glass to crisp solid white mark
        assertEquals(0f, OnboardingIntroMath.logoSolidBlend(0f), 0.001f)
        assertEquals(1f, OnboardingIntroMath.logoBlurAlpha(0f), 0.001f)
        assertEquals(1f, OnboardingIntroMath.logoSolidBlend(1f), 0.001f)
        assertEquals(0f, OnboardingIntroMath.logoBlurAlpha(1f), 0.001f)

        // Cold-start first-frame timeout gives ExoPlayer enough headroom without hanging indefinitely
        assertTrue(OnboardingIntroMath.INTRO_FIRST_FRAME_TIMEOUT_MS in 2_000L..4_000L)

        // Welcome headline prefix always separates cleanly from italic "vibra" even after XML whitespace trimming
        assertEquals("Benvenuto in ", OnboardingIntroMath.formatWelcomeHeadlinePrefix("Benvenuto in"))
        assertEquals("Benvenuto in ", OnboardingIntroMath.formatWelcomeHeadlinePrefix("Benvenuto in   "))
        assertEquals("Welcome to ", OnboardingIntroMath.formatWelcomeHeadlinePrefix("Welcome to"))
    }

    @Test
    fun `intro completion persists and persisted HomeStyle syncs without overriding explicit Step 4 choice`() =
        runTest(testDispatcher) {
            val vm = VibraOnboardingViewModel(fakeAccount())
            advanceUntilIdle()

            assertFalse(vm.state.value.introCompleted)
            vm.markIntroCompleted()
            assertTrue(vm.state.value.introCompleted)

            // Syncing from DataStore/backup before manual pick updates selectedHomeStyle
            vm.syncInitialHomeStyle(HomeStyle.CLASSIC)
            assertEquals(HomeStyle.CLASSIC, vm.state.value.selectedHomeStyle)

            // Explicit user selection takes precedence over subsequent DataStore sync emissions
            vm.setHomeStyle(HomeStyle.VIBRA)
            vm.syncInitialHomeStyle(HomeStyle.CLASSIC)
            assertEquals(HomeStyle.VIBRA, vm.state.value.selectedHomeStyle)
        }
}
