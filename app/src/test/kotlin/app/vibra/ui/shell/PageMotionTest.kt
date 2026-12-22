/*
 * Vibra (2026) — GPL-3.0.
 */

package app.vibra.ui.shell

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.IntSize
import app.vibra.ui.motion.ExpansionSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PageMotionTest {
    private val window = IntSize(1080, 2400)
    private val cardRect = Rect(48f, 400f, 520f, 872f)
    private val dockAvatarRect = Rect(40f, 2140f, 220f, 2320f)

    private fun testMotion(): Pair<PageMotion, ExpansionSource> {
        val motion = PageMotion()
        motion.clock = { 1000L }
        motion.window = window
        motion.maxOriginCornerPx = 64f
        val source = ExpansionSource(owner = "home", id = "card-1")
        source.coordinates = FakeLayoutCoordinates(cardRect)
        motion.registerExpansion(source)
        motion.prepareExpansion(source)
        return motion to source
    }

    @Test
    fun rapidBackWithSameEntry_preservesInFlightOriginAndExpansion() {
        val (motion, _) = testMotion()
        motion.forward(fromId = "home", toId = "album")
        val activeSession = motion.expansion
        assertNotNull(activeSession)
        assertEquals(PageStyle.Origin, motion.role("album")?.style)
        assertEquals(true, motion.role("album")?.top)
        assertEquals(false, motion.role("album")?.isPop)
        assertEquals(PageStyle.Origin, motion.role("home")?.style)
        assertEquals(false, motion.role("home")?.top)
        assertEquals(false, motion.role("home")?.isPop)

        // NavHost SeekableTransitionState reverses back to currentState ("home") mid-flight.
        motion.pop(fromId = "home", toId = "home", predictive = false)

        assertSame(activeSession, motion.expansion)
        assertEquals(PageStyle.Origin, motion.role("album")?.style)
        assertEquals(true, motion.role("album")?.top)
        assertEquals(cardRect, motion.role("album")?.origin?.bounds)
        assertEquals(PageStyle.Origin, motion.role("home")?.style)
        assertEquals(false, motion.role("home")?.top)
    }

    @Test
    fun rapidBackWithInvertedForwardSegment_preservesInFlightOriginAndExpansion() {
        val (motion, _) = testMotion()
        motion.forward(fromId = "home", toId = "album")
        val activeSession = motion.expansion
        assertNotNull(activeSession)

        // NavHost flips isPop=true while segment is still (home -> album).
        motion.pop(fromId = "home", toId = "album", predictive = false)

        assertSame(activeSession, motion.expansion)
        assertEquals(PageStyle.Origin, motion.role("album")?.style)
        assertEquals(true, motion.role("album")?.top)
        assertEquals(PageStyle.Origin, motion.role("home")?.style)
        assertEquals(false, motion.role("home")?.top)
    }

    @Test
    fun normalPopWhileForwardSessionActive_preservesProgressAndWaitsForReattach() {
        val (motion, source) = testMotion()
        motion.forward(fromId = "home", toId = "album")
        motion.expansion!!.progress = { 0.42f }

        // Simulate source temporarily detached while home is recomposing.
        source.coordinates = null
        motion.unregisterExpansion(source)

        motion.pop(fromId = "album", toId = "home", predictive = false)

        val returning = motion.expansion
        assertNotNull(returning)
        assertTrue(returning!!.returning)
        assertEquals(0.42f, returning.progress(), 0.001f)
        assertEquals(PageStyle.Origin, motion.role("album")?.style)
        assertEquals(true, motion.role("album")?.isPop)
        assertEquals(true, motion.role("home")?.isPop)

        // Frame 1: source not yet laid out -> must NOT switch to DepthZoom yet.
        assertFalse(motion.tryResolveReturnOrigin(returning))
        assertEquals(PageStyle.Origin, motion.role("album")?.style)
        assertSame(returning, motion.expansion)

        // Frame 2: source attaches at updated bounds -> resolves cleanly and stays Origin.
        val movedRect = Rect(48f, 520f, 520f, 992f)
        val reattached = ExpansionSource(owner = "home", id = "card-1")
        reattached.coordinates = FakeLayoutCoordinates(movedRect)
        motion.registerExpansion(reattached)

        assertTrue(motion.tryResolveReturnOrigin(returning))
        assertEquals(PageStyle.Origin, motion.role("album")?.style)
        assertEquals(movedRect, motion.role("album")?.origin?.bounds)
        assertEquals(movedRect, returning.bounds)
    }

    @Test
    fun spuriousForwardAfterPredictivePop_preservesReturningOriginAndExpansion() {
        val (motion, _) = testMotion()
        motion.forward(fromId = "home", toId = "album")
        motion.pop(fromId = "album", toId = "home", predictive = true)
        val returningSession = motion.expansion
        assertNotNull(returningSession)
        assertTrue(returningSession!!.returning)

        // NavHost drops inPredictiveBack before isPop flips and invokes forward(album -> home).
        motion.forward(fromId = "album", toId = "home")

        assertSame(returningSession, motion.expansion)
        assertEquals(PageStyle.Origin, motion.role("album")?.style)
        assertEquals(true, motion.role("album")?.top)
        assertEquals(true, motion.role("album")?.predictive)
        assertEquals(PageStyle.Origin, motion.role("home")?.style)
        assertEquals(false, motion.role("home")?.top)
    }

    @Test
    fun missingReturnOriginAfterWait_fallsBackToDepthZoom() {
        val (motion, source) = testMotion()
        motion.forward(fromId = "home", toId = "album")
        source.coordinates = null
        motion.unregisterExpansion(source)

        motion.pop(fromId = "album", toId = "home", predictive = false)
        val returning = motion.expansion!!

        assertFalse(motion.tryResolveReturnOrigin(returning))
        motion.fallbackMissingReturnOrigin(returning)

        assertEquals(PageStyle.DepthZoom, motion.role("album")?.style)
        assertNull(motion.role("album")?.origin)
        assertNull(motion.expansion)
    }

    @Test
    fun dockAvatarToProfile_usesOriginWhileDockSettingsUsesDepthZoom() {
        val motion = PageMotion()
        motion.clock = { 1000L }
        motion.window = window

        // Dock Avatar -> Profile binds circular origin for AvatarFlightOverlay.
        motion.prepareDockAvatarOrigin(dockAvatarRect)
        motion.forward(fromId = "home", toId = "profile", toIsProfile = true)
        assertEquals(PageStyle.Origin, motion.role("profile")?.style)
        assertEquals(dockAvatarRect, motion.role("profile")?.origin?.bounds)
        assertEquals(90f, motion.role("profile")?.origin?.cornerPx ?: 0f, 0.01f)

        // Dock Settings -> Settings uses clean DepthZoom (no origin stretching).
        motion.forward(fromId = "profile", toId = "settings", toIsProfile = false)
        assertEquals(PageStyle.DepthZoom, motion.role("settings")?.style)
        assertNull(motion.role("settings")?.origin)
        assertEquals(false, motion.role("settings")?.isPop)
        assertEquals(false, motion.role("profile")?.isPop)
    }

    @Test
    fun statsAndMood_useSharedElementOnlyWhenFlightActiveOtherwiseDepthZoom() {
        val motion = PageMotion()
        motion.clock = { 1000L }
        motion.window = window

        motion.forward(fromId = "profile", toId = "stats-morph", isStatsMorph = true)
        assertEquals(PageStyle.SharedElement, motion.role("stats-morph")?.style)
        assertEquals(true, motion.role("stats-morph")?.isStatsMorph)

        motion.forward(fromId = "home", toId = "mood-flight", isMoodFlight = true)
        assertEquals(PageStyle.SharedElement, motion.role("mood-flight")?.style)
        assertEquals(false, motion.role("mood-flight")?.isStatsMorph)

        // Without an active flight (e.g. deep link / rotation), both fall back cleanly to DepthZoom.
        motion.forward(fromId = "home", toId = "stats-plain", isStatsMorph = false)
        assertEquals(PageStyle.DepthZoom, motion.role("stats-plain")?.style)
    }

    @Test
    fun cancelledPredictiveBackOnDepthZoom_resetsOnPageSettledWithoutWipingNewForward() {
        val motion = PageMotion()
        motion.clock = { 1000L }
        motion.window = window

        motion.forward(fromId = "home", toId = "settings")
        motion.pop(fromId = "settings", toId = "home", predictive = true)
        assertEquals(true, motion.role("settings")?.predictive)
        assertEquals(true, motion.role("settings")?.isPop)
        assertEquals(true, motion.role("home")?.isPop)
        assertEquals("gesture:settings>home", motion.lastTransition)

        // User cancels predictive back -> settings settles back at Visible.
        motion.onPageSettled("settings")
        assertEquals(false, motion.role("settings")?.predictive)
        assertNull(motion.lastTransition)

        // A second predictive back can now run cleanly.
        motion.pop(fromId = "settings", toId = "home", predictive = true)
        assertEquals(true, motion.role("settings")?.predictive)
        assertEquals("gesture:settings>home", motion.lastTransition)

        // Delayed settle on underneath entry A must NOT wipe a newer forward A -> C transition.
        motion.onPageSettled("home")
        motion.forward(fromId = "home", toId = "about")
        assertEquals("forward:home>about", motion.lastTransition)
        motion.onPageSettled("home")
        assertEquals("forward:home>about", motion.lastTransition)
    }

    @Test
    fun underneathOverlayAlpha_fadesSmoothlyAndRespectsReducedMotion() {
        assertEquals(1f, PagePose.underneathOverlayAlpha(1f), 0.001f)
        assertEquals(0f, PagePose.underneathOverlayAlpha(0f), 0.001f)
        assertEquals(0f, PagePose.underneathOverlayAlpha(0.50f), 0.001f)
        assertTrue(PagePose.underneathOverlayAlpha(0.79f) in 0.45f..0.55f)

        assertEquals(1f, PagePose.underneathOverlayAlpha(1f, reducedMotion = true), 0.001f)
        assertEquals(0f, PagePose.underneathOverlayAlpha(0.9f, reducedMotion = true), 0.001f)
    }

    @Test
    fun bottomScrimOverlayHost_preservesConcurrentPageEntriesAndTopOrdering() {
        val motion = PageMotion()
        motion.clock = { 1000L }
        motion.window = window
        motion.forward(fromId = "profile-entry", toId = "downloads-entry")

        val profileFlight =
            PageFlight(
                entryId = "profile-entry",
                motion = motion,
                shown = { 0.5f },
                frame = FrameGeometry(),
            )
        val downloadsFlight =
            PageFlight(
                entryId = "downloads-entry",
                motion = motion,
                shown = { 0.5f },
                frame = FrameGeometry(),
            )

        assertFalse(profileFlight.isTopOverlay())
        assertTrue(downloadsFlight.isTopOverlay())

        val host = BottomScrimOverlayHost()
        host.set(VibraRoutes.Profile, profileFlight) { _ -> }
        host.set("auto_playlist/{playlist}?tab={tab}", downloadsFlight) { _ -> }
        assertEquals(2, host.entries.size)

        // Disposing the exiting/covered page removes only its own entry.
        host.clear(VibraRoutes.Profile, profileFlight)
        assertEquals(1, host.entries.size)
        assertEquals("downloads-entry", host.entries.single().key)

        // Popping back updates roles and flips isTopOverlay() reactively.
        motion.pop(fromId = "downloads-entry", toId = "profile-entry", predictive = false)
        assertTrue(downloadsFlight.isTopOverlay())
        assertFalse(profileFlight.isTopOverlay())
        motion.forward(fromId = "profile-entry", toId = "other-entry")
        assertFalse(profileFlight.isTopOverlay())
    }

    @Test
    fun bottomOverlayEntryActive_matchesUniqueEntryIdForParameterizedAutoPlaylistRoutes() {
        val motion = PageMotion()
        val likedFlight =
            PageFlight(
                entryId = "auto-playlist-liked-uuid",
                motion = motion,
                shown = { 1f },
                frame = FrameGeometry(),
            )
        val downloadsFlight =
            PageFlight(
                entryId = "auto-playlist-downloads-uuid",
                motion = motion,
                shown = { 1f },
                frame = FrameGeometry(),
            )
        val sharedRoute = "auto_playlist/{playlist}?tab={tab}"
        val downloadsEntry =
            BottomScrimOverlayEntry(
                key = downloadsFlight.entryId,
                route = sharedRoute,
                pageFlight = downloadsFlight,
                content = { _ -> },
            )
        val routeOnlyEntry =
            BottomScrimOverlayEntry(
                key = sharedRoute,
                route = sharedRoute,
                pageFlight = null,
                content = { _ -> },
            )

        assertTrue(isBottomOverlayEntryActive(downloadsEntry, sharedRoute, downloadsFlight.entryId))
        assertFalse(isBottomOverlayEntryActive(downloadsEntry, sharedRoute, likedFlight.entryId))
        assertTrue(isBottomOverlayEntryActive(routeOnlyEntry, sharedRoute, likedFlight.entryId))
    }

    private class FakeLayoutCoordinates(
        private val rect: Rect,
    ) : LayoutCoordinates {
        override val size: IntSize = IntSize(rect.width.toInt(), rect.height.toInt())
        override val providedAlignmentLines: Set<AlignmentLine> = emptySet()
        override val parentLayoutCoordinates: LayoutCoordinates? = null
        override val parentCoordinates: LayoutCoordinates? = null
        override val isAttached: Boolean = true

        override fun windowToLocal(relativeToWindow: Offset): Offset = relativeToWindow - rect.topLeft

        override fun localToWindow(relativeToLocal: Offset): Offset = relativeToLocal + rect.topLeft

        override fun localToRoot(relativeToLocal: Offset): Offset = localToWindow(relativeToLocal)

        override fun localPositionOf(
            sourceCoordinates: LayoutCoordinates,
            relativeToSource: Offset,
        ): Offset = Offset.Zero

        override fun localBoundingBoxOf(
            sourceCoordinates: LayoutCoordinates,
            clipBounds: Boolean,
        ): Rect = Rect(0f, 0f, rect.width, rect.height)

        override fun get(alignmentLine: AlignmentLine): Int = AlignmentLine.Unspecified
    }
}
