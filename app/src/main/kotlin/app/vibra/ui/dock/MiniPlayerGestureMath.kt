/*
 * Vibra (2026) — pure gesture physics & axis-locking math for the floating Miniplayer.
 * Kept Android-free so every branch is covered by deterministic JVM unit tests.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.dock

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sign

enum class MiniPlayerDragAxis {
    NONE,
    HORIZONTAL,
    VERTICAL,
}

object MiniPlayerGestureMath {
    /** Distance threshold as a fraction of the pill width (~30%). */
    const val COMMIT_WIDTH_FRACTION: Float = 0.30f

    /** Maximum asymptotic horizontal pull when a skip target exists in the drag direction. */
    const val MAX_PULL_WIDTH_FRACTION: Float = 0.52f

    /** Tight rubber-band cap when no previous/next track exists in the drag direction. */
    const val RUBBER_BAND_WIDTH_FRACTION: Float = 0.14f

    /** Resistance multiplier applied to raw drag when skip is unavailable. */
    const val RUBBER_BAND_RESISTANCE: Float = 0.24f

    /** Minimum fling velocity (px/s) to commit a quick skip swipe. */
    const val FLING_VELOCITY_PX_PER_SEC: Float = 1400f

    /** Minimum displacement fraction required alongside a fling to prevent accidental jitters. */
    const val FLING_MIN_OFFSET_FRACTION: Float = 0.08f

    /** Alpha floor during deep horizontal swipe inside the clipped pill. */
    const val MIN_DRAG_ALPHA: Float = 0.58f

    /** Vertical expand progress threshold at which a single tick haptic fires. */
    const val VERTICAL_EXPAND_HAPTIC_PROGRESS: Float = 0.22f

    /**
     * Strict axis-locking once total displacement exceeds [touchSlopPx].
     * Returns [MiniPlayerDragAxis.NONE] while still inside touch slop.
     */
    fun lockAxis(
        dx: Float,
        dy: Float,
        touchSlopPx: Float,
    ): MiniPlayerDragAxis {
        val slop = touchSlopPx.coerceAtLeast(0f)
        if (hypot(dx.toDouble(), dy.toDouble()).toFloat() < slop) {
            return MiniPlayerDragAxis.NONE
        }
        return lockAxisAfterSlop(dx, dy)
    }

    /** Locks axis from the post-slop displacement vector (`over` from `awaitTouchSlopOrCancellation`). */
    fun lockAxisAfterSlop(
        overX: Float,
        overY: Float,
    ): MiniPlayerDragAxis =
        if (abs(overX) >= abs(overY)) {
            MiniPlayerDragAxis.HORIZONTAL
        } else {
            MiniPlayerDragAxis.VERTICAL
        }

    /**
     * Maps raw horizontal drag displacement into visual `translationX` inside the clipped pill.
     * - When [hasTargetInDirection] is `true`, tracks smoothly near 1:1 up through the 30%
     *   commit threshold and gently saturates near [MAX_PULL_WIDTH_FRACTION] * [pillWidthPx].
     * - When [hasTargetInDirection] is `false`, applies firm rubber-band damping capped below
     *   [RUBBER_BAND_WIDTH_FRACTION] * [pillWidthPx] so the user feels the boundary immediately.
     */
    fun computeHorizontalPull(
        rawDeltaPx: Float,
        pillWidthPx: Float,
        hasTargetInDirection: Boolean,
    ): Float {
        if (rawDeltaPx == 0f || pillWidthPx <= 0f) return 0f
        val direction = sign(rawDeltaPx)
        val distance = abs(rawDeltaPx)
        return if (hasTargetInDirection) {
            val maxPull = (pillWidthPx * MAX_PULL_WIDTH_FRACTION).coerceAtLeast(1f)
            direction * maxPull * (1f - exp(-distance / maxPull))
        } else {
            val rubberMax = (pillWidthPx * RUBBER_BAND_WIDTH_FRACTION).coerceAtLeast(1f)
            val damped = distance * RUBBER_BAND_RESISTANCE
            direction * rubberMax * (1f - exp(-damped / rubberMax))
        }
    }

    /** Subtle alpha attenuation applied purely in `graphicsLayer` during horizontal drag. */
    fun computeDragAlpha(
        offsetPx: Float,
        pillWidthPx: Float,
    ): Float {
        if (pillWidthPx <= 0f || offsetPx == 0f) return 1f
        val fadeRange = (pillWidthPx * 0.45f).coerceAtLeast(1f)
        val fraction = (abs(offsetPx) / fadeRange).coerceIn(0f, 1f)
        return 1f - (1f - MIN_DRAG_ALPHA) * fraction
    }

    /**
     * Returns `true` when visual [offsetPx] has crossed the ~30% pill-width commit threshold
     * and a track actually exists in that direction.
     */
    fun isBeyondCommitThreshold(
        offsetPx: Float,
        pillWidthPx: Float,
        hasTargetInDirection: Boolean,
    ): Boolean {
        if (!hasTargetInDirection || pillWidthPx <= 0f) return false
        return abs(offsetPx) >= pillWidthPx * COMMIT_WIDTH_FRACTION
    }

    /**
     * Determines on pointer release whether the horizontal gesture commits a track skip.
     * Always returns `false` when [hasTargetInDirection] is `false`.
     */
    fun shouldCommitHorizontalSwipe(
        offsetPx: Float,
        velocityPxPerSec: Float,
        pillWidthPx: Float,
        hasTargetInDirection: Boolean,
    ): Boolean {
        if (!hasTargetInDirection || pillWidthPx <= 0f || offsetPx == 0f) return false
        if (isBeyondCommitThreshold(offsetPx, pillWidthPx, hasTargetInDirection = true)) {
            return true
        }
        val sameDirection = velocityPxPerSec != 0f && sign(velocityPxPerSec) == sign(offsetPx)
        val fastEnough = abs(velocityPxPerSec) >= FLING_VELOCITY_PX_PER_SEC
        val movedEnough = abs(offsetPx) >= pillWidthPx * FLING_MIN_OFFSET_FRACTION
        return sameDirection && fastEnough && movedEnough
    }
}
