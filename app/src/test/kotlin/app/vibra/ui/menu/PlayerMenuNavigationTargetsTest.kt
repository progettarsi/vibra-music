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
import moe.rukamori.archivetune.ui.menu.needsRemotePlayerMenuMetadata
import moe.rukamori.archivetune.ui.menu.resolvePlayerMenuNavigationTargets
import moe.rukamori.archivetune.ui.menu.resolvePodcastBrowseId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test
    fun `drops title-as-id album for non-local tracks when librarySong is null so remote fetch runs`() {
        val metadata =
            MediaMetadata(
                id = "vid6",
                title = "Track",
                artists = listOf(MediaMetadata.Artist(id = "UC1", name = "Artist")),
                duration = 190,
                album = MediaMetadata.Album(id = "Dark Side", title = "Dark Side"),
            )

        val beforeFetch = resolvePlayerMenuNavigationTargets(metadata, librarySong = null, fetchedMetadata = null)
        assertNull(beforeFetch.albumId)
        assertTrue(needsRemotePlayerMenuMetadata(metadata, beforeFetch, isLocalMedia = false))

        val fetched =
            MediaMetadata(
                id = "vid6",
                title = "Track",
                artists = listOf(MediaMetadata.Artist(id = "UC1", name = "Artist")),
                duration = 190,
                album = MediaMetadata.Album(id = "MPREb_dark_side", title = "Dark Side"),
            )
        val afterFetch = resolvePlayerMenuNavigationTargets(metadata, librarySong = null, fetchedMetadata = fetched)
        assertEquals("MPREb_dark_side", afterFetch.albumId)
        assertFalse(needsRemotePlayerMenuMetadata(metadata, afterFetch, isLocalMedia = false))

        // Local tracks may legitimately use the album title as album ID.
        val localResult =
            resolvePlayerMenuNavigationTargets(
                metadata.copy(id = "LOCAL_42"),
                librarySong = null,
                fetchedMetadata = null,
                isLocalMedia = true,
            )
        assertEquals("Dark Side", localResult.albumId)
    }

    @Test
    fun `merges partial multi-artist IDs without discarding guest artist`() {
        val metadata =
            MediaMetadata(
                id = "vid7",
                title = "Track",
                artists =
                    listOf(
                        MediaMetadata.Artist(id = "UC1", name = "Main Artist"),
                        MediaMetadata.Artist(id = null, name = "Guest Artist"),
                    ),
                duration = 210,
                album = MediaMetadata.Album(id = "MPREb_album7", title = "Album 7"),
            )

        val initial = resolvePlayerMenuNavigationTargets(metadata, librarySong = null, fetchedMetadata = null)
        assertEquals(listOf("UC1"), initial.artists.map { it.id })
        assertTrue(needsRemotePlayerMenuMetadata(metadata, initial, isLocalMedia = false))

        val fetched =
            MediaMetadata(
                id = "vid7",
                title = "Track",
                artists =
                    listOf(
                        MediaMetadata.Artist(id = "UC1", name = "Main Artist"),
                        MediaMetadata.Artist(id = "UC2", name = "guest artist"),
                    ),
                duration = 210,
                album = MediaMetadata.Album(id = "MPREb_album7", title = "Album 7"),
            )
        val merged = resolvePlayerMenuNavigationTargets(metadata, librarySong = null, fetchedMetadata = fetched)
        assertEquals(listOf("UC1", "UC2"), merged.artists.map { it.id })
        assertEquals(listOf("Main Artist", "Guest Artist"), merged.artists.map { it.name })
        assertFalse(needsRemotePlayerMenuMetadata(metadata, merged, isLocalMedia = false))
    }

    @Test
    fun `skips remote resolution for extsrc hybridtrk and blank IDs`() {
        val emptyTargets =
            resolvePlayerMenuNavigationTargets(
                MediaMetadata(id = "vid", title = "Track", artists = emptyList(), duration = 180),
                librarySong = null,
                fetchedMetadata = null,
            )

        assertFalse(
            needsRemotePlayerMenuMetadata(
                MediaMetadata(id = "extsrc:tidal:123", title = "Track", artists = emptyList(), duration = 180),
                emptyTargets,
                isLocalMedia = false,
            ),
        )
        assertFalse(
            needsRemotePlayerMenuMetadata(
                MediaMetadata(id = "hybridtrk:spotify:abc", title = "Track", artists = emptyList(), duration = 180),
                emptyTargets,
                isLocalMedia = false,
            ),
        )
        assertFalse(
            needsRemotePlayerMenuMetadata(
                MediaMetadata(id = "   ", title = "Track", artists = emptyList(), duration = 180),
                emptyTargets,
                isLocalMedia = false,
            ),
        )
    }

    @Test
    fun `falls back to librarySong for podcast browse ID`() {
        val metadata =
            MediaMetadata(
                id = "ep1",
                title = "Episode 1",
                artists = listOf(MediaMetadata.Artist(id = null, name = "Show")),
                duration = 1200,
                isPodcast = true,
            )
        val librarySong =
            Song(
                song = SongEntity(id = "ep1", title = "Episode 1", albumId = "MPSP_show_1"),
                artists = emptyList(),
                album = null,
            )

        assertEquals("MPSP_show_1", resolvePodcastBrowseId(metadata, librarySong))
    }
}
