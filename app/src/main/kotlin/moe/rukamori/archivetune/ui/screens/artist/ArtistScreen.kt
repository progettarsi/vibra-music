/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 *
 * Vibra: Noir Moderno Artist screen with dense layout, real 20 px Haze glass surfaces,
 * smooth Auto DJ-style blur-dissolve transitions (title, signature, portrait & video),
 * full-bleed animated/static Apple Music hero portrait, verified Wikidata P109 signature,
 * and symmetric collapsible 3-slot TopBar (`VibraCollapsibleHeaderState`).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)

package moe.rukamori.archivetune.ui.screens.artist

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.playback.lazyMediaItems
import app.vibra.playback.metadataOf
import app.vibra.ui.components.MediaCardKind
import app.vibra.ui.components.MediaMenuHeader
import app.vibra.ui.components.MediaMenuLayout
import app.vibra.ui.components.MediaMenuRow
import app.vibra.ui.components.MediaMenuSheet
import app.vibra.ui.components.VibraAlbumCover
import app.vibra.ui.components.rememberUpcomingReleaseReminderController
import app.vibra.ui.detail.ArtistDiscographyBento
import app.vibra.ui.detail.ArtistDiscographyTile
import app.vibra.ui.detail.ArtistLatestReleaseCardModel
import app.vibra.ui.detail.ArtistPopularGlassCard
import app.vibra.ui.detail.ArtistPopularTrackEntry
import app.vibra.ui.detail.ArtistReleaseSpotlightSection
import app.vibra.ui.detail.ArtistSectionHeader
import app.vibra.ui.detail.VibraArtistDetailScaffold
import app.vibra.ui.detail.VibraArtistFeedSkeleton
import app.vibra.ui.detail.VibraAutoDjBlurCrossfade
import app.vibra.ui.detail.VibraMediaDetailFormat
import app.vibra.ui.detail.artistGlassSurface
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.rememberVibraRevealSession
import app.vibra.ui.motion.vibraRevealOnEnter
import app.vibra.ui.navigation.rememberVibraItemActions
import app.vibra.ui.shell.LocalPageFlight
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import java.util.Locale
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.LocalSyncUtils
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.HideExplicitKey
import moe.rukamori.archivetune.db.entities.ArtistEntity
import moe.rukamori.archivetune.extensions.togglePlayPause
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.AlbumReleaseType
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.BrowseEndpoint
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig.Companion.MUSIC_VIDEO_TYPE_OMV
import moe.rukamori.archivetune.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig.Companion.MUSIC_VIDEO_TYPE_UGC
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.innertube.pages.ArtistSection
import moe.rukamori.archivetune.innertube.pages.ArtistSectionLayout
import moe.rukamori.archivetune.playback.queues.ListQueue
import moe.rukamori.archivetune.playback.queues.YouTubeQueue
import moe.rukamori.archivetune.ui.component.LocalMenuState
import moe.rukamori.archivetune.ui.component.MediaDetailStatePanel
import moe.rukamori.archivetune.ui.component.NewAction
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.ui.utils.formatCompactCount
import moe.rukamori.archivetune.ui.utils.navigateToAlbum
import moe.rukamori.archivetune.utils.rememberPreference
import moe.rukamori.archivetune.viewmodels.ArtistAction
import moe.rukamori.archivetune.viewmodels.ArtistBlockState
import moe.rukamori.archivetune.viewmodels.ArtistEvent
import moe.rukamori.archivetune.viewmodels.ArtistViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArtistScreen(
    navController: NavController,
    @Suppress("UNUSED_PARAMETER") scrollBehavior: TopAppBarScrollBehavior,
    viewModel: ArtistViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val libraryActions = LocalSyncUtils.current.libraryActions
    val menuState = LocalMenuState.current
    val playerConnection = LocalPlayerConnection.current ?: return

    val isPlaying by playerConnection.isPlaying.collectAsStateWithLifecycle()
    val mediaMetadata by playerConnection.mediaMetadata.collectAsStateWithLifecycle()
    val loadedArtistPage by viewModel.artistPage.collectAsStateWithLifecycle()
    val libraryArtist by viewModel.libraryArtist.collectAsStateWithLifecycle()
    val loadedLibrarySongs by viewModel.librarySongs.collectAsStateWithLifecycle()
    val loadedLibraryAlbums by viewModel.libraryAlbums.collectAsStateWithLifecycle()
    val blockState by viewModel.blockState.collectAsStateWithLifecycle()
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val appleArt by viewModel.appleArt.collectAsStateWithLifecycle()
    val artistLogo by viewModel.artistLogo.collectAsStateWithLifecycle()
    val hasCustomLogo by viewModel.hasCustomLogo.collectAsStateWithLifecycle()
    val upcomingRelease by viewModel.upcomingRelease.collectAsStateWithLifecycle()
    val popularTrackDurations by viewModel.popularTrackDurations.collectAsStateWithLifecycle()
    val reminderController = rememberUpcomingReleaseReminderController()
    val showLocal by viewModel.showLocal.collectAsStateWithLifecycle()
    val hideExplicit by rememberPreference(key = HideExplicitKey, defaultValue = false)

    val isArtistBlocked = (blockState as? ArtistBlockState.Success)?.isBlocked == true
    val artistPage =
        remember(loadedArtistPage, isArtistBlocked) {
            val page = loadedArtistPage
            if (isArtistBlocked && page != null) {
                page.copy(
                    artist =
                        page.artist.copy(
                            playEndpoint = null,
                            shuffleEndpoint = null,
                            radioEndpoint = null,
                        ),
                    sections = emptyList(),
                )
            } else {
                page
            }
        }
    val librarySongs =
        remember(loadedLibrarySongs, isArtistBlocked, hideExplicit) {
            val base = loadedLibrarySongs.takeUnless { isArtistBlocked }.orEmpty()
            if (hideExplicit) base.filter { !it.song.explicit } else base
        }
    val libraryAlbums =
        remember(loadedLibraryAlbums, isArtistBlocked, hideExplicit) {
            val base = loadedLibraryAlbums.takeUnless { isArtistBlocked }.orEmpty()
            if (hideExplicit) base.filter { !it.album.explicit } else base
        }

    val lazyListState = rememberLazyListState()
    val snackbarHostState = remember { SnackbarHostState() }
    val itemActions = rememberVibraItemActions(navController)
    val openingPreview = LocalPageFlight.current?.openingMediaPreview()
    // Vibra: image picker for custom local artist logo / signature
    val pickCustomLogoLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let(viewModel::importCustomLogo)
        }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is ArtistEvent.Share -> {
                    val shareIntent =
                        Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, event.link)
                        }
                    context.startActivity(Intent.createChooser(shareIntent, null))
                }

                is ArtistEvent.CopyLink -> {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.copy_link), event.link))
                    Toast.makeText(context, R.string.link_copied, Toast.LENGTH_SHORT).show()
                }

                is ArtistEvent.ShowMessage -> {
                    snackbarHostState.showSnackbar(context.getString(event.messageRes))
                }
            }
        }
    }

    val rawIsLoading = artistPage == null && !showLocal
    val isLoading = app.vibra.ui.state.rememberSkeletonVisible(rawIsLoading)
    val resolvedName =
        artistPage?.artist?.title
            ?: libraryArtist?.artist?.name
            ?: openingPreview?.title
            ?: ""
    val rawFallbackThumbnail =
        artistPage?.artist?.thumbnail
            ?: libraryArtist?.artist?.thumbnailUrl
            ?: openingPreview?.thumbnailUrl
    val fallbackThumbnail =
        app.vibra.ui.components.rememberEnrichedArtworkUrl(
            entityKey = app.vibra.metadata.MetadataNormalization.artistEntityKey(viewModel.artistId),
            fallbackUrl = rawFallbackThumbnail,
            lookupAlias = resolvedName.takeIf { it.isNotBlank() }?.let { app.vibra.metadata.MetadataNormalization.artistLookupAlias(it) },
        )
    val isSubscribed = libraryArtist?.artist?.bookmarkedAt != null
    val unknownArtist = stringResource(R.string.unknown_artist)

    val remoteTopSongsSection =
        remember(artistPage?.sections) {
            artistPage?.sections.orEmpty().firstOrNull { section ->
                section.layout == ArtistSectionLayout.LIST && section.items.any { it is SongItem }
            }
        }
    val remotePopularSongs =
        remember(remoteTopSongsSection) {
            remoteTopSongsSection
                ?.items
                ?.filterIsInstance<SongItem>()
                ?.distinctBy { it.id }
                ?.take(PopularTrackLimit)
                .orEmpty()
        }
    val remoteAlbumSections =
        remember(artistPage?.sections) {
            artistPage?.sections.orEmpty().filter { section ->
                section.items.isNotEmpty() && section.items.all { it is AlbumItem }
            }
        }
    val remotePrimaryDiscographySection = remember(remoteAlbumSections) { remoteAlbumSections.firstOrNull() }
    val remoteLatestReleaseItem =
        remember(remoteAlbumSections) {
            remoteAlbumSections
                .asSequence()
                .flatMap { it.items.asSequence() }
                .filterIsInstance<AlbumItem>()
                .maxByOrNull { it.year ?: Int.MIN_VALUE }
        }
    val remainingRemoteSections =
        remember(artistPage?.sections, remoteTopSongsSection, remotePrimaryDiscographySection) {
            artistPage
                ?.sections
                .orEmpty()
                .filter { section ->
                    section.items.isNotEmpty() &&
                        section !== remoteTopSongsSection &&
                        section !== remotePrimaryDiscographySection
                }
        }

    val singleLabel = stringResource(R.string.release_type_single)
    val epLabel = stringResource(R.string.ep)
    val latestReleaseCard: ArtistLatestReleaseCardModel? =
        remember(showLocal, remoteLatestReleaseItem, libraryAlbums, resolvedName, singleLabel, epLabel) {
            if (showLocal) {
                libraryAlbums
                    .maxByOrNull { it.album.year ?: Int.MIN_VALUE }
                    ?.let { album ->
                        ArtistLatestReleaseCardModel(
                            id = album.id,
                            title = album.album.title,
                            artistName = album.artists.joinToString { it.name }.ifBlank { resolvedName },
                            thumbnailUrl = album.album.thumbnailUrl,
                            year = album.album.year,
                        )
                    }
            } else {
                remoteLatestReleaseItem?.let { item ->
                    val typeSuffix =
                        when (item.releaseType) {
                            AlbumReleaseType.SINGLE -> singleLabel
                            AlbumReleaseType.EP -> epLabel
                            AlbumReleaseType.ALBUM -> null
                        }
                    ArtistLatestReleaseCardModel(
                        id = item.id,
                        title = item.title,
                        artistName =
                            item.artists
                                ?.joinToString { it.name }
                                ?.takeIf { it.isNotBlank() }
                                ?: resolvedName,
                        thumbnailUrl = item.thumbnail,
                        year = item.year,
                        subtitleSuffix = typeSuffix,
                    )
                }
            }
        }

    val popularEntries: List<ArtistPopularTrackEntry> =
        remember(showLocal, librarySongs, remotePopularSongs, popularTrackDurations, resolvedName, mediaMetadata?.id, isPlaying, itemActions) {
            if (showLocal) {
                librarySongs.take(PopularTrackLimit).mapIndexed { index, song ->
                    ArtistPopularTrackEntry(
                        id = song.id,
                        title = song.song.title,
                        subtitle = song.artists.joinToString { it.name }.ifBlank { resolvedName },
                        thumbnailUrl = song.song.thumbnailUrl,
                        durationText = VibraMediaDetailFormat.formatTrackDuration(song.song.duration),
                        isExplicit = song.song.explicit,
                        isActive = song.id == mediaMetadata?.id,
                        isPlaying = isPlaying,
                        onClick = {
                            if (song.id == mediaMetadata?.id) {
                                playerConnection.player.togglePlayPause()
                            } else {
                                itemActions.playSongs(librarySongs, index, resolvedName)
                            }
                        },
                        onLongClick = { itemActions.showMenu(song) },
                    )
                }
            } else {
                remotePopularSongs.map { song ->
                    ArtistPopularTrackEntry(
                        id = song.id,
                        title = song.title,
                        subtitle = song.artists.joinToString { it.name }.ifBlank { resolvedName },
                        thumbnailUrl = song.thumbnail,
                        durationText = VibraMediaDetailFormat.formatTrackDuration(song.duration ?: popularTrackDurations[song.id]),
                        isExplicit = song.explicit,
                        isActive = song.id == mediaMetadata?.id,
                        isPlaying = isPlaying,
                        onClick = { itemActions.open(song) },
                        onLongClick = { itemActions.showMenu(song) },
                    )
                }
            }
        }

    val discographyTiles: List<ArtistDiscographyTile> =
        remember(showLocal, remotePrimaryDiscographySection, libraryAlbums, itemActions) {
            if (showLocal) {
                libraryAlbums.map { album ->
                    ArtistDiscographyTile(
                        id = album.id,
                        title = album.album.title,
                        subtitle = album.album.year?.toString(),
                        artworkUrl = album.album.thumbnailUrl,
                        onClick = { navController.navigateToAlbum(album.id) },
                        onLongClick = { itemActions.showMenu(album) },
                    )
                }
            } else {
                remotePrimaryDiscographySection
                    ?.items
                    ?.filterIsInstance<AlbumItem>()
                    ?.distinctBy { it.id }
                    ?.map { album ->
                        ArtistDiscographyTile(
                            id = album.id,
                            title = album.title,
                            subtitle = album.year?.toString(),
                            artworkUrl = album.thumbnail,
                            onClick = { navController.navigateToAlbum(album.id) },
                            onLongClick = { itemActions.showMenu(album) },
                        )
                    }.orEmpty()
            }
        }

    val discographyMoreAction: (() -> Unit)? =
        remember(showLocal, remotePrimaryDiscographySection, libraryAlbums.size, viewModel.artistId, navController) {
            if (showLocal) {
                if (libraryAlbums.size > 3) {
                    { navController.navigate("artist/${viewModel.artistId}/albums") }
                } else {
                    null
                }
            } else {
                remotePrimaryDiscographySection?.moreEndpoint?.let { endpoint ->
                    { navController.navigate(buildArtistItemsRoute(viewModel.artistId, endpoint)) }
                }
            }
        }

    val canPlay =
        if (showLocal) {
            librarySongs.isNotEmpty()
        } else {
            artistPage?.artist?.playEndpoint != null || remotePopularSongs.isNotEmpty()
        }
    val canShuffle =
        if (showLocal) {
            librarySongs.isNotEmpty()
        } else {
            artistPage?.artist?.shuffleEndpoint != null || remotePopularSongs.isNotEmpty()
        }

    val onPlayAction: (() -> Unit)? =
        if (!canPlay) {
            null
        } else {
            {
                if (showLocal) {
                    if (librarySongs.isNotEmpty()) {
                        playerConnection.playQueue(
                            ListQueue(
                                title = resolvedName.ifBlank { unknownArtist },
                                items = librarySongs.lazyMediaItems { metadataOf(it) },
                            ),
                        )
                    }
                } else {
                    val endpoint = artistPage?.artist?.playEndpoint
                    if (endpoint != null) {
                        playerConnection.playQueue(YouTubeQueue(endpoint))
                    } else {
                        remotePopularSongs.firstOrNull()?.let { itemActions.open(it) }
                    }
                }
            }
        }

    val onShuffleAction: (() -> Unit)? =
        if (!canShuffle) {
            null
        } else {
            {
                if (showLocal) {
                    if (librarySongs.isNotEmpty()) {
                        playerConnection.playQueue(
                            ListQueue(
                                title = resolvedName.ifBlank { unknownArtist },
                                items = librarySongs.shuffled().lazyMediaItems { metadataOf(it) },
                            ),
                        )
                    }
                } else {
                    val endpoint = artistPage?.artist?.shuffleEndpoint
                    if (endpoint != null) {
                        playerConnection.playQueue(YouTubeQueue(endpoint))
                    } else {
                        remotePopularSongs.shuffled().firstOrNull()?.let { itemActions.open(it) }
                    }
                }
            }
        }

    val onToggleFollow: () -> Unit = {
        val artist =
            libraryArtist?.artist
                ?: artistPage?.artist?.let { remoteArtist ->
                    ArtistEntity(
                        id = remoteArtist.id,
                        name = remoteArtist.title,
                        channelId = remoteArtist.channelId,
                        thumbnailUrl = remoteArtist.thumbnail,
                    )
                }
        artist?.let(libraryActions::toggleArtist)
    }

    val showArtistOverflowMenu: () -> Unit = {
        val canShare = libraryArtist?.artist?.let { !it.isLocal && it.isYouTubeArtist } ?: (artistPage != null)
        val blockEnabled =
            blockState !is ArtistBlockState.Loading &&
                (artistPage?.artist?.title.orEmpty().isNotBlank() || libraryArtist?.artist?.name.orEmpty().isNotBlank())
        menuState.show {
            ArtistOverflowSheet(
                artistName = resolvedName.ifBlank { unknownArtist },
                avatarUrl = appleArt?.heroUrl ?: fallbackThumbnail,
                canShare = canShare,
                isBlocked = isArtistBlocked,
                blockActionEnabled = blockEnabled,
                hasCustomLogo = hasCustomLogo,
                onRadio =
                    artistPage?.artist?.radioEndpoint?.takeUnless { showLocal }?.let { endpoint ->
                        {
                            menuState.dismiss()
                            playerConnection.playQueue(YouTubeQueue(endpoint))
                        }
                    },
                onImportCustomLogo = {
                    menuState.dismiss()
                    pickCustomLogoLauncher.launch(arrayOf("image/*"))
                },
                onRemoveCustomLogo = {
                    menuState.dismiss()
                    viewModel.removeCustomLogo()
                },
                onAction = { action ->
                    viewModel.onAction(action)
                    menuState.dismiss()
                },
            )
        }
    }

    val labelLocale = LocalConfiguration.current.locales[0]
    val monthlyListenersLabel = stringResource(R.string.monthly_listeners).lowercase(labelLocale)
    val subscribersLabel = stringResource(R.string.subscribers).lowercase(labelLocale)
    val monthlyListenersHeroText =
        remember(artistPage, monthlyListenersLabel) {
            artistPage?.artist?.monthlyListenerCountText?.toArtistCompactCountText()?.let {
                "$it $monthlyListenersLabel"
            }
        }
    val audienceStatsLine =
        remember(artistPage, monthlyListenersLabel, subscribersLabel) {
            buildList {
                artistPage?.artist?.monthlyListenerCountText?.toArtistCompactCountText()?.let {
                    add("$it $monthlyListenersLabel")
                }
                artistPage?.artist?.subscriberCountText?.toArtistCompactCountText()?.let {
                    add("$it $subscribersLabel")
                }
            }.joinToString(" · ")
        }

    val primaryFeedPhase =
        when {
            isLoading -> ArtistPrimaryPhase.Loading
            isArtistBlocked -> ArtistPrimaryPhase.Blocked
            else -> ArtistPrimaryPhase.Ready
        }
    val seeAllSongs: (() -> Unit)? =
        remember(showLocal, librarySongs.size, remoteTopSongsSection, viewModel.artistId, navController) {
            if (showLocal) {
                if (librarySongs.size > PopularTrackLimit) {
                    { navController.navigate("artist/${viewModel.artistId}/songs") }
                } else {
                    null
                }
            } else {
                remoteTopSongsSection?.moreEndpoint?.let { endpoint ->
                    { navController.navigate(buildArtistItemsRoute(viewModel.artistId, endpoint)) }
                }
            }
        }

    val revealSession = rememberVibraRevealSession(viewModel.artistId)

    VibraArtistDetailScaffold(
        artistName = resolvedName,
        monthlyListenersText = monthlyListenersHeroText,
        fallbackThumbnailUrl = fallbackThumbnail,
        appleArt = appleArt,
        artistLogo = artistLogo,
        listState = lazyListState,
        isFollowing = isSubscribed,
        canFollow = !isArtistBlocked && (libraryArtist != null || artistPage != null),
        onBack = { navController.navigateUp() },
        onBackLongClick = { navController.backToMain() },
        onMoreClick = showArtistOverflowMenu,
        onPlay = onPlayAction,
        onShuffle = onShuffleAction,
        onToggleFollow = onToggleFollow,
        isLoading = isLoading,
        isRefreshing = isRefreshing,
        onRefresh = if (!showLocal) viewModel::refresh else null,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) {
        // Stable above-the-fold primary slot: Auto DJ blur cross-dissolve between Skeleton <-> Latest release + Popular
        // Guarantees ZERO 1-frame snap or blank flash when artist data finishes loading!
        item(key = "artist_primary_content") {
            VibraAutoDjBlurCrossfade(
                targetState = primaryFeedPhase,
                modifier = Modifier.fillMaxWidth(),
                maxBlur = 10.dp,
                drift = 10.dp,
                durationMs = 460,
            ) { phase ->
                when (phase) {
                    ArtistPrimaryPhase.Loading -> {
                        VibraArtistFeedSkeleton()
                    }

                    ArtistPrimaryPhase.Blocked -> {
                        MediaDetailStatePanel(
                            title = stringResource(R.string.vibra_artist_blocked_title),
                            description = stringResource(R.string.vibra_artist_blocked_desc),
                            iconRes = R.drawable.ic_solar_forbidden_circle,
                            modifier = Modifier.fillParentMaxHeight(0.55f),
                        )
                    }

                    ArtistPrimaryPhase.Ready -> {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            val visibleUpcoming = upcomingRelease.takeUnless { isArtistBlocked }
                            val hasReleaseSpotlight = latestReleaseCard != null || visibleUpcoming != null
                            // Vibra: unified side-by-side spotlight (Latest release <-> Upcoming) with blur-dissolve header
                            ArtistReleaseSpotlightSection(
                                latestRelease = latestReleaseCard,
                                upcomingRelease = visibleUpcoming,
                                onLatestClick = { release -> navController.navigateToAlbum(release.id) },
                                onLatestLongClick = { release ->
                                    if (showLocal) {
                                        libraryAlbums.firstOrNull { it.id == release.id }?.let { itemActions.showMenu(it) }
                                    } else {
                                        remoteLatestReleaseItem?.let { itemActions.showMenu(it) }
                                    }
                                },
                                onUpcomingClick =
                                    visibleUpcoming?.externalUrl?.let { url ->
                                        {
                                            runCatching {
                                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                            }
                                        }
                                    },
                                isUpcomingReminded = visibleUpcoming?.let { reminderController.isReminded(it.id) } == true,
                                onUpcomingRemindClick = { release -> reminderController.toggle(release) },
                            )

                            if (popularEntries.isNotEmpty()) {
                                ArtistSectionHeader(
                                    title = stringResource(R.string.vibra_artist_popular),
                                    actionLabel = if (seeAllSongs != null) stringResource(R.string.vibra_see_all) else null,
                                    onActionClick = seeAllSongs,
                                    modifier =
                                        Modifier.padding(
                                            top = if (hasReleaseSpotlight) 14.dp else 0.dp,
                                            bottom = 8.dp,
                                        ),
                                )
                                ArtistPopularGlassCard(tracks = popularEntries)
                            }
                        }
                    }
                }
            }
        }

        if (primaryFeedPhase == ArtistPrimaryPhase.Ready) {
            // 3. Discography (1+2+More albums frosted glass bento)
            if (discographyTiles.isNotEmpty()) {
                item(key = "discography_section") {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .vibraRevealOnEnter(
                                    itemKey = "discography_section",
                                    session = revealSession,
                                    delayMs = 40,
                                ).padding(top = 16.dp),
                    ) {
                        ArtistSectionHeader(
                            title = stringResource(R.string.vibra_artist_discography),
                            actionLabel = if (discographyMoreAction != null) stringResource(R.string.vibra_see_all) else null,
                            onActionClick = discographyMoreAction,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                        ArtistDiscographyBento(
                            tiles = discographyTiles,
                        )
                    }
                }
            }

            // 4. Additional remote shelves (Singles & EPs, Videos, Featured on, Fans might also like…)
            if (!showLocal) {
                remainingRemoteSections.forEachIndexed { sectionIndex, section ->
                    val sectionKey = "section_${sectionIndex}_${section.title}"
                    item(key = sectionKey) {
                        val onSeeAll =
                            section.moreEndpoint?.let { endpoint ->
                                { navController.navigate(buildArtistItemsRoute(viewModel.artistId, endpoint)) }
                            }
                        Column(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .vibraRevealOnEnter(
                                        itemKey = sectionKey,
                                        session = revealSession,
                                    ).padding(top = 18.dp),
                        ) {
                            ArtistSectionHeader(
                                title = section.title,
                                actionLabel = if (onSeeAll != null) stringResource(R.string.vibra_see_all) else null,
                                onActionClick = onSeeAll,
                                modifier = Modifier.padding(bottom = 8.dp),
                            )
                            ArtistShelfCarousel(
                                section = section,
                                onItemClick = { itemActions.open(it) },
                                onItemLongClick = { itemActions.showMenu(it) },
                            )
                        }
                    }
                }
            }

            // 5. About card (real 24 dp frosted Noir glass, expandable on tap)
            val description = artistPage?.description?.takeIf(String::isNotBlank)
            if (!showLocal && (description != null || audienceStatsLine.isNotBlank())) {
                item(key = "artist_about_section") {
                    var expanded by rememberSaveable(description) { mutableStateOf(false) }
                    val aboutShape = app.vibra.ui.theme.VibraShapes.Large
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .vibraRevealOnEnter(
                                    itemKey = "artist_about_section",
                                    session = revealSession,
                                ).padding(top = 18.dp),
                    ) {
                        ArtistSectionHeader(
                            title = stringResource(R.string.vibra_artist_about),
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                        Column(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .animateContentSize(Liquid.spatial())
                                    .artistGlassSurface(shape = aboutShape, blurRadius = 24.dp)
                                    .then(
                                        if (description != null) {
                                            Modifier.clickable { expanded = !expanded }
                                        } else {
                                            Modifier
                                        },
                                    ).padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            if (audienceStatsLine.isNotBlank()) {
                                Text(
                                    text = audienceStatsLine,
                                    style =
                                        MaterialTheme.typography.labelLarge.copy(
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        ),
                                    color = VibraNoir.Accent.copy(alpha = 0.88f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (description != null) {
                                Text(
                                    text = description,
                                    style =
                                        MaterialTheme.typography.bodyMedium.copy(
                                            fontSize = 13.sp,
                                            lineHeight = 18.5.sp,
                                        ),
                                    color = VibraNoir.Muted,
                                    maxLines = if (expanded) Int.MAX_VALUE else 4,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            item(key = "artist_bottom_spacer") {
                Spacer(Modifier.height(10.dp))
            }
        }
    }
}

private enum class ArtistPrimaryPhase {
    Loading,
    Blocked,
    Ready,
}

@Composable
private fun ArtistShelfCarousel(
    section: ArtistSection,
    onItemClick: (YTItem) -> Unit,
    onItemLongClick: (YTItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val distinctItems = remember(section.items) { section.items.distinctBy { it.id } }
    val isVideoSection =
        remember(distinctItems) {
            distinctItems.isNotEmpty() &&
                distinctItems.all { item ->
                    item is SongItem && item.isArtistVideoItem()
                }
        }
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        items(items = distinctItems, key = { it.id }) { item ->
            val kind =
                when (item) {
                    is ArtistItem -> MediaCardKind.Artist
                    is AlbumItem -> MediaCardKind.Album
                    is PlaylistItem -> MediaCardKind.Playlist
                    else -> MediaCardKind.Song
                }
            val subtitle =
                when (item) {
                    is AlbumItem -> item.year?.toString()
                    is PlaylistItem -> item.author?.name
                    is SongItem -> item.artists.joinToString { it.name }.takeIf { it.isNotBlank() }
                    else -> null
                }
            val isVideoCard = isVideoSection && item is SongItem
            val showTypeBadge =
                when {
                    isVideoCard -> false
                    item is AlbumItem -> false
                    else -> true
                }
            VibraAlbumCover(
                title = item.title,
                subtitle = subtitle,
                artworkUrl = item.thumbnail,
                kind = kind,
                cornerRadius = VibraDimens.GlassRadius,
                showTypeBadge = showTypeBadge,
                aspectRatio = if (isVideoCard) 16f / 9f else 1f,
                onClick = { onItemClick(item) },
                onLongClick = { onItemLongClick(item) },
                modifier = if (isVideoCard) Modifier.width(228.dp) else Modifier.size(148.dp),
            )
        }
    }
}

private fun SongItem.isArtistVideoItem(): Boolean {
    val musicVideoType =
        endpoint
            ?.watchEndpointMusicSupportedConfigs
            ?.watchEndpointMusicConfig
            ?.musicVideoType
    if (musicVideoType == MUSIC_VIDEO_TYPE_OMV || musicVideoType == MUSIC_VIDEO_TYPE_UGC) {
        return true
    }
    val w = thumbnailWidth
    val h = thumbnailHeight
    return w != null && h != null && w > h
}

@Composable
private fun ArtistOverflowSheet(
    artistName: String,
    avatarUrl: String?,
    canShare: Boolean,
    isBlocked: Boolean,
    blockActionEnabled: Boolean,
    hasCustomLogo: Boolean,
    onImportCustomLogo: () -> Unit,
    onRemoveCustomLogo: () -> Unit,
    onAction: (ArtistAction) -> Unit,
    onRadio: (() -> Unit)? = null,
) {
    val quickActions =
        buildList {
            onRadio?.let { radio ->
                add(
                    NewAction(
                        icon = {
                            Icon(
                                painter = painterResource(VibraIcons.Radio),
                                contentDescription = null,
                                modifier = Modifier.size(22.dp),
                            )
                        },
                        text = stringResource(R.string.start_radio),
                        onClick = radio,
                    ),
                )
            }
            if (canShare) {
                add(
                    NewAction(
                        icon = {
                            Icon(
                                painter = painterResource(VibraIcons.Share),
                                contentDescription = null,
                                modifier = Modifier.size(22.dp),
                            )
                        },
                        text = stringResource(R.string.share),
                        onClick = { onAction(ArtistAction.Share) },
                    ),
                )
            }
        }

    MediaMenuSheet(
        layout = MediaMenuLayout.Expanded,
        header = {
            MediaMenuHeader(
                title = artistName,
                subtitle = stringResource(R.string.vibra_search_kind_artist),
                artworkUrl = avatarUrl,
                layout = MediaMenuLayout.Compact,
                onPlay = null,
                artworkShape = CircleShape,
            )
        },
        actions = quickActions,
    ) {
        Column {
            MediaMenuRow(
                headlineContent = {
                    Text(
                        text =
                            stringResource(
                                if (hasCustomLogo) {
                                    R.string.vibra_artist_change_logo
                                } else {
                                    R.string.vibra_artist_import_logo
                                },
                            ),
                    )
                },
                leadingContent = {
                    Icon(
                        painter = painterResource(VibraIcons.Gallery),
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                    )
                },
                modifier = Modifier.clickable(onClick = onImportCustomLogo),
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
            if (hasCustomLogo) {
                MediaMenuRow(
                    headlineContent = {
                        Text(text = stringResource(R.string.vibra_artist_remove_logo))
                    },
                    leadingContent = {
                        Icon(
                            painter = painterResource(VibraIcons.Trash),
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                        )
                    },
                    modifier = Modifier.clickable(onClick = onRemoveCustomLogo),
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
            }
            if (canShare) {
                MediaMenuRow(
                    headlineContent = { Text(text = stringResource(R.string.copy_link)) },
                    leadingContent = {
                        Icon(
                            painter = painterResource(R.drawable.ic_solar_copy),
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                        )
                    },
                    modifier = Modifier.clickable { onAction(ArtistAction.CopyLink) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
            }
            MediaMenuRow(
                headlineContent = {
                    Text(
                        text = stringResource(if (isBlocked) R.string.unblock_artist else R.string.block_artist),
                    )
                },
                leadingContent = {
                    Icon(
                        painter = painterResource(R.drawable.ic_solar_forbidden_circle),
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                    )
                },
                modifier =
                    Modifier.clickable(enabled = blockActionEnabled) {
                        onAction(ArtistAction.ToggleBlock)
                    },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
        }
    }
}

private const val PopularTrackLimit = 4
private val CompactArtistCountPattern = Regex("""\d+(?:[.,]\d+)?\s*[KMB]""", RegexOption.IGNORE_CASE)
private val ArtistCountPattern = Regex("""\d+(?:[.,]\d+)*""")

private fun String.toArtistCompactCountText(): String? {
    val compactText = CompactArtistCountPattern.find(this)?.value
    if (compactText != null) {
        return compactText
            .filterNot { it.isWhitespace() }
            .replace(',', '.')
            .uppercase(Locale.US)
    }

    val count =
        ArtistCountPattern
            .find(this)
            ?.value
            ?.filter { it.isDigit() }
            ?.toLongOrNull()
            ?: return null

    return formatCompactCount(count)
}

private fun buildArtistItemsRoute(
    artistId: String,
    endpoint: BrowseEndpoint,
): String {
    val encodedArtistId = Uri.encode(artistId)
    val encodedBrowseId = Uri.encode(endpoint.browseId)
    val encodedParams =
        endpoint.params
            ?.takeIf { it.isNotBlank() }
            ?.let { Uri.encode(it) }

    return buildString {
        append("artist/")
        append(encodedArtistId)
        append("/items?browseId=")
        append(encodedBrowseId)
        if (encodedParams != null) {
            append("&params=")
            append(encodedParams)
        }
    }
}
