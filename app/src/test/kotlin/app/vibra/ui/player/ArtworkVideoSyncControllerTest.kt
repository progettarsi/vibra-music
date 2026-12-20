/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import androidx.media3.common.C
import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtworkVideoSyncControllerTest {
    @Test
    fun buffering_keepsPlayWhenReadyAndDoesNotSeek() {
        val controller = ArtworkVideoSyncController()
        controller.onInitialSeekStarted(nowMs = 1_000L)

        val decision =
            controller.evaluate(
                nowMs = 1_500L,
                active = true,
                mediaMatches = true,
                masterPlaying = true,
                masterSpeed = 1f,
                masterPositionMs = 2_000L,
                videoPositionMs = 500L,
                videoDurationMs = 180_000L,
                videoPlaybackState = Player.STATE_BUFFERING,
                hasFirstFrame = false,
            )

        assertTrue(decision.playWhenReady)
        assertNull(decision.seekToMs)
        assertEquals(1f, decision.playbackSpeed, 1e-4f)
    }

    @Test
    fun moderateLagAfterStart_usesSmoothRateMatchingInsteadOfSeekLoop() {
        val controller = ArtworkVideoSyncController()
        controller.onInitialSeekStarted(nowMs = 1_000L)

        // Video landed 1.2s behind master after initial keyframe decode: must catch up smoothly, never seek.
        val behind =
            controller.evaluate(
                nowMs = 2_000L,
                active = true,
                mediaMatches = true,
                masterPlaying = true,
                masterSpeed = 1f,
                masterPositionMs = 10_000L,
                videoPositionMs = 8_800L,
                videoDurationMs = 180_000L,
                videoPlaybackState = Player.STATE_READY,
                hasFirstFrame = true,
            )

        assertTrue(behind.playWhenReady)
        assertNull(behind.seekToMs)
        assertTrue("Expected slight speedup, got ${behind.playbackSpeed}", behind.playbackSpeed > 1.04f && behind.playbackSpeed <= 1.20f)

        // Once drift shrinks within hysteresis settled band (<= 60ms), speed returns to 1.0x.
        val settled =
            controller.evaluate(
                nowMs = 2_500L,
                active = true,
                mediaMatches = true,
                masterPlaying = true,
                masterSpeed = 1f,
                masterPositionMs = 15_000L,
                videoPositionMs = 14_960L,
                videoDurationMs = 180_000L,
                videoPlaybackState = Player.STATE_READY,
                hasFirstFrame = true,
            )

        assertTrue(settled.playWhenReady)
        assertNull(settled.seekToMs)
        assertEquals(1f, settled.playbackSpeed, 1e-4f)
    }

    @Test
    fun moderateLead_slowsDownSmoothlyInsteadOfFreezing() {
        val controller = ArtworkVideoSyncController()

        val ahead =
            controller.evaluate(
                nowMs = 5_000L,
                active = true,
                mediaMatches = true,
                masterPlaying = true,
                masterSpeed = 1f,
                masterPositionMs = 20_000L,
                videoPositionMs = 21_500L,
                videoDurationMs = 180_000L,
                videoPlaybackState = Player.STATE_READY,
                hasFirstFrame = true,
            )

        assertTrue(ahead.playWhenReady)
        assertNull(ahead.seekToMs)
        assertTrue("Expected gentle slowdown, got ${ahead.playbackSpeed}", ahead.playbackSpeed in 0.82f..0.96f)
    }

    @Test
    fun reopenAfterLongPause_seeksOnceThenEnforcesCooldownAgainstThrashing() {
        val controller = ArtworkVideoSyncController()
        controller.onResume()

        // Reopened 7 seconds behind master: one single hard seek.
        val first =
            controller.evaluate(
                nowMs = 10_000L,
                active = true,
                mediaMatches = true,
                masterPlaying = true,
                masterSpeed = 1f,
                masterPositionMs = 30_000L,
                videoPositionMs = 23_000L,
                videoDurationMs = 180_000L,
                videoPlaybackState = Player.STATE_READY,
                hasFirstFrame = true,
            )

        assertTrue(first.playWhenReady)
        assertNotNull(first.seekToMs)
        assertEquals(30_500L, first.seekToMs)

        // 500ms later still outside soft threshold (e.g. wide keyframe GOP): cooldown blocks repeat seeks.
        val second =
            controller.evaluate(
                nowMs = 10_500L,
                active = true,
                mediaMatches = true,
                masterPlaying = true,
                masterSpeed = 1f,
                masterPositionMs = 30_500L,
                videoPositionMs = 26_000L,
                videoDurationMs = 180_000L,
                videoPlaybackState = Player.STATE_READY,
                hasFirstFrame = true,
            )

        assertTrue(second.playWhenReady)
        assertNull(second.seekToMs)
        assertTrue(second.playbackSpeed > 1.0f)
    }

    @Test
    fun masterDiscontinuity_bypassesCooldownForUserSeek() {
        val controller = ArtworkVideoSyncController()
        controller.onInitialSeekStarted(nowMs = 10_000L)
        controller.onMasterDiscontinuity()

        val decision =
            controller.evaluate(
                nowMs = 10_200L,
                active = true,
                mediaMatches = true,
                masterPlaying = true,
                masterSpeed = 1f,
                masterPositionMs = 95_000L,
                videoPositionMs = 10_000L,
                videoDurationMs = 180_000L,
                videoPlaybackState = Player.STATE_READY,
                hasFirstFrame = true,
            )

        assertTrue(decision.playWhenReady)
        assertEquals(95_500L, decision.seekToMs)
    }

    @Test
    fun shorterVideo_restsOnLastFrame() {
        val controller = ArtworkVideoSyncController()

        val decision =
            controller.evaluate(
                nowMs = 10_000L,
                active = true,
                mediaMatches = true,
                masterPlaying = true,
                masterSpeed = 1f,
                masterPositionMs = 180_000L,
                videoPositionMs = 179_950L,
                videoDurationMs = 180_000L,
                videoPlaybackState = Player.STATE_READY,
                hasFirstFrame = true,
            )

        assertFalse(decision.playWhenReady)
        assertNull(decision.seekToMs)
    }

    @Test
    fun parseContentLengthFromUrl_extractsClenQueryParameter() {
        assertEquals(
            14_235_678L,
            parseContentLengthFromUrl("https://rr1---sn.googlevideo.com/videoplayback?expire=1700000000&clen=14235678&mime=video%2Fmp4"),
        )
        assertEquals(
            999L,
            parseContentLengthFromUrl("https://example.invalid/v?clen=999"),
        )
        assertNull(parseContentLengthFromUrl("https://example.invalid/v?mime=video/mp4"))
        assertNull(parseContentLengthFromUrl("https://example.invalid/v?clen=0"))
    }

    @Test
    fun resolveArtworkVideoLength_setsBoundedLengthForOpenEndedRequest() {
        assertEquals(
            9_000_000L,
            resolveArtworkVideoLength(
                position = 1_000_000L,
                requestedLength = C.LENGTH_UNSET.toLong(),
                knownContentLength = 10_000_000L,
            ),
        )
        assertEquals(
            2_000_000L,
            resolveArtworkVideoLength(
                position = 1_000_000L,
                requestedLength = 2_000_000L,
                knownContentLength = 10_000_000L,
            ),
        )
        assertEquals(
            C.LENGTH_UNSET.toLong(),
            resolveArtworkVideoLength(
                position = 1_000_000L,
                requestedLength = C.LENGTH_UNSET.toLong(),
                knownContentLength = null,
            ),
        )
    }
}
