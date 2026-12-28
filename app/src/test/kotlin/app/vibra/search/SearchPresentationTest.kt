/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.search

import app.vibra.ui.components.MediaCardKind
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.PodcastItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.pages.SearchSummary
import moe.rukamori.archivetune.innertube.pages.SearchSummaryPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchPresentationTest {
    private val breshArtist =
        ArtistItem(
            id = "UC_bresh",
            title = "Bresh",
            thumbnail = "https://img/bresh.jpg",
            shuffleEndpoint = null,
            radioEndpoint = null,
        )

    private val forzaGenova =
        SongItem(
            id = "vid_forza",
            title = "Forza Genova",
            artists = listOf(Artist("Bresh", "UC_bresh")),
            duration = 210,
            thumbnail = "https://img/forza.jpg",
            explicit = false,
        )

    private val guastoDamore =
        SongItem(
            id = "vid_guasto",
            title = "Guasto d'amore",
            artists = listOf(Artist("Bresh", "UC_bresh")),
            duration = 195,
            thumbnail = "https://img/guasto.jpg",
            explicit = false,
        )

    private val ledZeppelinAlbum =
        AlbumItem(
            browseId = "MPRE_lz4",
            playlistId = "OLAK_lz4",
            title = "Led Zeppelin IV",
            artists = listOf(Artist("Led Zeppelin", "UC_lz")),
            year = 1971,
            thumbnail = "https://img/lz4.jpg",
            explicit = false,
        )

    private val playlist =
        PlaylistItem(
            id = "PL_genova",
            title = "Genova Indie",
            author = Artist("vibra", null),
            songCountText = "24 songs",
            thumbnail = "https://img/pl.jpg",
            playEndpoint = null,
            shuffleEndpoint = null,
            radioEndpoint = null,
        )

    private val podcast =
        PodcastItem(
            browseId = "POD_1",
            playlistId = null,
            title = "Bresh Podcast",
            author = null,
            thumbnail = "https://img/pod.jpg",
        )

    @Test
    fun `short incomplete prefix is not treated as a confident live top result`() {
        assertFalse(isConfidentLiveTopResult("b", breshArtist))
        assertFalse(isConfidentLiveTopResult("br", breshArtist))
        assertFalse(isConfidentLiveTopResult("bre", breshArtist))
    }

    @Test
    fun `exact match or strong prefix promotes to confident live top result`() {
        assertTrue(isConfidentLiveTopResult("bresh", breshArtist))
        assertTrue(isConfidentLiveTopResult("BRESH ", breshArtist))
        assertTrue(isConfidentLiveTopResult("forza gen", forzaGenova))
        assertTrue(isConfidentLiveTopResult("led", ledZeppelinAlbum))
        assertTrue(isConfidentLiveTopResult("led zepp", ledZeppelinAlbum))
    }

    @Test
    fun `unrelated candidate fails live top result confidence`() {
        assertFalse(isConfidentLiveTopResult("thasup", breshArtist))
        assertFalse(isConfidentLiveTopResult("guasto", ledZeppelinAlbum))
    }

    @Test
    fun `resolveTopResult ignores podcasts and respects live confidence flag`() {
        val pageWithPodcastFirst =
            SearchSummaryPage(
                summaries =
                    listOf(
                        SearchSummary(title = "Top results", items = listOf(podcast, breshArtist)),
                    ),
            )
        assertEquals(breshArtist, resolveTopResult("bresh", pageWithPodcastFirst, requireLiveConfidence = true))
        assertNull(resolveTopResult("bre", pageWithPodcastFirst, requireLiveConfidence = true))
        assertEquals(breshArtist, resolveTopResult("bre", pageWithPodcastFirst, requireLiveConfidence = false))
    }

    @Test
    fun `resolveSearchPresentationMode covers idle, typing without top result, and classic results`() {
        assertEquals(
            SearchPresentationMode.Idle,
            resolveSearchPresentationMode(query = "", isSubmitted = false, hasActiveCategoryFilter = false, liveTopResult = null),
        )
        assertEquals(
            SearchPresentationMode.TypingWithoutTopResult,
            resolveSearchPresentationMode(query = "bre", isSubmitted = false, hasActiveCategoryFilter = false, liveTopResult = null),
        )
        assertEquals(
            SearchPresentationMode.ClassicResults,
            resolveSearchPresentationMode(query = "bresh", isSubmitted = false, hasActiveCategoryFilter = false, liveTopResult = breshArtist),
        )
        assertEquals(
            SearchPresentationMode.ClassicResults,
            resolveSearchPresentationMode(query = "bre", isSubmitted = true, hasActiveCategoryFilter = false, liveTopResult = null),
        )
        assertEquals(
            SearchPresentationMode.ClassicResults,
            resolveSearchPresentationMode(query = "bre", isSubmitted = false, hasActiveCategoryFilter = true, liveTopResult = null),
        )
    }

    @Test
    fun `buildSearchOverview deduplicates top result from category lists`() {
        val summary =
            SearchSummaryPage(
                summaries =
                    listOf(
                        SearchSummary(title = "Top results", items = listOf(breshArtist, forzaGenova)),
                        SearchSummary(title = "Songs", items = listOf(forzaGenova, guastoDamore)),
                        SearchSummary(title = "Albums", items = listOf(ledZeppelinAlbum)),
                        SearchSummary(title = "Playlists", items = listOf(playlist)),
                    ),
            )
        val overview = buildSearchOverview(topResult = breshArtist, summaryPage = summary)
        assertEquals(breshArtist, overview.topResult)
        assertTrue(overview.artists.isEmpty())
        assertEquals(listOf(forzaGenova, guastoDamore), overview.songs)
        assertEquals(listOf(ledZeppelinAlbum), overview.albums)
        assertEquals(listOf(playlist), overview.playlists)
    }

    @Test
    fun `normalizeQuery and live top result handle diacritics, symbols, and punctuation`() {
        assertEquals("beyonce", normalizeQuery("Beyoncé"))
        assertEquals("maneskin", normalizeQuery("Måneskin"))
        assertEquals("asap", normalizeQuery("A\$AP"))
        assertEquals("ac dc", normalizeQuery("AC/DC"))

        val beyonce = ArtistItem("UC_bey", "Beyoncé", "https://img/bey.jpg", shuffleEndpoint = null, radioEndpoint = null)
        val maneskin = ArtistItem("UC_man", "Måneskin", "https://img/man.jpg", shuffleEndpoint = null, radioEndpoint = null)
        val asapRocky = ArtistItem("UC_asap", "A\$AP Rocky", "https://img/asap.jpg", shuffleEndpoint = null, radioEndpoint = null)
        val acdc = ArtistItem("UC_acdc", "AC/DC", "https://img/acdc.jpg", shuffleEndpoint = null, radioEndpoint = null)

        assertTrue(isConfidentLiveTopResult("beyonce", beyonce))
        assertTrue(isConfidentLiveTopResult("maneskin", maneskin))
        assertTrue(isConfidentLiveTopResult("asap", asapRocky))
        assertTrue(isConfidentLiveTopResult("asap rocky", asapRocky))
        assertTrue(isConfidentLiveTopResult("acdc", acdc))
        assertTrue(isConfidentLiveTopResult("ac/dc", acdc))
    }

    @Test
    fun `buildTypingQuickMatches prioritizes top result from summaryItems ahead of recommendedItems`() {
        val rec1 = SongItem("r1", "Rec 1", emptyList(), thumbnail = "https://img/r1.jpg")
        val rec2 = SongItem("r2", "Rec 2", emptyList(), thumbnail = "https://img/r2.jpg")
        val rec3 = SongItem("r3", "Rec 3", emptyList(), thumbnail = "https://img/r3.jpg")
        val rec4 = SongItem("r4", "Rec 4", emptyList(), thumbnail = "https://img/r4.jpg")

        val matches =
            buildTypingQuickMatches(
                recommendedItems = listOf(rec1, rec2, rec3, rec4),
                summaryItems = listOf(breshArtist, forzaGenova),
                limit = 4,
            )
        assertEquals(listOf(breshArtist, rec1, rec2, rec3), matches)

        val dedupedMatches =
            buildTypingQuickMatches(
                recommendedItems = listOf(guastoDamore, podcast, breshArtist),
                summaryItems = listOf(breshArtist, forzaGenova, ledZeppelinAlbum, playlist),
                limit = 4,
            )
        assertEquals(listOf(breshArtist, guastoDamore, forzaGenova, ledZeppelinAlbum), dedupedMatches)
    }

    @Test
    fun `formatSearchSubtitle omits separator when detail is blank`() {
        assertEquals("Artist", formatSearchSubtitle("Artist", null))
        assertEquals("Artist", formatSearchSubtitle("Artist", "   "))
        assertEquals("Song · Bresh", formatSearchSubtitle("Song", "Bresh"))
        assertEquals("Album · Led Zeppelin", formatSearchSubtitle("Album", "Led Zeppelin"))
    }

    @Test
    fun `RecentSearchMediaCodec upsert and remove deduplicate and preserve ordering`() {
        val artist = RecentSearchMediaItem("UC_1", MediaCardKind.Artist, "thasup", "", "https://a", null, 1L)
        val song = RecentSearchMediaItem("S_1", MediaCardKind.Song, "Forza Genova", "Bresh", "https://s", null, 2L)
        val album = RecentSearchMediaItem("A_1", MediaCardKind.Album, "Led Zeppelin IV", "Led Zeppelin", "https://al", "PL", 3L)

        var list = RecentSearchMediaCodec.upsert(emptyList(), artist)
        list = RecentSearchMediaCodec.upsert(list, song)
        list = RecentSearchMediaCodec.upsert(list, album)
        assertEquals(listOf(album, song, artist), list)

        // Re-inserting artist moves it to the top without duplicating
        val refreshedArtist = artist.copy(timestampMs = 10L)
        list = RecentSearchMediaCodec.upsert(list, refreshedArtist)
        assertEquals(listOf(refreshedArtist, album, song), list)

        list = RecentSearchMediaCodec.remove(list, MediaCardKind.Album, "A_1")
        assertEquals(listOf(refreshedArtist, song), list)

        assertNotNull(breshArtist.toRecentSearchMediaItem())
        assertNull(podcast.toRecentSearchMediaItem())
    }
}
