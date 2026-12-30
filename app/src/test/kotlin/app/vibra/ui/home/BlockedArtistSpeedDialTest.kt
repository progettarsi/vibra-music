/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.home

import java.time.LocalDateTime
import moe.rukamori.archivetune.db.entities.Album
import moe.rukamori.archivetune.db.entities.AlbumEntity
import moe.rukamori.archivetune.db.entities.Artist
import moe.rukamori.archivetune.db.entities.ArtistEntity
import moe.rukamori.archivetune.db.entities.LocalItem
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.db.entities.PlaylistEntity
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.db.entities.SongEntity
import moe.rukamori.archivetune.extensions.filterBlockedArtists
import moe.rukamori.archivetune.extensions.filterBlockedLocalArtists
import moe.rukamori.archivetune.extensions.hasBlockedArtist
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.Artist as YTArtist
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.pages.HomePage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockedArtistSpeedDialTest {
    private val blockedAt = LocalDateTime.of(2026, 1, 1, 12, 0)

    private fun localSong(
        id: String,
        title: String,
        artists: List<ArtistEntity>,
    ): Song =
        Song(
            song =
                SongEntity(
                    id = id,
                    title = title,
                    duration = 190,
                    thumbnailUrl = "https://img.test/$id.jpg",
                ),
            artists = artists,
        )

    private fun localAlbum(
        id: String,
        title: String,
        artists: List<ArtistEntity>,
    ): Album =
        Album(
            album =
                AlbumEntity(
                    id = id,
                    playlistId = "pl_$id",
                    title = title,
                    thumbnailUrl = "https://img.test/$id.jpg",
                    songCount = 8,
                    duration = 1600,
                ),
            artists = artists,
        )

    private fun localArtist(
        id: String,
        name: String,
        blocked: Boolean,
    ): Artist =
        Artist(
            artist =
                ArtistEntity(
                    id = id,
                    name = name,
                    blockedAt = if (blocked) blockedAt else null,
                ),
            songCount = 4,
        )

    private fun localPlaylist(
        id: String,
        title: String,
    ): Playlist =
        Playlist(
            playlist = PlaylistEntity(id = id, name = title, thumbnailUrl = "https://img.test/$id.jpg"),
            songCount = 10,
            songThumbnails = listOf("https://img.test/$id.jpg"),
        )

    @Test
    fun `hasBlockedArtist detects blocked primary, featured, album, and artist entities while keeping playlists`() {
        val allowed = ArtistEntity(id = "UC_ok", name = "Allowed")
        val blockedByFlag = ArtistEntity(id = "UC_flag", name = "Blocked Flag", blockedAt = blockedAt)
        val blockedByIdOnly = ArtistEntity(id = "UC_id", name = "Blocked ID")

        val items: List<LocalItem> =
            listOf(
                localSong("s_ok", "Clean Track", listOf(allowed)),
                localSong("s_feat_blocked", "Collab Track", listOf(allowed, blockedByFlag)),
                localSong("s_id_blocked", "Id Blocked Track", listOf(blockedByIdOnly)),
                localAlbum("a_blocked", "Blocked Album", listOf(blockedByFlag)),
                localArtist("UC_flag", "Blocked Flag", blocked = true),
                localArtist("UC_ok", "Allowed", blocked = false),
                localPlaylist("pl_1", "My Mix"),
            )

        val filtered = items.filterBlockedLocalArtists(blockedArtistIds = setOf("UC_id"))
        assertEquals(listOf("s_ok", "UC_ok", "pl_1"), filtered.map { it.id })
        assertTrue(items[1].hasBlockedArtist())
        assertTrue(items[2].hasBlockedArtist(setOf("UC_id")))
        assertFalse(items[6].hasBlockedArtist(setOf("UC_id", "UC_flag")))
    }

    @Test
    fun `HomePage filterBlockedArtists removes blocked items, prunes featured card itemIds, and drops empty sections`() {
        val allowedSong =
            SongItem(
                id = "yt_ok",
                title = "Good Song",
                artists = listOf(YTArtist("Good Artist", "UC_good")),
                thumbnail = "https://img.test/ok.jpg",
            )
        val blockedSong =
            SongItem(
                id = "yt_blk",
                title = "Blocked Song",
                artists = listOf(YTArtist("Good Artist", "UC_good"), YTArtist("Bad Artist", "UC_bad")),
                thumbnail = "https://img.test/blk.jpg",
            )
        val blockedAlbum =
            AlbumItem(
                browseId = "MPREb_blk",
                playlistId = "OLAK_blk",
                title = "Blocked Album",
                artists = listOf(YTArtist("Bad Artist", "UC_bad")),
                thumbnail = "https://img.test/alb.jpg",
            )
        val blockedArtist =
            ArtistItem(
                id = "UC_bad",
                title = "Bad Artist",
                thumbnail = "https://img.test/art.jpg",
                shuffleEndpoint = null,
                radioEndpoint = null,
            )

        val page =
            HomePage(
                chips = null,
                sections =
                    listOf(
                        HomePage.Section(
                            title = "Mixed",
                            label = null,
                            thumbnail = null,
                            endpoint = null,
                            items = listOf(allowedSong, blockedSong, blockedAlbum),
                            featuredCards =
                                listOf(
                                    HomePage.Section.FeaturedCard(
                                        id = "card_1",
                                        title = "Community Mix",
                                        subtitle = null,
                                        thumbnail = null,
                                        endpoint = null,
                                        playEndpoint = null,
                                        shuffleEndpoint = null,
                                        radioEndpoint = null,
                                        itemIds = listOf("yt_ok", "yt_blk"),
                                    ),
                                ),
                        ),
                        HomePage.Section(
                            title = "Only Blocked",
                            label = null,
                            thumbnail = null,
                            endpoint = null,
                            items = listOf(blockedArtist),
                        ),
                    ),
            )

        val filtered = page.filterBlockedArtists(setOf("UC_bad"))
        assertEquals(1, filtered.sections.size)
        assertEquals(listOf("yt_ok"), filtered.sections.first().items.map { it.id })
        assertEquals(listOf("yt_ok"), filtered.sections.first().featuredCards.first().itemIds)
    }

    @Test
    fun `Slot 0 Speed Dial QuickAccessRow excludes blocked artists across all local entry pools`() {
        val blockedArtist = ArtistEntity(id = "UC_blocked", name = "Blocked Band", blockedAt = blockedAt)
        val okA = ArtistEntity(id = "UC_a", name = "Artist A")
        val okB = ArtistEntity(id = "UC_b", name = "Artist B")
        val okC = ArtistEntity(id = "UC_c", name = "Artist C")

        val blockedSpeedDialSong = localSong("sd_blocked", "Blocked Speed Dial Song", listOf(blockedArtist))
        val blockedKeepListeningAlbum = localAlbum("kl_blocked", "Blocked Album", listOf(blockedArtist))
        val blockedLocalExtraAlbum = localAlbum("extra_blocked", "Blocked Extra Album", listOf(blockedArtist))
        val blockedQuickPick = localSong("qp_blocked", "Blocked Quick Pick", listOf(okA, blockedArtist))
        val blockedForgotten = localSong("ff_blocked", "Blocked Forgotten", listOf(blockedArtist))

        val okSpeedDialSong = localSong("sd_ok", "Allowed Track", listOf(okA))
        val okKeepListeningAlbum = localAlbum("kl_ok", "Allowed Album", listOf(okB))
        val okExtraPlaylist = localPlaylist("extra_pl", "Allowed Playlist")
        val okQuickPick = localSong("qp_ok", "Allowed Quick Pick", listOf(okC))

        val composed =
            HomeLayoutComposer.compose(
                HomeCompositionInput(
                    sessionId = "blocked_speed_dial_test",
                    speedDialItems = listOf(blockedSpeedDialSong, okSpeedDialSong),
                    keepListening = listOf(blockedKeepListeningAlbum, okKeepListeningAlbum),
                    localQuickAccessExtras = listOf(blockedLocalExtraAlbum, okExtraPlaylist),
                    quickPicks = listOf(blockedQuickPick, okQuickPick),
                    forgottenFavorites = listOf(blockedForgotten),
                    nowMs = 1_700_000_000_000L,
                    sessionSeed = 42L,
                ),
            )

        val quickAccess = composed.blocks.filterIsInstance<HomeBlock.QuickAccessRow>().firstOrNull()
        assertNotNull("Slot 0 QuickAccessRow must still render from eligible unblocked items", quickAccess)
        val titles = quickAccess!!.items.map { it.title }
        assertTrue(titles.none { it.startsWith("Blocked") })
        assertEquals(3, quickAccess.items.size)
    }
}
