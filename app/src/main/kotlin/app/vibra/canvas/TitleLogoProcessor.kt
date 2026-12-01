/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 *
 * Paper-backdrop removal inspired by Zenith's AlbumLogoPaperTransformation
 * (github.com/rezapranata089-bit/Zenith, GPL-3.0), extended for Vibra's Noir
 * theme with opaque-photo rejection, dark-monochrome ink lifting, and tight
 * transparent margin trimming.
 */

package app.vibra.canvas

import android.graphics.Bitmap
import kotlin.math.roundToInt

/**
 * Pure pixel processor preparing artist & album title logos for Vibra's dark Noir hero:
 *  1. Strips uniform opaque white paper backdrops (e.g. logos saved on a white canvas)
 *     while keeping all ink colours intact.
 *  2. Strips uniform opaque pure-black backdrops when the image is a bright logo on black
 *     (e.g. JPEG wordmarks like `The Weeknd logo.jpeg`).
 *  3. Rejects opaque non-transparent images whose corners are neither uniform white paper
 *     nor uniform black (prevents rectangular festival posters / photos from rendering as logos).
 *  4. Tints dark monochrome logos (e.g. black SVG wordmarks) to crisp white so they remain
 *     legible on dark backgrounds, while preserving colourful or already-bright brand logos.
 */
internal object TitleLogoProcessor {
    private const val CORNER_ALPHA_MIN = 245
    private const val PAPER_CORNER_MIN = 242
    private const val PAPER_MIN = 250
    private const val PAPER_INK_MAX = 215

    private const val BLACK_CORNER_MAX = 18
    private const val BLACK_BG_MAX = 18
    private const val BLACK_INK_MIN = 58
    private const val BLACK_BG_FRACTION_MIN = 0.40f

    private const val VISIBLE_ALPHA_MIN = 32
    private const val CHROMA_COLORFUL_MIN = 42
    private const val COLORFUL_FRACTION_MAX = 0.14f
    private const val DARK_MONO_LUMINANCE_MAX = 0.42f

    /**
     * Processes ARGB [pixels] in place. Returns `true` if the resulting buffer is a valid
     * transparent logo ready to render, or `false` if the image looks like an opaque photo/poster
     * or ended up completely blank.
     */
    fun processPixelsInPlace(
        pixels: IntArray,
        width: Int,
        height: Int,
        allowDarkMonochromeTint: Boolean = true,
    ): Boolean {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return false

        val corners =
            intArrayOf(
                pixels[0],
                pixels[width - 1],
                pixels[(height - 1) * width],
                pixels[height * width - 1],
            )
        val allCornersOpaque = corners.all { alpha(it) >= CORNER_ALPHA_MIN }

        if (allCornersOpaque) {
            when {
                corners.all { isWhitePaperCorner(it) } -> stripWhitePaper(pixels)
                corners.all { isBlackBackdropCorner(it) } -> {
                    if (!stripBlackBackdrop(pixels)) return false
                }

                else -> {
                    // Opaque corners with non-uniform / coloured background -> likely a photo or poster.
                    return false
                }
            }
        }

        var visibleCount = 0
        var colorfulCount = 0
        var luminanceSum = 0.0
        for (pixel in pixels) {
            val a = alpha(pixel)
            if (a < VISIBLE_ALPHA_MIN) continue
            visibleCount++
            val r = (pixel ushr 16) and 0xFF
            val g = (pixel ushr 8) and 0xFF
            val b = pixel and 0xFF
            val chroma = maxOf(r, g, b) - minOf(r, g, b)
            if (chroma >= CHROMA_COLORFUL_MIN) colorfulCount++
            luminanceSum += (0.299 * r + 0.587 * g + 0.114 * b) / 255.0
        }

        if (visibleCount == 0) return false

        if (allowDarkMonochromeTint) {
            val colorfulFraction = colorfulCount.toFloat() / visibleCount
            val meanLuminance = (luminanceSum / visibleCount).toFloat()
            if (colorfulFraction < COLORFUL_FRACTION_MAX && meanLuminance < DARK_MONO_LUMINANCE_MAX) {
                SignatureInkProcessor.tintOpaqueToWhiteInPlace(pixels)
            }
        }

        return true
    }

    /** Processes [source] into a trimmed, transparent ARGB_8888 bitmap, or `null` if unsuitable. */
    fun processBitmap(
        source: Bitmap,
        allowDarkMonochromeTint: Boolean = true,
    ): Bitmap? {
        val working =
            if (source.config == Bitmap.Config.ARGB_8888 && source.isMutable) {
                source
            } else {
                source.copy(Bitmap.Config.ARGB_8888, true) ?: return null
            }
        val w = working.width
        val h = working.height
        val pixels = IntArray(w * h)
        working.getPixels(pixels, 0, w, 0, 0, w, h)
        if (!processPixelsInPlace(pixels, w, h, allowDarkMonochromeTint = allowDarkMonochromeTint)) {
            if (working !== source) working.recycle()
            return null
        }
        working.setPixels(pixels, 0, w, 0, 0, w, h)
        val trimmed = SignatureInkProcessor.trimTransparentMargins(working)
        if (trimmed !== working && working !== source) working.recycle()
        return trimmed
    }

    private fun stripWhitePaper(pixels: IntArray) {
        for (i in pixels.indices) {
            val pixel = pixels[i]
            val inAlpha = alpha(pixel)
            if (inAlpha == 0) continue
            val lowest = minOf((pixel ushr 16) and 0xFF, (pixel ushr 8) and 0xFF, pixel and 0xFF)
            val keep =
                when {
                    lowest >= PAPER_MIN -> 0f
                    lowest <= PAPER_INK_MAX -> 1f
                    else -> (PAPER_MIN - lowest).toFloat() / (PAPER_MIN - PAPER_INK_MAX)
                }
            val outAlpha = (keep * inAlpha).roundToInt().coerceIn(0, 255)
            pixels[i] = if (outAlpha == 0) 0 else (outAlpha shl 24) or (pixel and 0x00FFFFFF)
        }
    }

    private fun stripBlackBackdrop(pixels: IntArray): Boolean {
        var darkCount = 0
        for (pixel in pixels) {
            val highest = maxOf((pixel ushr 16) and 0xFF, (pixel ushr 8) and 0xFF, pixel and 0xFF)
            if (highest <= BLACK_BG_MAX) darkCount++
        }
        if (darkCount.toFloat() / pixels.size < BLACK_BG_FRACTION_MIN) return false

        for (i in pixels.indices) {
            val pixel = pixels[i]
            val inAlpha = alpha(pixel)
            if (inAlpha == 0) continue
            val highest = maxOf((pixel ushr 16) and 0xFF, (pixel ushr 8) and 0xFF, pixel and 0xFF)
            val keep =
                when {
                    highest <= BLACK_BG_MAX -> 0f
                    highest >= BLACK_INK_MIN -> 1f
                    else -> (highest - BLACK_BG_MAX).toFloat() / (BLACK_INK_MIN - BLACK_BG_MAX)
                }
            val outAlpha = (keep * inAlpha).roundToInt().coerceIn(0, 255)
            pixels[i] = if (outAlpha == 0) 0 else (outAlpha shl 24) or (pixel and 0x00FFFFFF)
        }
        return true
    }

    private fun isWhitePaperCorner(pixel: Int): Boolean {
        if (alpha(pixel) < CORNER_ALPHA_MIN) return false
        val lowest = minOf((pixel ushr 16) and 0xFF, (pixel ushr 8) and 0xFF, pixel and 0xFF)
        return lowest >= PAPER_CORNER_MIN
    }

    private fun isBlackBackdropCorner(pixel: Int): Boolean {
        if (alpha(pixel) < CORNER_ALPHA_MIN) return false
        val highest = maxOf((pixel ushr 16) and 0xFF, (pixel ushr 8) and 0xFF, pixel and 0xFF)
        return highest <= BLACK_CORNER_MAX
    }

    private fun alpha(pixel: Int): Int = (pixel ushr 24) and 0xFF
}
