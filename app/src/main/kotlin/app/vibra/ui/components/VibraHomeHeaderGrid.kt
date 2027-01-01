/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.os.Build
import android.util.LruCache
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.vibra.ui.motion.VibraHeroZoom
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.theme.VibraNoir
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.R

@Immutable
private data class CachedHeaderGrid(
    val sharpBitmap: ImageBitmap,
    val tileBitmaps: List<ImageBitmap>,
    val restBitmap: ImageBitmap,
    val scrolledBitmap: ImageBitmap,
    val glowBitmap: ImageBitmap?,
    val ambientLeft: Color,
    val ambientRight: Color,
    val ambientLower: Color,
)

private val DefaultAmbientLeft = Color(0xFF3E2466)
private val DefaultAmbientRight = Color(0xFF6B2239)
private val DefaultAmbientLower = Color(0xFF1A3A5C)

private val HeaderGridCache = LruCache<String, CachedHeaderGrid>(4)

/** Releases cached header bitmaps on memory trim. */
internal fun trimHomeHeaderGridCache() {
    HeaderGridCache.evictAll()
}

/**
 * Homepage "For You" tilted cover grid backdrop (default `-30°` for Mobile rewrite;
 * `-7.29°` + legacy edge glows preserved for [app.vibra.ui.home.VibraHomeTabletLegacy]):
 *
 * - **FULL (API 33+)**: Pre-composited sharp cover collage fed through a cached half-res
 *   hardware [RenderNode] with separable 9-tap AGSL variable blur peaking right behind/below
 *   the Play button (`y ≈ 0.78`, `0.00 ms` GPU cost at rest, culled once `scrollProgress >= 0.995f`).
 *   During pull-to-refresh (`isRefreshing`), columns and rows slide in alternating directions
 *   with a dedicated 13-tap AGSL directional motion-blur pass and settle seamlessly onto the
 *   final covers with zero snap.
 * - **FULL (API 31–32)**: Two off-thread pre-baked StackBlur bitmaps (`restBitmap` vertical blur +
 *   `scrolledBitmap` heavy blur) crossfaded in `graphicsLayer` (`0.00 ms` GPU blur at rest), plus
 *   lightweight multi-tap directional slide during refresh.
 * - **LITE**: Single compact `320×320` pre-baked bitmap with progressive top-sharp -> bottom-bokeh dissolve
 *   (zero AGSL, zero `RenderEffect`, zero live blur).
 * - Zero `Modifier.blur()`, zero `CompositingStrategy.Offscreen`, zero `BlurMaskFilter`.
 */
@Composable
fun VibraHomeHeaderGrid(
    coverUrls: List<String?>,
    headerHeight: Dp,
    scrollProgress: () -> Float,
    scrollOffsetPx: () -> Float,
    pullProgress: () -> Float = { 0f },
    isRefreshing: Boolean = false,
    modifier: Modifier = Modifier,
    renderMode: VibraRenderMode = rememberVibraRenderMode(),
    rotationDegrees: Float = -30f,
    pureBlackCanvas: Boolean = false,
    showLegacyEdgeGlows: Boolean = true,
    preparingPreview: Boolean = false,
) {
    val context = LocalContext.current
    val cleanedUrls = remember(coverUrls) { coverUrls.filterNotNull().filter { it.isNotBlank() }.distinct().take(9) }
    val isFullRender = renderMode == VibraRenderMode.FULL
    val useAgslHeader =
        isFullRender &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    val useDualStackBlur = isFullRender && !useAgslHeader
    val tierTag =
        when {
            !isFullRender -> "L"
            useAgslHeader -> "A"
            else -> "F"
        }
    val bgTag = if (pureBlackCanvas) "B" else "N"
    val glowTag = if (showLegacyEdgeGlows) "G" else "0"
    val cacheKey = remember(cleanedUrls, tierTag, bgTag, glowTag) { "$tierTag|$bgTag|$glowTag|${cleanedUrls.joinToString("|")}" }
    var cached by remember { mutableStateOf(if (cleanedUrls.isNotEmpty()) HeaderGridCache.get(cacheKey) else null) }
    var previousCached by remember { mutableStateOf<CachedHeaderGrid?>(null) }
    val crossfade = remember { Animatable(1f) }
    val reducedMotion = rememberReducedMotion()
    val backdropColor = if (pureBlackCanvas) Color.Black else VibraNoir.Back

    val shuffleEngine = remember { HeaderGridShuffleEngine(initialGeneration = 0) }
    var currentGeneration by remember { mutableIntStateOf(0) }
    val generationGrids = remember { HashMap<Int, CachedHeaderGrid>(4) }
    var shuffleActiveState by remember { mutableStateOf(false) }
    var shuffleFrameTick by remember { mutableLongStateOf(0L) }
    var crossfadeTrigger by remember { mutableIntStateOf(0) }

    // Seed initial cached grid into generation table if cache hit on first composition.
    val initialCached = cached
    if (initialCached != null && generationGrids.isEmpty()) {
        generationGrids[currentGeneration] = initialCached
    }

    suspend fun adoptLoadedGrid(next: CachedHeaderGrid) {
        if (next === cached) return
        val prev = cached
        val nextGen = currentGeneration + 1
        currentGeneration = nextGen
        generationGrids[nextGen] = next
        shuffleEngine.onTargetGenerationChanged(nextGen)
        if (shuffleEngine.isActive) {
            // Let the active shuffle glide and settle seamlessly onto `next` without snapping or double-fading.
            cached = next
            previousCached = null
        } else {
            if (prev != null && !reducedMotion) {
                crossfade.snapTo(0f)
                previousCached = prev
                cached = next
                crossfadeTrigger++
            } else {
                previousCached = null
                cached = next
                crossfade.snapTo(1f)
            }
            generationGrids.keys.retainAll(setOf(nextGen))
        }
    }

    LaunchedEffect(crossfadeTrigger) {
        if (crossfadeTrigger == 0) return@LaunchedEffect
        crossfade.animateTo(1f, tween(durationMillis = 420, easing = FastOutSlowInEasing))
        previousCached = null
    }

    // With motion disabled keep the previous grid until all refresh sources have settled.
    val holdStill = reducedMotion && cached != null && (isRefreshing || preparingPreview)
    var loadingGrid by remember(cacheKey, holdStill) { mutableStateOf(cleanedUrls.isNotEmpty()) }
    // A changed key is pending even before the loader starts, including cache hits.
    val pending = preparingPreview || loadingGrid
    SideEffect {
        shuffleEngine.setReducedMotion(reducedMotion)
        shuffleActiveState = cached != null && shuffleEngine.onRefreshStateChanged(isRefreshing, pending)
    }

    LaunchedEffect(cacheKey, holdStill) {
        if (cleanedUrls.isEmpty() || holdStill) return@LaunchedEffect
        if (reducedMotion && cached != null) delay(HeaderGridShuffleSpec.StableCoverWindowMs.toLong())
        try {
            val existing = HeaderGridCache.get(cacheKey)
            if (existing != null) {
                adoptLoadedGrid(existing)
                return@LaunchedEffect
            }
            val appContext = context.applicationContext
            val built =
                withContext(Dispatchers.IO) {
                    val loader = SingletonImageLoader.get(appContext)
                    val decodePx = if (!isFullRender) 160 else 200
                    val bitmaps =
                        cleanedUrls
                            .map { url ->
                                async {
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
                                                .size(decodePx)
                                                .allowHardware(false)
                                                .build()
                                        val res = loader.execute(req) as? SuccessResult ?: return@async null
                                        // These are read-only sources. Coil may retain the decoded bitmap in its cache.
                                        val source = res.image.toBitmap()
                                        if (source.config == Bitmap.Config.ARGB_8888) source else source.copy(Bitmap.Config.ARGB_8888, false)
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (_: Throwable) {
                                        null
                                    }
                                }
                            }.awaitAll()
                            .filterNotNull()

                    if (bitmaps.isEmpty()) return@withContext null

                    withContext(Dispatchers.Default) {
                        val gridSize = if (!isFullRender) 320 else 480
                        val metrics = computeHeaderGridMetrics(gridSize)
                        val srcPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

                        // Pre-bake rounded square tiles once and reuse them for both sharpBitmap and live shuffle
                        // so rest frames and shuffle boundary frames are pixel-identical.
                        val uniqueTiles =
                            bitmaps.map { srcBmp ->
                                val tileBmp = Bitmap.createBitmap(metrics.cellSide, metrics.cellSide, Bitmap.Config.ARGB_8888)
                                val tileCanvas = Canvas(tileBmp)
                                val tileRect = RectF(0f, 0f, metrics.cellSide.toFloat(), metrics.cellSide.toFloat())
                                drawRoundedCoverTile(tileCanvas, srcBmp, tileRect, metrics.cornerRadius, srcPaint)
                                tileBmp.asImageBitmap()
                            }
                        val tileBitmaps =
                            List(HeaderGridShuffleSpec.TileCount) { idx ->
                                uniqueTiles[idx % uniqueTiles.size]
                            }

                        val sharp = Bitmap.createBitmap(gridSize, gridSize, Bitmap.Config.ARGB_8888)
                        val canvas = Canvas(sharp)
                        canvas.drawColor(backdropColor.toArgb())
                        var tileIdx = 0
                        for (r in 0 until HeaderGridShuffleSpec.GridDim) {
                            for (c in 0 until HeaderGridShuffleSpec.GridDim) {
                                val tileBmp = tileBitmaps[tileIdx].asAndroidBitmap()
                                val left = metrics.originX + c * metrics.pitch
                                val top = metrics.originY + r * metrics.pitch
                                canvas.drawBitmap(tileBmp, left, top, srcPaint)
                                tileIdx++
                            }
                        }

                        val ambientLeft =
                            if (showLegacyEdgeGlows) extractVibrantAmbient(bitmaps[0], fallback = DefaultAmbientLeft) else DefaultAmbientLeft
                        val ambientRight =
                            if (showLegacyEdgeGlows) extractVibrantAmbient(bitmaps[bitmaps.size / 2], fallback = DefaultAmbientRight) else DefaultAmbientRight
                        val ambientLower =
                            if (showLegacyEdgeGlows) extractVibrantAmbient(bitmaps.last(), fallback = DefaultAmbientLower) else DefaultAmbientLower

                        val sharpImage = sharp.asImageBitmap()
                        val restImage: ImageBitmap
                        val scrolledImage: ImageBitmap
                        when {
                            useAgslHeader -> {
                                // API 33+ HIGH tier renders sharpBitmap through AGSL RenderNode; skip CPU StackBlur & extra bitmaps.
                                restImage = sharpImage
                                scrolledImage = sharpImage
                            }
                            !isFullRender -> {
                                // LITE mode: pre-bake progressive top-sharp -> bottom-bokeh once off-thread
                                // (0.00 ms GPU/frame) so the Home hero keeps its editorial look without AGSL.
                                val peakBlur = sharp.copy(Bitmap.Config.ARGB_8888, true)
                                applyStackBlur(peakBlur, radius = 14)
                                val dissolved = bakeVerticalAlphaDissolve(sharp, peakBlur, strong = false).asImageBitmap()
                                peakBlur.recycle()
                                restImage = dissolved
                                scrolledImage = dissolved
                            }
                            else -> {
                                val mildBlur = sharp.copy(Bitmap.Config.ARGB_8888, true)
                                val peakBlur = sharp.copy(Bitmap.Config.ARGB_8888, true)
                                applyStackBlur(mildBlur, radius = 4)
                                applyStackBlur(peakBlur, radius = 26)
                                restImage = bakeVerticalAlphaDissolve(mildBlur, peakBlur, strong = false).asImageBitmap()
                                scrolledImage = bakeVerticalAlphaDissolve(peakBlur, peakBlur, strong = true).asImageBitmap()
                                mildBlur.recycle()
                                peakBlur.recycle()
                            }
                        }

                        CachedHeaderGrid(
                            sharpBitmap = sharpImage,
                            tileBitmaps = tileBitmaps,
                            restBitmap = restImage,
                            scrolledBitmap = scrolledImage,
                            glowBitmap = if (showLegacyEdgeGlows) bakeAmbientGlowTexture(ambientLeft, ambientRight, ambientLower) else null,
                            ambientLeft = ambientLeft,
                            ambientRight = ambientRight,
                            ambientLower = ambientLower,
                        )
                    }
                }
            if (built != null) {
                HeaderGridCache.put(cacheKey, built)
                adoptLoadedGrid(built)
            }
        } finally {
            loadingGrid = false
        }
    }

    // Frame clock runs ONLY while the refresh shuffle is actively animating (0 redraws in idle).
    LaunchedEffect(shuffleActiveState) {
        if (!shuffleActiveState) return@LaunchedEffect
        var lastFrameNanos = withFrameNanos { it }
        shuffleFrameTick = lastFrameNanos
        while (true) {
            val nowNanos = withFrameNanos { it }
            val deltaMs = (nowNanos - lastFrameNanos) / 1_000_000f
            lastFrameNanos = nowNanos
            val stillActive = shuffleEngine.advance(deltaMs)
            shuffleFrameTick = nowNanos
            if (!stillActive) {
                shuffleActiveState = false
                generationGrids.keys.retainAll(setOf(currentGeneration))
                break
            }
        }
    }

    val agslHolder =
        remember(useAgslHeader) {
            if (useAgslHeader && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                AgslHeaderBlurNodeHolder()
            } else {
                null
            }
        }
    if (agslHolder != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        DisposableEffect(agslHolder) {
            VibraSharedBlurRegistry.register(agslHolder)
            onDispose {
                VibraSharedBlurRegistry.unregister(agslHolder)
                agslHolder.discard()
            }
        }
    }

    val tileResolver: (Long) -> Bitmap? =
        remember(generationGrids) {
            { packed ->
                val gen = HeaderTileRef.generation(packed)
                val slot = HeaderTileRef.slot(packed).coerceIn(0, HeaderGridShuffleSpec.TileCount - 1)
                val grid = generationGrids[gen] ?: cached
                val bmp = grid?.tileBitmaps?.getOrNull(slot)?.asAndroidBitmap()
                if (bmp != null && !bmp.isRecycled) bmp else null
            }
        }
    val fallbackShufflePainter = remember { FallbackShufflePainter() }

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .clipToBounds()
                .clearAndSetSemantics {},
    ) {
        if (showLegacyEdgeGlows) {
            val glowImg = cached?.glowBitmap
            if (glowImg != null) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .drawBehind {
                                drawImage(
                                    image = glowImg,
                                    dstSize = IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1)),
                                )
                            },
                )
            }
        }

        val cur = cached
        val prev = previousCached
        val gridVisible by remember(scrollProgress) { derivedStateOf { scrollProgress() < 0.995f } }
        val showPrev by remember(prev) { derivedStateOf { prev != null && crossfade.value < 0.995f } }
        val overscanSize =
            if (abs(rotationDegrees) >= 18f) {
                maxOf(660.dp, headerHeight * 1.65f)
            } else {
                580.dp
            }
        val overscanOffsetY =
            if (abs(rotationDegrees) >= 18f) {
                -(headerHeight * 0.24f).coerceIn(84.dp, 136.dp)
            } else {
                (-90).dp
            }
        val baseMaxAlpha = if (pureBlackCanvas) 0.62f else 0.36f

        if (gridVisible && (cur != null || prev != null)) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(headerHeight + 64.dp)
                        .graphicsLayer {
                            val p = scrollProgress().coerceIn(0f, 1f)
                            val pull = pullProgress().coerceIn(0f, VibraHeroZoom.MaxPull)
                            val heroScale = VibraHeroZoom.scale(pull = pull, scrollProgress = p, reducedMotion = reducedMotion)
                            val s = heroScale
                            transformOrigin = VibraHeroZoom.Origin
                            scaleX = s
                            scaleY = s
                            translationY = (scrollOffsetPx() * 0.20f).coerceAtMost(0f)
                        },
            ) {
                if (useAgslHeader && agslHolder != null && cur != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    // HIGH tier (API 33+): cached half-res RenderNode with separable 9-tap AGSL
                    // variable vertical blur at rest, switching seamlessly to directional motion-blur
                    // column/row shuffle during pull-to-refresh.
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .drawBehind {
                                    // Subscribe draw phase to shuffle clock ticks only while active (0 recompositions).
                                    if (shuffleActiveState) {
                                        @Suppress("UNUSED_VARIABLE")
                                        val tick = shuffleFrameTick
                                    }
                                    val wPx = size.width.roundToInt()
                                    val hPx = size.height.roundToInt()
                                    if (wPx <= 0 || hPx <= 0) return@drawBehind
                                    val p = scrollProgress().coerceIn(0f, 1f)
                                    val headerAlpha = (baseMaxAlpha * (1f - p * 0.92f)).coerceIn(0f, baseMaxAlpha)
                                    if (headerAlpha <= 0.002f) return@drawBehind
                                    val frame = shuffleEngine.frame
                                    if (frame.active) {
                                        agslHolder.drawShuffledHeader(
                                            targetCanvas = drawContext.canvas.nativeCanvas,
                                            widthPx = wPx,
                                            heightPx = hPx,
                                            shuffleFrame = frame,
                                            resolveTile = tileResolver,
                                            fallbackBitmap = cur.restBitmap.asAndroidBitmap(),
                                            rotationDegrees = rotationDegrees,
                                            scrollProgress = p,
                                            backdropArgb = backdropColor.toArgb(),
                                            layerAlpha = headerAlpha,
                                        )
                                    } else {
                                        agslHolder.drawBlurredHeader(
                                            targetCanvas = drawContext.canvas.nativeCanvas,
                                            widthPx = wPx,
                                            heightPx = hPx,
                                            sharpBitmap = cur.sharpBitmap.asAndroidBitmap(),
                                            previousSharpBitmap = if (showPrev) prev?.sharpBitmap?.asAndroidBitmap() else null,
                                            crossfadeAlpha = crossfade.value,
                                            fallbackBitmap = cur.restBitmap.asAndroidBitmap(),
                                            rotationDegrees = rotationDegrees,
                                            scrollProgress = p,
                                            backdropArgb = backdropColor.toArgb(),
                                            layerAlpha = headerAlpha,
                                        )
                                    }
                                },
                    )
                } else {
                    // MEDIUM & LOW tiers: pre-baked StackBlur bitmaps at rest (0.00 ms GPU blur),
                    // with lightweight multi-tap directional slide during pull-to-refresh.
                    if (shuffleActiveState && cur != null) {
                        Box(
                            modifier =
                                Modifier
                                    .align(Alignment.TopCenter)
                                    .requiredSize(overscanSize)
                                    .offset(y = overscanOffsetY)
                                    .graphicsLayer {
                                        val p = scrollProgress().coerceIn(0f, 1f)
                                        rotationZ = rotationDegrees
                                        compositingStrategy = CompositingStrategy.ModulateAlpha
                                        alpha = (baseMaxAlpha * (1f - p * 0.92f)).coerceIn(0f, baseMaxAlpha)
                                    }
                                    .drawBehind {
                                        @Suppress("UNUSED_VARIABLE")
                                        val tick = shuffleFrameTick
                                        val frame = shuffleEngine.frame
                                        val sidePx = minOf(size.width, size.height)
                                        if (sidePx <= 1f) return@drawBehind
                                        fallbackShufflePainter.draw(
                                            canvas = drawContext.canvas.nativeCanvas,
                                            widthPx = size.width,
                                            heightPx = size.height,
                                            frame = frame,
                                            resolveTile = tileResolver,
                                            backdropArgb = backdropColor.toArgb(),
                                            isFullRender = isFullRender,
                                        )
                                    },
                        )
                        // Soft bottom dissolve matching baked vertical alpha dissolve on non-AGSL tiers.
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .drawWithCache {
                                        val fallbackFade =
                                            Brush.verticalGradient(
                                                0.00f to Color.Transparent,
                                                0.52f to Color.Transparent,
                                                0.78f to backdropColor.copy(alpha = 0.72f),
                                                0.96f to backdropColor,
                                                1.00f to backdropColor,
                                            )
                                        onDrawBehind {
                                            if (showLegacyEdgeGlows) {
                                                val p = scrollProgress().coerceIn(0f, 1f)
                                                val headerAlpha = (baseMaxAlpha * (1f - p * 0.92f)).coerceIn(0f, baseMaxAlpha)
                                                if (headerAlpha > 0.002f) {
                                                    drawRect(brush = fallbackFade, alpha = headerAlpha)
                                                }
                                            } else {
                                                drawRect(brush = fallbackFade)
                                            }
                                        }
                                    },
                        )
                    } else {
                        if (showPrev && prev != null) {
                            Image(
                                bitmap = prev.restBitmap,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier =
                                    Modifier
                                        .align(Alignment.TopCenter)
                                        .requiredSize(overscanSize)
                                        .offset(y = overscanOffsetY)
                                        .graphicsLayer {
                                            val p = scrollProgress().coerceIn(0f, 1f)
                                            val headerAlpha = (baseMaxAlpha * (1f - p * 0.92f)).coerceIn(0f, baseMaxAlpha)
                                            rotationZ = rotationDegrees
                                            compositingStrategy = CompositingStrategy.ModulateAlpha
                                            alpha = (1f - crossfade.value) * headerAlpha
                                        },
                            )
                        }
                        if (cur != null) {
                            Image(
                                bitmap = cur.restBitmap,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier =
                                    Modifier
                                        .align(Alignment.TopCenter)
                                        .requiredSize(overscanSize)
                                        .offset(y = overscanOffsetY)
                                        .graphicsLayer {
                                            val p = scrollProgress().coerceIn(0f, 1f)
                                            val headerAlpha = (baseMaxAlpha * (1f - p * 0.92f)).coerceIn(0f, baseMaxAlpha)
                                            rotationZ = rotationDegrees
                                            compositingStrategy = CompositingStrategy.ModulateAlpha
                                            alpha =
                                                if (useDualStackBlur) {
                                                    crossfade.value * (1f - p * 0.72f) * headerAlpha
                                                } else {
                                                    crossfade.value * headerAlpha
                                                }
                                        },
                            )
                            if (useDualStackBlur && cur.scrolledBitmap !== cur.restBitmap) {
                                Image(
                                    bitmap = cur.scrolledBitmap,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier =
                                        Modifier
                                            .align(Alignment.TopCenter)
                                            .requiredSize(overscanSize)
                                            .offset(y = overscanOffsetY)
                                            .graphicsLayer {
                                                val p = scrollProgress().coerceIn(0f, 1f)
                                                val headerAlpha = (baseMaxAlpha * (1f - p * 0.92f)).coerceIn(0f, baseMaxAlpha)
                                                rotationZ = rotationDegrees
                                                compositingStrategy = CompositingStrategy.ModulateAlpha
                                                alpha = crossfade.value * (p * 0.85f).coerceIn(0f, 0.85f) * headerAlpha
                                            },
                                )
                            }
                        }
                    }
                }

                // Soft vignette: on pureBlackCanvas the grid itself already dissolves to alpha=0
                // via AGSL / baked alpha dissolve, so we keep the bottom transparent to avoid
                // occluding HomeAmbientParallaxLayer beneath the hero.
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .drawWithCache {
                                val dissolve =
                                    if (pureBlackCanvas) {
                                        Brush.verticalGradient(
                                            0.00f to Color.Black.copy(alpha = 0.08f),
                                            0.20f to Color.Transparent,
                                            0.64f to Color.Black.copy(alpha = 0.16f),
                                            0.86f to Color.Black.copy(alpha = 0.36f),
                                            1.00f to Color.Transparent,
                                        )
                                    } else {
                                        Brush.verticalGradient(
                                            0.00f to backdropColor.copy(alpha = 0.24f),
                                            0.28f to Color.Transparent,
                                            0.56f to backdropColor.copy(alpha = 0.26f),
                                            0.76f to backdropColor.copy(alpha = 0.78f),
                                            0.92f to backdropColor.copy(alpha = 0.98f),
                                            1.00f to backdropColor,
                                        )
                                    }
                                onDrawBehind {
                                    if (showLegacyEdgeGlows) {
                                        val p = scrollProgress().coerceIn(0f, 1f)
                                        val headerAlpha = (baseMaxAlpha * (1f - p * 0.92f)).coerceIn(0f, baseMaxAlpha)
                                        if (headerAlpha > 0.002f) {
                                            drawRect(brush = dissolve, alpha = headerAlpha)
                                        }
                                    } else {
                                        drawRect(brush = dissolve)
                                    }
                                }
                            },
                )
            }
        }
    }
}

/**
 * Shared zero-allocation tile renderer for the 3×3 refresh shuffle.
 * Draws the 3 active lanes (columns or rows) with their 3 in-grid tiles plus 1 incoming edge tile
 * sliding in alternating directions; during landing, tiles smoothly cross-blend onto their final
 * target covers under the peak directional motion blur so the final frame matches `sharpBitmap`
 * pixel-for-pixel.
 */
private fun drawShuffledGridTiles(
    canvas: Canvas,
    metrics: HeaderGridMetrics,
    frame: HeaderGridShuffleFrame,
    resolveTile: (Long) -> Bitmap?,
    basePaint: Paint,
    blendPaint: Paint,
    dstRect: RectF,
) {
    val cellF = metrics.cellSide.toFloat()
    val pitch = metrics.pitch
    val isCols = frame.axis == HeaderShuffleAxis.COLUMNS
    val isLanding = frame.isLanding

    for (lane in 0 until HeaderGridShuffleSpec.GridDim) {
        val dir = frame.laneDirections[lane]
        val shift = dir * frame.laneProgress[lane] * pitch
        val landingBlend = if (isLanding) frame.laneLandingBlend[lane] else 0f
        val incomingRef = frame.incomingTiles[lane]

        // Draw the 3 base tiles plus the 1 entering edge tile (index = -1 when dir > 0, or 3 when dir < 0).
        val startIdx = if (dir > 0) -1 else 0
        val endIdx = if (dir > 0) 2 else 3
        for (pos in startIdx..endIdx) {
            val isIncoming = pos < 0 || pos >= HeaderGridShuffleSpec.GridDim
            val sourceRef =
                if (isIncoming) {
                    incomingRef
                } else {
                    val slot = if (isCols) pos * 3 + lane else lane * 3 + pos
                    frame.gridTiles[slot]
                }

            val destPos = pos + dir
            val targetRef =
                if (isLanding && destPos in 0 until HeaderGridShuffleSpec.GridDim) {
                    val destSlot = if (isCols) destPos * 3 + lane else lane * 3 + destPos
                    frame.landingTargetTiles[destSlot]
                } else {
                    sourceRef
                }

            val left =
                if (isCols) {
                    metrics.originX + lane * pitch
                } else {
                    metrics.originX + pos * pitch + shift
                }
            val top =
                if (isCols) {
                    metrics.originY + pos * pitch + shift
                } else {
                    metrics.originY + lane * pitch
                }
            dstRect.set(left, top, left + cellF, top + cellF)

            val srcBmp = resolveTile(sourceRef)
            val dstBmp = if (targetRef != sourceRef) resolveTile(targetRef) else srcBmp

            if (srcBmp == null && dstBmp == null) continue

            if (landingBlend >= 0.995f || srcBmp === dstBmp) {
                val bmp = dstBmp ?: srcBmp ?: continue
                canvas.drawBitmap(bmp, null, dstRect, basePaint)
            } else if (landingBlend <= 0.005f || dstBmp == null) {
                val bmp = srcBmp ?: continue
                canvas.drawBitmap(bmp, null, dstRect, basePaint)
            } else {
                if (srcBmp != null) {
                    canvas.drawBitmap(srcBmp, null, dstRect, basePaint)
                }
                blendPaint.alpha = (landingBlend * 255f).roundToInt().coerceIn(0, 255)
                canvas.drawBitmap(dstBmp, null, dstRect, blendPaint)
            }
        }
    }
}

/**
 * Lightweight Canvas painter for API < 33 and LITE tier refresh shuffle (multi-tap directional
 * ghost trail along the moving lane axis, zero `Modifier.blur`, zero `Offscreen`, zero `BlurMaskFilter`).
 */
private class FallbackShufflePainter {
    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val blendPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val tapOffsets = floatArrayOf(-1f, -0.5f, 0.5f, 1f)
    private val tapAlphaScale = floatArrayOf(0.45f, 0.85f, 0.85f, 0.45f)
    private val dstRect = RectF()
    private val metricsFull = computeHeaderGridMetrics(480)
    private val metricsLite = computeHeaderGridMetrics(320)

    fun draw(
        canvas: Canvas,
        widthPx: Float,
        heightPx: Float,
        frame: HeaderGridShuffleFrame,
        resolveTile: (Long) -> Bitmap?,
        backdropArgb: Int,
        isFullRender: Boolean,
    ) {
        val metrics = if (isFullRender) metricsFull else metricsLite
        val scale = maxOf(widthPx, heightPx) / metrics.gridSize.toFloat()
        val dx = (widthPx - metrics.gridSize * scale) * 0.5f
        val dy = (heightPx - metrics.gridSize * scale) * 0.5f
        val saved = canvas.save()
        canvas.drawColor(backdropArgb)
        canvas.translate(dx, dy)
        canvas.scale(scale, scale)

        // Subtle 4-tap directional motion-blur ghost trails behind moving lanes.
        val isCols = frame.axis == HeaderShuffleAxis.COLUMNS
        val maxBlur = metrics.gridSize * HeaderGridShuffleSpec.MaxMotionBlurFraction
        val anyBlur =
            frame.laneBlurFraction[0] > 0.05f ||
                frame.laneBlurFraction[1] > 0.05f ||
                frame.laneBlurFraction[2] > 0.05f
        if (anyBlur) {
            for (tapIdx in tapOffsets.indices) {
                val tapFrac = tapOffsets[tapIdx]
                val alphaFactor = tapAlphaScale[tapIdx]
                for (lane in 0 until HeaderGridShuffleSpec.GridDim) {
                    val blurFrac = frame.laneBlurFraction[lane]
                    if (blurFrac <= 0.05f) continue
                    val offsetPx = tapFrac * blurFrac * maxBlur * 0.65f
                    trailPaint.alpha = (blurFrac * 78f * alphaFactor).roundToInt().coerceIn(0, 96)
                    val laneSaved = canvas.save()
                    if (isCols) {
                        val laneLeft = metrics.originX + lane * metrics.pitch - metrics.gap * 0.5f
                        canvas.clipRect(laneLeft, 0f, laneLeft + metrics.pitch, metrics.gridSize.toFloat())
                        canvas.translate(0f, offsetPx)
                    } else {
                        val laneTop = metrics.originY + lane * metrics.pitch - metrics.gap * 0.5f
                        canvas.clipRect(0f, laneTop, metrics.gridSize.toFloat(), laneTop + metrics.pitch)
                        canvas.translate(offsetPx, 0f)
                    }
                    drawSingleLaneTiles(canvas, metrics, frame, lane, resolveTile, trailPaint, dstRect)
                    canvas.restoreToCount(laneSaved)
                }
            }
        }

        basePaint.alpha = 255
        drawShuffledGridTiles(canvas, metrics, frame, resolveTile, basePaint, blendPaint, dstRect)
        canvas.restoreToCount(saved)
    }

    private fun drawSingleLaneTiles(
        canvas: Canvas,
        metrics: HeaderGridMetrics,
        frame: HeaderGridShuffleFrame,
        lane: Int,
        resolveTile: (Long) -> Bitmap?,
        paint: Paint,
        dstRect: RectF,
    ) {
        val cellF = metrics.cellSide.toFloat()
        val pitch = metrics.pitch
        val isCols = frame.axis == HeaderShuffleAxis.COLUMNS
        val dir = frame.laneDirections[lane]
        val shift = dir * frame.laneProgress[lane] * pitch
        val startIdx = if (dir > 0) -1 else 0
        val endIdx = if (dir > 0) 2 else 3
        for (pos in startIdx..endIdx) {
            val isIncoming = pos < 0 || pos >= HeaderGridShuffleSpec.GridDim
            val ref =
                if (isIncoming) {
                    frame.incomingTiles[lane]
                } else {
                    val slot = if (isCols) pos * 3 + lane else lane * 3 + pos
                    frame.gridTiles[slot]
                }
            val bmp = resolveTile(ref) ?: continue
            val left = if (isCols) metrics.originX + lane * pitch else metrics.originX + pos * pitch + shift
            val top = if (isCols) metrics.originY + pos * pitch + shift else metrics.originY + lane * pitch
            dstRect.set(left, top, left + cellF, top + cellF)
            canvas.drawBitmap(bmp, null, dstRect, paint)
        }
    }
}

/**
 * Half-resolution cached hardware [RenderNode] applying a separable 9-tap AGSL variable vertical
 * blur on API 33+ (`HIGH` tier).
 *
 * - **At rest**: Re-records ONLY when cover bitmap, size, or rotation changes (`0.00 ms` GPU
 *   shader cost per frame), with zero-rebake A/B crossfade when covers update outside a shuffle.
 * - **During pull-to-refresh shuffle**: Renders the 3×3 moving lanes at native 480×480 into a
 *   [RenderNode], applies a single-pass 13-tap directional motion-blur AGSL shader aligned with the
 *   moving column/row axis (before `-20°` rotation), then feeds the exact same variable vertical
 *   blur + alpha dissolve so start and landing frames match the cached rest state pixel-for-pixel.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class AgslHeaderBlurNodeHolder : DiscardableBlurResource {
    private class BakedHeaderSlot(tag: String) {
        val restBlurNode = RenderNode("HomeHeaderAgslRestBlur_$tag")
        val restCachedNode = RenderNode("HomeHeaderAgslRestCached_$tag").apply {
            setUseCompositingLayer(true, Paint(Paint.FILTER_BITMAP_FLAG))
        }
        val scrolledBlurNode = RenderNode("HomeHeaderAgslScrolledBlur_$tag")
        val scrolledCachedNode = RenderNode("HomeHeaderAgslScrolledCached_$tag").apply {
            setUseCompositingLayer(true, Paint(Paint.FILTER_BITMAP_FLAG))
        }
        var bitmapRef: Bitmap? = null
        var width: Int = 0
        var height: Int = 0
        var rotation: Float = Float.NaN
        var bgArgb: Int = 0
        var valid: Boolean = false

        fun matches(
            bitmap: Bitmap,
            smallW: Int,
            smallH: Int,
            rotationDegrees: Float,
            backdropArgb: Int,
        ): Boolean =
            valid &&
                bitmapRef === bitmap &&
                width == smallW &&
                height == smallH &&
                rotation == rotationDegrees &&
                bgArgb == backdropArgb &&
                restCachedNode.hasDisplayList() &&
                scrolledCachedNode.hasDisplayList()

        fun discard() {
            valid = false
            bitmapRef = null
            restBlurNode.discardDisplayList()
            restCachedNode.discardDisplayList()
            scrolledBlurNode.discardDisplayList()
            scrolledCachedNode.discardDisplayList()
        }
    }

    private val sourceNode = RenderNode("HomeHeaderSharpSrc")
    private var activeSlot = BakedHeaderSlot("A")
    private var previousSlot: BakedHeaderSlot? = null

    // Live shuffle RenderNodes & shaders allocated lazily on first refresh (0 cold-start cost).
    private var shuffleGridNode: RenderNode? = null
    private var shuffleBlurNode: RenderNode? = null
    private var shuffleBlurCachedNode: RenderNode? = null
    private var shuffleVarBlurNode: RenderNode? = null
    private var shuffleNodesLive: Boolean = false
    private var shuffleBlurWidth = 0
    private var shuffleBlurHeight = 0
    private var shuffleBlurProgress = Float.NaN

    private val restShaderH = RuntimeShader(HEADER_VAR_BLUR_H_AGSL)
    private val restShaderV = RuntimeShader(HEADER_VAR_BLUR_V_AGSL)
    private val scrolledShaderH = RuntimeShader(HEADER_VAR_BLUR_H_AGSL)
    private val scrolledShaderV = RuntimeShader(HEADER_VAR_BLUR_V_AGSL)
    private val shuffleMotionShader by lazy {
        RuntimeShader(HEADER_SHUFFLE_MOTION_BLUR_AGSL).apply {
            val side = gridMetrics480.gridSize.toFloat()
            setFloatUniform("uSize", side, side)
        }
    }
    private val shuffleVarShaderH by lazy { RuntimeShader(HEADER_VAR_BLUR_H_AGSL) }
    private val shuffleVarShaderV by lazy { RuntimeShader(HEADER_VAR_BLUR_V_AGSL) }

    private val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val blendPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val scratchRect = RectF()
    private val gridMetrics480 = computeHeaderGridMetrics(480)

    fun drawBlurredHeader(
        targetCanvas: Canvas,
        widthPx: Int,
        heightPx: Int,
        sharpBitmap: Bitmap,
        previousSharpBitmap: Bitmap?,
        crossfadeAlpha: Float,
        fallbackBitmap: Bitmap,
        rotationDegrees: Float,
        scrollProgress: Float,
        backdropArgb: Int,
        layerAlpha: Float = 1f,
    ) {
        if (sharpBitmap.isRecycled) return
        val a = layerAlpha.coerceIn(0f, 1f)
        if (a <= 0.002f) return
        if (shuffleNodesLive) {
            discardShuffleNodes()
        }
        if (!targetCanvas.isHardwareAccelerated) {
            drawSoftwareFallback(targetCanvas, widthPx, heightPx, fallbackBitmap, rotationDegrees, a)
            return
        }
        val smallW = (widthPx / 2).coerceAtLeast(32)
        val smallH = (heightPx / 2).coerceAtLeast(32)

        if (!activeSlot.matches(sharpBitmap, smallW, smallH, rotationDegrees, backdropArgb)) {
            // Preserve the currently baked slot for zero-rebake crossfading if it matches previousSharpBitmap.
            if (previousSharpBitmap != null &&
                activeSlot.matches(previousSharpBitmap, smallW, smallH, rotationDegrees, backdropArgb)
            ) {
                val nextSlot = previousSlot ?: BakedHeaderSlot("B")
                previousSlot = activeSlot
                activeSlot = nextSlot
            }
            rebuildSlot(
                slot = activeSlot,
                smallW = smallW,
                smallH = smallH,
                sharpBitmap = sharpBitmap,
                rotationDegrees = rotationDegrees,
                backdropArgb = backdropArgb,
            )
        }

        val prev = previousSlot
        val showCrossfade =
            prev != null &&
                previousSharpBitmap != null &&
                crossfadeAlpha < 0.995f &&
                prev.matches(previousSharpBitmap, smallW, smallH, rotationDegrees, backdropArgb)
        if (!showCrossfade && prev != null && prev.valid) {
            prev.discard()
        }

        val p = scrollProgress.coerceIn(0f, 1f)
        val restWeight = (1f - p * 0.85f).coerceIn(0f, 1f)
        val saved = targetCanvas.save()
        targetCanvas.scale(widthPx.toFloat() / smallW.toFloat(), heightPx.toFloat() / smallH.toFloat())

        if (showCrossfade) {
            val prevSlot = prev!!
            val prevWeight = (1f - crossfadeAlpha).coerceIn(0f, 1f) * a
            val curWeight = crossfadeAlpha.coerceIn(0f, 1f) * a
            drawSlot(targetCanvas, prevSlot, restWeight * prevWeight, p * prevWeight)
            drawSlot(targetCanvas, activeSlot, restWeight * curWeight, p * curWeight)
        } else {
            drawSlot(targetCanvas, activeSlot, restWeight * a, p * a)
        }
        targetCanvas.restoreToCount(saved)
    }

    fun drawShuffledHeader(
        targetCanvas: Canvas,
        widthPx: Int,
        heightPx: Int,
        shuffleFrame: HeaderGridShuffleFrame,
        resolveTile: (Long) -> Bitmap?,
        fallbackBitmap: Bitmap,
        rotationDegrees: Float,
        scrollProgress: Float,
        backdropArgb: Int,
        layerAlpha: Float = 1f,
    ) {
        val a = layerAlpha.coerceIn(0f, 1f)
        if (a <= 0.002f) return
        if (!targetCanvas.isHardwareAccelerated) {
            drawSoftwareFallback(targetCanvas, widthPx, heightPx, fallbackBitmap, rotationDegrees, a)
            return
        }
        val smallW = (widthPx / 2).coerceAtLeast(32)
        val smallH = (heightPx / 2).coerceAtLeast(32)
        // Match sharpBitmap's exact 480×480 resolution so start/landing frames are pixel-identical
        // in sharpness to rest frames (zero sharpness pop on handover).
        val shuffleGridPx = gridMetrics480.gridSize
        val gridNode = shuffleGridNode ?: RenderNode("HomeHeaderShuffleGrid").also { shuffleGridNode = it }
        val blurNode = shuffleBlurNode ?: RenderNode("HomeHeaderShuffleMotionBlur").also { shuffleBlurNode = it }
        val blurCachedNode =
            shuffleBlurCachedNode
                ?: RenderNode("HomeHeaderShuffleMotionCached")
                    .apply { setUseCompositingLayer(true, Paint(Paint.FILTER_BITMAP_FLAG)) }
                    .also { shuffleBlurCachedNode = it }
        val varBlurNode = shuffleVarBlurNode ?: RenderNode("HomeHeaderShuffleVarBlur").also { shuffleVarBlurNode = it }

        // Pass 1: Draw the 3×3 moving lanes at native 480×480 into an axis-aligned RenderNode.
        gridNode.setPosition(0, 0, shuffleGridPx, shuffleGridPx)
        gridNode.setClipToBounds(true)
        val gridCanvas = gridNode.beginRecording()
        try {
            gridCanvas.drawColor(backdropArgb)
            drawPaint.alpha = 255
            drawShuffledGridTiles(
                canvas = gridCanvas,
                metrics = gridMetrics480,
                frame = shuffleFrame,
                resolveTile = resolveTile,
                basePaint = drawPaint,
                blendPaint = blendPaint,
                dstRect = scratchRect,
            )
        } finally {
            gridNode.endRecording()
        }

        // Pass 2: Apply 13-tap directional motion blur strictly along the active lane axis,
        // isolated in a compositing layer before rotation so Skia never nests RenderEffects.
        val maxBlurPx = shuffleGridPx * HeaderGridShuffleSpec.MaxMotionBlurFraction
        val b0 = shuffleFrame.laneBlurFraction[0] * maxBlurPx
        val b1 = shuffleFrame.laneBlurFraction[1] * maxBlurPx
        val b2 = shuffleFrame.laneBlurFraction[2] * maxBlurPx
        val hasMotionBlur = b0 >= 0.35f || b1 >= 0.35f || b2 >= 0.35f
        val rotatedInputNode: RenderNode
        if (hasMotionBlur) {
            shuffleMotionShader.setFloatUniform("uAxis", if (shuffleFrame.axis == HeaderShuffleAxis.ROWS) 1f else 0f)
            shuffleMotionShader.setFloatUniform("uLaneBlur", b0, b1, b2)
            blurNode.setPosition(0, 0, shuffleGridPx, shuffleGridPx)
            blurNode.setClipToBounds(true)
            blurNode.setRenderEffect(
                AndroidRenderEffect.createRuntimeShaderEffect(shuffleMotionShader, "contents"),
            )
            val blurGridCanvas = blurNode.beginRecording()
            try {
                blurGridCanvas.drawRenderNode(gridNode)
            } finally {
                blurNode.endRecording()
            }
            blurCachedNode.setPosition(0, 0, shuffleGridPx, shuffleGridPx)
            blurCachedNode.setClipToBounds(true)
            blurCachedNode.setUseCompositingLayer(true, drawPaint)
            val cachedBlurCanvas = blurCachedNode.beginRecording()
            try {
                cachedBlurCanvas.drawRenderNode(blurNode)
            } finally {
                blurCachedNode.endRecording()
            }
            rotatedInputNode = blurCachedNode
        } else {
            blurNode.setRenderEffect(null)
            rotatedInputNode = gridNode
        }

        // Pass 3: Rotate into the exact same header framing as static rest frames, then apply the
        // identical separable variable vertical blur + alpha dissolve.
        sourceNode.setPosition(0, 0, smallW, smallH)
        sourceNode.setClipToBounds(true)
        val srcCanvas = sourceNode.beginRecording()
        try {
            srcCanvas.drawColor(backdropArgb)
            val diag = maxOf(smallW, smallH) * 1.44f
            val cx = smallW * 0.5f
            val cy = smallH * 0.40f
            srcCanvas.save()
            srcCanvas.rotate(rotationDegrees, cx, cy)
            val dstLeft = cx - diag * 0.5f
            val dstTop = cy - diag * 0.5f
            srcCanvas.translate(dstLeft, dstTop)
            val toDstScale = diag / shuffleGridPx.toFloat()
            srcCanvas.scale(toDstScale, toDstScale)
            srcCanvas.drawRenderNode(rotatedInputNode)
            srcCanvas.restore()
        } finally {
            sourceNode.endRecording()
        }

        val p = scrollProgress.coerceIn(0f, 1f)
        // The lane motion changes the input every frame, but not the vertical blur kernel.
        if (p != shuffleBlurProgress || smallW != shuffleBlurWidth || smallH != shuffleBlurHeight) {
            val minSigma = 0.4f + (5.4f - 0.4f) * p
            val maxSigma = 14.5f + (22.0f - 14.5f) * p
            val wFloat = smallW.toFloat()
            val hFloat = smallH.toFloat()
            shuffleVarShaderH.setFloatUniform("uSize", wFloat, hFloat)
            shuffleVarShaderH.setFloatUniform("uMinSigma", minSigma)
            shuffleVarShaderH.setFloatUniform("uMaxSigma", maxSigma)
            shuffleVarShaderV.setFloatUniform("uSize", wFloat, hFloat)
            shuffleVarShaderV.setFloatUniform("uMinSigma", minSigma)
            shuffleVarShaderV.setFloatUniform("uMaxSigma", maxSigma)
            val varChain =
                AndroidRenderEffect.createChainEffect(
                    AndroidRenderEffect.createRuntimeShaderEffect(shuffleVarShaderV, "contents"),
                    AndroidRenderEffect.createRuntimeShaderEffect(shuffleVarShaderH, "contents"),
                )
            varBlurNode.setPosition(0, 0, smallW, smallH)
            varBlurNode.setClipToBounds(true)
            varBlurNode.setRenderEffect(varChain)
            shuffleBlurWidth = smallW
            shuffleBlurHeight = smallH
            shuffleBlurProgress = p
        }
        val varCanvas = varBlurNode.beginRecording()
        try {
            varCanvas.drawRenderNode(sourceNode)
        } finally {
            varBlurNode.endRecording()
        }

        shuffleNodesLive = true
        varBlurNode.alpha = a
        val saved = targetCanvas.save()
        targetCanvas.scale(widthPx.toFloat() / smallW.toFloat(), heightPx.toFloat() / smallH.toFloat())
        targetCanvas.drawRenderNode(varBlurNode)
        targetCanvas.restoreToCount(saved)
    }

    private fun drawSlot(
        targetCanvas: Canvas,
        slot: BakedHeaderSlot,
        restAlpha: Float,
        scrolledAlpha: Float,
    ) {
        if (restAlpha > 0.002f && slot.restCachedNode.hasDisplayList()) {
            slot.restCachedNode.alpha = restAlpha
            targetCanvas.drawRenderNode(slot.restCachedNode)
        }
        if (scrolledAlpha > 0.002f && slot.scrolledCachedNode.hasDisplayList()) {
            slot.scrolledCachedNode.alpha = scrolledAlpha
            targetCanvas.drawRenderNode(slot.scrolledCachedNode)
        }
    }

    private fun drawSoftwareFallback(
        targetCanvas: Canvas,
        widthPx: Int,
        heightPx: Int,
        fallbackBitmap: Bitmap,
        rotationDegrees: Float,
        layerAlpha: Float,
    ) {
        if (fallbackBitmap.isRecycled) return
        val diag = maxOf(widthPx, heightPx) * 1.48f
        val cx = widthPx * 0.5f
        val cy = heightPx * 0.44f
        val saved = targetCanvas.save()
        drawPaint.alpha = (layerAlpha * 255f).roundToInt().coerceIn(0, 255)
        try {
            targetCanvas.rotate(rotationDegrees, cx, cy)
            targetCanvas.drawBitmap(
                fallbackBitmap,
                null,
                RectF(cx - diag * 0.5f, cy - diag * 0.5f, cx + diag * 0.5f, cy + diag * 0.5f),
                drawPaint,
            )
        } finally {
            drawPaint.alpha = 255
            targetCanvas.restoreToCount(saved)
        }
    }

    private fun rebuildSlot(
        slot: BakedHeaderSlot,
        smallW: Int,
        smallH: Int,
        sharpBitmap: Bitmap,
        rotationDegrees: Float,
        backdropArgb: Int,
    ) {
        drawPaint.alpha = 255
        sourceNode.setPosition(0, 0, smallW, smallH)
        sourceNode.setClipToBounds(true)
        val srcCanvas = sourceNode.beginRecording()
        try {
            srcCanvas.drawColor(backdropArgb)
            val diag = maxOf(smallW, smallH) * 1.44f
            val cx = smallW * 0.5f
            val cy = smallH * 0.40f
            srcCanvas.save()
            srcCanvas.rotate(rotationDegrees, cx, cy)
            val dst = RectF(cx - diag * 0.5f, cy - diag * 0.5f, cx + diag * 0.5f, cy + diag * 0.5f)
            srcCanvas.drawBitmap(sharpBitmap, null, dst, drawPaint)
            srcCanvas.restore()
        } finally {
            sourceNode.endRecording()
        }

        bakeBlurNode(slot.restBlurNode, slot.restCachedNode, restShaderH, restShaderV, smallW, smallH, 0.4f, 14.5f)
        bakeBlurNode(slot.scrolledBlurNode, slot.scrolledCachedNode, scrolledShaderH, scrolledShaderV, smallW, smallH, 5.4f, 22.0f)

        slot.bitmapRef = sharpBitmap
        slot.width = smallW
        slot.height = smallH
        slot.rotation = rotationDegrees
        slot.bgArgb = backdropArgb
        slot.valid = true
    }

    private fun bakeBlurNode(
        blurNode: RenderNode,
        cachedNode: RenderNode,
        shaderH: RuntimeShader,
        shaderV: RuntimeShader,
        smallW: Int,
        smallH: Int,
        minSigma: Float,
        maxSigma: Float,
    ) {
        val wFloat = smallW.toFloat()
        val hFloat = smallH.toFloat()
        shaderH.setFloatUniform("uSize", wFloat, hFloat)
        shaderH.setFloatUniform("uMinSigma", minSigma)
        shaderH.setFloatUniform("uMaxSigma", maxSigma)
        shaderV.setFloatUniform("uSize", wFloat, hFloat)
        shaderV.setFloatUniform("uMinSigma", minSigma)
        shaderV.setFloatUniform("uMaxSigma", maxSigma)

        val chain = AndroidRenderEffect.createChainEffect(
            AndroidRenderEffect.createRuntimeShaderEffect(shaderV, "contents"),
            AndroidRenderEffect.createRuntimeShaderEffect(shaderH, "contents"),
        )
        blurNode.setPosition(0, 0, smallW, smallH)
        blurNode.setClipToBounds(true)
        blurNode.setRenderEffect(chain)
        val blurCanvas = blurNode.beginRecording()
        try {
            blurCanvas.drawRenderNode(sourceNode)
        } finally {
            blurNode.endRecording()
        }

        cachedNode.setPosition(0, 0, smallW, smallH)
        cachedNode.setClipToBounds(true)
        cachedNode.setUseCompositingLayer(true, drawPaint)
        val cacheCanvas = cachedNode.beginRecording()
        try {
            cacheCanvas.drawRenderNode(blurNode)
        } finally {
            cachedNode.endRecording()
        }
    }

    private fun discardShuffleNodes() {
        shuffleNodesLive = false
        shuffleBlurProgress = Float.NaN
        shuffleBlurNode?.setRenderEffect(null)
        shuffleVarBlurNode?.setRenderEffect(null)
        shuffleGridNode?.discardDisplayList()
        shuffleBlurNode?.discardDisplayList()
        shuffleBlurCachedNode?.discardDisplayList()
        shuffleVarBlurNode?.discardDisplayList()
    }

    override fun discard() {
        sourceNode.discardDisplayList()
        activeSlot.discard()
        previousSlot?.discard()
        discardShuffleNodes()
    }
}

private const val HEADER_SHUFFLE_MOTION_BLUR_AGSL = """
uniform shader contents;
uniform float2 uSize;
uniform float uAxis;
uniform float3 uLaneBlur;

half4 main(float2 coord) {
    float isRows = step(0.5, uAxis);
    float perpNorm = mix(coord.x / max(uSize.x, 1.0), coord.y / max(uSize.y, 1.0), isRows);
    float blurPx = mix(uLaneBlur.x, mix(uLaneBlur.y, uLaneBlur.z, step(0.666667, perpNorm)), step(0.333333, perpNorm));
    if (blurPx < 0.35) {
        return contents.eval(coord);
    }
    float2 dir = mix(float2(0.0, 1.0), float2(1.0, 0.0), isRows);
    float2 maxCoord = max(uSize - float2(1.0), float2(0.0));
    float stepPx = blurPx / 6.0;

    half4 acc = contents.eval(coord) * 0.130;
    acc += contents.eval(clamp(coord - dir * (stepPx * 1.0), float2(0.0), maxCoord)) * 0.122;
    acc += contents.eval(clamp(coord + dir * (stepPx * 1.0), float2(0.0), maxCoord)) * 0.122;
    acc += contents.eval(clamp(coord - dir * (stepPx * 2.0), float2(0.0), maxCoord)) * 0.106;
    acc += contents.eval(clamp(coord + dir * (stepPx * 2.0), float2(0.0), maxCoord)) * 0.106;
    acc += contents.eval(clamp(coord - dir * (stepPx * 3.0), float2(0.0), maxCoord)) * 0.084;
    acc += contents.eval(clamp(coord + dir * (stepPx * 3.0), float2(0.0), maxCoord)) * 0.084;
    acc += contents.eval(clamp(coord - dir * (stepPx * 4.0), float2(0.0), maxCoord)) * 0.060;
    acc += contents.eval(clamp(coord + dir * (stepPx * 4.0), float2(0.0), maxCoord)) * 0.060;
    acc += contents.eval(clamp(coord - dir * (stepPx * 5.0), float2(0.0), maxCoord)) * 0.038;
    acc += contents.eval(clamp(coord + dir * (stepPx * 5.0), float2(0.0), maxCoord)) * 0.038;
    acc += contents.eval(clamp(coord - dir * (stepPx * 6.0), float2(0.0), maxCoord)) * 0.025;
    acc += contents.eval(clamp(coord + dir * (stepPx * 6.0), float2(0.0), maxCoord)) * 0.025;
    return acc;
}
"""

private const val HEADER_VAR_BLUR_H_AGSL = """
uniform shader contents;
uniform float2 uSize;
uniform float uMinSigma;
uniform float uMaxSigma;

half4 main(float2 coord) {
    float yNorm = clamp(coord.y / max(uSize.y, 1.0), 0.0, 1.0);
    float curve = smoothstep(0.24, 0.78, yNorm);
    float sigma = mix(uMinSigma, uMaxSigma, curve * curve);
    float stepPx = sigma * 0.48;
    half4 acc = contents.eval(coord) * 0.227027;
    float maxX = uSize.x - 1.0;
    acc += contents.eval(float2(clamp(coord.x - stepPx * 1.0, 0.0, maxX), coord.y)) * 0.1945946;
    acc += contents.eval(float2(clamp(coord.x + stepPx * 1.0, 0.0, maxX), coord.y)) * 0.1945946;
    acc += contents.eval(float2(clamp(coord.x - stepPx * 2.0, 0.0, maxX), coord.y)) * 0.1216216;
    acc += contents.eval(float2(clamp(coord.x + stepPx * 2.0, 0.0, maxX), coord.y)) * 0.1216216;
    acc += contents.eval(float2(clamp(coord.x - stepPx * 3.0, 0.0, maxX), coord.y)) * 0.054054;
    acc += contents.eval(float2(clamp(coord.x + stepPx * 3.0, 0.0, maxX), coord.y)) * 0.054054;
    acc += contents.eval(float2(clamp(coord.x - stepPx * 4.0, 0.0, maxX), coord.y)) * 0.016216;
    acc += contents.eval(float2(clamp(coord.x + stepPx * 4.0, 0.0, maxX), coord.y)) * 0.016216;
    return acc;
}
"""

private const val HEADER_VAR_BLUR_V_AGSL = """
uniform shader contents;
uniform float2 uSize;
uniform float uMinSigma;
uniform float uMaxSigma;

half4 main(float2 coord) {
    float yNorm = clamp(coord.y / max(uSize.y, 1.0), 0.0, 1.0);
    float curve = smoothstep(0.24, 0.78, yNorm);
    float sigma = mix(uMinSigma, uMaxSigma, curve * curve);
    float stepPx = sigma * 0.48;
    half4 acc = contents.eval(coord) * 0.227027;
    float maxY = uSize.y - 1.0;
    acc += contents.eval(float2(coord.x, clamp(coord.y - stepPx * 1.0, 0.0, maxY))) * 0.1945946;
    acc += contents.eval(float2(coord.x, clamp(coord.y + stepPx * 1.0, 0.0, maxY))) * 0.1945946;
    acc += contents.eval(float2(coord.x, clamp(coord.y - stepPx * 2.0, 0.0, maxY))) * 0.1216216;
    acc += contents.eval(float2(coord.x, clamp(coord.y + stepPx * 2.0, 0.0, maxY))) * 0.1216216;
    acc += contents.eval(float2(coord.x, clamp(coord.y - stepPx * 3.0, 0.0, maxY))) * 0.054054;
    acc += contents.eval(float2(coord.x, clamp(coord.y + stepPx * 3.0, 0.0, maxY))) * 0.054054;
    acc += contents.eval(float2(coord.x, clamp(coord.y - stepPx * 4.0, 0.0, maxY))) * 0.016216;
    acc += contents.eval(float2(coord.x, clamp(coord.y + stepPx * 4.0, 0.0, maxY))) * 0.016216;
    float fade = 1.0 - smoothstep(0.60, 0.98, yNorm);
    return acc * half(fade);
}
"""

private fun drawRoundedCoverTile(
    canvas: Canvas,
    source: Bitmap,
    dst: RectF,
    radius: Float,
    paint: Paint,
) {
    val saved = canvas.saveLayer(dst, null)
    val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    canvas.drawRoundRect(dst, radius, radius, maskPaint)
    paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
    val srcRect = centerCropRect(source.width, source.height)
    canvas.drawBitmap(source, srcRect, dst, paint)
    paint.xfermode = null
    canvas.restoreToCount(saved)
}

private fun centerCropRect(w: Int, h: Int): Rect {
    val side = minOf(w, h)
    val x = (w - side) / 2
    val y = (h - side) / 2
    return Rect(x, y, x + side, y + side)
}

/**
 * Smoothly blends [topBmp] into [bottomBmp] from y=14% to y=78% (blur peak behind Play button)
 * and bakes a smooth vertical alpha dissolve into the output ARGB bitmap.
 */
private fun bakeVerticalAlphaDissolve(
    topBmp: Bitmap,
    bottomBmp: Bitmap,
    strong: Boolean,
): Bitmap {
    val w = topBmp.width
    val h = topBmp.height
    val outPixels = IntArray(w * h)
    topBmp.getPixels(outPixels, 0, w, 0, 0, w, h)
    val botPixels =
        if (topBmp === bottomBmp) outPixels
        else IntArray(w * h).also { bottomBmp.getPixels(it, 0, w, 0, 0, w, h) }

    val startY = (h * 0.14f).toInt()
    val endY = (h * 0.78f).toInt().coerceAtLeast(startY + 1)
    val span = (endY - startY).toFloat()

    for (y in 0 until h) {
        val t = ((y - startY) / span).coerceIn(0f, 1f)
        val inv = 1f - t
        val yf = y.toFloat() / (h - 1).coerceAtLeast(1)
        val edgeFade =
            if (strong) {
                (1f - ((yf - 0.35f) / 0.60f).coerceIn(0f, 1f)).let { it * it }
            } else {
                when {
                    yf <= 0.32f -> 1f
                    yf <= 0.56f -> 1f - 0.32f * ((yf - 0.32f) / 0.24f)
                    yf <= 0.76f -> 0.68f - 0.46f * ((yf - 0.56f) / 0.20f)
                    yf <= 0.90f -> 0.22f - 0.19f * ((yf - 0.76f) / 0.14f)
                    else -> 0.03f * (1f - ((yf - 0.90f) / 0.10f)).coerceIn(0f, 1f)
                }
            }
        val aByte = (edgeFade * 255f).toInt().coerceIn(0, 255)
        val rowOffset = y * w
        for (x in 0 until w) {
            val i = rowOffset + x
            val c1 = outPixels[i]
            val c2 = botPixels[i]
            val r = (((c1 shr 16) and 0xFF) * inv + ((c2 shr 16) and 0xFF) * t).toInt()
            val g = (((c1 shr 8) and 0xFF) * inv + ((c2 shr 8) and 0xFF) * t).toInt()
            val b = ((c1 and 0xFF) * inv + (c2 and 0xFF) * t).toInt()
            outPixels[i] = (aByte shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
    return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
        setPixels(outPixels, 0, w, 0, 0, w, h)
    }
}

/** Extracts a vibrant, high-chroma accent color from a cover bitmap (ignoring muddy grays). */
private fun extractVibrantAmbient(
    bitmap: Bitmap,
    fallback: Color,
): Color {
    val hsv = FloatArray(3)
    var bestScore = -1f
    var bestColor = fallback
    val stepX = (bitmap.width / 10).coerceAtLeast(1)
    val stepY = (bitmap.height / 10).coerceAtLeast(1)
    var y = 0
    while (y < bitmap.height) {
        var x = 0
        while (x < bitmap.width) {
            val p = bitmap.getPixel(x, y)
            android.graphics.Color.colorToHSV(p, hsv)
            val sat = hsv[1]
            val value = hsv[2]
            if (sat > 0.28f && value > 0.25f && value < 0.95f) {
                val score = sat * 1.4f + (1f - abs(value - 0.62f))
                if (score > bestScore) {
                    bestScore = score
                    hsv[1] = (sat * 1.05f).coerceIn(0.38f, 0.78f)
                    hsv[2] = value.coerceIn(0.42f, 0.66f)
                    bestColor = Color(android.graphics.Color.HSVToColor(hsv))
                }
            }
            x += stepX
        }
        y += stepY
    }
    return bestColor
}

/** Fast Mario Klingemann StackBlur on an ARGB_8888 mutable bitmap. */
internal fun applyStackBlur(
    bitmap: Bitmap,
    radius: Int,
) {
    if (radius < 1) return
    val w = bitmap.width
    val h = bitmap.height
    val pix = IntArray(w * h)
    bitmap.getPixels(pix, 0, w, 0, 0, w, h)

    val wm = w - 1
    val hm = h - 1
    val wh = w * h
    val div = radius + radius + 1

    val r = IntArray(wh)
    val g = IntArray(wh)
    val b = IntArray(wh)
    val vmin = IntArray(maxOf(w, h))

    var divsum = (div + 1) shr 1
    divsum *= divsum
    val dv = IntArray(256 * divsum) { it / divsum }

    var yw = 0
    var yi = 0
    val stack = Array(div) { IntArray(3) }
    val r1 = radius + 1

    for (y in 0 until h) {
        var rinsum = 0
        var ginsum = 0
        var binsum = 0
        var routsum = 0
        var goutsum = 0
        var boutsum = 0
        var rsum = 0
        var gsum = 0
        var bsum = 0

        for (i in -radius..radius) {
            val p = pix[yi + minOf(wm, maxOf(i, 0))]
            val sir = stack[i + radius]
            sir[0] = (p and 0xff0000) shr 16
            sir[1] = (p and 0x00ff00) shr 8
            sir[2] = p and 0x0000ff
            val rbs = r1 - abs(i)
            rsum += sir[0] * rbs
            gsum += sir[1] * rbs
            bsum += sir[2] * rbs
            if (i > 0) {
                rinsum += sir[0]
                ginsum += sir[1]
                binsum += sir[2]
            } else {
                routsum += sir[0]
                goutsum += sir[1]
                boutsum += sir[2]
            }
        }
        var stackpointer = radius
        for (x in 0 until w) {
            r[yi] = dv[rsum]
            g[yi] = dv[gsum]
            b[yi] = dv[bsum]
            rsum -= routsum
            gsum -= goutsum
            bsum -= boutsum
            val stackstart = stackpointer - radius + div
            val sir = stack[stackstart % div]
            routsum -= sir[0]
            goutsum -= sir[1]
            boutsum -= sir[2]
            if (y == 0) vmin[x] = minOf(x + radius + 1, wm)
            val p = pix[yw + vmin[x]]
            sir[0] = (p and 0xff0000) shr 16
            sir[1] = (p and 0x00ff00) shr 8
            sir[2] = p and 0x0000ff
            rinsum += sir[0]
            ginsum += sir[1]
            binsum += sir[2]
            rsum += rinsum
            gsum += ginsum
            bsum += binsum
            stackpointer = (stackpointer + 1) % div
            val sirNext = stack[stackpointer % div]
            routsum += sirNext[0]
            goutsum += sirNext[1]
            boutsum += sirNext[2]
            rinsum -= sirNext[0]
            ginsum -= sirNext[1]
            binsum -= sirNext[2]
            yi++
        }
        yw += w
    }

    for (x in 0 until w) {
        var rinsum = 0
        var ginsum = 0
        var binsum = 0
        var routsum = 0
        var goutsum = 0
        var boutsum = 0
        var rsum = 0
        var gsum = 0
        var bsum = 0
        var yp = -radius * w
        for (i in -radius..radius) {
            yi = maxOf(0, yp) + x
            val sir = stack[i + radius]
            sir[0] = r[yi]
            sir[1] = g[yi]
            sir[2] = b[yi]
            val rbs = r1 - abs(i)
            rsum += r[yi] * rbs
            gsum += g[yi] * rbs
            bsum += b[yi] * rbs
            if (i > 0) {
                rinsum += sir[0]
                ginsum += sir[1]
                binsum += sir[2]
            } else {
                routsum += sir[0]
                goutsum += sir[1]
                boutsum += sir[2]
            }
            if (i < hm) yp += w
        }
        yi = x
        var stackpointer = radius
        for (y in 0 until h) {
            pix[yi] = (0xff000000.toInt() and pix[yi]) or (dv[rsum] shl 16) or (dv[gsum] shl 8) or dv[bsum]
            rsum -= routsum
            gsum -= goutsum
            bsum -= boutsum
            val stackstart = stackpointer - radius + div
            val sir = stack[stackstart % div]
            routsum -= sir[0]
            goutsum -= sir[1]
            boutsum -= sir[2]
            if (x == 0) vmin[y] = minOf(y + r1, hm) * w
            val p = x + vmin[y]
            sir[0] = r[p]
            sir[1] = g[p]
            sir[2] = b[p]
            rinsum += sir[0]
            ginsum += sir[1]
            binsum += sir[2]
            rsum += rinsum
            gsum += ginsum
            bsum += binsum
            stackpointer = (stackpointer + 1) % div
            val sirNext = stack[stackpointer]
            routsum += sirNext[0]
            goutsum += sirNext[1]
            boutsum += sirNext[2]
            rinsum -= sirNext[0]
            ginsum -= sirNext[1]
            binsum -= sirNext[2]
            yi += w
        }
    }
    bitmap.setPixels(pix, 0, w, 0, 0, w, h)
}

/**
 * Pre-bakes the 4 ultra-soft Noir ambient radial glows into a single tiny 72×156 texture
 * (preserved for legacy tablet layout).
 */
private fun bakeAmbientGlowTexture(
    leftGlow: Color,
    rightGlow: Color,
    lowerGlow: Color,
): ImageBitmap {
    val w = 72
    val h = 156
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)

    fun drawGlow(
        color: Color,
        alpha: Float,
        cx: Float,
        cy: Float,
        radius: Float,
    ) {
        val c = color.copy(alpha = alpha).toArgb()
        paint.shader =
            android.graphics.RadialGradient(
                cx,
                cy,
                radius.coerceAtLeast(1f),
                c,
                0x00000000,
                android.graphics.Shader.TileMode.CLAMP,
            )
        canvas.drawCircle(cx, cy, radius, paint)
    }

    drawGlow(leftGlow, 0.13f, w * 0.02f, h * 0.20f, w * 0.72f)
    drawGlow(rightGlow, 0.11f, w * 0.98f, h * 0.36f, w * 0.68f)
    drawGlow(lowerGlow, 0.08f, 0f, h * 0.70f, w * 0.62f)
    drawGlow(leftGlow, 0.07f, w.toFloat(), h * 0.85f, w * 0.58f)
    return bmp.asImageBitmap()
}
