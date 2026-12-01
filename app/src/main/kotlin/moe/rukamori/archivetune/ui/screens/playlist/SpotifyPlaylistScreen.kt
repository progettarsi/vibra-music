/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 *
 * Vibra: Noir Moderno Spotify Playlist screen with pre-blurred cover wash hero, cover-tinted
 * Noir backdrop, symmetric collapsible 3-slot TopBar (`VibraCollapsibleHeaderState`), and
 * virtualized glass tracklist.
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package moe.rukamori.archivetune.ui.screens.playlist

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.components.vibraGlassItems
import app.vibra.ui.detail.DetailOptionItem
import app.vibra.ui.detail.DetailTrackLeading
import app.vibra.ui.detail.MediaDetailTopBarMode
import app.vibra.ui.detail.MediaHeroBackdropMode
import app.vibra.ui.detail.UnifiedGlassTracklistThreshold
import app.vibra.ui.detail.VibraDetailOptionsDialog
import app.vibra.ui.detail.VibraDetailTrackRow
import app.vibra.ui.detail.VibraDetailTrackRowContent
import app.vibra.ui.detail.VibraMediaDetailFooter
import app.vibra.ui.detail.VibraMediaDetailFormat
import app.vibra.ui.detail.VibraMediaDetailScaffold
import app.vibra.ui.detail.VibraMediaDetailSkeleton
import app.vibra.ui.detail.VibraTracklistGlassCard
import app.vibra.ui.detail.rememberDetailSummaryText
import app.vibra.ui.shell.LocalPageFlight
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import com.google.common.collect.ImmutableList
import kotlin.math.abs
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.LocalDownloadUtil
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.extensions.togglePlayPause
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.spotify.SpotifyDownloadItem
import moe.rukamori.archivetune.spotify.SpotifyMapper
import moe.rukamori.archivetune.spotify.SpotifyPlaybackResolver
import moe.rukamori.archivetune.spotify.SpotifyPlaylistEvent
import moe.rukamori.archivetune.spotify.SpotifyPlaylistQueue
import moe.rukamori.archivetune.spotify.SpotifyPlaylistViewModel
import moe.rukamori.archivetune.spotify.models.SpotifyTrack
import moe.rukamori.archivetune.ui.component.EmptyPlaceholder
import moe.rukamori.archivetune.ui.utils.HeaderDownloadItem
import moe.rukamori.archivetune.ui.utils.HeaderDownloadState
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.ui.utils.headerDownloadState
import moe.rukamori.archivetune.ui.utils.resize
import moe.rukamori.archivetune.ui.utils.sendAddMissingDownloads
import moe.rukamori.archivetune.ui.utils.sendRemoveDownloads

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpotifyPlaylistScreen(
    navController: NavController,
    @Suppress("UNUSED_PARAMETER") scrollBehavior: TopAppBarScrollBehavior,
    viewModel: SpotifyPlaylistViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val downloadUtil = LocalDownloadUtil.current
    val downloads by downloadUtil.downloads.collectAsStateWithLifecycle()
    val playerConnection = LocalPlayerConnection.current
    val coroutineScope = rememberCoroutineScope()
    val isPlaying by playerConnection?.isPlaying?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf(false) }
    val mediaMetadata by playerConnection?.mediaMetadata?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf<MediaMetadata?>(null) }
    val playlist = state.playlist
    val tracks = state.tracks
    val lazyListState = rememberLazyListState()
    val snackbarHostState = remember { SnackbarHostState() }
    val downloadActionFailedMessage = stringResource(R.string.download_action_failed)
    val latestDownloads by rememberUpdatedState(downloads)

    val downloadState =
        remember(state.downloadItems, downloads) {
            headerDownloadState(
                songIds = state.downloadItems.map(SpotifyDownloadItem::id),
                downloads = downloads,
            )
        }

    fun handleDownloadAction(
        items: ImmutableList<SpotifyDownloadItem>,
        removeCompleted: Boolean = true,
    ) {
        val songIds = items.map(SpotifyDownloadItem::id)
        when (headerDownloadState(songIds, latestDownloads)) {
            HeaderDownloadState.Completed -> {
                if (removeCompleted) {
                    sendRemoveDownloads(context = navController.context, songIds = songIds)
                }
            }

            is HeaderDownloadState.Partial -> {
                sendRemoveDownloads(
                    context = navController.context,
                    songIds = songIds,
                    downloads = latestDownloads,
                )
            }

            HeaderDownloadState.None -> {
                sendAddMissingDownloads(
                    context = navController.context,
                    songs = items.map { item -> HeaderDownloadItem(id = item.id, title = item.title) },
                    downloads = latestDownloads,
                )
                navController.navigate("auto_playlist/downloaded?tab=progress")
            }
        }
    }

    var isSearching by rememberSaveable { mutableStateOf(false) }
    var showOptionsDialog by remember { mutableStateOf(false) }
    var resolvingTrackId by remember { mutableStateOf<String?>(null) }
    var query by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    val focusRequester = remember { FocusRequester() }

    val filteredTracks =
        remember(tracks, query.text) {
            if (query.text.isBlank()) {
                tracks
            } else {
                tracks.filter { track ->
                    track.name.contains(query.text, ignoreCase = true) ||
                        track.artists.any { artist -> artist.name.contains(query.text, ignoreCase = true) } ||
                        track.album?.name?.contains(query.text, ignoreCase = true) == true
                }
            }
        }

    val loadedDurationSec = remember(tracks) { tracks.sumOf { it.durationMs.toLong() } / 1000L }
    val thumbnailUrl = remember(playlist) { playlist?.let { SpotifyMapper.getPlaylistThumbnail(it)?.resize(544, 544) } }

    LaunchedEffect(isSearching) {
        if (isSearching) focusRequester.requestFocus()
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                SpotifyPlaylistEvent.DownloadResolutionFailed -> {
                    snackbarHostState.showSnackbar(downloadActionFailedMessage)
                }

                is SpotifyPlaylistEvent.DownloadsResolved -> {
                    handleDownloadAction(items = event.items, removeCompleted = false)
                }
            }
        }
    }

    if (isSearching) {
        BackHandler {
            isSearching = false
            query = TextFieldValue()
        }
    }

    fun playPlaylist(
        startIndex: Int = 0,
        shuffled: Boolean = false,
    ) {
        val currentPlaylist = playlist ?: return
        val queueTracks = if (shuffled) tracks.shuffled() else tracks
        if (queueTracks.isEmpty()) return
        val boundedStartIndex = startIndex.coerceIn(queueTracks.indices)
        val preloadTrack = queueTracks[boundedStartIndex]
        if (resolvingTrackId != null) return

        coroutineScope.launch {
            resolvingTrackId = preloadTrack.id
            try {
                val preloadItem = SpotifyPlaybackResolver.resolveToMetadata(preloadTrack)
                playerConnection?.playQueue(
                    SpotifyPlaylistQueue(
                        playlistId = currentPlaylist.id,
                        title = currentPlaylist.name,
                        initialTracks = queueTracks,
                        startIndex = boundedStartIndex,
                        preloadItem = preloadItem,
                    ),
                )
            } finally {
                resolvingTrackId = null
            }
        }
    }

    val openingPreview = LocalPageFlight.current?.openingMediaPreview()
    val title = playlist?.name ?: openingPreview?.title?.takeIf(String::isNotBlank) ?: stringResource(R.string.spotify_playlists)
    val trackCount = playlist?.tracks?.total ?: tracks.size
    val subtitle =
        playlist?.let { currentPlaylist ->
            listOfNotNull(
                currentPlaylist.owner?.displayName?.takeIf(String::isNotBlank),
                stringResource(R.string.vibra_detail_playlist),
                pluralStringResource(R.plurals.n_song, trackCount, trackCount),
            ).joinToString(" · ")
        }
    val footerSummary = rememberDetailSummaryText(songCount = trackCount, totalDurationSeconds = loadedDurationSec)

    if (showOptionsDialog) {
        val isCompleted = downloadState == HeaderDownloadState.Completed
        VibraDetailOptionsDialog(
            title = title,
            options =
                buildList {
                    if (tracks.isNotEmpty()) {
                        add(
                            DetailOptionItem(
                                label = stringResource(R.string.vibra_detail_search_in_list),
                                icon = VibraIcons.Search,
                                onClick = { isSearching = true },
                            ),
                        )
                        add(
                            DetailOptionItem(
                                label = stringResource(if (isCompleted) R.string.remove_download else R.string.download),
                                icon = if (isCompleted) VibraIcons.Offline else VibraIcons.Download,
                                onClick = {
                                    if (!state.isLoading && !state.isResolvingDownloads) {
                                        if (state.downloadItems.isEmpty()) {
                                            viewModel.resolveDownloads()
                                        } else {
                                            handleDownloadAction(state.downloadItems)
                                        }
                                    }
                                },
                            ),
                        )
                    }
                    add(
                        DetailOptionItem(
                            label = stringResource(R.string.spotify_reload_playlist),
                            icon = VibraIcons.Restart,
                            onClick = viewModel::reload,
                        ),
                    )
                },
            onDismiss = { showOptionsDialog = false },
        )
    }

    val topBarMode =
        if (isSearching) {
            MediaDetailTopBarMode.Search(
                query = query,
                onQueryChange = { query = it },
                onClose = {
                    isSearching = false
                    query = TextFieldValue()
                },
                focusRequester = focusRequester,
            )
        } else {
            MediaDetailTopBarMode.Normal
        }

    VibraMediaDetailScaffold(
        title = title,
        backdropMode = MediaHeroBackdropMode.PlaylistBlurred,
        artworkUrls = listOfNotNull(thumbnailUrl?.takeIf(String::isNotBlank) ?: openingPreview?.thumbnailUrl?.takeIf(String::isNotBlank)),
        listState = lazyListState,
        onBack = { navController.navigateUp() },
        onBackLongClick = { navController.backToMain() },
        subtitle = subtitle,
        fallbackIcon = R.drawable.queue_music,
        onPlay = if (tracks.isNotEmpty()) ({ playPlaylist() }) else null,
        onShuffle = if (tracks.isNotEmpty()) ({ playPlaylist(shuffled = true) }) else null,
        onMoreClick = { showOptionsDialog = true },
        topBarMode = topBarMode,
        isLoading = state.isLoading && tracks.isEmpty(),
        showHero = playlist != null || openingPreview != null,
        isRefreshing = state.isLoading,
        onRefresh = viewModel::reload,
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.windowInsetsPadding(LocalPlayerAwareWindowInsets.current.union(WindowInsets.ime)),
            )
        },
    ) {
        if (state.isLoading && tracks.isEmpty()) {
            item(key = "spotify_skeleton") {
                VibraMediaDetailSkeleton(isAlbum = false, showHeroPlaceholder = playlist == null && openingPreview == null)
            }
        }

        state.errorMessage?.let { error ->
            item(key = "error") {
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodyMedium,
                    color = VibraNoir.Danger,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            }
        }

        if (!state.isLoading && state.errorMessage == null && filteredTracks.isEmpty()) {
            item(key = "empty") {
                EmptyPlaceholder(
                    icon = R.drawable.music_note,
                    text =
                        stringResource(
                            if (query.text.isBlank()) R.string.spotify_no_tracks else R.string.ai_model_no_results,
                        ),
                )
            }
        }

        if (filteredTracks.isNotEmpty() && filteredTracks.size <= UnifiedGlassTracklistThreshold) {
            item(key = "spotify_playlist_card") {
                VibraTracklistGlassCard {
                    filteredTracks.forEachIndexed { index, track ->
                        val trackIsActive = remember(track, mediaMetadata) { track.isResolvedAs(mediaMetadata) }
                        val trackIsResolving = resolvingTrackId == track.id
                        val thumb = remember(track) { SpotifyMapper.getTrackThumbnail(track) }

                        VibraDetailTrackRowContent(
                            title = track.name,
                            subtitle = track.artists.joinToString { it.name },
                            leading = DetailTrackLeading.Thumbnail(thumb),
                            songId = track.id,
                            durationText = VibraMediaDetailFormat.formatTrackDurationMs(track.durationMs.toLong()),
                            isExplicit = track.explicit,
                            isActive = trackIsActive || trackIsResolving,
                            isPlaying = isPlaying && !trackIsResolving,
                            enabled = resolvingTrackId == null || trackIsActive,
                            trailingContent =
                                if (trackIsResolving) {
                                    { VibraLoadingIndicator(modifier = Modifier.size(20.dp), color = VibraNoir.Accent) }
                                } else {
                                    null
                                },
                            onClick = {
                                if (trackIsActive) {
                                    playerConnection?.player?.togglePlayPause()
                                } else {
                                    val startIndex =
                                        tracks.indexOfFirst { item -> item.id == track.id }.takeIf { it >= 0 } ?: index
                                    playPlaylist(startIndex = startIndex)
                                }
                            },
                        )
                    }
                }
            }
        } else {
            vibraGlassItems(
                items = filteredTracks,
                key = { index, track -> "spotify_track_${track.id}_$index" },
                contentType = { _, _ -> "spotify_track" },
            ) { index, track, position ->
                val trackIsActive = remember(track, mediaMetadata) { track.isResolvedAs(mediaMetadata) }
                val trackIsResolving = resolvingTrackId == track.id
                val thumb = remember(track) { SpotifyMapper.getTrackThumbnail(track) }

                VibraDetailTrackRow(
                    title = track.name,
                    subtitle = track.artists.joinToString { it.name },
                    leading = DetailTrackLeading.Thumbnail(thumb),
                    position = position,
                    songId = track.id,
                    durationText = VibraMediaDetailFormat.formatTrackDurationMs(track.durationMs.toLong()),
                    isExplicit = track.explicit,
                    isActive = trackIsActive || trackIsResolving,
                    isPlaying = isPlaying && !trackIsResolving,
                    enabled = resolvingTrackId == null || trackIsActive,
                    trailingContent =
                        if (trackIsResolving) {
                            { VibraLoadingIndicator(modifier = Modifier.size(20.dp), color = VibraNoir.Accent) }
                        } else {
                            null
                        },
                    onClick = {
                        if (trackIsActive) {
                            playerConnection?.player?.togglePlayPause()
                        } else {
                            val startIndex =
                                tracks.indexOfFirst { item -> item.id == track.id }.takeIf { it >= 0 } ?: index
                            playPlaylist(startIndex = startIndex)
                        }
                    },
                )
            }
        }

        if (!isSearching && tracks.isNotEmpty() && footerSummary.isNotBlank()) {
            item(key = "spotify_footer") {
                VibraMediaDetailFooter(text = footerSummary)
            }
        }
    }
}

private fun SpotifyTrack.isResolvedAs(mediaMetadata: MediaMetadata?): Boolean {
    if (mediaMetadata == null) return false

    mediaMetadata.spotifyTrackId?.let { spotifyTrackId ->
        return id.isNotBlank() && spotifyTrackId == id
    }

    val titleMatches = name.equals(mediaMetadata.title, ignoreCase = true)
    val durationMatches =
        durationMs <= 0 ||
            mediaMetadata.duration <= 0 ||
            abs(durationMs.toLong() - mediaMetadata.duration * 1000L) <= 1_000L
    val albumMatches =
        album?.let { spotifyAlbum ->
            val currentAlbum = mediaMetadata.album ?: return false
            spotifyAlbum.id.isNotBlank() && spotifyAlbum.id == currentAlbum.id ||
                spotifyAlbum.name.equals(currentAlbum.title, ignoreCase = true)
        } ?: true
    val artistMatches =
        artists.isEmpty() ||
            mediaMetadata.artists.isEmpty() ||
            artists.any { spotifyArtist ->
                mediaMetadata.artists.any { artist ->
                    spotifyArtist.name.equals(artist.name, ignoreCase = true)
                }
            }
    val thumbnailMatches =
        SpotifyMapper.getTrackThumbnail(this)?.let { thumbnail ->
            thumbnail == mediaMetadata.thumbnailUrl
        } ?: true

    return titleMatches && durationMatches && albumMatches && artistMatches && thumbnailMatches
}
