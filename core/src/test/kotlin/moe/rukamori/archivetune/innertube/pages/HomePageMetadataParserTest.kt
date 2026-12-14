package moe.rukamori.archivetune.innertube.pages

import moe.rukamori.archivetune.innertube.models.AlbumReleaseType
import moe.rukamori.archivetune.innertube.models.BrowseEndpoint
import moe.rukamori.archivetune.innertube.models.NavigationEndpoint
import moe.rukamori.archivetune.innertube.models.Run
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomePageMetadataParserTest {
    @Test
    fun `parseAlbumSubtitleRuns extracts release type, year, and clean artists`() {
        val runs =
            listOf(
                Run(text = "EP", navigationEndpoint = null),
                Run(text = " • ", navigationEndpoint = null),
                Run(
                    text = "MACE",
                    navigationEndpoint = NavigationEndpoint(browseEndpoint = BrowseEndpoint(browseId = "UC12345")),
                ),
                Run(text = " • ", navigationEndpoint = null),
                Run(text = "2024", navigationEndpoint = null),
            )

        val parsed = HomePage.Section.parseAlbumSubtitleRuns(runs)

        assertEquals(AlbumReleaseType.EP, parsed.releaseType)
        assertEquals(2024, parsed.year)
        assertEquals(1, parsed.artists?.size)
        assertEquals("MACE", parsed.artists?.first()?.name)
        assertEquals("UC12345", parsed.artists?.first()?.id)
    }

    @Test
    fun `parseAlbumSubtitleRuns handles Italian Single label and drops raw view counts`() {
        val runs =
            listOf(
                Run(text = "Singolo", navigationEndpoint = null),
                Run(text = " • ", navigationEndpoint = null),
                Run(text = "Salmo", navigationEndpoint = null),
                Run(text = " • ", navigationEndpoint = null),
                Run(text = "1.4K views", navigationEndpoint = null),
            )

        val parsed = HomePage.Section.parseAlbumSubtitleRuns(runs)

        assertEquals(AlbumReleaseType.SINGLE, parsed.releaseType)
        assertNull(parsed.year)
        assertEquals(listOf("Salmo"), parsed.artists?.map { it.name })
    }

    @Test
    fun `parsePlaylistSubtitleRuns ignores YouTube view counts and keeps real author and song count`() {
        val runs =
            listOf(
                Run(text = "Playlist", navigationEndpoint = null),
                Run(text = " • ", navigationEndpoint = null),
                Run(text = "Indie Italia", navigationEndpoint = null),
                Run(text = " • ", navigationEndpoint = null),
                Run(text = "42 songs", navigationEndpoint = null),
                Run(text = " • ", navigationEndpoint = null),
                Run(text = "1.4K views", navigationEndpoint = null),
            )

        val parsed = HomePage.Section.parsePlaylistSubtitleRuns(runs)

        assertEquals("Indie Italia", parsed.author?.name)
        assertEquals("42 songs", parsed.songCountText)
    }

    @Test
    fun `parsePlaylistSubtitleRuns returns null author when subtitle only contains views`() {
        val runs = listOf(Run(text = "1,4 mln di visualizzazioni", navigationEndpoint = null))

        val parsed = HomePage.Section.parsePlaylistSubtitleRuns(runs)

        assertNull(parsed.author)
        assertNull(parsed.songCountText)
    }

    @Test
    fun `sanitizeSubtitleText strips views from cached subtitles while preserving clean metadata`() {
        assertEquals(
            "YouTube Music",
            HomePage.Section.sanitizeSubtitleText("YouTube Music • 1.4K views"),
        )
        assertNull(HomePage.Section.sanitizeSubtitleText("1.4K views"))
        assertNull(HomePage.Section.sanitizeSubtitleText("Playlist • 500 visualizzazioni"))
    }
}
