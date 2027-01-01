/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.viewmodels

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.common.collect.ImmutableList
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.aicontentfilter.FilterAiContentUseCase
import moe.rukamori.archivetune.aicontentfilter.LoadAiContentFilterPolicyUseCase
import moe.rukamori.archivetune.aicontentfilter.ObserveAiContentFilterUseCase
import moe.rukamori.archivetune.auth.SwitchSavedYouTubeAccountUseCase
import moe.rukamori.archivetune.constants.AccountChannelHandleKey
import moe.rukamori.archivetune.constants.AccountEmailKey
import moe.rukamori.archivetune.constants.AccountNameKey
import moe.rukamori.archivetune.constants.DataSyncIdKey
import moe.rukamori.archivetune.constants.HideExplicitKey
import moe.rukamori.archivetune.constants.HideVideoKey
import moe.rukamori.archivetune.constants.InnerTubeCookieKey
import moe.rukamori.archivetune.constants.QuickPicks
import moe.rukamori.archivetune.constants.QuickPicksKey
import moe.rukamori.archivetune.constants.SpeedDialSongIdsKey
import moe.rukamori.archivetune.constants.VisitorDataKey
import moe.rukamori.archivetune.constants.SpotifyAccountAvatarUrlKey
import moe.rukamori.archivetune.constants.SpotifyAccountNameKey
import moe.rukamori.archivetune.constants.YtmSyncKey
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.*
import moe.rukamori.archivetune.extensions.filterBlockedArtists
import moe.rukamori.archivetune.extensions.hasBlockedArtist
import moe.rukamori.archivetune.extensions.toEnum
import moe.rukamori.archivetune.home.HomeAction
import moe.rukamori.archivetune.home.HomeEvent
import moe.rukamori.archivetune.home.HomePresentationPreferences
import moe.rukamori.archivetune.home.HomeScreenState
import moe.rukamori.archivetune.home.HomeUiState
import moe.rukamori.archivetune.home.hasVisibleContent
import moe.rukamori.archivetune.home.LoadCommunityPlaylistPreviewsUseCase
import moe.rukamori.archivetune.home.LoadPersonalizedQuickPicksUseCase
import moe.rukamori.archivetune.home.ObserveHomePresentationPreferencesUseCase
import moe.rukamori.archivetune.home.PrepareCommunityHomePageUseCase
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.AccountChannel
import moe.rukamori.archivetune.innertube.models.EpisodeItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.PodcastItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.innertube.models.filterExplicit
import moe.rukamori.archivetune.innertube.models.filterVideo
import moe.rukamori.archivetune.innertube.pages.HomePage
import moe.rukamori.archivetune.innertube.utils.completed
import moe.rukamori.archivetune.innertube.utils.hasYouTubeLoginCookie
import moe.rukamori.archivetune.models.SimilarRecommendation
import moe.rukamori.archivetune.models.toMediaMetadata
import moe.rukamori.archivetune.podcast.PodcastPlaybackRequest
import moe.rukamori.archivetune.utils.SavedAccount
import moe.rukamori.archivetune.utils.SpeedDialPinType
import moe.rukamori.archivetune.utils.SyncUtils
import moe.rukamori.archivetune.utils.dataStore
import moe.rukamori.archivetune.utils.get
import moe.rukamori.archivetune.utils.parseSpeedDialPins
import moe.rukamori.archivetune.utils.serializeSpeedDialPins
import moe.rukamori.archivetune.utils.reportException
import moe.rukamori.archivetune.utils.toPlaybackAuthState
import timber.log.Timber
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

private val Context.vibraHomeExposureDataStore by preferencesDataStore(name = "vibra_home_exposure")

sealed interface AccountChannelsState {
    data object Loading : AccountChannelsState

    data class Success(
        val channels: AccountChannelCollection,
    ) : AccountChannelsState

    data object Empty : AccountChannelsState

    data class Error(
        val message: String,
    ) : AccountChannelsState
}

@Immutable
data class AccountChannelCollection(
    val items: List<AccountChannelUiModel>,
)

@Immutable
data class AccountChannelUiModel(
    val name: String,
    val byline: String,
    val channelHandle: String,
    val thumbnailUrl: String?,
    val dataSyncId: String,
    val isSelected: Boolean,
)

internal data class HomeLocalContent(
    val quickPicks: List<Song>,
    val speedDialItems: List<LocalItem>,
    val forgottenFavorites: List<Song>,
    val keepListening: List<LocalItem>,
)

internal data class HomeRemoteContent(
    val homePage: HomePage?,
    val remoteQuickPicks: HomePage.Section?,
    val communitySection: HomePage.Section?,
    val similarRecommendations: List<SimilarRecommendation>,
    val accountPlaylists: List<PlaylistItem>,
    val accountName: String,
    val accountImageUrl: String?,
)

internal data class HomeContent(
    val local: HomeLocalContent,
    val remote: HomeRemoteContent,
    val selectedChip: HomePage.Chip?,
) {
    val hasContent: Boolean
        get() =
            local.quickPicks.isNotEmpty() ||
                local.speedDialItems.isNotEmpty() ||
                local.forgottenFavorites.isNotEmpty() ||
                local.keepListening.isNotEmpty() ||
                remote.remoteQuickPicks?.items?.isNotEmpty() == true ||
                remote.communitySection?.featuredCards?.isNotEmpty() == true ||
                remote.similarRecommendations.isNotEmpty() ||
                remote.accountPlaylists.isNotEmpty() ||
                remote.homePage?.sections?.any { it.items.isNotEmpty() } == true
}

internal data class HomeStateInputs(
    val content: HomeContent,
    val preferences: HomePresentationPreferences,
    val isLoading: Boolean,
    val isInitialLoadComplete: Boolean,
    val loadError: Int?,
) {
    fun toScreenState(
        isRefreshing: Boolean,
        isLoadingMore: Boolean,
    ): HomeScreenState {
        // Vibra: ready sections must not wait for unrelated recommendations.
        if (!isInitialLoadComplete && !(app.vibra.startup.StartupOptions.progressive && content.hasContent)) {
            return HomeScreenState.Loading
        }

        if (!content.hasContent) {
            if (loadError != null) {
                return HomeScreenState.Error(loadError)
            }
            if (isLoading) {
                return HomeScreenState.Loading
            }
            return HomeScreenState.Empty
        }

        return HomeScreenState.Success(
            HomeUiState(
                quickPicks = ImmutableList.copyOf(content.local.quickPicks),
                speedDialItems = ImmutableList.copyOf(content.local.speedDialItems),
                forgottenFavorites = ImmutableList.copyOf(content.local.forgottenFavorites),
                keepListening = ImmutableList.copyOf(content.local.keepListening),
                similarRecommendations = ImmutableList.copyOf(content.remote.similarRecommendations),
                accountPlaylists = ImmutableList.copyOf(content.remote.accountPlaylists),
                homePage = content.remote.homePage,
                remoteQuickPicks = content.remote.remoteQuickPicks,
                communitySection = content.remote.communitySection,
                selectedChip = content.selectedChip,
                accountName = content.remote.accountName,
                accountImageUrl = content.remote.accountImageUrl,
                quickPicksDisplayMode = preferences.quickPicksDisplayMode,
                quickPicksMode = preferences.quickPicksMode,
                showCategoryChips = preferences.showCategoryChips,
                showTonalBackdrop = preferences.showTonalBackdrop,
                isRefreshing = isRefreshing,
                isLoadingMore = isLoadingMore,
            ),
        )
    }
}

@HiltViewModel
class HomeViewModel
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val database: MusicDatabase,
        private val syncUtils: SyncUtils,
        private val switchSavedYouTubeAccount: SwitchSavedYouTubeAccountUseCase,
        observeHomePresentationPreferences: ObserveHomePresentationPreferencesUseCase,
        observeAiContentFilter: ObserveAiContentFilterUseCase,
        private val loadAiContentFilterPolicy: LoadAiContentFilterPolicyUseCase,
        private val filterAiContent: FilterAiContentUseCase,
        private val loadPersonalizedQuickPicksUseCase: LoadPersonalizedQuickPicksUseCase,
        private val prepareCommunityHomePageUseCase: PrepareCommunityHomePageUseCase,
        private val loadCommunityPlaylistPreviewsUseCase: LoadCommunityPlaylistPreviewsUseCase,
        private val networkMonitor: moe.rukamori.archivetune.network.NetworkMonitor,
        private val networkStateMonitor: app.vibra.network.NetworkStateMonitor,
        private val downloadUtil: moe.rukamori.archivetune.playback.DownloadUtil,
        private val snapshots: app.vibra.home.HomeSnapshotRepository,
        private val moodRepository: app.vibra.mood.MoodRepository,
        private val spotifyHomeRepository: app.vibra.home.SpotifyHomeRepository,
    ) : ViewModel() {
        val networkStatus: StateFlow<app.vibra.network.NetworkStatus> = networkStateMonitor.status
        val completedDownloadIds: StateFlow<Set<String>> = downloadUtil.completedDownloadIds
        private val autoRefreshGate = app.vibra.home.HomeAutoRefreshGate()
        @Volatile private var lastFreshLoadAtMs: Long? = null
        private val isRefreshing = MutableStateFlow(false)
        private val isLoading = MutableStateFlow(false)
        private val isInitialLoadComplete = MutableStateFlow(false)
        private val loadError = MutableStateFlow<Int?>(null)
        private val _isLoadingMore = MutableStateFlow(false)
        val isLoadingMore: StateFlow<Boolean> = _isLoadingMore.asStateFlow()
        private val feedPolicies = java.util.concurrent.ConcurrentHashMap<String, moe.rukamori.archivetune.home.HomeFeedExposure>()
        @Volatile
        private var feedExhausted = false
        @Volatile
        private var consecutiveEmptyContinuations = 0
        @Volatile
        private var lastContinuationFailureAtMs = 0L
        @Volatile
        private var loadedContinuationPages = 0
        private val homeLoadMutex = Mutex()
        private val homeLoads = app.vibra.home.HomeLoadCoordinator(kotlinx.coroutines.CoroutineScope(viewModelScope.coroutineContext + Dispatchers.IO))
        private val activeLoadGeneration = AtomicLong(0L)

        // Vibra: these jobs can still change For You after the main feed is usable.
        private val pendingForYouSources = MutableStateFlow(0)
        val forYouSourcesInFlight = pendingForYouSources.asStateFlow()

        private fun Job.trackForYouSource(): Job {
            pendingForYouSources.update { it + 1 }
            invokeOnCompletion { pendingForYouSources.update { it - 1 } }
            return this
        }

        private val chipLoadGeneration = AtomicLong(0L)
        private val refreshGeneration = AtomicLong(0L)
        private val homePublishLock = Any()
        private val aiFilterRefreshScheduled = java.util.concurrent.atomic.AtomicBoolean(false)
        @Volatile private var freshPublishedKey: String? = null
        @Volatile private var activeHomeContext: String? = null
        @Volatile private var activeHomeCookie: String? = null
        @Volatile private var refreshStartedAtMs: Long = 0L
        @Volatile private var activeRefreshJob: Job? = null
        @Volatile private var activeRefreshChip: HomePage.Chip? = null
        @Volatile private var continuationPrefetchJob: Job? = null
        private val _showingCachedHome = MutableStateFlow(false)
        val showingCachedHome = _showingCachedHome.asStateFlow()
        private val cachedQuickPicks = app.vibra.home.CachedPlaceholder<HomePage.Section>()

        // The list asks for more only once per last row, so a request made on the cached page is kept.
        @Volatile private var paginationAwaitingFreshPage = false

        private val quickPicksMode =
            context.dataStore.data
                .map {
                    it[QuickPicksKey].toEnum(QuickPicks.QUICK_PICKS)
                }.distinctUntilChanged()

        private val quickPicks = MutableStateFlow<List<Song>?>(null)
        private val speedDialItems = MutableStateFlow<List<LocalItem>>(emptyList())
        private val forgottenFavorites = MutableStateFlow<List<Song>?>(null)
        private val keepListening = MutableStateFlow<List<LocalItem>?>(null)
        private val similarRecommendations = MutableStateFlow<List<SimilarRecommendation>?>(null)
        private val accountPlaylists = MutableStateFlow<List<PlaylistItem>?>(null)
        private val homePage = MutableStateFlow<HomePage?>(null)
        val homeSections: StateFlow<List<moe.rukamori.archivetune.home.HomeSection>> = homePage
            .map { it?.sections.orEmpty() }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

        @Volatile private var cachedFeedSyncId: String? = null
        @Volatile private var cachedFeedAccountKey: String? = null

        private fun feedAccountKey(): String {
            val syncId = context.dataStore.get(DataSyncIdKey, "")
            val cached = cachedFeedAccountKey
            if (cached != null && syncId == cachedFeedSyncId) return cached
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(syncId.toByteArray())
            val hexChars = "0123456789abcdef"
            val out = CharArray(24)
            for (i in 0 until 12) {
                val v = digest[i].toInt() and 0xFF
                out[i * 2] = hexChars[v ushr 4]
                out[i * 2 + 1] = hexChars[v and 0x0F]
            }
            val key = String(out)
            cachedFeedSyncId = syncId
            cachedFeedAccountKey = key
            return key
        }

        private fun feedPolicy(account: String): moe.rukamori.archivetune.home.HomeFeedExposure = feedPolicies.getOrPut(account) {
            moe.rukamori.archivetune.home.HomeFeedExposure()
        }

        /** Dedicated DataStore for Home exposure history so scroll pauses never wake shared `settings` collectors. */
        private val homeExposureStore by lazy {
            context.vibraHomeExposureDataStore
        }

        /** Called by the home UI when an item actually becomes visible, not on prefetch. */
        fun markHomeItemsShown(items: Collection<YTItem>) {
            if (items.isEmpty()) return
            val snapshot = items.toList()
            val now = System.currentTimeMillis()
            viewModelScope.launch(Dispatchers.IO) {
                val account = feedAccountKey()
                val keys = snapshot.map { moe.rukamori.archivetune.home.HomeFeedExposure.key(it) }
                feedPolicy(account).markShown(keys, now)
                val key = androidx.datastore.preferences.core.stringSetPreferencesKey("vibraHomeShownAt_$account")
                homeExposureStore.edit { preferences ->
                    val history = preferences[key].orEmpty().mapNotNull { entry ->
                        entry.substringBefore('|').toLongOrNull()?.let { entry.substringAfter('|') to it }
                    }.toMap().toMutableMap()
                    keys.forEach { history[it] = maxOf(history[it] ?: Long.MIN_VALUE, now) }
                    preferences[key] = history.filterValues { shownAt -> now - shownAt < 14L * 24 * 60 * 60 * 1_000 }.entries
                        .mapTo(mutableSetOf()) { "${it.value}|${it.key}" }
                }
            }
        }

        /** Continuations first; once exhausted, try a fresh personalized home response. */
        fun loadMore() = loadMoreYouTubeItems(homePage.value?.continuation)
        private val remoteQuickPicks = MutableStateFlow<HomePage.Section?>(null)
        private val communitySection = MutableStateFlow<HomePage.Section?>(null)
        private val selectedChip = MutableStateFlow<HomePage.Chip?>(null)
        private val previousHomePage = MutableStateFlow<HomePage?>(null)
        private val previousRemoteQuickPicks = MutableStateFlow<HomePage.Section?>(null)
        private val previousCommunitySection = MutableStateFlow<HomePage.Section?>(null)
        private val accountRefreshGeneration = AtomicLong(0L)
        private val communityPreviewGeneration = AtomicLong(0L)
        private var communityPreviewJob: Job? = null

        private val _allLocalItems = MutableStateFlow<List<LocalItem>>(emptyList())
        val allLocalItems: StateFlow<List<LocalItem>> = _allLocalItems.asStateFlow()
        private val _allYtItems = MutableStateFlow<List<YTItem>>(emptyList())
        val allYtItems: StateFlow<List<YTItem>> = _allYtItems.asStateFlow()
        private val eventChannel = Channel<HomeEvent>(Channel.BUFFERED)
        val events = eventChannel.receiveAsFlow()

        private val _accountName = MutableStateFlow("")
        private val spotifyAccountProfile =
            context.dataStore.data
                .map { prefs ->
                    prefs[SpotifyAccountNameKey].orEmpty() to prefs[SpotifyAccountAvatarUrlKey]
                }.distinctUntilChanged()
        val accountName: StateFlow<String> =
            combine(_accountName, spotifyAccountProfile) { ytName, (spName, _) ->
                ytName.ifBlank { spName }
            }.distinctUntilChanged()
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "")
        private val _accountImageUrl = MutableStateFlow<String?>(null)
        val accountImageUrl: StateFlow<String?> =
            combine(_accountImageUrl, spotifyAccountProfile) { ytAvatar, (_, spAvatar) ->
                ytAvatar?.takeIf { it.isNotBlank() } ?: spAvatar?.takeIf { it.isNotBlank() }
            }.distinctUntilChanged()
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
        private val _accountChannelsState = MutableStateFlow<AccountChannelsState>(AccountChannelsState.Empty)
        val accountChannelsState: StateFlow<AccountChannelsState> = _accountChannelsState.asStateFlow()

        private val presentationPreferences = observeHomePresentationPreferences()
        private val aiContentFilterSettings =
            observeAiContentFilter()
                .map { (settings, _) -> settings }
                .distinctUntilChanged()

        private val localContent =
            combine(
                quickPicks,
                speedDialItems,
                forgottenFavorites,
                keepListening,
            ) { quickPicks, speedDialItems, forgottenFavorites, keepListening ->
                HomeLocalContent(
                    quickPicks = quickPicks.orEmpty(),
                    speedDialItems = speedDialItems,
                    forgottenFavorites = forgottenFavorites.orEmpty(),
                    keepListening = keepListening.orEmpty(),
                )
            }.distinctUntilChanged()

        private val remoteContent =
            combine(
                homePage,
                remoteQuickPicks,
                similarRecommendations,
                accountPlaylists,
                accountName,
            ) { homePage, remoteQuickPicks, similarRecommendations, accountPlaylists, accountName ->
                HomeRemoteContent(
                    homePage = homePage,
                    remoteQuickPicks = remoteQuickPicks,
                    communitySection = null,
                    similarRecommendations = similarRecommendations.orEmpty(),
                    accountPlaylists = accountPlaylists.orEmpty(),
                    accountName = accountName,
                    accountImageUrl = null,
                )
            }.combine(accountImageUrl) { content, accountImageUrl ->
                content.copy(accountImageUrl = accountImageUrl)
            }.combine(communitySection) { content, communitySection ->
                content.copy(communitySection = communitySection)
            }.distinctUntilChanged()

        private val homeContent =
            combine(
                localContent,
                remoteContent,
                selectedChip,
            ) { localContent, remoteContent, selectedChip ->
                HomeContent(
                    local = localContent,
                    remote = remoteContent,
                    selectedChip = selectedChip,
                )
            }.distinctUntilChanged()

        val screenState: StateFlow<HomeScreenState> =
            combine(
                homeContent,
                presentationPreferences,
                isLoading,
                isInitialLoadComplete,
                loadError,
            ) { content, preferences, isLoading, isInitialLoadComplete, loadError ->
                HomeStateInputs(
                    content = content,
                    preferences = preferences,
                    isLoading = isLoading,
                    isInitialLoadComplete = isInitialLoadComplete,
                    loadError = loadError,
                )
            }.combine(
                combine(isRefreshing, isLoadingMore) { isRefreshing, isLoadingMore ->
                    isRefreshing to isLoadingMore
                },
            ) { inputs, loadingState ->
                inputs.toScreenState(
                    isRefreshing = loadingState.first,
                    isLoadingMore = loadingState.second,
                )
            }.flowOn(Dispatchers.Default)
                .distinctUntilChanged()
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5_000),
                    initialValue = HomeScreenState.Loading,
                )

        private var previousLoginState: Boolean? = null
        private var chipLoadJob: Job? = null
        // Vibra: track login-triggered full sync so same-account DataStore updates never cancel it mid-flight.
        private var loginSyncJob: Job? = null

        private fun HomePage.extractQuickPicks(): Pair<HomePage, HomePage.Section?> {
            val quickPicksIndex =
                sections.indexOfFirst { section ->
                    section.title.equals(context.getString(R.string.quick_picks), ignoreCase = true) ||
                        section.title.contains("quick pick", ignoreCase = true)
                }
            if (quickPicksIndex < 0) return this to null

            return copy(sections = sections.toMutableList().apply { removeAt(quickPicksIndex) }) to sections[quickPicksIndex]
        }

        private fun applyRemoteHomePage(
            page: HomePage,
            replaceCommunitySection: Boolean,
        ) {
            val prepared =
                prepareCommunityHomePageUseCase(
                    homePage = page,
                    allowStructuralFallback = replaceCommunitySection || communitySection.value == null,
                )
            val policy = feedPolicy(feedAccountKey())
            if (replaceCommunitySection) {
                policy.resetSession()
                feedExhausted = false
                consecutiveEmptyContinuations = 0
                lastContinuationFailureAtMs = 0L
                loadedContinuationPages = 0
            }
            policy.reserve(
                prepared.homePage.sections.flatMap { it.items }.map { moe.rukamori.archivetune.home.HomeFeedExposure.key(it) },
            )
            homePage.value = prepared.homePage
            val newCommunitySection = prepared.communitySection
            if (newCommunitySection != null) {
                updateCommunitySection(newCommunitySection)
            } else if (replaceCommunitySection) {
                updateCommunitySection(null)
            }
        }

        private fun updateCommunitySection(section: HomePage.Section?) {
            val generation = communityPreviewGeneration.incrementAndGet()
            communityPreviewJob?.cancel()
            communityPreviewJob = null
            communitySection.value = section
            if (section == null || section.featuredCards.all { card -> card.itemIds.isNotEmpty() }) return

            communityPreviewJob =
                viewModelScope.launch(Dispatchers.IO) {
                    try {
                        val enrichedSection =
                            filterCommunityPreviewSection(
                                loadCommunityPlaylistPreviewsUseCase(section),
                            )
                        if (communityPreviewGeneration.get() == generation) {
                            communitySection.value = enrichedSection
                            updateAllYtItems()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        reportException(e)
                    }
                }
        }

        private suspend fun filterCommunityPreviewSection(section: HomePage.Section): HomePage.Section {
            val hideExplicit = context.dataStore.get(HideExplicitKey, false)
            val hideVideo = context.dataStore.get(HideVideoKey, false)
            val blockedArtistIds = database.getBlockedArtistIds().toSet()
            val filteredItems =
                filterAiContent(
                    section.items
                        .filterExplicit(hideExplicit)
                        .filterVideo(hideVideo)
                        .filterBlockedArtists(blockedArtistIds),
                    loadAiContentFilterPolicy(),
                )
            val visibleSongIds = filteredItems.filterIsInstance<SongItem>().mapTo(mutableSetOf(), SongItem::id)
            return section.copy(
                items = filteredItems,
                featuredCards =
                    section.featuredCards.map { card ->
                        card.copy(itemIds = card.itemIds.filter(visibleSongIds::contains))
                    },
            )
        }

        private suspend fun loadPersonalizedQuickPicks(requestKey: String? = null): Boolean {
            if (quickPicksMode.first() != QuickPicks.QUICK_PICKS) return false
            val excludedSongIds = cachedQuickPicks.fresh(remoteQuickPicks.value)?.items.orEmpty().mapTo(mutableSetOf(), YTItem::id)
            val songs =
                loadPersonalizedQuickPicksUseCase(excludedSongIds).getOrElse { throwable ->
                    if (throwable is CancellationException) throw throwable
                    reportException(throwable)
                    return false
                }
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val blockedArtistIds = database.getBlockedArtistIds().toSet()
            val filteredSongs = songs.filterBlockedArtists(blockedArtistIds)
            if (filteredSongs.isEmpty() || !isCurrentHome(requestKey)) return false

            remoteQuickPicks.value =
                HomePage.Section(
                    title = "",
                    label = null,
                    thumbnail = null,
                    endpoint = null,
                    items = filteredSongs,
                    numItemsPerColumn = 4,
                )
            // Vibra: mirror fresh remote Quick Picks into the adaptive home screen widget.
            app.vibra.widget.VibraQuickPicksWidgetUpdater.onHomeQuickPicksUpdated(
                context = context,
                remoteSongs = filteredSongs,
            )
            updateAllYtItems()
            return true
        }

        private fun List<Song>.toQuickPickSample(): List<Song> =
            filter { song -> !song.song.isPodcast && song.artists.none { it.blockedAt != null } }
                .distinctBy { it.id }
                .shuffled()
                .take(20)

        private fun List<Song>.hasSameSongIdsAs(other: List<Song>): Boolean {
            if (size != other.size) return false

            val ids = HashSet<String>(size)
            for (song in this) {
                ids += song.id
            }
            for (song in other) {
                if (!ids.remove(song.id)) return false
            }
            return ids.isEmpty()
        }

        private fun Flow<List<Song>>.distinctUntilSongIdsChanged(): Flow<List<Song>> =
            distinctUntilChanged { old, new -> old.hasSameSongIdsAs(new) }

        private fun updateAllLocalItems() {
            _allLocalItems.value =
                (quickPicks.value.orEmpty() + forgottenFavorites.value.orEmpty() + keepListening.value.orEmpty())
                    .filter { it is Song || it is Album }
        }

        private fun updateAllYtItems() {
            _allYtItems.value =
                similarRecommendations.value?.flatMap { it.items }.orEmpty() +
                    remoteQuickPicks.value?.items.orEmpty() +
                    communitySection.value?.items.orEmpty() +
                    homePage.value?.sections?.flatMap { it.items }.orEmpty()
        }

        private suspend fun quickPicksWithFallback(primary: List<Song>): List<Song> {
            val primaryPicks = primary.toQuickPickSample()
            if (primaryPicks.isNotEmpty()) return primaryPicks

            val recentPicks = database.recentSongs(limit = 60).first().toQuickPickSample()
            if (recentPicks.isNotEmpty()) return recentPicks

            return database.allSongs().first().toQuickPickSample()
        }

        private fun lastListenQuickPicksFlow(): Flow<List<Song>> =
            database
                .lastEventSongId()
                .distinctUntilChanged()
                .flatMapLatest { lastSongId ->
                    flow {
                        if (!lastSongId.isNullOrBlank() && database.hasRelatedSongs(lastSongId)) {
                            val relatedSongs = database.getRelatedSongs(lastSongId).first().toQuickPickSample()
                            if (relatedSongs.isNotEmpty()) {
                                emit(relatedSongs)
                                return@flow
                            }
                        }

                        emitAll(
                            database
                                .quickPicks()
                                .distinctUntilSongIdsChanged()
                                .map { songs -> quickPicksWithFallback(songs) },
                        )
                    }
                }

        private fun observeQuickPicks() {
            viewModelScope.launch(Dispatchers.IO) {
                quickPicksMode
                    .flatMapLatest { mode ->
                        when (mode) {
                            QuickPicks.QUICK_PICKS -> {
                                flowOf<List<Song>?>(null)
                            }

                            QuickPicks.LAST_LISTEN -> {
                                lastListenQuickPicksFlow()
                            }

                            QuickPicks.DONT_SHOW -> {
                                flowOf(null)
                            }
                        }
                    }.catch { throwable ->
                        reportException(throwable)
                        emit(quickPicksWithFallback(emptyList()))
                    }.collect { picks ->
                        quickPicks.value = picks
                        // Vibra: mirror updated local Quick Picks into the adaptive home screen widget.
                        if (!picks.isNullOrEmpty()) {
                            app.vibra.widget.VibraQuickPicksWidgetUpdater.onHomeQuickPicksUpdated(
                                context = context,
                                localSongs = picks,
                            )
                        }
                        updateAllLocalItems()
                    }
            }
        }

        private suspend fun refreshQuickPicks() {
            val picks =
                when (quickPicksMode.first()) {
                    QuickPicks.QUICK_PICKS -> {
                        null
                    }

                    QuickPicks.LAST_LISTEN -> {
                        lastListenQuickPicksFlow().first()
                    }

                    QuickPicks.DONT_SHOW -> {
                        null
                    }
                }
            quickPicks.value = picks
            updateAllLocalItems()
        }

        private suspend fun loadSpeedDialItems() {
            val pins = parseSpeedDialPins(context.dataStore.get(SpeedDialSongIdsKey, ""))
            if (pins.isEmpty()) {
                speedDialItems.value = emptyList()
                return
            }
            val songIds = pins.filter { it.type == SpeedDialPinType.SONG }.map { it.id }
            val albumIds = pins.filter { it.type == SpeedDialPinType.ALBUM }.map { it.id }
            val artistIds = pins.filter { it.type == SpeedDialPinType.ARTIST }.map { it.id }
            val playlistIds = pins.filter { it.type == SpeedDialPinType.PLAYLIST }.map { it.id }

            val songsById = database.getSongsByIds(songIds).associateBy { it.id }
            val albumsById = albumIds.associateWith { id -> database.album(id).first() }
            val artistsById = artistIds.associateWith { id -> database.artist(id).first() }
            val playlistsById = playlistIds.mapNotNull { id -> database.getPlaylistById(id) }.associateBy { it.id }

            if (albumsById.any { (id, album) -> album != null && id != album.id } ||
                artistsById.any { (id, artist) -> artist != null && id != artist.id }
            ) {
                context.dataStore.edit { preferences ->
                    val currentPins = parseSpeedDialPins(preferences[SpeedDialSongIdsKey].orEmpty())
                    val resolvedPins = currentPins.map { pin ->
                        val canonicalId = when (pin.type) {
                            SpeedDialPinType.ALBUM -> albumsById[pin.id]?.id
                            SpeedDialPinType.ARTIST -> artistsById[pin.id]?.id
                            else -> null
                        }
                        canonicalId?.let { pin.copy(id = it) } ?: pin
                    }.distinct()
                    if (resolvedPins != currentPins) {
                        preferences[SpeedDialSongIdsKey] = serializeSpeedDialPins(resolvedPins)
                    }
                }
            }

            speedDialItems.value =
                pins
                    .mapNotNull { pin ->
                        when (pin.type.value) {
                            SpeedDialPinType.SONG.value -> songsById[pin.id]
                            SpeedDialPinType.ALBUM.value -> albumsById[pin.id]
                            SpeedDialPinType.ARTIST.value -> artistsById[pin.id]
                            SpeedDialPinType.PLAYLIST.value -> playlistsById[pin.id]
                            else -> null
                        }
                    }.filterNot { item -> item.hasBlockedArtist() }
        }

        private suspend fun reloadLocalHomeBuckets() {
            val fromTimeStamp = System.currentTimeMillis() - 86400000L * 7 * 2
            forgottenFavorites.value =
                database
                    .forgottenFavorites()
                    .first()
                    .filter { song -> !song.song.isPodcast && !song.hasBlockedArtist() }
                    .shuffled()
                    .take(20)
            val keepListeningSongs =
                database
                    .mostPlayedSongs(fromTimeStamp, limit = 15, offset = 5)
                    .first()
                    .filter { song -> !song.song.isPodcast && !song.hasBlockedArtist() }
                    .shuffled()
                    .take(10)
            val keepListeningAlbums =
                database
                    .mostPlayedAlbums(fromTimeStamp, limit = 8, offset = 2)
                    .first()
                    .filter { it.album.thumbnailUrl != null && !it.hasBlockedArtist() }
                    .shuffled()
                    .take(5)
            val keepListeningArtists =
                database
                    .mostPlayedMusicArtists(fromTimeStamp)
                    .first()
                    .filter {
                        !it.hasBlockedArtist() &&
                            it.artist.isYouTubeArtist &&
                            it.artist.thumbnailUrl != null
                    }.shuffled()
                    .take(5)
            keepListening.value = (keepListeningSongs + keepListeningAlbums + keepListeningArtists).shuffled()
        }

        private suspend fun onBlockedArtistsChanged(blockedArtistIds: Set<String>) {
            loadSpeedDialItems()
            refreshQuickPicks()
            reloadLocalHomeBuckets()

            if (blockedArtistIds.isNotEmpty()) {
                remoteQuickPicks.value =
                    remoteQuickPicks.value
                        ?.filterBlockedArtists(blockedArtistIds)
                        ?.takeIf { it.items.isNotEmpty() }
                homePage.value = homePage.value?.filterBlockedArtists(blockedArtistIds)
                communitySection.value =
                    communitySection.value
                        ?.filterBlockedArtists(blockedArtistIds)
                        ?.takeIf { it.items.isNotEmpty() || it.featuredCards.isNotEmpty() }
                similarRecommendations.value =
                    similarRecommendations.value?.mapNotNull { rec ->
                        if (rec.title.hasBlockedArtist(blockedArtistIds)) return@mapNotNull null
                        val filteredItems = rec.items.filterBlockedArtists(blockedArtistIds)
                        val filteredOwn = rec.ownItems.filterBlockedArtists(blockedArtistIds)
                        if (filteredItems.isEmpty() && filteredOwn.isEmpty()) {
                            null
                        } else {
                            rec.copy(
                                items = filteredItems.ifEmpty { filteredOwn },
                                ownItems = filteredOwn,
                            )
                        }
                    }
                previousHomePage.value = previousHomePage.value?.filterBlockedArtists(blockedArtistIds)
                previousRemoteQuickPicks.value =
                    previousRemoteQuickPicks.value
                        ?.filterBlockedArtists(blockedArtistIds)
                        ?.takeIf { it.items.isNotEmpty() }
                previousCommunitySection.value =
                    previousCommunitySection.value
                        ?.filterBlockedArtists(blockedArtistIds)
                        ?.takeIf { it.items.isNotEmpty() || it.featuredCards.isNotEmpty() }
            }

            updateAllLocalItems()
            updateAllYtItems()
        }

        private suspend fun load(
            forceRestart: Boolean = false,
            allowUnvalidatedRetry: Boolean = false,
        ) {
            if (app.vibra.startup.StartupOptions.progressive) {
                val key = activeHomeContext ?: return
                homeLoads.run(key, forceRestart = forceRestart) {
                    app.vibra.startup.StartupWork.trace("home_load") {
                        loadInternal(requestKey = key, allowUnvalidatedRetry = allowUnvalidatedRetry)
                    }
                }
            } else {
                homeLoadMutex.withLock {
                    app.vibra.startup.StartupWork.trace("home_load") {
                        loadInternal(allowUnvalidatedRetry = allowUnvalidatedRetry)
                    }
                }
            }
        }

        private fun isCurrentHome(key: String?): Boolean = key == null || key == activeHomeContext

        private data class RestoreHomeInputs(
            val snapshot: app.vibra.home.HomeSnapshot,
            val prefs: androidx.datastore.preferences.core.Preferences,
            val blocked: Set<String>,
            val policy: moe.rukamori.archivetune.aicontentfilter.AiContentFilterPolicy,
        )

        private fun scheduleDeferredAiFilterRefresh() {
            if (!aiFilterRefreshScheduled.compareAndSet(false, true)) return
            viewModelScope.launch(Dispatchers.IO) {
                app.vibra.startup.StartupWork.optional("ai_content_filter_refresh") {
                    runCatching { loadAiContentFilterPolicy(refresh = true) }
                }
            }
        }

        private suspend fun restoreHome(key: String) {
            if (!app.vibra.startup.StartupOptions.cache) return
            val allowExpired = !networkStateMonitor.isCurrentlyOnline()
            val inputs =
                app.vibra.startup.StartupWork.trace("home_cache") {
                    coroutineScope {
                        val snapshotDeferred = async(Dispatchers.IO) { snapshots.read(key, allowExpired = allowExpired) }
                        val prefsDeferred = async(Dispatchers.IO) { context.dataStore.data.first() }
                        val blockedDeferred = async(Dispatchers.IO) { database.getBlockedArtistIds().toSet() }
                        val policyDeferred = async(Dispatchers.IO) { loadAiContentFilterPolicy(refresh = false) }
                        val snapshot = snapshotDeferred.await()
                        if (snapshot == null) {
                            prefsDeferred.cancel()
                            blockedDeferred.cancel()
                            policyDeferred.cancel()
                            return@coroutineScope null
                        }
                        RestoreHomeInputs(
                            snapshot = snapshot,
                            prefs = prefsDeferred.await(),
                            blocked = blockedDeferred.await(),
                            policy = policyDeferred.await(),
                        )
                    }
                } ?: return
            val (snapshot, prefs, blocked, policy) = inputs
            fun List<YTItem>.filtered() = filterAiContent(
                filterExplicit(prefs[HideExplicitKey] ?: false).filterVideo(prefs[HideVideoKey] ?: false)
                    .filterBlockedArtists(blocked), policy)
            val page = snapshot.page().let { page -> page.copy(sections = page.sections.map { section ->
                val items = section.items.filtered()
                val visibleIds = items.mapTo(mutableSetOf(), YTItem::id)
                section.copy(items = items, featuredCards = section.featuredCards.map { card -> card.copy(itemIds = card.itemIds.filter(visibleIds::contains)) })
            }.filter { it.hasVisibleContent() }) }.extractQuickPicks().first
            val picks =
                if (prefs[QuickPicksKey].toEnum(QuickPicks.QUICK_PICKS) == QuickPicks.QUICK_PICKS) {
                    snapshot.picks().filtered()
                } else {
                    emptyList()
                }
            if (page.sections.isEmpty() && picks.isEmpty()) return
            val prepared = prepareCommunityHomePageUseCase(page, allowStructuralFallback = true)
            val published =
                synchronized(homePublishLock) {
                    // Never overwrite a fresh network page if overlapping load() already won the race.
                    if (!isCurrentHome(key) || freshPublishedKey == key || (homePage.value != null && !_showingCachedHome.value)) {
                        false
                    } else {
                        _showingCachedHome.value = true
                        // No preview fetch or pagination is started for a cached page.
                        homePage.value = prepared.homePage
                        communitySection.value = prepared.communitySection
                        if (picks.isNotEmpty() && cachedQuickPicks.fresh(remoteQuickPicks.value) == null) {
                            remoteQuickPicks.value = cachedQuickPicks.mark(HomePage.Section("", null, null, null, picks))
                        }
                        true
                    }
                }
            if (published) {
                updateAllYtItems()
                app.vibra.startup.StartupWork.mark("home_cache_restored")
            }
        }

        private suspend fun loadInternal(
            requestKey: String? = null,
            allowUnvalidatedRetry: Boolean = false,
        ) {
            val loadGen = activeLoadGeneration.incrementAndGet()
            continuationPrefetchJob?.cancel()
            continuationPrefetchJob = null
            isLoading.value = true
            loadError.value = null

            try {
                // Vibra: read cached AI filter policy off the critical path (0 network wait) and
                // defer any stale refresh until after Home is visible.
                scheduleDeferredAiFilterRefresh()
                val initialPolicy =
                    if (app.vibra.startup.StartupOptions.progressive) {
                        null
                    } else {
                        loadAiContentFilterPolicy(refresh = false)
                    }
                var pageToCache: HomePage? = null
                supervisorScope {
                    val hideExplicit = context.dataStore.get(HideExplicitKey, false)
                    val hideVideo = context.dataStore.get(HideVideoKey, false)
                    val blockedArtistIds = database.getBlockedArtistIds().toSet()
                    val fromTimeStamp = System.currentTimeMillis() - 86400000 * 7 * 2

                    launch { loadSpeedDialItems() }
                    // Run personalized quick picks asynchronously on progressive startup / manual refresh so
                    // 6 speculative YouTube.next/related calls NEVER stall Home refresh completion.
                    val personalizedQuickPicks =
                        if (!app.vibra.startup.StartupOptions.progressive) {
                            async { app.vibra.startup.StartupWork.trace("personalized_picks") { loadPersonalizedQuickPicks(requestKey) } }
                        } else {
                            viewModelScope.launch(Dispatchers.IO) {
                                app.vibra.startup.StartupWork.trace("personalized_picks") { loadPersonalizedQuickPicks(requestKey) }
                            }.trackForYouSource()
                            null
                        }
                    launch {
                        forgottenFavorites.value =
                            database
                                .forgottenFavorites()
                                .first()
                                .filter { song -> !song.song.isPodcast && song.artists.none { it.blockedAt != null } }
                                .shuffled()
                                .take(20)
                    }

                    launch {
                        val keepListeningSongs =
                            database
                                .mostPlayedSongs(fromTimeStamp, limit = 15, offset = 5)
                                .first()
                                .filter { song -> !song.song.isPodcast && song.artists.none { it.blockedAt != null } }
                                .shuffled()
                                .take(10)
                        val keepListeningAlbums =
                            database
                                .mostPlayedAlbums(fromTimeStamp, limit = 8, offset = 2)
                                .first()
                                .filter { it.album.thumbnailUrl != null && it.artists.none { artist -> artist.blockedAt != null } }
                                .shuffled()
                                .take(5)
                        val keepListeningArtists =
                            database
                                .mostPlayedMusicArtists(fromTimeStamp)
                                .first()
                                .filter {
                                    it.artist.blockedAt == null &&
                                        it.artist.isYouTubeArtist &&
                                        it.artist.thumbnailUrl != null
                                }.shuffled()
                                .take(5)
                        keepListening.value = (keepListeningSongs + keepListeningAlbums + keepListeningArtists).shuffled()
                    }

                    launch {
                        // Offline cold-start: keep any restored cache intact and skip network calls cleanly.
                        // Explicit manual pull-to-refresh may bypass OS VALIDATED lag if active transport is usable.
                        val canAttemptRemote =
                            if (allowUnvalidatedRetry) {
                                networkStateMonitor.hasUsableTransportForManualRetry()
                            } else {
                                networkStateMonitor.isCurrentlyOnline()
                            }
                        if (!canAttemptRemote) return@launch
                        val remoteTimeoutMs =
                            if (allowUnvalidatedRetry) HOME_MANUAL_REFRESH_TIMEOUT_MS else HOME_REMOTE_TIMEOUT_MS
                        // Bounded timeout inside loadInternal() ensures hung sockets/DNS cancel the coordinator job cleanly.
                        val (aiContentFilterPolicy, page) =
                            try {
                                withTimeout(remoteTimeoutMs) {
                                    val policyDeferred =
                                        async(Dispatchers.IO) {
                                            initialPolicy ?: loadAiContentFilterPolicy(refresh = false)
                                        }
                                    ensureVisitorData()
                                    val remotePage =
                                        app.vibra.startup.StartupWork.trace("home_request") { YouTube.home() }.getOrThrow()
                                    policyDeferred.await() to remotePage
                                }
                            } catch (timeout: TimeoutCancellationException) {
                                app.vibra.diagnostics.VibraHealthLogger.warn(
                                    "HOME",
                                    "home remote fetch timed out after ${remoteTimeoutMs}ms",
                                )
                                if (activeLoadGeneration.get() == loadGen && isCurrentHome(requestKey) && homePage.value == null) {
                                    loadError.value = R.string.error_unknown
                                }
                                return@launch
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (throwable: Throwable) {
                                reportException(throwable)
                                app.vibra.diagnostics.VibraHealthLogger.warn(
                                    "HOME",
                                    "home remote fetch failed: ${throwable.javaClass.simpleName}: ${throwable.message.orEmpty()}",
                                )
                                if (activeLoadGeneration.get() == loadGen && isCurrentHome(requestKey) && homePage.value == null) {
                                    loadError.value = R.string.error_unknown
                                }
                                return@launch
                            }
                        moodRepository.updateHomeChips(page.chips)
                        val filteredPage =
                            page.copy(
                                chips = page.chips,
                                sections =
                                    page.sections.map { section ->
                                        section.copy(
                                            items =
                                                filterAiContent(
                                                    section.items
                                                        .filterExplicit(hideExplicit)
                                                        .filterVideo(hideVideo)
                                                        .filterBlockedArtists(blockedArtistIds),
                                                    aiContentFilterPolicy,
                                                ),
                                        )
                                    }.filter(HomePage.Section::hasVisibleContent),
                            )
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        if (activeLoadGeneration.get() != loadGen || !isCurrentHome(requestKey)) return@launch
                        val (pageWithoutQuickPicks, remoteQuickPicksFallback) = filteredPage.extractQuickPicks()
                        val hasNewRemoteContent =
                            pageWithoutQuickPicks.sections.isNotEmpty() ||
                                remoteQuickPicksFallback?.items?.isNotEmpty() == true
                        val hasExistingRemoteContent = homePage.value?.sections?.isNotEmpty() == true
                        if (!hasNewRemoteContent && hasExistingRemoteContent) {
                            app.vibra.diagnostics.VibraHealthLogger.warn(
                                "HOME",
                                "anti-wipe: ignored empty remote HomePage to preserve existing valid sections",
                            )
                            return@launch
                        }
                        if (
                            quickPicksMode.first() == QuickPicks.QUICK_PICKS &&
                            (if (personalizedQuickPicks == null) cachedQuickPicks.fresh(remoteQuickPicks.value)?.items.isNullOrEmpty() else !personalizedQuickPicks.await())
                        ) {
                            remoteQuickPicksFallback?.takeIf { it.items.isNotEmpty() }?.let { fallback ->
                                remoteQuickPicks.value = fallback
                                // Vibra: mirror fallback remote Quick Picks into the adaptive home screen widget.
                                val fallbackSongs = fallback.items.filterIsInstance<SongItem>()
                                if (fallbackSongs.isNotEmpty()) {
                                    app.vibra.widget.VibraQuickPicksWidgetUpdater.onHomeQuickPicksUpdated(
                                        context = context,
                                        remoteSongs = fallbackSongs,
                                    )
                                }
                            }
                        }
                        val freshPublished =
                            synchronized(homePublishLock) {
                                if (activeLoadGeneration.get() != loadGen || !isCurrentHome(requestKey)) {
                                    false
                                } else {
                                    freshPublishedKey = requestKey
                                    applyRemoteHomePage(
                                        page = pageWithoutQuickPicks,
                                        replaceCommunitySection = true,
                                    )
                                    _showingCachedHome.value = false
                                    true
                                }
                            }
                        if (!freshPublished) return@launch
                        Timber.tag("VibraHomePipeline").d(
                            "page=1 rawYtm=%d afterFilters=%d published=%d hasCont=%b anonFallback=%b",
                            page.sections.size,
                            filteredPage.sections.size,
                            homePage.value?.sections?.size ?: 0,
                            homePage.value?.continuation != null,
                            page.isAnonymousFallback,
                        )
                        updateAllYtItems()
                        lastFreshLoadAtMs = System.currentTimeMillis()
                        app.vibra.startup.StartupWork.mark("home_fresh_published")
                        pageToCache = filteredPage
                        if (paginationAwaitingFreshPage) {
                            paginationAwaitingFreshPage = false
                        }
                        // Eagerly prefetch 2 additional InnerTube continuation pages in background
                        // (3 pages total) without blocking the initial frame or manual refresh completion.
                        if (homePage.value?.continuation != null && selectedChip.value == null) {
                            launchInitialContinuationsPrefetch(
                                loadGen = loadGen,
                                requestKey = requestKey,
                            )
                        }
                    }
                }

                if (activeLoadGeneration.get() != loadGen || !isCurrentHome(requestKey)) return
                // Saved once personalized picks have finished, and without any picks that came from the cache:
                // resaving those with a new date would keep them alive past the 24 hour limit.
                // Never persist an anonymous fallback or empty shell under an authenticated context key.
                val freshPage = pageToCache
                if (
                    freshPage != null &&
                    !freshPage.isAnonymousFallback &&
                    freshPage.sections.isNotEmpty() &&
                    app.vibra.startup.StartupOptions.cache &&
                    requestKey != null
                ) {
                    snapshots.write(requestKey, freshPage, cachedQuickPicks.fresh(remoteQuickPicks.value)?.items.orEmpty())
                }
                updateAllLocalItems()

                viewModelScope.launch(Dispatchers.IO) {
                    if (app.vibra.startup.StartupOptions.deferred) {
                        app.vibra.startup.StartupWork.optional("similar_recommendations") { loadSimilarRecommendations(requestKey) }
                    } else loadSimilarRecommendations(requestKey)
                }.trackForYouSource()

                updateAllYtItems()

                isInitialLoadComplete.value = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                reportException(e)
                if (activeLoadGeneration.get() == loadGen && isCurrentHome(requestKey) && homePage.value == null) {
                    loadError.value = R.string.error_unknown
                }
            } finally {
                if (activeLoadGeneration.get() == loadGen) {
                    isInitialLoadComplete.value = true
                    isLoading.value = false
                    app.vibra.startup.StartupWork.mark("home_refresh_complete")
                }
            }
        }

        // Without a visitor id YouTube answers the home request with an empty shell. Share App's
        // single-flight visitorData fetch so cold start never fires a redundant serial network call.
        private suspend fun ensureVisitorData() {
            if (!YouTube.visitorData.isNullOrBlank()) return
            moe.rukamori.archivetune.App.fetchOrAwaitVisitorData(context)
        }

        private suspend fun loadSimilarRecommendations(requestKey: String? = null) {
            val hideExplicit = context.dataStore.get(HideExplicitKey, false)
            val hideVideo = context.dataStore.get(HideVideoKey, false)
            val blockedArtistIds = database.getBlockedArtistIds().toSet()
            val aiContentFilterPolicy = loadAiContentFilterPolicy()
            val fromTimeStamp = System.currentTimeMillis() - 86400000 * 7 * 2

            val artistRecommendations =
                database
                    .mostPlayedMusicArtists(fromTimeStamp, limit = 10)
                    .first()
                    .filter { it.artist.blockedAt == null && it.artist.isYouTubeArtist }
                    .shuffled()
                    // Vibra: one related artist trims the prefetch without emptying the home.
                    .take(if (app.vibra.power.PowerSave.level.value == app.vibra.power.PowerSaveLevel.OFF) 3 else 1)
                    .mapNotNull { artist ->
                        val ownAlbums = mutableListOf<moe.rukamori.archivetune.innertube.models.AlbumItem>()
                        val ownSongs = mutableListOf<moe.rukamori.archivetune.innertube.models.SongItem>()
                        val relatedItems = mutableListOf<YTItem>()
                        YouTube.artist(artist.id).onSuccess { page ->
                            val sections = page.sections
                            sections.forEachIndexed { idx, section ->
                                val isTrailingRelated =
                                    idx >= (sections.size - 2).coerceAtLeast(0) &&
                                        section.items.any { it is moe.rukamori.archivetune.innertube.models.ArtistItem }
                                if (isTrailingRelated) {
                                    relatedItems += section.items
                                } else {
                                    section.items.forEach { yt ->
                                        when (yt) {
                                            is moe.rukamori.archivetune.innertube.models.AlbumItem -> ownAlbums += yt
                                            is moe.rukamori.archivetune.innertube.models.SongItem -> ownSongs += yt
                                            else -> Unit
                                        }
                                    }
                                }
                            }
                            // Preserve trailing similar/featured sections only when a full artist page exists.
                            if (relatedItems.isEmpty() && sections.size >= 3) {
                                relatedItems += sections.lastOrNull()?.items.orEmpty()
                                    .filterNot { it is PodcastItem || it is EpisodeItem }
                            }
                        }
                        val filteredOwn =
                            filterAiContent(
                                (ownAlbums.distinctBy { it.id }.sortedByDescending { it.year ?: 0 } +
                                    ownSongs.distinctBy { it.id })
                                    .filterExplicit(hideExplicit)
                                    .filterVideo(hideVideo)
                                    .filterBlockedArtists(blockedArtistIds),
                                aiContentFilterPolicy,
                            )
                        val ownIds = filteredOwn.mapTo(HashSet()) { it.id }
                        val filteredRelated =
                            filterAiContent(
                                relatedItems
                                    .distinctBy { it.id }
                                    .filter { it.id != artist.id && it.id !in ownIds }
                                    .filterExplicit(hideExplicit)
                                    .filterVideo(hideVideo)
                                    .filterBlockedArtists(blockedArtistIds),
                                aiContentFilterPolicy,
                            ).shuffled()
                        if (filteredOwn.isEmpty() && filteredRelated.isEmpty()) return@mapNotNull null
                        SimilarRecommendation(
                            title = artist,
                            items = filteredRelated.ifEmpty { filteredOwn },
                            ownItems = filteredOwn,
                        )
                    }

            val songRecommendations =
                database
                    .mostPlayedSongs(fromTimeStamp, limit = 10)
                    .first()
                    .filter { !it.song.isPodcast && it.album != null }
                    .shuffled()
                    // Vibra: no speculative next/related requests in battery saver.
                    .take(if (app.vibra.power.PowerSave.level.value == app.vibra.power.PowerSaveLevel.OFF) 2 else 0)
                    .mapNotNull { song ->
                        val endpoint =
                            YouTube.next(WatchEndpoint(videoId = song.id)).getOrNull()?.relatedEndpoint
                                ?: return@mapNotNull null
                        val page = YouTube.related(endpoint).getOrNull() ?: return@mapNotNull null
                        SimilarRecommendation(
                            title = song,
                            items =
                                filterAiContent(
                                    (
                                        page.songs.shuffled().take(8) +
                                            page.albums.shuffled().take(4) +
                                            page.artists.shuffled().take(4) +
                                            page.playlists.shuffled().take(4)
                                    ).filterExplicit(hideExplicit)
                                        .filterVideo(hideVideo)
                                        .filterBlockedArtists(blockedArtistIds),
                                    aiContentFilterPolicy,
                                ).shuffled()
                                    .ifEmpty { return@mapNotNull null },
                        )
                    }

            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (!isCurrentHome(requestKey)) return
            similarRecommendations.value = (artistRecommendations + songRecommendations).shuffled()

            updateAllYtItems()
        }

        private fun clearAccountData() {
            accountRefreshGeneration.incrementAndGet()
            _accountName.value = ""
            _accountImageUrl.value = null
            accountPlaylists.value = null
            _accountChannelsState.value = AccountChannelsState.Empty
        }

        private fun beginAccountRefresh(): Long = accountRefreshGeneration.incrementAndGet()

        private fun isCurrentAccountRefresh(refreshGeneration: Long): Boolean =
            accountRefreshGeneration.get() == refreshGeneration

        private fun prepareYouTubeAccount(cookie: String): Boolean =
            try {
                YouTube.cookie = cookie
                true
            } catch (e: Exception) {
                Timber.e(e, "Failed to set YouTube cookie")
                false
            }

        private suspend fun refreshAccountIdentity(refreshGeneration: Long) {
            if (!isCurrentAccountRefresh(refreshGeneration)) return
            // Preserve existing _accountName / _accountImageUrl until fresh data arrives so transient offline
            // failures never revert the user's profile header to "Guest".
            if (_accountChannelsState.value is AccountChannelsState.Empty) {
                _accountChannelsState.value = AccountChannelsState.Loading
            }

            try {
                YouTube
                    .accountInfo()
                    .onSuccess { info ->
                        if (!isCurrentAccountRefresh(refreshGeneration)) return@onSuccess
                        _accountName.value = info.name
                        _accountImageUrl.value = info.thumbnailUrl
                        context.dataStore.edit { preferences ->
                            if (isCurrentAccountRefresh(refreshGeneration)) {
                                preferences[AccountNameKey] = info.name
                                info.email?.takeIf { it.isNotBlank() }?.let { email ->
                                    preferences[AccountEmailKey] = email
                                }
                            }
                        }
                    }.onFailure { error ->
                        if (error is CancellationException) throw error
                        Timber.w(error, "Failed to fetch account info")
                    }

                YouTube
                    .accountChannels()
                    .onSuccess { channels ->
                        if (!isCurrentAccountRefresh(refreshGeneration)) return@onSuccess
                        _accountChannelsState.value = channels
                            .map { it.toUiModel() }
                            .takeIf { it.size > 1 }
                            ?.let { AccountChannelsState.Success(AccountChannelCollection(it)) }
                            ?: AccountChannelsState.Empty
                    }.onFailure { error ->
                        Timber.w(error, "Failed to fetch account channels")
                        reportException(error)
                        if (isCurrentAccountRefresh(refreshGeneration)) {
                            _accountChannelsState.value = AccountChannelsState.Error(error.message.orEmpty())
                        }
                    }
            } catch (e: CancellationException) {
                if (isCurrentAccountRefresh(refreshGeneration)) {
                    _accountChannelsState.value = AccountChannelsState.Empty
                }
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Exception fetching account info")
                reportException(e)
                if (isCurrentAccountRefresh(refreshGeneration)) {
                    _accountChannelsState.value = AccountChannelsState.Error(e.message.orEmpty())
                }
            }
        }

        private fun AccountChannel.toUiModel(): AccountChannelUiModel =
            AccountChannelUiModel(
                name = name,
                byline = byline.orEmpty(),
                channelHandle = channelHandle.orEmpty(),
                thumbnailUrl = thumbnailUrl,
                dataSyncId = dataSyncId,
                isSelected = isSelected,
            )

        private suspend fun refreshAccountPlaylistsInternal(refreshGeneration: Long) {
            try {
                YouTube
                    .library("FEmusic_liked_playlists")
                    .completed()
                    .onSuccess {
                        if (!isCurrentAccountRefresh(refreshGeneration)) return@onSuccess
                        val lists =
                            it.items.filterIsInstance<PlaylistItem>().filterNot { playlist ->
                                playlist.id == "SE"
                            }
                        accountPlaylists.value = lists
                    }.onFailure { error ->
                        if (error is CancellationException) throw error
                        Timber.w(error, "Failed to fetch account playlists")
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Exception fetching account playlists")
            }
        }

        /**
         * Progressively prefetches up to [EAGER_CONTINUATION_PAGES] additional InnerTube Home
         * continuation pages right after page 1 publishes so the Home feed is rich (2–3 pages deep)
         * without blocking first paint or manual refresh completion.
         */
        private fun launchInitialContinuationsPrefetch(
            loadGen: Long,
            requestKey: String?,
        ) {
            continuationPrefetchJob?.cancel()
            continuationPrefetchJob =
                viewModelScope.launch(Dispatchers.IO) {
                    repeat(EAGER_CONTINUATION_PAGES) {
                        if (activeLoadGeneration.get() != loadGen || !isCurrentHome(requestKey) || selectedChip.value != null) {
                            return@launch
                        }
                        val nextToken = homePage.value?.continuation ?: return@launch
                        if (feedExhausted) return@launch
                        val advanced =
                            try {
                                withTimeout(CONTINUATION_PAGE_TIMEOUT_MS) {
                                    fetchAndAppendContinuation(nextToken, requestKey)
                                }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Throwable) {
                                false
                            }
                        if (!advanced) return@launch
                    }
                }.trackForYouSource()
        }

        private fun loadMoreYouTubeItems(continuation: String?) {
            if (_showingCachedHome.value) {
                paginationAwaitingFreshPage = true
                return
            }
            if (feedExhausted || homePage.value == null || continuation == null) return
            if (!networkStateMonitor.isCurrentlyOnline()) return
            val now = System.currentTimeMillis()
            if (now - lastContinuationFailureAtMs in 0L until CONTINUATION_RETRY_COOLDOWN_MS) return
            val requestContext = activeHomeContext
            viewModelScope.launch(Dispatchers.IO) {
                fetchAndAppendContinuation(continuation, requestContext)
            }
        }

        private suspend fun fetchAndAppendContinuation(
            continuation: String?,
            requestContext: String?,
        ): Boolean {
            if (feedExhausted || homePage.value == null || !_isLoadingMore.compareAndSet(false, true)) return false
            val account = feedAccountKey()
            return try {
                homeLoadMutex.withLock {
                    val original = homePage.value ?: return@withLock false
                    if (feedAccountKey() != account || continuation != original.continuation) return@withLock false
                    val exposure = feedPolicy(account)
                    exposure.reserve((
                        original.sections.flatMap { it.items } + remoteQuickPicks.value?.items.orEmpty() +
                            similarRecommendations.value.orEmpty().flatMap { it.items } + accountPlaylists.value.orEmpty()
                        ).map { moe.rukamori.archivetune.home.HomeFeedExposure.key(it) })
                    val next =
                        YouTube
                            .home(
                                continuation = continuation,
                                useAccountContext = !original.isAnonymousFallback,
                            ).getOrElse { error ->
                                if (error is CancellationException) throw error
                                lastContinuationFailureAtMs = System.currentTimeMillis()
                                Timber.tag("VibraHomePipeline").d(
                                    "cont failed (%s): %s",
                                    error.javaClass.simpleName,
                                    error.message.orEmpty(),
                                )
                                return@withLock false
                            }
                    if (homePage.value !== original || feedAccountKey() != account || !isCurrentHome(requestContext)) return@withLock false
                    lastContinuationFailureAtMs = 0L
                    val blocked = database.getBlockedArtistIds().toSet()
                    val aiPolicy = loadAiContentFilterPolicy()
                    val hideExplicit = context.dataStore.get(HideExplicitKey, false)
                    val hideVideo = context.dataStore.get(HideVideoKey, false)
                    val candidates = next.sections.map { section ->
                        section.copy(items = filterAiContent(
                            section.items.filterExplicit(hideExplicit).filterVideo(hideVideo).filterBlockedArtists(blocked),
                            aiPolicy,
                        ))
                    }
                    // Deduplicate within the active session so continuations are never starved by 14-day history cooldown.
                    val allowed = exposure.acceptInSession(
                        candidates.flatMap { it.items }.map { moe.rukamori.archivetune.home.HomeFeedExposure.key(it) },
                    ).toMutableSet()
                    val additions = candidates.map { section ->
                        section.copy(
                            items = section.items.filter { allowed.remove(moe.rukamori.archivetune.home.HomeFeedExposure.key(it)) },
                            featuredCards = emptyList(),
                        )
                    }.filter { it.items.isNotEmpty() }
                    val repeatedToken = continuation != null && continuation == next.continuation
                    if (additions.isEmpty()) {
                        consecutiveEmptyContinuations++
                    } else {
                        consecutiveEmptyContinuations = 0
                    }
                    val nextToken = if (repeatedToken) null else next.continuation
                    feedExhausted =
                        repeatedToken ||
                            nextToken == null ||
                            consecutiveEmptyContinuations >= MAX_EMPTY_CONTINUATIONS
                    val merged = next.copy(
                        chips = original.chips,
                        sections = original.sections + additions,
                        continuation = if (feedExhausted) null else nextToken,
                        isAnonymousFallback = original.isAnonymousFallback,
                    )
                    if (!isCurrentHome(requestContext) || homePage.value !== original) return@withLock false
                    loadedContinuationPages++
                    applyRemoteHomePage(merged, replaceCommunitySection = false)
                    Timber.tag("VibraHomePipeline").d(
                        "cont=#%d rawYtm=%d appended=%d totalYtm=%d emptyStreak=%d hasNextCont=%b",
                        loadedContinuationPages,
                        next.sections.size,
                        additions.size,
                        homePage.value?.sections?.size ?: 0,
                        consecutiveEmptyContinuations,
                        merged.continuation != null,
                    )
                    updateAllYtItems()
                    !feedExhausted && merged.continuation != null
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                lastContinuationFailureAtMs = System.currentTimeMillis()
                Timber.w("Home continuation unavailable (%s)", error.javaClass.simpleName)
                false
            } finally {
                _isLoadingMore.value = false
            }
        }
        private fun toggleChip(chip: HomePage.Chip?) {
            val gen = chipLoadGeneration.incrementAndGet()
            chipLoadJob?.cancel()
            chipLoadJob = null
            continuationPrefetchJob?.cancel()
            continuationPrefetchJob = null

            val isDeselect = chip == null || (chip == selectedChip.value && previousHomePage.value != null)
            if (isDeselect) {
                val hadSelectedChip = selectedChip.value != null
                val restoredPage = previousHomePage.value
                val restoredQuickPicks = previousRemoteQuickPicks.value
                val restoredCommunity = previousCommunitySection.value
                if (!hadSelectedChip && restoredPage == null) return

                // If a chip-scoped manual refresh is in flight when switching back to Music/VIBRA,
                // cancel it cleanly so isRefreshing releases immediately without trapping the UI.
                if (activeRefreshChip != null) {
                    activeRefreshJob?.cancel()
                    activeRefreshJob = null
                    activeRefreshChip = null
                    isRefreshing.value = false
                }

                feedExhausted = false
                consecutiveEmptyContinuations = 0
                lastContinuationFailureAtMs = 0L
                previousHomePage.value = null
                previousRemoteQuickPicks.value = null
                previousCommunitySection.value = null
                selectedChip.value = null

                if (restoredPage != null) {
                    homePage.value = restoredPage
                    remoteQuickPicks.value = restoredQuickPicks
                    updateCommunitySection(restoredCommunity)
                }

                // Run exposure accounting, combined YT list rebuild, and fallback reload strictly off-main-thread.
                chipLoadJob =
                    viewModelScope.launch(Dispatchers.Default) {
                        if (chipLoadGeneration.get() != gen) return@launch
                        val policy = feedPolicy(feedAccountKey())
                        policy.resetSession()
                        restoredPage?.sections?.let { restoredSections ->
                            policy.reserve(
                                restoredSections.flatMap { it.items }.map { moe.rukamori.archivetune.home.HomeFeedExposure.key(it) },
                            )
                        }
                        updateAllYtItems()
                        if (restoredPage == null) {
                            withContext(Dispatchers.IO) {
                                load(forceRestart = true, allowUnvalidatedRetry = false)
                            }
                        }
                    }
                return
            }

            if (selectedChip.value == null && homePage.value != null) {
                previousHomePage.value = homePage.value
                previousRemoteQuickPicks.value = remoteQuickPicks.value
                previousCommunitySection.value = communitySection.value
            }

            chipLoadJob =
                viewModelScope.launch(Dispatchers.IO) {
                    fetchChipPage(
                        chip = chip,
                        chipGen = gen,
                        timeoutMs = HOME_MANUAL_REFRESH_TIMEOUT_MS,
                    )
                }
        }

        private suspend fun fetchChipPage(
            chip: HomePage.Chip,
            chipGen: Long,
            timeoutMs: Long,
        ): Boolean {
            val hideExplicit = context.dataStore.get(HideExplicitKey, false)
            val hideVideo = context.dataStore.get(HideVideoKey, false)
            val blockedArtistIds = database.getBlockedArtistIds().toSet()
            val aiContentFilterPolicy = loadAiContentFilterPolicy()
            val nextSections =
                try {
                    withTimeout(timeoutMs) {
                        YouTube.home(params = chip.endpoint?.params).getOrThrow()
                    }
                } catch (timeout: TimeoutCancellationException) {
                    app.vibra.diagnostics.VibraHealthLogger.warn(
                        "HOME",
                        "chip '${chip.title}' fetch timed out after ${timeoutMs}ms",
                    )
                    return false
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (throwable: Throwable) {
                    reportException(throwable)
                    return false
                }
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (chipLoadGeneration.get() != chipGen) return false

            val preservedChips = homePage.value?.chips ?: previousHomePage.value?.chips ?: nextSections.chips
            val filteredPage =
                nextSections.copy(
                    chips = preservedChips,
                    sections =
                        nextSections.sections.map { section ->
                            section.copy(
                                items =
                                    filterAiContent(
                                        section.items
                                            .filterExplicit(hideExplicit)
                                            .filterVideo(hideVideo)
                                            .filterBlockedArtists(blockedArtistIds),
                                        aiContentFilterPolicy,
                                    ),
                            )
                        }.filter(HomePage.Section::hasVisibleContent),
                )
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (chipLoadGeneration.get() != chipGen) return false

            val (pageWithoutQuickPicks, selectedQuickPicks) = filteredPage.extractQuickPicks()
            remoteQuickPicks.value = selectedQuickPicks?.takeIf { it.items.isNotEmpty() }
            applyRemoteHomePage(
                page = pageWithoutQuickPicks,
                replaceCommunitySection = true,
            )
            selectedChip.value = chip
            updateAllYtItems()
            return true
        }

        private fun openRemoteItem(itemId: String) {
            when (val item = _allYtItems.value.firstOrNull { it.id == itemId }) {
                is PodcastItem -> eventChannel.trySend(HomeEvent.OpenPodcast(item.browseId))
                is EpisodeItem -> {
                    eventChannel.trySend(
                        HomeEvent.PlayPodcastEpisode(
                            PodcastPlaybackRequest(
                                title = item.podcast?.name ?: item.title,
                                items = ImmutableList.of(item.toMediaMetadata()),
                                startIndex = 0,
                            ),
                        ),
                    )
                }

                else -> Unit
            }
        }

        fun onAction(action: HomeAction) {
            when (action) {
                HomeAction.Refresh -> refresh()
                is HomeAction.SelectChip -> toggleChip(action.chip)
                is HomeAction.LoadMore -> loadMoreYouTubeItems(action.continuation)
                is HomeAction.OpenRemoteItem -> openRemoteItem(action.itemId)
            }
        }

        private fun refresh() {
            val now = System.currentTimeMillis()
            val chipAtStart = selectedChip.value
            if (isRefreshing.value && activeRefreshJob?.isActive == true && activeRefreshChip == chipAtStart) {
                val elapsed = now - refreshStartedAtMs
                if (elapsed < HOME_REFRESH_STUCK_THRESHOLD_MS) return
                app.vibra.diagnostics.VibraHealthLogger.warn(
                    "HOME",
                    "refresh() was stuck for ${elapsed}ms; cancelling hung job and restarting",
                )
            }
            activeRefreshJob?.cancel()
            chipLoadJob?.cancel()
            chipLoadJob = null
            continuationPrefetchJob?.cancel()
            continuationPrefetchJob = null

            val myRefreshGen = refreshGeneration.incrementAndGet()
            activeRefreshChip = chipAtStart
            refreshStartedAtMs = now
            feedExhausted = false
            activeRefreshJob =
                viewModelScope.launch(Dispatchers.IO) {
                    isRefreshing.value = true
                    try {
                        networkStateMonitor.recheckNow("home_manual_refresh")
                        // Run YTM Home (or active chip feed), Spotify Home (bounded timeout), and local Quick Picks
                        // IN PARALLEL so a slow/unavailable Spotify never stalls YouTube Home refresh and an
                        // active Podcast/mood chip never desyncs from homePage or previousHomePage.
                        supervisorScope {
                            if (chipAtStart != null) {
                                val chipGen = chipLoadGeneration.incrementAndGet()
                                launch {
                                    fetchChipPage(
                                        chip = chipAtStart,
                                        chipGen = chipGen,
                                        timeoutMs = HOME_MANUAL_REFRESH_TIMEOUT_MS,
                                    )
                                }
                            } else {
                                launch { load(forceRestart = true, allowUnvalidatedRetry = true) }
                            }
                            launch { spotifyHomeRepository.refreshAndAwait(force = true, timeoutMs = SPOTIFY_REFRESH_WAIT_TIMEOUT_MS) }
                            launch { refreshQuickPicks() }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        reportException(e)
                    } finally {
                        if (refreshGeneration.get() == myRefreshGen) {
                            isRefreshing.value = false
                            activeRefreshChip = null
                        }
                    }
                }
        }

        /**
         * Background/reconnect silent revalidation that NEVER mutates [isRefreshing], preventing
         * involuntary Pull-to-Refresh visual blur/fade animations in VibraHomeScreen.
         */
        private suspend fun revalidateSilently() {
            supervisorScope {
                launch { load(forceRestart = false, allowUnvalidatedRetry = false) }
                launch { refreshQuickPicks() }
            }
        }

        fun switchToAccount(
            account: SavedAccount,
            forceSyncOnSwitch: Boolean,
        ) {
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    beginAccountRefresh()
                    val authState = switchSavedYouTubeAccount(account).getOrThrow()

                    if (forceSyncOnSwitch && account.ytmSync && authState.hasLoginCookie) {
                        syncUtils.performFullSync(authoritative = true)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.e(e, "Error switching account")
                    reportException(e)
                }
            }
        }

        fun switchToAccountChannel(
            channel: AccountChannelUiModel,
            forceSyncOnSwitch: Boolean,
        ) {
            if (channel.dataSyncId.isBlank()) return

            viewModelScope.launch(Dispatchers.IO) {
                try {
                    val refreshGeneration = beginAccountRefresh()
                    _accountChannelsState.value = AccountChannelsState.Loading

                    context.dataStore.edit { preferences ->
                        preferences[DataSyncIdKey] = channel.dataSyncId
                        preferences[AccountNameKey] = channel.name
                        preferences[AccountChannelHandleKey] = channel.channelHandle
                        if (channel.byline.contains("@")) {
                            preferences[AccountEmailKey] = channel.byline
                        }
                    }

                    val authState =
                        context.dataStore.data
                            .first()
                            .toPlaybackAuthState()
                    YouTube.authState = authState

                    supervisorScope {
                        launch { refreshAccountIdentity(refreshGeneration) }
                        launch { refreshAccountPlaylistsInternal(refreshGeneration) }
                    }

                    if (forceSyncOnSwitch && context.dataStore.get(YtmSyncKey, true) && authState.hasLoginCookie) {
                        syncUtils.performFullSync(authoritative = true)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.e(e, "Error switching account channel")
                    reportException(e)
                    _accountChannelsState.value = AccountChannelsState.Error(e.message.orEmpty())
                }
            }
        }

        init {
            observeQuickPicks()

            if (!app.vibra.startup.StartupOptions.progressive) viewModelScope.launch(Dispatchers.IO) {
                load()
            }

            viewModelScope.launch(Dispatchers.IO) {
                aiContentFilterSettings
                    .drop(1)
                    .collectLatest {
                        isLoading.filter { loading -> !loading }.first()
                        load()
                    }
            }

            viewModelScope.launch(Dispatchers.IO) {
                context.dataStore.data
                    .map { it[SpeedDialSongIdsKey].orEmpty() }
                    .distinctUntilChanged()
                    .collect {
                        loadSpeedDialItems()
                    }
            }

            viewModelScope.launch(Dispatchers.IO) {
                database
                    .blockedArtistIds()
                    .map { it.toSet() }
                    .distinctUntilChanged()
                    .drop(1)
                    .collectLatest { blockedArtistIds ->
                        onBlockedArtistsChanged(blockedArtistIds)
                    }
            }

            viewModelScope.launch(Dispatchers.IO) {
                if (app.vibra.startup.StartupOptions.deferred) {
                    app.vibra.startup.StartupWork.optional("playlist_cleanup") { syncUtils.cleanupDuplicatePlaylists() }
                } else {
                    kotlinx.coroutines.delay(3000)
                    syncUtils.cleanupDuplicatePlaylists()
                }
            }

            // Auto-recovery on Offline -> Online transition (asymmetric debounce + deduplication gate).
            // Never touches active playback or isRefreshing; revalidates silently when stale (>15m), cached, or previously failed.
            viewModelScope.launch(Dispatchers.IO) {
                var wasOffline = networkStateMonitor.status.value.isOffline
                networkStateMonitor.status.collect { currentStatus ->
                    if (currentStatus.isOffline) {
                        wasOffline = true
                        return@collect
                    }
                    if (!wasOffline) return@collect
                    wasOffline = false
                    val shouldRefresh =
                        app.vibra.home.HomeCacheSwrPolicy.shouldAutoRefreshOnReconnect(
                            hasPage = homePage.value != null,
                            showingCachedHome = _showingCachedHome.value,
                            hasError = loadError.value != null,
                            lastFreshLoadAtMs = lastFreshLoadAtMs,
                        )
                    if (shouldRefresh || accountPlaylists.value == null) {
                        autoRefreshGate.runIfAllowed {
                            val cookie = context.dataStore.get(InnerTubeCookieKey, "")
                            supervisorScope {
                                if (hasYouTubeLoginCookie(cookie)) {
                                    val refreshGeneration = beginAccountRefresh()
                                    launch { refreshAccountIdentity(refreshGeneration) }
                                    launch { refreshAccountPlaylistsInternal(refreshGeneration) }
                                }
                                if (shouldRefresh) {
                                    loadError.value = null
                                    launch { revalidateSilently() }
                                }
                            }
                        }
                    }
                }
            }

            // Silent revalidation after returning from background/Doze when Home is stale, cached, or errored.
            viewModelScope.launch(Dispatchers.IO) {
                networkStateMonitor.foregroundResumes.collect {
                    if (!networkStateMonitor.isCurrentlyOnline()) return@collect
                    val shouldRefresh =
                        app.vibra.home.HomeCacheSwrPolicy.shouldAutoRefreshOnReconnect(
                            hasPage = homePage.value != null,
                            showingCachedHome = _showingCachedHome.value,
                            hasError = loadError.value != null,
                            lastFreshLoadAtMs = lastFreshLoadAtMs,
                        )
                    if (shouldRefresh) {
                        autoRefreshGate.runIfAllowed {
                            loadError.value = null
                            revalidateSilently()
                        }
                    }
                }
            }

            viewModelScope.launch(Dispatchers.IO) {
                context.dataStore.data
                    .map { prefs ->
                        // Vibra: the UI may force English; content defaults still follow the system locale.
                        val systemLocale = android.content.res.Resources.getSystem().configuration.locales[0] ?: java.util.Locale.getDefault()
                        val key = if (app.vibra.startup.StartupOptions.progressive) app.vibra.home.HomeSnapshotDisk.contextKey(
                            prefs[InnerTubeCookieKey], prefs[DataSyncIdKey],
                            prefs[moe.rukamori.archivetune.constants.ContentCountryKey]?.takeUnless { it == moe.rukamori.archivetune.constants.SYSTEM_DEFAULT } ?: systemLocale.country,
                            prefs[moe.rukamori.archivetune.constants.ContentLanguageKey]?.takeUnless { it == moe.rukamori.archivetune.constants.SYSTEM_DEFAULT } ?: systemLocale.toLanguageTag(),
                        ) else prefs[InnerTubeCookieKey].orEmpty()
                        Triple(key, prefs[InnerTubeCookieKey], prefs.toPlaybackAuthState())
                    }
                    .distinctUntilChanged { old, new -> old.first == new.first }
                    .collectLatest { (key, cookie, auth) ->
                        try {
                            val previousCookie = activeHomeCookie
                            val sameAccount = previousCookie == cookie
                            var shouldRestoreCache = false
                            if (app.vibra.startup.StartupOptions.progressive) {
                                val previous = activeHomeContext
                                val preserveOfflineHome =
                                    previous != null &&
                                        previous != key &&
                                        sameAccount &&
                                        !networkStateMonitor.isCurrentlyOnline() &&
                                        homePage.value != null
                                activeHomeContext = key
                                activeHomeCookie = cookie
                                YouTube.authState = auth
                                if (preserveOfflineHome) {
                                    app.vibra.diagnostics.VibraHealthLogger.info(
                                        "HOME",
                                        "contextKey changed offline for same account; preserving visible Home & disk cache",
                                    )
                                } else {
                                    if (previous != null && previous != key) {
                                        chipLoadJob?.cancel()
                                        paginationAwaitingFreshPage = false
                                        if (!sameAccount) clearAccountData()
                                        synchronized(homePublishLock) {
                                            freshPublishedKey = null
                                            homePage.value = null
                                            remoteQuickPicks.value = null
                                            similarRecommendations.value = null
                                            updateCommunitySection(null)
                                            selectedChip.value = null
                                            previousHomePage.value = null
                                            previousRemoteQuickPicks.value = null
                                            previousCommunitySection.value = null
                                            isInitialLoadComplete.value = false
                                            _showingCachedHome.value = false
                                        }
                                        updateAllYtItems()
                                    } else if (previous == null) {
                                        freshPublishedKey = null
                                    }
                                    shouldRestoreCache = true
                                }
                            } else {
                                activeHomeCookie = cookie
                            }
                            val isLoggedIn = hasYouTubeLoginCookie(cookie)
                            val shouldSynchronize =
                                shouldSynchronizeAuthenticatedSession(
                                    previousLoginState = previousLoginState,
                                    isLoggedIn = isLoggedIn,
                                )
                            previousLoginState = isLoggedIn

                            if (isLoggedIn && cookie != null && cookie.isNotEmpty()) {
                                if (!prepareYouTubeAccount(cookie)) {
                                    loginSyncJob?.cancel()
                                    loginSyncJob = null
                                    clearAccountData()
                                    // This observer owns the first load: returning without one leaves the skeleton forever.
                                    if (app.vibra.startup.StartupOptions.progressive) {
                                        supervisorScope {
                                            if (shouldRestoreCache) {
                                                launch {
                                                    app.vibra.home.optionalStep({ failure ->
                                                        reportException(failure)
                                                        _showingCachedHome.value = false
                                                    }) { restoreHome(key) }
                                                }
                                            }
                                            load()
                                        }
                                    }
                                    return@collectLatest
                                }

                                val refreshGeneration = beginAccountRefresh()
                                supervisorScope {
                                    if (shouldRestoreCache) {
                                        // Overlap cache restore with network load(); homePublishLock + freshPublishedKey
                                        // ensure stale cache never overwrites a faster network response.
                                        launch {
                                            app.vibra.home.optionalStep({ failure ->
                                                reportException(failure)
                                                _showingCachedHome.value = false
                                            }) { restoreHome(key) }
                                        }
                                    }
                                    launch { refreshAccountIdentity(refreshGeneration) }
                                    launch { refreshAccountPlaylistsInternal(refreshGeneration) }
                                    load()
                                }

                                if (shouldSynchronize) {
                                    // Vibra: run login-triggered sync on a tracked viewModelScope job so same-account
                                    // DataStore updates (e.g. visitorData/dataSyncId) don't cancel performFullSync() halfway,
                                    // while logout or account switches still cancel and join any previous job cleanly.
                                    val previousJob = loginSyncJob
                                    loginSyncJob =
                                        viewModelScope.launch(Dispatchers.IO) {
                                            try {
                                                previousJob?.cancelAndJoin()
                                                if (context.dataStore.get(YtmSyncKey, true)) {
                                                    syncUtils.performFullSync()
                                                }
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (e: Exception) {
                                                Timber.e(e, "Error during login-triggered sync")
                                                reportException(e)
                                            }
                                        }
                                } else if (!sameAccount) {
                                    loginSyncJob?.cancel()
                                    loginSyncJob = null
                                }
                            } else {
                                loginSyncJob?.cancel()
                                loginSyncJob = null
                                clearAccountData()
                                if (app.vibra.startup.StartupOptions.progressive) {
                                    supervisorScope {
                                        if (shouldRestoreCache) {
                                            launch {
                                                app.vibra.home.optionalStep({ failure ->
                                                    reportException(failure)
                                                    _showingCachedHome.value = false
                                                }) { restoreHome(key) }
                                            }
                                        }
                                        load()
                                    }
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Timber.e(e, "Error processing cookie change")
                            if (!hasYouTubeLoginCookie(cookie)) {
                                clearAccountData()
                            }
                            if (app.vibra.startup.StartupOptions.progressive && !isInitialLoadComplete.value) load()
                        }
                    }
            }
        }

        private companion object {
            const val HOME_REMOTE_TIMEOUT_MS: Long = 18_000L
            const val HOME_MANUAL_REFRESH_TIMEOUT_MS: Long = 10_000L
            const val HOME_REFRESH_STUCK_THRESHOLD_MS: Long = 15_000L
            const val CONTINUATION_PAGE_TIMEOUT_MS: Long = 6_500L
            const val CONTINUATION_RETRY_COOLDOWN_MS: Long = 1_500L
            const val MAX_EMPTY_CONTINUATIONS: Int = 3
            const val SPOTIFY_REFRESH_WAIT_TIMEOUT_MS: Long = 4_000L
            const val EAGER_CONTINUATION_PAGES: Int = 3
        }
    }
