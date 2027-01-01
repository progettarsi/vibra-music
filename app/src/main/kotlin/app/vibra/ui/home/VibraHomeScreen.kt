/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, FlowPreview::class)

package app.vibra.ui.home

import android.widget.Toast
import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.algo.home.AlgoHomeViewModel
import app.vibra.domain.playback.LocalPlaybackFacade
import app.vibra.domain.settings.rememberVibraSetting
import app.vibra.home.SpotifyHomeActionResolver
import app.vibra.startup.StartupWork
import app.vibra.ui.components.EdgePosition
import app.vibra.ui.components.LocalVibraBlurStack
import app.vibra.ui.components.LocalVibraHazeState
import app.vibra.ui.components.LocalVibraSharedBlur
import app.vibra.ui.components.ProvideVibraBlurStack
import app.vibra.ui.components.RefreshLogoState
import app.vibra.ui.components.VibraBlurRegion
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.VibraEdgeFade
import app.vibra.ui.components.VibraGlassIconButton
import app.vibra.ui.components.VibraHomeHeaderGrid
import app.vibra.ui.components.VibraHomeVibraSkeleton
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.components.VibraLogoMark
import app.vibra.ui.components.VibraMessageCard
import app.vibra.ui.components.VibraPrimaryWhiteButton
import app.vibra.ui.components.VibraPullToRefresh
import app.vibra.ui.components.VibraSharedBlurLayer
import app.vibra.ui.components.rememberQuantizedEdgeBlur
import app.vibra.ui.components.rememberScreenHazeSource
import app.vibra.ui.components.rememberUpcomingReleaseReminderController
import app.vibra.ui.components.rememberVibraCollapsibleHeaderState
import app.vibra.ui.components.rememberVibraSharedBlurLayer
import app.vibra.ui.components.vibraCollapsibleHeaderPointerWatcher
import app.vibra.ui.components.vibraCollapsibleHeaderSpacer
import app.vibra.ui.components.vibraSharedBlurSource
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.rememberVibraRevealSession
import app.vibra.ui.motion.vibraRevealOnEnter
import app.vibra.ui.navigation.VibraItemActions
import app.vibra.ui.navigation.rememberVibraItemActions
import app.vibra.ui.shell.VibraRoutes
import app.vibra.ui.theme.LocalVibraContentSurfaceTint
import app.vibra.ui.theme.LocalVibraLayoutMetrics
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme
import app.vibra.ui.theme.VibraWidthClass
import kotlin.math.roundToInt
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.BuildConfig
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.HomeSeparatePodcastsKey
import moe.rukamori.archivetune.constants.HomeShowSectionTitlesKey
import moe.rukamori.archivetune.constants.HomeStyle
import moe.rukamori.archivetune.constants.HomeStyleKey
import moe.rukamori.archivetune.home.HomeAction
import moe.rukamori.archivetune.home.HomeScreenState
import moe.rukamori.archivetune.home.HomeUiState
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.models.EpisodeItem
import moe.rukamori.archivetune.innertube.models.PodcastItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.pages.HomePage
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem
import moe.rukamori.archivetune.ui.component.LocalMenuState
import moe.rukamori.archivetune.ui.utils.navigateToArtist
import moe.rukamori.archivetune.utils.isLocalMediaId
import moe.rukamori.archivetune.viewmodels.HomeViewModel

private const val MobileHeroReserveKey = "mobile_hero_reserve"
private const val MobileSeenAfterMillis = 1_200L
private const val MobileSeenItemsPerSection = 5
private val MobileTracklistHorizontalPadding = 12.dp
private val HomeNeutralPlayingGlowFallback = Color(0xFFD6D8DE)

/**
 * Root Homepage entry point:
 * - [HomeStyle.CLASSIC] -> [VibraClassicHome] (preserved untouched).
 * - [VibraWidthClass.EXPANDED] (`>= 600.dp`, Tablet / Foldable) -> [VibraHomeTabletLegacy] (preserved intact).
 * - Mobile (`< 600.dp`) -> Pure Black `#000000` OLED editorial rewrite with isolated recomposition scopes.
 */
@Composable
fun VibraHomeScreen(
    navController: NavController,
    viewModel: HomeViewModel,
) {
    val homeStyleName by rememberVibraSetting(HomeStyleKey, defaultValue = HomeStyle.VIBRA.name)
    val homeStyle = HomeStyle.entries.firstOrNull { it.name == homeStyleName } ?: HomeStyle.VIBRA
    val widthClass = LocalVibraLayoutMetrics.current.widthClass

    if (homeStyle == HomeStyle.VIBRA && widthClass == VibraWidthClass.EXPANDED) {
        VibraHomeTabletLegacy(
            navController = navController,
            viewModel = viewModel,
        )
        return
    }

    val forYou: ForYouViewModel = hiltViewModel()
    val algoHome: AlgoHomeViewModel = hiltViewModel()
    val connection = LocalPlaybackFacade.current
    val context = LocalContext.current
    val state by viewModel.screenState.collectAsStateWithLifecycle()
    val showingCache by viewModel.showingCachedHome.collectAsStateWithLifecycle()
    val actions = rememberVibraItemActions(navController)
    val vibraListState = rememberLazyListState()
    val classicListState = rememberLazyListState()

    val success = state as? HomeScreenState.Success
    val homeUi = success?.uiState

    HomeStartupVisibilityEffect(
        state = state,
        showingCache = showingCache,
        algoHome = algoHome,
    )

    val toastHost = app.vibra.ui.components.LocalVibraToastHost.current
    val forYouUnavailableMsg = stringResource(R.string.vibra_for_you_unavailable)
    val latestHomeUi by rememberUpdatedState(homeUi)
    val playForYou: () -> Unit =
        remember(forYou, connection, toastHost, context, forYouUnavailableMsg) {
            {
                forYou.play(latestHomeUi, connection) {
                    if (toastHost != null) {
                        toastHost.show(text = forYouUnavailableMsg)
                    } else {
                        Toast.makeText(context, forYouUnavailableMsg, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

    val feedSections by rememberUpdatedState(homeUi?.homePage?.sections.orEmpty())
    val feedId = homeUi?.homePage?.sections?.firstOrNull()?.mobileBlockKey()

    // Keep ForYou hero preview (covers + top 3 artists) synced off-main-thread
    LaunchedEffect(homeUi) {
        forYou.updatePreview(homeUi)
    }

    // Endless home: record lingered items so recommendations stay fresh (strictly scoped to VIBRA listState)
    LaunchedEffect(homeStyle, vibraListState) {
        if (homeStyle != HomeStyle.VIBRA) return@LaunchedEffect
        val reported = mutableSetOf<String>()
        snapshotFlow {
            val info = vibraListState.layoutInfo.visibleItemsInfo
            var hash = info.size
            for (i in info.indices) {
                hash = 31 * hash + info[i].key.hashCode()
            }
            hash
        }
            .debounce(MobileSeenAfterMillis)
            .collect {
                val visibleKeys = vibraListState.layoutInfo.visibleItemsInfo.map { it.key.toString() }
                val seen =
                    feedSections
                        .filter { section ->
                            val key = section.mobileBlockKey()
                            visibleKeys.any { it.contains(key) || it.contains(key.hashCode().toUInt().toString()) } &&
                                reported.add(key)
                        }.flatMap { it.items.take(MobileSeenItemsPerSection) }
                if (seen.isNotEmpty()) viewModel.markHomeItemsShown(seen)

                val currentFeed = algoHome.composedFeed.value
                if (currentFeed != null && currentFeed.blocks.isNotEmpty()) {
                    val visibleKeySet = visibleKeys.toHashSet()
                    val visibleBlocks = currentFeed.blocks.filter { it.key in visibleKeySet }
                    if (visibleBlocks.isNotEmpty()) {
                        algoHome.recordVisibleBlocks(visibleBlocks, currentFeed.sessionId)
                    }
                }
            }
    }

    val showSectionTitles by rememberVibraSetting(HomeShowSectionTitlesKey, defaultValue = false)
    val separatePodcasts by rememberVibraSetting(HomeSeparatePodcastsKey, defaultValue = false)
    var contentMode by remember { mutableStateOf(HomeContentMode.MUSIC) }

    val podcastChip =
        remember(homeUi?.homePage?.chips) {
            homeUi?.homePage?.chips.orEmpty().firstOrNull { HomeLayoutComposer.isPodcastKeyword(it.title) }
        }
    LaunchedEffect(separatePodcasts) {
        if (!separatePodcasts && contentMode != HomeContentMode.MUSIC) {
            contentMode = HomeContentMode.MUSIC
        }
    }
    LaunchedEffect(homeStyle, separatePodcasts, contentMode, podcastChip, homeUi?.selectedChip) {
        if (homeStyle != HomeStyle.VIBRA) return@LaunchedEffect
        val activeChip = homeUi?.selectedChip
        if (separatePodcasts && contentMode == HomeContentMode.PODCASTS) {
            if (podcastChip != null && activeChip != podcastChip) {
                viewModel.onAction(HomeAction.SelectChip(podcastChip))
            }
        } else if (activeChip != null) {
            // Clear any filter chip left selected in Home Classica (e.g. Podcasts) asynchronously
            // without blocking the Main Thread when returning to Home VIBRA.
            viewModel.onAction(HomeAction.SelectChip(null))
        }
    }

    val likedTitle = stringResource(R.string.liked)
    val yourMixesKicker = stringResource(R.string.vibra_home_kicker_your_mixes)
    val yourFavouritesKicker = stringResource(R.string.vibra_home_kicker_your_favourites)
    val newReleaseLabel = stringResource(R.string.vibra_home_new_release)
    val albumLabel = stringResource(R.string.vibra_detail_album)
    val epLabel = stringResource(R.string.ep)
    val singleLabel = stringResource(R.string.release_type_single)
    val playlistLabel = stringResource(R.string.vibra_detail_playlist)
    val podcastsLabel = stringResource(R.string.vibra_home_tab_podcasts)
    val artistsLabel = stringResource(R.string.vibra_home_section_artists)
    val mixesLabel = stringResource(R.string.vibra_home_section_mixes)
    val songsLabel = stringResource(R.string.vibra_home_section_songs)
    val discoveriesLabel = stringResource(R.string.vibra_algo_discoveries)
    val rotationLabel = stringResource(R.string.vibra_algo_rotation)
    val forgottenLabel = stringResource(R.string.forgotten_favorites)
    val forYouLabel = stringResource(R.string.vibra_for_you)
    val composerLabels =
        remember(
            likedTitle,
            yourMixesKicker,
            yourFavouritesKicker,
            newReleaseLabel,
            albumLabel,
            epLabel,
            singleLabel,
            playlistLabel,
            podcastsLabel,
            artistsLabel,
            mixesLabel,
            songsLabel,
            discoveriesLabel,
            rotationLabel,
            forgottenLabel,
            forYouLabel,
        ) {
            HomeComposerLabels(
                likedTitle = likedTitle,
                yourMixesKicker = yourMixesKicker,
                yourFavouritesKicker = yourFavouritesKicker,
                newReleaseLabel = newReleaseLabel,
                albumLabel = albumLabel,
                epLabel = epLabel,
                singleLabel = singleLabel,
                playlistLabel = playlistLabel,
                podcastsLabel = podcastsLabel,
                artistsLabel = artistsLabel,
                mixesLabel = mixesLabel,
                songsLabel = songsLabel,
                discoveriesLabel = discoveriesLabel,
                rotationLabel = rotationLabel,
                forgottenLabel = forgottenLabel,
                forYouLabel = forYouLabel,
            )
        }

    // Register scroll-position readers & push external Home UI inputs into AlgoHomeViewModel's
    // internal reactive pipeline so Compose never has to collect plan / spotifyFeed /
    // spotifyNewReleases / upcomingReleases / composedSessionNonceState at root.
    DisposableEffect(algoHome, homeStyle, vibraListState, classicListState) {
        val activeListState = if (homeStyle == HomeStyle.CLASSIC) classicListState else vibraListState
        algoHome.attachScrollStateReaders(
            visibleShelfPrefix = {
                val visibleRows = activeListState.firstVisibleItemIndex + activeListState.layoutInfo.visibleItemsInfo.size
                if (activeListState.firstVisibleItemIndex <= 1) 0 else (visibleRows - 3).coerceAtLeast(1)
            },
            isAtTop = { vibraListState.firstVisibleItemIndex <= 1 },
        )
        onDispose {
            algoHome.clearScrollStateReaders()
        }
    }

    LaunchedEffect(
        homeStyle,
        homeUi,
        feedId,
        showingCache,
        separatePodcasts,
        contentMode,
        composerLabels,
    ) {
        algoHome.syncHomePipeline(
            homeStyle = homeStyle,
            homeUi = homeUi,
            feedId = feedId,
            showingCachedHome = showingCache,
            separatePodcasts = separatePodcasts,
            isPodcastMode = contentMode == HomeContentMode.PODCASTS,
            labels = composerLabels,
        )
    }

    // Proactive infinite scroll pagination for VIBRA Home only (Classic Home manages its own pagination).
    // Keep isLoadingMore out of effect keys (read via rememberUpdatedState) so a transient failure
    // cooldown never traps snapshotFlow permanently on true without re-triggering.
    val currentContinuation = homeUi?.homePage?.continuation
    val isLoadingMoreState by rememberUpdatedState(homeUi?.isLoadingMore == true)
    LaunchedEffect(homeStyle, vibraListState, currentContinuation, showingCache) {
        if (homeStyle != HomeStyle.VIBRA || currentContinuation == null || showingCache) return@LaunchedEffect
        snapshotFlow {
            val layout = vibraListState.layoutInfo
            val total = layout.totalItemsCount
            val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= (total - 4).coerceAtLeast(0)
        }.distinctUntilChanged().collect { nearEnd ->
            if (nearEnd && !isLoadingMoreState) {
                viewModel.onAction(HomeAction.LoadMore(currentContinuation))
            }
        }
    }

    val onRefresh: () -> Unit =
        remember(viewModel, algoHome) {
            {
                // HomeViewModel.refresh() runs YTM + SpotifyHomeRepository + QuickPicks in parallel
                // with independent timeouts; existing content stays crisp & interactive until swapped.
                viewModel.onAction(HomeAction.Refresh)
                algoHome.refreshUpcomingReleases(force = true)
            }
        }
    val onToggleClassicChip: (HomePage.Chip?) -> Unit =
        remember(viewModel) { { chip -> viewModel.onAction(HomeAction.SelectChip(chip)) } }
    val onClassicRefresh: () -> Unit =
        remember(viewModel) { { viewModel.onAction(HomeAction.Refresh) } }
    val onClassicLoadMore: (String?) -> Unit =
        remember(viewModel) { { cont -> viewModel.onAction(HomeAction.LoadMore(cont)) } }

    VibraPullToRefresh(
        isRefreshing = homeUi?.isRefreshing == true,
        onRefresh = onRefresh,
    ) { travel, logoState ->
        if (homeStyle == HomeStyle.CLASSIC) {
            VibraClassicHomeRoute(
                state = state,
                algoHome = algoHome,
                forYou = forYou,
                logoState = logoState,
                listState = classicListState,
                navController = navController,
                actions = actions,
                onToggleChip = onToggleClassicChip,
                onRefresh = onClassicRefresh,
                onLoadMore = onClassicLoadMore,
                modifier = travel,
            )
            return@VibraPullToRefresh
        }

        // ── Pure Black OLED Mobile Homepage ─────────────────────────────────────────
        val isRefreshing = logoState.isRefreshing
        val bottomPadding = LocalPlayerAwareWindowInsets.current.asPaddingValues().calculateBottomPadding()
        val topPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val density = LocalDensity.current

        // Single-pass shared RenderNode blur DAG (satisfies VibraBlurArchitectureGuardTest 100%)
        val scrollFeedHaze = rememberScreenHazeSource()
        val backdropBlur = rememberVibraSharedBlurLayer("HomeBackdrop", minCaptureIntervalMs = 32L)
        val screenChromeBlur =
            rememberVibraSharedBlurLayer(
                label = "HomeChrome",
                region = VibraBlurRegion.TopStrip(220.dp),
                minCaptureIntervalMs = 32L,
            )

        CompositionLocalProvider(LocalVibraHazeState provides scrollFeedHaze) {
            BoxWithConstraints(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black),
            ) {
                val viewportWidth = maxWidth
                val extraHeroClearance = 16.dp
                val heroContentHeight = ((maxHeight * 0.42f) + extraHeroClearance).coerceIn(326.dp, 406.dp)
                val headerHeight = heroContentHeight + topPadding
                val compactHeight = 82.dp
                val morphDistance = (heroContentHeight - compactHeight).coerceIn(220.dp, 332.dp)
                val morphDistancePx = with(density) { morphDistance.toPx() }
                val headerState =
                    rememberVibraCollapsibleHeaderState(
                        listState = vibraListState,
                        morphDistance = morphDistance,
                    )
                val scrollProgress: () -> Float =
                    remember(headerState) { { headerState.progress.coerceIn(0f, 1f) } }
                val scrollOffsetPx: () -> Float =
                    remember(headerState, morphDistancePx) { { -headerState.progress.coerceIn(0f, 1f) * morphDistancePx } }
                val onLogoClick: () -> Unit =
                    remember(headerState) { { headerState.expandToHero() } }

                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .vibraCollapsibleHeaderPointerWatcher(headerState),
                ) {
                    // ── Layer 0 + 0.5 + 1 + 2 recorded ONCE into screenChromeBlur (top 200 dp strip) ──
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .vibraSharedBlurSource(
                                    layer = screenChromeBlur,
                                    enabled = { headerState.progress > 0.004f },
                                ),
                    ) {
                        // ── Layer 0 + 0.5 + 1 recorded ONCE into backdropBlur (frozen once hero collapsed) ──
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .vibraSharedBlurSource(
                                        layer = backdropBlur,
                                        frozen = { headerState.progress >= 0.995f && !isRefreshing && logoState.pull() <= 0.001f },
                                    ),
                        ) {
                            VibraMobileHeroBackdropScope(
                                forYou = forYou,
                                sourcesInFlight = viewModel.forYouSourcesInFlight,
                                algoHome = algoHome,
                                headerHeight = headerHeight,
                                scrollProgress = scrollProgress,
                                scrollOffsetPx = scrollOffsetPx,
                                pullProgress = logoState.pull,
                                isRefreshing = isRefreshing,
                            )
                        }

                        // ── Layer 2: Flat LazyColumn feed (isolated recomposition scope) ──
                        val heroSpacerModifier =
                            Modifier
                                .fillMaxWidth()
                                .vibraCollapsibleHeaderSpacer(
                                    state = headerState,
                                    compactHeight = compactHeight,
                                    morphDistance = morphDistance,
                                )
                        ProvideHomeContentSurfaceTint(backdropBlur = backdropBlur) {
                            VibraMobileFeedColumn(
                                state = state,
                                homeUi = homeUi,
                                algoHome = algoHome,
                                forYou = forYou,
                                viewModel = viewModel,
                                navController = navController,
                                actions = actions,
                                vibraListState = vibraListState,
                                headerNestedScroll = headerState.nestedScrollConnection,
                                heroSpacerModifier = heroSpacerModifier,
                                topPadding = topPadding,
                                bottomPadding = bottomPadding,
                                showSectionTitles = showSectionTitles,
                                separatePodcasts = separatePodcasts,
                                contentMode = contentMode,
                                onSelectContentMode = { contentMode = it },
                                likedTitle = likedTitle,
                                playForYou = playForYou,
                                travelModifier = travel,
                            )
                        }
                    }

                    // ── Layer 3: Morphing Hero / TopBar (isolated recomposition scope, samples shared blur in 1 pass!) ──
                    CompositionLocalProvider(LocalVibraSharedBlur provides screenChromeBlur) {
                        VibraMobileHeaderScope(
                            forYou = forYou,
                            viewportWidth = viewportWidth,
                            heroContentHeight = heroContentHeight,
                            topPadding = topPadding,
                            logoState = logoState,
                            scrollProgress = scrollProgress,
                            backdropBlur = backdropBlur,
                            screenChromeBlur = screenChromeBlur,
                            onLogoClick = onLogoClick,
                            onPlayForYou = playForYou,
                            modifier = Modifier.align(Alignment.TopCenter),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProvideHomeContentSurfaceTint(
    backdropBlur: VibraSharedBlurLayer,
    content: @Composable () -> Unit,
) {
    val playingGlow = rememberHomePlayingGlowColor()
    val chroma =
        maxOf(playingGlow.red, playingGlow.green, playingGlow.blue) -
            minOf(playingGlow.red, playingGlow.green, playingGlow.blue)
    val contentTint =
        if (playingGlow.alpha > 0.01f && playingGlow != HomeNeutralPlayingGlowFallback && chroma > 0.04f) {
            playingGlow
        } else {
            Color.Unspecified
        }
    val currentStack = LocalVibraBlurStack.current
    val blackBlurStack =
        remember(currentStack) {
            if (currentStack.backgroundColor == Color.Black) {
                currentStack
            } else {
                currentStack.copy(backgroundColor = Color.Black)
            }
        }
    CompositionLocalProvider(
        LocalVibraSharedBlur provides backdropBlur,
        LocalVibraBlurStack provides blackBlurStack,
        LocalVibraContentSurfaceTint provides contentTint,
        content = content,
    )
}

@Composable
private fun HomeStartupVisibilityEffect(
    state: HomeScreenState,
    showingCache: Boolean,
    algoHome: AlgoHomeViewModel,
) {
    @Suppress("StateFlowValueCalledInComposition")
    val hasPartialContent by remember(algoHome) {
        algoHome.composedFeed
            .map { it?.blocks?.isNotEmpty() == true }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = algoHome.composedFeed.value?.blocks?.isNotEmpty() == true)

    ReportDrawnWhen { state != HomeScreenState.Loading || hasPartialContent }
    LaunchedEffect(state is HomeScreenState.Success, hasPartialContent) {
        if (state is HomeScreenState.Success || hasPartialContent) {
            val source = if (showingCache) "cache" else "content"
            androidx.compose.runtime.withFrameNanos { }
            androidx.compose.runtime.withFrameNanos { }
            StartupWork.homeVisible(source)
        }
    }
}

@Composable
private fun VibraClassicHomeRoute(
    state: HomeScreenState,
    algoHome: AlgoHomeViewModel,
    forYou: ForYouViewModel,
    logoState: RefreshLogoState,
    listState: LazyListState,
    navController: NavController,
    actions: VibraItemActions,
    onToggleChip: (HomePage.Chip?) -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val algoPlan by algoHome.plan.collectAsStateWithLifecycle()
    val spotifyFeed by algoHome.spotifyFeed.collectAsStateWithLifecycle()
    @Suppress("StateFlowValueCalledInComposition")
    val previewCoverUrls by remember(forYou) {
        forYou.preview
            .map { it.coverUrls }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = forYou.preview.value.coverUrls)
    val onOpenSpotify: (SpotifyHomeFeedItem) -> Unit =
        remember(algoHome, navController) {
            { item ->
                algoHome.recordShelfItemInteraction(app.vibra.home.HomeShelfItem.Spotify(item))
                algoHome.openSpotifyItem(item, navController)
            }
        }
    val onRecordShelfItemClick: (app.vibra.home.HomeShelfItem) -> Unit =
        remember(algoHome) {
            { item -> algoHome.recordShelfItemInteraction(item) }
        }
    val onRecordVisibleShelfItems: (List<app.vibra.home.HomeShelfItem>, String) -> Unit =
        remember(algoHome) {
            { items, sessionId -> algoHome.recordVisibleShelfItems(items, sessionId) }
        }
    VibraClassicHome(
        state = state,
        algoPlan = algoPlan,
        spotifyFeed = spotifyFeed,
        listState = listState,
        navController = navController,
        actions = actions,
        onToggleChip = onToggleChip,
        onRefresh = onRefresh,
        onLoadMore = onLoadMore,
        onOpenSpotify = onOpenSpotify,
        onRecordShelfItemClick = onRecordShelfItemClick,
        onRecordVisibleShelfItems = onRecordVisibleShelfItems,
        modifier = modifier,
        logoState = logoState,
        previewCoverUrls = previewCoverUrls,
    )
}

@Composable
private fun VibraMobileHeroBackdropScope(
    sourcesInFlight: kotlinx.coroutines.flow.StateFlow<Int>,
    forYou: ForYouViewModel,
    algoHome: AlgoHomeViewModel,
    headerHeight: Dp,
    scrollProgress: () -> Float,
    scrollOffsetPx: () -> Float,
    pullProgress: () -> Float,
    isRefreshing: Boolean,
) {
    @Suppress("StateFlowValueCalledInComposition")
    val previewCovers by remember(forYou) {
        forYou.preview
            .map { it.coverUrls }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = forYou.preview.value.coverUrls)

    val ambientCovers by remember(algoHome) {
        algoHome.composedFeed
            .map { it?.ambientCoverUrls ?: emptyImmutableItems() }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = algoHome.composedFeed.value?.ambientCoverUrls ?: emptyImmutableItems())

    val pendingSources by sourcesInFlight.collectAsStateWithLifecycle()
    val preparingPreview by forYou.preparingPreview.collectAsStateWithLifecycle()
    val headerCoverUrls = if (previewCovers.isNotEmpty()) previewCovers else ambientCovers

    // Layer 0.25: Tilted (-20°) progressive-blur For You cover grid (dissolves cleanly to alpha=0)
    VibraHomeHeaderGrid(
        coverUrls = headerCoverUrls,
        headerHeight = headerHeight,
        scrollProgress = scrollProgress,
        scrollOffsetPx = scrollOffsetPx,
        pullProgress = pullProgress,
        isRefreshing = isRefreshing,
        preparingPreview = preparingPreview || pendingSources > 0,
        rotationDegrees = -20f,
        pureBlackCanvas = true,
        showLegacyEdgeGlows = false,
    )

    // Layer 0.75: Isolated bottom circular glow tinted from currently playing track
    HomeBottomPlayingGlow()
}

@Composable
private fun VibraMobileHeaderScope(
    forYou: ForYouViewModel,
    viewportWidth: Dp,
    heroContentHeight: Dp,
    topPadding: Dp,
    logoState: RefreshLogoState,
    scrollProgress: () -> Float,
    backdropBlur: VibraSharedBlurLayer,
    screenChromeBlur: VibraSharedBlurLayer,
    onLogoClick: () -> Unit,
    onPlayForYou: () -> Unit,
    modifier: Modifier = Modifier,
) {
    @Suppress("StateFlowValueCalledInComposition")
    val featuredArtists by remember(forYou) {
        forYou.preview
            .map { it.featuredArtists }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = forYou.preview.value.featuredArtists)

    val dynamicArtistsSubtitle =
        remember(featuredArtists) {
            featuredArtists.joinToString(", ")
        }.ifBlank { stringResource(R.string.vibra_for_you_subtitle) }

    MobileMorphingHomeHeader(
        viewportWidth = viewportWidth,
        heroContentHeight = heroContentHeight,
        topPadding = topPadding,
        logoState = logoState,
        artistsSubtitle = dynamicArtistsSubtitle,
        scrollProgress = scrollProgress,
        backdropBlur = backdropBlur,
        screenChromeBlur = screenChromeBlur,
        onLogoClick = onLogoClick,
        onPlayForYou = onPlayForYou,
        modifier = modifier,
    )
}

@Composable
private fun VibraMobileFeedColumn(
    state: HomeScreenState,
    homeUi: HomeUiState?,
    algoHome: AlgoHomeViewModel,
    forYou: ForYouViewModel,
    viewModel: HomeViewModel,
    navController: NavController,
    actions: VibraItemActions,
    vibraListState: LazyListState,
    headerNestedScroll: NestedScrollConnection,
    heroSpacerModifier: Modifier,
    topPadding: Dp,
    bottomPadding: Dp,
    showSectionTitles: Boolean,
    separatePodcasts: Boolean,
    contentMode: HomeContentMode,
    onSelectContentMode: (HomeContentMode) -> Unit,
    likedTitle: String,
    playForYou: () -> Unit,
    travelModifier: Modifier,
) {
    // Cached / existing feed stays 100% crisp, opaque, clickable and scrollable during refresh.
    // Fresh data swaps atomically when ready without blurring or dimming the list.
    val displayedFeed by algoHome.composedFeed.collectAsStateWithLifecycle()
    val reminderController = rememberUpcomingReleaseReminderController()
    val connection = LocalPlaybackFacade.current
    val menuState = LocalMenuState.current
    val scope = rememberCoroutineScope()

    // Unified single-pass interaction handlers (with Offline Tap Guard)
    val offlineAvailability = app.vibra.network.LocalOfflineAvailability.current
    val anchors = app.vibra.ui.shell.LocalVibraHomeAnchors.current
    val isMobileFeedPending =
        state is HomeScreenState.Success && displayedFeed == null && !offlineAvailability.isOffline
    SideEffect {
        anchors?.setMobileFeedPending(isMobileFeedPending)
    }
    DisposableEffect(anchors) {
        onDispose {
            anchors?.setMobileFeedPending(false)
        }
    }
    val glassToast = app.vibra.ui.components.LocalVibraToastHost.current
    val offlineUnavailableText = stringResource(R.string.vibra_offline_item_unavailable)
    val haptics = rememberVibraHaptics()
    val wasOfflineInHome = remember { MutableRef(offlineAvailability.isOffline) }
    LaunchedEffect(offlineAvailability.isOffline) {
        if (wasOfflineInHome.value && !offlineAvailability.isOffline) {
            algoHome.refreshSpotifyHome(force = false)
            algoHome.refreshUpcomingReleases(force = false)
        }
        wasOfflineInHome.value = offlineAvailability.isOffline
    }

    val handleTargetClick: (HomeItemTarget) -> Unit =
        remember(actions, algoHome, navController, offlineAvailability, glassToast, offlineUnavailableText) {
            { target ->
                algoHome.recordTargetInteraction(target)
                when (target) {
                    is HomeItemTarget.YouTube -> actions.open(target.item)
                    is HomeItemTarget.Local -> actions.open(target.item)
                    is HomeItemTarget.Spotify -> {
                        if (offlineAvailability.isOffline) {
                            glassToast?.show(offlineUnavailableText)
                        } else {
                            algoHome.openSpotifyItem(target.item, navController)
                        }
                    }
                    is HomeItemTarget.AlgoPick -> actions.playPick(target.song)
                    is HomeItemTarget.Browse -> actions.openBrowseEndpoint(target.browseId)
                    is HomeItemTarget.LocalRoute -> navController.navigate(target.route)
                }
            }
        }
    val handleTargetPlay: (HomeItemTarget) -> Unit =
        remember(
            actions,
            algoHome,
            connection,
            navController,
            offlineAvailability,
            glassToast,
            offlineUnavailableText,
            likedTitle,
            haptics,
        ) {
            { target ->
                algoHome.recordTargetInteraction(target)
                when (target) {
                    is HomeItemTarget.YouTube -> actions.play(target.item)
                    is HomeItemTarget.Local -> actions.play(target.item)
                    is HomeItemTarget.Spotify -> {
                        if (offlineAvailability.isOffline) {
                            haptics.reject()
                            glassToast?.show(offlineUnavailableText)
                        } else {
                            haptics.press()
                            algoHome.playSpotifyItem(target.item, connection)
                        }
                    }
                    is HomeItemTarget.AlgoPick -> {
                        if (!offlineAvailability.isOffline || target.isAvailableOffline(offlineAvailability)) {
                            haptics.press()
                        }
                        actions.playPick(target.song)
                    }
                    is HomeItemTarget.Browse -> {
                        target.playEndpoint?.let { actions.playWatchEndpoint(it) }
                            ?: actions.openBrowseEndpoint(target.browseId)
                    }
                    is HomeItemTarget.LocalRoute -> {
                        if (target.route == "auto_playlist/liked") {
                            actions.playLikedSongs(likedTitle)
                        } else {
                            haptics.press()
                            navController.navigate(target.route)
                        }
                    }
                }
            }
        }
    val longPressResolveJob = remember { MutableRef<Job?>(null) }
    val handleTargetLongClick: (HomeItemTarget) -> Unit =
        remember(actions, algoHome, navController, connection, scope, menuState, haptics, longPressResolveJob) {
            { target ->
                longPressResolveJob.value?.cancel()
                longPressResolveJob.value = null
                when (target) {
                    is HomeItemTarget.YouTube -> {
                        when (val yt = target.item) {
                            is PodcastItem -> {
                                haptics.longPress()
                                menuState.show {
                                    HomePodcastFallbackSheet(
                                        title = yt.title,
                                        subtitle = yt.author?.name.orEmpty(),
                                        artworkUrl = yt.thumbnail,
                                        shareUrl = yt.shareLink,
                                        onOpen = { actions.open(yt) },
                                        onPlay = { actions.play(yt) },
                                        onDismiss = { menuState.dismiss() },
                                    )
                                }
                            }
                            is EpisodeItem -> {
                                haptics.longPress()
                                menuState.show {
                                    HomePodcastFallbackSheet(
                                        title = yt.title,
                                        subtitle = yt.podcast?.name.orEmpty(),
                                        artworkUrl = yt.thumbnail,
                                        shareUrl = yt.shareLink,
                                        onOpen = { actions.open(yt) },
                                        onPlay = { actions.play(yt) },
                                        onDismiss = { menuState.dismiss() },
                                    )
                                }
                            }
                            else -> actions.showMenu(yt)
                        }
                    }
                    is HomeItemTarget.Local -> actions.showMenu(target.item)
                    is HomeItemTarget.Spotify -> {
                        // Decision 4: never start playback directly; resolve to native menu or minimal fallback sheet
                        // Cancel any stale pending long-press so rapid presses never stack multiple sheets.
                        longPressResolveJob.value =
                            scope.launch {
                                val resolved = algoHome.resolveSpotifyContextMenu(target.item)
                                if (!isActive) return@launch
                                when (resolved) {
                                    is SpotifyHomeActionResolver.ContextMenuTarget.YouTube -> actions.showMenu(resolved.item)
                                    is SpotifyHomeActionResolver.ContextMenuTarget.LocalPlaylist -> actions.showMenu(resolved.playlist)
                                    is SpotifyHomeActionResolver.ContextMenuTarget.Fallback -> {
                                        haptics.longPress()
                                        menuState.show {
                                            HomeSpotifyFallbackSheet(
                                                item = resolved.item,
                                                onOpen = { algoHome.openSpotifyItem(resolved.item, navController) },
                                                onPlay = { algoHome.playSpotifyItem(resolved.item, connection) },
                                                onDismiss = { menuState.dismiss() },
                                            )
                                        }
                                    }
                                }
                            }
                    }
                    is HomeItemTarget.AlgoPick -> {
                        val meta = target.song
                        if (!meta.id.isLocalMediaId()) {
                            val syntheticSong =
                                SongItem(
                                    id = meta.id,
                                    title = meta.title,
                                    artists = meta.artists.map { Artist(it.name, it.id) },
                                    duration = meta.duration.takeIf { it > 0 },
                                    thumbnail = meta.thumbnailUrl.orEmpty(),
                                    explicit = meta.explicit,
                                )
                            actions.showMenu(syntheticSong)
                        }
                    }
                    is HomeItemTarget.Browse -> {
                        val playEp = target.playEndpoint
                        if (playEp != null) {
                            actions.playWatchEndpoint(playEp)
                        } else {
                            haptics.longPress()
                            actions.openBrowseEndpoint(target.browseId)
                        }
                    }
                    is HomeItemTarget.LocalRoute -> {
                        haptics.longPress()
                        navController.navigate(target.route)
                    }
                }
            }
        }
    val handleBrowse: (String) -> Unit =
        remember(actions) {
            { browseId -> actions.openBrowseEndpoint(browseId) }
        }
    val handleOpenArtist: (String) -> Unit =
        remember(navController) {
            { artistId -> navController.navigateToArtist(artistId) }
        }
    val handleToggleReminder: (app.vibra.canvas.UpcomingRelease) -> Unit =
        remember(reminderController) {
            { release -> reminderController.toggle(release) }
        }

    val uniqueBlocks =
        remember(displayedFeed) {
            displayedFeed?.blocks.orEmpty().distinctBy { it.key }
        }
    val revealSession = rememberVibraRevealSession(displayedFeed?.sessionId ?: "home_vibra")

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = vibraListState,
            contentPadding =
                PaddingValues(
                    top = topPadding,
                    bottom = bottomPadding + 32.dp,
                ),
            verticalArrangement = Arrangement.Top,
            modifier =
                Modifier
                    .fillMaxSize()
                    .nestedScroll(headerNestedScroll)
                    .then(travelModifier)
                    .then(
                        if (BuildConfig.DEBUG) {
                            Modifier
                                .testTag(
                                    if (uniqueBlocks.isNotEmpty()) {
                                        "home_content"
                                    } else {
                                        "home_loading"
                                    },
                                )
                                .semantics { testTagsAsResourceId = true }
                        } else {
                            Modifier
                        },
                    ),
        ) {
            // Collapsing ~half-screen hero reserve -> 82 dp compact TopBar (0 recompositions)
            item(key = MobileHeroReserveKey, contentType = "hero_spacer") {
                Spacer(heroSpacerModifier)
            }

            if (separatePodcasts) {
                item(key = "home_content_mode_toggle", contentType = "content_mode_toggle") {
                    HomeContentModeToggle(
                        selected = contentMode,
                        onSelect = onSelectContentMode,
                        modifier =
                            Modifier
                                .padding(horizontal = VibraDimens.Gutter)
                                .padding(bottom = HomeBlockSpacing.SECTION.toBottomPaddingDp()),
                    )
                }
            }

            if (offlineAvailability.isOffline) {
                item(key = "home_offline_pill", contentType = "offline_pill") {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = VibraDimens.Gutter)
                                .padding(bottom = 12.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        app.vibra.ui.components.VibraOfflineBannerPill(
                            onOpenDownloads = {
                                navController.navigate("auto_playlist/downloaded")
                            },
                        )
                    }
                }
                if (offlineAvailability.hasDownloads) {
                    item(key = "home_offline_downloads_shelf", contentType = "offline_downloads") {
                        app.vibra.ui.components.VibraOfflineDownloadsCard(
                            downloadCount = offlineAvailability.downloadCount,
                            onPlayDownloads = playForYou,
                            onOpenDownloads = {
                                navController.navigate("auto_playlist/downloaded")
                            },
                            modifier =
                                Modifier
                                    .padding(horizontal = VibraDimens.Gutter)
                                    .padding(bottom = HomeBlockSpacing.SECTION.toBottomPaddingDp()),
                        )
                    }
                }
            }

            val isPodcastMode = separatePodcasts && contentMode == HomeContentMode.PODCASTS

            when {
                // Render composed blocks whenever available (even on partial YT error if Spotify succeeded!)
                uniqueBlocks.isNotEmpty() -> {
                    val emptyRemindedIds = emptySet<String>()
                    items(
                        items = uniqueBlocks,
                        key = { it.key },
                        contentType = { it.family },
                    ) { block ->
                        val itemMod =
                            Modifier
                                .animateItem(
                                    fadeInSpec = null,
                                    fadeOutSpec = null,
                                    placementSpec = app.vibra.ui.motion.VibraMotion.listPlacement(),
                                ).vibraRevealOnEnter(
                                    itemKey = block.key,
                                    session = revealSession,
                                ).padding(
                                    horizontal =
                                        if (block is HomeBlock.GroupedTracklist) {
                                            MobileTracklistHorizontalPadding
                                        } else {
                                            VibraDimens.Gutter
                                        },
                                ).padding(bottom = block.spacingAfter.toBottomPaddingDp())

                        RenderMobileHomeBlock(
                            block = block,
                            showSectionTitles = showSectionTitles,
                            remindedIds =
                                if (block is HomeBlock.UpcomingReleases) {
                                    reminderController.remindedIds
                                } else {
                                    emptyRemindedIds
                                },
                            onItemClick = handleTargetClick,
                            onItemPlay = handleTargetPlay,
                            onItemLongClick = handleTargetLongClick,
                            onBrowse = handleBrowse,
                            onOpenArtist = handleOpenArtist,
                            onToggleReminder = handleToggleReminder,
                            modifier = itemMod,
                        )
                    }

                    if (homeUi?.isLoadingMore == true) {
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

                (state == HomeScreenState.Loading || isMobileFeedPending) && !offlineAvailability.isOffline -> {
                    item(key = "vibra_skeleton", contentType = "skeleton") {
                        Box(Modifier.padding(horizontal = VibraDimens.Gutter)) {
                            VibraHomeVibraSkeleton()
                        }
                    }
                }

                offlineAvailability.isOffline -> {
                    item(key = "home_offline_empty", contentType = "message") {
                        Box(Modifier.padding(horizontal = VibraDimens.Gutter)) {
                            VibraMessageCard(
                                title = stringResource(R.string.vibra_offline_empty_title),
                                body =
                                    stringResource(
                                        if (offlineAvailability.hasDownloads) {
                                            R.string.vibra_offline_empty_body
                                        } else {
                                            R.string.vibra_offline_empty_no_downloads_body
                                        },
                                    ),
                                action = {
                                    VibraPrimaryWhiteButton(
                                        text =
                                            stringResource(
                                                if (offlineAvailability.hasDownloads) {
                                                    R.string.vibra_offline_open_downloads
                                                } else {
                                                    R.string.retry
                                                },
                                            ),
                                        onClick = {
                                            if (offlineAvailability.hasDownloads) {
                                                navController.navigate("auto_playlist/downloaded")
                                            } else {
                                                algoHome.resetComposedSession()
                                                viewModel.onAction(HomeAction.Refresh)
                                                algoHome.refreshSpotifyHome(force = true)
                                            }
                                        },
                                    )
                                },
                            )
                        }
                    }
                }

                isPodcastMode -> {
                    item(key = "home_podcasts_empty", contentType = "message") {
                        Box(Modifier.padding(horizontal = VibraDimens.Gutter)) {
                            VibraMessageCard(
                                title = stringResource(R.string.vibra_home_podcasts_empty_title),
                                body = stringResource(R.string.vibra_home_podcasts_empty_body),
                            )
                        }
                    }
                }

                state is HomeScreenState.Error -> {
                    val err = state
                    item(key = "error", contentType = "message") {
                        Box(Modifier.padding(horizontal = VibraDimens.Gutter)) {
                            VibraMessageCard(
                                title = stringResource(R.string.vibra_home_error_title),
                                body = stringResource(err.messageResId),
                                action = {
                                    VibraPrimaryWhiteButton(
                                        text = stringResource(R.string.retry),
                                        onClick = {
                                            algoHome.resetComposedSession()
                                            viewModel.onAction(HomeAction.Refresh)
                                            algoHome.refreshSpotifyHome(force = true)
                                        },
                                    )
                                },
                            )
                        }
                    }
                }

                else -> {
                    item(key = "empty", contentType = "message") {
                        VibraHomeEmptyCard(
                            forYou = forYou,
                            onPlayForYou = playForYou,
                            onOpenProfile = { navController.navigate(VibraRoutes.Profile) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VibraHomeEmptyCard(
    forYou: ForYouViewModel,
    onPlayForYou: () -> Unit,
    onOpenProfile: () -> Unit,
) {
    val downloaded by forYou.hasDownloads.collectAsStateWithLifecycle()
    Box(Modifier.padding(horizontal = VibraDimens.Gutter)) {
        VibraMessageCard(
            title = stringResource(R.string.vibra_home_empty_title),
            body =
                stringResource(
                    if (downloaded) {
                        R.string.vibra_for_you_downloads
                    } else {
                        R.string.vibra_home_empty_body
                    },
                ),
            action = {
                VibraPrimaryWhiteButton(
                    text =
                        stringResource(
                            if (downloaded) R.string.play else R.string.vibra_open_profile,
                        ),
                    onClick = {
                        if (downloaded) {
                            onPlayForYou()
                        } else {
                            onOpenProfile()
                        }
                    },
                )
            },
        )
    }
}

@Composable
private fun RenderMobileHomeBlock(
    block: HomeBlock,
    showSectionTitles: Boolean,
    remindedIds: Set<String>,
    onItemClick: (HomeItemTarget) -> Unit,
    onItemPlay: (HomeItemTarget) -> Unit,
    onItemLongClick: (HomeItemTarget) -> Unit,
    onBrowse: (String) -> Unit,
    onOpenArtist: (String) -> Unit,
    onToggleReminder: (app.vibra.canvas.UpcomingRelease) -> Unit,
    modifier: Modifier = Modifier,
) {
    when (block) {
        is HomeBlock.QuickAccessRow ->
            HomeQuickAccessRow(
                block = block,
                onItemClick = onItemClick,
                onItemLongClick = onItemLongClick,
                modifier = modifier,
            )

        is HomeBlock.WideCoverCard ->
            HomeWideCoverCard(
                block = block,
                showSectionTitles = showSectionTitles,
                onItemClick = onItemClick,
                onItemLongClick = onItemLongClick,
                onBrowse = onBrowse,
                modifier = modifier,
            )

        is HomeBlock.WideBleedCard ->
            HomeWideBleedCard(
                block = block,
                showSectionTitles = showSectionTitles,
                onItemClick = onItemClick,
                onItemPlay = onItemPlay,
                onItemLongClick = onItemLongClick,
                onBrowse = onBrowse,
                modifier = modifier,
            )

        is HomeBlock.GroupedTracklist ->
            HomeTracklistCard(
                block = block,
                showSectionTitles = showSectionTitles,
                onTrackClick = onItemClick,
                onTrackLongClick = onItemLongClick,
                onBrowse = onBrowse,
                modifier = modifier,
            )

        is HomeBlock.ThreeColGrid ->
            HomeThreeColGrid(
                block = block,
                showSectionTitles = showSectionTitles,
                onItemClick = onItemClick,
                onItemLongClick = onItemLongClick,
                onBrowse = onBrowse,
                modifier = modifier,
            )

        is HomeBlock.BentoOnePlusTwo ->
            HomeBentoOnePlusTwo(
                block = block,
                showSectionTitles = showSectionTitles,
                onItemClick = onItemClick,
                onItemLongClick = onItemLongClick,
                onBrowse = onBrowse,
                modifier = modifier,
            )

        is HomeBlock.RhythmicGrid ->
            HomeRhythmicGrid(
                block = block,
                showSectionTitles = showSectionTitles,
                onItemClick = onItemClick,
                onItemLongClick = onItemLongClick,
                onBrowse = onBrowse,
                modifier = modifier,
            )

        is HomeBlock.UpcomingReleases ->
            HomeUpcomingReleasesCard(
                items = block.items,
                remindedIds = remindedIds,
                onOpenArtist = onOpenArtist,
                onToggleReminder = onToggleReminder,
                modifier = modifier,
            )
    }
}

/**
 * Choreographed Mobile Hero -> TopBar morph (0 recompositions per scroll frame):
 * - Top aggressive black scrim + hardware TopBar blur ([VibraEdgeFade]).
 * - VIBRA wave logo centered top (`52×36.dp`) -> glides to top-left on the `48.dp` TopBar rail.
 * - **"For You"** bold hero title (`46.sp`) -> glides centered onto the TopBar rail (`19.sp`).
 * - Dynamic muted 1-line subtitle (`"The Weeknd, tha Supreme, Nayt"`) fading cleanly under "For You".
 * - Circular dark glass **Play** icon button (`64.dp` -> `48.dp` compact in TopBar, NO text pill).
 * - Hero background itself is non-clickable: only the Play button triggers For You playback.
 */
@Composable
private fun MobileMorphingHomeHeader(
    viewportWidth: Dp,
    heroContentHeight: Dp,
    topPadding: Dp,
    logoState: RefreshLogoState,
    artistsSubtitle: String,
    scrollProgress: () -> Float,
    backdropBlur: VibraSharedBlurLayer,
    screenChromeBlur: VibraSharedBlurLayer,
    onLogoClick: () -> Unit,
    onPlayForYou: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val colors = VibraTheme.colors
    val appName = stringResource(R.string.app_name)
    val playContentDesc = stringResource(R.string.play)
    val gutterPx = with(density) { VibraDimens.Gutter.toPx() }
    val viewportWidthPx = with(density) { viewportWidth.toPx() }
    val statusTopPx = with(density) { topPadding.toPx() }

    val logoWidth = 52.dp
    val logoHeight = 36.dp
    val logoWidthPx = with(density) { logoWidth.toPx() }
    val logoHeightPx = with(density) { logoHeight.toPx() }
    val playSize = 64.dp // 64 dp hero -> scales to 48 dp in TopBar
    val playSizePx = with(density) { playSize.toPx() }
    val endPlayScale = 48f / 64f

    // 48 dp TopBar rail midline
    val railCenterY = statusTopPx + with(density) { (10.dp + VibraDimens.TopBarButtonHeight * 0.5f).toPx() }

    var titleWidthPx by remember { mutableIntStateOf(0) }
    var titleHeightPx by remember { mutableIntStateOf(0) }
    var subtitleHeightPx by remember { mutableIntStateOf(0) }

    Box(modifier = modifier.fillMaxWidth()) {
        // Protective top scrim behind status bar & VIBRA logo at hero rest (smoothly hands off to VibraEdgeFade;
        // always mounted with draw-phase alpha so hero collapse/expand causes 0 header recompositions and 0 saveLayer).
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(topPadding + 132.dp)
                    .clearAndSetSemantics {}
                    .drawWithCache {
                        val topScrim =
                            Brush.verticalGradient(
                                0.00f to Color.Black.copy(alpha = 0.72f),
                                0.36f to Color.Black.copy(alpha = 0.46f),
                                0.68f to Color.Black.copy(alpha = 0.14f),
                                1.00f to Color.Transparent,
                            )
                        onDrawBehind {
                            val t = scrollProgress().coerceIn(0f, 1f)
                            val a = 1f - heroSmoothstep(0.20f, 0.95f, t)
                            if (a > 0.002f) {
                                drawRect(brush = topScrim, alpha = a)
                            }
                        }
                    },
        )

        // Aggressive pure-black top scrim + graduated/masked hardware blur on scroll
        VibraEdgeFade(
            edge = EdgePosition.Top,
            height = topPadding + VibraBlurTokens.TopEdgeFadeReach + 8.dp,
            backColor = Color.Black,
            visibilityAlpha = scrollProgress,
            aggressiveTopScrim = true,
        )

        // 1. VIBRA wave logo (centered upper hero -> top-left on TopBar rail)
        val logoStartX = (viewportWidthPx - logoWidthPx) * 0.5f
        val logoEndX = gutterPx
        val logoStartY = statusTopPx + with(density) { (heroContentHeight * 0.11f).coerceIn(20.dp, 40.dp).toPx() }
        val logoEndY = railCenterY - logoHeightPx * 0.5f
        val homeAnchors = app.vibra.ui.shell.LocalVibraHomeAnchors.current
        Box(
            modifier =
                Modifier
                    .graphicsLayer {
                        val t = scrollProgress().coerceIn(0f, 1f)
                        transformOrigin = TransformOrigin(0f, 0.5f)
                        translationX = lerpFloatMobile(logoStartX, logoEndX, t)
                        translationY = lerpFloatMobile(logoStartY, logoEndY, t)
                        val s = lerpFloatMobile(1f, 0.80f, t)
                        scaleX = s
                        scaleY = s
                        alpha = if (homeAnchors?.isHomeLogoHiddenByLoader == true) 0f else 1f
                    }.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onLogoClick,
                    ).semantics { contentDescription = appName },
        ) {
            VibraLogoMark(
                state = logoState,
                color = VibraNoir.Accent.copy(alpha = 0.92f),
                width = logoWidth,
                height = logoHeight,
                modifier =
                    Modifier.onPlaced { coords ->
                        if (scrollProgress() <= 0.001f || homeAnchors?.homeLogoBounds == null) {
                            homeAnchors?.updateHomeLogo(coords.boundsInRoot())
                        }
                    },
            )
        }

        // 2. "For You" bold title + muted artists subtitle (bottom-anchored to heroContentHeight
        //    with PlatformTextStyle(includeFontPadding = false) + Trim.Both for tight optical
        //    title<->subtitle cadence and half-section (12 dp) clearance above the 3 Quick Access
        //    tiles, remaining collision-free even at fontScale = 1.2f..1.3f).
        val titleStartX = gutterPx
        val titleToSubGapPx = with(density) { (-5).dp.toPx() }
        val subToCardsGapPx = with(density) { (HomeBlockSpacing.SECTION.toBottomPaddingDp() / 2f).toPx() }
        val resolvedTitleH = if (titleHeightPx > 0) titleHeightPx.toFloat() else with(density) { 46.dp.toPx() }
        val resolvedSubH = if (subtitleHeightPx > 0) subtitleHeightPx.toFloat() else with(density) { 16.dp.toPx() }
        val heroBottomY = statusTopPx + with(density) { heroContentHeight.toPx() }
        val minTitleTopY = statusTopPx + with(density) { (heroContentHeight * 0.40f).coerceAtLeast(124.dp).toPx() }
        val subStartY = (heroBottomY - subToCardsGapPx - resolvedSubH).coerceAtLeast(minTitleTopY + resolvedTitleH + titleToSubGapPx)
        val titleStartY = (subStartY - titleToSubGapPx - resolvedTitleH).coerceAtLeast(minTitleTopY)
        val endTitleScale = 19f / 46f
        val trimmedLineHeightStyle =
            LineHeightStyle(
                alignment = LineHeightStyle.Alignment.Proportional,
                trim = LineHeightStyle.Trim.Both,
            )
        Text(
            text = stringResource(R.string.vibra_for_you),
            style =
                MaterialTheme.typography.displaySmall.copy(
                    fontSize = 46.sp,
                    fontWeight = FontWeight.ExtraBold,
                    lineHeight = 46.sp,
                    letterSpacing = (-1.2).sp,
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                    lineHeightStyle = trimmedLineHeightStyle,
                ),
            color = VibraNoir.Accent,
            modifier =
                Modifier
                    .onSizeChanged {
                        titleWidthPx = it.width
                        titleHeightPx = it.height
                    }.graphicsLayer {
                        val t = scrollProgress().coerceIn(0f, 1f)
                        transformOrigin = TransformOrigin(0f, 0.5f)
                        val s = lerpFloatMobile(1f, endTitleScale, t)
                        val scaledTitleW = titleWidthPx * s
                        val gapPx = 12.dp.toPx()
                        val minX = logoEndX + logoWidthPx * 0.80f + gapPx
                        val maxX = (viewportWidthPx - gutterPx - playSizePx * endPlayScale - gapPx - scaledTitleW).coerceAtLeast(minX)
                        val endX = ((viewportWidthPx - scaledTitleW) * 0.5f).coerceIn(minX, maxX)
                        val endY = railCenterY - titleHeightPx * 0.5f
                        translationX = lerpFloatMobile(titleStartX, endX, t)
                        translationY = lerpFloatMobile(titleStartY, endY, t)
                        scaleX = s
                        scaleY = s
                    }.semantics { heading() },
        )

        // 2b. Dynamic muted artists subtitle directly below "For You" (measured height, pure layer-only motion: 0 recompositions)
        val subEndY = subStartY - with(density) { 26.dp.toPx() }
        val maxSubWidth = (viewportWidth - VibraDimens.Gutter * 2 - playSize - 16.dp).coerceAtLeast(120.dp)
        Box(
            modifier =
                Modifier
                    .onSizeChanged { subtitleHeightPx = it.height }
                    .graphicsLayer {
                        val t = scrollProgress().coerceIn(0f, 1f)
                        translationX = gutterPx
                        translationY = lerpFloatMobile(subStartY, subEndY, t)
                        alpha = (1f - t * 2.5f).coerceIn(0f, 1f)
                    },
        ) {
            Text(
                text = artistsSubtitle,
                style =
                    MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        lineHeight = 16.sp,
                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                        lineHeightStyle = trimmedLineHeightStyle,
                    ),
                color = colors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = maxSubWidth),
            )
        }

        // 3. Circular frosted glass Play icon button (64 dp hero -> 48 dp TopBar right; NO text pill)
        // Isolated into its own recomposition scope so quantized edge-blur steps never recompose the header.
        val heroBlockCenterY = (titleStartY + subStartY + resolvedSubH) * 0.5f
        val playStartY =
            (heroBlockCenterY - playSizePx * 0.5f)
                .coerceAtMost(heroBottomY - subToCardsGapPx - playSizePx)
                .coerceAtLeast(minTitleTopY)
        val playEndY = railCenterY - playSizePx * 0.5f
        MobileHeroPlayButtonHost(
            scrollProgress = scrollProgress,
            playStartY = playStartY,
            playEndY = playEndY,
            endPlayScale = endPlayScale,
            playSize = playSize,
            playContentDesc = playContentDesc,
            backdropBlur = backdropBlur,
            screenChromeBlur = screenChromeBlur,
            onPlayForYou = onPlayForYou,
            modifier =
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = VibraDimens.Gutter),
        )
    }
}

@Composable
private fun MobileHeroPlayButtonHost(
    scrollProgress: () -> Float,
    playStartY: Float,
    playEndY: Float,
    endPlayScale: Float,
    playSize: Dp,
    playContentDesc: String,
    backdropBlur: VibraSharedBlurLayer,
    screenChromeBlur: VibraSharedBlurLayer,
    onPlayForYou: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val useChromeBlurForPlay by remember(scrollProgress) { derivedStateOf { scrollProgress() >= 0.50f } }
    val topEdgeBlur = rememberQuantizedEdgeBlur(scrollProgress)
    val homeAnchors = app.vibra.ui.shell.LocalVibraHomeAnchors.current
    Box(
        modifier =
            modifier.graphicsLayer {
                val t = scrollProgress().coerceIn(0f, 1f)
                transformOrigin = TransformOrigin(1f, 0.5f)
                translationY = lerpFloatMobile(playStartY, playEndY, t)
                val s = lerpFloatMobile(1f, endPlayScale, t)
                scaleX = s
                scaleY = s
            },
    ) {
        CompositionLocalProvider(
            LocalVibraSharedBlur provides if (useChromeBlurForPlay) screenChromeBlur else backdropBlur,
        ) {
            ProvideVibraBlurStack(addedBlur = topEdgeBlur, backgroundColor = Color.Black) {
                VibraGlassIconButton(
                    icon = VibraIcons.Play,
                    contentDescription = playContentDesc,
                    onClick = onPlayForYou,
                    size = playSize,
                    iconSize = 26.dp,
                    useRealBlur = true,
                    modifier =
                        Modifier.onPlaced { coords ->
                            if (scrollProgress() <= 0.001f || homeAnchors?.heroPlayBounds == null) {
                                homeAnchors?.updateHeroPlay(coords.boundsInRoot())
                            }
                        },
                )
            }
        }
    }
}

private fun heroSmoothstep(
    edge0: Float,
    edge1: Float,
    x: Float,
): Float {
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private fun lerpFloatMobile(
    start: Float,
    end: Float,
    fraction: Float,
): Float = start + (end - start) * fraction

private class MutableRef<T>(
    var value: T,
)

private fun HomePage.Section.mobileBlockKey(): String = "section_${title}_${items.firstOrNull()?.id.orEmpty()}"
