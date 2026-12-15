/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.onboarding

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.vibra.ui.components.VibraGlassLogoMark
import app.vibra.ui.components.VibraLogoGeometry
import app.vibra.ui.components.VibraRenderMode
import app.vibra.ui.components.VibraSharedBlurLayer
import app.vibra.ui.components.rememberVibraRenderMode
import kotlin.math.sin

/** Phases of the first-launch cinematic onboarding intro choreography. */
internal enum class OnboardingIntroPhase {
    /** Full-screen slightly zoomed looping video with centered translucent blurred-glass VIBRA logo, no UI. */
    Holding,

    /** Smooth zoom-out from `1.16x -> 1.0x`, gliding the logo to Welcome's top mark and revealing the UI. */
    ZoomingOut,

    /** Intro finished; overlay unmounted and intro shared blur discarded (`0.00 ms` ongoing cost). */
    Completed,
}

/** Pure JVM-testable choreography curves for the first-launch onboarding intro. */
internal object OnboardingIntroMath {
    const val INTRO_START_SCALE: Float = 1.18f
    const val INTRO_FIRST_FRAME_TIMEOUT_MS: Long = 3_000L
    const val INTRO_HOLD_MS: Long = 1_350L
    const val INTRO_ZOOM_OUT_DURATION_MS: Int = 860

    private const val SCRIM_HOLD_ALPHA: Float = 0.08f
    private const val UI_REVEAL_START: Float = 0.28f
    private const val LOGO_SOLID_END: Float = 0.84f
    private const val LOGO_BLUR_END: Float = 0.68f

    /** Ensures the editorial Welcome prefix always separates cleanly from italic "vibra" even after AAPT2 trims XML whitespace. */
    fun formatWelcomeHeadlinePrefix(rawPrefix: String): String = "${rawPrefix.trimEnd()} "

    /** Video zoom scale from slightly zoomed-in (`1.16x`) smoothly out to full composition (`1.00x`). */
    fun videoScale(progress: Float): Float {
        val t = progress.coerceIn(0f, 1f)
        return lerp(INTRO_START_SCALE, 1f, t)
    }

    /** Welcome vertical readability scrims stay nearly absent during pure video hold, then bloom in. */
    fun scrimAlpha(progress: Float): Float {
        val t = progress.coerceIn(0f, 1f)
        return lerp(SCRIM_HOLD_ALPHA, 1f, t)
    }

    /** Staggered Welcome headline + CTA emergence once the zoom-out has clearly begun (`0.28..1.0`). */
    fun uiRevealProgress(progress: Float): Float {
        val t = progress.coerceIn(0f, 1f)
        if (t <= UI_REVEAL_START) return 0f
        val u = ((t - UI_REVEAL_START) / (1f - UI_REVEAL_START)).coerceIn(0f, 1f)
        // Smooth ease-out cubic so headline & CTA settle gently as the video lands at 1.0x.
        val inv = 1f - u
        return 1f - inv * inv * inv
    }

    /** Cross-blend from translucent blurred-glass wave (`0f`) into crisp solid white Welcome logo (`1f`). */
    fun logoSolidBlend(progress: Float): Float {
        val t = progress.coerceIn(0f, 1f)
        return (t / LOGO_SOLID_END).coerceIn(0f, 1f)
    }

    /** Live backdrop-blur cutout inside the logo fades smoothly as the logo glides and solidifies. */
    fun logoBlurAlpha(progress: Float): Float {
        val t = progress.coerceIn(0f, 1f)
        return (1f - t / LOGO_BLUR_END).coerceIn(0f, 1f)
    }
}

/**
 * Full-screen first-launch intro overlay displaying the centered translucent white (65%) VIBRA
 * wave logo with live hardware backdrop blur (`VibraSharedBlurLayer`, API 31+ `FULL` mode) over
 * the zoomed looping video, then gliding & scaling smoothly into [welcomeLogoBounds] as the video
 * zooms out.
 *
 * Runs purely in `graphicsLayer` + `drawWithCache` (`0` recompositions per frame).
 */
@Composable
internal fun OnboardingIntroLogoOverlay(
    phase: OnboardingIntroPhase,
    zoomProgress: () -> Float,
    breathClockSeconds: () -> Float,
    welcomeLogoBounds: () -> Rect?,
    sharedBlur: VibraSharedBlurLayer?,
    onTapSkipHold: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (phase == OnboardingIntroPhase.Completed) return

    val renderMode = rememberVibraRenderMode()
    val density = LocalDensity.current

    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var overlayBoundsInRoot by remember { mutableStateOf(Rect.Zero) }

    val logoWidthDp: Dp = IntroHeroLogoWidthDp
    val logoHeightDp: Dp = IntroHeroLogoHeightDp
    val logoWidthPx = with(density) { logoWidthDp.toPx() }
    val logoHeightPx = with(density) { logoHeightDp.toPx() }
    val fallbackEndScale = WelcomeLogoWidthDp.value / logoWidthDp.value
    val fallbackTopInsetPx = with(density) { 88.dp.toPx() }

    val activeBlurLayer =
        if (renderMode == VibraRenderMode.FULL && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            sharedBlur
        } else {
            null
        }

    val skipInteraction = remember { MutableInteractionSource() }
    val holdTapModifier =
        if (phase == OnboardingIntroPhase.Holding) {
            Modifier.clickable(
                interactionSource = skipInteraction,
                indication = null,
                onClick = onTapSkipHold,
            )
        } else {
            Modifier
        }

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .onSizeChanged { containerSize = it }
                .onGloballyPositioned { coords ->
                    val rect = coords.boundsInRoot()
                    if (!rect.isEmpty && rect != overlayBoundsInRoot) {
                        overlayBoundsInRoot = rect
                    }
                }.then(holdTapModifier)
                .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier
                    .size(logoWidthDp, logoHeightDp)
                    .graphicsLayer {
                        val t = zoomProgress().coerceIn(0f, 1f)
                        transformOrigin = TransformOrigin.Center

                        val originCenterX =
                            if (!overlayBoundsInRoot.isEmpty) {
                                overlayBoundsInRoot.center.x
                            } else {
                                containerSize.width * 0.5f
                            }
                        val originCenterY =
                            if (!overlayBoundsInRoot.isEmpty) {
                                overlayBoundsInRoot.center.y
                            } else {
                                containerSize.height * 0.5f
                            }

                        val target = welcomeLogoBounds()?.takeUnless { it.isEmpty }
                        val dx: Float
                        val dy: Float
                        val endScaleX: Float
                        val endScaleY: Float
                        if (target != null) {
                            dx = target.center.x - originCenterX
                            dy = target.center.y - originCenterY
                            endScaleX = (target.width / logoWidthPx.coerceAtLeast(1f)).coerceIn(0.35f, 1.5f)
                            endScaleY = (target.height / logoHeightPx.coerceAtLeast(1f)).coerceIn(0.35f, 1.5f)
                        } else {
                            dx = 0f
                            dy = (fallbackTopInsetPx - originCenterY).coerceAtMost(0f)
                            endScaleX = fallbackEndScale
                            endScaleY = fallbackEndScale
                        }

                        val holdBreath =
                            if (phase == OnboardingIntroPhase.Holding) {
                                1f + 0.016f * sin(breathClockSeconds() * 1.6f)
                            } else {
                                1f
                            }
                        val startScale = lerp(holdBreath, 1f, (t * 2.5f).coerceIn(0f, 1f))

                        translationX = lerp(0f, dx, t)
                        translationY = lerp(0f, dy, t)
                        scaleX = lerp(startScale, endScaleX, t)
                        scaleY = lerp(startScale, endScaleY, t)
                    },
            contentAlignment = Alignment.Center,
        ) {
            // Unified 65% white frosted VIBRA wave with live blurred video refracted strictly
            // inside the wave silhouette, smoothly cross-blending into solid white on landing.
            VibraGlassLogoMark(
                width = logoWidthDp,
                height = logoHeightDp,
                solidBlend = { OnboardingIntroMath.logoSolidBlend(zoomProgress()) },
                sharedBlur = activeBlurLayer,
                blurAlpha = { OnboardingIntroMath.logoBlurAlpha(zoomProgress()) },
                solidTargetAlpha = 1f,
            )
        }
    }
}

internal val WelcomeLogoWidthDp: Dp = 68.dp
internal val WelcomeLogoHeightDp: Dp = 47.dp

private val IntroHeroLogoWidthDp: Dp = 132.dp
private val IntroHeroLogoHeightDp: Dp = (132f / VibraLogoGeometry.AspectRatio).dp
