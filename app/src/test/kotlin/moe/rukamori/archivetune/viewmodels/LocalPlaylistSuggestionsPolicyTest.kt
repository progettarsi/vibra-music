/*
 * Vibra (2026) — unit tests for playlist recommendation auto-adoption & addition flow (#29).
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package moe.rukamori.archivetune.viewmodels

import kotlinx.coroutines.test.runTest
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.db.entities.PlaylistEntity
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.ui.screens.playlist.RetainedSuggestionAdd
import moe.rukamori.archivetune.ui.screens.playlist.SuggestionAddPhase
import moe.rukamori.archivetune.ui.screens.playlist.mergeDisplayedSuggestions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalPlaylistSuggestionsPolicyTest {
    @Test
    fun addPlaylistSuggestionSong_returnsFalseForNullPlaylistWithoutSideEffects() =
        runTest {
            var waited = false
            var snapshotCalled = false
            var addCalled = false
            var onAddedCalled = false

            val result =
                addPlaylistSuggestionSong(
                    playlist = null,
                    waitForPendingContents = { waited = true },
                    prepareSnapshot = {
                        snapshotCalled = true
                        "snap"
                    },
                    addSongs = {
                        addCalled = true
                        Result.success(listOf("vid1"))
                    },
                    onAdded = { _, _ -> onAddedCalled = true },
                )

            assertFalse(result)
            assertFalse(waited)
            assertFalse(snapshotCalled)
            assertFalse(addCalled)
            assertFalse(onAddedCalled)
        }

    @Test
    fun addPlaylistSuggestionSong_waitsForContentsThenAddsToReadOnlySharedPlaylist() =
        runTest {
            val events = mutableListOf<String>()
            var receivedAllowDuplicates = false
            var receivedSnapshot: String? = null
            var receivedAdded: List<String>? = null

            val result =
                addPlaylistSuggestionSong(
                    playlist = playlist(id = "LP_SHARED", browseId = "PL_SHARED_LINK", isEditable = false),
                    allowDuplicates = false,
                    waitForPendingContents = { events += "waitContents" },
                    prepareSnapshot = {
                        events += "snapshot"
                        "post-wait-snapshot"
                    },
                    addSongs = { allowDuplicates ->
                        events += "add"
                        receivedAllowDuplicates = allowDuplicates
                        Result.success(listOf("vid99"))
                    },
                    onAdded = { snapshot, added ->
                        events += "onAdded"
                        receivedSnapshot = snapshot
                        receivedAdded = added
                    },
                )

            assertTrue(result)
            assertFalse(receivedAllowDuplicates)
            assertEquals(listOf("waitContents", "snapshot", "add", "onAdded"), events)
            assertEquals("post-wait-snapshot", receivedSnapshot)
            assertEquals(listOf("vid99"), receivedAdded)
        }

    @Test
    fun addPlaylistSuggestionSong_skipsWaitForEditablePlaylistAndForwardsAllowDuplicates() =
        runTest {
            val events = mutableListOf<String>()
            var receivedAllowDuplicates = false

            val result =
                addPlaylistSuggestionSong(
                    playlist = playlist(id = "LP_EDITABLE", browseId = "PL_OWNED", isEditable = true),
                    allowDuplicates = true,
                    waitForPendingContents = { events += "waitContents" },
                    prepareSnapshot = {
                        events += "snapshot"
                        "pre-add-snapshot"
                    },
                    addSongs = { allowDuplicates ->
                        events += "add"
                        receivedAllowDuplicates = allowDuplicates
                        Result.success(listOf("vid42"))
                    },
                    onAdded = { _, _ -> events += "onAdded" },
                )

            assertTrue(result)
            assertTrue(receivedAllowDuplicates)
            assertEquals(listOf("snapshot", "add", "onAdded"), events)
        }

    @Test
    fun addPlaylistSuggestionSong_returnsFalseWhenNoSongsWereAdded() =
        runTest {
            var onAddedCalled = false

            val result =
                addPlaylistSuggestionSong(
                    playlist = playlist(id = "LP_SHARED", browseId = "PL_SHARED", isEditable = false),
                    allowDuplicates = false,
                    waitForPendingContents = {},
                    prepareSnapshot = { "snap" },
                    addSongs = { Result.success(emptyList()) },
                    onAdded = { _, _ -> onAddedCalled = true },
                )

            assertFalse(result)
            assertFalse(onAddedCalled)
        }

    @Test
    fun mergeDisplayedSuggestions_retainsAnimatingSongsAtAnchorIndicesWithoutDuplicates() {
        val songA = songItem("a")
        val songB = songItem("b")
        val songC = songItem("c")
        val songD = songItem("d")
        val songE = songItem("e")

        // After B (index 1) and C (index 2) commit to Room, liveSongs drops them and promotes E.
        val merged =
            mergeDisplayedSuggestions(
                liveSongs = listOf(songA, songD, songE),
                retained =
                    mapOf(
                        "b" to RetainedSuggestionAdd(songB, anchorIndex = 1, phase = SuggestionAddPhase.Confirmed),
                        "c" to RetainedSuggestionAdd(songC, anchorIndex = 2, phase = SuggestionAddPhase.Exiting),
                        // Song A is still in liveSongs (e.g. pending commit): must not be duplicated.
                        "a" to RetainedSuggestionAdd(songA, anchorIndex = 0, phase = SuggestionAddPhase.Pending),
                    ),
            )

        assertEquals(listOf("a", "b", "c", "d", "e"), merged.map { it.id })
    }

    @Test
    fun mergeDisplayedSuggestions_retainsLastExitingSongWhenLiveListBecomesEmpty() {
        val onlySong = songItem("last")

        val merged =
            mergeDisplayedSuggestions(
                liveSongs = emptyList(),
                retained = mapOf("last" to RetainedSuggestionAdd(onlySong, anchorIndex = 0, phase = SuggestionAddPhase.Exiting)),
            )

        assertEquals(listOf("last"), merged.map { it.id })
    }

    private fun playlist(
        id: String,
        browseId: String?,
        isEditable: Boolean,
    ): Playlist =
        Playlist(
            playlist =
                PlaylistEntity(
                    id = id,
                    name = "mix 1",
                    browseId = browseId,
                    isEditable = isEditable,
                ),
            songCount = 1,
            songThumbnails = emptyList(),
        )

    private fun songItem(id: String): SongItem =
        SongItem(
            id = id,
            title = "Track $id",
            artists = emptyList(),
            thumbnail = "https://i.ytimg.com/vi/$id/hqdefault.jpg",
        )
}
