/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.spotify

import moe.rukamori.archivetune.spotify.models.SpotifyAlbum
import moe.rukamori.archivetune.spotify.models.SpotifyArtist
import moe.rukamori.archivetune.spotify.models.SpotifySimpleArtist
import moe.rukamori.archivetune.spotify.models.SpotifyTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpotifyLibraryFusionTest {
    @Test
    fun neverAutoFusesEmptyPlaylistsEvenWithIdenticalNames() {
        assertFalse(
            SpotifyLibraryFusion.shouldAutoFusePlaylist(
                spotifyName = "Chill",
                localName = "Chill",
                spotifySongIds = emptyList(),
                localSongIds = emptyList(),
            ),
        )
        assertFalse(
            SpotifyLibraryFusion.shouldAutoFusePlaylist(
                spotifyName = "Chill",
                localName = "Chill",
                spotifySongIds = listOf("a", "b", "c"),
                localSongIds = emptyList(),
            ),
        )
    }

    @Test
    fun respectsUnlinkedByUserOptOut() {
        assertFalse(
            SpotifyLibraryFusion.shouldAutoFusePlaylist(
                spotifyName = "Workout",
                localName = "Workout",
                spotifySongIds = listOf("a", "b", "c", "d"),
                localSongIds = listOf("a", "b", "c", "d"),
                unlinkedByUser = true,
            ),
        )
    }

    @Test
    fun autoFusesMatchingNameWithStrongTrackOverlap() {
        assertTrue(
            SpotifyLibraryFusion.shouldAutoFusePlaylist(
                spotifyName = "Workout Mix",
                localName = "workout mix",
                spotifySongIds = listOf("a", "b", "c", "d"),
                localSongIds = listOf("a", "b", "c", "e"),
            ),
        )
        // Rejects low-overlap same-name coincidence (only 1 shared out of 5).
        assertFalse(
            SpotifyLibraryFusion.shouldAutoFusePlaylist(
                spotifyName = "Chill",
                localName = "Chill",
                spotifySongIds = listOf("a", "b", "c", "d", "e"),
                localSongIds = listOf("a", "x", "y", "z", "w"),
            ),
        )
    }

    @Test
    fun autoFusesHighOverlapDespiteEmojiOrSuffixVariance() {
        assertTrue(
            SpotifyLibraryFusion.shouldAutoFusePlaylist(
                spotifyName = "Late Night Drive 🌙",
                localName = "Late Night Drive",
                spotifySongIds = listOf("1", "2", "3", "4", "5", "6"),
                localSongIds = listOf("1", "2", "3", "4", "5", "6"),
            ),
        )
    }

    @Test
    fun rejectsSubsetAutoFusionWhenSizesDivergeSharply() {
        val archive100 = (0 until 100).map { "song_$it" }
        val top5 = (0 until 5).map { "song_$it" }

        assertFalse(
            SpotifyLibraryFusion.shouldAutoFusePlaylist(
                spotifyName = "Top 5",
                localName = "Archive",
                spotifySongIds = top5,
                localSongIds = archive100,
            ),
        )
        assertFalse(
            SpotifyLibraryFusion.shouldAutoFusePlaylist(
                spotifyName = "Favorites",
                localName = "Favorites",
                spotifySongIds = top5,
                localSongIds = archive100,
            ),
        )
    }

    @Test
    fun initialFusionComputesUnionAndDirectionalDeltasWithDuplicates() {
        val plan =
            SpotifyLibraryFusion.reconcilePlaylistTracks(
                previousRemote = emptyList(),
                freshRemote = listOf("a", "b", "a", "c"),
                currentLocal = listOf("a", "b", "local_only"),
                isInitialFusion = true,
                canPushToSpotify = true,
                canPushToYtm = true,
            )
        assertEquals(listOf("a", "b", "a", "c", "local_only"), plan.mergedSongIds)
        assertEquals(listOf("local_only"), plan.toPushToSpotify)
        assertEquals(listOf("a", "c"), plan.toPushToYtmAdd)
        assertEquals(0, plan.removedCount)
    }

    @Test
    fun incrementalReconcileAppliesSpotifyRemovalsWhileKeepingLocalExtras() {
        val plan =
            SpotifyLibraryFusion.reconcilePlaylistTracks(
                previousRemote = listOf("a", "b", "c"),
                freshRemote = listOf("a", "c", "d"),
                currentLocal = listOf("a", "b", "c", "local_x"),
                isInitialFusion = false,
                canPushToSpotify = true,
                canPushToYtm = true,
            )
        assertEquals(listOf("a", "c", "d", "local_x"), plan.mergedSongIds)
        assertEquals(listOf("d"), plan.toPushToYtmAdd)
        assertEquals(listOf("b"), plan.toPushToYtmRemove)
        assertEquals(1, plan.removedCount)
    }

    @Test
    fun readOnlySpotifyPlaylistNeverQueuesOutboundSpotifyPushes() {
        val plan =
            SpotifyLibraryFusion.reconcilePlaylistTracks(
                previousRemote = emptyList(),
                freshRemote = listOf("a", "b"),
                currentLocal = listOf("a", "local_only"),
                isInitialFusion = true,
                canPushToSpotify = false,
                canPushToYtm = false,
            )
        assertTrue(plan.toPushToSpotify.isEmpty())
        assertTrue(plan.toPushToYtmAdd.isEmpty())
    }

    @Test
    fun massRemovalAndNonEmptyGuardsProtectAgainstApiGlitches() {
        assertTrue(SpotifyLibraryFusion.isNonEmptyGuardTriggered(previousCount = 100, freshCount = 0))
        assertFalse(SpotifyLibraryFusion.isNonEmptyGuardTriggered(previousCount = 3, freshCount = 0))

        assertTrue(SpotifyLibraryFusion.isSuspiciousMassRemoval(previousCount = 100, removedCount = 30))
        assertFalse(SpotifyLibraryFusion.isSuspiciousMassRemoval(previousCount = 100, removedCount = 5))
        assertFalse(SpotifyLibraryFusion.isSuspiciousMassRemoval(previousCount = 30, removedCount = 10))

        assertTrue(SpotifyLibraryFusion.isSuspiciousMassRemoval(previousCount = 20, removedCount = 12, isPlaylist = true))
        assertFalse(SpotifyLibraryFusion.isSuspiciousMassRemoval(previousCount = 20, removedCount = 3, isPlaylist = true))
    }

    @Test
    fun albumFusionStripsEditionSuffixesAndMatchesYearWithinOne() {
        val spAlbum =
            SpotifyAlbum(
                id = "sp_alb_1",
                name = "Random Access Memories (Deluxe Edition)",
                artists = listOf(SpotifySimpleArtist(id = "sp_art_1", name = "Daft Punk")),
                releaseDate = "2013-05-17",
            )
        val candidates =
            listOf(
                SpotifyLibraryFusion.LocalAlbumCandidate(
                    id = "MPREb_12345",
                    title = "Random Access Memories",
                    primaryArtist = "Daft Punk",
                    year = 2013,
                ),
            )
        val match = SpotifyLibraryFusion.findLocalAlbumMatch(spAlbum, candidates)
        assertNotNull(match)
        assertEquals("MPREb_12345", match!!.id)
    }

    @Test
    fun localFirstSongAndArtistMatchersPreventDuplicateCreation() {
        val spTrack =
            SpotifyTrack(
                id = "sp_tr_1",
                name = "Blinding Lights",
                artists = listOf(SpotifySimpleArtist(id = "a1", name = "The Weeknd")),
                durationMs = 200_000,
            )
        val songMatch =
            SpotifyLibraryFusion.findLocalSongMatch(
                track = spTrack,
                candidates =
                    listOf(
                        SpotifyLibraryFusion.LocalSongCandidate(
                            id = "yt_v1",
                            title = "Blinding Lights (Official Audio)",
                            artist = "The Weeknd - Topic",
                            durationSec = 201,
                        ),
                    ),
            )
        assertNotNull(songMatch)
        assertEquals("yt_v1", songMatch!!.id)

        val artistMatch =
            SpotifyLibraryFusion.findLocalArtistMatch(
                spotifyArtist = SpotifyArtist(id = "sp_ar_1", name = "Måneskin"),
                candidates = listOf(SpotifyLibraryFusion.LocalArtistCandidate(id = "UCmaneskin", name = "Maneskin")),
            )
        assertNotNull(artistMatch)
        assertEquals("UCmaneskin", artistMatch!!.id)

        val mismatchArtist =
            SpotifyLibraryFusion.findLocalArtistMatch(
                spotifyArtist = SpotifyArtist(id = "sp_ar_2", name = "Daft Punk"),
                candidates = listOf(SpotifyLibraryFusion.LocalArtistCandidate(id = "UCother", name = "Coldplay")),
            )
        assertNull(mismatchArtist)
    }

    @Test
    fun playlistItemRemoteKeyDisambiguatesDuplicateTracks() {
        assertEquals("uid_abc", SpotifyLibraryFusion.playlistItemRemoteKey("t1", "uid_abc", 0))
        assertEquals("t1#0", SpotifyLibraryFusion.playlistItemRemoteKey("t1", null, 0))
        assertEquals("t1#1", SpotifyLibraryFusion.playlistItemRemoteKey("t1", "", 1))
    }
}
