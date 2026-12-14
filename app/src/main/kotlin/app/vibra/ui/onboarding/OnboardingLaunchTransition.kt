/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.onboarding

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import kotlin.math.sin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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
    ) : OnboardingLaunchPhase

    data class Flying(
        val id: Int,
        val startBounds: Rect,
        val targetBounds: Rect,
        val target: OnboardingMorphTarget,
    ) : OnboardingLaunchPhase

    data class FallbackCrossfade(
        val id: Int,
        val startBounds: Rect?,
    ) : OnboardingLaunchPhase
}

/** Pure JVM-testable flight geometry for the `"▶ Let's go"` morph button. */
internal object OnboardingMorphMath {
    const val TARGET_MEASURE_TIMEOUT_MS: Long = 450L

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

    /** Heartbeat glow envelope peaking smoothly around landing (`0.60..1.0`). */
    fun heartbeatGlowAlpha(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        if (c < 0.55f) return 0f
        val local = ((c - 0.55f) / 0.45f).coerceIn(0f, 1f)
        return sin(local * PI).toFloat() * 0.65f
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
            // Hold the source pill steadily in place while waiting (bounded to <= 450 ms).
            val start = phase.startBounds
            val startW = with(density) { start.width.toDp() }
            val startH = with(density) { start.height.toDp() }
            Box(
                modifier =
                    modifier
                        .fillMaxSize()
                        .zIndex(8f)
                        .clearAndSetSemantics {},
            ) {
                Box(
                    modifier =
                        Modifier
                            .size(startW, startH)
                            .graphicsLayer {
                                translationX = start.left
                                translationY = start.top
                            }.clip(CircleShape)
                            .background(colors.accent),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(VibraIcons.Play),
                        contentDescription = null,
                        tint = colors.onAccent,
                        modifier = Modifier.size(20.dp),
                    )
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
            val arcLiftPx = with(density) { 28.dp.toPx() }
            val pulseGlowRadiusPx = with(density) { 56.dp.toPx() }

            LaunchedEffect(phase.id, reducedMotion) {
                flightProgress.animateTo(1f, VibraMotion.expandSpec(reducedMotion))
                dissolveAlpha.animateTo(0f, VibraMotion.fadeDefaultSpec(reducedMotion))
                controller.complete(phase.id)
            }

            val start = phase.startBounds
            val end = phase.targetBounds
            val startW = with(density) { start.width.toDp() }
            val startH = with(density) { start.height.toDp() }
            val targetFill =
                if (phase.target == OnboardingMorphTarget.DOCK_PLAY) {
                    colors.floatingSurface
                } else {
                    colors.surface
                }
            val glowEnabled = renderMode == VibraRenderMode.FULL && !reducedMotion

            Box(
                modifier =
                    modifier
                        .fillMaxSize()
                        .zIndex(8f)
                        .clearAndSetSemantics {},
            ) {
                // Soft pulsing "heartbeat" aura around the landing target (FULL mode only, cached brush).
                if (glowEnabled) {
                    val glowSizeDp = with(density) { (pulseGlowRadiusPx * 2f).toDp() }
                    Box(
                        modifier =
                            Modifier
                                .size(glowSizeDp)
                                .graphicsLayer {
                                    val t = flightProgress.value
                                    val pulse = OnboardingMorphMath.heartbeatGlowAlpha(t)
                                    val scale = 0.85f + 0.35f * t
                                    translationX = end.center.x - pulseGlowRadiusPx
                                    translationY = end.center.y - pulseGlowRadiusPx
                                    scaleX = scale
                                    scaleY = scale
                                    alpha = pulse * dissolveAlpha.value
                                }.drawWithCache {
                                    val halo =
                                        Brush.radialGradient(
                                            0.0f to colors.accent.copy(alpha = 0.42f),
                                            0.55f to colors.accent.copy(alpha = 0.14f),
                                            1.0f to Color.Transparent,
                                            center = Offset(size.width * 0.5f, size.height * 0.5f),
                                            radius = size.minDimension * 0.5f,
                                        )
                                    onDrawBehind { drawCircle(brush = halo) }
                                },
                    )
                }

                // Morphing pill -> target surface flying strictly in graphicsLayer phase.
                val t = flightProgress.value.coerceIn(0f, 1f)
                val fill = lerp(colors.accent, targetFill, t)
                val iconTint = lerp(colors.onAccent, colors.accent, t)
                val strokeAlpha = t
                Box(
                    modifier =
                        Modifier
                            .size(startW, startH)
                            .graphicsLayer {
                                val p = flightProgress.value.coerceIn(0f, 1f)
                                val center = OnboardingMorphMath.centerAt(start, end, p, arcLiftPx)
                                val curW = lerpFloat(start.width, end.width, p).coerceAtLeast(1f)
                                val curH = lerpFloat(start.height, end.height, p).coerceAtLeast(1f)
                                transformOrigin = TransformOrigin.Center
                                translationX = center.x - start.width * 0.5f
                                translationY = center.y - start.height * 0.5f
                                scaleX = curW / start.width.coerceAtLeast(1f)
                                scaleY = curH / start.height.coerceAtLeast(1f)
                                alpha = dissolveAlpha.value
                            }.clip(CircleShape)
                            .background(fill)
                            .border(1.dp, colors.surfaceStroke.copy(alpha = strokeAlpha), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    // Counter-scale the icon cleanly so the glyph stays crisp and undistorted while
                    // the pill morphs from wide CTA into circular Hero Play or compact Dock pill.
                    Icon(
                        painter = painterResource(VibraIcons.Play),
                        contentDescription = null,
                        tint = iconTint,
                        modifier =
                            Modifier
                                .size(22.dp)
                                .graphicsLayer {
                                    val p = flightProgress.value.coerceIn(0f, 1f)
                                    val curW = lerpFloat(start.width, end.width, p).coerceAtLeast(1f)
                                    val curH = lerpFloat(start.height, end.height, p).coerceAtLeast(1f)
                                    val sx = curW / start.width.coerceAtLeast(1f)
                                    val sy = curH / start.height.coerceAtLeast(1f)
                                    scaleX = (1f / sx).coerceIn(0.6f, 2.5f)
                                    scaleY = (1f / sy).coerceIn(0.6f, 2.5f)
                                },
                    )
                }
            }
        }
    }
}
