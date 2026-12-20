/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */
package moe.rukamori.archivetune.morideobfuscator.youtubei

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class YoutubeiDiskCacheTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun atomicWriteLeavesNoTempFilesAndDoesNotAutoRegisterArbitraryKeys() = runTest {
        var now = 1_000_000L
        val dir = tempFolder.newFolder("cache-atomic")
        val cache = YoutubeiDiskCache(dir, clock = { now })

        val orphanTmp = File(dir, "stale.tmp").apply { writeText("partial") }
        assertTrue(orphanTmp.exists())

        val arbitraryPayload = "arbitrary-session-data".toByteArray()
        cache.writeBytes("innertube_session_data", arbitraryPayload)
        assertArrayEquals(arbitraryPayload, cache.readBytes("innertube_session_data"))
        // Arbitrary write must NOT pollute the validated player manifest.
        assertNull(cache.latestValidPlayerId())
        assertTrue(cache.validPlayerIds().isEmpty())

        val playerPayload = "player-binary-v1".toByteArray()
        cache.writeBytes("playerA1", playerPayload)
        assertTrue(cache.registerValidPlayer("playerA1", checkedAtMs = now))

        // Overwrite atomically with updated content.
        val updatedPayload = "player-binary-v2".toByteArray()
        cache.writeBytes("playerA1", updatedPayload)
        assertArrayEquals(updatedPayload, cache.readBytes("playerA1"))

        // No .tmp files left behind and orphan .tmp was pruned on registerValidPlayer.
        val remainingTmpFiles = dir.listFiles()?.filter { it.name.endsWith(YoutubeiDiskCache.TEMP_SUFFIX) }.orEmpty()
        assertTrue("Expected no .tmp files, found: $remainingTmpFiles", remainingTmpFiles.isEmpty())
        assertEquals(listOf("playerA1"), cache.validPlayerIds())
    }

    @Test
    fun pruningKeepsAtMostTwoValidPlayersAndProtectsActivePrimaryPlayer() = runTest {
        var now = 5_000_000L
        val dir = tempFolder.newFolder("cache-prune")
        val cache = YoutubeiDiskCache(dir, clock = { now })

        cache.writeBytes("player01", "data-1".toByteArray())
        assertTrue(cache.registerValidPlayer("player01", checkedAtMs = now))
        cache.setActivePlayerId("player01")

        now += 1_000L
        cache.writeBytes("player02", "data-2".toByteArray())
        assertTrue(cache.registerValidPlayer("player02", checkedAtMs = now))
        assertEquals(listOf("player02", "player01"), cache.validPlayerIds())

        // Insert a 3rd player while Primary is still actively using player01.
        now += 1_000L
        cache.writeBytes("player03", "data-3".toByteArray())
        assertTrue(cache.registerValidPlayer("player03", checkedAtMs = now))

        // Manifest keeps only the 2 newest valid players [player03, player02],
        // while player01's file stays readable on disk because it is activePlayerId!
        assertEquals(listOf("player03", "player02"), cache.validPlayerIds())
        assertArrayEquals("data-1".toByteArray(), cache.readBytes("player01"))
        assertArrayEquals("data-2".toByteArray(), cache.readBytes("player02"))
        assertArrayEquals("data-3".toByteArray(), cache.readBytes("player03"))

        // Once Primary hot-swaps to player03, evicted player01 is cleaned up from disk.
        cache.setActivePlayerId("player03")
        assertNull(cache.readBytes("player01"))
        assertArrayEquals("data-2".toByteArray(), cache.readBytes("player02"))
        assertArrayEquals("data-3".toByteArray(), cache.readBytes("player03"))

        // Insert a 4th player while player03 is active: player02 (inactive oldest) is immediately deleted.
        now += 1_000L
        cache.writeBytes("player04", "data-4".toByteArray())
        assertTrue(cache.registerValidPlayer("player04", checkedAtMs = now))
        assertEquals(listOf("player04", "player03"), cache.validPlayerIds())
        assertNull(cache.readBytes("player02"))
        assertArrayEquals("data-3".toByteArray(), cache.readBytes("player03"))
        assertArrayEquals("data-4".toByteArray(), cache.readBytes("player04"))
    }

    @Test
    fun sixHourTtlPersistsAcrossCacheInstancesAndAlwaysChecksWhenEmpty() = runTest {
        var now = 10_000_000L
        val dir = tempFolder.newFolder("cache-ttl")
        val firstInstance = YoutubeiDiskCache(dir, clock = { now })

        // Empty cache always needs a check even if a check timestamp was recorded.
        assertTrue(firstInstance.shouldPerformSilentCheck(now))
        firstInstance.recordRemoteCheckSuccess(now)
        assertTrue(firstInstance.shouldPerformSilentCheck(now))

        // Populate one valid player and persist timestamp.
        firstInstance.writeBytes("player99", "payload".toByteArray())
        assertTrue(firstInstance.registerValidPlayer("player99", checkedAtMs = now))
        assertFalse(firstInstance.shouldPerformSilentCheck(now))

        // Simulate app restart with a brand-new YoutubeiDiskCache instance reading persisted manifest.
        val restartedInstance = YoutubeiDiskCache(dir, clock = { now })
        assertEquals("player99", restartedInstance.latestValidPlayerId())
        assertEquals(now, restartedInstance.lastRemoteCheckAtMs())

        // 5h 59m 59s -> still fresh (no network needed).
        val almostExpired = now + YoutubeiDiskCache.PLAYER_CHECK_TTL_MS - 1_000L
        assertFalse(restartedInstance.shouldPerformSilentCheck(almostExpired))

        // Exactly 6h 00m 00s -> expired (check needed).
        val expired = now + YoutubeiDiskCache.PLAYER_CHECK_TTL_MS
        assertTrue(restartedInstance.shouldPerformSilentCheck(expired))

        // Backward clock jump -> safe to re-check.
        assertTrue(restartedInstance.shouldPerformSilentCheck(now - 5_000L))
    }

    @Test
    fun markInvalidRemovesPlayerFromManifestAndDisk() = runTest {
        val dir = tempFolder.newFolder("cache-invalid")
        val cache = YoutubeiDiskCache(dir, clock = { 20_000_000L })

        cache.writeBytes("oldPlayer", "old-data".toByteArray())
        cache.registerValidPlayer("oldPlayer", checkedAtMs = 20_000_000L)
        assertEquals("oldPlayer", cache.latestValidPlayerId())

        cache.markInvalid("oldPlayer")
        assertNull(cache.latestValidPlayerId())
        assertFalse(cache.hasValidPlayer("oldPlayer"))
        assertNull(cache.readBytes("oldPlayer"))
    }
}
