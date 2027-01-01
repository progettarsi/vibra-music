/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.viewmodels

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vibra.diagnostics.VibraHealthLogger
import app.vibra.search.SearchAllSnapshot
import app.vibra.search.SearchLocalAffinity
import app.vibra.search.SearchStabilityCoordinator
import app.vibra.search.boostByLocalAffinity
import app.vibra.search.buildSearchOverview
import app.vibra.search.normalizeSearchWhitespace
import app.vibra.search.resolveTopResult
import app.vibra.search.searchErrorMessageRes
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.aicontentfilter.AiContentFilterPolicy
import moe.rukamori.archivetune.aicontentfilter.FilterAiContentUseCase
import moe.rukamori.archivetune.aicontentfilter.LoadAiContentFilterPolicyUseCase
import moe.rukamori.archivetune.constants.DataSyncIdKey
import moe.rukamori.archivetune.constants.HideExplicitKey
import moe.rukamori.archivetune.constants.HideVideoKey
import moe.rukamori.archivetune.constants.InnerTubeCookieKey
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.YouTube.SearchFilter.Companion.FILTER_ALBUM
import moe.rukamori.archivetune.innertube.YouTube.SearchFilter.Companion.FILTER_ARTIST
import moe.rukamori.archivetune.innertube.YouTube.SearchFilter.Companion.FILTER_COMMUNITY_PLAYLIST
import moe.rukamori.archivetune.innertube.YouTube.SearchFilter.Companion.FILTER_FEATURED_PLAYLIST
import moe.rukamori.archivetune.innertube.YouTube.SearchFilter.Companion.FILTER_PODCAST
import moe.rukamori.archivetune.innertube.YouTube.SearchFilter.Companion.FILTER_SONG
import moe.rukamori.archivetune.innertube.YouTube.SearchFilter.Companion.FILTER_VIDEO
import moe.rukamori.archivetune.innertube.classifyInnerTubeError
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.innertube.models.filterExplicit
import moe.rukamori.archivetune.innertube.models.filterVideo
import moe.rukamori.archivetune.innertube.pages.SearchResult
import moe.rukamori.archivetune.innertube.pages.SearchSummaryPage
import moe.rukamori.archivetune.models.ItemsPage
import moe.rukamori.archivetune.ui.screens.search.OnlineSearchResultArgument
import moe.rukamori.archivetune.ui.screens.search.decodeOnlineSearchQuery
import moe.rukamori.archivetune.utils.dataStore
import moe.rukamori.archivetune.utils.get
import moe.rukamori.archivetune.utils.reportException

private const val SUMMARY_LOAD = "summary"

enum class OnlineSearchSort {
    DEFAULT,
    VIEWS,
}

// Vibra: injectable seams for deterministic JVM concurrency/pagination/invalidation tests without Hilt/Android.
internal class OnlineSearchGateway(
    val searchSummary: suspend (String) -> Result<SearchSummaryPage> = { YouTube.searchSummary(it) },
    val search: suspend (String, YouTube.SearchFilter) -> Result<SearchResult> = { q, f -> YouTube.search(q, f) },
    val searchContinuation: suspend (String) -> Result<SearchResult> = { YouTube.searchContinuation(it) },
    val readHideExplicit: () -> Boolean = { false },
    val readHideVideo: () -> Boolean = { false },
    val loadAiPolicy: suspend () -> AiContentFilterPolicy = { AiContentFilterPolicy.Disabled },
    val applyAiFilter: (List<YTItem>, AiContentFilterPolicy) -> List<YTItem> = { items, _ -> items },
    val hasExternalModules: () -> Boolean = { false },
    val searchExternalCatalogs: suspend (String) -> List<app.vibra.modules.core.ExternalCatalogTrack> = { emptyList() },
    val findMissingSearchAlbums: suspend (String) -> List<AlbumItem> = { emptyList() },
    val loadLocalAffinity: suspend () -> SearchLocalAffinity = { SearchLocalAffinity.EMPTY },
    val preferencesInvalidationFlow: Flow<Any> = emptyFlow(),
    val logFailure: (String, Throwable) -> Unit = { key, error ->
        val classified = error.classifyInnerTubeError()
        VibraHealthLogger.warn(
            category = "SEARCH",
            message = "OnlineSearchViewModel failed key=$key category=${classified.category} status=${classified.httpStatus ?: "none"} cause=${classified.causeName}",
            throwable = error,
        )
        reportException(error)
    },
    val logLoadMoreFailure: (String, Throwable) -> Unit = { filterKey, error ->
        val classified = error.classifyInnerTubeError()
        VibraHealthLogger.warn(
            category = "SEARCH",
            message = "OnlineSearchViewModel loadMore failed filter=$filterKey category=${classified.category} status=${classified.httpStatus ?: "none"} cause=${classified.causeName}",
            throwable = error,
        )
        reportException(error)
    },
)

@HiltViewModel
class OnlineSearchViewModel internal constructor(
    initialQuery: String,
    private val gateway: OnlineSearchGateway,
    private val externalScope: CoroutineScope? = null,
    // Vibra: offload search filtering, ranking, and overview assembly to Default in prod while
    // keeping externalScope JVM tests deterministic and synchronous.
    private val computeDispatcher: CoroutineDispatcher =
        if (externalScope != null) Dispatchers.Unconfined else Dispatchers.Default,
) : ViewModel() {
        @Inject
        constructor(
            @ApplicationContext context: Context,
            savedStateHandle: SavedStateHandle,
            database: moe.rukamori.archivetune.db.MusicDatabase,
            loadAiContentFilterPolicy: LoadAiContentFilterPolicyUseCase,
            filterAiContent: FilterAiContentUseCase,
            // Vibra: external module catalog search.
            externalSourceRouter: app.vibra.modules.core.ExternalSourceRouter,
            moduleRegistry: app.vibra.modules.core.VibraModuleRegistry,
            // Vibra: hybrid album resolver for albums missing on YouTube Music (e.g. Casa Gospel).
            hybridAlbumResolver: app.vibra.hybrid.HybridAlbumResolver,
        ) : this(
            initialQuery =
                decodeOnlineSearchQuery(
                    savedStateHandle.get<String>(OnlineSearchResultArgument).orEmpty(),
                ),
            gateway =
                OnlineSearchGateway(
                    readHideExplicit = { context.dataStore.get(HideExplicitKey, false) },
                    readHideVideo = { context.dataStore.get(HideVideoKey, false) },
                    loadAiPolicy = { loadAiContentFilterPolicy() },
                    applyAiFilter = { items, policy -> filterAiContent(items, policy) },
                    hasExternalModules = {
                        moduleRegistry.entries.value.any {
                            it.isActiveAudio && it.module is app.vibra.modules.core.CatalogSearchCapability
                        }
                    },
                    searchExternalCatalogs = { targetQuery -> externalSourceRouter.searchCatalogs(targetQuery) },
                    findMissingSearchAlbums = { currentQuery ->
                        hybridAlbumResolver.findMissingSearchAlbums(
                            query = currentQuery,
                            existingYtmAlbums = emptyList(),
                        )
                    },
                    loadLocalAffinity = {
                        withContext(Dispatchers.IO) {
                            SearchLocalAffinity.fromRows(
                                songs = database.searchSongAffinityRows(),
                                artists = database.searchArtistAffinityRows(),
                                albums = database.searchAlbumAffinityRows(),
                            )
                        }
                    },
                    preferencesInvalidationFlow =
                        context.dataStore.data
                            .map { prefs ->
                                prefs.asMap().filterKeys { key ->
                                    key in setOf(InnerTubeCookieKey, DataSyncIdKey, HideExplicitKey, HideVideoKey) ||
                                        key.name.contains("aiContent", ignoreCase = true) ||
                                        key.name.contains("language", ignoreCase = true) ||
                                        key.name.contains("country", ignoreCase = true)
                                }
                            }.distinctUntilChanged()
                            .drop(1),
                ),
        )

        private val scope: CoroutineScope
            get() = externalScope ?: viewModelScope

        var query by mutableStateOf(normalizeSearchWhitespace(initialQuery))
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
        private var overviewPublishSeq = 0L
        private val loadRequests =
            MutableStateFlow<SearchLoadRequest?>(
                query.takeIf { it.isNotBlank() }?.let { SearchLoadRequest(query = it, filter = null, nonce = ++requestNonce) },
            )
        val filter = MutableStateFlow<YouTube.SearchFilter?>(null)
        var summaryPage by mutableStateOf<SearchSummaryPage?>(null)
        val viewStateMap = mutableStateMapOf<String, ItemsPage?>()

        // Vibra: external catalog search state.
        val hasExternalSearchModules: Boolean
            get() = gateway.hasExternalModules()
        var externalTracks by mutableStateOf<List<app.vibra.modules.core.ExternalCatalogTrack>>(emptyList())
            private set
        var externalLoading by mutableStateOf(false)
            private set
        var externalLoaded by mutableStateOf(false)
            private set

        // Vibra: what failed to load, with the message to show for it. A key absent from
        // here and from the pages above is still loading.
        private val failedLoads = mutableStateMapOf<String, Int>()

        // Vibra: tracked pagination state & per-filter failure recovery (prevents duplicate/stale loadMore writes).
        private var loadMoreJob: Job? = null
        private var loadMoreNonce: Long = 0L
        private val loadingMoreFilters = mutableStateMapOf<String, Boolean>()
        private val loadMoreFailures = mutableStateMapOf<String, Int>()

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

        // Vibra: nonce-bound loading guards so cancelling an obsolete query never clears a newer query's flags.
        private var summaryLoadingNonce: Long = -1L
        private val loadingFilters = mutableSetOf<Pair<Long, String>>()
        // Vibra: preserve autocomplete recommendedItems across submit and cache local DB affinity (30s TTL).
        private var seededRecommendedItems: List<YTItem> = emptyList()
        private class AffinitySnapshot(val value: SearchLocalAffinity) {
            val loadedAtMs = System.nanoTime() / 1_000_000L
        }

        private val affinityLock = Mutex()
        @Volatile private var affinitySnapshot: AffinitySnapshot? = null
        private val cachedLocalAffinity get() = affinitySnapshot?.value ?: SearchLocalAffinity.EMPTY

        // Vibra: the overview and its three ranked filters share one cold Room read.
        private suspend fun currentLocalAffinity(): SearchLocalAffinity =
            affinityLock.withLock {
                val previous = affinitySnapshot
                if (previous != null && System.nanoTime() / 1_000_000L - previous.loadedAtMs < LOCAL_AFFINITY_TTL_MS) {
                    return@withLock previous.value
                }
                val loaded = gateway.loadLocalAffinity()
                // Autocomplete may have supplied a newer snapshot while the query was suspended.
                if (affinitySnapshot === previous) affinitySnapshot = AffinitySnapshot(loaded)
                cachedLocalAffinity
            }

        init {
            scope.launch {
                combine(loadRequests, filter) { req, selectedFilter ->
                    req?.copy(filter = selectedFilter)
                }.collectLatest { req ->
                    cancelLoadMore()
                    if (req == null || req.query.isBlank()) return@collectLatest
                    if (req.debounceMs > 0L) {
                        delay(req.debounceMs)
                    }
                    load(req.query, req.filter, req.nonce)
                }
            }
            // Vibra: invalidate cached search results when content/filter/account/locale preferences change.
            scope.launch {
                gateway.preferencesInvalidationFlow.collect {
                    invalidateForPreferencesChange()
                }
            }
        }

        private fun cancelLoadMore() {
            ++loadMoreNonce
            loadMoreJob?.cancel()
            loadMoreJob = null
            loadingMoreFilters.clear()
            loadMoreFailures.clear()
        }

        private fun invalidateForPreferencesChange() {
            val activeRequest = loadRequests.value
            val activeQuery = query
            cancelLoadMore()
            summaryPage = null
            seededRecommendedItems = emptyList()
            viewStateMap.clear()
            failedLoads.clear()
            externalTracks = emptyList()
            externalLoaded = false
            externalLoading = false
            summaryLoadingNonce = -1L
            loadingFilters.clear()
            if (activeRequest != null && activeQuery.isNotBlank()) {
                _allSnapshot.value = stabilityCoordinator.reset(activeQuery)
                loadRequests.value = SearchLoadRequest(query = activeQuery, filter = filter.value, nonce = ++requestNonce)
            } else {
                query = ""
                _allSnapshot.value = stabilityCoordinator.reset("")
                loadRequests.value = null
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

        // Vibra: cancels in-flight search & pagination jobs when closing the search overlay.
        fun cancelSearch() {
            ++requestNonce
            cancelLoadMore()
            loadRequests.value = null
            query = ""
            summaryPage = null
            seededRecommendedItems = emptyList()
            viewStateMap.clear()
            failedLoads.clear()
            externalTracks = emptyList()
            externalLoaded = false
            externalLoading = false
            summaryLoadingNonce = -1L
            loadingFilters.clear()
            _allSnapshot.value = stabilityCoordinator.reset("")
            if (filter.value != null) {
                filter.value = null
            }
        }

        // Vibra: allows reusing the Search layer without pushing a new NavHost page.
        fun submitQuery(
            rawQuery: String,
            seedSummary: SearchSummaryPage? = null,
            seedRecommended: List<YTItem> = emptyList(),
            seedAffinity: SearchLocalAffinity? = null,
            debounceMs: Long = 0L,
            includeMediaTypeFilters: Boolean = false,
        ) {
            val normalized = normalizeSearchWhitespace(rawQuery)
            if (normalized.isEmpty()) return
            includeMediaTypeFiltersInAllMode = includeMediaTypeFilters
            val affinityChanged =
                seedAffinity != null && !seedAffinity.isEmpty && seedAffinity != cachedLocalAffinity
            if (seedAffinity != null && !seedAffinity.isEmpty) {
                affinitySnapshot = AffinitySnapshot(seedAffinity)
            }
            if (normalized == query && (summaryPage != null || viewStateMap.isNotEmpty() || failedLoads.isNotEmpty() || _allSnapshot.value.hasInitialCommit)) {
                val recommendedChanged =
                    seedRecommended.isNotEmpty() && seedRecommended != seededRecommendedItems
                if (recommendedChanged) {
                    seededRecommendedItems = seedRecommended
                }
                if (recommendedChanged || affinityChanged) {
                    val expectedNonce = requestNonce
                    scope.launch {
                        publishOverviewSnapshot(
                            targetQuery = normalized,
                            isInitialCommit = !_allSnapshot.value.hasInitialCommit,
                            expectedNonce = expectedNonce,
                        )
                    }
                }
                return
            }
            cancelLoadMore()
            query = normalized
            summaryPage = seedSummary
            seededRecommendedItems = seedRecommended
            viewStateMap.clear()
            failedLoads.clear()
            externalTracks = emptyList()
            externalLoaded = false
            externalLoading = false
            summaryLoadingNonce = -1L
            loadingFilters.clear()

            if (seedSummary != null || seedRecommended.isNotEmpty()) {
                val top = resolveTopResult(normalized, seedSummary, requireLiveConfidence = false)
                val initialOverview =
                    buildSearchOverview(
                        topResult = top,
                        summaryPage = seedSummary,
                        recommendedItems = seedRecommended,
                        query = normalized,
                        affinity = cachedLocalAffinity,
                    )
                if (initialOverview.hasAnyResult) {
                    _allSnapshot.value = stabilityCoordinator.commitInitial(normalized, initialOverview)
                } else {
                    _allSnapshot.value = stabilityCoordinator.reset(normalized)
                }
            } else {
                _allSnapshot.value = stabilityCoordinator.reset(normalized)
            }

            val nextNonce = ++requestNonce
            if (filter.value != null) {
                loadRequests.value = SearchLoadRequest(query = normalized, filter = null, debounceMs = debounceMs, nonce = nextNonce)
                filter.value = null
            } else {
                loadRequests.value = SearchLoadRequest(query = normalized, filter = null, debounceMs = debounceMs, nonce = nextNonce)
            }
        }

        private suspend fun load(
            targetQuery: String,
            selectedFilter: YouTube.SearchFilter?,
            nonce: Long,
        ) {
            if (targetQuery.isBlank() || nonce != requestNonce) return
            if (selectedFilter?.value == EXTERNAL_FILTER_VALUE) {
                loadExternalIfNeeded(targetQuery, nonce)
                return
            }
            if (selectedFilter?.value == COMBINED_PLAYLISTS_FILTER_VALUE) {
                loadCombinedPlaylistsIfNeeded(targetQuery, nonce)
                return
            }
            if (selectedFilter == null) {
                loadAllModeAtomically(targetQuery, nonce)
            } else {
                loadFilterIfNeeded(targetQuery, selectedFilter, nonce)
            }
        }

        // Vibra: loads both Featured (editorial) and Community playlists in parallel for the unified Playlists chip.
        private suspend fun loadCombinedPlaylistsIfNeeded(
            targetQuery: String,
            nonce: Long,
        ) =
            supervisorScope {
                val featuredJob = async { loadFilterIfNeeded(targetQuery, FILTER_FEATURED_PLAYLIST, nonce) }
                val communityJob = async { loadFilterIfNeeded(targetQuery, FILTER_COMMUNITY_PLAYLIST, nonce) }
                featuredJob.await()
                communityJob.await()
            }

        // Vibra: page arrivals invalidate this list. Loading and error checks only need emptiness.
        private val combinedPlaylists = derivedStateOf {
            val featured = viewStateMap[FILTER_FEATURED_PLAYLIST.value]?.items.orEmpty()
            val community = viewStateMap[FILTER_COMMUNITY_PLAYLIST.value]?.items.orEmpty()
            if (featured.isEmpty() && community.isEmpty()) emptyList()
            else (featured + community).distinctBy { it.id }
        }

        fun combinedPlaylistItems(): List<YTItem> = combinedPlaylists.value

        private fun hasPlaylistItems(): Boolean =
            !viewStateMap[FILTER_FEATURED_PLAYLIST.value]?.items.isNullOrEmpty() ||
                !viewStateMap[FILTER_COMMUNITY_PLAYLIST.value]?.items.isNullOrEmpty()

        /** True once at least one playlist source has data or both Featured and Community sources have settled. */
        fun isCombinedPlaylistsLoaded(): Boolean {
            val featuredSettled =
                viewStateMap.containsKey(FILTER_FEATURED_PLAYLIST.value) ||
                    failedLoads.containsKey(FILTER_FEATURED_PLAYLIST.value)
            val communitySettled =
                viewStateMap.containsKey(FILTER_COMMUNITY_PLAYLIST.value) ||
                    failedLoads.containsKey(FILTER_COMMUNITY_PLAYLIST.value)
            return hasPlaylistItems() || (featuredSettled && communitySettled)
        }

        /** True while a continuation page request is currently in flight for [selectedFilter]. */
        fun isLoadingMore(selectedFilter: YouTube.SearchFilter?): Boolean =
            selectedFilter?.value?.let { loadingMoreFilters[it] == true } == true

        /** Pagination error message resource for [selectedFilter], or null when healthy. */
        @StringRes
        fun loadMoreFailureOf(selectedFilter: YouTube.SearchFilter?): Int? =
            selectedFilter?.value?.let { loadMoreFailures[it] }

        /**
         * Runs `searchSummary` + category filters in structured concurrency so cancelling on a new
         * query aborts ALL child network calls immediately, and commits the VERY FIRST visible
         * snapshot atomically with Top Result already resolved (zero late Top Result layout shift).
         */
        private suspend fun loadAllModeAtomically(
            targetQuery: String,
            nonce: Long,
        ) =
            supervisorScope {
                // Vibra: bound parallel InnerTube search fan-out to prevent self-inflicted 429 bursts on submit.
                val concurrencyGate = Semaphore(MAX_CONCURRENT_SEARCH_REQUESTS)
                val primaryFilters = listOf(FILTER_SONG, FILTER_ARTIST, FILTER_ALBUM)
                val secondaryFilters = activeAllModeFilters.filterNot { it in primaryFilters }

                val affinityDeferred = async { currentLocalAffinity() }
                val summaryDeferred =
                    async {
                        concurrencyGate.withPermit {
                            loadSummaryIfNeeded(targetQuery, nonce)
                        }
                    }
                val primaryJobs =
                    primaryFilters.map { allModeFilter ->
                        allModeFilter to
                            async {
                                concurrencyGate.withPermit {
                                    loadFilterIfNeeded(targetQuery, allModeFilter, nonce)
                                }
                            }
                    }
                val secondaryJobs =
                    secondaryFilters.map { allModeFilter ->
                        allModeFilter to
                            async {
                                concurrencyGate.withPermit {
                                    loadFilterIfNeeded(targetQuery, allModeFilter, nonce)
                                }
                            }
                    }
                val filterJobs = primaryJobs + secondaryJobs

                // Wait for local affinity & searchSummary first (bounded timeout) so Top Result
                // and local listening preferences are decided BEFORE emitting the first snapshot.
                withTimeoutOrNull(SUMMARY_ATOMIC_WAIT_MS) {
                    affinityDeferred.await()
                    summaryDeferred.await()
                }
                if (query != targetQuery || requestNonce != nonce) return@supervisorScope

                // Brief coalesce window for fast category filters already close to finishing.
                withTimeoutOrNull(FILTER_COALESCE_WINDOW_MS) {
                    primaryJobs.forEach { (_, job) -> job.await() }
                }
                if (query != targetQuery || requestNonce != nonce) return@supervisorScope

                // Commit the initial atomic snapshot (Top Result + initial sections together).
                publishOverviewSnapshot(targetQuery, isInitialCommit = !_allSnapshot.value.hasInitialCommit, expectedNonce = nonce)

                // Let remaining slower filters finish in background; each merges safely according to
                // SearchStabilityCoordinator's pre/post-interaction phase.
                filterJobs.forEach { (_, job) ->
                    launch {
                        job.await()
                        if (query == targetQuery && requestNonce == nonce) {
                            publishOverviewSnapshot(targetQuery, isInitialCommit = false, expectedNonce = nonce)
                        }
                    }
                }
                launch {
                    summaryDeferred.await()
                    if (query == targetQuery && requestNonce == nonce) {
                        publishOverviewSnapshot(targetQuery, isInitialCommit = false, expectedNonce = nonce)
                    }
                }
            }

        private suspend fun publishOverviewSnapshot(
            targetQuery: String,
            isInitialCommit: Boolean,
            expectedNonce: Long = requestNonce,
        ) {
            if (query != targetQuery || requestNonce != expectedNonce) return
            val publishSeq = ++overviewPublishSeq
            val songs = viewStateMap[FILTER_SONG.value]?.items.orEmpty()
            val artists = viewStateMap[FILTER_ARTIST.value]?.items.orEmpty()
            val albums = viewStateMap[FILTER_ALBUM.value]?.items.orEmpty()
            val playlists = combinedPlaylistItems()
            val currentSummary = summaryPage
            val recommended = seededRecommendedItems
            val affinity = cachedLocalAffinity
            val incoming =
                withContext(computeDispatcher) {
                    val topResult = resolveTopResult(targetQuery, currentSummary, requireLiveConfidence = false)
                    buildSearchOverview(
                        topResult = topResult,
                        summaryPage = currentSummary,
                        songsFromFilter = songs,
                        artistsFromFilter = artists,
                        albumsFromFilter = albums,
                        playlistsFromFilter = playlists,
                        recommendedItems = recommended,
                        query = targetQuery,
                        affinity = affinity,
                    )
                }
            if (query != targetQuery || requestNonce != expectedNonce || publishSeq != overviewPublishSeq || !incoming.hasAnyResult) return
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
                if (hasPlaylistItems()) return null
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
            cancelLoadMore()
            failedLoads.clear()
            if (filter.value?.value == EXTERNAL_FILTER_VALUE) {
                externalLoaded = false
            }
            if (query.isNotBlank()) {
                loadRequests.value = SearchLoadRequest(query = query, filter = filter.value, nonce = ++requestNonce)
            }
        }

        private suspend fun loadExternalIfNeeded(
            targetQuery: String,
            nonce: Long,
        ) {
            if (externalLoaded || externalLoading || nonce != requestNonce) return
            externalLoading = true
            try {
                val results = gateway.searchExternalCatalogs(targetQuery)
                if (query == targetQuery && requestNonce == nonce) {
                    externalTracks = results
                    externalLoaded = true
                }
            } finally {
                if (requestNonce == nonce) {
                    externalLoading = false
                }
            }
        }

        companion object {
            const val EXTERNAL_FILTER_VALUE = "VIBRA_EXTERNAL"
            const val COMBINED_PLAYLISTS_FILTER_VALUE = "VIBRA_PLAYLISTS"
            private const val HYBRID_SEARCH_COALESCE_WINDOW_MS = 150L
            private const val SUMMARY_ATOMIC_WAIT_MS = 1_400L
            private const val FILTER_COALESCE_WINDOW_MS = 120L
            private const val MAX_CONCURRENT_SEARCH_REQUESTS = 3
            private const val LOCAL_AFFINITY_TTL_MS = 30_000L
            const val LIVE_DEBOUNCE_MS = 260L
        }

        private fun recordFailure(
            key: String,
            error: Throwable,
        ) {
            if (error is CancellationException) return
            gateway.logFailure(key, error)
            failedLoads[key] = searchErrorMessageRes(error)
        }

        private suspend fun loadSummaryIfNeeded(
            targetQuery: String,
            nonce: Long,
        ) {
            if (summaryPage != null || summaryLoadingNonce == nonce || requestNonce != nonce) return

            summaryLoadingNonce = nonce
            failedLoads.remove(SUMMARY_LOAD)
            try {
                gateway
                    .searchSummary(targetQuery)
                    .onSuccess {
                        if (query != targetQuery || requestNonce != nonce) return@onSuccess
                        val aiContentFilterPolicy = gateway.loadAiPolicy()
                        val hideExplicit = gateway.readHideExplicit()
                        val hideVideo = gateway.readHideVideo()
                        val filteredSummary =
                            withContext(computeDispatcher) {
                                val contentFilteredPage =
                                    it
                                        .filterExplicit(hideExplicit)
                                        .filterVideo(hideVideo)
                                contentFilteredPage.copy(
                                    summaries =
                                        contentFilteredPage.summaries.mapNotNull { summary ->
                                            summary
                                                .copy(items = gateway.applyAiFilter(summary.items, aiContentFilterPolicy))
                                                .takeIf { filtered -> filtered.items.isNotEmpty() }
                                        },
                                )
                            }
                        if (query != targetQuery || requestNonce != nonce) return@onSuccess
                        summaryPage = filteredSummary
                    }.onFailure {
                        if (query == targetQuery && requestNonce == nonce) recordFailure(SUMMARY_LOAD, it)
                    }
            } finally {
                if (summaryLoadingNonce == nonce) {
                    summaryLoadingNonce = -1L
                }
            }
        }

        private suspend fun loadFilterIfNeeded(
            currentQuery: String,
            filter: YouTube.SearchFilter,
            nonce: Long,
        ) {
            val filterKey = filter.value
            val loadingToken = nonce to filterKey
            if (requestNonce != nonce || viewStateMap.containsKey(filterKey) || !loadingFilters.add(loadingToken)) return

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
                                    gateway.findMissingSearchAlbums(currentQuery)
                                }.getOrDefault(emptyList())
                            }
                        } else {
                            null
                        }

                    gateway
                        .search(currentQuery, filter)
                        .onSuccess { result ->
                            if (query != currentQuery || requestNonce != nonce) return@onSuccess
                            val aiContentFilterPolicy = gateway.loadAiPolicy()
                            // Vibra: never filter out videos when the user explicitly selected FILTER_VIDEO.
                            val hideExplicit = gateway.readHideExplicit()
                            val hideVideo = filter != FILTER_VIDEO && gateway.readHideVideo()
                            val coalescedHybrid =
                                if (hybridDeferred != null) {
                                    withTimeoutOrNull(HYBRID_SEARCH_COALESCE_WINDOW_MS) {
                                        hybridDeferred.await()
                                    }
                                } else {
                                    null
                                }
                            val needsAffinity = filter == FILTER_SONG || filter == FILTER_ARTIST || filter == FILTER_ALBUM
                            val affinity = if (needsAffinity) currentLocalAffinity() else SearchLocalAffinity.EMPTY
                            val personalizedInitial =
                                withContext(computeDispatcher) {
                                    val baseItems =
                                        gateway.applyAiFilter(
                                            result.items
                                                .distinctBy { it.id }
                                                .filterExplicit(hideExplicit)
                                                .filterVideo(hideVideo),
                                            aiContentFilterPolicy,
                                        )
                                    val mergedInitial =
                                        if (!coalescedHybrid.isNullOrEmpty()) {
                                            val existingYtmAlbums = baseItems.filterIsInstance<AlbumItem>()
                                            val missing =
                                                app.vibra.hybrid.HybridAlbumResolver.filterMissingAlbumItemsFromYtm(
                                                    external = coalescedHybrid,
                                                    existingYtmAlbums = existingYtmAlbums,
                                                )
                                            (baseItems + missing).distinctBy { it.id }
                                        } else {
                                            baseItems
                                        }
                                    if (needsAffinity) {
                                        boostByLocalAffinity(currentQuery, mergedInitial, affinity)
                                    } else {
                                        mergedInitial
                                    }
                                }

                            if (query != currentQuery || requestNonce != nonce) return@onSuccess
                            viewStateMap[filterKey] = ItemsPage(personalizedInitial, result.continuation)

                            // Late hybrid arrival after 150ms coalesce window: strictly APPEND at bottom (zero layout shift).
                            if (hybridDeferred != null && coalescedHybrid == null) {
                                launch {
                                    val lateHybrid = runCatching { hybridDeferred.await() }.getOrDefault(emptyList())
                                    if (lateHybrid.isEmpty() || query != currentQuery || requestNonce != nonce) return@launch
                                    val latestPage = viewStateMap[filterKey] ?: return@launch
                                    val mergedLate =
                                        withContext(computeDispatcher) {
                                            val currentAlbums = latestPage.items.filterIsInstance<AlbumItem>()
                                            val missing =
                                                app.vibra.hybrid.HybridAlbumResolver.filterMissingAlbumItemsFromYtm(
                                                    external = lateHybrid,
                                                    existingYtmAlbums = currentAlbums,
                                                )
                                            if (missing.isNotEmpty()) {
                                                (latestPage.items + missing).distinctBy { it.id }
                                            } else {
                                                null
                                            }
                                        }
                                    if (mergedLate != null && query == currentQuery && requestNonce == nonce) {
                                        val refreshedPage = viewStateMap[filterKey] ?: latestPage
                                        viewStateMap[filterKey] =
                                            if (refreshedPage.items === latestPage.items) {
                                                refreshedPage.copy(items = mergedLate)
                                            } else {
                                                refreshedPage.copy(items = (refreshedPage.items + mergedLate).distinctBy { it.id })
                                            }
                                        publishOverviewSnapshot(currentQuery, isInitialCommit = false, expectedNonce = nonce)
                                    }
                                }
                            }
                        }.onFailure {
                            hybridDeferred?.cancel()
                            if (query == currentQuery && requestNonce == nonce) recordFailure(filterKey, it)
                        }
                }
            } finally {
                loadingFilters.remove(loadingToken)
            }
        }

        fun loadMore(isRetry: Boolean = false) {
            val selectedKey = filter.value?.value ?: return
            if (!isRetry && loadMoreFailures.containsKey(selectedKey)) return
            if (loadingMoreFilters[selectedKey] == true) return
            val filterKey =
                when (selectedKey) {
                    COMBINED_PLAYLISTS_FILTER_VALUE ->
                        when {
                            // Paginate the tail source (Community) so new items append at the bottom without
                            // splicing above already-visible Community rows; paginate Featured only if Community is empty.
                            viewStateMap[FILTER_COMMUNITY_PLAYLIST.value]?.continuation != null ->
                                FILTER_COMMUNITY_PLAYLIST.value
                            viewStateMap[FILTER_COMMUNITY_PLAYLIST.value]?.items.isNullOrEmpty() &&
                                viewStateMap[FILTER_FEATURED_PLAYLIST.value]?.continuation != null ->
                                FILTER_FEATURED_PLAYLIST.value
                            else -> return
                        }
                    else -> selectedKey
                }
            val viewState = viewStateMap[filterKey] ?: return
            val continuation = viewState.continuation ?: return
            val targetQuery = query
            val targetNonce = requestNonce
            val myLoadMoreNonce = ++loadMoreNonce

            loadMoreFailures.remove(selectedKey)
            loadingMoreFilters[selectedKey] = true
            loadMoreJob?.cancel()
            loadMoreJob =
                scope.launch {
                    try {
                        val searchResult =
                            gateway
                                .searchContinuation(continuation)
                                .onFailure { error ->
                                    if (error is CancellationException) throw error
                                    if (query == targetQuery && requestNonce == targetNonce && loadMoreNonce == myLoadMoreNonce) {
                                        gateway.logLoadMoreFailure(filterKey, error)
                                        loadMoreFailures[selectedKey] = searchErrorMessageRes(error)
                                    }
                                }.getOrNull() ?: return@launch
                        if (query != targetQuery || requestNonce != targetNonce || loadMoreNonce != myLoadMoreNonce) return@launch
                        val aiContentFilterPolicy = gateway.loadAiPolicy()
                        val hideExplicit = gateway.readHideExplicit()
                        val hideVideo = filterKey != FILTER_VIDEO.value && gateway.readHideVideo()
                        val latestState = viewStateMap[filterKey] ?: viewState
                        val (continuedItems, preMergedItems) =
                            withContext(computeDispatcher) {
                                val filtered =
                                    gateway.applyAiFilter(
                                        searchResult.items
                                            .filterExplicit(hideExplicit)
                                            .filterVideo(hideVideo),
                                        aiContentFilterPolicy,
                                    )
                                filtered to (latestState.items + filtered).distinctBy { it.id }
                            }
                        if (query != targetQuery || requestNonce != targetNonce || loadMoreNonce != myLoadMoreNonce) return@launch
                        val currentItems = viewStateMap[filterKey]?.items ?: latestState.items
                        val mergedItems =
                            if (currentItems === latestState.items) {
                                preMergedItems
                            } else {
                                (currentItems + continuedItems).distinctBy { it.id }
                            }
                        viewStateMap[filterKey] =
                            ItemsPage(
                                mergedItems,
                                searchResult.continuation,
                            )
                    } finally {
                        if (requestNonce == targetNonce && loadMoreNonce == myLoadMoreNonce) {
                            loadingMoreFilters.remove(selectedKey)
                        }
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
