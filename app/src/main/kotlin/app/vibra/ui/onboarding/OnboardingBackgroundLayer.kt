/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.onboarding

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.vibra.ui.components.VibraRenderMode
import app.vibra.ui.components.rememberVibraRenderMode
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.theme.VibraTheme
import kotlinx.coroutines.delay
import moe.rukamori.archivetune.R

/**
 * Atmospheric backdrop for VIBRA Onboarding:
 *
 * - **Step 1 (`Welcome`):** plays `R.raw.onboarding_bg_loop` full-bleed via [CinematicLoopBackground]
 *   with `blurRadius = 0.dp` (0 shader cost), `dimAlpha = 0f`, and calibrated top/bottom scrims so
 *   the white logo, editorial headline, and CTA stay high-contrast while the wind-swept flower
 *   sways gently in the center band.
 * - **Steps 2–5 (`Import`, `Permissions`, `ChooseHome`, `HowItWorks`):** smoothly morphs to
 *   [stepsBlurRadius] (API 33+ AGSL soft-blur; skipped on API < 33) and [stepsDimAlpha] over the
 *   Noir canvas, then pauses the video decoder once the transition settles so configuration steps
 *   carry zero video decode overhead while keeping the blurred/dimmed last frame ready for instant,
 *   flash-free resume if the user navigates back to `Welcome`.
 * - **`LITE` / `ReducedMotion` / decode error:** never instantiates `ExoPlayer`; renders the
 *   static warm-dark Noir gradient + subtle nature texture wash.
 */
@Composable
internal fun OnboardingBackgroundLayer(
    isWelcomeStep: Boolean,
    modifier: Modifier = Modifier,
    stepsBlurRadius: Dp = DefaultOnboardingStepsBlurRadius,
    stepsDimAlpha: Float = DefaultOnboardingStepsDimAlpha,
    topScrimAlpha: Float = DefaultOnboardingTopScrimAlpha,
    bottomScrimAlpha: Float = DefaultOnboardingBottomScrimAlpha,
    placeholderColor: Color? = null,
    videoScale: () -> Float = { 1f },
    scrimAlpha: () -> Float = { 1f },
    onFirstFrameRendered: () -> Unit = {},
) {
    val renderMode = rememberVibraRenderMode()
    val reducedMotion = rememberReducedMotion()
    val backColor = VibraTheme.colors.back
    val resolvedPlaceholder =
        placeholderColor ?: if (backColor == Color.Black) Color.Black else DefaultCinematicPlaceholderColor

    val blurAlphaState =
        animateFloatAsState(
            targetValue = if (isWelcomeStep) 0f else 1f,
            animationSpec = VibraMotion.screen(),
            label = "onboardingBackdropBlurAlpha",
        )
    val dimAlphaState =
        animateFloatAsState(
            targetValue = if (isWelcomeStep) 0f else stepsDimAlpha,
            animationSpec = VibraMotion.screen(),
            label = "onboardingBackdropDimAlpha",
        )

    // Pause video decoding right after the frozen 1/4-res blur layer captures Frame 0;
    // resume immediately on returning to Welcome for an instant, flash-free handoff.
    var isVideoPlaying by remember { mutableStateOf(isWelcomeStep) }
    LaunchedEffect(isWelcomeStep, reducedMotion) {
        if (isWelcomeStep) {
            isVideoPlaying = true
        } else {
            if (!reducedMotion) {
                delay(OnboardingPauseAfterTransitionMs)
            }
            isVideoPlaying = false
        }
    }

    CinematicLoopBackground(
        videoResId = R.raw.onboarding_bg_loop,
        modifier = modifier,
        isPlaying = isVideoPlaying,
        blurRadius = { if (isWelcomeStep && blurAlphaState.value <= 0.005f) 0.dp else stepsBlurRadius },
        blurAlpha = { blurAlphaState.value },
        dimAlpha = { dimAlphaState.value },
        dimColor = backColor,
        placeholderColor = resolvedPlaceholder,
        topScrimAlpha = topScrimAlpha,
        bottomScrimAlpha = bottomScrimAlpha,
        videoScale = videoScale,
        scrimAlpha = scrimAlpha,
        onFirstFrameRendered = onFirstFrameRendered,
        fallbackContent = {
            OnboardingNoirStaticFallback(isLiteMode = renderMode == VibraRenderMode.LITE)
        },
    )
}

@Composable
private fun OnboardingNoirStaticFallback(isLiteMode: Boolean) {
    // Warm-dark Noir atmospheric gradient (cached in drawWithCache; zero per-frame allocations).
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .drawWithCache {
                    val w = size.width.coerceAtLeast(1f)
                    val h = size.height.coerceAtLeast(1f)
                    val oliveAmberWash =
                        Brush.radialGradient(
                            0.0f to Color(0xFF3E3B22).copy(alpha = 0.50f),
                            0.52f to Color(0xFF1C1C12).copy(alpha = 0.30f),
                            1.0f to Color.Transparent,
                            center = Offset(w * 0.52f, h * 0.30f),
                            radius = maxOf(w, h) * 0.72f,
                        )
                    val neutralSilverGlow =
                        Brush.radialGradient(
                            0.0f to Color(0xFFFFFFFF).copy(alpha = 0.09f),
                            0.55f to Color(0xFFA0A0AE).copy(alpha = 0.04f),
                            1.0f to Color.Transparent,
                            center = Offset(w * 0.24f, h * 0.18f),
                            radius = maxOf(w, h) * 0.52f,
                        )
                    onDrawBehind {
                        drawRect(brush = oliveAmberWash)
                        drawRect(brush = neutralSilverGlow)
                    }
                },
    )

    Image(
        painter = painterResource(R.drawable.vibra_onboarding_nature),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier =
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = if (isLiteMode) 0.26f else 0.36f
                },
    )
}

private val DefaultOnboardingStepsBlurRadius: Dp = 14.dp
private const val DefaultOnboardingStepsDimAlpha: Float = 0.78f
private const val DefaultOnboardingTopScrimAlpha: Float = 0.42f
private const val DefaultOnboardingBottomScrimAlpha: Float = 0.92f
private const val OnboardingPauseAfterTransitionMs: Long = 360L
