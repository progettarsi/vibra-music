/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.util.LruCache
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Scale
import coil3.toBitmap
import java.io.File
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.ui.utils.YTThumbQuality
import moe.rukamori.archivetune.ui.utils.YtimgResizePolicy
import moe.rukamori.archivetune.ui.utils.buildYTThumbnailUrl
import moe.rukamori.archivetune.ui.utils.resize

/**
 * Loads, trims video letterbox/pillarbox black bars, center-crops to a clean 1:1 square, and
 * downscales album artwork to max [MAX_ARTWORK_PX] in [Bitmap.Config.RGB_565] (~288 KB max) so
 * RemoteViews Binder IPC stays sharp on high-DPI screens without risking TransactionTooLargeException.
 */
object VibraWidgetArtworkLoader {
    const val MAX_ARTWORK_PX = 384
    internal const val FETCH_SIZE_PX = 544
    private const val MAX_ANALYSIS_SIDE_PX = 320
    private const val MAX_DISK_CACHE_FILES = 24
    private const val CACHE_DIR_NAME = "vibra_widget_art"
    private const val CACHE_FILE_PREFIX = "art_v2_"

    private const val SQUARE_TOLERANCE_PX = 2
    private const val MAX_BAND_SHARE = 0.35f
    private const val MIN_REMAINING_SHARE = 0.35f
    private const val DARK_LUMINANCE = 0.012
    private const val BAND_MAX_CHANNEL = 24
    private const val DARK_SHARE = 0.96f
    private const val BAND_EDGE = 0.20f
    private const val BAND_ASYMMETRY = 0.05f
    private const val JPEG_EDGE_LOOKAHEAD = 2
    private const val LINE_SAMPLES = 64
    private const val SHAPE_TOLERANCE = 0.07f
    private val USUAL_CONTENT_ASPECTS = floatArrayOf(1f, 4f / 3f, 16f / 10f, 16f / 9f, 1.85f, 2f, 2.35f, 2.39f)
    private val YTIMG_VIDEO_ID_REGEX = Regex("/vi/([a-zA-Z0-9_-]{11})(?:/([^/?#]+))?")

    // Holds scaled RGB_565 covers (~2 MB) so 4x2/2x2 toggles and 9-tile Quick Picks grids avoid disk I/O.
    private val memoryCache =
        object : LruCache<String, Bitmap>(2 * 1024 * 1024) {
            override fun sizeOf(
                key: String,
                value: Bitmap,
            ): Int = value.byteCount
        }

    internal data class CropRect(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
    ) {
        val width: Int get() = (right - left).coerceAtLeast(0)
        val height: Int get() = (bottom - top).coerceAtLeast(0)
    }

    data class LoadedArtwork(
        val bitmap: Bitmap,
        val cacheFilePath: String,
        val resolvedUri: Uri? = null,
    )

    suspend fun loadBestForUris(
        context: Context,
        uris: List<Uri>,
    ): LoadedArtwork? {
        for (uri in uris.distinct()) {
            val loaded = loadForUri(context, uri)
            if (loaded != null) return loaded
        }
        return null
    }

    suspend fun loadForUri(
        context: Context,
        uri: Uri,
    ): LoadedArtwork? =
        withContext(Dispatchers.IO) {
            val appContext = context.applicationContext
            val dir = File(appContext.cacheDir, CACHE_DIR_NAME).apply { mkdirs() }
            val file = File(dir, "$CACHE_FILE_PREFIX${sha16(uri.toString())}.jpg")

            memoryCache.get(file.absolutePath)?.takeIf { !it.isRecycled }?.let { cached ->
                return@withContext LoadedArtwork(cached, file.absolutePath, resolvedUri = uri)
            }

            if (file.isFile && file.length() > 0L) {
                decodeSafeRgb565(file)?.let { decoded ->
                    memoryCache.put(file.absolutePath, decoded)
                    return@withContext LoadedArtwork(decoded, file.absolutePath, resolvedUri = uri)
                }
            }

            val squareRgb565 = fetchAndNormalizeSquareRgb565(appContext, uri) ?: return@withContext null

            runCatching {
                file.outputStream().use { out ->
                    squareRgb565.compress(Bitmap.CompressFormat.JPEG, 90, out)
                }
                pruneOldCacheFiles(dir, keepFile = file)
            }

            memoryCache.put(file.absolutePath, squareRgb565)
            LoadedArtwork(squareRgb565, file.absolutePath, resolvedUri = uri)
        }

    fun decodeCachedPath(path: String?): Bitmap? {
        if (path.isNullOrBlank()) return null
        memoryCache.get(path)?.takeIf { !it.isRecycled }?.let { return it }
        val file = File(path)
        if (!file.isFile || file.length() <= 0L) return null
        return decodeSafeRgb565(file)?.also { memoryCache.put(path, it) }
    }

    /**
     * Scales an already-square artwork bitmap into an exact [targetSidePx]×[targetSidePx]
     * [Bitmap.Config.RGB_565] bitmap for Quick Picks widget tiles within Binder IPC limits.
     */
    fun scaleSquareRgb565(
        source: Bitmap,
        targetSidePx: Int,
    ): Bitmap {
        val side = targetSidePx.coerceAtLeast(16)
        if (source.width == side && source.height == side && source.config == Bitmap.Config.RGB_565) {
            return source
        }
        val output = Bitmap.createBitmap(side, side, Bitmap.Config.RGB_565)
        val canvas = Canvas(output)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        val srcSide = minOf(source.width, source.height).coerceAtLeast(1)
        val srcLeft = (source.width - srcSide) / 2
        val srcTop = (source.height - srcSide) / 2
        canvas.drawBitmap(
            source,
            Rect(srcLeft, srcTop, srcLeft + srcSide, srcTop + srcSide),
            Rect(0, 0, side, side),
            paint,
        )
        return output
    }

    fun trimMemory() {
        memoryCache.evictAll()
    }

    /**
     * Expands an HTTP/HTTPS artwork URL into prioritized fetch candidates:
     * - Google CDN (`googleusercontent.com` / `ggpht.com`) upgrades small thumbnails to [FETCH_SIZE_PX].
     * - YouTube video thumbnails (`i.ytimg.com` / `img.youtube.com`) try crisp 16:9 `hq720.jpg` first
     *   (no 4:3 baked-in letterbox bars) before falling back to the original URL / `hqdefault.jpg`.
     */
    internal fun resolveCandidateUrls(rawUrl: String): List<String> {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return emptyList()

        val lower = trimmed.lowercase()
        if (lower.contains("googleusercontent.com") || lower.contains("ggpht.com")) {
            val resized =
                trimmed.resize(
                    width = FETCH_SIZE_PX,
                    height = FETCH_SIZE_PX,
                    ytimgResizePolicy = YtimgResizePolicy.PreserveOriginal,
                )
            return listOf(resized, trimmed).distinct()
        }

        if (lower.contains("ytimg.com") || lower.contains("img.youtube.com")) {
            val match = YTIMG_VIDEO_ID_REGEX.find(trimmed)
            if (match != null) {
                val videoId = match.groupValues[1]
                val variant = match.groupValues.getOrNull(2)?.substringBefore('.')?.lowercase().orEmpty()
                val hq720 = buildYTThumbnailUrl(videoId, YTThumbQuality.HQ720)
                val hq = buildYTThumbnailUrl(videoId, YTThumbQuality.HQ)
                return when (variant) {
                    "maxresdefault" -> listOf(trimmed, hq720, hq)
                    "hq720" -> listOf(trimmed, hq)
                    "hqdefault", "sddefault", "mqdefault", "default", "0", "1", "2", "3" ->
                        listOf(hq720, trimmed, hq)
                    else -> listOf(hq720, trimmed)
                }.distinct()
            }
        }

        return listOf(trimmed)
    }

    internal fun isYouTubePlaceholder(
        url: String,
        width: Int,
        height: Int,
    ): Boolean {
        val lower = url.lowercase()
        val isUpgradedYtimg =
            (lower.contains("ytimg.com") || lower.contains("img.youtube.com")) &&
                (lower.contains("/hq720.") || lower.contains("/maxresdefault."))
        return isUpgradedYtimg && width <= 120 && height <= 90
    }

    private suspend fun fetchAndNormalizeSquareRgb565(
        context: Context,
        uri: Uri,
    ): Bitmap? {
        val scheme = uri.scheme?.lowercase()
        if (scheme == "content" || scheme == "file") {
            return try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, bounds)
                }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
                val opts =
                    BitmapFactory.Options().apply {
                        inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, FETCH_SIZE_PX)
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                val raw =
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        BitmapFactory.decodeStream(stream, null, opts)
                    } ?: return null
                try {
                    centerCropAndScaleRgb565(raw, MAX_ARTWORK_PX)
                } finally {
                    if (!raw.isRecycled) raw.recycle()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }

        if (scheme == "http" || scheme == "https") {
            val loader = SingletonImageLoader.get(context)
            val candidates = resolveCandidateUrls(uri.toString())
            for ((index, candidateUrl) in candidates.withIndex()) {
                val hasFallback = index < candidates.lastIndex
                val decoded =
                    try {
                        val request =
                            ImageRequest
                                .Builder(context)
                                .data(candidateUrl)
                                .size(FETCH_SIZE_PX, FETCH_SIZE_PX)
                                .scale(Scale.FILL)
                                .allowHardware(false)
                                .build()
                        val result = loader.execute(request)
                        if (result is SuccessResult) result.image.toBitmap() else null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                if (decoded == null) continue
                if (hasFallback && isYouTubePlaceholder(candidateUrl, decoded.width, decoded.height)) {
                    continue
                }
                // Never recycle the bitmap returned by Coil as it may be shared in MemoryCache.
                return centerCropAndScaleRgb565(decoded, MAX_ARTWORK_PX)
            }
            return null
        }

        return null
    }

    private fun decodeSafeRgb565(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts =
            BitmapFactory.Options().apply {
                inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, MAX_ARTWORK_PX)
                inPreferredConfig = Bitmap.Config.RGB_565
            }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        if (decoded.width == decoded.height && decoded.width <= MAX_ARTWORK_PX && decoded.config == Bitmap.Config.RGB_565) {
            return decoded
        }
        return try {
            centerCropAndScaleRgb565(decoded, MAX_ARTWORK_PX)
        } finally {
            if (!decoded.isRecycled) decoded.recycle()
        }
    }

    internal fun centerCropAndScaleRgb565(
        source: Bitmap,
        maxSidePx: Int,
    ): Bitmap {
        val srcW = source.width.coerceAtLeast(1)
        val srcH = source.height.coerceAtLeast(1)
        val cropRect = resolveCropRectForBitmap(source, srcW, srcH)
        val targetSide = minOf(cropRect.width, cropRect.height).coerceAtMost(maxSidePx).coerceAtLeast(1)

        val output = Bitmap.createBitmap(targetSide, targetSide, Bitmap.Config.RGB_565)
        val canvas = Canvas(output)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        canvas.drawBitmap(
            source,
            Rect(cropRect.left, cropRect.top, cropRect.right, cropRect.bottom),
            Rect(0, 0, targetSide, targetSide),
            paint,
        )
        return output
    }

    private fun resolveCropRectForBitmap(
        source: Bitmap,
        srcW: Int,
        srcH: Int,
    ): CropRect {
        if (abs(srcW - srcH) <= SQUARE_TOLERANCE_PX) {
            val side = minOf(srcW, srcH)
            val left = (srcW - side) / 2
            val top = (srcH - side) / 2
            return CropRect(left, top, left + side, top + side)
        }

        val needsDownscaleForAnalysis = maxOf(srcW, srcH) > 640
        val analysisBitmap =
            if (needsDownscaleForAnalysis) {
                val scale = MAX_ANALYSIS_SIDE_PX.toFloat() / maxOf(srcW, srcH).toFloat()
                val aw = (srcW * scale).roundToInt().coerceAtLeast(1)
                val ah = (srcH * scale).roundToInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(source, aw, ah, true)
            } else {
                source
            }

        return try {
            val aw = analysisBitmap.width
            val ah = analysisBitmap.height
            val pixels = IntArray(aw * ah)
            analysisBitmap.getPixels(pixels, 0, aw, 0, 0, aw, ah)
            val smallCrop = computeSquareCropRect(pixels, aw, ah)
            if (!needsDownscaleForAnalysis) {
                smallCrop
            } else {
                val scaleX = srcW.toFloat() / aw.toFloat()
                val scaleY = srcH.toFloat() / ah.toFloat()
                val rawLeft = (smallCrop.left * scaleX).roundToInt().coerceIn(0, srcW - 1)
                val rawTop = (smallCrop.top * scaleY).roundToInt().coerceIn(0, srcH - 1)
                val rawRight = (smallCrop.right * scaleX).roundToInt().coerceIn(rawLeft + 1, srcW)
                val rawBottom = (smallCrop.bottom * scaleY).roundToInt().coerceIn(rawTop + 1, srcH)
                val side = minOf(rawRight - rawLeft, rawBottom - rawTop).coerceAtLeast(1)
                val left = rawLeft + ((rawRight - rawLeft) - side) / 2
                val top = rawTop + ((rawBottom - rawTop) - side) / 2
                CropRect(left, top, left + side, top + side)
            }
        } finally {
            if (analysisBitmap !== source && !analysisBitmap.isRecycled) {
                analysisBitmap.recycle()
            }
        }
    }

    /**
     * Pure-pixel 1:1 square crop computation:
     * - Already-square covers (within [SQUARE_TOLERANCE_PX]) preserve intentional black borders.
     * - Non-square video thumbnails first trim symmetric neutral-black letterbox bars (top/bottom),
     *   then symmetric pillarbox bars (left/right) inside the trimmed vertical span, and finally take
     *   the largest centered 1:1 square of the remaining picture.
     */
    internal fun computeSquareCropRect(
        pixels: IntArray,
        width: Int,
        height: Int,
    ): CropRect {
        if (width <= 0 || height <= 0 || pixels.size < width * height) {
            val safeSide = minOf(width, height).coerceAtLeast(1)
            return CropRect(0, 0, safeSide, safeSide)
        }

        if (abs(width - height) <= SQUARE_TOLERANCE_PX) {
            val side = minOf(width, height)
            val left = (width - side) / 2
            val top = (height - side) / 2
            return CropRect(left, top, left + side, top + side)
        }

        val (trimTop, trimBottom) =
            detectBlackBands(
                pixels = pixels,
                stride = width,
                primaryStart = 0,
                primaryEnd = height,
                crossStart = 0,
                crossEnd = width,
                isRows = true,
            )
        val contentTop = trimTop
        val contentBottom = (height - trimBottom).coerceAtLeast(contentTop + 1)

        val (trimLeft, trimRight) =
            detectBlackBands(
                pixels = pixels,
                stride = width,
                primaryStart = 0,
                primaryEnd = width,
                crossStart = contentTop,
                crossEnd = contentBottom,
                isRows = false,
            )
        val contentLeft = trimLeft
        val contentRight = (width - trimRight).coerceAtLeast(contentLeft + 1)

        val contentW = contentRight - contentLeft
        val contentH = contentBottom - contentTop
        val side = minOf(contentW, contentH).coerceAtLeast(1)
        val cropLeft = contentLeft + (contentW - side) / 2
        val cropTop = contentTop + (contentH - side) / 2
        return CropRect(cropLeft, cropTop, cropLeft + side, cropTop + side)
    }

    private fun detectBlackBands(
        pixels: IntArray,
        stride: Int,
        primaryStart: Int,
        primaryEnd: Int,
        crossStart: Int,
        crossEnd: Int,
        isRows: Boolean,
    ): Pair<Int, Int> {
        val primaryLen = primaryEnd - primaryStart
        val crossLen = crossEnd - crossStart
        if (primaryLen <= 4 || crossLen <= 4) return 0 to 0

        val cap = (primaryLen * MAX_BAND_SHARE).toInt()
        if (cap <= 0) return 0 to 0

        fun blackShare(lineIndex: Int): Float {
            val step = maxOf(1, crossLen / LINE_SAMPLES)
            var black = 0
            var total = 0
            var c = crossStart
            while (c < crossEnd) {
                val argb =
                    if (isRows) {
                        pixels[lineIndex * stride + c]
                    } else {
                        pixels[c * stride + lineIndex]
                    }
                if (isBandBlack(argb)) black++
                total++
                c += step
            }
            return if (total == 0) 0f else black.toFloat() / total.toFloat()
        }

        fun scanFromEdge(lineAt: (Int) -> Int): Int? {
            var n = 0
            while (n < cap && blackShare(lineAt(n)) >= DARK_SHARE) n++
            if (n == 0 || n >= cap) return null
            // Tolerate 1-2px JPEG DCT ringing rows at the letterbox edge while still rejecting
            // gradual fades or dark vignettes that have no sharp picture start.
            for (offset in 0..JPEG_EDGE_LOOKAHEAD) {
                val edgeIndex = n + offset
                if (edgeIndex >= cap) break
                if (1f - blackShare(lineAt(edgeIndex)) >= BAND_EDGE) {
                    return edgeIndex
                }
            }
            return null
        }

        val start = scanFromEdge { primaryStart + it } ?: return 0 to 0
        val end = scanFromEdge { primaryEnd - 1 - it } ?: return 0 to 0
        if (abs(start - end) > primaryLen * BAND_ASYMMETRY + 3) return 0 to 0

        val rest = (primaryLen - start - end).toFloat()
        if (rest < primaryLen * MIN_REMAINING_SHARE) return 0 to 0

        val shape = if (isRows) crossLen.toFloat() / rest else rest / crossLen.toFloat()
        if (USUAL_CONTENT_ASPECTS.none { abs(shape / it - 1f) <= SHAPE_TOLERANCE }) return 0 to 0
        return start to end
    }

    private fun isBandBlack(argb: Int): Boolean {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        if (max(r, max(g, b)) > BAND_MAX_CHANNEL) return false
        return relativeLuminance(r, g, b) < DARK_LUMINANCE
    }

    private fun relativeLuminance(
        r: Int,
        g: Int,
        b: Int,
    ): Double {
        fun channel(v: Int): Double {
            val c = v / 255.0
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(r) + 0.7152 * channel(g) + 0.0722 * channel(b)
    }

    internal fun computeInSampleSize(
        width: Int,
        height: Int,
        targetSidePx: Int,
    ): Int {
        var sample = 1
        val minDim = min(width, height)
        while (minDim / (sample * 2) >= targetSidePx) {
            sample *= 2
        }
        return sample.coerceAtLeast(1)
    }

    private fun pruneOldCacheFiles(
        dir: File,
        keepFile: File,
    ) {
        val files =
            dir
                .listFiles { f -> f.isFile && f.name.startsWith("art_") }
                ?.sortedByDescending { it.lastModified() }
                .orEmpty()
        files.drop(MAX_DISK_CACHE_FILES).forEach { stale ->
            if (stale.absolutePath != keepFile.absolutePath) {
                stale.delete()
            }
        }
    }

    private fun sha16(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }
}
