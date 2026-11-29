/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * Noir Moderno monochromatic design tokens aligned 1:1 with DESIGN.md & Figma 05 Colore.
 * Color enters the UI only in the 5 contextual exceptions (artwork, stats charge, Mix,
 * profile accent, destructive confirmations) plus Search Mood shapes.
 */
object VibraNoir {
    val Back = Color(0xFF171717)
    val Accent = Color(0xFFFFFFFF)
    val OnAccent = Color(0xFF14141A)
    val Muted = Color(0x99FFFFFF) // 60%
    val Secondary = Color(0x80FFFFFF) // 50%
    val Surface = Color(0x99171717) // 60%
    val SurfaceFallback = Color(0xEB171717) // ~92% when blur disabled
    val TappedSurface = Color(0x991F1F1F) // 60%
    val SurfaceStroke = Color(0x1AFFFFFF) // 10%
    val HairlineDivider = Color(0x14FFFFFF) // 8%
    val BadgeFill = Color(0x1EFFFFFF) // 12% subtle circular icon badge
    val SearchGlassFill = Surface // Unified 60% Noir glass surface over blurred search backdrop
    val SearchGlassStrokeTop = SurfaceStroke // Unified 10% glass perimeter stroke
    val SearchGlassStrokeBottom = SurfaceStroke // Unified 10% glass perimeter stroke
    val SearchActionButtonFill = Surface // Unified 60% Noir glass circle inside Top Result
    val Scrim = Color(0x73000000) // 45%

    val Danger = Color(0xFFFF6B6B)
    val DangerContainer = Color(0x26FF6B6B) // 15%
    val DangerSoft = Color(0xFFFF9E9E)

    val MixRed = Color(0xFFFF4D63)
    val MixGreen = Color(0xFF1DD960)
    val MixPurple = Color(0xFF8A38F5)

    // Search Mood shape luminous pastel-to-white gradients (spec / search)
    val MoodEnergy = Color(0xFFC992FF)
    val MoodEnergyHighlight = Color(0xFFFAF5FF)
    val MoodGasing = Color(0xFFFF98C0)
    val MoodGasingHighlight = Color(0xFFFFF4F8)
    val MoodChill = Color(0xFF7DC6FF)
    val MoodChillHighlight = Color(0xFFF0F8FF)
    val MoodFocus = Color(0xFF939BFF)
    val MoodFocusHighlight = Color(0xFFF3F4FF)
    val MoodLateNight = Color(0xFF818CF8)
    val MoodLateNightHighlight = Color(0xFFEEF2FF)
    val MoodFeelGood = Color(0xFF72E6AE)
    val MoodFeelGoodHighlight = Color(0xFFF0FFF7)

    // Statistics charge progression (carica: 10% / 50% / 100%)
    val ChargeLow = Color(0x55FFFFFF)
    val ChargeMid = Color(0xFF6B8AFF)
    val ChargeHigh = Color(0xFFFFB74D)
}

/** Legacy alias preserved for binary/source compatibility with untouched player modules. */
object VibraPalette {
    val Background = VibraNoir.Back
    val Primary = VibraNoir.Accent
    val OnPrimary = VibraNoir.OnAccent
    val SurfaceContainer = Color(0xFF1F1F22)
    val OnSurface = VibraNoir.Accent
    val OnSurfaceVariant = VibraNoir.Secondary
    val Secondary = VibraNoir.Muted
    val SurfaceVariant = Color(0xFF2B2B2F)
    val SecondaryContainer = Color(0xFF28282C)
    val OnSecondaryContainer = VibraNoir.Accent
    val Seed = Color(0xFFFFFFFF)
}

/** Noir Moderno dark ColorScheme used across all global app chrome. */
val VibraDarkColorScheme: ColorScheme =
    darkColorScheme(
        primary = VibraNoir.Accent,
        onPrimary = VibraNoir.OnAccent,
        primaryContainer = Color(0xFF2A2A2E),
        onPrimaryContainer = VibraNoir.Accent,
        inversePrimary = VibraNoir.Back,
        secondary = VibraNoir.Muted,
        onSecondary = VibraNoir.OnAccent,
        secondaryContainer = Color(0xFF242428),
        onSecondaryContainer = VibraNoir.Accent,
        tertiary = Color(0xFFD4D4D8),
        onTertiary = VibraNoir.OnAccent,
        tertiaryContainer = Color(0xFF2C2C30),
        onTertiaryContainer = VibraNoir.Accent,
        background = VibraNoir.Back,
        onBackground = VibraNoir.Accent,
        surface = VibraNoir.Back,
        onSurface = VibraNoir.Accent,
        surfaceVariant = Color(0xFF2B2B2F),
        onSurfaceVariant = VibraNoir.Secondary,
        surfaceTint = Color.Transparent,
        inverseSurface = VibraNoir.Accent,
        inverseOnSurface = VibraNoir.Back,
        error = VibraNoir.Danger,
        onError = Color(0xFF1A0909),
        errorContainer = VibraNoir.DangerContainer,
        onErrorContainer = VibraNoir.Danger,
        outline = Color(0x33FFFFFF),
        outlineVariant = VibraNoir.SurfaceStroke,
        scrim = Color.Black,
        surfaceBright = Color(0xFF2C2C30),
        surfaceDim = VibraNoir.Back,
        surfaceContainerLowest = Color(0xFF111111),
        surfaceContainerLow = Color(0xFF1A1A1C),
        surfaceContainer = Color(0xFF1F1F22),
        surfaceContainerHigh = Color(0xFF28282C),
        surfaceContainerHighest = Color(0xFF323236),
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
