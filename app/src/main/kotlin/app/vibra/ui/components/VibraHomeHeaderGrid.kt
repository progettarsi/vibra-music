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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.vibra.ui.theme.VibraNoir
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext

@Immutable
private data class CachedHeaderGrid(
    val bitmap: ImageBitmap,
    val ambientTop: Color,
    val ambientMid: Color,
)

private val HeaderGridCache = LruCache<String, CachedHeaderGrid>(6)

/**
 * 1:1 Figma Homepage Header (Node 59412:6804 + background art):
 * - Spans the upper half of the screen ([headerHeight] ~ 50% viewport).
 * - Renders a tilted (-7.29 deg) 3x3 grid of up to 9 suggested covers with a smooth
 *   progressive blur from radius 10 (top) to radius 30 (bottom), pre-composited once
 *   off the UI thread and cached in [HeaderGridCache] for 0 ms GPU blur cost during scroll.
 * - Also casts a soft ambient color glow behind the feed below so glass cards pick up
 *   living cover color ("Il colore arriva dalla copertina", DESIGN.md).
 */
@Composable
fun VibraHomeHeaderGrid(
    coverUrls: List<String?>,
    headerHeight: Dp,
    scrollProgress: () -> Float,
    scrollOffsetPx: () -> Float,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val cleanedUrls = remember(coverUrls) { coverUrls.filterNotNull().filter { it.isNotBlank() }.distinct().take(9) }
    val cacheKey = remember(cleanedUrls) { cleanedUrls.joinToString("|") }
    var cached by remember(cacheKey) { mutableStateOf(if (cacheKey.isNotEmpty()) HeaderGridCache.get(cacheKey) else null) }

    LaunchedEffect(cacheKey) {
        if (cleanedUrls.isEmpty() || cached != null) return@LaunchedEffect
        val built =
            withContext(Dispatchers.IO) {
                val loader = SingletonImageLoader.get(context)
                val bitmaps =
                    cleanedUrls
                        .map { url ->
                            async {
                                runCatching {
                                    val req =
                                        ImageRequest
                                            .Builder(context)
                                            .data(url)
                                            .size(160)
                                            .allowHardware(false)
                                            .build()
                                    val res = loader.execute(req) as? SuccessResult ?: return@runCatching null
                                    res.image.toBitmap().copy(Bitmap.Config.ARGB_8888, false)
                                }.getOrNull()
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
                    canvas.drawColor(0xFF171717.toInt())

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

                    // Extract rich ambient tones before blurring
                    val ambientTop = extractAmbientColor(bitmaps[0])
                    val ambientMid = extractAmbientColor(bitmaps[bitmaps.size / 2])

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
                        ambientTop = ambientTop,
                        ambientMid = ambientMid,
                    )
                }
            }
        if (built != null) {
            HeaderGridCache.put(cacheKey, built)
            cached = built
        }
    }

    val topGlow = cached?.ambientTop ?: Color(0xFF3A2A55)
    val midGlow = cached?.ambientMid ?: Color(0xFF23324D)

    Box(modifier = modifier.fillMaxSize()) {
        // Subtle living ambient backdrop behind the entire feed ("background art" in Figma)
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to topGlow.copy(alpha = 0.24f),
                            0.38f to midGlow.copy(alpha = 0.16f),
                            0.72f to topGlow.copy(alpha = 0.08f),
                            1.0f to VibraNoir.Back,
                        ),
                    ),
        )

        // Upper half-screen tilted (-7.29 deg) 3x3 progressive-blurred cover grid
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(headerHeight)
                    .clipToBounds(),
        ) {
            val img = cached?.bitmap
            if (img != null) {
                Image(
                    bitmap = img,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier =
                        Modifier
                            .align(Alignment.TopCenter)
                            .requiredSize(540.dp)
                            .offset(y = (-96).dp)
                            .graphicsLayer {
                                rotationZ = -7.29f
                                val p = scrollProgress().coerceIn(0f, 1f)
                                translationY = (scrollOffsetPx() * 0.30f).coerceAtMost(0f)
                                // Matches Figma: opacity 0.45 at top -> 0.12 when scrolled
                                alpha = 0.48f - 0.36f * p
                            },
                )
            }

            // Soft bottom dissolve into #171717 so no hard edge ever appears
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.0f to Color(0x26171717),
                                0.45f to Color(0x55171717),
                                0.78f to Color(0xCC171717),
                                1.0f to VibraNoir.Back,
                            ),
                        ),
            )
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

/** Smoothly blends [topBmp] (radius 10) into [bottomBmp] (radius 30) from y=15% to y=85%. */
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

    val startY = (h * 0.15f).toInt()
    val endY = (h * 0.85f).toInt().coerceAtLeast(startY + 1)
    val span = (endY - startY).toFloat()

    for (y in 0 until h) {
        val t = ((y - startY) / span).coerceIn(0f, 1f)
        val inv = 1f - t
        val rowOffset = y * w
        for (x in 0 until w) {
            val i = rowOffset + x
            val c1 = topPixels[i]
            val c2 = botPixels[i]
            val r = (((c1 shr 16) and 0xFF) * inv + ((c2 shr 16) and 0xFF) * t).toInt()
            val g = (((c1 shr 8) and 0xFF) * inv + ((c2 shr 8) and 0xFF) * t).toInt()
            val b = ((c1 and 0xFF) * inv + (c2 and 0xFF) * t).toInt()
            outPixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
    return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
        setPixels(outPixels, 0, w, 0, 0, w, h)
    }
}

private fun extractAmbientColor(bitmap: Bitmap): Color {
    var rSum = 0L
    var gSum = 0L
    var bSum = 0L
    var count = 0L
    val stepX = (bitmap.width / 8).coerceAtLeast(1)
    val stepY = (bitmap.height / 8).coerceAtLeast(1)
    var y = 0
    while (y < bitmap.height) {
        var x = 0
        while (x < bitmap.width) {
            val p = bitmap.getPixel(x, y)
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            if (r + g + b > 45) {
                rSum += r
                gSum += g
                bSum += b
                count++
            }
            x += stepX
        }
        y += stepY
    }
    if (count == 0L) return Color(0xFF2B2340)
    return Color(
        red = (rSum / count).toInt().coerceIn(30, 220),
        green = (gSum / count).toInt().coerceIn(30, 220),
        blue = (bSum / count).toInt().coerceIn(30, 220),
    )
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
