/*
 * Vibra (2026) — deterministic unit tests for time-bounded external plugin resolution,
 * seamless hot-swap guardrails, Wi-Fi-only downloaded track upgrade & rollback,
 * structured cancellation on rapid skip, and per-module circuit breaker.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.playback

import app.vibra.modules.core.ExternalAudioStream
import app.vibra.modules.core.ExternalStreamFormat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.db.entities.FormatEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalStreamUpgradeEngineTest {

    private fun losslessStream(
        sourceId: String = "tidal-mod",
        durationMs: Long? = 210_000L,
        bitDepth: Int = 24,
        sampleRateHz: Int = 96_000,
    ) = ExternalAudioStream(
        url = "https://cdn.example.invalid/lossless.flac",
        format = ExternalStreamFormat.PROGRESSIVE,
        sourceId = sourceId,
        sourceLabel = "Lossless Plugin",
        qualityLabel = "Hi-Res FLAC 24-bit/96kHz",
        codec = "FLAC",
        sampleRateHz = sampleRateHz,
        bitDepth = bitDepth,
        bitrateKbps = 2400,
        matchedDurationMs = durationMs,
    )

    private fun youtubeOpusFormat(bitrateBps: Int = 138_000) = FormatEntity(
        id = "track-1",
        itag = 251,
        mimeType = "audio/webm",
        codecs = "opus",
        bitrate = bitrateBps,
        sampleRate = 48_000,
        contentLength = 3_500_000L,
        loudnessDb = -6.2,
        playbackUrl = null,
    )

    @Test
    fun scenario1_pluginResolvesWithinSoftDeadlineStartsDirectlyWithoutFallback() = runBlocking {
        // Verify production defaults match the 3.0–3.5s soft deadline and 12–15s hard cap.
        assertTrue(HedgedExternalResolver.DEFAULT_SOFT_TIMEOUT_MS in 3_000L..3_500L)
        assertTrue(HedgedExternalResolver.DEFAULT_HARD_TIMEOUT_MS in 12_000L..15_000L)

        val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val expected = losslessStream()
            val outcome = HedgedExternalResolver.resolveHedged(
                backgroundScope = bgScope,
                softTimeoutMs = 350L,
                hardTimeoutMs = 1_400L,
            ) {
                delay(20L)
                expected
            }
            assertTrue("Expected ImmediateExternal, got $outcome", outcome is HedgedExternalOutcome.ImmediateExternal)
            assertEquals(expected, (outcome as HedgedExternalOutcome.ImmediateExternal).value)
        } finally {
            bgScope.cancel()
        }
    }

    @Test
    fun scenario2_slowPluginTriggersFallbackAtSoftDeadlineThenHotSwapsWhenGuardrailsPass() = runBlocking {
        val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val pluginGate = CompletableDeferred<ExternalAudioStream>()
            val outcome = HedgedExternalResolver.resolveHedged(
                backgroundScope = bgScope,
                softTimeoutMs = 50L,
                hardTimeoutMs = 1_400L,
            ) {
                pluginGate.await()
            }

            // Soft deadline elapsed -> fast fallback starts immediately, while background upgrade stays active.
            assertTrue(
                "Expected FallbackWithBackgroundUpgrade, got $outcome",
                outcome is HedgedExternalOutcome.FallbackWithBackgroundUpgrade,
            )
            val upgradeDeferred = (outcome as HedgedExternalOutcome.FallbackWithBackgroundUpgrade).backgroundUpgrade
            assertFalse(upgradeDeferred.isCompleted)

            // Plugin finishes later (analogous to t=6s within the 14s hard cap).
            val lateStream = losslessStream(durationMs = 211_000L)
            pluginGate.complete(lateStream)
            val resolved = upgradeDeferred.await()
            assertEquals(lateStream, resolved)

            // All 5 guardrails satisfied -> ExecuteSwap approved.
            val decision = HotSwapGuardrails.evaluate(
                HotSwapCandidateCheck(
                    requestedMediaId = "track-1",
                    activeMediaId = "track-1",
                    isJobActive = true,
                    playWhenReady = true,
                    currentPositionMs = 15_000L,
                    currentDurationMs = 210_000L,
                    addonDurationMs = lateStream.matchedDurationMs,
                    currentQuality = AudioQualityProfile.fromFormatEntity(youtubeOpusFormat()),
                    addonQuality = AudioQualityProfile.fromExternalStream(lateStream),
                    alreadyAttemptedOrFailedForInstance = false,
                ),
            )
            assertEquals(HotSwapDecision.ExecuteSwap, decision)
        } finally {
            bgScope.cancel()
        }
    }

    @Test
    fun scenario3_manualSkipBeforePluginRepliesCancelsJobAndBlocksGhostSwap() = runBlocking {
        val trackScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val tracker = ExternalUpgradeSessionTracker()
        val firstInstance = tracker.beginTrackInstance("track-1")
        val pluginGate = CompletableDeferred<ExternalAudioStream>()

        val outcome = HedgedExternalResolver.resolveHedged(
            backgroundScope = trackScope,
            softTimeoutMs = 40L,
            hardTimeoutMs = 1_400L,
        ) {
            pluginGate.await()
        }
        val upgradeDeferred = (outcome as HedgedExternalOutcome.FallbackWithBackgroundUpgrade).backgroundUpgrade

        // User skips to track-2 before plugin answers -> track scope is cancelled immediately.
        val secondInstance = tracker.beginTrackInstance("track-2")
        trackScope.cancel()

        assertTrue(upgradeDeferred.isCancelled)
        assertTrue(secondInstance > firstInstance)

        // Even if a stale callback attempted evaluation for track-1 while track-2 is playing, guardrails reject it.
        val decision = HotSwapGuardrails.evaluate(
            HotSwapCandidateCheck(
                requestedMediaId = "track-1",
                activeMediaId = "track-2",
                isJobActive = !upgradeDeferred.isCancelled,
                playWhenReady = true,
                currentPositionMs = 5_000L,
                currentDurationMs = 200_000L,
                addonDurationMs = 200_000L,
                currentQuality = AudioQualityProfile.fromFormatEntity(youtubeOpusFormat()),
                addonQuality = AudioQualityProfile.fromExternalStream(losslessStream(durationMs = 200_000L)),
                alreadyAttemptedOrFailedForInstance = false,
            ),
        )
        assertTrue(decision is HotSwapDecision.Reject)
        // Mark attempt on stale instanceId is also rejected.
        assertFalse(
            tracker.markUpgradeStarted(
                instanceId = firstInstance,
                mediaId = "track-1",
                sourceId = "tidal-mod",
                anchor = PlaybackRollbackAnchor.YOUTUBEMUSIC,
            ),
        )
    }

    @Test
    fun scenario4_durationMismatchOrLessThan20sRemainingOrNonSuperiorQualityBlocksHotSwap() {
        val currentLossy = AudioQualityProfile.fromFormatEntity(youtubeOpusFormat())
        val hiResAddon = AudioQualityProfile.fromExternalStream(losslessStream())

        // 4a. Duration delta > 2500ms (e.g. album vs radio edit / music video) -> Reject.
        val durationRejected = HotSwapGuardrails.evaluate(
            HotSwapCandidateCheck(
                requestedMediaId = "track-1",
                activeMediaId = "track-1",
                isJobActive = true,
                playWhenReady = true,
                currentPositionMs = 20_000L,
                currentDurationMs = 210_000L,
                addonDurationMs = 214_000L, // +4000ms > 2500ms
                currentQuality = currentLossy,
                addonQuality = hiResAddon,
                alreadyAttemptedOrFailedForInstance = false,
            ),
        )
        assertTrue("Expected Reject on duration mismatch, got $durationRejected", durationRejected is HotSwapDecision.Reject)

        // Boundary check: exactly 2500ms delta is still allowed.
        val durationBoundary = HotSwapGuardrails.evaluate(
            HotSwapCandidateCheck(
                requestedMediaId = "track-1",
                activeMediaId = "track-1",
                isJobActive = true,
                playWhenReady = true,
                currentPositionMs = 20_000L,
                currentDurationMs = 210_000L,
                addonDurationMs = 212_500L,
                currentQuality = currentLossy,
                addonQuality = hiResAddon,
                alreadyAttemptedOrFailedForInstance = false,
            ),
        )
        assertEquals(HotSwapDecision.ExecuteSwap, durationBoundary)

        // 4b. Less than 20s remaining -> CacheOnly (never disrupt the final seconds).
        val nearEnd = HotSwapGuardrails.evaluate(
            HotSwapCandidateCheck(
                requestedMediaId = "track-1",
                activeMediaId = "track-1",
                isJobActive = true,
                playWhenReady = true,
                currentPositionMs = 195_000L, // 15s left < 20s
                currentDurationMs = 210_000L,
                addonDurationMs = 210_000L,
                currentQuality = currentLossy,
                addonQuality = hiResAddon,
                alreadyAttemptedOrFailedForInstance = false,
            ),
        )
        assertTrue("Expected CacheOnly near track end, got $nearEnd", nearEnd is HotSwapDecision.CacheOnly)

        // 4c. Same-tier / unknown quality -> Reject (no blind swaps or downgrades).
        val unknownStream = ExternalAudioStream(
            url = "https://cdn.example.invalid/unknown",
            format = ExternalStreamFormat.PROGRESSIVE,
            sourceId = "mystery",
            sourceLabel = "Mystery",
            qualityLabel = "",
        )
        val sameQuality = HotSwapGuardrails.evaluate(
            HotSwapCandidateCheck(
                requestedMediaId = "track-1",
                activeMediaId = "track-1",
                isJobActive = true,
                playWhenReady = true,
                currentPositionMs = 20_000L,
                currentDurationMs = 210_000L,
                addonDurationMs = 210_000L,
                currentQuality = currentLossy,
                addonQuality = AudioQualityProfile.fromExternalStream(unknownStream),
                alreadyAttemptedOrFailedForInstance = false,
            ),
        )
        assertTrue(sameQuality is HotSwapDecision.Reject)
        assertFalse(AudioQualityComparator.isStrictlyBetter(currentLossy, hiResAddon))
    }

    @Test
    fun scenario5_downloadedTrackStartsLocalImmediatelyUpgradesOnlyOnUnmeteredWifiAndRollsBackCleanly() {
        // 5a. Local-first routing ALWAYS selects COMPLETE_DOWNLOAD immediately (0ms network wait).
        assertEquals(
            LocalFirstSourceRoute.COMPLETE_DOWNLOAD,
            LocalFirstDataSourceRouter.select(
                uriScheme = null,
                mediaId = "dl-track",
                isDownloadComplete = { it == "dl-track" },
                isPlayerCacheComplete = { false },
                isCacheBypassed = { false },
            ),
        )

        // 5b. Background upgrade policy: allowed ONLY on validated unmetered Wi-Fi when enabled & active plugins exist.
        assertTrue(
            DownloadedUpgradePolicy.shouldAttemptBackgroundUpgrade(
                isDownloadedLocal = true,
                isNetworkConnected = true,
                isNetworkUnmetered = true,
                upgradeOnWifiEnabled = true,
                hasActiveExternalSources = true,
                alreadyBlockedForInstance = false,
            ),
        )
        // Blocked on metered 4G/5G cellular.
        assertFalse(
            DownloadedUpgradePolicy.shouldAttemptBackgroundUpgrade(
                isDownloadedLocal = true,
                isNetworkConnected = true,
                isNetworkUnmetered = false,
                upgradeOnWifiEnabled = true,
                hasActiveExternalSources = true,
                alreadyBlockedForInstance = false,
            ),
        )
        // Blocked when offline.
        assertFalse(
            DownloadedUpgradePolicy.shouldAttemptBackgroundUpgrade(
                isDownloadedLocal = true,
                isNetworkConnected = false,
                isNetworkUnmetered = false,
                upgradeOnWifiEnabled = true,
                hasActiveExternalSources = true,
                alreadyBlockedForInstance = false,
            ),
        )
        // Blocked when preference is disabled.
        assertFalse(
            DownloadedUpgradePolicy.shouldAttemptBackgroundUpgrade(
                isDownloadedLocal = true,
                isNetworkConnected = true,
                isNetworkUnmetered = true,
                upgradeOnWifiEnabled = false,
                hasActiveExternalSources = true,
                alreadyBlockedForInstance = false,
            ),
        )

        // 5c. Upgrade session + resilient rollback to LOCAL_DOWNLOAD prevents ping-pong loops.
        val tracker = ExternalUpgradeSessionTracker()
        val instanceId = tracker.beginTrackInstance("dl-track")
        assertTrue(
            tracker.markUpgradeStarted(
                instanceId = instanceId,
                mediaId = "dl-track",
                sourceId = "tidal-mod",
                anchor = PlaybackRollbackAnchor.LOCAL_DOWNLOAD,
            ),
        )
        // Upgraded stream fails -> consumeForRollback returns LOCAL_DOWNLOAD anchor and latches block.
        val rollback = tracker.consumeForRollback("dl-track")
        assertNotNull(rollback)
        assertEquals(PlaybackRollbackAnchor.LOCAL_DOWNLOAD, rollback!!.anchor)
        assertEquals("tidal-mod", rollback.sourceId)
        assertTrue(tracker.isBlockedForCurrentInstance("dl-track"))
        assertNull(tracker.activeUpgradeFor("dl-track"))

        // Second upgrade attempt for the same playback instance is blocked (anti-loop).
        assertFalse(
            tracker.markUpgradeStarted(
                instanceId = instanceId,
                mediaId = "dl-track",
                sourceId = "tidal-mod",
                anchor = PlaybackRollbackAnchor.LOCAL_DOWNLOAD,
            ),
        )
        val recheckDecision = HotSwapGuardrails.evaluate(
            HotSwapCandidateCheck(
                requestedMediaId = "dl-track",
                activeMediaId = "dl-track",
                isJobActive = true,
                playWhenReady = true,
                currentPositionMs = 30_000L,
                currentDurationMs = 210_000L,
                addonDurationMs = 210_000L,
                currentQuality = AudioQualityProfile.fromFormatEntity(youtubeOpusFormat()),
                addonQuality = AudioQualityProfile.fromExternalStream(losslessStream()),
                alreadyAttemptedOrFailedForInstance = tracker.isBlockedForCurrentInstance("dl-track"),
            ),
        )
        assertTrue(recheckDecision is HotSwapDecision.Reject)
    }

    @Test
    fun scenario6_circuitBreakerOpensAfter3ConsecutiveFailuresAndRecoversAfterCooldown() {
        var virtualNowMs = 1_000_000L
        val breaker = ExternalPluginCircuitBreaker(
            failureThreshold = 3,
            cooldownMs = 90_000L,
            clockMs = { virtualNowMs },
        )

        assertFalse(breaker.isOpen("slow-plugin"))
        assertFalse(breaker.recordFailure("slow-plugin")) // 1/3
        assertFalse(breaker.isOpen("slow-plugin"))
        assertFalse(breaker.recordFailure("slow-plugin")) // 2/3
        assertFalse(breaker.isOpen("slow-plugin"))
        assertTrue(breaker.recordFailure("slow-plugin"))  // 3/3 -> trips breaker!
        assertTrue(breaker.isOpen("slow-plugin"))
        assertEquals(90_000L, breaker.remainingCooldownMs("slow-plugin"))

        // Still open 89s later -> skips plugin immediately without waiting 3.5s.
        virtualNowMs += 89_000L
        assertTrue(breaker.isOpen("slow-plugin"))

        // Cooldown expires at +90s -> half-open probe is permitted.
        virtualNowMs += 1_000L
        assertFalse(breaker.isOpen("slow-plugin"))

        // If probe fails again -> immediately re-opens for another cooldown window.
        assertTrue(breaker.recordFailure("slow-plugin"))
        assertTrue(breaker.isOpen("slow-plugin"))

        // After second cooldown expires and probe succeeds -> fully reset.
        virtualNowMs += 90_000L
        assertFalse(breaker.isOpen("slow-plugin"))
        breaker.recordSuccess("slow-plugin")
        assertEquals(0, breaker.consecutiveFailures("slow-plugin"))
        assertFalse(breaker.isOpen("slow-plugin"))
    }

    @Test
    fun scenario7_zeroStopPreBufferedHotSwap_swapsDeckInPlaceOnlyWhenIdleSingle() {
        val sm = app.vibra.dj.playback.DualDeckStateMachine()
        sm.setActiveItem(42L)
        assertEquals(0, sm.activeDeckIndex)
        assertEquals(1, sm.secondaryDeckIndex)
        assertEquals(app.vibra.dj.playback.DualDeckPhase.IDLE_SINGLE, sm.phase)

        // In IDLE_SINGLE, in-place deck swap promotes standby to active without altering phase or activeUid.
        assertTrue(sm.swapActiveDeckInPlace())
        assertEquals(1, sm.activeDeckIndex)
        assertEquals(0, sm.secondaryDeckIndex)
        assertEquals(app.vibra.dj.playback.DualDeckPhase.IDLE_SINGLE, sm.phase)
        assertEquals(42L, sm.activeUid)

        // While a crossfade transition is armed, in-place quality hot-swap must be refused.
        assertTrue(sm.onArmStandby(targetCanonicalIndex = 1, targetUid = 99L, targetMediaId = "next"))
        assertFalse(sm.swapActiveDeckInPlace())
        assertEquals(1, sm.activeDeckIndex)
    }
}
