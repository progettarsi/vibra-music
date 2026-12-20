/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */
package moe.rukamori.archivetune.morideobfuscator.youtubei

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.atomic.AtomicInteger

class YoutubeiPlayerRefreshCoordinatorTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun swrDiskHitSkipsRemotePlayerIdFetchWhenTtlIsFresh() = runTest {
        val now = 100_000_000L
        val cache = YoutubeiDiskCache(tempFolder.newFolder("swr-hit"), clock = { now })
        cache.writeBytes("cachedP1", "binary-p1".toByteArray())
        cache.registerValidPlayer("cachedP1", checkedAtMs = now)

        val remoteFetchCalls = AtomicInteger(0)
        val extractCalls = AtomicInteger(0)
        val coordinator =
            YoutubeiPlayerRefreshCoordinator(
                diskCache = cache,
                fetchRemotePlayerId = {
                    remoteFetchCalls.incrementAndGet()
                    "remoteP2"
                },
                extractPlayer = { _, _ -> extractCalls.incrementAndGet() },
                onPlayerReady = {},
                scope = backgroundScope,
                clock = { now + 60_000L }, // 1 minute later (< 6h TTL)
            )

        assertEquals("cachedP1", cache.latestValidPlayerIdSnapshot())
        val outcome = coordinator.refreshInBackgroundIfNeeded()
        assertEquals(PlayerRefreshOutcome.SKIPPED_TTL_FRESH, outcome)
        assertEquals(0, remoteFetchCalls.get())
        assertEquals(0, extractCalls.get())
    }

    @Test
    fun expiredTtlWithUnchangedRemotePlayerIdSkipsQuickJsAndUpdatesTtl() = runTest {
        var now = 200_000_000L
        val cache = YoutubeiDiskCache(tempFolder.newFolder("ttl-unchanged"), clock = { now })
        cache.writeBytes("player01", "binary-p1".toByteArray())
        cache.registerValidPlayer("player01", checkedAtMs = now)

        val remoteFetchCalls = AtomicInteger(0)
        val extractCalls = AtomicInteger(0)
        val notified = mutableListOf<String>()
        val coordinator =
            YoutubeiPlayerRefreshCoordinator(
                diskCache = cache,
                fetchRemotePlayerId = {
                    remoteFetchCalls.incrementAndGet()
                    "player01"
                },
                extractPlayer = { _, _ -> extractCalls.incrementAndGet() },
                onPlayerReady = { notified.add(it) },
                scope = backgroundScope,
                clock = { now },
            )

        // Advance past 6-hour TTL.
        now += YoutubeiDiskCache.PLAYER_CHECK_TTL_MS + 1_000L
        val firstOutcome = coordinator.refreshInBackgroundIfNeeded()
        assertEquals(PlayerRefreshOutcome.UP_TO_DATE, firstOutcome)
        assertEquals(1, remoteFetchCalls.get())
        assertEquals(0, extractCalls.get())
        assertEquals(listOf("player01"), notified)

        // Subsequent check within new 6h window skips network completely.
        now += 30_000L
        val secondOutcome = coordinator.refreshInBackgroundIfNeeded()
        assertEquals(PlayerRefreshOutcome.SKIPPED_TTL_FRESH, secondOutcome)
        assertEquals(1, remoteFetchCalls.get())
        assertEquals(0, extractCalls.get())
    }

    @Test
    fun legacyDiskCacheEntryIsMigratedToManifestWithoutRewriting() = runTest {
        val now = 300_000_000L
        val cache = YoutubeiDiskCache(tempFolder.newFolder("legacy-migrate"), clock = { now })
        // Pre-existing file from before manifest rollout (no manifest yet).
        cache.writeBytes("legacyP1", "legacy-binary".toByteArray())
        assertTrue(cache.validPlayerIds().isEmpty())

        val notified = mutableListOf<String>()
        val coordinator =
            YoutubeiPlayerRefreshCoordinator(
                diskCache = cache,
                fetchRemotePlayerId = { "legacyP1" },
                extractPlayer = { _, _ ->
                    // Simulates extractAndCachePlayer validating via Player.fromCache
                    // and returning source="disk" without calling cache.write().
                },
                onPlayerReady = { notified.add(it) },
                scope = backgroundScope,
                clock = { now },
            )

        val outcome = coordinator.refreshInBackgroundIfNeeded()
        assertEquals(PlayerRefreshOutcome.EXTRACTED, outcome)
        assertEquals(listOf("legacyP1"), cache.validPlayerIds())
        assertEquals(now, cache.lastRemoteCheckAtMs())
        assertEquals(listOf("legacyP1"), notified)
    }

    @Test
    fun singleFlightDeduplicatesIsolatedBackgroundRefreshAndCriticalPathFallback() = runTest {
        val now = 400_000_000L
        val cache = YoutubeiDiskCache(tempFolder.newFolder("single-flight"), clock = { now })

        val extractionStarted = CompletableDeferred<ExtractionPrioritySignal>()
        val finishExtraction = CompletableDeferred<Unit>()
        val extractCalls = AtomicInteger(0)
        val notified = mutableListOf<String>()

        val coordinator =
            YoutubeiPlayerRefreshCoordinator(
                diskCache = cache,
                fetchRemotePlayerId = { "newPlayer2" },
                extractPlayer = { playerId, prioritySignal ->
                    extractCalls.incrementAndGet()
                    extractionStarted.complete(prioritySignal)
                    finishExtraction.await()
                    cache.writeBytes(playerId, "extracted-binary".toByteArray())
                },
                onPlayerReady = { notified.add(it) },
                scope = backgroundScope,
                clock = { now },
            )

        val backgroundJob = async { coordinator.refreshInBackgroundIfNeeded() }
        val signal = extractionStarted.await()
        assertFalse("Background refresh must start at background priority", signal.isForegroundRequested())

        // Critical path Play arrives while isolated worker is mid-parse on empty cache.
        val criticalPathJob = async { coordinator.ensureFreshPlayerForCriticalPath(invalidatedPlayerId = null) }
        // Let critical path attach and boost priority before releasing extraction.
        while (!signal.isForegroundRequested()) {
            kotlinx.coroutines.yield()
        }
        assertTrue("Joining foreground Play must boost isolated worker priority", signal.isForegroundRequested())

        finishExtraction.complete(Unit)

        assertEquals(PlayerRefreshOutcome.EXTRACTED, backgroundJob.await())
        assertEquals("newPlayer2", criticalPathJob.await())
        assertEquals("Exactly one AST extraction must execute", 1, extractCalls.get())
        assertEquals(listOf("newPlayer2"), cache.validPlayerIds())
        assertEquals(listOf("newPlayer2"), notified)
    }

    @Test
    fun stale403VerificationAppliesCooldownWhenUnchangedAndInvalidatesWhenRotated() = runTest {
        var now = 500_000_000L
        val cache = YoutubeiDiskCache(tempFolder.newFolder("stale-403"), clock = { now })
        cache.writeBytes("playerV1", "v1-data".toByteArray())
        cache.registerValidPlayer("playerV1", checkedAtMs = now)

        var remotePlayerId = "playerV1"
        val remoteFetchCalls = AtomicInteger(0)
        val extractCalls = AtomicInteger(0)
        val notified = mutableListOf<String>()

        val coordinator =
            YoutubeiPlayerRefreshCoordinator(
                diskCache = cache,
                fetchRemotePlayerId = {
                    remoteFetchCalls.incrementAndGet()
                    remotePlayerId
                },
                extractPlayer = { playerId, _ ->
                    extractCalls.incrementAndGet()
                    cache.writeBytes(playerId, "extracted-$playerId".toByteArray())
                },
                onPlayerReady = { notified.add(it) },
                scope = backgroundScope,
                clock = { now },
                staleCheckCooldownMs = 60_000L,
            )

        // 1. 403 arrives while remote player is still playerV1 -> NOT stale, cache preserved.
        assertFalse(coordinator.refreshPlayerIfStale("playerV1"))
        assertEquals(1, remoteFetchCalls.get())
        assertEquals(0, extractCalls.get())
        assertTrue(cache.hasValidPlayer("playerV1"))

        // 2. Another 403 10s later -> skipped by 60s cooldown (0 extra /iframe_api calls).
        now += 10_000L
        assertFalse(coordinator.refreshPlayerIfStale("playerV1"))
        assertEquals(1, remoteFetchCalls.get())

        // 3. After 60s cooldown, YouTube has rotated to playerV2 -> playerV1 invalidated, playerV2 extracted.
        now += 55_000L
        remotePlayerId = "playerV2"
        assertTrue(coordinator.refreshPlayerIfStale("playerV1"))
        assertEquals(2, remoteFetchCalls.get())
        assertEquals(1, extractCalls.get())
        assertFalse(cache.hasValidPlayer("playerV1"))
        assertEquals(listOf("playerV2"), cache.validPlayerIds())
        assertEquals(listOf("playerV2"), notified)
    }

    @Test
    fun prioritySignalClearsTidOnDetachAndSwallowsPriorityExceptions() {
        val currentThreadCalls = mutableListOf<Int>()
        val byTidCalls = mutableListOf<Pair<Int, Int>>()

        val signal =
            ExtractionPrioritySignal(
                initialForeground = false,
                applyCurrentThreadPriority = { priority ->
                    currentThreadCalls.add(priority)
                },
                applyThreadPriorityByTid = { tid, priority ->
                    byTidCalls.add(tid to priority)
                    throw SecurityException("Simulated restrictive kernel")
                },
            )

        signal.attachCurrentThread(tid = 4242)
        assertEquals(4242, signal.attachedTidForTesting())
        assertEquals(listOf(ExtractionPrioritySignal.PRIORITY_BACKGROUND), currentThreadCalls)

        // Boost catches SecurityException cleanly.
        signal.boostToForeground()
        assertEquals(listOf(4242 to ExtractionPrioritySignal.PRIORITY_FOREGROUND), byTidCalls)

        // Detach zeroes tid and restores default priority; subsequent boosts never touch old tid.
        signal.detachCurrentThread()
        assertEquals(0, signal.attachedTidForTesting())
        assertEquals(
            listOf(
                ExtractionPrioritySignal.PRIORITY_BACKGROUND,
                ExtractionPrioritySignal.PRIORITY_FOREGROUND,
            ),
            currentThreadCalls,
        )

        val postDetachSignal =
            ExtractionPrioritySignal(
                initialForeground = false,
                applyCurrentThreadPriority = {},
                applyThreadPriorityByTid = { tid, priority -> byTidCalls.add(tid to priority) },
            )
        postDetachSignal.attachCurrentThread(tid = 9999)
        postDetachSignal.detachCurrentThread()
        postDetachSignal.boostToForeground()
        // No new byTid call after detach.
        assertEquals(1, byTidCalls.size)
    }
}
