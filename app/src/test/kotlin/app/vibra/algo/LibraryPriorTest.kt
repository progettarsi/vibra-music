/* Vibra (2026) — GPL-3.0. */
package app.vibra.algo

import app.vibra.algo.profile.LibraryFacts
import app.vibra.algo.profile.libraryPrior
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryPriorTest {
    @Test
    fun anEmptyLibrarySaysNothing() {
        val prior = libraryPrior(LibraryFacts())
        assertTrue(prior.songs.isEmpty())
        assertTrue(prior.artists.isEmpty())
    }

    @Test
    fun everyWayOfKeepingASongCountsAndTheyAddUpToACap() {
        val prior =
            libraryPrior(
                LibraryFacts(
                    liked = setOf("liked", "everything"),
                    saved = setOf("saved", "everything"),
                    inPlaylists = mapOf("one" to 1, "two" to 2, "everything" to 3, "none" to 0),
                    spotifyTop = setOf("top", "everything"),
                ),
            )
        assertEquals(AlgoTuning.LIBRARY_LIKED, prior.songs.getValue("liked"), 1e-9)
        assertEquals(AlgoTuning.LIBRARY_SAVED, prior.songs.getValue("saved"), 1e-9)
        assertEquals(AlgoTuning.LIBRARY_PLAYLIST, prior.songs.getValue("one"), 1e-9)
        assertEquals(AlgoTuning.LIBRARY_PLAYLIST + AlgoTuning.LIBRARY_PLAYLIST_MORE, prior.songs.getValue("two"), 1e-9)
        assertEquals(AlgoTuning.LIBRARY_SPOTIFY_TOP, prior.songs.getValue("top"), 1e-9)
        assertEquals(AlgoTuning.LIBRARY_SONG_CAP, prior.songs.getValue("everything"), 1e-9)
        assertFalse("none" in prior.songs)
        // What is played most on Spotify says more than a like.
        assertTrue(prior.songs.getValue("top") > prior.songs.getValue("liked"))
    }

    @Test
    fun anArtistCountsForFollowsSavedAlbumsAndTheirSongsInTheLibrary() {
        val prior =
            libraryPrior(
                LibraryFacts(
                    liked = setOf("s1", "s2"),
                    followedArtists = setOf("followed"),
                    savedAlbumArtists = listOf("albums", "albums", "albums"),
                    songArtists = mapOf("s1" to listOf("songs", "songs"), "s2" to listOf("songs", "followed")),
                ),
            )
        val perSong = AlgoTuning.LIBRARY_LIKED * AlgoTuning.LIBRARY_ARTIST_FROM_SONG
        assertEquals(2 * perSong, prior.artists.getValue("songs"), 1e-9)
        assertEquals(AlgoTuning.LIBRARY_FOLLOWED + perSong, prior.artists.getValue("followed"), 1e-9)
        // Three saved albums count as two: a discography is not three times a taste.
        assertEquals(2 * AlgoTuning.LIBRARY_SAVED_ALBUM, prior.artists.getValue("albums"), 1e-9)
    }

    @Test
    fun aLargeDiscographyInTheLibraryDoesNotOutweighEverythingElse() {
        val songs = List(60) { "s$it" }
        val prior = libraryPrior(LibraryFacts(liked = songs.toSet(), songArtists = songs.associateWith { listOf("prolific") }))
        assertEquals(AlgoTuning.LIBRARY_ARTIST_FROM_SONGS_CAP, prior.artists.getValue("prolific"), 1e-9)
    }
}
