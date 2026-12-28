/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)

package app.vibra.ui.search

import android.net.Uri
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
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
import app.vibra.search.searchErrorMessageRes
import app.vibra.search.toRecentSearchMediaItem
import app.vibra.ui.components.GroupedItemPosition
import app.vibra.ui.components.LocalVibraBlurStack
import app.vibra.ui.components.LocalVibraHazeState
import app.vibra.ui.components.LocalVibraSharedBlur
import app.vibra.ui.components.MediaCardKind
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.EdgePosition
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraBlurStackContext
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.VibraChip
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.components.VibraMessageCard
import app.vibra.ui.components.VibraPrimaryWhiteButton
import app.vibra.ui.components.VibraRenderMode
import app.vibra.ui.components.VibraSharedBlurLayer
import app.vibra.ui.components.VibraSongRowSkeleton
import app.vibra.ui.components.LocalChromeBlurEnabled
import app.vibra.ui.components.rememberVibraRenderMode
import app.vibra.ui.components.rememberVibraSharedBlurLayer
import app.vibra.ui.components.vibraGlassCard
import app.vibra.ui.components.vibraGlassItems
import app.vibra.ui.components.vibraGlassSurface
import app.vibra.ui.components.vibraGroupedGlassItem
import app.vibra.ui.components.vibraSharedBlurSource
import app.vibra.ui.dock.DockMode
import app.vibra.ui.components.vibraSharedGraduatedEdgeSample
import app.vibra.ui.components.vibraSharedMaskedEdgeSample
import app.vibra.ui.detail.VibraAutoDjBlurCrossfade
import app.vibra.ui.detail.VibraRevealTokens
import app.vibra.ui.detail.vibraBlurRevealOnChange
import app.vibra.ui.dock.SearchPhase
import app.vibra.ui.dock.VibraDockState
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.home.subtitleText
import app.vibra.ui.mood.MoodOrganicShape
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.VibraPressScale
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
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.hazeSource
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

/**
 * Unified Noir glass card for Search surfaces: samples the single frozen [searchBackdropBlur]
 * layer behind Search (0.00 ms per-frame blur cost!) so every card has crisp frosted glass over
 * the darkened app background while the empty margins stay darkened with 0 full-screen blur.
 */
private fun Modifier.searchGlassCard(
    shape: Shape? = null,
    fill: Color = VibraNoir.Surface,
): Modifier =
    composed {
        val resolvedShape = shape ?: LocalVibraRadii.current.glassCardShape
        if (LocalVibraSharedBlur.current != null) {
            this.vibraGlassSurface(
                shape = resolvedShape,
                blurRadius = VibraBlurTokens.SearchSurfaceBlur,
                tint = fill,
                strokeColor = VibraNoir.SurfaceStroke,
            )
        } else {
            this.vibraGlassCard(shape = resolvedShape, fill = fill, stroke = VibraNoir.SurfaceStroke)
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
    searchFeedHaze: HazeState = rememberHazeState(),
    searchBackdropBlur: VibraSharedBlurLayer? = null,
    searchFeedSharedBlur: VibraSharedBlurLayer = rememberVibraSharedBlurLayer("SearchFeed", minCaptureIntervalMs = 32L),
    suggestionViewModel: OnlineSearchSuggestionViewModel = hiltViewModel(),
    resultsViewModel: OnlineSearchViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val database = LocalDatabase.current
    val playback = LocalPlaybackFacade.current
    val currentId = playback?.resolvedMediaMetadata?.collectAsStateWithLifecycle()?.value?.id
    val isPlaying = playback?.isPlaying?.collectAsStateWithLifecycle()?.value == true
    val actions = rememberVibraItemActions(navController, scope = suggestionViewModel.viewModelScope)
    val suggestionState by suggestionViewModel.viewState.collectAsStateWithLifecycle()
    val liveExtras by suggestionViewModel.extras.collectAsStateWithLifecycle()
    val selectedFilter by resultsViewModel.filter.collectAsStateWithLifecycle()
    val pauseSearchHistory by rememberVibraSetting(PauseSearchHistoryKey, defaultValue = false)
    val recentStore = remember(context) { RecentSearchItemsStore.get(context) }
    val recentMedia by recentStore.items.collectAsStateWithLifecycle()
    val keyboard = LocalSoftwareKeyboardController.current
    val imeVisible = WindowInsets.isImeVisible
    val view = LocalView.current

    val queryText = dock.query.text
    val normalizedQuery = remember(queryText) { normalizeSearchWhitespace(queryText) }
    val isSubmitted = dock.searchPhase == SearchPhase.Results && dock.submittedQuery.isNotBlank()

    LaunchedEffect(isActive) {
        if (!isActive) {
            suggestionViewModel.cancel()
            resultsViewModel.cancelSearch()
        }
    }

    LaunchedEffect(isActive, queryText) {
        if (!isActive) return@LaunchedEffect
        suggestionViewModel.updateQuery(queryText)
        if (dock.searchPhase != SearchPhase.Results && resultsViewModel.filter.value != null) {
            resultsViewModel.filter.value = null
        }
    }
    val liveSummary = liveExtras.summaryPage.takeIf { liveExtras.query == normalizedQuery }
    val liveRecommended = if (liveExtras.query == normalizedQuery) liveExtras.recommendedItems else emptyList()
    val liveTopResult =
        remember(normalizedQuery, liveSummary, isSubmitted) {
            if (isSubmitted) {
                null
            } else {
                resolveTopResult(normalizedQuery, liveSummary, requireLiveConfidence = true)
            }
        }

    LaunchedEffect(dock.searchPhase, dock.submittedQuery) {
        if (dock.searchPhase == SearchPhase.Results && dock.submittedQuery.isNotBlank()) {
            val normalizedSubmitted = normalizeSearchWhitespace(dock.submittedQuery)
            val matchingSeed = liveExtras.summaryPage.takeIf { liveExtras.query.equals(normalizedSubmitted, ignoreCase = true) }
            resultsViewModel.submitQuery(normalizedSubmitted, seedSummary = matchingSeed)
        }
    }

    val rawPresentationMode =
        resolveSearchPresentationMode(
            query = normalizedQuery,
            isSubmitted = isSubmitted,
            hasActiveCategoryFilter = selectedFilter != null,
            liveTopResult = liveTopResult,
        )
    // Anti-CLS mid-tap guard: while the user is actively touching the typing suggestions card,
    // never hijack the screen from TypingWithoutTopResult -> ClassicResults under their thumb.
    var isOverlayPointerDown by remember { mutableStateOf(false) }
    var committedMode by remember { mutableStateOf(rawPresentationMode) }
    LaunchedEffect(rawPresentationMode, isOverlayPointerDown, isSubmitted, normalizedQuery) {
        val allowTransition =
            !isOverlayPointerDown ||
                isSubmitted ||
                rawPresentationMode == SearchPresentationMode.Idle ||
                committedMode != SearchPresentationMode.TypingWithoutTopResult
        if (allowTransition) {
            committedMode = rawPresentationMode
        }
    }
    val presentationMode = committedMode

    // Keep full category lists hydrated whenever classic results are active (submitted or live filtered).
    val activeQueryForResults = if (isSubmitted) dock.submittedQuery else normalizedQuery
    LaunchedEffect(presentationMode, activeQueryForResults, selectedFilter) {
        if (presentationMode == SearchPresentationMode.ClassicResults && activeQueryForResults.isNotBlank()) {
            if (isSubmitted || selectedFilter != null) {
                val matchingSeed = liveSummary.takeIf { activeQueryForResults.equals(normalizedQuery, ignoreCase = true) }
                resultsViewModel.submitQuery(activeQueryForResults, seedSummary = matchingSeed)
            }
        }
    }

    val recordOpenedItem: (YTItem) -> Unit = { item ->
        if (!pauseSearchHistory) {
            item.toRecentSearchMediaItem()?.let(recentStore::record)
        }
    }

    val openItemAndDismiss: (YTItem) -> Unit = { item ->
        recordOpenedItem(item)
        actions.open(item)
        if (!(item is SongItem && item.id == currentId)) onDismiss()
    }

    val openExternalTrackAndDismiss: (app.vibra.modules.core.ExternalCatalogTrack) -> Unit = { track ->
        actions.playExternalTrack(track)
        if (track.toExternalMediaId() != currentId) onDismiss()
    }

    val playTopResult: (YTItem) -> Unit = { item ->
        recordOpenedItem(item)
        if (item is SongItem) {
            actions.open(item)
            if (item.id != currentId) onDismiss()
        } else {
            actions.play(item)
            onDismiss()
        }
    }

    val openRecentMedia: (RecentSearchMediaItem) -> Unit = { media ->
        keyboard?.hide()
        if (!pauseSearchHistory) recentStore.record(media.copy(timestampMs = System.currentTimeMillis()))
        when (media.kind) {
            MediaCardKind.Artist -> {
                navController.navigateToArtist(media.id)
                onDismiss()
            }

            MediaCardKind.Album -> {
                navController.navigateToAlbum(media.id)
                onDismiss()
            }

            MediaCardKind.Playlist -> {
                navController.navigate("online_playlist/${Uri.encode(media.id)}")
                onDismiss()
            }

            MediaCardKind.Podcast -> {
                navController.navigate("podcast/${Uri.encode(media.id)}")
                onDismiss()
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
                if (media.id != currentId) onDismiss()
            }
        }
    }

    val moodFlight = LocalMoodFlight.current
    val reducedMotion = rememberReducedMotion()
    val onMoodClick: (NoirMoodSpec, Rect?, Rect?) -> Unit = { spec, shapeBounds, titleBounds ->
        keyboard?.hide()
        moodFlight?.startEntry(
            descriptor = spec.descriptor,
            shapeStartBounds = shapeBounds,
            titleStartBounds = titleBounds,
            reducedMotion = reducedMotion,
        )
        navController.navigate(VibraRoutes.mood(spec.id))
        onDismiss()
    }

    val selectCategoryFilter: (YouTube.SearchFilter?) -> Unit = { filter ->
        val normalizedTarget = normalizeSearchWhitespace(activeQueryForResults)
        if (normalizedTarget.isNotBlank() && !resultsViewModel.query.equals(normalizedTarget, ignoreCase = true)) {
            resultsViewModel.submitQuery(normalizedTarget)
        }
        resultsViewModel.filter.value = filter
    }

    val recentRows =
        remember(suggestionState.history, recentMedia) {
            buildRecentRows(history = suggestionState.history, media = recentMedia, limit = 6)
        }

    val interceptSearchInput = shouldInterceptSearchInput(isActive)
    CompositionLocalProvider(
        LocalVibraSharedBlur provides searchBackdropBlur,
        LocalSearchLayerInteractive provides interceptSearchInput,
    ) {
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
                .then(
                    if (interceptSearchInput) {
                        Modifier.pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Final)
                                    isOverlayPointerDown = event.changes.any { it.pressed }
                                }
                            }
                        }
                    } else {
                        Modifier
                    },
                ),
    ) {
        VibraAutoDjBlurCrossfade(
            targetState = presentationMode,
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopStart,
            maxBlur = VibraRevealTokens.RevealBlur,
            drift = VibraRevealTokens.SubtleDrift,
            durationMs = VibraRevealTokens.FastCrossfadeDurationMs,
        ) { mode ->
            when (mode) {
                SearchPresentationMode.Idle -> {
                    SearchIdleContent(
                        recentRows = recentRows,
                        bottomPadding = bottomDockPadding,
                        searchFeedHaze = searchFeedHaze,
                        searchFeedSharedBlur = searchFeedSharedBlur,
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
                        remember(liveRecommended, suggestionState.items) {
                            buildTypingQuickMatches(
                                recommendedItems = liveRecommended,
                                summaryItems = suggestionState.items,
                                limit = 4,
                            )
                        }
                    SearchTypingSuggestionsContent(
                        suggestions = suggestionState.suggestions.take(4),
                        quickMatches = quickMatches,
                        isLoading = suggestionState.isLoading || suggestionState.suggestionsLoading,
                        hasError = suggestionState.hasError && suggestionState.suggestionsError,
                        errorMessageRes = searchErrorMessageRes(suggestionState.error ?: suggestionState.suggestionsErrorCause),
                        bottomPadding = bottomDockPadding,
                        searchFeedHaze = searchFeedHaze,
                        searchFeedSharedBlur = searchFeedSharedBlur,
                        onFillQuery = { text ->
                            dock.onQueryChanged(TextFieldValue(text, TextRange(text.length)))
                        },
                        onSubmitText = { text ->
                            keyboard?.hide()
                            onSubmitQuery(text)
                        },
                        onItemClick = openItemAndDismiss,
                        onItemLongClick = { item -> actions.showMenu(item, onDismissed = onDismiss) },
                        onRetry = suggestionViewModel::retry,
                        onBackdropTap = {
                            if (imeVisible) keyboard?.hide() else onDismiss()
                        },
                    )
                }

                SearchPresentationMode.ClassicResults -> {
                    SearchClassicResultsContent(
                        activeQuery = activeQueryForResults,
                        isSubmitted = isSubmitted,
                        liveSummary = liveSummary,
                        liveTopResult = liveTopResult,
                        liveLoading = suggestionState.isLoading,
                        viewModel = resultsViewModel,
                        currentId = currentId,
                        isPlaying = isPlaying,
                        bottomPadding = bottomDockPadding,
                        searchFeedHaze = searchFeedHaze,
                        searchFeedSharedBlur = searchFeedSharedBlur,
                        onSelectFilter = selectCategoryFilter,
                        onItemClick = openItemAndDismiss,
                        onExternalTrackClick = openExternalTrackAndDismiss,
                        onPlayTopResult = playTopResult,
                        onItemLongClick = { item -> actions.showMenu(item, onDismissed = onDismiss) },
                        onMoodClick = onMoodClick,
                        isPointerDown = isOverlayPointerDown,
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
private fun SearchIdleContent(
    recentRows: List<RecentSearchRowModel>,
    bottomPadding: Dp,
    searchFeedHaze: HazeState,
    searchFeedSharedBlur: VibraSharedBlurLayer,
    onClickQuery: (String) -> Unit,
    onClickMedia: (RecentSearchMediaItem) -> Unit,
    onRemoveRow: (RecentSearchRowModel) -> Unit,
    onClearAll: () -> Unit,
    onMoodClick: (NoirMoodSpec, Rect?, Rect?) -> Unit,
) {
    val interactive = LocalSearchLayerInteractive.current
    val moodSpecs = rememberNoirMoods()
    val haptics = rememberVibraHaptics()
    val listState = rememberLazyListState()
    val showTopBlur by remember { derivedStateOf { listState.canScrollBackward } }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            userScrollEnabled = interactive,
            contentPadding =
                PaddingValues(
                    start = VibraDimens.Gutter,
                    end = VibraDimens.Gutter,
                    top = 14.dp,
                    bottom = bottomPadding + 20.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier =
                Modifier
                    .fillMaxSize()
                    .vibraSharedBlurSource(searchFeedSharedBlur),
        ) {
            if (recentRows.isEmpty()) {
                item(key = "first_use_hint") {
                    Text(
                        text = stringResource(R.string.vibra_search_first_use),
                        style = MaterialTheme.typography.bodyMedium,
                        color = VibraNoir.Muted,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                    )
                }
            } else {
                item(key = "recent_card") {
                    SearchGlassCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 10.dp, top = 14.dp, bottom = 6.dp),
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
                            Text(
                                text = stringResource(R.string.vibra_search_clear_recent),
                                style = MaterialTheme.typography.bodySmall,
                                color = VibraNoir.Muted,
                                modifier =
                                    Modifier
                                        .clip(CircleShape)
                                        .clickable(enabled = interactive, role = Role.Button) {
                                            haptics.press()
                                            onClearAll()
                                        }.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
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
            )
        }

        if (showTopBlur) {
            SearchTopEdgeBlur(
                hazeState = searchFeedHaze,
                sharedBlur = searchFeedSharedBlur,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }

        // Single-pass 20 dp frosted blur band behind the Dock so scrolled mood cards blur through the glass pills
        SearchBottomEdgeBlur(
            hazeState = searchFeedHaze,
            sharedBlur = searchFeedSharedBlur,
            height = bottomPadding + 34.dp,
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
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && interactive) 0.98f else 1f,
        animationSpec = VibraMotion.press(),
        label = "recentRowScale",
    )
    val removeDesc = stringResource(R.string.vibra_search_remove_recent, row.label)

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                }.clip(radii.glassRowShape)
                .background(if (pressed && interactive) VibraNoir.TappedSurface else Color.Transparent)
                .clickable(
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
                val thumbShape = if (isArtist) CircleShape else app.vibra.ui.theme.LocalVibraRadii.current.glassThumbShape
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
                    modifier =
                        Modifier
                            .size(44.dp)
                            .border(0.5.dp, VibraNoir.SurfaceStroke, thumbShape),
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
                    .size(40.dp)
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
    suggestions: List<String>,
    quickMatches: List<YTItem>,
    isLoading: Boolean,
    hasError: Boolean,
    errorMessageRes: Int,
    bottomPadding: Dp,
    searchFeedHaze: HazeState,
    searchFeedSharedBlur: VibraSharedBlurLayer,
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
    val listState = rememberLazyListState()
    val hasContent = suggestions.isNotEmpty() || quickMatches.isNotEmpty()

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
        val typingPhase =
            when {
                hasContent -> 1
                isLoading -> 0
                hasError -> 2
                else -> 3
            }

        // Scrollable LazyColumn anchored toward the bottom thumb zone when content fits the viewport.
        LazyColumn(
            state = listState,
            userScrollEnabled = interactive,
            contentPadding =
                PaddingValues(
                    start = VibraDimens.Gutter,
                    end = VibraDimens.Gutter,
                    top = 14.dp,
                    bottom = bottomPadding + 14.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom),
            modifier =
                Modifier
                    .fillMaxSize()
                    .vibraSharedBlurSource(searchFeedSharedBlur)
                    .vibraBlurRevealOnChange(
                        triggerKey = typingPhase,
                        maxBlur = VibraRevealTokens.SubtleBlur,
                        drift = VibraRevealTokens.SubtleDrift,
                        durationMs = VibraRevealTokens.FastCrossfadeDurationMs,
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
                                                .size(42.dp)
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
                                        isActive = false,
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
            }
        }

        SearchBottomEdgeBlur(
            hazeState = searchFeedHaze,
            sharedBlur = searchFeedSharedBlur,
            height = bottomPadding + 24.dp,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Composable
private fun SearchClassicResultsContent(
    activeQuery: String,
    isSubmitted: Boolean,
    liveSummary: moe.rukamori.archivetune.innertube.pages.SearchSummaryPage?,
    liveTopResult: YTItem?,
    liveLoading: Boolean,
    viewModel: OnlineSearchViewModel,
    currentId: String?,
    isPlaying: Boolean,
    bottomPadding: Dp,
    searchFeedHaze: HazeState,
    searchFeedSharedBlur: VibraSharedBlurLayer,
    onSelectFilter: (YouTube.SearchFilter?) -> Unit,
    onItemClick: (YTItem) -> Unit,
    onExternalTrackClick: (app.vibra.modules.core.ExternalCatalogTrack) -> Unit,
    onPlayTopResult: (YTItem) -> Unit,
    onItemLongClick: (YTItem) -> Unit,
    onMoodClick: (NoirMoodSpec, Rect?, Rect?) -> Unit,
    isPointerDown: Boolean = false,
) {
    val selectedFilter by viewModel.filter.collectAsStateWithLifecycle()
    val allSnapshot by viewModel.allSnapshot.collectAsStateWithLifecycle()
    val view = LocalView.current
    val radii = LocalVibraRadii.current
    val moodSpecs = rememberNoirMoods()
    val listState = rememberLazyListState()
    val showTopBlur by remember { derivedStateOf { listState.canScrollBackward } }
    val viewportBusy by remember(isPointerDown) {
        derivedStateOf {
            isPointerDown || listState.isScrollInProgress || listState.firstVisibleItemIndex > 0
        }
    }
    LaunchedEffect(viewportBusy) {
        viewModel.setViewportBusy(viewportBusy)
    }

    // Scroll cleanly back to the top whenever the active category chip changes.
    LaunchedEffect(selectedFilter) {
        if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
            listState.scrollToItem(0)
        }
    }

    val normalizedActive = remember(activeQuery) { normalizeSearchWhitespace(activeQuery) }
    val vmMatchesQuery = viewModel.query.equals(normalizedActive, ignoreCase = true)
    val snapshotMatchesQuery =
        allSnapshot.hasInitialCommit && allSnapshot.query.equals(normalizedActive, ignoreCase = true)

    // Atomic Anti-CLS overview:
    // - When OnlineSearchViewModel has committed its atomic snapshot (Top Result + sections together),
    //   use it directly so late filters NEVER inject Top Result above visible rows or reorder items.
    // - Before commit (e.g. live typing mode with confident liveTopResult), render liveSummary cleanly.
    val liveFallbackOverview: ResolvedSearchOverview =
        remember(normalizedActive, liveSummary, liveTopResult, isSubmitted) {
            val resolvedTop =
                resolveTopResult(
                    query = normalizedActive,
                    summaryPage = liveSummary,
                    requireLiveConfidence = !isSubmitted,
                ) ?: liveTopResult
            buildSearchOverview(
                topResult = resolvedTop,
                summaryPage = liveSummary,
            )
        }
    val overview: ResolvedSearchOverview =
        if (snapshotMatchesQuery) {
            allSnapshot.overview
        } else {
            liveFallbackOverview
        }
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
    val effectiveSummary = (if (vmMatchesQuery) viewModel.summaryPage else null) ?: liveSummary

    val isAllMode = selectedFilter == null
    val activeCategoryItems: List<YTItem> =
        if (!isAllMode && selectedFilter?.value != OnlineSearchViewModel.EXTERNAL_FILTER_VALUE) {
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

    val loadMoreFailure = if (vmMatchesQuery) viewModel.loadMoreFailureOf(selectedFilter) else null
    val isLoadingMore = if (vmMatchesQuery) viewModel.isLoadingMore(selectedFilter) else false
    val shouldLoadMore by
        remember(listState, selectedFilter, activeCategoryItems.size, loadMoreFailure, isLoadingMore) {
            derivedStateOf {
                if (selectedFilter == null ||
                    selectedFilter?.value == OnlineSearchViewModel.EXTERNAL_FILTER_VALUE ||
                    loadMoreFailure != null ||
                    isLoadingMore
                ) {
                    false
                } else {
                    val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                    activeCategoryItems.isNotEmpty() && lastVisible >= activeCategoryItems.size - 3
                }
            }
        }
    LaunchedEffect(shouldLoadMore, selectedFilter) {
        if (shouldLoadMore && vmMatchesQuery) {
            viewModel.loadMore()
        }
    }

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
    LaunchedEffect(totalCount, activeQuery) {
        if (totalCount > 0) {
            view.announceForAccessibility("$totalCount")
        }
    }

    val chipsBottomClearance = bottomPadding + VibraDimens.ChipHeight + 28.dp
    val allFailure = if (vmMatchesQuery) viewModel.allModeFailure() else null
    val resultsRevealKey =
        when {
            isAllMode -> {
                val stillLoadingAll = !overview.hasAnyResult && (effectiveSummary == null || liveLoading) && allFailure == null
                "all_${if (stillLoadingAll) "loading" else if (overview.hasAnyResult) "ready" else "empty"}"
            }

            selectedFilter?.value == OnlineSearchViewModel.EXTERNAL_FILTER_VALUE -> {
                val loadingExt = viewModel.externalLoading && viewModel.externalTracks.isEmpty()
                "ext_${if (loadingExt) "loading" else "ready"}"
            }

            else -> {
                val activeFilter = selectedFilter
                val filterLoaded =
                    vmMatchesQuery &&
                        activeFilter != null &&
                        if (activeFilter.value == OnlineSearchViewModel.COMBINED_PLAYLISTS_FILTER_VALUE) {
                            viewModel.isCombinedPlaylistsLoaded()
                        } else {
                            viewModel.viewStateMap.containsKey(activeFilter.value)
                        }
                val loadingCat = activeCategoryItems.isEmpty() && !filterLoaded
                "flt_${activeFilter?.value}_${if (loadingCat) "loading" else "ready"}"
            }
        }

    val interactive = LocalSearchLayerInteractive.current
    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            userScrollEnabled = interactive,
            contentPadding =
                PaddingValues(
                    start = VibraDimens.Gutter,
                    end = VibraDimens.Gutter,
                    top = 14.dp,
                    bottom = chipsBottomClearance,
                ),
            verticalArrangement = if (isAllMode) Arrangement.spacedBy(12.dp) else Arrangement.Top,
            modifier =
                Modifier
                    .fillMaxSize()
                    .vibraSharedBlurSource(searchFeedSharedBlur)
                    .vibraBlurRevealOnChange(
                        triggerKey = resultsRevealKey,
                        maxBlur = VibraRevealTokens.RevealBlur,
                        drift = VibraRevealTokens.SubtleDrift,
                        durationMs = VibraRevealTokens.FastCrossfadeDurationMs,
                    ),
        ) {
            if (isAllMode && allFailure != null && !overview.hasAnyResult) {
                item(key = "offline_error", contentType = "message") {
                    VibraMessageCard(
                        title = stringResource(R.string.vibra_search_online_error),
                        body = stringResource(allFailure),
                        action = {
                            VibraPrimaryWhiteButton(
                                text = stringResource(R.string.vibra_search_retry),
                                onClick = { viewModel.retry() },
                            )
                        },
                    )
                }
            } else if (isAllMode) {
                if (overview.topResult != null) {
                    item(key = "top_result_${overview.topResult.id}", contentType = "top_result") {
                        TopResultGlassCard(
                            item = overview.topResult,
                            isCurrentPlaying = overview.topResult is SongItem && overview.topResult.id == currentId && isPlaying,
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
                                        showSeeAll = overview.songs.size > 3 || isSubmitted,
                                        currentId = currentId,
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
                                        showSeeAll = overview.artists.size > 2 || isSubmitted,
                                        currentId = currentId,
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
                                        showSeeAll = overview.albums.size > 3 || isSubmitted,
                                        currentId = currentId,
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
                                        showSeeAll = overview.playlists.size > 3 || isSubmitted,
                                        currentId = currentId,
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

                val stillLoadingAll = !overview.hasAnyResult && (effectiveSummary == null || liveLoading) && allFailure == null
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
            } else if (selectedFilter?.value == OnlineSearchViewModel.EXTERNAL_FILTER_VALUE) {
                if (viewModel.externalLoading && viewModel.externalTracks.isEmpty()) {
                    item(key = "ext_loading", contentType = "loading_indicator") {
                        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                            VibraLoadingIndicator()
                        }
                    }
                } else if (viewModel.externalTracks.isEmpty()) {
                    item(key = "ext_empty", contentType = "message") {
                        VibraMessageCard(
                            title = stringResource(R.string.vibra_search_no_results),
                            body = stringResource(R.string.vibra_search_no_results_body),
                        )
                    }
                } else {
                    items(
                        items = viewModel.externalTracks,
                        key = { "ext_${it.moduleId}_${it.trackId}" },
                        contentType = { "vibra_search_naked_song" },
                    ) { ext ->
                        val displaySong =
                            SongItem(
                                id = ext.toExternalMediaId(),
                                title = ext.title,
                                artists = listOf(Artist(ext.artist, null)),
                                duration = ext.durationMs?.let { (it / 1000L).toInt() },
                                thumbnail = ext.artworkUrl.orEmpty(),
                                explicit = false,
                            )
                        SearchNakedMediaRow(
                            item = displaySong,
                            isActive = displaySong.id == currentId,
                            onClick = { onExternalTrackClick(ext) },
                            onLongClick = {},
                        )
                    }
                }
            } else {
                val activeFilter = selectedFilter
                val isSongsOnlyFilter = activeFilter == YouTube.SearchFilter.FILTER_SONG
                val filterFailure = if (vmMatchesQuery && activeFilter != null) viewModel.failureOf(activeFilter) else null
                val filterLoaded =
                    vmMatchesQuery &&
                        activeFilter != null &&
                        if (activeFilter.value == OnlineSearchViewModel.COMBINED_PLAYLISTS_FILTER_VALUE) {
                            viewModel.isCombinedPlaylistsLoaded()
                        } else {
                            viewModel.viewStateMap.containsKey(activeFilter.value)
                        }

                if (filterFailure != null && activeCategoryItems.isEmpty()) {
                    item(key = "flt_error", contentType = "message") {
                        VibraMessageCard(
                            title = stringResource(R.string.vibra_search_online_error),
                            body = stringResource(filterFailure),
                            action = {
                                VibraPrimaryWhiteButton(
                                    text = stringResource(R.string.vibra_search_retry),
                                    onClick = { viewModel.retry() },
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
                            isActive = item.id == currentId,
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
                                activeFilter?.value == OnlineSearchViewModel.COMBINED_PLAYLISTS_FILTER_VALUE -> R.string.playlists
                            else -> R.string.vibra_filter_all
                        }
                    item(key = "flt_card_hdr_${activeFilter?.value}", contentType = "filtered_header") {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .vibraGroupedGlassItem(
                                        position = GroupedItemPosition.First,
                                        radius = radii.glassCard,
                                        fill = VibraNoir.SearchGlassFill,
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
                        key = { idx -> "flt_${activeFilter?.value}_${activeCategoryItems[idx].id}" },
                        contentType = { "vibra_search_filtered_row" },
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
                            isActive = item.id == currentId,
                            onClick = { onItemClick(item) },
                            onLongClick = { onItemLongClick(item) },
                        )
                    }
                }

                if (loadMoreFailure != null && activeCategoryItems.isNotEmpty()) {
                    item(key = "flt_load_more_error_${activeFilter?.value}", contentType = "message") {
                        Spacer(Modifier.height(12.dp))
                        VibraMessageCard(
                            title = stringResource(R.string.vibra_search_online_error),
                            body = stringResource(loadMoreFailure),
                            action = {
                                VibraPrimaryWhiteButton(
                                    text = stringResource(R.string.vibra_search_retry),
                                    onClick = { viewModel.loadMore(isRetry = true) },
                                )
                            },
                        )
                    }
                }
            }

            // Mood cards grid at the bottom of the scrollable results list
            if (!isAllMode) {
                item(key = "res_mood_spacer", contentType = "spacer") {
                    Spacer(Modifier.height(12.dp))
                }
            }
            moodGridItems(
                moodSpecs = moodSpecs,
                keyPrefix = "res_mood",
                onMoodClick = onMoodClick,
            )
        }

        if (showTopBlur) {
            SearchTopEdgeBlur(
                hazeState = searchFeedHaze,
                sharedBlur = searchFeedSharedBlur,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }

        // Pure backColor bottom fade behind the Dock and Category Chips (zero blur behind Dock)
        SearchBottomEdgeBlur(
            hazeState = searchFeedHaze,
            sharedBlur = searchFeedSharedBlur,
            height = bottomPadding + VibraDimens.ChipHeight + 40.dp,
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
                if (viewModel.hasExternalSearchModules) {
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
    isCurrentPlaying: Boolean,
    onClick: () -> Unit,
    onPlayClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val radii = LocalVibraRadii.current
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = VibraMotion.press(),
        label = "topResultScale",
    )

    val kind = item.toMediaCardKind()
    val isArtist = kind == MediaCardKind.Artist
    val artworkShape = if (isArtist) CircleShape else app.vibra.ui.theme.LocalVibraRadii.current.glassRowShape
    val kindLabel = kindLabelFor(kind)
    val contextualSubtitle =
        formatSearchSubtitle(
            kindLabel = kindLabel,
            secondaryDetail = item.subtitleText(),
        )
    val playIcon = if (isCurrentPlaying) VibraIcons.Pause else VibraIcons.Play
    val playDesc = stringResource(if (isCurrentPlaying) R.string.pause else R.string.play)

    val interactive = LocalSearchLayerInteractive.current
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                }.searchGlassCard(shape = radii.glassCardShape)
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
            modifier =
                Modifier
                    .size(76.dp)
                    .border(1.dp, VibraNoir.SurfaceStroke, artworkShape),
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
                        fontSize = 22.sp,
                        lineHeight = 26.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                color = VibraNoir.Accent,
                maxLines = 1,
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
            icon = playIcon,
            contentDescription = playDesc,
            onClick = onPlayClick,
        )
    }
}

@Composable
private fun TopResultActionCircle(
    @DrawableRes icon: Int,
    contentDescription: String,
    onClick: () -> Unit,
) {
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.90f else 1f,
        animationSpec = VibraMotion.press(),
        label = "topResultPlayScale",
    )
    val interactive = LocalSearchLayerInteractive.current
    Box(
        modifier =
            Modifier
                .size(48.dp)
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                }.vibraGlassCard(
                    shape = CircleShape,
                    fill = if (pressed && interactive) VibraNoir.TappedSurface else VibraNoir.Surface,
                    stroke = VibraNoir.SurfaceStroke,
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
    currentId: String?,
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
                    .padding(start = 16.dp, end = 10.dp, top = 14.dp, bottom = 6.dp),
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
                Text(
                    text = stringResource(R.string.vibra_see_all),
                    style = MaterialTheme.typography.bodySmall,
                    color = VibraNoir.Muted,
                    modifier =
                        Modifier
                            .clip(CircleShape)
                            .clickable(enabled = interactive, role = Role.Button) {
                                haptics.press()
                                onSeeAll()
                            }.padding(horizontal = 8.dp, vertical = 4.dp),
                )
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
                        isActive = item.id == currentId,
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
    isActive: Boolean,
    thumbSize: Dp,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactive = LocalSearchLayerInteractive.current
    val radii = LocalVibraRadii.current
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && interactive) 0.98f else 1f,
        animationSpec = VibraMotion.press(),
        label = "searchRowScale",
    )
    val kind = item.toMediaCardKind()
    val isArtist = kind == MediaCardKind.Artist
    val thumbShape = if (isArtist) CircleShape else radii.glassThumbShape
    val subtitle = formatSearchSubtitle(kindLabel = kindLabelFor(kind), secondaryDetail = item.subtitleText())

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = 58.dp)
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                }.clip(radii.glassRowShape)
                .background(if (isActive || (pressed && interactive)) VibraNoir.TappedSurface else Color.Transparent)
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    enabled = interactive,
                    onClick = {
                        haptics.press()
                        onClick()
                    },
                    onLongClick = {
                        haptics.longPress()
                        onLongClick()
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
        VibraArtwork(
            url = resolvedRowThumb,
            shape = thumbShape,
            sizePx = SmallArtworkPx,
            fallbackIcon = kind.defaultFallbackIcon,
            modifier =
                Modifier
                    .size(thumbSize)
                    .border(0.5.dp, VibraNoir.SurfaceStroke, thumbShape),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp),
                color = VibraNoir.Accent,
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
    isActive: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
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
            isActive = isActive,
            thumbSize = 44.dp,
            onClick = onClick,
            onLongClick = onLongClick,
        )
    }
}

@Composable
private fun SearchGroupedMediaRow(
    item: YTItem,
    position: GroupedItemPosition,
    isActive: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val radii = LocalVibraRadii.current
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .vibraGroupedGlassItem(
                    position = position,
                    radius = radii.glassCard,
                    fill = VibraNoir.SearchGlassFill,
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
            isActive = isActive,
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
    Box(
        modifier =
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(VibraNoir.BadgeFill, CircleShape)
                .border(0.5.dp, VibraNoir.SurfaceStroke, CircleShape),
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

/**
 * Single-pass masked hardware Haze 2.0.1 top edge blur (mounted only while scrolled).
 */
@Composable
private fun SearchTopEdgeBlur(
    hazeState: HazeState,
    sharedBlur: VibraSharedBlurLayer,
    modifier: Modifier = Modifier,
) {
    val renderMode = rememberVibraRenderMode()
    val realBlur = renderMode == VibraRenderMode.FULL && LocalChromeBlurEnabled.current
    val topMask =
        remember {
            Brush.verticalGradient(
                0.00f to Color.White,
                0.45f to Color.White.copy(alpha = 0.65f),
                1.00f to Color.Transparent,
            )
        }
    val backColor = VibraTheme.colors.back
    val topGradient =
        remember(backColor, realBlur) {
            if (realBlur) {
                Brush.verticalGradient(
                    0.00f to backColor.copy(alpha = 0.56f),
                    0.55f to backColor.copy(alpha = 0.18f),
                    1.00f to Color.Transparent,
                )
            } else {
                Brush.verticalGradient(
                    0.00f to backColor.copy(alpha = 0.88f),
                    0.55f to backColor.copy(alpha = 0.36f),
                    1.00f to Color.Transparent,
                )
            }
        }
    val blurMod =
        when {
            realBlur &&
                android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU ->
                Modifier.vibraSharedGraduatedEdgeSample(
                    layer = sharedBlur,
                    edge = EdgePosition.Top,
                    maxBlurRadius = VibraBlurTokens.EdgeFadeBlur,
                    backgroundColor = backColor,
                )

            realBlur && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S ->
                Modifier.vibraSharedMaskedEdgeSample(
                    layer = sharedBlur,
                    blurRadius = VibraBlurTokens.EdgeFadeBlur,
                    backgroundColor = backColor,
                    alphaMask = topMask,
                )

            realBlur -> {
                val style =
                    remember(topMask, backColor) {
                        HazeBlurStyle {
                            blurEnabled(true)
                            blurRadius(VibraBlurTokens.EdgeFadeBlur)
                            noiseFactor(0f)
                            backgroundColor(backColor)
                            mask(topMask)
                        }
                    }
                Modifier.hazeBlur(
                    input = HazeInput.Sources(hazeState),
                    style = style,
                    performanceMode = HazePerformanceMode.Performance,
                )
            }

            else -> Modifier
        }
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(36.dp)
                .then(blurMod)
                .background(topGradient),
    )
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
) {
    item(
        key = "${keyPrefix}_grid",
        contentType = "vibra_mood_grid",
    ) {
        val pairs = remember(moodSpecs) { moodSpecs.chunked(2) }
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
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = VibraMotion.press(),
        label = "moodCardScale",
    )

    val interactive = LocalSearchLayerInteractive.current
    Box(
        modifier =
            modifier
                .height(90.dp)
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                }.searchGlassCard(shape = radii.glassCardShape)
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
