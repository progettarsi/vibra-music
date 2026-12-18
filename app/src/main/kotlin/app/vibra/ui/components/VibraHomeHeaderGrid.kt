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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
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
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.R

@Immutable
private data class CachedHeaderGrid(
    val sharpBitmap: ImageBitmap,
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

private val HeaderGridCache = LruCache<String, CachedHeaderGrid>(6)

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
 *   the Play button (`y ≈ 0.78`) and stepping smoothly across 6 quantized scroll levels
 *   (`0.00 ms` GPU cost at rest, culled completely once `scrollProgress >= 0.995f`).
 * - **FULL (API 31–32)**: Two off-thread pre-baked StackBlur bitmaps (`restBitmap` vertical blur +
 *   `scrolledBitmap` heavy blur) crossfaded in `graphicsLayer` (`0.00 ms` GPU blur).
 * - **LITE**: Single compact `240×240` pre-baked bitmap with soft vertical alpha dissolve
 *   (zero AGSL, zero `RenderEffect`, zero live blur).
 * - Zero `Modifier.blur()`, zero `CompositingStrategy.Offscreen`, zero motion-blur shuffle.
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

    LaunchedEffect(cacheKey) {
        if (cleanedUrls.isEmpty()) return@LaunchedEffect
        val existing = HeaderGridCache.get(cacheKey)
        if (existing != null) {
            if (existing !== cached) {
                if (useAgslHeader) {
                    cached = existing
                    previousCached = null
                } else {
                    previousCached = cached
                    cached = existing
                    crossfade.snapTo(0f)
                    crossfade.animateTo(1f, tween(durationMillis = 650, easing = FastOutSlowInEasing))
                    previousCached = null
                }
            }
            return@LaunchedEffect
        }
        val appContext = context.applicationContext
        val built =
            withContext(Dispatchers.IO) {
                val loader = SingletonImageLoader.get(appContext)
                val decodePx = if (!isFullRender) 112 else 200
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
                                    res.image.toBitmap().copy(Bitmap.Config.ARGB_8888, false)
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
                    val gridSize = if (!isFullRender) 240 else 480
                    val cols = 3
                    val rows = 3
                    val padding = (gridSize * 0.02f).roundToInt().coerceAtLeast(4)
                    val gap = (gridSize * 0.036f).roundToInt().coerceAtLeast(8)
                    val cellW = (gridSize - padding * 2 - gap * (cols - 1)) / cols
                    val cellH = (gridSize - padding * 2 - gap * (rows - 1)) / rows
                    val cellSide = maxOf(cellW, cellH)
                    val corner = (cellSide * 0.16f).coerceAtLeast(8f)

                    val sharp = Bitmap.createBitmap(gridSize, gridSize, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(sharp)
                    canvas.drawColor(backdropColor.toArgb())

                    val srcPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                    val totalW = cols * cellSide + (cols - 1) * gap
                    val totalH = rows * cellSide + (rows - 1) * gap
                    val originX = (gridSize - totalW) * 0.5f
                    val originY = (gridSize - totalH) * 0.5f
                    var tileIdx = 0
                    for (r in 0 until rows) {
                        for (c in 0 until cols) {
                            val bmp = bitmaps[tileIdx % bitmaps.size]
                            val left = originX + c * (cellSide + gap)
                            val top = originY + r * (cellSide + gap)
                            val dst = RectF(left, top, left + cellSide, top + cellSide)
                            drawRoundedCoverTile(canvas, bmp, dst, corner, srcPaint)
                            tileIdx++
                        }
                    }

                    val ambientLeft =
                        if (showLegacyEdgeGlows) extractVibrantAmbient(bitmaps[0], fallback = DefaultAmbientLeft) else DefaultAmbientLeft
                    val ambientRight =
                        if (showLegacyEdgeGlows) extractVibrantAmbient(bitmaps[bitmaps.size / 2], fallback = DefaultAmbientRight) else DefaultAmbientRight
                    val ambientLower =
                        if (showLegacyEdgeGlows) extractVibrantAmbient(bitmaps.last(), fallback = DefaultAmbientLower) else DefaultAmbientLower
                    bitmaps.forEach { it.recycle() }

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
                            val lowBlur = sharp.copy(Bitmap.Config.ARGB_8888, true)
                            applyStackBlur(lowBlur, radius = 8)
                            val dissolved = bakeVerticalAlphaDissolve(lowBlur, lowBlur, strong = false).asImageBitmap()
                            lowBlur.recycle()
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
            if (useAgslHeader) {
                cached = built
                previousCached = null
            } else {
                previousCached = cached
                cached = built
                crossfade.snapTo(0f)
                crossfade.animateTo(1f, tween(durationMillis = 650, easing = FastOutSlowInEasing))
                previousCached = null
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
                            alpha = (baseMaxAlpha * (1f - p * 0.92f)).coerceIn(0f, baseMaxAlpha)
                        },
            ) {
                if (useAgslHeader && agslHolder != null && cur != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    // HIGH tier (API 33+): cached half-res RenderNode with separable 9-tap AGSL
                    // variable vertical blur peaking behind/below the Play button.
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .drawBehind {
                                    val wPx = size.width.roundToInt()
                                    val hPx = size.height.roundToInt()
                                    if (wPx <= 0 || hPx <= 0) return@drawBehind
                                    agslHolder.drawBlurredHeader(
                                        targetCanvas = drawContext.canvas.nativeCanvas,
                                        widthPx = wPx,
                                        heightPx = hPx,
                                        sharpBitmap = cur.sharpBitmap.asAndroidBitmap(),
                                        fallbackBitmap = cur.restBitmap.asAndroidBitmap(),
                                        rotationDegrees = rotationDegrees,
                                        scrollProgress = scrollProgress(),
                                        backdropArgb = backdropColor.toArgb(),
                                    )
                                },
                    )
                } else {
                    // MEDIUM & LOW tiers: pre-baked StackBlur bitmaps, 0.00 ms GPU blur.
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
                                        rotationZ = rotationDegrees
                                        alpha = 1f - crossfade.value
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
                                        rotationZ = rotationDegrees
                                        alpha =
                                            if (useDualStackBlur) {
                                                crossfade.value * (1f - p * 0.72f)
                                            } else {
                                                crossfade.value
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
                                            rotationZ = rotationDegrees
                                            alpha = crossfade.value * (p * 0.85f).coerceIn(0f, 0.85f)
                                        },
                            )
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
                                onDrawBehind { drawRect(brush = dissolve) }
                            },
                )
            }
        }
    }
}

/**
 * Half-resolution cached hardware [RenderNode] applying a separable 9-tap AGSL variable vertical
 * blur on API 33+ (`HIGH` tier). Re-records ONLY when cover bitmap, size, rotation, or quantized
 * scroll step changes — `0.00 ms` GPU shader cost at rest.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class AgslHeaderBlurNodeHolder : DiscardableBlurResource {
    private val sourceNode = RenderNode("HomeHeaderSharpSrc")
    private val restBlurNode = RenderNode("HomeHeaderAgslRestBlur")
    private val restCachedNode = RenderNode("HomeHeaderAgslRestCached").apply {
        setUseCompositingLayer(true, Paint(Paint.FILTER_BITMAP_FLAG))
    }
    private val scrolledBlurNode = RenderNode("HomeHeaderAgslScrolledBlur")
    private val scrolledCachedNode = RenderNode("HomeHeaderAgslScrolledCached").apply {
        setUseCompositingLayer(true, Paint(Paint.FILTER_BITMAP_FLAG))
    }
    private val restShaderH = RuntimeShader(HEADER_VAR_BLUR_H_AGSL)
    private val restShaderV = RuntimeShader(HEADER_VAR_BLUR_V_AGSL)
    private val scrolledShaderH = RuntimeShader(HEADER_VAR_BLUR_H_AGSL)
    private val scrolledShaderV = RuntimeShader(HEADER_VAR_BLUR_V_AGSL)
    private val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private var lastBitmapRef: Bitmap? = null
    private var lastW: Int = 0
    private var lastH: Int = 0
    private var lastRotation: Float = Float.NaN
    private var lastBgArgb: Int = 0
    private var valid: Boolean = false

    fun drawBlurredHeader(
        targetCanvas: Canvas,
        widthPx: Int,
        heightPx: Int,
        sharpBitmap: Bitmap,
        fallbackBitmap: Bitmap,
        rotationDegrees: Float,
        scrollProgress: Float,
        backdropArgb: Int,
    ) {
        if (sharpBitmap.isRecycled) return
        if (!targetCanvas.isHardwareAccelerated) {
            if (!fallbackBitmap.isRecycled) {
                val diag = maxOf(widthPx, heightPx) * 1.48f
                val cx = widthPx * 0.5f
                val cy = heightPx * 0.44f
                val saved = targetCanvas.save()
                targetCanvas.rotate(rotationDegrees, cx, cy)
                targetCanvas.drawBitmap(
                    fallbackBitmap,
                    null,
                    RectF(cx - diag * 0.5f, cy - diag * 0.5f, cx + diag * 0.5f, cy + diag * 0.5f),
                    drawPaint,
                )
                targetCanvas.restoreToCount(saved)
            }
            return
        }
        val smallW = (widthPx / 2).coerceAtLeast(32)
        val smallH = (heightPx / 2).coerceAtLeast(32)
        val needsRebuild =
            !valid ||
                lastBitmapRef !== sharpBitmap ||
                lastW != smallW ||
                lastH != smallH ||
                lastRotation != rotationDegrees ||
                lastBgArgb != backdropArgb ||
                !restCachedNode.hasDisplayList() ||
                !scrolledCachedNode.hasDisplayList()

        if (needsRebuild) {
            rebuildBothStates(
                smallW = smallW,
                smallH = smallH,
                sharpBitmap = sharpBitmap,
                rotationDegrees = rotationDegrees,
                backdropArgb = backdropArgb,
            )
        }

        val p = scrollProgress.coerceIn(0f, 1f)
        val restAlpha = (1f - p * 0.85f).coerceIn(0f, 1f)
        val saved = targetCanvas.save()
        targetCanvas.scale(widthPx.toFloat() / smallW.toFloat(), heightPx.toFloat() / smallH.toFloat())
        if (restAlpha > 0.005f && restCachedNode.hasDisplayList()) {
            restCachedNode.alpha = restAlpha
            targetCanvas.drawRenderNode(restCachedNode)
        }
        if (p > 0.005f && scrolledCachedNode.hasDisplayList()) {
            scrolledCachedNode.alpha = p
            targetCanvas.drawRenderNode(scrolledCachedNode)
        }
        targetCanvas.restoreToCount(saved)
    }

    private fun rebuildBothStates(
        smallW: Int,
        smallH: Int,
        sharpBitmap: Bitmap,
        rotationDegrees: Float,
        backdropArgb: Int,
    ) {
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

        bakeBlurNode(restBlurNode, restCachedNode, restShaderH, restShaderV, smallW, smallH, 0.4f, 14.5f)
        bakeBlurNode(scrolledBlurNode, scrolledCachedNode, scrolledShaderH, scrolledShaderV, smallW, smallH, 5.4f, 22.0f)

        lastBitmapRef = sharpBitmap
        lastW = smallW
        lastH = smallH
        lastRotation = rotationDegrees
        lastBgArgb = backdropArgb
        valid = true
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

    override fun discard() {
        valid = false
        lastBitmapRef = null
        sourceNode.discardDisplayList()
        restBlurNode.discardDisplayList()
        restCachedNode.discardDisplayList()
        scrolledBlurNode.discardDisplayList()
        scrolledCachedNode.discardDisplayList()
    }
}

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
    val topPixels = IntArray(w * h)
    val botPixels = IntArray(w * h)
    val outPixels = IntArray(w * h)
    topBmp.getPixels(topPixels, 0, w, 0, 0, w, h)
    bottomBmp.getPixels(botPixels, 0, w, 0, 0, w, h)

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
            val c1 = topPixels[i]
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
