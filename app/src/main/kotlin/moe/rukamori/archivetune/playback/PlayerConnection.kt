/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.playback

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableStateOf
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM
import androidx.media3.common.Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM
import androidx.media3.common.Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM
import androidx.media3.common.Player.REPEAT_MODE_OFF
import androidx.media3.common.Timeline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.extensions.currentMetadata
import moe.rukamori.archivetune.extensions.getCurrentQueueIndex
import moe.rukamori.archivetune.extensions.getQueueWindows
import moe.rukamori.archivetune.extensions.metadata
import moe.rukamori.archivetune.extensions.togglePlayPause
import moe.rukamori.archivetune.extensions.toggleRepeatMode
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.playback.MusicService.MusicBinder
import moe.rukamori.archivetune.playback.queues.Queue
import moe.rukamori.archivetune.playback.queues.isUserQueued
import moe.rukamori.archivetune.playback.queues.userQueueRegionSize
import moe.rukamori.archivetune.utils.isLocalMediaId


@Immutable
data class NeighbourMedia(
    val previous: MediaMetadata? = null,
    val next: MediaMetadata? = null,
)

/**
 * Vibra: owns the attached [Player.Listener] and coroutine [Job]s for a [PlayerConnection],
 * ensuring idempotent teardown on stop/reconnect and guarding commands once disposed.
 */
internal class ConnectionSession(
    player: Player,
    listener: Player.Listener,
) {
    @Volatile
    private var disposed: Boolean = false
    private val disposedState = mutableStateOf(false)

    val isDisposed: Boolean
        get() = disposedState.value || disposed

    private var playerRef: Player? = player
    private var listenerRef: Player.Listener? = listener
    private var attached = false
    private val jobs = mutableListOf<Job>()

    fun attach() {
        val pair =
            synchronized(this) {
                if (disposed || attached) return
                val targetPlayer = playerRef ?: return
                val targetListener = listenerRef ?: return
                attached = true
                targetPlayer to targetListener
            }
        pair.first.addListener(pair.second)
    }

    fun track(job: Job): Job {
        val shouldCancel =
            synchronized(this) {
                if (disposed) {
                    true
                } else {
                    jobs.add(job)
                    false
                }
            }
        if (shouldCancel) job.cancel()
        return job
    }

    inline fun runIfActive(block: () -> Unit) {
        if (!disposed) block()
    }

    fun dispose() {
        val toCancel: List<Job>
        val detachPlayer: Player?
        val detachListener: Player.Listener?
        synchronized(this) {
            if (disposed) return
            disposed = true
            disposedState.value = true
            if (attached) {
                detachPlayer = playerRef
                detachListener = listenerRef
            } else {
                detachPlayer = null
                detachListener = null
            }
            attached = false
            playerRef = null
            listenerRef = null
            toCancel = jobs.toList()
            jobs.clear()
        }
        if (detachPlayer != null && detachListener != null) {
            detachPlayer.removeListener(detachListener)
        }
        toCancel.forEach { it.cancel() }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerConnection(
    context: Context,
    binder: MusicBinder,
    val database: MusicDatabase,
    scope: CoroutineScope,
) : Player.Listener {
    private val appContext = context.applicationContext
    // Vibra: nullable backing refs so release() drops MusicService/Player even if Compose's
    // stopped SlotTable or SnapshotMutableState still holds this PlayerConnection instance.
    @Volatile
    private var serviceRef: MusicService? = binder.service

    @Volatile
    private var playerRef: Player? = binder.service.player

    val service: MusicService
        get() = checkNotNull(serviceRef) { "MusicService has been destroyed" }

    val player: Player
        get() = checkNotNull(playerRef) { "MusicService has been destroyed" }

    // Vibra: null-safe accessor so Compose state/effects never retain Player across release().
    val activePlayerOrNull: Player?
        get() = if (isDisposed) null else playerRef

    val localPlayer get() = service.localPlayer

    private val session = ConnectionSession(player, this)
    val isDisposed: Boolean get() = session.isDisposed

    val playbackState = MutableStateFlow(player.playbackState)
    private val _isPlaying = MutableStateFlow(player.isPlaying)
    val isPlaying = _isPlaying.asStateFlow()
    private val _playWhenReady = MutableStateFlow(player.playWhenReady)
    val playWhenReady = _playWhenReady.asStateFlow()
    val playbackParameters = MutableStateFlow(player.playbackParameters)
    val mediaMetadata = service.currentMediaMetadata
    val autoDjTransition = service.autoDjTransition.asStateFlow()
    // Vibra: resolve music-video square covers once per connection instead of per-composable.
    private val _resolvedMediaMetadata = MutableStateFlow(applyCachedSongCover(mediaMetadata.value))
    val resolvedMediaMetadata = _resolvedMediaMetadata.asStateFlow()
    // Vibra: metadata and likes change without a track change; avoid reopening the Room queries.
    private val currentMediaId = mediaMetadata.map { it?.id }.distinctUntilChanged()
    val currentSong =
        currentMediaId.flatMapLatest {
            database.song(it)
        }
    val currentLyrics =
        currentMediaId.flatMapLatest { id ->
            database.lyrics(id)
        }
    val currentFormat =
        currentMediaId.flatMapLatest { id ->
            database.format(id)
        }

    private val _userQueueCount = MutableStateFlow(0)
    val userQueueCount = _userQueueCount.asStateFlow()

    val queueTitle = MutableStateFlow<String?>(null)
    val queueRows = MutableStateFlow<List<app.vibra.playback.QueueEntry>>(emptyList())
    // Vibra: O(1) prev/next track snapshot so player chrome never subscribes to full queueRows.
    private val _neighbourMedia = MutableStateFlow(NeighbourMedia())
    val neighbourMedia: StateFlow<NeighbourMedia> = _neighbourMedia.asStateFlow()
    fun seekToEntry(uid: Long) {
        session.runIfActive {
            val logical = player as? app.vibra.playback.ProgressivePlayer ?: return
            val index = logical.queue.indexOf(uid)
            if (index >= 0) {
                service.noteQueueJump() // Vibra: a tap on a queue row is the listener's own choice.
                service.seekToQueueIndexAndPlay(index)
            }
        }
    }
    internal fun removeQueueEntries(entries: List<app.vibra.playback.QueueEntry>): QueueRemoval? =
        if (isDisposed) null else service.removeQueueEntries(entries)
    val currentMediaItemIndex = MutableStateFlow(-1)
    val currentWindowIndex = MutableStateFlow(-1)

    val shuffleModeEnabled = MutableStateFlow(false)
    val repeatMode = MutableStateFlow(REPEAT_MODE_OFF)

    val canSkipPrevious = MutableStateFlow(true)
    val canSkipNext = MutableStateFlow(true)

    val error = MutableStateFlow<PlaybackException?>(null)
    val playbackAttempt = service.playbackAttempts.state
    val queueLoadError = service.queueLoadError.asStateFlow()
    val waitingForNetworkConnection = service.waitingForNetworkConnection
    val queueRestoreCompleted = service.queueRestoreCompleted
    val activePlaybackQuality = service.activePlaybackQuality

    // Vibra: live telemetry & local-file override helpers for Details and SongMenu.
    suspend fun capturePlaybackStatsSnapshot(mediaId: String): app.vibra.playback.PlaybackStatsSnapshot? =
        if (isDisposed) null else service.capturePlaybackStatsSnapshot(mediaId)

    fun reprepareTrackIfCurrent(mediaId: String) {
        session.runIfActive { service.reprepareTrackIfCurrent(mediaId) }
    }

    private val _isResolvingOrBuffering =
        MutableStateFlow(
            computeResolvingOrBuffering(
                playbackState = player.playbackState,
                attemptIsLoading = service.playbackAttempts.state.value.isLoading,
                waitingForNetwork = service.waitingForNetworkConnection.value,
                playWhenReady = player.playWhenReady,
            ),
        )
    /** Explicit UI state active during InnerTube stream resolution, recovery or initial buffering, separate from [playWhenReady]. */
    val isResolvingOrBuffering = _isResolvingOrBuffering.asStateFlow()

    private data class CoalescedBufferingState(
        val wantPlay: Boolean,
        val buffering: Boolean,
    )

    private val isFadingOutPlayback = service.isFadingOutPlayback.asStateFlow()

    private val coalescedBufferingFlow =
        combine(
            playbackState,
            playbackAttempt,
            playWhenReady,
            isResolvingOrBuffering,
            isFadingOutPlayback,
        ) { state, attempt, wantPlay, resolving, fadingOut ->
            val effectiveWantPlay = wantPlay && !fadingOut
            CoalescedBufferingState(
                wantPlay = effectiveWantPlay,
                buffering = !fadingOut && (resolving || app.vibra.ui.player.computeIsBuffering(state, attempt.isLoading, effectiveWantPlay)),
            )
        }

    val miniNowPlayingState: StateFlow<app.vibra.ui.player.MiniNowPlaying> =
        combine(
            resolvedMediaMetadata,
            combine(isPlaying, isFadingOutPlayback) { playing, fadingOut -> playing && !fadingOut },
            coalescedBufferingFlow,
            error,
            combine(canSkipPrevious, canSkipNext) { prev, next -> prev to next },
        ) { metadata, playing, status, err, (canPrev, canNext) ->
            app.vibra.ui.player.MiniNowPlaying(
                metadata = metadata,
                isPlaying = playing,
                isBuffering = status.buffering,
                hasError = err != null,
                playWhenReady = status.wantPlay,
                isResolvingOrBuffering = status.buffering,
                canSkipPrevious = canPrev,
                canSkipNext = canNext,
            )
        }.flowOn(Dispatchers.Default)
            .distinctUntilChanged()
            .stateIn(
                scope = scope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue =
                    app.vibra.ui.player.MiniNowPlaying(
                        metadata = _resolvedMediaMetadata.value,
                        isPlaying = _isPlaying.value && !isFadingOutPlayback.value,
                        isBuffering = _isResolvingOrBuffering.value && !isFadingOutPlayback.value,
                        hasError = error.value != null,
                        playWhenReady = _playWhenReady.value && !isFadingOutPlayback.value,
                        isResolvingOrBuffering = _isResolvingOrBuffering.value && !isFadingOutPlayback.value,
                        canSkipPrevious = canSkipPrevious.value,
                        canSkipNext = canSkipNext.value,
                    ),
            )

    val nowPlayingState: StateFlow<app.vibra.ui.player.NowPlaying> =
        combine(
            resolvedMediaMetadata,
            combine(isPlaying, isFadingOutPlayback) { playing, fadingOut -> playing && !fadingOut },
            coalescedBufferingFlow,
            combine(repeatMode, shuffleModeEnabled, queueTitle) { r, s, q -> Triple(r, s, q) },
            combine(canSkipPrevious, canSkipNext) { prev, next -> prev to next },
        ) { metadata, playing, status, (repeat, shuffle, title), (canPrev, canNext) ->
            app.vibra.ui.player.NowPlaying(
                metadata = metadata,
                isPlaying = playing,
                isBuffering = status.buffering,
                repeatMode = repeat,
                shuffleEnabled = shuffle,
                canSkipPrevious = canPrev,
                canSkipNext = canNext,
                queueTitle = title,
                playWhenReady = status.wantPlay,
                isResolvingOrBuffering = status.buffering,
            )
        }.flowOn(Dispatchers.Default)
            .distinctUntilChanged()
            .stateIn(
                scope = scope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue =
                    app.vibra.ui.player.NowPlaying(
                        metadata = _resolvedMediaMetadata.value,
                        isPlaying = _isPlaying.value && !isFadingOutPlayback.value,
                        isBuffering = _isResolvingOrBuffering.value && !isFadingOutPlayback.value,
                        repeatMode = repeatMode.value,
                        shuffleEnabled = shuffleModeEnabled.value,
                        canSkipPrevious = canSkipPrevious.value,
                        canSkipNext = canSkipNext.value,
                        queueTitle = queueTitle.value,
                        playWhenReady = _playWhenReady.value && !isFadingOutPlayback.value,
                        isResolvingOrBuffering = _isResolvingOrBuffering.value && !isFadingOutPlayback.value,
                    ),
            )

    init {
        // Vibra: attach listener only after all StateFlow properties above are initialized.
        session.attach()
        // Vibra: raw player errors are internal to the fallback chain.
        session.track(
            scope.launch {
                playbackAttempt.collectLatest { attempt ->
                    error.value = attempt.error?.let { it.exception ?: PlaybackException(it.message, null, it.code) }
                }
            },
        )
        session.track(
            scope.launch {
                kotlinx.coroutines.flow.combine(
                    playbackState,
                    playbackAttempt,
                    waitingForNetworkConnection,
                    playWhenReady,
                ) { state, attempt, waitingNet, wantPlay ->
                    computeResolvingOrBuffering(
                        playbackState = state,
                        attemptIsLoading = attempt.isLoading,
                        waitingForNetwork = waitingNet,
                        playWhenReady = wantPlay,
                    )
                }.collect { _isResolvingOrBuffering.value = it }
            },
        )

        playbackState.value = player.playbackState
        _isPlaying.value = player.isPlaying
        _playWhenReady.value = player.playWhenReady
        playbackParameters.value = player.playbackParameters
        queueTitle.value = service.queueTitle
        queueRows.value = (player as? app.vibra.playback.ProgressivePlayer)?.queue?.rows.orEmpty()
        currentWindowIndex.value = player.getCurrentQueueIndex()
        currentMediaItemIndex.value = player.currentMediaItemIndex
        shuffleModeEnabled.value = player.shuffleModeEnabled
        repeatMode.value = player.repeatMode
        updateNeighbourMedia()
        updateUserQueueCount()
        if (player.mediaItemCount > 0 && service.currentMediaMetadata.value == null) {
            service.currentMediaMetadata.value = player.currentMetadata
        }

        session.track(
            scope.launch {
                mediaMetadata.collectLatest { current ->
                    val immediate = applyCachedSongCover(current)
                    _resolvedMediaMetadata.value = immediate
                    if (current != null && current.isMusicVideo && immediate?.thumbnailUrl == current.thumbnailUrl) {
                        val cover = app.vibra.player.SongCovers.coverFor(current)
                        if (cover != null && mediaMetadata.value?.id == current.id) {
                            _resolvedMediaMetadata.value = current.copy(thumbnailUrl = cover)
                        }
                    }
                    // Also reactively observe album cover upgrades in MetadataEnrichmentRegistry (O(1)).
                    if (current != null) {
                        val albumKey = current.album?.id?.takeIf { it.isNotBlank() }?.let { app.vibra.metadata.MetadataNormalization.albumEntityKey(it) }
                        val albumAlias =
                            current.album?.title?.takeIf { it.isNotBlank() }?.let { albumTitle ->
                                app.vibra.metadata.MetadataNormalization.albumLookupAlias(
                                    current.artists.firstOrNull()?.name.orEmpty(),
                                    albumTitle,
                                )
                            }
                        if (albumKey != null || albumAlias != null) {
                            service.metadataEnrichmentRegistry
                                .observeImageUrl(albumKey, albumAlias)
                                .collect { enrichedUrl ->
                                    if (!enrichedUrl.isNullOrBlank() && mediaMetadata.value?.id == current.id) {
                                        val latest = _resolvedMediaMetadata.value ?: current
                                        if (latest.thumbnailUrl != enrichedUrl) {
                                            _resolvedMediaMetadata.value = latest.copy(thumbnailUrl = enrichedUrl)
                                        }
                                    }
                                }
                        }
                    }
                }
            },
        )

        session.track(
            scope.launch(Dispatchers.IO) {
                mediaMetadata
                    .distinctUntilChangedBy { it?.id }
                    .collectLatest { metadata ->
                        val mediaId = metadata?.id ?: return@collectLatest
                        if (mediaId.isLocalMediaId()) {
                            val storedFormat = database.format(mediaId).first()
                            if (storedFormat != null && storedFormat.bitrate == 0 && storedFormat.sampleRate == null) {
                                val result =
                                    extractLocalAudioProperties(appContext, mediaId)
                                        ?: return@collectLatest
                                ensureActive()
                                val finalBitrate =
                                    if (result.first <= 0 && result.second == null) {
                                        -1
                                    } else {
                                        result.first
                                    }
                                database.updateLocalAudioMetadata(mediaId, finalBitrate, result.second)
                            }
                        }
                    }
            },
        )
    }

    // Vibra: unified preferred cover resolution
    private fun applyCachedSongCover(metadata: MediaMetadata?): MediaMetadata? {
        if (metadata == null) return null
        val preferredUrl =
            app.vibra.player.resolvePreferredCoverUrl(
                metadata = metadata,
                enrichmentRegistry = service.metadataEnrichmentRegistry,
                fallbackUrl = metadata.thumbnailUrl,
            )
        if (preferredUrl == null || preferredUrl == metadata.thumbnailUrl) return metadata
        return metadata.copy(thumbnailUrl = preferredUrl)
    }

    private suspend fun extractLocalAudioProperties(
        context: Context,
        uriString: String,
    ): Pair<Int, Int?>? =
        withContext(Dispatchers.IO) {
            val extractor = android.media.MediaExtractor()
            var bitrate = 0
            var sampleRate: Int? = null
            try {
                val uri = android.net.Uri.parse(uriString)
                val pfd = context.contentResolver.openFileDescriptor(uri, "r")
                if (pfd == null) {
                    timber.log.Timber
                        .tag("LocalMetadataExtractor")
                        .w("Could not open file descriptor for %s", uriString)
                    return@withContext null
                }
                pfd.use { descriptor ->
                    extractor.setDataSource(descriptor.fileDescriptor)
                    if (extractor.trackCount == 0) {
                        return@withContext Pair(-1, null)
                    }
                    var foundAudioTrack = false
                    for (i in 0 until extractor.trackCount) {
                        val format = extractor.getTrackFormat(i)
                        val mime = format.getString(android.media.MediaFormat.KEY_MIME) ?: ""
                        if (mime.startsWith("audio/")) {
                            foundAudioTrack = true
                            if (format.containsKey(android.media.MediaFormat.KEY_BIT_RATE)) {
                                bitrate = format.getInteger(android.media.MediaFormat.KEY_BIT_RATE)
                            }
                            if (format.containsKey(android.media.MediaFormat.KEY_SAMPLE_RATE)) {
                                sampleRate = format.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE)
                            }
                            break
                        }
                    }
                    if (!foundAudioTrack) {
                        return@withContext Pair(-1, null)
                    }
                }
                Pair(bitrate, sampleRate)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SecurityException) {
                timber.log.Timber
                    .tag("LocalMetadataExtractor")
                    .w(e, "Permission denied extracting metadata for %s", uriString)
                null
            } catch (e: java.io.FileNotFoundException) {
                timber.log.Timber
                    .tag("LocalMetadataExtractor")
                    .w(e, "File not found for %s", uriString)
                null
            } catch (e: java.io.IOException) {
                val message = e.message?.lowercase() ?: ""
                if ("unsupported" in message || "malformed" in message || "invalid" in message || "failed to instantiate" in message) {
                    timber.log.Timber
                        .tag("LocalMetadataExtractor")
                        .w(e, "Confirmed unsupported file %s", uriString)
                    Pair(-1, null)
                } else {
                    timber.log.Timber
                        .tag("LocalMetadataExtractor")
                        .w(e, "Transient I/O error extracting metadata for %s", uriString)
                    null
                }
            } catch (e: Exception) {
                timber.log.Timber
                    .tag("LocalMetadataExtractor")
                    .w(e, "Unexpected error extracting metadata for %s", uriString)
                null
            } finally {
                runCatching { extractor.release() }
            }
        }

    fun playQueue(queue: Queue) = session.runIfActive { service.playQueue(queue) }

    fun startRadioSeamlessly() = session.runIfActive { service.startRadioSeamlessly() }

    fun playNext(item: MediaItem) = playNext(listOf(item))

    fun playNext(
        items: List<MediaItem>,
        onInserted: (List<Long>) -> Unit = {},
    ) = session.runIfActive { service.playNext(items, onInserted) }

    fun moveQueueItemToNext(mediaItemIndex: Int) = session.runIfActive { service.moveQueueItemToNext(mediaItemIndex) }

    internal fun removeQueueItems(windows: List<Timeline.Window>): QueueRemoval? =
        if (isDisposed) null else service.removeQueueItems(windows)

    internal fun restoreQueueItems(removal: QueueRemoval): Boolean =
        if (isDisposed) false else service.restoreQueueItems(removal)

    internal fun discardQueueRemoval(removal: QueueRemoval) = session.runIfActive { service.discardQueueRemoval(removal) }

    fun addToQueue(item: MediaItem) = addToQueue(listOf(item))

    fun addToQueue(
        items: List<MediaItem>,
        onInserted: (List<Long>) -> Unit = {},
    ) = session.runIfActive { service.addToQueue(items, onInserted) }

    fun playFromVoiceSearch(query: String) = session.runIfActive { service.playFromVoiceSearch(query) }

    fun toggleLike() = session.runIfActive { service.toggleLike() }

    // Vibra: guarded helpers so UI actions during brief background→foreground rebind never touch a released player.
    fun togglePlayPause() = session.runIfActive { service.togglePlayPauseWithMicroFade() }

    fun seekTo(positionMs: Long) = session.runIfActive { player.seekTo(positionMs) }

    fun skipBySwipe(forward: Boolean) =
        session.runIfActive {
            service.skipTrackWithMicroFade {
                player.run {
                    if (forward) seekToNextMediaItem() else seekToPreviousMediaItem()
                    prepare()
                    playWhenReady = true
                }
            }
        }

    fun toggleRepeatMode() = session.runIfActive { player.toggleRepeatMode() }

    fun setShuffleModeEnabled(enabled: Boolean) = session.runIfActive { player.shuffleModeEnabled = enabled }

    fun hasNextMediaItem(): Boolean = !isDisposed && player.hasNextMediaItem()

    fun startSleepTimer(minutes: Int) = session.runIfActive { service.sleepTimer.start(minutes) }

    fun dismissPlaybackError() =
        session.runIfActive {
            service.playbackAttempts.dismiss()
            service.queueLoadError.value = null
            error.value = null
        }

    fun retryPlayback() =
        session.runIfActive {
            service.queueLoadError.value = null
            error.value = null
            service.retryPlayback()
        }

    fun seekToNext() =
        session.runIfActive {
            service.skipTrackWithMicroFade {
                player.seekToNext()
                player.prepare()
                player.playWhenReady = true
            }
        }

    fun seekToPrevious() =
        session.runIfActive {
            service.skipTrackWithMicroFade {
                player.seekToPrevious()
                player.prepare()
                player.playWhenReady = true
            }
        }

    private fun computeResolvingOrBuffering(
        playbackState: Int,
        attemptIsLoading: Boolean,
        waitingForNetwork: Boolean,
        playWhenReady: Boolean,
    ): Boolean = (playbackState == Player.STATE_BUFFERING || attemptIsLoading || waitingForNetwork) && playWhenReady

    override fun onPlaybackStateChanged(state: Int) {
        playbackState.value = state
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        _isPlaying.value = isPlaying
    }

    override fun onPlayWhenReadyChanged(
        playWhenReady: Boolean,
        reason: Int,
    ) {
        _playWhenReady.value = playWhenReady
    }

    override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
        this.playbackParameters.value = playbackParameters
    }

    override fun onMediaItemTransition(
        mediaItem: MediaItem?,
        reason: Int,
    ) {
        currentMediaItemIndex.value = player.currentMediaItemIndex
        currentWindowIndex.value = player.getCurrentQueueIndex()
        updateNeighbourMedia()
        updateCanSkipPreviousAndNext()
    }

    override fun onTimelineChanged(
        timeline: Timeline,
        reason: Int,
    ) {
        queueRows.value = (player as? app.vibra.playback.ProgressivePlayer)?.queue?.rows.orEmpty()
        queueTitle.value = service.queueTitle
        currentMediaItemIndex.value = player.currentMediaItemIndex
        currentWindowIndex.value = player.getCurrentQueueIndex()
        updateNeighbourMedia()
        updateCanSkipPreviousAndNext()
    }

    override fun onShuffleModeEnabledChanged(enabled: Boolean) {
        shuffleModeEnabled.value = enabled
        queueRows.value = (player as? app.vibra.playback.ProgressivePlayer)?.queue?.rows.orEmpty()
        currentWindowIndex.value = player.getCurrentQueueIndex()
        updateNeighbourMedia()
        updateCanSkipPreviousAndNext()
    }

    override fun onRepeatModeChanged(mode: Int) {
        repeatMode.value = mode
        updateNeighbourMedia()
        updateCanSkipPreviousAndNext()
    }

    // Vibra: resolve immediate previous/next track metadata in O(1) without touching full queueRows.
    private fun metadataAtIndex(index: Int): MediaMetadata? {
        if (index == C.INDEX_UNSET) return null
        val logical = player as? app.vibra.playback.ProgressivePlayer
        if (logical != null) {
            return logical.queue.rows.getOrNull(index)?.metadata
        }
        return if (index in 0 until player.mediaItemCount) {
            player.getMediaItemAt(index).metadata
        } else {
            null
        }
    }

    private fun updateNeighbourMedia() {
        val updated =
            NeighbourMedia(
                previous = metadataAtIndex(player.previousMediaItemIndex),
                next = metadataAtIndex(player.nextMediaItemIndex),
            )
        if (_neighbourMedia.value != updated) {
            _neighbourMedia.value = updated
        }
    }

    // Vibra: Media3 raggruppa timeline, transizione e shuffle nello stesso callback.
    override fun onEvents(player: Player, events: Player.Events) {
        if (events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION,
                Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED)) updateUserQueueCount()
    }

    private fun updateUserQueueCount() {
        (player as? app.vibra.playback.ProgressivePlayer)?.let { _userQueueCount.value = it.queue.userCount(); return }
        _userQueueCount.value = userQueueRegionSize(
            player.getQueueWindows().map { it.firstPeriodIndex }, player.currentMediaItemIndex,
        ) { player.getMediaItemAt(it).isUserQueued() }
    }

    private val scratchWindow = Timeline.Window()

    private fun updateCanSkipPreviousAndNext() {
        val timeline = player.currentTimeline
        val index = player.currentMediaItemIndex
        if (!timeline.isEmpty && index in 0 until timeline.windowCount) {
            val window = timeline.getWindow(index, scratchWindow)
            canSkipPrevious.value = player.isCommandAvailable(COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM) ||
                !window.isLive ||
                player.isCommandAvailable(COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
            canSkipNext.value = window.isLive &&
                window.isDynamic ||
                player.isCommandAvailable(COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
        } else {
            canSkipPrevious.value = false
            canSkipNext.value = false
        }
    }

    fun dispose() = session.dispose()

    // Vibra: release strong references to MusicService and Player once the service is destroyed
    // or this connection is replaced.
    fun release() {
        session.dispose()
        serviceRef = null
        playerRef = null
    }
}
