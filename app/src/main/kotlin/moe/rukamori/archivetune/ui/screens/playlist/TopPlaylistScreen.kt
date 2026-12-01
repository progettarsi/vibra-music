/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 *
 * Vibra: Noir Moderno Top Playlist screen with blurred hero wash, symmetric collapsible 3-slot
 * TopBar (`VibraCollapsibleHeaderState`), and virtualized numbered glass tracklist.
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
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
import androidx.media3.exoplayer.offline.Download
import androidx.navigation.NavController
import app.vibra.playback.lazyMediaItems
import app.vibra.playback.metadataOf
import app.vibra.ui.components.VibraDialogButton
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
import moe.rukamori.archivetune.constants.MyTopFilter
import moe.rukamori.archivetune.extensions.togglePlayPause
import moe.rukamori.archivetune.playback.queues.ListQueue
import moe.rukamori.archivetune.ui.component.DefaultDialog
import moe.rukamori.archivetune.ui.component.EmptyPlaceholder
import moe.rukamori.archivetune.ui.component.LocalMenuState
import moe.rukamori.archivetune.ui.menu.SelectionSongMenu
import moe.rukamori.archivetune.ui.menu.SongMenu
import moe.rukamori.archivetune.ui.utils.HeaderDownloadItem
import moe.rukamori.archivetune.ui.utils.HeaderDownloadState
import moe.rukamori.archivetune.ui.utils.ItemWrapper
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.ui.utils.headerDownloadState
import moe.rukamori.archivetune.ui.utils.sendAddMissingDownloads
import moe.rukamori.archivetune.ui.utils.sendRemoveDownloads
import moe.rukamori.archivetune.viewmodels.TopPlaylistViewModel

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun TopPlaylistScreen(
    navController: NavController,
    @Suppress("UNUSED_PARAMETER") scrollBehavior: TopAppBarScrollBehavior,
    viewModel: TopPlaylistViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val menuState = LocalMenuState.current
    val focusManager = LocalFocusManager.current
    val playerConnection = LocalPlayerConnection.current ?: return
    val isPlaying by playerConnection.isPlaying.collectAsState()
    val mediaMetadata by playerConnection.mediaMetadata.collectAsState()
    val maxSize = viewModel.top

    val songs by viewModel.topSongs.collectAsState(null)
    val likeLength = remember(songs) { songs?.fastSumBy { it.song.duration } ?: 0 }

    val wrappedSongs =
        remember(songs) {
            songs?.map { item -> ItemWrapper(item) }?.toMutableStateList() ?: mutableStateListOf()
        }

    var isSearching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf(TextFieldValue()) }
    val focusRequester = remember { FocusRequester() }
    var showPeriodDialog by remember { mutableStateOf(false) }
    var showOptionsDialog by remember { mutableStateOf(false) }

    LaunchedEffect(isSearching) {
        if (isSearching) focusRequester.requestFocus()
    }

    var selection by remember { mutableStateOf(false) }
    if (isSearching) {
        BackHandler {
            isSearching = false
            query = TextFieldValue()
            focusManager.clearFocus()
        }
    } else if (selection) {
        BackHandler { selection = false }
    }

    val sortType by viewModel.topPeriod.collectAsState()
    val name = stringResource(R.string.my_top) + " $maxSize"

    val downloadUtil = LocalDownloadUtil.current
    var downloads by remember { mutableStateOf<Map<String, Download>>(emptyMap()) }
    var downloadState by remember { mutableStateOf<HeaderDownloadState>(HeaderDownloadState.None) }
    LaunchedEffect(songs) {
        val songIds = songs?.map { it.song.id }.orEmpty()
        if (songIds.isEmpty()) {
            downloads = emptyMap()
            downloadState = HeaderDownloadState.None
            return@LaunchedEffect
        }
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
                    text = stringResource(R.string.remove_download_playlist_confirm, name),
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
                        sendRemoveDownloads(context = context, songIds = songs.orEmpty().map { it.song.id })
                    },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(text = stringResource(android.R.string.ok))
                }
            },
        )
    }

    if (showPeriodDialog) {
        VibraDetailSortDialog(
            options = MyTopFilter.entries,
            selected = sortType,
            sortDescending = false,
            showDirectionToggle = false,
            labelRes = { period ->
                when (period) {
                    MyTopFilter.ALL_TIME -> R.string.all_time
                    MyTopFilter.DAY -> R.string.past_24_hours
                    MyTopFilter.WEEK -> R.string.past_week
                    MyTopFilter.MONTH -> R.string.past_month
                    MyTopFilter.YEAR -> R.string.past_year
                }
            },
            onSelectOption = { viewModel.topPeriod.value = it },
            onToggleDirection = {},
            onDismiss = { showPeriodDialog = false },
        )
    }

    if (showOptionsDialog) {
        val isCompleted = downloadState == HeaderDownloadState.Completed
        VibraDetailOptionsDialog(
            title = name,
            options =
                buildList {
                    add(
                        DetailOptionItem(
                            label = stringResource(R.string.vibra_detail_sort),
                            icon = VibraIcons.Tuning,
                            onClick = { showPeriodDialog = true },
                        ),
                    )
                    if (wrappedSongs.isNotEmpty()) {
                        add(
                            DetailOptionItem(
                                label = stringResource(R.string.vibra_detail_search_in_list),
                                icon = VibraIcons.Search,
                                onClick = { isSearching = true },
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
                                                songIds = songs.orEmpty().map { it.song.id },
                                                downloads = downloads,
                                            )
                                        HeaderDownloadState.None -> {
                                            sendAddMissingDownloads(
                                                context = context,
                                                songs = songs.orEmpty().map { HeaderDownloadItem(id = it.song.id, title = it.song.title) },
                                                downloads = downloads,
                                            )
                                            navController.navigate("auto_playlist/downloaded?tab=progress")
                                        }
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
                                            songSelection = wrappedSongs.map { it.item },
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
            if (query.text.isEmpty()) {
                wrappedSongs
            } else {
                wrappedSongs.filter { wrapper ->
                    val song = wrapper.item
                    song.song.title.contains(query.text, true) ||
                        song.artists.any { it.name.contains(query.text, true) }
                }
            }
        }

    val lazyListState = rememberLazyListState()
    val loadedSongs = songs
    val artworkUrls = remember(loadedSongs) { loadedSongs.orEmpty().take(4).mapNotNull { it.song.thumbnailUrl } }
    val periodLabel =
        stringResource(
            when (sortType) {
                MyTopFilter.ALL_TIME -> R.string.all_time
                MyTopFilter.DAY -> R.string.past_24_hours
                MyTopFilter.WEEK -> R.string.past_week
                MyTopFilter.MONTH -> R.string.past_month
                MyTopFilter.YEAR -> R.string.past_year
            },
        )
    val subtitle =
        loadedSongs?.takeIf { it.isNotEmpty() }?.let { list ->
            listOf(periodLabel, pluralStringResource(R.plurals.n_song, list.size, list.size)).joinToString(" · ")
        }
    val footerSummary = rememberDetailSummaryText(songCount = loadedSongs?.size ?: 0, totalDurationSeconds = likeLength.toLong())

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
                                clearAction = { selection = false },
                            )
                        }
                    },
                )

            else -> MediaDetailTopBarMode.Normal
        }

    VibraMediaDetailScaffold(
        title = name,
        backdropMode = MediaHeroBackdropMode.PlaylistBlurred,
        artworkUrls = artworkUrls,
        listState = lazyListState,
        onBack = { navController.navigateUp() },
        onBackLongClick = { navController.backToMain() },
        subtitle = subtitle,
        fallbackIcon = R.drawable.music_note,
        onPlay =
            loadedSongs?.takeIf { it.isNotEmpty() }?.let { list ->
                {
                    playerConnection.playQueue(
                        ListQueue(title = name, items = list.lazyMediaItems { metadataOf(it) }),
                    )
                }
            },
        onShuffle =
            loadedSongs?.takeIf { it.isNotEmpty() }?.let { list ->
                {
                    playerConnection.playQueue(
                        ListQueue(title = name, items = list.shuffled().lazyMediaItems { metadataOf(it) }),
                    )
                }
            },
        onMoreClick = { showOptionsDialog = true },
        topBarMode = topBarMode,
        isLoading = loadedSongs == null,
        showHero = loadedSongs == null || loadedSongs.isNotEmpty(),
    ) {
        if (loadedSongs == null) {
            item(key = "top_skeleton") {
                VibraMediaDetailSkeleton(isAlbum = false, showHeroPlaceholder = false)
            }
        } else if (loadedSongs.isEmpty()) {
            item(key = "top_empty") {
                EmptyPlaceholder(
                    icon = R.drawable.music_note,
                    text = stringResource(R.string.playlist_is_empty),
                )
            }
        } else {
            if (filteredSongs.size <= UnifiedGlassTracklistThreshold) {
                item(key = "top_playlist_card") {
                    VibraTracklistGlassCard {
                        filteredSongs.forEach { songWrapper ->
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
                                            playerConnection.playQueue(
                                                ListQueue(
                                                    title = name,
                                                    items = loadedSongs.lazyMediaItems { metadataOf(it) },
                                                    startIndex = loadedSongs.indexOfFirst { it.id == song.id }.coerceAtLeast(0),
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
                ) { _, songWrapper, position ->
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
                                    playerConnection.playQueue(
                                        ListQueue(
                                            title = name,
                                            items = loadedSongs.lazyMediaItems { metadataOf(it) },
                                            startIndex = loadedSongs.indexOfFirst { it.id == song.id }.coerceAtLeast(0),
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
                item(key = "top_footer") {
                    VibraMediaDetailFooter(text = footerSummary)
                }
            }
        }
    }
}
