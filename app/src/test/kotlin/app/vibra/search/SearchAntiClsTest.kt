/*
 * Vibra (2026) — deterministic Anti-CLS unit tests for Search stability.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.search

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.pages.SearchSummary
import moe.rukamori.archivetune.innertube.pages.SearchSummaryPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchAntiClsTest {
    private val bresh =
        ArtistItem(
            id = "UC_bresh",
            title = "Bresh",
            thumbnail = "https://img/bresh.jpg",
            shuffleEndpoint = null,
            radioEndpoint = null,
        )
    private val song1 = SongItem("s1", "Guasto d'amore", listOf(Artist("Bresh", "UC_bresh")), thumbnail = "https://img/s1.jpg")
    private val song2 = SongItem("s2", "Angelina Jolie", listOf(Artist("Bresh", "UC_bresh")), thumbnail = "https://img/s2.jpg")
    private val song3 = SongItem("s3", "Altamente mia", listOf(Artist("Bresh", "UC_bresh")), thumbnail = "https://img/s3.jpg")
    private val album1 = AlbumItem("MPRE_1", "OLAK_1", title = "Oro Blu", artists = listOf(Artist("Bresh", "UC_bresh")), thumbnail = "https://img/a1.jpg")
    private val hybridAlbum = AlbumItem("HYB_2", "", title = "Casa Gospel", artists = listOf(Artist("Thasup", "UC_t")), thumbnail = "https://img/a2.jpg")
    private val playlist1 = PlaylistItem("PL_1", "This Is Bresh", Artist("Spotify", null), "40 songs", "https://img/p1.jpg", null, null, null)

    @Test
    fun `atomic initial snapshot emits Top Result together with primary sections`() =
        runBlocking {
            val coordinator = SearchStabilityCoordinator()
            coordinator.reset("bresh")

            // Simulate summary arriving at 80ms and song filter arriving at 20ms:
            // atomic initial commit waits for summary before emitting, so Top Result is in snapshot #1.
            val songsDeferred = async {
                delay(20L)
                listOf(song1, song2)
            }
            val summaryDeferred = async {
                delay(80L)
                SearchSummaryPage(
                    summaries =
                        listOf(
                            SearchSummary("Top results", listOf(bresh)),
                            SearchSummary("Songs", listOf(song1)),
                        ),
                )
            }

            val summary = withTimeoutOrNull(1_400L) { summaryDeferred.await() }
            val songs = withTimeoutOrNull(120L) { songsDeferred.await() }.orEmpty()
            val top = resolveTopResult("bresh", summary, requireLiveConfidence = false)
            val overview = buildSearchOverview(topResult = top, summaryPage = summary, songsFromFilter = songs)

            val firstSnapshot = coordinator.commitInitial("bresh", overview)
            assertTrue(firstSnapshot.hasInitialCommit)
            assertEquals("Top Result must be in the VERY FIRST committed snapshot", bresh, firstSnapshot.overview.topResult)
            assertEquals(listOf(song1, song2), firstSnapshot.overview.songs)
            assertEquals(listOf(SearchOverviewSectionKind.SONGS), firstSnapshot.sectionOrder)
        }

    @Test
    fun `late summary past timeout promotes Top Result and dedicated filters upgrade top-N before user interaction`() {
        val coordinator = SearchStabilityCoordinator()
        coordinator.reset("bresh")

        // Initial commit (e.g. from seedSummary or after 1400ms timeout before summaryDeferred finished)
        val seedSong4 = SongItem("s4", "Old Seed Song", listOf(Artist("Bresh", "UC_bresh")), thumbnail = "https://img/s4.jpg")
        val initial =
            coordinator.commitInitial(
                "bresh",
                ResolvedSearchOverview(
                    topResult = null,
                    songs = listOf(seedSong4, song1),
                    artists = emptyList(),
                    albums = listOf(album1),
                    playlists = emptyList(),
                ),
            )
        assertNull(initial.overview.topResult)

        // Late summaryDeferred arrives with Top Result + dedicated FILTER_SONG brings better top-ranked songs.
        // User has NOT touched or scrolled yet -> Top Result promotes and dedicated filter upgrades top-N.
        val upgraded =
            coordinator.mergeLateUpdate(
                query = "bresh",
                incoming =
                    ResolvedSearchOverview(
                        topResult = bresh,
                        songs = listOf(song3, song2, song1),
                        artists = listOf(bresh),
                        albums = listOf(album1, hybridAlbum),
                        playlists = listOf(playlist1),
                    ),
                userInteractingOrScrolled = false,
            )

        assertEquals("Late summary Top Result should promote before user interaction", bresh, upgraded.overview.topResult)
        assertEquals("Dedicated filter ranking should upgrade top-N before user interaction", listOf(song3, song2, song1, seedSong4), upgraded.overview.songs)
        assertTrue("Top Result artist must be deduplicated from artists section", upgraded.overview.artists.isEmpty())
        assertEquals(listOf(album1, hybridAlbum), upgraded.overview.albums)
        assertEquals(listOf(playlist1), upgraded.overview.playlists)
    }

    @Test
    fun `after user interaction or scroll, late arrivals never inject Top Result and never reorder upper indices`() {
        val coordinator = SearchStabilityCoordinator()
        coordinator.reset("bresh")

        // Initial commit had songs & albums, and NO Top Result.
        val initial =
            coordinator.commitInitial(
                "bresh",
                ResolvedSearchOverview(
                    topResult = null,
                    songs = listOf(song1, song2),
                    artists = emptyList(),
                    albums = listOf(album1),
                    playlists = emptyList(),
                ),
            )
        assertNull(initial.overview.topResult)
        assertEquals(listOf(SearchOverviewSectionKind.SONGS, SearchOverviewSectionKind.ALBUMS), initial.sectionOrder)

        // User interacts/scrolls -> locks coordinator into strict Anti-CLS append-only mode.
        coordinator.lockOnUserInteraction()

        // Late update arrives trying to inject a Top Result, reorder songs (putting song3 first!),
        // insert Artists section, and append a hybrid album + playlists.
        val merged =
            coordinator.mergeLateUpdate(
                query = "bresh",
                incoming =
                    ResolvedSearchOverview(
                        topResult = bresh,
                        songs = listOf(song3, song2, song1),
                        artists = listOf(bresh),
                        albums = listOf(hybridAlbum, album1),
                        playlists = listOf(playlist1),
                    ),
                userInteractingOrScrolled = false,
            )

        // 1. Top Result MUST stay null (never injected belatedly after user started interacting).
        assertNull("Late Top Result must NEVER be injected after user interaction", merged.overview.topResult)

        // 2. Existing song indices 0..1 stay bit-for-bit identical; song3 is strictly appended at tail.
        assertEquals(listOf(song1, song2, song3), merged.overview.songs)

        // 3. Existing album index 0 stays identical; hybridAlbum is strictly appended at tail.
        assertEquals(listOf(album1, hybridAlbum), merged.overview.albums)

        // 4. Existing section order [SONGS, ALBUMS] stays at the top; newly arrived [ARTISTS, PLAYLISTS]
        //    are strictly appended BELOW already-rendered sections!
        assertEquals(
            listOf(
                SearchOverviewSectionKind.SONGS,
                SearchOverviewSectionKind.ALBUMS,
                SearchOverviewSectionKind.ARTISTS,
                SearchOverviewSectionKind.PLAYLISTS,
            ),
            merged.sectionOrder,
        )
    }

    @Test
    fun `viewport-busy guard defers late updates while user is scrolling or touching and flushes safely when idle`() {
        val coordinator = SearchStabilityCoordinator()
        coordinator.reset("bresh")
        val initial =
            coordinator.commitInitial(
                "bresh",
                ResolvedSearchOverview(
                    topResult = bresh,
                    songs = listOf(song1),
                    artists = emptyList(),
                    albums = emptyList(),
                    playlists = emptyList(),
                ),
            )

        // User is touching/scrolling -> late update must NOT mutate the visible snapshot yet,
        // and locks strict append-only mode for the flush.
        val duringTouch =
            coordinator.mergeLateUpdate(
                query = "bresh",
                incoming =
                    ResolvedSearchOverview(
                        topResult = bresh,
                        songs = listOf(song2, song1),
                        artists = emptyList(),
                        albums = listOf(album1),
                        playlists = emptyList(),
                    ),
                userInteractingOrScrolled = true,
            )
        assertEquals(initial, duringTouch)

        // Once user releases touch / stops scrolling -> deferred update flushes safely at the tail (song1 stays at 0).
        val afterIdle = coordinator.flushDeferredIfIdle(userInteractingOrScrolled = false)
        assertEquals(listOf(song1, song2), afterIdle.overview.songs)
        assertEquals(listOf(SearchOverviewSectionKind.SONGS, SearchOverviewSectionKind.ALBUMS), afterIdle.sectionOrder)
    }
}
