/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalFoundationApi::class)

package app.vibra.ui.downloads

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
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
import app.vibra.ui.components.ConfirmSeverity
import app.vibra.ui.components.EdgePosition
import app.vibra.ui.components.LocalVibraHazeState
import app.vibra.ui.components.LocalVibraSharedBlur
import app.vibra.ui.components.ProvideVibraBlurStack
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraBlurRegion
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.VibraChip
import app.vibra.ui.components.VibraCollapsibleGlassPillButton
import app.vibra.ui.components.VibraConfirmDialog
import app.vibra.ui.components.VibraEdgeFade
import app.vibra.ui.components.VibraGlassIconButton
import app.vibra.ui.components.VibraGlassPillButton
import app.vibra.ui.components.VibraGlassRole
import app.vibra.ui.components.VibraGlyphButton
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.components.VibraMarquee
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
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.settings.VibraSettingsOption
import app.vibra.ui.settings.VibraSettingsSingleChoiceDialog
import app.vibra.ui.settings.VibraSettingsTokens
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraShapes
import app.vibra.ui.theme.VibraTheme
import app.vibra.ui.theme.resolveContentGlassColor
import app.vibra.ui.theme.resolveContentGlassStroke
import dev.chrisbanes.haze.hazeSource
import kotlin.math.roundToInt
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.downloads.DownloadEntryUiModel
import moe.rukamori.archivetune.downloads.DownloadMediaType
import moe.rukamori.archivetune.downloads.DownloadSectionUiModel
import moe.rukamori.archivetune.playback.queues.ListQueue
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.ui.utils.formatFileSize
import moe.rukamori.archivetune.utils.makeTimeString
import moe.rukamori.archivetune.viewmodels.DownloadLibraryEvent
import moe.rukamori.archivetune.viewmodels.DownloadLibraryScreenState
import moe.rukamori.archivetune.viewmodels.DownloadLibrarySortField
import moe.rukamori.archivetune.viewmodels.DownloadLibrarySortOrder
import moe.rukamori.archivetune.viewmodels.DownloadLibraryTab
import moe.rukamori.archivetune.viewmodels.DownloadLibraryViewModel
import moe.rukamori.archivetune.viewmodels.DownloadRemovalConfirmation

private val DownloadsCompactHeaderHeight = 70.dp
private val DownloadsExpandedHeroHeight = 134.dp
private val DownloadsHeroMorphDistance = DownloadsExpandedHeroHeight - DownloadsCompactHeaderHeight

@Composable
fun VibraDownloadLibraryScreen(
    navController: NavController,
    modifier: Modifier = Modifier,
    viewModel: DownloadLibraryViewModel = hiltViewModel(),
) {
    val resources = LocalResources.current
    val focusManager = LocalFocusManager.current
    val playerConnection = LocalPlayerConnection.current
    val state by viewModel.screenState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val focusRequester = remember { FocusRequester() }
    var showSortDialog by rememberSaveable { mutableStateOf(false) }
    var expandedItemIds by remember { mutableStateOf(emptySet<String>()) }

    LaunchedEffect(viewModel, playerConnection, resources) {
        viewModel.events.collect { event ->
            when (event) {
                is DownloadLibraryEvent.Message -> {
                    snackbarHostState.showSnackbar(resources.getString(event.messageRes))
                }

                is DownloadLibraryEvent.Navigate -> {
                    navController.navigate(event.route)
                }

                is DownloadLibraryEvent.PlaySong -> {
                    playerConnection?.playQueue(
                        ListQueue(
                            title = event.metadata.title,
                            items = event.queue.lazyMediaItems { metadata -> metadataOf(metadata) },
                            startIndex = event.startIndex,
                        ),
                    )
                }
            }
        }
    }

    val selectedTab = state.selectedTab()
    val query = state.query()
    val isSearchActive = state.isSearchActive()
    val showSearchBar = isSearchActive || query.isNotBlank()
    val sort = state.sort

    LaunchedEffect(isSearchActive) {
        if (isSearchActive) focusRequester.requestFocus()
    }

    BackHandler(enabled = showSearchBar) {
        viewModel.closeSearch()
        focusManager.clearFocus()
    }

    val downloadedListState = rememberLazyListState()
    val progressListState = rememberLazyListState()
    val activeListState =
        if (selectedTab == DownloadLibraryTab.PROGRESS) progressListState else downloadedListState

    val colors = VibraTheme.colors
    val hazeState = rememberScreenHazeSource()
    val topBlur = rememberVibraSharedBlurLayer("DownloadsTop", region = VibraBlurRegion.TopStrip(200.dp), minCaptureIntervalMs = 32L)
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val dockBottomPadding = LocalPlayerAwareWindowInsets.current.asPaddingValues().calculateBottomPadding()
    val bottomInset =
        LocalPlayerAwareWindowInsets.current
            .union(WindowInsets.ime)
            .only(WindowInsetsSides.Bottom)
            .asPaddingValues()
            .calculateBottomPadding()

    val headerState =
        rememberVibraCollapsibleHeaderState(
            listState = activeListState,
            morphDistance = DownloadsHeroMorphDistance,
            enabled = !showSearchBar,
        )
    val scrollProgress =
        remember(headerState, showSearchBar) {
            { if (!showSearchBar) headerState.progress.coerceIn(0f, 1f) else 1f }
        }

    val inProgress = selectedTab == DownloadLibraryTab.PROGRESS
    val activeSections =
        when (val current = state) {
            is DownloadLibraryScreenState.Success ->
                if (inProgress) current.library.progressSections else current.library.downloadedSections
            else -> emptyList()
        }
    val totalItemCount = remember(activeSections) { activeSections.sumOf { it.entries.size } }

    if (showSortDialog) {
        val options =
            listOf(
                VibraSettingsOption(DownloadLibrarySortField.DATE_MODIFIED, stringResource(R.string.sort_by_last_updated)),
                VibraSettingsOption(DownloadLibrarySortField.NAME, stringResource(R.string.sort_by_name)),
            )
        VibraSettingsSingleChoiceDialog(
            title = stringResource(R.string.vibra_detail_sort),
            options = options,
            selected = sort.field,
            onSelect = viewModel::selectSortField,
            onDismiss = { showSortDialog = false },
        )
    }

    state.pendingRemoval?.let { pending ->
        VibraConfirmDialog(
            title = stringResource(R.string.remove_download),
            body = stringResource(pending.confirmationMessageRes()),
            confirmLabel = stringResource(R.string.delete),
            severity = ConfirmSeverity.Destructive,
            onConfirm = viewModel::confirmRemove,
            onDismiss = viewModel::dismissRemoveConfirmation,
        )
    }

    // Floating Downloaded / In progress filter chips above the Dock.
    val bottomScrimOverlayHost = app.vibra.ui.shell.LocalBottomScrimOverlayHost.current
    val pageFlight = app.vibra.ui.shell.LocalPageFlight.current
    val latestDockBottomPadding by rememberUpdatedState(dockBottomPadding)
    val latestSelectedTab by rememberUpdatedState(selectedTab)
    val latestOnSelectTab by rememberUpdatedState(viewModel::selectTab)

    if (bottomScrimOverlayHost != null) {
        DisposableEffect(bottomScrimOverlayHost, pageFlight) {
            bottomScrimOverlayHost.set("auto_playlist/{playlist}?tab={tab}", pageFlight) { interactive ->
                DownloadsFloatingTabBar(
                    selectedTab = latestSelectedTab,
                    onSelectTab = { tab -> if (interactive) latestOnSelectTab(tab) },
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(bottom = (latestDockBottomPadding + 6.dp).coerceAtLeast(18.dp)),
                )
            }
            onDispose { bottomScrimOverlayHost.clear("auto_playlist/{playlist}?tab={tab}", pageFlight) }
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
                DownloadsTopAmbientGlow(
                    statusTop = statusTop,
                    scrollProgress = scrollProgress,
                    modifier = Modifier.align(Alignment.TopCenter),
                )

                LazyColumn(
                    state = activeListState,
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .nestedScroll(headerState.nestedScrollConnection),
                    contentPadding =
                        PaddingValues(
                            start = VibraDimens.Gutter,
                            end = VibraDimens.Gutter,
                            top = statusTop,
                            bottom = bottomInset + 96.dp,
                        ),
                ) {
                    item(key = "downloads_header_spacer", contentType = "downloads_spacer") {
                        if (!showSearchBar) {
                            Spacer(
                                Modifier
                                    .fillMaxWidth()
                                    .vibraCollapsibleHeaderSpacer(
                                        state = headerState,
                                        compactHeight = DownloadsCompactHeaderHeight,
                                        morphDistance = DownloadsHeroMorphDistance,
                                    ),
                            )
                        } else {
                            Spacer(Modifier.fillMaxWidth().height(DownloadsCompactHeaderHeight + 8.dp))
                        }
                    }

                    item(key = "downloads_controls", contentType = "downloads_controls") {
                        DownloadsHeroControls(
                            sortField = sort.field,
                            sortOrder = sort.order,
                            totalItemCount = totalItemCount,
                            onOpenSort = { showSortDialog = true },
                            onToggleSortOrder = {
                                val next =
                                    if (sort.order == DownloadLibrarySortOrder.ASCENDING) {
                                        DownloadLibrarySortOrder.DESCENDING
                                    } else {
                                        DownloadLibrarySortOrder.ASCENDING
                                    }
                                viewModel.selectSortOrder(next)
                            },
                            modifier = Modifier.padding(bottom = 14.dp),
                        )
                    }

                    when (val current = state) {
                        is DownloadLibraryScreenState.Loading -> {
                            item(key = "downloads_loading", contentType = "downloads_state") {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    VibraLoadingIndicator(contained = true)
                                }
                            }
                        }

                        is DownloadLibraryScreenState.Error -> {
                            item(key = "downloads_error", contentType = "downloads_state") {
                                DownloadsStateCard(
                                    icon = VibraIcons.DangerTriangle,
                                    title = stringResource(current.messageRes),
                                )
                            }
                        }

                        is DownloadLibraryScreenState.Empty,
                        is DownloadLibraryScreenState.Success,
                        -> {
                            if (activeSections.isEmpty()) {
                                item(key = "downloads_empty", contentType = "downloads_state") {
                                    DownloadsStateCard(
                                        icon =
                                            when {
                                                query.isNotBlank() -> VibraIcons.Search
                                                inProgress -> VibraIcons.Download
                                                else -> VibraIcons.Offline
                                            },
                                        title =
                                            stringResource(
                                                when {
                                                    query.isNotBlank() -> R.string.no_matching_downloads
                                                    inProgress -> R.string.no_downloads_in_progress
                                                    else -> R.string.no_downloads
                                                },
                                            ),
                                        description =
                                            stringResource(
                                                when {
                                                    query.isNotBlank() -> R.string.vibra_downloads_search_empty_desc
                                                    inProgress -> R.string.vibra_downloads_progress_empty_desc
                                                    else -> R.string.vibra_downloads_empty_desc
                                                },
                                            ),
                                    )
                                }
                            } else {
                                downloadSectionItems(
                                    sections = activeSections,
                                    inProgress = inProgress,
                                    expandedItemIds = expandedItemIds,
                                    onToggleExpand = { entryId ->
                                        expandedItemIds =
                                            if (entryId in expandedItemIds) {
                                                expandedItemIds - entryId
                                            } else {
                                                expandedItemIds + entryId
                                            }
                                    },
                                    onOpenEntry = viewModel::open,
                                    onPauseEntry = viewModel::pause,
                                    onResumeEntry = viewModel::resume,
                                    onRemoveEntry = { entry ->
                                        if (inProgress) viewModel.remove(entry) else viewModel.requestRemove(entry)
                                    },
                                    onPauseSection = viewModel::pause,
                                    onResumeSection = viewModel::resume,
                                    onRemoveSection = { section ->
                                        if (inProgress) viewModel.remove(section) else viewModel.requestRemove(section)
                                    },
                                )
                            }
                        }
                    }
                }
            }

            CompositionLocalProvider(LocalVibraSharedBlur provides topBlur) {
                DownloadsTopBarOverlay(
                    viewportWidth = viewportWidth,
                    statusTop = statusTop,
                    title = stringResource(R.string.downloads),
                    showSearchBar = showSearchBar,
                    query = query,
                    onQueryChange = viewModel::updateQuery,
                    onClearSearch = viewModel::clearQuery,
                    onCloseSearch = {
                        viewModel.closeSearch()
                        focusManager.clearFocus()
                    },
                    onSearchSubmit = {
                        viewModel.submitSearch()
                        focusManager.clearFocus()
                    },
                    focusRequester = focusRequester,
                    scrollProgress = scrollProgress,
                    onBack = { navController.navigateUp() },
                    onBackLongClick = { navController.backToMain() },
                    onOpenSearch = viewModel::activateSearch,
                    onExpandToHero = { headerState.expandToHero() },
                    modifier =
                        Modifier
                            .align(Alignment.TopCenter)
                            .zIndex(2f),
                )
            }

            SnackbarHost(
                hostState = snackbarHostState,
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = bottomInset + 76.dp)
                        .zIndex(3f),
            )
        }
    }
}

private fun LazyListScope.downloadSectionItems(
    sections: List<DownloadSectionUiModel>,
    inProgress: Boolean,
    expandedItemIds: Set<String>,
    onToggleExpand: (String) -> Unit,
    onOpenEntry: (DownloadEntryUiModel) -> Unit,
    onPauseEntry: (DownloadEntryUiModel) -> Unit,
    onResumeEntry: (DownloadEntryUiModel) -> Unit,
    onRemoveEntry: (DownloadEntryUiModel) -> Unit,
    onPauseSection: (DownloadSectionUiModel) -> Unit,
    onResumeSection: (DownloadSectionUiModel) -> Unit,
    onRemoveSection: (DownloadSectionUiModel) -> Unit,
) {
    sections.forEach { section ->
        item(key = "section_${section.mediaType}", contentType = "download_section_header") {
            DownloadSectionHeaderRow(
                section = section,
                inProgress = inProgress,
                onPause = { onPauseSection(section) },
                onResume = { onResumeSection(section) },
                onRemove = { onRemoveSection(section) },
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 14.dp, bottom = 8.dp)
                        .animateItem(
                            fadeInSpec = VibraMotion.listFadeIn(),
                            fadeOutSpec = VibraMotion.listFadeOut(),
                            placementSpec = VibraMotion.listPlacement(),
                        ),
            )
        }

        items(
            items = section.entries,
            key = { entry -> "${section.mediaType}_${entry.id}" },
            contentType = { "download_entry" },
        ) { entry ->
            val isExpanded = entry.id in expandedItemIds
            DownloadEntryCard(
                entry = entry,
                inProgress = inProgress,
                isExpanded = isExpanded,
                onOpen = { onOpenEntry(entry) },
                onOpenChild = onOpenEntry,
                onToggleExpand = { onToggleExpand(entry.id) },
                onPause = { onPauseEntry(entry) },
                onResume = { onResumeEntry(entry) },
                onRemove = { onRemoveEntry(entry) },
                onRemoveChild = onRemoveEntry,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .animateItem(
                            fadeInSpec = VibraMotion.listFadeIn(),
                            fadeOutSpec = VibraMotion.listFadeOut(),
                            placementSpec = VibraMotion.listPlacement(),
                        ),
            )
        }
    }
}

@Composable
private fun DownloadsHeroControls(
    sortField: DownloadLibrarySortField,
    sortOrder: DownloadLibrarySortOrder,
    totalItemCount: Int,
    onOpenSort: () -> Unit,
    onToggleSortOrder: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VibraGlassPillButton(
            text =
                stringResource(
                    if (sortField == DownloadLibrarySortField.NAME) {
                        R.string.sort_by_name
                    } else {
                        R.string.sort_by_last_updated
                    },
                ),
            icon = VibraIcons.Tuning,
            onClick = onOpenSort,
            height = 38.dp,
            iconSize = 16.dp,
            useRealBlur = false,
            role = VibraGlassRole.Content,
        )
        VibraGlassIconButton(
            icon = if (sortOrder == DownloadLibrarySortOrder.ASCENDING) VibraIcons.ArrowUp else VibraIcons.ArrowDown,
            contentDescription =
                stringResource(
                    if (sortOrder == DownloadLibrarySortOrder.ASCENDING) {
                        R.string.sort_order_ascending
                    } else {
                        R.string.sort_order_descending
                    },
                ),
            onClick = onToggleSortOrder,
            size = 38.dp,
            iconSize = 16.dp,
            useRealBlur = false,
            role = VibraGlassRole.Content,
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = pluralStringResource(R.plurals.vibra_n_items, totalItemCount, totalItemCount),
            style = VibraSettingsTokens.FooterNoteStyle,
            color = VibraTheme.colors.secondary,
            maxLines = 1,
        )
    }
}

@Composable
private fun DownloadsFloatingTabBar(
    selectedTab: DownloadLibraryTab,
    onSelectTab: (DownloadLibraryTab) -> Unit,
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
        VibraChip(
            label = stringResource(R.string.filter_downloaded),
            selected = selectedTab == DownloadLibraryTab.DOWNLOADED,
            onClick = { onSelectTab(DownloadLibraryTab.DOWNLOADED) },
            modifier = Modifier.weight(1f),
            useRealBlur = true,
            useTickHaptic = true,
        )
        VibraChip(
            label = stringResource(R.string.download_in_progress),
            selected = selectedTab == DownloadLibraryTab.PROGRESS,
            onClick = { onSelectTab(DownloadLibraryTab.PROGRESS) },
            modifier = Modifier.weight(1f),
            useRealBlur = true,
            useTickHaptic = true,
        )
    }
}

@Composable
private fun DownloadSectionHeaderRow(
    section: DownloadSectionUiModel,
    inProgress: Boolean,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VibraTheme.colors
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            painter = painterResource(section.mediaType.iconRes()),
            contentDescription = null,
            tint = colors.muted,
            modifier = Modifier.size(18.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = stringResource(section.mediaType.titleRes()),
                style = VibraSettingsTokens.SectionHeaderStyle,
                color = colors.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text =
                    if (inProgress) {
                        stringResource(
                            R.string.download_progress_summary,
                            section.percent,
                            formatFileSize(section.speedBytesPerSecond),
                        )
                    } else {
                        section.countText()
                    },
                style = VibraSettingsTokens.FooterNoteStyle,
                color = colors.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (inProgress) {
            VibraGlassIconButton(
                icon = if (section.paused) VibraIcons.Play else VibraIcons.Pause,
                contentDescription =
                    stringResource(if (section.paused) R.string.resume_download else R.string.pause_download),
                onClick = if (section.paused) onResume else onPause,
                size = 38.dp,
                iconSize = 16.dp,
                useRealBlur = false,
                role = VibraGlassRole.Content,
            )
        }
        VibraGlassIconButton(
            icon = if (inProgress) VibraIcons.Close else VibraIcons.Trash,
            contentDescription = stringResource(if (inProgress) android.R.string.cancel else R.string.remove_download),
            onClick = onRemove,
            size = 38.dp,
            iconSize = 16.dp,
            useRealBlur = false,
            role = VibraGlassRole.Content,
            tint = if (inProgress) colors.accent else VibraNoir.DangerSoft,
        )
    }
}

@Composable
private fun DownloadEntryCard(
    entry: DownloadEntryUiModel,
    inProgress: Boolean,
    isExpanded: Boolean,
    onOpen: () -> Unit,
    onOpenChild: (DownloadEntryUiModel) -> Unit,
    onToggleExpand: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRemove: () -> Unit,
    onRemoveChild: (DownloadEntryUiModel) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VibraTheme.colors
    val haptics = rememberVibraHaptics()
    val cardShape = VibraShapes.Large
    val cardBg = resolveContentGlassColor(colors.contentGlassFallback, Color.Unspecified)
    val cardStroke = resolveContentGlassStroke(colors.surfaceStroke, Color.Unspecified)

    if (!inProgress && entry.children.isEmpty()) {
        val subtitle =
            remember(entry.supportingText, entry.totalCount, entry.destinationRoute) {
                entry.supportingText.orEmpty()
            }
        val durationText =
            remember(entry.durationSeconds) {
                entry.durationSeconds?.let { makeTimeString(it * 1_000L) }
            }
        VibraDetailTrackRowContent(
            title = entry.title,
            subtitle =
                if (subtitle.isNotBlank()) {
                    subtitle
                } else if (entry.destinationRoute != null || entry.totalCount > 1) {
                    pluralStringResource(R.plurals.n_song, entry.totalCount, entry.totalCount)
                } else {
                    ""
                },
            leading =
                DetailTrackLeading.Thumbnail(
                    artworkUrl = entry.thumbnailUrl,
                    fallbackIcon = entry.placeholderIcon(),
                ),
            durationText = durationText,
            horizontalPadding = 6.dp,
            onClick = onOpen,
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
                    icon = VibraIcons.Trash,
                    contentDescription = stringResource(R.string.remove_download),
                    onClick = onRemove,
                    size = 36.dp,
                    iconSize = 18.dp,
                    tint = VibraNoir.DangerSoft,
                )
            },
            modifier = modifier,
        )
        return
    }

    Column(
        modifier =
            modifier
                .clip(cardShape)
                .background(cardBg, cardShape)
                .then(if (cardStroke.alpha > 0f) Modifier.border(1.dp, cardStroke, cardShape) else Modifier)
                .clickable(
                    role = Role.Button,
                    onClick = {
                        haptics.press()
                        if (inProgress || entry.children.isEmpty()) onOpen() else onToggleExpand()
                    },
                ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            VibraArtwork(
                url = entry.thumbnailUrl,
                shape = VibraShapes.Small,
                sizePx = SmallArtworkPx,
                fallbackIcon = entry.placeholderIcon(),
                modifier = Modifier.size(52.dp),
            )

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = entry.title,
                    style = VibraSettingsTokens.RowTitleStyle,
                    color = colors.accent,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                entry.supportingText?.takeIf(String::isNotBlank)?.let { supporting ->
                    Text(
                        text = supporting,
                        style = VibraSettingsTokens.RowSubtitleStyle,
                        color = colors.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (inProgress) {
                    if (entry.failed) {
                        Text(
                            text = stringResource(R.string.download_failed_state),
                            style = VibraSettingsTokens.FooterNoteStyle,
                            color = VibraNoir.Danger,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.download_progress_percent, entry.percent),
                            style = VibraSettingsTokens.FooterNoteStyle,
                            color = colors.muted,
                        )
                        Text(
                            text = stringResource(R.string.download_speed, formatFileSize(entry.speedBytesPerSecond)),
                            style = VibraSettingsTokens.FooterNoteStyle,
                            color = colors.secondary,
                        )
                    }
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(colors.badgeFill),
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth(entry.progress.coerceIn(0f, 1f))
                                    .fillMaxHeight()
                                    .clip(CircleShape)
                                    .background(if (entry.failed) VibraNoir.Danger else colors.accent),
                        )
                    }
                } else if (entry.destinationRoute != null || entry.totalCount > 1) {
                    Text(
                        text = pluralStringResource(R.plurals.n_song, entry.totalCount, entry.totalCount),
                        style = VibraSettingsTokens.FooterNoteStyle,
                        color = colors.secondary,
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (inProgress) {
                    VibraGlassIconButton(
                        icon = if (entry.paused) VibraIcons.Play else VibraIcons.Pause,
                        contentDescription =
                            stringResource(if (entry.paused) R.string.resume_download else R.string.pause_download),
                        onClick = if (entry.paused) onResume else onPause,
                        size = 38.dp,
                        iconSize = 16.dp,
                        useRealBlur = false,
                        role = VibraGlassRole.Content,
                    )
                } else if (entry.children.isNotEmpty()) {
                    VibraGlyphButton(
                        icon = if (isExpanded) VibraIcons.ChevronUp else VibraIcons.ChevronDown,
                        contentDescription =
                            stringResource(
                                if (isExpanded) R.string.vibra_section_expanded else R.string.vibra_section_collapsed,
                            ),
                        onClick = onToggleExpand,
                        size = 36.dp,
                        iconSize = 18.dp,
                        tint = colors.muted,
                    )
                }
                VibraGlyphButton(
                    icon = if (inProgress) VibraIcons.Close else VibraIcons.Trash,
                    contentDescription =
                        stringResource(if (inProgress) android.R.string.cancel else R.string.remove_download),
                    onClick = onRemove,
                    size = 36.dp,
                    iconSize = 18.dp,
                    tint = if (inProgress) colors.muted else VibraNoir.DangerSoft,
                )
            }
        }

        AnimatedVisibility(
            visible = isExpanded && entry.children.isNotEmpty(),
            enter = expandVertically(Liquid.spatial()) + fadeIn(Liquid.effects()),
            exit = shrinkVertically(Liquid.spatial()) + fadeOut(Liquid.effects()),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 14.dp),
                    thickness = 0.5.dp,
                    color = colors.hairlineDivider,
                )
                Column(modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp)) {
                    entry.children.forEach { child ->
                        val childDuration = child.durationSeconds?.let { makeTimeString(it * 1_000L) }
                        VibraDetailTrackRowContent(
                            title = child.title,
                            subtitle = child.supportingText.orEmpty(),
                            leading =
                                DetailTrackLeading.Thumbnail(
                                    artworkUrl = child.thumbnailUrl,
                                    fallbackIcon = child.placeholderIcon(),
                                ),
                            durationText = childDuration,
                            horizontalPadding = 8.dp,
                            onClick = { onOpenChild(child) },
                            trailingContent = {
                                if (!childDuration.isNullOrBlank()) {
                                    Text(
                                        text = childDuration,
                                        style = VibraSettingsTokens.FooterNoteStyle,
                                        color = colors.secondary,
                                    )
                                }
                                VibraGlyphButton(
                                    icon = VibraIcons.Trash,
                                    contentDescription = stringResource(R.string.remove_download),
                                    onClick = { onRemoveChild(child) },
                                    size = 34.dp,
                                    iconSize = 16.dp,
                                    tint = VibraNoir.DangerSoft,
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadsStateCard(
    icon: Int,
    title: String,
    description: String? = null,
    modifier: Modifier = Modifier,
) {
    val colors = VibraTheme.colors
    val cardShape = VibraShapes.Large
    val cardBg = resolveContentGlassColor(colors.contentGlassFallback, Color.Unspecified)
    val cardStroke = resolveContentGlassStroke(colors.surfaceStroke, Color.Unspecified)

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(top = 12.dp)
                .clip(cardShape)
                .background(cardBg, cardShape)
                .then(if (cardStroke.alpha > 0f) Modifier.border(1.dp, cardStroke, cardShape) else Modifier)
                .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier.size(56.dp).clip(CircleShape).background(colors.badgeFill),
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
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = colors.accent,
            textAlign = TextAlign.Center,
        )
        if (!description.isNullOrBlank()) {
            Text(
                text = description,
                style = VibraSettingsTokens.RowSubtitleStyle,
                color = colors.muted,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 360.dp),
            )
        }
    }
}

@Composable
private fun DownloadsTopAmbientGlow(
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
private fun DownloadsTopBarOverlay(
    viewportWidth: Dp,
    statusTop: Dp,
    title: String,
    showSearchBar: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    onClearSearch: () -> Unit,
    onCloseSearch: () -> Unit,
    onSearchSubmit: () -> Unit,
    focusRequester: FocusRequester,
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

        if (showSearchBar) {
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
                            if (query.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.search_downloads),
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
                        if (query.isNotEmpty()) {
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
        } else {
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

@Composable
private fun DownloadSectionUiModel.countText(): String =
    when (mediaType) {
        DownloadMediaType.PLAYLIST -> pluralStringResource(R.plurals.n_playlist, entries.size, entries.size)
        DownloadMediaType.ALBUM -> pluralStringResource(R.plurals.n_album, entries.size, entries.size)
        DownloadMediaType.SONG -> pluralStringResource(R.plurals.n_song, entries.size, entries.size)
    }

private fun DownloadMediaType.titleRes(): Int =
    when (this) {
        DownloadMediaType.PLAYLIST -> R.string.playlists
        DownloadMediaType.ALBUM -> R.string.albums
        DownloadMediaType.SONG -> R.string.songs
    }

private fun DownloadMediaType.iconRes(): Int =
    when (this) {
        DownloadMediaType.PLAYLIST -> VibraIcons.Playlist
        DownloadMediaType.ALBUM -> VibraIcons.Album
        DownloadMediaType.SONG -> VibraIcons.MusicNote
    }

private fun DownloadEntryUiModel.placeholderIcon(): Int =
    when {
        destinationRoute?.startsWith("album/") == true -> VibraIcons.Album
        destinationRoute != null -> VibraIcons.Playlist
        else -> VibraIcons.MusicNote
    }

private fun DownloadLibraryScreenState.selectedTab(): DownloadLibraryTab =
    when (this) {
        is DownloadLibraryScreenState.Loading -> selectedTab
        is DownloadLibraryScreenState.Success -> selectedTab
        is DownloadLibraryScreenState.Empty -> selectedTab
        is DownloadLibraryScreenState.Error -> selectedTab
    }

private fun DownloadLibraryScreenState.query(): String =
    when (this) {
        is DownloadLibraryScreenState.Loading -> query
        is DownloadLibraryScreenState.Success -> query
        is DownloadLibraryScreenState.Empty -> query
        is DownloadLibraryScreenState.Error -> query
    }

private fun DownloadLibraryScreenState.isSearchActive(): Boolean =
    when (this) {
        is DownloadLibraryScreenState.Loading -> isSearchActive
        is DownloadLibraryScreenState.Success -> isSearchActive
        is DownloadLibraryScreenState.Empty -> isSearchActive
        is DownloadLibraryScreenState.Error -> isSearchActive
    }

private fun DownloadRemovalConfirmation.confirmationMessageRes(): Int =
    when (this) {
        is DownloadRemovalConfirmation.Entry -> R.string.remove_download_confirm
        is DownloadRemovalConfirmation.Section -> R.string.remove_download_section_confirm
    }
