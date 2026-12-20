/*
 * Vibra (2026) — regression guard against JVM <clinit> cycles in VibraColors.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VibraColorsTest {
    @Test
    fun `accessing VibraNoir before VibraDarkColorScheme never zero-initializes scheme colors`() {
        // Touch VibraNoir first to exercise class initialization order between VibraNoir and VibraColorsKt.
        assertTrue(VibraNoir.Back.alpha > 0f)
        assertEquals(Color.White, VibraNoir.Accent)

        assertEquals(Color.White, VibraDarkColorScheme.primary)
        assertEquals(Color.White, VibraDarkColorScheme.onBackground)
        assertEquals(Color.White, VibraDarkColorScheme.onSurface)
        assertEquals(VibraDarkColors.secondary, VibraDarkColorScheme.onSurfaceVariant)
        assertEquals(VibraDarkColors.back, VibraDarkColorScheme.background)
        assertEquals(VibraDarkColors.back, VibraDarkColorScheme.surface)
        assertTrue(VibraDarkColorScheme.error.alpha > 0f)
    }

    @Test
    fun `pureBlack preserves tonal separation across canvas and unified surfaces`() {
        val oled = VibraDarkColors.pureBlack(true)
        assertEquals(Color.Black, oled.back)
        assertTrue(oled.surface.red > oled.back.red)
        assertEquals(VibraDarkColors.surface, oled.surface)
        assertEquals(VibraDarkColors.floatingSurface, oled.floatingSurface)
    }
}
