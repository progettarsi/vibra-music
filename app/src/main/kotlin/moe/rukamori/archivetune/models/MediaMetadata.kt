/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.models

import androidx.compose.runtime.Immutable
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.db.entities.SongEntity
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.EpisodeItem
import moe.rukamori.archivetune.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig.Companion.MUSIC_VIDEO_TYPE_OMV
import moe.rukamori.archivetune.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig.Companion.MUSIC_VIDEO_TYPE_UGC
import moe.rukamori.archivetune.ui.utils.YtimgResizePolicy
import moe.rukamori.archivetune.ui.utils.resize
import moe.rukamori.archivetune.utils.isLocalMediaId
import java.io.Serializable
import java.time.LocalDateTime

@Immutable
data class MediaMetadata(
    val id: String,
    val title: String,
    val artists: List<Artist>,
    val duration: Int,
    val thumbnailUrl: String? = null,
    val album: Album? = null,
    val setVideoId: String? = null,
    val spotifyTrackId: String? = null,
    val explicit: Boolean = false,
    val liked: Boolean = false,
    val likedDate: LocalDateTime? = null,
    val inLibrary: LocalDateTime? = null,
    val isMusicVideo: Boolean = false,
    val isPodcast: Boolean = false,
    val albumArtist: String? = null,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    val year: Int? = null,
    // Vibra: serialised with an unchanged UID; queues saved before 1.3 read false.
    val userQueued: Boolean = false,
    // Vibra: who placed this entry (app.vibra.algo AlgoOrigin). Java serialisation reads a missing
    // field as 0, so it must stay an Int whose "nothing" value is 0.
    val algoOrigin: Int = 0,
) : Serializable {
    companion object {
        private const val serialVersionUID = 1L
    }

    data class Artist(
        val id: String?,
        val name: String,
        val thumbnailUrl: String? = null,
    ) : Serializable {
        companion object {
            private const val serialVersionUID = 1L
        }
    }

    data class Album(
        val id: String,
        val title: String,
    ) : Serializable {
        companion object {
            private const val serialVersionUID = 1L
        }
    }

    fun toSongEntity() =
        SongEntity(
            id = id,
            title = title,
            duration = duration,
            thumbnailUrl = thumbnailUrl,
            albumId = album?.id,
            albumName = album?.title,
            albumArtist = albumArtist,
            trackNumber = trackNumber,
            discNumber = discNumber,
            year = year,
            isLocal = id.isLocalMediaId(),
            explicit = explicit,
            isMusicVideo = isMusicVideo,
            isPodcast = isPodcast,
            liked = liked,
            likedDate = likedDate,
            inLibrary = inLibrary,
        )
}

fun Song.toMediaMetadata(): MediaMetadata {
    val resolvedAlbum =
        album?.let {
            MediaMetadata.Album(
                id = it.id,
                title = it.title,
            )
        } ?: song.albumId?.let { albumId ->
            MediaMetadata.Album(
                id = albumId,
                title = song.albumName.orEmpty(),
            )
        }
    val mappedArtists =
        artists.map {
            MediaMetadata.Artist(
                id = it.id,
                name = it.name,
                thumbnailUrl = it.thumbnailUrl,
            )
        }
    return MediaMetadata(
        id = song.id,
        title = song.title,
        artists =
            resolvePodcastArtists(
                isPodcast = song.isPodcast,
                artists = mappedArtists,
                fallbackShowName = resolvedAlbum?.title ?: song.albumName ?: song.albumArtist,
                fallbackShowId = resolvedAlbum?.id ?: song.albumId,
            ),
        duration = song.duration,
        thumbnailUrl = song.thumbnailUrl,
        album = resolvedAlbum,
        albumArtist = song.albumArtist ?: if (song.isPodcast) resolvedAlbum?.title ?: song.albumName else null,
        trackNumber = song.trackNumber,
        discNumber = song.discNumber,
        year = song.year,
        explicit = song.explicit,
        isMusicVideo = song.isMusicVideo,
        isPodcast = song.isPodcast,
    )
}

fun EpisodeItem.toMediaMetadata(
    fallbackPodcastTitle: String? = null,
    fallbackPodcastId: String? = null,
): MediaMetadata {
    val showName = podcast?.name?.takeIf { it.isNotBlank() } ?: fallbackPodcastTitle?.takeIf { it.isNotBlank() }
    val showId = podcast?.id?.takeIf { it.isNotBlank() } ?: fallbackPodcastId?.takeIf { it.isNotBlank() }
    val resolvedArtists =
        resolvePodcastArtists(
            isPodcast = true,
            artists =
                podcast?.takeIf { it.name.isNotBlank() }?.let {
                    listOf(MediaMetadata.Artist(id = it.id ?: showId, name = it.name, thumbnailUrl = null))
                }.orEmpty(),
            fallbackShowName = showName,
            fallbackShowId = showId,
        )
    return MediaMetadata(
        id = id,
        title = title,
        artists = resolvedArtists,
        duration = duration ?: -1,
        thumbnailUrl =
            thumbnail.resize(
                width = 1080,
                height = 1080,
                ytimgResizePolicy = YtimgResizePolicy.PreserveOriginal,
            ),
        album =
            if (showId != null && showName != null) {
                MediaMetadata.Album(id = showId, title = showName)
            } else {
                null
            },
        albumArtist = showName,
        setVideoId = endpoint.playlistSetVideoId,
        isPodcast = true,
    )
}

fun SongItem.toMediaMetadata(): MediaMetadata {
    val mappedArtists =
        artists.map {
            MediaMetadata.Artist(
                id = it.id,
                name = it.name,
                thumbnailUrl = null,
            )
        }
    return MediaMetadata(
        id = id,
        title = title,
        artists =
            resolvePodcastArtists(
                isPodcast = isPodcast,
                artists = mappedArtists,
                fallbackShowName = album?.name,
                fallbackShowId = album?.id,
            ),
        duration = duration ?: -1,
        thumbnailUrl =
            thumbnail.resize(
                width = 1080,
                height = 1080,
                ytimgResizePolicy = YtimgResizePolicy.PreserveOriginal,
            ),
        album =
            album?.let {
                MediaMetadata.Album(
                    id = it.id,
                    title = it.name,
                )
            },
        albumArtist = if (isPodcast) album?.name else null,
        explicit = explicit,
        setVideoId = setVideoId,
        isMusicVideo =
            endpoint?.watchEndpointMusicSupportedConfigs?.watchEndpointMusicConfig?.musicVideoType in
                listOf(MUSIC_VIDEO_TYPE_OMV, MUSIC_VIDEO_TYPE_UGC),
        isPodcast = isPodcast,
    )
}

/**
 * Guarantees podcast episodes always carry their Show/Channel name in [MediaMetadata.artists]
 * whenever artists are missing or blank, preventing `"Unknown artist"` across Player, Dock,
 * Queue, Notifications, and lists.
 */
fun resolvePodcastArtists(
    isPodcast: Boolean,
    artists: List<MediaMetadata.Artist>,
    fallbackShowName: String?,
    fallbackShowId: String? = null,
): List<MediaMetadata.Artist> {
    val nonBlank = artists.filter { it.name.isNotBlank() }
    if (!isPodcast || nonBlank.isNotEmpty()) return nonBlank
    val showName = fallbackShowName?.trim()?.takeIf { it.isNotBlank() } ?: return emptyList()
    return listOf(MediaMetadata.Artist(id = fallbackShowId?.takeIf { it.isNotBlank() }, name = showName))
}

/** Returns the display artist string, falling back to Podcast show name when applicable. */
fun MediaMetadata.resolvedArtistLine(): String {
    val joined = artists.asSequence().map { it.name.trim() }.filter { it.isNotBlank() }.joinToString()
    if (joined.isNotBlank()) return joined
    if (isPodcast) {
        return album?.title?.takeIf { it.isNotBlank() }
            ?: albumArtist?.takeIf { it.isNotBlank() }
            ?: ""
    }
    return ""
}
