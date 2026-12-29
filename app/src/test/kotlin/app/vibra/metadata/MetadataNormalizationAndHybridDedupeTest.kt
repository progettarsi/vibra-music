/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.metadata

import app.vibra.hybrid.HybridAlbumCandidate
import app.vibra.hybrid.HybridAlbumResolver
import app.vibra.hybrid.HybridIds
import app.vibra.hybrid.HybridProvider
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.Artist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MetadataNormalizationAndHybridDedupeTest {
    @Test
    fun `normalizes accents, case, punctuation, and edition suffixes`() {
        assertEquals("casa gospel", MetadataNormalization.normalizeTitle("Casa Gospel (Deluxe Edition)"))
        assertEquals("casa gospel", MetadataNormalization.normalizeTitle("CASA GOSPEL [Explicit]"))
        assertEquals("citta vuota", MetadataNormalization.normalizeTitle("Città Vuota (Remastered 2024)"))
        assertEquals("23 6451", MetadataNormalization.normalizeTitle("23 6451 - EP"))
        assertEquals("c a r a t e r e", MetadataNormalization.normalizeTitle("C.A.R.A.T.E.R.E. (Bonus Track Version)"))
    }

    @Test
    fun `guardrail prevents substring false positives on short titles like IO`() {
        // Short titles (< 3 tokens) MUST ONLY match on exact normalized equality, NEVER substring!
        assertFalse(MetadataNormalization.titlesMatchSafely("IO", "IO E TE"))
        assertFalse(MetadataNormalization.titlesMatchSafely("IO", "L'ULTIMO GIORNO DI IO"))
        assertFalse(MetadataNormalization.titlesMatchSafely("1", "1000"))
        assertFalse(MetadataNormalization.titlesMatchSafely("NO", "NO WAY"))
        assertFalse(MetadataNormalization.titlesMatchSafely("Casa", "Casa Gospel"))

        // Exact normalized equality works even on 1-token short titles
        assertTrue(MetadataNormalization.titlesMatchSafely("IO", "io (Deluxe)"))
        assertTrue(MetadataNormalization.titlesMatchSafely("Casa Gospel", "CASA GOSPEL (Explicit)"))

        // 2-token differing titles do NOT use Jaccard (< 3 tokens)
        assertFalse(MetadataNormalization.titlesMatchSafely("Casa Gospel", "Casa Mia"))

        // >= 3 tokens with Jaccard >= 0.85 matches safely (e.g. 6/7 = 0.857)
        assertTrue(
            MetadataNormalization.titlesMatchSafely(
                "The Dark Side of the Moon Live",
                "The Dark Side of the Moon Live Extended",
            ),
        )
        // >= 3 tokens with low Jaccard does NOT match
        assertFalse(
            MetadataNormalization.titlesMatchSafely(
                "The Dark Side of the Moon",
                "The Bright Side of the Sun",
            ),
        )
    }

    @Test
    fun `filterMissingFromYtm keeps Casa Gospel while deduplicating albums already on YTM`() {
        val ytmAlbums =
            listOf(
                AlbumItem(
                    browseId = "MPREb_1",
                    playlistId = "OLAK_1",
                    title = "c@ra++ere s?ec!ale",
                    artists = listOf(Artist("thasup", "UC_THASUP")),
                    year = 2022,
                    thumbnail = "https://yt/1.jpg",
                ),
                AlbumItem(
                    browseId = "MPREb_2",
                    playlistId = "OLAK_2",
                    title = "23 6451",
                    artists = listOf(Artist("thasup", "UC_THASUP")),
                    year = 2019,
                    thumbnail = "https://yt/2.jpg",
                ),
            )

        val external =
            listOf(
                HybridAlbumCandidate(
                    hybridAlbumId = HybridIds.albumId(HybridProvider.SPOTIFY, "sp_casa_gospel"),
                    provider = HybridProvider.SPOTIFY,
                    externalAlbumId = "sp_casa_gospel",
                    title = "Casa Gospel",
                    artistName = "thasup",
                    year = 2024,
                    releaseDate = "2024-12-13",
                    albumType = "ALBUM",
                    coverUrl = "https://sp/casa.jpg",
                    explicit = true,
                ),
                HybridAlbumCandidate(
                    hybridAlbumId = HybridIds.albumId(HybridProvider.SPOTIFY, "sp_236451"),
                    provider = HybridProvider.SPOTIFY,
                    externalAlbumId = "sp_236451",
                    title = "23 6451 (Deluxe Edition)",
                    artistName = "thasup",
                    year = 2019,
                    releaseDate = "2019-11-15",
                    albumType = "ALBUM",
                    coverUrl = "https://sp/236451.jpg",
                    explicit = true,
                ),
            )

        val missing = HybridAlbumResolver.filterMissingFromYtm(external, ytmAlbums)
        assertEquals(1, missing.size)
        assertEquals("Casa Gospel", missing.first().title)
        assertEquals("hybrid:spotify:sp_casa_gospel", missing.first().hybridAlbumId)
    }

    @Test
    fun `filterMissingAlbumItemsFromYtm keeps homonymous album by a different artist while deduplicating same artist`() {
        val ytmAlbums =
            listOf(
                AlbumItem(
                    browseId = "MPREb_ra_1989",
                    playlistId = "OLAK_ra_1989",
                    title = "1989",
                    artists = listOf(Artist("Ryan Adams", "UC_ryan")),
                    year = 2015,
                    thumbnail = "https://yt/ra.jpg",
                ),
            )
        val hybridAlbums =
            listOf(
                AlbumItem(
                    browseId = HybridIds.albumId(HybridProvider.SPOTIFY, "sp_ts_1989"),
                    playlistId = "",
                    title = "1989 (Deluxe Edition)",
                    artists = listOf(Artist("Taylor Swift", null)),
                    year = 2014,
                    thumbnail = "https://sp/ts.jpg",
                ),
                AlbumItem(
                    browseId = HybridIds.albumId(HybridProvider.SPOTIFY, "sp_ra_1989"),
                    playlistId = "",
                    title = "1989",
                    artists = listOf(Artist("Ryan Adams", null)),
                    year = 2015,
                    thumbnail = "https://sp/ra.jpg",
                ),
            )

        val missing = HybridAlbumResolver.filterMissingAlbumItemsFromYtm(hybridAlbums, ytmAlbums)
        assertEquals(1, missing.size)
        assertEquals("Taylor Swift", missing.first().artists?.firstOrNull()?.name)
        assertEquals(HybridIds.albumId(HybridProvider.SPOTIFY, "sp_ts_1989"), missing.first().browseId)
    }

    @Test
    fun `HybridIds parses typed album and track IDs safely`() {
        val albumId = HybridIds.albumId(HybridProvider.APPLE, "1782910")
        assertTrue(HybridIds.isHybridAlbumId(albumId))
        assertFalse(HybridIds.isHybridTrackId(albumId))
        val parsedAlbum = HybridIds.parseAlbumId(albumId)
        assertNotNull(parsedAlbum)
        assertEquals(HybridProvider.APPLE, parsedAlbum?.provider)
        assertEquals("1782910", parsedAlbum?.externalId)

        val trackId = HybridIds.trackId(HybridProvider.SPOTIFY, "4uLU6hMCjMI75M1A2tKUQC")
        assertTrue(HybridIds.isHybridTrackId(trackId))
        assertFalse(HybridIds.isHybridAlbumId(trackId))
        val parsedTrack = HybridIds.parseTrackId(trackId)
        assertEquals(HybridProvider.SPOTIFY, parsedTrack?.provider)
        assertEquals("4uLU6hMCjMI75M1A2tKUQC", parsedTrack?.externalTrackId)

        assertNull(HybridIds.parseAlbumId("MPREb_regular"))
        assertNull(HybridIds.parseTrackId("dQw4w9WgXcQ"))
    }
}
