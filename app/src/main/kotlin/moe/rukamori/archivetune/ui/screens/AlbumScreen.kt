/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 *
 * Vibra: Noir Moderno Album screen with full-bleed album artwork hero, cover-tinted Noir
 * backdrop, symmetric collapsible 3-slot TopBar (`VibraCollapsibleHeaderState`), grouped
 * virtualized glass tracklist with track numbers, and similar album recommendations.
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package moe.rukamori.archivetune.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastForEachIndexed
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.ui.components.MediaCardKind
import app.vibra.ui.components.VibraAlbumCover
import app.vibra.ui.components.VibraDialogButton
import app.vibra.ui.components.VibraSectionHeader
import app.vibra.ui.components.vibraGlassItems
import app.vibra.ui.detail.DetailTrackLeading
import app.vibra.ui.detail.MediaDetailHeroAction
import app.vibra.ui.detail.MediaDetailTopBarMode
import app.vibra.ui.detail.MediaHeroBackdropMode
import app.vibra.ui.detail.UnifiedGlassTracklistThreshold
import app.vibra.ui.detail.VibraBlurReveal
import app.vibra.ui.detail.VibraDetailTrackRow
import app.vibra.ui.detail.VibraDetailTrackRowContent
import app.vibra.ui.detail.VibraMediaDetailFooter
import app.vibra.ui.detail.VibraMediaDetailFormat
import app.vibra.ui.detail.VibraMediaDetailScaffold
import app.vibra.ui.detail.VibraMediaDetailSkeleton
import app.vibra.ui.detail.VibraTracklistGlassCard
import app.vibra.ui.detail.mediaDetailDownloadHeroAction
import app.vibra.ui.detail.rememberDetailSummaryText
import app.vibra.ui.shell.LocalPageFlight
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import moe.rukamori.archivetune.LocalDownloadUtil
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.LocalSyncUtils
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.HideExplicitKey
import moe.rukamori.archivetune.db.entities.Album
import moe.rukamori.archivetune.extensions.togglePlayPause
import moe.rukamori.archivetune.playback.queues.LocalAlbumRadio
import moe.rukamori.archivetune.ui.component.DefaultDialog
import moe.rukamori.archivetune.ui.component.LocalMenuState
import moe.rukamori.archivetune.ui.component.MediaDetailStatePanel
import moe.rukamori.archivetune.ui.menu.AlbumMenu
import moe.rukamori.archivetune.ui.menu.SelectionSongMenu
import moe.rukamori.archivetune.ui.menu.SongMenu
import moe.rukamori.archivetune.ui.menu.YouTubeAlbumMenu
import moe.rukamori.archivetune.ui.utils.HeaderDownloadItem
import moe.rukamori.archivetune.ui.utils.HeaderDownloadState
import moe.rukamori.archivetune.extensions.toMediaItem
import moe.rukamori.archivetune.ui.utils.ItemWrapper
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.ui.utils.headerDownloadState
import moe.rukamori.archivetune.ui.utils.navigateToAlbum
import moe.rukamori.archivetune.ui.utils.navigateToArtist
import moe.rukamori.archivetune.ui.utils.sendAddMissingDownloads
import moe.rukamori.archivetune.ui.utils.sendRemoveDownloads
import moe.rukamori.archivetune.utils.rememberPreference
import moe.rukamori.archivetune.viewmodels.AlbumUiState
import moe.rukamori.archivetune.viewmodels.AlbumViewModel

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun AlbumScreen(
    navController: NavController,
    @Suppress("UNUSED_PARAMETER") scrollBehavior: TopAppBarScrollBehavior,
    viewModel: AlbumViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val menuState = LocalMenuState.current
    val libraryActions = LocalSyncUtils.current.libraryActions
    val downloadUtil = LocalDownloadUtil.current
    val downloads by downloadUtil.downloads.collectAsStateWithLifecycle()
    val playerConnection = LocalPlayerConnection.current ?: return

    val retry = remember(viewModel) { viewModel::retry }
    val isPlaying by playerConnection.isPlaying.collectAsStateWithLifecycle()
    val mediaMetadata by playerConnection.mediaMetadata.collectAsStateWithLifecycle()

    val albumWithSongs by viewModel.albumWithSongs.collectAsStateWithLifecycle()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val otherVersions by viewModel.otherVersions.collectAsStateWithLifecycle()
    val albumLogo by viewModel.albumLogo.collectAsStateWithLifecycle()
    val albumMotion by viewModel.albumMotion.collectAsStateWithLifecycle()
    val enrichedCoverUrl by viewModel.enrichedCoverUrl.collectAsStateWithLifecycle()
    val isHybridAlbum = viewModel.isHybridAlbum
    val hideExplicit by rememberPreference(key = HideExplicitKey, defaultValue = false)

    val wrappedSongs =
        remember(albumWithSongs, hideExplicit) {
            val filteredSongs =
                if (hideExplicit) {
                    albumWithSongs?.songs?.filter { !it.song.explicit } ?: emptyList()
                } else {
                    albumWithSongs?.songs ?: emptyList()
                }
            filteredSongs.map { item -> ItemWrapper(item) }.toMutableStateList()
        }

    var selection by remember { mutableStateOf(false) }
    if (selection) {
        BackHandler { selection = false }
    }

    val lazyListState = rememberLazyListState()
    val openingPreview = LocalPageFlight.current?.openingMediaPreview()

    val currentAlbum = albumWithSongs
    val hasSongs = currentAlbum?.songs?.isNotEmpty() == true
    val loadedAlbum = currentAlbum?.takeIf { hasSongs }
    val rawIsLoading = !hasSongs && (uiState == AlbumUiState.Loading || uiState == AlbumUiState.Success)
    val isLoading = app.vibra.ui.state.rememberSkeletonVisible(rawIsLoading)
    val showHero = loadedAlbum != null || (rawIsLoading && openingPreview != null)

    val title = loadedAlbum?.album?.title ?: openingPreview?.title.orEmpty()
    val rawArtworkUrl = if (loadedAlbum != null) loadedAlbum.album.thumbnailUrl else openingPreview?.thumbnailUrl
    val artworkUrl =
        enrichedCoverUrl?.takeIf { it.isNotBlank() }
            ?: app.vibra.ui.components.rememberEnrichedArtworkUrl(
                entityKey = app.vibra.metadata.MetadataNormalization.albumEntityKey(viewModel.albumId),
                fallbackUrl = rawArtworkUrl,
                lookupAlias =
                    loadedAlbum?.let {
                        app.vibra.metadata.MetadataNormalization.albumLookupAlias(
                            it.artists.firstOrNull()?.name.orEmpty(),
                            it.album.title,
                        )
                    },
            )
    val isBookmarked = !isHybridAlbum && loadedAlbum?.album?.bookmarkedAt != null

    val albumWord = stringResource(R.string.vibra_detail_album)
    val songsCountLabel =
        if (wrappedSongs.isNotEmpty()) {
            pluralStringResource(R.plurals.n_song, wrappedSongs.size, wrappedSongs.size)
        } else {
            null
        }
    val annotatedSubtitle =
        loadedAlbum?.let { album ->
            remember(album.artists, album.album.year, albumWord, songsCountLabel) {
                buildAnnotatedString {
                    album.artists.fastForEachIndexed { index, artist ->
                        if (artist.id.startsWith("hybrid_artist:")) {
                            append(artist.name)
                        } else {
                            withLink(
                                LinkAnnotation.Clickable(
                                    tag = artist.id,
                                    styles = TextLinkStyles(style = SpanStyle(textDecoration = TextDecoration.None)),
                                ) {
                                    navController.navigateToArtist(artist.id)
                                },
                            ) {
                                append(artist.name)
                            }
                        }
                        if (index != album.artists.lastIndex) {
                            append(", ")
                        }
                    }
                    val tailParts =
                        listOfNotNull(
                            albumWord,
                            album.album.year?.toString(),
                            songsCountLabel,
                        )
                    if (tailParts.isNotEmpty()) {
                        if (album.artists.isNotEmpty()) append(" · ")
                        append(tailParts.joinToString(" · "))
                    }
                }
            }
        }

    val totalDurationSec = remember(wrappedSongs) { wrappedSongs.sumOf { it.item.song.duration.toLong() } }
    val footerSummary = rememberDetailSummaryText(songCount = wrappedSongs.size, totalDurationSeconds = totalDurationSec)

    val albumSongIds = remember(loadedAlbum) { loadedAlbum?.songs?.map { it.id }.orEmpty() }
    val downloadState =
        remember(albumSongIds, downloads) {
            headerDownloadState(songIds = albumSongIds, downloads = downloads)
        }
    val saveLabel = stringResource(R.string.save)
    // Guardrail: hybrid albums are playable & cached, but cannot be saved as AlbumEntity or bulk-downloaded yet.
    val trailingAction =
        if (isHybridAlbum) {
            null
        } else {
            loadedAlbum?.let { album ->
                if (!isBookmarked) {
                    MediaDetailHeroAction(
                        label = saveLabel,
                        icon = VibraIcons.Heart,
                        onClick = { libraryActions.toggleAlbum(album.album) },
                    )
                } else {
                    mediaDetailDownloadHeroAction(
                        downloadState = downloadState,
                        onClick = {
                            when (downloadState) {
                                HeaderDownloadState.Completed -> {
                                    menuState.showDialog {
                                        DefaultDialog(
                                            onDismiss = menuState::dismissDialog,
                                            title = { Text(text = stringResource(R.string.remove_download)) },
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
                                                        sendRemoveDownloads(context = context, songIds = albumSongIds)
                                                    },
                                                    shapes = ButtonDefaults.shapes(),
                                                ) {
                                                    Text(text = stringResource(R.string.remove_download))
                                                }
                                            },
                                        ) {
                                            Text(
                                                text = stringResource(R.string.remove_download_section_confirm),
                                                style = MaterialTheme.typography.bodyLarge,
                                            )
                                        }
                                    }
                                }

                                is HeaderDownloadState.Partial -> {
                                    sendRemoveDownloads(
                                        context = context,
                                        songIds = albumSongIds,
                                        downloads = downloads,
                                    )
                                }

                                HeaderDownloadState.None -> {
                                    sendAddMissingDownloads(
                                        context = context,
                                        songs = album.songs.map { HeaderDownloadItem(id = it.id, title = it.song.title) },
                                        downloads = downloads,
                                    )
                                }
                            }
                        },
                    )
                }
            }
        }

    val visibleSongs = remember(wrappedSongs) { wrappedSongs.map { it.item } }
    val selectedCount = wrappedSongs.count { it.isSelected }
    val topBarMode =
        if (selection) {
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
        } else {
            MediaDetailTopBarMode.Normal
        }

    VibraMediaDetailScaffold(
        title = title,
        titleLogo = albumLogo,
        motionVideoUrl = albumMotion?.url,
        motionFallbackUrl = albumMotion?.fallbackUrl,
        backdropMode = MediaHeroBackdropMode.AlbumArtwork,
        artworkUrls = listOf(artworkUrl),
        listState = lazyListState,
        onBack = { navController.navigateUp() },
        onBackLongClick = { navController.backToMain() },
        annotatedSubtitle = annotatedSubtitle,
        fallbackIcon = R.drawable.ic_solar_vinyl,
        onPlay =
            loadedAlbum?.takeIf { visibleSongs.isNotEmpty() }?.let { album ->
                {
                    if (isHybridAlbum) {
                        playerConnection.playQueue(
                            moe.rukamori.archivetune.playback.queues.ListQueue(
                                title = album.album.title,
                                items = visibleSongs.map { it.toMediaItem() },
                                startIndex = 0,
                            ),
                        )
                    } else {
                        playerConnection.playQueue(LocalAlbumRadio(album.copy(songs = visibleSongs)))
                    }
                }
            },
        onShuffle =
            loadedAlbum?.takeIf { visibleSongs.isNotEmpty() }?.let { album ->
                {
                    if (isHybridAlbum) {
                        playerConnection.playQueue(
                            moe.rukamori.archivetune.playback.queues.ListQueue(
                                title = album.album.title,
                                items = visibleSongs.shuffled().map { it.toMediaItem() },
                                startIndex = 0,
                            ),
                        )
                    } else {
                        playerConnection.playQueue(
                            LocalAlbumRadio(album.copy(songs = visibleSongs.shuffled())),
                        )
                    }
                }
            },
        trailingHeroAction = trailingAction,
        onMoreClick =
            if (isHybridAlbum) {
                null
            } else {
                loadedAlbum?.let { album ->
                    {
                        menuState.show {
                            AlbumMenu(
                                originalAlbum = Album(album.album, album.artists),
                                navController = navController,
                                onDismiss = menuState::dismiss,
                                onSelectSongs = {
                                    wrappedSongs.forEach { it.isSelected = false }
                                    selection = true
                                },
                            )
                        }
                    }
                }
            },
        topBarMode = topBarMode,
        isLoading = isLoading,
        showHero = showHero,
    ) {
        if (hasSongs && loadedAlbum != null) {
            vibraGlassItems(
                items = wrappedSongs,
                key = { _, songWrapper -> songWrapper.item.id },
            ) { index, songWrapper, position ->
                val song = songWrapper.item
                VibraDetailTrackRow(
                    title = song.song.title,
                    subtitle = song.artists.joinToString { it.name },
                    leading = DetailTrackLeading.Number(song.song.trackNumber ?: (index + 1)),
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
                                playerConnection.togglePlayPause()
                            } else if (visibleSongs.isNotEmpty()) {
                                if (isHybridAlbum) {
                                    playerConnection.playQueue(
                                        moe.rukamori.archivetune.playback.queues.ListQueue(
                                            title = loadedAlbum.album.title,
                                            items = visibleSongs.map { it.toMediaItem() },
                                            startIndex = index,
                                        ),
                                    )
                                } else {
                                    playerConnection.playQueue(
                                        LocalAlbumRadio(loadedAlbum.copy(songs = visibleSongs), startIndex = index),
                                    )
                                }
                            }
                        } else {
                            songWrapper.isSelected = !songWrapper.isSelected
                        }
                    },
                    onLongClick = {
                        if (isHybridAlbum) {
                            // Guardrail: prevent opening SongMenu actions that persist unresolved hybridtrk: IDs.
                        } else if (selection) {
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

            if (footerSummary.isNotBlank()) {
                item(key = "album_footer") {
                    VibraMediaDetailFooter(text = footerSummary)
                }
            }

            if (otherVersions.isNotEmpty()) {
                item(key = "other_versions_section") {
                    VibraBlurReveal(delayMs = 80) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Spacer(Modifier.height(14.dp))
                            VibraSectionHeader(
                                title = stringResource(R.string.other_versions),
                                modifier = Modifier.padding(bottom = 12.dp),
                            )
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                items(
                                    items = otherVersions.distinctBy { it.id },
                                    key = { it.id },
                                ) { item ->
                                    VibraAlbumCover(
                                        title = item.title,
                                        subtitle = item.year?.toString(),
                                        artworkUrl = item.thumbnail,
                                        kind = MediaCardKind.Album,
                                        cornerRadius = VibraDimens.GlassRadius,
                                        onClick = { navController.navigateToAlbum(item.id) },
                                        onLongClick = {
                                            menuState.show {
                                                YouTubeAlbumMenu(
                                                    albumItem = item,
                                                    navController = navController,
                                                    onDismiss = menuState::dismiss,
                                                )
                                            }
                                        },
                                        modifier = Modifier.size(152.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else {
            when (val state = uiState) {
                AlbumUiState.Loading,
                AlbumUiState.Success,
                -> {
                    if (isLoading) {
                        item(key = "album_skeleton") {
                            VibraMediaDetailSkeleton(
                                isAlbum = true,
                                showHeroPlaceholder = openingPreview == null,
                            )
                        }
                    }
                }

                AlbumUiState.Empty -> {
                    item(key = "album_empty") {
                        MediaDetailStatePanel(
                            title = stringResource(R.string.empty_album),
                            description = stringResource(R.string.empty_album_desc),
                            iconRes = R.drawable.ic_solar_vinyl,
                            modifier = Modifier.fillParentMaxHeight(0.72f),
                        )
                    }
                }

                is AlbumUiState.Error -> {
                    item(key = "album_error") {
                        MediaDetailStatePanel(
                            title =
                                stringResource(
                                    if (state.isNotFound) R.string.album_not_found else R.string.error_unknown,
                                ),
                            description =
                                stringResource(
                                    if (state.isNotFound) R.string.album_not_found_desc else R.string.error_unknown,
                                ),
                            iconRes = R.drawable.ic_solar_danger_triangle_bold,
                            actionLabel = stringResource(R.string.retry),
                            onAction = retry,
                            modifier = Modifier.fillParentMaxHeight(0.72f),
                        )
                    }
                }
            }
        }
    }
}
