/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.onboarding

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp as lerpFloat
import androidx.compose.ui.zIndex
import app.vibra.ui.components.VibraRenderMode
import app.vibra.ui.components.rememberVibraRenderMode
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.shell.VibraHomeAnchors
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * State machine phases for the Step 5 `"▶ Let's go"` morph flight into the Home target
 * (`HERO_PLAY` on `HomeStyle.VIBRA` or `DOCK_PLAY` on `HomeStyle.CLASSIC`).
 */
sealed interface OnboardingLaunchPhase {
    data object Idle : OnboardingLaunchPhase

    data class WaitingForTarget(
        val id: Int,
        val startBounds: Rect,
        val target: OnboardingMorphTarget,
        val label: String? = null,
    ) : OnboardingLaunchPhase

    data class Flying(
        val id: Int,
        val startBounds: Rect,
        val targetBounds: Rect,
        val target: OnboardingMorphTarget,
        val label: String? = null,
    ) : OnboardingLaunchPhase

    data class FallbackCrossfade(
        val id: Int,
        val startBounds: Rect?,
    ) : OnboardingLaunchPhase
}

/** Pure JVM-testable flight geometry for the `"▶ Let's go"` morph button. */
internal object OnboardingMorphMath {
    const val TARGET_MEASURE_TIMEOUT_MS: Long = 450L
    const val FLIGHT_DURATION_MS: Int = 400
    const val DISSOLVE_DURATION_MS: Int = 240
    const val LANDING_GLOW_DURATION_MS: Int = 520

    private const val GLOW_PEAK_PROGRESS: Float = 0.22f
    private const val GLOW_PEAK_ALPHA: Float = 0.85f

    /** Slight upward arc during mid-flight so the morph feels buoyant and tactile. */
    fun centerAt(
        start: Rect,
        end: Rect,
        t: Float,
        arcLiftPx: Float,
    ): Offset {
        val c = t.coerceIn(0f, 1f)
        val x = lerpFloat(start.center.x, end.center.x, c)
        val y = lerpFloat(start.center.y, end.center.y, c) - arcLiftPx * sin(c * PI).toFloat()
        return Offset(x, y)
    }

    /** True stadium/pill corner radius so wide CTA -> circular Hero Play never flattens into a square. */
    fun pillCornerRadius(
        width: Float,
        height: Float,
    ): Float = minOf(width, height).coerceAtLeast(0f) * 0.5f

    /**
     * Landing heartbeat glow alpha envelope over normalized landing progress `0..1`:
     * rapid silky bloom on touch-down (`0..0.22`) followed by a smooth squared-cosine dissolve (`0.22..1.0`).
     */
    fun heartbeatGlowAlpha(t: Float): Float {
        if (t <= 0f || t >= 1f) return 0f
        return if (t <= GLOW_PEAK_PROGRESS) {
            val u = (t / GLOW_PEAK_PROGRESS).coerceIn(0f, 1f)
            sin(u * PI * 0.5).toFloat() * GLOW_PEAK_ALPHA
        } else {
            val u = ((t - GLOW_PEAK_PROGRESS) / (1f - GLOW_PEAK_PROGRESS)).coerceIn(0f, 1f)
            val falloff = cos(u * PI * 0.5).toFloat()
            falloff * falloff * GLOW_PEAK_ALPHA
        }
    }

    /** Smooth ease-out radial expansion of the landing aura (`0.86x -> 1.42x`). */
    fun heartbeatGlowScale(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        val eased = 1f - (1f - c) * (1f - c)
        return lerpFloat(0.86f, 1.42f, eased)
    }
}

/**
 * Root-hoisted coordinator surviving the `shouldShowOnboarding: true -> false` transition in
 * `MainActivity`. Resolves the real target anchor via [VibraHomeAnchors] with a strict 450 ms
 * anti-block timeout and immediate crossfade fallback in [reducedMotion].
 */
@Stable
class OnboardingLaunchTransitionController(
    private val targetTimeoutMs: Long = OnboardingMorphMath.TARGET_MEASURE_TIMEOUT_MS,
) {
    private var nextId = 0
    private val _phase = MutableStateFlow<OnboardingLaunchPhase>(OnboardingLaunchPhase.Idle)
    val phase: StateFlow<OnboardingLaunchPhase> = _phase.asStateFlow()

    var currentPhase by mutableStateOf<OnboardingLaunchPhase>(OnboardingLaunchPhase.Idle)
        private set

    private fun setPhase(next: OnboardingLaunchPhase) {
        currentPhase = next
        _phase.value = next
    }

    /**
     * Begins the `"▶ Let's go"` handoff into Home.
     *
     * Never blocks navigation: if [reducedMotion] is enabled or [startBounds] is missing/empty,
     * drops directly to [OnboardingLaunchPhase.FallbackCrossfade].
     */
    fun launch(
        startBounds: Rect?,
        target: OnboardingMorphTarget,
        reducedMotion: Boolean,
        label: String? = null,
    ) {
        nextId += 1
        val id = nextId
        if (reducedMotion || startBounds == null || startBounds.isEmpty) {
            setPhase(OnboardingLaunchPhase.FallbackCrossfade(id = id, startBounds = startBounds))
            return
        }
        setPhase(
            OnboardingLaunchPhase.WaitingForTarget(
                id = id,
                startBounds = startBounds,
                target = target,
                label = label,
            ),
        )
    }

    /**
     * Suspends waiting for the real target anchor up to [targetTimeoutMs] (450 ms). Transitions to
     * [OnboardingLaunchPhase.Flying] when measured in time, or [OnboardingLaunchPhase.FallbackCrossfade]
     * on timeout so the transition can never freeze.
     */
    suspend fun resolveWaitingTarget(
        anchors: VibraHomeAnchors?,
        reducedMotion: Boolean,
    ) {
        val waiting = currentPhase as? OnboardingLaunchPhase.WaitingForTarget ?: return
        if (reducedMotion || anchors == null) {
            setPhase(OnboardingLaunchPhase.FallbackCrossfade(id = waiting.id, startBounds = waiting.startBounds))
            return
        }
        val measured = anchors.awaitMorphTarget(waiting.target, timeoutMs = targetTimeoutMs)
        // Re-check phase ID in case another launch or cancel superseded this wait.
        val stillWaiting = currentPhase as? OnboardingLaunchPhase.WaitingForTarget ?: return
        if (stillWaiting.id != waiting.id) return
        if (measured != null && !measured.isEmpty) {
            setPhase(
                OnboardingLaunchPhase.Flying(
                    id = waiting.id,
                    startBounds = waiting.startBounds,
                    targetBounds = measured,
                    target = waiting.target,
                    label = waiting.label,
                ),
            )
        } else {
            setPhase(OnboardingLaunchPhase.FallbackCrossfade(id = waiting.id, startBounds = waiting.startBounds))
        }
    }

    /** Cancels any active flight (e.g., if `VibraBrandLoader` takes over for a slow uncached Home). */
    fun cancel() {
        setPhase(OnboardingLaunchPhase.Idle)
    }

    fun complete(id: Int) {
        val activeId =
            when (val p = currentPhase) {
                OnboardingLaunchPhase.Idle -> return
                is OnboardingLaunchPhase.WaitingForTarget -> p.id
                is OnboardingLaunchPhase.Flying -> p.id
                is OnboardingLaunchPhase.FallbackCrossfade -> p.id
            }
        if (activeId == id) {
            setPhase(OnboardingLaunchPhase.Idle)
        }
    }
}

/**
 * Full-screen non-interactive morph overlay rendered at `MainActivity` root above `MainNavShellHost`.
 *
 * - Runs purely in `graphicsLayer` + cached `drawWithCache` brushes (`0` recompositions per frame,
 *   `0` live blur / `BlurMaskFilter`).
 * - Morphs the `"▶ Let's go"` pill smoothly into the measured Hero Play button (`HomeStyle.VIBRA`)
 *   or Dock Miniplayer pill (`HomeStyle.CLASSIC`), pulses a soft heartbeat glow on landing in
 *   `VibraRenderMode.FULL`, then dissolves cleanly to expose the interactive Home underneath.
 */
@Composable
fun OnboardingLaunchTransitionOverlay(
    controller: OnboardingLaunchTransitionController,
    anchors: VibraHomeAnchors?,
    modifier: Modifier = Modifier,
) {
    val phase = controller.currentPhase
    if (phase is OnboardingLaunchPhase.Idle) return

    val reducedMotion = rememberReducedMotion()
    val renderMode = rememberVibraRenderMode()
    val colors = VibraTheme.colors
    val density = LocalDensity.current

    when (phase) {
        OnboardingLaunchPhase.Idle -> Unit

        is OnboardingLaunchPhase.WaitingForTarget -> {
            LaunchedEffect(phase.id, anchors, reducedMotion) {
                controller.resolveWaitingTarget(anchors = anchors, reducedMotion = reducedMotion)
            }
            var overlayOrigin by remember { mutableStateOf(Offset.Zero) }
            // Hold the source pill steadily in place while waiting (bounded to <= 450 ms).
            val start = phase.startBounds
            val startW = with(density) { start.width.toDp() }
            val startH = with(density) { start.height.toDp() }
            Box(
                modifier =
                    modifier
                        .fillMaxSize()
                        .zIndex(8f)
                        .onGloballyPositioned { coords ->
                            val pos = coords.boundsInRoot().topLeft
                            if (pos != overlayOrigin) overlayOrigin = pos
                        }.clearAndSetSemantics {},
            ) {
                Row(
                    modifier =
                        Modifier
                            .size(startW, startH)
                            .graphicsLayer {
                                translationX = start.left - overlayOrigin.x
                                translationY = start.top - overlayOrigin.y
                            }.clip(CircleShape)
                            .background(colors.accent),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        painter = painterResource(VibraIcons.Play),
                        contentDescription = null,
                        tint = colors.onAccent,
                        modifier = Modifier.size(20.dp),
                    )
                    if (!phase.label.isNullOrBlank()) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = phase.label,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onAccent,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        is OnboardingLaunchPhase.FallbackCrossfade -> {
            val fadeAlpha = remember(phase.id) { Animatable(1f) }
            LaunchedEffect(phase.id, reducedMotion) {
                fadeAlpha.animateTo(0f, VibraMotion.fadeDefaultSpec(reducedMotion))
                controller.complete(phase.id)
            }
            Box(
                modifier =
                    modifier
                        .fillMaxSize()
                        .zIndex(8f)
                        .clearAndSetSemantics {}
                        .graphicsLayer { alpha = fadeAlpha.value * 0.42f }
                        .background(colors.back),
            )
        }

        is OnboardingLaunchPhase.Flying -> {
            val flightProgress = remember(phase.id) { Animatable(0f) }
            val dissolveAlpha = remember(phase.id) { Animatable(1f) }
            val landingGlowProgress = remember(phase.id) { Animatable(0f) }
            var overlayOrigin by remember { mutableStateOf(Offset.Zero) }
            val arcLiftPx = with(density) { 28.dp.toPx() }
            val strokeWidthPx = with(density) { 1.dp.toPx() }
            val glowEnabled = renderMode == VibraRenderMode.FULL && !reducedMotion

            LaunchedEffect(phase.id, reducedMotion, glowEnabled) {
                // Let the initial Home layout frame commit before starting the flight clock so
                // cold-start mount work does not consume the first half of the morph curve.
                if (!reducedMotion) {
                    withFrameNanos { }
                }
                flightProgress.animateTo(
                    targetValue = 1f,
                    animationSpec =
                        if (reducedMotion) {
                            snap()
                        } else {
                            tween(
                                durationMillis = OnboardingMorphMath.FLIGHT_DURATION_MS,
                                easing = FastOutSlowInEasing,
                            )
                        },
                )
                coroutineScope {
                    launch {
                        dissolveAlpha.animateTo(
                            targetValue = 0f,
                            animationSpec =
                                if (reducedMotion) {
                                    snap()
                                } else {
                                    tween(
                                        durationMillis = OnboardingMorphMath.DISSOLVE_DURATION_MS,
                                        easing = FastOutSlowInEasing,
                                    )
                                },
                        )
                    }
                    if (glowEnabled) {
                        launch {
                            landingGlowProgress.animateTo(
                                targetValue = 1f,
                                animationSpec =
                                    tween(
                                        durationMillis = OnboardingMorphMath.LANDING_GLOW_DURATION_MS,
                                        easing = LinearEasing,
                                    ),
                            )
                        }
                    }
                }
                controller.complete(phase.id)
            }

            val localStart = phase.startBounds.translate(-overlayOrigin)
            val localEnd = phase.targetBounds.translate(-overlayOrigin)
            val targetFill =
                if (phase.target == OnboardingMorphTarget.DOCK_PLAY) {
                    colors.floatingSurface
                } else {
                    colors.surface
                }
            val startIconSizeDp = 20.dp
            val targetIconSizeDp =
                if (phase.target == OnboardingMorphTarget.HERO_PLAY) {
                    26.dp
                } else {
                    20.dp
                }
            val targetIconSizePx = with(density) { targetIconSizeDp.toPx() }
            val startIconScale = startIconSizeDp.value / targetIconSizeDp.value

            Box(
                modifier =
                    modifier
                        .fillMaxSize()
                        .zIndex(8f)
                        .onGloballyPositioned { coords ->
                            val pos = coords.boundsInRoot().topLeft
                            if (pos != overlayOrigin) overlayOrigin = pos
                        }.clearAndSetSemantics {},
            ) {
                // Soft pulsing Noir aura blooming cleanly on landing around the target (FULL mode only, cached brush).
                if (glowEnabled) {
                    val glowRadiusPx =
                        minOf(localEnd.width, localEnd.height) * 0.5f + with(density) { 48.dp.toPx() }
                    val glowSizeDp = with(density) { (glowRadiusPx * 2f).toDp() }
                    Box(
                        modifier =
                            Modifier
                                .size(glowSizeDp)
                                .graphicsLayer {
                                    val g = landingGlowProgress.value
                                    val pulse = OnboardingMorphMath.heartbeatGlowAlpha(g)
                                    val scale = OnboardingMorphMath.heartbeatGlowScale(g)
                                    transformOrigin = TransformOrigin.Center
                                    translationX = localEnd.center.x - glowRadiusPx
                                    translationY = localEnd.center.y - glowRadiusPx
                                    scaleX = scale
                                    scaleY = scale
                                    alpha = pulse
                                }.drawWithCache {
                                    val halo =
                                        Brush.radialGradient(
                                            0.00f to colors.accent.copy(alpha = 0.24f),
                                            0.34f to colors.accent.copy(alpha = 0.34f),
                                            0.62f to colors.accent.copy(alpha = 0.12f),
                                            0.85f to colors.accent.copy(alpha = 0.025f),
                                            1.00f to Color.Transparent,
                                            center = Offset(size.width * 0.5f, size.height * 0.5f),
                                            radius = size.minDimension * 0.5f,
                                        )
                                    onDrawBehind { drawCircle(brush = halo) }
                                },
                    )
                }

                // True draw-phase pill -> circle morph (0 recompositions/frame, zero non-uniform scale distortion).
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .drawWithCache {
                                val strokeStyle = Stroke(width = strokeWidthPx)
                                val strokeInset = strokeWidthPx * 0.5f
                                onDrawBehind {
                                    val a = dissolveAlpha.value.coerceIn(0f, 1f)
                                    if (a <= 0.001f) return@onDrawBehind
                                    val p = flightProgress.value.coerceIn(0f, 1f)
                                    val center = OnboardingMorphMath.centerAt(localStart, localEnd, p, arcLiftPx)
                                    val curW = lerpFloat(localStart.width, localEnd.width, p).coerceAtLeast(1f)
                                    val curH = lerpFloat(localStart.height, localEnd.height, p).coerceAtLeast(1f)
                                    val corner = OnboardingMorphMath.pillCornerRadius(curW, curH)
                                    val topLeft = Offset(center.x - curW * 0.5f, center.y - curH * 0.5f)
                                    val fill = lerp(colors.accent, targetFill, p)
                                    drawRoundRect(
                                        color = fill.copy(alpha = fill.alpha * a),
                                        topLeft = topLeft,
                                        size = Size(curW, curH),
                                        cornerRadius = CornerRadius(corner, corner),
                                    )
                                    val strokeFactor = p * a
                                    if (strokeFactor > 0.005f) {
                                        val innerCorner = (corner - strokeInset).coerceAtLeast(0f)
                                        drawRoundRect(
                                            color =
                                                colors.surfaceStroke.copy(
                                                    alpha = colors.surfaceStroke.alpha * strokeFactor,
                                                ),
                                            topLeft = Offset(topLeft.x + strokeInset, topLeft.y + strokeInset),
                                            size =
                                                Size(
                                                    (curW - strokeWidthPx).coerceAtLeast(1f),
                                                    (curH - strokeWidthPx).coerceAtLeast(1f),
                                                ),
                                            cornerRadius = CornerRadius(innerCorner, innerCorner),
                                            style = strokeStyle,
                                        )
                                    }
                                }
                            },
                )

                // Softly fade out the button label during the opening 35% of the morph flight so
                // the transition from "▶ Let's go" pill to circular Play icon has zero hard cut.
                if (!phase.label.isNullOrBlank()) {
                    val startW = with(density) { localStart.width.toDp() }
                    val startH = with(density) { localStart.height.toDp() }
                    Row(
                        modifier =
                            Modifier
                                .size(startW, startH)
                                .graphicsLayer {
                                    val p = flightProgress.value.coerceIn(0f, 1f)
                                    val center = OnboardingMorphMath.centerAt(localStart, localEnd, p, arcLiftPx)
                                    val labelAlpha = (1f - p / 0.35f).coerceIn(0f, 1f) * dissolveAlpha.value
                                    translationX = center.x - localStart.width * 0.5f
                                    translationY = center.y - localStart.height * 0.5f
                                    alpha = labelAlpha
                                },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Spacer(Modifier.width(28.dp))
                        Text(
                            text = phase.label,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onAccent,
                            maxLines = 1,
                        )
                    }
                }

                // Crisp uniformly scaled Play glyph tracking the morph center strictly in graphicsLayer (0 recompositions).
                Box(
                    modifier =
                        Modifier
                            .size(targetIconSizeDp)
                            .graphicsLayer {
                                val p = flightProgress.value.coerceIn(0f, 1f)
                                val center = OnboardingMorphMath.centerAt(localStart, localEnd, p, arcLiftPx)
                                val s = lerpFloat(startIconScale, 1f, p)
                                transformOrigin = TransformOrigin.Center
                                translationX = center.x - targetIconSizePx * 0.5f
                                translationY = center.y - targetIconSizePx * 0.5f
                                scaleX = s
                                scaleY = s
                                alpha = dissolveAlpha.value
                            },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(VibraIcons.Play),
                        contentDescription = null,
                        tint = colors.onAccent,
                        modifier =
                            Modifier
                                .size(targetIconSizeDp)
                                .graphicsLayer {
                                    alpha = 1f - flightProgress.value.coerceIn(0f, 1f)
                                },
                    )
                    Icon(
                        painter = painterResource(VibraIcons.Play),
                        contentDescription = null,
                        tint = colors.accent,
                        modifier =
                            Modifier
                                .size(targetIconSizeDp)
                                .graphicsLayer {
                                    alpha = flightProgress.value.coerceIn(0f, 1f)
                                },
                    )
                }
            }
        }
    }
}
