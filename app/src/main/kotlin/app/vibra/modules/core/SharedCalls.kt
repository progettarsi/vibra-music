/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import java.util.concurrent.ConcurrentHashMap

/**
 * Deduplicates concurrent identical requests and caches successful results up to [ttlMs].
 * In-flight work is never dropped during pruning and failures are never cached.
 */
class SharedCalls<T>(
    private val ttlMs: Long,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private class Pending<T>(
        val work: Deferred<Result<T>>,
        val startedAtMs: Long,
    )

    private val entries = ConcurrentHashMap<String, Pending<T>>()
    private val lock = Any()

    suspend fun get(
        key: String,
        produce: suspend () -> T,
    ): Result<T> {
        val current = now()
        val entry = synchronized(lock) {
            val existing = entries[key]
            val usable = existing != null &&
                (existing.work.isActive || (ttlMs > 0L && current - existing.startedAtMs < ttlMs))
            if (usable) {
                existing!!
            } else {
                if (entries.size >= MAX_ENTRIES) pruneLocked(current)
                Pending(scope.async { runCatching { produce() } }, current).also { entries[key] = it }
            }
        }
        return entry.work.await().also { result ->
            if (result.isFailure) {
                entries.remove(key, entry)
            }
        }
    }

    fun clear() = entries.clear()

    fun clearCompleted() {
        entries.entries.removeIf { !it.value.work.isActive }
    }

    private fun pruneLocked(at: Long) {
        entries.entries.removeIf { !it.value.work.isActive && at - it.value.startedAtMs >= ttlMs }
        if (entries.size >= MAX_ENTRIES) {
            entries.entries
                .filterNot { it.value.work.isActive }
                .minByOrNull { it.value.startedAtMs }
                ?.let { entries.remove(it.key, it.value) }
        }
    }

    private companion object {
        const val MAX_ENTRIES = 128
    }
}
