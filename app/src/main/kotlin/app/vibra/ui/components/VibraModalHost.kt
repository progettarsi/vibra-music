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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.hazeBlur
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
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
    val onDismiss: () -> Unit,
    val content: @Composable BoxScope.(dismiss: () -> Unit) -> Unit,
)

@Stable
class VibraModalHostState {
    internal val entries = mutableStateListOf<VibraModalEntry>()
    val isVisible: Boolean get() = entries.isNotEmpty()
    internal var isAnimatingOut by mutableStateOf(false)
    val isActiveOrAnimating: Boolean get() = isVisible || isAnimatingOut

    fun show(entry: VibraModalEntry) {
        val idx = entries.indexOfFirst { it.id == entry.id }
        if (idx >= 0) {
            if (entries[idx] != entry) {
                entries[idx] = entry
            }
        } else {
            entries.add(entry)
        }
    }

    fun dismiss(id: Any) {
        entries.removeAll { it.id == id }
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
) {
    internal val dragOffsetY = Animatable(0f)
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
                scope.launch { dragOffsetY.snapTo(next) }
            }
        } else {
            // Upward drag: expand tall sheet or apply subtle elastic resistance.
            if (canExpand && !isExpanded && next < -dismissThresholdPx * 0.35f) {
                isExpanded = true
                scope.launch { dragOffsetY.animateTo(0f, VibraMotion.sheetSpec(reducedMotion)) }
            } else {
                val damped = next * 0.22f
                scope.launch { dragOffsetY.snapTo(damped.coerceAtLeast(-36f)) }
            }
        }
    }

    fun onDragEnd(velocityY: Float) {
        val current = dragOffsetY.value
        if (canSwipeDismiss() && (current > dismissThresholdPx || velocityY > 950f)) {
            if (isExpanded && velocityY < 1600f && current < dismissThresholdPx * 1.4f) {
                isExpanded = false
                scope.launch { dragOffsetY.animateTo(0f, VibraMotion.sheetSpec(reducedMotion)) }
            } else {
                onRequestDismiss()
            }
        } else if (canExpand && !isExpanded && (current < -20f || velocityY < -700f)) {
            isExpanded = true
            scope.launch { dragOffsetY.animateTo(0f, VibraMotion.sheetSpec(reducedMotion)) }
        } else {
            scope.launch { dragOffsetY.animateTo(0f, VibraMotion.sheetSpec(reducedMotion)) }
        }
    }

    fun reset() {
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
    val exitingEntries = remember { mutableStateListOf<VibraModalEntry>() }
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
    val realBlur = rememberRealBlurEnabled() && (sharedBlur != null || hazeState != null)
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
        topEntry?.onDismiss()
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
                    .pointerInput(topEntry?.id, topEntry?.dismissOnOutsideTap) {
                        detectTapGestures {
                            if (topEntry != null && topEntry.dismissOnOutsideTap) {
                                topEntry.onDismiss()
                            }
                        }
                    },
        )

        // Render ALL active entries (preserving parent compositions when a child dialog opens on top)
        // plus any exiting entries animating out.
        for (entry in activeEntries) {
            val isTop = entry.id == topEntry?.id
            key(entry.id) {
                VibraModalLayer(
                    entry = entry,
                    isTop = isTop,
                    isExiting = false,
                    reducedMotion = reducedMotion,
                    dismissThresholdPx = dismissThresholdPx,
                    onRegisterTopDragProvider = { provider ->
                        topDragOffsetProvider.value = provider
                    },
                    onExitFinished = {},
                )
            }
        }

        for (entry in effectiveExiting) {
            key(entry.id) {
                VibraModalLayer(
                    entry = entry,
                    isTop = false,
                    isExiting = true,
                    reducedMotion = reducedMotion,
                    dismissThresholdPx = dismissThresholdPx,
                    onRegisterTopDragProvider = {},
                    onExitFinished = {
                        exitingEntries.removeAll { it.id == entry.id }
                        if (state.entries.isEmpty() && exitingEntries.isEmpty()) {
                            state.isAnimatingOut = false
                        }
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
    onRegisterTopDragProvider: (() -> Float) -> Unit,
    onExitFinished: () -> Unit,
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val slideDistancePx = with(density) { 68.dp.toPx() }
    val coveredDropPx = with(density) { 16.dp.toPx() }

    val progress = remember { Animatable(0f) }
    val coveredProgress = remember { Animatable(if (!isTop && !isExiting) 1f else 0f) }

    val sheetController =
        remember(entry.id, reducedMotion, dismissThresholdPx) {
            VibraModalSheetController(
                scope = scope,
                reducedMotion = reducedMotion,
                dismissThresholdPx = dismissThresholdPx,
                canSwipeDismiss = { entry.swipeToDismiss && entry.dismissOnOutsideTap },
                onRequestDismiss = { entry.onDismiss() },
            )
        }

    val motionState =
        remember(progress, sheetController, reducedMotion) {
            VibraModalMotionState(
                progressProvider = { progress.value },
                dragOffsetProvider = { sheetController.dragOffsetY.value },
                reducedMotion = reducedMotion,
            )
        }

    if (isTop) {
        SideEffect {
            onRegisterTopDragProvider { sheetController.dragOffsetY.value }
        }
    }

    LaunchedEffect(isExiting, reducedMotion) {
        if (!isExiting) {
            progress.animateTo(1f, VibraMotion.sheetSpec(reducedMotion))
        } else {
            progress.animateTo(0f, VibraMotion.sheetExitSpec(reducedMotion))
            onExitFinished()
        }
    }

    val isCovered = !isTop && !isExiting
    LaunchedEffect(isCovered, reducedMotion) {
        val target = if (isCovered) 1f else 0f
        coveredProgress.animateTo(target, VibraMotion.sheetSpec(reducedMotion))
    }

    // Smoothly lift & center tall expanded popups from bottom-anchored (bias = 1f) to centered (bias = 0f).
    val targetBias =
        when {
            entry.alignment == Alignment.Center -> 0f
            sheetController.isExpanded -> 0f
            else -> 1f
        }
    val verticalBias by animateFloatAsState(
        targetValue = targetBias,
        animationSpec = VibraMotion.sheetSpec(reducedMotion),
        label = "modalVerticalBias",
    )
    val resolvedAlignment =
        if (entry.alignment == Alignment.BottomCenter || entry.alignment == Alignment.Center) {
            BiasAlignment(horizontalBias = 0f, verticalBias = verticalBias)
        } else {
            entry.alignment
        }

    val layerZIndex =
        when {
            isExiting -> 3f
            isTop -> 2f
            else -> 0f
        }

    Box(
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
        contentAlignment = resolvedAlignment,
    ) {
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
                    .graphicsLayer {
                        val p = progress.value
                        val cover = coveredProgress.value.coerceIn(0f, 1f)
                        val drag = sheetController.dragOffsetY.value
                        val dragAlpha =
                            (1f - (drag.coerceAtLeast(0f) / (dismissThresholdPx * 3.2f)))
                                .coerceIn(0.45f, 1f)
                        alpha = p.coerceIn(0f, 1f) * (1f - cover) * dragAlpha
                        // Subtle physical spring scale anchored at the bottom edge (zero motion blur).
                        transformOrigin = TransformOrigin(0.5f, 1f)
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
                    entry.content(this) { entry.onDismiss() }
                }
            }
        }
    }
}
