/*
 * Vibra (2026) — deterministic unit tests for BotGuard PO Token hardening:
 * 1. Infinite WebView hang times out strictly, destroys dirty engine, releases Mutex, enters cooldown,
 *    and routes concurrent callers immediately to fallback with zero deadlock.
 * 2. onRenderProcessGone closes dead engine safely, activates cooldown, and recreates cleanly after cooldown.
 * 3. Caller cancellation mid-bootstrap destroys engine under NonCancellable and leaves Mutex unlocked.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.playback

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import moe.rukamori.archivetune.utils.YTPlayerUtils
import moe.rukamori.archivetune.utils.potoken.BotGuardCooldownException
import moe.rukamori.archivetune.utils.potoken.BotGuardEngineHandle
import moe.rukamori.archivetune.utils.potoken.BotGuardMintCoordinator
import moe.rukamori.archivetune.utils.potoken.BotGuardRenderProcessGoneException
import moe.rukamori.archivetune.utils.potoken.BotGuardSessionContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class BotGuardHardeningTest {
    private class FakeEngine(
        private val onMint: suspend (String) -> String,
    ) : BotGuardEngineHandle {
        val closed = AtomicBoolean(false)
        val closeCount = AtomicInteger(0)

        override val isExpired: Boolean
            get() = closed.get()

        override suspend fun mint(identifier: String): String = onMint(identifier)

        override suspend fun close() {
            closeCount.incrementAndGet()
            closed.set(true)
        }
    }

    @Test
    fun infiniteHangTimesOutReleasesMutexActivatesCooldownAndTriggersFallbackForConcurrentCallers() =
        runTest {
            val clock = AtomicLong(1_000L)
            val createdEngines = mutableListOf<FakeEngine>()
            val shouldHang = AtomicBoolean(true)
            val fallbackReasons = mutableListOf<String>()

            val coordinator =
                BotGuardMintCoordinator(
                    coldStartTimeoutMs = 5_000L,
                    warmTimeoutMs = 4_500L,
                    lockWaitTimeoutMs = 6_000L,
                    failureCooldownMs = 45_000L,
                    nowMs = { clock.get() + testScheduler.currentTime },
                    currentSessionContext = { BotGuardSessionContext("wifi", "cookie") },
                    createEngine = {
                        val engine =
                            FakeEngine { id ->
                                if (shouldHang.get()) {
                                    CompletableDeferred<String>().await() // Simulates hung WebView JS callback
                                } else {
                                    "tok-$id"
                                }
                            }
                        createdEngines += engine
                        engine
                    },
                )

            // Launch 3 concurrent playback callers while BotGuard is hung.
            val jobs =
                listOf("vid-1", "vid-2", "vid-3").map { mediaId ->
                    async {
                        BotGuardFallbackPolicy.resolveWithFallback(
                            mediaId = mediaId,
                            primary = {
                                val res = coordinator.mintRequired(mediaId, "session-1")
                                "primary:${res.playerToken}"
                            },
                            fallback = { reason ->
                                synchronized(fallbackReasons) { fallbackReasons += reason }
                                "fallback:$mediaId:$reason"
                            },
                            logFallback = {},
                        )
                    }
                }

            val results = jobs.awaitAll()
            assertEquals(3, results.size)
            assertTrue("All concurrent callers must reach fallback without hanging", results.all { it.startsWith("fallback:") })
            assertTrue("First caller must hit timeout", fallbackReasons.contains("timeout"))
            assertTrue("Subsequent callers must fast-fail via cooldown", fallbackReasons.contains("cooldown"))
            assertTrue("Coordinator must be in cooldown after timeout", coordinator.isInCooldown())
            assertEquals("Only 1 engine should have been spawned before cooldown", 1, createdEngines.size)
            assertTrue("Hung engine must have been closed on timeout", createdEngines.first().closed.get())

            // While still in cooldown, another skip immediately uses fallback in 0 ms (no new engine).
            val duringCooldown =
                BotGuardFallbackPolicy.resolveWithFallback(
                    mediaId = "vid-4",
                    primary = {
                        val res = coordinator.mintRequired("vid-4", "session-1")
                        "primary:${res.playerToken}"
                    },
                    fallback = { reason -> "fallback:vid-4:$reason" },
                    logFallback = {},
                )
            assertEquals("fallback:vid-4:cooldown", duringCooldown)
            assertEquals(1, createdEngines.size)

            // Once cooldown expires and WebView recovers, next caller succeeds cleanly (no deadlock!).
            shouldHang.set(false)
            clock.addAndGet(46_000L)
            assertFalse(coordinator.isInCooldown())

            val recovered = coordinator.mintRequired("vid-5", "session-1")
            assertEquals("tok-vid-5", recovered.playerToken)
            assertEquals("tok-session-1", recovered.sessionToken)
            assertEquals(2, createdEngines.size)
        }

    @Test
    fun renderProcessGoneCleansUpDirtyEngineEntersCooldownAndRecreatesCleanlyAfterCooldown() =
        runTest {
            val clock = AtomicLong(10_000L)
            val createdEngines = mutableListOf<FakeEngine>()
            val failFirstMintWithRendererGone = AtomicBoolean(false)

            val coordinator =
                BotGuardMintCoordinator(
                    coldStartTimeoutMs = 5_000L,
                    warmTimeoutMs = 4_500L,
                    lockWaitTimeoutMs = 6_000L,
                    failureCooldownMs = 30_000L,
                    nowMs = { clock.get() + testScheduler.currentTime },
                    currentSessionContext = { BotGuardSessionContext("lte", "cookie") },
                    createEngine = {
                        val engine =
                            FakeEngine { id ->
                                if (failFirstMintWithRendererGone.getAndSet(false)) {
                                    throw BotGuardRenderProcessGoneException(didCrash = true)
                                }
                                "tok-$id"
                            }
                        createdEngines += engine
                        engine
                    },
                )

            // 1. Warm up a healthy engine.
            val first = coordinator.mintRequired("vid-a", "sess-1")
            assertEquals("tok-vid-a", first.playerToken)
            assertEquals(1, createdEngines.size)

            // 2. Simulate OS killing WebView renderer after prolonged backgrounding.
            val deadEngine = createdEngines.first()
            coordinator.onRenderProcessGone(deadEngine, didCrash = true)
            assertTrue("Dead engine must be closed", deadEngine.closed.get())
            assertTrue("Coordinator must enter cooldown on renderProcessGone", coordinator.isInCooldown())

            // 3. Immediate request during cooldown must fast-fail with BotGuardCooldownException -> fallback.
            val fallbackResult =
                BotGuardFallbackPolicy.resolveWithFallback(
                    mediaId = "vid-b",
                    primary = { coordinator.mintRequired("vid-b", "sess-1").playerToken },
                    fallback = { reason -> "fallback:$reason" },
                    logFallback = {},
                )
            assertEquals("fallback:cooldown", fallbackResult)
            assertEquals("No new WebView created during cooldown", 1, createdEngines.size)

            // 4. Advance past cooldown -> fresh engine is recreated and mints cleanly.
            clock.addAndGet(31_000L)
            val recreated = coordinator.mintRequired("vid-c", "sess-1")
            assertEquals("tok-vid-c", recreated.playerToken)
            assertEquals("Fresh engine must be created after cooldown", 2, createdEngines.size)

            // 5. Simulate mid-mint renderProcessGone exception -> fallback classifies it as renderProcessGone.
            coordinator.invalidateAll()
            failFirstMintWithRendererGone.set(true)
            val midMintFallback =
                BotGuardFallbackPolicy.resolveWithFallback(
                    mediaId = "vid-d",
                    primary = { coordinator.mintRequired("vid-d", "sess-1").playerToken },
                    fallback = { reason -> "fallback:$reason" },
                    logFallback = {},
                )
            assertEquals("fallback:renderProcessGone", midMintFallback)
            assertTrue(coordinator.isInCooldown())
        }

    @Test
    fun callerCancellationDuringBootstrapReleasesLockAndCleansUpEngine() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            val createdEngines = mutableListOf<FakeEngine>()
            val shouldBlock = AtomicBoolean(true)

            val coordinator =
                BotGuardMintCoordinator(
                    coldStartTimeoutMs = 5_000L,
                    warmTimeoutMs = 4_500L,
                    lockWaitTimeoutMs = 6_000L,
                    failureCooldownMs = 30_000L,
                    nowMs = { testScheduler.currentTime },
                    currentSessionContext = { BotGuardSessionContext("wifi", null) },
                    createEngine = {
                        val engine =
                            FakeEngine { id ->
                                if (shouldBlock.get()) {
                                    gate.complete(Unit)
                                    CompletableDeferred<String>().await()
                                } else {
                                    "fresh-$id"
                                }
                            }
                        createdEngines += engine
                        engine
                    },
                )

            val firstCaller =
                launch {
                    coordinator.mintRequired("vid-cancel", "sess-c")
                }
            gate.await()
            runCurrent()

            // Cancel first caller while holding lock inside hanging mint.
            firstCaller.cancelAndJoin()
            assertEquals(1, createdEngines.size)
            assertTrue("Cancelled bootstrap engine must be closed", createdEngines.first().closed.get())

            // Next caller must NOT deadlock and must succeed immediately.
            shouldBlock.set(false)
            val next = coordinator.mintRequired("vid-ok", "sess-c")
            assertEquals("fresh-vid-ok", next.playerToken)
            assertEquals(2, createdEngines.size)
            advanceTimeBy(1L)
        }

    @Test
    fun botGuardCooldownExceptionIsClassifiedAsCooldownReason() {
        val reason = BotGuardFallbackPolicy.classifyFailureReason(BotGuardCooldownException(12_000L))
        assertEquals("cooldown", reason)
    }

    @Test
    fun rejectedTokensNoDirectFormatAndStreamRejectionTriggerInnerTubeFallback() {
        assertEquals(
            "poTokenRejected",
            BotGuardFallbackPolicy.classifyFailureReason(
                YTPlayerUtils.BotDetectionPlaybackException("vid-1", setOf("WEB_REMIX")),
            ),
        )
        assertEquals(
            "noDirectFormat",
            BotGuardFallbackPolicy.classifyFailureReason(
                YTPlayerUtils.BadStreamPlayerResponseException("vid-1", setOf("WEB_CREATOR")),
            ),
        )
        assertEquals(
            "streamRejected",
            BotGuardFallbackPolicy.classifyFailureReason(NativeStreamRejectedException(403)),
        )
    }

    @Test
    fun defaultColdStartAndLockTimeoutsAllowRealBootstrapWithoutSpuriousLockTimeout() {
        assertTrue(
            "Cold start timeout must accommodate WebView + YouTube challenge fetch",
            BotGuardMintCoordinator.DEFAULT_COLD_START_TIMEOUT_MS >= 15_000L,
        )
        assertTrue(
            "Lock wait timeout must exceed cold start timeout so concurrent callers do not trip lock_timeout",
            BotGuardMintCoordinator.DEFAULT_LOCK_WAIT_TIMEOUT_MS > BotGuardMintCoordinator.DEFAULT_COLD_START_TIMEOUT_MS,
        )
    }

    @Test
    fun shortBudgetOptionalCallerDoesNotPoisonGlobalCooldownDuringLegitimateColdStart() =
        runTest {
            val bootstrapStarted = CompletableDeferred<Unit>()
            val finishBootstrap = CompletableDeferred<Unit>()

            val coordinator =
                BotGuardMintCoordinator(
                    coldStartTimeoutMs = 18_000L,
                    warmTimeoutMs = 5_000L,
                    lockWaitTimeoutMs = 20_000L,
                    failureCooldownMs = 15_000L,
                    nowMs = { testScheduler.currentTime },
                    currentSessionContext = { BotGuardSessionContext("wifi", null) },
                    createEngine = {
                        bootstrapStarted.complete(Unit)
                        finishBootstrap.await()
                        FakeEngine { id -> "tok-$id" }
                    },
                )

            val primaryJob = async { coordinator.mintRequired("vid-primary", "sess-1") }
            bootstrapStarted.await()

            // A short-budget optional caller (e.g. metadata/artwork) times out waiting for the mutex.
            val optionalResult = coordinator.mintOptional("vid-opt", "sess-1", maximumWaitMillis = 250L)
            assertEquals(null, optionalResult)
            assertFalse(
                "Short-budget optional wait timeout must NOT put BotGuard into global cooldown",
                coordinator.isInCooldown(),
            )

            // Legitimate cold start completes cleanly and subsequent callers reuse the warm engine.
            finishBootstrap.complete(Unit)
            val primary = primaryJob.await()
            assertEquals("tok-vid-primary", primary.playerToken)
            assertFalse(coordinator.isInCooldown())
        }

    @Test
    fun preWarmEngineIsReusedAcrossAuthStateChangeWithoutRecreatingWebView() =
        runTest {
            var currentCookie: String? = null
            var currentNetwork = "wifi"
            val createdEngines = mutableListOf<FakeEngine>()

            val coordinator =
                BotGuardMintCoordinator(
                    coldStartTimeoutMs = 5_000L,
                    warmTimeoutMs = 4_500L,
                    lockWaitTimeoutMs = 6_000L,
                    failureCooldownMs = 15_000L,
                    nowMs = { testScheduler.currentTime },
                    currentSessionContext = { BotGuardSessionContext(currentNetwork, currentCookie) },
                    createEngine = {
                        FakeEngine { id -> "tok-$id" }.also { createdEngines += it }
                    },
                )

            // 1. Pre-warm before login (anonymous).
            assertTrue(coordinator.preWarmEngine())
            assertEquals(1, createdEngines.size)
            assertFalse(createdEngines.first().closed.get())

            // 2. Login happens: cookie changes and auth-only invalidation runs.
            currentCookie = "SAPISID=abc"
            coordinator.invalidateTokensForAuthChange()
            assertFalse("Warm engine must stay alive across auth change", createdEngines.first().closed.get())

            // 3. First Play after login mints session + video tokens on the SAME engine (no second WebView).
            val postLogin = coordinator.mintRequired("vid-1", "datasync-1||")
            assertEquals("tok-vid-1", postLogin.playerToken)
            assertEquals("tok-datasync-1||", postLogin.sessionToken)
            assertEquals("Must reuse pre-warmed engine across login", 1, createdEngines.size)

            // 4. Network change still forces a fresh engine.
            currentNetwork = "lte"
            val afterNetChange = coordinator.mintRequired("vid-2", "datasync-1||")
            assertEquals("tok-vid-2", afterNetChange.playerToken)
            assertEquals(2, createdEngines.size)
            assertTrue(createdEngines.first().closed.get())
        }

    @Test
    fun isEngineWarmReflectsLiveLifecycleNetworkSwitchAndCooldown() =
        runTest {
            val clock = AtomicLong(1_000L)
            var currentNetwork = "wifi"
            val createdEngines = mutableListOf<FakeEngine>()

            val coordinator =
                BotGuardMintCoordinator(
                    coldStartTimeoutMs = 5_000L,
                    warmTimeoutMs = 4_500L,
                    lockWaitTimeoutMs = 6_000L,
                    failureCooldownMs = 15_000L,
                    nowMs = { clock.get() + testScheduler.currentTime },
                    currentSessionContext = { BotGuardSessionContext(currentNetwork, null) },
                    createEngine = {
                        FakeEngine { id -> "tok-$id" }.also { createdEngines += it }
                    },
                )

            assertFalse("Cold coordinator must not report warm", coordinator.isEngineWarm())

            assertTrue(coordinator.preWarmEngine())
            assertTrue("Pre-warmed live engine must report warm", coordinator.isEngineWarm())

            currentNetwork = "lte"
            assertFalse("Engine bound to stale network must not report warm", coordinator.isEngineWarm())

            coordinator.mintRequired("vid-net", "sess-1")
            assertTrue("Rebuilt engine on new network must report warm", coordinator.isEngineWarm())

            coordinator.onAppBackgrounded()
            assertFalse("Backgrounded engine must not report warm", coordinator.isEngineWarm())

            coordinator.mintRequired("vid-1", "sess-1")
            assertTrue("Minted live engine must report warm", coordinator.isEngineWarm())

            coordinator.onRenderProcessGone(createdEngines.last(), didCrash = true)
            assertFalse("Engine after renderProcessGone must not report warm", coordinator.isEngineWarm())
        }
}
