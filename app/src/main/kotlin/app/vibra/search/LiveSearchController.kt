/*
 * Vibra (2026) — cancellable live search with independent local and remote channels.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.search

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** Every published value is tagged with the query that produced it. */
@Immutable
data class LiveSearchState<H, L, I>(
    val query: String = "",
    val history: List<H> = emptyList(),
    val localItems: List<L> = emptyList(),
    val suggestions: List<String> = emptyList(),
    val items: List<I> = emptyList(),
    val isLoading: Boolean = false,
    val suggestionsLoading: Boolean = false,
    val hasError: Boolean = false,
    val suggestionsError: Boolean = false,
    val error: Throwable? = null,
    val suggestionsErrorCause: Throwable? = null,
)

/** Pure orchestration; sources are injected so races and delays can be tested without Android. */
class LiveSearchController<H, L, I>(
    private val scope: CoroutineScope,
    private val history: (String) -> Flow<List<H>>,
    private val localItems: ((String) -> Flow<List<L>>)? = null,
    private val suggestions: suspend (String) -> List<String>,
    private val results: suspend (String) -> List<I>,
    private val nowMillis: () -> Long = { System.nanoTime() / 1_000_000 },
    private val pause: suspend (Long) -> Unit = { delay(it) },
    private val onError: (channel: String, error: Throwable) -> Unit = { _, _ -> },
) {
    private val mutableState = MutableStateFlow(LiveSearchState<H, L, I>())
    val state: StateFlow<LiveSearchState<H, L, I>> = mutableState.asStateFlow()
    private var job: Job? = null
    private var revision = 0L
    private var currentQuery: String? = null
    private data class Cached<I>(val at: Long, val items: List<I>)
    private val cacheLock = Any()
    private val cache = object : LinkedHashMap<String, Cached<I>>(20, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Cached<I>>) = size > 20
    }

    fun updateQuery(raw: String, immediate: Boolean = false, force: Boolean = false) {
        val query = normalizeSearchWhitespace(raw)
        if (!force && currentQuery == query) return
        currentQuery = query
        val request = ++revision
        job?.cancel()
        val cached =
            synchronized(cacheLock) {
                cache[query]?.takeIf { nowMillis() - it.at < CACHE_TTL_MS }
            }
        mutableState.value = LiveSearchState(query = query, items = cached?.items.orEmpty(),
            isLoading = query.length >= 2 && cached == null, suggestionsLoading = query.isNotEmpty())
        fun publish(transform: (LiveSearchState<H, L, I>) -> LiveSearchState<H, L, I>) {
            mutableState.update { if (request == revision) transform(it) else it }
        }
        val localSource = localItems
        job = scope.launch {
            supervisorScope {
                launch { history(query).collect { values -> publish { it.copy(history = values) } } }
                if (localSource != null) {
                    launch { localSource(query).collect { values -> publish { it.copy(localItems = values) } } }
                }
                if (query.isNotEmpty()) launch {
                    try {
                        if (!immediate) pause(150)
                        val values = suggestions(query)
                        ensureActive()
                        publish { it.copy(suggestions = values, suggestionsLoading = false, suggestionsError = false, suggestionsErrorCause = null) }
                    } catch (c: CancellationException) { throw c }
                    catch (e: Exception) {
                        onError("suggestions", e)
                        publish { it.copy(suggestionsLoading = false, suggestionsError = true, suggestionsErrorCause = e) }
                    }
                }
                if (query.length >= 2 && cached == null) launch {
                    try {
                        if (!immediate) pause(250)
                        val values = results(query)
                        ensureActive()
                        if (request == revision) {
                            synchronized(cacheLock) {
                                cache[query] = Cached(nowMillis(), values)
                            }
                        }
                        publish { it.copy(items = values, isLoading = false, hasError = false, error = null) }
                    } catch (c: CancellationException) { throw c }
                    catch (e: Exception) {
                        onError("results", e)
                        publish { it.copy(isLoading = false, hasError = true, error = e) }
                    }
                }
            }
        }
    }

    fun retry() {
        currentQuery?.let {
            synchronized(cacheLock) { cache.remove(it) }
            updateQuery(it, immediate = true, force = true)
        }
    }

    fun invalidate() {
        synchronized(cacheLock) { cache.clear() }
        currentQuery?.let { updateQuery(it, force = true) }
    }

    /** Submission and overlay dismissal cancel work without clearing the editable field. */
    fun cancel() { ++revision; job?.cancel(); job = null; currentQuery = null }

    companion object {
        const val CACHE_TTL_MS: Long = 60_000L
    }
}
