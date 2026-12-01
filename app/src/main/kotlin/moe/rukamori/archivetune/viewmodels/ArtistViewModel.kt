/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.viewmodels

import android.content.Context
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
        savedStateHandle: SavedStateHandle,
    ) : ViewModel() {
        val artistId = savedStateHandle.get<String>("artistId")!!
        private val _artistPage = MutableStateFlow<ArtistPage?>(null)
        val artistPage = _artistPage.asStateFlow()

        private val _isRefreshing = MutableStateFlow(false)
        val isRefreshing = _isRefreshing.asStateFlow()

        private val _appleArt = MutableStateFlow(AppleArtistArtRepository.shared.cached(artistId))
        val appleArt: StateFlow<AppleArtistArt?> = _appleArt.asStateFlow()

        private val _artistLogo = MutableStateFlow<TitleLogo?>(null)
        val artistLogo: StateFlow<TitleLogo?> = _artistLogo.asStateFlow()

        // Vibra: upcoming announced release (iTunes pre-order + MusicBrainz fallback)
        private val _upcomingRelease = MutableStateFlow(ArtistUpcomingReleaseRepository.shared.cached(artistId))
        val upcomingRelease: StateFlow<UpcomingRelease?> = _upcomingRelease.asStateFlow()

        private var fetchJob: Job? = null
        private var enrichmentJob: Job? = null
        private var lastEnrichedKey: String? = null
        private val eventChannel = Channel<ArtistEvent>(capacity = Channel.BUFFERED)
        val events = eventChannel.receiveAsFlow()
        private var blockJob: Job? = null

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
                }.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
        val libraryAlbums =
            context.dataStore.data
                .map { it[HideExplicitKey] ?: false }
                .distinctUntilChanged()
                .flatMapLatest { hideExplicit ->
                    database.artistAlbumsPreview(artistId).map { it.filterExplicitAlbums(hideExplicit) }
                }.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

        val showLocal: StateFlow<Boolean> =
            combine(libraryArtist, librarySongs, artistPage) { artist, songs, page ->
                artist?.artist?.isLocal == true || (page == null && songs.isNotEmpty())
            }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

        init {
            viewModelScope.launch {
                context.dataStore.data
                    .map { preferences ->
                        (preferences[HideExplicitKey] ?: false) to (preferences[HideVideoKey] ?: false)
                    }
                    .distinctUntilChanged()
                    .collect {
                        fetchArtistsFromYTM()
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
                    ArtistLogoRepository.shared.cached(artistId, input.artistName)?.let {
                        _artistLogo.value = it
                    }
                    AppleArtistArtRepository.shared.cached(artistId)?.let {
                        _appleArt.value = it
                    }
                    ArtistUpcomingReleaseRepository.shared.cached(artistId)?.let {
                        _upcomingRelease.value = it
                    }
                    val key = "${input.artistName}|${input.catalogueTitles.size}|${input.channelIds.size}"
                    if (key == lastEnrichedKey) return@collect
                    lastEnrichedKey = key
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
                            )?.also { _appleArt.value = it }
                        } else {
                            _appleArt.value
                        }

                    // Vibra: fetch upcoming release in parallel so it never delays logo reveal
                    launch {
                        val upcoming =
                            ArtistUpcomingReleaseRepository.shared.upcomingFor(
                                browseId = artistId,
                                artistName = input.artistName,
                                appleArtistId = art?.appleArtistId,
                            )
                        _upcomingRelease.value = upcoming
                    }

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
                        _artistLogo.value = logo
                    }
                }
        }

        fun refresh() {
            fetchArtistsFromYTM(userInitiated = true)
        }

        fun fetchArtistsFromYTM(userInitiated: Boolean = false) {
            fetchJob?.cancel()
            fetchJob =
                viewModelScope.launch(Dispatchers.IO) {
                    if (userInitiated) _isRefreshing.value = true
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
                        _artistPage.value = page.copy(sections = filteredSections)
                        database.artist(artistId).firstOrNull()?.artist?.let { artistEntity ->
                            database.update(artistEntity, page)
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (throwable: Throwable) {
                        reportException(throwable)
                        eventChannel.send(ArtistEvent.ShowMessage(R.string.error_unknown))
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

        private data class ArtistEnrichmentInput(
            val artistName: String,
            val channelIds: Set<String>,
            val catalogueTitles: List<String>,
        )
    }
