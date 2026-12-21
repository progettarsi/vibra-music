/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import app.vibra.ui.motion.ambientMotionAllowed
import android.graphics.Bitmap
import android.os.Build
import android.util.LruCache
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.ColorUtils
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.toPath
import app.vibra.ui.theme.MoodTone
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme
import androidx.palette.graphics.Palette
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.LiquidSpeed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import app.vibra.ui.motion.rememberReducedMotion
import moe.rukamori.archivetune.ui.theme.PlayerColorExtractor

/*
 * ─────────────────────────────────────────────────────────────────────────────────────
 *  ATMOSPHERE — soft colour fields derived from artwork
 * ─────────────────────────────────────────────────────────────────────────────────────
 *
 *  Apple Music paints its player with a slowly moving wash of the cover's colours rather
 *  than a blurred photo. Vibra reproduces the idea with plain radial gradients:
 *    • the cover's palette (engine PlayerColorExtractor) gives 2‥4 colours;
 *    • each colour becomes a very large radial blob; the blobs drift on slow, out-of-phase
 *      orbits, so the field breathes without ever showing a recognisable shape;
 *    • on Android 12+ a tiny, heavily blurred copy of the cover adds texture. Its blur is
 *      *unbounded* (BlurredEdgeTreatment.Unbounded) — the bounded default is what produced
 *      the hard "box" edges of the first implementation.
 *  Radial gradients are soft by construction, so the effect is identical on every API level
 *  and costs one draw pass.
 * ─────────────────────────────────────────────────────────────────────────────────────
 */

/**
 * Palette of an artwork, cross-faded quickly when the track changes.
 *
 * Colours only ever come from a cover: while the next cover's palette is being extracted,
 * the previous one is held (the engine helper briefly reports a theme-coloured
 * placeholder, which used to tint the player with the app colour between two tracks).
 */
@Composable
fun rememberArtworkColors(url: String?, fallback: Color = MaterialTheme.colorScheme.primaryContainer): List<Color> {
    val extracted = rememberArtworkGradient(thumbnailUrl = url, fallbackColor = fallback)
    val pending = extracted.size == 2 && extracted[0] == fallback && extracted[1] == fallback.copy(alpha = 0.5f)
    val nonPending = remember(extracted, pending) { if (!pending) extracted.map { it.copy(alpha = 1f) } else null }
    val held = remember { arrayOfNulls<List<Color>>(1) }
    SideEffect {
        if (nonPending != null) held[0] = nonPending
    }
    val base = nonPending ?: held[0] ?: listOf(fallback)
    val spec = Liquid.effects<Color>(LiquidSpeed.Fast)
    val c0 by animateColorAsState(base.getOrElse(0) { fallback }, spec, label = "atmosphere0")
    val c1 by animateColorAsState(base.getOrElse(1) { c0 }, spec, label = "atmosphere1")
    val c2 by animateColorAsState(base.getOrElse(2) { lerp(c0, c1, 0.5f) }, spec, label = "atmosphere2")
    return listOf(c0, c1, c2)
}

/**
 * Accent for controls drawn on an artwork backdrop: the most colourful colour of
 * [colors], lifted to a light tone so it reads on the dimmed field (filled play button,
 * active toggles, progress). [ArtworkAccent.on] is the matching dark content colour.
 */
fun artworkAccent(colors: List<Color>): ArtworkAccent {
    val hsl = FloatArray(3)
    val vivid =
        colors.maxBy { color ->
            ColorUtils.colorToHSL(color.toArgb(), hsl)
            hsl[1] * (1f - abs(hsl[2] - 0.5f))
        }
    return artworkAccent(vivid)
}

/** The accent made from one cover colour: its hue, lifted to a light tone; see [artworkAccent]. */
fun artworkAccent(vivid: Color): ArtworkAccent {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(vivid.toArgb(), hsl)
    val saturation = hsl[1].coerceAtMost(0.78f)
    val accent = Color(ColorUtils.HSLToColor(floatArrayOf(hsl[0], saturation, hsl[2].coerceIn(0.74f, 0.86f))))
    val on = Color(ColorUtils.HSLToColor(floatArrayOf(hsl[0], saturation, 0.14f)))
    return ArtworkAccent(accent, on)
}

/**
 * Rich, luminous mid-tone accent for the redesigned Player controls (Play/Pause cookie,
 * active Like/Shuffle/Repeat/Timer buttons, wavy SeekBar). Guarantees strong visual contrast
 * (>= 3.2:1) against [backdropColor] so active controls never blend into the background, while
 * pairing with crisp white or deep ink for high-contrast glyphs.
 */
fun playerAccent(
    vivid: Color,
    backdropColor: Color = VibraNoir.Back,
): ArtworkAccent {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(vivid.toArgb(), hsl)
    val hue = hsl[0]
    val saturation = hsl[1].coerceIn(0f, 0.78f)
    val initialLightness =
        if (saturation < 0.12f) {
            hsl[2].coerceIn(0.54f, 0.72f)
        } else {
            hsl[2].coerceIn(0.46f, 0.66f)
        }

    val bgArgb = backdropColor.copy(alpha = 1f).toArgb()
    val bgLum = ColorUtils.calculateLuminance(bgArgb)
    var candidateL = initialLightness
    var candidateInt = ColorUtils.HSLToColor(floatArrayOf(hue, saturation, candidateL))
    var contrast = ColorUtils.calculateContrast(candidateInt, bgArgb)

    // Deterministically lift or deepen lightness until accent clearly separates from backdrop.
    if (contrast < 3.2) {
        val step = if (bgLum < 0.35) 0.04f else -0.04f
        var steps = 0
        while (contrast < 3.2 && steps < 14) {
            candidateL = (candidateL + step).coerceIn(0.18f, 0.88f)
            candidateInt = ColorUtils.HSLToColor(floatArrayOf(hue, saturation.coerceAtLeast(0.18f), candidateL))
            contrast = ColorUtils.calculateContrast(candidateInt, bgArgb)
            steps++
        }
        // Final fallback if backdrop is mid-grey and same-hue saturation still lacks separation.
        if (contrast < 3.0) {
            candidateInt = if (bgLum < 0.35) 0xFFEAEAF0.toInt() else 0xFF1A1A22.toInt()
        }
    }

    val accent = Color(candidateInt)
    val whiteContrast = ColorUtils.calculateContrast(0xFFFFFFFF.toInt(), candidateInt)
    val darkContrast = ColorUtils.calculateContrast(0xFF14141A.toInt(), candidateInt)
    val on = if (whiteContrast >= 3.0 || whiteContrast >= darkContrast) Color.White else Color(0xFF14141A)
    return ArtworkAccent(accent, on)
}

private fun peekPlayerAccentBase(palette: androidx.palette.graphics.Palette): Color? =
    vividSwatch(palette.swatches.map { CoverSwatch(Color(it.rgb), it.population) })

private suspend fun extractPlayerAccentBase(
    palette: androidx.palette.graphics.Palette,
    fallback: Color,
): Color? {
    val vivid = peekPlayerAccentBase(palette)
    if (vivid != null) return vivid
    val extracted =
        PlayerColorExtractor.extractGradientColors(
            palette = palette,
            fallbackColor = fallback.toArgb(),
        )
    return if (extracted.isNotEmpty()) {
        extracted.map { it.copy(alpha = 1f) }.maxBy { color ->
            val hsl = FloatArray(3)
            ColorUtils.colorToHSL(color.toArgb(), hsl)
            hsl[1] * (1f - abs(hsl[2] - 0.5f))
        }
    } else {
        null
    }
}

@Composable
fun rememberPlayerAccent(
    url: String?,
    backdropColor: Color = VibraTheme.colors.back,
): ArtworkAccent {
    val context = LocalContext.current
    val fallback = Color(0xFF8C9FD1)
    val fallbackAccent = remember(backdropColor) { playerAccent(fallback, backdropColor) }
    var baseColor by remember {
        mutableStateOf(
            url?.let { app.vibra.performance.ArtworkPalettes.peek(it) }?.let(::peekPlayerAccentBase),
        )
    }
    LaunchedEffect(url) {
        if (url == null) return@LaunchedEffect
        val palette =
            app.vibra.performance.ArtworkPalettes.peek(url)
                ?: app.vibra.performance.ArtworkPalettes.load(context, url)
                ?: return@LaunchedEffect
        baseColor = extractPlayerAccentBase(palette, fallback)
    }
    val target = remember(baseColor, backdropColor) { baseColor?.let { playerAccent(it, backdropColor) } ?: fallbackAccent }
    val spec = Liquid.effects<Color>(LiquidSpeed.Fast)
    val color by animateColorAsState(target.color, spec, label = "playerAccent")
    val on by animateColorAsState(target.on, spec, label = "playerAccentOn")
    return ArtworkAccent(color, on)
}

private val PreBakedArtworkBlurCache = LruCache<String, ImageBitmap>(12)
private val ForYouMosaicBlurCache = LruCache<String, ImageBitmap>(4)

internal fun trimPreBakedBlurCaches() {
    PreBakedArtworkBlurCache.evictAll()
    ForYouMosaicBlurCache.evictAll()
}

@Composable
internal fun rememberPreBakedBlurredArtwork(
    url: String?,
    radius: Int,
    sizePx: Int = 96,
): ImageBitmap? {
    val cleaned = url?.trim()?.takeIf { it.isNotEmpty() }
    val clampedRadius = radius.coerceIn(1, 32)
    val cacheKey = if (cleaned != null) "$cleaned|$sizePx|$clampedRadius" else null
    val context = LocalContext.current
    var bitmap by remember(cacheKey) {
        mutableStateOf(cacheKey?.let { PreBakedArtworkBlurCache.get(it) })
    }
    LaunchedEffect(cacheKey) {
        if (cacheKey == null || cleaned == null) {
            bitmap = null
            return@LaunchedEffect
        }
        PreBakedArtworkBlurCache.get(cacheKey)?.let { cached ->
            bitmap = cached
            return@LaunchedEffect
        }
        val appContext = context.applicationContext
        val baked =
            withContext(Dispatchers.Default) {
                try {
                    val loader = SingletonImageLoader.get(appContext)
                    val request =
                        ImageRequest.Builder(appContext)
                            .data(cleaned)
                            .size(sizePx, sizePx)
                            .allowHardware(false)
                            .build()
                    val result = loader.execute(request) as? SuccessResult ?: return@withContext null
                    val raw = result.image.toBitmap()
                    val scaled =
                        if (raw.width == sizePx && raw.height == sizePx) {
                            raw
                        } else {
                            Bitmap.createScaledBitmap(raw, sizePx, sizePx, true)
                        }
                    val mutable =
                        if (scaled.config == Bitmap.Config.ARGB_8888 && scaled.isMutable) {
                            scaled
                        } else {
                            scaled.copy(Bitmap.Config.ARGB_8888, true).also {
                                if (scaled !== raw) scaled.recycle()
                            }
                        }
                    applyStackBlur(mutable, clampedRadius)
                    mutable.asImageBitmap().apply { prepareToDraw() }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    null
                }
            }
        if (baked != null) {
            PreBakedArtworkBlurCache.put(cacheKey, baked)
            bitmap = baked
        }
    }
    return bitmap
}

@Composable
internal fun rememberPreBakedBlurredMosaic(
    urls: List<String>,
    radius: Int = 14,
    widthPx: Int = 288,
    heightPx: Int = 196,
    tiltDeg: Float = -8f,
    overscan: Float = 1.35f,
): ImageBitmap? {
    val cleanedUrls = remember(urls) { urls.map { it.trim() }.filter { it.isNotEmpty() }.take(6) }
    val clampedRadius = radius.coerceIn(1, 32)
    val cacheKey =
        if (cleanedUrls.isNotEmpty()) {
            cleanedUrls.joinToString("|") + "|$widthPx|$heightPx|$clampedRadius"
        } else {
            null
        }
    val context = LocalContext.current
    var bitmap by remember(cacheKey) {
        mutableStateOf(cacheKey?.let { ForYouMosaicBlurCache.get(it) })
    }
    LaunchedEffect(cacheKey) {
        if (cacheKey == null || cleanedUrls.isEmpty()) {
            bitmap = null
            return@LaunchedEffect
        }
        ForYouMosaicBlurCache.get(cacheKey)?.let { cached ->
            bitmap = cached
            return@LaunchedEffect
        }
        val appContext = context.applicationContext
        val baked =
            withContext(Dispatchers.Default) {
                try {
                    val loader = SingletonImageLoader.get(appContext)
                    val covers =
                        coroutineScope {
                            cleanedUrls
                                .map { coverUrl ->
                                    async {
                                        try {
                                            val request =
                                                ImageRequest.Builder(appContext)
                                                    .data(coverUrl)
                                                    .size(112, 112)
                                                    .allowHardware(false)
                                                    .build()
                                            val result = loader.execute(request) as? SuccessResult
                                                ?: return@async null
                                            result.image.toBitmap().copy(Bitmap.Config.ARGB_8888, false)
                                        } catch (ce: CancellationException) {
                                            throw ce
                                        } catch (_: Throwable) {
                                            null
                                        }
                                    }
                                }.awaitAll()
                                .filterNotNull()
                        }
                    if (covers.isEmpty()) return@withContext null
                    val composite = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
                    val canvas = android.graphics.Canvas(composite)
                    canvas.drawColor(android.graphics.Color.BLACK)
                    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
                    canvas.save()
                    canvas.rotate(tiltDeg, widthPx * 0.5f, heightPx * 0.5f)
                    canvas.scale(overscan, overscan, widthPx * 0.5f, heightPx * 0.5f)
                    val rows = 2
                    val cols = 3
                    val cellW = widthPx.toFloat() / cols
                    val cellH = heightPx.toFloat() / rows
                    var idx = 0
                    for (r in 0 until rows) {
                        for (c in 0 until cols) {
                            val src = covers[idx % covers.size]
                            val dst = android.graphics.RectF(c * cellW, r * cellH, (c + 1) * cellW, (r + 1) * cellH)
                            canvas.drawBitmap(src, null, dst, paint)
                            idx++
                        }
                    }
                    canvas.restore()
                    covers.forEach { it.recycle() }
                    applyStackBlur(composite, clampedRadius)
                    composite.asImageBitmap().apply { prepareToDraw() }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    null
                }
            }
        if (baked != null) {
            ForYouMosaicBlurCache.put(cacheKey, baked)
            bitmap = baked
        }
    }
    return bitmap
}

/** See [artworkAccent]. */
@Immutable
data class ArtworkAccent(
    val color: Color,
    val on: Color,
)

/**
 * The accent of the cover at [url], read from the cover's own colours: the most colourful one
 * that covers a visible part of it ([vividSwatch]). The backdrop's palette turns a cover with a
 * neutral background (black, white, a grey wall) into greys, which would grey the controls too;
 * a red jacket on a white cover still colours them here. Only a cover with no colour at all
 * falls back to that palette. The previous cover's accent is held while the next one is read.
 */
@Composable
fun rememberArtworkAccent(url: String?): ArtworkAccent {
    val context = LocalContext.current
    val fallback = MaterialTheme.colorScheme.primaryContainer
    val fallbackAccent = remember(fallback) { artworkAccent(fallback) }
    // Held across track changes so controls never flash back to the app theme while loading.
    var resolved by remember { mutableStateOf<ArtworkAccent?>(null) }
    LaunchedEffect(url, fallback) {
        if (url == null) return@LaunchedEffect
        val palette = app.vibra.performance.ArtworkPalettes.load(context, url) ?: return@LaunchedEffect
        val vivid = vividSwatch(palette.swatches.map { CoverSwatch(Color(it.rgb), it.population) })
        resolved =
            if (vivid != null) {
                artworkAccent(vivid)
            } else {
                val extracted =
                    PlayerColorExtractor.extractGradientColors(
                        palette = palette,
                        fallbackColor = fallback.toArgb(),
                    )
                if (extracted.isNotEmpty()) {
                    artworkAccent(extracted.map { it.copy(alpha = 1f) })
                } else {
                    null
                }
            }
    }
    val target = resolved ?: fallbackAccent
    val spec = Liquid.effects<Color>(LiquidSpeed.Fast)
    val color by animateColorAsState(target.color, spec, label = "accent")
    val on by animateColorAsState(target.on, spec, label = "accentOn")
    return ArtworkAccent(color, on)
}

/** One colour of a cover and how many of its pixels have it. */
@Immutable
data class CoverSwatch(
    val color: Color,
    val population: Int,
)

/**
 * The cover colour the controls take: the most colourful of [swatches] (saturated and neither
 * near black nor near white) among those that cover at least a small part of the cover, so a
 * speck of colour does not win. Null when no swatch has colour.
 */
fun vividSwatch(swatches: List<CoverSwatch>): Color? {
    val total = swatches.sumOf { it.population }.coerceAtLeast(1)
    return swatches
        .filter { it.population >= total * MinAccentShare && hslSaturation(it.color) >= MinAccentSaturation }
        .maxByOrNull {
            val lightness = hslLightness(it.color)
            hslSaturation(it.color) * (1f - abs(lightness - 0.5f) * 2f) * sqrt(it.population.toFloat() / total)
        }
        ?.color
}

private fun hslLightness(color: Color) = (maxOf(color.red, color.green, color.blue) + minOf(color.red, color.green, color.blue)) / 2f

private fun hslSaturation(color: Color): Float {
    val max = maxOf(color.red, color.green, color.blue)
    val min = minOf(color.red, color.green, color.blue)
    val lightness = (max + min) / 2f
    return if (max == min) 0f else (max - min) / (1f - abs(2f * lightness - 1f)).coerceAtLeast(0.0001f)
}

/** A swatch must cover this share of the cover to colour the controls. */
private const val MinAccentShare = 0.02f

/** Below this saturation a swatch counts as grey. */
private const val MinAccentSaturation = 0.25f

/**
 * Full-bleed moving colour field for a cover (player backdrop, For You card).
 *
 * @param dim 0‥1 darkening applied over the field for text legibility.
 * @param moving drift the blobs. Off by default: the drift redraws the surface (and
 *        re-applies the texture blur) on every frame, for as long as it is on screen.
 * @param textureBlur blur of the cover texture (Android 12+); smaller keeps it recognisable.
 */
@Composable
fun ArtworkAtmosphere(
    url: String?,
    modifier: Modifier = Modifier,
    dim: Float = 0.38f,
    moving: Boolean = false,
    textureAlpha: Float = 0.45f,
    textureBlur: Dp = 72.dp,
) {
    val colors = rememberArtworkColors(url)
    val drift = rememberDrift(moving && ambientMotionAllowed)
    val base = MaterialTheme.colorScheme.background
    Box(
        modifier =
            modifier.drawWithCache {
                val w = size.width
                val h = size.height
                val radius = max(w, h) * 0.75f
                val baseFill = lerp(colors[0], base, 0.55f)
                val b0 = if (radius > 0f) atmosphereBlobBrush(colors[0], radius) else null
                val b1 = if (radius > 0f) atmosphereBlobBrush(colors[1 % colors.size], radius) else null
                val b2 = if (radius > 0f) atmosphereBlobBrush(colors[2 % colors.size], radius) else null
                onDrawBehind {
                    drawRect(baseFill)
                    if (b0 != null && b1 != null && b2 != null) {
                        val turn = drift.value * 2f * PI.toFloat()
                        translate(
                            left = w * (0.25f + 0.12f * cos(turn)),
                            top = h * (0.22f + 0.08f * sin(turn)),
                        ) {
                            drawCircle(brush = b0, radius = radius, center = Offset.Zero)
                        }
                        translate(
                            left = w * (0.82f + 0.10f * sin(turn + 2.1f)),
                            top = h * (0.45f + 0.10f * cos(turn + 2.1f)),
                        ) {
                            drawCircle(brush = b1, radius = radius, center = Offset.Zero)
                        }
                        translate(
                            left = w * (0.35f + 0.14f * cos(turn + 4.2f)),
                            top = h * (0.85f + 0.06f * sin(turn + 4.2f)),
                        ) {
                            drawCircle(brush = b2, radius = radius, center = Offset.Zero)
                        }
                    }
                }
            },
    ) {
        val isFullRender = rememberVibraRenderMode() == VibraRenderMode.FULL
        if (isFullRender && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && url != null && textureAlpha > 0f) {
            val blurRadius = (textureBlur.value * 0.25f).roundToInt().coerceIn(8, 28)
            val blurredTexture = rememberPreBakedBlurredArtwork(url = url, radius = blurRadius, sizePx = 96)
            if (blurredTexture != null) {
                Image(
                    bitmap = blurredTexture,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = textureAlpha
                                scaleX = 1.5f
                                scaleY = 1.5f
                            },
                )
            }
        }
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind { drawRect(Color.Black.copy(alpha = dim)) },
        )
    }
}

/**
 * Soft coloured halo behind hero covers: the cover's colours as radial light spilling
 * [spread] beyond the cover on every side. Place it behind the cover in the same Box,
 * matching the cover's size; it draws outside its own bounds and never clips.
 */
@Composable
fun ArtworkGlow(
    url: String?,
    modifier: Modifier = Modifier,
    spread: Dp = 56.dp,
    alpha: Float = 0.55f,
    visibility: () -> Float = { 1f },
) {
    val colors = rememberArtworkColors(url, fallback = Color.Transparent)
    val animationsDisabled = rememberReducedMotion()
    val reveal = remember { Animatable(if (animationsDisabled) 1f else 0f) }
    val spec = Liquid.effects<Float>(LiquidSpeed.Fast)
    LaunchedEffect(animationsDisabled, spec) {
        if (animationsDisabled) reveal.snapTo(1f) else reveal.animateTo(1f, spec)
    }
    Box(
        modifier =
            modifier.drawWithCache {
                val reach = spread.toPx()
                val radius = max(size.width, size.height) / 2f + reach
                if (radius <= 0f) {
                    return@drawWithCache onDrawBehind {}
                }
                val centre = Offset(size.width / 2f, size.height / 2f)
                val c0 = colors[0]
                val c1 = colors[1]
                val c2 = colors[2]
                val p0 = centre + Offset(-size.width * 0.12f, -size.height * 0.08f)
                val p1 = centre + Offset(size.width * 0.14f, size.height * 0.1f)
                val p2 = centre + Offset(0f, size.height * 0.16f)
                val b0 = glowBlobBrush(c0, p0, radius)
                val b1 = glowBlobBrush(c1, p1, radius)
                val b2 = glowBlobBrush(c2, p2, radius)
                onDrawBehind {
                    val strength = alpha * reveal.value.coerceIn(0f, 1f) * visibility()
                    if (strength <= 0f) return@onDrawBehind
                    val o0 = (strength * c0.alpha).coerceIn(0f, 1f)
                    if (o0 > 0f) drawCircle(brush = b0, radius = radius, center = p0, alpha = o0)
                    val o1 = (strength * c1.alpha).coerceIn(0f, 1f)
                    if (o1 > 0f) drawCircle(brush = b1, radius = radius, center = p1, alpha = o1)
                    val o2 = (strength * c2.alpha).coerceIn(0f, 1f)
                    if (o2 > 0f) drawCircle(brush = b2, radius = radius, center = p2, alpha = o2)
                }
            },
    )
}

/**
 * The backdrop of a mood page: the mood's shape in its colours, large, blurred and drifting
 * slowly, under the faint outlines of the profile wallpaper. It fades into the page before
 * the content below it. Below Android 12 there is no blur, so soft round washes stand in.
 */
@Composable
fun MoodAtmosphere(
    polygon: RoundedPolygon,
    tone: MoodTone,
    modifier: Modifier = Modifier,
) {
    val background = MaterialTheme.colorScheme.background
    BoxWithConstraints(modifier = modifier.fillMaxWidth().height(MoodAtmosphereHeight).clipToBounds()) {
        // Placed for a 390 dp phone and scaled with the width, so tablets keep the composition.
        val unit = maxWidth / 390f
        val bright = listOf(tone.bright, tone.middle, tone.deep)
        val deep = listOf(tone.deep, tone.middle, tone.bright)
        MoodBlob(polygon, bright, side = unit * 400, x = unit * -110, y = unit * -90, alpha = 0.72f, drift = Offset(46f, 34f), driftMs = 21_000, turnMs = 140_000)
        MoodBlob(polygon, deep, side = unit * 300, x = unit * 190, y = unit * 150, alpha = 0.55f, drift = Offset(-40f, -26f), driftMs = 27_000, turnMs = -180_000)
        MoodBlob(polygon, bright, side = unit * 170, x = unit * 10, y = unit * 380, alpha = 0.55f, drift = Offset(30f, -40f), driftMs = 17_000, turnMs = 140_000, blur = 28.dp)
        ShapeWallpaper(polygon = polygon, color = tone.accent.copy(alpha = 0.14f), modifier = Modifier.fillMaxWidth().height(MoodWallpaperHeight))
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(MoodFadeHeight)
                .background(Brush.verticalGradient(0f to Color.Transparent, 0.55f to background.copy(alpha = 0.75f), 1f to background)),
        )
    }
}

/**
 * One blurred shape. Only the outer layer moves: the blurred layer inside it is drawn once
 * and reused, so the drift costs no blur per frame.
 *
 * @param drift how far it wanders, in dp; it goes out and comes back once per [driftMs].
 * @param turnMs one revolution; negative turns the other way.
 */
@Composable
private fun MoodBlob(
    polygon: RoundedPolygon,
    colors: List<Color>,
    side: Dp,
    x: Dp,
    y: Dp,
    alpha: Float,
    drift: Offset,
    driftMs: Int,
    turnMs: Int,
    blur: Dp = 46.dp,
) {
    val moving = ambientMotionAllowed && LocalChromeBlurEnabled.current && rememberVibraRenderMode() == VibraRenderMode.FULL
    val wander = rememberDrift(moving, driftMs)
    val turn = rememberDrift(moving, abs(turnMs))
    val direction = if (turnMs < 0) -1f else 1f
    Box(
        Modifier
            .offset(x, y)
            .size(side)
            .clearAndSetSemantics {}
            .graphicsLayer {
                val wave = (1f - cos(wander.value * 2f * PI.toFloat())) / 2f
                translationX = drift.x.dp.toPx() * wave
                translationY = drift.y.dp.toPx() * wave
                rotationZ = turn.value * 360f * direction
            }.drawWithCache {
                val primary = colors.firstOrNull() ?: Color.Transparent
                val secondary = colors.getOrElse(1) { primary }
                val radius = size.maxDimension * 0.62f
                val soft =
                    Brush.radialGradient(
                        0.0f to primary.copy(alpha = primary.alpha * 0.92f),
                        0.38f to secondary.copy(alpha = secondary.alpha * 0.68f),
                        0.72f to secondary.copy(alpha = secondary.alpha * 0.22f),
                        1.0f to Color.Transparent,
                        center = Offset(size.width * 0.5f, size.height * 0.5f),
                        radius = radius,
                    )
                onDrawBehind {
                    drawCircle(brush = soft, radius = radius, alpha = alpha)
                }
            },
    )
}

/**
 * Wallpaper: large, faint outlines of a shape that drift and turn very slowly (one
 * revolution every few minutes), so a page feels alive without distracting.
 */
@Composable
fun ShapeWallpaper(
    polygon: RoundedPolygon,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val path = remember(polygon) { polygon.toPath().asComposePath() }
    val moving = ambientMotionAllowed && LocalChromeBlurEnabled.current && rememberVibraRenderMode() == VibraRenderMode.FULL
    val turn =
        if (!moving) {
            null
        } else {
            rememberInfiniteTransition(label = "wallpaper").animateFloat(
                initialValue = 0f,
                targetValue = 360f,
                animationSpec = infiniteRepeatable(tween(180_000, easing = LinearEasing), RepeatMode.Restart),
                label = "wallpaperTurn",
            )
        }
    // (x, y, size) as fractions of the width — follows the Figma blob placement.
    val placements = remember { listOf(Triple(-0.12f, -0.1f, 0.42f), Triple(0.78f, 0.62f, 0.26f), Triple(0.8f, -0.04f, 0.3f), Triple(-0.06f, 0.62f, 0.34f)) }
    Box(
        modifier =
            modifier.drawWithCache {
                val stroke = Stroke(width = 3.dp.toPx())
                val scaledPaths =
                    Array(placements.size) { index ->
                        val side = size.width * placements[index].third
                        val matrix = Matrix().apply { scale(side, side) }
                        androidx.compose.ui.graphics.Path().apply {
                            addPath(path)
                            transform(matrix)
                        }
                    }
                onDrawBehind {
                    val angle = turn?.value ?: 0f
                    for (index in placements.indices) {
                        val (fx, fy, fs) = placements[index]
                        val side = size.width * fs
                        translate(left = size.width * fx, top = size.width * fy) {
                            rotate(degrees = if (index % 2 == 0) angle else -angle, pivot = Offset(side / 2f, side / 2f)) {
                                drawPath(scaledPaths[index], color = color, style = stroke)
                            }
                        }
                    }
                }
            },
    )
}

private val MoodAtmosphereHeight = 600.dp
private val MoodWallpaperHeight = 380.dp
private val MoodFadeHeight = 300.dp

/** Slow 0‥1 phase; a still value when [moving] is false. */
@Composable
private fun rememberDrift(
    moving: Boolean,
    periodMs: Int = DriftPeriodMs,
): State<Float> {
    if (!moving) return remember { mutableFloatStateOf(0.18f) }
    val transition = rememberInfiniteTransition(label = "atmosphereDrift")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(periodMs, easing = LinearEasing), RepeatMode.Restart),
        label = "atmosphereDriftPhase",
    )
}

private fun atmosphereBlobBrush(
    color: Color,
    radius: Float,
): Brush =
    Brush.radialGradient(
        0f to color.copy(alpha = 0.85f),
        0.6f to color.copy(alpha = 0.3f),
        1f to Color.Transparent,
        center = Offset.Zero,
        radius = radius,
    )

private fun glowBlobBrush(
    color: Color,
    centre: Offset,
    radius: Float,
): Brush =
    Brush.radialGradient(
        0f to color.copy(alpha = 1f),
        0.55f to color.copy(alpha = 0.45f),
        1f to Color.Transparent,
        center = centre,
        radius = radius,
    )

private const val DriftPeriodMs = 26_000

/** Extracts a cached 2+ color gradient from an artwork URL for atmosphere/editorial surfaces. */
@Composable
fun rememberArtworkGradient(
    thumbnailUrl: String?,
    fallbackColor: Color = MaterialTheme.colorScheme.surfaceVariant,
): List<Color> {
    val context = LocalContext.current
    val fallbackList = remember(fallbackColor) { listOf(fallbackColor, fallbackColor.copy(alpha = 0.5f)) }
    val initialColors =
        remember(thumbnailUrl, fallbackColor) {
            if (thumbnailUrl.isNullOrBlank()) {
                fallbackList
            } else {
                val derivedKey =
                    "grad|${app.vibra.performance.ArtworkPalettes.normalizeUrlForCache(thumbnailUrl)}|${fallbackColor.toArgb()}"
                app.vibra.performance.ArtworkPalettes.peekDerived<List<Color>>(derivedKey) ?: fallbackList
            }
        }
    var colors by remember(thumbnailUrl, fallbackColor) { mutableStateOf(initialColors) }

    LaunchedEffect(thumbnailUrl, fallbackColor) {
        if (thumbnailUrl.isNullOrBlank()) return@LaunchedEffect
        val derivedKey =
            "grad|${app.vibra.performance.ArtworkPalettes.normalizeUrlForCache(thumbnailUrl)}|${fallbackColor.toArgb()}"
        app.vibra.performance.ArtworkPalettes.peekDerived<List<Color>>(derivedKey)?.let { cached ->
            colors = cached
            return@LaunchedEffect
        }
        val palette = app.vibra.performance.ArtworkPalettes.load(context, thumbnailUrl)
        if (palette != null) {
            val extractedColors =
                PlayerColorExtractor.extractGradientColors(
                    palette = palette,
                    fallbackColor = fallbackColor.toArgb(),
                )
            val resolved =
                when {
                    extractedColors.size >= 2 -> extractedColors
                    extractedColors.isNotEmpty() -> listOf(extractedColors[0], extractedColors[0].copy(alpha = 0.5f))
                    else -> fallbackList
                }
            app.vibra.performance.ArtworkPalettes.putDerived(derivedKey, resolved)
            colors = resolved
        }
    }
    return colors
}
