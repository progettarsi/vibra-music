/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.widget

import androidx.compose.runtime.Immutable

/**
 * Pure sizing specification for the 4x2 widget across standard (4x5 / Smart Launcher) and compact (5x6) grids.
 */
@Immutable
internal data class Widget4x2LayoutSpec(
    val isCompact: Boolean,
    val widthDp: Int,
    val heightDp: Int,
    val coverSizeDp: Int,
    val paddingDp: Int,
    val paddingEndDp: Int,
    val coverToColumnGapDp: Int,
    val outerRadiusDp: Int,
    val coverRadiusDp: Int,
)

/**
 * Pure sizing specification for the 2x2 widget preserving true iOS 60% squircle curvature
 * across both 1:1 (One UI Home / Pixel) and rectangular (Smart Launcher) grid cells.
 */
@Immutable
internal data class Widget2x2LayoutSpec(
    val widthDp: Int,
    val heightDp: Int,
    val outerRadiusDp: Int,
)

internal object VibraWidgetLayoutSpec {
    private const val COMPACT_WIDTH_THRESHOLD_DP = 295
    private const val COMPACT_HEIGHT_THRESHOLD_DP = 134

    private const val STANDARD_DEFAULT_WIDTH_DP = 340
    private const val STANDARD_DEFAULT_HEIGHT_DP = 164
    private const val STANDARD_PADDING_DP = 16
    private const val STANDARD_PADDING_END_DP = 22
    private const val STANDARD_COVER_GAP_DP = 20
    private const val STANDARD_OUTER_RADIUS_DP = 28
    private const val STANDARD_DEFAULT_COVER_DP = 128
    private const val STANDARD_MIN_COVER_DP = 92
    private const val STANDARD_MAX_COVER_DP = 148

    private const val COMPACT_DEFAULT_WIDTH_DP = 270
    private const val COMPACT_DEFAULT_HEIGHT_DP = 130
    private const val COMPACT_PADDING_DP = 13
    private const val COMPACT_PADDING_END_DP = 16
    private const val COMPACT_COVER_GAP_DP = 14
    private const val COMPACT_OUTER_RADIUS_DP = 24
    private const val COMPACT_DEFAULT_COVER_DP = 102
    private const val COMPACT_MIN_COVER_DP = 80
    private const val COMPACT_MAX_COVER_DP = 120

    private const val MAX_COVER_WIDTH_SHARE = 0.48f

    private const val DEFAULT_2X2_SIDE_DP = 164

    fun resolve4x2(
        widthDp: Int,
        heightDp: Int,
    ): Widget4x2LayoutSpec {
        val hasBounds = widthDp > 0 && heightDp > 0
        val isCompact =
            (widthDp in 1..COMPACT_WIDTH_THRESHOLD_DP) ||
                (heightDp in 1..COMPACT_HEIGHT_THRESHOLD_DP)
        val paddingDp = if (isCompact) COMPACT_PADDING_DP else STANDARD_PADDING_DP
        val paddingEndDp = if (isCompact) COMPACT_PADDING_END_DP else STANDARD_PADDING_END_DP
        val gapDp = if (isCompact) COMPACT_COVER_GAP_DP else STANDARD_COVER_GAP_DP
        val outerRadiusDp = if (isCompact) COMPACT_OUTER_RADIUS_DP else STANDARD_OUTER_RADIUS_DP
        val coverRadiusDp = (outerRadiusDp - paddingDp).coerceAtLeast(8)

        val resolvedWidthDp =
            if (widthDp > 0) widthDp else if (isCompact) COMPACT_DEFAULT_WIDTH_DP else STANDARD_DEFAULT_WIDTH_DP
        val resolvedHeightDp =
            if (heightDp > 0) heightDp else if (isCompact) COMPACT_DEFAULT_HEIGHT_DP else STANDARD_DEFAULT_HEIGHT_DP

        val coverSizeDp =
            if (!hasBounds) {
                if (isCompact) COMPACT_DEFAULT_COVER_DP else STANDARD_DEFAULT_COVER_DP
            } else {
                val innerHeight = (heightDp - paddingDp * 2).coerceAtLeast(72)
                val innerWidth = (widthDp - paddingDp - paddingEndDp - gapDp).coerceAtLeast(140)
                val maxCoverByWidth = (innerWidth * MAX_COVER_WIDTH_SHARE).toInt()
                val minCover = if (isCompact) COMPACT_MIN_COVER_DP else STANDARD_MIN_COVER_DP
                val maxCover = if (isCompact) COMPACT_MAX_COVER_DP else STANDARD_MAX_COVER_DP
                minOf(innerHeight, maxCoverByWidth).coerceIn(minCover, maxCover)
            }

        return Widget4x2LayoutSpec(
            isCompact = isCompact,
            widthDp = resolvedWidthDp,
            heightDp = resolvedHeightDp,
            coverSizeDp = coverSizeDp,
            paddingDp = paddingDp,
            paddingEndDp = paddingEndDp,
            coverToColumnGapDp = gapDp,
            outerRadiusDp = outerRadiusDp,
            coverRadiusDp = coverRadiusDp,
        )
    }

    fun resolve2x2(
        widthDp: Int,
        heightDp: Int,
    ): Widget2x2LayoutSpec {
        val resolvedWidth = if (widthDp > 0) widthDp else DEFAULT_2X2_SIDE_DP
        val resolvedHeight = if (heightDp > 0) heightDp else DEFAULT_2X2_SIDE_DP
        val minSide = minOf(resolvedWidth, resolvedHeight)
        val outerRadiusDp =
            if (minSide <= COMPACT_HEIGHT_THRESHOLD_DP) {
                COMPACT_OUTER_RADIUS_DP
            } else {
                STANDARD_OUTER_RADIUS_DP
            }
        return Widget2x2LayoutSpec(
            widthDp = resolvedWidth,
            heightDp = resolvedHeight,
            outerRadiusDp = outerRadiusDp,
        )
    }

    /**
     * Determines whether palette + artwork can be reused from cache for an incoming track event.
     * Play/Pause toggles keep the same [trackKey] and therefore avoid re-extracting Palette.
     */
    fun shouldReuseCachedArtworkAndPalette(
        cachedTrackKey: String?,
        incomingTrackKey: String?,
    ): Boolean = !cachedTrackKey.isNullOrBlank() && cachedTrackKey == incomingTrackKey
}
