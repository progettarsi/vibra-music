/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import androidx.compose.animation.core.Animatable
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.rememberReducedMotion
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Shared symmetric two-state interactive collapsing header physics (DESIGN.md §6):
 *  - State `0f`: expanded Hero; State `1f`: compact TopBar.
 *  - Scrubbing down from `0f` or up from `1f` (when [listState] is at `(0, 0)`) follows the finger
 *    with light [dragResistance] (`0.86f`) for controlled yet smooth motion.
 *  - A short flick collapses cleanly to the compact TopBar without overshooting the feed; a
 *    slightly longer swipe (`progress >= 55%`) or faster fling carries remaining momentum straight
 *    into scrolling the content like a normal scroll.
 *  - Releasing past [snapThreshold] (`30%`) or with a deliberate flick completes smoothly to the
 *    target state via a spring (`dampingRatio = 0.92f`, `stiffness = 360f`); reversing before release
 *    returns cleanly. Never stops halfway and triggers zero haptic feedback.
 *  - Persists across navigation via `rememberSaveable` and self-heals if the restored list is scrolled.
 */
@Stable
class VibraCollapsibleHeaderState internal constructor(
    initialProgress: Float,
    private val isAtTop: () -> Boolean,
    private val scrollToTop: suspend () -> Unit,
    private val morphDistancePx: Float,
    private val scope: CoroutineScope,
    internal val isScrollInProgress: () -> Boolean = { false },
    val dragResistance: Float = 0.72f,
    val snapThreshold: Float = 0.34f,
    val flickVelocityThreshold: Float = 360f,
    val contentFlingVelocityThreshold: Float = 1400f,
    val extendedSwipeProgressThreshold: Float = 0.55f,
    val extendedSwipeFlingVelocityThreshold: Float = 650f,
) {
    var progress: Float by mutableFloatStateOf(initialProgress.coerceIn(0f, 1f))
        internal set

    var enabled: Boolean by mutableStateOf(true)
        internal set

    var reducedMotion: Boolean by mutableStateOf(false)
        internal set

    internal var gestureStartTarget: Float = if (initialProgress >= 0.5f) 1f else 0f
    internal var gestureActive: Boolean = false
    internal var startedFromCollapsed: Boolean = false
    internal var flingTarget: Float? = null
    internal var settleJob: Job? = null

    fun animateTo(
        target: Float,
        velocityPerSec: Float = 0f,
    ) {
        settleJob?.cancel()
        val clampedTarget = target.coerceIn(0f, 1f)
        val startVal = progress
        if (abs(startVal - clampedTarget) < 0.001f) {
            progress = clampedTarget
        } else {
            settleJob =
                scope.launch {
                    val anim = Animatable(startVal)
                    anim.animateTo(
                        targetValue = clampedTarget,
                        animationSpec = VibraMotion.collapsibleSnapSpec(reducedMotion),
                        initialVelocity = velocityPerSec.coerceIn(-4f, 4f),
                    ) {
                        progress = value
                    }
                    progress = clampedTarget
                }
        }
    }

    fun settleIfNeeded(velocityY: Float = 0f) {
        val p = progress
        if (p in 0.001f..0.999f) {
            val target =
                if (gestureStartTarget < 0.5f) {
                    if (p >= snapThreshold || velocityY < -flickVelocityThreshold) 1f else 0f
                } else {
                    if (p <= (1f - snapThreshold) || velocityY > flickVelocityThreshold) 0f else 1f
                }
            val normalizedVel = (-velocityY * dragResistance) / morphDistancePx.coerceAtLeast(1f)
            animateTo(target, normalizedVel)
        }
        resetGesture()
    }

    fun expandToHero() {
        resetGesture()
        scope.launch {
            if (!isAtTop()) {
                scrollToTop()
            }
            animateTo(0f, 0f)
        }
    }

    fun collapseToTopBar() {
        resetGesture()
        animateTo(1f, 0f)
    }

    fun resetGesture() {
        gestureActive = false
        startedFromCollapsed = false
        flingTarget = null
    }

    val nestedScrollConnection: NestedScrollConnection =
        object : NestedScrollConnection {
            override fun onPreScroll(
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (!enabled || available.y == 0f) return Offset.Zero
                val isUserInput = source == NestedScrollSource.UserInput

                if (isUserInput && !gestureActive) {
                    settleJob?.cancel()
                    flingTarget = null
                    gestureActive = true
                    gestureStartTarget = if (progress >= 0.5f) 1f else 0f
                    startedFromCollapsed = gestureStartTarget >= 0.5f
                }

                // Scrolling DOWN (finger moving UP, available.y < 0): scrub 0f -> 1f.
                // Accepts both UserInput and fling momentum so a slightly longer swipe collapses
                // the header and seamlessly carries remaining velocity into the feed content.
                if (available.y < 0f && progress < 1f) {
                    val deltaP = (-available.y * dragResistance) / morphDistancePx.coerceAtLeast(1f)
                    val nextP = (progress + deltaP).coerceIn(0f, 1f)
                    val consumedY = -((nextP - progress) * morphDistancePx / dragResistance)
                    progress = nextP
                    return Offset(0f, consumedY)
                }

                // Ignore fling momentum when scrolling back UP so returning to top lands cleanly on the compact TopBar.
                if (!isUserInput) {
                    return Offset.Zero
                }

                // Scrolling UP (finger moving DOWN, available.y > 0) at top of feed: mirror 1f -> 0f
                val atFeedTop = isAtTop()
                if (available.y > 0f && atFeedTop) {
                    if (progress > 0f) {
                        val deltaP = (available.y * dragResistance) / morphDistancePx.coerceAtLeast(1f)
                        val nextP = (progress - deltaP).coerceIn(0f, 1f)
                        val consumedY = ((progress - nextP) * morphDistancePx / dragResistance)
                        progress = nextP
                        // Absorb excess on THIS swipe so opening from TopBar never triggers pull-to-refresh
                        return if (startedFromCollapsed && nextP <= 0.001f) {
                            Offset(0f, available.y)
                        } else {
                            Offset(0f, consumedY)
                        }
                    } else if (startedFromCollapsed) {
                        return Offset(0f, available.y)
                    }
                }

                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (!enabled) return Velocity.Zero
                val p = progress
                // Allow fling momentum to carry through into content only on a longer swipe
                // or a brisk downward fling; short/gentle flicks compact cleanly at the top.
                val carriesIntoContent =
                    p < 0.999f &&
                        (
                            available.y < -contentFlingVelocityThreshold ||
                                (p >= extendedSwipeProgressThreshold && available.y < -extendedSwipeFlingVelocityThreshold)
                        )
                if (carriesIntoContent) {
                    settleJob?.cancel()
                    flingTarget = 1f
                    gestureActive = false
                    startedFromCollapsed = false
                    return Velocity.Zero
                }
                if (p in 0.001f..0.999f) {
                    settleIfNeeded(available.y)
                    return Velocity(0f, available.y)
                }
                resetGesture()
                return Velocity.Zero
            }

            override suspend fun onPostFling(
                consumed: Velocity,
                available: Velocity,
            ): Velocity {
                val pendingTarget = flingTarget
                flingTarget = null
                if (enabled && progress in 0.001f..0.999f && settleJob?.isActive != true) {
                    if (pendingTarget != null) {
                        animateTo(pendingTarget, 0f)
                    } else {
                        settleIfNeeded(0f)
                    }
                }
                resetGesture()
                return Velocity.Zero
            }
        }
}

/** Plain holder persisted via [Saver] only on saveInstanceState — zero per-frame snapshotFlow churn. */
private class SavedProgressHolder(
    var initial: Float,
) {
    var provider: (() -> Float)? = null

    fun current(): Float = provider?.invoke() ?: initial
}

private val SavedProgressHolderSaver: Saver<SavedProgressHolder, Float> =
    Saver(
        save = { it.current() },
        restore = { SavedProgressHolder(it) },
    )

@Composable
fun rememberVibraCollapsibleHeaderState(
    listState: LazyListState,
    morphDistance: Dp,
    enabled: Boolean = true,
): VibraCollapsibleHeaderState {
    val density = LocalDensity.current
    val morphDistancePx = with(density) { morphDistance.toPx() }
    val scope = rememberCoroutineScope()
    val savedProgress =
        rememberSaveable(saver = SavedProgressHolderSaver) {
            SavedProgressHolder(
                if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) 1f else 0f,
            )
        }
    val state =
        remember(listState, morphDistancePx, scope) {
            VibraCollapsibleHeaderState(
                initialProgress = savedProgress.current(),
                isAtTop = { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 },
                scrollToTop = { listState.animateScrollToItem(0, 0) },
                morphDistancePx = morphDistancePx,
                scope = scope,
                isScrollInProgress = { listState.isScrollInProgress },
            )
        }
    savedProgress.provider = { state.progress }
    state.enabled = enabled
    state.reducedMotion = rememberReducedMotion()

    LaunchedEffect(listState, state) {
        snapshotFlow { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0 }
            .distinctUntilChanged()
            .collect { scrolled ->
                if (scrolled && state.progress < 1f) {
                    state.progress = 1f
                }
            }
    }

    androidx.compose.runtime.DisposableEffect(state) {
        onDispose {
            state.settleJob?.cancel()
            state.resetGesture()
        }
    }

    LaunchedEffect(listState, state) {
        snapshotFlow { listState.isScrollInProgress }.collect { inProgress ->
            if (!inProgress && state.enabled && state.progress in 0.001f..0.999f && state.settleJob?.isActive != true) {
                val pendingTarget = state.flingTarget
                state.flingTarget = null
                if (pendingTarget != null) {
                    state.animateTo(pendingTarget, 0f)
                } else {
                    state.settleIfNeeded(0f)
                }
            }
        }
    }

    return state
}

@Composable
fun rememberVibraCollapsibleHeaderState(
    gridState: LazyGridState,
    morphDistance: Dp,
    enabled: Boolean = true,
): VibraCollapsibleHeaderState {
    val density = LocalDensity.current
    val morphDistancePx = with(density) { morphDistance.toPx() }
    val scope = rememberCoroutineScope()
    val savedProgress =
        rememberSaveable(saver = SavedProgressHolderSaver) {
            SavedProgressHolder(
                if (gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0) 1f else 0f,
            )
        }
    val state =
        remember(gridState, morphDistancePx, scope) {
            VibraCollapsibleHeaderState(
                initialProgress = savedProgress.current(),
                isAtTop = { gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset == 0 },
                scrollToTop = { gridState.animateScrollToItem(0, 0) },
                morphDistancePx = morphDistancePx,
                scope = scope,
                isScrollInProgress = { gridState.isScrollInProgress },
            )
        }
    savedProgress.provider = { state.progress }
    state.enabled = enabled
    state.reducedMotion = rememberReducedMotion()

    LaunchedEffect(gridState, state) {
        snapshotFlow { gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0 }
            .distinctUntilChanged()
            .collect { scrolled ->
                if (scrolled && state.progress < 1f) {
                    state.progress = 1f
                }
            }
    }

    androidx.compose.runtime.DisposableEffect(state) {
        onDispose {
            state.settleJob?.cancel()
            state.resetGesture()
        }
    }

    LaunchedEffect(gridState, state) {
        snapshotFlow { gridState.isScrollInProgress }.collect { inProgress ->
            if (!inProgress && state.enabled && state.progress in 0.001f..0.999f && state.settleJob?.isActive != true) {
                val pendingTarget = state.flingTarget
                state.flingTarget = null
                if (pendingTarget != null) {
                    state.animateTo(pendingTarget, 0f)
                } else {
                    state.settleIfNeeded(0f)
                }
            }
        }
    }

    return state
}

@Composable
fun rememberVibraCollapsibleHeaderState(
    scrollState: ScrollState,
    morphDistance: Dp,
    enabled: Boolean = true,
): VibraCollapsibleHeaderState {
    val density = LocalDensity.current
    val morphDistancePx = with(density) { morphDistance.toPx() }
    val scope = rememberCoroutineScope()
    val savedProgress =
        rememberSaveable(saver = SavedProgressHolderSaver) {
            SavedProgressHolder(if (scrollState.value > 0) 1f else 0f)
        }
    val state =
        remember(scrollState, morphDistancePx, scope) {
            VibraCollapsibleHeaderState(
                initialProgress = savedProgress.current(),
                isAtTop = { scrollState.value == 0 },
                scrollToTop = { scrollState.animateScrollTo(0) },
                morphDistancePx = morphDistancePx,
                scope = scope,
                isScrollInProgress = { scrollState.isScrollInProgress },
            )
        }
    savedProgress.provider = { state.progress }
    state.enabled = enabled
    state.reducedMotion = rememberReducedMotion()

    LaunchedEffect(scrollState, state) {
        snapshotFlow { scrollState.value > 0 }
            .distinctUntilChanged()
            .collect { scrolled ->
                if (scrolled && state.progress < 1f) {
                    state.progress = 1f
                }
            }
    }

    androidx.compose.runtime.DisposableEffect(state) {
        onDispose {
            state.settleJob?.cancel()
            state.resetGesture()
        }
    }

    LaunchedEffect(scrollState, state) {
        snapshotFlow { scrollState.isScrollInProgress }.collect { inProgress ->
            if (!inProgress && state.enabled && state.progress in 0.001f..0.999f && state.settleJob?.isActive != true) {
                val pendingTarget = state.flingTarget
                state.flingTarget = null
                if (pendingTarget != null) {
                    state.animateTo(pendingTarget, 0f)
                } else {
                    state.settleIfNeeded(0f)
                }
            }
        }
    }

    return state
}

/** Pointer-up safety net ensuring [state] never rests halfway if fingers lift without an active scroll/fling. */
fun Modifier.vibraCollapsibleHeaderPointerWatcher(state: VibraCollapsibleHeaderState): Modifier =
    this.pointerInput(state) {
        awaitPointerEventScope {
            var wasPressed = false
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Final)
                val anyPressed = event.changes.any { it.pressed }
                if (wasPressed && !anyPressed && !state.isScrollInProgress()) {
                    if (state.enabled && state.progress in 0.001f..0.999f && state.settleJob?.isActive != true) {
                        state.settleIfNeeded(0f)
                    } else {
                        state.resetGesture()
                    }
                }
                wasPressed = anyPressed
            }
        }
    }

/** Zero-recomposition top spacer shrinking smoothly from `(compactHeight + morphDistance)` to `compactHeight`. */
fun Modifier.vibraCollapsibleHeaderSpacer(
    state: VibraCollapsibleHeaderState,
    compactHeight: Dp,
    morphDistance: Dp,
): Modifier =
    this.layout { measurable, constraints ->
        val h =
            (compactHeight.toPx() + (1f - state.progress) * morphDistance.toPx())
                .roundToInt()
                .coerceAtLeast(0)
        val placeable = measurable.measure(constraints.copy(minHeight = h, maxHeight = h))
        layout(placeable.width, h) { placeable.place(0, 0) }
    }
