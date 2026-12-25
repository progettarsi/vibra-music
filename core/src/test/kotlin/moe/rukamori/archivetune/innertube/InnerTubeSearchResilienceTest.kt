/*
 * Vibra (2026) — unit tests for InnerTube 429 Retry-After backoff, authenticated search fallback,
 * and structured error classification.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package moe.rukamori.archivetune.innertube

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerializationException
import moe.rukamori.archivetune.innertube.models.YouTubeClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

class InnerTubeSearchResilienceTest {
    private val signedInAuth =
        PlaybackAuthState(
            cookie = "SAPISID=abc123; __Secure-3PAPISID=xyz789",
            visitorData = "CgtVALID",
            dataSyncId = "123456||user-session",
        )

    @Test
    fun `anonymous search success never triggers authenticated fallback`() =
        runBlocking {
            val innerTube = InnerTube().apply { applyAuthState(signedInAuth) }
            var authCalls = 0

            val result =
                innerTube.executeSearchWithAuthFallback(
                    useAccountContext = true,
                    client = YouTubeClient.WEB_REMIX,
                    authState = signedInAuth,
                    runAnonymous = { "anon-ok" },
                    runAuthenticated = {
                        authCalls++
                        "auth-should-not-run"
                    },
                )

            assertEquals("anon-ok", result)
            assertEquals(0, authCalls)
        }

    @Test
    fun `anonymous search 403 and 429 fall back to authenticated context when allowed and signed in`() =
        runBlocking {
            val innerTube = InnerTube().apply { applyAuthState(signedInAuth) }

            for (status in listOf(403, 429)) {
                var authCalls = 0
                val result =
                    innerTube.executeSearchWithAuthFallback(
                        useAccountContext = true,
                        client = YouTubeClient.WEB_REMIX,
                        authState = signedInAuth,
                        runAnonymous = { throw HttpStatusException(status) },
                        runAuthenticated = { auth ->
                            authCalls++
                            assertEquals(signedInAuth.cookie, auth.cookie)
                            "auth-recovered-$status"
                        },
                    )
                assertEquals("auth-recovered-$status", result)
                assertEquals(1, authCalls)
            }
        }

    @Test
    fun `authenticated search fallback retries locally without dataSyncId on 403`() =
        runBlocking {
            val innerTube = InnerTube().apply { applyAuthState(signedInAuth) }
            val seenDataSyncIds = mutableListOf<String?>()

            val result =
                innerTube.executeSearchWithAuthFallback(
                    useAccountContext = true,
                    client = YouTubeClient.WEB_REMIX,
                    authState = signedInAuth,
                    runAnonymous = { throw HttpStatusException(403) },
                    runAuthenticated = { auth ->
                        seenDataSyncIds += auth.dataSyncId
                        if (auth.dataSyncId != null) throw HttpStatusException(403)
                        "auth-recovered-without-datasync"
                    },
                )

            assertEquals("auth-recovered-without-datasync", result)
            assertEquals(listOf(signedInAuth.dataSyncId, null), seenDataSyncIds)
        }

    @Test
    fun `search never uses authenticated fallback when disabled or signed out`() =
        runBlocking {
            val innerTube = InnerTube().apply { applyAuthState(signedInAuth) }

            var authCallsDisabled = 0
            var caughtDisabled = false
            try {
                innerTube.executeSearchWithAuthFallback(
                    useAccountContext = false,
                    client = YouTubeClient.WEB_REMIX,
                    authState = signedInAuth,
                    runAnonymous = { throw HttpStatusException(403) },
                    runAuthenticated = {
                        authCallsDisabled++
                        "never"
                    },
                )
            } catch (_: HttpStatusException) {
                caughtDisabled = true
            }
            assertTrue(caughtDisabled)
            assertEquals(0, authCallsDisabled)

            var authCallsSignedOut = 0
            var caughtSignedOut = false
            try {
                innerTube.executeSearchWithAuthFallback(
                    useAccountContext = true,
                    client = YouTubeClient.WEB_REMIX,
                    authState = PlaybackAuthState.EMPTY,
                    runAnonymous = { throw HttpStatusException(429) },
                    runAuthenticated = {
                        authCallsSignedOut++
                        "never"
                    },
                )
            } catch (_: HttpStatusException) {
                caughtSignedOut = true
            }
            assertTrue(caughtSignedOut)
            assertEquals(0, authCallsSignedOut)
        }

    @Test
    fun `search never uses authenticated fallback on offline, parsing, or cancellation errors`() =
        runBlocking {
            val innerTube = InnerTube().apply { applyAuthState(signedInAuth) }
            val nonFallbackErrors =
                listOf(
                    IOException("offline"),
                    SerializationException("bad json"),
                    CancellationException("cancelled"),
                )

            for (err in nonFallbackErrors) {
                var authCalls = 0
                var thrown: Throwable? = null
                try {
                    innerTube.executeSearchWithAuthFallback(
                        useAccountContext = true,
                        client = YouTubeClient.WEB_REMIX,
                        authState = signedInAuth,
                        runAnonymous = { throw err },
                        runAuthenticated = {
                            authCalls++
                            "never"
                        },
                    )
                } catch (t: Throwable) {
                    thrown = t
                }
                assertEquals(err::class, thrown!!::class)
                assertEquals(0, authCalls)
            }
        }

    @Test
    fun `executeWithRetry honors integer Retry-After on 429 and caps excessive delays`() =
        runBlocking {
            val innerTube = InnerTube()
            val delays = mutableListOf<Long>()
            var attempts = 0

            val result =
                innerTube.executeWithRetry(
                    delayFn = { delays += it },
                ) {
                    attempts++
                    when (attempts) {
                        1 -> throw HttpStatusException(429, retryAfterHeader = "2")
                        2 -> throw HttpStatusException(429, retryAfterHeader = "60")
                        else -> "ok"
                    }
                }

            assertEquals("ok", result)
            assertEquals(3, attempts)
            assertEquals(listOf(2_000L, MAX_RETRY_AFTER_DELAY_MS), delays)
        }

    @Test
    fun `executeWithRetry honors RFC 1123 HTTP-date Retry-After on 429`() =
        runBlocking {
            val innerTube = InnerTube()
            val nowMs = 1_700_000_000_000L
            val retryAt =
                DateTimeFormatter.RFC_1123_DATE_TIME.format(
                    Instant.ofEpochMilli(nowMs + 3_000L).atOffset(ZoneOffset.UTC),
                )
            val delays = mutableListOf<Long>()
            var attempts = 0

            val result =
                innerTube.executeWithRetry(
                    clockMs = { nowMs },
                    delayFn = { delays += it },
                ) {
                    attempts++
                    if (attempts == 1) {
                        throw HttpStatusException(429, retryAfterHeader = retryAt)
                    }
                    "ok-date"
                }

            assertEquals("ok-date", result)
            assertEquals(listOf(3_000L), delays)
        }

    @Test
    fun `executeWithRetry uses exponential backoff when Retry-After is absent or malformed`() =
        runBlocking {
            val innerTube = InnerTube()
            val delays = mutableListOf<Long>()
            var attempts = 0
            var caught429 = false

            try {
                innerTube.executeWithRetry(
                    rateLimitMaxAttempts = 3,
                    rateLimitInitialDelay = 1_000L,
                    factor = 2.0,
                    delayFn = { delays += it },
                ) {
                    attempts++
                    throw HttpStatusException(429, retryAfterHeader = if (attempts == 1) null else "invalid-date")
                }
            } catch (e: HttpStatusException) {
                caught429 = e.statusCode == 429
            }

            assertTrue(caught429)
            assertEquals(3, attempts)
            assertEquals(listOf(1_000L, 2_000L), delays)
        }

    @Test
    fun `executeWithRetry never retries 429 during library auth mutations`() =
        runBlocking {
            val innerTube = InnerTube()
            var attempts = 0
            var caught = false

            innerTube.withLibraryAuth(signedInAuth) {
                try {
                    innerTube.executeWithRetry(delayFn = { error("Must not delay library mutation") }) {
                        attempts++
                        throw HttpStatusException(429, retryAfterHeader = "1")
                    }
                } catch (_: HttpStatusException) {
                    caught = true
                }
            }

            assertTrue(caught)
            assertEquals(1, attempts)
        }

    @Test
    fun `classifyInnerTubeError distinguishes offline, 403, 429, parsing, http other, and unknown`() {
        assertEquals(InnerTubeErrorCategory.OFFLINE, IOException("no route").classifyInnerTubeError().category)
        assertEquals(InnerTubeErrorCategory.FORBIDDEN_403, HttpStatusException(403).classifyInnerTubeError().category)
        val rateLimited = HttpStatusException(429, retryAfterHeader = "3").classifyInnerTubeError()
        assertEquals(InnerTubeErrorCategory.RATE_LIMITED_429, rateLimited.category)
        assertEquals(429, rateLimited.httpStatus)
        assertEquals(3_000L, rateLimited.retryAfterMs)
        assertEquals(InnerTubeErrorCategory.PARSING, SerializationException("unexpected token").classifyInnerTubeError().category)
        val http500 = HttpStatusException(500).classifyInnerTubeError()
        assertEquals(InnerTubeErrorCategory.HTTP_OTHER, http500.category)
        assertEquals(500, http500.httpStatus)
        val unknown = IllegalStateException("boom").classifyInnerTubeError()
        assertEquals(InnerTubeErrorCategory.UNKNOWN, unknown.category)
        assertNull(unknown.httpStatus)
    }
}
