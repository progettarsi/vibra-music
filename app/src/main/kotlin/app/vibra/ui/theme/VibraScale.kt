/*
 * Vibra (2026) — Apple Dynamic Type non-linear font scaling and responsive layout metrics.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.ui.theme

import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp

/**
 * Apple HIG Dynamic Type-inspired non-linear scaling curve.
 *
 * Raw Android `sp` multiplies every text size linearly by `fontScale`, which makes body copy
 * accessible while causing large Display (`120 sp`), Hero (`88 sp`), and Headline (`36 sp`) roles
 * to clip or overflow. [VibraDynamicType] preserves 1:1 legibility scaling for body/label roles
 * (up to `1.50x`) while progressively dampening larger display tiers so visual hierarchy stays
 * intact across all accessibility sizes.
 */
object VibraDynamicType {
    const val MinScale: Float = 0.85f
    const val AccessibilityThreshold: Float = 1.30f

    /**
     * Returns the desired visual scale factor for a role with nominal size [baseSp] under a given
     * [systemFontScale]. Returns `1f` identically when [systemFontScale] is `1f` or invalid.
     */
    fun effectiveScale(
        baseSp: Float,
        systemFontScale: Float,
    ): Float {
        if (!systemFontScale.isFinite() || systemFontScale <= 0f) return 1f
        if (systemFontScale <= 1f) {
            return systemFontScale.coerceAtLeast(MinScale)
        }
        val excess = systemFontScale - 1f
        val (slope, maxScale) =
            when {
                baseSp <= 16f -> 1.00f to 1.50f
                baseSp <= 24f -> 0.72f to 1.32f
                baseSp <= 36f -> 0.50f to 1.22f
                else -> 0.25f to 1.12f
            }
        return (1f + excess * slope).coerceAtMost(maxScale)
    }

    /**
     * Converts a nominal [baseSp] into the compensated `sp` value that, once Compose multiplies by
     * [systemFontScale], renders at `baseSp * effectiveScale(baseSp, systemFontScale)` dp.
     */
    fun compensatedSp(
        baseSp: Float,
        systemFontScale: Float,
    ): Float {
        if (!systemFontScale.isFinite() || systemFontScale <= 0f) return baseSp
        return baseSp * (effectiveScale(baseSp, systemFontScale) / systemFontScale)
    }

    /** Applies the Dynamic Type curve to a single [TextStyle], preserving optical line-height ratio. */
    fun scaled(
        style: TextStyle,
        systemFontScale: Float,
    ): TextStyle {
        if (!systemFontScale.isFinite() || systemFontScale <= 0f || systemFontScale == 1f) return style
        if (!style.fontSize.isSpecified || !style.fontSize.isSp) return style
        val baseSp = style.fontSize.value
        val ratio = effectiveScale(baseSp, systemFontScale) / systemFontScale
        if (ratio == 1f) return style
        return style.copy(
            fontSize = (baseSp * ratio).sp,
            lineHeight = scaleTextUnit(style.lineHeight, ratio),
            letterSpacing = scaleTextUnit(style.letterSpacing, ratio),
        )
    }

    /** Applies the Dynamic Type curve across every role of a Material 3 [Typography]. */
    fun scaled(
        typography: Typography,
        systemFontScale: Float,
    ): Typography {
        if (!systemFontScale.isFinite() || systemFontScale <= 0f || systemFontScale == 1f) return typography
        return Typography(
            displayLarge = scaled(typography.displayLarge, systemFontScale),
            displayMedium = scaled(typography.displayMedium, systemFontScale),
            displaySmall = scaled(typography.displaySmall, systemFontScale),
            headlineLarge = scaled(typography.headlineLarge, systemFontScale),
            headlineMedium = scaled(typography.headlineMedium, systemFontScale),
            headlineSmall = scaled(typography.headlineSmall, systemFontScale),
            titleLarge = scaled(typography.titleLarge, systemFontScale),
            titleMedium = scaled(typography.titleMedium, systemFontScale),
            titleSmall = scaled(typography.titleSmall, systemFontScale),
            bodyLarge = scaled(typography.bodyLarge, systemFontScale),
            bodyMedium = scaled(typography.bodyMedium, systemFontScale),
            bodySmall = scaled(typography.bodySmall, systemFontScale),
            labelLarge = scaled(typography.labelLarge, systemFontScale),
            labelMedium = scaled(typography.labelMedium, systemFontScale),
            labelSmall = scaled(typography.labelSmall, systemFontScale),
        )
    }

    private fun scaleTextUnit(
        unit: TextUnit,
        ratio: Float,
    ): TextUnit = if (unit.isSpecified && unit.isSp) (unit.value * ratio).sp else unit
}

/** Composable convenience applying [VibraDynamicType] to any custom [TextStyle] (e.g. [VibraTextStyles]). */
@Composable
fun TextStyle.vibraDynamicScaled(): TextStyle =
    VibraDynamicType.scaled(this, LocalDensity.current.fontScale)

/** Apple-HIG-inspired horizontal width buckets (Compact phone, Standard phone, Expanded foldable/tablet). */
enum class VibraWidthClass { COMPACT, STANDARD, EXPANDED }

@Immutable
data class VibraLayoutMetrics(
    val widthClass: VibraWidthClass = VibraWidthClass.STANDARD,
    val contentGutter: Dp = VibraDimens.Gutter,
    val readableMaxWidth: Dp = 640.dp,
    val fontScale: Float = 1f,
) {
    /** True when the user's system text scale is in the accessibility range (mirrors iOS `isAccessibilityCategory`). */
    val isAccessibilityFontScale: Boolean
        get() = fontScale >= VibraDynamicType.AccessibilityThreshold
}

fun resolveVibraLayoutMetrics(
    screenWidthDp: Int,
    fontScale: Float,
): VibraLayoutMetrics {
    val safeFontScale = if (fontScale.isFinite() && fontScale > 0f) fontScale else 1f
    val widthClass =
        when {
            screenWidthDp in 1 until 360 -> VibraWidthClass.COMPACT
            screenWidthDp >= 600 -> VibraWidthClass.EXPANDED
            else -> VibraWidthClass.STANDARD
        }
    val gutter =
        when (widthClass) {
            VibraWidthClass.COMPACT -> 16.dp
            VibraWidthClass.STANDARD -> VibraDimens.Gutter
            VibraWidthClass.EXPANDED -> 24.dp
        }
    return VibraLayoutMetrics(
        widthClass = widthClass,
        contentGutter = gutter,
        readableMaxWidth = 640.dp,
        fontScale = safeFontScale,
    )
}

val LocalVibraLayoutMetrics = staticCompositionLocalOf { VibraLayoutMetrics() }

/** Constrains wide-screen content to Apple HIG's readable column width without affecting phones. */
@Composable
fun Modifier.vibraReadableWidth(): Modifier =
    this.widthIn(max = LocalVibraLayoutMetrics.current.readableMaxWidth)
