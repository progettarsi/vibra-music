/*
 * Vibra (2026) — unit tests for playback engine hardening:
 * local-first DataSource routing, stream URL expiry guard, 65%/-20s preload trigger,
 * 403/410/network error classification and bounded exponential backoff,
 * onPlaybackResumption snapshot serialization round-trip, and ducking-safe audio micro-fade.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.playback

import android.net.testUri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.models.PersistPlayerState
import moe.rukamori.archivetune.models.PersistQueue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlaybackHardeningTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun localFirstRouterPrioritizesLocalUriThenDownloadThenPlayerCache() {
        // 1. Device-local file/content URI always wins, even if caches report nothing.
        assertEquals(
            LocalFirstSourceRoute.LOCAL_URI,
            LocalFirstDataSourceRouter.select(
                uriScheme = "content",
                mediaId = "local_1",
                isDownloadComplete = { false },
                isPlayerCacheComplete = { false },
                isCacheBypassed = { true },
            ),
        )
        assertEquals(
            LocalFirstSourceRoute.LOCAL_URI,
            LocalFirstDataSourceRouter.select(
                uriScheme = "file",
                mediaId = "local_2",
                isDownloadComplete = { true },
                isPlayerCacheComplete = { true },
                isCacheBypassed = { false },
            ),
        )

        // 2. Complete user download wins over playerCache and even overrides cacheBypassMediaIds.
        assertEquals(
            LocalFirstSourceRoute.COMPLETE_DOWNLOAD,
            LocalFirstDataSourceRouter.select(
                uriScheme = null,
                mediaId = "track_dl",
                isDownloadComplete = { it == "track_dl" },
                isPlayerCacheComplete = { true },
                isCacheBypassed = { true },
            ),
        )

        // 3. Complete playerCache avoids network resolution when not bypassed.
        assertEquals(
            LocalFirstSourceRoute.COMPLETE_PLAYER_CACHE,
            LocalFirstDataSourceRouter.select(
                uriScheme = null,
                mediaId = "track_cached",
                isDownloadComplete = { false },
                isPlayerCacheComplete = { it == "track_cached" },
                isCacheBypassed = { false },
            ),
        )

        // 4. Bypassed playerCache routes directly to upstream resolving source.
        assertEquals(
            LocalFirstSourceRoute.DIRECT_STREAMING,
            LocalFirstDataSourceRouter.select(
                uriScheme = null,
                mediaId = "track_bypassed",
                isDownloadComplete = { false },
                isPlayerCacheComplete = { true },
                isCacheBypassed = { it == "track_bypassed" },
            ),
        )

        // 5. Uncached remote track uses progressive PlayerCache + ResolvingDataSource.
        assertEquals(
            LocalFirstSourceRoute.CACHED_STREAMING,
            LocalFirstDataSourceRouter.select(
                uriScheme = null,
                mediaId = "track_remote",
                isDownloadComplete = { false },
                isPlayerCacheComplete = { false },
                isCacheBypassed = { false },
            ),
        )
    }

    @Test
    fun streamUrlExpiryGuardEnforcesSafetyMarginOnMetadataAndQueryParam() {
        val nowMs = 1_700_000_000_000L
        val safetyMs = StreamUrlExpiryGuard.DEFAULT_SAFETY_MARGIN_MS
        assertTrue(safetyMs in 60_000L..120_000L)

        // Fresh URL: expires 5 minutes from now.
        val freshExpireSec = (nowMs + 300_000L) / 1_000L
        val freshUrl = "https://rr1---sn.googlevideo.com/videoplayback?itag=251&expire=$freshExpireSec&ip=1.2.3.4"
        assertEquals(freshExpireSec * 1_000L, StreamUrlExpiryGuard.extractExpireEpochMs(freshUrl))
        assertTrue(StreamUrlExpiryGuard.isFresh(freshUrl, nowMs + 300_000L, nowMs))
        assertFalse(StreamUrlExpiryGuard.isUrlExpiredOrNearExpiry(freshUrl, nowMs))

        // Near-expiry URL: expires in 45s (< 90s safety margin) -> must be treated as stale even if expiresAtMs is generous.
        val nearExpireSec = (nowMs + 45_000L) / 1_000L
        val nearExpiredUrl = "https://rr1---sn.googlevideo.com/videoplayback?expire=$nearExpireSec&itag=251"
        assertFalse(StreamUrlExpiryGuard.isFresh(nearExpiredUrl, nowMs + 600_000L, nowMs))
        assertTrue(StreamUrlExpiryGuard.isUrlExpiredOrNearExpiry(nearExpiredUrl, nowMs))

        // Expired metadata timestamp -> stale even if URL has no expire param.
        val noParamUrl = "https://example.invalid/audio.opus"
        assertNull(StreamUrlExpiryGuard.extractExpireEpochMs(noParamUrl))
        assertFalse(StreamUrlExpiryGuard.isFresh(noParamUrl, nowMs + safetyMs, nowMs))
        assertTrue(StreamUrlExpiryGuard.isFresh(noParamUrl, nowMs + safetyMs + 1_000L, nowMs))
    }

    @Test
    fun nextTrackPreloadTriggerUses65PercentOrLast20Seconds() {
        // 3-minute track (180s): 65% = 117s, duration - 20s = 160s -> triggers at 117s.
        assertEquals(117_000L, NextTrackPreloadTrigger.triggerPositionMs(180_000L))
        assertEquals(107_000L, NextTrackPreloadTrigger.delayUntilTriggerMs(10_000L, 180_000L, playbackSpeed = 1f))
        assertEquals(53_500L, NextTrackPreloadTrigger.delayUntilTriggerMs(10_000L, 180_000L, playbackSpeed = 2f))
        assertEquals(0L, NextTrackPreloadTrigger.delayUntilTriggerMs(120_000L, 180_000L, playbackSpeed = 1f))

        // Short 30s track: 65% = 19.5s, duration - 20s = 10s -> triggers at 10s (20s remaining).
        assertEquals(10_000L, NextTrackPreloadTrigger.triggerPositionMs(30_000L))
        assertEquals(0L, NextTrackPreloadTrigger.delayUntilTriggerMs(10_000L, 30_000L))

        // Unknown duration returns null.
        assertNull(NextTrackPreloadTrigger.delayUntilTriggerMs(0L, C.TIME_UNSET))
        assertNull(NextTrackPreloadTrigger.delayUntilTriggerMs(0L, 0L))
    }

    @Test
    fun errorClassifierDistinguishes403And410FromTransientNetworkDrops() {
        val spec = DataSpec.Builder().setUri(testUri()).build()

        val err403 =
            IOException(
                "403",
                HttpDataSource.InvalidResponseCodeException(403, "Forbidden", null, emptyMap(), spec, ByteArray(0)),
            )
        val c403 = PlaybackErrorClassifier.classify(err403)
        assertTrue(c403.isExpiredOrRejectedStream)
        assertEquals(403, c403.rejectedHttpStatus)
        assertFalse(c403.isTransientTransport)
        assertTrue(c403.isRecoverableStreamOrNetworkError)

        val err410 =
            IOException(
                "410",
                HttpDataSource.InvalidResponseCodeException(410, "Gone", null, emptyMap(), spec, ByteArray(0)),
            )
        val c410 = PlaybackErrorClassifier.classify(err410)
        assertTrue(c410.isExpiredOrRejectedStream)
        assertEquals(410, c410.rejectedHttpStatus)

        val errOpen =
            IOException(
                "open failed",
                HttpDataSource.HttpDataSourceException(
                    UnknownHostException("dns"),
                    spec,
                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                    HttpDataSource.HttpDataSourceException.TYPE_OPEN,
                ),
            )
        val cOpen = PlaybackErrorClassifier.classify(errOpen)
        assertFalse(cOpen.isExpiredOrRejectedStream)
        assertTrue(cOpen.isTransientTransport)
        assertTrue(cOpen.isRecoverableStreamOrNetworkError)

        val errReadTimeout =
            IOException(
                "read timeout",
                HttpDataSource.HttpDataSourceException(
                    SocketTimeoutException("timeout"),
                    spec,
                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
                    HttpDataSource.HttpDataSourceException.TYPE_READ,
                ),
            )
        val cRead = PlaybackErrorClassifier.classify(errReadTimeout)
        assertFalse(cRead.isExpiredOrRejectedStream)
        assertTrue(cRead.isTransientTransport)

        val nonNetworkError = IOException("corrupt header")
        val cOther = PlaybackErrorClassifier.classify(nonNetworkError)
        assertFalse(cOther.isRecoverableStreamOrNetworkError)
    }

    @Test
    fun recoveryBackoffEnforcesMaxRetriesAndResetsOnSuccessOrTrackChange() {
        val backoff = PlaybackRecoveryBackoff()

        // 4 bounded exponential backoff attempts aligned with signed-in recovery transitions:
        // 300ms, 1000ms, 2500ms, 4000ms, then stop (null).
        assertEquals(300L, backoff.nextBackoffDelayMs("track-a"))
        assertEquals(1_000L, backoff.nextBackoffDelayMs("track-a"))
        assertEquals(2_500L, backoff.nextBackoffDelayMs("track-a"))
        assertEquals(4_000L, backoff.nextBackoffDelayMs("track-a"))
        assertNull(backoff.nextBackoffDelayMs("track-a"))
        assertEquals(4, backoff.attemptsUsed("track-a"))

        // Successful playback resets the retry budget for future mid-track drops.
        backoff.onPlaybackRecovered("track-a")
        assertEquals(0, backoff.attemptsUsed("track-a"))
        assertEquals(300L, backoff.nextBackoffDelayMs("track-a"))

        // Manual track switch resets the counter for the new track.
        backoff.onTrackChanged("track-b")
        assertEquals(0, backoff.attemptsUsed("track-b"))
        assertEquals(300L, backoff.nextBackoffDelayMs("track-b"))
        assertEquals(1_000L, backoff.nextBackoffDelayMs("track-b"))
    }

    @Test
    fun playbackResumptionSnapshotRoundTripsQueuePositionRepeatAndShuffle() {
        val disk = QueuePersistenceDisk(temp.root)
        val items =
            listOf(
                MediaMetadata("id-0", "Zero", emptyList(), 180),
                MediaMetadata("id-1", "One", emptyList(), 200),
                MediaMetadata("id-2", "Two", emptyList(), 220),
            )
        val queue = LogicalQueue().apply { reset(items, index = 1) }
        val currentUid = queue.currentUid
        assertNotNull(currentUid)

        val content =
            QueueContentV2(
                content = queue.content,
                continuation = PersistQueue("My Queue", emptyList(), 1, 42_500L),
            )
        val playerState =
            PersistPlayerState(
                playWhenReady = false,
                repeatMode = Player.REPEAT_MODE_ALL,
                shuffleModeEnabled = true,
                volume = 0.85f,
                currentPosition = 42_500L,
                currentMediaItemIndex = 1,
                playbackState = Player.STATE_READY,
            )
        disk.write(content, currentUid, playerState)

        val restored = disk.read()
        assertNotNull(restored)
        val snapshot = PlaybackResumptionSnapshotMapper.fromRestored(restored!!)
        assertNotNull(snapshot)
        assertEquals(listOf("id-0", "id-1", "id-2"), snapshot!!.items.map { it.id })
        assertEquals(1, snapshot.startIndex)
        assertEquals(42_500L, snapshot.startPositionMs)
        assertEquals(Player.REPEAT_MODE_ALL, snapshot.repeatMode)
        assertTrue(snapshot.shuffleModeEnabled)
    }

    @Test
    fun resumptionSnapshotFilterDropsBlockedExplicitAndVideoItemsAndAdjustsIndex() {
        val items =
            listOf(
                MediaMetadata(
                    id = "s0",
                    title = "Blocked",
                    artists = listOf(MediaMetadata.Artist(id = "UC_bad", name = "Bad")),
                    duration = 180,
                ),
                MediaMetadata(
                    id = "s1",
                    title = "Clean Current",
                    artists = listOf(MediaMetadata.Artist(id = "UC_ok", name = "Good")),
                    duration = 200,
                ),
                MediaMetadata(
                    id = "s2",
                    title = "Explicit",
                    artists = listOf(MediaMetadata.Artist(id = "UC_ok", name = "Good")),
                    duration = 210,
                    explicit = true,
                ),
                MediaMetadata(
                    id = "s3",
                    title = "Video",
                    artists = listOf(MediaMetadata.Artist(id = "UC_ok", name = "Good")),
                    duration = 220,
                    isMusicVideo = true,
                ),
            )
        val snapshot =
            ResumptionQueueSnapshot(
                items = items,
                startIndex = 1,
                startPositionMs = 35_000L,
                repeatMode = Player.REPEAT_MODE_ALL,
                shuffleModeEnabled = false,
            )

        val keptCurrent =
            PlaybackResumptionSnapshotMapper.filter(
                snapshot = snapshot,
                hideExplicit = true,
                hideVideo = true,
                blockedArtistIds = setOf("UC_bad"),
            )
        assertNotNull(keptCurrent)
        assertEquals(listOf("s1"), keptCurrent!!.items.map { it.id })
        assertEquals(0, keptCurrent.startIndex)
        assertEquals(35_000L, keptCurrent.startPositionMs)

        val filteredCurrent =
            PlaybackResumptionSnapshotMapper.filter(
                snapshot = snapshot.copy(startIndex = 0),
                hideExplicit = true,
                hideVideo = true,
                blockedArtistIds = setOf("UC_bad"),
            )
        assertNotNull(filteredCurrent)
        assertEquals(listOf("s1"), filteredCurrent!!.items.map { it.id })
        assertEquals(0, filteredCurrent.startIndex)
        assertEquals(0L, filteredCurrent.startPositionMs)

        val allFiltered =
            PlaybackResumptionSnapshotMapper.filter(
                snapshot = snapshot,
                hideExplicit = true,
                hideVideo = true,
                blockedArtistIds = setOf("UC_bad", "UC_ok"),
            )
        assertNull(allFiltered)
    }

    @Test
    fun microFadeControllerRespectsAudioDuckingAndRestoresVolumeDeterministically() =
        runBlocking {
            val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            try {
                var fakeClock = 0L
                val appliedVolumes = mutableListOf<Float>()
                var duckFactor = 1f
                var paused = false
                var started = false

                val controller =
                    AudioMicroFadeController(
                        scope = testScope,
                        fadeInDurationMs = 160L,
                        fadeOutDurationMs = 150L,
                        frameIntervalMs = 50L,
                        clockMs = { fakeClock },
                        delayFn = { step -> fakeClock += step },
                    )

                // Fade-in starts at 0, triggers play, and converges to live ducked target (0.2f) when ducking happens mid-fade.
                controller.fadeInPlay(
                    resolveTargetVolume = { duckFactor },
                    applyVolume = { v ->
                        appliedVolumes += v
                        if (appliedVolumes.size == 2) duckFactor = 0.2f
                    },
                    startPlayback = { started = true },
                )
                assertTrue(started)
                assertEquals(0f, appliedVolumes.first(), 1e-4f)
                assertEquals(0.2f, appliedVolumes.last(), 1e-4f)

                // Fade-out ramps down to 0, invokes pause, then deterministically restores live target volume (1f).
                duckFactor = 1f
                appliedVolumes.clear()
                fakeClock = 0L
                controller.fadeOutAndPause(
                    resolveTargetVolume = { duckFactor },
                    applyVolume = { appliedVolumes += it },
                    onFadeOutComplete = { paused = true },
                )
                assertTrue(paused)
                assertTrue(appliedVolumes.any { it <= 0.01f })
                assertEquals(1f, appliedVolumes.last(), 1e-4f)

                // Skip fade performs fade-out, skip action, fade-in, and ends at target volume.
                var skipped = false
                appliedVolumes.clear()
                fakeClock = 0L
                controller.fadeSkip(
                    wasPlaying = true,
                    resolveTargetVolume = { 1f },
                    applyVolume = { appliedVolumes += it },
                    performSkip = { skipped = true },
                )
                assertTrue(skipped)
                assertEquals(1f, appliedVolumes.last(), 1e-4f)
            } finally {
                testScope.cancel()
            }
        }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun rapidSixSkipBurstExecutesEverySkipWithoutMidBurstVolumePop() =
        kotlinx.coroutines.test.runTest {
            val executedSkips = mutableListOf<Int>()
            val volumeHistory = mutableListOf<Pair<Int, Float>>()
            var latestVolume = 1f

            val controller =
                AudioMicroFadeController(
                    scope = this,
                    fadeInDurationMs = 160L,
                    fadeOutDurationMs = 150L,
                    frameIntervalMs = 16L,
                    clockMs = { testScheduler.currentTime },
                    delayFn = { step -> kotlinx.coroutines.delay(step) },
                )

            // Trigger 6 rapid skips separated by 32 ms, cancelling mid fade-out and early fade-in.
            for (skipIndex in 1..6) {
                controller.fadeSkip(
                    wasPlaying = true,
                    resolveTargetVolume = { 1f },
                    applyVolume = { v ->
                        latestVolume = v
                        volumeHistory += skipIndex to v
                    },
                    performSkip = { executedSkips += skipIndex },
                )
                if (skipIndex < 6) {
                    testScheduler.advanceTimeBy(32L)
                    testScheduler.runCurrent()
                }
            }

            // Finish the final fade-in completely.
            testScheduler.advanceUntilIdle()

            assertEquals(listOf(1, 2, 3, 4, 5, 6), executedSkips)
            // During skips 2..5 (cancelled mid-fade), volume must stay near 0 and never pop back to 1f.
            val midBurstVolumes = volumeHistory.filter { it.first in 2..5 }.map { it.second }
            assertTrue(
                "Expected no mid-burst volume pop during rapid skips 2..5, got $midBurstVolumes",
                midBurstVolumes.isNotEmpty() && midBurstVolumes.none { it > 0.05f },
            )
            assertEquals(1f, latestVolume, 1e-4f)
        }
}
