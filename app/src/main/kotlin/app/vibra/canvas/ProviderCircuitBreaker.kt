/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.canvas

import java.util.concurrent.ConcurrentHashMap

/**
 * Per-provider circuit breaker preventing degraded, rate-limited (429), auth-rejected (401/403),
 * or timing-out endpoints from stalling every track lookup.
 */
class ProviderCircuitBreaker(
    private val clock: () -> Long = System::currentTimeMillis,
    private val failureThreshold: Int = 2,
    private val baseCooldownMs: Long = 60_000L,
    private val maxCooldownMs: Long = 10L * 60_000L,
    private val rateLimitCooldownMs: Long = 5L * 60_000L,
    private val authCooldownMs: Long = 30L * 60_000L,
) {
    data class ProviderHealth(
        val providerId: String,
        val consecutiveFailures: Int,
        val openUntilMs: Long,
        val lastHttpCode: Int?,
    )

    private class State {
        var consecutiveFailures: Int = 0
        var openUntilMs: Long = 0L
        var lastHttpCode: Int? = null
    }

    private val states = ConcurrentHashMap<String, State>()

    fun isOpen(providerId: String): Boolean {
        val state = states[providerId] ?: return false
        return synchronized(state) { clock() < state.openUntilMs }
    }

    fun recordSuccess(providerId: String) {
        val state = states[providerId] ?: return
        synchronized(state) {
            state.consecutiveFailures = 0
            state.openUntilMs = 0L
            state.lastHttpCode = null
        }
    }

    fun recordFailure(
        providerId: String,
        httpCode: Int? = null,
        retryAfterSec: Long? = null,
    ) {
        val state = states.computeIfAbsent(providerId) { State() }
        val now = clock()
        synchronized(state) {
            state.consecutiveFailures++
            state.lastHttpCode = httpCode
            val cooldownMs =
                when {
                    httpCode == 401 || httpCode == 403 -> authCooldownMs
                    httpCode == 429 -> {
                        val headerMs = retryAfterSec?.coerceIn(10L, 1_800L)?.times(1_000L)
                        headerMs ?: rateLimitCooldownMs
                    }
                    state.consecutiveFailures >= failureThreshold -> {
                        val shift = (state.consecutiveFailures - failureThreshold).coerceIn(0, 4)
                        (baseCooldownMs shl shift).coerceAtMost(maxCooldownMs)
                    }
                    else -> 0L
                }
            if (cooldownMs > 0L) {
                state.openUntilMs = maxOf(state.openUntilMs, now + cooldownMs)
            }
        }
    }

    fun snapshot(providerId: String): ProviderHealth? {
        val state = states[providerId] ?: return null
        return synchronized(state) {
            ProviderHealth(
                providerId = providerId,
                consecutiveFailures = state.consecutiveFailures,
                openUntilMs = state.openUntilMs,
                lastHttpCode = state.lastHttpCode,
            )
        }
    }

    fun reset() {
        states.clear()
    }
}
