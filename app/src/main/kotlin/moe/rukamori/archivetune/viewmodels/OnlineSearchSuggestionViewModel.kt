/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.viewmodels

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import app.vibra.diagnostics.VibraHealthLogger
import app.vibra.search.LiveSearchController
import app.vibra.search.observeLocalSearchPreview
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
    private val summaryCache =
        object : LinkedHashMap<String, SearchSummaryPage>(20, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SearchSummaryPage>) = size > 20
        }
    private val recommendedCache =
        object : LinkedHashMap<String, List<YTItem>>(20, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<YTItem>>) = size > 20
        }
    private val mutableExtras = MutableStateFlow(LiveSearchExtras())
    val extras: StateFlow<LiveSearchExtras> = mutableExtras.asStateFlow()

    private fun normalize(raw: String): String = raw.trim().replace(Regex("\\s+"), " ")

    private val search = LiveSearchController<SearchHistory, LocalItem, YTItem>(
        scope = viewModelScope,
        history = { query -> if (query.isEmpty()) database.searchHistory() else database.searchHistory(query).map { it.take(3) } },
        localItems = { observeLocalSearchPreview(database, it) },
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
            synchronized(recommendedCache) { recommendedCache[query] = recommended }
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
            synchronized(summaryCache) { summaryCache[query] = filteredPage }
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
                prefs.asMap().filterKeys { key -> key in setOf(InnerTubeCookieKey, DataSyncIdKey, HideExplicitKey, HideVideoKey) ||
                    key.name.contains("aiContent", ignoreCase = true) || key.name.contains("language", ignoreCase = true) }
            }.distinctUntilChanged().drop(1).collect {
                synchronized(summaryCache) { summaryCache.clear() }
                synchronized(recommendedCache) { recommendedCache.clear() }
                mutableExtras.value = LiveSearchExtras(query = mutableExtras.value.query)
                search.invalidate()
            }
        }
    }
    fun updateQuery(query: String) {
        val normalized = normalize(query)
        val cachedSummary = synchronized(summaryCache) { summaryCache[normalized] }
        val cachedRecommended = synchronized(recommendedCache) { recommendedCache[normalized] }.orEmpty()
        mutableExtras.value =
            LiveSearchExtras(
                query = normalized,
                recommendedItems = cachedRecommended,
                summaryPage = cachedSummary,
            )
        search.updateQuery(query)
    }
    fun retry() = search.retry()
    fun cancel() = search.cancel()
    fun deleteHistory(history: SearchHistory) { database.query { delete(history) } }
    fun clearHistory() { database.query { clearSearchHistory() } }
}
