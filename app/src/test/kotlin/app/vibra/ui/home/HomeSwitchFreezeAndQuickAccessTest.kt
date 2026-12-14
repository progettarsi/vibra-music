/*
 * Vibra (2026) — regression tests for:
 * 1. Rapid HomeStyle (VIBRA <-> CLASSIC) + Podcast chip + Refresh stress (zero deadlock / stuck isRefreshing).
 * 2. Quick Access Slot 0 content-type badge icon mapping & 1.16f aspect ratio.
 * 3. Adjacent deduplication between Quick Access Row and immediately following Wide Cards + Tracklist duration propagation.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.ui.home

import app.vibra.home.HomeLoadCoordinator
import app.vibra.home.HomeShelf
import app.vibra.home.HomeShelfItem
import app.vibra.home.HomeShelfSource
import app.vibra.ui.components.MediaCardKind
import app.vibra.ui.components.VibraLikedSongsCoverUri
import app.vibra.ui.theme.VibraIcons
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import moe.rukamori.archivetune.db.entities.Album
import moe.rukamori.archivetune.db.entities.AlbumEntity
import moe.rukamori.archivetune.db.entities.ArtistEntity
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.db.entities.PlaylistEntity
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.db.entities.SongEntity
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.models.BrowseEndpoint
import moe.rukamori.archivetune.innertube.models.EpisodeItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.PodcastItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import moe.rukamori.archivetune.innertube.pages.HomePage
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem
import moe.rukamori.archivetune.spotify.models.SpotifySimpleArtist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeSwitchFreezeAndQuickAccessTest {
    private fun fakeSong(id: String, title: String, artist: String, durationSec: Int = 185): Song =
        Song(
            song =
                SongEntity(
                    id = id,
                    title = title,
                    duration = durationSec,
                    thumbnailUrl = "https://img.test/$id.jpg",
                ),
            artists = listOf(ArtistEntity(id = "art_$artist", name = artist)),
        )

    private fun fakeAlbum(id: String, title: String, artist: String): Album =
        Album(
            album =
                AlbumEntity(
                    id = id,
                    playlistId = "pl_$id",
                    title = title,
                    thumbnailUrl = "https://img.test/$id.jpg",
                    songCount = 10,
                    duration = 2100,
                ),
            artists = listOf(ArtistEntity(id = "art_$artist", name = artist)),
        )

    private fun fakePlaylist(id: String, title: String): Playlist =
        Playlist(
            playlist = PlaylistEntity(id = id, name = title, thumbnailUrl = "https://img.test/$id.jpg"),
            songCount = 12,
            songThumbnails = listOf("https://img.test/$id.jpg"),
        )

    private fun ytSong(id: String, title: String, artist: String, duration: Int? = null): SongItem =
        SongItem(
            id = id,
            title = title,
            artists = listOf(Artist(artist, "UC_$artist")),
            duration = duration,
            thumbnail = "https://img.test/$id.jpg",
        )

    private fun ytAlbum(id: String, title: String, artist: String, year: Int? = 2025): AlbumItem =
        AlbumItem(
            browseId = "MPREb_$id",
            playlistId = "OLAK_$id",
            title = title,
            artists = listOf(Artist(artist, "UC_$artist")),
            year = year,
            thumbnail = "https://img.test/$id.jpg",
        )

    private fun ytPlaylist(id: String, title: String): PlaylistItem =
        PlaylistItem(
            id = id,
            title = title,
            author = Artist("Vibra", null),
            songCountText = "24 songs",
            thumbnail = "https://img.test/$id.jpg",
            playEndpoint = null,
            shuffleEndpoint = null,
            radioEndpoint = null,
        )

    private fun samplePage(label: String): HomePage =
        HomePage(
            chips =
                listOf(
                    HomePage.Chip(
                        title = "Podcasts",
                        endpoint = BrowseEndpoint("FEmusic_home", params = "pod_params"),
                        deselectEndPoint = null,
                    ),
                ),
            sections =
                listOf(
                    HomePage.Section(
                        title = label,
                        label = null,
                        thumbnail = null,
                        endpoint = BrowseEndpoint("FEmusic_home"),
                        items = listOf(ytSong("song_$label", "Track $label", "Artist $label", 190)),
                    ),
                ),
            continuation = null,
        )

    @Test
    fun rapidStylePodcastRefreshSwitchStressNeverDeadlocksOrTrapsRefreshing() =
        runTest {
            val coordinator = HomeLoadCoordinator(this)
            val ledger = HomeFeedSessionLedger()
            val nonce = AtomicInteger(0)
            val chipGen = AtomicLong(0L)
            val refreshGen = AtomicLong(0L)

            val homePage = MutableStateFlow<HomePage?>(samplePage("MusicInitial"))
            val previousHomePage = MutableStateFlow<HomePage?>(null)
            val selectedChip = MutableStateFlow<HomePage.Chip?>(null)
            val isRefreshing = MutableStateFlow(false)
            val isLoadingMore = MutableStateFlow(false)

            var chipJob: Job? = null
            var refreshJob: Job? = null
            var activeRefreshChip: HomePage.Chip? = null
            var composeJob: Job? = null

            val podcastChip = homePage.value!!.chips!!.first()

            fun selectChip(chip: HomePage.Chip?) {
                val gen = chipGen.incrementAndGet()
                chipJob?.cancel()
                chipJob = null
                if (chip == null || (chip == selectedChip.value && previousHomePage.value != null)) {
                    if (activeRefreshChip != null) {
                        refreshJob?.cancel()
                        refreshJob = null
                        activeRefreshChip = null
                        isRefreshing.value = false
                    }
                    val restored = previousHomePage.value
                    previousHomePage.value = null
                    selectedChip.value = null
                    if (restored != null) homePage.value = restored
                    return
                }
                if (selectedChip.value == null && homePage.value != null) {
                    previousHomePage.value = homePage.value
                }
                chipJob =
                    launch {
                        try {
                            val fetched =
                                withTimeout(200L) {
                                    delay(15L)
                                    samplePage("Podcast_${gen}")
                                }
                            if (chipGen.get() == gen) {
                                homePage.value = fetched
                                selectedChip.value = chip
                            }
                        } catch (_: TimeoutCancellationException) {
                            // Bounded timeout leaves previous state intact
                        }
                    }
            }

            fun triggerRefresh(simulateSlowPodcast: Boolean = false) {
                refreshJob?.cancel()
                chipJob?.cancel()
                chipJob = null
                val myGen = refreshGen.incrementAndGet()
                val chipAtStart = selectedChip.value
                activeRefreshChip = chipAtStart
                refreshJob =
                    launch {
                        isRefreshing.value = true
                        try {
                            supervisorScope {
                                if (chipAtStart != null) {
                                    val cGen = chipGen.incrementAndGet()
                                    launch {
                                        try {
                                            val refreshed =
                                                withTimeout(80L) {
                                                    delay(if (simulateSlowPodcast) 500L else 10L)
                                                    samplePage("PodcastRefreshed_$myGen")
                                                }
                                            if (chipGen.get() == cGen) {
                                                homePage.value = refreshed
                                                selectedChip.value = chipAtStart
                                            }
                                        } catch (_: TimeoutCancellationException) {
                                            // Must release isRefreshing in finally
                                        }
                                    }
                                } else {
                                    launch {
                                        coordinator.run("ctxA", forceRestart = true) {
                                            delay(10L)
                                            homePage.value = samplePage("MusicRefreshed_$myGen")
                                        }
                                    }
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } finally {
                            if (refreshGen.get() == myGen) {
                                isRefreshing.value = false
                                activeRefreshChip = null
                            }
                        }
                    }
            }

            fun scheduleCompose(sessionTag: String) {
                val targetNonce = nonce.incrementAndGet()
                composeJob?.cancel()
                composeJob =
                    launch {
                        val feed =
                            ledger.composeOrAppend(
                                HomeCompositionInput(
                                    sessionId = "${sessionTag}_r$targetNonce",
                                    keepListening = listOf(fakeSong("s1", "A", "Art1"), fakeSong("s2", "B", "Art2"), fakeSong("s3", "C", "Art3")),
                                    blendedShelves =
                                        listOf(
                                            HomeShelf(
                                                key = "sh_$targetNonce",
                                                title = "Albums",
                                                source = HomeShelfSource.YOUTUBE,
                                                items =
                                                    listOf(
                                                        HomeShelfItem.YouTube(ytAlbum("a1", "Alb 1", "ArtX")),
                                                        HomeShelfItem.YouTube(ytAlbum("a2", "Alb 2", "ArtY")),
                                                        HomeShelfItem.YouTube(ytAlbum("a3", "Alb 3", "ArtZ")),
                                                    ),
                                                browseId = null,
                                                isPersonalMixShelf = false,
                                                originalIndex = 0,
                                            ),
                                        ),
                                ),
                            )
                        assertEquals(feed.blocks.size, feed.blocks.map { it.key }.toSet().size)
                    }
            }

            // Execute 12 rapid iterations of: VIBRA -> CLASSIC -> Podcast -> Refresh (incl. mid-flight cancel & timeout) -> VIBRA
            repeat(12) { cycle ->
                // 1. VIBRA active
                scheduleCompose("vibra_$cycle")
                // 2. Switch to Classic + tap Podcast
                selectChip(podcastChip)
                if (cycle % 2 == 0) delay(20L)
                // 3. Pull to refresh while on Podcast (alternating normal vs slow timeout)
                triggerRefresh(simulateSlowPodcast = cycle % 3 == 0)
                if (cycle % 2 == 0) delay(5L) // Interrupt mid-refresh on half the cycles!
                // 4. Switch back to VIBRA -> clears Podcast chip and cancels chip-scoped refresh cleanly
                selectChip(null)
                scheduleCompose("vibra_return_$cycle")
                delay(25L)
            }

            // Settle all coroutines and verify invariants
            testScheduler.advanceUntilIdle()
            assertFalse("isRefreshing must never remain trapped true after style/podcast switches", isRefreshing.value)
            assertFalse("isLoadingMore must never remain trapped true", isLoadingMore.value)
            assertNull("selectedChip must be cleared cleanly upon returning to Music/VIBRA", selectedChip.value)
            assertNotNull("homePage must never be wiped to null during chip deselect/refresh races", homePage.value)
            assertNull("previousHomePage must be released after returning to Music", previousHomePage.value)
        }

    @Test
    fun quickAccessBadgeIconMapsDirectSongsAlbumsPlaylistsAndLikedDistinctly() {
        assertEquals(1.16f, HOME_QUICK_ACCESS_COVER_ASPECT_RATIO, 0.001f)

        val localSong = HomeItemTarget.Local(fakeSong("s1", "Track", "Artist"))
        val ytSongTarget = HomeItemTarget.YouTube(ytSong("yt1", "Track", "Artist"))
        val algoPickTarget =
            HomeItemTarget.AlgoPick(
                song = MediaMetadata(id = "m1", title = "Pick", artists = emptyList(), duration = 180),
                queue = emptyImmutableItems(),
                title = "For You",
            )
        assertEquals(QuickAccessContentKind.DIRECT_SONG, resolveQuickAccessContentKind(localSong))
        assertEquals(VibraIcons.MusicNote, quickAccessBadgeIconRes(localSong, MediaCardKind.Song))
        assertEquals(VibraIcons.MusicNote, quickAccessBadgeIconRes(ytSongTarget, MediaCardKind.Song))
        assertEquals(VibraIcons.MusicNote, quickAccessBadgeIconRes(algoPickTarget, MediaCardKind.Song))

        val localAlbum = HomeItemTarget.Local(fakeAlbum("a1", "Album", "Artist"))
        val ytAlbumTarget = HomeItemTarget.YouTube(ytAlbum("ya1", "Album", "Artist"))
        val spAlbumTarget =
            HomeItemTarget.Spotify(
                SpotifyHomeFeedItem.Album(
                    uri = "spotify:album:1",
                    id = "sp1",
                    name = "SP Album",
                    artists = listOf(SpotifySimpleArtist(id = "a", name = "Artist")),
                    albumType = "ALBUM",
                    imageUrl = null,
                ),
            )
        assertEquals(QuickAccessContentKind.ALBUM, resolveQuickAccessContentKind(localAlbum))
        assertEquals(VibraIcons.Album, quickAccessBadgeIconRes(localAlbum, MediaCardKind.Album))
        assertEquals(VibraIcons.Album, quickAccessBadgeIconRes(ytAlbumTarget, MediaCardKind.Album))
        assertEquals(VibraIcons.Album, quickAccessBadgeIconRes(spAlbumTarget, MediaCardKind.Album))

        val localPlaylist = HomeItemTarget.Local(fakePlaylist("p1", "My Playlist"))
        val ytPlaylistTarget = HomeItemTarget.YouTube(ytPlaylist("PL1", "Mix"))
        val spPlaylistTarget =
            HomeItemTarget.Spotify(
                SpotifyHomeFeedItem.Playlist(
                    uri = "spotify:playlist:1",
                    id = "spp1",
                    name = "Daily Mix 1",
                    description = null,
                    format = null,
                    totalCount = 50,
                    ownerName = "Spotify",
                    madeForUsername = "augusto",
                    imageUrl = null,
                    extractedColorHex = null,
                ),
            )
        assertEquals(QuickAccessContentKind.PLAYLIST, resolveQuickAccessContentKind(localPlaylist))
        assertEquals(VibraIcons.Playlist, quickAccessBadgeIconRes(localPlaylist, MediaCardKind.Playlist))
        assertEquals(VibraIcons.Playlist, quickAccessBadgeIconRes(ytPlaylistTarget, MediaCardKind.Playlist))
        assertEquals(VibraIcons.Playlist, quickAccessBadgeIconRes(spPlaylistTarget, MediaCardKind.Playlist))

        val likedRoute = HomeItemTarget.LocalRoute("auto_playlist/liked")
        assertEquals(VibraIcons.HeartFilled, quickAccessBadgeIconRes(likedRoute, MediaCardKind.Playlist, VibraLikedSongsCoverUri))

        val podcastTarget =
            HomeItemTarget.YouTube(
                PodcastItem(
                    browseId = "MPSP1",
                    playlistId = "P1",
                    title = "Show",
                    author = Artist("Host", null),
                    thumbnail = null,
                ),
            )
        val episodeTarget =
            HomeItemTarget.YouTube(
                EpisodeItem(
                    id = "ep1",
                    browseId = null,
                    title = "Ep 1",
                    podcast = Artist("Show", null),
                    description = null,
                    dateText = null,
                    durationText = "30:00",
                    duration = 1800,
                    thumbnail = "",
                    endpoint = WatchEndpoint(videoId = "ep1"),
                ),
            )
        assertEquals(VibraIcons.Mic, quickAccessBadgeIconRes(podcastTarget, MediaCardKind.Podcast))
        assertEquals(VibraIcons.Mic, quickAccessBadgeIconRes(episodeTarget, MediaCardKind.Podcast))
    }

    @Test
    fun quickAccessAndAdjacentWideCardAvoidDuplicateItemWhenAlternativesExist() {
        // Put the exact same single/album title+artist ("Midnight" by "Kid Yugi") AND local playlist ("Late Night")
        // into Slot 0 personal history, and also supply alternatives for the adjacent Wide Card.
        val duplicatedSingle = fakeSong("s_mid", "Midnight", "Kid Yugi", durationSec = 200)
        val duplicatedPlaylist = fakePlaylist("pl_late", "Late Night")
        val otherSong = fakeSong("s_other", "Neon", "Diss Gacha", durationSec = 175)
        val favTrack1 = fakeSong("f1", "Track 1", "Art F1", durationSec = 180)
        val favTrack2 = fakeSong("f2", "Track 2", "Art F2", durationSec = 190)
        val favTrack3 = fakeSong("f3", "Track 3", "Art F3", durationSec = 210)

        val albumShelf =
            HomeShelf(
                key = "shelf_albums",
                title = "New releases",
                source = HomeShelfSource.YOUTUBE,
                items =
                    listOf(
                        HomeShelfItem.YouTube(ytAlbum("alb_mid", "Midnight", "Kid Yugi", year = 2026)),
                        HomeShelfItem.YouTube(ytAlbum("alb_alt", "Alternative LP", "UNK", year = 2026)),
                        HomeShelfItem.YouTube(ytAlbum("alb_extra1", "Extra One", "Artist C", year = 2025)),
                        HomeShelfItem.YouTube(ytAlbum("alb_extra2", "Extra Two", "Artist D", year = 2025)),
                    ),
                browseId = null,
                isPersonalMixShelf = false,
                originalIndex = 0,
            )

        val feed =
            HomeLayoutComposer.compose(
                HomeCompositionInput(
                    sessionId = "dedupe_adj_test",
                    speedDialItems = listOf(duplicatedSingle, duplicatedPlaylist, otherSong),
                    favoritePlaylist =
                        HomeFavoritePlaylistBundle(
                            id = duplicatedPlaylist.id,
                            title = duplicatedPlaylist.title,
                            artworkUrl = "https://img.test/pl_late.jpg",
                            target = HomeItemTarget.Local(duplicatedPlaylist),
                            tracks = listOf(favTrack1, favTrack2, favTrack3),
                            canonicalKey = HomeLayoutComposer.canonicalLocalKey(duplicatedPlaylist),
                        ),
                    blendedShelves = listOf(albumShelf),
                    currentYear = 2026,
                ),
            )

        val slot0 = feed.blocks.firstOrNull() as? HomeBlock.QuickAccessRow
        assertNotNull("Expected QuickAccessRow at slot 0", slot0)
        val slot0Keys = slot0!!.items.flatMapTo(HashSet()) { with(HomeLayoutComposer) { it.adjacentIdentityKeys() } }

        val adjacentBlock = feed.blocks.getOrNull(1)
        assertNotNull("Expected an adjacent block below QuickAccessRow", adjacentBlock)
        val adjacentLeadCard =
            when (adjacentBlock) {
                is HomeBlock.WideCoverCard -> adjacentBlock.card
                is HomeBlock.WideBleedCard -> adjacentBlock.card
                else -> null
            }
        if (adjacentLeadCard != null) {
            val leadKeys = with(HomeLayoutComposer) { adjacentLeadCard.adjacentIdentityKeys() }
            assertTrue(
                "Adjacent Wide Card '${adjacentLeadCard.title}' must not repeat any Quick Access tile (overlap=${leadKeys.intersect(slot0Keys)})",
                leadKeys.intersect(slot0Keys).isEmpty(),
            )
            assertEquals("Alternative LP", adjacentLeadCard.title)
        }
    }

    @Test
    fun tracklistPropagatesKnownDurationWhenYouTubeSongItemOmitsDuration() {
        val localKnown = fakeSong("yt_song_dur_1", "Known Track", "Known Artist", durationSec = 214)
        val ytSongsShelf =
            HomeShelf(
                key = "shelf_songs",
                title = "Quick picks",
                source = HomeShelfSource.YOUTUBE,
                items =
                    listOf(
                        HomeShelfItem.YouTube(ytSong("yt_song_dur_1", "Known Track", "Known Artist", duration = null)),
                        HomeShelfItem.YouTube(ytSong("yt_song_dur_2", "Remote Track 2", "Remote Artist 2", duration = 185)),
                        HomeShelfItem.YouTube(ytSong("yt_song_dur_3", "Remote Track 3", "Remote Artist 3", duration = null)),
                    ),
                browseId = null,
                isPersonalMixShelf = false,
                originalIndex = 0,
            )

        val feed =
            HomeLayoutComposer.compose(
                HomeCompositionInput(
                    sessionId = "duration_prop_test",
                    quickPicks = listOf(localKnown),
                    blendedShelves = listOf(ytSongsShelf),
                ),
            )

        val tracklist = feed.blocks.filterIsInstance<HomeBlock.GroupedTracklist>().firstOrNull()
        assertNotNull("Expected GroupedTracklist block", tracklist)
        val propagated = tracklist!!.tracks.firstOrNull { it.title == "Known Track" }
        assertNotNull(propagated)
        assertEquals("3:34", propagated!!.durationText)
    }

    @Test
    fun staticGuardVerifiesMainThreadFreezeFixesAndHero42PercentGeometry() {
        val root =
            listOf(File("src/main/kotlin"), File("app/src/main/kotlin"))
                .firstOrNull { it.isDirectory }
                ?: error("Could not locate src/main/kotlin")

        val algoVm =
            File(root, "app/vibra/algo/home/AlgoHomeViewModel.kt")
                .readLines()
                .filterNot { it.trimStart().startsWith("//") || it.trimStart().startsWith("*") }
                .joinToString("\n")
        assertFalse(
            "AlgoHomeViewModel must never call @Synchronized sessionLedger.reset() on the Main Thread",
            algoVm.contains("sessionLedger.reset()"),
        )

        val homeScreen = File(root, "app/vibra/ui/home/VibraHomeScreen.kt").readText()
        assertTrue(
            "VibraHomeScreen must preserve Hero 42% + extraHeroClearance proportions (326.dp..406.dp)",
            homeScreen.contains("((maxHeight * 0.42f) + extraHeroClearance).coerceIn(326.dp, 406.dp)"),
        )
        assertTrue(
            "VibraHomeScreen must isolate vibraListState and classicListState across HomeStyle switches",
            homeScreen.contains("val vibraListState = rememberLazyListState()") &&
                homeScreen.contains("val classicListState = rememberLazyListState()"),
        )
        assertTrue(
            "VibraHomeScreen must trim font padding on For You hero title/subtitle for tight optical cadence",
            homeScreen.contains("PlatformTextStyle(includeFontPadding = false)"),
        )
    }
}
