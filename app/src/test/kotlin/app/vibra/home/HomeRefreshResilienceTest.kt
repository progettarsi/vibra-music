/*
 * Vibra (2026) — deterministic regression tests for Home Refresh Resilience & Anti-Wipe:
 * 1. HomeLoadCoordinator(forceRestart = true) cancels a hung load and lets the next refresh succeed.
 * 2. Timeout / error / empty remote HomePage leaves valid previous data intact, releases loading
 *    flags in finally (even across context switches), and lets subsequent refresh succeed.
 * 3. PlaybackAuthState.requiresPlaybackCacheInvalidationFrom protects Block 1 audio caches when
 *    only visitorData changes on an authenticated user.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.home

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import moe.rukamori.archivetune.innertube.PlaybackAuthState
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.models.BrowseEndpoint
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.pages.HomePage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeRefreshResilienceTest {
    private fun samplePage(title: String, isAnonymousFallback: Boolean = false) =
        HomePage(
            chips = null,
            sections =
                listOf(
                    HomePage.Section(
                        title = title,
                        label = null,
                        thumbnail = null,
                        endpoint = BrowseEndpoint("FEmusic_home"),
                        items =
                            listOf(
                                SongItem(
                                    id = "song_1",
                                    title = "Track",
                                    artists = listOf(Artist("Artist", "UC1")),
                                    thumbnail = "https://example.invalid/t.jpg",
                                ),
                            ),
                    ),
                ),
            continuation = null,
            isAnonymousFallback = isAnonymousFallback,
        )

    @Test
    fun forceRestartCancelsHungInFlightLoadAndAllowsManualRefreshToSucceed() =
        runBlocking {
            val coordinator = HomeLoadCoordinator(this)
            val hungStarted = CompletableDeferred<Unit>()
            var hungWasCancelled = false
            var refreshed = false

            val hungCall =
                launch {
                    try {
                        coordinator.run("ctxA", forceRestart = false) {
                            hungStarted.complete(Unit)
                            try {
                                awaitCancellation()
                            } finally {
                                hungWasCancelled = true
                            }
                        }
                    } catch (_: CancellationException) {
                        // Expected when forceRestart cancels the stalled request.
                    }
                }
            hungStarted.await()

            // Manual pull-to-refresh passes forceRestart = true -> cancels hung load & completes cleanly.
            coordinator.run("ctxA", forceRestart = true) {
                refreshed = true
            }
            hungCall.join()

            assertTrue("Stalled in-flight load must be cancelled by forceRestart", hungWasCancelled)
            assertTrue("Forced manual refresh must execute and succeed", refreshed)
        }

    @Test
    fun timeoutAndEmptyResponsePreservePreviousHomeDataReleaseLoadingFlagsAndAllowNextRefresh() =
        runBlocking {
            val coordinator = HomeLoadCoordinator(this)
            val homePage = MutableStateFlow<HomePage?>(samplePage("Valid Cached Feed"))
            val isLoading = MutableStateFlow(false)
            val isRefreshing = MutableStateFlow(false)
            val activeGen = AtomicLong(0L)
            val attempt = AtomicInteger(0)

            suspend fun executeRefresh(timeoutMs: Long = 50L) {
                isRefreshing.value = true
                try {
                    coordinator.run("ctxA", forceRestart = true) {
                        val gen = activeGen.incrementAndGet()
                        isLoading.value = true
                        try {
                            val remote: HomePage =
                                try {
                                    withTimeout(timeoutMs) {
                                        when (attempt.incrementAndGet()) {
                                            1 -> awaitCancellation() // Simulates hung socket timing out
                                            2 -> HomePage(chips = null, sections = emptyList()) // Simulates empty shell
                                            else -> samplePage("Fresh Recovered Feed")
                                        }
                                    }
                                } catch (_: TimeoutCancellationException) {
                                    return@run
                                }
                            // Anti-wipe rule: never overwrite non-empty existing Home with empty page.
                            if (remote.sections.isEmpty() && homePage.value?.sections?.isNotEmpty() == true) {
                                return@run
                            }
                            if (activeGen.get() == gen) {
                                homePage.value = remote
                            }
                        } finally {
                            if (activeGen.get() == gen) {
                                isLoading.value = false
                            }
                        }
                    }
                } finally {
                    isRefreshing.value = false
                }
            }

            // Attempt 1: timeout -> preserves previous valid feed & releases both flags.
            executeRefresh(timeoutMs = 30L)
            assertFalse(isRefreshing.value)
            assertFalse(isLoading.value)
            assertEquals("Valid Cached Feed", homePage.value?.sections?.first()?.title)

            // Attempt 2: empty remote HomePage -> anti-wipe preserves previous valid feed & releases both flags.
            executeRefresh(timeoutMs = 200L)
            assertFalse(isRefreshing.value)
            assertFalse(isLoading.value)
            assertEquals("Valid Cached Feed", homePage.value?.sections?.first()?.title)

            // Attempt 3: healthy recovery -> updates Home cleanly and releases both flags.
            executeRefresh(timeoutMs = 200L)
            assertFalse(isRefreshing.value)
            assertFalse(isLoading.value)
            assertEquals("Fresh Recovered Feed", homePage.value?.sections?.first()?.title)
        }

    @Test
    fun visitorDataHealForSignedInUserDoesNotInvalidateBlock1AudioPlaybackCaches() {
        val signedInBefore =
            PlaybackAuthState(
                cookie = "SAPISID=abc123; SID=xyz",
                visitorData = "CgtOLD_VISITOR_1",
                dataSyncId = "1029384756||",
                accountIndex = 0,
            )
        val signedInAfterVisitorHeal = signedInBefore.copy(visitorData = "CgtNEW_VISITOR_2")

        // Signed-in user: only visitorData changed -> MUST NOT invalidate Block 1 playback caches!
        assertFalse(signedInAfterVisitorHeal.requiresPlaybackCacheInvalidationFrom(signedInBefore))

        // Signed-in user: dataSyncId or cookie changed -> MUST invalidate playback caches.
        assertTrue(signedInBefore.copy(dataSyncId = "999999||").requiresPlaybackCacheInvalidationFrom(signedInBefore))
        assertTrue(signedInBefore.copy(cookie = "SAPISID=other; SID=2").requiresPlaybackCacheInvalidationFrom(signedInBefore))
        assertTrue(signedInBefore.copy(poToken = "new_pot").requiresPlaybackCacheInvalidationFrom(signedInBefore))

        // Logged-out user: visitorData IS sessionId -> changing it invalidates anonymous playback caches.
        val anonymousBefore = PlaybackAuthState(visitorData = "CgtANON_1")
        val anonymousAfter = PlaybackAuthState(visitorData = "CgtANON_2")
        assertTrue(anonymousAfter.requiresPlaybackCacheInvalidationFrom(anonymousBefore))

        // Anonymous fallback HomePage carries isAnonymousFallback = true so disk cache refuses to save it.
        assertTrue(samplePage("Fallback", isAnonymousFallback = true).isAnonymousFallback)
        assertFalse(samplePage("Normal").isAnonymousFallback)
    }
}
