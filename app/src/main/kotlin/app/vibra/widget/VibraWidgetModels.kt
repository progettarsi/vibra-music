/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.widget

import androidx.compose.runtime.Immutable

/**
 * Configurable surface modes for the official 4x2 VIBRA widget.
 * The 2x2 widget is full-bleed artwork and intentionally remains surface-mode independent.
 */
enum class VibraWidgetSurfaceMode {
    /** Semi-transparent dark glass (#0E0E11 @ user alpha) built for native launcher blur (One UI). */
    TRANSLUCENT_BLUR,

    /** Universal matte Noir (#111114) for every Android launcher. */
    NOIR_SOLID,

    /** Dark muted tint extracted from the current album cover, clamped for white text contrast. */
    DYNAMIC_SOLID,
    ;

    companion object {
        fun fromStored(raw: String?): VibraWidgetSurfaceMode =
            entries.firstOrNull { it.name == raw } ?: TRANSLUCENT_BLUR
    }
}

@Immutable
data class VibraWidgetConfig(
    val surfaceMode: VibraWidgetSurfaceMode = VibraWidgetSurfaceMode.TRANSLUCENT_BLUR,
    val blurOpacityPercent: Int = DEFAULT_BLUR_OPACITY_PERCENT,
) {
    val clampedOpacityPercent: Int
        get() = blurOpacityPercent.coerceIn(MIN_BLUR_OPACITY_PERCENT, MAX_BLUR_OPACITY_PERCENT)

    val blurAlphaByte: Int
        get() = ((clampedOpacityPercent / 100f) * 255f).toInt().coerceIn(0, 255)

    companion object {
        const val MIN_BLUR_OPACITY_PERCENT = 35
        const val MAX_BLUR_OPACITY_PERCENT = 80
        const val DEFAULT_BLUR_OPACITY_PERCENT = 58
    }
}

@Immutable
data class VibraWidgetPalette(
    val accentColor: Int = DEFAULT_ACCENT_COLOR,
    val onAccentColor: Int = DEFAULT_ON_ACCENT_COLOR,
    val dynamicBgColor: Int = NOIR_SOLID_BG_COLOR,
    val dynamicBorderColor: Int = NOIR_SOLID_BORDER_COLOR,
) {
    companion object {
        const val BLUR_BASE_BG_RGB: Int = 0xFF0E0E11.toInt()
        const val BLUR_BORDER_COLOR: Int = 0x21FFFFFF // ~13% white hairline
        const val NOIR_SOLID_BG_COLOR: Int = 0xFF111114.toInt()
        const val NOIR_SOLID_BORDER_COLOR: Int = 0x14FFFFFF // 8% white hairline

        const val DEFAULT_ACCENT_COLOR: Int = 0xFFFFFFFF.toInt()
        const val DEFAULT_ON_ACCENT_COLOR: Int = 0xFF14141A.toInt()
        const val DARK_INK_COLOR: Int = 0xFF111114.toInt()
        const val LIGHT_INK_COLOR: Int = 0xFFFFFFFF.toInt()

        val Default = VibraWidgetPalette()
    }
}

@Immutable
data class VibraWidgetSnapshot(
    val trackKey: String? = null,
    val title: String = "",
    val artist: String = "",
    val artistIds: List<String> = emptyList(),
    val isPlaying: Boolean = false,
    val hasTrack: Boolean = false,
    val artPath: String? = null,
    val palette: VibraWidgetPalette = VibraWidgetPalette.Default,
) {
    companion object {
        val Idle = VibraWidgetSnapshot()

        fun buildTrackKey(
            mediaId: String?,
            artworkUri: String?,
        ): String? {
            val normalizedId = mediaId?.trim().orEmpty()
            val normalizedArt = artworkUri?.trim().orEmpty()
            if (normalizedId.isEmpty() && normalizedArt.isEmpty()) return null
            return "$normalizedId|$normalizedArt"
        }

        fun extractMediaId(trackKey: String?): String? =
            trackKey?.substringBefore('|')?.trim()?.takeIf { it.isNotEmpty() }
    }
}

/** Resolved surface paint values (opaque RGB + separate alpha byte for RemoteViews tinting). */
@Immutable
internal data class ResolvedWidgetSurface(
    val fillRgbOpaque: Int,
    val fillAlphaByte: Int,
    val borderRgbOpaque: Int,
    val borderAlphaByte: Int,
)

internal fun resolveSurfaceColors(
    config: VibraWidgetConfig,
    palette: VibraWidgetPalette,
    hasTrack: Boolean,
): ResolvedWidgetSurface =
    when (config.surfaceMode) {
        VibraWidgetSurfaceMode.TRANSLUCENT_BLUR ->
            ResolvedWidgetSurface(
                fillRgbOpaque = VibraWidgetPalette.BLUR_BASE_BG_RGB,
                fillAlphaByte = config.blurAlphaByte,
                borderRgbOpaque = VibraWidgetPalette.LIGHT_INK_COLOR,
                borderAlphaByte = (VibraWidgetPalette.BLUR_BORDER_COLOR ushr 24) and 0xFF,
            )

        VibraWidgetSurfaceMode.NOIR_SOLID ->
            ResolvedWidgetSurface(
                fillRgbOpaque = VibraWidgetPalette.NOIR_SOLID_BG_COLOR,
                fillAlphaByte = 255,
                borderRgbOpaque = VibraWidgetPalette.LIGHT_INK_COLOR,
                borderAlphaByte = (VibraWidgetPalette.NOIR_SOLID_BORDER_COLOR ushr 24) and 0xFF,
            )

        VibraWidgetSurfaceMode.DYNAMIC_SOLID -> {
            val bg = if (hasTrack) palette.dynamicBgColor else VibraWidgetPalette.NOIR_SOLID_BG_COLOR
            val border = if (hasTrack) palette.dynamicBorderColor else VibraWidgetPalette.NOIR_SOLID_BORDER_COLOR
            ResolvedWidgetSurface(
                fillRgbOpaque = bg or 0xFF000000.toInt(),
                fillAlphaByte = 255,
                borderRgbOpaque = border or 0xFF000000.toInt(),
                borderAlphaByte = (border ushr 24) and 0xFF,
            )
        }
    }
