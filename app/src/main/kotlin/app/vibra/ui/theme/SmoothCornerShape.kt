/*
 * Vibra (2026) — Apple/Figma-style G2 smooth corners (corner smoothing 60%) with outline caching.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.ui.theme

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.runtime.Immutable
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
 * Pure-Kotlin geometry for Apple `.continuous` / Figma 60% corner smoothing (G2 continuous
 * rounded corners).
 *
 * Each corner transitions from the straight edge through a cubic Bézier shoulder whose first three
 * control points are collinear with the edge (zero curvature at entry, exact G2 continuity with
 * the straight side), into a central circular arc of radius [CornerSpec.radius], and symmetrically
 * out into the adjacent straight edge. When available straight-edge slack collapses to zero
 * (circles, pills, stadiums, or narrow rects with large radii), [CornerSpec.effectiveSmoothing]
 * automatically degrades to `0f` and takes the native `Outline.Rounded` hardware fast-path with
 * zero self-intersection.
 */
object SmoothCornerGeometry {
    /** Matches Apple iOS `.continuous` corner curve and Figma `cornerSmoothing = 0.60`. */
    const val DefaultSmoothing: Float = 0.60f

    internal const val ZeroEpsilon: Float = 0.001f
    private const val DegToRad: Float = (PI / 180.0).toFloat()

    /** Pure-Kotlin path sink allowing headless JVM verification of emitted curve segments. */
    internal interface PathSink {
        fun moveTo(x: Float, y: Float)

        fun lineTo(x: Float, y: Float)

        fun cubicTo(
            x1: Float,
            y1: Float,
            x2: Float,
            y2: Float,
            x3: Float,
            y3: Float,
        )

        fun arcTo(
            rect: Rect,
            startAngleDegrees: Float,
            sweepAngleDegrees: Float,
        )

        fun close()
    }

    @Immutable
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

        companion object {
            val Sharp = CornerSpec(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
        }
    }

    @Immutable
    data class RectGeometry(
        val width: Float,
        val height: Float,
        val topLeft: CornerSpec,
        val topRight: CornerSpec,
        val bottomRight: CornerSpec,
        val bottomLeft: CornerSpec,
    ) {
        val isEmpty: Boolean
            get() = width <= ZeroEpsilon || height <= ZeroEpsilon

        val isPureRectangle: Boolean
            get() = isEmpty || (topLeft.isSharp && topRight.isSharp && bottomRight.isSharp && bottomLeft.isSharp)

        val isPureRoundedRect: Boolean
            get() =
                !isPureRectangle &&
                    (topLeft.isSharp || topLeft.isPureArc) &&
                    (topRight.isSharp || topRight.isPureArc) &&
                    (bottomRight.isSharp || bottomRight.isPureArc) &&
                    (bottomLeft.isSharp || bottomLeft.isPureArc)
    }

    private fun sanitizeNonNegative(value: Float): Float =
        if (value.isFinite() && value > 0f) value else 0f

    fun compute(
        width: Float,
        height: Float,
        topLeft: Float,
        topRight: Float,
        bottomRight: Float,
        bottomLeft: Float,
        smoothing: Float = DefaultSmoothing,
    ): RectGeometry {
        val w = sanitizeNonNegative(width)
        val h = sanitizeNonNegative(height)
        if (w <= ZeroEpsilon || h <= ZeroEpsilon) {
            return RectGeometry(0f, 0f, CornerSpec.Sharp, CornerSpec.Sharp, CornerSpec.Sharp, CornerSpec.Sharp)
        }
        val clampedSmoothing = if (smoothing.isFinite()) smoothing.coerceIn(0f, 1f) else 0f

        // Normalize radii proportionally if adjacent corners exceed an edge length, matching
        // Compose's CornerBasedShape normalization and strictly clamping to min(w, h) / 2f when uniform.
        val halfMin = minOf(w, h) * 0.5f
        var tl = sanitizeNonNegative(topLeft)
        var tr = sanitizeNonNegative(topRight)
        var br = sanitizeNonNegative(bottomRight)
        var bl = sanitizeNonNegative(bottomLeft)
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
        // Individual corner radius cannot exceed min(w, h) when asymmetric, nor halfMin when symmetric
        // (already guaranteed by edge sums above, guarded explicitly against float rounding drift).
        val maxSingle = minOf(w, h)
        tl = tl.coerceAtMost(maxSingle)
        tr = tr.coerceAtMost(maxSingle)
        br = br.coerceAtMost(maxSingle)
        bl = bl.coerceAtMost(maxSingle)

        // Distribute remaining straight-edge slack proportionally between adjacent corners so
        // their smoothed extensions `p = (1 + effectiveS) * r` can never overlap on any edge.
        fun budget(
            edgeLen: Float,
            rSelf: Float,
            rNeighbor: Float,
        ): Float {
            if (rSelf <= ZeroEpsilon) return 0f
            val slack = (edgeLen - rSelf - rNeighbor).coerceAtLeast(0f)
            val sum = rSelf + rNeighbor
            val share = if (sum > 0f) rSelf / sum else 0f
            return (rSelf + slack * share).coerceAtMost(edgeLen)
        }

        // Guard against single-corner overshoot past halfMin when opposite corner is zero:
        // budget(edgeLen, r, 0) <= edgeLen so p <= edgeLen and never exits the rectangle.
        val tlSpec = cornerSpec(tl, minOf(budget(w, tl, tr), budget(h, tl, bl)), clampedSmoothing)
        val trSpec = cornerSpec(tr, minOf(budget(w, tr, tl), budget(h, tr, br)), clampedSmoothing)
        val brSpec = cornerSpec(br, minOf(budget(w, br, bl), budget(h, br, tr)), clampedSmoothing)
        val blSpec = cornerSpec(bl, minOf(budget(w, bl, br), budget(h, bl, tl)), clampedSmoothing)

        // Silence unused halfMin warning if symmetric clamping was already absorbed by edge scale.
        if (halfMin <= 0f) {
            return RectGeometry(0f, 0f, CornerSpec.Sharp, CornerSpec.Sharp, CornerSpec.Sharp, CornerSpec.Sharp)
        }
        return RectGeometry(w, h, tlSpec, trSpec, brSpec, blSpec)
    }

    private fun cornerSpec(
        radius: Float,
        maxP: Float,
        targetSmoothing: Float,
    ): CornerSpec {
        if (radius <= ZeroEpsilon) return CornerSpec.Sharp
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
    fun buildPath(
        path: Path,
        geom: RectGeometry,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
    ) {
        if (geom.isEmpty) return
        emitPath(
            geom = geom,
            offsetX = offsetX,
            offsetY = offsetY,
            sink =
                object : PathSink {
                    override fun moveTo(x: Float, y: Float) = path.moveTo(x, y)

                    override fun lineTo(x: Float, y: Float) = path.lineTo(x, y)

                    override fun cubicTo(
                        x1: Float,
                        y1: Float,
                        x2: Float,
                        y2: Float,
                        x3: Float,
                        y3: Float,
                    ) = path.cubicTo(x1, y1, x2, y2, x3, y3)

                    override fun arcTo(
                        rect: Rect,
                        startAngleDegrees: Float,
                        sweepAngleDegrees: Float,
                    ) = path.arcTo(rect, startAngleDegrees, sweepAngleDegrees, forceMoveTo = false)

                    override fun close() = path.close()
                },
        )
    }

    /**
     * Emits the clockwise path commands for [geom] into [sink] (offset by [offsetX], [offsetY]).
     * Used by [buildPath] and directly by pure-JVM unit tests.
     */
    internal fun emitPath(
        geom: RectGeometry,
        sink: PathSink,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
    ) {
        if (geom.isEmpty) return
        val ox = offsetX
        val oy = offsetY
        val w = geom.width
        val h = geom.height
        val tl = geom.topLeft
        val tr = geom.topRight
        val br = geom.bottomRight
        val bl = geom.bottomLeft

        // Start on the top edge right after the Top-Left corner.
        sink.moveTo(ox + tl.p, oy)

        // ── Top edge + Top-Right corner ──
        sink.lineTo(ox + w - tr.p, oy)
        if (!tr.isSharp) {
            val r = tr.radius
            val arcRect = Rect(ox + w - 2f * r, oy, ox + w, oy + 2f * r)
            if (tr.isPureArc) {
                sink.arcTo(arcRect, 270f, 90f)
            } else {
                sink.cubicTo(
                    ox + w - tr.x1,
                    oy,
                    ox + w - tr.x2,
                    oy,
                    ox + w - tr.arcStartU,
                    oy + tr.arcStartV,
                )
                if (tr.arcSweepDeg > 0.01f) {
                    sink.arcTo(arcRect, 270f + 45f * tr.effectiveSmoothing, tr.arcSweepDeg)
                }
                sink.cubicTo(
                    ox + w,
                    oy + tr.x2,
                    ox + w,
                    oy + tr.x1,
                    ox + w,
                    oy + tr.p,
                )
            }
        }

        // ── Right edge + Bottom-Right corner ──
        sink.lineTo(ox + w, oy + h - br.p)
        if (!br.isSharp) {
            val r = br.radius
            val arcRect = Rect(ox + w - 2f * r, oy + h - 2f * r, ox + w, oy + h)
            if (br.isPureArc) {
                sink.arcTo(arcRect, 0f, 90f)
            } else {
                sink.cubicTo(
                    ox + w,
                    oy + h - br.x1,
                    ox + w,
                    oy + h - br.x2,
                    ox + w - br.arcStartV,
                    oy + h - br.arcStartU,
                )
                if (br.arcSweepDeg > 0.01f) {
                    sink.arcTo(arcRect, 45f * br.effectiveSmoothing, br.arcSweepDeg)
                }
                sink.cubicTo(
                    ox + w - br.x2,
                    oy + h,
                    ox + w - br.x1,
                    oy + h,
                    ox + w - br.p,
                    oy + h,
                )
            }
        }

        // ── Bottom edge + Bottom-Left corner ──
        sink.lineTo(ox + bl.p, oy + h)
        if (!bl.isSharp) {
            val r = bl.radius
            val arcRect = Rect(ox, oy + h - 2f * r, ox + 2f * r, oy + h)
            if (bl.isPureArc) {
                sink.arcTo(arcRect, 90f, 90f)
            } else {
                sink.cubicTo(
                    ox + bl.x1,
                    oy + h,
                    ox + bl.x2,
                    oy + h,
                    ox + bl.arcStartU,
                    oy + h - bl.arcStartV,
                )
                if (bl.arcSweepDeg > 0.01f) {
                    sink.arcTo(arcRect, 90f + 45f * bl.effectiveSmoothing, bl.arcSweepDeg)
                }
                sink.cubicTo(
                    ox,
                    oy + h - bl.x2,
                    ox,
                    oy + h - bl.x1,
                    ox,
                    oy + h - bl.p,
                )
            }
        }

        // ── Left edge + Top-Left corner ──
        sink.lineTo(ox, oy + tl.p)
        if (!tl.isSharp) {
            val r = tl.radius
            val arcRect = Rect(ox, oy, ox + 2f * r, oy + 2f * r)
            if (tl.isPureArc) {
                sink.arcTo(arcRect, 180f, 90f)
            } else {
                sink.cubicTo(
                    ox,
                    oy + tl.x1,
                    ox,
                    oy + tl.x2,
                    ox + tl.arcStartV,
                    oy + tl.arcStartU,
                )
                if (tl.arcSweepDeg > 0.01f) {
                    sink.arcTo(arcRect, 180f + 45f * tl.effectiveSmoothing, tl.arcSweepDeg)
                }
                sink.cubicTo(
                    ox + tl.x2,
                    oy,
                    ox + tl.x1,
                    oy,
                    ox + tl.p,
                    oy,
                )
            }
        }

        sink.close()
    }

    /**
     * Appends an open smooth top-cap border path (left edge → smooth top-left → top edge →
     * smooth top-right → right edge) for grouped list `First` items.
     */
    fun buildTopCapBorderPath(
        path: Path,
        width: Float,
        height: Float,
        inset: Float,
        radiusPx: Float,
        smoothing: Float = DefaultSmoothing,
    ) {
        val innerW = (width - inset * 2f).coerceAtLeast(0f)
        val innerH = (height - inset).coerceAtLeast(0f)
        val geom = compute(innerW, innerH, radiusPx, radiusPx, 0f, 0f, smoothing)
        if (geom.isEmpty) return
        val ox = inset
        val oy = inset
        val tl = geom.topLeft
        val tr = geom.topRight

        path.moveTo(ox, height)
        path.lineTo(ox, oy + tl.p)
        if (!tl.isSharp) {
            val r = tl.radius
            val arcRect = Rect(ox, oy, ox + 2f * r, oy + 2f * r)
            if (tl.isPureArc) {
                path.arcTo(arcRect, 180f, 90f, forceMoveTo = false)
            } else {
                path.cubicTo(ox, oy + tl.x1, ox, oy + tl.x2, ox + tl.arcStartV, oy + tl.arcStartU)
                if (tl.arcSweepDeg > 0.01f) {
                    path.arcTo(arcRect, 180f + 45f * tl.effectiveSmoothing, tl.arcSweepDeg, forceMoveTo = false)
                }
                path.cubicTo(ox + tl.x2, oy, ox + tl.x1, oy, ox + tl.p, oy)
            }
        }
        path.lineTo(ox + innerW - tr.p, oy)
        if (!tr.isSharp) {
            val r = tr.radius
            val arcRect = Rect(ox + innerW - 2f * r, oy, ox + innerW, oy + 2f * r)
            if (tr.isPureArc) {
                path.arcTo(arcRect, 270f, 90f, forceMoveTo = false)
            } else {
                path.cubicTo(ox + innerW - tr.x1, oy, ox + innerW - tr.x2, oy, ox + innerW - tr.arcStartU, oy + tr.arcStartV)
                if (tr.arcSweepDeg > 0.01f) {
                    path.arcTo(arcRect, 270f + 45f * tr.effectiveSmoothing, tr.arcSweepDeg, forceMoveTo = false)
                }
                path.cubicTo(ox + innerW, oy + tr.x2, ox + innerW, oy + tr.x1, ox + innerW, oy + tr.p)
            }
        }
        path.lineTo(ox + innerW, height)
    }

    /**
     * Appends an open smooth bottom-cap border path (right edge → smooth bottom-right → bottom edge
     * → smooth bottom-left → left edge) for grouped list `Last` items.
     */
    fun buildBottomCapBorderPath(
        path: Path,
        width: Float,
        height: Float,
        inset: Float,
        radiusPx: Float,
        smoothing: Float = DefaultSmoothing,
    ) {
        val innerW = (width - inset * 2f).coerceAtLeast(0f)
        val innerH = (height - inset).coerceAtLeast(0f)
        val geom = compute(innerW, innerH, 0f, 0f, radiusPx, radiusPx, smoothing)
        if (geom.isEmpty) return
        val ox = inset
        val oy = 0f
        val br = geom.bottomRight
        val bl = geom.bottomLeft

        path.moveTo(ox + innerW, 0f)
        path.lineTo(ox + innerW, oy + innerH - br.p)
        if (!br.isSharp) {
            val r = br.radius
            val arcRect = Rect(ox + innerW - 2f * r, oy + innerH - 2f * r, ox + innerW, oy + innerH)
            if (br.isPureArc) {
                path.arcTo(arcRect, 0f, 90f, forceMoveTo = false)
            } else {
                path.cubicTo(ox + innerW, oy + innerH - br.x1, ox + innerW, oy + innerH - br.x2, ox + innerW - br.arcStartV, oy + innerH - br.arcStartU)
                if (br.arcSweepDeg > 0.01f) {
                    path.arcTo(arcRect, 45f * br.effectiveSmoothing, br.arcSweepDeg, forceMoveTo = false)
                }
                path.cubicTo(ox + innerW - br.x2, oy + innerH, ox + innerW - br.x1, oy + innerH, ox + innerW - br.p, oy + innerH)
            }
        }
        path.lineTo(ox + bl.p, oy + innerH)
        if (!bl.isSharp) {
            val r = bl.radius
            val arcRect = Rect(ox, oy + innerH - 2f * r, ox + 2f * r, oy + innerH)
            if (bl.isPureArc) {
                path.arcTo(arcRect, 90f, 90f, forceMoveTo = false)
            } else {
                path.cubicTo(ox + bl.x1, oy + innerH, ox + bl.x2, oy + innerH, ox + bl.arcStartU, oy + innerH - bl.arcStartV)
                if (bl.arcSweepDeg > 0.01f) {
                    path.arcTo(arcRect, 90f + 45f * bl.effectiveSmoothing, bl.arcSweepDeg, forceMoveTo = false)
                }
                path.cubicTo(ox, oy + innerH - bl.x2, ox, oy + innerH - bl.x1, ox, oy + innerH - bl.p)
            }
        }
        path.lineTo(ox, 0f)
    }
}

/**
 * Bounded LRU cache for immutable [Outline.Generic] instances keyed by exact physical geometry
 * `(width, height, topLeft, topRight, bottomRight, bottomLeft, cornerSmoothing)`.
 *
 * Keeps [SmoothCornerShape] strictly `@Immutable` (zero mutable fields on instances) while
 * sharing cached `Path` outlines across `clip`, `background`, `border`, and sibling cards of
 * identical dimensions without rebuilding paths on every frame.
 */
internal object SmoothCornerOutlineCache {
    private const val MaxEntries = 96

    data class Key(
        val widthBits: Int,
        val heightBits: Int,
        val tlBits: Int,
        val trBits: Int,
        val brBits: Int,
        val blBits: Int,
        val smoothingBits: Int,
    )

    private val lock = Any()
    private val map =
        object : LinkedHashMap<Key, Outline.Generic>(MaxEntries + 1, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Outline.Generic>?): Boolean =
                size > MaxEntries
        }

    internal fun keyOf(
        width: Float,
        height: Float,
        tl: Float,
        tr: Float,
        br: Float,
        bl: Float,
        smoothing: Float,
    ): Key =
        Key(
            widthBits = canonicalBits(width),
            heightBits = canonicalBits(height),
            tlBits = canonicalBits(tl),
            trBits = canonicalBits(tr),
            brBits = canonicalBits(br),
            blBits = canonicalBits(bl),
            smoothingBits = canonicalBits(smoothing),
        )

    private fun canonicalBits(value: Float): Int =
        if (value == 0f) 0 else value.toRawBits()

    fun getOrPut(
        key: Key,
        build: () -> Outline.Generic,
    ): Outline.Generic {
        synchronized(lock) {
            map[key]?.let { return it }
        }
        val created = build()
        synchronized(lock) {
            map[key]?.let { return it }
            map[key] = created
            return created
        }
    }

    fun clear() {
        synchronized(lock) {
            map.clear()
        }
    }

    internal fun size(): Int = synchronized(lock) { map.size }
}

/**
 * `@Immutable` [CornerBasedShape] implementing Apple `.continuous` / Figma 60% corner smoothing
 * via circular arcs and cubic Bézier shoulders.
 *
 * Fast-paths:
 * - Zero/empty size or all radii `0f` -> [Outline.Rectangle] (zero path allocation).
 * - `cornerSmoothing <= 0.001f` or saturated stadium/pill radii -> [Outline.Rounded] (native Skia
 *   hardware `CircularRRectOp`).
 * - Active smooth corners -> cached [Outline.Generic] keyed on resolved physical dimensions & radii.
 */
@Immutable
class SmoothCornerShape(
    topStart: CornerSize,
    topEnd: CornerSize,
    bottomEnd: CornerSize,
    bottomStart: CornerSize,
    val cornerSmoothing: Float = SmoothCornerGeometry.DefaultSmoothing,
) : CornerBasedShape(
        topStart = topStart,
        topEnd = topEnd,
        bottomEnd = bottomEnd,
        bottomStart = bottomStart,
    ) {
    /** Backward-compatible alias for [cornerSmoothing]. */
    val smoothing: Float get() = cornerSmoothing

    /**
     * Pure-Kotlin geometry resolution (used by [createOutline] and headless JVM unit tests to
     * verify asymmetric corners and RTL mirroring without constructing an Android `Path`).
     */
    internal fun resolveGeometry(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): SmoothCornerGeometry.RectGeometry {
        if (!size.width.isFinite() || !size.height.isFinite() ||
            size.width <= SmoothCornerGeometry.ZeroEpsilon ||
            size.height <= SmoothCornerGeometry.ZeroEpsilon
        ) {
            return SmoothCornerGeometry.compute(0f, 0f, 0f, 0f, 0f, 0f, 0f)
        }
        val ts = topStart.toPx(size, density)
        val te = topEnd.toPx(size, density)
        val be = bottomEnd.toPx(size, density)
        val bs = bottomStart.toPx(size, density)
        val isLtr = layoutDirection == LayoutDirection.Ltr
        val tl = if (isLtr) ts else te
        val tr = if (isLtr) te else ts
        val br = if (isLtr) be else bs
        val bl = if (isLtr) bs else be
        val clampedSmoothing = if (cornerSmoothing.isFinite()) cornerSmoothing.coerceIn(0f, 1f) else 0f
        return SmoothCornerGeometry.compute(
            width = size.width,
            height = size.height,
            topLeft = tl,
            topRight = tr,
            bottomRight = br,
            bottomLeft = bl,
            smoothing = if (clampedSmoothing <= SmoothCornerGeometry.ZeroEpsilon) 0f else clampedSmoothing,
        )
    }

    override fun createOutline(
        size: Size,
        topStart: Float,
        topEnd: Float,
        bottomEnd: Float,
        bottomStart: Float,
        layoutDirection: LayoutDirection,
    ): Outline {
        if (!size.width.isFinite() || !size.height.isFinite() ||
            size.width <= SmoothCornerGeometry.ZeroEpsilon ||
            size.height <= SmoothCornerGeometry.ZeroEpsilon
        ) {
            return Outline.Rectangle(Rect.Zero)
        }

        val isLtr = layoutDirection == LayoutDirection.Ltr
        val tl = if (isLtr) topStart else topEnd
        val tr = if (isLtr) topEnd else topStart
        val br = if (isLtr) bottomEnd else bottomStart
        val bl = if (isLtr) bottomStart else bottomEnd

        val clampedSmoothing = if (cornerSmoothing.isFinite()) cornerSmoothing.coerceIn(0f, 1f) else 0f

        // Fast-path: zero smoothing -> native Skia Outline.Rounded (or Rectangle if sharp).
        if (clampedSmoothing <= SmoothCornerGeometry.ZeroEpsilon) {
            val geom =
                SmoothCornerGeometry.compute(
                    width = size.width,
                    height = size.height,
                    topLeft = tl,
                    topRight = tr,
                    bottomRight = br,
                    bottomLeft = bl,
                    smoothing = 0f,
                )
            return if (geom.isPureRectangle) {
                Outline.Rectangle(size.toRect())
            } else {
                Outline.Rounded(
                    RoundRect(
                        rect = size.toRect(),
                        topLeft = CornerRadius(geom.topLeft.radius),
                        topRight = CornerRadius(geom.topRight.radius),
                        bottomRight = CornerRadius(geom.bottomRight.radius),
                        bottomLeft = CornerRadius(geom.bottomLeft.radius),
                    ),
                )
            }
        }

        val geom =
            SmoothCornerGeometry.compute(
                width = size.width,
                height = size.height,
                topLeft = tl,
                topRight = tr,
                bottomRight = br,
                bottomLeft = bl,
                smoothing = clampedSmoothing,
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
            else -> {
                val cacheKey =
                    SmoothCornerOutlineCache.keyOf(
                        width = geom.width,
                        height = geom.height,
                        tl = geom.topLeft.radius,
                        tr = geom.topRight.radius,
                        br = geom.bottomRight.radius,
                        bl = geom.bottomLeft.radius,
                        smoothing = clampedSmoothing,
                    )
                SmoothCornerOutlineCache.getOrPut(cacheKey) {
                    Outline.Generic(
                        Path().apply {
                            SmoothCornerGeometry.buildPath(this, geom)
                        },
                    )
                }
            }
        }
    }

    override fun copy(
        topStart: CornerSize,
        topEnd: CornerSize,
        bottomEnd: CornerSize,
        bottomStart: CornerSize,
    ): SmoothCornerShape =
        SmoothCornerShape(
            topStart = topStart,
            topEnd = topEnd,
            bottomEnd = bottomEnd,
            bottomStart = bottomStart,
            cornerSmoothing = cornerSmoothing,
        )

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SmoothCornerShape) return false
        return topStart == other.topStart &&
            topEnd == other.topEnd &&
            bottomEnd == other.bottomEnd &&
            bottomStart == other.bottomStart &&
            cornerSmoothing == other.cornerSmoothing
    }

    override fun hashCode(): Int {
        var result = topStart.hashCode()
        result = 31 * result + topEnd.hashCode()
        result = 31 * result + bottomEnd.hashCode()
        result = 31 * result + bottomStart.hashCode()
        result = 31 * result + cornerSmoothing.hashCode()
        return result
    }

    override fun toString(): String =
        "SmoothCornerShape(topStart=$topStart, topEnd=$topEnd, bottomEnd=$bottomEnd, bottomStart=$bottomStart, cornerSmoothing=$cornerSmoothing)"
}

/** Creates a uniform [SmoothCornerShape] with the given [radius] and [cornerSmoothing] (default 60%). */
fun SmoothCornerShape(
    radius: Dp,
    cornerSmoothing: Float = SmoothCornerGeometry.DefaultSmoothing,
): SmoothCornerShape =
    SmoothCornerShape(
        topStart = CornerSize(radius),
        topEnd = CornerSize(radius),
        bottomEnd = CornerSize(radius),
        bottomStart = CornerSize(radius),
        cornerSmoothing = cornerSmoothing,
    )

/** Creates a per-corner [SmoothCornerShape] (e.g. bottom sheets with only top corners rounded). */
fun SmoothCornerShape(
    topStart: Dp = 0.dp,
    topEnd: Dp = 0.dp,
    bottomEnd: Dp = 0.dp,
    bottomStart: Dp = 0.dp,
    cornerSmoothing: Float = SmoothCornerGeometry.DefaultSmoothing,
): SmoothCornerShape =
    SmoothCornerShape(
        topStart = CornerSize(topStart),
        topEnd = CornerSize(topEnd),
        bottomEnd = CornerSize(bottomEnd),
        bottomStart = CornerSize(bottomStart),
        cornerSmoothing = cornerSmoothing,
    )

/** Creates a percentage-based [SmoothCornerShape]. */
fun SmoothCornerShape(
    percent: Int,
    cornerSmoothing: Float = SmoothCornerGeometry.DefaultSmoothing,
): SmoothCornerShape =
    SmoothCornerShape(
        topStart = CornerSize(percent),
        topEnd = CornerSize(percent),
        bottomEnd = CornerSize(percent),
        bottomStart = CornerSize(percent),
        cornerSmoothing = cornerSmoothing,
    )

/**
 * Computes an optically concentric inner corner radius for a child placed [padding] inside a
 * container of radius [outer], clamped to at least [min].
 */
fun concentricRadius(
    outer: Dp,
    padding: Dp,
    min: Dp = 8.dp,
): Dp = (outer - padding).coerceAtLeast(min)

/**
 * Resolves the four physical pixel corner radii of any [CornerBasedShape] (including
 * [SmoothCornerShape] and `RoundedCornerShape`) without allocating a `Path`.
 */
fun extractCornerRadiiPx(
    shape: Shape,
    size: Size,
    layoutDirection: LayoutDirection,
    density: Density,
): WindowCornerPixels? {
    if (!size.width.isFinite() || !size.height.isFinite() || size.width <= 0f || size.height <= 0f) return null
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
