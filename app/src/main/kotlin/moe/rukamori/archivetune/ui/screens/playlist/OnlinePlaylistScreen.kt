/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 *
 * Vibra: Noir Moderno Online Playlist screen with pre-blurred cover wash hero, cover-tinted
 * Noir backdrop, symmetric collapsible 3-slot TopBar (`VibraCollapsibleHeaderState`),
 * `[Play] [Shuffle] ... [Save/Saved]` action row, virtualized glass tracklist, and pagination.
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package moe.rukamori.archivetune.ui.screens.playlist

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastAny
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.ui.components.VibraDialogButton
import app.vibra.ui.components.VibraLikedSongsCoverUri
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.components.isLikedSongsArtworkUrl
import app.vibra.ui.components.isLikedSongsPlaylistId
import app.vibra.ui.components.vibraGlassItems
import app.vibra.ui.detail.DetailTrackLeading
import app.vibra.ui.detail.MediaDetailHeroAction
import app.vibra.ui.detail.MediaDetailTopBarMode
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
import app.vibra.ui.shell.LocalPageFlight
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.LocalSyncUtils
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.HideExplicitKey
import moe.rukamori.archivetune.extensions.metadata
import moe.rukamori.archivetune.extensions.toMediaItem
import moe.rukamori.archivetune.extensions.togglePlayPause
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import moe.rukamori.archivetune.models.toMediaMetadata
import moe.rukamori.archivetune.playback.queues.YouTubePlaylistShuffleQueue
import moe.rukamori.archivetune.playback.queues.YouTubeQueue
import moe.rukamori.archivetune.ui.component.DefaultDialog
import moe.rukamori.archivetune.ui.component.LocalMenuState
import moe.rukamori.archivetune.ui.component.MediaDetailStatePanel
import moe.rukamori.archivetune.ui.menu.SelectionMediaMetadataMenu
import moe.rukamori.archivetune.ui.menu.YouTubePlaylistMenu
import moe.rukamori.archivetune.ui.menu.YouTubeSongMenu
import moe.rukamori.archivetune.ui.utils.ItemWrapper
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.ui.utils.navigateToArtist
import moe.rukamori.archivetune.utils.rememberPreference
import moe.rukamori.archivetune.viewmodels.OnlinePlaylistViewModel

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun OnlinePlaylistScreen(
    navController: NavController,
    @Suppress("UNUSED_PARAMETER") scrollBehavior: TopAppBarScrollBehavior,
    viewModel: OnlinePlaylistViewModel = hiltViewModel(),
) {
    val menuState = LocalMenuState.current
    val libraryActions = LocalSyncUtils.current.libraryActions
    val playerConnection = LocalPlayerConnection.current ?: return
    val isPlaying by playerConnection.isPlaying.collectAsStateWithLifecycle()
    val mediaMetadata by playerConnection.mediaMetadata.collectAsStateWithLifecycle()

    val playlist by viewModel.playlist.collectAsStateWithLifecycle()
    val songs by viewModel.playlistSongs.collectAsStateWithLifecycle()
    val dbPlaylist by viewModel.dbPlaylist.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val isLoadingMore by viewModel.isLoadingMore.collectAsStateWithLifecycle()
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    var selection by remember { mutableStateOf(false) }
    val hideExplicit by rememberPreference(key = HideExplicitKey, defaultValue = false)

    val openingPreview = LocalPageFlight.current?.openingMediaPreview()
    val lazyListState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val retry = remember(viewModel) { viewModel::retry }

    var isSearching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }

    val filteredSongs =
        remember(songs, query) {
            if (query.text.isEmpty()) {
                songs.mapIndexed { index, song -> index to song }
            } else {
                songs
                    .mapIndexed { index, song -> index to song }
                    .filter { (_, song) ->
                        song.title.contains(query.text, ignoreCase = true) ||
                            song.artists.fastAny { it.name.contains(query.text, ignoreCase = true) }
                    }
            }
        }

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(isSearching) {
        if (isSearching) focusRequester.requestFocus()
    }

    if (isSearching) {
        BackHandler {
            isSearching = false
            query = TextFieldValue()
        }
    } else if (selection) {
        BackHandler { selection = false }
    }

    val wrappedSongs = remember(filteredSongs) { filteredSongs.map { item -> ItemWrapper(item) } }.toMutableStateList()

    LaunchedEffect(lazyListState) {
        snapshotFlow {
            lazyListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
        }.collect { lastVisibleIndex ->
            if (songs.size >= 5 && lastVisibleIndex != null && lastVisibleIndex >= songs.size - 5) {
                viewModel.loadMoreSongs()
            }
        }
    }

    val headerPlaylist = playlist.takeUnless { isLoading }
    val rawThumb = if (headerPlaylist != null) headerPlaylist.thumbnail else openingPreview?.thumbnailUrl
    val isLikedPlaylist = isLikedSongsPlaylistId(headerPlaylist?.id) || isLikedSongsArtworkUrl(rawThumb)
    val resolvedThumb =
        if (isLikedPlaylist) {
            VibraLikedSongsCoverUri
        } else {
            rawThumb
        }
    val artworkUrls =
        remember(resolvedThumb, songs) {
            buildList {
                resolvedThumb?.takeIf { it.isNotBlank() }?.let(::add)
                if (isEmpty()) songs.take(4).forEach { add(it.thumbnail) }
            }.distinct().take(4)
        }

    val title =
        if (isLikedPlaylist) {
            stringResource(R.string.liked)
        } else {
            headerPlaylist?.title ?: openingPreview?.title.orEmpty()
        }
    val playlistWord = stringResource(R.string.vibra_detail_playlist)
    val annotatedSubtitle =
        headerPlaylist?.let { loaded ->
            remember(loaded.author, loaded.songCountText, playlistWord) {
                buildAnnotatedString {
                    val author = loaded.author
                    if (author != null && author.name.isNotBlank()) {
                        if (author.id != null) {
                            withLink(
                                LinkAnnotation.Clickable(
                                    tag = author.id!!,
                                    styles = TextLinkStyles(style = SpanStyle(textDecoration = TextDecoration.None)),
                                ) {
                                    navController.navigateToArtist(author.id)
                                },
                            ) {
                                append(author.name)
                            }
                        } else {
                            append(author.name)
                        }
                        append(" · ")
                    }
                    val tail = listOfNotNull(playlistWord, loaded.songCountText?.takeIf { it.isNotBlank() })
                    append(tail.joinToString(" · "))
                }
            }
        }

    val isBookmarked = dbPlaylist?.playlist?.bookmarkedAt != null
    val saveLabel = stringResource(if (isBookmarked) R.string.vibra_detail_saved else R.string.save)
    val trailingAction =
        headerPlaylist?.takeUnless { it.id == "LM" }?.let { loaded ->
            MediaDetailHeroAction(
                label = saveLabel,
                icon = if (isBookmarked) VibraIcons.HeartFilled else VibraIcons.Heart,
                onClick = {
                    if (isBookmarked) {
                        menuState.showDialog {
                            DefaultDialog(
                                onDismiss = menuState::dismissDialog,
                                title = { Text(text = stringResource(R.string.remove_from_library)) },
                                buttons = {
                                    VibraDialogButton(
                                        onClick = menuState::dismissDialog,
                                        shapes = ButtonDefaults.shapes(),
                                    ) {
                                        Text(text = stringResource(android.R.string.cancel))
                                    }
                                    VibraDialogButton(
                                        primary = true,
                                        destructive = true,
                                        onClick = {
                                            menuState.dismissDialog()
                                            libraryActions.togglePlaylist(loaded, songs)
                                        },
                                        shapes = ButtonDefaults.shapes(),
                                    ) {
                                        Text(text = stringResource(R.string.remove_from_library))
                                    }
                                },
                            ) {
                                Text(
                                    text = stringResource(R.string.remove_from_library_confirm, loaded.title),
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                            }
                        }
                    } else {
                        libraryActions.togglePlaylist(loaded, songs)
                    }
                },
            )
        }

    val totalDurationSec = remember(songs) { songs.sumOf { (it.duration ?: 0).toLong() } }
    val footerSummary = rememberDetailSummaryText(songCount = songs.size, totalDurationSeconds = totalDurationSec)
    val fallbackPlaySong = songs.firstOrNull()

    val selectedCount = wrappedSongs.count { it.isSelected }
    val topBarMode =
        when {
            isSearching ->
                MediaDetailTopBarMode.Search(
                    query = query,
                    onQueryChange = { query = it },
                    onClose = {
                        isSearching = false
                        query = TextFieldValue()
                    },
                    focusRequester = focusRequester,
                )

            selection ->
                MediaDetailTopBarMode.Selection(
                    selectedCount = selectedCount,
                    allSelected = wrappedSongs.isNotEmpty() && selectedCount == wrappedSongs.size,
                    onClose = {
                        selection = false
                        wrappedSongs.forEach { it.isSelected = false }
                    },
                    onToggleSelectAll = {
                        val selectAll = selectedCount != wrappedSongs.size
                        wrappedSongs.forEach { it.isSelected = selectAll }
                    },
                    onMenuClick = {
                        menuState.show {
                            SelectionMediaMetadataMenu(
                                songSelection =
                                    wrappedSongs
                                        .filter { it.isSelected }
                                        .map { it.item.second.toMediaItem().metadata!! },
                                onDismiss = menuState::dismiss,
                                clearAction = { selection = false },
                                currentItems = emptyList(),
                            )
                        }
                    },
                )

            else -> MediaDetailTopBarMode.Normal
        }

    VibraMediaDetailScaffold(
        title = title,
        backdropMode = MediaHeroBackdropMode.PlaylistBlurred,
        artworkUrls = artworkUrls,
        listState = lazyListState,
        onBack = { navController.navigateUp() },
        onBackLongClick = { navController.backToMain() },
        annotatedSubtitle = annotatedSubtitle,
        fallbackIcon = R.drawable.queue_music,
        onPlay =
            headerPlaylist?.playEndpoint?.let { playEndpoint ->
                { playerConnection.playQueue(YouTubeQueue.playlist(playEndpoint)) }
            } ?: headerPlaylist?.let { loaded ->
                fallbackPlaySong?.let { firstSong ->
                    {
                        playerConnection.playQueue(
                            YouTubeQueue.playlist(
                                endpoint = firstSong.toPlaylistPlaybackEndpoint(playlistId = loaded.id, playlistPlayParams = null),
                                preloadItem = firstSong.toMediaMetadata(),
                            ),
                        )
                    }
                }
            },
        onShuffle =
            headerPlaylist?.shuffleEndpoint?.let { shuffleEndpoint ->
                {
                    playerConnection.playQueue(
                        YouTubePlaylistShuffleQueue.create(
                            playlistId = headerPlaylist.id,
                            endpoint = shuffleEndpoint,
                            initialTitle = headerPlaylist.title,
                            initialSongs = songs,
                            initialContinuation = viewModel.continuation,
                        ),
                    )
                }
            },
        trailingHeroAction = trailingAction,
        onMoreClick =
            headerPlaylist?.let { loaded ->
                {
                    menuState.show {
                        YouTubePlaylistMenu(
                            playlist = loaded,
                            songs = songs,
                            continuation = viewModel.continuation,
                            coroutineScope = coroutineScope,
                            onDismiss = menuState::dismiss,
                            selectAction = { selection = true },
                            canSelect = songs.isNotEmpty(),
                            snackbarHostState = snackbarHostState,
                            onSearch = if (songs.isNotEmpty()) ({ isSearching = true }) else null,
                        )
                    }
                }
            },
        topBarMode = topBarMode,
        isLoading = isLoading,
        showHero = headerPlaylist != null || (isLoading && openingPreview != null),
        isRefreshing = isRefreshing,
        onRefresh = viewModel::refresh,
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.windowInsetsPadding(LocalPlayerAwareWindowInsets.current.union(WindowInsets.ime)),
            )
        },
    ) {
        if (isLoading) {
            item(key = "online_playlist_skeleton") {
                VibraMediaDetailSkeleton(
                    isAlbum = false,
                    showHeroPlaceholder = openingPreview == null || isSearching,
                )
            }
        } else if (playlist != null) {
            val loaded = playlist!!
            if (songs.isEmpty() && error == null) {
                item(key = "empty") {
                    MediaDetailStatePanel(
                        title = stringResource(R.string.empty_playlist),
                        description = stringResource(R.string.empty_playlist_desc),
                        iconRes = R.drawable.playlist_online,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 32.dp),
                    )
                }
            } else {
                if (wrappedSongs.size <= UnifiedGlassTracklistThreshold) {
                    item(key = "online_playlist_card") {
                        VibraTracklistGlassCard {
                            wrappedSongs.forEach { songWrapper ->
                                val songItem = songWrapper.item.second
                                VibraDetailTrackRowContent(
                                    title = songItem.title,
                                    subtitle = songItem.artists.joinToString { it.name },
                                    leading = DetailTrackLeading.Thumbnail(songItem.thumbnail),
                                    songId = songItem.id,
                                    durationText = VibraMediaDetailFormat.formatTrackDuration(songItem.duration),
                                    isExplicit = songItem.explicit,
                                    isActive = mediaMetadata?.id == songItem.id,
                                    isPlaying = isPlaying,
                                    isSelectionMode = selection,
                                    isSelected = songWrapper.isSelected && selection,
                                    enabled = !hideExplicit || !songItem.explicit,
                                    onClick = {
                                        if (!selection) {
                                            if (songItem.id == mediaMetadata?.id) {
                                                playerConnection.player.togglePlayPause()
                                            } else {
                                                playerConnection.playQueue(
                                                    YouTubeQueue.playlist(
                                                        endpoint =
                                                            songItem.toPlaylistPlaybackEndpoint(
                                                                playlistId = loaded.id,
                                                                playlistPlayParams = loaded.playEndpoint?.params,
                                                            ),
                                                        preloadItem = songItem.toMediaMetadata(),
                                                    ),
                                                )
                                            }
                                        } else {
                                            songWrapper.isSelected = !songWrapper.isSelected
                                        }
                                    },
                                    onLongClick = {
                                        if (selection) {
                                            songWrapper.isSelected = !songWrapper.isSelected
                                        } else {
                                            menuState.show {
                                                YouTubeSongMenu(
                                                    song = songItem,
                                                    navController = navController,
                                                    onDismiss = menuState::dismiss,
                                                )
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                } else {
                    vibraGlassItems(
                        items = wrappedSongs,
                        key = { _, song -> song.item.second.setVideoId ?: "${song.item.second.id}-${song.item.first}" },
                        contentType = { _, _ -> "online_playlist_song" },
                    ) { _, songWrapper, position ->
                        val songItem = songWrapper.item.second
                        VibraDetailTrackRow(
                            title = songItem.title,
                            subtitle = songItem.artists.joinToString { it.name },
                            leading = DetailTrackLeading.Thumbnail(songItem.thumbnail),
                            position = position,
                            songId = songItem.id,
                            durationText = VibraMediaDetailFormat.formatTrackDuration(songItem.duration),
                            isExplicit = songItem.explicit,
                            isActive = mediaMetadata?.id == songItem.id,
                            isPlaying = isPlaying,
                            isSelectionMode = selection,
                            isSelected = songWrapper.isSelected && selection,
                            enabled = !hideExplicit || !songItem.explicit,
                            onClick = {
                                if (!selection) {
                                    if (songItem.id == mediaMetadata?.id) {
                                        playerConnection.player.togglePlayPause()
                                    } else {
                                        playerConnection.playQueue(
                                            YouTubeQueue.playlist(
                                                endpoint =
                                                    songItem.toPlaylistPlaybackEndpoint(
                                                        playlistId = loaded.id,
                                                        playlistPlayParams = loaded.playEndpoint?.params,
                                                    ),
                                                preloadItem = songItem.toMediaMetadata(),
                                            ),
                                        )
                                    }
                                } else {
                                    songWrapper.isSelected = !songWrapper.isSelected
                                }
                            },
                            onLongClick = {
                                if (selection) {
                                    songWrapper.isSelected = !songWrapper.isSelected
                                } else {
                                    menuState.show {
                                        YouTubeSongMenu(
                                            song = songItem,
                                            navController = navController,
                                            onDismiss = menuState::dismiss,
                                        )
                                    }
                                }
                            },
                        )
                    }
                }

                if (viewModel.continuation != null && songs.isNotEmpty() && isLoadingMore) {
                    item(key = "loading_more") {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            VibraLoadingIndicator(modifier = Modifier.size(22.dp), color = VibraNoir.Accent)
                        }
                    }
                } else if (!isSearching && footerSummary.isNotBlank()) {
                    item(key = "online_playlist_footer") {
                        VibraMediaDetailFooter(text = footerSummary)
                    }
                }
            }
        } else {
            val isPrivatePlaylist = error?.contains("PLAYLIST_PRIVATE") == true
            item(key = "error") {
                MediaDetailStatePanel(
                    title =
                        stringResource(
                            when {
                                isPrivatePlaylist -> R.string.playlist_private_title
                                error != null -> R.string.error_unknown
                                else -> R.string.playlist_not_found
                            },
                        ),
                    description =
                        if (isPrivatePlaylist) {
                            stringResource(R.string.playlist_private_desc)
                        } else {
                            error ?: stringResource(R.string.playlist_not_found_desc)
                        },
                    iconRes = if (isPrivatePlaylist) null else R.drawable.error,
                    imageRes = if (isPrivatePlaylist) R.drawable.anime_blank else null,
                    actionLabel = if (error != null && !isPrivatePlaylist) stringResource(R.string.retry) else null,
                    onAction = if (error != null && !isPrivatePlaylist) retry else null,
                    modifier = Modifier.fillParentMaxHeight(0.72f),
                )
            }
        }
    }
}

private fun SongItem.toPlaylistPlaybackEndpoint(
    playlistId: String,
    playlistPlayParams: String?,
): WatchEndpoint {
    val baseEndpoint = endpoint ?: WatchEndpoint(videoId = id)
    return baseEndpoint.copy(
        videoId = baseEndpoint.videoId ?: id,
        playlistId = baseEndpoint.playlistId ?: playlistId,
        playlistSetVideoId = baseEndpoint.playlistSetVideoId ?: setVideoId,
        params = baseEndpoint.params ?: playlistPlayParams,
    )
}
