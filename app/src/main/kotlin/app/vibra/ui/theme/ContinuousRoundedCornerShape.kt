/*
 * Vibra (2026) — backward-compatible aliases for SmoothCornerShape (Apple/Figma G2 60% smoothing).
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.ui.theme

import androidx.compose.foundation.shape.CornerSize
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Backward-compatible alias pointing to [SmoothCornerGeometry]. */
typealias ContinuousCornerGeometry = SmoothCornerGeometry

/** Backward-compatible alias pointing to [SmoothCornerShape]. */
typealias ContinuousRoundedCornerShape = SmoothCornerShape

fun ContinuousRoundedCornerShape(
    size: Dp,
    smoothing: Float = SmoothCornerGeometry.DefaultSmoothing,
): SmoothCornerShape = SmoothCornerShape(radius = size, cornerSmoothing = smoothing)

fun ContinuousRoundedCornerShape(
    topStart: Dp = 0.dp,
    topEnd: Dp = 0.dp,
    bottomEnd: Dp = 0.dp,
    bottomStart: Dp = 0.dp,
    smoothing: Float = SmoothCornerGeometry.DefaultSmoothing,
): SmoothCornerShape =
    SmoothCornerShape(
        topStart = topStart,
        topEnd = topEnd,
        bottomEnd = bottomEnd,
        bottomStart = bottomStart,
        cornerSmoothing = smoothing,
    )

fun ContinuousRoundedCornerShape(
    percent: Int,
    smoothing: Float = SmoothCornerGeometry.DefaultSmoothing,
): SmoothCornerShape = SmoothCornerShape(percent = percent, cornerSmoothing = smoothing)
