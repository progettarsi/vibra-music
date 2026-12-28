/*
 * Vibra (2026) — Native 120 Hz sandboxed Compose renderer for Mochy player DSL skins aligned 1:1 with Mochy-Music.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player.mochy

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint as AndroidPaint
import android.graphics.Rect as AndroidRect
import android.media.AudioManager
import android.os.Build
import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.takeOrElse
import app.vibra.modules.mochy.skin.MochyBackground
import app.vibra.modules.mochy.skin.MochyBackgroundLayer
import app.vibra.modules.mochy.skin.MochyBlock
import app.vibra.modules.mochy.skin.MochyBlockCommon
import app.vibra.modules.mochy.skin.MochyButtonKind
import app.vibra.modules.mochy.skin.MochyConditionContext
import app.vibra.modules.mochy.skin.MochyConditionEvaluator
import app.vibra.modules.mochy.skin.MochyEnterSpec
import app.vibra.modules.mochy.skin.MochyKeyframeSpec
import app.vibra.modules.mochy.skin.MochyMotionSpec
import app.vibra.modules.mochy.skin.MochyOnTriggerSpec
import app.vibra.modules.mochy.skin.MochyPoseProp
import app.vibra.modules.mochy.skin.MochySheetKind
import app.vibra.modules.mochy.skin.MochySkinBundleStore
import app.vibra.modules.mochy.skin.MochySkinDocument
import app.vibra.modules.mochy.skin.MochySkinDslParser
import app.vibra.modules.mochy.skin.MochySkinLimits
import app.vibra.modules.mochy.skin.MochySkinPlayer
import app.vibra.modules.mochy.skin.MochySkinSettingKind
import app.vibra.modules.mochy.skin.MochySubPage
import app.vibra.modules.mochy.skin.MochyTokenTrack
import app.vibra.modules.mochy.skin.MochyTokenValues
import app.vibra.ui.components.PlayerArtworkPx
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraChip
import app.vibra.ui.components.VibraPlayButton
import app.vibra.ui.components.vibraDamageBoundary
import app.vibra.ui.detail.cachedDetailBlurEffect
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.LiquidSheetState
import app.vibra.ui.motion.LiquidSpeed
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.settings.VibraSettingsActionButton
import app.vibra.ui.settings.VibraSettingsCard
import app.vibra.ui.settings.VibraSettingsModalSheet
import app.vibra.ui.settings.VibraSettingsSliderRow
import app.vibra.ui.settings.VibraSettingsSwitchRow
import app.vibra.ui.settings.VibraSettingsTokens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraTheme
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.ui.utils.resize
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sin

private val MOCHY_FULL_STYLES = setOf("mochy", "page", "full")
private val TOP_ROOM_DP = 64.dp
private val MENU_BUTTON_DEFAULT_DP = 36.dp
internal val FILL_HEIGHT_WHEN_SCROLLING_DP = 360.dp
private val MAX_FILL_HEIGHT_DP = 1200.dp

private val COVER_FOOT_FADE =
    Brush.verticalGradient(
        0.62f to Color.Black,
        0.80f to Color.Black.copy(alpha = 0.45f),
        0.93f to Color.Transparent,
    )

private val BUTTON_ACTIVE_FILL = Color.White.copy(alpha = 0.32f)

private val FLOW_EDGE_FADE_BRUSH =
    Brush.verticalGradient(
        0f to Color.Transparent,
        0.16f to Color.Black,
        0.84f to Color.Black,
        1f to Color.Transparent,
    )

/**
 * Pure scale-factor formula aligned 1:1 with Mochy-Music `SkinSize.factor` (`SkinSize.kt:13-35`).
 * When [designWidth] is `null`, `fit = 1f`. User scale is clamped to `0.5f..2.0f`.
 */
internal fun resolveScaleFactor(
    designWidth: Float?,
    baseScale: Float,
    scaleSettingKey: String?,
    screenShortSideDp: Float,
    settings: Map<String, String>,
): Float {
    val fit =
        designWidth
            ?.takeIf { screenShortSideDp > 0f && it > 0f }
            ?.let { (screenShortSideDp / it).coerceIn(MochySkinLimits.MIN_FIT, MochySkinLimits.MAX_FIT) }
            ?: 1f
    val own = resolveEffectiveUserScale(baseScale, scaleSettingKey, settings)
    return fit * own
}

internal fun resolveEffectiveUserScale(
    baseScale: Float,
    settingKey: String?,
    settings: Map<String, String>,
): Float {
    val fromSetting =
        settingKey
            ?.let { settings[it]?.trim()?.toFloatOrNull() }
            ?.takeIf { it.isFinite() && it > 0f }
            ?.let { raw -> if (raw > 10f) raw / 100f else raw }
    val resolved = fromSetting ?: baseScale
    return resolved.coerceIn(MochySkinLimits.MIN_SCALE, MochySkinLimits.MAX_SCALE)
}

/**
 * Pure predicate matching Mochy-Music's `SkinBlock.stretches` inside `Row` containers
 * (`ModulePlayerStyle.kt:918-925`).
 */
internal fun stretchesInRow(block: MochyBlock): Boolean {
    if (block.common.width != null) return false
    if (block.common.fillWidth || block.common.grow) return true
    return when (block) {
        is MochyBlock.TextBlock -> !block.wrap
        is MochyBlock.TimeBlock -> !block.wrap
        is MochyBlock.ProgressBlock,
        is MochyBlock.VolumeBlock,
        is MochyBlock.LyricsBlock,
        is MochyBlock.ColumnBlock,
        is MochyBlock.StackBlock,
        is MochyBlock.VisualizerBlock,
        is MochyBlock.ShapeBlock,
        is MochyBlock.ShaderBlock,
        is MochyBlock.BlurBlock,
        is MochyBlock.BoxBlock,
        is MochyBlock.BottomBarBlock,
        is MochyBlock.QueueBlock,
        is MochyBlock.ScrollBlock,
        -> true
        else -> false
    }
}

/**
 * Strict 1:1 Mochy-Music `SkinBlock.fillsColumn` (`SkinMochyBlocks.kt:33-35`):
 * ONLY `Scroll(height == null)`, `MochyLyrics(height == null)`, `MochyQueue(height == null)`.
 * Never propagated to `ColumnBlock` or arbitrary `BoxBlock`.
 */
internal fun fillsColumn(block: MochyBlock): Boolean =
    when (block) {
        is MochyBlock.ScrollBlock -> block.common.height == null
        is MochyBlock.LyricsBlock -> block.style in MOCHY_FULL_STYLES && block.common.height == null
        is MochyBlock.QueueBlock -> block.style in MOCHY_FULL_STYLES && block.common.height == null
        else -> false
    }

/**
 * Pure gate deciding whether a DSL `CoverBlock` is eligible for geometric `DslFlyingCover` flight.
 * Keeps flying cover on PearMusic Standard (`scale = 1.025..1.10`) while opting out cleanly on
 * bleed/edge-to-edge/overscaled covers (`bleed || scale > 1.15f || y < -20f`).
 */
internal fun shouldUseDslFlyingCover(block: MochyBlock.CoverBlock): Boolean =
    !block.bleed && block.blur <= 0.1f && block.common.scale <= 1.15f && block.common.y >= -20f

internal fun resolveMochySettingColorArgb(
    rawToken: String?,
    settings: Map<String, String>,
): Long? {
    val trimmed = rawToken?.trim() ?: return null
    if (trimmed.isEmpty()) return null
    if (trimmed.startsWith("$")) {
        val key = trimmed.substring(1).substringBefore('|').trim()
        val fromSetting = settings[key]?.trim()?.takeIf { it.isNotEmpty() }
        if (fromSetting != null) {
            MochySkinDslParser.parseColorArgb(fromSetting)?.let { return it }
        }
        if ('|' in trimmed) {
            val fallback = trimmed.substringAfter('|').trim()
            MochySkinDslParser.parseColorArgb(fallback)?.let { return it }
        }
        return null
    }
    return MochySkinDslParser.parseColorArgb(trimmed)
}

internal fun resolveSemanticColorToken(
    token: String,
    accentColor: Color,
    tones: MochyStyleTones,
): Color? =
    when (token.lowercase()) {
        "accent", "cover" -> accentColor
        "ink" -> tones.ink
        "white" -> Color.White
        "inksoft", "muted" -> tones.inkSoft
        "played" -> tones.played
        "remaining" -> tones.remaining
        "chip" -> tones.chip
        "transparent", "none" -> Color.Transparent
        else -> null
    }

internal fun resolveMochyColorWithTones(
    token: String?,
    fallbackArgb: Long?,
    accentColor: Color,
    tones: MochyStyleTones,
    settings: Map<String, String>,
): Color? {
    val trimmed = token?.trim()
    if (!trimmed.isNullOrEmpty()) {
        if (trimmed.startsWith("$")) {
            val key = trimmed.substring(1).substringBefore('|').trim()
            val settingVal = settings[key]?.trim()?.takeIf { it.isNotEmpty() }
            if (settingVal != null) {
                resolveSemanticColorToken(settingVal, accentColor, tones)?.let { return it }
                MochySkinDslParser.parseColorArgb(settingVal)?.let { return Color(it) }
            }
            if ('|' in trimmed) {
                val fb = trimmed.substringAfter('|').trim()
                resolveSemanticColorToken(fb, accentColor, tones)?.let { return it }
                MochySkinDslParser.parseColorArgb(fb)?.let { return Color(it) }
            }
        } else {
            resolveSemanticColorToken(trimmed, accentColor, tones)?.let { return it }
            MochySkinDslParser.parseColorArgb(trimmed)?.let { return Color(it) }
        }
    }
    return fallbackArgb?.let(::Color)
}

private fun resolveMochyColorOrNull(
    token: String?,
    fallbackArgb: Long?,
    env: MochyRenderEnv,
): Color? = resolveMochyColorWithTones(token, fallbackArgb, env.accentColor, env.tones, env.settings)

private fun resolveMochyColor(
    token: String?,
    fallbackArgb: Long,
    env: MochyRenderEnv,
): Color = resolveMochyColorOrNull(token, fallbackArgb, env) ?: Color(fallbackArgb)

private fun resolveBackgroundTokenColor(
    rawToken: String,
    accentColor: Color,
    tones: MochyStyleTones,
    bgColor: Color,
    settings: Map<String, String>,
): Color {
    val t = rawToken.trim()
    if (t.startsWith("$")) {
        resolveMochyColorWithTones(t, null, accentColor, tones, settings)?.let { return it }
    }
    return when (t.lowercase()) {
        "cover" ->
            Color(
                red = (accentColor.red * 0.34f + bgColor.red * 0.22f).coerceIn(0f, 1f),
                green = (accentColor.green * 0.34f + bgColor.green * 0.22f).coerceIn(0f, 1f),
                blue = (accentColor.blue * 0.34f + bgColor.blue * 0.22f).coerceIn(0f, 1f),
                alpha = 1f,
            )
        "played" -> tones.played
        "remaining" -> tones.remaining
        "ink" -> tones.ink
        "inksoft", "muted" -> tones.inkSoft
        "chip" -> tones.chip
        "accent" -> accentColor
        else -> MochySkinDslParser.parseColorArgb(t)?.let(::Color) ?: bgColor
    }
}

private fun containsCloseAction(
    blocks: List<MochyBlock>,
    ctx: MochyConditionContext,
): Boolean {
    for (block in blocks) {
        if (!MochyConditionEvaluator.evaluate(block.common.whenExpr, ctx)) continue
        val kind = MochySkinDslParser.resolveButtonKind(block.common.action ?: block.common.sheet)
        if (kind == MochyButtonKind.Close || kind == MochyButtonKind.Back || kind == MochyButtonKind.Unlock) return true
        val nested =
            when (block) {
                is MochyBlock.StackBlock -> block.blocks
                is MochyBlock.ColumnBlock -> block.blocks
                is MochyBlock.RowBlock -> block.blocks
                is MochyBlock.BoxBlock -> block.blocks
                is MochyBlock.ScrollBlock -> block.blocks
                else -> emptyList()
            }
        if (nested.isNotEmpty() && containsCloseAction(nested, ctx)) return true
    }
    return false
}

/**
 * 1:1 Mochy-Music (`SkinElements.kt:407`): never silently swallow `Next` taps based on a potentially
 * stale `hasNext` flag; the playback engine handles queue boundaries and repeat/radio transitions.
 */
internal fun shouldExecuteMochyAction(
    action: String?,
    hasNext: Boolean,
): Boolean = true

/** Unscaled physical screen insets read OUTSIDE `ScaledContent(factor)`. */
private data class MochyPhysicalInsets(
    val top: Dp,
    val bottom: Dp,
    val start: Dp,
    val end: Dp,
)

@Composable
private fun rememberPhysicalInsets(): MochyPhysicalInsets {
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val systemInsets = WindowInsets.statusBars.union(WindowInsets.navigationBars).union(WindowInsets.displayCutout)
    return MochyPhysicalInsets(
        top = with(density) { systemInsets.getTop(density).toDp() },
        bottom = with(density) { systemInsets.getBottom(density).toDp() },
        start =
            with(density) {
                val px =
                    if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) {
                        systemInsets.getRight(density, layoutDirection)
                    } else {
                        systemInsets.getLeft(density, layoutDirection)
                    }
                px.toDp()
            },
        end =
            with(density) {
                val px =
                    if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) {
                        systemInsets.getLeft(density, layoutDirection)
                    } else {
                        systemInsets.getRight(density, layoutDirection)
                    }
                px.toDp()
            },
    )
}

/**
 * Mochy-Music 1:1 `ScaledContent(factor)`: scales `LocalDensity` once so every `.dp` and `.sp`
 * inside `SkinBody`, `SkinHeader`, and `ModulePlayerPage` scales uniformly without manual multiplication.
 */
@Composable
internal fun ScaledContent(
    factor: Float,
    content: @Composable () -> Unit,
) {
    if (abs(factor - 1f) < 0.0005f) {
        content()
        return
    }
    val density = LocalDensity.current
    val scaled = remember(density, factor) { Density(density.density * factor, density.fontScale) }
    CompositionLocalProvider(LocalDensity provides scaled, content = content)
}

private data class MochyRenderEnv(
    val document: MochySkinDocument,
    val player: MochySkinPlayer,
    val keyframes: Map<String, MochyKeyframeSpec>,
    val scaleFactor: Float,
    val conditionCtx: MochyConditionContext,
    val settings: Map<String, String>,
    val snapshot: MochyRuntimeSnapshot,
    val lyricsSnippet: MochyLyricsSnippet,
    val lyricClock: MochyLyricClock,
    val lyricsSyncOffsetMs: Int = 0,
    val scrubState: MochyScrubState,
    val clock: MochySkinClock,
    val fonts: MochyFontSet,
    val accentColor: Color,
    val tones: MochyStyleTones,
    val backgroundColor: Color,
    val actions: MochySkinActions,
    val reducedMotion: Boolean,
    val layoutAlign: String = player.align,
    val inSubPage: Boolean = false,
    val subPagePaddingDp: Float = 0f,
    val coverMotionOverlay: (@Composable (MochyBlock.CoverBlock) -> Unit)?,
    val onCoverSlotMeasured: ((LayoutCoordinates, Float, Float, Float, Boolean) -> Unit)?,
    val onClearCoverSlot: (() -> Unit)?,
    val coverVisibilityAlpha: (() -> Float)?,
) {
    /** Cancels `ScaledContent(factor)` density scaling once so physical insets & chrome stay fixed. */
    fun fixed(size: Dp): Dp = size / scaleFactor.coerceAtLeast(0.01f)
}

/**
 * Full-screen native Compose renderer for a sandboxed [MochySkinPlayer] layout aligned 1:1 with
 * Mochy-Music `ModulePlayerStyle` (`SkinBody` + independent `SkinHeader` inside `ScaledContent`).
 */
@Composable
internal fun MochyPlayerDslCanvas(
    document: MochySkinDocument,
    player: MochySkinPlayer,
    settings: Map<String, String>,
    snapshot: MochyRuntimeSnapshot,
    lyricsSnippet: MochyLyricsSnippet,
    lyricClock: MochyLyricClock,
    scrubState: MochyScrubState,
    clock: MochySkinClock,
    actions: MochySkinActions,
    accentColor: Color,
    canTickProvider: () -> Boolean,
    modifier: Modifier = Modifier,
    lyricsSyncOffsetMs: Int = 0,
    sheet: LiquidSheetState? = null,
    canCollapseByDrag: (() -> Boolean)? = null,
    onScrollAtTopChanged: ((Boolean) -> Unit)? = null,
    coverMotionOverlay: (@Composable (MochyBlock.CoverBlock) -> Unit)? = null,
    onCoverSlotMeasured: ((LayoutCoordinates, Float, Float, Float, Boolean) -> Unit)? = null,
    onClearCoverSlot: (() -> Unit)? = null,
    coverVisibilityAlpha: (() -> Float)? = null,
) {
    val reducedMotion = rememberReducedMotion()
    val fonts =
        rememberMochyFontSet(
            bundleDirPath = document.bundleDirPath,
            regularRelPath = document.fontRegularPath,
            boldRelPath = document.fontBoldPath,
        )
    val bgColor = remember(player.background.colorArgb) { Color(player.background.colorArgb) }
    val tones = remember(accentColor) { computeMochyStyleTones(accentColor) }
    // Read physical WindowInsets OUTSIDE ScaledContent(factor) so fixed(dp) divides by factor ONCE.
    val physicalInsets = rememberPhysicalInsets()

    BoxWithConstraints(
        modifier =
            modifier
                .fillMaxSize()
                .background(bgColor),
    ) {
        val landscape = maxWidth > maxHeight
        val scaleFactor =
            remember(maxWidth, maxHeight, player.designWidth, player.scale, player.scaleSettingKey, settings) {
                resolveScaleFactor(
                    designWidth = player.designWidth,
                    baseScale = player.scale,
                    scaleSettingKey = player.scaleSettingKey,
                    screenShortSideDp = minOf(maxWidth.value, maxHeight.value),
                    settings = settings,
                )
            }

        val isScrubbingNow = scrubState.isScrubbingState.value
        val conditionCtx =
            remember(
                snapshot.isPlaying,
                snapshot.isLiked,
                snapshot.isShuffle,
                snapshot.isRepeatAll,
                snapshot.isRepeatOne,
                snapshot.hasNext,
                snapshot.hasPrevious,
                landscape,
                lyricsSnippet.hasLyrics,
                lyricsSnippet.currentLine,
                snapshot.isLossless,
                snapshot.queueSize,
                snapshot.about,
                isScrubbingNow,
                settings,
            ) {
                MochyConditionContext(
                    isPlaying = snapshot.isPlaying,
                    isLiked = snapshot.isLiked,
                    isShuffle = snapshot.isShuffle,
                    isRepeatAll = snapshot.isRepeatAll,
                    isRepeatOne = snapshot.isRepeatOne,
                    hasNext = snapshot.hasNext,
                    hasPrevious = snapshot.hasPrevious,
                    isLandscape = landscape,
                    hasLyrics = lyricsSnippet.hasLyrics,
                    isLossless = snapshot.isLossless,
                    settings = settings,
                    hasQueue = snapshot.queueSize > 1,
                    hasAbout = snapshot.about.isNotBlank(),
                    isSinging = lyricsSnippet.hasLyrics && snapshot.isPlaying && lyricsSnippet.currentLine.isNotBlank(),
                    isSeeking = isScrubbingNow,
                )
            }

        val needsLiveClock =
            remember(
                player.headerBlocks,
                player.blocks,
                player.background,
                conditionCtx,
                snapshot.isPlaying,
                scrubState.isScrubbingState.value,
            ) {
                doesVisibleTreeNeedLiveClock(
                    blocks = player.headerBlocks + player.blocks,
                    ctx = conditionCtx,
                    isPlaying = snapshot.isPlaying,
                    isScrubbing = scrubState.isScrubbingState.value,
                    background = player.background,
                )
            }
        DriveMochySkinClock(
            clock = clock,
            canTickProvider = canTickProvider,
            needsLiveClock = needsLiveClock,
            isPlaying = snapshot.isPlaying,
        )

        // Full-screen player background stays OUTSIDE ScaledContent(factor).
        MochyPlayerBackgroundLayer(
            background = player.background,
            dimOverride = player.dim,
            bundleDirPath = document.bundleDirPath,
            artworkUrl = snapshot.artworkUrl,
            settings = settings,
            clock = clock,
            scrubState = scrubState,
            lyricClock = lyricClock,
            isPlaying = snapshot.isPlaying,
            reducedMotion = reducedMotion,
            scaleFactor = scaleFactor,
            accentColor = accentColor,
            tones = tones,
            bgColor = bgColor,
        )

        val env =
            MochyRenderEnv(
                document = document,
                player = player,
                keyframes = player.keyframes,
                scaleFactor = scaleFactor,
                conditionCtx = conditionCtx,
                settings = settings,
                snapshot = snapshot,
                lyricsSnippet = lyricsSnippet,
                lyricClock = lyricClock,
                lyricsSyncOffsetMs = lyricsSyncOffsetMs,
                scrubState = scrubState,
                clock = clock,
                fonts = fonts,
                accentColor = accentColor,
                tones = tones,
                backgroundColor = bgColor,
                actions = actions,
                reducedMotion = reducedMotion,
                coverMotionOverlay = coverMotionOverlay,
                onCoverSlotMeasured = onCoverSlotMeasured,
                onClearCoverSlot = onClearCoverSlot,
                coverVisibilityAlpha = coverVisibilityAlpha,
            )

        // Wrap ONLY SkinBody and SkinHeader in ScaledContent(factor) (1:1 with ModulePlayerStyle.kt:238-450).
        ScaledContent(scaleFactor) {
            Box(Modifier.fillMaxSize()) {
                SkinBody(
                    player = player,
                    insets = physicalInsets,
                    env = env,
                    sheet = sheet,
                    canCollapseByDrag = canCollapseByDrag,
                    onScrollAtTopChanged = onScrollAtTopChanged,
                )
                SkinHeader(
                    player = player,
                    insets = physicalInsets,
                    env = env,
                )
            }
        }

        // Subtle drag handle pill OUTSIDE ScaledContent (no pointer interception).
        if (player.handle && !landscape) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.TopCenter)
                        .statusBarsPadding()
                        .padding(top = 10.dp)
                        .size(width = 36.dp, height = 4.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.24f)),
            )
        }
    }
}

/**
 * 1:1 Mochy-Music `SkinBody`: applies `verticalScroll` (when `player.scrollable == true`) BEFORE
 * `.padding(top = fixed(insets.top + 64.dp), ...)` so negative-y chrome (e.g. Kanso `≡` at `y: -40`)
 * stays cleanly inside the scrollable viewport and is never clipped by `clipScrollableContainer`.
 */
@Composable
private fun SkinBody(
    player: MochySkinPlayer,
    insets: MochyPhysicalInsets,
    env: MochyRenderEnv,
    sheet: LiquidSheetState? = null,
    canCollapseByDrag: (() -> Boolean)? = null,
    onScrollAtTopChanged: ((Boolean) -> Unit)? = null,
) {
    val scrollMod =
        if (player.scrollable) {
            val scrollState = rememberScrollState()
            val isAtTop by remember(scrollState) { derivedStateOf { scrollState.value == 0 } }
            val currentCanCollapse by rememberUpdatedState(canCollapseByDrag)
            val currentOnScrollAtTop by rememberUpdatedState(onScrollAtTopChanged)
            LaunchedEffect(isAtTop) { currentOnScrollAtTop?.invoke(isAtTop) }
            DisposableEffect(Unit) { onDispose { currentOnScrollAtTop?.invoke(true) } }
            val nestedConnection =
                remember(sheet, scrollState) {
                    object : NestedScrollConnection {
                        override fun onPreScroll(
                            available: Offset,
                            source: NestedScrollSource,
                        ): Offset {
                            val s = sheet ?: return Offset.Zero
                            if (s.isDragging && s.progress < 1f && available.y < 0f) {
                                s.dragBy(available.y)
                                return Offset(0f, available.y)
                            }
                            return Offset.Zero
                        }

                        override fun onPostScroll(
                            consumed: Offset,
                            available: Offset,
                            source: NestedScrollSource,
                        ): Offset {
                            val s = sheet ?: return Offset.Zero
                            if (source == NestedScrollSource.UserInput &&
                                available.y > 0f &&
                                scrollState.value == 0 &&
                                (currentCanCollapse?.invoke() != false)
                            ) {
                                s.dragBy(available.y)
                                return Offset(0f, available.y)
                            }
                            return Offset.Zero
                        }

                        override suspend fun onPreFling(available: Velocity): Velocity {
                            val s = sheet ?: return Velocity.Zero
                            if (s.isDragging) {
                                s.settleIfDragged(available.y)
                                return available
                            }
                            return Velocity.Zero
                        }
                    }
                }
            Modifier.nestedScroll(nestedConnection).verticalScroll(scrollState)
        } else {
            val currentOnScrollAtTop by rememberUpdatedState(onScrollAtTopChanged)
            LaunchedEffect(Unit) { currentOnScrollAtTop?.invoke(true) }
            Modifier
        }
    val bodyMod =
        Modifier
            .fillMaxSize()
            .then(scrollMod)
            .padding(
                start = player.padding.dp + env.fixed(insets.start),
                end = player.padding.dp + env.fixed(insets.end),
                top = env.fixed(insets.top + TOP_ROOM_DP),
                bottom = env.fixed(insets.bottom + 24.dp),
            )
    Column(
        modifier = bodyMod,
        horizontalAlignment = parseHorizontalAlignment(player.align),
        verticalArrangement = if (player.gap > 0f) Arrangement.spacedBy(player.gap.dp) else Arrangement.Top,
    ) {
        RenderColumnChildren(
            blocks = player.blocks,
            env = env,
            grow = !player.scrollable,
        )
    }
}

/**
 * 1:1 Mochy-Music `SkinHeader`: independent overlay `Row` at `top = fixed(insets.top + 20.dp)`
 * leaving `clear = fixed(buttonSize + 22.dp + 10.dp)` for the chevron/menu button.
 */
@Composable
private fun SkinHeader(
    player: MochySkinPlayer,
    insets: MochyPhysicalInsets,
    env: MochyRenderEnv,
) {
    if (player.headerBlocks.isEmpty()) return
    val visible =
        remember(player.headerBlocks, env.conditionCtx) {
            player.headerBlocks.filter { MochyConditionEvaluator.evaluate(it.common.whenExpr, env.conditionCtx) }
        }
    if (visible.isEmpty()) return
    val side = player.menuButtonSpec.side
    val buttonSize = (player.menuButtonSpec.size ?: MENU_BUTTON_DEFAULT_DP.value).dp
    val clear = env.fixed(buttonSize + 22.dp + 10.dp)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(
                    start = env.fixed(insets.start) + if (side == "start") clear else player.padding.dp,
                    end = env.fixed(insets.end) + if (side == "end") clear else player.padding.dp,
                    top = env.fixed(insets.top + 20.dp),
                )
                .height(env.fixed(buttonSize)),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (block in visible) {
            val childWeight =
                if (block is MochyBlock.SpaceBlock && block.common.grow) {
                    Modifier.weight(1f)
                } else if (stretchesInRow(block)) {
                    Modifier.weight(1f)
                } else {
                    Modifier
                }
            RenderMochyBlock(
                block = block,
                env = env,
                parentDirection = "row",
                weightModifier = childWeight,
            )
        }
    }
}

/**
 * Full-screen native 120 Hz Compose renderer for a Mochy custom sub-page (`lyricsPage`, `queuePage`,
 * or custom bottom `sheet`) aligned 1:1 with Mochy-Music `ModulePlayerPage`.
 */
@Composable
internal fun MochySubPageCanvas(
    document: MochySkinDocument,
    player: MochySkinPlayer,
    subPage: MochySubPage,
    fallbackTitle: String,
    settings: Map<String, String>,
    snapshot: MochyRuntimeSnapshot,
    lyricsSnippet: MochyLyricsSnippet,
    lyricClock: MochyLyricClock,
    scrubState: MochyScrubState,
    clock: MochySkinClock,
    actions: MochySkinActions,
    accentColor: Color,
    canTickProvider: () -> Boolean,
    modifier: Modifier = Modifier,
    isModalSheet: Boolean = false,
    lyricsSyncOffsetMs: Int = 0,
) {
    val reducedMotion = rememberReducedMotion()
    val fonts =
        rememberMochyFontSet(
            bundleDirPath = document.bundleDirPath,
            regularRelPath = document.fontRegularPath,
            boldRelPath = document.fontBoldPath,
        )
    val bgColor = remember(subPage.background.colorArgb) { Color(subPage.background.colorArgb) }
    val tones = remember(accentColor) { computeMochyStyleTones(accentColor) }
    val physicalInsets = rememberPhysicalInsets()

    BoxWithConstraints(
        modifier =
            modifier
                .fillMaxSize()
                .background(bgColor)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
    ) {
        val landscape = maxWidth > maxHeight
        val scaleFactor =
            remember(maxWidth, maxHeight, subPage.designWidth, subPage.scale, subPage.scaleSettingKey, settings) {
                resolveScaleFactor(
                    designWidth = subPage.designWidth,
                    baseScale = subPage.scale,
                    scaleSettingKey = subPage.scaleSettingKey,
                    screenShortSideDp = minOf(maxWidth.value, maxHeight.value),
                    settings = settings,
                )
            }

        val isScrubbingNow = scrubState.isScrubbingState.value
        val conditionCtx =
            remember(
                snapshot.isPlaying,
                snapshot.isLiked,
                snapshot.isShuffle,
                snapshot.isRepeatAll,
                snapshot.isRepeatOne,
                snapshot.hasNext,
                snapshot.hasPrevious,
                landscape,
                lyricsSnippet.hasLyrics,
                lyricsSnippet.currentLine,
                snapshot.isLossless,
                snapshot.queueSize,
                snapshot.about,
                isScrubbingNow,
                settings,
            ) {
                MochyConditionContext(
                    isPlaying = snapshot.isPlaying,
                    isLiked = snapshot.isLiked,
                    isShuffle = snapshot.isShuffle,
                    isRepeatAll = snapshot.isRepeatAll,
                    isRepeatOne = snapshot.isRepeatOne,
                    hasNext = snapshot.hasNext,
                    hasPrevious = snapshot.hasPrevious,
                    isLandscape = landscape,
                    hasLyrics = lyricsSnippet.hasLyrics,
                    isLossless = snapshot.isLossless,
                    settings = settings,
                    hasQueue = snapshot.queueSize > 1,
                    hasAbout = snapshot.about.isNotBlank(),
                    isSinging = lyricsSnippet.hasLyrics && snapshot.isPlaying && lyricsSnippet.currentLine.isNotBlank(),
                    isSeeking = isScrubbingNow,
                )
            }

        val needsLiveClock =
            remember(
                subPage.headerBlocks,
                subPage.blocks,
                subPage.background,
                conditionCtx,
                snapshot.isPlaying,
                scrubState.isScrubbingState.value,
            ) {
                doesVisibleTreeNeedLiveClock(
                    blocks = subPage.headerBlocks + subPage.blocks,
                    ctx = conditionCtx,
                    isPlaying = snapshot.isPlaying,
                    isScrubbing = scrubState.isScrubbingState.value,
                    background = subPage.background,
                )
            }
        DriveMochySkinClock(
            clock = clock,
            canTickProvider = canTickProvider,
            needsLiveClock = needsLiveClock,
            isPlaying = snapshot.isPlaying,
        )

        MochyPlayerBackgroundLayer(
            background = subPage.background,
            dimOverride = subPage.dim,
            bundleDirPath = document.bundleDirPath,
            artworkUrl = snapshot.artworkUrl,
            settings = settings,
            clock = clock,
            scrubState = scrubState,
            lyricClock = lyricClock,
            isPlaying = snapshot.isPlaying,
            reducedMotion = reducedMotion,
            scaleFactor = scaleFactor,
            accentColor = accentColor,
            tones = tones,
            bgColor = bgColor,
        )

        val mergedKeyframes =
            remember(player.keyframes, subPage.keyframes) {
                if (subPage.keyframes.isEmpty()) player.keyframes else player.keyframes + subPage.keyframes
            }

        val env =
            MochyRenderEnv(
                document = document,
                player = player,
                keyframes = mergedKeyframes,
                scaleFactor = scaleFactor,
                conditionCtx = conditionCtx,
                settings = settings,
                snapshot = snapshot,
                lyricsSnippet = lyricsSnippet,
                lyricClock = lyricClock,
                lyricsSyncOffsetMs = lyricsSyncOffsetMs,
                scrubState = scrubState,
                clock = clock,
                fonts = fonts,
                accentColor = accentColor,
                tones = tones,
                backgroundColor = bgColor,
                actions = actions,
                reducedMotion = reducedMotion,
                layoutAlign = subPage.align,
                inSubPage = true,
                subPagePaddingDp = subPage.padding,
                coverMotionOverlay = null,
                onCoverSlotMeasured = null,
                onClearCoverSlot = null,
                coverVisibilityAlpha = null,
            )

        val showFallbackHeader =
            remember(subPage.showHeader, subPage.headerBlocks, subPage.blocks, conditionCtx, isModalSheet) {
                !isModalSheet &&
                    subPage.showHeader &&
                    subPage.headerBlocks.isEmpty() &&
                    !containsCloseAction(subPage.blocks, conditionCtx)
            }

        ScaledContent(scaleFactor) {
            val topChrome =
                if (isModalSheet) {
                    16.dp
                } else {
                    env.fixed(physicalInsets.top) + if (player.handle) 40.dp else 12.dp
                }
            val bottomChrome = env.fixed(physicalInsets.bottom) + 16.dp
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .then(if (subPage.scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                        .padding(
                            start = subPage.padding.dp + env.fixed(physicalInsets.start),
                            end = subPage.padding.dp + env.fixed(physicalInsets.end),
                            top = topChrome,
                            bottom = bottomChrome,
                        ),
                horizontalAlignment = parseHorizontalAlignment(subPage.align),
                verticalArrangement = if (subPage.gap > 0f) Arrangement.spacedBy(subPage.gap.dp) else Arrangement.Top,
            ) {
                if (subPage.headerBlocks.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        for (hdr in subPage.headerBlocks) {
                            val wMod = if (stretchesInRow(hdr)) Modifier.weight(1f) else Modifier
                            RenderMochyBlock(block = hdr, env = env, parentDirection = "row", weightModifier = wMod)
                        }
                    }
                } else if (showFallbackHeader) {
                    MochySubPageFallbackHeader(
                        title = fallbackTitle,
                        fonts = fonts,
                        onClose = actions.onClose,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    )
                }
                RenderColumnChildren(
                    blocks = subPage.blocks,
                    env = env,
                    grow = !subPage.scrollable,
                )
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.RenderColumnChildren(
    blocks: List<MochyBlock>,
    env: MochyRenderEnv,
    grow: Boolean,
) {
    for (block in blocks) {
        if (!MochyConditionEvaluator.evaluate(block.common.whenExpr, env.conditionCtx)) continue
        when {
            block is MochyBlock.SpaceBlock && block.common.grow && grow -> Spacer(Modifier.weight(1f))
            block is MochyBlock.SpaceBlock -> Spacer(Modifier.height(block.size.dp))
            fillsColumn(block) && grow ->
                RenderMochyBlock(
                    block = block,
                    env = env,
                    parentDirection = "column",
                    weightModifier = Modifier.weight(1f),
                    parentHasBoundedHeight = true,
                    canGrow = true,
                )
            fillsColumn(block) ->
                RenderMochyBlock(
                    block = block,
                    env = env,
                    parentDirection = "column",
                    weightModifier = Modifier.height(FILL_HEIGHT_WHEN_SCROLLING_DP),
                    parentHasBoundedHeight = true,
                    canGrow = false,
                )
            block.common.grow && grow ->
                RenderMochyBlock(
                    block = block,
                    env = env,
                    parentDirection = "column",
                    weightModifier = Modifier.weight(1f),
                    parentHasBoundedHeight = true,
                    canGrow = true,
                )
            else ->
                RenderMochyBlock(
                    block = block,
                    env = env,
                    parentDirection = "column",
                    weightModifier = Modifier,
                    parentHasBoundedHeight = false,
                    canGrow = grow,
                )
        }
    }
}

@Composable
private fun MochySubPageFallbackHeader(
    title: String,
    fonts: MochyFontSet,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberVibraHaptics()
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            style =
                TextStyle(
                    fontFamily = fonts.bold,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 18.sp,
                ),
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Box(
            modifier =
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.12f), CircleShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {
                            haptics.press()
                            onClose()
                        },
                    ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(VibraIcons.ChevronDown),
                contentDescription = stringResource(R.string.vibra_back),
                tint = Color.White,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

// ---- Pre-blurred cached bitmaps (0 live RenderEffect FBO allocations) -------------------------

private data class MochyPreBlurredArtwork(
    val bitmap: ImageBitmap,
    val avgLuminance: Float,
)

private val MochyPreBlurredCache = LruCache<String, MochyPreBlurredArtwork>(24)
private val MochyPreBlurredFileCache = LruCache<String, ImageBitmap>(16)

@Composable
private fun rememberMochyPreBlurredFile(
    file: File?,
    blurDp: Float,
): ImageBitmap? {
    val stackRadius = (blurDp / 3f).roundToInt().coerceIn(2, 20)
    val cacheKey = remember(file?.path, stackRadius) { file?.let { "${it.path}#f$stackRadius" } }
    var result by remember { mutableStateOf(cacheKey?.let { MochyPreBlurredFileCache.get(it) }) }
    var loadedKey by remember { mutableStateOf(if (result != null) cacheKey else null) }

    LaunchedEffect(cacheKey) {
        if (file == null || cacheKey == null) {
            result = null
            loadedKey = null
            return@LaunchedEffect
        }
        if (loadedKey == cacheKey && result != null) return@LaunchedEffect
        MochyPreBlurredFileCache.get(cacheKey)?.let { cached ->
            result = cached
            loadedKey = cacheKey
            return@LaunchedEffect
        }
        val computed =
            withContext(Dispatchers.Default) {
                MochyPreBlurredFileCache.get(cacheKey)?.let { return@withContext it }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                runCatching { BitmapFactory.decodeFile(file.path, bounds) }.getOrNull()
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
                val maxOrig = maxOf(bounds.outWidth, bounds.outHeight)
                var sample = 1
                while (maxOrig / (sample * 2) >= 128) sample *= 2
                val decodeOpts =
                    BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                val raw = runCatching { BitmapFactory.decodeFile(file.path, decodeOpts) }.getOrNull() ?: return@withContext null
                val maxTarget = 128
                val scale = minOf(1f, maxTarget.toFloat() / maxOf(raw.width, raw.height).toFloat())
                val outW = (raw.width * scale).roundToInt().coerceAtLeast(8)
                val outH = (raw.height * scale).roundToInt().coerceAtLeast(8)
                val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                val canvas = AndroidCanvas(out)
                val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG)
                canvas.drawBitmap(raw, null, AndroidRect(0, 0, outW, outH), paint)
                if (raw !== out) raw.recycle()
                mochyStackBlurArgb(out, stackRadius)
                out.asImageBitmap().also { MochyPreBlurredFileCache.put(cacheKey, it) }
            }
        if (computed != null) {
            result = computed
            loadedKey = cacheKey
        }
    }
    return result
}

/**
 * Decodes artwork into a 72x72 bitmap off the Main Thread, applies StackBlur, and optionally bakes
 * Mochy's `CoverFootMask` alpha gradient (lower half) directly into the bitmap alpha channel for
 * single-pass, zero-second-FBO `Cover.bleed` rendering at 120 Hz.
 */
@Composable
private fun rememberMochyPreBlurredArtwork(
    artworkUrl: String?,
    blurDp: Float,
    bakeFootMask: Boolean = false,
    softDecalEdges: Boolean = false,
    aspect: Float = 1f,
): MochyPreBlurredArtwork? {
    val cleanUrl = artworkUrl?.takeIf { it.isNotBlank() }
    val stackRadius = (blurDp / 4f).roundToInt().coerceIn(2, 22)
    val aspectKey = if (softDecalEdges) (aspect.coerceIn(0.25f, 4f) * 100f).roundToInt() else 100
    val cacheKey =
        remember(cleanUrl, stackRadius, bakeFootMask, softDecalEdges, aspectKey) {
            cleanUrl?.let {
                when {
                    bakeFootMask -> "$it#$stackRadius#foot"
                    softDecalEdges -> "$it#$stackRadius#decal#$aspectKey"
                    else -> "$it#$stackRadius"
                }
            }
        }
    val context = LocalContext.current
    val appContext = context.applicationContext
    var result by remember { mutableStateOf(cacheKey?.let { MochyPreBlurredCache.get(it) }) }
    var loadedKey by remember { mutableStateOf(if (result != null) cacheKey else null) }

    LaunchedEffect(cacheKey) {
        if (cleanUrl == null || cacheKey == null) {
            result = null
            loadedKey = null
            return@LaunchedEffect
        }
        if (loadedKey == cacheKey && result != null) return@LaunchedEffect
        MochyPreBlurredCache.get(cacheKey)?.let { cached ->
            result = cached
            loadedKey = cacheKey
            return@LaunchedEffect
        }
        val computed =
            withContext(Dispatchers.Default) {
                MochyPreBlurredCache.get(cacheKey)?.let { return@withContext it }
                val loader = SingletonImageLoader.get(appContext)
                val req =
                    ImageRequest
                        .Builder(appContext)
                        .data(cleanUrl.resize(96, 96))
                        .size(96)
                        .allowHardware(false)
                        .build()
                val rawBmp =
                    try {
                        (loader.execute(req) as? SuccessResult)?.image?.toBitmap()
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        null
                    } ?: return@withContext null

                if (softDecalEdges) {
                    val safeAspect = aspect.coerceIn(0.25f, 4f)
                    val innerW = if (safeAspect >= 1f) 72 else (72f * safeAspect).roundToInt().coerceIn(28, 72)
                    val innerH = if (safeAspect >= 1f) (72f / safeAspect).roundToInt().coerceIn(28, 72) else 72
                    val decalRadius = stackRadius.coerceIn(6, 20)
                    val pad = (decalRadius + 4).coerceIn(10, 24)
                    val outW = innerW + pad * 2
                    val outH = innerH + pad * 2
                    val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                    val canvas = AndroidCanvas(out)
                    val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG)
                    // Center-crop rawBmp to match `safeAspect` before padding so edges blur into alpha=0 cleanly (TileMode.DECAL).
                    val rawW = rawBmp.width.coerceAtLeast(1)
                    val rawH = rawBmp.height.coerceAtLeast(1)
                    val rawAspect = rawW.toFloat() / rawH.toFloat()
                    val srcRect =
                        if (rawAspect > safeAspect) {
                            val cropW = (rawH * safeAspect).roundToInt().coerceIn(1, rawW)
                            val left = (rawW - cropW) / 2
                            AndroidRect(left, 0, left + cropW, rawH)
                        } else {
                            val cropH = (rawW / safeAspect).roundToInt().coerceIn(1, rawH)
                            val top = (rawH - cropH) / 2
                            AndroidRect(0, top, rawW, top + cropH)
                        }
                    canvas.drawBitmap(rawBmp, srcRect, AndroidRect(pad, pad, pad + innerW, pad + innerH), paint)
                    mochyStackBlurArgb(out, decalRadius)
                    MochyPreBlurredArtwork(bitmap = out.asImageBitmap(), avgLuminance = 0.5f).also {
                        MochyPreBlurredCache.put(cacheKey, it)
                    }
                } else {
                    val size = 72
                    val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                    val canvas = AndroidCanvas(out)
                    val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG)
                    canvas.drawBitmap(rawBmp, null, AndroidRect(0, 0, size, size), paint)
                    val avgLum = mochyStackBlurAndLuminance(out, stackRadius)
                    if (bakeFootMask) {
                        val footH = size / 2
                        val footBmp = Bitmap.createBitmap(size, footH, Bitmap.Config.ARGB_8888)
                        val srcPix = IntArray(size * footH)
                        out.getPixels(srcPix, 0, size, 0, size - footH, size, footH)
                        // Exact Mochy-Music CoverFootMask stops (ModulePlayerStyle.kt:694-701).
                        for (row in 0 until footH) {
                            val f = row.toFloat() / (footH - 1).coerceAtLeast(1).toFloat()
                            val maskAlpha =
                                when {
                                    f <= 0.40f -> (f / 0.40f) * 0.92f
                                    f <= 0.60f -> 0.92f + (0.86f - 0.92f) * ((f - 0.40f) / 0.20f)
                                    f <= 0.76f -> 0.86f + (0.58f - 0.86f) * ((f - 0.60f) / 0.16f)
                                    f <= 0.90f -> 0.58f + (0.18f - 0.58f) * ((f - 0.76f) / 0.14f)
                                    else -> 0.18f * (1f - ((f - 0.90f) / 0.10f)).coerceIn(0f, 1f)
                                }
                            val aInt = (maskAlpha * 255f).roundToInt().coerceIn(0, 255)
                            val rowStart = row * size
                            for (col in 0 until size) {
                                srcPix[rowStart + col] = (aInt shl 24) or (srcPix[rowStart + col] and 0x00FFFFFF)
                            }
                        }
                        footBmp.setPixels(srcPix, 0, size, 0, 0, size, footH)
                        out.recycle()
                        MochyPreBlurredArtwork(bitmap = footBmp.asImageBitmap(), avgLuminance = avgLum).also {
                            MochyPreBlurredCache.put(cacheKey, it)
                        }
                    } else {
                        MochyPreBlurredArtwork(bitmap = out.asImageBitmap(), avgLuminance = avgLum).also {
                            MochyPreBlurredCache.put(cacheKey, it)
                        }
                    }
                }
            }
        if (computed != null) {
            result = computed
            loadedKey = cacheKey
        }
    }
    return result
}

private fun mochyStackBlurArgb(
    bitmap: Bitmap,
    radius: Int,
) {
    val w = bitmap.width
    val h = bitmap.height
    val wh = w * h
    val pix = IntArray(wh)
    bitmap.getPixels(pix, 0, w, 0, 0, w, h)
    val wm = w - 1
    val hm = h - 1
    val div = radius + radius + 1
    val a = IntArray(wh)
    val r = IntArray(wh)
    val g = IntArray(wh)
    val b = IntArray(wh)
    val vmin = IntArray(maxOf(w, h))
    var divsum = (div + 1) shr 1
    divsum *= divsum
    val dv = IntArray(256 * divsum) { it / divsum }
    val stack = Array(div) { IntArray(4) }
    val r1 = radius + 1
    var yi = 0
    var yw = 0

    for (y in 0 until h) {
        var ainsum = 0
        var rinsum = 0
        var ginsum = 0
        var binsum = 0
        var aoutsum = 0
        var routsum = 0
        var goutsum = 0
        var boutsum = 0
        var asum = 0
        var rsum = 0
        var gsum = 0
        var bsum = 0
        for (i in -radius..radius) {
            val p = pix[yi + minOf(wm, maxOf(i, 0))]
            val sir = stack[i + radius]
            val pa = (p ushr 24) and 0xff
            val pr = (p shr 16) and 0xff
            val pg = (p shr 8) and 0xff
            val pb = p and 0xff
            sir[0] = pa
            sir[1] = (pr * pa + 127) / 255
            sir[2] = (pg * pa + 127) / 255
            sir[3] = (pb * pa + 127) / 255
            val rbs = r1 - abs(i)
            asum += sir[0] * rbs
            rsum += sir[1] * rbs
            gsum += sir[2] * rbs
            bsum += sir[3] * rbs
            if (i > 0) {
                ainsum += sir[0]
                rinsum += sir[1]
                ginsum += sir[2]
                binsum += sir[3]
            } else {
                aoutsum += sir[0]
                routsum += sir[1]
                goutsum += sir[2]
                boutsum += sir[3]
            }
        }
        var stackpointer = radius
        for (x in 0 until w) {
            a[yi] = dv[asum]
            r[yi] = dv[rsum]
            g[yi] = dv[gsum]
            b[yi] = dv[bsum]
            asum -= aoutsum
            rsum -= routsum
            gsum -= goutsum
            bsum -= boutsum
            val stackstart = stackpointer - radius + div
            var sir = stack[stackstart % div]
            aoutsum -= sir[0]
            routsum -= sir[1]
            goutsum -= sir[2]
            boutsum -= sir[3]
            if (y == 0) vmin[x] = minOf(x + radius + 1, wm)
            val p = pix[yw + vmin[x]]
            val pa = (p ushr 24) and 0xff
            val pr = (p shr 16) and 0xff
            val pg = (p shr 8) and 0xff
            val pb = p and 0xff
            sir[0] = pa
            sir[1] = (pr * pa + 127) / 255
            sir[2] = (pg * pa + 127) / 255
            sir[3] = (pb * pa + 127) / 255
            ainsum += sir[0]
            rinsum += sir[1]
            ginsum += sir[2]
            binsum += sir[3]
            asum += ainsum
            rsum += rinsum
            gsum += ginsum
            bsum += binsum
            stackpointer = (stackpointer + 1) % div
            sir = stack[stackpointer]
            aoutsum += sir[0]
            routsum += sir[1]
            goutsum += sir[2]
            boutsum += sir[3]
            ainsum -= sir[0]
            rinsum -= sir[1]
            ginsum -= sir[2]
            binsum -= sir[3]
            yi++
        }
        yw += w
    }

    for (x in 0 until w) {
        var ainsum = 0
        var rinsum = 0
        var ginsum = 0
        var binsum = 0
        var aoutsum = 0
        var routsum = 0
        var goutsum = 0
        var boutsum = 0
        var asum = 0
        var rsum = 0
        var gsum = 0
        var bsum = 0
        var yp = -radius * w
        for (i in -radius..radius) {
            yi = maxOf(0, yp) + x
            val sir = stack[i + radius]
            sir[0] = a[yi]
            sir[1] = r[yi]
            sir[2] = g[yi]
            sir[3] = b[yi]
            val rbs = r1 - abs(i)
            asum += sir[0] * rbs
            rsum += sir[1] * rbs
            gsum += sir[2] * rbs
            bsum += sir[3] * rbs
            if (i > 0) {
                ainsum += sir[0]
                rinsum += sir[1]
                ginsum += sir[2]
                binsum += sir[3]
            } else {
                aoutsum += sir[0]
                routsum += sir[1]
                goutsum += sir[2]
                boutsum += sir[3]
            }
            if (i < hm) yp += w
        }
        yi = x
        var stackpointer = radius
        for (y in 0 until h) {
            val ca = dv[asum]
            if (ca <= 0) {
                pix[yi] = 0
            } else {
                val cr = ((dv[rsum] * 255) / ca).coerceIn(0, 255)
                val cg = ((dv[gsum] * 255) / ca).coerceIn(0, 255)
                val cb = ((dv[bsum] * 255) / ca).coerceIn(0, 255)
                pix[yi] = (ca shl 24) or (cr shl 16) or (cg shl 8) or cb
            }
            asum -= aoutsum
            rsum -= routsum
            gsum -= goutsum
            bsum -= boutsum
            val stackstart = stackpointer - radius + div
            var sir = stack[stackstart % div]
            aoutsum -= sir[0]
            routsum -= sir[1]
            goutsum -= sir[2]
            boutsum -= sir[3]
            if (x == 0) vmin[y] = minOf(y + r1, hm) * w
            val p = x + vmin[y]
            sir[0] = a[p]
            sir[1] = r[p]
            sir[2] = g[p]
            sir[3] = b[p]
            ainsum += sir[0]
            rinsum += sir[1]
            ginsum += sir[2]
            binsum += sir[3]
            asum += ainsum
            rsum += rinsum
            gsum += ginsum
            bsum += binsum
            stackpointer = (stackpointer + 1) % div
            sir = stack[stackpointer]
            aoutsum += sir[0]
            routsum += sir[1]
            goutsum += sir[2]
            boutsum += sir[3]
            ainsum -= sir[0]
            rinsum -= sir[1]
            ginsum -= sir[2]
            binsum -= sir[3]
            yi += w
        }
    }
    bitmap.setPixels(pix, 0, w, 0, 0, w, h)
}

private fun mochyStackBlurAndLuminance(
    bitmap: Bitmap,
    radius: Int,
): Float {
    val w = bitmap.width
    val h = bitmap.height
    val wh = w * h
    val pix = IntArray(wh)
    bitmap.getPixels(pix, 0, w, 0, 0, w, h)
    val wm = w - 1
    val hm = h - 1
    val div = radius + radius + 1
    val r = IntArray(wh)
    val g = IntArray(wh)
    val b = IntArray(wh)
    val vmin = IntArray(maxOf(w, h))
    var divsum = (div + 1) shr 1
    divsum *= divsum
    val dv = IntArray(256 * divsum) { it / divsum }
    val stack = Array(div) { IntArray(3) }
    val r1 = radius + 1
    var yi = 0
    var yw = 0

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
            var sir = stack[stackstart % div]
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
            sir = stack[stackpointer]
            routsum += sir[0]
            goutsum += sir[1]
            boutsum += sir[2]
            rinsum -= sir[0]
            ginsum -= sir[1]
            binsum -= sir[2]
            yi++
        }
        yw += w
    }

    var lumSum = 0.0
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
            val cr = dv[rsum]
            val cg = dv[gsum]
            val cb = dv[bsum]
            pix[yi] = (0xff shl 24) or (cr shl 16) or (cg shl 8) or cb
            lumSum += 0.2126 * cr + 0.7152 * cg + 0.0722 * cb
            rsum -= routsum
            gsum -= goutsum
            bsum -= boutsum
            val stackstart = stackpointer - radius + div
            var sir = stack[stackstart % div]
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
            sir = stack[stackpointer]
            routsum += sir[0]
            goutsum += sir[1]
            boutsum += sir[2]
            rinsum -= sir[0]
            ginsum -= sir[1]
            binsum -= sir[2]
            yi += w
        }
    }
    bitmap.setPixels(pix, 0, w, 0, 0, w, h)
    return (lumSum / (wh * 255.0)).toFloat().coerceIn(0f, 1f)
}

// ---- Backgrounds (including `liveCover` fallback) --------------------------------------------

@Composable
private fun MochyPlayerBackgroundLayer(
    background: MochyBackground,
    dimOverride: Float,
    bundleDirPath: String?,
    artworkUrl: String?,
    settings: Map<String, String>,
    clock: MochySkinClock,
    scrubState: MochyScrubState,
    lyricClock: MochyLyricClock,
    isPlaying: Boolean,
    reducedMotion: Boolean,
    scaleFactor: Float,
    accentColor: Color,
    tones: MochyStyleTones,
    bgColor: Color,
) {
    val bg = background
    val layers =
        remember(bg) {
            if (bg.layers.isNotEmpty()) {
                bg.layers
            } else {
                listOf(
                    MochyBackgroundLayer(
                        type = bg.type,
                        colorArgb = bg.colorArgb,
                        colorsArgb = bg.colorsArgb,
                        gradientDirection = bg.gradientDirection,
                        shaderPath = bg.shaderPath,
                        blurRadius = bg.blurRadius,
                        dim = bg.dim,
                    ),
                )
            }
        }

    for (layer in layers) {
        val isLiveCover = layer.type == "livecover"
        val effectiveType = if (isLiveCover) layer.fallbackType ?: "blurredcover" else layer.type
        val effectiveBlur = if (isLiveCover && layer.fallbackBlurRadius > 0f) layer.fallbackBlurRadius else layer.blurRadius
        val effectiveDim = if (isLiveCover && layer.fallbackDim > 0f) layer.fallbackDim else layer.dim
        val effectiveColorArgb = if (isLiveCover && layer.fallbackColorArgb != null) layer.fallbackColorArgb else layer.colorArgb
        val effectiveColorTokens =
            if (isLiveCover && layer.fallbackColorTokens.isNotEmpty()) layer.fallbackColorTokens else layer.colorTokens
        val effectiveColorsArgb =
            if (isLiveCover && layer.fallbackColorsArgb.isNotEmpty()) layer.fallbackColorsArgb else layer.colorsArgb
        val effectiveShaderPath =
            if (isLiveCover && !layer.fallbackShaderPath.isNullOrBlank()) layer.fallbackShaderPath else layer.shaderPath

        when (effectiveType) {
            "color", "solid" -> {
                if (layers.size > 1 || isLiveCover) {
                    Box(Modifier.fillMaxSize().background(Color(effectiveColorArgb).copy(alpha = layer.opacity.coerceIn(0f, 1f))))
                }
            }
            "gradient", "darkgradient" -> {
                val colors =
                    remember(effectiveColorTokens, effectiveColorsArgb, accentColor, tones, bgColor, settings) {
                        when {
                            effectiveColorTokens.size >= 2 ->
                                effectiveColorTokens.map { tok ->
                                    resolveBackgroundTokenColor(tok, accentColor, tones, bgColor, settings)
                                }
                            effectiveColorsArgb.size >= 2 -> effectiveColorsArgb.map { Color(it) }
                            else -> listOf(bgColor, Color.Black)
                        }
                    }
                val brush =
                    remember(colors, layer.gradientDirection) {
                        buildMochyGradientBrush(colors, layer.gradientDirection)
                    }
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = layer.opacity.coerceIn(0f, 1f) }
                        .background(brush),
                )
            }
            "image" -> {
                val ref = layer.imageRef
                if (!ref.isNullOrBlank() && !bundleDirPath.isNullOrBlank()) {
                    var resolvedFile by remember(bundleDirPath, ref) { mutableStateOf<File?>(null) }
                    LaunchedEffect(bundleDirPath, ref) {
                        resolvedFile =
                            withContext(Dispatchers.IO) {
                                MochySkinBundleStore.resolveAssetFile(File(bundleDirPath), ref)
                            }
                    }
                    val file = resolvedFile
                    if (file != null) {
                        val context = LocalContext.current
                        val driftEnabled = layer.driftSpeed > 0f && !reducedMotion
                        val imgMod =
                            Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    alpha = layer.opacity.coerceIn(0f, 1f)
                                    if (driftEnabled) {
                                        val phase = sin((clock.timeSecState.floatValue * layer.driftSpeed * 0.08f).toDouble()).toFloat()
                                        scaleX = 1.08f
                                        scaleY = 1.08f
                                        translationX = phase * 18f * scaleFactor
                                    }
                                }
                        if (effectiveBlur > 0.1f) {
                            val preBlurredFile = rememberMochyPreBlurredFile(file = file, blurDp = effectiveBlur)
                            if (preBlurredFile != null) {
                                Image(
                                    bitmap = preBlurredFile,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = imgMod,
                                )
                            }
                        } else {
                            AsyncImage(
                                model = remember(file) { ImageRequest.Builder(context).data(file).size(1080, 1920).build() },
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = imgMod,
                            )
                        }
                    }
                }
            }
            "cover", "artwork", "playingcover", "blurredcover", "coverblur", "ambient" -> {
                val isSoft =
                    effectiveType == "blurredcover" ||
                        effectiveType == "coverblur" ||
                        effectiveType == "ambient" ||
                        effectiveType == "playingcover" ||
                        effectiveBlur > 0f
                val blurDpVal =
                    when {
                        effectiveBlur > 0f -> (effectiveBlur * 1.4f).coerceIn(14f, 84f)
                        isSoft -> 56f
                        else -> 0f
                    }
                val preBlurred =
                    if (isSoft) {
                        rememberMochyPreBlurredArtwork(artworkUrl = artworkUrl, blurDp = blurDpVal)
                    } else {
                        null
                    }
                val brightExtraDim =
                    if (preBlurred != null && preBlurred.avgLuminance > 0.35f) {
                        ((preBlurred.avgLuminance - 0.35f) / 0.65f).coerceIn(0f, 1f) * 0.58f
                    } else {
                        0f
                    }

                Box(Modifier.fillMaxSize()) {
                    if (isSoft && preBlurred != null) {
                        Image(
                            bitmap = preBlurred.bitmap,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .graphicsLayer { alpha = layer.opacity.coerceIn(0f, 1f) },
                        )
                    } else if (!isSoft && !artworkUrl.isNullOrBlank()) {
                        VibraArtwork(
                            url = artworkUrl,
                            shape = RoundedCornerShape(0.dp),
                            sizePx = SmallArtworkPx,
                            contentDescription = null,
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .graphicsLayer { alpha = layer.opacity.coerceIn(0f, 1f) },
                        )
                    } else {
                        val fallbackBrush =
                            remember(accentColor, bgColor) {
                                val top =
                                    Color(
                                        red = (accentColor.red * 0.42f + bgColor.red * 0.25f).coerceIn(0f, 1f),
                                        green = (accentColor.green * 0.42f + bgColor.green * 0.25f).coerceIn(0f, 1f),
                                        blue = (accentColor.blue * 0.42f + bgColor.blue * 0.25f).coerceIn(0f, 1f),
                                        alpha = 1f,
                                    )
                                val mid =
                                    Color(
                                        red = (accentColor.red * 0.24f + bgColor.red * 0.45f).coerceIn(0f, 1f),
                                        green = (accentColor.green * 0.24f + bgColor.green * 0.45f).coerceIn(0f, 1f),
                                        blue = (accentColor.blue * 0.24f + bgColor.blue * 0.45f).coerceIn(0f, 1f),
                                        alpha = 1f,
                                    )
                                Brush.verticalGradient(listOf(top, mid, bgColor))
                            }
                        Box(
                            Modifier
                                .fillMaxSize()
                                .graphicsLayer { alpha = layer.opacity.coerceIn(0f, 1f) }
                                .background(fallbackBrush),
                        )
                    }
                    if (effectiveDim > 0.001f) {
                        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = effectiveDim.coerceIn(0f, 0.9f))))
                        if (brightExtraDim > 0.01f) {
                            val brightScrim =
                                remember(brightExtraDim) {
                                    Brush.verticalGradient(
                                        listOf(
                                            Color.Black.copy(alpha = (brightExtraDim * 0.72f).coerceIn(0f, 0.62f)),
                                            Color.Black.copy(alpha = (brightExtraDim * 0.96f).coerceIn(0f, 0.72f)),
                                            Color.Black.copy(alpha = (brightExtraDim * 1.20f).coerceIn(0f, 0.80f)),
                                        ),
                                    )
                                }
                            Box(Modifier.fillMaxSize().background(brightScrim))
                        }
                    } else if (isSoft) {
                        val softScrim =
                            remember(brightExtraDim) {
                                Brush.verticalGradient(
                                    listOf(
                                        Color.Black.copy(alpha = (0.26f + brightExtraDim * 0.55f).coerceIn(0f, 0.72f)),
                                        Color.Black.copy(alpha = (0.34f + brightExtraDim * 0.70f).coerceIn(0f, 0.78f)),
                                        Color.Black.copy(alpha = (0.48f + brightExtraDim * 0.85f).coerceIn(0f, 0.84f)),
                                    ),
                                )
                            }
                        Box(Modifier.fillMaxSize().background(softScrim))
                    } else {
                        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.28f)))
                    }
                }
            }
            "shader" -> {
                if (!effectiveShaderPath.isNullOrBlank()) {
                    val resolvedColorUniforms =
                        remember(layer.colorUniforms, layer.colorUniformTokens, accentColor, tones, settings) {
                            if (layer.colorUniformTokens.isEmpty()) {
                                layer.colorUniforms
                            } else {
                                buildMap(layer.colorUniforms.size + layer.colorUniformTokens.size) {
                                    putAll(layer.colorUniforms)
                                    for ((k, tok) in layer.colorUniformTokens) {
                                        resolveMochyColorWithTones(tok, layer.colorUniforms[k], accentColor, tones, settings)
                                            ?.let { put(k, it.toArgb().toLong() and 0xFFFFFFFFL) }
                                    }
                                }
                            }
                        }
                    MochyAgslShaderBox(
                        block =
                            MochyBlock.ShaderBlock(
                                common = MochyBlockCommon(),
                                shaderPath = effectiveShaderPath,
                                uniforms = layer.uniforms,
                                colorUniforms = resolvedColorUniforms,
                                fallbackColorArgb = effectiveColorArgb,
                            ),
                        bundleDirPath = bundleDirPath,
                        clock = clock,
                        scrubState = scrubState,
                        lyricClock = lyricClock,
                        isPlaying = isPlaying,
                        scaleFactor = scaleFactor,
                        accentColor = accentColor,
                        backgroundColor = bgColor,
                        cornerDp = 0.dp,
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .graphicsLayer { alpha = layer.opacity.coerceIn(0f, 1f) },
                    )
                }
            }
        }
    }

    val dim = maxOf(dimOverride, bg.dim).coerceIn(0f, 0.9f)
    if (dim > 0.001f) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = dim)))
    }
}

// ---- Zero-recomposition SkinAnimator (states + triggers + enter + timelines + motions) -------

private class TriggerAnimationState(
    val spec: MochyOnTriggerSpec,
    val kfSpec: MochyKeyframeSpec?,
    val elapsed: Animatable<Float, AnimationVector1D>,
    val totalMs: Float,
)

@Composable
private fun rememberStateWeights(
    common: MochyBlockCommon,
    env: MochyRenderEnv,
): List<Animatable<Float, AnimationVector1D>> {
    if (common.states.isEmpty()) return emptyList()
    val weights =
        remember(common.states) {
            common.states.map { st ->
                Animatable(if (MochyConditionEvaluator.evaluate(st.condition, env.conditionCtx)) 1f else 0f)
            }
        }
    val currentCtx = rememberUpdatedState(env.conditionCtx)
    val currentReduced = rememberUpdatedState(env.reducedMotion)
    LaunchedEffect(common.states, common.transition) {
        val transition = common.transition
        coroutineScope {
            common.states.forEachIndexed { idx, st ->
                launch {
                    snapshotFlow { MochyConditionEvaluator.evaluate(st.condition, currentCtx.value) }
                        .distinctUntilChanged()
                        .collect { active ->
                            val target = if (active) 1f else 0f
                            when {
                                currentReduced.value || transition == null || transition.durationMs == 0 ->
                                    weights[idx].snapTo(target)
                                transition.spring ->
                                    weights[idx].animateTo(target, spring(dampingRatio = 0.62f, stiffness = 260f))
                                else ->
                                    weights[idx].animateTo(
                                        target,
                                        tween(
                                            durationMillis = transition.durationMs,
                                            easing = MochyKeyframeSampler.resolveEasing(transition.easing),
                                        ),
                                    )
                            }
                        }
                }
            }
        }
    }
    return weights
}

@Composable
private fun rememberEnterProgress(
    enter: MochyEnterSpec?,
    trackId: String,
    reducedMotion: Boolean,
): Animatable<Float, AnimationVector1D>? {
    if (enter == null) return null
    val key = if (enter.eachSong) trackId else Unit
    val anim = remember(enter) { Animatable(if (reducedMotion) 1f else 0f) }
    LaunchedEffect(enter, key, reducedMotion) {
        if (reducedMotion) {
            anim.snapTo(1f)
            return@LaunchedEffect
        }
        anim.snapTo(0f)
        if (enter.delayMs > 0) delay(enter.delayMs.toLong())
        anim.animateTo(1f, tween(durationMillis = enter.durationMs.coerceAtLeast(1), easing = FastOutSlowInEasing))
    }
    return anim
}

@Composable
private fun rememberOnTriggerRuns(
    common: MochyBlockCommon,
    env: MochyRenderEnv,
    tapCount: Int,
): List<TriggerAnimationState> {
    if ((common.onTriggers.isEmpty() && common.offTriggers.isEmpty()) || env.reducedMotion) return emptyList()
    val runs =
        remember(common.onTriggers, common.offTriggers, env.keyframes) {
            buildList(common.onTriggers.size + common.offTriggers.size) {
                for (trigger in common.onTriggers + common.offTriggers) {
                    val kf = trigger.inlineKeyframes ?: env.keyframes[trigger.keyframesName.lowercase()]
                    val cycles = if (trigger.repeat == "pingpong") 2f else 1f
                    val total = (trigger.delayMs + trigger.durationMs * cycles).coerceAtLeast(1f)
                    add(
                        TriggerAnimationState(
                            spec = trigger,
                            kfSpec = kf,
                            elapsed = Animatable(total),
                            totalMs = total,
                        ),
                    )
                }
            }
        }
    val onCount = common.onTriggers.size
    for (idx in runs.indices) {
        val run = runs[idx]
        val isOff = idx >= onCount
        val trigger = run.spec
        if (!isOff && trigger.event == "beat") {
            LaunchedEffect(run, env.clock, env.snapshot.isPlaying) {
                if (!env.snapshot.isPlaying) return@LaunchedEffect
                val bands = FloatArray(4)
                var armed = true
                var lastNs = 0L
                snapshotFlow {
                    sampleProceduralAudioBandsInto(env.clock.timeSecState.floatValue, env.clock.audioEnvelopeState.floatValue, bands)
                    bands[1]
                }.collect { bass ->
                    val now = System.nanoTime()
                    if (armed && bass > 0.62f && now - lastNs > 160_000_000L) {
                        armed = false
                        lastNs = now
                        launch {
                            run.elapsed.snapTo(0f)
                            run.elapsed.animateTo(run.totalMs, tween(run.totalMs.toInt().coerceAtLeast(1), easing = LinearEasing))
                        }
                    } else if (bass < 0.42f) {
                        armed = true
                    }
                }
            }
            continue
        }
        if (trigger.event == "like" || trigger.event == "unlike") {
            val wantLiked = if (!isOff) trigger.event == "like" else trigger.event == "unlike"
            val lastTrackRef = remember(idx, trigger.event, isOff) { mutableStateOf(env.snapshot.trackId) }
            val lastLikedRef = remember(idx, trigger.event, isOff) { mutableStateOf(env.snapshot.isLiked) }
            LaunchedEffect(env.snapshot.trackId, env.snapshot.isLiked) {
                val sameTrack = lastTrackRef.value == env.snapshot.trackId
                val flipped = lastLikedRef.value != env.snapshot.isLiked
                lastTrackRef.value = env.snapshot.trackId
                lastLikedRef.value = env.snapshot.isLiked
                if (sameTrack && flipped && env.snapshot.isLiked == wantLiked) {
                    run.elapsed.snapTo(0f)
                    run.elapsed.animateTo(run.totalMs, tween(run.totalMs.toInt().coerceAtLeast(1), easing = LinearEasing))
                }
            }
            continue
        }
        val keyValue: Any? =
            if (!isOff) {
                when (trigger.event) {
                    "tap" -> tapCount
                    "play" -> if (env.snapshot.isPlaying) true else null
                    "pause" -> if (!env.snapshot.isPlaying) true else null
                    "shuffle" -> if (env.snapshot.isShuffle) true else null
                    "repeat" ->
                        when {
                            env.snapshot.isRepeatOne -> 2
                            env.snapshot.isRepeatAll -> 1
                            else -> null
                        }
                    "song" -> env.snapshot.trackId
                    "line" -> env.lyricsSnippet.lineIndex.takeIf { it >= 0 }
                    "queue" -> env.snapshot.queueSize
                    "open" -> "open"
                    else -> null
                }
            } else {
                when (trigger.event) {
                    "play" -> if (!env.snapshot.isPlaying) true else null
                    "pause" -> if (env.snapshot.isPlaying) true else null
                    "shuffle" -> if (!env.snapshot.isShuffle) "off_shuffle" else null
                    "repeat" -> if (!env.snapshot.isRepeatAll && !env.snapshot.isRepeatOne) "off_repeat" else null
                    else -> null
                }
            }
        val initialSentinel = remember(idx, trigger.event, isOff) { mutableFloatStateOf(0f) }
        LaunchedEffect(keyValue) {
            if (trigger.event != "open" && initialSentinel.floatValue == 0f) {
                initialSentinel.floatValue = 1f
                return@LaunchedEffect
            }
            initialSentinel.floatValue = 1f
            if (keyValue == null) return@LaunchedEffect
            run.elapsed.snapTo(0f)
            run.elapsed.animateTo(run.totalMs, tween(run.totalMs.toInt().coerceAtLeast(1), easing = LinearEasing))
        }
    }
    return runs
}

private fun applyPresetMotion(
    motion: MochyMotionSpec,
    timeSec: Float,
    audioBands: FloatArray,
    pose: MochyPoseSum,
) {
    val t = timeSec * motion.speed
    val a = motion.amount
    when (motion.kind) {
        "float" -> pose.y += sin(t * 1.4).toFloat() * 6f * a
        "sway" -> pose.rotate += sin(t * 1.2).toFloat() * 4f * a
        "breathe" -> {
            val s = 1f + sin(t * 1.6).toFloat() * 0.04f * a
            pose.scaleX *= s
            pose.scaleY *= s
        }
        "pulse" -> {
            val s = 1f + audioBands[0] * 0.08f * a
            pose.scaleX *= s
            pose.scaleY *= s
        }
        "beat" -> {
            val s = 1f + audioBands[1] * 0.12f * a
            pose.scaleX *= s
            pose.scaleY *= s
        }
        "spin" -> pose.rotate += (t * 36f) % 360f
        "drift" -> pose.x += sin(t * 0.6).toFloat() * 12f * a
        "zoom" -> {
            val s = 1f + sin(t * 0.9).toFloat() * 0.06f * a
            pose.scaleX *= s
            pose.scaleY *= s
        }
        "shake" -> pose.x += sin(t * 14.0).toFloat() * 3f * a * audioBands[1]
    }
}

private fun applyPresetEnter(
    kind: String,
    p: Float,
    pose: MochyPoseSum,
) {
    val inv = (1f - p).coerceIn(0f, 1f)
    when (kind) {
        "fade" -> pose.alpha *= p.coerceIn(0f, 1f)
        "rise" -> {
            pose.alpha *= p.coerceIn(0f, 1f)
            pose.y += inv * 24f
        }
        "drop" -> {
            pose.alpha *= p.coerceIn(0f, 1f)
            pose.y -= inv * 24f
        }
        "zoom" -> {
            pose.alpha *= p.coerceIn(0f, 1f)
            val s = 0.85f + 0.15f * p
            pose.scaleX *= s
            pose.scaleY *= s
        }
        "slidestart" -> {
            pose.alpha *= p.coerceIn(0f, 1f)
            pose.x -= inv * 32f
        }
        "slideend" -> {
            pose.alpha *= p.coerceIn(0f, 1f)
            pose.x += inv * 32f
        }
    }
}

// ---- Block dispatch --------------------------------------------------------------------------

@Composable
private fun RenderMochyBlock(
    block: MochyBlock,
    env: MochyRenderEnv,
    parentDirection: String,
    weightModifier: Modifier = Modifier,
    parentHasBoundedHeight: Boolean = false,
    canGrow: Boolean = false,
) {
    if (!MochyConditionEvaluator.evaluate(block.common.whenExpr, env.conditionCtx)) return

    val common = block.common
    val resolvedColorState = rememberResolvedColorStateOverride(common, env.conditionCtx)
    val stateWeights = rememberStateWeights(common, env)
    val enterAnim = rememberEnterProgress(common.enter, env.snapshot.trackId, env.reducedMotion)
    val tapCounter = remember { mutableIntStateOf(0) }
    val triggerRuns = rememberOnTriggerRuns(common, env, tapCounter.intValue)

    val haptics = rememberVibraHaptics()
    val hasInteraction =
        common.action != null ||
            common.sheet != null ||
            common.page != null ||
            common.openSheet != null ||
            common.toggleSetting != null ||
            common.setFieldKey != null
    val hasTapTrigger = remember(common.onTriggers) { common.onTriggers.any { it.event == "tap" } }
    val hasNextNow by rememberUpdatedState(env.snapshot.hasNext)
    val clickAction =
        remember(
            common.action,
            common.sheet,
            common.page,
            common.openSheet,
            common.toggleSetting,
            common.setFieldKey,
            common.setFieldValue,
            hasTapTrigger,
            env.actions,
        ) {
            if (!hasInteraction && !hasTapTrigger) {
                null
            } else {
                {
                    if (shouldExecuteMochyAction(common.action, hasNextNow)) {
                        if (hasTapTrigger) tapCounter.intValue++
                        if (hasInteraction) {
                            dispatchMochyInteraction(
                                action = common.action,
                                sheet = common.sheet,
                                page = common.page,
                                openSheet = common.openSheet,
                                toggleSetting = common.toggleSetting,
                                setFieldKey = common.setFieldKey,
                                setFieldValue = common.setFieldValue,
                                actions = env.actions,
                                haptics = haptics,
                            )
                        }
                    }
                }
            }
        }

    val activeAnimations =
        remember(common.animations, common.animate, env.keyframes, env.reducedMotion) {
            if (env.reducedMotion) {
                emptyList()
            } else {
                val specs = if (common.animations.isNotEmpty()) common.animations else listOfNotNull(common.animate)
                specs.mapNotNull { spec ->
                    val kf = spec.inlineKeyframes ?: env.keyframes[spec.keyframesName.lowercase()] ?: return@mapNotNull null
                    spec to kf
                }
            }
        }
    val enterKeyframes =
        remember(common.enter, env.keyframes) {
            val e = common.enter ?: return@remember null
            if (e.kind == "keyframes") {
                e.inlineKeyframes ?: e.keyframesName?.lowercase()?.let { env.keyframes[it] }
            } else {
                null
            }
        }
    val activeMotions = if (env.reducedMotion) emptyList() else common.motions

    val needsGraphicsLayer =
        common.x != 0f ||
            common.y != 0f ||
            common.rotate != 0f ||
            common.scale != 1f ||
            common.opacity < 0.999f ||
            common.blur > 0.1f ||
            stateWeights.isNotEmpty() ||
            activeAnimations.isNotEmpty() ||
            activeMotions.isNotEmpty() ||
            triggerRuns.isNotEmpty() ||
            enterAnim != null

    val isPlayingState = rememberUpdatedState(env.snapshot.isPlaying)
    val poseScratch = remember { MochyPoseSum() }
    val audioBandsScratch = remember { FloatArray(4) }

    // Single unified graphicsLayer BEFORE size/clip/clickable (1:1 with Mochy's `skinStyled`),
    // reading all animation/state/trigger/enter values strictly inside draw/layer phase (0 recompositions).
    var baseModifier: Modifier = weightModifier
    if (needsGraphicsLayer) {
        baseModifier =
            baseModifier.graphicsLayer {
                poseScratch.x = common.x
                poseScratch.y = common.y
                poseScratch.scaleX = common.scale
                poseScratch.scaleY = common.scale
                poseScratch.rotate = common.rotate
                poseScratch.rotateX = 0f
                poseScratch.rotateY = 0f
                poseScratch.alpha = common.opacity
                poseScratch.blur = common.blur

                val playingNow = isPlayingState.value
                val envVal = if (activeAnimations.isNotEmpty() || activeMotions.isNotEmpty()) env.clock.audioEnvelopeState.floatValue else 0f
                val timeSec = if (activeAnimations.isNotEmpty() || activeMotions.isNotEmpty()) env.clock.timeSecState.floatValue else 0f
                val wallSec = if (activeAnimations.isNotEmpty()) env.clock.wallSecState.floatValue else 0f

                for (i in activeAnimations.indices) {
                    val (animSpec, animKfSpec) = activeAnimations[i]
                    val frac =
                        when (animSpec.clock) {
                            "line" -> {
                                val posMs = (env.scrubState.displayPositionMsSmooth(env.clock, playingNow) + env.lyricsSyncOffsetMs).coerceAtLeast(0L)
                                env.lyricClock.lineProgress(posMs)
                            }
                            "word" -> {
                                val posMs = (env.scrubState.displayPositionMsSmooth(env.clock, playingNow) + env.lyricsSyncOffsetMs).coerceAtLeast(0L)
                                env.lyricClock.wordProgress(posMs)
                            }
                            "progress" -> env.scrubState.displayFractionSmooth(env.clock, playingNow)
                            "level", "bass", "mid", "treble" -> {
                                sampleProceduralAudioBandsInto(timeSec, envVal, audioBandsScratch)
                                when (animSpec.clock) {
                                    "bass" -> audioBandsScratch[1]
                                    "mid" -> audioBandsScratch[2]
                                    "treble" -> audioBandsScratch[3]
                                    else -> audioBandsScratch[0]
                                }
                            }
                            else -> {
                                val elapsedMs = (if (animSpec.run == "always") wallSec else timeSec) * 1000f
                                MochyKeyframeSampler.timelinePosition(animSpec, elapsedMs)
                            }
                        }
                    MochyKeyframeSampler.addToPose(animKfSpec, frac, animSpec.easing, poseScratch)
                }

                if (activeMotions.isNotEmpty()) {
                    sampleProceduralAudioBandsInto(timeSec, envVal, audioBandsScratch)
                    for (i in activeMotions.indices) {
                        applyPresetMotion(activeMotions[i], timeSec, audioBandsScratch, poseScratch)
                    }
                }

                for (i in stateWeights.indices) {
                    val w = stateWeights[i].value
                    if (w > 0.001f) {
                        val st = common.states[i]
                        st.x?.let { poseScratch.add(MochyPoseProp.X, it, w) }
                        st.y?.let { poseScratch.add(MochyPoseProp.Y, it, w) }
                        st.scale?.let { poseScratch.add(MochyPoseProp.Scale, it, w) }
                        st.scaleX?.let { poseScratch.add(MochyPoseProp.ScaleX, it, w) }
                        st.scaleY?.let { poseScratch.add(MochyPoseProp.ScaleY, it, w) }
                        st.rotate?.let { poseScratch.add(MochyPoseProp.Rotate, it, w) }
                        st.rotateX?.let { poseScratch.add(MochyPoseProp.RotateX, it, w) }
                        st.rotateY?.let { poseScratch.add(MochyPoseProp.RotateY, it, w) }
                        st.opacity?.let { poseScratch.add(MochyPoseProp.Opacity, it, w) }
                        st.blur?.let { poseScratch.add(MochyPoseProp.Blur, it, w) }
                    }
                }

                for (i in triggerRuns.indices) {
                    val run = triggerRuns[i]
                    val elapsed = run.elapsed.value
                    if (elapsed > 0f && elapsed < run.totalMs) {
                        val kf = run.kfSpec
                        val tPos =
                            MochyKeyframeSampler.timelinePosition(
                                elapsedMs = elapsed,
                                durationMs = run.spec.durationMs,
                                delayMs = run.spec.delayMs,
                                repeat = run.spec.repeat,
                            )
                        if (kf != null) {
                            MochyKeyframeSampler.addToPose(kf, tPos, run.spec.easing, poseScratch)
                        } else {
                            val dip = 1f - 0.08f * sin(tPos * PI).toFloat()
                            poseScratch.scaleX *= dip
                            poseScratch.scaleY *= dip
                        }
                    }
                }

                if (enterAnim != null && common.enter != null) {
                    val p = enterAnim.value
                    if (p < 0.999f) {
                        if (enterKeyframes != null) {
                            MochyKeyframeSampler.addToPose(enterKeyframes, p, "smooth", poseScratch)
                        } else {
                            applyPresetEnter(common.enter.kind, p, poseScratch)
                        }
                    }
                }

                translationX = poseScratch.x.dp.toPx()
                translationY = poseScratch.y.dp.toPx()
                scaleX = poseScratch.scaleX
                scaleY = poseScratch.scaleY
                rotationZ = poseScratch.rotate
                if (poseScratch.rotateX != 0f || poseScratch.rotateY != 0f) {
                    rotationX = poseScratch.rotateX
                    rotationY = poseScratch.rotateY
                    cameraDistance = 14f * density
                }
                val finalAlpha = poseScratch.alpha.coerceIn(0f, 1f)
                alpha = finalAlpha
                transformOrigin = TransformOrigin(common.originX, common.originY)
                // Reuse cachedDetailBlurEffect (DECAL LRU cache) — zero uncached RenderEffect.createBlurEffect.
                val blurPx = poseScratch.blur.dp.toPx()
                renderEffect =
                    if (finalAlpha > 0.01f && blurPx > 0.5f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        cachedDetailBlurEffect(blurPx)
                    } else {
                        null
                    }
            }
    }

    val w = common.width
    val h =
        when {
            block is MochyBlock.ProgressBlock && block.showTimes -> null
            // Preserve exact w/h aspect ratio on explicit square/rect CoverBlocks if parent narrows width.
            block is MochyBlock.CoverBlock && w != null && common.height != null -> null
            else -> common.height
        }
    if (w != null && h != null) {
        baseModifier = baseModifier.size(width = w.dp, height = h.dp)
    } else {
        if (w != null) baseModifier = baseModifier.width(w.dp)
        if (h != null) baseModifier = baseModifier.height(h.dp)
    }
    if (common.fillWidth && w == null && parentDirection != "row") {
        baseModifier = baseModifier.fillMaxWidth()
    }
    val selfHasBoundedHeight = h != null || common.grow || parentHasBoundedHeight

    val blockInteractionSource = remember { MutableInteractionSource() }
    fun Modifier.attachClickIfNeeded(): Modifier =
        if (clickAction != null) {
            this.clickable(
                interactionSource = blockInteractionSource,
                indication = null,
                onClick = clickAction,
            )
        } else {
            this
        }

    when (block) {
        is MochyBlock.StackBlock -> {
            val contentAlignment = parseBoxAlignment(common.align ?: "center")
            val stackMod =
                (if (common.width == null && parentDirection != "row") baseModifier.fillMaxWidth() else baseModifier)
                    .attachClickIfNeeded()
            Box(modifier = stackMod, contentAlignment = contentAlignment) {
                for (child in block.blocks) {
                    if (child is MochyBlock.SpaceBlock) continue
                    RenderMochyBlock(
                        block = child,
                        env = env,
                        parentDirection = "stack",
                        weightModifier = Modifier,
                        parentHasBoundedHeight = selfHasBoundedHeight,
                        canGrow = canGrow,
                    )
                }
            }
        }

        is MochyBlock.ColumnBlock -> {
            val horizAlign = parseHorizontalAlignment(common.align ?: env.layoutAlign)
            val colMod = baseModifier.attachClickIfNeeded()
            val allowChildrenGrow = canGrow || block.common.height != null
            Column(
                modifier = colMod,
                horizontalAlignment = horizAlign,
                verticalArrangement = if (block.gap > 0f) Arrangement.spacedBy(block.gap.dp) else Arrangement.Top,
            ) {
                RenderColumnChildren(
                    blocks = block.blocks,
                    env = env,
                    grow = allowChildrenGrow,
                )
            }
        }

        is MochyBlock.RowBlock -> {
            val rowMod =
                (if (common.width == null && parentDirection != "row") baseModifier.fillMaxWidth() else baseModifier)
                    .attachClickIfNeeded()
            Row(
                modifier = rowMod,
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(block.gap.dp),
            ) {
                for (child in block.blocks) {
                    if (!MochyConditionEvaluator.evaluate(child.common.whenExpr, env.conditionCtx)) continue
                    when {
                        child is MochyBlock.SpaceBlock && child.common.grow -> Spacer(Modifier.weight(1f))
                        child is MochyBlock.SpaceBlock -> Spacer(Modifier.width(child.size.dp))
                        stretchesInRow(child) ->
                            RenderMochyBlock(
                                block = child,
                                env = env,
                                parentDirection = "row",
                                weightModifier = Modifier.weight(1f),
                                parentHasBoundedHeight = selfHasBoundedHeight,
                                canGrow = canGrow,
                            )
                        else ->
                            RenderMochyBlock(
                                block = child,
                                env = env,
                                parentDirection = "row",
                                weightModifier = Modifier,
                                parentHasBoundedHeight = selfHasBoundedHeight,
                                canGrow = canGrow,
                            )
                    }
                }
            }
        }

        is MochyBlock.BoxBlock -> {
            val boxBase =
                if (common.width == null && parentDirection != "row") baseModifier.fillMaxWidth() else baseModifier
            RenderBoxBlock(
                block = block,
                resolvedState = resolvedColorState,
                env = env,
                clickAction = clickAction,
                modifier = boxBase,
            )
        }

        is MochyBlock.ScrollBlock -> {
            val scrollBase =
                baseModifier
                    .fillMaxWidth()
                    .then(if (block.common.height == null && !parentHasBoundedHeight) Modifier.heightIn(max = MAX_FILL_HEIGHT_DP) else Modifier)
                    .clipToBounds()
                    .attachClickIfNeeded()
            if (block.direction == "row" || block.direction == "horizontal") {
                Row(
                    modifier = scrollBase.widthIn(max = MAX_FILL_HEIGHT_DP * 4).horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(block.gap.dp),
                ) {
                    for (child in block.blocks) {
                        if (!MochyConditionEvaluator.evaluate(child.common.whenExpr, env.conditionCtx)) continue
                        if (child is MochyBlock.SpaceBlock) {
                            Spacer(Modifier.width(child.size.dp))
                        } else {
                            RenderMochyBlock(block = child, env = env, parentDirection = "row")
                        }
                    }
                }
            } else {
                Column(
                    modifier = scrollBase.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(block.gap.dp),
                    horizontalAlignment = parseHorizontalAlignment(common.align ?: env.layoutAlign),
                ) {
                    RenderColumnChildren(blocks = block.blocks, env = env, grow = false)
                }
            }
        }

        is MochyBlock.SpaceBlock -> {
            val spaceMod =
                when {
                    common.grow -> weightModifier
                    parentDirection == "row" -> baseModifier.width(block.size.dp)
                    else -> baseModifier.height(block.size.dp)
                }
            Spacer(modifier = spaceMod)
        }

        is MochyBlock.CoverBlock -> {
            RenderCoverBlock(block = block, env = env, clickAction = clickAction, modifier = baseModifier)
        }

        is MochyBlock.TextBlock -> {
            RenderTextBlock(block = block, resolvedState = resolvedColorState, env = env, modifier = baseModifier.attachClickIfNeeded())
        }

        is MochyBlock.TimeBlock -> {
            RenderTimeBlock(block = block, resolvedState = resolvedColorState, env = env, modifier = baseModifier.attachClickIfNeeded())
        }

        is MochyBlock.BlurBlock -> {
            val blurMod =
                (if (common.width == null && parentDirection != "row") baseModifier.fillMaxWidth() else baseModifier)
                    .attachClickIfNeeded()
            RenderBlurBlock(block = block, env = env, modifier = blurMod)
        }

        is MochyBlock.ProgressBlock -> {
            RenderProgressBlock(block = block, env = env, modifier = baseModifier)
        }

        is MochyBlock.VolumeBlock -> {
            RenderVolumeBlock(block = block, env = env, modifier = baseModifier)
        }

        is MochyBlock.ShapeBlock -> {
            val shapeMod =
                (if (common.width == null && parentDirection != "row") baseModifier.fillMaxWidth() else baseModifier)
                    .attachClickIfNeeded()
            RenderShapeBlock(block = block, env = env, modifier = shapeMod)
        }

        is MochyBlock.PathBlock -> {
            RenderPathBlock(block = block, resolvedState = resolvedColorState, env = env, modifier = baseModifier.attachClickIfNeeded())
        }

        is MochyBlock.ImageBlock -> {
            RenderImageBlock(block = block, env = env, clickAction = clickAction, modifier = baseModifier)
        }

        is MochyBlock.ShaderBlock -> {
            val shaderMod =
                (if (common.width == null && parentDirection != "row") baseModifier.fillMaxWidth() else baseModifier)
                    .attachClickIfNeeded()
            val resolvedBlock =
                remember(block, env.accentColor, env.tones, env.settings) {
                    if (block.colorUniformTokens.isEmpty()) {
                        block
                    } else {
                        val mergedColors = LinkedHashMap<String, Long>(block.colorUniforms)
                        for ((uName, uTok) in block.colorUniformTokens) {
                            resolveMochyColorWithTones(uTok, block.colorUniforms[uName], env.accentColor, env.tones, env.settings)
                                ?.let { mergedColors[uName] = it.toArgb().toLong() and 0xFFFFFFFFL }
                        }
                        block.copy(colorUniforms = mergedColors)
                    }
                }
            MochyAgslShaderBox(
                block = resolvedBlock,
                bundleDirPath = env.document.bundleDirPath,
                clock = env.clock,
                scrubState = env.scrubState,
                lyricClock = env.lyricClock,
                isPlaying = env.snapshot.isPlaying,
                // Already inside ScaledContent(factor), so LocalDensity already includes factor.
                scaleFactor = 1f,
                accentColor = env.accentColor,
                backgroundColor = env.backgroundColor,
                cornerDp = block.corner.dp,
                lyricsSyncOffsetMs = env.lyricsSyncOffsetMs,
                modifier = shaderMod,
            )
        }

        is MochyBlock.ButtonBlock -> {
            RenderButtonBlock(
                block = block,
                resolvedState = resolvedColorState,
                env = env,
                clickAction = clickAction,
                modifier = baseModifier,
            )
        }

        is MochyBlock.LyricsBlock -> {
            val lyricsMod =
                (if (common.width == null && parentDirection != "row") baseModifier.fillMaxWidth() else baseModifier)
            RenderLyricsBlock(
                block = block,
                env = env,
                clickAction = clickAction,
                parentHasBoundedHeight = parentHasBoundedHeight,
                modifier = lyricsMod,
            )
        }

        is MochyBlock.QueueBlock -> {
            val queueMod =
                (if (common.width == null && parentDirection != "row") baseModifier.fillMaxWidth() else baseModifier)
            RenderQueueBlock(
                block = block,
                env = env,
                parentHasBoundedHeight = parentHasBoundedHeight,
                modifier = queueMod,
            )
        }

        is MochyBlock.VisualizerBlock -> {
            val visMod =
                (if (common.width == null && parentDirection != "row") baseModifier.fillMaxWidth() else baseModifier)
                    .attachClickIfNeeded()
            RenderVisualizerBlock(
                block = block,
                env = env,
                modifier = visMod,
            )
        }

        is MochyBlock.BottomBarBlock -> {
            RenderBottomBarBlock(
                block = block,
                env = env,
                modifier = baseModifier.fillMaxWidth(),
            )
        }

        is MochyBlock.PlayBlock -> {
            RenderPlayBlock(block = block, env = env, modifier = baseModifier)
        }

        is MochyBlock.ControlsBlock -> {
            RenderControlsBlock(block = block, env = env, modifier = baseModifier)
        }
    }
}

// ---- Individual block renderers --------------------------------------------------------------

@Composable
private fun RenderBoxBlock(
    block: MochyBlock.BoxBlock,
    resolvedState: ResolvedColorStateOverride,
    env: MochyRenderEnv,
    clickAction: (() -> Unit)?,
    modifier: Modifier,
) {
    val cornerDp = block.corner.dp
    val shape = remember(cornerDp) { RoundedCornerShape(cornerDp) }
    val resolvedFill =
        resolvedState.fillArgb?.let(::Color)
            ?: resolveMochyColorOrNull(block.fillToken, block.fillArgb, env)
    val resolvedGradientColors =
        remember(block.gradientColorTokens, block.gradientColorsArgb, env.accentColor, env.tones, env.settings) {
            when {
                block.gradientColorTokens.size >= 2 ->
                    block.gradientColorTokens.mapNotNull { tok -> resolveMochyColorOrNull(tok, null, env) }
                block.gradientColorsArgb.size >= 2 -> block.gradientColorsArgb.map(::Color)
                else -> emptyList()
            }
        }
    val resolvedStrokeColor =
        resolvedState.strokeColorArgb?.let(::Color)
            ?: resolveMochyColorOrNull(block.strokeColorToken, block.strokeColorArgb, env)
            ?: Color.White.copy(alpha = 0.22f)
    val glass = block.glass

    var boxMod = modifier
    if (block.shadow) {
        boxMod =
            boxMod.shadow(
                elevation = 16.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = 0.35f),
                spotColor = Color.Black.copy(alpha = 0.35f),
                clip = false,
            )
    }
    // Always clip Box to its RoundedCornerShape (matching SkinPanels.kt:120).
    boxMod = boxMod.clip(shape)
    if (clickAction != null) {
        val interactionSource = remember { MutableInteractionSource() }
        boxMod =
            boxMod.clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = clickAction,
            )
    }

    val hasFixedHeight = block.common.height != null
    val innerBase =
        (if (hasFixedHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth())
            .padding(block.padding.dp)

    Box(modifier = boxMod) {
        if (resolvedGradientColors.size >= 2) {
            val brush = remember(resolvedGradientColors, block.gradientDirection) {
                buildMochyGradientBrush(resolvedGradientColors, block.gradientDirection)
            }
            Box(Modifier.matchParentSize().background(brush, shape))
        } else if (resolvedFill != null && resolvedFill.alpha > 0.004f) {
            Box(Modifier.matchParentSize().background(resolvedFill, shape))
        }
        if (glass != null) {
            val glassTint =
                glass.tintArgb?.let(::Color)
                    ?: if (resolvedFill == null || resolvedFill.alpha < 0.04f) Color.White.copy(alpha = 0.10f) else null
            if (glassTint != null && glassTint.alpha > 0.004f) {
                Box(Modifier.matchParentSize().background(glassTint, shape))
            }
            val sheenBrush =
                remember {
                    Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = 0.10f),
                            Color.White.copy(alpha = 0.02f),
                        ),
                    )
                }
            Box(Modifier.matchParentSize().background(sheenBrush, shape))
            glass.shaderPath?.takeIf { it.isNotBlank() }?.let { shaderPath ->
                MochyAgslShaderBox(
                    block =
                        MochyBlock.ShaderBlock(
                            common = MochyBlockCommon(),
                            shaderPath = shaderPath,
                            corner = block.corner,
                            fallbackColorArgb = 0x00000000L,
                        ),
                    bundleDirPath = env.document.bundleDirPath,
                    clock = env.clock,
                    scrubState = env.scrubState,
                    lyricClock = env.lyricClock,
                    isPlaying = env.snapshot.isPlaying,
                    scaleFactor = 1f,
                    accentColor = env.accentColor,
                    backgroundColor = env.backgroundColor,
                    cornerDp = cornerDp,
                    lyricsSyncOffsetMs = env.lyricsSyncOffsetMs,
                    modifier = Modifier.matchParentSize(),
                )
            }
        }
        if (block.stroke > 0f) {
            Box(Modifier.matchParentSize().border(width = block.stroke.dp, color = resolvedStrokeColor, shape = shape))
        } else if (glass != null && glass.outline) {
            Box(Modifier.matchParentSize().border(width = 1.dp, color = Color.White.copy(alpha = 0.22f), shape = shape))
        }

        when (block.direction) {
            "row" -> {
                Row(
                    modifier = innerBase,
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(block.gap.dp),
                ) {
                    for (child in block.blocks) {
                        if (!MochyConditionEvaluator.evaluate(child.common.whenExpr, env.conditionCtx)) continue
                        when {
                            child is MochyBlock.SpaceBlock && child.common.grow -> Spacer(Modifier.weight(1f))
                            child is MochyBlock.SpaceBlock -> Spacer(Modifier.width(child.size.dp))
                            stretchesInRow(child) ->
                                RenderMochyBlock(
                                    block = child,
                                    env = env,
                                    parentDirection = "row",
                                    weightModifier = Modifier.weight(1f),
                                    parentHasBoundedHeight = hasFixedHeight,
                                    canGrow = hasFixedHeight,
                                )
                            else ->
                                RenderMochyBlock(
                                    block = child,
                                    env = env,
                                    parentDirection = "row",
                                    parentHasBoundedHeight = hasFixedHeight,
                                    canGrow = hasFixedHeight,
                                )
                        }
                    }
                }
            }
            "stack" -> {
                Box(
                    modifier = innerBase,
                    contentAlignment = parseBoxAlignment(block.common.align ?: "center"),
                ) {
                    for (child in block.blocks) {
                        if (child is MochyBlock.SpaceBlock) continue
                        RenderMochyBlock(
                            block = child,
                            env = env,
                            parentDirection = "stack",
                            parentHasBoundedHeight = hasFixedHeight,
                            canGrow = hasFixedHeight,
                        )
                    }
                }
            }
            else -> {
                Column(
                    modifier = innerBase,
                    horizontalAlignment = parseHorizontalAlignment(block.common.align ?: env.layoutAlign),
                    verticalArrangement = Arrangement.spacedBy(block.gap.dp),
                ) {
                    RenderColumnChildren(
                        blocks = block.blocks,
                        env = env,
                        grow = hasFixedHeight,
                    )
                }
            }
        }
    }
}

@Composable
private fun RenderCoverBlock(
    block: MochyBlock.CoverBlock,
    env: MochyRenderEnv,
    clickAction: (() -> Unit)?,
    modifier: Modifier,
) {
    val isCircle = block.shape == "circle"
    val cornerDp = if (block.shape == "square") 0.dp else block.corner.dp
    // Inside ScaledContent(factor), LocalDensity is physicalDensity * factor, so toPx() yields exact physical px!
    val density = LocalDensity.current
    val cornerPx = with(density) { cornerDp.toPx() }
    val shape =
        when (block.shape) {
            "circle" -> CircleShape
            else -> RoundedCornerShape(cornerDp)
        }
    val aspect = (block.aspect ?: 1f).coerceIn(0.25f, 4f)
    // Match ModulePlayerStyle.kt:648 coverSize — never dereference nullable designWidth.
    val sizedMod =
        when {
            block.common.width != null && block.common.height != null -> {
                val ratio =
                    if (block.common.width > 0f && block.common.height > 0f) {
                        (block.common.width / block.common.height).takeIf { it.isFinite() }?.coerceIn(0.25f, 4f) ?: aspect
                    } else {
                        aspect
                    }
                modifier.aspectRatio(ratio)
            }
            block.common.width != null -> modifier.aspectRatio(aspect)
            block.common.height != null -> modifier.aspectRatio(aspect, matchHeightConstraintsFirst = true)
            block.size != null -> {
                val sz = block.size
                when {
                    sz > 2.0f ->
                        if (block.aspect != null) {
                            modifier.width(sz.dp).aspectRatio(aspect)
                        } else {
                            modifier.size(sz.dp)
                        }
                    sz >= 0.98f -> modifier.fillMaxWidth().aspectRatio(aspect)
                    else -> modifier.fillMaxWidth(sz).aspectRatio(aspect)
                }
            }
            else -> modifier.fillMaxWidth(0.8f).aspectRatio(aspect)
        }

    val isBlurredDecorative = block.blur > 0.1f
    val eligibleForFlight = shouldUseDslFlyingCover(block)
    var reportedSlot by remember { mutableStateOf(false) }

    // Clear stale dslCoverSlot in VibraPlayer ONLY if this cover actually reported a slot and then
    // opts out (e.g. PearMusic Standard -> Edge-to-Edge) or disposes while skinId stays the same.
    // A secondary non-flying cover never clobbers a primary flying cover's slot.
    if (!isBlurredDecorative) {
        DisposableEffect(eligibleForFlight) {
            onDispose {
                if (eligibleForFlight && reportedSlot) {
                    reportedSlot = false
                    env.onClearCoverSlot?.invoke()
                }
            }
        }
    }

    val useSoftDecalEdges = isBlurredDecorative && block.shape == "square"
    val preBlurredDecorative =
        if (isBlurredDecorative) {
            rememberMochyPreBlurredArtwork(
                artworkUrl = env.snapshot.artworkUrl,
                blurDp = block.blur.coerceIn(6f, 64f),
                softDecalEdges = useSoftDecalEdges,
                aspect = aspect,
            )
        } else {
            null
        }
    val preBlurredBleedFoot =
        if (block.bleed && !isBlurredDecorative) {
            rememberMochyPreBlurredArtwork(
                artworkUrl = env.snapshot.artworkUrl,
                blurDp = 34f,
                bakeFootMask = true,
            )
        } else {
            null
        }
    val shadowMod =
        if (block.shadow && !isBlurredDecorative && !block.bleed) {
            Modifier.shadow(
                elevation = 18.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = 0.55f),
                spotColor = Color.Black.copy(alpha = 0.55f),
                clip = false,
            )
        } else {
            Modifier
        }
    val onMeasured = if (eligibleForFlight) env.onCoverSlotMeasured else null
    val visibilityAlpha = if (eligibleForFlight) env.coverVisibilityAlpha else null
    val staticScale = block.common.scale
    val spinEnabled = block.spin && !env.reducedMotion

    Box(
        modifier =
            sizedMod
                .then(
                    if (onMeasured != null) {
                        Modifier.onPlaced { coords ->
                            reportedSlot = true
                            val expectedW = coords.size.width.toFloat() * staticScale
                            val expectedH = coords.size.height.toFloat() * staticScale
                            onMeasured(coords, expectedW, expectedH, cornerPx, isCircle)
                        }
                    } else {
                        Modifier
                    },
                )
                .then(
                    if (visibilityAlpha != null || spinEnabled) {
                        Modifier.graphicsLayer {
                            if (visibilityAlpha != null) alpha = visibilityAlpha()
                            if (spinEnabled) {
                                rotationZ = (env.clock.timeSecState.floatValue * 200f * block.spinSpeed) % 360f
                            }
                        }
                    } else {
                        Modifier
                    },
                )
                .then(shadowMod)
                .then(if (!block.bleed && !useSoftDecalEdges) Modifier.clip(shape) else Modifier)
                .then(
                    if (clickAction != null) {
                        Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = clickAction,
                        )
                    } else {
                        Modifier
                    },
                ),
        contentAlignment = Alignment.Center,
    ) {
        if (isBlurredDecorative) {
            if (preBlurredDecorative != null) {
                Image(
                    bitmap = preBlurredDecorative.bitmap,
                    contentDescription = null,
                    contentScale = if (useSoftDecalEdges) ContentScale.FillBounds else ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        } else {
            // Single-FBO Cover.bleed: sharp cover fades at foot (0.7f..1f via DstIn), while pre-baked
            // blurred foot bitmap renders in one cheap bilinear GPU pass (zero second FBO, zero RenderEffect).
            val sharpModifier =
                if (block.bleed) {
                    Modifier
                        .fillMaxSize()
                        .vibraDamageBoundary()
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            drawRect(brush = COVER_FOOT_FADE, blendMode = BlendMode.DstIn)
                        }
                } else {
                    Modifier.fillMaxSize()
                }
            Box(modifier = sharpModifier) {
                VibraArtwork(
                    url = env.snapshot.artworkUrl,
                    shape = shape,
                    sizePx = PlayerArtworkPx,
                    placeholderSizePx = SmallArtworkPx,
                    entityKey = env.snapshot.artworkUrl,
                    contentDescription = env.snapshot.title,
                    modifier = Modifier.fillMaxSize(),
                )
                if (block.media.isNotEmpty()) {
                    env.coverMotionOverlay?.invoke(block)
                }
            }
            if (block.bleed && preBlurredBleedFoot != null) {
                Image(
                    bitmap = preBlurredBleedFoot.bitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .fillMaxHeight(0.5f),
                )
            }
        }
    }
}

@Composable
private fun RenderBlurBlock(
    block: MochyBlock.BlurBlock,
    env: MochyRenderEnv,
    modifier: Modifier,
) {
    val shape = remember(block.corner) { RoundedCornerShape(block.corner.dp) }
    val preBlurred =
        rememberMochyPreBlurredArtwork(
            artworkUrl = env.snapshot.artworkUrl,
            blurDp = block.radius.coerceIn(4f, 60f),
        )
    val resolvedColors =
        remember(block.colorTokens, block.colorsArgb, env.accentColor, env.tones, env.backgroundColor, env.settings) {
            when {
                block.colorTokens.isNotEmpty() ->
                    block.colorTokens.map { tok ->
                        resolveMochyColor(tok, 0x1AFFFFFFL, env)
                    }
                block.colorsArgb.isNotEmpty() -> block.colorsArgb.map(::Color)
                else -> emptyList()
            }
        }
    val ramp = block.ramp.coerceIn(0.1f, 1f)
    val maskBrush =
        remember(block.direction, ramp) {
            when (block.direction) {
                "topToBottom" -> Brush.verticalGradient(0f to Color.Transparent, ramp to Color.Black, 1f to Color.Black)
                "bottomToTop" -> Brush.verticalGradient(0f to Color.Black, (1f - ramp) to Color.Black, 1f to Color.Transparent)
                "radial" -> Brush.radialGradient(0f to Color.Black, 0.72f to Color.Black, 1f to Color.Transparent)
                else -> null
            }
        }

    Box(modifier = modifier.clip(shape)) {
        if (preBlurred != null) {
            val imgMod =
                if (maskBrush != null) {
                    Modifier
                        .matchParentSize()
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            drawRect(brush = maskBrush, blendMode = BlendMode.DstIn)
                        }
                } else {
                    Modifier.matchParentSize()
                }
            Image(
                bitmap = preBlurred.bitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = imgMod,
            )
        }
        if (resolvedColors.size >= 2) {
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(resolvedColors)))
        } else if (resolvedColors.size == 1) {
            Box(Modifier.matchParentSize().background(resolvedColors[0]))
        } else if (preBlurred == null) {
            Box(Modifier.matchParentSize().background(Color.White.copy(alpha = 0.10f)))
        }
    }
}

@Composable
private fun RenderTimeBlock(
    block: MochyBlock.TimeBlock,
    resolvedState: ResolvedColorStateOverride,
    env: MochyRenderEnv,
    modifier: Modifier,
) {
    // Isolated composable scope: reads playback time only at 1 Hz whole-second granularity (zero root recompositions).
    val displayText =
        when (block.show) {
            "length" -> formatTimeMMSS(env.scrubState.durationMsState.longValue)
            "remaining" -> {
                val sec by remember(env.scrubState) { derivedStateOf { env.scrubState.displayPositionMs() / 1_000L } }
                val durMs = env.scrubState.durationMsState.longValue
                "-${formatTimeMMSS((durMs - sec * 1_000L).coerceAtLeast(0L))}"
            }
            else -> {
                val sec by remember(env.scrubState) { derivedStateOf { env.scrubState.displayPositionMs() / 1_000L } }
                formatTimeMMSS(sec * 1_000L)
            }
        }
    val finalDisplay = if (block.uppercase) displayText.uppercase() else displayText
    val weight = mapFontWeight(block.weight)
    val fontFamily = if (weight.weight >= FontWeight.SemiBold.weight) env.fonts.bold else env.fonts.regular
    val textColor =
        resolvedState.colorArgb?.let(::Color)
            ?: resolveMochyColor(block.colorToken, block.colorArgb, env)
    val letterSpacing = if (block.letterSpacingEm != 0f) block.letterSpacingEm.em else TextUnit.Unspecified
    val baseTextStyle = LocalTextStyle.current
    val resolvedLineHeight =
        when {
            block.lineHeightEm > 0f -> block.lineHeightEm.em
            block.sizeSp <= 20f -> baseTextStyle.lineHeight.takeOrElse { 22.sp }
            else -> TextUnit.Unspecified
        }
    val textAlign =
        when (block.textAlign ?: env.layoutAlign) {
            "center" -> TextAlign.Center
            "end", "right" -> TextAlign.End
            else -> TextAlign.Start
        }

    Text(
        text = finalDisplay,
        style =
            baseTextStyle.merge(
                TextStyle(
                    fontFamily = fontFamily,
                    fontWeight = weight,
                    fontSize = block.sizeSp.sp,
                    letterSpacing = letterSpacing,
                    lineHeight = resolvedLineHeight,
                    textAlign = textAlign,
                ),
            ),
        color = textColor,
        maxLines = block.lines,
        softWrap = block.lines > 1,
        overflow = TextOverflow.Ellipsis,
        modifier = if (block.wrap) modifier else modifier.fillMaxWidth(),
    )
}

@Composable
private fun RenderTextBlock(
    block: MochyBlock.TextBlock,
    resolvedState: ResolvedColorStateOverride,
    env: MochyRenderEnv,
    modifier: Modifier,
) {
    val usesTime = remember(block.text) { MochyConditionEvaluator.containsTimeToken(block.text) }
    val usesLength =
        remember(block.text) {
            val l = block.text.lowercase()
            "{length}" in l || "{duration}" in l || "{total}" in l
        }
    val elapsedStr: String
    val remainingStr: String
    val lengthStr: String
    val percentStr: String
    if (usesTime || usesLength) {
        val displayedSec by remember(env.scrubState) {
            derivedStateOf { env.scrubState.displayPositionMs() / 1_000L }
        }
        val durMs = env.scrubState.durationMsState.longValue
        val posMs = displayedSec * 1_000L
        elapsedStr = formatTimeMMSS(posMs)
        remainingStr = "-${formatTimeMMSS((durMs - posMs).coerceAtLeast(0L))}"
        lengthStr = formatTimeMMSS(durMs)
        percentStr = if (durMs > 0L) ((posMs * 100L) / durMs).coerceIn(0L, 100L).toString() else "0"
    } else {
        elapsedStr = "0:00"
        remainingStr = "-0:00"
        lengthStr = "0:00"
        percentStr = "0"
    }

    val nextTrack = env.snapshot.upcoming.firstOrNull()
    val upcomingTokenTracks =
        remember(env.snapshot.upcoming) {
            env.snapshot.upcoming.map {
                MochyTokenTrack(title = it.title, artist = it.artist, length = it.lengthFormatted)
            }
        }
    val queueLeft = (env.snapshot.queueSize - env.snapshot.queuePosition).coerceAtLeast(0).toString()
    val tokens =
        MochyTokenValues(
            title = env.snapshot.title,
            artist = env.snapshot.artist,
            album = env.snapshot.album,
            elapsed = elapsedStr,
            remaining = remainingStr,
            length = lengthStr,
            percent = percentStr,
            prev = env.snapshot.prevTitle,
            prevArtist = env.snapshot.prevArtist,
            prevLength = env.snapshot.prevLengthFormatted,
            next = nextTrack?.title.orEmpty(),
            nextArtist = nextTrack?.artist.orEmpty(),
            nextLength = nextTrack?.lengthFormatted.orEmpty(),
            upcomingTracks = upcomingTokenTracks,
            queuePosition = env.snapshot.queuePosition.toString(),
            queueSize = env.snapshot.queueSize.toString(),
            queueLeft = queueLeft,
            line = env.lyricsSnippet.currentLine,
            nextLine = env.lyricsSnippet.nextLine,
            prevLine = env.lyricsSnippet.prevLine,
            translation = env.lyricsSnippet.translation,
            word = env.lyricsSnippet.currentWord,
            codec = env.snapshot.codec,
            kbps = env.snapshot.kbps,
            quality = env.snapshot.qualityLabel,
            device = env.snapshot.deviceName,
            volume = env.snapshot.volumePercent.toString(),
            settings = env.settings,
            queueTitle = env.snapshot.queueTitle,
            sampleRateKhz = env.snapshot.sampleRateKhz,
            bits = env.snapshot.bits,
            year = env.snapshot.year,
            genres = env.snapshot.genres,
            about = env.snapshot.about,
        )

    val interpolated = MochyConditionEvaluator.interpolate(block.text, tokens)
    val display = if (block.uppercase) interpolated.uppercase() else interpolated
    val weight = mapFontWeight(block.weight)
    val fontFamily = if (weight.weight >= FontWeight.SemiBold.weight) env.fonts.bold else env.fonts.regular
    val textColor =
        resolvedState.colorArgb?.let(::Color)
            ?: resolveMochyColor(block.colorToken, block.colorArgb, env)
    val letterSpacing = if (block.letterSpacingEm != 0f) block.letterSpacingEm.em else TextUnit.Unspecified
    val baseTextStyle = LocalTextStyle.current
    val resolvedLineHeight =
        when {
            block.lineHeightEm > 0f -> block.lineHeightEm.em
            block.sizeSp <= 20f -> baseTextStyle.lineHeight.takeOrElse { 22.sp }
            else -> TextUnit.Unspecified
        }
    val textAlign =
        when (block.textAlign ?: env.layoutAlign) {
            "center" -> TextAlign.Center
            "end", "right" -> TextAlign.End
            else -> TextAlign.Start
        }

    Text(
        text = display,
        style =
            baseTextStyle.merge(
                TextStyle(
                    fontFamily = fontFamily,
                    fontWeight = weight,
                    fontSize = block.sizeSp.sp,
                    letterSpacing = letterSpacing,
                    lineHeight = resolvedLineHeight,
                    textAlign = textAlign,
                ),
            ),
        color = textColor,
        maxLines = block.lines,
        softWrap = block.lines > 1,
        overflow = TextOverflow.Ellipsis,
        modifier = if (block.wrap) modifier else modifier.fillMaxWidth(),
    )
}

/**
 * Unified single-gesture horizontal scrub + tap detector (zero conflict with vertical sheet drag).
 */
private suspend fun PointerInputScope.detectUnifiedHorizontalSliderGesture(
    onTap: (Float) -> Unit,
    onDragStart: (Float) -> Unit,
    onDragMove: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
) {
    val touchSlop = viewConfiguration.touchSlop
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val pointerId = down.id
        val downPos = down.position
        val w = size.width.toFloat().coerceAtLeast(1f)
        var dragged = false

        try {
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                if (change.isConsumed) {
                    if (dragged) onDragCancel()
                    return@awaitEachGesture
                }
                if (change.changedToUpIgnoreConsumed()) {
                    if (dragged) {
                        event.changes.forEach { it.consume() }
                        onDragEnd()
                    } else {
                        change.consume()
                        onTap((change.position.x / w).coerceIn(0f, 1f))
                    }
                    return@awaitEachGesture
                }

                if (!dragged) {
                    val dx = change.position.x - downPos.x
                    val dy = change.position.y - downPos.y
                    if (abs(dy) > touchSlop && abs(dy) > abs(dx)) {
                        return@awaitEachGesture
                    }
                    if (abs(dx) >= touchSlop && abs(dx) >= abs(dy)) {
                        dragged = true
                        event.changes.forEach { it.consume() }
                        val frac = (change.position.x / w).coerceIn(0f, 1f)
                        onDragStart(frac)
                        onDragMove(frac)
                    }
                } else {
                    event.changes.forEach { it.consume() }
                    onDragMove((change.position.x / w).coerceIn(0f, 1f))
                }
            }
            if (dragged) onDragCancel()
        } catch (cancelled: CancellationException) {
            if (dragged) onDragCancel()
            throw cancelled
        }
    }
}

/**
 * 1:1 Mochy-Music `SkinProgress` (`ModulePlayerStyle.kt:717-783`):
 * rounded lines ONLY (`StrokeCap.Round`), ZERO automatic round thumb, exact heights
 * (`line=3.dp`, `thick=7.dp`, `pill=14.dp`, `thin/interactive=7.dp->12.dp`), hit-box `baseHeight + 20.dp`.
 */
@Composable
private fun RenderProgressBlock(
    block: MochyBlock.ProgressBlock,
    env: MochyRenderEnv,
    modifier: Modifier,
) {
    val haptics = rememberVibraHaptics()
    val played = resolveMochyColor(block.colorToken, block.colorArgb, env)
    val rest = resolveMochyColor(block.trackToken, block.trackArgb, env)
    val scrubState = env.scrubState
    val clock = env.clock
    val isPlayingState = rememberUpdatedState(env.snapshot.isPlaying)
    val onSeekTo by rememberUpdatedState(env.actions.onSeekTo)
    val isVisibleTrack = played.alpha > 0.01f || rest.alpha > 0.01f
    val dragging = scrubState.isScrubbingState.value

    val dynamicThickness by animateDpAsState(
        targetValue =
            when (block.style) {
                "line", "slim" -> 3.dp
                "thick" -> 7.dp
                "pill" -> 14.dp
                "wavy", "wave" -> 10.dp
                else -> if (dragging) 12.dp else 7.dp // thin / interactive / capsule
            },
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
        label = "mochyProgressThickness",
    )
    val baseHeight =
        when (block.style) {
            "line", "slim" -> 3.dp
            "thick" -> 7.dp
            "pill" -> 14.dp
            "wavy", "wave" -> 10.dp
            else -> 12.dp
        }

    val scrubGestureMod =
        if (block.seekable) {
            Modifier.pointerInput(scrubState) {
                var lastDecile = -1
                detectUnifiedHorizontalSliderGesture(
                    onTap = { frac ->
                        scrubState.startScrub(frac)
                        val targetMs = scrubState.finishScrub()
                        haptics.press()
                        onSeekTo(targetMs)
                    },
                    onDragStart = { frac ->
                        scrubState.startScrub(frac)
                        lastDecile = (frac * 10f).toInt()
                        haptics.longPress()
                    },
                    onDragMove = { frac ->
                        scrubState.updateScrub(frac)
                        val decile = (frac * 10f).toInt()
                        if (decile != lastDecile) {
                            lastDecile = decile
                            haptics.tick()
                        }
                    },
                    onDragEnd = {
                        val targetMs = scrubState.finishScrub()
                        haptics.gestureEnd()
                        onSeekTo(targetMs)
                    },
                    onDragCancel = {
                        scrubState.cancelScrub()
                    },
                )
            }
        } else {
            Modifier
        }

    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(baseHeight + 20.dp)
                    .then(scrubGestureMod)
                    .drawBehind {
                        if (!isVisibleTrack) return@drawBehind
                        val fraction = scrubState.displayFractionSmooth(clock, isPlayingState.value).coerceIn(0f, 1f)
                        val stroke = dynamicThickness.toPx()
                        val y = size.height * 0.5f
                        val start = stroke * 0.5f
                        val end = (size.width - stroke * 0.5f).coerceAtLeast(start)
                        drawLine(rest, Offset(start, y), Offset(end, y), stroke, StrokeCap.Round)
                        if (fraction > 0f) {
                            val activeEnd = start + (end - start) * fraction
                            if (block.style == "wavy" || block.style == "wave") {
                                val amp = (stroke * 0.36f).coerceAtLeast(2f)
                                val lineW = (stroke * 0.42f).coerceAtLeast(3f)
                                var prevX = start
                                var prevY = y
                                val step = 6f
                                var x = start + step
                                while (x <= activeEnd) {
                                    val wy = y + sin(((x - start) / 22f) * PI).toFloat() * amp
                                    drawLine(played, Offset(prevX, prevY), Offset(x, wy), lineW, StrokeCap.Round)
                                    prevX = x
                                    prevY = wy
                                    x += step
                                }
                            } else {
                                drawLine(played, Offset(start, y), Offset(activeEnd, y), stroke, StrokeCap.Round)
                            }
                        }
                    },
        )

        if (block.showTimes) {
            val displayedSec by remember(scrubState) {
                derivedStateOf { scrubState.displayPositionMs() / 1_000L }
            }
            val durMs = scrubState.durationMsState.longValue
            val timeColor = env.tones.inkSoft
            val timeStyle =
                LocalTextStyle.current.copy(
                    fontFamily = env.fonts.bold,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp,
                )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = formatTimeMMSS(displayedSec * 1_000L),
                    style = timeStyle,
                    color = timeColor,
                    maxLines = 1,
                )
                Text(
                    text = formatTimeMMSS(durMs),
                    style = timeStyle,
                    color = timeColor,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun RenderVolumeBlock(
    block: MochyBlock.VolumeBlock,
    env: MochyRenderEnv,
    modifier: Modifier,
) {
    val activeColor = resolveMochyColor(block.colorToken, block.colorArgb, env)
    val trackColor = resolveMochyColor(block.trackToken, block.trackArgb, env)
    var localVol by remember { mutableFloatStateOf(env.snapshot.volumeFraction) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(env.snapshot.volumeFraction, dragging) {
        if (!dragging) localVol = env.snapshot.volumeFraction
    }
    val onVolumeChange by rememberUpdatedState(env.actions.onVolumeChange)
    val thickness by animateDpAsState(
        targetValue =
            when (block.style) {
                "line", "slim" -> 3.dp
                "thick" -> 7.dp
                "pill" -> 14.dp
                else -> if (dragging) 10.dp else 6.dp
            },
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
        label = "mochyVolumeThickness",
    )
    val baseHeight =
        when (block.style) {
            "line", "slim" -> 3.dp
            "thick" -> 7.dp
            "pill" -> 14.dp
            else -> 10.dp
        }
    val isMuted = localVol <= 0.001f

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (block.showIcons) {
            Icon(
                painter = painterResource(if (isMuted) VibraIcons.VolumeCross else VibraIcons.VolumeSmall),
                contentDescription = null,
                tint = activeColor.copy(alpha = 0.75f),
                modifier = Modifier.size(18.dp),
            )
        }
        Box(
            modifier =
                Modifier
                    .weight(1f)
                    .height(baseHeight + 20.dp)
                    .pointerInput(Unit) {
                        detectUnifiedHorizontalSliderGesture(
                            onTap = { frac ->
                                localVol = frac
                                onVolumeChange(frac)
                            },
                            onDragStart = { frac ->
                                dragging = true
                                localVol = frac
                                onVolumeChange(frac)
                            },
                            onDragMove = { frac ->
                                localVol = frac
                                onVolumeChange(frac)
                            },
                            onDragEnd = { dragging = false },
                            onDragCancel = { dragging = false },
                        )
                    }
                    .drawBehind {
                        val stroke = thickness.toPx()
                        val y = size.height * 0.5f
                        val start = stroke * 0.5f
                        val end = (size.width - stroke * 0.5f).coerceAtLeast(start)
                        drawLine(trackColor, Offset(start, y), Offset(end, y), stroke, StrokeCap.Round)
                        val clamped = localVol.coerceIn(0f, 1f)
                        if (clamped > 0f) {
                            drawLine(activeColor, Offset(start, y), Offset(start + (end - start) * clamped, y), stroke, StrokeCap.Round)
                        }
                    },
        )
        if (block.showIcons) {
            Icon(
                painter = painterResource(VibraIcons.VolumeLoud),
                contentDescription = null,
                tint = activeColor.copy(alpha = 0.75f),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun RenderShapeBlock(
    block: MochyBlock.ShapeBlock,
    env: MochyRenderEnv,
    modifier: Modifier,
) {
    val resolvedGradient =
        remember(block.colorTokens, block.colorsArgb, env.accentColor, env.tones, env.settings) {
            when {
                block.colorTokens.size >= 2 ->
                    block.colorTokens.mapNotNull { tok -> resolveMochyColorOrNull(tok, null, env) }
                block.colorsArgb.size >= 2 -> block.colorsArgb.map(::Color)
                else -> emptyList()
            }
        }
    val baseColor =
        when {
            block.colorTokens.size == 1 -> resolveMochyColor(block.colorTokens[0], block.colorArgb, env)
            block.colorsArgb.size == 1 -> Color(block.colorsArgb[0])
            else -> resolveMochyColor(block.fillToken, block.colorArgb, env)
        }
    val glass = block.glass
    val fillColors =
        when {
            resolvedGradient.size >= 2 -> resolvedGradient
            glass != null ->
                listOf(
                    glass.tintArgb?.let(::Color)
                        ?: if (baseColor.alpha < 0.05f) Color.White.copy(alpha = 0.14f) else baseColor,
                )
            else -> listOf(baseColor)
        }
    val fillBrush =
        remember(fillColors) {
            if (fillColors.size >= 2) Brush.horizontalGradient(fillColors) else SolidColor(fillColors[0])
        }
    val shape =
        remember(block.shape, block.corner) {
            when (block.shape) {
                "circle", "oval" -> CircleShape
                "pill", "line" -> RoundedCornerShape(percent = 50)
                else -> if (block.corner > 0f) RoundedCornerShape(block.corner.dp) else androidx.compose.ui.graphics.RectangleShape
            }
        }
    val isCircle = block.shape == "circle" || block.shape == "oval"
    val sizedMod =
        if (isCircle) {
            modifier.size((block.common.width ?: block.common.height ?: 2f).dp)
        } else {
            modifier
        }
    val strokeColor = resolveMochyColorOrNull(block.strokeColorToken, block.strokeColorArgb, env)
    val finalMod =
        when {
            block.stroke > 0f -> {
                val borderBrush = strokeColor?.let(::SolidColor) ?: fillBrush
                sizedMod.border(width = block.stroke.dp, brush = borderBrush, shape = shape)
            }
            glass != null && glass.outline ->
                sizedMod
                    .background(fillBrush, shape)
                    .border(width = 1.dp, color = Color.White.copy(alpha = 0.22f), shape = shape)
            else -> sizedMod.background(fillBrush, shape)
        }
    Box(modifier = finalMod)
}

@Composable
private fun RenderPathBlock(
    block: MochyBlock.PathBlock,
    resolvedState: ResolvedColorStateOverride,
    env: MochyRenderEnv,
    modifier: Modifier,
) {
    val composePath =
        remember(block.pathData) {
            runCatching {
                PathParser().parsePathString(block.pathData).toPath()
            }.getOrNull()
        } ?: return

    val vbW = block.viewBoxWidth.coerceAtLeast(0.01f)
    val vbH = block.viewBoxHeight.coerceAtLeast(0.01f)
    val vbAspect = (vbW / vbH).coerceIn(0.1f, 10f)
    val sizedMod =
        when {
            block.common.width != null && block.common.height != null -> modifier
            block.common.height != null -> modifier.width((block.common.height * vbAspect).dp)
            block.common.width != null -> modifier.height((block.common.width / vbAspect).dp)
            else -> modifier.size(width = (block.size * vbAspect).dp, height = block.size.dp)
        }

    val fillArgb = resolvedState.fillArgb ?: block.fillArgb
    val strokeColorArgb = resolvedState.strokeColorArgb ?: block.strokeColorArgb
    val density = LocalDensity.current
    val strokeWidthPx = with(density) { block.stroke.dp.toPx() }
    val refSizePx = with(density) { (block.common.height ?: block.common.width ?: block.size).dp.toPx() }.coerceAtLeast(1f)
    val cachedStroke =
        remember(block.stroke, strokeWidthPx, refSizePx, vbH) {
            if (block.stroke > 0f) {
                val scaleEst = (refSizePx / vbH).coerceAtLeast(0.01f)
                Stroke(
                    width = (strokeWidthPx / scaleEst).coerceAtLeast(0.5f),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                )
            } else {
                null
            }
        }

    Canvas(modifier = sizedMod) {
        val sx = size.width / vbW
        val sy = size.height / vbH
        val uniformScale = minOf(sx, sy)
        val drawW = vbW * uniformScale
        val drawH = vbH * uniformScale
        val offsetX = (size.width - drawW) * 0.5f
        val offsetY = (size.height - drawH) * 0.5f
        translate(left = offsetX, top = offsetY) {
            scale(scaleX = uniformScale, scaleY = uniformScale, pivot = Offset.Zero) {
                translate(left = -block.viewBoxMinX, top = -block.viewBoxMinY) {
                    if (fillArgb != null && ((fillArgb ushr 24) and 0xFFL) > 0L) {
                        drawPath(path = composePath, color = Color(fillArgb))
                    }
                    if (cachedStroke != null && strokeColorArgb != null) {
                        drawPath(
                            path = composePath,
                            color = Color(strokeColorArgb),
                            style = cachedStroke,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RenderImageBlock(
    block: MochyBlock.ImageBlock,
    env: MochyRenderEnv,
    clickAction: (() -> Unit)?,
    modifier: Modifier,
) {
    val shape = remember(block.corner) { RoundedCornerShape(block.corner.dp) }
    val contentScale =
        when (block.fit) {
            "fit", "contain" -> ContentScale.Fit
            "fill" -> ContentScale.FillBounds
            else -> ContentScale.Crop
        }
    val density = LocalDensity.current
    val imgMod =
        modifier
            .then(if (block.corner > 0f) Modifier.clip(shape) else Modifier)
            .then(
                if (clickAction != null) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = clickAction,
                    )
                } else {
                    Modifier
                },
            )
    val resolvedTint = resolveMochyColorOrNull(block.tintToken, block.tintArgb, env)
    val colorFilter = remember(resolvedTint) { resolvedTint?.let { ColorFilter.tint(it) } }
    val ref = block.imageRef
    if (ref.startsWith("{") && ref.endsWith("}")) {
        val coverUrl = resolveDynamicImageToken(ref, env.snapshot)
        if (coverUrl.isNullOrBlank()) {
            Box(modifier = imgMod.background(Color(0xFF1A1A1A)))
            return
        }
        if (block.blur > 0.1f) {
            val preBlurred = rememberMochyPreBlurredArtwork(artworkUrl = coverUrl, blurDp = block.blur)
            if (preBlurred != null) {
                Image(
                    bitmap = preBlurred.bitmap,
                    contentDescription = null,
                    contentScale = contentScale,
                    colorFilter = colorFilter,
                    modifier = imgMod,
                )
            }
            return
        }
        VibraArtwork(
            url = coverUrl,
            shape = shape,
            sizePx = SmallArtworkPx,
            contentDescription = null,
            modifier = imgMod,
        )
        return
    }

    val bundleDirPath = env.document.bundleDirPath ?: return
    var resolvedFile by remember(bundleDirPath, ref) { mutableStateOf<File?>(null) }
    LaunchedEffect(bundleDirPath, ref) {
        resolvedFile =
            withContext(Dispatchers.IO) {
                MochySkinBundleStore.resolveAssetFile(File(bundleDirPath), ref)
            }
    }
    val file = resolvedFile ?: return

    if (block.blur > 0.1f) {
        val preBlurredFile = rememberMochyPreBlurredFile(file = file, blurDp = block.blur)
        if (preBlurredFile != null) {
            Image(
                bitmap = preBlurredFile,
                contentDescription = null,
                contentScale = contentScale,
                colorFilter = colorFilter,
                modifier = imgMod,
            )
        }
        return
    }

    val maxDecodeW =
        block.common.width
            ?.let { with(density) { it.dp.roundToPx() }.coerceIn(64, 720) }
            ?: 512
    val maxDecodeH =
        block.common.height
            ?.let { with(density) { it.dp.roundToPx() }.coerceIn(64, 720) }
            ?: 512
    val context = LocalContext.current
    AsyncImage(
        model =
            remember(file, maxDecodeW, maxDecodeH) {
                ImageRequest.Builder(context).data(file).size(maxDecodeW, maxDecodeH).build()
            },
        contentDescription = null,
        contentScale = contentScale,
        colorFilter = colorFilter,
        modifier = imgMod,
    )
}

@Composable
private fun RenderButtonBlock(
    block: MochyBlock.ButtonBlock,
    resolvedState: ResolvedColorStateOverride,
    env: MochyRenderEnv,
    clickAction: (() -> Unit)?,
    modifier: Modifier,
) {
    val isActive =
        isMochyTargetActive(
            action = block.common.action,
            sheet = block.common.sheet,
            toggleSetting = block.common.toggleSetting,
            setFieldKey = block.common.setFieldKey,
            setFieldValue = block.common.setFieldValue,
            snapshot = env.snapshot,
            settings = env.settings,
        )
    val chosenImageRef = if (isActive && !block.imageOnRef.isNullOrBlank()) block.imageOnRef else block.imageRef
    val bundleDir = env.document.bundleDirPath
    val hasAssetCandidate = !chosenImageRef.isNullOrBlank() && !bundleDir.isNullOrBlank()
    var resolvedFile by remember(bundleDir, chosenImageRef) { mutableStateOf<File?>(null) }
    var assetChecked by remember(bundleDir, chosenImageRef) { mutableStateOf(!hasAssetCandidate) }
    if (!bundleDir.isNullOrBlank() && !chosenImageRef.isNullOrBlank()) {
        LaunchedEffect(bundleDir, chosenImageRef) {
            resolvedFile =
                withContext(Dispatchers.IO) {
                    MochySkinBundleStore.resolveAssetFile(File(bundleDir), chosenImageRef)
                }
            assetChecked = true
        }
    }
    val file = resolvedFile

    val shape = remember(block.corner) { block.corner?.let { RoundedCornerShape(it.dp) } ?: CircleShape }
    val fillSpecified = resolvedState.fillArgb != null || block.fillToken != null || block.fillArgb != null
    val systemActiveHighlight = isActive && file == null && !hasAssetCandidate && !fillSpecified
    val resolvedFill =
        when {
            systemActiveHighlight -> BUTTON_ACTIVE_FILL
            resolvedState.fillArgb != null -> Color(resolvedState.fillArgb)
            fillSpecified -> resolveMochyColorOrNull(block.fillToken, block.fillArgb, env) ?: env.tones.chip
            else -> env.tones.chip
        }
    val hasVisibleFill = resolvedFill.alpha > 0.004f
    val explicitInkColor =
        resolvedState.colorArgb?.let(::Color)
            ?: resolveMochyColorOrNull(block.colorToken, block.colorArgb, env)
    val tint =
        when {
            systemActiveHighlight -> Color.White
            explicitInkColor != null -> explicitInkColor
            else -> env.tones.ink
        }
    val pngTintColor = resolveMochyColorOrNull(block.tintToken, block.tintArgb, env)
    val pngColorFilter = remember(pngTintColor) { pngTintColor?.let { ColorFilter.tint(it) } }

    val interactionSource = remember { MutableInteractionSource() }
    val pressScale = remember { Animatable(1f) }
    val pressSpec = Liquid.spatial<Float>(LiquidSpeed.Fast)
    LaunchedEffect(interactionSource, env.reducedMotion) {
        if (env.reducedMotion) {
            pressScale.snapTo(1f)
            return@LaunchedEffect
        }
        interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is PressInteraction.Press -> pressScale.animateTo(0.86f, pressSpec)
                is PressInteraction.Release, is PressInteraction.Cancel -> pressScale.animateTo(1f, pressSpec)
            }
        }
    }

    val sizeDp = block.size.dp
    val sizedMod =
        if (block.common.width == null && block.common.height == null) {
            if (!block.label.isNullOrBlank()) {
                modifier.height(sizeDp)
            } else {
                modifier.size(sizeDp)
            }
        } else {
            modifier
        }
    var btnMod =
        sizedMod
            .graphicsLayer {
                val s = pressScale.value
                scaleX = s
                scaleY = s
            }
            .clip(shape)
    if (hasVisibleFill) {
        btnMod = btnMod.background(resolvedFill, shape)
    }
    if (clickAction != null) {
        btnMod =
            btnMod.clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = clickAction,
            )
    }

    val iconSizeDp = (block.size * 0.5f).coerceAtLeast(12f).dp
    val labelText = block.label?.takeIf { it.isNotBlank() }

    Box(modifier = btnMod, contentAlignment = Alignment.Center) {
        if (file != null) {
            val context = LocalContext.current
            if (labelText != null) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AsyncImage(
                        model = remember(file) { ImageRequest.Builder(context).data(file).size(192, 192).build() },
                        contentDescription = labelText,
                        contentScale = ContentScale.Fit,
                        colorFilter = pngColorFilter,
                        modifier = Modifier.size(iconSizeDp),
                    )
                    Text(
                        text = labelText,
                        style = TextStyle(fontFamily = env.fonts.regular, fontSize = 12.sp),
                        color = tint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                AsyncImage(
                    model = remember(file) { ImageRequest.Builder(context).data(file).size(192, 192).build() },
                    contentDescription = block.common.action ?: block.common.sheet,
                    contentScale = ContentScale.Fit,
                    colorFilter = pngColorFilter,
                    modifier = Modifier.size(iconSizeDp),
                )
            }
        } else if (assetChecked) {
            val iconRes =
                solarIconForTarget(
                    action = block.common.action,
                    sheet = block.common.sheet,
                    page = block.common.page,
                    openSheet = block.common.openSheet,
                    toggleSetting = block.common.toggleSetting,
                    setFieldKey = block.common.setFieldKey,
                    active = isActive,
                    isRepeatOne = env.snapshot.isRepeatOne,
                )
            if (labelText != null) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        painter = painterResource(iconRes),
                        contentDescription = labelText,
                        tint = tint,
                        modifier = Modifier.size(iconSizeDp),
                    )
                    Text(
                        text = labelText,
                        style = TextStyle(fontFamily = env.fonts.regular, fontSize = 12.sp),
                        color = tint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = block.common.action ?: block.common.sheet,
                    tint = tint,
                    modifier = Modifier.size(iconSizeDp),
                )
            }
        }
    }
}

// ---- Lyrics Engine (3 Mochy modes: mochy/page/full, custom, flow/terminal + default inline) --

@Composable
private fun RenderLyricsBlock(
    block: MochyBlock.LyricsBlock,
    env: MochyRenderEnv,
    clickAction: (() -> Unit)?,
    parentHasBoundedHeight: Boolean,
    modifier: Modifier,
) {
    when {
        block.style in MOCHY_FULL_STYLES ->
            RenderFullPageLyricsBlock(
                block = block,
                env = env,
                parentHasBoundedHeight = parentHasBoundedHeight,
                modifier = modifier,
            )
        block.style == "custom" ->
            RenderCustomLyricsBlock(
                block = block,
                env = env,
                clickAction = clickAction,
                modifier = modifier,
            )
        block.style in setOf("flow", "flowing", "terminal") ->
            RenderFlowLyricsBlock(
                block = block,
                env = env,
                clickAction = clickAction,
                modifier = modifier,
            )
        env.inSubPage ->
            RenderFullPageLyricsBlock(
                block = block,
                env = env,
                parentHasBoundedHeight = parentHasBoundedHeight,
                modifier = modifier,
            )
        else ->
            RenderCustomLyricsBlock(
                block = block,
                env = env,
                clickAction = clickAction,
                modifier = modifier,
            )
    }
}

private class LyricLayoutHolder {
    var result: TextLayoutResult? = null
}

private fun DrawScope.drawKaraokeSweep(
    result: TextLayoutResult,
    chars: Float,
    sungColor: Color,
) {
    if (chars <= 0f) return
    for (l in 0 until result.lineCount) {
        val start = result.getLineStart(l)
        val end = result.getLineEnd(l, visibleEnd = true)
        if (chars <= start) break
        val left = result.getLineLeft(l)
        val right = result.getLineRight(l)
        val rtl = result.getParagraphDirection(start) == ResolvedTextDirection.Rtl
        val whole = floor(chars).toInt().coerceIn(0, end)
        val next = (whole + 1).coerceAtMost(end)
        val edge =
            if (chars >= end) {
                if (rtl) left else right
            } else {
                val a = result.getHorizontalPosition(whole, usePrimaryDirection = true)
                val b = result.getHorizontalPosition(next, usePrimaryDirection = true)
                a + (b - a) * (chars - whole)
            }
        val top = result.getLineTop(l)
        val bottom = result.getLineBottom(l)
        clipRect(
            left = if (rtl) edge else min(left, edge),
            top = top,
            right = if (rtl) right else edge,
            bottom = bottom,
        ) {
            drawText(result, color = sungColor)
        }
    }
}

/**
 * Mode 2: 1:1 Mochy-Music `SkinCustomLyrics` (used by Kanso, MikuPixel, PureWave).
 * Default height `260.dp`, `LazyColumn(userScrollEnabled = false)` with `top = maxHeight * anchor`,
 * `Animatable` moving focus driving `past`/`current`/`next` poses + optional `lineEnter` + draw-phase karaoke `sweep`.
 */
@Composable
private fun RenderCustomLyricsBlock(
    block: MochyBlock.LyricsBlock,
    env: MochyRenderEnv,
    clickAction: (() -> Unit)?,
    modifier: Modifier,
) {
    val timedLines = env.lyricClock.lines
    val plainLines = env.lyricClock.plainLines
    val lyricTextScale =
        remember(block.scale, block.textScaleSettingKey, env.settings) {
            resolveEffectiveUserScale(block.scale, block.textScaleSettingKey, env.settings)
        }
    val baseColor = resolveMochyColor(block.colorToken, block.colorArgb, env)
    val sungColor = resolveMochyColor(block.sungColorToken, block.sungColorArgb, env)
    val weight = mapFontWeight(block.weight)
    val fontFamily = if (weight.weight >= FontWeight.SemiBold.weight) env.fonts.bold else env.fonts.regular
    val fontSizeSp = (block.sizeSp * lyricTextScale).sp
    val lineHeightSp = (block.sizeSp * lyricTextScale * 1.18f).sp
    val effectiveAlign = block.textAlign ?: env.layoutAlign
    val textAlign =
        when (effectiveAlign) {
            "center" -> TextAlign.Center
            "end", "right" -> TextAlign.End
            else -> TextAlign.Start
        }
    val origin =
        when (effectiveAlign) {
            "center" -> TransformOrigin(0.5f, 0.5f)
            "end", "right" -> TransformOrigin(1f, 0.5f)
            else -> TransformOrigin(0f, 0.5f)
        }
    val textStyle =
        remember(fontFamily, weight, fontSizeSp, lineHeightSp, textAlign) {
            TextStyle(
                fontFamily = fontFamily,
                fontWeight = weight,
                fontSize = fontSizeSp,
                lineHeight = lineHeightSp,
                textAlign = textAlign,
            )
        }
    val onTap = clickAction ?: env.actions.onLyrics

    val containerMod =
        modifier
            .fillMaxWidth()
            .then(if (block.common.height == null) Modifier.height(260.dp) else Modifier)
            .clipToBounds()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTap,
            )

    if (timedLines.isEmpty() && plainLines.isEmpty()) {
        Box(modifier = containerMod, contentAlignment = Alignment.Center) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    painter = painterResource(VibraIcons.LyricsBubble),
                    contentDescription = null,
                    tint = baseColor.copy(alpha = 0.56f),
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(R.string.vibra_lyrics),
                    style = textStyle.copy(fontSize = (block.sizeSp * 0.72f * lyricTextScale).sp),
                    color = baseColor.copy(alpha = 0.56f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        return
    }

    if (timedLines.isEmpty()) {
        LazyColumn(
            userScrollEnabled = false,
            verticalArrangement = Arrangement.spacedBy((block.gap * lyricTextScale).dp),
            modifier = containerMod,
        ) {
            itemsIndexed(plainLines, key = { idx, _ -> "p_$idx" }) { idx, text ->
                Text(
                    text = text,
                    style = textStyle,
                    color = if (idx == 0) sungColor else baseColor,
                    maxLines = block.lines,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        return
    }

    val current = env.lyricsSnippet.lineIndex.coerceIn(-1, timedLines.size)
    val focus = remember(timedLines) { Animatable(current.toFloat()) }
    LaunchedEffect(current, timedLines, env.reducedMotion) {
        val target = current.toFloat()
        val tr = block.lyricTransition
        when {
            env.reducedMotion || tr.durationMs == 0 -> focus.snapTo(target)
            tr.spring -> focus.animateTo(target, spring(dampingRatio = 0.82f, stiffness = 240f))
            else ->
                focus.animateTo(
                    target,
                    tween(durationMillis = tr.durationMs, easing = MochyKeyframeSampler.resolveEasing(tr.easing)),
                )
        }
    }

    val lineEnterSpec = block.lineEnter
    val lineEnterKf =
        remember(lineEnterSpec, env.keyframes) {
            lineEnterSpec?.let { it.inlineKeyframes ?: env.keyframes[it.keyframesName.lowercase()] }
        }
    val entered = remember(timedLines) { Animatable(Float.MAX_VALUE) }
    if (lineEnterSpec != null && lineEnterKf != null) {
        LaunchedEffect(current, timedLines, env.reducedMotion) {
            if (env.reducedMotion) return@LaunchedEffect
            val total = (lineEnterSpec.delayMs + lineEnterSpec.durationMs).toFloat().coerceAtLeast(1f)
            entered.snapTo(0f)
            entered.animateTo(total, tween(total.toInt(), easing = LinearEasing))
        }
    }

    val focusAt = remember(focus) { { focus.value } }
    val enteredAt = remember(entered) { { entered.value } }
    val isPlayingState = rememberUpdatedState(env.snapshot.isPlaying)

    BoxWithConstraints(modifier = containerMod) {
        val topPad = maxHeight * block.anchor.coerceIn(0f, 1f)
        val listState = rememberLazyListState(initialFirstVisibleItemIndex = current.coerceIn(0, (timedLines.size - 1).coerceAtLeast(0)))
        LaunchedEffect(current, timedLines, env.reducedMotion) {
            val target = current.coerceIn(0, (timedLines.size - 1).coerceAtLeast(0))
            if (env.reducedMotion) listState.scrollToItem(target) else listState.animateScrollToItem(target)
        }
        LazyColumn(
            state = listState,
            userScrollEnabled = false,
            contentPadding = PaddingValues(top = topPad, bottom = (maxHeight - topPad).coerceAtLeast(0.dp)),
            verticalArrangement = Arrangement.spacedBy((block.gap * lyricTextScale).dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            itemsIndexed(
                items = timedLines,
                key = { idx, line -> "${idx}_${line.startMs}" },
                contentType = { _, _ -> 0 },
            ) { index, line ->
                val place = (index - current).coerceIn(-1, 1)
                val layoutHolder = remember { LyricLayoutHolder() }
                val pose = remember { MochyPoseSum() }
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                pose.reset()
                                val dist = index - focusAt()
                                val away = min(abs(dist), 1f)
                                val side = if (dist < 0f) block.pastPose else block.nextPose
                                for (prop in MochyPoseProp.entries) {
                                    val curVal = block.currentPose[prop] ?: prop.neutral
                                    val targetVal = side[prop] ?: prop.neutral
                                    pose.add(prop, curVal + (targetVal - curVal) * away, 1f)
                                }
                                if (lineEnterSpec != null && lineEnterKf != null && place == 0) {
                                    val elapsed = enteredAt()
                                    if (elapsed < lineEnterSpec.delayMs + lineEnterSpec.durationMs) {
                                        val frac = MochyKeyframeSampler.timelinePosition(lineEnterSpec, elapsed)
                                        MochyKeyframeSampler.addToPose(lineEnterKf, frac, lineEnterSpec.easing, pose)
                                    }
                                }
                                translationX = pose.x.dp.toPx()
                                translationY = pose.y.dp.toPx()
                                scaleX = pose.scaleX
                                scaleY = pose.scaleY
                                rotationZ = pose.rotate
                                if (pose.rotateX != 0f || pose.rotateY != 0f) {
                                    rotationX = pose.rotateX
                                    rotationY = pose.rotateY
                                    cameraDistance = 14f * density
                                }
                                val finalAlpha = pose.alpha.coerceIn(0f, 1f)
                                alpha = finalAlpha
                                transformOrigin = origin
                                val blurPx = pose.blur.dp.toPx()
                                renderEffect =
                                    if (finalAlpha > 0.01f && blurPx > 0.5f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                        cachedDetailBlurEffect(blurPx)
                                    } else {
                                        null
                                    }
                            },
                ) {
                    Text(
                        text = line.text,
                        style = textStyle,
                        color = if (place < 0 || (place == 0 && !block.sweep)) sungColor else baseColor,
                        maxLines = block.lines,
                        overflow = TextOverflow.Ellipsis,
                        onTextLayout = { layoutHolder.result = it },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .drawWithContent {
                                    drawContent()
                                    if (!block.sweep || place != 0) return@drawWithContent
                                    val res = layoutHolder.result ?: return@drawWithContent
                                    val posMs = (env.scrubState.displayPositionMsSmooth(env.clock, isPlayingState.value) + env.lyricsSyncOffsetMs).coerceAtLeast(0L)
                                    val prog = env.lyricClock.lineProgress(posMs)
                                    drawKaraokeSweep(res, line.text.length * prog, sungColor)
                                },
                    )
                    if (block.translation && !line.translation.isNullOrBlank()) {
                        Text(
                            text = line.translation,
                            style =
                                textStyle.copy(
                                    fontSize = (block.sizeSp * lyricTextScale * 0.6f).sp,
                                    lineHeight = (block.sizeSp * lyricTextScale * 0.72f).sp,
                                ),
                            color = baseColor.copy(alpha = baseColor.alpha * 0.8f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Mode 3: 1:1 Mochy-Music `SkinFlowLyrics` (`style: "flow" | "terminal"`).
 * Default `72.dp` / `360.dp`, `userScrollEnabled = block.seekable` (`false` for `flow`, `true` for `terminal`),
 * `edgeFade`, `linesAbove`, `pastOpacity`, `nextOpacity`, `activeScale`, `prefix`, `timestamps`, blinking `cursor`, tap-to-seek.
 */
@Composable
private fun RenderFlowLyricsBlock(
    block: MochyBlock.LyricsBlock,
    env: MochyRenderEnv,
    clickAction: (() -> Unit)?,
    modifier: Modifier,
) {
    val haptics = rememberVibraHaptics()
    val timedLines = env.lyricClock.lines
    val isTerminal = block.style == "terminal"
    val defaultH = if (isTerminal) 360.dp else 72.dp
    val color = resolveMochyColor(block.colorToken, block.colorArgb, env)
    val activeColor = resolveMochyColor(block.sungColorToken, block.sungColorArgb, env)
    val activeFill = resolveMochyColorOrNull(block.activeFillToken, block.activeFillArgb, env)
    val activeInk = resolveMochyColorOrNull(block.activeInkToken, block.activeInkArgb, env)
    val onSeekTo by rememberUpdatedState(env.actions.onSeekTo)
    val effectiveAlign = block.textAlign ?: env.layoutAlign
    val textAlign =
        when (effectiveAlign) {
            "center" -> TextAlign.Center
            "end", "right" -> TextAlign.End
            else -> TextAlign.Start
        }
    val origin =
        when (effectiveAlign) {
            "center" -> TransformOrigin(0.5f, 0.5f)
            "end", "right" -> TransformOrigin(1f, 0.5f)
            else -> TransformOrigin(0f, 0.5f)
        }
    val current = env.lyricsSnippet.lineIndex.coerceIn(-1, timedLines.size)
    val listState = rememberLazyListState()
    LaunchedEffect(current, timedLines.size, block.linesAbove, env.reducedMotion) {
        if (timedLines.isEmpty()) return@LaunchedEffect
        val target = (current - block.linesAbove).coerceIn(0, (timedLines.size - 1).coerceAtLeast(0))
        if (listState.firstVisibleItemIndex == target && listState.firstVisibleItemScrollOffset == 0) return@LaunchedEffect
        if (env.reducedMotion) listState.scrollToItem(target) else listState.animateScrollToItem(target)
    }

    val cursorOn = remember { mutableStateOf(true) }
    LaunchedEffect(block.cursor, env.reducedMotion, env.snapshot.isPlaying) {
        if (!block.cursor || env.reducedMotion || !env.snapshot.isPlaying) {
            cursorOn.value = true
            return@LaunchedEffect
        }
        while (true) {
            delay(520L)
            cursorOn.value = !cursorOn.value
        }
    }

    val blankPrefix = remember(block.prefix) { " ".repeat(block.prefix.length) }
    val fadeModifier =
        if (!block.edgeFade) {
            Modifier
        } else {
            Modifier
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(brush = FLOW_EDGE_FADE_BRUSH, blendMode = BlendMode.DstIn)
                }
        }
    val isPlayingState = rememberUpdatedState(env.snapshot.isPlaying)
    // Single hoisted Animatable outside LazyColumn (0 per-item Animatable/LaunchedEffect churn at 120 Hz).
    val focusAnim = remember { Animatable(current.toFloat()) }
    LaunchedEffect(current, env.reducedMotion) {
        val target = current.toFloat()
        if (env.reducedMotion) {
            focusAnim.snapTo(target)
        } else {
            focusAnim.animateTo(target, animationSpec = spring(dampingRatio = 0.85f, stiffness = 360f))
        }
    }

    LazyColumn(
        state = listState,
        userScrollEnabled = block.seekable,
        contentPadding = PaddingValues(vertical = if (block.edgeFade) 8.dp else 0.dp),
        verticalArrangement = Arrangement.spacedBy(block.gap.dp),
        modifier =
            modifier
                .fillMaxWidth()
                .then(if (block.common.height == null) Modifier.height(defaultH) else Modifier)
                .clipToBounds()
                .then(fadeModifier)
                .then(
                    if (!block.seekable && clickAction != null) {
                        Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = clickAction,
                        )
                    } else {
                        Modifier
                    },
                ),
    ) {
        itemsIndexed(
            items = timedLines,
            key = { idx, line -> "${idx}_${line.startMs}" },
            contentType = { _, _ -> 0 },
        ) { index, line ->
            val sung = index == current
            val stamp = if (block.timestamps) "[${formatTimeMMSS(line.startMs)}] " else ""
            val text = (if (sung) block.prefix else blankPrefix) + stamp + line.text.ifBlank { "♪" }
            val layoutHolder = remember(text) { LyricLayoutHolder() }
            val rowFill = if (sung && activeFill != null) activeFill else Color.Transparent
            val resolvedColor =
                when {
                    sung && activeInk != null -> activeInk
                    sung && !block.sweep -> activeColor
                    else -> color
                }
            val drawCursor = sung && block.cursor

            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .background(rowFill)
                        .then(if (activeFill != null) Modifier.padding(horizontal = 6.dp, vertical = 3.dp) else Modifier)
                        .then(
                            if (block.seekable) {
                                Modifier.clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) {
                                    haptics.press()
                                    onSeekTo(line.startMs)
                                }
                            } else {
                                Modifier
                            },
                        )
                        .graphicsLayer {
                            val d = index.toFloat() - focusAnim.value
                            val activeWeight = (1f - abs(d)).coerceIn(0f, 1f)
                            val baseAlpha = if (d < 0f) block.pastOpacity else block.nextOpacity
                            alpha = (baseAlpha + (1f - baseAlpha) * activeWeight).coerceIn(0f, 1f)
                            val s = 1f + (block.activeScale - 1f) * activeWeight
                            scaleX = s
                            scaleY = s
                            transformOrigin = origin
                        },
            ) {
                Text(
                    text = text,
                    color = resolvedColor,
                    style =
                        TextStyle(
                            fontFamily = if (sung) env.fonts.bold else env.fonts.regular,
                            fontWeight = if (sung) FontWeight.Bold else mapFontWeight(block.weight),
                            fontSize = block.sizeSp.sp,
                            textAlign = textAlign,
                        ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { layoutHolder.result = it },
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .then(if (drawCursor) Modifier.vibraDamageBoundary() else Modifier)
                            .then(
                                if ((block.sweep && sung) || drawCursor) {
                                    Modifier.drawWithContent {
                                        drawContent()
                                        val res = layoutHolder.result ?: return@drawWithContent
                                        if (block.sweep && sung) {
                                            val posMs = (env.scrubState.displayPositionMsSmooth(env.clock, isPlayingState.value) + env.lyricsSyncOffsetMs).coerceAtLeast(0L)
                                            val prog = env.lyricClock.lineProgress(posMs)
                                            val prefixLen = block.prefix.length + stamp.length
                                            val chars = prefixLen + (text.length - prefixLen) * prog
                                            drawKaraokeSweep(res, chars, activeColor)
                                        }
                                        if (drawCursor && cursorOn.value && text.isNotEmpty()) {
                                            val box = res.getBoundingBox(text.lastIndex)
                                            val cursorW = (box.height * 0.48f).coerceAtLeast(4f)
                                            val gapPx = (box.height * 0.22f).coerceAtLeast(2f)
                                            val left = (box.right + gapPx).coerceAtMost((size.width - cursorW).coerceAtLeast(0f))
                                            drawRect(
                                                color = resolvedColor,
                                                topLeft = Offset(left, box.top + box.height * 0.1f),
                                                size = Size(cursorW, box.height * 0.8f),
                                            )
                                        }
                                    }
                                } else {
                                    Modifier
                                },
                            ),
                )
                if (block.translation && sung && !line.translation.isNullOrBlank()) {
                    Text(
                        text = line.translation,
                        color = activeColor.copy(alpha = 0.72f),
                        style =
                            TextStyle(
                                fontFamily = env.fonts.regular,
                                fontWeight = FontWeight.Medium,
                                fontSize = (block.sizeSp * 0.78f).coerceAtLeast(10f).sp,
                                textAlign = textAlign,
                            ),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

/**
 * Mode 1: 1:1 Mochy-Music `SkinMochyLyrics` (`style: "mochy" | "page" | "full"`).
 * `fillsColumn = true`, bounded via `heightIn(max = 1200.dp)`, `.clipToBounds()`, soft top/bottom fade.
 */
@Composable
private fun RenderFullPageLyricsBlock(
    block: MochyBlock.LyricsBlock,
    env: MochyRenderEnv,
    parentHasBoundedHeight: Boolean,
    modifier: Modifier,
) {
    val haptics = rememberVibraHaptics()
    val lyricTextScale =
        remember(block.scale, block.textScaleSettingKey, env.settings) {
            resolveEffectiveUserScale(block.scale, block.textScaleSettingKey, env.settings)
        }
    val sungColor = resolveMochyColor(block.sungColorToken, block.sungColorArgb, env)
    val baseInactive = resolveMochyColor(block.colorToken, block.colorArgb, env)
    val upcomingColor =
        remember(baseInactive, block.nextOpacity) {
            baseInactive.copy(alpha = block.nextOpacity.coerceIn(0.24f, 0.88f))
        }
    val pastColor =
        remember(baseInactive, block.pastOpacity) {
            baseInactive.copy(alpha = block.pastOpacity.coerceIn(0.18f, 0.78f))
        }
    val baseSizeSp = (block.sizeSp.takeIf { it > 0f } ?: 22f).coerceAtLeast(18f) * lyricTextScale
    val lineGapDp = (block.gap.coerceAtLeast(10f) * lyricTextScale).dp
    val rowCornerShape = remember(lyricTextScale) { RoundedCornerShape((12f * lyricTextScale).dp) }
    val effectiveAlign = block.textAlign ?: env.layoutAlign
    val textAlign =
        when (effectiveAlign) {
            "center" -> TextAlign.Center
            "end", "right" -> TextAlign.End
            else -> TextAlign.Start
        }
    val activeWeight = mapFontWeight(block.weight)
    val timedLines = env.lyricClock.lines
    val plainLines = env.lyricClock.plainLines
    val activeIndex = env.lyricsSnippet.lineIndex
    val listState = rememberLazyListState()
    val onSeekTo by rememberUpdatedState(env.actions.onSeekTo)
    val isPlayingState = rememberUpdatedState(env.snapshot.isPlaying)
    val density = LocalDensity.current

    val boundedMod =
        modifier
            .fillMaxWidth()
            .then(if (block.common.height == null && !parentHasBoundedHeight) Modifier.heightIn(max = MAX_FILL_HEIGHT_DP) else Modifier)
            .clipToBounds()

    BoxWithConstraints(modifier = boundedMod) {
        val viewportHeightPx =
            if (constraints.hasBoundedHeight) {
                constraints.maxHeight
            } else {
                with(density) { 420.dp.roundToPx() }
            }
        val anchorOffsetPx = -(viewportHeightPx * block.anchor.coerceIn(0.10f, 0.50f)).roundToInt()

        LaunchedEffect(activeIndex, timedLines.size, env.reducedMotion, anchorOffsetPx) {
            if (activeIndex >= 0 && activeIndex < timedLines.size && !listState.isScrollInProgress) {
                val targetIndex = if (block.showHeader) activeIndex + 1 else activeIndex
                if (env.reducedMotion) {
                    listState.scrollToItem(targetIndex, anchorOffsetPx)
                } else {
                    listState.animateScrollToItem(targetIndex, anchorOffsetPx)
                }
            }
        }

        val listMod =
            if (constraints.hasBoundedHeight) {
                Modifier.fillMaxSize()
            } else {
                Modifier.fillMaxWidth().heightIn(max = MAX_FILL_HEIGHT_DP)
            }

        if (timedLines.isEmpty() && plainLines.isEmpty()) {
            Box(
                modifier = listMod.padding(vertical = 36.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        painter = painterResource(VibraIcons.LyricsBubble),
                        contentDescription = null,
                        tint = upcomingColor,
                        modifier = Modifier.size((30f * lyricTextScale).dp),
                    )
                    Text(
                        text = stringResource(R.string.lyrics_not_found),
                        style =
                            TextStyle(
                                fontFamily = env.fonts.regular,
                                fontWeight = FontWeight.Medium,
                                fontSize = (15f * lyricTextScale).sp,
                                textAlign = TextAlign.Center,
                            ),
                        color = upcomingColor,
                    )
                }
            }
            return@BoxWithConstraints
        }

        val edgeFadeMod =
            Modifier
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(brush = FLOW_EDGE_FADE_BRUSH, blendMode = BlendMode.DstIn)
                }

        val rowHorizPadDp =
            if (env.inSubPage && env.subPagePaddingDp <= 0.5f) {
                (16f * lyricTextScale).dp
            } else {
                (8f * lyricTextScale).dp
            }

        LazyColumn(
            state = listState,
            modifier = listMod.then(edgeFadeMod),
            contentPadding =
                PaddingValues(
                    top = (20f * lyricTextScale).dp,
                    bottom = (96f * lyricTextScale).dp,
                ),
            verticalArrangement = Arrangement.spacedBy(lineGapDp),
        ) {
            if (block.showHeader) {
                item(key = "mochy_lyrics_header", contentType = "mochy_lyrics_header") {
                    Text(
                        text = stringResource(R.string.vibra_lyrics),
                        style =
                            TextStyle(
                                fontFamily = env.fonts.bold,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = (14f * lyricTextScale).sp,
                                textAlign = textAlign,
                            ),
                        color = upcomingColor,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = rowHorizPadDp)
                                .padding(bottom = (6f * lyricTextScale).dp),
                    )
                }
            }

            if (timedLines.isNotEmpty()) {
                itemsIndexed(
                    items = timedLines,
                    key = { idx, line -> "${idx}_${line.startMs}" },
                    contentType = { _, _ -> "mochy_lyric_line" },
                ) { idx, line ->
                    val isActive = idx == activeIndex
                    val isPast = activeIndex >= 0 && idx < activeIndex
                    val lineColor =
                        when {
                            isActive -> sungColor
                            isPast -> pastColor
                            else -> upcomingColor
                        }
                    val lineFontFamily = if (isActive) env.fonts.bold else env.fonts.regular
                    val lineWeight = if (isActive) activeWeight else FontWeight.Medium
                    val activeLineScale = block.activeScale.coerceIn(1.0f, 1.18f)
                    val layoutHolder = remember(line.text) { LyricLayoutHolder() }

                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clip(rowCornerShape)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {
                                        haptics.press()
                                        onSeekTo(line.startMs)
                                    },
                                )
                                .padding(
                                    horizontal = rowHorizPadDp,
                                    vertical = (5f * lyricTextScale).dp,
                                ),
                    ) {
                        Text(
                            text = line.text,
                            style =
                                TextStyle(
                                    fontFamily = lineFontFamily,
                                    fontWeight = lineWeight,
                                    fontSize = baseSizeSp.sp,
                                    lineHeight = (baseSizeSp * 1.30f).sp,
                                    textAlign = textAlign,
                                ),
                            color = if (isActive && block.sweep) upcomingColor else lineColor,
                            onTextLayout = { layoutHolder.result = it },
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .graphicsLayer {
                                        val s = if (isActive) activeLineScale else 0.97f
                                        scaleX = s
                                        scaleY = s
                                        transformOrigin =
                                            when (effectiveAlign) {
                                                "center" -> TransformOrigin(0.5f, 0.5f)
                                                "end", "right" -> TransformOrigin(1f, 0.5f)
                                                else -> TransformOrigin(0f, 0.5f)
                                            }
                                    }
                                    .then(
                                        if (isActive && block.sweep) {
                                            Modifier.drawWithContent {
                                                drawContent()
                                                val res = layoutHolder.result ?: return@drawWithContent
                                                val posMs = (env.scrubState.displayPositionMsSmooth(env.clock, isPlayingState.value) + env.lyricsSyncOffsetMs).coerceAtLeast(0L)
                                                val prog = env.lyricClock.lineProgress(posMs)
                                                drawKaraokeSweep(res, line.text.length * prog, sungColor)
                                            }
                                        } else {
                                            Modifier
                                        },
                                    ),
                        )
                    }
                }
            } else {
                itemsIndexed(
                    items = plainLines,
                    key = { idx, _ -> "plain_$idx" },
                    contentType = { _, _ -> "mochy_lyric_plain" },
                ) { _, text ->
                    Text(
                        text = text,
                        style =
                            TextStyle(
                                fontFamily = env.fonts.regular,
                                fontWeight = FontWeight.Medium,
                                fontSize = (baseSizeSp * 0.92f).sp,
                                lineHeight = (baseSizeSp * 1.30f).sp,
                                textAlign = textAlign,
                            ),
                        color = sungColor.copy(alpha = 0.88f),
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(
                                    horizontal = rowHorizPadDp,
                                    vertical = (3f * lyricTextScale).dp,
                                ),
                    )
                }
            }
        }
    }
}

@Composable
private fun RenderQueueBlock(
    block: MochyBlock.QueueBlock,
    env: MochyRenderEnv,
    parentHasBoundedHeight: Boolean,
    modifier: Modifier,
) {
    val haptics = rememberVibraHaptics()
    val effectiveScale = block.scale
    val baseTextColor = remember(block.colorArgb) { Color(block.colorArgb) }
    val mutedTextColor = remember(block.colorArgb) { Color(block.colorArgb).copy(alpha = 0.66f) }
    val rowFillColor =
        remember(block.rowFillArgb) {
            block.rowFillArgb?.let(::Color) ?: Color.White.copy(alpha = 0.06f)
        }
    val activeRowFillColor = remember { Color.White.copy(alpha = 0.14f) }
    val activeRowBorderColor = remember { Color.White.copy(alpha = 0.26f) }
    // Hybrid 1B: RoundedCornerShape only inside scrollable LazyColumn.
    val rowShape = remember(block.corner, effectiveScale) { RoundedCornerShape((block.corner * effectiveScale).dp) }
    val coverCornerDp = (block.corner.coerceAtMost(10f) * effectiveScale).dp
    val coverShape = remember(coverCornerDp) { RoundedCornerShape(coverCornerDp) }
    val coverSizeDp = (48f * effectiveScale).dp
    val rowGapDp = (8f * effectiveScale).dp

    val visibleItems =
        remember(env.snapshot.queueItems, block.limit) {
            val all = env.snapshot.queueItems
            if (block.limit <= 0) {
                all
            } else {
                val curIdx = all.indexOfFirst { it.isCurrent }.coerceAtLeast(0)
                val fromCurrent = all.drop(curIdx).take(block.limit)
                fromCurrent.ifEmpty { all.take(block.limit) }
            }
        }

    val listState = rememberLazyListState()
    val currentVisibleIndex = remember(visibleItems) { visibleItems.indexOfFirst { it.isCurrent } }
    LaunchedEffect(currentVisibleIndex, block.limit) {
        if (block.limit <= 0 && currentVisibleIndex > 0 && !listState.isScrollInProgress) {
            listState.scrollToItem((currentVisibleIndex - 1).coerceAtLeast(0))
        }
    }
    val onSelectQueueItem by rememberUpdatedState(env.actions.onSelectQueueItem)

    val boundedMod =
        modifier
            .fillMaxWidth()
            .then(if (block.common.height == null && !parentHasBoundedHeight) Modifier.heightIn(max = MAX_FILL_HEIGHT_DP) else Modifier)
            .clipToBounds()

    BoxWithConstraints(modifier = boundedMod) {
        val listMod =
            if (constraints.hasBoundedHeight) {
                Modifier.fillMaxSize()
            } else {
                Modifier.fillMaxWidth().heightIn(max = 420.dp)
            }

        if (visibleItems.isEmpty()) {
            Box(
                modifier = listMod.padding(vertical = 36.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        painter = painterResource(VibraIcons.Queue),
                        contentDescription = null,
                        tint = mutedTextColor,
                        modifier = Modifier.size((28f * effectiveScale).dp),
                    )
                    Text(
                        text = stringResource(R.string.vibra_queue_title),
                        style =
                            TextStyle(
                                fontFamily = env.fonts.regular,
                                fontWeight = FontWeight.Medium,
                                fontSize = (15f * effectiveScale).sp,
                            ),
                        color = mutedTextColor,
                    )
                }
            }
            return@BoxWithConstraints
        }

        LazyColumn(
            state = listState,
            modifier = listMod,
            contentPadding =
                PaddingValues(
                    top = (8f * effectiveScale).dp,
                    bottom = (32f * effectiveScale).dp,
                ),
            verticalArrangement = Arrangement.spacedBy(rowGapDp),
        ) {
            if (block.showHeader) {
                item(key = "mochy_queue_header", contentType = "mochy_queue_header") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = (6f * effectiveScale).dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.vibra_queue_title),
                            style =
                                TextStyle(
                                    fontFamily = env.fonts.bold,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = (16f * effectiveScale).sp,
                                ),
                            color = baseTextColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${env.snapshot.queuePosition} / ${env.snapshot.queueSize}",
                            style =
                                TextStyle(
                                    fontFamily = env.fonts.regular,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = (12f * effectiveScale).sp,
                                ),
                            color = mutedTextColor,
                            maxLines = 1,
                        )
                    }
                }
            }

            itemsIndexed(
                items = visibleItems,
                key = { _, item -> "${item.index}_${item.mediaId}" },
                contentType = { _, _ -> "mochy_queue_row" },
            ) { _, item ->
                val bg = if (item.isCurrent) activeRowFillColor else rowFillColor
                val titleColor = if (item.isCurrent) Color.White else baseTextColor
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(rowShape)
                            .background(bg, rowShape)
                            .then(
                                if (item.isCurrent) {
                                    Modifier.border(width = 1.dp, color = activeRowBorderColor, shape = rowShape)
                                } else {
                                    Modifier
                                },
                            )
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {
                                    haptics.press()
                                    onSelectQueueItem(item.index)
                                },
                            )
                            .padding(
                                horizontal = (12f * effectiveScale).dp,
                                vertical = (9f * effectiveScale).dp,
                            ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy((12f * effectiveScale).dp),
                ) {
                    VibraArtwork(
                        url = item.artworkUrl,
                        shape = coverShape,
                        sizePx = SmallArtworkPx,
                        contentDescription = null,
                        modifier = Modifier.size(coverSizeDp),
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy((2f * effectiveScale).dp),
                    ) {
                        Text(
                            text = item.title,
                            style =
                                TextStyle(
                                    fontFamily = if (item.isCurrent) env.fonts.bold else env.fonts.regular,
                                    fontWeight = if (item.isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                                    fontSize = (14.5f * effectiveScale).sp,
                                ),
                            color = titleColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (item.artist.isNotBlank()) {
                            Text(
                                text = item.artist,
                                style =
                                    TextStyle(
                                        fontFamily = env.fonts.regular,
                                        fontWeight = FontWeight.Normal,
                                        fontSize = (12.5f * effectiveScale).sp,
                                    ),
                                color = mutedTextColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (item.isCurrent) {
                        Icon(
                            painter = painterResource(VibraIcons.Soundwave),
                            contentDescription = stringResource(R.string.vibra_now_playing),
                            tint = Color.White,
                            modifier = Modifier.size((18f * effectiveScale).dp),
                        )
                    } else if (item.durationFormatted.isNotBlank()) {
                        Text(
                            text = item.durationFormatted,
                            style =
                                TextStyle(
                                    fontFamily = env.fonts.regular,
                                    fontWeight = FontWeight.Normal,
                                    fontSize = (12f * effectiveScale).sp,
                                ),
                            color = mutedTextColor,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RenderVisualizerBlock(
    block: MochyBlock.VisualizerBlock,
    env: MochyRenderEnv,
    modifier: Modifier,
) {
    val color = Color(block.colorArgb)
    val bandsScratch = remember { FloatArray(4) }
    val count = block.count.coerceIn(4, 64)
    val defaultMod =
        if (block.common.height == null) {
            val defaultH =
                when (block.style) {
                    "ring" -> 128.dp
                    "dots", "dot", "bubbles" -> 20.dp
                    else -> 64.dp
                }
            modifier.height(defaultH)
        } else {
            modifier
        }

    Canvas(modifier = defaultMod) {
        val t = env.clock.timeSecState.floatValue
        val envelope = env.clock.audioEnvelopeState.floatValue
        sampleProceduralAudioBandsInto(t, envelope, bandsScratch)
        val cap = if (block.round) StrokeCap.Round else StrokeCap.Butt

        when (block.style) {
            "ring" -> {
                val cx = size.width * 0.5f
                val cy = size.height * 0.5f
                val minDim = minOf(size.width, size.height)
                val innerFrac = (block.fillRatio.coerceIn(0.45f, 0.85f)) * 0.5f
                val baseR = minDim * innerFrac
                val maxBar = (minDim * 0.5f - baseR).coerceAtLeast(minDim * 0.08f)
                val strokeW = ((2.0 * PI * baseR) / count * 0.45).toFloat().coerceIn(2f, minDim * 0.04f)
                val stepAngle = (2.0 * PI) / count
                for (i in 0 until count) {
                    val angle = i * stepAngle - PI * 0.5
                    val band = bandsScratch[(i % 3) + 1]
                    val wave = (0.35f + 0.65f * abs(sin(t * 2.4 + i * 0.55).toFloat())) * band
                    val len = (maxBar * (0.28f + 0.72f * wave)).coerceAtLeast(2.5f)
                    val cosA = cos(angle).toFloat()
                    val sinA = sin(angle).toFloat()
                    drawLine(
                        color = color,
                        start = Offset(cx + cosA * baseR, cy + sinA * baseR),
                        end = Offset(cx + cosA * (baseR + len), cy + sinA * (baseR + len)),
                        strokeWidth = strokeW,
                        cap = cap,
                    )
                }
            }
            "dots", "dot", "bubbles" -> {
                val slotW = size.width / count.toFloat()
                val baseR = (minOf(slotW * 0.34f, size.height * 0.32f)).coerceIn(2f, 8f)
                val midY = size.height * 0.5f
                val maxBounce = (size.height * 0.28f).coerceAtLeast(1f)
                for (i in 0 until count) {
                    val band = bandsScratch[(i % 3) + 1]
                    val wave = (0.25f + 0.75f * abs(sin(t * 3.0 + i * 0.48).toFloat())) * band
                    val r = baseR * (0.85f + 0.35f * wave)
                    val dy = -maxBounce * wave * 0.45f
                    val cx = slotW * i + slotW * 0.5f
                    drawCircle(
                        color = color,
                        radius = r,
                        center = Offset(cx, midY + dy),
                    )
                }
            }
            else -> {
                val slotW = size.width / count.toFloat()
                val barW = (slotW * block.fillRatio.coerceIn(0.2f, 0.85f)).coerceIn(2f, size.height.coerceAtLeast(2f))
                val midY = size.height * 0.5f
                val maxHalfSpan = (midY - barW * 0.5f).coerceAtLeast(0f)
                for (i in 0 until count) {
                    val band = bandsScratch[(i % 3) + 1]
                    val wave = (0.30f + 0.70f * abs(sin(t * 3.1 + i * 0.42).toFloat())) * band
                    val halfSpan = (maxHalfSpan * wave).coerceIn(0f, maxHalfSpan)
                    val x = slotW * i + slotW * 0.5f
                    drawLine(
                        color = color,
                        start = Offset(x, midY - halfSpan),
                        end = Offset(x, midY + halfSpan),
                        strokeWidth = barW,
                        cap = cap,
                    )
                }
            }
        }
    }
}

@Composable
private fun RenderBottomBarBlock(
    block: MochyBlock.BottomBarBlock,
    env: MochyRenderEnv,
    modifier: Modifier,
) {
    if (block.style == "volume") {
        RenderVolumeBlock(
            block =
                MochyBlock.VolumeBlock(
                    common = MochyBlockCommon(),
                    style = "line",
                    colorArgb = block.colorArgb,
                    trackArgb = block.fillArgb,
                    showIcons = true,
                ),
            env = env,
            modifier = modifier,
        )
        return
    }
    val haptics = rememberVibraHaptics()
    val fill = Color(block.fillArgb)
    val tint = Color(block.colorArgb)
    val shape = remember(block.style, block.corner) { if (block.style == "pills") CircleShape else RoundedCornerShape(block.corner.dp) }
    val nextTrack = env.snapshot.upcoming.firstOrNull()

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(block.gap.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (block.style == "cards") {
            val lyricsCardSubtitle = env.lyricsSnippet.currentLine.ifBlank { stringResource(R.string.vibra_lyrics) }
            val queueCardSubtitle = nextTrack?.title?.ifBlank { null } ?: stringResource(R.string.vibra_menu_queue)
            val cards =
                listOf(
                    Triple(VibraIcons.LyricsBubble, stringResource(R.string.vibra_lyrics), lyricsCardSubtitle to env.actions.onLyrics),
                    Triple(VibraIcons.Queue, stringResource(R.string.vibra_menu_queue), queueCardSubtitle to env.actions.onQueue),
                )
            for ((iconRes, title, pair) in cards) {
                val (sub, onClick) = pair
                Column(
                    modifier =
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(shape)
                            .background(fill, shape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {
                                    haptics.press()
                                    onClick()
                                },
                            )
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            painter = painterResource(iconRes),
                            contentDescription = title,
                            tint = tint.copy(alpha = 0.72f),
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = title,
                            style = TextStyle(fontFamily = env.fonts.bold, fontWeight = FontWeight.SemiBold, fontSize = 11.sp),
                            color = tint.copy(alpha = 0.72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = sub,
                        style = TextStyle(fontFamily = env.fonts.bold, fontWeight = FontWeight.SemiBold, fontSize = 13.sp),
                        color = tint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        } else {
            val pills =
                listOf(
                    Triple(VibraIcons.LyricsBubble, stringResource(R.string.vibra_lyrics), env.actions.onLyrics),
                    Triple(VibraIcons.Queue, stringResource(R.string.vibra_menu_queue), env.actions.onQueue),
                )
            for ((iconRes, label, onClick) in pills) {
                Box(
                    modifier =
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(shape)
                            .background(fill, shape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {
                                    haptics.press()
                                    onClick()
                                },
                            ),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            painter = painterResource(iconRes),
                            contentDescription = label,
                            tint = tint,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = label,
                            style = TextStyle(fontFamily = env.fonts.bold, fontWeight = FontWeight.SemiBold, fontSize = 13.sp),
                            color = tint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RenderPlayBlock(
    block: MochyBlock.PlayBlock,
    env: MochyRenderEnv,
    modifier: Modifier,
) {
    val containerColor = block.colorArgb?.let(::Color) ?: env.accentColor
    val isPlain = block.shape == "plain" || block.shape == "glyph" || block.shape == "minimal"
    val isCookie = block.shape == "cookie" || block.shape == "flower"
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        VibraPlayButton(
            isPlaying = env.snapshot.isPlaying,
            isBuffering = false,
            onClick = env.actions.onPlayPause,
            size = block.size.dp,
            containerColor = if (isPlain) Color.Transparent else containerColor,
            contentColor = if (isPlain) Color.White else Color(0xFF14141A),
            morphToCircleWhenPaused = isCookie,
            circularStatic = !isCookie,
            plainGlyphOnly = isPlain,
            morphPlayPauseIcon = true,
        )
    }
}

@Composable
private fun RenderControlsBlock(
    block: MochyBlock.ControlsBlock,
    env: MochyRenderEnv,
    modifier: Modifier,
) {
    val haptics = rememberVibraHaptics()
    val isPlain = block.style == "plain" || block.style == "minimal" || block.style == "glyph"
    val fillColor =
        if (isPlain) {
            Color.Transparent
        } else {
            resolveMochyColorOrNull(block.colorToken, block.colorArgb, env) ?: env.tones.chip
        }
    val iconTint =
        resolveMochyColorOrNull(block.iconColorToken, block.iconColorArgb, env) ?: env.tones.ink
    val rawButton = block.size.coerceIn(28f, 108f)
    val rawSpacing = (rawButton * 0.35f).coerceIn(4f, 40f)
    val neededWidth = rawButton * 3f + rawSpacing * 2f

    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
        val fitScale =
            if (maxWidth.value > 0f && neededWidth > maxWidth.value) {
                (maxWidth.value / neededWidth).coerceIn(0.4f, 1f)
            } else {
                1f
            }
        val buttonSizeDp = (rawButton * fitScale).dp
        val spacingDp = (rawSpacing * fitScale).dp
        val glyphSizeDp = (rawButton * 0.50f * fitScale).coerceIn(14f, 54f).dp

        Row(
            horizontalArrangement = Arrangement.spacedBy(spacingDp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MochyTransportCircleButton(
                iconRes = VibraIcons.SkipPreviousBold,
                contentDescription = stringResource(R.string.vibra_skip_previous),
                sizeDp = buttonSizeDp,
                glyphSizeDp = glyphSizeDp,
                fillColor = fillColor,
                iconTint = iconTint,
                reducedMotion = env.reducedMotion,
                onClick = {
                    haptics.press()
                    env.actions.onPrevious()
                },
            )
            MochyTransportCircleButton(
                iconRes = if (env.snapshot.isPlaying) VibraIcons.Pause else VibraIcons.Play,
                contentDescription = stringResource(if (env.snapshot.isPlaying) R.string.pause else R.string.play),
                sizeDp = buttonSizeDp,
                glyphSizeDp = glyphSizeDp,
                fillColor = fillColor,
                iconTint = iconTint,
                reducedMotion = env.reducedMotion,
                onClick = {
                    haptics.press()
                    env.actions.onPlayPause()
                },
            )
            MochyTransportCircleButton(
                iconRes = VibraIcons.SkipNextBold,
                contentDescription = stringResource(R.string.vibra_skip_next),
                sizeDp = buttonSizeDp,
                glyphSizeDp = glyphSizeDp,
                fillColor = fillColor,
                iconTint = iconTint,
                reducedMotion = env.reducedMotion,
                onClick = {
                    haptics.press()
                    env.actions.onNext()
                },
            )
        }
    }
}

@Composable
private fun MochyTransportCircleButton(
    iconRes: Int,
    contentDescription: String,
    sizeDp: Dp,
    glyphSizeDp: Dp,
    fillColor: Color,
    iconTint: Color,
    reducedMotion: Boolean,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressScale = remember { Animatable(1f) }
    val pressSpec = Liquid.spatial<Float>(LiquidSpeed.Fast)
    LaunchedEffect(interactionSource, reducedMotion) {
        if (reducedMotion) {
            pressScale.snapTo(1f)
            return@LaunchedEffect
        }
        interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is PressInteraction.Press -> pressScale.animateTo(0.86f, pressSpec)
                is PressInteraction.Release, is PressInteraction.Cancel -> pressScale.animateTo(1f, pressSpec)
            }
        }
    }
    Box(
        modifier =
            Modifier
                .size(sizeDp)
                .graphicsLayer {
                    val s = pressScale.value
                    scaleX = s
                    scaleY = s
                }
                .clip(CircleShape)
                .then(if (fillColor.alpha > 0.004f) Modifier.background(fillColor, CircleShape) else Modifier)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick,
                ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            tint = iconTint,
            modifier = Modifier.size(glyphSizeDp),
        )
    }
}

private data class ResolvedColorStateOverride(
    val fillArgb: Long? = null,
    val colorArgb: Long? = null,
    val strokeColorArgb: Long? = null,
)

private fun rememberResolvedColorStateOverride(
    common: MochyBlockCommon,
    ctx: MochyConditionContext,
): ResolvedColorStateOverride {
    if (common.states.isEmpty()) return ResolvedColorStateOverride()
    var fillArgb: Long? = null
    var colorArgb: Long? = null
    var strokeColorArgb: Long? = null
    for (st in common.states) {
        if (MochyConditionEvaluator.evaluate(st.condition, ctx)) {
            st.fillArgb?.let { fillArgb = it }
            st.colorArgb?.let { colorArgb = it }
            st.strokeColorArgb?.let { strokeColorArgb = it }
        }
    }
    return ResolvedColorStateOverride(
        fillArgb = fillArgb,
        colorArgb = colorArgb,
        strokeColorArgb = strokeColorArgb,
    )
}

private fun buildMochyGradientBrush(
    colors: List<Color>,
    direction: String?,
): Brush =
    when (direction) {
        "horizontal", "across" -> Brush.horizontalGradient(colors)
        "diagonal" -> Brush.linearGradient(colors, start = Offset.Zero, end = Offset.Infinite)
        "radial", "round" -> Brush.radialGradient(colors)
        else -> Brush.verticalGradient(colors)
    }

internal fun resolveDynamicImageToken(
    ref: String,
    snapshot: MochyRuntimeSnapshot,
): String? {
    val lower = ref.trim().lowercase()
    if (lower == "{cover}" || lower == "{artwork}") return snapshot.artworkUrl
    if (lower == "{prevcover}" || lower == "{previouscover}") return snapshot.prevArtworkUrl
    if (lower == "{nextcover}" || lower == "{next1cover}") return snapshot.upcomingCoverUrl(0)
    if (lower.startsWith("{next") && lower.endsWith("cover}")) {
        val idx = lower.removePrefix("{next").removeSuffix("cover}").toIntOrNull()
        if (idx != null && idx in 1..10) return snapshot.upcomingCoverUrl(idx - 1)
    }
    return null
}

/**
 * Exhaustive dispatcher for all 58 `MochyButtonKind` + 24 `MochySheetKind` + `SetField` / `toggle`
 * + `page` -> `customise` + custom module `openSheet`.
 */
internal fun dispatchMochyInteraction(
    action: String?,
    sheet: String?,
    toggleSetting: String?,
    actions: MochySkinActions,
    haptics: app.vibra.ui.haptics.VibraHaptics? = null,
    page: String? = null,
    openSheet: String? = null,
    setFieldKey: String? = null,
    setFieldValue: String? = null,
) {
    if (!toggleSetting.isNullOrBlank()) {
        haptics?.tick()
        actions.onToggleSetting(toggleSetting)
        return
    }
    if (!setFieldKey.isNullOrBlank()) {
        haptics?.tick()
        actions.onSetSetting(setFieldKey, setFieldValue)
        return
    }
    if (!openSheet.isNullOrBlank()) {
        haptics?.press()
        actions.onOpenCustomSheet(openSheet)
        return
    }
    if (!page.isNullOrBlank() && action.isNullOrBlank() && sheet.isNullOrBlank()) {
        haptics?.press()
        actions.onCustomise()
        return
    }

    val btnKind = MochySkinDslParser.resolveButtonKind(action)
    if (btnKind != null) {
        dispatchButtonKind(btnKind, actions, haptics)
        return
    }

    val sheetKind = MochySkinDslParser.resolveSheetKind(sheet)
    if (sheetKind != null) {
        dispatchSheetKind(sheetKind, actions, haptics)
        return
    }

    // Fallback: some skins place button actions inside `sheet` or vice versa.
    MochySkinDslParser.resolveButtonKind(sheet)?.let {
        dispatchButtonKind(it, actions, haptics)
        return
    }
    MochySkinDslParser.resolveSheetKind(action)?.let {
        dispatchSheetKind(it, actions, haptics)
        return
    }
    if (!page.isNullOrBlank()) {
        haptics?.press()
        actions.onCustomise()
    }
}

private fun dispatchButtonKind(
    kind: MochyButtonKind,
    actions: MochySkinActions,
    haptics: app.vibra.ui.haptics.VibraHaptics?,
) {
    when (kind) {
        MochyButtonKind.PlayPause -> {
            haptics?.press()
            actions.onPlayPause()
        }
        MochyButtonKind.Play -> {
            haptics?.press()
            actions.onPlay()
        }
        MochyButtonKind.Pause -> {
            haptics?.press()
            actions.onPause()
        }
        MochyButtonKind.Previous -> {
            haptics?.press()
            actions.onPrevious()
        }
        MochyButtonKind.Next -> {
            haptics?.press()
            actions.onNext()
        }
        MochyButtonKind.Like -> actions.onLike()
        MochyButtonKind.Shuffle -> {
            haptics?.tick()
            actions.onShuffle()
        }
        MochyButtonKind.Repeat -> {
            haptics?.tick()
            actions.onRepeat()
        }
        MochyButtonKind.Lyrics -> {
            haptics?.press()
            actions.onLyrics()
        }
        MochyButtonKind.Queue -> {
            haptics?.press()
            actions.onQueue()
        }
        MochyButtonKind.Forward -> {
            haptics?.press()
            actions.onSeekRelative(10_000L)
        }
        MochyButtonKind.Rewind -> {
            haptics?.press()
            actions.onSeekRelative(-10_000L)
        }
        MochyButtonKind.Forward30 -> {
            haptics?.press()
            actions.onSeekRelative(30_000L)
        }
        MochyButtonKind.Rewind30 -> {
            haptics?.press()
            actions.onSeekRelative(-30_000L)
        }
        MochyButtonKind.Restart -> {
            haptics?.press()
            actions.onSeekTo(0L)
        }
        MochyButtonKind.OtherMenu -> {
            haptics?.press()
            actions.onOtherMenu()
        }
        MochyButtonKind.Artist -> {
            haptics?.press()
            actions.onArtist()
        }
        MochyButtonKind.Album -> {
            haptics?.press()
            actions.onAlbum()
        }
        MochyButtonKind.Menu -> {
            haptics?.press()
            actions.onMenu()
        }
        MochyButtonKind.Customise, MochyButtonKind.Editor, MochyButtonKind.EditPlayer -> {
            haptics?.press()
            actions.onCustomise()
        }
        MochyButtonKind.Close, MochyButtonKind.Back, MochyButtonKind.Unlock -> {
            haptics?.press()
            actions.onClose()
        }
        MochyButtonKind.Equalizer, MochyButtonKind.AudioLab -> {
            haptics?.press()
            actions.onEqualizer()
        }
        MochyButtonKind.FloatingLyrics,
        MochyButtonKind.LyricsProvider,
        MochyButtonKind.LyricsOffset,
        MochyButtonKind.LyricsTranslation,
        MochyButtonKind.LyricsEditor,
        -> {
            haptics?.press()
            actions.onLyricsOptions()
        }
        MochyButtonKind.Library, MochyButtonKind.Pin -> {
            haptics?.tick()
            actions.onToggleLibrary()
        }
        MochyButtonKind.Download -> {
            haptics?.press()
            actions.onDownload()
        }
        MochyButtonKind.Radio -> {
            haptics?.press()
            actions.onRadio()
        }
        MochyButtonKind.Share -> {
            haptics?.press()
            actions.onShare()
        }
        MochyButtonKind.SleepTimer -> {
            haptics?.press()
            actions.onSleepTimer()
        }
        MochyButtonKind.Output, MochyButtonKind.Devices -> {
            haptics?.press()
            actions.onOutput()
        }
        MochyButtonKind.Speed -> {
            haptics?.press()
            actions.onSpeed()
        }
        MochyButtonKind.SongEdit,
        MochyButtonKind.VideoQuality,
        MochyButtonKind.CanvasQuality,
        MochyButtonKind.VideoPicker,
        MochyButtonKind.FullVideo,
        -> {
            haptics?.press()
            actions.onOtherMenu()
        }
        MochyButtonKind.SongDetails, MochyButtonKind.StreamInfo -> {
            haptics?.press()
            actions.onSongDetails()
        }
        MochyButtonKind.AddToPlaylist, MochyButtonKind.CreatePlaylist -> {
            haptics?.press()
            actions.onAddToPlaylist()
        }
        MochyButtonKind.VolumeUp -> {
            haptics?.tick()
            actions.onVolumeStep(AudioManager.ADJUST_RAISE)
        }
        MochyButtonKind.VolumeDown -> {
            haptics?.tick()
            actions.onVolumeStep(AudioManager.ADJUST_LOWER)
        }
        MochyButtonKind.Mute -> {
            haptics?.tick()
            actions.onToggleMute()
        }
        MochyButtonKind.Settings -> {
            haptics?.press()
            actions.onNavigateSettings()
        }
        MochyButtonKind.Search -> {
            haptics?.press()
            actions.onNavigateSearch()
        }
        MochyButtonKind.Home -> {
            haptics?.press()
            actions.onNavigateHome()
        }
        MochyButtonKind.Rotate -> {
            haptics?.press()
            actions.onRotate()
        }
        MochyButtonKind.OpenPlayer -> Unit
    }
}

private fun dispatchSheetKind(
    kind: MochySheetKind,
    actions: MochySkinActions,
    haptics: app.vibra.ui.haptics.VibraHaptics?,
) {
    haptics?.press()
    when (kind) {
        MochySheetKind.Speed -> actions.onSpeed()
        MochySheetKind.PlayerMenu,
        MochySheetKind.SongMenu,
        MochySheetKind.PlaylistMenu,
        MochySheetKind.ArtistMenu,
        MochySheetKind.SongEdit,
        MochySheetKind.VideoQuality,
        MochySheetKind.CanvasQuality,
        MochySheetKind.VideoPicker,
        -> actions.onOtherMenu()
        MochySheetKind.SleepTimer -> actions.onSleepTimer()
        MochySheetKind.Output, MochySheetKind.Devices -> actions.onOutput()
        MochySheetKind.SongDetails, MochySheetKind.StreamInfo -> actions.onSongDetails()
        MochySheetKind.Share -> actions.onShare()
        MochySheetKind.AddToPlaylist, MochySheetKind.CreatePlaylist -> actions.onAddToPlaylist()
        MochySheetKind.LyricsProvider,
        MochySheetKind.LyricsOffset,
        MochySheetKind.LyricsTranslation,
        MochySheetKind.LyricsEditor,
        -> actions.onLyricsOptions()
        MochySheetKind.Customise, MochySheetKind.EditPlayer, MochySheetKind.ModulePage -> actions.onCustomise()
    }
}

private fun parseBoxAlignment(align: String): Alignment =
    when (align.lowercase()) {
        "top" -> Alignment.TopCenter
        "bottom" -> Alignment.BottomCenter
        "start", "left" -> Alignment.CenterStart
        "end", "right" -> Alignment.CenterEnd
        "topstart", "top_start", "topleft" -> Alignment.TopStart
        "topend", "top_end", "topright" -> Alignment.TopEnd
        "bottomstart", "bottom_start", "bottomleft" -> Alignment.BottomStart
        "bottomend", "bottom_end", "bottomright" -> Alignment.BottomEnd
        else -> Alignment.Center
    }

private fun parseHorizontalAlignment(align: String): Alignment.Horizontal =
    when (align.lowercase()) {
        "start", "left" -> Alignment.Start
        "end", "right" -> Alignment.End
        else -> Alignment.CenterHorizontally
    }

/**
 * In-player Noir modal sheet exposing a Mochy DSL skin's configurable `settings`
 * hosted OUTSIDE `ScaledContent(factor)`.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MochySkinCustomiseSheet(
    document: MochySkinDocument,
    player: MochySkinPlayer,
    currentValues: Map<String, String>,
    onSetValue: (key: String, value: String) -> Unit,
    onResetDefaults: () -> Unit,
    onDismiss: () -> Unit,
) {
    val haptics = rememberVibraHaptics()
    val colors = VibraTheme.colors
    val orderedSettings =
        remember(document.settings, player.customise) {
            val byKey = linkedMapOf<String, app.vibra.modules.mochy.skin.MochySkinSetting>()
            for (s in document.settings) byKey[s.key] = s
            val explicit = player.customise?.settingKeys?.mapNotNull { byKey[it] }.orEmpty()
            if (explicit.isEmpty()) {
                byKey.values.toList()
            } else {
                val explicitKeys = explicit.mapTo(HashSet()) { it.key }
                explicit + byKey.values.filter { it.key !in explicitKeys }
            }
        }
    val sheetTitle =
        player.customise?.title?.takeIf { it.isNotBlank() }
            ?: player.name.ifBlank { document.name }

    VibraSettingsModalSheet(
        id = "mochy_skin_customise_${document.moduleId}",
        title = sheetTitle,
        subtitle = stringResource(R.string.vibra_player_skin_customise_subtitle),
        onDismiss = onDismiss,
        footer = {
            VibraSettingsActionButton(
                text = stringResource(R.string.vibra_player_skin_reset_defaults),
                iconRes = VibraIcons.Restart,
                onClick = {
                    haptics.confirm()
                    onResetDefaults()
                },
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) {
        if (orderedSettings.isEmpty()) {
            Text(
                text = stringResource(R.string.vibra_player_skin_no_settings),
                style = VibraSettingsTokens.RowSubtitleStyle,
                color = colors.muted,
                modifier = Modifier.padding(vertical = 12.dp),
            )
            return@VibraSettingsModalSheet
        }

        VibraSettingsCard {
            for (setting in orderedSettings) {
                val value = currentValues[setting.key] ?: setting.defaultValue
                row {
                    when (setting.kind) {
                        MochySkinSettingKind.TOGGLE -> {
                            VibraSettingsSwitchRow(
                                title = setting.label,
                                subtitle = setting.description.ifBlank { null },
                                checked = value.equals("true", ignoreCase = true),
                                onCheckedChange = { checked ->
                                    onSetValue(setting.key, checked.toString())
                                },
                            )
                        }
                        MochySkinSettingKind.SLIDER -> {
                            val rawMin = (setting.minValue?.takeIf { it.isFinite() } ?: 0f).coerceIn(-1_000_000f, 1_000_000f)
                            val rawMax =
                                (setting.maxValue?.takeIf { it.isFinite() } ?: maxOf(100f, rawMin + 1f))
                                    .coerceIn(-1_000_000f, 1_000_000f)
                            val minV = rawMin
                            val maxV = if (rawMax > rawMin && (rawMax - rawMin).isFinite()) rawMax else rawMin + 1f
                            val cur = value.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(minV, maxV) ?: minV
                            val step = setting.step?.takeIf { it.isFinite() && it > 0f }
                            val formattedCur = formatSliderSettingValue(cur, step)
                            VibraSettingsSliderRow(
                                title = setting.label,
                                valueLabel = formattedCur,
                                value = cur,
                                valueRange = minV..maxV,
                                onValueChange = { next ->
                                    val snapped = snapSliderSettingValue(next, minV, maxV, step)
                                    onSetValue(setting.key, formatSliderSettingValue(snapped, step))
                                },
                                minLabel = formatSliderSettingValue(minV, step),
                                maxLabel = formatSliderSettingValue(maxV, step),
                                snapToInt = false,
                            )
                        }
                        MochySkinSettingKind.COLOR -> {
                            MochyColorSettingRow(
                                label = setting.label,
                                description = setting.description,
                                value = value,
                                accentColor = colors.accent,
                                mutedColor = colors.muted,
                                onValueChange = { next -> onSetValue(setting.key, next) },
                            )
                        }
                        MochySkinSettingKind.TEXT -> {
                            MochyTextSettingRow(
                                label = setting.label,
                                description = setting.description,
                                value = value,
                                defaultValue = setting.defaultValue,
                                accentColor = colors.accent,
                                mutedColor = colors.muted,
                                onValueChange = { next -> onSetValue(setting.key, next) },
                            )
                        }
                        MochySkinSettingKind.SELECT -> {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = setting.label,
                                    style = VibraSettingsTokens.RowTitleStyle,
                                    color = colors.accent,
                                )
                                if (setting.description.isNotBlank()) {
                                    Text(
                                        text = setting.description,
                                        style = VibraSettingsTokens.RowSubtitleStyle,
                                        color = colors.muted,
                                    )
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    for (opt in setting.options) {
                                        VibraChip(
                                            label = opt.label,
                                            selected = opt.value == value,
                                            onClick = {
                                                haptics.tick()
                                                onSetValue(setting.key, opt.value)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private val MOCHY_COLOR_PRESETS =
    listOf(
        "#FFFFFF",
        "#00E5FF",
        "#FF2E93",
        "#FF3B30",
        "#FF9500",
        "#34C759",
        "#AF52DE",
        "#0A84FF",
        "#FFD60A",
        "#00000000",
    )

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MochyColorSettingRow(
    label: String,
    description: String,
    value: String,
    accentColor: Color,
    mutedColor: Color,
    onValueChange: (String) -> Unit,
) {
    val haptics = rememberVibraHaptics()
    var draft by remember(value) { mutableStateOf(value) }
    val previewColor =
        remember(draft) {
            MochySkinDslParser.parseColorArgb(draft)?.let(::Color) ?: Color.Transparent
        }
    Column(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier =
                    Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(previewColor, CircleShape)
                        .border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = VibraSettingsTokens.RowTitleStyle,
                    color = accentColor,
                )
                if (description.isNotBlank()) {
                    Text(
                        text = description,
                        style = VibraSettingsTokens.RowSubtitleStyle,
                        color = mutedColor,
                    )
                }
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            for (hex in MOCHY_COLOR_PRESETS) {
                val swatchColor = MochySkinDslParser.parseColorArgb(hex)?.let(::Color) ?: Color.Transparent
                val selected = draft.trim().equals(hex, ignoreCase = true)
                Box(
                    modifier =
                        Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(if (swatchColor.alpha < 0.01f) Color.White.copy(alpha = 0.08f) else swatchColor, CircleShape)
                            .border(
                                width = if (selected) 2.5.dp else 1.dp,
                                color = if (selected) Color.White else Color.White.copy(alpha = 0.24f),
                                shape = CircleShape,
                            )
                            .clickable {
                                haptics.tick()
                                draft = hex
                                onValueChange(hex)
                            },
                    contentAlignment = Alignment.Center,
                ) {
                    if (swatchColor.alpha < 0.01f) {
                        Icon(
                            painter = painterResource(VibraIcons.Close),
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.7f),
                            modifier = Modifier.size(12.dp),
                        )
                    }
                }
            }
        }
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White.copy(alpha = 0.06f))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            BasicTextField(
                value = draft,
                onValueChange = { next ->
                    val trimmed = next.take(16)
                    draft = trimmed
                    if (trimmed.isBlank() || MochySkinDslParser.parseColorArgb(trimmed) != null) {
                        onValueChange(trimmed.trim())
                    }
                },
                singleLine = true,
                textStyle = VibraSettingsTokens.RowTitleStyle.copy(color = Color.White),
                cursorBrush = SolidColor(Color.White),
                modifier = Modifier.fillMaxWidth(),
                decorationBox = { inner ->
                    if (draft.isEmpty()) {
                        Text(
                            text = "#RRGGBB",
                            style = VibraSettingsTokens.RowSubtitleStyle,
                            color = mutedColor.copy(alpha = 0.7f),
                        )
                    }
                    inner()
                },
            )
        }
    }
}

@Composable
private fun MochyTextSettingRow(
    label: String,
    description: String,
    value: String,
    defaultValue: String,
    accentColor: Color,
    mutedColor: Color,
    onValueChange: (String) -> Unit,
) {
    var draft by remember(value) { mutableStateOf(value) }
    Column(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = label,
            style = VibraSettingsTokens.RowTitleStyle,
            color = accentColor,
        )
        if (description.isNotBlank()) {
            Text(
                text = description,
                style = VibraSettingsTokens.RowSubtitleStyle,
                color = mutedColor,
            )
        }
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White.copy(alpha = 0.06f))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            BasicTextField(
                value = draft,
                onValueChange = { next ->
                    val clean = next.take(64)
                    draft = clean
                    onValueChange(clean)
                },
                singleLine = true,
                textStyle = VibraSettingsTokens.RowTitleStyle.copy(color = Color.White),
                cursorBrush = SolidColor(Color.White),
                modifier = Modifier.fillMaxWidth(),
                decorationBox = { inner ->
                    if (draft.isEmpty() && defaultValue.isNotBlank()) {
                        Text(
                            text = defaultValue,
                            style = VibraSettingsTokens.RowSubtitleStyle,
                            color = mutedColor.copy(alpha = 0.7f),
                        )
                    }
                    inner()
                },
            )
        }
    }
}

internal fun snapSliderSettingValue(
    raw: Float,
    minV: Float,
    maxV: Float,
    step: Float?,
): Float {
    val safeMin = if (minV.isFinite()) minV else 0f
    val safeMax = if (maxV.isFinite() && maxV > safeMin) maxV else safeMin + 1f
    if (!raw.isFinite()) return safeMin
    val clamped = raw.coerceIn(safeMin, safeMax)
    val s = step?.takeIf { it.isFinite() && it > 0f } ?: return clamped
    val steps = round(((clamped - safeMin) / s).toDouble())
    val snapped = (safeMin.toDouble() + steps * s.toDouble()).toFloat()
    return if (snapped.isFinite()) snapped.coerceIn(safeMin, safeMax) else safeMin
}

internal fun formatSliderSettingValue(
    value: Float,
    step: Float?,
): String {
    if (!value.isFinite()) return "0"
    val s = step?.takeIf { it.isFinite() && it > 0f }
    val decimals =
        when {
            s == null -> 2
            s >= 1f && abs(s - round(s)) < 1e-4f -> 0
            s >= 0.1f && abs(s * 10f - round(s * 10f)) < 1e-3f -> 1
            s >= 0.01f && abs(s * 100f - round(s * 100f)) < 1e-3f -> 2
            else -> 3
        }
    if (decimals == 0) return round(value.toDouble()).toLong().toString()
    val factor =
        when (decimals) {
            1 -> 10.0
            2 -> 100.0
            else -> 1000.0
        }
    val rounded = round(value.toDouble() * factor) / factor
    if (!rounded.isFinite()) return "0"
    if (rounded % 1.0 == 0.0) return rounded.toLong().toString()
    return java.math.BigDecimal.valueOf(rounded).stripTrailingZeros().toPlainString()
}
