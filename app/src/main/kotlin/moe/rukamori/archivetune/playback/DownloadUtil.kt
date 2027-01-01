/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.playback

import app.vibra.playback.canReusePlaybackCacheForDownload
import app.vibra.playback.downloadRepresentationSignature
import app.vibra.playback.resolveDownloadFormatEntity
import app.vibra.playback.resolveDownloadStreamWithPlan
import app.vibra.playback.toResolvedDownloadStream
import app.vibra.power.PowerSave
import app.vibra.power.PowerSaveLevel
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.downloads.PlaylistDownloadSnapshot
import moe.rukamori.archivetune.downloads.shouldAutoDownloadPlaylist
import moe.rukamori.archivetune.utils.isLocalMediaId
import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.database.DatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.offline.DefaultDownloadIndex
import androidx.media3.exoplayer.offline.DefaultDownloaderFactory
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadProgress
import androidx.media3.exoplayer.offline.DownloaderFactory
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import moe.rukamori.archivetune.constants.AudioQuality
import moe.rukamori.archivetune.constants.AudioQualityKey
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.FormatEntity
import moe.rukamori.archivetune.db.entities.SongEntity
import moe.rukamori.archivetune.di.DownloadCache
import moe.rukamori.archivetune.di.PlayerCache
import moe.rukamori.archivetune.downloads.DownloadedArtworkRepository
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.models.toMediaMetadata
import moe.rukamori.archivetune.playback.stream.AudioStreamRequest
import moe.rukamori.archivetune.playback.stream.PlaybackHttpClient
import moe.rukamori.archivetune.playback.stream.ResolveAudioStreamUseCase
import moe.rukamori.archivetune.playback.stream.ResolvedAudioStream
import moe.rukamori.archivetune.playback.stream.StreamPurpose
import moe.rukamori.archivetune.utils.StreamClientUtils
import moe.rukamori.archivetune.utils.YTPlayerUtils
import moe.rukamori.archivetune.utils.enumPreference
import moe.rukamori.archivetune.utils.isLowDataModeActive
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import timber.log.Timber
import java.io.EOFException
import java.io.IOException
import java.time.LocalDateTime
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DownloadUtil
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        val database: MusicDatabase,
        val databaseProvider: DatabaseProvider,
        @DownloadCache val downloadCache: Cache,
        @PlayerCache val playerCache: Cache,
        private val downloadedArtworkRepository: DownloadedArtworkRepository,
        private val resolveAudioStream: ResolveAudioStreamUseCase,
        private val downloadFallback: app.vibra.playback.DownloadFallbackResolver,
        private val networkMonitor: moe.rukamori.archivetune.network.NetworkMonitor,
        // Vibra: external module/addon download router.
        private val externalSourceRouter: app.vibra.modules.core.ExternalSourceRouter,
    ) {
        private val audioQuality by enumPreference(context, AudioQualityKey, AudioQuality.AUTO)
        private val downloadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        // Vibra: defer thread pool, DownloadIndex, NotificationHelper, and DownloadManager creation
        // until first download action/service access so MainActivity.onCreate() stays lock/thread free.
        private val downloadExecutor by lazy { Executors.newFixedThreadPool(MAX_PARALLEL_DOWNLOADS) }
        private val downloadIndex: DefaultDownloadIndex by lazy { DefaultDownloadIndex(databaseProvider) }
        private val artworkJobs = mutableMapOf<String, Job>()
        private val downloadPreloadLock = Any()
        private val progressPollerLock = Any()
        private val playbackCacheReuseIds = ConcurrentHashMap.newKeySet<String>()
        private val recoveryPlans = ConcurrentHashMap<String, app.vibra.playback.DownloadRecoveryPlan>()
        private val persistedMetadata = ConcurrentHashMap<String, DownloadMetadataSignature>()
        private val liveDownloads = ConcurrentHashMap<String, Download>()
        private val snapshotFlushTrigger = Channel<Unit>(Channel.CONFLATED)
        private val pendingMetadataWrites = ConcurrentHashMap<String, PendingMetadataWrite>()
        private val metadataFlushTrigger = Channel<Unit>(Channel.CONFLATED)
        private val artworkSemaphore = Semaphore(1)

        @Volatile
        private var lastSnapshotEmitAtMs: Long = 0L

        @Volatile
        private var downloadsSnapshotDirty: Boolean = false

        private data class PendingMetadataWrite(
            val mediaId: String,
            val resolved: ResolvedAudioStream,
            val signature: DownloadMetadataSignature,
        )

        private var downloadPreloadTargetId: String? = null
        private var downloadPreloadJob: Job? = null
        private var progressPollerJob: Job? = null

        private val mediaOkHttpClient: OkHttpClient by lazy {
            OkHttpClient
                .Builder()
                .followRedirects(true)
                .followSslRedirects(true)
                .retryOnConnectionFailure(true)
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(DOWNLOAD_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .dispatcher(
                    okhttp3.Dispatcher().apply {
                        maxRequests = MAX_DOWNLOAD_HTTP_REQUESTS
                        maxRequestsPerHost = MAX_DOWNLOAD_HTTP_REQUESTS
                    },
                ).connectionPool(
                    ConnectionPool(
                        MAX_IDLE_DOWNLOAD_CONNECTIONS,
                        DOWNLOAD_CONNECTION_KEEP_ALIVE_MINUTES,
                        TimeUnit.MINUTES,
                    ),
                ).addInterceptor { chain ->
                    val request = chain.request()
                    val host = request.url.host
                    val isYouTubeMediaHost =
                        host.endsWith("googlevideo.com") ||
                            host.endsWith("googleusercontent.com") ||
                            host.endsWith("youtube.com") ||
                            host.endsWith("youtube-nocookie.com") ||
                            host.endsWith("ytimg.com")

                    if (!isYouTubeMediaHost) return@addInterceptor chain.proceed(request)

                    val requestProfile = StreamClientUtils.resolveRequestProfile(request.url)
                    val requestBuilder = request.newBuilder()
                    if (request.header("User-Agent") == null) {
                        requestBuilder.header("User-Agent", requestProfile.userAgent)
                    }
                    if (request.header("Origin") == null && requestProfile.origin != null) {
                        requestBuilder.header("Origin", requestProfile.origin)
                    }
                    if (request.header("Referer") == null && requestProfile.referer != null) {
                        requestBuilder.header("Referer", requestProfile.referer)
                    }
                    chain.proceed(requestBuilder.build())
                }.build()
        }

        /** Snapshots the previous IDs: only a non-empty, fully downloaded playlist enables auto-download. */
        suspend fun playlistDownloadSnapshot(playlistId: String): PlaylistDownloadSnapshot =
            withContext(Dispatchers.IO) {
                val ids = database.playlistSongIdsForAutoDownload(playlistId)
                val completed = ids.filter {
                    downloadIndex.getDownload(it)?.state == Download.STATE_COMPLETED
                }.toSet()
                PlaylistDownloadSnapshot(ids.toSet(), shouldAutoDownloadPlaylist(ids, completed))
            }

        /** Uses the same service and constraints as manual downloads; call only after the Room commit. */
        fun downloadPlaylistAdditions(snapshot: PlaylistDownloadSnapshot, songIds: List<String>) {
            // Vibra: the MAX battery saver starts no new automatic downloads while on battery.
            if (!snapshot.fullyDownloaded || automaticDownloadsBlocked()) return
            downloadScope.launch {
                try {
                    songIds.distinct().filterNot { it in snapshot.existingIds || it.isLocalMediaId() }
                        .forEach { id ->
                            if (automaticDownloadsBlocked()) return@launch
                            if (downloadIndex.getDownload(id)?.state != Download.STATE_COMPLETED) {
                                val song = database.getSongByIdBlocking(id) ?: return@forEach
                                val request = DownloadRequest.Builder(id, id.toUri())
                                    .setCustomCacheKey(id).setData(song.title.toByteArray()).build()
                                DownloadService.sendAddDownload(context, ExoDownloadService::class.java, request, false)
                            }
                        }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    // Vibra: a refused background start must not crash the app.
                    Timber.w("Automatic playlist download unavailable (%s)", error.javaClass.simpleName)
                }
            }
        }

        private fun automaticDownloadsBlocked(): Boolean =
            PowerSave.level.value == PowerSaveLevel.MAX && !PowerSave.charging.value

        val downloads = MutableStateFlow<Map<String, Download>>(emptyMap())

        // Vibra: state-only map (songId -> Download.state), updated strictly on state transitions
        // or additions/removals — never on byte progress ticks.
        private val _downloadStates = MutableStateFlow<Map<String, Int>>(emptyMap())
        val downloadStates: StateFlow<Map<String, Int>> = _downloadStates.asStateFlow()

        private val _completedDownloadIds = MutableStateFlow<Set<String>>(emptySet())

        /** O(1) lookup set of completed downloaded track IDs, maintained incrementally on state transitions. */
        val completedDownloadIds: StateFlow<Set<String>> = _completedDownloadIds.asStateFlow()

        private fun updateDownloadStateEntry(
            id: String,
            state: Int?,
        ) {
            _downloadStates.update { current ->
                if (state == null) {
                    if (id !in current) current else current - id
                } else {
                    if (current[id] == state) current else current + (id to state)
                }
            }
        }

        private fun updateCompletedDownloadId(
            id: String,
            completed: Boolean,
        ) {
            _completedDownloadIds.update { current ->
                val alreadyPresent = id in current
                when {
                    completed && !alreadyPresent -> current + id
                    !completed && alreadyPresent -> current - id
                    else -> current
                }
            }
        }

        private val resolvedNetworkDataSourceFactory by lazy {
            ResolvingDataSource.Factory(
                OkHttpDataSource.Factory(PlaybackHttpClient(context, mediaOkHttpClient) {
                    ConnectionPool(MAX_IDLE_DOWNLOAD_CONNECTIONS, DOWNLOAD_CONNECTION_KEEP_ALIVE_MINUTES, TimeUnit.MINUTES)
                }),
                ::resolveDownloadDataSpec,
            )
        }

        private val invalidatingNetworkDataSourceFactory by lazy {
            DataSource.Factory {
                InvalidatingDataSource(
                    upstream = resolvedNetworkDataSourceFactory.createDataSource(),
                    onFailure = ::invalidateResolvedStream,
                )
            }
        }

        private val playbackCacheDataSourceFactory by lazy {
            CacheDataSource
                .Factory()
                .setCache(playerCache)
                .setUpstreamDataSourceFactory(invalidatingNetworkDataSourceFactory)
                .setCacheWriteDataSinkFactory(null)
                .setFlags(FLAG_IGNORE_CACHE_ON_ERROR)
        }

        private val downloadUpstreamDataSourceFactory by lazy {
            DataSource.Factory {
                CompletePlaybackCacheDataSource(
                    downloadCache = downloadCache,
                    playerCache = playerCache,
                    playbackCacheDataSourceFactory = playbackCacheDataSourceFactory,
                    networkDataSourceFactory = invalidatingNetworkDataSourceFactory,
                    playbackCacheReuseIds = playbackCacheReuseIds,
                    // Vibra: skip reusing YouTube playback cache when online external download modules are active.
                    canReusePlaybackCache = { mediaId ->
                        canReusePlaybackCacheForDownload(
                            hasActiveAudioSources = externalSourceRouter.hasActiveAudioSources(),
                            isOnline = networkMonitor.isCurrentlyOnline(),
                            plan = recoveryPlans[mediaId],
                        )
                    },
                )
            }
        }

        val downloadNotificationHelper: DownloadNotificationHelper by lazy {
            DownloadNotificationHelper(context, ExoDownloadService.CHANNEL_ID)
        }

        private val downloaderFactory by lazy {
            DefaultDownloaderFactory(
                CacheDataSource
                    .Factory()
                    .setCache(downloadCache)
                    .setUpstreamDataSourceFactory(downloadUpstreamDataSourceFactory)
                    .setCacheWriteDataSinkFactory(
                        CacheDataSink.Factory()
                            .setCache(downloadCache)
                            .setBufferSize(DOWNLOAD_WRITE_BUFFER_SIZE),
                    ).setFlags(FLAG_IGNORE_CACHE_ON_ERROR),
                downloadExecutor,
            )
        }

        private val downloadManagerLazy =
            lazy {
                DownloadManager(
                    context,
                    downloadIndex,
                    DownloaderFactory { request ->
                        val mediaKey = request.customCacheKey ?: request.id
                        // Vibra: prefer active external audio modules before YouTube DIRECT and respect YouTube toggle.
                        val plan =
                            app.vibra.playback.DownloadRecoveryPlan(
                                signedIn = YouTube.currentPlaybackAuthState().hasLoginCookie,
                                preferExternal = externalSourceRouter.hasActiveAudioSources(),
                                allowYouTubeFallback = externalSourceRouter.isYouTubeEnabled(),
                            )
                        recoveryPlans[mediaKey] = plan
                        ResumingDownloader(request, downloaderFactory, ::resetDownloadContent) { failure ->
                            var cause: Throwable? = failure
                            var restricted = false
                            while (cause != null) {
                                if (cause is YTPlayerUtils.LoginRequiredForPlaybackException) restricted = true
                                cause = cause.cause
                            }
                            if (restricted || !networkMonitor.isCurrentlyOnline()) {
                                false
                            } else {
                                val advanceResult = plan.advanceWithFailure()
                                advanceResult.failedExternalSourceId?.let { failedSourceId ->
                                    externalSourceRouter.reportExternalPlaybackFailure(failedSourceId)
                                }
                                if (advanceResult.advanced) {
                                    invalidateResolvedStream(mediaKey)
                                    Timber.tag(TAG).i(
                                        "Download recovery for %s: external=%s stage=%s",
                                        mediaKey,
                                        plan.shouldTryExternal,
                                        plan.stage.name,
                                    )
                                }
                                advanceResult.advanced
                            }
                        }
                    },
                ).apply {
                    maxParallelDownloads = MAX_PARALLEL_DOWNLOADS
                    minRetryCount = DOWNLOAD_MIN_RETRY_COUNT
                    addListener(
                        object : DownloadManager.Listener {
                            override fun onInitialized(downloadManager: DownloadManager) {
                                refreshActiveDownloadSnapshots(downloadManager)
                                ensureActiveProgressPoller()
                                updateNextDownloadPreload(downloadManager)
                            }

                            override fun onDownloadChanged(
                                downloadManager: DownloadManager,
                                download: Download,
                                finalException: Exception?,
                            ) {
                                val snapshot = download.toProgressSnapshot()
                                val previous = liveDownloads.put(download.request.id, snapshot)
                                updateDownloadStateEntry(download.request.id, download.state)
                                updateCompletedDownloadId(download.request.id, download.state == Download.STATE_COMPLETED)
                                ensureActiveProgressPoller()
                                val wasBulkQuiet = previous == null && downloadManager.currentDownloads.size >= BULK_DOWNLOAD_THRESHOLD
                                val immediate =
                                    !wasBulkQuiet &&
                                        (
                                            download.state == Download.STATE_COMPLETED ||
                                                download.state == Download.STATE_FAILED ||
                                                downloadManager.currentDownloads.size <= 1
                                        )
                                if (previous == null || previous.hasObservableChangeComparedTo(snapshot)) {
                                    scheduleDownloadsSnapshotFlush(immediate = immediate)
                                }
                                val mediaKey = download.request.customCacheKey ?: download.request.id
                                if (download.state == Download.STATE_COMPLETED) {
                                    recoveryPlans.remove(mediaKey)
                                    scheduleDownloadedArtwork(download.request.id)
                                    playbackCacheReuseIds.remove(mediaKey)
                                    // Vibra: backfill FormatEntity.contentLength for external streams whose size is known only after transfer.
                                    val completedLength =
                                        download.contentLength.takeIf { it > 0L }
                                            ?: download.bytesDownloaded.takeIf { it > 0L }
                                    if (completedLength != null) {
                                        downloadScope.launch {
                                            runCatching {
                                                database.withTransaction {
                                                    val existingFormat = getFormatByIdBlocking(download.request.id)
                                                    if (existingFormat != null && existingFormat.contentLength <= 0L) {
                                                        upsert(existingFormat.copy(contentLength = completedLength))
                                                    }
                                                }
                                            }.onFailure { if (it is CancellationException) throw it }
                                        }
                                    }
                                } else if (download.state == Download.STATE_FAILED) {
                                    recoveryPlans.remove(mediaKey)
                                    playbackCacheReuseIds.remove(mediaKey)
                                    invalidateResolvedStream(mediaKey)
                                    Timber.tag(TAG).e(
                                        "Download failed for %s (reason=%d, bytes=%d, contentLength=%d, cause=%s)",
                                        download.request.id,
                                        download.failureReason,
                                        download.bytesDownloaded,
                                        download.contentLength,
                                        finalException.sanitizedCauseChain(),
                                    )
                                }
                                updateNextDownloadPreload(downloadManager)
                            }

                            override fun onDownloadRemoved(
                                downloadManager: DownloadManager,
                                download: Download,
                            ) {
                                val mediaKey = download.request.customCacheKey ?: download.request.id
                                liveDownloads.remove(download.request.id)
                                updateDownloadStateEntry(download.request.id, state = null)
                                updateCompletedDownloadId(download.request.id, completed = false)
                                ensureActiveProgressPoller()
                                pendingMetadataWrites.remove(download.request.id)
                                scheduleDownloadsSnapshotFlush(immediate = downloadManager.currentDownloads.isEmpty())
                                recoveryPlans.remove(mediaKey)
                                cancelDownloadedArtworkJob(download.request.id)
                                playbackCacheReuseIds.remove(mediaKey)
                                persistedMetadata.remove(download.request.id)
                                downloadScope.launch {
                                    downloadedArtworkRepository.remove(download.request.id)
                                }
                                updateNextDownloadPreload(downloadManager)
                            }
                        },
                    )
                }
            }

        val downloadManager: DownloadManager
            get() = downloadManagerLazy.value

        init {
            // Single throttled StateFlow publisher: coalesces bursts of STATE_QUEUED / progress ticks
            // into at most one Map snapshot every DOWNLOAD_UI_THROTTLE_MS (750 ms).
            downloadScope.launch {
                for (ignored in snapshotFlushTrigger) {
                    val elapsed = android.os.SystemClock.elapsedRealtime() - lastSnapshotEmitAtMs
                    val waitMs = DOWNLOAD_UI_THROTTLE_MS - elapsed
                    if (waitMs > 0L) {
                        delay(waitMs)
                    }
                    snapshotFlushTrigger.tryReceive()
                    if (downloadsSnapshotDirty) {
                        downloadsSnapshotDirty = false
                        lastSnapshotEmitAtMs = android.os.SystemClock.elapsedRealtime()
                        downloads.value = HashMap(liveDownloads)
                    }
                }
            }
            // Single batched Room writer: groups per-track format/song upserts into one transaction.
            downloadScope.launch {
                for (ignored in metadataFlushTrigger) {
                    delay(METADATA_BATCH_WINDOW_MS)
                    metadataFlushTrigger.tryReceive()
                    flushPendingMetadataWrites()
                }
            }
            downloadScope.launch {
                val result = mutableMapOf<String, Download>()
                // Vibra: read directly from DefaultDownloadIndex on IO without instantiating DownloadManager.
                downloadIndex.getDownloads().use { cursor ->
                    while (cursor.moveToNext()) {
                        result[cursor.download.request.id] = cursor.download.toProgressSnapshot()
                    }
                }
                result.forEach { (id, dl) -> liveDownloads.putIfAbsent(id, dl) }
                _downloadStates.update { current ->
                    val loaded = HashMap<String, Int>(liveDownloads.size * 4 / 3 + 1)
                    liveDownloads.forEach { (id, dl) -> loaded[id] = dl.state }
                    if (current.isEmpty()) loaded else loaded + current
                }
                _completedDownloadIds.update { current ->
                    val completed =
                        liveDownloads.entries
                            .asSequence()
                            .filter { it.value.state == Download.STATE_COMPLETED }
                            .map { it.key }
                            .toSet()
                    if (current.isEmpty()) completed else current + completed
                }
                lastSnapshotEmitAtMs = android.os.SystemClock.elapsedRealtime()
                downloadsSnapshotDirty = false
                downloads.value = HashMap(liveDownloads)
                // Vibra: if unfinished downloads survived a process kill/reboot, instantiate
                // DownloadManager off-Main so Media3 resets STATE_DOWNLOADING -> STATE_QUEUED and resumes them.
                val hasPendingDownloads =
                    liveDownloads.values.any { dl ->
                        dl.state == Download.STATE_QUEUED ||
                            dl.state == Download.STATE_DOWNLOADING ||
                            dl.state == Download.STATE_REMOVING ||
                            dl.state == Download.STATE_RESTARTING
                    }
                if (hasPendingDownloads) {
                    downloadManager
                }
                ensureActiveProgressPoller()
                downloadedArtworkRepository.retainForDownloads(liveDownloads.keys)
                for (download in result.values) {
                    if (download.state == Download.STATE_COMPLETED &&
                        !downloadedArtworkRepository.hasCachedUsableArtwork(download.request.id)
                    ) {
                        scheduleDownloadedArtwork(download.request.id).join()
                    }
                }
            }
        }

        private fun hasActiveDownloads(): Boolean =
            downloadManagerLazy.isInitialized() &&
                liveDownloads.values.any { download ->
                    download.state == Download.STATE_DOWNLOADING ||
                        download.state == Download.STATE_RESTARTING
                }

        private fun ensureActiveProgressPoller() {
            val shouldRun = hasActiveDownloads()
            var jobToCancel: Job? = null
            var jobToStart: Job? = null
            synchronized(progressPollerLock) {
                if (shouldRun) {
                    if (progressPollerJob?.isActive != true) {
                        val job =
                            downloadScope.launch(start = CoroutineStart.LAZY) {
                                try {
                                    while (isActive && hasActiveDownloads()) {
                                        delay(DOWNLOAD_PROGRESS_REFRESH_INTERVAL_MS)
                                        if (!hasActiveDownloads()) break
                                        refreshActiveDownloadSnapshots()
                                    }
                                } finally {
                                    val runningJob = currentCoroutineContext()[Job]
                                    synchronized(progressPollerLock) {
                                        if (progressPollerJob === runningJob) {
                                            progressPollerJob = null
                                        }
                                    }
                                    if (downloadScope.isActive && hasActiveDownloads()) {
                                        ensureActiveProgressPoller()
                                    }
                                }
                            }
                        progressPollerJob = job
                        jobToStart = job
                    }
                } else {
                    jobToCancel = progressPollerJob
                    progressPollerJob = null
                }
            }
            jobToCancel?.cancel()
            jobToStart?.start()
        }

        private fun scheduleDownloadsSnapshotFlush(immediate: Boolean = false) {
            downloadsSnapshotDirty = true
            if (immediate && android.os.SystemClock.elapsedRealtime() - lastSnapshotEmitAtMs >= DOWNLOAD_UI_THROTTLE_MS) {
                downloadsSnapshotDirty = false
                lastSnapshotEmitAtMs = android.os.SystemClock.elapsedRealtime()
                downloads.value = HashMap(liveDownloads)
            } else {
                snapshotFlushTrigger.trySend(Unit)
            }
        }

        private fun Download.hasObservableChangeComparedTo(other: Download): Boolean =
            state != other.state ||
                stopReason != other.stopReason ||
                failureReason != other.failureReason ||
                bytesDownloaded != other.bytesDownloaded ||
                percentDownloaded != other.percentDownloaded ||
                contentLength != other.contentLength

        private fun refreshActiveDownloadSnapshots(activeManager: DownloadManager? = null) {
            val manager =
                activeManager
                    ?: if (downloadManagerLazy.isInitialized()) downloadManagerLazy.value else return
            val activeDownloads = manager.currentDownloads
            if (activeDownloads.isEmpty()) return
            var changed = false
            activeDownloads.forEach { download ->
                val snapshot = download.toProgressSnapshot()
                val previous = liveDownloads.put(download.request.id, snapshot)
                updateDownloadStateEntry(download.request.id, download.state)
                updateCompletedDownloadId(download.request.id, download.state == Download.STATE_COMPLETED)
                if (previous == null || previous.hasObservableChangeComparedTo(snapshot)) {
                    changed = true
                }
            }
            if (changed) {
                scheduleDownloadsSnapshotFlush(immediate = false)
            }
        }

        private fun invalidateResolvedStream(mediaId: String, failure: IOException? = null) {
            val rejected = generateSequence<Throwable>(failure) { it.cause }
                .filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>()
                .firstOrNull { it.responseCode == 403 }
            // Vibra: remember the rejected token binding, but leave the shared session
            // alone; the download's own REFRESHED stage renews just this video's token.
            rejected?.let { resolveAudioStream.reportRejectedStream(it.dataSpec.uri.toString()) }
            resolveAudioStream.invalidate(mediaId, StreamPurpose.DOWNLOAD)
        }

        private fun resetDownloadContent(mediaId: String) {
            downloadCache.removeResource(mediaId)
            val mutations =
                ContentMetadataMutations()
                    .remove(DOWNLOAD_FORMAT_ID_METADATA_KEY)
                    .remove(DOWNLOAD_CONTENT_LENGTH_METADATA_KEY)
                    .remove(DOWNLOAD_REPRESENTATION_METADATA_KEY)
            ContentMetadataMutations.setContentLength(mutations, C.LENGTH_UNSET.toLong())
            ContentMetadataMutations.setRedirectedUri(mutations, null)
            downloadCache.applyContentMetadataMutations(mediaId, mutations)
            playbackCacheReuseIds.remove(mediaId)
            persistedMetadata.remove(mediaId)
            // Vibra: drop queued metadata from a failed/reset source so it cannot flush after recovery.
            pendingMetadataWrites.remove(mediaId)
        }

        private fun resolveDownloadDataSpec(dataSpec: DataSpec): DataSpec {
            val mediaId = dataSpec.key ?: throw IOException("Download has no media id")
            val plan = recoveryPlans[mediaId]
            var ytRequest: AudioStreamRequest? = null
            val resolved =
                try {
                    val dbSong by lazy(LazyThreadSafetyMode.NONE) {
                        runCatching { database.getSongByIdBlocking(mediaId) }.getOrNull()
                    }
                    // Vibra: route eligible downloads through active external modules before YouTube,
                    // keeping representation validation and FormatEntity persistence unified.
                    resolveDownloadStreamWithPlan(
                        plan = plan,
                        hasActiveExternalSources = externalSourceRouter.hasActiveAudioSources(),
                        allowYouTubeFallback = externalSourceRouter.isYouTubeEnabled(),
                        routeExternal = { skipIds ->
                            val song = dbSong ?: return@resolveDownloadStreamWithPlan null
                            val query =
                                app.vibra.modules.core.ExternalTrackQuery(
                                    title = song.song.title,
                                    artists = song.artists.map { it.name },
                                    album = song.album?.title,
                                    durationMs = song.song.duration.takeIf { it > 0 }?.times(1000L),
                                    videoId = mediaId,
                                )
                            kotlinx.coroutines.runBlocking(Dispatchers.IO) {
                                externalSourceRouter.routeDownload(query, skipIds = skipIds)
                            }
                        },
                        mapExternalStream = { stream ->
                            val song = dbSong
                            stream.toResolvedDownloadStream(
                                title = song?.song?.title,
                                durationSeconds = song?.song?.duration?.takeIf { it > 0 },
                                thumbnailUrl = song?.song?.thumbnailUrl,
                            )
                        },
                        resolveYouTubeDirect = {
                            val request = createDownloadStreamRequest(mediaId).also { ytRequest = it }
                            resolveAudioStream.resolveBlocking(request.copy(allowCatalogReplacement = false))
                        },
                        resolveYouTubeFallback = { stage ->
                            val request = createDownloadStreamRequest(mediaId).also { ytRequest = it }
                            kotlinx.coroutines.runBlocking(Dispatchers.IO) {
                                downloadFallback.resolve(request, stage)
                            }
                        },
                    )
                } catch (exception: IOException) {
                    throw exception
                } catch (exception: YTPlayerUtils.BotDetectionPlaybackException) {
                    throw IOException("Download stream token resolution failed", exception)
                } catch (exception: YTPlayerUtils.BadStreamPlayerResponseException) {
                    throw IOException("Download stream response was invalid", exception)
                } catch (exception: kotlinx.coroutines.TimeoutCancellationException) {
                    throw IOException("Download source timed out", exception)
                } catch (exception: CancellationException) {
                    throw exception
                } catch (exception: InterruptedException) {
                    throw exception
                } catch (exception: Exception) {
                    throw IOException("Download source unavailable", exception)
                }
            val metadata = downloadCache.getContentMetadata(mediaId)
            val previousLength =
                metadata.get(DOWNLOAD_CONTENT_LENGTH_METADATA_KEY, -1L)
                    .takeIf { it > 0L }
                    ?: ContentMetadata.getContentLength(metadata)
            val formatChanged =
                ytRequest?.pinnedFormatId != null && resolved.formatId > 0 &&
                    ytRequest?.pinnedFormatId != resolved.formatId
            val lengthChanged =
                previousLength > 0L && resolved.contentLength > 0L &&
                    previousLength != resolved.contentLength
            val signature = downloadRepresentationSignature(resolved)
            val previousSignature = metadata.get(DOWNLOAD_REPRESENTATION_METADATA_KEY, "")
            val representationChanged = downloadCache.getCachedSpans(mediaId).isNotEmpty() && previousSignature != signature
            if (formatChanged || lengthChanged || representationChanged) {
                throw DownloadContentChangedException()
            }
            val mutations = ContentMetadataMutations().set(DOWNLOAD_REPRESENTATION_METADATA_KEY, signature)
            if (resolved.formatId > 0) {
                mutations.set(DOWNLOAD_FORMAT_ID_METADATA_KEY, resolved.formatId.toLong())
            } else {
                mutations.remove(DOWNLOAD_FORMAT_ID_METADATA_KEY)
            }
            if (resolved.contentLength > 0L) {
                mutations.set(DOWNLOAD_CONTENT_LENGTH_METADATA_KEY, resolved.contentLength)
            } else {
                mutations.remove(DOWNLOAD_CONTENT_LENGTH_METADATA_KEY)
            }
            downloadCache.applyContentMetadataMutations(mediaId, mutations)
            persistPlaybackMetadata(mediaId, resolved)
            return dataSpec.withResolvedStream(resolved)
        }

        private fun Download.toProgressSnapshot(): Download {
            val progressSnapshot =
                DownloadProgress().apply {
                    bytesDownloaded = this@toProgressSnapshot.bytesDownloaded
                    percentDownloaded = this@toProgressSnapshot.percentDownloaded
                }
            return Download(
                request,
                state,
                startTimeMs,
                updateTimeMs,
                contentLength,
                stopReason,
                failureReason,
                progressSnapshot,
            )
        }

        fun getDownload(songId: String): Flow<Download?> =
            downloads
                .map { it[songId] }
                .distinctUntilChanged { old, new ->
                    old === new || (old != null && new != null && !old.hasObservableChangeComparedTo(new))
                }

        private fun resolveDownloadAudioQuality(lowDataModeActive: Boolean): AudioQuality =
            if (lowDataModeActive) AudioQuality.LOW else audioQuality

        private fun createDownloadStreamRequest(mediaId: String): AudioStreamRequest {
            val lowDataModeActive = context.isLowDataModeActive()
            val hasCachedContent = downloadCache.getCachedSpans(mediaId).isNotEmpty()
            val requiresSongMetadata = database.getSongByIdBlocking(mediaId) == null
            val pinnedFormatId =
                downloadCache
                    .getContentMetadata(mediaId)
                    .get(DOWNLOAD_FORMAT_ID_METADATA_KEY, -1L)
                    .takeIf { it > 0L }
                    ?.toInt()
                    ?: if (hasCachedContent) {
                        database.getFormatByIdBlocking(mediaId)?.itag?.takeIf { it > 0 }
                    } else {
                        null
                    }
            return AudioStreamRequest(
                mediaId = mediaId,
                quality = resolveDownloadAudioQuality(lowDataModeActive),
                networkMetered = lowDataModeActive,
                purpose = StreamPurpose.DOWNLOAD,
                authState = YouTube.currentPlaybackAuthState(),
                pinnedFormatId = pinnedFormatId,
                requiresSongMetadata = requiresSongMetadata,
            )
        }

        private fun updateNextDownloadPreload(downloadManager: DownloadManager) {
            val currentDownloads = downloadManager.currentDownloads
            val activeDownloadCount =
                currentDownloads.count { download ->
                    download.state == Download.STATE_DOWNLOADING ||
                        download.state == Download.STATE_RESTARTING
                }
            val queuedDownloadCount =
                currentDownloads.count { download ->
                    download.state == Download.STATE_QUEUED
                }
            // During bulk playlist downloads, avoid launching an extra speculative stream resolution
            // in parallel with active downloads to prevent CPU/modem heat and BotGuard contention.
            // Vibra: skip speculative YouTube preload when external audio modules are active or YouTube is disabled.
            val nextTargetId =
                if (
                    !externalSourceRouter.hasActiveAudioSources() &&
                    externalSourceRouter.isYouTubeEnabled() &&
                    activeDownloadCount >= MAX_PARALLEL_DOWNLOADS &&
                    queuedDownloadCount in 1 until BULK_DOWNLOAD_THRESHOLD
                ) {
                    currentDownloads
                        .firstOrNull { download -> download.state == Download.STATE_QUEUED }
                        ?.request
                        ?.id
                } else {
                    null
                }
            val jobs =
                synchronized(downloadPreloadLock) {
                    if (downloadPreloadTargetId == nextTargetId) return

                    val previousJob = downloadPreloadJob
                    val nextJob =
                        nextTargetId?.let { mediaId ->
                            downloadScope.launch(start = CoroutineStart.LAZY) {
                                try {
                                    val request = createDownloadStreamRequest(mediaId)
                                    if (resolveAudioStream.peek(request) == null) {
                                        resolveAudioStream.preload(request)
                                    }
                                } catch (exception: CancellationException) {
                                    throw exception
                                } catch (exception: Exception) {
                                    Timber.w(exception, "Failed to preload queued download stream for %s", mediaId)
                                } finally {
                                    val runningJob = currentCoroutineContext()[Job]
                                    synchronized(downloadPreloadLock) {
                                        if (downloadPreloadJob === runningJob) {
                                            downloadPreloadJob = null
                                        }
                                    }
                                }
                            }
                        }

                    downloadPreloadTargetId = nextTargetId
                    downloadPreloadJob = nextJob
                    previousJob to nextJob
                }
            jobs.first?.cancel()
            jobs.second?.start()
        }

        private fun persistPlaybackMetadata(
            mediaId: String,
            resolved: ResolvedAudioStream,
        ) {
            val signature = resolved.downloadMetadataSignature()
            if (persistedMetadata.put(mediaId, signature) == signature) return
            pendingMetadataWrites[mediaId] = PendingMetadataWrite(mediaId, resolved, signature)
            metadataFlushTrigger.trySend(Unit)
        }

        private suspend fun flushPendingMetadataWrites() {
            while (pendingMetadataWrites.isNotEmpty()) {
                val batch = ArrayList<PendingMetadataWrite>(METADATA_TRANSACTION_BATCH_SIZE)
                val iterator = pendingMetadataWrites.entries.iterator()
                while (iterator.hasNext() && batch.size < METADATA_TRANSACTION_BATCH_SIZE) {
                    val entry = iterator.next()
                    if (pendingMetadataWrites.remove(entry.key, entry.value)) {
                        batch += entry.value
                    }
                }
                if (batch.isEmpty()) break
                try {
                    // Defer remote queue metadata enrichment while a bulk download is actively running.
                    val isBulkActive = downloadManager.currentDownloads.size >= BULK_DOWNLOAD_THRESHOLD
                    if (!isBulkActive) {
                        restoreDownloadMetadata(batch.map { it.mediaId })
                    }
                    database.withTransaction {
                        val now = LocalDateTime.now()
                        for (item in batch) {
                            val mediaId = item.mediaId
                            val resolved = item.resolved
                            val download = liveDownloads[mediaId] ?: downloads.value[mediaId]
                            if (download == null || download.state == Download.STATE_REMOVING) continue
                            val existingFormat = getFormatByIdBlocking(mediaId)
                            val observedLength =
                                download.contentLength.takeIf { it > 0L }
                                    ?: download.bytesDownloaded.takeIf { download.state == Download.STATE_COMPLETED && it > 0L }
                                    ?: 0L
                            upsert(
                                resolveDownloadFormatEntity(
                                    mediaId = mediaId,
                                    resolved = resolved,
                                    existingFormat = existingFormat,
                                    observedContentLength = observedLength,
                                ),
                            )

                            val existing = getSongByIdBlocking(mediaId)?.song
                            val resolvedThumbnailUrl = resolved.thumbnailUrl?.takeIf { it.isNotBlank() }
                            val updatedSong =
                                if (existing != null) {
                                    existing.copy(
                                        duration =
                                            resolved.durationSeconds?.takeIf { existing.duration <= 0 && it > 0 }
                                                ?: existing.duration,
                                        thumbnailUrl = existing.thumbnailUrl?.takeIf { it.isNotBlank() } ?: resolvedThumbnailUrl,
                                        dateDownload = existing.dateDownload ?: now,
                                    )
                                } else {
                                    SongEntity(
                                        id = mediaId,
                                        title = resolved.title ?: mediaId,
                                        duration = resolved.durationSeconds ?: 0,
                                        thumbnailUrl = resolvedThumbnailUrl,
                                        dateDownload = now,
                                    )
                                }

                            upsert(updatedSong)
                        }
                    }
                } catch (exception: CancellationException) {
                    batch.forEach { persistedMetadata.remove(it.mediaId, it.signature) }
                    throw exception
                } catch (exception: Exception) {
                    batch.forEach { persistedMetadata.remove(it.mediaId, it.signature) }
                    Timber.w(exception, "Failed to persist batched download metadata (%d items)", batch.size)
                }
            }
        }

        private suspend fun restoreDownloadMetadata(mediaIds: Collection<String>) {
            for (batch in mediaIds.chunked(DOWNLOAD_METADATA_BATCH_SIZE)) {
                val songs = database.getSongsByIds(batch).associateBy { it.id }
                val missingIds =
                    batch.filter { mediaId ->
                        val download = downloads.value[mediaId]
                        val song = songs[mediaId]
                        download != null && download.state != Download.STATE_REMOVING &&
                            song?.song?.isLocal != true &&
                            (song == null || song.artists.none { it.name.isNotBlank() })
                    }
                if (missingIds.isEmpty()) continue

                val metadata =
                    runCatching { YouTube.queue(missingIds).getOrThrow() }
                        .onFailure { if (it is CancellationException) throw it }
                        .getOrNull()
                        ?: continue
                currentCoroutineContext().ensureActive()
                database.withTransaction {
                    for (item in metadata) {
                        if (item.id !in missingIds) continue
                        val download = downloads.value[item.id]
                        if (download == null || download.state == Download.STATE_REMOVING) continue
                        insert(item.toMediaMetadata())
                    }
                }
            }
        }

        private fun ResolvedAudioStream.downloadMetadataSignature(): DownloadMetadataSignature =
            DownloadMetadataSignature(
                formatId = formatId,
                mimeType = mimeType,
                codecs = codecs,
                bitrate = bitrate,
                sampleRate = sampleRate,
                contentLength = contentLength,
                title = title,
                durationSeconds = durationSeconds,
                thumbnailUrl = thumbnailUrl,
            )

        private fun DataSpec.withResolvedStream(resolved: ResolvedAudioStream): DataSpec =
            buildUpon()
                .setUri(resolved.url.toUri())
                .setHttpRequestHeaders(httpRequestHeaders + resolved.requestHeaders)
                .apply {
                    val remainingLength = resolved.contentLength - position
                    if (resolved.contentLength > 0L && remainingLength > 0L) {
                        setLength(
                            if (length == C.LENGTH_UNSET.toLong()) remainingLength else minOf(length, remainingLength),
                        )
                    }
                }
                .build()

        private fun scheduleDownloadedArtwork(
            mediaId: String,
            knownSourceUrls: Collection<String?> = emptyList(),
        ): Job =
            synchronized(artworkJobs) {
                val currentJob = artworkJobs[mediaId]
                if (currentJob?.isActive == true && knownSourceUrls.isEmpty()) return@synchronized currentJob
                currentJob?.cancel()

                val job =
                    downloadScope.launch(start = CoroutineStart.LAZY) {
                        try {
                            artworkSemaphore.withPermit {
                                // Yield briefly during active bulk downloads so audio transfers & UI stay smooth.
                                if (downloadManagerLazy.isInitialized() && downloadManager.currentDownloads.size >= BULK_DOWNLOAD_THRESHOLD) {
                                    delay(BULK_ARTWORK_PACING_MS)
                                }
                                val databaseThumbnailUrl = database.getSongById(mediaId)?.song?.thumbnailUrl
                                downloadedArtworkRepository.cache(
                                    mediaId = mediaId,
                                    sourceUrls = knownSourceUrls + databaseThumbnailUrl,
                                )
                            }
                        } catch (exception: CancellationException) {
                            throw exception
                        } catch (exception: Exception) {
                            Timber.w(exception, "Failed to cache downloaded artwork")
                        } finally {
                            val runningJob = currentCoroutineContext()[Job]
                            synchronized(artworkJobs) {
                                if (artworkJobs[mediaId] === runningJob) {
                                    artworkJobs.remove(mediaId)
                                }
                            }
                        }
                    }
                artworkJobs[mediaId] = job
                job.start()
                job
            }

        private fun cancelDownloadedArtworkJob(mediaId: String) {
            synchronized(artworkJobs) {
                artworkJobs.remove(mediaId)?.cancel()
            }
        }

        private data class DownloadMetadataSignature(
            val formatId: Int,
            val mimeType: String,
            val codecs: String,
            val bitrate: Int,
            val sampleRate: Int?,
            val contentLength: Long,
            val title: String?,
            val durationSeconds: Int?,
            val thumbnailUrl: String?,
        )

        private class InvalidatingDataSource(
            private val upstream: DataSource,
            private val onFailure: (String, IOException) -> Unit,
        ) : DataSource {
            private var mediaId: String? = null
            private var invalidated = false
            private var bytesRemaining = C.LENGTH_UNSET.toLong()

            override fun addTransferListener(transferListener: TransferListener) {
                upstream.addTransferListener(transferListener)
            }

            override fun open(dataSpec: DataSpec): Long {
                mediaId = dataSpec.key
                invalidated = false
                return try {
                    upstream.open(dataSpec).also { bytesRemaining = it }
                } catch (exception: IOException) {
                    invalidateOnce(exception)
                    throw exception
                }
            }

            override fun read(
                buffer: ByteArray,
                offset: Int,
                length: Int,
            ): Int =
                try {
                    val bytesRead = upstream.read(buffer, offset, length)
                    if (bytesRead == C.RESULT_END_OF_INPUT && bytesRemaining > 0L) {
                        throw EOFException("Download stream ended before the requested range was complete")
                    }
                    if (bytesRead > 0 && bytesRemaining != C.LENGTH_UNSET.toLong()) {
                        bytesRemaining -= bytesRead
                    }
                    bytesRead
                } catch (exception: IOException) {
                    invalidateOnce(exception)
                    throw exception
                }

            override fun getUri(): Uri? = upstream.uri

            override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

            override fun close() {
                try {
                    upstream.close()
                } catch (exception: IOException) {
                    invalidateOnce(exception)
                    throw exception
                } finally {
                    mediaId = null
                    bytesRemaining = C.LENGTH_UNSET.toLong()
                }
            }

            private fun invalidateOnce(failure: IOException) {
                if (invalidated) return
                invalidated = true
                mediaId?.let { onFailure(it, failure) }
            }
        }

        private class CompletePlaybackCacheDataSource(
            private val downloadCache: Cache,
            private val playerCache: Cache,
            private val playbackCacheDataSourceFactory: DataSource.Factory,
            private val networkDataSourceFactory: DataSource.Factory,
            private val playbackCacheReuseIds: MutableSet<String>,
            private val canReusePlaybackCache: (String) -> Boolean,
        ) : DataSource {
            private val transferListeners = mutableListOf<TransferListener>()
            private var delegate: DataSource? = null

            override fun addTransferListener(transferListener: TransferListener) {
                transferListeners += transferListener
                delegate?.addTransferListener(transferListener)
            }

            override fun open(dataSpec: DataSpec): Long {
                val mediaId = dataSpec.key
                val selectedFactory =
                    if (mediaId != null && canReusePlaybackCache(mediaId) && shouldUsePlaybackCache(mediaId)) {
                        playbackCacheDataSourceFactory
                    } else {
                        networkDataSourceFactory
                    }
                return selectedFactory
                    .createDataSource()
                    .also { selected ->
                        transferListeners.forEach(selected::addTransferListener)
                        delegate = selected
                    }.open(dataSpec)
            }

            override fun read(
                buffer: ByteArray,
                offset: Int,
                length: Int,
            ): Int = checkNotNull(delegate).read(buffer, offset, length)

            override fun getUri(): Uri? = delegate?.uri

            override fun getResponseHeaders(): Map<String, List<String>> = delegate?.responseHeaders ?: emptyMap()

            override fun close() {
                val selected = delegate
                delegate = null
                selected?.close()
            }

            private fun shouldUsePlaybackCache(mediaId: String): Boolean {
                if (mediaId in playbackCacheReuseIds) return true
                if (downloadCache.getCachedSpans(mediaId).isNotEmpty()) return false
                val contentLength =
                    ContentMetadata
                        .getContentLength(playerCache.getContentMetadata(mediaId))
                        .takeIf { it > 0L }
                        ?: return false
                if (!playerCache.isCached(mediaId, 0L, contentLength)) return false
                playbackCacheReuseIds += mediaId
                return true
            }
        }

        private fun Throwable?.sanitizedCauseChain(): String =
            generateSequence(this) { throwable -> throwable.cause }
                .take(MAX_LOGGED_CAUSE_DEPTH)
                .joinToString(separator = " <- ") { throwable ->
                    if (throwable is HttpDataSource.InvalidResponseCodeException) {
                        "${throwable.javaClass.simpleName}(HTTP ${throwable.responseCode})"
                    } else {
                        throwable.javaClass.simpleName.ifBlank { throwable.javaClass.name }
                    }
                }.ifBlank { "unknown" }

        companion object {
            private const val TAG = "DownloadUtil"
            private const val DOWNLOAD_FORMAT_ID_METADATA_KEY = "archivetune_download_format_id"
            private const val DOWNLOAD_REPRESENTATION_METADATA_KEY = "vibra_download_representation"
            private const val DOWNLOAD_CONTENT_LENGTH_METADATA_KEY = "archivetune_download_content_length"
            internal const val MAX_PARALLEL_DOWNLOADS = 2
            private const val DOWNLOAD_MIN_RETRY_COUNT = 10
            private const val MAX_IDLE_DOWNLOAD_CONNECTIONS = 6
            private const val MAX_DOWNLOAD_HTTP_REQUESTS = MAX_PARALLEL_DOWNLOADS
            private const val DOWNLOAD_READ_TIMEOUT_SECONDS = 30L
            private const val DOWNLOAD_PROGRESS_REFRESH_INTERVAL_MS = 1_000L
            internal const val DOWNLOAD_UI_THROTTLE_MS = 750L
            private const val METADATA_BATCH_WINDOW_MS = 600L
            private const val METADATA_TRANSACTION_BATCH_SIZE = 25
            private const val BULK_DOWNLOAD_THRESHOLD = 4
            private const val BULK_ARTWORK_PACING_MS = 250L
            private const val DOWNLOAD_METADATA_BATCH_SIZE = 100
            private const val DOWNLOAD_CONNECTION_KEEP_ALIVE_MINUTES = 5L
            private const val DOWNLOAD_WRITE_BUFFER_SIZE = 256 * 1024
            private const val MAX_LOGGED_CAUSE_DEPTH = 6
        }
    }
