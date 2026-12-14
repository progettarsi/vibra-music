/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3Api::class)

package app.vibra.ui.components

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.VibraHeroZoom
import kotlin.math.exp
import kotlin.math.ln
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.vibra.ui.motion.rememberReducedMotion

/**
 * Pull-to-refresh where the VIBRA wave itself is the indicator (no stock spinner).
 *
 *  - Pulling lowers the content (iOS-style) against a growing resistance: it follows the
 *    finger closely at first and ever less after, like a rubber band, never stopping dead.
 *    The logo stays where it is and its fill *drains away* to the right, behind a soft
 *    edge, in proportion to the pull; a haptic marks the point of no return.
 *  - Release: the content leaves the finger on a bouncy spring that keeps the finger's
 *    speed, into the refreshing position (a small dip below it) or, short of the
 *    threshold, back home (a small rise above it). While refreshing the liquid gradient of
 *    the splash surges into the wave and keeps moving. A refresh is
 *    shown for at least [MinLiquidMs], so the phases never cut each other short.
 *  - Done: the wave flashes white and slowly returns to its plain colour while the content
 *    springs home overshooting a touch upwards, and a haptic says it is finished.
 *
 * [content] receives the modifier that applies the downward travel (put it on the root of
 * the content that moves, not around the logo) and the [RefreshLogoState] to hand to
 * [VibraLogoMark].
 */
@Composable
fun VibraPullToRefresh(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.(contentModifier: Modifier, logo: RefreshLogoState) -> Unit,
) {
    val state = rememberPullToRefreshState()
    val haptics = rememberVibraHaptics()
    val animationsDisabled = rememberReducedMotion()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    // The refresh as shown: a refresh that ends very quickly is held until the liquid has had
    // time to surge in and move, so the three phases always play out in full.
    var shown by remember { mutableStateOf(isRefreshing) }
    var shownSince by remember { mutableLongStateOf(0L) }
    var pendingRefresh by remember { mutableStateOf(false) }
    LaunchedEffect(isRefreshing, pendingRefresh) {
        if (isRefreshing) {
            pendingRefresh = false
            if (!shown) {
                shownSince = SystemClock.uptimeMillis()
                shown = true
            }
        } else if (pendingRefresh) {
            delay(if (animationsDisabled) 150L else PendingRefreshGraceMs)
            pendingRefresh = false
        } else if (shown) {
            val held = SystemClock.uptimeMillis() - shownSince
            if (!animationsDisabled && held < MinLiquidMs) delay(MinLiquidMs - held)
            shown = false
        }
    }
    val refreshing by rememberUpdatedState(shown)
    val awaitingRefresh by rememberUpdatedState(pendingRefresh)

    // Liquid fill eases in without overshooting and fades under the flash at the end.
    // Flash: the wave glows white on completion,
    // then slowly returns to its plain colour.
    val liquid = remember { Animatable(0f) }
    // Keep the entrance legible at reduced system scales while still snapping at scale zero.
    val liquidEntrance = Liquid.container<Float>(minimumDurationScale = 1f)
    var liquidReady by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.Default) { LiquidLogo.prepare() }
        liquidReady = true
    }
    val flash = remember { Animatable(0f) }
    var liquidClockMs by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(shown, liquidReady, animationsDisabled) {
        if (shown && liquidReady) {
            flash.snapTo(0f)
            if (animationsDisabled) {
                liquid.snapTo(1f)
            } else {
                liquid.animateTo(1f, liquidEntrance)
            }
        } else if (!shown && liquid.value > 0f) {
            if (animationsDisabled) {
                liquid.snapTo(0f)
                return@LaunchedEffect
            }
            flash.animateTo(1f, tween(FlashInMs, easing = FastOutSlowInEasing))
            launch { liquid.animateTo(0f, tween(LiquidOutMs, easing = FastOutSlowInEasing)) }
            flash.animateTo(0f, tween(FlashOutMs, easing = FastOutSlowInEasing))
        }
    }
    // The liquid's own clock, ticking only while it is visible (read in draw only).
    LaunchedEffect(shown, animationsDisabled) {
        if (animationsDisabled) return@LaunchedEffect
        if (shown) {
            val start = withFrameNanos { it } - (liquidClockMs * 1_000_000f).toLong()
            while (true) withFrameNanos { liquidClockMs = (it - start) / 1_000_000f }
        } else {
            val start = withFrameNanos { it } - (liquidClockMs * 1_000_000f).toLong()
            while (liquid.value > 0f || liquid.isRunning) withFrameNanos { liquidClockMs = (it - start) / 1_000_000f }
        }
    }

    // How far the content is lowered (0 = home, 1 = refreshing position). It follows the
    // finger while pulling and runs its own bouncy springs on release and on completion
    // (the stock indicator's motion is a plain, non-elastic one).
    val travel = remember { Animatable(0f) }
    val settleSpring: AnimationSpec<Float> =
        if (animationsDisabled) snap() else spring(dampingRatio = SettleDamping, stiffness = Spring.StiffnessMediumLow)
    val returnSpring: AnimationSpec<Float> =
        if (animationsDisabled) snap() else spring(dampingRatio = ReturnDamping, stiffness = Spring.StiffnessMediumLow)
    var following by remember { mutableStateOf(true) }
    // Keep the drained logo steady while the stock refresh state settles after release.
    var holdDrain by remember { mutableStateOf(false) }
    // The spring a release started; a new pull takes the content back from it.
    var settling by remember { mutableStateOf<Job?>(null) }
    LaunchedEffect(shown) {
        if (shown) {
            settling?.cancel()
            holdDrain = false
            following = false
            // Interrupts a release spring heading here, keeping its speed.
            travel.animateTo(1f, settleSpring)
        } else if (!following) {
            settling?.cancel()
            haptics.confirm()
            travel.animateTo(0f, returnSpring)
            // The stock state is still easing back on its own; take over the finger again
            // only once it is home, so the content never jumps to its leftover distance.
            snapshotFlow { state.distanceFraction }.first { it <= 0.001f }
            following = true
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.distanceFraction }.collect { fraction ->
            if (following) travel.snapTo(rubberBand(fraction))
        }
    }
    // The finger lifted while the content was pulled: it leaves the finger at the finger's
    // speed (scaled like the pull), into the refreshing position or back home.
    val release: (Float) -> Unit = { fingerVelocityY ->
        if (following && !refreshing && !awaitingRefresh && travel.value > 0.001f) {
            val fraction = state.distanceFraction
            val armed = fraction > 1f
            holdDrain = armed
            val pullPerPx = StockDragMultiplier / with(density) { PullToRefreshDefaults.PositionalThreshold.toPx() }
            val rawSpeed = (fingerVelocityY * pullPerPx * rubberBandSlope(fraction)).coerceIn(-MaxReleaseSpeed, MaxReleaseSpeed)
            val speed = if (armed) rawSpeed.coerceAtLeast(0f) else rawSpeed
            following = false
            settling =
                scope.launch {
                    if (armed) {
                        travel.animateTo(1f, settleSpring, initialVelocity = speed)
                        if (!refreshing && !awaitingRefresh) {
                            delay(ArmedGraceMs)
                        }
                        if (!refreshing && !awaitingRefresh) {
                            holdDrain = false
                            travel.animateTo(0f, returnSpring)
                            snapshotFlow { state.distanceFraction }.first { it <= 0.001f }
                            following = true
                        }
                    } else {
                        travel.animateTo(0f, returnSpring, initialVelocity = speed)
                        snapshotFlow { state.distanceFraction }.first { it <= 0.001f }
                        following = true
                    }
                }
        }
    }
    val latestRelease by rememberUpdatedState(release)
    val pullProvider = remember(travel) { { travel.value.coerceIn(0f, VibraHeroZoom.MaxPull) } }
    val latestRefreshing = rememberUpdatedState(refreshing)
    val drainProvider =
        remember(travel, flash) {
            {
                when {
                    latestRefreshing.value || holdDrain -> 1f
                    // Under the flash the wave is already full again, while the stock state
                    // eases back on its own; a new pull takes over once the finger is followed.
                    !following && (flash.value > 0f || flash.isRunning) -> 0f
                    else -> travel.value.coerceIn(0f, 1f)
                }
            }
        }
    val liquidProvider = remember(liquid) { { liquid.value } }
    val liquidClockProvider = remember { { liquidClockMs } }
    val flashProvider = remember(flash) { { flash.value } }
    val logo =
        remember(shown, pullProvider, drainProvider, liquidProvider, liquidClockProvider, flashProvider) {
            RefreshLogoState(
                isRefreshing = shown,
                pull = pullProvider,
                drain = drainProvider,
                liquid = liquidProvider,
                liquidClockMs = liquidClockProvider,
                flash = flashProvider,
            )
        }

    PullToRefreshBox(
        isRefreshing = shown,
        onRefresh = {
            haptics.threshold()
            settling?.cancel()
            holdDrain = false
            following = false
            pendingRefresh = true
            shownSince = SystemClock.uptimeMillis()
            shown = true
            onRefresh()
        },
        state = state,
        modifier =
            modifier
                .fillMaxSize()
                // Watches the finger without taking it (the stock modifier and the list keep
                // handling the gesture): a new pull takes the content back from a release
                // spring, and a lift starts one at once (the stock release only ends after
                // its own easing).
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
                        val tracker = VelocityTracker()
                        tracker.addPosition(down.uptimeMillis, down.position)
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Final)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            tracker.addPosition(change.uptimeMillis, change.position)
                            if (!change.pressed) break
                            if (change.positionChange().y != 0f && settling?.isActive == true && !refreshing && !awaitingRefresh) {
                                settling?.cancel()
                                holdDrain = false
                                following = true
                            }
                        }
                        latestRelease(tracker.calculateVelocity().y)
                    }
                },
        indicator = {},
    ) {
        content(
            Modifier.graphicsLayer { translationY = travel.value * RefreshTravel.toPx() },
            logo,
        )
    }
}

/**
 * Pull (stock fraction of the refresh threshold) → travel: follows the finger closely at
 * first, then ever less, approaching [MaxPull]; exactly the refreshing position (1) at the
 * threshold, so releasing there neither jumps nor drops.
 */
internal fun rubberBand(fraction: Float): Float = MaxPull * (1f - exp(-fraction.coerceAtLeast(0f) * PullStretch / MaxPull))

/** Inverse of [rubberBand] so mid-return gesture interruptions resume seamlessly without jumps. */
internal fun inverseRubberBand(travel: Float): Float {
    val clamped = travel.coerceIn(0f, MaxPull * 0.999f)
    if (clamped <= 0f) return 0f
    return -(MaxPull / PullStretch) * ln(1f - clamped / MaxPull)
}

/** How much travel one more unit of pull gives at [fraction] (the rubber band's slope). */
private fun rubberBandSlope(fraction: Float): Float = PullStretch * exp(-fraction.coerceAtLeast(0f) * PullStretch / MaxPull)

/**
 * Zero-recomposition rubber-band top overscroll state for hero detail screens without
 * pull-to-refresh (e.g. Albums, Local/Auto/Cache/Top Playlists, offline Artist).
 *
 * Reuses the exact [rubberBand] resistance and [ReturnDamping] spring of [VibraPullToRefresh]
 * without triggering refresh or haptics. [pull] must be read strictly inside `graphicsLayer {}`
 * or draw-phase lambdas (0 recompositions per frame at 120 Hz).
 */
@Stable
class VibraElasticOverscrollState internal constructor(
    private val thresholdPx: Float,
    private val isHeroExpanded: () -> Boolean,
    private val scope: CoroutineScope,
    internal val isScrollInProgress: () -> Boolean = { false },
) {
    /** Normalized elastic pull in `0f..1.5f` (read inside `graphicsLayer {}` only). */
    var pull: Float by mutableFloatStateOf(0f)
        internal set

    var enabled: Boolean by mutableStateOf(true)
        internal set

    var reducedMotion: Boolean by mutableStateOf(false)
        internal set

    internal var rawPullPx: Float = 0f
    internal var returnJob: Job? = null

    private fun cancelReturnAndSyncRaw() {
        if (returnJob?.isActive == true) {
            returnJob?.cancel()
            returnJob = null
            rawPullPx = inverseRubberBand(pull) * thresholdPx
        }
    }

    fun snapToRest() {
        returnJob?.cancel()
        returnJob = null
        rawPullPx = 0f
        pull = 0f
    }

    fun release(velocityY: Float = 0f) {
        rawPullPx = 0f
        if (pull <= 0.001f) {
            pull = 0f
            return
        }
        returnJob?.cancel()
        if (reducedMotion) {
            pull = 0f
            return
        }
        val startPull = pull
        val pullPerPx = StockDragMultiplier / thresholdPx.coerceAtLeast(1f)
        val initialSpeed =
            (velocityY * pullPerPx * rubberBandSlope(inverseRubberBand(startPull)))
                .coerceIn(-MaxReleaseSpeed, MaxReleaseSpeed)
        returnJob =
            scope.launch {
                val anim = Animatable(startPull)
                anim.animateTo(
                    targetValue = 0f,
                    animationSpec =
                        spring(
                            dampingRatio = ReturnDamping,
                            stiffness = Spring.StiffnessMediumLow,
                        ),
                    initialVelocity = initialSpeed,
                ) {
                    pull = value.coerceIn(0f, VibraHeroZoom.MaxPull)
                }
                pull = 0f
            }
    }

    val nestedScrollConnection: NestedScrollConnection =
        object : NestedScrollConnection {
            override fun onPreScroll(
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (!enabled || reducedMotion || source != NestedScrollSource.UserInput) {
                    return Offset.Zero
                }
                if (available.y < 0f && (rawPullPx > 0f || pull > 0.001f)) {
                    cancelReturnAndSyncRaw()
                    if (rawPullPx <= 0f) return Offset.Zero
                    val consumedRaw = (-available.y * StockDragMultiplier).coerceAtMost(rawPullPx)
                    rawPullPx = (rawPullPx - consumedRaw).coerceAtLeast(0f)
                    pull =
                        if (rawPullPx <= 0.001f) {
                            rawPullPx = 0f
                            0f
                        } else {
                            rubberBand(rawPullPx / thresholdPx).coerceIn(0f, VibraHeroZoom.MaxPull)
                        }
                    return Offset(0f, -(consumedRaw / StockDragMultiplier))
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (!enabled || reducedMotion || source != NestedScrollSource.UserInput) {
                    return Offset.Zero
                }
                if (available.y > 0f && isHeroExpanded()) {
                    cancelReturnAndSyncRaw()
                    rawPullPx += available.y * StockDragMultiplier
                    pull = rubberBand(rawPullPx / thresholdPx).coerceIn(0f, VibraHeroZoom.MaxPull)
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pull > 0.001f || rawPullPx > 0f) {
                    release(available.y)
                    return Velocity(0f, available.y)
                }
                return Velocity.Zero
            }

            override suspend fun onPostFling(
                consumed: Velocity,
                available: Velocity,
            ): Velocity {
                if ((pull > 0.001f || rawPullPx > 0f) && returnJob?.isActive != true) {
                    release(0f)
                }
                return Velocity.Zero
            }
        }
}

@Composable
fun rememberVibraElasticOverscrollState(
    listState: LazyListState,
    isHeroExpanded: () -> Boolean,
    enabled: Boolean = true,
    reducedMotion: Boolean = false,
): VibraElasticOverscrollState {
    val density = LocalDensity.current
    val thresholdPx = with(density) { PullToRefreshDefaults.PositionalThreshold.toPx() }.coerceAtLeast(1f)
    val scope = rememberCoroutineScope()
    val currentHeroExpanded by rememberUpdatedState(isHeroExpanded)
    val state =
        remember(listState, thresholdPx, scope) {
            VibraElasticOverscrollState(
                thresholdPx = thresholdPx,
                isHeroExpanded = {
                    currentHeroExpanded() &&
                        listState.firstVisibleItemIndex == 0 &&
                        listState.firstVisibleItemScrollOffset == 0
                },
                scope = scope,
                isScrollInProgress = { listState.isScrollInProgress },
            )
        }
    state.enabled = enabled
    state.reducedMotion = reducedMotion

    LaunchedEffect(state, enabled, reducedMotion) {
        if (!enabled || reducedMotion) {
            state.snapToRest()
        }
    }

    LaunchedEffect(listState, state) {
        snapshotFlow { listState.isScrollInProgress }.collect { inProgress ->
            if (!inProgress && (state.pull > 0.001f || state.rawPullPx > 0f) && state.returnJob?.isActive != true) {
                state.release(0f)
            }
        }
    }

    androidx.compose.runtime.DisposableEffect(state) {
        onDispose {
            state.snapToRest()
        }
    }

    return state
}

/** Pointer-up safety net ensuring [state] always springs back if a drag ends without a fling. */
fun Modifier.vibraElasticOverscrollPointerWatcher(state: VibraElasticOverscrollState): Modifier =
    this.pointerInput(state) {
        awaitPointerEventScope {
            var wasPressed = false
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Final)
                val anyPressed = event.changes.any { it.pressed }
                if (wasPressed && !anyPressed && !state.isScrollInProgress()) {
                    if ((state.pull > 0.001f || state.rawPullPx > 0f) && state.returnJob?.isActive != true) {
                        state.release(0f)
                    }
                }
                wasPressed = anyPressed
            }
        }
    }

/**
 * Frame-time inputs of the animated logo (read in draw only).
 *
 * @property pull the stock pull, 0..1 of the refresh threshold.
 * @property drain how far the plain fill has drained away (0 full, 1 empty).
 * @property liquid strength of the liquid gradient, 0..1.
 * @property liquidClockMs the liquid's own clock.
 * @property flash white glow on completion, 0..1.
 */
@androidx.compose.runtime.Stable
class RefreshLogoState(
    val isRefreshing: Boolean,
    val pull: () -> Float,
    val drain: () -> Float,
    val liquid: () -> Float,
    val liquidClockMs: () -> Float,
    val flash: () -> Float,
)

/**
 * The VIBRA wave. With a [state] it is the refresh indicator:
 *  1. pulling: the fill drains away to the right behind a soft edge, the logo stays put;
 *  2. refreshing: the liquid gradient of the splash surges in and keeps moving, inside the
 *     wave only;
 *  3. done: the wave flashes white, then slowly returns to its plain colour.
 */
@Composable
fun VibraLogoMark(
    state: RefreshLogoState?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onBackground,
    width: Dp = LogoWidth,
    height: Dp = LogoHeight,
) {
    val logo = remember { logoPath() }
    // On Noir monochrome (primary == White), give the liquid surge a vivid iris-violet hue
    // so the pre-redesign liquid fill stands out crisply inside the white wave mark.
    val schemePrimary = MaterialTheme.colorScheme.primary
    val accent = if (schemePrimary == Color.White) Color(0xFF9E7BFF) else schemePrimary
    val palette = remember(accent) { LiquidLogo.palette(accent) }
    val flashColor = if (color.luminance() > 0.5f) Color.White else accent
    Canvas(modifier = modifier.size(width, height)) {
        if (state == null) {
            drawPath(logo.scaledTo(size), color)
            return@Canvas
        }
        val drain = state.drain()
        val liquid = state.liquid()
        val flash = state.flash()
        val clock = state.liquidClockMs()
        // Everything below is drawn in the logo's own coordinates.
        withTransform({
            scale(size.width / LogoViewportWidth, size.height / LogoViewportHeight, pivot = Offset.Zero)
            translate(-LogoViewportX, -LogoViewportY)
        }) {
            with(LiquidLogo) {
                if (drain <= 0f) {
                    drawPath(logo, color)
                } else {
                    // Faint on the left, full on the right, across a soft edge that moves with the pull.
                    val edge = -DrainSoftness + drain * (1f + 2 * DrainSoftness)
                    val x0 = LogoViewportX + (edge - DrainSoftness) * LogoViewportWidth
                    val x1 = LogoViewportX + (edge + DrainSoftness) * LogoViewportWidth
                    drawPath(
                        logo,
                        Brush.horizontalGradient(
                            0f to color.copy(alpha = DrainedAlpha),
                            1f to color,
                            startX = x0,
                            endX = x1,
                        ),
                    )
                }
                drawLiquidWave(palette, logo, clock, liquid)
                if (flash > 0f) {
                    // A bloom that hugs the wave: wider, fainter strokes of its own outline.
                    for (i in GlowWidths.indices) {
                        drawPath(
                            logo,
                            flashColor,
                            alpha = flash * GlowAlphas[i],
                            style = Stroke(width = GlowWidths[i], cap = StrokeCap.Round, join = StrokeJoin.Round),
                        )
                    }
                    // Light added to the fill rather than paint over it: the liquid's colours
                    // burn towards white and keep a trace of their hue.
                    drawPath(logo, flashColor, alpha = flash * FlashCoreAlpha, blendMode = BlendMode.Plus)
                }
            }
        }
    }
}

/**
 * Single source of truth for the VIBRA wave vector geometry (identical to
 * `res/drawable/ic_vibra_logo.xml`), shared between [VibraLogoMark] and [VibraBrandLoader].
 */
internal object VibraLogoGeometry {
    const val ViewportWidth = 762f
    const val ViewportHeight = 527f
    const val ViewportX = 159f
    const val ViewportY = 276f
    const val AspectRatio = ViewportWidth / ViewportHeight

    fun createPath(): Path = PathParser().parsePathString(LogoPathData).toPath()

    fun Path.scaledTo(size: Size): Path {
        val copy = Path().apply { addPath(this@scaledTo) }
        copy.transform(
            Matrix().apply {
                scale(size.width / ViewportWidth, size.height / ViewportHeight)
                translate(-ViewportX, -ViewportY)
            },
        )
        return copy
    }
}

/** The VIBRA wave outline (same path as res/drawable/ic_vibra_logo.xml), in viewport units. */
private fun logoPath(): Path = VibraLogoGeometry.createPath()

private fun Path.scaledTo(size: Size): Path = with(VibraLogoGeometry) { this@scaledTo.scaledTo(size) }

/** How far the content is lowered while refreshing. */
private val RefreshTravel = 88.dp

/** Damping of the settle (to refreshing) and return (back home) springs. */
private const val SettleDamping = 0.74f
private const val ReturnDamping = 0.78f
private const val PendingRefreshGraceMs = 450L
private const val ArmedGraceMs = 300L

/** What the content approaches on an endless pull (fraction of the refreshing position). */
private const val MaxPull = 1.6f

/** Initial slope of the rubber band, chosen so that the threshold maps to exactly 1. */
private val PullStretch = -MaxPull * ln(1f - 1f / MaxPull)

/** The stock pull-to-refresh counts half of the finger's travel. */
private const val StockDragMultiplier = 0.5f

/** Cap on the speed a release hands to the spring (refreshing positions per second). */
private const val MaxReleaseSpeed = 8f

/** A refresh is shown at least this long, so the liquid always surges in cleanly without feeling sluggish. */
private const val MinLiquidMs = 650L

/** Completion: quick white flash, liquid fading under it, slow return to the plain colour. */
private const val FlashInMs = 220
private const val LiquidOutMs = 520
private const val FlashOutMs = 1_200

/** Half width of the soft edge of the draining fill (fraction of the logo width). */
private const val DrainSoftness = 0.16f

/** What is left of the plain fill once drained. */
private const val DrainedAlpha = 0.18f

/** Bloom around the wave on completion: stroke widths (logo units) and their strengths. */
private val GlowWidths = floatArrayOf(24f, 48f, 76f, 110f, 150f)
private val GlowAlphas = floatArrayOf(0.14f, 0.09f, 0.06f, 0.035f, 0.018f)

/** How much light the flash adds to the wave at its peak. */
private const val FlashCoreAlpha = 0.5f

private val LogoWidth = 51.dp
private val LogoHeight = 35.dp
private const val LogoViewportWidth = 762f
private const val LogoViewportHeight = 527f
private const val LogoViewportX = 159f
private const val LogoViewportY = 276f

private const val LogoPathData =
    "M377.585 365.486C403.957 251.422 577.57 245.957 606.958 358.86C618.098 401.44 629.046 444.077 639.802 486.769" +
        "C640.991 504.577 671.676 513.367 683.677 493.927C688.156 486.677 692.642 479.431 697.134 472.188" +
        "C729.59 411.132 829.096 430.322 837.772 493.363C838.887 502.365 844.87 510.35 854.38 513.962" +
        "C863.104 517.271 873.311 516.213 881.642 509.92C885.03 507.193 888.42 504.468 891.81 501.744" +
        "C895.37 498.886 899.88 497.345 904.481 497.606C909.082 497.867 913.377 499.885 916.449 503.249" +
        "C919.521 506.612 921.144 511.074 920.99 515.682C920.837 520.291 918.896 524.647 915.732 527.937" +
        "C912.716 531.071 909.699 534.204 906.68 537.334C891.233 553.328 866.08 560.902 843.423 555.65" +
        "C818.92 550.689 796.772 530.329 790.035 505.052C783.781 484.901 754.63 486.771 750.71 501.998" +
        "C746.931 509.637 743.145 517.274 739.353 524.906C708.34 595.189 588.478 587.04 567.642 507.807" +
        "C553.794 466.017 540.139 424.169 526.676 382.267C521.847 369.184 511.115 363.472 494.805 364.369" +
        "C478.511 366.194 469.07 374.795 466.741 386.866C451.59 454.091 434.516 521.086 413.64 587.672" +
        "C403.607 619.551 391.848 651.075 377.624 682.032C353.608 738.17 300.701 781.718 245.526 795.103" +
        "C222.52 801.012 200.372 803.314 175.876 801.268C171.571 800.625 167.391 798.802 164.233 795.697" +
        "C161.075 792.594 159.2 788.518 159.015 784.237C158.831 779.956 160.347 775.734 163.227 772.372" +
        "C166.106 769.005 170.115 766.829 174.349 765.818C190.721 760.605 209.021 752.194 223.899 742.615" +
        "C261.021 719.091 280.2 697.814 297.215 657.308C314.795 615.456 325.1 582.095 330.556 560.259" +
        "C349.524 484.344 360.919 430.802 377.585 365.486Z"
