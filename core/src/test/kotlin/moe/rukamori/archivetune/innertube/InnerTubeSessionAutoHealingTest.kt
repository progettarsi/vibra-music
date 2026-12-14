/*
 * Vibra (2026) — deterministic JVM unit tests for InnerTubeSessionHealer & cancellation hygiene:
 * 1. Corrupted session (HTTP 400 / empty HomePage) evicts sockets, regenerates visitorData once,
 *    and succeeds on retry.
 * 2. HTTP 401/403 with delegated dataSyncId retries locally without dataSyncId first without
 *    mutating global auth state or burning visitorData cooldown.
 * 3. Cooldown prevents regeneration storms across back-to-back failures.
 * 4. Pure transport errors (IOException) NEVER trigger visitorData reset or anonymous fallback.
 * 5. Logged-in anonymous fallback is marked isAnonymousFallback = true.
 * 6. CancellationException propagates immediately without being swallowed.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package moe.rukamori.archivetune.innertube

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.models.BrowseEndpoint
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.pages.HomePage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class InnerTubeSessionAutoHealingTest {
    private fun nonEmptyPage(title: String = "Quick Picks") =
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
                                    id = "vid_1",
                                    title = "Song",
                                    artists = listOf(Artist("Artist", "UC1")),
                                    thumbnail = "https://example.invalid/a.jpg",
                                ),
                            ),
                    ),
                ),
            continuation = null,
        )

    private fun emptyPage() = HomePage(chips = null, sections = emptyList(), continuation = null)

    @Test
    fun corruptedSessionHttp400OrEmptyShellTriggersEvictionAndVisitorDataResetThenSucceeds() =
        runBlocking {
            var nowMs = 1_000_000L
            var evictions = 0
            var visitorResets = 0
            var activeVisitor = "CgtSTALE"

            val healer =
                InnerTubeSessionHealer(
                    clockMs = { nowMs },
                    cooldownMs = 60_000L,
                    currentAuthState = { PlaybackAuthState(visitorData = activeVisitor) },
                    evictConnections = { evictions++ },
                    refreshVisitorData = {
                        visitorResets++
                        activeVisitor = "CgtFRESH_$visitorResets"
                        Result.success(activeVisitor)
                    },
                )

            // Case A: HTTP 400 on first call -> evicts + regenerates visitorData -> retry succeeds.
            var attempts = 0
            val pageA =
                healer.fetchHomeWithHealing { useAccountContext, _ ->
                    attempts++
                    assertTrue(useAccountContext)
                    if (activeVisitor == "CgtSTALE") throw HttpStatusException(400)
                    nonEmptyPage("Recovered After 400")
                }
            assertEquals("Recovered After 400", pageA.sections.first().title)
            assertFalse(pageA.isAnonymousFallback)
            assertEquals(1, evictions)
            assertEquals(1, visitorResets)
            assertEquals(2, attempts)

            // Advance past cooldown and test Case B: empty HomePage shell -> evicts + resets visitorData -> succeeds.
            nowMs += 61_000L
            var emptyAttempt = 0
            val pageB =
                healer.fetchHomeWithHealing { _, _ ->
                    emptyAttempt++
                    if (emptyAttempt == 1) emptyPage() else nonEmptyPage("Recovered After Empty")
                }
            assertEquals("Recovered After Empty", pageB.sections.first().title)
            assertEquals(2, evictions)
            assertEquals(2, visitorResets)
        }

    @Test
    fun http403WithDelegatedDataSyncIdRetriesLocallyWithoutDataSyncIdBeforeHealingVisitorData() =
        runBlocking {
            val signedInAuth =
                PlaybackAuthState(
                    cookie = "SAPISID=abc; SID=123",
                    visitorData = "CgtVALID",
                    dataSyncId = "123456||",
                )
            var visitorResets = 0
            var observedOverride: PlaybackAuthState? = null

            val healer =
                InnerTubeSessionHealer(
                    currentAuthState = { signedInAuth },
                    evictConnections = {},
                    refreshVisitorData = {
                        visitorResets++
                        Result.success("CgtSHOULD_NOT_RUN")
                    },
                )

            val page =
                healer.fetchHomeWithHealing { useAccountContext, authOverride ->
                    assertTrue(useAccountContext)
                    if (authOverride == null) {
                        throw HttpStatusException(403)
                    }
                    observedOverride = authOverride
                    nonEmptyPage("Recovered Without DataSyncId")
                }

            assertEquals("Recovered Without DataSyncId", page.sections.first().title)
            assertNull("Local retry override must strip dataSyncId", observedOverride?.dataSyncId)
            assertEquals("Original cookie must be preserved in local override", signedInAuth.cookie, observedOverride?.cookie)
            assertEquals("visitorData must not be regenerated when stripping dataSyncId fixes 403", 0, visitorResets)
        }

    @Test
    fun transportIoErrorNeverTriggersVisitorDataResetOrAnonymousFallback() =
        runBlocking {
            var evictions = 0
            var visitorResets = 0
            var calls = 0

            val healer =
                InnerTubeSessionHealer(
                    currentAuthState = { PlaybackAuthState(cookie = "SAPISID=abc", visitorData = "CgtOK") },
                    evictConnections = { evictions++ },
                    refreshVisitorData = {
                        visitorResets++
                        Result.success("CgtUNEXPECTED")
                    },
                )

            var caughtIo = false
            try {
                healer.fetchHomeWithHealing { _, _ ->
                    calls++
                    throw IOException("Network unreachable")
                }
            } catch (_: IOException) {
                caughtIo = true
            }

            assertTrue(caughtIo)
            assertEquals(1, calls)
            assertEquals(0, evictions)
            assertEquals(0, visitorResets)
        }

    @Test
    fun cooldownPreventsBackToBackVisitorRegenerationAndMarksAnonymousFallbackForSignedInUser() =
        runBlocking {
            val nowMs = 5_000_000L
            var visitorResets = 0
            val signedIn = PlaybackAuthState(cookie = "SAPISID=abc; SID=1", visitorData = "CgtOLD")

            val healer =
                InnerTubeSessionHealer(
                    clockMs = { nowMs },
                    cooldownMs = 60_000L,
                    currentAuthState = { signedIn },
                    evictConnections = {},
                    refreshVisitorData = {
                        visitorResets++
                        Result.success("CgtNEW_$visitorResets")
                    },
                )

            // First call: persistent 401 -> heals once -> falls back to non-account context marked isAnonymousFallback = true.
            val fallback =
                healer.fetchHomeWithHealing { useAccountContext, _ ->
                    if (useAccountContext) throw HttpStatusException(401)
                    nonEmptyPage("Anonymous Fallback Feed")
                }
            assertTrue("Signed-in fallback MUST be marked non-cacheable", fallback.isAnonymousFallback)
            assertEquals(1, visitorResets)

            // Immediate second call within 60s cooldown -> MUST NOT regenerate visitorData again.
            val fallback2 =
                healer.fetchHomeWithHealing { useAccountContext, _ ->
                    if (useAccountContext) throw HttpStatusException(401)
                    nonEmptyPage("Anonymous Fallback Feed 2")
                }
            assertTrue(fallback2.isAnonymousFallback)
            assertEquals("Cooldown must suppress repeat visitorData regeneration", 1, visitorResets)
        }

    @Test
    fun cancellationExceptionPropagatesImmediatelyWithoutHealing() =
        runBlocking {
            var visitorResets = 0
            val healer =
                InnerTubeSessionHealer(
                    currentAuthState = { PlaybackAuthState.EMPTY },
                    evictConnections = {},
                    refreshVisitorData = {
                        visitorResets++
                        Result.success("CgtNEVER")
                    },
                )

            var cancelled = false
            try {
                healer.fetchHomeWithHealing { _, _ ->
                    throw CancellationException("caller cancelled")
                }
            } catch (_: CancellationException) {
                cancelled = true
            }

            assertTrue(cancelled)
            assertEquals(0, visitorResets)
        }

    @Test
    fun innerTubeApplyAuthStatePreservesHealedVisitorDataForSameCookieAndClearsOnLogout() {
        val innerTube = InnerTube()
        val initial = PlaybackAuthState(cookie = "SAPISID=userA", visitorData = "CgtOLD")
        innerTube.applyAuthState(initial)

        // Heal visitorData in memory.
        innerTube.applyHealedVisitorData("CgtHEALED")
        assertEquals("CgtHEALED", innerTube.visitorData)

        // Concurrent DataStore emission with stale visitorData for the SAME cookie MUST NOT clobber healed visitorData.
        val resolvedSameAccount = innerTube.applyAuthState(initial.copy(dataSyncId = "999||"))
        assertEquals("CgtHEALED", resolvedSameAccount.visitorData)

        // Logout / account switch (different cookie) MUST discard old account's pending healed visitorData.
        val resolvedLoggedOut = innerTube.applyAuthState(PlaybackAuthState(cookie = null, visitorData = "CgtANON"))
        assertEquals("CgtANON", resolvedLoggedOut.visitorData)
    }
}
