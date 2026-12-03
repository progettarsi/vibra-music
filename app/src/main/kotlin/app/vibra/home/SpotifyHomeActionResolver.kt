/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.home

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.navigation.NavController
import app.vibra.domain.playback.PlaybackFacade
import app.vibra.playback.lazyMediaItems
import app.vibra.playback.metadataOf
import app.vibra.spotify.SpotifyLibraryFusion
import app.vibra.spotify.db.SpotifyMatchCache
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.SpotifyActiveAccountIdKey
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.playback.queues.ListQueue
import moe.rukamori.archivetune.playback.queues.YouTubeAlbumRadio
import moe.rukamori.archivetune.playback.queues.YouTubeQueue
import moe.rukamori.archivetune.spotify.SpotifyLibraryRepository
import moe.rukamori.archivetune.spotify.SpotifyMapper
import moe.rukamori.archivetune.spotify.SpotifyPlaylistQueue
import moe.rukamori.archivetune.spotify.models.SpotifyAlbum
import moe.rukamori.archivetune.spotify.models.SpotifyArtist
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem
import moe.rukamori.archivetune.ui.utils.navigateToAlbum
import moe.rukamori.archivetune.ui.utils.navigateToArtist
import moe.rukamori.archivetune.utils.dataStore
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Resolves and executes interactive taps on Spotify Home items (Playlists, Albums, Artists)
 * seamlessly into Vibra's native detail screens and playback queues.
 *
 * Resolution order for Albums & Artists:
 * 1. Persistent `spotify_match_cache` hit (0 ms, no network).
 * 2. Local library fuzzy match via [SpotifyLibraryFusion] (fast Room query, cached on hit).
 * 3. Direct YouTube Music search scored by [SpotifyMapper], cached for instant subsequent taps.
 */
@Singleton
class SpotifyHomeActionResolver
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val database: MusicDatabase,
        private val spotifyLibrary: SpotifyLibraryRepository,
    ) {
        private val inFlight = ConcurrentHashMap.newKeySet<String>()

        suspend fun open(
            item: SpotifyHomeFeedItem,
            navController: NavController,
        ) {
            if (!inFlight.add(item.uri)) return
            try {
                when (item) {
                    is SpotifyHomeFeedItem.Playlist -> openPlaylist(item, navController)
                    is SpotifyHomeFeedItem.Album -> openAlbum(item, navController)
                    is SpotifyHomeFeedItem.Artist -> openArtist(item, navController)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Timber.w("Failed to open Spotify home item %s (%s)", item.uri, e.javaClass.simpleName)
                showUnavailableToast()
            } finally {
                inFlight.remove(item.uri)
            }
        }

        /** Starts playback of a Spotify Home item (Playlist, Album, or Artist Radio). */
        suspend fun playItem(
            item: SpotifyHomeFeedItem,
            playback: PlaybackFacade?,
        ) {
            when (item) {
                is SpotifyHomeFeedItem.Playlist -> playPlaylist(item, playback)
                is SpotifyHomeFeedItem.Album -> playAlbum(item, playback)
                is SpotifyHomeFeedItem.Artist -> startArtistRadio(item, playback)
            }
        }

        /** Resolves a Spotify album to YouTube Music and starts its album radio immediately. */
        suspend fun playAlbum(
            album: SpotifyHomeFeedItem.Album,
            playback: PlaybackFacade?,
        ) {
            val player = playback ?: return
            if (!inFlight.add("play:${album.uri}")) return
            try {
                val browseId = resolveAlbumBrowseId(album)
                val playlistId =
                    browseId?.let { id ->
                        withContext(Dispatchers.IO) {
                            YouTube.album(id).getOrNull()?.album?.playlistId
                        }
                    }
                if (playlistId != null) {
                    withContext(Dispatchers.Main) {
                        player.playQueue(YouTubeAlbumRadio(playlistId))
                    }
                } else {
                    showUnavailableToast()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Timber.w("Failed to play Spotify album %s (%s)", album.id, e.javaClass.simpleName)
                showUnavailableToast()
            } finally {
                inFlight.remove("play:${album.uri}")
            }
        }

        /** Resolves a Spotify artist to YouTube Music and launches their artist radio immediately. */
        suspend fun startArtistRadio(
            artist: SpotifyHomeFeedItem.Artist,
            playback: PlaybackFacade?,
        ) {
            val player = playback ?: return
            if (!inFlight.add("radio:${artist.uri}")) return
            try {
                val channelId = resolveArtistChannelId(artist)
                val endpoint =
                    channelId?.let { id ->
                        withContext(Dispatchers.IO) {
                            YouTube.artist(id).getOrNull()?.artist?.let { it.radioEndpoint ?: it.shuffleEndpoint }
                        }
                    }
                if (endpoint != null) {
                    withContext(Dispatchers.Main) {
                        player.playQueue(YouTubeQueue(endpoint))
                    }
                } else {
                    showUnavailableToast()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Timber.w("Failed to start radio for Spotify artist %s (%s)", artist.id, e.javaClass.simpleName)
                showUnavailableToast()
            } finally {
                inFlight.remove("radio:${artist.uri}")
            }
        }

        /** Starts playback of a Spotify playlist (e.g. Daily Mix / daylist cookie in For You). */
        suspend fun playPlaylist(
            playlist: SpotifyHomeFeedItem.Playlist,
            playback: PlaybackFacade?,
        ) {
            val player = playback ?: return
            if (!inFlight.add("play:${playlist.uri}")) return
            try {
                val localPlaylistId = findLinkedLocalPlaylistId(playlist.id)
                if (localPlaylistId != null) {
                    val songs = withContext(Dispatchers.IO) { database.playlistSongs(localPlaylistId).first() }
                    if (songs.isNotEmpty()) {
                        withContext(Dispatchers.Main) {
                            player.playQueue(
                                ListQueue(
                                    title = playlist.name,
                                    items = songs.lazyMediaItems { metadataOf(it.song) },
                                ),
                            )
                        }
                        return
                    }
                }
                val session = spotifyLibrary.restoreSession()
                if (!session.isAuthenticated) {
                    showUnavailableToast()
                    return
                }
                withContext(Dispatchers.Main) {
                    player.playQueue(
                        SpotifyPlaylistQueue(
                            playlistId = playlist.id,
                            title = playlist.name,
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Timber.w("Failed to play Spotify mix %s (%s)", playlist.id, e.javaClass.simpleName)
                showUnavailableToast()
            } finally {
                inFlight.remove("play:${playlist.uri}")
            }
        }

        private suspend fun openPlaylist(
            playlist: SpotifyHomeFeedItem.Playlist,
            navController: NavController,
        ) {
            val localPlaylistId = findLinkedLocalPlaylistId(playlist.id)
            withContext(Dispatchers.Main) {
                if (localPlaylistId != null) {
                    navController.navigate("local_playlist/${Uri.encode(localPlaylistId)}")
                } else {
                    navController.navigate("spotify_playlist/${Uri.encode(playlist.id)}")
                }
            }
        }

        private suspend fun openAlbum(
            album: SpotifyHomeFeedItem.Album,
            navController: NavController,
        ) {
            val browseId = resolveAlbumBrowseId(album)
            if (browseId != null) {
                withContext(Dispatchers.Main) {
                    navController.navigateToAlbum(browseId)
                }
            } else {
                showUnavailableToast()
            }
        }

        private suspend fun openArtist(
            artist: SpotifyHomeFeedItem.Artist,
            navController: NavController,
        ) {
            val channelId = resolveArtistChannelId(artist)
            if (channelId != null) {
                withContext(Dispatchers.Main) {
                    navController.navigateToArtist(channelId)
                }
            } else {
                showUnavailableToast()
            }
        }

        internal suspend fun resolveAlbumBrowseId(album: SpotifyHomeFeedItem.Album): String? =
            withContext(Dispatchers.IO) {
                val now = System.currentTimeMillis()
                val cached = database.spotifySync.matchBySource(SpotifyMatchCache.KIND_ALBUM, album.id)
                if (cached?.localId?.startsWith("MPREb_") == true) {
                    return@withContext cached.localId
                }

                // Try local library first to avoid unnecessary YouTube searches.
                val localAlbums =
                    database.albumsByNameAsc().first().map {
                        SpotifyLibraryFusion.LocalAlbumCandidate(
                            id = it.album.id,
                            title = it.album.title,
                            primaryArtist = it.artists.firstOrNull()?.name.orEmpty(),
                            year = it.album.year,
                        )
                    }
                val syntheticAlbum =
                    SpotifyAlbum(
                        id = album.id,
                        name = album.name,
                        artists = album.artists,
                    )
                SpotifyLibraryFusion.findLocalAlbumMatch(syntheticAlbum, localAlbums)?.let { localMatch ->
                    if (localMatch.id.startsWith("MPREb_")) {
                        cacheMatch(SpotifyMatchCache.KIND_ALBUM, album.id, localMatch.id, localMatch.confidence, now)
                        return@withContext localMatch.id
                    }
                }

                val artistName = album.artists.firstOrNull()?.name.orEmpty()
                val query = listOf(artistName, album.name).filter { it.isNotBlank() }.joinToString(" ")
                if (query.isBlank()) return@withContext null

                val candidates =
                    YouTube
                        .search(query, YouTube.SearchFilter.FILTER_ALBUM)
                        .getOrNull()
                        ?.items
                        .orEmpty()
                        .filterIsInstance<AlbumItem>()
                        .distinctBy { it.browseId }

                val best =
                    candidates
                        .map { candidate ->
                            candidate to
                                SpotifyMapper.albumMatchScore(
                                    titleA = album.name,
                                    artistA = artistName,
                                    yearA = null,
                                    titleB = candidate.title,
                                    artistB = candidate.artists?.firstOrNull()?.name.orEmpty(),
                                    yearB = candidate.year,
                                )
                        }.maxByOrNull { it.second }
                        ?.takeIf { it.second >= INTERACTIVE_ALBUM_THRESHOLD }
                        ?: return@withContext null

                cacheMatch(SpotifyMatchCache.KIND_ALBUM, album.id, best.first.browseId, best.second, now)
                best.first.browseId
            }

        internal suspend fun resolveArtistChannelId(artist: SpotifyHomeFeedItem.Artist): String? =
            withContext(Dispatchers.IO) {
                val now = System.currentTimeMillis()
                val cached = database.spotifySync.matchBySource(SpotifyMatchCache.KIND_ARTIST, artist.id)
                if (cached?.localId?.startsWith("UC") == true) {
                    return@withContext cached.localId
                }

                val localArtists =
                    database.algo.allArtistIdNames().map {
                        SpotifyLibraryFusion.LocalArtistCandidate(id = it.id, name = it.name)
                    }
                val syntheticArtist = SpotifyArtist(id = artist.id, name = artist.name)
                SpotifyLibraryFusion.findLocalArtistMatch(syntheticArtist, localArtists)?.let { localMatch ->
                    if (localMatch.id.startsWith("UC")) {
                        cacheMatch(SpotifyMatchCache.KIND_ARTIST, artist.id, localMatch.id, localMatch.confidence, now)
                        return@withContext localMatch.id
                    }
                }

                if (artist.name.isBlank()) return@withContext null
                val candidates =
                    YouTube
                        .search(artist.name, YouTube.SearchFilter.FILTER_ARTIST)
                        .getOrNull()
                        ?.items
                        .orEmpty()
                        .filterIsInstance<ArtistItem>()
                        .distinctBy { it.id }

                val normTarget = SpotifyMapper.normalizeArtist(artist.name)
                val best =
                    candidates.firstOrNull { SpotifyMapper.normalizeArtist(it.title) == normTarget }?.let { it to 1.0 }
                        ?: candidates
                            .map { it to SpotifyMapper.artistMatchScore(artist.name, it.title) }
                            .maxByOrNull { it.second }
                            ?.takeIf { it.second >= INTERACTIVE_ARTIST_THRESHOLD }
                        ?: return@withContext null

                val channelId = best.first.id.takeIf { it.startsWith("UC") } ?: return@withContext null
                cacheMatch(SpotifyMatchCache.KIND_ARTIST, artist.id, channelId, best.second, now)
                channelId
            }

        private suspend fun findLinkedLocalPlaylistId(spotifyPlaylistId: String): String? =
            withContext(Dispatchers.IO) {
                val accountId = context.dataStore.data.first()[SpotifyActiveAccountIdKey]?.takeIf { it.isNotBlank() }
                    ?: return@withContext null
                val link = database.spotifySync.playlistLinkBySpotifyId(accountId, spotifyPlaylistId)
                    ?: return@withContext null
                if (link.unlinkedByUser) return@withContext null
                if (database.getPlaylistById(link.localPlaylistId) != null) link.localPlaylistId else null
            }

        private suspend fun cacheMatch(
            kind: String,
            sourceId: String,
            localId: String,
            confidence: Double,
            now: Long,
        ) {
            runCatching {
                database.spotifySync.upsertMatch(
                    SpotifyMatchCache(
                        sourceKind = kind,
                        sourceId = sourceId,
                        localId = localId,
                        confidence = confidence,
                        unmatchedUntil = 0L,
                        updatedAt = now,
                    ),
                )
            }
        }

        private suspend fun showUnavailableToast() {
            withContext(Dispatchers.Main) {
                Toast.makeText(context, R.string.vibra_spotify_item_unavailable, Toast.LENGTH_SHORT).show()
            }
        }

        companion object {
            private const val INTERACTIVE_ALBUM_THRESHOLD = 0.62
            private const val INTERACTIVE_ARTIST_THRESHOLD = 0.78
        }
    }
