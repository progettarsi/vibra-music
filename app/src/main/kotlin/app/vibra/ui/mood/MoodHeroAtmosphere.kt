/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.mood

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import app.vibra.ui.components.VibraRenderMode
import app.vibra.ui.components.rememberVibraRenderMode
import app.vibra.ui.theme.VibraTheme

/**
 * Pure-GPU Hero ambient glow backdrop for Mood pages (0 redraws in idle, 0 live `.blur()`,
 * 0 per-frame allocations):
 * - **Android 13+ (API 33+)**: single-pass AGSL [RuntimeShader] cached in `remember`/`drawWithCache`
 *   rendering a soft dual-lobe mood glow with subtle anti-banding dither dissolving into `backColor`.
 * - **Android < 13 (API < 33)**: pre-baked Canvas radial & vertical gradients cached in `drawWithCache`
 *   with draw-phase vertical parallax.
 */
@Composable
fun MoodHeroAtmosphere(
    baseColor: Color,
    highlightColor: Color,
    heroHeight: Dp,
    scrollProgress: () -> Float,
    pullProgress: () -> Float,
    modifier: Modifier = Modifier,
    backColor: Color = VibraTheme.colors.back,
) {
    val isFullRender = rememberVibraRenderMode() == VibraRenderMode.FULL
    if (isFullRender && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        MoodHeroAtmosphereAgsl(
            baseColor = baseColor,
            highlightColor = highlightColor,
            backColor = backColor,
            heroHeight = heroHeight,
            scrollProgress = scrollProgress,
            pullProgress = pullProgress,
            modifier = modifier,
        )
    } else {
        MoodHeroAtmosphereCanvasFallback(
            baseColor = baseColor,
            highlightColor = highlightColor,
            backColor = backColor,
            heroHeight = heroHeight,
            scrollProgress = scrollProgress,
            pullProgress = pullProgress,
            modifier = modifier,
        )
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun MoodHeroAtmosphereAgsl(
    baseColor: Color,
    highlightColor: Color,
    backColor: Color,
    heroHeight: Dp,
    scrollProgress: () -> Float,
    pullProgress: () -> Float,
    modifier: Modifier = Modifier,
) {
    val shader = remember { MoodAtmosphereAgslShader.create() }
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(heroHeight)
                .clearAndSetSemantics {}
                .drawWithCache {
                    val brush = ShaderBrush(shader)
                    val w = size.width.coerceAtLeast(1f)
                    val h = size.height.coerceAtLeast(1f)
                    shader.setFloatUniform("uResolution", w, h)
                    shader.setFloatUniform("uBaseColor", baseColor.red, baseColor.green, baseColor.blue)
                    shader.setFloatUniform("uHighlightColor", highlightColor.red, highlightColor.green, highlightColor.blue)
                    shader.setFloatUniform("uBackColor", backColor.red, backColor.green, backColor.blue)
                    onDrawBehind {
                        val t = scrollProgress().coerceIn(0f, 1f)
                        val pull = pullProgress().coerceIn(0f, 1.5f)
                        shader.setFloatUniform("uScroll", t)
                        shader.setFloatUniform("uPull", pull)
                        drawRect(brush = brush)
                    }
                },
    )
}

@Composable
private fun MoodHeroAtmosphereCanvasFallback(
    baseColor: Color,
    highlightColor: Color,
    backColor: Color,
    heroHeight: Dp,
    scrollProgress: () -> Float,
    pullProgress: () -> Float,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(heroHeight)
                .clearAndSetSemantics {}
                .drawWithCache {
                    val w = size.width.coerceAtLeast(1f)
                    val h = size.height.coerceAtLeast(1f)
                    val primaryCenter = Offset(w * 0.72f, h * 0.34f)
                    val primaryRadius = maxOf(w, h) * 0.78f
                    val secondaryCenter = Offset(w * 0.24f, h * 0.48f)
                    val secondaryRadius = maxOf(w, h) * 0.56f

                    val primaryBrush =
                        Brush.radialGradient(
                            0.00f to baseColor.copy(alpha = 0.52f),
                            0.46f to baseColor.copy(alpha = 0.24f),
                            0.82f to baseColor.copy(alpha = 0.05f),
                            1.00f to Color.Transparent,
                            center = primaryCenter,
                            radius = primaryRadius,
                        )
                    val highlightBrush =
                        Brush.radialGradient(
                            0.00f to highlightColor.copy(alpha = 0.30f),
                            0.48f to highlightColor.copy(alpha = 0.10f),
                            1.00f to Color.Transparent,
                            center = secondaryCenter,
                            radius = secondaryRadius,
                        )
                    val bottomFade =
                        Brush.verticalGradient(
                            0.00f to Color.Transparent,
                            0.52f to Color.Transparent,
                            0.84f to backColor.copy(alpha = 0.78f),
                            1.00f to backColor,
                        )
                    onDrawBehind {
                        val t = scrollProgress().coerceIn(0f, 1f)
                        val pull = pullProgress().coerceIn(0f, 1.5f)
                        val glowAlpha = (1f - t * 0.88f).coerceIn(0f, 1f)
                        val shiftY = -t * h * 0.22f + pull * h * 0.06f
                        drawRect(backColor)
                        if (glowAlpha > 0.005f) {
                            withTransform({
                                translate(top = shiftY)
                            }) {
                                drawCircle(brush = primaryBrush, radius = primaryRadius, center = primaryCenter, alpha = glowAlpha)
                                drawCircle(brush = highlightBrush, radius = secondaryRadius, center = secondaryCenter, alpha = glowAlpha)
                            }
                        }
                        drawRect(brush = bottomFade)
                    }
                },
    )
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private object MoodAtmosphereAgslShader {
    private const val SOURCE =
        """
        uniform float2 uResolution;
        uniform float3 uBaseColor;
        uniform float3 uHighlightColor;
        uniform float3 uBackColor;
        uniform float uScroll;
        uniform float uPull;

        half4 main(float2 fragCoord) {
            float2 uv = fragCoord / max(uResolution, float2(1.0));
            float aspect = uResolution.x / max(uResolution.y, 1.0);
            float parallax = uScroll * 0.24 - uPull * 0.06;

            float2 p1 = float2((uv.x - 0.72) * aspect, (uv.y - 0.34 + parallax));
            float d1 = length(p1);
            float lobe1 = exp(-d1 * d1 * 2.55) * 0.56;

            float2 p2 = float2((uv.x - 0.22) * aspect, (uv.y - 0.44 + parallax * 0.8));
            float d2 = length(p2);
            float lobe2 = exp(-d2 * d2 * 3.4) * 0.30;

            float fadeOut = clamp(1.0 - uScroll * 0.88, 0.0, 1.0);
            float bottomMask = 1.0 - smoothstep(0.56, 0.99, uv.y);
            float topSoft = smoothstep(-0.08, 0.14, uv.y);
            float mask = fadeOut * bottomMask * topSoft;

            float3 glow = uBaseColor * lobe1 + uHighlightColor * lobe2;
            float3 col = uBackColor + glow * mask;

            // Subtle 8-bit OLED anti-banding dither (zero temporal noise -> 0 idle redraws)
            float dither = (fract(sin(dot(fragCoord, float2(12.9898, 78.233))) * 43758.5453) - 0.5) / 255.0;
            col = clamp(col + dither, 0.0, 1.0);
            return half4(half3(col), 1.0);
        }
        """

    fun create(): RuntimeShader = RuntimeShader(SOURCE)
}
