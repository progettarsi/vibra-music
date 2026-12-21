/*
 * Vibra (2026) — unit tests for PlayerMenu artist/album navigation target resolution.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.ui.menu

import moe.rukamori.archivetune.db.entities.AlbumEntity
import moe.rukamori.archivetune.db.entities.ArtistEntity
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.db.entities.SongEntity
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.ui.menu.resolvePlayerMenuNavigationTargets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerMenuNavigationTargetsTest {

    @Test
    fun `keeps album when mediaMetadata has no navigable artists`() {
        val metadata =
            MediaMetadata(
                id = "vid1",
                title = "Track",
                artists = listOf(MediaMetadata.Artist(id = null, name = "Unknown")),
                duration = 180,
                album = MediaMetadata.Album(id = "MPREb_album1", title = "Album 1"),
            )

        val result = resolvePlayerMenuNavigationTargets(metadata, librarySong = null, fetchedMetadata = null)

        assertEquals(emptyList<MediaMetadata.Artist>(), result.artists)
        assertEquals("MPREb_album1", result.albumId)
    }

    @Test
    fun `falls back to librarySong artists and album when mediaMetadata lacks IDs`() {
        val metadata =
            MediaMetadata(
                id = "vid2",
                title = "Track",
                artists = listOf(MediaMetadata.Artist(id = null, name = "Artist A")),
                duration = 200,
                album = null,
            )
        val librarySong =
            Song(
                song = SongEntity(id = "vid2", title = "Track", albumId = "MPREb_song_album"),
                artists = listOf(ArtistEntity(id = "UCartistA", name = "Artist A")),
                album = AlbumEntity(id = "MPREb_lib_album", title = "Lib Album", songCount = 10, duration = 2000),
            )

        val result = resolvePlayerMenuNavigationTargets(metadata, librarySong = librarySong, fetchedMetadata = null)

        assertEquals(listOf("UCartistA"), result.artists.map { it.id })
        assertEquals("MPREb_lib_album", result.albumId)
    }

    @Test
    fun `falls back to fetched metadata when both mediaMetadata and librarySong lack IDs`() {
        val metadata =
            MediaMetadata(
                id = "vid3",
                title = "Track",
                artists = listOf(MediaMetadata.Artist(id = "", name = "Artist B")),
                duration = 210,
                album = null,
            )
        val fetched =
            MediaMetadata(
                id = "vid3",
                title = "Track",
                artists = listOf(MediaMetadata.Artist(id = "UCartistB", name = "Artist B")),
                duration = 210,
                album = MediaMetadata.Album(id = "MPREb_fetched", title = "Fetched Album"),
            )

        val result = resolvePlayerMenuNavigationTargets(metadata, librarySong = null, fetchedMetadata = fetched)

        assertEquals(listOf("UCartistB"), result.artists.map { it.id })
        assertEquals("MPREb_fetched", result.albumId)
    }

    @Test
    fun `prefers real library album ID over fallback title-as-id album`() {
        val metadata =
            MediaMetadata(
                id = "vid4",
                title = "Track",
                artists = emptyList(),
                duration = 190,
                album = MediaMetadata.Album(id = "Dark Side", title = "Dark Side"),
            )
        val librarySong =
            Song(
                song = SongEntity(id = "vid4", title = "Track", albumId = "MPREb_real"),
                artists = emptyList(),
                album = null,
            )

        val result = resolvePlayerMenuNavigationTargets(metadata, librarySong = librarySong, fetchedMetadata = null)

        assertEquals("MPREb_real", result.albumId)
    }

    @Test
    fun `returns empty targets when no source has valid IDs`() {
        val metadata =
            MediaMetadata(
                id = "vid5",
                title = "Track",
                artists = listOf(MediaMetadata.Artist(id = null, name = "Artist")),
                duration = 150,
                album = null,
            )

        val result = resolvePlayerMenuNavigationTargets(metadata, librarySong = null, fetchedMetadata = null)

        assertEquals(emptyList<MediaMetadata.Artist>(), result.artists)
        assertNull(result.albumId)
    }
}
