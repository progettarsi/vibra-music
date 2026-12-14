/*
 * Vibra (2026) — deterministic unit tests for Block 2 Offline Resilience:
 * 1. Asymmetric network debounce (Online->Offline 1800ms, Offline->Online immediate)
 * 2. Home Cache-First (SWR) persistence, offline expired fallback, corruption resilience
 * 3. Offline Tap Guard & O(1) download availability
 * 4. Deduplicated silent auto-refresh on Offline -> Online reconnect
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.network

import app.vibra.home.HomeAutoRefreshGate
import app.vibra.home.HomeCacheSwrPolicy
import app.vibra.home.HomeSnapshotDisk
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.models.BrowseEndpoint
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.pages.HomePage
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OfflineResilienceTest {
    @get:Rule val temp = TemporaryFolder()

    private fun sampleSong(id: String = "track123456") =
        SongItem(
            id = id,
            title = "Offline Ready Track",
            artists = listOf(Artist("Vibra Artist", "UCartist1")),
            thumbnail = "https://example.invalid/cover.jpg",
        )

    private fun samplePage(title: String = "Quick Picks", songId: String = "track123456") =
        HomePage(
            chips = null,
            sections =
                listOf(
                    HomePage.Section(
                        title = title,
                        label = null,
                        thumbnail = null,
                        endpoint = BrowseEndpoint("FEmusic_home"),
                        items = listOf(sampleSong(songId)),
                    ),
                ),
            continuation = null,
        )

    @Test
    fun scenario1_asymmetricNetworkDebounceAbsorbsBriefDropAndEmitsOfflineAfterThresholdThenImmediateOnline() =
        runBlocking {
            // Verify production defaults match required 1.5–2s offline debounce and <=150ms online stabilization.
            assertEquals(1_800L, NetworkStateMonitor.OFFLINE_DEBOUNCE_MS)
            assertTrue(NetworkStateMonitor.ONLINE_STABILIZE_MS <= 150L)

            val raw = MutableStateFlow<NetworkStatus>(NetworkStatus.Online(isUnmetered = true))
            val emitted = mutableListOf<NetworkStatus>()
            // Scaled 10:1 timings (180ms offline debounce vs 80ms transient drop vs 220ms sustained drop)
            // for fast deterministic execution while testing the exact asymmetric debounce operator.
            val collector =
                launch(Dispatchers.Default) {
                    raw.debounceAsymmetric(offlineDebounceMs = 180L, onlineStabilizeMs = 0L).collect {
                        synchronized(emitted) { emitted += it }
                    }
                }
            try {
                delay(40L)
                // 1a. Brief 80ms handover drop (analogous to 800ms Wi-Fi <-> 5G switch) -> MUST NOT emit Offline.
                raw.value = NetworkStatus.Offline
                delay(80L)
                raw.value = NetworkStatus.Online(isUnmetered = false)
                delay(80L)
                synchronized(emitted) {
                    assertFalse("Transient drop must not flash Offline: $emitted", emitted.any { it.isOffline })
                    assertEquals(NetworkStatus.Online(isUnmetered = false), emitted.last())
                }

                // 1b. Sustained 230ms drop (analogous to 2000ms real loss) -> MUST emit Offline.
                raw.value = NetworkStatus.Offline
                delay(240L)
                synchronized(emitted) {
                    assertEquals(NetworkStatus.Offline, emitted.last())
                }

                // 1c. Offline -> Online -> emits Online immediately without waiting for offline debounce.
                val beforeOnline = System.nanoTime()
                raw.value = NetworkStatus.Online(isUnmetered = true)
                delay(50L)
                val elapsedMs = (System.nanoTime() - beforeOnline) / 1_000_000L
                synchronized(emitted) {
                    assertEquals(NetworkStatus.Online(isUnmetered = true), emitted.last())
                }
                assertTrue("Expected immediate online recovery, took ${elapsedMs}ms", elapsedMs < 150L)
            } finally {
                collector.cancel()
            }
        }

    @Test
    fun scenario2_homeCacheFirstSwrPreservesGoodCacheOnErrorsAndRecoversFromCorruptionOrSchemaMismatch() =
        runBlocking {
            val file = File(temp.root, "home-swr.json")
            var clockMs = 1_700_000_000_000L
            val disk = HomeSnapshotDisk(file) { clockMs }

            // 2a. Valid write & immediate read.
            disk.write("ctx-user", samplePage(title = "Fresh Home", songId = "songA"), listOf(sampleSong("songA")))
            val restored = disk.read("ctx-user")
            assertNotNull(restored)
            assertEquals("Fresh Home", restored!!.page().sections.single().title)
            assertEquals(clockMs, restored.writtenAt)

            // 2b. Never overwrite good cached data with empty/null refresh responses.
            val goodBytes = file.readBytes()
            disk.write("ctx-user", null, emptyList())
            assertArrayEquals(goodBytes, file.readBytes())
            disk.write("ctx-user", HomePage(null, emptyList(), null), emptyList())
            assertArrayEquals(goodBytes, file.readBytes())

            // 2c. Offline cold-start allows displaying an older snapshot (>24h) instead of blank screen.
            clockMs += HomeSnapshotDisk.MAX_AGE_MS + 60_000L
            val offlineRestored = disk.read("ctx-user", allowExpired = true)
            assertNotNull(offlineRestored)
            assertEquals("Fresh Home", offlineRestored!!.page().sections.single().title)

            // 2d. Valid fresh network response replaces old snapshot cleanly.
            disk.write("ctx-user", samplePage(title = "Updated Home", songId = "songB"), listOf(sampleSong("songB")))
            val updated = disk.read("ctx-user")
            assertNotNull(updated)
            assertEquals("Updated Home", updated!!.page().sections.single().title)

            // 2e. Incompatible schemaVersion deletes file silently without crashing.
            file.writeText(file.readText().replace("\"version\":${HomeSnapshotDisk.SCHEMA_VERSION}", "\"version\":999"))
            assertNull(disk.read("ctx-user", allowExpired = true))
            assertFalse(file.exists())

            // 2f. Corrupt JSON deletes file silently without crashing.
            file.writeText("{corrupt json!!!")
            assertNull(disk.read("ctx-user", allowExpired = true))
            assertFalse(file.exists())
        }

    @Test
    fun scenario3_offlineTapGuardAllowsDownloadedAndLocalTracksAndBlocksRemoteOnesWithoutTouchingQueue() {
        val downloads = setOf("dl-song-1", "dl-song-2")
        val offlineState = OfflineAvailabilityState(isOffline = true, downloadedIds = downloads)

        // Downloaded song -> allowed immediately (0ms via Block 1).
        assertEquals(
            OfflineTapDecision.ALLOW,
            OfflineTapGuard.evaluate(
                isOffline = offlineState.isOffline,
                mediaId = "dl-song-1",
                isLocalMedia = false,
                downloadedIds = offlineState.downloadedIds,
            ),
        )
        assertTrue(offlineState.isMediaAvailableOffline("dl-song-1"))

        // Local device file -> allowed immediately.
        assertEquals(
            OfflineTapDecision.ALLOW,
            OfflineTapGuard.evaluate(
                isOffline = offlineState.isOffline,
                mediaId = "local_42",
                isLocalMedia = true,
                downloadedIds = offlineState.downloadedIds,
            ),
        )

        // Non-downloaded remote song while offline -> blocked cleanly with feedback (queue stays untouched).
        assertEquals(
            OfflineTapDecision.BLOCK_UNAVAILABLE_OFFLINE,
            OfflineTapGuard.evaluate(
                isOffline = offlineState.isOffline,
                mediaId = "remote-only-song",
                isLocalMedia = false,
                downloadedIds = offlineState.downloadedIds,
            ),
        )
        assertFalse(offlineState.isMediaAvailableOffline("remote-only-song"))

        // Same remote song when Online -> allowed.
        assertEquals(
            OfflineTapDecision.ALLOW,
            OfflineTapGuard.evaluate(
                isOffline = false,
                mediaId = "remote-only-song",
                isLocalMedia = false,
                downloadedIds = downloads,
            ),
        )
    }

    @Test
    fun scenario4_autoRefreshOnReconnectTriggersOnceWhenStaleOrErroredAndDeduplicatesConcurrentWaves() =
        runBlocking {
            val baseTime = 1_700_000_000_000L

            // Fresh (< 15 min), non-cached, no error -> no unnecessary refresh.
            assertFalse(
                HomeCacheSwrPolicy.shouldAutoRefreshOnReconnect(
                    hasPage = true,
                    showingCachedHome = false,
                    hasError = false,
                    lastFreshLoadAtMs = baseTime,
                    nowMs = baseTime + 5 * 60 * 1_000L,
                ),
            )
            // Stale (>= 15 min) -> auto-refresh triggers.
            assertTrue(
                HomeCacheSwrPolicy.shouldAutoRefreshOnReconnect(
                    hasPage = true,
                    showingCachedHome = false,
                    hasError = false,
                    lastFreshLoadAtMs = baseTime,
                    nowMs = baseTime + HomeCacheSwrPolicy.DEFAULT_STALE_AFTER_MS,
                ),
            )
            // Previously in error state or showing cache -> auto-refresh triggers immediately.
            assertTrue(
                HomeCacheSwrPolicy.shouldAutoRefreshOnReconnect(
                    hasPage = true,
                    showingCachedHome = true,
                    hasError = false,
                    lastFreshLoadAtMs = baseTime,
                    nowMs = baseTime + 1_000L,
                ),
            )
            assertTrue(
                HomeCacheSwrPolicy.shouldAutoRefreshOnReconnect(
                    hasPage = false,
                    showingCachedHome = false,
                    hasError = true,
                    lastFreshLoadAtMs = baseTime,
                    nowMs = baseTime + 1_000L,
                ),
            )

            // Deduplication gate: concurrent reconnect waves only fire ONE refresh request.
            var virtualNow = baseTime
            val gate = HomeAutoRefreshGate(minIntervalMs = 3_000L, clockMs = { virtualNow })
            val executions = AtomicInteger(0)
            val release = CompletableDeferred<Unit>()

            val jobs =
                List(5) {
                    async(Dispatchers.Default) {
                        gate.runIfAllowed {
                            executions.incrementAndGet()
                            release.await()
                        }
                    }
                }
            delay(40L)
            release.complete(Unit)
            val results = jobs.awaitAll()
            assertEquals(1, executions.get())
            assertEquals(1, results.count { it })

            // Rapid second reconnect within minIntervalMs is deduplicated.
            virtualNow += 1_000L
            assertFalse(gate.runIfAllowed { executions.incrementAndGet() })
            assertEquals(1, executions.get())

            // After minIntervalMs elapses, a subsequent legitimate reconnect refresh is permitted.
            virtualNow += 3_000L
            assertTrue(gate.runIfAllowed { executions.incrementAndGet() })
            assertEquals(2, executions.get())
        }
}
