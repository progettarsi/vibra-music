/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.browse

import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.navigation.NavController
import app.vibra.modules.ui.ExternalCatalogTrackRow
import app.vibra.search.searchArtworkEntityKey
import app.vibra.ui.components.GroupedItemPosition
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraSectionHeader
import app.vibra.ui.components.VibraTrackSubtitleRow
import app.vibra.ui.detail.DetailTrackLeading
import app.vibra.ui.detail.VibraDetailTrackRow
import app.vibra.ui.detail.VibraMediaDetailFormat
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.VibraPressScale
import app.vibra.ui.motion.vibraPressScale
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.extensions.toMediaItem
import moe.rukamori.archivetune.extensions.togglePlayPause
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.YouTube.SearchFilter.Companion.FILTER_ALBUM
import moe.rukamori.archivetune.innertube.YouTube.SearchFilter.Companion.FILTER_ARTIST
import moe.rukamori.archivetune.innertube.YouTube.SearchFilter.Companion.FILTER_COMMUNITY_PLAYLIST
import moe.rukamori.archivetune.innertube.YouTube.SearchFilter.Companion.FILTER_FEATURED_PLAYLIST
import moe.rukamori.archivetune.innertube.YouTube.SearchFilter.Companion.FILTER_PODCAST
import moe.rukamori.archivetune.innertube.YouTube.SearchFilter.Companion.FILTER_SONG
import moe.rukamori.archivetune.innertube.YouTube.SearchFilter.Companion.FILTER_VIDEO
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.EpisodeItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.PodcastItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.innertube.pages.SearchSummary
import moe.rukamori.archivetune.models.toMediaMetadata
import moe.rukamori.archivetune.playback.queues.ListQueue
import moe.rukamori.archivetune.playback.queues.YouTubeQueue
import moe.rukamori.archivetune.ui.component.LocalMenuState
import moe.rukamori.archivetune.ui.menu.YouTubeAlbumMenu
import moe.rukamori.archivetune.ui.menu.YouTubeArtistMenu
import moe.rukamori.archivetune.ui.menu.YouTubePlaylistMenu
import moe.rukamori.archivetune.ui.menu.YouTubeSongMenu
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.ui.utils.navigateToAlbum
import moe.rukamori.archivetune.ui.utils.navigateToArtist
import moe.rukamori.archivetune.viewmodels.OnlineSearchSort
import moe.rukamori.archivetune.viewmodels.OnlineSearchViewModel

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VibraOnlineSearchResultScreen(
    navController: NavController,
    searchSort: OnlineSearchSort,
    modifier: Modifier = Modifier,
    viewModel: OnlineSearchViewModel = hiltViewModel(),
) {
    val menuState = LocalMenuState.current
    val playerConnection = LocalPlayerConnection.current ?: return
    val isPlaying by playerConnection.isPlaying.collectAsStateWithLifecycle()
    val mediaMetadata by playerConnection.mediaMetadata.collectAsStateWithLifecycle()

    val coroutineScope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    val searchFilter by viewModel.filter.collectAsStateWithLifecycle()
    val searchSummary = viewModel.summaryPage
    val itemsPage by remember(searchFilter) {
        derivedStateOf {
            searchFilter?.value?.let { viewModel.viewStateMap[it] }
        }
    }

    val allLabel = stringResource(R.string.filter_all)
    val songsLabel = stringResource(R.string.filter_songs)
    val externalLabel = stringResource(R.string.vibra_filter_external)
    val videosLabel = stringResource(R.string.filter_videos)
    val albumsLabel = stringResource(R.string.filter_albums)
    val artistsLabel = stringResource(R.string.filter_artists)
    val podcastLabel = stringResource(R.string.podcast)
    val communityPlaylistsLabel = stringResource(R.string.filter_community_playlists)
    val featuredPlaylistsLabel = stringResource(R.string.filter_featured_playlists)

    val filterChips =
        remember(
            viewModel.hasExternalSearchModules,
            allLabel,
            songsLabel,
            externalLabel,
            videosLabel,
            albumsLabel,
            artistsLabel,
            podcastLabel,
            communityPlaylistsLabel,
            featuredPlaylistsLabel,
        ) {
            buildList<BrowseFilterChip<YouTube.SearchFilter?>> {
                add(BrowseFilterChip(null, allLabel))
                add(BrowseFilterChip(FILTER_SONG, songsLabel))
                if (viewModel.hasExternalSearchModules) {
                    add(
                        BrowseFilterChip(
                            YouTube.SearchFilter(OnlineSearchViewModel.EXTERNAL_FILTER_VALUE),
                            externalLabel,
                        ),
                    )
                }
                add(BrowseFilterChip(FILTER_VIDEO, videosLabel))
                add(BrowseFilterChip(FILTER_ALBUM, albumsLabel))
                add(BrowseFilterChip(FILTER_ARTIST, artistsLabel))
                add(BrowseFilterChip(FILTER_PODCAST, podcastLabel))
                add(BrowseFilterChip(FILTER_COMMUNITY_PLAYLIST, communityPlaylistsLabel))
                add(BrowseFilterChip(FILTER_FEATURED_PLAYLIST, featuredPlaylistsLabel))
            }
        }

    val allModeSections =
        buildList<SearchSummary> {
            searchSummary
                ?.summaries
                ?.firstOrNull()
                ?.takeIf { it.items.isNotEmpty() }
                ?.let(::add)

            listOf(
                FILTER_SONG to songsLabel,
                FILTER_VIDEO to videosLabel,
                FILTER_ALBUM to albumsLabel,
                FILTER_ARTIST to artistsLabel,
                FILTER_PODCAST to podcastLabel,
                FILTER_COMMUNITY_PLAYLIST to communityPlaylistsLabel,
                FILTER_FEATURED_PLAYLIST to featuredPlaylistsLabel,
            ).forEach { (sectionFilter, sectionTitle) ->
                viewModel.viewStateMap[sectionFilter.value]
                    ?.items
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { items ->
                        add(SearchSummary(title = sectionTitle, items = items))
                    }
            }
        }

    val isAllModeLoaded =
        searchSummary != null ||
            listOf(
                FILTER_SONG,
                FILTER_VIDEO,
                FILTER_ALBUM,
                FILTER_ARTIST,
                FILTER_PODCAST,
                FILTER_COMMUNITY_PLAYLIST,
                FILTER_FEATURED_PLAYLIST,
            ).all { viewModel.viewStateMap.containsKey(it.value) }

    val artworkUrls =
        remember(searchFilter, allModeSections, itemsPage) {
            val source =
                if (searchFilter == null) {
                    allModeSections.firstOrNull()?.items.orEmpty()
                } else {
                    itemsPage?.items.orEmpty()
                }
            source.take(4).mapNotNull { it.thumbnail }
        }

    LaunchedEffect(listState, searchFilter, itemsPage?.continuation, itemsPage?.items?.size) {
        snapshotFlow {
            listState.layoutInfo.visibleItemsInfo.any { it.key == "loading" }
        }.collect { shouldLoadMore ->
            if (!shouldLoadMore) return@collect
            viewModel.loadMore()
        }
    }

    val onItemClick: (YTItem) -> Unit =
        remember(playerConnection, navController, mediaMetadata?.id) {
            { item ->
                when (item) {
                    is SongItem -> {
                        if (item.id == mediaMetadata?.id) {
                            playerConnection.player.togglePlayPause()
                        } else {
                            playerConnection.playQueue(
                                YouTubeQueue(
                                    WatchEndpoint(videoId = item.id),
                                    item.toMediaMetadata(),
                                ),
                            )
                        }
                    }

                    is AlbumItem -> navController.navigateToAlbum(item.id)
                    is ArtistItem -> navController.navigateToArtist(item.id)
                    is PlaylistItem -> navController.navigate("online_playlist/${item.id}")
                    is PodcastItem -> navController.navigate("podcast/${Uri.encode(item.browseId)}")
                    is EpisodeItem -> {
                        playerConnection.playQueue(
                            ListQueue(
                                title = item.podcast?.name ?: item.title,
                                items = listOf(item.toMediaItem()),
                            ),
                        )
                    }
                }
            }
        }

    val buildLongClick: (YTItem) -> (() -> Unit)? =
        remember(menuState, navController, coroutineScope) {
            { item ->
                if (item is PodcastItem || item is EpisodeItem) {
                    null
                } else {
                    {
                        menuState.show {
                            when (item) {
                                is SongItem -> {
                                    YouTubeSongMenu(
                                        song = item,
                                        navController = navController,
                                        onDismiss = menuState::dismiss,
                                    )
                                }

                                is AlbumItem -> {
                                    YouTubeAlbumMenu(
                                        albumItem = item,
                                        navController = navController,
                                        onDismiss = menuState::dismiss,
                                    )
                                }

                                is ArtistItem -> {
                                    YouTubeArtistMenu(
                                        artist = item,
                                        onDismiss = menuState::dismiss,
                                    )
                                }

                                is PlaylistItem -> {
                                    YouTubePlaylistMenu(
                                        playlist = item,
                                        coroutineScope = coroutineScope,
                                        onDismiss = menuState::dismiss,
                                    )
                                }

                                is PodcastItem, is EpisodeItem -> Unit
                            }
                        }
                    }
                }
            }
        }

    val isExternalFilter = searchFilter?.value == OnlineSearchViewModel.EXTERNAL_FILTER_VALUE
    val failure =
        if (isExternalFilter) {
            null
        } else {
            searchFilter?.let { if (itemsPage == null) viewModel.failureOf(it) else null }
                ?: viewModel.allModeFailure().takeIf { searchFilter == null && allModeSections.isEmpty() }
        }
    val isInitialLoading =
        !isExternalFilter &&
            failure == null &&
            ((searchFilter == null && allModeSections.isEmpty() && !isAllModeLoaded) ||
                (searchFilter != null && itemsPage == null))

    VibraBrowseListScaffold(
        title = viewModel.query,
        artworkUrls = artworkUrls,
        listState = listState,
        onBack = navController::navigateUp,
        onBackLongClick = navController::backToMain,
        isLoading = isInitialLoading,
        modifier = modifier,
    ) {
        item(key = "search_filter_chips", contentType = "filter_chips") {
            VibraBrowseChipRow(
                chips = filterChips,
                selected = searchFilter,
                onSelect = { nextFilter ->
                    if (viewModel.filter.value != nextFilter) {
                        viewModel.filter.value = nextFilter
                    }
                    coroutineScope.launch { listState.animateScrollToItem(0) }
                },
                modifier = Modifier.padding(bottom = 12.dp),
            )
        }

        when {
            isExternalFilter -> {
                val tracks = viewModel.externalTracks
                items(
                    items = tracks,
                    key = { "ext_${it.moduleId}_${it.trackId}" },
                    contentType = { "external_search_result" },
                ) { track ->
                    ExternalCatalogTrackRow(
                        track = track,
                        onClick = {
                            playerConnection.playQueue(track.toExternalPlayQueue())
                        },
                    )
                }
                if (viewModel.externalLoading) {
                    item(key = "ext_loading", contentType = "loading") {
                        VibraBrowseListSkeleton(rows = 6)
                    }
                } else if (viewModel.externalLoaded && tracks.isEmpty()) {
                    item(key = "ext_empty", contentType = "empty") {
                        VibraBrowseStateCard(
                            title = stringResource(R.string.vibra_search_no_results),
                            body = stringResource(R.string.vibra_search_no_results_body),
                            iconRes = VibraIcons.Search,
                        )
                    }
                }
            }

            failure != null -> {
                item(key = "load_failed", contentType = "error") {
                    VibraBrowseStateCard(
                        title = stringResource(R.string.browse_load_failed),
                        body = stringResource(failure),
                        iconRes = R.drawable.ic_solar_danger_triangle_bold,
                        actionLabel = stringResource(R.string.retry),
                        onAction = viewModel::retry,
                    )
                }
            }

            isInitialLoading -> {
                item(key = "initial_loading", contentType = "loading") {
                    VibraBrowseListSkeleton(rows = 8)
                }
            }

            searchFilter == null -> {
                allModeSections.forEachIndexed { sectionIndex, summary ->
                    item(
                        key = "section_header_${summary.title}_$sectionIndex",
                        contentType = "section_header",
                    ) {
                        VibraSectionHeader(
                            title = summary.title,
                            modifier = Modifier.padding(top = if (sectionIndex == 0) 4.dp else 18.dp, bottom = 8.dp),
                        )
                    }

                    val sorted = viewModel.sortedItems(summary.items, searchSort)
                    itemsIndexed(
                        items = sorted,
                        key = { itemIndex, item -> "${summary.title}/${item.id}/$itemIndex" },
                        contentType = { _, item -> item::class },
                    ) { index, item ->
                        val position =
                            when {
                                sorted.size == 1 -> GroupedItemPosition.Single
                                index == 0 -> GroupedItemPosition.First
                                index == sorted.lastIndex -> GroupedItemPosition.Last
                                else -> GroupedItemPosition.Middle
                            }
                        OnlineSearchResultItemRow(
                            item = item,
                            position = position,
                            activeSongId = mediaMetadata?.id,
                            activeAlbumId = mediaMetadata?.album?.id,
                            isPlaying = isPlaying,
                            onClick = { onItemClick(item) },
                            onLongClick = buildLongClick(item),
                        )
                    }

                    item(
                        key = "section_spacer_${summary.title}_$sectionIndex",
                        contentType = "section_spacer",
                    ) {
                        Spacer(Modifier.height(4.dp))
                    }
                }

                if (allModeSections.isEmpty() && isAllModeLoaded) {
                    item(key = "empty_all", contentType = "empty") {
                        VibraBrowseStateCard(
                            title = stringResource(R.string.vibra_search_no_results),
                            body = stringResource(R.string.vibra_search_no_results_body),
                            iconRes = VibraIcons.Search,
                        )
                    }
                }
            }

            else -> {
                val sorted = viewModel.sortedItems(itemsPage?.items.orEmpty().distinctBy { it.id }, searchSort)
                itemsIndexed(
                    items = sorted,
                    key = { _, item -> "filtered_${item.id}" },
                    contentType = { _, item -> item::class },
                ) { index, item ->
                    val position =
                        when {
                            sorted.size == 1 -> GroupedItemPosition.Single
                            index == 0 -> GroupedItemPosition.First
                            index == sorted.lastIndex -> GroupedItemPosition.Last
                            else -> GroupedItemPosition.Middle
                        }
                    OnlineSearchResultItemRow(
                        item = item,
                        position = position,
                        activeSongId = mediaMetadata?.id,
                        activeAlbumId = mediaMetadata?.album?.id,
                        isPlaying = isPlaying,
                        onClick = { onItemClick(item) },
                        onLongClick = buildLongClick(item),
                    )
                }

                val loadMoreFailure = viewModel.loadMoreFailureOf(searchFilter)
                if (itemsPage?.continuation != null) {
                    if (loadMoreFailure != null) {
                        item(key = "load_more_error", contentType = "error") {
                            Spacer(Modifier.height(8.dp))
                            VibraBrowseStateCard(
                                title = stringResource(R.string.browse_load_failed),
                                body = stringResource(loadMoreFailure),
                                iconRes = R.drawable.ic_solar_danger_triangle_bold,
                                actionLabel = stringResource(R.string.retry),
                                onAction = { viewModel.loadMore(isRetry = true) },
                            )
                        }
                    } else {
                        item(key = "loading", contentType = "loading") {
                            Spacer(Modifier.height(8.dp))
                            VibraBrowseListSkeleton(rows = 3)
                        }
                    }
                }

                if (itemsPage?.items?.isEmpty() == true) {
                    item(key = "empty_filtered", contentType = "empty") {
                        VibraBrowseStateCard(
                            title = stringResource(R.string.vibra_search_no_results),
                            body = stringResource(R.string.vibra_search_no_results_body),
                            iconRes = VibraIcons.Search,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LazyItemScope.OnlineSearchResultItemRow(
    item: YTItem,
    position: GroupedItemPosition,
    activeSongId: String?,
    activeAlbumId: String?,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
) {
    if (item is ArtistItem) {
        val haptics = rememberVibraHaptics()
        val radii = LocalVibraRadii.current
        val interactionSource = remember { MutableInteractionSource() }
        val pressed by interactionSource.collectIsPressedAsState()
        val rowBg = if (pressed) VibraNoir.TappedSurface else Color.Transparent

        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = VibraDimens.RowHeight)
                    .vibraPressScale(pressed = pressed, scale = VibraPressScale.Row)
                    .clip(radii.glassRowShape)
                    .background(rowBg)
                    .combinedClickable(
                        interactionSource = interactionSource,
                        indication = null,
                        role = Role.Button,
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
                    ).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val hairlineStroke = VibraTheme.colors.cardHairlineStroke
            Box(
                modifier =
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .then(
                            if (hairlineStroke.alpha > 0f) {
                                Modifier.border(0.75.dp, hairlineStroke, CircleShape)
                            } else {
                                Modifier
                            },
                        ),
                contentAlignment = Alignment.Center,
            ) {
                VibraArtwork(
                    url = item.thumbnail,
                    shape = CircleShape,
                    sizePx = SmallArtworkPx,
                    fallbackIcon = VibraIcons.User,
                    entityKey = searchArtworkEntityKey(item),
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = item.title,
                    style =
                        MaterialTheme.typography.titleMedium.copy(
                            fontSize = 15.5.sp,
                            lineHeight = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                    color = VibraNoir.Accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                VibraTrackSubtitleRow(
                    subtitle = stringResource(R.string.vibra_search_kind_artist),
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp, lineHeight = 16.sp),
                    color = VibraNoir.Secondary,
                )
            }
        }
        return
    }

    val isActive =
        when (item) {
            is SongItem -> activeSongId == item.id
            is AlbumItem -> activeAlbumId == item.id
            else -> false
        }
    val kindLabel =
        when (item) {
            is AlbumItem -> stringResource(R.string.vibra_search_kind_album)
            is PlaylistItem -> stringResource(R.string.vibra_search_kind_playlist)
            is PodcastItem -> stringResource(R.string.vibra_search_kind_podcast)
            is EpisodeItem -> stringResource(R.string.vibra_search_kind_episode)
            is SongItem -> null
            is ArtistItem -> null
        }
    val subtitleText =
        remember(item, kindLabel) {
            val base = ytItemSubtitle(item)
            val views = (item as? SongItem)?.viewCountText?.takeIf { it.isNotBlank() }
            listOfNotNull(kindLabel, base, views)
                .joinToString(" · ")
        }
    val durationText =
        when (item) {
            is SongItem -> VibraMediaDetailFormat.formatTrackDuration(item.duration)
            is EpisodeItem -> VibraMediaDetailFormat.formatTrackDuration(item.duration)
            else -> null
        }
    val fallbackIcon = ytItemMediaCardKind(item).defaultFallbackIcon

    VibraDetailTrackRow(
        title = item.title,
        subtitle = subtitleText,
        leading =
            DetailTrackLeading.Thumbnail(
                artworkUrl = item.thumbnail,
                fallbackIcon = fallbackIcon,
                entityKey = searchArtworkEntityKey(item),
            ),
        position = position,
        songId = (item as? SongItem)?.id,
        durationText = durationText,
        isExplicit = (item as? SongItem)?.explicit == true || (item as? AlbumItem)?.explicit == true,
        isActive = isActive,
        isPlaying = isPlaying,
        onClick = onClick,
        onLongClick = onLongClick,
    )
}
