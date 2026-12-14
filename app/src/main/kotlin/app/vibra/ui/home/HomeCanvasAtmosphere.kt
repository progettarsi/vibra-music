/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.util.LruCache
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vibra.domain.playback.LocalPlaybackFacade
import app.vibra.performance.ArtworkPalettes
import app.vibra.ui.components.VibraRenderMode
import app.vibra.ui.components.applyStackBlur
import app.vibra.ui.components.isLikedSongsArtworkUrl
import app.vibra.ui.components.rememberVibraRenderMode
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.theme.VibraDimens
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.R

private const val AMBIENT_ORB_SIZE_PX = 72
private const val AMBIENT_ORB_BLUR_RADIUS = 11
private val NeutralPlayingGlowFallback = Color(0xFFD6D8DE)

private val HomeAmbientOrbCache = LruCache<String, ImageBitmap>(24)

/** Releases pre-baked ambient parallax orb textures on memory pressure. */
fun trimHomeAmbientOrbsCache() {
    HomeAmbientOrbCache.evictAll()
}

/**
 * Zero-recomposition pixel scroll accumulator for [HomeAmbientParallaxLayer] with explicit
 * anti-drift reset whenever the feed returns to top, finishes pull-to-refresh, or changes session.
 */
@Stable
class HomeParallaxScrollTracker {
    var scrollAccumPx: Float by mutableFloatStateOf(0f)
        internal set

    fun reset() {
        scrollAccumPx = 0f
    }

    val nestedScrollConnection: NestedScrollConnection =
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (consumed.y != 0f) {
                    // Consumed y < 0 means scrolling downward into the feed -> positive scrollAccumPx.
                    scrollAccumPx = (scrollAccumPx - consumed.y).coerceAtLeast(0f)
                }
                return Offset.Zero
            }
        }
}

@Composable
fun rememberHomeParallaxScrollTracker(
    listState: LazyListState,
    sessionId: String?,
    isRefreshing: Boolean,
): HomeParallaxScrollTracker {
    val tracker = remember { HomeParallaxScrollTracker() }

    // Anti-drift reset #1: list returned cleanly to (0, 0).
    LaunchedEffect(listState, tracker) {
        snapshotFlow { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 }
            .distinctUntilChanged()
            .collect { atTop ->
                if (atTop) tracker.reset()
            }
    }

    // Anti-drift reset #2: sessionId changed.
    LaunchedEffect(sessionId, tracker) {
        tracker.reset()
    }

    // Anti-drift reset #3: pull-to-refresh completed.
    var wasRefreshing by remember { mutableStateOf(isRefreshing) }
    LaunchedEffect(isRefreshing, tracker) {
        if (wasRefreshing && !isRefreshing) {
            tracker.reset()
        }
        wasRefreshing = isRefreshing
    }

    return tracker
}

private data class AmbientOrbPlacement(
    val xFraction: Float,
    val baseYFraction: Float,
    val sizeWidthFraction: Float,
    val parallaxSpeed: Float,
    val alpha: Float,
)

// Differentiated sizes (large, medium, small blurred artwork shapes) staggered below the half-screen
// hero with balanced OLED opacity (0.17f..0.24f) so they remain visibly atmospheric on #000000.
private val FullOrbPlacements =
    listOf(
        AmbientOrbPlacement(xFraction = 0.08f, baseYFraction = 0.48f, sizeWidthFraction = 0.94f, parallaxSpeed = 0.11f, alpha = 0.24f),
        AmbientOrbPlacement(xFraction = 0.92f, baseYFraction = 0.64f, sizeWidthFraction = 0.62f, parallaxSpeed = 0.19f, alpha = 0.21f),
        AmbientOrbPlacement(xFraction = 0.16f, baseYFraction = 0.86f, sizeWidthFraction = 0.78f, parallaxSpeed = 0.14f, alpha = 0.19f),
        AmbientOrbPlacement(xFraction = 0.86f, baseYFraction = 1.08f, sizeWidthFraction = 0.50f, parallaxSpeed = 0.24f, alpha = 0.18f),
        AmbientOrbPlacement(xFraction = 0.34f, baseYFraction = 1.28f, sizeWidthFraction = 0.68f, parallaxSpeed = 0.16f, alpha = 0.17f),
    )

/**
 * Layer 0.5 — Ambient Artwork Parallax Orbs behind the scrolling Mobile Homepage:
 * - Pre-baked `72×72` blurred, luminance-lifted & softly-vignetted orb textures (`1` textured quad
 *   per orb on GPU, zero live blur).
 * - Differentiated sizes (large, medium, small) and multi-plane parallax speeds.
 * - Balanced OLED opacities (`0.17f..0.24f`) perceptible on `#000000` without washing out contrast.
 * - Parallax read strictly inside `drawBehind` (0 recompositions/frame, anti-drift reset via
 *   [HomeParallaxScrollTracker]).
 * - Binary render mode: [VibraRenderMode.FULL] = 5 differentiated orbs, [VibraRenderMode.LITE] = disabled.
 */
@Composable
internal fun HomeAmbientParallaxLayer(
    coverUrls: List<String>,
    scrollTracker: HomeParallaxScrollTracker,
    modifier: Modifier = Modifier,
) {
    if (rememberVibraRenderMode() == VibraRenderMode.LITE) return
    val reducedMotion = rememberReducedMotion()
    val placements = FullOrbPlacements
    val targetUrls = remember(coverUrls, placements.size) { coverUrls.filter { it.isNotBlank() }.distinct().take(placements.size) }

    val context = LocalContext.current
    // Retain previously baked orbs while a new set loads so reload / late cover arrivals never flash blank.
    var orbBitmaps by remember {
        mutableStateOf(targetUrls.mapNotNull { HomeAmbientOrbCache.get(it) })
    }

    LaunchedEffect(targetUrls) {
        if (targetUrls.isEmpty()) return@LaunchedEffect
        val cached = targetUrls.mapNotNull { HomeAmbientOrbCache.get(it) }
        if (cached.size == targetUrls.size) {
            orbBitmaps = cached
            return@LaunchedEffect
        }
        val appContext = context.applicationContext
        val built =
            withContext(Dispatchers.IO) {
                targetUrls
                    .map { url ->
                        async {
                            HomeAmbientOrbCache.get(url)
                                ?: bakeAmbientOrbBitmap(appContext, url)?.also {
                                    HomeAmbientOrbCache.put(url, it)
                                }
                        }
                    }.awaitAll()
                    .filterNotNull()
            }
        if (built.isNotEmpty()) {
            orbBitmaps = built
        }
    }

    if (orbBitmaps.isEmpty()) return

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .clearAndSetSemantics {}
                .drawBehind {
                    val w = size.width
                    val h = size.height
                    if (w <= 0f || h <= 0f) return@drawBehind
                    val accum = if (reducedMotion) 0f else scrollTracker.scrollAccumPx
                    val wrapSpan = h * 1.55f
                    val count = placements.size
                    val bmpCount = orbBitmaps.size
                    for (i in 0 until count) {
                        val spec = placements[i]
                        val bmp = orbBitmaps[i % bmpCount]
                        val diameter = (w * spec.sizeWidthFraction).roundToInt().coerceAtLeast(1)
                        val half = diameter * 0.5f
                        val rawY = h * spec.baseYFraction - accum * spec.parallaxSpeed
                        // Smooth wrap across [ -half, wrapSpan - half ] so orbs keep floating on endless scroll.
                        val wrappedY = (((rawY + half) % wrapSpan) + wrapSpan) % wrapSpan - half
                        val left = (w * spec.xFraction - half).roundToInt()
                        val top = (wrappedY - half).roundToInt()
                        drawImage(
                            image = bmp,
                            dstOffset = IntOffset(left, top),
                            dstSize = IntSize(diameter, diameter),
                            alpha = spec.alpha,
                        )
                    }
                },
    )
}

/**
 * Shared isolated playing-track glow color resolver observing both `resolvedMediaMetadata` and
 * `mediaMetadata`, backed by [ArtworkPalettes] cache with a guaranteed non-blank fallback even
 * for dark/monochrome album art.
 */
@Composable
internal fun rememberHomePlayingGlowColor(): Color {
    if (rememberVibraRenderMode() == VibraRenderMode.LITE) return Color.Transparent
    val playback = LocalPlaybackFacade.current ?: return Color.Transparent
    val resolvedMeta by playback.resolvedMediaMetadata.collectAsStateWithLifecycle()
    val rawMeta by playback.mediaMetadata.collectAsStateWithLifecycle()
    val metadata = resolvedMeta ?: rawMeta
    val artworkUrl = metadata?.thumbnailUrl
    val context = LocalContext.current
    val reducedMotion = rememberReducedMotion()

    var targetColor by remember(metadata?.id, artworkUrl) {
        val peeked =
            artworkUrl
                ?.takeIf { it.isNotBlank() && !isLikedSongsArtworkUrl(it) }
                ?.let { ArtworkPalettes.peek(it) }
        mutableStateOf(
            when {
                metadata == null -> Color.Transparent
                isLikedSongsArtworkUrl(artworkUrl) -> Color(0xFFD93282)
                peeked != null -> extractVividGlowColor(peeked)
                else -> NeutralPlayingGlowFallback
            },
        )
    }

    LaunchedEffect(metadata?.id, artworkUrl) {
        if (metadata == null) {
            targetColor = Color.Transparent
            return@LaunchedEffect
        }
        if (artworkUrl.isNullOrBlank()) {
            targetColor = NeutralPlayingGlowFallback
            return@LaunchedEffect
        }
        if (isLikedSongsArtworkUrl(artworkUrl)) {
            targetColor = Color(0xFFD93282)
            return@LaunchedEffect
        }
        val palette = ArtworkPalettes.load(context, artworkUrl)
        targetColor = extractVividGlowColor(palette)
    }

    val animatedColor by animateColorAsState(
        targetValue = targetColor,
        animationSpec = tween(durationMillis = if (reducedMotion) 0 else 750, easing = FastOutSlowInEasing),
        label = "homeBottomPlayingGlow",
    )
    return animatedColor
}

/**
 * Layer 0.75 — Soft elliptical atmospheric glow anchored at the bottom edge behind the Dock,
 * smoothly tinted from the currently playing track's artwork.
 *
 * The glow center sits at the bottom edge of the viewport and its vertical reach extends above
 * the Dock by the same distance as the space below the Dock (`navigationBars + DockBottomMargin`),
 * keeping the top halo specular with the bottom dock clearance.
 *
 * Isolated in its own composable scope so track transitions NEVER recompose the Homepage feed.
 */
@Composable
internal fun HomeBottomPlayingGlow(
    modifier: Modifier = Modifier,
) {
    val animatedColor = rememberHomePlayingGlowColor()
    if (animatedColor.alpha <= 0.005f) return

    val density = LocalDensity.current
    val navBarBottomPx = WindowInsets.navigationBars.getBottom(density).toFloat()
    val dockBottomSpacePx = navBarBottomPx + with(density) { VibraDimens.DockBottomMargin.toPx() }
    val dockHeightPx = with(density) { VibraDimens.DockHeight.toPx() }

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .clearAndSetSemantics {}
                .drawWithCache {
                    val specularSpanPx = dockHeightPx + 2f * dockBottomSpacePx
                    // Soft feathered tail (+15%) so the visible glow body ends cleanly at
                    // dockTopY - dockBottomSpacePx (specular with the space below the dock).
                    val radiusY = (specularSpanPx * 1.15f).coerceAtLeast(1f)
                    val radiusX = maxOf(size.width * 0.96f, radiusY * 1.4f)
                    val horizontalScale = radiusX / radiusY
                    val center = Offset(size.width * 0.5f, size.height)
                    val brush =
                        if (size.width > 0f && size.height > 0f) {
                            Brush.radialGradient(
                                0.00f to animatedColor.copy(alpha = 0.14f),
                                0.30f to animatedColor.copy(alpha = 0.12f),
                                0.58f to animatedColor.copy(alpha = 0.08f),
                                0.80f to animatedColor.copy(alpha = 0.035f),
                                0.93f to animatedColor.copy(alpha = 0.010f),
                                1.00f to Color.Transparent,
                                center = center,
                                radius = radiusY,
                            )
                        } else {
                            null
                        }
                    onDrawBehind {
                        if (brush != null) {
                            scale(scaleX = horizontalScale, scaleY = 1f, pivot = center) {
                                drawCircle(
                                    brush = brush,
                                    radius = radiusY,
                                    center = center,
                                )
                            }
                        }
                    }
                },
    )
}

internal fun extractVividGlowColor(palette: androidx.palette.graphics.Palette?): Color {
    if (palette == null) return NeutralPlayingGlowFallback
    val hsv = FloatArray(3)
    val dominant = palette.dominantSwatch
    val chosenSwatch =
        if (dominant != null) {
            android.graphics.Color.colorToHSV(dominant.rgb, hsv)
            if (hsv[1] >= 0.14f && hsv[2] >= 0.12f) {
                dominant
            } else {
                // Dominant area is near-black/white/grey: pick the most populated chromatic swatch
                // so the glow still reflects the artwork's real main color instead of a tiny 1% accent.
                val minPop = (dominant.population * 0.06f).toInt().coerceAtLeast(1)
                palette.swatches
                    .filter { sw ->
                        sw.population >= minPop &&
                            run {
                                android.graphics.Color.colorToHSV(sw.rgb, hsv)
                                hsv[1] >= 0.14f && hsv[2] >= 0.12f
                            }
                    }.maxByOrNull { it.population }
                    ?: palette.mutedSwatch
                    ?: palette.vibrantSwatch
                    ?: palette.darkVibrantSwatch
                    ?: palette.lightVibrantSwatch
                    ?: dominant
            }
        } else {
            palette.vibrantSwatch
                ?: palette.mutedSwatch
                ?: palette.lightVibrantSwatch
                ?: palette.darkVibrantSwatch
                ?: palette.lightMutedSwatch
                ?: return NeutralPlayingGlowFallback
        }
    android.graphics.Color.colorToHSV(chosenSwatch.rgb, hsv)
    if (hsv[1] < 0.12f) {
        // Truly monochrome artwork: keep a neutral soft silver tint instead of inventing a hue
        return NeutralPlayingGlowFallback
    }
    // Keep the cover's real hue and faithful saturation, while pre-lifting luminance (V) so
    // low-alpha blending on pure black #000000 stays true to the cover without turning muddy.
    hsv[1] = (hsv[1] * 1.05f).coerceIn(0.28f, 0.80f)
    hsv[2] = (hsv[2] + 0.24f).coerceIn(0.80f, 0.96f)
    return Color(android.graphics.Color.HSVToColor(hsv))
}

/**
 * Off-thread pre-baking of a single `72×72` blurred, luminance-normalized & softly-vignetted orb
 * texture from a cover URL so even dark covers produce a rich, legible soft glow on `#000000`.
 */
private suspend fun bakeAmbientOrbBitmap(
    appContext: Context,
    url: String,
): ImageBitmap? =
    try {
        val data: Any =
            if (isLikedSongsArtworkUrl(url)) {
                R.drawable.vibra_liked_songs_cover
            } else {
                url
            }
        val req =
            ImageRequest
                .Builder(appContext)
                .data(data)
                .size(AMBIENT_ORB_SIZE_PX)
                .allowHardware(false)
                .build()
        val result = SingletonImageLoader.get(appContext).execute(req) as? SuccessResult ?: return null
        val decoded = result.image.toBitmap()
        withContext(Dispatchers.Default) {
            val side = AMBIENT_ORB_SIZE_PX
            val work = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(work)
            val cropSide = minOf(decoded.width, decoded.height)
            val left = (decoded.width - cropSide) / 2
            val top = (decoded.height - cropSide) / 2
            canvas.drawBitmap(
                decoded,
                Rect(left, top, left + cropSide, top + cropSide),
                Rect(0, 0, side, side),
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
            )
            applyStackBlur(work, radius = AMBIENT_ORB_BLUR_RADIUS)

            val pixels = IntArray(side * side)
            work.getPixels(pixels, 0, side, 0, 0, side, side)

            // Compute average brightness so very dark covers are gently lifted onto #000000
            var lumSum = 0L
            for (p in pixels) {
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                lumSum += (r * 3 + g * 6 + b) / 10
            }
            val avgLum = (lumSum.toFloat() / pixels.size.coerceAtLeast(1)) / 255f
            val liftGain = if (avgLum < 0.35f) (0.42f / avgLum.coerceAtLeast(0.14f)).coerceIn(1.1f, 2.2f) else 1.08f
            val hsv = FloatArray(3)

            val half = (side - 1) * 0.5f
            val invHalf = 1f / half.coerceAtLeast(1f)
            for (y in 0 until side) {
                val dy = (y - half) * invHalf
                val rowOff = y * side
                for (x in 0 until side) {
                    val dx = (x - half) * invHalf
                    val dist = hypot(dx, dy).coerceIn(0f, 1f)
                    val inv = (1f - dist).coerceIn(0f, 1f)
                    // Softer radial falloff preserving visible blurred cover shapes without square edges
                    val falloff = inv.pow(1.45f)
                    val aByte = (falloff * 255f).toInt().coerceIn(0, 255)
                    val idx = rowOff + x
                    android.graphics.Color.colorToHSV(pixels[idx], hsv)
                    hsv[1] = (hsv[1] * 1.18f).coerceAtMost(0.95f)
                    hsv[2] = (hsv[2] * liftGain).coerceIn(0.14f, 0.96f)
                    val boostedRgb = android.graphics.Color.HSVToColor(hsv) and 0x00FFFFFF
                    pixels[idx] = (aByte shl 24) or boostedRgb
                }
            }
            work.setPixels(pixels, 0, side, 0, 0, side, side)
            work.asImageBitmap()
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: Throwable) {
        null
    }
