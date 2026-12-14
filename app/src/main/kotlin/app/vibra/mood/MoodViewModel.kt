/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.mood

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vibra.domain.playback.PlaybackFacade
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.network.NetworkMonitor
import moe.rukamori.archivetune.playback.queues.YouTubeAlbumRadio
import moe.rukamori.archivetune.playback.queues.YouTubeQueue
import moe.rukamori.archivetune.utils.reportException

@HiltViewModel
class MoodViewModel
    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        private val repository: MoodRepository,
        private val networkMonitor: NetworkMonitor,
    ) : ViewModel() {
        private val rawMoodId: String =
            Uri.decode(savedStateHandle.get<String>("moodId").orEmpty()).ifBlank { "energy" }

        /** Resolved synchronously at frame 0 so the Hero never jumps during entry flight. */
        val descriptor: MoodDescriptor = MoodDescriptor.resolve(rawMoodId)

        private val _uiState =
            MutableStateFlow<MoodUiState>(
                repository.peekCached(descriptor.id)?.let { MoodUiState.Ready(it) } ?: MoodUiState.Loading,
            )
        val uiState: StateFlow<MoodUiState> = _uiState.asStateFlow()

        private val _isRefreshing = MutableStateFlow(false)
        val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

        private val _isStartingPlayback = MutableStateFlow(false)
        val isStartingPlayback: StateFlow<Boolean> = _isStartingPlayback.asStateFlow()

        private var loadJob: Job? = null
        private var playJob: Job? = null
        private var pendingPlayPlayback: PlaybackFacade? = null
        private var pendingPlayUnavailable: (() -> Unit)? = null

        init {
            if (_uiState.value is MoodUiState.Loading) {
                load(forceRefresh = false)
            }
        }

        fun retry() {
            _uiState.value = MoodUiState.Loading
            load(forceRefresh = true)
        }

        fun refresh() {
            if (_isRefreshing.value) return
            load(forceRefresh = true, asRefresh = true)
        }

        private fun load(
            forceRefresh: Boolean,
            asRefresh: Boolean = false,
        ) {
            loadJob?.cancel()
            loadJob =
                viewModelScope.launch {
                    if (asRefresh) _isRefreshing.value = true
                    try {
                        val result = repository.loadMood(descriptor, forceRefresh = forceRefresh)
                        result
                            .onSuccess { content ->
                                _uiState.value = MoodUiState.Ready(content)
                                val queuedPlayback = pendingPlayPlayback
                                val queuedUnavailable = pendingPlayUnavailable
                                if (queuedPlayback != null) {
                                    pendingPlayPlayback = null
                                    pendingPlayUnavailable = null
                                    launchMoodQueue(content, queuedPlayback, queuedUnavailable ?: {})
                                }
                            }.onFailure { error ->
                                if (error is CancellationException) throw error
                                reportException(error)
                                pendingPlayPlayback = null
                                pendingPlayUnavailable = null
                                _isStartingPlayback.value = false
                                // Keep existing ready content intact on pull-to-refresh failure.
                                if (_uiState.value !is MoodUiState.Ready) {
                                    val offline = !networkMonitor.isCurrentlyOnline() || error.isNetworkFailure()
                                    _uiState.value =
                                        MoodUiState.Error(
                                            isOffline = offline,
                                            messageResId =
                                                if (offline) {
                                                    R.string.vibra_not_available_offline
                                                } else {
                                                    R.string.vibra_mood_error_body
                                                },
                                        )
                                }
                            }
                    } finally {
                        if (asRefresh) _isRefreshing.value = false
                    }
                }
        }

        /**
         * Primary Hero / TopBar Play action:
         * 1. If this mood's queue is already active -> toggle Play/Pause immediately.
         * 2. If still loading -> arm pending playback and show subtle loader so the button is never dead.
         * 3. If Ready -> start Quick Picks (+ radio continuation); if no Quick Picks exist, fall back
         *    automatically to the first Mood playlist (or first Album), always preserving [descriptor.title]
         *    as the queue title so the cookie morph stays 100% consistent.
         */
        fun onPlayMoodClick(
            playback: PlaybackFacade?,
            onUnavailable: () -> Unit,
        ) {
            if (playback == null) {
                onUnavailable()
                return
            }
            if (isMoodQueueActive(playback.queueTitle.value)) {
                playback.togglePlayPause()
                return
            }
            when (val current = _uiState.value) {
                is MoodUiState.Ready -> launchMoodQueue(current.content, playback, onUnavailable)
                MoodUiState.Loading -> {
                    _isStartingPlayback.value = true
                    pendingPlayPlayback = playback
                    pendingPlayUnavailable = onUnavailable
                }

                is MoodUiState.Error -> {
                    _isStartingPlayback.value = true
                    pendingPlayPlayback = playback
                    pendingPlayUnavailable = onUnavailable
                    retry()
                }
            }
        }

        /** Tap on a Quick Pick row: plays inside the Mood radio queue starting at [index]. */
        fun onQuickPickClick(
            index: Int,
            playback: PlaybackFacade?,
        ) {
            val player = playback ?: return
            val content = (_uiState.value as? MoodUiState.Ready)?.content ?: return
            val song = content.quickPicks.getOrNull(index) ?: return
            if (player.mediaMetadata.value?.id == song.id) {
                player.togglePlayPause()
                return
            }
            val queueSongs = (content.quickPicks + content.radioSeedSongs).distinctBy { it.id }
            player.playQueue(
                MoodRadioQueue(
                    moodTitle = descriptor.title,
                    songs = queueSongs,
                    startIndex = index.coerceIn(queueSongs.indices),
                ),
            )
        }

        fun isMoodQueueActive(activeQueueTitle: String?): Boolean =
            activeQueueTitle != null && activeQueueTitle.equals(descriptor.title, ignoreCase = true)

        private fun launchMoodQueue(
            content: MoodContent,
            playback: PlaybackFacade,
            onUnavailable: () -> Unit,
        ) {
            val directSongs = (content.quickPicks + content.radioSeedSongs).distinctBy { it.id }
            if (directSongs.isNotEmpty()) {
                _isStartingPlayback.value = false
                playback.playQueue(
                    MoodRadioQueue(
                        moodTitle = descriptor.title,
                        songs = directSongs,
                        startIndex = 0,
                    ),
                )
                return
            }

            playJob?.cancel()
            playJob =
                viewModelScope.launch {
                    _isStartingPlayback.value = true
                    try {
                        val firstPlaylist = content.playablePlaylists.firstOrNull()
                        if (firstPlaylist != null) {
                            val endpoint = firstPlaylist.playEndpoint ?: firstPlaylist.radioEndpoint
                            if (endpoint != null) {
                                playback.playQueue(
                                    MoodTitleOverrideQueue(
                                        delegate = YouTubeQueue.playlist(endpoint),
                                        overrideTitle = descriptor.title,
                                    ),
                                )
                                return@launch
                            }
                            val fetchedSongs =
                                withContext(Dispatchers.IO) {
                                    YouTube.playlist(firstPlaylist.id).getOrNull()?.songs.orEmpty()
                                }.filter(MoodContentParser::isCleanAudioSong)
                            if (fetchedSongs.isNotEmpty()) {
                                playback.playQueue(
                                    MoodRadioQueue(
                                        moodTitle = descriptor.title,
                                        songs = fetchedSongs,
                                        startIndex = 0,
                                    ),
                                )
                                return@launch
                            }
                        }

                        val firstAlbum = content.playableAlbums.firstOrNull()
                        if (firstAlbum != null) {
                            playback.playQueue(
                                MoodTitleOverrideQueue(
                                    delegate = YouTubeAlbumRadio(firstAlbum.playlistId),
                                    overrideTitle = descriptor.title,
                                ),
                            )
                            return@launch
                        }

                        onUnavailable()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        reportException(e)
                        onUnavailable()
                    } finally {
                        _isStartingPlayback.value = false
                    }
                }
        }

        private fun Throwable.isNetworkFailure(): Boolean {
            var cursor: Throwable? = this
            while (cursor != null) {
                if (cursor is IOException) return true
                val name = cursor::class.java.simpleName
                if (name.contains("UnresolvedAddress", ignoreCase = true) ||
                    name.contains("Connect", ignoreCase = true) ||
                    name.contains("Timeout", ignoreCase = true)
                ) {
                    return true
                }
                cursor = cursor.cause
            }
            return false
        }
    }
