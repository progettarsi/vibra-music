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

    @Test
    fun `launch morph math preserves circular hero radius and smooth landing heartbeat glow`() {
        // Wide CTA pill -> exact circular Hero Play (never flattens corners into a square)
        assertEquals(28f, OnboardingMorphMath.pillCornerRadius(width = 360f, height = 56f), 0.01f)
        assertEquals(32f, OnboardingMorphMath.pillCornerRadius(width = 64f, height = 64f), 0.01f)

        // Landing heartbeat glow starts and ends cleanly at 0f, peaks right after touch-down, and decays monotonically
        assertEquals(0f, OnboardingMorphMath.heartbeatGlowAlpha(0f), 0.001f)
        assertEquals(0f, OnboardingMorphMath.heartbeatGlowAlpha(1f), 0.001f)
        val peak = OnboardingMorphMath.heartbeatGlowAlpha(0.22f)
        val mid = OnboardingMorphMath.heartbeatGlowAlpha(0.55f)
        val tail = OnboardingMorphMath.heartbeatGlowAlpha(0.85f)
        assertTrue("Expected landing glow peak > 0.7f, got $peak", peak > 0.7f)
        assertTrue("Expected smooth decay peak ($peak) > mid ($mid) > tail ($tail) > 0", peak > mid && mid > tail && tail > 0f)

        // Landing aura expands smoothly outward around the target
        assertEquals(0.86f, OnboardingMorphMath.heartbeatGlowScale(0f), 0.001f)
        assertEquals(1.42f, OnboardingMorphMath.heartbeatGlowScale(1f), 0.001f)
        assertTrue(
            OnboardingMorphMath.heartbeatGlowScale(0.5f) > OnboardingMorphMath.heartbeatGlowScale(0f) &&
                OnboardingMorphMath.heartbeatGlowScale(0.5f) < OnboardingMorphMath.heartbeatGlowScale(1f),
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
            assertEquals(OnboardingMorphTarget.DOCK_PLAY, vm.state.value.launchMorphTarget)

            // Explicit user selection takes precedence over subsequent DataStore sync emissions
            vm.setHomeStyle(HomeStyle.VIBRA)
            vm.syncInitialHomeStyle(HomeStyle.CLASSIC)
            assertEquals(HomeStyle.VIBRA, vm.state.value.selectedHomeStyle)
        }

    @Test
    fun `launch morph preserves CTA label from WaitingForTarget into Flying`() =
        runTest(testDispatcher) {
            val start = Rect(40f, 1800f, 1040f, 1950f)
            val heroTarget = Rect(880f, 760f, 1040f, 920f)
            val anchors = VibraHomeAnchors().apply { updateHeroPlay(heroTarget) }
            val controller = OnboardingLaunchTransitionController(targetTimeoutMs = 450L)

            controller.launch(
                startBounds = start,
                target = OnboardingMorphTarget.HERO_PLAY,
                reducedMotion = false,
                label = "Let's go",
            )
            val waiting = controller.currentPhase as? OnboardingLaunchPhase.WaitingForTarget
            assertEquals("Let's go", waiting?.label)

            controller.resolveWaitingTarget(anchors = anchors, reducedMotion = false)
            val flying = controller.currentPhase as? OnboardingLaunchPhase.Flying
            assertEquals("Let's go", flying?.label)
        }
}
