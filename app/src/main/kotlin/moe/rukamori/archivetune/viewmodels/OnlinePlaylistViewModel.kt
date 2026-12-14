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
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import moe.rukamori.archivetune.constants.HideVideoKey
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.extensions.filterBlockedArtists
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.distinctByPlaylistEntry
import moe.rukamori.archivetune.innertube.models.filterVideo
import moe.rukamori.archivetune.utils.dataStore
import moe.rukamori.archivetune.utils.get
import moe.rukamori.archivetune.utils.reportException
import javax.inject.Inject

@HiltViewModel
class OnlinePlaylistViewModel
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        savedStateHandle: SavedStateHandle,
        private val database: MusicDatabase,
        private val detailPageCache: app.vibra.cache.DetailPageCache,
    ) : ViewModel() {
        private val playlistId = savedStateHandle.get<String>("playlistId")!!

        // Synchronous frame-0 cache peek (0ms reopen, zero skeleton flash)
        private val initialCacheLookup = detailPageCache.peekOnlinePlaylist(playlistId)
        private val initialCached = initialCacheLookup.valueOrNull()

        private val _playlist = MutableStateFlow<PlaylistItem?>(initialCached?.playlist)
        val playlist = _playlist.asStateFlow()

        private val _playlistSongs = MutableStateFlow<List<SongItem>>(initialCached?.songs.orEmpty())
        val playlistSongs = _playlistSongs.asStateFlow()

        private val _isLoading = MutableStateFlow(initialCached == null)
        val isLoading = _isLoading.asStateFlow()

        private val _isRefreshing = MutableStateFlow(false)
        val isRefreshing = _isRefreshing.asStateFlow()

        private val _error = MutableStateFlow<String?>(null)
        val error = _error.asStateFlow()

        private val _isLoadingMore = MutableStateFlow(false)
        val isLoadingMore = _isLoadingMore.asStateFlow()

        val dbPlaylist =
            database
                .playlistByBrowseId(playlistId)
                .stateIn(viewModelScope, SharingStarted.Lazily, null)

        private val _viewCounts = MutableStateFlow<Map<String, Int>>(initialCached?.viewCounts.orEmpty())
        val viewCounts = _viewCounts.asStateFlow()

        private val viewCountsMutex = Mutex()
        private val viewCountsInFlight = mutableSetOf<String>()
        private val viewCountsSemaphore = Semaphore(permits = 4)

        var continuation: String? = initialCached?.continuation
            private set

        init {
            when (initialCacheLookup) {
                is app.vibra.cache.CacheLookup.HitFresh -> {
                    // Instant frame-0 render, 0 network calls within TTL.
                }
                is app.vibra.cache.CacheLookup.HitStale -> {
                    // Instant frame-0 render + silent SWR refresh in background.
                    load(initial = false, silentSwr = true)
                }
                app.vibra.cache.CacheLookup.Miss -> {
                    load(initial = true, silentSwr = false)
                }
            }
        }

        fun refresh() {
            detailPageCache.invalidateOnlinePlaylist(playlistId)
            load(initial = false, silentSwr = false)
        }

        fun loadMoreSongs() {
            val nextContinuation = continuation ?: return
            if (!_isLoadingMore.compareAndSet(expect = false, update = true)) return

            viewModelScope.launch(Dispatchers.IO) {
                try {
                    YouTube
                        .playlistContinuation(nextContinuation, playlistId)
                        .onSuccess { playlistContinuationPage ->
                            val visibleSongs =
                                playlistContinuationPage.songs
                                    .filterVideo(context.dataStore.get(HideVideoKey, false))
                                    .filterBlockedArtists(database.getBlockedArtistIds().toSet())
                            _playlistSongs.update { currentSongs ->
                                (currentSongs + visibleSongs).distinctByPlaylistEntry()
                            }
                            continuation = playlistContinuationPage.continuation
                            detailPageCache.updateOnlinePlaylistIfPresent(playlistId) { cached ->
                                cached.copy(
                                    songs = _playlistSongs.value,
                                    continuation = continuation,
                                )
                            }
                            prefetchViewCounts(visibleSongs.map { song -> song.id })
                        }.onFailure { throwable ->
                            reportException(throwable)
                        }
                } finally {
                    _isLoadingMore.value = false
                }
            }
        }

        fun retry() {
            detailPageCache.invalidateOnlinePlaylist(playlistId)
            load(initial = true, silentSwr = false)
        }

        private fun load(
            initial: Boolean,
            silentSwr: Boolean = false,
        ) {
            if (initial) {
                if (_isLoading.value && _playlist.value != null) return
                _isLoading.value = true
            } else if (!silentSwr) {
                if (_isRefreshing.value || _isLoading.value || _isLoadingMore.value) return
                _isRefreshing.value = true
            }

            viewModelScope.launch(Dispatchers.IO) {
                if (!silentSwr) _error.value = null

                YouTube
                    .playlist(playlistId)
                    .onSuccess { playlistPage ->
                        val hideVideo = context.dataStore.get(HideVideoKey, false)
                        val visibleSongs =
                            playlistPage.songs
                                .filterVideo(hideVideo)
                                .filterBlockedArtists(database.getBlockedArtistIds().toSet())
                                .distinctByPlaylistEntry()
                        val nextCont = playlistPage.songsContinuation ?: playlistPage.continuation
                        _playlist.value = playlistPage.playlist
                        _playlistSongs.value = visibleSongs
                        continuation = nextCont
                        detailPageCache.putOnlinePlaylist(
                            app.vibra.cache.CachedOnlinePlaylistDetail(
                                playlistId = playlistId,
                                playlist = playlistPage.playlist,
                                songs = visibleSongs,
                                continuation = nextCont,
                                viewCounts = _viewCounts.value,
                                hideVideoSnapshot = hideVideo,
                            ),
                        )
                        prefetchViewCounts(visibleSongs.map { song -> song.id })
                    }.onFailure { throwable ->
                        // SWR guarantee: never wipe cached playlist data when silent refresh fails.
                        if (!silentSwr && _playlist.value == null) {
                            _error.value = throwable.message ?: "Failed to load playlist"
                        }
                        reportException(throwable)
                    }

                if (initial) {
                    _isLoading.value = false
                } else if (!silentSwr) {
                    _isRefreshing.value = false
                }
            }
        }

        private fun prefetchViewCounts(videoIds: List<String>) {
            val uniqueIds = videoIds.distinct().filter { it.isNotBlank() }
            if (uniqueIds.isEmpty()) return

            viewModelScope.launch(Dispatchers.IO) {
                coroutineScope {
                    uniqueIds
                        .map { videoId ->
                            async {
                                val shouldFetch =
                                    viewCountsMutex.withLock {
                                        if (_viewCounts.value.containsKey(videoId) || viewCountsInFlight.contains(videoId)) {
                                            false
                                        } else {
                                            viewCountsInFlight.add(videoId)
                                            true
                                        }
                                    }

                                if (!shouldFetch) return@async

                                try {
                                    viewCountsSemaphore.withPermit {
                                        val count = YouTube.getMediaInfo(videoId).getOrNull()?.viewCount
                                        if (count != null && count >= 0) {
                                            _viewCounts.update { current -> current + (videoId to count) }
                                        }
                                    }
                                } finally {
                                    viewCountsMutex.withLock { viewCountsInFlight.remove(videoId) }
                                }
                            }
                        }.awaitAll()
                }
            }
        }
    }
