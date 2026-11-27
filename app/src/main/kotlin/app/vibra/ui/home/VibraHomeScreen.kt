/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, FlowPreview::class)

package app.vibra.ui.home

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import app.vibra.ui.components.LocalVibraHazeState
import app.vibra.ui.components.RefreshLogoState
import app.vibra.ui.components.ShelfEntry
import app.vibra.ui.components.VibraElevation
import app.vibra.ui.components.VibraFloatingTopBar
import app.vibra.ui.components.VibraGlassPillButton
import app.vibra.ui.components.VibraHomeHeaderGrid
import app.vibra.ui.components.VibraHomeVibraSkeleton
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.components.VibraMessageCard
import app.vibra.ui.components.VibraPrimaryWhiteButton
import app.vibra.ui.components.VibraPullToRefresh
import app.vibra.ui.navigation.VibraItemActions
import app.vibra.ui.navigation.rememberVibraItemActions
import app.vibra.ui.shell.VibraRoutes
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraEmotionalShapes
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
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
import moe.rukamori.archivetune.utils.makeTimeString
import moe.rukamori.archivetune.viewmodels.HomeViewModel

/*
 * ─────────────────────────────────────────────────────────────────────────────────────
 *  HOME (Figma 02a · Homepage & Homepage - scrolled, 1:1)
 * ─────────────────────────────────────────────────────────────────────────────────────
 *   1. Upper half-screen tilted (-7.29°) 3×3 progressive-blur (10→30) cover grid
 *   2. Centered official Vibra wave logo (design-assets/logo.svg)
 *   3. Hero row: "For You" (36 sp Bold) + "Let the vibe flow" (20 sp Medium white) +
 *      frosted glass Play pill (56 dp, real Haze blur over backdropHaze)
 *   4. Dynamic deduplicated Noir feed (zero legacy blocks, zero duplicate For You/Mixes):
 *        LargeGrid (1 + 2×2) → +songs (4 rows) → QuickGrid (3×3) → MixGrid (1 + 2×2)
 *        → dynamic continuation shelves (algo-v2 + Spotify + YouTube paginated)
 *   5. Scrolled TopBar (sibling over scrollFeedHaze): [Logo | naked "For You" | Play pill]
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

    // Track lingered recommendations so endless home avoids repeating them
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
        val headerCoverUrls =
            remember(homeUi, algoPlan) {
                buildList {
                    homeUi?.quickPicks.orEmpty().mapNotNullTo(this) { it.thumbnailUrl }
                    homeUi?.remoteQuickPicks?.items.orEmpty().mapNotNullTo(this) { it.thumbnail }
                    homeUi?.keepListening.orEmpty().mapNotNullTo(this) { it.thumbnailUrl }
                    homeUi?.homePage?.sections.orEmpty().flatMap { it.items }.mapNotNullTo(this) { it.thumbnail }
                }.distinct().take(9)
            }

        val dynamicFeed =
            success?.let {
                buildDynamicHomeFeed(
                    ui = it.uiState,
                    feedId = feedId,
                    plan = algoPlan,
                    spotifyFeed = spotifyFeed,
                    onForYou = playForYou,
                    onOpenSpotify = { item -> algoHome.openSpotifyItem(item, navController) },
                    onPlaySpotifyMix = { playlist -> algoHome.playSpotifyMix(playlist, connection) },
                    actions = actions,
                    navController = navController,
                )
            }

        val density = LocalDensity.current
        val collapseTriggerPx = with(density) { 180.dp.toPx() }
        val scrollOffsetPx: () -> Float = {
            val first = listState.layoutInfo.visibleItemsInfo.firstOrNull()
            when {
                first == null -> 0f
                first.index == 0 -> first.offset.toFloat()
                else -> -collapseTriggerPx * 2f
            }
        }
        val scrollProgress: () -> Float = {
            val first = listState.layoutInfo.visibleItemsInfo.firstOrNull()
            when {
                first == null -> 0f
                first.index > 1 -> 1f
                first.index == 1 -> 1f
                else -> ((-first.offset - with(density) { 72.dp.toPx() }) / collapseTriggerPx).coerceIn(0f, 1f)
            }
        }

        // 2-tier sibling Haze architecture (zero self-recursion!):
        // - backdropHaze: captures background + tilted 3x3 blurred header for Hero Play & glass cards
        // - scrollFeedHaze: captures backdrop + LazyColumn for the sibling Scrolled TopBar & top fade
        val backdropHaze = rememberHazeState()
        val scrollFeedHaze = rememberHazeState()

        BoxWithConstraints(
            modifier = travel.fillMaxSize().background(VibraNoir.Back),
        ) {
            val headerHeight = (maxHeight * 0.50f).coerceIn(390.dp, 460.dp)

            // ── Layer 0 + Layer 1 (source for Scrolled TopBar) ──────────────────
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .hazeSource(state = scrollFeedHaze, zIndex = 0f),
            ) {
                // Layer 0: Half-screen tilted 3x3 progressive-blur (10->30) header + ambient backdrop
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .hazeSource(state = backdropHaze, zIndex = 0f),
                ) {
                    VibraHomeHeaderGrid(
                        coverUrls = headerCoverUrls,
                        headerHeight = headerHeight,
                        scrollProgress = scrollProgress,
                        scrollOffsetPx = scrollOffsetPx,
                    )
                }

                // Centered official wave logo in upper half-screen header (fades out as scrolled topbar appears)
                HomeHeaderWaveLogo(
                    state = logoState,
                    topPadding = topPadding,
                    scrollOffsetPx = scrollOffsetPx,
                    scrollProgress = scrollProgress,
                )

                // Layer 1: Scrolling dynamic feed (receives backdropHaze so Hero Play & cards blur live!)
                CompositionLocalProvider(LocalVibraHazeState provides backdropHaze) {
                    LazyColumn(
                        state = listState,
                        contentPadding =
                            PaddingValues(
                                top = topPadding,
                                bottom = bottomPadding + 24.dp,
                            ),
                        verticalArrangement = Arrangement.spacedBy(15.dp),
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .testTag(if (success != null) "home_content" else "home_loading")
                                .semantics { testTagsAsResourceId = true },
                    ) {
                        // Upper header breathing room so the 3x3 blurred grid fills ~half screen above the feed
                        item(key = LogoSpacerKey) {
                            Spacer(Modifier.fillMaxWidth().height(172.dp))
                        }

                        // Hero Row: "For You" (36 sp Bold) + "Let the vibe flow" (20 sp Medium white) + blurred Play pill
                        item(key = "for_you_hero") {
                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = VibraDimens.Gutter)
                                        .graphicsLayer {
                                            alpha = (1f - scrollProgress() * 1.4f).coerceIn(0f, 1f)
                                        },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.vibra_for_you),
                                        style =
                                            MaterialTheme.typography.displaySmall.copy(
                                                fontSize = 36.sp,
                                                fontWeight = FontWeight.Bold,
                                                lineHeight = 40.sp,
                                            ),
                                        color = VibraNoir.Accent,
                                        modifier = Modifier.semantics { heading() },
                                    )
                                    Text(
                                        text = stringResource(R.string.vibra_let_the_vibe_flow),
                                        style =
                                            MaterialTheme.typography.titleLarge.copy(
                                                fontSize = 20.sp,
                                                fontWeight = FontWeight.Medium,
                                                lineHeight = 24.sp,
                                            ),
                                        color = VibraNoir.Accent,
                                    )
                                }

                                VibraGlassPillButton(
                                    text = stringResource(R.string.play),
                                    icon = VibraIcons.Play,
                                    onClick = playForYou,
                                    height = VibraDimens.PillButtonHeight,
                                    iconSize = 20.dp,
                                    useRealBlur = true,
                                    shadowElevation = VibraElevation.Level3,
                                )
                            }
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
                                val feed = dynamicFeed ?: return@LazyColumn
                                val ui = current.uiState

                                // 1. Hero Album/Playlist Bento (1 + 2x2)
                                if (feed.heroAlbums.isNotEmpty()) {
                                    item(key = "home_large_grid") {
                                        HomeLargeGridCard(
                                            items = feed.heroAlbums,
                                            modifier = Modifier.padding(horizontal = VibraDimens.Gutter),
                                        )
                                    }
                                }

                                // 2. +songs grouped glass card (4 tracks)
                                if (feed.heroSongs.isNotEmpty()) {
                                    item(key = "home_songs_card") {
                                        HomeSongsCard(
                                            songs = feed.heroSongs,
                                            modifier = Modifier.padding(horizontal = VibraDimens.Gutter),
                                        )
                                    }
                                }

                                // 3. Quick Grid (3x3 quick picks)
                                if (feed.quickGridItems.size >= 3) {
                                    item(key = "home_quick_grid") {
                                        HomeQuickGridCard(
                                            items = feed.quickGridItems,
                                            modifier = Modifier.padding(horizontal = VibraDimens.Gutter),
                                        )
                                    }
                                }

                                // 4. Mix Grid (1 + 2x2 stylized mixes — emitted ONCE)
                                feed.mixGrid?.let { mixes ->
                                    item(key = "home_mix_grid") {
                                        HomeMixGridCard(
                                            primary = mixes.primary,
                                            secondary = mixes.secondary,
                                            modifier = Modifier.padding(horizontal = VibraDimens.Gutter),
                                        )
                                    }
                                }

                                // 5. Dynamic continuation shelves (deduplicated, uniform Figma cards)
                                feed.continuationShelves.forEach { module ->
                                    when (module) {
                                        is DynamicHomeModule.SongsShelf -> {
                                            item(key = module.key) {
                                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                                    if (!module.title.isNullOrBlank()) {
                                                        HomeSectionHeaderRow(
                                                            title = module.title,
                                                            onSeeAll = module.onSeeAll,
                                                        )
                                                    }
                                                    HomeSongsCard(
                                                        songs = module.songs,
                                                        modifier = Modifier.padding(horizontal = VibraDimens.Gutter),
                                                    )
                                                }
                                            }
                                        }

                                        is DynamicHomeModule.LargeGridShelf -> {
                                            item(key = module.key) {
                                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                                    if (!module.title.isNullOrBlank()) {
                                                        HomeSectionHeaderRow(
                                                            title = module.title,
                                                            onSeeAll = module.onSeeAll,
                                                        )
                                                    }
                                                    HomeLargeGridCard(
                                                        items = module.items,
                                                        modifier = Modifier.padding(horizontal = VibraDimens.Gutter),
                                                    )
                                                }
                                            }
                                        }

                                        is DynamicHomeModule.CarouselShelf -> {
                                            item(key = module.key) {
                                                HomeAlbumCarouselSection(
                                                    title = module.title.orEmpty(),
                                                    items = module.items,
                                                    onSeeAll = module.onSeeAll,
                                                )
                                            }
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
            }

            // ── Layer 2: Sibling Scrolled TopBar (blurred over scrollFeedHaze) ──
            CompositionLocalProvider(LocalVibraHazeState provides scrollFeedHaze) {
                VibraFloatingTopBar(
                    onBack = null,
                    title = stringResource(R.string.vibra_for_you),
                    titleStyle =
                        MaterialTheme.typography.headlineMedium.copy(
                            fontSize = 27.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                    scrollProgress = scrollProgress,
                    showTopFadeOnScroll = true,
                    leadingContent = {
                        Icon(
                            painter = painterResource(VibraIcons.VibraLogo),
                            contentDescription = stringResource(R.string.app_name),
                            tint = VibraNoir.Accent.copy(alpha = 0.78f),
                            modifier =
                                Modifier
                                    .size(width = 46.dp, height = 32.dp)
                                    .graphicsLayer { alpha = scrollProgress() }
                                    .clickable {
                                        scope.launch { listState.animateScrollToItem(0) }
                                    },
                        )
                    },
                    trailingContent = {
                        Box(modifier = Modifier.graphicsLayer { alpha = scrollProgress() }) {
                            VibraGlassPillButton(
                                text = stringResource(R.string.play),
                                icon = VibraIcons.Play,
                                onClick = playForYou,
                                height = 44.dp,
                                iconSize = 16.dp,
                                useRealBlur = true,
                                shadowElevation = VibraElevation.Level2,
                            )
                        }
                    },
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            }
        }
    }
}

@Composable
private fun HomeHeaderWaveLogo(
    state: RefreshLogoState,
    topPadding: androidx.compose.ui.unit.Dp,
    scrollOffsetPx: () -> Float,
    scrollProgress: () -> Float,
) {
    val appName = stringResource(R.string.app_name)
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = topPadding + 34.dp)
                .graphicsLayer {
                    val p = scrollProgress()
                    val pull = state.pull()
                    alpha = ((1f - p * 1.35f) * (0.76f + pull * 0.24f)).coerceIn(0f, 1f)
                    translationY = (scrollOffsetPx() * 0.45f).coerceAtMost(0f)
                    val s = 1f + pull * 0.12f
                    scaleX = s
                    scaleY = s
                },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(VibraIcons.VibraLogo),
            contentDescription = appName,
            tint = VibraNoir.Accent,
            modifier = Modifier.size(width = 62.dp, height = 43.dp),
        )
    }
}

// ── Dynamic Feed Data Assembly (Strict Global Deduplication) ────────────────────

private data class DynamicMixGrid(
    val primary: HomeMixEntry,
    val secondary: List<HomeMixEntry>,
)

private sealed interface DynamicHomeModule {
    val key: String

    data class SongsShelf(
        override val key: String,
        val title: String?,
        val songs: List<HomeSongEntry>,
        val onSeeAll: (() -> Unit)?,
    ) : DynamicHomeModule

    data class LargeGridShelf(
        override val key: String,
        val title: String?,
        val items: List<HomeMediaCard>,
        val onSeeAll: (() -> Unit)?,
    ) : DynamicHomeModule

    data class CarouselShelf(
        override val key: String,
        val title: String?,
        val items: List<HomeMediaCard>,
        val onSeeAll: (() -> Unit)?,
    ) : DynamicHomeModule
}

private data class DynamicHomeFeed(
    val heroAlbums: List<HomeMediaCard>,
    val heroSongs: List<HomeSongEntry>,
    val quickGridItems: List<HomeMediaCard>,
    val mixGrid: DynamicMixGrid?,
    val continuationShelves: List<DynamicHomeModule>,
)

@Composable
private fun buildDynamicHomeFeed(
    ui: HomeUiState,
    feedId: String?,
    plan: AlgoHomePlan,
    spotifyFeed: SpotifyHomeFeed?,
    onForYou: () -> Unit,
    onOpenSpotify: (SpotifyHomeFeedItem) -> Unit,
    onPlaySpotifyMix: (SpotifyHomeFeedItem.Playlist) -> Unit,
    actions: VibraItemActions,
    navController: NavController,
): DynamicHomeFeed {
    val seenIds = HashSet<String>()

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

    // 1. Hero LargeGrid (1 + 2x2): prefer albums/playlists from keepListening & top shelves
    val albumCandidates =
        buildList {
            ui.keepListening.filter { it !is Song }.forEach { add(it.toHomeMediaCard(actions)) }
            blendedShelves
                .filterNot { it.isPersonalMixShelf }
                .flatMap { it.items }
                .forEach { shelfItem ->
                    val isCollection =
                        when (shelfItem) {
                            is HomeShelfItem.YouTube -> shelfItem.item is AlbumItem || shelfItem.item is PlaylistItem
                            is HomeShelfItem.Spotify -> true
                        }
                    if (isCollection) add(shelfItem.toHomeMediaCard(actions, onOpenSpotify))
                }
            // Fallback to keepListening songs or quickPicks if user has fewer than 5 collections
            ui.keepListening.filterIsInstance<Song>().forEach { add(it.toHomeMediaCard(actions)) }
            ui.quickPicks.forEach { add(it.toHomeMediaCard(actions)) }
            ui.remoteQuickPicks?.items.orEmpty().forEach { add(it.toShelfEntry(actions).toHomeMediaCard()) }
        }
    val heroAlbums = albumCandidates.mapNotNull { it.takeIfFresh() }.take(5)

    // 2. Hero +songs (4 tracks): prefer algo MOMENT / local quickPicks / remote quickPicks
    val localPicks = ui.quickPicks
    val remoteSongs = ui.remoteQuickPicks?.items.orEmpty().filterIsInstance<SongItem>()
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
                    ),
                )
            }
        }
    val heroSongs = songCandidates.mapNotNull { it.takeIfFresh() }.take(4)

    // 3. Quick Grid (3x3 = 9 square covers)
    val quickGridCandidates =
        buildList {
            localPicks.forEach { add(it.toHomeMediaCard(actions)) }
            remoteSongs.forEach { add(it.toShelfEntry(actions).toHomeMediaCard()) }
            ui.keepListening.forEach { add(it.toHomeMediaCard(actions)) }
            blendedShelves
                .filterNot { it.isPersonalMixShelf }
                .flatMap { it.items }
                .forEach { add(it.toHomeMediaCard(actions, onOpenSpotify)) }
        }
    val quickGridItems = quickGridCandidates.mapNotNull { it.takeIfFresh() }.take(9)

    // 4. Mix Grid (1 + 2x2): Your Mix + up to 4 real YouTube/Spotify mixes (ONCE, no duplicates)
    val ytMixes =
        (ui.homePage?.sections.orEmpty().flatMap { it.items } + ui.accountPlaylists)
            .filterIsInstance<PlaylistItem>()
            .filter { it.title.contains(MixMarker, ignoreCase = true) }
            .distinctBy { it.id }
    val mixCandidates =
        HomeFeedBlender.selectForYouMixes(youtubeMixes = ytMixes, spotifyFeed = spotifyFeed, limit = 4)
    val secondaryPalette =
        listOf(
            VibraNoir.MixGreen to MixShapeKind.Sunny,
            VibraNoir.MixPurple to MixShapeKind.Burst,
            VibraNoir.MixPurple to MixShapeKind.Burst,
            VibraNoir.MixGreen to MixShapeKind.Sunny,
        )
    val secondaryMixes =
        mixCandidates.mapIndexed { idx, candidate ->
            val (color, shape) = secondaryPalette[idx % secondaryPalette.size]
            val mixId =
                when (candidate) {
                    is ForYouMixCandidate.YouTube -> candidate.item.id
                    is ForYouMixCandidate.Spotify -> "sp_mix_${candidate.item.id}"
                }
            seenIds.add(mixId)
            HomeMixEntry(
                id = mixId,
                label = candidate.label,
                color = color,
                shapeKind = shape,
                onClick = {
                    when (candidate) {
                        is ForYouMixCandidate.YouTube -> actions.play(candidate.item)
                        is ForYouMixCandidate.Spotify -> onPlaySpotifyMix(candidate.item)
                    }
                },
            )
        }
    val mixGrid =
        DynamicMixGrid(
            primary =
                HomeMixEntry(
                    id = "your_mix_primary",
                    label = stringResource(R.string.vibra_for_you),
                    color = VibraNoir.MixRed,
                    shapeKind = MixShapeKind.Cookie,
                    onClick = onForYou,
                ),
            secondary = secondaryMixes,
        )

    // 5. Dynamic Continuation Shelves (algo-v2 Discoveries/Rotation + blended YT/Spotify shelves + Forgotten)
    val continuation = mutableListOf<DynamicHomeModule>()

    val algoTitles =
        mapOf(
            AlgoHomeSection.Kind.DISCOVERIES to stringResource(R.string.vibra_algo_discoveries),
            AlgoHomeSection.Kind.ROTATION to stringResource(R.string.vibra_algo_rotation),
        )
    listOf(AlgoHomeSection.Kind.DISCOVERIES, AlgoHomeSection.Kind.ROTATION).forEach { kind ->
        val section = plan.section(kind) ?: return@forEach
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
                    )
                }.mapNotNull { it.takeIfFresh() }
                .take(4)
        if (freshSongs.isNotEmpty()) {
            continuation +=
                DynamicHomeModule.SongsShelf(
                    key = "algo_${section.key}",
                    title = algoTitles[kind],
                    songs = freshSongs,
                    onSeeAll = null,
                )
        }
    }

    var visualToggle = 0
    blendedShelves.forEach { shelf ->
        // Avoid duplicating personal mixes already featured in MixGrid
        if (shelf.isPersonalMixShelf && secondaryMixes.isNotEmpty()) return@forEach
        val onSeeAll = shelf.browseId?.let { id -> { navController.navigate("browse/$id") } }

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
                        )
                    }.mapNotNull { it.takeIfFresh() }
                    .take(4)
            if (freshSongs.isNotEmpty()) {
                continuation +=
                    DynamicHomeModule.SongsShelf(
                        key = "shelf_songs_${shelf.key}",
                        title = shelf.title,
                        songs = freshSongs,
                        onSeeAll = onSeeAll,
                    )
            }
            return@forEach
        }

        val freshCards =
            shelf.items
                .map { it.toHomeMediaCard(actions, onOpenSpotify) }
                .mapNotNull { it.takeIfFresh() }
        if (freshCards.isEmpty()) return@forEach

        val useLargeGrid = freshCards.size >= 5 && (visualToggle++ % 2 == 1)
        continuation +=
            if (useLargeGrid) {
                DynamicHomeModule.LargeGridShelf(
                    key = "shelf_grid_${shelf.key}",
                    title = shelf.title,
                    items = freshCards.take(5),
                    onSeeAll = onSeeAll,
                )
            } else {
                DynamicHomeModule.CarouselShelf(
                    key = "shelf_carousel_${shelf.key}",
                    title = shelf.title,
                    items = freshCards.take(10),
                    onSeeAll = onSeeAll,
                )
            }
    }

    // Forgotten favorites at tail
    val forgottenTitle = stringResource(R.string.forgotten_favorites)
    val forgottenSongs =
        ui.forgottenFavorites
            .mapIndexed { idx, song ->
                HomeSongEntry(
                    id = song.id,
                    title = song.song.title,
                    artist = song.artists.joinToString { it.name },
                    duration = song.song.duration.takeIf { it > 0 }?.let { makeTimeString(it * 1000L) },
                    artworkUrl = song.song.thumbnailUrl,
                    onClick = { actions.playSongs(ui.forgottenFavorites, idx, forgottenTitle) },
                    onLongClick = { actions.showMenu(song) },
                )
            }.mapNotNull { it.takeIfFresh() }
            .take(4)
    if (forgottenSongs.isNotEmpty()) {
        continuation +=
            DynamicHomeModule.SongsShelf(
                key = "forgotten_favorites",
                title = forgottenTitle,
                songs = forgottenSongs,
                onSeeAll = null,
            )
    }

    return DynamicHomeFeed(
        heroAlbums = heroAlbums,
        heroSongs = heroSongs,
        quickGridItems = quickGridItems,
        mixGrid = mixGrid,
        continuationShelves = continuation,
    )
}

private fun ShelfEntry.toHomeMediaCard(): HomeMediaCard =
    HomeMediaCard(
        id = key,
        title = title,
        subtitle = subtitle,
        artworkUrl = thumbnailUrl,
        onClick = onClick,
        onLongClick = onLongClick,
    )

private fun LocalItem.toHomeMediaCard(actions: VibraItemActions): HomeMediaCard {
    val entry = toShelfEntry(actions)
    val icon =
        when (this) {
            is Song -> R.drawable.music_note
            is Album -> R.drawable.album
            is Artist -> R.drawable.artist
            is Playlist -> R.drawable.queue_music
        }
    return HomeMediaCard(
        id = id,
        title = entry.title,
        subtitle = entry.subtitle,
        artworkUrl = entry.thumbnailUrl,
        fallbackIcon = icon,
        onClick = entry.onClick,
        onLongClick = entry.onLongClick,
    )
}

private fun HomeShelfItem.toHomeMediaCard(
    actions: VibraItemActions,
    onOpenSpotify: (SpotifyHomeFeedItem) -> Unit,
): HomeMediaCard =
    when (this) {
        is HomeShelfItem.YouTube -> {
            val entry = item.toShelfEntry(actions)
            val icon =
                when (item) {
                    is SongItem -> R.drawable.music_note
                    is AlbumItem -> R.drawable.album
                    is ArtistItem -> R.drawable.artist
                    is PlaylistItem -> R.drawable.queue_music
                    else -> R.drawable.album
                }
            HomeMediaCard(
                id = item.id,
                title = entry.title,
                subtitle = entry.subtitle,
                artworkUrl = entry.thumbnailUrl,
                fallbackIcon = icon,
                onClick = entry.onClick,
                onLongClick = entry.onLongClick,
            )
        }

        is HomeShelfItem.Spotify -> {
            val entry = item.toShelfEntry(onClick = { onOpenSpotify(item) })
            HomeMediaCard(
                id = "sp_${entry.key}",
                title = entry.title,
                subtitle = entry.subtitle,
                artworkUrl = entry.thumbnailUrl,
                fallbackIcon = R.drawable.queue_music,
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

private const val LogoSpacerKey = "logo_spacer"
private const val SongListMin = 4
private const val SeenAfterMillis = 800L
private const val SeenItemsPerSection = 5
private const val MixMarker = "mix"
