/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.navigation

import moe.rukamori.archivetune.utils.isLocalMediaId

import app.vibra.playback.lazyMediaItems
import app.vibra.playback.metadataOf

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.navigation.NavController
import app.vibra.domain.library.LibraryFacade
import app.vibra.domain.library.currentLibraryFacade
import app.vibra.domain.playback.LocalPlaybackFacade
import app.vibra.domain.playback.PlaybackFacade
import app.vibra.ui.haptics.VibraHaptics
import app.vibra.ui.haptics.rememberVibraHaptics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.db.entities.Album
import moe.rukamori.archivetune.db.entities.Artist
import moe.rukamori.archivetune.db.entities.LocalItem
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.extensions.toMediaItem
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.EpisodeItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.PodcastItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.models.toMediaMetadata
import moe.rukamori.archivetune.playback.queues.ListQueue
import moe.rukamori.archivetune.playback.queues.LocalAlbumRadio
import moe.rukamori.archivetune.playback.queues.YouTubeAlbumRadio
import moe.rukamori.archivetune.playback.queues.YouTubeQueue
import moe.rukamori.archivetune.ui.component.LocalMenuState
import moe.rukamori.archivetune.ui.component.MenuState
import moe.rukamori.archivetune.ui.menu.AlbumMenu
import moe.rukamori.archivetune.ui.menu.ArtistMenu
import moe.rukamori.archivetune.ui.menu.PlaylistMenu
import moe.rukamori.archivetune.ui.menu.SongMenu
import moe.rukamori.archivetune.ui.menu.YouTubeAlbumMenu
import moe.rukamori.archivetune.ui.menu.YouTubeArtistMenu
import moe.rukamori.archivetune.ui.menu.YouTubePlaylistMenu
import moe.rukamori.archivetune.ui.menu.YouTubeSongMenu
import moe.rukamori.archivetune.ui.utils.navigateToAlbum
import moe.rukamori.archivetune.ui.utils.navigateToArtist

/**
 * One place that knows how to *open*, *play* and *show the menu for* any item the engine
 * can return — local library entities ([LocalItem]) and YouTube Music results
 * ([YTItem]). Every Vibra surface (home cards, profile, search) calls these, so a song
 * tapped anywhere behaves identically and there is no per-screen copy of this logic.
 *
 * Semantics (matching the engine's existing screens):
 *  - Song ......... open = play it with an endless radio after it (or pause/resume if it
 *                   is already the current track); local files play as-is.
 *  - Album ........ open = album screen; play = whole album.
 *  - Artist ....... open = artist screen; play = artist radio.
 *  - Playlist ..... open = playlist screen; play = whole playlist.
 */
@Stable
class VibraItemActions internal constructor(
    private val navController: NavController,
    private val connection: PlaybackFacade?,
    private val library: LibraryFacade,
    private val menuState: MenuState,
    private val scope: CoroutineScope,
    private val haptics: VibraHaptics,
) {
    // ── YouTube Music items ─────────────────────────────────────────────────────────

    fun open(item: YTItem) {
        when (item) {
            is SongItem -> playSong(item)
            is AlbumItem -> navController.navigateToAlbum(item.id)
            is ArtistItem -> navController.navigateToArtist(item.id)
            is PlaylistItem -> navController.navigate("online_playlist/${Uri.encode(item.id)}")
            is PodcastItem -> navController.navigate("podcast/${Uri.encode(item.browseId)}")
            is EpisodeItem -> play(item)
        }
    }

    fun play(item: YTItem) {
        val player = connection ?: return
        haptics.press()
        when (item) {
            is SongItem -> playSong(item)
            is AlbumItem -> player.playQueue(YouTubeAlbumRadio(item.playlistId))
            is ArtistItem -> item.radioEndpoint?.let { player.playQueue(YouTubeQueue(it)) }
            is PlaylistItem -> item.playEndpoint?.let { player.playQueue(YouTubeQueue.playlist(it)) }
            is EpisodeItem ->
                player.playQueue(
                    ListQueue(title = item.podcast?.name ?: item.title, items = listOf(item.toMediaItem())),
                )

            is PodcastItem -> open(item)
        }
    }

    /** Starts a radio queue seeded by [item], falling back to normal playback when no radio exists. */
    fun startRadio(item: YTItem) {
        val player = connection ?: return
        haptics.press()
        when (item) {
            is SongItem -> player.playQueue(YouTubeQueue.radio(item.toMediaMetadata()))
            is AlbumItem -> player.playQueue(YouTubeAlbumRadio(item.playlistId))
            is ArtistItem -> {
                val endpoint = item.radioEndpoint ?: item.shuffleEndpoint
                if (endpoint != null) {
                    player.playQueue(YouTubeQueue(endpoint))
                } else {
                    scope.launch {
                        val remoteEndpoint =
                            withContext(Dispatchers.IO) {
                                YouTube.artist(item.id).getOrNull()?.artist?.let { it.radioEndpoint ?: it.shuffleEndpoint }
                            }
                        if (remoteEndpoint != null) {
                            player.playQueue(YouTubeQueue(remoteEndpoint))
                        } else {
                            open(item)
                        }
                    }
                }
            }

            is PlaylistItem -> {
                val endpoint = item.radioEndpoint ?: item.playEndpoint
                if (endpoint != null) {
                    player.playQueue(YouTubeQueue(endpoint))
                } else {
                    open(item)
                }
            }

            is EpisodeItem -> play(item)
            is PodcastItem -> open(item)
        }
    }

    /** Plays an arbitrary YouTube watch endpoint (e.g. from Home featured cards). */
    fun playWatchEndpoint(endpoint: WatchEndpoint) {
        val player = connection ?: return
        haptics.press()
        player.playQueue(YouTubeQueue(endpoint))
    }

    /** Opens a browse target from a Home featured card using the appropriate native detail route. */
    fun openBrowseEndpoint(browseId: String) {
        when {
            browseId.startsWith("MPREb_") || browseId.startsWith("OLAK") -> navController.navigateToAlbum(browseId)
            browseId.startsWith("UC") -> navController.navigateToArtist(browseId)
            browseId.startsWith("VL") || browseId.startsWith("PL") || browseId.startsWith("RD") ->
                navController.navigate("online_playlist/${Uri.encode(browseId.removePrefix("VL"))}")
            else -> navController.navigate("browse/${Uri.encode(browseId)}")
        }
    }

    /** [onDismissed] runs after the menu closes itself (an action was picked). */
    fun showMenu(
        item: YTItem,
        onDismissed: () -> Unit = {},
    ) {
        haptics.longPress()
        val dismiss = {
            menuState.dismiss()
            onDismissed()
        }
        menuState.show {
            when (item) {
                is SongItem -> YouTubeSongMenu(song = item, navController = navController, onDismiss = dismiss)
                is AlbumItem -> YouTubeAlbumMenu(albumItem = item, navController = navController, onDismiss = dismiss)
                is ArtistItem -> YouTubeArtistMenu(artist = item, onDismiss = dismiss)
                is PlaylistItem -> YouTubePlaylistMenu(playlist = item, coroutineScope = scope, onDismiss = dismiss)
                is PodcastItem, is EpisodeItem -> menuState.dismiss()
            }
        }
    }

    private fun playSong(item: SongItem) {
        val player = connection ?: return
        if (player.mediaMetadata.value?.id == item.id) {
            player.togglePlayPause()
        } else {
            player.playQueue(YouTubeQueue.radio(item.toMediaMetadata()))
        }
    }

    // ── Local library items ─────────────────────────────────────────────────────────

    fun open(item: LocalItem) {
        when (item) {
            is Song -> playSongs(listOf(item), 0)
            is Album -> navController.navigateToAlbum(item.id)
            is Artist -> navController.navigateToArtist(item.id)
            is Playlist -> navController.navigate("local_playlist/${Uri.encode(item.id)}")
        }
    }

    fun play(item: LocalItem) {
        val player = connection ?: return
        haptics.press()
        when (item) {
            is Song -> playSongs(listOf(item), 0)
            is Album ->
                scope.launch {
                    val albumWithSongs = library.getAlbumWithSongs(item.id)
                    albumWithSongs?.let { player.playQueue(LocalAlbumRadio(it)) }
                }

            is Artist -> navController.navigateToArtist(item.id)
            is Playlist ->
                scope.launch {
                    val songs = library.getPlaylistSongs(item.id)
                    if (songs.isEmpty()) {
                        haptics.reject()
                    } else {
                        player.playQueue(
                            ListQueue(title = item.playlist.name, items = songs.lazyMediaItems { metadataOf(it) }),
                        )
                    }
                }
        }
    }

    /** Starts a radio queue seeded by a local library item (Artist, Album, Playlist, or Song). */
    fun startRadio(item: LocalItem) {
        val player = connection ?: return
        haptics.press()
        when (item) {
            is Song -> playSongs(listOf(item), 0)
            is Album -> play(item)
            is Playlist ->
                scope.launch {
                    val songs = library.getPlaylistSongs(item.id)
                    val seed = songs.firstOrNull { !it.song.isLocal }
                    when {
                        seed != null -> player.playQueue(YouTubeQueue.radio(seed.toMediaMetadata()))
                        songs.isNotEmpty() ->
                            player.playQueue(
                                ListQueue(
                                    title = item.playlist.name,
                                    items = songs.shuffled().lazyMediaItems { metadataOf(it) },
                                ),
                            )
                        else -> haptics.reject()
                    }
                }

            is Artist ->
                scope.launch {
                    val songs = library.getArtistSongs(item.id)
                    val streamingSeed = songs.firstOrNull { !it.song.isLocal }
                    when {
                        streamingSeed != null -> player.playQueue(YouTubeQueue.radio(streamingSeed.toMediaMetadata()))
                        item.id.startsWith("UC") -> {
                            val remoteEndpoint =
                                withContext(Dispatchers.IO) {
                                    YouTube.artist(item.id).getOrNull()?.artist?.let { it.radioEndpoint ?: it.shuffleEndpoint }
                                }
                            if (remoteEndpoint != null) {
                                player.playQueue(YouTubeQueue(remoteEndpoint))
                            } else if (songs.isNotEmpty()) {
                                player.playQueue(
                                    ListQueue(
                                        title = item.artist.name,
                                        items = songs.shuffled().lazyMediaItems { metadataOf(it) },
                                    ),
                                )
                            } else {
                                open(item)
                            }
                        }

                        songs.isNotEmpty() ->
                            player.playQueue(
                                ListQueue(
                                    title = item.artist.name,
                                    items = songs.shuffled().lazyMediaItems { metadataOf(it) },
                                ),
                            )

                        else -> open(item)
                    }
                }
        }
    }

    /** Plays a song the personalization engine picked; like any single song, it goes on as a radio. */
    fun playPick(song: moe.rukamori.archivetune.models.MediaMetadata) {
        val player = connection ?: return
        when {
            player.mediaMetadata.value?.id == song.id -> player.togglePlayPause()
            song.id.isLocalMediaId() -> player.playQueue(ListQueue(title = null, items = listOf(song).lazyMediaItems { metadataOf(it) }))
            else -> player.playQueue(YouTubeQueue.radio(song))
        }
    }

    /**
     * Plays [songs] starting at [startIndex]. A single streaming song continues with a
     * radio (like everywhere else in the engine); lists play exactly as given.
     */
    fun playSongs(
        songs: List<Song>,
        startIndex: Int,
        title: String? = null,
    ) {
        val player = connection ?: return
        val start = songs.getOrNull(startIndex) ?: return
        when {
            player.mediaMetadata.value?.id == start.id -> player.togglePlayPause()
            songs.size == 1 && !start.song.isLocal -> player.playQueue(YouTubeQueue.radio(start.toMediaMetadata()))
            else -> player.playQueue(ListQueue(title = title, items = songs.lazyMediaItems { metadataOf(it) }, startIndex = startIndex))
        }
    }

    /** [onDismissed] runs after the menu closes itself (an action was picked). */
    fun showMenu(
        item: LocalItem,
        onDismissed: () -> Unit = {},
    ) {
        haptics.longPress()
        val dismiss = {
            menuState.dismiss()
            onDismissed()
        }
        menuState.show {
            when (item) {
                is Song -> SongMenu(originalSong = item, navController = navController, onDismiss = dismiss)
                is Album -> AlbumMenu(originalAlbum = item, navController = navController, onDismiss = dismiss)
                is Artist -> ArtistMenu(originalArtist = item, coroutineScope = scope, onDismiss = dismiss)
                is Playlist -> PlaylistMenu(playlist = item, coroutineScope = scope, onDismiss = dismiss)
            }
        }
    }
}

/**
 * [scope] owns asynchronous actions. Overlays that close after a menu action should pass
 * their ViewModel's scope so accepted work survives the overlay leaving composition.
 */
@Composable
fun rememberVibraItemActions(
    navController: NavController,
    scope: CoroutineScope = rememberCoroutineScope(),
): VibraItemActions {
    val connection = LocalPlaybackFacade.current
    val library = currentLibraryFacade()
    val menuState = LocalMenuState.current
    val haptics = rememberVibraHaptics()
    return remember(navController, connection, library, menuState, scope, haptics) {
        VibraItemActions(navController, connection, library, menuState, scope, haptics)
    }
}
