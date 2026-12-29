/*
 * Vibra (2026) — pre-delivery >1 MiB stream probe policy, 10-minute client exclusion tracker
 * with starvation safety valve, and race-free ~1.5s foreground anonymous hedge coordinator.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.playback

import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.utils.StreamClientUtils
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class StreamProbeResult(
    val httpStatus: Int?,
    val hasReadableBytes: Boolean,
)

/**
 * Pure, JVM-testable pre-delivery ranged probe policy beyond the 1 MiB YouTube enforcement
 * boundary (`1_048_576` bytes). Handles unknown `contentLength <= 0L` with a single 416 fallback
 * to `bytes=0-1023`, rejects empty bodies, and extracts explicit client keys without falling back
 * to `ANDROID_VR` when `c=` is absent.
 */
internal object StreamProbePolicy {
    const val ONE_MIB_BYTES: Long = 1_048_576L
    const val SHORT_PROBE_MAX_LAST_BYTE: Long = 1_023L

    fun initialProbeRange(contentLength: Long): LongRange =
        if (contentLength in 1L..ONE_MIB_BYTES) {
            0L..minOf(SHORT_PROBE_MAX_LAST_BYTE, contentLength - 1L)
        } else {
            ONE_MIB_BYTES..ONE_MIB_BYTES
        }

    fun fallbackRangeAfter416(
        contentLength: Long,
        attemptedRange: LongRange,
    ): LongRange? =
        if (contentLength <= 0L && attemptedRange.first >= ONE_MIB_BYTES) {
            0L..SHORT_PROBE_MAX_LAST_BYTE
        } else {
            null
        }

    fun rangeHeaderValue(byteRange: LongRange): String = "bytes=${byteRange.first}-${byteRange.last}"

    /**
     * Returns the normalized client key ONLY when the stream URL explicitly carries a `c=` query
     * parameter, preventing [StreamClientUtils.resolveRequestProfile] from falsely attributing
     * non-parameterized URLs to its default `ANDROID_VR` client.
     */
    fun extractExplicitClientKey(url: String): String? {
        val parsed = url.toHttpUrlOrNull() ?: return null
        val clientParam = parsed.queryParameter("c")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val clientVersion = parsed.queryParameter("cver")?.trim()?.takeIf { it.isNotEmpty() }
        return StreamClientUtils
            .resolveRequestProfile(clientParam = clientParam, clientVersion = clientVersion)
            .clientKey
            .takeIf { it.isNotEmpty() }
    }

    suspend fun probe(
        contentLength: Long,
        executeProbe: suspend (LongRange) -> StreamProbeResult,
    ) {
        val initialRange = initialProbeRange(contentLength)
        val firstResult = runProbeStep(initialRange, executeProbe)
        if (firstResult.httpStatus == HTTP_RANGE_NOT_SATISFIABLE) {
            val fallbackRange = fallbackRangeAfter416(contentLength, initialRange)
            if (fallbackRange != null) {
                val secondResult = runProbeStep(fallbackRange, executeProbe)
                validateProbeResult(secondResult)
                return
            }
        }
        validateProbeResult(firstResult)
    }

    private suspend fun runProbeStep(
        byteRange: LongRange,
        executeProbe: suspend (LongRange) -> StreamProbeResult,
    ): StreamProbeResult =
        try {
            executeProbe(byteRange)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (rejected: NativeStreamRejectedException) {
            throw rejected
        } catch (_: IOException) {
            throw NativeStreamRejectedException(null)
        }

    private fun validateProbeResult(result: StreamProbeResult) {
        val status = result.httpStatus
        if (status == null || status !in 200..299 || !result.hasReadableBytes) {
            throw NativeStreamRejectedException(status)
        }
    }

    private const val HTTP_RANGE_NOT_SATISFIABLE = 416
}

/**
 * Pure, JVM-testable 10-minute temporary exclusion tracker for rejected InnerTube stream clients.
 *
 * - Records per-video exclusions for retryable HTTP rejections (`403`, `404`, `410`, `416`) and
 *   explicit non-HTTP rejections (`null`).
 * - Records global client exclusions (scoped by `authFingerprint`) on `403` so subsequent tracks
 *   skip a currently blocked client immediately.
 * - Includes a starvation safety valve: if global exclusions alone would leave zero eligible
 *   clients for a *different* video, falls back to per-video-only filtering.
 */
internal class StreamClientExclusionTracker(
    private val backoffMs: Long = DEFAULT_BACKOFF_MS,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val perVideoBlockedUntil = ConcurrentHashMap<String, Long>()
    private val globalBlockedUntil = ConcurrentHashMap<String, Long>()

    fun markFailed(
        videoId: String,
        clientKey: String?,
        httpStatusCode: Int?,
        authFingerprint: String,
    ): Boolean {
        if (httpStatusCode != null && httpStatusCode !in RETRYABLE_STREAM_RESPONSE_CODES) return false
        val normalizedClientKey = StreamClientUtils.normalizeClientKey(clientKey)
        if (normalizedClientKey.isEmpty()) return false
        val expiresAt = nowMs() + backoffMs
        perVideoBlockedUntil[buildPerVideoKey(videoId, normalizedClientKey, authFingerprint)] = expiresAt
        if (httpStatusCode == HTTP_FORBIDDEN) {
            globalBlockedUntil[buildGlobalKey(normalizedClientKey, authFingerprint)] = expiresAt
        }
        return true
    }

    fun isPerVideoBlocked(
        videoId: String,
        clientKey: String?,
        authFingerprint: String,
    ): Boolean {
        val normalizedClientKey = StreamClientUtils.normalizeClientKey(clientKey)
        if (normalizedClientKey.isEmpty()) return false
        val key = buildPerVideoKey(videoId, normalizedClientKey, authFingerprint)
        return isActiveLock(perVideoBlockedUntil, key)
    }

    fun isGloballyBlocked(
        clientKey: String?,
        authFingerprint: String,
    ): Boolean {
        val normalizedClientKey = StreamClientUtils.normalizeClientKey(clientKey)
        if (normalizedClientKey.isEmpty()) return false
        val key = buildGlobalKey(normalizedClientKey, authFingerprint)
        return isActiveLock(globalBlockedUntil, key)
    }

    fun isBlocked(
        videoId: String,
        clientKey: String?,
        authFingerprint: String,
    ): Boolean =
        isPerVideoBlocked(videoId, clientKey, authFingerprint) ||
            isGloballyBlocked(clientKey, authFingerprint)

    fun <T> filterEligible(
        videoId: String,
        authFingerprint: String,
        clients: List<T>,
        clientKeyOf: (T) -> String,
        onBlocked: (T) -> Unit = {},
    ): List<T> {
        val notPerVideoBlocked = ArrayList<T>(clients.size)
        val perVideoBlocked = ArrayList<T>()
        for (client in clients) {
            if (isPerVideoBlocked(videoId, clientKeyOf(client), authFingerprint)) {
                perVideoBlocked += client
            } else {
                notPerVideoBlocked += client
            }
        }

        val eligible = ArrayList<T>(notPerVideoBlocked.size)
        val globallyBlockedOnly = ArrayList<T>()
        for (client in notPerVideoBlocked) {
            if (isGloballyBlocked(clientKeyOf(client), authFingerprint)) {
                globallyBlockedOnly += client
            } else {
                eligible += client
            }
        }

        if (eligible.isNotEmpty()) {
            perVideoBlocked.forEach(onBlocked)
            globallyBlockedOnly.forEach(onBlocked)
            return eligible
        }

        // Safety valve: if global 403 bans would starve a different video completely, keep
        // clients that have not failed for this specific video.
        perVideoBlocked.forEach(onBlocked)
        return notPerVideoBlocked
    }

    fun clear() {
        perVideoBlockedUntil.clear()
        globalBlockedUntil.clear()
    }

    internal fun buildPerVideoKey(
        videoId: String,
        clientKey: String,
        authFingerprint: String,
    ): String = "$authFingerprint:$videoId:${StreamClientUtils.normalizeClientKey(clientKey)}"

    internal fun buildGlobalKey(
        clientKey: String,
        authFingerprint: String,
    ): String = "$authFingerprint:${StreamClientUtils.normalizeClientKey(clientKey)}"

    private fun isActiveLock(
        map: ConcurrentHashMap<String, Long>,
        key: String,
    ): Boolean {
        val until = map[key] ?: return false
        if (until <= nowMs()) {
            map.remove(key, until)
            return false
        }
        return true
    }

    companion object {
        const val DEFAULT_BACKOFF_MS: Long = 10 * 60 * 1000L
        val RETRYABLE_STREAM_RESPONSE_CODES = setOf(403, 404, 410, 416)
        private const val HTTP_FORBIDDEN = 403
    }
}

/**
 * Pure, race-free foreground hedge coordinator: launches [hedge] after [hedgeDelayMs] if [primary]
 * has not yet finished, cancels the losing branch immediately once a winner succeeds, never waits
 * on the hedge timer when [primary] fails fast, and never aborts [primary] when [hedge] fails.
 */
internal object StreamResolutionHedge {
    const val DEFAULT_HEDGE_DELAY_MS: Long = 1_500L
    const val COLD_START_HEDGE_DELAY_MS: Long = 400L

    private sealed interface BranchOutcome<out T> {
        data class Success<T>(val value: T, val fromHedge: Boolean) : BranchOutcome<T>

        data class Failure(val error: Throwable, val fromHedge: Boolean) : BranchOutcome<Nothing>
    }

    suspend fun <T> raceWithHedge(
        hedgeDelayMs: Long = DEFAULT_HEDGE_DELAY_MS,
        enableHedge: Boolean = true,
        primary: suspend () -> T,
        hedge: suspend () -> T,
        onHedgeTriggered: () -> Unit = {},
        onHedgeWon: () -> Unit = {},
        onHedgeFailed: (Throwable) -> Unit = {},
    ): T {
        if (!enableHedge || hedgeDelayMs < 0L) return primary()

        return coroutineScope {
            val outcomes = Channel<BranchOutcome<T>>(capacity = 2)
            val hedgeStarted = AtomicBoolean(false)

            val primaryJob =
                launch {
                    try {
                        outcomes.trySend(BranchOutcome.Success(primary(), fromHedge = false))
                    } catch (cancellation: CancellationException) {
                        if (coroutineContext.isActive) {
                            outcomes.trySend(BranchOutcome.Failure(cancellation, fromHedge = false))
                        } else {
                            throw cancellation
                        }
                    } catch (failure: Throwable) {
                        outcomes.trySend(BranchOutcome.Failure(failure, fromHedge = false))
                    }
                }

            val hedgeJob =
                launch {
                    delay(hedgeDelayMs)
                    if (!hedgeStarted.compareAndSet(false, true)) return@launch
                    onHedgeTriggered()
                    try {
                        outcomes.trySend(BranchOutcome.Success(hedge(), fromHedge = true))
                    } catch (cancellation: CancellationException) {
                        if (coroutineContext.isActive) {
                            onHedgeFailed(cancellation)
                            outcomes.trySend(BranchOutcome.Failure(cancellation, fromHedge = true))
                        } else {
                            throw cancellation
                        }
                    } catch (failure: Throwable) {
                        onHedgeFailed(failure)
                        outcomes.trySend(BranchOutcome.Failure(failure, fromHedge = true))
                    }
                }

            try {
                when (val first = outcomes.receive()) {
                    is BranchOutcome.Success -> {
                        if (first.fromHedge) {
                            onHedgeWon()
                            primaryJob.cancel()
                        } else {
                            hedgeJob.cancel()
                        }
                        first.value
                    }

                    is BranchOutcome.Failure -> {
                        if (!first.fromHedge) {
                            val isNonTimeoutCancellation =
                                first.error is CancellationException && first.error !is TimeoutCancellationException
                            if (isNonTimeoutCancellation || hedgeStarted.compareAndSet(false, true)) {
                                hedgeJob.cancel()
                                throw first.error
                            }
                            when (val second = outcomes.receive()) {
                                is BranchOutcome.Success -> {
                                    onHedgeWon()
                                    second.value
                                }
                                is BranchOutcome.Failure -> {
                                    if (second.error !== first.error) {
                                        first.error.addSuppressed(second.error)
                                    }
                                    throw first.error
                                }
                            }
                        } else {
                            when (val second = outcomes.receive()) {
                                is BranchOutcome.Success -> second.value
                                is BranchOutcome.Failure -> {
                                    if (first.error !== second.error) {
                                        second.error.addSuppressed(first.error)
                                    }
                                    throw second.error
                                }
                            }
                        }
                    }
                }
            } finally {
                primaryJob.cancel()
                hedgeJob.cancel()
                outcomes.close()
            }
        }
    }
}
