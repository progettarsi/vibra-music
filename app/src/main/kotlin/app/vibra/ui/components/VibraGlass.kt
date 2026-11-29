/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.os.Build
import android.util.LruCache
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vibra.power.PowerSave
import app.vibra.power.PowerSaveLevel
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraNoir
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import moe.rukamori.archivetune.LocalAnimationsDisabled

/** App-wide Haze source state hoisted above VibraAppShell & VibraModalHost. */
val LocalVibraHazeState = staticCompositionLocalOf<HazeState?> { null }

/**
 * Tracks whether the currently visible Vibra screen attaches [LocalVibraHazeState] directly to its
 * own Layer 0+1 feed (eliminating duplicate full-screen HazeSource recordings between the screen
 * and [VibraAppShell]). Legacy/engine screens leave this at 0 so the shell provides a fallback source.
 */
@Stable
class ScreenHazeSourceRegistry {
    var activeCount by mutableIntStateOf(0)
        internal set
}

val LocalScreenHazeSourceRegistry = staticCompositionLocalOf<ScreenHazeSourceRegistry?> { null }

/**
 * Claims app-wide [LocalVibraHazeState] ownership for a screen's own Layer 0+1 container,
 * collapsing 2 nested full-screen `hazeSource` recordings into 1. Falls back to a local
 * [dev.chrisbanes.haze.rememberHazeState] if no app-wide state is provided (e.g. previews).
 */
@Composable
fun rememberScreenHazeSource(): HazeState {
    val appHaze = LocalVibraHazeState.current
    val registry = LocalScreenHazeSourceRegistry.current
    val fallback = dev.chrisbanes.haze.rememberHazeState()
    if (appHaze != null && registry != null) {
        DisposableEffect(registry) {
            registry.activeCount += 1
            onDispose { registry.activeCount = (registry.activeCount - 1).coerceAtLeast(0) }
        }
        return appHaze
    }
    return appHaze ?: fallback
}

/** Disabled automatically on background chrome when the full player covers the screen. */
val LocalChromeBlurEnabled = staticCompositionLocalOf { true }

/**
 * Single source of truth for all background blur radii and stacked blur summation (DESIGN.md §7).
 * Never hardcode blur radii in individual components — always reference these tokens.
 */
object VibraBlurTokens {
    /** Standard foreground glass surface blur (Figma "Superfici/Vetro"). */
    val SurfaceBlur: Dp = 20.dp

    /** Infinite-scroll top & bottom edge blur (Figma "Superfici/Sfumatura bordi"). */
    val EdgeFadeBlur: Dp = 15.dp

    /** Modal / confirmation overlay scrim blur (DESIGN.md §7). */
    val OverlayScrimBlur: Dp = 14.dp

    /** Full-screen Search overlay backdrop blur. */
    val SearchBackdropBlur: Dp = 20.dp

    /** Upper cap for stacked surfaces so single-pass Skia hardware blur stays 120 Hz fast. */
    val MaxStackedBlur: Dp = 44.dp

    /**
     * Optical blur summation for overlapping glass surfaces in ONE hardware blur pass.
     * Examples:
     * - Base surface (0 + 20)              -> 20 dp
     * - Modal card over scrim (14 + 20)    -> 34 dp
     * - Dock/TopBar over EdgeFade (15 + 20)-> 35 dp
     * - Search overlay + surface (20 + 20) -> 40 dp
     * - Control inside Modal (34 + 20)     -> 44 dp (capped)
     */
    fun stackedBlur(
        underBlur: Dp,
        surfaceBlur: Dp = SurfaceBlur,
    ): Dp {
        val total =
            (underBlur.value.coerceAtLeast(0f) + surfaceBlur.value.coerceAtLeast(0f))
                .coerceAtMost(MaxStackedBlur.value)
        return total.roundToInt().dp
    }

    /**
     * Quantized edge-fade blur contribution for morphing TopBars (0 / 5 / 10 / 15 dp) so
     * scrolling never allocates per-frame HazeBlurStyle objects while still summing blur smoothly.
     */
    fun quantizedEdgeBlur(visibilityFraction: Float): Dp {
        val clamped = visibilityFraction.coerceIn(0f, 1f)
        val step = ((EdgeFadeBlur.value * clamped) / 5f).roundToInt() * 5
        return step.coerceIn(0, EdgeFadeBlur.value.roundToInt()).dp
    }
}

/**
 * Porter-Duff SrcOver compositing of [top] over [bottom] so a foreground glass surface sitting
 * over a dimmed scrim or parent glass card preserves both dark layers instead of punching a hole.
 */
fun compositeOverlayTint(
    bottom: Color,
    top: Color,
): Color {
    val aBottom = bottom.alpha.coerceIn(0f, 1f)
    val aTop = top.alpha.coerceIn(0f, 1f)
    if (aBottom <= 0.001f) return top
    if (aTop <= 0.001f) return bottom
    val aOut = aTop + aBottom * (1f - aTop)
    if (aOut <= 0.001f) return Color.Transparent
    val invTop = 1f - aTop
    val r = (top.red * aTop + bottom.red * aBottom * invTop) / aOut
    val g = (top.green * aTop + bottom.green * aBottom * invTop) / aOut
    val b = (top.blue * aTop + bottom.blue * aBottom * invTop) / aOut
    return Color(
        red = r.coerceIn(0f, 1f),
        green = g.coerceIn(0f, 1f),
        blue = b.coerceIn(0f, 1f),
        alpha = aOut.coerceIn(0f, 1f),
    )
}

/**
 * Propagated down the composition tree whenever a blurred layer sits underneath child glass
 * surfaces (EdgeFade, ModalHost scrim, Search backdrop, parent Modal card), enabling unified
 * optical blur summation in ONE GPU pass without nesting `hazeSource` nodes.
 */
@Immutable
data class VibraBlurStackContext(
    val accumulatedBlur: Dp = 0.dp,
    val backdropTint: Color = Color.Transparent,
    val backgroundColor: Color = VibraNoir.Back,
) {
    fun push(
        addedBlur: Dp,
        addedTint: Color = Color.Transparent,
        backgroundColor: Color = this.backgroundColor,
    ): VibraBlurStackContext =
        VibraBlurStackContext(
            accumulatedBlur = VibraBlurTokens.stackedBlur(accumulatedBlur, addedBlur),
            backdropTint = compositeOverlayTint(backdropTint, addedTint),
            backgroundColor = backgroundColor,
        )
}

val LocalVibraBlurStack = staticCompositionLocalOf { VibraBlurStackContext() }

/** Pushes an overlapping blur/tint layer for child [vibraGlassSurface] components. */
@Composable
fun ProvideVibraBlurStack(
    addedBlur: Dp,
    addedTint: Color = Color.Transparent,
    backgroundColor: Color? = null,
    content: @Composable () -> Unit,
) {
    val current = LocalVibraBlurStack.current
    val next =
        remember(current, addedBlur, addedTint, backgroundColor) {
            current.push(
                addedBlur = addedBlur,
                addedTint = addedTint,
                backgroundColor = backgroundColor ?: current.backgroundColor,
            )
        }
    CompositionLocalProvider(LocalVibraBlurStack provides next, content = content)
}

/**
 * Observes a continuous [visibilityFraction] lambda (e.g. header `scrollProgress`) through
 * [derivedStateOf] quantized into 4 discrete steps (0 / 5 / 10 / 15 dp), so scrolling TopBars
 * sum blur smoothly over [VibraEdgeFade] with zero per-frame recompositions.
 */
@Composable
fun rememberQuantizedEdgeBlur(visibilityFraction: () -> Float): Dp {
    val blur by remember(visibilityFraction) {
        derivedStateOf { VibraBlurTokens.quantizedEdgeBlur(visibilityFraction()) }
    }
    return blur
}

/** Elevation levels for translucent glass surfaces (DESIGN.md §7). */
enum class VibraElevation {
    None,
    Level1, // Content cards
    Level2, // Floating dock
    Level3, // Modal dialogs & sheets
    Level4, // In-flight / dragged covers
}

/** Position of a virtualized row inside a grouped glass container. */
enum class GroupedItemPosition {
    Single,
    First,
    Middle,
    Last,
    ;

    companion object {
        fun of(index: Int, count: Int): GroupedItemPosition =
            when {
                count <= 1 -> Single
                index == 0 -> First
                index == count - 1 -> Last
                else -> Middle
            }
    }
}

/**
 * `LazyColumn` item `contentType` wrapper for rows emitted by [vibraGlassItems] and backed by
 * [VibraVirtualizedGlassGroupBackdrop]. Preserves caller `contentType` recycling while drawing
 * ONE continuous real-blur glass card per visible contiguous group (O(1) GPU pass, zero seams).
 */
@Immutable
data class VibraGlassItemContentType(
    val position: GroupedItemPosition,
    val inner: Any? = null,
)

/** True inside a `LazyColumn` whose [vibraGlassItems] rows have a live blurred backing sheet. */
val LocalVirtualizedGlassBackingActive = staticCompositionLocalOf { false }

@Immutable
private data class VirtualizedGlassRunMeta(
    val runIndex: Int,
    val roundTop: Boolean,
    val roundBottom: Boolean,
)

private data class VirtualizedGlassRunBounds(
    val firstOffset: Int,
    val lastEnd: Int,
    val roundTop: Boolean,
    val roundBottom: Boolean,
)

private fun computeVisibleGlassRuns(
    visibleItems: List<androidx.compose.foundation.lazy.LazyListItemInfo>,
): List<VirtualizedGlassRunBounds> {
    if (visibleItems.isEmpty()) return emptyList()
    val runs = ArrayList<VirtualizedGlassRunBounds>(2)
    var runStartOffset = 0
    var runLastEnd = 0
    var runRoundTop = false
    var runRoundBottom = false
    var inRun = false

    fun flush() {
        if (inRun) {
            runs.add(
                VirtualizedGlassRunBounds(
                    firstOffset = runStartOffset,
                    lastEnd = runLastEnd,
                    roundTop = runRoundTop,
                    roundBottom = runRoundBottom,
                ),
            )
            inRun = false
        }
    }

    for (item in visibleItems) {
        val ct = item.contentType as? VibraGlassItemContentType
        if (ct == null) {
            flush()
            continue
        }
        val startsNew = ct.position == GroupedItemPosition.First || ct.position == GroupedItemPosition.Single
        if (startsNew) flush()
        if (!inRun) {
            inRun = true
            runStartOffset = item.offset
            runRoundTop = startsNew
        }
        runLastEnd = item.offset + item.size
        runRoundBottom = ct.position == GroupedItemPosition.Last || ct.position == GroupedItemPosition.Single
        if (runRoundBottom) flush()
    }
    flush()
    return runs
}

/**
 * Single-pass continuous real-blur glass backing for virtualized `LazyColumn` grouped lists.
 * Placed inside Layer 1 (`.hazeSource(scrollFeedHaze, zIndex = 1f)`) directly behind the
 * `LazyColumn` so it blurs Layer 0 (cover/backdrop) + Layer 0.5 (scrolling-behind hero info &
 * buttons) with 1 hardware blur pass per visible group and 0 recompositions during mid-list scroll.
 */
@Composable
fun VibraVirtualizedGlassGroupBackdrop(
    listState: LazyListState,
    horizontalPadding: Dp,
    topContentPadding: Dp,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = app.vibra.ui.theme.VibraDimens.GlassRadius,
) {
    val runMetas by remember(listState) {
        derivedStateOf {
            computeVisibleGlassRuns(listState.layoutInfo.visibleItemsInfo).mapIndexed { idx, run ->
                VirtualizedGlassRunMeta(
                    runIndex = idx,
                    roundTop = run.roundTop,
                    roundBottom = run.roundBottom,
                )
            }
        }
    }
    if (runMetas.isEmpty()) return

    val density = LocalDensity.current
    val topPadPx = with(density) { topContentPadding.roundToPx() }
    val hPadPx = with(density) { horizontalPadding.roundToPx() }
    val edgeBleedPx = with(density) { (cornerRadius * 2).roundToPx() }

    Box(modifier = modifier) {
        runMetas.forEach { meta ->
            val topR = if (meta.roundTop) cornerRadius else 0.dp
            val bottomR = if (meta.roundBottom) cornerRadius else 0.dp
            val shape =
                remember(topR, bottomR) {
                    RoundedCornerShape(
                        topStart = topR,
                        topEnd = topR,
                        bottomStart = bottomR,
                        bottomEnd = bottomR,
                    )
                }
            Box(
                modifier =
                    Modifier
                        .layout { measurable, constraints ->
                            val runs = computeVisibleGlassRuns(listState.layoutInfo.visibleItemsInfo)
                            val run = runs.getOrNull(meta.runIndex)
                            if (run == null) {
                                layout(constraints.maxWidth, constraints.maxHeight) {}
                            } else {
                                val rawStartY = topPadPx + run.firstOffset
                                val rawEndY = topPadPx + run.lastEnd
                                val clampedStartY = rawStartY.coerceAtLeast(-edgeBleedPx)
                                val clampedEndY = rawEndY.coerceAtMost(constraints.maxHeight + edgeBleedPx)
                                val height = (clampedEndY - clampedStartY).coerceAtLeast(0)
                                val width = (constraints.maxWidth - hPadPx * 2).coerceAtLeast(0)
                                if (width <= 0 || height <= 0) {
                                    layout(constraints.maxWidth, constraints.maxHeight) {}
                                } else {
                                    val placeable = measurable.measure(Constraints.fixed(width, height))
                                    layout(constraints.maxWidth, constraints.maxHeight) {
                                        placeable.place(hPadPx, clampedStartY)
                                    }
                                }
                            }
                        }
                        .vibraGlassSurface(
                            shape = shape,
                            blurRadius = VibraBlurTokens.SurfaceBlur,
                        ),
            )
        }
    }
}

object VibraBlurPolicy {
    fun shouldUseRealBlur(
        sdkInt: Int,
        reducedMotion: Boolean,
        isLowRamDevice: Boolean,
        powerSaveActive: Boolean,
    ): Boolean = sdkInt >= Build.VERSION_CODES.S && !reducedMotion && !isLowRamDevice && !powerSaveActive
}

@Composable
fun rememberRealBlurEnabled(): Boolean {
    val context = LocalContext.current
    val animationsDisabled = LocalAnimationsDisabled.current
    val powerSave by PowerSave.level.collectAsStateWithLifecycle()
    val chromeBlurEnabled = LocalChromeBlurEnabled.current
    val isLowRam =
        remember(context) {
            (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.isLowRamDevice == true
        }
    return chromeBlurEnabled &&
        VibraBlurPolicy.shouldUseRealBlur(
            sdkInt = Build.VERSION.SDK_INT,
            reducedMotion = animationsDisabled,
            isLowRamDevice = isLowRam,
            powerSaveActive = powerSave != PowerSaveLevel.OFF,
        )
}

/**
 * Unified real-time Haze 2.0.1 glass surface for foreground chrome elements
 * (Dock pills, TopBar pills, Player controls, Search chips, Modal dialogs, Floating action pills).
 * Automatically sums its [blurRadius] with [LocalVibraBlurStack] so overlapping glass surfaces
 * accumulate blur depth in ONE hardware pass (`HazePerformanceMode.Performance`, 0.5x linear).
 * Never apply this to scrolling list/grid items (`LazyColumn`/`LazyGrid`/`HorizontalPager`).
 */
fun Modifier.vibraGlassSurface(
    shape: Shape,
    blurRadius: Dp = VibraBlurTokens.SurfaceBlur,
    tint: Color = VibraNoir.Surface,
    fallbackTint: Color = VibraNoir.SurfaceFallback,
    strokeColor: Color = VibraNoir.SurfaceStroke,
    enabled: Boolean = true,
    backgroundColor: Color? = null,
    performanceMode: HazePerformanceMode = HazePerformanceMode.Performance,
): Modifier =
    composed {
        val hazeState = LocalVibraHazeState.current
        val stack = LocalVibraBlurStack.current
        val realBlur = rememberRealBlurEnabled() && enabled && hazeState != null
        val effectiveBlur = VibraBlurTokens.stackedBlur(stack.accumulatedBlur, blurRadius)
        val effectiveTint = compositeOverlayTint(stack.backdropTint, tint)
        val effectiveFallback = compositeOverlayTint(stack.backdropTint, fallbackTint)
        val effectiveBg = backgroundColor ?: stack.backgroundColor
        val clipped = this.clip(shape)
        val surfaceMod =
            if (hazeState != null && enabled) {
                val style =
                    remember(realBlur, effectiveBlur, effectiveTint, effectiveFallback, effectiveBg) {
                        HazeBlurStyle {
                            blurEnabled(realBlur)
                            blurRadius(effectiveBlur)
                            noiseFactor(0f)
                            backgroundColor(effectiveBg)
                            colorEffects(listOf(HazeColorEffect.tint(effectiveTint)))
                            fallbackColorEffect(HazeColorEffect.tint(effectiveFallback))
                        }
                    }
                clipped.hazeBlur(
                    input = HazeInput.Sources(hazeState),
                    style = style,
                    performanceMode = performanceMode,
                )
            } else {
                clipped.background(effectiveFallback, shape)
            }
        if (strokeColor.alpha > 0f) {
            surfaceMod.border(1.dp, strokeColor, shape)
        } else {
            surfaceMod
        }
    }

/**
 * Zero-blur translucent Noir glass card for short/fixed cards (Home Bento, Settings groups,
 * QuickStatistics, Recent searches). Sits over cached pre-blurred headers or #171717 at 0 GPU blur cost.
 */
fun Modifier.vibraGlassCard(
    shape: Shape? = null,
    fill: Color = VibraNoir.Surface,
    stroke: Color = VibraNoir.SurfaceStroke,
): Modifier =
    composed {
        val resolvedShape = shape ?: LocalVibraRadii.current.glassCardShape
        this
            .clip(resolvedShape)
            .background(fill, resolvedShape)
            .border(1.dp, stroke, resolvedShape)
    }

/**
 * Convenience container for small fixed glass groups (Settings groups, Home small blocks).
 */
@Composable
fun VibraGlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = LocalVibraRadii.current.glassCardShape,
    fill: Color = VibraNoir.Surface,
    stroke: Color = VibraNoir.SurfaceStroke,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier.vibraGlassCard(shape = shape, fill = fill, stroke = stroke),
        content = content,
    )
}

/**
 * Virtualized grouped glass item for LazyColumn lists of arbitrary length (playlists, albums,
 * liked songs, search results). Preserves full LazyColumn recycling with 22 dp outer corners
 * on First/Last/Single and clean 1 dp perimeter stroke without double inner borders.
 */
fun Modifier.vibraGroupedGlassItem(
    position: GroupedItemPosition,
    radius: Dp? = null,
    fill: Color = VibraNoir.Surface,
    stroke: Color = VibraNoir.SurfaceStroke,
    showTopHairline: Boolean = position == GroupedItemPosition.Middle || position == GroupedItemPosition.Last,
): Modifier =
    composed {
        val backingActive = LocalVirtualizedGlassBackingActive.current
        val r = radius ?: LocalVibraRadii.current.glassCard
        val itemShape =
            remember(position, r) {
                when (position) {
                    GroupedItemPosition.Single -> RoundedCornerShape(r)
                    GroupedItemPosition.First -> RoundedCornerShape(topStart = r, topEnd = r)
                    GroupedItemPosition.Middle -> RoundedCornerShape(0.dp)
                    GroupedItemPosition.Last -> RoundedCornerShape(bottomStart = r, bottomEnd = r)
                }
            }
        if (backingActive) {
            if (!showTopHairline) {
                this.clip(itemShape)
            } else {
                this
                    .clip(itemShape)
                    .drawWithCache {
                        val strokePx = 1.dp.toPx()
                        onDrawWithContent {
                            drawContent()
                            drawLine(
                                color = VibraNoir.HairlineDivider,
                                start = Offset(16.dp.toPx(), 0f),
                                end = Offset(size.width - 16.dp.toPx(), 0f),
                                strokeWidth = strokePx,
                            )
                        }
                    }
            }
        } else {
        this
            .clip(itemShape)
            .background(fill)
            .drawWithCache {
                val strokePx = 1.dp.toPx()
                val half = strokePx / 2f
                val rPx = r.toPx().coerceAtMost(minOf(size.width, size.height) / 2f)
                val arcR = (rPx - half).coerceAtLeast(0f)
                val d = arcR * 2f
                val borderPath =
                    Path().apply {
                        when (position) {
                            GroupedItemPosition.Single -> {
                                addRoundRect(
                                    RoundRect(
                                        left = half,
                                        top = half,
                                        right = size.width - half,
                                        bottom = size.height - half,
                                        cornerRadius = CornerRadius(arcR, arcR),
                                    ),
                                )
                            }

                            GroupedItemPosition.First -> {
                                moveTo(half, size.height)
                                lineTo(half, half + arcR)
                                if (arcR > 0f) {
                                    arcTo(
                                        rect = androidx.compose.ui.geometry.Rect(half, half, half + d, half + d),
                                        startAngleDegrees = 180f,
                                        sweepAngleDegrees = 90f,
                                        forceMoveTo = false,
                                    )
                                }
                                lineTo(size.width - half - arcR, half)
                                if (arcR > 0f) {
                                    arcTo(
                                        rect =
                                            androidx.compose.ui.geometry.Rect(
                                                size.width - half - d,
                                                half,
                                                size.width - half,
                                                half + d,
                                            ),
                                        startAngleDegrees = 270f,
                                        sweepAngleDegrees = 90f,
                                        forceMoveTo = false,
                                    )
                                }
                                lineTo(size.width - half, size.height)
                            }

                            GroupedItemPosition.Middle -> {
                                moveTo(half, 0f)
                                lineTo(half, size.height)
                                moveTo(size.width - half, 0f)
                                lineTo(size.width - half, size.height)
                            }

                            GroupedItemPosition.Last -> {
                                moveTo(size.width - half, 0f)
                                lineTo(size.width - half, size.height - half - arcR)
                                if (arcR > 0f) {
                                    arcTo(
                                        rect =
                                            androidx.compose.ui.geometry.Rect(
                                                size.width - half - d,
                                                size.height - half - d,
                                                size.width - half,
                                                size.height - half,
                                            ),
                                        startAngleDegrees = 0f,
                                        sweepAngleDegrees = 90f,
                                        forceMoveTo = false,
                                    )
                                }
                                lineTo(half + arcR, size.height - half)
                                if (arcR > 0f) {
                                    arcTo(
                                        rect =
                                            androidx.compose.ui.geometry.Rect(
                                                half,
                                                size.height - half - d,
                                                half + d,
                                                size.height - half,
                                            ),
                                        startAngleDegrees = 90f,
                                        sweepAngleDegrees = 90f,
                                        forceMoveTo = false,
                                    )
                                }
                                lineTo(half, 0f)
                            }
                        }
                    }
                onDrawWithContent {
                    drawContent()
                    if (showTopHairline) {
                        drawLine(
                            color = VibraNoir.HairlineDivider,
                            start = Offset(16.dp.toPx(), 0f),
                            end = Offset(size.width - 16.dp.toPx(), 0f),
                            strokeWidth = strokePx,
                        )
                    }
                    drawPath(
                        path = borderPath,
                        color = stroke,
                        style = Stroke(width = strokePx),
                    )
                }
            }
        }
    }

/** Helper to emit a virtualized grouped glass list inside any LazyColumn. */
inline fun <T> LazyListScope.vibraGlassItems(
    items: List<T>,
    noinline key: ((index: Int, item: T) -> Any)? = null,
    noinline contentType: (index: Int, item: T) -> Any? = { _, _ -> "vibra_glass_row" },
    crossinline itemContent: @Composable LazyItemScope.(index: Int, item: T, position: GroupedItemPosition) -> Unit,
) {
    val count = items.size
    itemsIndexed(
        items = items,
        key = key,
        contentType = { index, item ->
            VibraGlassItemContentType(
                position = GroupedItemPosition.of(index, count),
                inner = contentType(index, item),
            )
        },
    ) { index, item ->
        itemContent(index, item, GroupedItemPosition.of(index, count))
    }
}

private data class OuterShadowCacheKey(
    val widthQ: Int,
    val heightQ: Int,
    val cornerQ: Int,
    val elevation: VibraElevation,
)

private val OuterShadowBitmapCache = LruCache<OuterShadowCacheKey, Bitmap>(24)
private val OuterShadowDrawPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)

private fun getOrBakeOuterShadowBitmap(
    outline: Outline,
    widthPx: Float,
    heightPx: Float,
    elevation: VibraElevation,
    blurPx: Float,
    offsetYPx: Float,
    alpha: Float,
): Pair<Bitmap, android.graphics.RectF>? {
    if (widthPx < 2f || heightPx < 2f) return null
    val cornerPx =
        when (outline) {
            is Outline.Rectangle -> 0f
            is Outline.Rounded -> outline.roundRect.topLeftCornerRadius.x
            is Outline.Generic -> return null
        }
    val padPx = ceil(blurPx * 1.55f).toInt().coerceAtLeast(2)
    val padBottomPx = padPx + ceil(abs(offsetYPx)).toInt()
    val dstRect =
        android.graphics.RectF(
            -padPx.toFloat(),
            -padPx.toFloat(),
            widthPx + padPx.toFloat(),
            heightPx + padBottomPx.toFloat(),
        )
    val key =
        OuterShadowCacheKey(
            widthQ = (widthPx / 2f).roundToInt(),
            heightQ = (heightPx / 2f).roundToInt(),
            cornerQ = (cornerPx / 2f).roundToInt(),
            elevation = elevation,
        )
    OuterShadowBitmapCache.get(key)?.let { cached ->
        if (!cached.isRecycled) return cached to dstRect
    }

    // Half-resolution cached shadow texture (25% pixels, bilinear filtered): visually identical
    // to live 20–30 dp BlurMaskFilter while eliminating per-frame clipOutPath stencil passes.
    val scale = 0.5f
    val totalW = widthPx + padPx * 2f
    val totalH = heightPx + padPx + padBottomPx
    val bmpW = ceil(totalW * scale).toInt().coerceIn(4, 1024)
    val bmpH = ceil(totalH * scale).toInt().coerceIn(4, 1024)
    val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    canvas.scale(scale, scale)
    canvas.translate(padPx.toFloat(), padPx.toFloat())

    val path =
        android.graphics.Path().apply {
            when (outline) {
                is Outline.Rectangle ->
                    addRect(outline.rect.left, outline.rect.top, outline.rect.right, outline.rect.bottom, android.graphics.Path.Direction.CW)
                is Outline.Rounded -> {
                    val rr = outline.roundRect
                    addRoundRect(
                        rr.left,
                        rr.top,
                        rr.right,
                        rr.bottom,
                        rr.topLeftCornerRadius.x,
                        rr.topLeftCornerRadius.y,
                        android.graphics.Path.Direction.CW,
                    )
                }
                is Outline.Generic -> return null
            }
        }
    val blurPaint =
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.Black.copy(alpha = alpha).toArgb()
            maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
        }
    canvas.save()
    canvas.translate(0f, offsetYPx)
    canvas.drawPath(path, blurPaint)
    canvas.restore()

    // Punch out the unshifted glass interior cleanly so shadow NEVER bleeds inside translucent glass.
    val clearPaint =
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        }
    canvas.drawPath(path, clearPaint)

    OuterShadowBitmapCache.put(key, bitmap)
    return bitmap to dstRect
}

/**
 * Hardware-safe OUTER shadow for translucent glass surfaces.
 * Never bleeds through semi-transparent glass fills!
 * Bakes the exact outer BlurMaskFilter + interior cutout ONCE into a cached half-res texture
 * (1 textured quad per frame, zero per-frame BlurMaskFilter or clipOutPath stencil passes).
 */
fun Modifier.vibraOuterShadow(
    elevation: VibraElevation,
    shape: Shape,
    isMorphing: Boolean = false,
): Modifier =
    composed {
        if (elevation == VibraElevation.None || elevation == VibraElevation.Level1) return@composed this
        val powerSave by PowerSave.level.collectAsStateWithLifecycle()
        val canUseBakedShadow =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                powerSave == PowerSaveLevel.OFF &&
                !isMorphing
        val spec =
            remember(elevation) {
                when (elevation) {
                    VibraElevation.Level2 -> ShadowSpec(offsetY = 2.dp, blur = 20.dp, alpha = 0.25f)
                    VibraElevation.Level3 -> ShadowSpec(offsetY = 4.dp, blur = 20.dp, alpha = 0.55f)
                    VibraElevation.Level4 -> ShadowSpec(offsetY = 12.dp, blur = 30.dp, alpha = 0.50f)
                    else -> ShadowSpec(0.dp, 0.dp, 0f)
                }
            }
        this.drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val blurPx = spec.blur.toPx().coerceAtLeast(1f)
            val offsetYPx = spec.offsetY.toPx()
            val baked =
                if (canUseBakedShadow) {
                    getOrBakeOuterShadowBitmap(
                        outline = outline,
                        widthPx = size.width,
                        heightPx = size.height,
                        elevation = elevation,
                        blurPx = blurPx,
                        offsetYPx = offsetYPx,
                        alpha = spec.alpha,
                    )
                } else {
                    null
                }
            onDrawWithContent {
                if (baked != null && !baked.first.isRecycled) {
                    drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.drawBitmap(baked.first, null, baked.second, OuterShadowDrawPaint)
                    }
                } else {
                    drawSoftAmbientFallback(outline, offsetYPx, blurPx, spec.alpha * 0.45f)
                }
                drawContent()
            }
        }
    }

@Immutable
private data class ShadowSpec(
    val offsetY: Dp,
    val blur: Dp,
    val alpha: Float,
)

private fun DrawScope.drawSoftAmbientFallback(
    outline: Outline,
    offsetYPx: Float,
    blurPx: Float,
    alpha: Float,
) {
    val rect =
        when (outline) {
            is Outline.Rectangle -> outline.rect
            is Outline.Rounded -> androidx.compose.ui.geometry.Rect(outline.roundRect.left, outline.roundRect.top, outline.roundRect.right, outline.roundRect.bottom)
            is Outline.Generic -> outline.path.getBounds()
        }
    drawRoundRect(
        brush =
            Brush.verticalGradient(
                colors = listOf(Color.Black.copy(alpha = alpha), Color.Transparent),
                startY = rect.bottom - 2f,
                endY = rect.bottom + offsetYPx + blurPx * 0.6f,
            ),
        topLeft = Offset(rect.left + 4f, rect.bottom - 4f),
        size = Size((rect.width - 8f).coerceAtLeast(0f), offsetYPx + blurPx * 0.6f),
    )
}

/**
 * Masked 15 dp hardware edge blur + soft #171717 fade at top or bottom viewport edges.
 * Uses Skia's native downsampled RenderEffect blur + DstIn mask inside the RenderEffect chain
 * (5–10× faster than AGSL progressive RuntimeShader, zero extra Offscreen FBO), and completely
 * skips mounting Haze while [visibilityAlpha] is effectively invisible (0f).
 */
@Composable
fun VibraEdgeFade(
    edge: EdgePosition,
    height: Dp,
    modifier: Modifier = Modifier,
    backColor: Color = VibraNoir.Back,
    visibilityAlpha: (() -> Float)? = null,
) {
    val isVisible by
        remember(visibilityAlpha) {
            derivedStateOf { (visibilityAlpha?.invoke() ?: 1f) > 0.005f }
        }
    if (!isVisible) return

    val hazeState = LocalVibraHazeState.current
    val realBlur = rememberRealBlurEnabled() && hazeState != null
    val gradient =
        remember(edge, backColor) {
            when (edge) {
                EdgePosition.Top ->
                    Brush.verticalGradient(
                        0.00f to backColor.copy(alpha = 0.78f),
                        0.42f to backColor.copy(alpha = 0.54f),
                        0.70f to backColor.copy(alpha = 0.18f),
                        1.00f to Color.Transparent,
                    )

                EdgePosition.Bottom ->
                    Brush.verticalGradient(
                        0.00f to Color.Transparent,
                        0.30f to backColor.copy(alpha = 0.18f),
                        0.58f to backColor.copy(alpha = 0.54f),
                        1.00f to backColor.copy(alpha = 0.78f),
                    )
            }
        }
    // 6-stop alpha mask applied directly inside Haze's RenderEffect chain:
    // - Mirrored symmetrically between Top and Bottom so the dock edge fade matches the top bar's
    //   progressive blur ramp and dissolves strictly to 0.0f before the Box edge.
    val alphaMask =
        remember(edge) {
            when (edge) {
                EdgePosition.Top ->
                    Brush.verticalGradient(
                        0.00f to Color.White,
                        0.46f to Color.White,
                        0.62f to Color.White.copy(alpha = 0.72f),
                        0.78f to Color.White.copy(alpha = 0.26f),
                        0.90f to Color.White.copy(alpha = 0.04f),
                        1.00f to Color.Transparent,
                    )

                EdgePosition.Bottom ->
                    Brush.verticalGradient(
                        0.00f to Color.Transparent,
                        0.10f to Color.White.copy(alpha = 0.04f),
                        0.22f to Color.White.copy(alpha = 0.26f),
                        0.38f to Color.White.copy(alpha = 0.72f),
                        0.54f to Color.White,
                        1.00f to Color.White,
                    )
            }
        }
    val blurMod =
        if (hazeState != null && realBlur) {
            val radius = VibraBlurTokens.EdgeFadeBlur
            val style =
                remember(edge, alphaMask, backColor, radius) {
                    HazeBlurStyle {
                        blurEnabled(true)
                        blurRadius(radius)
                        noiseFactor(0f)
                        backgroundColor(backColor)
                        mask(alphaMask)
                    }
                }
            Modifier.hazeBlur(
                input = HazeInput.Sources(hazeState),
                style = style,
                performanceMode = HazePerformanceMode.Performance,
            )
        } else {
            Modifier
        }
    val alphaMod =
        if (visibilityAlpha != null) {
            Modifier.graphicsLayer { alpha = visibilityAlpha().coerceIn(0f, 1f) }
        } else {
            Modifier
        }
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(height)
                .then(alphaMod)
                .then(blurMod)
                .background(gradient),
    )
}

enum class EdgePosition { Top, Bottom }
