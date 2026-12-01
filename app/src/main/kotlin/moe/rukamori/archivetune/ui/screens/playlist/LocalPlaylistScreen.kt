/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 *
 * Vibra: Noir Moderno Local Playlist screen with pre-blurred cover wash hero, cover-tinted
 * Noir backdrop, symmetric collapsible 3-slot TopBar (`VibraCollapsibleHeaderState`),
 * `[Play] [Shuffle] ... [Edit/Save]` action row, virtualized reorderable glass tracklist,
 * footer summary, and Recommended section.
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package moe.rukamori.archivetune.ui.screens.playlist

import android.annotation.SuppressLint
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastAny
import androidx.compose.ui.util.fastSumBy
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import app.vibra.playback.lazyMediaItems
import app.vibra.playback.metadataOf
import app.vibra.ui.components.GroupedItemPosition
import app.vibra.ui.components.VibraAlertDialog
import app.vibra.ui.components.VibraDialogButton
import app.vibra.ui.components.VibraGlassCard
import app.vibra.ui.components.vibraGlassItems
import app.vibra.ui.detail.DetailTrackLeading
import app.vibra.ui.detail.MediaDetailHeroAction
import app.vibra.ui.detail.MediaDetailTopBarMode
import app.vibra.ui.detail.MediaHeroBackdropMode
import app.vibra.ui.detail.UnifiedGlassTracklistThreshold
import app.vibra.ui.detail.VibraDetailSortDialog
import app.vibra.ui.detail.VibraDetailTrackRow
import app.vibra.ui.detail.VibraDetailTrackRowContent
import app.vibra.ui.detail.VibraMediaDetailFooter
import app.vibra.ui.detail.VibraMediaDetailFormat
import app.vibra.ui.detail.VibraMediaDetailScaffold
import app.vibra.ui.detail.VibraMediaDetailSkeleton
import app.vibra.ui.detail.VibraTracklistGlassCard
import app.vibra.ui.detail.rememberDetailSummaryText
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.clickable
import app.vibra.ui.motion.reorderWobble
import app.vibra.ui.shell.LocalPageFlight
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.LocalDatabase
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.LocalSyncUtils
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.PlaylistSongSortType
import moe.rukamori.archivetune.constants.SwipeToSongKey
import moe.rukamori.archivetune.db.entities.PlaylistSong
import moe.rukamori.archivetune.extensions.move
import moe.rukamori.archivetune.extensions.togglePlayPause
import moe.rukamori.archivetune.models.toMediaMetadata
import moe.rukamori.archivetune.playback.queues.ListQueue
import moe.rukamori.archivetune.playlistimport.replaceSongSource
import moe.rukamori.archivetune.ui.component.AssignTagsDialog
import moe.rukamori.archivetune.ui.component.DefaultDialog
import moe.rukamori.archivetune.ui.component.EditPlaylistDialog
import moe.rukamori.archivetune.ui.component.EmptyPlaceholder
import moe.rukamori.archivetune.ui.component.LocalMenuState
import moe.rukamori.archivetune.ui.menu.PlaylistMenu
import moe.rukamori.archivetune.ui.menu.SelectionSongMenu
import moe.rukamori.archivetune.ui.menu.SongMenu
import moe.rukamori.archivetune.ui.menu.SongSourceReplacementDialog
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.utils.rememberPreference
import moe.rukamori.archivetune.viewmodels.LocalPlaylistViewModel
import moe.rukamori.archivetune.viewmodels.PlaylistCoverEvent
import moe.rukamori.archivetune.viewmodels.PlaylistCoverState
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import timber.log.Timber

@SuppressLint("RememberReturnType")
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun LocalPlaylistScreen(
    navController: NavController,
    @Suppress("UNUSED_PARAMETER") scrollBehavior: TopAppBarScrollBehavior,
    viewModel: LocalPlaylistViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val menuState = LocalMenuState.current
    val database = LocalDatabase.current
    val snackbarHostState = remember { SnackbarHostState() }
    val libraryActions = LocalSyncUtils.current.libraryActions
    val syncState by
        remember(libraryActions, viewModel.playlistId) {
            libraryActions.observePlaylistSync(viewModel.playlistId)
        }.collectAsStateWithLifecycle(initialValue = null)
    var confirmSyncRepeat by remember { mutableStateOf<app.vibra.library.PlaylistSyncStatus?>(null) }

    fun retryPlaylistSync(confirmedEditId: Long? = null) {
        viewModel.viewModelScope.launch {
            libraryActions.retryPlaylist(viewModel.playlistId, confirmedEditId).onFailure {
                snackbarHostState.showSnackbar(resources.getString(R.string.error_unknown))
            }
        }
    }

    val playerConnection = LocalPlayerConnection.current ?: return
    val isPlaying by playerConnection.isPlaying.collectAsStateWithLifecycle()
    val mediaMetadata by playerConnection.mediaMetadata.collectAsStateWithLifecycle()

    val playlist by viewModel.playlist.collectAsStateWithLifecycle()
    val songs by viewModel.playlistSongs.collectAsStateWithLifecycle()
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val coverState by viewModel.coverState.collectAsStateWithLifecycle()
    val mutableSongs = remember { mutableStateListOf<PlaylistSong>() }
    val playlistLength = remember(songs) { songs.fastSumBy { it.song.song.duration } }
    val sortType by viewModel.sortType.collectAsStateWithLifecycle()
    val sortDescending by viewModel.sortDescending.collectAsStateWithLifecycle()
    val swipeToSongEnabled by rememberPreference(SwipeToSongKey, defaultValue = true)
    var showAssignTagsDialog by remember { mutableStateOf(false) }
    var showSortDialog by remember { mutableStateOf(false) }

    if (showAssignTagsDialog && playlist != null) {
        AssignTagsDialog(
            playlistId = playlist!!.id,
            onDismiss = { showAssignTagsDialog = false },
        )
    }

    if (showSortDialog) {
        VibraDetailSortDialog(
            options = PlaylistSongSortType.entries,
            selected = sortType,
            sortDescending = sortDescending,
            labelRes = { type ->
                when (type) {
                    PlaylistSongSortType.CUSTOM -> R.string.sort_by_custom
                    PlaylistSongSortType.CREATE_DATE -> R.string.sort_by_create_date
                    PlaylistSongSortType.NAME -> R.string.sort_by_name
                    PlaylistSongSortType.ARTIST -> R.string.sort_by_artist
                    PlaylistSongSortType.PLAY_TIME -> R.string.sort_by_play_time
                }
            },
            onSelectOption = { viewModel.updateSortPreference(it, sortDescending) },
            onToggleDirection = { viewModel.updateSortPreference(sortType, !sortDescending) },
            onDismiss = { showSortDialog = false },
        )
    }

    val coroutineScope = rememberCoroutineScope()
    var sourceChangeTarget by remember { mutableStateOf<PlaylistSong?>(null) }
    var sourceChangeSaving by remember { mutableStateOf(false) }

    sourceChangeTarget?.let { target ->
        SongSourceReplacementDialog(
            currentSong = target.song,
            isSaving = sourceChangeSaving,
            onDismiss = { if (!sourceChangeSaving) sourceChangeTarget = null },
            onConfirm = { replacement ->
                sourceChangeSaving = true
                coroutineScope.launch(Dispatchers.IO) {
                    try {
                        database.withTransaction {
                            check(!libraryActions.isPublishedOrPending(target.map.playlistId))
                            if (!replacement.song.isLocal) {
                                insert(replacement.toMediaMetadata())
                            }
                            update(target.map.replaceSongSource(replacement.id))
                        }
                        withContext(Dispatchers.Main) {
                            sourceChangeTarget = null
                            sourceChangeSaving = false
                            snackbarHostState.showSnackbar(context.getString(R.string.song_source_changed))
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Timber.e(error, "Failed to replace playlist song source")
                        withContext(Dispatchers.Main) {
                            sourceChangeSaving = false
                            snackbarHostState.showSnackbar(context.getString(R.string.song_source_change_failed))
                        }
                    }
                }
            },
        )
    }

    LaunchedEffect(viewModel, snackbarHostState) {
        viewModel.coverEvents.collect { event ->
            when (event) {
                is PlaylistCoverEvent.ShowMessage -> {
                    snackbarHostState.showSnackbar(context.getString(event.messageRes))
                }
            }
        }
    }

    var isSearching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }

    val filteredSongs =
        remember(songs, query) {
            if (query.text.isEmpty()) {
                songs
            } else {
                songs.filter { song ->
                    song.song.song.title.contains(query.text, ignoreCase = true) ||
                        song.song.artists.fastAny { it.name.contains(query.text, ignoreCase = true) }
                }
            }
        }

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(isSearching) {
        if (isSearching) focusRequester.requestFocus()
    }

    var selection by remember { mutableStateOf(false) }
    var selectedSongMapIds by remember { mutableStateOf(emptySet<Int>()) }
    val visibleSongMapIds = remember(filteredSongs) { filteredSongs.map { it.map.id }.toSet() }
    val selectedPlaylistSongs =
        remember(filteredSongs, selectedSongMapIds) {
            filteredSongs.filter { it.map.id in selectedSongMapIds }
        }

    LaunchedEffect(selection, visibleSongMapIds) {
        if (selection) {
            val visibleSelected = selectedSongMapIds.intersect(visibleSongMapIds)
            if (visibleSelected.size != selectedSongMapIds.size) {
                selectedSongMapIds = visibleSelected
            }
        } else if (selectedSongMapIds.isNotEmpty()) {
            selectedSongMapIds = emptySet()
        }
    }

    if (isSearching) {
        BackHandler {
            isSearching = false
            query = TextFieldValue()
        }
    } else if (selection) {
        BackHandler { selection = false }
    }

    val editable: Boolean = playlist?.playlist?.isEditable == true
    val canChangeSongSource = editable && playlist?.playlist?.browseId == null && syncState == null
    val isReorderingEnabled =
        editable &&
            sortType == PlaylistSongSortType.CUSTOM &&
            !selection &&
            !isSearching
    val isSwipeToDeleteEnabled =
        editable &&
            !selection &&
            !swipeToSongEnabled &&
            !isReorderingEnabled

    LaunchedEffect(songs) {
        mutableSongs.apply {
            clear()
            addAll(songs)
        }
    }

    val pickCoverLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let(viewModel::updateCover)
        }

    confirmSyncRepeat?.let { confirmation ->
        val isCreation = confirmation.state == app.vibra.library.PlaylistSyncState.ConfirmCreation
        VibraAlertDialog(
            onDismissRequest = { confirmSyncRepeat = null },
            title = {
                Text(
                    stringResource(
                        if (isCreation) R.string.vibra_playlist_sync_confirm_title else R.string.vibra_playlist_sync_confirm_add_title,
                    ),
                )
            },
            text = {
                Text(
                    stringResource(
                        if (isCreation) R.string.vibra_playlist_sync_confirm_text else R.string.vibra_playlist_sync_confirm_add_text,
                    ),
                )
            },
            dismissButton = {
                VibraDialogButton(onClick = { confirmSyncRepeat = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
            confirmButton = {
                VibraDialogButton(
                    primary = true,
                    onClick = {
                        confirmSyncRepeat = null
                        retryPlaylistSync(confirmation.editId)
                    },
                ) {
                    Text(stringResource(R.string.retry))
                }
            },
        )
    }

    var showEditDialog by remember { mutableStateOf(false) }
    if (showEditDialog) {
        playlist?.let { playlistData ->
            EditPlaylistDialog(
                playlistId = playlistData.id,
                initialCoverUri = playlistData.thumbnails.firstOrNull(),
                initialName = playlistData.playlist.name,
                onChangeCover =
                    if (playlistData.playlist.isEditable == true && coverState !is PlaylistCoverState.Loading) {
                        {
                            showEditDialog = false
                            pickCoverLauncher.launch(arrayOf("image/*"))
                        }
                    } else {
                        null
                    },
                onRemoveCover =
                    if (playlistData.playlist.hasCustomCover && coverState !is PlaylistCoverState.Loading) {
                        {
                            showEditDialog = false
                            viewModel.removeCover()
                        }
                    } else {
                        null
                    },
                onDismiss = { showEditDialog = false },
                onSave = { name ->
                    viewModel.viewModelScope.launch {
                        libraryActions.renamePlaylist(playlistData.id, name).onFailure {
                            snackbarHostState.showSnackbar(resources.getString(R.string.error_unknown))
                        }
                    }
                },
            )
        }
    }

    val hasSyncBanner =
        !isSearching &&
            syncState?.let {
                it.state == app.vibra.library.PlaylistSyncState.ConfirmCreation ||
                    it.state == app.vibra.library.PlaylistSyncState.ConfirmAddition
            } == true

    // Index 0 in LazyColumn is always "detail_header_spacer"; optional sync banner is index 1.
    val headerItems by remember(hasSyncBanner) {
        derivedStateOf { 1 + (if (hasSyncBanner) 1 else 0) }
    }
    val lazyListState = rememberLazyListState()
    val reorderHaptics = rememberVibraHaptics()
    var dragInfo by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val reorderableState =
        rememberReorderableLazyListState(
            lazyListState = lazyListState,
            scrollThresholdPadding = LocalPlayerAwareWindowInsets.current.asPaddingValues(),
        ) { from, to ->
            val fromIndex = from.index - headerItems
            val toIndex = to.index - headerItems
            if (isReorderingEnabled && fromIndex in mutableSongs.indices && toIndex in mutableSongs.indices && fromIndex != toIndex) {
                val movedId = dragInfo?.first ?: mutableSongs[fromIndex].map.id
                dragInfo = movedId to toIndex
                mutableSongs.move(fromIndex, toIndex)
                reorderHaptics.tick()
            }
        }

    LaunchedEffect(reorderableState.isAnyItemDragging) {
        if (!reorderableState.isAnyItemDragging) {
            dragInfo?.let { (movedId, to) ->
                val before = mutableSongs.getOrNull(to - 1)?.map?.id
                val after = mutableSongs.getOrNull(to + 1)?.map?.id
                if (mutableSongs.getOrNull(to)?.map?.id == movedId) {
                    viewModel.viewModelScope.launch {
                        libraryActions
                            .movePlaylistSong(viewModel.playlistId, movedId, before, after, after == null)
                            .onFailure {
                                mutableSongs.clear()
                                mutableSongs.addAll(songs)
                                snackbarHostState.showSnackbar(resources.getString(R.string.error_unknown))
                            }
                    }
                }
                dragInfo = null
            }
        }
    }

    val openingPreview = LocalPageFlight.current?.openingMediaPreview()
    val currentPlaylist = playlist
    val isLoading = currentPlaylist == null
    val isLikedPlaylist = app.vibra.ui.components.isLikedSongsPlaylistId(currentPlaylist?.playlist?.browseId)
    val title =
        if (isLikedPlaylist) {
            stringResource(R.string.liked)
        } else {
            currentPlaylist?.playlist?.name ?: openingPreview?.title.orEmpty()
        }

    val artworkUrls =
        remember(currentPlaylist, songs, openingPreview, isLikedPlaylist) {
            val primary =
                if (isLikedPlaylist) {
                    app.vibra.ui.components.VibraLikedSongsCoverUri
                } else {
                    currentPlaylist?.playlist?.thumbnailUrl?.takeIf { it.isNotBlank() }
                        ?: currentPlaylist?.thumbnails?.firstOrNull { it.isNotBlank() }
                        ?: songs.firstOrNull()?.song?.song?.thumbnailUrl?.takeIf { it.isNotBlank() }
                        ?: openingPreview?.thumbnailUrl?.takeIf { it.isNotBlank() }
                }
            listOfNotNull(primary)
        }

    val effectiveSongCount =
        currentPlaylist?.let { loaded ->
            if (loaded.songCount == 0 && loaded.playlist.remoteSongCount != null) {
                loaded.playlist.remoteSongCount
            } else {
                loaded.songCount
            }
        } ?: songs.size
    val subtitle =
        currentPlaylist?.let {
            val playlistLabel = stringResource(R.string.vibra_detail_playlist)
            val countText =
                if (effectiveSongCount > 0) {
                    pluralStringResource(R.plurals.n_song, effectiveSongCount, effectiveSongCount)
                } else {
                    null
                }
            val creator = if (editable) stringResource(R.string.vibra_by_you) else null
            listOfNotNull(playlistLabel, creator, countText).joinToString(" · ")
        }

    val footerSummary = rememberDetailSummaryText(songCount = effectiveSongCount, totalDurationSeconds = playlistLength.toLong())
    val isBookmarked = currentPlaylist?.playlist?.bookmarkedAt != null

    val editLabel = stringResource(R.string.edit)
    val saveLabel = stringResource(if (isBookmarked) R.string.vibra_detail_saved else R.string.save)
    val trailingAction =
        currentPlaylist?.let { loaded ->
            if (editable) {
                MediaDetailHeroAction(
                    label = editLabel,
                    icon = VibraIcons.GalleryEdit,
                    onClick = { showEditDialog = true },
                )
            } else {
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
                                                libraryActions.togglePlaylist(loaded.playlist)
                                            },
                                            shapes = ButtonDefaults.shapes(),
                                        ) {
                                            Text(text = stringResource(R.string.remove_from_library))
                                        }
                                    },
                                ) {
                                    Text(
                                        text = stringResource(R.string.remove_from_library_confirm, loaded.playlist.name),
                                        style = MaterialTheme.typography.bodyLarge,
                                    )
                                }
                            }
                        } else {
                            libraryActions.togglePlaylist(loaded.playlist)
                        }
                    },
                )
            }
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
                    },
                    focusRequester = focusRequester,
                )

            selection ->
                MediaDetailTopBarMode.Selection(
                    selectedCount = selectedPlaylistSongs.size,
                    allSelected = filteredSongs.isNotEmpty() && selectedPlaylistSongs.size == filteredSongs.size,
                    onClose = { selection = false },
                    onToggleSelectAll = {
                        selectedSongMapIds =
                            if (selectedPlaylistSongs.size == filteredSongs.size) emptySet() else visibleSongMapIds
                    },
                    onMenuClick = {
                        menuState.show {
                            SelectionSongMenu(
                                songSelection = selectedPlaylistSongs.map { it.song },
                                songPosition = selectedPlaylistSongs.map { it.map },
                                onDismiss = menuState::dismiss,
                                clearAction = {
                                    selection = false
                                    selectedSongMapIds = emptySet()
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
        artworkUrls = artworkUrls,
        listState = lazyListState,
        onBack = { navController.navigateUp() },
        onBackLongClick = { navController.backToMain() },
        subtitle = subtitle,
        fallbackIcon = R.drawable.queue_music,
        onPlay =
            if (currentPlaylist == null || songs.isEmpty()) {
                null
            } else {
                {
                    playerConnection.playQueue(
                        ListQueue(
                            title = currentPlaylist.playlist.name,
                            items = songs.lazyMediaItems { metadataOf(it.song) },
                        ),
                    )
                }
            },
        onShuffle =
            if (currentPlaylist == null || songs.isEmpty()) {
                null
            } else {
                {
                    playerConnection.playQueue(
                        ListQueue(
                            title = currentPlaylist.playlist.name,
                            items = songs.shuffled().lazyMediaItems { metadataOf(it.song) },
                        ),
                    )
                }
            },
        trailingHeroAction = trailingAction,
        onMoreClick =
            currentPlaylist?.let { loaded ->
                {
                    menuState.show {
                        PlaylistMenu(
                            playlist = loaded,
                            coroutineScope = coroutineScope,
                            onDismiss = menuState::dismiss,
                            onChangeCover =
                                if (loaded.playlist.isEditable == true && coverState !is PlaylistCoverState.Loading) {
                                    {
                                        menuState.dismiss()
                                        pickCoverLauncher.launch(arrayOf("image/*"))
                                    }
                                } else {
                                    null
                                },
                            onRemoveCover =
                                if (loaded.playlist.hasCustomCover && coverState !is PlaylistCoverState.Loading) {
                                    {
                                        menuState.dismiss()
                                        viewModel.removeCover()
                                    }
                                } else {
                                    null
                                },
                            onSearch = if (songs.isNotEmpty()) ({ isSearching = true }) else null,
                            onSort = if (songs.isNotEmpty()) ({ showSortDialog = true }) else null,
                            onSelectSongs =
                                if (songs.isNotEmpty()) {
                                    {
                                        selectedSongMapIds = emptySet()
                                        selection = true
                                    }
                                } else {
                                    null
                                },
                        )
                    }
                }
            },
        topBarMode = topBarMode,
        isLoading = isLoading,
        showHero = currentPlaylist != null || openingPreview != null,
        isRefreshing = isRefreshing,
        onRefresh = viewModel::refresh,
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.windowInsetsPadding(LocalPlayerAwareWindowInsets.current.union(WindowInsets.ime)),
            )
        },
    ) {
        if (hasSyncBanner) {
            syncState?.let { status ->
                item(key = "playlist-sync-status") {
                    val confirmCreation = status.state == app.vibra.library.PlaylistSyncState.ConfirmCreation
                    VibraGlassCard(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text =
                                    stringResource(
                                        if (confirmCreation) R.string.vibra_playlist_sync_unconfirmed
                                        else R.string.vibra_playlist_sync_add_unconfirmed,
                                    ),
                                style = MaterialTheme.typography.bodySmall,
                                color = VibraNoir.Accent,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { confirmSyncRepeat = status }) {
                                Text(stringResource(R.string.retry), color = VibraNoir.Accent)
                            }
                        }
                    }
                }
            }
        }

        if (currentPlaylist == null) {
            item(key = "playlist_skeleton") {
                VibraMediaDetailSkeleton(
                    isAlbum = false,
                    showHeroPlaceholder = openingPreview == null,
                )
            }
        } else if (currentPlaylist.songCount == 0 && currentPlaylist.playlist.remoteSongCount == 0) {
            item(key = "playlist_empty") {
                EmptyPlaceholder(
                    icon = R.drawable.music_note,
                    text = stringResource(R.string.playlist_is_empty),
                )
            }
        } else {
            val activeList = if (isSearching || selection) filteredSongs else mutableSongs
            val count = activeList.size

            if (activeList.isEmpty() && isSearching) {
                item(key = "playlist_search_empty") {
                    EmptyPlaceholder(
                        icon = R.drawable.search,
                        text = stringResource(R.string.no_results_found),
                    )
                }
            } else if (!isReorderingEnabled && !isSwipeToDeleteEnabled && count <= UnifiedGlassTracklistThreshold) {
                item(key = "local_playlist_card") {
                    VibraTracklistGlassCard {
                        activeList.forEach { song ->
                            VibraDetailTrackRowContent(
                                title = song.song.song.title,
                                subtitle = song.song.artists.joinToString { it.name },
                                leading = DetailTrackLeading.Thumbnail(song.song.song.thumbnailUrl),
                                songId = song.song.id,
                                durationText = VibraMediaDetailFormat.formatTrackDuration(song.song.song.duration),
                                isExplicit = song.song.song.explicit,
                                isActive = song.song.id == mediaMetadata?.id,
                                isPlaying = isPlaying,
                                isSelectionMode = selection,
                                isSelected = song.map.id in selectedSongMapIds,
                                onClick = {
                                    if (!selection) {
                                        if (song.song.id == mediaMetadata?.id) {
                                            playerConnection.player.togglePlayPause()
                                        } else {
                                            playerConnection.playQueue(
                                                ListQueue(
                                                    title = currentPlaylist.playlist.name,
                                                    items = songs.lazyMediaItems { metadataOf(it.song) },
                                                    startIndex = songs.indexOfFirst { it.map.id == song.map.id }.coerceAtLeast(0),
                                                ),
                                            )
                                        }
                                    } else {
                                        selectedSongMapIds =
                                            if (song.map.id in selectedSongMapIds) {
                                                selectedSongMapIds - song.map.id
                                            } else {
                                                selectedSongMapIds + song.map.id
                                            }
                                    }
                                },
                                onLongClick = {
                                    if (selection) {
                                        selectedSongMapIds =
                                            if (song.map.id in selectedSongMapIds) {
                                                selectedSongMapIds - song.map.id
                                            } else {
                                                selectedSongMapIds + song.map.id
                                            }
                                    } else {
                                        menuState.show {
                                            SongMenu(
                                                originalSong = song.song,
                                                playlistSong = song,
                                                playlistBrowseId = currentPlaylist.playlist.browseId,
                                                onChangeSource =
                                                    if (canChangeSongSource) {
                                                        {
                                                            sourceChangeTarget = song
                                                            sourceChangeSaving = false
                                                        }
                                                    } else {
                                                        null
                                                    },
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

                if (!isSearching && footerSummary.isNotBlank()) {
                    item(key = "playlist_footer") {
                        VibraMediaDetailFooter(text = footerSummary)
                    }
                }
            } else {
                vibraGlassItems(
                    items = activeList,
                    key = { _, song -> song.map.id },
                    contentType = { _, _ -> "vibra_playlist_song" },
                ) { index, song, position ->
                    ReorderableItem(
                        state = reorderableState,
                        key = song.map.id,
                    ) { isDragging ->
                        val currentItem by rememberUpdatedState(song)

                        fun deleteFromPlaylist() {
                            val map = currentItem.map
                            viewModel.viewModelScope.launch {
                                libraryActions
                                    .removePlaylistSongs(map.playlistId, entryIds = setOf(map.id))
                                    .onFailure {
                                        snackbarHostState.showSnackbar(resources.getString(R.string.error_unknown))
                                    }
                            }
                        }

                        val playSong: () -> Unit = {
                            if (song.song.id == mediaMetadata?.id) {
                                playerConnection.player.togglePlayPause()
                            } else {
                                playerConnection.playQueue(
                                    ListQueue(
                                        title = currentPlaylist.playlist.name,
                                        items = songs.lazyMediaItems { metadataOf(it.song) },
                                        startIndex = songs.indexOfFirst { it.map.id == song.map.id }.coerceAtLeast(0),
                                    ),
                                )
                            }
                        }

                        val rowContent: @Composable () -> Unit = {
                            Box(
                                Modifier.reorderWobble(
                                    active = reorderableState.isAnyItemDragging && !isDragging,
                                    seed = index,
                                ),
                            ) {
                                VibraDetailTrackRow(
                                    title = song.song.song.title,
                                    subtitle = song.song.artists.joinToString { it.name },
                                    leading = DetailTrackLeading.Thumbnail(song.song.song.thumbnailUrl),
                                    position = position,
                                    songId = song.song.id,
                                    durationText = VibraMediaDetailFormat.formatTrackDuration(song.song.song.duration),
                                    isExplicit = song.song.song.explicit,
                                    isActive = song.song.id == mediaMetadata?.id,
                                    isPlaying = isPlaying,
                                    isSelectionMode = selection,
                                    isSelected = song.map.id in selectedSongMapIds,
                                    onClick = {
                                        if (!selection) {
                                            playSong()
                                        } else {
                                            selectedSongMapIds =
                                                if (song.map.id in selectedSongMapIds) {
                                                    selectedSongMapIds - song.map.id
                                                } else {
                                                    selectedSongMapIds + song.map.id
                                                }
                                        }
                                    },
                                    onLongClick = {
                                        if (selection) {
                                            selectedSongMapIds =
                                                if (song.map.id in selectedSongMapIds) {
                                                    selectedSongMapIds - song.map.id
                                                } else {
                                                    selectedSongMapIds + song.map.id
                                                }
                                        } else {
                                            menuState.show {
                                                SongMenu(
                                                    originalSong = song.song,
                                                    playlistSong = song,
                                                    playlistBrowseId = currentPlaylist.playlist.browseId,
                                                    onChangeSource =
                                                        if (canChangeSongSource) {
                                                            {
                                                                sourceChangeTarget = song
                                                                sourceChangeSaving = false
                                                            }
                                                        } else {
                                                            null
                                                        },
                                                    navController = navController,
                                                    onDismiss = menuState::dismiss,
                                                )
                                            }
                                        }
                                    },
                                )

                                // Drag handle sits over the 44 dp thumbnail (7 dp outer + 10 dp inner inset)
                                if (isReorderingEnabled) {
                                    Box(
                                        Modifier
                                            .align(Alignment.CenterStart)
                                            .padding(start = 17.dp)
                                            .size(44.dp)
                                            .clickable(onClick = playSong)
                                            .longPressDraggableHandle(onDragStarted = { reorderHaptics.longPress() }),
                                    )
                                }
                            }
                        }

                        if (isSwipeToDeleteEnabled) {
                            val dismissBoxState =
                                rememberSwipeToDismissBoxState(
                                    positionalThreshold = { totalDistance -> totalDistance },
                                    confirmValueChange = { targetValue ->
                                        targetValue == SwipeToDismissBoxValue.Settled || !lazyListState.isScrollInProgress
                                    },
                                )
                            var processedDismiss by remember { mutableStateOf(false) }
                            LaunchedEffect(dismissBoxState.currentValue) {
                                val dv = dismissBoxState.currentValue
                                if (!processedDismiss &&
                                    (dv == SwipeToDismissBoxValue.StartToEnd || dv == SwipeToDismissBoxValue.EndToStart)
                                ) {
                                    processedDismiss = true
                                    deleteFromPlaylist()
                                }
                                if (dv == SwipeToDismissBoxValue.Settled) {
                                    processedDismiss = false
                                }
                            }
                            SwipeToDismissBox(
                                state = dismissBoxState,
                                backgroundContent = {},
                            ) {
                                rowContent()
                            }
                        } else {
                            rowContent()
                        }
                    }
                }

                if (!isSearching && footerSummary.isNotBlank()) {
                    item(key = "playlist_footer") {
                        VibraMediaDetailFooter(text = footerSummary)
                    }
                }
            }
        }

        // Recommended Section (matches scrolled Playlist reference 1:1)
        if (!selection && !isSearching && currentPlaylist != null) {
            item(key = "playlist_recommended") {
                PlaylistSuggestionsSection(
                    modifier = Modifier.padding(top = 12.dp, bottom = 8.dp),
                )
            }
        }
    }
}
