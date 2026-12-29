/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import android.graphics.Paint as AndroidPaint
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.vibra.performance.ArtworkPalettes
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.theme.VibraTheme
import androidx.palette.graphics.Palette
import moe.rukamori.archivetune.ui.theme.PlayerColorExtractor
import androidx.core.graphics.ColorUtils
import kotlin.math.abs

private const val StatsAmbientAgslSource = """
uniform float2 uResolution;
uniform float3 uAccent;
uniform float uIntensity;
uniform float uScroll;

half4 main(float2 fragCoord) {
    float2 uv = fragCoord / max(uResolution, float2(1.0));
    float yShift = uScroll * 0.22;

    // Dual asymmetric radial blooms anchored near the top hero zone.
    float2 p1 = float2(0.24, 0.14 - yShift);
    float2 p2 = float2(0.80, 0.26 - yShift * 0.8);
    float aspect = uResolution.x / max(uResolution.y, 1.0);

    float2 d1 = float2((uv.x - p1.x) * aspect, uv.y - p1.y);
    float2 d2 = float2((uv.x - p2.x) * aspect, uv.y - p2.y);

    float b1 = exp(-dot(d1, d1) * 3.1);
    float b2 = exp(-dot(d2, d2) * 4.4) * 0.58;

    // Smooth vertical dissolution to transparent well before the bottom edge (zero 340 dp seam).
    float verticalMask = smoothstep(1.0, 0.08, uv.y);
    float glow = clamp((b1 + b2) * verticalMask * uIntensity, 0.0, 0.55);

    // Subtle 8-bit OLED dithering to eliminate banding on dark gradients.
    float dither = (fract(sin(dot(fragCoord, float2(12.9898, 78.233))) * 43758.5453) - 0.5) / 255.0;
    float a = clamp(glow + (glow > 0.002 ? dither : 0.0), 0.0, 1.0);
    // Premultiplied alpha SrcOver over PageFrame's unified backdrop == mix(uBack, uAccent, a).
    return half4(clamp(uAccent * a, 0.0, 1.0), a);
}
"""

private val DefaultStatsAccentFallback = Color(0xFF7D8FC7)

/**
 * Process-scoped cache for the compiled AGSL [RuntimeShader] so opening Stats never stalls
 * Frame 0 on Skia shader compilation/linking (used strictly on the UI/RenderThread).
 */
private object StatsAmbientShaderCache {
    private var cachedShader: Any? = null
    private var attempted: Boolean = false

    fun get(): RuntimeShader? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        if (!attempted) {
            attempted = true
            cachedShader = runCatching { RuntimeShader(StatsAmbientAgslSource) }.getOrNull()
        }
        return cachedShader as? RuntimeShader
    }
}

/**
 * Synchronously peeks the harmonized Stats accent color for [artworkUrl] from [ArtworkPalettes]
 * memory cache so `StatsOpeningSeed` and Frame 0 of `StatsFlightOverlay` morph directly into the
 * real artist accent (eliminating any blue-to-accent flash after landing).
 */
fun peekStatsAccentColor(
    artworkUrl: String?,
    backdropColor: Color,
): Color? {
    if (artworkUrl.isNullOrBlank()) return null
    val palette = ArtworkPalettes.peek(artworkUrl) ?: return null
    val base = peekStatsAccentBaseColor(palette) ?: return null
    return playerAccent(base, backdropColor).color
}

/**
 * Extracts and smoothly animates the dominant accent color for the current period's `#1` artwork.
 *
 * Unlike [rememberPlayerAccent], this cleanly resets when [artworkUrl] is null or [hasData] is false
 * (e.g. switching from a populated period to an empty one), and returns a [State] so callers can
 * read `.value` strictly inside `draw` / `graphicsLayer` blocks with 0 recompositions per frame.
 */
private fun peekStatsAccentBaseColor(palette: Palette): Color? =
    vividSwatch(palette.swatches.map { CoverSwatch(Color(it.rgb), it.population) })
        ?: palette.dominantSwatch?.rgb?.let(::Color)

private suspend fun extractStatsAccentBaseColor(palette: Palette): Color? {
    peekStatsAccentBaseColor(palette)?.let { return it }
    val extracted =
        PlayerColorExtractor.extractGradientColors(
            palette = palette,
            fallbackColor = DefaultStatsAccentFallback.toArgb(),
        )
    if (extracted.isEmpty()) return null
    return extracted.map { it.copy(alpha = 1f) }.maxBy { color ->
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(color.toArgb(), hsl)
        hsl[1] * (1f - abs(hsl[2] - 0.5f))
    }
}

@Composable
fun rememberStatsAccentState(
    artworkUrl: String?,
    hasData: Boolean,
    backdropColor: Color = VibraTheme.colors.back,
): State<Color> {
    val context = LocalContext.current
    val fallbackAccent = remember(backdropColor) { playerAccent(DefaultStatsAccentFallback, backdropColor).color }
    val peekedColor =
        remember(artworkUrl, hasData) {
            if (hasData && !artworkUrl.isNullOrBlank()) {
                ArtworkPalettes.peek(artworkUrl)?.let(::peekStatsAccentBaseColor)
            } else {
                null
            }
        }
    var loadedColor by remember { mutableStateOf(peekedColor) }

    LaunchedEffect(artworkUrl, hasData) {
        if (!hasData || artworkUrl.isNullOrBlank()) {
            loadedColor = null
            return@LaunchedEffect
        }
        val palette = ArtworkPalettes.peek(artworkUrl) ?: ArtworkPalettes.load(context, artworkUrl)
        loadedColor = palette?.let { extractStatsAccentBaseColor(it) }
    }

    val effectiveBaseColor =
        when {
            !hasData || artworkUrl.isNullOrBlank() -> null
            peekedColor != null -> peekedColor
            else -> loadedColor
        }

    val targetColor =
        remember(effectiveBaseColor, hasData, backdropColor, fallbackAccent) {
            if (!hasData) {
                fallbackAccent
            } else {
                effectiveBaseColor?.let { playerAccent(it, backdropColor).color } ?: fallbackAccent
            }
        }
    return animateColorAsState(
        targetValue = targetColor,
        animationSpec = VibraMotion.dissolve(),
        label = "statsAmbientAccent",
    )
}

/**
 * Top ambient glow behind Your Stats v2:
 * - Strictly bounded to the top [height] strip (never full-screen `drawRect` in `Canvas`).
 * - **API 33+**: compiles and caches an AGSL [RuntimeShader] in [remember], draws via a cached
 *   native [AndroidPaint] in [drawWithCache], and updates only float uniforms in `onDrawBehind`
 *   (0 allocations/frame, 0 recompositions/frame, anti-banding OLED dither, skips shader completely
 *   when scrolled out of view).
 * - **API < 33 fallback**: caches a single white radial gradient `Brush` + memoized `(argb, ColorFilter)`
 *   inside [drawWithCache] so color transitions cost 0 `Brush` allocations per frame.
 */
@Composable
fun StatsAmbientGlow(
    accentColor: () -> Color,
    glowIntensity: () -> Float,
    scrollProgress: () -> Float,
    modifier: Modifier = Modifier,
    height: Dp = 340.dp,
    backColor: Color = VibraTheme.colors.back,
) {
    val isFullRender = rememberVibraRenderMode() == VibraRenderMode.FULL
    val agslShader =
        remember(isFullRender) {
            if (isFullRender) StatsAmbientShaderCache.get() else null
        }

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(height)
                .clearAndSetSemantics {}
                .drawWithCache {
                    val w = size.width
                    val h = size.height
                    if (w <= 0f || h <= 0f) {
                        return@drawWithCache onDrawBehind {}
                    }

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && agslShader != null) {
                        val nativePaint =
                            AndroidPaint().apply {
                                isAntiAlias = true
                                shader = agslShader
                            }
                        onDrawBehind {
                            val scroll = scrollProgress().coerceIn(0f, 1f)
                            val intensity = (glowIntensity().coerceIn(0f, 1f) * (1f - scroll * 0.85f)).coerceIn(0f, 1f)
                            if (intensity <= 0.002f) {
                                return@onDrawBehind
                            }
                            val c = accentColor()
                            agslShader.setFloatUniform("uResolution", w, h)
                            agslShader.setFloatUniform("uAccent", c.red, c.green, c.blue)
                            agslShader.setFloatUniform("uIntensity", intensity * 0.42f)
                            agslShader.setFloatUniform("uScroll", scroll)
                            drawIntoCanvas { canvas ->
                                canvas.nativeCanvas.drawRect(0f, 0f, w, h, nativePaint)
                            }
                        }
                    } else {
                        val radius = maxOf(w, h) * 0.72f
                        val centerPrimary = Offset(w * 0.28f, h * 0.16f)
                        val centerSecondary = Offset(w * 0.78f, h * 0.28f)
                        val whiteBloomPrimary =
                            Brush.radialGradient(
                                0f to Color.White.copy(alpha = 0.85f),
                                0.55f to Color.White.copy(alpha = 0.28f),
                                1f to Color.Transparent,
                                center = centerPrimary,
                                radius = radius,
                            )
                        val whiteBloomSecondary =
                            Brush.radialGradient(
                                0f to Color.White.copy(alpha = 0.55f),
                                0.6f to Color.White.copy(alpha = 0.16f),
                                1f to Color.Transparent,
                                center = centerSecondary,
                                radius = radius * 0.82f,
                            )
                        var cachedArgb = Int.MIN_VALUE
                        var cachedFilter: ColorFilter? = null

                        onDrawBehind {
                            val scroll = scrollProgress().coerceIn(0f, 1f)
                            val intensity = (glowIntensity().coerceIn(0f, 1f) * (1f - scroll * 0.85f)).coerceIn(0f, 1f)
                            if (intensity <= 0.002f) return@onDrawBehind

                            val c = accentColor()
                            val argb = c.toArgb()
                            val filter =
                                if (argb == cachedArgb && cachedFilter != null) {
                                    cachedFilter
                                } else {
                                    cachedArgb = argb
                                    ColorFilter.tint(c, BlendMode.SrcIn).also { cachedFilter = it }
                                }
                            drawCircle(
                                brush = whiteBloomPrimary,
                                radius = radius,
                                center = centerPrimary,
                                alpha = intensity * 0.34f,
                                colorFilter = filter,
                            )
                            drawCircle(
                                brush = whiteBloomSecondary,
                                radius = radius * 0.82f,
                                center = centerSecondary,
                                alpha = intensity * 0.22f,
                                colorFilter = filter,
                            )
                        }
                    }
                },
    )
}
