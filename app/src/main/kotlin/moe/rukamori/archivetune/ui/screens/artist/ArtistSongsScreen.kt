/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 *
 * Vibra: Noir Moderno Artist local songs sub-screen with morphing TopBar, glass Play/Shuffle
 * & Sort pill controls, and virtualized grouped frosted glass track rows.
 */

package moe.rukamori.archivetune.ui.screens.artist

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.playback.lazyMediaItems
import app.vibra.playback.metadataOf
import app.vibra.ui.browse.VibraBrowseStateCard
import app.vibra.ui.components.VibraGlassIconButton
import app.vibra.ui.components.VibraGlassPillButton
import app.vibra.ui.components.VibraGlassRole
import app.vibra.ui.components.vibraGlassItems
import app.vibra.ui.detail.DetailTrackLeading
import app.vibra.ui.detail.VibraArtistListSubScreenScaffold
import app.vibra.ui.detail.VibraDetailTrackRow
import app.vibra.ui.detail.VibraMediaDetailFormat
import app.vibra.ui.navigation.rememberVibraItemActions
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.ArtistSongSortDescendingKey
import moe.rukamori.archivetune.constants.ArtistSongSortType
import moe.rukamori.archivetune.constants.ArtistSongSortTypeKey
import moe.rukamori.archivetune.constants.HideExplicitKey
import moe.rukamori.archivetune.extensions.togglePlayPause
import moe.rukamori.archivetune.playback.queues.ListQueue
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.utils.rememberEnumPreference
import moe.rukamori.archivetune.utils.rememberPreference
import moe.rukamori.archivetune.viewmodels.ArtistSongsViewModel

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ArtistSongsScreen(
    navController: NavController,
    @Suppress("UNUSED_PARAMETER") scrollBehavior: TopAppBarScrollBehavior,
    viewModel: ArtistSongsViewModel = hiltViewModel(),
) {
    val allSongsTitle = stringResource(R.string.queue_all_songs)
    val playerConnection = LocalPlayerConnection.current ?: return
    val isPlaying by playerConnection.isPlaying.collectAsStateWithLifecycle()
    val mediaMetadata by playerConnection.mediaMetadata.collectAsStateWithLifecycle()
    val itemActions = rememberVibraItemActions(navController)

    val (sortType, onSortTypeChange) =
        rememberEnumPreference(
            ArtistSongSortTypeKey,
            ArtistSongSortType.CREATE_DATE,
        )
    val (sortDescending, onSortDescendingChange) =
        rememberPreference(
            ArtistSongSortDescendingKey,
            true,
        )
    val hideExplicit by rememberPreference(key = HideExplicitKey, defaultValue = false)
    val artist by viewModel.artist.collectAsStateWithLifecycle()
    val rawSongs by viewModel.songs.collectAsStateWithLifecycle()
    val songs =
        remember(rawSongs, hideExplicit) {
            if (hideExplicit) rawSongs.filter { !it.song.explicit } else rawSongs
        }
    val lazyListState = rememberLazyListState()

    val artistName = artist?.artist?.name.orEmpty()
    val artworkUrls =
        remember(songs) {
            songs
                .mapNotNull { it.song.thumbnailUrl }
                .filter { it.isNotBlank() }
                .distinct()
        }
    val sortLabel =
        stringResource(
            when (sortType) {
                ArtistSongSortType.CREATE_DATE -> R.string.sort_by_create_date
                ArtistSongSortType.NAME -> R.string.sort_by_name
                ArtistSongSortType.PLAY_TIME -> R.string.sort_by_play_time
            },
        )
    val nextSortType =
        when (sortType) {
            ArtistSongSortType.CREATE_DATE -> ArtistSongSortType.NAME
            ArtistSongSortType.NAME -> ArtistSongSortType.PLAY_TIME
            ArtistSongSortType.PLAY_TIME -> ArtistSongSortType.CREATE_DATE
        }

    VibraArtistListSubScreenScaffold(
        title = artistName.ifBlank { stringResource(R.string.songs) },
        subtitle = pluralStringResource(R.plurals.n_song, songs.size, songs.size),
        artworkUrls = artworkUrls,
        listState = lazyListState,
        onBack = { navController.navigateUp() },
        onBackLongClick = { navController.backToMain() },
        useScatteredBackdrop = true,
        onPlay =
            songs.takeIf { it.isNotEmpty() }?.let { list ->
                {
                    playerConnection.playQueue(
                        ListQueue(
                            title = artistName.ifBlank { allSongsTitle },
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
                            title = artistName.ifBlank { allSongsTitle },
                            items = list.shuffled().lazyMediaItems { metadataOf(it) },
                        ),
                    )
                }
            },
        trailingHeroAction = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Vibra: align Sort hero controls with Content glass role & Noir empty state.
                VibraGlassPillButton(
                    text = sortLabel,
                    icon = null,
                    height = 44.dp,
                    useRealBlur = true,
                    role = VibraGlassRole.Content,
                    onClick = { onSortTypeChange(nextSortType) },
                )
                VibraGlassIconButton(
                    icon = if (sortDescending) R.drawable.ic_solar_arrow_down else R.drawable.ic_solar_arrow_up,
                    contentDescription = stringResource(R.string.vibra_detail_sort),
                    size = 44.dp,
                    iconSize = 16.dp,
                    useRealBlur = true,
                    role = VibraGlassRole.Content,
                    onClick = { onSortDescendingChange(!sortDescending) },
                )
            }
        },
    ) {
        if (songs.isEmpty() && artist != null) {
            item(key = "artist_songs_empty", contentType = "empty_state") {
                VibraBrowseStateCard(
                    title = stringResource(R.string.vibra_profile_empty_songs_title),
                    body = stringResource(R.string.vibra_profile_empty_songs_body),
                    iconRes = R.drawable.ic_solar_music_note,
                )
            }
        } else {
            vibraGlassItems(
                items = songs,
                key = { _, song -> song.id },
            ) { index, song, position ->
                VibraDetailTrackRow(
                    title = song.song.title,
                    subtitle = song.artists.joinToString { it.name }.ifBlank { artistName },
                    leading = DetailTrackLeading.Thumbnail(song.song.thumbnailUrl),
                    position = position,
                    songId = song.id,
                    durationText = VibraMediaDetailFormat.formatTrackDuration(song.song.duration),
                    isExplicit = song.song.explicit,
                    isActive = song.id == mediaMetadata?.id,
                    isPlaying = isPlaying,
                    onClick = {
                        if (song.id == mediaMetadata?.id) {
                            playerConnection.player.togglePlayPause()
                        } else {
                            playerConnection.playQueue(
                                ListQueue(
                                    title = artistName.ifBlank { allSongsTitle },
                                    items = songs.lazyMediaItems { metadataOf(it) },
                                    startIndex = index,
                                ),
                            )
                        }
                    },
                    onLongClick = { itemActions.showMenu(song) },
                )
            }
        }
    }
}
