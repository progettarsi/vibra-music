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

    @Test
    fun `content glass tokens match frosted slate values, alpha hierarchy, and VibraNoir aliases`() {
        assertEquals(Color(0x8524262E), VibraDarkColors.contentGlassTint)
        assertEquals(Color(0x9E2E313B), VibraDarkColors.contentGlassTapped)
        assertEquals(Color(0xBD24262E), VibraDarkColors.contentGlassFallback)

        assertEquals(VibraDarkColors.contentGlassTint, VibraNoir.ContentGlassTint)
        assertEquals(VibraDarkColors.contentGlassTapped, VibraNoir.ContentGlassTapped)
        assertEquals(VibraDarkColors.contentGlassFallback, VibraNoir.ContentGlassFallback)

        // Progressive content glass alpha hierarchy: tint (~52%) < tapped (~62%) < fallback (~74%)
        assertEquals(0.52f, VibraDarkColors.contentGlassTint.alpha, 0.01f)
        assertEquals(0.62f, VibraDarkColors.contentGlassTapped.alpha, 0.01f)
        assertEquals(0.74f, VibraDarkColors.contentGlassFallback.alpha, 0.01f)
        assertTrue(VibraDarkColors.contentGlassTint.alpha < VibraDarkColors.contentGlassTapped.alpha)
        assertTrue(VibraDarkColors.contentGlassTapped.alpha < VibraDarkColors.contentGlassFallback.alpha)

        val oled = VibraDarkColors.pureBlack(true)
        assertEquals(VibraDarkColors.contentGlassTint, oled.contentGlassTint)
        assertEquals(VibraDarkColors.contentGlassTapped, oled.contentGlassTapped)
        assertEquals(VibraDarkColors.contentGlassFallback, oled.contentGlassFallback)
    }

    @Test
    fun `resolveContentGlassColor aligns neutral screens to Dock charcoal and preserves tinted frosted glass`() {
        val base = VibraDarkColors.contentGlassTint

        // Neutral screens (no ambient screenTint) align default contentGlass tokens to Dock charcoal (#121215 / #1C1C20)
        assertEquals(VibraDarkColors.surface, resolveContentGlassColor(VibraDarkColors.contentGlassTint, Color.Unspecified))
        assertEquals(VibraDarkColors.surface, resolveContentGlassColor(VibraDarkColors.contentGlassTint, Color.Transparent))
        assertEquals(VibraDarkColors.surface, resolveContentGlassColor(VibraDarkColors.contentGlassTint, Color(0x02FF00AA)))
        assertEquals(VibraDarkColors.surfaceFallback, resolveContentGlassColor(VibraDarkColors.contentGlassFallback, Color.Unspecified))
        assertEquals(VibraDarkColors.tappedSurface, resolveContentGlassColor(VibraDarkColors.contentGlassTapped, Color.Unspecified))

        // Custom explicit base colors still pass through unchanged on neutral screens
        val customBase = Color(0x99332211)
        assertEquals(customBase, resolveContentGlassColor(customBase, Color.Unspecified))

        // Near-black tint clamps L >= 0.16 when fully mixed (within 8-bit sRGB quantization +/- 0.004)
        val nearBlack = Color(0xFF040101)
        val fullNearBlack = resolveContentGlassColor(base, nearBlack, tintMix = 1f)
        val nearBlackHsl = colorToHsl(fullNearBlack)
        assertTrue("Expected clamped L >= 0.16, got ${nearBlackHsl[2]}", nearBlackHsl[2] >= 0.155f)
        assertTrue("Expected clamped L <= 0.28, got ${nearBlackHsl[2]}", nearBlackHsl[2] <= 0.285f)
        assertEquals(base.alpha, fullNearBlack.alpha, 0.005f)

        // Bright neon tint clamps L <= 0.28 and S <= 0.62 when fully mixed (within 8-bit sRGB quantization)
        val neonGreen = Color(0xFF00FF44)
        val fullNeon = resolveContentGlassColor(base, neonGreen, tintMix = 1f)
        val neonHsl = colorToHsl(fullNeon)
        assertTrue("Expected clamped L >= 0.16, got ${neonHsl[2]}", neonHsl[2] >= 0.155f)
        assertTrue("Expected clamped L <= 0.28, got ${neonHsl[2]}", neonHsl[2] <= 0.285f)
        assertTrue("Expected clamped S <= 0.62, got ${neonHsl[1]}", neonHsl[1] <= 0.63f)
        assertEquals(base.alpha, fullNeon.alpha, 0.005f)

        // Default 30% mix harmonizes base toward tint and strictly preserves base alpha
        val blended = resolveContentGlassColor(base, Color(0xFFE03060))
        assertEquals(base.alpha, blended.alpha, 0.005f)
        assertTrue("Expected red channel lift toward crimson screen tint", blended.red > base.red)
    }

    @Test
    fun `resolveContentGlassStroke respects borderless mode and harmonizes when enabled`() {
        val borderless = VibraDarkColors.surfaceStroke(false)
        assertEquals(Color.Transparent, resolveContentGlassStroke(borderless.surfaceStroke, Color(0xFF4488FF)))
        assertEquals(Color.Transparent, resolveContentGlassStroke(Color.Transparent, Color(0xFFFF3366)))

        val enabledStroke = VibraDarkColors.surfaceStroke
        assertEquals(enabledStroke, resolveContentGlassStroke(enabledStroke, Color.Unspecified))
        assertEquals(enabledStroke, resolveContentGlassStroke(enabledStroke, Color.Transparent))

        val harmonized = resolveContentGlassStroke(enabledStroke, Color(0xFF2060FF))
        assertEquals(0.14f, harmonized.alpha, 0.005f)
        assertTrue("Expected blue-tinted border to retain higher blue than red", harmonized.blue > harmonized.red)
    }
}
