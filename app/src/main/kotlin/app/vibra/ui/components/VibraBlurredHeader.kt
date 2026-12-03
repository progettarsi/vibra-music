/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.ui.utils.resize

private val BlurredHeaderCache = LruCache<String, ImageBitmap>(12)

/** Evicts pre-blurred header bitmaps on memory pressure (called from Application.onTrimMemory). */
fun trimBlurredHeaderCache() {
    BlurredHeaderCache.evictAll()
}

/**
 * Full-bleed pre-blurred header computed ONCE on a downscaled (180 px) bitmap on
 * [Dispatchers.Default] and cached in memory. Zero live GPU blur during scroll on API 26–36.
 * Melts smoothly into [backColor] at the bottom.
 */
@Composable
fun VibraBlurredHeader(
    imageUrls: List<String?>,
    height: Dp = 320.dp,
    backColor: Color = VibraTheme.colors.back,
    tintAlpha: Float = 0.55f,
    blurRadius: Int = 22,
    fallbackGradientColors: List<Color> = listOf(Color(0xFF2B2B30), backColor),
    modifier: Modifier = Modifier,
) {
    val cleanUrls = remember(imageUrls) { imageUrls.filterNotNull().filter { it.isNotBlank() }.distinct().take(4) }
    val cacheKey = remember(cleanUrls, blurRadius) { "${cleanUrls.joinToString("|")}#$blurRadius" }
    val context = LocalContext.current
    // Keep the last rendered blurred backdrop visible while an upgraded URL computes (zero dark flash).
    var bitmap by remember { mutableStateOf(BlurredHeaderCache.get(cacheKey)) }
    var loadedKey by remember { mutableStateOf(if (bitmap != null) cacheKey else null) }

    val appContext = context.applicationContext
    LaunchedEffect(cacheKey) {
        if (cleanUrls.isEmpty()) {
            bitmap = null
            loadedKey = null
            return@LaunchedEffect
        }
        if (loadedKey == cacheKey && bitmap != null) return@LaunchedEffect
        BlurredHeaderCache.get(cacheKey)?.let { cached ->
            bitmap = cached
            loadedKey = cacheKey
            return@LaunchedEffect
        }
        val computed =
            withContext(Dispatchers.Default) {
                BlurredHeaderCache.get(cacheKey)?.let { return@withContext it }
                val loader = SingletonImageLoader.get(appContext)
                val loaded =
                    cleanUrls
                        .map { url ->
                            async {
                                try {
                                    val data: Any =
                                        if (isLikedSongsArtworkUrl(url)) {
                                            moe.rukamori.archivetune.R.drawable.vibra_liked_songs_cover
                                        } else {
                                            url.resize(180, 180)
                                        }
                                    val req =
                                        ImageRequest
                                            .Builder(appContext)
                                            .data(data)
                                            .size(180)
                                            .allowHardware(false)
                                            .build()
                                    (loader.execute(req) as? SuccessResult)?.image?.toBitmap()
                                } catch (ce: kotlinx.coroutines.CancellationException) {
                                    throw ce
                                } catch (_: Throwable) {
                                    null
                                }
                            }
                        }.awaitAll()
                        .filterNotNull()
                if (loaded.isEmpty()) return@withContext null
                val composed = composeAndBlur(loaded, blurRadius)
                val img = composed.asImageBitmap()
                BlurredHeaderCache.put(cacheKey, img)
                img
            }
        if (computed != null) {
            bitmap = computed
            loadedKey = cacheKey
        }
    }

    val fallbackBrush = remember(fallbackGradientColors) { Brush.verticalGradient(fallbackGradientColors) }
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(height)
                .background(fallbackBrush),
    ) {
        bitmap?.let { img ->
            Image(
                bitmap = img,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val scrimBrush =
                            Brush.verticalGradient(
                                0f to backColor.copy(alpha = 0.25f * tintAlpha * 2f),
                                0.5f to backColor.copy(alpha = 0.55f),
                                0.92f to backColor,
                                1f to backColor,
                            )
                        onDrawBehind {
                            drawRect(scrimBrush)
                        }
                    },
        )
    }
}

private fun composeAndBlur(
    sources: List<Bitmap>,
    radius: Int,
): Bitmap {
    val size = 180
    val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    when (sources.size) {
        1 -> canvas.drawBitmap(sources[0], null, Rect(0, 0, size, size), paint)
        2 -> {
            canvas.drawBitmap(sources[0], null, Rect(0, 0, size / 2 + 12, size), paint)
            canvas.drawBitmap(sources[1], null, Rect(size / 2 - 12, 0, size, size), paint)
        }
        else -> {
            val half = size / 2
            canvas.drawBitmap(sources[0], null, Rect(0, 0, half + 8, half + 8), paint)
            canvas.drawBitmap(sources[1], null, Rect(half - 8, 0, size, half + 8), paint)
            canvas.drawBitmap(sources.getOrElse(2) { sources[0] }, null, Rect(0, half - 8, half + 8, size), paint)
            canvas.drawBitmap(sources.getOrElse(3) { sources[1] }, null, Rect(half - 8, half - 8, size, size), paint)
        }
    }
    stackBlurInPlace(out, radius.coerceIn(2, 40))
    return out
}

/** Fast pure-Kotlin StackBlur on small downscaled bitmaps (no native RenderScript dependency). */
private fun stackBlurInPlace(
    bitmap: Bitmap,
    radius: Int,
) {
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
    var rsum: Int
    var gsum: Int
    var bsum: Int
    var x: Int
    var y: Int
    var i: Int
    var p: Int
    var yp: Int
    var yi = 0
    var yw = 0
    val vmin = IntArray(maxOf(w, h))
    var divsum = (div + 1) shr 1
    divsum *= divsum
    val dv = IntArray(256 * divsum) { it / divsum }
    val stack = Array(div) { IntArray(3) }
    var stackpointer: Int
    var stackstart: Int
    var sir: IntArray
    var rbs: Int
    val r1 = radius + 1
    var routsum: Int
    var goutsum: Int
    var boutsum: Int
    var rinsum: Int
    var ginsum: Int
    var binsum: Int

    y = 0
    while (y < h) {
        rinsum = 0; ginsum = 0; binsum = 0
        routsum = 0; goutsum = 0; boutsum = 0
        rsum = 0; gsum = 0; bsum = 0
        i = -radius
        while (i <= radius) {
            p = pix[yi + minOf(wm, maxOf(i, 0))]
            sir = stack[i + radius]
            sir[0] = (p and 0xff0000) shr 16
            sir[1] = (p and 0x00ff00) shr 8
            sir[2] = p and 0x0000ff
            rbs = r1 - kotlin.math.abs(i)
            rsum += sir[0] * rbs
            gsum += sir[1] * rbs
            bsum += sir[2] * rbs
            if (i > 0) {
                rinsum += sir[0]; ginsum += sir[1]; binsum += sir[2]
            } else {
                routsum += sir[0]; goutsum += sir[1]; boutsum += sir[2]
            }
            i++
        }
        stackpointer = radius
        x = 0
        while (x < w) {
            r[yi] = dv[rsum]
            g[yi] = dv[gsum]
            b[yi] = dv[bsum]
            rsum -= routsum; gsum -= goutsum; bsum -= boutsum
            stackstart = stackpointer - radius + div
            sir = stack[stackstart % div]
            routsum -= sir[0]; goutsum -= sir[1]; boutsum -= sir[2]
            if (y == 0) vmin[x] = minOf(x + radius + 1, wm)
            p = pix[yw + vmin[x]]
            sir[0] = (p and 0xff0000) shr 16
            sir[1] = (p and 0x00ff00) shr 8
            sir[2] = p and 0x0000ff
            rinsum += sir[0]; ginsum += sir[1]; binsum += sir[2]
            rsum += rinsum; gsum += ginsum; bsum += binsum
            stackpointer = (stackpointer + 1) % div
            sir = stack[stackpointer % div]
            routsum += sir[0]; goutsum += sir[1]; boutsum += sir[2]
            rinsum -= sir[0]; ginsum -= sir[1]; binsum -= sir[2]
            yi++
            x++
        }
        yw += w
        y++
    }
    x = 0
    while (x < w) {
        rinsum = 0; ginsum = 0; binsum = 0
        routsum = 0; goutsum = 0; boutsum = 0
        rsum = 0; gsum = 0; bsum = 0
        yp = -radius * w
        i = -radius
        while (i <= radius) {
            yi = maxOf(0, yp) + x
            sir = stack[i + radius]
            sir[0] = r[yi]; sir[1] = g[yi]; sir[2] = b[yi]
            rbs = r1 - kotlin.math.abs(i)
            rsum += r[yi] * rbs
            gsum += g[yi] * rbs
            bsum += b[yi] * rbs
            if (i > 0) {
                rinsum += sir[0]; ginsum += sir[1]; binsum += sir[2]
            } else {
                routsum += sir[0]; goutsum += sir[1]; boutsum += sir[2]
            }
            if (i < hm) yp += w
            i++
        }
        yi = x
        stackpointer = radius
        y = 0
        while (y < h) {
            pix[yi] = (0xff shl 24) or (dv[rsum] shl 16) or (dv[gsum] shl 8) or dv[bsum]
            rsum -= routsum; gsum -= goutsum; bsum -= boutsum
            stackstart = stackpointer - radius + div
            sir = stack[stackstart % div]
            routsum -= sir[0]; goutsum -= sir[1]; boutsum -= sir[2]
            if (x == 0) vmin[y] = minOf(y + r1, hm) * w
            p = x + vmin[y]
            sir[0] = r[p]; sir[1] = g[p]; sir[2] = b[p]
            rinsum += sir[0]; ginsum += sir[1]; binsum += sir[2]
            rsum += rinsum; gsum += ginsum; bsum += binsum
            stackpointer = (stackpointer + 1) % div
            sir = stack[stackpointer]
            routsum += sir[0]; goutsum += sir[1]; boutsum += sir[2]
            rinsum -= sir[0]; ginsum -= sir[1]; binsum -= sir[2]
            yi += w
            y++
        }
        x++
    }
    bitmap.setPixels(pix, 0, w, 0, 0, w, h)
}
