/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 *
 * Adapted from BitChord's SignatureInk.kt (github.com/kushagrasinghx/BitChord, GPL-3.0).
 */

package app.vibra.canvas

import android.graphics.Bitmap
import coil3.size.Size
import coil3.transform.Transformation
import kotlin.math.roundToInt

/** Tight pixel bounding box `[left, top, right, bottom]` (inclusive) for trimming transparent edges. */
internal data class PixelBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = right - left + 1
    val height: Int get() = bottom - top + 1
}

/**
 * Pure pixel processor for artist signatures:
 *  - [transformPixelsInPlace]: converts scanned signatures (dark ink on white paper) AND already
 *    transparent dark-ink PNGs into crisp white strokes on transparency.
 *  - [tintOpaqueToWhiteInPlace]: tints already-transparent vector rasterizations (SVG) into pure
 *    white while preserving anti-aliased alpha edges.
 *  - [findOpaqueBounds]: locates the tight non-transparent bounding box so excess transparent
 *    padding in Wikimedia SVGs/PNGs never shrinks the rendered signature.
 */
internal object SignatureInkProcessor {
    private const val PAPER_LUMINANCE = 0.92f
    private const val TRANSPARENT_ALPHA = 0.05f
    private const val SCAN_BACKGROUND_FRACTION = 0.55f
    private const val BOUNDS_ALPHA_THRESHOLD = 14

    fun transformPixelsInPlace(pixels: IntArray): Boolean {
        if (pixels.isEmpty()) return false

        var backgroundCount = 0
        for (pixel in pixels) {
            val inAlpha = (pixel ushr 24) / 255f
            if (inAlpha <= TRANSPARENT_ALPHA || luminance(pixel) >= PAPER_LUMINANCE) {
                backgroundCount++
            }
        }
        if (backgroundCount.toFloat() / pixels.size < SCAN_BACKGROUND_FRACTION) {
            return false
        }

        for (i in pixels.indices) {
            val pixel = pixels[i]
            val inAlpha = (pixel ushr 24) / 255f
            if (inAlpha <= 0f) {
                pixels[i] = 0
                continue
            }
            val darkness = 1f - luminance(pixel)
            if (darkness <= 0.02f) {
                pixels[i] = 0
                continue
            }
            val outAlpha = (darkness * inAlpha * 255f).roundToInt().coerceIn(0, 255)
            pixels[i] = (outAlpha shl 24) or 0x00FFFFFF
        }
        return true
    }

    /** Paints every pixel with non-zero alpha pure white, preserving its alpha channel. */
    fun tintOpaqueToWhiteInPlace(pixels: IntArray) {
        for (i in pixels.indices) {
            val alpha = pixelAlpha(pixels[i])
            pixels[i] = if (alpha == 0) 0 else (alpha shl 24) or 0x00FFFFFF
        }
    }

    /** Finds the tight bounding box of pixels with `alpha >= threshold`, or `null` if fully empty. */
    fun findOpaqueBounds(
        pixels: IntArray,
        width: Int,
        height: Int,
        alphaThreshold: Int = BOUNDS_ALPHA_THRESHOLD,
    ): PixelBounds? {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return null
        var minX = width
        var minY = height
        var maxX = -1
        var maxY = -1
        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                if (pixelAlpha(pixels[rowOffset + x]) >= alphaThreshold) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < minX || maxY < minY) return null
        return PixelBounds(minX, minY, maxX, maxY)
    }

    /** Crops [source] to its tight opaque ink bounds with a small safety margin. */
    fun trimTransparentMargins(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= 2 || h <= 2) return source
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        val bounds = findOpaqueBounds(pixels, w, h) ?: return source

        val pad = (maxOf(bounds.width, bounds.height) * 0.02f).roundToInt().coerceAtLeast(2)
        val left = (bounds.left - pad).coerceAtLeast(0)
        val top = (bounds.top - pad).coerceAtLeast(0)
        val right = (bounds.right + pad).coerceAtMost(w - 1)
        val bottom = (bounds.bottom + pad).coerceAtMost(h - 1)
        val cropW = right - left + 1
        val cropH = bottom - top + 1
        if (cropW >= w && cropH >= h) return source
        return Bitmap.createBitmap(source, left, top, cropW, cropH)
    }

    private fun pixelAlpha(pixel: Int): Int = (pixel ushr 24) and 0xFF

    private fun luminance(pixel: Int): Float {
        val r = ((pixel ushr 16) and 0xFF) / 255f
        val g = ((pixel ushr 8) and 0xFF) / 255f
        val b = (pixel and 0xFF) / 255f
        return 0.299f * r + 0.587f * g + 0.114f * b
    }
}

/** Coil 3 [Transformation] applying [SignatureInkProcessor] to raster artist signature scans. */
object SignatureInkTransformation : Transformation() {
    override val cacheKey: String = "vibra-signature-ink-v2"

    override suspend fun transform(
        input: Bitmap,
        size: Size,
    ): Bitmap {
        val width = input.width
        val height = input.height
        if (width <= 0 || height <= 0) return input

        val pixels = IntArray(width * height)
        input.getPixels(pixels, 0, width, 0, 0, width, height)

        if (!SignatureInkProcessor.transformPixelsInPlace(pixels)) {
            return input
        }

        val transformed =
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
                it.setPixels(pixels, 0, width, 0, 0, width, height)
            }
        return SignatureInkProcessor.trimTransparentMargins(transformed)
    }
}
