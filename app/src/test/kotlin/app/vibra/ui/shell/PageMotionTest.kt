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
        motion.forward(fromId = "home", toId = "album", toIsSearchResults = false)
        val activeSession = motion.expansion
        assertNotNull(activeSession)
        assertEquals(PageStyle.Origin, motion.role("album")?.style)
        assertEquals(true, motion.role("album")?.top)
        assertEquals(PageStyle.Origin, motion.role("home")?.style)
        assertEquals(false, motion.role("home")?.top)

        // NavHost SeekableTransitionState reverses back to currentState ("home") mid-flight.
        motion.pop(fromId = "home", toId = "home", fromIsSearchResults = false, predictive = false)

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
        motion.forward(fromId = "home", toId = "album", toIsSearchResults = false)
        val activeSession = motion.expansion
        assertNotNull(activeSession)

        // NavHost flips isPop=true while segment is still (home -> album).
        motion.pop(fromId = "home", toId = "album", fromIsSearchResults = false, predictive = false)

        assertSame(activeSession, motion.expansion)
        assertEquals(PageStyle.Origin, motion.role("album")?.style)
        assertEquals(true, motion.role("album")?.top)
        assertEquals(PageStyle.Origin, motion.role("home")?.style)
        assertEquals(false, motion.role("home")?.top)
    }

    @Test
    fun normalPopWhileForwardSessionActive_preservesProgressAndWaitsForReattach() {
        val (motion, source) = testMotion()
        motion.forward(fromId = "home", toId = "album", toIsSearchResults = false)
        motion.expansion!!.progress = { 0.42f }

        // Simulate source temporarily detached while home is recomposing.
        source.coordinates = null
        motion.unregisterExpansion(source)

        motion.pop(fromId = "album", toId = "home", fromIsSearchResults = false, predictive = false)

        val returning = motion.expansion
        assertNotNull(returning)
        assertTrue(returning!!.returning)
        assertEquals(0.42f, returning.progress(), 0.001f)
        assertEquals(PageStyle.Origin, motion.role("album")?.style)

        // Frame 1: source not yet laid out -> must NOT switch to Push yet.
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
        motion.forward(fromId = "home", toId = "album", toIsSearchResults = false)
        motion.pop(fromId = "album", toId = "home", fromIsSearchResults = false, predictive = true)
        val returningSession = motion.expansion
        assertNotNull(returningSession)
        assertTrue(returningSession!!.returning)

        // NavHost drops inPredictiveBack before isPop flips and invokes forward(album -> home).
        motion.forward(fromId = "album", toId = "home", toIsSearchResults = false)

        assertSame(returningSession, motion.expansion)
        assertEquals(PageStyle.Origin, motion.role("album")?.style)
        assertEquals(true, motion.role("album")?.top)
        assertEquals(true, motion.role("album")?.predictive)
        assertEquals(PageStyle.Origin, motion.role("home")?.style)
        assertEquals(false, motion.role("home")?.top)
    }

    @Test
    fun missingReturnOriginAfterWait_fallsBackToPush() {
        val (motion, source) = testMotion()
        motion.forward(fromId = "home", toId = "album", toIsSearchResults = false)
        source.coordinates = null
        motion.unregisterExpansion(source)

        motion.pop(fromId = "album", toId = "home", fromIsSearchResults = false, predictive = false)
        val returning = motion.expansion!!

        assertFalse(motion.tryResolveReturnOrigin(returning))
        motion.fallbackMissingReturnOrigin(returning)

        assertEquals(PageStyle.Push, motion.role("album")?.style)
        assertNull(motion.role("album")?.origin)
        assertNull(motion.expansion)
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
