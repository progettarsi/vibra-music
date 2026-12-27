/*
 * Vibra (2026) — Unit tests for LastWaveClient HTTP parameters, error handling, and Retry-After cooldown.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.lyrics.lastwave

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.test.runTest
import moe.rukamori.archivetune.lyrics.LyricsUtils
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class LastWaveClientTest {
    private val sampleWordJson =
        """
        {
          "id": 1,
          "title": "Cenere",
          "artist": "Lazza",
          "durationMs": 208000,
          "syncType": "word",
          "source": "lastwave",
          "lines": [
            {
              "start": 330,
              "end": 2380,
              "text": "Heaven is a lie",
              "isBg": false,
              "words": [
                {"text": "Heaven ", "start": 330},
                {"text": "is ", "start": 821},
                {"text": "a ", "start": 1182},
                {"text": "lie", "start": 1410}
              ]
            }
          ]
        }
        """.trimIndent()

    private fun buildClient(
        nowMs: AtomicLong,
        handler: (Request) -> Response,
    ): Pair<LastWaveClient, HttpClient> {
        val http =
            HttpClient(OkHttp) {
                engine {
                    addInterceptor { chain -> handler(chain.request()) }
                }
                expectSuccess = false
            }
        val client =
            LastWaveClient(
                userAgent = "Vibra/1.0 (https://github.com/progettarsi/vibra-music)",
                baseUrl = "https://clashgram.org",
                httpClient = http,
                clockMs = { nowMs.get() },
            )
        return client to http
    }

    private fun jsonResponse(
        request: Request,
        code: Int,
        body: String,
        retryAfter: String? = null,
    ): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("HTTP $code")
            .apply {
                if (retryAfter != null) header("Retry-After", retryAfter)
            }.body(body.toResponseBody("application/json".toMediaType()))
            .build()

    @Test
    fun sendsUserAgentValidYtIdAndDurationInSeconds() = runTest {
        val now = AtomicLong(1_000_000L)
        var captured: Request? = null
        val (client, http) =
            buildClient(now) { req ->
                captured = req
                jsonResponse(req, 200, sampleWordJson)
            }
        try {
            val result =
                client.getLyrics(
                    videoId = "dQw4w9WgXcQ",
                    title = "Cenere",
                    artist = "Lazza",
                    album = "SIRIO",
                    durationSeconds = 208,
                )

            assertTrue(result.isSuccess)
            assertTrue(LyricsUtils.hasWordSyncedLyrics(result.getOrThrow()))

            val url = captured!!.url
            assertEquals("Vibra/1.0 (https://github.com/progettarsi/vibra-music)", captured!!.header("User-Agent"))
            assertEquals("dQw4w9WgXcQ", url.queryParameter("yt_id"))
            assertEquals("Cenere", url.queryParameter("title"))
            assertEquals("Lazza", url.queryParameter("artist"))
            assertEquals("SIRIO", url.queryParameter("album"))
            assertEquals("208", url.queryParameter("duration"))
        } finally {
            http.close()
        }
    }

    @Test
    fun omitsInvalidLocalVideoIdAndNonPositiveDuration() = runTest {
        val now = AtomicLong(1_000_000L)
        var captured: Request? = null
        val (client, http) =
            buildClient(now) { req ->
                captured = req
                jsonResponse(req, 200, sampleWordJson)
            }
        try {
            val result =
                client.getLyrics(
                    videoId = "LA_local_track_123",
                    title = "Cenere",
                    artist = "Lazza",
                    album = "   ",
                    durationSeconds = -1,
                )

            assertTrue(result.isSuccess)
            val url = captured!!.url
            assertNull(url.queryParameter("yt_id"))
            assertNull(url.queryParameter("album"))
            assertNull(url.queryParameter("duration"))
        } finally {
            http.close()
        }
    }

    @Test
    fun notFoundReturnsNoSuchElementWithoutActivatingCooldown() = runTest {
        val now = AtomicLong(1_000_000L)
        val calls = AtomicInteger(0)
        val (client, http) =
            buildClient(now) { req ->
                calls.incrementAndGet()
                jsonResponse(req, 404, """{"error":"lyrics not found"}""")
            }
        try {
            val first = client.getLyrics("dQw4w9WgXcQ", "Unknown", "Artist", null, 180)
            val second = client.getLyrics("dQw4w9WgXcQ", "Unknown", "Artist", null, 180)

            assertTrue(first.exceptionOrNull() is NoSuchElementException)
            assertTrue(second.exceptionOrNull() is NoSuchElementException)
            assertEquals(2, calls.get())
        } finally {
            http.close()
        }
    }

    @Test
    fun rateLimitHonorsRetryAfterAndSkipsNetworkUntilCooldownExpires() = runTest {
        val now = AtomicLong(1_000_000L)
        val calls = AtomicInteger(0)
        val (client, http) =
            buildClient(now) { req ->
                val count = calls.incrementAndGet()
                if (count == 1) {
                    jsonResponse(req, 429, """{"error":"rate limit"}""", retryAfter = "45")
                } else {
                    jsonResponse(req, 200, sampleWordJson)
                }
            }
        try {
            val first = client.getLyrics("dQw4w9WgXcQ", "Cenere", "Lazza", null, 208)
            val rateErr = first.exceptionOrNull() as? LastWaveRateLimitedException
            assertTrue(rateErr != null)
            assertEquals(45_000L, rateErr!!.retryAfterMs)
            assertEquals(1, calls.get())

            // Still inside 45s cooldown -> fails immediately without hitting the network.
            now.addAndGet(20_000L)
            val blocked = client.getLyrics("dQw4w9WgXcQ", "Cenere", "Lazza", null, 208)
            assertTrue(blocked.exceptionOrNull() is LastWaveRateLimitedException)
            assertEquals(1, calls.get())

            // Once 45s have elapsed, next call hits the network and succeeds.
            now.addAndGet(25_001L)
            val recovered = client.getLyrics("dQw4w9WgXcQ", "Cenere", "Lazza", null, 208)
            assertTrue(recovered.isSuccess)
            assertEquals(2, calls.get())
        } finally {
            http.close()
        }
    }

    @Test
    fun rateLimitWithoutRetryAfterFallsBackTo60SecondCooldown() = runTest {
        val now = AtomicLong(5_000_000L)
        val calls = AtomicInteger(0)
        val (client, http) =
            buildClient(now) { req ->
                calls.incrementAndGet()
                jsonResponse(req, 429, """{"error":"rate limit"}""")
            }
        try {
            val res = client.getLyrics("dQw4w9WgXcQ", "Cenere", "Lazza", null, 208)
            val rateErr = res.exceptionOrNull() as? LastWaveRateLimitedException
            assertTrue(rateErr != null)
            assertEquals(60_000L, rateErr!!.retryAfterMs)

            now.addAndGet(59_000L)
            client.getLyrics("dQw4w9WgXcQ", "Cenere", "Lazza", null, 208)
            assertEquals(1, calls.get())
        } finally {
            http.close()
        }
    }

    @Test
    fun serverErrorReturnsTransientExceptionWithoutCooldown() = runTest {
        val now = AtomicLong(1_000_000L)
        val calls = AtomicInteger(0)
        val (client, http) =
            buildClient(now) { req ->
                calls.incrementAndGet()
                jsonResponse(req, 503, """{"error":"unavailable"}""")
            }
        try {
            val first = client.getLyrics("dQw4w9WgXcQ", "Cenere", "Lazza", null, 208)
            val second = client.getLyrics("dQw4w9WgXcQ", "Cenere", "Lazza", null, 208)

            assertTrue(first.exceptionOrNull() is LastWaveTransientException)
            assertTrue(second.exceptionOrNull() is LastWaveTransientException)
            assertEquals(2, calls.get())
        } finally {
            http.close()
        }
    }
}
