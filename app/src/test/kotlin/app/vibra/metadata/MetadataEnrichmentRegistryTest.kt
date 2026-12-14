/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.metadata

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class MetadataEnrichmentRegistryTest {
    private class FakeProvider(
        private val delayMs: Long = 20L,
        private val artistBlock: suspend (String, String) -> EnrichedMetadata? = { _, _ -> null },
        private val albumBlock: suspend (String, String, String) -> EnrichedMetadata? = { _, _, _ -> null },
    ) : MetadataEnrichmentProvider {
        val artistCalls = AtomicInteger(0)
        val albumCalls = AtomicInteger(0)
        val activeConcurrent = AtomicInteger(0)
        val peakConcurrent = AtomicInteger(0)

        private fun trackPeak(current: Int) {
            while (true) {
                val prev = peakConcurrent.get()
                if (current <= prev || peakConcurrent.compareAndSet(prev, current)) break
            }
        }

        override suspend fun fetchArtist(
            browseId: String,
            artistName: String,
            catalogueTitles: Collection<String>,
        ): EnrichedMetadata? {
            artistCalls.incrementAndGet()
            val c = activeConcurrent.incrementAndGet()
            trackPeak(c)
            try {
                if (delayMs > 0) delay(delayMs)
                return artistBlock(browseId, artistName)
            } finally {
                activeConcurrent.decrementAndGet()
            }
        }

        override suspend fun fetchAlbum(
            albumId: String,
            albumTitle: String,
            artistName: String,
            includeMotion: Boolean,
        ): EnrichedMetadata? {
            albumCalls.incrementAndGet()
            val c = activeConcurrent.incrementAndGet()
            trackPeak(c)
            try {
                if (delayMs > 0) delay(delayMs)
                return albumBlock(albumId, albumTitle, artistName)
            } finally {
                activeConcurrent.decrementAndGet()
            }
        }
    }

    @Test
    fun `enforces strict priority APPLE_MUSIC greater than SPOTIFY greater than YTM until TTL expires`() {
        var now = 10_000L
        val registry =
            MetadataEnrichmentRegistry(
                dao = null,
                provider = FakeProvider(),
                clock = { now },
                hitTtlMs = 1_000L,
                negativeTtlMs = 500L,
                batchFlushWindowMs = 0L,
                preloadOnInit = false,
            )

        val key = MetadataNormalization.artistEntityKey("UC123")
        val alias = MetadataNormalization.artistLookupAlias("thasup")

        // YTM accepted first
        assertTrue(
            registry.record(
                EnrichedMetadata(
                    entityKey = key,
                    entityType = EnrichmentEntityType.ARTIST,
                    lookupAlias = alias,
                    source = EnrichmentSource.YTM,
                    imageUrl = "https://ytm/1.jpg",
                ),
                immediateFlush = true,
            ),
        )
        assertEquals("https://ytm/1.jpg", registry.peekImageUrl(key))

        // Spotify upgrades YTM
        assertTrue(
            registry.record(
                EnrichedMetadata(
                    entityKey = key,
                    entityType = EnrichmentEntityType.ARTIST,
                    lookupAlias = alias,
                    source = EnrichmentSource.SPOTIFY,
                    imageUrl = "https://spotify/1.jpg",
                ),
                immediateFlush = true,
            ),
        )
        assertEquals("https://spotify/1.jpg", registry.peekImageUrl(key))

        // Apple Music upgrades Spotify
        assertTrue(
            registry.record(
                EnrichedMetadata(
                    entityKey = key,
                    entityType = EnrichmentEntityType.ARTIST,
                    lookupAlias = alias,
                    source = EnrichmentSource.APPLE_MUSIC,
                    imageUrl = "https://apple/1.jpg",
                    animatedArtworkUrl = "https://apple/motion.m3u8",
                ),
                immediateFlush = true,
            ),
        )
        assertEquals("https://apple/1.jpg", registry.peekImageUrl(key))
        // Lookup by normalized alias works O(1) too
        assertEquals("https://apple/1.jpg", registry.peekImageUrl(null, alias))

        // Lower sources (Spotify / YTM / NEGATIVE) MUST NEVER overwrite valid Apple Music entry
        assertFalse(
            registry.record(
                EnrichedMetadata(
                    entityKey = key,
                    entityType = EnrichmentEntityType.ARTIST,
                    lookupAlias = alias,
                    source = EnrichmentSource.SPOTIFY,
                    imageUrl = "https://spotify/downgrade.jpg",
                ),
                immediateFlush = true,
            ),
        )
        assertFalse(
            registry.record(
                EnrichedMetadata(
                    entityKey = key,
                    entityType = EnrichmentEntityType.ARTIST,
                    lookupAlias = alias,
                    source = EnrichmentSource.YTM,
                    imageUrl = "https://ytm/downgrade.jpg",
                ),
                immediateFlush = true,
            ),
        )
        assertEquals("https://apple/1.jpg", registry.peekImageUrl(key))

        // After TTL expires, a new record may replace it
        now += 2_000L
        assertNull(registry.peekImageUrl(key))
        assertTrue(
            registry.record(
                EnrichedMetadata(
                    entityKey = key,
                    entityType = EnrichmentEntityType.ARTIST,
                    lookupAlias = alias,
                    source = EnrichmentSource.SPOTIFY,
                    imageUrl = "https://spotify/fresh.jpg",
                ),
                immediateFlush = true,
            ),
        )
        assertEquals("https://spotify/fresh.jpg", registry.peekImageUrl(key))
    }

    @Test
    fun `deduplicates concurrent inFlight lookups, enforces semaphore cap, and negative-caches misses`() =
        runBlocking {
            var now = 100_000L
            val provider =
                FakeProvider(
                    delayMs = 40L,
                    artistBlock = { id, name ->
                        if (id == "UC_MISS") {
                            null
                        } else {
                            EnrichedMetadata(
                                entityKey = MetadataNormalization.artistEntityKey(id),
                                entityType = EnrichmentEntityType.ARTIST,
                                lookupAlias = MetadataNormalization.artistLookupAlias(name),
                                source = EnrichmentSource.APPLE_MUSIC,
                                imageUrl = "https://apple/$id.jpg",
                            )
                        }
                    },
                )
            val registry =
                MetadataEnrichmentRegistry(
                    dao = null,
                    provider = provider,
                    clock = { now },
                    hitTtlMs = 60_000L,
                    negativeTtlMs = 10_000L,
                    batchFlushWindowMs = 0L,
                    maxConcurrentRequests = 3,
                    preloadOnInit = false,
                )

            // 1. 6 parallel calls for the SAME artist -> strictly 1 provider call (inFlight dedup)
            val sameResults =
                (1..6).map {
                    async { registry.enrichArtist("UC_SAME", "thasup", listOf("blun7")) }
                }.awaitAll()
            assertEquals(1, provider.artistCalls.get())
            assertTrue(sameResults.all { it?.imageUrl == "https://apple/UC_SAME.jpg" })

            // 2. 8 distinct artists in parallel -> peak concurrency never exceeds semaphore cap (3)
            (1..8).map { idx ->
                async { registry.enrichArtist("UC_PAR_$idx", "Artist $idx", listOf("Track $idx")) }
            }.awaitAll()
            assertTrue("Peak concurrency was ${provider.peakConcurrent.get()}", provider.peakConcurrent.get() <= 3)

            // 3. Negative cache prevents repeated calls within 10s negative TTL
            val callsBeforeMiss = provider.artistCalls.get()
            assertNull(registry.enrichArtist("UC_MISS", "Unknown Artist", listOf("Song")))
            assertEquals(callsBeforeMiss + 1, provider.artistCalls.get())
            assertNull(registry.enrichArtist("UC_MISS", "Unknown Artist", listOf("Song")))
            assertEquals(callsBeforeMiss + 1, provider.artistCalls.get())

            // After negative TTL expires, lookup is allowed again
            now += 15_000L
            assertNull(registry.enrichArtist("UC_MISS", "Unknown Artist", listOf("Song")))
            assertEquals(callsBeforeMiss + 2, provider.artistCalls.get())
        }

    @Test
    fun `recordBatch updates StateFlow in a single atomic map publication`() {
        val registry =
            MetadataEnrichmentRegistry(
                dao = null,
                provider = FakeProvider(),
                batchFlushWindowMs = 0L,
                preloadOnInit = false,
            )
        val initialMapRef = registry.entries.value
        val items =
            (1..10).map { i ->
                EnrichedMetadata(
                    entityKey = MetadataNormalization.albumEntityKey("al_$i"),
                    entityType = EnrichmentEntityType.ALBUM,
                    source = EnrichmentSource.APPLE_MUSIC,
                    imageUrl = "https://apple/al_$i.jpg",
                )
            }
        val accepted = registry.recordBatch(items)
        assertEquals(10, accepted)
        assertEquals(10, registry.entries.value.size)
        assertTrue(registry.entries.value !== initialMapRef)
        assertEquals("https://apple/al_7.jpg", registry.peekImageUrl(MetadataNormalization.albumEntityKey("al_7")))
    }
}
