/*
 * Vibra (2026) — Apple/Figma-style G2 continuous rounded corners (squircle smoothing).
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.ui.theme

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/**
 * Pure-Kotlin geometry for G2 continuous rounded corners (Apple `.continuous` / Figma 60% smoothing).
 *
 * Each corner blends from the straight edge through a cubic Bézier whose first three control points
 * are collinear with the edge (zero curvature at entry, exact G2 continuity with the straight side),
 * into a central circular arc of radius [ContinuousCornerSpec.radius], and symmetrically out into
 * the adjacent edge. When available straight slack shrinks to zero (circles, pills, stadiums),
 * [ContinuousCornerSpec.effectiveSmoothing] automatically collapses to `0f` and degenerates cleanly
 * into a pure geometric circular arc without overlap.
 */
object ContinuousCornerGeometry {
    /** Matches Apple iOS `.continuous` corner curve and Figma `cornerSmoothing = 0.60`. */
    const val DefaultSmoothing: Float = 0.60f

    private const val ZeroEpsilon = 0.001f
    private const val DegToRad = (PI / 180.0).toFloat()

    data class CornerSpec(
        val radius: Float,
        val effectiveSmoothing: Float,
        val p: Float,
        val x1: Float,
        val x2: Float,
        val arcStartU: Float,
        val arcStartV: Float,
        val arcSweepDeg: Float,
    ) {
        val isSharp: Boolean get() = radius <= ZeroEpsilon
        val isPureArc: Boolean get() = !isSharp && effectiveSmoothing <= ZeroEpsilon
    }

    data class RectGeometry(
        val width: Float,
        val height: Float,
        val topLeft: CornerSpec,
        val topRight: CornerSpec,
        val bottomRight: CornerSpec,
        val bottomLeft: CornerSpec,
    ) {
        val isPureRectangle: Boolean
            get() = topLeft.isSharp && topRight.isSharp && bottomRight.isSharp && bottomLeft.isSharp

        val isPureRoundedRect: Boolean
            get() =
                !isPureRectangle &&
                    (topLeft.isSharp || topLeft.isPureArc) &&
                    (topRight.isSharp || topRight.isPureArc) &&
                    (bottomRight.isSharp || bottomRight.isPureArc) &&
                    (bottomLeft.isSharp || bottomLeft.isPureArc)
    }

    fun compute(
        width: Float,
        height: Float,
        topLeft: Float,
        topRight: Float,
        bottomRight: Float,
        bottomLeft: Float,
        smoothing: Float = DefaultSmoothing,
    ): RectGeometry {
        val w = width.coerceAtLeast(0f)
        val h = height.coerceAtLeast(0f)
        val clampedSmoothing = smoothing.coerceIn(0f, 1f)

        // Normalize radii proportionally if adjacent corners exceed an edge length, matching
        // Compose's CornerBasedShape normalization.
        var tl = topLeft.coerceAtLeast(0f)
        var tr = topRight.coerceAtLeast(0f)
        var br = bottomRight.coerceAtLeast(0f)
        var bl = bottomLeft.coerceAtLeast(0f)
        var scale = 1f
        if (tl + tr > w && tl + tr > 0f) scale = minOf(scale, w / (tl + tr))
        if (bl + br > w && bl + br > 0f) scale = minOf(scale, w / (bl + br))
        if (tl + bl > h && tl + bl > 0f) scale = minOf(scale, h / (tl + bl))
        if (tr + br > h && tr + br > 0f) scale = minOf(scale, h / (tr + br))
        if (scale < 1f) {
            tl *= scale
            tr *= scale
            br *= scale
            bl *= scale
        }

        // Distribute remaining straight-edge slack proportionally between adjacent corners so
        // their smoothed extensions `p = (1 + effectiveS) * r` can never overlap on any edge.
        fun budget(edgeLen: Float, rSelf: Float, rNeighbor: Float): Float {
            if (rSelf <= ZeroEpsilon) return 0f
            val slack = (edgeLen - rSelf - rNeighbor).coerceAtLeast(0f)
            val share = if (rSelf + rNeighbor > 0f) rSelf / (rSelf + rNeighbor) else 0f
            return rSelf + slack * share
        }

        val tlSpec = cornerSpec(tl, minOf(budget(w, tl, tr), budget(h, tl, bl)), clampedSmoothing)
        val trSpec = cornerSpec(tr, minOf(budget(w, tr, tl), budget(h, tr, br)), clampedSmoothing)
        val brSpec = cornerSpec(br, minOf(budget(w, br, bl), budget(h, br, tr)), clampedSmoothing)
        val blSpec = cornerSpec(bl, minOf(budget(w, bl, br), budget(h, bl, tl)), clampedSmoothing)

        return RectGeometry(w, h, tlSpec, trSpec, brSpec, blSpec)
    }

    private fun cornerSpec(radius: Float, maxP: Float, targetSmoothing: Float): CornerSpec {
        if (radius <= ZeroEpsilon) {
            return CornerSpec(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
        }
        val maxSmoothing = ((maxP / radius) - 1f).coerceAtLeast(0f)
        val s = minOf(targetSmoothing, maxSmoothing)
        if (s <= ZeroEpsilon) {
            return CornerSpec(
                radius = radius,
                effectiveSmoothing = 0f,
                p = radius,
                x1 = radius,
                x2 = radius,
                arcStartU = radius,
                arcStartV = 0f,
                arcSweepDeg = 90f,
            )
        }
        val p = (1f + s) * radius
        val alpha = 45f * s * DegToRad
        val xI = radius * (1f - tan(alpha * 0.5f))
        val b = (p - xI) / 3f
        val x1 = xI + b
        val arcStartU = radius * (1f - sin(alpha))
        val arcStartV = radius * (1f - cos(alpha))
        return CornerSpec(
            radius = radius,
            effectiveSmoothing = s,
            p = p,
            x1 = x1,
            x2 = xI,
            arcStartU = arcStartU,
            arcStartV = arcStartV,
            arcSweepDeg = 90f * (1f - s),
        )
    }

    /** Appends a closed clockwise continuous-corner rectangle path for [geom] into [path]. */
    fun buildPath(path: Path, geom: RectGeometry) {
        val w = geom.width
        val h = geom.height
        val tl = geom.topLeft
        val tr = geom.topRight
        val br = geom.bottomRight
        val bl = geom.bottomLeft

        // Start on the top edge right after the Top-Left corner.
        path.moveTo(tl.p, 0f)

        // ── Top edge + Top-Right corner ──
        path.lineTo(w - tr.p, 0f)
        if (!tr.isSharp) {
            val r = tr.radius
            val arcRect = Rect(w - 2f * r, 0f, w, 2f * r)
            if (tr.isPureArc) {
                path.arcTo(arcRect, 270f, 90f, forceMoveTo = false)
            } else {
                path.cubicTo(w - tr.x1, 0f, w - tr.x2, 0f, w - tr.arcStartU, tr.arcStartV)
                if (tr.arcSweepDeg > 0.01f) {
                    path.arcTo(arcRect, 270f + 45f * tr.effectiveSmoothing, tr.arcSweepDeg, forceMoveTo = false)
                }
                path.cubicTo(w, tr.x2, w, tr.x1, w, tr.p)
            }
        }

        // ── Right edge + Bottom-Right corner ──
        path.lineTo(w, h - br.p)
        if (!br.isSharp) {
            val r = br.radius
            val arcRect = Rect(w - 2f * r, h - 2f * r, w, h)
            if (br.isPureArc) {
                path.arcTo(arcRect, 0f, 90f, forceMoveTo = false)
            } else {
                path.cubicTo(w, h - br.x1, w, h - br.x2, w - br.arcStartV, h - br.arcStartU)
                if (br.arcSweepDeg > 0.01f) {
                    path.arcTo(arcRect, 45f * br.effectiveSmoothing, br.arcSweepDeg, forceMoveTo = false)
                }
                path.cubicTo(w - br.x2, h, w - br.x1, h, w - br.p, h)
            }
        }

        // ── Bottom edge + Bottom-Left corner ──
        path.lineTo(bl.p, h)
        if (!bl.isSharp) {
            val r = bl.radius
            val arcRect = Rect(0f, h - 2f * r, 2f * r, h)
            if (bl.isPureArc) {
                path.arcTo(arcRect, 90f, 90f, forceMoveTo = false)
            } else {
                path.cubicTo(bl.x1, h, bl.x2, h, bl.arcStartU, h - bl.arcStartV)
                if (bl.arcSweepDeg > 0.01f) {
                    path.arcTo(arcRect, 90f + 45f * bl.effectiveSmoothing, bl.arcSweepDeg, forceMoveTo = false)
                }
                path.cubicTo(0f, h - bl.x2, 0f, h - bl.x1, 0f, h - bl.p)
            }
        }

        // ── Left edge + Top-Left corner ──
        path.lineTo(0f, tl.p)
        if (!tl.isSharp) {
            val r = tl.radius
            val arcRect = Rect(0f, 0f, 2f * r, 2f * r)
            if (tl.isPureArc) {
                path.arcTo(arcRect, 180f, 90f, forceMoveTo = false)
            } else {
                path.cubicTo(0f, tl.x1, 0f, tl.x2, tl.arcStartV, tl.arcStartU)
                if (tl.arcSweepDeg > 0.01f) {
                    path.arcTo(arcRect, 180f + 45f * tl.effectiveSmoothing, tl.arcSweepDeg, forceMoveTo = false)
                }
                path.cubicTo(tl.x2, 0f, tl.x1, 0f, tl.p, 0f)
            }
        }

        path.close()
    }
}

/**
 * [CornerBasedShape] implementing Apple/Figma-style G2 continuous rounded corners (squircle
 * smoothing). Drops into Material 3 `Shapes`, `Modifier.clip`, `Modifier.border`, `vibraGlassSurface`,
 * `vibraOuterShadow`, and `insetRoundedShape` identically to `RoundedCornerShape`.
 */
class ContinuousRoundedCornerShape(
    topStart: CornerSize,
    topEnd: CornerSize,
    bottomEnd: CornerSize,
    bottomStart: CornerSize,
    val smoothing: Float = ContinuousCornerGeometry.DefaultSmoothing,
) : CornerBasedShape(
        topStart = topStart,
        topEnd = topEnd,
        bottomEnd = bottomEnd,
        bottomStart = bottomStart,
    ) {
    override fun createOutline(
        size: Size,
        topStart: Float,
        topEnd: Float,
        bottomEnd: Float,
        bottomStart: Float,
        layoutDirection: LayoutDirection,
    ): Outline {
        val isLtr = layoutDirection == LayoutDirection.Ltr
        val tl = if (isLtr) topStart else topEnd
        val tr = if (isLtr) topEnd else topStart
        val br = if (isLtr) bottomEnd else bottomStart
        val bl = if (isLtr) bottomStart else bottomEnd

        val geom =
            ContinuousCornerGeometry.compute(
                width = size.width,
                height = size.height,
                topLeft = tl,
                topRight = tr,
                bottomRight = br,
                bottomLeft = bl,
                smoothing = smoothing,
            )

        return when {
            geom.isPureRectangle -> Outline.Rectangle(size.toRect())
            geom.isPureRoundedRect ->
                Outline.Rounded(
                    RoundRect(
                        rect = size.toRect(),
                        topLeft = CornerRadius(geom.topLeft.radius),
                        topRight = CornerRadius(geom.topRight.radius),
                        bottomRight = CornerRadius(geom.bottomRight.radius),
                        bottomLeft = CornerRadius(geom.bottomLeft.radius),
                    ),
                )
            else ->
                Outline.Generic(
                    Path().apply {
                        ContinuousCornerGeometry.buildPath(this, geom)
                    },
                )
        }
    }

    override fun copy(
        topStart: CornerSize,
        topEnd: CornerSize,
        bottomEnd: CornerSize,
        bottomStart: CornerSize,
    ): ContinuousRoundedCornerShape =
        ContinuousRoundedCornerShape(
            topStart = topStart,
            topEnd = topEnd,
            bottomEnd = bottomEnd,
            bottomStart = bottomStart,
            smoothing = smoothing,
        )

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ContinuousRoundedCornerShape) return false
        return topStart == other.topStart &&
            topEnd == other.topEnd &&
            bottomEnd == other.bottomEnd &&
            bottomStart == other.bottomStart &&
            smoothing == other.smoothing
    }

    override fun hashCode(): Int {
        var result = topStart.hashCode()
        result = 31 * result + topEnd.hashCode()
        result = 31 * result + bottomEnd.hashCode()
        result = 31 * result + bottomStart.hashCode()
        result = 31 * result + smoothing.hashCode()
        return result
    }

    override fun toString(): String =
        "ContinuousRoundedCornerShape(topStart=$topStart, topEnd=$topEnd, bottomEnd=$bottomEnd, bottomStart=$bottomStart, smoothing=$smoothing)"
}

fun ContinuousRoundedCornerShape(
    size: Dp,
    smoothing: Float = ContinuousCornerGeometry.DefaultSmoothing,
): ContinuousRoundedCornerShape =
    ContinuousRoundedCornerShape(
        topStart = CornerSize(size),
        topEnd = CornerSize(size),
        bottomEnd = CornerSize(size),
        bottomStart = CornerSize(size),
        smoothing = smoothing,
    )

fun ContinuousRoundedCornerShape(
    topStart: Dp = 0.dp,
    topEnd: Dp = 0.dp,
    bottomEnd: Dp = 0.dp,
    bottomStart: Dp = 0.dp,
    smoothing: Float = ContinuousCornerGeometry.DefaultSmoothing,
): ContinuousRoundedCornerShape =
    ContinuousRoundedCornerShape(
        topStart = CornerSize(topStart),
        topEnd = CornerSize(topEnd),
        bottomEnd = CornerSize(bottomEnd),
        bottomStart = CornerSize(bottomStart),
        smoothing = smoothing,
    )

fun ContinuousRoundedCornerShape(
    percent: Int,
    smoothing: Float = ContinuousCornerGeometry.DefaultSmoothing,
): ContinuousRoundedCornerShape =
    ContinuousRoundedCornerShape(
        topStart = CornerSize(percent),
        topEnd = CornerSize(percent),
        bottomEnd = CornerSize(percent),
        bottomStart = CornerSize(percent),
        smoothing = smoothing,
    )

/**
 * Resolves the four physical pixel corner radii of any [CornerBasedShape] (including
 * [ContinuousRoundedCornerShape] and `RoundedCornerShape`) without allocating a `Path`.
 */
fun extractCornerRadiiPx(
    shape: Shape,
    size: Size,
    layoutDirection: LayoutDirection,
    density: Density,
): WindowCornerPixels? {
    if (size.width <= 0f || size.height <= 0f) return null
    if (shape is CornerBasedShape) {
        val ts = shape.topStart.toPx(size, density).coerceAtLeast(0f)
        val te = shape.topEnd.toPx(size, density).coerceAtLeast(0f)
        val be = shape.bottomEnd.toPx(size, density).coerceAtLeast(0f)
        val bs = shape.bottomStart.toPx(size, density).coerceAtLeast(0f)
        val isLtr = layoutDirection == LayoutDirection.Ltr
        val limit = minOf(size.width, size.height) / 2f
        return WindowCornerPixels(
            topLeft = (if (isLtr) ts else te).coerceIn(0f, limit),
            topRight = (if (isLtr) te else ts).coerceIn(0f, limit),
            bottomRight = (if (isLtr) be else bs).coerceIn(0f, limit),
            bottomLeft = (if (isLtr) bs else be).coerceIn(0f, limit),
        )
    }
    return when (val outline = shape.createOutline(size, layoutDirection, density)) {
        is Outline.Rectangle -> WindowCornerPixels.uniform(0f)
        is Outline.Rounded -> {
            val rr = outline.roundRect
            WindowCornerPixels(
                topLeft = rr.topLeftCornerRadius.x,
                topRight = rr.topRightCornerRadius.x,
                bottomRight = rr.bottomRightCornerRadius.x,
                bottomLeft = rr.bottomLeftCornerRadius.x,
            )
        }
        is Outline.Generic -> null
    }
}
