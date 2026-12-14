/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 *
 * Vibra: Noir Moderno Podcast detail screen aligned 1:1 with Album/Playlist detail pages
 * (`VibraMediaDetailScaffold`, `VibraCollapsibleHeaderState`, `vibraGlassItems`, Resume CTA,
 * per-episode progress indicators, and Dock-aware bottom padding).
 */

@file:OptIn(ExperimentalFoundationApi::class)

package moe.rukamori.archivetune.ui.screens.podcast

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.playback.lazyMediaItems
import app.vibra.playback.metadataOf
import app.vibra.ui.components.GroupedItemPosition
import app.vibra.ui.components.MediaMenuHeader
import app.vibra.ui.components.MediaMenuLayout
import app.vibra.ui.components.MediaMenuRow
import app.vibra.ui.components.MenuCard
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraDialogTokens
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.components.vibraGlassItems
import app.vibra.ui.detail.MediaDetailHeroAction
import app.vibra.ui.detail.MediaDetailTopBarMode
import app.vibra.ui.detail.MediaHeroBackdropMode
import app.vibra.ui.detail.VibraMediaDetailFooter
import app.vibra.ui.detail.VibraMediaDetailScaffold
import app.vibra.ui.detail.VibraMediaDetailSkeleton
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.VibraPressScale
import app.vibra.ui.motion.vibraPressScale
import app.vibra.ui.shell.LocalPageFlight
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.extensions.togglePlayPause
import moe.rukamori.archivetune.playback.queues.ListQueue
import moe.rukamori.archivetune.podcast.PodcastAction
import moe.rukamori.archivetune.podcast.PodcastEpisodeUiModel
import moe.rukamori.archivetune.podcast.PodcastEvent
import moe.rukamori.archivetune.podcast.PodcastScreenState
import moe.rukamori.archivetune.podcast.PodcastUiState
import moe.rukamori.archivetune.ui.component.LocalMenuState
import moe.rukamori.archivetune.ui.component.MediaDetailStatePanel
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.viewmodels.PodcastViewModel

const val PodcastRoute = "podcast/{browseId}"

@Composable
fun PodcastScreen(
    navController: NavController,
    viewModel: PodcastViewModel = hiltViewModel(),
) {
    val state by viewModel.screenState.collectAsStateWithLifecycle()
    val playerConnection = LocalPlayerConnection.current
    val activeMediaMetadata by
        remember(playerConnection) {
            playerConnection?.mediaMetadata
        }?.collectAsStateWithLifecycle(initialValue = null) ?: remember { mutableStateOf(null) }
    val isPlaying by
        remember(playerConnection) {
            playerConnection?.isPlaying
        }?.collectAsStateWithLifecycle(initialValue = false) ?: remember { mutableStateOf(false) }

    val snackbarHostState = remember { SnackbarHostState() }
    val unknownErrorMessage = stringResource(R.string.error_unknown)
    val loginRequiredMessage = stringResource(R.string.not_logged_in_youtube)
    val syncDisabledMessage = stringResource(R.string.sync_disabled)
    val onRetry = remember(viewModel) { { viewModel.onAction(PodcastAction.Retry) } }
    val onLoadMore = remember(viewModel) { { viewModel.onAction(PodcastAction.LoadMore) } }
    val onPlayAll = remember(viewModel) { { viewModel.onAction(PodcastAction.PlayAll) } }
    val onTogglePodcastSave = remember(viewModel) { { viewModel.onAction(PodcastAction.TogglePodcastSave) } }
    val onPlayEpisode =
        remember(viewModel, playerConnection, activeMediaMetadata) {
            { id: String ->
                if (activeMediaMetadata?.id == id && playerConnection != null) {
                    playerConnection.player.togglePlayPause()
                } else {
                    viewModel.onAction(PodcastAction.PlayEpisode(id))
                }
            }
        }
    val onToggleEpisodeLibrary =
        remember(viewModel) { { id: String -> viewModel.onAction(PodcastAction.ToggleEpisodeLibrary(id)) } }
    val onBack: () -> Unit = remember(navController) { { navController.navigateUp() } }
    val onBackLongClick: () -> Unit = remember(navController) { { navController.backToMain() } }
    val onSearchAction = remember(viewModel) { viewModel::onAction }

    LaunchedEffect(viewModel, playerConnection, unknownErrorMessage, loginRequiredMessage, syncDisabledMessage) {
        viewModel.events.collect { event ->
            when (event) {
                is PodcastEvent.Play -> {
                    playerConnection?.playQueue(
                        ListQueue(
                            title = event.request.title,
                            items = event.request.items.lazyMediaItems { metadata -> metadataOf(metadata) },
                            startIndex = event.request.startIndex,
                            position = event.request.startPositionMs,
                        ),
                    )
                }

                is PodcastEvent.ShowMessage -> {
                    val message =
                        when (event.messageResId) {
                            R.string.error_unknown -> unknownErrorMessage
                            R.string.not_logged_in_youtube -> loginRequiredMessage
                            R.string.sync_disabled -> syncDisabledMessage
                            else -> unknownErrorMessage
                        }
                    snackbarHostState.showSnackbar(message)
                }
            }
        }
    }

    PodcastScreenContent(
        state = state,
        activeEpisodeId = activeMediaMetadata?.id,
        isPlaying = isPlaying,
        snackbarHostState = snackbarHostState,
        onBack = onBack,
        onBackLongClick = onBackLongClick,
        onSearchAction = onSearchAction,
        onRetry = onRetry,
        onLoadMore = onLoadMore,
        onPlayAll = onPlayAll,
        onPlayEpisode = onPlayEpisode,
        onTogglePodcastSave = onTogglePodcastSave,
        onToggleEpisodeLibrary = onToggleEpisodeLibrary,
    )
}

@Composable
private fun PodcastScreenContent(
    state: PodcastScreenState,
    activeEpisodeId: String?,
    isPlaying: Boolean,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onBackLongClick: () -> Unit,
    onSearchAction: (PodcastAction) -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onPlayAll: () -> Unit,
    onPlayEpisode: (String) -> Unit,
    onTogglePodcastSave: () -> Unit,
    onToggleEpisodeLibrary: (String) -> Unit,
) {
    val uiState = (state as? PodcastScreenState.Success)?.uiState
    val openingPreview = LocalPageFlight.current?.openingMediaPreview()
    val menuState = LocalMenuState.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val listState = rememberLazyListState()
    val focusRequester = remember { FocusRequester() }
    var searchField by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    var descriptionExpanded by rememberSaveable(uiState?.browseId) { mutableStateOf(false) }

    val isSearching = uiState?.isSearchActive == true
    val onCloseSearch =
        remember(onSearchAction, keyboardController) {
            {
                keyboardController?.hide()
                searchField = TextFieldValue()
                onSearchAction(PodcastAction.CloseSearch)
            }
        }
    BackHandler(enabled = isSearching, onBack = onCloseSearch)

    LaunchedEffect(isSearching) {
        if (isSearching) {
            listState.scrollToItem(0)
            runCatching { focusRequester.requestFocus() }
        } else {
            searchField = TextFieldValue()
        }
    }

    LaunchedEffect(
        listState,
        uiState?.canLoadMore,
        uiState?.isLoadingMore,
        uiState?.episodes?.size,
        uiState?.isSearchActive,
        uiState?.paginationErrorResId,
    ) {
        if (uiState == null || uiState.isSearchActive || uiState.paginationErrorResId != null) return@LaunchedEffect
        snapshotFlow {
            val layoutInfo = listState.layoutInfo
            val lastVisibleIndex = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            layoutInfo.totalItemsCount > 0 && lastVisibleIndex >= layoutInfo.totalItemsCount - PaginationThreshold
        }.distinctUntilChanged()
            .filter { shouldLoad -> shouldLoad && uiState.canLoadMore && !uiState.isLoadingMore }
            .collect { onLoadMore() }
    }

    val title = uiState?.title ?: openingPreview?.title.orEmpty()
    val artworkUrls =
        remember(uiState?.thumbnailUrl, openingPreview?.thumbnailUrl) {
            listOfNotNull(uiState?.thumbnailUrl ?: openingPreview?.thumbnailUrl)
        }
    val episodeCountLabel =
        uiState?.let {
            pluralStringResource(R.plurals.n_episode, it.episodes.size, it.episodes.size)
        }
    val subtitle =
        remember(uiState?.author, episodeCountLabel) {
            listOfNotNull(
                uiState?.author?.takeIf { it.isNotBlank() },
                episodeCountLabel,
            ).joinToString(MetadataSeparator).takeIf { it.isNotBlank() }
        }
    val resumeLabel =
        uiState?.resumeTarget?.formattedResumeTime?.let { formatted ->
            stringResource(R.string.vibra_podcast_resume_at, formatted)
        }
    val saveLabel = stringResource(if (uiState?.isSaved == true) R.string.vibra_podcast_saved else R.string.vibra_podcast_save)
    val trailingAction =
        uiState?.let { loaded ->
            MediaDetailHeroAction(
                label = saveLabel,
                icon = if (loaded.isSaved) VibraIcons.HeartFilled else VibraIcons.Heart,
                onClick = onTogglePodcastSave,
                enabled = !loaded.isSavePending,
            )
        }

    val searchEpisodesLabel = stringResource(R.string.search_episodes)
    val saveActionLabel =
        stringResource(
            if (uiState?.isSaved == true) R.string.remove_from_library else R.string.add_to_library,
        )
    val onMoreClick: (() -> Unit)? =
        uiState?.let { loaded ->
            {
                menuState.show {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(VibraDialogTokens.SectionGap),
                    ) {
                        MediaMenuHeader(
                            title = loaded.title,
                            subtitle = loaded.author.orEmpty(),
                            artworkUrl = loaded.thumbnailUrl,
                            layout = MediaMenuLayout.Compact,
                            onPlay = null,
                        )
                        MenuCard {
                            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                MediaMenuRow(
                                    headlineContent = { Text(text = searchEpisodesLabel) },
                                    leadingContent = {
                                        Icon(
                                            painter = painterResource(VibraIcons.Search),
                                            contentDescription = null,
                                            modifier = Modifier.size(22.dp),
                                        )
                                    },
                                    modifier =
                                        Modifier.clickable {
                                            menuState.dismiss()
                                            onSearchAction(PodcastAction.OpenSearch)
                                        },
                                )
                                MediaMenuRow(
                                    headlineContent = { Text(text = saveActionLabel) },
                                    leadingContent = {
                                        Icon(
                                            painter =
                                                painterResource(
                                                    if (loaded.isSaved) VibraIcons.HeartFilled else VibraIcons.Heart,
                                                ),
                                            contentDescription = null,
                                            modifier = Modifier.size(22.dp),
                                        )
                                    },
                                    modifier =
                                        Modifier.clickable {
                                            menuState.dismiss()
                                            onTogglePodcastSave()
                                        },
                                )
                            }
                        }
                    }
                }
            }
        }

    val topBarMode =
        if (isSearching) {
            MediaDetailTopBarMode.Search(
                query = searchField,
                onQueryChange = { next ->
                    searchField = next
                    onSearchAction(PodcastAction.SearchQueryChanged(next.text))
                },
                onClose = onCloseSearch,
                focusRequester = focusRequester,
            )
        } else {
            MediaDetailTopBarMode.Normal
        }

    val isLoading = state is PodcastScreenState.Loading
    val colors = VibraTheme.colors

    VibraMediaDetailScaffold(
        title = title,
        backdropMode = MediaHeroBackdropMode.PlaylistBlurred,
        artworkUrls = artworkUrls,
        listState = listState,
        onBack = if (isSearching) onCloseSearch else onBack,
        onBackLongClick = onBackLongClick,
        subtitle = subtitle,
        fallbackIcon = R.drawable.ic_solar_microphone,
        onPlay = if (uiState != null && uiState.visibleEpisodes.isNotEmpty()) onPlayAll else null,
        playLabel = resumeLabel,
        onShuffle = null,
        trailingHeroAction = trailingAction,
        onMoreClick = onMoreClick,
        topBarMode = topBarMode,
        isLoading = isLoading,
        showHero = uiState != null || (isLoading && openingPreview != null),
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.windowInsetsPadding(LocalPlayerAwareWindowInsets.current.union(WindowInsets.ime)),
            )
        },
    ) {
        when (state) {
            PodcastScreenState.Loading -> {
                item(key = "podcast_skeleton", contentType = "podcast_skeleton") {
                    VibraMediaDetailSkeleton(
                        isAlbum = false,
                        showHeroPlaceholder = openingPreview == null || isSearching,
                    )
                }
            }

            PodcastScreenState.Empty -> {
                item(key = "podcast_empty", contentType = "podcast_empty") {
                    MediaDetailStatePanel(
                        title = stringResource(R.string.episodes),
                        description = stringResource(R.string.podcast_has_no_episodes),
                        iconRes = R.drawable.ic_solar_microphone,
                        modifier = Modifier.fillParentMaxHeight(0.72f),
                    )
                }
            }

            is PodcastScreenState.Error -> {
                item(key = "podcast_error", contentType = "podcast_error") {
                    MediaDetailStatePanel(
                        title = stringResource(R.string.podcast),
                        description = stringResource(state.messageResId),
                        iconRes = R.drawable.ic_solar_danger_triangle_bold,
                        actionLabel = stringResource(R.string.retry),
                        onAction = onRetry,
                        modifier = Modifier.fillParentMaxHeight(0.72f),
                    )
                }
            }

            is PodcastScreenState.Success -> {
                val loaded = state.uiState
                if (!loaded.isSearchActive) {
                    loaded.description?.takeIf(String::isNotBlank)?.let { description ->
                        item(key = "podcast_description", contentType = "podcast_description") {
                            PodcastDescriptionBlock(
                                description = description,
                                expanded = descriptionExpanded,
                                onToggle = { descriptionExpanded = !descriptionExpanded },
                            )
                        }
                    }
                }

                if (loaded.visibleEpisodes.isNotEmpty()) {
                    vibraGlassItems(
                        items = loaded.visibleEpisodes,
                        key = { _, episode -> episode.id },
                        contentType = { _, _ -> "podcast_episode" },
                    ) { _, episode, position ->
                        VibraPodcastEpisodeRow(
                            episode = episode,
                            position = position,
                            isActive = activeEpisodeId == episode.id,
                            isPlaying = isPlaying && activeEpisodeId == episode.id,
                            onClick = remember(episode.id, onPlayEpisode) { { onPlayEpisode(episode.id) } },
                            onToggleLibrary =
                                remember(episode.id, onToggleEpisodeLibrary) {
                                    { onToggleEpisodeLibrary(episode.id) }
                                },
                        )
                    }
                }

                if (
                    loaded.isSearchActive &&
                    loaded.visibleEpisodes.isEmpty() &&
                    !loaded.isFiltering &&
                    !loaded.isLoadingMore &&
                    !loaded.canLoadMore &&
                    loaded.paginationErrorResId == null
                ) {
                    item(key = "podcast_search_empty", contentType = "podcast_search_empty") {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.no_results_found),
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.secondary,
                            )
                        }
                    }
                }

                loaded.paginationErrorResId?.let { messageResId ->
                    item(key = "podcast_page_error", contentType = "podcast_page_error") {
                        MediaDetailStatePanel(
                            title = stringResource(R.string.episodes),
                            description = stringResource(messageResId),
                            iconRes = R.drawable.ic_solar_danger_triangle_bold,
                            actionLabel = if (loaded.canLoadMore) stringResource(R.string.retry) else null,
                            onAction = if (loaded.canLoadMore) onLoadMore else null,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                        )
                    }
                }

                if (loaded.isLoadingMore || loaded.isFiltering) {
                    item(key = "podcast_loading_more", contentType = "podcast_loading_more") {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                        ) {
                            VibraLoadingIndicator(modifier = Modifier.size(22.dp), color = colors.accent)
                        }
                    }
                } else if (!loaded.isSearchActive && episodeCountLabel != null) {
                    item(key = "podcast_footer", contentType = "podcast_footer") {
                        VibraMediaDetailFooter(text = episodeCountLabel)
                    }
                }
            }
        }
    }
}

@Composable
private fun PodcastDescriptionBlock(
    description: String,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val colors = VibraTheme.colors
    val haptics = rememberVibraHaptics()
    var hasOverflow by remember(description) { mutableStateOf(false) }

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(bottom = 14.dp)
                .animateContentSize(animationSpec = VibraMotion.screen()),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = description,
            style =
                MaterialTheme.typography.bodyMedium.copy(
                    lineHeight = 20.sp,
                ),
            color = colors.muted,
            maxLines = if (expanded) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { result ->
                if (!expanded) {
                    hasOverflow = result.hasVisualOverflow
                }
            },
        )
        if (hasOverflow || expanded) {
            Text(
                text =
                    stringResource(
                        if (expanded) R.string.vibra_podcast_show_less else R.string.vibra_podcast_show_more,
                    ),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.accent,
                modifier =
                    Modifier
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Button,
                            onClick = {
                                haptics.tick()
                                onToggle()
                            },
                        )
                        .padding(vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun VibraPodcastEpisodeRow(
    episode: PodcastEpisodeUiModel,
    position: GroupedItemPosition,
    isActive: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onToggleLibrary: () -> Unit,
) {
    val colors = VibraTheme.colors
    val radii = LocalVibraRadii.current
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val saveInteractionSource = remember { MutableInteractionSource() }
    val savePressed by saveInteractionSource.collectIsPressedAsState()

    val rowBg by animateColorAsState(
        targetValue =
            when {
                pressed -> colors.tappedSurface
                isActive -> Color.White.copy(alpha = 0.08f)
                else -> Color.Transparent
            },
        animationSpec = VibraMotion.fadeFast(),
        label = "podcastRowBg",
    )

    val metadataLine =
        remember(episode.dateText, episode.durationText) {
            listOfNotNull(
                episode.dateText?.takeIf { it.isNotBlank() },
                episode.durationText?.takeIf { it.isNotBlank() },
            ).joinToString(MetadataSeparator)
        }
    val resumeFormatted = episode.formattedResumeTime
    val showDivider =
        position != GroupedItemPosition.Single && position != GroupedItemPosition.Last

    Column(
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = VibraDimens.RowHeight)
                    .vibraPressScale(pressed = pressed, scale = VibraPressScale.Row)
                    .clip(radii.glassRowShape)
                    .background(rowBg)
                    .clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        role = Role.Button,
                        onClick = {
                            haptics.press()
                            onClick()
                        },
                    )
                    .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            VibraArtwork(
                url = episode.thumbnailUrl,
                shape = radii.glassThumbShape,
                sizePx = SmallArtworkPx,
                fallbackIcon = R.drawable.ic_solar_microphone,
                entityKey = episode.id,
                modifier = Modifier.size(EpisodeArtworkSize),
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = episode.title,
                    style =
                        MaterialTheme.typography.titleMedium.copy(
                            fontSize = 15.sp,
                            lineHeight = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                    color = colors.accent,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                if (metadataLine.isNotBlank() || resumeFormatted != null || episode.isCompleted) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (resumeFormatted != null) {
                            Text(
                                text = stringResource(R.string.vibra_podcast_resume_at, resumeFormatted),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        } else if (episode.isCompleted) {
                            Icon(
                                painter = painterResource(VibraIcons.Check),
                                contentDescription = null,
                                tint = colors.muted,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = stringResource(R.string.vibra_podcast_played),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = colors.muted,
                                maxLines = 1,
                            )
                        }

                        if ((resumeFormatted != null || episode.isCompleted) && metadataLine.isNotBlank()) {
                            Text(
                                text = "·",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.secondary,
                            )
                        }

                        if (metadataLine.isNotBlank()) {
                            Text(
                                text = metadataLine,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = colors.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                episode.description?.takeIf(String::isNotBlank)?.let { description ->
                    Text(
                        text = description,
                        style =
                            MaterialTheme.typography.bodySmall.copy(
                                lineHeight = 16.sp,
                            ),
                        color = colors.secondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (episode.isInProgress) {
                    val progress = episode.progressFraction.coerceIn(0.03f, 0.99f)
                    val trackColor = colors.hairlineDivider
                    val fillColor = colors.accent
                    Spacer(Modifier.height(2.dp))
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .clip(CircleShape)
                                .drawBehind {
                                    val radius = size.height * 0.5f
                                    val cr = CornerRadius(radius, radius)
                                    drawRoundRect(
                                        color = trackColor,
                                        size = size,
                                        cornerRadius = cr,
                                    )
                                    drawRoundRect(
                                        color = fillColor,
                                        size = Size(size.width * progress, size.height),
                                        cornerRadius = cr,
                                    )
                                },
                    )
                }
            }

            val toggleCd =
                stringResource(
                    if (episode.isInLibrary) R.string.remove_from_library else R.string.add_to_library,
                )
            Box(
                modifier =
                    Modifier
                        .size(36.dp)
                        .vibraPressScale(pressed = savePressed, scale = VibraPressScale.Icon)
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = saveInteractionSource,
                            indication = null,
                            enabled = !episode.isLibraryPending,
                            role = Role.Button,
                            onClick = {
                                haptics.tick()
                                onToggleLibrary()
                            },
                        )
                        .semantics { contentDescription = toggleCd },
                contentAlignment = Alignment.Center,
            ) {
                if (episode.isLibraryPending) {
                    VibraLoadingIndicator(modifier = Modifier.size(18.dp), color = colors.accent)
                } else {
                    Icon(
                        painter =
                            painterResource(
                                if (episode.isInLibrary) VibraIcons.Check else VibraIcons.AddCircle,
                            ),
                        contentDescription = null,
                        tint = if (episode.isInLibrary || isPlaying) colors.accent else colors.secondary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        if (showDivider) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 80.dp, end = 12.dp)
                        .height(0.5.dp)
                        .background(colors.hairlineDivider),
            )
        }
    }
}

private val EpisodeArtworkSize = 56.dp
private const val MetadataSeparator = " · "
private const val PaginationThreshold = 5
