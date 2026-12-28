/*
 * Vibra (2026) — unit tests for PlayerSkipParallaxMath and neighbour artwork resolution.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import androidx.media3.common.C
import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerSkipParallaxMathTest {
    private val width = 1080f

    @Test
    fun `forward outgoing drifts left with subtle overlap and light dim`() {
        val start = PlayerSkipParallaxMath.outgoingPose(progress = 0f, direction = 1, viewportWidthPx = width)
        val mid = PlayerSkipParallaxMath.outgoingPose(progress = 0.5f, direction = 1, viewportWidthPx = width)
        val end = PlayerSkipParallaxMath.outgoingPose(progress = 1f, direction = 1, viewportWidthPx = width)

        assertEquals(0f, start.translationX, 1e-4f)
        assertEquals(0f, start.dimAlpha, 1e-4f)

        assertEquals(-width * PlayerSkipParallaxMath.OUTGOING_PARALLAX_FRACTION * 0.5f, mid.translationX, 1e-2f)
        assertTrue(mid.dimAlpha in 0.05f..0.12f)

        assertEquals(-width * PlayerSkipParallaxMath.OUTGOING_PARALLAX_FRACTION, end.translationX, 1e-2f)
        assertEquals(PlayerSkipParallaxMath.OUTGOING_MAX_DIM, end.dimAlpha, 1e-4f)
        assertTrue(
            "Overlap should remain subtle (<= 35% of viewport)",
            1f - PlayerSkipParallaxMath.OUTGOING_PARALLAX_FRACTION <= 0.35f,
        )
    }

    @Test
    fun `backward skip is exact horizontal mirror of forward skip`() {
        for (step in 0..20) {
            val p = step / 20f
            val outFwd = PlayerSkipParallaxMath.outgoingPose(p, direction = 1, viewportWidthPx = width)
            val outBack = PlayerSkipParallaxMath.outgoingPose(p, direction = -1, viewportWidthPx = width)
            assertEquals(-outFwd.translationX, outBack.translationX, 1e-3f)
            assertEquals(outFwd.dimAlpha, outBack.dimAlpha, 1e-4f)

            val inFwd = PlayerSkipParallaxMath.incomingPose(p, direction = 1, viewportWidthPx = width)
            val inBack = PlayerSkipParallaxMath.incomingPose(p, direction = -1, viewportWidthPx = width)
            assertEquals(-inFwd.containerTranslationX, inBack.containerTranslationX, 1e-3f)
            assertEquals(inFwd.contentScale, inBack.contentScale, 1e-4f)
        }
    }

    @Test
    fun `incoming starts offscreen with subtle zoom and lands flush at scale 1`() {
        val start = PlayerSkipParallaxMath.incomingPose(progress = 0f, direction = 1, viewportWidthPx = width)
        val end = PlayerSkipParallaxMath.incomingPose(progress = 1f, direction = 1, viewportWidthPx = width)

        assertEquals(width, start.containerTranslationX, 1e-3f)
        assertEquals(PlayerSkipParallaxMath.INCOMING_START_SCALE, start.contentScale, 1e-4f)

        assertEquals(0f, end.containerTranslationX, 1e-3f)
        assertEquals(1f, end.contentScale, 1e-4f)
    }

    @Test
    fun `no gap appears between outgoing and incoming pages at any progress`() {
        for (step in 0..100) {
            val p = step / 100f
            val pose = PlayerSkipParallaxMath.incomingPose(progress = p, direction = 1, viewportWidthPx = width)
            val out = PlayerSkipParallaxMath.outgoingPose(progress = p, direction = 1, viewportWidthPx = width)
            val outgoingRightEdge = width + out.translationX
            val incomingLeftEdge = pose.containerTranslationX
            assertTrue(
                "At p=$p, outgoingRightEdge=$outgoingRightEdge < incomingLeftEdge=$incomingLeftEdge",
                outgoingRightEdge >= incomingLeftEdge - 1e-3f,
            )
            assertTrue("Incoming scale must stay >= 1f", pose.contentScale >= 1f)
        }
    }

    @Test
    fun `reduced motion falls back to flat 1-to-1 slide without zoom or dim`() {
        val out = PlayerSkipParallaxMath.outgoingPose(progress = 0.5f, direction = 1, viewportWidthPx = width, reducedMotion = true)
        val inc = PlayerSkipParallaxMath.incomingPose(progress = 0.5f, direction = 1, viewportWidthPx = width, reducedMotion = true)

        assertEquals(-width * 0.5f, out.translationX, 1e-3f)
        assertEquals(0f, out.dimAlpha, 1e-4f)
        assertEquals(width * 0.5f, inc.containerTranslationX, 1e-3f)
        assertEquals(1f, inc.contentScale, 1e-4f)
    }

    @Test
    fun `swipeProgressAndDirection maps negative offset to forward and clamps progress`() {
        assertEquals(0f to 0, PlayerSkipParallaxMath.swipeProgressAndDirection(0f, width))
        val (pFwd, dirFwd) = PlayerSkipParallaxMath.swipeProgressAndDirection(-540f, width)
        assertEquals(0.5f, pFwd, 1e-4f)
        assertEquals(1, dirFwd)

        val (pBack, dirBack) = PlayerSkipParallaxMath.swipeProgressAndDirection(270f, width)
        assertEquals(0.25f, pBack, 1e-4f)
        assertEquals(-1, dirBack)

        val (pClamped, _) = PlayerSkipParallaxMath.swipeProgressAndDirection(-2000f, width)
        assertEquals(1f, pClamped, 1e-4f)
    }

    @Test
    fun `resolveNeighbourIndices advances neighbours during optimistic forward skip instead of repeating current track`() {
        // Queue: [A (0), B (1), C (2)], ExoPlayer still on A (0) during micro-fade while optimistic skip moved UI to B.
        val (prevIdx, nextIdx) =
            resolveNeighbourIndices(
                currentMediaId = "A",
                previousIndex = C.INDEX_UNSET,
                previousMediaId = null,
                nextIndex = 1,
                nextMediaId = "B",
                activeMediaId = "B",
                previousOf = { idx -> if (idx > 0) idx - 1 else C.INDEX_UNSET },
                nextOf = { idx -> if (idx < 2) idx + 1 else C.INDEX_UNSET },
            )
        assertEquals(0, prevIdx)
        assertEquals(2, nextIdx)
    }

    @Test
    fun `resolveNeighbourIndices shifts neighbours during optimistic backward skip`() {
        // Queue: [A (0), B (1), C (2)], ExoPlayer still on B (1) during micro-fade while optimistic skip moved UI to A.
        val (prevIdx, nextIdx) =
            resolveNeighbourIndices(
                currentMediaId = "B",
                previousIndex = 0,
                previousMediaId = "A",
                nextIndex = 2,
                nextMediaId = "C",
                activeMediaId = "A",
                previousOf = { idx -> if (idx > 0) idx - 1 else C.INDEX_UNSET },
                nextOf = { idx -> if (idx < 2) idx + 1 else C.INDEX_UNSET },
            )
        assertEquals(C.INDEX_UNSET, prevIdx)
        assertEquals(1, nextIdx)
    }

    @Test
    fun `navigationRepeatMode maps REPEAT_MODE_ONE to REPEAT_MODE_OFF so neighbours never self-loop`() {
        assertEquals(Player.REPEAT_MODE_OFF, navigationRepeatMode(Player.REPEAT_MODE_ONE))
        assertEquals(Player.REPEAT_MODE_OFF, navigationRepeatMode(Player.REPEAT_MODE_OFF))
        assertEquals(Player.REPEAT_MODE_ALL, navigationRepeatMode(Player.REPEAT_MODE_ALL))
    }
}
