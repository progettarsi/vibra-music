/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VibraWidgetPaletteExtractorTest {
    @Test
    fun `bright yellow accent chooses dark Noir ink for crisp WCAG contrast`() {
        val yellow = 0xFFFDE047.toInt()
        val ink = VibraWidgetPaletteExtractor.bestContrastInk(yellow)
        assertEquals(VibraWidgetPalette.DARK_INK_COLOR, ink)
        assertTrue(VibraWidgetPaletteExtractor.contrastRatio(yellow, ink) >= 10.0)
    }

    @Test
    fun `deep violet and crimson accents choose pure white ink`() {
        val violet = 0xFF7C3AED.toInt()
        val crimson = 0xFFDC2626.toInt()
        assertEquals(VibraWidgetPalette.LIGHT_INK_COLOR, VibraWidgetPaletteExtractor.bestContrastInk(violet))
        assertEquals(VibraWidgetPalette.LIGHT_INK_COLOR, VibraWidgetPaletteExtractor.bestContrastInk(crimson))
    }

    @Test
    fun `dynamic solid surface clamps lightness into dark Noir range guaranteeing high white text contrast`() {
        // Stress-test: pure bright pastel cover candidates
        val palette =
            VibraWidgetPaletteExtractor.extractFromSwatches(
                VibraWidgetPaletteExtractor.SwatchCandidates(
                    vibrant = 0xFF93C5FD.toInt(),
                    lightVibrant = 0xFFDBEAFE.toInt(),
                    muted = 0xFFBFDBFE.toInt(),
                    dominant = 0xFFEFF6FF.toInt(),
                ),
            )
        val bgHsl = VibraWidgetPaletteExtractor.rgbToHsl(palette.dynamicBgColor)
        assertTrue("Expected dark lightness <= 0.14f, got ${bgHsl[2]}", bgHsl[2] in 0.08f..0.14f)
        val contrastWithWhite =
            VibraWidgetPaletteExtractor.contrastRatio(
                palette.dynamicBgColor,
                VibraWidgetPalette.LIGHT_INK_COLOR,
            )
        assertTrue("Expected contrast >= 12:1 against white text, got $contrastWithWhite", contrastWithWhite >= 12.0)
    }

    @Test
    fun `achromatic or empty cover falls back cleanly to Noir solid and monochrome accent`() {
        val palette =
            VibraWidgetPaletteExtractor.extractFromSwatches(
                VibraWidgetPaletteExtractor.SwatchCandidates(
                    dominant = 0xFFE5E5E5.toInt(),
                    muted = 0xFF808080.toInt(),
                ),
            )
        assertEquals(VibraWidgetPalette.DEFAULT_ACCENT_COLOR, palette.accentColor)
        assertEquals(VibraWidgetPalette.DARK_INK_COLOR, palette.onAccentColor)
        assertEquals(VibraWidgetPalette.NOIR_SOLID_BG_COLOR, palette.dynamicBgColor)
        assertEquals(VibraWidgetPalette.NOIR_SOLID_BORDER_COLOR, palette.dynamicBorderColor)
    }

    @Test
    fun `resolveSurfaceColors respects all three surface modes and idle fallback`() {
        val samplePalette =
            VibraWidgetPalette(
                accentColor = 0xFF7C3AED.toInt(),
                onAccentColor = 0xFFFFFFFF.toInt(),
                dynamicBgColor = 0xFF1A1326.toInt(),
                dynamicBorderColor = 0x33A78BFA,
            )

        val blur = resolveSurfaceColors(VibraWidgetConfig(VibraWidgetSurfaceMode.TRANSLUCENT_BLUR, 58), samplePalette, hasTrack = true)
        assertEquals(VibraWidgetPalette.BLUR_BASE_BG_RGB, blur.fillRgbOpaque)
        assertTrue("Expected ~58% alpha byte (147..149), got ${blur.fillAlphaByte}", blur.fillAlphaByte in 147..149)

        val solid = resolveSurfaceColors(VibraWidgetConfig(VibraWidgetSurfaceMode.NOIR_SOLID, 40), samplePalette, hasTrack = true)
        assertEquals(VibraWidgetPalette.NOIR_SOLID_BG_COLOR, solid.fillRgbOpaque)
        assertEquals(255, solid.fillAlphaByte)

        val dynamicActive = resolveSurfaceColors(VibraWidgetConfig(VibraWidgetSurfaceMode.DYNAMIC_SOLID, 58), samplePalette, hasTrack = true)
        assertEquals(0xFF1A1326.toInt(), dynamicActive.fillRgbOpaque)
        assertEquals(255, dynamicActive.fillAlphaByte)

        val dynamicIdle = resolveSurfaceColors(VibraWidgetConfig(VibraWidgetSurfaceMode.DYNAMIC_SOLID, 58), samplePalette, hasTrack = false)
        assertEquals(VibraWidgetPalette.NOIR_SOLID_BG_COLOR, dynamicIdle.fillRgbOpaque)
    }
}
