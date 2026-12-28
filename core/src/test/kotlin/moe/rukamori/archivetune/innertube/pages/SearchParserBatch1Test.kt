/*
 * Vibra (2026) — Batch 1 unit tests for resilient InnerTube search parsing.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package moe.rukamori.archivetune.innertube.pages

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.BrowseEndpoint
import moe.rukamori.archivetune.innertube.models.BrowseEndpoint.BrowseEndpointContextSupportedConfigs
import moe.rukamori.archivetune.innertube.models.BrowseEndpoint.BrowseEndpointContextSupportedConfigs.BrowseEndpointContextMusicConfig
import moe.rukamori.archivetune.innertube.models.Button
import moe.rukamori.archivetune.innertube.models.Icon
import moe.rukamori.archivetune.innertube.models.MusicCardShelfRenderer
import moe.rukamori.archivetune.innertube.models.MusicResponsiveListItemRenderer
import moe.rukamori.archivetune.innertube.models.NavigationEndpoint
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.Run
import moe.rukamori.archivetune.innertube.models.Runs
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.Thumbnail
import moe.rukamori.archivetune.innertube.models.ThumbnailRenderer
import moe.rukamori.archivetune.innertube.models.Thumbnails
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import moe.rukamori.archivetune.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs
import moe.rukamori.archivetune.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig
import moe.rukamori.archivetune.innertube.models.clean
import moe.rukamori.archivetune.innertube.models.response.GetSearchSuggestionsResponse
import moe.rukamori.archivetune.innertube.models.response.SearchResponse
import moe.rukamori.archivetune.innertube.models.toArtists
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchParserBatch1Test {
    @OptIn(ExperimentalSerializationApi::class)
    private val json =
        Json {
            ignoreUnknownKeys = true
            explicitNulls = false
            encodeDefaults = true
        }

    private fun browseEndpoint(
        browseId: String,
        pageType: String,
    ) = BrowseEndpoint(
        browseId = browseId,
        browseEndpointContextSupportedConfigs =
            BrowseEndpointContextSupportedConfigs(
                browseEndpointContextMusicConfig = BrowseEndpointContextMusicConfig(pageType = pageType),
            ),
    )

    private fun staticThumbnail(url: String = "https://img.example/thumb.jpg") =
        ThumbnailRenderer(
            musicThumbnailRenderer =
                ThumbnailRenderer.MusicThumbnailRenderer(
                    thumbnail = Thumbnails(listOf(Thumbnail(url = url, width = 544, height = 544))),
                    thumbnailCrop = null,
                    thumbnailScale = null,
                ),
        )

    private fun animatedThumbnail(backupUrl: String = "https://img.example/backup.jpg") =
        ThumbnailRenderer(
            musicThumbnailRenderer = null,
            musicAnimatedThumbnailRenderer =
                ThumbnailRenderer.MusicAnimatedThumbnailRenderer(
                    animatedThumbnail = Thumbnails(listOf(Thumbnail(url = "https://img.example/anim.webp", width = 544, height = 544))),
                    backupRenderer =
                        ThumbnailRenderer.MusicThumbnailRenderer(
                            thumbnail = Thumbnails(listOf(Thumbnail(url = backupUrl, width = 544, height = 544))),
                            thumbnailCrop = null,
                            thumbnailScale = null,
                        ),
                ),
        )

    private fun flexColumn(vararg runs: Run) =
        MusicResponsiveListItemRenderer.FlexColumn(
            musicResponsiveListItemFlexColumnRenderer =
                MusicResponsiveListItemRenderer.FlexColumn.MusicResponsiveListItemFlexColumnRenderer(
                    text = Runs(runs.toList()),
                ),
        )

    // ── S-01: SearchSummaryPage.fromMusicCardShelfRenderer ─────────────────────────

    @Test
    fun `top result artist without shuffle or mix buttons is preserved and joins multi-run title`() {
        val renderer =
            MusicCardShelfRenderer(
                title = Runs(listOf(Run("A"), Run("\$AP "), Run("Rocky"))),
                subtitle = Runs(listOf(Run("Artist"), Run(" • "), Run("30M monthly listeners"))),
                thumbnail = animatedThumbnail("https://img.example/asap.jpg"),
                header = null,
                contents = null,
                buttons = emptyList(),
                onTap = NavigationEndpoint(browseEndpoint = browseEndpoint("UC_asap", BrowseEndpointContextMusicConfig.MUSIC_PAGE_TYPE_ARTIST)),
                subtitleBadges = null,
            )

        val item = SearchSummaryPage.fromMusicCardShelfRenderer(renderer) as? ArtistItem
        assertNotNull(item)
        assertEquals("UC_asap", item?.id)
        assertEquals("A\$AP Rocky", item?.title)
        assertEquals("https://img.example/asap.jpg", item?.thumbnail)
        assertNull(item?.shuffleEndpoint)
        assertNull(item?.radioEndpoint)
    }

    @Test
    fun `top result artist reads endpoints from navigationEndpoint as well as command`() {
        val shuffleEp = WatchEndpoint(playlistId = "RDAMPL_shuffle")
        val radioEp = WatchEndpoint(playlistId = "RDAMPL_radio")
        val renderer =
            MusicCardShelfRenderer(
                title = Runs(listOf(Run("Bresh"))),
                subtitle = Runs(listOf(Run("Artist"))),
                thumbnail = staticThumbnail(),
                buttons =
                    listOf(
                        Button(buttonRenderer = null), // e.g. toggleButtonRenderer ignored safely
                        Button(
                            buttonRenderer =
                                Button.ButtonRenderer(
                                    icon = Icon("MUSIC_SHUFFLE"),
                                    navigationEndpoint = NavigationEndpoint(watchPlaylistEndpoint = shuffleEp),
                                ),
                        ),
                        Button(
                            buttonRenderer =
                                Button.ButtonRenderer(
                                    icon = Icon("MIX"),
                                    command = NavigationEndpoint(watchPlaylistEndpoint = radioEp),
                                ),
                        ),
                    ),
                onTap = NavigationEndpoint(browseEndpoint = browseEndpoint("UC_bresh", BrowseEndpointContextMusicConfig.MUSIC_PAGE_TYPE_ARTIST)),
            )

        val item = SearchSummaryPage.fromMusicCardShelfRenderer(renderer) as? ArtistItem
        assertNotNull(item)
        assertEquals(shuffleEp, item?.shuffleEndpoint)
        assertEquals(radioEp, item?.radioEndpoint)
    }

    @Test
    fun `top result album falls back to derived playlistId when buttons have no watch endpoint`() {
        val renderer =
            MusicCardShelfRenderer(
                title = Runs(listOf(Run("Oro "), Run("Blu"))),
                subtitle = Runs(listOf(Run("Album"), Run(" • "), Run("Bresh"), Run(" • "), Run("2022"))),
                thumbnail = animatedThumbnail("https://img.example/oroblu.jpg"),
                buttons = listOf(Button(buttonRenderer = Button.ButtonRenderer(icon = Icon("BOOKMARK")))),
                onTap = NavigationEndpoint(browseEndpoint = browseEndpoint("MPREb_abc123", BrowseEndpointContextMusicConfig.MUSIC_PAGE_TYPE_ALBUM)),
            )

        val item = SearchSummaryPage.fromMusicCardShelfRenderer(renderer) as? AlbumItem
        assertNotNull(item)
        assertEquals("MPREb_abc123", item?.browseId)
        assertEquals("OLAK5uy_abc123", item?.playlistId)
        assertEquals("Oro Blu", item?.title)
        assertEquals(listOf("Bresh"), item?.artists?.map { it.name })
        assertEquals(2022, item?.year)
        assertEquals("https://img.example/oroblu.jpg", item?.thumbnail)
    }

    @Test
    fun `top result playlist reads real title instead of header Top result and tolerates missing buttons`() {
        val renderer =
            MusicCardShelfRenderer(
                title = Runs(listOf(Run("Indie Italia 2026"))),
                subtitle = Runs(listOf(Run("Playlist"), Run(" • "), Run("YouTube Music"))),
                thumbnail = staticThumbnail("https://img.example/pl.jpg"),
                header =
                    MusicCardShelfRenderer.Header(
                        musicCardShelfHeaderBasicRenderer =
                            MusicCardShelfRenderer.Header.MusicCardShelfHeaderBasicRenderer(
                                title = Runs(listOf(Run("Top result"))),
                            ),
                    ),
                buttons = emptyList(),
                onTap = NavigationEndpoint(browseEndpoint = browseEndpoint("VLRDCLAK_indie", BrowseEndpointContextMusicConfig.MUSIC_PAGE_TYPE_PLAYLIST)),
            )

        val item = SearchSummaryPage.fromMusicCardShelfRenderer(renderer) as? PlaylistItem
        assertNotNull(item)
        assertEquals("RDCLAK_indie", item?.id)
        assertEquals("Indie Italia 2026", item?.title)
        assertEquals("YouTube Music", item?.author?.name)
        assertNull(item?.playEndpoint)
        assertNull(item?.shuffleEndpoint)
    }

    // ── S-02: Schema drift JSON deserialization ────────────────────────────────────

    @Test
    fun `SearchResponse and GetSearchSuggestionsResponse survive missing volatile fields`() {
        val searchPayload =
            """
            {
              "contents": {
                "tabbedSearchResultsRenderer": {
                  "tabs": [
                    {
                      "tabRenderer": {
                        "content": {
                          "sectionListRenderer": {
                            "contents": [
                              {
                                "musicCardShelfRenderer": {
                                  "title": { "runs": [ { "text": "No Buttons Artist" } ] },
                                  "buttons": [ { "toggleButtonRenderer": { "isToggled": false } } ],
                                  "onTap": {
                                    "browseEndpoint": {
                                      "browseId": "UC_drift",
                                      "browseEndpointContextSupportedConfigs": {
                                        "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" }
                                      }
                                    }
                                  }
                                }
                              }
                            ]
                          }
                        }
                      }
                    }
                  ]
                }
              }
            }
            """.trimIndent()

        val parsed = json.decodeFromString<SearchResponse>(searchPayload)
        val card =
            parsed.contents
                ?.tabbedSearchResultsRenderer
                ?.tabs
                ?.firstOrNull()
                ?.tabRenderer
                ?.content
                ?.sectionListRenderer
                ?.contents
                ?.firstOrNull()
                ?.musicCardShelfRenderer
        assertNotNull(card)
        val topItem = SearchSummaryPage.fromMusicCardShelfRenderer(card!!) as? ArtistItem
        assertEquals("No Buttons Artist", topItem?.title)

        val suggestionsPayload = """{"contents": [{}]}"""
        val parsedSuggestions = json.decodeFromString<GetSearchSuggestionsResponse>(suggestionsPayload)
        assertEquals(1, parsedSuggestions.contents?.size)
        assertNull(parsedSuggestions.contents?.first()?.searchSuggestionsSectionRenderer)
    }

    // ── S-04: SearchSuggestionPage, Runs.toArtists, USER_CHANNEL ───────────────────

    @Test
    fun `SearchSuggestionPage keeps SongItem when 3rd flexColumn has no browseId`() {
        val renderer =
            MusicResponsiveListItemRenderer(
                flexColumns =
                    listOf(
                        flexColumn(Run("Bohemian "), Run("Rhapsody")),
                        flexColumn(Run("Song"), Run(" • "), Run("Queen")),
                        flexColumn(Run("A Night at the Opera")), // no navigationEndpoint / browseId!
                    ),
                thumbnail = staticThumbnail(),
                playlistItemData = MusicResponsiveListItemRenderer.PlaylistItemData(videoId = "fJ9rUzIMcZQ"),
            )

        val item = SearchSuggestionPage.fromMusicResponsiveListItemRenderer(renderer) as? SongItem
        assertNotNull("Song suggestion must not be dropped when 3rd column lacks browseId", item)
        assertEquals("fJ9rUzIMcZQ", item?.id)
        assertEquals("Bohemian Rhapsody", item?.title)
        assertEquals(listOf("Queen"), item?.artists?.map { it.name })
        assertNull(item?.album)
    }

    @Test
    fun `SearchSuggestionPage parses AlbumItem without MUSIC_SHUFFLE menu and parses PlaylistItem`() {
        val albumRenderer =
            MusicResponsiveListItemRenderer(
                flexColumns =
                    listOf(
                        flexColumn(Run("Currents")),
                        flexColumn(Run("Album"), Run(" • "), Run("Tame Impala"), Run(" • "), Run("2015")),
                    ),
                thumbnail = staticThumbnail(),
                menu = null,
                navigationEndpoint = NavigationEndpoint(browseEndpoint = browseEndpoint("MPREb_curr", BrowseEndpointContextMusicConfig.MUSIC_PAGE_TYPE_ALBUM)),
            )
        val album = SearchSuggestionPage.fromMusicResponsiveListItemRenderer(albumRenderer) as? AlbumItem
        assertNotNull(album)
        assertEquals("OLAK5uy_curr", album?.playlistId)
        assertEquals(listOf("Tame Impala"), album?.artists?.map { it.name })
        assertEquals(2015, album?.year)

        val playlistRenderer =
            MusicResponsiveListItemRenderer(
                flexColumns =
                    listOf(
                        flexColumn(Run("Late Night Vibes")),
                        flexColumn(Run("Playlist"), Run(" • "), Run("Vibra Curated"), Run(" • "), Run("50 songs")),
                    ),
                thumbnail = staticThumbnail(),
                navigationEndpoint = NavigationEndpoint(browseEndpoint = browseEndpoint("VLPL_late", BrowseEndpointContextMusicConfig.MUSIC_PAGE_TYPE_PLAYLIST)),
            )
        val playlist = SearchSuggestionPage.fromMusicResponsiveListItemRenderer(playlistRenderer) as? PlaylistItem
        assertNotNull(playlist)
        assertEquals("PL_late", playlist?.id)
        assertEquals("Late Night Vibes", playlist?.title)
        assertEquals("Vibra Curated", playlist?.author?.name)
    }

    @Test
    fun `Runs toArtists keeps unlinked artists while filtering durations, views, years, and type labels`() {
        val unlinkedOnly =
            listOf(
                Run("Song"),
                Run(" • "),
                Run("Tame Impala"),
                Run(" • "),
                Run("12M views"),
                Run(" • "),
                Run("3:55"),
            )
        assertEquals(listOf("Tame Impala"), unlinkedOnly.toArtists().map { it.name })

        val onlyNoise = listOf(Run("Video"), Run(" • "), Run("4:12"), Run(" • "), Run("2024"), Run(" • "), Run("1.4K visualizzazioni"))
        assertTrue(onlyNoise.toArtists().isEmpty())

        val cleanedWithPrefix = listOf(listOf(Run("Song")), listOf(Run("Tame Impala")), listOf(Run("3:55"))).clean()
        assertEquals(listOf("Tame Impala", "3:55"), cleanedWithPrefix.map { it.first().text })

        val cleanedWithoutPrefix = listOf(listOf(Run("Tame Impala")), listOf(Run("3:55"))).clean()
        assertEquals(listOf("Tame Impala", "3:55"), cleanedWithoutPrefix.map { it.first().text })

        // Non-EN/IT localized media type prefix must NOT shadow a linked artist in a subsequent group.
        val localizedSongRenderer =
            MusicResponsiveListItemRenderer(
                flexColumns =
                    listOf(
                        flexColumn(Run("Tití Me Preguntó")),
                        flexColumn(
                            Run("Canción"),
                            Run(" • "),
                            Run(
                                "Bad Bunny",
                                NavigationEndpoint(
                                    browseEndpoint = browseEndpoint("UC_badbunny", BrowseEndpointContextMusicConfig.MUSIC_PAGE_TYPE_ARTIST),
                                ),
                            ),
                            Run(" • "),
                            Run("4:03"),
                        ),
                    ),
                thumbnail = staticThumbnail(),
                playlistItemData = MusicResponsiveListItemRenderer.PlaylistItemData(videoId = "Cr8K88UcO0s"),
            )
        val parsedLocalized = SearchPage.toYTItem(localizedSongRenderer) as? SongItem
        assertEquals(listOf("Bad Bunny"), parsedLocalized?.artists?.map { it.name })
        assertEquals(listOf("UC_badbunny"), parsedLocalized?.artists?.map { it.id })
    }

    @Test
    fun `MusicResponsiveListItemRenderer recognizes USER_CHANNEL as Artist and does not misclassify empty renderer as Song`() {
        val channelRenderer =
            MusicResponsiveListItemRenderer(
                flexColumns = listOf(flexColumn(Run("LoFi Channel"))),
                thumbnail = staticThumbnail(),
                navigationEndpoint =
                    NavigationEndpoint(
                        browseEndpoint = browseEndpoint("UC_lofi", BrowseEndpointContextMusicConfig.MUSIC_PAGE_TYPE_USER_CHANNEL),
                    ),
            )
        assertTrue(channelRenderer.isArtist)
        assertFalse(channelRenderer.isSong)
        val parsed = SearchPage.toYTItem(channelRenderer) as? ArtistItem
        assertEquals("UC_lofi", parsed?.id)
        assertEquals("LoFi Channel", parsed?.title)

        val emptyRenderer = MusicResponsiveListItemRenderer(flexColumns = listOf(flexColumn(Run("Header"))))
        assertFalse(emptyRenderer.isSong)
    }

    // ── S-08: filterVideo preserves sole primary Top Result ────────────────────────

    @Test
    fun `SearchSummaryPage filterVideo preserves primary Top Result OMV while filtering OMV in other shelves`() {
        val omvEndpoint =
            WatchEndpoint(
                videoId = "vid_omv",
                watchEndpointMusicSupportedConfigs =
                    WatchEndpointMusicSupportedConfigs(
                        WatchEndpointMusicConfig(musicVideoType = WatchEndpointMusicConfig.MUSIC_VIDEO_TYPE_OMV),
                    ),
            )
        val atvEndpoint =
            WatchEndpoint(
                videoId = "vid_atv",
                watchEndpointMusicSupportedConfigs =
                    WatchEndpointMusicSupportedConfigs(
                        WatchEndpointMusicConfig(musicVideoType = WatchEndpointMusicConfig.MUSIC_VIDEO_TYPE_ATV),
                    ),
            )
        val omvSong = SongItem(id = "vid_omv", title = "Official MV Track", artists = emptyList(), thumbnail = "https://img/1.jpg", endpoint = omvEndpoint)
        val atvSong = SongItem(id = "vid_atv", title = "Audio Track", artists = emptyList(), thumbnail = "https://img/2.jpg", endpoint = atvEndpoint)

        val page =
            SearchSummaryPage(
                summaries =
                    listOf(
                        SearchSummary(title = "Top results", items = listOf(omvSong)),
                        SearchSummary(title = "Songs", items = listOf(omvSong, atvSong)),
                    ),
            )

        val filtered = page.filterVideo(enabled = true)
        assertEquals(listOf(omvSong), filtered.summaries.first { it.title == "Top results" }.items)
        assertEquals(listOf(atvSong), filtered.summaries.first { it.title == "Songs" }.items)
    }
}
