/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.browse

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.ui.components.MediaCardKind
import app.vibra.ui.components.VibraAlbumCover
import app.vibra.ui.components.VibraSectionHeader
import app.vibra.ui.motion.rememberVibraRevealSession
import app.vibra.ui.motion.vibraRevealOnEnter
import app.vibra.ui.theme.VibraDimens
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.ui.component.LocalMenuState
import moe.rukamori.archivetune.ui.menu.YouTubeAlbumMenu
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.ui.utils.navigateToAlbum
import moe.rukamori.archivetune.viewmodels.NewReleaseContent
import moe.rukamori.archivetune.viewmodels.NewReleaseUiState
import moe.rukamori.archivetune.viewmodels.NewReleaseViewModel

@Immutable
private enum class VibraNewReleaseTab(
    @StringRes val titleRes: Int,
) {
    All(R.string.filter_all),
    Albums(R.string.albums),
    Singles(R.string.singles),
    Ep(R.string.ep),
}

@Immutable
private data class VibraNewReleaseSection(
    val tab: VibraNewReleaseTab,
    val releases: List<AlbumItem>,
)

@Composable
fun VibraNewReleaseScreen(
    navController: NavController,
    modifier: Modifier = Modifier,
    viewModel: NewReleaseViewModel = hiltViewModel(),
) {
    val menuState = LocalMenuState.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val gridState = rememberLazyGridState()
    var selectedTab by rememberSaveable { mutableStateOf(VibraNewReleaseTab.All) }

    val loadedContent = (uiState as? NewReleaseUiState.Success)?.content
    val artworkUrls =
        remember(loadedContent) {
            if (loadedContent == null) {
                emptyList()
            } else {
                (loadedContent.albums + loadedContent.singles + loadedContent.eps)
                    .take(4)
                    .mapNotNull { it.thumbnail }
            }
        }
    val subtitle =
        loadedContent?.let {
            pluralStringResource(R.plurals.vibra_n_releases, it.totalReleases, it.totalReleases)
        }

    val allLabel = stringResource(R.string.filter_all)
    val albumsLabel = stringResource(R.string.albums)
    val singlesLabel = stringResource(R.string.singles)
    val epLabel = stringResource(R.string.ep)
    val chips =
        remember(allLabel, albumsLabel, singlesLabel, epLabel) {
            listOf(
                BrowseFilterChip(VibraNewReleaseTab.All, allLabel),
                BrowseFilterChip(VibraNewReleaseTab.Albums, albumsLabel),
                BrowseFilterChip(VibraNewReleaseTab.Singles, singlesLabel),
                BrowseFilterChip(VibraNewReleaseTab.Ep, epLabel),
            )
        }

    val onReleaseClick: (AlbumItem) -> Unit =
        remember(navController) {
            { album -> navController.navigateToAlbum(album.id) }
        }
    val onReleaseLongClick: (AlbumItem) -> Unit =
        remember(menuState, navController) {
            { album ->
                menuState.show {
                    YouTubeAlbumMenu(
                        albumItem = album,
                        navController = navController,
                        onDismiss = menuState::dismiss,
                    )
                }
            }
        }

    val revealSession = rememberVibraRevealSession("new_release_${selectedTab.name}")

    VibraBrowseGridScaffold(
        title = stringResource(R.string.new_releases),
        subtitle = subtitle,
        artworkUrls = artworkUrls,
        gridState = gridState,
        onBack = navController::navigateUp,
        onBackLongClick = navController::backToMain,
        isLoading = uiState is NewReleaseUiState.Loading,
        modifier = modifier,
    ) {
        when (val state = uiState) {
            NewReleaseUiState.Loading -> {
                items(
                    count = 8,
                    key = { "new_release_skeleton_$it" },
                    contentType = { "grid_skeleton" },
                ) {
                    VibraBrowseGridTileSkeleton()
                }
            }

            NewReleaseUiState.Error -> {
                item(
                    key = "new_release_error",
                    contentType = "error_state",
                    span = { GridItemSpan(maxLineSpan) },
                ) {
                    VibraBrowseStateCard(
                        title = stringResource(R.string.browse_load_failed),
                        body = stringResource(R.string.network_unavailable),
                        iconRes = R.drawable.ic_solar_danger_triangle_bold,
                        actionLabel = stringResource(R.string.retry),
                        onAction = viewModel::retry,
                    )
                }
            }

            NewReleaseUiState.Empty -> {
                item(
                    key = "new_release_empty",
                    contentType = "empty_state",
                    span = { GridItemSpan(maxLineSpan) },
                ) {
                    VibraBrowseStateCard(
                        title = stringResource(R.string.no_results_found),
                        body = stringResource(R.string.no_releases_found),
                        iconRes = R.drawable.ic_solar_vinyl,
                        actionLabel = stringResource(R.string.refresh),
                        onAction = viewModel::retry,
                    )
                }
            }

            is NewReleaseUiState.Success -> {
                item(
                    key = "new_release_tabs",
                    contentType = "filter_chips",
                    span = { GridItemSpan(maxLineSpan) },
                ) {
                    VibraBrowseChipRow(
                        chips = chips,
                        selected = selectedTab,
                        onSelect = { selectedTab = it },
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                }

                if (selectedTab == VibraNewReleaseTab.All) {
                    val sections = state.content.toSections()
                    sections.forEach { section ->
                        item(
                            key = "new_release_section_${section.tab.name}",
                            contentType = "release_carousel",
                            span = { GridItemSpan(maxLineSpan) },
                        ) {
                            NewReleaseCarouselSection(
                                title = stringResource(section.tab.titleRes),
                                releases = section.releases,
                                onSeeAll = { selectedTab = section.tab },
                                onReleaseClick = onReleaseClick,
                                onReleaseLongClick = onReleaseLongClick,
                            )
                        }
                    }
                } else {
                    val releases = state.content.releasesFor(selectedTab)
                    if (releases.isEmpty()) {
                        item(
                            key = "new_release_tab_empty_${selectedTab.name}",
                            contentType = "empty_state",
                            span = { GridItemSpan(maxLineSpan) },
                        ) {
                            VibraBrowseStateCard(
                                title = stringResource(R.string.no_releases_found),
                                body = stringResource(R.string.no_results_found),
                                iconRes = R.drawable.ic_solar_vinyl,
                                actionLabel = stringResource(R.string.refresh),
                                onAction = viewModel::retry,
                            )
                        }
                    } else {
                        items(
                            items = releases,
                            key = { "release_${selectedTab.name}_${it.id}" },
                            contentType = { "release_tile" },
                        ) { album ->
                            VibraAlbumCover(
                                title = album.title,
                                subtitle = ytItemSubtitle(album),
                                artworkUrl = album.thumbnail,
                                kind = MediaCardKind.Album,
                                cornerRadius = VibraDimens.GlassRadius,
                                onClick = { onReleaseClick(album) },
                                onLongClick = { onReleaseLongClick(album) },
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .vibraRevealOnEnter(
                                            itemKey = "release_${selectedTab.name}_${album.id}",
                                            session = revealSession,
                                            drift = 12.dp,
                                            durationMs = 280,
                                        ),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NewReleaseCarouselSection(
    title: String,
    releases: List<AlbumItem>,
    onSeeAll: () -> Unit,
    onReleaseClick: (AlbumItem) -> Unit,
    onReleaseLongClick: (AlbumItem) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        VibraSectionHeader(
            title = title,
            actionLabel = stringResource(R.string.vibra_see_all),
            onActionClick = onSeeAll,
        )
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            items(
                items = releases,
                key = { "carousel_${it.id}" },
                contentType = { "carousel_album" },
            ) { album ->
                VibraAlbumCover(
                    title = album.title,
                    subtitle = ytItemSubtitle(album),
                    artworkUrl = album.thumbnail,
                    kind = MediaCardKind.Album,
                    cornerRadius = VibraDimens.GlassRadius,
                    onClick = { onReleaseClick(album) },
                    onLongClick = { onReleaseLongClick(album) },
                    modifier = Modifier.width(156.dp),
                )
            }
        }
    }
}

private fun NewReleaseContent.releasesFor(tab: VibraNewReleaseTab): List<AlbumItem> =
    when (tab) {
        VibraNewReleaseTab.All -> emptyList()
        VibraNewReleaseTab.Albums -> albums
        VibraNewReleaseTab.Singles -> singles
        VibraNewReleaseTab.Ep -> eps
    }

private fun NewReleaseContent.toSections(): List<VibraNewReleaseSection> =
    buildList {
        if (albums.isNotEmpty()) add(VibraNewReleaseSection(VibraNewReleaseTab.Albums, albums))
        if (singles.isNotEmpty()) add(VibraNewReleaseSection(VibraNewReleaseTab.Singles, singles))
        if (eps.isNotEmpty()) add(VibraNewReleaseSection(VibraNewReleaseTab.Ep, eps))
    }
