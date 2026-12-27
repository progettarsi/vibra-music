/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import kotlin.math.abs

/**
 * Runtime Noir Moderno design tokens provided via [LocalVibraColors] / [VibraTheme.colors].
 * Centralizes surface, stroke, divider, scrim, and semantic accent colors so Pure Black
 * (and any future theme variant) propagates uniformly across every Vibra component.
 */
@Immutable
data class VibraColors(
    val back: Color,
    val accent: Color,
    val onAccent: Color,
    val muted: Color,
    val secondary: Color,
    val surface: Color,
    val surfaceFallback: Color,
    val tappedSurface: Color,
    val cardSurface: Color,
    val nestedSurface: Color,
    val nestedTapped: Color,
    val controlSurface: Color,
    val floatingSurface: Color,
    val floatingSurfaceFallback: Color,
    val surfaceStroke: Color,
    val hairlineDivider: Color,
    val badgeFill: Color,
    val scrim: Color,
    val danger: Color,
    val dangerContainer: Color,
    val dangerSoft: Color,
    val mixRed: Color,
    val mixGreen: Color,
    val mixPurple: Color,
    val chargeLow: Color,
    val chargeMid: Color,
    val chargeHigh: Color,
    val contentGlassTint: Color = Color(0x8524262E),
    val contentGlassFallback: Color = Color(0xBD24262E),
    val contentGlassTapped: Color = Color(0x9E2E313B),
) {
    /** Unified 60% Noir glass surface over blurred search backdrop. */
    val searchGlassFill: Color get() = surface

    /** Unified 10% glass perimeter stroke. */
    val searchGlassStrokeTop: Color get() = surfaceStroke

    /** Unified 10% glass perimeter stroke. */
    val searchGlassStrokeBottom: Color get() = surfaceStroke

    /** Unified 60% Noir glass circle inside Top Result. */
    val searchActionButtonFill: Color get() = surface

    /** Subtle card/cover perimeter hairline that follows the surface-stroke toggle. */
    val cardHairlineStroke: Color
        get() = if (surfaceStroke.alpha > 0f) hairlineDivider else Color.Transparent

    fun pureBlack(apply: Boolean): VibraColors =
        if (apply) {
            copy(back = Color.Black)
        } else {
            this
        }

    fun surfaceStroke(enabled: Boolean): VibraColors =
        if (enabled) this else copy(surfaceStroke = Color.Transparent)
}

/**
 * Default Noir Moderno dark token set:
 * deep canvas (#0B0B0D) -> unified OLED charcoal surfaces & floating Dock (#121215 @ 70%).
 */
val VibraDarkColors =
    VibraColors(
        back = Color(0xFF0B0B0D),
        accent = Color(0xFFFFFFFF),
        onAccent = Color(0xFF14141A),
        muted = Color(0x99FFFFFF), // 60%
        secondary = Color(0x80FFFFFF), // 50%
        surface = Color(0xB3121215), // 70% OLED charcoal glass
        surfaceFallback = Color(0xEB121215), // ~92% when blur disabled
        tappedSurface = Color(0xB31C1C20), // 70% pressed surface
        cardSurface = Color(0xFF16161A), // Opaque Layer 1 card/group over canvas (0 GPU blur)
        nestedSurface = Color(0x0FFFFFFF), // White @ 6% additive Layer 2 inside sheets/dialogs/cards
        nestedTapped = Color(0x1AFFFFFF), // White @ 10% pressed state for nested rows/tiles
        controlSurface = Color(0x17FFFFFF), // White @ 9% additive Layer 3 for pills/badges/controls
        floatingSurface = Color(0xB3121215), // 70% floating glass (Dock)
        floatingSurfaceFallback = Color(0xF2121215), // ~95% when blur disabled
        surfaceStroke = Color(0x1AFFFFFF), // 10%
        hairlineDivider = Color(0x14FFFFFF), // 8%
        badgeFill = Color(0x1EFFFFFF), // 12% subtle circular icon badge
        scrim = Color(0x73000000), // 45%
        danger = Color(0xFFFF6B6B),
        dangerContainer = Color(0x26FF6B6B), // 15%
        dangerSoft = Color(0xFFFF9EB5),
        mixRed = Color(0xFFFF4D63),
        mixGreen = Color(0xFF1DD960),
        mixPurple = Color(0xFF8A38F5),
        chargeLow = Color(0x55FFFFFF),
        chargeMid = Color(0xFF6B8AFF),
        chargeHigh = Color(0xFFFFB74D),
        contentGlassTint = Color(0x8524262E), // 52% frosted slate content glass
        contentGlassFallback = Color(0xBD24262E), // 74% fallback (LITE / API < 31 / no backdropBlur)
        contentGlassTapped = Color(0x9E2E313B), // 62% pressed state for content glass
    )

/** CompositionLocal supplying the active [VibraColors] token set. */
val LocalVibraColors = staticCompositionLocalOf { VibraDarkColors }

/**
 * Dynamic per-screen ambient tint harmonized into content-page frosted glass surfaces
 * ([VibraColors.contentGlassTint], [VibraColors.contentGlassFallback], and optional borders).
 * Defaults to [Color.Unspecified] (neutral frosted slate).
 */
val LocalVibraContentSurfaceTint = compositionLocalOf { Color.Unspecified }

/** Pure Kotlin sRGB -> HSL conversion returning `[hue (0..360), saturation (0..1), lightness (0..1)]`. */
internal fun colorToHsl(color: Color): FloatArray {
    val r = color.red.coerceIn(0f, 1f)
    val g = color.green.coerceIn(0f, 1f)
    val b = color.blue.coerceIn(0f, 1f)
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val d = max - min
    val l = (max + min) * 0.5f
    val s =
        if (d <= 1e-6f) {
            0f
        } else {
            (d / (1f - abs(2f * l - 1f)).coerceAtLeast(1e-6f)).coerceIn(0f, 1f)
        }
    val rawH =
        when {
            d <= 1e-6f -> 0f
            max == r -> 60f * (((g - b) / d) % 6f)
            max == g -> 60f * (((b - r) / d) + 2f)
            else -> 60f * (((r - g) / d) + 4f)
        }
    val h = if (rawH < 0f) rawH + 360f else rawH
    return floatArrayOf(h, s, l)
}

private fun hslToColor(
    h: Float,
    s: Float,
    l: Float,
    alpha: Float = 1f,
): Color {
    val clampedS = s.coerceIn(0f, 1f)
    val clampedL = l.coerceIn(0f, 1f)
    val c = (1f - abs(2f * clampedL - 1f)) * clampedS
    val hPrime = ((h % 360f + 360f) % 360f) / 60f
    val x = c * (1f - abs(hPrime % 2f - 1f))
    val m = clampedL - c * 0.5f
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
    return Color(
        red = (r1 + m).coerceIn(0f, 1f),
        green = (g1 + m).coerceIn(0f, 1f),
        blue = (b1 + m).coerceIn(0f, 1f),
        alpha = alpha.coerceIn(0f, 1f),
    )
}

/**
 * Harmonizes a content-page frosted glass fill [base] toward [screenTint] while clamping the tint
 * into a dark-UI-safe HSL band (`L in [0.16, 0.28]`, `S in [0.0, 0.62]`) and preserving [base]'s alpha.
 *
 * On neutral screens without an ambient tint ([Color.Unspecified] / transparent, e.g. Settings,
 * Library, Profile, neutral chips), maps the frosted slate tokens onto the neutral OLED charcoal
 * Dock palette (`#121215` / `#1C1C20`) so neutral surfaces match the Dock while tinted screens
 * (Player, Album, Artist, Mood, Stats) preserve the frosted slate glass unchanged.
 */
fun resolveContentGlassColor(
    base: Color,
    screenTint: Color,
    tintMix: Float = 0.30f,
): Color {
    if (screenTint == Color.Unspecified || screenTint.alpha <= 0.01f) {
        return when (base) {
            VibraDarkColors.contentGlassTint -> VibraDarkColors.surface
            VibraDarkColors.contentGlassFallback -> VibraDarkColors.surfaceFallback
            VibraDarkColors.contentGlassTapped -> VibraDarkColors.tappedSurface
            else -> base
        }
    }
    val hsl = colorToHsl(screenTint)
    val normalized =
        hslToColor(
            h = hsl[0],
            s = hsl[1].coerceIn(0f, 0.62f),
            l = hsl[2].coerceIn(0.16f, 0.28f),
            alpha = 1f,
        )
    return lerp(base.copy(alpha = 1f), normalized, tintMix.coerceIn(0f, 1f)).copy(alpha = base.alpha)
}

/**
 * Harmonizes an optional content-page glass perimeter stroke toward [screenTint] as a flat uniform
 * color. Strictly returns [Color.Transparent] whenever [baseStroke] is disabled (`alpha <= 0f`).
 */
fun resolveContentGlassStroke(
    baseStroke: Color,
    screenTint: Color,
): Color {
    if (baseStroke.alpha <= 0f) return Color.Transparent
    if (screenTint == Color.Unspecified || screenTint.alpha <= 0.01f) return baseStroke
    val hsl = colorToHsl(screenTint)
    val normalizedTint =
        hslToColor(
            h = hsl[0],
            s = hsl[1].coerceIn(0f, 0.55f),
            l = hsl[2].coerceIn(0.35f, 0.65f),
            alpha = 1f,
        )
    return lerp(Color.White, normalizedTint, 0.25f).copy(alpha = 0.14f)
}

/** Idiomatic Compose accessor for Vibra design tokens. */
object VibraTheme {
    val colors: VibraColors
        @Composable
        @ReadOnlyComposable
        get() = LocalVibraColors.current

    val shapes: VibraShapeScheme
        @Composable
        @ReadOnlyComposable
        get() = LocalVibraShapes.current
}

/**
 * Static default Noir Moderno tokens for non-composable contexts, tests, and default values.
 * Inside `@Composable` UI code, prefer [VibraTheme.colors] for surface/background tokens so
 * Pure Black and future themes apply consistently.
 */
object VibraNoir {
    val Back = VibraDarkColors.back
    val Accent = VibraDarkColors.accent
    val OnAccent = VibraDarkColors.onAccent
    val Muted = VibraDarkColors.muted
    val Secondary = VibraDarkColors.secondary
    val Surface = VibraDarkColors.surface
    val SurfaceFallback = VibraDarkColors.surfaceFallback
    val TappedSurface = VibraDarkColors.tappedSurface
    val CardSurface = VibraDarkColors.cardSurface
    val ContentGlassTint = VibraDarkColors.contentGlassTint
    val ContentGlassFallback = VibraDarkColors.contentGlassFallback
    val ContentGlassTapped = VibraDarkColors.contentGlassTapped
    val NestedSurface = VibraDarkColors.nestedSurface
    val NestedTapped = VibraDarkColors.nestedTapped
    val ControlSurface = VibraDarkColors.controlSurface
    val SurfaceStroke = VibraDarkColors.surfaceStroke
    val HairlineDivider = VibraDarkColors.hairlineDivider
    val BadgeFill = VibraDarkColors.badgeFill
    val SearchGlassFill = VibraDarkColors.searchGlassFill
    val SearchGlassStrokeTop = VibraDarkColors.searchGlassStrokeTop
    val SearchGlassStrokeBottom = VibraDarkColors.searchGlassStrokeBottom
    val SearchActionButtonFill = VibraDarkColors.searchActionButtonFill
    val Scrim = VibraDarkColors.scrim

    val Danger = VibraDarkColors.danger
    val DangerContainer = VibraDarkColors.dangerContainer
    val DangerSoft = VibraDarkColors.dangerSoft

    val MixRed = VibraDarkColors.mixRed
    val MixGreen = VibraDarkColors.mixGreen
    val MixPurple = VibraDarkColors.mixPurple

    // Statistics charge progression (carica: 10% / 50% / 100%)
    val ChargeLow = VibraDarkColors.chargeLow
    val ChargeMid = VibraDarkColors.chargeMid
    val ChargeHigh = VibraDarkColors.chargeHigh
}

/** Legacy alias preserved for binary/source compatibility with untouched player modules. */
object VibraPalette {
    val Background = VibraDarkColors.back
    val Primary = VibraDarkColors.accent
    val OnPrimary = VibraDarkColors.onAccent
    val SurfaceContainer = Color(0xFF1F1F22)
    val OnSurface = VibraDarkColors.accent
    val OnSurfaceVariant = VibraDarkColors.secondary
    val Secondary = VibraDarkColors.muted
    val SurfaceVariant = Color(0xFF2B2B2F)
    val SecondaryContainer = Color(0xFF28282C)
    val OnSecondaryContainer = VibraDarkColors.accent
    val Seed = Color(0xFFFFFFFF)
}

/** Noir Moderno dark ColorScheme used across all global app chrome. */
val VibraDarkColorScheme: ColorScheme =
    darkColorScheme(
        primary = VibraDarkColors.accent,
        onPrimary = VibraDarkColors.onAccent,
        primaryContainer = Color(0xFF2A2A2E),
        onPrimaryContainer = VibraDarkColors.accent,
        inversePrimary = VibraDarkColors.back,
        secondary = VibraDarkColors.muted,
        onSecondary = VibraDarkColors.onAccent,
        secondaryContainer = Color(0xFF242428),
        onSecondaryContainer = VibraDarkColors.accent,
        tertiary = Color(0xFFD4D4D8),
        onTertiary = VibraDarkColors.onAccent,
        tertiaryContainer = Color(0xFF2C2C30),
        onTertiaryContainer = VibraDarkColors.accent,
        background = VibraDarkColors.back,
        onBackground = VibraDarkColors.accent,
        surface = VibraDarkColors.back,
        onSurface = VibraDarkColors.accent,
        surfaceVariant = Color(0xFF2B2B2F),
        onSurfaceVariant = VibraDarkColors.secondary,
        surfaceTint = Color.Transparent,
        inverseSurface = VibraDarkColors.accent,
        inverseOnSurface = VibraDarkColors.back,
        error = VibraDarkColors.danger,
        onError = Color(0xFF1A0909),
        errorContainer = VibraDarkColors.dangerContainer,
        onErrorContainer = VibraDarkColors.danger,
        outline = Color(0x33FFFFFF),
        outlineVariant = VibraDarkColors.surfaceStroke,
        scrim = Color.Black,
        surfaceBright = Color(0xFF2C2C32),
        surfaceDim = VibraDarkColors.back,
        surfaceContainerLowest = Color(0xFF08080A),
        surfaceContainerLow = Color(0xFF111113),
        surfaceContainer = Color(0xFF121215),
        surfaceContainerHigh = Color(0xFF242429),
        surfaceContainerHighest = Color(0xFF2E2E34),
    )

/** Retained for compatibility; the v2 Noir redesign is dark-first (strictly monochrome). */
val VibraLightColorScheme: ColorScheme =
    lightColorScheme(
        primary = Color(0xFF171717),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFE4E4E7),
        onPrimaryContainer = Color(0xFF171717),
        secondary = Color(0xFF52525B),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFE4E4E7),
        onSecondaryContainer = Color(0xFF171717),
        tertiary = Color(0xFF3F3F46),
        onTertiary = Color.White,
        tertiaryContainer = Color(0xFFE4E4E7),
        onTertiaryContainer = Color(0xFF171717),
        background = Color(0xFFF6F6F6),
        onBackground = Color(0xFF171717),
        surface = Color(0xFFF6F6F6),
        onSurface = Color(0xFF171717),
        surfaceVariant = Color(0xFFEAEAEF),
        onSurfaceVariant = Color(0xFF52525B),
        surfaceTint = Color.Transparent,
        outline = Color(0x33171717),
        outlineVariant = Color(0x1A171717),
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = Color(0xFFF2F2F5),
        surfaceContainer = Color(0xFFECECEE),
        surfaceContainerHigh = Color(0xFFE4E4E7),
        surfaceContainerHighest = Color(0xFFDCDCE0),
    )

fun vibraColorScheme(darkTheme: Boolean): ColorScheme = if (darkTheme) VibraDarkColorScheme else VibraLightColorScheme
