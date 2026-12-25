/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.settings

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.foundation.shape.CornerBasedShape
import app.vibra.ui.theme.VibraShapes
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.zIndex
import app.vibra.ui.components.EdgePosition
import app.vibra.ui.components.LocalVibraModalHost
import app.vibra.ui.components.LocalVibraSharedBlur
import app.vibra.ui.components.ProvideVibraBlurStack
import app.vibra.ui.components.VibraBlurRegion
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.VibraCollapsibleGlassPillButton
import app.vibra.ui.components.VibraDialogButton
import app.vibra.ui.components.VibraDialogHeader
import app.vibra.ui.components.VibraDialogSheet
import app.vibra.ui.components.VibraDialogTokens
import app.vibra.ui.components.VibraEdgeFade
import app.vibra.ui.components.VibraMarquee
import app.vibra.ui.components.VibraModalEntry
import app.vibra.ui.components.rememberQuantizedEdgeBlur
import app.vibra.ui.components.rememberScreenHazeSource
import app.vibra.ui.components.rememberVibraCollapsibleHeaderState
import app.vibra.ui.components.rememberVibraSharedBlurLayer
import app.vibra.ui.components.vibraCollapsibleHeaderPointerWatcher
import app.vibra.ui.components.vibraCollapsibleHeaderSpacer
import app.vibra.ui.components.vibraOutlinedTextFieldColors
import app.vibra.ui.components.vibraScrollEdgeFade
import app.vibra.ui.components.vibraSharedBlurSource
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.LiquidSpeed
import app.vibra.ui.theme.LocalVibraContentSurfaceTint
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraDisplay
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraSans
import app.vibra.ui.theme.VibraTheme
import app.vibra.ui.theme.resolveContentGlassColor
import app.vibra.ui.theme.resolveContentGlassStroke
import dev.chrisbanes.haze.hazeSource
import kotlin.math.roundToInt
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.R

/**
 * Shared Noir Moderno design tokens & components for all Vibra Settings screens,
 * aligned 1:1 to Figma Mobile `12a · Impostazioni` & `12b · Impostazioni · sottoschermate`
 * and `DESIGN.md §6–§9` (120 Hz, Hybrid 1B, Single-Pass Shared Blur, symmetric collapsing header).
 */
object VibraSettingsTokens {
    val CardShape: CornerBasedShape
        @Composable
        @ReadOnlyComposable
        get() = VibraShapes.Large
    val InnerButtonShape: CornerBasedShape = VibraShapes.concentricNative(VibraDimens.GlassRadius, 9.dp, min = 13.dp)
    val RowMinHeight = 56.dp
    val RowPaddingStart = 16.dp
    val RowPaddingEnd = 14.dp
    val RowPaddingVertical = 12.dp
    val RowGap = 12.dp
    val CardPaddingVertical = 4.dp
    val LeadingIconSize = 22.dp
    val ChevronSize = 18.dp
    val DividerIndentWithIcon = 52.dp
    val DividerIndentNoIcon = 16.dp
    val SectionTopSpacing = 18.dp
    val SectionBottomSpacing = 10.dp

    // DESIGN.md §9: Titolo 3 = 36 Bold with 0 tracking (negative tracking starts at 44 px).
    val HeroTitleStyle =
        TextStyle(
            fontFamily = VibraDisplay,
            fontWeight = FontWeight.Bold,
            fontSize = 36.sp,
            lineHeight = 44.sp,
            letterSpacing = 0.sp,
        )

    val SectionHeaderStyle =
        TextStyle(
            fontFamily = VibraSans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
            lineHeight = 18.sp,
        )

    val RowTitleStyle =
        TextStyle(
            fontFamily = VibraSans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp,
            lineHeight = 20.sp,
        )

    val RowSubtitleStyle =
        TextStyle(
            fontFamily = VibraSans,
            fontWeight = FontWeight.Medium,
            fontSize = 13.sp,
            lineHeight = 16.5.sp,
        )

    val RowValueStyle =
        TextStyle(
            fontFamily = VibraSans,
            fontWeight = FontWeight.Medium,
            fontSize = 14.sp,
            lineHeight = 18.sp,
        )

    val FooterNoteStyle =
        TextStyle(
            fontFamily = VibraSans,
            fontWeight = FontWeight.Medium,
            fontSize = 12.5.sp,
            lineHeight = 16.sp,
        )
}

private val SettingsCompactHeaderHeight = 70.dp
private val SettingsExpandedHeroHeight = 134.dp
private val SettingsHeroMorphDistance = SettingsExpandedHeroHeight - SettingsCompactHeaderHeight
private val SettingsNoHeroMorphDistance = 44.dp

/**
 * Full-bleed Noir Settings scaffold built for 120 Hz and unified with every other screen in Vibra:
 * - Symmetric two-state elastic collapsing header (`VibraCollapsibleHeaderState`): snaps cleanly
 *   between expanded Hero (`0f`) and compact TopBar (`1f`), never stops halfway, zero haptics on scroll.
 * - Single choreographed title morphing continuously on `graphicsLayer` (0 recompositions/frame)
 *   from 36 sp Bold left Hero into 16 sp optically centered TopBar, with tap-to-expand.
 * - Single [VibraBlurRegion.TopStrip] shared blur layer scoped exclusively to the TopBar.
 * - Proper bottom insets via [LocalPlayerAwareWindowInsets] so the last card clears the Dock.
 */
@Composable
fun VibraSettingsScaffold(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    showHeroTitle: Boolean = true,
    showTopAmbientGlow: Boolean = showHeroTitle,
    listState: LazyListState = rememberLazyListState(),
    trailingContent: (@Composable () -> Unit)? = null,
    bottomOverlay: (@Composable BoxScope.() -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    val colors = VibraTheme.colors
    val hazeState = rememberScreenHazeSource()
    val topBlur = rememberVibraSharedBlurLayer("SettingsTop", region = VibraBlurRegion.TopStrip(200.dp), minCaptureIntervalMs = 32L)
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottomInset =
        LocalPlayerAwareWindowInsets.current
            .only(WindowInsetsSides.Bottom)
            .asPaddingValues()
            .calculateBottomPadding()

    val morphDistance = if (showHeroTitle) SettingsHeroMorphDistance else SettingsNoHeroMorphDistance
    val spacerMorphDistance = if (showHeroTitle) SettingsHeroMorphDistance else 12.dp
    val headerState =
        rememberVibraCollapsibleHeaderState(
            listState = listState,
            morphDistance = morphDistance,
            enabled = true,
        )

    BoxWithConstraints(
        modifier =
            modifier
                .fillMaxSize()
                .background(colors.back)
                .vibraCollapsibleHeaderPointerWatcher(headerState),
    ) {
        val viewportWidth = maxWidth

        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .vibraSharedBlurSource(topBlur)
                    .hazeSource(hazeState, zIndex = 1f),
        ) {
            if (showTopAmbientGlow) {
                SettingsTopAmbientGlow(
                    statusTop = statusTop,
                    scrollProgress = { headerState.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            }

            LazyColumn(
                state = listState,
                modifier =
                    Modifier
                        .fillMaxSize()
                        .nestedScroll(headerState.nestedScrollConnection),
                contentPadding =
                    PaddingValues(
                        start = VibraDimens.Gutter,
                        end = VibraDimens.Gutter,
                        top = statusTop,
                        bottom = bottomInset + 28.dp,
                    ),
            ) {
                item(key = "settings_header_spacer", contentType = "settings_header_spacer") {
                    Spacer(
                        Modifier
                            .fillMaxWidth()
                            .vibraCollapsibleHeaderSpacer(
                                state = headerState,
                                compactHeight = SettingsCompactHeaderHeight,
                                morphDistance = spacerMorphDistance,
                            ),
                    )
                }
                content()
            }
        }

        CompositionLocalProvider(LocalVibraSharedBlur provides topBlur) {
            MorphingSettingsHeader(
                viewportWidth = viewportWidth,
                statusTop = statusTop,
                title = title,
                showHeroTitle = showHeroTitle,
                scrollProgress = { headerState.progress.coerceIn(0f, 1f) },
                onBack = onBack,
                onExpandToHero = { headerState.expandToHero() },
                trailingContent = trailingContent,
                modifier =
                    Modifier
                        .align(Alignment.TopCenter)
                        .zIndex(2f),
            )
        }

        bottomOverlay?.invoke(this)
    }
}

/**
 * Scrollable Column variant of [VibraSettingsScaffold] using the exact same symmetric
 * [VibraCollapsibleHeaderState] elastic morphing header for non-virtualized Settings screens.
 */
@Composable
fun VibraSettingsScrollScaffold(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    showHeroTitle: Boolean = true,
    showTopAmbientGlow: Boolean = showHeroTitle,
    horizontalPadding: Dp = VibraDimens.Gutter,
    trailingContent: (@Composable () -> Unit)? = null,
    bottomOverlay: (@Composable BoxScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = VibraTheme.colors
    val hazeState = rememberScreenHazeSource()
    val topBlur = rememberVibraSharedBlurLayer("SettingsScrollTop", region = VibraBlurRegion.TopStrip(200.dp), minCaptureIntervalMs = 32L)
    val scrollState = rememberScrollState()
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottomInset =
        LocalPlayerAwareWindowInsets.current
            .only(WindowInsetsSides.Bottom)
            .asPaddingValues()
            .calculateBottomPadding()

    val morphDistance = if (showHeroTitle) SettingsHeroMorphDistance else SettingsNoHeroMorphDistance
    val spacerMorphDistance = if (showHeroTitle) SettingsHeroMorphDistance else 12.dp
    val headerState =
        rememberVibraCollapsibleHeaderState(
            scrollState = scrollState,
            morphDistance = morphDistance,
            enabled = true,
        )

    BoxWithConstraints(
        modifier =
            modifier
                .fillMaxSize()
                .background(colors.back)
                .vibraCollapsibleHeaderPointerWatcher(headerState),
    ) {
        val viewportWidth = maxWidth

        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .vibraSharedBlurSource(topBlur)
                    .hazeSource(hazeState, zIndex = 1f),
        ) {
            if (showTopAmbientGlow) {
                SettingsTopAmbientGlow(
                    statusTop = statusTop,
                    scrollProgress = { headerState.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            }

            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .nestedScroll(headerState.nestedScrollConnection)
                        .verticalScroll(scrollState)
                        .padding(
                            start = horizontalPadding,
                            end = horizontalPadding,
                            top = statusTop,
                            bottom = bottomInset + 28.dp,
                        ),
            ) {
                Spacer(
                    Modifier
                        .fillMaxWidth()
                        .vibraCollapsibleHeaderSpacer(
                            state = headerState,
                            compactHeight = SettingsCompactHeaderHeight,
                            morphDistance = spacerMorphDistance,
                        ),
                )
                content()
            }
        }

        CompositionLocalProvider(LocalVibraSharedBlur provides topBlur) {
            MorphingSettingsHeader(
                viewportWidth = viewportWidth,
                statusTop = statusTop,
                title = title,
                showHeroTitle = showHeroTitle,
                scrollProgress = { headerState.progress.coerceIn(0f, 1f) },
                onBack = onBack,
                onExpandToHero = { headerState.expandToHero() },
                trailingContent = trailingContent,
                modifier =
                    Modifier
                        .align(Alignment.TopCenter)
                        .zIndex(2f),
            )
        }

        bottomOverlay?.invoke(this)
    }
}

/**
 * Sober monochromatic Noir top ambient glow behind the Settings hero and TopBar.
 * Cached in [drawWithCache] (0 per-frame allocations) and faded softly on `graphicsLayer`
 * as the header collapses.
 */
@Composable
private fun SettingsTopAmbientGlow(
    statusTop: Dp,
    scrollProgress: () -> Float,
    modifier: Modifier = Modifier,
) {
    val glowColor = VibraTheme.colors.accent
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(statusTop + 260.dp)
                .clearAndSetSemantics {}
                .graphicsLayer {
                    val p = scrollProgress().coerceIn(0f, 1f)
                    alpha = 1f - p * 0.55f
                    translationY = -p * 24.dp.toPx()
                }.drawWithCache {
                    val radius = size.width * 0.82f
                    val center = Offset(size.width * 0.5f, statusTop.toPx() - size.width * 0.14f)
                    val brush =
                        if (radius > 0f) {
                            Brush.radialGradient(
                                0.00f to glowColor.copy(alpha = 0.11f),
                                0.38f to glowColor.copy(alpha = 0.055f),
                                0.72f to glowColor.copy(alpha = 0.018f),
                                1.00f to Color.Transparent,
                                center = center,
                                radius = radius,
                            )
                        } else {
                            null
                        }
                    onDrawBehind {
                        if (brush != null) {
                            drawCircle(
                                brush = brush,
                                radius = radius,
                                center = center,
                            )
                        }
                    }
                },
    )
}

/**
 * Unified 3-slot morphing Settings header matching Home, Library, Profile, and Detail scaffolds
 * (DESIGN.md §6):
 * - Left: `< Back` glass pill compacting smoothly into a 48 dp `[<]` circle.
 * - Center: when [showHeroTitle] is true, the single 36 sp Bold title glides and scales on
 *   `graphicsLayer` directly into the optically centered 16 sp TopBar title (zero cross-fade,
 *   zero recompositions/frame). When [showHeroTitle] is false (e.g. About wave hero), the compact
 *   centered TopBar title reveals smoothly on scroll. Tapping the compact title expands back to top.
 * - Right: optional contextual glass action measured dynamically so the center slot never collides.
 */
@Composable
private fun MorphingSettingsHeader(
    viewportWidth: Dp,
    statusTop: Dp,
    title: String,
    showHeroTitle: Boolean,
    scrollProgress: () -> Float,
    onBack: () -> Unit,
    onExpandToHero: () -> Unit,
    trailingContent: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val gutterPx = with(density) { VibraDimens.Gutter.toPx() }
    val viewportWidthPx = with(density) { viewportWidth.toPx() }
    val statusTopPx = with(density) { statusTop.toPx() }

    val railTopPx = statusTopPx + with(density) { 10.dp.toPx() }
    val railCenterY = railTopPx + with(density) { (VibraDimens.TopBarButtonHeight * 0.5f).toPx() }
    val compactBtnPx = with(density) { VibraDimens.TopBarButtonHeight.toPx() }
    val minSlotGapPx = with(density) { 12.dp.toPx() }

    var titleWidthPx by remember { mutableIntStateOf(0) }
    var titleHeightPx by remember { mutableIntStateOf(0) }
    var trailingWidthPx by remember { mutableIntStateOf(0) }
    var trailingHeightPx by remember { mutableIntStateOf(0) }

    val leftBoundX = gutterPx + compactBtnPx + minSlotGapPx
    val rightOccupied = if (trailingContent != null) maxOf(trailingWidthPx.toFloat(), compactBtnPx) + minSlotGapPx else 0f
    val rightBoundX = viewportWidthPx - gutterPx - rightOccupied
    val availableCenterW = (rightBoundX - leftBoundX).coerceAtLeast(64f)

    val topBarInteractive by remember { derivedStateOf { scrollProgress() > 0.5f } }

    Box(modifier = modifier.fillMaxWidth()) {
        val topEdgeBlur = rememberQuantizedEdgeBlur(scrollProgress)
        VibraEdgeFade(
            edge = EdgePosition.Top,
            height = statusTop + VibraBlurTokens.TopEdgeFadeReach,
            visibilityAlpha = scrollProgress,
        )

        // Slot 1 (Left): `< Back` glass pill -> 48 dp `[<]` circle
        Box(
            modifier =
                Modifier.offset {
                    IntOffset(gutterPx.roundToInt(), railTopPx.roundToInt())
                },
        ) {
            ProvideVibraBlurStack(addedBlur = topEdgeBlur) {
                VibraCollapsibleGlassPillButton(
                    text = stringResource(R.string.vibra_back),
                    icon = VibraIcons.Back,
                    onClick = onBack,
                    collapseProgress = scrollProgress,
                    expandedHeight = VibraDimens.TopBarButtonHeight,
                    compactSize = VibraDimens.TopBarButtonHeight,
                    iconSize = 18.dp,
                    useRealBlur = true,
                )
            }
        }

        // Slot 3 (Right, optional): contextual glass control aligned to the 48 dp TopBar rail
        if (trailingContent != null) {
            Box(
                modifier =
                    Modifier
                        .onSizeChanged {
                            trailingWidthPx = it.width
                            trailingHeightPx = it.height
                        }.offset {
                            val x = (viewportWidthPx - gutterPx - trailingWidthPx).roundToInt()
                            val y =
                                if (trailingHeightPx > 0) {
                                    (railCenterY - trailingHeightPx * 0.5f).roundToInt()
                                } else {
                                    railTopPx.roundToInt()
                                }
                            IntOffset(x, y)
                        },
            ) {
                ProvideVibraBlurStack(addedBlur = topEdgeBlur) {
                    trailingContent()
                }
            }
        }

        // Slot 2 (Center / Morphing Title)
        if (title.isNotEmpty()) {
            if (showHeroTitle) {
                val targetScale = 16f / 36f
                val maxUnscaledTitleW =
                    minOf(
                        (viewportWidth - VibraDimens.Gutter * 2).coerceAtLeast(160.dp),
                        with(density) { (availableCenterW / targetScale).toDp() }.coerceAtLeast(120.dp),
                    )
                val scaledTitleW = (titleWidthPx * targetScale).coerceAtMost(availableCenterW)
                val maxTitleX = (rightBoundX - scaledTitleW).coerceAtLeast(leftBoundX)
                val titleEndX = ((viewportWidthPx - scaledTitleW) * 0.5f).coerceIn(leftBoundX, maxTitleX)
                val titleStartY = statusTopPx + with(density) { 72.dp.toPx() }
                val titleEndY = railCenterY - titleHeightPx * 0.5f

                Box(
                    modifier =
                        Modifier
                            .widthIn(max = maxUnscaledTitleW)
                            .onSizeChanged {
                                titleWidthPx = it.width
                                titleHeightPx = it.height
                            }.graphicsLayer {
                                val t = scrollProgress()
                                transformOrigin = TransformOrigin(0f, 0.5f)
                                translationX = gutterPx + (titleEndX - gutterPx) * t
                                translationY = titleStartY + (titleEndY - titleStartY) * t
                                val s = 1f + (targetScale - 1f) * t
                                scaleX = s
                                scaleY = s
                            }.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                enabled = topBarInteractive,
                                onClick = onExpandToHero,
                            ),
                ) {
                    VibraMarquee(
                        text = title,
                        style = VibraSettingsTokens.HeroTitleStyle,
                        color = VibraNoir.Accent,
                        paused = { scrollProgress() in 0.05f..0.95f },
                        modifier = Modifier.semantics { heading() },
                    )
                }
            } else {
                val maxCompactTitleW = with(density) { availableCenterW.toDp() }.coerceAtLeast(96.dp)
                val compactW = titleWidthPx.toFloat().coerceAtMost(availableCenterW)
                val maxTitleX = (rightBoundX - compactW).coerceAtLeast(leftBoundX)
                val titleCenterX = ((viewportWidthPx - compactW) * 0.5f).coerceIn(leftBoundX, maxTitleX)
                val titleCenterY = railCenterY - titleHeightPx * 0.5f

                Box(
                    modifier =
                        Modifier
                            .widthIn(max = maxCompactTitleW)
                            .onSizeChanged {
                                titleWidthPx = it.width
                                titleHeightPx = it.height
                            }.graphicsLayer {
                                val t = scrollProgress()
                                alpha = t
                                translationX = titleCenterX
                                translationY = titleCenterY + (1f - t) * 6.dp.toPx()
                            }.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                enabled = topBarInteractive,
                                onClick = onExpandToHero,
                            ),
                ) {
                    VibraMarquee(
                        text = title,
                        style =
                            TextStyle(
                                fontFamily = VibraSans,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 16.sp,
                                lineHeight = 20.sp,
                            ),
                        color = VibraNoir.Accent,
                        paused = { scrollProgress() < 0.05f },
                        modifier = Modifier.semantics { heading() },
                    )
                }
            }
        }
    }
}

@Composable
fun VibraSettingsSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    topPadding: Dp = VibraSettingsTokens.SectionTopSpacing,
) {
    Text(
        text = title,
        style = VibraSettingsTokens.SectionHeaderStyle,
        color = VibraTheme.colors.muted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier =
            modifier
                .fillMaxWidth()
                .padding(top = topPadding, bottom = VibraSettingsTokens.SectionBottomSpacing)
                .semantics { heading() },
    )
}

class VibraSettingsCardScope internal constructor() {
    internal val rows = mutableListOf<@Composable () -> Unit>()

    fun row(
        visible: Boolean = true,
        content: @Composable () -> Unit,
    ) {
        if (visible) rows += content
    }
}

/**
 * Grouped Noir glass card matching Figma `r = 22 dp`, `#171717` 60% surface,
 * `1 dp #FFFFFF 10%` stroke, and `0.5 dp #FFFFFF 8%` hairline dividers.
 * Uses hardware [RoundedCornerShape] (Hybrid 1B) with zero per-card live blur.
 */
@Composable
fun VibraSettingsCard(
    modifier: Modifier = Modifier,
    hasLeadingIcons: Boolean = false,
    content: VibraSettingsCardScope.() -> Unit,
) {
    val scope = VibraSettingsCardScope().apply(content)
    if (scope.rows.isEmpty()) return
    val colors = VibraTheme.colors
    val screenTint = LocalVibraContentSurfaceTint.current
    val cardBackground = resolveContentGlassColor(colors.contentGlassFallback, screenTint)
    val cardStroke = resolveContentGlassStroke(colors.surfaceStroke, screenTint)
    val dividerIndent =
        if (hasLeadingIcons) {
            VibraSettingsTokens.DividerIndentWithIcon
        } else {
            VibraSettingsTokens.DividerIndentNoIcon
        }

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(VibraSettingsTokens.CardShape)
                .background(cardBackground, VibraSettingsTokens.CardShape)
                .then(
                    if (cardStroke.alpha > 0f) {
                        Modifier.border(1.dp, cardStroke, VibraSettingsTokens.CardShape)
                    } else {
                        Modifier
                    },
                ).padding(vertical = VibraSettingsTokens.CardPaddingVertical),
    ) {
        scope.rows.forEachIndexed { index, rowContent ->
            rowContent()
            if (index < scope.rows.lastIndex) {
                HorizontalDivider(
                    modifier = Modifier.padding(start = dividerIndent),
                    thickness = 0.5.dp,
                    color = colors.hairlineDivider,
                )
            }
        }
    }
}

@Composable
fun VibraSettingsRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    subtitleMaxLines: Int = 3,
    value: String? = null,
    @DrawableRes iconRes: Int? = null,
    titleColor: Color = VibraTheme.colors.accent,
    showChevron: Boolean = true,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = VibraTheme.colors
    val haptics = rememberVibraHaptics()
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressedBg by animateColorAsState(
        targetValue = if (isPressed && onClick != null && enabled) colors.tappedSurface else Color.Transparent,
        animationSpec = Liquid.effects(LiquidSpeed.Fast),
        label = "settingsRowBg",
    )

    val clickModifier =
        if (onClick != null) {
            Modifier.clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    haptics.press()
                    onClick()
                },
            )
        } else {
            Modifier
        }

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = VibraSettingsTokens.RowMinHeight)
                .background(pressedBg)
                .then(clickModifier)
                .alpha(if (enabled) 1f else 0.45f)
                .padding(
                    start = VibraSettingsTokens.RowPaddingStart,
                    end = VibraSettingsTokens.RowPaddingEnd,
                    top = VibraSettingsTokens.RowPaddingVertical,
                    bottom = VibraSettingsTokens.RowPaddingVertical,
                ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(VibraSettingsTokens.RowGap),
    ) {
        if (iconRes != null) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = colors.accent.copy(alpha = 0.90f),
                modifier = Modifier.size(VibraSettingsTokens.LeadingIconSize),
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = VibraSettingsTokens.RowTitleStyle,
                color = titleColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = VibraSettingsTokens.RowSubtitleStyle,
                    color = colors.accent.copy(alpha = 0.55f),
                    maxLines = subtitleMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (trailing != null) {
            trailing()
        } else {
            if (!value.isNullOrBlank()) {
                Text(
                    text = value,
                    style = VibraSettingsTokens.RowValueStyle,
                    color = colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (showChevron && onClick != null) {
                Icon(
                    painter = painterResource(VibraIcons.ChevronRight),
                    contentDescription = null,
                    tint = colors.secondary,
                    modifier = Modifier.size(VibraSettingsTokens.ChevronSize),
                )
            }
        }
    }
}

@Composable
fun VibraSettingsSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    @DrawableRes iconRes: Int? = null,
    enabled: Boolean = true,
) {
    val haptics = rememberVibraHaptics()
    val rowInteractionSource = remember { MutableInteractionSource() }
    val rowPressed by rowInteractionSource.collectIsPressedAsState()
    val toggleAction = {
        val next = !checked
        haptics.toggle(next)
        onCheckedChange(next)
    }

    VibraSettingsRow(
        title = title,
        subtitle = subtitle,
        iconRes = iconRes,
        showChevron = false,
        enabled = enabled,
        interactionSource = rowInteractionSource,
        onClick = toggleAction,
        modifier = modifier,
        trailing = {
            VibraSettingsSwitch(
                checked = checked,
                onCheckedChange = { next ->
                    haptics.toggle(next)
                    onCheckedChange(next)
                },
                enabled = enabled,
                externalPressed = rowPressed,
            )
        },
    )
}

@Composable
fun VibraSettingsRadioRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    val haptics = rememberVibraHaptics()
    VibraSettingsRow(
        title = title,
        subtitle = subtitle,
        showChevron = false,
        enabled = enabled,
        onClick = {
            if (!selected) haptics.toggle(true) else haptics.press()
            onClick()
        },
        modifier = modifier,
        trailing = {
            VibraSettingsRadio(selected = selected)
        },
    )
}

@Composable
fun VibraSettingsDestructiveRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    @DrawableRes iconRes: Int? = null,
    enabled: Boolean = true,
) {
    VibraSettingsRow(
        title = title,
        subtitle = subtitle,
        iconRes = iconRes,
        titleColor = VibraTheme.colors.danger,
        showChevron = false,
        enabled = enabled,
        onClick = onClick,
        modifier = modifier,
    )
}

/**
 * Horizontal segmented selector for compact 2–4 option presets inside a [VibraSettingsCard].
 * Draws the sliding active pill strictly in `drawWithCache` (0 recompositions/frame at 120 Hz),
 * uses only [VibraShapes] tokens (Hybrid 1B), and fires [rememberVibraHaptics().tick] on selection.
 */
@Composable
fun <T> VibraSettingsSegmentedRow(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    enabled: Boolean = true,
) {
    if (options.isEmpty()) return
    val colors = VibraTheme.colors
    val haptics = rememberVibraHaptics()
    val selectedIndex = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    val trackShape = VibraSettingsTokens.InnerButtonShape
    val indicatorProgressState =
        animateFloatAsState(
            targetValue = selectedIndex.toFloat(),
            animationSpec = Liquid.spatial(LiquidSpeed.Fast),
            label = "settingsSegmentedIndicator",
        )

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(
                    start = VibraSettingsTokens.RowPaddingStart,
                    end = VibraSettingsTokens.RowPaddingEnd,
                    top = 4.dp,
                    bottom = VibraSettingsTokens.RowPaddingVertical,
                )
                .alpha(if (enabled) 1f else 0.45f),
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .clip(trackShape)
                    .background(colors.nestedSurface, trackShape)
                    .then(
                        if (colors.surfaceStroke.alpha > 0f) {
                            Modifier.border(0.75.dp, colors.surfaceStroke, trackShape)
                        } else {
                            Modifier
                        },
                    )
                    .drawWithCache {
                        val inset = 3.dp.toPx()
                        val count = options.size.coerceAtLeast(1)
                        val innerWidth = (size.width - inset * 2f).coerceAtLeast(0f)
                        val slotWidth = innerWidth / count
                        val pillHeight = (size.height - inset * 2f).coerceAtLeast(0f)
                        val pillRadius = (10.dp.toPx()).coerceAtMost(pillHeight / 2f)
                        val pillColor = colors.accent
                        onDrawBehind {
                            val clamped = indicatorProgressState.value.coerceIn(0f, (count - 1).toFloat())
                            val left = inset + clamped * slotWidth
                            drawRoundRect(
                                color = pillColor,
                                topLeft = Offset(left, inset),
                                size = Size(slotWidth, pillHeight),
                                cornerRadius = CornerRadius(pillRadius, pillRadius),
                            )
                        }
                    },
        ) {
            Row(
                modifier = Modifier.fillMaxSize().padding(3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                options.forEach { (value, label) ->
                    val isSelected = value == selected
                    val textColor by animateColorAsState(
                        targetValue = if (isSelected) colors.onAccent else colors.secondary,
                        animationSpec = Liquid.effects(LiquidSpeed.Fast),
                        label = "settingsSegmentLabelColor",
                    )
                    val interaction = remember { MutableInteractionSource() }
                    Box(
                        modifier =
                            Modifier
                                .weight(1f)
                                .fillMaxSize()
                                .clickable(
                                    enabled = enabled,
                                    role = Role.RadioButton,
                                    interactionSource = interaction,
                                    indication = null,
                                    onClick = {
                                        if (!isSelected) {
                                            haptics.tick()
                                            onSelect(value)
                                        }
                                    },
                                ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            style =
                                VibraSettingsTokens.RowValueStyle.copy(
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                            color = textColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        if (!description.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = description,
                style = VibraSettingsTokens.RowSubtitleStyle,
                color = colors.secondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 2.dp),
            )
        }
    }
}

/**
 * Material 3 Expressive + Vibra Noir Glass pill switch (52×32 dp, r=16 dp):
 * - Track: unified Vibra glass (`surface` / `tappedSurface` + `1 dp` `surfaceStroke` per DESIGN.md §7)
 *   when OFF, luminous white (`accent` 90%) when ON — no specular gradient.
 * - Thumb: Material 3 Expressive morphing circle (`16 dp` OFF -> `24 dp` ON) that stretches
 *   horizontally into a tactile pill on press and reveals a crisp rounded checkmark when ON.
 * - 100% GPU `drawWithCache` + cached [Path] & [Stroke] with spring-driven progress
 *   (zero per-frame allocations, zero recompositions during animation).
 */
@Composable
fun VibraSettingsSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    externalPressed: Boolean = false,
) {
    val colors = VibraTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val selfPressed by interactionSource.collectIsPressedAsState()
    val isPressed = enabled && (selfPressed || externalPressed)

    val progressState =
        animateFloatAsState(
            targetValue = if (checked) 1f else 0f,
            animationSpec = Liquid.spatial(LiquidSpeed.Fast),
            label = "settingsSwitchProgress",
        )
    val pressState =
        animateFloatAsState(
            targetValue = if (isPressed) 1f else 0f,
            animationSpec = Liquid.spatial(LiquidSpeed.Fast),
            label = "settingsSwitchPress",
        )
    val checkPath = remember { Path() }

    Box(
        modifier =
            modifier
                .size(width = 52.dp, height = 32.dp)
                .clickable(
                    enabled = enabled,
                    role = Role.Switch,
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = { onCheckedChange(!checked) },
                ).drawWithCache {
                    val radius = size.height / 2f
                    val rimStrokePx = 1.dp.toPx()
                    val trackInset = 4.dp.toPx()
                    val offTrackColor = colors.surface
                    val offPressedTrackColor = colors.tappedSurface
                    val onTrackColor = colors.accent.copy(alpha = 0.90f)
                    val offThumbColor = colors.muted
                    val onThumbColor = colors.onAccent
                    val offStrokeColor = colors.surfaceStroke
                    val checkStroke =
                        Stroke(
                            width = 1.9.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        )
                    val rimStroke = Stroke(width = rimStrokePx)

                    onDrawBehind {
                        val p = progressState.value.coerceIn(0f, 1f)
                        val pressP = pressState.value.coerceIn(0f, 1f)

                        // 1. Unified Vibra glass track fill (no gradient)
                        val currentOffTrack = lerpColor(offTrackColor, offPressedTrackColor, pressP)
                        val trackColor = lerpColor(currentOffTrack, onTrackColor, p)
                        drawRoundRect(
                            color = trackColor,
                            size = size,
                            cornerRadius = CornerRadius(radius, radius),
                        )

                        // 2. Unified 1 dp Vibra glass border (surfaceStroke when OFF, fades out when ON)
                        if (p < 0.999f) {
                            drawRoundRect(
                                color = offStrokeColor.copy(alpha = offStrokeColor.alpha * (1f - p)),
                                topLeft = Offset(rimStrokePx / 2f, rimStrokePx / 2f),
                                size = Size(size.width - rimStrokePx, size.height - rimStrokePx),
                                cornerRadius = CornerRadius(radius - rimStrokePx / 2f, radius - rimStrokePx / 2f),
                                style = rimStroke,
                            )
                        }

                        // 3. Material 3 Expressive morphing thumb (16 dp OFF -> 24 dp ON + press stretch)
                        val baseDiameter = lerpFloat(16.dp.toPx(), 24.dp.toPx(), p)
                        val thumbHeight = (baseDiameter + 1.5.dp.toPx() * pressP).coerceAtMost(size.height - trackInset * 2f)
                        val thumbWidth = (thumbHeight + 4.dp.toPx() * pressP).coerceAtMost(size.width * 0.56f)
                        val minCx = trackInset + (24.dp.toPx() * 0.5f)
                        val maxCx = size.width - trackInset - (24.dp.toPx() * 0.5f)
                        val rawCx = lerpFloat(minCx, maxCx, p)
                        val halfW = thumbWidth / 2f
                        val thumbCx = rawCx.coerceIn(trackInset + halfW, size.width - trackInset - halfW)
                        val thumbCy = size.height / 2f
                        val thumbTopLeft = Offset(thumbCx - halfW, thumbCy - thumbHeight / 2f)
                        val thumbCorner = CornerRadius(thumbHeight / 2f, thumbHeight / 2f)

                        val thumbColor = lerpColor(offThumbColor, onThumbColor, p)
                        drawRoundRect(
                            color = thumbColor,
                            topLeft = thumbTopLeft,
                            size = Size(thumbWidth, thumbHeight),
                            cornerRadius = thumbCorner,
                        )

                        // 4. Expressive checkmark inside ON thumb
                        val checkP = ((p - 0.35f) / 0.65f).coerceIn(0f, 1f)
                        if (checkP > 0.01f) {
                            val checkScale = 0.72f + 0.28f * checkP
                            val unit = 4.6.dp.toPx() * checkScale
                            checkPath.reset()
                            checkPath.moveTo(thumbCx - unit * 0.85f, thumbCy + unit * 0.04f)
                            checkPath.lineTo(thumbCx - unit * 0.20f, thumbCy + unit * 0.68f)
                            checkPath.lineTo(thumbCx + unit * 0.92f, thumbCy - unit * 0.58f)
                            drawPath(
                                path = checkPath,
                                color = colors.accent.copy(alpha = checkP),
                                style = checkStroke,
                            )
                        }
                    }
                },
    )
}

/**
 * Figma-exact radio indicator (22×22 dp):
 * - ON: solid `#FFFFFF` circle + 8 dp `#14141A` inner dot
 * - OFF: 1.5 dp `#FFFFFF 45%` stroke ring
 */
@Composable
fun VibraSettingsRadio(
    selected: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = VibraTheme.colors
    val progress by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = Liquid.spatial(LiquidSpeed.Fast),
        label = "settingsRadioProgress",
    )

    Canvas(modifier = modifier.size(22.dp)) {
        val p = progress.coerceIn(0f, 1f)
        val strokePx = 1.5.dp.toPx()
        val outerR = size.minDimension / 2f
        val center = Offset(size.width / 2f, size.height / 2f)

        if (p < 0.99f) {
            drawCircle(
                color = colors.accent.copy(alpha = 0.45f * (1f - p)),
                radius = outerR - strokePx / 2f,
                center = center,
                style = Stroke(width = strokePx),
            )
        }
        if (p > 0.01f) {
            drawCircle(
                color = colors.accent.copy(alpha = p),
                radius = outerR * (0.85f + 0.15f * p),
                center = center,
            )
            drawCircle(
                color = colors.onAccent.copy(alpha = p),
                radius = 4.dp.toPx() * p,
                center = center,
            )
        }
    }
}

/**
 * Figma-exact segmented slider row (`02 · Playback` Duration):
 * - Header row: label (16 sp SemiBold) + current value (14 sp Medium 60%)
 * - Split 14 dp track (`r = [7,3,3,7]` active `#FFFFFF 90%`, `[3,7,7,3]` inactive `#FFFFFF 12%`)
 *   separated around a vertical 4×28 dp white handle (`r = 2 dp`)
 * - Reuses cached [Path] instances (zero per-frame Path allocations).
 * - Min / max labels (`11 sp Medium #FFFFFF 45%`) + haptic ticks on integer steps.
 */
@Composable
fun VibraSettingsSliderRow(
    title: String,
    valueLabel: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    minLabel: String,
    maxLabel: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    snapToInt: Boolean = true,
) {
    val colors = VibraTheme.colors
    val haptics = rememberVibraHaptics()
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.001f)
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    var lastTickValue by remember { mutableIntStateOf(value.roundToInt()) }
    val leftPath = remember { Path() }
    val rightPath = remember { Path() }

    fun emitFromFraction(rawFrac: Float) {
        val clamped = rawFrac.coerceIn(0f, 1f)
        val raw = valueRange.start + clamped * span
        val next = if (snapToInt) raw.roundToInt().toFloat() else raw
        val rounded = next.roundToInt()
        if (rounded != lastTickValue) {
            lastTickValue = rounded
            haptics.tick()
        }
        onValueChange(next.coerceIn(valueRange.start, valueRange.endInclusive))
    }

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .alpha(if (enabled) 1f else 0.42f)
                .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title,
                style = VibraSettingsTokens.RowTitleStyle,
                color = colors.accent,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = valueLabel,
                style = VibraSettingsTokens.RowValueStyle,
                color = colors.muted,
            )
        }

        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(28.dp)
                    .pointerInput(enabled, valueRange) {
                        if (!enabled) return@pointerInput
                        detectTapGestures { offset ->
                            emitFromFraction(offset.x / size.width.toFloat().coerceAtLeast(1f))
                        }
                    }.pointerInput(enabled, valueRange) {
                        if (!enabled) return@pointerInput
                        detectHorizontalDragGestures { change, _ ->
                            change.consume()
                            emitFromFraction(change.position.x / size.width.toFloat().coerceAtLeast(1f))
                        }
                    },
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val trackH = 14.dp.toPx()
                val trackTop = (size.height - trackH) / 2f
                val handleW = 4.dp.toPx()
                val handleGap = 5.dp.toPx()
                val outerR = 7.dp.toPx()
                val innerR = 3.dp.toPx()

                val handleCx =
                    (handleW / 2f) + fraction * (size.width - handleW).coerceAtLeast(0f)

                val activeEnd = (handleCx - handleW / 2f - handleGap).coerceAtLeast(0f)
                if (activeEnd > 2f) {
                    leftPath.reset()
                    leftPath.addRoundRect(
                        RoundRect(
                            left = 0f,
                            top = trackTop,
                            right = activeEnd,
                            bottom = trackTop + trackH,
                            topLeftCornerRadius = CornerRadius(outerR, outerR),
                            bottomLeftCornerRadius = CornerRadius(outerR, outerR),
                            topRightCornerRadius = CornerRadius(innerR, innerR),
                            bottomRightCornerRadius = CornerRadius(innerR, innerR),
                        ),
                    )
                    drawPath(leftPath, color = colors.accent.copy(alpha = 0.90f))
                }

                val inactiveStart = (handleCx + handleW / 2f + handleGap).coerceAtMost(size.width)
                if (size.width - inactiveStart > 2f) {
                    rightPath.reset()
                    rightPath.addRoundRect(
                        RoundRect(
                            left = inactiveStart,
                            top = trackTop,
                            right = size.width,
                            bottom = trackTop + trackH,
                            topLeftCornerRadius = CornerRadius(innerR, innerR),
                            bottomLeftCornerRadius = CornerRadius(innerR, innerR),
                            topRightCornerRadius = CornerRadius(outerR, outerR),
                            bottomRightCornerRadius = CornerRadius(outerR, outerR),
                        ),
                    )
                    drawPath(rightPath, color = colors.accent.copy(alpha = 0.12f))
                }

                drawRoundRect(
                    color = colors.accent,
                    topLeft = Offset(handleCx - handleW / 2f, 0f),
                    size = Size(handleW, size.height),
                    cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = minLabel,
                style =
                    TextStyle(
                        fontFamily = VibraSans,
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                    ),
                color = colors.accent.copy(alpha = 0.45f),
            )
            Text(
                text = maxLabel,
                style =
                    TextStyle(
                        fontFamily = VibraSans,
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                    ),
                color = colors.accent.copy(alpha = 0.45f),
            )
        }
    }
}

@Composable
fun VibraSettingsFooterNote(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        style = VibraSettingsTokens.FooterNoteStyle,
        color = VibraTheme.colors.accent.copy(alpha = 0.45f),
        modifier =
            modifier
                .fillMaxWidth()
                .padding(top = 10.dp),
    )
}

/**
 * Compact Noir info/error banner card matching Vibra Settings geometry.
 */
@Composable
fun VibraSettingsInfoBanner(
    text: String,
    modifier: Modifier = Modifier,
    title: String? = null,
    isError: Boolean = false,
    @DrawableRes iconRes: Int? = if (isError) VibraIcons.DangerTriangle else VibraIcons.InfoCircle,
) {
    val colors = VibraTheme.colors
    val screenTint = LocalVibraContentSurfaceTint.current
    val bg =
        if (isError) {
            colors.dangerContainer
        } else {
            resolveContentGlassColor(colors.contentGlassFallback, screenTint)
        }
    val stroke =
        if (isError) {
            colors.danger.copy(alpha = 0.35f)
        } else {
            resolveContentGlassStroke(colors.surfaceStroke, screenTint)
        }
    val tint = if (isError) colors.danger else colors.muted

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(VibraSettingsTokens.CardShape)
                .background(bg, VibraSettingsTokens.CardShape)
                .then(
                    if (stroke.alpha > 0f) {
                        Modifier.border(1.dp, stroke, VibraSettingsTokens.CardShape)
                    } else {
                        Modifier
                    },
                ).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (iconRes != null) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = tint,
                modifier = Modifier.padding(top = 1.dp).size(18.dp),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (!title.isNullOrBlank()) {
                Text(
                    text = title,
                    style = VibraSettingsTokens.RowTitleStyle,
                    color = if (isError) colors.danger else colors.accent,
                )
            }
            Text(
                text = text,
                style = VibraSettingsTokens.RowSubtitleStyle,
                color = if (isError) colors.danger.copy(alpha = 0.90f) else colors.accent.copy(alpha = 0.72f),
            )
        }
    }
}

/**
 * Full-width or inline Noir settings action button (primary white, subtle glass, or destructive).
 */
@Composable
fun VibraSettingsActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes iconRes: Int? = null,
    primary: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = VibraTheme.colors
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.98f else 1f,
        animationSpec = Liquid.spatial(LiquidSpeed.Fast),
        label = "settingsActionBtnScale",
    )

    val bgColor =
        when {
            primary -> colors.accent
            destructive -> colors.dangerContainer
            pressed -> colors.tappedSurface
            else -> colors.accent.copy(alpha = 0.08f)
        }
    val strokeColor =
        when {
            primary -> Color.Transparent
            destructive -> colors.danger.copy(alpha = 0.35f)
            else -> colors.surfaceStroke
        }
    val contentColor =
        when {
            primary -> colors.onAccent
            destructive -> colors.danger
            else -> colors.accent
        }

    Row(
        modifier =
            modifier
                .height(48.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }.clip(VibraSettingsTokens.InnerButtonShape)
                .background(bgColor, VibraSettingsTokens.InnerButtonShape)
                .then(
                    if (strokeColor != Color.Transparent) {
                        Modifier.border(1.dp, strokeColor, VibraSettingsTokens.InnerButtonShape)
                    } else {
                        Modifier
                    },
                ).alpha(if (enabled) 1f else 0.45f)
                .clickable(
                    enabled = enabled,
                    role = Role.Button,
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = {
                        haptics.press()
                        onClick()
                    },
                ).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (iconRes != null) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(18.dp),
            )
        }
        Text(
            text = text,
            style =
                TextStyle(
                    fontFamily = VibraSans,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    lineHeight = 19.sp,
                ),
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Reactive in-window Noir modal sheet hosted in [LocalVibraModalHost].
 * Always reads the latest [body] / [footer] via [rememberUpdatedState] so live state updates
 * (e.g. toggling switches or typing inside the modal) recompose immediately without closing.
 * Automatically adds smooth vertical scrolling with edge fade for tall lists.
 */
@Composable
fun VibraSettingsModalSheet(
    id: String,
    title: String,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    scrollable: Boolean = true,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    body: @Composable ColumnScope.() -> Unit,
) {
    val modalHost = LocalVibraModalHost.current
    val currentTitle by rememberUpdatedState(title)
    val currentSubtitle by rememberUpdatedState(subtitle)
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val currentBody by rememberUpdatedState(body)
    val currentFooter by rememberUpdatedState(footer)

    val sheetContent: @Composable () -> Unit = {
        val scrollState = rememberScrollState()
        VibraDialogSheet {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(VibraDialogTokens.SectionGap),
            ) {
                VibraDialogHeader(
                    title = currentTitle,
                    subtitle = currentSubtitle,
                )
                if (scrollable) {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .vibraScrollEdgeFade(
                                    canScrollBackward = scrollState.canScrollBackward,
                                    canScrollForward = scrollState.canScrollForward,
                                ).verticalScroll(scrollState),
                        verticalArrangement = Arrangement.spacedBy(VibraDialogTokens.SectionGap),
                    ) {
                        currentBody()
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(VibraDialogTokens.SectionGap),
                    ) {
                        currentBody()
                    }
                }
                currentFooter?.invoke(this)
            }
        }
    }

    if (modalHost != null) {
        DisposableEffect(id) {
            modalHost.show(
                VibraModalEntry(
                    id = id,
                    alignment = Alignment.BottomCenter,
                    onDismiss = { currentOnDismiss() },
                    content = { _ -> sheetContent() },
                ),
            )
            onDispose { modalHost.dismiss(id) }
        }
    } else {
        Dialog(onDismissRequest = onDismiss) { sheetContent() }
    }
}

@Immutable
data class VibraSettingsOption<T>(
    val value: T,
    val title: String,
    val subtitle: String? = null,
)

/**
 * In-window Noir glass single-choice dialog hosted in [LocalVibraModalHost] with Figma radio rows
 * and built-in vertical scrolling for long option lists.
 */
@Composable
fun <T> VibraSettingsSingleChoiceDialog(
    title: String,
    options: List<VibraSettingsOption<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
    cancelLabel: String = stringResource(android.R.string.cancel),
) {
    VibraSettingsModalSheet(
        id = "settings_choice_${title.hashCode()}",
        title = title,
        onDismiss = onDismiss,
        scrollable = true,
        footer = {
            VibraDialogButton(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(cancelLabel)
            }
        },
    ) {
        VibraSettingsCard {
            options.forEach { option ->
                row {
                    VibraSettingsRadioRow(
                        title = option.title,
                        subtitle = option.subtitle,
                        selected = option.value == selected,
                        onClick = {
                            onSelect(option.value)
                            onDismiss()
                        },
                    )
                }
            }
        }
    }
}

/**
 * In-window Noir glass text-input modal hosted in [LocalVibraModalHost].
 */
@Composable
fun VibraSettingsTextFieldDialog(
    id: String,
    title: String,
    initialValue: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    placeholder: String? = null,
    singleLine: Boolean = true,
    isPassword: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    validator: (String) -> Boolean = { true },
    confirmLabel: String = stringResource(android.R.string.ok),
    cancelLabel: String = stringResource(android.R.string.cancel),
    supportingNote: String? = null,
) {
    var text by remember(id, initialValue) { mutableStateOf(initialValue) }
    val isValid = remember(text, validator) { validator(text) }

    VibraSettingsModalSheet(
        id = id,
        title = title,
        subtitle = subtitle,
        onDismiss = onDismiss,
        scrollable = false,
        footer = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                VibraDialogButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(cancelLabel)
                }
                VibraDialogButton(
                    onClick = {
                        if (isValid) {
                            onConfirm(text)
                            onDismiss()
                        }
                    },
                    primary = true,
                    enabled = isValid,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(confirmLabel)
                }
            }
        },
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            singleLine = singleLine,
            maxLines = if (singleLine) 1 else 6,
            placeholder =
                placeholder?.let { ph ->
                    {
                        Text(
                            text = ph,
                            style = VibraSettingsTokens.RowValueStyle,
                            color = VibraTheme.colors.secondary,
                        )
                    }
                },
            visualTransformation =
                if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions =
                KeyboardOptions(
                    keyboardType = keyboardType,
                    imeAction = if (singleLine) ImeAction.Done else ImeAction.Default,
                ),
            keyboardActions =
                KeyboardActions(
                    onDone = {
                        if (isValid) {
                            onConfirm(text)
                            onDismiss()
                        }
                    },
                ),
            colors = vibraOutlinedTextFieldColors(),
            shape = VibraSettingsTokens.InnerButtonShape,
            modifier = Modifier.fillMaxWidth(),
        )
        if (!supportingNote.isNullOrBlank()) {
            Text(
                text = supportingNote,
                style = VibraSettingsTokens.FooterNoteStyle,
                color = VibraTheme.colors.muted,
            )
        }
    }
}

private fun lerpFloat(
    start: Float,
    stop: Float,
    fraction: Float,
): Float = start + (stop - start) * fraction

private fun lerpColor(
    start: Color,
    stop: Color,
    fraction: Float,
): Color =
    Color(
        red = lerpFloat(start.red, stop.red, fraction),
        green = lerpFloat(start.green, stop.green, fraction),
        blue = lerpFloat(start.blue, stop.blue, fraction),
        alpha = lerpFloat(start.alpha, stop.alpha, fraction),
    )
