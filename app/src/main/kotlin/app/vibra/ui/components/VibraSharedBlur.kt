/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import android.graphics.Bitmap
import android.graphics.BlendMode as AndroidBlendMode
import android.graphics.Canvas as AndroidCanvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint as AndroidPaint
import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RenderNode
import android.graphics.Shader as AndroidShader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Single-pass shared downscaled RenderNode blur engine (API 31+).
 *
 * Instead of running an independent multi-pass Gaussian blur per glass widget (which saturates
 * Skia's scratch RenderTarget cache with dozens of FBOs at 120 Hz), each shared background scope
 * records its content ONCE into a native [RenderNode] and bakes each needed blur radius bucket
 * ONCE into a downscaled (`1/4` linear = 6.25% pixels for radii >= 32 px; `1/2` for smaller)
 * GPU-composited texture node.
 *
 * Every foreground glass surface (Bento cards, Dock pills, TopBar pills, EdgeFades, Player
 * buttons, Search chips, Modal sheets) samples its exact window-aligned slice of that shared
 * blurred texture in a single GPU textured quad (`0` extra blur passes, `0` extra FBOs, `0` edge
 * smearing). When the source is static/frozen (e.g., scrolled past hero, modal open, exiting or
 * covered `PageFrame`), the cached blurred texture is reused at `0.00 ms` blur cost per frame.
 *
 * All [RenderNode] and API 31 [AndroidRenderEffect] references are isolated in `@RequiresApi`
 * helpers and stored in [Any] fields so ART on API 26–28 never resolves missing classes.
 */
/** Controls whether native shared blur applies a vibrancy color-filter boost for content glass. */
enum class VibraBlurVibrancy { Standard, Content }

object VibraNativeBlurCache {
    private val effects = ConcurrentHashMap<Int, Any>()

    internal val vibrantContentColorFilter: ColorMatrixColorFilter by lazy {
        val sat = ColorMatrix().apply { setSaturation(1.42f) }
        val gainLift =
            ColorMatrix(
                floatArrayOf(
                    1.12f, 0f, 0f, 0f, 8f,
                    0f, 1.12f, 0f, 0f, 8f,
                    0f, 0f, 1.12f, 0f, 8f,
                    0f, 0f, 0f, 1f, 0f,
                ),
            )
        sat.postConcat(gainLift)
        ColorMatrixColorFilter(sat)
    }

    fun quantizePx(radiusPx: Float): Float {
        val quant =
            when {
                radiusPx <= 4f -> 0.5f
                radiusPx <= 12f -> 1f
                radiusPx <= 32f -> 2f
                else -> 4f
            }
        return (radiusPx / quant).roundToInt().coerceAtLeast(1) * quant
    }

    @RequiresApi(Build.VERSION_CODES.S)
    fun get(radiusPx: Float): AndroidRenderEffect? {
        if (radiusPx <= 0.5f) return null
        val q = quantizePx(radiusPx)
        val key = (q * 10f).roundToInt()
        return effects.getOrPut(key) {
            AndroidRenderEffect.createBlurEffect(q, q, AndroidShader.TileMode.CLAMP)
        } as AndroidRenderEffect
    }

    fun clear() {
        effects.clear()
    }
}

/** Quantized downscale factor: 4x linear (1/16th pixels) for >= 32 px blur radii (Nyquist-lossless). */
internal fun vibraBlurDownscale(radiusPx: Float): Int =
    when {
        radiusPx >= 32f -> 4
        radiusPx >= 12f -> 2
        else -> 1
    }

/**
 * Restricts downscaled source capture & blur baking to the exact screen strip sampled by consumers
 * (e.g. TopBar + top EdgeFade, or Dock + bottom EdgeFade), allowing Skia to cull 80%+ of off-strip
 * widgets and cutting downscale + blur pixel work by ~5x.
 */
sealed interface VibraBlurRegion {
    data object Full : VibraBlurRegion

    data class TopStrip(val maxHeight: Dp) : VibraBlurRegion

    data class BottomStrip(val maxHeight: Dp) : VibraBlurRegion
}

internal fun computeRegionBoundsPx(
    region: VibraBlurRegion,
    hostHeightPx: Int,
    density: Float,
    bleedDp: Dp = VibraBlurTokens.MaxStackedBlur,
): Pair<Int, Int> {
    if (hostHeightPx <= 0) return 0 to 0
    val bleedPx = ceil(bleedDp.value.coerceAtLeast(0f) * density.coerceAtLeast(0f)).toInt()
    return when (region) {
        VibraBlurRegion.Full -> 0 to hostHeightPx
        is VibraBlurRegion.TopStrip -> {
            val stripH = (region.maxHeight.value * density).roundToInt().coerceAtLeast(1)
            0 to (stripH + bleedPx).coerceIn(1, hostHeightPx)
        }
        is VibraBlurRegion.BottomStrip -> {
            val stripH = (region.maxHeight.value * density).roundToInt().coerceAtLeast(1)
            val totalH = (stripH + bleedPx).coerceIn(1, hostHeightPx)
            (hostHeightPx - totalH).coerceAtLeast(0) to totalH
        }
    }
}

internal interface DiscardableBlurResource {
    fun discard()
}

/**
 * Weak-referenced registry of live shared blur layers and edge-blur holders so [MainActivity.onStop]
 * and critical [App.onTrimMemory] callbacks can immediately release GPU RenderNodes/FBOs without
 * leaking test/preview instances or risking ConcurrentModificationException.
 */
internal object VibraSharedBlurRegistry {
    private val resources: MutableSet<DiscardableBlurResource> =
        Collections.newSetFromMap(WeakHashMap())

    @Synchronized
    fun register(resource: DiscardableBlurResource) {
        resources.add(resource)
    }

    @Synchronized
    fun unregister(resource: DiscardableBlurResource) {
        resources.remove(resource)
    }

    fun discardAll() {
        val snapshot =
            synchronized(this) {
                resources.toList()
            }
        for (i in snapshot.indices) {
            snapshot[i].discard()
        }
    }
}

/**
 * Pre-baked 128x128 tileable TPDF monochrome micro-grain brush (64 KB VRAM, 0 AGSL, 0 alloc/frame)
 * calibrated around VibraNoir's dark surface luma (#171717) so SrcOver dithering eliminates 8-bit
 * OLED banding without raising the black floor or introducing harsh white speckles.
 */
internal object VibraFrostGrain {
    const val TILE_SIZE = 128

    val brush: ShaderBrush by lazy {
        val pixels = IntArray(TILE_SIZE * TILE_SIZE)
        var state = 0x56494252_1337BEEFL
        fun nextByte(): Int {
            // SplitMix64 step: zero row/column correlation across 128x128 tiles.
            state += 0x9E3779B97F4A7C15UL.toLong()
            var z = state
            z = (z xor (z ushr 30)) * 0xBF58476D1CE4E5B9UL.toLong()
            z = (z xor (z ushr 27)) * 0x94D049BB133111EBUL.toLong()
            z = z xor (z ushr 31)
            return (z ushr 56).toInt() and 0xFF
        }
        for (i in pixels.indices) {
            // Triangular PDF in [0..112] (mean ~42, peak-to-peak ~2.0 LSB at alpha 0.018f):
            // breaks 8-bit 1-level banding while keeping #171717 luma shift < 0.35 RGB levels.
            val u1 = nextByte()
            val u2 = nextByte()
            val v = ((u1 + u2) * 112 / 510).coerceIn(0, 112)
            pixels[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        val bitmap = Bitmap.createBitmap(TILE_SIZE, TILE_SIZE, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, TILE_SIZE, 0, 0, TILE_SIZE, TILE_SIZE)
        ShaderBrush(ImageShader(bitmap.asImageBitmap(), TileMode.Repeated, TileMode.Repeated))
    }
}

internal data class BakedBlurTexture(
    val textureNode: Any,
    val downscale: Int,
    val regionTopPx: Int,
)

internal data class DownscaledSourceTexture(
    val sourceNode: Any,
    val downscale: Int,
    val regionTopPx: Int,
    val smallW: Int,
    val smallH: Int,
)

private class DownscaledSourceSlot(
    val node: Any,
) {
    var builtGeneration: Long = -1L
    var width: Int = 0
    var height: Int = 0
    var regionTopPx: Int = 0
    var bgArgb: Int = 0
}

private data class BlurSlotKey(
    val smallRadiusQ: Int,
    val downscale: Int,
    val bgArgb: Int,
    val vibrancy: VibraBlurVibrancy,
)

private class SharedBlurSlot(
    val innerBlurNode: Any,
    val cachedTextureNode: Any,
) {
    var builtGeneration: Long = -1L
    var width: Int = 0
    var height: Int = 0
    var regionTopPx: Int = 0
    var bgArgb: Int = 0
    var quantizedSmallRadius: Float = -1f
    var vibrancy: VibraBlurVibrancy = VibraBlurVibrancy.Standard
}

/**
 * Shared blur source + cached downscaled blurred textures for one visual layer scope
 * (e.g., screen backdrop, screen chrome, app chrome, player backdrop, search feed).
 */
@Stable
class VibraSharedBlurLayer(
    private val label: String = "VibraBlur",
    internal val region: VibraBlurRegion = VibraBlurRegion.Full,
    internal val minCaptureIntervalMs: Long = 0L,
) : DiscardableBlurResource {
    internal var sourceNode: Any? = null
    internal var hostCoordinates: LayoutCoordinates? = null
    internal var width: Int = 0
    internal var height: Int = 0
    internal var density: Float = 1f

    // Separate plain counter from Compose state so vibraSharedBlurSource can bump generation
    // during drawWithContent without reading generationState (preventing self-invalidation loops),
    // while consumers read generation in drawBehind to redraw automatically when source updates.
    private var rawGeneration: Long = 0L
    private val generationState = mutableLongStateOf(0L)
    internal val generation: Long get() = generationState.longValue
    internal val currentRawGeneration: Long get() = rawGeneration

    // Incremented ONLY by discard() (never by bumpGeneration()) and read inside
    // vibraSharedBlurSource so background ON_STOP or critical onTrimMemory forces a clean
    // one-shot re-record on the next draw without causing parent-child redraw loops.
    private val discardVersionState = mutableIntStateOf(0)
    internal val discardVersion: Int get() = discardVersionState.intValue

    private val trailingRefreshState = mutableIntStateOf(0)
    internal val trailingRefresh: Int get() = trailingRefreshState.intValue

    private var lastCaptureNs: Long = 0L
    private var genPostPending: Boolean = false
    private var trailingRefreshPending: Boolean = false

    private val mainHandler: Handler? by lazy {
        runCatching { Looper.getMainLooper()?.let(::Handler) }.getOrNull()
    }
    private val generationPostRunnable = Runnable {
        genPostPending = false
        if (generationState.longValue != rawGeneration) {
            generationState.longValue = rawGeneration
        }
    }
    private val trailingRefreshRunnable = Runnable {
        trailingRefreshPending = false
        val nowNs = SystemClock.elapsedRealtimeNanos()
        if (minCaptureIntervalMs <= 0L || (nowNs - lastCaptureNs) >= minCaptureIntervalMs * 1_000_000L) {
            trailingRefreshState.intValue += 1
        }
    }

    private var lastHostWindowPos: Offset = Offset.Unspecified
    private val hostPosVersionState = mutableIntStateOf(0)
    internal val hostPositionVersion: Int get() = hostPosVersionState.intValue

    private val downscaledSources = LinkedHashMap<Long, DownscaledSourceSlot>(4, 0.75f, true)
    private val slots = LinkedHashMap<BlurSlotKey, SharedBlurSlot>(12, 0.75f, true)

    /** Limits display-list capture and FBO baking during fast scrolling, then schedules a trailing capture. */
    internal fun shouldCaptureNow(): Boolean {
        val nowNs = SystemClock.elapsedRealtimeNanos()
        if (minCaptureIntervalMs <= 0L || !hasSourceContent()) {
            cancelTrailingRefresh()
            lastCaptureNs = nowNs
            return true
        }
        val minIntervalNs = minCaptureIntervalMs * 1_000_000L
        val elapsedNs = nowNs - lastCaptureNs
        if (elapsedNs >= minIntervalNs) {
            cancelTrailingRefresh()
            lastCaptureNs = nowNs
            return true
        }
        // Debounce trailing capture until scrolling settles (~48 ms) so active 120 Hz flings
        // never wake an extra mid-scroll redraw while idle settle still captures the final frame.
        val delayMs = maxOf(((minIntervalNs - elapsedNs) / 1_000_000L).coerceAtLeast(1L) + 2L, 48L)
        scheduleTrailingRefresh(delayMs)
        return false
    }

    private fun scheduleTrailingRefresh(delayMs: Long) {
        val handler = mainHandler ?: return
        if (trailingRefreshPending) {
            handler.removeCallbacks(trailingRefreshRunnable)
        }
        trailingRefreshPending = true
        handler.postDelayed(trailingRefreshRunnable, delayMs)
    }

    private fun cancelTrailingRefresh() {
        if (!trailingRefreshPending) return
        trailingRefreshPending = false
        mainHandler?.removeCallbacks(trailingRefreshRunnable)
    }

    internal fun bumpGeneration() {
        rawGeneration += 1L
        val handler = mainHandler
        if (handler == null) {
            generationState.longValue = rawGeneration
        } else if (!genPostPending) {
            genPostPending = true
            handler.post(generationPostRunnable)
        }
    }

    internal fun updateHostCoordinates(coords: LayoutCoordinates) {
        hostCoordinates = coords
        val pos = if (coords.isAttached) coords.positionInWindow() else Offset.Unspecified
        if (pos != lastHostWindowPos) {
            lastHostWindowPos = pos
            hostPosVersionState.intValue += 1
        }
    }

    internal fun hasSourceContent(): Boolean {
        val node = sourceNode ?: return false
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && renderNodeHasDisplayList(node)
    }

    internal fun ensureSourceNode(
        w: Int,
        h: Int,
        densityPx: Float,
    ): Any? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || w <= 0 || h <= 0) return null
        val node = ensureRenderNode(sourceNode, "${label}Src", w, h)
        sourceNode = node
        width = w
        height = h
        density = densityPx
        return node
    }

    internal fun resolveRegionBoundsPx(): Pair<Int, Int> =
        computeRegionBoundsPx(
            region = region,
            hostHeightPx = height,
            density = density,
            bleedDp = VibraBlurTokens.MaxStackedBlur,
        )

    /**
     * Rasterizes [sourceNode] into ONE tiny `1/k` clipped compositing layer per `(downscale, bgArgb)`
     * per [rawGeneration], so multiple blur radius buckets (e.g. 15 dp EdgeFade + 35 dp Dock/TopBar)
     * NEVER replay the full Compose display list more than once.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private fun getOrBakeDownscaledSource(
        src: Any,
        smallW: Int,
        smallH: Int,
        downscale: Int,
        regionTopPx: Int,
        bgArgb: Int,
    ): Any {
        val dsKey = ((downscale.toLong() and 0xFL) shl 32) or (bgArgb.toLong() and 0xFFFFFFFFL)
        var dsSlot = downscaledSources[dsKey]
        if (dsSlot == null) {
            if (downscaledSources.size >= MAX_DOWNSCALED_SOURCES) {
                // Evict only the single least-recently-used slot WITHOUT calling discardDisplayList()
                // synchronously mid-frame so earlier siblings in the same RecordingCanvas render intact.
                val oldest = downscaledSources.entries.iterator()
                if (oldest.hasNext()) {
                    oldest.next()
                    oldest.remove()
                }
            }
            dsSlot = DownscaledSourceSlot(createCompositedBlurNode("${label}DownSrc"))
            downscaledSources[dsKey] = dsSlot
        }
        val currentGen = rawGeneration
        if (dsSlot.builtGeneration != currentGen ||
            dsSlot.width != smallW ||
            dsSlot.height != smallH ||
            dsSlot.regionTopPx != regionTopPx ||
            dsSlot.bgArgb != bgArgb ||
            !renderNodeHasDisplayList(dsSlot.node)
        ) {
            bakeDownscaledSourceNode(
                targetNode = dsSlot.node,
                sourceNode = src,
                smallW = smallW,
                smallH = smallH,
                downscale = downscale,
                regionTopPx = regionTopPx,
                bgArgb = bgArgb,
            )
            dsSlot.builtGeneration = currentGen
            dsSlot.width = smallW
            dsSlot.height = smallH
            dsSlot.regionTopPx = regionTopPx
            dsSlot.bgArgb = bgArgb
        }
        return dsSlot.node
    }

    /**
     * Returns a GPU-composited downscaled [RenderNode] containing the blurred source for
     * [radiusPx] + [backgroundColor], baking it at most ONCE per [rawGeneration].
     */
    internal fun getOrBakeBlurredTexture(
        radiusPx: Float,
        backgroundColor: Color,
        vibrancy: VibraBlurVibrancy = VibraBlurVibrancy.Standard,
    ): BakedBlurTexture? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val src = sourceNode ?: return null
        if (!renderNodeHasDisplayList(src) || width <= 0 || height <= 0) return null

        val (regionTopPx, regionHeightPx) = resolveRegionBoundsPx()
        val k = vibraBlurDownscale(radiusPx)
        // Quantize texture dimensions to 32 px buckets so smooth height changes (e.g. IME keyboard
        // slide-in/out) reuse existing Skia Scratch RenderTargets instead of thrashing 30+ FBO sizes.
        val rawSmallW = ((width + k - 1) / k).coerceAtLeast(1)
        val rawSmallH = ((regionHeightPx + k - 1) / k).coerceAtLeast(1)
        val smallW = ((rawSmallW + 31) and 31.inv()).coerceAtLeast(32)
        val smallH = ((rawSmallH + 31) and 31.inv()).coerceAtLeast(32)
        val smallRadius = VibraNativeBlurCache.quantizePx((radiusPx / k).coerceAtLeast(1f))
        val bgArgb = backgroundColor.toArgb()
        val key =
            BlurSlotKey(
                smallRadiusQ = (smallRadius * 10f).roundToInt(),
                downscale = k,
                bgArgb = bgArgb,
                vibrancy = vibrancy,
            )

        var slot = slots[key]
        if (slot == null) {
            if (slots.size >= MAX_BLUR_SLOTS) {
                // Evict only the single least-recently-used bucket WITHOUT calling discardDisplayList()
                // mid-frame: destroying a RenderNode's display list while an earlier sibling in the
                // same frame already drew it into RecordingCanvas causes HWUI to drop that blur quad.
                val oldest = slots.entries.iterator()
                if (oldest.hasNext()) {
                    oldest.next()
                    oldest.remove()
                }
            }
            slot = createSharedBlurSlot(label)
            slots[key] = slot
        }

        val currentGen = rawGeneration
        if (slot.builtGeneration != currentGen ||
            slot.width != smallW ||
            slot.height != smallH ||
            slot.regionTopPx != regionTopPx ||
            slot.bgArgb != bgArgb ||
            slot.quantizedSmallRadius != smallRadius ||
            slot.vibrancy != vibrancy ||
            !renderNodeHasDisplayList(slot.cachedTextureNode)
        ) {
            val dsKey = ((k.toLong() and 0xFL) shl 32) or (bgArgb.toLong() and 0xFFFFFFFFL)
            val existingDownSrc = downscaledSources[dsKey]
            val useSharedDownSrc =
                slots.size > 1 ||
                    (existingDownSrc != null && existingDownSrc.builtGeneration == currentGen)
            if (useSharedDownSrc) {
                val downscaledSrc =
                    getOrBakeDownscaledSource(
                        src = src,
                        smallW = smallW,
                        smallH = smallH,
                        downscale = k,
                        regionTopPx = regionTopPx,
                        bgArgb = bgArgb,
                    )
                bakeSharedBlurSlot(
                    slot = slot,
                    downscaledSourceNode = downscaledSrc,
                    smallW = smallW,
                    smallH = smallH,
                    smallRadius = smallRadius,
                    vibrancy = vibrancy,
                )
            } else {
                bakeSharedBlurSlotDirect(
                    slot = slot,
                    sourceNode = src,
                    smallW = smallW,
                    smallH = smallH,
                    downscale = k,
                    regionTopPx = regionTopPx,
                    bgArgb = bgArgb,
                    smallRadius = smallRadius,
                    vibrancy = vibrancy,
                )
            }
            slot.builtGeneration = currentGen
            slot.width = smallW
            slot.height = smallH
            slot.regionTopPx = regionTopPx
            slot.bgArgb = bgArgb
            slot.quantizedSmallRadius = smallRadius
            slot.vibrancy = vibrancy
        }
        return BakedBlurTexture(slot.cachedTextureNode, k, regionTopPx)
    }

    /**
     * Exposes the shared downscaled source [RenderNode] for `(downscale, backgroundColor)` so
     * multi-band edge blur (API 33+ tier HIGH) can reuse the exact `1/4` downscaled texture
     * already baked for Dock/TopBar without replaying [sourceNode].
     */
    internal fun getOrBakeDownscaledSourceTexture(
        downscale: Int,
        backgroundColor: Color,
    ): DownscaledSourceTexture? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val src = sourceNode ?: return null
        if (!renderNodeHasDisplayList(src) || width <= 0 || height <= 0) return null
        val (regionTopPx, regionHeightPx) = resolveRegionBoundsPx()
        val rawSmallW = ((width + downscale - 1) / downscale).coerceAtLeast(1)
        val rawSmallH = ((regionHeightPx + downscale - 1) / downscale).coerceAtLeast(1)
        val smallW = ((rawSmallW + 31) and 31.inv()).coerceAtLeast(32)
        val smallH = ((rawSmallH + 31) and 31.inv()).coerceAtLeast(32)
        val bgArgb = backgroundColor.toArgb()
        val node =
            getOrBakeDownscaledSource(
                src = src,
                smallW = smallW,
                smallH = smallH,
                downscale = downscale,
                regionTopPx = regionTopPx,
                bgArgb = bgArgb,
            )
        return DownscaledSourceTexture(
            sourceNode = node,
            downscale = downscale,
            regionTopPx = regionTopPx,
            smallW = smallW,
            smallH = smallH,
        )
    }

    override fun discard() {
        mainHandler?.removeCallbacks(generationPostRunnable)
        mainHandler?.removeCallbacks(trailingRefreshRunnable)
        genPostPending = false
        trailingRefreshPending = false
        lastCaptureNs = 0L
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            sourceNode?.let { discardRenderNode(it) }
            downscaledSources.values.forEach { discardRenderNode(it.node) }
            slots.values.forEach { discardSlot(it) }
        }
        downscaledSources.clear()
        slots.clear()
        // Keep generation strictly monotonic across discard() so consumers caching lastRecordedGen
        // (e.g. MaskedEdgeNodeHolder / GraduatedEdgeNodeHolder) never collide with pre-stop gen 1.
        rawGeneration += 1L
        generationState.longValue = rawGeneration
        lastHostWindowPos = Offset.Unspecified
        discardVersionState.intValue += 1
    }

    private companion object {
        const val MAX_DOWNSCALED_SOURCES = 4
        const val MAX_BLUR_SLOTS = 12
    }
}

/** Currently active shared blur layer for foreground [vibraGlassSurface] / [VibraEdgeFade] consumers. */
val LocalVibraSharedBlur = compositionLocalOf<VibraSharedBlurLayer?> { null }

/**
 * Optional foreground shared blur layer composited on top of [LocalVibraSharedBlur] inside
 * [vibraSharedBlurSample] with a transparent background (e.g., scrolling Queue rows over the
 * Player's luminous ArtworkAtmosphere backdrop) so glass controls refract BOTH layers cleanly.
 */
val LocalVibraSecondarySharedBlur = compositionLocalOf<VibraSharedBlurLayer?> { null }

/**
 * When `true` (e.g., an underneath page during a `PageFrame` transition), [vibraSharedBlurSource]
 * reuses its previously recorded source and cached blurred textures at 0.00 ms blur cost.
 */
val LocalSharedBlurFrozen = compositionLocalOf { false }

/** Creates a lifecycle-managed [VibraSharedBlurLayer] that discards its RenderNodes on dispose. */
@Composable
fun rememberVibraSharedBlurLayer(
    label: String = "VibraBlur",
    region: VibraBlurRegion = VibraBlurRegion.Full,
    minCaptureIntervalMs: Long = 0L,
): VibraSharedBlurLayer {
    val layer = remember(label, region, minCaptureIntervalMs) { VibraSharedBlurLayer(label, region, minCaptureIntervalMs) }
    DisposableEffect(layer) {
        VibraSharedBlurRegistry.register(layer)
        onDispose {
            VibraSharedBlurRegistry.unregister(layer)
            layer.discard()
        }
    }
    return layer
}

/**
 * Records this composable's visual output ONCE into [layer] so any sibling foreground surface
 * can sample a shared downscaled blurred copy with 0 extra blur passes.
 *
 * When [frozen] returns `true` (or [LocalSharedBlurFrozen] is `true`) and [layer] already holds
 * a frame, the existing display list is redrawn directly without bumping [layer.generation],
 * keeping all downstream blurred textures 100% cached at 0.00 ms blur cost.
 */
fun Modifier.vibraSharedBlurSource(
    layer: VibraSharedBlurLayer,
    enabled: () -> Boolean = { true },
    frozen: () -> Boolean = { false },
): Modifier =
    composed {
        val localFrozen = LocalSharedBlurFrozen.current
        val renderMode = LocalVibraRenderMode.current
        val hardwareAllowed = LocalRealBlurHardwareAllowed.current
        val densityPx = LocalDensity.current.density
        // Isolating each source inside its own graphicsLayer boundary guarantees that sibling/parent
        // redraws (e.g. scrolling Layer 1 inside screenChromeBlur) replay this layer's cached
        // display list WITHOUT re-invoking drawWithContent or bumping generation (zero feedback loop!).
        this
            .onPlaced { coords ->
                layer.updateHostCoordinates(coords)
            }
            .graphicsLayer { }
            .drawWithContent {
                // Subscribe draw phase ONLY to explicit discard() events (ON_STOP / critical trim),
                // never to generationState, guaranteeing re-capture after discard with 0 feedback loop.
                @Suppress("UNUSED_VARIABLE")
                val discardVersion = layer.discardVersion
                @Suppress("UNUSED_VARIABLE")
                val trailing = layer.trailingRefresh
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                    drawContent()
                    return@drawWithContent
                }
                val canRecord =
                    (renderMode != VibraRenderMode.LITE) &&
                        (hardwareAllowed != false) &&
                        enabled() &&
                        drawContext.canvas.nativeCanvas.isHardwareAccelerated
                if (!canRecord) {
                    drawContent()
                    return@drawWithContent
                }
                val w = size.width.roundToInt()
                val h = size.height.roundToInt()
                if (w <= 0 || h <= 0) {
                    drawContent()
                    return@drawWithContent
                }
                val isFrozen = (localFrozen || frozen()) && layer.hasSourceContent() && layer.width == w && layer.height == h
                if (!isFrozen && !layer.shouldCaptureNow()) {
                    drawContent()
                    return@drawWithContent
                }
                val node = layer.ensureSourceNode(w, h, densityPx)
                if (node == null) {
                    drawContent()
                    return@drawWithContent
                }
                if (!isFrozen) {
                    val originalCanvas = drawContext.canvas
                    val nativeCanvas = beginRenderNodeRecording(node)
                    drawContext.canvas = Canvas(nativeCanvas)
                    try {
                        drawContent()
                    } finally {
                        drawContext.canvas = originalCanvas
                        endRenderNodeRecording(node)
                    }
                    layer.bumpGeneration()
                }
                if (renderNodeHasDisplayList(node)) {
                    drawIntoCanvas { canvas ->
                        drawNativeRenderNode(canvas.nativeCanvas, node)
                    }
                } else {
                    drawContent()
                }
            }
    }

/**
 * Samples the exact window/host-aligned cropped region of [layer]'s single-pass shared blurred
 * texture behind this composable, then overlays [tint]. Zero blur passes executed per consumer!
 *
 * Implemented as a `ModifierNodeElement` (zero `composed {}` subcomposition, zero `MutableState`
 * writes in `onPlaced` during 120 Hz scroll).
 */
fun Modifier.vibraSharedBlurSample(
    layer: VibraSharedBlurLayer,
    blurRadius: Dp,
    tint: Color,
    backgroundColor: Color,
    fallbackTint: Color = tint,
    grainAlpha: Float = 0f,
    vibrancy: VibraBlurVibrancy = VibraBlurVibrancy.Standard,
): Modifier =
    this.then(
        VibraSharedBlurSampleElement(
            layer = layer,
            blurRadius = blurRadius,
            tint = tint,
            backgroundColor = backgroundColor,
            fallbackTint = fallbackTint,
            grainAlpha = grainAlpha,
            vibrancy = vibrancy,
        ),
    )

private class VibraSharedBlurSampleElement(
    private val layer: VibraSharedBlurLayer,
    private val blurRadius: Dp,
    private val tint: Color,
    private val backgroundColor: Color,
    private val fallbackTint: Color,
    private val grainAlpha: Float,
    private val vibrancy: VibraBlurVibrancy,
) : ModifierNodeElement<VibraSharedBlurSampleNode>() {
    override fun create(): VibraSharedBlurSampleNode =
        VibraSharedBlurSampleNode(
            layer = layer,
            blurRadius = blurRadius,
            tint = tint,
            backgroundColor = backgroundColor,
            fallbackTint = fallbackTint,
            grainAlpha = grainAlpha,
            vibrancy = vibrancy,
        )

    override fun update(node: VibraSharedBlurSampleNode) {
        node.update(
            layer = layer,
            blurRadius = blurRadius,
            tint = tint,
            backgroundColor = backgroundColor,
            fallbackTint = fallbackTint,
            grainAlpha = grainAlpha,
            vibrancy = vibrancy,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "vibraSharedBlurSample"
        properties["blurRadius"] = blurRadius
        properties["grainAlpha"] = grainAlpha
        properties["vibrancy"] = vibrancy
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VibraSharedBlurSampleElement) return false
        return layer === other.layer &&
            blurRadius == other.blurRadius &&
            tint == other.tint &&
            backgroundColor == other.backgroundColor &&
            fallbackTint == other.fallbackTint &&
            grainAlpha == other.grainAlpha &&
            vibrancy == other.vibrancy
    }

    override fun hashCode(): Int {
        var result = System.identityHashCode(layer)
        result = 31 * result + blurRadius.hashCode()
        result = 31 * result + tint.hashCode()
        result = 31 * result + backgroundColor.hashCode()
        result = 31 * result + fallbackTint.hashCode()
        result = 31 * result + grainAlpha.hashCode()
        result = 31 * result + vibrancy.hashCode()
        return result
    }
}

private class VibraSharedBlurSampleNode(
    private var layer: VibraSharedBlurLayer,
    private var blurRadius: Dp,
    private var tint: Color,
    private var backgroundColor: Color,
    private var fallbackTint: Color,
    private var grainAlpha: Float,
    private var vibrancy: VibraBlurVibrancy,
) : DrawModifierNode,
    LayoutAwareModifierNode,
    CompositionLocalConsumerModifierNode,
    Modifier.Node() {
    private var coordinates: LayoutCoordinates? = null
    private var lastWindowPos: Offset = Offset.Unspecified

    fun update(
        layer: VibraSharedBlurLayer,
        blurRadius: Dp,
        tint: Color,
        backgroundColor: Color,
        fallbackTint: Color,
        grainAlpha: Float,
        vibrancy: VibraBlurVibrancy,
    ) {
        val changed =
            this.layer !== layer ||
                this.blurRadius != blurRadius ||
                this.tint != tint ||
                this.backgroundColor != backgroundColor ||
                this.fallbackTint != fallbackTint ||
                this.grainAlpha != grainAlpha ||
                this.vibrancy != vibrancy
        this.layer = layer
        this.blurRadius = blurRadius
        this.tint = tint
        this.backgroundColor = backgroundColor
        this.fallbackTint = fallbackTint
        this.grainAlpha = grainAlpha
        this.vibrancy = vibrancy
        if (changed && isAttached) {
            invalidateDraw()
        }
    }

    override fun onPlaced(coordinates: LayoutCoordinates) {
        this.coordinates = coordinates
        val pos = if (coordinates.isAttached) coordinates.positionInWindow() else Offset.Unspecified
        if (lastWindowPos != pos) {
            lastWindowPos = pos
            invalidateDraw()
        }
    }

    override fun onDetach() {
        coordinates = null
        lastWindowPos = Offset.Unspecified
    }

    override fun ContentDrawScope.draw() {
        val secondaryLayer = currentValueOf(LocalVibraSecondarySharedBlur)
        // Subscribe draw phase only to source redraws & host position changes (0 recompositions!).
        @Suppress("UNUSED_VARIABLE")
        val sourceGen = layer.generation
        @Suppress("UNUSED_VARIABLE")
        val secondaryGen = secondaryLayer?.generation ?: 0L
        @Suppress("UNUSED_VARIABLE")
        val hostPosV = layer.hostPositionVersion
        @Suppress("UNUSED_VARIABLE")
        val secondaryHostPosV = secondaryLayer?.hostPositionVersion ?: 0

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !drawContext.canvas.nativeCanvas.isHardwareAccelerated) {
            drawRect(fallbackTint)
            drawContent()
            return
        }
        val host = layer.hostCoordinates
        val self = coordinates
        if (host == null || self == null || !host.isAttached || !self.isAttached) {
            drawRect(fallbackTint)
            drawContent()
            return
        }
        val baked = layer.getOrBakeBlurredTexture(blurRadius.toPx(), backgroundColor, vibrancy)
        if (baked == null) {
            drawRect(fallbackTint)
            drawContent()
            return
        }
        val rel = host.localPositionOf(self, Offset.Zero)
        translate(left = -rel.x, top = -(rel.y - baked.regionTopPx)) {
            scale(scaleX = baked.downscale.toFloat(), scaleY = baked.downscale.toFloat(), pivot = Offset.Zero) {
                drawIntoCanvas { canvas ->
                    drawNativeRenderNode(canvas.nativeCanvas, baked.textureNode)
                }
            }
        }
        if (secondaryLayer != null) {
            val secondaryHost = secondaryLayer.hostCoordinates
            if (secondaryHost != null && secondaryHost.isAttached) {
                val secondaryRadius = minOf(blurRadius, VibraBlurTokens.SurfaceBlur)
                val secondaryBaked =
                    secondaryLayer.getOrBakeBlurredTexture(
                        radiusPx = secondaryRadius.toPx(),
                        backgroundColor = Color.Transparent,
                        vibrancy = VibraBlurVibrancy.Standard,
                    )
                if (secondaryBaked != null) {
                    val rel2 = secondaryHost.localPositionOf(self, Offset.Zero)
                    translate(left = -rel2.x, top = -(rel2.y - secondaryBaked.regionTopPx)) {
                        scale(
                            scaleX = secondaryBaked.downscale.toFloat(),
                            scaleY = secondaryBaked.downscale.toFloat(),
                            pivot = Offset.Zero,
                        ) {
                            drawIntoCanvas { canvas ->
                                drawNativeRenderNode(canvas.nativeCanvas, secondaryBaked.textureNode)
                            }
                        }
                    }
                }
            }
        }
        if (tint.alpha > 0f) {
            drawRect(tint)
        }
        if (grainAlpha > 0f) {
            drawRect(brush = VibraFrostGrain.brush, alpha = grainAlpha)
        }
        drawContent()
    }
}

/**
 * Masked edge blur sampling [layer]'s single-pass shared blurred texture (`0` blur passes inside
 * `VibraEdgeFade`), applying the vertical `DST_IN` fade mask at `1/k` resolution (16x fewer pixels
 * & Scratch RenderTarget bytes) and scaling cleanly back up with bilinear filtering.
 */
fun Modifier.vibraSharedMaskedEdgeSample(
    layer: VibraSharedBlurLayer,
    blurRadius: Dp,
    backgroundColor: Color,
    alphaMask: Brush,
): Modifier =
    composed {
        val coordsHolder = remember { CoordinatesHolder() }
        val selfWindowPos = remember { mutableStateOf(Offset.Unspecified) }
        val maskState = remember { MaskedEdgeNodeHolder() }
        DisposableEffect(maskState) {
            VibraSharedBlurRegistry.register(maskState)
            onDispose {
                VibraSharedBlurRegistry.unregister(maskState)
                maskState.discard()
            }
        }
        this
            .onPlaced { coords ->
                coordsHolder.coordinates = coords
                val pos = if (coords.isAttached) coords.positionInWindow() else Offset.Unspecified
                if (selfWindowPos.value != pos) selfWindowPos.value = pos
            }
            .drawBehind {
                @Suppress("UNUSED_VARIABLE")
                val sourceGenState = layer.generation
                val sourceGen = layer.currentRawGeneration
                @Suppress("UNUSED_VARIABLE")
                val hostPosV = layer.hostPositionVersion
                @Suppress("UNUSED_VARIABLE")
                val selfPos = selfWindowPos.value

                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !drawContext.canvas.nativeCanvas.isHardwareAccelerated) {
                    return@drawBehind
                }
                val host = layer.hostCoordinates
                val self = coordsHolder.coordinates
                if (host == null || self == null || !host.isAttached || !self.isAttached) {
                    return@drawBehind
                }
                val w = size.width.roundToInt()
                val h = size.height.roundToInt()
                if (w <= 0 || h <= 0) return@drawBehind

                val baked = layer.getOrBakeBlurredTexture(blurRadius.toPx(), backgroundColor) ?: return@drawBehind
                val downscale = baked.downscale
                val smallW = ((w + downscale - 1) / downscale).coerceAtLeast(1)
                val smallH = ((h + downscale - 1) / downscale).coerceAtLeast(1)
                val rel = host.localPositionOf(self, Offset.Zero)
                val inv = 1f / downscale.toFloat()
                val smallOffsetX = -rel.x * inv
                val smallOffsetY = -(rel.y - baked.regionTopPx) * inv

                val maskedNode = maskState.prepare(smallW, smallH, alphaMask, Size(smallW.toFloat(), smallH.toFloat())) ?: return@drawBehind
                val needsRecord =
                    maskState.lastRecordedGen != sourceGen ||
                        maskState.lastRelX != smallOffsetX ||
                        maskState.lastRelY != smallOffsetY ||
                        maskState.lastBgArgb != backgroundColor.toArgb() ||
                        !renderNodeHasDisplayList(maskedNode)
                if (needsRecord) {
                    val nc = beginRenderNodeRecording(maskedNode)
                    try {
                        if (backgroundColor.alpha > 0f) {
                            nc.drawColor(backgroundColor.toArgb())
                        }
                        nc.save()
                        nc.translate(smallOffsetX, smallOffsetY)
                        drawNativeRenderNode(nc, baked.textureNode)
                        nc.restore()
                    } finally {
                        endRenderNodeRecording(maskedNode)
                    }
                    maskState.lastRecordedGen = sourceGen
                    maskState.lastRelX = smallOffsetX
                    maskState.lastRelY = smallOffsetY
                    maskState.lastBgArgb = backgroundColor.toArgb()
                }
                if (renderNodeHasDisplayList(maskedNode)) {
                    scale(scaleX = downscale.toFloat(), scaleY = downscale.toFloat(), pivot = Offset.Zero) {
                        drawIntoCanvas { canvas ->
                            drawNativeRenderNode(canvas.nativeCanvas, maskedNode)
                        }
                    }
                }
            }
    }

/**
 * Isolates rapid small animations (progress bars, equalizers, marquees) inside a dedicated
 * clipped Compose hardware graphicsLayer (`RenderNode`) so their draw-phase invalidations stay
 * bounded to this rectangle without dirtying parent coordinators or recording a redundant node.
 */
fun Modifier.vibraDamageBoundary(): Modifier = this.graphicsLayer { clip = true }

/**
 * Freezes a transitioning/exiting page into ONE GPU-composited hardware [RenderNode] snapshot
 * on Frame 0 of exit (`frozen == true`), preserving 100% of its live blurred glass pixels with
 * zero visible seam while eliminating all per-frame blur & child draw overhead during the exit
 * spring. Discards automatically if [frozen] returns to `false` (e.g., cancelled predictive back).
 */
fun Modifier.vibraFrozenSnapshot(frozen: Boolean): Modifier =
    composed {
        val holder = remember { SnapshotNodeHolder() }
        DisposableEffect(holder) {
            onDispose { holder.discard() }
        }
        this.drawWithContent {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !drawContext.canvas.nativeCanvas.isHardwareAccelerated) {
                drawContent()
                return@drawWithContent
            }
            if (!frozen) {
                if (holder.hasSnapshot) holder.discard()
                drawContent()
                return@drawWithContent
            }
            val w = size.width.roundToInt()
            val h = size.height.roundToInt()
            if (w <= 0 || h <= 0) {
                drawContent()
                return@drawWithContent
            }
            val node = holder.ensure(w, h)
            if (!holder.hasSnapshot || !renderNodeHasDisplayList(node)) {
                val originalCanvas = drawContext.canvas
                val nc = beginRenderNodeRecording(node)
                drawContext.canvas = Canvas(nc)
                try {
                    drawContent()
                } finally {
                    drawContext.canvas = originalCanvas
                    endRenderNodeRecording(node)
                }
                holder.hasSnapshot = renderNodeHasDisplayList(node)
            }
            if (holder.hasSnapshot && renderNodeHasDisplayList(node)) {
                drawIntoCanvas { canvas ->
                    drawNativeRenderNode(canvas.nativeCanvas, node)
                }
            } else {
                drawContent()
            }
        }
    }

/** Clears cached native blur RenderEffects, smooth-corner outlines, and pre-baked Home caches on memory trim. */
fun trimSharedBlurCaches() {
    VibraNativeBlurCache.clear()
    trimHomeHeaderGridCache()
    trimPreBakedBlurCaches()
    app.vibra.ui.home.trimHomeWideBleedCache()
    app.vibra.ui.home.trimHomeAmbientOrbsCache()
    app.vibra.ui.theme.SmoothCornerOutlineCache.clear()
}

/** Discards all live shared blur and edge RenderNodes immediately (e.g. Activity.onStop). */
fun discardAllSharedBlurLayers() {
    VibraSharedBlurRegistry.discardAll()
}

private class CoordinatesHolder {
    var coordinates: LayoutCoordinates? = null
}

private class SnapshotNodeHolder {
    private var node: Any? = null
    var hasSnapshot: Boolean = false
    private var width: Int = 0
    private var height: Int = 0

    fun ensure(w: Int, h: Int): Any {
        val n =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ensureCompositedRenderNode(node, "VibraFrozenSnapshot", w, h)
            } else {
                error("API < 29")
            }
        if (width != w || height != h) {
            hasSnapshot = false
            width = w
            height = h
        }
        node = n
        return n
    }

    fun discard() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            node?.let { discardRenderNode(it) }
        }
        node = null
        hasSnapshot = false
        width = 0
        height = 0
    }
}

private class MaskedEdgeNodeHolder : DiscardableBlurResource {
    private var node: Any? = null
    private var cachedWidth: Int = -1
    private var cachedHeight: Int = -1
    private var cachedMask: Brush? = null
    var lastRecordedGen: Long = -1L
    var lastRelX: Float = Float.NaN
    var lastRelY: Float = Float.NaN
    var lastBgArgb: Int = 0

    fun prepare(
        w: Int,
        h: Int,
        mask: Brush,
        size: Size,
    ): Any? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val n = ensureCompositedRenderNode(node, "VibraMaskedEdge", w, h, BilinearLayerPaint)
        node = n
        if (cachedWidth != w || cachedHeight != h || cachedMask != mask) {
            if (mask is ShaderBrush) {
                applyDstInMaskEffect(n, mask.createShader(size))
            } else {
                clearRenderNodeEffect(n)
            }
            cachedWidth = w
            cachedHeight = h
            cachedMask = mask
            lastRecordedGen = -1L
        }
        return n
    }

    override fun discard() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            node?.let { discardRenderNode(it) }
        }
        node = null
        cachedWidth = -1
        cachedHeight = -1
        cachedMask = null
        lastRecordedGen = -1L
        lastRelX = Float.NaN
        lastRelY = Float.NaN
    }
}

@RequiresApi(Build.VERSION_CODES.Q)
private fun ensureRenderNode(
    existing: Any?,
    name: String,
    width: Int,
    height: Int,
): Any =
    (existing as? RenderNode ?: RenderNode(name)).apply {
        setPosition(0, 0, width, height)
        setClipToBounds(true)
    }

@RequiresApi(Build.VERSION_CODES.Q)
internal fun ensureCompositedRenderNode(
    existing: Any?,
    name: String,
    width: Int,
    height: Int,
    paint: AndroidPaint? = null,
): Any =
    (existing as? RenderNode ?: RenderNode(name)).apply {
        setPosition(0, 0, width, height)
        setClipToBounds(true)
        setUseCompositingLayer(true, paint)
    }

@RequiresApi(Build.VERSION_CODES.Q)
internal fun renderNodeHasDisplayList(node: Any): Boolean = (node as RenderNode).hasDisplayList()

@RequiresApi(Build.VERSION_CODES.Q)
internal fun beginRenderNodeRecording(node: Any): AndroidCanvas = (node as RenderNode).beginRecording()

@RequiresApi(Build.VERSION_CODES.Q)
internal fun endRenderNodeRecording(node: Any) {
    (node as RenderNode).endRecording()
}

@RequiresApi(Build.VERSION_CODES.Q)
internal fun drawNativeRenderNode(
    canvas: AndroidCanvas,
    node: Any,
) {
    canvas.drawRenderNode(node as RenderNode)
}

@RequiresApi(Build.VERSION_CODES.Q)
internal fun discardRenderNode(node: Any) {
    (node as RenderNode).discardDisplayList()
}

internal val BilinearLayerPaint =
    AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG)

internal val BilinearVibrantLayerPaint: AndroidPaint by lazy {
    AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG).apply {
        colorFilter = VibraNativeBlurCache.vibrantContentColorFilter
    }
}

@RequiresApi(Build.VERSION_CODES.Q)
private fun createCompositedBlurNode(name: String): Any =
    RenderNode(name).apply {
        setClipToBounds(true)
        setUseCompositingLayer(true, BilinearLayerPaint)
    }

@RequiresApi(Build.VERSION_CODES.Q)
private fun bakeDownscaledSourceNode(
    targetNode: Any,
    sourceNode: Any,
    smallW: Int,
    smallH: Int,
    downscale: Int,
    regionTopPx: Int,
    bgArgb: Int,
) {
    val node = targetNode as RenderNode
    node.setPosition(0, 0, smallW, smallH)
    node.setClipToBounds(true)
    node.setUseCompositingLayer(true, BilinearLayerPaint)

    val canvas = node.beginRecording()
    try {
        if ((bgArgb ushr 24) != 0) {
            canvas.drawColor(bgArgb)
        }
        val inv = 1f / downscale.toFloat()
        canvas.scale(inv, inv)
        if (regionTopPx != 0) {
            canvas.translate(0f, -regionTopPx.toFloat())
        }
        canvas.drawRenderNode(sourceNode as RenderNode)
    } finally {
        node.endRecording()
    }
}

@RequiresApi(Build.VERSION_CODES.S)
private fun createSharedBlurSlot(label: String): SharedBlurSlot =
    SharedBlurSlot(
        innerBlurNode = RenderNode("${label}InnerBlur"),
        cachedTextureNode = RenderNode("${label}CachedTex").apply { setUseCompositingLayer(true, BilinearLayerPaint) },
    )

@RequiresApi(Build.VERSION_CODES.S)
private fun bakeSharedBlurSlot(
    slot: SharedBlurSlot,
    downscaledSourceNode: Any,
    smallW: Int,
    smallH: Int,
    smallRadius: Float,
    vibrancy: VibraBlurVibrancy = VibraBlurVibrancy.Standard,
) {
    val inner = slot.innerBlurNode as RenderNode
    inner.setPosition(0, 0, smallW, smallH)
    inner.setClipToBounds(true)
    inner.setRenderEffect(VibraNativeBlurCache.get(smallRadius))

    val innerCanvas = inner.beginRecording()
    try {
        innerCanvas.drawRenderNode(downscaledSourceNode as RenderNode)
    } finally {
        inner.endRecording()
    }

    val cached = slot.cachedTextureNode as RenderNode
    cached.setPosition(0, 0, smallW, smallH)
    cached.setClipToBounds(true)
    val layerPaint =
        if (vibrancy == VibraBlurVibrancy.Content) BilinearVibrantLayerPaint else BilinearLayerPaint
    cached.setUseCompositingLayer(true, layerPaint)

    val cacheCanvas = cached.beginRecording()
    try {
        cacheCanvas.drawRenderNode(inner)
    } finally {
        cached.endRecording()
    }
}

/**
 * Single-hop bake: scales [sourceNode] directly inside [SharedBlurSlot.innerBlurNode] without an
 * intermediate `DownSrc` compositing FBO when no sibling consumer shares the unblurred downscale.
 */
@RequiresApi(Build.VERSION_CODES.S)
private fun bakeSharedBlurSlotDirect(
    slot: SharedBlurSlot,
    sourceNode: Any,
    smallW: Int,
    smallH: Int,
    downscale: Int,
    regionTopPx: Int,
    bgArgb: Int,
    smallRadius: Float,
    vibrancy: VibraBlurVibrancy = VibraBlurVibrancy.Standard,
) {
    val inner = slot.innerBlurNode as RenderNode
    inner.setPosition(0, 0, smallW, smallH)
    inner.setClipToBounds(true)
    inner.setRenderEffect(VibraNativeBlurCache.get(smallRadius))

    val innerCanvas = inner.beginRecording()
    try {
        if ((bgArgb ushr 24) != 0) {
            innerCanvas.drawColor(bgArgb)
        }
        val inv = 1f / downscale.toFloat()
        innerCanvas.scale(inv, inv)
        if (regionTopPx != 0) {
            innerCanvas.translate(0f, -regionTopPx.toFloat())
        }
        innerCanvas.drawRenderNode(sourceNode as RenderNode)
    } finally {
        inner.endRecording()
    }

    val cached = slot.cachedTextureNode as RenderNode
    cached.setPosition(0, 0, smallW, smallH)
    cached.setClipToBounds(true)
    val layerPaint =
        if (vibrancy == VibraBlurVibrancy.Content) BilinearVibrantLayerPaint else BilinearLayerPaint
    cached.setUseCompositingLayer(true, layerPaint)

    val cacheCanvas = cached.beginRecording()
    try {
        cacheCanvas.drawRenderNode(inner)
    } finally {
        cached.endRecording()
    }
}

@RequiresApi(Build.VERSION_CODES.Q)
private fun discardSlot(slot: SharedBlurSlot) {
    (slot.innerBlurNode as RenderNode).discardDisplayList()
    (slot.cachedTextureNode as RenderNode).discardDisplayList()
}

@RequiresApi(Build.VERSION_CODES.S)
private fun applyDstInMaskEffect(
    node: Any,
    shader: AndroidShader,
) {
    val effect =
        AndroidRenderEffect.createBlendModeEffect(
            AndroidRenderEffect.createOffsetEffect(0f, 0f),
            AndroidRenderEffect.createShaderEffect(shader),
            AndroidBlendMode.DST_IN,
        )
    (node as RenderNode).setRenderEffect(effect)
}

@RequiresApi(Build.VERSION_CODES.S)
private fun clearRenderNodeEffect(node: Any) {
    (node as RenderNode).setRenderEffect(null)
}
