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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.shell.VibraHomeAnchors
import app.vibra.ui.theme.VibraTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Reason why [VibraBrandLoaderController] activated the glass/mesh overlay. */
enum class BrandLoaderReason {
    /** Cold start stayed uncached/loading past [VibraBrandLoaderDefaults.COLD_START_GRACE_MS]. */
    COLD_START,

    /** User finished Onboarding while Home has not yet published its first useful content. */
    ONBOARDING_EXIT,
}

/** Deterministic lifecycle phases of [VibraBrandLoaderController]. */
sealed interface BrandLoaderPhase {
    /** Not visible; zero composables, zero blur capture, zero cold-start overhead. */
    data object Hidden : BrandLoaderPhase

    /**
     * Silent cold-start grace window (`<= 160 ms`). If Home cache/content becomes ready before
     * this window elapses, transitions straight back to [Hidden] without ever showing the loader.
     */
    data object PendingColdStart : BrandLoaderPhase

    /** Overlay visible (glass/mesh + central faux-3D glass VIBRA logo). */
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
    /** Cold-start grace window: instant cache hits (`~5 ms`) NEVER trigger the loader. */
    const val COLD_START_GRACE_MS: Long = 160L

    /** Hard upper bound guaranteeing the loader can never remain stuck on network stalls. */
    const val MAX_SAFETY_TIMEOUT_MS: Long = 4_500L

    /** Bounded wait for the Home header logo anchor before falling back to fade dismissal. */
    const val LOGO_ANCHOR_WAIT_MS: Long = 350L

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
 * Reusable, JVM-testable state machine governing [VibraBrandLoaderOverlay].
 *
 * Non-negotiable fast-start invariant:
 * - Never injects artificial splash delays.
 * - On cold start, stays invisible during [coldStartGraceMs] (`160 ms`); if `home_cache` or Home
 *   content becomes ready inside that window, the loader is NEVER shown.
 * - On onboarding exit, shows immediately ONLY if Home has not yet produced useful content.
 * - Enforces [safetyTimeoutMs] (`4.5 s`) so network errors or slow responses never trap the user.
 */
@Stable
class VibraBrandLoaderController(
    private val scope: CoroutineScope,
    private val coldStartGraceMs: Long = VibraBrandLoaderDefaults.COLD_START_GRACE_MS,
    private val safetyTimeoutMs: Long = VibraBrandLoaderDefaults.MAX_SAFETY_TIMEOUT_MS,
    private val logoAnchorWaitMs: Long = VibraBrandLoaderDefaults.LOGO_ANCHOR_WAIT_MS,
) {
    private val _phase = MutableStateFlow<BrandLoaderPhase>(BrandLoaderPhase.Hidden)
    val phase: StateFlow<BrandLoaderPhase> = _phase.asStateFlow()

    var currentPhase by mutableStateOf<BrandLoaderPhase>(BrandLoaderPhase.Hidden)
        private set

    private var graceJob: Job? = null
    private var safetyJob: Job? = null
    private var anchorWaitJob: Job? = null
    private var coldStartHandled = false
    private var homeReady = false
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
                BrandLoaderPhase.Hidden,
                BrandLoaderPhase.PendingColdStart,
                -> false
            }

    /** True once the overlay starts exiting so the shared blur layer freezes (0 ms/frame). */
    val isFlyingOut: Boolean
        get() = currentPhase is BrandLoaderPhase.FlyingLogo || currentPhase is BrandLoaderPhase.DismissingFade

    val isVisible: Boolean
        get() = needsBackdropBlur

    private fun setPhase(next: BrandLoaderPhase) {
        currentPhase = next
        _phase.value = next
    }

    fun updateEnvironment(
        reducedMotion: Boolean,
        anchors: VibraHomeAnchors?,
    ) {
        reducedMotionEnabled = reducedMotion
        anchorsRef = anchors
    }

    /**
     * Called once when the app enters the Home shell on cold start (i.e. onboarding already done).
     * If [homeReadyNow] is true, the loader stays [BrandLoaderPhase.Hidden].
     */
    fun startColdStartGate(homeReadyNow: Boolean) {
        if (coldStartHandled) return
        coldStartHandled = true
        homeReady = homeReadyNow
        if (homeReadyNow) {
            setPhase(BrandLoaderPhase.Hidden)
            return
        }
        cancelTimers()
        setPhase(BrandLoaderPhase.PendingColdStart)
        graceJob =
            scope.launch {
                delay(coldStartGraceMs)
                if (!homeReady && currentPhase == BrandLoaderPhase.PendingColdStart) {
                    enterShowing(BrandLoaderReason.COLD_START)
                }
            }
    }

    /**
     * Called when exiting Onboarding (`▶ Let's go`). Shows the loader immediately ONLY if Home
     * still has no useful content ready; otherwise remains [BrandLoaderPhase.Hidden].
     */
    fun startOnboardingExit(homeReadyNow: Boolean): Boolean {
        coldStartHandled = true
        homeReady = homeReadyNow
        if (homeReadyNow) {
            cancelTimers()
            setPhase(BrandLoaderPhase.Hidden)
            return false
        }
        enterShowing(BrandLoaderReason.ONBOARDING_EXIT)
        return true
    }

    /** Notifies the controller whenever Home readiness (`state !is HomeScreenState.Loading`) changes. */
    fun onHomeReadyChanged(ready: Boolean) {
        homeReady = ready
        if (!ready) return
        when (val p = currentPhase) {
            BrandLoaderPhase.Hidden -> Unit
            BrandLoaderPhase.PendingColdStart -> {
                // Fast cache hit inside grace window: cancel silently without ever showing!
                cancelTimers()
                setPhase(BrandLoaderPhase.Hidden)
            }
            is BrandLoaderPhase.Showing -> beginRelease(p.reason)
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

    private fun enterShowing(reason: BrandLoaderReason) {
        cancelTimers()
        setPhase(BrandLoaderPhase.Showing(reason))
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
        graceJob?.cancel()
        safetyJob?.cancel()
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
        graceJob?.cancel()
        graceJob = null
        safetyJob?.cancel()
        safetyJob = null
        anchorWaitJob?.cancel()
        anchorWaitJob = null
    }
}

/**
 * General-purpose Noir glass/mesh loading overlay with central faux-3D glass VIBRA logo and
 * closing logo flight into the Home header's `VibraLogoMark`.
 *
 * - `VibraRenderMode.FULL` (API 31+): samples the shared root [VibraSharedBlurLayer] (`0` extra
 *   FBOs, frozen during exit flight) + slow monochrome/neutral drifting mesh blobs cached in
 *   `drawWithCache`.
 * - `VibraRenderMode.LITE`: **zero live blur, zero RenderEffect, zero AGSL**, static scrim + static
 *   monochrome mesh + zero Choreographer frame loop.
 */
@Composable
fun VibraBrandLoaderOverlay(
    controller: VibraBrandLoaderController,
    modifier: Modifier = Modifier,
) {
    val phase = controller.currentPhase
    if (phase is BrandLoaderPhase.Hidden || phase is BrandLoaderPhase.PendingColdStart) return

    val renderMode = rememberVibraRenderMode()
    val reducedMotion = rememberReducedMotion()
    val policy = remember(renderMode, reducedMotion) {
        VibraBrandLoaderDefaults.resolveRenderPolicy(renderMode, reducedMotion)
    }
    val colors = VibraTheme.colors
    val backColor = colors.back
    val sharedBlur = LocalVibraSharedBlur.current
    val density = LocalDensity.current

    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    val flightProgress = remember(phase) { Animatable(0f) }
    val fadeOutAlpha = remember(phase) { Animatable(1f) }
    val meshClock = remember { mutableFloatStateOf(0f) }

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
                flightProgress.animateTo(1f, VibraMotion.expandSpec(reducedMotion))
                fadeOutAlpha.animateTo(0f, VibraMotion.fadeFastSpec(reducedMotion))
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
    val logoRestWidthDp = 112.dp
    val logoRestHeightDp = (112f / VibraLogoGeometry.AspectRatio).dp
    val logoRestWidthPx = with(density) { logoRestWidthDp.toPx() }
    val logoRestHeightPx = with(density) { logoRestHeightDp.toPx() }

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .zIndex(9f)
                .onSizeChanged { containerSize = it }
                .clearAndSetSemantics {},
    ) {
        // Layer 1: Underlay blur (FULL) or clean dark scrim (LITE) + cached atmospheric Noir mesh
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val backdropFade =
                            when (phase) {
                                is BrandLoaderPhase.FlyingLogo -> (1f - flightProgress.value * 1.35f).coerceIn(0f, 1f)
                                BrandLoaderPhase.DismissingFade -> fadeOutAlpha.value
                                else -> 1f
                            }
                        alpha = backdropFade
                    }.then(blurUnderlayMod)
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

        // Layer 2: Central faux-3D glass VIBRA logo flying onto Home's top VibraLogoMark
        val solidBlendProvider: () -> Float =
            when (phase) {
                is BrandLoaderPhase.FlyingLogo -> { { flightProgress.value.coerceIn(0f, 1f) } }
                else -> { { 0f } }
            }
        val pulseProvider: () -> Float =
            if (animateMesh) {
                { 0.5f + 0.5f * sin(meshClock.floatValue * PI.toFloat() * 0.85f) }
            } else {
                { 0f }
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
                                val rootCenterX = containerSize.width * 0.5f
                                val rootCenterY = containerSize.height * 0.5f
                                val target = phase.targetBounds
                                val dx = target.center.x - rootCenterX
                                val dy = target.center.y - rootCenterY
                                val endScaleX = (target.width / logoRestWidthPx.coerceAtLeast(1f)).coerceIn(0.25f, 2f)
                                val endScaleY = (target.height / logoRestHeightPx.coerceAtLeast(1f)).coerceIn(0.25f, 2f)
                                translationX = lerp(0f, dx, t)
                                translationY = lerp(0f, dy, t)
                                scaleX = lerp(1f, endScaleX, t)
                                scaleY = lerp(1f, endScaleY, t)
                                alpha = fadeOutAlpha.value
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
                specularPulse = pulseProvider,
            )
        }
    }
}

/**
 * Faux-3D frosted glass rendering of the official VIBRA wave [VibraLogoGeometry.createPath].
 *
 * Pure GPU vector drawing with all paths and brushes cached in `drawWithCache` (zero PNGs, zero
 * `BlurMaskFilter`, zero `RenderEffect`, zero per-frame allocations).
 */
@Composable
internal fun VibraGlassLogoMark(
    width: Dp,
    height: Dp,
    solidBlend: () -> Float,
    specularPulse: () -> Float,
    modifier: Modifier = Modifier,
) {
    val colors = VibraTheme.colors
    val basePath = remember { VibraLogoGeometry.createPath() }

    Box(
        modifier =
            modifier
                .size(width, height)
                .drawWithCache {
                    val scaledPath = with(VibraLogoGeometry) { basePath.scaledTo(size) }
                    val shadowOffset1 = 4.dp.toPx()
                    val shadowOffset2 = 8.dp.toPx()
                    val rimWidthPx = 1.25.dp.toPx()

                    val glassBodyBrush =
                        Brush.linearGradient(
                            0.0f to Color(0x52FFFFFF),
                            0.46f to Color(0x28D4D4DC),
                            1.0f to Color(0x161C1C20),
                            start = Offset(0f, 0f),
                            end = Offset(size.width * 0.85f, size.height),
                        )
                    val upperSpecularBrush =
                        Brush.verticalGradient(
                            0.0f to Color(0x66FFFFFF),
                            0.42f to Color(0x1CFFFFFF),
                            0.65f to Color.Transparent,
                            startY = 0f,
                            endY = size.height * 0.72f,
                        )
                    val rimBrush =
                        Brush.linearGradient(
                            0.0f to Color(0x70FFFFFF),
                            0.55f to colors.surfaceStroke,
                            1.0f to colors.hairlineDivider,
                            start = Offset(0f, 0f),
                            end = Offset(size.width, size.height),
                        )
                    val rimStroke = Stroke(width = rimWidthPx, cap = StrokeCap.Round, join = StrokeJoin.Round)

                    onDrawBehind {
                        val blend = solidBlend().coerceIn(0f, 1f)
                        val glassAlpha = (1f - blend * 0.85f).coerceIn(0f, 1f)
                        val shimmerBoost = 1f + 0.18f * specularPulse().coerceIn(0f, 1f)

                        if (glassAlpha > 0.01f) {
                            // 1. Soft directional drop shadow (layered vector offsets, zero BlurMaskFilter)
                            translate(top = shadowOffset2) {
                                drawPath(scaledPath, color = Color.Black.copy(alpha = 0.16f * glassAlpha))
                            }
                            translate(top = shadowOffset1) {
                                drawPath(scaledPath, color = Color.Black.copy(alpha = 0.28f * glassAlpha))
                            }

                            // 2. Frosted translucent satin fill
                            drawPath(scaledPath, color = colors.surface.copy(alpha = 0.65f * glassAlpha))
                            drawPath(scaledPath, brush = glassBodyBrush, alpha = glassAlpha)

                            // 3. Upper specular highlight clipped inside the wave for faux-3D bevel depth
                            clipPath(scaledPath) {
                                drawRect(
                                    brush = upperSpecularBrush,
                                    alpha = (glassAlpha * shimmerBoost).coerceIn(0f, 1f),
                                )
                            }

                            // 4. Crisp hairline perimeter stroke
                            drawPath(scaledPath, brush = rimBrush, alpha = glassAlpha, style = rimStroke)
                        }

                        // 5. Smooth cross-blend to solid Accent while flying into Home's VibraLogoMark
                        if (blend > 0.01f) {
                            drawPath(scaledPath, color = colors.accent.copy(alpha = 0.94f * blend))
                        }
                    }
                },
    )
}
