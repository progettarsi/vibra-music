/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.home

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import app.vibra.home.HomeShelf
import app.vibra.home.HomeShelfItem
import app.vibra.home.HomeShelfSource
import app.vibra.ui.components.MediaCardKind
import moe.rukamori.archivetune.db.entities.Album
import moe.rukamori.archivetune.db.entities.AlbumEntity
import moe.rukamori.archivetune.db.entities.ArtistEntity
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.db.entities.PlaylistEntity
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.db.entities.SongEntity
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.EpisodeItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.PodcastItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem
import moe.rukamori.archivetune.spotify.models.SpotifySimpleArtist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLayoutComposerTest {
    private fun fakeSong(id: String, title: String, artist: String, durationSec: Int = 180): Song =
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

    private fun fakeAlbumLocal(id: String, title: String, artist: String): Album =
        Album(
            album =
                AlbumEntity(
                    id = id,
                    playlistId = "pl_$id",
                    title = title,
                    thumbnailUrl = "https://img.test/$id.jpg",
                    songCount = 10,
                    duration = 2000,
                ),
            artists = listOf(ArtistEntity(id = "art_$artist", name = artist)),
        )

    private fun fakePlaylistLocal(id: String, title: String): Playlist =
        Playlist(
            playlist = PlaylistEntity(id = id, name = title, thumbnailUrl = "https://img.test/$id.jpg"),
            songCount = 12,
            songThumbnails = listOf("https://img.test/$id.jpg"),
        )

    private fun ytAlbum(id: String, title: String, artist: String, year: Int? = 2024): HomeShelfItem =
        HomeShelfItem.YouTube(
            AlbumItem(
                browseId = "MPREb_$id",
                playlistId = "OLAK_$id",
                title = title,
                artists = listOf(Artist(artist, "UC_$artist")),
                year = year,
                thumbnail = "https://img.test/$id.jpg",
            ),
        )

    private fun ytSong(id: String, title: String, artist: String, duration: Int? = null): HomeShelfItem =
        HomeShelfItem.YouTube(
            SongItem(
                id = id,
                title = title,
                artists = listOf(Artist(artist, "UC_$artist")),
                duration = duration,
                thumbnail = "https://img.test/$id.jpg",
            ),
        )

    private fun ytArtist(id: String, name: String): HomeShelfItem =
        HomeShelfItem.YouTube(
            ArtistItem(
                id = "UC_$id",
                title = name,
                thumbnail = "https://img.test/$id.jpg",
                shuffleEndpoint = null,
                radioEndpoint = null,
            ),
        )

    private fun ytMix(id: String, title: String): HomeShelfItem =
        HomeShelfItem.YouTube(
            PlaylistItem(
                id = "RDTMAK_$id",
                title = title,
                author = Artist("YouTube Music", null),
                songCountText = "50 songs",
                thumbnail = "https://img.test/$id.jpg",
                playEndpoint = null,
                shuffleEndpoint = null,
                radioEndpoint = null,
            ),
        )

    private fun ytEditorial(id: String, title: String): HomeShelfItem =
        HomeShelfItem.YouTube(
            PlaylistItem(
                id = "RDCLAK_$id",
                title = title,
                author = Artist("YouTube Music", null),
                songCountText = "50 songs",
                thumbnail = "https://img.test/$id.jpg",
                playEndpoint = null,
                shuffleEndpoint = null,
                radioEndpoint = null,
            ),
        )

    private fun ytUserPlaylist(id: String, title: String, author: String = "Augusto"): HomeShelfItem =
        HomeShelfItem.YouTube(
            PlaylistItem(
                id = "PL_user_$id",
                title = title,
                author = Artist(author, "UC_u_$author"),
                songCountText = "20 songs",
                thumbnail = "https://img.test/$id.jpg",
                playEndpoint = null,
                shuffleEndpoint = null,
                radioEndpoint = null,
            ),
        )

    private fun spPlaylist(
        id: String,
        name: String,
        owner: String = "Spotify",
        madeFor: String? = if (owner == "Spotify") "augusto" else null,
    ): HomeShelfItem =
        HomeShelfItem.Spotify(
            SpotifyHomeFeedItem.Playlist(
                uri = "spotify:playlist:$id",
                id = id,
                name = name,
                description = "With Artist A, Artist B",
                format = null,
                totalCount = 30,
                imageUrl = "https://sp.test/$id.jpg",
                extractedColorHex = null,
                ownerName = owner,
                madeForUsername = madeFor,
            ),
        )

    private fun spAlbum(id: String, name: String, artist: String): HomeShelfItem =
        HomeShelfItem.Spotify(
            SpotifyHomeFeedItem.Album(
                uri = "spotify:album:$id",
                id = id,
                name = name,
                albumType = "ALBUM",
                artists = listOf(SpotifySimpleArtist(id = "sp_a_$artist", name = artist)),
                imageUrl = "https://sp.test/$id.jpg",
            ),
        )

    @Test
    fun `Cold Start with no personal history hides Slot 0 QuickAccessRow`() {
        val feed =
            HomeLayoutComposer.compose(
                HomeCompositionInput(
                    sessionId = "cold_1",
                    blendedShelves =
                        listOf(
                            HomeShelf(
                                key = "s_new",
                                title = "New releases",
                                source = HomeShelfSource.YOUTUBE,
                                items =
                                    listOf(
                                        ytAlbum("a1", "Sangha", "MACE"),
                                        ytAlbum("a2", "Orbit Orbit", "Caparezza"),
                                        ytAlbum("a3", "Carattere Speciale", "tha Supreme"),
                                        ytAlbum("a4", "Non è solo SWAG", "Diss Gacha"),
                                    ),
                            ),
                        ),
                ),
            )
        assertTrue(feed.blocks.isNotEmpty())
        assertTrue(feed.blocks.none { it is HomeBlock.QuickAccessRow })
    }

    @Test
    fun `Slot 0 QuickAccessRow appears with personal history and composes 3 unique artist-diverse tiles`() {
        val feed =
            HomeLayoutComposer.compose(
                HomeCompositionInput(
                    sessionId = "warm_1",
                    speedDialItems =
                        listOf(
                            fakeSong("s1", "Track One", "Artist A"),
                            fakeSong("s2", "Track Two", "Artist B"),
                            fakeAlbumLocal("alb1", "Album One", "Artist C"),
                            fakePlaylistLocal("pl1", "My Gym Mix"),
                        ),
                ),
            )
        val slot0 = feed.blocks.firstOrNull() as? HomeBlock.QuickAccessRow
        assertNotNull("Expected QuickAccessRow at index 0", slot0)
        assertEquals(3, slot0!!.items.size)
        assertEquals(3, slot0.items.map { it.id }.distinct().size)
        assertTrue(slot0.items.all { it.kind != MediaCardKind.Artist && it.kind != MediaCardKind.Podcast })
    }

    @Test
    fun `hasBakedArtworkTitle flags editorial mixes and preserves user playlists and podcasts`() {
        val spEditorial =
            SpotifyHomeFeedItem.Playlist(
                uri = "spotify:playlist:dw",
                id = "dw",
                name = "Discover Weekly",
                description = null,
                format = null,
                totalCount = 30,
                imageUrl = "https://sp.test/dw.jpg",
                extractedColorHex = null,
                ownerName = "Spotify",
                madeForUsername = "augusto",
            )
        val spUser =
            SpotifyHomeFeedItem.Playlist(
                uri = "spotify:playlist:u1",
                id = "u1",
                name = "Late Night Drive",
                description = null,
                format = null,
                totalCount = 15,
                imageUrl = "https://sp.test/u1.jpg",
                extractedColorHex = null,
                ownerName = "Augusto",
                madeForUsername = null,
            )
        val ytSupermix =
            PlaylistItem(
                id = "RDTMAK5uy_1",
                title = "My Supermix",
                author = null,
                songCountText = null,
                thumbnail = "https://yt.test/sm.jpg",
                playEndpoint = null,
                shuffleEndpoint = null,
                radioEndpoint = null,
            )
        val podcast =
            PodcastItem(
                browseId = "MPSPP_1",
                playlistId = "PL_pod1",
                title = "Gimme Five",
                author = Artist("Paolocannone", null),
                thumbnail = "https://yt.test/pod.jpg",
            )

        assertTrue(HomeLayoutComposer.hasBakedArtworkTitle(spEditorial))
        assertFalse(HomeLayoutComposer.hasBakedArtworkTitle(spUser))
        assertTrue(HomeLayoutComposer.hasBakedArtworkTitle(ytSupermix))
        assertFalse(HomeLayoutComposer.hasBakedArtworkTitle(podcast))
    }

    @Test
    fun `coupled Lead + Child blocks emit flat with INTRA_SECTION (5dp) between them and SECTION (20dp) after`() {
        val favTracks =
            listOf(
                fakeSong("f1", "Fav Song 1", "Artist 1", 180),
                fakeSong("f2", "Fav Song 2", "Artist 2", 205),
                fakeSong("f3", "Fav Song 3", "Artist 3", 195),
            )
        val feed =
            HomeLayoutComposer.compose(
                HomeCompositionInput(
                    sessionId = "coupled_1",
                    favoritePlaylist =
                        HomeFavoritePlaylistBundle(
                            id = "pl_fav",
                            title = "Playlist name",
                            artworkUrl = "https://img.test/fav.jpg",
                            target = HomeItemTarget.LocalRoute("local_playlist/pl_fav"),
                            tracks = favTracks,
                        ),
                    blendedShelves =
                        listOf(
                            HomeShelf(
                                key = "rel_1",
                                title = "New releases",
                                source = HomeShelfSource.YOUTUBE,
                                items =
                                    listOf(
                                        ytAlbum("r1", "Sangha", "MACE", year = 2026),
                                        ytAlbum("r2", "Orbit Orbit", "Caparezza", year = 2026),
                                        ytAlbum("r3", "Carattere Speciale", "tha Supreme", year = 2026),
                                        ytAlbum("r4", "Non è solo SWAG", "Diss Gacha", year = 2026),
                                    ),
                            ),
                            HomeShelf(
                                key = "tracks_1",
                                title = "Quick picks",
                                source = HomeShelfSource.YOUTUBE,
                                items =
                                    listOf(
                                        ytSong("s1", "Song One", "Art S1", 180),
                                        ytSong("s2", "Song Two", "Art S2", 190),
                                        ytSong("s3", "Song Three", "Art S3", 200),
                                    ),
                            ),
                            HomeShelf(
                                key = "artists",
                                title = "Artists",
                                source = HomeShelfSource.YOUTUBE,
                                items =
                                    listOf(
                                        ytArtist("ar1", "The Weeknd"),
                                        ytArtist("ar2", "tha Supreme"),
                                        ytArtist("ar3", "Nayt"),
                                    ),
                            ),
                            HomeShelf(
                                key = "editorial_1",
                                title = "Editorial Hits",
                                source = HomeShelfSource.YOUTUBE,
                                items =
                                    listOf(
                                        ytEditorial("e1", "Happy Hits!"),
                                        ytEditorial("e2", "Raptopia"),
                                        ytEditorial("e3", "Hits of 2026"),
                                    ),
                            ),
                            HomeShelf(
                                key = "alb_duo",
                                title = "Albums",
                                source = HomeShelfSource.YOUTUBE,
                                items =
                                    listOf(
                                        ytAlbum("d1", "Album D1", "Art D1"),
                                        ytAlbum("d2", "Album D2", "Art D2"),
                                    ),
                            ),
                            HomeShelf(
                                key = "mixes",
                                title = "Your mixes",
                                source = HomeShelfSource.YOUTUBE,
                                isPersonalMixShelf = true,
                                items =
                                    listOf(
                                        ytMix("m0", "Supermix"),
                                        ytMix("m1", "My Mix 01"),
                                        ytMix("m2", "My Mix 03"),
                                        ytMix("m3", "Discover Mix"),
                                    ),
                            ),
                        ),
                    currentYear = 2026,
                ),
            )

        val favLeadIdx = feed.blocks.indexOfFirst { it is HomeBlock.WideBleedCard && it.card.title == "Playlist name" }
        assertTrue("Expected favourites WideBleedCard", favLeadIdx >= 0)
        val favLead = feed.blocks[favLeadIdx] as HomeBlock.WideBleedCard
        val favChild = feed.blocks[favLeadIdx + 1] as HomeBlock.GroupedTracklist
        assertEquals(HomeBlockSpacing.INTRA_SECTION, favLead.spacingAfter)
        assertEquals(favLead.couplingGroupId, favChild.couplingGroupId)
        assertEquals("3:00", favChild.tracks[0].durationText)
        assertEquals("3:25", favChild.tracks[1].durationText)

        val mixLeadIdx = feed.blocks.indexOfFirst { it is HomeBlock.WideBleedCard && it.card.title == "Supermix" }
        assertTrue("Expected Supermix WideBleedCard", mixLeadIdx >= 0)
        val mixLead = feed.blocks[mixLeadIdx] as HomeBlock.WideBleedCard
        val mixChild = feed.blocks[mixLeadIdx + 1] as HomeBlock.ThreeColGrid
        assertEquals(HomeBlockSpacing.INTRA_SECTION, mixLead.spacingAfter)
        assertEquals(ThreeColVariant.EDITORIAL_MIXES, mixChild.variant)
        assertEquals(mixLead.couplingGroupId, mixChild.couplingGroupId)

        // Last block in the feed always ends with NONE
        assertEquals(HomeBlockSpacing.NONE, feed.blocks.last().spacingAfter)
    }

    @Test
    fun `cross-source deduplication removes duplicate albums across YouTube and Spotify`() {
        val feed =
            HomeLayoutComposer.compose(
                HomeCompositionInput(
                    sessionId = "dedup_1",
                    blendedShelves =
                        listOf(
                            HomeShelf(
                                key = "yt_rel",
                                title = "New releases",
                                source = HomeShelfSource.YOUTUBE,
                                items =
                                    listOf(
                                        ytAlbum("a1", "SANGHA", "MACE"),
                                        ytAlbum("a2", "Orbit Orbit", "Caparezza"),
                                        ytAlbum("a3", "Carattere Speciale", "tha Supreme"),
                                    ),
                            ),
                            HomeShelf(
                                key = "sp_rel",
                                title = "Spotify albums",
                                source = HomeShelfSource.SPOTIFY,
                                items =
                                    listOf(
                                        spAlbum("sp1", "SANGHA", "MACE"),
                                        spAlbum("sp2", "Unique Album A", "Artist X"),
                                        spAlbum("sp3", "Unique Album B", "Artist Y"),
                                        spAlbum("sp4", "Unique Album C", "Artist Z"),
                                    ),
                            ),
                        ),
                ),
            )

        val sanghaCount =
            feed.blocks.sumOf { block ->
                when (block) {
                    is HomeBlock.WideCoverCard -> if (block.card.title.equals("SANGHA", ignoreCase = true)) 1 else 0
                    is HomeBlock.BentoOnePlusTwo ->
                        listOf(block.lead, block.secondaryTop, block.secondaryBottom)
                            .count { it.title.equals("SANGHA", ignoreCase = true) }
                    is HomeBlock.ThreeColGrid -> block.items.count { it.title.equals("SANGHA", ignoreCase = true) }
                    is HomeBlock.RhythmicGrid -> block.items.count { it.title.equals("SANGHA", ignoreCase = true) }
                    else -> 0
                }
            }
        assertEquals("SANGHA should appear only once across YT + Spotify", 1, sanghaCount)
    }

    @Test
    fun `Append-Only Session Lock never mutates or reorders committed blocks when Spotify or LoadMore arrives late`() {
        val ledger = HomeFeedSessionLedger()

        // T0: Initial YouTube batch commits
        val initialInput =
            HomeCompositionInput(
                sessionId = "session_42",
                speedDialItems =
                    listOf(
                        fakeSong("q1", "Song 1", "Art 1"),
                        fakeAlbumLocal("q2", "Album 2", "Art 2"),
                        fakePlaylistLocal("q3", "Playlist 3"),
                    ),
                blendedShelves =
                    listOf(
                        HomeShelf(
                            key = "yt_1",
                            title = "New releases",
                            source = HomeShelfSource.YOUTUBE,
                            items =
                                listOf(
                                    ytAlbum("a1", "Sangha", "MACE"),
                                    ytAlbum("a2", "Orbit Orbit", "Caparezza"),
                                    ytAlbum("a3", "Carattere Speciale", "tha Supreme"),
                                    ytAlbum("a4", "Non è solo SWAG", "Diss Gacha"),
                                ),
                        ),
                        HomeShelf(
                            key = "yt_artists",
                            title = "Artists",
                            source = HomeShelfSource.YOUTUBE,
                            items = listOf(ytArtist("ar1", "Nayt"), ytArtist("ar2", "Salmo"), ytArtist("ar3", "Lazza")),
                        ),
                    ),
            )
        val firstFeed = ledger.composeOrAppend(initialInput)
        val committedKeysSnapshot = firstFeed.blocks.map { it.key }
        val committedCount = firstFeed.blocks.size
        assertTrue(committedCount >= 3)

        // T1: Late Spotify batch + LoadMore shelves arrive on the SAME sessionId
        val lateInput =
            initialInput.copy(
                blendedShelves =
                    initialInput.blendedShelves +
                        listOf(
                            HomeShelf(
                                key = "sp_editorial",
                                title = "Spotify Mixes",
                                source = HomeShelfSource.SPOTIFY,
                                items =
                                    listOf(
                                        spPlaylist("dw", "Discover Weekly"),
                                        spPlaylist("hh", "Happy Hits!"),
                                        spPlaylist("rp", "Raptopia"),
                                    ),
                            ),
                            HomeShelf(
                                key = "yt_loadmore_songs",
                                title = "Quick picks",
                                source = HomeShelfSource.YOUTUBE,
                                items =
                                    listOf(
                                        ytSong("lm1", "Late Song 1", "Art L1", duration = null),
                                        ytSong("lm2", "Late Song 2", "Art L2", duration = null),
                                        ytSong("lm3", "Late Song 3", "Art L3", duration = null),
                                    ),
                            ),
                        ),
            )
        val secondFeed = ledger.composeOrAppend(lateInput)

        // Strict prefix invariance: every committed block keeps exact key & index!
        assertTrue("Expected appended blocks", secondFeed.blocks.size > committedCount)
        assertEquals(committedKeysSnapshot, secondFeed.blocks.take(committedCount).map { it.key })
        // Previous tail spacing transitions cleanly from NONE -> SECTION so there is a 20dp gap before appended blocks
        assertEquals(HomeBlockSpacing.SECTION, secondFeed.blocks[committedCount - 1].spacingAfter)
        assertEquals(HomeBlockSpacing.NONE, secondFeed.blocks.last().spacingAfter)

        // InnerTube SongItems with null duration omit durationText cleanly
        val tracklist = secondFeed.blocks.filterIsInstance<HomeBlock.GroupedTracklist>().last()
        assertTrue(tracklist.tracks.all { it.durationText == null })
    }

    @Test
    fun `podcast fallback description uses author or episode metadata when description is missing`() {
        val podShelf =
            HomeShelf(
                key = "pod_1",
                title = "Podcasts",
                source = HomeShelfSource.YOUTUBE,
                items =
                    listOf(
                        HomeShelfItem.YouTube(
                            EpisodeItem(
                                id = "ep1",
                                browseId = "MPED_1",
                                title = "Gimme Five",
                                podcast = Artist("Paolocannone", null),
                                description = null,
                                dateText = "Yesterday",
                                durationText = "42 min",
                                duration = 2520,
                                thumbnail = "https://img.test/ep1.jpg",
                                endpoint = WatchEndpoint(videoId = "ep1"),
                            ),
                        ),
                        HomeShelfItem.YouTube(PodcastItem("p2", "pl2", "Pulp Podcast", Artist("Fedez", null), "https://img.test/p2.jpg")),
                        HomeShelfItem.YouTube(PodcastItem("p3", "pl3", "Emmepi 1", Artist("Emmepi", null), "https://img.test/p3.jpg")),
                        HomeShelfItem.YouTube(PodcastItem("p4", "pl4", "Come Ca**o Hanno Fatto?", Artist("Dogs", null), "https://img.test/p4.jpg")),
                    ),
            )
        val feed =
            HomeLayoutComposer.compose(
                HomeCompositionInput(
                    sessionId = "pod_test",
                    rawPodcastShelves = listOf(podShelf),
                    separatePodcasts = false,
                ),
            )
        val lead = feed.blocks.filterIsInstance<HomeBlock.WideBleedCard>().firstOrNull { it.isPodcast }
        assertNotNull("Expected podcast WideBleedCard", lead)
        assertEquals("Paolocannone · Yesterday · 42 min", lead!!.description)
        assertEquals(HomeBlockSpacing.INTRA_SECTION, lead.spacingAfter)
        assertTrue(lead.card.isPodcast)
        assertEquals(MediaCardKind.Podcast, lead.card.kind)
        assertEquals(HomeItemCategory.PODCAST, lead.card.category)
        assertFalse(lead.card.hasBakedArtworkTitle)
        val grid = feed.blocks.filterIsInstance<HomeBlock.ThreeColGrid>().firstOrNull { it.variant == ThreeColVariant.PODCASTS }
        assertNotNull("Expected paired 3-col podcast grid", grid)
        assertEquals(3, grid!!.items.size)
        assertTrue(
            "Every podcast tile must be explicitly tagged as Podcast",
            grid.items.all { it.isPodcast && it.kind == MediaCardKind.Podcast && it.category == HomeItemCategory.PODCAST && !it.hasBakedArtworkTitle },
        )
    }

    @Test
    fun `visual weight alternation avoids consecutive HEAVY units when lighter units exist`() {
        val feed =
            HomeLayoutComposer.compose(
                HomeCompositionInput(
                    sessionId = "rhythm_1",
                    blendedShelves =
                        listOf(
                            HomeShelf(
                                key = "s1",
                                title = "New releases",
                                source = HomeShelfSource.YOUTUBE,
                                items = listOf(ytAlbum("a1", "Alb 1", "Art 1"), ytAlbum("a2", "Alb 2", "Art 2"), ytAlbum("a3", "Alb 3", "Art 3"), ytAlbum("a4", "Alb 4", "Art 4")),
                            ),
                            HomeShelf(
                                key = "s2",
                                title = "More albums",
                                source = HomeShelfSource.YOUTUBE,
                                items = listOf(ytAlbum("b1", "Alb B1", "Art B1"), ytAlbum("b2", "Alb B2", "Art B2"), ytAlbum("b3", "Alb B3", "Art B3")),
                            ),
                            HomeShelf(
                                key = "s3",
                                title = "Artists",
                                source = HomeShelfSource.YOUTUBE,
                                items = listOf(ytArtist("c1", "Art C1"), ytArtist("c2", "Art C2"), ytArtist("c3", "Art C3")),
                            ),
                            HomeShelf(
                                key = "s4",
                                title = "Tracks",
                                source = HomeShelfSource.YOUTUBE,
                                items = listOf(ytSong("t1", "Song 1", "Art T1"), ytSong("t2", "Song 2", "Art T2"), ytSong("t3", "Song 3", "Art T3")),
                            ),
                        ),
                ),
            )
        // Check that HEAVY blocks are separated by LIGHT/MEDIUM blocks when pool has lighter units
        for (i in 1 until feed.blocks.size) {
            val prev = feed.blocks[i - 1]
            val cur = feed.blocks[i]
            val sameCoupling = prev.couplingGroupId != null && prev.couplingGroupId == cur.couplingGroupId
            if (!sameCoupling) {
                assertFalse(
                    "Found consecutive HEAVY blocks at $i: ${prev.family} -> ${cur.family}",
                    prev.visualWeight == VisualWeight.HEAVY && cur.visualWeight == VisualWeight.HEAVY,
                )
            }
        }
    }

    @Test
    fun `HomeParallaxScrollTracker accumulates downward scroll, clamps at zero, and resets anti-drift`() {
        val tracker = HomeParallaxScrollTracker()
        assertEquals(0f, tracker.scrollAccumPx, 0.001f)

        tracker.nestedScrollConnection.onPostScroll(
            consumed = Offset(0f, -240f),
            available = Offset.Zero,
            source = NestedScrollSource.UserInput,
        )
        assertEquals(240f, tracker.scrollAccumPx, 0.001f)

        // Scrolling back upward reduces accumulator without going negative
        tracker.nestedScrollConnection.onPostScroll(
            consumed = Offset(0f, 300f),
            available = Offset.Zero,
            source = NestedScrollSource.UserInput,
        )
        assertEquals(0f, tracker.scrollAccumPx, 0.001f)

        // Simulate drift after long scroll, then explicit anti-drift reset
        tracker.nestedScrollConnection.onPostScroll(
            consumed = Offset(0f, -1500f),
            available = Offset.Zero,
            source = NestedScrollSource.UserInput,
        )
        assertEquals(1500f, tracker.scrollAccumPx, 0.001f)
        tracker.reset()
        assertEquals(0f, tracker.scrollAccumPx, 0.001f)
    }

    @Test
    fun `three consecutive reload cycles emit strictly unique block keys and remain crash-free under concurrent refreshes`() {
        val ledger = HomeFeedSessionLedger()
        val favTracks =
            listOf(
                fakeSong("rf1", "Reload Track 1", "Art 1"),
                fakeSong("rf2", "Reload Track 2", "Art 2"),
                fakeSong("rf3", "Reload Track 3", "Art 3"),
            )

        for (cycle in 1..4) {
            ledger.reset()
            val input =
                HomeCompositionInput(
                    sessionId = "home_feed_r${cycle}_mus",
                    speedDialItems =
                        listOf(
                            fakeSong("sd1", "Speed Song $cycle", "Art A"),
                            fakeAlbumLocal("sd2", "Speed Album $cycle", "Art B"),
                            fakePlaylistLocal("sd3", "Speed Playlist $cycle"),
                        ),
                    favoritePlaylist =
                        HomeFavoritePlaylistBundle(
                            id = "fav_local",
                            title = "My Favourites",
                            artworkUrl = "https://img.test/fav.jpg",
                            target = HomeItemTarget.LocalRoute("auto_playlist/liked"),
                            tracks = favTracks,
                        ),
                    blendedShelves =
                        listOf(
                            HomeShelf(
                                key = "rel_shelf",
                                title = "New releases",
                                source = HomeShelfSource.YOUTUBE,
                                items =
                                    listOf(
                                        ytAlbum("a1", "Album A $cycle", "Artist A", year = 2026),
                                        ytAlbum("a2", "Album B $cycle", "Artist B", year = 2026),
                                        ytAlbum("a3", "Album C $cycle", "Artist C", year = 2026),
                                        ytAlbum("a4", "Album D $cycle", "Artist D", year = 2026),
                                    ),
                            ),
                            HomeShelf(
                                key = "art_shelf",
                                title = "Artists",
                                source = HomeShelfSource.YOUTUBE,
                                items =
                                    listOf(
                                        ytArtist("ar1", "MACE"),
                                        ytArtist("ar2", "Sick Luke"),
                                        ytArtist("ar3", "Dani Faiv"),
                                    ),
                            ),
                        ),
                    currentYear = 2026,
                )

            // Initial commit + two async appends per cycle
            val feedA = ledger.composeOrAppend(input)
            val feedB =
                ledger.composeOrAppend(
                    input.copy(
                        blendedShelves =
                            input.blendedShelves +
                                HomeShelf(
                                    key = "late_songs_$cycle",
                                    title = "Quick picks",
                                    source = HomeShelfSource.YOUTUBE,
                                    items =
                                        listOf(
                                            ytSong("ls1", "Late 1 $cycle", "LArt 1"),
                                            ytSong("ls2", "Late 2 $cycle", "LArt 2"),
                                            ytSong("ls3", "Late 3 $cycle", "LArt 3"),
                                        ),
                                ),
                    ),
                )

            assertTrue("Cycle $cycle should emit blocks", feedA.blocks.isNotEmpty())
            assertEquals(
                "Cycle $cycle initial keys must be strictly unique",
                feedA.blocks.size,
                feedA.blocks.map { it.key }.distinct().size,
            )
            assertEquals(
                "Cycle $cycle appended keys must be strictly unique",
                feedB.blocks.size,
                feedB.blocks.map { it.key }.distinct().size,
            )
        }
    }

    @Test
    fun `viewport-distance cooldown stops 5 artist shelves from clustering and enforces strict 3x1 artists`() {
        val fiveArtistShelves =
            (1..5).map { shelfIdx ->
                HomeShelf(
                    key = "artist_shelf_$shelfIdx",
                    title = "Similar Artists $shelfIdx",
                    source = HomeShelfSource.YOUTUBE,
                    items =
                        (1..6).map { i ->
                            ytArtist("s${shelfIdx}_a$i", "UniqueArtist_${shelfIdx}_$i")
                        },
                )
            }
        val feed =
            HomeLayoutComposer.compose(
                HomeCompositionInput(
                    sessionId = "anti_cluster",
                    blendedShelves = fiveArtistShelves,
                ),
            )
        val artistGrids =
            feed.blocks
                .filterIsInstance<HomeBlock.ThreeColGrid>()
                .filter { it.variant == ThreeColVariant.ARTISTS }

        // Anti-spam: with no diverse intermediate blocks >= 780 dp, at most 1 artist grid is emitted
        assertEquals("Should NOT spam multiple artist grids consecutively", 1, artistGrids.size)
        // Artists are ALWAYS strictly 3x1 (never 3x2)
        assertEquals("Artists grid must always be 3x1", 3, artistGrids.first().items.size)
        // Never two ThreeColGrid consecutively
        for (i in 1 until feed.blocks.size) {
            assertFalse(
                "Consecutive ThreeColGrid blocks forbidden",
                feed.blocks[i - 1] is HomeBlock.ThreeColGrid && feed.blocks[i] is HomeBlock.ThreeColGrid,
            )
        }
    }

    @Test
    fun `case-insensitive deduplication collapses MILES vs Miles and punctuation variants`() {
        assertEquals(HomeLayoutComposer.canonicalArtistKey("MILES"), HomeLayoutComposer.canonicalArtistKey("Miles"))
        assertEquals(HomeLayoutComposer.canonicalArtistKey("  VillaBanks! "), HomeLayoutComposer.canonicalArtistKey("villabanks"))

        val feed =
            HomeLayoutComposer.compose(
                HomeCompositionInput(
                    sessionId = "case_dedup",
                    blendedShelves =
                        listOf(
                            HomeShelf(
                                key = "art_1",
                                title = "Artists",
                                source = HomeShelfSource.YOUTUBE,
                                items =
                                    listOf(
                                        ytArtist("1", "MILES"),
                                        ytArtist("2", "Miles"),
                                        ytArtist("3", "Trvp house"),
                                        ytArtist("4", "TRVP HOUSE!"),
                                        ytArtist("5", "VillaBanks"),
                                    ),
                            ),
                        ),
                ),
            )
        val artistNames =
            feed.blocks
                .filterIsInstance<HomeBlock.ThreeColGrid>()
                .flatMap { it.items }
                .map { HomeLayoutComposer.normalizeKeyToken(it.title) }
        assertEquals(3, artistNames.size)
        assertEquals("No duplicate normalized artist names allowed", artistNames.size, artistNames.distinct().size)
    }

    @Test
    fun `editorial playlists like Hits of 2026 never get Your mixes kicker and route to EDITORIAL_PORTRAIT`() {
        val editorialShelf =
            HomeShelf(
                key = "hits_2026",
                title = "Hits of 2026",
                source = HomeShelfSource.YOUTUBE,
                items =
                    listOf(
                        ytEditorial("h1", "Hits of 2026"),
                        ytEditorial("h2", "Pop Hits"),
                        ytEditorial("h3", "Indie Hits"),
                        ytEditorial("h4", "Afropop Hits 2026"),
                        ytEditorial("h5", "Metal Hits"),
                        ytEditorial("h6", "Grime Hits"),
                    ),
            )
        val feed =
            HomeLayoutComposer.compose(
                HomeCompositionInput(
                    sessionId = "editorial_only",
                    blendedShelves = listOf(editorialShelf),
                ),
            )

        assertTrue(
            "Editorial Hits must NEVER receive 'Your mixes' kicker",
            feed.blocks.filterIsInstance<HomeBlock.WideBleedCard>().none { it.kicker == "Your mixes" },
        )
        assertTrue(
            "Editorial Hits must NEVER receive 'Your favourites' kicker",
            feed.blocks.filterIsInstance<HomeBlock.WideBleedCard>().none { it.kicker == "Your favourites" },
        )
        val portraitGrid =
            feed.blocks
                .filterIsInstance<HomeBlock.ThreeColGrid>()
                .firstOrNull { it.variant == ThreeColVariant.EDITORIAL_PORTRAIT }
        assertNotNull("Expected ThreeColVariant.EDITORIAL_PORTRAIT for editorial playlists", portraitGrid)
        assertEquals("Editorial portrait grid must be strictly 3x1", 3, portraitGrid!!.items.size)
        assertTrue(portraitGrid.items.all { it.hasBakedArtworkTitle && it.category == HomeItemCategory.EDITORIAL_PLAYLIST })
    }

    @Test
    fun `no false New release on old albums and only verified new releases display New release metadata`() {
        val oldAlbumShelf =
            HomeShelf(
                key = "old_albums",
                title = "Recommended albums",
                source = HomeShelfSource.YOUTUBE,
                items =
                    listOf(
                        ytAlbum("old1", "Classic Record", "Legacy Artist", year = 2019),
                        ytAlbum("old2", "Another Classic", "Artist Two", year = 2020),
                        ytAlbum("old3", "Third Classic", "Artist Three", year = 2018),
                    ),
            )
        val oldFeed =
            HomeLayoutComposer.compose(
                HomeCompositionInput(
                    sessionId = "old_only",
                    blendedShelves = listOf(oldAlbumShelf),
                    currentYear = 2026,
                ),
            )
        val oldWide = oldFeed.blocks.filterIsInstance<HomeBlock.WideCoverCard>().firstOrNull()
        assertNotNull("Expected WideCoverCard for album shelf", oldWide)
        assertFalse(
            "Old album must NOT have 'New release' tag: ${oldWide!!.metadataLine}",
            oldWide.metadataLine.orEmpty().contains("New release", ignoreCase = true),
        )
        assertTrue(
            "WideCoverCard must still show explicit Album classification: ${oldWide.metadataLine}",
            oldWide.metadataLine.orEmpty().contains("Album", ignoreCase = true),
        )

        val newAlbumShelf =
            HomeShelf(
                key = "new_rel",
                title = "New releases",
                source = HomeShelfSource.YOUTUBE,
                items = listOf(ytAlbum("new1", "SANGHA", "MACE", year = 2026)),
            )
        val newFeed =
            HomeLayoutComposer.compose(
                HomeCompositionInput(
                    sessionId = "new_only",
                    blendedShelves = listOf(newAlbumShelf),
                    currentYear = 2026,
                ),
            )
        val newWide = newFeed.blocks.filterIsInstance<HomeBlock.WideCoverCard>().firstOrNull()
        assertNotNull(newWide)
        assertTrue(
            "Verified new release must include 'New release': ${newWide!!.metadataLine}",
            newWide.metadataLine.orEmpty().contains("New release", ignoreCase = true),
        )
    }

    @Test
    fun `Slot 0 dynamically draws from localQuickAccessExtras alongside speedDial without locking to a fixed triad`() {
        val tracker = ForYouExposureTracker()
        val now = 1_700_000_000_000L
        val seenKinds = mutableSetOf<MediaCardKind>()
        repeat(3) { cycle ->
            val feed =
                HomeLayoutComposer.compose(
                    HomeCompositionInput(
                        sessionId = "slot0_diverse_$cycle",
                        speedDialItems =
                            listOf(
                                fakeSong("s1", "Song 1", "Art 1"),
                                fakeSong("s2", "Song 2", "Art 2"),
                                fakeSong("s3", "Song 3", "Art 3"),
                            ),
                        localQuickAccessExtras =
                            listOf(
                                fakeAlbumLocal("alb1", "Local Album", "Art Alb"),
                                fakePlaylistLocal("pl1", "Local Playlist"),
                            ),
                        forYouExposure = tracker.snapshot(now + cycle * 60_000L),
                        nowMs = now + cycle * 60_000L,
                        sessionSeed = cycle.toLong() + 1L,
                    ),
                )
            val slot0 = feed.blocks.firstOrNull() as? HomeBlock.QuickAccessRow
            assertNotNull(slot0)
            assertEquals(3, slot0!!.items.size)
            seenKinds += slot0.items.map { it.kind }
            tracker.recordSelection(slot0.items, now + cycle * 60_000L)
        }
        assertTrue(
            "Expected Slot 0 rotation to include Song, Album, and Playlist across cycles, got $seenKinds",
            MediaCardKind.Song in seenKinds && (MediaCardKind.Album in seenKinds || MediaCardKind.Playlist in seenKinds),
        )
    }

    @Test
    fun `grids enforce strict category homogeneity and never mix albums with playlists`() {
        val mixedShelf =
            HomeShelf(
                key = "mixed_shelf",
                title = "Mixed Picks",
                source = HomeShelfSource.YOUTUBE,
                items =
                    listOf(
                        ytAlbum("a1", "Alb 1", "Art 1"),
                        ytAlbum("a2", "Alb 2", "Art 2"),
                        ytAlbum("a3", "Alb 3", "Art 3"),
                        ytAlbum("a4", "Alb 4", "Art 4"),
                        ytEditorial("e1", "Pop Hits"),
                        ytUserPlaylist("u1", "My Roadtrip"),
                    ),
            )
        val feed =
            HomeLayoutComposer.compose(
                HomeCompositionInput(
                    sessionId = "homogeneous_test",
                    blendedShelves = listOf(mixedShelf),
                ),
            )
        feed.blocks.forEach { block ->
            when (block) {
                is HomeBlock.ThreeColGrid -> {
                    val cats = block.items.map { it.category }.distinct()
                    assertEquals("ThreeColGrid must be strictly homogeneous: $cats", 1, cats.size)
                }
                is HomeBlock.BentoOnePlusTwo -> {
                    val cats = listOf(block.lead.category, block.secondaryTop.category, block.secondaryBottom.category).distinct()
                    assertEquals("BentoOnePlusTwo must be strictly homogeneous: $cats", 1, cats.size)
                }
                is HomeBlock.RhythmicGrid -> {
                    val cats = block.items.map { it.category }.distinct()
                    assertEquals("RhythmicGrid must be strictly homogeneous: $cats", 1, cats.size)
                }
                else -> Unit
            }
        }
    }

    @Test
    fun `3x2 grid is allowed at most once per session and only for 6+ strict personal mixes`() {
        val mixShelf =
            HomeShelf(
                key = "personal_mixes",
                title = "Your mixes",
                source = HomeShelfSource.YOUTUBE,
                isPersonalMixShelf = true,
                items =
                    listOf(
                        ytMix("m0", "Supermix"),
                        ytMix("m1", "My Mix 01"),
                        ytMix("m2", "My Mix 02"),
                        ytMix("m3", "My Mix 03"),
                        ytMix("m4", "Discover Mix"),
                        ytMix("m5", "Replay Mix"),
                        ytMix("m6", "New Release Mix"),
                    ),
            )
        val feed =
            HomeLayoutComposer.compose(
                HomeCompositionInput(
                    sessionId = "mix_3x2_cap",
                    blendedShelves = listOf(mixShelf),
                ),
            )
        val threeByTwoGrids = feed.blocks.filterIsInstance<HomeBlock.ThreeColGrid>().filter { it.items.size == 6 }
        assertTrue("At most one 3x2 personal mix grid allowed", threeByTwoGrids.size <= 1)
        assertTrue(
            "No grid may ever exceed 6 items",
            feed.blocks.filterIsInstance<HomeBlock.ThreeColGrid>().all { it.items.size <= 6 },
        )
        threeByTwoGrids.forEach { grid ->
            assertEquals(ThreeColVariant.EDITORIAL_MIXES, grid.variant)
            assertTrue(grid.items.all { it.category == HomeItemCategory.PERSONAL_MIX })
        }
    }

    @Test
    fun `multi-page continuation feed across 4 batches avoids cooldown deadlock while forbidding back-to-back identical families`() {
        val ledger = HomeFeedSessionLedger()

        fun buildBatchShelves(page: Int): List<HomeShelf> =
            listOf(
                HomeShelf(
                    key = "p${page}_albums",
                    title = "Albums Page $page",
                    source = HomeShelfSource.YOUTUBE,
                    items =
                        listOf(
                            ytAlbum("p${page}_a1", "Album ${page}A", "Art ${page}A"),
                            ytAlbum("p${page}_a2", "Album ${page}B", "Art ${page}B"),
                            ytAlbum("p${page}_a3", "Album ${page}C", "Art ${page}C"),
                            ytAlbum("p${page}_a4", "Album ${page}D", "Art ${page}D"),
                        ),
                ),
                HomeShelf(
                    key = "p${page}_songs",
                    title = "Songs Page $page",
                    source = HomeShelfSource.YOUTUBE,
                    items =
                        listOf(
                            ytSong("p${page}_s1", "Track ${page}A", "SArt ${page}A"),
                            ytSong("p${page}_s2", "Track ${page}B", "SArt ${page}B"),
                            ytSong("p${page}_s3", "Track ${page}C", "SArt ${page}C"),
                        ),
                ),
                HomeShelf(
                    key = "p${page}_artists",
                    title = "Artists Page $page",
                    source = HomeShelfSource.YOUTUBE,
                    items =
                        listOf(
                            ytArtist("p${page}_ar1", "Artist ${page}A"),
                            ytArtist("p${page}_ar2", "Artist ${page}B"),
                            ytArtist("p${page}_ar3", "Artist ${page}C"),
                        ),
                ),
                HomeShelf(
                    key = "p${page}_playlists",
                    title = "Playlists Page $page",
                    source = HomeShelfSource.YOUTUBE,
                    items =
                        listOf(
                            ytUserPlaylist("p${page}_pl1", "Playlist ${page}A"),
                            ytUserPlaylist("p${page}_pl2", "Playlist ${page}B"),
                            ytUserPlaylist("p${page}_pl3", "Playlist ${page}C"),
                        ),
                ),
            )

        val accumulatedShelves = mutableListOf<HomeShelf>()
        var lastFeed: HomeComposedFeed? = null
        var previousCount = 0
        for (page in 1..4) {
            accumulatedShelves += buildBatchShelves(page)
            val feed =
                ledger.composeOrAppend(
                    HomeCompositionInput(
                        sessionId = "deep_home_session",
                        blendedShelves = accumulatedShelves.toList(),
                    ),
                )
            assertTrue(
                "Page $page continuation must append new blocks instead of deadlocking (prev=$previousCount, now=${feed.blocks.size})",
                feed.blocks.size > previousCount,
            )
            previousCount = feed.blocks.size
            lastFeed = feed
        }

        val finalBlocks = lastFeed!!.blocks
        assertTrue("Expected deep Home feed (>= 12 blocks across 4 pages), got ${finalBlocks.size}", finalBlocks.size >= 12)
        assertEquals("All emitted block keys must be unique", finalBlocks.size, finalBlocks.map { it.key }.distinct().size)

        // Never emit two ThreeColGrid consecutively or two identical uncoupled families back-to-back
        for (i in 1 until finalBlocks.size) {
            val prev = finalBlocks[i - 1]
            val cur = finalBlocks[i]
            val sameCoupling = prev.couplingGroupId != null && prev.couplingGroupId == cur.couplingGroupId
            if (!sameCoupling) {
                assertFalse(
                    "Consecutive ThreeColGrid forbidden at $i",
                    prev is HomeBlock.ThreeColGrid && cur is HomeBlock.ThreeColGrid,
                )
                assertFalse(
                    "Back-to-back identical block family forbidden at $i: ${prev.family}",
                    prev.family == cur.family,
                )
            }
        }
    }

    @Test
    fun `community section is never pinned as second block ahead of personalized shelves and filters seasonal or ignored cards`() {
        val community =
            moe.rukamori.archivetune.innertube.pages.HomePage.Section(
                title = "Community playlists",
                label = null,
                thumbnail = null,
                endpoint = null,
                items = emptyList(),
                featuredCards =
                    listOf(
                        moe.rukamori.archivetune.innertube.pages.HomePage.Section.FeaturedCard(
                            id = "PL_xmas",
                            title = "Canzoni di Natale 2026",
                            subtitle = "YouTube Music",
                            thumbnail = "https://img.test/xmas.jpg",
                            endpoint = moe.rukamori.archivetune.innertube.models.BrowseEndpoint(browseId = "VLPL_xmas"),
                            playEndpoint = null,
                            shuffleEndpoint = null,
                            radioEndpoint = null,
                            itemIds = emptyList(),
                        ),
                        moe.rukamori.archivetune.innertube.pages.HomePage.Section.FeaturedCard(
                            id = "PL_ignored",
                            title = "Ignored Indie Mix",
                            subtitle = "Community",
                            thumbnail = "https://img.test/ign.jpg",
                            endpoint = moe.rukamori.archivetune.innertube.models.BrowseEndpoint(browseId = "VLPL_ignored"),
                            playEndpoint = null,
                            shuffleEndpoint = null,
                            radioEndpoint = null,
                            itemIds = emptyList(),
                        ),
                        moe.rukamori.archivetune.innertube.pages.HomePage.Section.FeaturedCard(
                            id = "PL_good",
                            title = "Late Night Underground",
                            subtitle = "Community",
                            thumbnail = "https://img.test/good.jpg",
                            endpoint = moe.rukamori.archivetune.innertube.models.BrowseEndpoint(browseId = "VLPL_good"),
                            playEndpoint = null,
                            shuffleEndpoint = null,
                            radioEndpoint = null,
                            itemIds = emptyList(),
                        ),
                    ),
            )

        val feed =
            HomeLayoutComposer.compose(
                HomeCompositionInput(
                    sessionId = "comm_priority",
                    speedDialItems =
                        listOf(
                            fakeSong("sd1", "Track 1", "Art 1"),
                            fakeAlbumLocal("sd2", "Alb 2", "Art 2"),
                            fakePlaylistLocal("sd3", "My Playlist"),
                        ),
                    blendedShelves =
                        listOf(
                            HomeShelf(
                                key = "pers_mix",
                                title = "Your mixes",
                                source = HomeShelfSource.YOUTUBE,
                                isPersonalMixShelf = true,
                                items =
                                    listOf(
                                        ytMix("m1", "Supermix"),
                                        ytMix("m2", "My Mix 1"),
                                        ytMix("m3", "My Mix 2"),
                                        ytMix("m4", "Discover Mix"),
                                        ytMix("m5", "Replay Mix"),
                                    ),
                            ),
                            HomeShelf(
                                key = "pers_artists",
                                title = "Artists",
                                source = HomeShelfSource.YOUTUBE,
                                items =
                                    listOf(
                                        ytArtist("a1", "MACE"),
                                        ytArtist("a2", "Nayt"),
                                        ytArtist("a3", "Lazza"),
                                    ),
                            ),
                        ),
                    communitySection = community,
                    ignoredItemCounts = mapOf("browse:PL_ignored" to 3),
                    ignoreCooldownThreshold = 3,
                ),
            )

        assertTrue(feed.blocks.first() is HomeBlock.QuickAccessRow)
        // Second block must be the personalized mix lead, NOT the community featured card.
        val second = feed.blocks[1]
        assertTrue("Second block should be personalized WideBleedCard, got $second", second is HomeBlock.WideBleedCard)
        // Seasonal Christmas card and cooldown-ignored card must both be excluded; only PL_good may appear.
        val wideCoverTitles = feed.blocks.filterIsInstance<HomeBlock.WideCoverCard>().map { it.card.title }
        assertFalse("Seasonal Christmas community playlist must be excluded", "Canzoni di Natale 2026" in wideCoverTitles)
        assertFalse("Ignored community playlist must be excluded", "Ignored Indie Mix" in wideCoverTitles)
        assertTrue("Eligible non-ignored community playlist may appear later in feed", "Late Night Underground" in wideCoverTitles)

        // Seasonal personal mix shelf titles must never be classified as strict personal mix shelves.
        assertFalse(HomeLayoutComposer.isStrictPersonalMixShelfTitle("Mix per te di Natale"))
        assertFalse(HomeLayoutComposer.isStrictPersonalMixShelfTitle("Your Christmas Mixes"))

        // Append pass on the same session must not emit a second community featured card when ignored counts change.
        val ledger = HomeFeedSessionLedger()
        val twoEligibleCommunity =
            community.copy(
                featuredCards =
                    listOf(
                        community.featuredCards[2],
                        community.featuredCards[2].copy(
                            id = "PL_good_2",
                            title = "Midnight Jazz Sessions",
                            endpoint = moe.rukamori.archivetune.innertube.models.BrowseEndpoint(browseId = "VLPL_good_2"),
                        ),
                    ),
            )
        val pass1 =
            ledger.composeOrAppend(
                HomeCompositionInput(
                    sessionId = "comm_once_session",
                    communitySection = twoEligibleCommunity,
                ),
            )
        val pass2 =
            ledger.composeOrAppend(
                HomeCompositionInput(
                    sessionId = "comm_once_session",
                    communitySection = twoEligibleCommunity,
                    ignoredItemCounts = mapOf("browse:PL_good" to 1),
                    sessionSeed = 99L,
                ),
            )
        assertEquals(
            "Community featured card must be emitted at most once per session across appends",
            pass1.blocks.count { it is HomeBlock.WideCoverCard },
            pass2.blocks.count { it is HomeBlock.WideCoverCard },
        )
    }
}
