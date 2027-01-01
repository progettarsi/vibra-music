/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.invalidatePlacement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.LocalAnimationsDisabled

/**
 * Standardized 3-tier press-scale tokens (DESIGN.md §5).
 * Prefer these over ad-hoc float literals across buttons, cards, chips, pills, and rows.
 */
object VibraPressScale {
    /** Circular / icon / compact play buttons. */
    const val Icon: Float = 0.92f

    /** Cards, chips, tiles, pills, and standard action buttons. */
    const val Card: Float = 0.96f

    /** Wide rows, banners, and full-width list entries. */
    const val Row: Float = 0.98f
}

/**
 * Layer-phase press-scale feedback using [VibraMotion.press].
 * Zero-allocation lazy `ModifierNodeElement`: allocates no `Animatable` or coroutine until
 * [pressed] actually changes, and reads scale strictly in `placeWithLayer` (0 recompositions).
 * Never combine with [nudge] / `sharedTapBounce` on the same element to avoid double-squash.
 */
fun Modifier.vibraPressScale(
    pressed: Boolean,
    scale: Float = VibraPressScale.Card,
): Modifier = this.then(VibraPressScaleElement(pressed = pressed, pressedScale = scale))

/**
 * Zero-recomposition press-scale observing [interactionSource] directly inside a `Modifier.Node`.
 * Eliminates `collectIsPressedAsState()` recompositions and allocates `Animatable` lazily on first press.
 */
fun Modifier.vibraPressScale(
    interactionSource: InteractionSource,
    enabled: Boolean = true,
    scale: Float = VibraPressScale.Card,
): Modifier =
    this.then(
        VibraInteractionPressScaleElement(
            interactionSource = interactionSource,
            enabled = enabled,
            pressedScale = scale,
        ),
    )

/**
 * Zero-recomposition draw-phase pressed background observing [interactionSource] directly.
 * Eliminates `collectIsPressedAsState()` recompositions on high-density list rows (`HomeTrackRow`).
 */
fun Modifier.vibraPressBackground(
    interactionSource: InteractionSource,
    pressedColor: Color,
    shape: Shape,
    enabled: Boolean = true,
): Modifier =
    this.then(
        VibraPressBackgroundElement(
            interactionSource = interactionSource,
            pressedColor = pressedColor,
            shape = shape,
            enabled = enabled,
        ),
    )

private val PressScaleSpringSpec: FiniteAnimationSpec<Float> =
    spring(dampingRatio = 0.65f, stiffness = 900f)

private class VibraPressScaleElement(
    private val pressed: Boolean,
    private val pressedScale: Float,
) : ModifierNodeElement<VibraPressScaleNode>() {
    override fun create(): VibraPressScaleNode = VibraPressScaleNode(pressed, pressedScale)

    override fun update(node: VibraPressScaleNode) {
        node.update(pressed, pressedScale)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "vibraPressScale"
        properties["pressed"] = pressed
        properties["scale"] = pressedScale
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VibraPressScaleElement) return false
        return pressed == other.pressed && pressedScale == other.pressedScale
    }

    override fun hashCode(): Int = 31 * pressed.hashCode() + pressedScale.hashCode()
}

private class VibraPressScaleNode(
    private var pressed: Boolean,
    private var pressedScale: Float,
) : LayoutModifierNode,
    CompositionLocalConsumerModifierNode,
    Modifier.Node() {
    private var animatable: Animatable<Float, AnimationVector1D>? = null
    private var animJob: Job? = null

    fun update(newPressed: Boolean, newScale: Float) {
        val targetChanged = pressed != newPressed || (newPressed && pressedScale != newScale)
        pressed = newPressed
        pressedScale = newScale
        if (targetChanged && isAttached) {
            animateToTarget()
        }
    }

    override fun onAttach() {
        if (pressed) {
            animateToTarget()
        }
    }

    override fun onDetach() {
        animJob?.cancel()
        animJob = null
        animatable = null
    }

    private fun animateToTarget() {
        val target = if (pressed) pressedScale else 1f
        val reduced = currentValueOf(LocalReducedMotion) || currentValueOf(LocalAnimationsDisabled)
        val created = animatable == null
        val anim = animatable ?: Animatable(1f).also { animatable = it }
        if (created) invalidatePlacement()
        if (anim.targetValue == target && anim.value == target) return
        animJob?.cancel()
        animJob =
            coroutineScope.launch {
                if (reduced) {
                    anim.snapTo(target)
                } else {
                    anim.animateTo(target, PressScaleSpringSpec)
                }
            }
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints,
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            val anim = animatable
            if (anim == null && !pressed) {
                placeable.place(0, 0)
            } else {
                placeable.placeWithLayer(0, 0) {
                    val s = animatable?.value ?: 1f
                    scaleX = s
                    scaleY = s
                }
            }
        }
    }
}

private class VibraInteractionPressScaleElement(
    private val interactionSource: InteractionSource,
    private val enabled: Boolean,
    private val pressedScale: Float,
) : ModifierNodeElement<VibraInteractionPressScaleNode>() {
    override fun create(): VibraInteractionPressScaleNode =
        VibraInteractionPressScaleNode(interactionSource, enabled, pressedScale)

    override fun update(node: VibraInteractionPressScaleNode) {
        node.update(interactionSource, enabled, pressedScale)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "vibraPressScale"
        properties["enabled"] = enabled
        properties["scale"] = pressedScale
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VibraInteractionPressScaleElement) return false
        return interactionSource == other.interactionSource &&
            enabled == other.enabled &&
            pressedScale == other.pressedScale
    }

    override fun hashCode(): Int {
        var result = interactionSource.hashCode()
        result = 31 * result + enabled.hashCode()
        result = 31 * result + pressedScale.hashCode()
        return result
    }
}

private class VibraInteractionPressScaleNode(
    private var interactionSource: InteractionSource,
    private var enabled: Boolean,
    private var pressedScale: Float,
) : LayoutModifierNode,
    CompositionLocalConsumerModifierNode,
    Modifier.Node() {
    private var animatable: Animatable<Float, AnimationVector1D>? = null
    private var collectJob: Job? = null
    private var animJob: Job? = null
    private var isPressed = false

    fun update(
        newSource: InteractionSource,
        newEnabled: Boolean,
        newScale: Float,
    ) {
        val sourceChanged = interactionSource !== newSource
        val enabledChanged = enabled != newEnabled
        val scaleChanged = pressedScale != newScale
        interactionSource = newSource
        enabled = newEnabled
        pressedScale = newScale
        if (!isAttached) return
        if (sourceChanged) {
            isPressed = false
            startCollecting()
            if (animatable != null) animateToTarget()
        } else if (enabledChanged || (isPressed && scaleChanged)) {
            if (!enabled) isPressed = false
            if (animatable != null || (enabled && isPressed)) animateToTarget()
        }
    }

    override fun onAttach() {
        startCollecting()
    }

    override fun onDetach() {
        collectJob?.cancel()
        collectJob = null
        animJob?.cancel()
        animJob = null
        animatable = null
        isPressed = false
    }

    private fun startCollecting() {
        collectJob?.cancel()
        collectJob =
            coroutineScope.launch {
                val activePresses = ArrayList<PressInteraction.Press>(2)
                interactionSource.interactions.collect { interaction ->
                    when (interaction) {
                        is PressInteraction.Press -> activePresses.add(interaction)
                        is PressInteraction.Release -> activePresses.remove(interaction.press)
                        is PressInteraction.Cancel -> activePresses.remove(interaction.press)
                    }
                    val nowPressed = enabled && activePresses.isNotEmpty()
                    if (nowPressed != isPressed) {
                        isPressed = nowPressed
                        animateToTarget()
                    }
                }
            }
    }

    private fun animateToTarget() {
        val target = if (enabled && isPressed) pressedScale else 1f
        val reduced = currentValueOf(LocalReducedMotion) || currentValueOf(LocalAnimationsDisabled)
        val created = animatable == null
        val anim = animatable ?: Animatable(1f).also { animatable = it }
        if (created) invalidatePlacement()
        if (anim.targetValue == target && anim.value == target) return
        animJob?.cancel()
        animJob =
            coroutineScope.launch {
                if (reduced) {
                    anim.snapTo(target)
                } else {
                    anim.animateTo(target, PressScaleSpringSpec)
                }
            }
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints,
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            val anim = animatable
            if (anim == null) {
                placeable.place(0, 0)
            } else {
                placeable.placeWithLayer(0, 0) {
                    val s = anim.value
                    scaleX = s
                    scaleY = s
                }
            }
        }
    }
}

private class VibraPressBackgroundElement(
    private val interactionSource: InteractionSource,
    private val pressedColor: Color,
    private val shape: Shape,
    private val enabled: Boolean,
) : ModifierNodeElement<VibraPressBackgroundNode>() {
    override fun create(): VibraPressBackgroundNode =
        VibraPressBackgroundNode(interactionSource, pressedColor, shape, enabled)

    override fun update(node: VibraPressBackgroundNode) {
        node.update(interactionSource, pressedColor, shape, enabled)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "vibraPressBackground"
        properties["enabled"] = enabled
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VibraPressBackgroundElement) return false
        return interactionSource == other.interactionSource &&
            pressedColor == other.pressedColor &&
            shape == other.shape &&
            enabled == other.enabled
    }

    override fun hashCode(): Int {
        var result = interactionSource.hashCode()
        result = 31 * result + pressedColor.hashCode()
        result = 31 * result + shape.hashCode()
        result = 31 * result + enabled.hashCode()
        return result
    }
}

private class VibraPressBackgroundNode(
    private var interactionSource: InteractionSource,
    private var pressedColor: Color,
    private var shape: Shape,
    private var enabled: Boolean,
) : DrawModifierNode,
    Modifier.Node() {
    private var collectJob: Job? = null
    private var isPressed = false

    fun update(
        newSource: InteractionSource,
        newColor: Color,
        newShape: Shape,
        newEnabled: Boolean,
    ) {
        val sourceChanged = interactionSource !== newSource
        val visualChanged = pressedColor != newColor || shape != newShape || enabled != newEnabled
        interactionSource = newSource
        pressedColor = newColor
        shape = newShape
        enabled = newEnabled
        if (!isAttached) return
        if (sourceChanged) {
            isPressed = false
            startCollecting()
            invalidateDraw()
        } else if (visualChanged && (isPressed || !enabled)) {
            if (!enabled) isPressed = false
            invalidateDraw()
        }
    }

    override fun onAttach() {
        startCollecting()
    }

    override fun onDetach() {
        collectJob?.cancel()
        collectJob = null
        isPressed = false
    }

    private fun startCollecting() {
        collectJob?.cancel()
        collectJob =
            coroutineScope.launch {
                val activePresses = ArrayList<PressInteraction.Press>(2)
                interactionSource.interactions.collect { interaction ->
                    when (interaction) {
                        is PressInteraction.Press -> activePresses.add(interaction)
                        is PressInteraction.Release -> activePresses.remove(interaction.press)
                        is PressInteraction.Cancel -> activePresses.remove(interaction.press)
                    }
                    val nowPressed = enabled && activePresses.isNotEmpty()
                    if (nowPressed != isPressed) {
                        isPressed = nowPressed
                        invalidateDraw()
                    }
                }
            }
    }

    override fun ContentDrawScope.draw() {
        if (enabled && isPressed && pressedColor.alpha > 0f) {
            val outline = shape.createOutline(size, layoutDirection, this)
            drawOutline(outline = outline, color = pressedColor)
        }
        drawContent()
    }
}

/**
 * Centralized spring and transition tokens for the vibra Noir redesign.
 * All gesture-driven springs are interruptible and preserve velocity across mid-flight reversals.
 */
object VibraMotion {
    @Composable
    fun <T> dialog(): FiniteAnimationSpec<T> =
        if (rememberReducedMotion()) snap() else spring(dampingRatio = 1.0f, stiffness = 1500f)

    @Composable
    fun <T> fly(): FiniteAnimationSpec<T> =
        if (rememberReducedMotion()) snap() else spring(dampingRatio = 1.0f, stiffness = 200f)

    @Composable
    fun <T> land(): FiniteAnimationSpec<T> =
        if (rememberReducedMotion()) snap() else spring(dampingRatio = 0.5f, stiffness = 1500f)

    @Composable
    fun <T> expand(): FiniteAnimationSpec<T> =
        if (rememberReducedMotion()) snap() else spring(dampingRatio = 0.8f, stiffness = 400f)

    @Composable
    fun <T> press(): FiniteAnimationSpec<T> =
        if (rememberReducedMotion()) snap() else spring(dampingRatio = 0.65f, stiffness = 900f)

    /** Fast critically damped squish spec for play-button press down (no bottom oscillation). */
    fun playBouncePressSpec(reducedMotion: Boolean = false): FiniteAnimationSpec<Float> =
        if (reducedMotion) snap() else spring(dampingRatio = 1.0f, stiffness = 1800f, visibilityThreshold = 0.015f)

    /** Light elastic rebound spec for play-button release (~1.6% subtle overshoot). */
    fun playBounceReleaseSpec(reducedMotion: Boolean = false): FiniteAnimationSpec<Float> =
        if (reducedMotion) snap() else spring(dampingRatio = 0.45f, stiffness = 520f)

    @Composable
    fun <T> screen(): FiniteAnimationSpec<T> =
        if (rememberReducedMotion()) snap() else spring(dampingRatio = 1.0f, stiffness = 420f)

    /** Fast fade (150 ms) for icon swaps, small badges, and rim indicators. */
    @Composable
    fun <T> fadeFast(): FiniteAnimationSpec<T> = fadeFastSpec(rememberReducedMotion())

    fun <T> fadeFastSpec(reducedMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else tween(durationMillis = 150, easing = FastOutSlowInEasing)

    /** Default fade (220 ms) for filters, labels, banners, and secondary fades. */
    @Composable
    fun <T> fadeDefault(): FiniteAnimationSpec<T> = fadeDefaultSpec(rememberReducedMotion())

    fun <T> fadeDefaultSpec(reducedMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else tween(durationMillis = 220, easing = FastOutSlowInEasing)

    /** Cross-dissolve (300 ms) for covers and backdrops (CoverStage, LiveBackdrop, VibraPlayer). */
    @Composable
    fun <T> dissolve(): FiniteAnimationSpec<T> = dissolveSpec(rememberReducedMotion())

    fun <T> dissolveSpec(reducedMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else tween(durationMillis = 300, easing = FastOutSlowInEasing)

    /** Critically damped spring shared by interactive swipe commits and button-triggered skip transitions. */
    fun skipTransitionSpec(
        reducedMotion: Boolean = false,
        dampingRatio: Float = 0.94f,
        stiffness: Float = 360f,
    ): FiniteAnimationSpec<Float> =
        if (reducedMotion) snap() else spring(dampingRatio = dampingRatio, stiffness = stiffness)

    /** Elastic bulge return spring for curved seam cover skip transitions. */
    fun skipBulgeReturnSpec(
        reducedMotion: Boolean = false,
        dampingRatio: Float = 0.76f,
        stiffness: Float = 250f,
    ): FiniteAnimationSpec<Float> =
        if (reducedMotion) snap() else spring(dampingRatio = dampingRatio, stiffness = stiffness)

    /** Critically damped zero-overshoot spring when cancelling a partial cover swipe. */
    fun skipDragCancelSpec(reducedMotion: Boolean = false): FiniteAnimationSpec<Float> =
        if (reducedMotion) snap() else spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 460f)

    /** Backward-compatible alias for [skipTransitionSpec]. */
    fun skipParallaxSpec(reducedMotion: Boolean = false): FiniteAnimationSpec<Float> =
        skipTransitionSpec(reducedMotion = reducedMotion)

    /** Unified list item enter fade spec for LazyColumn / LazyGrid `animateItem(...)`. */
    @Composable
    fun listFadeIn(): FiniteAnimationSpec<Float> =
        if (rememberReducedMotion()) snap() else tween(durationMillis = 260, easing = FastOutSlowInEasing)

    /** Unified list item exit fade spec for LazyColumn / LazyGrid `animateItem(...)`. */
    @Composable
    fun listFadeOut(): FiniteAnimationSpec<Float> =
        if (rememberReducedMotion()) snap() else tween(durationMillis = 180, easing = FastOutSlowInEasing)

    /** Unified list item placement spring for LazyColumn / LazyGrid `animateItem(...)`. */
    @Composable
    fun <T> listPlacement(): FiniteAnimationSpec<T> =
        if (rememberReducedMotion()) snap() else spring(dampingRatio = 1.0f, stiffness = Spring.StiffnessMediumLow)

    /**
     * Unified 120 Hz viewport-entry reveal tokens (zero blur, pure `graphicsLayer` alpha + upward
     * drift + subtle micro-scale) shared across Artist and Home (`HomeStyle.VIBRA` & `CLASSIC`).
     */
    const val RevealOnEnterDurationMs: Int = 360
    val RevealOnEnterDrift: Dp = 18.dp
    const val RevealOnEnterMinScale: Float = 0.975f

    fun revealOnEnterSpec(
        reducedMotion: Boolean = false,
        durationMs: Int = RevealOnEnterDurationMs,
    ): FiniteAnimationSpec<Float> =
        if (reducedMotion) snap() else tween(durationMillis = durationMs, easing = FastOutSlowInEasing)

    /**
     * Canonical collapsible header snap spring (DESIGN.md §6: damping 0.90, stiffness 380).
     */
    fun collapsibleSnapSpec(reducedMotion: Boolean = false): FiniteAnimationSpec<Float> =
        if (reducedMotion) snap() else spring(dampingRatio = 0.90f, stiffness = 380f)

    /** Non-composable helpers for Imperative Animatable launches inside coroutines. */
    fun <T> dialogSpec(reducedMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else spring(dampingRatio = 1.0f, stiffness = 1500f)

    /** Expressive physical spring for bottom-anchored modal popups & sheets (subtle overshoot). */
    @Composable
    fun <T> modalSheetEnter(): FiniteAnimationSpec<T> = sheetSpec(rememberReducedMotion())

    fun <T> sheetSpec(reducedMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else spring(dampingRatio = 0.78f, stiffness = 380f)

    /** Faster exit spring so closing popups feels decisive and never drags. */
    @Composable
    fun <T> modalSheetExit(): FiniteAnimationSpec<T> = sheetExitSpec(rememberReducedMotion())

    fun <T> sheetExitSpec(reducedMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else spring(dampingRatio = 1.0f, stiffness = 680f)

    fun <T> flySpec(reducedMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else spring(dampingRatio = 1.0f, stiffness = 200f)

    fun <T> landSpec(reducedMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else spring(dampingRatio = 0.5f, stiffness = 1500f)

    fun <T> expandSpec(reducedMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else spring(dampingRatio = 0.8f, stiffness = 400f)

    /**
     * Signature cold-start brand logo flight (~400 ms eased curve per DESIGN.md §5 automatic
     * non-gesture choreography) gliding from screen center onto the Home top VIBRA logo.
     */
    const val BrandLoaderFlightDurationMs: Int = 400

    fun brandLoaderFlightSpec(reducedMotion: Boolean = false): FiniteAnimationSpec<Float> =
        if (reducedMotion) snap() else tween(durationMillis = BrandLoaderFlightDurationMs, easing = FastOutSlowInEasing)

    /**
     * Reactive, crisp container-morph opening spring (~225-250 ms perceived, zero rubbery bounce
     * and tight overshoot bound so unionBounds never clips).
     */
    @Composable
    fun morphMenuOpen(): FiniteAnimationSpec<Float> = morphMenuOpenSpec(rememberReducedMotion())

    fun morphMenuOpenSpec(reducedMotion: Boolean = false): FiniteAnimationSpec<Float> =
        if (reducedMotion) tween(durationMillis = 140) else spring(dampingRatio = 0.92f, stiffness = 620f)

    /** Decisive critically damped closing spring (~190-215 ms) returning into the trigger button. */
    @Composable
    fun morphMenuClose(): FiniteAnimationSpec<Float> = morphMenuCloseSpec(rememberReducedMotion())

    fun morphMenuCloseSpec(reducedMotion: Boolean = false): FiniteAnimationSpec<Float> =
        if (reducedMotion) tween(durationMillis = 120) else spring(dampingRatio = 1.0f, stiffness = 780f)

    /**
     * Critically damped, zero-overshoot spring for Dock ↔ Search choreography (~260-290 ms perceived).
     * Interruptible with velocity preservation and zero rubbery bounce.
     */
    @Composable
    fun <T> dockSearch(): FiniteAnimationSpec<T> = dockSearchSpec(rememberReducedMotion())

    fun <T> dockSearchSpec(reducedMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 460f)
}

/**
 * Hoisted root reduced-motion flag computed once in `MainActivity` from app animation preferences,
 * `PowerSaveLevel.MAX`, and Android's global `MotionDurationScale`.
 */
val LocalReducedMotion = staticCompositionLocalOf { false }

@Composable
fun rememberReducedMotion(): Boolean =
    LocalReducedMotion.current || LocalAnimationsDisabled.current

/**
 * Centralized Mochy-Music / Apple Music-style stretchy hero zoom tokens & pure layer-phase math
 * shared across Playlist/Album covers, Artist portrait + video, and the Home For You 3×3 grid.
 *
 * Always evaluated strictly inside `Modifier.graphicsLayer {}` (0 recompositions, 0 relayouts,
 * 0 FBO reallocations per frame at 120 Hz) and anchored at top-center (`TransformOrigin(0.5f, 0f)`)
 * with scale >= 1f so full-bleed artwork never detaches from the top edge or exposes side seams.
 */
object VibraHeroZoom {
    /** Top-center pivot keeps y = 0 flush to the screen top while stretching downward on pull. */
    val Origin: TransformOrigin = TransformOrigin(0.5f, 0f)

    /** Pull-down zoom delta at normalized pull == 1.0f (refresh threshold / comfortable overscroll). */
    const val PullZoomAtThreshold: Float = 0.16f

    /** Soft cap on pull-down zoom delta at extreme rubber-band overpull (pull == 1.5f -> 1.24x). */
    const val MaxPullZoom: Float = 0.24f

    /** Subtle cinematic zoom-in delta as the hero collapses on scroll (0f -> 1f). */
    const val ScrollZoom: Float = 0.08f

    /** Softer harmonic zoom ratio for secondary pre-blurred atmosphere layers. */
    const val AtmosphereZoomRatio: Float = 0.5f

    /** Maximum normalized pull accepted from pull-to-refresh or elastic overscroll. */
    const val MaxPull: Float = 1.5f

    /** Gentle elastic downward feed yield on screens without pull-to-refresh. */
    val ElasticOverscrollTravel: Dp = 44.dp

    /**
     * Computes hero layer scale (`>= 1f`) from pull-down overscroll and header collapse progress.
     * Returns `1f` whenever [reducedMotion] is active (`LocalAnimationsDisabled` or `PowerSaveLevel.MAX`).
     */
    fun scale(
        pull: Float,
        scrollProgress: Float,
        reducedMotion: Boolean,
        pullStrength: Float = PullZoomAtThreshold,
        scrollStrength: Float = ScrollZoom,
    ): Float {
        if (reducedMotion) return 1f
        val clampedPull = pull.coerceIn(0f, MaxPull)
        val clampedScroll = scrollProgress.coerceIn(0f, 1f)
        // Ease-out quadratic curve on scroll so the push-in responds smoothly from the first pixels.
        val easedScroll = 1f - (1f - clampedScroll) * (1f - clampedScroll)
        val pullDelta = (clampedPull * pullStrength).coerceAtMost(MaxPullZoom)
        val scrollDelta = easedScroll * scrollStrength
        return 1f + pullDelta + scrollDelta
    }
}
