/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import moe.rukamori.archivetune.models.MediaMetadata
import org.junit.Assert.assertEquals
import org.junit.Test

class QueueCoverCoherenceTest {
    private fun sampleTrack(
        id: String = "vid123",
        title: String = "Blinding Lights (Official Video)",
        thumbnailUrl: String? = "https://i.ytimg.com/vi/vid123/hqdefault.jpg",
        isMusicVideo: Boolean = true,
        album: MediaMetadata.Album? = MediaMetadata.Album(id = "MPREb_1", title = "After Hours"),
    ): MediaMetadata =
        MediaMetadata(
            id = id,
            title = title,
            artists = listOf(MediaMetadata.Artist(id = "UC1", name = "The Weeknd")),
            duration = 200,
            thumbnailUrl = thumbnailUrl,
            album = album,
            isMusicVideo = isMusicVideo,
        )

    @Test
    fun queueNowPlayingPrefersResolvedAlbumCoverOverRawVideoCover() {
        val rawEntry = sampleTrack(thumbnailUrl = "https://i.ytimg.com/vi/vid123/hqdefault.jpg")
        val resolvedNowPlaying = rawEntry.copy(thumbnailUrl = "https://lh3.googleusercontent.com/album-cover=w1080-h1080")

        val url =
            resolveQueueNowPlayingArtworkUrl(
                entryMetadata = rawEntry,
                resolvedNowPlayingMetadata = resolvedNowPlaying,
                activePlayerCoverUrl = resolvedNowPlaying.thumbnailUrl,
                peekEnrichedAlbumUrl = { _, _ -> null },
                peekCachedSongCover = { null },
            )

        assertEquals("https://lh3.googleusercontent.com/album-cover=w1080-h1080", url)
    }

    @Test
    fun enrichedAlbumCoverBeatsSongCoverAndVideoCover() {
        val rawEntry = sampleTrack(thumbnailUrl = "https://i.ytimg.com/vi/vid123/hqdefault.jpg")
        val resolvedNowPlaying = rawEntry.copy(thumbnailUrl = "https://lh3.googleusercontent.com/song-cover=w1080-h1080")

        val url =
            resolveQueueNowPlayingArtworkUrl(
                entryMetadata = rawEntry,
                resolvedNowPlayingMetadata = resolvedNowPlaying,
                activePlayerCoverUrl = resolvedNowPlaying.thumbnailUrl,
                peekEnrichedAlbumUrl = { _, _ -> "https://is1-ssl.mzstatic.com/hd-album.jpg" },
                peekCachedSongCover = { "https://lh3.googleusercontent.com/song-cover=w1080-h1080" },
            )

        assertEquals("https://is1-ssl.mzstatic.com/hd-album.jpg", url)
    }

    @Test
    fun musicVideoWithoutAlbumCoverFallsBackToVideoCover() {
        val rawEntry = sampleTrack(thumbnailUrl = "https://i.ytimg.com/vi/vid123/hqdefault.jpg", album = null)

        val url =
            resolveQueueNowPlayingArtworkUrl(
                entryMetadata = rawEntry,
                resolvedNowPlayingMetadata = rawEntry,
                activePlayerCoverUrl = rawEntry.thumbnailUrl,
                peekEnrichedAlbumUrl = { _, _ -> null },
                peekCachedSongCover = { null },
            )

        assertEquals("https://i.ytimg.com/vi/vid123/hqdefault.jpg", url)
    }

    @Test
    fun activePlayerPinnedCoverIsPreservedWhenMatchingCurrentTrack() {
        val rawEntry = sampleTrack(thumbnailUrl = "https://i.ytimg.com/vi/vid123/hqdefault.jpg", album = null)
        val pinnedAlbumCover = "https://lh3.googleusercontent.com/pinned-album=w1080-h1080"

        val url =
            resolveQueueNowPlayingArtworkUrl(
                entryMetadata = rawEntry,
                resolvedNowPlayingMetadata = rawEntry,
                activePlayerCoverUrl = pinnedAlbumCover,
                peekEnrichedAlbumUrl = { _, _ -> null },
                peekCachedSongCover = { null },
            )

        assertEquals(pinnedAlbumCover, url)
    }

    @Test
    fun mismatchedNowPlayingIdDoesNotLeakOtherTrackCoverAndStillPrefersAlbumOverVideo() {
        val rawEntry = sampleTrack(id = "vidA", thumbnailUrl = "https://i.ytimg.com/vi/vidA/hqdefault.jpg")
        val otherNowPlaying = sampleTrack(id = "vidB", thumbnailUrl = "https://lh3.googleusercontent.com/other-track=w1080-h1080")

        val url =
            resolveQueueNowPlayingArtworkUrl(
                entryMetadata = rawEntry,
                resolvedNowPlayingMetadata = otherNowPlaying,
                activePlayerCoverUrl = otherNowPlaying.thumbnailUrl,
                peekEnrichedAlbumUrl = { _, _ -> null },
                peekCachedSongCover = { id -> if (id == "vidA") "https://lh3.googleusercontent.com/vidA-album=w1080-h1080" else null },
            )

        assertEquals("https://lh3.googleusercontent.com/vidA-album=w1080-h1080", url)
    }
}
