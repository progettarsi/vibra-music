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
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlin.math.abs
import kotlin.random.Random
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.R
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
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.pages.HomePage
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeed
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem
import moe.rukamori.archivetune.ui.utils.navigateToArtist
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

        val liveDynamicFeed =
            success?.let {
                buildDynamicHomeFeed(
                    ui = it.uiState,
                    feedId = feedId,
                    plan = algoPlan,
                    spotifyFeed = spotifyFeed,
                    refreshGeneration = refreshGeneration,
                    onForYou = playForYou,
                    onOpenSpotify = { item -> algoHome.openSpotifyItem(item, navController) },
                    onPlaySpotifyMix = { playlist -> algoHome.playSpotifyMix(playlist, connection) },
                    actions = actions,
                    navController = navController,
                )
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

        // Single screen-level HazeState (`scrollFeedHaze`) layered via Haze 2.0.1 zIndex:
        // - Layer 0   (zIndex = 0f):   Pre-blurred 3×3 header grid + radial edge glows
        // - Layer 0.5 (zIndex = 0.5f): Hero subtitle ("Let the vibe flow") passing behind content
        // - Layer 1   (zIndex = 1f):   Scrolling bento feed (cards blur zIndex < 1f -> stacks over base blur)
        // - Layer 2   (unwrapped):     Morphing TopBar, EdgeFade & Play pill (blur zIndex 0 + 0.5 + 1)
        val scrollFeedHaze = app.vibra.ui.components.rememberScreenHazeSource()
        val showBehindHeroSubtitle by remember {
            derivedStateOf { headerState.progress < 0.48f }
        }

        CompositionLocalProvider(LocalVibraHazeState provides scrollFeedHaze) {
            BoxWithConstraints(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(VibraNoir.Back)
                        .vibraCollapsibleHeaderPointerWatcher(headerState),
            ) {
                val viewportWidth = maxWidth
                val headerHeight = (maxHeight * 0.50f).coerceIn(390.dp, 460.dp)

                // ── Layer 0 (zIndex = 0f): Fixed pre-blurred 3×3 grid + subtle Noir edge glows ──
                // Does NOT receive `travel`, so pulling to refresh never cuts the top background!
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .hazeSource(state = scrollFeedHaze, zIndex = 0f),
                ) {
                    VibraHomeHeaderGrid(
                        coverUrls = headerCoverUrls,
                        headerHeight = headerHeight,
                        scrollProgress = scrollProgress,
                        scrollOffsetPx = scrollOffsetPx,
                        pullProgress = logoState.pull,
                        isRefreshing = isRefreshing,
                    )
                }

                // ── Layer 0.5 (zIndex = 0.5f): Hero subtitle ("Let the vibe flow") behind scrolling content ──
                if (showBehindHeroSubtitle) {
                    val density = LocalDensity.current
                    val gutterPx = with(density) { VibraDimens.Gutter.toPx() }
                    val statusTopPx = with(density) { topPadding.toPx() }
                    val subStartY = statusTopPx + with(density) { 222.dp.toPx() }
                    val subEndY = statusTopPx + with(density) { 188.dp.toPx() }
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .hazeSource(state = scrollFeedHaze, zIndex = 0.5f),
                    ) {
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

                // ── Layer 1 (zIndex = 1f): Scrolling dynamic feed (cards blur Layer 0 + Layer 0.5) ──
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .hazeSource(state = scrollFeedHaze, zIndex = 1f),
                ) {
                    LazyColumn(
                        state = listState,
                        contentPadding =
                            PaddingValues(
                                top = topPadding,
                                bottom = bottomPadding + 24.dp,
                            ),
                        verticalArrangement = Arrangement.spacedBy(20.dp),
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
                                .testTag(if (success != null) "home_content" else "home_loading")
                                .semantics { testTagsAsResourceId = true },
                    ) {
                        // Dynamic header spacer: shrinks smoothly 254 dp -> 82 dp in layout phase (0 recompositions!)
                        item(key = HeroReserveKey) {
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

                        when (val current = state) {
                            HomeScreenState.Loading ->
                                item(key = "vibra_skeleton") {
                                    Box(Modifier.padding(horizontal = VibraDimens.Gutter)) {
                                        VibraHomeVibraSkeleton()
                                    }
                                }

                            HomeScreenState.Empty ->
                                item(key = "empty") {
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
                                item(key = "error") {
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

                                // 100% dynamic vertical Vibra blocks (ZERO carousels, ZERO horizontal decks)
                                if (feed.modules.isEmpty() && upcomingReleases.isNotEmpty()) {
                                    item(key = "home_upcoming_releases") {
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
                                    item(key = module.key) {
                                        val animMod =
                                            Modifier.animateItem(
                                                fadeInSpec = tween(320),
                                                fadeOutSpec = tween(200),
                                                placementSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                            )
                                        RenderSingleHomeBlock(
                                            block = module,
                                            modifier = animMod,
                                        )
                                    }
                                    if (index == 0 && upcomingReleases.isNotEmpty()) {
                                        item(key = "home_upcoming_releases") {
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
                                    item(key = "load_more_$continuation") {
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
                                    item(key = "loading_more") {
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

            // ── Layer 2: Choreographed Morphing Header (0 recompositions per frame!) ──
            // Single Logo + Single "For You" + Single blurred "Play" pill smoothly gliding &
            // scaling from Hero positions (t=0) into the compact Scrolled TopBar (t=1).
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
            height = topPadding + 148.dp,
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
    modifier: Modifier = Modifier,
) {
    val cardMod = Modifier.padding(horizontal = VibraDimens.Gutter)
    when (block) {
        is DynamicHomeModule.QuickGrid -> {
            HomeQuickGridCard(
                items = block.items,
                modifier = modifier.then(cardMod),
            )
        }

        is DynamicHomeModule.MixGrid -> {
            HomeMixGridCard(
                primary = block.primary,
                secondary = block.secondary,
                modifier = modifier.then(cardMod),
            )
        }

        is DynamicHomeModule.SongsShelf -> {
            HomeSongsCard(
                songs = block.songs,
                artworkSize = VibraDimens.RowThumbnail,
                rowHeight = 58.dp,
                rowSpacing = 4.dp,
                showDuration = false,
                framed = false,
                modifier = modifier.then(cardMod),
            )
        }

        is DynamicHomeModule.LargeGridShelf -> {
            HomeLargeGridCard(
                items = block.items,
                modifier = modifier.then(cardMod),
            )
        }

        is DynamicHomeModule.QuadGridShelf -> {
            HomeQuadGridCard(
                items = block.items,
                modifier = modifier.then(cardMod),
            )
        }
    }
}

// ── Dynamic Feed Data Assembly (Zero Fixed Blocks · Zero Carousels · Pure Vertical Feed) ──

private sealed interface DynamicHomeModule {
    val key: String
    val visualFamily: Int
    val headerTitle: String? get() = null
    val headerSeeAll: (() -> Unit)? get() = null

    data class QuickGrid(
        override val key: String,
        val items: List<HomeMediaCard>,
    ) : DynamicHomeModule {
        override val visualFamily: Int = 1
    }

    data class MixGrid(
        override val key: String,
        val primary: HomeMixEntry,
        val secondary: List<HomeMixEntry>,
    ) : DynamicHomeModule {
        override val visualFamily: Int = 2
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
        override val headerTitle: String? get() = title
        override val headerSeeAll: (() -> Unit)? get() = onSeeAll
    }
}

private data class DynamicHomeFeed(
    val modules: List<DynamicHomeModule>,
)

private data class ScoredHomeModule(
    val module: DynamicHomeModule,
    val score: Float,
)

@Composable
private fun buildDynamicHomeFeed(
    ui: HomeUiState,
    feedId: String?,
    plan: AlgoHomePlan,
    spotifyFeed: SpotifyHomeFeed?,
    refreshGeneration: Int,
    onForYou: () -> Unit,
    onOpenSpotify: (SpotifyHomeFeedItem) -> Unit,
    onPlaySpotifyMix: (SpotifyHomeFeedItem.Playlist) -> Unit,
    actions: VibraItemActions,
    navController: NavController,
): DynamicHomeFeed {
    val seenIds = HashSet<String>()
    val likedTitle = stringResource(R.string.liked)

    fun HomeMediaCard.takeIfFresh(): HomeMediaCard? = if (seenIds.add(id)) this else null

    fun HomeSongEntry.takeIfFresh(): HomeSongEntry? = if (seenIds.add(id)) this else null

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

    val localPicks = ui.quickPicks
    val remoteSongs = ui.remoteQuickPicks?.items.orEmpty().filterIsInstance<SongItem>()

    // ── Build Candidate Modules (Quick Picks collected first so it ALWAYS gets top-tier variety!) ──

    // A. Quick Grid (3x3 Speed Dial) — explicitly mixes Songs, Albums, Playlists & Artists
    val speedDialSongs =
        (localPicks.map { it.toHomeMediaCard(actions) } +
            remoteSongs.map { it.toHomeMediaCard(actions) } +
            ui.keepListening.filterIsInstance<Song>().map { it.toHomeMediaCard(actions) })
    val speedDialAlbums =
        (ui.keepListening.filterIsInstance<Album>().map { it.toHomeMediaCard(actions) } +
            blendedShelves
                .filterNot { it.isPersonalMixShelf }
                .flatMap { it.items }
                .mapNotNull {
                    val yt = (it as? HomeShelfItem.YouTube)?.item as? AlbumItem ?: return@mapNotNull null
                    yt.toHomeMediaCard(actions)
                })
    val speedDialPlaylists =
        (ui.keepListening.filterIsInstance<Playlist>().map { it.toHomeMediaCard(actions, likedTitle) } +
            ui.accountPlaylists.map { it.toHomeMediaCard(actions, likedTitle) } +
            blendedShelves
                .filterNot { it.isPersonalMixShelf }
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

    // B. Featured Album/Playlist Bento (1 + 2x2)
    val albumCandidates =
        buildList {
            ui.keepListening.filter { it is Album || it is Playlist }.forEach { add(it.toHomeMediaCard(actions, likedTitle)) }
            blendedShelves
                .filterNot { it.isPersonalMixShelf }
                .flatMap { it.items }
                .forEach { shelfItem ->
                    val isCollection =
                        when (shelfItem) {
                            is HomeShelfItem.YouTube -> shelfItem.item is AlbumItem || shelfItem.item is PlaylistItem
                            is HomeShelfItem.Spotify -> true
                        }
                    if (isCollection) add(shelfItem.toHomeMediaCard(actions, onOpenSpotify, likedTitle))
                }
            ui.keepListening.filterIsInstance<Artist>().forEach { add(it.toHomeMediaCard(actions)) }
            ui.keepListening.filterIsInstance<Song>().forEach { add(it.toHomeMediaCard(actions)) }
            ui.quickPicks.forEach { add(it.toHomeMediaCard(actions)) }
            ui.remoteQuickPicks?.items.orEmpty().forEach { add(it.toHomeMediaCard(actions)) }
        }.sortedByDescending { !it.artworkUrl.isNullOrBlank() }
    val featuredAlbums = albumCandidates.mapNotNull { it.takeIfFresh() }.take(5)

    // C. +songs grouped glass card (4 tracks from algo MOMENT / quickPicks)
    val songCandidates =
        buildList {
            plan.section(AlgoHomeSection.Kind.MOMENT)?.songs.orEmpty().forEach { meta ->
                add(
                    HomeSongEntry(
                        id = meta.id,
                        title = meta.title,
                        artist = meta.artists.joinToString { it.name },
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
                        artworkUrl = item.thumbnail,
                        onClick = { actions.open(item) },
                        onLongClick = { actions.showMenu(item) },
                        isExplicit = item.explicit,
                    ),
                )
            }
        }
    val featuredSongs = songCandidates.mapNotNull { it.takeIfFresh() }.take(4)

    // D. Mix Grid (1 + 2x2): distinct procedural colors + paired outlined MD3 shapes, tap opens playlist
    val ytMixes =
        (ui.homePage?.sections.orEmpty().flatMap { it.items } + ui.accountPlaylists)
            .filterIsInstance<PlaylistItem>()
            .filter { it.title.contains(MixMarker, ignoreCase = true) }
            .distinctBy { it.id }
    val mixCandidates =
        HomeFeedBlender.selectForYouMixes(youtubeMixes = ytMixes, spotifyFeed = spotifyFeed, limit = 4)

    val usedColorIndices = HashSet<Int>()
    fun nextDistinctColor(seedKey: String): Color {
        var idx = abs(seedKey.hashCode()) % MixVibrantPalette.size
        while (!usedColorIndices.add(idx) && usedColorIndices.size < MixVibrantPalette.size) {
            idx = (idx + 1) % MixVibrantPalette.size
        }
        return MixVibrantPalette[idx]
    }
    fun shapeFor(seedKey: String, slot: Int): MixShapeKind {
        val all = MixShapeKind.entries
        return all[abs(seedKey.hashCode() + slot * 31) % all.size]
    }

    val primaryColor = nextDistinctColor("your_mix_primary")
    val secondaryMixes = mutableListOf<HomeMixEntry>()
    mixCandidates.forEachIndexed { idx, candidate ->
        val mixId =
            when (candidate) {
                is ForYouMixCandidate.YouTube -> candidate.item.id
                is ForYouMixCandidate.Spotify -> "sp_mix_${candidate.item.id}"
            }
        seenIds.add(mixId)
        secondaryMixes +=
            HomeMixEntry(
                id = mixId,
                label = candidate.label,
                color = nextDistinctColor(mixId),
                shapeKind = shapeFor(mixId, idx + 1),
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
    if (secondaryMixes.size < 4) {
        val fallbackPlaylists =
            (ui.accountPlaylists +
                blendedShelves
                    .flatMap { it.items }
                    .mapNotNull { (it as? HomeShelfItem.YouTube)?.item as? PlaylistItem })
                .distinctBy { it.id }
                .filter { it.id !in seenIds }
        for (pl in fallbackPlaylists) {
            if (secondaryMixes.size >= 4) break
            seenIds.add(pl.id)
            val slot = secondaryMixes.size + 1
            secondaryMixes +=
                HomeMixEntry(
                    id = pl.id,
                    label = pl.title,
                    color = nextDistinctColor(pl.id),
                    shapeKind = shapeFor(pl.id, slot),
                    onClick = { actions.open(pl) },
                    onLongClick = { actions.play(pl) },
                )
        }
    }

    val mixModule =
        DynamicHomeModule.MixGrid(
            key = "home_mix_grid",
            primary =
                HomeMixEntry(
                    id = "your_mix_primary",
                    label = stringResource(R.string.vibra_for_you),
                    color = primaryColor,
                    shapeKind = shapeFor("your_mix_primary", 0),
                    onClick = onForYou,
                    onLongClick = onForYou,
                ),
            secondary = secondaryMixes,
        )

    // ── Dynamic Algorithmic Pool (ZERO fixed slots · ZERO sparse/single-item blocks!) ──
    val pool = mutableListOf<ScoredHomeModule>()
    val looseCards = mutableListOf<HomeMediaCard>()
    val looseSongs = mutableListOf<HomeSongEntry>()

    // Quick Picks gets top algorithmic priority (lands at index 0 most often, or index 1)
    if (quickGridItems.size >= 6) {
        pool +=
            ScoredHomeModule(
                module = DynamicHomeModule.QuickGrid(key = "home_quick_grid", items = quickGridItems),
                score = rng.nextFloat() * 0.95f,
            )
    } else {
        looseCards += quickGridItems
    }
    // Featured albums, songs & mixes compete organically alongside algo/blended shelves (no fixed positions!)
    if (featuredAlbums.size >= 5) {
        pool +=
            ScoredHomeModule(
                module =
                    DynamicHomeModule.LargeGridShelf(
                        key = "home_large_grid",
                        title = null,
                        items = featuredAlbums,
                        onSeeAll = null,
                    ),
                score = 0.65f + rng.nextFloat() * 3.4f,
            )
    } else {
        looseCards += featuredAlbums
    }
    if (featuredSongs.size >= 3) {
        pool +=
            ScoredHomeModule(
                module =
                    DynamicHomeModule.SongsShelf(
                        key = "home_songs_card",
                        title = null,
                        songs = featuredSongs,
                        onSeeAll = null,
                    ),
                score = 0.65f + rng.nextFloat() * 3.4f,
            )
    } else {
        looseSongs += featuredSongs
    }
    if (secondaryMixes.size >= 2) {
        pool +=
            ScoredHomeModule(
                module = mixModule,
                score = 0.90f + rng.nextFloat() * 3.6f,
            )
    }

    // Algo-v2 Discoveries & Rotation
    val algoTitles =
        mapOf(
            AlgoHomeSection.Kind.DISCOVERIES to stringResource(R.string.vibra_algo_discoveries),
            AlgoHomeSection.Kind.ROTATION to stringResource(R.string.vibra_algo_rotation),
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
                        DynamicHomeModule.SongsShelf(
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

    // Blended YouTube + Spotify shelves interleaved dynamically with the core modules
    blendedShelves.forEachIndexed { shelfIdx, shelf ->
        if (shelf.isPersonalMixShelf && secondaryMixes.isNotEmpty()) return@forEachIndexed
        val onSeeAll = shelf.browseId?.let { id -> { navController.navigate("browse/$id") } }
        val baseScore = 1.2f + shelfIdx * 1.05f + rng.nextFloat() * 2.4f

        val ytSongs = shelf.items.mapNotNull { (it as? HomeShelfItem.YouTube)?.item as? SongItem }
        if (ytSongs.size >= SongListMin && ytSongs.size * 10 >= shelf.items.size * 6) {
            val freshSongs =
                ytSongs
                    .map { item ->
                        HomeSongEntry(
                            id = item.id,
                            title = item.title,
                            artist = item.artists.joinToString { it.name },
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
                            DynamicHomeModule.SongsShelf(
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

        val freshCards =
            shelf.items
                .map { it.toHomeMediaCard(actions, onOpenSpotify, likedTitle) }
                .mapNotNull { it.takeIfFresh() }
        if (freshCards.isEmpty()) return@forEachIndexed

        // Zero flat carousels, ZERO horizontal block decks & ZERO sparse/single-item blocks:
        //  - 5+ items -> full 1+2×2 LargeGrid (leftovers stay on Home via looseCards consolidation)
        //  - 4 items -> full 2×2 QuadGrid
        //  - 1..3 items -> folded into looseCards to form full blocks (never wasted as single-item blocks!)
        when {
            freshCards.size >= 5 -> {
                pool +=
                    ScoredHomeModule(
                        module =
                            DynamicHomeModule.LargeGridShelf(
                                key = "shelf_grid_${shelf.key}",
                                title = shelf.title,
                                items = freshCards.take(5),
                                onSeeAll = onSeeAll,
                            ),
                        score = baseScore,
                    )
                looseCards += freshCards.drop(5)
            }

            freshCards.size == 4 -> {
                pool +=
                    ScoredHomeModule(
                        module =
                            DynamicHomeModule.QuadGridShelf(
                                key = "shelf_quad_${shelf.key}",
                                title = shelf.title,
                                items = freshCards,
                                onSeeAll = onSeeAll,
                            ),
                        score = baseScore,
                    )
            }

            else -> {
                looseCards += freshCards
            }
        }
    }

    // Forgotten favorites dynamically scored in the lower half
    val forgottenTitle = stringResource(R.string.forgotten_favorites)
    val forgottenSongs =
        ui.forgottenFavorites
            .mapIndexed { idx, song ->
                HomeSongEntry(
                    id = song.id,
                    title = song.song.title,
                    artist = song.artists.joinToString { it.name },
                    artworkUrl = song.song.thumbnailUrl,
                    onClick = { actions.playSongs(ui.forgottenFavorites, idx, forgottenTitle) },
                    onLongClick = { actions.showMenu(song) },
                    isExplicit = song.song.explicit,
                )
            }.mapNotNull { it.takeIfFresh() }
            .take(4)
    if (forgottenSongs.size >= 3) {
        pool +=
            ScoredHomeModule(
                module =
                    DynamicHomeModule.SongsShelf(
                        key = "forgotten_favorites",
                        title = forgottenTitle,
                        songs = forgottenSongs,
                        onSeeAll = null,
                    ),
                score = 3.5f + rng.nextFloat() * 3.0f,
            )
    } else {
        looseSongs += forgottenSongs
    }

    // Consolidate leftover cards & songs into full, dense blocks (discard any <4 / <3 orphans)
    var consolidatedIdx = 0
    var cardCursor = 0
    while (looseCards.size - cardCursor >= 4) {
        val remaining = looseCards.size - cardCursor
        val chunk =
            if (remaining >= 5) {
                looseCards.subList(cardCursor, cardCursor + 5).toList().also { cardCursor += 5 }
            } else {
                looseCards.subList(cardCursor, cardCursor + 4).toList().also { cardCursor += 4 }
            }
        val consolidatedModule =
            if (chunk.size >= 5) {
                DynamicHomeModule.LargeGridShelf(
                    key = "consolidated_grid_${consolidatedIdx++}",
                    title = null,
                    items = chunk,
                    onSeeAll = null,
                )
            } else {
                DynamicHomeModule.QuadGridShelf(
                    key = "consolidated_quad_${consolidatedIdx++}",
                    title = null,
                    items = chunk,
                    onSeeAll = null,
                )
            }
        pool += ScoredHomeModule(module = consolidatedModule, score = 2.6f + rng.nextFloat() * 3.5f)
    }
    looseSongs.chunked(4).forEachIndexed { idx, chunk ->
        if (chunk.size >= 3) {
            pool +=
                ScoredHomeModule(
                    module =
                        DynamicHomeModule.SongsShelf(
                            key = "consolidated_songs_$idx",
                            title = null,
                            songs = chunk,
                            onSeeAll = null,
                        ),
                    score = 2.6f + rng.nextFloat() * 3.5f,
                )
        }
    }

    // Sort by algorithmic score, keeping every block directly in the vertical Home feed,
    // and anti-clump consecutive rows so identical visual families don't stack back-to-back.
    val ordered = pool.sortedBy { it.score }.map { it.module }.toMutableList()
    for (i in 1 until ordered.size) {
        if (ordered[i].visualFamily == ordered[i - 1].visualFamily) {
            val swapIdx =
                ((i + 1) until minOf(ordered.size, i + 4)).firstOrNull { j ->
                    ordered[j].visualFamily != ordered[i - 1].visualFamily
                }
            if (swapIdx != null) {
                val tmp = ordered[i]
                ordered[i] = ordered[swapIdx]
                ordered[swapIdx] = tmp
            }
        }
    }

    return DynamicHomeFeed(modules = ordered)
}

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
            is SongItem -> MediaCardKind.Song
            is AlbumItem -> MediaCardKind.Album
            is ArtistItem -> MediaCardKind.Artist
            is PlaylistItem -> MediaCardKind.Playlist
            else -> MediaCardKind.Album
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
        .filter { it.items.isNotEmpty() && !VibraEmotionalShapes.isExcludedCategory(it.title) }
        .mapIndexed { idx, section ->
            HomeShelf(
                key = section.blockKey(),
                title = section.contentTitle(),
                source = HomeShelfSource.YOUTUBE,
                items = section.items.map { HomeShelfItem.YouTube(it) },
                browseId = section.endpoint?.browseId,
                isPersonalMixShelf = section.title.contains(MixMarker, ignoreCase = true),
                originalIndex = idx,
            )
        }

private const val HeroReserveKey = "hero_reserve"
private const val SongListMin = 4
private const val SeenAfterMillis = 800L
private const val SeenItemsPerSection = 5
private const val MixMarker = "mix"
