/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.playback

import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import moe.rukamori.archivetune.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs
import moe.rukamori.archivetune.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig
import moe.rukamori.archivetune.models.MediaMetadata
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfficialAudioResolverTest {
    @Test
    fun matchesOfficialAudioWhenVideoHasMarkers() {
        val video =
            videoMetadata(
                id = "vid1",
                title = "Blinding Lights (Official Video) [4K]",
                artistName = "The Weeknd",
            )
        val candidate =
            songCandidate(
                id = "atv1",
                title = "Blinding Lights",
                artistName = "The Weeknd",
                musicVideoType = WatchEndpointMusicConfig.MUSIC_VIDEO_TYPE_ATV,
            )

        assertTrue(OfficialAudioResolver.isOfficialAudioOf(video, candidate))
    }

    @Test
    fun matchesWhenVideoTitleContainsArtistPrefix() {
        val video =
            videoMetadata(
                id = "vid2",
                title = "Daft Punk - Instant Crush (Official Video)",
                artistName = "DaftPunkVEVO",
            )
        val candidate =
            songCandidate(
                id = "atv2",
                title = "Instant Crush",
                artistName = "Daft Punk",
                musicVideoType = WatchEndpointMusicConfig.MUSIC_VIDEO_TYPE_ATV,
            )

        assertTrue(OfficialAudioResolver.isOfficialAudioOf(video, candidate))
    }

    @Test
    fun rejectsSameIdPodcastAndNonAtvCandidates() {
        val video =
            videoMetadata(
                id = "vid3",
                title = "Starboy (Official Video)",
                artistName = "The Weeknd",
            )

        assertFalse(
            OfficialAudioResolver.isOfficialAudioOf(
                video,
                songCandidate(
                    id = "vid3",
                    title = "Starboy",
                    artistName = "The Weeknd",
                    musicVideoType = WatchEndpointMusicConfig.MUSIC_VIDEO_TYPE_ATV,
                ),
            ),
        )
        assertFalse(
            OfficialAudioResolver.isOfficialAudioOf(
                video,
                songCandidate(
                    id = "pod3",
                    title = "Starboy",
                    artistName = "The Weeknd",
                    musicVideoType = WatchEndpointMusicConfig.MUSIC_VIDEO_TYPE_ATV,
                    isPodcast = true,
                ),
            ),
        )
        assertFalse(
            OfficialAudioResolver.isOfficialAudioOf(
                video,
                songCandidate(
                    id = "omv3",
                    title = "Starboy",
                    artistName = "The Weeknd",
                    musicVideoType = WatchEndpointMusicConfig.MUSIC_VIDEO_TYPE_OMV,
                ),
            ),
        )
    }

    private fun videoMetadata(
        id: String,
        title: String,
        artistName: String,
    ) = MediaMetadata(
        id = id,
        title = title,
        artists = listOf(MediaMetadata.Artist(id = null, name = artistName)),
        duration = 200,
        isMusicVideo = true,
    )

    private fun songCandidate(
        id: String,
        title: String,
        artistName: String,
        musicVideoType: String?,
        isPodcast: Boolean = false,
    ) = SongItem(
        id = id,
        title = title,
        artists = listOf(Artist(name = artistName, id = null)),
        album = null,
        duration = 200,
        thumbnail = "https://example.com/thumb.jpg",
        explicit = false,
        endpoint =
            WatchEndpoint(
                videoId = id,
                watchEndpointMusicSupportedConfigs =
                    musicVideoType?.let {
                        WatchEndpointMusicSupportedConfigs(
                            watchEndpointMusicConfig = WatchEndpointMusicConfig(musicVideoType = it),
                        )
                    },
            ),
        isPodcast = isPodcast,
    )
}
