/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.browse

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.vibra.ui.components.EdgePosition
import app.vibra.ui.components.LocalVibraHazeState
import app.vibra.ui.components.LocalVibraSharedBlur
import app.vibra.ui.components.MediaCardKind
import app.vibra.ui.components.ProvideVibraBlurStack
import app.vibra.ui.components.VibraBlurRegion
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.VibraBlurredHeader
import app.vibra.ui.components.VibraChip
import app.vibra.ui.components.VibraCollapsibleGlassPillButton
import app.vibra.ui.components.VibraEdgeFade
import app.vibra.ui.components.VibraMarquee
import app.vibra.ui.components.VibraMessageCard
import app.vibra.ui.components.VibraPrimaryWhiteButton
import app.vibra.ui.components.VibraSkeletonBox
import app.vibra.ui.components.rememberQuantizedEdgeBlur
import app.vibra.ui.components.rememberScreenHazeSource
import app.vibra.ui.components.rememberSkeletonAlphaState
import app.vibra.ui.components.rememberVibraCollapsibleHeaderState
import app.vibra.ui.components.rememberVibraSharedBlurLayer
import app.vibra.ui.components.vibraCollapsibleHeaderPointerWatcher
import app.vibra.ui.components.vibraCollapsibleHeaderSpacer
import app.vibra.ui.components.vibraSharedBlurSource
import app.vibra.ui.detail.VibraAutoDjBlurCrossfade
import app.vibra.ui.detail.VibraRevealTokens
import app.vibra.ui.detail.rememberMediaDetailPalette
import app.vibra.ui.theme.LocalVibraContentSurfaceTint
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme
import kotlin.math.roundToInt
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.EpisodeItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.PodcastItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem

/**
 * Shared 120 Hz Noir Moderno scaffold for browse/discovery screens displaying a vertical list
 * (`VibraChartsScreen`, `VibraOnlineSearchResultScreen`).
 *
 * - Single-pass `VibraSharedBlurLayer` (backdrop frozen on scroll + `TopStrip(200.dp)` chrome throttled to 32 ms).
 * - Symmetric `VibraCollapsibleHeaderState` (DESIGN.md §6) with 3-slot morphing TopBar (`48 dp`, `12 dp` gap).
 * - Shared `rememberScreenHazeSource()` + `ProvideVibraBlurStack` + `VibraEdgeFade` (Guard-Test compliant).
 */
@Composable
fun VibraBrowseListScaffold(
    title: String,
    listState: LazyListState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    artworkUrls: List<String?> = emptyList(),
    onBackLongClick: (() -> Unit)? = null,
    isLoading: Boolean = false,
    contentHorizontalPadding: Dp = VibraDimens.Gutter,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    trailingTopBarContent: (@Composable () -> Unit)? = null,
    snackbarHost: (@Composable () -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    val topPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottomPadding = LocalPlayerAwareWindowInsets.current.asPaddingValues().calculateBottomPadding()
    val cleanUrls = remember(artworkUrls) { artworkUrls.filterNotNull().filter { it.isNotBlank() }.distinct().take(4) }
    val primaryArtUrl = cleanUrls.firstOrNull()
    val backdropPalette =
        rememberMediaDetailPalette(
            artworkUrl = primaryArtUrl,
            fallback = VibraTheme.colors.back,
            tintStrength = if (primaryArtUrl != null) 0.34f else 0f,
        )
    val tintedBackColor = backdropPalette.baseColor

    val heroHeight = if (!subtitle.isNullOrBlank()) 144.dp else 128.dp
    val compactHeight = 70.dp
    val morphDistance = (heroHeight - compactHeight).coerceAtLeast(56.dp)
    val headerState =
        rememberVibraCollapsibleHeaderState(
            listState = listState,
            morphDistance = morphDistance,
            enabled = true,
        )
    val scrollProgress = remember(headerState) { { headerState.progress.coerceIn(0f, 1f) } }

    val scrollFeedHaze = rememberScreenHazeSource()
    val backdropBlur = rememberVibraSharedBlurLayer("BrowseListBackdrop")
    val screenChromeBlur =
        rememberVibraSharedBlurLayer(
            "BrowseListChrome",
            region = VibraBlurRegion.TopStrip(200.dp),
            minCaptureIntervalMs = 32L,
        )
    val showBehindHero by remember(headerState) { derivedStateOf { headerState.progress < 0.42f } }

    CompositionLocalProvider(LocalVibraHazeState provides scrollFeedHaze) {
        BoxWithConstraints(
            modifier =
                modifier
                    .fillMaxSize()
                    .background(tintedBackColor)
                    .vibraCollapsibleHeaderPointerWatcher(headerState),
        ) {
            val viewportWidth = maxWidth

            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .vibraSharedBlurSource(screenChromeBlur),
            ) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .zIndex(0f)
                            .vibraSharedBlurSource(
                                layer = backdropBlur,
                                frozen = { headerState.progress >= 0.999f },
                            ),
                ) {
                    BrowseScreenBackdrop(
                        artworkUrls = cleanUrls,
                        tintedBackColor = tintedBackColor,
                        fallbackHeight = heroHeight + topPadding + 280.dp,
                        scrollProgress = scrollProgress,
                    )
                }

                if (showBehindHero && !subtitle.isNullOrBlank()) {
                    BrowseHeroSubtitle(
                        topPadding = topPadding,
                        subtitle = subtitle,
                        scrollProgress = scrollProgress,
                        modifier = Modifier.align(Alignment.TopCenter).zIndex(0f),
                    )
                }

                CompositionLocalProvider(
                    LocalVibraSharedBlur provides backdropBlur,
                    LocalVibraContentSurfaceTint provides backdropPalette.primaryGlow,
                ) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .zIndex(1f),
                    ) {
                        LazyColumn(
                            state = listState,
                            verticalArrangement = verticalArrangement,
                            contentPadding =
                                PaddingValues(
                                    start = contentHorizontalPadding,
                                    end = contentHorizontalPadding,
                                    top = topPadding,
                                    bottom = bottomPadding + 28.dp,
                                ),
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .nestedScroll(headerState.nestedScrollConnection),
                        ) {
                            item(key = "browse_list_header_spacer", contentType = "header_spacer") {
                                Spacer(
                                    Modifier
                                        .fillMaxWidth()
                                        .vibraCollapsibleHeaderSpacer(
                                            state = headerState,
                                            compactHeight = compactHeight,
                                            morphDistance = morphDistance,
                                        ),
                                )
                            }
                            content()
                        }
                    }
                }
            }

            CompositionLocalProvider(LocalVibraSharedBlur provides screenChromeBlur) {
                MorphingBrowseHeader(
                    viewportWidth = viewportWidth,
                    topPadding = topPadding,
                    tintedBackColor = tintedBackColor,
                    title = title,
                    scrollProgress = scrollProgress,
                    isLoading = isLoading,
                    onBack = onBack,
                    onBackLongClick = onBackLongClick,
                    onExpandToHero = { headerState.expandToHero() },
                    trailingContent = trailingTopBarContent,
                    modifier = Modifier.align(Alignment.TopCenter).zIndex(2f),
                )
            }

            snackbarHost?.let { host ->
                Box(modifier = Modifier.align(Alignment.BottomCenter).zIndex(3f)) {
                    host()
                }
            }
        }
    }
}

/**
 * Shared 120 Hz Noir Moderno scaffold for browse/discovery screens displaying an adaptive cover grid
 * (`VibraAccountScreen`, `VibraNewReleaseScreen`, `VibraMoodAndGenresScreen`, `VibraBrowseScreen`).
 */
@Composable
fun VibraBrowseGridScaffold(
    title: String,
    gridState: LazyGridState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    artworkUrls: List<String?> = emptyList(),
    onBackLongClick: (() -> Unit)? = null,
    isLoading: Boolean = false,
    columnsOverride: GridCells? = null,
    horizontalSpacing: Dp = 12.dp,
    verticalSpacing: Dp = 12.dp,
    trailingTopBarContent: (@Composable () -> Unit)? = null,
    snackbarHost: (@Composable () -> Unit)? = null,
    content: LazyGridScope.() -> Unit,
) {
    val topPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottomPadding = LocalPlayerAwareWindowInsets.current.asPaddingValues().calculateBottomPadding()
    val cleanUrls = remember(artworkUrls) { artworkUrls.filterNotNull().filter { it.isNotBlank() }.distinct().take(4) }
    val primaryArtUrl = cleanUrls.firstOrNull()
    val backdropPalette =
        rememberMediaDetailPalette(
            artworkUrl = primaryArtUrl,
            fallback = VibraTheme.colors.back,
            tintStrength = if (primaryArtUrl != null) 0.34f else 0f,
        )
    val tintedBackColor = backdropPalette.baseColor

    val heroHeight = if (!subtitle.isNullOrBlank()) 144.dp else 128.dp
    val compactHeight = 70.dp
    val morphDistance = (heroHeight - compactHeight).coerceAtLeast(56.dp)
    val headerState =
        rememberVibraCollapsibleHeaderState(
            gridState = gridState,
            morphDistance = morphDistance,
            enabled = true,
        )
    val scrollProgress = remember(headerState) { { headerState.progress.coerceIn(0f, 1f) } }

    val scrollFeedHaze = rememberScreenHazeSource()
    val backdropBlur = rememberVibraSharedBlurLayer("BrowseGridBackdrop")
    val screenChromeBlur =
        rememberVibraSharedBlurLayer(
            "BrowseGridChrome",
            region = VibraBlurRegion.TopStrip(200.dp),
            minCaptureIntervalMs = 32L,
        )
    val showBehindHero by remember(headerState) { derivedStateOf { headerState.progress < 0.42f } }

    CompositionLocalProvider(LocalVibraHazeState provides scrollFeedHaze) {
        BoxWithConstraints(
            modifier =
                modifier
                    .fillMaxSize()
                    .background(tintedBackColor)
                    .vibraCollapsibleHeaderPointerWatcher(headerState),
        ) {
            val viewportWidth = maxWidth
            val columns = columnsOverride ?: if (maxWidth >= 600.dp) GridCells.Adaptive(164.dp) else GridCells.Fixed(2)

            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .vibraSharedBlurSource(screenChromeBlur),
            ) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .zIndex(0f)
                            .vibraSharedBlurSource(
                                layer = backdropBlur,
                                frozen = { headerState.progress >= 0.999f },
                            ),
                ) {
                    BrowseScreenBackdrop(
                        artworkUrls = cleanUrls,
                        tintedBackColor = tintedBackColor,
                        fallbackHeight = heroHeight + topPadding + 280.dp,
                        scrollProgress = scrollProgress,
                    )
                }

                if (showBehindHero && !subtitle.isNullOrBlank()) {
                    BrowseHeroSubtitle(
                        topPadding = topPadding,
                        subtitle = subtitle,
                        scrollProgress = scrollProgress,
                        modifier = Modifier.align(Alignment.TopCenter).zIndex(0f),
                    )
                }

                CompositionLocalProvider(
                    LocalVibraSharedBlur provides backdropBlur,
                    LocalVibraContentSurfaceTint provides backdropPalette.primaryGlow,
                ) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .zIndex(1f),
                    ) {
                        LazyVerticalGrid(
                            columns = columns,
                            state = gridState,
                            contentPadding =
                                PaddingValues(
                                    start = VibraDimens.Gutter,
                                    end = VibraDimens.Gutter,
                                    top = topPadding,
                                    bottom = bottomPadding + 28.dp,
                                ),
                            horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
                            verticalArrangement = Arrangement.spacedBy(verticalSpacing),
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .nestedScroll(headerState.nestedScrollConnection),
                        ) {
                            item(
                                key = "browse_grid_header_spacer",
                                contentType = "header_spacer",
                                span = { GridItemSpan(maxLineSpan) },
                            ) {
                                Spacer(
                                    Modifier
                                        .fillMaxWidth()
                                        .vibraCollapsibleHeaderSpacer(
                                            state = headerState,
                                            compactHeight = (compactHeight - verticalSpacing).coerceAtLeast(48.dp),
                                            morphDistance = morphDistance,
                                        ),
                                )
                            }
                            content()
                        }
                    }
                }
            }

            CompositionLocalProvider(LocalVibraSharedBlur provides screenChromeBlur) {
                MorphingBrowseHeader(
                    viewportWidth = viewportWidth,
                    topPadding = topPadding,
                    tintedBackColor = tintedBackColor,
                    title = title,
                    scrollProgress = scrollProgress,
                    isLoading = isLoading,
                    onBack = onBack,
                    onBackLongClick = onBackLongClick,
                    onExpandToHero = { headerState.expandToHero() },
                    trailingContent = trailingTopBarContent,
                    modifier = Modifier.align(Alignment.TopCenter).zIndex(2f),
                )
            }

            snackbarHost?.let { host ->
                Box(modifier = Modifier.align(Alignment.BottomCenter).zIndex(3f)) {
                    host()
                }
            }
        }
    }
}

@Composable
private fun BrowseScreenBackdrop(
    artworkUrls: List<String>,
    tintedBackColor: Color,
    fallbackHeight: Dp,
    scrollProgress: () -> Float,
) {
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .background(tintedBackColor),
    ) {
        if (artworkUrls.isNotEmpty()) {
            val fallbackGradientColors = remember(tintedBackColor) { listOf(tintedBackColor, tintedBackColor) }
            VibraBlurredHeader(
                imageUrls = artworkUrls,
                height = fallbackHeight,
                backColor = tintedBackColor,
                tintAlpha = 0.22f,
                blurRadius = 30,
                fallbackGradientColors = fallbackGradientColors,
                modifier =
                    Modifier.graphicsLayer {
                        val p = scrollProgress().coerceIn(0f, 1f)
                        translationY = -p * 40.dp.toPx()
                        alpha = (0.72f - p * 0.28f).coerceIn(0.32f, 0.72f)
                    },
            )
        }
    }
}

@Composable
private fun BrowseHeroSubtitle(
    topPadding: Dp,
    subtitle: String,
    scrollProgress: () -> Float,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val statusTopPx = with(density) { topPadding.toPx() }
    val subtitleStartY = statusTopPx + with(density) { 104.dp.toPx() }
    val subtitleEndY = subtitleStartY - with(density) { 18.dp.toPx() }

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = VibraDimens.Gutter)
                .offset {
                    val t = scrollProgress()
                    IntOffset(0, (subtitleStartY + (subtitleEndY - subtitleStartY) * t).roundToInt())
                }.graphicsLayer {
                    val t = scrollProgress()
                    alpha = (1f - t * 2.6f).coerceIn(0f, 1f)
                },
    ) {
        VibraAutoDjBlurCrossfade(
            targetState = subtitle,
            maxBlur = VibraRevealTokens.SubtleBlur,
            drift = VibraRevealTokens.SubtleDrift,
            durationMs = VibraRevealTokens.FastCrossfadeDurationMs,
        ) { text ->
            Text(
                text = text,
                style =
                    MaterialTheme.typography.bodySmall.copy(
                        fontSize = 13.5.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                color = VibraNoir.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MorphingBrowseHeader(
    viewportWidth: Dp,
    topPadding: Dp,
    tintedBackColor: Color,
    title: String,
    scrollProgress: () -> Float,
    isLoading: Boolean,
    onBack: () -> Unit,
    onBackLongClick: (() -> Unit)?,
    onExpandToHero: () -> Unit,
    trailingContent: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val gutterPx = with(density) { VibraDimens.Gutter.toPx() }
    val viewportWidthPx = with(density) { viewportWidth.toPx() }
    val statusTopPx = with(density) { topPadding.toPx() }

    val railTopPx = statusTopPx + with(density) { 10.dp.toPx() }
    val railCenterY = railTopPx + with(density) { (VibraDimens.TopBarButtonHeight * 0.5f).toPx() }
    val compactBtnPx = with(density) { VibraDimens.TopBarButtonHeight.toPx() }
    val minSlotGapPx = with(density) { 12.dp.toPx() }
    val titleStartY = statusTopPx + with(density) { 70.dp.toPx() }

    var titleWidthPx by remember { mutableIntStateOf(0) }
    var titleHeightPx by remember { mutableIntStateOf(0) }

    val hasRightSlot = trailingContent != null
    val leftBoundX = gutterPx + compactBtnPx + minSlotGapPx
    val rightBoundX = viewportWidthPx - gutterPx - (if (hasRightSlot) compactBtnPx + minSlotGapPx else 0f)
    val availableCenterW = (rightBoundX - leftBoundX).coerceAtLeast(64f)

    val targetScale = 15f / 24f
    val maxUnscaledTitleW =
        minOf(
            (viewportWidth - VibraDimens.Gutter * 2).coerceAtLeast(160.dp),
            with(density) { (availableCenterW / targetScale).toDp() }.coerceAtLeast(120.dp),
        )
    val scaledTitleW = (titleWidthPx * targetScale).coerceAtMost(availableCenterW)
    val maxTitleX = (rightBoundX - scaledTitleW).coerceAtLeast(leftBoundX)
    val titleEndX = ((viewportWidthPx - scaledTitleW) * 0.5f).coerceIn(leftBoundX, maxTitleX)
    val titleEndY = railCenterY - titleHeightPx * 0.5f

    val topBarInteractive by remember(scrollProgress) { derivedStateOf { scrollProgress() > 0.5f } }
    val topEdgeBlur = rememberQuantizedEdgeBlur(scrollProgress)

    Box(modifier = modifier.fillMaxWidth()) {
        VibraEdgeFade(
            edge = EdgePosition.Top,
            height = topPadding + VibraBlurTokens.TopEdgeFadeReach,
            backColor = tintedBackColor,
            visibilityAlpha = scrollProgress,
        )

        // Slot 1 (Left): `< Back` glass pill -> 48 dp `[<]` circle
        Box(
            modifier =
                Modifier.offset {
                    IntOffset(gutterPx.roundToInt(), railTopPx.roundToInt())
                },
        ) {
            ProvideVibraBlurStack(addedBlur = topEdgeBlur, backgroundColor = tintedBackColor) {
                VibraCollapsibleGlassPillButton(
                    text = stringResource(R.string.vibra_back),
                    icon = VibraIcons.Back,
                    onClick = onBack,
                    onLongClick = onBackLongClick,
                    collapseProgress = scrollProgress,
                    expandedHeight = VibraDimens.TopBarButtonHeight,
                    compactSize = VibraDimens.TopBarButtonHeight,
                    iconSize = 18.dp,
                    useRealBlur = true,
                )
            }
        }

        // Slot 3 (Right, optional contextual TopBar action)
        if (trailingContent != null) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = VibraDimens.Gutter)
                        .offset { IntOffset(0, railTopPx.roundToInt()) },
            ) {
                ProvideVibraBlurStack(addedBlur = topEdgeBlur, backgroundColor = tintedBackColor) {
                    trailingContent()
                }
            }
        }

        // Slot 2 (Center): 24 sp Bold Hero left -> 15 sp centered TopBar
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
                        enabled = topBarInteractive && title.isNotEmpty(),
                        onClick = onExpandToHero,
                    ),
        ) {
            VibraAutoDjBlurCrossfade(
                targetState = title.ifBlank { null },
                contentAlignment = Alignment.CenterStart,
                maxBlur = VibraRevealTokens.RevealBlur,
                drift = VibraRevealTokens.SubtleDrift,
                durationMs = VibraRevealTokens.FastCrossfadeDurationMs,
            ) { resolvedTitle ->
                if (resolvedTitle == null && isLoading) {
                    val skeletonAlpha = rememberSkeletonAlphaState()
                    VibraSkeletonBox(
                        alphaProvider = { skeletonAlpha.value * 0.48f },
                        shape = CircleShape,
                        modifier = Modifier.width(156.dp).height(24.dp),
                    )
                } else if (resolvedTitle != null) {
                    VibraMarquee(
                        text = resolvedTitle,
                        style =
                            MaterialTheme.typography.headlineMedium.copy(
                                fontSize = 24.sp,
                                lineHeight = 28.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.2).sp,
                            ),
                        color = VibraNoir.Accent,
                        modifier = Modifier.semantics { heading() },
                    )
                }
            }
        }
    }
}

/** Immutable option for [VibraBrowseChipRow]. */
@Immutable
data class BrowseFilterChip<T>(
    val value: T,
    val label: String,
)

/** Horizontal Noir filter chip rail (`VibraChip`, Hybrid 1B `CircleShape`, zero per-chip blur churn). */
@Composable
fun <T> VibraBrowseChipRow(
    chips: List<BrowseFilterChip<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(
            items = chips,
            key = { it.label },
            contentType = { "browse_filter_chip" },
        ) { chip ->
            VibraChip(
                label = chip.label,
                selected = chip.value == selected,
                onClick = { onSelect(chip.value) },
                useRealBlur = false,
                useTickHaptic = true,
            )
        }
    }
}

/** Noir empty/error message card with optional leading icon badge and primary white retry CTA. */
@Composable
fun VibraBrowseStateCard(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    @DrawableRes iconRes: Int? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = VibraTheme.colors
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (iconRes != null) {
            Box(
                modifier =
                    Modifier
                        .size(56.dp)
                        .background(colors.badgeFill, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(26.dp),
                )
            }
        }
        VibraMessageCard(
            title = title,
            body = body,
            action =
                if (actionLabel != null && onAction != null) {
                    {
                        VibraPrimaryWhiteButton(
                            text = actionLabel,
                            onClick = onAction,
                        )
                    }
                } else {
                    null
                },
        )
    }
}

/** Noir cover tile skeleton for browse grids. */
@Composable
fun VibraBrowseGridTileSkeleton(
    circular: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val alphaState = rememberSkeletonAlphaState()
    val shape = if (circular) CircleShape else LocalVibraRadii.current.glassCardShape
    VibraSkeletonBox(
        alphaProvider = { alphaState.value * 0.44f },
        shape = shape,
        modifier = modifier.fillMaxWidth().aspectRatio(1f),
    )
}

/** Noir list skeleton for browse track/search lists. */
@Composable
fun VibraBrowseListSkeleton(
    rows: Int = 8,
    modifier: Modifier = Modifier,
) {
    val alphaState = rememberSkeletonAlphaState()
    val alphaProvider: () -> Float = { alphaState.value * 0.44f }
    val radii = LocalVibraRadii.current
    Column(modifier = modifier.fillMaxWidth()) {
        repeat(rows) {
            Row(
                modifier = Modifier.fillMaxWidth().height(VibraDimens.RowHeight),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                VibraSkeletonBox(alphaProvider, Modifier.size(44.dp), radii.glassThumbShape)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    VibraSkeletonBox(alphaProvider, Modifier.fillMaxWidth(0.58f).height(14.dp), CircleShape)
                    VibraSkeletonBox(alphaProvider, Modifier.fillMaxWidth(0.34f).height(11.dp), CircleShape)
                }
                VibraSkeletonBox(alphaProvider, Modifier.width(30.dp).height(12.dp), CircleShape)
            }
        }
    }
}

internal fun ytItemMediaCardKind(item: YTItem): MediaCardKind =
    when (item) {
        is ArtistItem -> MediaCardKind.Artist
        is AlbumItem -> MediaCardKind.Album
        is PlaylistItem -> MediaCardKind.Playlist
        is PodcastItem -> MediaCardKind.Podcast
        is SongItem, is EpisodeItem -> MediaCardKind.Song
    }

internal fun ytItemSubtitle(item: YTItem): String? =
    when (item) {
        is AlbumItem ->
            listOfNotNull(
                item.artists?.joinToString { it.name }?.takeIf { it.isNotBlank() },
                item.year?.toString(),
            ).joinToString(" · ").takeIf { it.isNotBlank() }
        is PlaylistItem -> item.author?.name?.takeIf { it.isNotBlank() }
        is SongItem -> item.artists.joinToString { it.name }.takeIf { it.isNotBlank() }
        is PodcastItem -> item.author?.name?.takeIf { it.isNotBlank() }
        is EpisodeItem -> item.podcast?.name?.takeIf { it.isNotBlank() }
        is ArtistItem -> null
    }
