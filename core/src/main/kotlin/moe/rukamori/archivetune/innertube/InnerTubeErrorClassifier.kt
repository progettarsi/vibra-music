/*
 * Vibra (2026) — InnerTube error classification and Retry-After parsing for search and queue resilience.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package moe.rukamori.archivetune.innertube

import io.ktor.client.call.NoTransformationFoundException
import io.ktor.client.engine.ClientEngineClosedException
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.ResponseException
import io.ktor.http.HttpHeaders
import io.ktor.serialization.JsonConvertException
import kotlinx.serialization.SerializationException
import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

enum class InnerTubeErrorCategory {
    OFFLINE,
    FORBIDDEN_403,
    RATE_LIMITED_429,
    PARSING,
    HTTP_OTHER,
    UNKNOWN,
}

data class ClassifiedInnerTubeError(
    val category: InnerTubeErrorCategory,
    val httpStatus: Int? = null,
    val retryAfterMs: Long? = null,
    val causeName: String,
)

const val MAX_RETRY_AFTER_DELAY_MS: Long = 5_000L

/**
 * Parses an HTTP `Retry-After` header (either integer delta-seconds or RFC-1123 HTTP-date)
 * into a bounded delay in milliseconds. Returns `null` when absent or malformed.
 */
fun parseRetryAfterDelayMs(
    headerValue: String?,
    clockMs: () -> Long = System::currentTimeMillis,
    maxDelayMs: Long = MAX_RETRY_AFTER_DELAY_MS,
): Long? {
    val trimmed = headerValue?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val seconds = trimmed.toLongOrNull()
    if (seconds != null) {
        if (seconds <= 0L) return 0L
        val maxSeconds = maxDelayMs / 1_000L
        return if (seconds >= maxSeconds) maxDelayMs else seconds * 1_000L
    }
    return runCatching {
        val targetMs = ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
        (targetMs - clockMs()).coerceIn(0L, maxDelayMs)
    }.getOrNull()
}

fun Throwable.classifyInnerTubeError(
    clockMs: () -> Long = System::currentTimeMillis,
): ClassifiedInnerTubeError {
    var current: Throwable? = this
    var depth = 0
    while (current != null && depth < 32) {
        when (current) {
            is ClientRequestException -> {
                val status = current.response.status.value
                val retryAfter =
                    if (status == 429) {
                        parseRetryAfterDelayMs(current.response.headers[HttpHeaders.RetryAfter], clockMs = clockMs)
                    } else {
                        null
                    }
                return ClassifiedInnerTubeError(
                    category = statusToCategory(status),
                    httpStatus = status,
                    retryAfterMs = retryAfter,
                    causeName = current.javaClass.simpleName,
                )
            }

            is HttpStatusException -> {
                val status = current.statusCode
                val retryAfter =
                    if (status == 429) {
                        parseRetryAfterDelayMs(current.retryAfterHeader, clockMs = clockMs)
                    } else {
                        null
                    }
                return ClassifiedInnerTubeError(
                    category = statusToCategory(status),
                    httpStatus = status,
                    retryAfterMs = retryAfter,
                    causeName = current.javaClass.simpleName,
                )
            }

            is ResponseException -> {
                val status = current.response.status.value
                val retryAfter =
                    if (status == 429) {
                        parseRetryAfterDelayMs(current.response.headers[HttpHeaders.RetryAfter], clockMs = clockMs)
                    } else {
                        null
                    }
                return ClassifiedInnerTubeError(
                    category = statusToCategory(status),
                    httpStatus = status,
                    retryAfterMs = retryAfter,
                    causeName = current.javaClass.simpleName,
                )
            }

            is IOException,
            is HttpRequestTimeoutException,
            is ClientEngineClosedException,
            -> {
                return ClassifiedInnerTubeError(
                    category = InnerTubeErrorCategory.OFFLINE,
                    causeName = current.javaClass.simpleName,
                )
            }

            is SerializationException,
            is JsonConvertException,
            is NoTransformationFoundException,
            -> {
                return ClassifiedInnerTubeError(
                    category = InnerTubeErrorCategory.PARSING,
                    causeName = current.javaClass.simpleName,
                )
            }
        }
        if (current.message?.contains("Request timeout has expired", ignoreCase = true) == true) {
            return ClassifiedInnerTubeError(
                category = InnerTubeErrorCategory.OFFLINE,
                causeName = current.javaClass.simpleName,
            )
        }
        current = current.cause
        depth++
    }
    return ClassifiedInnerTubeError(
        category = InnerTubeErrorCategory.UNKNOWN,
        causeName = this.javaClass.simpleName,
    )
}

private fun statusToCategory(status: Int): InnerTubeErrorCategory =
    when (status) {
        403 -> InnerTubeErrorCategory.FORBIDDEN_403
        429 -> InnerTubeErrorCategory.RATE_LIMITED_429
        else -> InnerTubeErrorCategory.HTTP_OTHER
    }
