/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.viewmodels

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vibra.canvas.AlbumLogoRepository
import app.vibra.canvas.AlbumMotionArtwork
import app.vibra.canvas.AlbumMotionRepository
import app.vibra.canvas.CanvasEnabledKey
import app.vibra.canvas.TitleLogo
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.constants.HideVideoKey
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.extensions.filterBlockedArtists
import moe.rukamori.archivetune.extensions.filterVideo
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.utils.dataStore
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

@HiltViewModel
class AlbumViewModel
    @Inject
    constructor(
        @ApplicationContext context: Context,
        private val database: MusicDatabase,
        savedStateHandle: SavedStateHandle,
    ) : ViewModel() {
        val albumId = savedStateHandle.get<String>("albumId")!!
        val playlistId = MutableStateFlow("")
        val albumWithSongs =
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
            }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
        var otherVersions = MutableStateFlow<List<AlbumItem>>(emptyList())

        private val _albumLogo = MutableStateFlow<TitleLogo?>(null)
        val albumLogo: StateFlow<TitleLogo?> = _albumLogo.asStateFlow()

        private val _albumMotion = MutableStateFlow(AlbumMotionRepository.shared.cached(albumId))
        val albumMotion: StateFlow<AlbumMotionArtwork?> = _albumMotion.asStateFlow()

        private var fetchJob: Job? = null
        private var logoJob: Job? = null
        private var motionJob: Job? = null
        private var lastLogoKey: String? = null
        private var lastMotionKey: String? = null

        private val _fetchState = MutableStateFlow<FetchState>(FetchState.Pending)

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
            }.stateIn(viewModelScope, SharingStarted.Eagerly, AlbumUiState.Loading)

        init {
            retry()
            viewModelScope.launch {
                albumWithSongs
                    .map { data ->
                        val title = data?.album?.title.orEmpty()
                        val artist = data?.artists?.firstOrNull()?.name.orEmpty()
                        title to artist
                    }.distinctUntilChanged()
                    .collect { (title, artist) ->
                        if (title.isBlank() || artist.isBlank()) return@collect
                        AlbumLogoRepository.shared.cached(albumId, title)?.let {
                            _albumLogo.value = it
                        }
                        val key = "$title|$artist"
                        if (key == lastLogoKey) return@collect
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
                                    _albumLogo.value = logo
                                }
                            }
                    }
            }
            viewModelScope.launch {
                combine(
                    albumWithSongs.map { data ->
                        val isLocal = data?.album?.isLocal == true || albumId.isLocalMediaId()
                        val title = data?.album?.title.orEmpty()
                        val artists = data?.artists?.mapNotNull { it.name.takeIf(String::isNotBlank) }.orEmpty()
                        Triple(isLocal, title, artists)
                    }.distinctUntilChanged(),
                    context.dataStore.data
                        .map { preferences -> preferences[CanvasEnabledKey] ?: true }
                        .distinctUntilChanged(),
                ) { metadata, canvasEnabled ->
                    metadata to canvasEnabled
                }.collect { (metadata, canvasEnabled) ->
                    val (isLocal, title, artists) = metadata
                    if (!canvasEnabled) {
                        motionJob?.cancel()
                        lastMotionKey = null
                        _albumMotion.value = null
                        return@collect
                    }
                    if (isLocal || title.isBlank() || artists.isEmpty()) return@collect
                    AlbumMotionRepository.shared.cached(albumId)?.let {
                        _albumMotion.value = it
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
                                _albumMotion.value = motion
                            }
                        }
                }
            }
        }

        fun retry() {
            if (fetchJob?.isActive == true) return
            fetchJob = viewModelScope.launch(Dispatchers.IO) {
                _fetchState.value = FetchState.Pending
                try {
                    val album = database.album(albumId).first()
                    if (album?.album?.isLocal == true) {
                        _fetchState.value = FetchState.Success
                        return@launch
                    }
                    val page = YouTube.album(album?.album?.id ?: albumId).getOrThrow()
                    playlistId.value = page.album.playlistId
                    val blockedArtistIds = database.getBlockedArtistIds().toSet()
                    otherVersions.value = page.otherVersions.filter { version ->
                        version.artists.orEmpty().none { artist -> artist.id in blockedArtistIds }
                    }
                    database.withTransaction {
                        val current = libraryAlbumEntity(albumId)
                        if (current == null) {
                            insert(page)
                        } else {
                            update(current, page, album?.artists)
                        }
                    }
                    _fetchState.value = FetchState.Success
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (throwable: Throwable) {
                    reportException(throwable)
                    _fetchState.value = FetchState.Failed(
                        isNotFound = throwable.message?.contains("NOT_FOUND") == true,
                    )
                }
            }
        }
    }
