/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.home

import app.vibra.ui.components.MediaCardKind
import app.vibra.ui.components.ShelfEntry
import app.vibra.ui.navigation.VibraItemActions
import moe.rukamori.archivetune.db.entities.Album
import moe.rukamori.archivetune.db.entities.Artist
import moe.rukamori.archivetune.db.entities.LocalItem
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.EpisodeItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.PodcastItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.innertube.pages.HomePage
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem

/*
 * Converters from engine items to the presentation-only [ShelfEntry]. Keeping them in one
 * file means every card/shelf labels items the same way (e.g. "Artist · 2024" for albums).
 */

/** Human subtitle for a YouTube Music item. */
fun YTItem.subtitleText(): String? =
    when (this) {
        is SongItem -> artists.joinToString { it.name }
        is AlbumItem ->
            listOfNotNull(
                artists?.joinToString { it.name }?.takeIf { it.isNotBlank() },
                year?.toString(),
            ).joinToString(" · ").takeIf { it.isNotBlank() }
        is PlaylistItem ->
            HomePage.Section.sanitizeSubtitleText(author?.name)
                ?: songCountText?.takeIf { it.isNotBlank() }
        is ArtistItem -> null
        is PodcastItem -> author?.name
        is EpisodeItem -> podcast?.name
    }

fun YTItem.toShelfEntry(actions: VibraItemActions): ShelfEntry =
    ShelfEntry(
        key = "yt_$id",
        title = title,
        subtitle = subtitleText(),
        thumbnailUrl = thumbnail,
        circular = this is ArtistItem,
        playable = this is SongItem || this is EpisodeItem,
        kind =
            when (this) {
                is SongItem -> if (isPodcast) MediaCardKind.Podcast else MediaCardKind.Song
                is AlbumItem -> MediaCardKind.Album
                is PlaylistItem -> MediaCardKind.Playlist
                is ArtistItem -> MediaCardKind.Artist
                is PodcastItem, is EpisodeItem -> MediaCardKind.Podcast
            },
        onClick = { actions.open(this) },
        onLongClick = { actions.showMenu(this) },
    )

/** Human subtitle for a library item. */
fun LocalItem.subtitleText(): String? =
    when (this) {
        is Song -> artists.joinToString { it.name }
        is Album -> artists.joinToString { it.name }
        is Artist -> null
        is Playlist -> null
    }

/**
 * Artwork for any library item. Local playlists have no `thumbnailUrl` of their own (the
 * engine returns null); their cover is the custom cover or the first song's artwork.
 */
val LocalItem.coverUrl: String?
    get() = if (this is Playlist) thumbnails.firstOrNull() else thumbnailUrl

fun LocalItem.toShelfEntry(actions: VibraItemActions): ShelfEntry =
    ShelfEntry(
        key = "local_${this::class.simpleName}_$id",
        title = title,
        subtitle = subtitleText(),
        thumbnailUrl = coverUrl,
        circular = this is Artist,
        playable = this is Song,
        kind =
            when (this) {
                is Song -> if (song.isPodcast) MediaCardKind.Podcast else MediaCardKind.Song
                is Album -> MediaCardKind.Album
                is Playlist -> MediaCardKind.Playlist
                is Artist -> MediaCardKind.Artist
            },
        onClick = { actions.open(this) },
        onLongClick = { actions.showMenu(this) },
    )

/** Human subtitle for a Spotify Home item. */
fun SpotifyHomeFeedItem.subtitleText(): String? =
    when (this) {
        is SpotifyHomeFeedItem.Album ->
            artists.joinToString { it.name }.takeIf { it.isNotBlank() }
        is SpotifyHomeFeedItem.Playlist ->
            ownerName
                ?.takeUnless { it.equals("Spotify", ignoreCase = true) }
                ?.takeIf { it.isNotBlank() }
                ?: description?.takeIf { it.isNotBlank() }
        is SpotifyHomeFeedItem.Artist -> null
    }

fun SpotifyHomeFeedItem.toShelfEntry(
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
): ShelfEntry =
    when (this) {
        is SpotifyHomeFeedItem.Playlist ->
            ShelfEntry(
                key = "sp_pl_$id",
                title = name,
                subtitle = subtitleText(),
                thumbnailUrl = imageUrl,
                circular = false,
                playable = false,
                kind = MediaCardKind.Playlist,
                onClick = onClick,
                onLongClick = onLongClick,
            )
        is SpotifyHomeFeedItem.Album ->
            ShelfEntry(
                key = "sp_alb_$id",
                title = name,
                subtitle = subtitleText(),
                thumbnailUrl = imageUrl,
                circular = false,
                playable = false,
                kind = MediaCardKind.Album,
                onClick = onClick,
                onLongClick = onLongClick,
            )
        is SpotifyHomeFeedItem.Artist ->
            ShelfEntry(
                key = "sp_art_$id",
                title = name,
                subtitle = null,
                thumbnailUrl = imageUrl,
                circular = true,
                playable = false,
                kind = MediaCardKind.Artist,
                onClick = onClick,
                onLongClick = onLongClick,
            )
    }
