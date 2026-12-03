/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.vibra.ui.motion.VibraHeroZoom
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.theme.VibraNoir
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.R

@Immutable
private data class CachedHeaderGrid(
    val bitmap: ImageBitmap,
    val glowBitmap: ImageBitmap,
    val ambientLeft: Color,
    val ambientRight: Color,
    val ambientLower: Color,
)

private val DefaultAmbientLeft = Color(0xFF3E2466)
private val DefaultAmbientRight = Color(0xFF6B2239)
private val DefaultAmbientLower = Color(0xFF1A3A5C)

private const val GridDriftRadPerSec = 0.35f

private val HeaderGridCache = LruCache<String, CachedHeaderGrid>(6)

/**
 * 1:1 Figma Homepage Header (Node 59412:6804 + background art):
 * - Spans the upper half of the screen with a silky alpha-masked dissolve (BlendMode.DstIn)
 *   so there is NEVER a hard horizontal cut at mid-screen.
 * - Renders a tilted (-7.29 deg) 3x3 grid of up to 9 suggested covers with progressive
 *   top-to-bottom blur from radius 10 to radius 30, pre-composited once in [HeaderGridCache].
 * - Casts vibrant ambient color glows extracted from the covers across the background and
 *   vertical edges so glass surfaces catch living color.
 * - During pull-to-refresh ([pullProgress]), responds with a gentle elastic zoom without
 *   ever detaching or clipping the top edge.
 */
@Composable
fun VibraHomeHeaderGrid(
    coverUrls: List<String?>,
    headerHeight: Dp,
    scrollProgress: () -> Float,
    scrollOffsetPx: () -> Float,
    pullProgress: () -> Float = { 0f },
    isRefreshing: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val cleanedUrls = remember(coverUrls) { coverUrls.filterNotNull().filter { it.isNotBlank() }.distinct().take(9) }
    val cacheKey = remember(cleanedUrls) { cleanedUrls.joinToString("|") }
    var cached by remember { mutableStateOf(if (cacheKey.isNotEmpty()) HeaderGridCache.get(cacheKey) else null) }
    var previousCached by remember { mutableStateOf<CachedHeaderGrid?>(null) }
    val crossfade = remember { Animatable(1f) }

    val reducedMotion = rememberReducedMotion()
    // Ultra-slow GPU atmospheric drift (only ticks frames while refreshing or fading out)
    var reloadPhase by remember { mutableFloatStateOf(0f) }
    val refreshBlend = remember { Animatable(0f) }
    LaunchedEffect(isRefreshing, reducedMotion) {
        if (isRefreshing && !reducedMotion) {
            refreshBlend.animateTo(1f, tween(durationMillis = 650, easing = FastOutSlowInEasing))
        } else {
            refreshBlend.animateTo(0f, tween(durationMillis = 850, easing = FastOutSlowInEasing))
        }
    }
    LaunchedEffect(isRefreshing, reducedMotion) {
        if (reducedMotion) return@LaunchedEffect
        if (isRefreshing) {
            var lastNanos = withFrameNanos { it }
            while (true) {
                withFrameNanos { now ->
                    val dtSec = ((now - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.1f)
                    lastNanos = now
                    reloadPhase += dtSec * GridDriftRadPerSec
                }
            }
        } else if (refreshBlend.value > 0.001f) {
            var lastNanos = withFrameNanos { it }
            while (refreshBlend.value > 0.001f) {
                withFrameNanos { now ->
                    val dtSec = ((now - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.1f)
                    lastNanos = now
                    reloadPhase += dtSec * GridDriftRadPerSec
                }
            }
            reloadPhase = 0f
        }
    }

    LaunchedEffect(cacheKey) {
        if (cleanedUrls.isEmpty()) return@LaunchedEffect
        val existing = HeaderGridCache.get(cacheKey)
        if (existing != null) {
            if (existing !== cached) {
                previousCached = cached
                cached = existing
                crossfade.snapTo(0f)
                crossfade.animateTo(1f, tween(durationMillis = 800, easing = FastOutSlowInEasing))
                previousCached = null
            }
            return@LaunchedEffect
        }
        val appContext = context.applicationContext
        val built =
            withContext(Dispatchers.IO) {
                val loader = SingletonImageLoader.get(appContext)
                val bitmaps =
                    cleanedUrls
                        .map { url ->
                            async {
                                try {
                                    val data: Any =
                                        if (isLikedSongsArtworkUrl(url)) {
                                            R.drawable.vibra_liked_songs_cover
                                        } else {
                                            url
                                        }
                                    val req =
                                        ImageRequest
                                            .Builder(appContext)
                                            .data(data)
                                            .size(160)
                                            .allowHardware(false)
                                            .build()
                                    val res = loader.execute(req) as? SuccessResult ?: return@async null
                                    res.image.toBitmap().copy(Bitmap.Config.ARGB_8888, false)
                                } catch (ce: kotlinx.coroutines.CancellationException) {
                                    throw ce
                                } catch (_: Throwable) {
                                    null
                                }
                            }
                        }.awaitAll()
                        .filterNotNull()

                if (bitmaps.isEmpty()) return@withContext null

                withContext(Dispatchers.Default) {
                    val gridSize = 420
                    val padding = 10
                    val gap = 10
                    val cell = (gridSize - padding * 2 - gap * 2) / 3
                    val corner = 14f

                    val base = Bitmap.createBitmap(gridSize, gridSize, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(base)
                    canvas.drawColor(VibraNoir.Back.toArgb())

                    val srcPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                    for (idx in 0 until 9) {
                        val bmp = bitmaps[idx % bitmaps.size]
                        val row = idx / 3
                        val col = idx % 3
                        val left = padding + col * (cell + gap)
                        val top = padding + row * (cell + gap)
                        val dst = RectF(left.toFloat(), top.toFloat(), (left + cell).toFloat(), (top + cell).toFloat())
                        drawRoundedCoverTile(canvas, bmp, dst, corner, srcPaint)
                    }

                    // Extract chromatic edge tones with restrained luminance for deep Noir backdrop
                    val ambientLeft = extractVibrantAmbient(bitmaps[0], fallback = Color(0xFF3E2466))
                    val ambientRight = extractVibrantAmbient(bitmaps[bitmaps.size / 2], fallback = Color(0xFF6B2239))
                    val ambientLower = extractVibrantAmbient(bitmaps.last(), fallback = Color(0xFF1A3A5C))

                    // Progressive blur: blend radius 10 (top) smoothly into radius 30 (bottom)
                    val topBlur = base.copy(Bitmap.Config.ARGB_8888, true)
                    val bottomBlur = base.copy(Bitmap.Config.ARGB_8888, true)
                    applyStackBlur(topBlur, radius = 10)
                    applyStackBlur(bottomBlur, radius = 30)

                    val blended = blendProgressiveVertical(topBlur, bottomBlur)
                    base.recycle()
                    topBlur.recycle()
                    bottomBlur.recycle()
                    bitmaps.forEach { it.recycle() }

                    CachedHeaderGrid(
                        bitmap = blended.asImageBitmap(),
                        glowBitmap = bakeAmbientGlowTexture(ambientLeft, ambientRight, ambientLower),
                        ambientLeft = ambientLeft,
                        ambientRight = ambientRight,
                        ambientLower = ambientLower,
                    )
                }
            }
        if (built != null) {
            HeaderGridCache.put(cacheKey, built)
            previousCached = cached
            cached = built
            crossfade.snapTo(0f)
            crossfade.animateTo(1f, tween(durationMillis = 800, easing = FastOutSlowInEasing))
            previousCached = null
        }
    }

    val targetLeftGlow = cached?.ambientLeft ?: DefaultAmbientLeft
    val targetRightGlow = cached?.ambientRight ?: DefaultAmbientRight
    val targetLowerGlow = cached?.ambientLower ?: DefaultAmbientLower

    var activeGlowBitmap by remember { mutableStateOf(cached?.glowBitmap) }
    var previousGlowBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    val glowCrossfade = remember { Animatable(1f) }

    LaunchedEffect(targetLeftGlow, targetRightGlow, targetLowerGlow, cached, reducedMotion) {
        val nextBitmap =
            cached?.glowBitmap
                ?: withContext(Dispatchers.Default) {
                    bakeAmbientGlowTexture(targetLeftGlow, targetRightGlow, targetLowerGlow)
                }
        if (nextBitmap === activeGlowBitmap) return@LaunchedEffect
        val prev = activeGlowBitmap
        if (prev == null || reducedMotion) {
            previousGlowBitmap = null
            activeGlowBitmap = nextBitmap
            glowCrossfade.snapTo(1f)
        } else {
            previousGlowBitmap = prev
            activeGlowBitmap = nextBitmap
            glowCrossfade.snapTo(0f)
            glowCrossfade.animateTo(1f, tween(durationMillis = 900, easing = FastOutSlowInEasing))
            previousGlowBitmap = null
        }
    }

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .clipToBounds()
                .clearAndSetSemantics {},
    ) {
        // Subtle Noir edge glow: when stationary, crossfades between off-thread pre-baked 72×156
        // textures (0 Main-thread bakes & 0 recompositions per frame!); during reload drift, uses
        // cached origin-centered radial brushes translated per frame with zero allocations.
        val isDrifting by remember { derivedStateOf { refreshBlend.value > 0.001f } }
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val r1 = size.width * 0.72f
                        val r2 = size.width * 0.68f
                        val r3 = size.width * 0.62f
                        val r4 = size.width * 0.58f
                        val c3 = Offset(0f, size.height * 0.70f)
                        val c4 = Offset(size.width, size.height * 0.85f)
                        val driftBrush1 =
                            if (r1 > 0f) {
                                Brush.radialGradient(listOf(targetLeftGlow, Color.Transparent), center = Offset.Zero, radius = r1)
                            } else {
                                null
                            }
                        val driftBrush2 =
                            if (r2 > 0f) {
                                Brush.radialGradient(listOf(targetRightGlow, Color.Transparent), center = Offset.Zero, radius = r2)
                            } else {
                                null
                            }
                        val driftBrush3 =
                            if (r3 > 0f) {
                                Brush.radialGradient(listOf(targetLowerGlow.copy(alpha = 0.08f), Color.Transparent), center = c3, radius = r3)
                            } else {
                                null
                            }
                        val driftBrush4 =
                            if (r4 > 0f) {
                                Brush.radialGradient(listOf(targetLeftGlow.copy(alpha = 0.07f), Color.Transparent), center = c4, radius = r4)
                            } else {
                                null
                            }
                        onDrawBehind {
                            if (!isDrifting) {
                                val dstSize = IntSize(size.width.toInt(), size.height.toInt())
                                val t = glowCrossfade.value.coerceIn(0f, 1f)
                                val prev = previousGlowBitmap
                                if (prev != null && t < 0.995f) {
                                    drawImage(
                                        image = prev,
                                        dstSize = dstSize,
                                        alpha = 1f - t,
                                    )
                                }
                                activeGlowBitmap?.let { cur ->
                                    drawImage(
                                        image = cur,
                                        dstSize = dstSize,
                                        alpha = if (prev != null) t else 1f,
                                    )
                                }
                            } else {
                                val blend = refreshBlend.value
                                val orbitX = sin(reloadPhase * 0.8f) * size.width * 0.04f * blend
                                val orbitY = sin(reloadPhase * 0.55f) * size.height * 0.02f * blend
                                val boost = 1f + 0.10f * blend * (0.5f - 0.5f * cos(reloadPhase * 0.9f))

                                if (driftBrush1 != null) {
                                    translate(left = size.width * 0.02f + orbitX, top = size.height * 0.20f + orbitY) {
                                        drawCircle(
                                            brush = driftBrush1,
                                            radius = r1,
                                            center = Offset.Zero,
                                            alpha = (0.13f * boost).coerceAtMost(0.20f),
                                        )
                                    }
                                }
                                if (driftBrush2 != null) {
                                    translate(left = size.width * 0.98f - orbitX, top = size.height * 0.36f - orbitY) {
                                        drawCircle(
                                            brush = driftBrush2,
                                            radius = r2,
                                            center = Offset.Zero,
                                            alpha = (0.11f * boost).coerceAtMost(0.18f),
                                        )
                                    }
                                }
                                if (driftBrush3 != null) {
                                    drawCircle(
                                        brush = driftBrush3,
                                        radius = r3,
                                        center = c3,
                                    )
                                }
                                if (driftBrush4 != null) {
                                    drawCircle(
                                        brush = driftBrush4,
                                        radius = r4,
                                        center = c4,
                                    )
                                }
                            }
                        }
                    },
        )

        // Upper half-screen tilted (-7.29 deg) 3x3 grid with vertical dissolve pre-baked into the
        // bitmap alpha channel (ZERO CompositingStrategy.Offscreen FBO!) and skipped once scrolled off.
        val img = cached?.bitmap
        val prevImg = previousCached?.bitmap
        val gridVisible by remember(scrollProgress) { derivedStateOf { scrollProgress() < 0.995f } }
        val showPrev by remember(prevImg) { derivedStateOf { prevImg != null && crossfade.value < 0.995f } }
        if (gridVisible && (img != null || prevImg != null)) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(headerHeight + 130.dp)
                        .graphicsLayer {
                            val p = scrollProgress().coerceIn(0f, 1f)
                            val pull = pullProgress().coerceIn(0f, VibraHeroZoom.MaxPull)
                            val blend = if (reducedMotion) 0f else refreshBlend.value
                            val heroScale = VibraHeroZoom.scale(pull = pull, scrollProgress = p, reducedMotion = reducedMotion)
                            val breathScale = if (reducedMotion) 1f else 1f + sin(reloadPhase) * 0.008f * blend
                            val revealScale = if (reducedMotion) 1f else 1f + (1f - crossfade.value) * 0.012f
                            val s = heroScale * breathScale * revealScale
                            transformOrigin = VibraHeroZoom.Origin
                            scaleX = s
                            scaleY = s
                            translationY =
                                (scrollOffsetPx() * 0.22f).coerceAtMost(0f) +
                                    sin(reloadPhase * 0.7f) * 2.dp.toPx() * blend
                            val breathAlpha = 1f - 0.05f * blend * (0.5f - 0.5f * cos(reloadPhase))
                            alpha = (0.54f * (1f - p) * breathAlpha).coerceIn(0f, 0.54f)
                        },
            ) {
                if (showPrev && prevImg != null) {
                    Image(
                        bitmap = prevImg,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier =
                            Modifier
                                .align(Alignment.TopCenter)
                                .requiredSize(580.dp)
                                .offset(y = (-90).dp)
                                .graphicsLayer {
                                    rotationZ = -7.29f + sin(reloadPhase * 0.6f) * 0.4f * refreshBlend.value
                                    alpha = 1f - crossfade.value
                                },
                    )
                }
                if (img != null) {
                    Image(
                        bitmap = img,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier =
                            Modifier
                                .align(Alignment.TopCenter)
                                .requiredSize(580.dp)
                                .offset(y = (-90).dp)
                                .graphicsLayer {
                                    rotationZ = -7.29f + sin(reloadPhase * 0.6f) * 0.4f * refreshBlend.value
                                    alpha = crossfade.value
                                },
                    )
                }
            }
        }
    }
}

private fun drawRoundedCoverTile(
    canvas: Canvas,
    source: Bitmap,
    dst: RectF,
    radius: Float,
    paint: Paint,
) {
    val saved = canvas.saveLayer(dst, null)
    val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    canvas.drawRoundRect(dst, radius, radius, maskPaint)
    paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
    val srcRect = centerCropRect(source.width, source.height)
    canvas.drawBitmap(source, srcRect, dst, paint)
    paint.xfermode = null
    canvas.restoreToCount(saved)
}

private fun centerCropRect(w: Int, h: Int): Rect {
    val side = minOf(w, h)
    val x = (w - side) / 2
    val y = (h - side) / 2
    return Rect(x, y, x + side, y + side)
}

/** Smoothly blends [topBmp] (radius 10) into [bottomBmp] (radius 30) from y=12% to y=82%. */
private fun blendProgressiveVertical(
    topBmp: Bitmap,
    bottomBmp: Bitmap,
): Bitmap {
    val w = topBmp.width
    val h = topBmp.height
    val topPixels = IntArray(w * h)
    val botPixels = IntArray(w * h)
    val outPixels = IntArray(w * h)
    topBmp.getPixels(topPixels, 0, w, 0, 0, w, h)
    bottomBmp.getPixels(botPixels, 0, w, 0, 0, w, h)

    val startY = (h * 0.12f).toInt()
    val endY = (h * 0.82f).toInt().coerceAtLeast(startY + 1)
    val span = (endY - startY).toFloat()

    for (y in 0 until h) {
        val t = ((y - startY) / span).coerceIn(0f, 1f)
        val inv = 1f - t
        val yf = y.toFloat() / (h - 1).coerceAtLeast(1)
        val edgeFade =
            when {
                yf <= 0.24f -> 1f - 0.06f * (yf / 0.24f)
                yf <= 0.48f -> 0.94f - 0.40f * ((yf - 0.24f) / 0.24f)
                yf <= 0.70f -> 0.54f - 0.36f * ((yf - 0.48f) / 0.22f)
                yf <= 0.86f -> 0.18f - 0.15f * ((yf - 0.70f) / 0.16f)
                else -> 0.03f * (1f - ((yf - 0.86f) / 0.14f)).coerceIn(0f, 1f)
            }
        val aByte = (edgeFade * 255f).toInt().coerceIn(0, 255)
        val rowOffset = y * w
        for (x in 0 until w) {
            val i = rowOffset + x
            val c1 = topPixels[i]
            val c2 = botPixels[i]
            val r = (((c1 shr 16) and 0xFF) * inv + ((c2 shr 16) and 0xFF) * t).toInt()
            val g = (((c1 shr 8) and 0xFF) * inv + ((c2 shr 8) and 0xFF) * t).toInt()
            val b = ((c1 and 0xFF) * inv + (c2 and 0xFF) * t).toInt()
            outPixels[i] = (aByte shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
    return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
        setPixels(outPixels, 0, w, 0, 0, w, h)
    }
}

/** Extracts a vibrant, high-chroma accent color from a cover bitmap (ignoring muddy grays). */
private fun extractVibrantAmbient(
    bitmap: Bitmap,
    fallback: Color,
): Color {
    val hsv = FloatArray(3)
    var bestScore = -1f
    var bestColor = fallback
    val stepX = (bitmap.width / 10).coerceAtLeast(1)
    val stepY = (bitmap.height / 10).coerceAtLeast(1)
    var y = 0
    while (y < bitmap.height) {
        var x = 0
        while (x < bitmap.width) {
            val p = bitmap.getPixel(x, y)
            android.graphics.Color.colorToHSV(p, hsv)
            val sat = hsv[1]
            val value = hsv[2]
            if (sat > 0.28f && value > 0.25f && value < 0.95f) {
                val score = sat * 1.4f + (1f - abs(value - 0.62f))
                if (score > bestScore) {
                    bestScore = score
                    // Keep chromatic hue while restraining luminance so Noir background stays deeply dark
                    hsv[1] = (sat * 1.05f).coerceIn(0.38f, 0.78f)
                    hsv[2] = value.coerceIn(0.42f, 0.66f)
                    bestColor = Color(android.graphics.Color.HSVToColor(hsv))
                }
            }
            x += stepX
        }
        y += stepY
    }
    return bestColor
}

/** Fast Mario Klingemann StackBlur on an ARGB_8888 mutable bitmap. */
private fun applyStackBlur(
    bitmap: Bitmap,
    radius: Int,
) {
    if (radius < 1) return
    val w = bitmap.width
    val h = bitmap.height
    val pix = IntArray(w * h)
    bitmap.getPixels(pix, 0, w, 0, 0, w, h)

    val wm = w - 1
    val hm = h - 1
    val wh = w * h
    val div = radius + radius + 1

    val r = IntArray(wh)
    val g = IntArray(wh)
    val b = IntArray(wh)
    val vmin = IntArray(maxOf(w, h))

    var divsum = (div + 1) shr 1
    divsum *= divsum
    val dv = IntArray(256 * divsum) { it / divsum }

    var yw = 0
    var yi = 0
    val stack = Array(div) { IntArray(3) }
    val r1 = radius + 1

    for (y in 0 until h) {
        var rinsum = 0
        var ginsum = 0
        var binsum = 0
        var routsum = 0
        var goutsum = 0
        var boutsum = 0
        var rsum = 0
        var gsum = 0
        var bsum = 0

        for (i in -radius..radius) {
            val p = pix[yi + minOf(wm, maxOf(i, 0))]
            val sir = stack[i + radius]
            sir[0] = (p and 0xff0000) shr 16
            sir[1] = (p and 0x00ff00) shr 8
            sir[2] = p and 0x0000ff
            val rbs = r1 - abs(i)
            rsum += sir[0] * rbs
            gsum += sir[1] * rbs
            bsum += sir[2] * rbs
            if (i > 0) {
                rinsum += sir[0]
                ginsum += sir[1]
                binsum += sir[2]
            } else {
                routsum += sir[0]
                goutsum += sir[1]
                boutsum += sir[2]
            }
        }
        var stackpointer = radius
        for (x in 0 until w) {
            r[yi] = dv[rsum]
            g[yi] = dv[gsum]
            b[yi] = dv[bsum]
            rsum -= routsum
            gsum -= goutsum
            bsum -= boutsum
            val stackstart = stackpointer - radius + div
            val sir = stack[stackstart % div]
            routsum -= sir[0]
            goutsum -= sir[1]
            boutsum -= sir[2]
            if (y == 0) vmin[x] = minOf(x + radius + 1, wm)
            val p = pix[yw + vmin[x]]
            sir[0] = (p and 0xff0000) shr 16
            sir[1] = (p and 0x00ff00) shr 8
            sir[2] = p and 0x0000ff
            rinsum += sir[0]
            ginsum += sir[1]
            binsum += sir[2]
            rsum += rinsum
            gsum += ginsum
            bsum += binsum
            stackpointer = (stackpointer + 1) % div
            val sirNext = stack[stackpointer % div]
            routsum += sirNext[0]
            goutsum += sirNext[1]
            boutsum += sirNext[2]
            rinsum -= sirNext[0]
            ginsum -= sirNext[1]
            binsum -= sirNext[2]
            yi++
        }
        yw += w
    }

    for (x in 0 until w) {
        var rinsum = 0
        var ginsum = 0
        var binsum = 0
        var routsum = 0
        var goutsum = 0
        var boutsum = 0
        var rsum = 0
        var gsum = 0
        var bsum = 0
        var yp = -radius * w
        for (i in -radius..radius) {
            yi = maxOf(0, yp) + x
            val sir = stack[i + radius]
            sir[0] = r[yi]
            sir[1] = g[yi]
            sir[2] = b[yi]
            val rbs = r1 - abs(i)
            rsum += r[yi] * rbs
            gsum += g[yi] * rbs
            bsum += b[yi] * rbs
            if (i > 0) {
                rinsum += sir[0]
                ginsum += sir[1]
                binsum += sir[2]
            } else {
                routsum += sir[0]
                goutsum += sir[1]
                boutsum += sir[2]
            }
            if (i < hm) yp += w
        }
        yi = x
        var stackpointer = radius
        for (y in 0 until h) {
            pix[yi] = (0xff000000.toInt() and pix[yi]) or (dv[rsum] shl 16) or (dv[gsum] shl 8) or dv[bsum]
            rsum -= routsum
            gsum -= goutsum
            bsum -= boutsum
            val stackstart = stackpointer - radius + div
            val sir = stack[stackstart % div]
            routsum -= sir[0]
            goutsum -= sir[1]
            boutsum -= sir[2]
            if (x == 0) vmin[y] = minOf(y + r1, hm) * w
            val p = x + vmin[y]
            sir[0] = r[p]
            sir[1] = g[p]
            sir[2] = b[p]
            rinsum += sir[0]
            ginsum += sir[1]
            binsum += sir[2]
            rsum += rinsum
            gsum += ginsum
            bsum += binsum
            stackpointer = (stackpointer + 1) % div
            val sirNext = stack[stackpointer]
            routsum += sirNext[0]
            goutsum += sirNext[1]
            boutsum += sirNext[2]
            rinsum -= sirNext[0]
            ginsum -= sirNext[1]
            binsum -= sirNext[2]
            yi += w
        }
    }
    bitmap.setPixels(pix, 0, w, 0, 0, w, h)
}

/**
 * Pre-bakes the 4 ultra-soft Noir ambient radial glows into a single tiny 72×156 texture
 * (1 textured quad on GPU instead of 4 full-screen radial gradient fragment shaders every scroll frame).
 */
private fun bakeAmbientGlowTexture(
    leftGlow: Color,
    rightGlow: Color,
    lowerGlow: Color,
): ImageBitmap {
    val w = 72
    val h = 156
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)

    fun drawGlow(
        color: Color,
        alpha: Float,
        cx: Float,
        cy: Float,
        radius: Float,
    ) {
        val c = color.copy(alpha = alpha).toArgb()
        paint.shader =
            android.graphics.RadialGradient(
                cx,
                cy,
                radius.coerceAtLeast(1f),
                c,
                0x00000000,
                android.graphics.Shader.TileMode.CLAMP,
            )
        canvas.drawCircle(cx, cy, radius, paint)
    }

    drawGlow(leftGlow, 0.13f, w * 0.02f, h * 0.20f, w * 0.72f)
    drawGlow(rightGlow, 0.11f, w * 0.98f, h * 0.36f, w * 0.68f)
    drawGlow(lowerGlow, 0.08f, 0f, h * 0.70f, w * 0.62f)
    drawGlow(leftGlow, 0.07f, w.toFloat(), h * 0.85f, w * 0.58f)
    return bmp.asImageBitmap()
}
