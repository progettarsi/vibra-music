/*
 * Vibra (2026) — deterministic JVM unit tests for Block 3 (Physicality & Interaction):
 * 1. Miniplayer continuous swipe math (strict axis-locking, ~30% / fling thresholds, rubber-band)
 * 2. Unified VibraGlassToastController (rapid replacement, deterministic dismiss, Undo callback)
 * 3. NowPlayingTrackKey selector isolation from currentPositionMs ticks
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui

import app.cash.turbine.test
import app.vibra.ui.components.NowPlayingTrackKey
import app.vibra.ui.components.VibraGlassToastController
import app.vibra.ui.components.VibraToastMessage
import app.vibra.ui.components.combineNowPlayingTrackKey
import app.vibra.ui.components.selectNowPlayingTrackKey
import app.vibra.ui.dock.MiniPlayerDragAxis
import app.vibra.ui.dock.MiniPlayerGestureMath
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class InteractionBlock3Test {
    // ── 1. Miniplayer Gesture Math ───────────────────────────────────────────────────────────

    @Test
    fun miniPlayerAxisLock_respectsTouchSlopAndLocksStrictly() {
        val slop = 24f

        // Inside touchSlop -> NONE
        assertEquals(MiniPlayerDragAxis.NONE, MiniPlayerGestureMath.lockAxis(dx = 10f, dy = 12f, touchSlopPx = slop))

        // Dominant horizontal past slop -> HORIZONTAL
        assertEquals(MiniPlayerDragAxis.HORIZONTAL, MiniPlayerGestureMath.lockAxis(dx = -30f, dy = 14f, touchSlopPx = slop))
        assertEquals(MiniPlayerDragAxis.HORIZONTAL, MiniPlayerGestureMath.lockAxisAfterSlop(overX = 28f, overY = -20f))

        // Dominant vertical past slop -> VERTICAL
        assertEquals(MiniPlayerDragAxis.VERTICAL, MiniPlayerGestureMath.lockAxis(dx = 12f, dy = -32f, touchSlopPx = slop))
        assertEquals(MiniPlayerDragAxis.VERTICAL, MiniPlayerGestureMath.lockAxisAfterSlop(overX = 10f, overY = -26f))
    }

    @Test
    fun miniPlayerSwipe_commitsAtThirtyPercentWidthOrFastFlingWhenTargetExists() {
        val pillWidth = 600f

        // Below 30% (180px) without fling -> no commit
        assertFalse(
            MiniPlayerGestureMath.isBeyondCommitThreshold(
                offsetPx = -150f,
                pillWidthPx = pillWidth,
                hasTargetInDirection = true,
            ),
        )
        assertFalse(
            MiniPlayerGestureMath.shouldCommitHorizontalSwipe(
                offsetPx = -150f,
                velocityPxPerSec = -400f,
                pillWidthPx = pillWidth,
                hasTargetInDirection = true,
            ),
        )

        // At/beyond 30% (180px) -> commits even with 0 release velocity
        assertTrue(
            MiniPlayerGestureMath.isBeyondCommitThreshold(
                offsetPx = -182f,
                pillWidthPx = pillWidth,
                hasTargetInDirection = true,
            ),
        )
        assertTrue(
            MiniPlayerGestureMath.shouldCommitHorizontalSwipe(
                offsetPx = -182f,
                velocityPxPerSec = 0f,
                pillWidthPx = pillWidth,
                hasTargetInDirection = true,
            ),
        )

        // Short swipe + fast fling in the SAME direction -> commits
        assertTrue(
            MiniPlayerGestureMath.shouldCommitHorizontalSwipe(
                offsetPx = -70f,
                velocityPxPerSec = -1800f,
                pillWidthPx = pillWidth,
                hasTargetInDirection = true,
            ),
        )

        // Short swipe + fast fling in OPPOSITE direction (user changed mind) -> does NOT commit
        assertFalse(
            MiniPlayerGestureMath.shouldCommitHorizontalSwipe(
                offsetPx = -70f,
                velocityPxPerSec = 1800f,
                pillWidthPx = pillWidth,
                hasTargetInDirection = true,
            ),
        )
    }

    @Test
    fun miniPlayerSwipe_appliesRubberBandAndNeverCommitsWhenNoTargetExists() {
        val pillWidth = 600f
        val normalPull =
            MiniPlayerGestureMath.computeHorizontalPull(
                rawDeltaPx = -400f,
                pillWidthPx = pillWidth,
                hasTargetInDirection = true,
            )
        val blockedPull =
            MiniPlayerGestureMath.computeHorizontalPull(
                rawDeltaPx = -400f,
                pillWidthPx = pillWidth,
                hasTargetInDirection = false,
            )
        val extremeBlockedPull =
            MiniPlayerGestureMath.computeHorizontalPull(
                rawDeltaPx = -3000f,
                pillWidthPx = pillWidth,
                hasTargetInDirection = false,
            )

        // Rubber-band must stay dramatically tighter than normal pull and bounded under cap
        assertTrue("Blocked pull should be tighter than normal pull", abs(blockedPull) < abs(normalPull) * 0.45f)
        assertTrue(
            "Extreme blocked pull must stay below rubber-band cap",
            abs(extremeBlockedPull) <= pillWidth * MiniPlayerGestureMath.RUBBER_BAND_WIDTH_FRACTION,
        )

        // Never crosses commit threshold or commits on fling when hasNext/hasPrevious == false
        assertFalse(
            MiniPlayerGestureMath.isBeyondCommitThreshold(
                offsetPx = -250f,
                pillWidthPx = pillWidth,
                hasTargetInDirection = false,
            ),
        )
        assertFalse(
            MiniPlayerGestureMath.shouldCommitHorizontalSwipe(
                offsetPx = -250f,
                velocityPxPerSec = -4000f,
                pillWidthPx = pillWidth,
                hasTargetInDirection = false,
            ),
        )
    }

    @Test
    fun miniPlayerDragAlpha_staysOpaqueAtRestAndAttenuatesSmoothly() {
        val pillWidth = 600f
        assertEquals(1f, MiniPlayerGestureMath.computeDragAlpha(0f, pillWidth), 0.0001f)
        val midAlpha = MiniPlayerGestureMath.computeDragAlpha(-135f, pillWidth)
        assertTrue("Mid-swipe alpha should attenuate between floor and 1f", midAlpha in MiniPlayerGestureMath.MIN_DRAG_ALPHA..0.95f)
        assertEquals(
            MiniPlayerGestureMath.MIN_DRAG_ALPHA,
            MiniPlayerGestureMath.computeDragAlpha(-400f, pillWidth),
            0.0001f,
        )
    }

    // ── 2. Unified VibraGlassToastController ─────────────────────────────────────────────────

    @Test
    fun glassToastController_replacesRapidConsecutiveMessagesAndResetsTimerId() {
        val controller = VibraGlassToastController()
        var firstDismissed = 0
        var secondDismissed = 0

        controller.show(
            text = "Playing next",
            onDismissed = { firstDismissed++ },
        )
        val first = controller.current
        assertNotNull(first)
        assertEquals(VibraToastMessage.DEFAULT_DURATION_MS, first!!.durationMs)

        // Rapid consecutive toast must replace immediately (never stack) and notify superseded dismissal
        controller.show(
            text = "Added to Liked",
            onDismissed = { secondDismissed++ },
        )
        val second = controller.current
        assertNotNull(second)
        assertEquals("Added to Liked", second!!.text)
        assertTrue("Consecutive toast must get a strictly newer id to reset timer", second.id > first.id)
        assertEquals("Superseded toast should trigger onDismissed once", 1, firstDismissed)
        assertEquals(0, secondDismissed)

        // Stale timer firing for first.id must NOT dismiss second
        controller.dismiss(expectedId = first.id)
        assertEquals(second.id, controller.current?.id)
        assertEquals(0, secondDismissed)

        // Matching timer expiration dismisses second cleanly
        controller.dismiss(expectedId = second.id)
        assertNull(controller.current)
        assertEquals(1, secondDismissed)
    }

    @Test
    fun glassToastController_undoActionInvokesCallbackWithoutTriggeringOnDismissed() {
        val controller = VibraGlassToastController()
        var restored = false
        var discarded = false

        controller.show(
            text = "Removed Midnight City",
            actionLabel = "Undo",
            onAction = { restored = true },
            onDismissed = { discarded = true },
        )

        val active = controller.current
        assertNotNull(active)
        assertEquals(VibraToastMessage.UNDO_DURATION_MS, active!!.durationMs)
        assertEquals("Undo", active.actionLabel)

        controller.performAction()

        assertNull(controller.current)
        assertTrue("Undo action must execute", restored)
        assertFalse("onDismissed must NOT execute after Undo action", discarded)
    }

    // ── 3. NowPlayingTrackKey Isolation from currentPositionMs ───────────────────────────────

    private data class FakePlaybackSnapshot(
        val mediaId: String?,
        val isPlaying: Boolean,
        val currentPositionMs: Long,
    )

    @Test
    fun nowPlayingSelector_ignoresCurrentPositionMsTicksAndEmitsOnlyOnIdentityOrPlayChange() =
        runBlocking {
            val stream =
                buildList {
                    // 50 consecutive position ticks on track A while playing -> must collapse to 1 emission
                    for (tick in 0 until 50) {
                        add(FakePlaybackSnapshot(mediaId = "track_A", isPlaying = true, currentPositionMs = tick * 250L))
                    }
                    // Pause on track A -> 2nd emission
                    add(FakePlaybackSnapshot(mediaId = "track_A", isPlaying = false, currentPositionMs = 12_500L))
                    add(FakePlaybackSnapshot(mediaId = "track_A", isPlaying = false, currentPositionMs = 12_500L))
                    // Switch to track B playing + position ticks -> 3rd emission only
                    for (tick in 0 until 20) {
                        add(FakePlaybackSnapshot(mediaId = "track_B", isPlaying = true, currentPositionMs = tick * 250L))
                    }
                }

            val emissions =
                flowOf(*stream.toTypedArray())
                    .selectNowPlayingTrackKey(
                        mediaIdOf = { it.mediaId },
                        isPlayingOf = { it.isPlaying },
                    ).toList()

            assertEquals(
                listOf(
                    NowPlayingTrackKey(mediaId = "track_A", isPlaying = true),
                    NowPlayingTrackKey(mediaId = "track_A", isPlaying = false),
                    NowPlayingTrackKey(mediaId = "track_B", isPlaying = true),
                ),
                emissions,
            )
            assertTrue(emissions.last().isCurrentTrack("track_B"))
            assertFalse(emissions.last().isCurrentTrack("track_A"))
            assertFalse(emissions.last().isCurrentTrack(null))
        }

    @Test
    fun combineNowPlayingTrackKey_deduplicatesRedundantUpdates() =
        runBlocking {
            val mediaIdFlow = MutableStateFlow<String?>("song_1")
            val isPlayingFlow = MutableStateFlow(true)

            combineNowPlayingTrackKey(mediaIdFlow, isPlayingFlow).test {
                assertEquals(NowPlayingTrackKey("song_1", true), awaitItem())

                // Re-emitting identical values produces zero extra emissions
                mediaIdFlow.value = "song_1"
                isPlayingFlow.value = true
                expectNoEvents()

                // Pause emits once
                isPlayingFlow.value = false
                assertEquals(NowPlayingTrackKey("song_1", false), awaitItem())

                // Track change emits once
                mediaIdFlow.value = "song_2"
                assertEquals(NowPlayingTrackKey("song_2", false), awaitItem())

                cancelAndIgnoreRemainingEvents()
            }
        }
}
