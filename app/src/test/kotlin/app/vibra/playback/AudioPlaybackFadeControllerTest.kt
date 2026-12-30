/*
 * Vibra (2026) — unit tests for 1.5s playback audio fade controller and state machine:
 * smooth 1500ms fade-in/fade-out, rapid play/pause mid-fade reversal without clicks/jumps,
 * stop fade-out, buffering wait, live ducking/normalization target tracking, and deterministic restore.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.playback

import kotlin.math.abs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AudioPlaybackFadeControllerTest {
    @Test
    fun fadeInAndFadeOutSpanFull1500MsSmoothlyAndRestoreTargetVolume() =
        runTest {
            val phases = mutableListOf<AudioFadePhase>()
            val fadeInVolumes = mutableListOf<Float>()
            var started = false

            val controller =
                AudioMicroFadeController(
                    scope = this,
                    frameIntervalMs = 50L,
                    clockMs = { testScheduler.currentTime },
                    delayFn = { step -> delay(step) },
                    onPhaseChanged = { phases += it },
                )

            controller.fadeInPlay(
                resolveTargetVolume = { 0.8f },
                applyVolume = { fadeInVolumes += it },
                startPlayback = { started = true },
                durationMs = AudioMicroFadeController.PLAYBACK_FADE_DURATION_MS,
            )

            assertTrue(started)
            assertEquals(AudioFadePhase.FADING_IN, controller.phase)
            assertEquals(0f, fadeInVolumes.first(), 1e-5f)

            // Halfway through 1500ms fade-in (750ms): still active, monotonic rise, below full target.
            testScheduler.advanceTimeBy(750L)
            testScheduler.runCurrent()
            assertTrue(controller.isRunning)
            assertTrue(controller.currentScale in 0.15f..0.40f)
            assertTrue(fadeInVolumes.last() < 0.8f)

            // Complete full 1500ms ramp.
            testScheduler.advanceUntilIdle()
            assertEquals(AudioFadePhase.IDLE, controller.phase)
            assertFalse(controller.isRunning)
            assertEquals(1f, controller.currentScale, 1e-5f)
            assertEquals(0.8f, fadeInVolumes.last(), 1e-5f)
            // Monotonically non-decreasing across the entire fade-in.
            fadeInVolumes.zipWithNext().forEach { (prev, next) ->
                assertTrue("Fade-in must be monotonic: $prev -> $next", next + 1e-5f >= prev)
            }

            // Now fade out to pause over 1500ms.
            val fadeOutVolumes = mutableListOf<Float>()
            var paused = false
            controller.fadeOutAndPause(
                resolveTargetVolume = { 0.8f },
                applyVolume = { fadeOutVolumes += it },
                onFadeOutComplete = { paused = true },
                durationMs = AudioMicroFadeController.PLAYBACK_FADE_DURATION_MS,
            )

            assertEquals(AudioFadePhase.FADING_OUT_TO_PAUSE, controller.phase)
            assertTrue(controller.isFadingOutToPauseOrStop)

            testScheduler.advanceTimeBy(750L)
            testScheduler.runCurrent()
            assertFalse("Pause must not execute before 1500ms fade-out completes", paused)
            assertTrue(controller.currentScale in 0.15f..0.40f)

            testScheduler.advanceUntilIdle()
            assertTrue(paused)
            assertEquals(AudioFadePhase.IDLE, controller.phase)
            assertFalse(controller.isRunning)
            assertEquals(1f, controller.currentScale, 1e-5f)
            // Must reach 0 before pause, then deterministically restore 0.8f so player is never left muted.
            assertTrue(fadeOutVolumes.any { it <= 1e-4f })
            assertEquals(0.8f, fadeOutVolumes.last(), 1e-5f)
            assertEquals(
                listOf(
                    AudioFadePhase.FADING_IN,
                    AudioFadePhase.IDLE,
                    AudioFadePhase.FADING_OUT_TO_PAUSE,
                    AudioFadePhase.IDLE,
                ),
                phases,
            )
        }

    @Test
    fun rapidToggleDuringFadeOutReversesFromCurrentScaleWithoutDropToZeroOrPause() =
        runTest {
            val applied = mutableListOf<Float>()
            var pausedCount = 0
            var playCalls = 0

            val controller =
                AudioMicroFadeController(
                    scope = this,
                    frameIntervalMs = 50L,
                    clockMs = { testScheduler.currentTime },
                    delayFn = { step -> delay(step) },
                )

            controller.fadeOutAndPause(
                resolveTargetVolume = { 1f },
                applyVolume = { applied += it },
                onFadeOutComplete = { pausedCount++ },
                durationMs = AudioMicroFadeController.PLAYBACK_FADE_DURATION_MS,
            )

            // Advance 450ms into the 1500ms fade-out.
            testScheduler.advanceTimeBy(450L)
            testScheduler.runCurrent()
            val scaleAtReversal = controller.currentScale
            assertTrue("Expected mid-fade-out scale in (0.3, 0.7), got $scaleAtReversal", scaleAtReversal in 0.3f..0.7f)

            val countBeforeReversal = applied.size
            controller.fadeInPlay(
                resolveTargetVolume = { 1f },
                applyVolume = { applied += it },
                startPlayback = { playCalls++ },
                durationMs = AudioMicroFadeController.PLAYBACK_FADE_DURATION_MS,
                startFromCurrentScaleIfActive = true,
            )

            assertEquals(AudioFadePhase.FADING_IN, controller.phase)
            assertEquals(1, playCalls)
            assertEquals(scaleAtReversal, controller.currentScale, 1e-4f)

            testScheduler.advanceUntilIdle()

            // Pending pause must have been cancelled.
            assertEquals(0, pausedCount)
            assertEquals(AudioFadePhase.IDLE, controller.phase)
            assertEquals(1f, applied.last(), 1e-5f)

            // No frame after reversal may drop below the reversal point (zero click/drop-to-0).
            val postReversal = applied.subList(countBeforeReversal, applied.size)
            assertTrue(postReversal.isNotEmpty())
            assertTrue(
                "Expected no drop below reversal volume $scaleAtReversal, got min=${postReversal.min()}",
                postReversal.all { it + 1e-4f >= scaleAtReversal },
            )
            postReversal.zipWithNext().forEach { (prev, next) ->
                assertTrue("Expected smooth rise after reversal: $prev -> $next", next + 1e-4f >= prev)
            }
        }

    @Test
    fun rapidPauseDuringFadeInFadesOutFromCurrentScaleWithoutSpikeToFullVolume() =
        runTest {
            val applied = mutableListOf<Float>()
            var paused = false

            val controller =
                AudioMicroFadeController(
                    scope = this,
                    frameIntervalMs = 50L,
                    clockMs = { testScheduler.currentTime },
                    delayFn = { step -> delay(step) },
                )

            controller.fadeInPlay(
                resolveTargetVolume = { 1f },
                applyVolume = { applied += it },
                startPlayback = {},
                durationMs = AudioMicroFadeController.PLAYBACK_FADE_DURATION_MS,
            )

            // Advance 600ms into fade-in (scale = (0.4)^2 = 0.16).
            testScheduler.advanceTimeBy(600L)
            testScheduler.runCurrent()
            val scaleAtPause = controller.currentScale
            assertTrue("Expected scale ~0.16, got $scaleAtPause", scaleAtPause in 0.10f..0.25f)

            val beforePauseCount = applied.size
            controller.fadeOutAndPause(
                resolveTargetVolume = { 1f },
                applyVolume = { applied += it },
                onFadeOutComplete = { paused = true },
                durationMs = AudioMicroFadeController.PLAYBACK_FADE_DURATION_MS,
            )

            testScheduler.advanceUntilIdle()
            assertTrue(paused)
            assertEquals(1f, applied.last(), 1e-5f)

            // Before the final restore-after-pause sample, volume must never spike above scaleAtPause.
            val fadeOutRampOnly = applied.subList(beforePauseCount, applied.size - 1)
            assertTrue(fadeOutRampOnly.isNotEmpty())
            assertTrue(
                "Expected no spike above $scaleAtPause during fade-out, got max=${fadeOutRampOnly.max()}",
                fadeOutRampOnly.all { it <= scaleAtPause + 1e-4f },
            )
            assertEquals(0f, fadeOutRampOnly.last(), 1e-4f)
        }

    @Test
    fun repeatedRapidPlayPauseTogglesEndCleanlyWithoutStuckVolume() =
        runTest {
            var pauseCount = 0
            var lastVolume = 1f

            val controller =
                AudioMicroFadeController(
                    scope = this,
                    frameIntervalMs = 25L,
                    clockMs = { testScheduler.currentTime },
                    delayFn = { step -> delay(step) },
                )

            // Alternate pause -> play -> pause -> play -> pause every 150ms.
            controller.fadeOutAndPause(
                resolveTargetVolume = { 0.9f },
                applyVolume = { lastVolume = it },
                onFadeOutComplete = { pauseCount++ },
                durationMs = AudioMicroFadeController.PLAYBACK_FADE_DURATION_MS,
            )
            testScheduler.advanceTimeBy(150L)
            testScheduler.runCurrent()

            controller.fadeInPlay(
                resolveTargetVolume = { 0.9f },
                applyVolume = { lastVolume = it },
                startPlayback = {},
                durationMs = AudioMicroFadeController.PLAYBACK_FADE_DURATION_MS,
                startFromCurrentScaleIfActive = true,
            )
            testScheduler.advanceTimeBy(150L)
            testScheduler.runCurrent()

            controller.fadeOutAndPause(
                resolveTargetVolume = { 0.9f },
                applyVolume = { lastVolume = it },
                onFadeOutComplete = { pauseCount++ },
                durationMs = AudioMicroFadeController.PLAYBACK_FADE_DURATION_MS,
            )
            testScheduler.advanceTimeBy(150L)
            testScheduler.runCurrent()

            controller.fadeInPlay(
                resolveTargetVolume = { 0.9f },
                applyVolume = { lastVolume = it },
                startPlayback = {},
                durationMs = AudioMicroFadeController.PLAYBACK_FADE_DURATION_MS,
                startFromCurrentScaleIfActive = true,
            )
            testScheduler.advanceTimeBy(150L)
            testScheduler.runCurrent()

            controller.fadeOutAndPause(
                resolveTargetVolume = { 0.9f },
                applyVolume = { lastVolume = it },
                onFadeOutComplete = { pauseCount++ },
                durationMs = AudioMicroFadeController.PLAYBACK_FADE_DURATION_MS,
            )

            testScheduler.advanceUntilIdle()
            assertEquals(1, pauseCount)
            assertEquals(AudioFadePhase.IDLE, controller.phase)
            assertEquals(0.9f, lastVolume, 1e-5f)
        }

    @Test
    fun fadeOutAndStopUpgradesFromPauseFadeOutWithoutJumpAndRestoresVolume() =
        runTest {
            var pauseCalled = false
            var stopCalled = false
            val volumes = mutableListOf<Float>()

            val controller =
                AudioMicroFadeController(
                    scope = this,
                    frameIntervalMs = 50L,
                    clockMs = { testScheduler.currentTime },
                    delayFn = { step -> delay(step) },
                )

            // Double pause is idempotent.
            controller.fadeOutAndPause(
                resolveTargetVolume = { 1f },
                applyVolume = { volumes += it },
                onFadeOutComplete = { pauseCalled = true },
                durationMs = AudioMicroFadeController.PLAYBACK_FADE_DURATION_MS,
            )
            testScheduler.advanceTimeBy(300L)
            testScheduler.runCurrent()
            val scaleBeforeDuplicate = controller.currentScale
            controller.fadeOutAndPause(
                resolveTargetVolume = { 1f },
                applyVolume = { volumes += it },
                onFadeOutComplete = { pauseCalled = true },
                durationMs = AudioMicroFadeController.PLAYBACK_FADE_DURATION_MS,
            )
            assertEquals(scaleBeforeDuplicate, controller.currentScale, 1e-5f)

            // Upgrading from pause fade-out to stop fade-out keeps current scale without jumping up.
            val beforeStopIndex = volumes.size
            controller.fadeOutAndStop(
                resolveTargetVolume = { 1f },
                applyVolume = { volumes += it },
                onFadeOutComplete = { stopCalled = true },
                durationMs = AudioMicroFadeController.PLAYBACK_FADE_DURATION_MS,
            )
            assertEquals(AudioFadePhase.FADING_OUT_TO_STOP, controller.phase)

            testScheduler.advanceUntilIdle()
            assertFalse(pauseCalled)
            assertTrue(stopCalled)
            assertEquals(AudioFadePhase.IDLE, controller.phase)
            assertEquals(1f, volumes.last(), 1e-5f)
            val stopRamp = volumes.subList(beforeStopIndex, volumes.size - 1)
            assertTrue(stopRamp.all { it <= scaleBeforeDuplicate + 1e-4f })
        }

    @Test
    fun fadeInWaitsForBufferingBeforeStartingRampAndRestoresVolumeIfAborted() =
        runTest {
            val readyGate = CompletableDeferred<Boolean>()
            val volumes = mutableListOf<Float>()

            val controller =
                AudioMicroFadeController(
                    scope = this,
                    frameIntervalMs = 50L,
                    clockMs = { testScheduler.currentTime },
                    delayFn = { step -> delay(step) },
                )

            controller.fadeInPlay(
                resolveTargetVolume = { 0.75f },
                applyVolume = { volumes += it },
                startPlayback = {},
                durationMs = AudioMicroFadeController.PLAYBACK_FADE_DURATION_MS,
                awaitPlaybackReady = { readyGate.await() },
            )

            assertEquals(AudioFadePhase.WAITING_FOR_PLAYBACK, controller.phase)
            assertEquals(0f, volumes.last(), 1e-5f)

            // Even after 2000ms of buffering, volume remains muted and ramp hasn't elapsed yet.
            testScheduler.advanceTimeBy(2_000L)
            testScheduler.runCurrent()
            assertEquals(AudioFadePhase.WAITING_FOR_PLAYBACK, controller.phase)
            assertEquals(0f, controller.currentScale, 1e-5f)
            assertEquals(0f, volumes.last(), 1e-5f)

            // Audio starts playing -> full 1500ms fade-in runs now.
            readyGate.complete(true)
            testScheduler.advanceTimeBy(750L)
            testScheduler.runCurrent()
            assertEquals(AudioFadePhase.FADING_IN, controller.phase)
            assertTrue(controller.currentScale in 0.15f..0.40f)

            testScheduler.advanceUntilIdle()
            assertEquals(AudioFadePhase.IDLE, controller.phase)
            assertEquals(0.75f, volumes.last(), 1e-5f)

            // Now verify abort while waiting for buffering restores target volume deterministically.
            val failGate = CompletableDeferred<Boolean>()
            volumes.clear()
            controller.fadeInPlay(
                resolveTargetVolume = { 0.75f },
                applyVolume = { volumes += it },
                startPlayback = {},
                durationMs = AudioMicroFadeController.PLAYBACK_FADE_DURATION_MS,
                awaitPlaybackReady = { failGate.await() },
            )
            assertEquals(AudioFadePhase.WAITING_FOR_PLAYBACK, controller.phase)
            assertEquals(0f, volumes.last(), 1e-5f)

            failGate.complete(false)
            testScheduler.advanceUntilIdle()
            assertEquals(AudioFadePhase.IDLE, controller.phase)
            assertEquals(1f, controller.currentScale, 1e-5f)
            assertEquals(0.75f, volumes.last(), 1e-5f)
        }

    @Test
    fun dynamicDuckingAndNormalizationChangesApplyCleanlyMidFade() =
        runTest {
            var targetVolume = 0.9f
            var lastVolume = 0.9f

            val controller =
                AudioMicroFadeController(
                    scope = this,
                    frameIntervalMs = 50L,
                    clockMs = { testScheduler.currentTime },
                    delayFn = { step -> delay(step) },
                )

            controller.fadeInPlay(
                resolveTargetVolume = { targetVolume },
                applyVolume = { lastVolume = it },
                startPlayback = {},
                durationMs = AudioMicroFadeController.PLAYBACK_FADE_DURATION_MS,
            )

            testScheduler.advanceTimeBy(750L)
            testScheduler.runCurrent()
            // Ducking arrives mid-fade (e.g. 0.9f * 0.2f = 0.18f).
            targetVolume = 0.18f
            testScheduler.advanceTimeBy(100L)
            testScheduler.runCurrent()
            assertTrue("Expected ducked volume <= 0.18f, got $lastVolume", lastVolume <= 0.18f + 1e-4f)

            // Complete fade while still ducked -> ends at exact ducked level.
            testScheduler.advanceUntilIdle()
            assertEquals(0.18f, lastVolume, 1e-5f)
        }

    @Test
    fun cancelAndReleasedScopeRestoreVolumeWithoutLeavingMutedState() =
        runTest {
            var restored = false
            var lastVolume = 1f

            val controller =
                AudioMicroFadeController(
                    scope = this,
                    frameIntervalMs = 50L,
                    clockMs = { testScheduler.currentTime },
                    delayFn = { step -> delay(step) },
                )

            controller.fadeOutAndPause(
                resolveTargetVolume = { 0.7f },
                applyVolume = { lastVolume = it },
                onFadeOutComplete = { error("Cancelled fade-out must not fire pause") },
                durationMs = AudioMicroFadeController.PLAYBACK_FADE_DURATION_MS,
            )
            testScheduler.advanceTimeBy(500L)
            testScheduler.runCurrent()
            assertTrue(lastVolume < 0.7f)

            controller.cancel {
                restored = true
                lastVolume = 0.7f
            }
            testScheduler.advanceUntilIdle()

            assertTrue(restored)
            assertEquals(AudioFadePhase.IDLE, controller.phase)
            assertFalse(controller.isRunning)
            assertEquals(1f, controller.currentScale, 1e-5f)
            assertEquals(0.7f, lastVolume, 1e-5f)

            // Cancelled scope (player released) must execute action and restore volume synchronously without hanging.
            val deadScope = CoroutineScope(SupervisorJob())
            deadScope.cancel()
            val deadController = AudioMicroFadeController(scope = deadScope)
            var startedOnDead = false
            var deadVolume = 0f
            deadController.fadeInPlay(
                resolveTargetVolume = { 0.65f },
                applyVolume = { deadVolume = it },
                startPlayback = { startedOnDead = true },
                durationMs = AudioMicroFadeController.PLAYBACK_FADE_DURATION_MS,
            )
            assertTrue(startedOnDead)
            assertEquals(AudioFadePhase.IDLE, deadController.phase)
            assertTrue(abs(deadVolume - 0.65f) < 1e-5f)
        }

    @Test
    fun clampPlaybackFadeDurationMsEnforces0_2sTo2_0sRangeAndCustomDurationWorks() =
        runTest {
            assertEquals(200L, AudioMicroFadeController.clampPlaybackFadeDurationMs(0.2f))
            assertEquals(1_500L, AudioMicroFadeController.clampPlaybackFadeDurationMs(1.5f))
            assertEquals(2_000L, AudioMicroFadeController.clampPlaybackFadeDurationMs(2.0f))
            assertEquals(200L, AudioMicroFadeController.clampPlaybackFadeDurationMs(0f))
            assertEquals(200L, AudioMicroFadeController.clampPlaybackFadeDurationMs(-1f))
            assertEquals(2_000L, AudioMicroFadeController.clampPlaybackFadeDurationMs(5.0f))
            assertEquals(1_500L, AudioMicroFadeController.clampPlaybackFadeDurationMs(Float.NaN))
            assertEquals(1_500L, AudioMicroFadeController.clampPlaybackFadeDurationMs(Float.POSITIVE_INFINITY))

            // Verify a 200ms custom fade completes within 200ms and a 2000ms custom fade stays active at 1500ms.
            val controller =
                AudioMicroFadeController(
                    scope = this,
                    frameIntervalMs = 50L,
                    clockMs = { testScheduler.currentTime },
                    delayFn = { step -> delay(step) },
                )

            var lastVolume = 0f
            controller.fadeInPlay(
                resolveTargetVolume = { 1f },
                applyVolume = { lastVolume = it },
                startPlayback = {},
                durationMs = AudioMicroFadeController.clampPlaybackFadeDurationMs(0.2f),
            )
            testScheduler.advanceTimeBy(200L)
            testScheduler.runCurrent()
            assertEquals(AudioFadePhase.IDLE, controller.phase)
            assertEquals(1f, lastVolume, 1e-5f)

            var paused = false
            controller.fadeOutAndPause(
                resolveTargetVolume = { 1f },
                applyVolume = { lastVolume = it },
                onFadeOutComplete = { paused = true },
                durationMs = AudioMicroFadeController.clampPlaybackFadeDurationMs(2.0f),
            )
            testScheduler.advanceTimeBy(1_500L)
            testScheduler.runCurrent()
            assertTrue("2.0s fade-out should still be running at 1.5s", controller.isRunning)
            assertFalse(paused)
            testScheduler.advanceUntilIdle()
            assertTrue(paused)
            assertEquals(1f, lastVolume, 1e-5f)
        }
}
