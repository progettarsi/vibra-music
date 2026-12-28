/*
 * Vibra (2026) — modular layer-phase math for horizontal Player track skip transitions.
 * Shared identically by interactive swipes, Next/Previous buttons, and stacked overlapping skips.
 * Kept Android-free so every curve, pose composition, and pruning invariant is covered by JVM tests.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Pure parameters for the API 33+ curved elastic seam AGSL shader (`PlayerSkipSeamShader`).
 * Null on non-shader transitions ([PlayerSkipTransitions.Parallax], [PlayerSkipTransitions.FlatSlide])
 * and whenever a transition is at rest (`progress <= 0.001f || progress >= 0.999f`).
 */
internal data class SkipSeamEffect(
    val progress: Float,
    val direction: Int,
    val touchYFraction: Float,
    val bulgePx: Float,
    val curveSpread: Float,
    val featherPx: Float,
    val seamBlurWidthPx: Float,
    val seamBlurRadiusPx: Float,
    val applyMask: Boolean,
    val motionBlurRadiusPx: Float = 0f,
    val cullOccludedOutgoing: Boolean = false,
)

/**
 * Layer-phase transform for a single cover + backdrop page participating in a skip transition.
 * Read exclusively inside `Modifier.graphicsLayer {}` / `drawBehind {}` (0 recompositions/frame).
 */
internal data class SkipPagePose(
    val containerTranslationX: Float = 0f,
    val containerTranslationY: Float = 0f,
    val contentTranslationX: Float = 0f,
    val contentScaleX: Float = 1f,
    val contentScaleY: Float = 1f,
    val pivotX: Float = 0.5f,
    val pivotY: Float = 0.5f,
    val alpha: Float = 1f,
    val dimAlpha: Float = 0f,
    val contentBlurRadiusPx: Float = 0f,
    val clipContainer: Boolean = false,
    val seamEffect: SkipSeamEffect? = null,
) {
    /**
     * Composes this pose (e.g. an incoming page still finishing its entrance) with an [outgoing]
     * pose driven by a newer page stacked on top of it during overlapping rapid skips.
     * At `outgoing == Identity` (`progress == 0f` of the new page), this is an exact no-op (C0 continuous).
     */
    fun composeWithOutgoing(outgoing: SkipPagePose): SkipPagePose {
        val hasIncomingScale = contentScaleX != 1f || contentScaleY != 1f
        return SkipPagePose(
            containerTranslationX = containerTranslationX + outgoing.containerTranslationX,
            containerTranslationY = containerTranslationY + outgoing.containerTranslationY,
            contentTranslationX = contentTranslationX + outgoing.contentTranslationX,
            contentScaleX = contentScaleX * outgoing.contentScaleX,
            contentScaleY = contentScaleY * outgoing.contentScaleY,
            pivotX = if (hasIncomingScale) pivotX else outgoing.pivotX,
            pivotY = if (hasIncomingScale) pivotY else outgoing.pivotY,
            alpha = (alpha * outgoing.alpha).coerceIn(0f, 1f),
            dimAlpha = (1f - (1f - dimAlpha) * (1f - outgoing.dimAlpha)).coerceIn(0f, 1f),
            contentBlurRadiusPx = maxOf(contentBlurRadiusPx, outgoing.contentBlurRadiusPx),
            clipContainer = clipContainer || outgoing.clipContainer,
            // Preserve an active incoming mask while merging peak fused motion blur from any newer
            // outgoing transition stacked above so crossing p=0.999f never snaps blur (C0 continuous).
            seamEffect =
                when {
                    seamEffect == null -> outgoing.seamEffect
                    outgoing.seamEffect == null -> seamEffect
                    else ->
                        seamEffect.copy(
                            motionBlurRadiusPx =
                                maxOf(seamEffect.motionBlurRadiusPx, outgoing.seamEffect.motionBlurRadiusPx),
                        )
                },
        )
    }

    companion object {
        val Identity = SkipPagePose()
    }
}

/**
 * Modular contract for horizontal Player track skip animations, shared identically by interactive
 * swipes, Next/Previous buttons, and stacked overlapping skips.
 *
 * Add a new skip animation by implementing this interface and registering it in
 * [PlayerSkipTransitions] — no changes needed in `VibraPlayer` or gesture/button wiring.
 */
internal interface PlayerSkipTransition {
    /** Stable identifier for settings/tuner/skin selection. */
    val id: String

    /**
     * True when the incoming page at `progress == 1f` fully covers the viewport so lower
     * layers in an overlapping transition stack can be pruned immediately.
     */
    val incomingOccludesBelowAtRest: Boolean get() = true

    /** True when this transition requires API 33+ AGSL `RuntimeShader` support. */
    val requiresAgslShader: Boolean get() = false

    /** True when this transition emits a non-zero `dimAlpha` scrim on outgoing pages. */
    val usesDimScrim: Boolean get() = false

    /** Spring damping ratio used for button skips and committed swipe settle animations. */
    val settleDampingRatio: Float get() = 0.94f

    /** Spring stiffness used for button skips and committed swipe settle animations. */
    val settleStiffness: Float get() = 360f

    /**
     * Outgoing page (underneath) pose at [progress] (`0f` = at rest, `1f` = fully covered) for
     * [direction] (`+1` = forward/next, `-1` = backward/previous).
     */
    fun outgoingPose(
        progress: Float,
        direction: Int,
        viewportWidthPx: Float,
        reducedMotion: Boolean = false,
        density: Float = 1f,
        touchYFraction: Float = 0.5f,
        bulgeNorm: Float = 0f,
    ): SkipPagePose

    /**
     * Incoming page (on top) pose at [progress] (`0f` = offscreen, `1f` = landed at full size) for
     * [direction] (`+1` = enters from right, `-1` = enters from left).
     */
    fun incomingPose(
        progress: Float,
        direction: Int,
        viewportWidthPx: Float,
        reducedMotion: Boolean = false,
        density: Float = 1f,
        touchYFraction: Float = 0.5f,
        bulgeNorm: Float = 0f,
    ): SkipPagePose
}

/** Built-in modular [PlayerSkipTransition] implementations and lookup registry. */
internal object PlayerSkipTransitions {
    /** Flat 1:1 horizontal slide without zoom or dim (also used as `reducedMotion` fallback). */
    val FlatSlide: PlayerSkipTransition =
        object : PlayerSkipTransition {
            override val id: String = "flat_slide"

            override fun outgoingPose(
                progress: Float,
                direction: Int,
                viewportWidthPx: Float,
                reducedMotion: Boolean,
                density: Float,
                touchYFraction: Float,
                bulgeNorm: Float,
            ): SkipPagePose {
                if (direction == 0 || viewportWidthPx <= 0f) return SkipPagePose.Identity
                val p = progress.coerceIn(0f, 1f)
                val dir = if (direction > 0) 1f else -1f
                return SkipPagePose(containerTranslationX = -dir * viewportWidthPx * p)
            }

            override fun incomingPose(
                progress: Float,
                direction: Int,
                viewportWidthPx: Float,
                reducedMotion: Boolean,
                density: Float,
                touchYFraction: Float,
                bulgeNorm: Float,
            ): SkipPagePose {
                if (direction == 0 || viewportWidthPx <= 0f) return SkipPagePose.Identity
                val p = progress.coerceIn(0f, 1f)
                val dir = if (direction > 0) 1f else -1f
                return SkipPagePose(containerTranslationX = dir * viewportWidthPx * (1f - p))
            }
        }

    /**
     * Minimal cover + backdrop parallax evolution of the standard 1:1 horizontal slide:
     * outgoing page trails at `0.72×` with a subtle `16%` dim while the incoming page slides in
     * clipped edge-to-edge and settles from `1.05×` zoom around the portrait artwork center.
     */
    val Parallax: PlayerSkipTransition =
        object : PlayerSkipTransition {
            override val id: String = "parallax"
            override val usesDimScrim: Boolean = true

            override fun outgoingPose(
                progress: Float,
                direction: Int,
                viewportWidthPx: Float,
                reducedMotion: Boolean,
                density: Float,
                touchYFraction: Float,
                bulgeNorm: Float,
            ): SkipPagePose {
                if (direction == 0 || viewportWidthPx <= 0f) return SkipPagePose.Identity
                if (reducedMotion) {
                    return FlatSlide.outgoingPose(progress, direction, viewportWidthPx, reducedMotion = true)
                }
                val p = progress.coerceIn(0f, 1f)
                val dir = if (direction > 0) 1f else -1f
                return SkipPagePose(
                    containerTranslationX = -dir * viewportWidthPx * PlayerSkipParallaxMath.OUTGOING_PARALLAX_FRACTION * p,
                    dimAlpha = PlayerSkipParallaxMath.OUTGOING_MAX_DIM * smootherstep(p),
                )
            }

            override fun incomingPose(
                progress: Float,
                direction: Int,
                viewportWidthPx: Float,
                reducedMotion: Boolean,
                density: Float,
                touchYFraction: Float,
                bulgeNorm: Float,
            ): SkipPagePose {
                if (direction == 0 || viewportWidthPx <= 0f) return SkipPagePose.Identity
                if (reducedMotion) {
                    return FlatSlide.incomingPose(progress, direction, viewportWidthPx, reducedMotion = true)
                }
                val p = progress.coerceIn(0f, 1f)
                val dir = if (direction > 0) 1f else -1f
                val remainingEased = 1f - smootherstep(p)
                val scale = 1f + (PlayerSkipParallaxMath.INCOMING_START_SCALE - 1f) * remainingEased
                return SkipPagePose(
                    containerTranslationX = dir * viewportWidthPx * (1f - p),
                    contentScaleX = scale,
                    contentScaleY = scale,
                    pivotX = 0.5f,
                    pivotY = PlayerSkipParallaxMath.INCOMING_ZOOM_PIVOT_Y,
                    clipContainer = true,
                )
            }
        }

    /**
     * Curved elastic seam wipe with localized 11-tap Gaussian seam blur (API 33+ AGSL), subtle
     * undistorted horizontal parallax (`18 dp`), smooth overscan (`1.0 -> 1.08 -> 1.0`), and
     * light global motion blur (`3 dp`) peaking mid-wipe. Bypasses shader completely at rest.
     */
    val ElasticSeamWipe: PlayerSkipTransition =
        object : PlayerSkipTransition {
            override val id: String = "elastic_seam_wipe"
            override val requiresAgslShader: Boolean = true
            override val settleDampingRatio: Float = 1.0f
            override val settleStiffness: Float = 280f

            override fun outgoingPose(
                progress: Float,
                direction: Int,
                viewportWidthPx: Float,
                reducedMotion: Boolean,
                density: Float,
                touchYFraction: Float,
                bulgeNorm: Float,
            ): SkipPagePose {
                if (direction == 0 || viewportWidthPx <= 0f) return SkipPagePose.Identity
                if (reducedMotion) {
                    return FlatSlide.outgoingPose(progress, direction, viewportWidthPx, reducedMotion = true)
                }
                val p = progress.coerceIn(0f, 1f)
                if (p <= 0.001f) return SkipPagePose.Identity
                val dir = if (direction > 0) 1f else -1f
                val safeDensity = density.coerceAtLeast(0.5f)
                val sinePeak = sin(p * PI).toFloat().coerceIn(0f, 1f)
                val parallaxPx = ElasticSeamTokens.PARALLAX_SHIFT_DP * safeDensity
                val scale = 1f + ElasticSeamTokens.MAX_OVERSCAN_DELTA * sinePeak
                val motionBlurPx = ElasticSeamTokens.GLOBAL_BLUR_DP * safeDensity * sinePeak
                val seam =
                    if (p < 0.999f) {
                        buildSeamEffect(
                            progress = p,
                            direction = direction,
                            density = safeDensity,
                            touchYFraction = touchYFraction,
                            bulgeNorm = bulgeNorm,
                            sinePeak = sinePeak,
                            applyMask = false,
                            motionBlurRadiusPx = motionBlurPx,
                        )
                    } else {
                        null
                    }
                return SkipPagePose(
                    contentTranslationX = -dir * p * parallaxPx,
                    contentScaleX = scale,
                    contentScaleY = scale,
                    clipContainer = true,
                    seamEffect = seam,
                )
            }

            override fun incomingPose(
                progress: Float,
                direction: Int,
                viewportWidthPx: Float,
                reducedMotion: Boolean,
                density: Float,
                touchYFraction: Float,
                bulgeNorm: Float,
            ): SkipPagePose {
                if (direction == 0 || viewportWidthPx <= 0f) return SkipPagePose.Identity
                if (reducedMotion) {
                    return FlatSlide.incomingPose(progress, direction, viewportWidthPx, reducedMotion = true)
                }
                val p = progress.coerceIn(0f, 1f)
                if (p <= 0.001f) return SkipPagePose(alpha = 0f, clipContainer = true)
                if (p >= 0.999f) return SkipPagePose.Identity
                val dir = if (direction > 0) 1f else -1f
                val safeDensity = density.coerceAtLeast(0.5f)
                val sinePeak = sin(p * PI).toFloat().coerceIn(0f, 1f)
                val parallaxPx = ElasticSeamTokens.PARALLAX_SHIFT_DP * safeDensity
                val scale = 1f + ElasticSeamTokens.MAX_OVERSCAN_DELTA * sinePeak
                val motionBlurPx = ElasticSeamTokens.GLOBAL_BLUR_DP * safeDensity * sinePeak
                return SkipPagePose(
                    contentTranslationX = dir * (1f - p) * parallaxPx,
                    contentScaleX = scale,
                    contentScaleY = scale,
                    clipContainer = true,
                    seamEffect =
                        buildSeamEffect(
                            progress = p,
                            direction = direction,
                            density = safeDensity,
                            touchYFraction = touchYFraction,
                            bulgeNorm = bulgeNorm,
                            sinePeak = sinePeak,
                            applyMask = true,
                            motionBlurRadiusPx = motionBlurPx,
                        ),
                )
            }

            private fun buildSeamEffect(
                progress: Float,
                direction: Int,
                density: Float,
                touchYFraction: Float,
                bulgeNorm: Float,
                sinePeak: Float,
                applyMask: Boolean,
                motionBlurRadiusPx: Float,
            ): SkipSeamEffect {
                val featherPx = ElasticSeamTokens.SEAM_FEATHER_DP * density
                val seamBlurRadiusPx = ElasticSeamTokens.SEAM_BLUR_RADIUS_PX
                val seamBlurWidthPx = maxOf(featherPx * 0.95f, seamBlurRadiusPx * 2.4f + 24f)
                val maxBulgePx = ElasticSeamTokens.MAX_BULGE_DP * density
                return SkipSeamEffect(
                    progress = progress,
                    direction = if (direction >= 0) 1 else -1,
                    touchYFraction = touchYFraction.coerceIn(0f, 1f),
                    bulgePx = bulgeNorm.coerceIn(-1f, 1f) * maxBulgePx * sinePeak,
                    curveSpread = ElasticSeamTokens.CURVE_SPREAD,
                    featherPx = featherPx,
                    seamBlurWidthPx = seamBlurWidthPx,
                    seamBlurRadiusPx = seamBlurRadiusPx,
                    applyMask = applyMask,
                    motionBlurRadiusPx = motionBlurRadiusPx,
                )
            }
        }

    val Default: PlayerSkipTransition = ElasticSeamWipe

    val all: List<PlayerSkipTransition> = listOf(ElasticSeamWipe, Parallax, FlatSlide)

    fun byId(id: String?): PlayerSkipTransition = all.firstOrNull { it.id == id } ?: Default

    /**
     * Resolves the effective runtime transition respecting OS capabilities, render mode, and
     * reduced-motion settings without mutating the user's stored preference.
     */
    fun resolveForRuntime(
        preferred: PlayerSkipTransition,
        sdkInt: Int,
        isFullRenderMode: Boolean,
        reducedMotion: Boolean,
    ): PlayerSkipTransition =
        when {
            reducedMotion || sdkInt < 31 -> FlatSlide
            preferred.requiresAgslShader && (sdkInt < 33 || !isFullRenderMode) -> Parallax
            else -> preferred
        }
}

/** Tuned visual & elastic physics tokens for [PlayerSkipTransitions.ElasticSeamWipe]. */
internal object ElasticSeamTokens {
    const val SEAM_FEATHER_DP: Float = 56f
    const val SEAM_BLUR_RADIUS_PX: Float = 20f
    const val GLOBAL_BLUR_DP: Float = 3f
    const val MAX_BULGE_DP: Float = 68f
    const val CURVE_SPREAD: Float = 0.30f
    const val PARALLAX_SHIFT_DP: Float = 18f
    const val MAX_OVERSCAN_DELTA: Float = 0.08f
    const val DRAG_BULGE_REF_DP: Float = 112f
    const val BUTTON_BULGE_IMPULSE: Float = 0.82f
    const val BUTTON_BULGE_IMPULSE_MS: Int = 95
    const val BULGE_RETURN_DAMPING: Float = 0.76f
    const val BULGE_RETURN_STIFFNESS: Float = 250f
}

/** Pure snapshot of a layer in a stacked skip transition (for JVM tests and pruning logic). */
internal data class SkipStackLayerSnapshot(
    val id: Long,
    val direction: Int,
    val progress: Float,
    val touchYFraction: Float = 0.5f,
    val bulgeNorm: Float = 0f,
)

/**
 * Pure stack pose composition and pruning math for overlapping skip transitions.
 * Supports arbitrary sequences of rapid Next/Previous buttons and interactive swipes without
 * gaps, jumps, or unbounded GPU overdraw.
 */
internal object SkipTransitionStackMath {
    /** Hard cap on simultaneous outgoing pages below the current page to bound 120 Hz GPU overdraw. */
    const val MAX_OUTGOING_LAYERS: Int = 3

    /** Progress threshold at which an incoming page is considered fully settled and occluding. */
    const val SETTLED_PROGRESS_EPSILON: Float = 0.999f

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

    /** Smooth hyperbolic rubber-band curve (`-1f..+1f`) driving elastic seam bow during drag. */
    fun rubberBandBulgeNorm(
        rawDeltaPx: Float,
        referenceSpanPx: Float,
    ): Float {
        if (referenceSpanPx <= 0.001f) return 0f
        return tanh((rawDeltaPx / referenceSpanPx).toDouble()).toFloat().coerceIn(-1f, 1f)
    }

    /**
     * Direction-aware swipe commit check so flicking back toward origin cancels a partial drag
     * instead of falsely committing a skip in the opposite direction.
     */
    fun shouldCommitSwipe(
        offsetPx: Float,
        velocityPxPerSec: Float,
        viewportWidthPx: Float,
        crossedThreshold: Boolean,
        allowed: Boolean,
        flingVelocityThreshold: Float,
    ): Boolean {
        if (!allowed || offsetPx == 0f || viewportWidthPx <= 0f) return false
        val forward = offsetPx < 0f
        val velocityInSkipDirection = if (forward) -velocityPxPerSec else velocityPxPerSec
        return (crossedThreshold && velocityInSkipDirection >= -flingVelocityThreshold * 0.5f) ||
            (velocityInSkipDirection > flingVelocityThreshold && abs(offsetPx) > viewportWidthPx * 0.1f)
    }

    /**
     * Prevents a cancelled-swipe spring (especially with high return flick velocity) from crossing
     * past `0f` into the opposite sign and transiently mounting the opposite neighbour's preview.
     */
    fun clampSettleWithoutZeroCross(
        startSign: Float,
        value: Float,
    ): Float {
        if (startSign == 0f) return 0f
        return if (value * startSign < 0f) 0f else value
    }

    /**
     * Allocation-free pose evaluation for layer [layerIndex] within a bottom-to-top stack of
     * [layerCount] pages (`0` = oldest outgoing base, `layerCount - 1` = newest incoming/swipe).
     */
    inline fun evaluateLayerPoseIndexed(
        layerIndex: Int,
        layerCount: Int,
        progressAt: (Int) -> Float,
        directionAt: (Int) -> Int,
        touchYFractionAt: (Int) -> Float = { 0.5f },
        bulgeNormAt: (Int) -> Float = { 0f },
        isOpaqueAt: (Int) -> Boolean = { false },
        transition: PlayerSkipTransition,
        viewportWidthPx: Float,
        density: Float = 1f,
        reducedMotion: Boolean = false,
    ): SkipPagePose {
        if (layerIndex !in 0 until layerCount || viewportWidthPx <= 0f) return SkipPagePose.Identity
        val ownDir = directionAt(layerIndex)
        var pose =
            if (ownDir == 0) {
                SkipPagePose.Identity
            } else {
                transition.incomingPose(
                    progress = progressAt(layerIndex),
                    direction = ownDir,
                    viewportWidthPx = viewportWidthPx,
                    reducedMotion = reducedMotion,
                    density = density,
                    touchYFraction = touchYFractionAt(layerIndex),
                    bulgeNorm = bulgeNormAt(layerIndex),
                )
            }
        for (above in (layerIndex + 1) until layerCount) {
            val aboveDir = directionAt(above)
            val aboveProgress = progressAt(above)
            if (aboveDir != 0 && aboveProgress > 0f) {
                val rawOutgoing =
                    transition.outgoingPose(
                        progress = aboveProgress,
                        direction = aboveDir,
                        viewportWidthPx = viewportWidthPx,
                        reducedMotion = reducedMotion,
                        density = density,
                        touchYFraction = touchYFractionAt(above),
                        bulgeNorm = bulgeNormAt(above),
                    )
                val outSeam = rawOutgoing.seamEffect
                val outgoing =
                    if (outSeam != null && !outSeam.applyMask && isOpaqueAt(above)) {
                        rawOutgoing.copy(seamEffect = outSeam.copy(cullOccludedOutgoing = true))
                    } else {
                        rawOutgoing
                    }
                pose = pose.composeWithOutgoing(outgoing)
            }
        }
        // Deeply buried layers in rapid 3+ overlapping skips skip fused motion blur to bound GPU fillrate
        // while keeping their seam mask intact for C0 continuity.
        val seam = pose.seamEffect
        if (layerIndex < layerCount - 2 && seam != null && seam.motionBlurRadiusPx > 0f) {
            return pose.copy(seamEffect = seam.copy(motionBlurRadiusPx = 0f))
        }
        return pose
    }

    /** Convenience overload over [SkipStackLayerSnapshot] lists for unit tests. */
    fun evaluateLayerPose(
        layerIndex: Int,
        layers: List<SkipStackLayerSnapshot>,
        transition: PlayerSkipTransition,
        viewportWidthPx: Float,
        density: Float = 1f,
        reducedMotion: Boolean = false,
    ): SkipPagePose =
        evaluateLayerPoseIndexed(
            layerIndex = layerIndex,
            layerCount = layers.size,
            progressAt = { layers[it].progress },
            directionAt = { layers[it].direction },
            touchYFractionAt = { layers[it].touchYFraction },
            bulgeNormAt = { layers[it].bulgeNorm },
            transition = transition,
            viewportWidthPx = viewportWidthPx,
            density = density,
            reducedMotion = reducedMotion,
        )

    /**
     * Returns the lowest index in [layers] that must remain visible (everything `< result` is
     * fully occluded by a settled layer above it and can be pruned immediately).
     */
    fun findPruneFloorIndex(
        layers: List<SkipStackLayerSnapshot>,
        incomingOccludesBelowAtRest: Boolean = true,
    ): Int {
        if (layers.size <= 1 || !incomingOccludesBelowAtRest) return 0
        for (i in layers.lastIndex downTo 1) {
            if (layers[i].progress >= SETTLED_PROGRESS_EPSILON) {
                return i
            }
        }
        return 0
    }
}

/**
 * Legacy projection of [SkipPagePose] for outgoing pages (kept for source compatibility).
 */
internal data class SkipParallaxOutgoingPose(
    val translationX: Float,
    val dimAlpha: Float,
)

/**
 * Legacy projection of [SkipPagePose] for incoming pages (kept for source compatibility).
 */
internal data class SkipParallaxIncomingPose(
    val containerTranslationX: Float,
    val contentScale: Float,
)

/**
 * Canonical constants and compatibility helpers for [PlayerSkipTransitions.Parallax].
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

    fun swipeProgressAndDirection(
        offsetPx: Float,
        viewportWidthPx: Float,
    ): Pair<Float, Int> = SkipTransitionStackMath.swipeProgressAndDirection(offsetPx, viewportWidthPx)

    fun outgoingPose(
        progress: Float,
        direction: Int,
        viewportWidthPx: Float,
        reducedMotion: Boolean = false,
    ): SkipParallaxOutgoingPose {
        val pose = PlayerSkipTransitions.Parallax.outgoingPose(progress, direction, viewportWidthPx, reducedMotion)
        return SkipParallaxOutgoingPose(
            translationX = pose.containerTranslationX,
            dimAlpha = pose.dimAlpha,
        )
    }

    fun incomingPose(
        progress: Float,
        direction: Int,
        viewportWidthPx: Float,
        reducedMotion: Boolean = false,
    ): SkipParallaxIncomingPose {
        val pose = PlayerSkipTransitions.Parallax.incomingPose(progress, direction, viewportWidthPx, reducedMotion)
        return SkipParallaxIncomingPose(
            containerTranslationX = pose.containerTranslationX,
            contentScale = pose.contentScaleX,
        )
    }
}
