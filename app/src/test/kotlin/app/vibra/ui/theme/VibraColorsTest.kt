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
        assertTrue(oled.cardSurface.red > oled.back.red)
        assertEquals(VibraDarkColors.surface, oled.surface)
        assertEquals(VibraDarkColors.cardSurface, oled.cardSurface)
        assertEquals(VibraDarkColors.nestedSurface, oled.nestedSurface)
        assertEquals(VibraDarkColors.nestedTapped, oled.nestedTapped)
        assertEquals(VibraDarkColors.controlSurface, oled.controlSurface)
        assertEquals(VibraDarkColors.floatingSurface, oled.floatingSurface)
    }

    @Test
    fun `nested and static surface tokens match Noir hierarchy and survive surfaceStroke toggle`() {
        assertEquals(Color(0xFF16161A), VibraDarkColors.cardSurface)
        assertEquals(Color(0x0FFFFFFF), VibraDarkColors.nestedSurface)
        assertEquals(Color(0x1AFFFFFF), VibraDarkColors.nestedTapped)
        assertEquals(Color(0x17FFFFFF), VibraDarkColors.controlSurface)

        assertEquals(VibraDarkColors.cardSurface, VibraNoir.CardSurface)
        assertEquals(VibraDarkColors.nestedSurface, VibraNoir.NestedSurface)
        assertEquals(VibraDarkColors.nestedTapped, VibraNoir.NestedTapped)
        assertEquals(VibraDarkColors.controlSurface, VibraNoir.ControlSurface)

        // Progressive additive alpha hierarchy: nestedSurface (6%) < controlSurface (9%) < nestedTapped (10%)
        assertTrue(VibraDarkColors.nestedSurface.alpha < VibraDarkColors.controlSurface.alpha)
        assertTrue(VibraDarkColors.controlSurface.alpha < VibraDarkColors.nestedTapped.alpha)

        val borderless = VibraDarkColors.surfaceStroke(false)
        assertEquals(Color.Transparent, borderless.surfaceStroke)
        assertEquals(VibraDarkColors.cardSurface, borderless.cardSurface)
        assertEquals(VibraDarkColors.nestedSurface, borderless.nestedSurface)
        assertEquals(VibraDarkColors.nestedTapped, borderless.nestedTapped)
        assertEquals(VibraDarkColors.controlSurface, borderless.controlSurface)
    }
}
