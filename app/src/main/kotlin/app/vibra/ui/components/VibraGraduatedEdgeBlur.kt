/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Dp
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure geometry & optical specification for one resolution band in the 2-band graduated edge blur.
 *
 * - Band 0 (`downscale = 2`): covers `u in [0.00, 0.56]` with entry feathering `u in [0.00, 0.14]`,
 *   opaque across `[0.14, 0.56]`.
 * - Band 1 (`downscale = 4`, reusing `VibraSharedBlurLayer`'s `k = 4` `DownscaledSourceSlot`):
 *   covers `u in [0.46, 1.00]` with smooth overlap fade-in `u in [0.46, 0.56]` over opaque Band 0,
 *   eliminating double-semi-transparent `SrcOver` seam darkening.
 */
internal data class GraduatedBlurBandSpec(
    val bandIndex: Int,
    val downscale: Int,
    val uStart: Float,
    val uEnd: Float,
    val fadeInStartU: Float,
    val fadeInEndU: Float,
    val drawStartPx: Int,
    val drawEndPx: Int,
    val captureStartPx: Int,
    val captureEndPx: Int,
    val maxSigmaFullPx: Float,
    val preSigmaScaledPx: Float,
    val uOffset: Float,
    val uSlope: Float,
)

/**
 * Computes residual Gaussian sigma after a hardware pre-blur pass: `sqrt(max(0, sigma^2 - pre^2))`.
 * Pure JVM-testable helper matching the exact formula used in the AGSL shaders.
 */
internal fun computeResidualSigma(
    targetSigmaPx: Float,
    preSigmaPx: Float,
): Float {
    val diff = targetSigmaPx * targetSigmaPx - preSigmaPx * preSigmaPx
    return if (diff <= 0f) 0f else sqrt(diff)
}

/**
 * Silky, zero-slope-entry monotonic blur curve `u in [0, 1] -> [0, 1]`:
 * - Zero derivative at `u = 0` so the transition from sharp content into blur is completely soft.
 * - Rises smoothly through the Dock/TopBar zone (`u = 0.5 -> 0.36`, `u = 0.75 -> 0.68`) and
 *   reaches its true optical peak (`1.0`) right at the extreme screen edges (`u = 1.0`).
 */
internal fun graduatedBlurCurve(u: Float): Float {
    val c = u.coerceIn(0f, 1f)
    return (c * c * (1.85f - 0.85f * c)).coerceIn(0f, 1f)
}

/**
 * Computes the 2-band (`1/2` + `1/4`) graduated blur plan for a [VibraEdgeFade] box of height
 * [edgeHeightPx] and target maximum blur radius [maxRadiusPx].
 *
 * Padding (`padPx`) is applied strictly on the **inner** feed-facing edge of each band; the
 * **outer** screen boundary (`y = 0` for Top, `y = edgeHeightPx` for Bottom) is clamped to the
 * real screen bounds so AGSL `clamp()` performs true `TileMode.CLAMP` on real edge pixels instead
 * of smearing an off-screen `#171717` border into the extreme top/bottom margins.
 */
internal fun computeGraduatedBandPlan(
    edge: EdgePosition,
    edgeHeightPx: Int,
    maxRadiusPx: Float,
): List<GraduatedBlurBandSpec> {
    if (edgeHeightPx <= 0 || maxRadiusPx <= 0.5f) return emptyList()
    val hF = edgeHeightPx.toFloat()

    fun makeBand(
        index: Int,
        downscale: Int,
        uStart: Float,
        uEnd: Float,
        fadeInStartU: Float,
        fadeInEndU: Float,
        preBlurFraction: Float,
    ): GraduatedBlurBandSpec {
        val drawStartPx: Int
        val drawEndPx: Int
        when (edge) {
            EdgePosition.Top -> {
                drawStartPx = floor(hF * (1f - uEnd)).toInt().coerceIn(0, edgeHeightPx)
                drawEndPx = ceil(hF * (1f - uStart)).toInt().coerceIn(drawStartPx + 1, edgeHeightPx)
            }
            EdgePosition.Bottom -> {
                drawStartPx = floor(hF * uStart).toInt().coerceIn(0, edgeHeightPx)
                drawEndPx = ceil(hF * uEnd).toInt().coerceIn(drawStartPx + 1, edgeHeightPx)
            }
        }
        val bandMaxSigmaFull = maxRadiusPx * graduatedBlurCurve(uEnd)
        val padPx = ceil(2.2f * bandMaxSigmaFull).toInt().coerceAtLeast(downscale * 2)
        // Clamp outer screen boundary to [0, edgeHeightPx] so real edge pixels are clamped (no dark
        // off-screen border bleed at extreme top/bottom), while preserving inner bleed into the feed.
        val captureStartPx: Int
        val captureEndPx: Int
        when (edge) {
            EdgePosition.Top -> {
                captureStartPx = (drawStartPx - padPx).coerceAtLeast(0)
                captureEndPx = drawEndPx + padPx
            }
            EdgePosition.Bottom -> {
                captureStartPx = drawStartPx - padPx
                captureEndPx = (drawEndPx + padPx).coerceAtMost(edgeHeightPx)
            }
        }
        val preSigmaScaled = (preBlurFraction * bandMaxSigmaFull / downscale.toFloat()).coerceAtLeast(0.5f)
        val uOffset: Float
        val uSlope: Float
        when (edge) {
            EdgePosition.Top -> {
                uOffset = 1f - (captureStartPx.toFloat() / hF)
                uSlope = -downscale.toFloat() / hF
            }
            EdgePosition.Bottom -> {
                uOffset = captureStartPx.toFloat() / hF
                uSlope = downscale.toFloat() / hF
            }
        }
        return GraduatedBlurBandSpec(
            bandIndex = index,
            downscale = downscale,
            uStart = uStart,
            uEnd = uEnd,
            fadeInStartU = fadeInStartU,
            fadeInEndU = fadeInEndU,
            drawStartPx = drawStartPx,
            drawEndPx = drawEndPx,
            captureStartPx = captureStartPx,
            captureEndPx = captureEndPx,
            maxSigmaFullPx = bandMaxSigmaFull,
            preSigmaScaledPx = preSigmaScaled,
            uOffset = uOffset,
            uSlope = uSlope,
        )
    }

    return listOf(
        // Band 0 (1/2 res): wide soft entry fade 0.00..0.22, solid to 0.44 (~29% maxRadius).
        makeBand(
            index = 0,
            downscale = 2,
            uStart = 0.00f,
            uEnd = 0.44f,
            fadeInStartU = 0.00f,
            fadeInEndU = 0.22f,
            preBlurFraction = 0.25f,
        ),
        // Band 1 (1/4 res, reuses shared k=4 DownscaledSourceSlot): fades 0.32..0.44 over opaque
        // Band 0, ramps smoothly to true 100% maxRadius peak at the extreme screen edge u = 1.0.
        makeBand(
            index = 1,
            downscale = 4,
            uStart = 0.32f,
            uEnd = 1.00f,
            fadeInStartU = 0.32f,
            fadeInEndU = 0.44f,
            preBlurFraction = 0.28f,
        ),
    )
}

/**
 * 2-band graduated optical blur for [VibraEdgeFade] on API 33+ in [VibraBlurTier.HIGH].
 *
 * Uses quadratic radius curve `sigma(u) = maxSigma * u^2`, a cached hardware Gaussian pre-blur via
 * [VibraNativeBlurCache] to prevent tap ghosting, and a cached separable 9-tap AGSL H+V shader
 * chain with explicit coordinate clamping and zero-seam band handoff.
 *
 * Reuses [layer]'s already-recorded `sourceNode` and `k = 4` downscaled texture, caches band
 * RenderNodes by `layer.generation` (`0.00 ms` in idle/frozen), and registers in
 * [VibraSharedBlurRegistry] for immediate release on `ON_STOP`.
 */
fun Modifier.vibraSharedGraduatedEdgeSample(
    layer: VibraSharedBlurLayer,
    edge: EdgePosition,
    maxBlurRadius: Dp,
    backgroundColor: Color,
): Modifier =
    composed {
        val coordsHolder = remember { GraduatedCoordsHolder() }
        val selfWindowPos = remember { mutableStateOf(Offset.Unspecified) }
        val holder = remember { GraduatedEdgeNodeHolder() }
        DisposableEffect(holder) {
            VibraSharedBlurRegistry.register(holder)
            onDispose {
                VibraSharedBlurRegistry.unregister(holder)
                holder.discard()
            }
        }
        this
            .onPlaced { coords ->
                coordsHolder.coordinates = coords
                val pos = if (coords.isAttached) coords.positionInWindow() else Offset.Unspecified
                if (selfWindowPos.value != pos) selfWindowPos.value = pos
            }
            .drawBehind {
                val sourceGen = layer.generation
                @Suppress("UNUSED_VARIABLE")
                val hostPosV = layer.hostPositionVersion
                @Suppress("UNUSED_VARIABLE")
                val selfPos = selfWindowPos.value

                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || !drawContext.canvas.nativeCanvas.isHardwareAccelerated) {
                    return@drawBehind
                }
                val host = layer.hostCoordinates
                val self = coordsHolder.coordinates
                if (host == null || self == null || !host.isAttached || !self.isAttached) {
                    return@drawBehind
                }
                val src = layer.sourceNode ?: return@drawBehind
                if (!renderNodeHasDisplayList(src)) return@drawBehind

                val w = size.width.roundToInt()
                val h = size.height.roundToInt()
                if (w <= 0 || h <= 0) return@drawBehind

                val maxRadiusPx = maxBlurRadius.toPx()
                val plan = computeGraduatedBandPlan(edge = edge, edgeHeightPx = h, maxRadiusPx = maxRadiusPx)
                if (plan.isEmpty()) return@drawBehind

                val rel = host.localPositionOf(self, Offset.Zero)
                val bgArgb = backgroundColor.toArgb()
                val downscaled4x = layer.getOrBakeDownscaledSourceTexture(downscale = 4, backgroundColor = backgroundColor)

                for (i in plan.indices) {
                    val band = plan[i]
                    val k = band.downscale
                    val captureH = (band.captureEndPx - band.captureStartPx).coerceAtLeast(1)
                    val smallW = ((w + k - 1) / k).coerceAtLeast(2)
                    val smallH = ((captureH + k - 1) / k).coerceAtLeast(2)
                    val bandNode =
                        holder.ensureAndRecordBand(
                            band = band,
                            edge = edge,
                            edgeHeightPx = h,
                            maxRadiusPx = maxRadiusPx,
                            smallW = smallW,
                            smallH = smallH,
                            sourceGen = sourceGen,
                            relX = rel.x,
                            relY = rel.y,
                            bgArgb = bgArgb,
                            fullSourceNode = src,
                            downscaled4x = downscaled4x,
                        ) ?: continue

                    if (renderNodeHasDisplayList(bandNode)) {
                        clipRect(
                            left = 0f,
                            top = band.drawStartPx.toFloat(),
                            right = w.toFloat(),
                            bottom = band.drawEndPx.toFloat(),
                        ) {
                            translate(left = 0f, top = band.captureStartPx.toFloat()) {
                                scale(scaleX = k.toFloat(), scaleY = k.toFloat(), pivot = Offset.Zero) {
                                    drawIntoCanvas { canvas ->
                                        drawNativeRenderNode(canvas.nativeCanvas, bandNode)
                                    }
                                }
                            }
                        }
                    }
                }
            }
    }

private class GraduatedCoordsHolder {
    var coordinates: LayoutCoordinates? = null
}

private class GraduatedBandSlot {
    // 2-node baking pattern (identical to SharedBlurSlot):
    // - innerEffectNode: holds the AGSL + pre-blur RenderEffect (NO compositing layer).
    // - cachedTextureNode: composited layer (NO RenderEffect) that bakes innerEffectNode ONCE
    //   at exact identity matrix [0..smallW, 0..smallH], guaranteeing fragCoord is NEVER skewed
    //   by parent scale(k, k), translate, AnimatedVisibility, or graphicsLayer alpha changes.
    var innerEffectNode: Any? = null
    var cachedTextureNode: Any? = null
    var cachedSmallW: Int = -1
    var cachedSmallH: Int = -1
    var cachedMaxRadiusQ: Int = -1
    var cachedEdge: EdgePosition? = null
    var cachedEdgeHeight: Int = -1
    var cachedCaptureStart: Int = Int.MIN_VALUE
    var lastRecordedGen: Long = -1L
    var lastRelX: Float = Float.NaN
    var lastRelY: Float = Float.NaN
    var lastBgArgb: Int = 0

    fun discard() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            innerEffectNode?.let { discardRenderNode(it) }
            cachedTextureNode?.let { discardRenderNode(it) }
        }
        innerEffectNode = null
        cachedTextureNode = null
        cachedSmallW = -1
        cachedSmallH = -1
        cachedMaxRadiusQ = -1
        cachedEdge = null
        cachedEdgeHeight = -1
        cachedCaptureStart = Int.MIN_VALUE
        lastRecordedGen = -1L
        lastRelX = Float.NaN
        lastRelY = Float.NaN
    }
}

private class GraduatedEdgeNodeHolder : DiscardableBlurResource {
    private val bandSlots = arrayOf(GraduatedBandSlot(), GraduatedBandSlot())

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun ensureAndRecordBand(
        band: GraduatedBlurBandSpec,
        edge: EdgePosition,
        edgeHeightPx: Int,
        maxRadiusPx: Float,
        smallW: Int,
        smallH: Int,
        sourceGen: Long,
        relX: Float,
        relY: Float,
        bgArgb: Int,
        fullSourceNode: Any,
        downscaled4x: DownscaledSourceTexture?,
    ): Any? {
        val slot = bandSlots.getOrNull(band.bandIndex) ?: return null
        val inner =
            (slot.innerEffectNode as? RenderNode ?: RenderNode("VibraGradEdgeInnerB${band.bandIndex}")).apply {
                setPosition(0, 0, smallW, smallH)
                setClipToBounds(true)
            }
        slot.innerEffectNode = inner
        val cached = ensureCompositedRenderNode(slot.cachedTextureNode, "VibraGradEdgeTexB${band.bandIndex}", smallW, smallH, BilinearLayerPaint)
        slot.cachedTextureNode = cached

        val maxRadiusQ = (maxRadiusPx * 2f).roundToInt()
        val effectDirty =
            slot.cachedSmallW != smallW ||
                slot.cachedSmallH != smallH ||
                slot.cachedMaxRadiusQ != maxRadiusQ ||
                slot.cachedEdge != edge ||
                slot.cachedEdgeHeight != edgeHeightPx ||
                slot.cachedCaptureStart != band.captureStartPx

        if (effectDirty) {
            val effect =
                buildGraduatedBandEffect(
                    band = band,
                    maxRadiusPx = maxRadiusPx,
                    smallW = smallW,
                    smallH = smallH,
                )
            inner.setRenderEffect(effect)
            slot.cachedSmallW = smallW
            slot.cachedSmallH = smallH
            slot.cachedMaxRadiusQ = maxRadiusQ
            slot.cachedEdge = edge
            slot.cachedEdgeHeight = edgeHeightPx
            slot.cachedCaptureStart = band.captureStartPx
            slot.lastRecordedGen = -1L
        }

        val needsRecord =
            slot.lastRecordedGen != sourceGen ||
                slot.lastRelX != relX ||
                slot.lastRelY != relY ||
                slot.lastBgArgb != bgArgb ||
                !renderNodeHasDisplayList(inner) ||
                !renderNodeHasDisplayList(cached)

        if (needsRecord) {
            val nc = inner.beginRecording()
            try {
                if ((bgArgb ushr 24) != 0) {
                    nc.drawColor(bgArgb)
                }
                nc.save()
                if (band.downscale == 4 && downscaled4x != null && renderNodeHasDisplayList(downscaled4x.sourceNode)) {
                    // Reuse VibraSharedBlurLayer's k=4 downscaled texture (0 extra sourceNode replay!).
                    val inv = 0.25f
                    nc.translate(-relX * inv, -(relY + band.captureStartPx - downscaled4x.regionTopPx) * inv)
                    drawNativeRenderNode(nc, downscaled4x.sourceNode)
                } else {
                    val inv = 1f / band.downscale.toFloat()
                    nc.scale(inv, inv)
                    nc.translate(-relX, -(relY + band.captureStartPx))
                    drawNativeRenderNode(nc, fullSourceNode)
                }
                nc.restore()
            } finally {
                inner.endRecording()
            }

            // Bake inner's AGSL RenderEffect into cachedTextureNode at identity 1:1 coordinates.
            val cc = beginRenderNodeRecording(cached)
            try {
                cc.drawRenderNode(inner)
            } finally {
                endRenderNodeRecording(cached)
            }
            slot.lastRecordedGen = sourceGen
            slot.lastRelX = relX
            slot.lastRelY = relY
            slot.lastBgArgb = bgArgb
        }
        return cached
    }

    override fun discard() {
        for (i in bandSlots.indices) {
            bandSlots[i].discard()
        }
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun buildGraduatedBandEffect(
    band: GraduatedBlurBandSpec,
    maxRadiusPx: Float,
    smallW: Int,
    smallH: Int,
): AndroidRenderEffect {
    val maxSigmaScaled = maxRadiusPx / band.downscale.toFloat()
    val quantizedPre = VibraNativeBlurCache.quantizePx(band.preSigmaScaledPx)
    val preEffect = VibraNativeBlurCache.get(quantizedPre)
    val effectivePre = if (preEffect != null) quantizedPre else 0f
    val preSigmaSq = effectivePre * effectivePre

    val hShader =
        RuntimeShader(GRADUATED_BLUR_H_AGSL).apply {
            setFloatUniform("uSize", smallW.toFloat(), smallH.toFloat())
            setFloatUniform("uMaxSigma", maxSigmaScaled)
            setFloatUniform("uPreSigmaSq", preSigmaSq)
            setFloatUniform("uOffset", band.uOffset)
            setFloatUniform("uSlope", band.uSlope)
        }
    val vShader =
        RuntimeShader(GRADUATED_BLUR_V_AGSL).apply {
            setFloatUniform("uSize", smallW.toFloat(), smallH.toFloat())
            setFloatUniform("uMaxSigma", maxSigmaScaled)
            setFloatUniform("uPreSigmaSq", preSigmaSq)
            setFloatUniform("uOffset", band.uOffset)
            setFloatUniform("uSlope", band.uSlope)
            setFloatUniform("uFadeInStart", band.fadeInStartU)
            setFloatUniform("uFadeInEnd", band.fadeInEndU)
        }

    val hEffect = AndroidRenderEffect.createRuntimeShaderEffect(hShader, "content")
    val vEffect = AndroidRenderEffect.createRuntimeShaderEffect(vShader, "content")
    return if (preEffect != null) {
        val preAndH = AndroidRenderEffect.createChainEffect(hEffect, preEffect)
        AndroidRenderEffect.createChainEffect(vEffect, preAndH)
    } else {
        AndroidRenderEffect.createChainEffect(vEffect, hEffect)
    }
}

// Separable 9-tap Gaussian AGSL horizontal pass with quadratic sigma(u) = uMaxSigma * u^2,
// exact residual variance sqrt(max(0, sigma^2 - preSigma^2)), and explicit boundary clamping.
private const val GRADUATED_BLUR_H_AGSL = """
uniform shader content;
uniform float2 uSize;
uniform float uMaxSigma;
uniform float uPreSigmaSq;
uniform float uOffset;
uniform float uSlope;

half4 main(float2 fragCoord) {
    float2 minP = float2(0.5);
    float2 maxP = max(uSize - float2(0.5), minP);
    float u = clamp(uOffset + fragCoord.y * uSlope, 0.0, 1.0);
    float curve = clamp(u * u * (1.85 - 0.85 * u), 0.0, 1.0);
    float targetSigma = uMaxSigma * curve;
    float diff = targetSigma * targetSigma - uPreSigmaSq;
    if (diff <= 0.0625) {
        return content.eval(clamp(fragCoord, minP, maxP));
    }
    float s = sqrt(diff);
    half4 acc = content.eval(clamp(fragCoord, minP, maxP)) * half(0.20236);
    float d1 = 0.5 * s;
    float d2 = 1.0 * s;
    float d3 = 1.5 * s;
    float d4 = 2.0 * s;
    acc += (content.eval(clamp(fragCoord + float2(d1, 0.0), minP, maxP)) +
            content.eval(clamp(fragCoord - float2(d1, 0.0), minP, maxP))) * half(0.17904);
    acc += (content.eval(clamp(fragCoord + float2(d2, 0.0), minP, maxP)) +
            content.eval(clamp(fragCoord - float2(d2, 0.0), minP, maxP))) * half(0.12401);
    acc += (content.eval(clamp(fragCoord + float2(d3, 0.0), minP, maxP)) +
            content.eval(clamp(fragCoord - float2(d3, 0.0), minP, maxP))) * half(0.06723);
    acc += (content.eval(clamp(fragCoord + float2(d4, 0.0), minP, maxP)) +
            content.eval(clamp(fragCoord - float2(d4, 0.0), minP, maxP))) * half(0.02853);
    return acc;
}
"""

// Separable 9-tap Gaussian AGSL vertical pass + branchless band fade-in feathering (zero extra FBO).
private const val GRADUATED_BLUR_V_AGSL = """
uniform shader content;
uniform float2 uSize;
uniform float uMaxSigma;
uniform float uPreSigmaSq;
uniform float uOffset;
uniform float uSlope;
uniform float uFadeInStart;
uniform float uFadeInEnd;

half4 main(float2 fragCoord) {
    float2 minP = float2(0.5);
    float2 maxP = max(uSize - float2(0.5), minP);
    float u = clamp(uOffset + fragCoord.y * uSlope, 0.0, 1.0);
    float alpha = smoothstep(uFadeInStart, uFadeInEnd, u);
    if (alpha <= 0.001) {
        return half4(0.0);
    }
    float curve = clamp(u * u * (1.85 - 0.85 * u), 0.0, 1.0);
    float targetSigma = uMaxSigma * curve;
    float diff = targetSigma * targetSigma - uPreSigmaSq;
    half4 acc;
    if (diff <= 0.0625) {
        acc = content.eval(clamp(fragCoord, minP, maxP));
    } else {
        float s = sqrt(diff);
        acc = content.eval(clamp(fragCoord, minP, maxP)) * half(0.20236);
        float d1 = 0.5 * s;
        float d2 = 1.0 * s;
        float d3 = 1.5 * s;
        float d4 = 2.0 * s;
        acc += (content.eval(clamp(fragCoord + float2(0.0, d1), minP, maxP)) +
                content.eval(clamp(fragCoord - float2(0.0, d1), minP, maxP))) * half(0.17904);
        acc += (content.eval(clamp(fragCoord + float2(0.0, d2), minP, maxP)) +
                content.eval(clamp(fragCoord - float2(0.0, d2), minP, maxP))) * half(0.12401);
        acc += (content.eval(clamp(fragCoord + float2(0.0, d3), minP, maxP)) +
                content.eval(clamp(fragCoord - float2(0.0, d3), minP, maxP))) * half(0.06723);
        acc += (content.eval(clamp(fragCoord + float2(0.0, d4), minP, maxP)) +
                content.eval(clamp(fragCoord - float2(0.0, d4), minP, maxP))) * half(0.02853);
    }
    return acc * half(alpha);
}
"""
