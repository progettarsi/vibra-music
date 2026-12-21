/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.lyrics

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.saveable.Saver
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

internal const val MaxExportVerses = 4
internal const val LyricsCardWidth = 1080
internal const val VibraLogoViewportWidth = 762f
internal const val VibraLogoViewportHeight = 527f

private const val DarkInkArgb = 0xFF17131B.toInt()
private const val WhiteInkArgb = 0xFFFFFFFF.toInt()
private const val DefaultCoverHue = 222f

@Immutable
internal data class LyricsCardVerse(
    val text: String,
    val translation: String? = null,
    val hasGapBefore: Boolean = false,
)

@Immutable
internal data class LyricsCardContent(
    val title: String,
    val subtitle: String,
    val coverUrl: String?,
    val verses: List<LyricsCardVerse>,
    val rawCoverColor: Int? = null,
) {
    val hasTranslations: Boolean
        get() = verses.any { !it.translation.isNullOrBlank() }

    fun asPlainText(includeTranslation: Boolean = false): String {
        val body =
            buildString {
                verses.forEachIndexed { index, verse ->
                    if (index > 0) {
                        append('\n')
                        if (verse.hasGapBefore) {
                            append("…\n")
                        }
                    }
                    append(verse.text.trim())
                    val translated = verse.translation?.trim()?.takeIf { includeTranslation && it.isNotEmpty() }
                    if (translated != null) {
                        append('\n')
                        append(translated)
                    }
                }
            }
        val attribution =
            listOf(title.trim(), subtitle.trim())
                .filter { it.isNotEmpty() }
                .joinToString(" — ")
        return if (attribution.isEmpty()) body else "$body\n\n— $attribution"
    }
}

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

@Immutable
internal data class LyricsCardRenderOptions(
    val format: LyricsCardFormat = LyricsCardFormat.Square,
    val style: LyricsCardStyle = LyricsCardStyle.Cover,
    val includeTranslation: Boolean = false,
)

@Immutable
internal data class CoverCardPalette(
    val topArgb: Int,
    val bottomArgb: Int,
    val inkArgb: Int,
)

/** Builds the card subtitle: primary artists, falling back to album title only when artist is blank. */
internal fun buildLyricsCardSubtitle(
    artists: List<String>,
    albumTitle: String?,
): String {
    val artistLine = artists.map(String::trim).filter(String::isNotEmpty).joinToString(", ")
    if (artistLine.isNotEmpty()) return artistLine
    return albumTitle?.trim().orEmpty()
}

/** Preserves the native 762:527 aspect ratio of `ic_vibra_logo.xml` for a target height in px. */
internal fun computeVibraLogoSize(height: Int): Pair<Int, Int> {
    val safeHeight = height.coerceAtLeast(1)
    val width = (safeHeight * (VibraLogoViewportWidth / VibraLogoViewportHeight)).roundToInt().coerceAtLeast(1)
    return width to safeHeight
}

/**
 * Derives a rich, deep editorial palette for [LyricsCardStyle.Cover] from the raw cover color.
 * Desaturated or grey/black artworks receive a chromatic saturation floor and lifted luminance
 * so Cover remains clearly distinct from [LyricsCardStyle.Dark], while guaranteeing WCAG >= 4.5:1.
 */
internal fun resolveCoverCardPalette(rawCoverArgb: Int): CoverCardPalette {
    val opaque = rawCoverArgb or 0xFF000000.toInt()
    val hsl = argbToHsl(opaque)
    val rawHue = hsl[0]
    val rawSat = hsl[1]
    val rawLight = hsl[2]

    val isDesaturated = rawSat < 0.16f
    val hue = if (rawSat < 0.05f) DefaultCoverHue else rawHue
    val satTop =
        if (isDesaturated) {
            0.28f
        } else {
            rawSat.coerceIn(0.42f, 0.72f)
        }
    val satBottom = (satTop * 0.92f).coerceIn(0.24f, 0.70f)
    var topL =
        if (isDesaturated) {
            0.34f
        } else {
            rawLight.coerceIn(0.26f, 0.40f)
        }
    var bottomL = (topL - 0.10f).coerceAtLeast(0.18f)
    val bottomHue = (hue + 8f) % 360f

    var topArgb = hslToArgb(hue, satTop, topL)
    var bottomArgb = hslToArgb(bottomHue, satBottom, bottomL)
    var inkArgb = bestCardInk(topArgb, bottomArgb)

    var guard = 0
    while (minCardContrast(inkArgb, topArgb, bottomArgb) < 4.5 && guard < 16) {
        if (inkArgb == WhiteInkArgb) {
            topL = (topL - 0.03f).coerceAtLeast(0.14f)
            bottomL = (bottomL - 0.02f).coerceAtLeast(0.10f)
        } else {
            topL = (topL + 0.03f).coerceAtMost(0.88f)
            bottomL = (bottomL + 0.03f).coerceAtMost(0.84f)
        }
        topArgb = hslToArgb(hue, satTop, topL)
        bottomArgb = hslToArgb(bottomHue, satBottom, bottomL)
        inkArgb = bestCardInk(topArgb, bottomArgb)
        guard++
    }

    return CoverCardPalette(
        topArgb = topArgb,
        bottomArgb = bottomArgb,
        inkArgb = inkArgb,
    )
}

internal fun wcagContrast(fgArgb: Int, bgArgb: Int): Double {
    val l1 = relativeLuminance(fgArgb)
    val l2 = relativeLuminance(bgArgb)
    val lighter = max(l1, l2)
    val darker = min(l1, l2)
    return (lighter + 0.05) / (darker + 0.05)
}

internal fun relativeLuminance(argb: Int): Double {
    fun channel(value: Int): Double {
        val s = value / 255.0
        return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
    }
    val r = channel((argb shr 16) and 0xFF)
    val g = channel((argb shr 8) and 0xFF)
    val b = channel(argb and 0xFF)
    return 0.2126 * r + 0.7152 * g + 0.0722 * b
}

private fun bestCardInk(topArgb: Int, bottomArgb: Int): Int {
    val whiteMin = minCardContrast(WhiteInkArgb, topArgb, bottomArgb)
    val darkMin = minCardContrast(DarkInkArgb, topArgb, bottomArgb)
    return if (whiteMin >= darkMin) WhiteInkArgb else DarkInkArgb
}

private fun minCardContrast(inkArgb: Int, topArgb: Int, bottomArgb: Int): Double =
    min(wcagContrast(inkArgb, topArgb), wcagContrast(inkArgb, bottomArgb))

internal fun argbToHsl(argb: Int): FloatArray {
    val r = ((argb shr 16) and 0xFF) / 255f
    val g = ((argb shr 8) and 0xFF) / 255f
    val b = (argb and 0xFF) / 255f
    val maxC = max(r, max(g, b))
    val minC = min(r, min(g, b))
    val delta = maxC - minC
    val l = (maxC + minC) / 2f
    val s =
        if (delta == 0f) {
            0f
        } else {
            delta / (1f - abs(2f * l - 1f))
        }
    val h =
        when {
            delta == 0f -> 0f
            maxC == r -> 60f * (((g - b) / delta) % 6f)
            maxC == g -> 60f * (((b - r) / delta) + 2f)
            else -> 60f * (((r - g) / delta) + 4f)
        }.let { if (it < 0f) it + 360f else it }
    return floatArrayOf(h, s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))
}

internal fun hslToArgb(h: Float, s: Float, l: Float): Int {
    val c = (1f - abs(2f * l - 1f)) * s
    val x = c * (1f - abs(((h / 60f) % 2f) - 1f))
    val m = l - c / 2f
    val (r1, g1, b1) =
        when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
    val r = ((r1 + m) * 255f).roundToInt().coerceIn(0, 255)
    val g = ((g1 + m) * 255f).roundToInt().coerceIn(0, 255)
    val b = ((b1 + m) * 255f).roundToInt().coerceIn(0, 255)
    return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
}

/**
 * Bundle-safe saver for [LyricsCardContent] so an open export dialog survives both
 * track transitions and configuration changes (rotation).
 */
internal val LyricsCardContentSaver: Saver<LyricsCardContent?, Any> =
    Saver(
        save = { content ->
            if (content == null) {
                false
            } else {
                val flat = ArrayList<Any?>(5 + content.verses.size * 3)
                flat.add(content.title)
                flat.add(content.subtitle)
                flat.add(content.coverUrl)
                flat.add(content.rawCoverColor)
                flat.add(content.verses.size)
                for (verse in content.verses) {
                    flat.add(verse.text)
                    flat.add(verse.translation)
                    flat.add(verse.hasGapBefore)
                }
                flat
            }
        },
        restore = { saved ->
            if (saved !is List<*> || saved.size < 5) {
                null
            } else {
                val title = saved[0] as? String ?: return@Saver null
                val subtitle = saved[1] as? String ?: ""
                val coverUrl = saved[2] as? String
                val rawCoverColor = saved[3] as? Int
                val count = (saved[4] as? Int)?.coerceAtLeast(0) ?: 0
                if (saved.size < 5 + count * 3) return@Saver null
                val verses =
                    List(count) { i ->
                        val base = 5 + i * 3
                        LyricsCardVerse(
                            text = saved[base] as? String ?: "",
                            translation = saved[base + 1] as? String,
                            hasGapBefore = saved[base + 2] as? Boolean ?: false,
                        )
                    }
                LyricsCardContent(
                    title = title,
                    subtitle = subtitle,
                    coverUrl = coverUrl,
                    verses = verses,
                    rawCoverColor = rawCoverColor,
                )
            }
        },
    )
