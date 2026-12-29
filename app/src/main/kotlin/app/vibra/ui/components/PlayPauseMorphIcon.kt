/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.clearAndSetSemantics
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.LiquidSpeed
import app.vibra.ui.motion.rememberReducedMotion
import kotlin.math.hypot

/**
 * Pure JVM-testable geometry for morphing between the Solar Bold Play triangle (`progress = 0f`)
 * and the Solar Bold Pause double bars (`progress = 1f`) inside a `24 × 24` normalized viewport.
 *
 * At `progress = 0f`, the Play icon is represented as a single rounded quad with a tangent-continuous
 * ($C^1$) rounded right tip (`TR = (21.4, 10.2)`, `BR = (21.4, 13.8)`, trim `1.8` = half tip span,
 * optically right-biased at center `13.4` with rendered height `~17.9/24`). Splitting vertically at
 * `x = 13.4` yields two halves whose union at `p -> 0+` matches the single-path Play glyph with zero
 * visual jump and unfolds smoothly into the exact `ic_solar_pause_bold.xml` bars (`[5.5..11.0]` &
 * `[13.0..18.5]`, `y in [3.0..21.0]`, `r = 2.25`) at `p = 1f`.
 */
internal object PlayPauseMorphGeometry {
    const val VIEWPORT = 24f
    const val SINGLE_PATH_THRESHOLD = 0.001f

    // Single-path Play polygon (clockwise: TL, TipTop, TipBottom, BL) and corner trims.
    // Optically right-biased (x in [5.4, 21.4], center 13.4) with rendered height ~17.9/24
    // matching Solar Bold Pause bars (18.0/24) and C1 tangent-continuous tip arc (trim = 1.8).
    private val PLAY_SINGLE_X = floatArrayOf(5.4f, 21.4f, 21.4f, 5.4f)
    private val PLAY_SINGLE_Y = floatArrayOf(2.0f, 10.2f, 13.8f, 22.0f)
    private val PLAY_SINGLE_TRIM = floatArrayOf(3.4f, 1.8f, 1.8f, 3.4f)

    // Left half endpoints (Play -> Pause left bar: x in [5.5, 11.0], y in [3.0, 21.0], r = 2.25).
    private val LEFT_PLAY_X = floatArrayOf(5.4f, 13.4f, 13.4f, 5.4f)
    private val LEFT_PLAY_Y = floatArrayOf(2.0f, 6.1f, 17.9f, 22.0f)
    private val LEFT_PLAY_TRIM = floatArrayOf(3.4f, 0.0f, 0.0f, 3.4f)

    private val LEFT_PAUSE_X = floatArrayOf(5.5f, 11.0f, 11.0f, 5.5f)
    private val LEFT_PAUSE_Y = floatArrayOf(3.0f, 3.0f, 21.0f, 21.0f)
    private val LEFT_PAUSE_TRIM = floatArrayOf(2.25f, 2.25f, 2.25f, 2.25f)

    // Right half endpoints (Play -> Pause right bar: x in [13.0, 18.5], y in [3.0, 21.0], r = 2.25).
    private val RIGHT_PLAY_X = floatArrayOf(13.4f, 21.4f, 21.4f, 13.4f)
    private val RIGHT_PLAY_Y = floatArrayOf(6.1f, 10.2f, 13.8f, 17.9f)
    private val RIGHT_PLAY_TRIM = floatArrayOf(0.0f, 1.8f, 1.8f, 0.0f)

    private val RIGHT_PAUSE_X = floatArrayOf(13.0f, 18.5f, 18.5f, 13.0f)
    private val RIGHT_PAUSE_Y = floatArrayOf(3.0f, 3.0f, 21.0f, 21.0f)
    private val RIGHT_PAUSE_TRIM = floatArrayOf(2.25f, 2.25f, 2.25f, 2.25f)

    private const val PLAY_SLOPE = 0.5125f
    private const val MAX_SEAM_OVERLAP = 0.25f
    private const val SEAM_OVERLAP_FADE_END = 0.25f

    /** Mutable zero-allocation scratch buffer holding one 4-vertex rounded quad in viewport units. */
    class QuadBuffer {
        val x = FloatArray(4)
        val y = FloatArray(4)
        val trim = FloatArray(4)
    }

    /** Clamps spring overshoot safely to `[0f, 1f]`. */
    fun clampProgress(progress: Float): Float =
        if (progress.isFinite()) progress.coerceIn(0f, 1f) else 0f

    /** Returns true when a single unified Play path should be drawn (avoids alpha seam at rest). */
    fun useSinglePlayPath(progress: Float): Boolean = clampProgress(progress) <= SINGLE_PATH_THRESHOLD

    /** Decaying anti-seam overlap applied to internal split edges during early morph `[0, 0.25]`. */
    fun seamOverlap(progress: Float): Float {
        val p = clampProgress(progress)
        if (p >= SEAM_OVERLAP_FADE_END) return 0f
        return MAX_SEAM_OVERLAP * (1f - p / SEAM_OVERLAP_FADE_END)
    }

    fun fillSinglePlay(out: QuadBuffer) {
        for (i in 0 until 4) {
            out.x[i] = PLAY_SINGLE_X[i]
            out.y[i] = PLAY_SINGLE_Y[i]
            out.trim[i] = PLAY_SINGLE_TRIM[i]
        }
    }

    fun fillLeftHalf(
        progress: Float,
        out: QuadBuffer,
    ) {
        val p = clampProgress(progress)
        val ov = seamOverlap(p)
        for (i in 0 until 4) {
            out.x[i] = LEFT_PLAY_X[i] + (LEFT_PAUSE_X[i] - LEFT_PLAY_X[i]) * p
            out.y[i] = LEFT_PLAY_Y[i] + (LEFT_PAUSE_Y[i] - LEFT_PLAY_Y[i]) * p
            out.trim[i] = LEFT_PLAY_TRIM[i] + (LEFT_PAUSE_TRIM[i] - LEFT_PLAY_TRIM[i]) * p
        }
        if (ov > 0f) {
            // Extend internal right edge slightly right along the top/bottom Play diagonals.
            out.x[1] += ov
            out.y[1] += ov * PLAY_SLOPE
            out.x[2] += ov
            out.y[2] -= ov * PLAY_SLOPE
        }
    }

    fun fillRightHalf(
        progress: Float,
        out: QuadBuffer,
    ) {
        val p = clampProgress(progress)
        val ov = seamOverlap(p)
        for (i in 0 until 4) {
            out.x[i] = RIGHT_PLAY_X[i] + (RIGHT_PAUSE_X[i] - RIGHT_PLAY_X[i]) * p
            out.y[i] = RIGHT_PLAY_Y[i] + (RIGHT_PAUSE_Y[i] - RIGHT_PLAY_Y[i]) * p
            out.trim[i] = RIGHT_PLAY_TRIM[i] + (RIGHT_PAUSE_TRIM[i] - RIGHT_PLAY_TRIM[i]) * p
        }
        if (ov > 0f) {
            // Extend internal left edge slightly left along the top/bottom Play diagonals.
            out.x[0] -= ov
            out.y[0] -= ov * PLAY_SLOPE
            out.x[3] -= ov
            out.y[3] += ov * PLAY_SLOPE
        }
    }

    /**
     * Writes a rounded 4-vertex polygon from [quad] into [path], scaled from `24 × 24` viewport
     * coordinates to `[width, height]`. Each corner trim is clamped to `0.5 * min(edgeLen)` so
     * adjacent corners can meet with exact tangent continuity without ever crossing.
     */
    fun writeRoundedQuad(
        quad: QuadBuffer,
        width: Float,
        height: Float,
        path: Path,
    ) {
        val sx = width / VIEWPORT
        val sy = height / VIEWPORT
        val sTrim = minOf(sx, sy)
        path.reset()
        for (i in 0 until 4) {
            val prev = (i + 3) and 3
            val next = (i + 1) and 3

            val vx = quad.x[i] * sx
            val vy = quad.y[i] * sy

            val dxPrev = quad.x[prev] * sx - vx
            val dyPrev = quad.y[prev] * sy - vy
            val lenPrev = hypot(dxPrev, dyPrev)

            val dxNext = quad.x[next] * sx - vx
            val dyNext = quad.y[next] * sy - vy
            val lenNext = hypot(dxNext, dyNext)

            val maxTrim = minOf(lenPrev, lenNext) * 0.5f
            val t = (quad.trim[i] * sTrim).coerceIn(0f, maxTrim)

            val inX = if (lenPrev > 1e-4f && t > 0f) vx + dxPrev / lenPrev * t else vx
            val inY = if (lenPrev > 1e-4f && t > 0f) vy + dyPrev / lenPrev * t else vy
            val outX = if (lenNext > 1e-4f && t > 0f) vx + dxNext / lenNext * t else vx
            val outY = if (lenNext > 1e-4f && t > 0f) vy + dyNext / lenNext * t else vy

            if (i == 0) {
                path.moveTo(inX, inY)
            } else {
                path.lineTo(inX, inY)
            }
            if (t > 1e-4f) {
                path.quadraticTo(vx, vy, outX, outY)
            }
        }
        path.close()
    }
}

/**
 * 120 Hz zero-allocation morphing Play <-> Pause glyph in Solar Bold proportions.
 * Executes purely in the `Canvas` draw phase (zero recompositions per frame).
 */
@Composable
fun PlayPauseMorphIcon(
    isPlaying: Boolean,
    tint: Color,
    modifier: Modifier = Modifier,
    animateMorph: Boolean = true,
) {
    val animationsDisabled = rememberReducedMotion() || !animateMorph
    val morphSpec = if (animationsDisabled) snap<Float>() else Liquid.spatial(LiquidSpeed.Fast)
    // Keep as State<Float> without `by` so per-frame updates stay strictly inside Canvas draw.
    val progressState =
        animateFloatAsState(
            targetValue = if (isPlaying) 1f else 0f,
            animationSpec = morphSpec,
            label = "playPauseIconMorph",
        )
    val leftQuad = remember { PlayPauseMorphGeometry.QuadBuffer() }
    val rightQuad = remember { PlayPauseMorphGeometry.QuadBuffer() }
    val leftPath = remember { Path() }
    val rightPath = remember { Path() }

    Canvas(modifier = modifier.clearAndSetSemantics {}) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val p = PlayPauseMorphGeometry.clampProgress(progressState.value)
        if (PlayPauseMorphGeometry.useSinglePlayPath(p)) {
            PlayPauseMorphGeometry.fillSinglePlay(leftQuad)
            PlayPauseMorphGeometry.writeRoundedQuad(leftQuad, w, h, leftPath)
            drawPath(leftPath, color = tint)
        } else {
            PlayPauseMorphGeometry.fillLeftHalf(p, leftQuad)
            PlayPauseMorphGeometry.fillRightHalf(p, rightQuad)
            PlayPauseMorphGeometry.writeRoundedQuad(leftQuad, w, h, leftPath)
            PlayPauseMorphGeometry.writeRoundedQuad(rightQuad, w, h, rightPath)
            drawPath(leftPath, color = tint)
            drawPath(rightPath, color = tint)
        }
    }
}
