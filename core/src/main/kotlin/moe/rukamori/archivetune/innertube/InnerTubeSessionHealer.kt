/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package moe.rukamori.archivetune.innertube

import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import moe.rukamori.archivetune.innertube.pages.HomePage
import java.io.IOException

/**
 * Self-healing coordinator for InnerTube Home requests.
 *
 * Rules (agreed across P0 resilience audit):
 * - NEVER triggers session reset / visitorData regeneration / anonymous fallback on pure transport
 *   failures ([IOException], [HttpRequestTimeoutException]) — those stay on socket eviction + retry.
 * - Triggers ONLY on HTTP 400/401/403 or an empty [HomePage] shell (`sections.isEmpty()`).
 * - On HTTP 401/403 with a delegated `dataSyncId`, first retries locally WITHOUT `dataSyncId`
 *   (never mutating global [YouTube.authState]).
 * - Protects `visitorData` regeneration with a [Mutex] and a 60s cooldown to avoid request stampedes.
 * - Marks any logged-out fallback page with `HomePage.isAnonymousFallback = true` so the Home disk
 *   cache never overwrites an authenticated user's snapshot with an anonymous shell.
 */
internal class InnerTubeSessionHealer(
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
    private val currentAuthState: () -> PlaybackAuthState,
    private val evictConnections: (reason: String) -> Unit,
    private val refreshVisitorData: suspend () -> Result<String>,
    private val onLog: (category: String, message: String) -> Unit = { _, _ -> },
) {
    private val healMutex = Mutex()
    @Volatile
    private var lastVisitorHealAtMs: Long = Long.MIN_VALUE / 2

    suspend fun fetchHomeWithHealing(
        fetchPage: suspend (useAccountContext: Boolean, authOverride: PlaybackAuthState?) -> HomePage,
    ): HomePage {
        val initialAuth = currentAuthState()

        // Step 1: Primary authenticated fetch.
        val primaryOutcome = attemptFetch { fetchPage(true, null) }
        val primaryPage = primaryOutcome.getOrNull()
        if (primaryPage != null && primaryPage.sections.isNotEmpty()) {
            return primaryPage
        }

        val primaryError = primaryOutcome.exceptionOrNull()
        if (primaryError != null) {
            if (primaryError is CancellationException) throw primaryError
            if (primaryError.isTransportError()) throw primaryError

            val statusCode = primaryError.httpStatusCodeOrNull()
            if (statusCode == null || statusCode !in RECOVERABLE_HTTP_STATUSES) {
                throw primaryError
            }

            // Step 2: On 401/403 with delegated dataSyncId, try a local override without dataSyncId first.
            if ((statusCode == 401 || statusCode == 403) && !initialAuth.dataSyncId.isNullOrBlank()) {
                onLog("INNERTUBE", "home HTTP $statusCode with dataSyncId; retrying locally without dataSyncId")
                val strippedAuth = initialAuth.copy(dataSyncId = null)
                val strippedOutcome = attemptFetch { fetchPage(true, strippedAuth) }
                val strippedPage = strippedOutcome.getOrNull()
                if (strippedPage != null && strippedPage.sections.isNotEmpty()) {
                    return strippedPage
                }
                val strippedError = strippedOutcome.exceptionOrNull()
                if (strippedError is CancellationException) throw strippedError
                if (strippedError != null && strippedError.isTransportError()) throw strippedError
            }

            // Step 3: Heal stale visitorData + evict sockets (rate-limited by cooldown) and retry ONCE.
            val healed = healVisitorDataIfAllowed("home_http_$statusCode")
            if (healed) {
                val healedOutcome = attemptFetch { fetchPage(true, null) }
                val healedPage = healedOutcome.getOrNull()
                if (healedPage != null && healedPage.sections.isNotEmpty()) {
                    return healedPage
                }
                val healedError = healedOutcome.exceptionOrNull()
                if (healedError is CancellationException) throw healedError
                if (healedError != null && healedError.isTransportError()) throw healedError
            }

            // Step 4: Last-resort anonymous fallback ONLY for auth rejections; mark non-cacheable.
            if (statusCode == 401 || statusCode == 403) {
                onLog("INNERTUBE", "home HTTP $statusCode persisted; trying anonymous fallback (non-cacheable)")
                val fallbackOutcome = attemptFetch { fetchPage(false, null) }
                val fallbackPage = fallbackOutcome.getOrNull()
                if (fallbackPage != null && fallbackPage.sections.isNotEmpty()) {
                    return fallbackPage.copy(isAnonymousFallback = initialAuth.hasLoginCookie)
                }
                val fallbackError = fallbackOutcome.exceptionOrNull()
                if (fallbackError is CancellationException) throw fallbackError
            }

            throw primaryError
        }

        // Primary call succeeded with HTTP 200 but returned an empty shell (sections.isEmpty()).
        onLog("INNERTUBE", "home returned empty sections shell; attempting session heal")
        val healed = healVisitorDataIfAllowed("home_empty_sections")
        if (healed) {
            val retriedOutcome = attemptFetch { fetchPage(true, null) }
            val retriedPage = retriedOutcome.getOrNull()
            if (retriedPage != null && retriedPage.sections.isNotEmpty()) {
                return retriedPage
            }
            val retriedError = retriedOutcome.exceptionOrNull()
            if (retriedError is CancellationException) throw retriedError
            if (retriedError != null && retriedError.isTransportError()) throw retriedError
        }

        // Fallback to non-account context (matching original YouTube.home() fallback), marked non-cacheable if signed in.
        val fallbackPage = fetchPage(false, null)
        return if (initialAuth.hasLoginCookie) {
            fallbackPage.copy(isAnonymousFallback = true)
        } else {
            fallbackPage
        }
    }

    internal suspend fun healVisitorDataIfAllowed(reason: String): Boolean =
        healMutex.withLock {
            val now = clockMs()
            val elapsed = now - lastVisitorHealAtMs
            if (elapsed in 0 until cooldownMs) {
                onLog("INNERTUBE", "visitorData heal skipped (cooldown ${elapsed}ms/${cooldownMs}ms, reason=$reason)")
                return@withLock false
            }
            // Stamp attempt time before calling network to prevent back-to-back retry storms on outage.
            lastVisitorHealAtMs = now
            evictConnections("heal_$reason")
            val result = refreshVisitorData()
            result
                .onSuccess {
                    onLog("INNERTUBE", "visitorData regenerated successfully (reason=$reason)")
                }.onFailure { error ->
                    if (error is CancellationException) throw error
                    onLog("INNERTUBE", "visitorData regeneration failed (reason=$reason): ${error.javaClass.simpleName}")
                }
            result.isSuccess
        }

    private suspend inline fun attemptFetch(block: suspend () -> HomePage): Result<HomePage> =
        try {
            Result.success(block())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (throwable: Throwable) {
            Result.failure(throwable)
        }

    companion object {
        const val DEFAULT_COOLDOWN_MS: Long = 60_000L
        private val RECOVERABLE_HTTP_STATUSES = setOf(400, 401, 403)

        internal fun Throwable.httpStatusCodeOrNull(): Int? {
            var current: Throwable? = this
            while (current != null) {
                if (current is ClientRequestException) {
                    return current.response.status.value
                }
                if (current is HttpStatusException) {
                    return current.statusCode
                }
                current = current.cause
            }
            return null
        }

        internal fun Throwable.isTransportError(): Boolean {
            var current: Throwable? = this
            while (current != null) {
                if (current is IOException || current is HttpRequestTimeoutException) return true
                if (current.message?.contains("Request timeout has expired", ignoreCase = true) == true) return true
                current = current.cause
            }
            return false
        }
    }
}

/** Lightweight status-carrying exception for pure JVM unit tests without spinning up Ktor responses. */
// Vibra: optional retryAfterHeader lets JVM tests exercise 429 Retry-After parsing and backoff deterministically.
class HttpStatusException(
    val statusCode: Int,
    message: String = "HTTP $statusCode",
    val retryAfterHeader: String? = null,
) : Exception(message)
