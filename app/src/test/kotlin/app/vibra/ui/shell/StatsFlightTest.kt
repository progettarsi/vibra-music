/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.shell

import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import app.vibra.ui.motion.VibraNavTransitions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StatsFlightTest {
    private val window = IntSize(1080, 2400)
    private val profileBounds =
        StatsCardBounds(
            heroCard = Rect(52f, 520f, 640f, 920f),
            listeningCard = Rect(660f, 520f, 1028f, 710f),
            streakCard = Rect(660f, 730f, 1028f, 920f),
        )
    private val statsBounds =
        StatsCardBounds(
            heroCard = Rect(52f, 440f, 1028f, 770f),
            listeningCard = Rect(52f, 796f, 527f, 1090f),
            streakCard = Rect(553f, 796f, 1028f, 1090f),
        )
    private val seed =
        StatsOpeningSeed(
            topArtistId = "artist-1",
            topArtistName = "MACE",
            topArtistThumb = null,
            topArtistMinutes = 120,
            listeningMinutes = 240,
            streakDays = 5,
            periodLabel = "Week",
        )

    @Test
    fun profileBoundsSurviveProfileDisposeWhileStatsIsOpen_enablingReturnMorph() {
        val controller = StatsFlightController()
        controller.publishProfileBounds(profileBounds, window, ownerEntryId = "profile-1")
        assertTrue(controller.canMorphForward(window))

        controller.prepareOpenFromProfile(
            seed = seed,
            bounds = profileBounds,
            windowSize = window,
            statusBarTopPx = 100f,
            densityPx = 2.625f,
            fontScale = 1f,
            ownerEntryId = "profile-1",
        )
        assertTrue("Overlay must mount synchronously on Frame 0 of open", controller.isFlightMounted)
        assertEquals(0f, controller.currentMorphProgress() ?: -1f, 1e-5f)

        controller.onForwardStarted("stats-1")
        controller.publishStatsTargets(
            bounds = statsBounds,
            snapshot = seed,
            windowSize = window,
            statusBarTopPx = 100f,
            densityPx = 2.625f,
            fontScale = 1f,
            isAtTopOfList = true,
        )

        // Profile leaves composition once forward transition completes -> DisposableEffect calls clearProfileBoundsIfIdle.
        controller.onTransitionSettled("stats-1")
        assertFalse("Overlay must unmount once Stats is at rest", controller.isFlightMounted)
        controller.clearProfileBoundsIfIdle(ownerEntryId = "profile-1")

        // Profile bounds MUST still be preserved so closing Stats runs the full 3-card morph!
        assertNotNull(controller.profileBounds)
        assertTrue(controller.canMorphReturn(window))

        // Return transition mounts overlay synchronously on Frame 0 at progress = 1f.
        controller.onReturnStarted("stats-1")
        assertTrue(controller.isFlightMounted)
        assertEquals(1f, controller.currentMorphProgress() ?: -1f, 1e-5f)

        // Once Stats is destroyed, stats state cleans up while Profile keeps its own entry until destroyed.
        controller.onEntryDestroyed("stats-1")
        assertNull(controller.statsBounds)
        assertFalse(controller.isFlightMounted)

        // Now that Stats is no longer active, scrolling off-screen on Profile clears profileBounds cleanly.
        controller.clearProfileBoundsIfIdle(ownerEntryId = "profile-1")
        assertNull(controller.profileBounds)
    }

    @Test
    fun measuredStatsBoundsAreCachedAcrossReopensAndOffsetOnlyRefinementsSkipRecomposition() {
        val controller = StatsFlightController()
        controller.publishProfileBounds(profileBounds, window, ownerEntryId = "profile-1")
        controller.prepareOpenFromProfile(
            seed = seed,
            bounds = profileBounds,
            windowSize = window,
            statusBarTopPx = 100f,
            densityPx = 2.625f,
            fontScale = 1f,
            ownerEntryId = "profile-1",
        )
        controller.onForwardStarted("stats-1")
        controller.publishStatsTargets(
            bounds = statsBounds,
            snapshot = seed,
            windowSize = window,
            statusBarTopPx = 100f,
            densityPx = 2.625f,
            fontScale = 1f,
            isAtTopOfList = true,
        )

        // Offset-only refinement (same widths/heights, shifted by 6 px vertically) must NOT bump activeSizeRevision.
        val revBefore = controller.activeSizeRevision
        val shiftedBounds =
            StatsCardBounds(
                heroCard = statsBounds.heroCard.translate(0f, 6f),
                listeningCard = statsBounds.listeningCard.translate(0f, 6f),
                streakCard = statsBounds.streakCard.translate(0f, 6f),
            )
        controller.publishStatsTargets(
            bounds = shiftedBounds,
            snapshot = seed,
            windowSize = window,
            statusBarTopPx = 100f,
            densityPx = 2.625f,
            fontScale = 1f,
            isAtTopOfList = true,
        )
        assertEquals(revBefore, controller.activeSizeRevision)

        // Close and reopen Stats: cached exact measured bounds are reused immediately on Frame 0!
        controller.onEntryDestroyed("stats-1")
        controller.publishProfileBounds(profileBounds, window, ownerEntryId = "profile-1")
        controller.prepareOpenFromProfile(
            seed = seed,
            bounds = profileBounds,
            windowSize = window,
            statusBarTopPx = 100f,
            densityPx = 2.625f,
            fontScale = 1f,
            ownerEntryId = "profile-1",
        )
        assertEquals(shiftedBounds, controller.statsBounds)
    }

    @Test
    fun choreographyCurvesAreMonotonicBoundedAndAvoidMidFlightOverlap() {
        val steps = 500
        var prevBackdrop = 0f
        var prevStatsUpper = 0f
        var prevStatsLower = 0f
        var prevProfileUpper = 1f
        var prevProfileLower = 1f

        for (i in 0..steps) {
            val t = i.toFloat() / steps.toFloat()
            val backdrop = StatsTransitionChoreography.statsBackdropAlpha(t)
            val glow = StatsTransitionChoreography.statsGlowAlpha(t)
            val statsUpper = StatsTransitionChoreography.statsUpperAlpha(t)
            val statsLower = StatsTransitionChoreography.statsLowerAlpha(t)
            val profileUpper = StatsTransitionChoreography.profileUpperAlpha(t)
            val profileLower = StatsTransitionChoreography.profileLowerAlpha(t)
            val fromCard = StatsTransitionChoreography.fromCardContentAlpha(t)
            val toCard = StatsTransitionChoreography.toCardContentAlpha(t)

            assertTrue(backdrop in 0f..1f)
            assertTrue(glow in 0f..1f)
            assertTrue(statsUpper in 0f..1f)
            assertTrue(statsLower in 0f..1f)
            assertTrue(profileUpper in 0f..1f)
            assertTrue(profileLower in 0f..1f)
            assertTrue(fromCard in 0f..1f)
            assertTrue(toCard in 0f..1f)

            assertTrue(backdrop >= prevBackdrop - 1e-6f)
            assertTrue(statsUpper >= prevStatsUpper - 1e-6f)
            assertTrue(statsLower >= prevStatsLower - 1e-6f)
            assertTrue(profileUpper <= prevProfileUpper + 1e-6f)
            assertTrue(profileLower <= prevProfileLower + 1e-6f)

            prevBackdrop = backdrop
            prevStatsUpper = statsUpper
            prevStatsLower = statsLower
            prevProfileUpper = profileUpper
            prevProfileLower = profileLower
        }

        // Exact boundary checks + zero-collision Profile KPI <-> Stats KPI hand-off invariant
        assertEquals(1f, StatsTransitionChoreography.profileUpperAlpha(0f), 1e-6f)
        assertEquals(0f, StatsTransitionChoreography.profileUpperAlpha(0.39f), 1e-6f)
        assertEquals(1f, StatsTransitionChoreography.profileKpiAlpha(0f), 1e-6f)
        assertEquals(0f, StatsTransitionChoreography.profileKpiAlpha(0.32f), 1e-6f)
        assertEquals(0f, StatsTransitionChoreography.statsKpiAlpha(0.32f), 1e-6f)
        assertEquals(1f, StatsTransitionChoreography.statsKpiAlpha(1f), 1e-6f)
        assertEquals(0f, StatsTransitionChoreography.statsLowerAlpha(0.42f), 1e-6f)
        assertEquals(1f, StatsTransitionChoreography.statsLowerAlpha(1f), 1e-6f)
        assertEquals(1f, StatsTransitionChoreography.fromCardContentAlpha(0f), 1e-6f)
        assertEquals(0f, StatsTransitionChoreography.fromCardContentAlpha(0.45f), 1e-6f)
        assertEquals(0f, StatsTransitionChoreography.toCardContentAlpha(0.19f), 1e-6f)
        assertEquals(1f, StatsTransitionChoreography.toCardContentAlpha(1f), 1e-6f)

        for (i in 0..steps) {
            val t = i.toFloat() / steps.toFloat()
            val profileKpi = StatsTransitionChoreography.profileKpiAlpha(t)
            val statsKpi = StatsTransitionChoreography.statsKpiAlpha(t)
            assertFalse(
                "Profile KPI tiles and Stats KPI tiles must never overlap at t=$t (profile=$profileKpi, stats=$statsKpi)",
                profileKpi > 0.001f && statsKpi > 0.001f,
            )
            val peakContentAlpha =
                maxOf(
                    StatsTransitionChoreography.fromCardContentAlpha(t),
                    StatsTransitionChoreography.toCardContentAlpha(t),
                )
            assertTrue(
                "Cross-artist fallback text must never dip into a blank valley at t=$t (peak=$peakContentAlpha)",
                peakContentAlpha >= 0.30f,
            )
        }

        // Hero protagonist path endpoints match exact source and destination bounds
        assertEquals(profileBounds.heroCard, StatsTransitionChoreography.heroCardRect(profileBounds.heroCard, statsBounds.heroCard, 0f))
        assertEquals(statsBounds.heroCard, StatsTransitionChoreography.heroCardRect(profileBounds.heroCard, statsBounds.heroCard, 1f))

        // Hero eyebrow shifts right before dot fades in (zero ● / "I" overlap)
        assertEquals(0f, StatsTransitionChoreography.heroDotAlpha(0.38f), 1e-6f)
        assertTrue(
            "Eyebrow must have cleared the 8dp dot slot before dot fades in",
            StatsTransitionChoreography.heroEyebrowShift(0.38f) >= 0.55f,
        )
        // Pixel-locked title endpoints: exact Profile ellipsized match at t=0, full Stats match at t=1
        assertEquals(1f, StatsTransitionChoreography.heroCompactTitleAlpha(0f), 1e-6f)
        assertEquals(0f, StatsTransitionChoreography.heroFullTitleAlpha(0f), 1e-6f)
        assertEquals(0f, StatsTransitionChoreography.heroCompactTitleAlpha(1f), 1e-6f)
        assertEquals(1f, StatsTransitionChoreography.heroFullTitleAlpha(1f), 1e-6f)
    }

    @Test
    fun statsMorphSpringSpecIsCriticallyDampedAndRespectsReducedMotion() {
        val enter = VibraNavTransitions.statsMorphSpringSpec(isPop = false, reducedMotion = false) as SpringSpec<Float>
        val pop = VibraNavTransitions.statsMorphSpringSpec(isPop = true, reducedMotion = false) as SpringSpec<Float>
        assertEquals(1.0f, enter.dampingRatio, 1e-5f)
        assertEquals(1.0f, pop.dampingRatio, 1e-5f)
        assertTrue("Pop spring should be crisper than enter spring", pop.stiffness > enter.stiffness)

        val reduced = VibraNavTransitions.statsMorphSpringSpec(isPop = false, reducedMotion = true)
        assertTrue(reduced is SnapSpec<Float>)
    }

    @Test
    fun prepareOpenFromProfileDoesNotMountOverlayWhenHeroIsScrolledOffTop() {
        val controller = StatsFlightController()
        val offTopBounds =
            StatsCardBounds(
                heroCard = Rect(52f, -420f, 640f, -20f),
                listeningCard = Rect(660f, -420f, 1028f, -230f),
                streakCard = Rect(660f, -210f, 1028f, 40f),
            )
        controller.publishProfileBounds(offTopBounds, window, ownerEntryId = "profile-1")
        assertFalse("Hero scrolled above top edge must disable forward morph", controller.canMorphForward(window))

        controller.prepareOpenFromProfile(
            seed = seed,
            bounds = offTopBounds,
            windowSize = window,
            statusBarTopPx = 100f,
            densityPx = 2.625f,
            fontScale = 1f,
            ownerEntryId = "profile-1",
        )
        assertEquals("Opening seed must still be populated for Frame 0 of Stats", seed, controller.profileSeed)
        assertFalse("Overlay must not mount when canMorphForward is false", controller.isFlightMounted)
        assertNull(controller.currentMorphProgress())
        assertFalse("Real Stats cards must stay visible (not hidden behind stuck overlay)", controller.isFlying())
    }

    @Test
    fun pageMotionForwardFallbackToDepthZoomCancelsPendingFlight() {
        val controller = StatsFlightController()
        val motion = PageMotion().apply {
            statsFlight = controller
            window = this@StatsFlightTest.window
        }
        controller.publishProfileBounds(profileBounds, window, ownerEntryId = "profile-1")
        controller.prepareOpenFromProfile(
            seed = seed,
            bounds = profileBounds,
            windowSize = window,
            statusBarTopPx = 100f,
            densityPx = 2.625f,
            fontScale = 1f,
            ownerEntryId = "profile-1",
        )
        assertTrue(controller.isFlightMounted)
        assertTrue(controller.isFlying())

        // Simulate fallback to DepthZoom (e.g. window mismatch / hero scrolled off / non-morph route).
        motion.forward(fromId = "profile-1", toId = "stats-1", isStatsMorph = false)

        assertFalse("DepthZoom fallback must unmount pending StatsFlightOverlay", controller.isFlightMounted)
        assertNull(controller.currentMorphProgress())
        assertFalse("Real Stats cards must remain visible after DepthZoom fallback", controller.isFlying())
        assertEquals(PageStyle.DepthZoom, motion.role("stats-1")?.style)
        assertFalse(motion.role("stats-1")?.isStatsMorph == true)
    }

    @Test
    fun windowResizeOrRotationCancelsActiveFlightAndInvalidatesStaleBounds() {
        val controller = StatsFlightController()
        controller.publishProfileBounds(profileBounds, window, ownerEntryId = "profile-1")
        controller.prepareOpenFromProfile(
            seed = seed,
            bounds = profileBounds,
            windowSize = window,
            statusBarTopPx = 100f,
            densityPx = 2.625f,
            fontScale = 1f,
            ownerEntryId = "profile-1",
        )
        controller.onForwardStarted("stats-1")
        controller.attachProgress { 0.4f }
        assertTrue(controller.isFlightMounted)
        assertTrue(controller.isFlying())

        val rotatedWindow = IntSize(2400, 1080)
        controller.onWindowSizeChanged(rotatedWindow)

        assertFalse("Rotation mid-flight must unmount overlay", controller.isFlightMounted)
        assertNull(controller.currentMorphProgress())
        assertFalse(controller.isFlying())
        assertNull(controller.profileBounds)
        assertNull(controller.statsBounds)
        assertFalse("Return morph must not run with bounds from prior orientation", controller.canMorphReturn(rotatedWindow))
    }

    @Test
    fun reducedMotionOrDisabledAnimationsPreventsOverlayMount() {
        val controller = StatsFlightController()
        controller.morphEnabled = false
        controller.publishProfileBounds(profileBounds, window, ownerEntryId = "profile-1")
        assertFalse(controller.canMorphForward(window))

        controller.prepareOpenFromProfile(
            seed = seed,
            bounds = profileBounds,
            windowSize = window,
            statusBarTopPx = 100f,
            densityPx = 2.625f,
            fontScale = 1f,
            ownerEntryId = "profile-1",
        )

        assertEquals(seed, controller.profileSeed)
        assertFalse(controller.isFlightMounted)
        assertNull(controller.currentMorphProgress())
        assertFalse(controller.isFlying())
    }

    @Test
    fun popFallbackToDepthZoomAndCancelledPredictiveBackLeaveOverlayUnmounted() {
        val controller = StatsFlightController()
        val motion = PageMotion().apply {
            statsFlight = controller
            window = this@StatsFlightTest.window
        }
        controller.publishProfileBounds(profileBounds, window, ownerEntryId = "profile-1")
        controller.prepareOpenFromProfile(
            seed = seed,
            bounds = profileBounds,
            windowSize = window,
            statusBarTopPx = 100f,
            densityPx = 2.625f,
            fontScale = 1f,
            ownerEntryId = "profile-1",
        )
        motion.forward(fromId = "profile-1", toId = "stats-1", isStatsMorph = true)
        controller.publishStatsTargets(
            bounds = statsBounds,
            snapshot = seed,
            windowSize = window,
            statusBarTopPx = 100f,
            densityPx = 2.625f,
            fontScale = 1f,
            isAtTopOfList = true,
        )
        var liveProgress: Float? = null
        controller.attachProgress { liveProgress }
        motion.onPageSettled("stats-1")
        assertFalse(controller.isFlightMounted)

        // Start predictive back morph, then cancel back onto Stats.
        motion.pop(fromId = "stats-1", toId = "profile-1", predictive = true, isStatsMorph = true)
        assertTrue(controller.isFlightMounted)
        liveProgress = 0.7f
        assertEquals(0.7f, controller.currentMorphProgress() ?: -1f, 1e-5f)

        liveProgress = null
        motion.onPageSettled("stats-1")
        assertFalse("Cancelled predictive back must unmount overlay on settle", controller.isFlightMounted)
        assertFalse(controller.isFlying())

        // A subsequent pop falling back to DepthZoom must keep overlay unmounted even if a flight was active.
        controller.onReturnStarted("stats-1")
        assertTrue(controller.isFlightMounted)
        motion.pop(fromId = "stats-1", toId = "profile-1", predictive = false, isStatsMorph = false)
        assertFalse("DepthZoom pop fallback must cancel any active Stats flight", controller.isFlightMounted)
        assertFalse(controller.isFlying())
    }
}
