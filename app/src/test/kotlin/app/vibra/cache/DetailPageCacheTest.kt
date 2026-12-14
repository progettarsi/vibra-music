/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.cache

import moe.rukamori.archivetune.db.entities.AlbumEntity
import moe.rukamori.archivetune.db.entities.AlbumWithSongs
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.pages.ArtistPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailPageCacheTest {
    private fun fakeAlbum(id: String): CachedAlbumDetail =
        CachedAlbumDetail(
            albumId = id,
            albumWithSongs =
                AlbumWithSongs(
                    album = AlbumEntity(id = id, title = "Album $id", songCount = 0, duration = 0),
                    artists = emptyList(),
                    songs = emptyList(),
                ),
            playlistId = "PL_$id",
        )

    private fun fakeArtist(id: String): CachedArtistDetail =
        CachedArtistDetail(
            artistId = id,
            artistPage =
                ArtistPage(
                    artist = ArtistItem(id = id, title = "Artist $id", thumbnail = "", shuffleEndpoint = null, radioEndpoint = null),
                    sections = emptyList(),
                    description = null,
                ),
        )

    private fun fakeOnlinePlaylist(id: String): CachedOnlinePlaylistDetail =
        CachedOnlinePlaylistDetail(
            playlistId = id,
            playlist = PlaylistItem(id = id, title = "Playlist $id", author = null, songCountText = null, thumbnail = "", playEndpoint = null, shuffleEndpoint = null, radioEndpoint = null),
            songs = emptyList(),
        )

    @Test
    fun `peek returns Miss, HitFresh within TTL, and HitStale after TTL for SWR`() {
        var now = 1_000L
        val cache = DetailPageCache(maxEntries = 10, ttlMs = 60_000L, clock = { now })

        assertTrue(cache.peekAlbum("a1") is CacheLookup.Miss)

        cache.putAlbum(fakeAlbum("a1"))
        now += 30_000L
        val fresh = cache.peekAlbum("a1")
        assertTrue(fresh is CacheLookup.HitFresh)
        assertEquals("Album a1", fresh.valueOrNull()?.albumWithSongs?.album?.title)

        now += 35_000L // 65s > 60s TTL
        val stale = cache.peekAlbum("a1")
        assertTrue(stale is CacheLookup.HitStale)
        assertEquals("Album a1", stale.valueOrNull()?.albumWithSongs?.album?.title)
    }

    @Test
    fun `LRU evicts least recently accessed entry across Artist, Album, and Playlist`() {
        val now = 1_000L
        val cache = DetailPageCache(maxEntries = 3, ttlMs = 60_000L, clock = { now })

        cache.putAlbum(fakeAlbum("a1"))
        cache.putArtist(fakeArtist("ar1"))
        cache.putOnlinePlaylist(fakeOnlinePlaylist("pl1"))

        // Touch a1 so ar1 becomes the least recently used
        assertTrue(cache.peekAlbum("a1") is CacheLookup.HitFresh)

        cache.putAlbum(fakeAlbum("a2"))

        assertEquals(3, cache.size())
        assertTrue(cache.peekArtist("ar1") is CacheLookup.Miss)
        assertTrue(cache.peekAlbum("a1") is CacheLookup.HitFresh)
        assertTrue(cache.peekOnlinePlaylist("pl1") is CacheLookup.HitFresh)
        assertTrue(cache.peekAlbum("a2") is CacheLookup.HitFresh)
    }

    @Test
    fun `trim keeps most recently visited pages and invalidation removes single entry`() {
        val cache = DetailPageCache(maxEntries = 10, ttlMs = 60_000L, clock = { 1_000L })
        for (i in 1..6) {
            cache.putAlbum(fakeAlbum("a$i"))
        }
        cache.trim(keepMostRecent = 2)
        assertEquals(2, cache.size())
        assertTrue(cache.peekAlbum("a5") is CacheLookup.HitFresh)
        assertTrue(cache.peekAlbum("a6") is CacheLookup.HitFresh)
        assertTrue(cache.peekAlbum("a1") is CacheLookup.Miss)

        cache.invalidateAlbum("a5")
        assertTrue(cache.peekAlbum("a5") is CacheLookup.Miss)
        assertEquals(1, cache.size())
    }
}
