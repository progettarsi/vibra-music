/*
 * Vibra (2026) — deterministic unit tests verifying that the "For You" Hero artist subtitle
 * and cover preview are derived from the exact ordered queue launched by Play.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.ui.home

import kotlinx.coroutines.test.runTest
import moe.rukamori.archivetune.models.MediaMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ForYouCoherenceTest {
    private fun track(
        id: String,
        artistName: String,
        thumb: String = "https://img.example/$id.jpg",
    ): MediaMetadata =
        MediaMetadata(
            id = id,
            title = "Track $id",
            artists = listOf(MediaMetadata.Artist(id = "ar-$artistName", name = artistName)),
            duration = 180,
            thumbnailUrl = thumb,
        )

    @Test
    fun adaptiveSessionDerivesSubtitleArtistsStrictlyFromPlayedAdaptiveQueue() =
        runTest {
            // Raw candidates are dominated by "Unplayed Candidate Artist", which is NOT in the adaptive queue.
            val rawCandidates =
                (1..12).map { i -> track("cand-$i", "Unplayed Candidate Artist") }

            // Adaptive queue (what Play will actually enqueue) leads with Daft Punk, Justice, Kavinsky.
            val adaptiveQueue =
                listOf(
                    track("a-1", "Daft Punk"),
                    track("a-2", "Daft Punk"), // duplicate artist must be deduplicated
                    track("a-3", "Justice"),
                    track("a-4", "Kavinsky"),
                    track("a-5", "Gesaffelstein"),
                    track("a-6", "M83"),
                    track("a-7", "Phoenix"),
                    track("a-8", "Air"),
                )

            val session =
                ForYouSessionComposer.compose(
                    signature = 101,
                    offline = false,
                    candidates = rawCandidates,
                    adaptiveTracks = adaptiveQueue,
                    chosenFallbackId = "cand-1",
                )
            assertNotNull(session)
            session!!

            assertTrue(session.isAdaptive)
            assertEquals(adaptiveQueue.map { it.id }, session.orderedTracks.map { it.id })
            assertEquals(
                listOf("Daft Punk", "Justice", "Kavinsky"),
                session.preview.featuredArtists.items,
            )

            // Every subtitle artist MUST appear in the exact ordered playback queue.
            val playedQueueArtists = session.orderedTracks.mapNotNull { it.artists.firstOrNull()?.name }.toSet()
            assertTrue(
                "Hero subtitle artists must be a strict subset of the queue played by Hero Play",
                session.preview.featuredArtists.all { it in playedQueueArtists },
            )
            assertTrue("Unplayed raw candidate artist must never leak into subtitle", "Unplayed Candidate Artist" !in session.preview.featuredArtists)
        }

    @Test
    fun fallbackAndOfflineSessionAlignsSubtitleArtistsWithExactPlayOrder() =
        runTest {
            val candidates =
                listOf(
                    track("t-1", "Radiohead"),
                    track("t-2", "Tame Impala"),
                    track("t-3", "Arctic Monkeys"),
                    track("t-4", "The Strokes"),
                    track("t-5", "Gorillaz"),
                )

            // Deterministic fallback order: lead track "t-3" (Arctic Monkeys), followed by remaining in deterministic order.
            val session =
                ForYouSessionComposer.compose(
                    signature = 202,
                    offline = true,
                    candidates = candidates,
                    adaptiveTracks = emptyList(),
                    chosenFallbackId = "t-3",
                    fallbackShuffle = { it.reversed() },
                )
            assertNotNull(session)
            session!!

            assertEquals(listOf("t-3", "t-5", "t-4", "t-2", "t-1"), session.orderedTracks.map { it.id })
            assertEquals(
                listOf("Arctic Monkeys", "Gorillaz", "The Strokes"),
                session.preview.featuredArtists.items,
            )

            // Subtitle artists match the exact first 3 unique artists of orderedTracks.
            val expectedHeadArtists =
                session.orderedTracks
                    .mapNotNull { it.artists.firstOrNull()?.name }
                    .distinct()
                    .take(3)
            assertEquals(expectedHeadArtists, session.preview.featuredArtists.items)
        }

    @Test
    fun refreshRegeneratesQueueAndSubtitleSynchronouslyFromSingleObject() =
        runTest {
            val firstBatch =
                (1..8).map { i -> track("r1-$i", "Alpha $i") }
            val secondBatch =
                (1..8).map { i -> track("r2-$i", "Beta $i") }

            val beforeRefresh =
                ForYouSessionComposer.compose(
                    signature = 1,
                    offline = false,
                    candidates = firstBatch,
                    adaptiveTracks = firstBatch,
                    chosenFallbackId = null,
                )!!
            val afterRefresh =
                ForYouSessionComposer.compose(
                    signature = 2,
                    offline = false,
                    candidates = secondBatch,
                    adaptiveTracks = secondBatch,
                    chosenFallbackId = null,
                )!!

            assertEquals(listOf("Alpha 1", "Alpha 2", "Alpha 3"), beforeRefresh.preview.featuredArtists.items)
            assertEquals(listOf("Beta 1", "Beta 2", "Beta 3"), afterRefresh.preview.featuredArtists.items)
            assertEquals(afterRefresh.orderedTracks.take(3).map { it.artists.first().name }, afterRefresh.preview.featuredArtists.items)
        }
}
