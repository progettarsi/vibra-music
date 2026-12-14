/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.state

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Anti-flicker UI state coalescer with strict separation between user actions and background updates:
 * - [commitImmediate]: **0 ms latency** — used for ALL direct user actions (Play, Like, filters,
 *   navigation, pull-to-refresh) and synchronous frame-0 cache hits. Applies immediately on top of
 *   any buffered background transforms and cancels pending flush timers.
 * - [commitBackground]: **coalesced** over [coalesceWindowMs] (default 90 ms) — used ONLY for
 *   secondary/background emissions (artwork enrichment, logos, track durations, SWR refreshes,
 *   hybrid releases) so multiple rapid async arrivals collapse into a single atomic StateFlow emit.
 */
class UiUpdateCoalescer<T>(
    initialValue: T,
    private val scope: CoroutineScope,
    private val coalesceWindowMs: Long = DEFAULT_COALESCE_WINDOW_MS,
) {
    private val lock = Any()
    private val _state = MutableStateFlow(initialValue)
    val state: StateFlow<T> = _state.asStateFlow()

    private val pendingBackgroundTransforms = mutableListOf<(T) -> T>()
    private var flushJob: Job? = null

    /** Direct user action or frame-0 cache hit: 0 ms latency, immediate atomic publish. */
    fun commitImmediate(transform: (T) -> T) {
        synchronized(lock) {
            flushJob?.cancel()
            flushJob = null
            var next = _state.value
            if (pendingBackgroundTransforms.isNotEmpty()) {
                for (bg in pendingBackgroundTransforms) {
                    next = bg(next)
                }
                pendingBackgroundTransforms.clear()
            }
            next = transform(next)
            _state.value = next
        }
    }

    /** Secondary/background update: coalesced within [coalesceWindowMs] into one atomic publish. */
    fun commitBackground(transform: (T) -> T) {
        if (coalesceWindowMs <= 0L) {
            commitImmediate(transform)
            return
        }
        synchronized(lock) {
            pendingBackgroundTransforms.add(transform)
            if (flushJob?.isActive == true) return
            flushJob =
                scope.launch {
                    delay(coalesceWindowMs)
                    flushPendingBackground()
                }
        }
    }

    fun flushPendingBackground() {
        synchronized(lock) {
            flushJob?.cancel()
            flushJob = null
            if (pendingBackgroundTransforms.isEmpty()) return
            var next = _state.value
            for (bg in pendingBackgroundTransforms) {
                next = bg(next)
            }
            pendingBackgroundTransforms.clear()
            _state.value = next
        }
    }

    companion object {
        const val DEFAULT_COALESCE_WINDOW_MS = 90L
        const val DEFAULT_SKELETON_GRACE_MS = 120L
    }
}

/**
 * Grace-window gate preventing 1-frame skeleton flashes when local Room queries or fast cache
 * lookups settle within [graceWindowMs] (default 120 ms).
 * - If [isLoading] is `false` at frame 0 (cache hit): stays `false` permanently (0 ms).
 * - If [isLoading] turns `false` within [graceWindowMs]: skeleton is never mounted.
 * - If [isLoading] remains `true` beyond [graceWindowMs]: shows skeleton cleanly until ready.
 */
@Composable
fun rememberSkeletonVisible(
    isLoading: Boolean,
    graceWindowMs: Long = UiUpdateCoalescer.DEFAULT_SKELETON_GRACE_MS,
): Boolean {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(isLoading, graceWindowMs) {
        if (!isLoading) {
            visible = false
        } else {
            delay(graceWindowMs)
            visible = true
        }
    }
    return isLoading && visible
}
