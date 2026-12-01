/*
 * Vibra (2026) — GPL-3.0.
 */

package app.vibra.ui.shell

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PagePoseTest {
    private val page = Size(1080f, 2400f)
    private val button = Rect(left = 40f, top = 2200f, right = 200f, bottom = 2360f)

    @Test
    fun originRect_runsFromTheElementToThePage() {
        assertEquals(button, PagePose.originRect(button, page, 0f))
        assertEquals(Rect(0f, 0f, page.width, page.height), PagePose.originRect(button, page, 1f))
        val half = PagePose.originRect(button, page, 0.5f)
        assertEquals(20f, half.left, 0.01f)
        assertEquals(1100f, half.top, 0.01f)
    }

    @Test
    fun coverScale_fillsTheContainerWithoutGaps() {
        val square = Size(160f, 160f)
        val scale = PagePose.coverScale(square, page)
        assertTrue(page.width * scale >= square.width - 0.01f)
        assertTrue(page.height * scale >= square.height - 0.01f)
        // A wide row is covered by the width, a tall strip by the height.
        assertEquals(1000f / 1080f, PagePose.coverScale(Size(1000f, 180f), page), 0.0001f)
        assertEquals(1200f / 2400f, PagePose.coverScale(Size(100f, 1200f), page), 0.0001f)
    }

    @Test
    fun originFades_containerFirstThenContent() {
        assertEquals(0f, PagePose.containerAlpha(0f))
        assertEquals(1f, PagePose.containerAlpha(PagePose.ContainerFadeSpan))
        assertEquals(0f, PagePose.contentAlpha(PagePose.ContainerFadeSpan))
        assertEquals(1f, PagePose.contentAlpha(1f))
    }

    @Test
    fun originDissolveAlpha_fadesSmoothlyWithoutDarkeningMidFlight() {
        assertEquals(0f, PagePose.originDissolveAlpha(0f))
        assertEquals(0.5f, PagePose.originDissolveAlpha(PagePose.OriginDissolveSpan * 0.5f), 0.001f)
        assertEquals(1f, PagePose.originDissolveAlpha(PagePose.OriginDissolveSpan))
        assertEquals(1f, PagePose.originDissolveAlpha(0.75f))
        assertEquals(1f, PagePose.originDissolveAlpha(1f))
    }

    @Test
    fun pushedPage_staysSolidThenDissolvesNearTheEnd() {
        assertEquals(1f, PagePose.pushAlpha(1f))
        assertEquals(1f, PagePose.pushAlpha(PagePose.PushFadeEnd))
        assertEquals(0f, PagePose.pushAlpha(PagePose.PushFadeStart))
        assertEquals(0f, PagePose.pushAlpha(0f))
    }

    @Test
    fun fadeThrough_neverShowsBothPages() {
        for (step in 0..100) {
            val p = step / 100f
            val beneath = PagePose.fadeOutAlpha(covered = p)
            val results = PagePose.fadeInAlpha(p)
            assertTrue("both visible at $p", beneath == 0f || results == 0f)
        }
        assertEquals(1f, PagePose.fadeOutAlpha(0f))
        assertEquals(1f, PagePose.fadeInAlpha(1f))
    }

    @Test
    fun gestureProgress_keepsBothEnds() {
        assertEquals(1f, PagePose.progress(1f, predictive = true), 0.0001f)
        assertEquals(0f, PagePose.progress(0f, predictive = true), 0.0001f)
        assertEquals(0.3f, PagePose.progress(0.3f, predictive = false), 0.0001f)
    }

    @Test
    fun gestureProgress_answersTheFingerAtOnce() {
        // A quarter of the swipe moves the page more than a quarter of its way back.
        assertTrue(PagePose.progress(0.75f, predictive = true) < 0.75f)
        // …and never moves backwards while the finger goes on.
        var last = 1f
        for (step in 1..100) {
            val pose = PagePose.progress(1f - step / 100f, predictive = true)
            assertTrue(pose <= last + 1e-4f)
            last = pose
        }
    }

    @Test
    fun scrim_followsHowMuchOfThePageIsCovered() {
        assertEquals(0f, PagePose.scrim(0f))
        assertEquals(PagePose.MaxScrim, PagePose.scrim(1f))
        assertEquals(PagePose.MaxScrim, PagePose.scrim(2f))
    }

    @Test
    fun cornerProgress_morphsSmoothlyAndReachesDisplayCornersBeforeSettle() {
        assertEquals(0f, PagePose.cornerProgress(0f), 0.0001f)
        assertEquals(0f, PagePose.cornerProgress(-0.2f), 0.0001f)
        val half = PagePose.cornerProgress(0.5f)
        assertTrue("expected mid-flight corner morph > 0.5, got $half", half > 0.5f && half < 1f)
        assertEquals(1f, PagePose.cornerProgress(PagePose.CornerMorphEnd), 0.0001f)
        assertEquals(1f, PagePose.cornerProgress(0.95f), 0.0001f)
        assertEquals(1f, PagePose.cornerProgress(1f), 0.0001f)

        var previous = 0f
        for (step in 1..100) {
            val current = PagePose.cornerProgress(step / 100f)
            assertTrue("cornerProgress must be monotonic", current >= previous)
            previous = current
        }
    }

    @Test
    fun roundRect_preservesFullCircleOriginAndPerCornerRadii() {
        val screen = app.vibra.ui.theme.WindowCornerPixels.uniform(110f)
        val circleBounds = Rect(48f, 400f, 368f, 720f) // 320 x 320
        val circleAtRest =
            screen.roundRect(
                rect = circleBounds,
                from = app.vibra.ui.theme.WindowCornerPixels.uniform(160f),
                progress = PagePose.cornerProgress(0f),
            )
        assertEquals(160f, circleAtRest.topLeftCornerRadius.x, 0.01f)
        assertEquals(160f, circleAtRest.bottomRightCornerRadius.x, 0.01f)

        // Mid-transition, a circular artist origin un-rounds monotonically toward the display corners
        // without inflating past its resting radius.
        val midRect = PagePose.originRect(circleBounds, page, 0.4f)
        val midCircle =
            screen.roundRect(
                rect = midRect,
                from = app.vibra.ui.theme.WindowCornerPixels.uniform(160f),
                progress = PagePose.cornerProgress(0.4f),
            )
        assertTrue(
            "expected circular artist radius to interpolate between 160 and 110, got ${midCircle.topLeftCornerRadius.x}",
            midCircle.topLeftCornerRadius.x in 110f..160f && midCircle.topLeftCornerRadius.x < 160f,
        )

        // By CornerMorphEnd, the opening page has reached the exact physical display corners.
        val settleRect = PagePose.originRect(circleBounds, page, PagePose.CornerMorphEnd)
        val settled =
            screen.roundRect(
                rect = settleRect,
                from = app.vibra.ui.theme.WindowCornerPixels.uniform(160f),
                progress = PagePose.cornerProgress(PagePose.CornerMorphEnd),
            )
        assertEquals(110f, settled.topLeftCornerRadius.x, 0.01f)
        assertEquals(110f, settled.bottomRightCornerRadius.x, 0.01f)

        // Grouped first row keeps asymmetric corners (rounded top, flat bottom) at rest.
        val topRow = app.vibra.ui.theme.WindowCornerPixels(66f, 66f, 0f, 0f)
        val rowAtRest = screen.roundRect(Rect(48f, 500f, 1032f, 680f), from = topRow, progress = 0f)
        assertEquals(66f, rowAtRest.topLeftCornerRadius.x, 0.01f)
        assertEquals(66f, rowAtRest.topRightCornerRadius.x, 0.01f)
        assertEquals(0f, rowAtRest.bottomRightCornerRadius.x, 0.01f)
        assertEquals(0f, rowAtRest.bottomLeftCornerRadius.x, 0.01f)
    }

    @Test
    fun returnLanding_followsShrinkingFrameAndSettlesAtRest() {
        val rest = app.vibra.ui.motion.ExpansionPose.returnLanding(button, page, 0f)
        assertEquals(1f, rest.scale, 0.0001f)
        assertEquals(0f, rest.translationX, 0.0001f)
        assertEquals(0f, rest.translationY, 0.0001f)

        val mid = app.vibra.ui.motion.ExpansionPose.returnLanding(button, page, 0.22f)
        val nearEnd = app.vibra.ui.motion.ExpansionPose.returnLanding(button, page, 0.08f)
        // Button sits bottom-left -> shrinking frame pulls slightly right (+X) and up (-Y), scaling down smoothly.
        assertTrue(mid.scale > nearEnd.scale && nearEnd.scale > 1f)
        assertTrue(mid.translationX > nearEnd.translationX && nearEnd.translationX > 0f)
        assertTrue(mid.translationY < nearEnd.translationY && nearEnd.translationY < 0f)
    }
}
