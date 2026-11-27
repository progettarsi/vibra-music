/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.shell

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueFlightGeometryTest {
    @Test
    fun `quadraticBezier starts at start, ends at end, and arcs upward`() {
        val start = Offset(100f, 300f)
        val end = Offset(300f, 800f)
        val control = QueueFlightGeometry.controlPoint(start, end, liftAboveHighestPx = 120f)

        assertTrue(control.y < minOf(start.y, end.y))

        val atZero = QueueFlightGeometry.quadraticBezier(start, control, end, 0f)
        assertEquals(start.x, atZero.x, 0.01f)
        assertEquals(start.y, atZero.y, 0.01f)

        val atOne = QueueFlightGeometry.quadraticBezier(start, control, end, 1f)
        assertEquals(end.x, atOne.x, 0.01f)
        assertEquals(end.y, atOne.y, 0.01f)

        val atMid = QueueFlightGeometry.quadraticBezier(start, control, end, 0.5f)
        val linearMidY = (start.y + end.y) * 0.5f
        assertTrue(atMid.y < linearMidY)
    }

    @Test
    fun `scaleAt lifts by 12 percent at 28 percent then settles to endScale`() {
        assertEquals(1f, QueueFlightGeometry.scaleAt(0f, endScale = 0.5f), 0.001f)
        assertEquals(1.12f, QueueFlightGeometry.scaleAt(0.28f, endScale = 0.5f), 0.01f)
        assertEquals(0.5f, QueueFlightGeometry.scaleAt(1f, endScale = 0.5f), 0.001f)
    }

    @Test
    fun `rotationDegreesAt peaks at 12 degrees mid-flight and settles to zero`() {
        assertEquals(0f, QueueFlightGeometry.rotationDegreesAt(0f), 0.001f)
        assertEquals(12f, QueueFlightGeometry.rotationDegreesAt(0.5f), 0.01f)
        assertEquals(0f, QueueFlightGeometry.rotationDegreesAt(1f), 0.001f)
    }

    @Test
    fun `cornerRadiusPxAt morphs from startCorner to full circle`() {
        assertEquals(11f, QueueFlightGeometry.cornerRadiusPxAt(0f, startCornerPx = 11f, sizePx = 100f), 0.01f)
        assertEquals(50f, QueueFlightGeometry.cornerRadiusPxAt(1f, startCornerPx = 11f, sizePx = 100f), 0.01f)
    }
}
