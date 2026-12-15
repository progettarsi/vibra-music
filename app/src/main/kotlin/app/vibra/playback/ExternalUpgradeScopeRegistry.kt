/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.playback

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import java.util.concurrent.ConcurrentHashMap

/**
 * Thread-safe registry owning per-`mediaId` background external upgrade scopes.
 *
 * Unlike a single mutable `var externalUpgradeScope` cancelled wholesale on every transition,
 * retaining scopes by `mediaId` guarantees two invariants simultaneously:
 * 1. Pre-prepared next track B's in-flight lossless upgrade survives `onMediaItemTransition(B)`.
 * 2. Outgoing/stale track A's scope is cancelled immediately on transition so stale upgrades
 *    cannot be delivered out of order.
 */
internal class ExternalUpgradeScopeRegistry(
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val exceptionHandler: CoroutineExceptionHandler? = null,
) {
    private val lock = Any()
    private val scopes = ConcurrentHashMap<String, CoroutineScope>()

    @Volatile
    var activeMediaId: String? = null
        private set

    fun scopeFor(mediaId: String): CoroutineScope {
        scopes[mediaId]?.takeIf { it.isActive }?.let { return it }
        return synchronized(lock) {
            scopes[mediaId]?.takeIf { it.isActive } ?: newScope().also { scopes[mediaId] = it }
        }
    }

    /**
     * Updates [activeMediaId] and cancels all scopes except [activeMediaId] and [keepMediaIds]
     * (e.g., an already-armed standby/next track).
     */
    fun retainForTransition(
        activeMediaId: String?,
        keepMediaIds: Set<String> = emptySet(),
    ) {
        val toCancel = mutableListOf<CoroutineScope>()
        synchronized(lock) {
            this.activeMediaId = activeMediaId
            val iter = scopes.entries.iterator()
            while (iter.hasNext()) {
                val entry = iter.next()
                val keep = (activeMediaId != null && entry.key == activeMediaId) || entry.key in keepMediaIds
                if (!keep) {
                    toCancel += entry.value
                    iter.remove()
                }
            }
        }
        for (scope in toCancel) {
            scope.cancel()
        }
    }

    /** Cancels and removes all tracked scopes (e.g., service shutdown or full queue clear). */
    fun cancelAll() {
        val toCancel = mutableListOf<CoroutineScope>()
        synchronized(lock) {
            activeMediaId = null
            toCancel.addAll(scopes.values)
            scopes.clear()
        }
        for (scope in toCancel) {
            scope.cancel()
        }
    }

    fun activeScopeCount(): Int = scopes.size

    private fun newScope(): CoroutineScope {
        val context =
            if (exceptionHandler != null) {
                SupervisorJob() + dispatcher + exceptionHandler
            } else {
                SupervisorJob() + dispatcher
            }
        return CoroutineScope(context)
    }
}
