/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 *
 * Vibra: Noir Moderno Artist local albums sub-screen with morphing TopBar, portrait-tinted
 * blurred backdrop, and 2-column 22 dp rounded cover grid.
 */

package moe.rukamori.archivetune.ui.screens.artist

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.ui.browse.VibraBrowseStateCard
import app.vibra.ui.components.MediaCardKind
import app.vibra.ui.components.VibraAlbumCover
import app.vibra.ui.detail.VibraArtistGridSubScreenScaffold
import app.vibra.ui.motion.rememberVibraRevealSession
import app.vibra.ui.motion.vibraRevealOnEnter
import app.vibra.ui.navigation.rememberVibraItemActions
import app.vibra.ui.theme.VibraDimens
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.ui.utils.navigateToAlbum
import moe.rukamori.archivetune.viewmodels.ArtistAlbumsViewModel

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ArtistAlbumsScreen(
    navController: NavController,
    @Suppress("UNUSED_PARAMETER") scrollBehavior: TopAppBarScrollBehavior,
    viewModel: ArtistAlbumsViewModel = hiltViewModel(),
) {
    val itemActions = rememberVibraItemActions(navController)
    val artist by viewModel.artist.collectAsStateWithLifecycle()
    val albums by viewModel.albums.collectAsStateWithLifecycle()

    val lazyGridState = rememberLazyGridState()
    val snackbarHostState = remember { SnackbarHostState() }
    val revealSession = rememberVibraRevealSession(artist?.id ?: "artist_albums")

    val distinctAlbums = remember(albums) { albums.distinctBy { it.id } }
    val artworkUrls =
        remember(artist, distinctAlbums) {
            buildList {
                artist?.artist?.thumbnailUrl?.let(::add)
                distinctAlbums.take(4).mapNotNullTo(this) { it.album.thumbnailUrl }
            }.distinct().take(4)
        }

    val artistName = artist?.artist?.name.orEmpty()
    val albumCountText = pluralStringResource(R.plurals.n_album, distinctAlbums.size, distinctAlbums.size)
    val subtitle = if (artistName.isNotBlank()) "$artistName · $albumCountText" else albumCountText

    VibraArtistGridSubScreenScaffold(
        title = stringResource(R.string.vibra_artist_discography),
        subtitle = subtitle,
        artworkUrls = artworkUrls,
        gridState = lazyGridState,
        onBack = { navController.navigateUp() },
        onBackLongClick = { navController.backToMain() },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) {
        // Vibra: Noir empty state when the artist has no saved albums in library.
        if (distinctAlbums.isEmpty() && artist != null) {
            item(
                key = "artist_albums_empty",
                contentType = "empty_state",
                span = { GridItemSpan(maxLineSpan) },
            ) {
                VibraBrowseStateCard(
                    title = stringResource(R.string.vibra_profile_empty_albums_title),
                    body = stringResource(R.string.vibra_profile_empty_albums_body),
                    iconRes = R.drawable.ic_solar_vinyl,
                )
            }
        } else {
            items(
                items = distinctAlbums,
                key = { it.id },
            ) { album ->
                VibraAlbumCover(
                    title = album.album.title,
                    subtitle = album.album.year?.toString(),
                    artworkUrl = album.album.thumbnailUrl,
                    kind = MediaCardKind.Album,
                    cornerRadius = VibraDimens.GlassRadius,
                    onClick = { navController.navigateToAlbum(album.id) },
                    onLongClick = { itemActions.showMenu(album) },
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .vibraRevealOnEnter(
                                itemKey = album.id,
                                session = revealSession,
                                drift = 12.dp,
                                durationMs = 300,
                            ),
                )
            }
        }
    }
}
