/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.lyrics

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristic
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import app.vibra.ui.theme.VibraIcons
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.R
import androidx.compose.ui.graphics.Color as ComposeColor

private const val Margin = 72
private const val TextWidth = LyricsCardWidth - 2 * Margin
private const val MinVerseFontSize = 34
private const val MaxSquareVerseFontSize = 56
private const val MaxStoryVerseFontSize = 72

private val SrgbToLinearLut =
    DoubleArray(256) { value ->
        val s = value / 255.0
        if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
    }

private data class RenderedVerseBlock(
    val gapEllipsis: StaticLayout?,
    val primary: StaticLayout,
    val translation: StaticLayout?,
)

private data class FittedVersesLayout(
    val blocks: List<RenderedVerseBlock>,
    val verseGap: Int,
    val translationGap: Int,
    val ellipsisTopGap: Int,
    val ellipsisBottomGap: Int,
    val totalHeight: Int,
)

internal suspend fun loadLyricsCardCover(context: Context, url: String?): Bitmap? {
    if (url.isNullOrBlank()) return null
    return withTimeoutOrNull(4_000L) {
        val request =
            ImageRequest.Builder(context)
                .data(url)
                .size(512)
                .allowHardware(false)
                .build()
        context.imageLoader.execute(request).image?.toBitmap()
    }
}

/** Returns null when there are no verses or the excerpt cannot fit at a readable type size. */
internal suspend fun renderLyricsCard(
    context: Context,
    content: LyricsCardContent,
    options: LyricsCardRenderOptions,
    cover: Bitmap?,
    fallbackPrimary: ComposeColor,
    @Suppress("UNUSED_PARAMETER") fallbackOnPrimary: ComposeColor,
): Bitmap? {
    if (content.verses.isEmpty()) return null
    return withContext(Dispatchers.Default) {
        val format = options.format
        val style = options.style
        val story = format == LyricsCardFormat.Story
        val height = format.height
        val rawCoverOpaque = (content.rawCoverColor ?: fallbackPrimary.toArgb()) or 0xFF000000.toInt()
        val coverPalette =
            if (style == LyricsCardStyle.Cover) {
                resolveCoverCardPalette(rawCoverOpaque)
            } else {
                null
            }
        val darkBackground = Color.rgb(18, 18, 21)
        val lightBackground = Color.rgb(245, 243, 239)
        val ink =
            when (style) {
                LyricsCardStyle.Cover -> requireNotNull(coverPalette).inkArgb
                LyricsCardStyle.Atmosphere -> Color.WHITE
                LyricsCardStyle.Dark -> Color.rgb(245, 245, 247)
                LyricsCardStyle.Light -> Color.rgb(23, 19, 27)
            }

        val baseFont = context.resources.getFont(R.font.vibra_google_sans_flex)
        val coverSize = if (story) 104 else 84
        val headerTop = if (story) 264 else Margin
        val footerInset = if (story) 280 else Margin
        val logoSize = if (story) 64 else 46
        val (logoW, logoH) = computeVibraLogoSize(logoSize)
        val logoY = height - footerInset - logoH
        val versesTop = headerTop + coverSize + 64
        val versesBottom = logoY - 36
        val availableVersesHeight = versesBottom - versesTop
        if (availableVersesHeight <= 0) return@withContext null

        var low = MinVerseFontSize
        var high = if (story) MaxStoryVerseFontSize else MaxSquareVerseFontSize
        var bestSize: Int? = null
        while (low <= high) {
            currentCoroutineContext().ensureActive()
            val size = (low + high) / 2
            val candidate =
                layoutVerses(
                    verses = content.verses,
                    font = baseFont,
                    size = size,
                    story = story,
                    ink = ink,
                    translationColor = ink,
                    ellipsisColor = ink,
                    includeTranslation = options.includeTranslation,
                )
            if (candidate.totalHeight <= availableVersesHeight) {
                bestSize = size
                low = size + 1
            } else {
                high = size - 1
            }
        }
        val fittedSize = bestSize ?: return@withContext null

        val bitmap = Bitmap.createBitmap(LyricsCardWidth, height, Bitmap.Config.ARGB_8888)
        try {
            currentCoroutineContext().ensureActive()
            val canvas = Canvas(bitmap)
            val contrastBackgrounds =
                drawCardBackground(
                    canvas = canvas,
                    style = style,
                    cover = cover,
                    coverPalette = coverPalette,
                    rawCoverOpaque = rawCoverOpaque,
                    darkBackground = darkBackground,
                    lightBackground = lightBackground,
                    width = LyricsCardWidth,
                    height = height,
                )

            currentCoroutineContext().ensureActive()
            val subtitleAlpha = worstContrastAlpha(ink, contrastBackgrounds, preferredAlpha = 204)
            val translationAlpha = worstContrastAlpha(ink, contrastBackgrounds, preferredAlpha = 184)
            val translationColor = ColorUtils.setAlphaComponent(ink, translationAlpha)
            val ellipsisColor = ColorUtils.setAlphaComponent(ink, 144)

            val fitted =
                layoutVerses(
                    verses = content.verses,
                    font = baseFont,
                    size = fittedSize,
                    story = story,
                    ink = ink,
                    translationColor = translationColor,
                    ellipsisColor = ellipsisColor,
                    includeTranslation = options.includeTranslation,
                )

            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val coverBounds =
                RectF(
                    Margin.toFloat(),
                    headerTop.toFloat(),
                    (Margin + coverSize).toFloat(),
                    (headerTop + coverSize).toFloat(),
                )
            canvas.save()
            val radius = if (story) 30f else 24f
            val clip = Path().apply { addRoundRect(coverBounds, radius, radius, Path.Direction.CW) }
            canvas.clipPath(clip)
            if (cover == null || cover.width <= 0 || cover.height <= 0) {
                paint.color = ColorUtils.setAlphaComponent(ink, 46)
                canvas.drawRect(coverBounds, paint)
                val noteSize = coverSize / 2
                val noteInset = (coverSize - noteSize) / 2
                drawCardIcon(
                    context = context,
                    icon = VibraIcons.MusicNote,
                    canvas = canvas,
                    color = ink,
                    x = Margin + noteInset,
                    y = headerTop + noteInset,
                    width = noteSize,
                    height = noteSize,
                )
            } else {
                paint.alpha = 255
                val side = minOf(cover.width, cover.height)
                val left = (cover.width - side) / 2
                val top = (cover.height - side) / 2
                canvas.drawBitmap(cover, Rect(left, top, left + side, top + side), coverBounds, paint)
            }
            canvas.restore()

            val metaX = Margin + coverSize + 22
            val metaWidth = LyricsCardWidth - Margin - metaX
            val title =
                cardText(
                    text = content.title,
                    font = baseFont,
                    size = if (story) 44f else 36f,
                    color = ink,
                    width = metaWidth,
                    maxLines = 1,
                    weight = 600,
                    trackingEm = -0.01f,
                )
            val subtitle =
                cardText(
                    text = content.subtitle,
                    font = baseFont,
                    size = if (story) 34f else 28f,
                    color = ColorUtils.setAlphaComponent(ink, subtitleAlpha),
                    width = metaWidth,
                    maxLines = 1,
                    weight = 500,
                )
            val subtitleHeight = subtitle.height.takeIf { content.subtitle.isNotBlank() } ?: 0
            val metaY = headerTop + (coverSize - title.height - subtitleHeight).coerceAtLeast(0) / 2
            canvas.drawLayout(title, metaX, metaY)
            if (subtitleHeight > 0) canvas.drawLayout(subtitle, metaX, metaY + title.height)

            val remainingHeight = (versesBottom - versesTop - fitted.totalHeight).coerceAtLeast(0)
            var verseY =
                if (story) {
                    versesTop + (remainingHeight * 0.44f).roundToInt()
                } else {
                    versesTop + remainingHeight / 2
                }
            fitted.blocks.forEachIndexed { index, block ->
                currentCoroutineContext().ensureActive()
                if (index > 0) {
                    if (block.gapEllipsis != null) {
                        verseY += fitted.ellipsisTopGap
                        canvas.drawLayout(block.gapEllipsis, Margin, verseY)
                        verseY += block.gapEllipsis.height + fitted.ellipsisBottomGap
                    } else {
                        verseY += fitted.verseGap
                    }
                }
                canvas.drawLayout(block.primary, Margin, verseY)
                verseY += block.primary.height
                if (block.translation != null) {
                    verseY += fitted.translationGap
                    canvas.drawLayout(block.translation, Margin, verseY)
                    verseY += block.translation.height
                }
            }

            drawCardIcon(
                context = context,
                icon = R.drawable.ic_vibra_logo,
                canvas = canvas,
                color = ink,
                x = Margin,
                y = logoY,
                width = logoW,
                height = logoH,
            )
            val signature =
                cardText(
                    text = "vibra",
                    font = baseFont,
                    size = if (story) 56f else 40f,
                    color = ink,
                    width = 280,
                    maxLines = 1,
                    weight = 950,
                    trackingEm = -0.015f,
                )
            val signatureBounds = Rect()
            signature.paint.getTextBounds("vibra", 0, 5, signatureBounds)
            val signatureInkCenter =
                signature.getLineBaseline(0) + (signatureBounds.top + signatureBounds.bottom) / 2f
            val logoCenterY = logoY + logoH / 2f
            val signatureY = (logoCenterY - signatureInkCenter).roundToInt()
            canvas.drawLayout(signature, Margin + logoW + 18, signatureY)

            bitmap
        } catch (t: Throwable) {
            bitmap.recycle()
            throw t
        }
    }
}

private fun layoutVerses(
    verses: List<LyricsCardVerse>,
    font: Typeface,
    size: Int,
    story: Boolean,
    ink: Int,
    translationColor: Int,
    ellipsisColor: Int,
    includeTranslation: Boolean,
): FittedVersesLayout {
    val maxSize = if (story) MaxStoryVerseFontSize else MaxSquareVerseFontSize
    val preferredGap = if (story) 52 else 32
    val verseGap = (preferredGap * size / maxSize).coerceAtLeast(18)
    val translationGap = (size * 0.16f).roundToInt().coerceAtLeast(6)
    val ellipsisTopGap = (verseGap * 0.30f).roundToInt().coerceAtLeast(6)
    val ellipsisBottomGap = (verseGap * 0.55f).roundToInt().coerceAtLeast(10)
    val trackingEm = if (story) -0.015f else -0.01f
    val translationSize = (size * 0.68f).coerceAtLeast(22f)
    val ellipsisSize = (size * 0.64f).coerceAtLeast(24f)

    var totalHeight = 0
    val blocks =
        verses.mapIndexed { index, verse ->
            val verseText = verse.text.trim()
            val rtl = TextDirectionHeuristics.FIRSTSTRONG_LTR.isRtl(verseText, 0, verseText.length)
            val gapEllipsis =
                if (verse.hasGapBefore && index > 0) {
                    cardText(
                        text = "…",
                        font = font,
                        size = ellipsisSize,
                        color = ellipsisColor,
                        width = TextWidth,
                        maxLines = 1,
                        weight = 600,
                        includePad = false,
                        textDirection = if (rtl) TextDirectionHeuristics.RTL else TextDirectionHeuristics.FIRSTSTRONG_LTR,
                    )
                } else {
                    null
                }
            val primary =
                cardText(
                    text = verseText,
                    font = font,
                    size = size.toFloat(),
                    color = ink,
                    width = TextWidth,
                    weight = if (rtl) 600 else 700,
                    trackingEm = trackingEm,
                    fallbackBold = rtl,
                )
            val translationText =
                if (includeTranslation) {
                    verse.translation?.trim()?.takeIf { it.isNotEmpty() }
                } else {
                    null
                }
            val translation =
                translationText?.let { text ->
                    cardText(
                        text = text,
                        font = font,
                        size = translationSize,
                        color = translationColor,
                        width = TextWidth,
                        weight = 500,
                        trackingEm = -0.005f,
                    )
                }

            if (index > 0) {
                totalHeight +=
                    if (gapEllipsis != null) {
                        ellipsisTopGap + gapEllipsis.height + ellipsisBottomGap
                    } else {
                        verseGap
                    }
            }
            totalHeight += primary.height
            if (translation != null) {
                totalHeight += translationGap + translation.height
            }

            RenderedVerseBlock(
                gapEllipsis = gapEllipsis,
                primary = primary,
                translation = translation,
            )
        }

    return FittedVersesLayout(
        blocks = blocks,
        verseGap = verseGap,
        translationGap = translationGap,
        ellipsisTopGap = ellipsisTopGap,
        ellipsisBottomGap = ellipsisBottomGap,
        totalHeight = totalHeight,
    )
}

// Layout.BREAK_STRATEGY_* has the same values as LineBreaker.BREAK_STRATEGY_*, which needs API 29.
@SuppressLint("WrongConstant")
private fun cardText(
    text: String,
    font: Typeface,
    size: Float,
    color: Int,
    width: Int,
    maxLines: Int = Int.MAX_VALUE,
    weight: Int,
    trackingEm: Float = 0f,
    fallbackBold: Boolean = false,
    includePad: Boolean = true,
    textDirection: TextDirectionHeuristic = TextDirectionHeuristics.FIRSTSTRONG_LTR,
): StaticLayout {
    val paint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = font
            textSize = size
            this.color = color
            letterSpacing = trackingEm
            isFakeBoldText = fallbackBold
            setFontVariationSettings("'wght' $weight")
        }
    return StaticLayout.Builder.obtain(text, 0, text.length, paint, width.coerceAtLeast(1))
        .setTextDirection(textDirection)
        .setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY)
        .setIncludePad(includePad)
        .apply {
            if (maxLines != Int.MAX_VALUE) {
                setMaxLines(maxLines).setEllipsize(TextUtils.TruncateAt.END)
            }
        }
        .build()
}

private fun Canvas.drawLayout(layout: StaticLayout, x: Int, y: Int) {
    save()
    translate(x.toFloat(), y.toFloat())
    layout.draw(this)
    restore()
}

private fun drawCardIcon(
    context: Context,
    icon: Int,
    canvas: Canvas,
    color: Int,
    x: Int,
    y: Int,
    width: Int,
    height: Int,
) {
    context.getDrawable(icon)?.mutate()?.apply {
        setTint(color)
        setBounds(x, y, x + width, y + height)
        draw(canvas)
    }
}

private fun worstContrastAlpha(
    ink: Int,
    backgrounds: IntArray,
    preferredAlpha: Int,
    minRatio: Float = 4.5f,
): Int {
    var required = preferredAlpha
    for (bg in backgrounds) {
        val minAlpha = ColorUtils.calculateMinimumAlpha(ink, bg, minRatio)
        val safeMin = if (minAlpha < 0) 255 else minAlpha
        if (safeMin > required) required = safeMin
    }
    return required.coerceIn(0, 255)
}

/**
 * Draws the card backdrop and returns the reference background color(s) used to guarantee
 * WCAG >= 4.5:1 contrast for attenuated subtitle and translation typography.
 */
private suspend fun drawCardBackground(
    canvas: Canvas,
    style: LyricsCardStyle,
    cover: Bitmap?,
    coverPalette: CoverCardPalette?,
    rawCoverOpaque: Int,
    darkBackground: Int,
    lightBackground: Int,
    width: Int,
    height: Int,
): IntArray {
    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    return when (style) {
        LyricsCardStyle.Cover -> {
            val palette = requireNotNull(coverPalette)
            bgPaint.shader =
                LinearGradient(
                    0f,
                    0f,
                    0f,
                    height.toFloat(),
                    palette.topArgb,
                    palette.bottomArgb,
                    Shader.TileMode.CLAMP,
                )
            canvas.drawPaint(bgPaint)
            bgPaint.shader = null
            intArrayOf(palette.topArgb, palette.bottomArgb)
        }
        LyricsCardStyle.Light -> {
            canvas.drawColor(lightBackground)
            intArrayOf(lightBackground)
        }
        LyricsCardStyle.Dark -> {
            val topTint = ColorUtils.blendARGB(darkBackground, rawCoverOpaque, 0.14f)
            bgPaint.shader =
                LinearGradient(
                    0f,
                    0f,
                    0f,
                    height.toFloat(),
                    intArrayOf(topTint, darkBackground),
                    floatArrayOf(0f, 0.55f),
                    Shader.TileMode.CLAMP,
                )
            canvas.drawPaint(bgPaint)
            bgPaint.shader = null
            intArrayOf(topTint, darkBackground)
        }
        LyricsCardStyle.Atmosphere -> {
            if (cover != null && cover.width > 0 && cover.height > 0) {
                val blurW = if (height > width) 108 else 144
                val blurH = if (height > width) 192 else 144
                val (blurred, topLum, bodyLum) = blurCoverForAtmosphere(cover, width, height, blurW, blurH)
                try {
                    bgPaint.shader = null
                    bgPaint.alpha = 255
                    canvas.drawBitmap(blurred, null, Rect(0, 0, width, height), bgPaint)
                } finally {
                    blurred.recycle()
                }
                val topScrimAlpha =
                    maxOf(118, requiredBlackScrimAlpha(topLum, targetWhiteContrast = 7.2))
                        .coerceAtMost(214)
                val bodyScrimAlpha =
                    maxOf(148, topScrimAlpha + 16, requiredBlackScrimAlpha(bodyLum, targetWhiteContrast = 7.5))
                        .coerceAtMost(224)
                val bottomScrimAlpha = maxOf(182, bodyScrimAlpha + 20).coerceAtMost(234)
                bgPaint.shader =
                    LinearGradient(
                        0f,
                        0f,
                        0f,
                        height.toFloat(),
                        intArrayOf(
                            Color.argb(topScrimAlpha, 0, 0, 0),
                            Color.argb(bodyScrimAlpha, 0, 0, 0),
                            Color.argb(bottomScrimAlpha, 0, 0, 0),
                        ),
                        floatArrayOf(0f, 0.5f, 1f),
                        Shader.TileMode.CLAMP,
                    )
                canvas.drawPaint(bgPaint)
                bgPaint.shader = null
                applyAtmosphereGrain(canvas, width, height)
                intArrayOf(
                    scrimmedGreyColor(topLum, topScrimAlpha),
                    scrimmedGreyColor(bodyLum, bodyScrimAlpha),
                )
            } else {
                val darkPrimary = ColorUtils.blendARGB(rawCoverOpaque, Color.BLACK, 0.66f)
                val deeper = ColorUtils.blendARGB(rawCoverOpaque, Color.BLACK, 0.86f)
                bgPaint.shader =
                    LinearGradient(
                        0f,
                        0f,
                        width.toFloat(),
                        height.toFloat(),
                        intArrayOf(darkPrimary, deeper),
                        null,
                        Shader.TileMode.CLAMP,
                    )
                canvas.drawPaint(bgPaint)
                bgPaint.shader = null
                applyAtmosphereGrain(canvas, width, height)
                intArrayOf(darkPrimary, deeper)
            }
        }
    }
}

private data class BlurredAtmosphere(
    val bitmap: Bitmap,
    val topLuminance: Double,
    val bodyLuminance: Double,
)

/**
 * Center-crops [source] to the card aspect ratio first, scales proportionally to [blurW]x[blurH],
 * runs a 3-pass separable box blur, and samples top/body average luminance for adaptive scrimming.
 */
private suspend fun blurCoverForAtmosphere(
    source: Bitmap,
    targetWidth: Int,
    targetHeight: Int,
    blurW: Int,
    blurH: Int,
): BlurredAtmosphere {
    val targetRatio = targetWidth.toFloat() / targetHeight.toFloat()
    val srcRatio = source.width.toFloat() / source.height.toFloat()
    val srcRect =
        if (srcRatio > targetRatio) {
            val cropW = (source.height * targetRatio).roundToInt().coerceIn(1, source.width)
            val left = (source.width - cropW) / 2
            Rect(left, 0, left + cropW, source.height)
        } else {
            val cropH = (source.width / targetRatio).roundToInt().coerceIn(1, source.height)
            val top = (source.height - cropH) / 2
            Rect(0, top, source.width, top + cropH)
        }

    val working = Bitmap.createBitmap(blurW, blurH, Bitmap.Config.ARGB_8888)
    try {
        val scalePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        Canvas(working).drawBitmap(source, srcRect, Rect(0, 0, blurW, blurH), scalePaint)

        val pixels = IntArray(blurW * blurH)
        val temp = IntArray(blurW * blurH)
        working.getPixels(pixels, 0, blurW, 0, 0, blurW, blurH)
        val radius = (minOf(blurW, blurH) / 12).coerceIn(7, 12)
        repeat(3) {
            currentCoroutineContext().ensureActive()
            boxBlurHorizontal(pixels, temp, blurW, blurH, radius)
            currentCoroutineContext().ensureActive()
            boxBlurVertical(temp, pixels, blurW, blurH, radius)
        }
        working.setPixels(pixels, 0, blurW, 0, 0, blurW, blurH)

        val topEnd = (blurH * 0.35f).roundToInt().coerceIn(1, blurH)
        val bodyStart = (blurH * 0.25f).roundToInt().coerceIn(0, blurH - 1)
        val bodyEnd = (blurH * 0.85f).roundToInt().coerceIn(bodyStart + 1, blurH)
        val topLum = averageRegionLuminance(pixels, blurW, 0, topEnd)
        val bodyLum = averageRegionLuminance(pixels, blurW, bodyStart, bodyEnd)

        return BlurredAtmosphere(working, topLum, bodyLum)
    } catch (t: Throwable) {
        working.recycle()
        throw t
    }
}

private fun averageRegionLuminance(
    pixels: IntArray,
    width: Int,
    startRow: Int,
    endRowExclusive: Int,
): Double {
    var sum = 0.0
    var count = 0
    for (y in startRow until endRowExclusive) {
        val rowOffset = y * width
        for (x in 0 until width) {
            val c = pixels[rowOffset + x]
            val r = SrgbToLinearLut[(c ushr 16) and 0xFF]
            val g = SrgbToLinearLut[(c ushr 8) and 0xFF]
            val b = SrgbToLinearLut[c and 0xFF]
            sum += 0.2126 * r + 0.7152 * g + 0.0722 * b
            count++
        }
    }
    return if (count == 0) 0.0 else sum / count
}

private fun requiredBlackScrimAlpha(
    bgLum: Double,
    targetWhiteContrast: Double,
): Int {
    val maxScrimmedLum = (1.05 / targetWhiteContrast) - 0.05
    if (bgLum <= maxScrimmedLum || bgLum <= 0.0) return 0
    val transmittance = (maxScrimmedLum / bgLum).pow(1.0 / 2.15)
    val opacity = (1.0 - transmittance).coerceIn(0.0, 1.0)
    return (opacity * 255.0).roundToInt().coerceIn(0, 255)
}

private fun scrimmedGreyColor(
    bgLum: Double,
    scrimAlpha: Int,
): Int {
    val approxChannel = (bgLum.coerceIn(0.0, 1.0).pow(1.0 / 2.2) * 255.0)
    val scrimmed = (approxChannel * (1.0 - scrimAlpha / 255.0)).roundToInt().coerceIn(0, 255)
    return Color.rgb(scrimmed, scrimmed, scrimmed)
}

/**
 * Deterministic triangular-distribution analog micro-grain stamped from a 128×128 repeating tile
 * in a single canvas draw call to eliminate 8-bit gradient banding without per-row JNI churn.
 */
private fun applyAtmosphereGrain(canvas: Canvas, width: Int, height: Int) {
    val tileSize = 128
    val pixels = IntArray(tileSize * tileSize)
    var seed = 0x517CC1B7

    for (i in pixels.indices) {
        seed = seed xor (seed shl 13)
        seed = seed xor (seed ushr 17)
        seed = seed xor (seed shl 5)
        val u1 = (seed and 0xFF) - 128
        val u2 = ((seed ushr 8) and 0xFF) - 128
        val delta = ((u1 + u2) * 5) / 256
        pixels[i] =
            when {
                delta > 0 -> ((delta * 2).coerceIn(0, 255) shl 24) or 0x00FFFFFF
                delta < 0 -> ((-delta * 4).coerceIn(0, 255) shl 24)
                else -> 0
            }
    }

    val tile = Bitmap.createBitmap(tileSize, tileSize, Bitmap.Config.ARGB_8888)
    try {
        tile.setPixels(pixels, 0, tileSize, 0, 0, tileSize, tileSize)
        val grainPaint =
            Paint().apply {
                shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), grainPaint)
    } finally {
        tile.recycle()
    }
}

private fun boxBlurHorizontal(src: IntArray, dst: IntArray, w: Int, h: Int, radius: Int) {
    val div = radius * 2 + 1
    for (y in 0 until h) {
        val rowOffset = y * w
        var rSum = 0
        var gSum = 0
        var bSum = 0
        for (i in -radius..radius) {
            val c = src[rowOffset + i.coerceIn(0, w - 1)]
            rSum += (c shr 16) and 0xFF
            gSum += (c shr 8) and 0xFF
            bSum += c and 0xFF
        }
        for (x in 0 until w) {
            dst[rowOffset + x] = (0xFF shl 24) or ((rSum / div) shl 16) or ((gSum / div) shl 8) or (bSum / div)
            val addC = src[rowOffset + (x + radius + 1).coerceIn(0, w - 1)]
            val subC = src[rowOffset + (x - radius).coerceIn(0, w - 1)]
            rSum += ((addC shr 16) and 0xFF) - ((subC shr 16) and 0xFF)
            gSum += ((addC shr 8) and 0xFF) - ((subC shr 8) and 0xFF)
            bSum += (addC and 0xFF) - (subC and 0xFF)
        }
    }
}

private fun boxBlurVertical(src: IntArray, dst: IntArray, w: Int, h: Int, radius: Int) {
    val div = radius * 2 + 1
    for (x in 0 until w) {
        var rSum = 0
        var gSum = 0
        var bSum = 0
        for (i in -radius..radius) {
            val c = src[i.coerceIn(0, h - 1) * w + x]
            rSum += (c shr 16) and 0xFF
            gSum += (c shr 8) and 0xFF
            bSum += c and 0xFF
        }
        for (y in 0 until h) {
            dst[y * w + x] = (0xFF shl 24) or ((rSum / div) shl 16) or ((gSum / div) shl 8) or (bSum / div)
            val addC = src[(y + radius + 1).coerceIn(0, h - 1) * w + x]
            val subC = src[(y - radius).coerceIn(0, h - 1) * w + x]
            rSum += ((addC shr 16) and 0xFF) - ((subC shr 16) and 0xFF)
            gSum += ((addC shr 8) and 0xFF) - ((subC shr 8) and 0xFF)
            bSum += (addC and 0xFF) - (subC and 0xFF)
        }
    }
}
