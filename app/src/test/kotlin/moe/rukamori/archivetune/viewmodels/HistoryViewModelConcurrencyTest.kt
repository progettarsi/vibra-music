/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.viewmodels

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.db.entities.Event
import moe.rukamori.archivetune.db.entities.EventWithSong
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.db.entities.SongEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.CopyOnWriteArrayList

class HistoryViewModelConcurrencyTest {
    @Test
    fun concurrentLoadMoreAndRemoveNeverThrowsAndPublishesImmutableSnapshots() =
        runBlocking {
            val today = LocalDate.of(2026, 12, 14)
            val thisMonday = today.with(DayOfWeek.MONDAY)
            val lastMonday = thisMonday.minusDays(7)
            val backingEvents =
                CopyOnWriteArrayList(
                    (1..40).map { idx ->
                        val id = idx.toLong()
                        val songId = "song-$idx"
                        EventWithSong(
                            event =
                                Event(
                                    id = id,
                                    songId = songId,
                                    timestamp = LocalDateTime.of(2026, 12, 14, 10, 0).minusHours(idx.toLong()),
                                    playTime = 120_000L,
                                ),
                            song =
                                Song(
                                    song = SongEntity(id = songId, title = "Track $idx"),
                                    artists = emptyList(),
                                ),
                        )
                    },
                )

            val eventsFlow = MutableStateFlow<Map<DateAgo, List<EventWithSong>>>(emptyMap())
            val isLoadingMoreFlow = MutableStateFlow(false)
            val canLoadMoreFlow = MutableStateFlow(true)
            val observedSnapshots = CopyOnWriteArrayList<Map<DateAgo, List<EventWithSong>>>()

            val store =
                HistoryEventStore(
                    today = today,
                    thisMonday = thisMonday,
                    lastMonday = lastMonday,
                    eventsFlow = eventsFlow,
                    isLoadingMoreFlow = isLoadingMoreFlow,
                    canLoadMoreFlow = canLoadMoreFlow,
                    pageSize = 5,
                    fetchPage = { limit, offset ->
                        delay(1)
                        val snap = backingEvents.toList()
                        if (offset >= snap.size) emptyList() else snap.subList(offset, minOf(offset + limit, snap.size))
                    },
                    deleteByIds = { ids ->
                        delay(1)
                        val removeSet = ids.toSet()
                        backingEvents.removeAll { it.event.id in removeSet }
                    },
                )

            coroutineScope {
                val jobs =
                    (1..20).map { step ->
                        async(Dispatchers.Default) {
                            if (step % 4 == 0) {
                                store.removeAndReload(listOf(step.toLong()))
                            } else {
                                store.loadMore()
                            }
                            val snapshot = eventsFlow.value
                            observedSnapshots += snapshot
                            // Iterate published map to verify zero ConcurrentModificationException.
                            snapshot.values.sumOf { it.size }
                        }
                    }
                jobs.awaitAll()
            }

            // Final clean reload matches remaining backing events (40 minus 5 deleted = 35).
            while (canLoadMoreFlow.value) {
                store.loadMore()
            }
            val totalRemainingSongs = eventsFlow.value.values.sumOf { it.size }
            assertEquals(35, totalRemainingSongs)
            assertTrue(observedSnapshots.isNotEmpty())
        }
}
