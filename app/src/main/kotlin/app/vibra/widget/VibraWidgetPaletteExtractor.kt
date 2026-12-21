/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.widget

import android.graphics.Bitmap
import androidx.palette.graphics.Palette
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Extracts dynamic accent and dark-muted surface colors from album artwork for VIBRA widgets.
 * Pure color math lives in [extractFromSwatches] so it is deterministic and unit-testable on JVM.
 */
object VibraWidgetPaletteExtractor {
    private const val MIN_CHROMATIC_SATURATION = 0.08f

    // Expressive Play/Pause button accent band: vibrant & legible against dark widget surfaces.
    private const val ACCENT_MIN_LIGHTNESS = 0.40f
    private const val ACCENT_MAX_LIGHTNESS = 0.64f
    private const val ACCENT_MIN_SATURATION = 0.45f
    private const val ACCENT_MAX_SATURATION = 0.88f

    // Dynamic Solid surface band: dark muted tint keeping >= 10:1 contrast with white title text.
    private const val DYNAMIC_BG_MIN_LIGHTNESS = 0.09f
    private const val DYNAMIC_BG_MAX_LIGHTNESS = 0.13f
    private const val DYNAMIC_BG_MIN_SATURATION = 0.18f
    private const val DYNAMIC_BG_MAX_SATURATION = 0.34f

    private const val DYNAMIC_BORDER_ALPHA = 0x33 // ~20%

    data class SwatchCandidates(
        val vibrant: Int? = null,
        val lightVibrant: Int? = null,
        val darkVibrant: Int? = null,
        val muted: Int? = null,
        val darkMuted: Int? = null,
        val dominant: Int? = null,
    )

    fun extract(bitmap: Bitmap): VibraWidgetPalette {
        val palette =
            Palette
                .from(bitmap)
                .maximumColorCount(16)
                .clearFilters()
                .generate()
        return extractFromSwatches(
            SwatchCandidates(
                vibrant = palette.vibrantSwatch?.rgb,
                lightVibrant = palette.lightVibrantSwatch?.rgb,
                darkVibrant = palette.darkVibrantSwatch?.rgb,
                muted = palette.mutedSwatch?.rgb,
                darkMuted = palette.darkMutedSwatch?.rgb,
                dominant = palette.dominantSwatch?.rgb,
            ),
        )
    }

    fun extractFromSwatches(candidates: SwatchCandidates): VibraWidgetPalette {
        val accentSource =
            listOfNotNull(
                candidates.vibrant,
                candidates.lightVibrant,
                candidates.darkVibrant,
                candidates.muted,
                candidates.dominant,
            ).firstOrNull { rgbToHsl(it)[1] >= MIN_CHROMATIC_SATURATION }

        val accentColor =
            if (accentSource != null) {
                val hsl = rgbToHsl(accentSource)
                hslToArgb(
                    h = hsl[0],
                    s = hsl[1].coerceIn(ACCENT_MIN_SATURATION, ACCENT_MAX_SATURATION),
                    l = hsl[2].coerceIn(ACCENT_MIN_LIGHTNESS, ACCENT_MAX_LIGHTNESS),
                    alpha = 0xFF,
                )
            } else {
                VibraWidgetPalette.DEFAULT_ACCENT_COLOR
            }

        val onAccentColor = bestContrastInk(accentColor)

        val surfaceSource =
            listOfNotNull(
                candidates.darkMuted,
                candidates.muted,
                candidates.dominant,
                candidates.darkVibrant,
                candidates.vibrant,
            ).firstOrNull { rgbToHsl(it)[1] >= MIN_CHROMATIC_SATURATION }

        val dynamicBgColor: Int
        val dynamicBorderColor: Int
        if (surfaceSource != null) {
            val hsl = rgbToHsl(surfaceSource)
            dynamicBgColor =
                hslToArgb(
                    h = hsl[0],
                    s = hsl[1].coerceIn(DYNAMIC_BG_MIN_SATURATION, DYNAMIC_BG_MAX_SATURATION),
                    l = hsl[2].coerceIn(DYNAMIC_BG_MIN_LIGHTNESS, DYNAMIC_BG_MAX_LIGHTNESS),
                    alpha = 0xFF,
                )
            dynamicBorderColor =
                hslToArgb(
                    h = hsl[0],
                    s = 0.48f,
                    l = 0.72f,
                    alpha = DYNAMIC_BORDER_ALPHA,
                )
        } else {
            dynamicBgColor = VibraWidgetPalette.NOIR_SOLID_BG_COLOR
            dynamicBorderColor = VibraWidgetPalette.NOIR_SOLID_BORDER_COLOR
        }

        return VibraWidgetPalette(
            accentColor = accentColor,
            onAccentColor = onAccentColor,
            dynamicBgColor = dynamicBgColor,
            dynamicBorderColor = dynamicBorderColor,
        )
    }

    /** Chooses pure white or deep Noir ink depending on WCAG contrast ratio against [backgroundArgb]. */
    fun bestContrastInk(backgroundArgb: Int): Int {
        val contrastWhite = contrastRatio(backgroundArgb, VibraWidgetPalette.LIGHT_INK_COLOR)
        val contrastDark = contrastRatio(backgroundArgb, VibraWidgetPalette.DARK_INK_COLOR)
        return if (contrastWhite >= contrastDark) {
            VibraWidgetPalette.LIGHT_INK_COLOR
        } else {
            VibraWidgetPalette.DARK_INK_COLOR
        }
    }

    fun contrastRatio(
        firstArgb: Int,
        secondArgb: Int,
    ): Double {
        val l1 = relativeLuminance(firstArgb)
        val l2 = relativeLuminance(secondArgb)
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    fun relativeLuminance(argb: Int): Double {
        fun channel(v: Int): Double {
            val c = (v and 0xFF) / 255.0
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        val r = channel(argb ushr 16)
        val g = channel(argb ushr 8)
        val b = channel(argb)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    internal fun rgbToHsl(argb: Int): FloatArray {
        val r = ((argb ushr 16) and 0xFF) / 255f
        val g = ((argb ushr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val d = maxC - minC
        val l = (maxC + minC) * 0.5f
        val s =
            if (d <= 1e-6f) {
                0f
            } else {
                (d / (1f - abs(2f * l - 1f)).coerceAtLeast(1e-6f)).coerceIn(0f, 1f)
            }
        val rawH =
            when {
                d <= 1e-6f -> 0f
                maxC == r -> 60f * (((g - b) / d) % 6f)
                maxC == g -> 60f * (((b - r) / d) + 2f)
                else -> 60f * (((r - g) / d) + 4f)
            }
        val h = if (rawH < 0f) rawH + 360f else rawH
        return floatArrayOf(h, s, l)
    }

    internal fun hslToArgb(
        h: Float,
        s: Float,
        l: Float,
        alpha: Int = 0xFF,
    ): Int {
        val cs = s.coerceIn(0f, 1f)
        val cl = l.coerceIn(0f, 1f)
        val c = (1f - abs(2f * cl - 1f)) * cs
        val hPrime = ((h % 360f + 360f) % 360f) / 60f
        val x = c * (1f - abs(hPrime % 2f - 1f))
        val m = cl - c * 0.5f
        val r1: Float
        val g1: Float
        val b1: Float
        when {
            hPrime < 1f -> {
                r1 = c
                g1 = x
                b1 = 0f
            }
            hPrime < 2f -> {
                r1 = x
                g1 = c
                b1 = 0f
            }
            hPrime < 3f -> {
                r1 = 0f
                g1 = c
                b1 = x
            }
            hPrime < 4f -> {
                r1 = 0f
                g1 = x
                b1 = c
            }
            hPrime < 5f -> {
                r1 = x
                g1 = 0f
                b1 = c
            }
            else -> {
                r1 = c
                g1 = 0f
                b1 = x
            }
        }
        val r = ((r1 + m).coerceIn(0f, 1f) * 255f).roundToInt()
        val g = ((g1 + m).coerceIn(0f, 1f) * 255f).roundToInt()
        val b = ((b1 + m).coerceIn(0f, 1f) * 255f).roundToInt()
        return ((alpha and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
    }
}
