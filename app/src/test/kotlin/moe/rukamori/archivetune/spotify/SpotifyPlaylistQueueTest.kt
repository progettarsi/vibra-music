/*
 * Vibra (2026) — unit tests for progressive fast-start resolution, concurrency bounds,
 * and targetIndex handling in SpotifyPlaylistQueue.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package moe.rukamori.archivetune.spotify

import androidx.media3.common.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.spotify.models.SpotifyPaging
import moe.rukamori.archivetune.spotify.models.SpotifyPlaylistTrack
import moe.rukamori.archivetune.spotify.models.SpotifyTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class SpotifyPlaylistQueueTest {
    private fun track(index: Int) =
        SpotifyTrack(
            id = "sp_$index",
            name = "Track $index",
            durationMs = 180_000,
        )

    private fun mediaItem(track: SpotifyTrack): MediaItem =
        MediaItem.Builder().setMediaId("yt_${track.id}").build()

    @Test
    fun `getInitialStatus resolves only initial window and streams remaining tracks via nextPage`() =
        runBlocking {
            val resolvedIds = mutableListOf<String>()
            val tracks = List(25) { track(it) }
            val queue =
                SpotifyPlaylistQueue(
                    title = "Daily Mix 1",
                    initialTracks = tracks,
                    startIndex = 0,
                    trackResolver = { t ->
                        synchronized(resolvedIds) { resolvedIds += t.id }
                        mediaItem(t)
                    },
                    ioDispatcher = Dispatchers.Unconfined,
                )

            val initial = queue.getInitialStatus()
            assertEquals("Daily Mix 1", initial.title)
            assertEquals(0, initial.mediaItemIndex)
            assertEquals(SpotifyPlaylistQueue.INITIAL_RESOLVE_BATCH, initial.items.size)
            assertEquals(
                (0 until SpotifyPlaylistQueue.INITIAL_RESOLVE_BATCH).map { "yt_sp_$it" },
                initial.items.map { it.mediaId },
            )
            assertEquals(SpotifyPlaylistQueue.INITIAL_RESOLVE_BATCH, resolvedIds.size)
            assertTrue(queue.hasNextPage())

            val page2 = queue.nextPage()
            assertEquals(SpotifyPlaylistQueue.RESOLVE_BATCH_SIZE, page2.size)
            assertEquals("yt_sp_5", page2.first().mediaId)
            assertTrue(queue.hasNextPage())

            val page3 = queue.nextPage()
            assertEquals(10, page3.size)
            assertEquals("yt_sp_24", page3.last().mediaId)
            assertFalse(queue.hasNextPage())
            assertTrue(queue.nextPage().isEmpty())
        }

    @Test
    fun `startIndex greater than zero starts initial window at targetIndex and clamps safely`() =
        runBlocking {
            val tracks = List(15) { track(it) }
            val queue =
                SpotifyPlaylistQueue(
                    title = "Liked",
                    initialTracks = tracks,
                    startIndex = 12,
                    trackResolver = { mediaItem(it) },
                    ioDispatcher = Dispatchers.Unconfined,
                )

            val initial = queue.getInitialStatus()
            assertEquals(0, initial.mediaItemIndex)
            assertEquals(listOf("yt_sp_12", "yt_sp_13", "yt_sp_14"), initial.items.map { it.mediaId })
            assertFalse(queue.hasNextPage())

            // Out-of-bounds startIndex clamps safely to last track.
            val clampedQueue =
                SpotifyPlaylistQueue(
                    title = "Clamped",
                    initialTracks = tracks,
                    startIndex = 999,
                    trackResolver = { mediaItem(it) },
                    ioDispatcher = Dispatchers.Unconfined,
                )
            val clampedStatus = clampedQueue.getInitialStatus()
            assertEquals(0, clampedStatus.mediaItemIndex)
            assertEquals(listOf("yt_sp_14"), clampedStatus.items.map { it.mediaId })
            assertFalse(clampedQueue.hasNextPage())
        }

    @Test
    fun `skips failed initial window and advances until playable items are found`() =
        runBlocking {
            val tracks = List(12) { track(it) }
            val queue =
                SpotifyPlaylistQueue(
                    title = "Partial Mix",
                    initialTracks = tracks,
                    startIndex = 0,
                    trackResolver = { t ->
                        val idx = t.id.removePrefix("sp_").toInt()
                        if (idx < SpotifyPlaylistQueue.INITIAL_RESOLVE_BATCH) null else mediaItem(t)
                    },
                    ioDispatcher = Dispatchers.Unconfined,
                )

            val initial = queue.getInitialStatus()
            assertEquals(0, initial.mediaItemIndex)
            assertEquals("yt_sp_5", initial.items.first().mediaId)
            assertEquals(SpotifyPlaylistQueue.INITIAL_RESOLVE_BATCH, initial.items.size)
            assertTrue(queue.hasNextPage())

            val rest = queue.nextPage()
            assertEquals(listOf("yt_sp_10", "yt_sp_11"), rest.map { it.mediaId })
            assertFalse(queue.hasNextPage())
        }

    @Test
    fun `caps concurrent track resolution to MAX_RESOLVE_CONCURRENCY`() =
        runBlocking {
            val active = AtomicInteger(0)
            val peak = AtomicInteger(0)
            val tracks = List(10) { track(it) }
            val queue =
                SpotifyPlaylistQueue(
                    title = "Concurrency Test",
                    initialTracks = tracks,
                    startIndex = 0,
                    trackResolver = { t ->
                        val current = active.incrementAndGet()
                        peak.accumulateAndGet(current, ::maxOf)
                        delay(20L)
                        active.decrementAndGet()
                        mediaItem(t)
                    },
                    ioDispatcher = Dispatchers.Default,
                )

            queue.getInitialStatus()
            queue.nextPage()
            assertTrue(
                "Peak concurrency ${peak.get()} exceeded MAX_RESOLVE_CONCURRENCY=${SpotifyPlaylistQueue.MAX_RESOLVE_CONCURRENCY}",
                peak.get() <= SpotifyPlaylistQueue.MAX_RESOLVE_CONCURRENCY,
            )
        }

    @Test
    fun `empty api page terminates cleanly without looping when startIndex is past available tracks`() =
        runBlocking {
            var fetchCalls = 0
            val queue =
                SpotifyPlaylistQueue(
                    playlistId = "pl_empty",
                    title = "Empty Mix",
                    startIndex = 10,
                    trackResolver = { mediaItem(it) },
                    pageFetcher = { _, _, _ ->
                        fetchCalls++
                        SpotifyPaging(items = emptyList(), total = 50, limit = 50, offset = 0)
                    },
                    ioDispatcher = Dispatchers.Unconfined,
                )

            val status = queue.getInitialStatus()
            assertTrue(status.items.isEmpty())
            assertEquals(1, fetchCalls)
            assertFalse(queue.hasNextPage())
        }

    @Test
    fun `paginates 320-track playlist using rawCount even when pages contain filtered non-track items`() =
        runBlocking {
            val fetchedOffsets = mutableListOf<Int>()
            val queue =
                SpotifyPlaylistQueue(
                    playlistId = "pl_320",
                    title = "Roadtrip 320",
                    startIndex = 0,
                    trackResolver = { mediaItem(it) },
                    pageFetcher = { _, limit, offset ->
                        fetchedOffsets += offset
                        val remaining = (320 - offset).coerceAtLeast(0).coerceAtMost(limit)
                        val items =
                            when (offset) {
                                // Entire page of 50 filtered items (e.g. episodes/unavailable wrappers)
                                50 -> emptyList()
                                // 5 filtered items inside page starting at 150
                                150 -> (5 until remaining).map { i -> SpotifyPlaylistTrack(track = track(offset + i)) }
                                else -> (0 until remaining).map { i -> SpotifyPlaylistTrack(track = track(offset + i)) }
                            }
                        SpotifyPaging(
                            items = items,
                            total = 320,
                            limit = limit,
                            offset = offset,
                            rawCount = remaining,
                        )
                    },
                    ioDispatcher = Dispatchers.Unconfined,
                )

            val allResolved = mutableListOf<String>()
            val initial = queue.getInitialStatus()
            allResolved += initial.items.map { it.mediaId }
            while (queue.hasNextPage()) {
                val page = queue.nextPage()
                if (page.isEmpty()) break
                allResolved += page.map { it.mediaId }
            }

            assertEquals(listOf(0, 50, 100, 150, 200, 250, 300), fetchedOffsets)
            assertEquals(265, allResolved.size)
            assertEquals("yt_sp_0", allResolved.first())
            assertEquals("yt_sp_319", allResolved.last())
            assertFalse(queue.hasNextPage())
        }
}
