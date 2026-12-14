/*
 * Vibra (2026) - an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune (github.com/rukamori/ArchiveTune).
 */

package app.vibra.ui.lyrics

import app.vibra.ui.theme.VibraIcons
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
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
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.R
import androidx.compose.ui.graphics.Color as ComposeColor

internal const val MaxExportVerses = 4

@Immutable
internal data class LyricsCardContent(
    val title: String,
    val subtitle: String,
    val coverUrl: String?,
    val verses: List<String>,
)

internal enum class LyricsCardFormat(val height: Int) {
    Square(1080),
    Story(1920),
    ;

    val aspectRatio: Float get() = LyricsCardWidth.toFloat() / height
}

internal enum class LyricsCardStyle {
    Cover,
    Atmosphere,
    Dark,
    Light,
}

private const val LyricsCardWidth = 1080
private const val Margin = 72
private const val TextWidth = LyricsCardWidth - 2 * Margin

internal suspend fun loadLyricsCardCover(context: Context, url: String?): Bitmap? {
    if (url == null) return null
    return withTimeoutOrNull(2_500) {
        val request = ImageRequest.Builder(context).data(url).size(256).allowHardware(false).build()
        context.imageLoader.execute(request).image?.toBitmap()
    }
}

/** Returns null when the complete excerpt would need to be set below the readable type size. */
internal suspend fun renderLyricsCard(
    context: Context,
    content: LyricsCardContent,
    format: LyricsCardFormat,
    cover: Bitmap?,
    primary: ComposeColor,
    onPrimary: ComposeColor,
    style: LyricsCardStyle = LyricsCardStyle.Cover,
): Bitmap? = withContext(Dispatchers.Default) {
    val story = format == LyricsCardFormat.Story
    val height = format.height
    val primaryOpaque = primary.toArgb() or 0xFF000000.toInt()
    val background =
        when (style) {
            LyricsCardStyle.Cover -> primaryOpaque
            LyricsCardStyle.Atmosphere -> ColorUtils.blendARGB(primaryOpaque, Color.BLACK, 0.58f)
            LyricsCardStyle.Dark -> Color.rgb(18, 18, 21)
            LyricsCardStyle.Light -> Color.rgb(245, 243, 239)
        }
    val ink =
        when (style) {
            LyricsCardStyle.Cover ->
                onPrimary.toArgb().takeIf { ColorUtils.calculateContrast(it or 0xFF000000.toInt(), background) >= 4.5 }
                    ?: listOf(Color.rgb(23, 19, 27), Color.WHITE).maxBy { ColorUtils.calculateContrast(it, background) }
            LyricsCardStyle.Atmosphere -> Color.WHITE
            LyricsCardStyle.Dark -> Color.rgb(245, 245, 247)
            LyricsCardStyle.Light -> Color.rgb(23, 19, 27)
        }
    val baseFont = context.resources.getFont(R.font.vibra_google_sans_flex)
    val coverSize = if (story) 104 else 84
    val headerTop = if (story) 230 else Margin
    val footerInset = if (story) 300 else Margin
    val logoSize = if (story) 64 else 46
    val logoY = height - footerInset - logoSize
    val versesTop = headerTop + coverSize + 64
    val versesBottom = logoY - 36
    val preferredGap = if (story) 52 else 32
    var low = 44
    var high = if (story) 72 else 56
    var verses: List<StaticLayout>? = null
    var verseGap = preferredGap
    while (low <= high) {
        val size = (low + high) / 2
        val gap = (preferredGap * size / (if (story) 72 else 56)).coerceAtLeast(20)
        val layouts = content.verses.map { verse ->
            val rtl = TextDirectionHeuristics.FIRSTSTRONG_LTR.isRtl(verse, 0, verse.length)
            cardText(
                verse, baseFont, size.toFloat(), ink, TextWidth,
                weight = if (rtl) 600 else 700,
                tracking = if (story) -0.3f else -0.2f,
                fallbackBold = rtl,
            )
        }
        if (layouts.sumOf { it.height } + gap * (layouts.size - 1) <= versesBottom - versesTop) {
            verses = layouts
            verseGap = gap
            low = size + 1
        } else {
            high = size - 1
        }
    }
    val fitted = verses ?: return@withContext null

    val bitmap = Bitmap.createBitmap(LyricsCardWidth, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    drawCardBackground(canvas, paint, style, cover, background, primaryOpaque, LyricsCardWidth, height)

    val coverBounds = RectF(Margin.toFloat(), headerTop.toFloat(), (Margin + coverSize).toFloat(), (headerTop + coverSize).toFloat())
    canvas.save()
    val radius = if (story) 30f else 24f
    val clip = Path().apply { addRoundRect(coverBounds, radius, radius, Path.Direction.CW) }
    canvas.clipPath(clip)
    if (cover == null) {
        paint.color = ColorUtils.setAlphaComponent(ink, 46)
        canvas.drawRect(coverBounds, paint)
        val noteSize = coverSize / 2
        val noteInset = (coverSize - noteSize) / 2
        drawCardIcon(context, VibraIcons.MusicNote, canvas, ink, Margin + noteInset, headerTop + noteInset, noteSize)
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
    val title = cardText(content.title, baseFont, if (story) 44f else 36f, ink, metaWidth, maxLines = 1, weight = 600)
    val subtitleAlpha = maxOf(204, ColorUtils.calculateMinimumAlpha(ink, background, 4.5f))
    val subtitle = cardText(
        content.subtitle, baseFont, if (story) 34f else 28f,
        ColorUtils.setAlphaComponent(ink, subtitleAlpha), metaWidth, maxLines = 1, weight = 500,
    )
    val subtitleHeight = subtitle.height.takeIf { content.subtitle.isNotBlank() } ?: 0
    val metaY = headerTop + (coverSize - title.height - subtitleHeight).coerceAtLeast(0) / 2
    canvas.drawLayout(title, metaX, metaY)
    if (subtitleHeight > 0) canvas.drawLayout(subtitle, metaX, metaY + title.height)

    val textHeight = fitted.sumOf { it.height } + verseGap * (fitted.size - 1)
    var verseY = if (story) versesTop else versesTop + (versesBottom - versesTop - textHeight) / 2
    for (layout in fitted) {
        canvas.drawLayout(layout, Margin, verseY)
        verseY += layout.height + verseGap
    }

    drawCardIcon(context, R.drawable.ic_vibra_logo, canvas, ink, Margin, logoY, logoSize)
    val signature = cardText("vibra", baseFont, if (story) 56f else 40f, ink, 240, weight = 950)
    val signatureY = minOf(logoY + (logoSize - signature.height) / 2, height - footerInset - signature.height)
    canvas.drawLayout(signature, Margin + logoSize + 16, signatureY)
    bitmap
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
    tracking: Float = 0f,
    fallbackBold: Boolean = false,
): StaticLayout {
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = font
        textSize = size
        this.color = color
        isFakeBoldText = fallbackBold
        setFontVariationSettings("'wght' $weight")
    }
    paint.textScaleX = 1f + tracking / size
    return StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
        .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
        .setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY)
        .setIncludePad(true)
        .apply {
            if (maxLines != Int.MAX_VALUE) setMaxLines(maxLines).setEllipsize(TextUtils.TruncateAt.END)
        }.build()
}

private fun Canvas.drawLayout(layout: StaticLayout, x: Int, y: Int) {
    save()
    translate(x.toFloat(), y.toFloat())
    layout.draw(this)
    restore()
}

private fun drawCardIcon(context: Context, icon: Int, canvas: Canvas, color: Int, x: Int, y: Int, size: Int) {
    context.getDrawable(icon)?.mutate()?.apply {
        setTint(color)
        setBounds(x, y, x + size, y + size)
        draw(canvas)
    }
}

private fun drawCardBackground(
    canvas: Canvas,
    paint: Paint,
    style: LyricsCardStyle,
    cover: Bitmap?,
    background: Int,
    primaryOpaque: Int,
    width: Int,
    height: Int,
) {
    when (style) {
        LyricsCardStyle.Cover,
        LyricsCardStyle.Light,
        -> {
            paint.shader = null
            paint.color = background
            canvas.drawPaint(paint)
        }
        LyricsCardStyle.Dark -> {
            val topTint = ColorUtils.blendARGB(background, primaryOpaque, 0.14f)
            paint.shader =
                LinearGradient(
                    0f, 0f, 0f, height.toFloat(),
                    intArrayOf(topTint, background),
                    floatArrayOf(0f, 0.55f),
                    Shader.TileMode.CLAMP,
                )
            canvas.drawPaint(paint)
            paint.shader = null
        }
        LyricsCardStyle.Atmosphere -> {
            if (cover != null && cover.width > 0 && cover.height > 0) {
                val blurred = fastBlurForAtmosphere(cover)
                val targetRatio = width.toFloat() / height.toFloat()
                val srcRatio = blurred.width.toFloat() / blurred.height.toFloat()
                val srcRect =
                    if (srcRatio > targetRatio) {
                        val cropW = (blurred.height * targetRatio).toInt().coerceIn(1, blurred.width)
                        val left = (blurred.width - cropW) / 2
                        Rect(left, 0, left + cropW, blurred.height)
                    } else {
                        val cropH = (blurred.width / targetRatio).toInt().coerceIn(1, blurred.height)
                        val top = (blurred.height - cropH) / 2
                        Rect(0, top, blurred.width, top + cropH)
                    }
                paint.shader = null
                paint.alpha = 255
                canvas.drawBitmap(blurred, srcRect, Rect(0, 0, width, height), paint)
                blurred.recycle()
                // Atmospheric scrim guaranteeing high contrast for white typography.
                paint.shader =
                    LinearGradient(
                        0f, 0f, 0f, height.toFloat(),
                        intArrayOf(
                            Color.argb(128, 0, 0, 0),
                            Color.argb(156, 0, 0, 0),
                            Color.argb(188, 0, 0, 0),
                        ),
                        floatArrayOf(0f, 0.5f, 1f),
                        Shader.TileMode.CLAMP,
                    )
                canvas.drawPaint(paint)
                paint.shader = null
            } else {
                val darkPrimary = ColorUtils.blendARGB(primaryOpaque, Color.BLACK, 0.45f)
                val deeper = ColorUtils.blendARGB(primaryOpaque, Color.BLACK, 0.78f)
                paint.shader =
                    LinearGradient(
                        0f, 0f, width.toFloat(), height.toFloat(),
                        intArrayOf(darkPrimary, deeper),
                        null,
                        Shader.TileMode.CLAMP,
                    )
                canvas.drawPaint(paint)
                paint.shader = null
            }
        }
    }
}

/** Downscales the cover and runs a fast 2-pass separable box blur for a smooth atmospheric backdrop. */
private fun fastBlurForAtmosphere(source: Bitmap): Bitmap {
    val size = 64
    val scaled = Bitmap.createScaledBitmap(source, size, size, true)
    val working = if (scaled.config == Bitmap.Config.ARGB_8888) scaled else scaled.copy(Bitmap.Config.ARGB_8888, true).also {
        if (scaled !== source) scaled.recycle()
    }
    val pixels = IntArray(size * size)
    val temp = IntArray(size * size)
    working.getPixels(pixels, 0, size, 0, 0, size, size)
    val radius = 5
    repeat(2) {
        boxBlurHorizontal(pixels, temp, size, size, radius)
        boxBlurVertical(temp, pixels, size, size, radius)
    }
    working.setPixels(pixels, 0, size, 0, 0, size, size)
    return working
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
