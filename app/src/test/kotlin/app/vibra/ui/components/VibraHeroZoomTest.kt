/* Vibra (2026) — GPL-3.0. */
package app.vibra.ui.components

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import app.vibra.ui.motion.VibraHeroZoom
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VibraHeroZoomTest {
    private class TestFrameClock : MonotonicFrameClock {
        private var timeNanos = 0L

        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
            timeNanos += 16_000_000L
            return onFrame(timeNanos)
        }
    }

    private fun createOverscroll(
        thresholdPx: Float = 200f,
        isHeroExpanded: () -> Boolean = { true },
    ): VibraElasticOverscrollState =
        VibraElasticOverscrollState(
            thresholdPx = thresholdPx,
            isHeroExpanded = isHeroExpanded,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + TestFrameClock()),
        )

    @Test
    fun heroZoomUsesTopCenterPivotAndExactRestScale() {
        assertEquals(TransformOrigin(0.5f, 0f), VibraHeroZoom.Origin)
        assertEquals(1f, VibraHeroZoom.scale(pull = 0f, scrollProgress = 0f, reducedMotion = false), 0.0001f)
    }

    @Test
    fun heroZoomDisabledUnderReducedMotion() {
        assertEquals(1f, VibraHeroZoom.scale(pull = 1.5f, scrollProgress = 0.8f, reducedMotion = true), 0.0001f)
        assertEquals(1f, VibraHeroZoom.scale(pull = 0.5f, scrollProgress = 0f, reducedMotion = true), 0.0001f)
    }

    @Test
    fun heroZoomPullAndScrollStayAboveOneAndClamped() {
        // Negative spring bounce or invalid inputs must never shrink full-bleed artwork below 1.0x.
        assertEquals(1f, VibraHeroZoom.scale(pull = -0.3f, scrollProgress = -0.2f, reducedMotion = false), 0.0001f)

        val atHalfPull = VibraHeroZoom.scale(pull = 0.5f, scrollProgress = 0f, reducedMotion = false)
        val atThresholdPull = VibraHeroZoom.scale(pull = 1.0f, scrollProgress = 0f, reducedMotion = false)
        val atMaxPull = VibraHeroZoom.scale(pull = 1.5f, scrollProgress = 0f, reducedMotion = false)
        val pastMaxPull = VibraHeroZoom.scale(pull = 4.0f, scrollProgress = 0f, reducedMotion = false)

        assertTrue(atHalfPull > 1f)
        assertEquals(1f + VibraHeroZoom.PullZoomAtThreshold, atThresholdPull, 0.0001f)
        assertEquals(1f + VibraHeroZoom.MaxPullZoom, atMaxPull, 0.0001f)
        assertEquals(atMaxPull, pastMaxPull, 0.0001f)

        val midScroll = VibraHeroZoom.scale(pull = 0f, scrollProgress = 0.5f, reducedMotion = false)
        val fullScroll = VibraHeroZoom.scale(pull = 0f, scrollProgress = 1.0f, reducedMotion = false)
        assertTrue(midScroll > 1f && midScroll < fullScroll)
        assertEquals(1f + VibraHeroZoom.ScrollZoom, fullScroll, 0.0001f)
    }

    @Test
    fun rubberBandAndInverseRoundTripAccurately() {
        assertEquals(1f, rubberBand(1f), 0.001f)
        for (fraction in listOf(0f, 0.25f, 0.5f, 1.0f, 1.5f, 2.2f)) {
            val mapped = rubberBand(fraction)
            val recovered = inverseRubberBand(mapped)
            assertEquals(fraction, recovered, 0.002f)
        }
    }

    @Test
    fun elasticOverscrollAccumulatesUnwindsAndSpringsBack() =
        runBlocking {
            val state = createOverscroll(thresholdPx = 200f)

            // Drag down 400 px -> rawPull = 200 px -> fraction = 1.0 -> rubberBand(1.0) == 1.0
            val consumedDown = state.nestedScrollConnection.onPostScroll(Offset.Zero, Offset(0f, 400f), NestedScrollSource.UserInput)
            assertEquals(400f, consumedDown.y, 0.01f)
            assertEquals(1f, state.pull, 0.005f)

            // Reverse finger upward 200 px -> rawPull drops to 100 px (fraction 0.5)
            val consumedUp = state.nestedScrollConnection.onPreScroll(Offset(0f, -200f), NestedScrollSource.UserInput)
            assertEquals(-200f, consumedUp.y, 0.01f)
            assertEquals(rubberBand(0.5f), state.pull, 0.005f)

            // Release springs cleanly back to 0f and consumes fling velocity.
            val consumedVel = state.nestedScrollConnection.onPreFling(Velocity(0f, 300f))
            assertEquals(300f, consumedVel.y, 0.01f)
            assertNotNull(state.returnJob)
            state.returnJob?.join()
            assertEquals(0f, state.pull, 0.001f)
        }

    @Test
    fun elasticOverscrollIgnoresCollapsedHeaderSideEffectAndReducedMotion() {
        val collapsed = createOverscroll(isHeroExpanded = { false })
        val c1 = collapsed.nestedScrollConnection.onPostScroll(Offset.Zero, Offset(0f, 300f), NestedScrollSource.UserInput)
        assertEquals(0f, c1.y, 0.01f)
        assertEquals(0f, collapsed.pull, 0.001f)

        val expanded = createOverscroll(isHeroExpanded = { true })
        val c2 = expanded.nestedScrollConnection.onPostScroll(Offset.Zero, Offset(0f, 300f), NestedScrollSource.SideEffect)
        assertEquals(0f, c2.y, 0.01f)
        assertEquals(0f, expanded.pull, 0.001f)

        expanded.reducedMotion = true
        val c3 = expanded.nestedScrollConnection.onPostScroll(Offset.Zero, Offset(0f, 300f), NestedScrollSource.UserInput)
        assertEquals(0f, c3.y, 0.01f)
        assertEquals(0f, expanded.pull, 0.001f)
    }
}
