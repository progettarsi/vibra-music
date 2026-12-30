/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.widget

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

/**
 * Serialized track entry stored for the Quick Picks adaptive home screen widget so it renders
 * immediately offline and after process death without waiting for MusicService or Home UI.
 */
@Serializable
@Immutable
data class QuickPickWidgetItem(
    val songId: String,
    val title: String,
    val artist: String,
    val artistIds: List<String> = emptyList(),
    val artworkUrl: String? = null,
    val fallbackArtworkUrl: String? = null,
    val albumId: String? = null,
    val albumTitle: String? = null,
    val durationSec: Int = -1,
    val isExplicit: Boolean = false,
    val artCachePath: String? = null,
) {
    fun candidateArtworkUrls(): List<String> =
        listOfNotNull(
            artworkUrl?.trim()?.takeIf { it.isNotEmpty() },
            fallbackArtworkUrl?.trim()?.takeIf { it.isNotEmpty() },
        ).distinct()

    fun artworkCacheKey(): String? =
        candidateArtworkUrls().firstOrNull()?.let { url -> "$songId|$url" }
}

@Serializable
@Immutable
data class QuickPicksWidgetSnapshot(
    val items: List<QuickPickWidgetItem> = emptyList(),
    val activeMediaId: String? = null,
    val rotationOffset: Int = 0,
    val updatedAtMs: Long = 0L,
    val accentColor: Int = VibraWidgetPalette.DEFAULT_ACCENT_COLOR,
    val onAccentColor: Int = VibraWidgetPalette.DEFAULT_ON_ACCENT_COLOR,
    val dynamicBgColor: Int = VibraWidgetPalette.NOIR_SOLID_BG_COLOR,
    val dynamicBorderColor: Int = VibraWidgetPalette.NOIR_SOLID_BORDER_COLOR,
) {
    val palette: VibraWidgetPalette
        get() =
            VibraWidgetPalette(
                accentColor = accentColor,
                onAccentColor = onAccentColor,
                dynamicBgColor = dynamicBgColor,
                dynamicBorderColor = dynamicBorderColor,
            )

    companion object {
        val Empty = QuickPicksWidgetSnapshot()
    }
}

/**
 * Adaptive grid tiers for the resizable Quick Picks widget across standard, compact (5x6),
 * and tall/large launcher cell grids.
 */
enum class QuickPicksLayoutTier(
    val columns: Int,
    val rows: Int,
    val showHeader: Boolean,
) {
    /** 2x2 compact speed dial: 4 full-bleed artwork tiles with subtle bottom title scrim. */
    COMPACT_2X2(columns = 2, rows = 2, showHeader = false),

    /** 3x2 / compact 4x2 wide bar: header + 3-tile single row. */
    ROW_3X1(columns = 3, rows = 1, showHeader = true),

    /** 4x2 / 5x2 standard wide bar: header + 4-tile single row. */
    ROW_4X1(columns = 4, rows = 1, showHeader = true),

    /** 2x3 / 2x4 tall sidebar: header + 2x3 grid (6 tiles). */
    GRID_2X3(columns = 2, rows = 3, showHeader = true),

    /** 3x3 / compact 4x3 medium card: header + 3x2 grid (6 tiles). */
    GRID_3X2(columns = 3, rows = 2, showHeader = true),

    /** Wide 4x3 / 5x3 card: header + 4x2 grid (8 tiles). */
    GRID_4X2(columns = 4, rows = 2, showHeader = true),

    /** 4x4 / 5x4 full speed dial: header + 3x3 grid (9 tiles). */
    GRID_3X3(columns = 3, rows = 3, showHeader = true),
    ;

    val slotCount: Int get() = columns * rows
}

@Immutable
internal data class QuickPicksWidgetLayoutSpec(
    val tier: QuickPicksLayoutTier,
    val widthDp: Int,
    val heightDp: Int,
    val outerRadiusDp: Int,
    val paddingDp: Int,
    val tileWidthDp: Int,
    val tileHeightDp: Int,
    val tileRadiusDp: Int,
    val showArtist: Boolean,
    val isCompactSurface: Boolean,
) {
    val columns: Int get() = tier.columns
    val rows: Int get() = tier.rows
    val slotCount: Int get() = tier.slotCount
    val showHeader: Boolean get() = tier.showHeader
}

internal object QuickPicksWidgetSpec {
    private const val DEFAULT_WIDTH_DP = 340
    private const val DEFAULT_HEIGHT_DP = 164

    // Width/height breakpoints tuned across Pixel Launcher (4x5/5x5), One UI (4x5/5x6), and Smart Launcher.
    private const val NARROW_WIDTH_MAX_DP = 229
    private const val WIDE_4COL_MIN_WIDTH_DP = 305
    private const val MEDIUM_4COL_MIN_WIDTH_DP = 325

    private const val SHORT_HEIGHT_MAX_DP = 204
    private const val TALL_3ROW_MIN_HEIGHT_DP = 300
    private const val NARROW_TALL_MIN_HEIGHT_DP = 210

    private const val COMPACT_MIN_SIDE_DP = 148
    private const val STANDARD_OUTER_RADIUS_DP = 28
    private const val COMPACT_OUTER_RADIUS_DP = 24
    private const val STANDARD_PADDING_DP = 14
    private const val COMPACT_PADDING_DP = 10

    // Safe RemoteViews Binder IPC budget across all tile bitmaps + size variants (ARGB_8888 = 4 bytes/px).
    private const val MAX_TILE_IPC_BYTES = 380_000
    private const val MAX_TILE_PX = 148
    private const val MIN_TILE_PX = 72
    private const val HEADER_HEIGHT_ROW_DP = 36
    private const val HEADER_HEIGHT_GRID_DP = 40
    private const val TILE_GAP_STANDARD_DP = 8
    private const val TILE_GAP_COMPACT_DP = 7

    private const val SINGLE_VARIANT_SURFACE_MAX_PX = 280f
    private const val MULTI_VARIANT_SURFACE_MAX_PX = 200f

    fun resolve(
        widthDp: Int,
        heightDp: Int,
    ): QuickPicksWidgetLayoutSpec {
        val resolvedW = if (widthDp > 0) widthDp else DEFAULT_WIDTH_DP
        val resolvedH = if (heightDp > 0) heightDp else DEFAULT_HEIGHT_DP

        val tier =
            when {
                resolvedW <= NARROW_WIDTH_MAX_DP && resolvedH < NARROW_TALL_MIN_HEIGHT_DP ->
                    QuickPicksLayoutTier.COMPACT_2X2

                resolvedW <= NARROW_WIDTH_MAX_DP ->
                    QuickPicksLayoutTier.GRID_2X3

                resolvedH <= SHORT_HEIGHT_MAX_DP ->
                    if (resolvedW >= WIDE_4COL_MIN_WIDTH_DP) {
                        QuickPicksLayoutTier.ROW_4X1
                    } else {
                        QuickPicksLayoutTier.ROW_3X1
                    }

                resolvedH >= TALL_3ROW_MIN_HEIGHT_DP ->
                    QuickPicksLayoutTier.GRID_3X3

                else ->
                    if (resolvedW >= MEDIUM_4COL_MIN_WIDTH_DP) {
                        QuickPicksLayoutTier.GRID_4X2
                    } else {
                        QuickPicksLayoutTier.GRID_3X2
                    }
            }

        val isCompactSurface =
            tier == QuickPicksLayoutTier.COMPACT_2X2 ||
                minOf(resolvedW, resolvedH) <= COMPACT_MIN_SIDE_DP

        val showArtist =
            when (tier) {
                QuickPicksLayoutTier.COMPACT_2X2 -> false
                QuickPicksLayoutTier.ROW_3X1 -> resolvedH >= 138
                QuickPicksLayoutTier.ROW_4X1 -> resolvedH >= 145
                QuickPicksLayoutTier.GRID_2X3 -> resolvedH >= 256
                QuickPicksLayoutTier.GRID_3X2 -> resolvedH >= 218
                QuickPicksLayoutTier.GRID_4X2 -> resolvedH >= 228
                QuickPicksLayoutTier.GRID_3X3 -> resolvedH >= 312
            }

        val outerRadiusDp = if (isCompactSurface) COMPACT_OUTER_RADIUS_DP else STANDARD_OUTER_RADIUS_DP
        val paddingDp = if (isCompactSurface) COMPACT_PADDING_DP else STANDARD_PADDING_DP
        val gapDp = if (tier == QuickPicksLayoutTier.COMPACT_2X2) TILE_GAP_COMPACT_DP else TILE_GAP_STANDARD_DP
        val headerHeightDp =
            when {
                !tier.showHeader -> 0
                tier.rows == 1 -> HEADER_HEIGHT_ROW_DP
                else -> HEADER_HEIGHT_GRID_DP
            }
        val contentW = (resolvedW - paddingDp * 2 - gapDp * (tier.columns - 1)).coerceAtLeast(tier.columns * 40)
        val contentH = (resolvedH - paddingDp * 2 - headerHeightDp - gapDp * (tier.rows - 1)).coerceAtLeast(tier.rows * 40)
        val tileW = (contentW / tier.columns).coerceAtLeast(40)
        val tileH = (contentH / tier.rows).coerceAtLeast(40)
        val tileRadiusDp = (outerRadiusDp - paddingDp).coerceIn(10, 14)

        return QuickPicksWidgetLayoutSpec(
            tier = tier,
            widthDp = resolvedW,
            heightDp = resolvedH,
            outerRadiusDp = outerRadiusDp,
            paddingDp = paddingDp,
            tileWidthDp = tileW,
            tileHeightDp = tileH,
            tileRadiusDp = tileRadiusDp,
            showArtist = showArtist,
            isCompactSurface = isCompactSurface,
        )
    }

    /**
     * Computes a crisp ARGB_8888 tile bitmap long-side in pixels that guarantees the total
     * uncompressed tile payload across [tileCount] slots and [sizeVariantCount] RemoteViews
     * variants stays strictly inside Binder IPC safety margins (no TransactionTooLargeException).
     */
    fun computeTileBitmapSizePx(
        tileCount: Int,
        sizeVariantCount: Int = 1,
    ): Int {
        val safeTiles = tileCount.coerceAtLeast(1)
        val safeVariants = sizeVariantCount.coerceAtLeast(1)
        val totalSlots = safeTiles * safeVariants
        val bytesPerTile = MAX_TILE_IPC_BYTES / totalSlots
        val pixelsPerTile = (bytesPerTile / 4).coerceAtLeast(1)
        val rawSide = kotlin.math.sqrt(pixelsPerTile.toDouble()).toInt()
        // Quantize to multiples of 4px for clean bilinear sampling
        val quantized = (rawSide / 4) * 4
        return quantized.coerceIn(MIN_TILE_PX, MAX_TILE_PX)
    }

    fun computeCardSurfaceMaxPx(sizeVariantCount: Int = 1): Float =
        if (sizeVariantCount > 1) MULTI_VARIANT_SURFACE_MAX_PX else SINGLE_VARIANT_SURFACE_MAX_PX
}
