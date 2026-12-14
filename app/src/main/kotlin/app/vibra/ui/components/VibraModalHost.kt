/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.theme.SmoothCornerGeometry
import app.vibra.ui.theme.SmoothCornerShape
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.hazeBlur
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/**
 * In-window modal entry rendered inside MainActivity's root Box (same Android Window, zIndex = 4f),
 * so shared blur(14.dp) + 45% black scrim + spring-driven upward slide with tiered parallax
 * work deterministically over both app pages and the full player without cross-window glitches.
 */
@Immutable
data class VibraModalEntry(
    val id: Any,
    val dismissOnOutsideTap: Boolean = true,
    val dismissOnBack: Boolean = true,
    val alignment: Alignment = Alignment.BottomCenter,
    val swipeToDismiss: Boolean = true,
    val maxWidth: Dp = 460.dp,
    val morphOrigin: VibraModalMorphOrigin? = null,
    val onDismiss: () -> Unit,
    val content: @Composable BoxScope.(dismiss: () -> Unit) -> Unit,
)

@Stable
class VibraModalHostState {
    internal val entries = mutableStateListOf<VibraModalEntry>()
    internal val exitingEntries = mutableStateListOf<VibraModalEntry>()
    val isVisible: Boolean get() = entries.isNotEmpty()
    internal var isAnimatingOut by mutableStateOf(false)
    val isActiveOrAnimating: Boolean get() = isVisible || isAnimatingOut

    /**
     * Returns true while an active or exiting modal owns a morph from [triggerId], allowing the
     * trigger button to hide itself in `graphicsLayer { alpha = 0f }` with zero recompositions
     * and zero 1-frame flicker on open or close.
     */
    fun isMorphOriginHidden(triggerId: Any): Boolean =
        entries.any { it.morphOrigin?.triggerId == triggerId } ||
            exitingEntries.any { it.morphOrigin?.triggerId == triggerId }

    fun show(entry: VibraModalEntry) {
        exitingEntries.removeAll { it.id == entry.id }
        val originId = entry.morphOrigin?.triggerId
        if (originId != null) {
            exitingEntries.removeAll { it.morphOrigin?.triggerId == originId }
        }
        val idx = entries.indexOfFirst { it.id == entry.id }
        if (idx >= 0) {
            if (entries[idx] != entry) {
                entries[idx] = entry
            }
        } else {
            entries.add(entry)
        }
        isAnimatingOut = entries.isEmpty() && exitingEntries.isNotEmpty()
    }

    /**
     * Immediately removes [id] from active [entries]. When rendered inside [VibraModalHost],
     * the host seamlessly transitions the removed layer into its exit animation without
     * disposing its [VibraModalLayer] slot.
     */
    fun dismiss(id: Any) {
        entries.removeAll { it.id == id }
    }

    /** Returns true while [id] is actively playing its exit animation. */
    fun isExiting(id: Any): Boolean = exitingEntries.any { it.id == id }

    /**
     * Unified animated dismissal entry point for scrim tap, Back, swipe-down, and programmatic
     * dismiss requests. Moves [id] into [exitingEntries] (preventing duplicate triggers while
     * closing) and notifies [VibraModalEntry.onDismiss] so the caller clears its visibility state
     * while the exit animation plays to completion.
     */
    fun dismissAnimated(id: Any): Boolean {
        val entry = entries.firstOrNull { it.id == id } ?: return false
        if (exitingEntries.any { it.id == id }) return false
        entries.removeAll { it.id == id }
        exitingEntries.add(entry)
        isAnimatingOut = entries.isEmpty() && exitingEntries.isNotEmpty()
        entry.onDismiss()
        return true
    }

    /** Handles an outside tap on the modal scrim via [dismissAnimated], ignoring duplicate taps while closing. */
    fun dismissByScrimTap(): Boolean {
        val top = entries.lastOrNull() ?: return false
        if (!top.dismissOnOutsideTap) return false
        return dismissAnimated(top.id)
    }

    /** Handles a Back press / gesture via [dismissAnimated]. */
    fun dismissByBack(): Boolean {
        val top = entries.lastOrNull() ?: return false
        if (!top.dismissOnBack) return false
        return dismissAnimated(top.id)
    }

    /** Handles a downward swipe-to-dismiss gesture via [dismissAnimated]. */
    fun dismissBySwipe(id: Any): Boolean {
        val entry = entries.firstOrNull { it.id == id } ?: return false
        if (!entry.swipeToDismiss || !entry.dismissOnOutsideTap) return false
        return dismissAnimated(id)
    }

    /** Called by [VibraModalLayer] once its exit animation finishes (or is disposed). */
    fun completeExit(id: Any) {
        exitingEntries.removeAll { it.id == id }
        isAnimatingOut = entries.isEmpty() && exitingEntries.isNotEmpty()
    }
}

val LocalVibraModalHost = staticCompositionLocalOf<VibraModalHostState?> { null }

/**
 * Layer-phase motion snapshot exposed by each modal layer so inner dialog sections can apply
 * staggered spring + parallax transforms in `graphicsLayer {}` with zero per-frame recompositions.
 */
@Stable
class VibraModalMotionState internal constructor(
    private val progressProvider: () -> Float,
    private val dragOffsetProvider: () -> Float,
    val reducedMotion: Boolean,
) {
    val progress: Float get() = progressProvider()
    val dragOffsetPx: Float get() = dragOffsetProvider()
}

val LocalVibraModalMotion = staticCompositionLocalOf<VibraModalMotionState?> { null }

/**
 * Pure layer-phase spring + parallax motion for dialog sections (mirroring the staggered
 * spring/parallax feel of song lists and Queue rows, with zero per-frame recompositions).
 *
 * [tier] = 0 (header), 1 (quick actions), 2 (content/rows), 3 (footer buttons).
 */
fun Modifier.vibraDialogParallax(tier: Int): Modifier =
    composed {
        val motion = LocalVibraModalMotion.current ?: return@composed this
        if (motion.reducedMotion) return@composed this
        val clampedTier = tier.coerceIn(0, 4)
        this.graphicsLayer {
            val p = motion.progress
            val travel = 1f - p
            val drag = motion.dragOffsetPx
            // Per-tier vertical parallax during enter/exit + spring overshoot + drag chain.
            val enterOffsetPx = travel * (clampedTier * 9.dp.toPx())
            val dragOffsetPx = drag * (clampedTier * 0.03f)
            translationY = enterOffsetPx + dragOffsetPx
            if (p < 0.99f) {
                val tierDelay = clampedTier * 0.06f
                val localAlpha = ((p - tierDelay) / (1f - tierDelay).coerceAtLeast(0.2f)).coerceIn(0f, 1f)
                alpha = localAlpha
            }
        }
    }

/**
 * Interactive gesture & expansion bridge between [VibraModalHost] and [VibraDialogSheet].
 * Allows tall bottom popups to reveal hidden lower options and expand/center smoothly, and
 * supports velocity-aware downward swipe dismissal without Material3 ModalBottomSheet glitches.
 */
@Stable
class VibraModalSheetController internal constructor(
    private val scope: CoroutineScope,
    private val reducedMotion: Boolean,
    private val dismissThresholdPx: Float,
    private val canSwipeDismiss: () -> Boolean,
    private val onRequestDismiss: () -> Unit,
    private val onThresholdHaptic: () -> Unit = {},
) {
    internal val dragOffsetY = Animatable(0f)
    private var passedDismissThreshold = false
    var isExpanded by mutableStateOf(false)
        internal set
    var canExpand by mutableStateOf(false)
        internal set

    fun expand() {
        if (!isExpanded) isExpanded = true
    }

    fun collapse() {
        if (isExpanded) isExpanded = false
    }

    fun onDragDelta(deltaY: Float) {
        val next = dragOffsetY.value + deltaY
        if (next >= 0f) {
            if (canSwipeDismiss()) {
                if (next > dismissThresholdPx && !passedDismissThreshold) {
                    passedDismissThreshold = true
                    onThresholdHaptic()
                } else if (next <= dismissThresholdPx && passedDismissThreshold) {
                    passedDismissThreshold = false
                }
                scope.launch { dragOffsetY.snapTo(next) }
            }
        } else {
            passedDismissThreshold = false
            // Upward drag: expand tall sheet or apply subtle elastic resistance.
            if (canExpand && !isExpanded && next < -dismissThresholdPx * 0.35f) {
                isExpanded = true
                onThresholdHaptic()
                scope.launch { dragOffsetY.animateTo(0f, VibraMotion.sheetSpec(reducedMotion)) }
            } else {
                val damped = next * 0.22f
                scope.launch { dragOffsetY.snapTo(damped.coerceAtLeast(-36f)) }
            }
        }
    }

    fun onDragEnd(velocityY: Float) {
        val current = dragOffsetY.value
        passedDismissThreshold = false
        if (canSwipeDismiss() && (current > dismissThresholdPx || velocityY > 950f)) {
            if (isExpanded && velocityY < 1600f && current < dismissThresholdPx * 1.4f) {
                isExpanded = false
                onThresholdHaptic()
                scope.launch { dragOffsetY.animateTo(0f, VibraMotion.sheetSpec(reducedMotion)) }
            } else {
                onRequestDismiss()
            }
        } else if (canExpand && !isExpanded && (current < -20f || velocityY < -700f)) {
            isExpanded = true
            onThresholdHaptic()
            scope.launch { dragOffsetY.animateTo(0f, VibraMotion.sheetSpec(reducedMotion)) }
        } else {
            scope.launch { dragOffsetY.animateTo(0f, VibraMotion.sheetSpec(reducedMotion)) }
        }
    }

    fun reset() {
        passedDismissThreshold = false
        isExpanded = false
        canExpand = false
        scope.launch { dragOffsetY.snapTo(0f) }
    }
}

val LocalVibraModalSheetController = staticCompositionLocalOf<VibraModalSheetController?> { null }

@Composable
fun rememberVibraModalHostState(): VibraModalHostState = remember { VibraModalHostState() }

@Composable
fun VibraModalHost(
    state: VibraModalHostState,
    modifier: Modifier = Modifier,
) {
    val activeEntries = state.entries.toList()
    val activeIds = remember(activeEntries) { activeEntries.mapTo(HashSet(activeEntries.size)) { it.id } }
    val exitingEntries = state.exitingEntries
    val lastSeen = remember { LinkedHashMap<Any, VibraModalEntry>() }

    // Entries that just left `state.entries` on this composition stay mounted seamlessly to animate out.
    val justExited =
        lastSeen.values.filter { prev ->
            prev.id !in activeIds && exitingEntries.none { it.id == prev.id }
        }
    val effectiveExiting =
        exitingEntries.filter { it.id !in activeIds } + justExited

    SideEffect {
        if (exitingEntries.any { it.id in activeIds }) {
            exitingEntries.removeAll { it.id in activeIds }
        }
        if (justExited.isNotEmpty()) {
            exitingEntries.addAll(justExited)
        }
        lastSeen.clear()
        for (e in activeEntries) {
            lastSeen[e.id] = e
        }
        state.isAnimatingOut = activeEntries.isEmpty() && (exitingEntries.isNotEmpty() || justExited.isNotEmpty())
    }

    if (activeEntries.isEmpty() && effectiveExiting.isEmpty()) {
        return
    }

    val topEntry = activeEntries.lastOrNull()
    val reducedMotion = rememberReducedMotion()
    val density = LocalDensity.current
    val dismissThresholdPx = with(density) { 112.dp.toPx() }

    val scrimProgress = remember { Animatable(0f) }
    val topDragOffsetProvider = remember { mutableStateOf<() -> Float>({ 0f }) }

    val hasActive = activeEntries.isNotEmpty()
    LaunchedEffect(hasActive, reducedMotion) {
        if (hasActive) {
            scrimProgress.animateTo(1f, VibraMotion.sheetSpec(reducedMotion))
        } else {
            scrimProgress.animateTo(0f, VibraMotion.sheetExitSpec(reducedMotion))
        }
    }

    val sharedBlur = LocalVibraSharedBlur.current
    val hazeState = LocalVibraHazeState.current
    val backColor = VibraTheme.colors.back
    val realBlur =
        rememberRealBlurEnabled() &&
            LocalChromeBlurEnabled.current &&
            (sharedBlur != null || hazeState != null)
    val scrimBlurMod =
        when {
            realBlur && sharedBlur != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S ->
                Modifier.vibraSharedBlurSample(
                    layer = sharedBlur,
                    blurRadius = VibraBlurTokens.OverlayScrimBlur,
                    tint = androidx.compose.ui.graphics.Color.Transparent,
                    backgroundColor = backColor,
                    fallbackTint = androidx.compose.ui.graphics.Color.Transparent,
                )

            realBlur && hazeState != null -> {
                val scrimStyle =
                    remember(backColor) {
                        HazeBlurStyle {
                            blurEnabled(true)
                            blurRadius(VibraBlurTokens.OverlayScrimBlur)
                            noiseFactor(0f)
                            backgroundColor(backColor)
                        }
                    }
                Modifier.hazeBlur(
                    input = HazeInput.Sources(hazeState),
                    style = scrimStyle,
                    performanceMode = HazePerformanceMode.Performance,
                )
            }

            else -> Modifier
        }

    BackHandler(enabled = topEntry != null && topEntry.dismissOnBack) {
        state.dismissByBack()
    }

    // Single unified slot list: active and exiting entries MUST render in the same `for` loop
    // keyed by `entry.id` so transitioning active -> exiting never disposes and recreates
    // VibraModalLayer (which would reset progress to 0f and skip the exit animation).
    val renderedEntries =
        remember(activeEntries, effectiveExiting, activeIds) {
            val combined = ArrayList<Pair<VibraModalEntry, Boolean>>(activeEntries.size + effectiveExiting.size)
            for (e in activeEntries) {
                combined.add(e to false)
            }
            for (e in effectiveExiting) {
                if (e.id !in activeIds) {
                    combined.add(e to true)
                }
            }
            combined
        }

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .zIndex(4f),
    ) {
        // Shared focus scrim at zIndex = 1f: sits ABOVE covered parent dialogs (zIndex = 0f) so
        // covered dialogs stay mounted (preserving child dialog composition & state) while never
        // intercepting outside taps or showing through, and BELOW the active top dialog (zIndex = 2f).
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .zIndex(1f)
                    .graphicsLayer {
                        val drag = topDragOffsetProvider.value()
                        val dragFade =
                            (1f - (drag.coerceAtLeast(0f) / (dismissThresholdPx * 2.8f)))
                                .coerceIn(0.25f, 1f)
                        alpha = scrimProgress.value.coerceIn(0f, 1f) * dragFade
                    }
                    .then(scrimBlurMod)
                    .background(VibraNoir.Scrim)
                    .then(
                        if (shouldInterceptModalScrimInput(hasActiveEntry = topEntry != null) && topEntry != null) {
                            Modifier.pointerInput(topEntry.id, topEntry.dismissOnOutsideTap) {
                                detectTapGestures {
                                    state.dismissByScrimTap()
                                }
                            }
                        } else {
                            Modifier
                        },
                    ),
        )

        // Render ALL active and exiting entries in ONE keyed slot group so active -> exiting
        // preserves Animatable progress, drag offset, morph geometry, and GPU content snapshot.
        for ((entry, isExiting) in renderedEntries) {
            val isTop = !isExiting && entry.id == topEntry?.id
            key(entry.id) {
                VibraModalLayer(
                    entry = entry,
                    isTop = isTop,
                    isExiting = isExiting,
                    reducedMotion = reducedMotion,
                    dismissThresholdPx = dismissThresholdPx,
                    onRequestSwipeDismiss = { state.dismissBySwipe(entry.id) },
                    onRequestProgrammaticDismiss = { state.dismissAnimated(entry.id) },
                    onRegisterTopDragProvider = { provider ->
                        if (isTop) topDragOffsetProvider.value = provider
                    },
                    onExitFinished = {
                        state.completeExit(entry.id)
                    },
                )
            }
        }
    }
}

@Composable
private fun VibraModalLayer(
    entry: VibraModalEntry,
    isTop: Boolean,
    isExiting: Boolean,
    reducedMotion: Boolean,
    dismissThresholdPx: Float,
    onRequestSwipeDismiss: () -> Unit,
    onRequestProgrammaticDismiss: () -> Unit,
    onRegisterTopDragProvider: (() -> Float) -> Unit,
    onExitFinished: () -> Unit,
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val haptics = app.vibra.ui.haptics.rememberVibraHaptics()
    val slideDistancePx = with(density) { 68.dp.toPx() }
    val coveredDropPx = with(density) { 16.dp.toPx() }

    val progress = remember { Animatable(0f) }
    val coveredProgress = remember { Animatable(if (!isTop && !isExiting) 1f else 0f) }
    val latestSwipeDismiss by androidx.compose.runtime.rememberUpdatedState(onRequestSwipeDismiss)
    val latestProgrammaticDismiss by androidx.compose.runtime.rememberUpdatedState(onRequestProgrammaticDismiss)

    val sheetController =
        remember(entry.id, reducedMotion, dismissThresholdPx, haptics) {
            VibraModalSheetController(
                scope = scope,
                reducedMotion = reducedMotion,
                dismissThresholdPx = dismissThresholdPx,
                canSwipeDismiss = { entry.swipeToDismiss && entry.dismissOnOutsideTap },
                onRequestDismiss = { latestSwipeDismiss() },
                onThresholdHaptic = { haptics.tick() },
            )
        }

    val morphOrigin = entry.morphOrigin
    val useMorph = morphOrigin != null && !reducedMotion

    val motionState =
        remember(progress, sheetController, reducedMotion, useMorph) {
            VibraModalMotionState(
                progressProvider = if (useMorph) ({ 1f }) else ({ progress.value }),
                dragOffsetProvider = { sheetController.dragOffsetY.value },
                reducedMotion = reducedMotion,
            )
        }

    if (isTop) {
        SideEffect {
            onRegisterTopDragProvider { sheetController.dragOffsetY.value }
        }
    }

    val latestOnExitFinished by androidx.compose.runtime.rememberUpdatedState(onExitFinished)
    androidx.compose.runtime.DisposableEffect(entry.id, isExiting) {
        onDispose {
            if (isExiting) {
                latestOnExitFinished()
            }
        }
    }

    LaunchedEffect(isExiting, reducedMotion, useMorph) {
        if (!isExiting) {
            val enterSpec =
                if (useMorph) {
                    VibraMotion.morphMenuOpenSpec(false)
                } else {
                    VibraMotion.sheetSpec(reducedMotion)
                }
            progress.animateTo(1f, enterSpec)
        } else {
            val exitSpec =
                if (useMorph) {
                    VibraMotion.morphMenuCloseSpec(false)
                } else {
                    VibraMotion.sheetExitSpec(reducedMotion)
                }
            try {
                progress.animateTo(0f, exitSpec)
            } finally {
                latestOnExitFinished()
            }
        }
    }

    val isCovered = !isTop && !isExiting
    LaunchedEffect(isCovered, reducedMotion) {
        val target = if (isCovered) 1f else 0f
        coveredProgress.animateTo(target, VibraMotion.sheetSpec(reducedMotion))
    }

    // Smoothly lift & center tall expanded popups from bottom-anchored (bias = 1f) to centered (bias = 0f).
    // Deferred read via `verticalBiasState.value` inside Layout phase so expanding/collapsing never recomposes.
    val targetBias =
        when {
            entry.alignment == Alignment.Center -> 0f
            sheetController.isExpanded -> 0f
            else -> 1f
        }
    val verticalBiasState =
        animateFloatAsState(
            targetValue = targetBias,
            animationSpec = VibraMotion.sheetSpec(reducedMotion),
            label = "modalVerticalBias",
        )
    val alignmentProvider: () -> Alignment =
        remember(entry.alignment, verticalBiasState) {
            {
                if (entry.alignment == Alignment.BottomCenter || entry.alignment == Alignment.Center) {
                    BiasAlignment(horizontalBias = 0f, verticalBias = verticalBiasState.value)
                } else {
                    entry.alignment
                }
            }
        }

    val layerZIndex =
        when {
            isExiting -> 3f
            isTop -> 2f
            else -> 0f
        }

    if (morphOrigin != null && !reducedMotion) {
        VibraMorphModalLayerBody(
            entry = entry,
            morphOrigin = morphOrigin,
            isTop = isTop,
            isExiting = isExiting,
            isCovered = isCovered,
            layerZIndex = layerZIndex,
            alignmentProvider = alignmentProvider,
            progress = progress,
            coveredProgress = coveredProgress,
            coveredDropPx = coveredDropPx,
            dismissThresholdPx = dismissThresholdPx,
            sheetController = sheetController,
            motionState = motionState,
            onRequestProgrammaticDismiss = latestProgrammaticDismiss,
        )
        return
    }

    val sheetShadowBleed = shadowBleedFor(VibraElevation.Level3)
    val sheetShadowBleedPx = with(density) { sheetShadowBleed.toPx() }
    val sheetSnapshotLayer = rememberGraphicsLayer()
    val hasSheetSnapshot = remember(entry.id) { BooleanArray(1) }
    val lastSheetSize = remember(entry.id) { mutableStateOf(IntSize.Zero) }

    Layout(
        modifier =
            Modifier
                .fillMaxSize()
                .zIndex(layerZIndex)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 12.dp, vertical = 12.dp)
                .semantics {
                    if (!isTop) hideFromAccessibility()
                },
        content = {
        Box(
            modifier =
                Modifier
                    .widthIn(max = entry.maxWidth)
                    .offset {
                        // Do NOT clamp `p` at 1f so the spring overshoot travels naturally.
                        val p = progress.value
                        val entrySlide = (1f - p) * slideDistancePx
                        val coverDrop = coveredProgress.value * coveredDropPx
                        val drag = sheetController.dragOffsetY.value
                        IntOffset(0, (entrySlide + coverDrop + drag).roundToInt())
                    }
                    // Expand RenderNode bounds by Level3 shadow bleed so HWUI offscreen FBOs
                    // during enter/exit/drag alpha fades never clip vibraOuterShadow to a rectangle.
                    .vibraUnboundedShadowLayer(bleed = sheetShadowBleed) {
                        val p = progress.value
                        val cover = coveredProgress.value.coerceIn(0f, 1f)
                        val drag = sheetController.dragOffsetY.value
                        val dragAlpha =
                            (1f - (drag.coerceAtLeast(0f) / (dismissThresholdPx * 3.2f)))
                                .coerceIn(0.45f, 1f)
                        alpha = p.coerceIn(0f, 1f) * (1f - cover) * dragAlpha
                        // Subtle physical spring scale anchored at the dialog's actual bottom edge.
                        val bottomPivotY =
                            if (size.height > 1f) {
                                ((size.height - sheetShadowBleedPx) / size.height).coerceIn(0.5f, 1f)
                            } else {
                                1f
                            }
                        transformOrigin = TransformOrigin(0.5f, bottomPivotY)
                        val entryScale = (0.955f + 0.045f * p).coerceIn(0.92f, 1.02f)
                        val coverScale = 1f - 0.04f * cover
                        val s = entryScale * coverScale
                        scaleX = s
                        scaleY = s
                    }
                    .then(
                        if (isTop) {
                            Modifier.pointerInput(entry.id) {
                                // Consume unhandled taps inside the sheet so they don't dismiss via the scrim.
                                detectTapGestures { }
                            }
                        } else {
                            Modifier
                        },
                    ),
        ) {
            if (!isExiting) {
                Box(
                    modifier =
                        Modifier
                            .onSizeChanged { measured ->
                                if (measured.width > 0 && measured.height > 0) {
                                    lastSheetSize.value = measured
                                }
                            }
                            .drawWithContent {
                                if (size.width >= 1f && size.height >= 1f) {
                                    val pad = sheetShadowBleedPx.roundToInt().coerceAtLeast(0)
                                    val snapSize =
                                        IntSize(
                                            width = (size.width.roundToInt() + pad * 2).coerceAtLeast(1),
                                            height = (size.height.roundToInt() + pad * 2).coerceAtLeast(1),
                                        )
                                    sheetSnapshotLayer.record(snapSize) {
                                        translate(left = pad.toFloat(), top = pad.toFloat()) {
                                            this@drawWithContent.drawContent()
                                        }
                                    }
                                    hasSheetSnapshot[0] = true
                                    translate(left = -pad.toFloat(), top = -pad.toFloat()) {
                                        drawLayer(sheetSnapshotLayer)
                                    }
                                } else {
                                    drawContent()
                                }
                            },
                ) {
                    // Propagate the 14 dp + 45% scrim layer so every modal shell sums blur (14 + 20 = 34 dp)
                    // and inner sections sum to 44 dp in ONE GPU pass (DESIGN.md §7).
                    // Freeze live blur sampling on covered parent dialogs so they cost 0 GPU while hidden.
                    CompositionLocalProvider(
                        LocalVibraModalSheetController provides sheetController,
                        LocalVibraModalMotion provides motionState,
                        LocalSharedBlurFrozen provides (LocalSharedBlurFrozen.current || isCovered),
                    ) {
                        ProvideVibraBlurStack(
                            addedBlur = VibraBlurTokens.OverlayScrimBlur,
                            addedTint = VibraNoir.Scrim,
                        ) {
                            entry.content(this) { latestProgrammaticDismiss() }
                        }
                    }
                }
            } else {
                // Exiting: play back the unclipped GPU snapshot (including Level3 outer shadow)
                // with 0 ms touch passthrough and zero dependency on disposed caller state.
                val frozenSize = lastSheetSize.value
                val frozenW = with(density) { frozenSize.width.coerceAtLeast(1).toDp() }
                val frozenH = with(density) { frozenSize.height.coerceAtLeast(1).toDp() }
                Box(
                    modifier =
                        Modifier
                            .size(frozenW, frozenH)
                            .clearAndSetSemantics {}
                            .drawWithContent {
                                if (hasSheetSnapshot[0]) {
                                    val pad = sheetShadowBleedPx.roundToInt().coerceAtLeast(0)
                                    translate(left = -pad.toFloat(), top = -pad.toFloat()) {
                                        drawLayer(sheetSnapshotLayer)
                                    }
                                }
                            },
                )
            }
        }
        },
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val placeable = measurables.first().measure(loose)
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        layout(w, h) {
            val offset =
                alignmentProvider().align(
                    size = IntSize(placeable.width, placeable.height),
                    space = IntSize(w, h),
                    layoutDirection = layoutDirection,
                )
            placeable.placeRelative(offset)
        }
    }
}

@Immutable
private data class MorphModalContainerShape(
    val rect: Rect,
    val radiusPx: Float,
    val useSmoothCorner: Boolean,
    val smoothCornerDp: Dp,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        if (rect.width <= 0f || rect.height <= 0f) return Outline.Rectangle(Rect.Zero)
        if (useSmoothCorner) {
            val matchesFullBox =
                abs(rect.left) <= 0.5f &&
                    abs(rect.top) <= 0.5f &&
                    abs(rect.width - size.width) <= 0.5f &&
                    abs(rect.height - size.height) <= 0.5f
            if (matchesFullBox) {
                return SmoothCornerShape(smoothCornerDp).createOutline(size, layoutDirection, density)
            }
            val rPx = with(density) { smoothCornerDp.toPx() }
            val geom =
                SmoothCornerGeometry.compute(
                    width = rect.width,
                    height = rect.height,
                    topLeft = rPx,
                    topRight = rPx,
                    bottomRight = rPx,
                    bottomLeft = rPx,
                )
            if (geom.isPureRectangle) return Outline.Rectangle(rect)
            if (geom.isPureRoundedRect) {
                return Outline.Rounded(RoundRect(rect, CornerRadius(geom.topLeft.radius)))
            }
            val path = Path()
            SmoothCornerGeometry.buildPath(path, geom, offsetX = rect.left, offsetY = rect.top)
            return Outline.Generic(path)
        }
        val clampedR = radiusPx.coerceIn(0f, minOf(rect.width, rect.height) * 0.5f)
        return Outline.Rounded(RoundRect(rect, CornerRadius(clampedR)))
    }
}

@Stable
private class MorphModalGeometryHolder {
    var hostOriginInRoot: Offset = Offset.Zero
    var lastValidStartLocal: Rect? = null
    var startLocal: Rect = Rect.Zero
    var targetLocal: Rect = Rect.Zero
    var unionLocal: Rect = Rect.Zero
    var lastMeasuredTargetSize: Size = Size.Zero
    var hasValidStartOrigin: Boolean = false
    var lastBorderTop: Float = Float.NaN
    var lastBorderBottom: Float = Float.NaN
    var lastStrokeColor: Color = Color.Unspecified
    var cachedBorderBrush: Brush? = null
    val borderPath: Path = Path()
    var lastShadowTargetW: Int = -1
    var lastShadowTargetH: Int = -1
}

private fun lerpModalRect(
    start: Rect,
    stop: Rect,
    fraction: Float,
): Rect =
    Rect(
        left = lerp(start.left, stop.left, fraction),
        top = lerp(start.top, stop.top, fraction),
        right = lerp(start.right, stop.right, fraction),
        bottom = lerp(start.bottom, stop.bottom, fraction),
    )

/**
 * Container-transform morph body for [VibraModalLayer]: expands the originating dark-glass button
 * directly into the floating [VibraDialogSheet] at its exact normal resting position, and morphs
 * it smoothly back into the button on close (with 0 ms touch passthrough via a hardware snapshot).
 */
@Composable
private fun VibraMorphModalLayerBody(
    entry: VibraModalEntry,
    morphOrigin: VibraModalMorphOrigin,
    isTop: Boolean,
    isExiting: Boolean,
    isCovered: Boolean,
    layerZIndex: Float,
    alignmentProvider: () -> Alignment,
    progress: Animatable<Float, *>,
    coveredProgress: Animatable<Float, *>,
    coveredDropPx: Float,
    dismissThresholdPx: Float,
    sheetController: VibraModalSheetController,
    motionState: VibraModalMotionState,
    onRequestProgrammaticDismiss: () -> Unit,
) {
    val geometry = remember(entry.id) { MorphModalGeometryHolder() }
    val contentSnapshotLayer = rememberGraphicsLayer()
    val hasRecordedSnapshot = remember(entry.id) { BooleanArray(1) }
    val resizeEvents = remember(entry.id) { Channel<Unit>(Channel.CONFLATED) }
    var isTargetResizing by remember(entry.id) { mutableStateOf(false) }

    LaunchedEffect(resizeEvents) {
        resizeEvents.receiveAsFlow().collectLatest {
            isTargetResizing = true
            delay(140L)
            isTargetResizing = false
        }
    }

    val shellRadiusDp = VibraDialogTokens.ShellRadius
    val shellShape = VibraDialogTokens.ShellShape
    val vibraColors = VibraTheme.colors
    val strokeColor = vibraColors.surfaceStroke
    val statusBarsInsets = WindowInsets.statusBars
    val navBarsInsets = WindowInsets.navigationBars
    val imeInsets = WindowInsets.ime
    val cutoutInsets = WindowInsets.displayCutout

    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .zIndex(layerZIndex)
                .onPlaced { coords ->
                    geometry.hostOriginInRoot = coords.positionInRoot()
                }
                .semantics {
                    if (!isTop) hideFromAccessibility()
                },
    ) {
        ProvideVibraBlurStack(
            addedBlur = VibraBlurTokens.OverlayScrimBlur,
            addedTint = VibraNoir.Scrim,
            backgroundColor = vibraColors.back,
        ) {
            Layout(
                modifier = Modifier.fillMaxSize(),
                content = {
                    // Child 0: Unclipped Level3 outer shadow strictly matching targetLocal.
                    // Modulate shadow opacity directly via alphaProvider (never graphicsLayer.alpha < 1f)
                    // so HWUI never allocates a tight targetLocal FBO that clips the outer shadow.
                    Box(
                        modifier =
                            Modifier
                                .clearAndSetSemantics {}
                                .graphicsLayer {
                                    val p = progress.value.coerceIn(0f, 1f)
                                    val cover = coveredProgress.value.coerceIn(0f, 1f)
                                    val drag = sheetController.dragOffsetY.value
                                    translationY = drag * p + cover * coveredDropPx
                                }
                                .vibraOuterShadow(
                                    elevation = VibraElevation.Level3,
                                    shape = shellShape,
                                    isMorphing = isTargetResizing,
                                    alphaProvider = {
                                        val p = progress.value.coerceIn(0f, 1f)
                                        val cover = coveredProgress.value.coerceIn(0f, 1f)
                                        val drag = sheetController.dragOffsetY.value
                                        val dragAlpha =
                                            (1f - (drag.coerceAtLeast(0f) / (dismissThresholdPx * 3.2f)))
                                                .coerceIn(0.45f, 1f)
                                        val shadowReveal =
                                            if (geometry.hasValidStartOrigin) {
                                                ((p - 0.55f) / 0.45f).coerceIn(0f, 1f)
                                            } else {
                                                p
                                            }
                                        shadowReveal * (1f - cover) * dragAlpha
                                    },
                                ),
                    )

                    // Child 1: Clipped morphing glass shell sized to unionLocal.
                    Layout(
                        modifier =
                            Modifier
                                .graphicsLayer {
                                    val p = progress.value.coerceIn(0f, 1f)
                                    val cover = coveredProgress.value.coerceIn(0f, 1f)
                                    val drag = sheetController.dragOffsetY.value
                                    val dragAlpha =
                                        (1f - (drag.coerceAtLeast(0f) / (dismissThresholdPx * 3.2f)))
                                            .coerceIn(0.45f, 1f)
                                    val unionOrigin = geometry.unionLocal.topLeft
                                    val startInUnion = geometry.startLocal.translate(-unionOrigin.x, -unionOrigin.y)
                                    val targetInUnion = geometry.targetLocal.translate(-unionOrigin.x, -unionOrigin.y)
                                    val currentRect =
                                        if (geometry.hasValidStartOrigin) {
                                            lerpModalRect(startInUnion, targetInUnion, p)
                                        } else {
                                            targetInUnion
                                        }
                                    val targetRadiusPx = shellRadiusDp.toPx()
                                    val startRadiusPx =
                                        morphOrigin.triggerCornerRadiusDp?.toPx()
                                            ?: (minOf(startInUnion.width, startInUnion.height) * 0.5f)
                                    val currentRadius =
                                        if (geometry.hasValidStartOrigin) {
                                            lerp(startRadiusPx, targetRadiusPx, p)
                                        } else {
                                            targetRadiusPx
                                        }
                                    alpha =
                                        if (geometry.hasValidStartOrigin) {
                                            (1f - cover) * dragAlpha
                                        } else {
                                            p * (1f - cover) * dragAlpha
                                        }
                                    translationY = drag * p + cover * coveredDropPx
                                    val coverScale = 1f - 0.04f * cover
                                    if (coverScale < 0.999f) {
                                        transformOrigin = TransformOrigin(0.5f, 1f)
                                        scaleX = coverScale
                                        scaleY = coverScale
                                    }
                                    shape =
                                        MorphModalContainerShape(
                                            rect = currentRect,
                                            radiusPx = currentRadius,
                                            useSmoothCorner = !geometry.hasValidStartOrigin || p >= 0.999f,
                                            smoothCornerDp = shellRadiusDp,
                                        )
                                    clip = true
                                }
                                .vibraGlassSurface(
                                    shape = RectangleShape,
                                    blurRadius = VibraBlurTokens.SurfaceBlur,
                                    tint = vibraColors.surface,
                                    strokeColor = Color.Transparent,
                                )
                                .drawWithContent {
                                    drawContent()
                                    val p = progress.value.coerceIn(0f, 1f)
                                    val unionOrigin = geometry.unionLocal.topLeft
                                    val startInUnion = geometry.startLocal.translate(-unionOrigin.x, -unionOrigin.y)
                                    val targetInUnion = geometry.targetLocal.translate(-unionOrigin.x, -unionOrigin.y)
                                    val currentRect =
                                        if (geometry.hasValidStartOrigin) {
                                            lerpModalRect(startInUnion, targetInUnion, p)
                                        } else {
                                            targetInUnion
                                        }
                                    val strokePx = 1.dp.toPx()
                                    val half = strokePx * 0.5f
                                    val insetW = currentRect.width - strokePx
                                    val insetH = currentRect.height - strokePx
                                    if (insetW <= 0f || insetH <= 0f) return@drawWithContent

                                    val borderBrush =
                                        if (
                                            geometry.cachedBorderBrush == null ||
                                            geometry.lastBorderTop != currentRect.top ||
                                            geometry.lastBorderBottom != currentRect.bottom ||
                                            geometry.lastStrokeColor != strokeColor
                                        ) {
                                            val topHighlight =
                                                strokeColor.copy(
                                                    alpha = (strokeColor.alpha * 1.45f).coerceAtMost(0.22f),
                                                )
                                            val bottomEdge =
                                                strokeColor.copy(
                                                    alpha = strokeColor.alpha * 0.70f,
                                                )
                                            Brush.verticalGradient(
                                                colors = listOf(topHighlight, strokeColor, bottomEdge),
                                                startY = currentRect.top,
                                                endY = currentRect.bottom,
                                            ).also {
                                                geometry.cachedBorderBrush = it
                                                geometry.lastBorderTop = currentRect.top
                                                geometry.lastBorderBottom = currentRect.bottom
                                                geometry.lastStrokeColor = strokeColor
                                            }
                                        } else {
                                            geometry.cachedBorderBrush!!
                                        }

                                    val useSmooth = !geometry.hasValidStartOrigin || p >= 0.999f
                                    val targetRadiusPx = shellRadiusDp.toPx()
                                    val startRadiusPx =
                                        morphOrigin.triggerCornerRadiusDp?.toPx()
                                            ?: (minOf(startInUnion.width, startInUnion.height) * 0.5f)
                                    val rawRadius =
                                        if (geometry.hasValidStartOrigin) {
                                            lerp(startRadiusPx, targetRadiusPx, p)
                                        } else {
                                            targetRadiusPx
                                        }
                                    val arcR = (rawRadius - half).coerceAtLeast(0f)

                                    if (useSmooth) {
                                        val geom =
                                            SmoothCornerGeometry.compute(
                                                width = insetW,
                                                height = insetH,
                                                topLeft = arcR,
                                                topRight = arcR,
                                                bottomRight = arcR,
                                                bottomLeft = arcR,
                                            )
                                        val path = geometry.borderPath
                                        path.reset()
                                        SmoothCornerGeometry.buildPath(
                                            path = path,
                                            geom = geom,
                                            offsetX = currentRect.left + half,
                                            offsetY = currentRect.top + half,
                                        )
                                        drawPath(
                                            path = path,
                                            brush = borderBrush,
                                            style = Stroke(width = strokePx),
                                        )
                                    } else {
                                        val clampedR = arcR.coerceAtMost(minOf(insetW, insetH) * 0.5f)
                                        drawRoundRect(
                                            brush = borderBrush,
                                            topLeft = Offset(currentRect.left + half, currentRect.top + half),
                                            size = Size(insetW, insetH),
                                            cornerRadius = CornerRadius(clampedR, clampedR),
                                            style = Stroke(width = strokePx),
                                        )
                                    }
                                },
                        content = {
                            // Sub-child 0: Non-interactive trigger icon proxy centered on startLocal.
                            Box(
                                modifier =
                                    Modifier
                                        .clearAndSetSemantics {}
                                        .graphicsLayer {
                                            if (!geometry.hasValidStartOrigin) {
                                                alpha = 0f
                                            } else {
                                                val p = progress.value.coerceIn(0f, 1f)
                                                val fadeEnd = if (isExiting) 0.30f else 0.25f
                                                alpha = (1f - p / fadeEnd).coerceIn(0f, 1f)
                                            }
                                        },
                                contentAlignment = Alignment.Center,
                            ) {
                                morphOrigin.triggerIcon()
                            }

                            // Sub-child 1: Live existing VibraDialogSheet while open; pure GPU snapshot
                            // while closing so all pointer inputs unmount at frame 0 (0 ms passthrough).
                            // Both states share the exact same computeMorphContentTransform() anchored
                            // to startLocal so content expands OUT of the trigger button (e.g. `⋯`) and
                            // retracts symmetrically back INTO it without text reflow.
                            if (!isExiting) {
                                Box(
                                    modifier =
                                        Modifier
                                            .then(
                                                if (isTop) {
                                                    Modifier.pointerInput(entry.id) {
                                                        // Consume unhandled taps inside targetLocal only.
                                                        detectTapGestures { }
                                                    }
                                                } else {
                                                    Modifier
                                                },
                                            )
                                            // Transform + reveal precede drawWithContent so snapshot always records at 1:1 alpha=1f.
                                            .graphicsLayer {
                                                val p = progress.value.coerceIn(0f, 1f)
                                                if (!geometry.hasValidStartOrigin) {
                                                    transformOrigin = TransformOrigin.Center
                                                    translationX = 0f
                                                    translationY = 0f
                                                    scaleX = 1f
                                                    scaleY = 1f
                                                    alpha = 1f
                                                } else {
                                                    val unionOrigin = geometry.unionLocal.topLeft
                                                    val startInUnion = geometry.startLocal.translate(-unionOrigin.x, -unionOrigin.y)
                                                    val targetInUnion = geometry.targetLocal.translate(-unionOrigin.x, -unionOrigin.y)
                                                    val xform = computeMorphContentTransform(startInUnion, targetInUnion, p)
                                                    transformOrigin = TransformOrigin(xform.pivotX, xform.pivotY)
                                                    translationX = xform.translationX
                                                    translationY = xform.translationY
                                                    scaleX = xform.scale
                                                    scaleY = xform.scale
                                                    alpha = xform.alpha
                                                }
                                            }
                                            .drawWithContent {
                                                if (size.width >= 1f && size.height >= 1f) {
                                                    contentSnapshotLayer.record {
                                                        this@drawWithContent.drawContent()
                                                    }
                                                    hasRecordedSnapshot[0] = true
                                                }
                                                drawLayer(contentSnapshotLayer)
                                            },
                                ) {
                                    CompositionLocalProvider(
                                        LocalVibraModalSheetController provides sheetController,
                                        LocalVibraModalMotion provides motionState,
                                        LocalSharedBlurFrozen provides (LocalSharedBlurFrozen.current || isCovered),
                                        LocalVibraModalMorphShellActive provides true,
                                    ) {
                                        entry.content(this) { onRequestProgrammaticDismiss() }
                                    }
                                }
                            } else {
                                Box(
                                    modifier =
                                        Modifier
                                            .clearAndSetSemantics {}
                                            .graphicsLayer {
                                                val p = progress.value.coerceIn(0f, 1f)
                                                if (!geometry.hasValidStartOrigin) {
                                                    transformOrigin = TransformOrigin.Center
                                                    translationX = 0f
                                                    translationY = 0f
                                                    scaleX = 1f
                                                    scaleY = 1f
                                                    alpha = 1f
                                                } else {
                                                    val unionOrigin = geometry.unionLocal.topLeft
                                                    val startInUnion = geometry.startLocal.translate(-unionOrigin.x, -unionOrigin.y)
                                                    val targetInUnion = geometry.targetLocal.translate(-unionOrigin.x, -unionOrigin.y)
                                                    val xform = computeMorphContentTransform(startInUnion, targetInUnion, p)
                                                    transformOrigin = TransformOrigin(xform.pivotX, xform.pivotY)
                                                    translationX = xform.translationX
                                                    translationY = xform.translationY
                                                    scaleX = xform.scale
                                                    scaleY = xform.scale
                                                    alpha = xform.alpha
                                                }
                                            }
                                            .drawWithContent {
                                                if (hasRecordedSnapshot[0]) {
                                                    drawLayer(contentSnapshotLayer)
                                                }
                                            },
                                )
                            }
                        },
                    ) { measurables, viewportConstraints ->
                        val viewportW = viewportConstraints.maxWidth.toFloat()
                        val viewportH = viewportConstraints.maxHeight.toFloat()
                        val marginPx = 12.dp.toPx()

                        val padLeft = maxOf(0, cutoutInsets.getLeft(this, layoutDirection)).toFloat() + marginPx
                        val padRight = maxOf(0, cutoutInsets.getRight(this, layoutDirection)).toFloat() + marginPx
                        val padTop = statusBarsInsets.getTop(this).toFloat() + marginPx
                        val padBottom = maxOf(navBarsInsets.getBottom(this), imeInsets.getBottom(this)).toFloat() + marginPx

                        val availW = (viewportW - padLeft - padRight).coerceAtLeast(1f)
                        val availH = (viewportH - padTop - padBottom).coerceAtLeast(1f)
                        val maxDialogW = minOf(availW, entry.maxWidth.toPx()).coerceAtLeast(1f)

                        val triggerMeasurable = measurables[0]
                        val contentMeasurable = measurables[1]

                        val contentPlaceable =
                            if (!isExiting) {
                                contentMeasurable.measure(
                                    Constraints(
                                        minWidth = 0,
                                        maxWidth = maxDialogW.roundToInt(),
                                        minHeight = 0,
                                        maxHeight = availH.roundToInt(),
                                    ),
                                ).also { placed ->
                                    geometry.lastMeasuredTargetSize =
                                        Size(
                                            width = placed.width.toFloat().coerceAtLeast(1f),
                                            height = placed.height.toFloat().coerceAtLeast(1f),
                                        )
                                }
                            } else {
                                val frozen =
                                    if (geometry.lastMeasuredTargetSize.width >= 1f && geometry.lastMeasuredTargetSize.height >= 1f) {
                                        geometry.lastMeasuredTargetSize
                                    } else {
                                        Size(maxDialogW, minOf(availH, 240.dp.toPx()))
                                    }
                                contentMeasurable.measure(
                                    Constraints.fixed(
                                        width = frozen.width.roundToInt().coerceAtLeast(1),
                                        height = frozen.height.roundToInt().coerceAtLeast(1),
                                    ),
                                )
                            }

                        val alignedOffset =
                            alignmentProvider().align(
                                size = IntSize(contentPlaceable.width, contentPlaceable.height),
                                space = IntSize(availW.roundToInt(), availH.roundToInt()),
                                layoutDirection = layoutDirection,
                            )
                        val targetLeft = (padLeft + alignedOffset.x).coerceIn(padLeft, (viewportW - padRight - contentPlaceable.width).coerceAtLeast(padLeft))
                        val targetTop = (padTop + alignedOffset.y).coerceIn(padTop, (viewportH - padBottom - contentPlaceable.height).coerceAtLeast(padTop))
                        val targetLocal =
                            Rect(
                                left = targetLeft,
                                top = targetTop,
                                right = targetLeft + contentPlaceable.width,
                                bottom = targetTop + contentPlaceable.height,
                            )

                        val liveLocal =
                            morphOrigin.liveBoundsProvider()?.translate(
                                -geometry.hostOriginInRoot.x,
                                -geometry.hostOriginInRoot.y,
                            )
                        val fallbackLocal =
                            morphOrigin.fallbackStartBounds
                                .takeIf { isValidMorphRect(it) }
                                ?.translate(-geometry.hostOriginInRoot.x, -geometry.hostOriginInRoot.y)
                        val resolvedStart =
                            resolveMorphStartRect(
                                liveLocal = liveLocal,
                                lastValidLocal = geometry.lastValidStartLocal,
                                fallbackLocal = fallbackLocal,
                                viewportSize = Size(viewportW, viewportH),
                            )
                        if (resolvedStart != null) {
                            geometry.lastValidStartLocal = resolvedStart
                        }

                        val effectiveStart = resolvedStart ?: targetLocal
                        val unionLocal = computeMorphUnionBounds(effectiveStart, targetLocal)

                        geometry.hasValidStartOrigin = resolvedStart != null
                        geometry.startLocal = effectiveStart
                        geometry.targetLocal = targetLocal
                        geometry.unionLocal = unionLocal

                        val newTargetW = targetLocal.width.roundToInt().coerceAtLeast(1)
                        val newTargetH = targetLocal.height.roundToInt().coerceAtLeast(1)
                        if (
                            geometry.lastShadowTargetW > 0 &&
                            (geometry.lastShadowTargetW != newTargetW || geometry.lastShadowTargetH != newTargetH)
                        ) {
                            resizeEvents.trySend(Unit)
                        }
                        geometry.lastShadowTargetW = newTargetW
                        geometry.lastShadowTargetH = newTargetH

                        val triggerPlaceable =
                            triggerMeasurable.measure(
                                Constraints.fixed(
                                    width = effectiveStart.width.roundToInt().coerceAtLeast(1),
                                    height = effectiveStart.height.roundToInt().coerceAtLeast(1),
                                ),
                            )

                        val unionW = unionLocal.width.roundToInt().coerceAtLeast(1)
                        val unionH = unionLocal.height.roundToInt().coerceAtLeast(1)
                        layout(unionW, unionH) {
                            triggerPlaceable.place(
                                x = (effectiveStart.left - unionLocal.left).roundToInt(),
                                y = (effectiveStart.top - unionLocal.top).roundToInt(),
                            )
                            contentPlaceable.place(
                                x = (targetLocal.left - unionLocal.left).roundToInt(),
                                y = (targetLocal.top - unionLocal.top).roundToInt(),
                            )
                        }
                    }
                },
            ) { measurables, constraints ->
                // Measure Child 1 (clipped morphing glass container) FIRST so geometry.targetLocal
                // and geometry.unionLocal are populated synchronously in this single layout pass.
                val morphPlaceable = measurables[1].measure(constraints.copy(minWidth = 0, minHeight = 0))
                val target = geometry.targetLocal
                val union = geometry.unionLocal
                val shadowPlaceable =
                    measurables[0].measure(
                        Constraints.fixed(
                            width = target.width.roundToInt().coerceAtLeast(1),
                            height = target.height.roundToInt().coerceAtLeast(1),
                        ),
                    )
                layout(constraints.maxWidth, constraints.maxHeight) {
                    shadowPlaceable.place(
                        x = target.left.roundToInt(),
                        y = target.top.roundToInt(),
                    )
                    morphPlaceable.place(
                        x = union.left.roundToInt(),
                        y = union.top.roundToInt(),
                    )
                }
            }
        }
    }
}

internal fun shouldInterceptModalScrimInput(hasActiveEntry: Boolean): Boolean = hasActiveEntry
