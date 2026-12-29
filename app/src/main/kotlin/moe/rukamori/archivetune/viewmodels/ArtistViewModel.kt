/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.viewmodels

import android.content.Context
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vibra.canvas.AppleArtistArt
import app.vibra.canvas.AppleArtistArtRepository
import app.vibra.canvas.ArtistLogoRepository
import app.vibra.canvas.ArtistUpcomingReleaseRepository
import app.vibra.canvas.TitleLogo
import app.vibra.canvas.UpcomingRelease
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.artist.ArtistBlockRequest
import moe.rukamori.archivetune.artist.ObserveArtistBlockedUseCase
import moe.rukamori.archivetune.artist.SetArtistBlockedUseCase
import moe.rukamori.archivetune.constants.HideExplicitKey
import moe.rukamori.archivetune.constants.HideVideoKey
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.extensions.filterBlockedArtists
import moe.rukamori.archivetune.extensions.filterExplicit
import moe.rukamori.archivetune.extensions.filterExplicitAlbums
import moe.rukamori.archivetune.extensions.filterVideo
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.filterExplicit
import moe.rukamori.archivetune.innertube.models.filterVideo
import moe.rukamori.archivetune.innertube.pages.ArtistPage
import moe.rukamori.archivetune.innertube.pages.ArtistSection
import moe.rukamori.archivetune.innertube.pages.ArtistSectionLayout
import moe.rukamori.archivetune.utils.dataStore
import moe.rukamori.archivetune.utils.get
import moe.rukamori.archivetune.utils.reportException

sealed interface ArtistBlockState {
    data object Loading : ArtistBlockState

    @Immutable
    data class Success(
        val isBlocked: Boolean,
    ) : ArtistBlockState

    data object Empty : ArtistBlockState

    @Immutable
    data class Error(
        @StringRes val messageRes: Int,
    ) : ArtistBlockState
}

sealed interface ArtistAction {
    data object Share : ArtistAction

    data object CopyLink : ArtistAction

    data object ToggleBlock : ArtistAction
}

sealed interface ArtistEvent {
    @Immutable
    data class Share(
        val link: String,
    ) : ArtistEvent

    @Immutable
    data class CopyLink(
        val link: String,
    ) : ArtistEvent

    @Immutable
    data class ShowMessage(
        @StringRes val messageRes: Int,
    ) : ArtistEvent
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ArtistViewModel
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val database: MusicDatabase,
        observeArtistBlocked: ObserveArtistBlockedUseCase,
        private val setArtistBlocked: SetArtistBlockedUseCase,
        private val detailPageCache: app.vibra.cache.DetailPageCache,
        private val enrichmentRegistry: app.vibra.metadata.MetadataEnrichmentRegistry,
        private val hybridAlbumResolver: app.vibra.hybrid.HybridAlbumResolver,
        private val customArtistLogoStore: app.vibra.canvas.CustomArtistLogoStore,
        savedStateHandle: SavedStateHandle,
    ) : ViewModel() {
        val artistId = savedStateHandle.get<String>("artistId")!!

        // Synchronous frame-0 cache peek (0ms reopen, zero skeleton flash)
        private val initialCacheLookup = detailPageCache.peekArtist(artistId)
        private val initialCached = initialCacheLookup.valueOrNull()
        private val initialCachedName: String? = initialCached?.artistPage?.artist?.title
        private val initialPersistedArt: AppleArtistArt? =
            AppleArtistArtRepository.shared.cached(artistId)
                ?: enrichmentRegistry
                    .peek(
                        entityKey = app.vibra.metadata.MetadataNormalization.artistEntityKey(artistId),
                        lookupAlias = initialCachedName?.let { app.vibra.metadata.MetadataNormalization.artistLookupAlias(it) },
                    )?.takeIf { it.source != app.vibra.metadata.EnrichmentSource.NEGATIVE && !it.imageUrl.isNullOrBlank() }
                    ?.let { entry ->
                        AppleArtistArt(
                            appleArtistId = entry.externalId?.toLongOrNull() ?: 0L,
                            heroUrl = entry.imageUrl!!,
                            logoUrl = entry.logoUrl,
                            logoAspect = entry.logoAspect ?: 2.5f,
                            videoUrl = entry.animatedArtworkUrl,
                            background = entry.bgColor,
                            accent = entry.accentColor,
                        )
                    }
        private val initialCustomLogo: TitleLogo? = customArtistLogoStore.cached(artistId)
        private val initialCachedLogo: TitleLogo? =
            initialCachedName?.takeIf { it.isNotBlank() }?.let { ArtistLogoRepository.shared.cached(artistId, it) }

        private val _customLogo = MutableStateFlow<TitleLogo?>(initialCustomLogo)
        val hasCustomLogo: StateFlow<Boolean> =
            _customLogo
                .map { it != null }
                .distinctUntilChanged()
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initialCustomLogo != null)

        private val _artistPage =
            MutableStateFlow<ArtistPage?>(
                initialCached?.let { mergeHybridAlbumsIntoPage(it.artistPage, it.hybridAlbums) },
            )
        val artistPage = _artistPage.asStateFlow()

        private val _isRefreshing = MutableStateFlow(false)
        val isRefreshing = _isRefreshing.asStateFlow()

        private val _remoteFetchFailed = MutableStateFlow(false)

        private val secondaryCoalescer =
            app.vibra.ui.state.UiUpdateCoalescer(
                initialValue =
                    ArtistSecondaryUi(
                        appleArt = initialPersistedArt,
                        artistLogo = initialCachedLogo,
                        upcomingRelease = ArtistUpcomingReleaseRepository.shared.cached(artistId),
                        popularTrackDurations = initialCached?.popularTrackDurations.orEmpty(),
                    ),
                scope = viewModelScope,
            )

        val appleArt: StateFlow<AppleArtistArt?> =
            secondaryCoalescer.state
                .map { it.appleArt }
                .distinctUntilChanged()
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), secondaryCoalescer.state.value.appleArt)

        val artistLogo: StateFlow<TitleLogo?> =
            combine(
                _customLogo,
                secondaryCoalescer.state.map { it.artistLogo }.distinctUntilChanged(),
            ) { custom, remote ->
                custom ?: remote
            }.distinctUntilChanged()
                .stateIn(
                    viewModelScope,
                    SharingStarted.WhileSubscribed(5_000),
                    initialCustomLogo ?: secondaryCoalescer.state.value.artistLogo,
                )

        // Vibra: upcoming announced release (iTunes pre-order + MusicBrainz fallback)
        val upcomingRelease: StateFlow<UpcomingRelease?> =
            secondaryCoalescer.state
                .map { it.upcomingRelease }
                .distinctUntilChanged()
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), secondaryCoalescer.state.value.upcomingRelease)

        val popularTrackDurations: StateFlow<Map<String, Int>> =
            secondaryCoalescer.state
                .map { it.popularTrackDurations }
                .distinctUntilChanged()
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), secondaryCoalescer.state.value.popularTrackDurations)

        private var fetchJob: Job? = null
        private var enrichmentJob: Job? = null
        private var popularDurationsJob: Job? = null
        private var hybridDiscoveryJob: Job? = null
        private var lastEnrichedKey: String? = null
        private var lastHybridDiscoveryKey: String? = null
        private var lastObservedFilters: Pair<Boolean, Boolean>? = null
        private val eventChannel = Channel<ArtistEvent>(capacity = Channel.BUFFERED)
        val events = eventChannel.receiveAsFlow()
        private var blockJob: Job? = null
        private var customLogoJob: Job? = null
        private var lastEnrichmentInput: ArtistEnrichmentInput? = null

        val libraryArtist =
            database
                .artist(artistId)
                .stateIn(viewModelScope, SharingStarted.Lazily, null)
        val blockState =
            observeArtistBlocked(artistId)
                .map { blocked ->
                    if (blocked == null) {
                        ArtistBlockState.Empty
                    } else {
                        ArtistBlockState.Success(isBlocked = blocked)
                    }
                }.catch {
                    emit(ArtistBlockState.Error(R.string.error_unknown))
                }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ArtistBlockState.Loading)
        val librarySongs =
            context.dataStore.data
                .map { preferences ->
                    (preferences[HideExplicitKey] ?: false) to (preferences[HideVideoKey] ?: false)
                }
                .distinctUntilChanged()
                .flatMapLatest { (hideExplicit, hideVideo) ->
                    database.artistSongsByCreateDateAsc(artistId).map {
                        it.filterExplicit(hideExplicit).filterVideo(hideVideo)
                    }
                }.flowOn(Dispatchers.Default)
                .distinctUntilChanged()
                .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
        val libraryAlbums =
            context.dataStore.data
                .map { it[HideExplicitKey] ?: false }
                .distinctUntilChanged()
                .flatMapLatest { hideExplicit ->
                    database.artistAlbumsPreview(artistId).map { it.filterExplicitAlbums(hideExplicit) }
                }.flowOn(Dispatchers.Default)
                .distinctUntilChanged()
                .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

        // Anti-flicker fix: never trigger a transient Loading -> Local -> Remote flip while
        // the remote YouTube fetch is still in flight. Show local layout ONLY for truly local
        // artists OR as an offline/error fallback once remote fetch fails.
        val showLocal: StateFlow<Boolean> =
            combine(libraryArtist, librarySongs, artistPage, _remoteFetchFailed) { artist, songs, page, failed ->
                artist?.artist?.isLocal == true || (failed && page == null && songs.isNotEmpty())
            }.flowOn(Dispatchers.Default)
                .distinctUntilChanged()
                .stateIn(viewModelScope, SharingStarted.Eagerly, false)

        init {
            // Vibra: load device-local custom artist logo if saved for this artist
            viewModelScope.launch {
                val savedCustom = customArtistLogoStore.load(artistId)
                if (savedCustom != null && _customLogo.value == null) {
                    _customLogo.value = savedCustom
                }
            }

            viewModelScope.launch {
                context.dataStore.data
                    .map { preferences ->
                        (preferences[HideExplicitKey] ?: false) to (preferences[HideVideoKey] ?: false)
                    }
                    .distinctUntilChanged()
                    .collect { currentFilters ->
                        val isFirstEmission = lastObservedFilters == null
                        lastObservedFilters = currentFilters
                        if (isFirstEmission) {
                            when (initialCacheLookup) {
                                is app.vibra.cache.CacheLookup.HitFresh -> {
                                    val cached = initialCacheLookup.value
                                    val filtersMatch =
                                        cached.hideExplicitSnapshot == currentFilters.first &&
                                            cached.hideVideoSnapshot == currentFilters.second
                                    if (!filtersMatch) {
                                        fetchArtistsFromYTM(userInitiated = false, silentSwr = true)
                                    } else {
                                        if (cached.popularTrackDurations.isEmpty()) {
                                            enrichPopularTrackDurations(cached.artistPage.sections)
                                        }
                                        if (cached.hybridAlbums.isEmpty()) {
                                            launchHybridDiscographyDiscovery(cached.artistPage)
                                        }
                                    }
                                }
                                is app.vibra.cache.CacheLookup.HitStale -> {
                                    fetchArtistsFromYTM(userInitiated = false, silentSwr = true)
                                }
                                app.vibra.cache.CacheLookup.Miss -> {
                                    fetchArtistsFromYTM(userInitiated = false, silentSwr = false)
                                }
                            }
                        } else {
                            // Direct user filter change: immediate refresh (0ms latency)
                            detailPageCache.invalidateArtist(artistId)
                            fetchArtistsFromYTM(userInitiated = false, silentSwr = false)
                        }
                    }
            }

            // Enrich hero portrait/video (Apple Music) and official artist title logo
            // (Apple Music artistLogo primary, Wikidata P154 + Wikimedia Commons fallback)
            // as soon as artist identity & catalogue titles settle from remote or local library.
            viewModelScope.launch {
                combine(artistPage, libraryArtist, librarySongs, libraryAlbums) { page, localArtist, songs, albums ->
                    val name = page?.artist?.title ?: localArtist?.artist?.name
                    val channelIds =
                        buildSet {
                            add(artistId)
                            page?.artist?.id?.takeIf { it.isNotBlank() }?.let(::add)
                            page?.artist?.channelId?.takeIf { it.isNotBlank() }?.let(::add)
                            localArtist?.artist?.channelId?.takeIf { it.isNotBlank() }?.let(::add)
                        }
                    val catalogue =
                        buildList {
                            page?.sections?.forEach { section ->
                                section.items.forEach { item ->
                                    when (item) {
                                        is SongItem -> add(item.title)
                                        is AlbumItem -> add(item.title)
                                        else -> Unit
                                    }
                                }
                            }
                            songs.forEach { add(it.song.title) }
                            albums.forEach { add(it.album.title) }
                        }
                    ArtistEnrichmentInput(
                        artistName = name.orEmpty(),
                        channelIds = channelIds,
                        catalogueTitles = catalogue,
                    )
                }.distinctUntilChanged().collect { input ->
                    if (input.artistName.isBlank()) return@collect
                    // Instant memory-cache hits avoid any flicker on revisit
                    ArtistLogoRepository.shared.cached(artistId, input.artistName)?.let { cachedLogo ->
                        secondaryCoalescer.commitBackground { it.copy(artistLogo = cachedLogo) }
                    }
                    AppleArtistArtRepository.shared.cached(artistId)?.let { cachedArt ->
                        secondaryCoalescer.commitBackground { it.copy(appleArt = cachedArt) }
                        enrichmentRegistry.recordAppleArtistArt(artistId, input.artistName, cachedArt)
                    }
                    ArtistUpcomingReleaseRepository.shared.cached(artistId)?.let { cachedUpcoming ->
                        secondaryCoalescer.commitBackground { it.copy(upcomingRelease = cachedUpcoming) }
                    }
                    val key = "${input.artistName}|${input.catalogueTitles.size}|${input.channelIds.size}"
                    if (key == lastEnrichedKey) return@collect
                    lastEnrichedKey = key
                    lastEnrichmentInput = input
                    launchEnrichment(input)
                }
            }
        }

        private fun launchEnrichment(input: ArtistEnrichmentInput) {
            enrichmentJob?.cancel()
            enrichmentJob =
                viewModelScope.launch {
                    val art =
                        if (input.catalogueTitles.isNotEmpty()) {
                            AppleArtistArtRepository.shared.artFor(
                                browseId = artistId,
                                artistName = input.artistName,
                                catalogueTitles = input.catalogueTitles,
                            )?.also { resolvedArt ->
                                secondaryCoalescer.commitBackground { it.copy(appleArt = resolvedArt) }
                                // Persist in global MetadataEnrichmentRegistry so Home/Search/Library/Stats update immediately.
                                enrichmentRegistry.recordAppleArtistArt(artistId, input.artistName, resolvedArt)
                            }
                        } else {
                            secondaryCoalescer.state.value.appleArt
                        }

                    // Fallback to Spotify via MetadataEnrichmentRegistry if Apple Music didn't match
                    if (art == null && secondaryCoalescer.state.value.appleArt == null) {
                        val enriched =
                            enrichmentRegistry.enrichArtist(
                                browseId = artistId,
                                artistName = input.artistName,
                                catalogueTitles = input.catalogueTitles,
                            )
                        val heroUrl = enriched?.imageUrl?.takeIf { it.isNotBlank() }
                        if (heroUrl != null) {
                            secondaryCoalescer.commitBackground {
                                it.copy(
                                    appleArt =
                                        AppleArtistArt(
                                            appleArtistId = enriched.externalId?.toLongOrNull() ?: 0L,
                                            heroUrl = heroUrl,
                                            logoUrl = enriched.logoUrl,
                                            logoAspect = enriched.logoAspect ?: 2.5f,
                                            videoUrl = enriched.animatedArtworkUrl,
                                            background = enriched.bgColor,
                                            accent = enriched.accentColor,
                                        ),
                                )
                            }
                        }
                    }

                    // Vibra: fetch upcoming release in parallel so it never delays logo reveal
                    launch {
                        val upcoming =
                            ArtistUpcomingReleaseRepository.shared.upcomingFor(
                                browseId = artistId,
                                artistName = input.artistName,
                                appleArtistId = art?.appleArtistId,
                            )
                        secondaryCoalescer.commitBackground { it.copy(upcomingRelease = upcoming) }
                    }

                    if (_customLogo.value == null) {
                        val logo =
                            ArtistLogoRepository.shared.logoFor(
                                browseId = artistId,
                                artistName = input.artistName,
                                appleLogoUrl = art?.logoUrl,
                                appleLogoAspect = art?.logoAspect ?: 2.5f,
                                youtubeChannelIds = input.channelIds,
                                appleArtistId = art?.appleArtistId,
                            )
                        if (logo != null) {
                            secondaryCoalescer.commitBackground { it.copy(artistLogo = logo) }
                        }
                    }
                }
        }

        private fun launchHybridDiscographyDiscovery(basePage: ArtistPage) {
            val artistName = basePage.artist.title
            if (artistName.isBlank()) return
            val existingAlbums =
                basePage.sections
                    .flatMap { it.items }
                    .filterIsInstance<AlbumItem>()
                    .filterNot { app.vibra.hybrid.HybridIds.isHybridAlbumId(it.browseId) }
            val key = "$artistId|$artistName|${existingAlbums.size}"
            if (key == lastHybridDiscoveryKey) return
            lastHybridDiscoveryKey = key

            val catalogueTitles =
                basePage.sections
                    .flatMap { it.items }
                    .mapNotNull { item ->
                        when (item) {
                            is SongItem -> item.title
                            is AlbumItem -> item.title
                            else -> null
                        }
                    }

            hybridDiscoveryJob?.cancel()
            hybridDiscoveryJob =
                viewModelScope.launch(Dispatchers.IO) {
                    val missingHybridAlbums =
                        runCatching {
                            hybridAlbumResolver.findMissingArtistReleases(
                                artistBrowseId = artistId,
                                artistName = artistName,
                                existingYtmAlbums = existingAlbums,
                                knownCatalogueTitles = catalogueTitles,
                            )
                        }.getOrDefault(emptyList())

                    if (missingHybridAlbums.isNotEmpty()) {
                        val currentPage = _artistPage.value ?: basePage
                        _artistPage.value = mergeHybridAlbumsIntoPage(currentPage, missingHybridAlbums)
                        detailPageCache.updateArtistIfPresent(artistId) { cached ->
                            cached.copy(hybridAlbums = missingHybridAlbums)
                        }
                    }
                }
        }

        fun refresh() {
            detailPageCache.invalidateArtist(artistId)
            lastHybridDiscoveryKey = null
            fetchArtistsFromYTM(userInitiated = true, silentSwr = false)
        }

        private fun enrichPopularTrackDurations(sections: List<ArtistSection>) {
            val topSongsSection =
                sections.firstOrNull { section ->
                    section.layout == ArtistSectionLayout.LIST && section.items.any { it is SongItem }
                } ?: return
            val topSongs =
                topSongsSection.items
                    .filterIsInstance<SongItem>()
                    .distinctBy { it.id }
                    .take(4)
            if (topSongs.none { (it.duration ?: 0) <= 0 }) return
            val endpoint = topSongsSection.moreEndpoint ?: return

            popularDurationsJob?.cancel()
            popularDurationsJob =
                viewModelScope.launch(Dispatchers.IO) {
                    val itemsPage = YouTube.artistItems(endpoint).getOrNull() ?: return@launch
                    val durations =
                        itemsPage.items
                            .filterIsInstance<SongItem>()
                            .mapNotNull { item ->
                                val secs = item.duration?.takeIf { it > 0 } ?: return@mapNotNull null
                                item.id to secs
                            }.toMap()
                    if (durations.isNotEmpty()) {
                        secondaryCoalescer.commitBackground { it.copy(popularTrackDurations = durations) }
                        detailPageCache.updateArtistIfPresent(artistId) { cached ->
                            cached.copy(popularTrackDurations = durations)
                        }
                    }
                }
        }

        fun fetchArtistsFromYTM(
            userInitiated: Boolean = false,
            silentSwr: Boolean = false,
        ) {
            fetchJob?.cancel()
            fetchJob =
                viewModelScope.launch(Dispatchers.IO) {
                    if (userInitiated) _isRefreshing.value = true
                    if (!silentSwr) _remoteFetchFailed.value = false
                    try {
                        val storedArtist = database.artist(artistId).firstOrNull()?.artist
                        if (storedArtist?.isLocal == true || storedArtist?.isYouTubeArtist == false) return@launch
                        val hideExplicit = context.dataStore.get(HideExplicitKey, false)
                        val hideVideo = context.dataStore.get(HideVideoKey, false)
                        val blockedArtistIds = database.getBlockedArtistIds().toSet()
                        val page = YouTube.artist(storedArtist?.id ?: artistId).getOrThrow()
                        val filteredSections =
                            page.sections.map { section ->
                                section.copy(
                                    items =
                                        section.items
                                            .filterExplicit(hideExplicit)
                                            .filterVideo(hideVideo)
                                            .filterBlockedArtists(blockedArtistIds),
                                )
                            }
                        currentCoroutineContext().ensureActive()
                        val filteredPage = page.copy(sections = filteredSections)
                        val existingHybrid = detailPageCache.peekArtist(artistId).valueOrNull()?.hybridAlbums.orEmpty()
                        _artistPage.value = mergeHybridAlbumsIntoPage(filteredPage, existingHybrid)
                        detailPageCache.putArtist(
                            app.vibra.cache.CachedArtistDetail(
                                artistId = artistId,
                                artistPage = filteredPage,
                                popularTrackDurations = secondaryCoalescer.state.value.popularTrackDurations,
                                hybridAlbums = existingHybrid,
                                hideExplicitSnapshot = hideExplicit,
                                hideVideoSnapshot = hideVideo,
                            ),
                        )
                        enrichPopularTrackDurations(filteredSections)
                        launchHybridDiscographyDiscovery(filteredPage)
                        database.artist(artistId).firstOrNull()?.artist?.let { artistEntity ->
                            database.update(artistEntity, page)
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (throwable: Throwable) {
                        reportException(throwable)
                        // SWR guarantee: never wipe cached artist page on background refresh error.
                        if (_artistPage.value == null) {
                            _remoteFetchFailed.value = true
                        }
                        if (!silentSwr) {
                            eventChannel.send(ArtistEvent.ShowMessage(R.string.error_unknown))
                        }
                    } finally {
                        if (userInitiated) _isRefreshing.value = false
                    }
                }
        }

        fun onAction(action: ArtistAction) {
            when (action) {
                ArtistAction.Share -> artistShareLink()?.let { eventChannel.trySend(ArtistEvent.Share(it)) }
                ArtistAction.CopyLink -> artistShareLink()?.let { eventChannel.trySend(ArtistEvent.CopyLink(it)) }
                ArtistAction.ToggleBlock -> toggleBlocked()
            }
        }

        // Vibra: import a device-local image as custom artist logo / signature
        fun importCustomLogo(uri: Uri) {
            customLogoJob?.cancel()
            customLogoJob =
                viewModelScope.launch {
                    val saved = customArtistLogoStore.saveFromUri(artistId, uri)
                    if (saved != null) {
                        _customLogo.value = saved
                        eventChannel.send(ArtistEvent.ShowMessage(R.string.vibra_artist_logo_saved))
                    } else {
                        eventChannel.send(ArtistEvent.ShowMessage(R.string.vibra_artist_logo_import_error))
                    }
                }
        }

        // Vibra: remove the device-local custom logo and fall back to default logo / text title
        fun removeCustomLogo() {
            customLogoJob?.cancel()
            customLogoJob =
                viewModelScope.launch {
                    customArtistLogoStore.remove(artistId)
                    _customLogo.value = null
                    eventChannel.send(ArtistEvent.ShowMessage(R.string.vibra_artist_logo_removed))
                    if (secondaryCoalescer.state.value.artistLogo == null) {
                        val input = lastEnrichmentInput ?: return@launch
                        val art = secondaryCoalescer.state.value.appleArt
                        val logo =
                            ArtistLogoRepository.shared.logoFor(
                                browseId = artistId,
                                artistName = input.artistName,
                                appleLogoUrl = art?.logoUrl,
                                appleLogoAspect = art?.logoAspect ?: 2.5f,
                                youtubeChannelIds = input.channelIds,
                                appleArtistId = art?.appleArtistId,
                            )
                        if (logo != null) {
                            secondaryCoalescer.commitBackground { it.copy(artistLogo = logo) }
                        }
                    }
                }
        }

        private fun toggleBlocked() {
            if (blockJob?.isActive == true) return

            val pageArtist = artistPage.value?.artist
            val localArtist = libraryArtist.value?.artist
            val artistName = pageArtist?.title ?: localArtist?.name ?: return
            val currentlyBlocked = (blockState.value as? ArtistBlockState.Success)?.isBlocked == true

            blockJob =
                viewModelScope.launch {
                    try {
                        setArtistBlocked(
                            ArtistBlockRequest(
                                id = localArtist?.id ?: artistId,
                                name = artistName,
                                channelId = pageArtist?.channelId ?: localArtist?.channelId,
                                thumbnailUrl = pageArtist?.thumbnail ?: localArtist?.thumbnailUrl,
                                blocked = !currentlyBlocked,
                            ),
                        )
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (throwable: Throwable) {
                        reportException(throwable)
                        eventChannel.send(ArtistEvent.ShowMessage(R.string.error_unknown))
                    }
                }
        }

        private fun artistShareLink(): String? {
            val artist = libraryArtist.value?.artist
            if (artist?.isLocal == true || artist?.isYouTubeArtist == false) return null
            return artistPage.value?.artist?.shareLink ?: "https://music.youtube.com/channel/${artist?.id ?: artistId}"
        }

        private fun mergeHybridAlbumsIntoPage(
            page: ArtistPage,
            hybridAlbums: List<AlbumItem>,
        ): ArtistPage {
            if (hybridAlbums.isEmpty()) return page
            val firstAlbumSectionIndex =
                page.sections.indexOfFirst { section ->
                    section.items.isNotEmpty() && section.items.all { it is AlbumItem }
                }
            if (firstAlbumSectionIndex < 0) {
                val syntheticSection =
                    moe.rukamori.archivetune.innertube.pages.ArtistSection(
                        title = "Albums",
                        items = hybridAlbums,
                        moreEndpoint = null,
                        layout = ArtistSectionLayout.GRID,
                    )
                return page.copy(sections = page.sections + syntheticSection)
            }
            val updatedSections =
                page.sections.mapIndexed { idx, section ->
                    if (idx != firstAlbumSectionIndex) {
                        section
                    } else {
                        val existingIds = section.items.mapTo(HashSet()) { it.id }
                        val toAdd = hybridAlbums.filter { it.id !in existingIds }
                        if (toAdd.isEmpty()) {
                            section
                        } else {
                            // Append hybrid albums cleanly without shifting existing top YTM albums,
                            // while still making them discoverable in the discography & Latest Release.
                            section.copy(items = section.items + toAdd)
                        }
                    }
                }
            return page.copy(sections = updatedSections)
        }

        private data class ArtistSecondaryUi(
            val appleArt: AppleArtistArt? = null,
            val artistLogo: TitleLogo? = null,
            val upcomingRelease: UpcomingRelease? = null,
            val popularTrackDurations: Map<String, Int> = emptyMap(),
        )

        private data class ArtistEnrichmentInput(
            val artistName: String,
            val channelIds: Set<String>,
            val catalogueTitles: List<String>,
        )
    }
