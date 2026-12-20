/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */
package moe.rukamori.archivetune.morideobfuscator.youtubei

import android.os.Process
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal enum class PlayerRefreshOutcome {
    SKIPPED_TTL_FRESH,
    UP_TO_DATE,
    PROMOTED_FROM_DISK,
    EXTRACTED,
}

/**
 * Coordinates thread priority of a running isolated extraction job so a foreground Play
 * joining a background extraction can safely boost it to normal priority without racing
 * thread exit or throwing on restrictive kernels.
 */
internal class ExtractionPrioritySignal(
    initialForeground: Boolean,
    private val applyCurrentThreadPriority: (Int) -> Unit = { priority ->
        runCatching { Process.setThreadPriority(priority) }
    },
    private val applyThreadPriorityByTid: (Int, Int) -> Unit = { tid, priority ->
        runCatching { Process.setThreadPriority(tid, priority) }
    },
) {
    private val lock = Any()
    private var foregroundRequested = initialForeground
    private var attachedTid = 0

    fun attachCurrentThread(tid: Int) {
        val targetPriority =
            synchronized(lock) {
                attachedTid = tid
                if (foregroundRequested) PRIORITY_FOREGROUND else PRIORITY_BACKGROUND
            }
        runCatching { applyCurrentThreadPriority(targetPriority) }
    }

    fun detachCurrentThread() {
        synchronized(lock) {
            attachedTid = 0
        }
        runCatching { applyCurrentThreadPriority(PRIORITY_FOREGROUND) }
    }

    fun boostToForeground(): Boolean {
        val tidToBoost =
            synchronized(lock) {
                val alreadyBoosted = foregroundRequested
                foregroundRequested = true
                if (alreadyBoosted) 0 else attachedTid
            }
        if (tidToBoost > 0) {
            runCatching { applyThreadPriorityByTid(tidToBoost, PRIORITY_FOREGROUND) }
        }
        return true
    }

    fun isForegroundRequested(): Boolean = synchronized(lock) { foregroundRequested }

    fun attachedTidForTesting(): Int = synchronized(lock) { attachedTid }

    internal companion object {
        const val PRIORITY_BACKGROUND = 10 // Process.THREAD_PRIORITY_BACKGROUND
        const val PRIORITY_FOREGROUND = 0 // Process.THREAD_PRIORITY_DEFAULT
    }
}

/**
 * Coordinates Stale-While-Revalidate silent player refreshes, 6-hour persisted TTL checks,
 * 403 stale-player verification (with short cooldown), single-flight deduplication across
 * background and critical-path callers, and lock-free hot-swap notifications to Primary.
 */
internal class YoutubeiPlayerRefreshCoordinator(
    private val diskCache: YoutubeiDiskCache,
    private val fetchRemotePlayerId: suspend () -> String,
    private val extractPlayer: suspend (playerId: String, prioritySignal: ExtractionPrioritySignal) -> Unit,
    private val onPlayerReady: (playerId: String) -> Unit,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val staleCheckCooldownMs: Long = DEFAULT_STALE_CHECK_COOLDOWN_MS,
    private val diagnostics: (String) -> Unit = {},
) {
    private class InFlightExtraction(
        val playerId: String,
        val deferred: CompletableDeferred<String>,
        val prioritySignal: ExtractionPrioritySignal,
    )

    private val lock = Any()
    private val inFlightExtractions = LinkedHashMap<String, InFlightExtraction>()
    private var inFlightRemoteIdFetch: CompletableDeferred<String>? = null
    private var lastConfirmedFreshPlayerId: String? = null
    private var lastConfirmedFreshAtMs: Long = 0L

    /**
     * Triggered from deferred app startup. Respects the persisted 6-hour TTL whenever the disk
     * cache already contains at least one valid player. Never launches QuickJS when the remote
     * `playerId` matches the cached player.
     */
    suspend fun refreshInBackgroundIfNeeded(): PlayerRefreshOutcome {
        if (!diskCache.shouldPerformSilentCheck(clock())) {
            diagnostics("Silent player refresh skipped (TTL fresh)")
            return PlayerRefreshOutcome.SKIPPED_TTL_FRESH
        }
        val remotePlayerId = fetchRemotePlayerIdSingleFlight()
        val latestCached = diskCache.latestValidPlayerId()
        if (remotePlayerId == latestCached) {
            recordFreshConfirmation(remotePlayerId)
            diskCache.recordRemoteCheckSuccess(clock())
            onPlayerReady(remotePlayerId)
            diagnostics("Silent player refresh up-to-date playerId=$remotePlayerId")
            return PlayerRefreshOutcome.UP_TO_DATE
        }
        if (diskCache.hasValidPlayer(remotePlayerId)) {
            diskCache.promoteValidPlayer(remotePlayerId, clock())
            recordFreshConfirmation(remotePlayerId)
            onPlayerReady(remotePlayerId)
            diagnostics("Silent player refresh promoted existing cached playerId=$remotePlayerId")
            return PlayerRefreshOutcome.PROMOTED_FROM_DISK
        }
        awaitOrStartExtraction(playerId = remotePlayerId, foreground = false)
        return PlayerRefreshOutcome.EXTRACTED
    }

    /**
     * Critical-path synchronous fallback, invoked ONLY when:
     * (a) [YoutubeiDiskCache] is completely empty (`invalidatedPlayerId == null`), or
     * (b) decipher failed with a stale/broken cached player (`invalidatedPlayerId != null`).
     *
     * Joins and boosts any matching in-flight isolated extraction instead of parsing `base.js` twice.
     */
    suspend fun ensureFreshPlayerForCriticalPath(invalidatedPlayerId: String? = null): String {
        val invalidated = invalidatedPlayerId?.trim()?.takeIf { it.isNotEmpty() }
        if (invalidated != null) {
            clearFreshConfirmation(invalidated)
            diskCache.markInvalid(invalidated)
            val remotePlayerId = fetchRemotePlayerIdSingleFlight()
            if (remotePlayerId != invalidated && diskCache.hasValidPlayer(remotePlayerId)) {
                diskCache.promoteValidPlayer(remotePlayerId, clock())
                recordFreshConfirmation(remotePlayerId)
                onPlayerReady(remotePlayerId)
                return remotePlayerId
            }
            return awaitOrStartExtraction(playerId = remotePlayerId, foreground = true)
        }

        // Cache-empty path: if a background isolated refresh is already extracting a player,
        // attach to it and boost priority instead of running a redundant /iframe_api + AST parse.
        findAnyInFlightExtraction()?.let { existing ->
            existing.prioritySignal.boostToForeground()
            diagnostics("Critical path joined in-flight extraction playerId=${existing.playerId}")
            return existing.deferred.await()
        }

        diskCache.latestValidPlayerId()?.let { alreadyReady ->
            onPlayerReady(alreadyReady)
            return alreadyReady
        }

        val remotePlayerId = fetchRemotePlayerIdSingleFlight()
        if (diskCache.hasValidPlayer(remotePlayerId)) {
            diskCache.promoteValidPlayer(remotePlayerId, clock())
            recordFreshConfirmation(remotePlayerId)
            onPlayerReady(remotePlayerId)
            return remotePlayerId
        }
        return awaitOrStartExtraction(playerId = remotePlayerId, foreground = true)
    }

    /**
     * Checks whether a stream HTTP 403 was caused by a rotated remote `playerId`.
     * Uses a short cooldown when [failedPlayerId] was just confirmed current to avoid
     * hammering `/iframe_api` on PoToken/IP 403s.
     *
     * @return `true` if [failedPlayerId] was stale and a newer player is now ready on disk.
     */
    suspend fun refreshPlayerIfStale(failedPlayerId: String): Boolean {
        val normalizedFailed = failedPlayerId.trim()
        if (normalizedFailed.isEmpty()) return false
        if (isWithinFreshCooldown(normalizedFailed)) {
            diagnostics("Stale player check skipped (cooldown active for playerId=$normalizedFailed)")
            return false
        }
        val remotePlayerId = fetchRemotePlayerIdSingleFlight()
        if (remotePlayerId == normalizedFailed) {
            recordFreshConfirmation(normalizedFailed)
            diskCache.recordRemoteCheckSuccess(clock())
            diagnostics("Stale player check confirmed current playerId=$normalizedFailed")
            return false
        }
        clearFreshConfirmation(normalizedFailed)
        diskCache.markInvalid(normalizedFailed)
        if (diskCache.hasValidPlayer(remotePlayerId)) {
            diskCache.promoteValidPlayer(remotePlayerId, clock())
            recordFreshConfirmation(remotePlayerId)
            onPlayerReady(remotePlayerId)
            diagnostics("Stale player $normalizedFailed replaced from cache with playerId=$remotePlayerId")
            return true
        }
        awaitOrStartExtraction(playerId = remotePlayerId, foreground = true)
        return true
    }

    private suspend fun fetchRemotePlayerIdSingleFlight(): String {
        val (deferred, isOwner) =
            synchronized(lock) {
                val existing = inFlightRemoteIdFetch
                if (existing != null && !existing.isCompleted) {
                    existing to false
                } else {
                    val created = CompletableDeferred<String>()
                    inFlightRemoteIdFetch = created
                    created to true
                }
            }
        if (isOwner) {
            scope.launch {
                try {
                    deferred.complete(fetchRemotePlayerId())
                } catch (throwable: Throwable) {
                    deferred.completeExceptionally(throwable)
                } finally {
                    synchronized(lock) {
                        if (inFlightRemoteIdFetch === deferred) {
                            inFlightRemoteIdFetch = null
                        }
                    }
                }
            }
        }
        return deferred.await()
    }

    private suspend fun awaitOrStartExtraction(
        playerId: String,
        foreground: Boolean,
    ): String {
        val (entry, isOwner) =
            synchronized(lock) {
                val existing = inFlightExtractions[playerId]
                if (existing != null && !existing.deferred.isCompleted) {
                    existing to false
                } else {
                    val created =
                        InFlightExtraction(
                            playerId = playerId,
                            deferred = CompletableDeferred(),
                            prioritySignal = ExtractionPrioritySignal(initialForeground = foreground),
                        )
                    inFlightExtractions[playerId] = created
                    created to true
                }
            }

        if (!isOwner) {
            if (foreground) {
                entry.prioritySignal.boostToForeground()
            }
            diagnostics("Single-flight joined extraction playerId=$playerId foreground=$foreground")
            return entry.deferred.await()
        }

        scope.launch {
            try {
                extractPlayer(playerId, entry.prioritySignal)
                // Always register/promote explicitly into the manifest after validation/extraction.
                // This also migrates pre-existing cache entries that extractAndCachePlayer reused
                // from disk without rewriting.
                if (!diskCache.hasRawEntry(playerId)) {
                    throw YoutubeiException(
                        kind = YoutubeiFailureKind.DECIPHER,
                        message = "Extracted player $playerId was not written to disk cache",
                    )
                }
                val registered = diskCache.promoteValidPlayer(playerId, clock())
                if (!registered) {
                    throw YoutubeiException(
                        kind = YoutubeiFailureKind.DECIPHER,
                        message = "Failed to register extracted player $playerId in disk cache manifest",
                    )
                }
                recordFreshConfirmation(playerId)
                onPlayerReady(playerId)
                entry.deferred.complete(playerId)
            } catch (throwable: Throwable) {
                entry.deferred.completeExceptionally(throwable)
            } finally {
                synchronized(lock) {
                    if (inFlightExtractions[playerId] === entry) {
                        inFlightExtractions.remove(playerId)
                    }
                }
            }
        }

        return entry.deferred.await()
    }

    private fun findAnyInFlightExtraction(): InFlightExtraction? =
        synchronized(lock) {
            inFlightExtractions.values.firstOrNull { !it.deferred.isCompleted }
        }

    private fun isWithinFreshCooldown(playerId: String): Boolean {
        val now = clock()
        return synchronized(lock) {
            lastConfirmedFreshPlayerId == playerId &&
                lastConfirmedFreshAtMs > 0L &&
                now >= lastConfirmedFreshAtMs &&
                (now - lastConfirmedFreshAtMs) < staleCheckCooldownMs
        }
    }

    private fun recordFreshConfirmation(playerId: String) {
        val now = clock()
        synchronized(lock) {
            lastConfirmedFreshPlayerId = playerId
            lastConfirmedFreshAtMs = now
        }
    }

    private fun clearFreshConfirmation(playerId: String) {
        synchronized(lock) {
            if (lastConfirmedFreshPlayerId == playerId) {
                lastConfirmedFreshPlayerId = null
                lastConfirmedFreshAtMs = 0L
            }
        }
    }

    internal companion object {
        const val DEFAULT_STALE_CHECK_COOLDOWN_MS = 60_000L
    }
}
