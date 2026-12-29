/*
 * Vibra (2026) — LastWave Lyrics API HTTP client.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.lyrics.lastwave

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicLong

open class LastWaveTransientException(
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

class LastWaveRateLimitedException(
    val retryAfterMs: Long,
    message: String = "LastWave rate limited; retry after ${retryAfterMs}ms",
) : LastWaveTransientException(message)

class LastWaveClient(
    private val userAgent: String,
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val httpClient: HttpClient = sharedHttpClient,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val cooldownUntilMs = AtomicLong(0L)

    suspend fun getLyrics(
        videoId: String?,
        title: String,
        artist: String,
        album: String? = null,
        durationSeconds: Int = -1,
    ): Result<String> {
        val validYoutubeId = videoId?.trim()?.takeIf { YOUTUBE_VIDEO_ID_REGEX.matches(it) }
        val cleanTitle = title.trim()
        val cleanArtist = artist.trim()
        val cleanAlbum = album?.trim().orEmpty()

        if (validYoutubeId == null && (cleanTitle.isBlank() || cleanArtist.isBlank())) {
            return Result.failure(IllegalArgumentException("LastWave requires a valid yt_id or non-empty title and artist"))
        }

        val now = clockMs()
        val blockedUntil = cooldownUntilMs.get()
        if (now < blockedUntil) {
            return Result.failure(LastWaveRateLimitedException(retryAfterMs = blockedUntil - now))
        }

        return try {
            val response =
                httpClient.get("${baseUrl.trimEnd('/')}/v1/lyrics") {
                    header(HttpHeaders.Accept, "application/json")
                    header(HttpHeaders.UserAgent, userAgent)
                    if (validYoutubeId != null) parameter("yt_id", validYoutubeId)
                    if (cleanTitle.isNotBlank()) parameter("title", cleanTitle)
                    if (cleanArtist.isNotBlank()) parameter("artist", cleanArtist)
                    if (cleanAlbum.isNotBlank()) parameter("album", cleanAlbum)
                    if (durationSeconds > 0) parameter("duration", durationSeconds)
                }

            when {
                response.status == HttpStatusCode.NotFound -> {
                    Result.failure(NoSuchElementException("LastWave lyrics not found"))
                }

                response.status == HttpStatusCode.TooManyRequests -> {
                    val waitMs = parseRetryAfterMs(response.headers[HttpHeaders.RetryAfter], clockMs())
                    val targetUntil = clockMs() + waitMs
                    cooldownUntilMs.accumulateAndGet(targetUntil, ::maxOf)
                    Result.failure(LastWaveRateLimitedException(retryAfterMs = waitMs))
                }

                response.status.value >= 500 -> {
                    Result.failure(LastWaveTransientException("LastWave server error: ${response.status.value}"))
                }

                !response.status.isSuccess() -> {
                    Result.failure(IllegalStateException("LastWave HTTP ${response.status.value}"))
                }

                else -> {
                    val body = response.bodyAsText()
                    val parsed = json.decodeFromString<LastWaveLyricsResponse>(body)
                    val serialized =
                        LastWaveTtmlSerializer.serialize(parsed)
                            ?: return Result.failure(NoSuchElementException("LastWave returned empty lyrics"))
                    Result.success(serialized)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    internal fun resetCooldownForTest() {
        cooldownUntilMs.set(0L)
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://clashgram.org"
        private const val CONNECT_TIMEOUT_MS = 3_500L
        private const val REQUEST_TIMEOUT_MS = 4_000L
        private const val SOCKET_TIMEOUT_MS = 4_000L
        private const val DEFAULT_RETRY_AFTER_MS = 60_000L
        private const val MIN_RETRY_AFTER_MS = 1_000L
        private const val MAX_RETRY_AFTER_MS = 300_000L

        private val YOUTUBE_VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")

        private val json =
            Json {
                isLenient = true
                ignoreUnknownKeys = true
                coerceInputValues = true
            }

        private val sharedHttpClient: HttpClient by lazy {
            HttpClient(OkHttp) {
                install(HttpTimeout) {
                    connectTimeoutMillis = CONNECT_TIMEOUT_MS
                    requestTimeoutMillis = REQUEST_TIMEOUT_MS
                    socketTimeoutMillis = SOCKET_TIMEOUT_MS
                }
                expectSuccess = false
            }
        }

        internal fun parseRetryAfterMs(
            headerValue: String?,
            nowMs: Long,
        ): Long {
            val trimmed = headerValue?.trim().orEmpty()
            if (trimmed.isEmpty()) return DEFAULT_RETRY_AFTER_MS

            trimmed.toLongOrNull()?.let { seconds ->
                return (seconds * 1_000L).coerceIn(MIN_RETRY_AFTER_MS, MAX_RETRY_AFTER_MS)
            }

            return runCatching {
                val targetMs = ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
                (targetMs - nowMs).coerceIn(MIN_RETRY_AFTER_MS, MAX_RETRY_AFTER_MS)
            }.getOrDefault(DEFAULT_RETRY_AFTER_MS)
        }
    }
}
