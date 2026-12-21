/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import androidx.media3.common.C
import androidx.media3.common.Player
import moe.rukamori.archivetune.playback.stream.ArtworkVideoVariant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtworkVideoQualityTest {
    private val variants =
        listOf(
            ArtworkVideoVariant("https://example.invalid/240", "video/mp4", 426, 240, bitrate = 220_000, fps = 30),
            ArtworkVideoVariant("https://example.invalid/480", "video/mp4", 854, 480, bitrate = 900_000, fps = 30),
            ArtworkVideoVariant("https://example.invalid/720", "video/mp4", 1280, 720, bitrate = 1_800_000, fps = 30),
        )

    @Test
    fun healthMonitor_keepsCoverVisibleDuringLowFpsStart() {
        val monitor = ArtworkVideoHealthMonitor()
        // Simulate 2 fps stuttering for 6 seconds: must NEVER reveal video.
        var now = 1_000L
        repeat(12) {
            monitor.onFrameRendered(now)
            val snap =
                monitor.evaluate(
                    nowMs = now,
                    active = true,
                    mediaMatches = true,
                    seekInFlight = false,
                    masterPlaying = true,
                    absDriftMs = 50L,
                    bufferedAheadMs = 4_000L,
                    videoPositionMs = 5_000L,
                    videoDurationMs = 180_000L,
                    videoPlaybackState = Player.STATE_READY,
                )
            assertFalse("Cover must stay visible at 2 fps (t=$now)", snap.isHealthy)
            now += 500L
        }
    }

    @Test
    fun healthMonitor_revealsOnlyAfterSustainedSmoothCadenceAndBuffer() {
        val monitor = ArtworkVideoHealthMonitor()
        // Feed 15 frames at 24 fps (41ms apart = ~574ms span) with insufficient buffer -> stays hidden.
        var now = 1_000L
        repeat(15) {
            monitor.onFrameRendered(now)
            now += 41L
        }
        val lowBuffer =
            monitor.evaluate(
                nowMs = now - 41L,
                active = true,
                mediaMatches = true,
                seekInFlight = false,
                masterPlaying = true,
                absDriftMs = 80L,
                bufferedAheadMs = 500L,
                videoPositionMs = 3_000L,
                videoDurationMs = 180_000L,
                videoPlaybackState = Player.STATE_READY,
            )
        assertFalse(lowBuffer.isHealthy)

        // Once buffer is healthy (>= 1.8s) and cadence is >= 18 fps, video dissolves in.
        val smooth =
            monitor.evaluate(
                nowMs = now - 41L,
                active = true,
                mediaMatches = true,
                seekInFlight = false,
                masterPlaying = true,
                absDriftMs = 80L,
                bufferedAheadMs = 2_500L,
                videoPositionMs = 3_000L,
                videoDurationMs = 180_000L,
                videoPlaybackState = Player.STATE_READY,
            )
        assertTrue("Expected smooth 24fps playback to reveal, fps=${smooth.measuredFps}", smooth.isHealthy)
        assertEquals(VideoHealthFailure.NONE, smooth.failure)
    }

    @Test
    fun healthMonitor_worksAt60FpsWithoutRingBufferTruncation() {
        val monitor = ArtworkVideoHealthMonitor()
        var now = 2_000L
        repeat(35) {
            monitor.onFrameRendered(now)
            now += 16L
        }
        val smooth60 =
            monitor.evaluate(
                nowMs = now - 16L,
                active = true,
                mediaMatches = true,
                seekInFlight = false,
                masterPlaying = true,
                absDriftMs = 40L,
                bufferedAheadMs = 3_000L,
                videoPositionMs = 2_000L,
                videoDurationMs = 180_000L,
                videoPlaybackState = Player.STATE_READY,
            )
        assertTrue("60fps playback must pass warmup gate, fps=${smooth60.measuredFps}", smooth60.isHealthy)
    }

    @Test
    fun healthMonitor_demotesImmediatelyOnFrameStallOrBufferingStall() {
        val monitor = ArtworkVideoHealthMonitor()
        var now = 1_000L
        repeat(16) {
            monitor.onFrameRendered(now)
            now += 33L
        }
        val revealed =
            monitor.evaluate(
                nowMs = now - 33L,
                active = true,
                mediaMatches = true,
                seekInFlight = false,
                masterPlaying = true,
                absDriftMs = 40L,
                bufferedAheadMs = 3_000L,
                videoPositionMs = 5_000L,
                videoDurationMs = 180_000L,
                videoPlaybackState = Player.STATE_READY,
            )
        assertTrue(revealed.isHealthy)

        // No frame rendered for 420ms -> demote immediately back to cover with FRAME_STALL.
        val stalled =
            monitor.evaluate(
                nowMs = now - 33L + 420L,
                active = true,
                mediaMatches = true,
                seekInFlight = false,
                masterPlaying = true,
                absDriftMs = 40L,
                bufferedAheadMs = 3_000L,
                videoPositionMs = 5_420L,
                videoDurationMs = 180_000L,
                videoPlaybackState = Player.STATE_READY,
            )
        assertFalse(stalled.isHealthy)
        assertEquals(VideoHealthFailure.FRAME_STALL, stalled.failure)
    }

    @Test
    fun healthMonitor_keepsPausedVideoWithoutFlickerAndResumesCleanly() {
        val monitor = ArtworkVideoHealthMonitor()
        var now = 1_000L
        repeat(16) {
            monitor.onFrameRendered(now)
            now += 33L
        }
        val lastFrame = now - 33L
        assertTrue(
            monitor
                .evaluate(
                    nowMs = lastFrame,
                    active = true,
                    mediaMatches = true,
                    seekInFlight = false,
                    masterPlaying = true,
                    absDriftMs = 20L,
                    bufferedAheadMs = 3_000L,
                    videoPositionMs = 5_000L,
                    videoDurationMs = 180_000L,
                    videoPlaybackState = Player.STATE_READY,
                ).isHealthy,
        )

        // User pauses for 10 seconds -> stays visible on paused frame without flashing cover.
        val paused =
            monitor.evaluate(
                nowMs = lastFrame + 10_000L,
                active = true,
                mediaMatches = true,
                seekInFlight = false,
                masterPlaying = false,
                absDriftMs = 20L,
                bufferedAheadMs = 3_000L,
                videoPositionMs = 5_000L,
                videoDurationMs = 180_000L,
                videoPlaybackState = Player.STATE_READY,
            )
        assertTrue(paused.isHealthy)

        // User resumes -> grace window prevents false stall before first resumed frame lands.
        val resumed =
            monitor.evaluate(
                nowMs = lastFrame + 10_100L,
                active = true,
                mediaMatches = true,
                seekInFlight = false,
                masterPlaying = true,
                absDriftMs = 20L,
                bufferedAheadMs = 3_000L,
                videoPositionMs = 5_100L,
                videoDurationMs = 180_000L,
                videoPlaybackState = Player.STATE_READY,
            )
        assertTrue(resumed.isHealthy)
    }

    @Test
    fun qualityController_startsAtTier0AndUpgradesOnlyWithHeadroomAndStability() {
        val controller = ArtworkVideoQualityController(variants)
        assertEquals(0, controller.currentTier)

        controller.onActiveHealth(nowMs = 1_000L, isHealthy = true, failure = VideoHealthFailure.NONE)

        // Too early (only 1s smooth) -> no upgrade.
        assertEquals(
            QualityAction.None,
            controller.evaluateUpgrade(
                nowMs = 2_000L,
                allowUpgrades = true,
                activeHealthy = true,
                masterPlaying = true,
                activeBufferAheadMs = 6_000L,
                remainingTrackMs = 120_000L,
                estimatedBitrateBps = 5_000_000L,
            ),
        )

        // Stable 4s, but weak bandwidth (1.2 Mbps < 2.2 * 900 kbps = 1.98 Mbps) -> no upgrade.
        assertEquals(
            QualityAction.None,
            controller.evaluateUpgrade(
                nowMs = 5_000L,
                allowUpgrades = true,
                activeHealthy = true,
                masterPlaying = true,
                activeBufferAheadMs = 6_000L,
                remainingTrackMs = 120_000L,
                estimatedBitrateBps = 1_200_000L,
            ),
        )

        // Stable 4s with strong bandwidth (5 Mbps) -> starts pre-warming tier 1 (480p).
        assertEquals(
            QualityAction.StartPrewarm(1),
            controller.evaluateUpgrade(
                nowMs = 5_000L,
                allowUpgrades = true,
                activeHealthy = true,
                masterPlaying = true,
                activeBufferAheadMs = 6_000L,
                remainingTrackMs = 120_000L,
                estimatedBitrateBps = 5_000_000L,
            ),
        )

        // Standby ready & synced within 150ms -> commits seamless swap.
        assertEquals(
            QualityAction.CommitSwap(1),
            controller.evaluateStandby(
                nowMs = 6_200L,
                standbyHealthy = true,
                standbyAbsDriftMs = 60L,
                standbyFailed = false,
            ),
        )
        controller.onSwapCompleted(nowMs = 6_450L)
        assertEquals(1, controller.currentTier)
    }

    @Test
    fun qualityController_latchesCeilingOnDegradationToPreventPingPong() {
        val controller = ArtworkVideoQualityController(variants)
        controller.onActiveHealth(nowMs = 1_000L, isHealthy = true, failure = VideoHealthFailure.NONE)
        assertEquals(
            QualityAction.StartPrewarm(1),
            controller.evaluateUpgrade(
                nowMs = 5_000L,
                allowUpgrades = true,
                activeHealthy = true,
                masterPlaying = true,
                activeBufferAheadMs = 6_000L,
                remainingTrackMs = 120_000L,
                estimatedBitrateBps = 8_000_000L,
            ),
        )
        assertEquals(
            QualityAction.CommitSwap(1),
            controller.evaluateStandby(nowMs = 6_000L, standbyHealthy = true, standbyAbsDriftMs = 40L, standbyFailed = false),
        )
        controller.onSwapCompleted(nowMs = 6_250L)
        assertEquals(1, controller.currentTier)

        // Tier 1 later suffers a frame stall -> steps back to tier 0 and latches maxAllowedTier = 0.
        assertEquals(
            QualityAction.StepDownTo(0),
            controller.onActiveHealth(nowMs = 9_000L, isHealthy = false, failure = VideoHealthFailure.FRAME_STALL),
        )
        assertEquals(0, controller.currentTier)
        assertEquals(0, controller.maxAllowedTier)

        // Even after recovering smoothly for 20s with 50 Mbps, it NEVER jumps back up (zero ping-pong).
        controller.onActiveHealth(nowMs = 10_000L, isHealthy = true, failure = VideoHealthFailure.NONE)
        assertEquals(
            QualityAction.None,
            controller.evaluateUpgrade(
                nowMs = 30_000L,
                allowUpgrades = true,
                activeHealthy = true,
                masterPlaying = true,
                activeBufferAheadMs = 10_000L,
                remainingTrackMs = 90_000L,
                estimatedBitrateBps = 50_000_000L,
            ),
        )
    }

    @Test
    fun qualityController_abortsStandbyTimeoutAndLocksCurrentTier() {
        val controller = ArtworkVideoQualityController(variants)
        controller.onActiveHealth(nowMs = 1_000L, isHealthy = true, failure = VideoHealthFailure.NONE)
        assertEquals(
            QualityAction.StartPrewarm(1),
            controller.evaluateUpgrade(
                nowMs = 5_000L,
                allowUpgrades = true,
                activeHealthy = true,
                masterPlaying = true,
                activeBufferAheadMs = 6_000L,
                remainingTrackMs = 120_000L,
                estimatedBitrateBps = 6_000_000L,
            ),
        )

        // Standby fails to become smooth within 8s -> aborts silently and caps at tier 0.
        assertEquals(
            QualityAction.AbortStandby,
            controller.evaluateStandby(nowMs = 13_100L, standbyHealthy = false, standbyAbsDriftMs = 400L, standbyFailed = false),
        )
        assertEquals(0, controller.currentTier)
        assertEquals(0, controller.maxAllowedTier)
    }

    @Test
    fun qualityController_skipsUpgradeNearTrackEnd() {
        val controller = ArtworkVideoQualityController(variants)
        controller.onActiveHealth(nowMs = 1_000L, isHealthy = true, failure = VideoHealthFailure.NONE)

        assertEquals(
            QualityAction.None,
            controller.evaluateUpgrade(
                nowMs = 6_000L,
                allowUpgrades = true,
                activeHealthy = true,
                masterPlaying = true,
                activeBufferAheadMs = 6_000L,
                remainingTrackMs = 10_000L,
                estimatedBitrateBps = 20_000_000L,
            ),
        )
    }

    @Test
    fun bandwidthEstimator_ignoresTinyProbesAndTracksChunkThroughput() {
        val estimator = ArtworkVideoBandwidthEstimator()
        // Tiny 2 KB header read -> ignored.
        estimator.onTransferStart(1_000L)
        estimator.onBytesTransferred(1_010L, 2_048)
        estimator.onTransferEnd(1_010L)
        assertEquals(0L, estimator.estimatedBitrateBps)

        // Real 512 KB video chunk in 500ms -> ~8.19 Mbps.
        estimator.onTransferStart(2_000L)
        estimator.onBytesTransferred(2_500L, 512 * 1024)
        estimator.onTransferEnd(2_500L)
        assertTrue(
            "Expected ~8 Mbps estimate, got ${estimator.estimatedBitrateBps}",
            estimator.estimatedBitrateBps in 7_500_000L..9_000_000L,
        )
    }
}
