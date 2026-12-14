package app.vibra.spotify

import app.vibra.home.HomeFeedBlender
import app.vibra.home.HomeShelf
import app.vibra.home.HomeShelfItem
import app.vibra.home.HomeShelfSource
import app.vibra.ui.library.spotifySyncProgressFraction
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.db.entities.PlaylistEntity
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.spotify.Spotify
import moe.rukamori.archivetune.spotify.models.SpotifyAlbum
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem
import moe.rukamori.archivetune.spotify.models.SpotifySimpleArtist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpotifyOnlyExperienceTest {
    private fun ytAlbum(
        id: String,
        title: String,
        artist: String,
    ) = AlbumItem(
        browseId = "MPREb_$id",
        playlistId = "OLAK_$id",
        title = title,
        artists = listOf(Artist(name = artist, id = "UC_$artist")),
        year = 2026,
        thumbnail = "https://img.example/$id.jpg",
    )

    private fun spAlbum(
        id: String,
        title: String,
        artist: String,
    ) = SpotifyAlbum(
        id = id,
        name = title,
        artists = listOf(SpotifySimpleArtist(id = "sp_art_$artist", name = artist)),
        uri = "spotify:album:$id",
    )

    private fun spPlaylistShelf(
        key: String,
        title: String,
        isPersonal: Boolean,
        idx: Int,
    ) = HomeShelf(
        key = key,
        title = title,
        source = HomeShelfSource.SPOTIFY,
        items =
            listOf(
                HomeShelfItem.Spotify(
                    SpotifyHomeFeedItem.Playlist(
                        uri = "spotify:playlist:$key",
                        id = key,
                        name = title,
                        description = null,
                        format = null,
                        totalCount = 20,
                        imageUrl = null,
                        extractedColorHex = null,
                        ownerName = "Spotify",
                        madeForUsername = if (isPersonal) "augusto" else null,
                    ),
                ),
            ),
        isPersonalMixShelf = isPersonal,
        originalIndex = idx,
    )

    private fun localPlaylist(
        id: String,
        name: String,
    ) = Playlist(
        playlist = PlaylistEntity(id = id, name = name),
        songCount = 10,
        songThumbnails = emptyList(),
    )

    @Test
    fun `spotify only user gets spotify shelves before logged out youtube shelves`() {
        val ytShelves =
            listOf(
                HomeShelf(
                    key = "yt_trending",
                    title = "Trending",
                    source = HomeShelfSource.YOUTUBE,
                    items = listOf(HomeShelfItem.YouTube(ytAlbum("yt1", "Chart Album", "Pop Star"))),
                    originalIndex = 0,
                ),
            )
        val spShelves =
            listOf(
                spPlaylistShelf("sp_daily", "Daily Mix 1", isPersonal = true, idx = 0),
                spPlaylistShelf("sp_radar", "Release Radar", isPersonal = true, idx = 1),
            )

        val blended =
            HomeFeedBlender.blendHomeShelves(
                youtubeShelves = ytShelves,
                spotifyShelves = spShelves,
                profile = null,
                bucket = 0,
                now = 0L,
                ytmSignedIn = false,
            )

        assertEquals(3, blended.size)
        assertEquals(HomeShelfSource.SPOTIFY, blended[0].source)
        assertEquals(HomeShelfSource.SPOTIFY, blended[1].source)
        assertEquals(HomeShelfSource.YOUTUBE, blended[2].source)
    }

    @Test
    fun `double login fuses new releases into one shelf with spotify items first and deduplicated`() {
        val ytNewReleases =
            HomeShelf(
                key = "yt_nr",
                title = "Nuove uscite",
                source = HomeShelfSource.YOUTUBE,
                items =
                    listOf(
                        HomeShelfItem.YouTube(ytAlbum("dup", "Midnight Echo", "Daft Artist")),
                        HomeShelfItem.YouTube(ytAlbum("yt_only", "YouTube Exclusive", "Indie Band")),
                    ),
                browseId = "FEmusic_new_releases",
                originalIndex = 0,
            )
        val spShelves =
            listOf(
                spPlaylistShelf("sp_daily", "Daily Mix 1", isPersonal = true, idx = 0),
                spPlaylistShelf("sp_discover", "Discover Weekly", isPersonal = true, idx = 1),
                spPlaylistShelf("sp_editorial", "Chill Hits", isPersonal = false, idx = 2),
            )
        val spReleases =
            listOf(
                spAlbum("sp_1", "Midnight Echo", "Daft Artist"),
                spAlbum("sp_2", "Spotify Fresh", "Synth Duo"),
            )

        val blended =
            HomeFeedBlender.blendHomeShelves(
                youtubeShelves = listOf(ytNewReleases),
                spotifyShelves = spShelves,
                profile = null,
                bucket = 0,
                now = 0L,
                ytmSignedIn = true,
                spotifyNewReleases = spReleases,
                newReleasesTitle = "Nuove uscite",
            )

        val nrShelves = blended.filter { HomeFeedBlender.isNewReleasesShelf(it) }
        assertEquals(1, nrShelves.size)
        val fused = nrShelves.first()
        assertEquals("Nuove uscite", fused.title)
        assertEquals(3, fused.items.size)
        assertTrue(fused.items[0] is HomeShelfItem.Spotify)
        assertTrue(fused.items[1] is HomeShelfItem.Spotify)
        assertTrue(fused.items[2] is HomeShelfItem.YouTube)
        // Dynamic medium priority: personal mixes lead ahead of New Releases.
        assertFalse(HomeFeedBlender.isNewReleasesShelf(blended.first()))
    }

    @Test
    fun `inline playlist folders group children and expand in place`() {
        val p1 = localPlaylist("local_1", "Gym")
        val p2 = localPlaylist("local_2", "Run")
        val p3 = localPlaylist("local_3", "Chill")
        val folder =
            SpotifyResolvedFolder(
                uri = "spotify:user:u:folder:1",
                name = "Workout",
                spotifyPlaylistIds = listOf("sp_1", "sp_2"),
                localPlaylistIds = listOf("local_1", "local_2"),
            )

        val collapsed = buildLibraryPlaylistEntries(listOf(p1, p2, p3), listOf(folder), emptySet())
        assertEquals(2, collapsed.size)
        assertTrue(collapsed[0] is LibraryPlaylistEntry.FolderHeader)
        assertEquals("local_3", (collapsed[1] as LibraryPlaylistEntry.RootPlaylist).playlist.id)

        val expanded = buildLibraryPlaylistEntries(listOf(p1, p2, p3), listOf(folder), setOf(folder.uri))
        assertEquals(4, expanded.size)
        assertTrue(expanded[0] is LibraryPlaylistEntry.FolderHeader)
        assertEquals("local_1", (expanded[1] as LibraryPlaylistEntry.FolderChildPlaylist).playlist.id)
        assertEquals("local_2", (expanded[2] as LibraryPlaylistEntry.FolderChildPlaylist).playlist.id)
        assertEquals("local_3", (expanded[3] as LibraryPlaylistEntry.RootPlaylist).playlist.id)
    }

    @Test
    fun `spotify import progress fraction increases monotonically across phases`() {
        val pushing = spotifySyncProgressFraction(SpotifySyncState(running = true, phase = "pushing"))
        val playlists = spotifySyncProgressFraction(SpotifySyncState(running = true, phase = "playlists", processed = 5, total = 10))
        val artists = spotifySyncProgressFraction(SpotifySyncState(running = true, phase = "artists", processed = 5, total = 10))
        val albums = spotifySyncProgressFraction(SpotifySyncState(running = true, phase = "albums", processed = 5, total = 10))
        val songs = spotifySyncProgressFraction(SpotifySyncState(running = true, phase = "songs", processed = 50, total = 100))

        assertTrue(pushing < playlists)
        assertTrue(playlists < artists)
        assertTrue(artists < albums)
        assertTrue(albums < songs)
    }

    @Test
    fun `spclient radio parsers extract playlist and track ids`() {
        val mixJson = """{"mediaItems":[{"uri":"spotify:playlist:37i9dQZF1E8abc123"}]}"""
        assertEquals("37i9dQZF1E8abc123", Spotify.parseRadioPlaylistId(mixJson))
        assertNull(Spotify.parseRadioPlaylistId("""{"mediaItems":[]}"""))

        val apolloJson =
            """{"tracks":[{"uri":"spotify:track:t1"},{"uri":"spotify:track:t2"},{"uri":"spotify:track:t1"},{"uri":"spotify:episode:ep1"}]}"""
        assertEquals(listOf("t1", "t2"), Spotify.parseRadioApolloTrackIds(apolloJson))
    }
}
