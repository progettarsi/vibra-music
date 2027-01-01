/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.ui.lyrics

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class WordGradientStopsTest {
    private val gradient = WordGradientStops()
    private val color = Color(0xCC80A0F0)
    private val lit = color.toArgb()
    private val dim = color.copy(alpha = color.alpha * 0.25f).toArgb()

    @Test
    fun midpointKeepsExactStopsAndReusesBothBuffersDuringSweep() {
        val spans = listOf(WordSpan(0, 0f, 20f), WordSpan(1, 25f, 75f), WordSpan(2, 80f, 100f))
        fun draw(fill: Float) = gradient.update(spans, floatArrayOf(1f, fill, 0f), 100f, color, 0.25f, 1f)
        draw(0.5f)
        val x = gradient.positions
        val colors = gradient.colors
        assertArrayEquals(floatArrayOf(0f, 0f, 0.2f, 0.25f, 0.325f, 0.675f, 0.75f, 0.8f, 1f, 1f), x, 0.000001f)
        assertArrayEquals(intArrayOf(lit, lit, lit, lit, lit, dim, dim, dim, dim, dim), colors)
        draw(0.52f)
        assertSame(x, gradient.positions)
        assertSame(colors, gradient.colors)
        assertTrue(x[4] > 0.325f)
        draw(1f)
        assertEquals(8, gradient.positions.size)
        assertArrayEquals(intArrayOf(lit, lit, lit, lit, lit, dim, dim, dim), gradient.colors)
    }

    @Test
    fun overhangsAndOverlappingOrZeroWidthSpansAreClampedAcrossEveryEdge() {
        val spans = listOf(WordSpan(0, -4f, 32f), WordSpan(1, 26f, 26f), WordSpan(2, 28f, 104f))
        for (frame in 0..1000) {
            val f = frame / 1000f
            gradient.update(spans, floatArrayOf(f, 1f - f, f), 100f, color, 0.25f, 1f)
            val stops = gradient.positions
            assertEquals(0f, stops.first(), 0f)
            assertEquals(1f, stops.last(), 0f)
            assertEquals(stops.size, gradient.colors.size)
            for (i in 1 until stops.size) assertTrue(stops[i - 1] <= stops[i])
        }
    }
}
