/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 *
 * Vibra: Noir Moderno Auto Playlist screen (Liked Songs) with blurred hero wash, symmetric
 * collapsible 3-slot TopBar (`VibraCollapsibleHeaderState`), and virtualized glass tracklist.
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package moe.rukamori.archivetune.ui.screens.playlist

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastSumBy
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.exoplayer.offline.Download
import androidx.navigation.NavController
import app.vibra.playback.lazyMediaItems
import app.vibra.playback.metadataOf
import app.vibra.ui.components.VibraDialogButton
import app.vibra.ui.components.VibraLikedSongsCoverUri
import app.vibra.ui.components.vibraGlassItems
import app.vibra.ui.detail.DetailOptionItem
import app.vibra.ui.detail.DetailTrackLeading
import app.vibra.ui.detail.MediaDetailTopBarMode
import app.vibra.ui.detail.MediaHeroBackdropMode
import app.vibra.ui.detail.UnifiedGlassTracklistThreshold
import app.vibra.ui.detail.VibraDetailOptionsDialog
import app.vibra.ui.detail.VibraDetailSortDialog
import app.vibra.ui.detail.VibraDetailTrackRow
import app.vibra.ui.detail.VibraDetailTrackRowContent
import app.vibra.ui.detail.VibraMediaDetailFooter
import app.vibra.ui.detail.VibraMediaDetailFormat
import app.vibra.ui.detail.VibraMediaDetailScaffold
import app.vibra.ui.detail.VibraMediaDetailSkeleton
import app.vibra.ui.detail.VibraTracklistGlassCard
import app.vibra.ui.detail.rememberDetailSummaryText
import app.vibra.ui.theme.VibraIcons
import moe.rukamori.archivetune.LocalDownloadUtil
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.AutoPlaylistSongSortDescendingKey
import moe.rukamori.archivetune.constants.AutoPlaylistSongSortType
import moe.rukamori.archivetune.constants.AutoPlaylistSongSortTypeKey
import moe.rukamori.archivetune.constants.YtmSyncKey
import moe.rukamori.archivetune.extensions.togglePlayPause
import moe.rukamori.archivetune.playback.queues.ListQueue
import moe.rukamori.archivetune.ui.component.DefaultDialog
import moe.rukamori.archivetune.ui.component.EmptyPlaceholder
import moe.rukamori.archivetune.ui.component.LocalMenuState
import moe.rukamori.archivetune.ui.menu.SelectionSongMenu
import moe.rukamori.archivetune.ui.menu.SongMenu
import moe.rukamori.archivetune.ui.screens.downloads.DownloadLibraryScreen
import moe.rukamori.archivetune.ui.utils.HeaderDownloadItem
import moe.rukamori.archivetune.ui.utils.HeaderDownloadState
import moe.rukamori.archivetune.ui.utils.ItemWrapper
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.ui.utils.headerDownloadState
import moe.rukamori.archivetune.ui.utils.sendAddMissingDownloads
import moe.rukamori.archivetune.ui.utils.sendRemoveDownloads
import moe.rukamori.archivetune.utils.rememberEnumPreference
import moe.rukamori.archivetune.utils.rememberPreference
import moe.rukamori.archivetune.viewmodels.AutoPlaylistViewModel

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun AutoPlaylistScreen(
    navController: NavController,
    @Suppress("UNUSED_PARAMETER") scrollBehavior: TopAppBarScrollBehavior,
    viewModel: AutoPlaylistViewModel = hiltViewModel(),
) {
    if (viewModel.playlist == "downloaded") {
        DownloadLibraryScreen(navController = navController)
        return
    }

    val context = LocalContext.current
    val menuState = LocalMenuState.current
    val focusManager = LocalFocusManager.current
    val playerConnection = LocalPlayerConnection.current ?: return
    val isPlaying by playerConnection.isPlaying.collectAsStateWithLifecycle()
    val mediaMetadata by playerConnection.mediaMetadata.collectAsStateWithLifecycle()
    val playlist =
        if (viewModel.playlist == "liked") stringResource(R.string.liked) else stringResource(R.string.offline)

    val loadedSongs by viewModel.likedSongs.collectAsStateWithLifecycle()
    val isLoading = loadedSongs == null
    val songs = loadedSongs.orEmpty()

    var isSearching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf(TextFieldValue()) }
    val focusRequester = remember { FocusRequester() }
    var showSortDialog by remember { mutableStateOf(false) }
    var showOptionsDialog by remember { mutableStateOf(false) }

    LaunchedEffect(isSearching) {
        if (isSearching) focusRequester.requestFocus()
    }

    val (ytmSync) = rememberPreference(YtmSyncKey, true)
    val likeLength = remember(songs) { songs.fastSumBy { it.song.duration } }

    val playlistType =
        when (viewModel.playlist) {
            "liked" -> PlaylistType.LIKE
            "downloaded" -> PlaylistType.DOWNLOAD
            else -> PlaylistType.OTHER
        }

    val wrappedSongs = remember(songs) { songs.map { item -> ItemWrapper(item) }.toMutableStateList() }

    var selection by remember { mutableStateOf(false) }
    val selectedCount by remember(wrappedSongs) { derivedStateOf { wrappedSongs.count { it.isSelected } } }

    LaunchedEffect(selection, selectedCount) {
        if (selection && selectedCount == 0) {
            // Allow staying in selection mode after opening via menu until user cancels
        }
    }

    if (isSearching) {
        BackHandler {
            isSearching = false
            query = TextFieldValue()
            focusManager.clearFocus()
        }
    } else if (selection) {
        BackHandler {
            selection = false
            wrappedSongs.forEach { it.isSelected = false }
        }
    }

    val (sortType, onSortTypeChange) =
        rememberEnumPreference(
            AutoPlaylistSongSortTypeKey,
            AutoPlaylistSongSortType.CREATE_DATE,
        )
    val (sortDescending, onSortDescendingChange) = rememberPreference(AutoPlaylistSongSortDescendingKey, true)

    val downloadUtil = LocalDownloadUtil.current
    var downloads by remember { mutableStateOf<Map<String, Download>>(emptyMap()) }
    var downloadState by remember { mutableStateOf<HeaderDownloadState>(HeaderDownloadState.None) }

    LaunchedEffect(ytmSync, playlistType) {
        if (ytmSync && playlistType == PlaylistType.LIKE) {
            viewModel.syncLikedSongs()
        }
    }

    LaunchedEffect(songs) {
        val songIds = songs.map { it.song.id }
        downloadUtil.downloads.collect { currentDownloads ->
            downloads = currentDownloads
            downloadState = headerDownloadState(songIds, currentDownloads)
        }
    }

    var showRemoveDownloadDialog by remember { mutableStateOf(false) }
    if (showRemoveDownloadDialog) {
        DefaultDialog(
            onDismiss = { showRemoveDownloadDialog = false },
            content = {
                Text(
                    text = stringResource(R.string.remove_download_playlist_confirm, playlist),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(horizontal = 18.dp),
                )
            },
            buttons = {
                VibraDialogButton(
                    onClick = { showRemoveDownloadDialog = false },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(text = stringResource(android.R.string.cancel))
                }
                VibraDialogButton(
                    primary = true,
                    destructive = true,
                    onClick = {
                        showRemoveDownloadDialog = false
                        sendRemoveDownloads(context = context, songIds = songs.map { it.song.id })
                    },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(text = stringResource(android.R.string.ok))
                }
            },
        )
    }

    if (showSortDialog) {
        VibraDetailSortDialog(
            options = AutoPlaylistSongSortType.entries,
            selected = sortType,
            sortDescending = sortDescending,
            labelRes = { type ->
                when (type) {
                    AutoPlaylistSongSortType.CREATE_DATE -> R.string.sort_by_create_date
                    AutoPlaylistSongSortType.NAME -> R.string.sort_by_name
                    AutoPlaylistSongSortType.ARTIST -> R.string.sort_by_artist
                    AutoPlaylistSongSortType.PLAY_TIME -> R.string.sort_by_play_time
                }
            },
            onSelectOption = onSortTypeChange,
            onToggleDirection = { onSortDescendingChange(!sortDescending) },
            onDismiss = { showSortDialog = false },
        )
    }

    if (showOptionsDialog) {
        val isCompleted = downloadState == HeaderDownloadState.Completed
        VibraDetailOptionsDialog(
            title = playlist,
            options =
                buildList {
                    if (songs.isNotEmpty()) {
                        add(
                            DetailOptionItem(
                                label = stringResource(R.string.vibra_detail_search_in_list),
                                icon = VibraIcons.Search,
                                onClick = { isSearching = true },
                            ),
                        )
                        add(
                            DetailOptionItem(
                                label = stringResource(R.string.vibra_detail_sort),
                                icon = VibraIcons.Tuning,
                                onClick = { showSortDialog = true },
                            ),
                        )
                        add(
                            DetailOptionItem(
                                label = stringResource(R.string.vibra_detail_select_songs),
                                icon = R.drawable.select_all,
                                onClick = {
                                    wrappedSongs.forEach { it.isSelected = false }
                                    selection = true
                                },
                            ),
                        )
                        add(
                            DetailOptionItem(
                                label = stringResource(if (isCompleted) R.string.remove_download else R.string.download),
                                icon = if (isCompleted) VibraIcons.Offline else VibraIcons.Download,
                                onClick = {
                                    when (downloadState) {
                                        HeaderDownloadState.Completed -> showRemoveDownloadDialog = true
                                        is HeaderDownloadState.Partial ->
                                            sendRemoveDownloads(
                                                context = context,
                                                songIds = songs.map { it.song.id },
                                                downloads = downloads,
                                            )
                                        HeaderDownloadState.None ->
                                            sendAddMissingDownloads(
                                                context = context,
                                                songs = songs.map { HeaderDownloadItem(id = it.song.id, title = it.song.title) },
                                                downloads = downloads,
                                            )
                                    }
                                },
                            ),
                        )
                        add(
                            DetailOptionItem(
                                label = stringResource(R.string.more_options),
                                icon = VibraIcons.MenuDots,
                                onClick = {
                                    menuState.show {
                                        SelectionSongMenu(
                                            songSelection = songs,
                                            onDismiss = menuState::dismiss,
                                            clearAction = {},
                                        )
                                    }
                                },
                            ),
                        )
                    }
                },
            onDismiss = { showOptionsDialog = false },
        )
    }

    val filteredSongs =
        remember(wrappedSongs, query) {
            val searchQuery = query.text.trim()
            if (searchQuery.isEmpty()) {
                wrappedSongs
            } else {
                wrappedSongs.filter { wrapper ->
                    val song = wrapper.item
                    song.song.title.contains(searchQuery, true) ||
                        song.artists.any { it.name.contains(searchQuery, true) }
                }
            }
        }

    val lazyListState = rememberLazyListState()
    val artworkUrls =
        remember(playlistType, songs) {
            if (playlistType == PlaylistType.LIKE) {
                listOf(VibraLikedSongsCoverUri)
            } else {
                songs.take(4).mapNotNull { it.song.thumbnailUrl }
            }
        }
    val subtitle =
        if (songs.isNotEmpty()) {
            listOf(
                stringResource(R.string.vibra_detail_playlist),
                pluralStringResource(R.plurals.n_song, songs.size, songs.size),
            ).joinToString(" · ")
        } else {
            null
        }
    val footerSummary = rememberDetailSummaryText(songCount = songs.size, totalDurationSeconds = likeLength.toLong())

    val topBarMode =
        when {
            isSearching ->
                MediaDetailTopBarMode.Search(
                    query = query,
                    onQueryChange = { query = it },
                    onClose = {
                        isSearching = false
                        query = TextFieldValue()
                        focusManager.clearFocus()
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
                            SelectionSongMenu(
                                songSelection = wrappedSongs.filter { it.isSelected }.map { it.item },
                                onDismiss = menuState::dismiss,
                                clearAction = {
                                    selection = false
                                    wrappedSongs.forEach { it.isSelected = false }
                                },
                            )
                        }
                    },
                )

            else -> MediaDetailTopBarMode.Normal
        }

    VibraMediaDetailScaffold(
        title = playlist,
        backdropMode = MediaHeroBackdropMode.PlaylistBlurred,
        artworkUrls = artworkUrls,
        listState = lazyListState,
        onBack = { navController.navigateUp() },
        onBackLongClick = { navController.backToMain() },
        subtitle = subtitle,
        fallbackIcon = R.drawable.music_note,
        onPlay =
            if (songs.isEmpty()) {
                null
            } else {
                {
                    playerConnection.playQueue(
                        ListQueue(title = playlist, items = songs.lazyMediaItems { metadataOf(it) }),
                    )
                }
            },
        onShuffle =
            if (songs.isEmpty()) {
                null
            } else {
                {
                    playerConnection.playQueue(
                        ListQueue(title = playlist, items = songs.shuffled().lazyMediaItems { metadataOf(it) }),
                    )
                }
            },
        onMoreClick = if (songs.isNotEmpty()) ({ showOptionsDialog = true }) else null,
        topBarMode = topBarMode,
        isLoading = isLoading,
        showHero = isLoading || songs.isNotEmpty(),
    ) {
        if (isLoading) {
            item(key = "auto_playlist_skeleton") {
                VibraMediaDetailSkeleton(isAlbum = false, showHeroPlaceholder = false)
            }
        } else if (songs.isEmpty()) {
            item(key = "empty", contentType = CONTENT_TYPE_EMPTY) {
                EmptyPlaceholder(
                    icon = R.drawable.music_note,
                    text = stringResource(R.string.playlist_is_empty),
                )
            }
        } else if (filteredSongs.isEmpty() && isSearching) {
            item(key = "search_empty") {
                EmptyPlaceholder(
                    icon = R.drawable.search,
                    text = stringResource(R.string.no_results_found),
                )
            }
        } else {
            if (filteredSongs.size <= UnifiedGlassTracklistThreshold) {
                item(key = "auto_playlist_card") {
                    VibraTracklistGlassCard {
                        filteredSongs.forEachIndexed { index, songWrapper ->
                            val song = songWrapper.item
                            VibraDetailTrackRowContent(
                                title = song.song.title,
                                subtitle = song.artists.joinToString { it.name },
                                leading = DetailTrackLeading.Thumbnail(song.song.thumbnailUrl),
                                songId = song.song.id,
                                durationText = VibraMediaDetailFormat.formatTrackDuration(song.song.duration),
                                isExplicit = song.song.explicit,
                                isActive = song.song.id == mediaMetadata?.id,
                                isPlaying = isPlaying,
                                isSelectionMode = selection,
                                isSelected = songWrapper.isSelected && selection,
                                onClick = {
                                    if (!selection) {
                                        if (song.song.id == mediaMetadata?.id) {
                                            playerConnection.player.togglePlayPause()
                                        } else {
                                            val visibleSongs = filteredSongs.map { it.item }
                                            playerConnection.playQueue(
                                                ListQueue(
                                                    title = playlist,
                                                    items = visibleSongs.lazyMediaItems { metadataOf(it) },
                                                    startIndex = index,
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
                                            SongMenu(
                                                originalSong = song,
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
                    items = filteredSongs,
                    key = { _, song -> song.item.id },
                    contentType = { _, _ -> CONTENT_TYPE_SONG },
                ) { index, songWrapper, position ->
                    val song = songWrapper.item
                    VibraDetailTrackRow(
                        title = song.song.title,
                        subtitle = song.artists.joinToString { it.name },
                        leading = DetailTrackLeading.Thumbnail(song.song.thumbnailUrl),
                        position = position,
                        songId = song.song.id,
                        durationText = VibraMediaDetailFormat.formatTrackDuration(song.song.duration),
                        isExplicit = song.song.explicit,
                        isActive = song.song.id == mediaMetadata?.id,
                        isPlaying = isPlaying,
                        isSelectionMode = selection,
                        isSelected = songWrapper.isSelected && selection,
                        onClick = {
                            if (!selection) {
                                if (song.song.id == mediaMetadata?.id) {
                                    playerConnection.player.togglePlayPause()
                                } else {
                                    val visibleSongs = filteredSongs.map { it.item }
                                    playerConnection.playQueue(
                                        ListQueue(
                                            title = playlist,
                                            items = visibleSongs.lazyMediaItems { metadataOf(it) },
                                            startIndex = index,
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
                                    SongMenu(
                                        originalSong = song,
                                        navController = navController,
                                        onDismiss = menuState::dismiss,
                                    )
                                }
                            }
                        },
                    )
                }
            }

            if (!isSearching && footerSummary.isNotBlank()) {
                item(key = "auto_playlist_footer") {
                    VibraMediaDetailFooter(text = footerSummary)
                }
            }
        }
    }
}

private const val CONTENT_TYPE_EMPTY = "empty"
private const val CONTENT_TYPE_SONG = "song"

enum class PlaylistType {
    LIKE,
    DOWNLOAD,
    OTHER,
}
