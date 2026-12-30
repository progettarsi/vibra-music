/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalFoundationApi::class, FlowPreview::class)

package app.vibra.ui.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import moe.rukamori.archivetune.extensions.hasBlockedArtist
import app.vibra.algo.home.AlgoHomePlan
import app.vibra.algo.home.AlgoHomeSection
import app.vibra.home.HomeFeedBlender
import app.vibra.home.HomeShelfItem
import app.vibra.ui.components.MediaCardKind
import app.vibra.ui.components.RefreshLogoState
import app.vibra.ui.components.ShelfEntry
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraHomeClassicSkeleton
import app.vibra.ui.components.VibraHomeHeaderGrid
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.components.VibraLogoMark
import app.vibra.ui.components.VibraMessageCard
import app.vibra.ui.components.VibraPrimaryWhiteButton
import app.vibra.ui.components.VibraSectionHeader
import app.vibra.ui.detail.VibraRevealTokens
import app.vibra.ui.detail.vibraBlurRevealOnChange
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.VibraPressScale
import app.vibra.ui.motion.combinedClickable
import app.vibra.ui.motion.expansionElement
import app.vibra.ui.motion.rememberVibraRevealSession
import app.vibra.ui.motion.vibraPressScale
import app.vibra.ui.motion.vibraRevealOnEnter
import app.vibra.ui.navigation.VibraItemActions
import app.vibra.ui.shell.VibraRoutes
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraShapes
import app.vibra.ui.theme.VibraTheme
import java.time.LocalTime
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.BuildConfig
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.db.entities.Artist as LocalArtist
import moe.rukamori.archivetune.home.HomeScreenState
import moe.rukamori.archivetune.home.HomeUiState
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.pages.HomePage
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeed
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem

private val ClassicCoverSize = 140.dp
private val ClassicCarouselCoverToTitleGap = 8.dp
private val ClassicCarouselTitleLineHeight = 17.sp
private val ClassicCarouselTitleToSubtitleGap = 2.dp
private val ClassicCarouselSubtitleLineHeight = 14.5.sp
private val ClassicCarouselMicroIconSize = 11.5.dp
private val ClassicCarouselHeightSlack = 3.dp
private val ClassicNoFontPadding = PlatformTextStyle(includeFontPadding = false)
private val ClassicExactLineHeightStyle =
    LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Proportional,
        trim = LineHeightStyle.Trim.None,
    )
private val ClassicQuickPickHeight = 54.dp
private val ClassicQuickPickThumbSize = 42.dp
private val ClassicQuickPickGap = 8.dp
private val ClassicSectionGap = 22.dp
private val ClassicBackdropBodyHeight = 236.dp

private fun SpotifyHomeFeedItem.coverImageUrl(): String? =
    when (this) {
        is SpotifyHomeFeedItem.Album -> imageUrl
        is SpotifyHomeFeedItem.Playlist -> imageUrl
        is SpotifyHomeFeedItem.Artist -> imageUrl
    }

private data class ClassicQuickPickAction(
    val fallbackIcon: Int,
    val onClick: () -> Unit,
    val onLongClick: (() -> Unit)?,
)

/**
 * Classic Home mode (`HomeStyle.CLASSIC`):
 * - Atmospheric soft-blurred top cover backdrop dissolving smoothly into `colors.back`
 * - Protective status-bar scrim + centered VIBRA wave logo (`VibraLogoMark`) + time-of-day greeting
 * - Compact 34 dp stadium filter/mood chips wired to `HomeAction.SelectChip`
 * - Chip-reactive 2×3 compact dark-glass Quick Picks grid (hardware `RoundedCornerShape`)
 * - Clean 140 dp horizontal carousels with text + content-type micro-icon strictly BELOW covers,
 *   labeled circular Artists, and normalized/deduplicated section headers.
 */
@Composable
internal fun VibraClassicHome(
    state: HomeScreenState,
    algoPlan: AlgoHomePlan,
    spotifyFeed: SpotifyHomeFeed?,
    listState: LazyListState,
    navController: NavController,
    actions: VibraItemActions,
    onToggleChip: (HomePage.Chip?) -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: (String?) -> Unit,
    onOpenSpotify: (SpotifyHomeFeedItem) -> Unit,
    modifier: Modifier = Modifier,
    logoState: RefreshLogoState? = null,
    previewCoverUrls: List<String?> = emptyList(),
    onRecordShelfItemClick: (HomeShelfItem) -> Unit = {},
    onRecordVisibleShelfItems: (List<HomeShelfItem>, String) -> Unit = { _, _ -> },
) {
    val colors = VibraTheme.colors
    val canvasColor = colors.back
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val bottomPadding = LocalPlayerAwareWindowInsets.current.asPaddingValues().calculateBottomPadding()
    val topPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val success = state as? HomeScreenState.Success
    val ui = success?.uiState

    val greeting =
        remember {
            when (LocalTime.now().hour) {
                in 5..11 -> R.string.vibra_greeting_morning
                in 12..17 -> R.string.vibra_greeting_afternoon
                else -> R.string.vibra_greeting_evening
            }
        }

    val songLabel = stringResource(R.string.vibra_search_kind_song)
    val albumLabel = stringResource(R.string.vibra_search_kind_album)
    val playlistLabel = stringResource(R.string.vibra_search_kind_playlist)
    val artistLabel = stringResource(R.string.vibra_search_kind_artist)
    val podcastLabel = stringResource(R.string.vibra_search_kind_podcast)
    val kindLabels =
        remember(songLabel, albumLabel, playlistLabel, artistLabel, podcastLabel) {
            ClassicKindLabels(
                song = songLabel,
                album = albumLabel,
                playlist = playlistLabel,
                artist = artistLabel,
                podcast = podcastLabel,
            )
        }

    val recentlyPlayedTitle = stringResource(R.string.vibra_recently_played)
    val madeForYouTitle = stringResource(R.string.vibra_made_for_you)
    val discoveriesTitle = stringResource(R.string.vibra_algo_discoveries)
    val appName = stringResource(R.string.app_name)

    val classicRevealKey =
        when (state) {
            HomeScreenState.Loading -> "loading"
            HomeScreenState.Empty -> "empty"
            is HomeScreenState.Error -> "error"
            is HomeScreenState.Success -> "ready_${ui?.selectedChip?.title.orEmpty()}"
        }
    val revealSession = rememberVibraRevealSession(classicRevealKey)

    val latestBlendedShelves by rememberUpdatedState(algoPlan.blendedShelves)
    val latestClassicFeedId by rememberUpdatedState(algoPlan.feedId ?: "classic")
    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo.visibleItemsInfo
            var hash = info.size
            for (i in info.indices) {
                hash = 31 * hash + info[i].key.hashCode()
            }
            hash
        }
            .debounce(1_200L)
            .collect {
                val visibleKeys = listState.layoutInfo.visibleItemsInfo.mapTo(HashSet()) { it.key.toString() }
                val visibleItems =
                    latestBlendedShelves
                        .filter { shelf -> "classic_bl_${shelf.key}" in visibleKeys }
                        .flatMap { it.items.take(4) }
                if (visibleItems.isNotEmpty()) {
                    onRecordVisibleShelfItems(visibleItems, "classic_${latestClassicFeedId}")
                }
            }
    }

    val classicContinuation = ui?.homePage?.continuation
    val classicIsLoadingMore by rememberUpdatedState(ui?.isLoadingMore == true)
    LaunchedEffect(listState, classicContinuation) {
        if (classicContinuation == null) return@LaunchedEffect
        snapshotFlow {
            val layout = listState.layoutInfo
            val total = layout.totalItemsCount
            val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= (total - 4).coerceAtLeast(0)
        }.distinctUntilChanged().collect { nearEnd ->
            if (nearEnd && !classicIsLoadingMore) {
                onLoadMore(classicContinuation)
            }
        }
    }

    val classicRawSections = ui?.homePage?.sections.orEmpty()
    val classicRawTitleByKey =
        remember(classicRawSections) {
            classicRawSections.associate { sec ->
                "section_${sec.title}_${sec.items.firstOrNull()?.id.orEmpty()}" to sec.title
            }
        }
    val classicHandledKeys =
        remember(algoPlan.plannedKeys, algoPlan.blendedShelves) {
            algoPlan.plannedKeys + algoPlan.blendedShelves.map { it.key }
        }
    val classicPaginatedTail =
        remember(classicRawSections, classicHandledKeys) {
            classicRawSections
                .filter { sec ->
                    !app.vibra.ui.theme.VibraEmotionalShapes.isExcludedCategory(sec.title) &&
                        !HomeLayoutComposer.isPodcastKeyword(sec.title)
                }.filter { sec ->
                    val key = "section_${sec.title}_${sec.items.firstOrNull()?.id.orEmpty()}"
                    key !in classicHandledKeys && sec.items.isNotEmpty()
                }
        }
    val chips = remember(ui?.homePage?.chips) { ui?.homePage?.chips.orEmpty().distinctBy { it.title } }

    // Cover URLs for the soft atmospheric top backdrop (reuses ForYou preview covers with rich fallbacks)
    val headerCoverUrls =
        remember(previewCoverUrls, ui, algoPlan.blendedShelves, spotifyFeed) {
            if (previewCoverUrls.isNotEmpty()) {
                previewCoverUrls
            } else {
                buildList {
                    ui?.speedDialItems.orEmpty().mapNotNullTo(this) { it.coverUrl }
                    ui?.quickPicks.orEmpty().mapNotNullTo(this) { it.thumbnailUrl }
                    ui?.keepListening.orEmpty().mapNotNullTo(this) { it.coverUrl }
                    ui?.remoteQuickPicks?.items.orEmpty().mapNotNullTo(this) { it.thumbnail }
                    ui?.homePage?.sections.orEmpty().flatMap { it.items }.mapNotNullTo(this) { it.thumbnail }
                    algoPlan.blendedShelves.flatMap { it.items }.mapNotNullTo(this) { item ->
                        when (item) {
                            is HomeShelfItem.YouTube -> item.item.thumbnail
                            is HomeShelfItem.Spotify -> item.item.coverImageUrl()
                        }
                    }
                    spotifyFeed?.sections.orEmpty().flatMap { it.items }.mapNotNullTo(this) { it.coverImageUrl() }
                }.filter { it.isNotBlank() }.distinct().take(9)
            }
        }

    // 2×3 Quick Picks: chip-reactive and resilient across local/remote/Spotify-only accounts
    // Keyed strictly on data fields (never ui.isLoadingMore / ui.isRefreshing) so pagination/refresh
    // flags never recompute Quick Picks or deduplicated shelves.
    val quickPickItems =
        remember(
            ui?.speedDialItems,
            ui?.quickPicks,
            ui?.remoteQuickPicks,
            ui?.keepListening,
            ui?.selectedChip,
            ui?.homePage,
            algoPlan.blendedShelves,
            actions,
            onOpenSpotify,
        ) {
            buildClassicQuickPickItems(
                ui = ui,
                blendedShelves = algoPlan.blendedShelves,
                actions = actions,
                onOpenSpotify = onOpenSpotify,
            )
        }
    val quickPickKeys =
        remember(quickPickItems) {
            buildSet {
                quickPickItems.forEach { item ->
                    add(item.id)
                    item.canonicalKey?.takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }

    val keepListeningEntries =
        remember(ui?.keepListening, quickPickKeys, actions) {
            val rawLocal = ui?.keepListening.orEmpty()
            val prioritized =
                ClassicHomeLogic.prioritizeDistinctFromQuickPicks(
                    items = rawLocal,
                    quickPickKeys = quickPickKeys,
                    keyOf = { local -> HomeFeedBlender.canonicalIdentityKey(local) ?: local.id },
                )
            prioritized.map { item -> item.toShelfEntry(actions) }
        }

    val madeForYouEntries =
        remember(algoPlan.sections, actions) {
            algoPlan.sections
                .firstOrNull { it.kind == AlgoHomeSection.Kind.DISCOVERIES || it.kind == AlgoHomeSection.Kind.MOMENT }
                ?.songs
                .orEmpty()
                .map { meta ->
                    ShelfEntry(
                        key = "algo_mfy_${meta.id}",
                        title = meta.title,
                        subtitle = meta.artists.joinToString { it.name }.takeIf { it.isNotBlank() },
                        thumbnailUrl = meta.thumbnailUrl,
                        playable = true,
                        kind = MediaCardKind.Song,
                        onClick = { actions.playPick(meta) },
                        onLongClick = null,
                    )
                }
        }

    // Unified, normalized & deduplicated Classic Home carousel sections
    val classicSections =
        remember(
            ui?.homePage,
            ui?.selectedChip,
            ui?.communitySection,
            ui?.similarRecommendations,
            ui?.forgottenFavorites,
            ui?.accountPlaylists,
            keepListeningEntries,
            madeForYouEntries,
            algoPlan.blendedShelves,
            classicRawTitleByKey,
            classicPaginatedTail,
            classicRawSections,
            recentlyPlayedTitle,
            madeForYouTitle,
            discoveriesTitle,
            actions,
            navController,
            onOpenSpotify,
        ) {
            if (ui == null) {
                emptyList()
            } else {
                val rawModels = ArrayList<ClassicSectionModel<ShelfEntry>>()
                val isFiltered = ui.selectedChip != null

                if (!isFiltered && keepListeningEntries.isNotEmpty()) {
                    rawModels +=
                        ClassicSectionModel(
                            key = "classic_recently_played",
                            title = recentlyPlayedTitle,
                            items = keepListeningEntries,
                            onSeeAll = { navController.navigate("history") },
                        )
                }

                val blended = if (!isFiltered) algoPlan.blendedShelves else emptyList()
                val blendedHasMadeFor =
                    blended.any { shelf ->
                        val title = shelf.title?.takeIf { it.isNotBlank() } ?: classicRawTitleByKey[shelf.key].orEmpty()
                        ClassicHomeLogic.sectionSemanticKey(title) == "family:made_for"
                    }

                if (!isFiltered && madeForYouEntries.isNotEmpty()) {
                    // When Spotify/YTM already provides a personalized "Made for ..." shelf, label Algo's
                    // song discoveries cleanly as "Discoveries for you" so no two "Made for..." sections clash.
                    rawModels +=
                        ClassicSectionModel(
                            key = "classic_made_for_you",
                            title = if (blendedHasMadeFor) discoveriesTitle else madeForYouTitle,
                            items = madeForYouEntries,
                        )
                }

                if (blended.isNotEmpty()) {
                    blended.forEach { shelf ->
                        val entries =
                            shelf.items.map { item ->
                                when (item) {
                                    is HomeShelfItem.YouTube -> {
                                        val base = item.item.toShelfEntry(actions)
                                        base.copy(
                                            onClick = {
                                                onRecordShelfItemClick(item)
                                                base.onClick()
                                            },
                                        )
                                    }
                                    is HomeShelfItem.Spotify ->
                                        item.item.toShelfEntry(
                                            onClick = {
                                                onRecordShelfItemClick(item)
                                                onOpenSpotify(item.item)
                                            },
                                        )
                                }
                            }
                        val title = shelf.title?.takeIf { it.isNotBlank() } ?: classicRawTitleByKey[shelf.key]
                        if (entries.isNotEmpty() && !title.isNullOrBlank()) {
                            rawModels +=
                                ClassicSectionModel(
                                    key = "classic_bl_${shelf.key}",
                                    title = title,
                                    items = entries,
                                    browseId = shelf.browseId,
                                    onSeeAll = shelf.browseId?.let { id -> { navController.navigate("browse/$id") } },
                                )
                        }
                    }
                    classicPaginatedTail.forEachIndexed { idx, section ->
                        val entries =
                            section.items
                                .filterNot { with(HomeLayoutComposer) { it.isPodcastContent() } }
                                .map { it.toShelfEntry(actions) }
                        if (entries.isNotEmpty() && section.title.isNotBlank()) {
                            rawModels +=
                                ClassicSectionModel(
                                    key = "classic_tail_${idx}_${section.title}_${section.items.firstOrNull()?.id.orEmpty()}",
                                    title = section.title,
                                    items = entries,
                                    browseId = section.endpoint?.browseId,
                                    onSeeAll = section.endpoint?.browseId?.let { id -> { navController.navigate("browse/$id") } },
                                )
                        }
                    }
                } else {
                    classicRawSections.forEachIndexed { idx, section ->
                        val entries = section.items.map { it.toShelfEntry(actions) }
                        if (entries.isNotEmpty() && section.title.isNotBlank()) {
                            rawModels +=
                                ClassicSectionModel(
                                    key = "classic_sec_${idx}_${section.title}_${section.items.firstOrNull()?.id.orEmpty()}",
                                    title = section.title,
                                    items = entries,
                                    browseId = section.endpoint?.browseId,
                                    onSeeAll = section.endpoint?.browseId?.let { id -> { navController.navigate("browse/$id") } },
                                )
                        }
                    }
                }

                ClassicHomeLogic.deduplicateSections(
                    sections = rawModels,
                    itemKeyOf = { it.key },
                )
            }
        }

    // Layer-phase scroll lambdas for the top atmospheric backdrop (0 recompositions per scroll frame)
    val backdropHeight = topPadding + ClassicBackdropBodyHeight
    val fadeDistancePx = with(density) { ClassicBackdropBodyHeight.toPx().coerceAtLeast(1f) }
    val scrollProgress: () -> Float =
        remember(listState, fadeDistancePx) {
            {
                if (listState.firstVisibleItemIndex > 0) {
                    1f
                } else {
                    (listState.firstVisibleItemScrollOffset / fadeDistancePx).coerceIn(0f, 1f)
                }
            }
        }
    val scrollOffsetPx: () -> Float =
        remember(listState, fadeDistancePx) {
            {
                if (listState.firstVisibleItemIndex > 0) {
                    -fadeDistancePx
                } else {
                    -listState.firstVisibleItemScrollOffset.toFloat()
                }
            }
        }
    val showTopBackdropVeil by remember(scrollProgress) { derivedStateOf { scrollProgress() < 0.995f } }

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(canvasColor),
    ) {
        // ── Layer 0: Soft atmospheric blurred top backdrop dissolving into canvasColor ──
        if (headerCoverUrls.isNotEmpty()) {
            VibraHomeHeaderGrid(
                coverUrls = headerCoverUrls,
                headerHeight = backdropHeight,
                scrollProgress = scrollProgress,
                scrollOffsetPx = scrollOffsetPx,
                pullProgress = logoState?.pull ?: { 0f },
                isRefreshing = logoState?.isRefreshing == true,
                rotationDegrees = -14f,
                pureBlackCanvas = (canvasColor == Color.Black),
                showLegacyEdgeGlows = false,
            )
            if (showTopBackdropVeil) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(backdropHeight + 76.dp)
                            .clearAndSetSemantics {}
                            .graphicsLayer {
                                val p = scrollProgress().coerceIn(0f, 1f)
                                alpha = (1f - p * 0.85f).coerceIn(0f, 1f)
                            }.drawWithCache {
                                val veil =
                                    Brush.verticalGradient(
                                        0.00f to canvasColor.copy(alpha = 0.72f),
                                        0.24f to canvasColor.copy(alpha = 0.44f),
                                        0.52f to canvasColor.copy(alpha = 0.62f),
                                        0.82f to canvasColor.copy(alpha = 0.94f),
                                        1.00f to canvasColor,
                                    )
                                onDrawBehind { drawRect(brush = veil) }
                            },
                )
            }
        }

        // ── Layer 1: Scrollable Classic Home content ─────────────────────────────────
        LazyColumn(
            state = listState,
            contentPadding =
                PaddingValues(
                    top = topPadding + 10.dp,
                    bottom = bottomPadding + 32.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(ClassicSectionGap),
            modifier =
                Modifier
                    .fillMaxSize()
                    .vibraBlurRevealOnChange(
                        triggerKey = classicRevealKey,
                        maxBlur = VibraRevealTokens.RevealBlur,
                        drift = VibraRevealTokens.DefaultDrift,
                        durationMs = VibraRevealTokens.RevealDurationMs,
                    ).then(
                        if (BuildConfig.DEBUG) {
                            Modifier
                                .testTag(if (success != null) "home_content" else "home_loading")
                                .semantics { testTagsAsResourceId = true }
                        } else {
                            Modifier
                        },
                    ),
        ) {
            // Centered VIBRA logo + Greeting + Compact filter chips tightly grouped for clean top cadence
            item(key = "classic_header") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp, bottom = 14.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = {
                                            if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
                                                scope.launch { listState.animateScrollToItem(0) }
                                            }
                                        },
                                    ).semantics { contentDescription = appName },
                        ) {
                            val homeAnchors = app.vibra.ui.shell.LocalVibraHomeAnchors.current
                            VibraLogoMark(
                                state = logoState,
                                color = VibraNoir.Accent.copy(alpha = 0.94f),
                                width = 46.dp,
                                height = 32.dp,
                                modifier =
                                    Modifier
                                        .graphicsLayer {
                                            alpha = if (homeAnchors?.isHomeLogoHiddenByLoader == true) 0f else 1f
                                        }.onGloballyPositioned { coords ->
                                            if ((listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0) ||
                                                homeAnchors?.homeLogoBounds == null
                                            ) {
                                                homeAnchors?.updateHomeLogo(coords.boundsInRoot())
                                            }
                                        },
                            )
                        }
                    }

                    Text(
                        text = stringResource(greeting),
                        style =
                            MaterialTheme.typography.headlineLarge.copy(
                                fontSize = 30.sp,
                                lineHeight = 34.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.6).sp,
                            ),
                        color = VibraNoir.Accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier =
                            Modifier
                                .padding(horizontal = VibraDimens.Gutter)
                                .semantics { heading() },
                    )

                    if (chips.isNotEmpty()) {
                        Spacer(Modifier.height(14.dp))
                        val selectedChip = ui?.selectedChip
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = VibraDimens.Gutter),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            item(key = "chip_all") {
                                ClassicFilterChip(
                                    label = stringResource(R.string.vibra_filter_all),
                                    selected = selectedChip == null,
                                    onClick = { onToggleChip(null) },
                                )
                            }
                            items(chips, key = { it.title }) { chip ->
                                ClassicFilterChip(
                                    label = chip.title,
                                    selected = selectedChip == chip,
                                    onClick = { onToggleChip(if (selectedChip == chip) null else chip) },
                                )
                            }
                        }
                    }
                }
            }

            when (val current = state) {
                HomeScreenState.Loading -> {
                    item(key = "classic_skeleton") { VibraHomeClassicSkeleton() }
                }

                HomeScreenState.Empty -> {
                    item(key = "classic_empty") {
                        VibraMessageCard(
                            title = stringResource(R.string.vibra_home_empty_title),
                            body = stringResource(R.string.vibra_home_empty_body),
                            modifier = Modifier.padding(horizontal = VibraDimens.Gutter),
                            action = {
                                VibraPrimaryWhiteButton(
                                    text = stringResource(R.string.vibra_open_profile),
                                    onClick = { navController.navigate(VibraRoutes.Profile) },
                                )
                            },
                        )
                    }
                }

                is HomeScreenState.Error -> {
                    item(key = "classic_error") {
                        VibraMessageCard(
                            title = stringResource(R.string.vibra_home_error_title),
                            body = stringResource(current.messageResId),
                            modifier = Modifier.padding(horizontal = VibraDimens.Gutter),
                            action = {
                                VibraPrimaryWhiteButton(
                                    text = stringResource(R.string.retry),
                                    onClick = onRefresh,
                                )
                            },
                        )
                    }
                }

                is HomeScreenState.Success -> {
                    val homeUi = current.uiState

                    if (quickPickItems.isNotEmpty()) {
                        item(key = "classic_quick_picks") {
                            ClassicQuickPickGrid(
                                items = quickPickItems,
                                modifier =
                                    Modifier
                                        .vibraRevealOnEnter(
                                            itemKey = "classic_quick_picks",
                                            session = revealSession,
                                        ).padding(horizontal = VibraDimens.Gutter),
                            )
                        }
                    }

                    items(classicSections, key = { it.key }) { section ->
                        ClassicHorizontalCarousel(
                            title = section.title,
                            entries = section.items,
                            kindLabels = kindLabels,
                            onSeeAll = section.onSeeAll,
                            modifier =
                                Modifier.vibraRevealOnEnter(
                                    itemKey = section.key,
                                    session = revealSession,
                                ),
                        )
                    }

                    if (homeUi.isLoadingMore) {
                        item(key = "classic_load_more") {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                VibraLoadingIndicator()
                            }
                        }
                    }
                }
            }
        }

        // ── Layer 2: Protective top scrim behind status bar for clean scroll pass-through ──
        Box(
            modifier =
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(topPadding + 36.dp)
                    .clearAndSetSemantics {}
                    .drawWithCache {
                        val topScrim =
                            Brush.verticalGradient(
                                0.00f to canvasColor.copy(alpha = 0.88f),
                                0.56f to canvasColor.copy(alpha = 0.44f),
                                1.00f to Color.Transparent,
                            )
                        onDrawBehind { drawRect(brush = topScrim) }
                    },
        )
    }
}

private fun buildClassicQuickPickItems(
    ui: HomeUiState?,
    blendedShelves: List<app.vibra.home.HomeShelf>,
    actions: VibraItemActions,
    onOpenSpotify: (SpotifyHomeFeedItem) -> Unit,
): List<ClassicQuickPickCandidate<ClassicQuickPickAction>> {
    if (ui == null) return emptyList()
    val candidates = ArrayList<ClassicQuickPickCandidate<ClassicQuickPickAction>>(16)
    val isFiltered = ui.selectedChip != null

    if (isFiltered) {
        // Chip-reactive quick picks: strictly use chip-filtered remote quick picks or the first section.
        ui.remoteQuickPicks?.items.orEmpty().forEach { yt ->
            candidates +=
                ClassicQuickPickCandidate(
                    id = "rqp_${yt.id}",
                    canonicalKey = HomeFeedBlender.canonicalIdentityKey(yt),
                    title = yt.title,
                    thumbnailUrl = yt.thumbnail,
                    isArtist = yt is ArtistItem,
                    payload =
                        ClassicQuickPickAction(
                            fallbackIcon = yt.toShelfEntry(actions).kind.defaultFallbackIcon,
                            onClick = { actions.open(yt) },
                            onLongClick = { actions.showMenu(yt) },
                        ),
                )
        }
        if (candidates.size < ClassicHomeLogic.QUICK_PICKS_MAX_ITEMS) {
            ui.homePage?.sections.orEmpty().firstOrNull()?.items.orEmpty().forEach { yt ->
                candidates +=
                    ClassicQuickPickCandidate(
                        id = "chip_${yt.id}",
                        canonicalKey = HomeFeedBlender.canonicalIdentityKey(yt),
                        title = yt.title,
                        thumbnailUrl = yt.thumbnail,
                        isArtist = yt is ArtistItem,
                        payload =
                            ClassicQuickPickAction(
                                fallbackIcon = yt.toShelfEntry(actions).kind.defaultFallbackIcon,
                                onClick = { actions.open(yt) },
                                onLongClick = { actions.showMenu(yt) },
                            ),
                    )
            }
        }
        return ClassicHomeLogic.composeQuickPicks(candidates)
    }

    // Default (All): prioritize pinned speed-dial items -> local quick picks -> keep listening -> remote/blended
    ui.speedDialItems.filterNot { it.hasBlockedArtist() }.forEach { local ->
        val kind = local.toShelfEntry(actions).kind
        candidates +=
            ClassicQuickPickCandidate(
                id = "sd_${local.id}",
                canonicalKey = HomeFeedBlender.canonicalIdentityKey(local),
                title = local.title,
                thumbnailUrl = local.coverUrl,
                isArtist = local is LocalArtist,
                payload =
                    ClassicQuickPickAction(
                        fallbackIcon = kind.defaultFallbackIcon,
                        onClick = { actions.open(local) },
                        onLongClick = { actions.showMenu(local) },
                    ),
            )
    }

    val quickPickSongs = ui.quickPicks.filterNot { it.hasBlockedArtist() }
    quickPickSongs.forEachIndexed { idx, song ->
        candidates +=
            ClassicQuickPickCandidate(
                id = "qp_${song.id}",
                canonicalKey = HomeFeedBlender.canonicalIdentityKey(song),
                title = song.title,
                thumbnailUrl = song.thumbnailUrl,
                isArtist = false,
                payload =
                    ClassicQuickPickAction(
                        fallbackIcon = MediaCardKind.Song.defaultFallbackIcon,
                        onClick = { actions.playSongs(quickPickSongs, idx, null) },
                        onLongClick = { actions.showMenu(song) },
                    ),
            )
    }

    ui.keepListening.filterNot { it.hasBlockedArtist() }.forEach { local ->
        val kind = local.toShelfEntry(actions).kind
        candidates +=
            ClassicQuickPickCandidate(
                id = "kl_${local.id}",
                canonicalKey = HomeFeedBlender.canonicalIdentityKey(local),
                title = local.title,
                thumbnailUrl = local.coverUrl,
                isArtist = local is LocalArtist,
                payload =
                    ClassicQuickPickAction(
                        fallbackIcon = kind.defaultFallbackIcon,
                        onClick = { actions.open(local) },
                        onLongClick = { actions.showMenu(local) },
                    ),
            )
    }

    ui.remoteQuickPicks?.items.orEmpty().forEach { yt ->
        candidates +=
            ClassicQuickPickCandidate(
                id = "rqp_${yt.id}",
                canonicalKey = HomeFeedBlender.canonicalIdentityKey(yt),
                title = yt.title,
                thumbnailUrl = yt.thumbnail,
                isArtist = yt is ArtistItem,
                payload =
                    ClassicQuickPickAction(
                        fallbackIcon = yt.toShelfEntry(actions).kind.defaultFallbackIcon,
                        onClick = { actions.open(yt) },
                        onLongClick = { actions.showMenu(yt) },
                    ),
            )
    }

    // Cold-start / Spotify-only fallback: take top non-artist items from the leading blended shelf
    if (candidates.size < ClassicHomeLogic.QUICK_PICKS_MAX_ITEMS) {
        blendedShelves.take(2).flatMap { it.items }.forEach { shelfItem ->
            when (shelfItem) {
                is HomeShelfItem.YouTube -> {
                    val yt = shelfItem.item
                    candidates +=
                        ClassicQuickPickCandidate(
                            id = "bl_yt_${yt.id}",
                            canonicalKey = HomeFeedBlender.canonicalIdentityKey(yt),
                            title = yt.title,
                            thumbnailUrl = yt.thumbnail,
                            isArtist = yt is ArtistItem,
                            payload =
                                ClassicQuickPickAction(
                                    fallbackIcon = yt.toShelfEntry(actions).kind.defaultFallbackIcon,
                                    onClick = { actions.open(yt) },
                                    onLongClick = { actions.showMenu(yt) },
                                ),
                        )
                }
                is HomeShelfItem.Spotify -> {
                    val sp = shelfItem.item
                    val entry = sp.toShelfEntry(onClick = { onOpenSpotify(sp) })
                    candidates +=
                        ClassicQuickPickCandidate(
                            id = "bl_sp_${sp.uri}",
                            canonicalKey = HomeFeedBlender.canonicalIdentityKey(sp),
                            title = entry.title,
                            thumbnailUrl = entry.thumbnailUrl,
                            isArtist = sp is SpotifyHomeFeedItem.Artist,
                            payload =
                                ClassicQuickPickAction(
                                    fallbackIcon = entry.kind.defaultFallbackIcon,
                                    onClick = { onOpenSpotify(sp) },
                                    onLongClick = null,
                                ),
                        )
                }
            }
        }
    }

    return ClassicHomeLogic.composeQuickPicks(candidates)
}

/**
 * Compact 34 dp stadium filter/mood chip for Classic Home:
 * - Selected: crisp white `VibraNoir.Accent` fill + dark `VibraNoir.OnAccent` text.
 * - Unselected: subtle dark glass surface + `0.75.dp` `colors.hairlineDivider` stroke + light text.
 * - Uses standard `Modifier.clickable` + `vibraPressScale` (zero double-squash).
 */
@Composable
private fun ClassicFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VibraTheme.colors
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val containerColor by animateColorAsState(
        targetValue =
            when {
                selected -> VibraNoir.Accent
                pressed -> colors.tappedSurface
                else -> colors.surface
            },
        animationSpec = VibraMotion.screen(),
        label = "classicChipBg",
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) VibraNoir.OnAccent else VibraNoir.Accent,
        animationSpec = VibraMotion.screen(),
        label = "classicChipFg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) Color.Transparent else colors.hairlineDivider,
        animationSpec = VibraMotion.screen(),
        label = "classicChipBorder",
    )

    Box(
        modifier =
            modifier
                .heightIn(min = 34.dp)
                .vibraPressScale(pressed, VibraPressScale.Card)
                .clip(CircleShape)
                .background(containerColor, CircleShape)
                .border(0.75.dp, borderColor, CircleShape)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Tab,
                    onClick = {
                        haptics.tick()
                        onClick()
                    },
                ).padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style =
                MaterialTheme.typography.labelLarge.copy(
                    fontSize = 13.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 2-column × up to 3-row compact dark-glass Quick Picks grid (max 6 pills). */
@Composable
private fun ClassicQuickPickGrid(
    items: List<ClassicQuickPickCandidate<ClassicQuickPickAction>>,
    modifier: Modifier = Modifier,
) {
    val rows = remember(items) { ClassicHomeLogic.chunkQuickPicks(items) }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(ClassicQuickPickGap),
    ) {
        rows.forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(ClassicQuickPickGap),
            ) {
                pair.forEach { item ->
                    ClassicQuickPickPill(
                        title = item.title,
                        thumbnailUrl = item.thumbnailUrl,
                        fallbackIcon = item.payload.fallbackIcon,
                        onClick = item.payload.onClick,
                        onLongClick = item.payload.onLongClick,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (pair.size == 1) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * Compact 54 dp dark-glass pill using hardware-analytic [VibraShapes.HomeSmallCard] &
 * [VibraShapes.ExtraSmall] (zero `SmoothCornerShape`, zero double-squash).
 */
@Composable
private fun ClassicQuickPickPill(
    title: String,
    thumbnailUrl: String?,
    fallbackIcon: Int,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = VibraTheme.colors
    val haptics = rememberVibraHaptics()
    val pillShape = VibraShapes.HomeSmallCard
    val thumbShape = VibraShapes.ExtraSmall
    val interactionSource = remember { MutableInteractionSource() }

    Row(
        modifier =
            modifier
                .height(ClassicQuickPickHeight)
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    hapticFeedbackEnabled = false,
                    role = Role.Button,
                    expansionShape = pillShape,
                    onClick = {
                        haptics.press()
                        onClick()
                    },
                    onLongClick =
                        onLongClick?.let { long ->
                            {
                                haptics.longPress()
                                long()
                            }
                        },
                ).clip(pillShape)
                .background(colors.surface, pillShape)
                .border(0.75.dp, colors.cardHairlineStroke, pillShape)
                .padding(start = 6.dp, top = 6.dp, bottom = 6.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .size(ClassicQuickPickThumbSize)
                    .clip(thumbShape)
                    .background(HomeCoverTileFallbackFill, thumbShape),
        ) {
            VibraArtwork(
                url = thumbnailUrl,
                shape = thumbShape,
                contentDescription = null,
                sizePx = SmallArtworkPx,
                fallbackIcon = fallbackIcon,
                modifier = Modifier.fillMaxSize(),
            )
            if (colors.cardHairlineStroke.alpha > 0f) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .border(0.5.dp, colors.cardHairlineStroke, thumbShape)
                            .clearAndSetSemantics {},
                )
            }
        }
        Text(
            text = title,
            style =
                MaterialTheme.typography.labelLarge.copy(
                    fontSize = 13.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
            color = VibraNoir.Accent,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier =
                Modifier
                    .weight(1f)
                    .expansionElement(title, "title"),
        )
    }
}

@Composable
private fun ClassicHorizontalCarousel(
    title: String,
    entries: List<ShelfEntry>,
    kindLabels: ClassicKindLabels,
    onSeeAll: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val titleSlotLines =
        remember(entries) {
            val allCircularArtists =
                entries.isNotEmpty() &&
                    entries.all { entry ->
                        ClassicHomeLogic.isCircularArtistCard(
                            kind = entry.kind,
                            circular = entry.circular,
                            playable = entry.playable,
                        )
                    }
            ClassicHomeLogic.carouselTitleSlotLines(allCircularArtists = allCircularArtists)
        }
    val carouselRowHeight =
        remember(density, titleSlotLines) {
            with(density) {
                ClassicHomeLogic.computeCarouselRowHeightDp(
                    coverSizeDp = ClassicCoverSize.value,
                    coverToTitleGapDp = ClassicCarouselCoverToTitleGap.value,
                    titleLineHeightDp = ClassicCarouselTitleLineHeight.toDp().value,
                    titleSlotLines = titleSlotLines,
                    titleToSubtitleGapDp = ClassicCarouselTitleToSubtitleGap.value,
                    subtitleLineHeightDp = ClassicCarouselSubtitleLineHeight.toDp().value,
                    microIconSizeDp = ClassicCarouselMicroIconSize.value,
                    verticalSlackDp = ClassicCarouselHeightSlack.value,
                ).dp
            }
        }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        VibraSectionHeader(
            title = title,
            actionLabel = if (onSeeAll != null) stringResource(R.string.vibra_see_all) else null,
            onActionClick = onSeeAll,
            modifier = Modifier.padding(horizontal = VibraDimens.Gutter),
        )
        LazyRow(
            modifier = Modifier.fillMaxWidth().height(carouselRowHeight),
            contentPadding = PaddingValues(horizontal = VibraDimens.Gutter),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            items(
                items = entries,
                key = { it.key },
                contentType = { entry ->
                    if (ClassicHomeLogic.isCircularArtistCard(entry.kind, entry.circular, entry.playable)) {
                        "classic_artist_card"
                    } else {
                        "classic_media_card"
                    }
                },
            ) { entry ->
                ClassicCarouselCard(
                    entry = entry,
                    kindLabels = kindLabels,
                )
            }
        }
    }
}

/**
 * Clean 140 dp Classic Home carousel card:
 * - Uncluttered 1:1 artwork (`CircleShape` for Artists, hardware `VibraShapes.HomeSmallCard` for
 *   Albums/Playlists/Songs/Podcasts) with zero text overlay and zero dark scrim.
 * - Consistent below-cover title + subtle micro-icon subtitle row; circular Artists always show
 *   their name and localized `"Artist"` label centered below the circle.
 */
@Composable
private fun ClassicCarouselCard(
    entry: ShelfEntry,
    kindLabels: ClassicKindLabels,
    modifier: Modifier = Modifier,
) {
    val colors = VibraTheme.colors
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val meta =
        remember(entry.title, entry.subtitle, entry.kind, entry.circular, entry.playable, entry.thumbnailUrl, kindLabels) {
            ClassicHomeLogic.resolveCarouselCardMeta(
                title = entry.title,
                subtitle = entry.subtitle,
                kind = entry.kind,
                circular = entry.circular,
                playable = entry.playable,
                artworkUrl = entry.thumbnailUrl,
                labels = kindLabels,
            )
        }
    val coverShape = if (meta.isCircularArtist) CircleShape else VibraShapes.HomeSmallCard
    val fallbackIcon = if (meta.isCircularArtist) MediaCardKind.Artist.defaultFallbackIcon else entry.kind.defaultFallbackIcon

    Column(
        modifier =
            modifier
                .width(ClassicCoverSize)
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    hapticFeedbackEnabled = false,
                    role = Role.Button,
                    expansionShape = coverShape,
                    onClick = {
                        haptics.press()
                        entry.onClick()
                    },
                    onLongClick =
                        entry.onLongClick?.let { long ->
                            {
                                haptics.longPress()
                                long()
                            }
                        },
                ),
        horizontalAlignment = if (meta.isCircularArtist) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        Box(
            modifier =
                Modifier
                    .size(ClassicCoverSize)
                    .clip(coverShape)
                    .background(HomeCoverTileFallbackFill, coverShape),
        ) {
            VibraArtwork(
                url = entry.thumbnailUrl,
                shape = coverShape,
                contentDescription = meta.displayTitle,
                sizePx = 440,
                fallbackIcon = fallbackIcon,
                modifier = Modifier.fillMaxSize(),
            )
            if (colors.cardHairlineStroke.alpha > 0f) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .border(0.75.dp, colors.cardHairlineStroke, coverShape)
                            .clearAndSetSemantics {},
                )
            }
        }

        Spacer(Modifier.height(ClassicCarouselCoverToTitleGap))

        Text(
            text = meta.displayTitle,
            style =
                MaterialTheme.typography.titleSmall.copy(
                    fontSize = 13.5.sp,
                    lineHeight = ClassicCarouselTitleLineHeight,
                    fontWeight = FontWeight.SemiBold,
                    platformStyle = ClassicNoFontPadding,
                    lineHeightStyle = ClassicExactLineHeightStyle,
                ),
            color = VibraNoir.Accent,
            maxLines = if (meta.isCircularArtist) 1 else 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = if (meta.isCircularArtist) TextAlign.Center else TextAlign.Start,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .expansionElement(meta.displayTitle, "title"),
        )

        Spacer(Modifier.height(ClassicCarouselTitleToSubtitleGap))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement =
                if (meta.isCircularArtist) {
                    Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)
                } else {
                    Arrangement.spacedBy(4.dp, Alignment.Start)
                },
        ) {
            Icon(
                painter = painterResource(meta.microIconRes),
                contentDescription = null,
                tint = colors.secondary,
                modifier = Modifier.size(ClassicCarouselMicroIconSize),
            )
            Text(
                text = meta.displaySubtitle,
                style =
                    MaterialTheme.typography.labelSmall.copy(
                        fontSize = 11.5.sp,
                        lineHeight = ClassicCarouselSubtitleLineHeight,
                        fontWeight = FontWeight.Medium,
                        platformStyle = ClassicNoFontPadding,
                        lineHeightStyle = ClassicExactLineHeightStyle,
                    ),
                color = colors.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = if (meta.isCircularArtist) TextAlign.Center else TextAlign.Start,
                modifier = if (meta.isCircularArtist) Modifier else Modifier.weight(1f),
            )
        }
    }
}
