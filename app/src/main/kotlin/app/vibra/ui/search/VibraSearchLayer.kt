/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)

package app.vibra.ui.search

import android.net.Uri
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import app.vibra.ui.components.enrichmentLookupKeys
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import app.vibra.domain.playback.LocalPlaybackFacade
import app.vibra.domain.settings.rememberVibraSetting
import app.vibra.mood.localizedTitle
import app.vibra.search.RecentSearchItemsStore
import app.vibra.search.RecentSearchMediaItem
import app.vibra.search.ResolvedSearchOverview
import app.vibra.search.SearchAllSnapshot
import app.vibra.search.SearchOverviewSectionKind
import app.vibra.search.SearchPresentationMode
import app.vibra.search.buildSearchOverview
import app.vibra.search.buildTypingQuickMatches
import app.vibra.search.formatSearchSubtitle
import app.vibra.search.normalizeSearchWhitespace
import app.vibra.search.resolveSearchPresentationMode
import app.vibra.search.resolveTopResult
import app.vibra.search.searchArtworkEntityKey
import app.vibra.search.searchErrorMessageRes
import app.vibra.search.shouldShowSearchMoodGrid
import app.vibra.search.toRecentSearchMediaItem
import app.vibra.ui.components.GroupedItemPosition
import app.vibra.ui.components.LocalVibraBlurStack
import app.vibra.ui.components.LocalVibraHazeState
import app.vibra.ui.components.LocalVibraSharedBlur
import app.vibra.ui.components.LocalVirtualizedGlassBackingActive
import app.vibra.ui.components.MediaCardKind
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.EdgePosition
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraBlurStackContext
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.VibraChip
import app.vibra.ui.components.VibraEdgeFade
import app.vibra.ui.components.VibraGlassItemContentType
import app.vibra.ui.components.VibraMessageCard
import app.vibra.ui.components.VibraPrimaryWhiteButton
import app.vibra.ui.components.VibraSharedBlurLayer
import app.vibra.ui.components.VibraSongRowSkeleton
import app.vibra.ui.components.VibraVirtualizedGlassGroupBackdrop
import app.vibra.ui.components.LocalChromeBlurEnabled
import app.vibra.ui.components.rememberVibraSharedBlurLayer
import app.vibra.ui.components.vibraGlassCard
import app.vibra.ui.components.vibraGlassSurface
import app.vibra.ui.components.vibraGroupedGlassItem
import app.vibra.ui.components.vibraSharedBlurSource
import app.vibra.ui.dock.DockMode
import app.vibra.ui.dock.SearchPhase
import app.vibra.ui.dock.VibraDockState
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.home.subtitleText
import app.vibra.ui.mood.MoodOrganicShape
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.VibraPressScale
import app.vibra.ui.motion.vibraPressBackground
import app.vibra.ui.motion.vibraPressScale
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.navigation.rememberVibraItemActions
import app.vibra.ui.shell.LocalMoodFlight
import app.vibra.ui.shell.VibraRoutes
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraEmotionalShapes
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.rememberHazeState
import moe.rukamori.archivetune.LocalDatabase
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.PauseSearchHistoryKey
import moe.rukamori.archivetune.db.entities.SearchHistory
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.ui.utils.navigateToAlbum
import moe.rukamori.archivetune.ui.utils.navigateToArtist
import moe.rukamori.archivetune.viewmodels.OnlineSearchSuggestionViewModel
import moe.rukamori.archivetune.viewmodels.OnlineSearchViewModel

import app.vibra.mood.MoodDescriptor
import androidx.graphics.shapes.RoundedPolygon

@Immutable
private data class NoirMoodSpec(
    val id: String,
    val title: String,
    val baseColor: Color,
    val highlightColor: Color,
    val polygon: RoundedPolygon,
    val descriptor: MoodDescriptor,
)

private class MoodCardBoundsHolder {
    var shapeCoords: LayoutCoordinates? = null
    var titleCoords: LayoutCoordinates? = null

    fun resolveShapeBounds(): Rect? = shapeCoords?.takeIf { it.isAttached }?.boundsInWindow()

    fun resolveTitleBounds(): Rect? = titleCoords?.takeIf { it.isAttached }?.boundsInWindow()
}

@Immutable
private sealed interface RecentSearchRowModel {
    val stableKey: String
    val label: String

    data class Query(val history: SearchHistory) : RecentSearchRowModel {
        override val stableKey: String = "q_${history.id}_${history.query}"
        override val label: String = history.query
    }

    data class Media(val item: RecentSearchMediaItem) : RecentSearchRowModel {
        override val stableKey: String = "m_${item.kind.name}_${item.id}"
        override val label: String = item.title
    }
}

private val NoActiveTrackId: () -> String? = { null }
private val NotPlaying: () -> Boolean = { false }

private class SearchPointerTracker(
    private val onViewportBusyChanged: (Boolean) -> Unit,
) {
    @Volatile var isPointerDown: Boolean = false
        private set

    @Volatile var isListBusy: Boolean = false
        private set

    private var lastReportedBusy: Boolean = false

    fun updatePointerDown(down: Boolean) {
        if (isPointerDown == down) return
        isPointerDown = down
        dispatch()
    }

    fun updateListBusy(busy: Boolean) {
        if (isListBusy == busy) return
        isListBusy = busy
        dispatch()
    }

    fun reset() {
        isPointerDown = false
        isListBusy = false
        dispatch()
    }

    private fun dispatch() {
        val combined = isPointerDown || isListBusy
        if (combined != lastReportedBusy) {
            lastReportedBusy = combined
            onViewportBusyChanged(combined)
        }
    }
}

@Immutable
private data class SearchClassicResultsUiState(
    val activeQuery: String,
    val isSubmitted: Boolean,
    val selectedFilter: YouTube.SearchFilter?,
    val overview: ResolvedSearchOverview,
    val sectionOrder: List<SearchOverviewSectionKind>,
    val effectiveSummaryPresent: Boolean,
    val liveLoading: Boolean,
    val vmMatchesQuery: Boolean,
    val activeCategoryItems: List<YTItem>,
    val filterLoaded: Boolean,
    val filterFailure: Int?,
    val allFailure: Int?,
    val loadMoreFailure: Int?,
    val isLoadingMore: Boolean,
    val hasExternalSearchModules: Boolean,
    val externalTracks: List<app.vibra.modules.core.ExternalCatalogTrack>,
    val externalLoading: Boolean,
)

/**
 * Unified Noir glass card for Search surfaces: samples the single frozen [searchBackdropBlur]
 * layer behind Search (0.00 ms per-frame blur cost!) so every card has crisp frosted glass over
 * the darkened app background while the empty margins stay darkened with 0 full-screen blur.
 */
@Composable
private fun Modifier.searchGlassCard(
    shape: Shape = LocalVibraRadii.current.glassCardShape,
    fill: Color = VibraTheme.colors.surface,
): Modifier {
    val stroke = VibraTheme.colors.surfaceStroke
    return if (LocalVibraSharedBlur.current != null) {
        this.vibraGlassSurface(
            shape = shape,
            blurRadius = VibraBlurTokens.SearchSurfaceBlur,
            tint = fill,
            strokeColor = stroke,
        )
    } else {
        this.vibraGlassCard(shape = shape, fill = fill, stroke = stroke)
    }
}

@Composable
private fun SearchGlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = LocalVibraRadii.current.glassCardShape,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier.searchGlassCard(shape = shape),
        content = content,
    )
}

/**
 * Unified Noir Search popup layer anchored above the expanding dock:
 * - Idle: Recent searches glass card (queries + opened items, inline header & Clear all) + 2-column MD3 Mood cards
 * - Typing without top result: Scrollable thumb-anchored glass card with query completions + direct matches
 * - Classic results (live with top result OR submitted): Contextual Top Result card (type icon left of kind label) +
 *   categorized glass cards with inline headers & "See all" + Mood cards at the bottom + real-blur category filter chips
 * - Real single-pass hardware Haze 2.0.1 blur behind the floating Dock and top/bottom scroll edges.
 */
private val LocalSearchLayerInteractive = androidx.compose.runtime.staticCompositionLocalOf { true }

internal fun shouldInterceptSearchInput(isActive: Boolean): Boolean = isActive

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VibraSearchLayer(
    dock: VibraDockState,
    navController: NavController,
    onSubmitQuery: (String) -> Unit,
    onDismiss: () -> Unit,
    bottomDockPadding: Dp,
    isActive: Boolean = dock.mode == DockMode.Search,
    isTransitioning: () -> Boolean = { false },
    searchFeedHaze: HazeState = rememberHazeState(),
    searchBackdropBlur: VibraSharedBlurLayer? = null,
    searchFeedSharedBlur: VibraSharedBlurLayer = rememberVibraSharedBlurLayer("SearchFeed", minCaptureIntervalMs = 32L),
    suggestionViewModel: OnlineSearchSuggestionViewModel = hiltViewModel(),
    resultsViewModel: OnlineSearchViewModel? = null,
) {
    val context = LocalContext.current
    val database = LocalDatabase.current
    val playback = LocalPlaybackFacade.current
    val actions = rememberVibraItemActions(navController, scope = suggestionViewModel.viewModelScope)
    val suggestionState by suggestionViewModel.viewState.collectAsStateWithLifecycle()
    val liveExtras by suggestionViewModel.extras.collectAsStateWithLifecycle()
    val localAffinity by suggestionViewModel.localAffinity.collectAsStateWithLifecycle()
    val pauseSearchHistory by rememberVibraSetting(PauseSearchHistoryKey, defaultValue = false)
    val recentStore = remember(context) { RecentSearchItemsStore.get(context) }
    val recentMedia by recentStore.items.collectAsStateWithLifecycle()
    val keyboard = LocalSoftwareKeyboardController.current
    val imeVisible = WindowInsets.isImeVisible
    val view = LocalView.current

    val queryText = dock.query.text
    val normalizedQuery = remember(queryText) { normalizeSearchWhitespace(queryText) }
    val isSubmitted = dock.searchPhase == SearchPhase.Results && dock.submittedQuery.isNotBlank()

    // Defer OnlineSearchViewModel Hilt construction off Search-open Frame 0 when opening in Idle;
    // instantiate on first query/submit and keep alive for the rest of the Search session.
    var resultsVmActivated by remember {
        mutableStateOf(resultsViewModel != null || isSubmitted || normalizedQuery.isNotBlank())
    }
    if (!resultsVmActivated && (isSubmitted || normalizedQuery.isNotBlank())) {
        resultsVmActivated = true
    }
    val activeResultsViewModel: OnlineSearchViewModel? =
        resultsViewModel ?: if (resultsVmActivated) hiltViewModel<OnlineSearchViewModel>() else null
    val selectedFilter: YouTube.SearchFilter? =
        if (activeResultsViewModel != null) {
            activeResultsViewModel.filter.collectAsStateWithLifecycle().value
        } else {
            null
        }

    LaunchedEffect(isActive, activeResultsViewModel) {
        if (!isActive) {
            suggestionViewModel.cancel()
            activeResultsViewModel?.cancelSearch()
            activeResultsViewModel?.filter?.value = null
        }
    }

    DisposableEffect(activeResultsViewModel) {
        onDispose {
            activeResultsViewModel?.filter?.value = null
        }
    }

    LaunchedEffect(isActive, queryText, activeResultsViewModel) {
        if (!isActive) return@LaunchedEffect
        suggestionViewModel.updateQuery(queryText)
        if (dock.searchPhase != SearchPhase.Results && activeResultsViewModel?.filter?.value != null) {
            activeResultsViewModel.filter.value = null
        }
    }
    val liveSummary = liveExtras.summaryPage.takeIf { liveExtras.query == normalizedQuery }
    val liveRecommended = if (liveExtras.query == normalizedQuery) liveExtras.recommendedItems else emptyList()

    LaunchedEffect(dock.searchPhase, dock.submittedQuery, activeResultsViewModel) {
        val vm = activeResultsViewModel ?: return@LaunchedEffect
        if (dock.searchPhase == SearchPhase.Results && dock.submittedQuery.isNotBlank()) {
            val normalizedSubmitted = normalizeSearchWhitespace(dock.submittedQuery)
            val matchingSeed = liveExtras.summaryPage.takeIf { liveExtras.query.equals(normalizedSubmitted, ignoreCase = true) }
            val matchingRecommended =
                liveExtras.recommendedItems.takeIf { liveExtras.query.equals(normalizedSubmitted, ignoreCase = true) }.orEmpty()
            vm.submitQuery(
                rawQuery = normalizedSubmitted,
                seedSummary = matchingSeed,
                seedRecommended = matchingRecommended,
                seedAffinity = localAffinity,
            )
        }
    }

    val rawPresentationMode =
        resolveSearchPresentationMode(
            query = normalizedQuery,
            isSubmitted = isSubmitted,
            hasActiveCategoryFilter = isSubmitted && selectedFilter != null,
        )
    // Anti-CLS mid-tap guard stored off Compose snapshot state so touch down/up NEVER recomposes
    // the Search overlay root while still preventing TypingWithoutTopResult -> ClassicResults
    // hijacking under the user's thumb.
    val latestResultsViewModel by rememberUpdatedState(activeResultsViewModel)
    val pointerTracker =
        remember {
            SearchPointerTracker { busy -> latestResultsViewModel?.setViewportBusy(busy) }
        }
    DisposableEffect(pointerTracker) {
        onDispose { pointerTracker.reset() }
    }
    LaunchedEffect(isActive, pointerTracker) {
        if (!isActive) {
            pointerTracker.reset()
        }
    }
    var committedMode by remember { mutableStateOf(rawPresentationMode) }
    val latestRawMode by rememberUpdatedState(rawPresentationMode)
    LaunchedEffect(rawPresentationMode, isSubmitted, normalizedQuery) {
        val allowTransition =
            !pointerTracker.isPointerDown ||
                isSubmitted ||
                rawPresentationMode == SearchPresentationMode.Idle ||
                committedMode != SearchPresentationMode.TypingWithoutTopResult
        if (allowTransition) {
            committedMode = rawPresentationMode
        }
    }
    val presentationMode = committedMode

    // Keep full category lists hydrated strictly when submitted results are active.
    val activeQueryForResults = if (isSubmitted) dock.submittedQuery else normalizedQuery
    LaunchedEffect(presentationMode, isSubmitted, activeQueryForResults, selectedFilter, activeResultsViewModel) {
        val vm = activeResultsViewModel ?: return@LaunchedEffect
        if (presentationMode == SearchPresentationMode.ClassicResults && isSubmitted && activeQueryForResults.isNotBlank()) {
            val matchingSeed = liveSummary.takeIf { activeQueryForResults.equals(normalizedQuery, ignoreCase = true) }
            val matchingRecommended =
                liveRecommended.takeIf { activeQueryForResults.equals(normalizedQuery, ignoreCase = true) }.orEmpty()
            vm.submitQuery(
                rawQuery = activeQueryForResults,
                seedSummary = matchingSeed,
                seedRecommended = matchingRecommended,
                seedAffinity = localAffinity,
            )
        }
    }

    val latestPauseHistory by rememberUpdatedState(pauseSearchHistory)
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    val latestPlayback by rememberUpdatedState(playback)
    val latestActiveQueryForResults by rememberUpdatedState(activeQueryForResults)
    val currentTrackIdOnClick: () -> String? =
        remember { { latestPlayback?.resolvedMediaMetadata?.value?.id } }

    val recordOpenedItem: (YTItem) -> Unit =
        remember(recentStore) {
            { item ->
                if (!latestPauseHistory) {
                    item.toRecentSearchMediaItem()?.let(recentStore::record)
                }
            }
        }

    val openItemAndDismiss: (YTItem) -> Unit =
        remember(actions, recordOpenedItem, currentTrackIdOnClick) {
            { item ->
                recordOpenedItem(item)
                actions.open(item)
                if (!(item is SongItem && item.id == currentTrackIdOnClick())) latestOnDismiss()
            }
        }

    val openExternalTrackAndDismiss: (app.vibra.modules.core.ExternalCatalogTrack) -> Unit =
        remember(actions, currentTrackIdOnClick) {
            { track ->
                actions.playExternalTrack(track)
                if (track.toExternalMediaId() != currentTrackIdOnClick()) latestOnDismiss()
            }
        }

    val playTopResult: (YTItem) -> Unit =
        remember(actions, recordOpenedItem, currentTrackIdOnClick) {
            { item ->
                recordOpenedItem(item)
                if (item is SongItem) {
                    actions.open(item)
                    if (item.id != currentTrackIdOnClick()) latestOnDismiss()
                } else if (latestPlayback == null) {
                    actions.open(item)
                    latestOnDismiss()
                } else {
                    actions.play(item)
                    latestOnDismiss()
                }
            }
        }

    val openRecentMedia: (RecentSearchMediaItem) -> Unit =
        remember(keyboard, recentStore, navController, actions, currentTrackIdOnClick) {
            { media ->
                keyboard?.hide()
                if (!latestPauseHistory) recentStore.record(media.copy(timestampMs = System.currentTimeMillis()))
                when (media.kind) {
                    MediaCardKind.Artist -> {
                        navController.navigateToArtist(media.id)
                        latestOnDismiss()
                    }

                    MediaCardKind.Album -> {
                        navController.navigateToAlbum(media.id)
                        latestOnDismiss()
                    }

                    MediaCardKind.Playlist -> {
                        navController.navigate("online_playlist/${Uri.encode(media.id)}")
                        latestOnDismiss()
                    }

                    MediaCardKind.Podcast -> {
                        navController.navigate("podcast/${Uri.encode(media.id)}")
                        latestOnDismiss()
                    }

                    MediaCardKind.Song -> {
                        val songItem =
                            SongItem(
                                id = media.id,
                                title = media.title,
                                artists =
                                    media.detail
                                        .split(",")
                                        .map { it.trim() }
                                        .filter { it.isNotEmpty() }
                                        .map { Artist(name = it, id = null) },
                                duration = null,
                                thumbnail = media.thumbnailUrl.orEmpty(),
                                explicit = false,
                            )
                        actions.open(songItem)
                        if (media.id != currentTrackIdOnClick()) latestOnDismiss()
                    }
                }
            }
        }

    val moodFlight = LocalMoodFlight.current
    val reducedMotion = rememberReducedMotion()
    val latestReducedMotion by rememberUpdatedState(reducedMotion)
    val onMoodClick: (NoirMoodSpec, Rect?, Rect?) -> Unit =
        remember(keyboard, moodFlight, navController) {
            { spec, shapeBounds, titleBounds ->
                keyboard?.hide()
                moodFlight?.startEntry(
                    descriptor = spec.descriptor,
                    shapeStartBounds = shapeBounds,
                    titleStartBounds = titleBounds,
                    reducedMotion = latestReducedMotion,
                )
                navController.navigate(VibraRoutes.mood(spec.id))
                latestOnDismiss()
            }
        }

    val selectCategoryFilter: (YouTube.SearchFilter?) -> Unit =
        remember {
            { filter ->
                val vm = latestResultsViewModel
                if (vm != null) {
                    val normalizedTarget = normalizeSearchWhitespace(latestActiveQueryForResults)
                    if (normalizedTarget.isNotBlank() && !vm.query.equals(normalizedTarget, ignoreCase = true)) {
                        vm.submitQuery(normalizedTarget)
                    }
                    vm.filter.value = filter
                }
            }
        }

    val onItemLongClick: (YTItem) -> Unit =
        remember(actions) {
            { item -> actions.showMenu(item, onDismissed = { latestOnDismiss() }) }
        }

    val recentRows =
        remember(suggestionState.history, recentMedia) {
            buildRecentRows(history = suggestionState.history, media = recentMedia, limit = 6)
        }

    val interceptSearchInput = shouldInterceptSearchInput(isActive)
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val modeFadeSpec = VibraMotion.fadeFast<Float>()
    CompositionLocalProvider(
        LocalVibraSharedBlur provides searchBackdropBlur,
        LocalSearchLayerInteractive provides interceptSearchInput,
    ) {
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
                .then(
                    if (interceptSearchInput) {
                        Modifier.pointerInput(pointerTracker) {
                            try {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Final)
                                        val nowDown = event.changes.any { it.pressed }
                                        val wasDown = pointerTracker.isPointerDown
                                        pointerTracker.updatePointerDown(nowDown)
                                        if (wasDown && !nowDown && committedMode != latestRawMode) {
                                            committedMode = latestRawMode
                                        }
                                    }
                                }
                            } finally {
                                pointerTracker.updatePointerDown(false)
                            }
                        }
                    } else {
                        Modifier
                    },
                ),
    ) {
        AnimatedContent(
            targetState = presentationMode,
            transitionSpec = { fadeIn(modeFadeSpec) togetherWith fadeOut(modeFadeSpec) },
            contentAlignment = Alignment.TopStart,
            label = "searchPresentationMode",
            modifier = Modifier.fillMaxSize(),
        ) { mode ->
            val isActiveBlurSource = mode == presentationMode
            when (mode) {
                SearchPresentationMode.Idle -> {
                    SearchIdleContent(
                        recentRows = recentRows,
                        topPadding = statusTop,
                        bottomPadding = bottomDockPadding,
                        imeVisible = imeVisible,
                        searchFeedHaze = searchFeedHaze,
                        searchFeedSharedBlur = searchFeedSharedBlur,
                        isActiveBlurSource = isActiveBlurSource,
                        isTransitioning = isTransitioning,
                        onClickQuery = { q ->
                            keyboard?.hide()
                            onSubmitQuery(q)
                        },
                        onClickMedia = openRecentMedia,
                        onRemoveRow = { row ->
                            when (row) {
                                is RecentSearchRowModel.Query -> {
                                    database.query { delete(row.history) }
                                    dock.showUndoConfirmation(
                                        message = row.history.query,
                                        undoLabel = view.context.getString(R.string.vibra_undo),
                                        announcement = row.history.query,
                                        onUndo = { database.query { upsertSearchHistory(row.history.query) } },
                                    )
                                }

                                is RecentSearchRowModel.Media -> {
                                    recentStore.remove(row.item)
                                    dock.showUndoConfirmation(
                                        message = row.item.title,
                                        undoLabel = view.context.getString(R.string.vibra_undo),
                                        announcement = row.item.title,
                                        onUndo = { recentStore.record(row.item) },
                                    )
                                }
                            }
                        },
                        onClearAll = {
                            val historySnapshot = suggestionState.history.toList()
                            val mediaSnapshot = recentStore.clearAll()
                            database.query { clearSearchHistory() }
                            if (historySnapshot.isNotEmpty() || mediaSnapshot.isNotEmpty()) {
                                dock.showUndoConfirmation(
                                    message = view.context.getString(R.string.vibra_search_clear_recent),
                                    undoLabel = view.context.getString(R.string.vibra_undo),
                                    announcement = view.context.getString(R.string.vibra_search_clear_recent),
                                    onUndo = {
                                        recentStore.restore(mediaSnapshot)
                                        database.query {
                                            historySnapshot.forEach { upsertSearchHistory(it.query) }
                                        }
                                    },
                                )
                            }
                        },
                        onMoodClick = onMoodClick,
                    )
                }

                SearchPresentationMode.TypingWithoutTopResult -> {
                    val quickMatches =
                        remember(normalizedQuery, liveRecommended, suggestionState.items, localAffinity) {
                            buildTypingQuickMatches(
                                recommendedItems = liveRecommended,
                                summaryItems = suggestionState.items,
                                limit = 5,
                                query = normalizedQuery,
                                affinity = localAffinity,
                            )
                        }
                    SearchTypingSuggestionsContent(
                        query = normalizedQuery,
                        suggestions = suggestionState.suggestions.take(4),
                        quickMatches = quickMatches,
                        isLoading = suggestionState.isLoading || suggestionState.suggestionsLoading,
                        hasError = suggestionState.hasError && suggestionState.suggestionsError,
                        errorMessageRes = searchErrorMessageRes(suggestionState.error ?: suggestionState.suggestionsErrorCause),
                        topPadding = statusTop,
                        bottomPadding = bottomDockPadding,
                        imeVisible = imeVisible,
                        searchFeedHaze = searchFeedHaze,
                        searchFeedSharedBlur = searchFeedSharedBlur,
                        isActiveBlurSource = isActiveBlurSource,
                        isTransitioning = isTransitioning,
                        onFillQuery = { text ->
                            dock.onQueryChanged(TextFieldValue(text, TextRange(text.length)))
                        },
                        onSubmitText = { text ->
                            keyboard?.hide()
                            onSubmitQuery(text)
                        },
                        onItemClick = openItemAndDismiss,
                        onItemLongClick = onItemLongClick,
                        onRetry = suggestionViewModel::retry,
                        onBackdropTap = {
                            if (imeVisible) keyboard?.hide() else onDismiss()
                        },
                    )
                }

                SearchPresentationMode.ClassicResults -> {
                    val vm = activeResultsViewModel ?: hiltViewModel<OnlineSearchViewModel>()
                    val currentTrackMetadataState = playback?.resolvedMediaMetadata?.collectAsStateWithLifecycle()
                    val isPlayingState = playback?.isPlaying?.collectAsStateWithLifecycle()
                    val currentTrackIdProvider: () -> String? =
                        remember(currentTrackMetadataState) { { currentTrackMetadataState?.value?.id } }
                    val isPlayingProvider: () -> Boolean =
                        remember(isPlayingState) { { isPlayingState?.value == true } }
                    val classicUiState =
                        rememberSearchClassicResultsUiState(
                            activeQuery = activeQueryForResults,
                            isSubmitted = isSubmitted,
                            liveSummary = liveSummary,
                            liveRecommended = liveRecommended,
                            localAffinity = localAffinity,
                            liveLoading = suggestionState.isLoading,
                            viewModel = vm,
                        )
                    val onRetryResults = remember(vm) { vm::retry }
                    val onLoadMoreResults: (Boolean) -> Unit =
                        remember(vm) { { isRetry -> vm.loadMore(isRetry = isRetry) } }
                    val onListBusyChanged: (Boolean) -> Unit =
                        remember(pointerTracker) { pointerTracker::updateListBusy }
                    SearchClassicResultsContent(
                        uiState = classicUiState,
                        currentTrackIdProvider = currentTrackIdProvider,
                        isPlayingProvider = isPlayingProvider,
                        topPadding = statusTop,
                        bottomPadding = bottomDockPadding,
                        imeVisible = imeVisible,
                        searchFeedHaze = searchFeedHaze,
                        searchFeedSharedBlur = searchFeedSharedBlur,
                        isActiveBlurSource = isActiveBlurSource,
                        isTransitioning = isTransitioning,
                        onSelectFilter = selectCategoryFilter,
                        onRetry = onRetryResults,
                        onLoadMore = onLoadMoreResults,
                        onListBusyChanged = onListBusyChanged,
                        onItemClick = openItemAndDismiss,
                        onExternalTrackClick = openExternalTrackAndDismiss,
                        onPlayTopResult = playTopResult,
                        onItemLongClick = onItemLongClick,
                        onMoodClick = onMoodClick,
                    )
                }
            }
        }
    }
    }
}

private fun buildRecentRows(
    history: List<SearchHistory>,
    media: List<RecentSearchMediaItem>,
    limit: Int,
): List<RecentSearchRowModel> {
    val result = mutableListOf<RecentSearchRowModel>()
    val mediaTitles = media.map { it.title.lowercase() }.toSet()
    val primaryQueries = history.take(2)
    primaryQueries.forEach { q ->
        result += RecentSearchRowModel.Query(q)
    }
    media.forEach { m ->
        if (result.size < limit) result += RecentSearchRowModel.Media(m)
    }
    history.drop(primaryQueries.size).forEach { q ->
        if (result.size < limit && q.query.lowercase() !in mediaTitles) {
            result += RecentSearchRowModel.Query(q)
        }
    }
    return result.take(limit)
}

@Composable
private fun rememberSearchTopEdgeAlpha(
    listState: androidx.compose.foundation.lazy.LazyListState,
): () -> Float {
    val rampPx = with(LocalDensity.current) { 24.dp.toPx().coerceAtLeast(1f) }
    return remember(listState, rampPx) {
        {
            when {
                listState.firstVisibleItemIndex > 0 -> 1f
                listState.firstVisibleItemScrollOffset > 0 ->
                    (listState.firstVisibleItemScrollOffset / rampPx).coerceIn(0f, 1f)
                else -> 0f
            }
        }
    }
}

@Composable
private fun SearchIdleContent(
    recentRows: List<RecentSearchRowModel>,
    topPadding: Dp,
    bottomPadding: Dp,
    imeVisible: Boolean,
    searchFeedHaze: HazeState,
    searchFeedSharedBlur: VibraSharedBlurLayer,
    isActiveBlurSource: Boolean,
    isTransitioning: () -> Boolean,
    onClickQuery: (String) -> Unit,
    onClickMedia: (RecentSearchMediaItem) -> Unit,
    onRemoveRow: (RecentSearchRowModel) -> Unit,
    onClearAll: () -> Unit,
    onMoodClick: (NoirMoodSpec, Rect?, Rect?) -> Unit,
) {
    val interactive = LocalSearchLayerInteractive.current
    val moodSpecs = rememberNoirMoods()
    val haptics = rememberVibraHaptics()
    val keyboard = LocalSoftwareKeyboardController.current
    val listState = rememberLazyListState()
    val topEdgeAlpha = rememberSearchTopEdgeAlpha(listState)
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) keyboard?.hide()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            userScrollEnabled = interactive,
            contentPadding =
                PaddingValues(
                    start = VibraDimens.Gutter,
                    end = VibraDimens.Gutter,
                    top = topPadding + 14.dp,
                    bottom = bottomPadding + 20.dp,
                ),
            verticalArrangement = Arrangement.Top,
            modifier =
                Modifier
                    .fillMaxSize()
                    .then(
                        if (isActiveBlurSource) {
                            Modifier.vibraSharedBlurSource(
                                layer = searchFeedSharedBlur,
                                enabled = { !isTransitioning() },
                            )
                        } else {
                            Modifier
                        },
                    ),
        ) {
            if (recentRows.isEmpty()) {
                item(key = "first_use_hint") {
                    SearchGlassCard(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            SearchBadgeCircle(icon = VibraIcons.Search)
                            Text(
                                text = stringResource(R.string.vibra_search_first_use),
                                style = MaterialTheme.typography.bodyMedium,
                                color = VibraNoir.Secondary,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            } else {
                item(key = "recent_card") {
                    SearchGlassCard(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 6.dp, top = 2.dp, bottom = 0.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = stringResource(R.string.vibra_search_recent_searches),
                                style = MaterialTheme.typography.titleSmall,
                                color = VibraNoir.Muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Box(
                                modifier =
                                    Modifier
                                        .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                        .clip(CircleShape)
                                        .clickable(enabled = interactive, role = Role.Button) {
                                            haptics.press()
                                            onClearAll()
                                        }.padding(horizontal = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(R.string.vibra_search_clear_recent),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = VibraNoir.Muted,
                                )
                            }
                        }

                        Column(
                            modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            recentRows.forEach { row ->
                                RecentSearchEntryRow(
                                    row = row,
                                    onClick = {
                                        haptics.press()
                                        when (row) {
                                            is RecentSearchRowModel.Query -> onClickQuery(row.history.query)
                                            is RecentSearchRowModel.Media -> onClickMedia(row.item)
                                        }
                                    },
                                    onRemove = {
                                        haptics.press()
                                        onRemoveRow(row)
                                    },
                                )
                            }
                        }
                    }
                }
            }

            moodGridItems(
                moodSpecs = moodSpecs,
                keyPrefix = "idle_mood",
                onMoodClick = onMoodClick,
                virtualized = true,
            )
        }

        SearchTopEdgeBlur(
            hazeState = searchFeedHaze,
            sharedBlur = searchFeedSharedBlur,
            height = topPadding + SearchTopEdgeFeatherReach,
            visibilityAlpha = topEdgeAlpha,
            modifier = Modifier.align(Alignment.TopCenter),
        )

        // Single-pass 20 dp frosted blur band behind the Dock so scrolled mood cards blur through the glass pills
        SearchBottomEdgeBlur(
            hazeState = searchFeedHaze,
            sharedBlur = searchFeedSharedBlur,
            height = if (imeVisible) bottomPadding + 10.dp else bottomPadding + 34.dp,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Composable
private fun RecentSearchEntryRow(
    row: RecentSearchRowModel,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    val interactive = LocalSearchLayerInteractive.current
    val radii = LocalVibraRadii.current
    val hairlineStroke = VibraTheme.colors.cardHairlineStroke
    val interactionSource = remember { MutableInteractionSource() }
    val removeDesc = stringResource(R.string.vibra_search_remove_recent, row.label)

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .vibraPressScale(interactionSource, enabled = interactive, scale = VibraPressScale.Row)
                .clip(radii.glassRowShape)
                .vibraPressBackground(
                    interactionSource = interactionSource,
                    pressedColor = VibraNoir.TappedSurface,
                    shape = radii.glassRowShape,
                    enabled = interactive,
                ).clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    enabled = interactive,
                    onClick = onClick,
                ).padding(start = 8.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (row) {
            is RecentSearchRowModel.Query -> {
                SearchBadgeCircle(icon = VibraIcons.History)
                Text(
                    text = row.history.query,
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp),
                    color = VibraNoir.Accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }

            is RecentSearchRowModel.Media -> {
                val isArtist = row.item.kind == MediaCardKind.Artist
                val thumbShape = if (isArtist) CircleShape else radii.glassThumbShape
                val enrichKey =
                    when (row.item.kind) {
                        MediaCardKind.Artist -> app.vibra.metadata.MetadataNormalization.artistEntityKey(row.item.id)
                        MediaCardKind.Album -> app.vibra.metadata.MetadataNormalization.albumEntityKey(row.item.id)
                        else -> null
                    }
                val enrichAlias =
                    when (row.item.kind) {
                        MediaCardKind.Artist -> app.vibra.metadata.MetadataNormalization.artistLookupAlias(row.item.title)
                        MediaCardKind.Album -> app.vibra.metadata.MetadataNormalization.albumLookupAlias(row.item.detail.orEmpty(), row.item.title)
                        else -> null
                    }
                val resolvedThumb =
                    app.vibra.ui.components.rememberEnrichedArtworkUrl(
                        entityKey = enrichKey,
                        fallbackUrl = row.item.thumbnailUrl,
                        lookupAlias = enrichAlias,
                    )
                VibraArtwork(
                    url = resolvedThumb,
                    shape = thumbShape,
                    sizePx = SmallArtworkPx,
                    fallbackIcon = row.item.kind.defaultFallbackIcon,
                    entityKey = searchArtworkEntityKey(row.item),
                    modifier =
                        Modifier
                            .size(44.dp)
                            .then(
                                if (hairlineStroke.alpha > 0f) {
                                    Modifier.border(0.5.dp, hairlineStroke, thumbShape)
                                } else {
                                    Modifier
                                },
                            ),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    Text(
                        text = row.item.title,
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp),
                        color = VibraNoir.Accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = formatSearchSubtitle(kindLabel = kindLabelFor(row.item.kind), secondaryDetail = row.item.detail),
                        style = MaterialTheme.typography.bodySmall,
                        color = VibraNoir.Secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Box(
            modifier =
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(enabled = interactive, role = Role.Button, onClick = onRemove)
                    .semantics { contentDescription = removeDesc },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(VibraIcons.Close),
                contentDescription = null,
                tint = VibraNoir.Secondary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun SearchTypingSuggestionsContent(
    query: String,
    suggestions: List<String>,
    quickMatches: List<YTItem>,
    isLoading: Boolean,
    hasError: Boolean,
    errorMessageRes: Int,
    topPadding: Dp,
    bottomPadding: Dp,
    imeVisible: Boolean,
    searchFeedHaze: HazeState,
    searchFeedSharedBlur: VibraSharedBlurLayer,
    isActiveBlurSource: Boolean,
    isTransitioning: () -> Boolean,
    onFillQuery: (String) -> Unit,
    onSubmitText: (String) -> Unit,
    onItemClick: (YTItem) -> Unit,
    onItemLongClick: (YTItem) -> Unit,
    onRetry: () -> Unit,
    onBackdropTap: () -> Unit,
) {
    val interactive = LocalSearchLayerInteractive.current
    val radii = LocalVibraRadii.current
    val haptics = rememberVibraHaptics()
    val keyboard = LocalSoftwareKeyboardController.current
    val listState = rememberLazyListState()
    val topEdgeAlpha = rememberSearchTopEdgeAlpha(listState)
    val hasContent = suggestions.isNotEmpty() || quickMatches.isNotEmpty()
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) keyboard?.hide()
    }

    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .then(
                    if (interactive) {
                        Modifier.pointerInput(Unit) {
                            detectTapGestures(onTap = { onBackdropTap() })
                        }
                    } else {
                        Modifier
                    },
                ),
    ) {
        // Scrollable LazyColumn anchored toward the bottom thumb zone when content fits the viewport.
        LazyColumn(
            state = listState,
            userScrollEnabled = interactive,
            contentPadding =
                PaddingValues(
                    start = VibraDimens.Gutter,
                    end = VibraDimens.Gutter,
                    top = topPadding + 14.dp,
                    bottom = bottomPadding + 14.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom),
            modifier =
                Modifier
                    .fillMaxSize()
                    .then(
                        if (isActiveBlurSource) {
                            Modifier.vibraSharedBlurSource(
                                layer = searchFeedSharedBlur,
                                enabled = { !isTransitioning() },
                            )
                        } else {
                            Modifier
                        },
                    ),
        ) {
            if (hasContent) {
                item(key = "typing_suggestions_card") {
                    SearchGlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            suggestions.forEach { text ->
                                val interactionSource = remember { MutableInteractionSource() }
                                val pressed by interactionSource.collectIsPressedAsState()
                                val fillDesc = stringResource(R.string.vibra_search_complete, text)
                                Row(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 54.dp)
                                            .vibraPressScale(pressed, VibraPressScale.Row)
                                            .clip(radii.glassRowShape)
                                            .background(if (pressed) VibraNoir.TappedSurface else Color.Transparent)
                                            .clickable(
                                                interactionSource = interactionSource,
                                                indication = null,
                                                enabled = interactive,
                                            ) {
                                                haptics.press()
                                                onSubmitText(text)
                                            }.padding(start = 8.dp, end = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    SearchBadgeCircle(icon = VibraIcons.Search)
                                    Text(
                                        text = text,
                                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp),
                                        color = VibraNoir.Accent,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Box(
                                        modifier =
                                            Modifier
                                                .size(48.dp)
                                                .clip(CircleShape)
                                                .clickable(enabled = interactive, role = Role.Button) {
                                                    haptics.press()
                                                    onFillQuery(text)
                                                }.semantics { contentDescription = fillDesc },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            painter = painterResource(VibraIcons.ArrowLeftUp),
                                            contentDescription = null,
                                            tint = VibraNoir.Secondary,
                                            modifier = Modifier.size(17.dp),
                                        )
                                    }
                                }
                            }

                            quickMatches.forEach { item ->
                                key("qm_${item::class.simpleName}_${item.id}") {
                                    SearchResultItemRow(
                                        item = item,
                                        currentTrackIdProvider = NoActiveTrackId,
                                        isPlayingProvider = NotPlaying,
                                        thumbSize = 44.dp,
                                        onClick = { onItemClick(item) },
                                        onLongClick = { onItemLongClick(item) },
                                    )
                                }
                            }
                        }
                    }
                }
            } else if (isLoading) {
                item(key = "typing_skeleton") {
                    SearchGlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)) {
                            repeat(3) { VibraSongRowSkeleton() }
                        }
                    }
                }
            } else if (hasError) {
                item(key = "typing_error") {
                    VibraMessageCard(
                        title = stringResource(R.string.vibra_search_online_error),
                        body = stringResource(errorMessageRes),
                        action = {
                            VibraPrimaryWhiteButton(
                                text = stringResource(R.string.vibra_search_retry),
                                onClick = onRetry,
                            )
                        },
                    )
                }
            } else if (query.isNotBlank()) {
                item(key = "typing_direct_search") {
                    SearchGlassCard(modifier = Modifier.fillMaxWidth()) {
                        val interactionSource = remember { MutableInteractionSource() }
                        val pressed by interactionSource.collectIsPressedAsState()
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 8.dp)
                                    .heightIn(min = 54.dp)
                                    .vibraPressScale(pressed && interactive, VibraPressScale.Row)
                                    .clip(radii.glassRowShape)
                                    .background(if (pressed && interactive) VibraNoir.TappedSurface else Color.Transparent)
                                    .clickable(
                                        interactionSource = interactionSource,
                                        indication = null,
                                        enabled = interactive,
                                        role = Role.Button,
                                    ) {
                                        haptics.press()
                                        onSubmitText(query)
                                    }.padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            SearchBadgeCircle(icon = VibraIcons.Search)
                            Text(
                                text = stringResource(R.string.vibra_search_for_query, query),
                                style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp),
                                color = VibraNoir.Accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }

        SearchTopEdgeBlur(
            hazeState = searchFeedHaze,
            sharedBlur = searchFeedSharedBlur,
            height = topPadding + SearchTopEdgeFeatherReach,
            visibilityAlpha = topEdgeAlpha,
            modifier = Modifier.align(Alignment.TopCenter),
        )

        SearchBottomEdgeBlur(
            hazeState = searchFeedHaze,
            sharedBlur = searchFeedSharedBlur,
            height = if (imeVisible) bottomPadding + 8.dp else bottomPadding + 24.dp,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Composable
private fun rememberSearchClassicResultsUiState(
    activeQuery: String,
    isSubmitted: Boolean,
    liveSummary: moe.rukamori.archivetune.innertube.pages.SearchSummaryPage?,
    liveRecommended: List<YTItem>,
    localAffinity: app.vibra.search.SearchLocalAffinity,
    liveLoading: Boolean,
    viewModel: OnlineSearchViewModel,
): SearchClassicResultsUiState {
    val selectedFilter by viewModel.filter.collectAsStateWithLifecycle()
    val allSnapshot by viewModel.allSnapshot.collectAsStateWithLifecycle()
    val normalizedActive = remember(activeQuery) { normalizeSearchWhitespace(activeQuery) }
    val vmMatchesQuery = viewModel.query.equals(normalizedActive, ignoreCase = true)
    val snapshotMatchesQuery =
        allSnapshot.hasInitialCommit && allSnapshot.query.equals(normalizedActive, ignoreCase = true)

    val liveFallbackOverview: ResolvedSearchOverview =
        remember(normalizedActive, liveSummary, liveRecommended, localAffinity, isSubmitted) {
            val resolvedTop =
                resolveTopResult(
                    query = normalizedActive,
                    summaryPage = liveSummary,
                    requireLiveConfidence = !isSubmitted,
                )
            buildSearchOverview(
                topResult = resolvedTop,
                summaryPage = liveSummary,
                recommendedItems = liveRecommended,
                query = normalizedActive,
                affinity = localAffinity,
            )
        }
    val overview: ResolvedSearchOverview =
        if (snapshotMatchesQuery) allSnapshot.overview else liveFallbackOverview
    val sectionOrder: List<SearchOverviewSectionKind> =
        if (snapshotMatchesQuery) {
            allSnapshot.sectionOrder
        } else {
            remember(liveFallbackOverview) {
                buildList {
                    if (liveFallbackOverview.songs.isNotEmpty()) add(SearchOverviewSectionKind.SONGS)
                    if (liveFallbackOverview.artists.isNotEmpty()) add(SearchOverviewSectionKind.ARTISTS)
                    if (liveFallbackOverview.albums.isNotEmpty()) add(SearchOverviewSectionKind.ALBUMS)
                    if (liveFallbackOverview.playlists.isNotEmpty()) add(SearchOverviewSectionKind.PLAYLISTS)
                }
            }
        }
    val isAllMode = selectedFilter == null
    val isExternalFilter = selectedFilter?.value == OnlineSearchViewModel.EXTERNAL_FILTER_VALUE
    val effectiveSummaryPresent =
        snapshotMatchesQuery ||
            ((if (vmMatchesQuery) viewModel.summaryPage else null) ?: liveSummary) != null
    val activeCategoryItems: List<YTItem> =
        if (!isAllMode && !isExternalFilter) {
            if (selectedFilter?.value == OnlineSearchViewModel.COMBINED_PLAYLISTS_FILTER_VALUE) {
                val fromVm = if (vmMatchesQuery) viewModel.combinedPlaylistItems() else emptyList()
                if (fromVm.isNotEmpty() || (vmMatchesQuery && viewModel.isCombinedPlaylistsLoaded())) {
                    fromVm
                } else {
                    overview.playlists
                }
            } else {
                val fromVm = if (vmMatchesQuery) viewModel.viewStateMap[selectedFilter?.value]?.items else null
                fromVm ?: when (selectedFilter) {
                    YouTube.SearchFilter.FILTER_SONG -> overview.songs
                    YouTube.SearchFilter.FILTER_ARTIST -> overview.artists
                    YouTube.SearchFilter.FILTER_ALBUM -> overview.albums
                    YouTube.SearchFilter.FILTER_COMMUNITY_PLAYLIST -> overview.playlists
                    else -> emptyList()
                }
            }
        } else {
            emptyList()
        }
    val filterLoaded =
        vmMatchesQuery &&
            selectedFilter != null &&
            if (selectedFilter?.value == OnlineSearchViewModel.COMBINED_PLAYLISTS_FILTER_VALUE) {
                viewModel.isCombinedPlaylistsLoaded()
            } else {
                viewModel.viewStateMap.containsKey(selectedFilter?.value)
            }
    val currentFilter = selectedFilter
    val filterFailure =
        if (vmMatchesQuery && currentFilter != null && !isExternalFilter) {
            viewModel.failureOf(currentFilter)
        } else {
            null
        }
    return SearchClassicResultsUiState(
        activeQuery = activeQuery,
        isSubmitted = isSubmitted,
        selectedFilter = selectedFilter,
        overview = overview,
        sectionOrder = sectionOrder,
        effectiveSummaryPresent = effectiveSummaryPresent,
        liveLoading = liveLoading,
        vmMatchesQuery = vmMatchesQuery,
        activeCategoryItems = activeCategoryItems,
        filterLoaded = filterLoaded,
        filterFailure = filterFailure,
        allFailure = if (vmMatchesQuery && isAllMode && !overview.hasAnyResult) viewModel.allModeFailure() else null,
        loadMoreFailure = if (vmMatchesQuery) viewModel.loadMoreFailureOf(selectedFilter) else null,
        isLoadingMore = if (vmMatchesQuery) viewModel.isLoadingMore(selectedFilter) else false,
        hasExternalSearchModules = viewModel.hasExternalSearchModules,
        externalTracks = if (isExternalFilter) viewModel.externalTracks else emptyList(),
        externalLoading = if (isExternalFilter) viewModel.externalLoading else false,
    )
}

@Composable
private fun SearchClassicResultsContent(
    uiState: SearchClassicResultsUiState,
    currentTrackIdProvider: () -> String?,
    isPlayingProvider: () -> Boolean,
    topPadding: Dp,
    bottomPadding: Dp,
    imeVisible: Boolean,
    searchFeedHaze: HazeState,
    searchFeedSharedBlur: VibraSharedBlurLayer,
    isActiveBlurSource: Boolean,
    isTransitioning: () -> Boolean,
    onSelectFilter: (YouTube.SearchFilter?) -> Unit,
    onRetry: () -> Unit,
    onLoadMore: (isRetry: Boolean) -> Unit,
    onListBusyChanged: (Boolean) -> Unit,
    onItemClick: (YTItem) -> Unit,
    onExternalTrackClick: (app.vibra.modules.core.ExternalCatalogTrack) -> Unit,
    onPlayTopResult: (YTItem) -> Unit,
    onItemLongClick: (YTItem) -> Unit,
    onMoodClick: (NoirMoodSpec, Rect?, Rect?) -> Unit,
) {
    val selectedFilter = uiState.selectedFilter
    val overview = uiState.overview
    val sectionOrder = uiState.sectionOrder
    val activeCategoryItems = uiState.activeCategoryItems
    val isAllMode = selectedFilter == null
    val isGroupedFilteredTab =
        !isAllMode &&
            selectedFilter != YouTube.SearchFilter.FILTER_SONG &&
            selectedFilter.value != OnlineSearchViewModel.EXTERNAL_FILTER_VALUE
    val view = LocalView.current
    val keyboard = LocalSoftwareKeyboardController.current
    val radii = LocalVibraRadii.current
    val searchGlassFill = VibraTheme.colors.searchGlassFill
    val moodSpecs = rememberNoirMoods()
    val listState = rememberLazyListState()
    val topEdgeAlpha = rememberSearchTopEdgeAlpha(listState)
    val listBusy by remember(listState) {
        derivedStateOf { listState.isScrollInProgress || listState.firstVisibleItemIndex > 0 }
    }
    LaunchedEffect(listBusy) {
        onListBusyChanged(listBusy)
    }
    DisposableEffect(Unit) {
        onDispose { onListBusyChanged(false) }
    }
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) keyboard?.hide()
    }

    // Scroll cleanly back to the top whenever the active category chip changes.
    LaunchedEffect(selectedFilter) {
        if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
            listState.scrollToItem(0)
        }
    }

    val shouldLoadMore by
        remember(listState, selectedFilter, activeCategoryItems.size, uiState.loadMoreFailure, uiState.isLoadingMore) {
            derivedStateOf {
                if (selectedFilter == null ||
                    selectedFilter.value == OnlineSearchViewModel.EXTERNAL_FILTER_VALUE ||
                    uiState.loadMoreFailure != null ||
                    uiState.isLoadingMore
                ) {
                    false
                } else {
                    val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                    activeCategoryItems.isNotEmpty() && lastVisible >= activeCategoryItems.size - 3
                }
            }
        }
    LaunchedEffect(shouldLoadMore, selectedFilter, uiState.vmMatchesQuery) {
        if (shouldLoadMore && uiState.vmMatchesQuery) {
            onLoadMore(false)
        }
    }

    val resources = LocalResources.current
    val totalCount =
        if (isAllMode) {
            (if (overview.topResult != null) 1 else 0) +
                overview.songs.size +
                overview.artists.size +
                overview.albums.size +
                overview.playlists.size
        } else {
            activeCategoryItems.size
        }
    LaunchedEffect(totalCount, uiState.activeQuery) {
        if (totalCount > 0) {
            val announcement =
                resources.getQuantityString(R.plurals.vibra_search_results_count, totalCount, totalCount)
            view.announceForAccessibility(announcement)
        }
    }

    val chipsBottomClearance = bottomPadding + VibraDimens.ChipHeight + 28.dp
    val allFailure = uiState.allFailure
    val interactive = LocalSearchLayerInteractive.current
    val feedTopPadding = topPadding + 14.dp
    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .then(
                        if (isActiveBlurSource) {
                            Modifier.vibraSharedBlurSource(
                                layer = searchFeedSharedBlur,
                                enabled = { !isTransitioning() },
                            )
                        } else {
                            Modifier
                        },
                    ),
        ) {
            if (isGroupedFilteredTab && activeCategoryItems.isNotEmpty()) {
                VibraVirtualizedGlassGroupBackdrop(
                    listState = listState,
                    horizontalPadding = VibraDimens.Gutter,
                    topContentPadding = feedTopPadding,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            CompositionLocalProvider(LocalVirtualizedGlassBackingActive provides isGroupedFilteredTab) {
                LazyColumn(
                    state = listState,
                    userScrollEnabled = interactive,
                    contentPadding =
                        PaddingValues(
                            start = VibraDimens.Gutter,
                            end = VibraDimens.Gutter,
                            top = feedTopPadding,
                            bottom = chipsBottomClearance,
                        ),
                    verticalArrangement = if (isAllMode) Arrangement.spacedBy(12.dp) else Arrangement.Top,
                    modifier = Modifier.fillMaxSize(),
                ) {
            if (isAllMode && allFailure != null && !overview.hasAnyResult) {
                item(key = "offline_error", contentType = "message") {
                    VibraMessageCard(
                        title = stringResource(R.string.vibra_search_online_error),
                        body = stringResource(allFailure),
                        action = {
                            VibraPrimaryWhiteButton(
                                text = stringResource(R.string.vibra_search_retry),
                                onClick = onRetry,
                            )
                        },
                    )
                }
            } else if (isAllMode) {
                if (overview.topResult != null) {
                    item(key = "top_result_${overview.topResult.id}", contentType = "top_result") {
                        TopResultGlassCard(
                            item = overview.topResult,
                            currentTrackIdProvider = currentTrackIdProvider,
                            isPlayingProvider = isPlayingProvider,
                            onClick = { onItemClick(overview.topResult) },
                            onPlayClick = { onPlayTopResult(overview.topResult) },
                            onLongClick = { onItemLongClick(overview.topResult) },
                        )
                    }
                }

                // Emit sections in strictly committed append-only order so late async arrivals
                // NEVER insert above already-visible sections and shift targets under the thumb.
                sectionOrder.forEach { sectionKind ->
                    when (sectionKind) {
                        SearchOverviewSectionKind.SONGS -> {
                            if (overview.songs.isNotEmpty()) {
                                item(key = "section_songs", contentType = "section_card") {
                                    SearchSectionGlassCard(
                                        title = stringResource(R.string.songs),
                                        items = overview.songs.take(4),
                                        showSeeAll = overview.songs.size > 3 || uiState.isSubmitted,
                                        currentTrackIdProvider = currentTrackIdProvider,
                                        isPlayingProvider = isPlayingProvider,
                                        onSeeAll = { onSelectFilter(YouTube.SearchFilter.FILTER_SONG) },
                                        onItemClick = onItemClick,
                                        onItemLongClick = onItemLongClick,
                                    )
                                }
                            }
                        }

                        SearchOverviewSectionKind.ARTISTS -> {
                            if (overview.artists.isNotEmpty()) {
                                item(key = "section_artists", contentType = "section_card") {
                                    SearchSectionGlassCard(
                                        title = stringResource(R.string.artists),
                                        items = overview.artists.take(3),
                                        showSeeAll = overview.artists.size > 2 || uiState.isSubmitted,
                                        currentTrackIdProvider = currentTrackIdProvider,
                                        isPlayingProvider = isPlayingProvider,
                                        onSeeAll = { onSelectFilter(YouTube.SearchFilter.FILTER_ARTIST) },
                                        onItemClick = onItemClick,
                                        onItemLongClick = onItemLongClick,
                                    )
                                }
                            }
                        }

                        SearchOverviewSectionKind.ALBUMS -> {
                            if (overview.albums.isNotEmpty()) {
                                item(key = "section_albums", contentType = "section_card") {
                                    SearchSectionGlassCard(
                                        title = stringResource(R.string.albums),
                                        items = overview.albums.take(4),
                                        showSeeAll = overview.albums.size > 3 || uiState.isSubmitted,
                                        currentTrackIdProvider = currentTrackIdProvider,
                                        isPlayingProvider = isPlayingProvider,
                                        onSeeAll = { onSelectFilter(YouTube.SearchFilter.FILTER_ALBUM) },
                                        onItemClick = onItemClick,
                                        onItemLongClick = onItemLongClick,
                                    )
                                }
                            }
                        }

                        SearchOverviewSectionKind.PLAYLISTS -> {
                            if (overview.playlists.isNotEmpty()) {
                                item(key = "section_playlists", contentType = "section_card") {
                                    SearchSectionGlassCard(
                                        title = stringResource(R.string.playlists),
                                        items = overview.playlists.take(4),
                                        showSeeAll = overview.playlists.size > 3 || uiState.isSubmitted,
                                        currentTrackIdProvider = currentTrackIdProvider,
                                        isPlayingProvider = isPlayingProvider,
                                        onSeeAll = {
                                            onSelectFilter(
                                                YouTube.SearchFilter(OnlineSearchViewModel.COMBINED_PLAYLISTS_FILTER_VALUE),
                                            )
                                        },
                                        onItemClick = onItemClick,
                                        onItemLongClick = onItemLongClick,
                                    )
                                }
                            }
                        }
                    }
                }

                val stillLoadingAll =
                    !overview.hasAnyResult && (!uiState.effectiveSummaryPresent || uiState.liveLoading) && allFailure == null
                if (stillLoadingAll) {
                    item(key = "loading_results", contentType = "loading_skeleton") {
                        SearchGlassCard(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(8.dp)) {
                                repeat(4) { VibraSongRowSkeleton() }
                            }
                        }
                    }
                } else if (!overview.hasAnyResult) {
                    item(key = "no_results", contentType = "message") {
                        VibraMessageCard(
                            title = stringResource(R.string.vibra_search_no_results),
                            body = stringResource(R.string.vibra_search_no_results_body),
                        )
                    }
                }
            } else if (selectedFilter.value == OnlineSearchViewModel.EXTERNAL_FILTER_VALUE) {
                if (uiState.externalLoading && uiState.externalTracks.isEmpty()) {
                    item(key = "ext_loading", contentType = "loading_skeleton") {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            repeat(6) { VibraSongRowSkeleton() }
                        }
                    }
                } else if (uiState.externalTracks.isEmpty()) {
                    item(key = "ext_empty", contentType = "message") {
                        VibraMessageCard(
                            title = stringResource(R.string.vibra_search_no_results),
                            body = stringResource(R.string.vibra_search_no_results_body),
                        )
                    }
                } else {
                    item(key = "ext_hdr", contentType = "filtered_header") {
                        Text(
                            text = stringResource(R.string.vibra_filter_external),
                            style = MaterialTheme.typography.titleSmall,
                            color = VibraNoir.Muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 6.dp),
                        )
                    }
                    items(
                        items = uiState.externalTracks,
                        key = { "ext_${it.moduleId}_${it.trackId}" },
                        contentType = { "vibra_search_naked_song" },
                    ) { ext ->
                        val displaySong =
                            remember(ext) {
                                SongItem(
                                    id = ext.toExternalMediaId(),
                                    title = ext.title,
                                    artists = listOf(Artist(ext.artist, null)),
                                    duration = ext.durationMs?.let { (it / 1000L).toInt() },
                                    thumbnail = ext.artworkUrl.orEmpty(),
                                    explicit = false,
                                )
                            }
                        SearchNakedMediaRow(
                            item = displaySong,
                            currentTrackIdProvider = currentTrackIdProvider,
                            isPlayingProvider = isPlayingProvider,
                            artworkEntityKey = searchArtworkEntityKey(ext),
                            onClick = { onExternalTrackClick(ext) },
                            onLongClick = null,
                        )
                    }
                }
            } else {
                val activeFilter = selectedFilter
                val isSongsOnlyFilter = activeFilter == YouTube.SearchFilter.FILTER_SONG
                val filterFailure = uiState.filterFailure
                val filterLoaded = uiState.filterLoaded

                if (filterFailure != null && activeCategoryItems.isEmpty()) {
                    item(key = "flt_error", contentType = "message") {
                        VibraMessageCard(
                            title = stringResource(R.string.vibra_search_online_error),
                            body = stringResource(filterFailure),
                            action = {
                                VibraPrimaryWhiteButton(
                                    text = stringResource(R.string.vibra_search_retry),
                                    onClick = onRetry,
                                )
                            },
                        )
                    }
                } else if (activeCategoryItems.isEmpty() && !filterLoaded) {
                    item(key = "flt_loading", contentType = "loading_skeleton") {
                        if (isSongsOnlyFilter) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                repeat(6) { VibraSongRowSkeleton() }
                            }
                        } else {
                            SearchGlassCard(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(8.dp)) {
                                    repeat(5) { VibraSongRowSkeleton() }
                                }
                            }
                        }
                    }
                } else if (activeCategoryItems.isEmpty()) {
                    item(key = "flt_empty", contentType = "message") {
                        VibraMessageCard(
                            title = stringResource(R.string.vibra_search_no_results),
                            body = stringResource(R.string.vibra_search_no_results_body),
                        )
                    }
                } else if (isSongsOnlyFilter) {
                    item(key = "flt_songs_hdr", contentType = "filtered_header") {
                        Text(
                            text = stringResource(R.string.songs),
                            style = MaterialTheme.typography.titleSmall,
                            color = VibraNoir.Muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 6.dp),
                        )
                    }
                    items(
                        count = activeCategoryItems.size,
                        key = { idx -> "flt_${activeFilter.value}_${activeCategoryItems[idx].id}" },
                        contentType = { "vibra_search_naked_song" },
                    ) { idx ->
                        val item = activeCategoryItems[idx]
                        SearchNakedMediaRow(
                            item = item,
                            currentTrackIdProvider = currentTrackIdProvider,
                            isPlayingProvider = isPlayingProvider,
                            onClick = { onItemClick(item) },
                            onLongClick = { onItemLongClick(item) },
                        )
                    }
                } else {
                    val categoryTitleRes =
                        when {
                            activeFilter == YouTube.SearchFilter.FILTER_SONG -> R.string.songs
                            activeFilter == YouTube.SearchFilter.FILTER_ARTIST -> R.string.artists
                            activeFilter == YouTube.SearchFilter.FILTER_ALBUM -> R.string.albums
                            activeFilter == YouTube.SearchFilter.FILTER_COMMUNITY_PLAYLIST ||
                                activeFilter.value == OnlineSearchViewModel.COMBINED_PLAYLISTS_FILTER_VALUE -> R.string.playlists
                            else -> R.string.vibra_filter_all
                        }
                    item(
                        key = "flt_card_hdr_${activeFilter.value}",
                        contentType = VibraGlassItemContentType(GroupedItemPosition.First, "filtered_header"),
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .vibraGroupedGlassItem(
                                        position = GroupedItemPosition.First,
                                        radius = radii.glassCard,
                                        fill = searchGlassFill,
                                        showTopHairline = false,
                                    ).padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp),
                        ) {
                            Text(
                                text = stringResource(categoryTitleRes),
                                style = MaterialTheme.typography.titleSmall,
                                color = VibraNoir.Muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    items(
                        count = activeCategoryItems.size,
                        key = { idx -> "flt_${activeFilter.value}_${activeCategoryItems[idx].id}" },
                        contentType = { idx ->
                            val pos =
                                if (idx == activeCategoryItems.lastIndex) {
                                    GroupedItemPosition.Last
                                } else {
                                    GroupedItemPosition.Middle
                                }
                            VibraGlassItemContentType(pos, "vibra_search_filtered_row")
                        },
                    ) { idx ->
                        val item = activeCategoryItems[idx]
                        val pos =
                            if (idx == activeCategoryItems.lastIndex) {
                                GroupedItemPosition.Last
                            } else {
                                GroupedItemPosition.Middle
                            }
                        SearchGroupedMediaRow(
                            item = item,
                            position = pos,
                            currentTrackIdProvider = currentTrackIdProvider,
                            isPlayingProvider = isPlayingProvider,
                            onClick = { onItemClick(item) },
                            onLongClick = { onItemLongClick(item) },
                        )
                    }
                }

                val loadMoreFailure = uiState.loadMoreFailure
                if (loadMoreFailure != null && activeCategoryItems.isNotEmpty()) {
                    item(key = "flt_load_more_error_${activeFilter.value}", contentType = "message") {
                        Spacer(Modifier.height(12.dp))
                        VibraMessageCard(
                            title = stringResource(R.string.vibra_search_online_error),
                            body = stringResource(loadMoreFailure),
                            action = {
                                VibraPrimaryWhiteButton(
                                    text = stringResource(R.string.vibra_search_retry),
                                    onClick = { onLoadMore(true) },
                                )
                            },
                        )
                    }
                } else if (uiState.isLoadingMore && activeCategoryItems.isNotEmpty()) {
                    item(key = "flt_load_more_skeleton_${activeFilter.value}", contentType = "loading_skeleton") {
                        if (isSongsOnlyFilter) {
                            Column(modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                                repeat(3) { VibraSongRowSkeleton() }
                            }
                        } else {
                            Spacer(Modifier.height(12.dp))
                            SearchGlassCard(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(8.dp)) {
                                    repeat(3) { VibraSongRowSkeleton() }
                                }
                            }
                        }
                    }
                }
            }

            if (shouldShowSearchMoodGrid(SearchPresentationMode.ClassicResults, !isAllMode)) {
                moodGridItems(
                    moodSpecs = moodSpecs,
                    keyPrefix = "res_mood",
                    onMoodClick = onMoodClick,
                )
            }
                }
            }
        }

        SearchTopEdgeBlur(
            hazeState = searchFeedHaze,
            sharedBlur = searchFeedSharedBlur,
            height = topPadding + SearchTopEdgeFeatherReach,
            visibilityAlpha = topEdgeAlpha,
            modifier = Modifier.align(Alignment.TopCenter),
        )

        // Pure backColor bottom fade behind the Dock and Category Chips (zero blur behind Dock)
        SearchBottomEdgeBlur(
            hazeState = searchFeedHaze,
            sharedBlur = searchFeedSharedBlur,
            height = if (imeVisible) bottomPadding + VibraDimens.ChipHeight + 28.dp else bottomPadding + VibraDimens.ChipHeight + 40.dp,
            modifier = Modifier.align(Alignment.BottomCenter),
        )

        // Floating category chips with standalone 20 dp glass blur over pure backColor gradient
        val chipBackColor = VibraTheme.colors.back
        val chipBlurStack =
            remember(chipBackColor) {
                VibraBlurStackContext(accumulatedBlur = 0.dp, backgroundColor = chipBackColor)
            }
        CompositionLocalProvider(
            LocalVibraHazeState provides searchFeedHaze,
            LocalVibraSharedBlur provides searchFeedSharedBlur,
            LocalVibraBlurStack provides chipBlurStack,
        ) {
            LazyRow(
                userScrollEnabled = interactive,
                contentPadding = PaddingValues(horizontal = VibraDimens.Gutter),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(bottom = bottomPadding + 12.dp),
            ) {
                item(key = "f_all") {
                    VibraChip(
                        label = stringResource(R.string.vibra_filter_all),
                        selected = selectedFilter == null,
                        onClick = { onSelectFilter(null) },
                        useRealBlur = true,
                        blurRadius = VibraBlurTokens.SearchSurfaceBlur,
                        enabled = interactive,
                    )
                }
                val filters =
                    listOf(
                        YouTube.SearchFilter.FILTER_SONG to R.string.songs,
                        YouTube.SearchFilter.FILTER_ARTIST to R.string.artists,
                        YouTube.SearchFilter.FILTER_ALBUM to R.string.albums,
                        YouTube.SearchFilter(OnlineSearchViewModel.COMBINED_PLAYLISTS_FILTER_VALUE) to R.string.playlists,
                    )
                items(filters, key = { it.first.value }) { (filter, labelRes) ->
                    VibraChip(
                        label = stringResource(labelRes),
                        selected = selectedFilter == filter,
                        onClick = { onSelectFilter(filter) },
                        useRealBlur = true,
                        blurRadius = VibraBlurTokens.SearchSurfaceBlur,
                        enabled = interactive,
                    )
                }
                if (uiState.hasExternalSearchModules) {
                    item(key = "f_external") {
                        VibraChip(
                            label = stringResource(R.string.vibra_filter_external),
                            selected = selectedFilter?.value == OnlineSearchViewModel.EXTERNAL_FILTER_VALUE,
                            onClick = {
                                onSelectFilter(YouTube.SearchFilter(OnlineSearchViewModel.EXTERNAL_FILTER_VALUE))
                            },
                            useRealBlur = true,
                            blurRadius = VibraBlurTokens.SearchSurfaceBlur,
                            enabled = interactive,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Contextual Top Result card:
 * - Adapts artwork shape (circle for Artist, rounded square for Song/Album/Playlist),
 *   contextual metadata subtitle, and Play/Pause action to the item type.
 * - Places the app-standard media kind icon ([MediaCardKind.badgeIconRes]) to the LEFT
 *   of the result type title.
 */
@Composable
private fun TopResultGlassCard(
    item: YTItem,
    currentTrackIdProvider: () -> String?,
    isPlayingProvider: () -> Boolean,
    onClick: () -> Unit,
    onPlayClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val radii = LocalVibraRadii.current
    val hairlineStroke = VibraTheme.colors.cardHairlineStroke
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val kind = item.toMediaCardKind()
    val isArtist = kind == MediaCardKind.Artist
    val artworkShape = if (isArtist) CircleShape else radii.glassRowShape
    val kindLabel = kindLabelFor(kind)
    val contextualSubtitle =
        formatSearchSubtitle(
            kindLabel = kindLabel,
            secondaryDetail = item.subtitleText(),
        )

    val interactive = LocalSearchLayerInteractive.current
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .vibraPressScale(pressed && interactive, VibraPressScale.Card)
                .searchGlassCard(shape = radii.glassCardShape)
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    enabled = interactive,
                    role = Role.Button,
                    onClick = {
                        haptics.press()
                        onClick()
                    },
                    onLongClick = {
                        haptics.longPress()
                        onLongClick()
                    },
                ).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val (topKey, topAlias) = remember(item) { item.enrichmentLookupKeys() }
        val resolvedTopThumb =
            app.vibra.ui.components.rememberEnrichedArtworkUrl(
                entityKey = topKey,
                fallbackUrl = item.thumbnail,
                lookupAlias = topAlias,
            )
        VibraArtwork(
            url = resolvedTopThumb,
            shape = artworkShape,
            sizePx = 480,
            fallbackIcon = kind.defaultFallbackIcon,
            entityKey = searchArtworkEntityKey(item),
            modifier =
                Modifier
                    .size(76.dp)
                    .then(
                        if (hairlineStroke.alpha > 0f) {
                            Modifier.border(1.dp, hairlineStroke, artworkShape)
                        } else {
                            Modifier
                        },
                    ),
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = stringResource(R.string.vibra_top_result),
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 15.sp),
                color = VibraNoir.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = item.title,
                style =
                    MaterialTheme.typography.headlineSmall.copy(
                        fontSize = 20.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                color = VibraNoir.Accent,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    painter = painterResource(kind.badgeIconRes),
                    contentDescription = null,
                    tint = VibraNoir.Muted,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = contextualSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = VibraNoir.Secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        TopResultActionCircle(
            trackId = (item as? SongItem)?.id,
            currentTrackIdProvider = currentTrackIdProvider,
            isPlayingProvider = isPlayingProvider,
            onClick = onPlayClick,
        )
    }
}

@Composable
private fun TopResultActionCircle(
    trackId: String?,
    currentTrackIdProvider: () -> String?,
    isPlayingProvider: () -> Boolean,
    onClick: () -> Unit,
) {
    val isCurrentPlaying by
        remember(trackId, currentTrackIdProvider, isPlayingProvider) {
            derivedStateOf { trackId != null && currentTrackIdProvider() == trackId && isPlayingProvider() }
        }
    val icon = if (isCurrentPlaying) VibraIcons.Pause else VibraIcons.Play
    val contentDescription = stringResource(if (isCurrentPlaying) R.string.pause else R.string.play)
    val haptics = rememberVibraHaptics()
    val colors = VibraTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val interactive = LocalSearchLayerInteractive.current
    Box(
        modifier =
            Modifier
                .size(48.dp)
                .vibraPressScale(pressed && interactive, VibraPressScale.Icon)
                .clip(CircleShape)
                .background(
                    if (pressed && interactive) colors.nestedTapped else colors.controlSurface,
                    CircleShape,
                ).then(
                    if (colors.surfaceStroke.alpha > 0f) {
                        Modifier.border(1.dp, colors.surfaceStroke, CircleShape)
                    } else {
                        Modifier
                    },
                )
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    enabled = interactive,
                    role = Role.Button,
                    onClick = {
                        haptics.press()
                        onClick()
                    },
                ).semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = VibraNoir.Accent,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun SearchSectionGlassCard(
    title: String,
    items: List<YTItem>,
    showSeeAll: Boolean,
    currentTrackIdProvider: () -> String?,
    isPlayingProvider: () -> Boolean,
    onSeeAll: () -> Unit,
    onItemClick: (YTItem) -> Unit,
    onItemLongClick: (YTItem) -> Unit,
) {
    val interactive = LocalSearchLayerInteractive.current
    val haptics = rememberVibraHaptics()
    SearchGlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .padding(
                        start = 16.dp,
                        end = if (showSeeAll) 6.dp else 16.dp,
                        top = 2.dp,
                        bottom = 0.dp,
                    ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            // weight(fill = false): a long section title ellipsizes instead of pushing "See all"
            // (the next sibling) down to zero width.
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = VibraNoir.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (showSeeAll) {
                Box(
                    modifier =
                        Modifier
                            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(CircleShape)
                            .clickable(enabled = interactive, role = Role.Button) {
                                haptics.press()
                                onSeeAll()
                            }.padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.vibra_see_all),
                        style = MaterialTheme.typography.bodySmall,
                        color = VibraNoir.Muted,
                    )
                }
            }
        }

        Column(
            modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items.forEach { item ->
                key("sec_row_${item::class.simpleName}_${item.id}") {
                    SearchResultItemRow(
                        item = item,
                        currentTrackIdProvider = currentTrackIdProvider,
                        isPlayingProvider = isPlayingProvider,
                        thumbSize = 44.dp,
                        onClick = { onItemClick(item) },
                        onLongClick = { onItemLongClick(item) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchResultItemRow(
    item: YTItem,
    currentTrackIdProvider: () -> String?,
    isPlayingProvider: () -> Boolean,
    thumbSize: Dp,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    artworkEntityKey: String = searchArtworkEntityKey(item),
) {
    val interactive = LocalSearchLayerInteractive.current
    val radii = LocalVibraRadii.current
    val hairlineStroke = VibraTheme.colors.cardHairlineStroke
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val isActive by
        remember(item.id, currentTrackIdProvider) {
            derivedStateOf { currentTrackIdProvider() == item.id }
        }
    val kind = item.toMediaCardKind()
    val isArtist = kind == MediaCardKind.Artist
    val thumbShape = if (isArtist) CircleShape else radii.glassThumbShape
    val subtitle = formatSearchSubtitle(kindLabel = kindLabelFor(kind), secondaryDetail = item.subtitleText())

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = 58.dp)
                .vibraPressScale(pressed && interactive, VibraPressScale.Row)
                .clip(radii.glassRowShape)
                .background(
                    when {
                        pressed && interactive -> VibraNoir.TappedSurface
                        isActive -> Color.White.copy(alpha = 0.08f)
                        else -> Color.Transparent
                    },
                )
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    enabled = interactive,
                    onClick = {
                        haptics.press()
                        onClick()
                    },
                    onLongClick =
                        onLongClick?.let { longAction ->
                            {
                                haptics.longPress()
                                longAction()
                            }
                        },
                ).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val (rowKey, rowAlias) = remember(item) { item.enrichmentLookupKeys() }
        val resolvedRowThumb =
            app.vibra.ui.components.rememberEnrichedArtworkUrl(
                entityKey = rowKey,
                fallbackUrl = item.thumbnail,
                lookupAlias = rowAlias,
            )
        Box(
            modifier =
                Modifier
                    .size(thumbSize)
                    .clip(thumbShape)
                    .then(
                        if (hairlineStroke.alpha > 0f) {
                            Modifier.border(0.5.dp, hairlineStroke, thumbShape)
                        } else {
                            Modifier
                        },
                    ),
            contentAlignment = Alignment.Center,
        ) {
            VibraArtwork(
                url = resolvedRowThumb,
                shape = thumbShape,
                sizePx = SmallArtworkPx,
                fallbackIcon = kind.defaultFallbackIcon,
                entityKey = artworkEntityKey,
                modifier = Modifier.fillMaxSize(),
            )
            if (isActive && item is SongItem) {
                val activeColor = app.vibra.ui.components.vibraNowPlayingAccentColor()
                val playing by remember(isPlayingProvider) { derivedStateOf { isPlayingProvider() } }
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.52f)),
                    contentAlignment = Alignment.Center,
                ) {
                    app.vibra.ui.components.VibraNowPlayingEqualizer(
                        isPlaying = playing,
                        color = activeColor,
                        size = 16.dp,
                    )
                }
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp),
                color =
                    if (isActive && item is SongItem) {
                        app.vibra.ui.components.vibraNowPlayingAccentColor()
                    } else {
                        VibraNoir.Accent
                    },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (item is SongItem) {
                app.vibra.ui.components.VibraTrackSubtitleRow(
                    subtitle = subtitle,
                    songId = item.id,
                    isExplicit = item.explicit,
                    textStyle = MaterialTheme.typography.bodySmall,
                    color = VibraNoir.Secondary,
                )
            } else {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = VibraNoir.Secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SearchNakedMediaRow(
    item: YTItem,
    currentTrackIdProvider: () -> String?,
    isPlayingProvider: () -> Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    artworkEntityKey: String = searchArtworkEntityKey(item),
) {
    val highlightBleed = 8.dp
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(vertical = 1.dp)
                .layout { measurable, constraints ->
                    val bleedPx = highlightBleed.roundToPx()
                    val widenedMax =
                        if (constraints.hasBoundedWidth) {
                            constraints.maxWidth + bleedPx * 2
                        } else {
                            constraints.maxWidth
                        }
                    val widenedMin =
                        if (constraints.hasBoundedWidth) {
                            (constraints.minWidth + bleedPx * 2).coerceAtMost(widenedMax)
                        } else {
                            constraints.minWidth
                        }
                    val placeable =
                        measurable.measure(
                            constraints.copy(minWidth = widenedMin, maxWidth = widenedMax),
                        )
                    val reportedWidth =
                        if (constraints.hasBoundedWidth) {
                            constraints.maxWidth
                        } else {
                            (placeable.width - bleedPx * 2).coerceAtLeast(0)
                        }
                    layout(reportedWidth, placeable.height) {
                        placeable.place(-bleedPx, 0)
                    }
                },
    ) {
        SearchResultItemRow(
            item = item,
            currentTrackIdProvider = currentTrackIdProvider,
            isPlayingProvider = isPlayingProvider,
            thumbSize = 44.dp,
            onClick = onClick,
            onLongClick = onLongClick,
            artworkEntityKey = artworkEntityKey,
        )
    }
}

@Composable
private fun SearchGroupedMediaRow(
    item: YTItem,
    position: GroupedItemPosition,
    currentTrackIdProvider: () -> String?,
    isPlayingProvider: () -> Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val radii = LocalVibraRadii.current
    val searchGlassFill = VibraTheme.colors.searchGlassFill
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .vibraGroupedGlassItem(
                    position = position,
                    radius = radii.glassCard,
                    fill = searchGlassFill,
                    showTopHairline = false,
                ).padding(
                    start = 8.dp,
                    end = 8.dp,
                    top = if (position == GroupedItemPosition.First || position == GroupedItemPosition.Single) 6.dp else 1.dp,
                    bottom = if (position == GroupedItemPosition.Last || position == GroupedItemPosition.Single) 10.dp else 1.dp,
                ),
    ) {
        SearchResultItemRow(
            item = item,
            currentTrackIdProvider = currentTrackIdProvider,
            isPlayingProvider = isPlayingProvider,
            thumbSize = 44.dp,
            onClick = onClick,
            onLongClick = onLongClick,
        )
    }
}

@Composable
private fun SearchBadgeCircle(
    @DrawableRes icon: Int,
) {
    val hairlineStroke = VibraTheme.colors.cardHairlineStroke
    Box(
        modifier =
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(VibraNoir.BadgeFill, CircleShape)
                .then(
                    if (hairlineStroke.alpha > 0f) {
                        Modifier.border(0.5.dp, hairlineStroke, CircleShape)
                    } else {
                        Modifier
                    },
                ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = VibraNoir.Muted,
            modifier = Modifier.size(19.dp),
        )
    }
}

private val SearchTopEdgeFeatherReach = 68.dp

/**
 * Unified progressive top edge blur + strong Noir scrim spanning edge-to-edge behind the status
 * bar via [VibraEdgeFade], matching Home / Profile / Browse / Detail screens across VIBRA.
 */
@Composable
private fun SearchTopEdgeBlur(
    hazeState: HazeState,
    sharedBlur: VibraSharedBlurLayer,
    height: Dp,
    visibilityAlpha: () -> Float,
    modifier: Modifier = Modifier,
) {
    val chromeBlurEnabled = LocalChromeBlurEnabled.current
    CompositionLocalProvider(
        LocalVibraHazeState provides hazeState,
        LocalVibraSharedBlur provides sharedBlur,
    ) {
        VibraEdgeFade(
            edge = EdgePosition.Top,
            height = height,
            visibilityAlpha = visibilityAlpha,
            aggressiveTopScrim = true,
            enableBlur = chromeBlurEnabled,
            modifier = modifier,
        )
    }
}

/**
 * Pure [VibraTheme.colors.back] bottom fade behind the Dock and Category Chips (zero GPU blur),
 * keeping blur exclusively on the floating Dock pills and chips for crisp separation and
 * consistent visuals across all graphics tiers and Power Save.
 */
@Composable
private fun SearchBottomEdgeBlur(
    @Suppress("UNUSED_PARAMETER") hazeState: HazeState,
    @Suppress("UNUSED_PARAMETER") sharedBlur: VibraSharedBlurLayer,
    height: Dp,
    modifier: Modifier = Modifier,
) {
    val backColor = VibraTheme.colors.back
    val scrimBrush =
        remember(backColor) {
            Brush.verticalGradient(
                0.00f to Color.Transparent,
                0.24f to backColor.copy(alpha = 0.24f),
                0.56f to backColor.copy(alpha = 0.68f),
                0.84f to backColor.copy(alpha = 0.92f),
                1.00f to backColor.copy(alpha = 0.96f),
            )
        }
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(height)
                .clearAndSetSemantics { }
                .background(scrimBrush),
    )
}

private val MoodGridSpacing = 8.dp

private fun LazyListScope.moodGridItems(
    moodSpecs: List<NoirMoodSpec>,
    keyPrefix: String,
    onMoodClick: (NoirMoodSpec, Rect?, Rect?) -> Unit,
    virtualized: Boolean = false,
) {
    val pairs = moodSpecs.chunked(2)
    if (virtualized) {
        itemsIndexed(
            items = pairs,
            key = { rowIndex, _ -> "${keyPrefix}_row_$rowIndex" },
            contentType = { _, _ -> "vibra_mood_row" },
        ) { rowIndex, pair ->
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(top = if (rowIndex == 0) 0.dp else MoodGridSpacing),
                horizontalArrangement = Arrangement.spacedBy(MoodGridSpacing),
            ) {
                pair.forEach { mood ->
                    MoodGlassCard(
                        mood = mood,
                        onClick = { shapeBounds, titleBounds -> onMoodClick(mood, shapeBounds, titleBounds) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    } else {
        item(key = "${keyPrefix}_grid", contentType = "vibra_mood_grid") {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(MoodGridSpacing),
            ) {
                pairs.forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(MoodGridSpacing),
                    ) {
                        pair.forEach { mood ->
                            MoodGlassCard(
                                mood = mood,
                                onClick = { shapeBounds, titleBounds -> onMoodClick(mood, shapeBounds, titleBounds) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/**
 * Mood card matching the reference 1:1:
 * - Smoked Noir glass container (22 dp corners, 1 dp specular rim) cleanly clipping contents.
 * - Oversized MD3 Expressive [MoodOrganicShape] radiating from and cropped cleanly at bottom-left
 *   with a vibrant, luminous highlight-to-color gradient.
 * - Clean title vertically centered on the right half with uniform, balanced padding.
 * - Captures exact window bounds of shape and title (zero recompositions) for 0-Lookahead flight.
 */
@Composable
private fun MoodGlassCard(
    mood: NoirMoodSpec,
    onClick: (shapeBounds: Rect?, titleBounds: Rect?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val radii = LocalVibraRadii.current
    val haptics = rememberVibraHaptics()
    val boundsHolder = remember(mood.id) { MoodCardBoundsHolder() }
    val interactionSource = remember { MutableInteractionSource() }

    val interactive = LocalSearchLayerInteractive.current
    Box(
        modifier =
            modifier
                .height(90.dp)
                .vibraPressScale(interactionSource, enabled = interactive, scale = VibraPressScale.Card)
                .searchGlassCard(shape = radii.glassCardShape)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    enabled = interactive,
                    role = Role.Button,
                    onClick = {
                        haptics.press()
                        onClick(boundsHolder.resolveShapeBounds(), boundsHolder.resolveTitleBounds())
                    },
                ),
    ) {
        // Reusable MD3 Expressive organic shape anchored and cropped cleanly along the bottom-left corner.
        // wrapContentSize(unbounded = true) prevents the 90 dp card height from clamping
        // the 124 dp square into a 124x90 vertically squished box.
        MoodOrganicShape(
            polygon = mood.polygon,
            baseColor = mood.baseColor,
            highlightColor = mood.highlightColor,
            modifier =
                Modifier
                    .align(Alignment.BottomStart)
                    .offset(x = (-46).dp, y = 34.dp)
                    .wrapContentSize(align = Alignment.BottomStart, unbounded = true)
                    .size(124.dp)
                    .onPlaced { coords ->
                        boundsHolder.shapeCoords = coords
                    },
        )

        // Vertically centered label on the right half with uniform horizontal breathing room
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(start = 84.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = mood.title,
                style =
                    MaterialTheme.typography.titleLarge.copy(
                        fontSize = 17.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = (-0.2).sp,
                    ),
                color = VibraNoir.Accent,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier =
                    Modifier.onPlaced { coords ->
                        boundsHolder.titleCoords = coords
                    },
            )
        }
    }
}

private fun YTItem.toMediaCardKind(): MediaCardKind =
    when (this) {
        is ArtistItem -> MediaCardKind.Artist
        is AlbumItem -> MediaCardKind.Album
        is PlaylistItem -> MediaCardKind.Playlist
        else -> MediaCardKind.Song
    }

@Composable
private fun kindLabelFor(kind: MediaCardKind): String =
    when (kind) {
        MediaCardKind.Artist -> stringResource(R.string.vibra_search_kind_artist)
        MediaCardKind.Song -> stringResource(R.string.vibra_search_kind_song)
        MediaCardKind.Album -> stringResource(R.string.vibra_search_kind_album)
        MediaCardKind.Playlist -> stringResource(R.string.vibra_search_kind_playlist)
        MediaCardKind.Podcast -> stringResource(R.string.vibra_search_kind_podcast)
    }

@Composable
private fun rememberNoirMoods(): List<NoirMoodSpec> {
    val presets = VibraEmotionalShapes.SearchMoodPresets
    val descriptors = remember(presets) { presets.map { MoodDescriptor.fromPreset(it) } }
    val localizedTitles = descriptors.map { it.localizedTitle() }
    return remember(presets, localizedTitles) {
        presets.mapIndexed { index, preset ->
            NoirMoodSpec(
                id = preset.id,
                title = localizedTitles[index],
                baseColor = preset.base,
                highlightColor = preset.highlight,
                polygon = preset.polygon,
                descriptor = descriptors[index],
            )
        }
    }
}
