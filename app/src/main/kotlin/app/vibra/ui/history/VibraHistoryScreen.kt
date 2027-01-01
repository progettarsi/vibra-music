/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalFoundationApi::class)

package app.vibra.ui.history

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.playback.lazyMediaItems
import app.vibra.playback.metadataOf
import app.vibra.ui.components.EdgePosition
import app.vibra.ui.components.LocalVibraHazeState
import app.vibra.ui.components.LocalVibraSharedBlur
import app.vibra.ui.components.ProvideVibraBlurStack
import app.vibra.ui.components.VibraBlurRegion
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.VibraChip
import app.vibra.ui.components.VibraCollapsibleGlassPillButton
import app.vibra.ui.components.VibraEdgeFade
import app.vibra.ui.components.VibraGlassIconButton
import app.vibra.ui.components.VibraGlassPillButton
import app.vibra.ui.components.VibraGlassRole
import app.vibra.ui.components.VibraGlyphButton
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.components.VibraMarquee
import app.vibra.ui.components.VibraPrimaryWhiteButton
import app.vibra.ui.components.rememberQuantizedEdgeBlur
import app.vibra.ui.components.rememberScreenHazeSource
import app.vibra.ui.components.rememberVibraCollapsibleHeaderState
import app.vibra.ui.components.rememberVibraSharedBlurLayer
import app.vibra.ui.components.vibraCollapsibleHeaderPointerWatcher
import app.vibra.ui.components.vibraCollapsibleHeaderSpacer
import app.vibra.ui.components.vibraGlassSurface
import app.vibra.ui.components.vibraSharedBlurSource
import app.vibra.ui.detail.DetailTrackLeading
import app.vibra.ui.detail.VibraDetailTrackRowContent
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.LiquidSpeed
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.settings.VibraSettingsTokens
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraShapes
import app.vibra.ui.theme.VibraTheme
import app.vibra.ui.theme.resolveContentGlassColor
import app.vibra.ui.theme.resolveContentGlassStroke
import dev.chrisbanes.haze.hazeSource
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.HistorySource
import moe.rukamori.archivetune.constants.InnerTubeCookieKey
import moe.rukamori.archivetune.db.entities.EventWithSong
import moe.rukamori.archivetune.extensions.metadata
import moe.rukamori.archivetune.extensions.toMediaItem
import moe.rukamori.archivetune.extensions.togglePlayPause
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.pages.HistoryPage
import moe.rukamori.archivetune.innertube.utils.hasYouTubeLoginCookie
import moe.rukamori.archivetune.models.toMediaMetadata
import moe.rukamori.archivetune.playback.queues.ListQueue
import moe.rukamori.archivetune.playback.queues.YouTubeQueue
import moe.rukamori.archivetune.ui.component.LocalMenuState
import moe.rukamori.archivetune.ui.menu.SelectionMediaMetadataMenu
import moe.rukamori.archivetune.ui.menu.SongMenu
import moe.rukamori.archivetune.ui.menu.YouTubeSongMenu
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.utils.makeTimeString
import moe.rukamori.archivetune.utils.rememberPreference
import moe.rukamori.archivetune.viewmodels.DateAgo
import moe.rukamori.archivetune.viewmodels.HistoryViewModel
import moe.rukamori.archivetune.viewmodels.RemoteHistoryUiState

private const val HISTORY_LOAD_MORE_THRESHOLD = 12
private val HistoryCompactHeaderHeight = 70.dp
private val HistoryExpandedHeroHeight = 134.dp
private val HistoryHeroMorphDistance = HistoryExpandedHeroHeight - HistoryCompactHeaderHeight

@Composable
fun VibraHistoryScreen(
    navController: NavController,
    modifier: Modifier = Modifier,
    viewModel: HistoryViewModel = hiltViewModel(),
) {
    val resources = LocalResources.current
    val focusManager = LocalFocusManager.current
    val menuState = LocalMenuState.current
    val haptic = rememberVibraHaptics()
    val playerConnection = LocalPlayerConnection.current ?: return
    val isPlaying by playerConnection.isPlaying.collectAsStateWithLifecycle()
    val mediaMetadata by playerConnection.mediaMetadata.collectAsStateWithLifecycle()

    val historySource by viewModel.historySource.collectAsStateWithLifecycle()
    val events by viewModel.events.collectAsStateWithLifecycle()
    val isLoadingMoreEvents by viewModel.isLoadingMoreEvents.collectAsStateWithLifecycle()
    val canLoadMoreEvents by viewModel.canLoadMoreEvents.collectAsStateWithLifecycle()
    val remoteHistoryState by viewModel.remoteHistoryState.collectAsStateWithLifecycle()

    val innerTubeCookie by rememberPreference(InnerTubeCookieKey, "")
    val isLoggedIn = remember(innerTubeCookie) { hasYouTubeLoginCookie(innerTubeCookie) }

    var isSearching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    var selectedEventIds by rememberSaveable { mutableStateOf(emptyList<Long>()) }

    val focusRequester = remember { FocusRequester() }
    val localListState = rememberLazyListState()
    val remoteListState = rememberLazyListState()

    val searchQuery = query.text.trim()
    val showSearchBar = isSearching || searchQuery.isNotBlank()
    val selectedEventIdSet by remember(selectedEventIds) { derivedStateOf { selectedEventIds.toSet() } }

    val localHistoryState by produceState(
        initialValue =
            if (events.isEmpty() || searchQuery.isNotBlank()) {
                LocalHistoryFilteredState.EMPTY
            } else {
                buildLocalHistoryState(events)
            },
        events,
        searchQuery,
    ) {
        value =
            withContext(Dispatchers.Default) {
                buildLocalHistoryState(filterLocalEvents(events, searchQuery))
            }
    }
    val filteredEvents = localHistoryState.filteredEvents
    val localVisibleEvents = localHistoryState.visibleEvents
    val localVisibleEventIds = localHistoryState.visibleEventIds
    val localVisibleEventIdSet = localHistoryState.visibleEventIdSet
    val selectedSongs = remember(localVisibleEvents, selectedEventIdSet) {
        localVisibleEvents.filter { it.event.id in selectedEventIdSet }
    }
    val selectedHistoryEventIds = remember(selectedSongs) { selectedSongs.map { it.event.id } }
    val selectionCount = selectedSongs.size

    val filteredRemoteSections =
        remember(remoteHistoryState, searchQuery) {
            when (val state = remoteHistoryState) {
                is RemoteHistoryUiState.Success ->
                    filterRemoteSections(state.page.sections.orEmpty(), searchQuery)
                else -> emptyList()
            }
        }
    val remoteVisibleSongs = remember(filteredRemoteSections) { filteredRemoteSections.flatMap { it.songs } }
    val availableSources =
        remember(isLoggedIn) {
            if (isLoggedIn) listOf(HistorySource.LOCAL, HistorySource.REMOTE) else listOf(HistorySource.LOCAL)
        }
    val activeListState = if (historySource == HistorySource.REMOTE) remoteListState else localListState
    val currentVisibleCount =
        if (historySource == HistorySource.REMOTE) remoteVisibleSongs.size else localVisibleEvents.size

    val clearSelection = remember { { selectedEventIds = emptyList() } }
    val resetSearch =
        remember(focusManager) {
            {
                isSearching = false
                query = TextFieldValue()
                focusManager.clearFocus()
            }
        }

    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM") }
    val dateAgoToString: (DateAgo) -> String =
        remember(resources, dateFormatter) {
            { dateAgo ->
                when (dateAgo) {
                    DateAgo.Today -> resources.getString(R.string.today)
                    DateAgo.Yesterday -> resources.getString(R.string.yesterday)
                    DateAgo.ThisWeek -> resources.getString(R.string.this_week)
                    DateAgo.LastWeek -> resources.getString(R.string.last_week)
                    is DateAgo.Other -> dateAgo.date.format(dateFormatter)
                }
            }
        }

    LaunchedEffect(isSearching) {
        if (isSearching) focusRequester.requestFocus()
    }

    LaunchedEffect(historySource, isLoggedIn) {
        if (!isLoggedIn && historySource == HistorySource.REMOTE) {
            viewModel.historySource.value = HistorySource.LOCAL
        }
        if (historySource != HistorySource.LOCAL && selectedEventIds.isNotEmpty()) {
            selectedEventIds = emptyList()
        }
    }

    LaunchedEffect(localVisibleEventIds) {
        if (selectedEventIds.any { it !in localVisibleEventIdSet }) {
            selectedEventIds = selectedEventIds.filter(localVisibleEventIdSet::contains)
        }
    }

    // Prefetch remote history silently once screen opens while logged in.
    LaunchedEffect("prefetch", isLoggedIn) {
        if (!isLoggedIn) return@LaunchedEffect
        if (viewModel.remoteHistoryState.value is RemoteHistoryUiState.Success) return@LaunchedEffect
        delay(1_000)
        viewModel.fetchRemoteHistorySilent()
    }

    // Retry silent sync with backoff when playback sync fires.
    LaunchedEffect("sync", isLoggedIn) {
        YouTube.historySyncEvent.collect {
            if (!isLoggedIn) return@collect
            repeat(3) { attempt ->
                delay(3_000L * (attempt + 1))
                viewModel.fetchRemoteHistorySilent()
                if (viewModel.remoteHistoryState.value is RemoteHistoryUiState.Success) return@collect
            }
        }
    }

    // Local infinite scroll pagination trigger.
    LaunchedEffect(localListState, canLoadMoreEvents, historySource) {
        if (historySource != HistorySource.LOCAL) return@LaunchedEffect
        snapshotFlow {
            val layoutInfo = localListState.layoutInfo
            val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            canLoadMoreEvents && lastVisible >= layoutInfo.totalItemsCount - HISTORY_LOAD_MORE_THRESHOLD
        }.collect { shouldLoadMore ->
            if (shouldLoadMore) viewModel.loadMoreEvents()
        }
    }

    BackHandler(enabled = showSearchBar, onBack = resetSearch)
    BackHandler(enabled = selectionCount > 0 && !showSearchBar, onBack = clearSelection)

    val colors = VibraTheme.colors
    val hazeState = rememberScreenHazeSource()
    val topBlur = rememberVibraSharedBlurLayer("HistoryTop", region = VibraBlurRegion.TopStrip(200.dp), minCaptureIntervalMs = 32L)
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottomInset =
        LocalPlayerAwareWindowInsets.current
            .union(WindowInsets.ime)
            .only(WindowInsetsSides.Bottom)
            .asPaddingValues()
            .calculateBottomPadding()

    val isNormalMode = !showSearchBar && selectionCount == 0
    val headerState =
        rememberVibraCollapsibleHeaderState(
            listState = activeListState,
            morphDistance = HistoryHeroMorphDistance,
            enabled = isNormalMode,
        )
    val scrollProgress =
        remember(headerState, isNormalMode) {
            { if (isNormalMode) headerState.progress.coerceIn(0f, 1f) else 1f }
        }

    val dockBottomPadding = LocalPlayerAwareWindowInsets.current.asPaddingValues().calculateBottomPadding()
    val onPlayAll: () -> Unit = {
        val historyTitle = resources.getString(R.string.history)
        if (historySource == HistorySource.REMOTE) {
            if (remoteVisibleSongs.isNotEmpty()) {
                playerConnection.playQueue(
                    ListQueue(
                        title = historyTitle,
                        items = remoteVisibleSongs.lazyMediaItems { metadataOf(it) },
                        startIndex = 0,
                    ),
                )
            }
        } else if (localVisibleEvents.isNotEmpty()) {
            playerConnection.playQueue(
                ListQueue(
                    title = historyTitle,
                    items = localVisibleEvents.lazyMediaItems { metadataOf(it.song) },
                    startIndex = 0,
                ),
            )
        }
    }

    val onShuffleAll: () -> Unit = {
        val historyTitle = resources.getString(R.string.history)
        if (historySource == HistorySource.REMOTE) {
            if (remoteVisibleSongs.isNotEmpty()) {
                playerConnection.playQueue(
                    ListQueue(
                        title = historyTitle,
                        items = remoteVisibleSongs.shuffled().lazyMediaItems { metadataOf(it) },
                    ),
                )
            }
        } else if (localVisibleEvents.isNotEmpty()) {
            playerConnection.playQueue(
                ListQueue(
                    title = historyTitle,
                    items = localVisibleEvents.shuffled().lazyMediaItems { metadataOf(it.song) },
                ),
            )
        }
    }

    val onSourceChange: (HistorySource) -> Unit = { newSource ->
        if (newSource != historySource) {
            viewModel.historySource.value = newSource
            if (newSource == HistorySource.REMOTE) {
                when (remoteHistoryState) {
                    is RemoteHistoryUiState.Error -> viewModel.fetchRemoteHistory()
                    is RemoteHistoryUiState.Empty -> viewModel.enqueueSilentFetch()
                    else -> Unit
                }
            }
        }
    }

    val titleText = stringResource(R.string.history)

    // Floating Local / Remote filter chips above the Dock (matches Profile/Library above-dock chips).
    val bottomScrimOverlayHost = app.vibra.ui.shell.LocalBottomScrimOverlayHost.current
    val pageFlight = app.vibra.ui.shell.LocalPageFlight.current
    val latestDockBottomPadding by rememberUpdatedState(dockBottomPadding)
    val latestAvailableSources by rememberUpdatedState(availableSources)
    val latestHistorySource by rememberUpdatedState(historySource)
    val latestOnSourceChange by rememberUpdatedState(onSourceChange)
    val latestShowSourceChips by rememberUpdatedState(availableSources.size > 1 && selectionCount == 0)

    if (bottomScrimOverlayHost != null) {
        DisposableEffect(bottomScrimOverlayHost, pageFlight) {
            bottomScrimOverlayHost.set("history", pageFlight) { interactive ->
                if (latestShowSourceChips) {
                    HistoryFloatingSourceBar(
                        availableSources = latestAvailableSources,
                        currentSource = latestHistorySource,
                        onSourceChange = { source -> if (interactive) latestOnSourceChange(source) },
                        modifier =
                            Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(bottom = (latestDockBottomPadding + 6.dp).coerceAtLeast(18.dp)),
                    )
                }
            }
            onDispose { bottomScrimOverlayHost.clear("history", pageFlight) }
        }
    }

    CompositionLocalProvider(LocalVibraHazeState provides hazeState) {
        BoxWithConstraints(
            modifier =
                modifier
                    .fillMaxSize()
                    .background(colors.back)
                    .vibraCollapsibleHeaderPointerWatcher(headerState),
        ) {
            val viewportWidth = maxWidth

            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .vibraSharedBlurSource(topBlur)
                        .hazeSource(hazeState, zIndex = 1f),
            ) {
                HistoryTopAmbientGlow(
                    statusTop = statusTop,
                    scrollProgress = scrollProgress,
                    modifier = Modifier.align(Alignment.TopCenter),
                )

                val sourceFadeSpec = Liquid.effects<Float>(LiquidSpeed.Fast)
                val sourceTransitionSpec =
                    remember(sourceFadeSpec) {
                        fadeIn(sourceFadeSpec) togetherWith fadeOut(sourceFadeSpec)
                    }

                AnimatedContent(
                    targetState = historySource,
                    transitionSpec = { sourceTransitionSpec },
                    label = "historySourceFeed",
                ) { source ->
                    val feedListState = if (source == HistorySource.REMOTE) remoteListState else localListState
                    LazyColumn(
                        state = feedListState,
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .nestedScroll(headerState.nestedScrollConnection),
                        contentPadding =
                            PaddingValues(
                                start = VibraDimens.Gutter,
                                end = VibraDimens.Gutter,
                                top = statusTop,
                                bottom = bottomInset + if (availableSources.size > 1) 96.dp else 28.dp,
                            ),
                    ) {
                        item(key = "history_header_spacer", contentType = "history_spacer") {
                            if (isNormalMode) {
                                Spacer(
                                    Modifier
                                        .fillMaxWidth()
                                        .vibraCollapsibleHeaderSpacer(
                                            state = headerState,
                                            compactHeight = HistoryCompactHeaderHeight,
                                            morphDistance = HistoryHeroMorphDistance,
                                        ),
                                )
                            } else {
                                Spacer(Modifier.fillMaxWidth().height(HistoryCompactHeaderHeight + 8.dp))
                            }
                        }

                        if (!showSearchBar && selectionCount == 0) {
                            item(key = "history_hero_controls", contentType = "history_controls") {
                                HistoryHeroControls(
                                    visibleSongCount = currentVisibleCount,
                                    currentSource = source,
                                    onPlayClick = onPlayAll,
                                    onShuffleClick = onShuffleAll,
                                    modifier = Modifier.padding(bottom = 16.dp),
                                )
                            }
                        }

                        when (source) {
                            HistorySource.LOCAL -> {
                                localHistoryItems(
                                    filteredEvents = filteredEvents,
                                    visibleEvents = localVisibleEvents,
                                    isLoadingMore = isLoadingMoreEvents,
                                    canLoadMore = canLoadMoreEvents,
                                    isSearchActive = searchQuery.isNotBlank(),
                                    selectedEventIds = selectedEventIdSet,
                                    isPlaying = isPlaying,
                                    activeMediaId = mediaMetadata?.id,
                                    dateAgoToString = dateAgoToString,
                                    onToggleSelection = { eventId ->
                                        selectedEventIds =
                                            if (eventId in selectedEventIdSet) {
                                                selectedEventIds - eventId
                                            } else {
                                                selectedEventIds + eventId
                                            }
                                    },
                                    onStartSelection = { eventId ->
                                        haptic.longPress()
                                        if (eventId !in selectedEventIdSet) {
                                            selectedEventIds = selectedEventIds + eventId
                                        }
                                    },
                                    onSongMenu = { event ->
                                        menuState.show {
                                            SongMenu(
                                                originalSong = event.song,
                                                event = event.event,
                                                navController = navController,
                                                onDismiss = menuState::dismiss,
                                            )
                                        }
                                    },
                                    onSongClick = { dateAgo, songsForDate, index, event ->
                                        if (event.song.id == mediaMetadata?.id) {
                                            playerConnection.player.togglePlayPause()
                                        } else {
                                            playerConnection.playQueue(
                                                ListQueue(
                                                    title = dateAgoToString(dateAgo),
                                                    items = songsForDate.lazyMediaItems { metadataOf(it.song) },
                                                    startIndex = index,
                                                ),
                                            )
                                        }
                                    },
                                )
                            }

                            HistorySource.REMOTE -> {
                                remoteHistoryItems(
                                    remoteHistoryState = remoteHistoryState,
                                    filteredSections = filteredRemoteSections,
                                    isPlaying = isPlaying,
                                    activeMediaId = mediaMetadata?.id,
                                    onRetry = viewModel::fetchRemoteHistory,
                                    onSongMenu = { song ->
                                        menuState.show {
                                            YouTubeSongMenu(
                                                song = song,
                                                navController = navController,
                                                onDismiss = menuState::dismiss,
                                            )
                                        }
                                    },
                                    onSongClick = { song ->
                                        if (song.id == mediaMetadata?.id) {
                                            playerConnection.player.togglePlayPause()
                                        } else {
                                            playerConnection.playQueue(
                                                YouTubeQueue.radio(song.toMediaMetadata()),
                                            )
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }

            CompositionLocalProvider(LocalVibraSharedBlur provides topBlur) {
                HistoryTopBarOverlay(
                    viewportWidth = viewportWidth,
                    statusTop = statusTop,
                    title = titleText,
                    showSearchBar = showSearchBar,
                    query = query,
                    onQueryChange = { query = it },
                    onClearSearch = { query = TextFieldValue() },
                    onCloseSearch = resetSearch,
                    onSearchSubmit = { focusManager.clearFocus() },
                    focusRequester = focusRequester,
                    selectionCount = selectionCount,
                    allSelected = localVisibleEvents.isNotEmpty() && selectionCount == localVisibleEvents.size,
                    onClearSelection = clearSelection,
                    onToggleSelectAll = {
                        selectedEventIds =
                            if (selectionCount == localVisibleEvents.size) {
                                emptyList()
                            } else {
                                localVisibleEvents.map { it.event.id }
                            }
                    },
                    onSelectionMenu = {
                        menuState.show {
                            SelectionMediaMetadataMenu(
                                songSelection = selectedSongs.map { it.song.toMediaItem().metadata!! },
                                onDismiss = menuState::dismiss,
                                clearAction = clearSelection,
                                currentItems = emptyList(),
                                onRemoveFromHistory = {
                                    viewModel.removeEventsFromHistory(selectedHistoryEventIds)
                                },
                            )
                        }
                    },
                    scrollProgress = scrollProgress,
                    onBack = { navController.navigateUp() },
                    onBackLongClick = { navController.backToMain() },
                    onOpenSearch = { isSearching = true },
                    onExpandToHero = { headerState.expandToHero() },
                    modifier =
                        Modifier
                            .align(Alignment.TopCenter)
                            .zIndex(2f),
                )
            }
        }
    }
}

private fun LazyListScope.localHistoryItems(
    filteredEvents: Map<DateAgo, List<EventWithSong>>,
    visibleEvents: List<EventWithSong>,
    isLoadingMore: Boolean,
    canLoadMore: Boolean,
    isSearchActive: Boolean,
    selectedEventIds: Set<Long>,
    isPlaying: Boolean,
    activeMediaId: String?,
    dateAgoToString: (DateAgo) -> String,
    onToggleSelection: (Long) -> Unit,
    onStartSelection: (Long) -> Unit,
    onSongMenu: (EventWithSong) -> Unit,
    onSongClick: (DateAgo, List<EventWithSong>, Int, EventWithSong) -> Unit,
) {
    val isSelectionMode = selectedEventIds.isNotEmpty()

    if (visibleEvents.isEmpty() && isLoadingMore) {
        item(key = "local_history_initial_loading", contentType = "history_state") {
            HistoryLoadingBlock()
        }
        return
    }

    if (visibleEvents.isEmpty()) {
        item(key = "local_history_empty", contentType = "history_state") {
            HistoryStateCard(
                icon = if (isSearchActive) VibraIcons.Search else VibraIcons.History,
                title =
                    stringResource(
                        if (isSearchActive) R.string.history_no_results_title else R.string.history_local_empty_title,
                    ),
                description =
                    stringResource(
                        if (isSearchActive) R.string.history_no_results_desc else R.string.history_local_empty_desc,
                    ),
            )
        }
        return
    }

    filteredEvents.forEach { (dateAgo, songsForDate) ->
        item(key = "local_header_$dateAgo", contentType = "history_section_header") {
            HistorySectionHeader(
                title = dateAgoToString(dateAgo),
                songCount = songsForDate.size,
            )
        }

        itemsIndexed(
            items = songsForDate,
            key = { _, event -> event.event.id },
            contentType = { _, _ -> "local_history_song" },
        ) { index, event ->
            val isActive = event.song.id == activeMediaId
            val isSelected = event.event.id in selectedEventIds
            val subtitle =
                remember(event.song.artists, event.song.song.albumName) {
                    event.song.artists.joinToString(", ") { it.name }.ifBlank {
                        event.song.song.albumName.orEmpty()
                    }
                }
            val durationText =
                remember(event.song.song.duration) {
                    event.song.song.duration.takeIf { it > 0 }?.let { makeTimeString(it * 1_000L) }
                }

            VibraDetailTrackRowContent(
                title = event.song.song.title,
                subtitle = subtitle,
                leading = DetailTrackLeading.Thumbnail(artworkUrl = event.song.song.thumbnailUrl),
                songId = event.song.id,
                durationText = durationText,
                isExplicit = event.song.song.explicit,
                isLiked = event.song.song.liked,
                isActive = isActive,
                isPlaying = isPlaying,
                isSelectionMode = isSelectionMode,
                isSelected = isSelected,
                horizontalPadding = 6.dp,
                onClick = {
                    if (isSelectionMode) {
                        onToggleSelection(event.event.id)
                    } else {
                        onSongClick(dateAgo, songsForDate, index, event)
                    }
                },
                onLongClick = { onStartSelection(event.event.id) },
                trailingContent =
                    if (!isSelectionMode) {
                        {
                            if (!durationText.isNullOrBlank()) {
                                Text(
                                    text = durationText,
                                    style =
                                        MaterialTheme.typography.bodySmall.copy(
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            fontFeatureSettings = "tnum",
                                        ),
                                    color = VibraNoir.Secondary,
                                    maxLines = 1,
                                )
                            }
                            VibraGlyphButton(
                                icon = VibraIcons.MenuDotsVertical,
                                contentDescription = stringResource(R.string.vibra_more),
                                onClick = { onSongMenu(event) },
                                size = 36.dp,
                                iconSize = 18.dp,
                                tint = VibraNoir.Secondary,
                            )
                        }
                    } else {
                        null
                    },
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp)
                        .animateItem(
                            fadeInSpec = VibraMotion.listFadeIn(),
                            fadeOutSpec = VibraMotion.listFadeOut(),
                            placementSpec = VibraMotion.listPlacement(),
                        ),
            )
        }
    }

    if (canLoadMore) {
        item(key = "local_history_loading_more", contentType = "history_loading_more") {
            Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (isLoadingMore) {
                    VibraLoadingIndicator(contained = true)
                }
            }
        }
    }
}

private fun LazyListScope.remoteHistoryItems(
    remoteHistoryState: RemoteHistoryUiState,
    filteredSections: List<HistoryPage.HistorySection>,
    isPlaying: Boolean,
    activeMediaId: String?,
    onRetry: () -> Unit,
    onSongMenu: (SongItem) -> Unit,
    onSongClick: (SongItem) -> Unit,
) {
    when (remoteHistoryState) {
        RemoteHistoryUiState.Loading -> {
            item(key = "remote_history_loading", contentType = "history_state") {
                HistoryLoadingBlock(label = stringResource(R.string.history_remote_loading))
            }
        }

        RemoteHistoryUiState.Empty -> {
            item(key = "remote_history_empty", contentType = "history_state") {
                HistoryStateCard(
                    icon = VibraIcons.History,
                    title = stringResource(R.string.history_remote_empty_title),
                    description = stringResource(R.string.history_remote_empty_desc),
                )
            }
        }

        RemoteHistoryUiState.Error -> {
            item(key = "remote_history_error", contentType = "history_state") {
                HistoryStateCard(
                    icon = VibraIcons.History,
                    title = stringResource(R.string.history_remote_error_title),
                    description = stringResource(R.string.history_remote_error_desc),
                    actionLabel = stringResource(R.string.retry),
                    onActionClick = onRetry,
                )
            }
        }

        is RemoteHistoryUiState.Success -> {
            if (filteredSections.isEmpty()) {
                item(key = "remote_history_search_empty", contentType = "history_state") {
                    HistoryStateCard(
                        icon = VibraIcons.Search,
                        title = stringResource(R.string.history_no_results_title),
                        description = stringResource(R.string.history_no_results_desc),
                    )
                }
            } else {
                filteredSections.forEach { section ->
                    item(key = "remote_header_${section.title}", contentType = "history_section_header") {
                        HistorySectionHeader(
                            title = section.title,
                            songCount = section.songs.size,
                        )
                    }

                    itemsIndexed(
                        items = section.songs,
                        key = { index, song -> "${section.title}_${song.id}_$index" },
                        contentType = { _, _ -> "remote_history_song" },
                    ) { _, song ->
                        val isActive = song.id == activeMediaId
                        val subtitle =
                            remember(song.artists) {
                                song.artists.joinToString(", ") { it.name }
                            }
                        val durationText =
                            remember(song.duration) {
                                song.duration?.takeIf { it > 0 }?.let { makeTimeString(it * 1_000L) }
                            }

                        VibraDetailTrackRowContent(
                            title = song.title,
                            subtitle = subtitle,
                            leading = DetailTrackLeading.Thumbnail(artworkUrl = song.thumbnail),
                            songId = song.id,
                            durationText = durationText,
                            isExplicit = song.explicit,
                            isActive = isActive,
                            isPlaying = isPlaying,
                            horizontalPadding = 6.dp,
                            onClick = { onSongClick(song) },
                            onLongClick = { onSongMenu(song) },
                            trailingContent = {
                                if (!durationText.isNullOrBlank()) {
                                    Text(
                                        text = durationText,
                                        style =
                                            MaterialTheme.typography.bodySmall.copy(
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                fontFeatureSettings = "tnum",
                                            ),
                                        color = VibraNoir.Secondary,
                                        maxLines = 1,
                                    )
                                }
                                VibraGlyphButton(
                                    icon = VibraIcons.MenuDotsVertical,
                                    contentDescription = stringResource(R.string.vibra_more),
                                    onClick = { onSongMenu(song) },
                                    size = 36.dp,
                                    iconSize = 18.dp,
                                    tint = VibraNoir.Secondary,
                                )
                            },
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp)
                                    .animateItem(
                                        fadeInSpec = VibraMotion.listFadeIn(),
                                        fadeOutSpec = VibraMotion.listFadeOut(),
                                        placementSpec = VibraMotion.listPlacement(),
                                    ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryHeroControls(
    visibleSongCount: Int,
    currentSource: HistorySource,
    onPlayClick: () -> Unit,
    onShuffleClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text =
                if (visibleSongCount > 0) {
                    pluralStringResource(R.plurals.n_song, visibleSongCount, visibleSongCount)
                } else {
                    stringResource(
                        if (currentSource == HistorySource.LOCAL) {
                            R.string.history_local_summary
                        } else {
                            R.string.history_remote_summary
                        },
                    )
                },
            style = VibraSettingsTokens.RowSubtitleStyle,
            color = VibraTheme.colors.muted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        if (visibleSongCount > 0) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                VibraGlassPillButton(
                    text = stringResource(R.string.play),
                    icon = VibraIcons.Play,
                    onClick = onPlayClick,
                    height = 48.dp,
                    iconSize = 18.dp,
                    useRealBlur = false,
                    role = VibraGlassRole.Content,
                )
                VibraGlassIconButton(
                    icon = VibraIcons.Shuffle,
                    contentDescription = stringResource(R.string.shuffle),
                    onClick = onShuffleClick,
                    size = 48.dp,
                    iconSize = 20.dp,
                    useRealBlur = false,
                    role = VibraGlassRole.Content,
                )
            }
        }
    }
}

@Composable
private fun HistoryFloatingSourceBar(
    availableSources: List<HistorySource>,
    currentSource: HistorySource,
    onSourceChange: (HistorySource) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = VibraDimens.Gutter),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        availableSources.forEach { source ->
            VibraChip(
                label =
                    stringResource(
                        if (source == HistorySource.LOCAL) R.string.local_history else R.string.remote_history,
                    ),
                selected = source == currentSource,
                onClick = { onSourceChange(source) },
                modifier = Modifier.weight(1f),
                useRealBlur = true,
                useTickHaptic = true,
            )
        }
    }
}

@Composable
private fun HistorySectionHeader(
    title: String,
    songCount: Int,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(top = 18.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = title,
            style = VibraSettingsTokens.SectionHeaderStyle,
            color = VibraTheme.colors.muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        Text(
            text = pluralStringResource(R.plurals.n_song, songCount, songCount),
            style = VibraSettingsTokens.FooterNoteStyle,
            color = VibraTheme.colors.secondary,
            maxLines = 1,
        )
    }
}

@Composable
private fun HistoryLoadingBlock(
    label: String? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        VibraLoadingIndicator(contained = true)
        if (!label.isNullOrBlank()) {
            Text(
                text = label,
                style = VibraSettingsTokens.RowSubtitleStyle,
                color = VibraTheme.colors.muted,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun HistoryStateCard(
    icon: Int,
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
) {
    val colors = VibraTheme.colors
    val cardShape = VibraShapes.Large
    val cardBg = resolveContentGlassColor(colors.contentGlassFallback, Color.Unspecified)
    val cardStroke = resolveContentGlassStroke(colors.surfaceStroke, Color.Unspecified)

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(top = 16.dp)
                .clip(cardShape)
                .background(cardBg, cardShape)
                .then(if (cardStroke.alpha > 0f) Modifier.border(1.dp, cardStroke, cardShape) else Modifier)
                .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(colors.badgeFill),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(26.dp),
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = colors.accent,
            textAlign = TextAlign.Center,
        )
        Text(
            text = description,
            style = VibraSettingsTokens.RowSubtitleStyle,
            color = colors.muted,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 360.dp),
        )
        if (actionLabel != null && onActionClick != null) {
            Spacer(Modifier.height(4.dp))
            VibraPrimaryWhiteButton(
                text = actionLabel,
                onClick = onActionClick,
                height = 46.dp,
            )
        }
    }
}

@Composable
private fun HistoryTopAmbientGlow(
    statusTop: Dp,
    scrollProgress: () -> Float,
    modifier: Modifier = Modifier,
) {
    val glowColor = VibraTheme.colors.accent
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(statusTop + 260.dp)
                .clearAndSetSemantics {}
                .graphicsLayer {
                    val p = scrollProgress().coerceIn(0f, 1f)
                    alpha = 1f - p * 0.55f
                    translationY = -p * 24.dp.toPx()
                }.drawWithCache {
                    val radius = size.width * 0.82f
                    val center = Offset(size.width * 0.5f, statusTop.toPx() - size.width * 0.14f)
                    val brush =
                        if (radius > 0f) {
                            Brush.radialGradient(
                                0.00f to glowColor.copy(alpha = 0.10f),
                                0.40f to glowColor.copy(alpha = 0.045f),
                                0.75f to glowColor.copy(alpha = 0.014f),
                                1.00f to Color.Transparent,
                                center = center,
                                radius = radius,
                            )
                        } else {
                            null
                        }
                    onDrawBehind {
                        if (brush != null) drawCircle(brush = brush, radius = radius, center = center)
                    }
                },
    )
}

@Composable
private fun HistoryTopBarOverlay(
    viewportWidth: Dp,
    statusTop: Dp,
    title: String,
    showSearchBar: Boolean,
    query: TextFieldValue,
    onQueryChange: (TextFieldValue) -> Unit,
    onClearSearch: () -> Unit,
    onCloseSearch: () -> Unit,
    onSearchSubmit: () -> Unit,
    focusRequester: FocusRequester,
    selectionCount: Int,
    allSelected: Boolean,
    onClearSelection: () -> Unit,
    onToggleSelectAll: () -> Unit,
    onSelectionMenu: () -> Unit,
    scrollProgress: () -> Float,
    onBack: () -> Unit,
    onBackLongClick: () -> Unit,
    onOpenSearch: () -> Unit,
    onExpandToHero: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val topEdgeBlur = rememberQuantizedEdgeBlur(scrollProgress)

    Box(modifier = modifier.fillMaxWidth()) {
        VibraEdgeFade(
            edge = EdgePosition.Top,
            height = statusTop + VibraBlurTokens.TopEdgeFadeReach,
            visibilityAlpha = scrollProgress,
        )

        when {
            showSearchBar -> {
                ProvideVibraBlurStack(addedBlur = topEdgeBlur) {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(
                                    start = VibraDimens.Gutter,
                                    end = VibraDimens.Gutter,
                                    top = statusTop + 10.dp,
                                    bottom = 10.dp,
                                ).height(VibraDimens.TopBarButtonHeight),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        VibraGlassIconButton(
                            icon = VibraIcons.Back,
                            contentDescription = stringResource(R.string.vibra_back),
                            onClick = onCloseSearch,
                            size = VibraDimens.TopBarButtonHeight,
                            iconSize = 20.dp,
                            useRealBlur = true,
                        )
                        Row(
                            modifier =
                                Modifier
                                    .weight(1f)
                                    .height(VibraDimens.TopBarButtonHeight)
                                    .vibraGlassSurface(shape = CircleShape, blurRadius = VibraBlurTokens.SurfaceBlur)
                                    .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                painter = painterResource(VibraIcons.Search),
                                contentDescription = null,
                                tint = VibraNoir.Secondary,
                                modifier = Modifier.size(18.dp),
                            )
                            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                                if (query.text.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.search),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = VibraNoir.Secondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                BasicTextField(
                                    value = query,
                                    onValueChange = onQueryChange,
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = VibraNoir.Accent),
                                    cursorBrush = SolidColor(VibraNoir.Accent),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(onSearch = { onSearchSubmit() }),
                                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                                )
                            }
                            if (query.text.isNotEmpty()) {
                                VibraGlyphButton(
                                    icon = VibraIcons.Close,
                                    contentDescription = stringResource(R.string.vibra_clear_search),
                                    onClick = onClearSearch,
                                    size = 32.dp,
                                    iconSize = 16.dp,
                                    tint = VibraNoir.Muted,
                                )
                            }
                        }
                    }
                }
            }

            selectionCount > 0 -> {
                ProvideVibraBlurStack(addedBlur = topEdgeBlur) {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(
                                    start = VibraDimens.Gutter,
                                    end = VibraDimens.Gutter,
                                    top = statusTop + 10.dp,
                                    bottom = 10.dp,
                                ).height(VibraDimens.TopBarButtonHeight),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        VibraGlassIconButton(
                            icon = VibraIcons.Close,
                            contentDescription = stringResource(R.string.clear_selection),
                            onClick = onClearSelection,
                            size = VibraDimens.TopBarButtonHeight,
                            iconSize = 20.dp,
                            useRealBlur = true,
                        )
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier =
                                    Modifier
                                        .height(38.dp)
                                        .vibraGlassSurface(shape = CircleShape, blurRadius = VibraBlurTokens.SurfaceBlur)
                                        .padding(horizontal = 14.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = pluralStringResource(R.plurals.n_song, selectionCount, selectionCount),
                                    style =
                                        MaterialTheme.typography.titleSmall.copy(
                                            fontSize = 14.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            fontFeatureSettings = "tnum",
                                        ),
                                    color = VibraNoir.Accent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        VibraGlassIconButton(
                            icon = if (allSelected) VibraIcons.CloseSquare else VibraIcons.Checklist,
                            contentDescription =
                                stringResource(
                                    if (allSelected) R.string.vibra_deselect_all else R.string.vibra_select_all,
                                ),
                            onClick = onToggleSelectAll,
                            size = VibraDimens.TopBarButtonHeight,
                            iconSize = 20.dp,
                            useRealBlur = true,
                        )
                        VibraGlassIconButton(
                            icon = VibraIcons.MenuDots,
                            contentDescription = stringResource(R.string.vibra_more),
                            onClick = onSelectionMenu,
                            size = VibraDimens.TopBarButtonHeight,
                            iconSize = 20.dp,
                            useRealBlur = true,
                        )
                    }
                }
            }

            else -> {
                val density = LocalDensity.current
                val gutterPx = with(density) { VibraDimens.Gutter.toPx() }
                val viewportWidthPx = with(density) { viewportWidth.toPx() }
                val statusTopPx = with(density) { statusTop.toPx() }
                val railTopPx = statusTopPx + with(density) { 10.dp.toPx() }
                val railCenterY = railTopPx + with(density) { (VibraDimens.TopBarButtonHeight * 0.5f).toPx() }
                val compactBtnPx = with(density) { VibraDimens.TopBarButtonHeight.toPx() }
                val minSlotGapPx = with(density) { 12.dp.toPx() }

                var titleWidthPx by remember { mutableIntStateOf(0) }
                var titleHeightPx by remember { mutableIntStateOf(0) }
                val leftBoundX = gutterPx + compactBtnPx + minSlotGapPx
                val rightBoundX = viewportWidthPx - gutterPx - compactBtnPx - minSlotGapPx
                val availableCenterW = (rightBoundX - leftBoundX).coerceAtLeast(64f)
                val topBarInteractive by remember(scrollProgress) { derivedStateOf { scrollProgress() > 0.5f } }

                Box(
                    modifier =
                        Modifier.offset {
                            IntOffset(gutterPx.roundToInt(), railTopPx.roundToInt())
                        },
                ) {
                    ProvideVibraBlurStack(addedBlur = topEdgeBlur) {
                        VibraCollapsibleGlassPillButton(
                            text = stringResource(R.string.vibra_back),
                            icon = VibraIcons.Back,
                            onClick = onBack,
                            onLongClick = onBackLongClick,
                            collapseProgress = scrollProgress,
                            expandedHeight = VibraDimens.TopBarButtonHeight,
                            compactSize = VibraDimens.TopBarButtonHeight,
                            iconSize = 18.dp,
                            useRealBlur = true,
                        )
                    }
                }

                Box(
                    modifier =
                        Modifier.offset {
                            IntOffset((viewportWidthPx - gutterPx - compactBtnPx).roundToInt(), railTopPx.roundToInt())
                        },
                ) {
                    ProvideVibraBlurStack(addedBlur = topEdgeBlur) {
                        VibraGlassIconButton(
                            icon = VibraIcons.Search,
                            contentDescription = stringResource(R.string.search),
                            onClick = onOpenSearch,
                            size = VibraDimens.TopBarButtonHeight,
                            iconSize = 20.dp,
                            useRealBlur = true,
                        )
                    }
                }

                val targetScale = 16f / 36f
                val maxUnscaledTitleW =
                    minOf(
                        (viewportWidth - VibraDimens.Gutter * 2).coerceAtLeast(160.dp),
                        with(density) { (availableCenterW / targetScale).toDp() }.coerceAtLeast(120.dp),
                    )
                val scaledTitleW = (titleWidthPx * targetScale).coerceAtMost(availableCenterW)
                val maxTitleX = (rightBoundX - scaledTitleW).coerceAtLeast(leftBoundX)
                val titleEndX = ((viewportWidthPx - scaledTitleW) * 0.5f).coerceIn(leftBoundX, maxTitleX)
                val titleStartY = statusTopPx + with(density) { 72.dp.toPx() }
                val titleEndY = railCenterY - titleHeightPx * 0.5f

                Box(
                    modifier =
                        Modifier
                            .widthIn(max = maxUnscaledTitleW)
                            .onSizeChanged {
                                titleWidthPx = it.width
                                titleHeightPx = it.height
                            }.graphicsLayer {
                                val t = scrollProgress()
                                transformOrigin = TransformOrigin(0f, 0.5f)
                                translationX = gutterPx + (titleEndX - gutterPx) * t
                                translationY = titleStartY + (titleEndY - titleStartY) * t
                                val s = 1f + (targetScale - 1f) * t
                                scaleX = s
                                scaleY = s
                            }.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                enabled = topBarInteractive,
                                onClick = onExpandToHero,
                            ),
                ) {
                    VibraMarquee(
                        text = title,
                        style = VibraSettingsTokens.HeroTitleStyle,
                        color = VibraNoir.Accent,
                        paused = { scrollProgress() in 0.05f..0.95f },
                        modifier = Modifier.semantics { heading() },
                    )
                }
            }
        }
    }
}

@Immutable
private data class LocalHistoryFilteredState(
    val filteredEvents: Map<DateAgo, List<EventWithSong>>,
    val visibleEvents: List<EventWithSong>,
    val visibleEventIds: List<Long>,
    val visibleEventIdSet: Set<Long>,
) {
    companion object {
        val EMPTY =
            LocalHistoryFilteredState(
                filteredEvents = emptyMap(),
                visibleEvents = emptyList(),
                visibleEventIds = emptyList(),
                visibleEventIdSet = emptySet(),
            )
    }
}

private fun buildLocalHistoryState(filtered: Map<DateAgo, List<EventWithSong>>): LocalHistoryFilteredState {
    if (filtered.isEmpty()) return LocalHistoryFilteredState.EMPTY
    val visible = ArrayList<EventWithSong>()
    filtered.values.forEach(visible::addAll)
    val ids = ArrayList<Long>(visible.size)
    val idSet = HashSet<Long>((visible.size * 4) / 3 + 1)
    for (i in visible.indices) {
        val id = visible[i].event.id
        ids.add(id)
        idSet.add(id)
    }
    return LocalHistoryFilteredState(
        filteredEvents = filtered,
        visibleEvents = visible,
        visibleEventIds = ids,
        visibleEventIdSet = idSet,
    )
}

private fun filterLocalEvents(
    events: Map<DateAgo, List<EventWithSong>>,
    query: String,
): Map<DateAgo, List<EventWithSong>> {
    if (query.isBlank()) return events
    return events
        .mapValues { (_, songs) ->
            songs.filter { event ->
                event.song.song.title.contains(query, ignoreCase = true) ||
                    event.song.artists.any { artist -> artist.name.contains(query, ignoreCase = true) }
            }
        }.filterValues { it.isNotEmpty() }
}

private fun filterRemoteSections(
    sections: List<HistoryPage.HistorySection>,
    query: String,
): List<HistoryPage.HistorySection> {
    if (query.isBlank()) return sections
    return sections
        .map { section ->
            section.copy(
                songs =
                    section.songs.filter { song ->
                        song.title.contains(query, ignoreCase = true) ||
                            song.artists.any { artist -> artist.name.contains(query, ignoreCase = true) }
                    },
            )
        }.filter { it.songs.isNotEmpty() }
}
