/*
 * Vibra (2026) — lightweight local-only diagnostic telemetry ring buffer & logcat logger.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.diagnostics

import kotlinx.coroutines.CoroutineExceptionHandler
import timber.log.Timber

/**
 * Local-only diagnostic logger for diagnosing network state transitions, InnerTube/Spotify session
 * healing, Home refresh resilience, and Room library isolation.
 *
 * Keeps a bounded in-memory ring buffer (zero disk I/O, zero network overhead) and mirrors concise
 * lines to Logcat under the dedicated [TAG] (`VibraHealth`).
 */
object VibraHealthLogger {
    const val TAG: String = "VibraHealth"
    private const val MAX_EVENTS: Int = 128

    enum class Level { INFO, WARN, ERROR }

    data class HealthEvent(
        val timestampMs: Long,
        val level: Level,
        val category: String,
        val message: String,
    )

    private val lock = Any()
    private val ringBuffer = ArrayDeque<HealthEvent>(MAX_EVENTS)

    fun info(category: String, message: String) {
        record(Level.INFO, category, message, throwable = null)
    }

    fun warn(category: String, message: String, throwable: Throwable? = null) {
        record(Level.WARN, category, message, throwable = throwable)
    }

    fun error(category: String, message: String, throwable: Throwable? = null) {
        record(Level.ERROR, category, message, throwable = throwable)
    }

    /**
     * Shared [CoroutineExceptionHandler] for long-lived singleton [kotlinx.coroutines.CoroutineScope]s
     * so uncaught child exceptions are logged deterministically instead of killing the process.
     */
    fun exceptionHandler(component: String): CoroutineExceptionHandler =
        CoroutineExceptionHandler { _, throwable ->
            error(
                category = "SCOPE_ERROR",
                message = "$component uncaught exception: ${throwable.javaClass.simpleName}: ${throwable.message.orEmpty()}",
                throwable = throwable,
            )
        }

    fun dumpRecentEvents(): List<HealthEvent> =
        synchronized(lock) {
            ringBuffer.toList()
        }

    internal fun clearForTests() {
        synchronized(lock) {
            ringBuffer.clear()
        }
    }

    private fun record(
        level: Level,
        category: String,
        message: String,
        throwable: Throwable?,
    ) {
        val event =
            HealthEvent(
                timestampMs = System.currentTimeMillis(),
                level = level,
                category = category,
                message = message,
            )
        synchronized(lock) {
            if (ringBuffer.size >= MAX_EVENTS) {
                ringBuffer.removeFirst()
            }
            ringBuffer.addLast(event)
        }
        val formatted = "[$category] $message"
        runCatching {
            when (level) {
                Level.INFO -> Timber.tag(TAG).i(formatted)
                Level.WARN -> if (throwable != null) Timber.tag(TAG).w(throwable, formatted) else Timber.tag(TAG).w(formatted)
                Level.ERROR -> if (throwable != null) Timber.tag(TAG).e(throwable, formatted) else Timber.tag(TAG).e(formatted)
            }
        }
    }
}
