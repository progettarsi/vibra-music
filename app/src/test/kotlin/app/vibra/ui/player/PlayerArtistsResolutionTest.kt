/*
 * Vibra (2026) — unit tests for player artist link ID resolution.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import moe.rukamori.archivetune.models.MediaMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerArtistsResolutionTest {
    @Test
    fun keepsMetadataArtistsWhenAllIdsArePresent() {
        val metadata =
            MediaMetadata(
                id = "vid1",
                title = "Track",
                artists = listOf(MediaMetadata.Artist(id = "UC1", name = "Artist One")),
                duration = 180,
            )

        val resolved =
            resolvePlayerArtists(
                metadata = metadata,
                libraryArtists = listOf(MediaMetadata.Artist(id = "UC_OTHER", name = "Other")),
                fetchedArtists = emptyList(),
            )

        assertEquals(listOf(MediaMetadata.Artist(id = "UC1", name = "Artist One")), resolved)
        assertFalse(needsRemoteArtistResolution(metadata, resolved, isLocalMedia = false))
    }

    @Test
    fun fallsBackToLibraryArtistsWhenMetadataLacksIds() {
        val metadata =
            MediaMetadata(
                id = "vid2",
                title = "Track",
                artists = listOf(MediaMetadata.Artist(id = null, name = "Artist A, Artist B")),
                duration = 200,
            )
        val libraryArtists =
            listOf(
                MediaMetadata.Artist(id = "UCa", name = "Artist A"),
                MediaMetadata.Artist(id = "UCb", name = "Artist B"),
            )

        val resolved =
            resolvePlayerArtists(
                metadata = metadata,
                libraryArtists = libraryArtists,
                fetchedArtists = emptyList(),
            )

        assertEquals(libraryArtists, resolved)
        assertFalse(needsRemoteArtistResolution(metadata, resolved, isLocalMedia = false))
    }

    @Test
    fun fallsBackToFetchedArtistsWhenMetadataAndLibraryLackIds() {
        val metadata =
            MediaMetadata(
                id = "vid3",
                title = "Track",
                artists = listOf(MediaMetadata.Artist(id = "", name = "Artist C")),
                duration = 210,
            )
        val fetched = listOf(MediaMetadata.Artist(id = "UCc", name = "Artist C"))

        val beforeFetch =
            resolvePlayerArtists(
                metadata = metadata,
                libraryArtists = emptyList(),
                fetchedArtists = emptyList(),
            )
        assertTrue(needsRemoteArtistResolution(metadata, beforeFetch, isLocalMedia = false))

        val afterFetch =
            resolvePlayerArtists(
                metadata = metadata,
                libraryArtists = emptyList(),
                fetchedArtists = fetched,
            )
        assertEquals(fetched, afterFetch)
        assertFalse(needsRemoteArtistResolution(metadata, afterFetch, isLocalMedia = false))
    }

    @Test
    fun mergesMissingFeaturedArtistIdByNormalizedName() {
        val metadata =
            MediaMetadata(
                id = "vid4",
                title = "Track",
                artists =
                    listOf(
                        MediaMetadata.Artist(id = "UC1", name = "Main Artist"),
                        MediaMetadata.Artist(id = null, name = "Guest Artist"),
                    ),
                duration = 190,
            )
        val fetched =
            listOf(
                MediaMetadata.Artist(id = "UC1", name = "Main Artist"),
                MediaMetadata.Artist(id = "UC2", name = "guest artist"),
            )

        val resolved =
            resolvePlayerArtists(
                metadata = metadata,
                libraryArtists = emptyList(),
                fetchedArtists = fetched,
            )

        assertEquals(listOf("UC1", "UC2"), resolved.map { it.id })
        assertEquals(listOf("Main Artist", "Guest Artist"), resolved.map { it.name })
    }

    @Test
    fun resolvesPodcastShowFallbackWithLibraryAlbumId() {
        val metadata =
            MediaMetadata(
                id = "pod1",
                title = "Episode",
                artists = emptyList(),
                duration = 1200,
                albumArtist = "My Podcast",
                isPodcast = true,
            )

        val resolved =
            resolvePlayerArtists(
                metadata = metadata,
                libraryArtists = emptyList(),
                fetchedArtists = emptyList(),
                libraryAlbumId = "MPSP123",
            )

        assertEquals(listOf(MediaMetadata.Artist(id = "MPSP123", name = "My Podcast")), resolved)
        assertFalse(needsRemoteArtistResolution(metadata, resolved, isLocalMedia = false))
    }

    @Test
    fun skipsRemoteResolutionForLocalMedia() {
        val metadata =
            MediaMetadata(
                id = "LOCAL_123",
                title = "Local Track",
                artists = listOf(MediaMetadata.Artist(id = null, name = "Local Artist")),
                duration = 180,
            )

        assertFalse(needsRemoteArtistResolution(metadata, metadata.artists, isLocalMedia = true))
    }

    @Test
    fun skipsRemoteResolutionForExternalHybridAndBlankIds() {
        val unresolved = listOf(MediaMetadata.Artist(id = null, name = "Artist"))

        assertFalse(
            needsRemoteArtistResolution(
                MediaMetadata(id = "extsrc:qobuz:987", title = "Hi-Res", artists = unresolved, duration = 200),
                unresolved,
                isLocalMedia = false,
            ),
        )
        assertFalse(
            needsRemoteArtistResolution(
                MediaMetadata(id = "hybridtrk:spotify:xyz", title = "Hybrid", artists = unresolved, duration = 200),
                unresolved,
                isLocalMedia = false,
            ),
        )
        assertFalse(
            needsRemoteArtistResolution(
                MediaMetadata(id = "  ", title = "Blank", artists = unresolved, duration = 200),
                unresolved,
                isLocalMedia = false,
            ),
        )
    }
}
