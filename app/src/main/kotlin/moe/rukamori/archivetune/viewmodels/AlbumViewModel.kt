/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.viewmodels

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vibra.cache.CacheLookup
import app.vibra.cache.CachedAlbumDetail
import app.vibra.cache.DetailPageCache
import app.vibra.canvas.AlbumLogoRepository
import app.vibra.canvas.AlbumMotionArtwork
import app.vibra.canvas.AlbumMotionEnabledKey
import app.vibra.canvas.AlbumMotionRepository
import app.vibra.canvas.TitleLogo
import app.vibra.hybrid.HybridAlbumResolver
import app.vibra.hybrid.isHybridAlbumId
import app.vibra.metadata.MetadataEnrichmentRegistry
import app.vibra.metadata.MetadataNormalization
import app.vibra.ui.state.UiUpdateCoalescer
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.constants.HideVideoKey
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.AlbumWithSongs
import moe.rukamori.archivetune.extensions.filterBlockedArtists
import moe.rukamori.archivetune.extensions.filterVideo
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.utils.dataStore
import moe.rukamori.archivetune.utils.get
import moe.rukamori.archivetune.utils.isLocalMediaId
import moe.rukamori.archivetune.utils.reportException
import javax.inject.Inject

sealed interface AlbumUiState {
    data object Loading : AlbumUiState

    data object Success : AlbumUiState

    data object Empty : AlbumUiState

    data class Error(
        val isNotFound: Boolean = false,
    ) : AlbumUiState
}

private sealed interface FetchState {
    data object Pending : FetchState

    data object Success : FetchState

    data class Failed(
        val isNotFound: Boolean = false,
    ) : FetchState
}

@Immutable
data class AlbumSecondaryUi(
    val otherVersions: List<AlbumItem> = emptyList(),
    val albumLogo: TitleLogo? = null,
    val albumMotion: AlbumMotionArtwork? = null,
    val enrichedCoverUrl: String? = null,
)

@HiltViewModel
class AlbumViewModel
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val database: MusicDatabase,
        private val detailPageCache: DetailPageCache,
        private val enrichmentRegistry: MetadataEnrichmentRegistry,
        private val hybridAlbumResolver: HybridAlbumResolver,
        savedStateHandle: SavedStateHandle,
    ) : ViewModel() {
        val albumId = savedStateHandle.get<String>("albumId")!!
        val isHybridAlbum: Boolean = albumId.isHybridAlbumId()

        // Synchronous frame-0 cache peek (0ms reopen, zero skeleton flash)
        private val initialCacheLookup: CacheLookup<CachedAlbumDetail> = detailPageCache.peekAlbum(albumId)
        private val initialCachedDetail: CachedAlbumDetail? = initialCacheLookup.valueOrNull()
        private val initialAlbumWithSongs: AlbumWithSongs? = initialCachedDetail?.albumWithSongs
        private val initialEnrichedCover: String? =
            enrichmentRegistry.peekImageUrl(
                entityKey = MetadataNormalization.albumEntityKey(albumId),
                lookupAlias =
                    initialAlbumWithSongs?.let {
                        MetadataNormalization.albumLookupAlias(
                            it.artists.firstOrNull()?.name.orEmpty(),
                            it.album.title,
                        )
                    },
            )
        private val initialCachedLogo: TitleLogo? =
            initialAlbumWithSongs?.album?.title?.takeIf { it.isNotBlank() }?.let { title ->
                AlbumLogoRepository.shared.cached(albumId, title)
            }

        val playlistId = MutableStateFlow(initialCachedDetail?.playlistId.orEmpty())

        private val _hybridAlbumWithSongs = MutableStateFlow(if (isHybridAlbum) initialAlbumWithSongs else null)

        val albumWithSongs: StateFlow<AlbumWithSongs?> =
            if (isHybridAlbum) {
                _hybridAlbumWithSongs.asStateFlow()
            } else {
                combine(
                    database.albumWithSongs(albumId),
                    context.dataStore.data
                        .map { preferences -> preferences[HideVideoKey] ?: false }
                        .distinctUntilChanged(),
                ) { album, hideVideo ->
                    album?.copy(
                        songs =
                            if (album.artists.any { it.blockedAt != null }) {
                                emptyList()
                            } else {
                                album.songs
                                    .filterBlockedArtists()
                                    .filterVideo(hideVideo)
                            },
                    )
                }.flowOn(Dispatchers.Default)
                    .distinctUntilChanged()
                    .stateIn(viewModelScope, SharingStarted.Eagerly, initialAlbumWithSongs)
            }

        private val secondaryCoalescer =
            UiUpdateCoalescer(
                initialValue =
                    AlbumSecondaryUi(
                        otherVersions = initialCachedDetail?.otherVersions.orEmpty(),
                        albumLogo = initialCachedLogo,
                        albumMotion = AlbumMotionRepository.shared.cached(albumId),
                        enrichedCoverUrl = initialEnrichedCover,
                    ),
                scope = viewModelScope,
            )

        val otherVersions: StateFlow<List<AlbumItem>> =
            secondaryCoalescer.state
                .map { it.otherVersions }
                .distinctUntilChanged()
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), secondaryCoalescer.state.value.otherVersions)

        val albumLogo: StateFlow<TitleLogo?> =
            secondaryCoalescer.state
                .map { it.albumLogo }
                .distinctUntilChanged()
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), secondaryCoalescer.state.value.albumLogo)

        val albumMotion: StateFlow<AlbumMotionArtwork?> =
            secondaryCoalescer.state
                .map { it.albumMotion }
                .distinctUntilChanged()
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), secondaryCoalescer.state.value.albumMotion)

        val enrichedCoverUrl: StateFlow<String?> =
            secondaryCoalescer.state
                .map { it.enrichedCoverUrl }
                .distinctUntilChanged()
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), secondaryCoalescer.state.value.enrichedCoverUrl)

        private var fetchJob: Job? = null
        private var logoJob: Job? = null
        private var motionJob: Job? = null
        private var coverEnrichJob: Job? = null
        private var lastLogoKey: String? = null
        private var lastMotionKey: String? = null
        private var lastCoverEnrichKey: String? = null

        private val _fetchState =
            MutableStateFlow<FetchState>(
                when (initialCacheLookup) {
                    is CacheLookup.HitFresh -> FetchState.Success
                    is CacheLookup.HitStale -> FetchState.Pending
                    CacheLookup.Miss -> FetchState.Pending
                },
            )

        private val initialUiState: AlbumUiState =
            if (initialAlbumWithSongs != null && initialAlbumWithSongs.songs.isNotEmpty()) {
                AlbumUiState.Success
            } else {
                AlbumUiState.Loading
            }

        val uiState: StateFlow<AlbumUiState> =
            combine(albumWithSongs, _fetchState) { data, fetch ->
                when {
                    data != null && data.songs.isNotEmpty() -> AlbumUiState.Success
                    fetch is FetchState.Pending -> AlbumUiState.Loading
                    fetch is FetchState.Failed && data == null -> AlbumUiState.Error(fetch.isNotFound)
                    fetch is FetchState.Success -> AlbumUiState.Empty
                    fetch is FetchState.Failed && data != null -> AlbumUiState.Empty
                    else -> AlbumUiState.Loading
                }
            }.flowOn(Dispatchers.Default)
                .distinctUntilChanged()
                .stateIn(viewModelScope, SharingStarted.Eagerly, initialUiState)

        init {
            // Cache-first policy:
            // - HitFresh: 0 network calls, instant frame-0 render.
            // - HitStale: instant frame-0 render + silent SWR refresh in background.
            // - Miss: load from network / hybrid resolver and persist into DetailPageCache.
            when (initialCacheLookup) {
                is CacheLookup.HitFresh -> Unit
                is CacheLookup.HitStale -> loadAlbum(forceNetwork = true, silentSwr = true)
                CacheLookup.Miss -> loadAlbum(forceNetwork = true, silentSwr = false)
            }

            // Keep DetailPageCache synchronized when Room emits updated local album data (non-hybrid).
            if (!isHybridAlbum) {
                viewModelScope.launch {
                    albumWithSongs.collect { data ->
                        if (data != null && data.songs.isNotEmpty()) {
                            detailPageCache.putAlbum(
                                CachedAlbumDetail(
                                    albumId = albumId,
                                    albumWithSongs = data,
                                    playlistId = playlistId.value,
                                    otherVersions = otherVersions.value,
                                    isHybrid = false,
                                    hideVideoSnapshot = context.dataStore.get(HideVideoKey, false),
                                ),
                            )
                        }
                    }
                }
            }

            // Secondary background enrichment: album logo + HD cover in MetadataEnrichmentRegistry (coalesced)
            viewModelScope.launch {
                albumWithSongs
                    .map { data ->
                        val title = data?.album?.title.orEmpty()
                        val artist = data?.artists?.firstOrNull()?.name.orEmpty()
                        val isLocal = data?.album?.isLocal == true || albumId.isLocalMediaId()
                        Triple(title, artist, isLocal)
                    }.distinctUntilChanged()
                    .collect { (title, artist, isLocal) ->
                        if (title.isBlank() || artist.isBlank()) return@collect
                        AlbumLogoRepository.shared.cached(albumId, title)?.let { cached ->
                            secondaryCoalescer.commitBackground { it.copy(albumLogo = cached) }
                        }
                        val key = "$title|$artist"
                        if (key != lastLogoKey) {
                            lastLogoKey = key
                            logoJob?.cancel()
                            logoJob =
                                viewModelScope.launch {
                                    val logo =
                                        AlbumLogoRepository.shared.logoFor(
                                            albumId = albumId,
                                            albumTitle = title,
                                            artistName = artist,
                                        )
                                    if (logo != null) {
                                        secondaryCoalescer.commitBackground { it.copy(albumLogo = logo) }
                                    }
                                }
                        }
                        if (!isLocal && key != lastCoverEnrichKey) {
                            lastCoverEnrichKey = key
                            coverEnrichJob?.cancel()
                            coverEnrichJob =
                                viewModelScope.launch(Dispatchers.IO) {
                                    val enriched =
                                        enrichmentRegistry.enrichAlbum(
                                            albumId = albumId,
                                            albumTitle = title,
                                            artistName = artist,
                                            includeMotion = false,
                                        )
                                    val url = enriched?.imageUrl?.takeIf { it.isNotBlank() }
                                    if (url != null) {
                                        secondaryCoalescer.commitBackground { it.copy(enrichedCoverUrl = url) }
                                    }
                                }
                        }
                    }
            }

            // Secondary background motion artwork (Detail & Player ONLY)
            viewModelScope.launch {
                combine(
                    albumWithSongs.map { data ->
                        val isLocal = data?.album?.isLocal == true || albumId.isLocalMediaId()
                        val title = data?.album?.title.orEmpty()
                        val artists = data?.artists?.mapNotNull { it.name.takeIf(String::isNotBlank) }.orEmpty()
                        Triple(isLocal, title, artists)
                    }.distinctUntilChanged(),
                    context.dataStore.data
                        .map { preferences -> preferences[AlbumMotionEnabledKey] ?: true }
                        .distinctUntilChanged(),
                ) { metadata, albumMotionEnabled ->
                    metadata to albumMotionEnabled
                }.collect { (metadata, albumMotionEnabled) ->
                    val (isLocal, title, artists) = metadata
                    if (!albumMotionEnabled) {
                        motionJob?.cancel()
                        lastMotionKey = null
                        secondaryCoalescer.commitImmediate { it.copy(albumMotion = null) }
                        return@collect
                    }
                    if (isLocal || title.isBlank() || artists.isEmpty()) return@collect
                    AlbumMotionRepository.ensureDiskCache(context.cacheDir)
                    AlbumMotionRepository.shared.cached(albumId)?.let { cached ->
                        secondaryCoalescer.commitBackground { it.copy(albumMotion = cached) }
                    }
                    val key = "$title|${artists.joinToString(",")}"
                    if (key == lastMotionKey) return@collect
                    lastMotionKey = key
                    motionJob?.cancel()
                    motionJob =
                        viewModelScope.launch {
                            val motion =
                                AlbumMotionRepository.shared.motionFor(
                                    albumId = albumId,
                                    albumTitle = title,
                                    artists = artists,
                                )
                            if (motion != null) {
                                secondaryCoalescer.commitBackground { it.copy(albumMotion = motion) }
                            }
                        }
                }
            }
        }

        /** Direct user action (Retry / Pull-to-refresh): 0 ms immediate execution, invalidates cache. */
        fun retry() {
            detailPageCache.invalidateAlbum(albumId)
            loadAlbum(forceNetwork = true, silentSwr = false)
        }

        private fun loadAlbum(
            forceNetwork: Boolean,
            silentSwr: Boolean,
        ) {
            if (!forceNetwork) return
            if (fetchJob?.isActive == true) return
            fetchJob =
                viewModelScope.launch(Dispatchers.IO) {
                    if (!silentSwr) {
                        _fetchState.value = FetchState.Pending
                    }
                    try {
                        if (isHybridAlbum) {
                            val hybrid = hybridAlbumResolver.loadHybridAlbumDetail(albumId)
                            if (hybrid != null && hybrid.songs.isNotEmpty()) {
                                _hybridAlbumWithSongs.value = hybrid
                                _fetchState.value = FetchState.Success
                            } else if (!silentSwr) {
                                _fetchState.value = FetchState.Failed(isNotFound = true)
                            }
                            return@launch
                        }

                        val album = database.album(albumId).first()
                        if (album?.album?.isLocal == true) {
                            _fetchState.value = FetchState.Success
                            return@launch
                        }
                        val page = YouTube.album(album?.album?.id ?: albumId).getOrThrow()
                        playlistId.value = page.album.playlistId
                        val blockedArtistIds = database.getBlockedArtistIds().toSet()
                        val versions =
                            page.otherVersions.filter { version ->
                                version.artists.orEmpty().none { artist -> artist.id in blockedArtistIds }
                            }
                        secondaryCoalescer.commitBackground { it.copy(otherVersions = versions) }

                        // Avoid destructive Room rewrite + duplicate UI emission if track IDs and title are identical
                        val existing = database.albumWithSongs(albumId).first()
                        val existingIds = existing?.songs?.map { it.id }
                        val remoteIds = page.songs.map { it.id }
                        val unchanged =
                            existing != null &&
                                existingIds == remoteIds &&
                                existing.album.title == page.album.title &&
                                existing.album.thumbnailUrl == page.album.thumbnail &&
                                existing.album.playlistId == page.album.playlistId

                        if (!unchanged) {
                            database.withTransaction {
                                val current = libraryAlbumEntity(albumId)
                                if (current == null) {
                                    insert(page)
                                } else {
                                    update(current, page, album?.artists)
                                }
                            }
                        }

                        val latest = database.albumWithSongs(albumId).first()
                        if (latest != null && latest.songs.isNotEmpty()) {
                            detailPageCache.putAlbum(
                                CachedAlbumDetail(
                                    albumId = albumId,
                                    albumWithSongs = latest,
                                    playlistId = page.album.playlistId,
                                    otherVersions = versions,
                                    isHybrid = false,
                                    hideVideoSnapshot = context.dataStore.get(HideVideoKey, false),
                                ),
                            )
                        }
                        _fetchState.value = FetchState.Success
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (throwable: Throwable) {
                        reportException(throwable)
                        // SWR guarantee: never wipe cached data on background refresh failure.
                        if (!silentSwr) {
                            _fetchState.value =
                                FetchState.Failed(
                                    isNotFound = throwable.message?.contains("NOT_FOUND") == true,
                                )
                        }
                    }
                }
        }
    }
