/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package moe.rukamori.archivetune.utils

import moe.rukamori.archivetune.db.entities.PlaylistSongMap
import moe.rukamori.archivetune.models.MediaMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistOrderReconcileTest {
    private fun song(id: String, setId: String? = "set-$id") =
        MediaMetadata(
            id = id,
            title = id,
            artists = emptyList(),
            duration = 120,
            setVideoId = setId,
        )

    private fun entry(songId: String, position: Int, setId: String? = "set-$songId") =
        PlaylistSongMap(
            id = position + 1,
            playlistId = "pl",
            songId = songId,
            position = position,
            setVideoId = setId,
        )

    @Test
    fun promotesSingleTrailingAdditionFromYouTubeMusicToTop() {
        val local = listOf(entry("a", 0), entry("b", 1), entry("c", 2))
        val remote = listOf(song("a"), song("b"), song("c"), song("d"))

        val result = reconcileRemotePlaylistOrder(isEditable = true, localEntries = local, remoteSongs = remote)

        assertEquals(listOf("d", "a", "b", "c"), result.orderedSongs.map { it.id })
        assertEquals(listOf(0), result.promotedIndices)
        assertEquals(1, result.anchorIndex)
    }

    @Test
    fun promotesMultipleTrailingAdditionsWithNewestFirst() {
        val local = listOf(entry("a", 0), entry("b", 1))
        val remote = listOf(song("a"), song("b"), song("c"), song("d"))

        val result = reconcileRemotePlaylistOrder(isEditable = true, localEntries = local, remoteSongs = remote)

        assertEquals(listOf("d", "c", "a", "b"), result.orderedSongs.map { it.id })
        assertEquals(listOf(0, 1), result.promotedIndices)
        assertEquals(2, result.anchorIndex)
    }

    @Test
    fun leavesInitialSyncOrderUntouchedWhenLocalIsEmpty() {
        val remote = listOf(song("a"), song("b"), song("c"))

        val result = reconcileRemotePlaylistOrder(isEditable = true, localEntries = emptyList(), remoteSongs = remote)

        assertEquals(listOf("a", "b", "c"), result.orderedSongs.map { it.id })
        assertTrue(result.promotedIndices.isEmpty())
        assertNull(result.anchorIndex)
    }

    @Test
    fun leavesNonEditablePlaylistOrderUntouched() {
        val local = listOf(entry("a", 0), entry("b", 1))
        val remote = listOf(song("a"), song("b"), song("c"))

        val result = reconcileRemotePlaylistOrder(isEditable = false, localEntries = local, remoteSongs = remote)

        assertEquals(listOf("a", "b", "c"), result.orderedSongs.map { it.id })
        assertTrue(result.promotedIndices.isEmpty())
        assertNull(result.anchorIndex)
    }

    @Test
    fun keepsRemoteManualReorderWhenNoNewSongsWereAdded() {
        val local = listOf(entry("a", 0), entry("b", 1), entry("c", 2))
        val remote = listOf(song("c"), song("a"), song("b"))

        val result = reconcileRemotePlaylistOrder(isEditable = true, localEntries = local, remoteSongs = remote)

        assertEquals(listOf("c", "a", "b"), result.orderedSongs.map { it.id })
        assertTrue(result.promotedIndices.isEmpty())
        assertNull(result.anchorIndex)
    }

    @Test
    fun doesNotMoveSongsAlreadyAddedAtTopRemotely() {
        val local = listOf(entry("a", 0), entry("b", 1))
        val remote = listOf(song("c"), song("a"), song("b"))

        val result = reconcileRemotePlaylistOrder(isEditable = true, localEntries = local, remoteSongs = remote)

        assertEquals(listOf("c", "a", "b"), result.orderedSongs.map { it.id })
        assertTrue(result.promotedIndices.isEmpty())
        assertNull(result.anchorIndex)
    }

    @Test
    fun promotesTrailingDuplicateDetectedByDistinctSetVideoId() {
        val local = listOf(entry("a", 0, setId = "s1"), entry("b", 1, setId = "s2"))
        val remote = listOf(song("a", setId = "s1"), song("b", setId = "s2"), song("a", setId = "s3"))

        val result = reconcileRemotePlaylistOrder(isEditable = true, localEntries = local, remoteSongs = remote)

        assertEquals(listOf("s3", "s1", "s2"), result.orderedSongs.map { it.setVideoId })
        assertEquals(listOf(0), result.promotedIndices)
        assertEquals(1, result.anchorIndex)
    }

    @Test
    fun worksWhenLocalEntriesHaveNoSetVideoIdYet() {
        val local = listOf(entry("a", 0, setId = null), entry("b", 1, setId = null))
        val remote = listOf(song("a", setId = "s1"), song("b", setId = "s2"), song("c", setId = "s3"))

        val result = reconcileRemotePlaylistOrder(isEditable = true, localEntries = local, remoteSongs = remote)

        assertEquals(listOf("c", "a", "b"), result.orderedSongs.map { it.id })
        assertEquals(listOf(0), result.promotedIndices)
        assertEquals(1, result.anchorIndex)
    }
}
