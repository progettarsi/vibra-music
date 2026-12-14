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
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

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
) {
    /** Unified 60% Noir glass surface over blurred search backdrop. */
    val searchGlassFill: Color get() = surface

    /** Unified 10% glass perimeter stroke. */
    val searchGlassStrokeTop: Color get() = surfaceStroke

    /** Unified 10% glass perimeter stroke. */
    val searchGlassStrokeBottom: Color get() = surfaceStroke

    /** Unified 60% Noir glass circle inside Top Result. */
    val searchActionButtonFill: Color get() = surface

    fun pureBlack(apply: Boolean): VibraColors =
        if (apply) {
            copy(
                back = Color.Black,
                surface = Color(0x99121215), // 60% deep charcoal so cards still separate on OLED black
                surfaceFallback = Color(0xEB121215), // ~92% when blur disabled
                tappedSurface = Color(0x991C1C20), // 60% pressed surface
                floatingSurface = Color(0xCC1E1E23), // 80% elevated floating Dock on OLED black
                floatingSurfaceFallback = Color(0xF21E1E23), // ~95% when blur disabled
            )
        } else {
            this
        }
}

/**
 * Default Noir Moderno dark token set with 3-tier tonal hierarchy:
 * deep canvas (#0F0F11) -> glass cards (#1C1C20 @ 60%) -> floating Dock (#242429 @ 78%).
 */
val VibraDarkColors =
    VibraColors(
        back = Color(0xFF0F0F11),
        accent = Color(0xFFFFFFFF),
        onAccent = Color(0xFF14141A),
        muted = Color(0x99FFFFFF), // 60%
        secondary = Color(0x80FFFFFF), // 50%
        surface = Color(0x991C1C20), // 60% elevated above deep Noir canvas
        surfaceFallback = Color(0xEB1C1C20), // ~92% when blur disabled
        tappedSurface = Color(0x9926262B), // 60%
        floatingSurface = Color(0xC7242429), // 78% elevated floating glass (Dock)
        floatingSurfaceFallback = Color(0xF2242429), // ~95% when blur disabled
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
    )

/** CompositionLocal supplying the active [VibraColors] token set. */
val LocalVibraColors = staticCompositionLocalOf { VibraDarkColors }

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
        surfaceContainerLowest = Color(0xFF0A0A0C),
        surfaceContainerLow = Color(0xFF141417),
        surfaceContainer = Color(0xFF1C1C20),
        surfaceContainerHigh = Color(0xFF242429),
        surfaceContainerHighest = Color(0xFF2E2E34),
    )

/** Retained for compatibility; the v2 Noir redesign is dark-first. */
val VibraLightColorScheme: ColorScheme =
    lightColorScheme(
        primary = Color(0xFF171717),
        onPrimary = Color.White,
        background = Color(0xFFF6F6F6),
        onBackground = Color(0xFF171717),
        surface = Color(0xFFF6F6F6),
        onSurface = Color(0xFF171717),
        surfaceContainer = Color(0xFFECECEE),
    )

fun vibraColorScheme(darkTheme: Boolean): ColorScheme = if (darkTheme) VibraDarkColorScheme else VibraLightColorScheme
