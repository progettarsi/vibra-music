/*
 * Vibra (2026) — deterministic JVM unit tests for pre-delivery >1 MiB stream probing,
 * 10-minute client exclusion with starvation safety valve and lastSuccessfulClientKey cleanup,
 * and race-free ~1.5s foreground anonymous hedge resolution.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.playback

import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import moe.rukamori.archivetune.constants.PlayerStreamClient
import moe.rukamori.archivetune.innertube.PlaybackAuthState
import moe.rukamori.archivetune.utils.StreamClientUtils
import moe.rukamori.archivetune.utils.YTPlayerUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StreamPreDeliveryProbeAndHedgeTest {
    // ── StreamProbePolicy ────────────────────────────────────────────

    @Test
    fun probeSelectsRangeStrictlyBeyondOneMiBForNormalStreams() =
        runTest {
            val probedRanges = mutableListOf<LongRange>()
            StreamProbePolicy.probe(contentLength = 4_500_000L) { range ->
                probedRanges += range
                StreamProbeResult(httpStatus = 206, hasReadableBytes = true)
            }
            assertEquals(listOf(1_048_576L..1_048_576L), probedRanges)
            assertEquals("bytes=1048576-1048576", StreamProbePolicy.rangeHeaderValue(probedRanges.single()))
        }

    @Test
    fun probeWithUnknownContentLengthProbesBeyondOneMiBFirstAndFallsBackOnceOn416() =
        runTest {
            val probedRanges = mutableListOf<LongRange>()
            StreamProbePolicy.probe(contentLength = 0L) { range ->
                probedRanges += range
                if (range.first >= StreamProbePolicy.ONE_MIB_BYTES) {
                    StreamProbeResult(httpStatus = 416, hasReadableBytes = false)
                } else {
                    StreamProbeResult(httpStatus = 206, hasReadableBytes = true)
                }
            }
            assertEquals(
                listOf(1_048_576L..1_048_576L, 0L..1_023L),
                probedRanges,
            )
        }

    @Test
    fun probeWithUnknownContentLengthRejects403BeyondOneMiBImmediatelyWithoutFallback() =
        runTest {
            val probedRanges = mutableListOf<LongRange>()
            val failure =
                runCatching {
                    StreamProbePolicy.probe(contentLength = 0L) { range ->
                        probedRanges += range
                        StreamProbeResult(httpStatus = 403, hasReadableBytes = false)
                    }
                }.exceptionOrNull() as? NativeStreamRejectedException

            assertNotNull(failure)
            assertEquals(403, failure?.httpStatus)
            assertEquals(listOf(1_048_576L..1_048_576L), probedRanges)
        }

    @Test
    fun probeValidatesShortStreamsWithinOneMiBAndRejects403AndEmptyBody() =
        runTest {
            val shortRanges = mutableListOf<LongRange>()
            StreamProbePolicy.probe(contentLength = 512L) { range ->
                shortRanges += range
                StreamProbeResult(httpStatus = 206, hasReadableBytes = true)
            }
            assertEquals(listOf(0L..511L), shortRanges)

            val emptyBodyFailure =
                runCatching {
                    StreamProbePolicy.probe(contentLength = 5_000_000L) {
                        StreamProbeResult(httpStatus = 206, hasReadableBytes = false)
                    }
                }.exceptionOrNull() as? NativeStreamRejectedException
            assertNotNull(emptyBodyFailure)
            assertEquals(206, emptyBodyFailure?.httpStatus)

            val ioFailure =
                runCatching {
                    StreamProbePolicy.probe(contentLength = 5_000_000L) {
                        throw IOException("connection reset")
                    }
                }.exceptionOrNull() as? NativeStreamRejectedException
            assertNotNull(ioFailure)
            assertNull(ioFailure?.httpStatus)
        }

    @Test
    fun extractExplicitClientKeyRequiresExplicitCParamAndAvoidsDefaultMisattribution() {
        val noClientParam = "https://rr1---sn.googlevideo.com/videoplayback?itag=251&expire=9999999999"
        assertNull(
            "URLs without c= must not be falsely attributed to default ANDROID_VR client",
            StreamProbePolicy.extractExplicitClientKey(noClientParam),
        )

        val vrUrl = "https://rr1---sn.googlevideo.com/videoplayback?c=ANDROID_VR&cver=1.65.10&itag=251"
        assertEquals("ANDROID_VR@1.65.10", StreamProbePolicy.extractExplicitClientKey(vrUrl))

        val webRemixUrl = "https://rr1---sn.googlevideo.com/videoplayback?c=WEB_REMIX&itag=251"
        assertTrue(
            StreamProbePolicy.extractExplicitClientKey(webRemixUrl).orEmpty().startsWith("WEB_REMIX@"),
        )
    }

    // ── StreamClientExclusionTracker ─────────────────────────────────

    @Test
    fun exclusionTrackerEnforcesTenMinuteTtlAndGlobal403WithStarvationSafetyValve() {
        val nowMs = AtomicLong(100_000L)
        val tracker =
            StreamClientExclusionTracker(
                backoffMs = StreamClientExclusionTracker.DEFAULT_BACKOFF_MS,
                nowMs = nowMs::get,
            )
        assertEquals(10 * 60 * 1000L, StreamClientExclusionTracker.DEFAULT_BACKOFF_MS)

        // 403 excludes client for both this video and subsequent videos under same authFingerprint.
        assertTrue(tracker.markFailed("vid-1", "ANDROID_VR@1.65.10", 403, "auth-a"))
        assertTrue(tracker.isBlocked("vid-1", "ANDROID_VR@1.65.10", "auth-a"))
        assertTrue(tracker.isBlocked("vid-2", "ANDROID_VR@1.65.10", "auth-a"))
        assertFalse("Exclusions must be isolated per authFingerprint", tracker.isBlocked("vid-1", "ANDROID_VR@1.65.10", "auth-b"))

        // 404/410 stay per-video only (not global).
        assertTrue(tracker.markFailed("vid-1", "VISIONOS@0.1", 404, "auth-a"))
        assertTrue(tracker.isBlocked("vid-1", "VISIONOS@0.1", "auth-a"))
        assertFalse(tracker.isBlocked("vid-2", "VISIONOS@0.1", "auth-a"))

        // Non-retryable 500 is ignored.
        assertFalse(tracker.markFailed("vid-1", "IOS@21.26.4", 500, "auth-a"))
        assertFalse(tracker.isBlocked("vid-1", "IOS@21.26.4", "auth-a"))

        // Filtering skips globally excluded ANDROID_VR on vid-2.
        val allClients = listOf("ANDROID_VR@1.65.10", "VISIONOS@0.1", "IOS@21.26.4")
        assertEquals(
            listOf("VISIONOS@0.1", "IOS@21.26.4"),
            tracker.filterEligible("vid-2", "auth-a", allClients, { it }),
        )

        // Safety valve: if every client gets globally 403-banned on vid-1, vid-3 is NOT starved.
        tracker.markFailed("vid-1", "VISIONOS@0.1", 403, "auth-a")
        tracker.markFailed("vid-1", "IOS@21.26.4", 403, "auth-a")
        assertEquals(
            emptyList<String>(),
            tracker.filterEligible("vid-1", "auth-a", allClients, { it }),
        )
        assertEquals(
            allClients,
            tracker.filterEligible("vid-3", "auth-a", allClients, { it }),
        )

        // Just before 10 min -> still blocked; at exact 10 min -> expired.
        nowMs.addAndGet(StreamClientExclusionTracker.DEFAULT_BACKOFF_MS - 1L)
        assertTrue(tracker.isBlocked("vid-1", "ANDROID_VR@1.65.10", "auth-a"))
        nowMs.addAndGet(1L)
        assertFalse(tracker.isBlocked("vid-1", "ANDROID_VR@1.65.10", "auth-a"))
        assertFalse(tracker.isBlocked("vid-2", "ANDROID_VR@1.65.10", "auth-a"))
    }

    @Test
    fun ytPlayerUtilsClearsLastSuccessfulClientKeyWhenThatClientFails() {
        YTPlayerUtils.clearPlaybackAuthCaches()
        try {
            val auth = PlaybackAuthState.EMPTY
            // Promote MWEB as last successful client.
            YTPlayerUtils.markStreamUrlSuccessful("https://rr1---sn.googlevideo.com/videoplayback?c=MWEB&itag=251")
            val promotedOrder = YTPlayerUtils.buildStreamClientOrder(PlayerStreamClient.ANDROID_VR, auth)
            assertEquals("MWEB", promotedOrder[1].clientName)

            // Reject MWEB with 403 -> lastSuccessfulClientKey must be cleared so MWEB is no longer promoted to slot #2.
            val mwebKey = StreamClientUtils.buildClientKey(promotedOrder[1])
            YTPlayerUtils.markStreamClientFailed("vid-fail", mwebKey, 403, auth.streamCacheFingerprint)
            val orderAfterFailure = YTPlayerUtils.buildStreamClientOrder(PlayerStreamClient.ANDROID_VR, auth)
            assertFalse(
                "Rejected client must not stay promoted at index 1",
                orderAfterFailure[1].clientName == "MWEB",
            )
            assertTrue(
                YTPlayerUtils.isStreamClientTemporarilyBlocked("vid-other", mwebKey, auth.streamCacheFingerprint),
            )
        } finally {
            YTPlayerUtils.clearPlaybackAuthCaches()
        }
    }

    // ── StreamResolutionHedge ────────────────────────────────────────

    @Test
    fun fastPrimaryCompletesBeforeHedgeDelayWithoutLaunchingHedge() =
        runTest {
            val hedgeInvocations = AtomicInteger(0)

            val winner =
                StreamResolutionHedge.raceWithHedge(
                    hedgeDelayMs = 1_500L,
                    primary = {
                        delay(400L)
                        "primary-stream"
                    },
                    hedge = {
                        hedgeInvocations.incrementAndGet()
                        "hedge-stream"
                    },
                )

            assertEquals("primary-stream", winner)
            assertEquals(0, hedgeInvocations.get())
            assertEquals(400L, testScheduler.currentTime)
        }

    @Test
    fun stalledPrimaryTriggersAnonymousHedgeAt1500msAndCancelsPrimaryImmediatelyOnHedgeWin() =
        runTest {
            val primaryCancelled = AtomicBoolean(false)
            val hedgeTriggeredAtMs = AtomicLong(-1L)
            val hedgeWon = AtomicBoolean(false)

            val winner =
                StreamResolutionHedge.raceWithHedge(
                    hedgeDelayMs = 1_500L,
                    primary = {
                        try {
                            CompletableDeferred<String>().await()
                        } catch (cancelled: CancellationException) {
                            primaryCancelled.set(true)
                            throw cancelled
                        }
                    },
                    hedge = {
                        delay(200L)
                        "hedge-stream"
                    },
                    onHedgeTriggered = { hedgeTriggeredAtMs.set(testScheduler.currentTime) },
                    onHedgeWon = { hedgeWon.set(true) },
                )

            assertEquals("hedge-stream", winner)
            assertEquals(1_500L, hedgeTriggeredAtMs.get())
            assertEquals(1_700L, testScheduler.currentTime)
            assertTrue("Hedge win callback must fire", hedgeWon.get())
            assertTrue("Stalled primary must be cancelled immediately when hedge wins", primaryCancelled.get())
        }

    @Test
    fun failedHedgeDoesNotAbortRunningPrimaryAndPrimaryStillWins() =
        runTest {
            val primaryCancelled = AtomicBoolean(false)

            val winner =
                StreamResolutionHedge.raceWithHedge(
                    hedgeDelayMs = 1_500L,
                    primary = {
                        try {
                            delay(2_200L)
                            "primary-stream"
                        } catch (cancelled: CancellationException) {
                            primaryCancelled.set(true)
                            throw cancelled
                        }
                    },
                    hedge = {
                        delay(100L)
                        throw NativeStreamRejectedException(403)
                    },
                )

            assertEquals("primary-stream", winner)
            assertFalse("Primary must never be cancelled when hedge fails", primaryCancelled.get())
            assertEquals(2_200L, testScheduler.currentTime)
        }

    @Test
    fun fastPrimaryFailureSkipsHedgeDelayImmediatelyForFallback() =
        runTest {
            val hedgeInvocations = AtomicInteger(0)

            val failure =
                runCatching {
                    StreamResolutionHedge.raceWithHedge(
                        hedgeDelayMs = 1_500L,
                        primary = {
                            delay(100L)
                            throw NativeStreamRejectedException(403)
                        },
                        hedge = {
                            hedgeInvocations.incrementAndGet()
                            "hedge-stream"
                        },
                    )
                }.exceptionOrNull()

            assertTrue(failure is NativeStreamRejectedException)
            assertEquals(0, hedgeInvocations.get())
            assertEquals(100L, testScheduler.currentTime)
        }

    @Test
    fun latePrimaryFailureAwaitsInFlightHedgeAndPropagatesSuppressedWhenBothFail() =
        runTest {
            // Case A: primary fails at 1600ms while hedge is in-flight -> hedge succeeds at 1800ms.
            val rescued =
                StreamResolutionHedge.raceWithHedge(
                    hedgeDelayMs = 1_500L,
                    primary = {
                        delay(1_600L)
                        throw IOException("primary failed late")
                    },
                    hedge = {
                        delay(300L)
                        "hedge-rescue"
                    },
                )
            assertEquals("hedge-rescue", rescued)

            // Case B: both primary (1600ms) and hedge (1800ms) fail -> primary error carries hedge as suppressed.
            val primaryError = IOException("primary failed")
            val hedgeError = NativeStreamRejectedException(403)
            val thrown =
                runCatching {
                    StreamResolutionHedge.raceWithHedge(
                        hedgeDelayMs = 1_500L,
                        primary = {
                            delay(1_600L)
                            throw primaryError
                        },
                        hedge = {
                            delay(300L)
                            throw hedgeError
                        },
                    )
                }.exceptionOrNull()

            assertTrue(thrown is IOException)
            assertEquals("primary failed", thrown?.message)
            val allSuppressed =
                buildList {
                    var current: Throwable? = thrown
                    while (current != null) {
                        addAll(current.suppressed)
                        current = current.cause
                    }
                }
            assertTrue(
                "Hedge failure must be attached as suppressed on primary failure (found $allSuppressed)",
                allSuppressed.any { it is NativeStreamRejectedException && it.httpStatus == 403 },
            )

            // Case C: hedge fails first (1600ms), then primary fails second (1900ms) -> primary error carries hedge as suppressed.
            val hedgeFirstThrown =
                runCatching {
                    StreamResolutionHedge.raceWithHedge(
                        hedgeDelayMs = 1_500L,
                        primary = {
                            delay(1_900L)
                            throw IOException("primary failed after hedge")
                        },
                        hedge = {
                            delay(100L)
                            throw NativeStreamRejectedException(410)
                        },
                    )
                }.exceptionOrNull()

            assertTrue(hedgeFirstThrown is IOException)
            assertEquals("primary failed after hedge", hedgeFirstThrown?.message)
            val hedgeFirstSuppressed =
                buildList {
                    var current: Throwable? = hedgeFirstThrown
                    while (current != null) {
                        addAll(current.suppressed)
                        current = current.cause
                    }
                }
            assertTrue(
                "Early hedge failure must be attached as suppressed on subsequent primary failure",
                hedgeFirstSuppressed.any { it is NativeStreamRejectedException && it.httpStatus == 410 },
            )
        }

    @Test
    fun externalCancellationCancelsBothPrimaryAndInFlightHedgeWithoutLeak() =
        runTest {
            val primaryCancelled = AtomicBoolean(false)
            val hedgeStarted = CompletableDeferred<Unit>()
            val hedgeCancelled = AtomicBoolean(false)

            val job =
                launch {
                    StreamResolutionHedge.raceWithHedge(
                        hedgeDelayMs = 1_500L,
                        primary = {
                            try {
                                CompletableDeferred<String>().await()
                            } catch (cancelled: CancellationException) {
                                primaryCancelled.set(true)
                                throw cancelled
                            }
                        },
                        hedge = {
                            hedgeStarted.complete(Unit)
                            try {
                                CompletableDeferred<String>().await()
                            } catch (cancelled: CancellationException) {
                                hedgeCancelled.set(true)
                                throw cancelled
                            }
                        },
                    )
                }

            advanceTimeBy(1_500L)
            runCurrent()
            hedgeStarted.await()

            job.cancelAndJoin()
            assertTrue("Primary must be cancelled on outer cancellation", primaryCancelled.get())
            assertTrue("In-flight hedge must be cancelled on outer cancellation", hedgeCancelled.get())
        }

    @Test
    fun onHedgeFailedIsCalledOnlyOnRealHedgeFailureNotOnPrimaryWinCancellation() =
        runTest {
            val reportedErrors = mutableListOf<Throwable>()

            val primaryWinsAfterHedgeFails =
                StreamResolutionHedge.raceWithHedge(
                    hedgeDelayMs = StreamResolutionHedge.COLD_START_HEDGE_DELAY_MS,
                    primary = {
                        delay(700L)
                        "primary-ok"
                    },
                    hedge = {
                        delay(50L)
                        throw NativeStreamRejectedException(403)
                    },
                    onHedgeFailed = { reportedErrors += it },
                )

            assertEquals("primary-ok", primaryWinsAfterHedgeFails)
            assertEquals(1, reportedErrors.size)
            assertTrue(reportedErrors.single() is NativeStreamRejectedException)

            reportedErrors.clear()
            val primaryWinsBeforeHedgeFinishes =
                StreamResolutionHedge.raceWithHedge(
                    hedgeDelayMs = StreamResolutionHedge.COLD_START_HEDGE_DELAY_MS,
                    primary = {
                        delay(500L)
                        "primary-fast"
                    },
                    hedge = {
                        delay(5_000L)
                        "hedge-slow"
                    },
                    onHedgeFailed = { reportedErrors += it },
                )

            assertEquals("primary-fast", primaryWinsBeforeHedgeFinishes)
            assertTrue("Cancelling hedge after primary wins must not report a hedge failure", reportedErrors.isEmpty())
        }
}
