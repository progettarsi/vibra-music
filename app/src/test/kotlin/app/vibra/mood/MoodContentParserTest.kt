/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.mood

import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.BrowseEndpoint
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.PodcastItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import moe.rukamori.archivetune.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs
import moe.rukamori.archivetune.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig
import moe.rukamori.archivetune.innertube.pages.HomePage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MoodContentParserTest {
    private fun chip(
        title: String,
        params: String? = "param_$title",
    ) = HomePage.Chip(
        title = title,
        endpoint = params?.let { BrowseEndpoint(browseId = "FEmusic_home", params = it) },
        deselectEndPoint = null,
    )

    private fun song(
        id: String,
        title: String = "Track $id",
        artist: String = "Artist $id",
        videoType: String? = WatchEndpointMusicConfig.MUSIC_VIDEO_TYPE_ATV,
        thumbW: Int? = 544,
        thumbH: Int? = 544,
        isPodcast: Boolean = false,
    ) = SongItem(
        id = id,
        title = title,
        artists = listOf(Artist(artist, "UC_$id")),
        duration = 195,
        thumbnail = "https://img.example/$id.jpg",
        endpoint =
            videoType?.let {
                WatchEndpoint(
                    videoId = id,
                    watchEndpointMusicSupportedConfigs =
                        WatchEndpointMusicSupportedConfigs(WatchEndpointMusicConfig(it)),
                )
            },
        thumbnailWidth = thumbW,
        thumbnailHeight = thumbH,
        isPodcast = isPodcast,
    )

    private fun playlist(
        id: String,
        title: String = "Playlist $id",
    ) = PlaylistItem(
        id = id,
        title = title,
        author = Artist("YouTube Music", null),
        songCountText = "40 songs",
        thumbnail = "https://img.example/pl_$id.jpg",
        playEndpoint = WatchEndpoint(playlistId = id),
        shuffleEndpoint = null,
        radioEndpoint = null,
    )

    @Test
    fun `matches multilingual Italian and English Home mood chips deterministically`() {
        val italianChips =
            listOf(
                chip("Podcast"),
                chip("Energia", "p_energy"),
                chip("Festa", "p_party"),
                chip("Rilassamento", "p_relax"),
                chip("Concentrazione", "p_focus"),
                chip("Sonno", "p_sleep"),
                chip("Buonumore", "p_feel_good"),
            )

        val energy = MoodContentParser.matchHomeChip(MoodDescriptor.resolve("energy"), italianChips)
        val gasing = MoodContentParser.matchHomeChip(MoodDescriptor.resolve("gasing"), italianChips)
        val chill = MoodContentParser.matchHomeChip(MoodDescriptor.resolve("chill"), italianChips)
        val focus = MoodContentParser.matchHomeChip(MoodDescriptor.resolve("focus"), italianChips)
        val lateNight = MoodContentParser.matchHomeChip(MoodDescriptor.resolve("late_night"), italianChips)
        val feelGood = MoodContentParser.matchHomeChip(MoodDescriptor.resolve("feel_good"), italianChips)

        assertEquals("p_energy", energy?.endpoint?.params)
        assertEquals("p_party", gasing?.endpoint?.params)
        assertEquals("p_relax", chill?.endpoint?.params)
        assertEquals("p_focus", focus?.endpoint?.params)
        assertEquals("p_sleep", lateNight?.endpoint?.params)
        assertEquals("p_feel_good", feelGood?.endpoint?.params)
    }

    @Test
    fun `energy and gasing resolve to distinct chips when both Energize and Workout are available`() {
        val englishChips =
            listOf(
                chip("Energize", "p_energize"),
                chip("Workout", "p_workout"),
                chip("Relax", "p_relax"),
            )

        val energy = MoodContentParser.matchHomeChip(MoodDescriptor.resolve("energy"), englishChips)
        val gasing = MoodContentParser.matchHomeChip(MoodDescriptor.resolve("gasing"), englishChips)

        assertEquals("p_energize", energy?.endpoint?.params)
        assertEquals("p_workout", gasing?.endpoint?.params)
    }

    @Test
    fun `excludes podcast chips and chips without browse params`() {
        val chips =
            listOf(
                chip("Podcasts", "p_pod"),
                chip("Energize", params = null),
            )
        assertNull(MoodContentParser.matchHomeChip(MoodDescriptor.resolve("energy"), chips))
    }

    @Test
    fun `clean audio filter drops OMV UGC 16x9 videos live performances and podcasts`() {
        assertTrue(MoodContentParser.isCleanAudioSong(song("ok_atv")))
        assertFalse(MoodContentParser.isCleanAudioSong(song("omv", videoType = WatchEndpointMusicConfig.MUSIC_VIDEO_TYPE_OMV)))
        assertFalse(MoodContentParser.isCleanAudioSong(song("ugc", videoType = WatchEndpointMusicConfig.MUSIC_VIDEO_TYPE_UGC)))
        assertFalse(MoodContentParser.isCleanAudioSong(song("wide", thumbW = 1280, thumbH = 720)))
        assertFalse(MoodContentParser.isCleanAudioSong(song("live", title = "Song Name (Live at Wembley)")))
        assertFalse(MoodContentParser.isCleanAudioSong(song("vid", title = "Song Name [Official Music Video]")))
        assertFalse(MoodContentParser.isCleanAudioSong(song("pod", isPodcast = true)))
    }

    @Test
    fun `parses HomePage into Quick picks Bento playlists more playlists albums and artists`() {
        val page =
            HomePage(
                chips = null,
                sections =
                    listOf(
                        HomePage.Section(
                            title = "Music videos",
                            label = null,
                            thumbnail = null,
                            endpoint = null,
                            items = listOf(song("mv_section_track")),
                        ),
                        HomePage.Section(
                            title = "Quick picks",
                            label = null,
                            thumbnail = null,
                            endpoint = null,
                            items =
                                listOf(
                                    song("s1"),
                                    song("s2_omv", videoType = WatchEndpointMusicConfig.MUSIC_VIDEO_TYPE_OMV),
                                    song("s3"),
                                    song("s4"),
                                    song("s5"),
                                    song("s6"),
                                    song("s7"),
                                    PodcastItem("MPSP1", null, "Podcast", null, null),
                                ),
                            numItemsPerColumn = 4,
                        ),
                        HomePage.Section(
                            title = "Mood playlists",
                            label = null,
                            thumbnail = null,
                            endpoint = null,
                            items = listOf(playlist("p1"), playlist("p2"), playlist("p3"), playlist("p4"), playlist("p5")),
                        ),
                        HomePage.Section(
                            title = "Albums",
                            label = null,
                            thumbnail = null,
                            endpoint = null,
                            items =
                                listOf(
                                    AlbumItem("MPREb_1", "OLAK_1", title = "Album One", artists = listOf(Artist("A1", null)), thumbnail = "https://img/a1.jpg"),
                                    ArtistItem("UC_1", "Artist One", "https://img/art1.jpg", shuffleEndpoint = null, radioEndpoint = null),
                                ),
                        ),
                    ),
            )

        val content = MoodContentParser.parseFromHomePage(page, "Energize")

        assertEquals(listOf("s1", "s3", "s4", "s5", "s6"), content.quickPicks.map { it.id })
        assertEquals(listOf("s7"), content.radioSeedSongs.map { it.id })
        assertEquals(3, content.featuredPlaylists.size)
        assertEquals(2, content.morePlaylists.size)
        assertEquals(1, content.albums.size)
        assertEquals(1, content.artists.size)
        assertTrue(content.hasAnyPlayableSource)
        assertNotNull(content.sourceChipTitle)
    }

    @Test
    fun `playlist-only chip response remains playable for Hero Play fallback`() {
        val page =
            HomePage(
                chips = null,
                sections =
                    listOf(
                        HomePage.Section(
                            title = "Chill playlists",
                            label = null,
                            thumbnail = null,
                            endpoint = null,
                            items = listOf(playlist("p1"), playlist("p2")),
                        ),
                    ),
            )

        val content = MoodContentParser.parseFromHomePage(page, "Relax")

        assertTrue(content.quickPicks.isEmpty())
        assertEquals(2, content.featuredPlaylists.size)
        assertEquals(2, content.playablePlaylists.size)
        assertTrue(content.hasAnyPlayableSource)
    }
}
