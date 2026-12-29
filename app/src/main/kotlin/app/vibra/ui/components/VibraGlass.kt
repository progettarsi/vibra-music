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
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.invalidateMeasurement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vibra.power.PowerSave
import app.vibra.power.PowerSaveLevel
import app.vibra.ui.theme.LocalVibraColors
import app.vibra.ui.theme.LocalVibraContentSurfaceTint
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.LocalVibraShapes
import app.vibra.ui.theme.SmoothCornerShape
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraShapes
import app.vibra.ui.theme.VibraTheme
import app.vibra.ui.theme.extractCornerRadiiPx
import app.vibra.ui.theme.resolveContentGlassColor
import app.vibra.ui.theme.resolveContentGlassStroke
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import app.vibra.ui.motion.rememberReducedMotion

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
val LocalChromeBlurEnabled = compositionLocalOf { true }

/**
 * Hardware/policy eligibility for real-time GPU blur (SDK >= 31, animations enabled, non-low-RAM,
 * PowerSave OFF). Provided once at root by [app.vibra.ui.shell.VibraAppShell] so leaf glass
 * surfaces avoid redundant `PowerSave.level` collections and `ActivityManager` lookups.
 */
val LocalRealBlurHardwareAllowed = compositionLocalOf<Boolean?> { null }

/**
 * Single source of truth for all background blur radii and stacked blur summation (DESIGN.md §7).
 * Never hardcode blur radii in individual components — always reference these tokens.
 */
object VibraBlurTokens {
    /** Standard foreground glass surface blur (Figma "Superfici/Vetro"). */
    val SurfaceBlur: Dp = 20.dp

    /** Stronger standalone blur for the floating Dock over the bottom backColor gradient (32 dp). */
    val DockBlur: Dp = 32.dp

    /** Infinite-scroll top & bottom edge blur (Figma "Superfici/Sfumatura bordi"). */
    val EdgeFadeBlur: Dp = 15.dp

    /** Unified top edge-fade reach below status bar (58 dp TopBar + 38 dp soft feather). */
    val TopEdgeFadeReach: Dp = 96.dp

    /** Modal / confirmation overlay scrim blur (DESIGN.md §7). */
    val OverlayScrimBlur: Dp = 14.dp

    /** Full-screen Search overlay backdrop blur. */
    val SearchBackdropBlur: Dp = 20.dp

    /**
     * Stronger frosted blur for Search overlay surfaces (cards, category pills, result sections)
     * so Search floats with crisp separation over the darkened backdrop while staying <= MaxStackedBlur
     * and using 4x downscale (0.00 ms/frame on frozen searchBackdropBlur).
     */
    val SearchSurfaceBlur: Dp = 36.dp

    /** Upper cap for stacked surfaces so single-pass Skia hardware blur stays 120 Hz fast. */
    val MaxStackedBlur: Dp = 44.dp

    /**
     * Calibrated 128x128 TPDF monochrome micro-grain overlay alpha for dark VibraNoir glass
     * surfaces in tier [VibraBlurTier.HIGH] (eliminates 8-bit OLED banding while keeping #171717
     * luma shift < 0.35 RGB levels).
     */
    const val SurfaceGrainAlpha: Float = 0.018f

    /** Slightly richer tactile micro-grain for frosted content-page glass cards and grouped surfaces. */
    const val ContentGrainAlpha: Float = 0.024f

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

val LocalVibraBlurStack = compositionLocalOf { VibraBlurStackContext() }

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
    Soft,   // Ultra-soft ambient shadow (14% opacity) for hero glass buttons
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

    for (i in visibleItems.indices) {
        val item = visibleItems[i]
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

private class VisibleGlassRunsCache {
    private var lastLayoutInfo: androidx.compose.foundation.lazy.LazyListLayoutInfo? = null
    private var lastFirstIndex: Int = -1
    private var lastFirstOffset: Int = -1
    private var lastRuns: List<VirtualizedGlassRunBounds> = emptyList()

    fun get(listState: LazyListState): List<VirtualizedGlassRunBounds> {
        val info = listState.layoutInfo
        val firstIdx = listState.firstVisibleItemIndex
        val firstOff = listState.firstVisibleItemScrollOffset
        if (info === lastLayoutInfo && firstIdx == lastFirstIndex && firstOff == lastFirstOffset) {
            return lastRuns
        }
        val computed = computeVisibleGlassRuns(info.visibleItemsInfo)
        lastLayoutInfo = info
        lastFirstIndex = firstIdx
        lastFirstOffset = firstOff
        lastRuns = computed
        return computed
    }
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
    cornerRadius: Dp = LocalVibraRadii.current.glassCard,
) {
    val runsCache = remember(listState) { VisibleGlassRunsCache() }
    val runMetas by remember(listState, runsCache) {
        derivedStateOf {
            runsCache.get(listState).mapIndexed { idx, run ->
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

    Box(modifier = modifier.clearAndSetSemantics { }) {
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
                            val runs = runsCache.get(listState)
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
                            role = VibraGlassRole.Content,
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

    /**
     * Pure JVM-testable binary render-mode resolver ([VibraRenderMode.FULL] vs [VibraRenderMode.LITE]).
     * Never reads `Build.*` directly so unit tests can exercise every device profile deterministically.
     *
     * - Hardware floor: API < 31 always resolves to [VibraRenderMode.LITE] (no native `RenderEffect`).
     * - Explicit [VibraRenderModePreference.LITE] always resolves to [VibraRenderMode.LITE].
     * - Explicit [VibraRenderModePreference.FULL] enables [VibraRenderMode.FULL] on API 31+ unless
     *   [reducedMotion] is active.
     * - [VibraRenderModePreference.AUTO] enables [VibraRenderMode.FULL] when hardware guards are clear
     *   and [probeDowngraded] is `false`, otherwise drops cleanly to [VibraRenderMode.LITE].
     */
    fun resolveRenderMode(
        sdkInt: Int,
        reducedMotion: Boolean,
        isLowRamDevice: Boolean,
        powerSaveActive: Boolean,
        probeDowngraded: Boolean = false,
        preference: VibraRenderModePreference = VibraRenderModePreference.AUTO,
    ): VibraRenderMode {
        if (sdkInt < Build.VERSION_CODES.S || reducedMotion) {
            return VibraRenderMode.LITE
        }
        return when (preference) {
            VibraRenderModePreference.LITE -> VibraRenderMode.LITE
            VibraRenderModePreference.FULL -> VibraRenderMode.FULL
            VibraRenderModePreference.AUTO ->
                if (!isLowRamDevice && !powerSaveActive && !probeDowngraded) {
                    VibraRenderMode.FULL
                } else {
                    VibraRenderMode.LITE
                }
        }
    }

    /** Convenience resolver reading current Android SDK through guarded helpers. */
    fun resolveDeviceRenderMode(
        reducedMotion: Boolean,
        isLowRamDevice: Boolean,
        powerSaveActive: Boolean,
        probeDowngraded: Boolean = false,
        preference: VibraRenderModePreference = VibraRenderModePreference.AUTO,
    ): VibraRenderMode =
        resolveRenderMode(
            sdkInt = Build.VERSION.SDK_INT,
            reducedMotion = reducedMotion,
            isLowRamDevice = isLowRamDevice,
            powerSaveActive = powerSaveActive,
            probeDowngraded = probeDowngraded,
            preference = preference,
        )

    /**
     * Legacy compatibility adapter mapping onto the binary [VibraRenderMode] boundary:
     * returns [VibraBlurTier.HIGH] for [VibraRenderMode.FULL] and [VibraBlurTier.OFF] for [VibraRenderMode.LITE].
     */
    fun resolveTier(
        sdkInt: Int,
        reducedMotion: Boolean,
        isLowRamDevice: Boolean,
        powerSaveActive: Boolean,
        @Suppress("UNUSED_PARAMETER") mediaPerformanceClass: Int = 0,
        @Suppress("UNUSED_PARAMETER") socModel: String = "",
        probeDowngraded: Boolean = false,
    ): VibraBlurTier =
        resolveRenderMode(
            sdkInt = sdkInt,
            reducedMotion = reducedMotion,
            isLowRamDevice = isLowRamDevice,
            powerSaveActive = powerSaveActive,
            probeDowngraded = probeDowngraded,
        ).toLegacyBlurTier()

    /** Legacy convenience resolver delegating to [resolveDeviceRenderMode]. */
    fun resolveDeviceTier(
        reducedMotion: Boolean,
        isLowRamDevice: Boolean,
        powerSaveActive: Boolean,
        probeDowngraded: Boolean = false,
    ): VibraBlurTier =
        resolveDeviceRenderMode(
            reducedMotion = reducedMotion,
            isLowRamDevice = isLowRamDevice,
            powerSaveActive = powerSaveActive,
            probeDowngraded = probeDowngraded,
        ).toLegacyBlurTier()
}

@Composable
fun rememberVibraRenderMode(): VibraRenderMode {
    LocalVibraRenderMode.current?.let { return it }
    LocalVibraBlurTier.current?.let { return it.toRenderMode() }
    LocalRealBlurHardwareAllowed.current?.let { allowed ->
        return if (allowed) VibraRenderMode.FULL else VibraRenderMode.LITE
    }
    val context = LocalContext.current
    val animationsDisabled = rememberReducedMotion()
    val powerSave by PowerSave.level.collectAsStateWithLifecycle()
    val isLowRam =
        remember(context) {
            (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.isLowRamDevice == true
        }
    return VibraBlurPolicy.resolveDeviceRenderMode(
        reducedMotion = animationsDisabled,
        isLowRamDevice = isLowRam,
        powerSaveActive = powerSave != PowerSaveLevel.OFF,
    )
}

@Composable
fun rememberVibraBlurTier(): VibraBlurTier = rememberVibraRenderMode().toLegacyBlurTier()

@Composable
fun rememberRealBlurEnabled(): Boolean = rememberVibraRenderMode() == VibraRenderMode.FULL

/** Visual role selecting between app chrome glass (TopBar/Dock/Dialog) and vibrant frosted content glass. */
enum class VibraGlassRole { Chrome, Content }

private fun resolveContentSurfaceStroke(
    requestedStroke: Color,
    vibraColors: app.vibra.ui.theme.VibraColors,
    screenTint: Color,
): Color =
    when {
        requestedStroke == Color.Unspecified ->
            resolveContentGlassStroke(vibraColors.surfaceStroke, screenTint)
        requestedStroke == VibraNoir.SurfaceStroke || requestedStroke == vibraColors.surfaceStroke ->
            resolveContentGlassStroke(
                if (vibraColors.surfaceStroke.alpha == 0f) Color.Transparent else requestedStroke,
                screenTint,
            )
        else -> requestedStroke
    }

/**
 * Unified real-time Haze 2.0.1 glass surface for foreground chrome elements
 * (Dock pills, TopBar pills, Player controls, Search chips, Modal dialogs, Floating action pills)
 * and content-page glass surfaces ([VibraGlassRole.Content]).
 * Automatically sums its [blurRadius] with [LocalVibraBlurStack] so overlapping glass surfaces
 * accumulate blur depth in ONE hardware pass (`HazePerformanceMode.Performance`, 0.5x linear).
 * Never apply this to scrolling list/grid items (`LazyColumn`/`LazyGrid`/`HorizontalPager`).
 */
fun Modifier.vibraGlassSurface(
    shape: Shape,
    blurRadius: Dp = VibraBlurTokens.SurfaceBlur,
    tint: Color = Color.Unspecified,
    fallbackTint: Color = Color.Unspecified,
    strokeColor: Color = Color.Unspecified,
    enabled: Boolean = true,
    backgroundColor: Color? = null,
    performanceMode: HazePerformanceMode = HazePerformanceMode.Performance,
    role: VibraGlassRole = VibraGlassRole.Chrome,
): Modifier =
    composed {
        val vibraColors = VibraTheme.colors
        val rawStroke =
            when {
                strokeColor == Color.Unspecified -> vibraColors.surfaceStroke
                vibraColors.surfaceStroke.alpha == 0f && strokeColor == VibraNoir.SurfaceStroke -> Color.Transparent
                else -> strokeColor
            }
        val resolvedTint: Color
        val resolvedFallback: Color
        val resolvedStroke: Color
        val vibrancy: VibraBlurVibrancy
        val grainToken: Float
        if (role == VibraGlassRole.Content) {
            val screenTint = LocalVibraContentSurfaceTint.current
            val baseTint = if (tint == Color.Unspecified) vibraColors.contentGlassTint else tint
            val baseFallback = if (fallbackTint == Color.Unspecified) vibraColors.contentGlassFallback else fallbackTint
            resolvedTint = resolveContentGlassColor(baseTint, screenTint)
            resolvedFallback = resolveContentGlassColor(baseFallback, screenTint)
            resolvedStroke = resolveContentSurfaceStroke(strokeColor, vibraColors, screenTint)
            vibrancy = VibraBlurVibrancy.Content
            grainToken = VibraBlurTokens.ContentGrainAlpha
        } else {
            resolvedTint = if (tint == Color.Unspecified) vibraColors.surface else tint
            resolvedFallback = if (fallbackTint == Color.Unspecified) vibraColors.surfaceFallback else fallbackTint
            resolvedStroke = rawStroke
            vibrancy = VibraBlurVibrancy.Standard
            grainToken = VibraBlurTokens.SurfaceGrainAlpha
        }
        val sharedBlur = LocalVibraSharedBlur.current
        val hazeState = LocalVibraHazeState.current
        val stack = LocalVibraBlurStack.current
        val renderMode = rememberVibraRenderMode()
        val chromeBlurEnabled = LocalChromeBlurEnabled.current
        val realBlur =
            renderMode == VibraRenderMode.FULL &&
                chromeBlurEnabled &&
                enabled &&
                (sharedBlur != null || hazeState != null)
        val grainAlpha =
            if (renderMode == VibraRenderMode.FULL && chromeBlurEnabled) {
                grainToken
            } else {
                0f
            }
        val effectiveBlur = VibraBlurTokens.stackedBlur(stack.accumulatedBlur, blurRadius)
        val effectiveTint = compositeOverlayTint(stack.backdropTint, resolvedTint)
        val effectiveFallback = compositeOverlayTint(stack.backdropTint, resolvedFallback)
        val effectiveBg = backgroundColor ?: stack.backgroundColor
        val clipped = this.clip(shape)
        val surfaceMod =
            when {
                realBlur && sharedBlur != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                    clipped.vibraSharedBlurSample(
                        layer = sharedBlur,
                        blurRadius = effectiveBlur,
                        tint = effectiveTint,
                        backgroundColor = effectiveBg,
                        fallbackTint = effectiveFallback,
                        grainAlpha = grainAlpha,
                        vibrancy = vibrancy,
                    )

                realBlur && hazeState != null -> {
                    val style =
                        remember(effectiveBlur, effectiveTint, effectiveFallback, effectiveBg) {
                            HazeBlurStyle {
                                blurEnabled(true)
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
                }

                else -> clipped.background(effectiveFallback, shape)
            }
        if (resolvedStroke.alpha > 0f) {
            surfaceMod.border(1.dp, resolvedStroke, shape)
        } else {
            surfaceMod
        }
    }

/**
 * Frosted glass card for content blocks (Home Bento, Settings groups, QuickStatistics, Profile/Mood cards).
 * When [enableSharedBlur] is `true` and an ancestor [LocalVibraSharedBlur] is active on API 31+ in
 * [VibraRenderMode.FULL], samples the shared single-pass backdrop blur with [VibraBlurVibrancy.Content]
 * (0 extra blur passes, never falls back to per-card `hazeBlur`). Otherwise renders a harmonized
 * frosted fallback surface at 0 GPU blur cost.
 */
fun Modifier.vibraGlassCard(
    shape: Shape? = null,
    fill: Color = Color.Unspecified,
    stroke: Color = Color.Unspecified,
    strokeWidth: Dp = 1.dp,
    enableSharedBlur: Boolean = (fill == Color.Unspecified),
): Modifier {
    if (!enableSharedBlur) {
        return this
            .then(VibraGlassCardClipElement(shape))
            .then(VibraGlassCardDrawElement(shape, fill, stroke, strokeWidth))
    }
    return composed {
        val sharedBlur = LocalVibraSharedBlur.current
        val renderMode = rememberVibraRenderMode()
        val chromeBlurEnabled = LocalChromeBlurEnabled.current
        if (sharedBlur != null &&
            renderMode == VibraRenderMode.FULL &&
            chromeBlurEnabled &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        ) {
            val vibraColors = VibraTheme.colors
            val screenTint = LocalVibraContentSurfaceTint.current
            val resolvedShape = shape ?: LocalVibraShapes.current.large
            val baseTint = if (fill == Color.Unspecified) vibraColors.contentGlassTint else fill
            val baseFallback = if (fill == Color.Unspecified) vibraColors.contentGlassFallback else fill
            val resolvedTint = resolveContentGlassColor(baseTint, screenTint)
            val resolvedFallback = resolveContentGlassColor(baseFallback, screenTint)
            val resolvedStroke = resolveContentSurfaceStroke(stroke, vibraColors, screenTint)
            val stack = LocalVibraBlurStack.current
            val effectiveBlur = VibraBlurTokens.stackedBlur(stack.accumulatedBlur, VibraBlurTokens.SurfaceBlur)
            val effectiveTint = compositeOverlayTint(stack.backdropTint, resolvedTint)
            val effectiveFallback = compositeOverlayTint(stack.backdropTint, resolvedFallback)
            val sampled =
                this
                    .clip(resolvedShape)
                    .vibraSharedBlurSample(
                        layer = sharedBlur,
                        blurRadius = effectiveBlur,
                        tint = effectiveTint,
                        backgroundColor = stack.backgroundColor,
                        fallbackTint = effectiveFallback,
                        grainAlpha = VibraBlurTokens.ContentGrainAlpha,
                        vibrancy = VibraBlurVibrancy.Content,
                    )
            if (strokeWidth > 0.dp && resolvedStroke.alpha > 0f) {
                sampled.border(strokeWidth, resolvedStroke, resolvedShape)
            } else {
                sampled
            }
        } else {
            this
                .then(VibraGlassCardClipElement(shape))
                .then(VibraGlassCardDrawElement(shape, fill, stroke, strokeWidth))
        }
    }
}

/**
 * Convenience container for small fixed glass groups (Settings groups, Home small blocks).
 */
@Composable
fun VibraGlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = VibraShapes.Large,
    fill: Color = Color.Unspecified,
    stroke: Color = Color.Unspecified,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier.vibraGlassCard(shape = shape, fill = fill, stroke = stroke),
        content = content,
    )
}

/** Shared hardware-analytic rounded shape for grouped list rows (`Single`/`First`/`Last`) and flat `Middle` rows. */
fun vibraGroupedItemShape(
    position: GroupedItemPosition,
    radius: Dp,
): Shape =
    when (position) {
        GroupedItemPosition.Single -> RoundedCornerShape(radius)
        GroupedItemPosition.First -> RoundedCornerShape(topStart = radius, topEnd = radius)
        GroupedItemPosition.Middle -> RectangleShape
        GroupedItemPosition.Last -> RoundedCornerShape(bottomStart = radius, bottomEnd = radius)
    }

/**
 * Virtualized grouped glass item for LazyColumn lists of arbitrary length (playlists, albums,
 * liked songs, search results). Preserves full LazyColumn recycling with hardware-analytic
 * rounded outer corners on First/Last/Single and clean 1 dp perimeter stroke without double inner borders.
 */
fun Modifier.vibraGroupedGlassItem(
    position: GroupedItemPosition,
    radius: Dp? = null,
    fill: Color = Color.Unspecified,
    stroke: Color = Color.Unspecified,
    showTopHairline: Boolean = position == GroupedItemPosition.Middle || position == GroupedItemPosition.Last,
    enableSharedBlur: Boolean = false,
): Modifier =
    this
        .then(GroupedGlassClipElement(position, radius))
        .then(GroupedGlassDrawElement(position, radius, fill, stroke, showTopHairline, enableSharedBlur))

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

private data class VibraGlassCardClipElement(
    val shape: Shape?,
) : ModifierNodeElement<VibraGlassCardClipNode>() {
    override fun create(): VibraGlassCardClipNode = VibraGlassCardClipNode(shape)

    override fun update(node: VibraGlassCardClipNode) {
        if (node.shape != shape) {
            node.shape = shape
            node.invalidateMeasurement()
        }
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "vibraGlassCardClip"
        properties["shape"] = shape
    }
}

private class VibraGlassCardClipNode(
    var shape: Shape?,
) : LayoutModifierNode,
    CompositionLocalConsumerModifierNode,
    Modifier.Node() {
    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints,
    ): MeasureResult {
        val resolvedShape = shape ?: currentValueOf(LocalVibraShapes).large
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0) {
                clip = true
                this.shape = resolvedShape
            }
        }
    }
}

private data class VibraGlassCardDrawElement(
    val shape: Shape?,
    val fill: Color,
    val stroke: Color,
    val strokeWidth: Dp,
) : ModifierNodeElement<VibraGlassCardDrawNode>() {
    override fun create(): VibraGlassCardDrawNode = VibraGlassCardDrawNode(shape, fill, stroke, strokeWidth)

    override fun update(node: VibraGlassCardDrawNode) {
        if (node.shape != shape || node.fill != fill || node.stroke != stroke || node.strokeWidth != strokeWidth) {
            node.shape = shape
            node.fill = fill
            node.stroke = stroke
            node.strokeWidth = strokeWidth
            node.invalidateDraw()
        }
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "vibraGlassCard"
        properties["shape"] = shape
        properties["fill"] = fill
        properties["stroke"] = stroke
        properties["strokeWidth"] = strokeWidth
    }
}

private class VibraGlassCardDrawNode(
    var shape: Shape?,
    var fill: Color,
    var stroke: Color,
    var strokeWidth: Dp,
) : DrawModifierNode,
    CompositionLocalConsumerModifierNode,
    Modifier.Node() {
    private var cachedSize: Size = Size.Unspecified
    private var cachedLayoutDirection: LayoutDirection? = null
    private var cachedDensity: Float = Float.NaN
    private var cachedShape: Shape? = null
    private var cachedOutline: Outline? = null
    private var cachedStrokePx: Float = Float.NaN
    private var cachedStroke: Stroke? = null
    private var cachedDoubleStroke: Stroke? = null

    private fun resolveStroke(strokePx: Float, doubled: Boolean = false): Stroke {
        if (cachedStrokePx != strokePx || cachedStroke == null || cachedDoubleStroke == null) {
            cachedStrokePx = strokePx
            cachedStroke = Stroke(width = strokePx)
            cachedDoubleStroke = Stroke(width = strokePx * 2f)
        }
        return if (doubled) cachedDoubleStroke!! else cachedStroke!!
    }

    private fun resolveOutline(
        resolvedShape: Shape,
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val current = cachedOutline
        if (current != null &&
            cachedSize == size &&
            cachedLayoutDirection == layoutDirection &&
            cachedDensity == density.density &&
            cachedShape == resolvedShape
        ) {
            return current
        }
        return resolvedShape.createOutline(size, layoutDirection, density).also {
            cachedSize = size
            cachedLayoutDirection = layoutDirection
            cachedDensity = density.density
            cachedShape = resolvedShape
            cachedOutline = it
        }
    }

    override fun ContentDrawScope.draw() {
        val vibraColors = currentValueOf(LocalVibraColors)
        val screenTint = currentValueOf(LocalVibraContentSurfaceTint)
        val resolvedFill =
            if (fill == Color.Unspecified) {
                resolveContentGlassColor(vibraColors.contentGlassFallback, screenTint)
            } else {
                fill
            }
        val resolvedStroke = resolveContentSurfaceStroke(stroke, vibraColors, screenTint)
        val resolvedShape = shape ?: currentValueOf(LocalVibraShapes).large
        val outline = resolveOutline(resolvedShape, size, layoutDirection, this)
        val strokePx = strokeWidth.toPx()
        val drawStroke = strokePx > 0f && resolvedStroke.alpha > 0f

        when (outline) {
            is Outline.Rounded -> {
                val rr = outline.roundRect
                val uniformCorners =
                    rr.topLeftCornerRadius == rr.topRightCornerRadius &&
                        rr.topLeftCornerRadius == rr.bottomRightCornerRadius &&
                        rr.topLeftCornerRadius == rr.bottomLeftCornerRadius
                if (resolvedFill.alpha > 0f) {
                    if (uniformCorners) {
                        drawRoundRect(
                            color = resolvedFill,
                            cornerRadius = rr.topLeftCornerRadius,
                        )
                    } else {
                        drawOutline(outline, color = resolvedFill)
                    }
                }
                drawContent()
                if (drawStroke) {
                    val half = strokePx / 2f
                    if (uniformCorners) {
                        val cr = rr.topLeftCornerRadius
                        drawRoundRect(
                            color = resolvedStroke,
                            topLeft = Offset(half, half),
                            size = Size((size.width - strokePx).coerceAtLeast(0f), (size.height - strokePx).coerceAtLeast(0f)),
                            cornerRadius = CornerRadius((cr.x - half).coerceAtLeast(0f), (cr.y - half).coerceAtLeast(0f)),
                            style = resolveStroke(strokePx),
                        )
                    } else {
                        drawOutline(outline, color = resolvedStroke, style = resolveStroke(strokePx, doubled = true))
                    }
                }
            }

            is Outline.Rectangle -> {
                if (resolvedFill.alpha > 0f) {
                    drawRect(color = resolvedFill)
                }
                drawContent()
                if (drawStroke) {
                    val half = strokePx / 2f
                    drawRect(
                        color = resolvedStroke,
                        topLeft = Offset(half, half),
                        size = Size((size.width - strokePx).coerceAtLeast(0f), (size.height - strokePx).coerceAtLeast(0f)),
                        style = resolveStroke(strokePx),
                    )
                }
            }

            is Outline.Generic -> {
                if (resolvedFill.alpha > 0f) {
                    drawPath(path = outline.path, color = resolvedFill)
                }
                drawContent()
                if (drawStroke) {
                    drawPath(path = outline.path, color = resolvedStroke, style = resolveStroke(strokePx, doubled = true))
                }
            }
        }
    }
}

private data class GroupedGlassClipElement(
    val position: GroupedItemPosition,
    val radius: Dp?,
) : ModifierNodeElement<GroupedGlassClipNode>() {
    override fun create(): GroupedGlassClipNode = GroupedGlassClipNode(position, radius)

    override fun update(node: GroupedGlassClipNode) {
        if (node.position != position || node.radius != radius) {
            node.position = position
            node.radius = radius
            node.invalidateMeasurement()
        }
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "vibraGroupedGlassClip"
        properties["position"] = position
        properties["radius"] = radius
    }
}

private class GroupedGlassClipNode(
    var position: GroupedItemPosition,
    var radius: Dp?,
) : LayoutModifierNode,
    CompositionLocalConsumerModifierNode,
    Modifier.Node() {
    private var cachedShapePos: GroupedItemPosition? = null
    private var cachedShapeRadius: Dp = Dp.Unspecified
    private var cachedItemShape: Shape = RectangleShape

    private fun resolveItemShape(r: Dp): Shape {
        if (cachedShapePos != position || cachedShapeRadius != r) {
            cachedShapePos = position
            cachedShapeRadius = r
            cachedItemShape = vibraGroupedItemShape(position, r)
        }
        return cachedItemShape
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints,
    ): MeasureResult {
        val r = radius ?: currentValueOf(LocalVibraRadii).glassCard
        val itemShape = resolveItemShape(r)
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            if (itemShape === RectangleShape) {
                // Middle rows clip cheaply on the canvas in GroupedGlassDrawNode, avoiding a
                // dedicated hardware RenderNode per scrolling row.
                placeable.place(0, 0)
            } else {
                placeable.placeWithLayer(0, 0) {
                    clip = true
                    shape = itemShape
                }
            }
        }
    }
}

private data class GroupedGlassDrawElement(
    val position: GroupedItemPosition,
    val radius: Dp?,
    val fill: Color,
    val stroke: Color,
    val showTopHairline: Boolean,
    val enableSharedBlur: Boolean,
) : ModifierNodeElement<GroupedGlassDrawNode>() {
    override fun create(): GroupedGlassDrawNode =
        GroupedGlassDrawNode(position, radius, fill, stroke, showTopHairline, enableSharedBlur)

    override fun update(node: GroupedGlassDrawNode) {
        if (node.position != position ||
            node.radius != radius ||
            node.fill != fill ||
            node.stroke != stroke ||
            node.showTopHairline != showTopHairline ||
            node.enableSharedBlur != enableSharedBlur
        ) {
            node.position = position
            node.radius = radius
            node.fill = fill
            node.stroke = stroke
            node.showTopHairline = showTopHairline
            node.enableSharedBlur = enableSharedBlur
            node.invalidateDraw()
        }
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "vibraGroupedGlassItem"
        properties["position"] = position
        properties["radius"] = radius
        properties["showTopHairline"] = showTopHairline
        properties["enableSharedBlur"] = enableSharedBlur
    }
}

private class GroupedGlassDrawNode(
    var position: GroupedItemPosition,
    var radius: Dp?,
    var fill: Color,
    var stroke: Color,
    var showTopHairline: Boolean,
    var enableSharedBlur: Boolean,
) : DrawModifierNode,
    LayoutAwareModifierNode,
    CompositionLocalConsumerModifierNode,
    Modifier.Node() {
    private var selfCoordinates: LayoutCoordinates? = null
    private var lastWindowPos: Offset = Offset.Unspecified
    private var cachedCapSize: Size = Size.Unspecified
    private var cachedCapPos: GroupedItemPosition? = null
    private var cachedCapRadiusPx: Float = Float.NaN
    private var cachedCapStrokePx: Float = Float.NaN
    private var cachedCapPath: Path? = null
    private var cachedGroupStrokePx: Float = Float.NaN
    private var cachedGroupStroke: Stroke? = null

    override fun onPlaced(coordinates: LayoutCoordinates) {
        selfCoordinates = coordinates
        if (!enableSharedBlur) return
        val pos = if (coordinates.isAttached) coordinates.positionInWindow() else Offset.Unspecified
        if (pos != lastWindowPos) {
            lastWindowPos = pos
            invalidateDraw()
        }
    }

    override fun onDetach() {
        selfCoordinates = null
        lastWindowPos = Offset.Unspecified
    }

    private fun resolveGroupStroke(strokePx: Float): Stroke {
        if (cachedGroupStrokePx != strokePx || cachedGroupStroke == null) {
            cachedGroupStrokePx = strokePx
            cachedGroupStroke = Stroke(width = strokePx)
        }
        return cachedGroupStroke!!
    }

    private fun ensureCapPath(
        size: Size,
        pos: GroupedItemPosition,
        rPx: Float,
        strokePx: Float,
        arcR: Float,
        half: Float,
    ): Path? {
        if (cachedCapSize == size &&
            cachedCapPos == pos &&
            cachedCapRadiusPx == rPx &&
            cachedCapStrokePx == strokePx
        ) {
            return cachedCapPath
        }
        val built =
            when (pos) {
                GroupedItemPosition.First ->
                    Path().apply {
                        val right = (size.width - half).coerceAtLeast(half)
                        moveTo(half, size.height)
                        if (arcR > 0.01f) {
                            val d = arcR * 2f
                            lineTo(half, half + arcR)
                            arcTo(Rect(half, half, half + d, half + d), 180f, 90f, forceMoveTo = false)
                            lineTo((right - arcR).coerceAtLeast(half + arcR), half)
                            arcTo(Rect(right - d, half, right, half + d), 270f, 90f, forceMoveTo = false)
                        } else {
                            lineTo(half, half)
                            lineTo(right, half)
                        }
                        lineTo(right, size.height)
                    }

                GroupedItemPosition.Last ->
                    Path().apply {
                        val right = (size.width - half).coerceAtLeast(half)
                        val bottom = (size.height - half).coerceAtLeast(half)
                        moveTo(right, 0f)
                        if (arcR > 0.01f) {
                            val d = arcR * 2f
                            lineTo(right, (bottom - arcR).coerceAtLeast(0f))
                            arcTo(Rect(right - d, bottom - d, right, bottom), 0f, 90f, forceMoveTo = false)
                            lineTo((half + arcR).coerceAtMost(right), bottom)
                            arcTo(Rect(half, bottom - d, half + d, bottom), 90f, 90f, forceMoveTo = false)
                        } else {
                            lineTo(right, bottom)
                            lineTo(half, bottom)
                        }
                        lineTo(half, 0f)
                    }

                GroupedItemPosition.Single, GroupedItemPosition.Middle -> null
            }
        cachedCapSize = size
        cachedCapPos = pos
        cachedCapRadiusPx = rPx
        cachedCapStrokePx = strokePx
        cachedCapPath = built
        return built
    }

    override fun ContentDrawScope.draw() {
        val vibraColors = currentValueOf(LocalVibraColors)
        val hairlineColor = vibraColors.hairlineDivider
        val backingActive = currentValueOf(LocalVirtualizedGlassBackingActive)
        val r = radius ?: currentValueOf(LocalVibraRadii).glassCard
        val strokePx = 1.dp.toPx()

        if (backingActive) {
            if (position == GroupedItemPosition.Middle) {
                clipRect { this@draw.drawContent() }
            } else {
                drawContent()
            }
            if (showTopHairline && hairlineColor.alpha > 0f) {
                val inset = 16.dp.toPx()
                drawLine(
                    color = hairlineColor,
                    start = Offset(inset, 0f),
                    end = Offset(size.width - inset, 0f),
                    strokeWidth = strokePx,
                )
            }
            return
        }

        val screenTint = currentValueOf(LocalVibraContentSurfaceTint)
        val resolvedStroke = resolveContentSurfaceStroke(stroke, vibraColors, screenTint)

        val sharedBlur =
            if (enableSharedBlur && fill == Color.Unspecified && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                currentValueOf(LocalVibraSharedBlur)
            } else {
                null
            }
        val renderMode =
            if (sharedBlur != null) {
                currentValueOf(LocalVibraRenderMode)
                    ?: currentValueOf(LocalVibraBlurTier)?.toRenderMode()
                    ?: currentValueOf(LocalRealBlurHardwareAllowed)?.let { if (it) VibraRenderMode.FULL else VibraRenderMode.LITE }
                    ?: VibraRenderMode.LITE
            } else {
                VibraRenderMode.LITE
            }
        val useSharedBlur =
            sharedBlur != null &&
                renderMode == VibraRenderMode.FULL &&
                currentValueOf(LocalChromeBlurEnabled)

        if (useSharedBlur) {
            // Subscribe draw phase to source redraws and host position shifts (0 recompositions, 0 extra blur passes).
            @Suppress("UNUSED_VARIABLE")
            val sourceGen = sharedBlur.generation
            @Suppress("UNUSED_VARIABLE")
            val hostPosV = sharedBlur.hostPositionVersion

            val stack = currentValueOf(LocalVibraBlurStack)
            val effectiveBlur = VibraBlurTokens.stackedBlur(stack.accumulatedBlur, VibraBlurTokens.SurfaceBlur)
            val resolvedTint = resolveContentGlassColor(vibraColors.contentGlassTint, screenTint)
            val resolvedFallback = resolveContentGlassColor(vibraColors.contentGlassFallback, screenTint)
            val effectiveTint = compositeOverlayTint(stack.backdropTint, resolvedTint)
            val effectiveFallback = compositeOverlayTint(stack.backdropTint, resolvedFallback)
            val host = sharedBlur.hostCoordinates
            val self = selfCoordinates
            val baked =
                if (drawContext.canvas.nativeCanvas.isHardwareAccelerated &&
                    host != null &&
                    self != null &&
                    host.isAttached &&
                    self.isAttached
                ) {
                    sharedBlur.getOrBakeBlurredTexture(
                        radiusPx = effectiveBlur.toPx(),
                        backgroundColor = stack.backgroundColor,
                        vibrancy = VibraBlurVibrancy.Content,
                    )
                } else {
                    null
                }
            if (baked != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val rel = host!!.localPositionOf(self!!, Offset.Zero)
                clipRect {
                    translate(left = -rel.x, top = -(rel.y - baked.regionTopPx)) {
                        scale(scaleX = baked.downscale.toFloat(), scaleY = baked.downscale.toFloat(), pivot = Offset.Zero) {
                            drawIntoCanvas { canvas ->
                                drawNativeRenderNode(canvas.nativeCanvas, baked.textureNode)
                            }
                        }
                    }
                    if (effectiveTint.alpha > 0f) {
                        drawRect(color = effectiveTint)
                    }
                    if (VibraBlurTokens.ContentGrainAlpha > 0f) {
                        drawRect(brush = VibraFrostGrain.brush, alpha = VibraBlurTokens.ContentGrainAlpha)
                    }
                }
            } else if (effectiveFallback.alpha > 0f) {
                drawRect(color = effectiveFallback)
            }
        } else {
            val resolvedFill =
                if (fill == Color.Unspecified) {
                    resolveContentGlassColor(vibraColors.contentGlassFallback, screenTint)
                } else {
                    fill
                }
            if (resolvedFill.alpha > 0f) {
                drawRect(color = resolvedFill)
            }
        }
        if (position == GroupedItemPosition.Middle) {
            clipRect { this@draw.drawContent() }
        } else {
            drawContent()
        }
        if (showTopHairline && hairlineColor.alpha > 0f) {
            val inset = 16.dp.toPx()
            drawLine(
                color = hairlineColor,
                start = Offset(inset, 0f),
                end = Offset(size.width - inset, 0f),
                strokeWidth = strokePx,
            )
        }
        if (resolvedStroke.alpha > 0f) {
            val half = strokePx / 2f
            val rPx = r.toPx().coerceAtMost(minOf(size.width, size.height) / 2f)
            val arcR = (rPx - half).coerceAtLeast(0f)
            val strokeStyle = resolveGroupStroke(strokePx)
            when (position) {
                GroupedItemPosition.Single -> {
                    drawRoundRect(
                        color = resolvedStroke,
                        topLeft = Offset(half, half),
                        size = Size((size.width - strokePx).coerceAtLeast(0f), (size.height - strokePx).coerceAtLeast(0f)),
                        cornerRadius = CornerRadius(arcR, arcR),
                        style = strokeStyle,
                    )
                }

                GroupedItemPosition.Middle -> {
                    drawLine(
                        color = resolvedStroke,
                        start = Offset(half, 0f),
                        end = Offset(half, size.height),
                        strokeWidth = strokePx,
                    )
                    drawLine(
                        color = resolvedStroke,
                        start = Offset(size.width - half, 0f),
                        end = Offset(size.width - half, size.height),
                        strokeWidth = strokePx,
                    )
                }

                GroupedItemPosition.First, GroupedItemPosition.Last -> {
                    val capPath = ensureCapPath(size, position, rPx, strokePx, arcR, half)
                    if (capPath != null) {
                        drawPath(
                            path = capPath,
                            color = resolvedStroke,
                            style = strokeStyle,
                        )
                    }
                }
            }
        }
    }
}

private data class OuterShadowCacheKey(
    val widthQ: Int,
    val heightQ: Int,
    val cornerQ: Int,
    val continuous: Boolean,
    val elevation: VibraElevation,
)

private val OuterShadowBitmapCache = LruCache<OuterShadowCacheKey, Bitmap>(24)
private val OuterShadowDrawPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)

/** Evicts cached outer shadow bitmaps on memory pressure (called from Application.onTrimMemory). */
fun trimOuterShadowCache() {
    OuterShadowBitmapCache.evictAll()
}

private fun getOrBakeOuterShadowBitmap(
    shape: Shape,
    outline: Outline,
    cornerSignatureQ: Int?,
    widthPx: Float,
    heightPx: Float,
    elevation: VibraElevation,
    blurPx: Float,
    offsetYPx: Float,
    alpha: Float,
    contactBlurPx: Float = 0f,
    contactOffsetYPx: Float = 0f,
    contactAlpha: Float = 0f,
): Pair<Bitmap, android.graphics.RectF>? {
    if (widthPx < 2f || heightPx < 2f) return null
    val isContinuous = shape is SmoothCornerShape
    val cornerQ =
        when (outline) {
            is Outline.Rectangle -> 0
            is Outline.Rounded -> (outline.roundRect.topLeftCornerRadius.x / 2f).roundToInt()
            is Outline.Generic -> cornerSignatureQ ?: return null
        }
    val maxBlurPx = maxOf(blurPx, contactBlurPx)
    val maxOffsetYPx = maxOf(abs(offsetYPx), abs(contactOffsetYPx))
    // Skia BlurMaskFilter's 3-sigma tail extends ~1.8–2.0x radius; 2.1x pad guarantees 0% alpha
    // strictly inside the cached shadow texture so edges never show a faint rectangular cutoff.
    val padPx = ceil(maxBlurPx * 2.1f).toInt().coerceAtLeast(2)
    val padBottomPx = padPx + ceil(maxOffsetYPx).toInt()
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
            cornerQ = cornerQ,
            continuous = isContinuous,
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
                is Outline.Generic -> set(outline.path.asAndroidPath())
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

    if (contactAlpha > 0f && contactBlurPx >= 1f) {
        val contactPaint =
            android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.Black.copy(alpha = contactAlpha).toArgb()
                maskFilter = BlurMaskFilter(contactBlurPx, BlurMaskFilter.Blur.NORMAL)
            }
        canvas.save()
        canvas.translate(0f, contactOffsetYPx)
        canvas.drawPath(path, contactPaint)
        canvas.restore()
    }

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
 * Recommended transparent `RenderNode` bleed margin around a node drawing [vibraOuterShadow]
 * or native `shadowElevation` when wrapped in an animated `graphicsLayer` (`alpha < 1f`,
 * `scale`, or `AnimatedVisibility` fade). Prevents HWUI offscreen FBOs from hard-clipping
 * shadows to the composable's tight rectangular layout bounds.
 */
fun shadowBleedFor(elevation: VibraElevation): Dp =
    when (elevation) {
        VibraElevation.None, VibraElevation.Level1 -> 0.dp
        VibraElevation.Soft -> 56.dp // 26 dp blur * 2.1 + 4 dp offsetY ≈ 58 dp -> 56 dp safe bleed
        VibraElevation.Level2 -> 56.dp // 24 dp blur * 2.1 + 8 dp offsetY ≈ 58 dp -> 56 dp safe bleed
        VibraElevation.Level3 -> 48.dp // 20 dp blur * 2.1 + 4 dp offsetY = 46 dp
        VibraElevation.Level4 -> 68.dp // 30 dp blur * 2.1 + 12 dp offsetY ≈ 75 dp -> 68 dp safe bleed
    }

/**
 * Zero-layout-shift unbounded shadow layer for moving, scaling, or fading elements that carry
 * [vibraOuterShadow] or `shadowElevation`.
 *
 * On Android HWUI, whenever a `graphicsLayer` animates `alpha < 1f` (with default
 * `CompositingStrategy.Auto`), HWUI promotes the `RenderNode` into an offscreen FBO sized
 * strictly to its layout bounds `(W, H)`, hard-clipping any outer shadow extending past `(W, H)`.
 * This modifier expands the `graphicsLayer`'s `RenderNode` by [bleed] on all 4 sides with
 * `clip = false` while reporting the exact original `(W, H)` and window coordinates (`-b + b = 0`)
 * to parent & child (zero layout jump, zero touch-target shift, zero extra FBO when `alpha == 1f`).
 */
fun Modifier.vibraUnboundedShadowLayer(
    bleed: Dp,
    block: androidx.compose.ui.graphics.GraphicsLayerScope.() -> Unit,
): Modifier =
    this
        .layout { measurable, constraints ->
            val b = bleed.roundToPx().coerceAtLeast(0)
            if (b == 0) {
                val placeable = measurable.measure(constraints)
                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            } else {
                val pad = b * 2
                val maxW =
                    if (constraints.hasBoundedWidth) {
                        (constraints.maxWidth.toLong() + pad.toLong())
                            .coerceAtMost((Constraints.Infinity - 1).toLong())
                            .toInt()
                    } else {
                        Constraints.Infinity
                    }
                val minW = (constraints.minWidth + pad).coerceAtMost(maxW)
                val maxH =
                    if (constraints.hasBoundedHeight) {
                        (constraints.maxHeight.toLong() + pad.toLong())
                            .coerceAtMost((Constraints.Infinity - 1).toLong())
                            .toInt()
                    } else {
                        Constraints.Infinity
                    }
                val minH = (constraints.minHeight + pad).coerceAtMost(maxH)
                val placeable = measurable.measure(Constraints(minW, maxW, minH, maxH))
                val reportedW =
                    (placeable.width - pad)
                        .coerceIn(
                            constraints.minWidth,
                            if (constraints.hasBoundedWidth) constraints.maxWidth else Int.MAX_VALUE,
                        )
                val reportedH =
                    (placeable.height - pad)
                        .coerceIn(
                            constraints.minHeight,
                            if (constraints.hasBoundedHeight) constraints.maxHeight else Int.MAX_VALUE,
                        )
                layout(reportedW, reportedH) {
                    placeable.place(-b, -b)
                }
            }
        }.graphicsLayer {
            clip = false
            block()
        }.layout { measurable, constraints ->
            val b = bleed.roundToPx().coerceAtLeast(0)
            if (b == 0) {
                val placeable = measurable.measure(constraints)
                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            } else {
                val pad = b * 2
                val maxW =
                    if (constraints.hasBoundedWidth) {
                        (constraints.maxWidth - pad).coerceAtLeast(0)
                    } else {
                        Constraints.Infinity
                    }
                val minW = (constraints.minWidth - pad).coerceAtLeast(0).coerceAtMost(maxW)
                val maxH =
                    if (constraints.hasBoundedHeight) {
                        (constraints.maxHeight - pad).coerceAtLeast(0)
                    } else {
                        Constraints.Infinity
                    }
                val minH = (constraints.minHeight - pad).coerceAtLeast(0).coerceAtMost(maxH)
                val placeable = measurable.measure(Constraints(minW, maxW, minH, maxH))
                layout(placeable.width + pad, placeable.height + pad) {
                    placeable.place(b, b)
                }
            }
        }

/**
 * Hardware-safe OUTER shadow for translucent glass surfaces.
 * Never bleeds through semi-transparent glass fills!
 * Bakes the exact outer BlurMaskFilter + interior cutout ONCE into a cached half-res texture
 * (1 textured quad per frame, zero per-frame BlurMaskFilter or clipOutPath stencil passes).
 *
 * Pass [alphaProvider] when fading the shadow independently (e.g. morph reveal) to modulate the
 * shadow paint directly with ZERO offscreen FBO allocation and ZERO rectangular shadow clipping.
 */
fun Modifier.vibraOuterShadow(
    elevation: VibraElevation,
    shape: Shape,
    isMorphing: Boolean = false,
    alphaProvider: (() -> Float)? = null,
): Modifier =
    composed {
        if (elevation == VibraElevation.None || elevation == VibraElevation.Level1) return@composed this
        // OuterShadowBitmapCache bakes the outer blur once into an LruCache texture and draws
        // a single quad per frame (zero live BlurMaskFilter / RenderEffect), so it stays 120 Hz
        // safe in LITE too and avoids the flat double-ring stroke fallback on the Dock.
        val canUseBakedShadow =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                !isMorphing
        val spec =
            remember(elevation) {
                when (elevation) {
                    VibraElevation.Soft ->
                        ShadowSpec(
                            offsetY = 4.dp,
                            blur = 26.dp,
                            alpha = 0.14f,
                        )
                    VibraElevation.Level2 ->
                        ShadowSpec(
                            offsetY = 8.dp,
                            blur = 24.dp,
                            alpha = 0.58f,
                            contactOffsetY = 3.dp,
                            contactBlur = 8.dp,
                            contactAlpha = 0.34f,
                        )
                    VibraElevation.Level3 -> ShadowSpec(offsetY = 4.dp, blur = 20.dp, alpha = 0.55f)
                    VibraElevation.Level4 -> ShadowSpec(offsetY = 12.dp, blur = 30.dp, alpha = 0.50f)
                    else -> ShadowSpec(0.dp, 0.dp, 0f)
                }
            }
        val modulatedPaint =
            remember {
                android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
            }
        this.drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val shadowClipPath =
                Path().apply {
                    when (outline) {
                        is Outline.Rectangle -> addRect(outline.rect)
                        is Outline.Rounded -> addRoundRect(outline.roundRect)
                        is Outline.Generic -> addPath(outline.path)
                    }
                }
            val cornerSignatureQ =
                extractCornerRadiiPx(shape, size, layoutDirection, this)?.let { c ->
                    var h = (c.topLeft / 2f).roundToInt()
                    h = 31 * h + (c.topRight / 2f).roundToInt()
                    h = 31 * h + (c.bottomRight / 2f).roundToInt()
                    31 * h + (c.bottomLeft / 2f).roundToInt()
                }
            val blurPx = spec.blur.toPx().coerceAtLeast(1f)
            val offsetYPx = spec.offsetY.toPx()
            val contactBlurPx = spec.contactBlur.toPx()
            val contactOffsetYPx = spec.contactOffsetY.toPx()
            val baked =
                if (canUseBakedShadow) {
                    getOrBakeOuterShadowBitmap(
                        shape = shape,
                        outline = outline,
                        cornerSignatureQ = cornerSignatureQ,
                        widthPx = size.width,
                        heightPx = size.height,
                        elevation = elevation,
                        blurPx = blurPx,
                        offsetYPx = offsetYPx,
                        alpha = spec.alpha,
                        contactBlurPx = contactBlurPx,
                        contactOffsetYPx = contactOffsetYPx,
                        contactAlpha = spec.contactAlpha,
                    )
                } else {
                    null
                }
            onDrawWithContent {
                val shadowAlpha = (alphaProvider?.invoke() ?: 1f).coerceIn(0f, 1f)
                if (shadowAlpha > 0.002f) {
                    if (baked != null && !baked.first.isRecycled) {
                        drawIntoCanvas { canvas ->
                            val paint =
                                if (shadowAlpha >= 0.998f) {
                                    OuterShadowDrawPaint
                                } else {
                                    modulatedPaint.alpha = (shadowAlpha * 255f).roundToInt().coerceIn(0, 255)
                                    modulatedPaint
                                }
                            canvas.nativeCanvas.drawBitmap(baked.first, null, baked.second, paint)
                        }
                    } else {
                        drawSoftAmbientFallback(
                            outline = outline,
                            shapePath = shadowClipPath,
                            offsetYPx = offsetYPx,
                            blurPx = blurPx,
                            alpha = spec.alpha * 0.55f * shadowAlpha,
                            contactOffsetYPx = contactOffsetYPx,
                            contactBlurPx = contactBlurPx,
                            contactAlpha = spec.contactAlpha * shadowAlpha,
                        )
                    }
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
    val contactOffsetY: Dp = 0.dp,
    val contactBlur: Dp = 0.dp,
    val contactAlpha: Float = 0f,
)

private fun DrawScope.drawSoftAmbientFallback(
    outline: Outline,
    shapePath: Path,
    offsetYPx: Float,
    blurPx: Float,
    alpha: Float,
    contactOffsetYPx: Float,
    contactBlurPx: Float,
    contactAlpha: Float,
) {
    // Keep the low-power shadow outside the glass silhouette. The old fallback painted a
    // bottom-only gradient inside the component bounds, so it showed through the glass fill.
    drawContext.canvas.save()
    drawContext.canvas.clipPath(shapePath, ClipOp.Difference)

    if (contactAlpha > 0f && contactBlurPx > 0f) {
        drawContext.canvas.save()
        drawContext.canvas.translate(0f, contactOffsetYPx)
        drawOutline(
            outline = outline,
            color = Color.Black.copy(alpha = contactAlpha * 0.30f),
            style = Stroke(width = contactBlurPx * 1.5f),
        )
        drawContext.canvas.restore()
    }

    drawContext.canvas.save()
    drawContext.canvas.translate(0f, offsetYPx)
    drawOutline(
        outline = outline,
        color = Color.Black.copy(alpha = alpha * 0.55f),
        style = Stroke(width = blurPx * 0.45f),
    )
    drawOutline(
        outline = outline,
        color = Color.Black.copy(alpha = alpha * 0.20f),
        style = Stroke(width = blurPx),
    )
    drawContext.canvas.restore()
    drawContext.canvas.restore()
}

/**
 * Viewport edge fade at top or bottom:
 * - [EdgePosition.Top]: graduated 15 dp hardware blur (HIGH) / masked 15 dp blur (LOW) +
 *   strengthened [backColor] readability gradient behind the TopBar.
 * - [EdgePosition.Bottom]: pure [backColor] vertical gradient with **zero** blur, so the floating
 *   Dock separates cleanly with its own glass blur while saving GPU work and keeping visual
 *   parity across graphics tiers and Power Save.
 */
@Composable
fun VibraEdgeFade(
    edge: EdgePosition,
    height: Dp,
    modifier: Modifier = Modifier,
    backColor: Color = VibraTheme.colors.back,
    visibilityAlpha: (() -> Float)? = null,
    aggressiveTopScrim: Boolean = false,
    topScrimAlphaScale: Float = 1f,
    bottomScrimAlphaScale: Float = 1f,
    bottomGlowTint: Color = Color.Transparent,
    enableBlur: Boolean = (edge == EdgePosition.Top),
    fadeOuterEdge: Boolean = false,
) {
    val isVisible by
        remember(visibilityAlpha) {
            derivedStateOf { (visibilityAlpha?.invoke() ?: 1f) > 0.005f }
        }
    if (!isVisible) return

    val sharedBlur = LocalVibraSharedBlur.current
    val hazeState = LocalVibraHazeState.current
    val renderMode = rememberVibraRenderMode()
    val chromeBlurEnabled = LocalChromeBlurEnabled.current
    val realBlur =
        enableBlur &&
            chromeBlurEnabled &&
            renderMode == VibraRenderMode.FULL &&
            (sharedBlur != null || hazeState != null)
    val clampedTopScale = topScrimAlphaScale.coerceIn(0f, 1f)
    val clampedBottomScale = bottomScrimAlphaScale.coerceIn(0f, 1f)
    val useLiteTopPlateau = edge == EdgePosition.Top && !realBlur && enableBlur && !fadeOuterEdge
    val effectiveHeight =
        if (useLiteTopPlateau && clampedTopScale > 0.001f) {
            height + 20.dp
        } else {
            height
        }
    val gradient =
        remember(edge, backColor, aggressiveTopScrim, clampedTopScale, clampedBottomScale, bottomGlowTint, useLiteTopPlateau) {
            when (edge) {
                EdgePosition.Top ->
                    if (clampedTopScale <= 0.001f) {
                        null
                    } else if (useLiteTopPlateau) {
                        // LITE mode top scrim: opaque plateau over status bar + TopBar rail so scrolled
                        // text never collides behind buttons/titles without blur, followed by a soft feather.
                        Brush.verticalGradient(
                            0.00f to backColor.copy(alpha = 1.00f * clampedTopScale),
                            0.62f to backColor.copy(alpha = 0.98f * clampedTopScale),
                            0.80f to backColor.copy(alpha = 0.52f * clampedTopScale),
                            0.92f to backColor.copy(alpha = 0.14f * clampedTopScale),
                            1.00f to Color.Transparent,
                        )
                    } else if (aggressiveTopScrim) {
                        Brush.verticalGradient(
                            0.00f to backColor.copy(alpha = 0.96f * clampedTopScale),
                            0.44f to backColor.copy(alpha = 0.78f * clampedTopScale),
                            0.76f to backColor.copy(alpha = 0.28f * clampedTopScale),
                            1.00f to Color.Transparent,
                        )
                    } else {
                        Brush.verticalGradient(
                            0.00f to backColor.copy(alpha = 0.84f * clampedTopScale),
                            0.42f to backColor.copy(alpha = 0.54f * clampedTopScale),
                            0.76f to backColor.copy(alpha = 0.16f * clampedTopScale),
                            1.00f to Color.Transparent,
                        )
                    }

                EdgePosition.Bottom -> {
                    if (clampedBottomScale <= 0.001f) {
                        null
                    } else {
                        val base =
                            if (bottomGlowTint.alpha > 0.005f) {
                                compositeOverlayTint(backColor, bottomGlowTint)
                            } else {
                                backColor
                            }
                        Brush.verticalGradient(
                            0.00f to Color.Transparent,
                            0.20f to base.copy(alpha = 0.18f * clampedBottomScale),
                            0.48f to base.copy(alpha = 0.54f * clampedBottomScale),
                            0.76f to base.copy(alpha = 0.84f * clampedBottomScale),
                            0.90f to base.copy(alpha = 0.94f * clampedBottomScale),
                            1.00f to base.copy(alpha = 0.96f * clampedBottomScale),
                        )
                    }
                }
            }
        }
    // Alpha mask applied directly inside the hardware RenderEffect chain (API 31-32 / LOW / Haze):
    // dissolves strictly to 0.0f before the inner feed edge (and outer boundary when fadeOuterEdge is true).
    val alphaMask =
        remember(edge, fadeOuterEdge, enableBlur) {
            when {
                !enableBlur ->
                    Brush.verticalGradient(
                        0.00f to Color.Transparent,
                        1.00f to Color.Transparent,
                    )

                edge == EdgePosition.Top && fadeOuterEdge ->
                    Brush.verticalGradient(
                        0.00f to Color.Transparent,
                        0.06f to Color.Transparent,
                        0.16f to Color.White.copy(alpha = 0.34f),
                        0.32f to Color.White.copy(alpha = 0.92f),
                        0.56f to Color.White,
                        0.74f to Color.White.copy(alpha = 0.56f),
                        0.87f to Color.White.copy(alpha = 0.14f),
                        0.95f to Color.Transparent,
                        1.00f to Color.Transparent,
                    )

                edge == EdgePosition.Top ->
                    Brush.verticalGradient(
                        0.00f to Color.White,
                        0.44f to Color.White,
                        0.60f to Color.White.copy(alpha = 0.72f),
                        0.76f to Color.White.copy(alpha = 0.24f),
                        0.88f to Color.White.copy(alpha = 0.04f),
                        0.95f to Color.Transparent,
                        1.00f to Color.Transparent,
                    )

                fadeOuterEdge ->
                    Brush.verticalGradient(
                        0.00f to Color.Transparent,
                        0.06f to Color.Transparent,
                        0.18f to Color.White.copy(alpha = 0.16f),
                        0.38f to Color.White.copy(alpha = 0.68f),
                        0.58f to Color.White,
                        0.74f to Color.White.copy(alpha = 0.80f),
                        0.87f to Color.White.copy(alpha = 0.18f),
                        0.94f to Color.Transparent,
                        1.00f to Color.Transparent,
                    )

                else ->
                    Brush.verticalGradient(
                        0.00f to Color.Transparent,
                        0.05f to Color.Transparent,
                        0.14f to Color.White.copy(alpha = 0.06f),
                        0.26f to Color.White.copy(alpha = 0.30f),
                        0.42f to Color.White.copy(alpha = 0.74f),
                        0.58f to Color.White,
                        1.00f to Color.White,
                    )
            }
        }
    val sharedBlurBg = if (fadeOuterEdge) Color.Transparent else backColor
    val blurMod =
        when {
            realBlur &&
                sharedBlur != null &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                Modifier.vibraSharedGraduatedEdgeSample(
                    layer = sharedBlur,
                    edge = edge,
                    maxBlurRadius = VibraBlurTokens.EdgeFadeBlur,
                    backgroundColor = sharedBlurBg,
                    fadeOuterEdge = fadeOuterEdge,
                )

            realBlur && sharedBlur != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                Modifier.vibraSharedMaskedEdgeSample(
                    layer = sharedBlur,
                    blurRadius = VibraBlurTokens.EdgeFadeBlur,
                    backgroundColor = sharedBlurBg,
                    alphaMask = alphaMask,
                )

            realBlur && hazeState != null -> {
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
            }

            else -> Modifier
        }
    val alphaMod =
        if (visibilityAlpha != null) {
            // Keep default Auto compositing so HWUI preserves child RenderNodes carrying
            // RenderEffects while alpha animates 0..1 (ModulateAlpha can drop RenderEffect nodes).
            Modifier.graphicsLayer { alpha = visibilityAlpha().coerceIn(0f, 1f) }
        } else {
            Modifier
        }
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(effectiveHeight)
                .clearAndSetSemantics { }
                .then(alphaMod)
                .then(blurMod)
                .then(if (gradient != null) Modifier.background(gradient) else Modifier),
    )
}

enum class EdgePosition { Top, Bottom }
