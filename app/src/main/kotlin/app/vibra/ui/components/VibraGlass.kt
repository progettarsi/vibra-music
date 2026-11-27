/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import android.app.ActivityManager
import android.content.Context
import android.graphics.BlurMaskFilter
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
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
import dev.chrisbanes.haze.HazeProgressive
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import moe.rukamori.archivetune.LocalAnimationsDisabled

/** App-wide Haze source state hoisted above VibraAppShell & VibraModalHost. */
val LocalVibraHazeState = staticCompositionLocalOf<HazeState?> { null }

/** Disabled automatically when the full player covers the screen to save 100% GPU blur cost. */
val LocalChromeBlurEnabled = staticCompositionLocalOf { true }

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
 * Real-time Haze 2.0.1 glass surface for SINGLE foreground chrome elements ONLY
 * (Dock pills, floating TopBar pills, Search overlay backdrop, Modal dialogs, EdgeFade).
 * Never apply this to scrolling list items!
 */
fun Modifier.vibraGlassSurface(
    shape: Shape,
    blurRadius: Dp = 20.dp,
    tint: Color = VibraNoir.Surface,
    fallbackTint: Color = VibraNoir.SurfaceFallback,
    strokeColor: Color = VibraNoir.SurfaceStroke,
    enabled: Boolean = true,
): Modifier =
    composed {
        val hazeState = LocalVibraHazeState.current
        val realBlur = rememberRealBlurEnabled() && enabled && hazeState != null
        val clipped = this.clip(shape)
        val surfaceMod =
            if (hazeState != null && enabled) {
                val style =
                    remember(realBlur, blurRadius, tint, fallbackTint) {
                        HazeBlurStyle {
                            blurEnabled(realBlur)
                            blurRadius(blurRadius)
                            noiseFactor(0f)
                            backgroundColor(VibraNoir.Back)
                            colorEffects(listOf(HazeColorEffect.tint(tint)))
                            fallbackColorEffect(HazeColorEffect.tint(fallbackTint))
                        }
                    }
                clipped.hazeBlur(
                    input = HazeInput.Sources(hazeState),
                    style = style,
                    performanceMode = HazePerformanceMode.Balanced,
                )
            } else {
                clipped.background(fallbackTint, shape)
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
        this
            .clip(itemShape)
            .background(fill)
            .drawWithCache {
                val strokePx = 1.dp.toPx()
                val half = strokePx / 2f
                val rPx = r.toPx().coerceAtMost(minOf(size.width, size.height) / 2f)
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
                                        cornerRadius = CornerRadius(rPx, rPx),
                                    ),
                                )
                            }

                            GroupedItemPosition.First -> {
                                moveTo(half, size.height)
                                lineTo(half, rPx)
                                quadraticTo(half, half, rPx, half)
                                lineTo(size.width - rPx, half)
                                quadraticTo(size.width - half, half, size.width - half, rPx)
                                lineTo(size.width - half, size.height)
                            }

                            GroupedItemPosition.Middle -> {
                                moveTo(half, 0f)
                                lineTo(half, size.height)
                                moveTo(size.width - half, 0f)
                                lineTo(size.width - half, size.height)
                            }

                            GroupedItemPosition.Last -> {
                                moveTo(half, 0f)
                                lineTo(half, size.height - rPx)
                                quadraticTo(half, size.height - half, rPx, size.height - half)
                                lineTo(size.width - rPx, size.height - half)
                                quadraticTo(size.width - half, size.height - half, size.width - half, size.height - rPx)
                                lineTo(size.width - half, 0f)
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

/** Helper to emit a virtualized grouped glass list inside any LazyColumn. */
inline fun <T> LazyListScope.vibraGlassItems(
    items: List<T>,
    noinline key: ((index: Int, item: T) -> Any)? = null,
    noinline contentType: (index: Int, item: T) -> Any? = { _, _ -> "vibra_glass_row" },
    crossinline itemContent: @Composable (index: Int, item: T, position: GroupedItemPosition) -> Unit,
) {
    val count = items.size
    itemsIndexed(
        items = items,
        key = key,
        contentType = contentType,
    ) { index, item ->
        itemContent(index, item, GroupedItemPosition.of(index, count))
    }
}

/**
 * Hardware-safe OUTER shadow for translucent glass surfaces.
 * Never bleeds through semi-transparent glass fills!
 * Uses cached BlurMaskFilter.OUTER on API 28+ when geometry is stable, with zero-cost fallback
 * on API 26-27, active PowerSave, or dynamic morphing frames.
 */
fun Modifier.vibraOuterShadow(
    elevation: VibraElevation,
    shape: Shape,
    isMorphing: Boolean = false,
): Modifier =
    composed {
        if (elevation == VibraElevation.None || elevation == VibraElevation.Level1) return@composed this
        val powerSave by PowerSave.level.collectAsStateWithLifecycle()
        val canUseBlurMask =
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
            val shadowColor = Color.Black.copy(alpha = spec.alpha)
            val nativePaint =
                if (canUseBlurMask) {
                    android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                        color = shadowColor.toArgb()
                        maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
                    }
                } else {
                    null
                }
            val outlinePath =
                if (nativePaint != null) {
                    when (outline) {
                        is Outline.Rectangle ->
                            android.graphics.Path().apply {
                                addRect(outline.rect.left, outline.rect.top, outline.rect.right, outline.rect.bottom, android.graphics.Path.Direction.CW)
                            }
                        is Outline.Rounded ->
                            android.graphics.Path().apply {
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
                        is Outline.Generic -> null
                    }
                } else {
                    null
                }
            onDrawWithContent {
                if (nativePaint != null && outlinePath != null) {
                    drawIntoCanvas { canvas ->
                        val native = canvas.nativeCanvas
                        native.save()
                        // Clip out ONLY the unshifted glass interior so the shadow never bleeds
                        // through translucent glass AND never leaves a bright gap at offsetY.
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            native.clipOutPath(outlinePath)
                        } else {
                            @Suppress("DEPRECATION")
                            native.clipPath(outlinePath, android.graphics.Region.Op.DIFFERENCE)
                        }
                        native.translate(0f, offsetYPx)
                        native.drawPath(outlinePath, nativePaint)
                        native.restore()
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
 * Progressive 15 dp edge blur + soft #171717 fade at top or bottom viewport edges.
 * Automatically disabled when the full player is open or real blur is off (falls back to gradient).
 */
@Composable
fun VibraEdgeFade(
    edge: EdgePosition,
    height: Dp,
    modifier: Modifier = Modifier,
    backColor: Color = VibraNoir.Back,
) {
    val hazeState = LocalVibraHazeState.current
    val realBlur = rememberRealBlurEnabled() && hazeState != null
    val gradient =
        remember(edge, backColor) {
            when (edge) {
                EdgePosition.Top ->
                    Brush.verticalGradient(
                        0.00f to backColor.copy(alpha = 0.72f),
                        0.32f to backColor.copy(alpha = 0.44f),
                        0.62f to backColor.copy(alpha = 0.14f),
                        1.00f to Color.Transparent,
                    )

                EdgePosition.Bottom ->
                    Brush.verticalGradient(
                        0.00f to Color.Transparent,
                        0.38f to backColor.copy(alpha = 0.16f),
                        0.68f to backColor.copy(alpha = 0.50f),
                        1.00f to backColor.copy(alpha = 0.86f),
                    )
            }
        }
    // True offscreen DstIn alpha mask: guarantees the blurred Haze output AND scrim fade
    // strictly to 0.0f before the Box boundary, making a hard horizontal cut impossible.
    val alphaMask =
        remember(edge) {
            when (edge) {
                EdgePosition.Top ->
                    Brush.verticalGradient(
                        0.00f to Color.White,
                        0.32f to Color.White.copy(alpha = 0.92f),
                        0.56f to Color.White.copy(alpha = 0.48f),
                        0.76f to Color.White.copy(alpha = 0.14f),
                        0.90f to Color.White.copy(alpha = 0.02f),
                        1.00f to Color.Transparent,
                    )

                EdgePosition.Bottom ->
                    Brush.verticalGradient(
                        0.00f to Color.Transparent,
                        0.10f to Color.White.copy(alpha = 0.02f),
                        0.24f to Color.White.copy(alpha = 0.14f),
                        0.44f to Color.White.copy(alpha = 0.48f),
                        0.68f to Color.White.copy(alpha = 0.92f),
                        1.00f to Color.White,
                    )
            }
        }
    val blurMod =
        if (hazeState != null && realBlur) {
            val style =
                remember(edge) {
                    val progressive =
                        when (edge) {
                            EdgePosition.Top -> HazeProgressive.verticalGradient(startIntensity = 1f, endIntensity = 0f)
                            EdgePosition.Bottom -> HazeProgressive.verticalGradient(startIntensity = 0f, endIntensity = 1f)
                        }
                    HazeBlurStyle {
                        blurEnabled(true)
                        blurRadius(15.dp)
                        noiseFactor(0f)
                        progressive(progressive)
                    }
                }
            Modifier.hazeBlur(
                input = HazeInput.Sources(hazeState),
                style = style,
                performanceMode = HazePerformanceMode.Balanced,
            )
        } else {
            Modifier
        }
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(height)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(brush = alphaMask, blendMode = BlendMode.DstIn)
                }
                .then(blurMod)
                .background(gradient),
    )
}

enum class EdgePosition { Top, Bottom }
