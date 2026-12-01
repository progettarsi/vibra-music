/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 *
 * Vibra: Noir Moderno Cache Playlist screen with blurred hero wash, symmetric collapsible 3-slot
 * TopBar (`VibraCollapsibleHeaderState`), and virtualized glass tracklist.
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package moe.rukamori.archivetune.ui.screens.playlist

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.util.fastSumBy
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.navigation.NavController
import app.vibra.playback.lazyMediaItems
import app.vibra.playback.metadataOf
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
import app.vibra.ui.detail.VibraTracklistGlassCard
import app.vibra.ui.detail.rememberDetailSummaryText
import app.vibra.ui.theme.VibraIcons
import java.time.LocalDateTime
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.HideExplicitKey
import moe.rukamori.archivetune.constants.SongSortDescendingKey
import moe.rukamori.archivetune.constants.SongSortType
import moe.rukamori.archivetune.constants.SongSortTypeKey
import moe.rukamori.archivetune.extensions.togglePlayPause
import moe.rukamori.archivetune.playback.queues.ListQueue
import moe.rukamori.archivetune.ui.component.EmptyPlaceholder
import moe.rukamori.archivetune.ui.component.LocalMenuState
import moe.rukamori.archivetune.ui.menu.SelectionSongMenu
import moe.rukamori.archivetune.ui.menu.SongMenu
import moe.rukamori.archivetune.ui.utils.ItemWrapper
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.utils.rememberEnumPreference
import moe.rukamori.archivetune.utils.rememberPreference
import moe.rukamori.archivetune.viewmodels.CachePlaylistViewModel

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun CachePlaylistScreen(
    navController: NavController,
    @Suppress("UNUSED_PARAMETER") scrollBehavior: TopAppBarScrollBehavior,
    viewModel: CachePlaylistViewModel = hiltViewModel(),
) {
    val menuState = LocalMenuState.current
    val playerConnection = LocalPlayerConnection.current ?: return
    val focusManager = LocalFocusManager.current

    val isPlaying by playerConnection.isPlaying.collectAsState()
    val mediaMetadata by playerConnection.mediaMetadata.collectAsState()
    val cachedSongs by viewModel.cachedSongs.collectAsState()

    val (sortType, onSortTypeChange) = rememberEnumPreference(SongSortTypeKey, SongSortType.CREATE_DATE)
    val (sortDescending, onSortDescendingChange) = rememberPreference(SongSortDescendingKey, true)
    val hideExplicit by rememberPreference(key = HideExplicitKey, defaultValue = false)

    val wrappedSongs =
        remember(cachedSongs, sortType, sortDescending, hideExplicit) {
            val base = if (hideExplicit) cachedSongs.filter { !it.song.explicit } else cachedSongs
            val sortedSongs =
                when (sortType) {
                    SongSortType.CREATE_DATE -> base.sortedBy { it.song.dateDownload ?: LocalDateTime.MIN }
                    SongSortType.NAME -> base.sortedBy { it.song.title }
                    SongSortType.ARTIST -> base.sortedBy { song -> song.artists.joinToString("") { it.name } }
                    SongSortType.PLAY_TIME -> base.sortedBy { it.song.totalPlayTime }
                }.let { if (sortDescending) it.reversed() else it }

            sortedSongs.map { song -> ItemWrapper(song) }.toMutableStateList()
        }

    var selection by remember { mutableStateOf(false) }
    var isSearching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf(TextFieldValue()) }
    val focusRequester = remember { FocusRequester() }
    val lazyListState = rememberLazyListState()
    var showSortDialog by remember { mutableStateOf(false) }
    var showOptionsDialog by remember { mutableStateOf(false) }

    val selectedCount by remember(wrappedSongs) { derivedStateOf { wrappedSongs.count { it.isSelected } } }

    LaunchedEffect(isSearching) {
        if (isSearching) focusRequester.requestFocus()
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

    val filteredSongs =
        remember(wrappedSongs, query) {
            if (query.text.isEmpty()) {
                wrappedSongs
            } else {
                wrappedSongs.filter { wrapper ->
                    val song = wrapper.item
                    song.title.contains(query.text, true) ||
                        song.artists.any { it.name.contains(query.text, true) }
                }
            }
        }

    val title = stringResource(R.string.cached_playlist)
    val totalDurationSec = remember(wrappedSongs) { wrappedSongs.fastSumBy { it.item.song.duration }.toLong() }
    val footerSummary = rememberDetailSummaryText(songCount = wrappedSongs.size, totalDurationSeconds = totalDurationSec)

    if (showSortDialog) {
        VibraDetailSortDialog(
            options = SongSortType.entries,
            selected = sortType,
            sortDescending = sortDescending,
            labelRes = { type ->
                when (type) {
                    SongSortType.CREATE_DATE -> R.string.sort_by_create_date
                    SongSortType.NAME -> R.string.sort_by_name
                    SongSortType.ARTIST -> R.string.sort_by_artist
                    SongSortType.PLAY_TIME -> R.string.sort_by_play_time
                }
            },
            onSelectOption = onSortTypeChange,
            onToggleDirection = { onSortDescendingChange(!sortDescending) },
            onDismiss = { showSortDialog = false },
        )
    }

    if (showOptionsDialog) {
        VibraDetailOptionsDialog(
            title = title,
            options =
                buildList {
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
                                label = stringResource(R.string.more_options),
                                icon = VibraIcons.MenuDots,
                                onClick = {
                                    menuState.show {
                                        SelectionSongMenu(
                                            songSelection = wrappedSongs.map { it.item },
                                            onDismiss = menuState::dismiss,
                                            clearAction = {},
                                            isFromCache = true,
                                            onRemoveFromCache = { songs ->
                                                songs.forEach { viewModel.removeSongFromCache(it.id) }
                                            },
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
                    extraIconRes = VibraIcons.Trash,
                    extraContentDescription = stringResource(R.string.remove_from_cache),
                    onExtraClick = {
                        wrappedSongs.filter { it.isSelected }.forEach {
                            viewModel.removeSongFromCache(it.item.id)
                        }
                        selection = false
                    },
                    onMenuClick = {
                        menuState.show {
                            SelectionSongMenu(
                                songSelection = wrappedSongs.filter { it.isSelected }.map { it.item },
                                onDismiss = menuState::dismiss,
                                clearAction = { selection = false },
                                isFromCache = true,
                                onRemoveFromCache = { songs ->
                                    songs.forEach { viewModel.removeSongFromCache(it.id) }
                                },
                            )
                        }
                    },
                )

            else -> MediaDetailTopBarMode.Normal
        }

    VibraMediaDetailScaffold(
        title = title,
        backdropMode = MediaHeroBackdropMode.PlaylistBlurred,
        artworkUrls = remember(wrappedSongs) { wrappedSongs.take(4).mapNotNull { it.item.thumbnailUrl } },
        listState = lazyListState,
        onBack = { navController.navigateUp() },
        onBackLongClick = { navController.backToMain() },
        subtitle =
            if (wrappedSongs.isNotEmpty()) {
                pluralStringResource(R.plurals.n_song, wrappedSongs.size, wrappedSongs.size)
            } else {
                null
            },
        fallbackIcon = R.drawable.music_note,
        onPlay =
            if (filteredSongs.isEmpty()) {
                null
            } else {
                {
                    playerConnection.playQueue(
                        ListQueue(title = "Cache Songs", items = filteredSongs.lazyMediaItems { metadataOf(it.item) }),
                    )
                }
            },
        onShuffle =
            if (filteredSongs.isEmpty()) {
                null
            } else {
                {
                    playerConnection.playQueue(
                        ListQueue(
                            title = "Cache Songs",
                            items = filteredSongs.shuffled().lazyMediaItems { metadataOf(it.item) },
                        ),
                    )
                }
            },
        onMoreClick = if (wrappedSongs.isNotEmpty()) ({ showOptionsDialog = true }) else null,
        topBarMode = topBarMode,
        showHero = wrappedSongs.isNotEmpty(),
    ) {
        if (filteredSongs.isEmpty() && !isSearching) {
            item(key = "cache_empty") {
                EmptyPlaceholder(
                    icon = R.drawable.music_note,
                    text = stringResource(R.string.playlist_is_empty),
                )
            }
        } else if (filteredSongs.isEmpty() && isSearching) {
            item(key = "cache_search_empty") {
                EmptyPlaceholder(
                    icon = R.drawable.search,
                    text = stringResource(R.string.no_results_found),
                )
            }
        } else {
            if (filteredSongs.size <= UnifiedGlassTracklistThreshold) {
                item(key = "cache_playlist_card") {
                    VibraTracklistGlassCard {
                        filteredSongs.forEach { songWrapper ->
                            val song = songWrapper.item
                            VibraDetailTrackRowContent(
                                title = song.song.title,
                                subtitle = song.artists.joinToString { it.name },
                                leading = DetailTrackLeading.Thumbnail(song.song.thumbnailUrl),
                                songId = song.id,
                                durationText = VibraMediaDetailFormat.formatTrackDuration(song.song.duration),
                                isExplicit = song.song.explicit,
                                isActive = song.id == mediaMetadata?.id,
                                isPlaying = isPlaying,
                                isSelectionMode = selection,
                                isSelected = songWrapper.isSelected && selection,
                                onClick = {
                                    if (!selection) {
                                        if (song.id == mediaMetadata?.id) {
                                            playerConnection.player.togglePlayPause()
                                        } else {
                                            playerConnection.playQueue(
                                                ListQueue(
                                                    title = "Cache Songs",
                                                    items = cachedSongs.lazyMediaItems { metadataOf(it) },
                                                    startIndex = cachedSongs.indexOfFirst { it.id == song.id }.coerceAtLeast(0),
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
                                                isFromCache = true,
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
                        songId = song.id,
                        durationText = VibraMediaDetailFormat.formatTrackDuration(song.song.duration),
                        isExplicit = song.song.explicit,
                        isActive = song.id == mediaMetadata?.id,
                        isPlaying = isPlaying,
                        isSelectionMode = selection,
                        isSelected = songWrapper.isSelected && selection,
                        onClick = {
                            if (!selection) {
                                if (song.id == mediaMetadata?.id) {
                                    playerConnection.player.togglePlayPause()
                                } else {
                                    playerConnection.playQueue(
                                        ListQueue(
                                            title = "Cache Songs",
                                            items = cachedSongs.lazyMediaItems { metadataOf(it) },
                                            startIndex = cachedSongs.indexOfFirst { it.id == song.id }.coerceAtLeast(0),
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
                                        isFromCache = true,
                                    )
                                }
                            }
                        },
                    )
                }
            }

            if (!isSearching && footerSummary.isNotBlank()) {
                item(key = "cache_footer") {
                    VibraMediaDetailFooter(text = footerSummary)
                }
            }
        }
    }
}
