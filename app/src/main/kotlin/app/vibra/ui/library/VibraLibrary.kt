/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.library

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import app.vibra.spotify.LibraryPlaylistEntry
import app.vibra.spotify.SpotifySyncState
import app.vibra.spotify.buildLibraryPlaylistEntries
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import app.vibra.ui.components.VibraCard
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import app.vibra.domain.settings.rememberVibraSetting
import app.vibra.library.pinnedFirst
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.ui.blocks.BlockSize
import app.vibra.ui.blocks.EmptyBlock
import app.vibra.ui.blocks.MosaicBlock
import app.vibra.ui.blocks.PlaylistBlock
import app.vibra.ui.blocks.PlaylistsBlock
import app.vibra.ui.blocks.SongEntry
import app.vibra.ui.blocks.SongsBlock
import app.vibra.ui.blocks.VibraBlock
import app.vibra.ui.components.EdgePosition
import app.vibra.ui.components.LocalVibraHazeState
import app.vibra.ui.components.LocalVibraSharedBlur
import app.vibra.ui.components.rememberVibraSharedBlurLayer
import app.vibra.ui.components.vibraSharedBlurSource
import app.vibra.ui.components.LocalVirtualizedGlassBackingActive
import app.vibra.ui.components.MediaCardKind
import app.vibra.ui.components.ProvideVibraBlurStack
import app.vibra.ui.components.VibraAlbumCover
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.VibraBlurredHeader
import app.vibra.ui.components.VibraEdgeFade
import app.vibra.ui.components.VibraGlassIconButton
import app.vibra.ui.components.VibraGlassPillButton
import app.vibra.ui.components.VibraGlassRole
import app.vibra.ui.components.VibraGridLinkCard
import app.vibra.ui.components.VibraLikedSongsCoverUri
import app.vibra.ui.components.VibraMarquee
import app.vibra.ui.components.VibraVirtualizedGlassGroupBackdrop
import app.vibra.ui.components.rememberQuantizedEdgeBlur
import app.vibra.ui.detail.VibraAutoDjBlurCrossfade
import app.vibra.ui.detail.VibraRevealTokens
import app.vibra.ui.detail.vibraBlurRevealOnChange
import app.vibra.ui.components.rememberVibraCollapsibleHeaderState
import app.vibra.ui.components.vibraCollapsibleHeaderPointerWatcher
import app.vibra.ui.components.vibraCollapsibleHeaderSpacer
import app.vibra.ui.home.coverUrl
import app.vibra.ui.home.toShelfEntry
import app.vibra.ui.navigation.VibraItemActions
import app.vibra.ui.navigation.rememberVibraItemActions
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme
import app.vibra.ui.theme.VibraShapes
import dev.chrisbanes.haze.hazeSource
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import app.vibra.ui.components.vibraGlassCard
import app.vibra.ui.components.vibraGlassItems
import app.vibra.ui.components.vibraGroupedGlassItem
import app.vibra.ui.motion.combinedClickable
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.LibraryFilter
import moe.rukamori.archivetune.db.entities.Album
import moe.rukamori.archivetune.db.entities.Artist
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.utils.makeTimeString
import kotlin.math.min

/*
 * ─────────────────────────────────────────────────────────────────────────────────────
 *  LIBRARY AS BLOCKS (Library screen + the library part of the profile)
 * ─────────────────────────────────────────────────────────────────────────────────────
 *  The user's own music, ordered by their habits: every block's relevance grows with how
 *  much of that thing they have *and use* (playlists count, plays this week, likes,
 *  listening time), so a heavy playlist user sees big playlist blocks first while someone
 *  who mostly likes songs sees their likes first. An empty library collapses to a single
 *  guiding block instead of a wall of empty frames.
 *  Every block's title opens the full list (engine library list, on the right tab).
 * ─────────────────────────────────────────────────────────────────────────────────────
 */

/** Snapshot of the library used to build blocks. */
@Immutable
data class LibraryData(
    val playlists: List<Playlist>,
    val likedSongs: List<Song>,
    val likedCount: Int,
    val onRepeat: List<Song>,
    val albums: List<Album>,
    val artists: List<Artist>,
    val isLoaded: Boolean = true,
) {
    val isEmpty: Boolean
        get() = playlists.isEmpty() && likedSongs.isEmpty() && onRepeat.isEmpty() && albums.isEmpty() && artists.isEmpty()
}

/** The page's library (kept by its [VibraLibraryViewModel], see VibraLibraryData.kt). */
@Composable
fun rememberLibraryData(viewModel: VibraLibraryViewModel = hiltViewModel()): LibraryData {
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val liked by viewModel.likedSongs.collectAsStateWithLifecycle()
    val likedCount by viewModel.likedCount.collectAsStateWithLifecycle()
    val onRepeat by viewModel.onRepeat.collectAsStateWithLifecycle()
    val albums by viewModel.albums.collectAsStateWithLifecycle()
    val artists by viewModel.artists.collectAsStateWithLifecycle()
    val isLoaded by viewModel.loaded.collectAsStateWithLifecycle()
    val pinnedRaw by rememberVibraSetting(app.vibra.library.PinnedPlaylistsKey, "")
    val pinned = remember(pinnedRaw) { app.vibra.library.decodePinnedPlaylists(pinnedRaw) }
    return LibraryData(
        // "Asc" queries list oldest/least first; habits read best most-recent/most-used first.
        // Pinned playlists lead, in their pinned order.
        playlists = remember(playlists, pinned) { playlists.asReversed().pinnedFirst(pinned) { it.id } },
        likedSongs = liked,
        likedCount = likedCount,
        onRepeat = onRepeat,
        albums = albums,
        artists = artists,
        isLoaded = isLoaded,
    )
}

/** Full (untruncated) library snapshot used by the integrated Profile screen. */
@Composable
fun rememberFullLibraryData(viewModel: VibraLibraryViewModel = hiltViewModel()): LibraryData {
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val liked by viewModel.allLikedSongs.collectAsStateWithLifecycle()
    val likedCount by viewModel.likedCount.collectAsStateWithLifecycle()
    val onRepeat by viewModel.onRepeat.collectAsStateWithLifecycle()
    val albums by viewModel.allAlbums.collectAsStateWithLifecycle()
    val artists by viewModel.allArtists.collectAsStateWithLifecycle()
    val isLoaded by viewModel.loaded.collectAsStateWithLifecycle()
    val pinnedRaw by rememberVibraSetting(app.vibra.library.PinnedPlaylistsKey, "")
    val pinned = remember(pinnedRaw) { app.vibra.library.decodePinnedPlaylists(pinnedRaw) }
    return LibraryData(
        playlists = remember(playlists, pinned) { playlists.asReversed().pinnedFirst(pinned) { it.id } },
        likedSongs = liked,
        likedCount = maxOf(likedCount, liked.size),
        onRepeat = onRepeat,
        albums = albums,
        artists = artists,
        isLoaded = isLoaded,
    )
}

/** Opens the engine's full library list on [filter]. */
@Composable
fun rememberOpenLibraryList(navController: NavController): (LibraryFilter) -> Unit =
    remember(navController) { { filter -> navController.navigate("$LibraryListRoute?filter=${filter.name}") } }

/**
 * Library blocks, relevance-weighted by habits.
 *
 * @param compact the profile shows a lighter version (sizes capped at medium).
 */
@Composable
fun libraryBlocks(
    data: LibraryData,
    actions: VibraItemActions,
    navController: NavController,
    openList: (LibraryFilter) -> Unit,
    compact: Boolean,
): List<VibraBlock> {
    val blocks = mutableListOf<VibraBlock>()
    val cap = if (compact) BlockSize.Medium else BlockSize.Large

    if (data.isEmpty) {
        if (!data.isLoaded) return blocks
        val text = stringResource(R.string.vibra_library_empty)
        blocks +=
            VibraBlock(key = "library_empty", relevance = 0.6f, minSize = BlockSize.Medium, maxSize = BlockSize.Medium) { _, modifier ->
                EmptyBlock(text = text, icon = VibraIcons.MusicLibrary, shape = VibraShapes.Cookie9, modifier = modifier)
            }
        return blocks
    }

    // ── Playlists ──────────────────────────────────────────────────────────────────
    if (data.playlists.isNotEmpty()) {
        val title = stringResource(R.string.vibra_your_playlists)
        val entries = data.playlists.map { it.toShelfEntry(actions) }
        val top = data.playlists.first()
        val byYou = stringResource(R.string.vibra_by_you)
        blocks +=
            if (data.playlists.size == 1) {
                VibraBlock(key = "playlists", relevance = 0.6f, maxSize = BlockSize.Medium) { size, modifier ->
                    PlaylistBlock(
                        title = top.title,
                        subtitle = byYou,
                        thumbnailUrl = top.coverUrl,
                        size = size,
                        onOpen = { actions.open(top) },
                        onPlay = { actions.play(top) },
                        onMore = { actions.showMenu(top) },
                        modifier = modifier,
                    )
                }
            } else {
                VibraBlock(
                    key = "playlists",
                    relevance = 0.55f + min(data.playlists.size, 8) * 0.04f,
                    maxSize = cap,
                ) { size, modifier ->
                    PlaylistsBlock(
                        title = title,
                        entries = entries,
                        size = size,
                        onSeeAll = { openList(LibraryFilter.PLAYLISTS) },
                        modifier = modifier,
                    )
                }
            }
    }

    // ── On repeat (this week) ──────────────────────────────────────────────────────
    if (data.onRepeat.isNotEmpty()) {
        val title = stringResource(R.string.vibra_on_repeat)
        val songs = data.onRepeat.toSongEntries(actions)
        blocks +=
            VibraBlock(
                key = "on_repeat",
                relevance = 0.5f + min(data.onRepeat.size, 6) * 0.06f,
                minSize = BlockSize.Medium,
                maxSize = cap,
            ) { size, modifier ->
                SongsBlock(songs = songs, size = size, title = title, onTitleClick = { navController.navigate(app.vibra.ui.shell.VibraRoutes.Stats) }, modifier = modifier)
            }
    }

    // ── Liked songs ────────────────────────────────────────────────────────────────
    if (data.likedSongs.isNotEmpty()) {
        val title = stringResource(R.string.vibra_liked_songs_count, data.likedCount)
        val songs = data.likedSongs.toSongEntries(actions)
        blocks +=
            VibraBlock(
                key = "liked",
                relevance = (0.45f + data.likedCount / 120f).coerceAtMost(0.85f),
                maxSize = cap,
            ) { size, modifier ->
                SongsBlock(
                    songs = songs,
                    size = size,
                    title = title,
                    onTitleClick = { navController.navigate("auto_playlist/liked") },
                    modifier = modifier,
                )
            }
    }

    // ── Albums and artists, by listening time ──────────────────────────────────────
    if (data.albums.isNotEmpty()) {
        val title = stringResource(R.string.albums)
        val entries = data.albums.map { it.toShelfEntry(actions) }
        blocks +=
            VibraBlock(key = "albums", relevance = 0.4f + min(data.albums.size, 8) * 0.04f, maxSize = cap) { size, modifier ->
                MosaicBlock(title = title, entries = entries, size = size, onTitleClick = { openList(LibraryFilter.ALBUMS) }, modifier = modifier)
            }
    }
    if (data.artists.isNotEmpty()) {
        val title = stringResource(R.string.artists)
        val entries = data.artists.map { it.toShelfEntry(actions) }
        blocks +=
            VibraBlock(key = "artists", relevance = 0.4f + min(data.artists.size, 8) * 0.035f, maxSize = cap) { size, modifier ->
                MosaicBlock(title = title, entries = entries, size = size, onTitleClick = { openList(LibraryFilter.ARTISTS) }, modifier = modifier)
            }
    }
    return blocks
}

private fun List<Song>.toSongEntries(actions: VibraItemActions): List<SongEntry> =
    mapIndexed { index, song ->
        SongEntry(
            key = song.id,
            title = song.song.title,
            subtitle = song.artists.joinToString { it.name },
            thumbnailUrl = song.song.thumbnailUrl,
            duration = song.song.duration.takeIf { it > 0 }?.let { makeTimeString(it * 1000L) },
            onClick = { actions.playSongs(this, index) },
            onLongClick = { actions.showMenu(song) },
            isExplicit = song.song.explicit,
        )
    }

/**
 * The Library screen: the same blocks as the profile, at full size, plus quick access to
 * the lists that have no block of their own (songs, downloads, history, device files).
 */
@Composable
fun VibraLibraryScreen(
    navController: NavController,
    homeViewModel: moe.rukamori.archivetune.viewmodels.HomeViewModel = hiltViewModel(),
) {
    val actions = rememberVibraItemActions(navController)
    val pageData: VibraLibraryViewModel = hiltViewModel()
    val data = rememberLibraryData(pageData)
    val accountName by homeViewModel.accountName.collectAsStateWithLifecycle()
    val bottomPadding = LocalPlayerAwareWindowInsets.current.asPaddingValues().calculateBottomPadding()
    val topPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val listState = rememberLazyListState()
    val radii = app.vibra.ui.theme.LocalVibraRadii.current
    var selectedTabName by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedTab =
        remember(selectedTabName) {
            selectedTabName?.let { name -> LibraryFilter.entries.firstOrNull { it.name == name } }
        }
    var showCreatePlaylist by remember { mutableStateOf(false) }

    LaunchedEffect(selectedTab) {
        if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
            listState.scrollToItem(0)
        }
    }

    if (showCreatePlaylist) {
        moe.rukamori.archivetune.ui.component.CreatePlaylistDialog(
            onDismiss = { showCreatePlaylist = false },
        )
    }

    val totalItems = data.playlists.size + data.albums.size + data.artists.size + data.likedCount
    val spotifySyncState by pageData.spotifySyncState.collectAsStateWithLifecycle()
    val spotifyFolders by pageData.spotifyFolders.collectAsStateWithLifecycle()
    var expandedFolderUris by rememberSaveable { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(spotifySyncState.lastCompleted) {
        if (spotifySyncState.lastCompleted > 0L) {
            pageData.refreshSpotifyFolders()
        }
    }
    val playlistEntries =
        remember(data.playlists, spotifyFolders, expandedFolderUris) {
            buildLibraryPlaylistEntries(
                playlists = data.playlists,
                folders = spotifyFolders,
                expandedFolderUris = expandedFolderUris,
            )
        }
    val displayName = accountName.ifBlank { stringResource(R.string.vibra_guest) }
    val headerUrls =
        remember(data.playlists, data.likedSongs, data.albums) {
            (data.playlists.flatMap { it.thumbnails } +
                data.likedSongs.mapNotNull { it.song.thumbnailUrl } +
                data.albums.mapNotNull { it.album.thumbnailUrl })
                .distinct()
                .take(2)
        }
    val downloadedBloomUrls =
        remember(data.albums, data.playlists, headerUrls) {
            (data.albums.mapNotNull { it.album.thumbnailUrl } + data.playlists.flatMap { it.thumbnails })
                .distinct()
                .take(2)
                .ifEmpty { headerUrls }
        }
    val historyBloomUrls =
        remember(data.onRepeat, headerUrls) {
            data.onRepeat
                .mapNotNull { it.song.thumbnailUrl }
                .distinct()
                .take(2)
                .ifEmpty { headerUrls }
        }

    val playLibrary: (Boolean) -> Unit = { shuffle ->
        val pool = (data.likedSongs + data.onRepeat).distinctBy { it.id }
        if (pool.isNotEmpty()) {
            val ordered = if (shuffle) pool.shuffled() else pool
            actions.playSongs(ordered, 0, null)
        }
    }

    val scrollFeedHaze = app.vibra.ui.components.rememberScreenHazeSource()
    val backdropBlur = rememberVibraSharedBlurLayer("LibraryBackdrop")
    val screenChromeBlur = rememberVibraSharedBlurLayer("LibraryChrome", minCaptureIntervalMs = 32L)
    val morphDistance = 142.dp
    val isLoading = !data.isLoaded && data.isEmpty
    val headerState =
        rememberVibraCollapsibleHeaderState(
            listState = listState,
            morphDistance = morphDistance,
            enabled = !isLoading,
        )
    val onBackAction: (() -> Unit)? =
        if (navController.previousBackStackEntry != null) ({ navController.navigateUp() }) else null
    val heroAboveFeed by remember(headerState, isLoading) {
        derivedStateOf { !isLoading && headerState.progress < 0.015f }
    }
    val showBehindHero by remember(headerState, isLoading) {
        derivedStateOf { !isLoading && headerState.progress < 0.42f }
    }

    CompositionLocalProvider(LocalVibraHazeState provides scrollFeedHaze) {
        BoxWithConstraints(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(VibraTheme.colors.back)
                    .vibraCollapsibleHeaderPointerWatcher(headerState),
        ) {
            val viewportWidth = maxWidth

            // Layer 0 + 0.5 + 1 recorded ONCE into screenChromeBlur for Layer 2 TopBar & Filter Chips
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .vibraSharedBlurSource(screenChromeBlur),
            ) {
            // Layer 0 (zIndex = 0f): Pre-blurred 2-cover backdrop melting into Noir #171717
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .zIndex(0f)
                        .vibraSharedBlurSource(
                            layer = backdropBlur,
                            frozen = { headerState.progress >= 0.999f },
                        ),
            ) {
                VibraBlurredHeader(
                    imageUrls = headerUrls,
                    height = 340.dp,
                    tintAlpha = 0.42f,
                    blurRadius = 26,
                    modifier =
                        Modifier.graphicsLayer {
                            val p = headerState.progress.coerceIn(0f, 1f)
                            translationY = -p * 56.dp.toPx()
                            alpha = 1f - p * 0.30f
                        },
                )
            }

            // Layer 0.5: Subtitle + Hero Play/Shuffle sampling shared backdropBlur
            if (showBehindHero) {
                CompositionLocalProvider(LocalVibraSharedBlur provides backdropBlur) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .zIndex(if (heroAboveFeed) 1.5f else 0f),
                ) {
                    LibraryBehindHeroContent(
                        viewportWidth = viewportWidth,
                        topPadding = topPadding,
                        subtitle = stringResource(R.string.vibra_library_items_count, displayName, totalItems),
                        headerState = headerState,
                        onPlay = { playLibrary(false) },
                        onShuffle = { playLibrary(true) },
                        modifier = Modifier.align(Alignment.TopCenter),
                    )
                }
                }
            }

            // Layer 1 (zIndex = 1f): Scrolling library feed + O(1) continuous blurred glass backing
            CompositionLocalProvider(LocalVibraSharedBlur provides backdropBlur) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .zIndex(1f),
            ) {
                VibraAutoDjBlurCrossfade(
                    targetState = isLoading,
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopStart,
                    maxBlur = VibraRevealTokens.CrossfadeBlur,
                    drift = VibraRevealTokens.DefaultDrift,
                    durationMs = VibraRevealTokens.CrossfadeDurationMs,
                ) { loading ->
                    if (loading) {
                        app.vibra.ui.components.VibraLibrarySkeleton(modifier = Modifier.padding(top = topPadding + 72.dp))
                    } else {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .vibraBlurRevealOnChange(
                                        triggerKey = selectedTabName,
                                        maxBlur = VibraRevealTokens.SubtleBlur,
                                        drift = VibraRevealTokens.SubtleDrift,
                                        durationMs = VibraRevealTokens.FastRevealDurationMs,
                                    ),
                        ) {
                            VibraVirtualizedGlassGroupBackdrop(
                                listState = listState,
                                horizontalPadding = VibraDimens.Gutter,
                                topContentPadding = topPadding,
                                modifier = Modifier.fillMaxSize(),
                            )
                            CompositionLocalProvider(LocalVirtualizedGlassBackingActive provides true) {
                                LazyColumn(
                        state = listState,
                        contentPadding =
                            PaddingValues(
                                start = VibraDimens.Gutter,
                                end = VibraDimens.Gutter,
                                top = topPadding,
                                bottom = bottomPadding + 60.dp,
                            ),
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .nestedScroll(headerState.nestedScrollConnection),
                    ) {
                        item(key = "lib_header_spacer", contentType = "spacer") {
                            Spacer(
                                Modifier
                                    .fillMaxWidth()
                                    .vibraCollapsibleHeaderSpacer(
                                        state = headerState,
                                        compactHeight = 72.dp,
                                        morphDistance = morphDistance,
                                    ),
                            )
                        }

                        if (spotifySyncState.running) {
                            item(key = "lib_spotify_import_progress", contentType = "spotify_import_card") {
                                Spacer(Modifier.height(6.dp))
                                SpotifyImportProgressCard(
                                    state = spotifySyncState,
                                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                                )
                            }
                        } else if (spotifySyncState.sessionExpired) {
                            item(key = "lib_spotify_session_expired", contentType = "spotify_expired_card") {
                                Spacer(Modifier.height(6.dp))
                                SpotifySessionExpiredCard(
                                    onReconnect = { navController.navigate("settings/library_sources") },
                                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                                )
                            }
                        }

                        if (data.isEmpty) {
                            item(key = "lib_empty", contentType = "empty") {
                                Spacer(Modifier.size(16.dp))
                                app.vibra.ui.components.VibraMessageCard(
                                    title = stringResource(R.string.vibra_your_library),
                                    body = stringResource(R.string.vibra_library_empty),
                                    action = {
                                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            VibraGlassPillButton(
                                                text = stringResource(R.string.vibra_open_profile),
                                                icon = null,
                                                useRealBlur = false,
                                                role = VibraGlassRole.Content,
                                                onClick = { navController.navigate(app.vibra.ui.shell.VibraRoutes.Profile) },
                                            )
                                            app.vibra.ui.components.VibraPrimaryWhiteButton(
                                                text = stringResource(R.string.vibra_menu_create),
                                                onClick = { showCreatePlaylist = true },
                                            )
                                        }
                                    },
                                )
                            }
                        } else {
                            if (selectedTab == null) {
                                item(key = "lib_collections_hdr", contentType = "section_header") {
                                    Spacer(Modifier.height(8.dp))
                                    app.vibra.ui.components.VibraSectionHeader(
                                        title = stringResource(R.string.vibra_collections),
                                        modifier = Modifier.padding(bottom = 12.dp),
                                    )
                                }
                                item(key = "lib_collections_bento", contentType = "collections_bento") {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        // Left 1:1 square: Liked matching square album layout
                                        VibraAlbumCover(
                                            title = stringResource(R.string.liked),
                                            subtitle = pluralStringResource(R.plurals.n_song, data.likedCount, data.likedCount),
                                            artworkUrl = VibraLikedSongsCoverUri,
                                            onClick = { navController.navigate("auto_playlist/liked") },
                                            kind = MediaCardKind.Playlist,
                                            compact = false,
                                            cornerRadius = VibraDimens.GlassRadius,
                                            titleSize = 16.sp,
                                            modifier = Modifier.weight(1f),
                                        )
                                        // Right 1:1 stacked: Downloaded + History
                                        Column(
                                            modifier = Modifier.weight(1f).aspectRatio(1f),
                                            verticalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            VibraGridLinkCard(
                                                label = stringResource(R.string.vibra_downloaded),
                                                onClick = { navController.navigate("auto_playlist/downloaded") },
                                                artworkUrls = downloadedBloomUrls,
                                                icon = VibraIcons.Download,
                                                cornerRadius = VibraDimens.GlassRadius,
                                                modifier = Modifier.fillMaxWidth().weight(1f),
                                            )
                                            VibraGridLinkCard(
                                                label = stringResource(R.string.history),
                                                onClick = { navController.navigate("history") },
                                                artworkUrls = historyBloomUrls,
                                                icon = VibraIcons.History,
                                                cornerRadius = VibraDimens.GlassRadius,
                                                modifier = Modifier.fillMaxWidth().weight(1f),
                                            )
                                        }
                                    }
                                }
                            }

                            if ((selectedTab == null || selectedTab == LibraryFilter.PLAYLISTS) && playlistEntries.isNotEmpty()) {
                                item(key = "lib_pl_hdr", contentType = "section_header") {
                                    Spacer(Modifier.height(if (selectedTab == LibraryFilter.PLAYLISTS) 8.dp else 22.dp))
                                    app.vibra.ui.components.VibraSectionHeader(
                                        title = stringResource(R.string.playlists),
                                        modifier = Modifier.padding(bottom = 10.dp),
                                    )
                                }
                                vibraGlassItems(
                                    items = playlistEntries,
                                    key = { _, entry -> entry.stableKey },
                                    contentType = { _, entry ->
                                        when (entry) {
                                            is LibraryPlaylistEntry.FolderHeader -> "lib_folder_row"
                                            is LibraryPlaylistEntry.FolderChildPlaylist -> "lib_fpl_row"
                                            is LibraryPlaylistEntry.RootPlaylist -> "lib_pl_row"
                                        }
                                    },
                                ) { _, entry, pos ->
                                    when (entry) {
                                        is LibraryPlaylistEntry.FolderHeader -> {
                                            val chevronAngle by animateFloatAsState(
                                                targetValue = if (entry.expanded) 90f else 0f,
                                                animationSpec = VibraMotion.screen(),
                                                label = "folderChevron",
                                            )
                                            app.vibra.ui.components.VibraRow(
                                                title = entry.folder.name,
                                                background = app.vibra.ui.components.RowBackground.None,
                                                thumbnail = {
                                                    Box(
                                                        contentAlignment = Alignment.Center,
                                                        modifier =
                                                            Modifier
                                                                .fillMaxSize()
                                                                .clip(radii.glassThumbShape)
                                                                .background(VibraTheme.colors.badgeFill),
                                                    ) {
                                                        Icon(
                                                            painter = painterResource(VibraIcons.Folder),
                                                            contentDescription = null,
                                                            tint = VibraTheme.colors.accent,
                                                            modifier = Modifier.size(22.dp),
                                                        )
                                                    }
                                                },
                                                subtitle = {
                                                    app.vibra.ui.components.RowSubtitleText(
                                                        pluralStringResource(
                                                            R.plurals.vibra_folder_playlist_count,
                                                            entry.children.size,
                                                            entry.children.size,
                                                        ),
                                                    )
                                                },
                                                trailing = {
                                                    Icon(
                                                        painter = painterResource(VibraIcons.ChevronRight),
                                                        contentDescription = null,
                                                        tint = VibraTheme.colors.muted,
                                                        modifier =
                                                            Modifier
                                                                .size(18.dp)
                                                                .graphicsLayer { rotationZ = chevronAngle },
                                                    )
                                                },
                                                interactionModifier =
                                                    Modifier.clickable(
                                                        expansionShape = groupedGlassShape(pos, radii.glassCard),
                                                    ) {
                                                        val uri = entry.folder.uri
                                                        expandedFolderUris =
                                                            if (uri in expandedFolderUris) {
                                                                expandedFolderUris - uri
                                                            } else {
                                                                expandedFolderUris + uri
                                                            }
                                                    },
                                                modifier = Modifier.fillMaxWidth().vibraGroupedGlassItem(pos),
                                            )
                                        }

                                        is LibraryPlaylistEntry.FolderChildPlaylist -> {
                                            val playlist = entry.playlist
                                            app.vibra.ui.components.VibraRow(
                                                title = playlist.playlist.name,
                                                background = app.vibra.ui.components.RowBackground.None,
                                                thumbnail = {
                                                    app.vibra.ui.components.VibraArtwork(
                                                        url = playlist.thumbnails.firstOrNull(),
                                                        shape = radii.glassThumbShape,
                                                        sizePx = app.vibra.ui.components.SmallArtworkPx,
                                                        fallbackIcon = VibraIcons.Playlist,
                                                        modifier = Modifier.fillMaxSize(),
                                                    )
                                                },
                                                subtitle = {
                                                    app.vibra.ui.components.RowSubtitleText(
                                                        pluralStringResource(R.plurals.n_song, playlist.songCount, playlist.songCount),
                                                    )
                                                },
                                                interactionModifier =
                                                    Modifier.combinedClickable(
                                                        expansionShape = groupedGlassShape(pos, radii.glassCard),
                                                        onClick = { navController.navigate("local_playlist/${playlist.id}") },
                                                        onLongClick = { actions.showMenu(playlist) },
                                                    ),
                                                modifier =
                                                    Modifier
                                                        .fillMaxWidth()
                                                        .vibraGroupedGlassItem(pos)
                                                        .padding(start = 16.dp),
                                            )
                                        }

                                        is LibraryPlaylistEntry.RootPlaylist -> {
                                            val playlist = entry.playlist
                                            app.vibra.ui.components.VibraRow(
                                                title = playlist.playlist.name,
                                                background = app.vibra.ui.components.RowBackground.None,
                                                thumbnail = {
                                                    app.vibra.ui.components.VibraArtwork(
                                                        url = playlist.thumbnails.firstOrNull(),
                                                        shape = radii.glassThumbShape,
                                                        sizePx = app.vibra.ui.components.SmallArtworkPx,
                                                        fallbackIcon = VibraIcons.Playlist,
                                                        modifier = Modifier.fillMaxSize(),
                                                    )
                                                },
                                                subtitle = {
                                                    app.vibra.ui.components.RowSubtitleText(
                                                        pluralStringResource(R.plurals.n_song, playlist.songCount, playlist.songCount),
                                                    )
                                                },
                                                interactionModifier =
                                                    Modifier.combinedClickable(
                                                        expansionShape = groupedGlassShape(pos, radii.glassCard),
                                                        onClick = { navController.navigate("local_playlist/${playlist.id}") },
                                                        onLongClick = { actions.showMenu(playlist) },
                                                    ),
                                                modifier = Modifier.fillMaxWidth().vibraGroupedGlassItem(pos),
                                            )
                                        }
                                    }
                                }
                            }

                            if ((selectedTab == null || selectedTab == LibraryFilter.ALBUMS) && data.albums.isNotEmpty()) {
                                item(key = "lib_al_hdr", contentType = "section_header") {
                                    Spacer(Modifier.height(if (selectedTab == LibraryFilter.ALBUMS) 8.dp else 22.dp))
                                    app.vibra.ui.components.VibraSectionHeader(
                                        title = stringResource(R.string.albums),
                                        modifier = Modifier.padding(bottom = 10.dp),
                                    )
                                }
                                vibraGlassItems(
                                    items = data.albums,
                                    key = { _, a -> "lib_al_${a.id}" },
                                    contentType = { _, _ -> "lib_al_row" },
                                ) { _, album, pos ->
                                    app.vibra.ui.components.VibraRow(
                                        title = album.album.title,
                                        background = app.vibra.ui.components.RowBackground.None,
                                        thumbnail = {
                                            val resolvedAlbumThumb =
                                                app.vibra.ui.components.rememberEnrichedArtworkUrl(
                                                    entityKey = app.vibra.metadata.MetadataNormalization.albumEntityKey(album.id),
                                                    fallbackUrl = album.album.thumbnailUrl,
                                                    lookupAlias =
                                                        app.vibra.metadata.MetadataNormalization.albumLookupAlias(
                                                            album.artists.firstOrNull()?.name.orEmpty(),
                                                            album.album.title,
                                                        ),
                                                )
                                            app.vibra.ui.components.VibraArtwork(
                                                url = resolvedAlbumThumb,
                                                shape = radii.glassThumbShape,
                                                sizePx = app.vibra.ui.components.SmallArtworkPx,
                                                fallbackIcon = VibraIcons.Album,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        },
                                        subtitle = {
                                            app.vibra.ui.components.RowSubtitleText(
                                                album.artists.joinToString { it.name },
                                            )
                                        },
                                        interactionModifier =
                                            Modifier.combinedClickable(
                                                expansionShape = groupedGlassShape(pos, radii.glassCard),
                                                onClick = { navController.navigate("album/${album.id}") },
                                                onLongClick = { actions.showMenu(album) },
                                            ),
                                        modifier = Modifier.fillMaxWidth().vibraGroupedGlassItem(pos),
                                    )
                                }
                            }

                            if ((selectedTab == null || selectedTab == LibraryFilter.ARTISTS) && data.artists.isNotEmpty()) {
                                item(key = "lib_ar_hdr", contentType = "section_header") {
                                    Spacer(Modifier.height(if (selectedTab == LibraryFilter.ARTISTS) 8.dp else 22.dp))
                                    app.vibra.ui.components.VibraSectionHeader(
                                        title = stringResource(R.string.artists),
                                        modifier = Modifier.padding(bottom = 10.dp),
                                    )
                                }
                                vibraGlassItems(
                                    items = data.artists,
                                    key = { _, a -> "lib_ar_${a.id}" },
                                    contentType = { _, _ -> "lib_ar_row" },
                                ) { _, artist, pos ->
                                    app.vibra.ui.components.VibraRow(
                                        title = artist.artist.name,
                                        background = app.vibra.ui.components.RowBackground.None,
                                        thumbnail = {
                                            val resolvedArtistThumb =
                                                app.vibra.ui.components.rememberEnrichedArtworkUrl(
                                                    entityKey = app.vibra.metadata.MetadataNormalization.artistEntityKey(artist.id),
                                                    fallbackUrl = artist.artist.thumbnailUrl,
                                                    lookupAlias = app.vibra.metadata.MetadataNormalization.artistLookupAlias(artist.artist.name),
                                                )
                                            app.vibra.ui.components.VibraArtwork(
                                                url = resolvedArtistThumb,
                                                shape = androidx.compose.foundation.shape.CircleShape,
                                                sizePx = app.vibra.ui.components.SmallArtworkPx,
                                                fallbackIcon = VibraIcons.User,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        },
                                        interactionModifier =
                                            Modifier.combinedClickable(
                                                expansionShape = groupedGlassShape(pos, radii.glassCard),
                                                onClick = { navController.navigate("artist/${artist.id}") },
                                                onLongClick = { actions.showMenu(artist) },
                                            ),
                                        modifier = Modifier.fillMaxWidth().vibraGroupedGlassItem(pos),
                                    )
                                }
                            }

                            if (selectedTab == null) {
                                item(key = "lib_local_files", contentType = "local_files") {
                                    Spacer(Modifier.size(22.dp))
                                    app.vibra.ui.components.VibraSectionHeader(
                                        title = stringResource(R.string.vibra_local_files),
                                        modifier = Modifier.padding(bottom = 10.dp),
                                    )
                                    LibraryCollectionTile(
                                        icon = VibraIcons.Folder,
                                        title = stringResource(R.string.vibra_device_music),
                                        onClick = { navController.navigate("local_songs") },
                                        modifier = Modifier.fillMaxWidth().height(60.dp),
                                    )
                                }
                            }
                        }
                            }
                        }
                        }
                    }
                }
            }
            }
            }

            // Layer 2 (zIndex = 2f): Choreographed Morphing Library Header & floating bottom filter chips
            CompositionLocalProvider(LocalVibraSharedBlur provides screenChromeBlur) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .zIndex(2f),
            ) {
                MorphingLibraryHeader(
                    viewportWidth = viewportWidth,
                    topPadding = topPadding,
                    title = stringResource(R.string.vibra_your_library),
                    showHeroDetails = !isLoading,
                    headerState = headerState,
                    onBack = onBackAction,
                    onExpandToHero = { headerState.expandToHero() },
                    onCreate = { showCreatePlaylist = true },
                    modifier = Modifier.align(Alignment.TopCenter),
                )

                if (!isLoading && !data.isEmpty) {
                    ProvideVibraBlurStack(addedBlur = VibraBlurTokens.EdgeFadeBlur) {
                        Row(
                            modifier =
                                Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .padding(bottom = (bottomPadding - 20.dp).coerceAtLeast(0.dp))
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = VibraDimens.Gutter),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            app.vibra.ui.components.VibraChip(
                                label = stringResource(R.string.vibra_filter_all),
                                selected = selectedTab == null,
                                onClick = { selectedTabName = null },
                                useRealBlur = true,
                            )
                            val tabs =
                                listOf(
                                    LibraryFilter.PLAYLISTS to R.string.playlists,
                                    LibraryFilter.ALBUMS to R.string.albums,
                                    LibraryFilter.ARTISTS to R.string.artists,
                                )
                            tabs.forEach { (filter, labelRes) ->
                                app.vibra.ui.components.VibraChip(
                                    label = stringResource(labelRes),
                                    selected = selectedTab == filter,
                                    onClick = { selectedTabName = filter.name },
                                    useRealBlur = true,
                                )
                            }
                        }
                    }
                }
            }
            }
        }
    }
}

@Composable
private fun LibraryBehindHeroContent(
    viewportWidth: Dp,
    topPadding: Dp,
    subtitle: String,
    headerState: app.vibra.ui.components.VibraCollapsibleHeaderState,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val gutterPx = with(density) { VibraDimens.Gutter.toPx() }
    val statusTopPx = with(density) { topPadding.toPx() }
    val titleStartY = statusTopPx + with(density) { 70.dp.toPx() }
    val subtitleStartY = titleStartY + with(density) { 44.dp.toPx() }
    val subtitleEndY = subtitleStartY - with(density) { 18.dp.toPx() }
    val actionsStartY = statusTopPx + with(density) { 146.dp.toPx() }
    val actionsEndY = actionsStartY - with(density) { 26.dp.toPx() }
    val scrollProgress: () -> Float = { headerState.progress.coerceIn(0f, 1f) }
    val actionsInteractive by remember(headerState) { derivedStateOf { headerState.progress < 0.08f } }
    val behindHeroBlurEnabled by remember(headerState) { derivedStateOf { headerState.progress < 0.40f } }

    Box(modifier = modifier.fillMaxWidth()) {
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = VibraNoir.Secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier =
                Modifier
                    .widthIn(max = (viewportWidth - VibraDimens.Gutter * 2).coerceAtLeast(160.dp))
                    .offset {
                        val t = scrollProgress()
                        IntOffset(gutterPx.roundToInt(), lerpFloat(subtitleStartY, subtitleEndY, t).roundToInt())
                    }.graphicsLayer {
                        val t = scrollProgress()
                        alpha = (1f - t * 2.6f).coerceIn(0f, 1f)
                    },
        )

        Row(
            modifier =
                Modifier
                    .padding(start = VibraDimens.Gutter)
                    .offset {
                        val t = scrollProgress()
                        IntOffset(0, lerpFloat(actionsStartY, actionsEndY, t).roundToInt())
                    }.graphicsLayer {
                        val t = scrollProgress()
                        alpha = (1f - t * 2.6f).coerceIn(0f, 1f)
                    },
            horizontalArrangement = Arrangement.spacedBy(VibraDimens.PlayShuffleGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VibraGlassPillButton(
                text = stringResource(R.string.play),
                icon = VibraIcons.Play,
                height = 53.dp,
                useRealBlur = behindHeroBlurEnabled,
                interactive = actionsInteractive,
                role = VibraGlassRole.Content,
                onClick = onPlay,
            )
            VibraGlassIconButton(
                icon = VibraIcons.Shuffle,
                contentDescription = stringResource(R.string.shuffle),
                size = 53.dp,
                useRealBlur = behindHeroBlurEnabled,
                interactive = actionsInteractive,
                role = VibraGlassRole.Content,
                onClick = onShuffle,
            )
        }
    }
}

@Composable
private fun MorphingLibraryHeader(
    viewportWidth: Dp,
    topPadding: Dp,
    title: String,
    showHeroDetails: Boolean,
    headerState: app.vibra.ui.components.VibraCollapsibleHeaderState,
    onBack: (() -> Unit)?,
    onExpandToHero: () -> Unit,
    onCreate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val gutterPx = with(density) { VibraDimens.Gutter.toPx() }
    val viewportWidthPx = with(density) { viewportWidth.toPx() }
    val statusTopPx = with(density) { topPadding.toPx() }

    val railTopPx = statusTopPx + with(density) { 10.dp.toPx() }
    val railCenterY = railTopPx + with(density) { (VibraDimens.TopBarButtonHeight * 0.5f).toPx() }
    val compactBtnPx = with(density) { VibraDimens.TopBarButtonHeight.toPx() }

    var titleWidthPx by remember { mutableIntStateOf(0) }
    var titleHeightPx by remember { mutableIntStateOf(0) }

    val endTitleScale = 16f / 30f
    val minSlotGapPx = with(density) { 12.dp.toPx() }
    val minCenterX = if (onBack != null) gutterPx + compactBtnPx + minSlotGapPx else gutterPx
    val rightLimitX = viewportWidthPx - gutterPx - compactBtnPx - minSlotGapPx
    val availableCenterW = (rightLimitX - minCenterX).coerceAtLeast(64f)
    val maxUnscaledTitleW =
        minOf(
            (viewportWidth - VibraDimens.Gutter * 2).coerceAtLeast(160.dp),
            with(density) { (availableCenterW / endTitleScale).toDp() }.coerceAtLeast(120.dp),
        )
    val scaledTitleW = (titleWidthPx * endTitleScale).coerceAtMost(availableCenterW)
    val maxCenterX = (rightLimitX - scaledTitleW).coerceAtLeast(minCenterX)
    val titleEndX = ((viewportWidthPx - scaledTitleW) * 0.5f).coerceIn(minCenterX, maxCenterX)

    val titleStartX = gutterPx
    val titleStartY = statusTopPx + with(density) { 70.dp.toPx() }
    val titleEndY = railCenterY - titleHeightPx * 0.5f
    val actionsStartY = statusTopPx + with(density) { 146.dp.toPx() }

    val scrollProgress: () -> Float = { headerState.progress.coerceIn(0f, 1f) }
    val titleClickable by remember(headerState) { derivedStateOf { headerState.progress > 0.5f } }

    Box(modifier = modifier.fillMaxWidth()) {
        val topEdgeBlur = rememberQuantizedEdgeBlur(scrollProgress)
        VibraEdgeFade(
            edge = EdgePosition.Top,
            height = topPadding + VibraBlurTokens.TopEdgeFadeReach,
            visibilityAlpha = scrollProgress,
        )

        // Slot 1 (Left): `< Back` glass pill that compacts into a 48 dp circle on scroll
        if (onBack != null) {
            Box(
                modifier =
                    Modifier.offset {
                        IntOffset(gutterPx.roundToInt(), railTopPx.roundToInt())
                    },
            ) {
                ProvideVibraBlurStack(addedBlur = topEdgeBlur) {
                    app.vibra.ui.components.VibraCollapsibleGlassPillButton(
                        text = stringResource(R.string.vibra_back),
                        icon = VibraIcons.Back,
                        onClick = onBack,
                        collapseProgress = scrollProgress,
                        expandedHeight = VibraDimens.TopBarButtonHeight,
                        compactSize = VibraDimens.TopBarButtonHeight,
                        iconSize = 18.dp,
                        useRealBlur = true,
                    )
                }
            }
        }

        // Slot 2 (Center / Morphing Title): 30 sp Bold hero -> 16 sp optically centered between `<` and `+`
        VibraMarquee(
            text = title,
            style =
                MaterialTheme.typography.displaySmall.copy(
                    fontSize = 30.sp,
                    lineHeight = 34.sp,
                ),
            color = VibraNoir.Accent,
            modifier =
                Modifier
                    .widthIn(max = maxUnscaledTitleW)
                    .onSizeChanged {
                        titleWidthPx = it.width
                        titleHeightPx = it.height
                    }.graphicsLayer {
                        val t = scrollProgress()
                        transformOrigin = TransformOrigin(0f, 0.5f)
                        translationX = lerpFloat(titleStartX, titleEndX, t)
                        translationY = lerpFloat(titleStartY, titleEndY, t)
                        val s = lerpFloat(1f, endTitleScale, t)
                        scaleX = s
                        scaleY = s
                    }.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        enabled = titleClickable,
                        onClick = onExpandToHero,
                    ).semantics { heading() },
        )

        // Slot 3 (Right): `Create` pill glides from hero right up to TopBar right & compacts into 48 dp `+` circle
        if (showHeroDetails) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset {
                            val t = scrollProgress()
                            IntOffset((-gutterPx).roundToInt(), lerpFloat(actionsStartY, railTopPx, t).roundToInt())
                        },
            ) {
                ProvideVibraBlurStack(addedBlur = topEdgeBlur) {
                    app.vibra.ui.components.VibraCollapsibleGlassPillButton(
                        text = stringResource(R.string.vibra_menu_create),
                        icon = VibraIcons.AddCircle,
                        onClick = onCreate,
                        collapseProgress = scrollProgress,
                        expandedHeight = 53.dp,
                        compactSize = VibraDimens.TopBarButtonHeight,
                        iconSize = 20.dp,
                        useRealBlur = true,
                    )
                }
            }
        }
    }
}

private fun lerpFloat(
    start: Float,
    end: Float,
    fraction: Float,
): Float = start + (end - start) * fraction

private fun groupedGlassShape(
    position: app.vibra.ui.components.GroupedItemPosition,
    radius: Dp,
): androidx.compose.ui.graphics.Shape =
    app.vibra.ui.components.vibraGroupedItemShape(position, radius)

@Composable
private fun LibraryCollectionTile(
    icon: Int,
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val radii = app.vibra.ui.theme.LocalVibraRadii.current
    app.vibra.ui.motion.ExpansionSourceHost { expansionMod ->
        Row(
            modifier =
                modifier
                    .then(expansionMod)
                    .vibraGlassCard(radii.glassCardShape)
                    .clickable(role = Role.Button, expansionShape = radii.glassCardShape, onClick = onClick)
                    .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = app.vibra.ui.theme.VibraNoir.Accent,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = app.vibra.ui.theme.VibraNoir.Accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                painter = painterResource(app.vibra.ui.theme.VibraIcons.ChevronRight),
                contentDescription = null,
                tint = app.vibra.ui.theme.VibraNoir.Secondary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** Small tiles for lists without a block of their own. */
@Composable
fun libraryShortcutBlocks(
    navController: NavController,
    openList: (LibraryFilter) -> Unit,
): List<VibraBlock> {
    val items =
        listOf(
            Triple(VibraIcons.MusicNote, R.string.songs) { openList(LibraryFilter.SONGS) },
            Triple(VibraIcons.Offline, R.string.vibra_downloaded) { navController.navigate("auto_playlist/downloaded") },
            Triple(VibraIcons.History, R.string.history) { navController.navigate("history") },
            Triple(VibraIcons.Storage, R.string.vibra_device_music) { navController.navigate("local_songs") },
        )
    return listOf(
        VibraBlock(key = "shortcuts", relevance = 0.6f, minSize = BlockSize.Medium, maxSize = BlockSize.Medium) { _, modifier ->
            LibraryShortcutRow(items = items, modifier = modifier)
        },
    )
}

/** Card of four tonal tiles (icon in a soft shape + label), two per line. */
@Composable
private fun LibraryShortcutRow(
    items: List<Triple<Int, Int, () -> Unit>>,
    modifier: Modifier = Modifier,
) {
    VibraCard(modifier = modifier) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items.chunked(2).forEach { line ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    line.forEach { (icon, label, onClick) ->
                        ShortcutTile(icon = icon, label = stringResource(label), onClick = onClick, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun ShortcutTile(
    icon: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier =
            modifier
                .clip(app.vibra.ui.theme.concentricRoundedCornerShape(32.dp, 10.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable(interactionSource = interaction, indication = ripple(), role = Role.Button, onClick = onClick)
                .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(36.dp).clip(VibraShapes.Cookie9).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(icon), contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(18.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            // Two lines before ellipsis: long localized labels ("Musica del dispositivo") were cut.
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 10.dp),
        )
    }
}

/** Computes a monotonic 0..1 progress fraction across Spotify sync phases. */
internal fun spotifySyncProgressFraction(state: SpotifySyncState): Float {
    val withinPhase =
        if (state.total > 0) (state.processed.toFloat() / state.total.toFloat()).coerceIn(0f, 1f) else 0.5f
    return when (state.phase) {
        "pushing" -> 0.06f
        "playlists" -> 0.08f + withinPhase * 0.27f
        "artists" -> 0.35f + withinPhase * 0.15f
        "albums" -> 0.50f + withinPhase * 0.15f
        "songs" -> 0.65f + withinPhase * 0.33f
        "complete" -> 1f
        else -> 0.04f
    }.coerceIn(0.02f, 0.99f)
}

@Composable
private fun SpotifyImportProgressCard(
    state: SpotifySyncState,
    modifier: Modifier = Modifier,
) {
    val radii = app.vibra.ui.theme.LocalVibraRadii.current
    val targetFraction = remember(state.phase, state.processed, state.total) { spotifySyncProgressFraction(state) }
    val animatedFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = VibraMotion.screen(),
        label = "spotifyImportProgress",
    )
    val percent = (targetFraction * 100f).roundToInt().coerceIn(1, 99)
    val barShape = remember { RoundedCornerShape(2.dp) }

    Column(
        modifier =
            modifier
                .vibraGlassCard(radii.glassCardShape)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.vibra_spotify_import_in_progress),
                style = MaterialTheme.typography.labelLarge,
                color = VibraTheme.colors.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(end = 10.dp),
            )
            Text(
                text = "$percent%",
                style = MaterialTheme.typography.labelMedium,
                color = VibraTheme.colors.muted,
                maxLines = 1,
            )
        }
        // Neutral continuous bar with no vertical thumb indicator; animated strictly on graphicsLayer.
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(barShape)
                    .background(VibraTheme.colors.badgeFill)
                    .clearAndSetSemantics {},
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = animatedFraction.coerceIn(0.02f, 1f)
                            transformOrigin = TransformOrigin(0f, 0.5f)
                        }.clip(barShape)
                        .background(VibraTheme.colors.accent.copy(alpha = 0.78f)),
            )
        }
    }
}

@Composable
private fun SpotifySessionExpiredCard(
    onReconnect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val radii = app.vibra.ui.theme.LocalVibraRadii.current
    Row(
        modifier =
            modifier
                .vibraGlassCard(radii.glassCardShape)
                .clickable(expansionShape = radii.glassCardShape, onClick = onReconnect)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = stringResource(R.string.vibra_spotify_session_expired_banner),
            style = MaterialTheme.typography.labelLarge,
            color = VibraTheme.colors.accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(end = 12.dp),
        )
        Text(
            text = stringResource(R.string.vibra_spotify_reconnect_action),
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = VibraTheme.colors.muted,
            maxLines = 1,
        )
    }
}

/** Route of the engine's tabbed library list (songs/albums/artists/playlists). */
const val LibraryListRoute = "library_all"
