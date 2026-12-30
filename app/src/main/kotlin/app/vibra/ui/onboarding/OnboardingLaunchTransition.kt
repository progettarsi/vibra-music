/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.onboarding

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.util.lerp as lerpFloat
import androidx.compose.ui.zIndex
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.theme.VibraTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * State machine phases for the calm Onboarding -> Home reveal transition.
 */
sealed interface OnboardingLaunchPhase {
    data object Idle : OnboardingLaunchPhase

    data class Revealing(
        val id: Int,
    ) : OnboardingLaunchPhase
}

/** Pure JVM-testable curves for the minimal-motion Onboarding -> Home reveal. */
internal object OnboardingRevealMath {
    const val REVEAL_DURATION_MS: Int = 320
    const val HOME_START_SCALE: Float = 0.988f

    /** Smooth Noir veil dissolve from opaque (`1f`) to fully transparent (`0f`). */
    fun veilAlpha(progress: Float): Float = 1f - progress.coerceIn(0f, 1f)

    /** Subtle Home settle (`0.988f -> 1f`) running in pure `graphicsLayer` with zero bounce. */
    fun homeScale(progress: Float): Float = lerpFloat(HOME_START_SCALE, 1f, progress.coerceIn(0f, 1f))
}

/**
 * Root-hoisted coordinator surviving the `shouldShowOnboarding: true -> false` transition in
 * `MainActivity`. Drives a single-clock, zero-recomposition Noir veil dissolve + subtle Home
 * settle, bypassing immediately in [reducedMotion].
 */
@Stable
class OnboardingLaunchTransitionController {
    private var nextId = 0
    private val _phase = MutableStateFlow<OnboardingLaunchPhase>(OnboardingLaunchPhase.Idle)
    val phase: StateFlow<OnboardingLaunchPhase> = _phase.asStateFlow()

    var currentPhase by mutableStateOf<OnboardingLaunchPhase>(OnboardingLaunchPhase.Idle)
        private set

    /**
     * Draw/layer-phase progress (`0f..1f`). Always `1f` when [OnboardingLaunchPhase.Idle] so
     * readers inside `graphicsLayer {}` apply an identity transform with zero overhead at rest.
     */
    val revealProgress = mutableFloatStateOf(1f)

    private fun setPhase(next: OnboardingLaunchPhase) {
        currentPhase = next
        _phase.value = next
    }

    /**
     * Begins the calm Onboarding -> Home reveal.
     *
     * In [reducedMotion], stays [OnboardingLaunchPhase.Idle] for an instant, zero-motion handoff.
     */
    fun launch(reducedMotion: Boolean) {
        if (reducedMotion) {
            cancel()
            return
        }
        nextId += 1
        revealProgress.floatValue = 0f
        setPhase(OnboardingLaunchPhase.Revealing(id = nextId))
    }

    internal fun updateProgress(
        id: Int,
        value: Float,
    ) {
        val active = currentPhase as? OnboardingLaunchPhase.Revealing ?: return
        if (active.id == id) {
            revealProgress.floatValue = value.coerceIn(0f, 1f)
        }
    }

    /** Cancels any active reveal (e.g., if `VibraBrandLoader` takes over for a slow uncached Home). */
    fun cancel() {
        revealProgress.floatValue = 1f
        setPhase(OnboardingLaunchPhase.Idle)
    }

    fun complete(id: Int) {
        val active = currentPhase as? OnboardingLaunchPhase.Revealing ?: return
        if (active.id == id) {
            revealProgress.floatValue = 1f
            setPhase(OnboardingLaunchPhase.Idle)
        }
    }
}

private val OnboardingRevealEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/**
 * Full-screen non-interactive Noir veil rendered at `MainActivity` root above `MainNavShellHost`.
 *
 * - Runs purely in `graphicsLayer` (`0` recompositions per frame, `0` blur, `0` target polling).
 * - Waits one committed Home layout frame before starting the `320 ms` decelerating dissolve so
 *   cold-mount work never clips the opening of the curve.
 */
@Composable
fun OnboardingLaunchTransitionOverlay(
    controller: OnboardingLaunchTransitionController,
    modifier: Modifier = Modifier,
) {
    val phase = controller.currentPhase as? OnboardingLaunchPhase.Revealing ?: return
    val reducedMotion = rememberReducedMotion()
    val colors = VibraTheme.colors

    LaunchedEffect(phase.id, reducedMotion) {
        if (reducedMotion) {
            controller.complete(phase.id)
            return@LaunchedEffect
        }
        // Let the first Home frame commit before starting the reveal clock.
        withFrameNanos { }
        val progress = Animatable(0f)
        progress.animateTo(
            targetValue = 1f,
            animationSpec =
                tween(
                    durationMillis = OnboardingRevealMath.REVEAL_DURATION_MS,
                    easing = OnboardingRevealEasing,
                ),
        ) {
            controller.updateProgress(phase.id, value)
        }
        controller.complete(phase.id)
    }

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .zIndex(8f)
                .clearAndSetSemantics {}
                .graphicsLayer {
                    alpha = OnboardingRevealMath.veilAlpha(controller.revealProgress.floatValue)
                }.background(colors.back),
    )
}
