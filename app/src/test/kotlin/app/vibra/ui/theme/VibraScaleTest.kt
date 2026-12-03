/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.ui.theme

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VibraScaleTest {
    @Test
    fun dynamicTypeIsIdentityAtDefaultFontScale() {
        val style = TextStyle(fontSize = 44.sp, lineHeight = 52.sp, letterSpacing = (-0.44f).sp)
        val scaled = VibraDynamicType.scaled(style, 1f)
        assertEquals(44f, scaled.fontSize.value, 0.001f)
        assertEquals(52f, scaled.lineHeight.value, 0.001f)
        assertEquals(-0.44f, scaled.letterSpacing.value, 0.001f)
    }

    @Test
    fun dynamicTypeScalesBodyGenerouslyAndDampensDisplayTiers() {
        val systemScale = 1.5f
        val bodyEffective = VibraDynamicType.effectiveScale(14f, systemScale)
        val titleEffective = VibraDynamicType.effectiveScale(20f, systemScale)
        val headlineEffective = VibraDynamicType.effectiveScale(32f, systemScale)
        val displayEffective = VibraDynamicType.effectiveScale(88f, systemScale)

        assertEquals(1.50f, bodyEffective, 0.001f)
        assertTrue(titleEffective in 1.25f..1.35f)
        assertTrue(headlineEffective in 1.15f..1.25f)
        assertTrue(displayEffective <= 1.125f)
        assertTrue(bodyEffective > titleEffective && titleEffective > headlineEffective && headlineEffective > displayEffective)
    }

    @Test
    fun dynamicTypeCompensatedSpRendersAtTargetEffectiveSizeAndPreservesLineHeightRatio() {
        val systemScale = 1.8f
        val hero = TextStyle(fontSize = 88.sp, lineHeight = 92.sp)
        val scaled = VibraDynamicType.scaled(hero, systemScale)

        val renderedDp = scaled.fontSize.value * systemScale
        assertEquals(88f * 1.12f, renderedDp, 0.01f)
        assertEquals(92f / 88f, scaled.lineHeight.value / scaled.fontSize.value, 0.001f)
    }

    @Test
    fun dynamicTypeHandlesSmallAndInvalidFontScalesSafely() {
        assertEquals(0.85f, VibraDynamicType.effectiveScale(14f, 0.5f), 0.001f)
        assertEquals(0.90f, VibraDynamicType.effectiveScale(14f, 0.9f), 0.001f)
        for (invalid in listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertEquals(1f, VibraDynamicType.effectiveScale(16f, invalid), 0.001f)
        }
    }

    @Test
    fun layoutMetricsClassifyCompactStandardExpandedAndAccessibilityScale() {
        val compact = resolveVibraLayoutMetrics(320, 1.0f)
        assertEquals(VibraWidthClass.COMPACT, compact.widthClass)
        assertEquals(16.dp, compact.contentGutter)
        assertFalse(compact.isAccessibilityFontScale)

        val standard = resolveVibraLayoutMetrics(402, 1.35f)
        assertEquals(VibraWidthClass.STANDARD, standard.widthClass)
        assertEquals(20.dp, standard.contentGutter)
        assertTrue(standard.isAccessibilityFontScale)

        val expanded = resolveVibraLayoutMetrics(840, 1.0f)
        assertEquals(VibraWidthClass.EXPANDED, expanded.widthClass)
        assertEquals(24.dp, expanded.contentGutter)
        assertEquals(640.dp, expanded.readableMaxWidth)
    }
}
