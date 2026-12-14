/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.state

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class UiUpdateCoalescerTest {
    private data class SampleUi(
        val title: String = "",
        val logoReady: Boolean = false,
        val artReady: Boolean = false,
        val durationsReady: Boolean = false,
        val likedByUser: Boolean = false,
    )

    @Test
    fun `commitBackground coalesces multiple rapid async updates into a single StateFlow emit`() = runBlocking {
        val coalescer = UiUpdateCoalescer(SampleUi(title = "Album"), this, coalesceWindowMs = 80L)

        val emissions = mutableListOf<SampleUi>()
        val collectJob = launch { coalescer.state.toList(emissions) }
        delay(15L)
        assertEquals(1, emissions.size)

        // 3 rapid background arrivals within 30ms
        coalescer.commitBackground { it.copy(artReady = true) }
        delay(10L)
        coalescer.commitBackground { it.copy(logoReady = true) }
        delay(10L)
        coalescer.commitBackground { it.copy(durationsReady = true) }

        // Not emitted yet (still inside 80ms coalescing window)
        assertEquals(1, emissions.size)

        // Wait past 80ms -> strictly ONE atomic combined emission
        delay(100L)
        assertEquals(2, emissions.size)
        assertEquals(
            SampleUi(title = "Album", logoReady = true, artReady = true, durationsReady = true),
            emissions.last(),
        )
        collectJob.cancel()
    }

    @Test
    fun `commitImmediate applies direct user actions with 0ms latency and folds buffered background state`() = runBlocking {
        val coalescer = UiUpdateCoalescer(SampleUi(title = "Album"), this, coalesceWindowMs = 90L)

        // Background enrichment arrives first and is buffered
        coalescer.commitBackground { it.copy(artReady = true) }
        assertEquals(false, coalescer.state.value.artReady)

        // User immediately taps Like -> 0ms latency
        coalescer.commitImmediate { it.copy(likedByUser = true) }
        assertEquals(true, coalescer.state.value.likedByUser)
        assertEquals(true, coalescer.state.value.artReady)
    }
}
