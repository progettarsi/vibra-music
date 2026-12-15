/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.shell.VibraHomeAnchors
import app.vibra.ui.theme.VibraTheme
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Reason why [VibraBrandLoaderController] activated the glass/mesh overlay. */
enum class BrandLoaderReason {
    /** Signature cold-start entrance choreography (Opzione B). */
    COLD_START,

    /** User finished Onboarding while Home has not yet published its first useful content. */
    ONBOARDING_EXIT,
}

/** Deterministic lifecycle phases of [VibraBrandLoaderController]. */
sealed interface BrandLoaderPhase {
    /** Not visible; zero composables, zero blur capture, zero overhead. */
    data object Hidden : BrandLoaderPhase

    /** Overlay visible (Noir mesh/blur + central 65% white frosted VIBRA logo with background blur). */
    data class Showing(val reason: BrandLoaderReason) : BrandLoaderPhase

    /** Content settled; briefly awaiting top Home logo anchor before starting [FlyingLogo]. */
    data class AwaitingLogoTarget(val reason: BrandLoaderReason) : BrandLoaderPhase

    /** Central logo flying & scaling onto the measured top Home VIBRA logo while mesh dissolves. */
    data class FlyingLogo(val targetBounds: Rect) : BrandLoaderPhase

    /** Crisp fade-out dismissal (ReducedMotion or target anchor unavailable). */
    data object DismissingFade : BrandLoaderPhase
}

/** Pure JVM-testable rendering policy resolving binary [VibraRenderMode] + [reducedMotion]. */
data class VibraBrandLoaderRenderPolicy(
    val usesLiveBlur: Boolean,
    val usesMeshAnimation: Boolean,
    val usesLogoFlight: Boolean,
)

object VibraBrandLoaderDefaults {
    /**
     * Signature cold-start visual hold (`~300 ms`): absorbs the brief `140 ms` Android 12+ splash
     * cross-dissolve and leaves a crisp, readable beat of the B/W Noir mesh + blurred Home
     * (`modalBackdropBlur`) before launching the logo flight onto Home's top logo even on warm
     * cache hits.
     */
    const val COLD_START_MIN_HOLD_MS: Long = 300L

    /** Hard upper bound guaranteeing the loader can never remain stuck on network stalls. */
    const val MAX_SAFETY_TIMEOUT_MS: Long = 4_500L

    /** Bounded wait for the Home header logo anchor before falling back to fade dismissal. */
    const val LOGO_ANCHOR_WAIT_MS: Long = 600L

    fun resolveRenderPolicy(
        renderMode: VibraRenderMode,
        reducedMotion: Boolean,
    ): VibraBrandLoaderRenderPolicy =
        VibraBrandLoaderRenderPolicy(
            usesLiveBlur = renderMode == VibraRenderMode.FULL && !reducedMotion,
            usesMeshAnimation = renderMode == VibraRenderMode.FULL && !reducedMotion,
            usesLogoFlight = !reducedMotion,
        )
}

/**
 * Reusable, JVM-testable state machine governing [VibraBrandLoaderOverlay] (Opzione B — Signature
 * Cold-Start Flight).
 *
 * - On cold start (when `!reducedMotion`), ALWAYS shows the centered translucent white (65%)
 *   VIBRA logo with live background blur over subtle Noir mesh + blurred Home for at least
 *   [coldStartMinHoldMs] (`300 ms`), then flies & scales smoothly (`~400 ms`, pure `graphicsLayer`)
 *   onto Home's top `VibraLogoMark`.
 * - If Home is still loading (cache 0 / slow network / onboarding exit), holds the soft mesh loop
 *   until Home publishes content (bounded by [safetyTimeoutMs] = `4.5 s`), then executes the exact
 *   same flight onto Home's top logo.
 * - In `ReducedMotion`, bypasses immediately (`Hidden`, zero loop, zero flight).
 * - Suppresses Home's underlying `VibraLogoMark` (`alpha = 0f` in `graphicsLayer`) while visible
 *   or flying and restores it atomically at landing for a 1:1 handoff with zero double logo.
 */
@Stable
class VibraBrandLoaderController(
    private val scope: CoroutineScope,
    private val coldStartMinHoldMs: Long = VibraBrandLoaderDefaults.COLD_START_MIN_HOLD_MS,
    private val safetyTimeoutMs: Long = VibraBrandLoaderDefaults.MAX_SAFETY_TIMEOUT_MS,
    private val logoAnchorWaitMs: Long = VibraBrandLoaderDefaults.LOGO_ANCHOR_WAIT_MS,
) {
    private val _phase = MutableStateFlow<BrandLoaderPhase>(BrandLoaderPhase.Hidden)
    val phase: StateFlow<BrandLoaderPhase> = _phase.asStateFlow()

    var currentPhase by mutableStateOf<BrandLoaderPhase>(BrandLoaderPhase.Hidden)
        private set

    private var minHoldJob: Job? = null
    private var safetyJob: Job? = null
    private var anchorWaitJob: Job? = null
    private var coldStartHandled = false
    private var homeReady = false
    private var minHoldElapsed = true
    private var reducedMotionEnabled = false
    private var anchorsRef: VibraHomeAnchors? = null

    /** True whenever the overlay is visible and needs the underlying Home captured for FULL blur. */
    val needsBackdropBlur: Boolean
        get() =
            when (currentPhase) {
                is BrandLoaderPhase.Showing,
                is BrandLoaderPhase.AwaitingLogoTarget,
                is BrandLoaderPhase.FlyingLogo,
                BrandLoaderPhase.DismissingFade,
                -> true
                BrandLoaderPhase.Hidden -> false
            }

    /** True once the overlay starts exiting so the shared blur layer freezes (0 ms/frame). */
    val isFlyingOut: Boolean
        get() = currentPhase is BrandLoaderPhase.FlyingLogo || currentPhase is BrandLoaderPhase.DismissingFade

    val isVisible: Boolean
        get() = needsBackdropBlur

    private fun setPhase(next: BrandLoaderPhase) {
        currentPhase = next
        _phase.value = next
        anchorsRef?.setHomeLogoHiddenByLoader(next != BrandLoaderPhase.Hidden)
    }

    fun updateEnvironment(
        reducedMotion: Boolean,
        anchors: VibraHomeAnchors?,
    ) {
        reducedMotionEnabled = reducedMotion
        if (anchorsRef !== anchors) {
            anchorsRef?.setHomeLogoHiddenByLoader(false)
            anchorsRef = anchors
        }
        anchorsRef?.setHomeLogoHiddenByLoader(isVisible)
        if (reducedMotion && isVisible && currentPhase !is BrandLoaderPhase.DismissingFade) {
            cancelTimers()
            setPhase(BrandLoaderPhase.Hidden)
        }
    }

    /**
     * Called once when the app enters the Home shell on cold start (i.e. onboarding already done).
     *
     * Opzione B:
     * - Bypass immediately when [reducedMotionEnabled] is `true`.
     * - Otherwise always show the signature frosted glass logo for at least [coldStartMinHoldMs]
     *   (`200 ms`) while Home settles, then fly seamlessly onto Home's top `VibraLogoMark`.
     */
    fun startColdStartGate(
        homeReadyNow: Boolean,
        reducedMotion: Boolean = reducedMotionEnabled,
    ) {
        if (coldStartHandled) return
        coldStartHandled = true
        reducedMotionEnabled = reducedMotion
        homeReady = homeReadyNow
        if (reducedMotionEnabled) {
            cancelTimers()
            setPhase(BrandLoaderPhase.Hidden)
            return
        }
        enterShowing(BrandLoaderReason.COLD_START, minHoldMs = coldStartMinHoldMs)
    }

    /**
     * Called when exiting Onboarding (`▶ Let's go`). Shows the loader immediately ONLY if Home
     * still has no useful content ready (and `!reducedMotion`); otherwise remains [BrandLoaderPhase.Hidden].
     */
    fun startOnboardingExit(
        homeReadyNow: Boolean,
        reducedMotion: Boolean = reducedMotionEnabled,
    ): Boolean {
        coldStartHandled = true
        reducedMotionEnabled = reducedMotion
        homeReady = homeReadyNow
        if (homeReadyNow || reducedMotionEnabled) {
            cancelTimers()
            setPhase(BrandLoaderPhase.Hidden)
            return false
        }
        enterShowing(BrandLoaderReason.ONBOARDING_EXIT, minHoldMs = coldStartMinHoldMs)
        return true
    }

    /** Notifies the controller whenever Home readiness (`state !is HomeScreenState.Loading`) changes. */
    fun onHomeReadyChanged(ready: Boolean) {
        homeReady = ready
        if (!ready) return
        when (val p = currentPhase) {
            BrandLoaderPhase.Hidden -> Unit
            is BrandLoaderPhase.Showing -> {
                if (minHoldElapsed) {
                    beginRelease(p.reason)
                }
            }
            is BrandLoaderPhase.AwaitingLogoTarget,
            is BrandLoaderPhase.FlyingLogo,
            BrandLoaderPhase.DismissingFade,
            -> Unit
        }
    }

    fun onLogoFlightCompleted() {
        if (currentPhase is BrandLoaderPhase.FlyingLogo) {
            cancelTimers()
            setPhase(BrandLoaderPhase.Hidden)
        }
    }

    fun onFadeDismissCompleted() {
        if (currentPhase == BrandLoaderPhase.DismissingFade) {
            cancelTimers()
            setPhase(BrandLoaderPhase.Hidden)
        }
    }

    /**
     * Safety-net dismissal called when [VibraBrandLoaderOverlay] leaves composition unexpectedly
     * (e.g., shell unmount or onboarding reset mid-flight) so Home's underlying logo can never
     * remain trapped invisible (`alpha = 0f`) and timers are always cancelled.
     */
    fun forceHide() {
        cancelTimers()
        if (currentPhase != BrandLoaderPhase.Hidden) {
            setPhase(BrandLoaderPhase.Hidden)
        } else {
            anchorsRef?.setHomeLogoHiddenByLoader(false)
        }
    }

    private fun enterShowing(
        reason: BrandLoaderReason,
        minHoldMs: Long,
    ) {
        cancelTimers()
        minHoldElapsed = minHoldMs <= 0L
        setPhase(BrandLoaderPhase.Showing(reason))
        if (minHoldMs > 0L) {
            minHoldJob =
                scope.launch {
                    delay(minHoldMs)
                    minHoldElapsed = true
                    val p = currentPhase
                    if (homeReady && p is BrandLoaderPhase.Showing) {
                        beginRelease(p.reason)
                    }
                }
        }
        safetyJob =
            scope.launch {
                delay(safetyTimeoutMs)
                val p = currentPhase
                if (p is BrandLoaderPhase.Showing) {
                    beginRelease(p.reason)
                }
            }
    }

    private fun beginRelease(reason: BrandLoaderReason) {
        minHoldJob?.cancel()
        minHoldJob = null
        safetyJob?.cancel()
        safetyJob = null
        if (reducedMotionEnabled) {
            setPhase(BrandLoaderPhase.DismissingFade)
            return
        }
        val immediateBounds = anchorsRef?.homeLogoBounds?.takeUnless { it.isEmpty }
        if (immediateBounds != null) {
            setPhase(BrandLoaderPhase.FlyingLogo(immediateBounds))
            return
        }
        val anchors = anchorsRef
        if (anchors == null) {
            setPhase(BrandLoaderPhase.DismissingFade)
            return
        }
        setPhase(BrandLoaderPhase.AwaitingLogoTarget(reason))
        anchorWaitJob?.cancel()
        anchorWaitJob =
            scope.launch {
                val measured = anchors.awaitHomeLogo(timeoutMs = logoAnchorWaitMs)
                if (currentPhase !is BrandLoaderPhase.AwaitingLogoTarget) return@launch
                if (measured != null && !measured.isEmpty && !reducedMotionEnabled) {
                    setPhase(BrandLoaderPhase.FlyingLogo(measured))
                } else {
                    setPhase(BrandLoaderPhase.DismissingFade)
                }
            }
    }

    private fun cancelTimers() {
        minHoldJob?.cancel()
        minHoldJob = null
        safetyJob?.cancel()
        safetyJob = null
        anchorWaitJob?.cancel()
        anchorWaitJob = null
    }
}

/**
 * General-purpose Noir glass/mesh loading overlay with central translucent white (65%) VIBRA logo
 * with live background blur and closing logo flight into the Home header's `VibraLogoMark`.
 *
 * - `VibraRenderMode.FULL` (API 31+): samples the shared root [VibraSharedBlurLayer] (`0` extra
 *   FBOs, frozen during exit flight) + slow monochrome/neutral drifting mesh blobs cached in
 *   `drawWithCache`, captured at 30 Hz into a lifecycle-scoped [VibraSharedBlurLayer] so the
 *   central 65% white wave refracts live background blur over the mesh + blurred Home.
 * - `VibraRenderMode.LITE`: **zero live blur, zero RenderEffect, zero AGSL**, static scrim + static
 *   monochrome mesh + clean flat 65% white logo + pure `graphicsLayer` logo flight.
 * - `ReducedMotion`: bypassed immediately (`Hidden`, zero loop, zero flight).
 */
@Composable
fun VibraBrandLoaderOverlay(
    controller: VibraBrandLoaderController,
    modifier: Modifier = Modifier,
) {
    val phase = controller.currentPhase
    if (phase is BrandLoaderPhase.Hidden) return

    DisposableEffect(controller) {
        onDispose {
            if (controller.isVisible) {
                controller.forceHide()
            }
        }
    }

    val renderMode = rememberVibraRenderMode()
    val reducedMotion = rememberReducedMotion()
    val policy = remember(renderMode, reducedMotion) {
        VibraBrandLoaderDefaults.resolveRenderPolicy(renderMode, reducedMotion)
    }
    val colors = VibraTheme.colors
    val backColor = colors.back
    val sharedBlur = LocalVibraSharedBlur.current
    val density = LocalDensity.current
    val loaderBackdropBlur =
        rememberVibraSharedBlurLayer(
            label = "BrandLoaderLogo",
            region = VibraBlurRegion.Full,
            minCaptureIntervalMs = 32L,
        )

    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var overlayBoundsInRoot by remember { mutableStateOf(Rect.Zero) }
    val flightProgress = remember { Animatable(0f) }
    val fadeOutAlpha = remember { Animatable(1f) }
    val meshClock = remember { mutableFloatStateOf(0f) }
    val flightStartScale =
        remember(phase) {
            if (phase is BrandLoaderPhase.FlyingLogo && policy.usesMeshAnimation) {
                1f + 0.025f * sin(meshClock.floatValue * 1.9f)
            } else {
                1f
            }
        }

    // Slow ambient drift ONLY in FULL + !reducedMotion while loader is waiting (0 wakeups in LITE/ReducedMotion).
    val animateMesh =
        policy.usesMeshAnimation &&
            (phase is BrandLoaderPhase.Showing || phase is BrandLoaderPhase.AwaitingLogoTarget)
    LaunchedEffect(animateMesh) {
        if (!animateMesh) return@LaunchedEffect
        var startNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                if (startNanos == 0L) startNanos = frameNanos
                val elapsedSec = ((frameNanos - startNanos) / 1_000_000_000f)
                meshClock.floatValue = elapsedSec
            }
        }
    }

    LaunchedEffect(phase, reducedMotion) {
        when (phase) {
            is BrandLoaderPhase.FlyingLogo -> {
                flightProgress.snapTo(0f)
                fadeOutAlpha.snapTo(1f)
                if (overlayBoundsInRoot.isEmpty && containerSize == IntSize.Zero) {
                    withTimeoutOrNull(120L) {
                        snapshotFlow { !overlayBoundsInRoot.isEmpty || containerSize != IntSize.Zero }.first { it }
                    }
                }
                flightProgress.animateTo(1f, VibraMotion.brandLoaderFlightSpec(reducedMotion))
                // Atomic 1:1 landing: logo is already solid Accent at exact target bounds & backdrop
                // has dissolved to 0f, so unmounting restores Home's VibraLogoMark on the exact pixel.
                controller.onLogoFlightCompleted()
            }
            BrandLoaderPhase.DismissingFade -> {
                fadeOutAlpha.snapTo(1f)
                fadeOutAlpha.animateTo(0f, VibraMotion.fadeDefaultSpec(reducedMotion))
                controller.onFadeDismissCompleted()
            }
            else -> {
                flightProgress.snapTo(0f)
                fadeOutAlpha.snapTo(1f)
            }
        }
    }

    val blurUnderlayMod =
        if (policy.usesLiveBlur && sharedBlur != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Modifier.vibraSharedBlurSample(
                layer = sharedBlur,
                blurRadius = VibraBlurTokens.OverlayScrimBlur,
                tint = Color.Transparent,
                backgroundColor = backColor,
                fallbackTint = Color.Transparent,
            )
        } else {
            Modifier
        }

    val scrimAlphaBase = if (policy.usesLiveBlur) 0.72f else 0.90f
    val logoRestWidthDp = BrandLoaderLogoRestWidth
    val logoRestHeightDp = BrandLoaderLogoRestHeight
    val logoRestWidthPx = with(density) { logoRestWidthDp.toPx() }
    val logoRestHeightPx = with(density) { logoRestHeightDp.toPx() }

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .zIndex(9f)
                .onSizeChanged { containerSize = it }
                .onGloballyPositioned { coords ->
                    val rect = coords.boundsInRoot()
                    if (!rect.isEmpty && rect != overlayBoundsInRoot) {
                        overlayBoundsInRoot = rect
                    }
                }
                .clearAndSetSemantics {},
    ) {
        // Layer 1: Underlay blur (FULL) or clean dark scrim (LITE) + cached atmospheric Noir mesh.
        // Captured at 30 Hz into loaderBackdropBlur (frozen during exit flight) so the centered
        // 65% white logo applies real hardware background blur over both the blurred Home & mesh.
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val backdropFade =
                            when (phase) {
                                is BrandLoaderPhase.FlyingLogo -> (1f - flightProgress.value * 1.40f).coerceIn(0f, 1f)
                                BrandLoaderPhase.DismissingFade -> fadeOutAlpha.value
                                else -> 1f
                            }
                        alpha = backdropFade
                    },
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .vibraSharedBlurSource(
                            layer = loaderBackdropBlur,
                            enabled = { policy.usesLiveBlur },
                            frozen = { controller.isFlyingOut },
                        ).then(blurUnderlayMod)
                        .background(backColor.copy(alpha = scrimAlphaBase))
                        .drawWithCache {
                            val maxDim = size.maxDimension.coerceAtLeast(1f)
                            val r1 = maxDim * 0.56f
                            val r2 = maxDim * 0.48f
                            val r3 = maxDim * 0.44f
                            val blob1 =
                                Brush.radialGradient(
                                    0.0f to Color(0xFFFFFFFF).copy(alpha = 0.095f),
                                    0.55f to Color(0xFFD0D0DC).copy(alpha = 0.035f),
                                    1.0f to Color.Transparent,
                                    center = Offset.Zero,
                                    radius = r1,
                                )
                            val blob2 =
                                Brush.radialGradient(
                                    0.0f to Color(0xFFC6C8D6).copy(alpha = 0.075f),
                                    0.55f to Color(0xFF8C8E9E).copy(alpha = 0.025f),
                                    1.0f to Color.Transparent,
                                    center = Offset.Zero,
                                    radius = r2,
                                )
                            val blob3 =
                                Brush.radialGradient(
                                    0.0f to Color(0xFFD8D0C8).copy(alpha = 0.065f),
                                    0.55f to Color(0xFF989088).copy(alpha = 0.02f),
                                    1.0f to Color.Transparent,
                                    center = Offset.Zero,
                                    radius = r3,
                                )
                            onDrawBehind {
                                val t = if (policy.usesMeshAnimation) meshClock.floatValue else 0f
                                val w = size.width
                                val h = size.height
                                val c1x = w * (0.28f + 0.09f * sin(t * 0.55f))
                                val c1y = h * (0.30f + 0.07f * cos(t * 0.42f))
                                val c2x = w * (0.74f + 0.08f * cos(t * 0.48f + 1.4f))
                                val c2y = h * (0.52f + 0.09f * sin(t * 0.37f + 0.8f))
                                val c3x = w * (0.46f + 0.07f * sin(t * 0.33f + 2.6f))
                                val c3y = h * (0.76f + 0.06f * cos(t * 0.44f + 1.9f))

                                translate(c1x, c1y) { drawCircle(brush = blob1, radius = r1, center = Offset.Zero) }
                                translate(c2x, c2y) { drawCircle(brush = blob2, radius = r2, center = Offset.Zero) }
                                translate(c3x, c3y) { drawCircle(brush = blob3, radius = r3, center = Offset.Zero) }
                            }
                        },
            )
        }

        // Layer 2: Central 65% white frosted VIBRA logo with live background blur flying onto Home's VibraLogoMark
        val solidBlendProvider: () -> Float =
            when (phase) {
                is BrandLoaderPhase.FlyingLogo -> { { (flightProgress.value / 0.85f).coerceIn(0f, 1f) } }
                else -> { { 0f } }
            }
        val activeLogoBlur =
            if (policy.usesLiveBlur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                loaderBackdropBlur
            } else {
                null
            }

        Box(
            modifier =
                Modifier
                    .align(Alignment.Center)
                    .graphicsLayer {
                        transformOrigin = TransformOrigin.Center
                        when (phase) {
                            is BrandLoaderPhase.FlyingLogo -> {
                                val t = flightProgress.value.coerceIn(0f, 1f)
                                val originCenterX =
                                    if (!overlayBoundsInRoot.isEmpty) overlayBoundsInRoot.center.x else containerSize.width * 0.5f
                                val originCenterY =
                                    if (!overlayBoundsInRoot.isEmpty) overlayBoundsInRoot.center.y else containerSize.height * 0.5f
                                val target = phase.targetBounds
                                val dx = target.center.x - originCenterX
                                val dy = target.center.y - originCenterY
                                val endScaleX = (target.width / logoRestWidthPx.coerceAtLeast(1f)).coerceIn(0.25f, 2f)
                                val endScaleY = (target.height / logoRestHeightPx.coerceAtLeast(1f)).coerceIn(0.25f, 2f)
                                translationX = lerp(0f, dx, t)
                                translationY = lerp(0f, dy, t)
                                scaleX = lerp(flightStartScale, endScaleX, t)
                                scaleY = lerp(flightStartScale, endScaleY, t)
                                alpha = 1f
                            }
                            BrandLoaderPhase.DismissingFade -> {
                                alpha = fadeOutAlpha.value
                            }
                            else -> {
                                val breath = if (animateMesh) 1f + 0.025f * sin(meshClock.floatValue * 1.9f) else 1f
                                scaleX = breath
                                scaleY = breath
                                alpha = 1f
                            }
                        }
                    },
        ) {
            VibraGlassLogoMark(
                width = logoRestWidthDp,
                height = logoRestHeightDp,
                solidBlend = solidBlendProvider,
                sharedBlur = activeLogoBlur,
                solidTargetAlpha = 0.94f,
            )
        }
    }
}

internal val BrandLoaderLogoRestWidth: Dp = 112.dp
internal val BrandLoaderLogoRestHeight: Dp = (112f / VibraLogoGeometry.AspectRatio).dp

/**
 * Brand rule for the boot/loading/onboarding-intro VIBRA logo: translucent white in the 60–70%
 * range (`65%`, matching `#A6FFFFFF` in `drawable/splash_vibra_mark.xml`) over background blur.
 */
internal const val BrandLogoFrostedWhiteAlpha: Float = 0.65f

/**
 * Fixed-hero wave [Shape] matching [VibraLogoGeometry] 1:1.
 * Used exclusively by centered launch/onboarding hero logos (never inside scrolling lists).
 */
internal object VibraLogoWaveShape : Shape {
    private val basePath by lazy { VibraLogoGeometry.createPath() }

    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline = Outline.Generic(with(VibraLogoGeometry) { basePath.scaledTo(size) })
}

/**
 * Static Noir canvas + centered translucent white (65%) VIBRA logo matching
 * `drawable/splash_vibra_mark` and [VibraBrandLoaderOverlay] 1:1. Rendered only while the initial
 * onboarding flag loads from DataStore (API < 31 or PreDraw timeout fallback) so there is never a
 * blank flash before the unified opening animation.
 */
@Composable
fun VibraBrandLaunchPlaceholder(modifier: Modifier = Modifier) {
    val backColor = VibraTheme.colors.back
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(backColor)
                .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        VibraGlassLogoMark(
            width = BrandLoaderLogoRestWidth,
            height = BrandLoaderLogoRestHeight,
            solidBlend = { 0f },
        )
    }
}

/**
 * Official translucent white frosted rendering of the VIBRA wave [VibraLogoGeometry.createPath]:
 * uniform white at [restWhiteAlpha] (`65%`, within the 60–70% brand rule) over a live hardware
 * background blur clipped strictly to [VibraLogoWaveShape] (API 31+ `FULL` mode).
 *
 * Clean, modern flat glass with zero bevels, zero specular gradients, zero drop shadows, and zero
 * per-frame allocations; smoothly cross-blends to solid white ([solidTargetAlpha]) during flight
 * onto Home's or Welcome's `VibraLogoMark`.
 */
@Composable
internal fun VibraGlassLogoMark(
    width: Dp,
    height: Dp,
    solidBlend: () -> Float,
    modifier: Modifier = Modifier,
    sharedBlur: VibraSharedBlurLayer? = null,
    blurAlpha: () -> Float = { (1f - solidBlend().coerceIn(0f, 1f) / 0.72f).coerceIn(0f, 1f) },
    blurRadius: Dp = VibraBlurTokens.SurfaceBlur,
    restWhiteAlpha: Float = BrandLogoFrostedWhiteAlpha,
    solidTargetAlpha: Float = 0.94f,
) {
    val colors = VibraTheme.colors
    val basePath = remember { VibraLogoGeometry.createPath() }

    Box(modifier = modifier.size(width, height)) {
        if (sharedBlur != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            alpha = blurAlpha().coerceIn(0f, 1f)
                        }.clip(VibraLogoWaveShape)
                        .vibraSharedBlurSample(
                            layer = sharedBlur,
                            blurRadius = blurRadius,
                            tint = Color.Transparent,
                            backgroundColor = colors.back,
                            fallbackTint = Color.Transparent,
                        ),
            )
        }

        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val scaledPath = with(VibraLogoGeometry) { basePath.scaledTo(size) }
                        onDrawBehind {
                            val blend = solidBlend().coerceIn(0f, 1f)
                            val whiteAlpha = lerp(restWhiteAlpha, solidTargetAlpha, blend)
                            drawPath(scaledPath, color = colors.accent.copy(alpha = whiteAlpha))
                        }
                    },
        )
    }
}
