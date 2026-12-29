/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.vibra.ui.browse

import android.net.Uri
import android.widget.Toast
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.graphics.shapes.RoundedPolygon
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.ui.components.EdgePosition
import app.vibra.ui.components.GroupedItemPosition
import app.vibra.ui.components.LocalVibraHazeState
import app.vibra.ui.components.LocalVibraSharedBlur
import app.vibra.ui.components.LocalVibraToastHost
import app.vibra.ui.components.MediaCardKind
import app.vibra.ui.components.ProvideVibraBlurStack
import app.vibra.ui.components.VibraBlurRegion
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.VibraCollapsibleGlassPillButton
import app.vibra.ui.components.VibraEdgeFade
import app.vibra.ui.components.VibraMarquee
import app.vibra.ui.components.VibraSectionHeader
import app.vibra.ui.components.VibraSharedBlurLayer
import app.vibra.ui.components.VibraSkeletonBox
import app.vibra.ui.components.rememberQuantizedEdgeBlur
import app.vibra.ui.components.rememberScreenHazeSource
import app.vibra.ui.components.rememberSkeletonAlphaState
import app.vibra.ui.components.rememberVibraCollapsibleHeaderState
import app.vibra.ui.components.rememberVibraSharedBlurLayer
import app.vibra.ui.components.vibraCollapsibleHeaderPointerWatcher
import app.vibra.ui.components.vibraCollapsibleHeaderSpacer
import app.vibra.ui.components.vibraSharedBlurSource
import app.vibra.ui.detail.DetailTrackLeading
import app.vibra.ui.detail.DetailTrackOpticalInset
import app.vibra.ui.detail.VibraDetailTrackRow
import app.vibra.ui.detail.VibraMediaDetailFormat
import app.vibra.ui.detail.VibraRevealTokens
import app.vibra.ui.detail.vibraBlurRevealOnChange
import app.vibra.ui.home.HomeAlbumCarouselSection
import app.vibra.ui.home.HomeBentoOnePlusTwo
import app.vibra.ui.home.HomeBlock
import app.vibra.ui.home.HomeCardModel
import app.vibra.ui.home.HomeItemTarget
import app.vibra.ui.home.HomeMediaCard
import app.vibra.ui.home.HomeThreeColGrid
import app.vibra.ui.home.ThreeColVariant
import app.vibra.ui.home.toImmutableItems
import app.vibra.ui.mood.MoodHeroAtmosphere
import app.vibra.ui.mood.MoodOrganicShape
import app.vibra.ui.mood.MoodPlayMorphButton
import app.vibra.ui.navigation.VibraItemActions
import app.vibra.ui.navigation.rememberVibraItemActions
import app.vibra.ui.theme.LocalVibraContentSurfaceTint
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraEmotionalShapes
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme
import kotlin.math.roundToInt
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.innertube.pages.BrowseResult
import moe.rukamori.archivetune.innertube.pages.MoodAndGenres
import moe.rukamori.archivetune.ui.screens.Screens
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.viewmodels.YouTubeBrowseViewModel

private const val YouTubeBrowseSongsPreviewCount = 6

/** Navigation route for a YouTube Music mood/genre category carrying its stripe colour. */
fun youtubeBrowseRoute(item: MoodAndGenres.Item): String {
    val encodedBrowseId = Uri.encode(item.endpoint.browseId)
    val params = item.endpoint.params
    return if (params.isNullOrBlank()) {
        "youtube_browse/$encodedBrowseId?color=${item.stripeColor}"
    } else {
        "youtube_browse/$encodedBrowseId?params=${Uri.encode(params)}&color=${item.stripeColor}"
    }
}

/**
 * 120 Hz Noir Moderno mood/genre browse screen aligned 1:1 with `VibraMoodScreen`:
 * - Pure-GPU `MoodHeroAtmosphere` + `MoodOrganicShape` hero (zero `MaterialTheme.colorScheme` leaks).
 * - Single-pass `VibraSharedBlurLayer` (backdrop frozen on scroll + `TopStrip(200.dp)` chrome throttled to 32 ms).
 * - 3-slot morphing TopBar (`< Back` -> `[<]` · `28 dp` mini-shape + title · Radio `MoodPlayMorphButton`).
 * - Single flat `LazyColumn` of Noir track rows, 1+2 Bento playlists, carousels, and circular artists.
 */
@Composable
fun VibraYouTubeBrowseScreen(
    navController: NavController,
    modifier: Modifier = Modifier,
    viewModel: YouTubeBrowseViewModel = hiltViewModel(),
) {
    val playerConnection = LocalPlayerConnection.current ?: return
    val actions = rememberVibraItemActions(navController)
    val result by viewModel.result.collectAsStateWithLifecycle()
    val startingRadio by viewModel.startingRadio.collectAsStateWithLifecycle()
    val failed by viewModel.failed.collectAsStateWithLifecycle()
    val mediaMetadata by playerConnection.mediaMetadata.collectAsStateWithLifecycle()
    val isPlaying by playerConnection.isPlaying.collectAsStateWithLifecycle()
    val activeQueueTitle by playerConnection.queueTitle.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val resources = LocalResources.current
    val toastHost = LocalVibraToastHost.current
    val listState = rememberLazyListState()
    val expandedSections = remember { mutableStateMapOf<String, Boolean>() }

    val title = result?.title.orEmpty()
    val polygon = remember(title) { VibraEmotionalShapes.moodPolygon(title) }
    val tone =
        remember(title, viewModel.stripeColor) {
            VibraEmotionalShapes.moodTone(title)
                ?: viewModel.stripeColor?.let { VibraEmotionalShapes.moodTone(Color(it)) }
        }
    val baseColor = tone?.middle ?: NeutralYouTubeBrowseBase
    val highlightColor = tone?.bright ?: NeutralYouTubeBrowseHighlight

    val sections = result?.items.orEmpty()
    val hasRadio = remember(sections) { sections.any { section -> section.items.any { it.feedsRadio } } }
    val isRadioPlaying = title.isNotBlank() && activeQueueTitle == title && isPlaying

    LaunchedEffect(failed) {
        if (failed) {
            val message = resources.getString(R.string.vibra_browse_failed)
            if (toastHost != null) {
                toastHost.show(text = message)
            } else {
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
            if (!navController.popBackStack(Screens.Home.route, inclusive = false)) {
                navController.navigateUp()
            }
        }
    }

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

    val onRadioClick: () -> Unit =
        remember(viewModel, playerConnection, context, resources, toastHost) {
            {
                viewModel.startRadio(playerConnection) {
                    val msg = resources.getString(R.string.vibra_for_you_unavailable)
                    if (toastHost != null) {
                        toastHost.show(text = msg)
                    } else {
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

    val backColor = VibraTheme.colors.back
    val topPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottomPadding = LocalPlayerAwareWindowInsets.current.asPaddingValues().calculateBottomPadding()

    val scrollFeedHaze = rememberScreenHazeSource()
    val backdropBlur = rememberVibraSharedBlurLayer("YouTubeBrowseBackdrop")
    val screenChromeBlur =
        rememberVibraSharedBlurLayer(
            "YouTubeBrowseChrome",
            region = VibraBlurRegion.TopStrip(200.dp),
            minCaptureIntervalMs = 32L,
        )

    CompositionLocalProvider(LocalVibraHazeState provides scrollFeedHaze) {
        BoxWithConstraints(
            modifier =
                modifier
                    .fillMaxSize()
                    .background(backColor),
        ) {
            val viewportWidth = maxWidth
            val heroContentHeight = (maxHeight * 0.30f).coerceIn(220.dp, 280.dp)
            val headerHeight = heroContentHeight + topPadding
            val compactHeight = 76.dp
            val morphDistance = (heroContentHeight - compactHeight).coerceAtLeast(120.dp)
            val headerState =
                rememberVibraCollapsibleHeaderState(
                    listState = listState,
                    morphDistance = morphDistance,
                )
            val scrollProgress = remember(headerState) { { headerState.progress.coerceIn(0f, 1f) } }
            val zeroPull: () -> Float = remember { { 0f } }

            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .vibraCollapsibleHeaderPointerWatcher(headerState),
            ) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .vibraSharedBlurSource(screenChromeBlur),
                ) {
                    // Layer 0: GPU-only atmosphere + organic shape (frozen early on scroll)
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .zIndex(0f)
                                .vibraSharedBlurSource(
                                    layer = backdropBlur,
                                    frozen = { headerState.progress >= 0.55f },
                                ),
                    ) {
                        MoodHeroAtmosphere(
                            baseColor = baseColor,
                            highlightColor = highlightColor,
                            heroHeight = headerHeight + 72.dp,
                            scrollProgress = scrollProgress,
                            pullProgress = zeroPull,
                            backColor = backColor,
                            modifier = Modifier.align(Alignment.TopCenter),
                        )

                        val heroShapeSize = (viewportWidth * 0.54f).coerceIn(192.dp, 248.dp)
                        MoodOrganicShape(
                            polygon = polygon,
                            baseColor = baseColor,
                            highlightColor = highlightColor,
                            modifier =
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = topPadding + 14.dp)
                                    .offset(x = 34.dp)
                                    .size(heroShapeSize)
                                    .graphicsLayer {
                                        val t = scrollProgress()
                                        translationY = -t * 54.dp.toPx()
                                        val s = 1f - t * 0.24f
                                        scaleX = s
                                        scaleY = s
                                        rotationZ = t * 14f
                                        alpha = (1f - t * 1.45f).coerceIn(0f, 1f) * 0.92f
                                    },
                        )
                    }

                    // Layer 1: Single flat LazyColumn feed
                    CompositionLocalProvider(
                        LocalVibraSharedBlur provides backdropBlur,
                        LocalVibraContentSurfaceTint provides baseColor,
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .zIndex(1f),
                        ) {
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
                                        .nestedScroll(headerState.nestedScrollConnection)
                                        .vibraBlurRevealOnChange(
                                            triggerKey = result == null,
                                            maxBlur = VibraRevealTokens.CrossfadeBlur,
                                            drift = VibraRevealTokens.DefaultDrift,
                                            durationMs = VibraRevealTokens.CrossfadeDurationMs,
                                        ),
                            ) {
                                item(key = "yt_browse_hero_spacer", contentType = "hero_spacer") {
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

                                if (result == null) {
                                    item(key = "yt_browse_skeleton", contentType = "skeleton") {
                                        YouTubeBrowseSkeleton(
                                            modifier = Modifier.padding(horizontal = VibraDimens.Gutter),
                                        )
                                    }
                                } else {
                                    youTubeBrowseSections(
                                        sections = sections,
                                        expandedSections = expandedSections,
                                        activeSongId = mediaMetadata?.id,
                                        isPlaying = isPlaying,
                                        actions = actions,
                                        onTargetClick = handleTargetClick,
                                        onTargetLongClick = handleTargetLongClick,
                                    )
                                }
                            }
                        }
                    }
                }

                // Layer 2: 3-slot Morphing TopBar
                CompositionLocalProvider(LocalVibraSharedBlur provides screenChromeBlur) {
                    MorphingYouTubeBrowseHeader(
                        title = title,
                        polygon = polygon,
                        baseColor = baseColor,
                        highlightColor = highlightColor,
                        viewportWidth = viewportWidth,
                        heroContentHeight = heroContentHeight,
                        topPadding = topPadding,
                        backColor = backColor,
                        backdropBlur = backdropBlur,
                        screenChromeBlur = screenChromeBlur,
                        scrollProgress = scrollProgress,
                        isLoading = result == null,
                        hasRadio = hasRadio,
                        isRadioPlaying = isRadioPlaying,
                        isStartingRadio = startingRadio,
                        onBack = navController::navigateUp,
                        onBackLongClick = navController::backToMain,
                        onExpandToHero = { headerState.expandToHero() },
                        onRadioClick = onRadioClick,
                        modifier = Modifier.align(Alignment.TopCenter).zIndex(2f),
                    )
                }
            }
        }
    }
}

private fun LazyListScope.youTubeBrowseSections(
    sections: List<BrowseResult.Item>,
    expandedSections: MutableMap<String, Boolean>,
    activeSongId: String?,
    isPlaying: Boolean,
    actions: VibraItemActions,
    onTargetClick: (HomeItemTarget) -> Unit,
    onTargetLongClick: (HomeItemTarget) -> Unit,
) {
    var bentoPlaced = false
    sections.forEachIndexed { sectionIndex, section ->
        val items = section.items.distinctBy { it.id }
        if (items.isEmpty()) return@forEachIndexed

        val key = "yt_browse_$sectionIndex"
        val songs = items.filterIsInstance<SongItem>()
        val isAllSongs = songs.size == items.size
        val isAllArtists = items.all { it is ArtistItem }

        when {
            isAllSongs -> {
                val isExpanded = expandedSections[key] == true
                val visibleSongs = if (isExpanded) songs else songs.take(YouTubeBrowseSongsPreviewCount)
                val canToggle = songs.size > YouTubeBrowseSongsPreviewCount
                if (!section.title.isNullOrBlank() || canToggle) {
                    item(key = "${key}_header", contentType = "section_header") {
                        VibraSectionHeader(
                            title = section.title ?: stringResource(R.string.songs),
                            actionLabel =
                                if (canToggle) {
                                    if (isExpanded) {
                                        stringResource(R.string.vibra_show_less)
                                    } else {
                                        stringResource(R.string.vibra_show_all, songs.size)
                                    }
                                } else {
                                    null
                                },
                            onActionClick =
                                if (canToggle) {
                                    { expandedSections[key] = !isExpanded }
                                } else {
                                    null
                                },
                            modifier =
                                Modifier
                                    .padding(horizontal = VibraDimens.Gutter)
                                    .padding(top = 4.dp, bottom = 8.dp),
                        )
                    }
                }
                itemsIndexed(
                    items = visibleSongs,
                    key = { _, song -> "${key}_song_${song.id}" },
                    contentType = { _, _ -> "browse_song_row" },
                ) { index, song ->
                    val position =
                        when {
                            visibleSongs.size == 1 -> GroupedItemPosition.Single
                            index == 0 -> GroupedItemPosition.First
                            index == visibleSongs.lastIndex -> GroupedItemPosition.Last
                            else -> GroupedItemPosition.Middle
                        }
                    Box(modifier = Modifier.padding(horizontal = VibraDimens.Gutter)) {
                        VibraDetailTrackRow(
                            title = song.title,
                            subtitle = song.artists.joinToString { it.name }.ifBlank { song.album?.name.orEmpty() },
                            leading = DetailTrackLeading.Thumbnail(song.thumbnail),
                            position = position,
                            songId = song.id,
                            durationText = VibraMediaDetailFormat.formatTrackDuration(song.duration),
                            isExplicit = song.explicit,
                            isActive = song.id == activeSongId,
                            isPlaying = isPlaying,
                            onClick = { actions.open(song) },
                            onLongClick = { actions.showMenu(song) },
                        )
                    }
                }
                item(key = "${key}_spacer", contentType = "section_spacer") {
                    Spacer(Modifier.height(VibraDimens.HomeSectionGap))
                }
            }

            isAllArtists -> {
                if (!section.title.isNullOrBlank()) {
                    item(key = "${key}_header", contentType = "section_header") {
                        VibraSectionHeader(
                            title = section.title.orEmpty(),
                            modifier =
                                Modifier
                                    .padding(horizontal = VibraDimens.Gutter)
                                    .padding(bottom = 10.dp),
                        )
                    }
                }
                item(key = "${key}_artists", contentType = "artists_grid") {
                    val artistCards = remember(items) { items.map { it.toHomeCardModel() }.toImmutableItems() }
                    val block =
                        remember(artistCards, key) {
                            HomeBlock.ThreeColGrid(
                                key = key,
                                items = artistCards,
                                variant = ThreeColVariant.ARTISTS,
                            )
                        }
                    HomeThreeColGrid(
                        block = block,
                        showSectionTitles = false,
                        onItemClick = onTargetClick,
                        onItemLongClick = onTargetLongClick,
                        onBrowse = {},
                        modifier =
                            Modifier
                                .padding(horizontal = VibraDimens.Gutter)
                                .padding(bottom = VibraDimens.HomeSectionGap),
                    )
                }
            }

            !bentoPlaced && items.size >= 3 -> {
                bentoPlaced = true
                if (!section.title.isNullOrBlank()) {
                    item(key = "${key}_header", contentType = "section_header") {
                        VibraSectionHeader(
                            title = section.title.orEmpty(),
                            modifier =
                                Modifier
                                    .padding(horizontal = VibraDimens.Gutter)
                                    .padding(bottom = 10.dp),
                        )
                    }
                }
                item(key = "${key}_bento", contentType = "bento_block") {
                    val cards = remember(items) { items.take(3).map { it.toHomeCardModel() } }
                    val bento =
                        remember(cards, key) {
                            HomeBlock.BentoOnePlusTwo(
                                key = "${key}_bento",
                                lead = cards[0],
                                secondaryTop = cards[1],
                                secondaryBottom = cards[2],
                            )
                        }
                    HomeBentoOnePlusTwo(
                        block = bento,
                        showSectionTitles = false,
                        onItemClick = onTargetClick,
                        onItemLongClick = onTargetLongClick,
                        onBrowse = {},
                        modifier =
                            Modifier
                                .padding(horizontal = VibraDimens.Gutter)
                                .padding(bottom = VibraDimens.HomeSectionGap),
                    )
                }
                val rest = items.drop(3)
                if (rest.isNotEmpty()) {
                    item(key = "${key}_rest", contentType = "media_carousel") {
                        val mediaCards = remember(rest, actions) { rest.map { it.toHomeMediaCard(actions) } }
                        HomeAlbumCarouselSection(
                            title = stringResource(R.string.vibra_mood_section_more_playlists),
                            items = mediaCards,
                            modifier = Modifier.padding(bottom = VibraDimens.HomeSectionGap),
                        )
                    }
                }
            }

            else -> {
                item(key = "${key}_carousel", contentType = "media_carousel") {
                    val mediaCards = remember(items, actions) { items.map { it.toHomeMediaCard(actions) } }
                    val carouselTitle =
                        section.title?.takeIf { it.isNotBlank() }
                            ?: stringResource(R.string.vibra_playlists_and_albums)
                    HomeAlbumCarouselSection(
                        title = carouselTitle,
                        items = mediaCards,
                        modifier = Modifier.padding(bottom = VibraDimens.HomeSectionGap),
                    )
                }
            }
        }
    }
}

@Composable
private fun MorphingYouTubeBrowseHeader(
    title: String,
    polygon: RoundedPolygon,
    baseColor: Color,
    highlightColor: Color,
    viewportWidth: Dp,
    heroContentHeight: Dp,
    topPadding: Dp,
    backColor: Color,
    backdropBlur: VibraSharedBlurLayer,
    screenChromeBlur: VibraSharedBlurLayer,
    scrollProgress: () -> Float,
    isLoading: Boolean,
    hasRadio: Boolean,
    isRadioPlaying: Boolean,
    isStartingRadio: Boolean,
    onBack: () -> Unit,
    onBackLongClick: () -> Unit,
    onExpandToHero: () -> Unit,
    onRadioClick: () -> Unit,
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
    val miniSize = 28.dp
    val miniSizePx = with(density) { miniSize.toPx() }
    val miniGapPx = with(density) { 8.dp.toPx() }

    val playSize = 64.dp
    val playSizePx = with(density) { playSize.toPx() }
    val endPlayScale = 48f / 64f

    var titleWidthPx by remember { mutableIntStateOf(0) }
    val endTitleScale = 17f / 40f

    val leftBoundX = gutterPx + compactBtnPx + minSlotGapPx
    val rightBoundX = viewportWidthPx - gutterPx - (if (hasRadio) compactBtnPx + minSlotGapPx else 0f)
    val availableCenterW = (rightBoundX - leftBoundX).coerceAtLeast(64f)
    val maxScaledTitleW = (availableCenterW - miniSizePx - miniGapPx).coerceAtLeast(48f)
    val maxHeroTitleW =
        (viewportWidth - VibraDimens.Gutter * 2 - (if (hasRadio) playSize + 16.dp else 0.dp)).coerceAtLeast(140.dp)

    val titleStartX = gutterPx
    val titleAnchorBottomY = statusTopPx + with(density) { (heroContentHeight - 18.dp).coerceAtLeast(124.dp).toPx() }
    val playStartY = statusTopPx + with(density) { (heroContentHeight - playSize - 12.dp).coerceAtLeast(108.dp).toPx() }
    val playEndY = railCenterY - playSizePx * 0.5f

    val topBarInteractive by remember(scrollProgress) { derivedStateOf { scrollProgress() > 0.5f } }
    val topEdgeBlur = rememberQuantizedEdgeBlur(scrollProgress)

    Box(modifier = modifier.fillMaxWidth()) {
        VibraEdgeFade(
            edge = EdgePosition.Top,
            height = topPadding + VibraBlurTokens.TopEdgeFadeReach + 6.dp,
            backColor = backColor,
            visibilityAlpha = scrollProgress,
        )

        // Slot 1 (Left): `< Back` glass pill -> 48 dp `[<]`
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
                    onLongClick = onBackLongClick,
                    collapseProgress = scrollProgress,
                    expandedHeight = VibraDimens.TopBarButtonHeight,
                    compactSize = VibraDimens.TopBarButtonHeight,
                    iconSize = 18.dp,
                    useRealBlur = true,
                )
            }
        }

        // Slot 2a (Center Mini-Shape): 28 dp MoodOrganicShape revealed on scroll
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
                        val s = lerpFloat(1.16f, 1f, reveal)
                        scaleX = s
                        scaleY = s
                        alpha = if (titleWidthPx <= 0 || title.isBlank()) 0f else reveal
                    }.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        enabled = topBarInteractive,
                        onClick = onExpandToHero,
                    ),
        ) {
            MoodOrganicShape(
                polygon = polygon,
                baseColor = baseColor,
                highlightColor = highlightColor,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Slot 2b (Center Morphing Title)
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
                        translationX = lerpFloat(titleStartX, titleEndX, t)
                        translationY = lerpFloat(titleStartY, titleEndY, t)
                        val s = lerpFloat(1f, endTitleScale, t)
                        scaleX = s
                        scaleY = s
                    }.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        enabled = topBarInteractive && title.isNotBlank(),
                        onClick = onExpandToHero,
                    ).semantics { heading() },
        ) {
            if (title.isBlank() && isLoading) {
                val skeletonAlpha = rememberSkeletonAlphaState()
                VibraSkeletonBox(
                    alphaProvider = { skeletonAlpha.value * 0.48f },
                    shape = CircleShape,
                    modifier = Modifier.width(180.dp).height(34.dp),
                )
            } else if (title.isNotBlank()) {
                VibraMarquee(
                    text = title,
                    style =
                        MaterialTheme.typography.displaySmall.copy(
                            fontSize = 40.sp,
                            fontWeight = FontWeight.ExtraBold,
                            lineHeight = 44.sp,
                            letterSpacing = (-1.0).sp,
                        ),
                    color = VibraNoir.Accent,
                )
            }
        }

        // Slot 3 (Right): Radio Play CTA morphing from Hero (64 dp) -> TopBar right (48 dp)
        if (hasRadio) {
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
                            IntOffset(0, lerpFloat(playStartY, playEndY, t).roundToInt())
                        }.graphicsLayer {
                            val t = scrollProgress()
                            transformOrigin = TransformOrigin(1f, 0.5f)
                            val s = lerpFloat(1f, endPlayScale, t)
                            scaleX = s
                            scaleY = s
                        },
            ) {
                CompositionLocalProvider(
                    LocalVibraSharedBlur provides if (useChromeBlurForPlay) screenChromeBlur else backdropBlur,
                ) {
                    ProvideVibraBlurStack(addedBlur = topEdgeBlur, backgroundColor = backColor) {
                        MoodPlayMorphButton(
                            isMoodPlaying = isRadioPlaying,
                            isLoading = isStartingRadio,
                            baseColor = baseColor,
                            highlightColor = highlightColor,
                            onClick = onRadioClick,
                            size = playSize,
                            iconSize = 26.dp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun YouTubeBrowseSkeleton(modifier: Modifier = Modifier) {
    val alphaState = rememberSkeletonAlphaState()
    val alphaProvider: () -> Float = { alphaState.value }
    val radii = LocalVibraRadii.current
    val gap = VibraDimens.HomeIntraSectionGap

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        VibraSkeletonBox(
            alphaProvider = alphaProvider,
            shape = CircleShape,
            modifier = Modifier.padding(top = 4.dp).width(140.dp).height(22.dp),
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
                    VibraSkeletonBox(alphaProvider, Modifier.size(44.dp), radii.glassThumbShape)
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
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            VibraSkeletonBox(
                alphaProvider = alphaProvider,
                shape = radii.glassCardShape,
                modifier = Modifier.weight(2f).aspectRatio(1f),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(gap),
            ) {
                VibraSkeletonBox(alphaProvider, Modifier.fillMaxWidth().aspectRatio(1f), radii.glassCardShape)
                VibraSkeletonBox(alphaProvider, Modifier.fillMaxWidth().aspectRatio(1f), radii.glassCardShape)
            }
        }
    }
}

private fun YTItem.toHomeCardModel(): HomeCardModel =
    HomeCardModel(
        id = id,
        title = title,
        subtitle = ytItemSubtitle(this),
        artworkUrl = thumbnail,
        kind = ytItemMediaCardKind(this),
        target = HomeItemTarget.YouTube(this),
    )

private fun YTItem.toHomeMediaCard(actions: VibraItemActions): HomeMediaCard =
    HomeMediaCard(
        id = id,
        title = title,
        subtitle = ytItemSubtitle(this),
        artworkUrl = thumbnail,
        kind = ytItemMediaCardKind(this),
        onClick = { actions.open(this) },
        onLongClick = { actions.showMenu(this) },
    )

private val YTItem.feedsRadio: Boolean
    get() = this is SongItem || this is AlbumItem || this is PlaylistItem

private fun lerpFloat(
    start: Float,
    stop: Float,
    fraction: Float,
): Float = start + (stop - start) * fraction

private val NeutralYouTubeBrowseBase = Color(0xFF4A4A56)
private val NeutralYouTubeBrowseHighlight = Color(0xFF8C8C9A)
