/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.browse

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.ui.components.LocalVibraToastHost
import app.vibra.ui.components.VibraAlbumCover
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.motion.rememberVibraRevealSession
import app.vibra.ui.motion.vibraRevealOnEnter
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraNoir
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.browse.BrowseAction
import moe.rukamori.archivetune.browse.BrowseEvent
import moe.rukamori.archivetune.browse.BrowseScreenState
import moe.rukamori.archivetune.extensions.toMediaItem
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.playback.queues.ListQueue
import moe.rukamori.archivetune.ui.component.LocalMenuState
import moe.rukamori.archivetune.ui.menu.YouTubeAlbumMenu
import moe.rukamori.archivetune.ui.menu.YouTubeArtistMenu
import moe.rukamori.archivetune.ui.menu.YouTubePlaylistMenu
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.ui.utils.navigateToAlbum
import moe.rukamori.archivetune.ui.utils.navigateToArtist
import moe.rukamori.archivetune.viewmodels.BrowseViewModel

private const val BrowseLoadingPlaceholderCount = 8
private const val BrowsePaginationThreshold = 4

@Composable
fun VibraBrowseScreen(
    navController: NavController,
    modifier: Modifier = Modifier,
    viewModel: BrowseViewModel = hiltViewModel(),
) {
    val playerConnection = LocalPlayerConnection.current ?: return
    val menuState = LocalMenuState.current
    val toastHost = LocalVibraToastHost.current
    val state by viewModel.screenState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val unknownErrorMessage = stringResource(R.string.error_unknown)
    val coroutineScope = rememberCoroutineScope()
    val gridState = rememberLazyGridState()

    val onRetry = remember(viewModel) { { viewModel.onAction(BrowseAction.Retry) } }
    val onLoadMore = remember(viewModel) { { viewModel.onAction(BrowseAction.LoadMore) } }
    val onItemClick =
        remember(viewModel) {
            { item: YTItem -> viewModel.onAction(BrowseAction.OpenItem(item.id)) }
        }
    val onItemLongClick =
        remember(viewModel) {
            { item: YTItem -> viewModel.onAction(BrowseAction.OpenItemMenu(item.id)) }
        }

    LaunchedEffect(
        viewModel,
        navController,
        playerConnection,
        menuState,
        toastHost,
        coroutineScope,
        snackbarHostState,
        unknownErrorMessage,
    ) {
        viewModel.events.collect { event ->
            when (event) {
                is BrowseEvent.OpenAlbum -> navController.navigateToAlbum(event.browseId)
                is BrowseEvent.OpenPlaylist -> navController.navigate("online_playlist/${event.playlistId}")
                is BrowseEvent.OpenArtist -> navController.navigateToArtist(event.browseId)
                is BrowseEvent.OpenPodcast -> navController.navigate("podcast/${Uri.encode(event.browseId)}")
                is BrowseEvent.PlayEpisode -> {
                    playerConnection.playQueue(
                        ListQueue(
                            title = event.episode.podcast?.name ?: event.episode.title,
                            items = listOf(event.episode.toMediaItem()),
                        ),
                    )
                }

                is BrowseEvent.ShowItemMenu -> {
                    menuState.show {
                        when (val item = event.item) {
                            is AlbumItem -> {
                                YouTubeAlbumMenu(
                                    albumItem = item,
                                    navController = navController,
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

                            is ArtistItem -> {
                                YouTubeArtistMenu(
                                    artist = item,
                                    onDismiss = menuState::dismiss,
                                )
                            }

                            else -> Unit
                        }
                    }
                }

                is BrowseEvent.ShowMessage -> {
                    if (toastHost != null) {
                        toastHost.show(text = unknownErrorMessage)
                    } else {
                        snackbarHostState.showSnackbar(unknownErrorMessage)
                    }
                }
            }
        }
    }

    val successState = state as? BrowseScreenState.Success
    LaunchedEffect(
        gridState,
        successState?.uiState?.canLoadMore,
        successState?.uiState?.isLoadingMore,
        successState?.uiState?.items?.size,
    ) {
        val uiState = successState?.uiState ?: return@LaunchedEffect
        snapshotFlow {
            val layoutInfo = gridState.layoutInfo
            val lastVisibleIndex = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            layoutInfo.totalItemsCount > 0 && lastVisibleIndex >= layoutInfo.totalItemsCount - BrowsePaginationThreshold
        }.distinctUntilChanged()
            .filter { shouldLoad -> shouldLoad && uiState.canLoadMore && !uiState.isLoadingMore }
            .collect { onLoadMore() }
    }

    val title = state.resolvedTitle()
    val artworkUrls =
        remember(successState?.uiState?.items) {
            successState?.uiState?.items
                ?.take(4)
                ?.mapNotNull { it.thumbnail }
                .orEmpty()
        }
    val revealSession = rememberVibraRevealSession("browse_$title")

    VibraBrowseGridScaffold(
        title = title,
        artworkUrls = artworkUrls,
        gridState = gridState,
        onBack = navController::navigateUp,
        onBackLongClick = navController::backToMain,
        isLoading = state is BrowseScreenState.Loading,
        snackbarHost =
            if (toastHost == null) {
                { SnackbarHost(hostState = snackbarHostState) }
            } else {
                null
            },
        modifier = modifier,
    ) {
        when (val current = state) {
            BrowseScreenState.Loading -> {
                items(
                    count = BrowseLoadingPlaceholderCount,
                    key = { index -> "browse_skeleton_$index" },
                    contentType = { "grid_skeleton" },
                ) {
                    VibraBrowseGridTileSkeleton()
                }
            }

            is BrowseScreenState.Empty -> {
                item(
                    key = "browse_empty",
                    contentType = "empty_state",
                    span = { GridItemSpan(maxLineSpan) },
                ) {
                    VibraBrowseStateCard(
                        title = stringResource(R.string.no_results_found),
                        body = stringResource(R.string.browse_empty_description),
                        iconRes = R.drawable.ic_solar_music_note,
                    )
                }
            }

            is BrowseScreenState.Error -> {
                item(
                    key = "browse_error",
                    contentType = "error_state",
                    span = { GridItemSpan(maxLineSpan) },
                ) {
                    VibraBrowseStateCard(
                        title = stringResource(R.string.browse_load_failed),
                        body = stringResource(current.messageResId),
                        iconRes = R.drawable.ic_solar_danger_triangle_bold,
                        actionLabel = stringResource(R.string.retry),
                        onAction = onRetry,
                    )
                }
            }

            is BrowseScreenState.Success -> {
                val uiState = current.uiState
                items(
                    items = uiState.items,
                    key = YTItem::id,
                    contentType = { item -> item::class },
                ) { item ->
                    val supportsLongClick = item is AlbumItem || item is PlaylistItem || item is ArtistItem
                    VibraAlbumCover(
                        title = item.title,
                        subtitle = ytItemSubtitle(item),
                        artworkUrl = item.thumbnail,
                        kind = ytItemMediaCardKind(item),
                        cornerRadius = VibraDimens.GlassRadius,
                        onClick = { onItemClick(item) },
                        onLongClick = if (supportsLongClick) ({ onItemLongClick(item) }) else null,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .vibraRevealOnEnter(
                                    itemKey = item.id,
                                    session = revealSession,
                                    drift = 12.dp,
                                    durationMs = 280,
                                ),
                    )
                }

                if (uiState.isLoadingMore) {
                    item(
                        key = "browse_loading_more",
                        contentType = "loading_more",
                        span = { GridItemSpan(maxLineSpan) },
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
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

@Composable
private fun BrowseScreenState.resolvedTitle(): String =
    when (this) {
        is BrowseScreenState.Success ->
            (uiState.title ?: uiState.fallbackTitleResId?.let { stringResource(it) }).orEmpty()

        is BrowseScreenState.Empty ->
            (title ?: fallbackTitleResId?.let { stringResource(it) }).orEmpty()

        BrowseScreenState.Loading,
        is BrowseScreenState.Error,
        -> ""
    }
