/*
 * Vibra (2026) — deterministic, deadlock-free coordinator for BotGuard PO token minting.
 * Enforces strict timeouts, NonCancellable teardown, render-process-gone recovery, and failure cooldown.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package moe.rukamori.archivetune.utils.potoken

import java.net.ConnectException
import java.net.SocketTimeoutException
import java.util.LinkedHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Minimal engine handle decoupled from Android [android.webkit.WebView] so timeout, cancellation,
 * lock release, cooldown, and render-process-gone recovery are 100% JVM-testable.
 */
internal interface BotGuardEngineHandle {
    val isExpired: Boolean

    suspend fun mint(identifier: String): String

    suspend fun close()
}

internal data class BotGuardSessionContext<N>(
    val network: N,
    val cookie: String?,
)

/**
 * Serializes access to the BotGuard engine with strict upper bounds on both lock acquisition and
 * per-mint execution. Guarantees that no timeout, caller cancellation, or renderer crash can leave
 * the [Mutex] locked or a frozen engine cached for subsequent callers.
 */
internal class BotGuardMintCoordinator<N>(
    private val coldStartTimeoutMs: Long = DEFAULT_COLD_START_TIMEOUT_MS,
    private val warmTimeoutMs: Long = DEFAULT_WARM_TIMEOUT_MS,
    private val lockWaitTimeoutMs: Long = DEFAULT_LOCK_WAIT_TIMEOUT_MS,
    private val failureCooldownMs: Long = DEFAULT_FAILURE_COOLDOWN_MS,
    private val playerTokenCacheSize: Int = DEFAULT_PLAYER_TOKEN_CACHE_SIZE,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val currentSessionContext: () -> BotGuardSessionContext<N>,
    private val createEngine: suspend () -> BotGuardEngineHandle,
    private val logWarn: (String) -> Unit = {},
    private val logDebug: (String) -> Unit = {},
) {
    private val mutex = Mutex()

    @Volatile
    var permanentlyBroken: Boolean = false
        private set

    private val cooldownUntilMs = AtomicLong(0L)

    @Volatile
    private var engine: BotGuardEngineHandle? = null
    private var engineSessionId: String? = null
    @Volatile
    private var engineNetwork: N? = null
    private var engineCookie: String? = null
    private var cachedSessionToken: String? = null
    @Volatile
    private var engineReady: Boolean = false
    private var engineGeneration: Long = 0L

    private val playerTokenCache: LinkedHashMap<String, String> =
        object : LinkedHashMap<String, String>(0, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>): Boolean =
                size > playerTokenCacheSize
        }

    fun remainingCooldownMs(): Long {
        val remaining = cooldownUntilMs.get() - nowMs()
        return if (remaining > 0L) remaining else 0L
    }

    fun isInCooldown(): Boolean = remainingCooldownMs() > 0L

    // Vibra: lock-free warm check so foreground stream resolution can accelerate the anonymous hedge on cold start.
    fun isEngineWarm(): Boolean {
        val activeEngine = engine ?: return false
        return engineReady &&
            !activeEngine.isExpired &&
            !permanentlyBroken &&
            !isInCooldown() &&
            engineNetwork == currentSessionContext().network
    }

    suspend fun mintRequired(
        videoId: String,
        sessionId: String,
        maximumWaitMillis: Long? = null,
    ): PoTokenResult {
        if (permanentlyBroken) {
            throw BrokenWebViewException("Token generation requires a usable system WebView")
        }
        require(videoId.isNotBlank() && sessionId.isNotBlank())

        val cooldownRemaining = remainingCooldownMs()
        if (cooldownRemaining > 0L) {
            logWarn("cooldown active (${cooldownRemaining}ms remaining); skipping BotGuard mint")
            throw BotGuardCooldownException(cooldownRemaining)
        }

        val effectiveWaitBudget =
            maximumWaitMillis?.coerceAtMost(lockWaitTimeoutMs) ?: lockWaitTimeoutMs
        if (effectiveWaitBudget <= 0L) {
            throw SocketTimeoutException("BotGuard wait budget exhausted")
        }

        val deadline = nowMs() + effectiveWaitBudget
        val acquired =
            withTimeoutOrNull(effectiveWaitBudget) {
                mutex.lock()
                true
            } ?: false
        if (!acquired) {
            if (maximumWaitMillis == null) {
                enterCooldown("lock_timeout")
            }
            logWarn("timeout waiting ${effectiveWaitBudget}ms for BotGuard lock; falling back")
            throw SocketTimeoutException("Timed out waiting ${effectiveWaitBudget}ms for BotGuard engine lock")
        }

        try {
            if (permanentlyBroken) {
                throw BrokenWebViewException("Token generation requires a usable system WebView")
            }
            val innerCooldown = remainingCooldownMs()
            if (innerCooldown > 0L) {
                logWarn("cooldown active after lock acquisition (${innerCooldown}ms remaining)")
                throw BotGuardCooldownException(innerCooldown)
            }
            val remainingBudget =
                if (maximumWaitMillis != null) {
                    (deadline - nowMs()).coerceAtLeast(1L)
                } else {
                    null
                }
            return mintOrThrowLocked(
                videoId = videoId,
                sessionId = sessionId,
                maximumOperationMillis = remainingBudget,
            )
        } finally {
            mutex.unlock()
        }
    }

    suspend fun mintOptional(
        videoId: String,
        sessionId: String,
        maximumWaitMillis: Long? = null,
    ): PoTokenResult? {
        if (permanentlyBroken || videoId.isBlank() || sessionId.isBlank()) return null
        if (isInCooldown()) return null
        return try {
            mintRequired(
                videoId = videoId,
                sessionId = sessionId,
                maximumWaitMillis = maximumWaitMillis,
            )
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Exception) {
            logWarn("optional mint failed (${failure.javaClass.simpleName}): ${failure.message.orEmpty()}")
            null
        }
    }

    /**
     * Called when Android reports [android.webkit.WebViewClient.onRenderProcessGone].
     * Enters failure cooldown immediately and tears down the dead engine without deadlocking callers.
     */
    suspend fun onRenderProcessGone(
        deadEngine: BotGuardEngineHandle,
        didCrash: Boolean,
    ) {
        enterCooldown("renderProcessGone(didCrash=$didCrash)")
        logWarn("renderProcessGone didCrash=$didCrash; marking WebView dirty and entering cooldown")
        withContext(NonCancellable) {
            if (mutex.tryLock()) {
                try {
                    if (engine === deadEngine) {
                        destroyEngineLocked()
                    }
                } finally {
                    mutex.unlock()
                }
            }
            runCatching { deadEngine.close() }
        }
    }

    suspend fun onAppBackgrounded() {
        withContext(NonCancellable) {
            val acquired =
                withTimeoutOrNull(BACKGROUND_LOCK_TIMEOUT_MS) {
                    mutex.lock()
                    true
                } ?: false
            if (!acquired) {
                logWarn("onAppBackgrounded skipped engine release because mint is actively running")
                return@withContext
            }
            try {
                if (engine != null) {
                    logDebug("Releasing engine (app backgrounded)")
                    destroyEngineLocked()
                }
            } finally {
                mutex.unlock()
            }
        }
    }

    suspend fun invalidateVideo(videoId: String) {
        mutex.withLock {
            playerTokenCache.remove(videoId)
        }
    }

    suspend fun preWarmEngine(): Boolean {
        if (permanentlyBroken || isInCooldown()) return false
        return mutex.withLock {
            if (permanentlyBroken || isInCooldown()) return@withLock false
            if (isEngineAliveForCurrentNetwork()) return@withLock true
            destroyEngineLocked()
            playerTokenCache.clear()
            val sessionContext = currentSessionContext()
            try {
                val newEngine =
                    withTimeoutOrNull(coldStartTimeoutMs) {
                        createEngine()
                    }
                if (newEngine == null) {
                    logWarn("BotGuard preWarm timed out after ${coldStartTimeoutMs}ms")
                    resetEngineAfterFailureLocked()
                    return@withLock false
                }
                if (currentSessionContext().network != sessionContext.network) {
                    withContext(NonCancellable) {
                        runCatching { newEngine.close() }
                    }
                    return@withLock false
                }
                engine = newEngine
                engineSessionId = null
                engineNetwork = sessionContext.network
                engineCookie = null
                cachedSessionToken = null
                engineReady = true
                engineGeneration += 1
                logDebug("BotGuard preWarm ready (generation=$engineGeneration)")
                true
            } catch (cancellation: CancellationException) {
                resetEngineAfterFailureLocked()
                throw cancellation
            } catch (failure: BrokenWebViewException) {
                permanentlyBroken = true
                resetEngineAfterFailureLocked()
                logWarn("BotGuard preWarm failed (BrokenWebView): ${failure.message.orEmpty()}")
                false
            } catch (failure: Exception) {
                resetEngineAfterFailureLocked()
                logWarn("BotGuard preWarm failed (${failure.javaClass.simpleName}): ${failure.message.orEmpty()}")
                false
            }
        }
    }

    suspend fun invalidateTokensForAuthChange() {
        withContext(NonCancellable) {
            cooldownUntilMs.set(0L)
            mutex.withLock {
                playerTokenCache.clear()
                engineSessionId = null
                engineCookie = null
                cachedSessionToken = null
                val activeEngine = engine
                if (activeEngine != null && (activeEngine.isExpired || engineNetwork != currentSessionContext().network)) {
                    destroyEngineLocked()
                }
            }
        }
    }

    suspend fun invalidateAll() {
        withContext(NonCancellable) {
            cooldownUntilMs.set(0L)
            mutex.withLock {
                playerTokenCache.clear()
                destroyEngineLocked()
            }
        }
    }

    suspend fun discardMinter(generation: Long) {
        withContext(NonCancellable) {
            mutex.withLock {
                if (engine == null || engineGeneration != generation) return@withLock
                logWarn("Discarding token generator $generation after YouTube rejected its playback tokens")
                playerTokenCache.clear()
                destroyEngineLocked()
            }
        }
    }

    fun clearCooldown() {
        cooldownUntilMs.set(0L)
    }

    private suspend fun mintOrThrowLocked(
        videoId: String,
        sessionId: String,
        maximumOperationMillis: Long?,
    ): PoTokenResult {
        if (isEngineReadyForSession(sessionId)) {
            val cachedPlayer = playerTokenCache[videoId]
            val sessionToken = cachedSessionToken
            if (cachedPlayer != null && sessionToken != null) {
                logDebug("Cache hit for $videoId")
                return PoTokenResult(
                    playerToken = cachedPlayer,
                    sessionToken = sessionToken,
                    minterGeneration = engineGeneration,
                )
            }
        }

        val defaultTimeout = if (isEngineAliveForCurrentNetwork()) warmTimeoutMs else coldStartTimeoutMs
        val timeout =
            maximumOperationMillis?.let { minOf(defaultTimeout, it) }
                ?: defaultTimeout

        return try {
            val result =
                withTimeoutOrNull(timeout) {
                    mintInternalLocked(
                        videoId = videoId,
                        sessionId = sessionId,
                    )
                }
            if (result == null) {
                enterCooldown("timeout(${timeout}ms)")
                logWarn("timeout after ${timeout}ms while minting PO token; resetting engine and entering cooldown")
                resetEngineAfterFailureLocked()
                throw SocketTimeoutException("Playback token generation timed out after ${timeout}ms")
            }
            playerTokenCache[videoId] = result.playerToken
            cooldownUntilMs.set(0L)
            result
        } catch (cancellation: CancellationException) {
            // Caller cancelled while an engine bootstrap or mint was in flight: tear down the
            // potentially stuck WebView under NonCancellable so the next caller starts clean.
            resetEngineAfterFailureLocked()
            throw cancellation
        } catch (timeoutError: SocketTimeoutException) {
            throw timeoutError
        } catch (failure: Exception) {
            if (failure is BrokenWebViewException) {
                permanentlyBroken = true
            } else {
                enterCooldown(failure.javaClass.simpleName)
            }
            resetEngineAfterFailureLocked()
            throw failure
        }
    }

    private suspend fun mintInternalLocked(
        videoId: String,
        sessionId: String,
    ): PoTokenResult {
        val (eng, sessionTok) = getOrCreateEngineLocked(sessionId)
        val playerTok = eng.mint(videoId)
        if (!isEngineReadyForSession(sessionId)) {
            throw ConnectException("Playback network or account changed during token generation")
        }
        return PoTokenResult(
            playerToken = playerTok,
            sessionToken = sessionTok,
            minterGeneration = engineGeneration,
        )
    }

    private suspend fun getOrCreateEngineLocked(sessionId: String): Pair<BotGuardEngineHandle, String> {
        val sessionContext = currentSessionContext()
        val activeEngine = engine
        val needsNewEngine =
            activeEngine == null ||
                !engineReady ||
                activeEngine.isExpired ||
                engineNetwork != sessionContext.network
        if (needsNewEngine) {
            destroyEngineLocked()
            playerTokenCache.clear()

            val newEngine = createEngine()
            val newSessionToken =
                try {
                    newEngine.mint(sessionId)
                } catch (error: Throwable) {
                    withContext(NonCancellable) {
                        runCatching { newEngine.close() }
                    }
                    throw error
                }
            engine = newEngine
            engineSessionId = sessionId
            engineNetwork = sessionContext.network
            engineCookie = sessionContext.cookie
            cachedSessionToken = newSessionToken
            engineReady = true
            engineGeneration += 1
        } else if (engineSessionId != sessionId || engineCookie != sessionContext.cookie || cachedSessionToken == null) {
            // Reuse warm WebView + BotGuard minter; only re-mint the session token (~10 ms).
            playerTokenCache.clear()
            val newSessionToken = activeEngine.mint(sessionId)
            engineSessionId = sessionId
            engineCookie = sessionContext.cookie
            cachedSessionToken = newSessionToken
        }
        return Pair(
            requireNotNull(engine),
            requireNotNull(cachedSessionToken),
        )
    }

    private fun isEngineAliveForCurrentNetwork(): Boolean {
        val activeEngine = engine ?: return false
        if (!engineReady || activeEngine.isExpired) return false
        return engineNetwork == currentSessionContext().network
    }

    private fun isEngineReadyForSession(sessionId: String): Boolean {
        val activeEngine = engine ?: return false
        if (!engineReady || activeEngine.isExpired) return false
        if (engineSessionId != sessionId || cachedSessionToken == null) return false
        val current = currentSessionContext()
        return engineNetwork == current.network && engineCookie == current.cookie
    }

    private suspend fun resetEngineAfterFailureLocked() {
        withContext(NonCancellable) {
            playerTokenCache.clear()
            destroyEngineLocked()
        }
    }

    private suspend fun destroyEngineLocked() {
        val old = engine
        engine = null
        engineSessionId = null
        engineNetwork = null
        engineCookie = null
        cachedSessionToken = null
        engineReady = false
        if (old != null) {
            runCatching { old.close() }
        }
    }

    private fun enterCooldown(reason: String) {
        if (failureCooldownMs <= 0L) return
        val until = nowMs() + failureCooldownMs
        cooldownUntilMs.accumulateAndGet(until) { prev, next -> maxOf(prev, next) }
        logWarn("BotGuard entered ${failureCooldownMs}ms cooldown (reason=$reason)")
    }

    companion object {
        const val DEFAULT_COLD_START_TIMEOUT_MS = 18_000L
        const val DEFAULT_WARM_TIMEOUT_MS = 5_000L
        const val DEFAULT_LOCK_WAIT_TIMEOUT_MS = 20_000L
        const val DEFAULT_FAILURE_COOLDOWN_MS = 15_000L
        const val DEFAULT_PLAYER_TOKEN_CACHE_SIZE = 200
        private const val BACKGROUND_LOCK_TIMEOUT_MS = 1_500L
    }
}
