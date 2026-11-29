/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.detail

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.vibra.performance.ArtworkPalettes
import app.vibra.ui.components.CoverSwatch
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.isLikedSongsArtworkUrl
import app.vibra.ui.components.vividSwatch
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.LiquidSpeed
import app.vibra.ui.shell.LocalPageFlight
import app.vibra.ui.theme.VibraNoir
import moe.rukamori.archivetune.R

/** Semantic backdrop kind for detail screens (both render the crisp full-bleed primary cover). */
enum class MediaHeroBackdropMode {
    AlbumArtwork,
    PlaylistBlurred,
}

@Immutable
data class DetailBackdropPalette(
    val baseColor: Color,
    val primaryGlow: Color,
    val secondaryGlow: Color,
)

/**
 * Extracts and animates the deep cover-tinted Noir background behind Album & Playlist screens
 * (DESIGN.md §9 #1: artwork color exception). Uses [ArtworkPalettes] cache at zero scroll cost.
 */
@Composable
fun rememberMediaDetailBackdropColor(
    artworkUrl: String?,
    fallback: Color = VibraNoir.Back,
    tintStrength: Float = 0.54f,
): Color = rememberMediaDetailPalette(artworkUrl, fallback, tintStrength).baseColor

private fun deriveDetailBackdropPalette(
    palette: androidx.palette.graphics.Palette,
    fallback: Color,
    tintStrength: Float,
): DetailBackdropPalette {
    val swatches = palette.swatches.map { CoverSwatch(Color(it.rgb), it.population) }
    val vividColor = vividSwatch(swatches)
    val primaryRgb =
        vividColor?.toArgb()
            ?: palette.vibrantSwatch?.rgb
            ?: palette.darkVibrantSwatch?.rgb
            ?: palette.dominantSwatch?.rgb
    val secondaryRgb =
        palette.darkVibrantSwatch?.rgb
            ?: palette.mutedSwatch?.rgb
            ?: palette.darkMutedSwatch?.rgb
            ?: primaryRgb
    val base =
        VibraMediaDetailFormat.deriveBackdropColor(
            dominantRgb = primaryRgb,
            baseColor = fallback,
            tintStrength = tintStrength,
        )
    return DetailBackdropPalette(
        baseColor = base,
        primaryGlow = primaryRgb?.let { Color(it).copy(alpha = 1f) } ?: base,
        secondaryGlow = secondaryRgb?.let { Color(it).copy(alpha = 1f) } ?: base,
    )
}

private fun peekDetailBackdropPalette(
    artworkUrl: String?,
    fallback: Color,
    tintStrength: Float,
): DetailBackdropPalette? {
    if (artworkUrl.isNullOrBlank()) return null
    if (isLikedSongsArtworkUrl(artworkUrl)) {
        val base =
            VibraMediaDetailFormat.deriveBackdropColor(
                dominantRgb = 0xFF8C145B.toInt(),
                baseColor = fallback,
                tintStrength = tintStrength,
            )
        return DetailBackdropPalette(
            baseColor = base,
            primaryGlow = Color(0xFF9C1B68),
            secondaryGlow = Color(0xFF561042),
        )
    }
    return ArtworkPalettes.peek(artworkUrl)?.let { palette ->
        deriveDetailBackdropPalette(palette, fallback, tintStrength)
    }
}

@Composable
fun rememberMediaDetailPalette(
    artworkUrl: String?,
    fallback: Color = VibraNoir.Back,
    tintStrength: Float = 0.54f,
): DetailBackdropPalette {
    val context = LocalContext.current
    val defaultPalette =
        remember(fallback) {
            DetailBackdropPalette(
                baseColor = fallback,
                primaryGlow = fallback,
                secondaryGlow = fallback,
            )
        }
    var target by remember(fallback) {
        mutableStateOf(
            peekDetailBackdropPalette(artworkUrl, fallback, tintStrength) ?: defaultPalette,
        )
    }
    var hasResolvedPalette by remember(fallback) {
        mutableStateOf(peekDetailBackdropPalette(artworkUrl, fallback, tintStrength) != null)
    }

    LaunchedEffect(artworkUrl, fallback, tintStrength) {
        if (artworkUrl.isNullOrBlank()) {
            // Keep an already-resolved tint across transient URL reloads (e.g. preview -> loaded metadata).
            if (!hasResolvedPalette) {
                target = defaultPalette
            }
            return@LaunchedEffect
        }
        peekDetailBackdropPalette(artworkUrl, fallback, tintStrength)?.let { cached ->
            target = cached
            hasResolvedPalette = true
            return@LaunchedEffect
        }
        val palette = ArtworkPalettes.load(context, artworkUrl)
        if (palette == null) {
            // Never flash back to flat Noir if an upgraded URL (e.g. YouTube -> Apple) fails to extract.
            if (!hasResolvedPalette) {
                target = defaultPalette
            }
            return@LaunchedEffect
        }
        target = deriveDetailBackdropPalette(palette, fallback, tintStrength)
        hasResolvedPalette = true
    }

    val spec = Liquid.effects<Color>(LiquidSpeed.Fast)
    val baseAnim by animateColorAsState(target.baseColor, spec, label = "detailBackdropBase")
    val primaryGlowAnim by animateColorAsState(target.primaryGlow, spec, label = "detailBackdropGlow1")
    val secondaryGlowAnim by animateColorAsState(target.secondaryGlow, spec, label = "detailBackdropGlow2")
    return DetailBackdropPalette(
        baseColor = baseAnim,
        primaryGlow = primaryGlowAnim,
        secondaryGlow = secondaryGlowAnim,
    )
}

/**
 * Full-bleed crisp 1:1 cover backdrop + soft cover-derived atmospheric gradient shared by Album
 * and Playlist screens:
 * - Upper ~68% of the 1:1 cover stays 100% crisp, bright, and unobstructed.
 * - Final ~30–32% dissolves smoothly (6-stop cubic curve + gentle legibility merge) into
 *   [palette.baseColor], covering the full hero title & subtitle zone for effortless readability.
 * - Soft multi-point atmospheric glows derived from the cover extend behind the full screen so
 *   translucent frosted glass tracklist surfaces (`Background Blur 20dp`) always float over a
 *   rich, diffused color wash instead of a flat monochrome fill.
 */
@Composable
fun VibraMediaDetailBackdrop(
    @Suppress("UNUSED_PARAMETER") mode: MediaHeroBackdropMode,
    artworkUrls: List<String?>,
    coverHeight: Dp,
    palette: DetailBackdropPalette,
    scrollProgress: () -> Float,
    @DrawableRes fallbackIcon: Int = R.drawable.music_note,
    isLoading: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val flight = LocalPageFlight.current
    val openingPreview = flight?.openingMediaPreview()
    val primaryUrl =
        remember(artworkUrls, openingPreview) {
            artworkUrls.firstOrNull { !it.isNullOrBlank() }
                ?: openingPreview?.thumbnailUrl?.takeIf { it.isNotBlank() }
        }
    val retainedArtwork = openingPreview?.let { preview -> remember(preview) { mutableStateOf(preview.painter) } }
    val artworkSizePx = DetailArtworkPx
    val tintedBackColor = palette.baseColor

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(tintedBackColor)
                .drawWithCache {
                    val coverBottomPx = coverHeight.toPx()
                    val c1 = Offset(size.width * 0.50f, coverBottomPx * 0.96f)
                    val r1 = size.width * 0.95f
                    val b1 = Brush.radialGradient(listOf(palette.primaryGlow.copy(alpha = 0.28f), Color.Transparent), center = c1, radius = r1)
                    val c2 = Offset(size.width * 0.14f, size.height * 0.66f)
                    val r2 = size.width * 0.85f
                    val b2 = Brush.radialGradient(listOf(palette.secondaryGlow.copy(alpha = 0.22f), Color.Transparent), center = c2, radius = r2)
                    val c3 = Offset(size.width * 0.88f, size.height * 0.82f)
                    val r3 = size.width * 0.78f
                    val b3 = Brush.radialGradient(listOf(palette.primaryGlow.copy(alpha = 0.16f), Color.Transparent), center = c3, radius = r3)
                    onDrawBehind {
                        drawCircle(brush = b1, radius = r1, center = c1)
                        drawCircle(brush = b2, radius = r2, center = c2)
                        drawCircle(brush = b3, radius = r3, center = c3)
                    }
                },
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(coverHeight + 28.dp)
                    .graphicsLayer {
                        compositingStrategy = CompositingStrategy.Offscreen
                        val p = scrollProgress().coerceIn(0f, 1f)
                        translationY = -p * 84.dp.toPx()
                        alpha = (1f - p * 0.96f).coerceIn(0f, 1f)
                    }.drawWithContent {
                        drawContent()
                        // Gentle tinted legibility wash across the bottom ~30% where title + subtitle sit
                        drawRect(
                            Brush.verticalGradient(
                                0.00f to Color.Transparent,
                                0.66f to Color.Transparent,
                                0.78f to tintedBackColor.copy(alpha = 0.30f),
                                0.89f to tintedBackColor.copy(alpha = 0.66f),
                                1.00f to tintedBackColor.copy(alpha = 0.94f),
                            ),
                        )
                        // Silky 6-stop DstIn alpha dissolve across the final ~30% (0.68 -> 1.00)
                        drawRect(
                            brush =
                                Brush.verticalGradient(
                                    0.00f to Color.White,
                                    0.68f to Color.White,
                                    0.76f to Color.White.copy(alpha = 0.86f),
                                    0.83f to Color.White.copy(alpha = 0.56f),
                                    0.90f to Color.White.copy(alpha = 0.26f),
                                    0.96f to Color.White.copy(alpha = 0.07f),
                                    1.00f to Color.Transparent,
                                ),
                            blendMode = BlendMode.DstIn,
                        )
                    },
        ) {
            VibraArtwork(
                url = primaryUrl,
                shape = RectangleShape,
                fallbackIcon = fallbackIcon,
                sizePx = artworkSizePx,
                placeholderUrl = openingPreview?.thumbnailUrl,
                placeholderSizePx = openingPreview?.sizePx,
                participateInExpansionFlight = false,
                retainedPainter = retainedArtwork,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

private const val DetailArtworkPx = 1080
