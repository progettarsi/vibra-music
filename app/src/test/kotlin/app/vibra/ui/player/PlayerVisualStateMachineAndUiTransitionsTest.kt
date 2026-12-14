/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerVisualStateMachineAndUiTransitionsTest {
    @Test
    fun `cover remains displayed until first frame is confirmed for active mediaId`() = runTest {
        val sm = PlayerVisualStateMachine()
        sm.onMediaChanged("track-1")
        sm.onPolicyChanged(ambientAllowed = true, canvasEnabled = true, videoEnabled = true)
        sm.onCanvasAvailability(mediaId = "track-1", available = false, settled = true)
        sm.onVideoAvailability(mediaId = "track-1", available = true)

        assertEquals(PlayerVisualMode.VIDEO, sm.current.desiredMode)
        assertTrue(sm.current.shouldPrepareVideo)
        assertFalse(sm.current.shouldPrepareCanvas)
        assertEquals(PlayerVisualMode.COVER, sm.current.displayedMode)

        sm.onSurfaceLoading("track-1", PlayerVisualMode.VIDEO)
        assertEquals(SurfaceReadiness.LOADING, sm.current.videoReadiness)
        assertEquals(PlayerVisualMode.COVER, sm.current.displayedMode)

        sm.onFirstFrameRendered("track-1", PlayerVisualMode.VIDEO)
        assertEquals(SurfaceReadiness.FIRST_FRAME_READY, sm.current.videoReadiness)
        assertEquals(PlayerVisualMode.VIDEO, sm.current.displayedMode)
    }

    @Test
    fun `rapid mediaId change resets readiness and drops stale callbacks from previous track`() = runTest {
        val sm = PlayerVisualStateMachine()
        sm.onMediaChanged("track-A")
        sm.onCanvasAvailability("track-A", available = true, settled = true)
        sm.onFirstFrameRendered("track-A", PlayerVisualMode.CANVAS)
        assertEquals(PlayerVisualMode.CANVAS, sm.current.displayedMode)

        // Rapid skip A -> B -> C
        sm.onMediaChanged("track-B")
        assertEquals(PlayerVisualMode.COVER, sm.current.displayedMode)
        assertEquals(SurfaceReadiness.IDLE, sm.current.canvasReadiness)
        assertEquals(SurfaceReadiness.IDLE, sm.current.videoReadiness)

        sm.onMediaChanged("track-C")
        sm.onCanvasAvailability("track-C", available = false, settled = true)
        sm.onVideoAvailability("track-C", available = true)

        // Late callbacks from track-A and track-B MUST be ignored
        sm.onFirstFrameRendered("track-A", PlayerVisualMode.VIDEO)
        sm.onSurfaceFailed("track-B", PlayerVisualMode.VIDEO)
        sm.onCanvasAvailability("track-A", available = true, settled = true)

        assertEquals("track-C", sm.current.mediaId)
        assertEquals(SurfaceReadiness.IDLE, sm.current.videoReadiness)
        assertEquals(PlayerVisualMode.COVER, sm.current.displayedMode)
        assertFalse(sm.current.canvasAvailable)

        // Valid callback for track-C succeeds cleanly
        sm.onFirstFrameRendered("track-C", PlayerVisualMode.VIDEO)
        assertEquals(PlayerVisualMode.VIDEO, sm.current.displayedMode)
    }

    @Test
    fun `user toggle respects VIDEO over CANVAS over COVER priority and keeps decoders mutually exclusive`() = runTest {
        val sm = PlayerVisualStateMachine()
        sm.onMediaChanged("mv-with-canvas")
        sm.onCanvasAvailability("mv-with-canvas", available = true, settled = true)
        sm.onVideoAvailability("mv-with-canvas", available = true)

        // AUTO prioritizes Canvas when both exist
        assertEquals(PlayerVisualMode.CANVAS, sm.current.desiredMode)
        assertTrue(sm.current.shouldPrepareCanvas)
        assertFalse(sm.current.shouldPrepareVideo)

        sm.onFirstFrameRendered("mv-with-canvas", PlayerVisualMode.CANVAS)
        assertEquals(PlayerVisualMode.CANVAS, sm.current.displayedMode)

        // User explicitly requests VIDEO -> Canvas pauses immediately, Cover shows until Video first frame
        sm.selectPreference(PlayerVisualPreference.VIDEO)
        assertEquals(PlayerVisualMode.VIDEO, sm.current.desiredMode)
        assertTrue(sm.current.shouldPrepareVideo)
        assertFalse(sm.current.shouldPrepareCanvas)
        assertEquals(PlayerVisualMode.COVER, sm.current.displayedMode)

        sm.onFirstFrameRendered("mv-with-canvas", PlayerVisualMode.VIDEO)
        assertEquals(PlayerVisualMode.VIDEO, sm.current.displayedMode)

        // User switches to COVER -> both decoders stop, displayedMode returns to COVER
        sm.selectPreference(PlayerVisualPreference.COVER)
        assertEquals(PlayerVisualMode.COVER, sm.current.desiredMode)
        assertEquals(PlayerVisualMode.COVER, sm.current.displayedMode)
        assertFalse(sm.current.shouldPrepareVideo)
        assertFalse(sm.current.shouldPrepareCanvas)
    }

    @Test
    fun `decode or network failure falls back silently without blocking Cover or alternate motion surface`() = runTest {
        val sm = PlayerVisualStateMachine()
        sm.onMediaChanged("dual-track")
        sm.onCanvasAvailability("dual-track", available = true, settled = true)
        sm.onVideoAvailability("dual-track", available = true)

        // Canvas fails -> falls back cleanly to Video
        sm.onSurfaceFailed("dual-track", PlayerVisualMode.CANVAS)
        assertEquals(SurfaceReadiness.FAILED, sm.current.canvasReadiness)
        assertEquals(PlayerVisualMode.VIDEO, sm.current.desiredMode)
        assertEquals(PlayerVisualMode.COVER, sm.current.displayedMode)

        // Video renders, then fails mid-playback -> falls back cleanly to Cover
        sm.onFirstFrameRendered("dual-track", PlayerVisualMode.VIDEO)
        assertEquals(PlayerVisualMode.VIDEO, sm.current.displayedMode)

        sm.onSurfaceFailed("dual-track", PlayerVisualMode.VIDEO)
        assertEquals(SurfaceReadiness.FAILED, sm.current.videoReadiness)
        assertEquals(PlayerVisualMode.COVER, sm.current.desiredMode)
        assertEquals(PlayerVisualMode.COVER, sm.current.displayedMode)
        assertFalse(sm.current.shouldPrepareVideo)
        assertFalse(sm.current.shouldPrepareCanvas)
    }

    @Test
    fun `video podcast transitions cleanly from Cover to Video and supports user Cover toggle`() = runTest {
        val sm = PlayerVisualStateMachine()
        sm.onMediaChanged("podcast-ep-42")
        // Podcasts skip Canvas lookup (settled = true, available = false)
        sm.onCanvasAvailability("podcast-ep-42", available = false, settled = true)
        sm.onVideoAvailability("podcast-ep-42", available = true)

        assertEquals(PlayerVisualMode.VIDEO, sm.current.desiredMode)
        assertEquals(PlayerVisualMode.COVER, sm.current.displayedMode)

        sm.onFirstFrameRendered("podcast-ep-42", PlayerVisualMode.VIDEO)
        assertEquals(PlayerVisualMode.VIDEO, sm.current.displayedMode)

        sm.cycleUserMode()
        assertEquals(PlayerVisualMode.COVER, sm.current.desiredMode)
        assertEquals(PlayerVisualMode.COVER, sm.current.displayedMode)
    }

    @Test
    fun `queue edge mask stays strictly disabled during opening and closing to prevent dark bars`() {
        // Opening 0..0.78: list content is hidden, so Offscreen + DstIn mask MUST stay off
        for (p in listOf(0f, 0.10f, 0.35f, 0.71f, 0.72f, 0.78f)) {
            assertFalse(
                "Edge mask must be off during queue opening at p=$p",
                QueueTransitionMath.shouldApplyEdgeMask(
                    openProgress = p,
                    isClosing = false,
                    topEdgeFraction = 1f,
                    bottomEdgeFraction = 1f,
                ),
            )
        }
        // Once queue list is revealed (p >= 0.85) and an edge is active, mask turns on
        assertTrue(
            QueueTransitionMath.shouldApplyEdgeMask(
                openProgress = 0.90f,
                isClosing = false,
                topEdgeFraction = 0f,
                bottomEdgeFraction = 1f,
            ),
        )
        // Even at rest, if neither top nor bottom edge needs fading, skip Offscreen allocation
        assertFalse(
            QueueTransitionMath.shouldApplyEdgeMask(
                openProgress = 1f,
                isClosing = false,
                topEdgeFraction = 0f,
                bottomEdgeFraction = 0f,
            ),
        )
        // Closing <= 0.72: list content is hidden -> mask off
        assertFalse(
            QueueTransitionMath.shouldApplyEdgeMask(
                openProgress = 0.72f,
                isClosing = true,
                topEdgeFraction = 1f,
                bottomEdgeFraction = 1f,
            ),
        )
    }

    @Test
    fun `lyrics opening handoff never renders flying Player title and TopBar title simultaneously`() {
        assertEquals(1f, LyricsTitleTransitionMath.flyingTitleAlpha(0f), 0.0001f)
        assertEquals(0f, LyricsTitleTransitionMath.topBarTitleAlpha(0f), 0.0001f)
        assertEquals(0f, LyricsTitleTransitionMath.flyingTitleAlpha(1f), 0.0001f)
        assertEquals(1f, LyricsTitleTransitionMath.topBarTitleAlpha(1f), 0.0001f)

        for (i in 0..100) {
            val p = i / 100f
            val overlap = LyricsTitleTransitionMath.flyingTitleAlpha(p) * LyricsTitleTransitionMath.topBarTitleAlpha(p)
            assertEquals("Zero simultaneous double-title at p=$p", 0f, overlap, 0.0001f)
        }
    }
}
