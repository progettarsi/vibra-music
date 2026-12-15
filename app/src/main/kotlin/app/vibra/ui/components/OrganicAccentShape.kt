/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import app.vibra.ui.theme.VibraIcons
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.toPath
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.theme.VibraEmotionalShapes
import app.vibra.ui.theme.VibraNoir
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.compose.asPainter
import coil3.memory.MemoryCache
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import moe.rukamori.archivetune.ui.utils.resize

/**
 * Shared Material 3 Expressive organic accent decoration (`Cookie9Sided` from
 * [VibraEmotionalShapes.NumberOnePolygon]) used behind `#1` highlights on Profile and Stats.
 *
 * - Draws strictly via a cached `Path` inside [drawWithCache] (zero per-frame Path allocations,
 *   zero `SWPathRenderer` clip uploads during scroll).
 * - Reads [accentColor] only inside `onDrawBehind` (0 recompositions when color animates).
 */
@Composable
fun OrganicAccentBackdrop(
    accentColor: () -> Color,
    modifier: Modifier = Modifier,
    fillAlpha: Float = 0.22f,
    strokeAlpha: Float = 0.34f,
    rotationDegrees: Float = -12f,
) {
    Box(
        modifier =
            modifier
                .clearAndSetSemantics {}
                .drawWithCache {
                    val side = size.minDimension
                    if (side <= 0f) return@drawWithCache onDrawBehind {}
                    val basePath = VibraEmotionalShapes.NumberOnePolygon.toPath().asComposePath()
                    val bounds = basePath.getBounds()
                    val bw = bounds.width.coerceAtLeast(1e-3f)
                    val bh = bounds.height.coerceAtLeast(1e-3f)
                    val scaledPath =
                        Path().apply {
                            addPath(basePath)
                            transform(
                                Matrix().apply {
                                    translate(-bounds.left, -bounds.top)
                                    scale(side / bw, side / bh)
                                    translate((size.width - side) * 0.5f, (size.height - side) * 0.5f)
                                },
                            )
                        }
                    val stroke = Stroke(width = 1.25.dp.toPx())
                    val pivot = Offset(size.width * 0.5f, size.height * 0.5f)
                    onDrawBehind {
                        val tint = accentColor()
                        rotate(degrees = rotationDegrees, pivot = pivot) {
                            drawPath(path = scaledPath, color = tint.copy(alpha = fillAlpha))
                            drawPath(path = scaledPath, color = tint.copy(alpha = strokeAlpha), style = stroke)
                        }
                    }
                },
    )
}

private const val OrganicArtistFadeInMs = 280

/**
 * Shared `#1` Artist organic avatar (`Cookie9Sided`, singleton [VibraEmotionalShapes.NumberOneShape])
 * reused between Profile's `QuickStatisticsBento` and Stats' `Hero #1` for exact 1:1 visual continuity.
 *
 * - Peeks Coil's [MemoryCache] synchronously on Frame 0 using a deterministic [resizedUrl] key so
 *   reopening Profile (or morphing Profile <-> Stats) renders the cached bitmap immediately without
 *   reloading from zero.
 * - On cold loads (cache miss), keeps the placeholder icon visible underneath and fades the loaded
 *   image in purely on the GPU layer (`graphicsLayer { alpha }`, 0 recompositions/frame).
 */
@Composable
fun OrganicArtistAvatar(
    artworkUrl: String?,
    size: Dp,
    modifier: Modifier = Modifier,
    sizePx: Int = SmallArtworkPx,
    participateInExpansionFlight: Boolean = false,
    entityKey: String? = null,
) {
    val organicShape = VibraEmotionalShapes.NumberOneShape
    val context = LocalPlatformContext.current
    val imageLoader = remember(context) { SingletonImageLoader.get(context) }
    val reducedMotion = rememberReducedMotion()
    val resizedUrl =
        remember(artworkUrl, sizePx) {
            artworkUrl?.takeIf { it.isNotBlank() }?.resize(sizePx, sizePx)
        }
    val cachedPainter =
        remember(imageLoader, resizedUrl, context) {
            resizedUrl?.let { key ->
                imageLoader.memoryCache?.get(MemoryCache.Key(key))?.image?.asPainter(context)
            }
        }
    // Retain last visible painter strictly within the same entityKey so async artwork upgrades
    // (e.g. YTM -> Apple HD) stay visible underneath while the upgraded portrait fades in.
    var lastPainter by remember(entityKey) { mutableStateOf<Painter?>(null) }
    if (cachedPainter != null && lastPainter !== cachedPainter) {
        lastPainter = cachedPainter
    }

    Box(
        modifier =
            modifier
                .size(size)
                .graphicsLayer {
                    shape = organicShape
                    clip = true
                }.background(Color(0xFF26262C)),
        contentAlignment = Alignment.Center,
    ) {
        if (cachedPainter != null) {
            Image(
                painter = cachedPainter,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            val fallbackPainter = lastPainter
            if (fallbackPainter != null) {
                Image(
                    painter = fallbackPainter,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    painter = painterResource(VibraIcons.User),
                    contentDescription = null,
                    tint = VibraNoir.Secondary,
                    modifier = Modifier.size((size * 0.34f).coerceAtLeast(24.dp)),
                )
            }

            if (resizedUrl != null) {
                val request =
                    remember(context, resizedUrl, sizePx) {
                        ImageRequest
                            .Builder(context)
                            .data(resizedUrl)
                            .size(sizePx, sizePx)
                            .memoryCacheKey(resizedUrl)
                            .diskCacheKey(resizedUrl)
                            .memoryCachePolicy(CachePolicy.ENABLED)
                            .diskCachePolicy(CachePolicy.ENABLED)
                            .crossfade(false)
                            .build()
                    }
                var isLoaded by remember(entityKey, resizedUrl) { mutableStateOf(false) }
                val imageAlpha = remember(entityKey, resizedUrl) { Animatable(if (reducedMotion) 1f else 0f) }

                LaunchedEffect(entityKey, resizedUrl, isLoaded, reducedMotion) {
                    if (isLoaded) {
                        if (reducedMotion) {
                            imageAlpha.snapTo(1f)
                        } else {
                            imageAlpha.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(durationMillis = OrganicArtistFadeInMs, easing = FastOutSlowInEasing),
                            )
                        }
                    }
                }

                key(entityKey) {
                    AsyncImage(
                        model = request,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        onSuccess = { result ->
                            lastPainter = result.painter
                            isLoaded = true
                        },
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .graphicsLayer { alpha = imageAlpha.value },
                    )
                }
            }
        }
    }
}
