/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.vibra.ui.mood

import android.widget.Toast
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.domain.playback.LocalPlaybackFacade
import app.vibra.mood.MoodContent
import app.vibra.mood.MoodDescriptor
import app.vibra.mood.localizedTitle
import app.vibra.mood.MoodUiState
import app.vibra.mood.MoodViewModel
import app.vibra.ui.components.EdgePosition
import app.vibra.ui.components.GroupedItemPosition
import app.vibra.ui.components.LocalVibraHazeState
import app.vibra.ui.components.LocalVibraSharedBlur
import app.vibra.ui.components.ProvideVibraBlurStack
import app.vibra.ui.components.VibraBlurRegion
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.VibraCollapsibleGlassPillButton
import app.vibra.ui.components.VibraEdgeFade
import app.vibra.ui.components.VibraMarquee
import app.vibra.ui.components.VibraMessageCard
import app.vibra.ui.components.VibraPrimaryWhiteButton
import app.vibra.ui.components.VibraSectionHeader
import app.vibra.ui.components.VibraSkeletonBox
import app.vibra.ui.components.rememberQuantizedEdgeBlur
import app.vibra.ui.components.rememberScreenHazeSource
import app.vibra.ui.components.rememberSkeletonAlphaState
import app.vibra.ui.components.rememberVibraCollapsibleHeaderState
import app.vibra.ui.components.rememberVibraElasticOverscrollState
import app.vibra.ui.components.rememberVibraSharedBlurLayer
import app.vibra.ui.components.vibraCollapsibleHeaderPointerWatcher
import app.vibra.ui.components.vibraCollapsibleHeaderSpacer
import app.vibra.ui.components.vibraElasticOverscrollPointerWatcher
import app.vibra.ui.components.vibraSharedBlurSource
import app.vibra.ui.detail.DetailTrackLeading
import app.vibra.ui.detail.DetailTrackOpticalInset
import app.vibra.ui.detail.VibraDetailTrackRow
import app.vibra.ui.detail.VibraRevealTokens
import app.vibra.ui.detail.vibraBlurRevealOnChange
import app.vibra.ui.dock.LocalVibraDockState
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.home.HomeAlbumCarouselSection
import app.vibra.ui.home.HomeBentoOnePlusTwo
import app.vibra.ui.home.HomeBlock
import app.vibra.ui.home.HomeCardModel
import app.vibra.ui.home.HomeItemTarget
import app.vibra.ui.home.HomeLayoutComposer
import app.vibra.ui.home.HomeMediaCard
import app.vibra.ui.home.HomeRhythmicGrid
import app.vibra.ui.home.HomeThreeColGrid
import app.vibra.ui.home.RhythmicVariant
import app.vibra.ui.home.ThreeColVariant
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.navigation.VibraItemActions
import app.vibra.ui.navigation.rememberVibraItemActions
import app.vibra.ui.shell.LocalMoodFlight
import app.vibra.ui.shell.LocalPageFlight
import app.vibra.ui.theme.LocalVibraContentSurfaceTint
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme
import kotlin.math.roundToInt
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.innertube.models.YTItem

private class MoodHeroBoundsHolder {
    var heroShapeBounds: Rect? = null
    var heroTitleBounds: Rect? = null
    var miniShapeBounds: Rect? = null
}

/**
 * Dedicated Mood page powered by real YouTube Music InnerTube mood chips (`FEmusic_home` + `params`):
 * - Abstract Hero built from the shared [MoodOrganicShape] + GPU-only [MoodHeroAtmosphere] (AGSL API 33+ / Canvas < 33).
 * - Sticky 3-slot TopBar (`[< Back]` -> `[<]` · `[mini-shape 28 dp + Title]` · `[MoodPlayMorphButton 48 dp]`, zero `⋯`, zero mood chips).
 * - Single flat `LazyColumn`: Quick picks (container-free [VibraDetailTrackRow]), Mood playlists (Bento 1+2),
 *   More playlists & Albums carousels, circular Artists grid, cohesive skeleton & offline/error recovery.
 * - One-shot Back launches [app.vibra.ui.shell.MoodFlightOverlay] Bézier return into the Dock Search button + bounce.
 */
@Composable
fun VibraMoodScreen(
    navController: NavController,
    viewModel: MoodViewModel = hiltViewModel(),
) {
    val descriptor = viewModel.descriptor
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val isStartingPlayback by viewModel.isStartingPlayback.collectAsStateWithLifecycle()

    val playback = LocalPlaybackFacade.current
    val activeMedia by (playback?.resolvedMediaMetadata?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(null) })
    val isPlaying by (playback?.isPlaying?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(false) })
    val activeQueueTitle by (playback?.queueTitle?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(null) })

    val isMoodQueuePlaying = viewModel.isMoodQueueActive(activeQueueTitle) && isPlaying
    val currentSongId = activeMedia?.id

    val context = LocalContext.current
    val haptics = rememberVibraHaptics()
    val reducedMotion = rememberReducedMotion()
    val moodFlight = LocalMoodFlight.current
    val pageFlight = LocalPageFlight.current
    val dockState = LocalVibraDockState.current
    val actions = rememberVibraItemActions(navController)

    val listState = rememberLazyListState()
    val boundsHolder = remember(descriptor.id) { MoodHeroBoundsHolder() }
    var isExitingBack by remember(descriptor.id) { mutableStateOf(false) }

    val backColor = VibraTheme.colors.back
    val topPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottomPadding = LocalPlayerAwareWindowInsets.current.asPaddingValues().calculateBottomPadding()

    // Single-pass shared RenderNode blur DAG (100% compliant with VibraBlurArchitectureGuardTest)
    val scrollFeedHaze = rememberScreenHazeSource()
    val backdropBlur = rememberVibraSharedBlurLayer("MoodBackdrop")
    val screenChromeBlur = rememberVibraSharedBlurLayer("MoodChrome", region = VibraBlurRegion.TopStrip(200.dp), minCaptureIntervalMs = 32L)

    val handleTargetClick: (HomeItemTarget) -> Unit =
        remember(actions) {
            { target ->
                when (target) {
                    is HomeItemTarget.YouTube -> actions.open(target.item)
                    is HomeItemTarget.Local -> actions.open(target.item)
                    is HomeItemTarget.Browse -> actions.openBrowseEndpoint(target.browseId)
                    else -> Unit
                }
            }
        }
    val handleTargetLongClick: (HomeItemTarget) -> Unit =
        remember(actions) {
            { target ->
                when (target) {
                    is HomeItemTarget.YouTube -> actions.showMenu(target.item)
                    is HomeItemTarget.Local -> actions.showMenu(target.item)
                    else -> Unit
                }
            }
        }
    val toastHost = app.vibra.ui.components.LocalVibraToastHost.current
    val moodUnavailableMsg = stringResource(R.string.vibra_for_you_unavailable)
    val onPlayMood: () -> Unit =
        remember(viewModel, playback, context, toastHost, moodUnavailableMsg) {
            {
                viewModel.onPlayMoodClick(playback) {
                    if (toastHost != null) {
                        toastHost.show(text = moodUnavailableMsg)
                    } else {
                        Toast.makeText(context, moodUnavailableMsg, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

    CompositionLocalProvider(LocalVibraHazeState provides scrollFeedHaze) {
        BoxWithConstraints(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(backColor),
        ) {
            val viewportWidth = maxWidth
            val heroContentHeight = (maxHeight * 0.34f).coerceIn(252.dp, 316.dp)
            val headerHeight = heroContentHeight + topPadding
            val compactHeight = 76.dp
            val morphDistance = (heroContentHeight - compactHeight).coerceAtLeast(150.dp)
            val headerState =
                rememberVibraCollapsibleHeaderState(
                    listState = listState,
                    morphDistance = morphDistance,
                )
            val scrollProgress: () -> Float = { headerState.progress.coerceIn(0f, 1f) }
            val elasticOverscroll =
                rememberVibraElasticOverscrollState(
                    listState = listState,
                    isHeroExpanded = { headerState.progress <= 0.001f },
                    enabled = true,
                    reducedMotion = reducedMotion,
                )
            val heroPullProgress: () -> Float =
                remember(elasticOverscroll) {
                    { elasticOverscroll.pull }
                }

            val performBack: () -> Unit = {
                if (!isExitingBack) {
                    isExitingBack = true
                    val startBounds =
                        if (headerState.progress < 0.5f) {
                            boundsHolder.heroShapeBounds ?: boundsHolder.miniShapeBounds
                        } else {
                            boundsHolder.miniShapeBounds ?: boundsHolder.heroShapeBounds
                        }
                    moodFlight?.startReturnToSearch(
                        descriptor = descriptor,
                        startBounds = startBounds,
                        reducedMotion = reducedMotion,
                        onLanded = {
                            haptics.press()
                            dockState?.triggerSearchLandingImpact()
                        },
                    )
                    navController.navigateUp()
                }
            }
            BackHandler(enabled = !isExitingBack, onBack = performBack)

            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .vibraCollapsibleHeaderPointerWatcher(headerState)
                        .vibraElasticOverscrollPointerWatcher(elasticOverscroll),
            ) {
                // Layer 0 + Layer 1 recorded ONCE into screenChromeBlur (TopStrip 200 dp) for Layer 2 TopBar
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .vibraSharedBlurSource(screenChromeBlur),
                ) {
                    // Layer 0: Abstract Mood Hero atmosphere + shared organic shape (frozen early on scroll)
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .zIndex(0f)
                                .vibraSharedBlurSource(
                                    layer = backdropBlur,
                                    frozen = {
                                        headerState.progress >= 0.55f &&
                                            !isRefreshing &&
                                            heroPullProgress() <= 0.001f
                                    },
                                ),
                    ) {
                        MoodHeroAtmosphere(
                            baseColor = descriptor.baseColor,
                            highlightColor = descriptor.highlightColor,
                            heroHeight = headerHeight + 72.dp,
                            scrollProgress = scrollProgress,
                            pullProgress = heroPullProgress,
                            backColor = backColor,
                            modifier = Modifier.align(Alignment.TopCenter),
                        )

                        // Hero Organic Shape: decorative visual anchor (destination of entry flight)
                        val heroShapeSize = (viewportWidth * 0.56f).coerceIn(200.dp, 256.dp)
                        MoodOrganicShape(
                            polygon = descriptor.polygon,
                            baseColor = descriptor.baseColor,
                            highlightColor = descriptor.highlightColor,
                            modifier =
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = topPadding + 14.dp)
                                    .offset(x = 34.dp)
                                    .size(heroShapeSize)
                                    .onGloballyPositioned { coords ->
                                        if (coords.isAttached) {
                                            val restBounds = pageFlight?.restBoundsInWindow(coords) ?: coords.boundsInWindow()
                                            boundsHolder.heroShapeBounds = restBounds
                                            moodFlight?.publishHeroTargets(
                                                moodId = descriptor.id,
                                                shapeTarget = restBounds,
                                                titleTarget = boundsHolder.heroTitleBounds,
                                            )
                                        }
                                    }.graphicsLayer {
                                        val hiddenByFlight =
                                            isExitingBack || moodFlight?.isHidingHeroShape(descriptor.id) == true
                                        if (hiddenByFlight) {
                                            alpha = 0f
                                            return@graphicsLayer
                                        }
                                        val t = scrollProgress()
                                        val pull = heroPullProgress().coerceIn(0f, 1.5f)
                                        translationY = -t * 54.dp.toPx() + pull * 16.dp.toPx()
                                        val s = (1f - t * 0.24f) * (1f + pull * 0.08f)
                                        scaleX = s
                                        scaleY = s
                                        rotationZ = t * 14f
                                        alpha = (1f - t * 1.45f).coerceIn(0f, 1f) * 0.94f
                                    },
                        )
                    }

                    // Layer 1: Single flat LazyColumn feed (pull-to-refresh is exclusive to Home)
                    CompositionLocalProvider(
                        LocalVibraSharedBlur provides backdropBlur,
                        LocalVibraContentSurfaceTint provides descriptor.baseColor,
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .zIndex(1f),
                        ) {
                            val elasticTravel =
                                Modifier
                                    .nestedScroll(elasticOverscroll.nestedScrollConnection)
                                    .graphicsLayer {
                                        val pull = elasticOverscroll.pull
                                        if (pull > 0f) {
                                            translationY = pull * app.vibra.ui.motion.VibraHeroZoom.ElasticOverscrollTravel.toPx()
                                        }
                                    }
                            LazyColumn(
                                state = listState,
                                contentPadding =
                                    PaddingValues(
                                        top = topPadding,
                                        bottom = bottomPadding + 28.dp,
                                    ),
                                modifier =
                                    Modifier
                                        .fillMaxSize()
                                        .then(elasticTravel)
                                        .nestedScroll(headerState.nestedScrollConnection)
                                        .vibraBlurRevealOnChange(
                                            triggerKey = uiState is MoodUiState.Loading,
                                            maxBlur = VibraRevealTokens.CrossfadeBlur,
                                            drift = VibraRevealTokens.DefaultDrift,
                                            durationMs = VibraRevealTokens.CrossfadeDurationMs,
                                        ),
                            ) {
                                    item(key = "mood_hero_spacer", contentType = "hero_spacer") {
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

                                    when (val state = uiState) {
                                        MoodUiState.Loading -> {
                                            item(key = "mood_skeleton", contentType = "skeleton") {
                                                MoodPageSkeleton(
                                                    modifier = Modifier.padding(horizontal = VibraDimens.Gutter),
                                                )
                                            }
                                        }

                                        is MoodUiState.Error -> {
                                            item(key = "mood_error", contentType = "error") {
                                                Box(
                                                    modifier =
                                                        Modifier
                                                            .fillMaxWidth()
                                                            .padding(horizontal = VibraDimens.Gutter, vertical = 12.dp),
                                                ) {
                                                    VibraMessageCard(
                                                        title = stringResource(R.string.vibra_mood_error_title),
                                                        body = stringResource(state.messageResId),
                                                        action = {
                                                            VibraPrimaryWhiteButton(
                                                                text = stringResource(R.string.vibra_search_retry),
                                                                onClick = viewModel::retry,
                                                            )
                                                        },
                                                    )
                                                }
                                            }
                                        }

                                        is MoodUiState.Ready -> {
                                            moodReadyContentItems(
                                                content = state.content,
                                                currentSongId = currentSongId,
                                                isPlaying = isPlaying,
                                                actions = actions,
                                                onQuickPickClick = { index -> viewModel.onQuickPickClick(index, playback) },
                                                onTargetClick = handleTargetClick,
                                                onTargetLongClick = handleTargetLongClick,
                                            )
                                        }
                                    }
                                }
                        }
                    }
                }

                // Layer 2: Sticky 3-slot Morphing TopBar sampling screenChromeBlur (Play samples backdropBlur while in Hero)
                CompositionLocalProvider(LocalVibraSharedBlur provides screenChromeBlur) {
                    MorphingMoodHeader(
                        descriptor = descriptor,
                        viewportWidth = viewportWidth,
                        heroContentHeight = heroContentHeight,
                        topPadding = topPadding,
                        backColor = backColor,
                        backdropBlur = backdropBlur,
                        screenChromeBlur = screenChromeBlur,
                        scrollProgress = scrollProgress,
                        isMoodQueuePlaying = isMoodQueuePlaying,
                        isStartingPlayback = isStartingPlayback,
                        isExitingBack = isExitingBack,
                        boundsHolder = boundsHolder,
                        onBack = performBack,
                        onExpandToHero = { headerState.expandToHero() },
                        onPlayClick = onPlayMood,
                        modifier = Modifier.align(Alignment.TopCenter).zIndex(2f),
                    )
                }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.moodReadyContentItems(
    content: MoodContent,
    currentSongId: String?,
    isPlaying: Boolean,
    actions: VibraItemActions,
    onQuickPickClick: (Int) -> Unit,
    onTargetClick: (HomeItemTarget) -> Unit,
    onTargetLongClick: (HomeItemTarget) -> Unit,
) {
    // 1. Quick picks (above the fold): container-free full-width VibraDetailTrackRow, long-press menu, zero "..."
    if (content.quickPicks.isNotEmpty()) {
        item(key = "mood_header_quick_picks", contentType = "section_header") {
            VibraSectionHeader(
                title = stringResource(R.string.vibra_home_section_quick_picks),
                modifier =
                    Modifier
                        .padding(horizontal = VibraDimens.Gutter)
                        .padding(top = 4.dp, bottom = 8.dp),
            )
        }
        itemsIndexed(
            items = content.quickPicks,
            key = { _, song -> "mood_qp_${song.id}" },
            contentType = { _, _ -> "quick_pick_row" },
        ) { index, song ->
            val position =
                when {
                    content.quickPicks.size == 1 -> GroupedItemPosition.Single
                    index == 0 -> GroupedItemPosition.First
                    index == content.quickPicks.lastIndex -> GroupedItemPosition.Last
                    else -> GroupedItemPosition.Middle
                }
            val artistSubtitle =
                remember(song.artists) {
                    song.artists.joinToString { it.name }.ifBlank { song.album?.name.orEmpty() }
                }
            val durationText = remember(song.duration) { HomeLayoutComposer.formatDurationSeconds(song.duration) }
            Box(modifier = Modifier.padding(horizontal = VibraDimens.Gutter)) {
                VibraDetailTrackRow(
                    title = song.title,
                    subtitle = artistSubtitle,
                    leading = DetailTrackLeading.Thumbnail(artworkUrl = song.thumbnail),
                    position = position,
                    songId = song.id,
                    durationText = durationText,
                    isExplicit = song.explicit,
                    isActive = song.id == currentSongId,
                    isPlaying = isPlaying,
                    onClick = { onQuickPickClick(index) },
                    onLongClick = { actions.showMenu(song) },
                )
            }
        }
        item(key = "mood_spacer_after_qp", contentType = "section_spacer") {
            Spacer(Modifier.height(VibraDimens.HomeSectionGap))
        }
    }

    // 2. Playlist del mood (featured Bento 1+2, or 1x2 / 1x1 fallback when < 3 playlists)
    if (content.featuredPlaylists.isNotEmpty()) {
        item(key = "mood_header_playlists", contentType = "section_header") {
            VibraSectionHeader(
                title = stringResource(R.string.vibra_mood_section_playlists),
                modifier =
                    Modifier
                        .padding(horizontal = VibraDimens.Gutter)
                        .padding(bottom = 10.dp),
            )
        }
        item(key = "mood_featured_bento", contentType = "bento_playlists") {
            val featured = content.featuredPlaylists
            val blockModifier =
                Modifier
                    .padding(horizontal = VibraDimens.Gutter)
                    .padding(bottom = VibraDimens.HomeSectionGap)
            if (featured.size >= 3) {
                val bentoBlock =
                    remember(featured) {
                        HomeBlock.BentoOnePlusTwo(
                            key = "mood_bento",
                            lead = featured[0],
                            secondaryTop = featured[1],
                            secondaryBottom = featured[2],
                        )
                    }
                HomeBentoOnePlusTwo(
                    block = bentoBlock,
                    showSectionTitles = false,
                    onItemClick = onTargetClick,
                    onItemLongClick = onTargetLongClick,
                    onBrowse = {},
                    modifier = blockModifier,
                )
            } else {
                val rhythmicBlock =
                    remember(featured) {
                        HomeBlock.RhythmicGrid(
                            key = "mood_featured_rhythmic",
                            items = featured,
                            variant = if (featured.size == 1) RhythmicVariant.SOLO_1X1 else RhythmicVariant.DUO_1X2,
                        )
                    }
                HomeRhythmicGrid(
                    block = rhythmicBlock,
                    showSectionTitles = false,
                    onItemClick = onTargetClick,
                    onItemLongClick = onTargetLongClick,
                    onBrowse = {},
                    modifier = blockModifier,
                )
            }
        }
    }

    // 3. Altre playlist (horizontal carousel)
    if (content.morePlaylists.isNotEmpty()) {
        item(key = "mood_more_playlists", contentType = "playlist_carousel") {
            val mediaCards =
                remember(content.morePlaylists, actions) {
                    content.morePlaylists.map { card -> card.toHomeMediaCard(actions) }
                }
            HomeAlbumCarouselSection(
                title = stringResource(R.string.vibra_mood_section_more_playlists),
                items = mediaCards,
                modifier = Modifier.padding(bottom = VibraDimens.HomeSectionGap),
            )
        }
    }

    // 4. Album (horizontal carousel)
    if (content.albums.isNotEmpty()) {
        item(key = "mood_albums", contentType = "album_carousel") {
            val mediaCards =
                remember(content.albums, actions) {
                    content.albums.map { card -> card.toHomeMediaCard(actions) }
                }
            HomeAlbumCarouselSection(
                title = stringResource(R.string.vibra_mood_section_albums),
                items = mediaCards,
                modifier = Modifier.padding(bottom = VibraDimens.HomeSectionGap),
            )
        }
    }

    // 5. Artisti (circular covers per design system)
    if (content.artists.isNotEmpty()) {
        item(key = "mood_header_artists", contentType = "section_header") {
            VibraSectionHeader(
                title = stringResource(R.string.vibra_mood_section_artists),
                modifier =
                    Modifier
                        .padding(horizontal = VibraDimens.Gutter)
                        .padding(bottom = 10.dp),
            )
        }
        item(key = "mood_artists_grid", contentType = "artists_grid") {
            val artistBlock =
                remember(content.artists) {
                    HomeBlock.ThreeColGrid(
                        key = "mood_artists",
                        items = content.artists,
                        variant = ThreeColVariant.ARTISTS,
                    )
                }
            HomeThreeColGrid(
                block = artistBlock,
                showSectionTitles = false,
                onItemClick = onTargetClick,
                onItemLongClick = onTargetLongClick,
                onBrowse = {},
                modifier = Modifier.padding(horizontal = VibraDimens.Gutter),
            )
        }
    }
}

private fun HomeCardModel.toHomeMediaCard(actions: VibraItemActions): HomeMediaCard {
    val yt: YTItem? = (target as? HomeItemTarget.YouTube)?.item
    return HomeMediaCard(
        id = id,
        title = title,
        subtitle = subtitle,
        artworkUrl = artworkUrl,
        kind = kind,
        onClick = { if (yt != null) actions.open(yt) },
        onLongClick = yt?.let { item -> { actions.showMenu(item) } },
    )
}

/**
 * Choreographed 3-slot sticky Mood Header (0 recompositions per scroll frame, DESIGN.md §6):
 * - Left: `< Back` pill (`VibraCollapsibleGlassPillButton`) collapsing smoothly into `[<]` `48 dp`.
 * - Center (revealed on scroll): `28 dp` miniature [MoodOrganicShape] + Mood Title sliding & scaling
 *   from the Hero (`42 sp ExtraBold`) to optically centered `17 sp SemiBold`.
 * - Right: [MoodPlayMorphButton] (`64 dp` Hero -> `48 dp` TopBar right, zero `⋯` button).
 */
@Composable
private fun MorphingMoodHeader(
    descriptor: MoodDescriptor,
    viewportWidth: Dp,
    heroContentHeight: Dp,
    topPadding: Dp,
    backColor: Color,
    backdropBlur: app.vibra.ui.components.VibraSharedBlurLayer,
    screenChromeBlur: app.vibra.ui.components.VibraSharedBlurLayer,
    scrollProgress: () -> Float,
    isMoodQueuePlaying: Boolean,
    isStartingPlayback: Boolean,
    isExitingBack: Boolean,
    boundsHolder: MoodHeroBoundsHolder,
    onBack: () -> Unit,
    onExpandToHero: () -> Unit,
    onPlayClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val moodFlight = LocalMoodFlight.current
    val pageFlight = LocalPageFlight.current

    val gutterPx = with(density) { VibraDimens.Gutter.toPx() }
    val viewportWidthPx = with(density) { viewportWidth.toPx() }
    val statusTopPx = with(density) { topPadding.toPx() }

    val railTopPx = statusTopPx + with(density) { 10.dp.toPx() }
    val railCenterY = railTopPx + with(density) { (VibraDimens.TopBarButtonHeight * 0.5f).toPx() }

    val compactBtnPx = with(density) { VibraDimens.TopBarButtonHeight.toPx() }
    val minSlotGapPx = with(density) { 12.dp.toPx() }
    val miniSize = 28.dp
    val miniSizePx = with(density) { miniSize.toPx() }
    val miniGapPx = with(density) { 8.dp.toPx() }

    val playSize = 64.dp
    val playSizePx = with(density) { playSize.toPx() }
    val endPlayScale = 48f / 64f

    var titleWidthPx by remember { mutableIntStateOf(0) }
    val endTitleScale = 17f / 42f

    val leftBoundX = gutterPx + compactBtnPx + minSlotGapPx
    val rightBoundX = viewportWidthPx - gutterPx - compactBtnPx - minSlotGapPx
    val availableCenterW = (rightBoundX - leftBoundX).coerceAtLeast(64f)
    val maxScaledTitleW = (availableCenterW - miniSizePx - miniGapPx).coerceAtLeast(48f)
    val maxHeroTitleW = (viewportWidth - VibraDimens.Gutter * 2 - playSize - 16.dp).coerceAtLeast(140.dp)

    val titleStartX = gutterPx
    val titleAnchorBottomY = statusTopPx + with(density) { (heroContentHeight - 20.dp).coerceAtLeast(136.dp).toPx() }
    val playStartY = statusTopPx + with(density) { (heroContentHeight - playSize - 14.dp).coerceAtLeast(116.dp).toPx() }
    val playEndY = railCenterY - playSizePx * 0.5f

    val topBarInteractive by remember(scrollProgress) {
        derivedStateOf { scrollProgress() > 0.5f }
    }
    val topEdgeBlur = rememberQuantizedEdgeBlur(scrollProgress)

    Box(modifier = modifier.fillMaxWidth()) {
        // Masked/graduated hardware top edge blur + smooth fade matching VibraTheme.colors.back
        VibraEdgeFade(
            edge = EdgePosition.Top,
            height = topPadding + VibraBlurTokens.TopEdgeFadeReach + 6.dp,
            backColor = backColor,
            visibilityAlpha = scrollProgress,
        )

        // Slot 1 (Left): `< Back` glass pill collapsing smoothly into 48 dp `[<]` circle
        Box(
            modifier =
                Modifier.offset {
                    IntOffset(gutterPx.roundToInt(), railTopPx.roundToInt())
                },
        ) {
            ProvideVibraBlurStack(addedBlur = topEdgeBlur, backgroundColor = backColor) {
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

        // Slot 2a (Center Mini-Shape): 28 dp MoodOrganicShape revealed beside morphed title on scroll
        Box(
            modifier =
                Modifier
                    .size(miniSize)
                    .graphicsLayer {
                        val t = scrollProgress()
                        val reveal = ((t - 0.35f) / 0.65f).coerceIn(0f, 1f)
                        val scaledTitleW = (titleWidthPx * endTitleScale).coerceAtMost(maxScaledTitleW)
                        val groupW = miniSizePx + miniGapPx + scaledTitleW
                        val maxGroupX = (rightBoundX - groupW).coerceAtLeast(leftBoundX)
                        val endX = ((viewportWidthPx - groupW) * 0.5f).coerceIn(leftBoundX, maxGroupX)
                        val endY = railCenterY - miniSizePx * 0.5f
                        translationX = endX
                        translationY = endY + (1f - reveal) * 10.dp.toPx()
                        val s = lerpMood(1.16f, 1f, reveal)
                        scaleX = s
                        scaleY = s
                        alpha = if (isExitingBack || titleWidthPx <= 0) 0f else reveal
                    }.onGloballyPositioned { coords ->
                        if (coords.isAttached) {
                            boundsHolder.miniShapeBounds = coords.boundsInWindow()
                        }
                    }.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        enabled = topBarInteractive,
                        onClick = onExpandToHero,
                    ),
        ) {
            MoodOrganicShape(
                polygon = descriptor.polygon,
                baseColor = descriptor.baseColor,
                highlightColor = descriptor.highlightColor,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Slot 2b (Morphing Mood Title): 42 sp ExtraBold hero -> 17 sp centered beside mini-shape
        Box(
            modifier =
                Modifier
                    .widthIn(max = maxHeroTitleW)
                    .onSizeChanged {
                        if (titleWidthPx != it.width) titleWidthPx = it.width
                    }.graphicsLayer {
                        val t = scrollProgress()
                        val measuredW = size.width
                        val measuredH = size.height
                        val scaledTitleW = (measuredW * endTitleScale).coerceAtMost(maxScaledTitleW)
                        val groupW = miniSizePx + miniGapPx + scaledTitleW
                        val maxGroupX = (rightBoundX - groupW).coerceAtLeast(leftBoundX)
                        val miniEndX = ((viewportWidthPx - groupW) * 0.5f).coerceIn(leftBoundX, maxGroupX)
                        val titleEndX = miniEndX + miniSizePx + miniGapPx
                        val titleStartY = titleAnchorBottomY - measuredH
                        val titleEndY = railCenterY - measuredH * 0.5f
                        transformOrigin = TransformOrigin(0f, 0.5f)
                        translationX = lerpMood(titleStartX, titleEndX, t)
                        translationY = lerpMood(titleStartY, titleEndY, t)
                        val s = lerpMood(1f, endTitleScale, t)
                        scaleX = s
                        scaleY = s
                        alpha = if (moodFlight?.isHidingHeroTitle(descriptor.id) == true) 0f else 1f
                    }.onGloballyPositioned { coords ->
                        if (coords.isAttached && scrollProgress() < 0.05f) {
                            val restBounds = pageFlight?.restBoundsInWindow(coords) ?: coords.boundsInWindow()
                            boundsHolder.heroTitleBounds = restBounds
                            moodFlight?.publishHeroTargets(
                                moodId = descriptor.id,
                                shapeTarget = boundsHolder.heroShapeBounds,
                                titleTarget = restBounds,
                            )
                        }
                    }.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        enabled = topBarInteractive,
                        onClick = onExpandToHero,
                    ).semantics { heading() },
        ) {
            VibraMarquee(
                text = descriptor.localizedTitle(),
                style =
                    MaterialTheme.typography.displaySmall.copy(
                        fontSize = 42.sp,
                        fontWeight = FontWeight.ExtraBold,
                        lineHeight = 46.sp,
                        letterSpacing = (-1.1).sp,
                    ),
                color = VibraNoir.Accent,
            )
        }

        // Slot 3 (Right): Mood Play button (64 dp Hero -> 48 dp TopBar right; morphs into mood-tinted cookie)
        // Samples full-height backdropBlur while in the Hero (below TopStrip 200 dp) so the organic shape
        // blurs crisply behind the glass, then switches to screenChromeBlur once inside the TopBar rail.
        val useChromeBlurForPlay by remember(scrollProgress) {
            derivedStateOf { scrollProgress() >= 0.48f }
        }
        Box(
            modifier =
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = VibraDimens.Gutter)
                    .offset {
                        val t = scrollProgress()
                        IntOffset(0, lerpMood(playStartY, playEndY, t).roundToInt())
                    }.graphicsLayer {
                        val t = scrollProgress()
                        transformOrigin = TransformOrigin(1f, 0.5f)
                        val s = lerpMood(1f, endPlayScale, t)
                        scaleX = s
                        scaleY = s
                    },
        ) {
            CompositionLocalProvider(
                LocalVibraSharedBlur provides if (useChromeBlurForPlay) screenChromeBlur else backdropBlur,
            ) {
                ProvideVibraBlurStack(addedBlur = topEdgeBlur, backgroundColor = backColor) {
                    MoodPlayMorphButton(
                        isMoodPlaying = isMoodQueuePlaying,
                        isLoading = isStartingPlayback,
                        baseColor = descriptor.baseColor,
                        highlightColor = descriptor.highlightColor,
                        onClick = onPlayClick,
                        size = playSize,
                        iconSize = 26.dp,
                    )
                }
            }
        }
    }
}

/**
 * Coherent Noir shimmer skeleton matching the exact Mood page geometry below the Hero
 * (4 container-free Quick Pick rows + 1+2 Bento + horizontal playlist row), so the Hero
 * stays rock-steady during entry flight and never jumps on load completion.
 */
@Composable
private fun MoodPageSkeleton(modifier: Modifier = Modifier) {
    val alphaState = rememberSkeletonAlphaState()
    val alphaProvider: () -> Float = { alphaState.value }
    val radii = LocalVibraRadii.current
    val gap = VibraDimens.HomeIntraSectionGap

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Quick picks section header + 4 container-free rows
        VibraSkeletonBox(
            alphaProvider = alphaProvider,
            shape = CircleShape,
            modifier = Modifier.padding(top = 4.dp).width(128.dp).height(22.dp),
        )
        Column(modifier = Modifier.fillMaxWidth()) {
            repeat(4) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(VibraDimens.RowHeight)
                            .padding(horizontal = DetailTrackOpticalInset),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    VibraSkeletonBox(
                        alphaProvider = alphaProvider,
                        shape = radii.glassThumbShape,
                        modifier = Modifier.size(44.dp),
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        VibraSkeletonBox(alphaProvider, Modifier.fillMaxWidth(0.56f).height(14.dp), CircleShape)
                        VibraSkeletonBox(alphaProvider, Modifier.fillMaxWidth(0.34f).height(11.dp), CircleShape)
                    }
                    VibraSkeletonBox(alphaProvider, Modifier.width(30.dp).height(11.dp), CircleShape)
                }
            }
        }

        Spacer(Modifier.height(4.dp))

        // Mood playlists header + 1+2 Bento skeleton
        VibraSkeletonBox(
            alphaProvider = alphaProvider,
            shape = CircleShape,
            modifier = Modifier.width(156.dp).height(22.dp),
        )
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val leftW = (maxWidth - gap) * 0.56f
            val totalH = (leftW * 1.08f).coerceIn(196.dp, 248.dp)
            val rightH = (totalH - gap) / 2f
            Row(
                modifier = Modifier.fillMaxWidth().height(totalH),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                VibraSkeletonBox(
                    alphaProvider = alphaProvider,
                    shape = radii.glassCardShape,
                    modifier = Modifier.width(leftW).height(totalH),
                )
                Column(
                    modifier = Modifier.weight(1f).height(totalH),
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    VibraSkeletonBox(
                        alphaProvider = alphaProvider,
                        shape = radii.homeSmallCardShape,
                        modifier = Modifier.fillMaxWidth().height(rightH),
                    )
                    VibraSkeletonBox(
                        alphaProvider = alphaProvider,
                        shape = radii.homeSmallCardShape,
                        modifier = Modifier.fillMaxWidth().height(rightH),
                    )
                }
            }
        }

        Spacer(Modifier.height(4.dp))

        // Secondary carousel row skeleton
        VibraSkeletonBox(
            alphaProvider = alphaProvider,
            shape = CircleShape,
            modifier = Modifier.width(120.dp).height(20.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            repeat(2) {
                VibraSkeletonBox(
                    alphaProvider = alphaProvider,
                    shape = radii.glassCardShape,
                    modifier = Modifier.weight(1f).aspectRatio(1f),
                )
            }
        }
    }
}

private fun lerpMood(
    start: Float,
    end: Float,
    fraction: Float,
): Float = start + (end - start) * fraction
