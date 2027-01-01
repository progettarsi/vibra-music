/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.ui.local

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import moe.rukamori.archivetune.db.entities.ArtistEntity
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.db.entities.SongEntity
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

class LocalSongOrderTest {
    private val songs = listOf(
        Song(SongEntity("a", "Café", albumName = "Blue"), listOf(ArtistEntity("1", "Zulu"))),
        Song(SongEntity("b", "cafe", albumName = "Air", dateModified = LocalDateTime.MIN.plusDays(2)), emptyList()),
        Song(SongEntity("c", "Boat", albumName = "Air", dateModified = LocalDateTime.MIN.plusDays(1)),
            listOf(ArtistEntity("2", "Alice"), ArtistEntity("3", "Bob"))),
    )

    @Test
    fun ordersRemainStableForTiesAndMissingFields() = runBlocking {
        val expected = mapOf(
            LocalSongSortType.MODIFIED to listOf("a", "c", "b"),
            LocalSongSortType.ALBUM to listOf("b", "c", "a"),
            LocalSongSortType.NAME to listOf("c", "a", "b"),
            LocalSongSortType.ARTIST to listOf("b", "c", "a"),
        )
        for ((type, order) in expected) {
            for (descending in listOf(false, true)) {
                val actual = flowOf(songs).localSongResults(flowOf(""), type, descending, Locale.US).first()
                assertEquals(if (descending) order.reversed() else order, actual.map { it.id })
            }
        }
    }

    @Test
    fun successiveQueriesSearchTitleAlbumAndAllArtistsInTheSameOrder() = runBlocking {
        val queries = Channel<String>()
        val results = Channel<List<String>>()
        val job = launch {
            flowOf(songs).localSongResults(queries.receiveAsFlow(), LocalSongSortType.NAME, true, Locale.US)
                .collect { rows -> results.send(rows.map { it.id }) }
        }
        try {
            withTimeout(5_000) {
                for ((query, expected) in listOf(
                    "CAF" to listOf("b", "a"),
                    "air" to listOf("b", "c"),
                    "bob" to listOf("c"),
                    "" to listOf("b", "a", "c"),
                )) {
                    queries.send(query)
                    assertEquals(expected, results.receive())
                }
            }
        } finally {
            job.cancel()
        }
    }

    @Test
    fun flippingDescendingFlowReversesWithoutResortingUpstream() = runBlocking {
        val upstreamEmissions = AtomicInteger(0)
        val descending = Channel<Boolean>(Channel.CONFLATED)
        val queries = MutableStateFlow("")
        val results = Channel<List<String>>()
        val job = launch {
            flowOf(songs)
                .onEach { upstreamEmissions.incrementAndGet() }
                .localSongResults(queries, LocalSongSortType.NAME, descending.receiveAsFlow(), Locale.US)
                .collect { rows -> results.send(rows.map { it.id }) }
        }
        try {
            withTimeout(5_000) {
                descending.send(false)
                assertEquals(listOf("c", "a", "b"), results.receive())

                descending.send(true)
                assertEquals(listOf("b", "a", "c"), results.receive())

                descending.send(false)
                assertEquals(listOf("c", "a", "b"), results.receive())
            }
            assertEquals(1, upstreamEmissions.get())
        } finally {
            job.cancel()
        }
    }
}
