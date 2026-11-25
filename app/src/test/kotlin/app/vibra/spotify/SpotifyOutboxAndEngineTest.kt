/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.spotify

import app.vibra.spotify.db.SpotifyRemoteState
import moe.rukamori.archivetune.spotify.Spotify
import moe.rukamori.archivetune.spotify.SpotifyHashProvider
import moe.rukamori.archivetune.spotify.SpotifyRateLimitedException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpotifyOutboxAndEngineTest {
    private val sampleItems =
        listOf(
            Spotify.PlaylistItemRef(uri = "spotify:track:t0", uid = "u0"),
            Spotify.PlaylistItemRef(uri = "spotify:track:t1", uid = "u1"),
            Spotify.PlaylistItemRef(uri = "spotify:track:t2", uid = "u2"),
            Spotify.PlaylistItemRef(uri = "spotify:track:t3", uid = "u3"),
        )

    @Test
    fun `computeSpotifyMove moves item up before target anchor`() {
        // Move t3 (index 3) before t1 (index 1) -> insertBefore = 1, beforeUid = u1
        val move =
            computeSpotifyMove(
                items = sampleItems,
                sourceIndex = 3,
                anchorSpec = "${MOVE_AFTER_PREFIX}local_1",
                anchorUri = "spotify:track:t1",
                toEnd = false,
            )
        assertNotNull(move)
        assertEquals(3, move!!.sourceIndex)
        assertEquals(1, move.insertBefore)
        assertEquals("u1", move.beforeUid)
    }

    @Test
    fun `computeSpotifyMove moves item down after target anchor`() {
        // Move t0 (index 0) after t2 (index 2) -> insertBefore = 3, beforeUid = u3
        val move =
            computeSpotifyMove(
                items = sampleItems,
                sourceIndex = 0,
                anchorSpec = "${MOVE_BEFORE_PREFIX}local_2",
                anchorUri = "spotify:track:t2",
                toEnd = false,
            )
        assertNotNull(move)
        assertEquals(0, move!!.sourceIndex)
        assertEquals(3, move.insertBefore)
        assertEquals("u3", move.beforeUid)
    }

    @Test
    fun `computeSpotifyMove moves item to end with null beforeUid`() {
        val move =
            computeSpotifyMove(
                items = sampleItems,
                sourceIndex = 1,
                anchorSpec = null,
                anchorUri = null,
                toEnd = true,
            )
        assertNotNull(move)
        assertEquals(1, move!!.sourceIndex)
        assertEquals(4, move.insertBefore)
        assertNull(move.beforeUid)
    }

    @Test
    fun `computeSpotifyMove treats adjacent or same-slot moves as no-ops`() {
        // t1 (index 1) already sits before t2 (index 2) -> insertBefore == sourceIndex + 1 == 2 -> no-op
        assertNull(
            computeSpotifyMove(
                items = sampleItems,
                sourceIndex = 1,
                anchorSpec = "${MOVE_AFTER_PREFIX}local_2",
                anchorUri = "spotify:track:t2",
                toEnd = false,
            ),
        )
        // t3 (index 3) already sits at end -> insertBefore == 4 == sourceIndex + 1 -> no-op
        assertNull(
            computeSpotifyMove(
                items = sampleItems,
                sourceIndex = 3,
                anchorSpec = null,
                anchorUri = null,
                toEnd = true,
            ),
        )
        // Missing anchor URI returns null safely
        assertNull(
            computeSpotifyMove(
                items = sampleItems,
                sourceIndex = 0,
                anchorSpec = "${MOVE_AFTER_PREFIX}missing",
                anchorUri = "spotify:track:missing",
                toEnd = false,
            ),
        )
    }

    @Test
    fun `toSpotifyUri maps all four library kinds cleanly`() {
        assertEquals("spotify:track:abc", SpotifyOutboxDrainer.toSpotifyUri(SpotifyRemoteState.KIND_LIKED_TRACK, "abc"))
        assertEquals("spotify:album:alb1", SpotifyOutboxDrainer.toSpotifyUri(SpotifyRemoteState.KIND_ALBUM, "alb1"))
        assertEquals("spotify:artist:art1", SpotifyOutboxDrainer.toSpotifyUri(SpotifyRemoteState.KIND_ARTIST, "art1"))
        assertEquals("spotify:playlist:pl1", SpotifyOutboxDrainer.toSpotifyUri("followed_playlist", "pl1"))
    }

    @Test
    fun `SpotifyHashProvider keeps unverified write hashes disabled until runtime update`() {
        // Verified read hashes are available out of the box.
        assertTrue(SpotifyHashProvider.hasVerifiedHash("libraryV3"))
        assertTrue(SpotifyHashProvider.hasVerifiedHash("fetchLibraryTracks"))

        // Unverified placeholder write hash for an unknown/unregistered op stays false.
        assertFalse(SpotifyHashProvider.hasVerifiedHash("nonExistentWriteOp"))

        // Updating hashes at runtime marks an op verified and tracks previousHash on rotation.
        val testOp = "unitTestDynamicWriteOp"
        val r1 =
            SpotifyHashProvider.updateHashes(
                mapOf(testOp to SpotifyHashProvider.RemoteHashEntry(hash = "hash_v1")),
                SpotifyHashProvider.HashSource.REMOTE,
            )
        assertEquals(1, r1.updated)
        assertTrue(SpotifyHashProvider.hasVerifiedHash(testOp))
        assertEquals("hash_v1", SpotifyHashProvider.getHash(testOp))

        val r2 =
            SpotifyHashProvider.updateHashes(
                mapOf(testOp to SpotifyHashProvider.RemoteHashEntry(hash = "hash_v2")),
                SpotifyHashProvider.HashSource.REMOTE,
            )
        assertEquals(1, r2.updated)
        assertEquals("hash_v2", SpotifyHashProvider.getHash(testOp))
        assertEquals("hash_v1", SpotifyHashProvider.getPreviousHash(testOp))
    }

    @Test
    fun `SpotifySyncCursors and SpotifyRateLimitedException preserve multi-chunk state`() {
        val cursors =
            SpotifySyncCursors(
                lastFullLikesSweepAt = 1_000L,
                lastLikesTotal = 500,
                lastLikesHeadDigest = "deadbeef",
                likedResumeOffset = 200,
                activeLikesSweepSyncId = 2_000L,
                pendingLikesTotal = 510,
                pendingLikesHeadDigest = "cafebabe",
                retroactiveFusionDone = true,
            )
        assertEquals(200, cursors.likedResumeOffset)
        assertEquals(2_000L, cursors.activeLikesSweepSyncId)
        assertEquals(510, cursors.pendingLikesTotal)
        assertEquals("cafebabe", cursors.pendingLikesHeadDigest)

        val rateEx = SpotifyRateLimitedException(retryAfterSeconds = 45)
        assertEquals(45, rateEx.retryAfterSeconds)
        assertTrue(rateEx.message!!.contains("45"))
    }
}
