/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.viewmodels

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vibra.diagnostics.VibraHealthLogger
import app.vibra.search.SearchAllSnapshot
import app.vibra.search.SearchStabilityCoordinator
import app.vibra.search.buildSearchOverview
import app.vibra.search.resolveTopResult
import app.vibra.search.searchErrorMessageRes
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.aicontentfilter.FilterAiContentUseCase
import moe.rukamori.archivetune.aicontentfilter.LoadAiContentFilterPolicyUseCase
import moe.rukamori.archivetune.constants.HideExplicitKey
import moe.rukamori.archivetune.constants.HideVideoKey
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.classifyInnerTubeError
import moe.rukamori.archivetune.innertube.YouTube.SearchFilter.Companion.FILTER_ALBUM
import moe.rukamori.archivetune.innertube.YouTube.SearchFilter.Companion.FILTER_ARTIST
import moe.rukamori.archivetune.innertube.YouTube.SearchFilter.Companion.FILTER_COMMUNITY_PLAYLIST
import moe.rukamori.archivetune.innertube.YouTube.SearchFilter.Companion.FILTER_FEATURED_PLAYLIST
import moe.rukamori.archivetune.innertube.YouTube.SearchFilter.Companion.FILTER_PODCAST
import moe.rukamori.archivetune.innertube.YouTube.SearchFilter.Companion.FILTER_SONG
import moe.rukamori.archivetune.innertube.YouTube.SearchFilter.Companion.FILTER_VIDEO
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.innertube.models.filterExplicit
import moe.rukamori.archivetune.innertube.models.filterVideo
import moe.rukamori.archivetune.innertube.pages.SearchSummaryPage
import androidx.annotation.StringRes
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.models.ItemsPage
import moe.rukamori.archivetune.ui.screens.search.OnlineSearchResultArgument
import moe.rukamori.archivetune.ui.screens.search.decodeOnlineSearchQuery
import moe.rukamori.archivetune.utils.dataStore
import moe.rukamori.archivetune.utils.get
import moe.rukamori.archivetune.utils.reportException
import javax.inject.Inject
import kotlinx.coroutines.CancellationException

private const val SUMMARY_LOAD = "summary"

enum class OnlineSearchSort {
    DEFAULT,
    VIEWS,
}

@HiltViewModel
class OnlineSearchViewModel
    @Inject
    constructor(
        @ApplicationContext val context: Context,
        savedStateHandle: SavedStateHandle,
        private val loadAiContentFilterPolicy: LoadAiContentFilterPolicyUseCase,
        private val filterAiContent: FilterAiContentUseCase,
        // Vibra: external module catalog search.
        private val externalSourceRouter: app.vibra.modules.core.ExternalSourceRouter,
        private val moduleRegistry: app.vibra.modules.core.VibraModuleRegistry,
        // Vibra: hybrid album resolver for albums missing on YouTube Music (e.g. Casa Gospel).
        private val hybridAlbumResolver: app.vibra.hybrid.HybridAlbumResolver,
    ) : ViewModel() {
        var query by mutableStateOf(
            decodeOnlineSearchQuery(
                savedStateHandle.get<String>(OnlineSearchResultArgument).orEmpty(),
            ),
        )
            private set

        private data class SearchLoadRequest(
            val query: String,
            val filter: YouTube.SearchFilter?,
            val debounceMs: Long = 0L,
            val nonce: Long = 0L,
        )

        private val stabilityCoordinator = SearchStabilityCoordinator()
        private val _allSnapshot = MutableStateFlow(SearchAllSnapshot.EMPTY)
        val allSnapshot: StateFlow<SearchAllSnapshot> = _allSnapshot.asStateFlow()
        private val viewportBusy = AtomicBoolean(false)
        private var requestNonce = 0L
        private val loadRequests =
            MutableStateFlow<SearchLoadRequest?>(
                query.takeIf { it.isNotBlank() }?.let { SearchLoadRequest(query = it, filter = null, nonce = ++requestNonce) },
            )
        val filter = MutableStateFlow<YouTube.SearchFilter?>(null)
        var summaryPage by mutableStateOf<SearchSummaryPage?>(null)
        val viewStateMap = mutableStateMapOf<String, ItemsPage?>()

        // Vibra: external catalog search state.
        val hasExternalSearchModules: Boolean
            get() = moduleRegistry.entries.value.any {
                it.isActiveAudio && it.module is app.vibra.modules.core.CatalogSearchCapability
            }
        var externalTracks by mutableStateOf<List<app.vibra.modules.core.ExternalCatalogTrack>>(emptyList())
            private set
        var externalLoading by mutableStateOf(false)
            private set
        var externalLoaded by mutableStateOf(false)
            private set

        // Vibra: what failed to load, with the message to show for it. A key absent from
        // here and from the pages above is still loading.
        private val failedLoads = mutableStateMapOf<String, Int>()

        // Vibra: VibraSearchLayer omits Videos/Podcasts in "All" mode to avoid unnecessary InnerTube fan-out,
        // while VibraOnlineSearchResultScreen (opened via SavedStateHandle) keeps the full browse filter set.
        private val overlayAllModeFilters =
            listOf(
                FILTER_SONG,
                FILTER_ARTIST,
                FILTER_ALBUM,
                FILTER_FEATURED_PLAYLIST,
                FILTER_COMMUNITY_PLAYLIST,
            )
        private val browseAllModeFilters =
            listOf(
                FILTER_SONG,
                FILTER_VIDEO,
                FILTER_ALBUM,
                FILTER_ARTIST,
                FILTER_PODCAST,
                FILTER_COMMUNITY_PLAYLIST,
                FILTER_FEATURED_PLAYLIST,
            )
        private var includeMediaTypeFiltersInAllMode = query.isNotBlank()
        private val activeAllModeFilters: List<YouTube.SearchFilter>
            get() = if (includeMediaTypeFiltersInAllMode) browseAllModeFilters else overlayAllModeFilters
        private var isSummaryLoading = false
        private val loadingFilters = mutableSetOf<String>()

        init {
            viewModelScope.launch {
                combine(loadRequests, filter) { req, selectedFilter ->
                    req?.copy(filter = selectedFilter)
                }.collectLatest { req ->
                    if (req == null || req.query.isBlank()) return@collectLatest
                    if (req.debounceMs > 0L) {
                        delay(req.debounceMs)
                    }
                    load(req.query, req.filter)
                }
            }
        }

        /** Updates whether the user is actively touching/scrolling or scrolled below index 0. */
        fun setViewportBusy(busy: Boolean) {
            viewportBusy.set(busy)
            if (busy) {
                stabilityCoordinator.lockOnUserInteraction()
            } else {
                val flushed = stabilityCoordinator.flushDeferredIfIdle(userInteractingOrScrolled = false)
                if (flushed != _allSnapshot.value) {
                    _allSnapshot.value = flushed
                }
            }
        }

        // Vibra: allows reusing the Search layer without pushing a new NavHost page.
        fun submitQuery(
            rawQuery: String,
            seedSummary: SearchSummaryPage? = null,
            debounceMs: Long = 0L,
            includeMediaTypeFilters: Boolean = false,
        ) {
            val trimmed = rawQuery.trim()
            if (trimmed.isEmpty()) return
            includeMediaTypeFiltersInAllMode = includeMediaTypeFilters
            if (trimmed == query && (summaryPage != null || viewStateMap.isNotEmpty() || failedLoads.isNotEmpty() || _allSnapshot.value.hasInitialCommit)) {
                return
            }
            query = trimmed
            summaryPage = seedSummary
            viewStateMap.clear()
            failedLoads.clear()
            externalTracks = emptyList()
            externalLoaded = false
            externalLoading = false
            isSummaryLoading = false
            loadingFilters.clear()

            if (seedSummary != null) {
                val top = resolveTopResult(trimmed, seedSummary, requireLiveConfidence = false)
                val initialOverview = buildSearchOverview(topResult = top, summaryPage = seedSummary)
                _allSnapshot.value = stabilityCoordinator.commitInitial(trimmed, initialOverview)
            } else {
                _allSnapshot.value = stabilityCoordinator.reset(trimmed)
            }

            if (filter.value != null) {
                loadRequests.value = SearchLoadRequest(query = trimmed, filter = null, debounceMs = debounceMs, nonce = ++requestNonce)
                filter.value = null
            } else {
                loadRequests.value = SearchLoadRequest(query = trimmed, filter = null, debounceMs = debounceMs, nonce = ++requestNonce)
            }
        }

        private suspend fun load(
            targetQuery: String,
            selectedFilter: YouTube.SearchFilter?,
        ) {
            if (targetQuery.isBlank()) return
            if (selectedFilter?.value == EXTERNAL_FILTER_VALUE) {
                loadExternalIfNeeded(targetQuery)
                return
            }
            if (selectedFilter?.value == COMBINED_PLAYLISTS_FILTER_VALUE) {
                loadCombinedPlaylistsIfNeeded(targetQuery)
                return
            }
            if (selectedFilter == null) {
                loadAllModeAtomically(targetQuery)
            } else {
                loadFilterIfNeeded(targetQuery, selectedFilter)
            }
        }

        // Vibra: loads both Featured (editorial) and Community playlists in parallel for the unified Playlists chip.
        private suspend fun loadCombinedPlaylistsIfNeeded(targetQuery: String) =
            supervisorScope {
                val featuredJob = async { loadFilterIfNeeded(targetQuery, FILTER_FEATURED_PLAYLIST) }
                val communityJob = async { loadFilterIfNeeded(targetQuery, FILTER_COMMUNITY_PLAYLIST) }
                featuredJob.await()
                communityJob.await()
            }

        /** Combined Featured + Community playlists (Featured first, deduplicated by id) for the Playlists chip. */
        fun combinedPlaylistItems(): List<YTItem> {
            val featured = viewStateMap[FILTER_FEATURED_PLAYLIST.value]?.items.orEmpty()
            val community = viewStateMap[FILTER_COMMUNITY_PLAYLIST.value]?.items.orEmpty()
            if (featured.isEmpty() && community.isEmpty()) return emptyList()
            return (featured + community).distinctBy { it.id }
        }

        /** True once at least one playlist source has data or both Featured and Community sources have settled. */
        fun isCombinedPlaylistsLoaded(): Boolean {
            val featuredSettled =
                viewStateMap.containsKey(FILTER_FEATURED_PLAYLIST.value) ||
                    failedLoads.containsKey(FILTER_FEATURED_PLAYLIST.value)
            val communitySettled =
                viewStateMap.containsKey(FILTER_COMMUNITY_PLAYLIST.value) ||
                    failedLoads.containsKey(FILTER_COMMUNITY_PLAYLIST.value)
            return combinedPlaylistItems().isNotEmpty() || (featuredSettled && communitySettled)
        }

        /**
         * Runs `searchSummary` + category filters in structured concurrency so cancelling on a new
         * query aborts ALL child network calls immediately, and commits the VERY FIRST visible
         * snapshot atomically with Top Result already resolved (zero late Top Result layout shift).
         */
        private suspend fun loadAllModeAtomically(targetQuery: String) =
            supervisorScope {
                // Vibra: bound parallel InnerTube search fan-out to prevent self-inflicted 429 bursts on submit.
                val concurrencyGate = Semaphore(MAX_CONCURRENT_SEARCH_REQUESTS)
                val primaryFilters = listOf(FILTER_SONG, FILTER_ARTIST, FILTER_ALBUM)
                val secondaryFilters = activeAllModeFilters.filterNot { it in primaryFilters }

                val summaryDeferred =
                    async {
                        concurrencyGate.withPermit {
                            loadSummaryIfNeeded(targetQuery)
                        }
                    }
                val primaryJobs =
                    primaryFilters.map { allModeFilter ->
                        allModeFilter to
                            async {
                                concurrencyGate.withPermit {
                                    loadFilterIfNeeded(targetQuery, allModeFilter)
                                }
                            }
                    }
                val secondaryJobs =
                    secondaryFilters.map { allModeFilter ->
                        allModeFilter to
                            async {
                                concurrencyGate.withPermit {
                                    loadFilterIfNeeded(targetQuery, allModeFilter)
                                }
                            }
                    }
                val filterJobs = primaryJobs + secondaryJobs

                // Wait for searchSummary first (bounded timeout) so Top Result is decided BEFORE
                // emitting the first visible "All" snapshot.
                withTimeoutOrNull(SUMMARY_ATOMIC_WAIT_MS) {
                    summaryDeferred.await()
                }
                if (query != targetQuery) return@supervisorScope

                // Brief coalesce window for fast category filters already close to finishing.
                withTimeoutOrNull(FILTER_COALESCE_WINDOW_MS) {
                    primaryJobs.forEach { (_, job) -> job.await() }
                }
                if (query != targetQuery) return@supervisorScope

                // Commit the initial atomic snapshot (Top Result + initial sections together).
                publishOverviewSnapshot(targetQuery, isInitialCommit = !_allSnapshot.value.hasInitialCommit)

                // Let remaining slower filters finish in background; each appends strictly without
                // shifting committed top items or injecting a late Top Result.
                filterJobs.forEach { (_, job) ->
                    launch {
                        job.await()
                        if (query == targetQuery) {
                            publishOverviewSnapshot(targetQuery, isInitialCommit = false)
                        }
                    }
                }
                launch {
                    summaryDeferred.await()
                    if (query == targetQuery) {
                        publishOverviewSnapshot(targetQuery, isInitialCommit = false)
                    }
                }
            }

        private fun publishOverviewSnapshot(
            targetQuery: String,
            isInitialCommit: Boolean,
        ) {
            if (query != targetQuery) return
            val songs = viewStateMap[FILTER_SONG.value]?.items.orEmpty()
            val artists = viewStateMap[FILTER_ARTIST.value]?.items.orEmpty()
            val albums = viewStateMap[FILTER_ALBUM.value]?.items.orEmpty()
            val community = viewStateMap[FILTER_COMMUNITY_PLAYLIST.value]?.items.orEmpty()
            val featured = viewStateMap[FILTER_FEATURED_PLAYLIST.value]?.items.orEmpty()
            val playlists =
                if (featured.isEmpty() && community.isEmpty()) {
                    emptyList()
                } else {
                    (featured + community).distinctBy { it.id }
                }
            val currentSummary = summaryPage
            val topResult = resolveTopResult(targetQuery, currentSummary, requireLiveConfidence = false)
            val incoming =
                buildSearchOverview(
                    topResult = topResult,
                    summaryPage = currentSummary,
                    songsFromFilter = songs,
                    artistsFromFilter = artists,
                    albumsFromFilter = albums,
                    playlistsFromFilter = playlists,
                )
            if (!incoming.hasAnyResult) return
            _allSnapshot.value =
                if (isInitialCommit) {
                    stabilityCoordinator.commitInitial(targetQuery, incoming)
                } else {
                    stabilityCoordinator.mergeLateUpdate(
                        query = targetQuery,
                        incoming = incoming,
                        userInteractingOrScrolled = viewportBusy.get(),
                    )
                }
        }

        /** The message for a selected filter that failed to load, or null. */
        @StringRes
        fun failureOf(selectedFilter: YouTube.SearchFilter): Int? {
            if (selectedFilter.value == COMBINED_PLAYLISTS_FILTER_VALUE) {
                if (combinedPlaylistItems().isNotEmpty()) return null
                val featuredSettled =
                    viewStateMap.containsKey(FILTER_FEATURED_PLAYLIST.value) ||
                        failedLoads.containsKey(FILTER_FEATURED_PLAYLIST.value)
                val communitySettled =
                    viewStateMap.containsKey(FILTER_COMMUNITY_PLAYLIST.value) ||
                        failedLoads.containsKey(FILTER_COMMUNITY_PLAYLIST.value)
                if (!featuredSettled || !communitySettled) return null
                return failedLoads[FILTER_FEATURED_PLAYLIST.value] ?: failedLoads[FILTER_COMMUNITY_PLAYLIST.value]
            }
            return failedLoads[selectedFilter.value]
        }

        /** The message when the "all" view has settled with a failure and nothing to show, or null. */
        @StringRes
        fun allModeFailure(): Int? {
            val summarySettled = summaryPage != null || failedLoads.containsKey(SUMMARY_LOAD)
            val filtersSettled = activeAllModeFilters.all { viewStateMap.containsKey(it.value) || failedLoads.containsKey(it.value) }
            if (!summarySettled || !filtersSettled) return null
            // Filters that all answered empty are a real "no results", whatever the summary did.
            return activeAllModeFilters.firstNotNullOfOrNull { failedLoads[it.value] }
        }

        fun retry() {
            failedLoads.clear()
            if (filter.value?.value == EXTERNAL_FILTER_VALUE) {
                externalLoaded = false
            }
            if (query.isNotBlank()) {
                loadRequests.value = SearchLoadRequest(query = query, filter = filter.value, nonce = ++requestNonce)
            }
        }

        private suspend fun loadExternalIfNeeded(targetQuery: String) {
            if (externalLoaded || externalLoading) return
            externalLoading = true
            try {
                val results = externalSourceRouter.searchCatalogs(targetQuery)
                if (query == targetQuery) {
                    externalTracks = results
                    externalLoaded = true
                }
            } finally {
                externalLoading = false
            }
        }

        companion object {
            const val EXTERNAL_FILTER_VALUE = "VIBRA_EXTERNAL"
            const val COMBINED_PLAYLISTS_FILTER_VALUE = "VIBRA_PLAYLISTS"
            private const val HYBRID_SEARCH_COALESCE_WINDOW_MS = 150L
            private const val SUMMARY_ATOMIC_WAIT_MS = 1_400L
            private const val FILTER_COALESCE_WINDOW_MS = 120L
            private const val MAX_CONCURRENT_SEARCH_REQUESTS = 3
            const val LIVE_DEBOUNCE_MS = 260L
        }

        private fun recordFailure(
            key: String,
            error: Throwable,
        ) {
            if (error is CancellationException) return
            // Vibra: log classified search failure (offline/403/429/parsing) without logging user query text.
            val classified = error.classifyInnerTubeError()
            VibraHealthLogger.warn(
                category = "SEARCH",
                message = "OnlineSearchViewModel failed key=$key category=${classified.category} status=${classified.httpStatus ?: "none"} cause=${classified.causeName}",
                throwable = error,
            )
            reportException(error)
            failedLoads[key] = searchErrorMessageRes(error)
        }

        private suspend fun loadSummaryIfNeeded(targetQuery: String) {
            if (summaryPage != null || isSummaryLoading) return

            isSummaryLoading = true
            failedLoads.remove(SUMMARY_LOAD)
            try {
                YouTube
                    .searchSummary(targetQuery)
                    .onSuccess {
                        if (query != targetQuery) return@onSuccess
                        val aiContentFilterPolicy = loadAiContentFilterPolicy()
                        val contentFilteredPage =
                            it
                                .filterExplicit(context.dataStore.get(HideExplicitKey, false))
                                .filterVideo(context.dataStore.get(HideVideoKey, false))
                        summaryPage =
                            contentFilteredPage.copy(
                                summaries =
                                    contentFilteredPage.summaries.mapNotNull { summary ->
                                        summary
                                            .copy(items = filterAiContent(summary.items, aiContentFilterPolicy))
                                            .takeIf { filteredSummary -> filteredSummary.items.isNotEmpty() }
                                    },
                            )
                    }.onFailure {
                        if (query == targetQuery) recordFailure(SUMMARY_LOAD, it)
                    }
            } finally {
                isSummaryLoading = false
            }
        }

        private suspend fun loadFilterIfNeeded(
            currentQuery: String,
            filter: YouTube.SearchFilter,
        ) {
            val filterKey = filter.value
            if (viewStateMap.containsKey(filterKey) || !loadingFilters.add(filterKey)) return

            failedLoads.remove(filterKey)
            try {
                supervisorScope {
                    // For Album search, run hybrid album discovery in parallel with YTM search.
                    // Guardrail (Zero Layout Shift): if hybrid albums arrive within 150ms of YTM results,
                    // commit them together; if they arrive later, ALWAYS append at the bottom of the Album
                    // list and never insert above already-visible items.
                    val hybridDeferred =
                        if (filter == FILTER_ALBUM) {
                            async {
                                runCatching {
                                    hybridAlbumResolver.findMissingSearchAlbums(
                                        query = currentQuery,
                                        existingYtmAlbums = emptyList(),
                                    )
                                }.getOrDefault(emptyList())
                            }
                        } else {
                            null
                        }

                    YouTube
                        .search(currentQuery, filter)
                        .onSuccess { result ->
                            if (query != currentQuery) return@onSuccess
                            val aiContentFilterPolicy = loadAiContentFilterPolicy()
                            // Vibra: never filter out videos when the user explicitly selected FILTER_VIDEO.
                            val hideVideo = filter != FILTER_VIDEO && context.dataStore.get(HideVideoKey, false)
                            val baseItems =
                                filterAiContent(
                                    result.items
                                        .distinctBy { it.id }
                                        .filterExplicit(
                                            context.dataStore.get(
                                                HideExplicitKey,
                                                false,
                                            ),
                                        ).filterVideo(hideVideo),
                                    aiContentFilterPolicy,
                                )
                            val existingYtmAlbums = baseItems.filterIsInstance<moe.rukamori.archivetune.innertube.models.AlbumItem>()
                            val coalescedHybrid =
                                if (hybridDeferred != null) {
                                    withTimeoutOrNull(HYBRID_SEARCH_COALESCE_WINDOW_MS) {
                                        hybridDeferred.await()
                                    }
                                } else {
                                    null
                                }

                            val mergedInitial =
                                if (!coalescedHybrid.isNullOrEmpty()) {
                                    val missing =
                                        app.vibra.hybrid.HybridAlbumResolver.filterMissingAlbumItemsFromYtm(
                                            external = coalescedHybrid,
                                            existingYtmAlbums = existingYtmAlbums,
                                        )
                                    (baseItems + missing).distinctBy { it.id }
                                } else {
                                    baseItems
                                }

                            if (query != currentQuery) return@onSuccess
                            viewStateMap[filterKey] = ItemsPage(mergedInitial, result.continuation)

                            // Late hybrid arrival after 150ms coalesce window: strictly APPEND at bottom (zero layout shift).
                            if (hybridDeferred != null && coalescedHybrid == null) {
                                launch {
                                    val lateHybrid = runCatching { hybridDeferred.await() }.getOrDefault(emptyList())
                                    if (lateHybrid.isEmpty() || query != currentQuery) return@launch
                                    val latestPage = viewStateMap[filterKey] ?: return@launch
                                    val currentAlbums = latestPage.items.filterIsInstance<moe.rukamori.archivetune.innertube.models.AlbumItem>()
                                    val missing =
                                        app.vibra.hybrid.HybridAlbumResolver.filterMissingAlbumItemsFromYtm(
                                            external = lateHybrid,
                                            existingYtmAlbums = currentAlbums,
                                        )
                                    if (missing.isNotEmpty()) {
                                        viewStateMap[filterKey] =
                                            latestPage.copy(
                                                items = (latestPage.items + missing).distinctBy { it.id },
                                            )
                                        publishOverviewSnapshot(currentQuery, isInitialCommit = false)
                                    }
                                }
                            }
                        }.onFailure {
                            hybridDeferred?.cancel()
                            if (query == currentQuery) recordFailure(filterKey, it)
                        }
                }
            } finally {
                loadingFilters.remove(filterKey)
            }
        }

        fun loadMore() {
            val selectedKey = filter.value?.value
            viewModelScope.launch {
                val filterKey =
                    when (selectedKey) {
                        null -> return@launch
                        COMBINED_PLAYLISTS_FILTER_VALUE ->
                            when {
                                // Paginate the tail source (Community) so new items append at the bottom without
                                // splicing above already-visible Community rows; paginate Featured only if Community is empty.
                                viewStateMap[FILTER_COMMUNITY_PLAYLIST.value]?.continuation != null ->
                                    FILTER_COMMUNITY_PLAYLIST.value
                                viewStateMap[FILTER_COMMUNITY_PLAYLIST.value]?.items.isNullOrEmpty() &&
                                    viewStateMap[FILTER_FEATURED_PLAYLIST.value]?.continuation != null ->
                                    FILTER_FEATURED_PLAYLIST.value
                                else -> return@launch
                            }
                        else -> selectedKey
                    }
                val viewState = viewStateMap[filterKey] ?: return@launch
                val continuation = viewState.continuation
                if (continuation != null) {
                    val searchResult =
                        YouTube
                            .searchContinuation(continuation)
                            .onFailure { error ->
                                val classified = error.classifyInnerTubeError()
                                VibraHealthLogger.warn(
                                    category = "SEARCH",
                                    message = "OnlineSearchViewModel loadMore failed filter=$filterKey category=${classified.category} status=${classified.httpStatus ?: "none"} cause=${classified.causeName}",
                                    throwable = error,
                                )
                                reportException(error)
                            }.getOrNull() ?: return@launch
                    val aiContentFilterPolicy = loadAiContentFilterPolicy()
                    val hideVideo = filterKey != FILTER_VIDEO.value && context.dataStore.get(HideVideoKey, false)
                    val continuedItems =
                        filterAiContent(
                            searchResult.items
                                .filterExplicit(context.dataStore.get(HideExplicitKey, false))
                                .filterVideo(hideVideo),
                            aiContentFilterPolicy,
                        )
                    viewStateMap[filterKey] =
                        ItemsPage(
                            (viewState.items + continuedItems).distinctBy { it.id },
                            searchResult.continuation,
                        )
                }
            }
        }

        fun sortedItems(
            items: List<YTItem>,
            sort: OnlineSearchSort = OnlineSearchSort.DEFAULT,
        ): List<YTItem> =
            when (sort) {
                OnlineSearchSort.DEFAULT -> {
                    items
                }

                OnlineSearchSort.VIEWS -> {
                    items
                        .withIndex()
                        .sortedWith(
                            compareByDescending<IndexedValue<YTItem>> {
                                when (val item = it.value) {
                                    is SongItem -> item.viewCount
                                    is PlaylistItem -> item.viewCount
                                    else -> null
                                } ?: Long.MIN_VALUE
                            }.thenBy { it.index },
                        ).map { it.value }
                }
            }
    }
