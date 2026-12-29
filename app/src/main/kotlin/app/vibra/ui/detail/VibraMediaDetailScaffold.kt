/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalFoundationApi::class)

package app.vibra.ui.detail

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.vibra.canvas.TitleLogo
import app.vibra.ui.components.EdgePosition
import app.vibra.ui.components.LocalVibraHazeState
import app.vibra.ui.components.LocalVibraSharedBlur
import app.vibra.ui.components.VibraBlurRegion
import app.vibra.ui.components.rememberVibraSharedBlurLayer
import app.vibra.ui.components.vibraSharedBlurSource
import app.vibra.ui.components.LocalVirtualizedGlassBackingActive
import app.vibra.ui.components.ProvideVibraBlurStack
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraSkeletonBox
import app.vibra.ui.components.rememberSkeletonAlphaState
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.VibraCollapsibleGlassPillButton
import app.vibra.ui.components.VibraCollapsibleHeaderState
import app.vibra.ui.components.VibraEdgeFade
import app.vibra.ui.components.VibraElevation
import app.vibra.ui.components.VibraGlassIconButton
import app.vibra.ui.components.VibraGlassPillButton
import app.vibra.ui.components.VibraGlassRole
import app.vibra.ui.components.VibraMarquee
import app.vibra.ui.components.VibraVirtualizedGlassGroupBackdrop
import app.vibra.ui.components.rememberQuantizedEdgeBlur
import app.vibra.ui.components.rememberRealBlurEnabled
import app.vibra.ui.components.rememberVibraCollapsibleHeaderState
import app.vibra.ui.components.rememberVibraElasticOverscrollState
import app.vibra.ui.components.vibraCollapsibleHeaderPointerWatcher
import app.vibra.ui.components.vibraCollapsibleHeaderSpacer
import app.vibra.ui.components.vibraElasticOverscrollPointerWatcher
import app.vibra.ui.components.vibraGlassSurface
import app.vibra.ui.motion.VibraHeroZoom
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.shell.LocalPageFlight
import app.vibra.ui.theme.LocalVibraContentSurfaceTint
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme
import dev.chrisbanes.haze.hazeSource
import kotlin.math.roundToInt
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.ui.utils.HeaderDownloadState

/** Right-side contextual pill in the hero action row (`Save` on unsaved albums/playlists, `Download`/`Downloading`/`Downloaded` once saved or on own playlists). */
@Immutable
data class MediaDetailHeroAction(
    val label: String,
    @DrawableRes val icon: Int,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
)

/**
 * Builds the contextual right-side hero pill action for Download / Downloading / Downloaded
 * from an existing [HeaderDownloadState], keeping visual style and copy consistent across
 * Album and Playlist detail screens.
 */
@Composable
fun mediaDetailDownloadHeroAction(
    downloadState: HeaderDownloadState,
    onClick: () -> Unit,
    enabled: Boolean = true,
): MediaDetailHeroAction =
    when (downloadState) {
        HeaderDownloadState.Completed ->
            MediaDetailHeroAction(
                label = stringResource(R.string.filter_downloaded),
                icon = VibraIcons.Offline,
                onClick = onClick,
                enabled = enabled,
            )

        is HeaderDownloadState.Partial ->
            MediaDetailHeroAction(
                label = stringResource(R.string.downloading),
                icon = VibraIcons.Download,
                onClick = onClick,
                enabled = enabled,
            )

        HeaderDownloadState.None ->
            MediaDetailHeroAction(
                label = stringResource(R.string.download),
                icon = VibraIcons.Download,
                onClick = onClick,
                enabled = enabled,
            )
    }

/** Active chrome mode of the floating TopBar. */
sealed interface MediaDetailTopBarMode {
    data object Normal : MediaDetailTopBarMode

    data class Selection(
        val selectedCount: Int,
        val allSelected: Boolean,
        val onClose: () -> Unit,
        val onToggleSelectAll: () -> Unit,
        val onMenuClick: () -> Unit,
        val extraIconRes: Int? = null,
        val extraContentDescription: String? = null,
        val onExtraClick: (() -> Unit)? = null,
    ) : MediaDetailTopBarMode

    data class Search(
        val query: TextFieldValue,
        val onQueryChange: (TextFieldValue) -> Unit,
        val onClose: () -> Unit,
        val focusRequester: FocusRequester,
    ) : MediaDetailTopBarMode
}

/**
 * Unified Noir Moderno scaffold for Album and Playlist detail screens.
 *
 * Implements the standard 2-tier Haze architecture and symmetric two-state collapsible header
 * (`VibraCollapsibleHeaderState`, DESIGN.md §6):
 * - Hero state (`0f`): full-bleed cover bleed (`AlbumArtwork` or `PlaylistBlurred`), `[< Back]` pill
 *   + `[⋯]` circle, left-aligned hero title & metadata subtitle, and `[▶ Play] [🔀] ... [Edit/Save]`
 *   action row above the grouped glass tracklist card.
 * - Scrolled state (`1f`): `[<]` compacted circle on left, `[28 dp cover + Title]` optically centered
 *   in the 48 dp TopBar rail, `[⋯]` circle on right, backed by cover-tinted progressive edge blur.
 */
@Composable
fun VibraMediaDetailScaffold(
    title: String,
    backdropMode: MediaHeroBackdropMode,
    artworkUrls: List<String?>,
    listState: LazyListState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    titleLogo: TitleLogo? = null,
    motionVideoUrl: String? = null,
    motionFallbackUrl: String? = null,
    onBackLongClick: (() -> Unit)? = null,
    subtitle: String? = null,
    annotatedSubtitle: AnnotatedString? = null,
    @DrawableRes fallbackIcon: Int = VibraIcons.MusicNote,
    onPlay: (() -> Unit)? = null,
    playLabel: String? = null,
    onShuffle: (() -> Unit)? = null,
    trailingHeroAction: MediaDetailHeroAction? = null,
    onMoreClick: (() -> Unit)? = null,
    topBarMode: MediaDetailTopBarMode = MediaDetailTopBarMode.Normal,
    isLoading: Boolean = false,
    showHero: Boolean = true,
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    snackbarHost: (@Composable () -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    val topPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottomPadding =
        LocalPlayerAwareWindowInsets.current
            .union(WindowInsets.ime)
            .asPaddingValues()
            .calculateBottomPadding()

    val openingPreview = LocalPageFlight.current?.openingMediaPreview()
    val primaryArtUrl =
        remember(artworkUrls, openingPreview) {
            artworkUrls.firstOrNull { !it.isNullOrBlank() }
                ?: openingPreview?.thumbnailUrl?.takeIf { it.isNotBlank() }
        }
    val backdropPalette =
        rememberMediaDetailPalette(
            artworkUrl = primaryArtUrl,
            fallback = VibraTheme.colors.back,
            tintStrength = 0.54f,
        )
    val tintedBackColor = backdropPalette.baseColor

    val compactHeight = 72.dp
    val inNormalHeroMode = showHero && topBarMode is MediaDetailTopBarMode.Normal

    val scrollFeedHaze = app.vibra.ui.components.rememberScreenHazeSource()
    val backdropBlur = rememberVibraSharedBlurLayer("MediaDetailBackdrop")
    val screenChromeBlur = rememberVibraSharedBlurLayer("MediaDetailChrome", region = VibraBlurRegion.TopStrip(200.dp), minCaptureIntervalMs = 32L)

    BoxWithConstraints(
        modifier =
            modifier
                .fillMaxSize()
                .background(tintedBackColor),
    ) {
        val viewportWidth = maxWidth
        // Full-bleed 1:1 square cover from top of screen (y = 0) down to the subtitle baseline;
        // compact, dense title/subtitle/actions block sits right beneath without cropping the cover.
        val coverHeight = viewportWidth.coerceIn(320.dp, 412.dp)
        val baseHeroHeight = (coverHeight - topPadding + 52.dp).coerceAtLeast(308.dp)
        val morphDistance = (baseHeroHeight - compactHeight).coerceAtLeast(160.dp)
        // When a title logo is present, the whole hero text stack (logo, subtitle, actions) sits slightly
        // lower so the logo lands mid-way through the cover fade, where it reads best. The feed spacer
        // grows by the same amount, so the gap above the tracklist is unchanged.
        val animationsDisabledForLogo = rememberReducedMotion()
        val logoHeroDropState =
            animateFloatAsState(
                targetValue = if (titleLogo?.bitmap != null) 26f else 0f,
                animationSpec = tween(durationMillis = if (animationsDisabledForLogo) 0 else 480, easing = FastOutSlowInEasing),
                label = "albumLogoHeroDrop",
            )
        val logoHeroDropDp: () -> Float = { logoHeroDropState.value }

        val headerState =
            rememberVibraCollapsibleHeaderState(
                listState = listState,
                morphDistance = morphDistance,
                enabled = inNormalHeroMode && !isLoading,
            )
        val reducedMotion = rememberReducedMotion()
        val elasticOverscroll =
            rememberVibraElasticOverscrollState(
                listState = listState,
                isHeroExpanded = { inNormalHeroMode && headerState.progress <= 0.001f },
                enabled = inNormalHeroMode && !isLoading,
                reducedMotion = reducedMotion,
            )
        val heroPullProgress: () -> Float =
            remember(elasticOverscroll) {
                { elasticOverscroll.pull }
            }

        val heroAboveFeed by remember(headerState, inNormalHeroMode) {
            derivedStateOf { inNormalHeroMode && headerState.progress < 0.015f }
        }
        val showBehindHero by remember(headerState, inNormalHeroMode) {
            derivedStateOf { inNormalHeroMode && headerState.progress < 0.42f }
        }

        CompositionLocalProvider(LocalVibraHazeState provides scrollFeedHaze) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .vibraCollapsibleHeaderPointerWatcher(headerState)
                        .vibraElasticOverscrollPointerWatcher(elasticOverscroll),
            ) {
                // Layer 0 + 0.5 + 1 recorded ONCE into screenChromeBlur for Layer 2 TopBar
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .vibraSharedBlurSource(screenChromeBlur),
                ) {
                // Layer 0 (zIndex = 0f): Cover-tinted Noir base + full-bleed crisp 1:1 cover
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .zIndex(0f)
                            .vibraSharedBlurSource(
                                layer = backdropBlur,
                                frozen = { headerState.progress >= 0.999f && !isRefreshing && heroPullProgress() <= 0.001f },
                            ),
                ) {
                    VibraMediaDetailBackdrop(
                        mode = backdropMode,
                        artworkUrls = artworkUrls,
                        coverHeight = coverHeight,
                        palette = backdropPalette,
                        scrollProgress = { if (inNormalHeroMode) headerState.progress.coerceIn(0f, 1f) else 1f },
                        pullProgress = heroPullProgress,
                        fallbackIcon = fallbackIcon,
                        isLoading = isLoading,
                        motionVideoUrl = motionVideoUrl,
                        motionFallbackUrl = motionFallbackUrl,
                    )
                }

                // Layer 0.5: Hero subtitle & Play/Shuffle/Edit-Save row sampling shared backdropBlur
                if (showBehindHero) {
                    CompositionLocalProvider(
                        LocalVibraSharedBlur provides backdropBlur,
                        LocalVibraContentSurfaceTint provides backdropPalette.primaryGlow,
                    ) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .zIndex(if (heroAboveFeed) 1.5f else 0f),
                    ) {
                        MediaDetailBehindHeroContent(
                            viewportWidth = viewportWidth,
                            topPadding = topPadding,
                            baseHeroHeight = baseHeroHeight,
                            logoHeroDropDp = logoHeroDropDp,
                            subtitle = subtitle,
                            annotatedSubtitle = annotatedSubtitle,
                            hasLogo = titleLogo?.bitmap != null,
                            headerState = headerState,
                            isLoading = isLoading,
                            showActionRow = showHero && !isLoading,
                            onPlay = onPlay,
                            playLabel = playLabel,
                            onShuffle = onShuffle,
                            trailingHeroAction = trailingHeroAction,
                            accentTint = backdropPalette.primaryGlow,
                            modifier = Modifier.align(Alignment.TopCenter),
                        )
                    }
                    }
                }

                // Layer 1 (zIndex = 1f): Scrolling tracklist & sections sampling shared backdropBlur
                val feedList: @Composable (Modifier) -> Unit = { travelMod ->
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .then(travelMod)
                                .vibraBlurRevealOnChange(
                                    triggerKey = isLoading,
                                    maxBlur = VibraRevealTokens.CrossfadeBlur,
                                    drift = VibraRevealTokens.DefaultDrift,
                                    durationMs = VibraRevealTokens.CrossfadeDurationMs,
                                ),
                    ) {
                        LazyColumn(
                            state = listState,
                            contentPadding =
                                PaddingValues(
                                    start = VibraDimens.Gutter,
                                    end = VibraDimens.Gutter,
                                    top = topPadding,
                                    bottom = bottomPadding + 24.dp,
                                ),
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .nestedScroll(headerState.nestedScrollConnection),
                        ) {
                            item(key = "detail_header_spacer") {
                                if (inNormalHeroMode) {
                                    Spacer(
                                        Modifier
                                            .fillMaxWidth()
                                            .layout { measurable, constraints ->
                                                val totalMorphPx = morphDistance.toPx() + logoHeroDropDp().dp.toPx()
                                                val h =
                                                    (compactHeight.toPx() + (1f - headerState.progress) * totalMorphPx)
                                                        .roundToInt()
                                                        .coerceAtLeast(0)
                                                val placeable = measurable.measure(constraints.copy(minHeight = h, maxHeight = h))
                                                layout(placeable.width, h) { placeable.place(0, 0) }
                                            },
                                    )
                                } else {
                                    Spacer(Modifier.fillMaxWidth().height(compactHeight))
                                }
                            }
                            content()
                        }
                    }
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
                    // Pull-to-refresh is exclusive to Home; detail screens use elastic overscroll only.
                    val elasticTravel =
                        Modifier
                            .nestedScroll(elasticOverscroll.nestedScrollConnection)
                            .graphicsLayer {
                                val pull = elasticOverscroll.pull
                                if (pull > 0f) {
                                    translationY = pull * VibraHeroZoom.ElasticOverscrollTravel.toPx()
                                }
                            }
                    feedList(elasticTravel)
                }
                }
                }

                // Layer 2 (zIndex = 2f): Floating TopBar sampling screenChromeBlur
                CompositionLocalProvider(LocalVibraSharedBlur provides screenChromeBlur) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .zIndex(2f),
                ) {
                    when (topBarMode) {
                        MediaDetailTopBarMode.Normal -> {
                            MorphingMediaDetailHeader(
                                viewportWidth = viewportWidth,
                                topPadding = topPadding,
                                baseHeroHeight = baseHeroHeight,
                                logoHeroDropDp = logoHeroDropDp,
                                tintedBackColor = tintedBackColor,
                                title = title,
                                titleLogo = titleLogo,
                                hasSubtitle = isLoading || !subtitle.isNullOrBlank() || (annotatedSubtitle != null && annotatedSubtitle.isNotEmpty()),
                                thumbnailUrl = primaryArtUrl,
                                fallbackIcon = fallbackIcon,
                                headerState = headerState,
                                showHeroDetails = showHero,
                                onBack = onBack,
                                onBackLongClick = onBackLongClick,
                                onExpandToHero = { headerState.expandToHero() },
                                onMoreClick = onMoreClick,
                            )
                        }

                        is MediaDetailTopBarMode.Selection -> {
                            DetailSelectionTopBar(
                                topPadding = topPadding,
                                tintedBackColor = tintedBackColor,
                                mode = topBarMode,
                            )
                        }

                        is MediaDetailTopBarMode.Search -> {
                            DetailSearchTopBar(
                                topPadding = topPadding,
                                tintedBackColor = tintedBackColor,
                                mode = topBarMode,
                            )
                        }
                    }
                }
                }

                snackbarHost?.let { host ->
                    Box(modifier = Modifier.align(Alignment.BottomCenter).zIndex(3f)) {
                        host()
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaDetailBehindHeroContent(
    viewportWidth: Dp,
    topPadding: Dp,
    baseHeroHeight: Dp,
    logoHeroDropDp: () -> Float,
    subtitle: String?,
    annotatedSubtitle: AnnotatedString?,
    hasLogo: Boolean,
    headerState: VibraCollapsibleHeaderState,
    isLoading: Boolean,
    showActionRow: Boolean,
    onPlay: (() -> Unit)?,
    playLabel: String?,
    onShuffle: (() -> Unit)?,
    trailingHeroAction: MediaDetailHeroAction?,
    accentTint: Color,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val gutterPx = with(density) { VibraDimens.Gutter.toPx() }
    val statusTopPx = with(density) { topPadding.toPx() }

    val actionButtonHeight = 50.dp
    val actionsStartY = statusTopPx + with(density) { (baseHeroHeight - actionButtonHeight - VibraDimens.DockGap).toPx() }
    val actionsEndY = actionsStartY - with(density) { 26.dp.toPx() }
    val subtitleStartY = actionsStartY - with(density) { 28.dp.toPx() }
    val subtitleEndY = subtitleStartY - with(density) { 18.dp.toPx() }

    val hasSubtitle = !subtitle.isNullOrBlank() || (annotatedSubtitle != null && annotatedSubtitle.isNotEmpty())
    val scrollProgress: () -> Float = { headerState.progress.coerceIn(0f, 1f) }
    val heroInteractive by remember(headerState, isLoading) {
        derivedStateOf { !isLoading && headerState.progress < 0.08f }
    }
    val behindHeroBlurEnabled by remember(headerState) {
        derivedStateOf { headerState.progress < 0.40f }
    }

    Box(modifier = modifier.fillMaxWidth()) {
        val subtitleState =
            when {
                annotatedSubtitle != null && annotatedSubtitle.isNotEmpty() ->
                    DetailHeroSubtitleState.Annotated(annotatedSubtitle, centered = hasLogo)

                !subtitle.isNullOrBlank() -> DetailHeroSubtitleState.Plain(subtitle, centered = hasLogo)
                isLoading -> DetailHeroSubtitleState.Loading
                else -> DetailHeroSubtitleState.Empty
            }
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = VibraDimens.Gutter)
                    .offset {
                        val dropPx = logoHeroDropDp().dp.toPx()
                        val t = scrollProgress()
                        IntOffset(0, lerpFloat(subtitleStartY + dropPx, subtitleEndY + dropPx, t).roundToInt())
                    }.graphicsLayer {
                        val t = scrollProgress()
                        alpha = (1f - t * 2.6f).coerceIn(0f, 1f)
                    },
        ) {
            val subtitleShadowBlurPx = with(density) { 5.dp.toPx() }.coerceAtMost(16f)
            val subStyle =
                MaterialTheme.typography.bodySmall.copy(
                    fontSize = 12.5.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium,
                    shadow = Shadow(color = Color.Black.copy(alpha = 0.18f), offset = Offset(0f, 1f), blurRadius = subtitleShadowBlurPx),
                )
            VibraAutoDjBlurCrossfade(
                targetState = subtitleState,
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.CenterStart,
                maxBlur = VibraRevealTokens.SubtleBlur,
                drift = VibraRevealTokens.SubtleDrift,
                durationMs = VibraRevealTokens.RevealDurationMs,
            ) { state ->
                when (state) {
                    DetailHeroSubtitleState.Empty -> Unit
                    DetailHeroSubtitleState.Loading -> {
                        val skeletonAlpha = rememberSkeletonAlphaState()
                        VibraSkeletonBox(
                            alphaProvider = { skeletonAlpha.value * 0.45f },
                            shape = CircleShape,
                            modifier = Modifier.width(132.dp).height(13.dp),
                        )
                    }

                    is DetailHeroSubtitleState.Annotated -> {
                        Text(
                            text = state.text,
                            style = subStyle,
                            color = VibraNoir.Accent.copy(alpha = 0.86f),
                            textAlign = if (state.centered) TextAlign.Center else TextAlign.Start,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    is DetailHeroSubtitleState.Plain -> {
                        Text(
                            text = state.text,
                            style = subStyle,
                            color = VibraNoir.Accent.copy(alpha = 0.86f),
                            textAlign = if (state.centered) TextAlign.Center else TextAlign.Start,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        val hasActions = showActionRow && (onPlay != null || onShuffle != null || trailingHeroAction != null)
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = VibraDimens.Gutter)
                    .offset {
                        val dropPx = logoHeroDropDp().dp.toPx()
                        val t = scrollProgress()
                        IntOffset(0, lerpFloat(actionsStartY + dropPx, actionsEndY + dropPx, t).roundToInt())
                    }.graphicsLayer {
                        val t = scrollProgress()
                        alpha = (1f - t * 2.6f).coerceIn(0f, 1f)
                    },
        ) {
            VibraAutoDjBlurCrossfade(
                targetState = hasActions,
                modifier = Modifier.fillMaxWidth(),
                maxBlur = VibraRevealTokens.SubtleBlur,
                drift = VibraRevealTokens.SubtleDrift,
                durationMs = VibraRevealTokens.RevealDurationMs,
            ) { ready ->
                if (ready) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(VibraDimens.PlayShuffleGap),
                    ) {
                        if (onPlay != null) {
                            VibraGlassPillButton(
                                text = playLabel ?: stringResource(R.string.play),
                                icon = VibraIcons.Play,
                                height = actionButtonHeight,
                                iconSize = 18.dp,
                                useRealBlur = behindHeroBlurEnabled,
                                interactive = heroInteractive,
                                role = VibraGlassRole.Content,
                                shadowElevation = VibraElevation.Soft,
                                surfaceTint = accentTint,
                                onClick = onPlay,
                            )
                        }
                        if (onShuffle != null) {
                            VibraGlassIconButton(
                                icon = VibraIcons.Shuffle,
                                contentDescription = stringResource(R.string.shuffle),
                                size = actionButtonHeight,
                                iconSize = 19.dp,
                                useRealBlur = behindHeroBlurEnabled,
                                interactive = heroInteractive,
                                role = VibraGlassRole.Content,
                                shadowElevation = VibraElevation.Soft,
                                surfaceTint = accentTint,
                                onClick = onShuffle,
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        trailingHeroAction?.let { action ->
                            VibraGlassPillButton(
                                text = action.label,
                                icon = action.icon,
                                height = actionButtonHeight,
                                iconSize = 18.dp,
                                useRealBlur = behindHeroBlurEnabled,
                                enabled = action.enabled,
                                interactive = heroInteractive,
                                role = VibraGlassRole.Content,
                                shadowElevation = VibraElevation.Soft,
                                surfaceTint = accentTint,
                                onClick = action.onClick,
                            )
                        }
                    }
                }
            }
        }
    }
}

private sealed interface DetailHeroSubtitleState {
    data object Empty : DetailHeroSubtitleState

    data object Loading : DetailHeroSubtitleState

    data class Plain(
        val text: String,
        val centered: Boolean = false,
    ) : DetailHeroSubtitleState

    data class Annotated(
        val text: AnnotatedString,
        val centered: Boolean = false,
    ) : DetailHeroSubtitleState
}

@Composable
private fun MorphingMediaDetailHeader(
    viewportWidth: Dp,
    topPadding: Dp,
    baseHeroHeight: Dp,
    logoHeroDropDp: () -> Float,
    tintedBackColor: Color,
    title: String,
    titleLogo: TitleLogo?,
    hasSubtitle: Boolean,
    thumbnailUrl: String?,
    @DrawableRes fallbackIcon: Int,
    headerState: VibraCollapsibleHeaderState,
    showHeroDetails: Boolean,
    onBack: () -> Unit,
    onBackLongClick: (() -> Unit)?,
    onExpandToHero: () -> Unit,
    onMoreClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val animationsDisabled = rememberReducedMotion()
    val gutterPx = with(density) { VibraDimens.Gutter.toPx() }
    val viewportWidthPx = with(density) { viewportWidth.toPx() }
    val statusTopPx = with(density) { topPadding.toPx() }
    val titleBlurPx = with(density) { 10.dp.toPx() }

    // Structured 48 dp TopBar rail midline (statusTop + 10 dp + 24 dp = statusTop + 34 dp)
    val railTopPx = statusTopPx + with(density) { 10.dp.toPx() }
    val railCenterY = railTopPx + with(density) { (VibraDimens.TopBarButtonHeight * 0.5f).toPx() }

    val compactBtnPx = with(density) { VibraDimens.TopBarButtonHeight.toPx() }
    val minSlotGapPx = with(density) { 12.dp.toPx() }
    val coverSize = 28.dp
    val coverSizePx = with(density) { coverSize.toPx() }
    val coverGapPx = with(density) { 8.dp.toPx() }

    val actionButtonHeight = 50.dp
    val actionsStartY = statusTopPx + with(density) { (baseHeroHeight - actionButtonHeight - VibraDimens.DockGap).toPx() }
    val subtitleStartY = actionsStartY - with(density) { 28.dp.toPx() }

    val logoBitmap = titleLogo?.bitmap
    val hasLogo = titleLogo != null && logoBitmap != null
    val logoRevealState =
        animateFloatAsState(
            targetValue = if (hasLogo) 1f else 0f,
            animationSpec = tween(durationMillis = if (animationsDisabled) 0 else 480, easing = FastOutSlowInEasing),
            label = "albumLogoBlend",
        )
    val showLogoLayer by remember(logoRevealState) {
        derivedStateOf { logoRevealState.value > 0.005f }
    }
    val showTextTitleLayer by remember(logoRevealState) {
        derivedStateOf { logoRevealState.value < 0.995f }
    }

    var titleWidthPx by remember { mutableIntStateOf(0) }
    var compactTitleWidthPx by remember { mutableIntStateOf(0) }

    val titleHeroGapAboveSubtitlePx = with(density) { (if (hasSubtitle) 3.dp else 10.dp).toPx() }
    val titleAnchorBottomY = (if (hasSubtitle) subtitleStartY else actionsStartY) - titleHeroGapAboveSubtitlePx
    val titleStartX = gutterPx

    // Uniform scale across every Album & Playlist: 22 sp Bold in hero -> 14 sp in TopBar rail.
    // Compact scale lets longer titles fit cleanly; excessively long ones scroll smoothly via VibraMarquee.
    val endTitleScale = 14f / 22f
    val hasRightButton = onMoreClick != null
    val leftBoundX = gutterPx + compactBtnPx + minSlotGapPx
    val rightBoundX = viewportWidthPx - gutterPx - (if (hasRightButton) compactBtnPx + minSlotGapPx else 0f)
    val availableCenterW = (rightBoundX - leftBoundX).coerceAtLeast(64f)

    val maxScaledTitleW = (availableCenterW - coverSizePx - coverGapPx).coerceAtLeast(48f)
    val maxUnscaledTitleW =
        minOf(
            (viewportWidth - VibraDimens.Gutter * 2).coerceAtLeast(160.dp),
            with(density) { (maxScaledTitleW / endTitleScale).toDp() }.coerceAtLeast(120.dp),
        )
    val scaledTitleW =
        if (hasLogo) {
            compactTitleWidthPx.toFloat().coerceAtMost(maxScaledTitleW)
        } else {
            (titleWidthPx * endTitleScale).coerceAtMost(maxScaledTitleW)
        }
    val collapsedGroupW = coverSizePx + coverGapPx + scaledTitleW
    val maxGroupX = (rightBoundX - collapsedGroupW).coerceAtLeast(leftBoundX)
    val coverEndX = ((viewportWidthPx - collapsedGroupW) * 0.5f).coerceIn(leftBoundX, maxGroupX)
    val coverEndY = railCenterY - coverSizePx * 0.5f

    val scrollProgress: () -> Float = { if (showHeroDetails) headerState.progress.coerceIn(0f, 1f) else 1f }
    val topBarInteractive by remember(headerState, showHeroDetails) {
        derivedStateOf { showHeroDetails && headerState.progress > 0.5f }
    }
    val coverShape = app.vibra.ui.theme.adaptiveRoundedCornerShape(8.dp)

    Box(modifier = modifier.fillMaxWidth()) {
        val topEdgeBlur = rememberQuantizedEdgeBlur(scrollProgress)
        // Masked hardware top edge blur + smooth fade matching the cover-tinted Noir background
        VibraEdgeFade(
            edge = EdgePosition.Top,
            height = topPadding + VibraBlurTokens.TopEdgeFadeReach,
            backColor = tintedBackColor,
            visibilityAlpha = scrollProgress,
        )

        // Slot 1 (Left): `< Back` glass pill collapsing smoothly into a 48 dp `[<]` circle on scroll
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

        // Slot 3 (Right): `⋯` 48 dp glass circle anchored on the TopBar rail
        if (onMoreClick != null) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset {
                            IntOffset((-gutterPx).roundToInt(), railTopPx.roundToInt())
                        },
            ) {
                ProvideVibraBlurStack(addedBlur = topEdgeBlur, backgroundColor = tintedBackColor) {
                    VibraGlassIconButton(
                        icon = VibraIcons.MenuDots,
                        contentDescription = stringResource(R.string.vibra_more),
                        onClick = onMoreClick,
                        size = VibraDimens.TopBarButtonHeight,
                        iconSize = 20.dp,
                        useRealBlur = true,
                    )
                }
            }
        }

        // Slot 2a (Center Mini-Cover): 28 dp rounded cover arriving smoothly beside morphed title
        if (title.isNotEmpty()) {
            Box(
                modifier =
                    Modifier
                        .size(coverSize)
                        .graphicsLayer {
                            val t = scrollProgress()
                            val reveal = ((t - 0.35f) / 0.65f).coerceIn(0f, 1f)
                            translationX = coverEndX
                            translationY = coverEndY + (1f - reveal) * 10.dp.toPx()
                            val s = lerpFloat(1.14f, 1f, reveal)
                            scaleX = s
                            scaleY = s
                            alpha = if (scaledTitleW > 0f) reveal else 0f
                        }.clip(coverShape)
                        .border(0.75.dp, VibraNoir.SurfaceStroke, coverShape)
                        .then(
                            if (topBarInteractive) {
                                Modifier.clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = onExpandToHero,
                                )
                            } else {
                                Modifier
                            },
                        ),
            ) {
                VibraArtwork(
                    url = thumbnailUrl,
                    shape = coverShape,
                    sizePx = SmallArtworkPx,
                    fallbackIcon = fallbackIcon,
                    participateInExpansionFlight = false,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            val realBlur = rememberRealBlurEnabled()
            val titleBlurBleed = if (realBlur) blurBleedFor(10.dp) else 0.dp

            // Hero Album Logo — centered above subtitle/actions, enters with Auto DJ blur-dissolve
            if (logoBitmap != null && showLogoLayer) {
                val aspect = titleLogo.aspect.coerceIn(0.45f, 6f)
                val maxLogoHeightPx = with(density) { 74.dp.toPx() }
                val maxLogoWidthPx = (viewportWidthPx * 0.74f).coerceAtMost(with(density) { 276.dp.toPx() })
                val logoH = minOf(maxLogoWidthPx / aspect, maxLogoHeightPx).roundToInt().coerceAtLeast(1)
                val logoW = (logoH * aspect).roundToInt().coerceAtLeast(1)
                val logoStartX = (viewportWidthPx - logoW) * 0.5f
                val logoBottomGapPx = with(density) { (if (hasSubtitle) 6.dp else 10.dp).toPx() }
                val logoStartY = (if (hasSubtitle) subtitleStartY else actionsStartY) - logoBottomGapPx - logoH

                Image(
                    bitmap = logoBitmap,
                    contentDescription = title,
                    contentScale = ContentScale.Fit,
                    modifier =
                        Modifier
                            .layout { measurable, _ ->
                                val placeable = measurable.measure(Constraints.fixed(logoW, logoH))
                                layout(logoW, logoH) { placeable.place(0, 0) }
                            }.vibraUnboundedBlurLayer(bleed = titleBlurBleed) {
                                val t = scrollProgress()
                                val scrollFade = (1f - t * 3.4f).coerceIn(0f, 1f)
                                val enter = logoRevealState.value
                                val dropPx = logoHeroDropDp().dp.toPx()
                                transformOrigin = TransformOrigin(0.5f, 0.5f)
                                translationX = logoStartX
                                translationY = logoStartY + dropPx + (1f - enter) * 10.dp.toPx() - t * 24.dp.toPx()
                                val s = lerpFloat(0.955f, 1f, enter) * lerpFloat(1f, 0.85f, t)
                                scaleX = s
                                scaleY = s
                                alpha = enter * scrollFade
                                renderEffect =
                                    if (realBlur && enter < 0.995f) cachedDetailBlurEffect((1f - enter) * titleBlurPx) else null
                            },
                )
            }

            // Slot 2b (Morphing Title): uniform 22 sp Bold hero -> 14 sp beside mini-cover,
            // left-aligned when no album logo; blur-dissolves out smoothly if album logo arrives.
            if (showTextTitleLayer) {
                val titleShadowBlurPx = with(density) { 6.dp.toPx() }.coerceAtMost(20f)
                Box(
                    modifier =
                        Modifier
                            .widthIn(max = maxUnscaledTitleW)
                            .onSizeChanged {
                                if (titleWidthPx != it.width) titleWidthPx = it.width
                            }.graphicsLayer {
                                clip = false
                                val t = scrollProgress()
                                val outFactor = logoRevealState.value * (1f - t)
                                val dropPx = logoHeroDropDp().dp.toPx()
                                // Compute from measured draw-phase size so frame 1 never jumps.
                                val measuredW = size.width
                                val measuredH = size.height
                                val liveScaledW = (measuredW * endTitleScale).coerceAtMost(maxScaledTitleW)
                                val liveGroupW = coverSizePx + coverGapPx + liveScaledW
                                val liveMaxGroupX = (rightBoundX - liveGroupW).coerceAtLeast(leftBoundX)
                                val liveCoverEndX = ((viewportWidthPx - liveGroupW) * 0.5f).coerceIn(leftBoundX, liveMaxGroupX)
                                val liveTitleEndX = liveCoverEndX + coverSizePx + coverGapPx
                                val liveTitleStartY = titleAnchorBottomY + dropPx - measuredH
                                val liveTitleEndY = railCenterY - measuredH * 0.5f
                                transformOrigin = TransformOrigin(0f, 0.5f)
                                translationX = lerpFloat(titleStartX, liveTitleEndX, t)
                                translationY = lerpFloat(liveTitleStartY, liveTitleEndY, t) - outFactor * 10.dp.toPx()
                                val s = lerpFloat(1f, endTitleScale, t) * (1f - 0.035f * outFactor)
                                scaleX = s
                                scaleY = s
                                alpha = (1f - outFactor).coerceIn(0f, 1f)
                            }.then(
                                if (topBarInteractive && !hasLogo) {
                                    Modifier.clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = onExpandToHero,
                                    )
                                } else {
                                    Modifier
                                },
                            ).semantics { heading() },
                ) {
                    Box(
                        modifier =
                            Modifier.vibraUnboundedBlurLayer(bleed = titleBlurBleed) {
                                val outFactor = logoRevealState.value * (1f - scrollProgress())
                                renderEffect =
                                    if (realBlur && outFactor > 0.005f) cachedDetailBlurEffect(outFactor * titleBlurPx) else null
                            },
                    ) {
                    VibraAutoDjBlurCrossfade(
                        targetState = title,
                        maxBlur = VibraRevealTokens.SubtleBlur,
                        drift = VibraRevealTokens.SubtleDrift,
                        durationMs = VibraRevealTokens.RevealDurationMs,
                    ) { shownTitle ->
                        VibraMarquee(
                            text = shownTitle,
                            style =
                                MaterialTheme.typography.headlineMedium.copy(
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Bold,
                                    lineHeight = 26.sp,
                                    shadow = Shadow(color = Color.Black.copy(alpha = 0.22f), offset = Offset(0f, 1f), blurRadius = titleShadowBlurPx),
                                ),
                            color = VibraNoir.Accent,
                        )
                    }
                    }
                }
            }

            // Compact TopBar title layer when album logo owns the hero (glides cleanly into rail on scroll)
            if (showLogoLayer) {
                VibraMarquee(
                    text = title,
                    paused = { scrollProgress() < 0.35f },
                    style =
                        MaterialTheme.typography.titleMedium.copy(
                            fontSize = 14.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                    color = VibraNoir.Accent,
                    modifier =
                        Modifier
                            .widthIn(max = with(density) { maxScaledTitleW.toDp() })
                            .onSizeChanged {
                                if (compactTitleWidthPx != it.width) compactTitleWidthPx = it.width
                            }.graphicsLayer {
                                val t = scrollProgress()
                                val reveal = ((t - 0.35f) / 0.65f).coerceIn(0f, 1f)
                                val liveTitleW = size.width.coerceAtMost(maxScaledTitleW)
                                val liveGroupW = coverSizePx + coverGapPx + liveTitleW
                                val liveMaxGroupX = (rightBoundX - liveGroupW).coerceAtLeast(leftBoundX)
                                val liveCoverEndX = ((viewportWidthPx - liveGroupW) * 0.5f).coerceIn(leftBoundX, liveMaxGroupX)
                                translationX = liveCoverEndX + coverSizePx + coverGapPx
                                translationY = (railCenterY - size.height * 0.5f) + (1f - reveal) * 10.dp.toPx()
                                alpha = reveal * logoRevealState.value
                            }.then(
                                if (topBarInteractive && hasLogo) {
                                    Modifier.clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = onExpandToHero,
                                    )
                                } else {
                                    Modifier
                                },
                            ).semantics { heading() },
                )
            }
        }
    }
}

@Composable
private fun DetailSelectionTopBar(
    topPadding: Dp,
    tintedBackColor: Color,
    mode: MediaDetailTopBarMode.Selection,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxWidth()) {
        VibraEdgeFade(
            edge = EdgePosition.Top,
            height = topPadding + VibraBlurTokens.TopEdgeFadeReach,
            backColor = tintedBackColor,
        )
        ProvideVibraBlurStack(addedBlur = VibraBlurTokens.EdgeFadeBlur, backgroundColor = tintedBackColor) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = VibraDimens.Gutter, vertical = 10.dp)
                    .height(VibraDimens.TopBarButtonHeight),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            VibraGlassIconButton(
                icon = VibraIcons.Close,
                contentDescription = stringResource(android.R.string.cancel),
                onClick = mode.onClose,
                size = VibraDimens.TopBarButtonHeight,
                iconSize = 20.dp,
                useRealBlur = true,
            )
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier =
                        Modifier
                            .height(38.dp)
                            .vibraGlassSurface(shape = CircleShape, blurRadius = VibraBlurTokens.SurfaceBlur)
                            .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = pluralStringResource(R.plurals.n_song, mode.selectedCount, mode.selectedCount),
                        style =
                            MaterialTheme.typography.titleSmall.copy(
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFeatureSettings = "tnum",
                            ),
                        color = VibraNoir.Accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (mode.extraIconRes != null && mode.onExtraClick != null) {
                VibraGlassIconButton(
                    icon = mode.extraIconRes,
                    contentDescription = mode.extraContentDescription.orEmpty(),
                    onClick = mode.onExtraClick,
                    size = VibraDimens.TopBarButtonHeight,
                    iconSize = 20.dp,
                    useRealBlur = true,
                )
            }
            VibraGlassIconButton(
                icon = if (mode.allSelected) VibraIcons.CloseSquare else VibraIcons.Checklist,
                contentDescription = stringResource(R.string.select),
                onClick = mode.onToggleSelectAll,
                size = VibraDimens.TopBarButtonHeight,
                iconSize = 20.dp,
                useRealBlur = true,
            )
            VibraGlassIconButton(
                icon = VibraIcons.MenuDots,
                contentDescription = stringResource(R.string.vibra_more),
                onClick = mode.onMenuClick,
                size = VibraDimens.TopBarButtonHeight,
                iconSize = 20.dp,
                useRealBlur = true,
            )
        }
        }
    }
}

@Composable
private fun DetailSearchTopBar(
    topPadding: Dp,
    tintedBackColor: Color,
    mode: MediaDetailTopBarMode.Search,
    modifier: Modifier = Modifier,
) {
    val searchPlaceholder = stringResource(R.string.search)
    Box(modifier = modifier.fillMaxWidth()) {
        VibraEdgeFade(
            edge = EdgePosition.Top,
            height = topPadding + VibraBlurTokens.TopEdgeFadeReach,
            backColor = tintedBackColor,
        )
        ProvideVibraBlurStack(addedBlur = VibraBlurTokens.EdgeFadeBlur, backgroundColor = tintedBackColor) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = VibraDimens.Gutter, vertical = 10.dp)
                    .height(VibraDimens.TopBarButtonHeight),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            VibraGlassIconButton(
                icon = VibraIcons.Close,
                contentDescription = stringResource(android.R.string.cancel),
                onClick = mode.onClose,
                size = VibraDimens.TopBarButtonHeight,
                iconSize = 20.dp,
                useRealBlur = true,
            )
            Row(
                modifier =
                    Modifier
                        .weight(1f)
                        .height(VibraDimens.TopBarButtonHeight)
                        .vibraGlassSurface(shape = CircleShape, blurRadius = VibraBlurTokens.SurfaceBlur)
                        .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    painter = painterResource(VibraIcons.Search),
                    contentDescription = null,
                    tint = VibraNoir.Secondary,
                    modifier = Modifier.size(18.dp),
                )
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (mode.query.text.isEmpty()) {
                        Text(
                            text = searchPlaceholder,
                            style = MaterialTheme.typography.bodyLarge,
                            color = VibraNoir.Secondary,
                            maxLines = 1,
                        )
                    }
                    BasicTextField(
                        value = mode.query,
                        onValueChange = mode.onQueryChange,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = VibraNoir.Accent),
                        cursorBrush = SolidColor(VibraNoir.Accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .focusRequester(mode.focusRequester)
                                .semantics { contentDescription = searchPlaceholder },
                    )
                }
                if (mode.query.text.isNotEmpty()) {
                    Icon(
                        painter = painterResource(VibraIcons.CloseCircle),
                        contentDescription = stringResource(android.R.string.cancel),
                        tint = VibraNoir.Secondary,
                        modifier =
                            Modifier
                                .size(20.dp)
                                .clickable(role = Role.Button) { mode.onQueryChange(TextFieldValue()) },
                    )
                }
            }
        }
        }
    }
}

private fun lerpFloat(
    start: Float,
    end: Float,
    fraction: Float,
): Float = start + (end - start) * fraction
