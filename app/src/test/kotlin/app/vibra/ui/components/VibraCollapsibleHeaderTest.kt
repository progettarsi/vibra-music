/* Vibra (2026) — GPL-3.0. */
package app.vibra.ui.components

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class VibraCollapsibleHeaderTest {
    private class TestFrameClock : MonotonicFrameClock {
        private var timeNanos = 0L

        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
            timeNanos += 16_000_000L
            return onFrame(timeNanos)
        }
    }

    private fun createState(
        initialProgress: Float = 0f,
        isAtTop: () -> Boolean = { true },
        morphDistancePx: Float = 200f,
    ): VibraCollapsibleHeaderState =
        VibraCollapsibleHeaderState(
            initialProgress = initialProgress,
            isAtTop = isAtTop,
            scrollToTop = {},
            morphDistancePx = morphDistancePx,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + TestFrameClock()),
        )

    @Test
    fun downwardDragAppliesLightResistanceAndPassesLeftoverToContent() {
        val state = createState(initialProgress = 0f, morphDistancePx = 200f)
        val fullDrag = 200f / state.dragResistance

        val consumed1 = state.nestedScrollConnection.onPreScroll(Offset(0f, -(fullDrag * 0.5f)), NestedScrollSource.UserInput)
        assertEquals(-(fullDrag * 0.5f), consumed1.y, 0.05f)
        assertEquals(0.5f, state.progress, 0.001f)

        // Longer drag past morphDistancePx / dragResistance leaves the excess for LazyColumn content.
        val remaining = fullDrag * 0.5f
        val consumed2 = state.nestedScrollConnection.onPreScroll(Offset(0f, -(remaining + 80f)), NestedScrollSource.UserInput)
        assertEquals(-remaining, consumed2.y, 0.05f)
        assertEquals(1f, state.progress, 0.001f)

        val consumed3 = state.nestedScrollConnection.onPreScroll(Offset(0f, -60f), NestedScrollSource.UserInput)
        assertEquals(0f, consumed3.y, 0.01f)
    }

    @Test
    fun shortGentleFlickCompactsHeaderWithoutOvershootingContent() =
        runBlocking {
            val state = createState(initialProgress = 0f, morphDistancePx = 200f)

            // Short drag (~30%) + moderate flick (-800 px/s) should snap cleanly to 1f and consume velocity.
            val drag = (200f / state.dragResistance) * 0.30f
            state.nestedScrollConnection.onPreScroll(Offset(0f, -drag), NestedScrollSource.UserInput)
            val consumedVel = state.nestedScrollConnection.onPreFling(Velocity(0f, -800f))
            assertEquals(-800f, consumedVel.y, 0.01f)
            state.settleJob?.join()
            assertEquals(1f, state.progress, 0.001f)
        }

    @Test
    fun extendedSwipeOrBriskFlingPassesVelocityIntoContent() =
        runBlocking {
            val state = createState(initialProgress = 0f, morphDistancePx = 200f)

            // Slightly longer swipe (~60%) + moderate flick (-800 px/s) carries into content.
            val drag = (200f / state.dragResistance) * 0.60f
            state.nestedScrollConnection.onPreScroll(Offset(0f, -drag), NestedScrollSource.UserInput)
            assertEquals(0.60f, state.progress, 0.001f)

            val consumedVel = state.nestedScrollConnection.onPreFling(Velocity(0f, -800f))
            assertEquals(0f, consumedVel.y, 0.01f)
            assertEquals(1f, state.flingTarget)

            // Fling frames collapse the remaining 40% and leave the rest for list content.
            val remaining = (200f / state.dragResistance) * 0.40f
            val consumedFling = state.nestedScrollConnection.onPreScroll(Offset(0f, -(remaining + 60f)), NestedScrollSource.SideEffect)
            assertEquals(-remaining, consumedFling.y, 0.05f)
            assertEquals(1f, state.progress, 0.001f)

            state.nestedScrollConnection.onPostFling(Velocity(0f, -800f), Velocity.Zero)
            assertEquals(1f, state.progress, 0.001f)
        }

    @Test
    fun upwardFlingToTopDoesNotAccidentallyExpandHero() {
        val state = createState(initialProgress = 1f, isAtTop = { true }, morphDistancePx = 200f)

        val consumed = state.nestedScrollConnection.onPreScroll(Offset(0f, 120f), NestedScrollSource.SideEffect)
        assertEquals(0f, consumed.y, 0.01f)
        assertEquals(1f, state.progress, 0.001f)
    }

    @Test
    fun expandingFromCollapsedAbsorbsExcessToPreventPullToRefresh() {
        val state = createState(initialProgress = 1f, isAtTop = { true }, morphDistancePx = 200f)

        val consumed = state.nestedScrollConnection.onPreScroll(Offset(0f, 300f), NestedScrollSource.UserInput)
        assertEquals(300f, consumed.y, 0.01f)
        assertEquals(0f, state.progress, 0.001f)
    }

    @Test
    fun briskFlingThatStopsMidwaySettlesInOnPostFling() =
        runBlocking {
            val state = createState(initialProgress = 0f, morphDistancePx = 200f)

            state.nestedScrollConnection.onPreScroll(Offset(0f, -40f), NestedScrollSource.UserInput)
            val consumedVel = state.nestedScrollConnection.onPreFling(Velocity(0f, -1800f))
            assertEquals(0f, consumedVel.y, 0.01f)
            state.nestedScrollConnection.onPreScroll(Offset(0f, -60f), NestedScrollSource.SideEffect)

            state.nestedScrollConnection.onPostFling(Velocity(0f, -1800f), Velocity.Zero)
            assertNotNull(state.settleJob)
            state.settleJob?.join()
            assertEquals(1f, state.progress, 0.001f)
        }
}
