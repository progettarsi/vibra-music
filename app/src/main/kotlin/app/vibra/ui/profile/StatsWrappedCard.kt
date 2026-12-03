/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.profile

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.TextUtils
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color as ComposeColor
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.R

@Immutable
internal data class StatsWrappedContent(
    val topArtists: List<String>,
    val topSongs: List<String>,
    val minutesListened: Int,
    val topGenre: String,
    val artistPortraitUrl: String?,
    val userName: String,
)

internal enum class StatsWrappedBrand {
    Vibra,
    Spotify,
}

internal enum class StatsWrappedPalette(
    @StringRes val labelRes: Int,
    val backgroundArgb: Int,
    val accentArgb: Int,
    val headerArgb: Int,
    val swatchPrimary: ComposeColor,
    val swatchSecondary: ComposeColor,
    internal val lutStops: List<LutStop>,
) {
    Coral(
        labelRes = R.string.vibra_wrapped_palette_coral,
        backgroundArgb = 0xFF1D1D1D.toInt(),
        accentArgb = 0xFFF89791.toInt(),
        headerArgb = 0xFFF09692.toInt(),
        swatchPrimary = ComposeColor(0xFFF89791),
        swatchSecondary = ComposeColor(0xFF04CE80),
        lutStops =
            listOf(
                LutStop(0.00f, 29, 29, 29),
                LutStop(0.12f, 48, 33, 33),
                LutStop(0.25f, 96, 46, 48),
                LutStop(0.38f, 166, 74, 76),
                LutStop(0.49f, 178, 122, 86),
                LutStop(0.58f, 140, 164, 86),
                LutStop(0.69f, 34, 206, 98),
                LutStop(0.80f, 4, 206, 128),
                LutStop(0.89f, 44, 176, 196),
                LutStop(0.96f, 76, 136, 246),
                LutStop(1.00f, 122, 162, 252),
            ),
    ),
    Violet(
        labelRes = R.string.vibra_wrapped_palette_violet,
        backgroundArgb = 0xFF191620.toInt(),
        accentArgb = 0xFFC8A6FF.toInt(),
        headerArgb = 0xFFBDA0EE.toInt(),
        swatchPrimary = ComposeColor(0xFFC8A6FF),
        swatchSecondary = ComposeColor(0xFF8A38F5),
        lutStops =
            listOf(
                LutStop(0.00f, 25, 22, 32),
                LutStop(0.12f, 44, 29, 64),
                LutStop(0.25f, 84, 42, 134),
                LutStop(0.39f, 138, 62, 206),
                LutStop(0.52f, 178, 92, 224),
                LutStop(0.64f, 218, 114, 202),
                LutStop(0.76f, 134, 132, 252),
                LutStop(0.87f, 94, 178, 250),
                LutStop(0.95f, 174, 152, 255),
                LutStop(1.00f, 224, 208, 255),
            ),
    ),
    Green(
        labelRes = R.string.vibra_wrapped_palette_green,
        backgroundArgb = 0xFF161D19.toInt(),
        accentArgb = 0xFF6EE7A0.toInt(),
        headerArgb = 0xFF66D694.toInt(),
        swatchPrimary = ComposeColor(0xFF6EE7A0),
        swatchSecondary = ComposeColor(0xFF12A85A),
        lutStops =
            listOf(
                LutStop(0.00f, 22, 29, 25),
                LutStop(0.12f, 28, 52, 40),
                LutStop(0.26f, 28, 96, 64),
                LutStop(0.40f, 22, 148, 86),
                LutStop(0.54f, 40, 196, 102),
                LutStop(0.66f, 110, 224, 92),
                LutStop(0.78f, 44, 218, 164),
                LutStop(0.89f, 48, 196, 216),
                LutStop(0.96f, 128, 244, 204),
                LutStop(1.00f, 188, 255, 228),
            ),
    ),
    Blue(
        labelRes = R.string.vibra_wrapped_palette_blue,
        backgroundArgb = 0xFF151A22.toInt(),
        accentArgb = 0xFF7FB8FF.toInt(),
        headerArgb = 0xFF78ACEC.toInt(),
        swatchPrimary = ComposeColor(0xFF7FB8FF),
        swatchSecondary = ComposeColor(0xFF2E7CF6),
        lutStops =
            listOf(
                LutStop(0.00f, 21, 26, 34),
                LutStop(0.12f, 28, 42, 72),
                LutStop(0.26f, 36, 76, 156),
                LutStop(0.40f, 44, 118, 226),
                LutStop(0.54f, 34, 168, 236),
                LutStop(0.68f, 32, 212, 206),
                LutStop(0.80f, 96, 140, 252),
                LutStop(0.91f, 136, 128, 255),
                LutStop(0.97f, 168, 208, 255),
                LutStop(1.00f, 210, 232, 255),
            ),
    ),
    Magenta(
        labelRes = R.string.vibra_wrapped_palette_magenta,
        backgroundArgb = 0xFF1F161D.toInt(),
        accentArgb = 0xFFFF7EC8.toInt(),
        headerArgb = 0xFFEE78BC.toInt(),
        swatchPrimary = ComposeColor(0xFFFF7EC8),
        swatchSecondary = ComposeColor(0xFFE6329A),
        lutStops =
            listOf(
                LutStop(0.00f, 31, 22, 29),
                LutStop(0.12f, 66, 28, 54),
                LutStop(0.26f, 136, 38, 96),
                LutStop(0.40f, 208, 50, 138),
                LutStop(0.54f, 246, 86, 166),
                LutStop(0.67f, 252, 128, 118),
                LutStop(0.79f, 204, 86, 236),
                LutStop(0.90f, 146, 108, 252),
                LutStop(0.96f, 255, 162, 220),
                LutStop(1.00f, 255, 210, 238),
            ),
    ),
}

internal data class LutStop(
    val t: Float,
    val r: Int,
    val g: Int,
    val b: Int,
)

internal const val WrappedCardWidth = 1080
internal const val WrappedCardHeight = 1920
internal const val WrappedCardAspectRatio = WrappedCardWidth.toFloat() / WrappedCardHeight.toFloat()

// Exact pixel geometry on 1080 x 1920 derived from the reference layout
private const val ArtworkLeft = 225
private const val ArtworkTop = 77
private const val ArtworkSize = 630

private const val RibbonFieldWidth = 270
private const val RibbonFieldHeight = 220
private const val RibbonRenderHeight = 880

private const val LeftColX = 78
private const val RightColX = 563
private const val RightEdgeX = 1010
private const val RankNumberAdvance = 38
private const val LeftColWidth = RightColX - LeftColX - 24
private const val RightColWidth = RightEdgeX - RightColX

private const val Row1HeaderY = 922
private const val ListStartY = 984
private const val ListPitchY = 57
private const val Row2HeaderY = 1353
private const val Row2ValueY = 1412

private const val FooterBadgeLeft = 61
private const val FooterBadgeTop = 1769
private const val FooterBadgeSize = 106
private const val FooterCenterY = FooterBadgeTop + FooterBadgeSize / 2

internal suspend fun loadWrappedArtistPortrait(
    context: Context,
    url: String?,
): Bitmap? {
    if (url.isNullOrBlank()) return null
    return withTimeoutOrNull(4_500L) {
        val request =
            ImageRequest.Builder(context)
                .data(url)
                .size(ArtworkSize)
                .allowHardware(false)
                .build()
        context.imageLoader.execute(request).image?.toBitmap()
    }
}

/**
 * Renders the pixel-accurate 1080×1920 9:16 Wrapped recap card on [Dispatchers.Default].
 */
internal suspend fun renderStatsWrappedCard(
    context: Context,
    content: StatsWrappedContent,
    portrait: Bitmap?,
    brand: StatsWrappedBrand,
    palette: StatsWrappedPalette,
): Bitmap =
    withContext(Dispatchers.Default) {
        val locale = context.resources.configuration.locales.get(0) ?: Locale.getDefault()
        val font = context.resources.getFont(R.font.vibra_google_sans_flex)

        val bitmap = Bitmap.createBitmap(WrappedCardWidth, WrappedCardHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        // 1. Matte dark background + iridescent folded ribbon backdrop + analog film grain
        canvas.drawColor(palette.backgroundArgb)
        val ribbonBitmap = renderRibbonBackdrop(palette)
        canvas.drawBitmap(
            ribbonBitmap,
            null,
            Rect(0, 0, WrappedCardWidth, RibbonRenderHeight),
            paint,
        )
        ribbonBitmap.recycle()
        applyFilmGrainOverlay(bitmap)

        // 2. Centered square top-artist portrait (sharp corners, center-cropped 1:1)
        val artRect =
            RectF(
                ArtworkLeft.toFloat(),
                ArtworkTop.toFloat(),
                (ArtworkLeft + ArtworkSize).toFloat(),
                (ArtworkTop + ArtworkSize).toFloat(),
            )
        if (portrait != null && portrait.width > 0 && portrait.height > 0) {
            val side = min(portrait.width, portrait.height)
            val srcLeft = (portrait.width - side) / 2
            val srcTop = (portrait.height - side) / 2
            paint.alpha = 255
            canvas.drawBitmap(
                portrait,
                Rect(srcLeft, srcTop, srcLeft + side, srcTop + side),
                artRect,
                paint,
            )
        } else {
            paint.color = Color.rgb(42, 42, 44)
            canvas.drawRect(artRect, paint)
            val noteSize = 180
            val noteX = ArtworkLeft + (ArtworkSize - noteSize) / 2
            val noteY = ArtworkTop + (ArtworkSize - noteSize) / 2
            drawTintedDrawable(context, R.drawable.ic_solar_music_note_bold, canvas, palette.accentArgb, noteX, noteY, noteSize, noteSize)
        }

        // 3. Row 1 headers ("Artisti più ascoltati" | "Brani più ascoltati")
        val topArtistsHeader = context.getString(R.string.vibra_top_artists)
        val topSongsHeader = context.getString(R.string.vibra_top_songs)
        canvas.drawStaticLayout(
            makeTextLayout(topArtistsHeader, font, 36f, palette.headerArgb, LeftColWidth, maxLines = 1, weight = 700),
            LeftColX,
            Row1HeaderY,
        )
        canvas.drawStaticLayout(
            makeTextLayout(topSongsHeader, font, 36f, palette.headerArgb, RightColWidth, maxLines = 1, weight = 700),
            RightColX,
            Row1HeaderY,
        )

        // 4. Ranked top 5 artists & top 5 songs with exact tabular rank column (+38 px)
        val artistNameWidth = LeftColWidth - RankNumberAdvance
        val songNameWidth = RightColWidth - RankNumberAdvance
        for (i in 0 until 5) {
            val rowY = ListStartY + i * ListPitchY
            val rankText = (i + 1).toString()

            val artistName = content.topArtists.getOrNull(i)
            if (!artistName.isNullOrBlank()) {
                canvas.drawStaticLayout(
                    makeTextLayout(rankText, font, 48f, palette.accentArgb, RankNumberAdvance, maxLines = 1, weight = 700),
                    LeftColX,
                    rowY,
                )
                canvas.drawStaticLayout(
                    makeTextLayout(artistName, font, 48f, palette.accentArgb, artistNameWidth, maxLines = 1, weight = 700, trackingEm = -0.012f),
                    LeftColX + RankNumberAdvance,
                    rowY,
                )
            }

            val songTitle = content.topSongs.getOrNull(i)
            if (!songTitle.isNullOrBlank()) {
                canvas.drawStaticLayout(
                    makeTextLayout(rankText, font, 48f, palette.accentArgb, RankNumberAdvance, maxLines = 1, weight = 700),
                    RightColX,
                    rowY,
                )
                canvas.drawStaticLayout(
                    makeTextLayout(songTitle, font, 48f, palette.accentArgb, songNameWidth, maxLines = 1, weight = 700, trackingEm = -0.012f),
                    RightColX + RankNumberAdvance,
                    rowY,
                )
            }
        }

        // 5. Row 2 headers ("Minuti ascoltati" | "Genere più ascoltato")
        val minutesHeader = context.getString(R.string.vibra_wrapped_minutes_listened)
        val genreHeader = context.getString(R.string.vibra_wrapped_top_genre)
        canvas.drawStaticLayout(
            makeTextLayout(minutesHeader, font, 36f, palette.headerArgb, LeftColWidth, maxLines = 1, weight = 700),
            LeftColX,
            Row2HeaderY,
        )
        canvas.drawStaticLayout(
            makeTextLayout(genreHeader, font, 36f, palette.headerArgb, RightColWidth, maxLines = 1, weight = 700),
            RightColX,
            Row2HeaderY,
        )

        // 6. Row 2 hero figures (locale-formatted minutes & auto-fitted up-to-2-line top genre)
        val formattedMinutes = NumberFormat.getIntegerInstance(locale).format(content.minutesListened.coerceAtLeast(0))
        val minutesSize = fitSingleLineTextSize(formattedMinutes, font, preferredSize = 88f, minSize = 54f, maxWidth = LeftColWidth, weight = 850, trackingEm = -0.025f)
        canvas.drawStaticLayout(
            makeTextLayout(formattedMinutes, font, minutesSize, palette.accentArgb, LeftColWidth, maxLines = 1, weight = 850, trackingEm = -0.025f),
            LeftColX,
            Row2ValueY,
        )

        val genreText = content.topGenre.ifBlank { context.getString(R.string.vibra_wrapped_genre_fallback) }
        val genreSize = fitMultiLineTextSize(genreText, font, preferredSize = 88f, minSize = 52f, maxWidth = RightColWidth, maxLines = 2, weight = 850, trackingEm = -0.025f)
        canvas.drawStaticLayout(
            makeTextLayout(
                text = genreText,
                font = font,
                size = genreSize,
                color = palette.accentArgb,
                width = RightColWidth,
                maxLines = 2,
                weight = 850,
                trackingEm = -0.025f,
                lineSpacingMult = 0.94f,
            ),
            RightColX,
            Row2ValueY,
        )

        // 7. Footer: circular accent badge with dark cutout brand mark + right-aligned label
        val cx = FooterBadgeLeft + FooterBadgeSize / 2f
        val cy = FooterCenterY.toFloat()
        paint.color = palette.accentArgb
        canvas.drawCircle(cx, cy, FooterBadgeSize / 2f, paint)

        when (brand) {
            StatsWrappedBrand.Vibra -> {
                val logoW = 74
                val logoH = (logoW * 20.669f / 30f).roundToInt()
                val logoX = (cx - logoW / 2f).roundToInt()
                val logoY = (cy - logoH / 2f + 1f).roundToInt()
                drawTintedDrawable(context, R.drawable.ic_vibra_wave_logo, canvas, palette.backgroundArgb, logoX, logoY, logoW, logoH)
            }
            StatsWrappedBrand.Spotify -> {
                drawTintedDrawable(
                    context,
                    R.drawable.ic_spotify_mark,
                    canvas,
                    palette.backgroundArgb,
                    FooterBadgeLeft,
                    FooterBadgeTop,
                    FooterBadgeSize,
                    FooterBadgeSize,
                )
            }
        }

        val footerText =
            when (brand) {
                StatsWrappedBrand.Vibra -> content.userName.trim().ifBlank { "VIBRA" }.uppercase(locale)
                StatsWrappedBrand.Spotify -> "SPOTIFY.COM/WRAPPED"
            }
        val footerMaxWidth = RightEdgeX - (FooterBadgeLeft + FooterBadgeSize + 36)
        val footerSize = fitSingleLineTextSize(footerText, font, preferredSize = 54f, minSize = 34f, maxWidth = footerMaxWidth, weight = 750, trackingEm = -0.01f)
        val footerPaint =
            TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = font
                textSize = footerSize
                color = palette.accentArgb
                letterSpacing = -0.01f
                setFontVariationSettings("'wght' 750")
            }
        val measuredFooterW = footerPaint.measureText(footerText).coerceAtMost(footerMaxWidth.toFloat())
        val footerLayout =
            makeTextLayout(
                text = footerText,
                font = font,
                size = footerSize,
                color = palette.accentArgb,
                width = measuredFooterW.roundToInt().coerceAtLeast(1) + 4,
                maxLines = 1,
                weight = 750,
                trackingEm = -0.01f,
            )
        val textBounds = Rect()
        footerPaint.getTextBounds(footerText, 0, footerText.length, textBounds)
        val baseline = footerLayout.getLineBaseline(0)
        val capCenterOffset = baseline + (textBounds.top + textBounds.bottom) / 2f
        val footerX = (RightEdgeX - measuredFooterW).roundToInt().coerceAtLeast(FooterBadgeLeft + FooterBadgeSize + 36)
        val footerY = (FooterCenterY - capCenterOffset).roundToInt()
        canvas.drawStaticLayout(footerLayout, footerX, footerY)

        bitmap
    }

/** Precomputed normalized [0..255] scalar field for the top iridescent ribbon fold geometry. */
private val cachedRibbonField: ByteArray by lazy {
    val field = ByteArray(RibbonFieldWidth * RibbonFieldHeight)
    for (y in 0 until RibbonFieldHeight) {
        val v = y.toFloat() / RibbonFieldHeight
        val rowOffset = y * RibbonFieldWidth
        for (x in 0 until RibbonFieldWidth) {
            val u = x.toFloat() / RibbonFieldWidth

            // Bottom contour envelope matching the reference ribbon silhouette
            val sigmoid = 1f / (1f + exp(-((u - 0.36f) * 7.0f)))
            val rightSlope = ((u - 0.62f) / 0.38f).coerceIn(0f, 1f)
            val envBottom = 0.922f - 0.145f * sigmoid - 0.065f * rightSlope
            var env = ((envBottom - v) / 0.055f).coerceIn(0f, 1f)
            env = env * env * (3f - 2f * env)

            if (env <= 0.001f) {
                field[rowOffset + x] = 0
                continue
            }

            // 1. Top-center concentric ripples peeking above the portrait
            val dxTop = (u - 0.27f) * 0.95f
            val dyTop = (v + 0.13f) * 1.95f
            val rTop = sqrt(dxTop * dxTop + dyTop * dyTop)
            val topRipples = (0.5f + 0.5f * cos(rTop * 28.0f - 1.2f)).coerceIn(0f, 1f).pow(1.2f)
            val topMask = gauss(v - 0.02f, 0.16f) * gauss(u - 0.30f, 0.34f)
            val tlDamp = 1f - 0.72f * gauss(u - 0.04f, 0.13f) * gauss(v - 0.12f, 0.14f)

            // 2. Left-side mid ribbon folds
            val midCurve = v - 0.045f * sin(u * 6.5f + 0.4f)
            val midLobe1 = gauss(midCurve - 0.31f, 0.085f) * 0.64f
            val midLobe2 = gauss(midCurve - 0.46f, 0.065f) * 0.46f
            val midBase = gauss(midCurve - 0.33f, 0.20f) * 0.22f
            val leftSideMask = (1f - (u - 0.22f) / 0.18f).coerceIn(0f, 1f)

            // 3. Bottom-left sweeping iridescent rim beneath the portrait's bottom-left corner
            val blRight = ((u - 0.12f) / 0.36f).coerceIn(0f, 1f).pow(1.4f)
            val blLeft = ((0.12f - u) / 0.12f).coerceIn(0f, 1f).pow(1.5f)
            val blY = 0.846f - 0.125f * blRight + 0.045f * blLeft
            val blD = v - blY
            val blCrest = gauss(blD - 0.012f, 0.046f) * 0.90f
            val blUpper = gauss(blD + 0.075f, 0.055f) * 0.46f
            val blMask = (1f - max(0f, u - 0.34f) / 0.18f).coerceIn(0f, 1f)

            // 4. Right-side sweeping holographic crescent + diagonal warm shadow
            val arcPhase = ((v - 0.02f) * 2.85f).coerceIn(0f, 1.57f)
            val arcU = 0.995f - 0.215f * sin(arcPhase) - 0.06f * ((v - 0.44f) / 0.25f).coerceIn(0f, 1f)
            val duR = u - arcU
            val rVFade = (1f - max(0f, v - 0.34f) / 0.26f).coerceIn(0f, 1f)
            val rVTop = ((v + 0.05f) / 0.10f).coerceIn(0f, 1f)
            val rightCrescent = gauss(duR + 0.045f, 0.088f) * rVFade * rVTop * 0.93f
            val rightSpec = gauss(duR + 0.005f, 0.036f) * gauss(v - 0.30f, 0.18f) * 0.22f
            val rightWarmTop = gauss(u - 0.83f - 0.22f * v, 0.16f) * gauss(v - 0.08f, 0.17f) * 0.50f
            val rightWarmBot = gauss(u - 0.92f + 0.12f * (v - 0.45f), 0.17f) * gauss(v - 0.54f, 0.22f) * 0.36f
            val rightMask = ((u - 0.58f) / 0.20f).coerceIn(0f, 1f)

            var value = (0.24f + 0.72f * topRipples) * topMask * tlDamp
            value = max(value, (midBase + midLobe1 + midLobe2) * leftSideMask)

            // Dark shadow pocket on the mid-left edge
            val pocket = gauss(v - 0.59f, 0.075f) * gauss(u - 0.08f, 0.18f)
            value *= (1f - 0.86f * pocket)

            value = max(value, (blCrest + blUpper) * blMask)
            value = max(value, (rightCrescent + rightSpec) * rightMask)
            value = max(value, rightWarmTop * rightMask)
            value = max(value, rightWarmBot * rightMask)

            val tlAmbient = 0.22f * gauss(u - 0.05f, 0.22f) * gauss(v - 0.10f, 0.18f)
            value = max(value, tlAmbient)

            val finalVal = (value * env).coerceIn(0f, 1f)
            field[rowOffset + x] = (finalVal * 255f).roundToInt().coerceIn(0, 255).toByte()
        }
    }
    field
}

private fun gauss(delta: Float, sigma: Float): Float {
    val d = delta / sigma
    return exp(-d * d)
}

private fun buildPaletteLut(stops: List<LutStop>): IntArray {
    val lut = IntArray(256)
    for (i in 0 until 256) {
        val t = i / 255f
        var color = Color.rgb(stops.last().r, stops.last().g, stops.last().b)
        for (j in 0 until stops.size - 1) {
            val s0 = stops[j]
            val s1 = stops[j + 1]
            if (t <= s1.t) {
                val f = ((t - s0.t) / max(s1.t - s0.t, 1e-6f)).coerceIn(0f, 1f)
                val r = (s0.r + (s1.r - s0.r) * f).roundToInt().coerceIn(0, 255)
                val g = (s0.g + (s1.g - s0.g) * f).roundToInt().coerceIn(0, 255)
                val b = (s0.b + (s1.b - s0.b) * f).roundToInt().coerceIn(0, 255)
                color = Color.rgb(r, g, b)
                break
            }
        }
        lut[i] = color
    }
    return lut
}

private fun renderRibbonBackdrop(palette: StatsWrappedPalette): Bitmap {
    val lut = buildPaletteLut(palette.lutStops)
    val field = cachedRibbonField
    val pixels = IntArray(field.size)
    for (i in field.indices) {
        pixels[i] = lut[field[i].toInt() and 0xFF]
    }
    val bmp = Bitmap.createBitmap(RibbonFieldWidth, RibbonFieldHeight, Bitmap.Config.ARGB_8888)
    bmp.setPixels(pixels, 0, RibbonFieldWidth, 0, 0, RibbonFieldWidth, RibbonFieldHeight)
    return bmp
}

/**
 * Applies crisp monochromatic analog film grain across the full card (stronger over the luminous
 * top ribbon, subtle over the matte dark lower area) using a fast deterministic integer hash.
 */
private fun applyFilmGrainOverlay(bitmap: Bitmap) {
    val w = bitmap.width
    val h = bitmap.height
    val row = IntArray(w)
    val field = cachedRibbonField
    var seed = 0x517CC1B7

    for (y in 0 until h) {
        bitmap.getPixels(row, 0, w, 0, y, w, 1)
        val inRibbon = y < RibbonRenderHeight
        val fy = if (inRibbon) (y * RibbonFieldHeight / RibbonRenderHeight).coerceIn(0, RibbonFieldHeight - 1) else 0
        val fieldRowOffset = fy * RibbonFieldWidth
        for (x in 0 until w) {
            // Fast xorshift32 triangular-distribution grain (-1..+1)
            seed = seed xor (seed shl 13)
            seed = seed xor (seed ushr 17)
            seed = seed xor (seed shl 5)
            val u1 = (seed and 0xFF) - 128
            val u2 = ((seed ushr 8) and 0xFF) - 128
            val tri = (u1 + u2) // -256..+254

            val amp =
                if (inRibbon) {
                    val fx = (x * RibbonFieldWidth / w).coerceIn(0, RibbonFieldWidth - 1)
                    val intensity = (field[fieldRowOffset + fx].toInt() and 0xFF) / 255f
                    (4.0f + 16.5f * sqrt(intensity))
                } else {
                    4.0f
                }
            val delta = ((tri * amp) / 256f).roundToInt()
            if (delta != 0) {
                val c = row[x]
                val r = (((c ushr 16) and 0xFF) + delta).coerceIn(0, 255)
                val g = (((c ushr 8) and 0xFF) + delta).coerceIn(0, 255)
                val b = ((c and 0xFF) + delta).coerceIn(0, 255)
                row[x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        bitmap.setPixels(row, 0, w, 0, y, w, 1)
    }
}

private fun fitSingleLineTextSize(
    text: String,
    font: Typeface,
    preferredSize: Float,
    minSize: Float,
    maxWidth: Int,
    weight: Int,
    trackingEm: Float,
): Float {
    val paint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = font
            letterSpacing = trackingEm
            setFontVariationSettings("'wght' $weight")
        }
    var size = preferredSize
    while (size > minSize) {
        paint.textSize = size
        if (paint.measureText(text) <= maxWidth) return size
        size -= 2f
    }
    return minSize
}

private fun fitMultiLineTextSize(
    text: String,
    font: Typeface,
    preferredSize: Float,
    minSize: Float,
    maxWidth: Int,
    maxLines: Int,
    weight: Int,
    trackingEm: Float,
): Float {
    var size = preferredSize
    while (size > minSize) {
        val probe =
            makeTextLayout(
                text = text,
                font = font,
                size = size,
                color = Color.WHITE,
                width = maxWidth,
                maxLines = Int.MAX_VALUE,
                weight = weight,
                trackingEm = trackingEm,
                lineSpacingMult = 0.94f,
            )
        if (probe.lineCount <= maxLines) return size
        size -= 2f
    }
    return minSize
}

@SuppressLint("WrongConstant")
private fun makeTextLayout(
    text: String,
    font: Typeface,
    size: Float,
    color: Int,
    width: Int,
    maxLines: Int = Int.MAX_VALUE,
    weight: Int,
    trackingEm: Float = 0f,
    lineSpacingMult: Float = 1f,
): StaticLayout {
    val paint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = font
            textSize = size
            this.color = color
            letterSpacing = trackingEm
            setFontVariationSettings("'wght' $weight")
        }
    return StaticLayout.Builder.obtain(text, 0, text.length, paint, width.coerceAtLeast(1))
        .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
        .setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY)
        .setLineSpacing(0f, lineSpacingMult)
        .setIncludePad(false)
        .apply {
            if (maxLines != Int.MAX_VALUE) {
                setMaxLines(maxLines).setEllipsize(TextUtils.TruncateAt.END)
            }
        }
        .build()
}

private fun Canvas.drawStaticLayout(
    layout: StaticLayout,
    x: Int,
    y: Int,
) {
    save()
    translate(x.toFloat(), y.toFloat())
    layout.draw(this)
    restore()
}

private fun drawTintedDrawable(
    context: Context,
    resId: Int,
    canvas: Canvas,
    color: Int,
    x: Int,
    y: Int,
    width: Int,
    height: Int,
) {
    context.getDrawable(resId)?.mutate()?.apply {
        setTint(color)
        setBounds(x, y, x + width, y + height)
        draw(canvas)
    }
}
