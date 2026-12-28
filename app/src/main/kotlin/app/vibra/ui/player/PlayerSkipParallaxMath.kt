/*
 * Vibra (2026) — pure layer-phase parallax math for horizontal Player track skip transitions.
 * Kept Android-free so every curve and geometry invariant is covered by deterministic JVM tests.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import kotlin.math.abs

/**
 * Layer-phase transform for the outgoing (underneath) cover + backdrop page during a track skip.
 * Read exclusively inside `Modifier.graphicsLayer {}` / `drawBehind {}` (0 recompositions/frame).
 */
internal data class SkipParallaxOutgoingPose(
    val translationX: Float,
    val dimAlpha: Float,
)

/**
 * Layer-phase transform for the incoming (on-top) cover + backdrop page during a track skip.
 * The outer container translates edge-to-edge with `clip = true`, while the inner page settles
 * smoothly from [PlayerSkipParallaxMath.INCOMING_START_SCALE] to `1f` (pure 2D, no shadow/3D).
 */
internal data class SkipParallaxIncomingPose(
    val containerTranslationX: Float,
    val contentScale: Float,
)

/**
 * Minimal cover + backdrop parallax evolution of the standard 1:1 horizontal slide, shared by
 * interactive swipes and Next/Previous button skips.
 */
internal object PlayerSkipParallaxMath {
    /**
     * Share of viewport width the outgoing page travels in the exit direction.
     * `0.72f` keeps overlap subtle (`28%` max) — a light parallax evolution of the 1:1 slide.
     */
    const val OUTGOING_PARALLAX_FRACTION: Float = 0.72f

    /** Gentle dark scrim alpha applied over the outgoing page as it recedes underneath. */
    const val OUTGOING_MAX_DIM: Float = 0.16f

    /** Subtle initial zoom of the incoming cover + backdrop before settling smoothly to `1f`. */
    const val INCOMING_START_SCALE: Float = 1.05f

    /** Vertical pivot (0..1) centered over the portrait album artwork rather than screen bottom. */
    const val INCOMING_ZOOM_PIVOT_Y: Float = 0.32f

    /**
     * Computes normalized progress `0..1` and direction (`+1` next / left swipe, `-1` previous /
     * right swipe, `0` idle) from an interactive horizontal swipe offset.
     */
    fun swipeProgressAndDirection(
        offsetPx: Float,
        viewportWidthPx: Float,
    ): Pair<Float, Int> {
        if (offsetPx == 0f || viewportWidthPx <= 0f) return 0f to 0
        val direction = if (offsetPx < 0f) 1 else -1
        val progress = (abs(offsetPx) / viewportWidthPx).coerceIn(0f, 1f)
        return progress to direction
    }

    /**
     * Outgoing page (underneath) pose at [progress] (`0f` = at rest, `1f` = fully covered) for
     * [direction] (`+1` = forward/next, `-1` = backward/previous).
     */
    fun outgoingPose(
        progress: Float,
        direction: Int,
        viewportWidthPx: Float,
        reducedMotion: Boolean = false,
    ): SkipParallaxOutgoingPose {
        if (direction == 0 || viewportWidthPx <= 0f) {
            return SkipParallaxOutgoingPose(translationX = 0f, dimAlpha = 0f)
        }
        val p = progress.coerceIn(0f, 1f)
        val dir = if (direction > 0) 1f else -1f
        if (reducedMotion) {
            return SkipParallaxOutgoingPose(
                translationX = -dir * viewportWidthPx * p,
                dimAlpha = 0f,
            )
        }
        return SkipParallaxOutgoingPose(
            translationX = -dir * viewportWidthPx * OUTGOING_PARALLAX_FRACTION * p,
            dimAlpha = OUTGOING_MAX_DIM * smootherstep(p),
        )
    }

    /**
     * Incoming page (on top) pose at [progress] (`0f` = offscreen, `1f` = landed at full size) for
     * [direction] (`+1` = enters from right, `-1` = enters from left).
     */
    fun incomingPose(
        progress: Float,
        direction: Int,
        viewportWidthPx: Float,
        reducedMotion: Boolean = false,
    ): SkipParallaxIncomingPose {
        if (direction == 0 || viewportWidthPx <= 0f) {
            return SkipParallaxIncomingPose(
                containerTranslationX = 0f,
                contentScale = 1f,
            )
        }
        val p = progress.coerceIn(0f, 1f)
        val dir = if (direction > 0) 1f else -1f
        val containerTx = dir * viewportWidthPx * (1f - p)
        if (reducedMotion) {
            return SkipParallaxIncomingPose(
                containerTranslationX = containerTx,
                contentScale = 1f,
            )
        }
        val remainingEased = 1f - smootherstep(p)
        val scale = 1f + (INCOMING_START_SCALE - 1f) * remainingEased
        return SkipParallaxIncomingPose(
            containerTranslationX = containerTx,
            contentScale = scale,
        )
    }
}
