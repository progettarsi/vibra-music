/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 *
 * Vibra: Noir Moderno Artist items sub-screen (remote "See all" / "More albums" — Songs list
 * or Albums / Singles / Videos / Related Artists 2-column cover grid with real glass TopBar).
 */

package moe.rukamori.archivetune.ui.screens.artist

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.playback.lazyMediaItems
import app.vibra.playback.metadataOf
import app.vibra.ui.browse.VibraBrowseStateCard
import app.vibra.ui.components.MediaCardKind
import app.vibra.ui.components.VibraAlbumCover
import app.vibra.ui.components.vibraGlassItems
import app.vibra.ui.detail.DetailTrackLeading
import app.vibra.ui.detail.VibraArtistGridSubScreenScaffold
import app.vibra.ui.detail.VibraArtistGridTileSkeleton
import app.vibra.ui.detail.VibraArtistListSubScreenScaffold
import app.vibra.ui.detail.VibraArtistSubListSkeleton
import app.vibra.ui.detail.VibraDetailTrackRow
import app.vibra.ui.detail.VibraMediaDetailFormat
import app.vibra.ui.motion.rememberVibraRevealSession
import app.vibra.ui.motion.vibraRevealOnEnter
import app.vibra.ui.navigation.rememberVibraItemActions
import app.vibra.ui.theme.VibraDimens
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.extensions.togglePlayPause
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.pages.ArtistItemsPageLayout
import moe.rukamori.archivetune.playback.queues.ListQueue
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.viewmodels.ArtistItemsViewModel

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ArtistItemsScreen(
    navController: NavController,
    @Suppress("UNUSED_PARAMETER") scrollBehavior: TopAppBarScrollBehavior,
    viewModel: ArtistItemsViewModel = hiltViewModel(),
) {
    val playerConnection = LocalPlayerConnection.current ?: return
    val isPlaying by playerConnection.isPlaying.collectAsStateWithLifecycle()
    val mediaMetadata by playerConnection.mediaMetadata.collectAsStateWithLifecycle()
    val itemActions = rememberVibraItemActions(navController)

    val lazyListState = rememberLazyListState()
    val lazyGridState = rememberLazyGridState()

    val title by viewModel.title.collectAsStateWithLifecycle()
    val itemsPage by viewModel.itemsPage.collectAsStateWithLifecycle()
    val itemsLayout by viewModel.itemsLayout.collectAsStateWithLifecycle()

    LaunchedEffect(lazyListState) {
        snapshotFlow {
            lazyListState.layoutInfo.visibleItemsInfo.any { it.key == "loading" }
        }.collect { shouldLoadMore ->
            if (shouldLoadMore) viewModel.loadMore()
        }
    }

    LaunchedEffect(lazyGridState) {
        snapshotFlow {
            lazyGridState.layoutInfo.visibleItemsInfo.any { it.key == "loading" }
        }.collect { shouldLoadMore ->
            if (shouldLoadMore) viewModel.loadMore()
        }
    }

    val allItems = remember(itemsPage?.items) { itemsPage?.items.orEmpty().distinctBy { it.id } }
    val artworkUrls = remember(allItems) { allItems.mapNotNull { it.thumbnail }.filter { it.isNotBlank() }.distinct() }
    val isLoading = itemsPage == null
    val isSongList = isLoading || (itemsLayout == ArtistItemsPageLayout.LIST && allItems.firstOrNull() is SongItem)

    if (isSongList) {
        val songs = remember(allItems) { allItems.filterIsInstance<SongItem>() }
        val resolvedTitle =
            when {
                title.isNotBlank() -> title
                isLoading -> ""
                else -> stringResource(R.string.vibra_artist_popular)
            }
        val subtitle =
            if (songs.isNotEmpty()) {
                pluralStringResource(R.plurals.n_song, songs.size, songs.size)
            } else {
                null
            }

        val listRevealSession = rememberVibraRevealSession("artist_items_list_$resolvedTitle")

        VibraArtistListSubScreenScaffold(
            title = resolvedTitle,
            subtitle = subtitle,
            artworkUrls = artworkUrls,
            listState = lazyListState,
            onBack = { navController.navigateUp() },
            onBackLongClick = { navController.backToMain() },
            onPlay =
                songs.takeIf { it.isNotEmpty() }?.let { list ->
                    {
                        playerConnection.playQueue(
                            ListQueue(
                                title = resolvedTitle,
                                items = list.lazyMediaItems { metadataOf(it) },
                            ),
                        )
                    }
                },
            onShuffle =
                songs.takeIf { it.isNotEmpty() }?.let { list ->
                    {
                        playerConnection.playQueue(
                            ListQueue(
                                title = resolvedTitle,
                                items = list.shuffled().lazyMediaItems { metadataOf(it) },
                            ),
                        )
                    }
                },
            useScatteredBackdrop = true,
            isLoading = isLoading,
        ) {
            if (isLoading) {
                item(key = "artist_items_list_skeleton") {
                    VibraArtistSubListSkeleton(rows = 8)
                }
            } else if (songs.isEmpty()) {
                // Vibra: Noir empty state when remote artist song list returns empty.
                item(key = "artist_items_list_empty", contentType = "empty_state") {
                    VibraBrowseStateCard(
                        title = stringResource(R.string.no_results_found),
                        body = stringResource(R.string.browse_empty_description),
                        iconRes = R.drawable.ic_solar_music_note,
                    )
                }
            } else {
                vibraGlassItems(
                    items = songs,
                    key = { _, song -> "artist_items_song_${song.id}" },
                ) { index, song, position ->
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
                        onClick = {
                            if (song.id == mediaMetadata?.id) {
                                playerConnection.player.togglePlayPause()
                            } else {
                                playerConnection.playQueue(
                                    ListQueue(
                                        title = title,
                                        items = songs.lazyMediaItems { metadataOf(it) },
                                        startIndex = index,
                                    ),
                                )
                            }
                        },
                        onLongClick = { itemActions.showMenu(song) },
                        modifier =
                            Modifier.vibraRevealOnEnter(
                                itemKey = "artist_items_song_${song.id}",
                                session = listRevealSession,
                                drift = 10.dp,
                                durationMs = 280,
                                delayMs = (index * 16).coerceAtMost(96),
                            ),
                    )
                }

                if (itemsPage?.continuation != null) {
                    item(key = "loading") {
                        Spacer(Modifier.height(12.dp))
                        VibraArtistSubListSkeleton(rows = 3)
                    }
                }
            }
        }
    } else {
        val isArtistsOnly = remember(allItems) { allItems.isNotEmpty() && allItems.all { it is ArtistItem } }
        val isAlbumsOnly = remember(allItems) { allItems.isNotEmpty() && allItems.all { it is AlbumItem } }
        val resolvedTitle =
            title.ifBlank {
                when {
                    isArtistsOnly -> stringResource(R.string.artists)
                    isAlbumsOnly -> stringResource(R.string.vibra_artist_discography)
                    else -> stringResource(R.string.vibra_artist_discography)
                }
            }
        val subtitle =
            when {
                isAlbumsOnly -> pluralStringResource(R.plurals.n_album, allItems.size, allItems.size)
                allItems.isNotEmpty() -> "${allItems.size}"
                else -> null
            }

        val gridRevealSession = rememberVibraRevealSession("artist_items_grid_$resolvedTitle")

        VibraArtistGridSubScreenScaffold(
            title = resolvedTitle,
            subtitle = subtitle,
            artworkUrls = artworkUrls,
            gridState = lazyGridState,
            onBack = { navController.navigateUp() },
            onBackLongClick = { navController.backToMain() },
            isLoading = isLoading,
        ) {
            // Vibra: Noir empty state when remote artist grid returns empty.
            if (!isLoading && allItems.isEmpty()) {
                item(
                    key = "artist_items_grid_empty",
                    contentType = "empty_state",
                    span = { GridItemSpan(maxLineSpan) },
                ) {
                    VibraBrowseStateCard(
                        title = stringResource(R.string.no_results_found),
                        body = stringResource(R.string.browse_empty_description),
                        iconRes = R.drawable.ic_solar_vinyl,
                    )
                }
            } else {
                items(
                    items = allItems,
                    key = { item -> "artist_items_grid_${item.id}" },
                ) { item ->
                    val kind =
                        when (item) {
                            is ArtistItem -> MediaCardKind.Artist
                            is AlbumItem -> MediaCardKind.Album
                            is PlaylistItem -> MediaCardKind.Playlist
                            else -> MediaCardKind.Song
                        }
                    val itemSubtitle =
                        when (item) {
                            is AlbumItem -> item.year?.toString()
                            is PlaylistItem -> item.author?.name
                            is SongItem -> item.artists.joinToString { it.name }.takeIf { it.isNotBlank() }
                            else -> null
                        }
                    VibraAlbumCover(
                        title = item.title,
                        subtitle = itemSubtitle,
                        artworkUrl = item.thumbnail,
                        kind = kind,
                        cornerRadius = VibraDimens.GlassRadius,
                        onClick = { itemActions.open(item) },
                        onLongClick = { itemActions.showMenu(item) },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .vibraRevealOnEnter(
                                    itemKey = "artist_items_grid_${item.id}",
                                    session = gridRevealSession,
                                    drift = 12.dp,
                                    durationMs = 300,
                                ),
                    )
                }

                if (itemsPage?.continuation != null) {
                    item(key = "loading", span = { GridItemSpan(1) }) {
                        VibraArtistGridTileSkeleton(circular = isArtistsOnly)
                    }
                    item(key = "loading_2", span = { GridItemSpan(1) }) {
                        VibraArtistGridTileSkeleton(circular = isArtistsOnly)
                    }
                }
            }
        }
    }
}
