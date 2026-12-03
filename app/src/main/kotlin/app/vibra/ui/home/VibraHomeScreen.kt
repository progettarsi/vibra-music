/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, FlowPreview::class)

package app.vibra.ui.home

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.algo.home.AlgoHomePlan
import app.vibra.algo.home.AlgoHomeSection
import app.vibra.domain.playback.LocalPlaybackFacade
import app.vibra.domain.settings.rememberVibraSetting
import app.vibra.home.ForYouMixCandidate
import app.vibra.home.HomeFeedBlender
import app.vibra.home.HomeShelf
import app.vibra.home.HomeShelfItem
import app.vibra.home.HomeShelfSource
import app.vibra.ui.components.EdgePosition
import app.vibra.ui.components.LocalVibraHazeState
import app.vibra.ui.components.LocalVibraSharedBlur
import app.vibra.ui.components.VibraBlurRegion
import app.vibra.ui.components.rememberVibraSharedBlurLayer
import app.vibra.ui.components.vibraSharedBlurSource
import app.vibra.ui.components.MediaCardKind
import app.vibra.ui.components.ProvideVibraBlurStack
import app.vibra.ui.components.RefreshLogoState
import app.vibra.ui.components.ShelfEntry
import app.vibra.ui.components.VibraEdgeFade
import app.vibra.ui.components.VibraElevation
import app.vibra.ui.components.VibraGlassPillButton
import app.vibra.ui.components.VibraHomeHeaderGrid
import app.vibra.ui.components.VibraHomeVibraSkeleton
import app.vibra.ui.components.VibraLikedSongsCoverUri
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.components.VibraLogoMark
import app.vibra.ui.components.VibraMessageCard
import app.vibra.ui.components.VibraPrimaryWhiteButton
import app.vibra.ui.components.VibraPullToRefresh
import app.vibra.ui.components.isLikedSongsArtworkUrl
import app.vibra.ui.components.isLikedSongsPlaylistId
import app.vibra.ui.components.rememberQuantizedEdgeBlur
import app.vibra.ui.components.rememberUpcomingReleaseReminderController
import app.vibra.ui.components.rememberVibraCollapsibleHeaderState
import app.vibra.ui.components.vibraCollapsibleHeaderPointerWatcher
import app.vibra.ui.components.vibraCollapsibleHeaderSpacer
import app.vibra.ui.navigation.VibraItemActions
import app.vibra.ui.navigation.rememberVibraItemActions
import app.vibra.ui.shell.VibraRoutes
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraEmotionalShapes
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlin.random.Random
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.HomeSeparatePodcastsKey
import moe.rukamori.archivetune.constants.HomeShowSectionTitlesKey
import moe.rukamori.archivetune.constants.HomeStyle
import moe.rukamori.archivetune.constants.HomeStyleKey
import moe.rukamori.archivetune.db.entities.Album
import moe.rukamori.archivetune.db.entities.Artist
import moe.rukamori.archivetune.db.entities.LocalItem
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.home.HomeAction
import moe.rukamori.archivetune.home.HomeScreenState
import moe.rukamori.archivetune.home.HomeUiState
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.EpisodeItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.PodcastItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.pages.HomePage
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeed
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem
import moe.rukamori.archivetune.ui.utils.navigateToArtist
import moe.rukamori.archivetune.utils.makeTimeString
import moe.rukamori.archivetune.viewmodels.HomeViewModel

/*
 * ─────────────────────────────────────────────────────────────────────────────────────
 *  HOME (Figma 02a · Homepage & Homepage - scrolled, 1:1)
 * ─────────────────────────────────────────────────────────────────────────────────────
 *   • Seamless half-screen tilted (-7.29°) 3×3 progressive-blur (10→30) cover grid
 *     with true DstIn alpha dissolve + vibrant cover-extracted edge glows.
 *   • Pull-to-refresh lowers ONLY the feed content below For You while the header grid
 *     gently breathes (no top cut) and the official wave logo runs its signature liquid
 *     drain → surge → white-flash animation (VibraLogoMark).
 *   • Choreographed scroll morph (0 recompositions per frame):
 *       - Logo glides from centered top (62×43) → top-left (scale 0.74)
 *       - "For You" glides from hero left (36 sp) → centered topbar (scale 0.75 = 27 sp)
 *       - "Play" glass pill glides from hero right (56 dp) → topbar right (scale 0.785 = 44 dp)
 *   • Dynamic deduplicated feed with circular Artists, type icons on visible titles,
 *     mixed Speed-Dial QuickGrid (3×3), and openable procedural MixGrid (1 + 2×2).
 * ─────────────────────────────────────────────────────────────────────────────────────
 */

@Composable
fun VibraHomeScreen(
    navController: NavController,
    viewModel: HomeViewModel,
) {
    val forYou: ForYouViewModel = hiltViewModel()
    val algoHome: app.vibra.algo.home.AlgoHomeViewModel = hiltViewModel()
    val algoPlan by algoHome.plan.collectAsStateWithLifecycle()
    val spotifyFeed by algoHome.spotifyFeed.collectAsStateWithLifecycle()
    val upcomingReleases by algoHome.upcomingReleases.collectAsStateWithLifecycle()
    val reminderController = rememberUpcomingReleaseReminderController()
    val connection = LocalPlaybackFacade.current
    val context = LocalContext.current
    val downloaded by forYou.hasDownloads.collectAsStateWithLifecycle()
    val state by viewModel.screenState.collectAsStateWithLifecycle()
    val showingCache by viewModel.showingCachedHome.collectAsStateWithLifecycle()

    androidx.activity.compose.ReportDrawnWhen { state != HomeScreenState.Loading }
    LaunchedEffect(state is HomeScreenState.Success) {
        if (state is HomeScreenState.Success) {
            val source = if (showingCache) "cache" else "content"
            androidx.compose.runtime.withFrameNanos { }
            androidx.compose.runtime.withFrameNanos { }
            app.vibra.startup.StartupWork.homeVisible(source)
        }
    }

    val actions = rememberVibraItemActions(navController)
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val bottomPadding = LocalPlayerAwareWindowInsets.current.asPaddingValues().calculateBottomPadding()
    val topPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val success = state as? HomeScreenState.Success
    val playForYou = {
        forYou.play(success?.uiState, connection) {
            Toast.makeText(context, R.string.vibra_for_you_unavailable, Toast.LENGTH_SHORT).show()
        }
    }
    val feedSections by rememberUpdatedState(success?.uiState?.homePage?.sections.orEmpty())

    // Algo v2 + Spotify Home feed blending pipeline (preserved intact)
    val homeUi = success?.uiState
    val feedId = homeUi?.homePage?.sections?.firstOrNull()?.blockKey()
    LaunchedEffect(
        feedId,
        homeUi?.similarRecommendations?.size,
        homeUi?.forgottenFavorites?.isEmpty(),
        spotifyFeed,
    ) {
        val ui = homeUi ?: return@LaunchedEffect
        if (isPodcastText(ui.selectedChip?.title)) return@LaunchedEffect
        val ytSections = ui.toYouTubeFeedShelves()
        val ytSimilar = ui.toSimilarFeedShelves()
        val visibleRows = listState.firstVisibleItemIndex + listState.layoutInfo.visibleItemsInfo.size
        val visibleShelfPrefix = if (listState.firstVisibleItemIndex <= 1) 0 else (visibleRows - 3).coerceAtLeast(1)
        algoHome.update(
            feedId = feedId,
            firstPage = ytSections,
            similar = ytSimilar,
            spotifyFeed = spotifyFeed,
            keepListening = ui.keepListening,
            showRotation = ui.forgottenFavorites.isEmpty(),
            visibleShelfPrefix = visibleShelfPrefix,
        )
    }

    // Endless home: record lingered items so recommendations stay fresh
    LaunchedEffect(listState) {
        val reported = mutableSetOf<String>()
        snapshotFlow {
            val info = listState.layoutInfo.visibleItemsInfo
            var hash = info.size
            for (i in info.indices) {
                hash = 31 * hash + info[i].key.hashCode()
            }
            hash
        }
            .debounce(SeenAfterMillis)
            .collect {
                val visibleKeys = listState.layoutInfo.visibleItemsInfo.map { it.key.toString() }
                val seen =
                    feedSections
                        .filter { section ->
                            val key = section.blockKey()
                            visibleKeys.any { it.contains(key) } && reported.add(key)
                        }.flatMap { it.items.take(SeenItemsPerSection) }
                if (seen.isNotEmpty()) viewModel.markHomeItemsShown(seen)
            }
    }

    val homeStyleName by rememberVibraSetting(HomeStyleKey, defaultValue = HomeStyle.VIBRA.name)
    val homeStyle = HomeStyle.entries.firstOrNull { it.name == homeStyleName } ?: HomeStyle.VIBRA
    val showSectionTitles by rememberVibraSetting(HomeShowSectionTitlesKey, defaultValue = false)
    val separatePodcasts by rememberVibraSetting(HomeSeparatePodcastsKey, defaultValue = false)
    var contentMode by remember { mutableStateOf(HomeContentMode.MUSIC) }

    val podcastChip =
        remember(homeUi?.homePage?.chips) {
            homeUi?.homePage?.chips.orEmpty().firstOrNull { isPodcastText(it.title) }
        }
    LaunchedEffect(separatePodcasts) {
        if (!separatePodcasts && contentMode != HomeContentMode.MUSIC) {
            contentMode = HomeContentMode.MUSIC
        }
    }
    LaunchedEffect(homeStyle, separatePodcasts, contentMode, podcastChip) {
        if (homeStyle != HomeStyle.VIBRA) return@LaunchedEffect
        val activeChip = homeUi?.selectedChip
        if (separatePodcasts && contentMode == HomeContentMode.PODCASTS) {
            if (podcastChip != null && activeChip != podcastChip) {
                viewModel.onAction(HomeAction.SelectChip(podcastChip))
            }
        } else if (activeChip != null && isPodcastText(activeChip.title)) {
            viewModel.onAction(HomeAction.SelectChip(null))
        }
    }

    VibraPullToRefresh(
        isRefreshing = success?.uiState?.isRefreshing == true,
        onRefresh = {
            viewModel.onAction(HomeAction.Refresh)
            algoHome.refreshSpotifyHome(force = true)
            algoHome.refreshUpcomingReleases(force = true)
        },
    ) { travel, logoState ->
        if (homeStyle == HomeStyle.CLASSIC) {
            VibraClassicHome(
                state = state,
                algoPlan = algoPlan,
                spotifyFeed = spotifyFeed,
                listState = listState,
                navController = navController,
                actions = actions,
                onToggleChip = { chip -> viewModel.onAction(HomeAction.SelectChip(chip)) },
                onRefresh = { viewModel.onAction(HomeAction.Refresh) },
                onLoadMore = { cont -> viewModel.onAction(HomeAction.LoadMore(cont)) },
                onOpenSpotify = { item -> algoHome.openSpotifyItem(item, navController) },
                modifier = travel,
            )
            return@VibraPullToRefresh
        }

        // ── 1:1 Figma Homepage ───────────────────────────────────────────────────
        val isRefreshing = logoState.isRefreshing
        var refreshGeneration by remember { mutableIntStateOf(0) }
        var wasRefreshing by remember { mutableStateOf(false) }

        val headerCoverUrls =
            remember(homeUi, algoPlan) {
                buildList {
                    homeUi?.quickPicks.orEmpty().mapNotNullTo(this) { it.thumbnailUrl }
                    homeUi?.remoteQuickPicks?.items.orEmpty().mapNotNullTo(this) { it.thumbnail }
                    homeUi?.keepListening.orEmpty().mapNotNullTo(this) { it.thumbnailUrl }
                    homeUi?.homePage?.sections.orEmpty().flatMap { it.items }.mapNotNullTo(this) { it.thumbnail }
                }.distinct().take(9)
            }

        val likedTitle = stringResource(R.string.liked)
        val forYouTitle = stringResource(R.string.vibra_for_you)
        val discoveriesTitle = stringResource(R.string.vibra_algo_discoveries)
        val rotationTitle = stringResource(R.string.vibra_algo_rotation)
        val forgottenTitle = stringResource(R.string.forgotten_favorites)
        val newReleaseEyebrow = stringResource(R.string.vibra_home_new_release)
        val featuredEyebrow = stringResource(R.string.vibra_home_featured)
        val becauseYouListenEyebrow = stringResource(R.string.vibra_home_because_you_listen)
        val albumLabel = stringResource(R.string.vibra_detail_album)
        val playlistLabel = stringResource(R.string.vibra_detail_playlist)
        val quickPicksSectionTitle = stringResource(R.string.vibra_home_section_quick_picks)
        val mixesSectionTitle = stringResource(R.string.vibra_home_section_mixes)
        val artistsSectionTitle = stringResource(R.string.vibra_home_section_artists)
        val songsSectionTitle = stringResource(R.string.vibra_home_section_songs)
        val podcastsSectionTitle = stringResource(R.string.vibra_home_tab_podcasts)
        val feedLabels =
            remember(
                likedTitle,
                forYouTitle,
                discoveriesTitle,
                rotationTitle,
                forgottenTitle,
                newReleaseEyebrow,
                featuredEyebrow,
                becauseYouListenEyebrow,
                albumLabel,
                playlistLabel,
                quickPicksSectionTitle,
                mixesSectionTitle,
                artistsSectionTitle,
                songsSectionTitle,
                podcastsSectionTitle,
            ) {
                HomeFeedLabels(
                    likedTitle = likedTitle,
                    forYouTitle = forYouTitle,
                    discoveriesTitle = discoveriesTitle,
                    rotationTitle = rotationTitle,
                    forgottenTitle = forgottenTitle,
                    newReleaseEyebrow = newReleaseEyebrow,
                    featuredEyebrow = featuredEyebrow,
                    becauseYouListenEyebrow = becauseYouListenEyebrow,
                    albumLabel = albumLabel,
                    playlistLabel = playlistLabel,
                    quickPicksSectionTitle = quickPicksSectionTitle,
                    mixesSectionTitle = mixesSectionTitle,
                    artistsSectionTitle = artistsSectionTitle,
                    songsSectionTitle = songsSectionTitle,
                    podcastsSectionTitle = podcastsSectionTitle,
                )
            }
        val currentPlayForYou by rememberUpdatedState(playForYou)
        val currentOpenSpotify by rememberUpdatedState<(SpotifyHomeFeedItem) -> Unit> { item ->
            algoHome.openSpotifyItem(item, navController)
        }
        val currentPlaySpotifyMix by rememberUpdatedState<(SpotifyHomeFeedItem.Playlist) -> Unit> { playlist ->
            algoHome.playSpotifyMix(playlist, connection)
        }
        val currentPlaySpotifyItem by rememberUpdatedState<(SpotifyHomeFeedItem) -> Unit> { item ->
            algoHome.playSpotifyItem(item, connection)
        }

        val liveDynamicFeed =
            remember(
                homeUi,
                feedId,
                algoPlan,
                spotifyFeed,
                refreshGeneration,
                feedLabels,
                separatePodcasts,
                contentMode,
                actions,
                navController,
            ) {
                homeUi?.let { ui ->
                    buildDynamicHomeFeed(
                        ui = ui,
                        feedId = feedId,
                        plan = algoPlan,
                        spotifyFeed = spotifyFeed,
                        refreshGeneration = refreshGeneration,
                        labels = feedLabels,
                        separatePodcasts = separatePodcasts,
                        contentMode = contentMode,
                        onForYou = { currentPlayForYou() },
                        onOpenSpotify = { item -> currentOpenSpotify(item) },
                        onPlaySpotifyMix = { playlist -> currentPlaySpotifyMix(playlist) },
                        onPlaySpotifyItem = { item -> currentPlaySpotifyItem(item) },
                        actions = actions,
                        navController = navController,
                    )
                }
            }

        // Snapshot-hold crossfade buffer: freezes the previous feed while refreshing and swaps
        // ONLY when alpha hits 0f behind the blur veil — zero visible snapping on reload!
        var holdFeedDuringReload by remember { mutableStateOf(false) }
        var frozenFeed by remember { mutableStateOf<DynamicHomeFeed?>(null) }
        val displayedFeed = if (holdFeedDuringReload && frozenFeed != null) frozenFeed else liveDynamicFeed

        val reloadReveal = remember { Animatable(1f) }
        val homeReducedMotion = app.vibra.ui.motion.rememberReducedMotion()
        val homeRealBlur = app.vibra.ui.components.rememberRealBlurEnabled()
        var previousHomeStateWasLoading by remember { mutableStateOf(state == HomeScreenState.Loading) }
        LaunchedEffect(state, homeReducedMotion) {
            val isNowLoading = state == HomeScreenState.Loading
            if (previousHomeStateWasLoading && !isNowLoading) {
                if (homeReducedMotion) {
                    reloadReveal.snapTo(1f)
                } else {
                    reloadReveal.snapTo(0f)
                    reloadReveal.animateTo(
                        1f,
                        tween(
                            durationMillis = app.vibra.ui.detail.VibraRevealTokens.CrossfadeDurationMs,
                            easing = FastOutSlowInEasing,
                        ),
                    )
                }
            }
            previousHomeStateWasLoading = isNowLoading
        }
        LaunchedEffect(isRefreshing, homeReducedMotion) {
            if (isRefreshing) {
                wasRefreshing = true
                if (frozenFeed == null) frozenFeed = liveDynamicFeed
                holdFeedDuringReload = true
                if (!homeReducedMotion) {
                    reloadReveal.animateTo(
                        targetValue = 0.46f,
                        animationSpec = spring(dampingRatio = 1f, stiffness = 160f),
                    )
                }
            } else if (wasRefreshing) {
                wasRefreshing = false
                if (homeReducedMotion) {
                    refreshGeneration++
                    holdFeedDuringReload = false
                    frozenFeed = null
                    reloadReveal.snapTo(1f)
                } else {
                    // 1. Dissolve old feed completely out to 0% behind soft blur
                    reloadReveal.animateTo(0f, tween(durationMillis = 180, easing = FastOutSlowInEasing))
                    // 2. Swap invisibly at alpha == 0f (ZERO visible jump!)
                    refreshGeneration++
                    holdFeedDuringReload = false
                    frozenFeed = null
                    // 3. Rise smoothly into crystal focus
                    reloadReveal.animateTo(1f, tween(durationMillis = 440, easing = FastOutSlowInEasing))
                }
            } else if (reloadReveal.value < 1f) {
                holdFeedDuringReload = false
                frozenFeed = null
                if (homeReducedMotion) {
                    reloadReveal.snapTo(1f)
                } else {
                    reloadReveal.animateTo(1f, tween(durationMillis = 300, easing = FastOutSlowInEasing))
                }
            }
        }

        val density = LocalDensity.current
        val morphDistance = 172.dp
        val morphDistancePx = with(density) { morphDistance.toPx() }
        val headerState =
            rememberVibraCollapsibleHeaderState(
                listState = listState,
                morphDistance = morphDistance,
            )

        val scrollProgress: () -> Float = { headerState.progress.coerceIn(0f, 1f) }
        val scrollOffsetPx: () -> Float = { -headerState.progress.coerceIn(0f, 1f) * morphDistancePx }

        // Single-pass shared RenderNode blur DAG (0 per-card blur passes on API 31+):
        // - backdropBlur:     Layer 0 (pre-blurred 3x3 header) + Layer 0.5 ("Let the vibe flow")
        //                     -> ALL Bento cards & VibraGridLinkCards sample 1 cached downscaled texture
        //                     -> 0.00 ms blur cost per frame once scrolled past hero!
        // - screenChromeBlur: Layer 0 + 0.5 + Layer 1 (scrolling feed)
        //                     -> Morphing TopBar, EdgeFade & Play pill sample 1 downscaled texture
        val scrollFeedHaze = app.vibra.ui.components.rememberScreenHazeSource()
        val backdropBlur = rememberVibraSharedBlurLayer("HomeBackdrop")
        val screenChromeBlur = rememberVibraSharedBlurLayer("HomeChrome", region = VibraBlurRegion.TopStrip(200.dp))
        val showBehindHeroSubtitle by remember(headerState) {
            derivedStateOf { headerState.progress < 0.42f }
        }

        CompositionLocalProvider(LocalVibraHazeState provides scrollFeedHaze) {
            BoxWithConstraints(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(VibraTheme.colors.back)
                        .vibraCollapsibleHeaderPointerWatcher(headerState),
            ) {
                val viewportWidth = maxWidth
                val headerHeight = (maxHeight * 0.50f).coerceIn(390.dp, 460.dp)

                // ── Layer 0 + 0.5 + 1 recorded ONCE into screenChromeBlur (top 200 dp strip only!) ──
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .vibraSharedBlurSource(screenChromeBlur),
                ) {
                // ── Layer 0 + 0.5 recorded ONCE into backdropBlur; frozen once scrolled past hero! ──
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .vibraSharedBlurSource(
                                layer = backdropBlur,
                                frozen = { headerState.progress >= 0.999f && !isRefreshing && logoState.pull() <= 0.001f },
                            ),
                ) {
                    // Layer 0: Fixed pre-blurred 3×3 grid + subtle Noir edge glows
                    // Does NOT receive `travel`, so pulling to refresh never cuts the top background!
                    VibraHomeHeaderGrid(
                        coverUrls = headerCoverUrls,
                        headerHeight = headerHeight,
                        scrollProgress = scrollProgress,
                        scrollOffsetPx = scrollOffsetPx,
                        pullProgress = logoState.pull,
                        isRefreshing = isRefreshing,
                    )

                    // Layer 0.5: Hero subtitle ("Let the vibe flow") behind scrolling content
                    if (showBehindHeroSubtitle) {
                        val density = LocalDensity.current
                        val gutterPx = with(density) { VibraDimens.Gutter.toPx() }
                        val statusTopPx = with(density) { topPadding.toPx() }
                        val subStartY = statusTopPx + with(density) { 222.dp.toPx() }
                        val subEndY = statusTopPx + with(density) { 188.dp.toPx() }
                        Box(modifier = Modifier.fillMaxSize()) {
                            Text(
                                text = stringResource(R.string.vibra_let_the_vibe_flow),
                                style =
                                    MaterialTheme.typography.titleLarge.copy(
                                        fontSize = 20.sp,
                                        fontWeight = FontWeight.Medium,
                                        lineHeight = 24.sp,
                                    ),
                                color = VibraNoir.Accent,
                                modifier =
                                    Modifier
                                        .offset {
                                            val t = scrollProgress().coerceIn(0f, 1f)
                                            IntOffset(
                                                x = gutterPx.roundToInt(),
                                                y = lerpFloat(subStartY, subEndY, t).roundToInt(),
                                            )
                                        }.graphicsLayer {
                                            val t = scrollProgress().coerceIn(0f, 1f)
                                            alpha = (1f - t * 2.6f).coerceIn(0f, 1f)
                                        },
                            )
                        }
                    }
                }

                // ── Layer 1: Scrolling dynamic feed (all cards sample shared backdropBlur!) ──
                CompositionLocalProvider(LocalVibraSharedBlur provides backdropBlur) {
                Box(modifier = Modifier.fillMaxSize()) {
                    LazyColumn(
                        state = listState,
                        contentPadding =
                            PaddingValues(
                                top = topPadding,
                                bottom = bottomPadding + 24.dp,
                            ),
                        verticalArrangement = Arrangement.spacedBy(28.dp),
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .nestedScroll(headerState.nestedScrollConnection)
                                .then(travel)
                                .graphicsLayer {
                                    val r = reloadReveal.value
                                    if (r >= 0.999f) return@graphicsLayer
                                    alpha = r
                                    translationY = (1f - r) * app.vibra.ui.detail.VibraRevealTokens.DefaultDrift.toPx()
                                    val s = lerpFloat(0.982f, 1f, r)
                                    scaleX = s
                                    scaleY = s
                                    renderEffect =
                                        if (homeRealBlur && r < 0.995f) {
                                            app.vibra.ui.detail.cachedDetailBlurEffect(((1f - r) * 12.dp.toPx()).coerceAtLeast(0.5f))
                                        } else {
                                            null
                                        }
                                }
                                .then(
                                    if (moe.rukamori.archivetune.BuildConfig.DEBUG) {
                                        Modifier
                                            .testTag(if (success != null) "home_content" else "home_loading")
                                            .semantics { testTagsAsResourceId = true }
                                    } else {
                                        Modifier
                                    },
                                ),
                    ) {
                        // Dynamic header spacer: shrinks smoothly 254 dp -> 82 dp in layout phase (0 recompositions!)
                        item(key = HeroReserveKey, contentType = "hero_spacer") {
                            Spacer(
                                Modifier
                                    .fillMaxWidth()
                                    .vibraCollapsibleHeaderSpacer(
                                        state = headerState,
                                        compactHeight = 82.dp,
                                        morphDistance = morphDistance,
                                    ),
                            )
                        }

                        if (separatePodcasts) {
                            item(key = "home_content_mode_toggle", contentType = "content_mode_toggle") {
                                HomeContentModeToggle(
                                    selected = contentMode,
                                    onSelect = { contentMode = it },
                                    modifier = Modifier.padding(horizontal = VibraDimens.Gutter),
                                )
                            }
                        }

                        when (val current = state) {
                            HomeScreenState.Loading ->
                                item(key = "vibra_skeleton", contentType = "skeleton") {
                                    Box(Modifier.padding(horizontal = VibraDimens.Gutter)) {
                                        VibraHomeVibraSkeleton()
                                    }
                                }

                            HomeScreenState.Empty ->
                                item(key = "empty", contentType = "message") {
                                    Box(Modifier.padding(horizontal = VibraDimens.Gutter)) {
                                        VibraMessageCard(
                                            title = stringResource(R.string.vibra_home_empty_title),
                                            body =
                                                stringResource(
                                                    if (downloaded) R.string.vibra_for_you_downloads else R.string.vibra_home_empty_body,
                                                ),
                                            action = {
                                                VibraPrimaryWhiteButton(
                                                    text =
                                                        stringResource(
                                                            if (downloaded) R.string.play else R.string.vibra_open_profile,
                                                        ),
                                                    onClick = {
                                                        if (downloaded) playForYou() else navController.navigate(VibraRoutes.Profile)
                                                    },
                                                )
                                            },
                                        )
                                    }
                                }

                            is HomeScreenState.Error ->
                                item(key = "error", contentType = "message") {
                                    Box(Modifier.padding(horizontal = VibraDimens.Gutter)) {
                                        VibraMessageCard(
                                            title = stringResource(R.string.vibra_home_error_title),
                                            body = stringResource(current.messageResId),
                                            action = {
                                                VibraPrimaryWhiteButton(
                                                    text = stringResource(R.string.retry),
                                                    onClick = { viewModel.onAction(HomeAction.Refresh) },
                                                )
                                            },
                                        )
                                    }
                                }

                            is HomeScreenState.Success -> {
                                val feed = displayedFeed ?: return@LazyColumn
                                val ui = current.uiState
                                val isPodcastMode = separatePodcasts && contentMode == HomeContentMode.PODCASTS

                                // 100% dynamic vertical Vibra blocks (ZERO carousels, ZERO horizontal decks)
                                if (isPodcastMode && feed.modules.isEmpty()) {
                                    item(key = "home_podcasts_empty", contentType = "message") {
                                        Box(Modifier.padding(horizontal = VibraDimens.Gutter)) {
                                            VibraMessageCard(
                                                title = stringResource(R.string.vibra_home_podcasts_empty_title),
                                                body = stringResource(R.string.vibra_home_podcasts_empty_body),
                                            )
                                        }
                                    }
                                }
                                if (!isPodcastMode && feed.modules.isEmpty() && upcomingReleases.isNotEmpty()) {
                                    item(key = "home_upcoming_releases", contentType = "upcoming_releases") {
                                        HomeUpcomingReleasesCard(
                                            items = upcomingReleases,
                                            remindedIds = reminderController.remindedIds,
                                            onOpenArtist = { artistId -> navController.navigateToArtist(artistId) },
                                            onToggleReminder = { release -> reminderController.toggle(release) },
                                            modifier =
                                                Modifier
                                                    .animateItem(
                                                        fadeInSpec = tween(320),
                                                        fadeOutSpec = tween(200),
                                                        placementSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                                    ).padding(horizontal = VibraDimens.Gutter),
                                        )
                                    }
                                }
                                feed.modules.forEachIndexed { index, module ->
                                    item(key = module.key, contentType = module.visualFamily) {
                                        val animMod =
                                            Modifier.animateItem(
                                                fadeInSpec = tween(320),
                                                fadeOutSpec = tween(200),
                                                placementSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                            )
                                        RenderSingleHomeBlock(
                                            block = module,
                                            showSectionTitles = showSectionTitles,
                                            modifier = animMod,
                                        )
                                    }
                                    if (!isPodcastMode && index == 0 && upcomingReleases.isNotEmpty()) {
                                        item(key = "home_upcoming_releases", contentType = "upcoming_releases") {
                                            HomeUpcomingReleasesCard(
                                                items = upcomingReleases,
                                                remindedIds = reminderController.remindedIds,
                                                onOpenArtist = { artistId -> navController.navigateToArtist(artistId) },
                                                onToggleReminder = { release -> reminderController.toggle(release) },
                                                modifier =
                                                    Modifier
                                                        .animateItem(
                                                            fadeInSpec = tween(320),
                                                            fadeOutSpec = tween(200),
                                                            placementSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                                        ).padding(horizontal = VibraDimens.Gutter),
                                            )
                                        }
                                    }
                                }

                                // Pagination trigger for endless home
                                val continuation = ui.homePage?.continuation
                                if (continuation != null) {
                                    item(key = "load_more_$continuation", contentType = "loading_more") {
                                        LaunchedEffect(continuation) {
                                            viewModel.onAction(HomeAction.LoadMore(continuation))
                                        }
                                        if (ui.isLoadingMore) {
                                            Box(
                                                Modifier.fillMaxWidth().padding(16.dp),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                VibraLoadingIndicator()
                                            }
                                        }
                                    }
                                } else if (ui.isLoadingMore) {
                                    item(key = "loading_more", contentType = "loading_more") {
                                        Box(
                                            Modifier.fillMaxWidth().padding(16.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            VibraLoadingIndicator()
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                }
            }

            // ── Layer 2: Choreographed Morphing Header (samples screenChromeBlur in 1 shared pass!) ──
            CompositionLocalProvider(LocalVibraSharedBlur provides screenChromeBlur) {
                MorphingHomeHeader(
                    viewportWidth = viewportWidth,
                    topPadding = topPadding,
                    logoState = logoState,
                    scrollProgress = scrollProgress,
                    onLogoClick = { headerState.expandToHero() },
                    onPlayForYou = playForYou,
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            }
            }
        }
    }
}

@Composable
private fun MorphingHomeHeader(
    viewportWidth: Dp,
    topPadding: Dp,
    logoState: RefreshLogoState,
    scrollProgress: () -> Float,
    onLogoClick: () -> Unit,
    onPlayForYou: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val appName = stringResource(R.string.app_name)
    val gutterPx = with(density) { VibraDimens.Gutter.toPx() }
    val viewportWidthPx = with(density) { viewportWidth.toPx() }
    val statusTopPx = with(density) { topPadding.toPx() }

    val logoWidth = 62.dp
    val logoHeight = 43.dp
    val logoWidthPx = with(density) { logoWidth.toPx() }
    val logoHeightPx = with(density) { logoHeight.toPx() }
    val playHeightPx = with(density) { VibraDimens.PillButtonHeight.toPx() }

    // Structured 48 dp TopBar rail midline (statusTop + 10 dp + 24 dp = statusTop + 34 dp)
    val railCenterY = statusTopPx + with(density) { (10.dp + VibraDimens.TopBarButtonHeight * 0.5f).toPx() }

    // Measured width & height of "For You" at 36 sp so we can center it optically on the rail midline
    var titleWidthPx by remember { mutableIntStateOf(0) }
    var titleHeightPx by remember { mutableIntStateOf(0) }
    var playWidthPx by remember { mutableIntStateOf(0) }

    Box(modifier = modifier.fillMaxWidth()) {
        // Masked hardware top edge blur & smooth 6-stop fade dissolving scrolled feed behind topbar
        VibraEdgeFade(
            edge = EdgePosition.Top,
            height = topPadding + app.vibra.ui.components.VibraBlurTokens.TopEdgeFadeReach,
            visibilityAlpha = scrollProgress,
        )

        // 1. Official Vibra wave logo with pre-redesign liquid refresh animation:
        //    Centered top (62×43) -> glides & scales smoothly to top-left on the 48 dp rail midline
        val logoStartX = (viewportWidthPx - logoWidthPx) * 0.5f
        val logoEndX = gutterPx + with(density) { 4.dp.toPx() }
        val logoStartY = statusTopPx + with(density) { 36.dp.toPx() }
        val logoEndY = railCenterY - logoHeightPx * 0.5f
        Box(
            modifier =
                Modifier
                    .graphicsLayer {
                        val t = scrollProgress().coerceIn(0f, 1f)
                        transformOrigin = TransformOrigin(0f, 0.5f)
                        translationX = lerpFloat(logoStartX, logoEndX, t)
                        translationY = lerpFloat(logoStartY, logoEndY, t)
                        val s = lerpFloat(1f, 0.74f, t)
                        scaleX = s
                        scaleY = s
                    }.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onLogoClick,
                    ).semantics { contentDescription = appName },
        ) {
            VibraLogoMark(
                state = logoState,
                color = VibraNoir.Accent.copy(alpha = 0.86f),
                width = logoWidth,
                height = logoHeight,
            )
        }

        // 2. "For You" title:
        //    Hero left (30 sp Bold) -> glides & scales smoothly onto the structured TopBar rail midline (18 sp)
        val titleStartX = gutterPx
        val titleStartY = statusTopPx + with(density) { 178.dp.toPx() }
        val endTitleScale = 18f / 30f
        val endPlayScale = 48f / 56f
        Text(
            text = stringResource(R.string.vibra_for_you),
            style =
                MaterialTheme.typography.displaySmall.copy(
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 34.sp,
                ),
            color = VibraNoir.Accent,
            modifier =
                Modifier
                    .onSizeChanged {
                        titleWidthPx = it.width
                        titleHeightPx = it.height
                    }
                    .graphicsLayer {
                        val t = scrollProgress().coerceIn(0f, 1f)
                        transformOrigin = TransformOrigin(0f, 0.5f)
                        val s = lerpFloat(1f, endTitleScale, t)
                        val scaledTitleW = titleWidthPx * s
                        val gapPx = 12.dp.toPx()
                        val minX = logoEndX + logoWidthPx * 0.74f + gapPx
                        val maxX = (viewportWidthPx - gutterPx - playWidthPx * endPlayScale - gapPx - scaledTitleW).coerceAtLeast(minX)
                        val endX = ((viewportWidthPx - scaledTitleW) * 0.5f).coerceIn(minX, maxX)
                        val endY = railCenterY - titleHeightPx * 0.5f
                        translationX = lerpFloat(titleStartX, endX, t)
                        translationY = lerpFloat(titleStartY, endY, t)
                        scaleX = s
                        scaleY = s
                    }.semantics { heading() },
        )

        // 3. Frosted glass "Play" button:
        //    Hero right (56 dp) -> glides & scales smoothly to 48 dp on the TopBar rail midline.
        //    Uses placement-phase `offset` (not `graphicsLayer.translationY`) so Haze's
        //    `onGloballyPositioned` tracks the button's exact coordinates on every scroll frame
        //    and always blurs whatever content passes underneath it.
        val playStartY = statusTopPx + with(density) { 186.dp.toPx() }
        val playEndY = railCenterY - playHeightPx * 0.5f
        val topEdgeBlur = rememberQuantizedEdgeBlur(scrollProgress)
        Box(
            modifier =
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = VibraDimens.Gutter)
                    .offset {
                        val t = scrollProgress().coerceIn(0f, 1f)
                        IntOffset(0, lerpFloat(playStartY, playEndY, t).roundToInt())
                    }.onSizeChanged { playWidthPx = it.width }
                    .graphicsLayer {
                        val t = scrollProgress().coerceIn(0f, 1f)
                        transformOrigin = TransformOrigin(1f, 0.5f)
                        val s = lerpFloat(1f, endPlayScale, t)
                        scaleX = s
                        scaleY = s
                    },
        ) {
            ProvideVibraBlurStack(addedBlur = topEdgeBlur) {
                VibraGlassPillButton(
                    text = stringResource(R.string.play),
                    icon = VibraIcons.Play,
                    onClick = onPlayForYou,
                    height = VibraDimens.PillButtonHeight,
                    iconSize = 20.dp,
                    useRealBlur = true,
                    shadowElevation = VibraElevation.Level2,
                )
            }
        }
    }
}

private fun lerpFloat(
    start: Float,
    end: Float,
    fraction: Float,
): Float = start + (end - start) * fraction

@Composable
private fun RenderSingleHomeBlock(
    block: DynamicHomeModule,
    showSectionTitles: Boolean,
    modifier: Modifier = Modifier,
) {
    // SimilarAnchor renders its own edge-to-edge editorial seed title behind the photo collage.
    if (block is DynamicHomeModule.SimilarAnchor) {
        HomeSimilarAnchorCard(
            anchor = block.anchor,
            modifier = modifier,
        )
        return
    }

    val cardMod = Modifier.padding(horizontal = VibraDimens.Gutter)
    val headerTitle = block.headerTitle?.takeIf { it.isNotBlank() }
    val content: @Composable (Modifier) -> Unit = { blockModifier ->
        when (block) {
            is DynamicHomeModule.QuickGrid -> {
                HomeQuickGridCard(
                    items = block.items,
                    modifier = blockModifier,
                )
            }

            is DynamicHomeModule.MixGrid -> {
                HomeMixGridCard(
                    primary = block.primary,
                    secondary = block.secondary,
                    modifier = blockModifier,
                )
            }

            is DynamicHomeModule.SongsShelf -> {
                HomeSongsCard(
                    songs = block.songs,
                    modifier = blockModifier,
                )
            }

            is DynamicHomeModule.SongsSpotlight -> {
                HomeSongsFeaturedCard(
                    songs = block.songs,
                    modifier = blockModifier,
                )
            }

            is DynamicHomeModule.LargeGridShelf -> {
                HomeLargeGridCard(
                    items = block.items,
                    modifier = blockModifier,
                )
            }

            is DynamicHomeModule.QuadGridShelf -> {
                HomeQuadGridCard(
                    items = block.items,
                    modifier = blockModifier,
                )
            }

            is DynamicHomeModule.FeaturedSpotlight -> {
                HomeSpotlightCard(
                    entry = block.entry,
                    modifier = blockModifier,
                )
            }

            is DynamicHomeModule.ArtistOrbit -> {
                HomeArtistOrbitCard(
                    artists = block.artists,
                    modifier = blockModifier,
                )
            }

            is DynamicHomeModule.DuoSplit -> {
                HomeDuoSplitCard(
                    items = block.items,
                    modifier = blockModifier,
                )
            }

            is DynamicHomeModule.PodcastShelf -> {
                HomePodcastsCard(
                    items = block.items,
                    title = block.title,
                    modifier = blockModifier,
                )
            }
        }
    }

    if (headerTitle != null) {
        HomeEditorialSection(
            title = headerTitle,
            onTitleClick = block.headerSeeAll,
            modifier = modifier,
        ) {
            content(cardMod)
        }
    } else {
        content(modifier.then(cardMod))
    }
}

// ── Dynamic Feed Data Assembly (Zero Fixed Blocks · Zero Carousels · Pure Vertical Feed) ──

private data class HomeFeedLabels(
    val likedTitle: String,
    val forYouTitle: String,
    val discoveriesTitle: String,
    val rotationTitle: String,
    val forgottenTitle: String,
    val newReleaseEyebrow: String,
    val featuredEyebrow: String,
    val becauseYouListenEyebrow: String,
    val albumLabel: String,
    val playlistLabel: String,
    val quickPicksSectionTitle: String,
    val mixesSectionTitle: String,
    val artistsSectionTitle: String,
    val songsSectionTitle: String,
    val podcastsSectionTitle: String,
)

private sealed interface DynamicHomeModule {
    val key: String
    val visualFamily: Int
    val isDenseGrid: Boolean get() = false
    val headerTitle: String? get() = null
    val headerSeeAll: (() -> Unit)? get() = null

    data class QuickGrid(
        override val key: String,
        val title: String?,
        val items: List<HomeMediaCard>,
    ) : DynamicHomeModule {
        override val visualFamily: Int = 1
        override val isDenseGrid: Boolean = true
        override val headerTitle: String? get() = title
    }

    data class MixGrid(
        override val key: String,
        val title: String?,
        val primary: HomeMixEntry,
        val secondary: List<HomeMixEntry>,
    ) : DynamicHomeModule {
        override val visualFamily: Int = 2
        override val isDenseGrid: Boolean = true
        override val headerTitle: String? get() = title
    }

    data class SongsShelf(
        override val key: String,
        val title: String?,
        val songs: List<HomeSongEntry>,
        val onSeeAll: (() -> Unit)?,
    ) : DynamicHomeModule {
        override val visualFamily: Int = 3
        override val headerTitle: String? get() = title
        override val headerSeeAll: (() -> Unit)? get() = onSeeAll
    }

    data class LargeGridShelf(
        override val key: String,
        val title: String?,
        val items: List<HomeMediaCard>,
        val onSeeAll: (() -> Unit)?,
    ) : DynamicHomeModule {
        override val visualFamily: Int = 4
        override val isDenseGrid: Boolean = true
        override val headerTitle: String? get() = title
        override val headerSeeAll: (() -> Unit)? get() = onSeeAll
    }

    data class QuadGridShelf(
        override val key: String,
        val title: String?,
        val items: List<HomeMediaCard>,
        val onSeeAll: (() -> Unit)?,
    ) : DynamicHomeModule {
        override val visualFamily: Int = 5
        override val isDenseGrid: Boolean = true
        override val headerTitle: String? get() = title
        override val headerSeeAll: (() -> Unit)? get() = onSeeAll
    }

    data class FeaturedSpotlight(
        override val key: String,
        val entry: HomeSpotlightEntry,
    ) : DynamicHomeModule {
        override val visualFamily: Int = 7
    }

    data class SimilarAnchor(
        override val key: String,
        val anchor: HomeSimilarAnchor,
    ) : DynamicHomeModule {
        override val visualFamily: Int = 8
    }

    data class ArtistOrbit(
        override val key: String,
        val title: String?,
        val artists: List<HomeArtistEntry>,
    ) : DynamicHomeModule {
        override val visualFamily: Int = 9
        override val headerTitle: String? get() = title
    }

    data class DuoSplit(
        override val key: String,
        val title: String?,
        val items: List<HomeDuoItem>,
        val onSeeAll: (() -> Unit)? = null,
    ) : DynamicHomeModule {
        override val visualFamily: Int = 10
        override val headerTitle: String? get() = title
        override val headerSeeAll: (() -> Unit)? get() = onSeeAll
    }

    data class SongsSpotlight(
        override val key: String,
        val title: String?,
        val songs: List<HomeSongEntry>,
        val onSeeAll: (() -> Unit)?,
    ) : DynamicHomeModule {
        override val visualFamily: Int = 11
        override val headerTitle: String? get() = title
        override val headerSeeAll: (() -> Unit)? get() = onSeeAll
    }

    data class PodcastShelf(
        override val key: String,
        val title: String?,
        val items: List<HomeMediaCard>,
    ) : DynamicHomeModule {
        override val visualFamily: Int = 12
        override val headerTitle: String? get() = title
    }
}

private data class DynamicHomeFeed(
    val modules: List<DynamicHomeModule>,
)

private data class ScoredHomeModule(
    val module: DynamicHomeModule,
    val score: Float,
)

private fun buildDynamicHomeFeed(
    ui: HomeUiState,
    feedId: String?,
    plan: AlgoHomePlan,
    spotifyFeed: SpotifyHomeFeed?,
    refreshGeneration: Int,
    labels: HomeFeedLabels,
    separatePodcasts: Boolean,
    contentMode: HomeContentMode,
    onForYou: () -> Unit,
    onOpenSpotify: (SpotifyHomeFeedItem) -> Unit,
    onPlaySpotifyMix: (SpotifyHomeFeedItem.Playlist) -> Unit,
    onPlaySpotifyItem: (SpotifyHomeFeedItem) -> Unit,
    actions: VibraItemActions,
    navController: NavController,
): DynamicHomeFeed {
    val podcastModules =
        extractPodcastModules(
            ui = ui,
            spotifyFeed = spotifyFeed,
            podcastTabActive = separatePodcasts && contentMode == HomeContentMode.PODCASTS,
            labels = labels,
            onOpenSpotify = onOpenSpotify,
            actions = actions,
        )
    if (separatePodcasts && contentMode == HomeContentMode.PODCASTS) {
        return DynamicHomeFeed(modules = podcastModules)
    }

    val seenIds = HashSet<String>()
    val likedTitle = labels.likedTitle
    var songsBlockIndex = 0

    fun createSongsModule(
        key: String,
        title: String?,
        songs: List<HomeSongEntry>,
        onSeeAll: (() -> Unit)?,
    ): DynamicHomeModule {
        val resolvedTitle = title ?: labels.songsSectionTitle
        val useFeatured = songsBlockIndex % 2 == 0
        songsBlockIndex++
        return if (useFeatured) {
            DynamicHomeModule.SongsSpotlight(
                key = key,
                title = resolvedTitle,
                songs = songs,
                onSeeAll = onSeeAll,
            )
        } else {
            DynamicHomeModule.SongsShelf(
                key = key,
                title = resolvedTitle,
                songs = songs,
                onSeeAll = onSeeAll,
            )
        }
    }

    fun HomeMediaCard.takeIfFresh(): HomeMediaCard? = if (seenIds.add(id)) this else null

    fun HomeDuoItem.takeIfFresh(): HomeDuoItem? = if (seenIds.add(card.id)) this else null

    fun HomeSongEntry.takeIfFresh(): HomeSongEntry? = if (seenIds.add(id)) this else null

    fun HomeArtistEntry.takeIfFresh(): HomeArtistEntry? = if (seenIds.add(id)) this else null

    val allYoutubeShelves = ui.toSimilarFeedShelves() + ui.toYouTubeFeedShelves()
    val blendedShelves =
        if (plan.feedId == feedId && plan.blendedShelves.isNotEmpty()) {
            val handledKeys = plan.plannedKeys + plan.blendedShelves.map { it.key }
            val paginatedTail = allYoutubeShelves.filter { it.key !in handledKeys }
            plan.blendedShelves + paginatedTail
        } else {
            plan.order(allYoutubeShelves) { it.key }
        }

    // Deterministic-per-feed-and-refresh RNG: 100% stable while scrolling, freshly remixed on reload!
    val seed =
        (feedId.hashCode() * 31) xor
            (plan.plannedKeys.hashCode() * 17) xor
            (refreshGeneration * 1009)
    val rng = Random(seed)

    val pool = mutableListOf<ScoredHomeModule>()
    val looseDuoItems = mutableListOf<HomeDuoItem>()
    val looseSongs = mutableListOf<HomeSongEntry>()
    val promotedShelfKeys = HashSet<String>()

    // ── 1. Featured Spotlight (1–2 hero albums/playlists with direct Play + Radio) ──
    var spotlightCount = 0
    val featuredCardSources =
        ui.homePage
            ?.sections
            .orEmpty()
            .filterNot { VibraEmotionalShapes.isExcludedCategory(it.title) }
            .flatMap { section -> section.featuredCards.map { section.title to it } } +
            ui.communitySection?.let { section ->
                section.featuredCards.map { section.title to it }
            }.orEmpty()
    for ((sectionTitle, card) in featuredCardSources) {
        if (spotlightCount >= MaxSpotlights) break
        if (!seenIds.add(card.id)) continue
        card.itemIds.forEach { seenIds.add(it) }
        val browseId = card.endpoint?.browseId
        val playEp = card.playEndpoint
        val shuffleEp = card.shuffleEndpoint
        val openAction: () -> Unit =
            when {
                !browseId.isNullOrBlank() -> ({ actions.openBrowseEndpoint(browseId) })
                playEp != null -> ({ actions.playWatchEndpoint(playEp) })
                else -> continue
            }
        val playAction: () -> Unit =
            when {
                playEp != null -> ({ actions.playWatchEndpoint(playEp) })
                shuffleEp != null -> ({ actions.playWatchEndpoint(shuffleEp) })
                else -> openAction
            }
        val radioAction: (() -> Unit)? = card.radioEndpoint?.let { ep -> { actions.playWatchEndpoint(ep) } }
        val kind = inferMediaKindFromBrowseId(browseId)
        val eyebrow = if (isReleaseSectionTitle(sectionTitle)) labels.newReleaseEyebrow else labels.featuredEyebrow
        val metaTag = if (kind == MediaCardKind.Playlist) labels.playlistLabel else labels.albumLabel
        val entry =
            HomeSpotlightEntry(
                id = card.id,
                eyebrow = eyebrow,
                metaTag = metaTag,
                title = card.title,
                subtitle = card.subtitle,
                artworkUrl = card.thumbnail,
                kind = kind,
                onOpen = openAction,
                onPlay = playAction,
                onRadio = radioAction,
            )
        pool +=
            ScoredHomeModule(
                module = DynamicHomeModule.FeaturedSpotlight(key = "spotlight_feat_${card.id}", entry = entry),
                score = if (spotlightCount == 0) 0.78f + rng.nextFloat() * 1.15f else 3.2f + rng.nextFloat() * 2.2f,
            )
        spotlightCount++
    }

    if (spotlightCount < MaxSpotlights) {
        val spotlightShelfOrder =
            blendedShelves
                .filterNot { it.isPersonalMixShelf }
                .sortedByDescending { if (isReleaseSectionTitle(it.title)) 1 else 0 }
        for (shelf in spotlightShelfOrder) {
            if (spotlightCount >= MaxSpotlights) break
            val candidate =
                shelf.items.firstOrNull { item ->
                    when (item) {
                        is HomeShelfItem.YouTube -> {
                            val yt = item.item
                            (yt is AlbumItem || yt is PlaylistItem) &&
                                !yt.thumbnail.isNullOrBlank() &&
                                yt.id !in seenIds
                        }

                        is HomeShelfItem.Spotify -> {
                            val sp = item.item
                            val artUrl =
                                when (sp) {
                                    is SpotifyHomeFeedItem.Album -> sp.imageUrl
                                    is SpotifyHomeFeedItem.Playlist -> sp.imageUrl
                                    is SpotifyHomeFeedItem.Artist -> null
                                }
                            !artUrl.isNullOrBlank() &&
                                "sp_${sp.toShelfEntry(onClick = {}).key}" !in seenIds
                        }
                    }
                } ?: continue
            val spotlightEntry =
                candidate.toSpotlightEntry(
                    shelfTitle = shelf.title,
                    labels = labels,
                    actions = actions,
                    onOpenSpotify = onOpenSpotify,
                    onPlaySpotifyItem = onPlaySpotifyItem,
                ) ?: continue
            if (!seenIds.add(spotlightEntry.id)) continue
            pool +=
                ScoredHomeModule(
                    module =
                        DynamicHomeModule.FeaturedSpotlight(
                            key = "spotlight_item_${spotlightEntry.id}",
                            entry = spotlightEntry,
                        ),
                    score = if (spotlightCount == 0) 0.85f + rng.nextFloat() * 1.25f else 3.4f + rng.nextFloat() * 2.3f,
                )
            spotlightCount++
        }
    }

    // ── 2. Editorial Artist Showcase — Big 3 strictly from artist's own releases + vertical "Because you listen to" ──
    var similarAnchorCount = 0
    ui.similarRecommendations.forEachIndexed { idx, recommendation ->
        if (similarAnchorCount >= MaxSimilarAnchors) return@forEachIndexed
        val seedItem = recommendation.title
        val isArtistSeed = seedItem is Artist
        val relatedArtists =
            recommendation.items
                .filterIsInstance<ArtistItem>()
                .filter { it.id != seedItem.id }
                .take(4)
                .map { artist ->
                    HomeArtistEntry(
                        id = artist.id,
                        name = artist.title,
                        artworkUrl = artist.thumbnail,
                        onOpen = { actions.open(artist) },
                        onRadio = { actions.startRadio(artist) },
                        onLongClick = { actions.showMenu(artist) },
                    )
                }

        // Big 3 MUST contain only non-artist content — and for Artist seeds, strictly their own releases!
        val primaryPool =
            if (isArtistSeed && recommendation.ownItems.isNotEmpty()) {
                recommendation.ownItems
            } else {
                recommendation.items.filterNot { it is ArtistItem }
            }
        val picks =
            primaryPool
                .filterNot { it is ArtistItem }
                .map { it.toHomeMediaCard(actions, likedTitle) }
                .mapNotNull { it.takeIfFresh() }
                .take(3)

        val relatedMedia =
            if (isArtistSeed && recommendation.ownItems.isNotEmpty()) {
                recommendation.items
                    .filterNot { it is ArtistItem }
                    .map { it.toHomeMediaCard(actions, likedTitle) }
                    .mapNotNull { it.takeIfFresh() }
                    .take(2)
            } else {
                emptyList()
            }

        if (picks.size >= 2) {
            promotedShelfKeys += "similar_${seedItem.id}"
            val anchor =
                HomeSimilarAnchor(
                    seedId = seedItem.id,
                    eyebrow = labels.becauseYouListenEyebrow,
                    seedTitle = seedItem.title,
                    seedArtworkUrl = seedItem.coverUrl,
                    seedCircular = isArtistSeed,
                    onOpenSeed = { actions.open(seedItem) },
                    onSeedRadio = { actions.startRadio(seedItem) },
                    items = picks,
                    relatedArtists = relatedArtists,
                    relatedMedia = relatedMedia,
                )
            pool +=
                ScoredHomeModule(
                    module = DynamicHomeModule.SimilarAnchor(key = "similar_anchor_${seedItem.id}", anchor = anchor),
                    score = 1.15f + idx * 1.45f + rng.nextFloat() * 1.75f,
                )
            similarAnchorCount++
        }
    }
    if (similarAnchorCount < MaxSimilarAnchors) {
        ui.homePage
            ?.sections
            .orEmpty()
            .filter {
                !it.label.isNullOrBlank() &&
                    !it.thumbnail.isNullOrBlank() &&
                    it.items.size >= 2 &&
                    !VibraEmotionalShapes.isExcludedCategory(it.title)
            }.forEach { section ->
                if (similarAnchorCount >= MaxSimilarAnchors) return@forEach
                val relatedFromSection =
                    section.items
                        .filterIsInstance<ArtistItem>()
                        .take(4)
                        .map { artist ->
                            HomeArtistEntry(
                                id = artist.id,
                                name = artist.title,
                                artworkUrl = artist.thumbnail,
                                onOpen = { actions.open(artist) },
                                onRadio = { actions.startRadio(artist) },
                                onLongClick = { actions.showMenu(artist) },
                            )
                        }
                // Never place other ArtistItem entries inside the Big 3 slots.
                val picks =
                    section.items
                        .filterNot { it is ArtistItem }
                        .map { it.toHomeMediaCard(actions, likedTitle) }
                        .mapNotNull { it.takeIfFresh() }
                        .take(3)
                if (picks.size >= 2) {
                    val sectionKey = section.blockKey()
                    promotedShelfKeys += sectionKey
                    val browseId = section.endpoint?.browseId
                    val anchor =
                        HomeSimilarAnchor(
                            seedId = sectionKey,
                            eyebrow = section.label ?: labels.becauseYouListenEyebrow,
                            seedTitle = section.title,
                            seedArtworkUrl = section.thumbnail,
                            seedCircular = browseId?.startsWith("UC") == true || section.items.any { it is ArtistItem },
                            onOpenSeed = {
                                if (!browseId.isNullOrBlank()) {
                                    actions.openBrowseEndpoint(browseId)
                                } else {
                                    picks.first().onClick()
                                }
                            },
                            onSeedRadio = section.playEndpoint?.let { ep -> { actions.playWatchEndpoint(ep) } },
                            items = picks,
                            relatedArtists = relatedFromSection,
                        )
                    pool +=
                        ScoredHomeModule(
                            module = DynamicHomeModule.SimilarAnchor(key = "similar_yt_$sectionKey", anchor = anchor),
                            score = 1.65f + similarAnchorCount * 1.35f + rng.nextFloat() * 1.9f,
                        )
                    similarAnchorCount++
                }
            }
    }

    val localPicks = ui.quickPicks
    val remoteSongs = ui.remoteQuickPicks?.items.orEmpty().filterIsInstance<SongItem>()

    // ── A. Quick Grid (3x3 Speed Dial) — explicitly mixes Songs, Albums, Playlists & Artists ──
    val speedDialSongs =
        (localPicks.map { it.toHomeMediaCard(actions) } +
            remoteSongs.map { it.toHomeMediaCard(actions) } +
            ui.keepListening.filterIsInstance<Song>().map { it.toHomeMediaCard(actions) })
    val speedDialAlbums =
        (ui.keepListening.filterIsInstance<Album>().map { it.toHomeMediaCard(actions) } +
            blendedShelves
                .filterNot { it.isPersonalMixShelf || it.key in promotedShelfKeys }
                .flatMap { it.items }
                .mapNotNull {
                    val yt = (it as? HomeShelfItem.YouTube)?.item as? AlbumItem ?: return@mapNotNull null
                    yt.toHomeMediaCard(actions)
                })
    val speedDialPlaylists =
        (ui.keepListening.filterIsInstance<Playlist>().map { it.toHomeMediaCard(actions, likedTitle) } +
            ui.accountPlaylists.map { it.toHomeMediaCard(actions, likedTitle) } +
            blendedShelves
                .filterNot { it.isPersonalMixShelf || it.key in promotedShelfKeys }
                .flatMap { it.items }
                .mapNotNull {
                    when (it) {
                        is HomeShelfItem.YouTube -> (it.item as? PlaylistItem)?.toHomeMediaCard(actions, likedTitle)
                        is HomeShelfItem.Spotify -> it.toHomeMediaCard(actions, onOpenSpotify, likedTitle)
                    }
                })
    val speedDialArtists =
        (ui.keepListening.filterIsInstance<Artist>().map { it.toHomeMediaCard(actions) } +
            blendedShelves
                .filterNot { it.key in promotedShelfKeys }
                .flatMap { it.items }
                .mapNotNull {
                    val yt = (it as? HomeShelfItem.YouTube)?.item as? ArtistItem ?: return@mapNotNull null
                    yt.toHomeMediaCard(actions)
                })
    val interleavedSpeedDial =
        interleaveBuckets(
            listOf(
                speedDialSongs.sortedByDescending { !it.artworkUrl.isNullOrBlank() },
                speedDialAlbums.sortedByDescending { !it.artworkUrl.isNullOrBlank() },
                speedDialPlaylists.sortedByDescending { !it.artworkUrl.isNullOrBlank() },
                speedDialArtists.sortedByDescending { !it.artworkUrl.isNullOrBlank() },
            ),
        )
    val speedDialWithArt = interleavedSpeedDial.filter { !it.artworkUrl.isNullOrBlank() }
    val speedDialPool = if (speedDialWithArt.size >= 9) speedDialWithArt else interleavedSpeedDial
    val quickGridItems = speedDialPool.mapNotNull { it.takeIfFresh() }.take(9)

    // ── B. Featured Album/Playlist Bento (1 + 2x2) ──
    val albumCandidates =
        buildList {
            ui.keepListening.filter { it is Album || it is Playlist }.forEach { item ->
                add(HomeDuoItem(card = item.toHomeMediaCard(actions, likedTitle), onPlay = { actions.play(item) }))
            }
            blendedShelves
                .filterNot { it.isPersonalMixShelf || it.key in promotedShelfKeys }
                .flatMap { it.items }
                .forEach { shelfItem ->
                    val isCollection =
                        when (shelfItem) {
                            is HomeShelfItem.YouTube -> shelfItem.item is AlbumItem || shelfItem.item is PlaylistItem
                            is HomeShelfItem.Spotify -> shelfItem.item !is SpotifyHomeFeedItem.Artist
                        }
                    if (isCollection) {
                        add(shelfItem.toHomeDuoItem(actions, onOpenSpotify, onPlaySpotifyItem, likedTitle))
                    }
                }
            ui.keepListening.filterIsInstance<Song>().forEach { song ->
                add(HomeDuoItem(card = song.toHomeMediaCard(actions), onPlay = { actions.play(song) }))
            }
            ui.quickPicks.forEach { song ->
                add(HomeDuoItem(card = song.toHomeMediaCard(actions), onPlay = { actions.play(song) }))
            }
            ui.remoteQuickPicks?.items.orEmpty().forEach { yt ->
                add(HomeDuoItem(card = yt.toHomeMediaCard(actions), onPlay = { actions.play(yt) }))
            }
        }.sortedByDescending { !it.card.artworkUrl.isNullOrBlank() }
    val featuredAlbumDuoItems = albumCandidates.mapNotNull { it.takeIfFresh() }.take(5)

    // ── C. +songs grouped glass card (4 tracks from algo MOMENT / quickPicks) ──
    val songCandidates =
        buildList {
            plan.section(AlgoHomeSection.Kind.MOMENT)?.songs.orEmpty().forEach { meta ->
                add(
                    HomeSongEntry(
                        id = meta.id,
                        title = meta.title,
                        artist = meta.artists.joinToString { it.name },
                        duration = meta.duration.takeIf { it > 0 }?.let { makeTimeString(it * 1000L) },
                        artworkUrl = meta.thumbnailUrl,
                        onClick = { actions.playPick(meta) },
                        onLongClick = null,
                        isExplicit = meta.explicit,
                    ),
                )
            }
            localPicks.forEachIndexed { idx, song ->
                add(
                    HomeSongEntry(
                        id = song.id,
                        title = song.song.title,
                        artist = song.artists.joinToString { it.name },
                        duration = song.song.duration.takeIf { it > 0 }?.let { makeTimeString(it * 1000L) },
                        artworkUrl = song.song.thumbnailUrl,
                        onClick = { actions.playSongs(localPicks, idx) },
                        onLongClick = { actions.showMenu(song) },
                        isExplicit = song.song.explicit,
                    ),
                )
            }
            remoteSongs.forEach { item ->
                add(
                    HomeSongEntry(
                        id = item.id,
                        title = item.title,
                        artist = item.artists.joinToString { it.name },
                        duration = item.duration?.takeIf { it > 0 }?.let { makeTimeString(it * 1000L) },
                        artworkUrl = item.thumbnail,
                        onClick = { actions.open(item) },
                        onLongClick = { actions.showMenu(item) },
                        isExplicit = item.explicit,
                    ),
                )
            }
        }
    val featuredSongs = songCandidates.mapNotNull { it.takeIfFresh() }.take(4)

    // ── D. Mix Grid (1 + 2x2): official standard mix artwork covers (no procedural shapes) ──
    val ytMixes =
        (ui.homePage?.sections.orEmpty().flatMap { it.items } + ui.accountPlaylists)
            .filterIsInstance<PlaylistItem>()
            .filter { it.title.contains(MixMarker, ignoreCase = true) }
            .distinctBy { it.id }
    val mixCandidates =
        HomeFeedBlender.selectForYouMixes(youtubeMixes = ytMixes, spotifyFeed = spotifyFeed, limit = 5)

    val allMixEntries = mutableListOf<HomeMixEntry>()
    mixCandidates.forEach { candidate ->
        val mixId =
            when (candidate) {
                is ForYouMixCandidate.YouTube -> candidate.item.id
                is ForYouMixCandidate.Spotify -> "sp_mix_${candidate.item.id}"
            }
        seenIds.add(mixId)
        val artworkUrl =
            when (candidate) {
                is ForYouMixCandidate.YouTube -> candidate.item.thumbnail
                is ForYouMixCandidate.Spotify -> candidate.item.imageUrl
            }
        val subtitle =
            when (candidate) {
                is ForYouMixCandidate.YouTube -> candidate.item.subtitleText()
                is ForYouMixCandidate.Spotify -> candidate.item.subtitleText()
            }
        allMixEntries +=
            HomeMixEntry(
                id = mixId,
                label = candidate.label,
                subtitle = subtitle,
                artworkUrl = artworkUrl,
                onClick = {
                    when (candidate) {
                        is ForYouMixCandidate.YouTube -> actions.open(candidate.item)
                        is ForYouMixCandidate.Spotify -> onOpenSpotify(candidate.item)
                    }
                },
                onLongClick = {
                    when (candidate) {
                        is ForYouMixCandidate.YouTube -> actions.play(candidate.item)
                        is ForYouMixCandidate.Spotify -> onPlaySpotifyMix(candidate.item)
                    }
                },
            )
    }
    if (allMixEntries.size < 5) {
        val fallbackPlaylists =
            (ui.accountPlaylists +
                blendedShelves
                    .flatMap { it.items }
                    .mapNotNull { (it as? HomeShelfItem.YouTube)?.item as? PlaylistItem })
                .distinctBy { it.id }
                .filter { it.id !in seenIds }
        for (pl in fallbackPlaylists) {
            if (allMixEntries.size >= 5) break
            seenIds.add(pl.id)
            allMixEntries +=
                HomeMixEntry(
                    id = pl.id,
                    label = pl.title,
                    subtitle = pl.subtitleText(),
                    artworkUrl = pl.thumbnail,
                    onClick = { actions.open(pl) },
                    onLongClick = { actions.play(pl) },
                )
        }
    }

    val mixModule =
        if (allMixEntries.size >= 3) {
            DynamicHomeModule.MixGrid(
                key = "home_mix_grid",
                title = labels.mixesSectionTitle,
                primary = allMixEntries.first(),
                secondary = allMixEntries.drop(1).take(4),
            )
        } else if (allMixEntries.size == 2) {
            DynamicHomeModule.MixGrid(
                key = "home_mix_grid",
                title = labels.mixesSectionTitle,
                primary =
                    HomeMixEntry(
                        id = "your_mix_primary",
                        label = labels.forYouTitle,
                        artworkUrl = allMixEntries.first().artworkUrl ?: quickGridItems.firstOrNull()?.artworkUrl,
                        onClick = onForYou,
                        onLongClick = onForYou,
                    ),
                secondary = allMixEntries,
            )
        } else {
            null
        }

    // ── Core Module Scoring (Quick Picks is ALWAYS pinned first under "For You", with NO section title) ──
    val pinnedQuickGrid: DynamicHomeModule.QuickGrid? =
        if (quickGridItems.size >= 6) {
            DynamicHomeModule.QuickGrid(
                key = "home_quick_grid",
                title = null,
                items = quickGridItems,
            )
        } else {
            quickGridItems.forEach { looseDuoItems += HomeDuoItem(card = it) }
            null
        }
    if (featuredAlbumDuoItems.size >= 3) {
        pool +=
            ScoredHomeModule(
                module =
                    DynamicHomeModule.LargeGridShelf(
                        key = "home_large_grid",
                        title = labels.forYouTitle,
                        items = featuredAlbumDuoItems.take(3).map { it.card },
                        onSeeAll = null,
                    ),
                score = 0.70f + rng.nextFloat() * 3.1f,
            )
    } else {
        looseDuoItems += featuredAlbumDuoItems
    }
    if (featuredSongs.size >= 3) {
        pool +=
            ScoredHomeModule(
                module =
                    createSongsModule(
                        key = "home_songs_card",
                        title = null,
                        songs = featuredSongs,
                        onSeeAll = null,
                    ),
                score = 0.65f + rng.nextFloat() * 3.0f,
            )
    } else {
        looseSongs += featuredSongs
    }
    if (mixModule != null) {
        pool +=
            ScoredHomeModule(
                module = mixModule,
                score = 0.95f + rng.nextFloat() * 3.3f,
            )
    }

    // ── Algo-v2 Discoveries & Rotation ──
    val algoTitles =
        mapOf(
            AlgoHomeSection.Kind.DISCOVERIES to labels.discoveriesTitle,
            AlgoHomeSection.Kind.ROTATION to labels.rotationTitle,
        )
    listOf(AlgoHomeSection.Kind.DISCOVERIES, AlgoHomeSection.Kind.ROTATION).forEachIndexed { idx, kind ->
        val section = plan.section(kind) ?: return@forEachIndexed
        val freshSongs =
            section.songs
                .map { meta ->
                    HomeSongEntry(
                        id = meta.id,
                        title = meta.title,
                        artist = meta.artists.joinToString { it.name },
                        duration = meta.duration.takeIf { it > 0 }?.let { makeTimeString(it * 1000L) },
                        artworkUrl = meta.thumbnailUrl,
                        onClick = { actions.playPick(meta) },
                        onLongClick = null,
                        isExplicit = meta.explicit,
                    )
                }.mapNotNull { it.takeIfFresh() }
                .take(4)
        if (freshSongs.size >= 3) {
            pool +=
                ScoredHomeModule(
                    module =
                        createSongsModule(
                            key = "algo_${section.key}",
                            title = algoTitles[kind],
                            songs = freshSongs,
                            onSeeAll = null,
                        ),
                    score = 1.4f + idx * 1.1f + rng.nextFloat() * 2.8f,
                )
        } else {
            looseSongs += freshSongs
        }
    }

    // ── Blended YouTube + Spotify Shelves → ArtistOrbit / Songs / LargeGrid / QuadGrid / DuoSplit ──
    var artistOrbitCount = 0
    var duoSplitCount = 0
    blendedShelves.forEachIndexed { shelfIdx, shelf ->
        if (shelf.key in promotedShelfKeys) return@forEachIndexed
        if (shelf.isPersonalMixShelf && mixModule != null) return@forEachIndexed
        val onSeeAll = shelf.browseId?.let { id -> { navController.navigate("browse/$id") } }
        val baseScore = 1.2f + shelfIdx * 1.05f + rng.nextFloat() * 2.3f

        // 1. Artist-dominated shelf → ArtistOrbit (circular portraits + 1-tap Radio)
        val artistCandidates = shelf.items.mapNotNull { it.toHomeArtistEntry(actions, onOpenSpotify, onPlaySpotifyItem) }
        if (artistCandidates.size >= 3 && artistCandidates.size * 10 >= shelf.items.size * 6) {
            val freshArtists = artistCandidates.mapNotNull { it.takeIfFresh() }.take(4)
            if (freshArtists.size >= 3) {
                pool +=
                    ScoredHomeModule(
                        module =
                            DynamicHomeModule.ArtistOrbit(
                                key = "shelf_artists_${shelf.key}",
                                title = shelf.title ?: labels.artistsSectionTitle,
                                artists = freshArtists,
                            ),
                        score = baseScore,
                    )
                artistOrbitCount++
                return@forEachIndexed
            }
        }

        // 2. Song-dominated shelf → alternates between SongsSpotlight and SongsShelf
        val ytSongs = shelf.items.mapNotNull { (it as? HomeShelfItem.YouTube)?.item as? SongItem }
        if (ytSongs.size >= SongListMin && ytSongs.size * 10 >= shelf.items.size * 6) {
            val freshSongs =
                ytSongs
                    .map { item ->
                        HomeSongEntry(
                            id = item.id,
                            title = item.title,
                            artist = item.artists.joinToString { it.name },
                            duration = item.duration?.takeIf { it > 0 }?.let { makeTimeString(it * 1000L) },
                            artworkUrl = item.thumbnail,
                            onClick = { actions.open(item) },
                            onLongClick = { actions.showMenu(item) },
                            isExplicit = item.explicit,
                        )
                    }.mapNotNull { it.takeIfFresh() }
                    .take(4)
            if (freshSongs.size >= 3) {
                pool +=
                    ScoredHomeModule(
                        module =
                            createSongsModule(
                                key = "shelf_songs_${shelf.key}",
                                title = shelf.title,
                                songs = freshSongs,
                                onSeeAll = onSeeAll,
                            ),
                        score = baseScore,
                    )
            } else {
                looseSongs += freshSongs
            }
            return@forEachIndexed
        }

        // 3. Media shelves → LargeGrid (5+), QuadGrid (4), or DuoSplit (2–3)
        val freshDuoItems =
            shelf.items
                .map { it.toHomeDuoItem(actions, onOpenSpotify, onPlaySpotifyItem, likedTitle) }
                .mapNotNull { it.takeIfFresh() }
        if (freshDuoItems.isEmpty()) return@forEachIndexed

        when {
            freshDuoItems.size >= 5 -> {
                pool +=
                    ScoredHomeModule(
                        module =
                            DynamicHomeModule.LargeGridShelf(
                                key = "shelf_grid_${shelf.key}",
                                title = shelf.title,
                                items = freshDuoItems.take(5).map { it.card },
                                onSeeAll = onSeeAll,
                            ),
                        score = baseScore,
                    )
                looseDuoItems += freshDuoItems.drop(5)
            }

            freshDuoItems.size == 4 -> {
                pool +=
                    ScoredHomeModule(
                        module =
                            DynamicHomeModule.QuadGridShelf(
                                key = "shelf_quad_${shelf.key}",
                                title = shelf.title,
                                items = freshDuoItems.map { it.card },
                                onSeeAll = onSeeAll,
                            ),
                        score = baseScore,
                    )
            }

            freshDuoItems.size in 2..3 -> {
                pool +=
                    ScoredHomeModule(
                        module =
                            DynamicHomeModule.DuoSplit(
                                key = "shelf_duo_${shelf.key}",
                                title = shelf.title,
                                items = freshDuoItems,
                                onSeeAll = onSeeAll,
                            ),
                        score = baseScore,
                    )
                duoSplitCount++
            }

            else -> {
                looseDuoItems += freshDuoItems
            }
        }
    }

    // ── Dedicated Artist Orbit fallback when no shelf was artist-dominated ──
    if (artistOrbitCount == 0) {
        val artistPool =
            buildList {
                ui.keepListening.filterIsInstance<Artist>().forEach { artist ->
                    add(
                        HomeArtistEntry(
                            id = artist.id,
                            name = artist.title,
                            artworkUrl = artist.thumbnailUrl,
                            onOpen = { actions.open(artist) },
                            onRadio = { actions.startRadio(artist) },
                            onLongClick = { actions.showMenu(artist) },
                        ),
                    )
                }
                blendedShelves.flatMap { it.items }.forEach { shelfItem ->
                    shelfItem.toHomeArtistEntry(actions, onOpenSpotify, onPlaySpotifyItem)?.let(::add)
                }
            }.sortedByDescending { !it.artworkUrl.isNullOrBlank() }
        val freshArtists = artistPool.mapNotNull { it.takeIfFresh() }.take(4)
        if (freshArtists.size >= 3) {
            pool +=
                ScoredHomeModule(
                    module =
                        DynamicHomeModule.ArtistOrbit(
                            key = "home_artist_orbit",
                            title = labels.artistsSectionTitle,
                            artists = freshArtists,
                        ),
                    score = 1.6f + rng.nextFloat() * 1.9f,
                )
        }
    }

    // ── Forgotten Favorites ──
    val forgottenSongs =
        ui.forgottenFavorites
            .mapIndexed { idx, song ->
                HomeSongEntry(
                    id = song.id,
                    title = song.song.title,
                    artist = song.artists.joinToString { it.name },
                    duration = song.song.duration.takeIf { it > 0 }?.let { makeTimeString(it * 1000L) },
                    artworkUrl = song.song.thumbnailUrl,
                    onClick = { actions.playSongs(ui.forgottenFavorites, idx, labels.forgottenTitle) },
                    onLongClick = { actions.showMenu(song) },
                    isExplicit = song.song.explicit,
                )
            }.mapNotNull { it.takeIfFresh() }
            .take(4)
    if (forgottenSongs.size >= 3) {
        pool +=
            ScoredHomeModule(
                module =
                    createSongsModule(
                        key = "forgotten_favorites",
                        title = labels.forgottenTitle,
                        songs = forgottenSongs,
                        onSeeAll = null,
                    ),
                score = 3.5f + rng.nextFloat() * 3.0f,
            )
    } else {
        looseSongs += forgottenSongs
    }

    // ── Consolidate leftover cards & songs (rescues 2–3 item chunks as DuoSplit) ──
    var consolidatedIdx = 0
    var cardCursor = 0
    while (looseDuoItems.size - cardCursor >= 2) {
        val remaining = looseDuoItems.size - cardCursor
        val preferDuo = duoSplitCount == 0 || (consolidatedIdx % 2 == 0 && remaining >= 2)
        val module =
            when {
                remaining in 2..3 || (preferDuo && remaining >= 2) -> {
                    val takeCount = if (remaining == 3 || (remaining >= 3 && duoSplitCount % 2 == 1)) 3 else 2
                    val chunk = looseDuoItems.subList(cardCursor, cardCursor + takeCount).toList()
                    cardCursor += takeCount
                    duoSplitCount++
                    DynamicHomeModule.DuoSplit(
                        key = "consolidated_duo_${consolidatedIdx++}",
                        title = null,
                        items = chunk,
                    )
                }

                remaining >= 5 -> {
                    val chunk = looseDuoItems.subList(cardCursor, cardCursor + 5).toList()
                    cardCursor += 5
                    DynamicHomeModule.LargeGridShelf(
                        key = "consolidated_grid_${consolidatedIdx++}",
                        title = null,
                        items = chunk.map { it.card },
                        onSeeAll = null,
                    )
                }

                else -> {
                    val chunk = looseDuoItems.subList(cardCursor, cardCursor + 4).toList()
                    cardCursor += 4
                    DynamicHomeModule.QuadGridShelf(
                        key = "consolidated_quad_${consolidatedIdx++}",
                        title = null,
                        items = chunk.map { it.card },
                        onSeeAll = null,
                    )
                }
            }
        pool += ScoredHomeModule(module = module, score = 2.4f + rng.nextFloat() * 3.5f)
    }
    looseSongs.chunked(4).forEachIndexed { idx, chunk ->
        if (chunk.size >= 3) {
            pool +=
                ScoredHomeModule(
                    module =
                        createSongsModule(
                            key = "consolidated_songs_$idx",
                            title = null,
                            songs = chunk,
                            onSeeAll = null,
                        ),
                    score = 2.6f + rng.nextFloat() * 3.5f,
                )
        }
    }

    // Sort by algorithmic score and apply universal cooldown anti-repetition across all block families.
    // Quick Picks stays pinned first right under "For You" without a backdrop title.
    val arrangedRest =
        arrangeHomeModules(
            ordered = pool.sortedBy { it.score }.map { it.module },
            visualFamilyOf = { it.visualFamily },
            isDenseGrid = { it.isDenseGrid },
        )
    val orderedMusic = listOfNotNull(pinnedQuickGrid) + arrangedRest

    // Default behavior (when Music/Podcasts split pill is off): keep Podcasts secondary at the end.
    val finalModules =
        if (!separatePodcasts && podcastModules.isNotEmpty()) {
            val combinedPodcastItems =
                podcastModules
                    .flatMap { it.items }
                    .distinctBy { it.id }
                    .take(4)
            if (combinedPodcastItems.isNotEmpty()) {
                orderedMusic +
                    DynamicHomeModule.PodcastShelf(
                        key = "home_podcasts_tail",
                        title = labels.podcastsSectionTitle,
                        items = combinedPodcastItems,
                    )
            } else {
                orderedMusic
            }
        } else {
            orderedMusic
        }

    return DynamicHomeFeed(modules = finalModules)
}

private fun extractPodcastModules(
    ui: HomeUiState,
    spotifyFeed: SpotifyHomeFeed?,
    podcastTabActive: Boolean,
    labels: HomeFeedLabels,
    onOpenSpotify: (SpotifyHomeFeedItem) -> Unit,
    actions: VibraItemActions,
): List<DynamicHomeModule.PodcastShelf> {
    val seen = HashSet<String>()
    val result = mutableListOf<DynamicHomeModule.PodcastShelf>()
    val podcastChipSelected = podcastTabActive && isPodcastText(ui.selectedChip?.title)

    ui.homePage?.sections.orEmpty().forEachIndexed { idx, section ->
        val isPodcastSection =
            podcastChipSelected ||
                isPodcastText(section.title) ||
                section.items.any { it.isPodcastLike() }
        if (!isPodcastSection) return@forEachIndexed
        val rawItems =
            if (podcastChipSelected || isPodcastText(section.title)) {
                section.items
            } else {
                section.items.filter { it.isPodcastLike() }
            }
        val cards =
            rawItems
                .map { item ->
                    item.toHomeMediaCard(actions, labels.likedTitle).copy(
                        kind = MediaCardKind.Podcast,
                        fallbackIcon = VibraIcons.Mic,
                    )
                }.filter { seen.add(it.id) }
                .take(4)
        if (cards.isNotEmpty()) {
            result +=
                DynamicHomeModule.PodcastShelf(
                    key = "podcast_yt_${section.blockKey()}_$idx",
                    title = section.title.takeIf { it.isNotBlank() } ?: labels.podcastsSectionTitle,
                    items = cards,
                )
        }
    }

    spotifyFeed?.sections.orEmpty().forEachIndexed { idx, section ->
        val isSpotifyPodcast =
            section.typename == "HomePodcastsSectionData" ||
                section.typename == "HomeShowsSectionData" ||
                isPodcastText(section.title)
        if (!isSpotifyPodcast) return@forEachIndexed
        val cards =
            section.items
                .map { spItem ->
                    HomeShelfItem.Spotify(spItem).toHomeMediaCard(actions, onOpenSpotify, labels.likedTitle).copy(
                        kind = MediaCardKind.Podcast,
                        fallbackIcon = VibraIcons.Mic,
                    )
                }.filter { seen.add(it.id) }
                .take(4)
        if (cards.isNotEmpty()) {
            result +=
                DynamicHomeModule.PodcastShelf(
                    key = "podcast_sp_${section.sectionUri.ifBlank { idx.toString() }}",
                    title = section.title?.takeIf { it.isNotBlank() } ?: labels.podcastsSectionTitle,
                    items = cards,
                )
        }
    }

    return result
}

private fun isPodcastText(text: String?): Boolean {
    if (text.isNullOrBlank()) return false
    val lower = text.lowercase()
    return "podcast" in lower ||
        "episod" in lower ||
        "your shows" in lower ||
        "i tuoi programmi" in lower ||
        "shows to try" in lower ||
        "programmi da provare" in lower
}

private fun moe.rukamori.archivetune.innertube.models.YTItem.isPodcastLike(): Boolean =
    this is PodcastItem || this is EpisodeItem || (this is SongItem && isPodcast)

/** Round-robin interleaving across buckets so Speed Dial always mixes songs, albums, playlists & artists. */
private fun <T> interleaveBuckets(buckets: List<List<T>>): List<T> {
    val maxLen = buckets.maxOfOrNull { it.size } ?: 0
    val out = ArrayList<T>(buckets.sumOf { it.size })
    for (i in 0 until maxLen) {
        for (bucket in buckets) {
            if (i < bucket.size) out.add(bucket[i])
        }
    }
    return out
}

private fun moe.rukamori.archivetune.innertube.models.YTItem.toHomeMediaCard(
    actions: VibraItemActions,
    likedTitle: String? = null,
): HomeMediaCard {
    val entry = toShelfEntry(actions)
    val kind =
        when (this) {
            is SongItem -> if (isPodcast) MediaCardKind.Podcast else MediaCardKind.Song
            is AlbumItem -> MediaCardKind.Album
            is ArtistItem -> MediaCardKind.Artist
            is PlaylistItem -> MediaCardKind.Playlist
            is PodcastItem, is EpisodeItem -> MediaCardKind.Podcast
        }
    val isLikedPlaylist = isLikedSongsPlaylistId(id) || isLikedSongsArtworkUrl(entry.thumbnailUrl)
    val resolvedArt = if (isLikedPlaylist) VibraLikedSongsCoverUri else entry.thumbnailUrl
    val resolvedTitle = if (isLikedPlaylist && !likedTitle.isNullOrBlank()) likedTitle else entry.title
    return HomeMediaCard(
        id = id,
        title = resolvedTitle,
        subtitle = entry.subtitle,
        artworkUrl = resolvedArt,
        kind = kind,
        onClick = entry.onClick,
        onLongClick = entry.onLongClick,
    )
}

private fun LocalItem.toHomeMediaCard(
    actions: VibraItemActions,
    likedTitle: String? = null,
): HomeMediaCard {
    val entry = toShelfEntry(actions)
    val kind =
        when (this) {
            is Song -> MediaCardKind.Song
            is Album -> MediaCardKind.Album
            is Artist -> MediaCardKind.Artist
            is Playlist -> MediaCardKind.Playlist
        }
    val isLikedPlaylist = isLikedSongsPlaylistId(id) || isLikedSongsArtworkUrl(entry.thumbnailUrl)
    val resolvedArt = if (isLikedPlaylist) VibraLikedSongsCoverUri else entry.thumbnailUrl
    val resolvedTitle = if (isLikedPlaylist && !likedTitle.isNullOrBlank()) likedTitle else entry.title
    return HomeMediaCard(
        id = id,
        title = resolvedTitle,
        subtitle = entry.subtitle,
        artworkUrl = resolvedArt,
        kind = kind,
        onClick = entry.onClick,
        onLongClick = entry.onLongClick,
    )
}

private fun HomeShelfItem.toHomeMediaCard(
    actions: VibraItemActions,
    onOpenSpotify: (SpotifyHomeFeedItem) -> Unit,
    likedTitle: String? = null,
): HomeMediaCard =
    when (this) {
        is HomeShelfItem.YouTube -> item.toHomeMediaCard(actions, likedTitle)
        is HomeShelfItem.Spotify -> {
            val entry = item.toShelfEntry(onClick = { onOpenSpotify(item) })
            val kind =
                when (item) {
                    is SpotifyHomeFeedItem.Artist -> MediaCardKind.Artist
                    is SpotifyHomeFeedItem.Album -> MediaCardKind.Album
                    is SpotifyHomeFeedItem.Playlist -> MediaCardKind.Playlist
                }
            HomeMediaCard(
                id = "sp_${entry.key}",
                title = entry.title,
                subtitle = entry.subtitle,
                artworkUrl = entry.thumbnailUrl,
                kind = kind,
                onClick = entry.onClick,
                onLongClick = null,
            )
        }
    }

private fun HomePage.Section.blockKey(): String = "section_${title}_${items.firstOrNull()?.id.orEmpty()}"

private fun HomePage.Section.contentTitle(): String? = title.takeIf { label.isNullOrBlank() && thumbnail == null }

private fun HomeUiState.toSimilarFeedShelves(): List<HomeShelf> =
    similarRecommendations.mapIndexed { idx, recommendation ->
        HomeShelf(
            key = "similar_${recommendation.title.id}",
            title = null,
            source = HomeShelfSource.YOUTUBE,
            items = recommendation.items.map { HomeShelfItem.YouTube(it) },
            browseId = null,
            isPersonalMixShelf = false,
            originalIndex = idx,
        )
    }

private fun HomeUiState.toYouTubeFeedShelves(): List<HomeShelf> =
    homePage
        ?.sections
        .orEmpty()
        .filter { !VibraEmotionalShapes.isExcludedCategory(it.title) && !isPodcastText(it.title) }
        .mapIndexedNotNull { idx, section ->
            val musicItems = section.items.filterNot { it.isPodcastLike() }
            if (musicItems.isEmpty()) return@mapIndexedNotNull null
            HomeShelf(
                key = section.blockKey(),
                title = section.contentTitle(),
                source = HomeShelfSource.YOUTUBE,
                items = musicItems.map { HomeShelfItem.YouTube(it) },
                browseId = section.endpoint?.browseId,
                isPersonalMixShelf = section.title.contains(MixMarker, ignoreCase = true),
                originalIndex = idx,
            )
        }

private fun HomeShelfItem.toHomeDuoItem(
    actions: VibraItemActions,
    onOpenSpotify: (SpotifyHomeFeedItem) -> Unit,
    onPlaySpotifyItem: (SpotifyHomeFeedItem) -> Unit,
    likedTitle: String? = null,
): HomeDuoItem =
    when (this) {
        is HomeShelfItem.YouTube ->
            HomeDuoItem(
                card = item.toHomeMediaCard(actions, likedTitle),
                onPlay =
                    if (item is ArtistItem) {
                        { actions.startRadio(item) }
                    } else {
                        { actions.play(item) }
                    },
            )

        is HomeShelfItem.Spotify ->
            HomeDuoItem(
                card = toHomeMediaCard(actions, onOpenSpotify, likedTitle),
                onPlay = { onPlaySpotifyItem(item) },
            )
    }

private fun HomeShelfItem.toHomeArtistEntry(
    actions: VibraItemActions,
    onOpenSpotify: (SpotifyHomeFeedItem) -> Unit,
    onPlaySpotifyItem: (SpotifyHomeFeedItem) -> Unit,
): HomeArtistEntry? =
    when (this) {
        is HomeShelfItem.YouTube -> {
            val artist = item as? ArtistItem ?: return null
            HomeArtistEntry(
                id = artist.id,
                name = artist.title,
                artworkUrl = artist.thumbnail,
                onOpen = { actions.open(artist) },
                onRadio = { actions.startRadio(artist) },
                onLongClick = { actions.showMenu(artist) },
            )
        }

        is HomeShelfItem.Spotify -> {
            val artist = item as? SpotifyHomeFeedItem.Artist ?: return null
            HomeArtistEntry(
                id = "sp_art_${artist.id}",
                name = artist.name,
                artworkUrl = artist.imageUrl,
                onOpen = { onOpenSpotify(artist) },
                onRadio = { onPlaySpotifyItem(artist) },
                onLongClick = null,
            )
        }
    }

private fun HomeShelfItem.toSpotlightEntry(
    shelfTitle: String?,
    labels: HomeFeedLabels,
    actions: VibraItemActions,
    onOpenSpotify: (SpotifyHomeFeedItem) -> Unit,
    onPlaySpotifyItem: (SpotifyHomeFeedItem) -> Unit,
): HomeSpotlightEntry? =
    when (this) {
        is HomeShelfItem.YouTube -> {
            when (val yt = item) {
                is AlbumItem -> {
                    val eyebrow = if (isReleaseSectionTitle(shelfTitle)) labels.newReleaseEyebrow else labels.featuredEyebrow
                    val meta = listOfNotNull(labels.albumLabel, yt.year?.toString()).joinToString(" · ")
                    HomeSpotlightEntry(
                        id = yt.id,
                        eyebrow = eyebrow,
                        metaTag = meta,
                        title = yt.title,
                        subtitle = yt.artists?.joinToString { it.name }?.takeIf { it.isNotBlank() },
                        artworkUrl = yt.thumbnail,
                        kind = MediaCardKind.Album,
                        onOpen = { actions.open(yt) },
                        onPlay = { actions.play(yt) },
                        onRadio = { actions.startRadio(yt) },
                        onLongClick = { actions.showMenu(yt) },
                    )
                }

                is PlaylistItem -> {
                    val isLiked = isLikedSongsPlaylistId(yt.id) || isLikedSongsArtworkUrl(yt.thumbnail)
                    val eyebrow = if (isReleaseSectionTitle(shelfTitle)) labels.newReleaseEyebrow else labels.featuredEyebrow
                    HomeSpotlightEntry(
                        id = yt.id,
                        eyebrow = eyebrow,
                        metaTag = labels.playlistLabel,
                        title = if (isLiked) labels.likedTitle else yt.title,
                        subtitle = yt.subtitleText(),
                        artworkUrl = if (isLiked) VibraLikedSongsCoverUri else yt.thumbnail,
                        kind = MediaCardKind.Playlist,
                        onOpen = { actions.open(yt) },
                        onPlay = { actions.play(yt) },
                        onRadio = yt.radioEndpoint?.let { { actions.startRadio(yt) } },
                        onLongClick = { actions.showMenu(yt) },
                    )
                }

                else -> null
            }
        }

        is HomeShelfItem.Spotify -> {
            val eyebrow = if (isReleaseSectionTitle(shelfTitle)) labels.newReleaseEyebrow else labels.featuredEyebrow
            when (val sp = item) {
                is SpotifyHomeFeedItem.Album ->
                    HomeSpotlightEntry(
                        id = "sp_alb_${sp.id}",
                        eyebrow = eyebrow,
                        metaTag = labels.albumLabel,
                        title = sp.name,
                        subtitle = sp.subtitleText(),
                        artworkUrl = sp.imageUrl,
                        kind = MediaCardKind.Album,
                        onOpen = { onOpenSpotify(sp) },
                        onPlay = { onPlaySpotifyItem(sp) },
                        onRadio = null,
                    )

                is SpotifyHomeFeedItem.Playlist ->
                    HomeSpotlightEntry(
                        id = "sp_pl_${sp.id}",
                        eyebrow = eyebrow,
                        metaTag = labels.playlistLabel,
                        title = sp.name,
                        subtitle = sp.subtitleText(),
                        artworkUrl = sp.imageUrl,
                        kind = MediaCardKind.Playlist,
                        onOpen = { onOpenSpotify(sp) },
                        onPlay = { onPlaySpotifyItem(sp) },
                        onRadio = null,
                    )

                is SpotifyHomeFeedItem.Artist -> null
            }
        }
    }

private fun isReleaseSectionTitle(title: String?): Boolean {
    if (title.isNullOrBlank()) return false
    val lower = title.lowercase()
    return "new" in lower || "release" in lower || "nuov" in lower || "uscit" in lower || "novit" in lower
}

private fun inferMediaKindFromBrowseId(browseId: String?): MediaCardKind =
    when {
        browseId.isNullOrBlank() -> MediaCardKind.Album
        browseId.startsWith("UC") -> MediaCardKind.Artist
        browseId.startsWith("VL") || browseId.startsWith("PL") || browseId.startsWith("RD") -> MediaCardKind.Playlist
        else -> MediaCardKind.Album
    }

private const val HeroReserveKey = "hero_reserve"
private const val SongListMin = 4
private const val SeenAfterMillis = 800L
private const val SeenItemsPerSection = 5
private const val MixMarker = "mix"
private const val MaxSpotlights = 2
private const val MaxSimilarAnchors = 3
