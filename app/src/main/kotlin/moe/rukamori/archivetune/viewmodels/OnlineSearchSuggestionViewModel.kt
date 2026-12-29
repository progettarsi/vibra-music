/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.viewmodels

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import app.vibra.diagnostics.VibraHealthLogger
import app.vibra.search.LiveSearchController
import app.vibra.search.RecentSearchItemsStore
import app.vibra.search.SearchLocalAffinity
import app.vibra.search.TimedLruCache
import app.vibra.search.normalizeSearchWhitespace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.innertube.classifyInnerTubeError
import moe.rukamori.archivetune.aicontentfilter.FilterAiContentUseCase
import moe.rukamori.archivetune.aicontentfilter.LoadAiContentFilterPolicyUseCase
import moe.rukamori.archivetune.constants.*
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.SearchHistory
import moe.rukamori.archivetune.db.entities.LocalItem
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.innertube.models.filterExplicit
import moe.rukamori.archivetune.innertube.models.filterVideo
import moe.rukamori.archivetune.innertube.pages.SearchSummary
import moe.rukamori.archivetune.innertube.pages.SearchSummaryPage
import moe.rukamori.archivetune.utils.dataStore
import javax.inject.Inject

// Vibra: structured live-search extras (recommended quick matches + summary shelves) keyed by normalized query.
@Immutable
data class LiveSearchExtras(
    val query: String = "",
    val recommendedItems: List<YTItem> = emptyList(),
    val summaryPage: SearchSummaryPage? = null,
)

@HiltViewModel
class OnlineSearchSuggestionViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: MusicDatabase,
    private val loadAiContentFilterPolicy: LoadAiContentFilterPolicyUseCase,
    private val filterAiContent: FilterAiContentUseCase,
) : ViewModel() {
    // Vibra: thread-safe 60s TTL caches aligned with LiveSearchController to avoid stale flashes.
    private val summaryCache = TimedLruCache<SearchSummaryPage>(maxEntries = 20, ttlMs = LiveSearchController.CACHE_TTL_MS)
    private val recommendedCache = TimedLruCache<List<YTItem>>(maxEntries = 20, ttlMs = LiveSearchController.CACHE_TTL_MS)
    private var activeNormalizedQuery: String? = null
    private val mutableExtras = MutableStateFlow(LiveSearchExtras())
    val extras: StateFlow<LiveSearchExtras> = mutableExtras.asStateFlow()
    private val mutableLocalAffinity = MutableStateFlow(SearchLocalAffinity.EMPTY)
    val localAffinity: StateFlow<SearchLocalAffinity> = mutableLocalAffinity.asStateFlow()
    private var localAffinityLoadedAtMs: Long = 0L
    private var localAffinityLoading: Boolean = false

    private val search = LiveSearchController<SearchHistory, LocalItem, YTItem>(
        scope = viewModelScope,
        history = { query -> if (query.isEmpty()) database.searchHistory() else database.searchHistory(query).map { it.take(3) } },
        // Vibra: VibraSearchLayer does not render live localItems; skip dead 4-table Room queries on every keystroke.
        localItems = null,
        suggestions = { query ->
            val response = YouTube.searchSuggestions(query).getOrThrow()
            val prefs = context.dataStore.data.first()
            val policy = loadAiContentFilterPolicy()
            val recommended =
                filterAiContent(
                    response.recommendedItems
                        .filterExplicit(prefs[HideExplicitKey] ?: false)
                        .filterVideo(prefs[HideVideoKey] ?: false)
                        .distinctBy { it::class to it.id },
                    policy,
                )
            recommendedCache.put(query, recommended)
            mutableExtras.update { current ->
                if (current.query == query) current.copy(recommendedItems = recommended) else current
            }
            response.queries
        },
        results = { query ->
            val result = YouTube.searchSummary(query).getOrThrow()
            val prefs = context.dataStore.data.first()
            val policy = loadAiContentFilterPolicy()
            val contentFiltered =
                result
                    .filterExplicit(prefs[HideExplicitKey] ?: false)
                    .filterVideo(prefs[HideVideoKey] ?: false)
            val filteredPage =
                SearchSummaryPage(
                    summaries =
                        contentFiltered.summaries.mapNotNull { shelf ->
                            val items = filterAiContent(shelf.items, policy)
                            if (items.isEmpty()) null else SearchSummary(title = shelf.title, items = items)
                        },
                )
            summaryCache.put(query, filteredPage)
            mutableExtras.update { current ->
                if (current.query == query) current.copy(summaryPage = filteredPage) else current
            }
            filteredPage.summaries.flatMap { it.items }.distinctBy { it::class to it.id }
        },
        // Vibra: log classified live-search failures without exposing the user's query string.
        onError = { channel, error ->
            val classified = error.classifyInnerTubeError()
            VibraHealthLogger.warn(
                category = "SEARCH",
                message = "LiveSearchController failed channel=$channel category=${classified.category} status=${classified.httpStatus ?: "none"} cause=${classified.causeName}",
                throwable = error,
            )
        },
    )
    val viewState = search.state

    init {
        // These values remain local; a change invalidates cached results and current requests.
        viewModelScope.launch {
            context.dataStore.data.map { prefs ->
                prefs.asMap().filterKeys { key ->
                    key in setOf(InnerTubeCookieKey, DataSyncIdKey, HideExplicitKey, HideVideoKey) ||
                        key.name.contains("aiContent", ignoreCase = true) ||
                        key.name.contains("language", ignoreCase = true) ||
                        key.name.contains("country", ignoreCase = true)
                }
            }.distinctUntilChanged().drop(1).collect {
                summaryCache.clear()
                recommendedCache.clear()
                activeNormalizedQuery = null
                mutableExtras.value = LiveSearchExtras(query = mutableExtras.value.query)
                search.invalidate()
            }
        }
    }
    fun updateQuery(query: String) {
        val normalized = normalizeSearchWhitespace(query)
        // Vibra: mirror LiveSearchController's no-op early-return so whitespace-only edits
        // after TTL expiry never wipe already-rendered live extras without triggering a refetch.
        if (activeNormalizedQuery == normalized) return
        activeNormalizedQuery = normalized
        if (normalized.isNotEmpty()) {
            refreshLocalAffinityIfStale()
        }
        val cachedSummary = summaryCache.get(normalized)
        val cachedRecommended = recommendedCache.get(normalized).orEmpty()
        mutableExtras.value =
            LiveSearchExtras(
                query = normalized,
                recommendedItems = cachedRecommended,
                summaryPage = cachedSummary,
            )
        search.updateQuery(query)
    }

    private fun refreshLocalAffinityIfStale() {
        val nowMs = System.nanoTime() / 1_000_000L
        if (localAffinityLoading || (localAffinityLoadedAtMs > 0L && nowMs - localAffinityLoadedAtMs < LOCAL_AFFINITY_TTL_MS)) {
            return
        }
        localAffinityLoading = true
        viewModelScope.launch {
            try {
                val loaded =
                    withContext(Dispatchers.IO) {
                        SearchLocalAffinity.fromRows(
                            songs = database.searchSongAffinityRows(),
                            artists = database.searchArtistAffinityRows(),
                            albums = database.searchAlbumAffinityRows(),
                        )
                    }
                mutableLocalAffinity.value = loaded
                localAffinityLoadedAtMs = System.nanoTime() / 1_000_000L
            } finally {
                localAffinityLoading = false
            }
        }
    }

    companion object {
        private const val LOCAL_AFFINITY_TTL_MS = 30_000L
    }
    fun retry() {
        val current = mutableExtras.value.query
        if (current.isNotEmpty()) {
            summaryCache.remove(current)
            recommendedCache.remove(current)
            mutableExtras.value = LiveSearchExtras(query = current)
        }
        search.retry()
    }
    fun cancel() {
        activeNormalizedQuery = null
        search.cancel()
    }
    fun deleteHistory(history: SearchHistory) { database.query { delete(history) } }
    fun clearHistory() {
        RecentSearchItemsStore.get(context).clearAll()
        database.query { clearSearchHistory() }
    }
}
