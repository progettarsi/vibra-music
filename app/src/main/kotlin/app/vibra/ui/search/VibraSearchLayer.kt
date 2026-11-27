/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)

package app.vibra.ui.search

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import app.vibra.domain.playback.LocalPlaybackFacade
import app.vibra.ui.components.GroupedItemPosition
import app.vibra.ui.components.RowBackground
import app.vibra.ui.components.RowDurationText
import app.vibra.ui.components.RowSubtitleText
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraChip
import app.vibra.ui.components.VibraGlassCard
import app.vibra.ui.components.VibraGlassIconButton
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.components.VibraMessageCard
import app.vibra.ui.components.VibraPrimaryWhiteButton
import app.vibra.ui.components.VibraRow
import app.vibra.ui.components.VibraSectionHeader
import app.vibra.ui.components.VibraSongRowSkeleton
import app.vibra.ui.components.vibraGlassCard
import app.vibra.ui.components.vibraGroupedGlassItem
import app.vibra.ui.components.vibraGlassItems
import app.vibra.ui.dock.SearchPhase
import app.vibra.ui.dock.VibraDockState
import app.vibra.ui.home.subtitleText
import app.vibra.ui.navigation.rememberVibraItemActions
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import moe.rukamori.archivetune.LocalDatabase
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.db.entities.SearchHistory
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.utils.makeTimeString
import moe.rukamori.archivetune.viewmodels.MoodAndGenresViewModel
import moe.rukamori.archivetune.viewmodels.OnlineSearchSuggestionViewModel
import moe.rukamori.archivetune.viewmodels.OnlineSearchViewModel

@Immutable
private data class NoirMoodSpec(
    val title: String,
    val color: Color,
    val shape: @Composable () -> Shape,
)

/**
 * Unified Search overlay layer (Figma 04 · Search & spec / search):
 * - Idle: Recent searches glass card (max 6, × w/ Dock Undo) + 2-column Mood cards
 * - Typing: Single bottom-up thumb-anchored glass card above dock/IME (best match closest to thumb)
 * - Results: Top result + Songs (max 4) + Playlists & albums (max 4) + pinned filter chips above dock
 */
@Composable
fun VibraSearchLayer(
    dock: VibraDockState,
    navController: NavController,
    onSubmitQuery: (String) -> Unit,
    onDismiss: () -> Unit,
    bottomDockPadding: Dp,
    suggestionViewModel: OnlineSearchSuggestionViewModel = hiltViewModel(),
    resultsViewModel: OnlineSearchViewModel = hiltViewModel(),
    moodsViewModel: MoodAndGenresViewModel = hiltViewModel(),
) {
    val database = LocalDatabase.current
    val playback = LocalPlaybackFacade.current
    val currentId = playback?.resolvedMediaMetadata?.collectAsStateWithLifecycle()?.value?.id
    val actions = rememberVibraItemActions(navController, scope = suggestionViewModel.viewModelScope)
    val suggestionState by suggestionViewModel.viewState.collectAsStateWithLifecycle()
    val moods by moodsViewModel.moodAndGenres.collectAsStateWithLifecycle()
    val keyboard = LocalSoftwareKeyboardController.current
    val view = LocalView.current

    val queryText = dock.query.text
    LaunchedEffect(queryText) {
        suggestionViewModel.updateQuery(queryText)
    }
    LaunchedEffect(dock.searchPhase, dock.submittedQuery) {
        if (dock.searchPhase == SearchPhase.Results && dock.submittedQuery.isNotBlank()) {
            resultsViewModel.submitQuery(dock.submittedQuery)
        }
    }

    val openItemAndDismiss: (YTItem) -> Unit = { item ->
        actions.open(item)
        if (!(item is SongItem && item.id == currentId)) onDismiss()
    }

    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)),
    ) {
        when (dock.searchPhase) {
            SearchPhase.Idle -> {
                SearchIdleContent(
                    history = suggestionState.history.take(6),
                    bottomPadding = bottomDockPadding,
                    onClickHistory = { q -> onSubmitQuery(q) },
                    onRemoveHistory = { entry ->
                        database.query { delete(entry) }
                        dock.showUndoConfirmation(
                            message = entry.query,
                            undoLabel = view.context.getString(R.string.vibra_undo),
                            announcement = entry.query,
                            onUndo = { database.query { insert(SearchHistory(query = entry.query)) } },
                        )
                    },
                    onClearAll = {
                        val snapshot = suggestionState.history.toList()
                        database.query { clearSearchHistory() }
                        if (snapshot.isNotEmpty()) {
                            dock.showUndoConfirmation(
                                message = view.context.getString(R.string.vibra_search_clear_recent),
                                undoLabel = view.context.getString(R.string.vibra_undo),
                                announcement = view.context.getString(R.string.vibra_search_clear_recent),
                                onUndo = {
                                    database.query {
                                        snapshot.forEach { insert(SearchHistory(query = it.query)) }
                                    }
                                },
                            )
                        }
                    },
                    onMoodClick = { moodTitle ->
                        val matched =
                            moods.orEmpty().firstOrNull {
                                it.title.contains(moodTitle, ignoreCase = true)
                            }
                        if (matched != null) {
                            navController.navigate("mood_and_genres/${matched.endpoint.browseId}/${matched.endpoint.params}")
                            onDismiss()
                        } else {
                            onSubmitQuery(moodTitle)
                        }
                    },
                )
            }

            SearchPhase.Typing -> {
                SearchTypingContent(
                    suggestions = suggestionState.suggestions.take(5),
                    bestItems = suggestionState.items.take(3),
                    bottomPadding = bottomDockPadding,
                    onFillQuery = { text ->
                        dock.onQueryChanged(TextFieldValue(text, TextRange(text.length)))
                    },
                    onSubmitText = { text ->
                        keyboard?.hide()
                        onSubmitQuery(text)
                    },
                    onItemClick = openItemAndDismiss,
                )
            }

            SearchPhase.Results -> {
                SearchResultsContent(
                    viewModel = resultsViewModel,
                    currentId = currentId,
                    bottomPadding = bottomDockPadding,
                    onItemClick = openItemAndDismiss,
                    onItemLongClick = { item -> actions.showMenu(item, onDismissed = onDismiss) },
                    onMoodFallback = { moodTitle -> onSubmitQuery(moodTitle) },
                )
            }
        }
    }
}

@Composable
private fun SearchIdleContent(
    history: List<SearchHistory>,
    bottomPadding: Dp,
    onClickHistory: (String) -> Unit,
    onRemoveHistory: (SearchHistory) -> Unit,
    onClearAll: () -> Unit,
    onMoodClick: (String) -> Unit,
) {
    val moodSpecs = rememberNoirMoods()
    LazyColumn(
        contentPadding = PaddingValues(start = VibraDimens.Gutter, end = VibraDimens.Gutter, top = 16.dp, bottom = bottomPadding + 16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (history.isEmpty()) {
            item(key = "first_use_hint") {
                Text(
                    text = stringResource(R.string.vibra_search_first_use),
                    style = MaterialTheme.typography.bodyMedium,
                    color = VibraNoir.Muted,
                )
            }
        } else {
            item(key = "recent_header") {
                VibraSectionHeader(
                    title = stringResource(R.string.vibra_search_recent),
                    actionLabel = stringResource(R.string.vibra_search_clear_recent),
                    onActionClick = onClearAll,
                )
            }
            item(key = "recent_card") {
                VibraGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(7.dp)) {
                        history.forEach { entry ->
                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .height(52.dp)
                                        .clip(LocalVibraRadii.current.glassRowShape)
                                        .clickable { onClickHistory(entry.query) }
                                        .padding(start = 12.dp, end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(
                                    painter = painterResource(VibraIcons.History),
                                    contentDescription = null,
                                    tint = VibraNoir.Secondary,
                                    modifier = Modifier.size(20.dp),
                                )
                                Text(
                                    text = entry.query,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = VibraNoir.Accent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                val removeDesc = stringResource(R.string.vibra_search_remove_recent, entry.query)
                                Box(
                                    modifier =
                                        Modifier
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .clickable(role = Role.Button) { onRemoveHistory(entry) }
                                            .semantics { contentDescription = removeDesc },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        painter = painterResource(VibraIcons.Close),
                                        contentDescription = null,
                                        tint = VibraNoir.Secondary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item(key = "moods_header") {
            VibraSectionHeader(title = stringResource(R.string.vibra_search_browse_moods))
        }

        items(moodSpecs.chunked(2), key = { pair -> pair.joinToString { it.title } }) { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                pair.forEach { mood ->
                    MoodGlassCard(
                        mood = mood,
                        onClick = { onMoodClick(mood.title) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun SearchTypingContent(
    suggestions: List<String>,
    bestItems: List<YTItem>,
    bottomPadding: Dp,
    onFillQuery: (String) -> Unit,
    onSubmitText: (String) -> Unit,
    onItemClick: (YTItem) -> Unit,
) {
    // Bottom-up thumb-anchored glass card: completions above, best match closest to thumb!
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .padding(start = VibraDimens.Gutter, end = VibraDimens.Gutter, bottom = bottomPadding + 12.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        if (suggestions.isNotEmpty() || bestItems.isNotEmpty()) {
            VibraGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(7.dp)) {
                    // Text completions above
                    suggestions.reversed().forEach { text ->
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .clip(LocalVibraRadii.current.glassRowShape)
                                    .clickable { onSubmitText(text) }
                                    .padding(start = 12.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                painter = painterResource(VibraIcons.Search),
                                contentDescription = null,
                                tint = VibraNoir.Secondary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = text,
                                style = MaterialTheme.typography.titleMedium,
                                color = VibraNoir.Accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            val fillDesc = stringResource(R.string.vibra_search_complete, text)
                            Box(
                                modifier =
                                    Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .clickable(role = Role.Button) { onFillQuery(text) }
                                        .semantics { contentDescription = fillDesc },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painter = painterResource(VibraIcons.ArrowLeftUp),
                                    contentDescription = null,
                                    tint = VibraNoir.Secondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }

                    // Best direct matches closest to the thumb
                    bestItems.reversed().forEach { item ->
                        VibraRow(
                            title = item.title,
                            background = RowBackground.None,
                            thumbnail = {
                                VibraArtwork(
                                    url = item.thumbnail,
                                    shape = if (item is ArtistItem) CircleShape else LocalVibraRadii.current.glassThumbShape,
                                    sizePx = SmallArtworkPx,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            },
                            subtitle = { RowSubtitleText(item.subtitleText().orEmpty()) },
                            interactionModifier = Modifier.clickable { onItemClick(item) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchResultsContent(
    viewModel: OnlineSearchViewModel,
    currentId: String?,
    bottomPadding: Dp,
    onItemClick: (YTItem) -> Unit,
    onItemLongClick: (YTItem) -> Unit,
    onMoodFallback: (String) -> Unit,
) {
    val selectedFilter by viewModel.filter.collectAsStateWithLifecycle()
    val summary = viewModel.summaryPage
    val view = LocalView.current
    val radii = LocalVibraRadii.current
    val playback = LocalPlaybackFacade.current

    val songs =
        viewModel.viewStateMap[YouTube.SearchFilter.FILTER_SONG.value]?.items.orEmpty()
    val albumsAndPlaylists =
        (viewModel.viewStateMap[YouTube.SearchFilter.FILTER_ALBUM.value]?.items.orEmpty() +
            viewModel.viewStateMap[YouTube.SearchFilter.FILTER_COMMUNITY_PLAYLIST.value]?.items.orEmpty())
            .distinctBy { it.id }

    val topResult: YTItem? = summary?.summaries?.firstOrNull()?.items?.firstOrNull() ?: songs.firstOrNull()

    val isAllMode = selectedFilter == null
    val activeItems: List<YTItem> =
        if (!isAllMode && selectedFilter?.value != OnlineSearchViewModel.EXTERNAL_FILTER_VALUE) {
            viewModel.viewStateMap[selectedFilter?.value]?.items.orEmpty()
        } else {
            emptyList()
        }

    val totalCount = if (isAllMode) (songs.size + albumsAndPlaylists.size) else activeItems.size
    LaunchedEffect(totalCount, viewModel.query) {
        if (totalCount > 0) {
            view.announceForAccessibility("$totalCount")
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            contentPadding = PaddingValues(start = VibraDimens.Gutter, end = VibraDimens.Gutter, top = 16.dp, bottom = bottomPadding + 64.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            val allFailure = viewModel.allModeFailure()
            if (isAllMode && allFailure != null && topResult == null && songs.isEmpty()) {
                item(key = "offline_error") {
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
                if (topResult != null) {
                    item(key = "top_result_hdr") { VibraSectionHeader(title = stringResource(R.string.vibra_top_result)) }
                    item(key = "top_result_card") {
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .vibraGlassCard(shape = radii.glassCardShape)
                                    .combinedClickable(
                                        onClick = { onItemClick(topResult) },
                                        onLongClick = { onItemLongClick(topResult) },
                                    ).padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            VibraArtwork(
                                url = topResult.thumbnail,
                                shape = if (topResult is ArtistItem) CircleShape else radii.glassTileShape,
                                sizePx = 480,
                                modifier = Modifier.size(68.dp),
                            )
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = topResult.title,
                                    style = MaterialTheme.typography.titleLarge,
                                    color = VibraNoir.Accent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = topResult.subtitleText().orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = VibraNoir.Secondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            VibraGlassIconButton(
                                icon = VibraIcons.Play,
                                contentDescription = stringResource(R.string.play),
                                onClick = { onItemClick(topResult) },
                                size = 48.dp,
                                iconSize = 20.dp,
                            )
                        }
                    }
                }

                if (songs.isNotEmpty()) {
                    item(key = "songs_hdr") {
                        VibraSectionHeader(
                            title = stringResource(R.string.songs),
                            actionLabel = if (songs.size > 4) stringResource(R.string.vibra_see_all) else null,
                            onActionClick = { viewModel.filter.value = YouTube.SearchFilter.FILTER_SONG },
                        )
                    }
                    vibraGlassItems(
                        items = songs.take(4),
                        key = { _, it -> "res_song_${it.id}" },
                    ) { _, item, pos ->
                        SearchYtRow(
                            item = item,
                            position = pos,
                            isActive = item.id == currentId,
                            onClick = { onItemClick(item) },
                            onLongClick = { onItemLongClick(item) },
                        )
                    }
                }

                if (albumsAndPlaylists.isNotEmpty()) {
                    item(key = "pa_hdr") {
                        VibraSectionHeader(
                            title = stringResource(R.string.vibra_playlists_and_albums),
                            actionLabel = if (albumsAndPlaylists.size > 4) stringResource(R.string.vibra_see_all) else null,
                            onActionClick = { viewModel.filter.value = YouTube.SearchFilter.FILTER_ALBUM },
                        )
                    }
                    vibraGlassItems(
                        items = albumsAndPlaylists.take(4),
                        key = { _, it -> "res_pa_${it.id}" },
                    ) { _, item, pos ->
                        SearchYtRow(
                            item = item,
                            position = pos,
                            isActive = false,
                            onClick = { onItemClick(item) },
                            onLongClick = { onItemLongClick(item) },
                        )
                    }
                }

                if (summary == null && songs.isEmpty() && allFailure == null) {
                    item(key = "loading_results") {
                        VibraGlassCard(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(7.dp)) {
                                repeat(5) { VibraSongRowSkeleton() }
                            }
                        }
                    }
                } else if (topResult == null && songs.isEmpty() && albumsAndPlaylists.isEmpty()) {
                    item(key = "no_results") {
                        VibraMessageCard(
                            title = stringResource(R.string.vibra_search_no_results),
                            body = stringResource(R.string.vibra_search_no_results_body),
                            action = {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    VibraChip(label = "Chill", selected = false, onClick = { onMoodFallback("Chill") })
                                    VibraChip(label = "Energy", selected = false, onClick = { onMoodFallback("Energy") })
                                }
                            },
                        )
                    }
                }
            } else if (selectedFilter?.value == OnlineSearchViewModel.EXTERNAL_FILTER_VALUE) {
                if (viewModel.externalLoading && viewModel.externalTracks.isEmpty()) {
                    item(key = "ext_loading") {
                        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                            VibraLoadingIndicator()
                        }
                    }
                } else {
                    vibraGlassItems(
                        items = viewModel.externalTracks,
                        key = { _, it -> "ext_${it.moduleId}_${it.trackId}" },
                    ) { _, ext, pos ->
                        VibraRow(
                            title = ext.title,
                            background = RowBackground.None,
                            thumbnail = {
                                VibraArtwork(
                                    url = ext.artworkUrl,
                                    shape = radii.glassThumbShape,
                                    sizePx = SmallArtworkPx,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            },
                            subtitle = { RowSubtitleText(ext.artist) },
                            trailing = {
                                ext.durationMs?.let { RowDurationText(makeTimeString(it)) }
                            },
                            bounceOnTap = true,
                            interactionModifier =
                                Modifier.clickable {
                                    val songItem =
                                        SongItem(
                                            id = ext.trackId,
                                            title = ext.title,
                                            artists = listOf(moe.rukamori.archivetune.innertube.models.Artist(ext.artist, null)),
                                            duration = ext.durationMs?.let { (it / 1000L).toInt() },
                                            thumbnail = ext.artworkUrl.orEmpty(),
                                            explicit = false,
                                        )
                                    onItemClick(songItem)
                                },
                            modifier = Modifier.fillMaxWidth().vibraGroupedGlassItem(pos),
                        )
                    }
                }
            } else {
                // Filtered list (virtualized)
                vibraGlassItems(
                    items = activeItems,
                    key = { _, it -> "flt_${selectedFilter?.value}_${it.id}" },
                ) { _, item, pos ->
                    SearchYtRow(
                        item = item,
                        position = pos,
                        isActive = item.id == currentId,
                        onClick = { onItemClick(item) },
                        onLongClick = { onItemLongClick(item) },
                    )
                }
            }
        }

        // Pinned filter chips row directly above the dock (thumb zone!)
        LazyRow(
            contentPadding = PaddingValues(horizontal = VibraDimens.Gutter),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(bottom = bottomPadding + 10.dp),
        ) {
            item(key = "f_all") {
                VibraChip(
                    label = stringResource(R.string.vibra_filter_all),
                    selected = selectedFilter == null,
                    onClick = { viewModel.filter.value = null },
                    useRealBlur = true,
                )
            }
            val filters =
                listOf(
                    YouTube.SearchFilter.FILTER_SONG to R.string.songs,
                    YouTube.SearchFilter.FILTER_ARTIST to R.string.artists,
                    YouTube.SearchFilter.FILTER_ALBUM to R.string.albums,
                    YouTube.SearchFilter.FILTER_COMMUNITY_PLAYLIST to R.string.playlists,
                )
            items(filters, key = { it.first.value }) { (f, labelRes) ->
                VibraChip(
                    label = stringResource(labelRes),
                    selected = selectedFilter == f,
                    onClick = { viewModel.filter.value = f },
                    useRealBlur = true,
                )
            }
            if (viewModel.hasExternalSearchModules) {
                item(key = "f_external") {
                    VibraChip(
                        label = stringResource(R.string.vibra_filter_external),
                        selected = selectedFilter?.value == OnlineSearchViewModel.EXTERNAL_FILTER_VALUE,
                        onClick = {
                            viewModel.filter.value =
                                YouTube.SearchFilter(OnlineSearchViewModel.EXTERNAL_FILTER_VALUE)
                        },
                        useRealBlur = true,
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchYtRow(
    item: YTItem,
    position: GroupedItemPosition,
    isActive: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val radii = LocalVibraRadii.current
    VibraRow(
        title = item.title,
        isActive = isActive,
        background = RowBackground.None,
        thumbnail = {
            VibraArtwork(
                url = item.thumbnail,
                shape = if (item is ArtistItem) CircleShape else radii.glassThumbShape,
                sizePx = SmallArtworkPx,
                modifier = Modifier.fillMaxSize(),
            )
        },
        subtitle = { RowSubtitleText(item.subtitleText().orEmpty()) },
        trailing = {
            (item as? SongItem)?.duration?.let { RowDurationText(makeTimeString(it * 1000L)) }
        },
        bounceOnTap = item is SongItem,
        interactionModifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick),
        modifier = Modifier.fillMaxWidth().vibraGroupedGlassItem(position),
    )
}

@Composable
private fun MoodGlassCard(
    mood: NoirMoodSpec,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val radii = LocalVibraRadii.current
    val shape = mood.shape()
    Box(
        modifier =
            modifier
                .height(84.dp)
                .vibraGlassCard(shape = radii.glassCardShape)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text(
            text = mood.title,
            style = MaterialTheme.typography.titleMedium,
            color = VibraNoir.Accent,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.TopStart).padding(end = 44.dp),
        )
        Box(
            modifier =
                Modifier
                    .size(44.dp)
                    .align(Alignment.BottomEnd)
                    .clip(shape)
                    .background(mood.color),
        )
    }
}

@Composable
private fun rememberNoirMoods(): List<NoirMoodSpec> =
    remember {
        listOf(
            NoirMoodSpec("Energy", VibraNoir.MoodEnergy) { MaterialShapes.Sunny.toShape() },
            NoirMoodSpec("Gasing", VibraNoir.MoodGasing) { MaterialShapes.SoftBurst.toShape() },
            NoirMoodSpec("Chill", VibraNoir.MoodChill) { MaterialShapes.Puffy.toShape() },
            NoirMoodSpec("Focus", VibraNoir.MoodFocus) { MaterialShapes.Clover4Leaf.toShape() },
            NoirMoodSpec("Late night", VibraNoir.MoodLateNight) { MaterialShapes.Cookie9Sided.toShape() },
            NoirMoodSpec("Feel good", VibraNoir.MoodFeelGood) { MaterialShapes.Flower.toShape() },
        )
    }
