/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import app.vibra.ui.motion.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import app.vibra.ui.components.VibraCard
import moe.rukamori.archivetune.constants.AppBarHeight
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import app.vibra.domain.settings.rememberVibraSetting
import app.vibra.library.pinnedFirst
import androidx.compose.ui.Modifier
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
import app.vibra.ui.blocks.blockColumnsFor
import app.vibra.ui.blocks.blockGrid
import app.vibra.ui.components.WithVibraTopBar
import app.vibra.ui.home.coverUrl
import app.vibra.ui.home.toShelfEntry
import app.vibra.ui.navigation.VibraItemActions
import app.vibra.ui.navigation.rememberVibraItemActions
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraShapes
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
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
                EmptyBlock(text = text, icon = R.drawable.library_music, shape = VibraShapes.Cookie9, modifier = modifier)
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
    val data = rememberLibraryData()
    val accountName by homeViewModel.accountName.collectAsStateWithLifecycle()
    val bottomPadding = LocalPlayerAwareWindowInsets.current.asPaddingValues().calculateBottomPadding()
    val topPadding = WindowInsets.systemBars.asPaddingValues().calculateTopPadding()
    val listState = rememberLazyListState()
    val radii = app.vibra.ui.theme.LocalVibraRadii.current
    var selectedTab by remember { mutableStateOf<LibraryFilter?>(null) }
    var showCreatePlaylist by remember { mutableStateOf(false) }

    if (showCreatePlaylist) {
        moe.rukamori.archivetune.ui.component.CreatePlaylistDialog(
            onDismiss = { showCreatePlaylist = false },
        )
    }

    val totalItems = data.playlists.size + data.albums.size + data.artists.size + data.likedCount
    val headerUrls =
        remember(data.playlists, data.likedSongs, data.albums) {
            (data.playlists.flatMap { it.thumbnails } +
                data.likedSongs.mapNotNull { it.song.thumbnailUrl } +
                data.albums.mapNotNull { it.album.thumbnailUrl })
                .distinct()
                .take(2)
        }

    val playLibrary: (Boolean) -> Unit = { shuffle ->
        val pool = (data.likedSongs + data.onRepeat).distinctBy { it.id }
        if (pool.isNotEmpty()) {
            val ordered = if (shuffle) pool.shuffled() else pool
            actions.playSongs(ordered, 0, null)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Pre-blurred 2-cover header (computed once, 0 live GPU blur during scroll)
        app.vibra.ui.components.VibraBlurredHeader(
            imageUrls = headerUrls,
            height = 300.dp,
            modifier =
                Modifier.graphicsLayer {
                    val first = listState.layoutInfo.visibleItemsInfo.firstOrNull()
                    val offset = if (first != null && first.index == 0) first.offset.toFloat() else -1000f
                    translationY = offset.coerceAtMost(0f)
                    alpha = (1f + offset / 260f).coerceIn(0f, 1f)
                },
        )

        if (!data.isLoaded && data.isEmpty) {
            app.vibra.ui.components.VibraLibrarySkeleton(modifier = Modifier.padding(top = topPadding))
        } else {
            LazyColumn(
                state = listState,
                contentPadding =
                    PaddingValues(
                        start = VibraDimens.Gutter,
                        end = VibraDimens.Gutter,
                        top = topPadding + AppBarHeight + 12.dp,
                        bottom = bottomPadding + 68.dp,
                    ),
                modifier = Modifier.fillMaxSize(),
            ) {
                item(key = "lib_header") {
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = stringResource(R.string.vibra_your_library),
                                style = MaterialTheme.typography.displaySmall,
                                color = app.vibra.ui.theme.VibraNoir.Accent,
                            )
                            val displayName = accountName.ifBlank { stringResource(R.string.vibra_guest) }
                            Text(
                                text = stringResource(R.string.vibra_library_items_count, displayName, totalItems),
                                style = MaterialTheme.typography.bodySmall,
                                color = app.vibra.ui.theme.VibraNoir.Secondary,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            app.vibra.ui.components.VibraGlassPillButton(
                                text = stringResource(R.string.play),
                                icon = app.vibra.ui.theme.VibraIcons.Play,
                                onClick = { playLibrary(false) },
                            )
                            app.vibra.ui.components.VibraGlassIconButton(
                                icon = app.vibra.ui.theme.VibraIcons.Shuffle,
                                contentDescription = stringResource(R.string.shuffle),
                                onClick = { playLibrary(true) },
                            )
                            Spacer(Modifier.weight(1f))
                            app.vibra.ui.components.VibraGlassPillButton(
                                text = stringResource(R.string.vibra_menu_create),
                                icon = app.vibra.ui.theme.VibraIcons.AddCircle,
                                onClick = { showCreatePlaylist = true },
                            )
                        }
                    }
                }

                if (data.isEmpty) {
                    item(key = "lib_empty") {
                        androidx.compose.foundation.layout.Spacer(Modifier.size(20.dp))
                        app.vibra.ui.components.VibraMessageCard(
                            title = stringResource(R.string.vibra_your_library),
                            body = stringResource(R.string.vibra_library_empty),
                            action = {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    app.vibra.ui.components.VibraGlassPillButton(
                                        text = stringResource(R.string.vibra_open_profile),
                                        icon = null,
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
                        item(key = "lib_collections_hdr") {
                            Spacer(Modifier.size(24.dp))
                            app.vibra.ui.components.VibraSectionHeader(
                                title = stringResource(R.string.vibra_collections),
                                modifier = Modifier.padding(bottom = 12.dp),
                            )
                        }
                        item(key = "lib_collections_bento") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                // Tall left: Liked songs
                                Box(
                                    modifier =
                                        Modifier
                                            .weight(1f)
                                            .height(134.dp)
                                            .vibraGlassCard(radii.glassCardShape)
                                            .clickable { navController.navigate("auto_playlist/liked") }
                                            .padding(14.dp),
                                ) {
                                    app.vibra.ui.components.VibraArtwork(
                                        url = data.likedSongs.firstOrNull()?.song?.thumbnailUrl,
                                        shape = radii.glassTileShape,
                                        sizePx = app.vibra.ui.components.SmallArtworkPx,
                                        fallbackIcon = app.vibra.ui.theme.VibraIcons.HeartFilled,
                                        modifier = Modifier.size(48.dp).align(Alignment.TopStart),
                                    )
                                    Column(modifier = Modifier.align(Alignment.BottomStart)) {
                                        Text(
                                            text = stringResource(R.string.liked_songs),
                                            style = MaterialTheme.typography.titleMedium,
                                            color = app.vibra.ui.theme.VibraNoir.Accent,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "${data.likedCount}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = app.vibra.ui.theme.VibraNoir.Secondary,
                                        )
                                    }
                                }
                                // Stacked right: Offline + History
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    LibraryCollectionTile(
                                        icon = app.vibra.ui.theme.VibraIcons.Download,
                                        title = stringResource(R.string.vibra_downloaded),
                                        onClick = { navController.navigate("auto_playlist/downloaded") },
                                        modifier = Modifier.fillMaxWidth().height(62.dp),
                                    )
                                    LibraryCollectionTile(
                                        icon = app.vibra.ui.theme.VibraIcons.History,
                                        title = stringResource(R.string.history),
                                        onClick = { navController.navigate("history") },
                                        modifier = Modifier.fillMaxWidth().height(62.dp),
                                    )
                                }
                            }
                        }
                    }

                    if ((selectedTab == null || selectedTab == LibraryFilter.PLAYLISTS) && data.playlists.isNotEmpty()) {
                        item(key = "lib_pl_hdr") {
                            Spacer(Modifier.size(22.dp))
                            app.vibra.ui.components.VibraSectionHeader(
                                title = stringResource(R.string.playlists),
                                modifier = Modifier.padding(bottom = 10.dp),
                            )
                        }
                        vibraGlassItems(
                            items = data.playlists,
                            key = { _, p -> "lib_pl_${p.id}" },
                        ) { _, playlist, pos ->
                            app.vibra.ui.components.VibraRow(
                                title = playlist.playlist.name,
                                background = app.vibra.ui.components.RowBackground.None,
                                thumbnail = {
                                    app.vibra.ui.components.VibraArtwork(
                                        url = playlist.thumbnails.firstOrNull(),
                                        shape = radii.glassThumbShape,
                                        sizePx = app.vibra.ui.components.SmallArtworkPx,
                                        fallbackIcon = R.drawable.queue_music,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                },
                                subtitle = {
                                    app.vibra.ui.components.RowSubtitleText(
                                        androidx.compose.ui.res.pluralStringResource(R.plurals.n_song, playlist.songCount, playlist.songCount),
                                    )
                                },
                                interactionModifier =
                                    Modifier.combinedClickable(
                                        onClick = { navController.navigate("local_playlist/${playlist.id}") },
                                        onLongClick = { actions.showMenu(playlist) },
                                    ),
                                modifier = Modifier.fillMaxWidth().vibraGroupedGlassItem(pos),
                            )
                        }
                    }

                    if ((selectedTab == null || selectedTab == LibraryFilter.ALBUMS) && data.albums.isNotEmpty()) {
                        item(key = "lib_al_hdr") {
                            Spacer(Modifier.size(22.dp))
                            app.vibra.ui.components.VibraSectionHeader(
                                title = stringResource(R.string.albums),
                                modifier = Modifier.padding(bottom = 10.dp),
                            )
                        }
                        vibraGlassItems(
                            items = data.albums,
                            key = { _, a -> "lib_al_${a.id}" },
                        ) { _, album, pos ->
                            app.vibra.ui.components.VibraRow(
                                title = album.album.title,
                                background = app.vibra.ui.components.RowBackground.None,
                                thumbnail = {
                                    app.vibra.ui.components.VibraArtwork(
                                        url = album.album.thumbnailUrl,
                                        shape = radii.glassThumbShape,
                                        sizePx = app.vibra.ui.components.SmallArtworkPx,
                                        fallbackIcon = R.drawable.album,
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
                                        onClick = { navController.navigate("album/${album.id}") },
                                        onLongClick = { actions.showMenu(album) },
                                    ),
                                modifier = Modifier.fillMaxWidth().vibraGroupedGlassItem(pos),
                            )
                        }
                    }

                    if ((selectedTab == null || selectedTab == LibraryFilter.ARTISTS) && data.artists.isNotEmpty()) {
                        item(key = "lib_ar_hdr") {
                            Spacer(Modifier.size(22.dp))
                            app.vibra.ui.components.VibraSectionHeader(
                                title = stringResource(R.string.artists),
                                modifier = Modifier.padding(bottom = 10.dp),
                            )
                        }
                        vibraGlassItems(
                            items = data.artists,
                            key = { _, a -> "lib_ar_${a.id}" },
                        ) { _, artist, pos ->
                            app.vibra.ui.components.VibraRow(
                                title = artist.artist.name,
                                background = app.vibra.ui.components.RowBackground.None,
                                thumbnail = {
                                    app.vibra.ui.components.VibraArtwork(
                                        url = artist.artist.thumbnailUrl,
                                        shape = androidx.compose.foundation.shape.CircleShape,
                                        sizePx = app.vibra.ui.components.SmallArtworkPx,
                                        fallbackIcon = R.drawable.person,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                },
                                interactionModifier =
                                    Modifier.combinedClickable(
                                        onClick = { navController.navigate("artist/${artist.id}") },
                                        onLongClick = { actions.showMenu(artist) },
                                    ),
                                modifier = Modifier.fillMaxWidth().vibraGroupedGlassItem(pos),
                            )
                        }
                    }

                    if (selectedTab == null) {
                        item(key = "lib_local_files") {
                            Spacer(Modifier.size(22.dp))
                            app.vibra.ui.components.VibraSectionHeader(
                                title = stringResource(R.string.vibra_local_files),
                                modifier = Modifier.padding(bottom = 10.dp),
                            )
                            LibraryCollectionTile(
                                icon = app.vibra.ui.theme.VibraIcons.Folder,
                                title = stringResource(R.string.vibra_device_music),
                                onClick = { navController.navigate("local_songs") },
                                modifier = Modifier.fillMaxWidth().height(60.dp),
                            )
                        }
                    }
                }
            }
        }

        // Floating < Back topbar (NO ⋯ on Library, per spec / library)
        val density = androidx.compose.ui.platform.LocalDensity.current
        val triggerPx = with(density) { 100.dp.toPx() }
        app.vibra.ui.components.VibraFloatingTopBar(
            onBack = if (navController.previousBackStackEntry != null) ({ navController.navigateUp() }) else null,
            title = stringResource(R.string.vibra_your_library),
            scrollProgress = {
                val first = listState.layoutInfo.visibleItemsInfo.firstOrNull()
                if (first == null) 0f
                else if (first.index > 0) 1f
                else (-first.offset / triggerPx).coerceIn(0f, 1f)
            },
            modifier = Modifier.align(Alignment.TopCenter),
        )

        // Pinned filter chips row directly above dock (thumb zone!)
        androidx.compose.foundation.lazy.LazyRow(
            contentPadding = PaddingValues(horizontal = VibraDimens.Gutter),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = bottomPadding + 10.dp),
        ) {
            item(key = "lib_f_all") {
                app.vibra.ui.components.VibraChip(
                    label = stringResource(R.string.vibra_filter_all),
                    selected = selectedTab == null,
                    onClick = { selectedTab = null },
                    useRealBlur = true,
                )
            }
            val tabs =
                listOf(
                    LibraryFilter.PLAYLISTS to R.string.playlists,
                    LibraryFilter.ALBUMS to R.string.albums,
                    LibraryFilter.ARTISTS to R.string.artists,
                )
            items(tabs.size, key = { tabs[it].first.name }) { idx ->
                val (filter, labelRes) = tabs[idx]
                app.vibra.ui.components.VibraChip(
                    label = stringResource(labelRes),
                    selected = selectedTab == filter,
                    onClick = { selectedTab = filter },
                    useRealBlur = true,
                )
            }
        }
    }
}

@Composable
private fun LibraryCollectionTile(
    icon: Int,
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val radii = app.vibra.ui.theme.LocalVibraRadii.current
    Row(
        modifier =
            modifier
                .vibraGlassCard(radii.glassCardShape)
                .clickable(role = Role.Button, onClick = onClick)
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

/** Small tiles for lists without a block of their own. */
@Composable
fun libraryShortcutBlocks(
    navController: NavController,
    openList: (LibraryFilter) -> Unit,
): List<VibraBlock> {
    val items =
        listOf(
            Triple(R.drawable.music_note, R.string.songs) { openList(LibraryFilter.SONGS) },
            Triple(R.drawable.offline, R.string.vibra_downloaded) { navController.navigate("auto_playlist/downloaded") },
            Triple(R.drawable.history, R.string.history) { navController.navigate("history") },
            Triple(R.drawable.storage, R.string.vibra_device_music) { navController.navigate("local_songs") },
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
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 10.dp),
        )
    }
}

/** Route of the engine's tabbed library list (songs/albums/artists/playlists). */
const val LibraryListRoute = "library_all"
