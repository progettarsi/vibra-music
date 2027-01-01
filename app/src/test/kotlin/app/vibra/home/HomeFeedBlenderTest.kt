/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.home

import app.vibra.algo.home.bestFourAverage
import app.vibra.algo.profile.AffinityKind
import app.vibra.algo.profile.ProfileView
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.spotify.Spotify
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeed
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedSection
import moe.rukamori.archivetune.spotify.models.SpotifySimpleArtist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class HomeFeedBlenderTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private class FakeProfile(
        private val artistAffinities: Map<String, Double> = emptyMap(),
    ) : ProfileView {
        var calls = 0

        override fun affinity(kind: AffinityKind, ref: String, bucket: Int, now: Long): Double {
            calls++
            return if (kind == AffinityKind.ARTIST) artistAffinities[ref] ?: 0.0 else 0.0
        }

        override fun known(songId: String): Boolean = false

        override fun fatigue(songId: String, now: Long): Double = 0.0
    }

    @Test
    fun bestFourMatchesDescendingOrderIncludingTiesAndShortShelves() {
        val random = kotlin.random.Random(723)
        repeat(96) { size ->
            val values = List(size) { random.nextInt(-8, 9) / 7.0 }
            val expected = if (values.isEmpty()) 0.0 else values.sortedDescending().take(4).average()
            assertEquals(expected, values.bestFourAverage { it }, 0.0)
        }
    }

    @Test
    fun blendEvaluatesEachItemOncePerRefreshAndKeepsTiesStable() {
        val items = List(8) { ytArtist("id$it", "Band $it") }
        val profile = FakeProfile(items.indices.associate { "id$it" to 0.65 })
        val shelf = HomeShelf("mix", "Artist mix", HomeShelfSource.YOUTUBE, items)
        val freshness = HomeFeedFreshnessContext(
            shownItemKeys = setOfNotNull(HomeFeedBlender.canonicalIdentityKey(items[0])),
            ignoredItemCounts = mapOf(requireNotNull(HomeFeedBlender.canonicalIdentityKey(items[1])) to 1),
        )
        repeat(2) { refresh ->
            val feed = HomeFeedBlender.blendHomeShelves(
                listOf(shelf), emptyList(), profile, 2, refresh.toLong(),
                freshness = freshness,
                minRelevanceThreshold = 0.2,
            )
            assertEquals(items.drop(2) + items.take(2), feed.single().items)
            assertEquals((refresh + 1) * items.size, profile.calls)
        }
    }

    private fun ytAlbum(id: String, title: String, artist: String, artistId: String? = null): HomeShelfItem.YouTube =
        HomeShelfItem.YouTube(
            AlbumItem(
                browseId = id,
                playlistId = "OLAK_$id",
                title = title,
                artists = listOf(Artist(name = artist, id = artistId)),
                thumbnail = "https://yt/$id.jpg",
            ),
        )

    private fun ytArtist(id: String, name: String): HomeShelfItem.YouTube =
        HomeShelfItem.YouTube(
            ArtistItem(
                id = id,
                title = name,
                thumbnail = "https://yt/$id.jpg",
                shuffleEndpoint = null,
                radioEndpoint = null,
            ),
        )

    private fun spAlbum(id: String, title: String, artist: String, artistId: String? = null): SpotifyHomeFeedItem.Album =
        SpotifyHomeFeedItem.Album(
            uri = "spotify:album:$id",
            id = id,
            name = title,
            albumType = "album",
            artists = listOf(SpotifySimpleArtist(id = artistId, name = artist)),
            imageUrl = "https://sp/$id.jpg",
        )

    private fun spArtist(id: String, name: String): SpotifyHomeFeedItem.Artist =
        SpotifyHomeFeedItem.Artist(
            uri = "spotify:artist:$id",
            id = id,
            name = name,
            imageUrl = "https://sp/$id.jpg",
        )

    private fun spPlaylist(
        id: String,
        name: String,
        description: String? = null,
        madeFor: String? = null,
        owner: String? = "Spotify",
    ): SpotifyHomeFeedItem.Playlist =
        SpotifyHomeFeedItem.Playlist(
            uri = "spotify:playlist:$id",
            id = id,
            name = name,
            description = description,
            format = null,
            totalCount = 50,
            imageUrl = "https://sp/$id.jpg",
            extractedColorHex = null,
            ownerName = owner,
            madeForUsername = madeFor,
        )

    @Test
    fun parseHomeFeedJson_stripsHtmlPicksCrispCoverAndSkipsInvalidItems() {
        val rawJson =
            """
            {
              "data": {
                "home": {
                  "greeting": { "transformedLabel": "Good evening" },
                  "sectionContainer": {
                    "sections": {
                      "items": [
                        {
                          "uri": "spotify:section:made_for_you",
                          "data": {
                            "__typename": "HomeGenericSectionData",
                            "title": { "transformedLabel": "Made For Augusto" }
                          },
                          "sectionItems": {
                            "totalCount": 3,
                            "items": [
                              {
                                "content": {
                                  "__typename": "PlaylistResponseWrapper",
                                  "data": {
                                    "__typename": "Playlist",
                                    "uri": "spotify:playlist:dm1",
                                    "name": "Daily Mix 1",
                                    "description": "<a href=\"spotify:artist:1\">Daft Punk</a>, Justice &amp; more",
                                    "images": {
                                      "items": [{
                                        "sources": [
                                          { "url": "https://img/small.jpg", "width": 64 },
                                          { "url": "https://img/crisp.jpg", "width": 300 },
                                          { "url": "https://img/huge.jpg", "width": 1200 }
                                        ]
                                      }]
                                    },
                                    "attributes": [{ "key": "madeFor.username", "value": "augusto" }],
                                    "ownerV2": { "data": { "name": "Spotify" } }
                                  }
                                }
                              },
                              {
                                "content": {
                                  "__typename": "PlaylistResponseWrapper",
                                  "data": {
                                    "__typename": "NotFound",
                                    "uri": "spotify:playlist:dead",
                                    "name": ""
                                  }
                                }
                              },
                              {
                                "content": {
                                  "__typename": "PodcastResponseWrapper",
                                  "data": {
                                    "__typename": "Podcast",
                                    "uri": "spotify:show:pod1",
                                    "name": "Some Podcast"
                                  }
                                }
                              }
                            ]
                          }
                        }
                      ]
                    }
                  }
                }
              }
            }
            """.trimIndent()

        val feed = Spotify.parseHomeFeedJson(Json.parseToJsonElement(rawJson).jsonObject)
        assertEquals("Good evening", feed.greeting)
        assertEquals(1, feed.sections.size)
        val section = feed.sections.single()
        assertEquals("Made For Augusto", section.title)
        assertEquals(1, section.items.size)
        val pl = section.items.single() as SpotifyHomeFeedItem.Playlist
        assertEquals("dm1", pl.id)
        assertEquals("Daily Mix 1", pl.name)
        assertEquals("Daft Punk, Justice & more", pl.description)
        assertEquals("https://img/crisp.jpg", pl.imageUrl)
        assertEquals("augusto", pl.madeForUsername)
    }

    @Test
    fun spotifyFeedToShelves_excludesPodcastsShortsAndBlockedArtists() {
        val feed =
            SpotifyHomeFeed(
                greeting = "Hi",
                sections =
                    listOf(
                        SpotifyHomeFeedSection(
                            sectionUri = "sec:shorts",
                            title = null,
                            typename = "HomeShortsSectionData",
                            totalCount = 1,
                            items = listOf(spPlaylist("dm1", "Daily Mix 1", madeFor = "user")),
                        ),
                        SpotifyHomeFeedSection(
                            sectionUri = "sec:podcasts",
                            title = "Your Podcasts",
                            typename = "HomeGenericSectionData",
                            totalCount = 1,
                            items = listOf(spPlaylist("p1", "Pod Mix")),
                        ),
                        SpotifyHomeFeedSection(
                            sectionUri = "sec:made_for",
                            title = "Made For You",
                            typename = "HomeGenericSectionData",
                            totalCount = 2,
                            items =
                                listOf(
                                    spPlaylist("dm1", "Daily Mix 1", madeFor = "user"),
                                    spPlaylist("dw", "Discover Weekly", madeFor = "user"),
                                ),
                        ),
                        SpotifyHomeFeedSection(
                            sectionUri = "sec:albums",
                            title = "New Releases",
                            typename = "HomeGenericSectionData",
                            totalCount = 2,
                            items =
                                listOf(
                                    spAlbum("a1", "Good Album", "Daft Punk"),
                                    spAlbum("a2", "Blocked Album", "Blocked Artist"),
                                ),
                        ),
                    ),
            )

        val shelves = HomeFeedBlender.spotifyFeedToShelves(feed, blockedArtistNames = setOf("blocked artist"))
        assertEquals(2, shelves.size)
        assertEquals("Made For You", shelves[0].title)
        assertTrue(shelves[0].isPersonalMixShelf)
        assertEquals("New Releases", shelves[1].title)
        assertFalse(shelves[1].isPersonalMixShelf)
        assertEquals(1, shelves[1].items.size)
        assertEquals("a1", (shelves[1].items.single() as HomeShelfItem.Spotify).item.let { (it as SpotifyHomeFeedItem.Album).id })
    }

    @Test
    fun blendHomeShelves_enforcesSourceDiversityAndSurfacesSpotifyPersonalMix() {
        val ytShelves =
            (1..5).map { i ->
                HomeShelf(
                    key = "yt_$i",
                    title = "YouTube Shelf $i",
                    source = HomeShelfSource.YOUTUBE,
                    items = listOf(ytAlbum("yt_a_$i", "YT Album $i", "YT Artist $i"), ytAlbum("yt_b_$i", "YT Album B$i", "YT Artist B$i")),
                    originalIndex = i,
                )
            }
        val spShelves =
            listOf(
                HomeShelf(
                    key = "sp_made_for",
                    title = "Made For You",
                    source = HomeShelfSource.SPOTIFY,
                    items =
                        listOf(
                            HomeShelfItem.Spotify(spPlaylist("dm1", "Daily Mix 1", description = "Daft Punk, Justice", madeFor = "u")),
                            HomeShelfItem.Spotify(spPlaylist("dw", "Discover Weekly", madeFor = "u")),
                        ),
                    isPersonalMixShelf = true,
                    originalIndex = 0,
                ),
                HomeShelf(
                    key = "sp_releases",
                    title = "Fresh Finds",
                    source = HomeShelfSource.SPOTIFY,
                    items =
                        listOf(
                            HomeShelfItem.Spotify(spAlbum("sp_a1", "Sp Album 1", "Sp Artist 1")),
                            HomeShelfItem.Spotify(spAlbum("sp_a2", "Sp Album 2", "Sp Artist 2")),
                        ),
                    originalIndex = 1,
                ),
                HomeShelf(
                    key = "sp_charts",
                    title = "Charts",
                    source = HomeShelfSource.SPOTIFY,
                    items =
                        listOf(
                            HomeShelfItem.Spotify(spAlbum("sp_a3", "Sp Album 3", "Sp Artist 3")),
                            HomeShelfItem.Spotify(spAlbum("sp_a4", "Sp Album 4", "Sp Artist 4")),
                        ),
                    originalIndex = 2,
                ),
            )

        val profile = FakeProfile(artistAffinities = mapOf("UC_DAFT" to 0.9))
        val lookup = SpotifyArtistLookup(byNormalizedName = mapOf("daft punk" to "UC_DAFT"))

        val blended = HomeFeedBlender.blendHomeShelves(ytShelves, spShelves, profile, bucket = 0, now = 1000L, artistLookup = lookup)
        assertEquals(8, blended.size)

        // Personal mix shelf with favorite artist in description rises right to the top.
        val madeForIdx = blended.indexOfFirst { it.key == "sp_made_for" }
        assertTrue("Expected sp_made_for in top 3, got index $madeForIdx", madeForIdx in 0..2)

        // While both sources still have remaining shelves, never more than 2 consecutive from the same source.
        var maxRun = 1
        var run = 1
        var seenYt = 0
        var seenSp = 0
        for (i in blended.indices) {
            val s = blended[i].source
            val bothHadRemaining = seenYt < ytShelves.size && seenSp < spShelves.size
            if (i > 0 && blended[i].source == blended[i - 1].source) {
                run++
                if (bothHadRemaining) maxRun = maxOf(maxRun, run)
            } else {
                run = 1
            }
            if (s == HomeShelfSource.YOUTUBE) seenYt++ else seenSp++
        }
        assertTrue("Expected max consecutive run <= 2 while both sources remain, got $maxRun", maxRun <= 2)
    }

    @Test
    fun deduplicateShelves_removesCrossSourceEditionDuplicatesAndHollowShelves() {
        val ytShelf =
            HomeShelf(
                key = "yt_1",
                title = "Albums",
                source = HomeShelfSource.YOUTUBE,
                items =
                    listOf(
                        ytAlbum("MPREb_1", "Discovery", "Daft Punk - Topic"),
                        ytArtist("UC_1", "Justice"),
                    ),
            )
        val spDuplicateShelf =
            HomeShelf(
                key = "sp_dup",
                title = "Jump back in",
                source = HomeShelfSource.SPOTIFY,
                items =
                    listOf(
                        HomeShelfItem.Spotify(spAlbum("sp_1", "Discovery (Deluxe Edition)", "Daft Punk")),
                        HomeShelfItem.Spotify(spArtist("sp_art_1", "Justice")),
                    ),
            )
        val spPartialShelf =
            HomeShelf(
                key = "sp_partial",
                title = "Recommended",
                source = HomeShelfSource.SPOTIFY,
                items =
                    listOf(
                        HomeShelfItem.Spotify(spAlbum("sp_2", "Discovery (Remastered)", "Daft Punk")),
                        HomeShelfItem.Spotify(spAlbum("sp_3", "Random Access Memories", "Daft Punk")),
                        HomeShelfItem.Spotify(spAlbum("sp_4", "Cross", "Justice")),
                    ),
            )

        val deduped = HomeFeedBlender.deduplicateShelves(listOf(ytShelf, spDuplicateShelf, spPartialShelf))
        assertEquals(2, deduped.size)
        assertEquals("yt_1", deduped[0].key)
        assertEquals("sp_partial", deduped[1].key)
        assertEquals(2, deduped[1].items.size)
    }

    @Test
    fun mergeLateSpotifyBelowFold_keepsVisiblePrefixUntouched() {
        val currentYt =
            (1..4).map { i ->
                HomeShelf(
                    key = "yt_$i",
                    title = "YT $i",
                    source = HomeShelfSource.YOUTUBE,
                    items = listOf(ytAlbum("a$i", "Album $i", "Artist $i"), ytAlbum("b$i", "Album B$i", "Artist B$i")),
                )
            }
        val lateSpotify =
            listOf(
                HomeShelf(
                    key = "sp_1",
                    title = "Made For You",
                    source = HomeShelfSource.SPOTIFY,
                    items =
                        listOf(
                            HomeShelfItem.Spotify(spPlaylist("dm1", "Daily Mix 1", madeFor = "u")),
                            HomeShelfItem.Spotify(spPlaylist("dw", "Discover Weekly", madeFor = "u")),
                        ),
                    isPersonalMixShelf = true,
                ),
            )

        val merged =
            HomeFeedBlender.mergeLateSpotifyBelowFold(
                currentShelves = currentYt,
                spotifyShelves = lateSpotify,
                lockedPrefixCount = 2,
                profile = null,
                bucket = 0,
                now = 1000L,
            )

        assertEquals("yt_1", merged[0].key)
        assertEquals("yt_2", merged[1].key)
        assertTrue(merged.drop(2).any { it.key == "sp_1" })
    }

    @Test
    fun selectForYouMixes_interleavesYouTubeAndSpotifyPersonalMixes() {
        val ytMixes =
            listOf(
                PlaylistItem(id = "yt_m1", title = "My Supermix", author = null, songCountText = null, thumbnail = null, playEndpoint = null, shuffleEndpoint = null, radioEndpoint = null),
                PlaylistItem(id = "yt_m2", title = "Daily Mix 1", author = null, songCountText = null, thumbnail = null, playEndpoint = null, shuffleEndpoint = null, radioEndpoint = null),
            )
        val spotifyFeed =
            SpotifyHomeFeed(
                greeting = null,
                sections =
                    listOf(
                        SpotifyHomeFeedSection(
                            sectionUri = "shorts",
                            title = null,
                            typename = "HomeShortsSectionData",
                            totalCount = 2,
                            items =
                                listOf(
                                    spPlaylist("sp_dl", "daylist", madeFor = "u"),
                                    spPlaylist("sp_dm1", "Daily Mix 1", madeFor = "u"),
                                ),
                        ),
                    ),
            )

        val picked = HomeFeedBlender.selectForYouMixes(ytMixes, spotifyFeed, limit = 2)
        assertEquals(2, picked.size)
        assertTrue(picked[0] is ForYouMixCandidate.YouTube)
        assertEquals("My Supermix", picked[0].label)
        assertTrue(picked[1] is ForYouMixCandidate.Spotify)
        assertEquals("daylist", picked[1].label)
    }

    @Test
    fun snapshotDisk_roundTripsRespectsAccountAndExpiresAfterMaxAge() =
        runBlocking {
            var clock = 1_000_000L
            val file = File(tmp.root, "spotify_home.json")
            val disk = SpotifyHomeSnapshotDisk(file = file, now = { clock })
            val feed =
                SpotifyHomeFeed(
                    greeting = "Good morning",
                    sections =
                        listOf(
                            SpotifyHomeFeedSection(
                                sectionUri = "sec:1",
                                title = "Made For You",
                                typename = "HomeGenericSectionData",
                                totalCount = 1,
                                items = listOf(spPlaylist("dm1", "Daily Mix 1", madeFor = "u")),
                            ),
                        ),
                )

            disk.write("acct_a", feed)
            val restored = disk.read("acct_a")
            assertNotNull(restored)
            assertEquals("Daily Mix 1", (restored!!.first.sections.single().items.single() as SpotifyHomeFeedItem.Playlist).name)

            // Different account invalidates the snapshot.
            assertNull(disk.read("acct_b"))
            assertFalse(file.exists())

            // Re-write and advance past MAX_AGE_MS -> expires.
            disk.write("acct_a", feed)
            clock += SpotifyHomeSnapshotDisk.MAX_AGE_MS + 1_000L
            assertNull(disk.read("acct_a"))
        }
}
