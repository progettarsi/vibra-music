/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.motion.expansionElement
import app.vibra.ui.motion.ExpansionArtworkContent
import app.vibra.ui.shell.LocalPageFlight
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription as semanticsContentDescription
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.ui.utils.YtimgResizePolicy
import moe.rukamori.archivetune.ui.utils.resize

/** Sentinel URI that resolves to Vibra's official Figma Liked Songs cover everywhere. */
const val VibraLikedSongsCoverUri = "vibra://liked-songs"

/** Returns true if [url] points to YouTube Music's stock Liked Songs art or Vibra's sentinel URI. */
fun isLikedSongsArtworkUrl(url: String?): Boolean {
    if (url.isNullOrBlank()) return false
    return url == VibraLikedSongsCoverUri ||
        url.contains("liked-music", ignoreCase = true) ||
        url.contains("liked_music", ignoreCase = true) ||
        url.contains("liked-songs", ignoreCase = true) ||
        url.contains("pbg/liked", ignoreCase = true)
}

/** Returns true if [playlistId] identifies the user's Liked Songs playlist across YouTube or local DB. */
fun isLikedSongsPlaylistId(playlistId: String?): Boolean =
    playlistId == "LM" || playlistId == "VLLM" || playlistId == "liked"

/**
 * Artwork image clipped to any (expressive) shape, with a designed fallback.
 *
 * When there is no URL — or loading fails — a themed gradient placeholder is shown
 * instead of a blank box, so missing artwork still looks intentional.
 *
 * @param sizePx requested decode size; the URL is resized server-side where supported
 *        (googleusercontent / ytimg), which keeps memory low in long lists.
 * @param placeholderSizePx decode size of a smaller copy of the same cover that is probably
 *        already in memory (e.g. [SmallArtworkPx] from the mini-player): it is shown at once
 *        while the large one loads, so a cover that grows never blinks empty.
 * @param containerColor colour shown inside the artwork shape while the image loads.
 * @param retainedPainter last visible cover for this item, also used while a replacement loads.
 * @param onLoaded called once the requested image (not the placeholder) is drawn.
 */
@Composable
fun VibraArtwork(
    url: String?,
    shape: Shape,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    sizePx: Int = 544,
    placeholderUrl: String? = null,
    placeholderSizePx: Int? = null,
    @DrawableRes fallbackIcon: Int = VibraIcons.MusicNote,
    containerColor: Color = Color.Transparent,
    primaryArtwork: Boolean = false,
    participateInExpansionFlight: Boolean = true,
    ytimgResizePolicy: YtimgResizePolicy = YtimgResizePolicy.AllowAnyAspect,
    retainedPainter: MutableState<Painter?>? = null,
    entityKey: String? = null,
    onLoaded: (() -> Unit)? = null,
) {
    val context = LocalPlatformContext.current
    val previous = retainedPainter?.value
    // Track previous URL strictly within the same entityKey in a plain non-State holder so
    // post-load onSuccess never triggers a second recomposition, while async artwork upgrades for
    // the SAME entity (e.g. YTM -> Apple HD) still keep the old bitmap cached in Coil as
    // placeholder with zero blank flash and switching entities NEVER leaks the previous image.
    val lastStable = remember(entityKey) { LastStableArtwork() }
    val effectivePlaceholderUrl =
        placeholderUrl ?: lastStable.url?.takeIf { it != url && !url.isNullOrBlank() }
    val effectivePlaceholderSizePx =
        placeholderSizePx ?: if (effectivePlaceholderUrl != null) lastStable.sizePx ?: sizePx else null
    val transferPainter = LocalPageFlight.current?.let { remember(entityKey, url, sizePx) { mutableStateOf<Painter?>(previous) } }
    var failed by remember(entityKey, url, sizePx) { mutableStateOf(false) }
    val expansionArtwork =
        remember(participateInExpansionFlight, url, shape, sizePx, containerColor, contentDescription, transferPainter) {
            if (participateInExpansionFlight && url != null) {
                ExpansionArtworkContent(url, shape, sizePx, containerColor, contentDescription, transferPainter)
            } else {
                null
            }
        }
    val expansionMod =
        if (participateInExpansionFlight) {
            Modifier.expansionElement(
                url,
                "artwork",
                expansionArtwork,
                primary = primaryArtwork,
            )
        } else {
            Modifier
        }
    Box(
        modifier =
            modifier
                .then(expansionMod)
                .clip(shape)
                .background(containerColor),
        contentAlignment = Alignment.Center,
    ) {
        if (isLikedSongsArtworkUrl(url)) {
            VibraLikedSongsCover(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .then(
                            if (contentDescription != null) {
                                Modifier.semantics { semanticsContentDescription = contentDescription }
                            } else {
                                Modifier
                            },
                        ),
            )
        } else if (url.isNullOrBlank()) {
            if (previous != null) {
                Image(
                    painter = previous,
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                ArtworkPlaceholder(fallbackIcon)
            }
        } else if (failed && previous == null) {
            ArtworkPlaceholder(fallbackIcon)
        } else {
            val model =
                remember(context, url, sizePx, effectivePlaceholderUrl, effectivePlaceholderSizePx, ytimgResizePolicy, retainedPainter) {
                    val resized = url.resize(sizePx, sizePx, ytimgResizePolicy = ytimgResizePolicy)
                    val isServerResized =
                        url.contains("googleusercontent.com") ||
                            url.contains("ggpht.com") ||
                            url.contains("i.ytimg.com")
                    val needsDecodeBound = !isServerResized
                    if (!needsDecodeBound && effectivePlaceholderSizePx == null && retainedPainter == null) {
                        resized
                    } else {
                        ImageRequest
                            .Builder(context)
                            .data(resized)
                            .apply {
                                if (needsDecodeBound) size(sizePx, sizePx)
                                if (effectivePlaceholderSizePx != null) {
                                    val cacheSource = effectivePlaceholderUrl?.takeIf { it.isNotBlank() } ?: url
                                    placeholderMemoryCacheKey(
                                        cacheSource.resize(
                                            effectivePlaceholderSizePx,
                                            effectivePlaceholderSizePx,
                                            ytimgResizePolicy = ytimgResizePolicy,
                                        ),
                                    )
                                }
                                if (retainedPainter != null || placeholderSizePx != null) crossfade(false)
                            }
                            .build()
                    }
                }
            key(entityKey) {
                AsyncImage(
                    model = model,
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Crop,
                    placeholder = previous,
                    error = previous,
                    onError = { failed = true },
                    onSuccess = { result ->
                        lastStable.url = url
                        lastStable.sizePx = sizePx
                        transferPainter?.value = result.painter
                        if (retainedPainter != null) retainedPainter.value = result.painter
                        onLoaded?.invoke()
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

/** Non-State holder avoiding post-load recomposition on Coil onSuccess. */
private class LastStableArtwork {
    var url: String? = null
    var sizePx: Int? = null
}

/** Decode size of cookie-sized covers (mini-player, dock). */
const val SmallArtworkPx = 160

/** Decode size of the full player's cover; prefetched while the mini-player shows a track. */
const val PlayerArtworkPx = 1080

/**
 * Gradient placeholder used when artwork is missing. It follows the theme palette
 * (primary → tertiary), so local playlists without covers never clash with the UI.
 */
@Composable
fun ArtworkPlaceholder(
    @DrawableRes icon: Int,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(placeholderBrush()),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
            modifier = Modifier.fillMaxWidth(0.32f),
        )
    }
}

/** Convenience used by placeholders for list skeletons. */
@Composable
fun ArtworkSkeleton(
    shape: Shape,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
    )
}

@Composable
private fun placeholderBrush(): Brush {
    val scheme = MaterialTheme.colorScheme
    return Brush.linearGradient(
        colors = listOf(scheme.primaryContainer, scheme.primary.copy(alpha = 0.85f), scheme.tertiaryContainer),
    )
}

/**
 * Procedural text-free cover for Liked Songs: deep berry-magenta gradient, subtle rose bloom,
 * organic M3 Expressive outlines, and a centered Solar heart.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun VibraLikedSongsCover(modifier: Modifier = Modifier) {
    val cookieShape = MaterialShapes.Cookie9Sided.toShape()
    val flowerShape = MaterialShapes.Flower.toShape()
    val backgroundBrush =
        remember {
            Brush.linearGradient(
                colors = listOf(Color(0xFF8C145B), Color(0xFF560938), Color(0xFF2B041C)),
            )
        }

    Box(
        modifier = modifier.background(backgroundBrush),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val bloomBrush =
                            Brush.radialGradient(
                                colors = listOf(Color(0x55D93282), Color.Transparent),
                                center = Offset(size.width * 0.82f, size.height * 0.16f),
                                radius = size.maxDimension * 0.72f,
                            )
                        val vignetteBrush =
                            Brush.radialGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.28f)),
                                center = Offset(size.width * 0.5f, size.height * 0.5f),
                                radius = size.maxDimension * 0.78f,
                            )
                        val centerGlowBrush =
                            Brush.radialGradient(
                                colors = listOf(Color(0x38FF6BA8), Color.Transparent),
                                center = Offset(size.width * 0.5f, size.height * 0.5f),
                                radius = size.minDimension * 0.42f,
                            )
                        val strokePx = (size.minDimension * 0.028f).coerceIn(1.2.dp.toPx(), 6.dp.toPx())
                        val strokeStyle = Stroke(width = strokePx)
                        val cookieDiam = size.minDimension * 0.78f
                        val cookieOutline = cookieShape.createOutline(Size(cookieDiam, cookieDiam), layoutDirection, this)
                        val flowerDiam = size.minDimension * 0.80f
                        val flowerOutline = flowerShape.createOutline(Size(flowerDiam, flowerDiam), layoutDirection, this)
                        val cookieColor = Color.White.copy(alpha = 0.22f)
                        val flowerColor = Color.White.copy(alpha = 0.18f)

                        onDrawBehind {
                            drawRect(brush = bloomBrush)
                            drawRect(brush = vignetteBrush)
                            withTransform({
                                translate(left = -cookieDiam * 0.42f, top = -cookieDiam * 0.28f)
                                rotate(degrees = -14f, pivot = Offset(cookieDiam * 0.5f, cookieDiam * 0.5f))
                            }) {
                                drawOutline(outline = cookieOutline, color = cookieColor, style = strokeStyle)
                            }
                            withTransform({
                                translate(left = size.width - flowerDiam * 0.56f, top = size.height - flowerDiam * 0.68f)
                                rotate(degrees = 18f, pivot = Offset(flowerDiam * 0.5f, flowerDiam * 0.5f))
                            }) {
                                drawOutline(outline = flowerOutline, color = flowerColor, style = strokeStyle)
                            }
                            drawRect(brush = centerGlowBrush)
                        }
                    },
        )

        Icon(
            painter = painterResource(app.vibra.ui.theme.VibraIcons.HeartFilled),
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.94f),
            modifier = Modifier.fillMaxSize(0.36f),
        )
    }
}
