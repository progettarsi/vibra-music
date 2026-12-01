/*
 * Vibra (2026) — instant playlist shuffle and bounded background expansion regressions.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package moe.rukamori.archivetune.playback.queues

import app.vibra.playback.metadataAt
import kotlinx.coroutines.*
import moe.rukamori.archivetune.innertube.models.SongItem
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class YouTubePlaylistShuffleQueueTest {
    @Test fun initialSongsStartImmediatelyWithoutNetworkAndPreserveContinuation() = runBlocking {
        val songs = listOf(
            SongItem(id = "v1", title = "One", artists = emptyList(), thumbnail = "", setVideoId = "e1"),
            SongItem(id = "v1", title = "One dup", artists = emptyList(), thumbnail = "", setVideoId = "e1"),
            SongItem(id = "v2", title = "Two", artists = emptyList(), thumbnail = "", setVideoId = "e2"),
            SongItem(id = "v3", title = "Three", artists = emptyList(), thumbnail = "", setVideoId = "e3"),
        )
        val queue = YouTubePlaylistShuffleQueue(
            playlistId = "PL123",
            initialTitle = "My Playlist",
            initialSongs = songs,
            initialContinuation = "page-2",
            random = Random(42),
        )

        val status = queue.getInitialStatus()

        assertEquals("My Playlist", status.title)
        assertEquals(0, status.mediaItemIndex)
        assertEquals(3, status.items.size)
        assertEquals(
            setOf("v1", "v2", "v3"),
            List(status.items.size) { index -> status.items.metadataAt(index)!!.id }.toSet(),
        )
        assertTrue(queue.hasRemainingPages())
    }

    @Test fun remainingPagesAreStreamedInOrderWithDuplicatesRemoved() = runBlocking {
        val tokens = mutableListOf<String>()
        val seen = linkedSetOf("a", "b")
        val emitted = mutableListOf<List<String>>()
        val result = loadRemainingShuffledPages(
            initialContinuation = "p2",
            seenKeys = seen,
            next = { token ->
                tokens += token
                if (token == "p2") ShufflePlaylistPage(null, listOf("b", "c"), "p3")
                else ShufflePlaylistPage(null, listOf("d", "e"), null)
            },
            itemId = { it },
            onPage = { emitted += it },
        )
        assertEquals(listOf("p2", "p3"), tokens)
        assertEquals(listOf(listOf("c"), listOf("d", "e")), emitted)
        assertEquals(2, result.pagesLoaded)
        assertFalse(result.limited)
    }

    @Test fun pageLimitStopsBackgroundExpansionCleanly() = runBlocking {
        var requests = 0
        val emitted = mutableListOf<String>()
        val result = loadRemainingShuffledPages(
            initialContinuation = "p2",
            seenKeys = linkedSetOf("a"),
            next = { requests++; ShufflePlaylistPage(null, listOf("b"), "p3") },
            itemId = { it },
            maxPages = 1,
            onPage = { emitted += it },
        )
        assertEquals(1, requests)
        assertEquals(listOf("b"), emitted)
        assertTrue(result.limited)
    }

    @Test fun timeLimitKeepsAlreadyEmittedPages() = runBlocking {
        val emitted = mutableListOf<String>()
        val result = loadRemainingShuffledPages(
            initialContinuation = "p2",
            seenKeys = linkedSetOf("a"),
            next = { delay(1000); ShufflePlaylistPage(null, listOf("b"), null) },
            itemId = { it },
            timeoutMs = 50,
            onPage = { emitted += it },
        )
        assertTrue(emitted.isEmpty())
        assertEquals(0, result.pagesLoaded)
        assertTrue(result.limited)
    }

    @Test fun repeatedContinuationCannotLoop() = runBlocking {
        var requests = 0
        val emitted = mutableListOf<String>()
        val result = loadRemainingShuffledPages(
            initialContinuation = "same",
            seenKeys = linkedSetOf("a"),
            next = { requests++; ShufflePlaylistPage(null, listOf("b"), "same") },
            itemId = { it },
            onPage = { emitted += it },
        )
        assertEquals(1, requests)
        assertEquals(listOf("b"), emitted)
        assertTrue(result.limited)
    }

    @Test fun parentCancellationIsNotConvertedIntoPartialSuccess() = runBlocking {
        try {
            withTimeout(30) {
                loadRemainingShuffledPages(
                    initialContinuation = "next",
                    seenKeys = linkedSetOf("a"),
                    next = { delay(1000); ShufflePlaylistPage(null, listOf("b"), null) },
                    itemId = { it },
                    onPage = {},
                )
            }
            fail("Parent cancellation swallowed")
        } catch (_: TimeoutCancellationException) { }
    }

    @Test fun distinctEntriesForSameVideoArePreservedAndBlankContinuationEndsLoading() = runBlocking {
        data class Entry(val video: String, val entry: String)
        val entries = listOf(Entry("same-video", "entry-1"), Entry("same-video", "entry-2"))
        val emitted = mutableListOf<Entry>()
        val result = loadRemainingShuffledPages(
            initialContinuation = "p2",
            seenKeys = linkedSetOf(),
            next = { ShufflePlaylistPage(null, entries, " ") },
            itemId = { it.entry },
            onPage = { emitted += it },
        )
        assertEquals(entries, emitted)
        assertFalse(result.limited)
    }

    @Test fun failedLaterPageStopsGracefullyWithoutThrowing() = runBlocking {
        val emitted = mutableListOf<String>()
        val result = loadRemainingShuffledPages(
            initialContinuation = "p2",
            seenKeys = linkedSetOf("a", "b"),
            next = { throw java.io.IOException("offline") },
            itemId = { it },
            onPage = { emitted += it },
        )
        assertTrue(emitted.isEmpty())
        assertEquals(0, result.pagesLoaded)
        assertTrue(result.limited)
    }
}
