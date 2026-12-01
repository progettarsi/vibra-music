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
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.vibra.ui.detail.cachedVerticalMotionBlurEffect
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.theme.VibraNoir
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.hazeBlur
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * In-window modal entry rendered inside MainActivity's root Box (same Android Window, zIndex = 4f),
 * so Haze 2.0.1 blur(14.dp) + 45% black scrim + upward slide with cached vertical motion blur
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
        if (idx >= 0) entries[idx] = entry else entries.add(entry)
    }

    fun dismiss(id: Any) {
        entries.removeAll { it.id == id }
    }
}

val LocalVibraModalHost = staticCompositionLocalOf<VibraModalHostState?> { null }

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
    val top = state.entries.lastOrNull()
    var renderedEntry by remember { mutableStateOf<VibraModalEntry?>(null) }
    var targetVisible by remember { mutableStateOf(false) }

    if (top != null) {
        renderedEntry = top
        targetVisible = true
    } else if (renderedEntry != null) {
        targetVisible = false
    }

    val entry = renderedEntry ?: return
    val reducedMotion = rememberReducedMotion()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val progress = remember { Animatable(0f) }
    val enterSpec = VibraMotion.sheetSpec<Float>(reducedMotion)
    val exitSpec = VibraMotion.sheetExitSpec<Float>(reducedMotion)

    val slideDistancePx = with(density) { 84.dp.toPx() }
    val maxMotionBlurPx = with(density) { 12.dp.toPx() }
    val dismissThresholdPx = with(density) { 112.dp.toPx() }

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

    var lastAnimatedEntryId by remember { mutableStateOf<Any?>(null) }
    LaunchedEffect(targetVisible, entry.id) {
        if (targetVisible) {
            state.isAnimatingOut = false
            sheetController.dragOffsetY.snapTo(0f)
            if (lastAnimatedEntryId != null && lastAnimatedEntryId != entry.id && progress.value > 0.5f) {
                // Switching between stacked dialogs: give a crisp subtle rise without dropping the scrim.
                progress.snapTo(0.28f)
            }
            lastAnimatedEntryId = entry.id
            progress.animateTo(1f, enterSpec)
        } else {
            state.isAnimatingOut = true
            progress.animateTo(0f, exitSpec)
            if (!targetVisible && state.entries.isEmpty()) {
                renderedEntry = null
                lastAnimatedEntryId = null
                state.isAnimatingOut = false
            }
        }
    }

    val hazeState = LocalVibraHazeState.current
    val realBlur = rememberRealBlurEnabled() && hazeState != null
    val scrimBlurMod =
        if (realBlur && hazeState != null) {
            val scrimStyle =
                remember {
                    HazeBlurStyle {
                        blurEnabled(true)
                        blurRadius(VibraBlurTokens.OverlayScrimBlur)
                        noiseFactor(0f)
                        backgroundColor(VibraNoir.Back)
                    }
                }
            Modifier.hazeBlur(
                input = HazeInput.Sources(hazeState),
                style = scrimStyle,
                performanceMode = HazePerformanceMode.Performance,
            )
        } else {
            Modifier
        }

    BackHandler(enabled = targetVisible && entry.dismissOnBack) {
        entry.onDismiss()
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

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .zIndex(4f),
    ) {
        // Blurred + 45% black focus scrim driven by the same sheet progress (zero per-frame style allocs).
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val dragFade =
                            (1f - (sheetController.dragOffsetY.value.coerceAtLeast(0f) / (dismissThresholdPx * 2.8f)))
                                .coerceIn(0.25f, 1f)
                        alpha = progress.value.coerceIn(0f, 1f) * dragFade
                    }
                    .then(scrimBlurMod)
                    .background(VibraNoir.Scrim)
                    .pointerInput(entry.id, entry.dismissOnOutsideTap) {
                        detectTapGestures {
                            if (entry.dismissOnOutsideTap) entry.onDismiss()
                        }
                    },
        )

        // Bottom-anchored popup container with IME & system bars insets, placement-phase offset
        // (so Haze tracks exact bounds every frame with 0 recompositions), and cached vertical motion blur.
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
            contentAlignment = resolvedAlignment,
        ) {
            Box(
                modifier =
                    Modifier
                        .widthIn(max = entry.maxWidth)
                        .offset {
                            val p = progress.value.coerceIn(0f, 1f)
                            val entrySlide = (1f - p) * slideDistancePx
                            val drag = sheetController.dragOffsetY.value
                            IntOffset(0, (entrySlide + drag).roundToInt())
                        }
                        .graphicsLayer {
                            val p = progress.value.coerceIn(0f, 1f)
                            val drag = sheetController.dragOffsetY.value
                            val dragAlpha =
                                (1f - (drag.coerceAtLeast(0f) / (dismissThresholdPx * 3.2f)))
                                    .coerceIn(0.45f, 1f)
                            alpha = p * dragAlpha
                            val travelFraction = (1f - p).coerceIn(0f, 1f)
                            val dragBlurBoost = (abs(drag) / (dismissThresholdPx * 4f)).coerceIn(0f, 0.35f)
                            val blurPx = (travelFraction + dragBlurBoost) * maxMotionBlurPx
                            renderEffect =
                                if (realBlur && !reducedMotion && blurPx > 0.5f) {
                                    cachedVerticalMotionBlurEffect(blurPx)
                                } else {
                                    null
                                }
                        }
                        .pointerInput(Unit) {
                            // Consume taps inside the sheet so they don't dismiss via the scrim.
                            detectTapGestures { }
                        },
            ) {
                // Propagate the 14 dp + 45% scrim layer so every modal shell sums blur (14 + 20 = 34 dp)
                // and inner sections sum to 44 dp in ONE GPU pass (DESIGN.md §7).
                CompositionLocalProvider(LocalVibraModalSheetController provides sheetController) {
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
}
