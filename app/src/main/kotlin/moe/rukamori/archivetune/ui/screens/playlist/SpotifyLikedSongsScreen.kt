/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 *
 * Vibra: Noir Moderno Spotify Liked Songs screen with blurred hero wash, symmetric collapsible
 * 3-slot TopBar (`VibraCollapsibleHeaderState`), and virtualized glass tracklist.
 */

@file:OptIn(ExperimentalMaterial3Api::class)

package moe.rukamori.archivetune.ui.screens.playlist

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.ui.components.VibraLikedSongsCoverUri
import app.vibra.ui.components.vibraGlassItems
import app.vibra.ui.detail.DetailTrackLeading
import app.vibra.ui.detail.MediaHeroBackdropMode
import app.vibra.ui.detail.UnifiedGlassTracklistThreshold
import app.vibra.ui.detail.VibraDetailTrackRow
import app.vibra.ui.detail.VibraDetailTrackRowContent
import app.vibra.ui.detail.VibraMediaDetailFooter
import app.vibra.ui.detail.VibraMediaDetailFormat
import app.vibra.ui.detail.VibraMediaDetailScaffold
import app.vibra.ui.detail.VibraMediaDetailSkeleton
import app.vibra.ui.detail.VibraTracklistGlassCard
import app.vibra.ui.detail.rememberDetailSummaryText
import com.google.common.collect.ImmutableList
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.spotify.SpotifyLikedSongUiModel
import moe.rukamori.archivetune.spotify.SpotifyLikedSongsEvent
import moe.rukamori.archivetune.spotify.SpotifyLikedSongsScreenState
import moe.rukamori.archivetune.spotify.SpotifyLikedSongsViewModel
import moe.rukamori.archivetune.ui.component.EmptyPlaceholder
import moe.rukamori.archivetune.ui.utils.backToMain

@Composable
fun SpotifyLikedSongsScreen(
    navController: NavController,
    @Suppress("UNUSED_PARAMETER") scrollBehavior: TopAppBarScrollBehavior,
    viewModel: SpotifyLikedSongsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val playerConnection = LocalPlayerConnection.current
    val likedSongsTitle = stringResource(R.string.liked)

    LaunchedEffect(viewModel, playerConnection) {
        viewModel.events.collect { event ->
            when (event) {
                is SpotifyLikedSongsEvent.PlaybackRequested -> {
                    playerConnection?.playQueue(event.queue)
                }
            }
        }
    }

    SpotifyLikedSongsContent(
        state = state,
        title = likedSongsTitle,
        onNavigateUp = { navController.navigateUp() },
        onNavigateHome = { navController.backToMain() },
        onRefresh = viewModel::reload,
        onPlayAll = viewModel::playAll,
        onPlaySong = viewModel::playSong,
    )
}

@Composable
private fun SpotifyLikedSongsContent(
    state: SpotifyLikedSongsScreenState,
    title: String,
    onNavigateUp: () -> Unit,
    onNavigateHome: () -> Unit,
    onRefresh: () -> Unit,
    onPlayAll: (Boolean) -> Unit,
    onPlaySong: (Int) -> Unit,
) {
    val songs: ImmutableList<SpotifyLikedSongUiModel> =
        (state as? SpotifyLikedSongsScreenState.Success)?.songs ?: ImmutableList.of()
    val lazyListState = rememberLazyListState()
    val isLoading = state is SpotifyLikedSongsScreenState.Loading
    val canPlay = songs.isNotEmpty()
    val totalDurationSec = remember(songs) { songs.sumOf { it.durationMs.toLong() } / 1000L }
    val footerSummary = rememberDetailSummaryText(songCount = songs.size, totalDurationSeconds = totalDurationSec)
    val subtitle =
        if (state is SpotifyLikedSongsScreenState.Success && songs.isNotEmpty()) {
            listOf(
                stringResource(R.string.vibra_profile_spotify_title),
                pluralStringResource(R.plurals.n_song, songs.size, songs.size),
            ).joinToString(" · ")
        } else {
            null
        }

    VibraMediaDetailScaffold(
        title = title,
        backdropMode = MediaHeroBackdropMode.PlaylistBlurred,
        artworkUrls = listOf(VibraLikedSongsCoverUri),
        listState = lazyListState,
        onBack = onNavigateUp,
        onBackLongClick = onNavigateHome,
        subtitle = subtitle,
        fallbackIcon = R.drawable.favorite,
        onPlay = if (canPlay) ({ onPlayAll(false) }) else null,
        onShuffle = if (canPlay) ({ onPlayAll(true) }) else null,
        isLoading = isLoading,
        showHero = true,
        isRefreshing = isLoading,
        onRefresh = onRefresh,
    ) {
        when (state) {
            SpotifyLikedSongsScreenState.Loading -> {
                item(key = "loading", contentType = "loading") {
                    VibraMediaDetailSkeleton(isAlbum = false, showHeroPlaceholder = false)
                }
            }

            SpotifyLikedSongsScreenState.Empty -> {
                item(key = "empty", contentType = "empty") {
                    EmptyPlaceholder(
                        icon = R.drawable.music_note,
                        text = stringResource(R.string.spotify_no_tracks),
                    )
                }
            }

            SpotifyLikedSongsScreenState.Error -> {
                item(key = "error", contentType = "error") {
                    EmptyPlaceholder(
                        icon = R.drawable.spotify_icon,
                        text = stringResource(R.string.error_unknown),
                    )
                }
            }

            is SpotifyLikedSongsScreenState.Success -> {
                if (songs.size <= UnifiedGlassTracklistThreshold) {
                    item(key = "spotify_liked_card") {
                        VibraTracklistGlassCard {
                            songs.forEachIndexed { index, song ->
                                VibraDetailTrackRowContent(
                                    title = song.title,
                                    subtitle = song.artistNames.joinToString(),
                                    leading = DetailTrackLeading.Thumbnail(song.thumbnailUrl),
                                    songId = song.id,
                                    durationText = VibraMediaDetailFormat.formatTrackDurationMs(song.durationMs.toLong()),
                                    isExplicit = song.isExplicit,
                                    isLiked = true,
                                    onClick = { onPlaySong(index) },
                                )
                            }
                        }
                    }
                } else {
                    vibraGlassItems(
                        items = songs,
                        key = { index, song -> "${song.id}_$index" },
                        contentType = { _, _ -> "spotify_liked_song" },
                    ) { index, song, position ->
                        VibraDetailTrackRow(
                            title = song.title,
                            subtitle = song.artistNames.joinToString(),
                            leading = DetailTrackLeading.Thumbnail(song.thumbnailUrl),
                            position = position,
                            songId = song.id,
                            durationText = VibraMediaDetailFormat.formatTrackDurationMs(song.durationMs.toLong()),
                            isExplicit = song.isExplicit,
                            isLiked = true,
                            onClick = { onPlaySong(index) },
                        )
                    }
                }

                if (footerSummary.isNotBlank()) {
                    item(key = "spotify_liked_footer") {
                        VibraMediaDetailFooter(text = footerSummary)
                    }
                }
            }
        }
    }
}
