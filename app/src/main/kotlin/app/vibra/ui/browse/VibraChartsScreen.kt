/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.ui.components.GroupedItemPosition
import app.vibra.ui.components.MediaCardKind
import app.vibra.ui.components.VibraAlbumCover
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.components.VibraSectionHeader
import app.vibra.ui.detail.DetailTrackLeading
import app.vibra.ui.detail.VibraDetailTrackRow
import app.vibra.ui.detail.VibraMediaDetailFormat
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraNoir
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.extensions.togglePlayPause
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import moe.rukamori.archivetune.models.toMediaMetadata
import moe.rukamori.archivetune.playback.queues.YouTubeQueue
import moe.rukamori.archivetune.ui.component.LocalMenuState
import moe.rukamori.archivetune.ui.menu.YouTubeSongMenu
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.viewmodels.ChartsViewModel

private const val ChartSectionPreviewCount = 6

@Composable
fun VibraChartsScreen(
    navController: NavController,
    modifier: Modifier = Modifier,
    viewModel: ChartsViewModel = hiltViewModel(),
) {
    val menuState = LocalMenuState.current
    val playerConnection = LocalPlayerConnection.current ?: return
    val isPlaying by playerConnection.isPlaying.collectAsStateWithLifecycle()
    val mediaMetadata by playerConnection.mediaMetadata.collectAsStateWithLifecycle()

    val chartsPage by viewModel.chartsPage.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()

    val listState = rememberLazyListState()
    val expandedSections = remember { mutableStateMapOf<String, Boolean>() }

    LaunchedEffect(Unit) {
        if (chartsPage == null) {
            viewModel.loadCharts()
        }
    }

    LaunchedEffect(listState, chartsPage?.continuation, isLoading) {
        snapshotFlow {
            listState.layoutInfo.visibleItemsInfo.any { it.key == "charts_loading_more" }
        }.distinctUntilChanged()
            .filter { visible -> visible && !isLoading && chartsPage?.continuation != null }
            .collect { viewModel.loadMore() }
    }

    val chartSections =
        remember(chartsPage) {
            chartsPage?.sections
                ?.filter { it.title != "Top music videos" }
                .orEmpty()
        }
    val topVideosSection =
        remember(chartsPage) {
            chartsPage?.sections?.find { it.title == "Top music videos" }
        }
    val artworkUrls =
        remember(chartsPage) {
            chartsPage?.sections
                ?.flatMap { it.items }
                ?.mapNotNull { it.thumbnail }
                ?.distinct()
                ?.take(4)
                .orEmpty()
        }

    val playSong: (SongItem) -> Unit =
        remember(playerConnection, mediaMetadata?.id) {
            { song ->
                if (song.id == mediaMetadata?.id) {
                    playerConnection.player.togglePlayPause()
                } else {
                    playerConnection.playQueue(
                        YouTubeQueue(
                            endpoint = WatchEndpoint(videoId = song.id),
                            preloadItem = song.toMediaMetadata(),
                        ),
                    )
                }
            }
        }
    val showSongMenu: (SongItem) -> Unit =
        remember(menuState, navController) {
            { song ->
                menuState.show {
                    YouTubeSongMenu(
                        song = song,
                        navController = navController,
                        onDismiss = menuState::dismiss,
                    )
                }
            }
        }

    VibraBrowseListScaffold(
        title = stringResource(R.string.charts),
        artworkUrls = artworkUrls,
        listState = listState,
        onBack = navController::navigateUp,
        onBackLongClick = navController::backToMain,
        isLoading = isLoading && chartsPage == null,
        modifier = modifier,
    ) {
        when {
            chartsPage == null && error != null -> {
                item(key = "charts_error", contentType = "error_state") {
                    VibraBrowseStateCard(
                        title = stringResource(R.string.browse_load_failed),
                        body = stringResource(R.string.network_unavailable),
                        iconRes = R.drawable.ic_solar_danger_triangle_bold,
                        actionLabel = stringResource(R.string.vibra_search_retry),
                        onAction = viewModel::loadCharts,
                    )
                }
            }

            isLoading && chartsPage == null -> {
                item(key = "charts_skeleton", contentType = "list_skeleton") {
                    VibraBrowseListSkeleton(rows = 10)
                }
            }

            chartsPage != null && chartSections.isEmpty() && topVideosSection == null -> {
                item(key = "charts_empty", contentType = "empty_state") {
                    VibraBrowseStateCard(
                        title = stringResource(R.string.no_results_found),
                        body = stringResource(R.string.browse_empty_description),
                        iconRes = R.drawable.ic_solar_music_note,
                        actionLabel = stringResource(R.string.refresh),
                        onAction = viewModel::loadCharts,
                    )
                }
            }

            else -> {
                chartSections.forEachIndexed { sectionIndex, section ->
                    val songs = section.items.filterIsInstance<SongItem>().distinctBy { it.id }
                    if (songs.isNotEmpty()) {
                        val sectionKey = "chart_${sectionIndex}_${section.title.orEmpty()}"
                        val isExpanded = expandedSections[sectionKey] == true
                        val visibleSongs = if (isExpanded) songs else songs.take(ChartSectionPreviewCount)
                        val canToggle = songs.size > ChartSectionPreviewCount

                        item(
                            key = "${sectionKey}_header",
                            contentType = "section_header",
                        ) {
                            val sectionTitle =
                                when (val rawTitle = section.title) {
                                    "Trending" -> stringResource(R.string.trending)
                                    null -> stringResource(R.string.charts)
                                    else -> rawTitle
                                }
                            VibraSectionHeader(
                                title = sectionTitle,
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
                                        { expandedSections[sectionKey] = !isExpanded }
                                    } else {
                                        null
                                    },
                                modifier = Modifier.padding(top = if (sectionIndex == 0) 4.dp else 18.dp, bottom = 8.dp),
                            )
                        }

                        itemsIndexed(
                            items = visibleSongs,
                            key = { _, song -> "${sectionKey}_${song.id}" },
                            contentType = { _, _ -> "chart_song_row" },
                        ) { index, song ->
                            val position =
                                when {
                                    visibleSongs.size == 1 -> GroupedItemPosition.Single
                                    index == 0 -> GroupedItemPosition.First
                                    index == visibleSongs.lastIndex -> GroupedItemPosition.Last
                                    else -> GroupedItemPosition.Middle
                                }
                            VibraDetailTrackRow(
                                title = song.title,
                                subtitle = song.artists.joinToString { it.name },
                                leading = DetailTrackLeading.Thumbnail(song.thumbnail),
                                position = position,
                                songId = song.id,
                                durationText = VibraMediaDetailFormat.formatTrackDuration(song.duration),
                                isExplicit = song.explicit,
                                isActive = song.id == mediaMetadata?.id,
                                isPlaying = isPlaying,
                                onClick = { playSong(song) },
                                onLongClick = { showSongMenu(song) },
                            )
                        }
                    }
                }

                topVideosSection?.let { section ->
                    val videos = section.items.filterIsInstance<SongItem>().distinctBy { it.id }
                    if (videos.isNotEmpty()) {
                        item(key = "charts_videos_header", contentType = "section_header") {
                            VibraSectionHeader(
                                title = stringResource(R.string.top_music_videos),
                                modifier = Modifier.padding(top = 20.dp, bottom = 12.dp),
                            )
                        }
                        item(key = "charts_videos_row", contentType = "video_carousel") {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                items(
                                    items = videos,
                                    key = { "video_${it.id}" },
                                    contentType = { "chart_video_card" },
                                ) { video ->
                                    VibraAlbumCover(
                                        title = video.title,
                                        subtitle = video.artists.joinToString { it.name }.takeIf { it.isNotBlank() },
                                        artworkUrl = video.thumbnail,
                                        kind = MediaCardKind.Song,
                                        cornerRadius = VibraDimens.GlassRadius,
                                        aspectRatio = 16f / 9f,
                                        onClick = { playSong(video) },
                                        onLongClick = { showSongMenu(video) },
                                        modifier = Modifier.width(216.dp),
                                    )
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                }

                if (chartsPage?.continuation != null) {
                    item(key = "charts_loading_more", contentType = "loading_more") {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
                        ) {
                            VibraLoadingIndicator(
                                modifier = Modifier.size(24.dp),
                                color = VibraNoir.Accent,
                            )
                        }
                    }
                }
            }
        }
    }
}
