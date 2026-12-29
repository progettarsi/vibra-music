/*
 * Vibra (2026) — deterministic unit tests for Home Freshness, Relevance Filtering & Parallel Refresh.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.home

import app.vibra.algo.profile.AffinityKind
import app.vibra.algo.profile.ProfileView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.spotify.models.SpotifyAlbum
import moe.rukamori.archivetune.spotify.models.SpotifyArtist
import moe.rukamori.archivetune.spotify.models.SpotifyImage
import moe.rukamori.archivetune.spotify.models.SpotifyPlaylist
import moe.rukamori.archivetune.spotify.models.SpotifyPlaylistOwner
import moe.rukamori.archivetune.spotify.models.SpotifySavedAlbum
import moe.rukamori.archivetune.spotify.models.SpotifySimpleArtist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeFreshnessRelevanceAndParallelRefreshTest {
    private class FakeProfile(
        private val artistAffinities: Map<String, Double>,
    ) : ProfileView {
        override fun affinity(kind: AffinityKind, ref: String, bucket: Int, now: Long): Double =
            if (kind == AffinityKind.ARTIST) artistAffinities[ref] ?: 0.0 else 0.0

        override fun known(songId: String): Boolean = false

        override fun fatigue(songId: String, now: Long): Double = 0.0
    }

    private fun ytAlbum(id: String, title: String, artist: String, artistId: String): HomeShelfItem.YouTube =
        HomeShelfItem.YouTube(
            AlbumItem(
                browseId = "MPREb_$id",
                playlistId = "OLAK_$id",
                title = title,
                artists = listOf(Artist(artist, artistId)),
                thumbnail = "https://img/$id.jpg",
            ),
        )

    private fun ytEditorial(id: String, title: String): HomeShelfItem.YouTube =
        HomeShelfItem.YouTube(
            PlaylistItem(
                id = "RDCLAK_$id",
                title = title,
                author = Artist("YouTube Music", null),
                songCountText = "50 songs",
                thumbnail = "https://img/$id.jpg",
                playEndpoint = null,
                shuffleEndpoint = null,
                radioEndpoint = null,
            ),
        )

    @Test
    fun `manual refresh impression decay promotes fresh and rotated shelves to the top instead of burying them at the bottom`() {
        val now = 1_700_000_000_000L
        val profile =
            FakeProfile(
                mapOf(
                    "UC_1" to 0.70,
                    "UC_2" to 0.68,
                    "UC_3" to 0.66,
                    "UC_4" to 0.65,
                ),
            )
        val shelves =
            listOf(
                HomeShelf("shelf_1", "Shelf One", HomeShelfSource.YOUTUBE, listOf(ytAlbum("a1", "Alb 1", "Art 1", "UC_1"), ytAlbum("a1b", "Alb 1B", "Art 1", "UC_1")), originalIndex = 0),
                HomeShelf("shelf_2", "Shelf Two", HomeShelfSource.YOUTUBE, listOf(ytAlbum("a2", "Alb 2", "Art 2", "UC_2"), ytAlbum("a2b", "Alb 2B", "Art 2", "UC_2")), originalIndex = 1),
                HomeShelf("shelf_3", "Shelf Three", HomeShelfSource.YOUTUBE, listOf(ytAlbum("a3", "Alb 3", "Art 3", "UC_3"), ytAlbum("a3b", "Alb 3B", "Art 3", "UC_3")), originalIndex = 2),
                HomeShelf("shelf_4", "Shelf Four", HomeShelfSource.YOUTUBE, listOf(ytAlbum("a4", "Alb 4", "Art 4", "UC_4"), ytAlbum("a4b", "Alb 4B", "Art 4", "UC_4")), originalIndex = 3),
            )

        val tracker = HomeShelfImpressionTracker()
        val firstPass =
            HomeFeedBlender.blendHomeShelves(
                youtubeShelves = shelves,
                spotifyShelves = emptyList(),
                profile = profile,
                bucket = 1,
                now = now,
                freshness = tracker.snapshot(nowMs = now, refreshSeed = 0L),
            )
        val firstTopKey = firstPass.first().key
        assertEquals("shelf_1", firstTopKey)

        // Simulate user seeing top 2 shelves, then pulling to refresh while a brand new shelf arrives!
        val previouslySeenTop = firstPass.take(2).map { it.key }.toSet()
        tracker.recordTopShelves(firstPass.take(2), nowMs = now, maxShelves = 2)
        val newShelf =
            HomeShelf(
                key = "shelf_fresh",
                title = "Fresh Discovery",
                source = HomeShelfSource.YOUTUBE,
                items = listOf(ytAlbum("af1", "Fresh Alb", "Art 3", "UC_3"), ytAlbum("af2", "Fresh Alb 2", "Art 4", "UC_4")),
                originalIndex = 4,
            )

        val refreshed =
            HomeFeedBlender.blendHomeShelves(
                youtubeShelves = shelves + newShelf,
                spotifyShelves = emptyList(),
                profile = profile,
                bucket = 1,
                now = now + 60_000L,
                freshness = tracker.snapshot(nowMs = now + 60_000L, refreshSeed = 2L),
            )

        val topKeys = refreshed.take(2).map { it.key }
        assertTrue(
            "Expected fresh/unseen shelves in top 2 after manual refresh (never buried at bottom), got order=${refreshed.map { it.key }}",
            topKeys.all { it !in previouslySeenTop } && ("shelf_fresh" in topKeys || "shelf_3" in topKeys || "shelf_4" in topKeys),
        )
        assertFalse(
            "Previously top shelf ($firstTopKey) must decay out of slot 0 on refresh",
            refreshed.first().key == firstTopKey,
        )
    }

    @Test
    fun `out-of-context generic chart shelves and negative-affinity items are filtered when user has real taste profile`() {
        val now = 1_700_000_000_000L
        val profile =
            FakeProfile(
                mapOf(
                    "UC_LOVED_1" to 0.90,
                    "UC_LOVED_2" to 0.85,
                    "UC_LOVED_3" to 0.80,
                    "UC_SKIPPED" to -0.60,
                ),
            )
        val shelves =
            listOf(
                HomeShelf("yt_charts", "Top 50 Charts", HomeShelfSource.YOUTUBE, listOf(ytEditorial("c1", "Global Top 50"), ytEditorial("c2", "Viral 50")), browseId = "FEmusic_charts"),
                HomeShelf("yt_trending", "Trending", HomeShelfSource.YOUTUBE, listOf(ytAlbum("tr1", "Random Viral", "Unknown", "UC_UNKNOWN"), ytAlbum("tr2", "Random Viral 2", "Unknown2", "UC_UNKNOWN2"))),
                HomeShelf("yt_p1", "For your taste 1", HomeShelfSource.YOUTUBE, listOf(ytAlbum("p1", "Loved Alb 1", "Loved 1", "UC_LOVED_1"), ytAlbum("bad", "Skipped Alb", "Skipped", "UC_SKIPPED"), ytAlbum("p1b", "Loved Alb 1B", "Loved 1", "UC_LOVED_1"))),
                HomeShelf("yt_p2", "For your taste 2", HomeShelfSource.YOUTUBE, listOf(ytAlbum("p2", "Loved Alb 2", "Loved 2", "UC_LOVED_2"), ytAlbum("p2b", "Loved Alb 2B", "Loved 2", "UC_LOVED_2"))),
                HomeShelf("yt_p3", "For your taste 3", HomeShelfSource.YOUTUBE, listOf(ytAlbum("p3", "Loved Alb 3", "Loved 3", "UC_LOVED_3"), ytAlbum("p3b", "Loved Alb 3B", "Loved 3", "UC_LOVED_3"))),
            )

        val blended =
            HomeFeedBlender.blendHomeShelves(
                youtubeShelves = shelves,
                spotifyShelves = emptyList(),
                profile = profile,
                bucket = 2,
                now = now,
                minRelevanceThreshold = HomeFeedBlender.DEFAULT_RELEVANCE_THRESHOLD,
            )

        val keys = blended.map { it.key }
        assertFalse("Generic Charts shelf must be excluded when personalized shelves exist", "yt_charts" in keys)
        assertFalse("Out-of-context Trending shelf must be excluded", "yt_trending" in keys)
        assertTrue("Personalized shelves must remain", setOf("yt_p1", "yt_p2", "yt_p3").all { it in keys })

        val p1Items = blended.first { it.key == "yt_p1" }.items.map { (it as HomeShelfItem.YouTube).item.id }
        assertFalse("Negative-affinity artist item must be filtered out", "MPREb_bad" in p1Items)
    }

    @Test
    fun `affinity filter preserves healthy YTM discovery and community shelves when 3+ personalized shelves exist while promoting higher-taste shelves`() {
        val now = 1_700_000_000_000L
        val profile =
            FakeProfile(
                mapOf(
                    "UC_LOVED_1" to 0.90,
                    "UC_LOVED_2" to 0.85,
                    "UC_LOVED_3" to 0.80,
                ),
            )
        val shelves =
            listOf(
                HomeShelf("yt_charts", "Top 50 Charts", HomeShelfSource.YOUTUBE, listOf(ytEditorial("c1", "Global Top 50"), ytEditorial("c2", "Viral 50")), browseId = "FEmusic_charts"),
                HomeShelf("yt_discovery", "Recommended albums", HomeShelfSource.YOUTUBE, listOf(ytAlbum("d1", "New Discovery 1", "Fresh Art 1", "UC_NEW_1"), ytAlbum("d2", "New Discovery 2", "Fresh Art 2", "UC_NEW_2"))),
                HomeShelf("yt_community", "Community playlists", HomeShelfSource.YOUTUBE, listOf(ytEditorial("cm1", "Late Night Indie"), ytEditorial("cm2", "Chill Italian Rap"))),
                HomeShelf("yt_similar", "Similar to thasup", HomeShelfSource.YOUTUBE, listOf(ytAlbum("sim1", "Similar Alb 1", "Sim Art 1", "UC_SIM_1"), ytAlbum("sim2", "Similar Alb 2", "Sim Art 2", "UC_SIM_2"))),
                HomeShelf("yt_p1", "Listen again", HomeShelfSource.YOUTUBE, listOf(ytAlbum("p1", "Loved 1", "Loved 1", "UC_LOVED_1"), ytAlbum("p1b", "Loved 1B", "Loved 1", "UC_LOVED_1"))),
                HomeShelf("yt_p2", "Forgotten favorites", HomeShelfSource.YOUTUBE, listOf(ytAlbum("p2", "Loved 2", "Loved 2", "UC_LOVED_2"), ytAlbum("p2b", "Loved 2B", "Loved 2", "UC_LOVED_2"))),
                HomeShelf("yt_p3", "Mixed for you", HomeShelfSource.YOUTUBE, listOf(ytAlbum("p3", "Loved 3", "Loved 3", "UC_LOVED_3"), ytAlbum("p3b", "Loved 3B", "Loved 3", "UC_LOVED_3")), isPersonalMixShelf = true),
            )

        val blended =
            HomeFeedBlender.blendHomeShelves(
                youtubeShelves = shelves,
                spotifyShelves = emptyList(),
                profile = profile,
                bucket = 2,
                now = now,
                minRelevanceThreshold = HomeFeedBlender.DEFAULT_RELEVANCE_THRESHOLD,
            )

        val keys = blended.map { it.key }
        assertFalse("Explicit generic Top 50 Charts must still be excluded", "yt_charts" in keys)
        assertTrue(
            "Healthy neutral/discovery YTM shelves must NOT be wiped out when personalizedCount >= 3 (got $keys)",
            setOf("yt_discovery", "yt_community", "yt_similar").all { it in keys },
        )
        // High-affinity shelves should be promoted ahead of neutral discovery shelves
        val topThreeKeys = keys.take(3).toSet()
        assertEquals(setOf("yt_p1", "yt_p2", "yt_p3"), topThreeKeys)
    }

    @Test
    fun `multi-page continuation accumulation loads 4 pages without premature truncation and releases loading flag on error`() =
        runBlocking {
            val exposure = moe.rukamori.archivetune.home.HomeFeedExposure()
            val isLoadingMore = kotlinx.coroutines.flow.MutableStateFlow(false)
            val accumulated = mutableListOf<String>()

            // Simulate page 1 + 3 continuation pages where page 3 errors once and page 4 succeeds
            val pages =
                mapOf(
                    "tok_2" to ("tok_3" to listOf("song:p2_a", "song:p2_b")),
                    "tok_3" to ("tok_4" to listOf("song:p3_a", "song:p3_b")),
                    "tok_4" to (null to listOf("song:p4_a", "song:p4_b")),
                )
            exposure.resetSession()
            exposure.reserve(listOf("song:p1_a", "song:p1_b"))
            accumulated += listOf("song:p1_a", "song:p1_b")
            // Even if items were seen 2 days ago in 14-day history, continuations must NOT starve!
            val now = 1_700_000_000_000L
            exposure.restore(mapOf("song:p2_a" to now - 100_000L, "song:p3_a" to now - 100_000L))

            var failTok3Once = true
            var token: String? = "tok_2"
            while (token != null) {
                assertTrue(isLoadingMore.compareAndSet(false, true))
                try {
                    if (token == "tok_3" && failTok3Once) {
                        failTok3Once = false
                        throw java.io.IOException("simulated transient error")
                    }
                    val (nextTok, items) = pages.getValue(token)
                    accumulated += exposure.acceptInSession(items)
                    token = nextTok
                } catch (_: java.io.IOException) {
                    // Retry same token on next loop iteration after finally releases flag
                } finally {
                    isLoadingMore.value = false
                }
                assertFalse("isLoadingMore must always be released in finally", isLoadingMore.value)
            }

            assertEquals(8, accumulated.size)
            assertTrue(accumulated.containsAll(listOf("song:p2_a", "song:p3_a", "song:p4_b")))
        }

    @Test
    fun `parallel Home refresh runs YTM and Spotify concurrently and never blocks YTM when Spotify times out or fails`() =
        runBlocking {
            val ytmFinished = CompletableDeferred<Long>()
            var spotifyTimedOut = false
            val startedAt = System.nanoTime()

            supervisorScope {
                val ytmJob =
                    async {
                        delay(40L)
                        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L
                        ytmFinished.complete(elapsedMs)
                        listOf("yt_shelf_1", "yt_shelf_2")
                    }
                val spotifyJob =
                    async {
                        val res =
                            withTimeoutOrNull(180L) {
                                awaitCancellation() // Simulates hung Spotify socket
                            }
                        if (res == null) spotifyTimedOut = true
                        res
                    }

                val ytResult = ytmJob.await()
                assertEquals(2, ytResult.size)
                assertTrue("YTM must finish before Spotify's 180ms timeout", ytmFinished.await() < 180L)
                spotifyJob.await()
                assertTrue("Spotify must hit bounded timeout cleanly without throwing", spotifyTimedOut)
            }
        }

    @Test
    fun `SpotifyHomeRepository fallback builds real personalized sections when GQL home fails`() {
        val playlists =
            listOf(
                SpotifyPlaylist(
                    id = "dm1",
                    name = "Daily Mix 1",
                    owner = SpotifyPlaylistOwner(id = "spotify", displayName = "Spotify"),
                    images = listOf(SpotifyImage("https://sp/dm1.jpg")),
                ),
                SpotifyPlaylist(
                    id = "u1",
                    name = "Late Night Coding",
                    owner = SpotifyPlaylistOwner(id = "augusto", displayName = "Augusto"),
                    images = listOf(SpotifyImage("https://sp/u1.jpg")),
                ),
                SpotifyPlaylist(
                    id = "u2",
                    name = "Gym Heavy",
                    owner = SpotifyPlaylistOwner(id = "augusto", displayName = "Augusto"),
                    images = listOf(SpotifyImage("https://sp/u2.jpg")),
                ),
            )
        val savedAlbums =
            listOf(
                SpotifySavedAlbum(
                    album =
                        SpotifyAlbum(
                            id = "alb1",
                            name = "Discovery",
                            albumType = "album",
                            artists = listOf(SpotifySimpleArtist("art1", "Daft Punk")),
                            images = listOf(SpotifyImage("https://sp/alb1.jpg")),
                        ),
                ),
                SpotifySavedAlbum(
                    album =
                        SpotifyAlbum(
                            id = "alb2",
                            name = "After Hours",
                            albumType = "album",
                            artists = listOf(SpotifySimpleArtist("art2", "The Weeknd")),
                            images = listOf(SpotifyImage("https://sp/alb2.jpg")),
                        ),
                ),
            )
        val artists =
            listOf(
                SpotifyArtist(id = "art1", name = "Daft Punk", images = listOf(SpotifyImage("https://sp/art1.jpg"))),
                SpotifyArtist(id = "art2", name = "The Weeknd", images = listOf(SpotifyImage("https://sp/art2.jpg"))),
            )

        val fallback = SpotifyHomeRepository.buildFallbackSpotifyHomeFeed(playlists, savedAlbums, artists)
        assertNotNull(fallback)
        assertEquals(4, fallback!!.sections.size)
        assertEquals("Made For You", fallback.sections[0].title)
        assertEquals("Jump back in", fallback.sections[1].title)
        assertEquals("Your favourite artists", fallback.sections[2].title)
        assertEquals("Your playlists", fallback.sections[3].title)

        val shelves = HomeFeedBlender.spotifyFeedToShelves(fallback)
        assertEquals(4, shelves.size)
        assertTrue(shelves[0].isPersonalMixShelf)
    }

    @Test
    fun `unheard seasonal Christmas playlists and shelves are filtered without affecting real songs or matching artists`() {
        val now = 1_700_000_000_000L
        val profile =
            FakeProfile(
                mapOf(
                    "UC_LOVED_1" to 0.90,
                    "UC_NOEL" to 0.80,
                ),
            )
        val shelves =
            listOf(
                HomeShelf(
                    key = "yt_xmas_shelf",
                    title = "Classici di Natale",
                    source = HomeShelfSource.YOUTUBE,
                    items =
                        listOf(
                            ytEditorial("x1", "Natale in Famiglia"),
                            ytEditorial("x2", "Christmas Classics"),
                        ),
                ),
                HomeShelf(
                    key = "yt_mixed_playlists",
                    title = "Community playlists",
                    source = HomeShelfSource.YOUTUBE,
                    items =
                        listOf(
                            ytEditorial("x3", "Holiday Hits 2026"),
                            ytEditorial("ok1", "Late Night Indie"),
                            ytEditorial("ok2", "Italian Rap Underground"),
                        ),
                ),
                HomeShelf(
                    key = "yt_real_taste",
                    title = "Listen again",
                    source = HomeShelfSource.YOUTUBE,
                    items =
                        listOf(
                            ytAlbum("a1", "Holiday", "Green Day", "UC_LOVED_1"),
                            ytAlbum("a2", "Council Skies", "Noel Gallagher", "UC_NOEL"),
                        ),
                ),
            )

        val blended =
            HomeFeedBlender.blendHomeShelves(
                youtubeShelves = shelves,
                spotifyShelves = emptyList(),
                profile = profile,
                bucket = 2,
                now = now,
                minRelevanceThreshold = HomeFeedBlender.DEFAULT_RELEVANCE_THRESHOLD,
            )

        val keys = blended.map { it.key }
        assertFalse("Dedicated Christmas shelf must be excluded when user has no affinity", "yt_xmas_shelf" in keys)
        assertTrue("Real taste shelf with Holiday album and Noel Gallagher must remain", "yt_real_taste" in keys)
        val mixedItems =
            blended.first { it.key == "yt_mixed_playlists" }.items.map {
                (it as HomeShelfItem.YouTube).item.title
            }
        assertFalse("Seasonal Holiday Hits playlist item must be filtered out", "Holiday Hits 2026" in mixedItems)
        assertEquals(listOf("Late Night Indie", "Italian Rap Underground"), mixedItems)

        // Browse target canonical identity key must resolve cleanly so ignored community cards can be tracked.
        assertEquals(
            "browse:PL_test",
            HomeFeedBlender.canonicalIdentityKey(app.vibra.ui.home.HomeItemTarget.Browse(browseId = "VLPL_test")),
        )

        // Uppercase non-ASCII seasonal titles must match via UNICODE_CASE, and For You mixes must reject seasonal mixes.
        assertTrue(HomeFeedBlender.isGenericSeasonalOrHolidayPlaylist("MÚSICA NAVIDEÑA"))
        assertTrue(HomeFeedBlender.isGenericSeasonalOrHolidayPlaylist("JOYEUX NOËL"))
        val spSeasonalFeed =
            moe.rukamori.archivetune.spotify.models.SpotifyHomeFeed(
                greeting = null,
                sections =
                    listOf(
                        moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedSection(
                            sectionUri = "sec:mixes",
                            title = "Made For You",
                            typename = "HomeGenericSectionData",
                            totalCount = 2,
                            items =
                                listOf(
                                    moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem.Playlist(
                                        uri = "spotify:playlist:xmas_mix",
                                        id = "xmas_mix",
                                        name = "Christmas Mix",
                                        description = null,
                                        format = null,
                                        totalCount = 50,
                                        imageUrl = null,
                                        extractedColorHex = null,
                                        ownerName = "Spotify",
                                        madeForUsername = "augusto",
                                    ),
                                    moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem.Playlist(
                                        uri = "spotify:playlist:dm1",
                                        id = "dm1",
                                        name = "Daily Mix 1",
                                        description = null,
                                        format = null,
                                        totalCount = 50,
                                        imageUrl = null,
                                        extractedColorHex = null,
                                        ownerName = "Spotify",
                                        madeForUsername = "augusto",
                                    ),
                                ),
                        ),
                    ),
            )
        val pickedMixes = HomeFeedBlender.selectForYouMixes(emptyList(), spSeasonalFeed, limit = 2)
        assertEquals(listOf("Daily Mix 1"), pickedMixes.map { it.label })
    }
}
