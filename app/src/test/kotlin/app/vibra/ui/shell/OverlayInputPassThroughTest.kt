/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.shell

import app.vibra.ui.components.shouldInterceptSleepTimerInput
import app.vibra.ui.components.shouldMountSleepTimerOverlay
import app.vibra.ui.motion.LiquidSheetState
import app.vibra.ui.search.shouldInterceptSearchInput
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayInputPassThroughTest {
    @Test
    fun `interrupted LiquidSheet drag always settles back to non-interactive collapsed state`() =
        runBlocking {
            val sheet = LiquidSheetState(initialProgress = 0f, scope = this)
            sheet.dragRangePx = 1000f

            // User starts dragging mini-player upward ~20% (below 50% threshold)
            sheet.dragBy(-200f)
            assertTrue(sheet.isDragging)
            assertTrue(sheet.isOpenOrOpening)
            assertTrue(sheet.isInteractive)

            // Gesture is interrupted mid-drag; finally block invokes settleIfDragged(0f)
            sheet.settleIfDragged(0f)
            assertFalse(sheet.isDragging)
            assertFalse(sheet.isInteractive)
            assertEquals(0f, sheet.target, 0.001f)

            yield()
            assertEquals(0f, sheet.progress, 0.001f)
            assertFalse(sheet.isOpenOrOpening)
            assertFalse(sheet.isInteractive)
        }

    @Test
    fun `LiquidSheet collapse immediately releases interactivity while preserving visual handoff`() =
        runBlocking {
            val sheet = LiquidSheetState(initialProgress = 1f, scope = this)
            sheet.dragRangePx = 1000f

            assertTrue(sheet.isExpanded)
            assertTrue(sheet.isInteractive)
            assertTrue(sheet.isOpenOrOpening)

            // Drag slightly down while finger is still held -> remains interactive during drag
            sheet.dragBy(150f)
            assertTrue(sheet.isDragging)
            assertTrue(sheet.isInteractive)

            // Explicit collapse releases interactivity immediately (zero invisible touch trap)
            sheet.collapse()
            assertFalse(sheet.isDragging)
            assertFalse(sheet.isExpanded)
            assertFalse(sheet.isInteractive)
            assertEquals(0f, sheet.target, 0.001f)

            yield()
            assertEquals(0f, sheet.progress, 0.001f)
            assertFalse(sheet.isOpenOrOpening)
        }

    @Test
    fun `LiquidSheet snapTo and previewBack clear stale drag state deterministically`() =
        runBlocking {
            val sheet = LiquidSheetState(initialProgress = 1f, scope = this)
            sheet.dragRangePx = 1000f

            sheet.dragBy(100f)
            assertTrue(sheet.isDragging)

            sheet.previewBack(0.5f)
            assertFalse(sheet.isDragging)
            yield()
            assertTrue(sheet.progress < 1f)

            sheet.snapTo(0f)
            assertFalse(sheet.isDragging)
            assertFalse(sheet.isInteractive)
            yield()
            assertEquals(0f, sheet.progress, 0.001f)
            assertFalse(sheet.isOpenOrOpening)
        }

    @Test
    fun `sleep timer and search overlays never intercept input when closed or closing`() {
        assertFalse(shouldInterceptSleepTimerInput(isOpen = false))
        assertTrue(shouldInterceptSleepTimerInput(isOpen = true))

        assertFalse(shouldMountSleepTimerOverlay(isOpen = false, progress = 0f))
        assertFalse(shouldMountSleepTimerOverlay(isOpen = false, progress = 0.005f))
        assertFalse(shouldMountSleepTimerOverlay(isOpen = false, progress = 0.01f))
        assertTrue(shouldMountSleepTimerOverlay(isOpen = false, progress = 0.02f))
        assertTrue(shouldMountSleepTimerOverlay(isOpen = true, progress = 0f))

        assertFalse(shouldInterceptSearchInput(isActive = false))
        assertTrue(shouldInterceptSearchInput(isActive = true))
    }
}
