/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.vibra.ui.home

import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.compose.ui.platform.LocalContext
import android.widget.Toast
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.domain.playback.LocalPlaybackFacade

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import app.vibra.ui.motion.VibraFilledTonalButton as FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.ui.blocks.BlockSize
import app.vibra.ui.blocks.CoverBlock
import app.vibra.ui.blocks.ForYouBlock
import app.vibra.ui.blocks.MoodEntry
import app.vibra.ui.blocks.MosaicBlock
import app.vibra.ui.blocks.PlaylistBlock
import app.vibra.ui.blocks.SongEntry
import app.vibra.ui.blocks.SongsBlock
import app.vibra.ui.blocks.SpotlightBlock
import app.vibra.ui.blocks.VibraBlock
import app.vibra.ui.blocks.blockColumnsFor
import app.vibra.ui.blocks.blockGrid
import app.vibra.ui.components.ArtworkSkeleton
import app.vibra.ui.components.RefreshLogoState
import app.vibra.ui.components.VibraLogoMark
import app.vibra.ui.components.VibraMessageCard
import app.vibra.ui.components.VibraPullToRefresh
import app.vibra.ui.navigation.VibraItemActions
import app.vibra.ui.navigation.rememberVibraItemActions
import app.vibra.ui.shell.VibraRoutes
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraEmotionalShapes
import app.vibra.ui.theme.VibraShapes
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import app.vibra.domain.settings.rememberVibraSetting
import app.vibra.ui.components.EdgePosition
import app.vibra.ui.components.VibraBlurredHeader
import app.vibra.ui.components.VibraEdgeFade
import app.vibra.ui.components.VibraGlassPillButton
import app.vibra.ui.components.VibraHomeVibraSkeleton
import app.vibra.ui.components.VibraPrimaryWhiteButton
import app.vibra.ui.components.vibraGlassSurface
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import moe.rukamori.archivetune.constants.HomeStyle
import moe.rukamori.archivetune.constants.HomeStyleKey
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.home.HomeAction
import moe.rukamori.archivetune.home.HomeScreenState
import moe.rukamori.archivetune.home.HomeUiState
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.innertube.pages.HomePage
import moe.rukamori.archivetune.ui.screens.Screens
import moe.rukamori.archivetune.utils.makeTimeString
import moe.rukamori.archivetune.viewmodels.HomeViewModel

/*
 * ─────────────────────────────────────────────────────────────────────────────────────
 *  HOME (Figma "main-homepage", 1:2) — built from blocks
 * ─────────────────────────────────────────────────────────────────────────────────────
 *   wave logo, then blocks sized by relevance (see blocks/VibraBlocks.kt):
 *     For You (moods + blob) ......... always first, large
 *     Quick picks (songsCard) ........ large when personalised, medium otherwise
 *     Keep listening (coverCard) ..... small, pairs with your playlist
 *     Your playlist (playlistCard) .... small/medium
 *     Shelves (feed + "similar to") .. a fixed rhythm of sizes all the way down
 *                                      (FeedRhythm): a spotlight, a pair of small
 *                                      tiles, a medium and a large mosaic…; shelves
 *                                      that are mostly songs become song lists
 *   No long horizontal shelves: each section shows a few covers and its title opens the
 *   full section (engine browse screen) when YouTube provides one. A shelf named after
 *   its seed (an artist or song it is "similar to") shows no title: the name would
 *   describe someone else's music (see contentTitle).
 *
 *  Data: HomeViewModel (the engine's home pipeline). Nothing is mocked; blocks without
 *  data are simply not emitted, and the grid re-packs the rest.
 * ─────────────────────────────────────────────────────────────────────────────────────
 */

@OptIn(FlowPreview::class)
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
            // Read once: the fresh feed arriving must not restart the wait or change the label.
            val source = if (showingCache) "cache" else "content"
            androidx.compose.runtime.withFrameNanos { }
            androidx.compose.runtime.withFrameNanos { }
            app.vibra.startup.StartupWork.homeVisible(source)
        }
    }

    val actions = rememberVibraItemActions(navController)
    val listState = rememberLazyListState()
    val bottomPadding = LocalPlayerAwareWindowInsets.current.asPaddingValues().calculateBottomPadding()
    val topPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val success = state as? HomeScreenState.Success
    val playForYou = { forYou.play(success?.uiState, connection) { Toast.makeText(context, R.string.vibra_for_you_unavailable, Toast.LENGTH_SHORT).show() } }
    val feedSections by rememberUpdatedState(success?.uiState?.homePage?.sections.orEmpty())

    // The engine blends and ranks the first page of YouTube + Spotify shelves once per feed load;
    // scrolling adds paginated YouTube shelves without re-ranking, and late Spotify responses merge
    // strictly below the fold so the page never moves under the finger.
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

    // Endless home: tell the feed which recommendations were really on
    // screen — rows the user lingered on, not prefetched pages — so it does not offer
    // them again for a while.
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
    ) { travel, logo ->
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

        // ── vibra For You Home (Figma 02a · Homepage) ────────────────────────────
        val headerCoverUrls =
            androidx.compose.runtime.remember(homeUi, algoPlan) {
                (homeUi?.quickPicks.orEmpty().mapNotNull { it.thumbnailUrl } +
                    homeUi?.keepListening.orEmpty().mapNotNull { it.thumbnailUrl })
                    .distinct()
                    .take(4)
            }

        BoxWithConstraints(modifier = travel.fillMaxSize()) {
            val columns = blockColumnsFor(maxWidth - VibraDimens.Gutter * 2)
            val blocks =
                success?.let {
                    homeBlocks(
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
                }.orEmpty()

            // Pre-blurred 4-cover mosaic header scrolling away with the feed
            VibraBlurredHeader(
                imageUrls = headerCoverUrls,
                height = 340.dp,
                modifier =
                    Modifier.graphicsLayer {
                        val first = listState.layoutInfo.visibleItemsInfo.firstOrNull()
                        val offset =
                            if (first != null && first.index == 0) {
                                first.offset.toFloat()
                            } else {
                                -1000f
                            }
                        translationY = offset.coerceAtMost(0f)
                        alpha = (1f + offset / 300f).coerceIn(0f, 1f)
                    },
            )

            // Centered wave logo at top (fades out as compact topbar fades in)
            VibraLogo(state = logo, listState = listState, top = topPadding + 16.dp)

            LazyColumn(
                state = listState,
                contentPadding =
                    PaddingValues(
                        start = VibraDimens.Gutter,
                        end = VibraDimens.Gutter,
                        top = topPadding + 16.dp,
                        bottom = bottomPadding + 16.dp,
                    ),
                verticalArrangement = Arrangement.spacedBy(VibraDimens.CardGap),
                modifier = Modifier.fillMaxSize()
                    .testTag(if (success != null) "home_content" else "home_loading")
                    .semantics { testTagsAsResourceId = true },
            ) {
                item(key = LogoKey) { Spacer(Modifier.fillMaxWidth().height(LogoRowHeight)) }

                // Hero row: "For You" + "Let the vibe flow" + 56 dp glass Play pill
                item(key = "for_you_hero_header") {
                    androidx.compose.foundation.layout.Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        androidx.compose.foundation.layout.Column(
                            modifier = Modifier.weight(1f).padding(end = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.vibra_for_you),
                                style = androidx.compose.material3.MaterialTheme.typography.displaySmall,
                                color = VibraNoir.Accent,
                                modifier = Modifier.semantics { heading() },
                            )
                            Text(
                                text = stringResource(R.string.vibra_let_the_vibe_flow),
                                style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                                color = VibraNoir.Secondary,
                            )
                        }
                        VibraGlassPillButton(
                            text = stringResource(R.string.play),
                            icon = VibraIcons.Play,
                            onClick = playForYou,
                            height = VibraDimens.PillButtonHeight,
                        )
                    }
                }

                if (success == null && downloaded) item(key = "offline_for_you") {
                    ForYouBlock(null, stringResource(R.string.vibra_for_you), stringResource(R.string.vibra_for_you_downloads), emptyList(), playForYou)
                }
                when (val current = state) {
                    HomeScreenState.Loading -> item(key = "vibra_skeleton") { VibraHomeVibraSkeleton() }
                    HomeScreenState.Empty ->
                        item(key = "empty") {
                            VibraMessageCard(
                                title = stringResource(R.string.vibra_home_empty_title),
                                body = stringResource(R.string.vibra_home_empty_body),
                                action = {
                                    VibraPrimaryWhiteButton(
                                        text = stringResource(R.string.vibra_open_profile),
                                        onClick = { navController.navigate(VibraRoutes.Profile) },
                                    )
                                },
                            )
                        }

                    is HomeScreenState.Error ->
                        item(key = "error") {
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

                    is HomeScreenState.Success -> {
                        val ui = current.uiState
                        blockGrid(
                            blocks = blocks,
                            columns = columns,
                            onReachEnd = { viewModel.onAction(HomeAction.LoadMore(ui.homePage?.continuation)) },
                        )
                        if (ui.isLoadingMore) {
                            item(key = "loading_more") {
                                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { VibraLoadingIndicator() }
                            }
                        }
                    }
                }
            }

            // Compact scrolled floating topbar: [Logo | "For You" | Play glass pill]
            val density = androidx.compose.ui.platform.LocalDensity.current
            val triggerPx = with(density) { 140.dp.toPx() }
            HomeScrolledTopBar(
                progress = {
                    val first = listState.layoutInfo.visibleItemsInfo.firstOrNull()
                    if (first == null) 0f
                    else if (first.index > 1) 1f
                    else if (first.index == 0) (-first.offset / triggerPx).coerceIn(0f, 1f)
                    else 1f
                },
                onPlayForYou = playForYou,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }
    }
}

@Composable
private fun HomeScrolledTopBar(
    progress: () -> Float,
    onPlayForYou: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .graphicsLayer { alpha = progress() },
    ) {
        VibraEdgeFade(edge = EdgePosition.Top, height = statusTop + 68.dp)
        androidx.compose.foundation.layout.Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(top = statusTop + 8.dp, start = VibraDimens.Gutter, end = VibraDimens.Gutter)
                    .height(VibraDimens.TopBarButtonHeight),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            androidx.compose.foundation.layout.Row(
                modifier =
                    Modifier
                        .height(VibraDimens.TopBarButtonHeight)
                        .vibraGlassSurface(androidx.compose.foundation.shape.CircleShape, blurRadius = 20.dp)
                        .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                androidx.compose.material3.Icon(
                    painter = androidx.compose.ui.res.painterResource(VibraIcons.VibraLogo),
                    contentDescription = null,
                    tint = VibraNoir.Accent,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = stringResource(R.string.vibra_for_you),
                    style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                    color = VibraNoir.Accent,
                )
            }
            VibraGlassPillButton(
                text = stringResource(R.string.play),
                icon = VibraIcons.Play,
                onClick = onPlayForYou,
                height = VibraDimens.TopBarButtonHeight,
                iconSize = 18.dp,
                useRealBlur = true,
            )
        }
    }
}

/**
 * Figma 63:354 — the Vibra wave, centred above the first block; it is also the refresh
 * indicator. It sits on the list's first row ([LogoKey]) and scrolls with it,
 * but is not part of the list, so pulling the feed down leaves it in place.
 *
 * @param top where the list's content starts (its top padding).
 */
@Composable
private fun VibraLogo(
    state: RefreshLogoState,
    listState: LazyListState,
    top: Dp,
) {
    val appName = stringResource(R.string.app_name)
    VibraLogoMark(
        state = state,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = top + LogoTopGap)
                .wrapContentWidth(Alignment.CenterHorizontally)
                .graphicsLayer {
                    // Read in the layer: follows the scroll without recomposing.
                    val info = listState.layoutInfo
                    val row = info.visibleItemsInfo.firstOrNull { it.key == LogoKey }
                    if (row == null) {
                        alpha = 0f
                    } else {
                        alpha = 1f
                        translationY = row.offset - info.viewportStartOffset - top.toPx()
                    }
                }.semantics { contentDescription = appName },
    )
}

private const val LogoKey = "logo"

/** Space above the logo, inside its row. */
private val LogoTopGap = 2.dp

/** The logo's row: gap above, the wave, gap below. */
private val LogoRowHeight = LogoTopGap + 35.dp + 18.dp

/** Turns the home pipeline's data into relevance-weighted blocks. */
@Composable
private fun homeBlocks(
    ui: HomeUiState,
    feedId: String?,
    plan: app.vibra.algo.home.AlgoHomePlan,
    spotifyFeed: moe.rukamori.archivetune.spotify.models.SpotifyHomeFeed?,
    onForYou: () -> Unit,
    onOpenSpotify: (moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem) -> Unit,
    onPlaySpotifyMix: (moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem.Playlist) -> Unit,
    actions: VibraItemActions,
    navController: NavController,
): List<VibraBlock> {
    val blocks = mutableListOf<VibraBlock>()
    // Local quick picks are personalised from listening history; YouTube's otherwise.
    val localPicks = ui.quickPicks
    val remotePicks = ui.remoteQuickPicks?.items.orEmpty().filterIsInstance<SongItem>()
    val hasPicks = localPicks.isNotEmpty() || remotePicks.isNotEmpty()

    // ── For You ────────────────────────────────────────────────────────────────────
    // The cookies beside For You are dedicated mixes: real "Mix" playlists from YouTube
    // Music and Spotify (My Supermix, Daily Mix, daylist, Discover Weekly…), started with
    // one tap. With no mix available the For You blob takes the whole card.
    val ytMixes =
        (ui.homePage?.sections.orEmpty().flatMap { it.items } + ui.accountPlaylists)
            .filterIsInstance<PlaylistItem>()
            .filter { it.title.contains(MixMarker, ignoreCase = true) }
            .distinctBy { it.id }
    val moods =
        app.vibra.home.HomeFeedBlender
            .selectForYouMixes(youtubeMixes = ytMixes, spotifyFeed = spotifyFeed, limit = 2)
            .map { mix ->
                MoodEntry(
                    label = mix.label,
                    selected = false,
                    onClick = {
                        when (mix) {
                            is app.vibra.home.ForYouMixCandidate.YouTube -> actions.play(mix.item)
                            is app.vibra.home.ForYouMixCandidate.Spotify -> onPlaySpotifyMix(mix.item)
                        }
                    },
                )
            }
    val forYouTitle = stringResource(R.string.vibra_for_you)
    val forYouSubtitle = stringResource(if (hasPicks) R.string.vibra_for_you_subtitle else R.string.vibra_for_you_explore)
    blocks +=
        VibraBlock(key = "for_you", relevance = 1f, minSize = BlockSize.Large) { _, modifier ->
            ForYouBlock(
                artworkUrl = localPicks.firstOrNull()?.song?.thumbnailUrl ?: remotePicks.firstOrNull()?.thumbnail,
                title = forYouTitle,
                subtitle = forYouSubtitle,
                moods = moods,
                // The covers of what For You will play, for its mosaic when it is alone.
                mosaicUrls =
                    (localPicks.mapNotNull { it.song.thumbnailUrl } + remotePicks.mapNotNull { it.thumbnail })
                        .distinct()
                        .take(6),
                onClick = onForYou,
                modifier = modifier,
            )
        }

    // ── Quick picks ────────────────────────────────────────────────────────────────
    if (hasPicks) {
        val songs =
            if (localPicks.isNotEmpty()) {
                localPicks.mapIndexed { index, song ->
                    SongEntry(
                        key = song.id,
                        title = song.song.title,
                        subtitle = song.artists.joinToString { it.name },
                        thumbnailUrl = song.song.thumbnailUrl,
                        duration = song.song.duration.takeIf { it > 0 }?.let { makeTimeString(it * 1000L) },
                        onClick = { actions.playSongs(localPicks, index) },
                        onLongClick = { actions.showMenu(song) },
                    )
                }
            } else {
                remotePicks.map { item ->
                    SongEntry(
                        key = item.id,
                        title = item.title,
                        subtitle = item.artists.joinToString { it.name },
                        thumbnailUrl = item.thumbnail,
                        duration = item.duration?.let { makeTimeString(it * 1000L) },
                        onClick = { actions.open(item) },
                        onLongClick = { actions.showMenu(item) },
                    )
                }
            }
        blocks +=
            VibraBlock(
                key = "quick_picks",
                relevance = if (localPicks.isNotEmpty()) 0.85f else 0.7f,
                minSize = BlockSize.Medium,
            ) { size, modifier -> SongsBlock(songs = songs, size = size, modifier = modifier) }
    }

    // ── The engine's own blocks: what fits this moment, then what it found ─────────
    val engineTitles =
        mapOf(
            app.vibra.algo.home.AlgoHomeSection.Kind.MOMENT to stringResource(R.string.vibra_algo_moment),
            app.vibra.algo.home.AlgoHomeSection.Kind.DISCOVERIES to stringResource(R.string.vibra_algo_discoveries),
            app.vibra.algo.home.AlgoHomeSection.Kind.ROTATION to stringResource(R.string.vibra_algo_rotation),
        )

    fun engineBlock(kind: app.vibra.algo.home.AlgoHomeSection.Kind, relevance: Float): VibraBlock? {
        val section = plan.section(kind) ?: return null
        val title = engineTitles.getValue(kind)
        val rows =
            section.songs.map { song ->
                SongEntry(
                    key = song.id,
                    title = song.title,
                    subtitle = song.artists.joinToString { it.name },
                    thumbnailUrl = song.thumbnailUrl,
                    duration = song.duration.takeIf { it > 0 }?.let { makeTimeString(it * 1000L) },
                    onClick = { actions.playPick(song) },
                )
            }
        return VibraBlock(key = section.key, relevance = relevance, minSize = BlockSize.Medium, maxSize = BlockSize.Medium) { size, modifier ->
            SongsBlock(songs = rows, size = size, title = title, modifier = modifier)
        }
    }
    engineBlock(app.vibra.algo.home.AlgoHomeSection.Kind.MOMENT, 0.8f)?.let { blocks += it }

    // ── Keep listening + your playlist ─────────────────────────────────────────────
    val keepListening = ui.keepListening.firstOrNull { it !is Playlist }
    if (keepListening != null) {
        val entry = keepListening.toShelfEntry(actions)
        val label = stringResource(R.string.vibra_keep_listening)
        blocks +=
            VibraBlock(key = "keep_listening", relevance = 0.5f, maxSize = BlockSize.Small) { _, modifier ->
                CoverBlock(entry = entry, onPlay = { actions.play(keepListening) }, label = label, modifier = modifier)
            }
    }
    val localPlaylist = (ui.speedDialItems + ui.keepListening).filterIsInstance<Playlist>().firstOrNull()
    val accountPlaylist = ui.accountPlaylists.firstOrNull()
    if (localPlaylist != null || accountPlaylist != null) {
        val byYou = stringResource(R.string.vibra_by_you)
        blocks +=
            VibraBlock(key = "your_playlist", relevance = 0.5f, maxSize = BlockSize.Medium) { size, modifier ->
                PlaylistBlock(
                    title = localPlaylist?.title ?: accountPlaylist?.title.orEmpty(),
                    subtitle = byYou,
                    shape = app.vibra.ui.components.rememberPlaylistCoverShape(localPlaylist?.id ?: accountPlaylist?.id.orEmpty()),
                    thumbnailUrl = localPlaylist?.coverUrl ?: accountPlaylist?.thumbnail,
                    size = size,
                    onOpen = { localPlaylist?.let(actions::open) ?: accountPlaylist?.let(actions::open) },
                    onPlay = { localPlaylist?.let(actions::play) ?: accountPlaylist?.let(actions::play) },
                    onMore = { localPlaylist?.let(actions::showMenu) ?: accountPlaylist?.let(actions::showMenu) },
                    modifier = modifier,
                )
            }
    }

    engineBlock(app.vibra.algo.home.AlgoHomeSection.Kind.DISCOVERIES, 0.7f)?.let { blocks += it }

    // ── Shelves: intelligently blended YouTube Music + Spotify shelves ─────────────
    // "Similar to" shelves are named after the artist or song they start from, not after
    // what they hold, so they go untitled. Paginated YouTube shelves that arrive later are
    // appended cleanly after the frozen blended first page without re-ranking.
    val allYoutubeShelves = ui.toSimilarFeedShelves() + ui.toYouTubeFeedShelves()
    val blendedShelves =
        if (plan.feedId == feedId && plan.blendedShelves.isNotEmpty()) {
            val handledKeys = plan.plannedKeys + plan.blendedShelves.map { it.key }
            val paginatedTail = allYoutubeShelves.filter { it.key !in handledKeys }
            plan.blendedShelves + paginatedTail
        } else {
            plan.order(allYoutubeShelves) { it.key }
        }
    var step = 0
    // The engine puts the shelves closest to the listener's taste first; the sizes still follow
    // the rhythm, so the best shelf is the one that gets the spotlight.
    blendedShelves.forEach { shelf ->
        val onTitleClick = shelf.browseId?.let { id -> { navController.navigate("browse/$id") } }
        val songs =
            shelf.items
                .mapNotNull { (it as? app.vibra.home.HomeShelfItem.YouTube)?.item as? SongItem }
        if (songs.size >= SongListMin && songs.size * 10 >= shelf.items.size * 6) {
            // Mostly songs: a list reads better than a wall of covers.
            val rows =
                songs.map { item ->
                    SongEntry(
                        key = item.id,
                        title = item.title,
                        subtitle = item.artists.joinToString { it.name },
                        thumbnailUrl = item.thumbnail,
                        duration = item.duration?.let { makeTimeString(it * 1000L) },
                        onClick = { actions.open(item) },
                        onLongClick = { actions.showMenu(item) },
                    )
                }
            blocks +=
                VibraBlock(key = shelf.key, relevance = 0.7f, minSize = BlockSize.Medium, maxSize = BlockSize.Medium) { size, modifier ->
                    SongsBlock(songs = rows, size = size, title = shelf.title, onTitleClick = onTitleClick, modifier = modifier)
                }
            return@forEach
        }
        val entries =
            shelf.items.map { item ->
                when (item) {
                    is app.vibra.home.HomeShelfItem.YouTube -> item.item.toShelfEntry(actions)
                    is app.vibra.home.HomeShelfItem.Spotify ->
                        item.item.toShelfEntry(onClick = { onOpenSpotify(item.item) })
                }
            }
        val shape = FeedRhythm[step++ % FeedRhythm.size]
        blocks +=
            if (shape == FeedShape.Spotlight) {
                VibraBlock(key = shelf.key, relevance = 1f, minSize = BlockSize.Large) { _, modifier ->
                    SpotlightBlock(entries = entries, title = shelf.title, onTitleClick = onTitleClick, modifier = modifier)
                }
            } else {
                // A small tile left without a partner is promoted to the medium mosaic by the grid.
                VibraBlock(key = shelf.key, relevance = shape.relevance, minSize = shape.size, maxSize = maxOf(shape.size, BlockSize.Medium)) { size, modifier ->
                    MosaicBlock(title = shelf.title, entries = entries, size = size, onTitleClick = onTitleClick, modifier = modifier)
                }
            }
    }

    // ── Where the feed runs out: favourites from long ago ──────────────────────────
    // The endless feed never repeats recent recommendations; past its end, songs the
    // user loved but has not played for a long time keep the page going.
    val forgotten = ui.forgottenFavorites
    if (forgotten.isNotEmpty()) {
        val title = stringResource(R.string.forgotten_favorites)
        val songs =
            forgotten.mapIndexed { index, song ->
                SongEntry(
                    key = song.id,
                    title = song.song.title,
                    subtitle = song.artists.joinToString { it.name },
                    thumbnailUrl = song.song.thumbnailUrl,
                    duration = song.song.duration.takeIf { it > 0 }?.let { makeTimeString(it * 1000L) },
                    onClick = { actions.playSongs(forgotten, index, title) },
                    onLongClick = { actions.showMenu(song) },
                )
            }
        blocks +=
            VibraBlock(key = "forgotten_favorites", relevance = 0.6f, minSize = BlockSize.Medium) { size, modifier ->
                SongsBlock(songs = songs, size = size, title = title, modifier = modifier)
            }
    }
    engineBlock(app.vibra.algo.home.AlgoHomeSection.Kind.ROTATION, 0.6f)?.let { blocks += it }
    return blocks
}

/** Calm skeleton (no flashing) matching the real block geometry. */
private fun LazyListScope.homeSkeleton() {
    item(key = "skeleton_for_you") { ArtworkSkeleton(VibraShapes.Card, Modifier.fillMaxWidth().height(244.dp)) }
    item(key = "skeleton_songs") { ArtworkSkeleton(VibraShapes.Card, Modifier.fillMaxWidth().height(258.dp)) }
    item(key = "skeleton_row") { ArtworkSkeleton(VibraShapes.Card, Modifier.fillMaxWidth().height(180.dp)) }
}

/** Stable block key of a feed section (also used to tell which sections were seen). */
private fun HomePage.Section.blockKey(): String = "section_${title}_${items.firstOrNull()?.id.orEmpty()}"

/**
 * The section's title when it describes its content, else null. YouTube heads its "similar
 * to" shelves with a strapline ("Similar to") over the seed's name and picture: the title
 * alone is then an artist or song whose music the shelf does not hold.
 */
private fun HomePage.Section.contentTitle(): String? = title.takeIf { label.isNullOrBlank() && thumbnail == null }

/** Converts YouTube "similar to" recommendations into unified [app.vibra.home.HomeShelf] entries. */
private fun HomeUiState.toSimilarFeedShelves(): List<app.vibra.home.HomeShelf> =
    similarRecommendations.mapIndexed { idx, recommendation ->
        app.vibra.home.HomeShelf(
            key = "similar_${recommendation.title.id}",
            title = null,
            source = app.vibra.home.HomeShelfSource.YOUTUBE,
            items = recommendation.items.map { app.vibra.home.HomeShelfItem.YouTube(it) },
            browseId = null,
            isPersonalMixShelf = false,
            originalIndex = idx,
        )
    }

/** Converts YouTube Home sections into unified [app.vibra.home.HomeShelf] entries. */
private fun HomeUiState.toYouTubeFeedShelves(): List<app.vibra.home.HomeShelf> =
    homePage
        ?.sections
        .orEmpty()
        .filter { it.items.isNotEmpty() && !VibraEmotionalShapes.isExcludedCategory(it.title) }
        .mapIndexed { idx, section ->
            app.vibra.home.HomeShelf(
                key = section.blockKey(),
                title = section.contentTitle(),
                source = app.vibra.home.HomeShelfSource.YOUTUBE,
                items = section.items.map { app.vibra.home.HomeShelfItem.YouTube(it) },
                browseId = section.endpoint?.browseId,
                isPersonalMixShelf = section.title.contains(MixMarker, ignoreCase = true),
                originalIndex = idx,
            )
        }

/** How a shelf is drawn: one step of [FeedRhythm]. */
private enum class FeedShape(
    val size: BlockSize,
    val relevance: Float,
) {
    Spotlight(BlockSize.Large, 1f),
    Large(BlockSize.Large, 0.9f),
    Medium(BlockSize.Medium, 0.7f),
    Small(BlockSize.Small, 0.4f),
}

/**
 * The sizes shelves take, in turn, all the way down the endless feed: big moments
 * between pairs of small tiles, so the page never settles into a run of equal blocks.
 */
private val FeedRhythm =
    listOf(
        FeedShape.Spotlight,
        FeedShape.Small,
        FeedShape.Small,
        FeedShape.Medium,
        FeedShape.Large,
        FeedShape.Small,
        FeedShape.Small,
        FeedShape.Medium,
    )

/** Songs a shelf needs (and share of its items, 60 %) to be drawn as a song list. */
private const val SongListMin = 4

/** A feed row counts as seen once it has stayed on screen this long. */
private const val SeenAfterMillis = 800L

/** Items of a seen section that were actually visible (a mosaic shows at most five). */
private const val SeenItemsPerSection = 5

/** Word YouTube Music puts in the titles of its personal mixes. */
private const val MixMarker = "mix"
