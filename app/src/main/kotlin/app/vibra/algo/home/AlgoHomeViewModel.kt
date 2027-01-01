/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.home

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import dagger.hilt.android.qualifiers.ApplicationContext
import app.vibra.algo.AlgoEngine
import app.vibra.algo.AlgoTuning
import app.vibra.algo.db.AlgoHomeImpression
import app.vibra.algo.features.SongFeatures
import app.vibra.algo.profile.bucketOf
import app.vibra.algo.score.Candidate
import app.vibra.algo.score.ScoreContext
import app.vibra.algo.score.arrange
import app.vibra.algo.score.score
import app.vibra.canvas.AppleArtistArtRepository
import app.vibra.canvas.ArtistUpcomingReleaseRepository
import app.vibra.canvas.FollowedArtistUpcoming
import app.vibra.domain.playback.PlaybackFacade
import app.vibra.home.HomeFeedBlender
import app.vibra.home.HomeFeedFreshnessContext
import app.vibra.home.HomeShelf
import app.vibra.home.HomeShelfImpressionTracker
import app.vibra.home.HomeShelfItem
import app.vibra.home.HomeShelfSource
import app.vibra.home.SpotifyArtistLookup
import app.vibra.home.SpotifyHomeActionResolver
import app.vibra.home.SpotifyHomeRepository
import app.vibra.spotify.db.SpotifyMatchCache
import app.vibra.ui.components.VibraLikedSongsCoverUri
import app.vibra.ui.home.ForYouExposureTracker
import app.vibra.ui.home.HomeBlock
import app.vibra.ui.home.HomeComposedFeed
import app.vibra.ui.home.HomeComposerLabels
import app.vibra.ui.home.HomeCompositionInput
import app.vibra.ui.home.HomeFavoritePlaylistBundle
import app.vibra.ui.home.HomeFeedSessionLedger
import app.vibra.ui.home.HomeItemTarget
import app.vibra.ui.home.HomeLayoutComposer
import app.vibra.ui.theme.VibraEmotionalShapes
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.ArtistSortType
import moe.rukamori.archivetune.constants.HomeStyle
import moe.rukamori.archivetune.constants.InnerTubeCookieKey
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.LocalItem
import moe.rukamori.archivetune.extensions.hasBlockedArtist
import moe.rukamori.archivetune.home.HomeUiState
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.innertube.pages.HomePage
import moe.rukamori.archivetune.innertube.utils.hasYouTubeLoginCookie
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.models.SimilarRecommendation
import moe.rukamori.archivetune.spotify.SpotifyMapper
import moe.rukamori.archivetune.spotify.models.SpotifyAlbum
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeed
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem
import moe.rukamori.archivetune.utils.dataStore
import timber.log.Timber
import javax.inject.Inject

/**
 * Holds the engine's plan for the Home, including transparent YouTube + Spotify feed blending.
 *
 * The plan belongs to one load of the feed ([feedId]): the shelves of that load are blended and
 * ranked once and the engine's own blocks are picked once. Shelves that arrive later by scrolling
 * keep the feed's order, and if Spotify arrives after the listener has started scrolling, its
 * shelves are blended strictly below the fold so the Home never reshuffles under the finger.
 */
@HiltViewModel
class AlgoHomeViewModel
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val algo: AlgoEngine,
        private val database: MusicDatabase,
        private val spotifyHome: SpotifyHomeRepository,
        private val spotifyActions: SpotifyHomeActionResolver,
    ) : ViewModel() {
        private val _plan = MutableStateFlow(AlgoHomePlan.EMPTY)
        val plan: StateFlow<AlgoHomePlan> = _plan.asStateFlow()

        /** Personalized Spotify Home feed (null when Spotify is disconnected or unavailable). */
        val spotifyFeed: StateFlow<SpotifyHomeFeed?> = spotifyHome.feed

        /** Recent releases from artists followed on Spotify (What's New feed). */
        val spotifyNewReleases: StateFlow<List<SpotifyAlbum>> = spotifyHome.newReleases

        private val _upcomingReleases = MutableStateFlow<List<FollowedArtistUpcoming>>(emptyList())

        /** Announced upcoming releases from the listener's followed (bookmarked) artists. */
        val upcomingReleases: StateFlow<List<FollowedArtistUpcoming>> = _upcomingReleases.asStateFlow()

        private val _composedFeed = MutableStateFlow<HomeComposedFeed?>(null)

        /**
         * Off-main-thread composed Mobile Homepage feed with strict Append-Only Session Lock.
         * Never reorders or shifts committed blocks when async sources (Spotify, similar shelves,
         * LoadMore, upcoming releases) arrive later in the same session.
         */
        val composedFeed: StateFlow<HomeComposedFeed?> = _composedFeed.asStateFlow()

        private val upcomingRefreshNonce = MutableStateFlow(0)
        private val sessionLedger = HomeFeedSessionLedger()
        private val forYouExposure = ForYouExposureTracker()
        private val shelfImpressions = HomeShelfImpressionTracker()
        private val impressionLedger =
            HomeImpressionLedger(
                recentClickGraceMs = RECENT_CLICK_GRACE_MS,
                maxIgnoredCount = MAX_IGNORED_COUNT,
            )
        private val impressionLoadMutex = Mutex()
        private var impressionFlushJob: Job? = null
        private val composeMutex = Mutex()
        private val planMutex = Mutex()
        private val planGeneration = AtomicLong(0L)
        private val composedSessionNonce = AtomicInteger(0)
        private val _composedSessionNonceState = MutableStateFlow(0L)
        val composedSessionNonceState: StateFlow<Long> = _composedSessionNonceState.asStateFlow()
        private var cachedLocalExtrasSession: String? = null
        private var cachedFavoriteBundle: HomeFavoritePlaylistBundle? = null
        private var cachedLocalQuickAccess: List<LocalItem> = emptyList()
        private var lastRecordedSlot0Session: String? = null
        private var lastSessionRotateAtMs: Long = System.currentTimeMillis()
        private var lastSessionBucket: Int = bucketOf(System.currentTimeMillis())
        @Volatile private var committedHadSpotify: Boolean = false
        @Volatile private var committedWasCached: Boolean = false
        @Volatile private var sessionAwaitingFreshCommit: Boolean = false
        private var lastComposeRequestKey: Int = 0
        private var composeJob: Job? = null

        @Volatile private var initialized = false
        @Volatile private var lastPlanBuiltWithCachedFallback = false
        @Volatile private var feedId: String? = null
        @Volatile private var rankedFirstPageKeys = emptySet<String>()
        @Volatile private var rankedSimilarKeys = emptySet<String>()
        @Volatile private var appliedSpotifySignature: String? = null
        private var job: Job? = null

        private val _pipelineInput = MutableStateFlow<HomePipelineInput?>(null)
        private var pipelineWasRefreshing: Boolean = false
        private var pendingVibraRefreshReset: Boolean = false
        @Volatile private var visibleShelfPrefixReader: () -> Int = { 0 }
        @Volatile private var isAtTopReader: () -> Boolean = { true }
        @Volatile private var lastObservedResetEpoch: Long = algo.resetEpoch.value

        init {
            // Hydrate persistent Home impression ledger off the main thread.
            viewModelScope.launch(Dispatchers.IO) {
                loadPersistentImpressionsIfNeeded()
            }

            // React to personalization master switch, mode changes, and full engine resets cleanly
            // without committing a stale plan into the append-only HomeFeedSessionLedger.
            viewModelScope.launch {
                combine(algo.enabled, algo.mode, algo.resetEpoch) { enabled, mode, epoch ->
                    Triple(enabled, mode, epoch)
                }.distinctUntilChanged().drop(1).collect { (_, _, epoch) ->
                    val wasReset = epoch != lastObservedResetEpoch
                    lastObservedResetEpoch = epoch
                    if (wasReset) {
                        clearPersistentImpressionsInMemory()
                        shelfImpressions.clear()
                    }
                    _plan.value = AlgoHomePlan.EMPTY
                    resetComposedSession(recordExposure = false)
                }
            }

            // React immediately when artists are blocked or unblocked so Slot 0 Quick Access
            // (Speed Dial) and committed feed blocks drop newly blocked artists cleanly.
            viewModelScope.launch {
                database
                    .blockedArtistIds()
                    .map { it.toSet() }
                    .distinctUntilChanged()
                    .flowOn(Dispatchers.IO)
                    .drop(1)
                    .collect {
                        _plan.value = AlgoHomePlan.EMPTY
                        resetComposedSession(recordExposure = false)
                    }
            }

            viewModelScope.launch {
                val followedFlow =
                    database
                        .artistsBookmarked(ArtistSortType.PLAY_TIME, descending = true)
                        .map { list ->
                            list
                                .asSequence()
                                .filter { it.artist.name.isNotBlank() }
                                .take(MAX_FOLLOWED_ARTISTS_FOR_UPCOMING)
                                .map { it.id to it.artist.name }
                                .toList()
                        }.distinctUntilChanged()

                combine(followedFlow, upcomingRefreshNonce) { artists, _ -> artists }
                    .collectLatest { artists ->
                        if (artists.isEmpty()) {
                            _upcomingReleases.value = emptyList()
                            return@collectLatest
                        }
                        val queries =
                            artists.map { (id, name) ->
                                val appleId = AppleArtistArtRepository.shared.cached(id)?.appleArtistId
                                Triple(id, name, appleId)
                            }
                        val resolved =
                            ArtistUpcomingReleaseRepository.shared.upcomingForArtists(
                                artists = queries,
                                maxConcurrency = 3,
                                limit = MAX_HOME_UPCOMING_RELEASES,
                            )
                        _upcomingReleases.value = resolved
                    }
            }

            // Reactive Algo v2 + Spotify Home plan blending (runs in viewModelScope without Compose round-trips)
            viewModelScope.launch {
                val planTrigger =
                    _pipelineInput
                        .map { input ->
                            input?.let {
                                PlanTriggerSnapshot(
                                    homeStyle = it.homeStyle,
                                    feedId = it.feedId,
                                    isRefreshing = it.homeUi?.isRefreshing == true,
                                    selectedChip = it.homeUi?.selectedChip,
                                    similarSize = it.homeUi?.similarRecommendations?.size ?: 0,
                                    forgottenEmpty = it.homeUi?.forgottenFavorites?.isEmpty(),
                                    showingCachedHome = it.showingCachedHome,
                                )
                            }
                        }.distinctUntilChanged()

                combine(
                    planTrigger,
                    _composedSessionNonceState,
                    spotifyFeed,
                    spotifyNewReleases,
                ) { trigger, _, spFeed, spNewReleases ->
                    Triple(trigger, spFeed, spNewReleases)
                }.collect { (trigger, spFeed, spNewReleases) ->
                    if (trigger == null) return@collect
                    val ui = _pipelineInput.value?.homeUi ?: return@collect
                    if (ui.isRefreshing) return@collect
                    if (ui.selectedChip != null &&
                        (trigger.homeStyle == HomeStyle.CLASSIC || HomeLayoutComposer.isPodcastKeyword(ui.selectedChip.title))
                    ) {
                        return@collect
                    }
                    updateFromHomeUi(
                        homeUi = ui,
                        feedId = trigger.feedId,
                        spotifyFeed = spFeed,
                        visibleShelfPrefix = visibleShelfPrefixReader(),
                        spotifyNewReleases = spNewReleases,
                        showingCachedHome = trigger.showingCachedHome,
                    )
                }
            }

            // Auto-rotate top shelves across the day (>2h or time-of-day shift) when user is at top.
            viewModelScope.launch {
                _pipelineInput
                    .map { input ->
                        if (input != null &&
                            input.homeStyle == HomeStyle.VIBRA &&
                            input.homeUi != null &&
                            !input.homeUi.isRefreshing &&
                            !input.showingCachedHome
                        ) {
                            input.homeUi
                        } else {
                            null
                        }
                    }.distinctUntilChanged()
                    .collect { readyUi ->
                        if (readyUi != null) {
                            maybeRotateForFreshness(isAtTop = isAtTopReader())
                        }
                    }
            }

            // Reactive off-main-thread Append-Only Mobile Homepage composition (no Compose LaunchedEffect ping-pong)
            viewModelScope.launch {
                val sourcesFlow =
                    combine(
                        _composedSessionNonceState,
                        _plan,
                        spotifyFeed,
                        spotifyNewReleases,
                        _upcomingReleases,
                    ) { nonce, plan, spFeed, spNewReleases, upcoming ->
                        ComposeSourcesSnapshot(
                            nonce = nonce,
                            plan = plan,
                            spotifyFeed = spFeed,
                            spotifyNewReleases = spNewReleases,
                            upcomingReleases = upcoming,
                        )
                    }

                combine(_pipelineInput, sourcesFlow) { input, sources ->
                    input to sources
                }.collect { (input, sources) ->
                    if (input == null || input.homeStyle != HomeStyle.VIBRA) return@collect
                    val ui = input.homeUi
                    if (ui?.isRefreshing == true) return@collect
                    if (!(input.separatePodcasts && input.isPodcastMode) && ui?.selectedChip != null) {
                        return@collect
                    }
                    updateComposedFeed(
                        homeUi = ui,
                        feedId = input.feedId,
                        plan = sources.plan,
                        spotifyFeed = sources.spotifyFeed,
                        upcomingReleases = sources.upcomingReleases,
                        separatePodcasts = input.separatePodcasts,
                        isPodcastMode = input.isPodcastMode,
                        labels = input.labels,
                        isAtTop = isAtTopReader(),
                        showingCachedHome = input.showingCachedHome,
                    )
                }
            }
        }

        /**
         * Registers lightweight scroll-position readers from the UI without retaining a
         * [androidx.compose.foundation.lazy.LazyListState] past composition disposal.
         */
        fun attachScrollStateReaders(
            visibleShelfPrefix: () -> Int,
            isAtTop: () -> Boolean,
        ) {
            visibleShelfPrefixReader = visibleShelfPrefix
            isAtTopReader = isAtTop
        }

        fun clearScrollStateReaders() {
            visibleShelfPrefixReader = { 0 }
            isAtTopReader = { true }
        }

        /**
         * Pushes external Home UI inputs into the internal reactive pipeline, eliminating the need
         * for Compose screens to collect [plan], [spotifyFeed], [spotifyNewReleases],
         * [upcomingReleases], or [composedSessionNonceState] just to drive side effects.
         */
        fun syncHomePipeline(
            homeStyle: HomeStyle,
            homeUi: HomeUiState?,
            feedId: String?,
            showingCachedHome: Boolean,
            separatePodcasts: Boolean,
            isPodcastMode: Boolean,
            labels: HomeComposerLabels,
        ) {
            val vmIsRefreshing = homeUi?.isRefreshing == true
            if (vmIsRefreshing) {
                pipelineWasRefreshing = true
            } else if (pipelineWasRefreshing) {
                pipelineWasRefreshing = false
                if (homeStyle == HomeStyle.VIBRA) {
                    pendingVibraRefreshReset = false
                    resetComposedSession(recordExposure = true)
                } else {
                    pendingVibraRefreshReset = true
                }
            } else if (homeStyle == HomeStyle.VIBRA && pendingVibraRefreshReset) {
                pendingVibraRefreshReset = false
                resetComposedSession(recordExposure = true)
            }

            _pipelineInput.value =
                HomePipelineInput(
                    homeStyle = homeStyle,
                    homeUi = homeUi,
                    feedId = feedId,
                    showingCachedHome = showingCachedHome,
                    separatePodcasts = separatePodcasts,
                    isPodcastMode = isPodcastMode,
                    labels = labels,
                )
        }

        private fun currentAlgoConfigHash(): Int {
            var h = if (algo.active) 17 else 31
            h = 31 * h + algo.currentMode.ordinal
            h = 31 * h + algo.resetEpoch.value.hashCode()
            return h
        }

        private suspend fun loadPersistentImpressionsIfNeeded() {
            if (impressionLedger.isLoaded || database.isClosed) return
            impressionLoadMutex.withLock {
                if (impressionLedger.isLoaded || database.isClosed) return
                val since = System.currentTimeMillis() - AlgoTuning.HOME_IMPRESSION_RETENTION_MS
                val rows =
                    runCatching {
                        if (database.isClosed) emptyList() else database.algo.homeImpressionsSince(since)
                    }.getOrElse { err ->
                        if (err is CancellationException) throw err
                        emptyList()
                    }
                impressionLedger.hydrateFromDatabase(rows)
            }
        }

        private fun clearPersistentImpressionsInMemory() {
            impressionFlushJob?.cancel()
            impressionFlushJob = null
            impressionLedger.clear()
        }

        private fun snapshotIgnoredItemCounts(nowMs: Long): Map<String, Int> =
            impressionLedger.snapshotIgnoredCounts(
                nowMs = nowMs,
                cooldownMs = AlgoTuning.HOME_IMPRESSION_COOLDOWN_MS,
            )

        private fun buildFreshnessContext(
            nowMs: Long,
            refreshSeed: Long,
            algoActive: Boolean,
        ): HomeFeedFreshnessContext {
            if (!algoActive) return HomeFeedFreshnessContext.NONE
            val base = shelfImpressions.snapshot(nowMs = nowMs, refreshSeed = refreshSeed)
            val preset = algo.currentMode.profile()
            val ignored = snapshotIgnoredItemCounts(nowMs)
            return base.copy(
                ignoredItemCounts = ignored,
                ignorePenaltyStep = preset.ignorePenaltyStep,
                ignoreCooldownThreshold = preset.ignoreCooldownCount,
            )
        }

        /**
         * Records lingered visible Home blocks (excluding QuickAccessRow) once per session so
         * persistently ignored albums/playlists gradually cool down across app restarts.
         */
        fun recordVisibleBlocks(
            blocks: List<HomeBlock>,
            sessionId: String,
        ) {
            if (!algo.active || blocks.isEmpty()) return
            val keys = extractCanonicalKeys(blocks)
            if (keys.isEmpty()) return
            recordVisibleCanonicalKeys(keys, sessionId)
        }

        /** Records lingered visible Home shelf items (Classic & Tablet Home) once per session. */
        fun recordVisibleShelfItems(
            items: List<HomeShelfItem>,
            sessionId: String,
        ) {
            if (!algo.active || items.isEmpty()) return
            val keys = items.mapNotNull(HomeFeedBlender::canonicalIdentityKey)
            if (keys.isEmpty()) return
            recordVisibleCanonicalKeys(keys, sessionId)
        }

        /** Resets the ignore counter for an item the listener explicitly tapped or played. */
        fun recordTargetInteraction(target: HomeItemTarget) {
            if (!algo.active) return
            val key = HomeFeedBlender.canonicalIdentityKey(target) ?: return
            recordCanonicalClick(key)
        }

        /** Resets the ignore counter for a Classic/Tablet shelf item the listener clicked. */
        fun recordShelfItemInteraction(item: HomeShelfItem) {
            if (!algo.active) return
            val key = HomeFeedBlender.canonicalIdentityKey(item) ?: return
            recordCanonicalClick(key)
        }

        private fun recordVisibleCanonicalKeys(
            keys: List<String>,
            sessionId: String,
        ) {
            val changed =
                impressionLedger.recordVisible(
                    keys = keys,
                    sessionId = sessionId,
                    nowMs = System.currentTimeMillis(),
                )
            if (changed) scheduleImpressionFlush()
        }

        private fun recordCanonicalClick(key: String) {
            impressionLedger.recordClick(key = key, nowMs = System.currentTimeMillis())
            scheduleImpressionFlush()
        }

        private fun scheduleImpressionFlush() {
            impressionFlushJob?.cancel()
            impressionFlushJob =
                viewModelScope.launch(Dispatchers.IO) {
                    delay(IMPRESSION_FLUSH_DEBOUNCE_MS)
                    if (database.isClosed || !algo.active) return@launch
                    // Ensure Room rows are hydrated & merged before flushing pre-load impressions back to Room.
                    loadPersistentImpressionsIfNeeded()
                    val batch = impressionLedger.drainDirtyBatch()
                    if (batch.isNotEmpty()) {
                        runCatching {
                            if (!database.isClosed) database.algo.upsertHomeImpressions(batch)
                        }.onFailure { err ->
                            if (err is CancellationException) throw err
                            Timber.w("Home impression flush failed: %s", err.javaClass.simpleName)
                        }
                    }
                }
        }

        private fun extractCanonicalKeys(blocks: List<HomeBlock>): List<String> {
            val out = ArrayList<String>(blocks.size * 3)
            for (block in blocks) {
                when (block) {
                    is HomeBlock.QuickAccessRow,
                    is HomeBlock.UpcomingReleases,
                    -> Unit
                    is HomeBlock.WideCoverCard ->
                        HomeFeedBlender.canonicalIdentityKey(block.card.target)?.let { out += it }
                    is HomeBlock.WideBleedCard ->
                        HomeFeedBlender.canonicalIdentityKey(block.card.target)?.let { out += it }
                    is HomeBlock.GroupedTracklist ->
                        block.tracks.forEach { track ->
                            HomeFeedBlender.canonicalIdentityKey(track.target)?.let { out += it }
                        }
                    is HomeBlock.ThreeColGrid ->
                        block.items.forEach { card ->
                            HomeFeedBlender.canonicalIdentityKey(card.target)?.let { out += it }
                        }
                    is HomeBlock.BentoOnePlusTwo -> {
                        HomeFeedBlender.canonicalIdentityKey(block.lead.target)?.let { out += it }
                        HomeFeedBlender.canonicalIdentityKey(block.secondaryTop.target)?.let { out += it }
                        HomeFeedBlender.canonicalIdentityKey(block.secondaryBottom.target)?.let { out += it }
                    }
                    is HomeBlock.RhythmicGrid ->
                        block.items.forEach { card ->
                            HomeFeedBlender.canonicalIdentityKey(card.target)?.let { out += it }
                        }
                }
            }
            return out
        }

        /** Triggers a non-blocking Spotify Home refresh alongside YouTube Home refresh. */
        fun refreshSpotifyHome(force: Boolean = true) {
            spotifyHome.refresh(force = force)
        }

        /** Refreshes upcoming releases for followed artists (clears cache when [force] is true). */
        fun refreshUpcomingReleases(force: Boolean = false) {
            if (force) {
                ArtistUpcomingReleaseRepository.shared.clearCache()
            }
            upcomingRefreshNonce.value += 1
        }

        /** Opens any Spotify Home item (Playlist, Album, or Artist) using Vibra's native screens. */
        fun openSpotifyItem(
            item: SpotifyHomeFeedItem,
            navController: NavController,
        ) {
            recordShelfItemInteraction(HomeShelfItem.Spotify(item))
            viewModelScope.launch {
                spotifyActions.open(item, navController)
            }
        }

        /** Starts playback of a Spotify personalized mix (e.g. Daily Mix / daylist in For You). */
        fun playSpotifyMix(
            playlist: SpotifyHomeFeedItem.Playlist,
            playback: PlaybackFacade?,
        ) {
            viewModelScope.launch {
                spotifyActions.playPlaylist(playlist, playback)
            }
        }

        /** Starts direct playback or radio for any Spotify Home item (Playlist, Album, Artist). */
        fun playSpotifyItem(
            item: SpotifyHomeFeedItem,
            playback: PlaybackFacade?,
        ) {
            recordShelfItemInteraction(HomeShelfItem.Spotify(item))
            viewModelScope.launch {
                spotifyActions.playItem(item, playback)
            }
        }

        /** Resolves a long-pressed Spotify Home item to a native context menu or fallback sheet. */
        suspend fun resolveSpotifyContextMenu(item: SpotifyHomeFeedItem): SpotifyHomeActionResolver.ContextMenuTarget =
            spotifyActions.resolveContextMenuTarget(item)

        /**
         * Resets the Append-Only Mobile Homepage session ledger (called on explicit pull-to-refresh
         * or freshness window expiry). Records previously top-exposed shelves into [shelfImpressions]
         * so fresh/rotated content rises to the top on the next composition while keeping the
         * currently rendered [_composedFeed] crisp and interactive until fresh data replaces it.
         */
        fun resetComposedSession(recordExposure: Boolean = true) {
            val now = System.currentTimeMillis()
            if (recordExposure) {
                val previousShelves = _plan.value.blendedShelves
                if (previousShelves.isNotEmpty()) {
                    viewModelScope.launch(Dispatchers.Default) {
                        shelfImpressions.recordTopShelves(previousShelves, nowMs = now)
                    }
                }
            }
            val nextNonce = composedSessionNonce.incrementAndGet()
            _composedSessionNonceState.value = nextNonce.toLong()
            lastSessionRotateAtMs = now
            lastSessionBucket = bucketOf(now)
            composeJob?.cancel()
            composeJob = null
            planGeneration.incrementAndGet()
            job?.cancel()
            job = null
            initialized = false
            lastPlanBuiltWithCachedFallback = false
            appliedSpotifySignature = null
            committedHadSpotify = false
            committedWasCached = false
            sessionAwaitingFreshCommit = true
            lastComposeRequestKey = 0
            cachedLocalExtrasSession = null
            cachedFavoriteBundle = null
            cachedLocalQuickAccess = emptyList()
            lastRecordedSlot0Session = null
            // Note: never call @Synchronized sessionLedger.reset() on the Main Thread!
            // Incrementing composedSessionNonce changes sessionId, so HomeFeedSessionLedger
            // resets cleanly off-main-thread inside composeMutex.withLock on the next compose.
        }

        /**
         * Auto-rotates the Home session when freshness expires (> 2 hours or time-of-day bucket
         * changed) while the user is at the top of the feed, so Home naturally refreshes during the day.
         */
        fun maybeRotateForFreshness(isAtTop: Boolean) {
            if (!isAtTop) return
            val now = System.currentTimeMillis()
            val currentBucket = bucketOf(now)
            val expired = (now - lastSessionRotateAtMs) >= FRESHNESS_ROTATION_MS
            val bucketChanged = currentBucket != lastSessionBucket
            if (expired || bucketChanged) {
                resetComposedSession(recordExposure = true)
            }
        }

        /**
         * Composes or appends blocks into [composedFeed] strictly on [Dispatchers.Default],
         * serialized by [composeMutex] so overlapping updates or rapid consecutive pull-to-refresh
         * cycles can never concurrently mutate [sessionLedger] or emit duplicate keys.
         * Supports partial-failure rendering (e.g. Spotify-only when YouTube fails or is empty).
         */
        fun updateComposedFeed(
            homeUi: HomeUiState?,
            feedId: String?,
            plan: AlgoHomePlan,
            spotifyFeed: SpotifyHomeFeed?,
            upcomingReleases: List<FollowedArtistUpcoming>,
            separatePodcasts: Boolean,
            isPodcastMode: Boolean,
            labels: HomeComposerLabels,
            isAtTop: Boolean = true,
            showingCachedHome: Boolean = false,
        ) {
            val hasYt = homeUi != null
            val hasSpotify =
                (spotifyFeed != null && spotifyFeed.sections.isNotEmpty()) ||
                    spotifyHome.newReleases.value.isNotEmpty()
            if (!hasYt && !hasSpotify && upcomingReleases.isEmpty()) return

            // If we initially composed from disk cache or before Spotify arrived, and the user is
            // still at the top of the Home, allow ONE clean atomic re-compose so Spotify & fresh
            // top shelves surface right below For You instead of being trapped at the bottom.
            // Skip when a fresh session reset is already pending (e.g. Refresh in Classic -> VIBRA)
            // so we never double-reset _plan / nonce in a cascading effect storm.
            val shouldPromoteFreshTop =
                isAtTop &&
                    !sessionAwaitingFreshCommit &&
                    _composedFeed.value != null &&
                    ((committedWasCached && !showingCachedHome) || (!committedHadSpotify && hasSpotify))
            val effectivePlan =
                if (shouldPromoteFreshTop) {
                    // Synchronously reset flags & stale plan BEFORE notifying nonce so LaunchedEffect
                    // re-runs cleanly without self-cancelling in a loop and forces algoHome.update() to recompute.
                    planGeneration.incrementAndGet()
                    job?.cancel()
                    job = null
                    initialized = false
                    _plan.value = AlgoHomePlan.EMPTY
                    committedWasCached = showingCachedHome
                    committedHadSpotify = hasSpotify
                    sessionAwaitingFreshCommit = true
                    val nextNonce = composedSessionNonce.incrementAndGet()
                    cachedLocalExtrasSession = null
                    lastRecordedSlot0Session = null
                    lastComposeRequestKey = 0
                    _composedSessionNonceState.value = nextNonce.toLong()
                    AlgoHomePlan.EMPTY
                } else {
                    plan
                }

            val targetNonce = composedSessionNonce.get()
            val baseId = feedId ?: if (hasSpotify) "spotify_only" else "local_only"
            val sessionId = "${baseId}_r${targetNonce}_${if (separatePodcasts && isPodcastMode) "pod" else "mus"}"
            val expectedConfigHash = currentAlgoConfigHash()
            val isPodcastFilter =
                (separatePodcasts && isPodcastMode) ||
                    HomeLayoutComposer.isPodcastKeyword(homeUi?.selectedChip?.title)

            // When YouTube shelves are present in music mode, wait until updateInternal has emitted
            // the matching AlgoHomePlan for the current (feedId, enabled, mode, resetEpoch) so the
            // append-only HomeFeedSessionLedger never locks a stale or fallback feed.
            if (hasYt && !isPodcastFilter && (effectivePlan.feedId != feedId || effectivePlan.algoConfigHash != expectedConfigHash)) {
                return
            }

            val requestKey =
                computeComposeRequestKey(
                    sessionId = sessionId,
                    homeUi = homeUi,
                    plan = effectivePlan,
                    spotifyFeed = spotifyFeed,
                    upcomingCount = upcomingReleases.size,
                    separatePodcasts = separatePodcasts,
                    isPodcastMode = isPodcastMode,
                    showingCachedHome = showingCachedHome,
                )
            if (requestKey == lastComposeRequestKey && (_composedFeed.value?.sessionId == sessionId || composeJob?.isActive == true)) {
                return
            }
            lastComposeRequestKey = requestKey

            composeJob?.cancel()
            composeJob =
                viewModelScope.launch(Dispatchers.Default) {
                    composeMutex.withLock {
                        ensureActive()
                        if (composedSessionNonce.get() != targetNonce) return@withLock

                        val now = System.currentTimeMillis()
                        val algoActive = algo.active
                        if (algoActive) {
                            loadPersistentImpressionsIfNeeded()
                        }
                        ensureActive()
                        if (composedSessionNonce.get() != targetNonce) return@withLock
                        val freshnessCtx = buildFreshnessContext(nowMs = now, refreshSeed = targetNonce.toLong(), algoActive = algoActive)

                        val (favoriteBundle, localQuickExtras) =
                            if (cachedLocalExtrasSession == sessionId) {
                                cachedFavoriteBundle to cachedLocalQuickAccess
                            } else {
                                loadLocalHomeExtras(
                                    likedTitle = labels.likedTitle,
                                    sessionNonce = targetNonce,
                                    ignoredItemCounts = freshnessCtx.ignoredItemCounts,
                                    ignoreCooldownThreshold = freshnessCtx.ignoreCooldownThreshold,
                                ).also { (fav, extras) ->
                                    cachedLocalExtrasSession = sessionId
                                    cachedFavoriteBundle = fav
                                    cachedLocalQuickAccess = extras
                                }
                            }
                        ensureActive()
                        if (composedSessionNonce.get() != targetNonce) return@withLock

                        val ytSimilarShelves = mapYouTubeSimilarShelves(homeUi?.similarRecommendations.orEmpty())
                        val ytFeedShelves = mapYouTubeFeedShelves(homeUi?.homePage?.sections.orEmpty())
                        val currentNewReleases = spotifyHome.newReleases.value
                        val ytmSignedIn =
                            hasYouTubeLoginCookie(
                                context.dataStore.data.first()[InnerTubeCookieKey].orEmpty(),
                            )
                        val newReleasesTitle = context.getString(R.string.new_releases)
                        val allYtShelves = ytSimilarShelves + ytFeedShelves
                        val blockedArtistNames =
                            if (spotifyFeed != null || currentNewReleases.isNotEmpty()) {
                                withContext(Dispatchers.IO) {
                                    runCatching {
                                        database.algo.blockedArtistNames().mapTo(HashSet()) { it.name }
                                    }.getOrDefault(emptySet())
                                }
                            } else {
                                emptySet()
                            }
                        val spShelvesCount =
                            spotifyFeed?.let { HomeFeedBlender.spotifyFeedToShelves(it, blockedArtistNames).size } ?: 0
                        val resolvedShelves =
                            when {
                                hasYt && effectivePlan.feedId == feedId && effectivePlan.blendedShelves.isNotEmpty() -> {
                                    val handledKeys = effectivePlan.plannedKeys + effectivePlan.blendedShelves.map { it.key }
                                    val paginatedTail = allYtShelves.filter { it.key !in handledKeys }
                                    effectivePlan.blendedShelves + paginatedTail
                                }
                                hasYt && allYtShelves.isNotEmpty() -> {
                                    val spShelves =
                                        spotifyFeed?.let { HomeFeedBlender.spotifyFeedToShelves(it, blockedArtistNames) }.orEmpty()
                                    if (spShelves.isNotEmpty() || currentNewReleases.isNotEmpty()) {
                                        HomeFeedBlender.blendHomeShelves(
                                            youtubeShelves = allYtShelves,
                                            spotifyShelves = spShelves,
                                            profile = null,
                                            bucket = bucketOf(now),
                                            now = now,
                                            ytmSignedIn = ytmSignedIn,
                                            spotifyNewReleases = currentNewReleases,
                                            newReleasesTitle = newReleasesTitle,
                                            freshness = freshnessCtx,
                                            blockedArtistNames = blockedArtistNames,
                                        )
                                    } else {
                                        effectivePlan.order(allYtShelves) { it.key }
                                    }
                                }
                                hasSpotify || currentNewReleases.isNotEmpty() ->
                                    HomeFeedBlender.blendHomeShelves(
                                        youtubeShelves = emptyList(),
                                        spotifyShelves = spotifyFeed?.let { HomeFeedBlender.spotifyFeedToShelves(it, blockedArtistNames) }.orEmpty(),
                                        profile = null,
                                        bucket = bucketOf(now),
                                        now = now,
                                        ytmSignedIn = false,
                                        spotifyNewReleases = currentNewReleases,
                                        newReleasesTitle = newReleasesTitle,
                                        freshness = freshnessCtx,
                                        blockedArtistNames = blockedArtistNames,
                                    )
                                else -> emptyList()
                            }

                        val podcastChipSelected =
                            HomeLayoutComposer.isPodcastKeyword(homeUi?.selectedChip?.title)
                        val rawPodcastShelves =
                            HomeLayoutComposer.extractPodcastShelves(
                                sections = homeUi?.homePage?.sections.orEmpty(),
                                spotifyFeed = spotifyFeed,
                                podcastChipSelected = podcastChipSelected || (separatePodcasts && isPodcastMode),
                                podcastsLabel = labels.podcastsLabel,
                            )

                        ensureActive()
                        if (composedSessionNonce.get() != targetNonce) return@withLock

                        val exposureSnap = forYouExposure.snapshot(now)
                        val seed =
                            (targetNonce.toLong() * 31L) xor
                                (bucketOf(now).toLong() shl 16) xor
                                (now / (30L * 60L * 1_000L))
                        val input =
                            HomeCompositionInput(
                                sessionId = sessionId,
                                speedDialItems = homeUi?.speedDialItems.orEmpty(),
                                keepListening = homeUi?.keepListening.orEmpty(),
                                localQuickAccessExtras = localQuickExtras,
                                quickPicks = homeUi?.quickPicks.orEmpty(),
                                forgottenFavorites = homeUi?.forgottenFavorites.orEmpty(),
                                favoritePlaylist = favoriteBundle,
                                algoSections = effectivePlan.sections,
                                blendedShelves = resolvedShelves,
                                shelfScores = effectivePlan.shelfScores,
                                communitySection = homeUi?.communitySection,
                                rawPodcastShelves = rawPodcastShelves,
                                upcomingReleases = upcomingReleases,
                                separatePodcasts = separatePodcasts,
                                isPodcastMode = isPodcastMode,
                                labels = labels,
                                forYouExposure = exposureSnap,
                                ignoredItemCounts = freshnessCtx.ignoredItemCounts,
                                ignoreCooldownThreshold = freshnessCtx.ignoreCooldownThreshold,
                                nowMs = now,
                                sessionSeed = seed,
                            )
                        val composed = sessionLedger.composeOrAppend(input)
                        ensureActive()
                        if (composedSessionNonce.get() != targetNonce) return@withLock
                        val existing = _composedFeed.value
                        if (
                            existing != null &&
                            existing.blocks.isNotEmpty() &&
                            existing.isPodcastOnlyMode == composed.isPodcastOnlyMode &&
                            composed.blocks.isEmpty()
                        ) {
                            app.vibra.diagnostics.VibraHealthLogger.warn(
                                "HOME",
                                "AlgoHomeViewModel anti-wipe preserved ${existing.blocks.size} composed blocks over empty result",
                            )
                            return@withLock
                        }
                        if (lastRecordedSlot0Session != sessionId) {
                            val slot0 = composed.blocks.firstOrNull() as? HomeBlock.QuickAccessRow
                            if (slot0 != null && slot0.items.isNotEmpty()) {
                                forYouExposure.recordSelection(slot0.items, now)
                                lastRecordedSlot0Session = sessionId
                            }
                        }
                        committedHadSpotify = hasSpotify
                        committedWasCached = showingCachedHome
                        sessionAwaitingFreshCommit = false
                        Timber.tag("VibraHomePipeline").d(
                            "compose ytRaw=%d ytShelves=%d spShelves=%d algoSections=%d resolvedShelves=%d uiBlocks=%d deferred=%d cached=%b",
                            homeUi?.homePage?.sections?.size ?: 0,
                            allYtShelves.size,
                            spShelvesCount,
                            effectivePlan.sections.size,
                            resolvedShelves.size,
                            composed.blocks.size,
                            sessionLedger.deferredCount(),
                            showingCachedHome,
                        )
                        _composedFeed.value = composed
                    }
                }
        }

        private suspend fun loadLocalHomeExtras(
            likedTitle: String,
            sessionNonce: Int = 0,
            ignoredItemCounts: Map<String, Int> = emptyMap(),
            ignoreCooldownThreshold: Int = 3,
        ): Pair<HomeFavoritePlaylistBundle?, List<LocalItem>> =
            withContext(Dispatchers.IO) {
                runCatching {
                    val threshold = ignoreCooldownThreshold.coerceAtLeast(1)
                    val playlists =
                        database
                            .playlistsByUpdatedDateAsc()
                            .first()
                            .asReversed()
                            .filterNot { it.playlist.isHidden }
                    val topAlbums =
                        database
                            .albumsByPlayTimeAsc()
                            .first()
                            .asReversed()
                            .filterNot { it.hasBlockedArtist() }
                            .take(8)
                    val extras = ArrayList<LocalItem>(16)
                    topAlbums.forEach { extras += it }
                    playlists
                        .filter { pl ->
                            pl.playlist.isEditable ||
                                pl.playlist.isLocal ||
                                !HomeFeedBlender.isGenericSeasonalOrHolidayPlaylist(pl.title)
                        }.take(8)
                        .forEach { extras += it }

                    val nonIgnoredPlaylists =
                        playlists.filter { pl ->
                            pl.songCount >= 3 &&
                                (
                                    pl.playlist.isEditable ||
                                        pl.playlist.isLocal ||
                                        !HomeFeedBlender.isGenericSeasonalOrHolidayPlaylist(pl.title)
                                ) &&
                                (HomeFeedBlender.canonicalIdentityKey(pl)?.let { ignoredItemCounts[it] } ?: 0) < threshold
                        }
                    // Prefer user-owned/editable playlists over synced public/editorial playlists.
                    val eligiblePlaylists =
                        nonIgnoredPlaylists
                            .filter { it.playlist.isEditable || it.playlist.isLocal }
                            .ifEmpty { nonIgnoredPlaylists }
                    val candidate =
                        if (eligiblePlaylists.isNotEmpty()) {
                            eligiblePlaylists[sessionNonce.coerceAtLeast(0) % eligiblePlaylists.size.coerceAtMost(4)]
                        } else {
                            null
                        }
                    if (candidate != null) {
                        val tracks =
                            database.playlistSongs(candidate.id).first()
                                .map { it.song }
                                .filter { !it.song.isPodcast && !it.hasBlockedArtist() }
                                .take(3)
                        if (tracks.size >= 3) {
                            val bundle =
                                HomeFavoritePlaylistBundle(
                                    id = candidate.id,
                                    title = candidate.title,
                                    artworkUrl = candidate.thumbnails.firstOrNull() ?: tracks.firstOrNull()?.thumbnailUrl,
                                    target = HomeItemTarget.Local(candidate),
                                    tracks = tracks,
                                    canonicalKey = HomeLayoutComposer.canonicalLocalKey(candidate),
                                )
                            return@withContext bundle to extras
                        }
                    }
                    val liked =
                        database.likedSongsPreview(limit = 16).first()
                            .filter { !it.song.isPodcast && !it.hasBlockedArtist() }
                            .take(3)
                    if (liked.size >= 3) {
                        val bundle =
                            HomeFavoritePlaylistBundle(
                                id = "liked",
                                title = likedTitle,
                                artworkUrl = VibraLikedSongsCoverUri,
                                target = HomeItemTarget.LocalRoute("auto_playlist/liked"),
                                tracks = liked,
                                canonicalKey = "playlist:liked",
                            )
                        return@withContext bundle to extras
                    }
                    null to extras
                }.getOrElse { null to emptyList<LocalItem>() }
            }

        /**
         * Updates the Home plan for the current feed load.
         *
         * @param feedId identifies this load of the feed; a new value starts a new plan.
         * @param firstPage YouTube shelves of the feed's first page.
         * @param similar YouTube "similar to" shelves, which arrive a moment after the feed.
         * @param spotifyFeed personalized Spotify Home feed when connected, else null.
         * @param keepListening local keep-listening items so we avoid duplicating them in shelves.
         * @param showRotation whether to compute the ROTATION block when forgottenFavorites is empty.
         * @param visibleShelfPrefix count of shelves already visible/scrolled past (0 at top of Home).
         */
        /**
         * Off-main-thread entry point for [VibraHomeScreen] that maps [HomeUiState] sections
         * into [HomeShelf] lists on [Dispatchers.Default] before running [update], eliminating
         * synchronous feed filtering/mapping on the Main Thread during style/mode switches.
         */
        fun updateFromHomeUi(
            homeUi: HomeUiState,
            feedId: String?,
            spotifyFeed: SpotifyHomeFeed?,
            visibleShelfPrefix: Int = 0,
            spotifyNewReleases: List<SpotifyAlbum> = spotifyHome.newReleases.value,
            showingCachedHome: Boolean = false,
        ) {
            if (homeUi.isRefreshing) return
            if (HomeLayoutComposer.isPodcastKeyword(homeUi.selectedChip?.title)) return
            val sectionsSnapshot = homeUi.homePage?.sections.orEmpty()
            val similarSnapshot = homeUi.similarRecommendations
            val keepListeningSnapshot = homeUi.keepListening
            val showRotation = homeUi.forgottenFavorites.isEmpty()

            val targetPlanGen = planGeneration.incrementAndGet()
            job?.cancel()
            job =
                viewModelScope.launch(Dispatchers.Default) {
                    val ytSections = mapYouTubeFeedShelves(sectionsSnapshot)
                    val ytSimilar = mapYouTubeSimilarShelves(similarSnapshot)
                    ensureActive()
                    updateInternal(
                        targetPlanGen = targetPlanGen,
                        feedId = feedId,
                        firstPage = ytSections,
                        similar = ytSimilar,
                        spotifyFeed = spotifyFeed,
                        keepListening = keepListeningSnapshot,
                        showRotation = showRotation,
                        visibleShelfPrefix = visibleShelfPrefix,
                        spotifyNewReleases = spotifyNewReleases,
                        showingCachedHome = showingCachedHome,
                    )
                }
        }

        private fun computeComposeRequestKey(
            sessionId: String,
            homeUi: HomeUiState?,
            plan: AlgoHomePlan,
            spotifyFeed: SpotifyHomeFeed?,
            upcomingCount: Int,
            separatePodcasts: Boolean,
            isPodcastMode: Boolean,
            showingCachedHome: Boolean,
        ): Int {
            var h = sessionId.hashCode()
            h = 31 * h + (homeUi?.homePage?.sections?.size ?: 0)
            h = 31 * h + (homeUi?.homePage?.sections?.lastOrNull()?.items?.firstOrNull()?.id?.hashCode() ?: 0)
            h = 31 * h + (homeUi?.selectedChip?.title?.hashCode() ?: 0)
            h = 31 * h + (homeUi?.similarRecommendations?.size ?: 0)
            h = 31 * h + (homeUi?.keepListening?.size ?: 0)
            homeUi?.keepListening?.forEach { h = 31 * h + it.id.hashCode() }
            h = 31 * h + (homeUi?.speedDialItems?.size ?: 0)
            homeUi?.speedDialItems?.forEach { h = 31 * h + it.id.hashCode() }
            h = 31 * h + (homeUi?.communitySection?.featuredCards?.size ?: 0)
            h = 31 * h + plan.blendedShelves.size
            h = 31 * h + plan.sections.size
            h = 31 * h + (plan.feedId?.hashCode() ?: 0)
            h = 31 * h + (plan.algoConfigHash ?: 0)
            h = 31 * h + (spotifyFeed?.sections?.size ?: 0)
            h = 31 * h + spotifyHome.newReleases.value.size
            h = 31 * h + upcomingCount
            h = 31 * h + (if (separatePodcasts) 1 else 0)
            h = 31 * h + (if (isPodcastMode) 1 else 0)
            h = 31 * h + (if (showingCachedHome) 1 else 0)
            return h
        }

        fun update(
            feedId: String?,
            firstPage: List<HomeShelf>,
            similar: List<HomeShelf>,
            spotifyFeed: SpotifyHomeFeed?,
            keepListening: List<LocalItem>,
            showRotation: Boolean,
            visibleShelfPrefix: Int = 0,
            spotifyNewReleases: List<SpotifyAlbum> = spotifyHome.newReleases.value,
            showingCachedHome: Boolean = false,
        ) {
            val targetPlanGen = planGeneration.incrementAndGet()
            job?.cancel()
            job =
                viewModelScope.launch(Dispatchers.Default) {
                    updateInternal(
                        targetPlanGen = targetPlanGen,
                        feedId = feedId,
                        firstPage = firstPage,
                        similar = similar,
                        spotifyFeed = spotifyFeed,
                        keepListening = keepListening,
                        showRotation = showRotation,
                        visibleShelfPrefix = visibleShelfPrefix,
                        spotifyNewReleases = spotifyNewReleases,
                        showingCachedHome = showingCachedHome,
                    )
                }
        }

        private suspend fun updateInternal(
            targetPlanGen: Long,
            feedId: String?,
            firstPage: List<HomeShelf>,
            similar: List<HomeShelf>,
            spotifyFeed: SpotifyHomeFeed?,
            keepListening: List<LocalItem>,
            showRotation: Boolean,
            visibleShelfPrefix: Int = 0,
            spotifyNewReleases: List<SpotifyAlbum> = spotifyHome.newReleases.value,
            showingCachedHome: Boolean = false,
        ) {
            planMutex.withLock {
                currentCoroutineContext().ensureActive()
                if (planGeneration.get() != targetPlanGen) return@withLock
                val spSig = spotifySignature(spotifyFeed, spotifyNewReleases)
                val freshBeforeAlgo =
                    !initialized ||
                        feedId != this.feedId ||
                        (lastPlanBuiltWithCachedFallback && !showingCachedHome)
                val spotifyChanged = spSig != appliedSpotifySignature
                val newSimilar = similar.filter { it.key !in rankedSimilarKeys }

                if (!freshBeforeAlgo && !spotifyChanged && newSimilar.isEmpty() && !lastPlanBuiltWithCachedFallback) return@withLock

                val active = algo.active
                val configHash = currentAlgoConfigHash()
                val algoReady =
                    if (active) {
                        val ready =
                            if (showingCachedHome) {
                                // Vibra: bound AlgoEngine warm-up wait on cached Home so cold TTFD
                                // never stalls behind all 7 Room warm-up queries; upgrades once ready.
                                withTimeoutOrNull(CACHED_HOME_ALGO_READY_TIMEOUT_MS) {
                                    algo.awaitReady()
                                    true
                                } == true
                            } else {
                                algo.awaitReady()
                                true
                            }
                        if (ready) {
                            loadPersistentImpressionsIfNeeded()
                        }
                        ready
                    } else {
                        false
                    }
                val fresh = freshBeforeAlgo || (lastPlanBuiltWithCachedFallback && algoReady)
                if (!fresh && !spotifyChanged && newSimilar.isEmpty()) return@withLock

                initialized = true
                if (fresh) {
                    this.feedId = feedId
                    rankedFirstPageKeys = firstPage.mapTo(HashSet()) { it.key }
                    rankedSimilarKeys = similar.mapTo(HashSet()) { it.key }
                } else if (newSimilar.isNotEmpty()) {
                    rankedSimilarKeys = rankedSimilarKeys + newSimilar.map { it.key }
                }
                appliedSpotifySignature = spSig

                val firstPageYt =
                    (similar + firstPage.filter { it.key in rankedFirstPageKeys })
                        .distinctBy { it.key }

                lastPlanBuiltWithCachedFallback = showingCachedHome && active && !algoReady
                currentCoroutineContext().ensureActive()
                if (planGeneration.get() != targetPlanGen) return@withLock

                val now = System.currentTimeMillis()
                val bucket = bucketOf(now)
                val previous = if (fresh) AlgoHomePlan.EMPTY else _plan.value
                val profile = if (active && algoReady) algo.profile else null
                val ytmSignedIn =
                    hasYouTubeLoginCookie(
                        context.dataStore.data.first()[InnerTubeCookieKey].orEmpty(),
                    )
                val newReleasesTitle = context.getString(R.string.new_releases)

                val (artistLookup, blockedNames) =
                    if (spotifyFeed != null || spotifyNewReleases.isNotEmpty()) {
                        loadSpotifyScoringContext()
                    } else {
                        SpotifyArtistLookup.EMPTY to emptySet()
                    }
                currentCoroutineContext().ensureActive()
                if (planGeneration.get() != targetPlanGen) return@withLock

                val spotifyShelves =
                    spotifyFeed?.let { HomeFeedBlender.spotifyFeedToShelves(it, blockedNames) }.orEmpty()
                val initialSeen = HomeFeedBlender.canonicalKeysForLocalItems(keepListening)

                val freshnessCtx =
                    buildFreshnessContext(
                        nowMs = now,
                        refreshSeed = composedSessionNonce.get().toLong(),
                        algoActive = active && algoReady,
                    )
                val relevanceThreshold =
                    if (active && algoReady && profile != null && profile.size > 0) {
                        HomeFeedBlender.DEFAULT_RELEVANCE_THRESHOLD
                    } else {
                        0.0
                    }

                val blended =
                    when {
                        fresh || visibleShelfPrefix <= 0 || previous.blendedShelves.isEmpty() ->
                            HomeFeedBlender.blendHomeShelves(
                                youtubeShelves = firstPageYt,
                                spotifyShelves = spotifyShelves,
                                profile = profile,
                                bucket = bucket,
                                now = now,
                                artistLookup = artistLookup,
                                initialSeenKeys = initialSeen,
                                ytmSignedIn = ytmSignedIn,
                                spotifyNewReleases = spotifyNewReleases,
                                newReleasesTitle = newReleasesTitle,
                                blockedArtistNames = blockedNames,
                                freshness = freshnessCtx,
                                minRelevanceThreshold = relevanceThreshold,
                            )

                        spotifyChanged && spotifyShelves.isEmpty() && spotifyNewReleases.isEmpty() ->
                            // Spotify disconnected while viewing Home: remove Spotify shelves cleanly.
                            previous.blendedShelves.filter { it.source != HomeShelfSource.SPOTIFY }

                        spotifyChanged ->
                            // Spotify arrived after scrolling: merge strictly below the fold.
                            HomeFeedBlender.mergeLateSpotifyBelowFold(
                                currentShelves = previous.blendedShelves,
                                spotifyShelves = spotifyShelves,
                                lockedPrefixCount = visibleShelfPrefix,
                                profile = profile,
                                bucket = bucket,
                                now = now,
                                artistLookup = artistLookup,
                                initialSeenKeys = initialSeen,
                                ytmSignedIn = ytmSignedIn,
                                spotifyNewReleases = spotifyNewReleases,
                                newReleasesTitle = newReleasesTitle,
                                blockedArtistNames = blockedNames,
                                freshness = freshnessCtx,
                                minRelevanceThreshold = relevanceThreshold,
                            )

                        newSimilar.isNotEmpty() -> {
                            val existingKeys = previous.blendedShelves.mapTo(HashSet()) { it.key }
                            val toAppend = newSimilar.filter { it.key !in existingKeys }
                            HomeFeedBlender.deduplicateShelves(
                                previous.blendedShelves + toAppend,
                                initialSeenKeys = initialSeen,
                            )
                        }

                        else -> previous.blendedShelves
                    }

                val ytScorePairs: List<Pair<String, List<YTItem>>> =
                    firstPageYt.map { shelf ->
                        shelf.key to shelf.items.mapNotNull { (it as? app.vibra.home.HomeShelfItem.YouTube)?.item }
                    }
                val scores =
                    if (active && algoReady) {
                        val computed = scoreShelves(ytScorePairs, algo.profile, bucket, now)
                        if (computed.values.any { it != 0.0 }) computed else emptyMap()
                    } else {
                        emptyMap()
                    }
                val sections =
                    when {
                        !active || !algoReady -> emptyList()
                        fresh -> sections(bucket, now, showRotation)
                        else -> previous.sections
                    }

                val evaluatedKeys =
                    (firstPageYt.map { it.key } + spotifyShelves.map { it.key }).toSet()

                currentCoroutineContext().ensureActive()
                if (planGeneration.get() != targetPlanGen) return@withLock
                _plan.value =
                    AlgoHomePlan(
                        feedId = feedId,
                        algoConfigHash = configHash,
                        shelfScores = scores,
                        sections = sections,
                        blendedShelves = blended,
                        plannedKeys = evaluatedKeys,
                    )
            }
        }

        private suspend fun loadSpotifyScoringContext(): Pair<SpotifyArtistLookup, Set<String>> =
            withContext(Dispatchers.IO) {
                val cachedMatches =
                    runCatching { database.spotifySync.allMatchesForKind(SpotifyMatchCache.KIND_ARTIST) }
                        .getOrDefault(emptyList())
                val bySpotifyId = HashMap<String, String>(cachedMatches.size)
                for (row in cachedMatches) {
                    val localId = row.localId
                    if (!localId.isNullOrBlank()) {
                        bySpotifyId[row.sourceId] = localId
                    }
                }

                val localArtists =
                    runCatching { database.algo.allArtistIdNames() }
                        .getOrDefault(emptyList())
                val byName = HashMap<String, String>(localArtists.size)
                for (artist in localArtists) {
                    val norm = SpotifyMapper.normalizeArtist(artist.name)
                    if (norm.isNotEmpty()) {
                        // Prefer canonical YouTube UC... artist IDs if duplicates exist.
                        val existing = byName[norm]
                        if (existing == null || (!existing.startsWith("UC") && artist.id.startsWith("UC"))) {
                            byName[norm] = artist.id
                        }
                    }
                }

                val blockedNames =
                    runCatching { database.algo.blockedArtistNames().mapTo(HashSet()) { it.name } }
                        .getOrDefault(emptySet())

                SpotifyArtistLookup(bySpotifyArtistId = bySpotifyId, byNormalizedName = byName) to blockedNames
            }

        private suspend fun sections(
            bucket: Int,
            now: Long,
            showRotation: Boolean,
        ): List<AlgoHomeSection> {
            val session = algo.session
            val context =
                ScoreContext(
                    bucket = bucket,
                    now = now,
                    repeatAppetite = algo.profile.repeatAppetite(bucket),
                    targetEnergy = algo.profile.preferredEnergy(bucket),
                    targetBpm = algo.profile.preferredBpm(bucket),
                    mode = algo.currentMode,
                )

            suspend fun pick(songs: List<MediaMetadata>): List<MediaMetadata> {
                if (songs.size < MIN_SONGS) return emptyList()
                val features = algo.features.loadFor(songs)
                val scored =
                    songs.mapIndexed { index, song ->
                        score(
                            Candidate(song, 1.0 - index.toDouble() / songs.size, features[song.id] ?: SongFeatures.NONE, extra = true),
                            algo.profile,
                            session,
                            context,
                        )
                    }
                return arrange(scored.sortedByDescending { it.score }.take(MAX_SONGS)).map { it.candidate.metadata }
            }

            val blocked = algo.pool.blockedArtists()
            fun List<MediaMetadata>.allowed() = filter { song -> song.artists.none { it.id != null && it.id in blocked } }

            val moment = pick(algo.pool.familiar(bucket, now, 40).allowed())
            val taken = moment.mapTo(HashSet()) { it.id }
            val discoveries = pick(algo.pool.found(60).allowed().filter { it.id !in taken })
            val rotation =
                if (showRotation) pick(algo.pool.faded(now, 24).allowed().filter { it.id !in taken }) else emptyList()
            return listOfNotNull(
                moment.takeIf { it.size >= MIN_SONGS }?.let { AlgoHomeSection(AlgoHomeSection.Kind.MOMENT, it) },
                discoveries.takeIf { it.size >= MIN_SONGS }?.let { AlgoHomeSection(AlgoHomeSection.Kind.DISCOVERIES, it) },
                rotation.takeIf { it.size >= MIN_SONGS }?.let { AlgoHomeSection(AlgoHomeSection.Kind.ROTATION, it) },
            )
        }

        private fun spotifySignature(
            feed: SpotifyHomeFeed?,
            newReleases: List<SpotifyAlbum> = emptyList(),
        ): String? {
            if (feed == null && newReleases.isEmpty()) return null
            val first = feed?.sections?.firstOrNull()?.sectionUri.orEmpty()
            val last = feed?.sections?.lastOrNull()?.sectionUri.orEmpty()
            val itemCount = feed?.sections?.sumOf { it.items.size } ?: 0
            val releaseHead = newReleases.firstOrNull()?.id.orEmpty()
            return "${feed?.sections?.size ?: 0}:$itemCount:$first:$last|nr:${newReleases.size}:$releaseHead"
        }

        private fun mapYouTubeFeedShelves(sections: List<HomePage.Section>): List<HomeShelf> =
            sections
                .filter {
                    !VibraEmotionalShapes.isExcludedCategory(it.title) &&
                        !HomeLayoutComposer.isPodcastKeyword(it.title)
                }.mapIndexedNotNull { idx, section ->
                    val musicItems =
                        section.items.filterNot { item ->
                            with(HomeLayoutComposer) { item.isPodcastContent() }
                        }
                    if (musicItems.isEmpty()) return@mapIndexedNotNull null
                    HomeShelf(
                        key = "section_${section.title}_${section.items.firstOrNull()?.id.orEmpty()}",
                        title = section.title.takeIf { section.label.isNullOrBlank() && section.thumbnail == null },
                        source = HomeShelfSource.YOUTUBE,
                        items = musicItems.map { HomeShelfItem.YouTube(it) },
                        browseId = section.endpoint?.browseId,
                        isPersonalMixShelf = HomeLayoutComposer.isStrictPersonalMixShelfTitle(section.title),
                        originalIndex = idx,
                    )
                }

        private fun mapYouTubeSimilarShelves(recommendations: List<SimilarRecommendation>): List<HomeShelf> =
            recommendations.mapIndexed { idx, recommendation ->
                HomeShelf(
                    key = "similar_${recommendation.title.id}",
                    title = null,
                    source = HomeShelfSource.YOUTUBE,
                    items = recommendation.items.map { HomeShelfItem.YouTube(it) },
                    browseId = null,
                    isPersonalMixShelf = false,
                    originalIndex = idx,
                )
            }

        private data class HomePipelineInput(
            val homeStyle: HomeStyle,
            val homeUi: HomeUiState?,
            val feedId: String?,
            val showingCachedHome: Boolean,
            val separatePodcasts: Boolean,
            val isPodcastMode: Boolean,
            val labels: HomeComposerLabels,
        )

        private data class PlanTriggerSnapshot(
            val homeStyle: HomeStyle,
            val feedId: String?,
            val isRefreshing: Boolean,
            val selectedChip: HomePage.Chip?,
            val similarSize: Int,
            val forgottenEmpty: Boolean?,
            val showingCachedHome: Boolean,
        )

        private data class ComposeSourcesSnapshot(
            val nonce: Long,
            val plan: AlgoHomePlan,
            val spotifyFeed: SpotifyHomeFeed?,
            val spotifyNewReleases: List<SpotifyAlbum>,
            val upcomingReleases: List<FollowedArtistUpcoming>,
        )

        private companion object {
            const val MIN_SONGS = 4
            const val MAX_SONGS = 12
            const val MAX_FOLLOWED_ARTISTS_FOR_UPCOMING = 12
            const val MAX_HOME_UPCOMING_RELEASES = 4
            const val FRESHNESS_ROTATION_MS = 2L * 60L * 60L * 1_000L
            const val IMPRESSION_FLUSH_DEBOUNCE_MS = 1_500L
            const val RECENT_CLICK_GRACE_MS = HomeImpressionLedger.DEFAULT_RECENT_CLICK_GRACE_MS
            const val MAX_IGNORED_COUNT = HomeImpressionLedger.DEFAULT_MAX_IGNORED_COUNT
            const val CACHED_HOME_ALGO_READY_TIMEOUT_MS = 150L
        }
    }

/**
 * Thread-safe in-memory ledger for persistent Home item impressions with cold-start merge semantics:
 * impressions or clicks recorded before Room hydration finishes are deterministically merged with
 * persisted history so cold-start races never reset `ignoredCount` or drop recent-click grace.
 */
internal class HomeImpressionLedger(
    private val recentClickGraceMs: Long = DEFAULT_RECENT_CLICK_GRACE_MS,
    private val maxIgnoredCount: Int = DEFAULT_MAX_IGNORED_COUNT,
) {
    private val lock = Any()
    private val impressions = HashMap<String, AlgoHomeImpression>()
    private val dirtyKeys = HashSet<String>()
    private val sessionRecorded = HashSet<String>()
    private var lastSessionId: String? = null
    @Volatile var isLoaded: Boolean = false
        private set

    fun hydrateFromDatabase(rows: List<AlgoHomeImpression>): Boolean =
        synchronized(lock) {
            if (isLoaded) return false
            rows.forEach { row ->
                val existing = impressions[row.canonicalKey]
                if (existing == null) {
                    impressions[row.canonicalKey] = row
                } else {
                    val merged = mergeColdStartImpression(persisted = row, inMemory = existing)
                    impressions[row.canonicalKey] = merged
                    if (merged != row) {
                        dirtyKeys += row.canonicalKey
                    }
                }
            }
            isLoaded = true
            dirtyKeys.isNotEmpty()
        }

    fun clear() {
        synchronized(lock) {
            impressions.clear()
            dirtyKeys.clear()
            sessionRecorded.clear()
            lastSessionId = null
            isLoaded = true
        }
    }

    fun recordVisible(
        keys: List<String>,
        sessionId: String,
        nowMs: Long,
    ): Boolean {
        var changed = false
        synchronized(lock) {
            if (lastSessionId != sessionId) {
                lastSessionId = sessionId
                sessionRecorded.clear()
            }
            for (key in keys) {
                if (!sessionRecorded.add(key)) continue
                val prev = impressions[key]
                // If the user clicked this item recently within the last few hours, don't immediately re-penalize.
                val recentlyClicked = prev?.lastClickedAt?.let { nowMs - it < recentClickGraceMs } == true
                val nextCount = if (recentlyClicked) 0 else ((prev?.ignoredCount ?: 0) + 1).coerceAtMost(maxIgnoredCount)
                impressions[key] =
                    AlgoHomeImpression(
                        canonicalKey = key,
                        ignoredCount = nextCount,
                        lastShownAt = nowMs,
                        lastClickedAt = prev?.lastClickedAt,
                    )
                dirtyKeys += key
                changed = true
            }
        }
        return changed
    }

    fun recordClick(
        key: String,
        nowMs: Long,
    ) {
        synchronized(lock) {
            impressions[key] =
                AlgoHomeImpression(
                    canonicalKey = key,
                    ignoredCount = 0,
                    lastShownAt = nowMs,
                    lastClickedAt = nowMs,
                )
            sessionRecorded += key
            dirtyKeys += key
        }
    }

    fun snapshotIgnoredCounts(
        nowMs: Long,
        cooldownMs: Long,
    ): Map<String, Int> {
        val cutoff = nowMs - cooldownMs
        synchronized(lock) {
            if (impressions.isEmpty()) return emptyMap()
            val out = HashMap<String, Int>()
            impressions.values.forEach { row ->
                if (row.ignoredCount > 0 && row.lastShownAt >= cutoff) {
                    out[row.canonicalKey] = row.ignoredCount
                }
            }
            return out
        }
    }

    fun drainDirtyBatch(): List<AlgoHomeImpression> =
        synchronized(lock) {
            if (dirtyKeys.isEmpty()) return emptyList()
            val rows = dirtyKeys.mapNotNull { impressions[it] }
            dirtyKeys.clear()
            rows
        }

    internal fun currentImpression(key: String): AlgoHomeImpression? =
        synchronized(lock) { impressions[key] }

    internal fun mergeColdStartImpression(
        persisted: AlgoHomeImpression,
        inMemory: AlgoHomeImpression,
    ): AlgoHomeImpression {
        val mergedLastShownAt = maxOf(persisted.lastShownAt, inMemory.lastShownAt)
        val memClick = inMemory.lastClickedAt
        val dbClick = persisted.lastClickedAt
        val mergedLastClickedAt =
            when {
                memClick != null && dbClick != null -> maxOf(memClick, dbClick)
                memClick != null -> memClick
                else -> dbClick
            }

        val mergedIgnoredCount =
            if (memClick != null) {
                val clickOverridesHistory =
                    memClick >= persisted.lastShownAt && (dbClick == null || memClick >= dbClick)
                when {
                    clickOverridesHistory -> inMemory.ignoredCount.coerceIn(0, maxIgnoredCount)
                    mergedLastClickedAt != null && mergedLastShownAt - mergedLastClickedAt < recentClickGraceMs -> 0
                    else -> inMemory.ignoredCount.coerceIn(0, maxIgnoredCount)
                }
            } else {
                val withinPersistedClickGrace =
                    dbClick != null && inMemory.lastShownAt - dbClick < recentClickGraceMs
                if (withinPersistedClickGrace) {
                    0
                } else {
                    (persisted.ignoredCount + inMemory.ignoredCount).coerceIn(0, maxIgnoredCount)
                }
            }

        return AlgoHomeImpression(
            canonicalKey = persisted.canonicalKey,
            ignoredCount = mergedIgnoredCount,
            lastShownAt = mergedLastShownAt,
            lastClickedAt = mergedLastClickedAt,
        )
    }

    companion object {
        const val DEFAULT_RECENT_CLICK_GRACE_MS = 6L * 60L * 60L * 1_000L
        const val DEFAULT_MAX_IGNORED_COUNT = 10
    }
}
