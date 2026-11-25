/*
 * Vibra (2026) — GPL-3.0.
 */

package app.vibra.ui.home

import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem
import moe.rukamori.archivetune.spotify.models.SpotifySimpleArtist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShelfEntriesTest {
    @Test
    fun songSubtitle_joinsArtists() {
        val song =
            SongItem(
                id = "id",
                title = "Title",
                artists = listOf(Artist(name = "A", id = null), Artist(name = "B", id = null)),
                thumbnail = "",
            )
        assertEquals("A, B", song.subtitleText())
    }

    @Test
    fun albumSubtitle_addsYear() {
        val album =
            AlbumItem(
                browseId = "b",
                playlistId = "p",
                title = "Album",
                artists = listOf(Artist(name = "Artist", id = null)),
                year = 2024,
                thumbnail = "",
            )
        assertEquals("Artist · 2024", album.subtitleText())
    }

    @Test
    fun spotifyHomeItems_formatNativeShelfEntries() {
        val album =
            SpotifyHomeFeedItem.Album(
                uri = "spotify:album:a1",
                id = "a1",
                name = "Discovery",
                albumType = "album",
                artists = listOf(SpotifySimpleArtist(name = "Daft Punk")),
                imageUrl = "https://img/a1",
            )
        assertEquals("Daft Punk", album.subtitleText())

        val playlist =
            SpotifyHomeFeedItem.Playlist(
                uri = "spotify:playlist:p1",
                id = "p1",
                name = "Daily Mix 1",
                description = "Daft Punk, Justice and more",
                format = null,
                totalCount = 50,
                imageUrl = "https://img/p1",
                extractedColorHex = null,
                ownerName = "Spotify",
                madeForUsername = "augusto",
            )
        assertEquals("Daft Punk, Justice and more", playlist.subtitleText())

        val artist =
            SpotifyHomeFeedItem.Artist(
                uri = "spotify:artist:ar1",
                id = "ar1",
                name = "Justice",
                imageUrl = "https://img/ar1",
            )
        val entry = artist.toShelfEntry(onClick = {})
        assertNull(entry.subtitle)
        assertTrue(entry.circular)
    }
}
