/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.canvas

import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ArtistUpcomingReleaseParserTest {
    private val today = LocalDate.of(2026, 12, 1)

    @Test
    fun parseItunesAlbums_filtersFutureReleasesAndUpscalesArtwork() {
        val json =
            """
            {
              "resultCount": 4,
              "results": [
                {
                  "wrapperType": "artist",
                  "artistName": "Daft Punk",
                  "artistId": 5468295
                },
                {
                  "wrapperType": "collection",
                  "collectionId": 1001,
                  "collectionName": "Already Released",
                  "artistName": "Daft Punk",
                  "artworkUrl100": "https://is1-ssl.mzstatic.com/image/thumb/100x100bb.jpg",
                  "releaseDate": "2026-12-01T08:00:00Z",
                  "trackCount": 12
                },
                {
                  "wrapperType": "collection",
                  "collectionId": 1002,
                  "collectionName": "New Horizon",
                  "artistName": "Daft Punk",
                  "artworkUrl100": "https://is1-ssl.mzstatic.com/image/thumb/100x100bb.jpg",
                  "releaseDate": "2026-12-31T08:00:00Z",
                  "trackCount": 14,
                  "collectionViewUrl": "https://music.apple.com/us/album/new-horizon/1002"
                },
                {
                  "wrapperType": "collection",
                  "collectionId": 1003,
                  "collectionName": "Preview Track - Single",
                  "artistName": "Daft Punk",
                  "artworkUrl100": "https://is1-ssl.mzstatic.com/image/thumb/100x100bb.jpg",
                  "releaseDate": "2026-12-10T08:00:00Z",
                  "trackCount": 1
                }
              ]
            }
            """.trimIndent()

        val parsed = UpcomingReleaseParser.parseItunesAlbums(json, today)
        assertEquals(2, parsed.size)

        val album = parsed.first { it.id == "itunes:1002" }
        assertEquals("New Horizon", album.title)
        assertEquals(UpcomingReleaseKind.ALBUM, album.kind)
        assertEquals(LocalDate.of(2026, 12, 31), album.releaseDate)
        assertEquals(30L, album.daysUntil(today))
        assertEquals("https://is1-ssl.mzstatic.com/image/thumb/600x600bb.jpg", album.artworkUrl)
        assertEquals(14, album.trackCount)

        val single = parsed.first { it.id == "itunes:1003" }
        assertEquals("Preview Track", single.title)
        assertEquals(UpcomingReleaseKind.SINGLE, single.kind)
        assertEquals(9L, single.daysUntil(today))
    }

    @Test
    fun parseMusicBrainzReleaseGroups_handlesExactAndMonthOnlyDates() {
        val json =
            """
            {
              "release-groups": [
                {
                  "id": "rg-past",
                  "title": "Old Record",
                  "primary-type": "Album",
                  "first-release-date": "2025-05-10"
                },
                {
                  "id": "rg-year-only",
                  "title": "Vague Year",
                  "primary-type": "Album",
                  "first-release-date": "2027"
                },
                {
                  "id": "rg-month",
                  "title": "Spring Project",
                  "primary-type": "EP",
                  "first-release-date": "2027-03"
                },
                {
                  "id": "rg-exact",
                  "title": "Midnight Signal",
                  "primary-type": "Album",
                  "first-release-date": "2027-01-15"
                }
              ]
            }
            """.trimIndent()

        val parsed = UpcomingReleaseParser.parseMusicBrainzReleaseGroups(json, "Test Artist", today)
        assertEquals(2, parsed.size)

        val best = UpcomingReleaseParser.selectBestUpcoming(parsed, today)
        assertNotNull(best)
        assertEquals("mb:rg-exact", best!!.id)
        assertEquals(LocalDate.of(2027, 1, 15), best.releaseDate)
        assertEquals(45L, best.daysUntil(today))
        assertEquals("https://coverartarchive.org/release-group/rg-exact/front-500", best.artworkUrl)

        val monthOnly = parsed.first { it.id == "mb:rg-month" }
        assertNull(monthOnly.releaseDate)
        assertEquals(YearMonth.of(2027, 3), monthOnly.releaseYearMonth)
        assertNull(monthOnly.daysUntil(today))
        assertEquals(UpcomingReleaseKind.EP, monthOnly.kind)
    }

    @Test
    fun selectBestUpcoming_prefersAlbumOverSingleOnSameDate() {
        val date = LocalDate.of(2027, 2, 14)
        val single =
            UpcomingRelease(
                id = "s1",
                title = "Lead Single",
                artistName = "Artist",
                kind = UpcomingReleaseKind.SINGLE,
                releaseDate = date,
                releaseYearMonth = YearMonth.from(date),
                artworkUrl = null,
                trackCount = 1,
                externalUrl = null,
                source = UpcomingReleaseSource.APPLE_ITUNES,
            )
        val album =
            UpcomingRelease(
                id = "a1",
                title = "Full Album",
                artistName = "Artist",
                kind = UpcomingReleaseKind.ALBUM,
                releaseDate = date,
                releaseYearMonth = YearMonth.from(date),
                artworkUrl = null,
                trackCount = 11,
                externalUrl = null,
                source = UpcomingReleaseSource.APPLE_ITUNES,
            )

        val best = UpcomingReleaseParser.selectBestUpcoming(listOf(single, album), today)
        assertEquals("a1", best?.id)
    }

    @Test
    fun repository_fallsBackToMusicBrainzWhenItunesHasNoUpcoming() =
        runBlocking {
            val fakeHttp =
                object : CanvasHttp {
                    override suspend fun get(
                        url: String,
                        headers: Map<String, String>,
                    ): CanvasResponse =
                        when {
                            url.startsWith("https://itunes.apple.com/lookup") ->
                                CanvasResponse(200, """{"resultCount": 0, "results": []}""")

                            url.startsWith("https://musicbrainz.org/ws/2/artist/") ->
                                CanvasResponse(
                                    200,
                                    """{"artists": [{"id": "mbid-123", "name": "Fred again.."}]}""",
                                )

                            url.startsWith("https://musicbrainz.org/ws/2/release-group") ->
                                CanvasResponse(
                                    200,
                                    """
                                    {
                                      "release-groups": [
                                        {
                                          "id": "rg-42",
                                          "title": "Actual Life 4",
                                          "primary-type": "Album",
                                          "first-release-date": "2026-12-31"
                                        }
                                      ]
                                    }
                                    """.trimIndent(),
                                )

                            else -> CanvasResponse(404, null)
                        }

                    override suspend fun reachable(url: String): Boolean = false
                }

            val repo =
                ArtistUpcomingReleaseRepository(
                    http = fakeHttp,
                    todayProvider = { today },
                    clockMs = { 1_000L },
                )

            val result =
                repo.upcomingFor(
                    browseId = "UC_fred",
                    artistName = "Fred again..",
                    appleArtistId = 123456L,
                )

            assertNotNull(result)
            assertEquals("Actual Life 4", result!!.title)
            assertEquals(30L, result.daysUntil(today))
            assertEquals(UpcomingReleaseSource.MUSICBRAINZ, result.source)
            assertEquals(result, repo.cached("UC_fred"))
        }
}
