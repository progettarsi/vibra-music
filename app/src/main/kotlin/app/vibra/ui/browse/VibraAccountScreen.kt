/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.browse

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.ui.components.MediaCardKind
import app.vibra.ui.components.VibraAlbumCover
import app.vibra.ui.motion.rememberVibraRevealSession
import app.vibra.ui.motion.vibraRevealOnEnter
import app.vibra.ui.theme.VibraDimens
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.ui.component.LocalMenuState
import moe.rukamori.archivetune.ui.menu.YouTubeAlbumMenu
import moe.rukamori.archivetune.ui.menu.YouTubeArtistMenu
import moe.rukamori.archivetune.ui.menu.YouTubePlaylistMenu
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.ui.utils.navigateToAlbum
import moe.rukamori.archivetune.ui.utils.navigateToArtist
import moe.rukamori.archivetune.viewmodels.AccountContentType
import moe.rukamori.archivetune.viewmodels.AccountViewModel

@Composable
fun VibraAccountScreen(
    navController: NavController,
    modifier: Modifier = Modifier,
    viewModel: AccountViewModel = hiltViewModel(),
) {
    val menuState = LocalMenuState.current
    val coroutineScope = rememberCoroutineScope()
    val gridState = rememberLazyGridState()

    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val albums by viewModel.albums.collectAsStateWithLifecycle()
    val artists by viewModel.artists.collectAsStateWithLifecycle()
    val selectedContentType by viewModel.selectedContentType.collectAsStateWithLifecycle()

    val distinctPlaylists = remember(playlists) { playlists?.distinctBy { it.id } }
    val distinctAlbums = remember(albums) { albums?.distinctBy { it.id } }
    val distinctArtists = remember(artists) { artists?.distinctBy { it.id } }

    val artworkUrls =
        remember(selectedContentType, distinctPlaylists, distinctAlbums, distinctArtists) {
            when (selectedContentType) {
                AccountContentType.PLAYLISTS -> distinctPlaylists.orEmpty().take(4).mapNotNull { it.thumbnail }
                AccountContentType.ALBUMS -> distinctAlbums.orEmpty().take(4).mapNotNull { it.thumbnail }
                AccountContentType.ARTISTS -> distinctArtists.orEmpty().take(4).mapNotNull { it.thumbnail }
            }
        }

    val playlistsLabel = stringResource(R.string.filter_playlists)
    val albumsLabel = stringResource(R.string.filter_albums)
    val artistsLabel = stringResource(R.string.filter_artists)
    val chips =
        remember(playlistsLabel, albumsLabel, artistsLabel) {
            listOf(
                BrowseFilterChip(AccountContentType.PLAYLISTS, playlistsLabel),
                BrowseFilterChip(AccountContentType.ALBUMS, albumsLabel),
                BrowseFilterChip(AccountContentType.ARTISTS, artistsLabel),
            )
        }

    val revealSession = rememberVibraRevealSession("account_${selectedContentType.name}")
    val isLoading =
        when (selectedContentType) {
            AccountContentType.PLAYLISTS -> distinctPlaylists == null
            AccountContentType.ALBUMS -> distinctAlbums == null
            AccountContentType.ARTISTS -> distinctArtists == null
        }

    VibraBrowseGridScaffold(
        title = stringResource(R.string.account),
        artworkUrls = artworkUrls,
        gridState = gridState,
        onBack = navController::navigateUp,
        onBackLongClick = navController::backToMain,
        isLoading = isLoading,
        modifier = modifier,
    ) {
        item(
            key = "account_filter_chips",
            contentType = "filter_chips",
            span = { GridItemSpan(maxLineSpan) },
        ) {
            VibraBrowseChipRow(
                chips = chips,
                selected = selectedContentType,
                onSelect = viewModel::setSelectedContentType,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }

        when (selectedContentType) {
            AccountContentType.PLAYLISTS -> {
                val items = distinctPlaylists
                when {
                    items == null -> {
                        items(
                            count = 8,
                            key = { "account_playlists_skeleton_$it" },
                            contentType = { "grid_skeleton" },
                        ) {
                            VibraBrowseGridTileSkeleton()
                        }
                    }

                    items.isEmpty() -> {
                        item(
                            key = "account_playlists_empty",
                            contentType = "empty_state",
                            span = { GridItemSpan(maxLineSpan) },
                        ) {
                            VibraBrowseStateCard(
                                title = stringResource(R.string.vibra_profile_empty_playlists_title),
                                body = stringResource(R.string.vibra_profile_empty_playlists_body),
                                iconRes = R.drawable.ic_solar_playlist,
                            )
                        }
                    }

                    else -> {
                        items(
                            items = items,
                            key = { "playlist_${it.id}" },
                            contentType = { "account_playlist" },
                        ) { item ->
                            VibraAlbumCover(
                                title = item.title,
                                subtitle = item.author?.name,
                                artworkUrl = item.thumbnail,
                                kind = MediaCardKind.Playlist,
                                cornerRadius = VibraDimens.GlassRadius,
                                onClick = { navController.navigate("online_playlist/${item.id}") },
                                onLongClick = {
                                    menuState.show {
                                        YouTubePlaylistMenu(
                                            playlist = item,
                                            coroutineScope = coroutineScope,
                                            onDismiss = menuState::dismiss,
                                        )
                                    }
                                },
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .vibraRevealOnEnter(
                                            itemKey = "playlist_${item.id}",
                                            session = revealSession,
                                            drift = 12.dp,
                                            durationMs = 280,
                                        ),
                            )
                        }
                    }
                }
            }

            AccountContentType.ALBUMS -> {
                val items = distinctAlbums
                when {
                    items == null -> {
                        items(
                            count = 8,
                            key = { "account_albums_skeleton_$it" },
                            contentType = { "grid_skeleton" },
                        ) {
                            VibraBrowseGridTileSkeleton()
                        }
                    }

                    items.isEmpty() -> {
                        item(
                            key = "account_albums_empty",
                            contentType = "empty_state",
                            span = { GridItemSpan(maxLineSpan) },
                        ) {
                            VibraBrowseStateCard(
                                title = stringResource(R.string.vibra_profile_empty_albums_title),
                                body = stringResource(R.string.vibra_profile_empty_albums_body),
                                iconRes = R.drawable.ic_solar_vinyl,
                            )
                        }
                    }

                    else -> {
                        items(
                            items = items,
                            key = { "album_${it.id}" },
                            contentType = { "account_album" },
                        ) { item ->
                            VibraAlbumCover(
                                title = item.title,
                                subtitle = ytItemSubtitle(item),
                                artworkUrl = item.thumbnail,
                                kind = MediaCardKind.Album,
                                cornerRadius = VibraDimens.GlassRadius,
                                onClick = { navController.navigateToAlbum(item.id) },
                                onLongClick = {
                                    menuState.show {
                                        YouTubeAlbumMenu(
                                            albumItem = item,
                                            navController = navController,
                                            onDismiss = menuState::dismiss,
                                        )
                                    }
                                },
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .vibraRevealOnEnter(
                                            itemKey = "album_${item.id}",
                                            session = revealSession,
                                            drift = 12.dp,
                                            durationMs = 280,
                                        ),
                            )
                        }
                    }
                }
            }

            AccountContentType.ARTISTS -> {
                val items = distinctArtists
                when {
                    items == null -> {
                        items(
                            count = 8,
                            key = { "account_artists_skeleton_$it" },
                            contentType = { "grid_skeleton_artist" },
                        ) {
                            VibraBrowseGridTileSkeleton(circular = true)
                        }
                    }

                    items.isEmpty() -> {
                        item(
                            key = "account_artists_empty",
                            contentType = "empty_state",
                            span = { GridItemSpan(maxLineSpan) },
                        ) {
                            VibraBrowseStateCard(
                                title = stringResource(R.string.vibra_profile_empty_artists_title),
                                body = stringResource(R.string.vibra_profile_empty_artists_body),
                                iconRes = R.drawable.ic_solar_user,
                            )
                        }
                    }

                    else -> {
                        items(
                            items = items,
                            key = { "artist_${it.id}" },
                            contentType = { "account_artist" },
                        ) { item ->
                            VibraAlbumCover(
                                title = item.title,
                                subtitle = null,
                                artworkUrl = item.thumbnail,
                                kind = MediaCardKind.Artist,
                                cornerRadius = VibraDimens.GlassRadius,
                                onClick = { navController.navigateToArtist(item.id) },
                                onLongClick = {
                                    menuState.show {
                                        YouTubeArtistMenu(
                                            artist = item,
                                            onDismiss = menuState::dismiss,
                                        )
                                    }
                                },
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .vibraRevealOnEnter(
                                            itemKey = "artist_${item.id}",
                                            session = revealSession,
                                            drift = 12.dp,
                                            durationMs = 280,
                                        ),
                            )
                        }
                    }
                }
            }
        }
    }
}
