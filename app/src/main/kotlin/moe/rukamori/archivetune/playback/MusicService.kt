/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

@file:Suppress("DEPRECATION")

package moe.rukamori.archivetune.playback
import app.vibra.playback.ProgressivePlayer
import app.vibra.playback.QueuePersistenceDisk
import app.vibra.playback.QueuePersistenceWriter
import app.vibra.playback.QueueContentV2


import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.database.SQLException
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaCodecList
import android.media.audiofx.AudioEffect
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.SystemClock
import android.os.Handler
import android.util.LruCache
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.getSystemService
import androidx.core.net.toUri
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Player.EVENT_POSITION_DISCONTINUITY
import androidx.media3.common.Player.EVENT_TIMELINE_CHANGED
import androidx.media3.common.Player.REPEAT_MODE_ALL
import androidx.media3.common.Player.REPEAT_MODE_OFF
import androidx.media3.common.Player.REPEAT_MODE_ONE
import androidx.media3.common.Player.STATE_IDLE
import androidx.media3.common.Timeline
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.analytics.PlaybackStats
import androidx.media3.exoplayer.analytics.PlaybackStatsListener
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import app.vibra.playback.PlaybackAttemptController
import app.vibra.playback.PlaybackAttemptPhase
import app.vibra.playback.PlaybackLoadErrorPolicy
import app.vibra.playback.PlaybackStage
import moe.rukamori.archivetune.db.entities.needsRemoteFetch
import kotlinx.coroutines.flow.collectLatest
import app.vibra.power.PowerSave
import app.vibra.power.PowerSaveLevel
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.MainActivity
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.BuildConfig
import moe.rukamori.archivetune.androidauto.AndroidAutoConfiguration
import moe.rukamori.archivetune.androidauto.AndroidAutoCustomAction
import moe.rukamori.archivetune.androidauto.AndroidAutoSettingsUseCases
import moe.rukamori.archivetune.cast.CastMediaItemResolver
import moe.rukamori.archivetune.cast.CastPlaybackRepository
import moe.rukamori.archivetune.cast.CastPlaybackRepositoryLocator
import moe.rukamori.archivetune.constants.AudioNormalizationKey
import moe.rukamori.archivetune.constants.AudioQuality
import moe.rukamori.archivetune.constants.AudioQualityKey
import moe.rukamori.archivetune.constants.AutoLoadMoreKey
import moe.rukamori.archivetune.constants.AutoStartOnBluetoothKey
import moe.rukamori.archivetune.constants.AutoDjEnabledKey
import moe.rukamori.archivetune.constants.AutoDjStyleKey
import moe.rukamori.archivetune.constants.CrossfadeDurationKey
import moe.rukamori.archivetune.constants.CrossfadeEnabledKey
import moe.rukamori.archivetune.constants.CrossfadeGaplessKey
import moe.rukamori.archivetune.constants.PlaybackFadeDurationKey
import moe.rukamori.archivetune.constants.PlaybackFadeEnabledKey
import moe.rukamori.archivetune.constants.TransitionSectionsKey
import moe.rukamori.archivetune.constants.DeviceMutePlaybackRecoveryVolumeKey
import moe.rukamori.archivetune.constants.EnableLastFMScrobblingKey
import moe.rukamori.archivetune.constants.EqualizerAutoHeadroomEnabledKey
import moe.rukamori.archivetune.constants.EqualizerBandLevelsMbKey
import moe.rukamori.archivetune.constants.EqualizerBassBoostEnabledKey
import moe.rukamori.archivetune.constants.EqualizerBassBoostStrengthKey
import moe.rukamori.archivetune.constants.EqualizerEnabledKey
import moe.rukamori.archivetune.constants.EqualizerOutputGainEnabledKey
import moe.rukamori.archivetune.constants.EqualizerOutputGainMbKey
import moe.rukamori.archivetune.constants.EqualizerSelectedProfileIdKey
import moe.rukamori.archivetune.constants.EqualizerVirtualizerEnabledKey
import moe.rukamori.archivetune.constants.EqualizerVirtualizerStrengthKey
import moe.rukamori.archivetune.constants.HISTORY_DURATION_DEFAULT
import moe.rukamori.archivetune.constants.HISTORY_DURATION_MAX
import moe.rukamori.archivetune.constants.HISTORY_DURATION_MIN
import moe.rukamori.archivetune.constants.HideExplicitKey
import moe.rukamori.archivetune.constants.HideVideoKey
import moe.rukamori.archivetune.constants.HistoryDuration
import moe.rukamori.archivetune.constants.LastFMSessionKey
import moe.rukamori.archivetune.constants.LastFMUseNowPlaying
import moe.rukamori.archivetune.constants.ListenBrainzEnabledKey
import moe.rukamori.archivetune.constants.ListenBrainzTokenKey
import moe.rukamori.archivetune.constants.MaxSongCacheSizeKey
import moe.rukamori.archivetune.constants.MediaSessionConstants.CommandToggleLike
import moe.rukamori.archivetune.constants.MediaSessionConstants.CommandToggleRepeatMode
import moe.rukamori.archivetune.constants.MediaSessionConstants.CommandToggleShuffle
import moe.rukamori.archivetune.constants.MediaSessionConstants.CommandToggleStartRadio
import moe.rukamori.archivetune.constants.PauseListenHistoryKey
import moe.rukamori.archivetune.constants.PauseOnDeviceMuteKey
import moe.rukamori.archivetune.constants.PlayVideoAsOfficialAudioKey
import moe.rukamori.archivetune.constants.PlayerArtworkVideoEnabledKey
import moe.rukamori.archivetune.constants.PlayerVolumeKey
import moe.rukamori.archivetune.constants.PreferLocalFilesForPlaybackKey
import moe.rukamori.archivetune.constants.RepeatModeKey
import moe.rukamori.archivetune.constants.ScrobbleDelayPercentKey
import moe.rukamori.archivetune.constants.ScrobbleDelaySecondsKey
import moe.rukamori.archivetune.constants.ScrobbleMinSongDurationKey
import moe.rukamori.archivetune.constants.ShowLyricsKey
import moe.rukamori.archivetune.constants.SkipSilenceKey
import moe.rukamori.archivetune.constants.SmartTrimmerKey
import moe.rukamori.archivetune.constants.StopMusicOnTaskClearKey
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.AlbumEntity
import moe.rukamori.archivetune.db.entities.ArtistEntity
import moe.rukamori.archivetune.db.entities.Event
import moe.rukamori.archivetune.db.entities.FormatEntity
import moe.rukamori.archivetune.db.entities.RelatedSongMap
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.db.entities.SongEntity
import moe.rukamori.archivetune.di.DownloadCache
import moe.rukamori.archivetune.di.PlayerCache
import moe.rukamori.archivetune.extensions.SilentHandler
import moe.rukamori.archivetune.extensions.collect
import moe.rukamori.archivetune.extensions.collectLatest
import moe.rukamori.archivetune.extensions.currentMetadata
import moe.rukamori.archivetune.extensions.directorySizeBytes
import moe.rukamori.archivetune.extensions.findNextMediaItemById
import moe.rukamori.archivetune.extensions.getQueueWindows
import moe.rukamori.archivetune.extensions.mediaItems
import moe.rukamori.archivetune.extensions.metadata
import moe.rukamori.archivetune.extensions.move
import moe.rukamori.archivetune.extensions.setOffloadEnabled
import moe.rukamori.archivetune.extensions.toContinuationQueue
import moe.rukamori.archivetune.extensions.toMediaItem
import moe.rukamori.archivetune.extensions.toPersistQueue
import moe.rukamori.archivetune.extensions.toQueue
import moe.rukamori.archivetune.extensions.togglePlayPause
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.classifyInnerTubeError
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import moe.rukamori.archivetune.innertube.models.response.PlayerResponse
import moe.rukamori.archivetune.lastfm.LastFM
import moe.rukamori.archivetune.lyrics.LyricsHelper
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.models.PersistPlayerState
import moe.rukamori.archivetune.models.PersistQueue
import moe.rukamori.archivetune.models.resolvedArtistLine
import moe.rukamori.archivetune.models.toMediaMetadata
import moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiException
import moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiFailureKind
import moe.rukamori.archivetune.playback.preload.NextStreamPreloader
import moe.rukamori.archivetune.playback.preload.ObservePlaybackPreloadConfigurationUseCase
import moe.rukamori.archivetune.playback.preload.PlaybackPreloadConfiguration
import moe.rukamori.archivetune.playback.queues.asUserQueued
import moe.rukamori.archivetune.playback.queues.isUserQueued
import moe.rukamori.archivetune.playback.queues.userQueueInsertion
import moe.rukamori.archivetune.playback.stream.AudioStreamRequest
import moe.rukamori.archivetune.playback.stream.PlaybackHttpClient
import moe.rukamori.archivetune.playback.stream.ResolveAudioStreamUseCase
import moe.rukamori.archivetune.playback.stream.ResolvedAudioStream
import moe.rukamori.archivetune.playback.stream.StreamPurpose
import moe.rukamori.archivetune.playback.queues.EmptyQueue
import moe.rukamori.archivetune.playback.queues.ListQueue
import moe.rukamori.archivetune.playback.queues.Queue
import moe.rukamori.archivetune.playback.queues.YouTubePlaylistShuffleQueue
import moe.rukamori.archivetune.playback.queues.YouTubeQueue
import moe.rukamori.archivetune.playback.queues.filterBlockedArtists
import moe.rukamori.archivetune.playback.queues.filterExplicit
import moe.rukamori.archivetune.playback.queues.filterVideo
import moe.rukamori.archivetune.playback.queues.hasBlockedArtist
import moe.rukamori.archivetune.scrobbling.LastFmServiceConfig
import moe.rukamori.archivetune.sponsorblock.SponsorBlockPlaybackController
import moe.rukamori.archivetune.storage.StorageFolderKind
import moe.rukamori.archivetune.storage.StorageLocationRepository
import moe.rukamori.archivetune.ui.screens.settings.ListenBrainzManager
import moe.rukamori.archivetune.utils.CoilBitmapLoader
import moe.rukamori.archivetune.utils.NetworkConnectivityObserver
import moe.rukamori.archivetune.utils.StreamClientUtils
import moe.rukamori.archivetune.utils.SyncUtils
import moe.rukamori.archivetune.utils.YTPlayerUtils
import moe.rukamori.archivetune.utils.dataStore
import moe.rukamori.archivetune.utils.enumPreference
import moe.rukamori.archivetune.utils.get
import moe.rukamori.archivetune.utils.isLocalMediaId
import moe.rukamori.archivetune.utils.isLowDataModeActive
import moe.rukamori.archivetune.utils.reportException
import moe.rukamori.archivetune.utils.retryWithoutPlaybackLoginContext
import okhttp3.OkHttpClient
import timber.log.Timber
import java.io.EOFException
import java.io.FileOutputStream
import java.io.IOException
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.io.Serializable
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.LocalDateTime
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class, UnstableApi::class)
@AndroidEntryPoint
class MusicService :
    MediaLibraryService(),
    Player.Listener,
    PlaybackStatsListener.Callback {

    @Inject
    lateinit var database: MusicDatabase

    @Inject
    lateinit var lyricsHelper: dagger.Lazy<LyricsHelper>

    @Inject
    lateinit var syncUtils: dagger.Lazy<SyncUtils>

    @Inject
    lateinit var mediaLibrarySessionCallback: MediaLibrarySessionCallback

    @Inject
    lateinit var androidAutoSettings: AndroidAutoSettingsUseCases

    // Vibra: in-process 10-band EQ DSP state holder (processors are owned per-deck below).
    @Inject
    lateinit var vibraEqualizerEngine: app.vibra.equalizer.VibraEqualizerEngine

    @Inject
    lateinit var resolveAudioStream: ResolveAudioStreamUseCase

    @Inject
    lateinit var observePlaybackPreloadConfiguration: ObservePlaybackPreloadConfigurationUseCase

    @Inject
    lateinit var nextStreamPreloader: dagger.Lazy<NextStreamPreloader>

    @Volatile
    private var nextStreamPreloaderCreated = false

    @Inject
    lateinit var sponsorBlockPlaybackController: SponsorBlockPlaybackController

    @Inject
    lateinit var spotifyLibraryRepository: dagger.Lazy<moe.rukamori.archivetune.spotify.SpotifyLibraryRepository>

    @Inject
    lateinit var officialAudioResolver: dagger.Lazy<OfficialAudioResolver>

    // Vibra: quality-prioritized local library matcher override store and active-match tracker.
    @Inject
    lateinit var localPlaybackOverrideStore: app.vibra.playback.LocalPlaybackOverrideStore

    @Inject
    lateinit var localPlaybackMatchTracker: app.vibra.playback.LocalPlaybackMatchTracker

    private var playVideoAsOfficialAudio = false
    private var officialAudioSubstitutionJob: Job? = null
    private var officialAudioSubstitutionPending = false
    // Vibra: bounded LRU mapping official audio mediaId -> original music video MediaItem for playback error fallback.
    private val officialAudioSources =
        object : LinkedHashMap<String, MediaItem>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MediaItem>?): Boolean =
                size > MAX_OFFICIAL_AUDIO_SOURCES
        }

    private var persistentQueueRestoreJob: Job? = null

    @Volatile
    private var shouldRestorePersistedQueueOnBind = false

    @Volatile
    private var isServiceDestroyed = false

    private data class NotificationSongState(
        val id: String,
        val liked: Boolean,
        val inLibrary: Boolean,
        val isLocal: Boolean,
    )

    private var playbackPreloadConfiguration: PlaybackPreloadConfiguration? = null

    private lateinit var audioManager: AudioManager
    private var audioFocusRequest: AudioFocusRequest? = null
    private val audioFocusState = AudioFocusStateMachine(MIN_AUDIO_FOCUS_VOLUME_FACTOR)
    private var pauseOnDeviceMuteEnabled = false
    private var deviceMutePlaybackRecoveryVolumePercent = 0
    private var wasAutoPausedByDeviceMute = false
    private var muteRecoveryObserver: ContentObserver? = null
    private var lastDeviceMutePlaybackNoticeAtElapsedMs = 0L
    private var autoStartOnBluetoothEnabled = false
    private var bluetoothReceiverRegistered = false
    private var audioDeviceCallbackRegistered = false
    private var audioRouteRecoveryJob: Job? = null
    private var audiblePlaybackRecoveryJob: Job? = null
    private var lastActiveAudioDevice: moe.rukamori.archivetune.models.ActiveOutputDevice? = null
    private var pendingNetworkRecoverySnapshot: PlaybackRecoverySnapshot? = null
    private lateinit var audioOutputResolver: AudioOutputResolver

    val activeAudioDevice get() = audioOutputResolver.activeAudioDevice

    fun refreshActiveDevice() = audioOutputResolver.refresh()

    private val audioDeviceCallback =
        object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<AudioDeviceInfo>) {
                if (addedDevices.any { it.isSink }) onAudioOutputDeviceChanged()
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<AudioDeviceInfo>) {
                if (removedDevices.any { it.isSink }) onAudioOutputDeviceChanged()
            }
        }

    private var scopeJob = SupervisorJob()
    private var scope = CoroutineScope(Dispatchers.Main + scopeJob)
    private var ioScope = CoroutineScope(Dispatchers.IO + scopeJob)
    private val binder = MusicBinder(this)
    private var boundClientCount = 0
    private val hasBoundClients: Boolean
        get() = boundClientCount > 0
    private var isPlaybackServiceStarted = false
    private var idleStopJob: Job? = null
    private var stopAfterSaveJob: Job? = null
    private lateinit var mediaNotificationProvider: ArchiveTuneMediaNotificationProvider

    private lateinit var connectivityManager: ConnectivityManager
    lateinit var connectivityObserver: NetworkConnectivityObserver
    val waitingForNetworkConnection = MutableStateFlow(false)
    private val isNetworkConnected = MutableStateFlow(false)

    private val audioQuality by enumPreference(
        this,
        AudioQualityKey,
        moe.rukamori.archivetune.constants.AudioQuality.AUTO,
    )
    private val remotePlaybackTrackingUrlCache = ConcurrentHashMap<String, String>()
    private val cacheBypassMediaIds = ConcurrentHashMap.newKeySet<String>()
    private val castMimeTypeCache = LruCache<String, String>(128)
    private val mediaOkHttpClient: OkHttpClient by lazy {
        // Vibra: share baseClient & ConnectionPool with PlaybackFallbackResolver.probeHttpClient
        // so ExoPlayer reuses the already-warmed TLS/HTTP2 socket to googlevideo.com.
        moe.rukamori.archivetune.playback.stream.SharedPlaybackMediaHttp.baseClient
            .newBuilder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .addInterceptor { chain ->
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
                chain.proceed(
                    requestBuilder.build(),
                )
            }.addNetworkInterceptor { chain ->
                var request = chain.request()
                val relay = app.vibra.playback.PublicStreamRepository.INSTANCES.firstOrNull {
                    it.accepts(chain.call().request().url)
                }
                if (relay != null) {
                    if (!relay.accepts(request.url)) throw IOException("Unsupported playback redirect")
                    request = request.newBuilder().removeHeader("Cookie").removeHeader("Authorization")
                        .removeHeader("X-Goog-Visitor-Id").build()
                }
                val response = chain.proceed(request)
                if (response.code == 403 &&
                    (request.url.host == "googlevideo.com" || request.url.host.endsWith(".googlevideo.com"))
                ) {
                    Timber.tag("YoutubeiResolver").w(
                        "Media HTTP 403 tokenPresent=%s nPresent=%s nError=%s userAgentPresent=%s " +
                            "rangePresent=%s redirected=%s routeProxy=%s",
                        !request.url.queryParameter("pot").isNullOrBlank(),
                        !request.url.queryParameter("n").isNullOrBlank(),
                        request.url.queryParameter("n")?.startsWith("enhanced_except_") == true,
                        !request.header("User-Agent").isNullOrBlank(),
                        request.header("Range") != null,
                        request.url.host != chain.call().request().url.host,
                        chain.connection()?.route()?.proxy?.type()?.name ?: "UNKNOWN",
                    )
                }
                response
            }.build()
    }
    private val playbackHttpClient: PlaybackHttpClient by lazy {
        PlaybackHttpClient(
            context = this,
            baseClient = mediaOkHttpClient,
            connectionPool = { moe.rukamori.archivetune.playback.stream.SharedPlaybackMediaHttp.connectionPool },
            onSharedConfigurationChanged = moe.rukamori.archivetune.playback.stream.SharedPlaybackMediaHttp::onConfigurationChanged,
            onSharedEvictAll = moe.rukamori.archivetune.playback.stream.SharedPlaybackMediaHttp::evictAll,
        )
    }

    private var currentQueue: Queue = EmptyQueue

    // Vibra: only the newest playQueue may touch the player; see playQueue.
    private var queueLoadJob: Job? = null
    private var queueLoadGeneration = 0
    private var nextPageJob: Job? = null
    private var shuffleExpandJob: Job? = null
    var queueTitle: String? = null
    private var blockedArtistIds: Set<String> = emptySet()
    private var hideMusicVideos = false

    @Volatile private var autoLoadMoreCached = true
    @Volatile private var hideExplicitCached = false
    @Volatile private var hideVideoCached = false
    // Vibra: independent player artwork video toggle & local library playback preference.
    @Volatile private var playerArtworkVideoEnabledCached = true
    @Volatile private var preferLocalFilesCached = false
    private var transitionSaveQueueJob: Job? = null
    private var pendingWidgetCommandJob: Job? = null
    private var infiniteQueueJob: Job? = null
    private var infiniteQueueGeneration = 0L
    private val persistentStateLock = Any()
    private val persistentSaveGeneration = AtomicLong(0L)

    @Volatile
    private var isRestoringPersistentState = false

    @Volatile
    private var isHydratingRestoredQueue = false
    private val restoredQueueHydrationGeneration = AtomicLong(0L)

    @Volatile
    private var suppressAutoPlayback = false

    private val toggleLikeMutex = Mutex()

    @Volatile
    private var lastLoginRecoveryPrompt: Pair<String, Long>? = null
    // Vibra: only this coordinator publishes errors to the presentation layer.
    @Inject lateinit var playbackAttempts: PlaybackAttemptController
    // Vibra: personalization engine; every use is behind algo.active.
    @Inject lateinit var algo: app.vibra.algo.AlgoEngine
    private var algoAudioAnalysisJob: Job? = null
    private var algoLastLocalUri: Uri? = null
    // Vibra: external module/addon source router (Mochy + BitChord).
    @Inject lateinit var externalSourceRouter: app.vibra.modules.core.ExternalSourceRouter
    // Vibra: global persistent metadata enrichment registry (single source of truth for HD covers).
    @Inject lateinit var metadataEnrichmentRegistry: app.vibra.metadata.MetadataEnrichmentRegistry
    // Vibra: lazy on-demand playback resolver for hybrid album tracks (`hybridtrk:`).
    @Inject lateinit var hybridTrackPlaybackResolver: dagger.Lazy<app.vibra.hybrid.HybridTrackPlaybackResolver>
    // Vibra: persistent podcast episode resume position store (DataStore-backed, zero Room bump).
    @Inject lateinit var podcastProgressStore: dagger.Lazy<moe.rukamori.archivetune.podcast.PodcastProgressStore>
    private var podcastProgressTickerJob: Job? = null
    private var lastTrackedPodcastId: String? = null
    private var lastTrackedPodcastPositionMs: Long = 0L
    private var lastTrackedPodcastDurationMs: Long = 0L
    private var playbackErrorRecoveryJob: Job? = null
    private var nextHistorySessionToken = 0L
    private var currentHistorySessionToken = 0L
    private var currentHistoryMediaId: String? = null
    private var currentHistoryAccumulatedPlayMs = 0L
    private var currentHistoryStartedAtElapsedMs: Long? = null
    private var currentHistoryEventId: Long? = null
    private var currentHistoryRemoteRegistered = false
    private var currentHistoryImmediateAttempted = false
    private var currentHistorySessionQueued = false
    private var historyThresholdJob: Job? = null
    private val pendingHistoryFinalizations = mutableMapOf<String, MutableList<PendingHistoryFinalization>>()
    private val historyRecordingJobs = ConcurrentHashMap<Long, kotlinx.coroutines.Deferred<ImmediateHistoryResult>>()

    val currentMediaMetadata = MutableStateFlow<moe.rukamori.archivetune.models.MediaMetadata?>(null)
    val queueRestoreCompleted = MutableStateFlow(false)
    val infiniteQueueLoading = MutableStateFlow(false)
    // Vibra: observable error state for user-initiated queue loads that fail or return empty.
    val queueLoadError = MutableStateFlow<app.vibra.playback.QueueLoadError?>(null)
    private var lastQueueLoadErrorToastAtElapsedMs: Long = 0L
    private val playerInitialized = MutableStateFlow(false)
    private val currentSong =
        currentMediaMetadata
            .flatMapLatest { mediaMetadata ->
                database.song(mediaMetadata?.id)
            }.flowOn(Dispatchers.IO)
            .stateIn(scope, SharingStarted.Lazily, null)
    private val currentFormat =
        currentMediaMetadata
            .flatMapLatest { mediaMetadata ->
                database.format(mediaMetadata?.id)
            }.flowOn(Dispatchers.IO)

    private val normalizeFactor = MutableStateFlow(1f)
    private val audioNormalizationFactorCache = ConcurrentHashMap<String, Float>()
    private var audioNormalizationEnabled = true
    var playerVolume = MutableStateFlow(1f)
    private val audioFocusVolumeFactor = MutableStateFlow(1f)
    private var effectiveVolumeRampJob: Job? = null
    private var nextStreamPreloadScheduleJob: Job? = null
    // Vibra: reactive best-cover observer for official widgets (SongCovers + MetadataEnrichmentRegistry).
    private var widgetBestCoverJob: Job? = null
    private var widgetObservedKey: String? = null
    private val playbackRecoveryBackoff = app.vibra.playback.PlaybackRecoveryBackoff()
    val isFadingOutPlayback = MutableStateFlow(false)
    private val playbackFadeSignal = MutableStateFlow(0L)
    @Volatile private var playbackFadeEnabled = true
    @Volatile private var playbackFadeDurationMs = app.vibra.playback.AudioMicroFadeController.PLAYBACK_FADE_DURATION_MS
    private val microFadeController by lazy {
        app.vibra.playback.AudioMicroFadeController(
            scope = scope,
            onPhaseChanged = { phase ->
                isFadingOutPlayback.value =
                    phase == app.vibra.playback.AudioFadePhase.FADING_OUT_TO_PAUSE ||
                        phase == app.vibra.playback.AudioFadePhase.FADING_OUT_TO_STOP
            },
        )
    }
    private val externalUpgradeSession = app.vibra.playback.ExternalUpgradeSessionTracker()
    private val externalUpgradeScopes =
        app.vibra.playback.ExternalUpgradeScopeRegistry(
            dispatcher = Dispatchers.IO,
            exceptionHandler = app.vibra.diagnostics.VibraHealthLogger.exceptionHandler("ExternalUpgradeScope"),
        )
    private var downloadedUpgradeCheckJob: Job? = null
    private var qualityHotSwapJob: Job? = null
    // Vibra: serialize local/native quality refreshes on the Main thread to satisfy Media3 single-thread contract.
    private var activePlaybackQualityRefreshJob: Job? = null
    @Volatile private var upgradeDownloadedQualityOnWifi = true
    @Volatile private var lastDecodedMediaId: String? = null
    @Volatile private var lastDecodedBitDepth: Int? = null
    @Volatile private var lastDecodedSampleRateHz: Int? = null
    @Volatile private var lastDecodedBitrateBps: Int? = null
    private val _activePlaybackQuality = MutableStateFlow<app.vibra.playback.ActivePlaybackQualityState?>(null)
    val activePlaybackQuality: StateFlow<app.vibra.playback.ActivePlaybackQualityState?> = _activePlaybackQuality.asStateFlow()
    private var crossfadeEnabled = false
    @Volatile private var autoDjEnabled = false
    @Volatile private var autoDjStyle: app.vibra.dj.AutoDjStyle = app.vibra.dj.AutoDjStyle.DEFAULT
    // Vibra: P3 local Auto DJ listening-preference store (dedicated filesDir file, never touches settings DataStore).
    private val djPreferenceStore by lazy { app.vibra.dj.DjPreferenceStore(applicationContext, ioScope) }
    private data class PendingDjOutcome(
        val incomingMediaId: String,
        val handoverPositionMs: Long,
        val observation: app.vibra.dj.DjTransitionObservation,
    )
    private var activeDjObservation: app.vibra.dj.DjTransitionObservation? = null
    private var pendingDjOutcome: PendingDjOutcome? = null
    private var userSkipSilenceEnabled = false
    private val transitionsEnabled: Boolean
        get() = crossfadeEnabled || autoDjEnabled
    private val djTransitionBus = app.vibra.dj.dsp.SharedTransitionBus()
    private val deckDspProcessors =
        arrayOf(
            app.vibra.dj.dsp.DjDeckDspProcessor(deckIndex = 0, bus = djTransitionBus),
            app.vibra.dj.dsp.DjDeckDspProcessor(deckIndex = 1, bus = djTransitionBus),
        )
    // Vibra: per-deck in-process 10-band EQ DSP processors (placed after DjDeckDspProcessor).
    private val deckEqProcessors by lazy {
        arrayOf(
            app.vibra.equalizer.dsp.VibraEqualizerAudioProcessor(vibraEqualizerEngine),
            app.vibra.equalizer.dsp.VibraEqualizerAudioProcessor(vibraEqualizerEngine),
        )
    }
    private var djWindowDecoder: app.vibra.dj.AudioWindowDecoder? = null
    private var djCachePreWarmer: app.vibra.dj.CachePreWarmer? = null
    private var crossfadeDurationMs = 0L
    private var crossfadeGapless = false
    private var enabledTransitionSections: Set<app.vibra.dj.TransitionSection> =
        app.vibra.dj.TransitionSectionPolicy.DEFAULT_ENABLED_SECTIONS
    private var crossfadeTriggerJob: Job? = null
    private var crossfadeJob: Job? = null
    private var activeTransitionTarget: CrossfadeTarget? = null
    private var crossfadeOutgoingMediaId: String? = null
    private var isCrossfading = false
    private var crossfadeBaseVolume = 1f
    private var crossfadeIncomingBaseVolume = 1f
    private var crossfadeProgress = 0f
    private var crossfadePlaybackRequested = false
    private var crossfadeSuppressedMediaId: String? = null
    private var activeOutgoingDeckIndex = 0
    private var activeIncomingDeckIndex = 1
    private var instantSmartCommitJob: Job? = null
    private var autoDjVisualSeq = 0L
    val autoDjTransition = MutableStateFlow(app.vibra.domain.playback.AutoDjVisualTransition())

    private val showLyricsPref = MutableStateFlow(false)
    private val audioNormalizationPref = MutableStateFlow(true)

    private fun cancelNextStreamPreloadIfCreated() {
        if (nextStreamPreloaderCreated) {
            nextStreamPreloader.get().cancel()
        }
    }

    private data class CrossfadeConfig(
        val enabled: Boolean,
        val autoDj: Boolean,
        val autoDjStyle: app.vibra.dj.AutoDjStyle,
        val durationSeconds: Float,
        val gapless: Boolean,
        val enabledSections: Set<app.vibra.dj.TransitionSection>,
    )

    private data class MusicServicePreferencesSnapshot(
        val autoLoadMore: Boolean,
        val hideExplicit: Boolean,
        val hideVideo: Boolean,
        val playVideoAsOfficialAudio: Boolean,
        val playerArtworkVideoEnabled: Boolean,
        val preferLocalFiles: Boolean,
        val upgradeDownloadedQualityOnWifi: Boolean,
        val showLyrics: Boolean,
        val audioNormalization: Boolean,
        val skipSilence: Boolean,
        val pauseOnDeviceMute: Boolean,
        val deviceMutePlaybackRecoveryVolumePercent: Int,
        val autoStartOnBluetooth: Boolean,
        val crossfade: CrossfadeConfig,
        val playbackFadeEnabled: Boolean,
        val playbackFadeDurationMs: Long,
        val eqSettings: EqSettings,
        val smartTrimmerEnabled: Boolean,
        val maxSongCacheSizeMb: Int,
        val lastFmShouldEnable: Boolean,
        val lastFmUseNowPlaying: Boolean,
        val scrobbleDelayPercent: Float,
        val scrobbleMinSongDuration: Int,
        val scrobbleDelaySeconds: Int,
    )

    private fun buildPreferencesSnapshot(prefs: Preferences): MusicServicePreferencesSnapshot {
        val serviceConfig = LastFmServiceConfig.fromPreferences(prefs)
        val lastFmEnabled = prefs[EnableLastFMScrobblingKey] ?: false
        val hasSession = !prefs[LastFMSessionKey].isNullOrBlank()
        val historyPaused = prefs[PauseListenHistoryKey] ?: false
        return MusicServicePreferencesSnapshot(
            autoLoadMore = prefs[AutoLoadMoreKey] ?: true,
            hideExplicit = prefs[HideExplicitKey] ?: false,
            hideVideo = prefs[HideVideoKey] ?: false,
            playVideoAsOfficialAudio = prefs[PlayVideoAsOfficialAudioKey] ?: false,
            playerArtworkVideoEnabled = prefs[PlayerArtworkVideoEnabledKey] ?: true,
            preferLocalFiles = prefs[PreferLocalFilesForPlaybackKey] ?: false,
            upgradeDownloadedQualityOnWifi =
                prefs[moe.rukamori.archivetune.constants.UpgradeDownloadedQualityOnWifiKey] ?: true,
            showLyrics = prefs[ShowLyricsKey] ?: false,
            audioNormalization = prefs[AudioNormalizationKey] ?: true,
            skipSilence = prefs[SkipSilenceKey] ?: false,
            pauseOnDeviceMute = prefs[PauseOnDeviceMuteKey] ?: false,
            deviceMutePlaybackRecoveryVolumePercent =
                (prefs[DeviceMutePlaybackRecoveryVolumeKey] ?: 0).coerceIn(0, 100),
            autoStartOnBluetooth = prefs[AutoStartOnBluetoothKey] ?: false,
            crossfade =
                CrossfadeConfig(
                    enabled = prefs[CrossfadeEnabledKey] ?: false,
                    autoDj = prefs[AutoDjEnabledKey] ?: false,
                    autoDjStyle = app.vibra.dj.AutoDjStyle.fromPreferenceKey(prefs[AutoDjStyleKey]),
                    durationSeconds = prefs[CrossfadeDurationKey] ?: 5f,
                    gapless = prefs[CrossfadeGaplessKey] ?: true,
                    enabledSections =
                        app.vibra.dj.TransitionSectionPolicy.fromPreferenceKeys(prefs[TransitionSectionsKey]),
                ),
            playbackFadeEnabled = prefs[PlaybackFadeEnabledKey] ?: true,
            playbackFadeDurationMs =
                app.vibra.playback.AudioMicroFadeController.clampPlaybackFadeDurationMs(
                    prefs[PlaybackFadeDurationKey]
                        ?: app.vibra.playback.AudioMicroFadeController.PLAYBACK_FADE_DEFAULT_SECONDS,
                ),
            eqSettings = readEqSettingsFromPrefs(prefs),
            smartTrimmerEnabled = prefs[SmartTrimmerKey] ?: false,
            maxSongCacheSizeMb = prefs[MaxSongCacheSizeKey] ?: 1024,
            lastFmShouldEnable = lastFmEnabled && hasSession && serviceConfig.initialized && !historyPaused,
            lastFmUseNowPlaying = prefs[LastFMUseNowPlaying] ?: false,
            scrobbleDelayPercent = prefs[ScrobbleDelayPercentKey] ?: LastFM.DEFAULT_SCROBBLE_DELAY_PERCENT,
            scrobbleMinSongDuration = prefs[ScrobbleMinSongDurationKey] ?: LastFM.DEFAULT_SCROBBLE_MIN_SONG_DURATION,
            scrobbleDelaySeconds = prefs[ScrobbleDelaySecondsKey] ?: LastFM.DEFAULT_SCROBBLE_DELAY_SECONDS,
        )
    }

    private data class Quadruple<A, B, C, D>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D,
    )

    private data class CrossfadeTarget(
        val index: Int,
        val mediaId: String,
        val occurrenceUid: Long? = null,
    )

    private data class PlaybackRecoverySnapshot(
        val mediaId: String,
        val mediaItemIndex: Int,
        val positionMs: Long,
        val playWhenReady: Boolean,
    )

    private data class PendingHistoryFinalization(
        val sessionToken: Long,
        val eventId: Long?,
        val remoteRegistered: Boolean,
    )

    private data class ImmediateHistoryResult(
        val eventId: Long?,
        val remoteRegistered: Boolean,
    )

    private fun PlayerResponse.PlaybackTracking.remotePlaybackTrackingUrl(): String? =
        videostatsPlaybackUrl
            ?.baseUrl
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    private fun ResolvedAudioStream.toPlaybackData(mediaId: String): YTPlayerUtils.PlaybackData {
        val resolvedMimeType =
            if (codecs.isBlank()) {
                mimeType
            } else {
                "$mimeType; codecs=\"$codecs\""
            }
        val tracking =
            playbackTrackingUrl?.let { url ->
                PlayerResponse.PlaybackTracking(
                    videostatsPlaybackUrl = PlayerResponse.PlaybackTracking.VideostatsPlaybackUrl(url),
                    videostatsWatchtimeUrl = null,
                    atrUrl = null,
                )
            }
        return YTPlayerUtils.PlaybackData(
            audioConfig =
                PlayerResponse.PlayerConfig.AudioConfig(
                    loudnessDb = loudnessDb,
                    perceptualLoudnessDb = perceptualLoudnessDb,
                ),
            videoDetails =
                PlayerResponse.VideoDetails(
                    videoId = mediaId,
                    title = title,
                    lengthSeconds = durationSeconds?.toString(),
                ),
            playbackTracking = tracking,
            format =
                PlayerResponse.StreamingData.Format(
                    itag = formatId,
                    url = url,
                    mimeType = resolvedMimeType,
                    bitrate = bitrate,
                    width = null,
                    height = null,
                    contentLength = contentLength.takeIf { it > 0L },
                    quality = "",
                    fps = null,
                    qualityLabel = null,
                    averageBitrate = bitrate,
                    audioQuality = null,
                    approxDurationMs = durationSeconds?.times(1_000L)?.toString(),
                    audioSampleRate = sampleRate,
                    audioChannels = null,
                    loudnessDb = loudnessDb,
                    lastModified = null,
                    signatureCipher = null,
                    cipher = null,
                ),
            streamUrl = url,
            streamExpiresInSeconds =
                ((expiresAtMs - System.currentTimeMillis()) / 1_000L)
                    .coerceIn(1L, Int.MAX_VALUE.toLong())
                    .toInt(),
            authFingerprint = authFingerprint,
        )
    }

    private fun isAppInForeground(): Boolean {
        val activityManager = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val appProcesses = activityManager.runningAppProcesses ?: return false
        return appProcesses.any { processInfo ->
            processInfo.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND &&
                processInfo.processName == packageName
        }
    }

    private fun promptLoginRecovery(
        mediaId: String,
        targetUrl: String,
    ) {
        if (!isAppInForeground()) return

        val now = System.currentTimeMillis()
        val lastPrompt = lastLoginRecoveryPrompt
        if (lastPrompt?.first == mediaId && now - lastPrompt.second < 10000L) return
        lastLoginRecoveryPrompt = mediaId to now

        val deepLink = Uri.parse("archivetune://login?url=${Uri.encode(targetUrl)}")
        val intent =
            Intent(Intent.ACTION_VIEW, deepLink, this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }

        runCatching {
            startActivity(intent)
        }.onFailure {
            Timber.e(it, "Failed to open login recovery for %s", mediaId)
        }
    }

    private fun Throwable.isRequestTimeout(): Boolean {
        var current: Throwable? = this
        while (current != null) {
            if (current is SocketTimeoutException) return true
            if (current is YoutubeiException && current.kind == YoutubeiFailureKind.TIMEOUT) return true
            if (current.message?.contains("Request timeout has expired", ignoreCase = true) == true) return true
            current = current.cause
        }
        return false
    }

    private fun Throwable.isNetworkConnectionFailure(): Boolean {
        var current: Throwable? = this
        while (current != null) {
            if (current is ConnectException || current is UnknownHostException) return true
            current = current.cause
        }
        return false
    }

    private fun isNetworkCurrentlyConnected(): Boolean =
        isNetworkConnected.value ||
            (::connectivityObserver.isInitialized && connectivityObserver.isCurrentlyConnected())

    private fun isNetworkCurrentlyUnmetered(): Boolean =
        ::connectivityObserver.isInitialized && connectivityObserver.isCurrentlyUnmetered()

    private fun cancelQualityHotSwap() {
        val job = qualityHotSwapJob
        qualityHotSwapJob = null
        if (job != null) {
            job.cancel()
            if (::dualDeckPlayer.isInitialized && dualDeckPlayer.phase == app.vibra.dj.playback.DualDeckPhase.IDLE_SINGLE) {
                dualDeckPlayer.abortPreBufferedQualityHotSwap()
            }
        }
    }

    private fun resetExternalUpgradeScopeForTrack(mediaId: String?) {
        cancelQualityHotSwap()
        downloadedUpgradeCheckJob?.cancel()
        downloadedUpgradeCheckJob = null
        activePlaybackQualityRefreshJob?.cancel()
        activePlaybackQualityRefreshJob = null
        if (mediaId == null) {
            externalUpgradeScopes.cancelAll()
        } else {
            val keepIds = buildSet {
                if (::dualDeckPlayer.isInitialized) {
                    dualDeckPlayer.stateMachine.standbyTargetMediaId?.let(::add)
                }
                activeTransitionTarget?.mediaId?.let(::add)
            }
            externalUpgradeScopes.retainForTransition(activeMediaId = mediaId, keepMediaIds = keepIds)
        }
        val previousMediaId = player.currentMediaItem?.mediaId
        if (previousMediaId != null && previousMediaId != mediaId) {
            externalSourceRouter.clearRollbackBlock(previousMediaId)
        }
        if (mediaId != null) {
            externalSourceRouter.clearRollbackBlock(mediaId)
        }
        externalUpgradeSession.beginTrackInstance(mediaId)
        lastDecodedMediaId = mediaId
        lastDecodedBitDepth = null
        lastDecodedSampleRateHz = null
        lastDecodedBitrateBps = null
        if (mediaId == null) {
            activePlaybackQualityRefreshJob?.cancel()
            activePlaybackQualityRefreshJob = null
            _activePlaybackQuality.value = null
        } else {
            refreshActivePlaybackQualityAsync(mediaId)
        }
    }

    private fun refreshActivePlaybackQualityAsync(mediaId: String) {
        // Vibra: cancel any stale IO quality lookup before applying external or local/native state.
        activePlaybackQualityRefreshJob?.cancel()
        activePlaybackQualityRefreshJob = null
        val activeLocalMatch = localPlaybackMatchTracker.activeFor(mediaId)
        val activeExt = externalSourceRouter.activeStreamInfo.value[mediaId]
        if (activeLocalMatch == null && activeExt != null) {
            val upgraded = externalUpgradeSession.activeUpgradeFor(mediaId) != null
            val profile =
                app.vibra.playback.AudioQualityProfile.fromExternalStream(
                    app.vibra.modules.core.ExternalAudioStream(
                        url = "",
                        format = activeExt.format,
                        sourceId = activeExt.sourceId,
                        sourceLabel = activeExt.sourceLabel,
                        qualityLabel = activeExt.qualityLabel,
                        codec = activeExt.codec,
                        sampleRateHz = activeExt.sampleRateHz,
                        bitDepth = activeExt.bitDepth,
                        bitrateKbps = activeExt.bitrateBps?.div(1000),
                    ),
                )
            _activePlaybackQuality.value =
                app.vibra.playback.ActivePlaybackQualityState(
                    mediaId = mediaId,
                    sourceLabel = activeExt.sourceLabel,
                    qualityLabel = activeExt.qualityLabel.ifBlank { profile.qualityLabel },
                    codec = activeExt.codec,
                    bitrateKbps = activeExt.bitrateBps?.div(1000),
                    sampleRateHz = activeExt.sampleRateHz,
                    bitDepth = activeExt.bitDepth,
                    isLossless = profile.isLossless,
                    isHiRes = profile.isHiRes,
                    isDolbyAtmos = profile.isDolbyAtmos,
                    isExternal = true,
                    isDownloadedLocal = false,
                    isUpgradedLive = upgraded,
                    format = activeExt.format,
                )
            return
        }
        val decodedBitDepth = if (lastDecodedMediaId == mediaId) lastDecodedBitDepth else null
        val decodedSampleRateHz = if (lastDecodedMediaId == mediaId) lastDecodedSampleRateHz else null
        val decodedBitrateBps = if (lastDecodedMediaId == mediaId) lastDecodedBitrateBps else null
        val isNativeLocal = mediaId.isLocalMediaId()
        val localSourceLabel =
            if (activeLocalMatch != null || isNativeLocal) {
                getString(R.string.vibra_local_match_source_label)
            } else {
                null
            }
        // Vibra: run Room/cache reads on Dispatchers.IO, then read player.currentMediaItem strictly on Main.
        activePlaybackQualityRefreshJob =
            scope.launch {
                resolveLocalOrNativePlaybackQuality(
                    mediaId = mediaId,
                    ioDispatcher = Dispatchers.IO,
                    loadFormatAndDownloaded = {
                        val formatLookupId = activeLocalMatch?.localSongId ?: mediaId
                        val format = runCatching { database.getFormatByIdBlocking(formatLookupId) }.getOrNull()
                        val downloaded =
                            activeLocalMatch != null ||
                                isNativeLocal ||
                                runCatching { downloadCache.isFullyCached(mediaId) }.getOrDefault(false)
                        format to downloaded
                    },
                    isStillCurrentAndNotExternal = {
                        player.currentMediaItem?.mediaId == mediaId &&
                            (localPlaybackMatchTracker.activeFor(mediaId) != null ||
                                mediaId !in externalSourceRouter.activeStreamInfo.value)
                    },
                    sourceLabelOverride = localSourceLabel,
                    decodedBitDepth = decodedBitDepth,
                    decodedSampleRateHz = decodedSampleRateHz,
                    decodedBitrateBps = decodedBitrateBps,
                    onResolved = { baseState ->
                        _activePlaybackQuality.value = baseState
                    },
                )
            }
    }

    private fun buildExternalQueryForMediaItem(mediaItem: MediaItem, mediaId: String): app.vibra.modules.core.ExternalTrackQuery? {
        val isHybrid = app.vibra.hybrid.HybridIds.isHybridTrackId(mediaId)
        val effectiveVideoId = mediaId.takeUnless { isHybrid }
        mediaItem.metadata?.let { itemMeta ->
            val title = itemMeta.title.trim()
            if (title.isNotEmpty()) {
                return app.vibra.modules.core.ExternalTrackQuery(
                    title = title,
                    artists = itemMeta.artists.map { it.name.trim() }.filter { it.isNotEmpty() },
                    album = itemMeta.album?.title?.takeIf { it.isNotBlank() },
                    durationMs = itemMeta.duration.takeIf { it > 0 }?.times(1_000L),
                    videoId = effectiveVideoId,
                )
            }
        }
        val meta = mediaItem.mediaMetadata
        val metaTitle = meta.title?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        if (metaTitle != null) {
            val artists =
                meta.artist
                    ?.toString()
                    ?.split(',')
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() }
                    .orEmpty()
            return app.vibra.modules.core.ExternalTrackQuery(
                title = metaTitle,
                artists = artists,
                album = meta.albumTitle?.toString()?.takeIf { it.isNotBlank() },
                videoId = effectiveVideoId,
            )
        }
        if (isHybrid) return null
        val dbSong = runCatching { database.getSongByIdBlocking(mediaId) }.getOrNull() ?: return null
        return app.vibra.modules.core.ExternalTrackQuery(
            title = dbSong.song.title,
            artists = dbSong.artists.map { it.name },
            album = dbSong.album?.title,
            durationMs = dbSong.song.duration.takeIf { it > 0 }?.times(1_000L),
            videoId = mediaId,
        )
    }

    /**
     * Evaluates all 5 anti-glitch guardrails when an external plugin stream arrives in the background
     * (either from a >3.5s hedged resolution or a Wi-Fi upgrade check for a downloaded track),
     * then performs a micro-fade hot-swap without disturbing queue, shuffle, repeat, or MediaSession.
     */
    private fun onLateExternalStreamReady(
        mediaId: String,
        stream: app.vibra.modules.core.ExternalAudioStream,
    ) {
        val instanceId = externalUpgradeSession.currentInstanceId()
        scope.launch {
            if (instanceId != externalUpgradeSession.currentInstanceId()) return@launch
            val currentItem = player.currentMediaItem ?: return@launch
            if (currentItem.mediaId != mediaId) return@launch
            // Vibra: never hot-swap away from a matched or manually overridden local audio file.
            if (localPlaybackMatchTracker.activeFor(mediaId) != null ||
                localPlaybackOverrideStore.hasManualLocalOverride(mediaId)
            ) {
                return@launch
            }
            if (isCrossfading || isCastConnected()) {
                externalSourceRouter.cacheExternalStream(mediaId, stream)
                return@launch
            }
            val (storedFormat, isDownloaded) =
                withContext(Dispatchers.IO) {
                    val fmt = runCatching { database.getFormatByIdBlocking(mediaId) }.getOrNull()
                    val dl = runCatching { downloadCache.isFullyCached(mediaId) }.getOrDefault(false)
                    fmt to dl
                }
            if (instanceId != externalUpgradeSession.currentInstanceId() || player.currentMediaItem?.mediaId != mediaId) {
                return@launch
            }
            val currentProfile =
                app.vibra.playback.AudioQualityProfile.fromFormatEntity(
                    format = storedFormat,
                    decodedBitDepth = if (lastDecodedMediaId == mediaId) lastDecodedBitDepth else null,
                    decodedSampleRateHz = if (lastDecodedMediaId == mediaId) lastDecodedSampleRateHz else null,
                    decodedBitrateBps = if (lastDecodedMediaId == mediaId) lastDecodedBitrateBps else null,
                )
            val addonProfile = app.vibra.playback.AudioQualityProfile.fromExternalStream(stream)
            val playerDurationMs =
                player.duration.takeIf { it > 0L && it != C.TIME_UNSET }
                    ?: currentItem.metadata?.duration?.takeIf { it > 0 }?.times(1_000L)
            val decision =
                app.vibra.playback.HotSwapGuardrails.evaluate(
                    app.vibra.playback.HotSwapCandidateCheck(
                        requestedMediaId = mediaId,
                        activeMediaId = player.currentMediaItem?.mediaId,
                        isJobActive = isActive && instanceId == externalUpgradeSession.currentInstanceId(),
                        playWhenReady = player.playWhenReady,
                        currentPositionMs = player.currentPosition.coerceAtLeast(0L),
                        currentDurationMs = playerDurationMs,
                        addonDurationMs = stream.matchedDurationMs,
                        currentQuality = currentProfile,
                        addonQuality = addonProfile,
                        alreadyAttemptedOrFailedForInstance = externalUpgradeSession.isBlockedForCurrentInstance(mediaId),
                    ),
                )
            when (decision) {
                is app.vibra.playback.HotSwapDecision.CacheOnly -> {
                    externalSourceRouter.cacheExternalStream(mediaId, stream)
                    Timber.tag(TAG).d("External upgrade cached only for %s (%s)", mediaId, decision.reason)
                }
                is app.vibra.playback.HotSwapDecision.Reject -> {
                    Timber.tag(TAG).d("External hot-swap rejected for %s (%s)", mediaId, decision.reason)
                }
                app.vibra.playback.HotSwapDecision.ExecuteSwap -> {
                    val anchor =
                        if (isDownloaded) {
                            app.vibra.playback.PlaybackRollbackAnchor.LOCAL_DOWNLOAD
                        } else {
                            app.vibra.playback.PlaybackRollbackAnchor.YOUTUBEMUSIC
                        }
                    if (!externalUpgradeSession.markUpgradeStarted(instanceId, mediaId, stream.sourceId, anchor)) {
                        return@launch
                    }
                    if (!::dualDeckPlayer.isInitialized ||
                        isCastConnected() ||
                        dualDeckPlayer.phase != app.vibra.dj.playback.DualDeckPhase.IDLE_SINGLE
                    ) {
                        externalSourceRouter.cacheExternalStream(mediaId, stream)
                        externalUpgradeSession.consumeForRollback(mediaId)
                        return@launch
                    }
                    executeZeroStopPreBufferedHotSwap(
                        instanceId = instanceId,
                        mediaId = mediaId,
                        stream = stream,
                        trackDurationMs = playerDurationMs,
                    )
                }
            }
        }
    }

    /**
     * Zero-stop quality hot-swap using [DualDeckPlayer]'s standby ExoPlayer:
     * 1. Pre-prepares and pre-buffers the external high-quality stream on `standbyDeck` muted while
     *    `activeDeck` keeps playing uninterrupted (0 ms audio stop/rebuffer gap).
     * 2. Aligns `standbyDeck` to the exact live playback position (within ~25 ms).
     * 3. Executes an 80 ms equal-power A->B crossfade and atomically promotes `standbyDeck`.
     * 4. On any error, timeout, pause, seek-away, or track change, silently aborts `standbyDeck`
     *    without ever interrupting `activeDeck`.
     */
    private fun executeZeroStopPreBufferedHotSwap(
        instanceId: Long,
        mediaId: String,
        stream: app.vibra.modules.core.ExternalAudioStream,
        trackDurationMs: Long?,
    ) {
        cancelQualityHotSwap()
        qualityHotSwapJob =
            scope.launch {
                var committed = false
                var standbyPrepared = false
                try {
                    fun isStillEligible(): Boolean =
                        isActive &&
                            instanceId == externalUpgradeSession.currentInstanceId() &&
                            !isCrossfading &&
                            !isCastConnected() &&
                            ::dualDeckPlayer.isInitialized &&
                            dualDeckPlayer.phase == app.vibra.dj.playback.DualDeckPhase.IDLE_SINGLE &&
                            player.currentMediaItem?.mediaId == mediaId &&
                            player.playWhenReady

                    if (!isStillEligible()) return@launch

                    val startPos = dualDeckPlayer.activeDeck.currentPosition.coerceAtLeast(0L)
                    val leadMs = 1_400L
                    val maxCue = trackDurationMs?.let { (it - 5_000L).coerceAtLeast(startPos) } ?: Long.MAX_VALUE
                    val initialCueMs = (startPos + leadMs).coerceAtMost(maxCue)

                    externalSourceRouter.stageHotSwapStream(mediaId, stream)
                    val prepared = dualDeckPlayer.prepareStandbyForQualityHotSwap(initialCueMs)
                    if (!prepared) {
                        externalSourceRouter.consumeHotSwapStream(mediaId)
                        return@launch
                    }
                    standbyPrepared = true

                    val standby = dualDeckPlayer.standbyDeck
                    if (!awaitStandbyQualityHotSwapReady(standby, timeoutMs = 6_500L, minBufferAheadMs = 900L, isStillEligible = ::isStillEligible)) {
                        Timber.tag(TAG).d("Zero-stop hot-swap standby not ready/aborted for %s", mediaId)
                        return@launch
                    }
                    if (!isStillEligible()) return@launch

                    // If standby took longer than `leadMs` to connect/buffer, seek it slightly ahead
                    // now that TLS/decoder are already warm, and wait briefly for STATE_READY.
                    var livePos = dualDeckPlayer.activeDeck.currentPosition.coerceAtLeast(0L)
                    var standbyPos = standby.currentPosition.coerceAtLeast(0L)
                    if (livePos > standbyPos + 120L || standbyPos - livePos > 2_600L) {
                        val refinedCue = (livePos + 650L).coerceAtMost(maxCue)
                        standby.seekTo(refinedCue)
                        if (!awaitStandbyQualityHotSwapReady(standby, timeoutMs = 3_000L, minBufferAheadMs = 700L, isStillEligible = ::isStillEligible)) {
                            Timber.tag(TAG).d("Zero-stop hot-swap re-align timed out for %s", mediaId)
                            return@launch
                        }
                        if (!isStillEligible()) return@launch
                        livePos = dualDeckPlayer.activeDeck.currentPosition.coerceAtLeast(0L)
                        standbyPos = standby.currentPosition.coerceAtLeast(0L)
                    }

                    // Wait smoothly until activeDeck catches up to standbyDeck's exact pre-buffered cue.
                    val catchUpDeadline = android.os.SystemClock.elapsedRealtime() + 2_600L
                    while (isStillEligible() &&
                        standby.playbackState == Player.STATE_READY &&
                        dualDeckPlayer.activeDeck.currentPosition < standbyPos - 25L &&
                        android.os.SystemClock.elapsedRealtime() < catchUpDeadline
                    ) {
                        delay(12L)
                    }
                    if (!isStillEligible() || standby.playbackState != Player.STATE_READY) return@launch

                    // Final drift check: abort cleanly if user scrubbed far away during alignment.
                    val finalActivePos = dualDeckPlayer.activeDeck.currentPosition.coerceAtLeast(0L)
                    if (kotlin.math.abs(finalActivePos - standbyPos) > 450L) {
                        Timber.tag(TAG).d(
                            "Zero-stop hot-swap skipped due to seek drift (active=%d, standby=%d)",
                            finalActivePos,
                            standbyPos,
                        )
                        return@launch
                    }

                    val outIdx = dualDeckPlayer.activeDeckIndex
                    val inIdx = dualDeckPlayer.standbyDeckIndex
                    if (!dualDeckPlayer.startStandbyQualityHotSwapPlayback()) return@launch

                    // 80 ms constant-power crossfade: 0 ms silence, 0 clicks, 0 playback stop.
                    val fadeMs = 80L
                    val fadeStart = android.os.SystemClock.elapsedRealtime()
                    while (true) {
                        if (!isStillEligible()) return@launch
                        val elapsed = (android.os.SystemClock.elapsedRealtime() - fadeStart).coerceAtLeast(0L)
                        val t = (elapsed.toFloat() / fadeMs.toFloat()).coerceIn(0f, 1f)
                        val angle = t * (kotlin.math.PI / 2.0)
                        val outGain = kotlin.math.cos(angle).toFloat().coerceIn(0f, 1f)
                        val inGain = kotlin.math.sin(angle).toFloat().coerceIn(0f, 1f)
                        dualDeckPlayer.setMixGains(outIdx, outGain, inIdx, inGain)
                        if (t >= 1f) break
                        delay(16L)
                    }

                    if (!isStillEligible()) return@launch
                    externalSourceRouter.recordActiveExternalStream(mediaId, stream)
                    if (dualDeckPlayer.commitPreBufferedQualityHotSwap()) {
                        committed = true
                        _activePlaybackQuality.value =
                            app.vibra.playback.ActivePlaybackQualityState.fromExternal(
                                mediaId = mediaId,
                                stream = stream,
                                upgradedLive = true,
                            )
                        Timber.tag(TAG).i(
                            "Zero-stop pre-buffered quality hot-swap for %s -> %s (%s) at %dms",
                            mediaId,
                            stream.sourceLabel,
                            stream.qualityLabel,
                            finalActivePos,
                        )
                    }
                } finally {
                    if (!committed) {
                        externalSourceRouter.consumeHotSwapStream(mediaId)
                        externalUpgradeSession.consumeForRollback(mediaId)
                        if (standbyPrepared &&
                            ::dualDeckPlayer.isInitialized &&
                            dualDeckPlayer.phase == app.vibra.dj.playback.DualDeckPhase.IDLE_SINGLE
                        ) {
                            dualDeckPlayer.abortPreBufferedQualityHotSwap()
                        }
                    }
                }
            }
    }

    private suspend fun awaitStandbyQualityHotSwapReady(
        standby: ExoPlayer,
        timeoutMs: Long,
        minBufferAheadMs: Long,
        isStillEligible: () -> Boolean,
    ): Boolean {
        val deadline = android.os.SystemClock.elapsedRealtime() + timeoutMs
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            if (!isStillEligible()) return false
            if (standby.playerError != null) return false
            val state = standby.playbackState
            if (state == Player.STATE_ENDED) return false
            if (state == Player.STATE_READY) {
                val pos = standby.currentPosition.coerceAtLeast(0L)
                val bufferedAhead = (standby.bufferedPosition - pos).coerceAtLeast(0L)
                val duration = standby.duration
                val nearEnd = duration != C.TIME_UNSET && duration > 0L && (duration - pos) <= minBufferAheadMs + 500L
                if (bufferedAhead >= minBufferAheadMs || nearEnd) {
                    return true
                }
            }
            delay(25L)
        }
        return standby.playbackState == Player.STATE_READY && standby.playerError == null && isStillEligible()
    }

    /**
     * After a locally downloaded track has already started playing instantaneously (0 ms network wait),
     * checks in the background whether an unmetered Wi-Fi external plugin offers a strictly higher quality tier.
     */
    private fun maybeScheduleDownloadedWifiUpgrade(mediaId: String) {
        if (mediaId.isLocalMediaId() || isCrossfading || isCastConnected()) return
        // Vibra: never replace a matched or manually overridden local audio file with a remote plugin stream.
        if (localPlaybackMatchTracker.activeFor(mediaId) != null ||
            localPlaybackOverrideStore.hasManualLocalOverride(mediaId)
        ) {
            return
        }
        if (!externalSourceRouter.hasActiveAudioSources()) return
        if (externalUpgradeSession.isBlockedForCurrentInstance(mediaId)) return
        if (externalUpgradeSession.activeUpgradeFor(mediaId) != null) return
        val currentItem = player.currentMediaItem?.takeIf { it.mediaId == mediaId } ?: return
        val instanceId = externalUpgradeSession.currentInstanceId()
        if (downloadedUpgradeCheckJob?.isActive == true) return
        downloadedUpgradeCheckJob =
            externalUpgradeScopes.scopeFor(mediaId).launch {
                val isDownloaded = runCatching { downloadCache.isFullyCached(mediaId) }.getOrDefault(false)
                val allowed =
                    app.vibra.playback.DownloadedUpgradePolicy.shouldAttemptBackgroundUpgrade(
                        isDownloadedLocal = isDownloaded,
                        isNetworkConnected = isNetworkCurrentlyConnected(),
                        isNetworkUnmetered = isNetworkCurrentlyUnmetered(),
                        upgradeOnWifiEnabled = upgradeDownloadedQualityOnWifi,
                        hasActiveExternalSources = externalSourceRouter.hasActiveAudioSources(),
                        alreadyBlockedForInstance = externalUpgradeSession.isBlockedForCurrentInstance(mediaId),
                    )
                if (!allowed || instanceId != externalUpgradeSession.currentInstanceId()) return@launch
                val query = buildExternalQueryForMediaItem(currentItem, mediaId) ?: return@launch
                val stream =
                    externalSourceRouter.resolveBackgroundUpgrade(
                        mediaId = mediaId,
                        query = query,
                        isMetered = false,
                    ) ?: return@launch
                if (!isActive || instanceId != externalUpgradeSession.currentInstanceId()) return@launch
                onLateExternalStreamReady(mediaId, stream)
            }
    }

    private fun Throwable.isTransientNetworkFailure(): Boolean =
        isRequestTimeout() || isNetworkConnectionFailure()

    lateinit var sleepTimer: SleepTimer

    @Inject
    @PlayerCache
    lateinit var playerCache: Cache

    @Inject
    @DownloadCache
    lateinit var downloadCache: Cache

    lateinit var dualDeckPlayer: app.vibra.dj.playback.DualDeckPlayer
        private set
    val localPlayer: ExoPlayer
        get() = dualDeckPlayer.activeDeck
    lateinit var player: Player
        private set
    private var pendingQueueRemoval: QueueRemoval? = null
    private lateinit var castPlaybackRepository: CastPlaybackRepository
    private lateinit var mediaSession: MediaLibrarySession

    private var isAudioEffectSessionOpened = false
    private var openedAudioSessionId: Int? = null
    private val desiredEqSettings =
        MutableStateFlow(
            EqSettings(
                enabled = false,
                bandLevelsMb = emptyList(),
                outputGainEnabled = false,
                outputGainMb = 0,
                bassBoostEnabled = false,
                bassBoostStrength = 0,
                virtualizerEnabled = false,
                virtualizerStrength = 0,
                autoHeadroomEnabled = false,
            ),
        )

    private val audioEffectPlayerListener =
        object : Player.Listener {
            override fun onEvents(
                player: Player,
                events: Player.Events,
            ) {
                if (events.containsAny(
                        Player.EVENT_AUDIO_SESSION_ID,
                        Player.EVENT_PLAYBACK_STATE_CHANGED,
                        Player.EVENT_IS_PLAYING_CHANGED,
                    )
                ) {
                    reconcileAudioEffectSession()
                }
            }
        }

    private var scrobbleManager: moe.rukamori.archivetune.utils.ScrobbleManager? = null

    val autoAddedMediaIds: MutableSet<String> = java.util.Collections.synchronizedSet(mutableSetOf())


    val maxSafeGainFactor = MAX_AUDIO_NORMALIZATION_FACTOR

    private fun buildStartupNotification(): Notification {
        val contentIntent =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        return NotificationCompat
            .Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.small_icon)
            .setContentTitle(getString(R.string.music_player))
            .setContentText(getString(R.string.app_name))
            .setContentIntent(contentIntent)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun enterForegroundForStartCommand() {
        val mediaNotification =
            if (hasResumablePlaybackNotification()) mediaNotificationProvider.latestNotification else null
        val notificationId = mediaNotification?.notificationId ?: NOTIFICATION_ID
        val notification =
            mediaNotification?.notification
                ?: runCatching { buildStartupNotification() }
                    .onFailure { reportException(it) }
                    .getOrNull()
                ?: return

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    notificationId,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                )
            } else {
                startForeground(notificationId, notification)
            }
        } catch (e: Exception) {
            reportException(e)
        }
    }

    private fun ensureForegroundPlaybackService() {
        if (!isPlaybackServiceStarted) {
            try {
                isPlaybackServiceStarted =
                    startService(Intent(this, MusicService::class.java)) != null
            } catch (_: IllegalStateException) {
                try {
                    androidx.core.content.ContextCompat.startForegroundService(
                        this,
                        Intent(this, MusicService::class.java),
                    )
                    isPlaybackServiceStarted = true
                } catch (exception: Exception) {
                    reportException(exception)
                }
            } catch (exception: Exception) {
                reportException(exception)
                return
            }
        }
        enterForegroundForStartCommand()
    }

    private fun cancelIdleStop() {
        stopAfterSaveJob?.cancel()
        stopAfterSaveJob = null
        idleStopJob?.cancel()
        idleStopJob = null
    }

    private fun hasResumablePlaybackNotification(): Boolean {
        val state = player.playbackState
        if (waitingForNetworkConnection.value && player.mediaItemCount > 0 && player.currentMediaItem != null) {
            return true
        }
        return player.mediaItemCount > 0 &&
            player.currentMediaItem != null &&
            state != Player.STATE_IDLE &&
            state != Player.STATE_ENDED
    }

    private fun stopForegroundAndSelf() {
        stopAfterSaveJob?.cancel()
        stopAfterSaveJob = scope.launch {
            checkpointPlayback()
            QueuePersistenceWriter.get(filesDir).flush()
            stopForegroundAndSelfImmediately()
        }
    }

    private fun stopForegroundAndSelfImmediately() {
        cancelIdleStop()
        isPlaybackServiceStarted = false
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                stopForeground(true)
            }
        }
        mediaNotificationProvider.clearLatestNotification()
        stopSelf()
    }

    private fun scheduleStopIfIdle() {
        if (hasBoundClients) return
        if (hasResumablePlaybackNotification()) {
            cancelIdleStop()
            return
        }
        val state = player.playbackState
        val delayMs =
            when (state) {
                Player.STATE_ENDED, Player.STATE_IDLE -> 30_000L
                else -> 60_000L
            }

        cancelIdleStop()
        idleStopJob =
            scope.launch {
                delay(delayMs)
                if (hasBoundClients) return@launch
                if (hasResumablePlaybackNotification()) return@launch
                stopForegroundAndSelf()
            }
    }

    override fun onCreate() {
        super.onCreate()
        moe.rukamori.archivetune.utils.PreferenceStore.warmUpAsync(this)
        ensureScopesActive()

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = getSystemService(NotificationManager::class.java)
                nm?.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        getString(R.string.music_player),
                        NotificationManager.IMPORTANCE_LOW,
                    ),
                )
            }
        } catch (e: Exception) {
            reportException(e)
        }

        djWindowDecoder =
            app.vibra.dj.AudioWindowDecoder(
                context = this,
                downloadCache = downloadCache,
                playerCache = playerCache,
                djDao = database.dj,
                algoDao = database.algo,
                lyricsLookup = { id -> database.getLyricsById(id)?.lyrics },
                onAlgoFeaturesUpdated = { id -> algo.features.invalidate(id) },
            )
        djCachePreWarmer =
            app.vibra.dj.CachePreWarmer(
                scope = scope,
                downloadCache = downloadCache,
                playerCache = playerCache,
                createCacheWriteDataSource = {
                    createPlayerCacheDataSourceFactory(cacheWriteEnabled = true).createDataSource()
                },
                isLowDataMode = { isLowDataModeActive() },
                isMeteredNetwork = {
                    ::connectivityManager.isInitialized && connectivityManager.isActiveNetworkMetered
                },
            )

        val deckA = createDeckExoPlayer(deckIndex = 0)
        val deckB = createDeckExoPlayer(deckIndex = 1)
        dualDeckPlayer =
            app.vibra.dj.playback.DualDeckPlayer(
                deckA = deckA,
                deckB = deckB,
                onStatsReady = ::onPlaybackStatsReady,
                onActiveDeckChanged = { _, _ ->
                    reconcileAudioEffectSession()
                },
                onDeckAudioSessionChanged = { _, _ ->
                    reconcileAudioEffectSession()
                },
                onStandbyError = { error ->
                    Timber.tag(TAG).w(error, "Standby transition deck failed")
                    scope.launch {
                        abortCrossfadeAndResumePrimary("standby_deck_error")
                    }
                },
            ).apply {
                addListener(audioEffectPlayerListener)
                onTransitionAction = { action, targetIdx, posMs ->
                    handleDualDeckTransitionAction(action, targetIdx, posMs)
                }
                isNativeGaplessAllowed = { outgoing, incoming ->
                    val repeatCurrent = dualDeckPlayer.repeatMode == REPEAT_MODE_ONE
                    val sameAlbum = !repeatCurrent && isGaplessAlbumTransition(outgoing, incoming)
                    val section = app.vibra.dj.TransitionSectionPolicy.classifyQueue(currentQueue, sameAlbum)
                    isCastConnected() ||
                        !transitionsEnabled ||
                        (!autoDjEnabled && crossfadeDurationMs <= 0L) ||
                        outgoing.metadata?.isPodcast == true ||
                        incoming.metadata?.isPodcast == true ||
                        !app.vibra.dj.TransitionSectionPolicy.isTransitionAllowed(
                            section = section,
                            enabledSections = enabledTransitionSections,
                            repeatCurrent = repeatCurrent,
                            isSameAlbumConsecutive = sameAlbum,
                            gaplessAlbumGuard = crossfadeGapless,
                        )
                }
            }
        castPlaybackRepository = CastPlaybackRepositoryLocator.get(this)
        // Vibra: mirror Cast session state into VibraEqualizerEngine for UI banner.
        castPlaybackRepository.screenState
            .map { state ->
                (state as? moe.rukamori.archivetune.cast.CastScreenState.Success)?.uiState?.isConnected == true
            }.distinctUntilChanged()
            .collect(scope) { connected ->
                vibraEqualizerEngine.setCastActive(connected)
            }
        player =
            castPlaybackRepository
                .createPlayer(
                    context = this,
                    localPlayer = dualDeckPlayer,
                    mediaItemResolver =
                        object : CastMediaItemResolver {
                            override fun resolveForCast(mediaItem: MediaItem): MediaItem =
                                resolveMediaItemForCast(mediaItem, blocking = false)

                            override fun resolveForCastBlocking(mediaItem: MediaItem): MediaItem =
                                resolveMediaItemForCast(mediaItem, blocking = true)

                            override fun mimeTypeForCast(mediaItem: MediaItem): String? =
                                mediaItem.localConfiguration?.mimeType
                                    ?.toCastMimeType()
                                    ?: mediaItem.localConfiguration
                                        ?.customCacheKey
                                        ?.let(castMimeTypeCache::get)
                                    ?: castMimeTypeCache.get(mediaItem.mediaId)
                        },
                ).apply {
                    sleepTimer = SleepTimer(scope, this, onExpire = this@MusicService::pauseFromSleepTimer)
                }
        sponsorBlockPlaybackController.attach(player, scope)
        playerInitialized.value = true
        observePlaybackPreloadConfiguration()
            .collect(scope) { configuration ->
                playbackPreloadConfiguration = configuration
                scheduleNextStreamPreload()
            }
        database
            .blockedArtistIds()
            .map { ids -> ids.toSet() }
            .distinctUntilChanged()
            .flowOn(Dispatchers.IO)
            .collect(scope) { updatedBlockedArtistIds ->
                blockedArtistIds = updatedBlockedArtistIds
                removeBlockedArtistItems(updatedBlockedArtistIds)
            }
        // Vibra: pre-warm per-track local playback overrides and Auto DJ preferences off the Main Thread.
        ioScope.launch { localPlaybackOverrideStore.ensureLoaded() }
        ioScope.launch { djPreferenceStore.ensureLoaded() }
        // Vibra: mark playback service active for official 4x2 & 2x2 widgets.
        app.vibra.widget.VibraWidgetUpdater.onServiceStarted()

        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioOutputResolver = AudioOutputResolver(audioManager)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            audioManager.setAllowedCapturePolicy(android.media.AudioAttributes.ALLOW_CAPTURE_BY_ALL)
        }
        setupAudioFocusRequest()
        audioManager.registerAudioDeviceCallback(audioDeviceCallback, android.os.Handler(mainLooper))
        audioDeviceCallbackRegistered = true
        audioOutputResolver.refresh()
        lastActiveAudioDevice = audioOutputResolver.activeAudioDevice.value

        player = ProgressivePlayer(player, castPlaybackRepository::playbackWindow).also { logical ->
            // Vibra: a transport "next" is the only reliable sign of a skip.
            logical.onTransport = { next ->
                if (algo.active) algo.signals.noteAdvance(if (next) app.vibra.algo.signal.AdvanceCause.USER_NEXT else app.vibra.algo.signal.AdvanceCause.USER_PREV)
            }
        }
        algo.steering.djCompatibilityLookup = { anchorMediaId, candidateIds ->
            if (!autoDjEnabled || candidateIds.isEmpty()) {
                emptyMap()
            } else {
                val ids = (listOf(anchorMediaId) + candidateIds).distinct()
                val profiles = database.dj.getBatch(ids)
                val anchor = profiles.firstOrNull { it.mediaId == anchorMediaId }
                app.vibra.dj.DjCompatibilityScorer.scoreBatch(anchor, profiles)
            }
        }
        // Vibra: P2 multi-step playlist lookahead (3-5 tracks) using pre-cached Room DJ profiles.
        algo.steering.djPlaylistLookahead = { anchorMediaId, previousArtists, candidates ->
            if (!autoDjEnabled || candidates.size < app.vibra.dj.DjPlaylistLookahead.MIN_HORIZON) {
                null
            } else {
                val poolIds =
                    candidates
                        .take(app.vibra.dj.DjPlaylistLookahead.DEFAULT_POOL_SIZE)
                        .map { it.mediaId }
                val ids = (listOf(anchorMediaId) + poolIds).distinct()
                val profiles = database.dj.getBatch(ids)
                val byId = profiles.associateBy { it.mediaId }
                val plan =
                    app.vibra.dj.DjPlaylistLookahead.planIndices(
                        anchorProfile = byId[anchorMediaId],
                        previousArtists = previousArtists,
                        candidates = candidates,
                        profilesById = byId,
                        style = autoDjStyle,
                    )
                plan.orderedIndices.takeIf { plan.improved }
            }
        }
        player.addListener(this@MusicService)
        player.addListener(sleepTimer)
        mediaLibrarySessionCallback.apply {
            awaitQueueRestored = { queueRestoreCompleted.first { it } }
            prepareLargeQueue = { items, index, position ->
                queueRestoreCompleted.first { it }
                withContext(Dispatchers.Main.immediate) {
                    cancelQueueLoad()
                    cancelRestoredQueueHydration()
                    cancelCrossfade(resetVolume = true, resetPauseAtEnd = true)
                    currentQueue = ListQueue(items = items)
                    queueTitle = null
                    val logical = player as ProgressivePlayer
                    val shuffled = logical.shuffleModeEnabled
                    logical.load(items, index, position.takeUnless { it == C.TIME_UNSET } ?: 0L, shuffle = shuffled)
                    logical.awaitBackendUpdate()
                    val bounded = logical.sessionPlayer
                    androidx.media3.session.MediaSession.MediaItemsWithStartPosition(
                        List(bounded.mediaItemCount) { bounded.getMediaItemAt(it) },
                        bounded.currentMediaItemIndex,
                        bounded.currentPosition,
                    )
                }
            }
            toggleLike = ::toggleLike
            toggleStartRadio = ::toggleStartRadio
            toggleLibrary = ::toggleLibrary
            carMediaButtonPreferences = ::buildAndroidAutoButtons
        }
        val mediaSessionBuilder =
            MediaLibrarySession.Builder(
                this,
                MediaSessionNavigationPlayer(
                    player = (player as ProgressivePlayer).sessionPlayer,
                    onPlayCommand = ::playWithFade,
                    onPauseCommand = ::pauseWithFade,
                    onStopCommand = ::stopWithFade,
                    onSetPlayWhenReadyCommand = { playWhenReady ->
                        if (playWhenReady) playWithFade() else pauseWithFade()
                    },
                ),
                mediaLibrarySessionCallback,
            )
            .setBitmapLoader(CoilBitmapLoader(this, scope))
        if (BuildConfig.DEVICE != "automotive") {
            mediaSessionBuilder.setSessionActivity(
                    PendingIntent.getActivity(
                        this,
                        0,
                        Intent(this, MainActivity::class.java),
                        PendingIntent.FLAG_IMMUTABLE,
                    ),
                )
        }
        mediaSession = mediaSessionBuilder.build()
        mediaNotificationProvider =
            ArchiveTuneMediaNotificationProvider(
                context = this,
                smallIconResId = R.drawable.small_icon,
            )
        setMediaNotificationProvider(mediaNotificationProvider)
        addSession(mediaSession)

        // Vibra: the watchdog spans all stages, including asynchronous Media3 preparation.
        scope.launch {
            playbackAttempts.state.collectLatest { attempt ->
                val deadline = attempt.deadlineMs ?: return@collectLatest
                val mediaId = attempt.mediaId ?: return@collectLatest
                if (attempt.phase != PlaybackAttemptPhase.RECOVERING) return@collectLatest
                delay((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(1L))
                if (playbackAttempts.isCurrent(attempt.id, mediaId)) {
                    playbackErrorRecoveryJob?.cancel()
                    resolveAudioStream.invalidate(mediaId, StreamPurpose.PLAYBACK)
                    playbackAttempts.fail(attempt.id, mediaId, PlaybackException(
                        getString(R.string.vibra_playback_final_error), app.vibra.playback.PlaybackSourcesExhausted(),
                        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
                    ))
                    player.pause()
                    player.stop()
                }
            }
        }


        updateNotification()
        scope.launch {
            combine(
                androidAutoSettings.configuration,
                androidAutoSettings.networkState,
            ) { configuration, networkState -> configuration to networkState }
                .collect { (configuration, networkState) ->
                    updateAndroidAutoButtons(configuration)
                    mediaSession.notifyChildrenChanged(ROOT, 4, null)
                    val homeItemCount = if (
                        configuration.onlineRecommendations &&
                        networkState.online &&
                        (configuration.meteredPlayback || !networkState.metered)
                    ) 5 else 4
                    mediaSession.notifyChildrenChanged(HOME, homeItemCount, null)
                    mediaSession.notifyChildrenChanged(LIBRARY, 5, null)
                }
        }
        player.repeatMode = REPEAT_MODE_OFF

        scope.launch(Dispatchers.IO) {
            val prefs = dataStore.data.first()
            val repeatMode = prefs[RepeatModeKey] ?: REPEAT_MODE_OFF
            val volume = (prefs[PlayerVolumeKey] ?: 1f).coerceIn(0f, 1f)
            val crossfadePrefEnabled = prefs[CrossfadeEnabledKey] ?: false
            val autoDjPrefEnabled = prefs[AutoDjEnabledKey] ?: false
            val playbackFadePrefEnabled = prefs[PlaybackFadeEnabledKey] ?: true
            val playbackFadePrefDurationMs =
                app.vibra.playback.AudioMicroFadeController.clampPlaybackFadeDurationMs(
                    prefs[PlaybackFadeDurationKey] ?: app.vibra.playback.AudioMicroFadeController.PLAYBACK_FADE_DEFAULT_SECONDS,
                )
            withContext(Dispatchers.Main) {
                player.repeatMode = repeatMode
                playerVolume.value = volume
                playbackFadeEnabled = playbackFadePrefEnabled
                playbackFadeDurationMs = playbackFadePrefDurationMs
                updateAudioOffload(!(crossfadePrefEnabled || autoDjPrefEnabled))
            }
        }

        connectivityManager = getSystemService()!!
        connectivityObserver = NetworkConnectivityObserver(this)

        scope.launch {
            connectivityObserver.networkStatus.collect { isConnected ->
                isNetworkConnected.value = isConnected
                if (isConnected && waitingForNetworkConnection.value) {
                    waitingForNetworkConnection.value = false
                    val snapshot = pendingNetworkRecoverySnapshot ?: capturePlaybackRecoverySnapshot()
                    pendingNetworkRecoverySnapshot = null
                    if (player.currentMediaItem != null && (player.playWhenReady || snapshot?.playWhenReady == true) &&
                        player.playbackState == Player.STATE_IDLE
                    ) {
                        snapshot?.mediaId?.let { id ->
                            resolveAudioStream.invalidate(id, StreamPurpose.PLAYBACK)
                            YTPlayerUtils.invalidateCachedStreamUrls(id)
                            playbackRecoveryBackoff.onTrackChanged(id)
                            playbackAttempts.begin(id)
                        }
                        if (!preparePlaybackFromSnapshot(snapshot?.copy(playWhenReady = true))) {
                            player.prepare()
                        }
                        player.play()
                    }
                }
            }
        }

        // Vibra: invalidate IP-bound InnerTube stream URLs when switching interfaces (e.g. Wi-Fi <-> 4G/5G).
        scope.launch {
            connectivityObserver.networkChanges.collect {
                YTPlayerUtils.invalidateAllCachedStreamUrls()
                cancelNextStreamPreloadIfCreated()
                scheduleNextStreamPreload()
                // If a downloaded track is active and we just gained unmetered Wi-Fi, evaluate background upgrade safely.
                if (player.isPlaying && isNetworkCurrentlyUnmetered()) {
                    player.currentMediaItem?.mediaId?.let { maybeScheduleDownloadedWifiUpgrade(it) }
                }
                if (waitingForNetworkConnection.value && isNetworkCurrentlyConnected()) {
                    val snapshot = pendingNetworkRecoverySnapshot ?: capturePlaybackRecoverySnapshot()
                    if (snapshot != null && player.currentMediaItem?.mediaId == snapshot.mediaId) {
                        waitingForNetworkConnection.value = false
                        pendingNetworkRecoverySnapshot = null
                        resolveAudioStream.invalidate(snapshot.mediaId, StreamPurpose.PLAYBACK)
                        playbackRecoveryBackoff.onTrackChanged(snapshot.mediaId)
                        playbackAttempts.begin(snapshot.mediaId)
                        preparePlaybackFromSnapshot(snapshot.copy(playWhenReady = true))
                    }
                }
            }
        }

        combine(playerVolume, normalizeFactor, audioFocusVolumeFactor) { playerVolume, normalizeFactor, audioFocusVolumeFactor ->
            calculateEffectivePlayerVolume(playerVolume, normalizeFactor, audioFocusVolumeFactor)
        }.collectLatest(scope) { finalVolume ->
            updateEffectiveVolume(finalVolume)
        }

        playerVolume.debounce(1000).collect(ioScope) { volume ->
            dataStore.edit { settings ->
                settings[PlayerVolumeKey] = volume
            }
        }

        combine(
            currentMediaMetadata.map { it?.id to it?.isPodcast }.distinctUntilChanged(),
            currentSong
                .map { song ->
                    song?.let {
                        NotificationSongState(
                            id = it.id,
                            liked = it.song.liked,
                            inLibrary = it.song.inLibrary != null,
                            isLocal = it.song.isLocal,
                        )
                    }
                }.distinctUntilChanged(),
        ) { metadataState, songState ->
            metadataState to songState
        }.distinctUntilChanged()
            .collect(scope) {
                updateNotification()
            }

        currentSong.debounce(300).collect(scope) { song ->
            // Vibra: if Room hydrated album metadata for the current track, re-evaluate widget best cover.
            if (song != null &&
                song.id == player.currentMediaItem?.mediaId &&
                (song.album != null || !song.song.albumId.isNullOrBlank()) &&
                widgetObservedKey == "${song.id}||"
            ) {
                updateWidget()
            }

            if (song != null && player.playWhenReady && player.playbackState == Player.STATE_READY) {

            }
        }

        combine(
            currentMediaMetadata.distinctUntilChangedBy { it?.id },
            showLyricsPref,
        ) { mediaMetadata, showLyrics ->
            mediaMetadata to showLyrics
        }.collectLatest(ioScope) { (mediaMetadata, showLyrics) ->
            if (showLyrics && mediaMetadata != null && !mediaMetadata.isPodcast && database
                    .lyrics(mediaMetadata.id)
                    .first()
                    .needsRemoteFetch()
            ) {
                val fetched = lyricsHelper.get().getFetchedLyrics(mediaMetadata)
                if (fetched.shouldPersist) {
                    database.query {
                        saveFetchedLyrics(
                            id = mediaMetadata.id,
                            lyrics = fetched.lyrics,
                        )
                    }
                }
            }
        }

        combine(
            currentMediaMetadata
                .map { it?.id }
                .distinctUntilChanged(),
            currentFormat,
            audioNormalizationPref,
        ) { mediaId, format, normalizeAudio ->
            normalizeAudio to resolveAudioNormalizationFactor(mediaId, format, normalizeAudio)
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)
            .collectLatest(scope) { (normalizeAudio, factor) ->
                audioNormalizationEnabled = normalizeAudio
                normalizeFactor.value = factor
            }

        // Vibra: consolidate all independent DataStore preference collectors into a single shared
        // subscription while preserving exact per-key distinctUntilChanged & debounce semantics.
        scope.launch {
            var prevAutoLoadMore: Boolean? = null
            var prevHideExplicit: Boolean? = null
            var prevHideVideo: Boolean? = null
            var prevPlayVideoAsOfficialAudio: Boolean? = null
            var prevPlayerArtworkVideoEnabled: Boolean? = null
            var prevPreferLocalFiles: Boolean? = null
            var prevUpgradeDownloadedQualityOnWifi: Boolean? = null
            var prevSkipSilence: Boolean? = null
            var prevPauseOnDeviceMute: Boolean? = null
            var prevDeviceMuteRecoveryVolume: Int? = null
            var prevAutoStartOnBluetooth: Boolean? = null
            var prevCrossfade: CrossfadeConfig? = null
            var prevPlaybackFade: Pair<Boolean, Long>? = null
            var prevEqSettings: EqSettings? = null
            var prevSmartTrimmer: Pair<Boolean, Int>? = null
            var smartTrimmerJob: Job? = null
            var prevLastFmShouldEnable: Boolean? = null
            var lastFmEnableJob: Job? = null
            var prevLastFmUseNowPlaying: Boolean? = null
            var prevScrobbleDelays: Triple<Float, Int, Int>? = null
            var latestUseNowPlaying = false
            var latestScrobbleDelays =
                Triple(
                    LastFM.DEFAULT_SCROBBLE_DELAY_PERCENT,
                    LastFM.DEFAULT_SCROBBLE_MIN_SONG_DURATION,
                    LastFM.DEFAULT_SCROBBLE_DELAY_SECONDS,
                )

            dataStore.data
                .map(::buildPreferencesSnapshot)
                .flowOn(Dispatchers.Default)
                .collect { snap ->
                    if (snap.autoLoadMore != prevAutoLoadMore) {
                        prevAutoLoadMore = snap.autoLoadMore
                        autoLoadMoreCached = snap.autoLoadMore
                    }
                    if (snap.hideExplicit != prevHideExplicit) {
                        prevHideExplicit = snap.hideExplicit
                        hideExplicitCached = snap.hideExplicit
                    }
                    if (snap.hideVideo != prevHideVideo) {
                        prevHideVideo = snap.hideVideo
                        hideMusicVideos = snap.hideVideo
                        hideVideoCached = snap.hideVideo
                        if (snap.hideVideo) {
                            removeMusicVideoItems()
                        }
                    }
                    if (snap.playVideoAsOfficialAudio != prevPlayVideoAsOfficialAudio) {
                        prevPlayVideoAsOfficialAudio = snap.playVideoAsOfficialAudio
                        playVideoAsOfficialAudio = snap.playVideoAsOfficialAudio
                        requestOfficialAudioSubstitution()
                    }
                    if (snap.playerArtworkVideoEnabled != prevPlayerArtworkVideoEnabled) {
                        prevPlayerArtworkVideoEnabled = snap.playerArtworkVideoEnabled
                        playerArtworkVideoEnabledCached = snap.playerArtworkVideoEnabled
                    }
                    if (snap.preferLocalFiles != prevPreferLocalFiles) {
                        prevPreferLocalFiles = snap.preferLocalFiles
                        preferLocalFilesCached = snap.preferLocalFiles
                    }
                    if (snap.upgradeDownloadedQualityOnWifi != prevUpgradeDownloadedQualityOnWifi) {
                        prevUpgradeDownloadedQualityOnWifi = snap.upgradeDownloadedQualityOnWifi
                        upgradeDownloadedQualityOnWifi = snap.upgradeDownloadedQualityOnWifi
                    }
                    if (showLyricsPref.value != snap.showLyrics) {
                        showLyricsPref.value = snap.showLyrics
                    }
                    if (audioNormalizationPref.value != snap.audioNormalization) {
                        audioNormalizationPref.value = snap.audioNormalization
                    }
                    if (snap.skipSilence != prevSkipSilence) {
                        prevSkipSilence = snap.skipSilence
                        userSkipSilenceEnabled = snap.skipSilence
                        applyEffectiveSkipSilence()
                    }
                    if (snap.pauseOnDeviceMute != prevPauseOnDeviceMute) {
                        prevPauseOnDeviceMute = snap.pauseOnDeviceMute
                        pauseOnDeviceMuteEnabled = snap.pauseOnDeviceMute
                        if (!snap.pauseOnDeviceMute) {
                            wasAutoPausedByDeviceMute = false
                            unregisterMuteRecoveryObserver()
                        } else {
                            handleDeviceMuteStateChanged()
                        }
                    }
                    if (snap.deviceMutePlaybackRecoveryVolumePercent != prevDeviceMuteRecoveryVolume) {
                        prevDeviceMuteRecoveryVolume = snap.deviceMutePlaybackRecoveryVolumePercent
                        deviceMutePlaybackRecoveryVolumePercent = snap.deviceMutePlaybackRecoveryVolumePercent
                    }
                    if (snap.autoStartOnBluetooth != prevAutoStartOnBluetooth) {
                        prevAutoStartOnBluetooth = snap.autoStartOnBluetooth
                        autoStartOnBluetoothEnabled = snap.autoStartOnBluetooth
                        if (snap.autoStartOnBluetooth) {
                            registerBluetoothReceiver()
                        } else {
                            unregisterBluetoothReceiver()
                        }
                    }
                    if (snap.crossfade != prevCrossfade) {
                        prevCrossfade = snap.crossfade
                        val config = snap.crossfade
                        autoDjEnabled = config.autoDj
                        autoDjStyle = config.autoDjStyle
                        crossfadeEnabled = config.enabled && !config.autoDj
                        enabledTransitionSections = config.enabledSections
                        updateAudioOffload(!transitionsEnabled)
                        if (!transitionsEnabled) {
                            crossfadeSuppressedMediaId = null
                        }
                        crossfadeDurationMs =
                            (config.durationSeconds.coerceIn(0f, 10f) * 1000f)
                                .roundToLong()
                                .coerceAtLeast(0L)
                        crossfadeGapless = config.gapless
                        if (::dualDeckPlayer.isInitialized) {
                            dualDeckPlayer.refreshGaplessChaining()
                        }
                        if (autoDjEnabled || (crossfadeEnabled && crossfadeDurationMs > 0L)) {
                            scheduleCrossfade()
                        } else {
                            cancelCrossfade(resetVolume = true, resetPauseAtEnd = true)
                        }
                    }
                    val playbackFade = snap.playbackFadeEnabled to snap.playbackFadeDurationMs
                    if (playbackFade != prevPlaybackFade) {
                        prevPlaybackFade = playbackFade
                        playbackFadeEnabled = snap.playbackFadeEnabled
                        playbackFadeDurationMs = snap.playbackFadeDurationMs
                        if (!snap.playbackFadeEnabled && microFadeController.isRunning) {
                            val activePhase = microFadeController.phase
                            microFadeController.cancel { applyEffectiveVolumeImmediately() }
                            if (::player.isInitialized && !isServiceDestroyed) {
                                when (activePhase) {
                                    app.vibra.playback.AudioFadePhase.FADING_OUT_TO_PAUSE -> {
                                        player.playWhenReady = false
                                    }
                                    app.vibra.playback.AudioFadePhase.FADING_OUT_TO_STOP -> {
                                        player.playWhenReady = false
                                        player.stop()
                                    }
                                    else -> Unit
                                }
                            }
                        }
                    }
                    if (snap.eqSettings != prevEqSettings) {
                        prevEqSettings = snap.eqSettings
                        desiredEqSettings.value = snap.eqSettings
                        // Vibra: push settings lock-free to in-process 10-band EQ DSP processors.
                        vibraEqualizerEngine.applyLiveSettings(snap.eqSettings)
                        if (::dualDeckPlayer.isInitialized) {
                            reconcileAudioEffectSession()
                        }
                    }
                    val smartTrimmer = snap.smartTrimmerEnabled to snap.maxSongCacheSizeMb
                    if (smartTrimmer != prevSmartTrimmer) {
                        prevSmartTrimmer = smartTrimmer
                        smartTrimmerJob?.cancel()
                        if (snap.smartTrimmerEnabled &&
                            snap.maxSongCacheSizeMb > 0 &&
                            snap.maxSongCacheSizeMb != -1
                        ) {
                            val bytesPerMb = 1024L * 1024L
                            val safeSizeMb =
                                snap.maxSongCacheSizeMb.toLong().coerceAtMost(Long.MAX_VALUE / bytesPerMb)
                            val limitBytes = safeSizeMb * bytesPerMb
                            smartTrimmerJob =
                                ioScope.launch {
                                    delay(300)
                                    trimPlayerCacheToBytes(limitBytes)
                                }
                        }
                    }
                    latestUseNowPlaying = snap.lastFmUseNowPlaying
                    val scrobbleDelays =
                        Triple(
                            snap.scrobbleDelayPercent,
                            snap.scrobbleMinSongDuration,
                            snap.scrobbleDelaySeconds,
                        )
                    latestScrobbleDelays = scrobbleDelays
                    if (snap.lastFmUseNowPlaying != prevLastFmUseNowPlaying) {
                        prevLastFmUseNowPlaying = snap.lastFmUseNowPlaying
                        scrobbleManager?.useNowPlaying = snap.lastFmUseNowPlaying
                    }
                    if (scrobbleDelays != prevScrobbleDelays) {
                        prevScrobbleDelays = scrobbleDelays
                        scrobbleManager?.let {
                            it.scrobbleDelayPercent = scrobbleDelays.first
                            it.minSongDuration = scrobbleDelays.second
                            it.scrobbleDelaySeconds = scrobbleDelays.third
                        }
                    }
                    if (snap.lastFmShouldEnable != prevLastFmShouldEnable) {
                        prevLastFmShouldEnable = snap.lastFmShouldEnable
                        val shouldEnable = snap.lastFmShouldEnable
                        lastFmEnableJob?.cancel()
                        lastFmEnableJob =
                            scope.launch {
                                delay(300)
                                if (shouldEnable && scrobbleManager == null) {
                                    val (delayPercent, minSongDuration, delaySeconds) = latestScrobbleDelays
                                    scrobbleManager =
                                        moe.rukamori.archivetune.utils.ScrobbleManager(
                                            ioScope,
                                            minSongDuration = minSongDuration,
                                            scrobbleDelayPercent = delayPercent,
                                            scrobbleDelaySeconds = delaySeconds,
                                        )
                                    scrobbleManager?.useNowPlaying = latestUseNowPlaying
                                } else if (!shouldEnable && scrobbleManager != null) {
                                    scrobbleManager?.destroy()
                                    scrobbleManager = null
                                }
                            }
                    }
                }
        }

        restorePersistedStateFromDisk()

        scope.launch {
            var lastSavedSignature: String? = null
            while (isActive) {
                delay(if (player.isPlaying) 15.seconds else 60.seconds)
                val count = player.mediaItemCount
                if (count > 0) {
                    val sig = "$count|${player.currentMediaItemIndex}|${player.currentMediaItem?.mediaId}|${player.currentPosition / 5_000L}"
                    if (sig != lastSavedSignature) {
                        lastSavedSignature = sig
                        saveQueueToDisk()
                    }
                }
            }
        }
    }

    private fun ensureScopesActive() {
        if (!scopeJob.isActive) {
            scopeJob = SupervisorJob()
        }
        if (!scope.isActive) {
            scope = CoroutineScope(Dispatchers.Main + scopeJob)
        }
        if (!ioScope.isActive) {
            ioScope = CoroutineScope(Dispatchers.IO + scopeJob)
        }

    }

    private fun cancelRestoredQueueHydration() {
        restoredQueueHydrationGeneration.incrementAndGet()
        isHydratingRestoredQueue = false
    }

    private suspend fun Queue.Status.filterPlaybackContent(
        hideExplicit: Boolean,
        hideVideo: Boolean,
    ): Queue.Status =
        filterExplicit(hideExplicit)
            .filterVideo(hideVideo)
            .filterBlockedArtists(loadBlockedArtistIds())

    private suspend fun List<MediaItem>.filterPlaybackContent(
        hideExplicit: Boolean,
        hideVideo: Boolean,
    ): List<MediaItem> =
        filterExplicit(hideExplicit)
            .filterVideo(hideVideo)
            .filterBlockedArtists(loadBlockedArtistIds())

    private suspend fun loadBlockedArtistIds(): Set<String> =
        withContext(Dispatchers.IO) {
            database.getBlockedArtistIds().toSet()
        }

    private fun removeBlockedArtistItems(updatedBlockedArtistIds: Set<String>) {
        if (updatedBlockedArtistIds.isEmpty() || player.mediaItemCount == 0) return

        removeQueueItems { metadata -> metadata.artists.any { it.id in updatedBlockedArtistIds } }
    }

    // Vibra: extracted so task-clear rebind can restore persisted QueueContentV2 without recreating the service.
    private fun restorePersistedStateFromDisk() {
        persistentQueueRestoreJob?.cancel()
        queueRestoreCompleted.value = false
        val startupRestoreGeneration = queueLoadGeneration
        persistentQueueRestoreJob =
            scope.launch(Dispatchers.IO) {
                runCatching {
                    playerInitialized.first { it }
                    val diskV2 = QueuePersistenceDisk(filesDir)
                    val savedV2 = diskV2.read()
                    if (startupRestoreGeneration != queueLoadGeneration) return@runCatching
                    if (savedV2 != null) {
                        isRestoringPersistentState = true
                        val hideExplicit = dataStore.get(HideExplicitKey, false)
                        val hideVideo = dataStore.get(HideVideoKey, false)
                        val blocked = loadBlockedArtistIds()
                        var retainedCurrent = true
                        try {
                            withContext(Dispatchers.Main) {
                                if (startupRestoreGeneration != queueLoadGeneration) return@withContext
                                retainedCurrent = (player as ProgressivePlayer).restore(savedV2.content.content, savedV2.checkpoint.currentUid,
                                    savedV2.checkpoint.player?.currentPosition ?: 0L) { metadata ->
                                    (!hideExplicit || !metadata.explicit) && (!hideVideo || !metadata.isMusicVideo) &&
                                        metadata.artists.none { it.id in blocked }
                                }
                                if (startupRestoreGeneration != queueLoadGeneration) return@withContext
                                currentQueue = savedV2.content.continuation.toContinuationQueue()
                                queueTitle = savedV2.content.continuation.title
                                currentMediaMetadata.value = player.currentMetadata
                            }
                            savedV2.checkpoint.player?.let {
                                restorePersistentPlayerState(
                                    if (retainedCurrent) it else it.copy(currentPosition = 0L),
                                    true,
                                    startupRestoreGeneration,
                                )
                            } ?: withContext(Dispatchers.Main) {
                                if (startupRestoreGeneration == queueLoadGeneration) {
                                    updateWidget()
                                }
                            }
                        } finally {
                            isRestoringPersistentState = false
                            withContext(Dispatchers.Main) { (player as ProgressivePlayer).awaitBackendUpdate(); queueRestoreCompleted.value = true }
                        }
                        return@launch
                    }
                    if (diskV2.isCleared()) { withContext(Dispatchers.Main) { (player as ProgressivePlayer).awaitBackendUpdate(); queueRestoreCompleted.value = true }; return@launch }
                    val persistedQueue = readPersistentObject<PersistQueue>(PERSISTENT_QUEUE_FILE)
                    val persistedPlayerState = readPersistentObject<PersistPlayerState>(PERSISTENT_PLAYER_STATE_FILE)

                    if (persistedQueue != null || persistedPlayerState != null) {
                        isRestoringPersistentState = true
                    }

                    var restoredQueue = false
                    try {
                        persistedQueue?.let { queue ->
                            restorePersistentQueue(queue, startupRestoreGeneration)
                            restoredQueue = true
                        }
                        persistedPlayerState?.let { playerState ->
                            restorePersistentPlayerState(playerState, restoredQueue, startupRestoreGeneration)
                        }
                    } finally {
                        isRestoringPersistentState = false
                    }
                }.onFailure { error ->
                    if (error is CancellationException) throw error
                    Timber.tag(TAG).w(error, "Failed to restore persisted queue, clearing data")
                    isRestoringPersistentState = false
                    cancelRestoredQueueHydration()
                    clearPersistedQueueFiles()
                }
                withContext(Dispatchers.Main) {
                    (player as ProgressivePlayer).awaitBackendUpdate()
                    queueRestoreCompleted.value = true
                }
            }
    }

    private fun hasPersistedQueueOnDisk(): Boolean {
        val diskV2 = QueuePersistenceDisk(filesDir)
        if (diskV2.exists()) return !diskV2.isCleared()
        return java.io.File(filesDir, PERSISTENT_QUEUE_FILE).exists()
    }

    private fun removeMusicVideoItems() {
        removeQueueItems { it.isMusicVideo }
    }

    private fun canSubstituteOfficialAudio(): Boolean = playVideoAsOfficialAudio

    private fun requestOfficialAudioSubstitution() {
        if (!canSubstituteOfficialAudio()) return
        officialAudioSubstitutionPending = true
        if (officialAudioSubstitutionJob?.isActive == true) return
        officialAudioSubstitutionJob =
            scope.launch {
                while (officialAudioSubstitutionPending) {
                    officialAudioSubstitutionPending = false
                    try {
                        substituteUpcomingOfficialAudio()
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (failure: Exception) {
                        Timber.tag("OfficialAudio").w(failure, "Failed to substitute official audio")
                    }
                }
            }
    }

    private suspend fun substituteUpcomingOfficialAudio() {
        val indices =
            listOf(player.currentMediaItemIndex, player.nextMediaItemIndex)
                .filter { it in 0 until player.mediaItemCount }
                .distinct()
        for (hintIndex in indices) {
            if (!canSubstituteOfficialAudio() || hintIndex !in 0 until player.mediaItemCount) return
            val video = player.getMediaItemAt(hintIndex)
            val substitute = officialAudioFor(video) ?: continue
            val index = findQueueItemIndex(video, hintIndex) ?: continue
            if (index == player.currentMediaItemIndex &&
                player.currentPosition > OFFICIAL_AUDIO_CURRENT_ITEM_SWAP_WINDOW_MS
            ) {
                continue
            }
            player.replaceMediaItem(index, substitute)
        }
    }

    private suspend fun officialAudioFor(video: MediaItem): MediaItem? {
        if (!canSubstituteOfficialAudio()) return null
        // Vibra: never re-substitute an already replaced official audio entry or external/local/podcast item.
        if (video.mediaId in officialAudioSources) return null
        val metadata = video.metadata?.takeIf { it.isMusicVideo && !it.isPodcast } ?: return null
        if (video.mediaId.isLocalMediaId() ||
            video.mediaId.startsWith(app.vibra.playback.ExternalAwareMediaSourceFactory.EXT_PREFIX)
        ) {
            return null
        }
        val uri = video.localConfiguration?.uri
        if (uri == null || uri.shouldBypassYouTubeResolver()) return null
        if (withContext(Dispatchers.IO) { downloadCache.isFullyCached(video.mediaId) }) return null
        val song =
            (officialAudioResolver.get().resolve(metadata) as? OfficialAudioResolver.Resolution.Available)?.song
                ?: return null
        if (!canSubstituteOfficialAudio()) return null
        val substitute = song.toMediaItem()
        officialAudioSources[substitute.mediaId] = video
        return substitute
    }

    private fun findQueueItemIndex(
        item: MediaItem,
        hintIndex: Int,
    ): Int? {
        val targetId = item.mediaId
        if (hintIndex in 0 until player.mediaItemCount && player.getMediaItemAt(hintIndex).mediaId == targetId) {
            return hintIndex
        }
        return (0 until player.mediaItemCount).firstOrNull { player.getMediaItemAt(it).mediaId == targetId }
    }

    // Vibra: fall back to the original music video if a substituted official audio track fails to play.
    private fun restoreOfficialAudioSource(): Boolean {
        val current = player.currentMediaItem ?: return false
        val currentIndex = player.currentMediaItemIndex
        if (currentIndex !in 0 until player.mediaItemCount) return false
        val originalVideo = officialAudioSources.remove(current.mediaId) ?: return false
        if (originalVideo.mediaId == current.mediaId) return false
        officialAudioResolver.get().markUnavailable(originalVideo.mediaId)
        Timber.tag("OfficialAudio").i("Falling back to %s after %s failed to play", originalVideo.mediaId, current.mediaId)
        player.replaceMediaItem(currentIndex, originalVideo)
        player.prepare()
        player.play()
        return true
    }

    private inline fun removeQueueItems(shouldRemove: (moe.rukamori.archivetune.models.MediaMetadata) -> Boolean) {
        val logical = player as ProgressivePlayer
        val removed = logical.queue.rows.filter { shouldRemove(it.metadata) }
        if (removed.isEmpty()) return
        removed.forEach { autoAddedMediaIds.remove(it.metadata.id) }
        logical.removeOccurrences(removed.mapTo(mutableSetOf()) { it.uid })
        if (player.mediaItemCount == 0) {
            cancelInfiniteQueueBootstrap()
            currentQueue = EmptyQueue
            queueTitle = null
        }
        currentMediaMetadata.value = player.currentMetadata.takeIf { player.mediaItemCount > 0 }
        updateWidget()
    }

    private suspend fun restorePersistentQueue(persistedQueue: PersistQueue, expectedQueueGeneration: Int) {
        cancelRestoredQueueHydration()
        val hydrationGeneration = restoredQueueHydrationGeneration.incrementAndGet()
        isHydratingRestoredQueue = true

        val itemQueue = persistedQueue.toQueue()
        val continuationQueue = persistedQueue.toContinuationQueue()
        val hideExplicit = dataStore.get(HideExplicitKey, false)
        val hideVideo = dataStore.get(HideVideoKey, false)
        val initialStatus =
            itemQueue
                .getInitialStatus()
                .filterPlaybackContent(hideExplicit, hideVideo)

        withContext(Dispatchers.Main) {
            if (hydrationGeneration != restoredQueueHydrationGeneration.get() || expectedQueueGeneration != queueLoadGeneration) {
                if (hydrationGeneration == restoredQueueHydrationGeneration.get()) isHydratingRestoredQueue = false
                return@withContext
            }
            currentQueue = continuationQueue
            queueTitle = initialStatus.title
            try {
                (player as ProgressivePlayer).load(initialStatus.items, initialStatus.mediaItemIndex, initialStatus.position, false)
                currentMediaMetadata.value = player.currentMetadata
                updateNotification()
                updateWidget() // Vibra
            } finally {
                if (hydrationGeneration == restoredQueueHydrationGeneration.get()) isHydratingRestoredQueue = false
            }
        }
    }

    private suspend fun restorePersistentPlayerState(
        playerState: PersistPlayerState,
        restoredQueue: Boolean,
        expectedQueueGeneration: Int,
    ) {
        withContext(Dispatchers.Main) {
            if (expectedQueueGeneration != queueLoadGeneration) return@withContext
            player.repeatMode = playerState.repeatMode
            player.shuffleModeEnabled = playerState.shuffleModeEnabled
            playerVolume.value = playerState.volume.coerceIn(0f, 1f)

            if (player.mediaItemCount > 0) {
                val index =
                    when {
                        restoredQueue -> {
                            player.currentMediaItemIndex.coerceIn(0, player.mediaItemCount - 1)
                        }

                        playerState.currentMediaItemIndex in 0 until player.mediaItemCount -> {
                            playerState.currentMediaItemIndex
                        }

                        else -> {
                            player.currentMediaItemIndex.coerceIn(0, player.mediaItemCount - 1)
                        }
                    }
                player.seekTo(index, playerState.currentPosition.coerceAtLeast(0L))
            }

            player.playWhenReady = false
            abandonAudioFocus()

            currentMediaMetadata.value = player.currentMetadata.takeIf { player.mediaItemCount > 0 }
            updateNotification()
            updateWidget() // Vibra
        }
    }

    private fun setupAudioFocusRequest() {
        audioFocusRequest =
            AudioFocusRequest
                .Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    android.media.AudioAttributes
                        .Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                ).setOnAudioFocusChangeListener(
                    { focusChange ->
                        handleAudioFocusChange(focusChange)
                    },
                    android.os.Handler(mainLooper),
                ).setAcceptsDelayedFocusGain(true)
                .build()
    }

    private fun onAudioOutputDeviceChanged() {
        if (!::player.isInitialized) return
        audioOutputResolver.refresh()
        val currentDevice = audioOutputResolver.activeAudioDevice.value
        if (currentDevice == lastActiveAudioDevice) return
        lastActiveAudioDevice = currentDevice
        // Only abort an active dual-deck mix on an actual media output device switch; leave
        // single-deck playback untouched so ExoPlayer/AudioTrack re-routes natively without pauses.
        if (isCrossfading) {
            cancelCrossfade(resetVolume = true, resetPauseAtEnd = true)
        }
    }

    private fun playbackAudioAttributes(): AudioAttributes =
        AudioAttributes
            .Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setAllowedCapturePolicy(C.ALLOW_CAPTURE_BY_ALL)
            .build()

    private fun calculateEffectivePlayerVolume(
        playerVolume: Float,
        normalizeFactor: Float,
        audioFocusVolumeFactor: Float,
    ): Float {
        val safePlayerVolume = playerVolume.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f
        val safeNormalizeFactor =
            normalizeFactor.takeIf { it.isFinite() }?.coerceIn(MIN_AUDIO_NORMALIZATION_FACTOR, MAX_AUDIO_NORMALIZATION_FACTOR) ?: 1f
        val safeAudioFocusVolumeFactor =
            audioFocusVolumeFactor.takeIf { it.isFinite() }?.coerceIn(MIN_AUDIO_FOCUS_VOLUME_FACTOR, 1f) ?: 1f
        return (safePlayerVolume * safeNormalizeFactor * safeAudioFocusVolumeFactor).coerceIn(0f, maxSafeGainFactor)
    }

    private fun currentEffectivePlayerVolume(): Float =
        calculateEffectivePlayerVolume(playerVolume.value, normalizeFactor.value, audioFocusVolumeFactor.value)

    private fun currentEffectivePlayerVolumeForMediaId(mediaId: String): Float {
        val targetNormalizeFactor =
            if (audioNormalizationEnabled) {
                audioNormalizationFactorCache[mediaId] ?: 1f
            } else {
                1f
            }
        return calculateEffectivePlayerVolume(playerVolume.value, targetNormalizeFactor, audioFocusVolumeFactor.value)
    }

    private fun updateEffectiveVolume(finalVolume: Float) {
        if (!::player.isInitialized) return
        if (microFadeController.isRunning) {
            // Keep live ReplayGain/normalization, AudioFocus ducking, and user volume synchronized
            // with the active fade scale instead of overwriting volume back to full level mid-fade.
            applyMicroFadeVolume(currentFadeTargetVolume() * microFadeController.currentScale)
            return
        }
        if (!shouldRampEffectiveVolume(finalVolume)) {
            applyEffectiveVolumeImmediately(finalVolume)
            return
        }

        val startVolume = player.volume.takeIf { it.isFinite() }?.coerceIn(0f, maxSafeGainFactor) ?: finalVolume
        val targetVolume =
            if (!isCastConnected()) {
                (playerVolume.value * audioFocusVolumeFactor.value).coerceIn(0f, 1f)
            } else {
                finalVolume.coerceIn(0f, maxSafeGainFactor)
            }
        if (abs(targetVolume - startVolume) <= EFFECTIVE_VOLUME_RAMP_MIN_DELTA) {
            applyEffectiveVolumeImmediately(finalVolume)
            return
        }

        effectiveVolumeRampJob?.cancel()
        effectiveVolumeRampJob =
            scope.launch {
                val durationMs =
                    if (targetVolume > startVolume) {
                        EFFECTIVE_VOLUME_RAMP_UP_MS
                    } else {
                        EFFECTIVE_VOLUME_RAMP_DOWN_MS
                    }
                val startedAtMs = android.os.SystemClock.elapsedRealtime()
                while (isActive) {
                    val elapsedMs = android.os.SystemClock.elapsedRealtime() - startedAtMs
                    val progress = (elapsedMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                    val easedProgress = progress * progress * (3f - (2f * progress))
                    val interpolatedVolume = startVolume + ((targetVolume - startVolume) * easedProgress)
                    applyEffectiveVolume(
                        finalVolume = interpolatedVolume,
                        masterOverride = if (!isCastConnected()) interpolatedVolume else null,
                    )
                    if (progress >= 1f) break
                    delay(EFFECTIVE_VOLUME_RAMP_FRAME_MS)
                }
                applyEffectiveVolume(
                    finalVolume = targetVolume,
                    masterOverride = if (!isCastConnected()) targetVolume else null,
                )
                effectiveVolumeRampJob = null
            }
    }

    private fun shouldRampEffectiveVolume(finalVolume: Float): Boolean {
        if (isCrossfading || microFadeController.isRunning) return false
        if (!shouldKeepPlaybackAudible()) return false
        if (!finalVolume.isFinite()) return false
        if (player.volume <= STUCK_MUTED_VOLUME_EPSILON) return false
        return true
    }

    private fun signalPlaybackFadeStateChanged() {
        playbackFadeSignal.value = playbackFadeSignal.value + 1L
    }

    private fun shouldApplyPlaybackFade(): Boolean =
        playbackFadeEnabled && !isCrossfading && !isCastConnected() && !isServiceDestroyed

    private fun currentMasterTargetVolume(): Float =
        (playerVolume.value * audioFocusVolumeFactor.value).coerceIn(0f, 1f)

    private fun currentFadeTargetVolume(): Float =
        if (::dualDeckPlayer.isInitialized && !isCastConnected()) {
            currentMasterTargetVolume()
        } else {
            currentEffectivePlayerVolume()
        }

    private fun applyMicroFadeVolume(volume: Float) {
        if (isServiceDestroyed || !::player.isInitialized || isCrossfading) return
        val clamped = volume.coerceIn(0f, maxSafeGainFactor)
        if (isCastConnected()) {
            player.volume = clamped.coerceIn(0f, 1f)
        } else {
            applyEffectiveVolume(
                finalVolume = clamped,
                masterOverride = clamped.coerceIn(0f, 1f),
            )
        }
    }

    private suspend fun awaitPlaybackAudibleStart(
        expectedMediaId: String? = null,
        allowPendingQueueLoad: Boolean = false,
    ): Boolean {
        if (isServiceDestroyed || !::player.isInitialized) return false
        return playbackFadeSignal
            .map {
                if (isServiceDestroyed || !::player.isInitialized) {
                    false
                } else {
                    val preparing = (player as? ProgressivePlayer)?.isPreparingSource == true
                    val loadingQueue = allowPendingQueueLoad && queueLoadJob?.isActive == true
                    val matchesExpected = expectedMediaId == null || player.currentMediaItem?.mediaId == expectedMediaId
                    when {
                        !preparing && matchesExpected && player.isPlaying -> true
                        !preparing && !loadingQueue &&
                            (
                                !player.playWhenReady ||
                                    player.playbackState == Player.STATE_IDLE ||
                                    player.playbackState == Player.STATE_ENDED
                            ) -> false
                        else -> null
                    }
                }
            }.first { it != null } == true
    }

    private fun prepareAndStartPlayerImmediately() {
        if (player.playbackState == Player.STATE_IDLE) {
            player.prepare()
        } else if (player.playbackState == Player.STATE_ENDED) {
            player.seekToDefaultPosition()
        }
        player.playWhenReady = true
    }

    /** Starts or resumes playback with a smooth 1.5 s fade-in when enabled. */
    fun playWithFade() {
        if (!::player.isInitialized || isServiceDestroyed) return
        if (!shouldApplyPlaybackFade()) {
            microFadeController.cancel { applyEffectiveVolumeImmediately() }
            prepareAndStartPlayerImmediately()
            return
        }
        effectiveVolumeRampJob?.cancel()
        effectiveVolumeRampJob = null
        if (microFadeController.isFadingOutToPauseOrStop) {
            microFadeController.fadeInPlay(
                resolveTargetVolume = ::currentFadeTargetVolume,
                applyVolume = ::applyMicroFadeVolume,
                startPlayback = { player.playWhenReady = true },
                durationMs = playbackFadeDurationMs,
                startFromCurrentScaleIfActive = true,
            )
            return
        }
        if ((player.playWhenReady && player.isPlaying && !microFadeController.isRunning) || microFadeController.isFadingIn) {
            return
        }
        microFadeController.fadeInPlay(
            resolveTargetVolume = ::currentFadeTargetVolume,
            applyVolume = ::applyMicroFadeVolume,
            startPlayback = ::prepareAndStartPlayerImmediately,
            durationMs = playbackFadeDurationMs,
            startFromCurrentScaleIfActive = false,
            awaitPlaybackReady = { awaitPlaybackAudibleStart() },
        )
    }

    /** Pauses playback with a smooth 1.5 s fade-out when enabled. */
    fun pauseWithFade() {
        if (!::player.isInitialized || isServiceDestroyed) return
        if (!shouldApplyPlaybackFade()) {
            microFadeController.cancel { applyEffectiveVolumeImmediately() }
            player.playWhenReady = false
            return
        }
        effectiveVolumeRampJob?.cancel()
        effectiveVolumeRampJob = null
        if (microFadeController.phase == app.vibra.playback.AudioFadePhase.FADING_OUT_TO_PAUSE) {
            return
        }
        if (player.isPlaying) {
            microFadeController.fadeOutAndPause(
                resolveTargetVolume = ::currentFadeTargetVolume,
                applyVolume = ::applyMicroFadeVolume,
                onFadeOutComplete = {
                    player.playWhenReady = false
                },
                durationMs = playbackFadeDurationMs,
            )
        } else {
            microFadeController.cancel { applyEffectiveVolumeImmediately() }
            player.playWhenReady = false
        }
    }

    /** Stops playback with a smooth 1.5 s fade-out when enabled. */
    fun stopWithFade() {
        if (!::player.isInitialized || isServiceDestroyed) return
        if (!shouldApplyPlaybackFade()) {
            microFadeController.cancel { applyEffectiveVolumeImmediately() }
            player.playWhenReady = false
            player.stop()
            return
        }
        effectiveVolumeRampJob?.cancel()
        effectiveVolumeRampJob = null
        if (microFadeController.phase == app.vibra.playback.AudioFadePhase.FADING_OUT_TO_STOP) {
            return
        }
        if (player.isPlaying) {
            microFadeController.fadeOutAndStop(
                resolveTargetVolume = ::currentFadeTargetVolume,
                applyVolume = ::applyMicroFadeVolume,
                onFadeOutComplete = {
                    player.playWhenReady = false
                    player.stop()
                },
                durationMs = playbackFadeDurationMs,
            )
        } else {
            microFadeController.cancel { applyEffectiveVolumeImmediately() }
            player.playWhenReady = false
            player.stop()
        }
    }

    /** Manual Play/Pause with a smooth 1.5 s fade (when enabled) that handles mid-fade reversal and ducking. */
    fun togglePlayPauseWithMicroFade() {
        if (!::player.isInitialized || isServiceDestroyed) return
        if (isCrossfading || isCastConnected()) {
            microFadeController.cancel { applyEffectiveVolumeImmediately() }
            player.togglePlayPause()
            return
        }
        if (microFadeController.isFadingOutToPauseOrStop) {
            playWithFade()
        } else if (player.playWhenReady) {
            pauseWithFade()
        } else {
            playWithFade()
        }
    }

    /** Jumps to a queue index and starts playback, applying fade-in if starting from paused/fading-out. */
    fun seekToQueueIndexAndPlay(index: Int) {
        if (!::player.isInitialized || isServiceDestroyed) return
        val shouldFadeIn = shouldApplyPlaybackFade() && (!player.isPlaying || microFadeController.isFadingOutToPauseOrStop)
        if (shouldFadeIn) {
            val targetMediaId = runCatching { player.getMediaItemAt(index).mediaId }.getOrNull()
            effectiveVolumeRampJob?.cancel()
            effectiveVolumeRampJob = null
            microFadeController.fadeInPlay(
                resolveTargetVolume = ::currentFadeTargetVolume,
                applyVolume = ::applyMicroFadeVolume,
                startPlayback = {
                    player.seekToDefaultPosition(index)
                    if (player.playbackState == Player.STATE_IDLE) {
                        player.prepare()
                    }
                    player.playWhenReady = true
                },
                durationMs = playbackFadeDurationMs,
                startFromCurrentScaleIfActive = false,
                awaitPlaybackReady = { awaitPlaybackAudibleStart(expectedMediaId = targetMediaId) },
            )
        } else {
            microFadeController.cancel { applyEffectiveVolumeImmediately() }
            player.seekToDefaultPosition(index)
            player.playWhenReady = true
        }
    }

    private fun armPlaybackFadeInForQueueLoad(
        expectedMediaId: String?,
        loadCompleteGate: kotlinx.coroutines.CompletableDeferred<Unit>,
    ) {
        if (!shouldApplyPlaybackFade()) return
        effectiveVolumeRampJob?.cancel()
        effectiveVolumeRampJob = null
        microFadeController.fadeInPlay(
            resolveTargetVolume = ::currentFadeTargetVolume,
            applyVolume = ::applyMicroFadeVolume,
            startPlayback = {},
            durationMs = playbackFadeDurationMs,
            startFromCurrentScaleIfActive = false,
            awaitPlaybackReady = {
                loadCompleteGate.await()
                awaitPlaybackAudibleStart(
                    expectedMediaId = expectedMediaId,
                    allowPendingQueueLoad = false,
                )
            },
        )
    }

    /** Manual skip with a short cancellable micro-fade to avoid abrupt audio cuts. */
    fun skipTrackWithMicroFade(action: () -> Unit) {
        if (!::player.isInitialized || isServiceDestroyed) return
        if (!playbackFadeEnabled || isCrossfading || isCastConnected()) {
            microFadeController.cancel { applyEffectiveVolumeImmediately() }
            action()
            return
        }
        effectiveVolumeRampJob?.cancel()
        effectiveVolumeRampJob = null
        microFadeController.fadeSkip(
            wasPlaying = player.isPlaying,
            resolveTargetVolume = ::currentFadeTargetVolume,
            applyVolume = ::applyMicroFadeVolume,
            performSkip = action,
        )
    }

    private fun applyEffectiveVolumeImmediately(finalVolume: Float = currentEffectivePlayerVolume()) {
        effectiveVolumeRampJob?.cancel()
        effectiveVolumeRampJob = null
        applyEffectiveVolume(finalVolume)
    }

    private fun normalizationFactorForMediaId(mediaId: String?): Float {
        if (!audioNormalizationEnabled || mediaId.isNullOrBlank()) return 1f
        val cached = audioNormalizationFactorCache[mediaId]
        val raw = cached ?: if (mediaId == currentMediaMetadata.value?.id) normalizeFactor.value else 1f
        return raw
            .takeIf { it.isFinite() }
            ?.coerceIn(MIN_AUDIO_NORMALIZATION_FACTOR, MAX_AUDIO_NORMALIZATION_FACTOR)
            ?: 1f
    }

    private fun applyEffectiveVolume(
        finalVolume: Float = currentEffectivePlayerVolume(),
        masterOverride: Float? = null,
    ) {
        val master = (masterOverride ?: (playerVolume.value * audioFocusVolumeFactor.value)).coerceIn(0f, 1f)
        if (isCrossfading && ::dualDeckPlayer.isInitialized) {
            // AudioTrack carries user volume * AudioFocus ducking; normalization & mix fader live in DjDeckDspProcessor.
            dualDeckPlayer.volume = master
            dualDeckPlayer.setMixGains(activeOutgoingDeckIndex, 1f, activeIncomingDeckIndex, 1f)
            return
        }
        crossfadeBaseVolume = finalVolume
        if (::dualDeckPlayer.isInitialized) {
            val activeNorm =
                if (audioNormalizationEnabled) {
                    normalizeFactor.value.takeIf { it.isFinite() }?.coerceIn(MIN_AUDIO_NORMALIZATION_FACTOR, MAX_AUDIO_NORMALIZATION_FACTOR)
                        ?: 1f
                } else {
                    1f
                }
            if (isCastConnected()) {
                player.volume = finalVolume
            } else {
                dualDeckPlayer.volume = master
                dualDeckPlayer.setMixGains(dualDeckPlayer.activeDeckIndex, 1f, dualDeckPlayer.standbyDeckIndex, 0f)
                deckDspProcessors[dualDeckPlayer.activeDeckIndex].requestDryBypass(normalizationGain = activeNorm)
                if (dualDeckPlayer.phase == app.vibra.dj.playback.DualDeckPhase.ARMED_STANDBY) {
                    deckDspProcessors[dualDeckPlayer.standbyDeckIndex].prepareStandbyMuted(
                        normalizationFactorForMediaId(activeTransitionTarget?.mediaId),
                    )
                } else {
                    deckDspProcessors[dualDeckPlayer.standbyDeckIndex].requestDryBypass(normalizationGain = 1f)
                }
            }
        } else if (::player.isInitialized) {
            player.volume = finalVolume
        }
    }

    private fun ensureAudiblePlaybackVolume(reason: String) {
        if (!::player.isInitialized) return
        if (isCrossfading || microFadeController.isRunning) return
        if (!shouldKeepPlaybackAudible()) return
        if (playerVolume.value <= 0f) return

        val expectedVolume =
            if (!isCastConnected()) {
                (playerVolume.value * audioFocusVolumeFactor.value).coerceIn(0f, 1f)
            } else {
                currentEffectivePlayerVolume()
            }
        if (expectedVolume <= MIN_AUDIBLE_EFFECTIVE_VOLUME) return
        if (player.volume > STUCK_MUTED_VOLUME_EPSILON) return

        Timber.tag(TAG).w(
            "Restoring muted primary player volume during active playback: reason=%s expected=%s actual=%s",
            reason,
            expectedVolume,
            player.volume,
        )
        applyEffectiveVolumeImmediately()
    }

    private fun updateAudiblePlaybackRecovery() {
        if (!::player.isInitialized || !shouldKeepPlaybackAudible()) {
            audiblePlaybackRecoveryJob?.cancel()
            audiblePlaybackRecoveryJob = null
            return
        }

        if (audiblePlaybackRecoveryJob?.isActive == true) return
        audiblePlaybackRecoveryJob =
            scope.launch {
                while (isActive && shouldKeepPlaybackAudible()) {
                    ensureAudiblePlaybackVolume("watchdog")
                    delay(AUDIBLE_PLAYBACK_VOLUME_CHECK_MS)
                }
                audiblePlaybackRecoveryJob = null
            }
    }

    private fun warmPreStartLeadMs(plan: app.vibra.dj.DjTransitionPlan?): Long {
        if (plan == null || !plan.beatMatched) return 0L
        val scaledInLeadMs =
            (app.vibra.dj.playback.PhaseSyncController.WARM_PRE_START_MS * plan.initialIncomingSpeed.toDouble()).roundToLong()
        return if (plan.inStartMs >= scaledInLeadMs) {
            app.vibra.dj.playback.PhaseSyncController.WARM_PRE_START_MS
        } else {
            0L
        }
    }

    private fun warmPreStartCueMs(plan: app.vibra.dj.DjTransitionPlan?): Long {
        if (plan == null) return 0L
        val leadOutMs = warmPreStartLeadMs(plan)
        if (leadOutMs <= 0L) return plan.inStartMs
        val scaledInLeadMs = (leadOutMs * plan.initialIncomingSpeed.toDouble()).roundToLong()
        return (plan.inStartMs - scaledInLeadMs).coerceAtLeast(0L)
    }

    private fun applyDualDeckMixDsp(
        progress: Float,
        outgoingNorm: Float,
        incomingNorm: Float,
        useAutoDjDsp: Boolean,
        djPlan: app.vibra.dj.DjTransitionPlan? = null,
    ) {
        if (!::dualDeckPlayer.isInitialized) return
        val master = (playerVolume.value * audioFocusVolumeFactor.value).coerceIn(0f, 1f)
        dualDeckPlayer.volume = master
        val clampedProgress = progress.coerceIn(0f, 1f)
        // Keep standby AudioTrack hard-muted at p=0 (and during warm pre-start), then unmute smoothly over 1.5%.
        val inTrackGain = if (clampedProgress <= 0f) 0f else (clampedProgress / 0.015f).coerceIn(0f, 1f)
        dualDeckPlayer.setMixGains(activeOutgoingDeckIndex, 1f, activeIncomingDeckIndex, inTrackGain)

        val outDsp = deckDspProcessors[activeOutgoingDeckIndex]
        val inDsp = deckDspProcessors[activeIncomingDeckIndex]
        // Smooth edge window: 0 at p=0 and p>=0.85, peaking at midpoint with gentle bell to avoid solo intro/outro boost.
        val compPhase = (clampedProgress / 0.85f).coerceIn(0f, 1f)
        val s = kotlin.math.sin(kotlin.math.PI * compPhase).toFloat()
        djTransitionBus.compensationStrength = s * s
        if (!useAutoDjDsp || djPlan == null) {
            val (outgoingGain, incomingGain) = app.vibra.dj.DjTransitionPlanner.equalPowerGains(clampedProgress)
            outDsp.setParams(
                app.vibra.dj.dsp.DjDeckDspProcessor.Params(
                    mode = app.vibra.dj.dsp.DjDeckDspProcessor.Mode.PLAIN_CROSSFADE,
                    normalizationGain = outgoingNorm,
                    dryFader = outgoingGain,
                ),
            )
            inDsp.setParams(
                app.vibra.dj.dsp.DjDeckDspProcessor.Params(
                    mode = app.vibra.dj.dsp.DjDeckDspProcessor.Mode.PLAIN_CROSSFADE,
                    normalizationGain = incomingNorm,
                    dryFader = incomingGain,
                ),
            )
        } else {
            val (outParams, inParams) =
                app.vibra.dj.DjTransitionPlanner.evaluateDspFrame(
                    plan = djPlan,
                    progress = clampedProgress,
                    outgoingNorm = outgoingNorm,
                    incomingNorm = incomingNorm,
                )
            outDsp.setParams(outParams)
            inDsp.setParams(inParams)
        }
    }

    fun pauseFromSleepTimer() {
        sleepTimer.clear()
        crossfadeTriggerJob?.cancel()
        crossfadeTriggerJob = null
        cancelCrossfade(resetVolume = true, resetPauseAtEnd = true)
        if (::player.isInitialized && shouldApplyPlaybackFade() && player.isPlaying) {
            effectiveVolumeRampJob?.cancel()
            effectiveVolumeRampJob = null
            microFadeController.fadeOutAndPause(
                resolveTargetVolume = ::currentFadeTargetVolume,
                applyVolume = ::applyMicroFadeVolume,
                onFadeOutComplete = {
                    player.pause()
                    player.playWhenReady = false
                    if (::dualDeckPlayer.isInitialized) {
                        dualDeckPlayer.pause()
                        dualDeckPlayer.playWhenReady = false
                    }
                },
                durationMs = playbackFadeDurationMs,
            )
            return
        }
        microFadeController.cancel { applyEffectiveVolumeImmediately() }
        player.pause()
        player.playWhenReady = false
        if (::dualDeckPlayer.isInitialized) {
            dualDeckPlayer.pause()
            dualDeckPlayer.playWhenReady = false
        }
    }

    private fun scheduleCrossfade() {
        if (!::player.isInitialized || !::dualDeckPlayer.isInitialized) return
        crossfadeTriggerJob?.cancel()
        crossfadeTriggerJob = null

        if (isCastConnected() || player.currentMetadata?.isPodcast == true) {
            if (!isCrossfading) dualDeckPlayer.resetToSingleDeck()
            return
        }

        if (isCrossfading) return
        if (!player.playWhenReady || sleepTimer.pauseWhenSongEnd) {
            dualDeckPlayer.resetToSingleDeck()
            return
        }

        val currentMediaId = player.currentMediaItem?.mediaId ?: return
        if (crossfadeSuppressedMediaId == currentMediaId) {
            dualDeckPlayer.resetToSingleDeck()
            return
        }
        if (crossfadeSuppressedMediaId != null) {
            crossfadeSuppressedMediaId = null
        }

        val target = resolveCrossfadeTarget()
        val duration = player.duration
        val effectiveDuration = effectiveCrossfadeDuration(duration)
        if (target == null || effectiveDuration == null) {
            dualDeckPlayer.resetToSingleDeck()
            return
        }

        val currentIndex = player.currentMediaItemIndex
        val defaultTriggerAt = duration - effectiveDuration - CROSSFADE_END_GUARD_MS
        val djMode = autoDjEnabled
        val prepareAheadMs = if (djMode) 22_000L else CROSSFADE_PREPARE_AHEAD_MS

        crossfadeTriggerJob =
            scope.launch {
                var hasPreWarmed = false
                var preWarmStartedAtMs = 0L
                var hasPreparedStandby = false
                // Vibra: track incoming music-video cover preload once per AutoDJ target.
                var preloadedIncomingCoverMediaId: String? = null
                var djAnalysisAttempts = 0
                var lastDjAnalysisAttemptMs = 0L
                var djNeedsUpgrade = false
                var djPlan: app.vibra.dj.DjTransitionPlan? = null
                var djPlanOutOk = false
                var djPlanInOk = false
                var djAnalysisJob: kotlinx.coroutines.Deferred<Quadruple<app.vibra.dj.DjTransitionPlan?, Boolean, Boolean, Boolean>>? = null
                val inItem = runCatching { player.getMediaItemAt(target.index) }.getOrNull()
                val inUri = inItem?.localConfiguration?.uri
                val inDur = inItem?.metadata?.duration?.takeIf { it > 0 }?.times(1_000L)
                val isLocalIncoming = inUri != null && (inUri.scheme == "file" || inUri.scheme == "content")
                try {
                    while (isActive) {
                        if (!transitionsEnabled || isCrossfading || isCastConnected()) return@launch
                        if (player.currentMediaItem?.mediaId != currentMediaId || player.currentMediaItemIndex != currentIndex) {
                            return@launch
                        }
                        if (player.playbackState == Player.STATE_IDLE || player.playbackState == Player.STATE_ENDED) {
                            return@launch
                        }

                        if (djAnalysisJob != null && djAnalysisJob.isCompleted) {
                            val result = runCatching { djAnalysisJob.getCompleted() }.getOrNull()
                            djAnalysisJob = null
                            if (result?.first != null) {
                                djPlan = result.first
                                djPlanOutOk = result.third
                                djPlanInOk = result.fourth
                            }
                            djNeedsUpgrade = result?.second == true
                            val cueMs = warmPreStartCueMs(djPlan)
                            if (cueMs > 0L && dualDeckPlayer.phase == app.vibra.dj.playback.DualDeckPhase.ARMED_STANDBY) {
                                val sec = dualDeckPlayer.standbyDeck
                                if (kotlin.math.abs(sec.currentPosition - cueMs) > 120L) {
                                    sec.seekTo(cueMs)
                                }
                            }
                            if (djPlan != null) {
                                val logMsg =
                                    String.format(
                                        Locale.US,
                                        "plan style=%s archetype=%s regime=%s mixMs=%d outStart=%d inStart=%d commit=%.2f vocalOverlapMs=%d harmony=%.2f outBpm=%s inBpm=%s outOk=%s inOk=%s fadeAware=%s echoOut=%s loop=%s brake=%s dropCue=%s earlyExit=%s upgrade=%s",
                                        djPlan.style.name,
                                        djPlan.archetype.name,
                                        djPlan.tempoRegime.name,
                                        djPlan.mixDurationMs,
                                        djPlan.outStartMs,
                                        djPlan.inStartMs,
                                        djPlan.commitProgress,
                                        djPlan.vocalOverlapMs,
                                        djPlan.harmonicScore,
                                        djPlan.outgoingBpm?.let { String.format(Locale.US, "%.1f", it) } ?: "-",
                                        djPlan.incomingBpm?.let { String.format(Locale.US, "%.1f", it) } ?: "-",
                                        djPlanOutOk,
                                        djPlanInOk,
                                        djPlan.isFadeAware,
                                        djPlan.useEchoOut,
                                        djPlan.useOutroLoop,
                                        djPlan.useVinylBrake,
                                        djPlan.dropAlignedCue,
                                        djPlan.structuralExitUsed,
                                        djNeedsUpgrade,
                                    )
                                Timber.tag("VibraAutoDJ").d(logMsg)
                                if (BuildConfig.DEBUG || BuildConfig.VERSION_NAME.contains("beta")) {
                                    android.util.Log.i("VibraAutoDJ", logMsg)
                                }
                            }
                        }

                        val currentPos = player.currentPosition.coerceAtLeast(0L)
                        val remainingToEnd = (duration - currentPos).coerceAtLeast(0L)
                        val warmLeadMs = warmPreStartLeadMs(djPlan)
                        val activeTriggerAt = ((djPlan?.outStartMs ?: defaultTriggerAt) - warmLeadMs).coerceAtLeast(0L)
                        val activeDuration = djPlan?.mixDurationMs ?: effectiveDuration
                        val remainingToTrigger = activeTriggerAt - currentPos

                        // Stage 1 (Auto DJ @ -85 s): pre-warm upcoming track head into playerCache.
                        if (djMode && !hasPreWarmed && !hasPreparedStandby && remainingToEnd <= 85_000L) {
                            hasPreWarmed = true
                            preWarmStartedAtMs = android.os.SystemClock.elapsedRealtime()
                            djCachePreWarmer?.preWarmHead(target.mediaId, inUri)
                        }

                        // Vibra: resolve incoming music-video square album cover ahead of AutoDJ approaching.
                        if (djMode &&
                            remainingToTrigger in 1L..AUTO_DJ_COVER_PRELOAD_LEAD_MS &&
                            preloadedIncomingCoverMediaId != target.mediaId
                        ) {
                            preloadedIncomingCoverMediaId = target.mediaId
                            preloadIncomingAutoDjCover(target.mediaId, inItem?.metadata)
                        }

                        if (djMode && remainingToTrigger in 1L..AUTO_DJ_CANVAS_FADE_LEAD_MS) {
                            val currentVisual = autoDjTransition.value
                            if (!currentVisual.active &&
                                (
                                    !currentVisual.approaching ||
                                        currentVisual.incomingMediaId != target.mediaId ||
                                        currentVisual.outgoingMediaId != currentMediaId
                                )
                            ) {
                                val outItem = player.currentMediaItem
                                val outMeta = currentMediaMetadata.value ?: outItem?.metadata
                                val inMeta = inItem?.metadata
                                autoDjTransition.value =
                                    app.vibra.domain.playback.AutoDjVisualTransition(
                                        active = false,
                                        approaching = true,
                                        outgoingMediaId = currentMediaId,
                                        outgoingTitle = outMeta?.title ?: outItem?.mediaMetadata?.title?.toString().orEmpty(),
                                        outgoingArtists = buildAutoDjArtists(outMeta, outItem),
                                        outgoingThumbnailUrl = resolveAutoDjCoverUrl(outMeta, outItem),
                                        incomingMediaId = target.mediaId,
                                        incomingTitle = inMeta?.title ?: inItem?.mediaMetadata?.title?.toString().orEmpty(),
                                        incomingArtists = buildAutoDjArtists(inMeta, inItem),
                                        incomingThumbnailUrl = resolveAutoDjCoverUrl(inMeta, inItem),
                                        durationMs = activeDuration,
                                    )
                            }
                        } else if (remainingToTrigger > AUTO_DJ_CANVAS_FADE_CANCEL_HYSTERESIS_MS) {
                            val currentVisual = autoDjTransition.value
                            if (currentVisual.approaching && !currentVisual.active) {
                                autoDjTransition.value = app.vibra.domain.playback.AutoDjVisualTransition()
                            }
                        }

                        // Stage 2 (Auto DJ): wait briefly for head pre-warm (even when scrubbing near end!)
                        // and allow spaced upgrade retries as cached bytes arrive (> 2.5 s before trigger).
                        val nowElapsedMs = android.os.SystemClock.elapsedRealtime()
                        val headReadyForAnalysis =
                            isLocalIncoming || (djCachePreWarmer?.hasCachedHead(target.mediaId) == true)
                        val preWarmElapsedMs =
                            if (preWarmStartedAtMs > 0L) {
                                nowElapsedMs - preWarmStartedAtMs
                            } else {
                                Long.MAX_VALUE
                            }
                        val preWarmGraceExpired = preWarmElapsedMs >= 3_500L || remainingToTrigger <= 6_000L
                        val retryCooldownElapsed =
                            lastDjAnalysisAttemptMs == 0L || (nowElapsedMs - lastDjAnalysisAttemptMs) >= 5_500L
                        val shouldStartInitialAnalysis =
                            djMode && djAnalysisAttempts == 0 && djAnalysisJob == null &&
                                ((remainingToEnd <= 65_000L && headReadyForAnalysis) ||
                                    (remainingToEnd <= 54_000L && preWarmGraceExpired))
                        val shouldRetryUpgrade =
                            djMode && djNeedsUpgrade && djAnalysisAttempts < 5 && djAnalysisJob == null &&
                                remainingToTrigger > 2_500L && retryCooldownElapsed &&
                                (headReadyForAnalysis || remainingToEnd <= 32_000L)
                        if (shouldStartInitialAnalysis || shouldRetryUpgrade) {
                            djAnalysisAttempts++
                            lastDjAnalysisAttemptMs = nowElapsedMs
                            djNeedsUpgrade = false
                            val decoder = djWindowDecoder
                            if (decoder != null) {
                                val outUri = player.currentMediaItem?.localConfiguration?.uri
                                val requestedMs = effectiveDuration
                                val activeStyle = autoDjStyle
                                djAnalysisJob =
                                    async(Dispatchers.Default) {
                                        val outAnalysis = decoder.analyzeTail(currentMediaId, outUri, duration)
                                        val inAnalysis = decoder.analyzeHead(target.mediaId, inUri, durationMs = inDur)
                                        val plan =
                                            app.vibra.dj.DjTransitionPlanner.plan(
                                                outgoingDurationMs = duration,
                                                incomingDurationMs = inDur,
                                                requestedDurationMs = requestedMs,
                                                outgoing = outAnalysis,
                                                incoming = inAnalysis,
                                                style = activeStyle,
                                                preferenceLookup = djPreferenceStore::biasFor,
                                            )
                                        val incomplete =
                                            outAnalysis == null || !outAnalysis.isCompleteWindow ||
                                                inAnalysis == null || !inAnalysis.isCompleteWindow
                                        Quadruple(plan, incomplete, outAnalysis != null, inAnalysis != null)
                                    }
                            }
                        }

                        // Stage 3 (@ -22 s before activeTriggerAt): give CachePreWarmer up to 3.5 s to fetch
                        // incoming head bytes when scrubbing near the end before cancelling it to arm deckB!
                        val canArmStandbyNow =
                            !djMode || headReadyForAnalysis || preWarmGraceExpired || remainingToTrigger <= 6_000L
                        if (!hasPreparedStandby && remainingToTrigger <= prepareAheadMs && canArmStandbyNow) {
                            djCachePreWarmer?.cancelAndJoinActive()
                            prepareStandbyDeckForTarget(target, cuePositionMs = warmPreStartCueMs(djPlan))
                            hasPreparedStandby = true
                        }
                        if (remainingToTrigger <= 0L) {
                            if (djPlan == null && djAnalysisJob != null) {
                                val inFlight = djAnalysisJob
                                val finished =
                                    kotlinx.coroutines.withTimeoutOrNull(250L) {
                                        runCatching { inFlight.await() }.getOrNull()
                                    }
                                if (finished?.first != null) {
                                    djPlan = finished.first
                                    djAnalysisJob = null
                                }
                            }
                            val finalPlan =
                                djPlan
                                    ?: if (djMode) {
                                        app.vibra.dj.DjTransitionPlanner.plan(
                                            outgoingDurationMs = duration,
                                            incomingDurationMs = null,
                                            requestedDurationMs = effectiveDuration,
                                            outgoing = null,
                                            incoming = null,
                                            style = autoDjStyle,
                                            preferenceLookup = djPreferenceStore::biasFor,
                                        )
                                    } else {
                                        null
                                    }
                            val loopExtendMs =
                                if (finalPlan?.useOutroLoop == true) {
                                    app.vibra.dj.DjTransitionPlanner.MAX_OUTRO_LOOP_EXTEND_MS
                                } else {
                                    0L
                                }
                            val adjustedDuration =
                                (duration - player.currentPosition - CROSSFADE_END_GUARD_MS + loopExtendMs)
                                    .coerceAtMost(finalPlan?.mixDurationMs ?: activeDuration)
                            if (adjustedDuration >= MIN_CROSSFADE_DURATION_MS) {
                                if (finalPlan != null && (BuildConfig.DEBUG || BuildConfig.VERSION_NAME.contains("beta"))) {
                                    android.util.Log.i(
                                        "VibraAutoDJ",
                                        String.format(
                                            Locale.US,
                                            "trigger style=%s archetype=%s regime=%s mixMs=%d pos=%d dur=%d inStart=%d outOk=%s inOk=%s loop=%s brake=%s",
                                            finalPlan.style.name,
                                            finalPlan.archetype.name,
                                            finalPlan.tempoRegime.name,
                                            adjustedDuration,
                                            player.currentPosition,
                                            duration,
                                            finalPlan.inStartMs,
                                            djPlanOutOk,
                                            djPlanInOk,
                                            finalPlan.useOutroLoop,
                                            finalPlan.useVinylBrake,
                                        ),
                                    )
                                }
                                startCrossfade(target, adjustedDuration, finalPlan)
                            }
                            return@launch
                        }

                        val sleepMs =
                            when {
                                remainingToTrigger > 5_000L -> 1_000L
                                remainingToTrigger > 1_000L -> 250L
                                else -> 50L
                            }.coerceAtMost(remainingToTrigger).coerceAtLeast(1L)
                        delay(sleepMs)
                    }
                } finally {
                    djAnalysisJob?.cancel()
                    djCachePreWarmer?.cancelActiveAsync()
                    if (!isCrossfading) {
                        val currentVisual = autoDjTransition.value
                        if (currentVisual.approaching && !currentVisual.active) {
                            autoDjTransition.value = app.vibra.domain.playback.AutoDjVisualTransition()
                        }
                    }
                }
            }
    }

    private fun resolveCrossfadeTarget(): CrossfadeTarget? {
        if (!transitionsEnabled || (!autoDjEnabled && crossfadeDurationMs <= 0L)) return null
        if (player.mediaItemCount == 0 || player.currentTimeline.isEmpty) return null
        if (player.playbackState == Player.STATE_IDLE || player.playbackState == Player.STATE_ENDED) return null

        val currentIndex = player.currentMediaItemIndex
        if (currentIndex !in 0 until player.mediaItemCount) return null

        val repeatCurrent = player.repeatMode == REPEAT_MODE_ONE
        val targetIndex = if (repeatCurrent) currentIndex else player.nextMediaItemIndex
        if (targetIndex == C.INDEX_UNSET || targetIndex !in 0 until player.mediaItemCount) return null
        if (!repeatCurrent && targetIndex == currentIndex) return null

        val currentItem = player.getMediaItemAt(currentIndex)
        val targetItem = player.getMediaItemAt(targetIndex)
        if (currentItem.metadata?.isPodcast == true || targetItem.metadata?.isPodcast == true) return null
        val sameAlbum = !repeatCurrent && isGaplessAlbumTransition(currentItem, targetItem)
        val section = app.vibra.dj.TransitionSectionPolicy.classifyQueue(currentQueue, sameAlbum)
        if (
            !app.vibra.dj.TransitionSectionPolicy.isTransitionAllowed(
                section = section,
                enabledSections = enabledTransitionSections,
                repeatCurrent = repeatCurrent,
                isSameAlbumConsecutive = sameAlbum,
                gaplessAlbumGuard = crossfadeGapless,
            )
        ) {
            return null
        }

        return CrossfadeTarget(
            index = targetIndex,
            mediaId = targetItem.mediaId,
            occurrenceUid = (player as? ProgressivePlayer)?.queue?.rows?.getOrNull(targetIndex)?.uid,
        )
    }

    private fun effectiveCrossfadeDuration(duration: Long): Long? {
        if (duration == C.TIME_UNSET || duration <= 0L) return null
        val maxDuration = duration - CROSSFADE_END_GUARD_MS
        if (maxDuration < MIN_CROSSFADE_DURATION_MS) return null
        val desiredMs =
            if (autoDjEnabled) {
                app.vibra.dj.DjTransitionPlanner.DEFAULT_DJ_DURATION_MS
            } else {
                crossfadeDurationMs
            }
        return desiredMs
            .coerceAtLeast(MIN_CROSSFADE_DURATION_MS)
            .coerceAtMost(maxDuration)
    }

    private fun isGaplessAlbumTransition(
        currentItem: MediaItem,
        targetItem: MediaItem,
    ): Boolean {
        val currentAlbum =
            currentItem.metadata
                ?.album
                ?.id
                ?.takeIf { it.isNotBlank() }
                ?: currentItem.metadata
                    ?.album
                    ?.title
                    ?.takeIf { it.isNotBlank() }
                ?: currentItem.mediaMetadata.albumTitle
                    ?.toString()
                    ?.takeIf { it.isNotBlank() }
        val targetAlbum =
            targetItem.metadata
                ?.album
                ?.id
                ?.takeIf { it.isNotBlank() }
                ?: targetItem.metadata
                    ?.album
                    ?.title
                    ?.takeIf { it.isNotBlank() }
                ?: targetItem.mediaMetadata.albumTitle
                    ?.toString()
                    ?.takeIf { it.isNotBlank() }
        return currentAlbum != null && currentAlbum == targetAlbum
    }

    private fun createDeckExoPlayer(deckIndex: Int): ExoPlayer =
        ExoPlayer
            .Builder(this)
            .setMediaSourceFactory(createMediaSourceFactory())
            .setRenderersFactory(createRenderersFactory(deckIndex))
            .setLoadControl(createPrimaryLoadControl())
            .setTrackSelector(
                DefaultTrackSelector(this, SafeTrackSelectionFactory()).apply {
                    parameters = parameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
                },
            ).setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setAudioAttributes(playbackAudioAttributes(), false)
            .setSeekBackIncrementMs(5000)
            .setSeekForwardIncrementMs(5000)
            .setDeviceVolumeControlEnabled(true)
            .build()
            .apply {
                setOffloadEnabled(false)
            }

    private fun resolveDualDeckCanonicalTargetIndex(target: CrossfadeTarget): Int {
        if (!::dualDeckPlayer.isInitialized) return C.INDEX_UNSET
        val count = dualDeckPlayer.mediaItemCount
        if (count <= 0) return C.INDEX_UNSET
        target.occurrenceUid?.let { uid ->
            for (i in 0 until count) {
                val itemUid =
                    dualDeckPlayer.getMediaItemAt(i)
                        .mediaMetadata
                        .extras
                        ?.getLong(app.vibra.playback.ProgressivePlayer.ENTRY_UID, -1L)
                if (itemUid == uid) return i
            }
        }
        val currentIdx = dualDeckPlayer.currentMediaItemIndex
        if (dualDeckPlayer.repeatMode == REPEAT_MODE_ONE &&
            currentIdx in 0 until count &&
            dualDeckPlayer.getMediaItemAt(currentIdx).mediaId == target.mediaId
        ) {
            return currentIdx
        }
        val nextIdx = dualDeckPlayer.nextMediaItemIndex
        if (nextIdx in 0 until count && dualDeckPlayer.getMediaItemAt(nextIdx).mediaId == target.mediaId) {
            return nextIdx
        }
        for (i in 0 until count) {
            if (dualDeckPlayer.getMediaItemAt(i).mediaId == target.mediaId) return i
        }
        return C.INDEX_UNSET
    }

    private fun prepareStandbyDeckForTarget(
        target: CrossfadeTarget,
        cuePositionMs: Long = 0L,
    ): ExoPlayer? {
        if (!::dualDeckPlayer.isInitialized || isCastConnected()) return null
        cancelQualityHotSwap()
        val canonicalIdx = resolveDualDeckCanonicalTargetIndex(target)
        if (canonicalIdx == C.INDEX_UNSET) return null
        val targetItem =
            runCatching { dualDeckPlayer.getMediaItemAt(canonicalIdx) }
                .getOrNull()
                ?.takeIf { it.mediaId == target.mediaId }
                ?: return null

        preloadAudioNormalizationFactor(target.mediaId)
        activeTransitionTarget = target
        // Enable passive RMS metering on the active deck ahead of mix start so baselineRms is exact.
        val activeIdx = dualDeckPlayer.activeDeckIndex
        val standbyIdx = dualDeckPlayer.standbyDeckIndex
        val outNorm = normalizationFactorForMediaId(player.currentMediaItem?.mediaId)
        val inNorm = normalizationFactorForMediaId(target.mediaId)
        deckDspProcessors[activeIdx].setParams(
            app.vibra.dj.dsp.DjDeckDspProcessor.Params(
                mode = app.vibra.dj.dsp.DjDeckDspProcessor.Mode.PLAIN_CROSSFADE,
                normalizationGain = outNorm,
                dryFader = 1f,
            ),
        )
        // Mute standby DSP BEFORE armStandbyDeck() so every pre-decoded prepare() frame is exact digital silence.
        deckDspProcessors[standbyIdx].prepareStandbyMuted(inNorm)
        return if (dualDeckPlayer.armStandbyDeck(canonicalIdx, targetItem, cuePositionMs)) {
            dualDeckPlayer.standbyDeck
        } else {
            null
        }
    }

    private fun startCrossfade(
        target: CrossfadeTarget,
        durationMs: Long,
        djPlan: app.vibra.dj.DjTransitionPlan? = null,
    ) {
        if (isCrossfading || !transitionsEnabled || isCastConnected() || !::dualDeckPlayer.isInitialized) return

        val canonicalTargetIdx = resolveDualDeckCanonicalTargetIndex(target)
        if (canonicalTargetIdx == C.INDEX_UNSET) return
        val targetItem =
            runCatching { dualDeckPlayer.getMediaItemAt(canonicalTargetIdx) }.getOrNull() ?: return
        val incomingPlayer = prepareStandbyDeckForTarget(target, cuePositionMs = warmPreStartCueMs(djPlan)) ?: return
        val outgoingMediaId = player.currentMediaItem?.mediaId ?: return

        if (microFadeController.isFadingOutToPauseOrStop) return
        if (microFadeController.isRunning) {
            microFadeController.cancel { applyEffectiveVolumeImmediately() }
        }
        crossfadeTriggerJob?.cancel()
        crossfadeTriggerJob = null
        crossfadeJob?.cancel()
        crossfadeJob =
            scope.launch {
                isCrossfading = true
                crossfadeProgress = 0f
                crossfadeOutgoingMediaId = outgoingMediaId
                crossfadeBaseVolume = currentEffectivePlayerVolumeForMediaId(outgoingMediaId)
                crossfadeIncomingBaseVolume = currentEffectivePlayerVolumeForMediaId(target.mediaId)
                crossfadePlaybackRequested = player.playWhenReady
                // Vibra: settle prior completed Auto DJ transition (including short tracks reaching their own outro)
                // and snapshot this transition for P3 learning.
                settlePendingDjOutcomeIfPlayed(forceCompleteForMediaId = outgoingMediaId)
                activeDjObservation =
                    if (djPlan != null && autoDjEnabled) {
                        app.vibra.dj.DjTransitionObservation(
                            bucket = djPlan.acousticBucket,
                            mixDurationMs = djPlan.mixDurationMs,
                            introSkippedMs = djPlan.introSkippedMs,
                            maxSpeedShiftPct =
                                maxOf(
                                    kotlin.math.abs(djPlan.initialIncomingSpeed - 1f),
                                    kotlin.math.abs(djPlan.outgoingTargetSpeed - 1f),
                                ),
                            usedClubFx = djPlan.useEchoOut || djPlan.useVinylBrake || djPlan.useOutroLoop,
                            dropAlignedCue = djPlan.dropAlignedCue,
                        )
                    } else {
                        null
                    }

                val outDeckIdx = dualDeckPlayer.activeDeckIndex
                val inDeckIdx = dualDeckPlayer.standbyDeckIndex
                activeOutgoingDeckIndex = outDeckIdx
                activeIncomingDeckIndex = inDeckIdx
                val outDsp = deckDspProcessors[outDeckIdx]
                val inDsp = deckDspProcessors[inDeckIdx]
                val outgoingPlayer = dualDeckPlayer.activeDeck

                try {
                    val requiredBufferedMs = requiredCrossfadeStartBufferMs(durationMs)
                    if (!awaitCrossfadePlayerReady(incomingPlayer, CROSSFADE_READY_TIMEOUT_MS, requiredBufferedMs)) {
                        abortCrossfadeAndResumePrimary("standby_deck_not_ready")
                        return@launch
                    }

                    val hasMovedToAnotherMediaItem = player.currentMediaItem?.mediaId != outgoingMediaId
                    if (!crossfadePlaybackRequested || isCastConnected()) {
                        cancelCrossfade(resetVolume = true, resetPauseAtEnd = true)
                        return@launch
                    }
                    if (hasMovedToAnotherMediaItem) {
                        cancelCrossfade(resetVolume = true, resetPauseAtEnd = true)
                        scheduleCrossfade()
                        return@launch
                    }
                    if (player.playbackState == Player.STATE_IDLE || player.playbackState == Player.STATE_ENDED) {
                        abortCrossfadeAndResumePrimary("primary_ended_before_transition_start")
                        return@launch
                    }

                    val currentDuration = player.duration
                    val loopExtendMs =
                        if (djPlan?.useOutroLoop == true) {
                            app.vibra.dj.DjTransitionPlanner.MAX_OUTRO_LOOP_EXTEND_MS
                        } else {
                            0L
                        }
                    val remainingDurationMs =
                        (
                            if (currentDuration != C.TIME_UNSET) {
                                (currentDuration - player.currentPosition + loopExtendMs).coerceAtLeast(0L)
                            } else {
                                durationMs
                            }
                        ).coerceAtMost(durationMs)
                    if (remainingDurationMs < MIN_CROSSFADE_DURATION_MS) {
                        abortCrossfadeAndResumePrimary("standby_deck_ready_too_late")
                        return@launch
                    }

                    val useAutoDjDsp = djPlan != null
                    val beatMatched = djPlan?.beatMatched == true
                    val initialDjSpeed = djPlan?.initialIncomingSpeed ?: 1f
                    val inCueMs = djPlan?.inStartMs ?: 0L
                    val outStartMs = djPlan?.outStartMs ?: outgoingPlayer.currentPosition.coerceAtLeast(0L)
                    val commitProgress = djPlan?.commitProgress ?: 1.0f
                    val outNorm = ensureNormalizationFactorLoaded(outgoingMediaId, djPlan?.outgoingLufs)
                    val inNorm = ensureNormalizationFactorLoaded(target.mediaId, djPlan?.incomingLufs)
                    val warmPreStartMs = warmPreStartLeadMs(djPlan)
                    val preStartCueMs = warmPreStartCueMs(djPlan)

                    if (!dualDeckPlayer.beginPreCommitMix(canonicalTargetIdx, targetItem, outStartMs, initialDjSpeed)) {
                        abortCrossfadeAndResumePrimary("dual_deck_state_rejected")
                        return@launch
                    }

                    // Capture real measured RMS of outgoing track BEFORE resetting the bus!
                    val preMixRms = djTransitionBus.getDeckRms(outDeckIdx)
                    djTransitionBus.reset()
                    if (preMixRms > 0.01f) {
                        djTransitionBus.setTargetBusRms(preMixRms)
                        djTransitionBus.compensationActive = true
                        djTransitionBus.compensationStrength = 0f
                    }

                    // CRITICAL ORDER:
                    // 1. Keep incoming DSP strictly muted (dryFader=0f) & AudioTrack volume at 0f BEFORE seek/play!
                    if (djPlan != null) {
                        val (_, inParamsAtZero) =
                            app.vibra.dj.DjTransitionPlanner.evaluateDspFrame(djPlan, 0f, outNorm, inNorm)
                        inDsp.setParams(
                            inParamsAtZero.copy(
                                dryFader = 0f,
                                echoSendGain = 0f,
                                echoWetReturnGain = 0f,
                            ),
                        )
                    } else {
                        inDsp.prepareStandbyMuted(inNorm)
                    }
                    // 2. Apply p=0 DSP with AudioTrack gain=0f on incomingDeck before seeking/starting incomingPlayer.
                    applyDualDeckMixDsp(0f, outNorm, inNorm, useAutoDjDsp, djPlan)
                    if (preStartCueMs > 0L && kotlin.math.abs(incomingPlayer.currentPosition - preStartCueMs) > 120L) {
                        incomingPlayer.seekTo(preStartCueMs)
                    }
                    incomingPlayer.playWhenReady = crossfadePlaybackRequested
                    if (crossfadePlaybackRequested) {
                        incomingPlayer.play()
                    }

                    val emitAutoDjVisual = autoDjEnabled || useAutoDjDsp
                    val outMeta = currentMediaMetadata.value ?: outgoingPlayer.currentMediaItem?.metadata
                    val inMeta = targetItem.metadata
                    val outgoingTitle =
                        outMeta?.title
                            ?: outgoingPlayer.currentMediaItem?.mediaMetadata?.title?.toString().orEmpty()
                    val outgoingArtists = buildAutoDjArtists(outMeta, outgoingPlayer.currentMediaItem)
                    // Vibra: resolve enriched/square album covers for AutoDJ decks + kick off preload if needed.
                    if (emitAutoDjVisual) {
                        preloadIncomingAutoDjCover(target.mediaId, inMeta)
                    }
                    val outgoingThumbUrl = resolveAutoDjCoverUrl(outMeta, outgoingPlayer.currentMediaItem)
                    val incomingTitle =
                        inMeta?.title
                            ?: targetItem.mediaMetadata.title?.toString().orEmpty()
                    val incomingArtists = buildAutoDjArtists(inMeta, targetItem)
                    val incomingThumbUrl = resolveAutoDjCoverUrl(inMeta, targetItem)
                    if (emitAutoDjVisual && !autoDjTransition.value.approaching && !autoDjTransition.value.active) {
                        autoDjTransition.value =
                            app.vibra.domain.playback.AutoDjVisualTransition(
                                active = false,
                                approaching = true,
                                outgoingMediaId = outgoingMediaId,
                                outgoingTitle = outgoingTitle,
                                outgoingArtists = outgoingArtists,
                                outgoingThumbnailUrl = outgoingThumbUrl,
                                incomingMediaId = target.mediaId,
                                incomingTitle = incomingTitle,
                                incomingArtists = incomingArtists,
                                incomingThumbnailUrl = incomingThumbUrl,
                                durationMs = remainingDurationMs,
                            )
                    }

                    // Warm Silent Pre-Start (400 ms): AudioTrack + SonicAudioProcessor wake up and
                    // stabilize silently before Beat 1 of the mix begins.
                    val phaseSyncController =
                        if (beatMatched) {
                            app.vibra.dj.playback.PhaseSyncController(
                                outStartMs = outStartMs,
                                inStartMs = inCueMs,
                                beatPeriodMs = djPlan.outgoingBeatPeriodMs ?: 500.0,
                                initialIncomingSpeed = initialDjSpeed,
                            )
                        } else {
                            null
                        }
                    if (warmPreStartMs > 0L && crossfadePlaybackRequested) {
                        val preStartBegin = android.os.SystemClock.elapsedRealtime()
                        while (isActive &&
                            android.os.SystemClock.elapsedRealtime() - preStartBegin < warmPreStartMs + 200L &&
                            outgoingPlayer.currentPosition < outStartMs
                        ) {
                            if (isCastConnected() || player.currentMediaItem?.mediaId != outgoingMediaId) break
                            val preSync =
                                phaseSyncController?.update(
                                    wallMs = android.os.SystemClock.elapsedRealtime(),
                                    outPosMs = outgoingPlayer.currentPosition.coerceAtLeast(0L),
                                    inPosMs = incomingPlayer.currentPosition.coerceAtLeast(0L),
                                    baseIncomingSpeed = initialDjSpeed,
                                    outgoingSpeed = 1.0f,
                                    progress = 0f,
                                )
                            if (preSync != null) {
                                dualDeckPlayer.setStandbyDjSpeedRatio(preSync)
                            }
                            delay(16L)
                        }
                    }

                    var committed = false
                    var elapsedMs = 0L
                    var lastTickMs = android.os.SystemClock.elapsedRealtime()
                    var lastOutSpeed = 1.0f
                    var lastOutSpeedUpdateMs = -1L
                    var lastLoopInSpeed = initialDjSpeed
                    var lastLoopInSpeedUpdateMs = -1L
                    val visualTransitionId = if (emitAutoDjVisual) ++autoDjVisualSeq else 0L
                    if (emitAutoDjVisual) {
                        // Vibra: re-resolve covers right before frame 0 of active so any preload
                        // that completed during the 400 ms warm pre-start is captured before Deck B spins.
                        val activeOutgoingThumbUrl =
                            resolveAutoDjCoverUrl(outMeta, outgoingPlayer.currentMediaItem) ?: outgoingThumbUrl
                        val activeIncomingThumbUrl =
                            resolveAutoDjCoverUrl(inMeta, targetItem) ?: incomingThumbUrl
                        autoDjTransition.value =
                            app.vibra.domain.playback.AutoDjVisualTransition(
                                active = true,
                                approaching = false,
                                transitionId = visualTransitionId,
                                outgoingMediaId = outgoingMediaId,
                                outgoingTitle = outgoingTitle,
                                outgoingArtists = outgoingArtists,
                                outgoingThumbnailUrl = activeOutgoingThumbUrl,
                                incomingMediaId = target.mediaId,
                                incomingTitle = incomingTitle,
                                incomingArtists = incomingArtists,
                                incomingThumbnailUrl = activeIncomingThumbUrl,
                                progress = 0f,
                                durationMs = remainingDurationMs,
                                resolution = app.vibra.domain.playback.AutoDjTransitionResolution.NONE,
                            )
                    }
                    while (isActive && elapsedMs < remainingDurationMs) {
                        if (isCastConnected()) {
                            cancelCrossfade(resetVolume = true, resetPauseAtEnd = true)
                            return@launch
                        }
                        if (!committed && player.currentMediaItem?.mediaId != outgoingMediaId) {
                            cancelCrossfade(resetVolume = true, resetPauseAtEnd = true)
                            scheduleCrossfade()
                            return@launch
                        }

                        val nowMs = android.os.SystemClock.elapsedRealtime()
                        if (crossfadePlaybackRequested && !dualDeckPlayer.stateMachine.pausedDuringPreCommit) {
                            elapsedMs = (elapsedMs + (nowMs - lastTickMs)).coerceAtMost(remainingDurationMs)
                            crossfadeProgress =
                                (elapsedMs.toFloat() / remainingDurationMs.toFloat()).coerceIn(0f, 1f)
                            if (emitAutoDjVisual) {
                                autoDjTransition.value =
                                    autoDjTransition.value.copy(progress = crossfadeProgress, paused = false)
                            }
                            val liveOutNorm = normalizationFactorForMediaId(outgoingMediaId)
                            val liveInNorm = normalizationFactorForMediaId(target.mediaId)
                            applyDualDeckMixDsp(
                                progress = crossfadeProgress,
                                outgoingNorm = liveOutNorm,
                                incomingNorm = liveInNorm,
                                useAutoDjDsp = useAutoDjDsp,
                                djPlan = djPlan,
                            )
                            if (beatMatched) {
                                val outSpeed =
                                    app.vibra.dj.DjTransitionPlanner.outgoingSpeedAtProgress(djPlan, crossfadeProgress)
                                val elapsedOutUpdate =
                                    if (lastOutSpeedUpdateMs < 0L) Long.MAX_VALUE else nowMs - lastOutSpeedUpdateMs
                                if (kotlin.math.abs(outSpeed - lastOutSpeed) >= app.vibra.dj.playback.PhaseSyncController.MIN_SPEED_DELTA &&
                                    elapsedOutUpdate >= app.vibra.dj.playback.PhaseSyncController.MIN_SONIC_UPDATE_INTERVAL_MS
                                ) {
                                    lastOutSpeed = outSpeed
                                    lastOutSpeedUpdateMs = nowMs
                                    if (committed) {
                                        dualDeckPlayer.setStandbyDjSpeedRatio(outSpeed)
                                    } else {
                                        dualDeckPlayer.setActiveDjSpeedRatio(outSpeed)
                                    }
                                }
                                val baseInSpeed =
                                    app.vibra.dj.DjTransitionPlanner.incomingSpeedAtProgress(djPlan, crossfadeProgress)
                                // Vibra: once outro beat looping locks, stop reading outgoingPlayer.currentPosition
                                // for phase error since the looped audio is frozen to an exact bar period (and may pass EOF).
                                val loopLocked =
                                    djPlan.useOutroLoop && crossfadeProgress >= djPlan.outroLoopStartProgress
                                val syncedInSpeed =
                                    if (loopLocked) {
                                        val elapsedInUpdate =
                                            if (lastLoopInSpeedUpdateMs < 0L) Long.MAX_VALUE else nowMs - lastLoopInSpeedUpdateMs
                                        val shouldPushLoopSpeed =
                                            (kotlin.math.abs(baseInSpeed - lastLoopInSpeed) >= app.vibra.dj.playback.PhaseSyncController.MIN_SPEED_DELTA &&
                                                elapsedInUpdate >= app.vibra.dj.playback.PhaseSyncController.MIN_SONIC_UPDATE_INTERVAL_MS) ||
                                                (crossfadeProgress >= 0.98f && kotlin.math.abs(baseInSpeed - lastLoopInSpeed) >= 0.001f)
                                        if (shouldPushLoopSpeed) {
                                            lastLoopInSpeed = baseInSpeed
                                            lastLoopInSpeedUpdateMs = nowMs
                                            baseInSpeed
                                        } else {
                                            null
                                        }
                                    } else {
                                        phaseSyncController?.update(
                                            wallMs = nowMs,
                                            outPosMs = outgoingPlayer.currentPosition.coerceAtLeast(0L),
                                            inPosMs = incomingPlayer.currentPosition.coerceAtLeast(0L),
                                            baseIncomingSpeed = baseInSpeed,
                                            outgoingSpeed = lastOutSpeed,
                                            progress = crossfadeProgress,
                                            forceCommitSpeed = crossfadeProgress >= 0.98f,
                                        )?.also {
                                            lastLoopInSpeed = it
                                            lastLoopInSpeedUpdateMs = nowMs
                                        }
                                    }
                                if (syncedInSpeed != null) {
                                    if (committed) {
                                        dualDeckPlayer.setActiveDjSpeedRatio(syncedInSpeed)
                                    } else {
                                        dualDeckPlayer.setStandbyDjSpeedRatio(syncedInSpeed)
                                    }
                                }
                            }

                            // Atomic A/B role swap at Musical Commit Point: ZERO seek, ZERO handoff repeat!
                            if (!committed && crossfadeProgress >= commitProgress && commitProgress < 1.0f) {
                                if (algo.active) algo.signals.noteAdvance(app.vibra.algo.signal.AdvanceCause.CROSSFADE) // Vibra
                                if (!dualDeckPlayer.commitRoleSwap(hasTailRemaining = true)) {
                                    abortCrossfadeAndResumePrimary("commit_role_swap_failed")
                                    return@launch
                                }
                                committed = true
                                currentMediaMetadata.value = player.currentMetadata
                            }
                        } else if (emitAutoDjVisual && !autoDjTransition.value.paused) {
                            autoDjTransition.value = autoDjTransition.value.copy(paused = true)
                        }
                        lastTickMs = nowMs
                        delay(CROSSFADE_FRAME_MS)
                    }

                    // Ensure clean 1.0x DJ speed reset at transition completion.
                    dualDeckPlayer.setActiveDjSpeedRatio(1f)
                    dualDeckPlayer.setStandbyDjSpeedRatio(1f)
                    if (djPlan != null) {
                        Timber.tag("VibraAutoDJ").d(
                            "done archetype=%s mixMs=%d initPhaseErrMs=%s finalPhaseErrMs=%s",
                            djPlan.archetype.name,
                            remainingDurationMs,
                            phaseSyncController?.initialMeasuredPhaseErrorMs?.let { String.format(Locale.US, "%.2f", it) } ?: "-",
                            phaseSyncController?.let { String.format(Locale.US, "%.2f", it.lastPhaseErrorMs) } ?: "-",
                        )
                    }

                    if (!committed) {
                        if (algo.active) algo.signals.noteAdvance(app.vibra.algo.signal.AdvanceCause.CROSSFADE) // Vibra
                        if (!dualDeckPlayer.commitRoleSwap(hasTailRemaining = false)) {
                            abortCrossfadeAndResumePrimary("final_commit_role_swap_failed")
                            return@launch
                        }
                        currentMediaMetadata.value = player.currentMetadata
                    } else {
                        dualDeckPlayer.finishExitingTail()
                    }

                    val finalInNorm = normalizationFactorForMediaId(target.mediaId)
                    if (audioNormalizationEnabled) {
                        normalizeFactor.value = finalInNorm
                    }
                    djTransitionBus.compensationActive = false
                    outDsp.requestDryBypass(normalizationGain = 1f)
                    inDsp.requestDryBypass(normalizationGain = finalInNorm)
                    isCrossfading = false
                    crossfadeProgress = 0f
                    // Vibra: defer positive P3 outcome until listener actually plays past the post-handover window.
                    activeDjObservation?.let { obs ->
                        pendingDjOutcome =
                            PendingDjOutcome(
                                incomingMediaId = target.mediaId,
                                handoverPositionMs = player.currentPosition.coerceAtLeast(0L),
                                observation = obs,
                            )
                    }
                    activeDjObservation = null
                    if (emitAutoDjVisual) {
                        autoDjTransition.value =
                            autoDjTransition.value.copy(
                                active = false,
                                approaching = false,
                                progress = 1f,
                                resolution = app.vibra.domain.playback.AutoDjTransitionResolution.COMPLETED,
                            )
                    }
                    crossfadeOutgoingMediaId = null
                    crossfadeIncomingBaseVolume = 1f
                    crossfadePlaybackRequested = false
                    reconcileAudioEffectSession()
                    activeTransitionTarget = null
                    applyEffectiveVolumeImmediately()
                    updateAudiblePlaybackRecovery()
                    scheduleCrossfade()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Timber.tag(TAG).w(error, "Dual-deck transition failed")
                    abortCrossfadeAndResumePrimary("transition_exception")
                }
            }
    }

    private fun handleDualDeckTransitionAction(
        action: app.vibra.dj.playback.DualDeckAction,
        targetIndex: Int?,
        positionMs: Long?,
    ) {
        when (action) {
            app.vibra.dj.playback.DualDeckAction.None,
            app.vibra.dj.playback.DualDeckAction.KeepExitingTailAlive,
            -> Unit

            app.vibra.dj.playback.DualDeckAction.PauseBoth -> {
                crossfadePlaybackRequested = false
                if (instantSmartCommitJob != null) {
                    instantSmartCommitJob?.cancel()
                    instantSmartCommitJob = null
                    // InstantSmartCommit already cancelled crossfadeJob; abort cleanly back to
                    // single-deck so Resume never wakes up with frozen intermediate mix gains.
                    isCrossfading = false
                    crossfadeProgress = 0f
                    activeDjObservation = null
                    val currentVisual = autoDjTransition.value
                    autoDjTransition.value =
                        if (currentVisual.active) {
                            currentVisual.copy(
                                active = false,
                                approaching = false,
                                resolution = app.vibra.domain.playback.AutoDjTransitionResolution.ABORTED,
                            )
                        } else {
                            app.vibra.domain.playback.AutoDjVisualTransition()
                        }
                    crossfadeOutgoingMediaId = null
                    crossfadeIncomingBaseVolume = 1f
                    activeTransitionTarget = null
                    djTransitionBus.compensationActive = false
                    deckDspProcessors[0].requestDryBypass()
                    deckDspProcessors[1].requestDryBypass()
                    if (::dualDeckPlayer.isInitialized) {
                        dualDeckPlayer.setActiveDjSpeedRatio(1f)
                        dualDeckPlayer.setStandbyDjSpeedRatio(1f)
                        dualDeckPlayer.resetToSingleDeck()
                    }
                    applyEffectiveVolumeImmediately()
                }
            }

            app.vibra.dj.playback.DualDeckAction.ResumeBoth -> {
                crossfadePlaybackRequested = true
            }

            is app.vibra.dj.playback.DualDeckAction.InstantSmartCommit -> {
                // Vibra: user tapped Next mid-mix during PRE_COMMIT_MIX -> record P3 hint before clearing state.
                recordMidMixSkipIfActive()
                crossfadeJob?.cancel()
                crossfadeJob = null
                instantSmartCommitJob?.cancel()
                instantSmartCommitJob =
                    scope.launch {
                        val thisJob = kotlinx.coroutines.currentCoroutineContext()[Job]
                        try {
                            val startProgress = crossfadeProgress
                            val outNorm = normalizationFactorForMediaId(crossfadeOutgoingMediaId)
                            val inNorm = normalizationFactorForMediaId(activeTransitionTarget?.mediaId)
                            val startedAt = android.os.SystemClock.elapsedRealtime()
                            val rampMs = action.rampMs.coerceAtLeast(16L)
                            while (isActive) {
                                if (!crossfadePlaybackRequested ||
                                    dualDeckPlayer.stateMachine.pausedDuringPreCommit ||
                                    dualDeckPlayer.phase != app.vibra.dj.playback.DualDeckPhase.PRE_COMMIT_MIX
                                ) {
                                    return@launch
                                }
                                val t = ((android.os.SystemClock.elapsedRealtime() - startedAt).toFloat() / rampMs).coerceIn(0f, 1f)
                                val p = startProgress + (1f - startProgress) * t
                                crossfadeProgress = p
                                applyDualDeckMixDsp(p, outNorm, inNorm, useAutoDjDsp = false)
                                if (autoDjTransition.value.active) {
                                    autoDjTransition.value = autoDjTransition.value.copy(progress = p)
                                }
                                if (t >= 1f) break
                                delay(16L)
                            }
                            if (!isActive ||
                                !crossfadePlaybackRequested ||
                                dualDeckPlayer.stateMachine.pausedDuringPreCommit ||
                                dualDeckPlayer.phase != app.vibra.dj.playback.DualDeckPhase.PRE_COMMIT_MIX
                            ) {
                                return@launch
                            }
                            if (algo.active) algo.signals.noteAdvance(app.vibra.algo.signal.AdvanceCause.USER_NEXT) // Vibra
                            dualDeckPlayer.commitRoleSwap(hasTailRemaining = false)
                            dualDeckPlayer.setActiveDjSpeedRatio(1f)
                            dualDeckPlayer.setStandbyDjSpeedRatio(1f)
                            djTransitionBus.compensationActive = false
                            deckDspProcessors[0].requestDryBypass()
                            deckDspProcessors[1].requestDryBypass()
                            isCrossfading = false
                            crossfadeProgress = 0f
                            if (autoDjTransition.value.active || autoDjTransition.value.approaching) {
                                autoDjTransition.value =
                                    autoDjTransition.value.copy(
                                        active = false,
                                        approaching = false,
                                        progress = 1f,
                                        resolution = app.vibra.domain.playback.AutoDjTransitionResolution.SETTLE_TO_INCOMING,
                                    )
                            }
                            crossfadeOutgoingMediaId = null
                            activeTransitionTarget = null
                            currentMediaMetadata.value = player.currentMetadata
                            applyEffectiveVolumeImmediately()
                            scheduleCrossfade()
                        } finally {
                            if (instantSmartCommitJob === thisJob) {
                                instantSmartCommitJob = null
                            }
                        }
                    }
            }

            is app.vibra.dj.playback.DualDeckAction.FadeOutStandbyAndRearm -> {
                // Vibra: user sought/skipped back during PRE_COMMIT_MIX -> record P3 mid-mix hint.
                recordMidMixSkipIfActive()
                crossfadeJob?.cancel()
                crossfadeJob = null
                instantSmartCommitJob?.cancel()
                instantSmartCommitJob = null
                isCrossfading = false
                crossfadeProgress = 0f
                val currentVisual = autoDjTransition.value
                if (currentVisual.active) {
                    autoDjTransition.value =
                        currentVisual.copy(
                            active = false,
                            approaching = false,
                            resolution = app.vibra.domain.playback.AutoDjTransitionResolution.REVERSE_TO_OUTGOING,
                        )
                } else if (currentVisual.approaching) {
                    autoDjTransition.value = app.vibra.domain.playback.AutoDjVisualTransition()
                }
                crossfadeOutgoingMediaId = null
                djTransitionBus.compensationActive = false
                deckDspProcessors[0].requestDryBypass()
                deckDspProcessors[1].requestDryBypass()
                dualDeckPlayer.setActiveDjSpeedRatio(1f)
                dualDeckPlayer.setStandbyDjSpeedRatio(1f)
                dualDeckPlayer.activeDeck.pauseAtEndOfMediaItems = false
                dualDeckPlayer.standbyDeck.playWhenReady = false
                dualDeckPlayer.standbyDeck.seekTo(0L)
                dualDeckPlayer.setMixGains(activeOutgoingDeckIndex, 1f, activeIncomingDeckIndex, 0f)
                applyEffectiveVolumeImmediately()
                scheduleCrossfade()
            }

            is app.vibra.dj.playback.DualDeckAction.FadeOutStandbyAndAbort -> {
                // Vibra: user jumped away during PRE_COMMIT_MIX -> record P3 mid-mix hint.
                recordMidMixSkipIfActive()
                crossfadeJob?.cancel()
                crossfadeJob = null
                instantSmartCommitJob?.cancel()
                instantSmartCommitJob = null
                isCrossfading = false
                crossfadeProgress = 0f
                val currentVisual = autoDjTransition.value
                autoDjTransition.value =
                    if (currentVisual.active) {
                        currentVisual.copy(
                            active = false,
                            approaching = false,
                            resolution = app.vibra.domain.playback.AutoDjTransitionResolution.REVERSE_TO_OUTGOING,
                        )
                    } else {
                        app.vibra.domain.playback.AutoDjVisualTransition()
                    }
                crossfadeOutgoingMediaId = null
                activeTransitionTarget = null
                djTransitionBus.compensationActive = false
                deckDspProcessors[0].requestDryBypass()
                deckDspProcessors[1].requestDryBypass()
                dualDeckPlayer.setActiveDjSpeedRatio(1f)
                dualDeckPlayer.setStandbyDjSpeedRatio(1f)
                applyEffectiveVolumeImmediately()
            }

            is app.vibra.dj.playback.DualDeckAction.FadeOutExitingAndSeekActive,
            is app.vibra.dj.playback.DualDeckAction.PauseActiveAndFadeOutExiting,
            -> {
                // Vibra: during POST_COMMIT_TAIL, Track B is already active. Distinguish pause from rewind/skip.
                val tailObs = activeDjObservation
                activeDjObservation = null
                if (tailObs != null) {
                    if (action is app.vibra.dj.playback.DualDeckAction.PauseActiveAndFadeOutExiting) {
                        val activeId = player.currentMediaItem?.mediaId
                        if (activeId != null) {
                            pendingDjOutcome =
                                PendingDjOutcome(
                                    incomingMediaId = activeId,
                                    handoverPositionMs = player.currentPosition.coerceAtLeast(0L),
                                    observation = tailObs,
                                )
                        }
                    } else if (positionMs != null && positionMs <= 2_500L && tailObs.introSkippedMs >= 3_000L &&
                        (targetIndex == null || targetIndex == player.currentMediaItemIndex)
                    ) {
                        djPreferenceStore.record(tailObs, app.vibra.dj.DjTransitionOutcome.INTRO_REWIND)
                    } else if (crossfadeProgress in 0.08f..0.95f) {
                        djPreferenceStore.record(tailObs, app.vibra.dj.DjTransitionOutcome.SKIPPED_DURING_MIX)
                    }
                }
                crossfadeJob?.cancel()
                crossfadeJob = null
                instantSmartCommitJob?.cancel()
                instantSmartCommitJob = null
                isCrossfading = false
                crossfadeProgress = 0f
                val currentVisual = autoDjTransition.value
                autoDjTransition.value =
                    if (currentVisual.active) {
                        currentVisual.copy(
                            active = false,
                            approaching = false,
                            progress = 1f,
                            resolution = app.vibra.domain.playback.AutoDjTransitionResolution.SETTLE_TO_INCOMING,
                        )
                    } else {
                        app.vibra.domain.playback.AutoDjVisualTransition()
                    }
                crossfadeOutgoingMediaId = null
                activeTransitionTarget = null
                djTransitionBus.compensationActive = false
                deckDspProcessors[0].requestDryBypass()
                deckDspProcessors[1].requestDryBypass()
                dualDeckPlayer.setActiveDjSpeedRatio(1f)
                dualDeckPlayer.setStandbyDjSpeedRatio(1f)
                applyEffectiveVolumeImmediately()
            }

            is app.vibra.dj.playback.DualDeckAction.FadeOutSecondaryAndSeekPrevious -> {
                crossfadeJob?.cancel()
                crossfadeJob = null
                instantSmartCommitJob?.cancel()
                instantSmartCommitJob = null
                isCrossfading = false
                crossfadeProgress = 0f
                val currentVisual = autoDjTransition.value
                val targetMediaId =
                    targetIndex?.let { idx ->
                        runCatching { dualDeckPlayer.getMediaItemAt(idx).mediaId }.getOrNull()
                    }
                autoDjTransition.value =
                    if (currentVisual.active && targetMediaId == currentVisual.outgoingMediaId) {
                        currentVisual.copy(
                            active = false,
                            approaching = false,
                            resolution = app.vibra.domain.playback.AutoDjTransitionResolution.REVERSE_TO_OUTGOING,
                        )
                    } else if (currentVisual.active) {
                        currentVisual.copy(
                            active = false,
                            approaching = false,
                            resolution = app.vibra.domain.playback.AutoDjTransitionResolution.ABORTED,
                        )
                    } else {
                        app.vibra.domain.playback.AutoDjVisualTransition()
                    }
                crossfadeOutgoingMediaId = null
                activeTransitionTarget = null
                djTransitionBus.compensationActive = false
                deckDspProcessors[0].requestDryBypass()
                deckDspProcessors[1].requestDryBypass()
                dualDeckPlayer.setActiveDjSpeedRatio(1f)
                dualDeckPlayer.setStandbyDjSpeedRatio(1f)
                applyEffectiveVolumeImmediately()
            }

            else -> {
                crossfadeJob?.cancel()
                crossfadeJob = null
                instantSmartCommitJob?.cancel()
                instantSmartCommitJob = null
                isCrossfading = false
                crossfadeProgress = 0f
                val currentVisual = autoDjTransition.value
                autoDjTransition.value =
                    if (currentVisual.active) {
                        currentVisual.copy(
                            active = false,
                            approaching = false,
                            resolution = app.vibra.domain.playback.AutoDjTransitionResolution.ABORTED,
                        )
                    } else {
                        app.vibra.domain.playback.AutoDjVisualTransition()
                    }
                crossfadeOutgoingMediaId = null
                activeTransitionTarget = null
                djTransitionBus.compensationActive = false
                deckDspProcessors[0].requestDryBypass()
                deckDspProcessors[1].requestDryBypass()
                dualDeckPlayer.setActiveDjSpeedRatio(1f)
                dualDeckPlayer.setStandbyDjSpeedRatio(1f)
                applyEffectiveVolumeImmediately()
            }
        }
    }

    private suspend fun awaitCrossfadePlayerReady(
        crossfadePlayer: ExoPlayer,
        timeoutMs: Long,
        minimumBufferedMs: Long,
    ): Boolean {
        val deadlineMs = android.os.SystemClock.elapsedRealtime() + timeoutMs
        while (kotlinx.coroutines.currentCoroutineContext().isActive && android.os.SystemClock.elapsedRealtime() < deadlineMs) {
            when (crossfadePlayer.playbackState) {
                Player.STATE_READY -> {
                    if (hasBufferedForSmoothStart(crossfadePlayer, minimumBufferedMs)) {
                        return true
                    }
                }

                Player.STATE_IDLE -> {
                    crossfadePlayer.prepare()
                }

                Player.STATE_ENDED -> {
                    return false
                }
            }
            delay(50L)
        }
        return crossfadePlayer.playbackState == Player.STATE_READY &&
            hasBufferedForSmoothStart(crossfadePlayer, minimumBufferedMs)
    }

    private fun requiredCrossfadeStartBufferMs(durationMs: Long): Long =
        (durationMs + CROSSFADE_START_BUFFER_MARGIN_MS)
            .coerceAtLeast(CROSSFADE_MIN_BUFFER_BEFORE_START_MS)
            .coerceAtMost(CROSSFADE_MAX_BUFFER_BEFORE_START_MS)

    private fun hasBufferedForSmoothStart(
        targetPlayer: ExoPlayer,
        minimumBufferedMs: Long,
    ): Boolean {
        if (minimumBufferedMs <= 0L) return true
        if (targetPlayer.currentMediaItem
                ?.localConfiguration
                ?.uri
                ?.shouldBypassPlayerCache() == true
        ) {
            return true
        }

        val duration = targetPlayer.duration
        val currentPosition = targetPlayer.currentPosition.coerceAtLeast(0L)
        val remainingDuration =
            if (duration != C.TIME_UNSET && duration > currentPosition) {
                duration - currentPosition
            } else {
                Long.MAX_VALUE
            }
        val requiredBufferedMs = minimumBufferedMs.coerceAtMost(remainingDuration)
        if (requiredBufferedMs <= 0L) return true

        val bufferedDuration = targetPlayer.totalBufferedDuration.coerceAtLeast(0L)
        if (bufferedDuration >= requiredBufferedMs) return true

        return duration != C.TIME_UNSET &&
            targetPlayer.bufferedPosition >= duration - CROSSFADE_END_GUARD_MS
    }

    private fun buildAutoDjArtists(
        meta: MediaMetadata?,
        mediaItem: MediaItem?,
    ): List<MediaMetadata.Artist> =
        meta?.artists?.takeIf { it.isNotEmpty() }
            ?: mediaItem?.mediaMetadata?.artist?.toString()?.takeIf { it.isNotBlank() }?.let {
                listOf(MediaMetadata.Artist(id = null, name = it))
            }.orEmpty()

    // Vibra: single-source cover resolution for AutoDJ decks (enriched album > cached song cover > raw).
    private fun resolveAutoDjCoverUrl(
        meta: MediaMetadata?,
        item: MediaItem?,
    ): String? =
        app.vibra.player.resolvePreferredCoverUrl(
            metadata = meta,
            enrichmentRegistry = if (::metadataEnrichmentRegistry.isInitialized) metadataEnrichmentRegistry else null,
            fallbackUrl = item?.mediaMetadata?.artworkUri?.toString(),
        )

    // Vibra: warm SongCovers before AutoDJ starts spinning; only upgrades approaching state, never active.
    private fun preloadIncomingAutoDjCover(
        mediaId: String,
        inMeta: MediaMetadata?,
    ) {
        if (inMeta == null || !inMeta.isMusicVideo) return
        if (app.vibra.player.SongCovers.cached(mediaId) != null) return
        val currentPreferred = resolveAutoDjCoverUrl(inMeta, null)
        if (!currentPreferred.isNullOrBlank() && currentPreferred != inMeta.thumbnailUrl) return
        scope.launch(Dispatchers.IO) {
            val resolved =
                try {
                    app.vibra.player.SongCovers.coverFor(inMeta)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            if (resolved.isNullOrBlank()) return@launch
            withContext(Dispatchers.Main) {
                val current = autoDjTransition.value
                val preferred = resolveAutoDjCoverUrl(inMeta, null) ?: resolved
                if (!current.active &&
                    current.approaching &&
                    current.incomingMediaId == mediaId &&
                    current.incomingThumbnailUrl != preferred
                ) {
                    autoDjTransition.value = current.copy(incomingThumbnailUrl = preferred)
                }
            }
        }
    }

    private fun resolveCrossfadeTargetIndex(target: CrossfadeTarget): Int {
        target.occurrenceUid?.let { uid -> return (player as? ProgressivePlayer)?.queue?.indexOf(uid) ?: C.INDEX_UNSET }
        if (target.index in 0 until player.mediaItemCount &&
            player.getMediaItemAt(target.index).mediaId == target.mediaId
        ) {
            return target.index
        }

        (player as? ProgressivePlayer)?.let { logical ->
            return logical.queue.rows.indexOfFirst { it.metadata.id == target.mediaId }
        }
        for (index in 0 until player.mediaItemCount) {
            if (player.getMediaItemAt(index).mediaId == target.mediaId) {
                return index
            }
        }
        return C.INDEX_UNSET
    }

    private fun cancelCrossfade(
        resetVolume: Boolean,
        resetPauseAtEnd: Boolean,
    ) {
        crossfadeTriggerJob?.cancel()
        crossfadeTriggerJob = null
        crossfadeJob?.cancel()
        crossfadeJob = null
        instantSmartCommitJob?.cancel()
        instantSmartCommitJob = null
        isCrossfading = false
        crossfadeProgress = 0f
        val currentVisual = autoDjTransition.value
        autoDjTransition.value =
            if (currentVisual.active) {
                currentVisual.copy(
                    active = false,
                    approaching = false,
                    resolution = app.vibra.domain.playback.AutoDjTransitionResolution.ABORTED,
                )
            } else {
                app.vibra.domain.playback.AutoDjVisualTransition()
            }
        crossfadeOutgoingMediaId = null
        crossfadeIncomingBaseVolume = 1f
        crossfadePlaybackRequested = false
        activeTransitionTarget = null
        activeDjObservation = null
        djTransitionBus.compensationActive = false
        deckDspProcessors[0].requestDryBypass()
        deckDspProcessors[1].requestDryBypass()
        if (::dualDeckPlayer.isInitialized) {
            dualDeckPlayer.setActiveDjSpeedRatio(1f)
            dualDeckPlayer.setStandbyDjSpeedRatio(1f)
        }
        if (::dualDeckPlayer.isInitialized && resetPauseAtEnd) {
            dualDeckPlayer.resetToSingleDeck()
        }
        if (resetVolume && ::player.isInitialized) {
            applyEffectiveVolumeImmediately()
        }
    }

    private fun abortCrossfadeAndResumePrimary(reason: String) {
        if (!::player.isInitialized) return

        val currentMediaId = player.currentMediaItem?.mediaId
        val targetIndex = activeTransitionTarget?.let(::resolveCrossfadeTargetIndex) ?: C.INDEX_UNSET
        val shouldResumePlayback = crossfadePlaybackRequested || player.playWhenReady
        val primaryAtEnd =
            player.playbackState == Player.STATE_ENDED ||
                (player.duration != C.TIME_UNSET && player.currentPosition >= player.duration)

        crossfadeSuppressedMediaId = currentMediaId

        Timber.tag(TAG).w("Falling back to primary playback after transition failure: reason=%s", reason)
        cancelCrossfade(resetVolume = true, resetPauseAtEnd = true)

        if (!shouldResumePlayback || player.currentMediaItem == null) return

        if (primaryAtEnd && targetIndex != C.INDEX_UNSET) {
            if (algo.active) algo.signals.noteAdvance(app.vibra.algo.signal.AdvanceCause.CROSSFADE) // Vibra
            player.seekTo(targetIndex, 0L)
        }
        player.play()
    }

    private fun calculateAudioNormalizationFactor(
        format: FormatEntity?,
        normalizeAudio: Boolean,
    ): Float {
        Timber.tag("AudioNormalization").d("Audio normalization enabled: $normalizeAudio")
        Timber
            .tag(
                "AudioNormalization",
            ).d("Format loudnessDb: ${format?.loudnessDb}, perceptualLoudnessDb: ${format?.perceptualLoudnessDb}")

        if (!normalizeAudio) {
            Timber.tag("AudioNormalization").d("Normalization disabled - using factor 1.0")
            return 1f
        }

        val loudnessDb = format?.normalizationLoudnessDb()
        if (loudnessDb == null || !loudnessDb.isFinite()) {
            Timber.tag("AudioNormalization").w("Normalization enabled but no valid loudness data available - no normalization applied")
            return 1f
        }

        val rawFactor = 10f.pow(-loudnessDb / 20)
        val factor =
            if (rawFactor.isFinite()) {
                rawFactor.coerceIn(MIN_AUDIO_NORMALIZATION_FACTOR, MAX_AUDIO_NORMALIZATION_FACTOR)
            } else {
                1f
            }

        if (factor != rawFactor) {
            Timber.tag("AudioNormalization").d("Normalization factor clamped from $rawFactor to $factor")
        }
        Timber.tag("AudioNormalization").i("Applying normalization factor: $factor")
        return factor
    }

    private fun resolveAudioNormalizationFactor(
        mediaId: String?,
        format: FormatEntity?,
        normalizeAudio: Boolean,
    ): Float {
        val currentMediaId = mediaId?.takeIf { it.isNotBlank() } ?: return 1f
        if (!normalizeAudio) {
            return 1f
        }

        if (format?.id == currentMediaId && format.normalizationLoudnessDb() != null) {
            val factor = calculateAudioNormalizationFactor(format, normalizeAudio = true)
            audioNormalizationFactorCache[currentMediaId] = factor
            return factor
        }

        return audioNormalizationFactorCache[currentMediaId] ?: 1f
    }

    private suspend fun ensureNormalizationFactorLoaded(
        mediaId: String?,
        fallbackLufs: Float? = null,
    ): Float {
        if (!audioNormalizationEnabled || mediaId.isNullOrBlank()) return 1f
        audioNormalizationFactorCache[mediaId]?.let { return it }

        val format =
            kotlinx.coroutines.withTimeoutOrNull(150L) {
                withContext(Dispatchers.IO) {
                    runCatching { database.format(mediaId).first() }.getOrNull()
                }
            }
        if (format?.id == mediaId && format.normalizationLoudnessDb() != null) {
            return resolveAudioNormalizationFactor(mediaId, format, normalizeAudio = true)
        }

        if (fallbackLufs != null && fallbackLufs.isFinite() && fallbackLufs > -50f) {
            val loudnessRelativeDb = fallbackLufs - (-14.0f)
            val factor =
                10f.pow(-loudnessRelativeDb / 20f)
                    .takeIf { it.isFinite() }
                    ?.coerceIn(MIN_AUDIO_NORMALIZATION_FACTOR, MAX_AUDIO_NORMALIZATION_FACTOR)
                    ?: 1f
            audioNormalizationFactorCache[mediaId] = factor
            return factor
        }

        return 1f
    }

    private fun FormatEntity.normalizationLoudnessDb(): Float? =
        sequenceOf(perceptualLoudnessDb, loudnessDb)
            .mapNotNull { it?.toFloat() }
            .firstOrNull { it.isFinite() }

    private fun shouldKeepPlaybackAudible(): Boolean {
        if (!::player.isInitialized) return false
        if (player.currentMediaItem == null || !player.playWhenReady) return false
        return player.playbackState != Player.STATE_IDLE && player.playbackState != Player.STATE_ENDED
    }

    // Vibra: mark audio-focus-driven pauses so onPlayWhenReadyChanged does not clear auto-resume intent.
    private fun pausePlayerForAudioFocus() {
        if (!player.playWhenReady) return
        audioFocusState.onProgrammaticPauseForFocus()
        player.pause()
    }

    private fun ensureAudioFocusForActivePlayback(): Boolean {
        if (!player.playWhenReady) return true
        if (requestAudioFocus()) return true
        pausePlayerForAudioFocus()
        return false
    }

    private fun handleAudioFocusChange(focusChange: Int) {
        if (!::player.isInitialized) return
        val transition = audioFocusState.onFocusChange(focusChange, player.playWhenReady)
        audioFocusVolumeFactor.value = transition.volumeFactor
        when (transition.command) {
            AudioFocusCommand.NONE -> Unit
            AudioFocusCommand.PLAY -> {
                if (player.currentMediaItem != null && player.playbackState != Player.STATE_ENDED) {
                    playWithFade()
                }
            }
            AudioFocusCommand.PAUSE -> {
                microFadeController.cancel { applyEffectiveVolumeImmediately() }
                pausePlayerForAudioFocus()
            }
            AudioFocusCommand.ABANDON_AND_PAUSE -> {
                microFadeController.cancel { applyEffectiveVolumeImmediately() }
                if (player.playWhenReady) {
                    player.pause()
                }
                abandonAudioFocus()
            }
        }
    }

    private fun requestAudioFocus(): Boolean {
        if (audioFocusState.hasAudioFocus) {
            if (!audioFocusState.isDucked && audioFocusVolumeFactor.value != 1f) {
                audioFocusVolumeFactor.value = 1f
            }
            return true
        }

        audioFocusRequest?.let { request ->
            val result = audioManager.requestAudioFocus(request)
            val granted = audioFocusState.onFocusRequestResult(result, player.playWhenReady)
            if (granted) {
                audioFocusVolumeFactor.value = 1f
            }
            return granted
        }
        return false
    }

    private fun abandonAudioFocus() {
        val hadFocus = audioFocusState.hasAudioFocus
        audioFocusState.onAbandoned()
        audioFocusVolumeFactor.value = 1f
        if (hadFocus) {
            audioFocusRequest?.let { request ->
                audioManager.abandonAudioFocusRequest(request)
            }
        }
    }

    fun hasAudioFocusForPlayback(): Boolean = audioFocusState.hasAudioFocus

    private fun isDeviceMutedNow(): Boolean {
        val streamVolume =
            runCatching {
                audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            }.getOrElse { error ->
                reportException(error)
                return player.isDeviceMuted || player.deviceVolume <= 0
            }
        val isStreamMuted =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
                runCatching {
                    audioManager.isStreamMute(AudioManager.STREAM_MUSIC)
                }.getOrElse { error ->
                    reportException(error)
                    false
                }

        return isStreamMuted || streamVolume <= 0
    }

    private fun registerMuteRecoveryObserver() {
        if (muteRecoveryObserver != null) return
        val observer =
            object : ContentObserver(Handler(mainLooper)) {
                override fun onChange(selfChange: Boolean) {
                    if (audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) > 0) {
                        handleDeviceMuteStateChanged()
                    }
                }
            }
        contentResolver.registerContentObserver(
            android.provider.Settings.System.CONTENT_URI,
            true,
            observer,
        )
        muteRecoveryObserver = observer
    }

    private fun unregisterMuteRecoveryObserver() {
        muteRecoveryObserver?.let { contentResolver.unregisterContentObserver(it) }
        muteRecoveryObserver = null
    }

    private fun handleDeviceMuteStateChanged(playbackRequestedWhileMuted: Boolean = false) {
        if (!pauseOnDeviceMuteEnabled) {
            wasAutoPausedByDeviceMute = false
            unregisterMuteRecoveryObserver()
            return
        }

        if (isDeviceMutedNow()) {
            if (playbackRequestedWhileMuted && restoreDeviceMusicVolumeForPlayback()) {
                wasAutoPausedByDeviceMute = false
                unregisterMuteRecoveryObserver()
                return
            }

            val canPauseNow =
                player.currentMediaItem != null &&
                    player.playWhenReady &&
                    player.playbackState != Player.STATE_IDLE &&
                    player.playbackState != Player.STATE_ENDED

            if (canPauseNow) {
                player.pause()
                wasAutoPausedByDeviceMute = true
                registerMuteRecoveryObserver()
                if (playbackRequestedWhileMuted) {
                    showDeviceMutePlaybackNotice()
                }
            }
            return
        }

        unregisterMuteRecoveryObserver()

        if (!wasAutoPausedByDeviceMute) return

        wasAutoPausedByDeviceMute = false
        val canResumeNow =
            player.currentMediaItem != null &&
                player.playbackState != Player.STATE_IDLE &&
                player.playbackState != Player.STATE_ENDED
        if (canResumeNow) {
            playWithFade()
        }
    }

    private fun restoreDeviceMusicVolumeForPlayback(): Boolean {
        val recoveryPercent = deviceMutePlaybackRecoveryVolumePercent.coerceIn(0, 100)
        if (recoveryPercent <= 0) return false

        val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (maxVolume <= 0) return false

        val targetVolume =
            ceil(maxVolume * (recoveryPercent / 100.0))
                .toInt()
                .coerceIn(1, maxVolume)

        return runCatching {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVolume, 0)
            audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) > 0
        }.getOrElse {
            reportException(it)
            false
        }
    }

    private fun showDeviceMutePlaybackNotice() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastDeviceMutePlaybackNoticeAtElapsedMs < DEVICE_MUTE_PLAYBACK_NOTICE_INTERVAL_MS) return
        lastDeviceMutePlaybackNoticeAtElapsedMs = now
        scope.launch(SilentHandler) {
            Toast
                .makeText(
                    this@MusicService,
                    R.string.device_volume_zero_playback_paused,
                    Toast.LENGTH_SHORT,
                ).show()
        }
    }

    // Vibra: surface user-tapped queue failures/empty results on the Main thread with light throttling.
    private fun showQueueLoadErrorToast(messageResId: Int) {
        scope.launch(Dispatchers.Main.immediate + SilentHandler) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastQueueLoadErrorToastAtElapsedMs < QUEUE_LOAD_ERROR_TOAST_INTERVAL_MS) return@launch
            lastQueueLoadErrorToastAtElapsedMs = now
            Toast
                .makeText(
                    this@MusicService,
                    messageResId,
                    Toast.LENGTH_SHORT,
                ).show()
        }
    }

    private val bluetoothReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                if (intent.action != BluetoothDevice.ACTION_ACL_CONNECTED) return
                if (!autoStartOnBluetoothEnabled) return

                val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return

                val isAudioDevice =
                    try {
                        val majorClass = device.bluetoothClass?.majorDeviceClass
                        majorClass == BluetoothClass.Device.Major.AUDIO_VIDEO ||
                            majorClass == BluetoothClass.Device.Major.WEARABLE
                    } catch (_: SecurityException) {
                        true
                    }

                if (!isAudioDevice) return

                scope.launch {
                    delay(1500)
                    handleBluetoothAutoStart()
                }
            }
        }

    private fun handleBluetoothAutoStart() {
        if (player.currentMediaItem != null &&
            player.playbackState != Player.STATE_IDLE &&
            player.playbackState != Player.STATE_ENDED
        ) {
            if (!player.playWhenReady) {
                player.play()
            }
            return
        }

        if (player.mediaItemCount > 0) {
            player.prepare()
            player.play()
        }
    }

    @Suppress("DEPRECATION")
    private fun registerBluetoothReceiver() {
        if (bluetoothReceiverRegistered) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val filter = IntentFilter(BluetoothDevice.ACTION_ACL_CONNECTED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(bluetoothReceiver, filter, RECEIVER_EXPORTED)
        } else {
            registerReceiver(bluetoothReceiver, filter)
        }
        bluetoothReceiverRegistered = true
    }

    private fun unregisterBluetoothReceiver() {
        if (!bluetoothReceiverRegistered) return
        try {
            unregisterReceiver(bluetoothReceiver)
        } catch (_: Exception) {
        }
        bluetoothReceiverRegistered = false
    }

    private fun capturePlaybackRecoverySnapshot(): PlaybackRecoverySnapshot? {
        val mediaItem = player.currentMediaItem ?: return null
        val mediaItemIndex = player.currentMediaItemIndex
        if (mediaItemIndex == C.INDEX_UNSET) return null

        val duration = player.duration
        val positionMs =
            player.currentPosition
                .coerceAtLeast(0L)
                .let { position ->
                    if (duration > 0L && duration != C.TIME_UNSET) {
                        position.coerceAtMost(duration)
                    } else {
                        position
                    }
                }

        return PlaybackRecoverySnapshot(
            mediaId = mediaItem.mediaId,
            mediaItemIndex = mediaItemIndex,
            positionMs = positionMs,
            playWhenReady = player.playWhenReady,
        )
    }

    private fun preparePlaybackFromSnapshot(snapshot: PlaybackRecoverySnapshot?): Boolean {
        if (snapshot == null) {
            player.prepare()
            return true
        }
        if (player.currentMediaItem?.mediaId != snapshot.mediaId) return false

        val savedIndex = snapshot.mediaItemIndex
        val currentIndex = player.currentMediaItemIndex
        val targetIndex =
            when {
                savedIndex in 0 until player.mediaItemCount &&
                    player.getMediaItemAt(savedIndex).mediaId == snapshot.mediaId -> savedIndex
                currentIndex in 0 until player.mediaItemCount &&
                    player.getMediaItemAt(currentIndex).mediaId == snapshot.mediaId -> currentIndex
                else ->
                    (0 until player.mediaItemCount)
                        .firstOrNull { index -> player.getMediaItemAt(index).mediaId == snapshot.mediaId }
                        ?: return false
            }
        if (algo.active) algo.signals.noteAdvance(app.vibra.algo.signal.AdvanceCause.RECOVERY) // Vibra
        player.seekTo(targetIndex, snapshot.positionMs)
        player.prepare()
        player.playWhenReady = snapshot.playWhenReady
        return true
    }

    private fun updateNotification() {
        try {
            val customLayout =
                listOf(
                    CommandButton
                        .Builder()
                        .setDisplayName(
                            getString(
                                if (currentSong.value?.song?.liked == true) {
                                    R.string.action_remove_like
                                } else {
                                    R.string.action_like
                                },
                            ),
                        ).setIconResId(if (currentSong.value?.song?.liked == true) R.drawable.ic_solar_heart_bold else R.drawable.ic_solar_heart)
                        .setSessionCommand(CommandToggleLike)
                        .setEnabled(currentSong.value != null)
                        .build(),
                    CommandButton
                        .Builder()
                        .setDisplayName(
                            getString(
                                when (player.repeatMode) {
                                    REPEAT_MODE_OFF -> R.string.repeat_mode_off
                                    REPEAT_MODE_ONE -> R.string.repeat_mode_one
                                    REPEAT_MODE_ALL -> R.string.repeat_mode_all
                                    else -> R.string.repeat_mode_off
                                },
                            ),
                        ).setIconResId(
                            when (player.repeatMode) {
                                REPEAT_MODE_OFF -> R.drawable.ic_solar_repeat
                                REPEAT_MODE_ONE -> R.drawable.ic_solar_repeat_one
                                REPEAT_MODE_ALL -> R.drawable.ic_solar_repeat
                                else -> R.drawable.ic_solar_repeat
                            },
                        ).setSessionCommand(CommandToggleRepeatMode)
                        .build(),
                )
            mediaSession.setCustomLayout(customLayout)
            updateAndroidAutoButtons()
        } catch (e: Exception) {
            reportException(e)
        }
    }

    private fun updateAndroidAutoButtons(
        configuration: AndroidAutoConfiguration = androidAutoSettings.currentConfiguration(),
    ) {
        val buttons = buildAndroidAutoButtons(configuration)
        mediaSession.connectedControllers
            .filter { mediaLibrarySessionCallback.isCarController(mediaSession, it) }
            .forEach { controller ->
                mediaSession.setMediaButtonPreferences(controller, buttons)
                mediaSession.setCustomLayout(controller, buttons)
            }
    }

    private fun buildAndroidAutoButtons(configuration: AndroidAutoConfiguration): List<CommandButton> =
        listOf(configuration.primaryAction, configuration.secondaryAction)
            .filter { it != AndroidAutoCustomAction.NONE }
            .distinct()
            .map { action ->
                when (action) {
                    AndroidAutoCustomAction.LIKE -> CommandButton.Builder()
                        .setDisplayName(
                            getString(if (currentSong.value?.song?.liked == true) R.string.action_remove_like else R.string.action_like),
                        )
                        .setIconResId(
                            if (currentSong.value?.song?.liked == true) R.drawable.ic_solar_heart_bold else R.drawable.ic_solar_heart,
                        )
                        .setSessionCommand(CommandToggleLike)
                        .setEnabled(currentSong.value != null)
                        .build()
                    AndroidAutoCustomAction.START_RADIO -> CommandButton.Builder()
                        .setDisplayName(getString(R.string.start_radio))
                        .setIconResId(R.drawable.ic_solar_radio)
                        .setSessionCommand(CommandToggleStartRadio)
                        .setEnabled(currentSong.value != null && currentMediaMetadata.value?.isPodcast != true)
                        .build()
                    AndroidAutoCustomAction.SHUFFLE -> CommandButton.Builder()
                        .setDisplayName(
                            getString(if (player.shuffleModeEnabled) R.string.action_shuffle_off else R.string.action_shuffle_on),
                        )
                        .setIconResId(if (player.shuffleModeEnabled) R.drawable.ic_solar_shuffle else R.drawable.ic_solar_shuffle)
                        .setSessionCommand(CommandToggleShuffle)
                        .build()
                    AndroidAutoCustomAction.REPEAT -> CommandButton.Builder()
                        .setDisplayName(
                            getString(
                                when (player.repeatMode) {
                                    REPEAT_MODE_ONE -> R.string.repeat_mode_one
                                    REPEAT_MODE_ALL -> R.string.repeat_mode_all
                                    else -> R.string.repeat_mode_off
                                },
                            ),
                        )
                        .setIconResId(
                            when (player.repeatMode) {
                                REPEAT_MODE_ONE -> R.drawable.ic_solar_repeat_one
                                REPEAT_MODE_ALL -> R.drawable.ic_solar_repeat
                                else -> R.drawable.ic_solar_repeat
                            },
                        )
                        .setSessionCommand(CommandToggleRepeatMode)
                        .build()
                    AndroidAutoCustomAction.NONE -> error("None is not a media button")
                }
            }

    private suspend fun recoverSong(
        mediaId: String,
        playbackData: YTPlayerUtils.PlaybackData? = null,
    ) {
        val song = database.song(mediaId).first()
        val mediaMetadata =
            withContext(Dispatchers.Main) {
                player.findNextMediaItemById(mediaId)?.metadata
            } ?: return
        val duration =
            song?.song?.duration?.takeIf { it != -1 }
                ?: mediaMetadata.duration.takeIf { it != -1 }
                ?: (
                    playbackData?.videoDetails ?: YTPlayerUtils
                        .playerResponseForMetadata(mediaId)
                        .getOrNull()
                        ?.videoDetails
                )?.lengthSeconds?.toInt()
                ?: -1
        database.query {
            if (song == null) {
                insert(mediaMetadata.copy(duration = duration))
            } else if (song.song.duration == -1) {
                update(song.song.copy(duration = duration))
            }
        }
        if (mediaMetadata.isPodcast) return
        if (!database.hasRelatedSongs(mediaId)) {
            val relatedEndpoint =
                YouTube.next(WatchEndpoint(videoId = mediaId)).getOrNull()?.relatedEndpoint
                    ?: return
            val relatedPage = YouTube.related(relatedEndpoint).getOrNull() ?: return
            database.query {
                relatedPage.songs
                    .map(SongItem::toMediaMetadata)
                    .onEach(::insert)
                    .map {
                        RelatedSongMap(
                            songId = mediaId,
                            relatedSongId = it.id,
                        )
                    }.forEach(::insert)
            }
        }
    }

    fun playQueue(
        queue: Queue,
        playWhenReady: Boolean = true,
    ) {
        if (playWhenReady) {
            cancelIdleStop()
            ensureForegroundPlaybackService()
        }
        cancelRestoredQueueHydration()
        ensureScopesActive()
        microFadeController.cancel { applyEffectiveVolumeImmediately() }
        cancelCrossfade(resetVolume = true, resetPauseAtEnd = true)
        cancelInfiniteQueueBootstrap()
        suppressAutoPlayback = false
        currentQueue = queue
        if (algo.active) algo.signals.onQueueStarted(app.vibra.algo.steer.queueKindOf(queue)) // Vibra
        queueTitle = null
        player.shuffleModeEnabled = false

        clearAutomix()
        autoAddedMediaIds.clear()
        cancelQueueLoad()
        queueLoadError.value = null
        resetExternalUpgradeScopeForTrack(queue.preloadItem?.id)
        var optimisticAttemptId: Long? = null
        // Vibra: show the tapped track optimistically while queue/stream resolution runs off the main thread.
        queue.preloadItem?.let { optimisticItem ->
            currentMediaMetadata.value = optimisticItem
            if (playWhenReady) {
                playbackRecoveryBackoff.onTrackChanged(optimisticItem.id)
                optimisticAttemptId = playbackAttempts.begin(optimisticItem.id).id
            }
        }
        val generation = queueLoadGeneration
        queueLoadJob = scope.launch(app.vibra.diagnostics.VibraHealthLogger.exceptionHandler("MusicService.playQueue")) {
            var loadedIntoPlayer = false
            var handledOptimisticFailure = false
            val hideExplicit = dataStore.get(HideExplicitKey, false)
            val hideVideo = dataStore.get(HideVideoKey, false)
            val autoLoadMoreEnabled = dataStore.get(AutoLoadMoreKey, true)
            try {
                val preloadItem =
                    queue.preloadItem
                        ?.toMediaItem()
                        ?.takeUnless { item ->
                            item.hasBlockedArtist(loadBlockedArtistIds())
                        }
                if (generation != queueLoadGeneration) return@launch
                if (preloadItem != null) {
                    val preloadGate =
                        if (playWhenReady && shouldApplyPlaybackFade()) {
                            kotlinx.coroutines.CompletableDeferred<Unit>().also { gate ->
                                armPlaybackFadeInForQueueLoad(preloadItem.mediaId, gate)
                            }
                        } else {
                            null
                        }
                    try {
                        (player as ProgressivePlayer).load(listOf(preloadItem), 0, 0L, playWhenReady)
                        loadedIntoPlayer = true
                    } finally {
                        preloadGate?.complete(Unit)
                        signalPlaybackFadeStateChanged()
                    }
                }
                var initialStatus =
                    withContext(Dispatchers.IO) {
                        queue
                            .getInitialStatus()
                            .filterPlaybackContent(hideExplicit, hideVideo)
                    }
                // A provider can answer after a newer queue has already started.
                if (generation != queueLoadGeneration) return@launch
                // Vibra: a radio is curated before it is queued; albums, playlists and lists pass untouched.
                if (algo.active && app.vibra.algo.steer.queueKindOf(queue) == app.vibra.algo.signal.QueueKind.RADIO) {
                    initialStatus = algo.steering.curateInitial(initialStatus).filterPlaybackContent(hideExplicit, hideVideo)
                    if (generation != queueLoadGeneration) return@launch
                }
                if (!autoLoadMoreEnabled && queue.shouldExpandToFullQueueWhenAutoLoadMoreDisabled() && queue.hasNextPage()) {
                    val expandedItems = initialStatus.items.toMutableList()
                    var pagesLoaded = 0
                    while (queue.hasNextPage() && pagesLoaded < 200) {
                        pagesLoaded++
                        val nextItems =
                            withContext(Dispatchers.IO) {
                                queue
                                    .nextPage()
                                    .filterPlaybackContent(hideExplicit, hideVideo)
                            }
                        if (generation != queueLoadGeneration) return@launch
                        if (nextItems.isNotEmpty()) {
                            expandedItems += nextItems
                        }
                    }
                    initialStatus = initialStatus.copy(items = expandedItems)
                }
                if (initialStatus.title != null) {
                    queueTitle = initialStatus.title
                }
                if (initialStatus.items.isEmpty()) {
                    // Vibra: notify the user and expose error state instead of failing silently on empty queue.
                    if (!loadedIntoPlayer && queue !is EmptyQueue && generation == queueLoadGeneration) {
                        val emptyError = app.vibra.playback.QueueLoadErrorMapper.emptyQueue()
                        queueLoadError.value = emptyError
                        app.vibra.diagnostics.VibraHealthLogger.warn(
                            category = "QUEUE",
                            message = "playQueue resolved empty items for ${queue.javaClass.simpleName}",
                        )
                        val optimisticMediaId = queue.preloadItem?.id
                        if (optimisticAttemptId != null &&
                            optimisticMediaId != null &&
                            playbackAttempts.state.value.id == optimisticAttemptId
                        ) {
                            playbackAttempts.fail(
                                optimisticAttemptId,
                                optimisticMediaId,
                                PlaybackException(
                                    getString(emptyError.messageResId),
                                    null,
                                    PlaybackException.ERROR_CODE_UNSPECIFIED,
                                ),
                            )
                            handledOptimisticFailure = true
                        }
                        if (playWhenReady) {
                            showQueueLoadErrorToast(emptyError.messageResId)
                        }
                    }
                    return@launch
                }
                if (preloadItem != null) {
                    (player as ProgressivePlayer).expandAroundCurrent(initialStatus.items, initialStatus.mediaItemIndex)
                } else {
                    val items = initialStatus.items
                    val index = initialStatus.mediaItemIndex
                    val startMeta = items.getOrNull(index)?.metadata
                    val resolvedPosition =
                        if (initialStatus.position > 0L) {
                            initialStatus.position
                        } else if (startMeta?.isPodcast == true) {
                            podcastProgressStore.get().getResumablePositionMsSuspend(startMeta.id)
                        } else {
                            0L
                        }

                    val loadGate =
                        if (playWhenReady && shouldApplyPlaybackFade()) {
                            kotlinx.coroutines.CompletableDeferred<Unit>().also { gate ->
                                armPlaybackFadeInForQueueLoad(items.getOrNull(index)?.mediaId, gate)
                            }
                        } else {
                            null
                        }
                    try {
                        (player as ProgressivePlayer).load(items, index, resolvedPosition, playWhenReady)
                        loadedIntoPlayer = true
                    } finally {
                        loadGate?.complete(Unit)
                        signalPlaybackFadeStateChanged()
                    }
                    if (player.shuffleModeEnabled) {
                        applyCurrentFirstShuffleOrder()
                    }
                }
                requestOfficialAudioSubstitution()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Vibra: log and surface queue load failures instead of swallowing them in SilentHandler.
                val classified = e.classifyInnerTubeError()
                app.vibra.diagnostics.VibraHealthLogger.warn(
                    category = "QUEUE",
                    message = "playQueue failed for ${queue.javaClass.simpleName} category=${classified.category} status=${classified.httpStatus ?: "none"} cause=${classified.causeName}",
                    throwable = e,
                )
                reportException(e)
                if (!loadedIntoPlayer && queue !is EmptyQueue && generation == queueLoadGeneration) {
                    val mapped = app.vibra.playback.QueueLoadErrorMapper.fromThrowable(e)
                    queueLoadError.value = mapped
                    val optimisticMediaId = queue.preloadItem?.id
                    if (optimisticAttemptId != null &&
                        optimisticMediaId != null &&
                        playbackAttempts.state.value.id == optimisticAttemptId
                    ) {
                        val errorCode =
                            if (mapped.reason == app.vibra.playback.QueueLoadErrorReason.OFFLINE) {
                                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
                            } else {
                                PlaybackException.ERROR_CODE_UNSPECIFIED
                            }
                        playbackAttempts.fail(
                            optimisticAttemptId,
                            optimisticMediaId,
                            PlaybackException(getString(mapped.messageResId), e, errorCode),
                        )
                        handledOptimisticFailure = true
                    }
                    if (playWhenReady) {
                        showQueueLoadErrorToast(mapped.messageResId)
                    }
                }
                return@launch
            } finally {
                if (!loadedIntoPlayer &&
                    generation == queueLoadGeneration &&
                    microFadeController.phase == app.vibra.playback.AudioFadePhase.WAITING_FOR_PLAYBACK
                ) {
                    microFadeController.cancel { applyEffectiveVolumeImmediately() }
                }
                signalPlaybackFadeStateChanged()
                if (!loadedIntoPlayer &&
                    !handledOptimisticFailure &&
                    generation == queueLoadGeneration &&
                    optimisticAttemptId != null &&
                    playbackAttempts.state.value.id == optimisticAttemptId
                ) {
                    playbackAttempts.cancel()
                }
            }

            if (queue is YouTubePlaylistShuffleQueue && queue.hasRemainingPages()) {
                shuffleExpandJob =
                    scope.launch(SilentHandler) {
                        try {
                            queue.expandRemainingPages { pageItems ->
                                if (generation != queueLoadGeneration || currentQueue !== queue) {
                                    return@expandRemainingPages
                                }
                                val filtered =
                                    withContext(Dispatchers.IO) {
                                        pageItems.filterPlaybackContent(hideExplicit, hideVideo)
                                    }
                                if (generation != queueLoadGeneration || currentQueue !== queue) {
                                    return@expandRemainingPages
                                }
                                if (filtered.isNotEmpty() && player.playbackState != STATE_IDLE) {
                                    (player as ProgressivePlayer).mergeShuffledUpcoming(filtered)
                                }
                            }
                        } finally {
                            if (
                                generation == queueLoadGeneration &&
                                currentQueue === queue &&
                                autoLoadMoreEnabled &&
                                player.currentMetadata?.isPodcast != true &&
                                !queue.hasNextPage() &&
                                player.mediaItemCount - player.currentMediaItemIndex <= 3
                            ) {
                                onInfiniteQueueEnabled()
                            }
                        }
                    }
            } else if (
                autoLoadMoreEnabled &&
                player.currentMetadata?.isPodcast != true &&
                !queue.hasNextPage() &&
                player.mediaItemCount - player.currentMediaItemIndex <= 3
            ) {
                onInfiniteQueueEnabled()
            }
        }
    }

    private fun cancelQueueLoad() {
        queueLoadGeneration++
        queueLoadJob?.cancel()
        queueLoadJob = null
        nextPageJob?.cancel()
        nextPageJob = null
        shuffleExpandJob?.cancel()
        shuffleExpandJob = null
    }

    private fun applyCurrentFirstShuffleOrder() {
        if (player is ProgressivePlayer) return
        val count = player.mediaItemCount
        if (count <= 1) return
        val currentIndex = player.currentMediaItemIndex.coerceIn(0, count - 1)
        val shuffledIndices = IntArray(count) { it }
        shuffledIndices.shuffle()
        val currentPos = shuffledIndices.indexOf(currentIndex)
        if (currentPos >= 0) {
            shuffledIndices[currentPos] = shuffledIndices[0]
        }
        shuffledIndices[0] = currentIndex
        localPlayer.setShuffleOrder(DefaultShuffleOrder(shuffledIndices, System.currentTimeMillis()))
    }

    fun startRadioSeamlessly() {
        cancelInfiniteQueueBootstrap()
        suppressAutoPlayback = false
        val currentMediaMetadata = player.currentMetadata ?: return

        val currentIndex = player.currentMediaItemIndex
        val currentMediaId = currentMediaMetadata.id
        if (currentSong.value?.song?.isLocal == true || currentMediaId.isLocalMediaId()) {
            return
        }

        cancelQueueLoad()
        queueLoadError.value = null
        val generation = queueLoadGeneration
        queueLoadJob = scope.launch(app.vibra.diagnostics.VibraHealthLogger.exceptionHandler("MusicService.startRadioSeamlessly")) {
            try {
                val radioQueue =
                    YouTubeQueue(
                        endpoint = WatchEndpoint(videoId = currentMediaId),
                        followAutomixPreview = true,
                    )
                val initialStatus =
                    withContext(Dispatchers.IO) {
                        radioQueue
                            .getInitialStatus()
                            .filterPlaybackContent(
                                hideExplicit = dataStore.get(HideExplicitKey, false),
                                hideVideo = dataStore.get(HideVideoKey, false),
                            )
                    }

                if (generation != queueLoadGeneration) return@launch
                if (initialStatus.title != null) {
                    queueTitle = initialStatus.title
                }

                var radioItems =
                    initialStatus.items.filter { item ->
                        item.mediaId != currentMediaId
                    }
                if (algo.active) { // Vibra
                    radioItems =
                        algo.steering.curatePage(radioItems, setOf(currentMediaId), currentMediaMetadata)
                            .filterPlaybackContent(dataStore.get(HideExplicitKey, false), dataStore.get(HideVideoKey, false))
                    if (generation != queueLoadGeneration) return@launch
                }

                if (radioItems.isNotEmpty()) {
                    val itemCount = player.mediaItemCount

                    if (itemCount > currentIndex + 1) {
                        player.removeMediaItems(currentIndex + 1, itemCount)
                    }

                    player.addMediaItems(currentIndex + 1, radioItems)
                    currentQueue = radioQueue
                    if (algo.active) algo.signals.onQueueContinued(app.vibra.algo.signal.QueueKind.RADIO) // Vibra
                } else {
                    // Vibra: inform the user when seamless radio returns no playable tracks without clobbering currentQueue.
                    val emptyError = app.vibra.playback.QueueLoadErrorMapper.emptyQueue()
                    queueLoadError.value = emptyError
                    app.vibra.diagnostics.VibraHealthLogger.warn(
                        category = "QUEUE",
                        message = "startRadioSeamlessly returned empty items",
                    )
                    showQueueLoadErrorToast(emptyError.messageResId)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val classified = e.classifyInnerTubeError()
                app.vibra.diagnostics.VibraHealthLogger.warn(
                    category = "QUEUE",
                    message = "startRadioSeamlessly failed category=${classified.category} status=${classified.httpStatus ?: "none"} cause=${classified.causeName}",
                    throwable = e,
                )
                reportException(e)
                if (generation == queueLoadGeneration) {
                    val mapped = app.vibra.playback.QueueLoadErrorMapper.fromThrowable(e)
                    queueLoadError.value = mapped
                    showQueueLoadErrorToast(mapped.messageResId)
                }
            }
        }
    }

    fun clearAutomix() {
        autoAddedMediaIds.clear()
    }

    fun onInfiniteQueueDisabled() {
        cancelInfiniteQueueBootstrap()
        val currentIndex = player.currentMediaItemIndex
        val idsToRemove = synchronized(autoAddedMediaIds) { autoAddedMediaIds.toSet() }
        if (idsToRemove.isEmpty()) {
            return
        }
        for (i in player.mediaItemCount - 1 downTo 0) {
            if (i == currentIndex) continue
            val item = player.getMediaItemAt(i)
            if (item.mediaId in idsToRemove) {
                player.removeMediaItem(i)
            }
        }
        autoAddedMediaIds.clear()
        currentQueue = EmptyQueue
    }

    fun onInfiniteQueueEnabled() {
        val currentMeta = player.currentMetadata ?: return
        if (currentMeta.isPodcast) return
        if (isCurrentPlaybackItemLocal(currentMeta)) return
        if (infiniteQueueJob?.isActive == true) return

        val seedMediaId = currentMeta.id.trim().ifBlank { return }
        val generation = ++infiniteQueueGeneration
        infiniteQueueLoading.value = true

        infiniteQueueJob =
            scope.launch(SilentHandler) {
                try {
                    val hideExplicit = dataStore.get(HideExplicitKey, false)
                    val hideVideo = dataStore.get(HideVideoKey, false)
                    val fallbackRadio = YouTubeQueue(WatchEndpoint(videoId = seedMediaId), followAutomixPreview = true)
                    val radioQueue: Queue =
                        if (moe.rukamori.archivetune.spotify.Spotify.isAuthenticated()) {
                            moe.rukamori.archivetune.spotify.SpotifyRadioQueue(
                                seed = currentMeta,
                                spotifyLibrary = spotifyLibraryRepository.get(),
                                database = database,
                                fallback = fallbackRadio,
                            )
                        } else {
                            fallbackRadio
                        }
                    val status =
                        withContext(Dispatchers.IO) {
                            radioQueue
                                .getInitialStatus()
                                .filterPlaybackContent(hideExplicit, hideVideo)
                        }
                    val knownIds =
                        (player as ProgressivePlayer).queue.rows.mapTo(mutableSetOf()) { it.metadata.id }
                    val newItems = status.items.filter { knownIds.add(it.mediaId) }.toMutableList()
                    var loadedPageCount = 1

                    while (
                        newItems.isEmpty() &&
                        radioQueue.hasNextPage() &&
                        loadedPageCount < INFINITE_QUEUE_MAX_BOOTSTRAP_PAGES
                    ) {
                        loadedPageCount++
                        val page =
                            withContext(Dispatchers.IO) {
                                radioQueue
                                    .nextPage()
                                    .filterPlaybackContent(hideExplicit, hideVideo)
                            }
                        newItems += page.filter { knownIds.add(it.mediaId) }
                    }

                    if (algo.active && newItems.isNotEmpty()) { // Vibra
                        val curated =
                            algo.steering.curatePage(newItems, knownIds, currentMeta).filterPlaybackContent(hideExplicit, hideVideo)
                        newItems.clear()
                        newItems += curated
                    }
                    if (generation != infiniteQueueGeneration) return@launch

                    if (newItems.isNotEmpty()) {
                        player.addMediaItems(newItems)
                        newItems.forEach { autoAddedMediaIds.add(it.mediaId) }
                    }

                    currentQueue = radioQueue
                    if (algo.active) algo.signals.onQueueContinued(app.vibra.algo.signal.QueueKind.RADIO) // Vibra

                    if (player.playbackState == Player.STATE_ENDED ||
                        player.mediaItemCount == player.currentMediaItemIndex + 1
                    ) {
                        player.seekToNext()
                        // Vibra: the queue ran out and moved on by itself; this is not a skip.
                        if (algo.active) algo.signals.noteAdvance(app.vibra.algo.signal.AdvanceCause.AUTO)
                        player.play()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.e(e, "Failed to bootstrap auto-queue")
                } finally {
                    if (generation == infiniteQueueGeneration) {
                        infiniteQueueJob = null
                        infiniteQueueLoading.value = false
                    }
                }
            }
    }

    private fun cancelInfiniteQueueBootstrap() {
        infiniteQueueGeneration++
        infiniteQueueJob?.cancel()
        infiniteQueueJob = null
        infiniteQueueLoading.value = false
    }

    fun stopAndClearPlayback(clearPersistentState: Boolean = false) {
        playbackAttempts.cancel()
        playbackErrorRecoveryJob?.cancel()
        transitionSaveQueueJob?.cancel()
        transitionSaveQueueJob = null
        persistentQueueRestoreJob?.cancel()
        persistentQueueRestoreJob = null
        officialAudioSubstitutionJob?.cancel()
        officialAudioSubstitutionJob = null
        officialAudioSubstitutionPending = false
        cancelRestoredQueueHydration()
        cancelInfiniteQueueBootstrap()
        suppressAutoPlayback = true
        microFadeController.cancel { applyEffectiveVolumeImmediately() }
        cancelCrossfade(resetVolume = true, resetPauseAtEnd = true)
        clearAutomix()
        cancelQueueLoad()
        currentQueue = EmptyQueue
        algo.signals.onStopped() // Vibra
        queueTitle = null
        waitingForNetworkConnection.value = false
        pendingNetworkRecoverySnapshot = null
        currentMediaMetadata.value = null
        player.playWhenReady = false
        player.stop()
        player.clearMediaItems()
        abandonAudioFocus()
        closeAudioEffectSession()
        if (clearPersistentState) {
            clearPersistedQueueFiles()
        }
    }

    fun playNext(
        items: List<MediaItem>,
        onInserted: (List<Long>) -> Unit = {},
    ) = insertUserQueue(items, playNext = true, onInserted = onInserted)

    // Vibra: finds the position in play order before the timeline changes (see UserQueue).
    private fun insertUserQueue(
        items: List<MediaItem>,
        playNext: Boolean,
        onInserted: (List<Long>) -> Unit = {},
    ) {
        (player as? ProgressivePlayer)?.let { logical ->
            logical.insertUser(items.filterBlockedArtists(blockedArtistIds).filterVideo(hideMusicVideos), playNext, onInserted)
            return
        }
        val allowedItems = items.filterBlockedArtists(blockedArtistIds).filterVideo(hideMusicVideos)
            .map { it.asUserQueued() }
        if (allowedItems.isEmpty()) return
        suppressAutoPlayback = false
        val order = player.getQueueWindows().map { it.firstPeriodIndex }
        val insertion = userQueueInsertion(
            order, player.currentMediaItemIndex,
            List(player.mediaItemCount) { player.getMediaItemAt(it).isUserQueued() },
            allowedItems.size, playNext, player.shuffleModeEnabled,
        )
        player.addMediaItems(insertion.index, allowedItems)
        if (player.shuffleModeEnabled) {
            localPlayer.setShuffleOrder(DefaultShuffleOrder(insertion.playOrder.toIntArray(), System.currentTimeMillis()))
        }
        player.prepare()
    }

    internal fun removeQueueEntries(entries: List<app.vibra.playback.QueueEntry>): QueueRemoval? {
        val logical = player as? ProgressivePlayer ?: return null
        return logical.removeOccurrences(entries.mapTo(mutableSetOf()) { it.uid })?.let {
            if (algo.active) algo.signals.onRemoved(entries) // Vibra: taking a row out says "not this".
            QueueRemoval.logical(logical, it).also { removal -> pendingQueueRemoval = removal }
        }
    }

    internal fun removeQueueItems(windows: List<Timeline.Window>): QueueRemoval? {
        return QueueRemoval.remove(queueEditPlayer(), windows).also { pendingQueueRemoval = it }
    }

    internal fun restoreQueueItems(removal: QueueRemoval): Boolean {
        if (pendingQueueRemoval !== removal) return false
        pendingQueueRemoval = null
        algo.signals.onRestored() // Vibra: the undo takes the signal back.
        return removal.restore(queueEditPlayer())
    }

    internal fun discardQueueRemoval(removal: QueueRemoval) {
        if (pendingQueueRemoval === removal) pendingQueueRemoval = null
    }

    private fun queueEditPlayer(): Player = player

    // Vibra: ids of everything queued, so the engine never adds a song twice.
    private fun queuedSongIds(): Set<String> =
        (player as? ProgressivePlayer)?.queue?.rows?.mapTo(HashSet()) { it.metadata.id } ?: emptySet()

    private fun isCastConnected(): Boolean =
        (castPlaybackRepository.screenState.value as? moe.rukamori.archivetune.cast.CastScreenState.Success)
            ?.uiState?.isConnected == true

    private fun canSteerQueue(logical: ProgressivePlayer): Boolean =
        algo.active && !logical.shuffleModeEnabled && !logical.isPreparingSource && !isCastConnected() &&
            !isRestoringPersistentState && !isHydratingRestoredQueue && player.repeatMode == REPEAT_MODE_OFF

    // Vibra: once a track has ended the engine may re-order what is queued, or restart a radio
    // the listener keeps skipping. Shuffle, Cast, repeat and a queue being restored are left alone.
    private fun steerAfterTransition() {
        val logical = player as? ProgressivePlayer ?: return
        if (!canSteerQueue(logical)) return
        algo.steering.afterTransition(logical, scope, { canSteerQueue(logical) }, ::restartSkippedRadio)
    }

    private fun restartSkippedRadio(seedId: String?) {
        val logical = player as? ProgressivePlayer ?: return
        if (queueLoadJob?.isActive == true || infiniteQueueJob?.isActive == true || nextPageJob?.isActive == true) return
        val managed = currentQueue as? app.vibra.algo.steer.AlgoManaged
        val seed = seedId ?: player.currentMetadata?.id ?: return
        if (managed == null && seed.isLocalMediaId()) return
        val generation = queueLoadGeneration
        nextPageJob = scope.launch(SilentHandler) {
            val hideExplicit = dataStore.get(HideExplicitKey, false)
            val hideVideo = dataStore.get(HideVideoKey, false)
            val fallbackRadio = YouTubeQueue(WatchEndpoint(videoId = seed), followAutomixPreview = true)
            val currentSeedMeta = player.currentMetadata
            val radioQueue =
                if (managed != null) {
                    currentQueue
                } else if (currentSeedMeta != null && moe.rukamori.archivetune.spotify.Spotify.isAuthenticated()) {
                    moe.rukamori.archivetune.spotify.SpotifyRadioQueue(
                        seed = currentSeedMeta,
                        spotifyLibrary = spotifyLibraryRepository.get(),
                        database = database,
                        fallback = fallbackRadio,
                    )
                } else {
                    fallbackRadio
                }
            val known = queuedSongIds()
            val fresh =
                withContext(Dispatchers.IO) {
                    if (managed != null) radioQueue.nextPage().filterPlaybackContent(hideExplicit, hideVideo)
                    else radioQueue.getInitialStatus().filterPlaybackContent(hideExplicit, hideVideo).items
                }.filter { it.mediaId !in known }
            if (generation != queueLoadGeneration) return@launch
            val items =
                if (managed != null) fresh
                else algo.steering.curatePage(fresh, known).filterPlaybackContent(hideExplicit, hideVideo)
            if (items.isEmpty() || generation != queueLoadGeneration || !canSteerQueue(logical)) return@launch
            // Only what the radio itself queued goes away; anything the listener added stays.
            val stale =
                logical.queue.rows.drop(logical.currentMediaItemIndex + 1)
                    .filter { it.metadata.algoOrigin != 0 && !it.metadata.userQueued }
                    .mapTo(HashSet()) { it.uid }
            if (stale.isNotEmpty()) logical.removeOccurrences(stale)
            player.addMediaItems(items)
            currentQueue = radioQueue
        }
    }

    // Vibra: called by the queue UI just before it jumps to a row.
    internal fun noteQueueJump() {
        if (algo.active) algo.signals.noteAdvance(app.vibra.algo.signal.AdvanceCause.USER_JUMP)
    }

    fun moveQueueItemToNext(mediaItemIndex: Int) {
        (player as? ProgressivePlayer)?.let { logical ->
            if (mediaItemIndex in 0 until logical.mediaItemCount && mediaItemIndex != logical.currentMediaItemIndex)
                logical.moveMediaItem(mediaItemIndex, (logical.currentMediaItemIndex + 1).coerceAtMost(logical.mediaItemCount - 1))
            return
        }
        val currentIndex = player.currentMediaItemIndex
        if (
            player.mediaItemCount < 2 ||
            currentIndex == C.INDEX_UNSET ||
            mediaItemIndex !in 0 until player.mediaItemCount ||
            mediaItemIndex == currentIndex
        ) {
            return
        }

        if (player.shuffleModeEnabled) {
            val shuffledIndices = player.getQueueWindows().map { it.firstPeriodIndex }.toMutableList()
            val sourcePosition = shuffledIndices.indexOf(mediaItemIndex)
            val currentPosition = shuffledIndices.indexOf(currentIndex)
            if (sourcePosition == -1 || currentPosition == -1) return

            val destinationPosition = (currentPosition + 1).coerceAtMost(shuffledIndices.lastIndex)
            if (sourcePosition == destinationPosition) return

            shuffledIndices.move(sourcePosition, destinationPosition)
            localPlayer.setShuffleOrder(
                DefaultShuffleOrder(
                    shuffledIndices.toIntArray(),
                    System.currentTimeMillis(),
                ),
            )
            return
        }

        val destinationIndex = (currentIndex + 1).coerceAtMost(player.mediaItemCount - 1)
        if (mediaItemIndex != destinationIndex) {
            player.moveMediaItem(mediaItemIndex, destinationIndex)
        }
    }

    fun addToQueue(
        items: List<MediaItem>,
        onInserted: (List<Long>) -> Unit = {},
    ) = insertUserQueue(items, playNext = false, onInserted = onInserted)

    fun playFromVoiceSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return
        ensureScopesActive()
        scope.launch(SilentHandler) {
            val mediaItems =
                withContext(Dispatchers.IO) {
                    mediaLibrarySessionCallback.resolveVoiceMediaItems(trimmed)
                }
            if (mediaItems.isEmpty()) return@launch
            playQueue(ListQueue(items = mediaItems))
        }
    }


    private fun toggleLibrary() {
        // Vibra: route through LibraryActions so removing a liked song updates YTM & Spotify atomically.
        currentSong.value?.let {
            syncUtils.get().libraryActions.toggleSongLibrary(it.id)
        }
    }

    fun toggleLike() {
        val rawMetadata = currentMediaMetadata.value ?: return
        ioScope.launch {
            try {
                // Guardrail: never persist an unresolved `hybridtrk:` ID into likes/library/downloads.
                val mediaMetadata =
                    if (app.vibra.hybrid.HybridIds.isHybridTrackId(rawMetadata.id)) {
                        val match = hybridTrackPlaybackResolver.get().resolve(rawMetadata)
                        if (match == null || match.videoId.isBlank()) {
                            withContext(Dispatchers.Main) {
                                Toast.makeText(this@MusicService, R.string.error_unknown, Toast.LENGTH_SHORT).show()
                            }
                            return@launch
                        }
                        rawMetadata.copy(
                            id = match.videoId,
                            album = rawMetadata.album?.takeUnless { app.vibra.hybrid.HybridIds.isHybridAlbumId(it.id) },
                        )
                    } else {
                        rawMetadata
                    }
                val result = toggleLikeMutex.withLock {
                    syncUtils.get().libraryActions.changeSong(mediaMetadata.id, mediaMetadata) { it.toggleLike() }
                }
                val song =
                    result.getOrElse { error ->
                        reportException(error)
                        withContext(Dispatchers.Main) {
                            Toast.makeText(this@MusicService, R.string.error_unknown, Toast.LENGTH_SHORT).show()
                        }
                        return@launch
                    }

                // Check if auto-download on like is enabled and the song is now liked
                if (!song.isLocal && song.liked) {
                    // Trigger download for the liked song
                    val downloadRequest =
                        androidx.media3.exoplayer.offline.DownloadRequest
                            .Builder(song.id, song.id.toUri())
                            .setCustomCacheKey(song.id)
                            .setData(song.title.toByteArray())
                            .build()
                    androidx.media3.exoplayer.offline.DownloadService.sendAddDownload(
                        this@MusicService,
                        ExoDownloadService::class.java,
                        downloadRequest,
                        false,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                reportException(error)
            }
        }
    }

    fun toggleStartRadio() {
        startRadioSeamlessly()
    }

    private fun decodeBandLevelsMb(raw: String?): List<Int> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { EqualizerJson.json.decodeFromString<List<Int>>(raw) }.getOrNull() ?: emptyList()
    }

    private fun readEqSettingsFromPrefs(prefs: Preferences): EqSettings {
        val levels = decodeBandLevelsMb(prefs[EqualizerBandLevelsMbKey])
        return EqSettings(
            enabled = prefs[EqualizerEnabledKey] ?: false,
            bandLevelsMb = levels,
            outputGainEnabled = prefs[EqualizerOutputGainEnabledKey] ?: false,
            outputGainMb = prefs[EqualizerOutputGainMbKey] ?: 0,
            bassBoostEnabled = prefs[EqualizerBassBoostEnabledKey] ?: false,
            bassBoostStrength = (prefs[EqualizerBassBoostStrengthKey] ?: 0).coerceIn(0, 1000),
            virtualizerEnabled = prefs[EqualizerVirtualizerEnabledKey] ?: false,
            virtualizerStrength = (prefs[EqualizerVirtualizerStrengthKey] ?: 0).coerceIn(0, 1000),
            autoHeadroomEnabled = prefs[EqualizerAutoHeadroomEnabledKey] ?: false,
        )
    }

    private fun shouldKeepAudioEffectSessionOpen(): Boolean {
        val playbackState = localPlayer.playbackState
        return playbackState == Player.STATE_BUFFERING || playbackState == Player.STATE_READY
    }

    private fun reconcileAudioEffectSession() {
        // Vibra: expose external OEM/system audio effect session only when Vibra's internal EQ
        // is disabled, preventing double equalization.
        if (!shouldKeepAudioEffectSessionOpen() || desiredEqSettings.value.enabled) {
            closeAudioEffectSession()
            return
        }

        val sessionId = localPlayer.audioSessionId
        if (sessionId > 0) {
            rebindAudioEffectSession(sessionId)
        }
    }

    private fun openAudioEffectSession() {
        if (isAudioEffectSessionOpened) return
        val sessionId = localPlayer.audioSessionId
        if (sessionId <= 0) return
        isAudioEffectSessionOpened = true
        openedAudioSessionId = sessionId
        sendOpenAudioEffectSessionBroadcast(sessionId)
    }

    private fun closeAudioEffectSession() {
        if (!isAudioEffectSessionOpened) return
        isAudioEffectSessionOpened = false
        val sessionId = openedAudioSessionId ?: localPlayer.audioSessionId
        openedAudioSessionId = null
        if (sessionId <= 0) return
        sendCloseAudioEffectSessionBroadcast(sessionId)
    }

    private fun rebindAudioEffectSession(newSessionId: Int) {
        if (newSessionId <= 0 || !shouldKeepAudioEffectSessionOpen()) return
        val oldSessionId = openedAudioSessionId
        if (!isAudioEffectSessionOpened) {
            openAudioEffectSession()
            return
        }
        if (oldSessionId == newSessionId) return
        // Defer system AudioEffect control-session broadcasts until the dual-deck transition
        // finishes so OEM audio HALs (e.g. Samsung SoundAlive/Dolby) never duck/glitch mid-switch.
        if (isCrossfading) return

        if (oldSessionId != null && oldSessionId > 0) {
            sendCloseAudioEffectSessionBroadcast(oldSessionId)
        }
        openedAudioSessionId = newSessionId
        sendOpenAudioEffectSessionBroadcast(newSessionId)
    }

    private fun sendOpenAudioEffectSessionBroadcast(sessionId: Int) {
        sendBroadcast(
            Intent(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION).apply {
                putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sessionId)
                putExtra(AudioEffect.EXTRA_PACKAGE_NAME, packageName)
                putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
            },
        )
    }

    private fun sendCloseAudioEffectSessionBroadcast(sessionId: Int) {
        sendBroadcast(
            Intent(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION).apply {
                putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sessionId)
                putExtra(AudioEffect.EXTRA_PACKAGE_NAME, packageName)
            },
        )
    }

    private fun historyThresholdMs(): Long =
        (runCatching { dataStore[HistoryDuration] }.getOrNull() ?: HISTORY_DURATION_DEFAULT)
            .coerceIn(HISTORY_DURATION_MIN, HISTORY_DURATION_MAX)
            .toLong() * 1000L

    private fun currentHistoryPlayedMs(nowElapsedMs: Long = android.os.SystemClock.elapsedRealtime()): Long {
        val runningPlayMs =
            currentHistoryStartedAtElapsedMs
                ?.let { (nowElapsedMs - it).coerceAtLeast(0L) }
                ?: 0L
        return currentHistoryAccumulatedPlayMs + runningPlayMs
    }

    private fun flushCurrentHistoryPlayedTime(nowElapsedMs: Long = android.os.SystemClock.elapsedRealtime()) {
        currentHistoryAccumulatedPlayMs = currentHistoryPlayedMs(nowElapsedMs)
        currentHistoryStartedAtElapsedMs = null
    }

    private fun updatePendingHistoryFinalization(
        mediaId: String,
        sessionToken: Long,
        result: ImmediateHistoryResult,
    ) {
        val pendingSessions = pendingHistoryFinalizations[mediaId] ?: return
        val index = pendingSessions.indexOfFirst { it.sessionToken == sessionToken }
        if (index == -1) return

        val existing = pendingSessions[index]
        pendingSessions[index] =
            existing.copy(
                eventId = result.eventId ?: existing.eventId,
                remoteRegistered = existing.remoteRegistered || result.remoteRegistered,
            )
    }

    private fun enqueueCurrentHistorySessionForFinalization() {
        val mediaId = currentHistoryMediaId ?: return
        if (currentHistorySessionQueued) return

        pendingHistoryFinalizations
            .getOrPut(mediaId) { mutableListOf() }
            .add(
                PendingHistoryFinalization(
                    sessionToken = currentHistorySessionToken,
                    eventId = currentHistoryEventId,
                    remoteRegistered = currentHistoryRemoteRegistered,
                ),
            )
        currentHistorySessionQueued = true
    }

    private fun popPendingHistoryFinalization(mediaId: String): PendingHistoryFinalization? {
        val pendingSessions = pendingHistoryFinalizations[mediaId] ?: return null
        val pending = pendingSessions.firstOrNull() ?: return null
        pendingSessions.removeAt(0)
        if (pendingSessions.isEmpty()) {
            pendingHistoryFinalizations.remove(mediaId)
        }
        return pending
    }

    private fun beginHistorySession(
        mediaId: String?,
        forceNew: Boolean = false,
    ) {
        val rawMediaId = mediaId?.trim()?.takeIf { it.isNotEmpty() }
        // Guardrail: never record an unresolved `hybridtrk:` ID into listening history/stats.
        val normalizedMediaId =
            if (app.vibra.hybrid.HybridIds.isHybridTrackId(rawMediaId)) {
                rawMediaId?.let { hybridTrackPlaybackResolver.get().peekResolvedVideoId(it) }
            } else {
                rawMediaId
            }
        if (!forceNew && currentHistoryMediaId == normalizedMediaId && currentHistorySessionToken != 0L) {
            updateHistoryTrackingPlaybackState()
            return
        }

        historyThresholdJob?.cancel()
        historyThresholdJob = null
        flushCurrentHistoryPlayedTime()
        enqueueCurrentHistorySessionForFinalization()

        currentHistorySessionToken = ++nextHistorySessionToken
        currentHistoryMediaId = normalizedMediaId
        currentHistoryAccumulatedPlayMs = 0L
        currentHistoryStartedAtElapsedMs = null
        currentHistoryEventId = null
        currentHistoryRemoteRegistered = false
        currentHistoryImmediateAttempted = false
        currentHistorySessionQueued = false

        updateHistoryTrackingPlaybackState()
    }

    private fun updateHistoryTrackingPlaybackState() {
        val mediaId = currentHistoryMediaId
        if (mediaId == null || currentHistorySessionQueued) {
            historyThresholdJob?.cancel()
            historyThresholdJob = null
            currentHistoryStartedAtElapsedMs = null
            return
        }

        if (player.isPlaying) {
            if (currentHistoryStartedAtElapsedMs == null) {
                currentHistoryStartedAtElapsedMs = android.os.SystemClock.elapsedRealtime()
            }
        } else {
            flushCurrentHistoryPlayedTime()
        }

        syncHistoryThresholdJob()
    }

    private fun syncHistoryThresholdJob() {
        historyThresholdJob?.cancel()
        historyThresholdJob = null

        val mediaId = currentHistoryMediaId ?: return
        if (currentHistorySessionQueued) return
        if (dataStore.get(PauseListenHistoryKey, false)) return
        if (currentHistoryEventId != null && currentHistoryRemoteRegistered) return

        val thresholdMs = historyThresholdMs()
        val playedMs = currentHistoryPlayedMs()
        if (playedMs >= thresholdMs) {
            if (!currentHistoryImmediateAttempted) {
                maybeRecordCurrentPlaybackHistory()
            }
            return
        }
        if (!player.isPlaying) return

        historyThresholdJob =
            scope.launch {
                delay((thresholdMs - playedMs).coerceAtLeast(0L))
                maybeRecordCurrentPlaybackHistory()
            }
    }

    private fun maybeRecordCurrentPlaybackHistory() {
        val mediaId = currentHistoryMediaId ?: return
        if (currentHistorySessionQueued) return
        if (dataStore.get(PauseListenHistoryKey, false)) return

        val thresholdMs = historyThresholdMs()
        val playedMs = currentHistoryPlayedMs()
        if (playedMs < thresholdMs) {
            syncHistoryThresholdJob()
            return
        }

        val sessionToken = currentHistorySessionToken
        if (historyRecordingJobs.containsKey(sessionToken)) return
        currentHistoryImmediateAttempted = true

        val eventIdSnapshot = currentHistoryEventId
        val remoteRegisteredSnapshot = currentHistoryRemoteRegistered
        val mediaMetadataSnapshot = player.currentMetadata?.takeIf { it.id == mediaId }

        val deferred =
            scope.async {
                withContext(Dispatchers.IO) {
                    val resolvedEventId =
                        eventIdSnapshot
                            ?: insertPlaybackHistoryEvent(
                                mediaId = mediaId,
                                playTimeMs = playedMs,
                                mediaMetadata = mediaMetadataSnapshot,
                            )
                    val remoteRegistered = remoteRegisteredSnapshot || registerRemotePlaybackHistory(mediaId)
                    ImmediateHistoryResult(
                        eventId = resolvedEventId,
                        remoteRegistered = remoteRegistered,
                    )
                }
            }

        historyRecordingJobs[sessionToken] = deferred
        scope.launch {
            val result =
                awaitHistoryWorkOrNull({ deferred.await() }, ::reportException)

            historyRecordingJobs.remove(sessionToken)

            if (result != null) {
                if (currentHistorySessionToken == sessionToken &&
                    !currentHistorySessionQueued &&
                    currentHistoryMediaId == mediaId
                ) {
                    currentHistoryEventId = result.eventId ?: currentHistoryEventId
                    currentHistoryRemoteRegistered = currentHistoryRemoteRegistered || result.remoteRegistered
                } else {
                    updatePendingHistoryFinalization(mediaId, sessionToken, result)
                }
            }

            syncHistoryThresholdJob()
        }
    }

    private suspend fun insertPlaybackHistoryEvent(
        mediaId: String,
        playTimeMs: Long,
        mediaMetadata: moe.rukamori.archivetune.models.MediaMetadata?,
    ): Long? =
        try {
            database.withTransaction {
                if (song(mediaId).first() == null && mediaMetadata != null) {
                    insert(mediaMetadata)
                }

                insert(
                    Event(
                        songId = mediaId,
                        timestamp = LocalDateTime.now(),
                        playTime = playTimeMs,
                    ),
                ).takeIf { it > 0L }
            }
        } catch (_: SQLException) {
            null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (exception: Exception) {
            reportException(exception)
            null
        }

    private suspend fun registerRemotePlaybackHistory(mediaId: String): Boolean {
        if (database
                .song(mediaId)
                .first()
                ?.song
                ?.isLocal == true
        ) {
            return false
        }

        suspend fun registerTracking(playbackTrackingUrl: String): Boolean =
            YouTube
                .registerPlayback(
                    playlistId = null,
                    playbackTracking = playbackTrackingUrl,
                ).onFailure { throwable ->
                    if (throwable is CancellationException) {
                        throw throwable
                    }
                    Timber.tag("MusicService").w(
                        throwable,
                        "Failed to register remote playback history for %s",
                        mediaId,
                    )
                }.onSuccess {
                    YouTube.notifyHistorySynced()
                }.isSuccess

        remotePlaybackTrackingUrlCache[mediaId]?.let { cachedPlaybackTrackingUrl ->
            if (registerTracking(cachedPlaybackTrackingUrl)) {
                return true
            }
            remotePlaybackTrackingUrlCache.remove(mediaId, cachedPlaybackTrackingUrl)
        }

        val remotePlaybackTracking =
            retryWithoutPlaybackLoginContext {
                YTPlayerUtils.playerResponseForMetadata(mediaId)
            }.onFailure { throwable ->
                if (throwable is CancellationException) {
                    throw throwable
                }
                when (throwable) {
                    is YTPlayerUtils.InvalidPlaybackLoginContextException -> {
                    }

                    is YTPlayerUtils.LoginRequiredForPlaybackException -> {
                        Timber.tag("MusicService").w(
                            throwable,
                            "Playback confirmation is required before refreshing remote playback tracking for %s",
                            mediaId,
                        )
                    }

                    else -> {
                        Timber.tag("MusicService").w(
                            throwable,
                            "Failed to refresh remote playback tracking for %s",
                            mediaId,
                        )
                    }
                }
            }.getOrNull()
                ?.playbackTracking

        val refreshedPlaybackTrackingUrl = remotePlaybackTracking?.remotePlaybackTrackingUrl()
        if (refreshedPlaybackTrackingUrl != null) {
            remotePlaybackTrackingUrlCache[mediaId] = refreshedPlaybackTrackingUrl
            return registerTracking(refreshedPlaybackTrackingUrl)
        }

        return false
    }

    override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
        super.onTracksChanged(tracks)
        val mediaId = player.currentMediaItem?.mediaId ?: return
        val audioFormat = tracks.groups
            .asSequence()
            .filter { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
            .flatMap { group ->
                (0 until group.length).asSequence()
                    .filter { group.isTrackSelected(it) }
                    .map { group.getTrackFormat(it) }
            }
            .firstOrNull() ?: return
        val bitDepth = when (audioFormat.pcmEncoding) {
            C.ENCODING_PCM_16BIT -> 16
            C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 24
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN, C.ENCODING_PCM_FLOAT -> 32
            else -> null
        }
        lastDecodedMediaId = mediaId
        lastDecodedBitDepth = bitDepth
        lastDecodedSampleRateHz = audioFormat.sampleRate.takeIf { it > 0 }
        lastDecodedBitrateBps = audioFormat.bitrate.takeIf { it > 0 }
        if (mediaId.isLocalMediaId() || localPlaybackMatchTracker.activeFor(mediaId) != null) {
            // Vibra: local playback takes precedence; never pollute stale external stream info with local decoded metrics.
            externalSourceRouter.clearStreamInfo(mediaId)
            refreshActivePlaybackQualityAsync(mediaId)
        } else if (mediaId in externalSourceRouter.activeStreamInfo.value) {
            externalSourceRouter.updateDecodedFormat(
                mediaId = mediaId,
                mimeType = audioFormat.sampleMimeType ?: audioFormat.containerMimeType,
                codecs = audioFormat.codecs,
                sampleRateHz = audioFormat.sampleRate.takeIf { it > 0 },
                bitrateBps = audioFormat.bitrate.takeIf { it > 0 },
                bitDepth = bitDepth,
            )
            refreshActivePlaybackQualityAsync(mediaId)
        }
    }

    override fun onMediaItemTransition(
        mediaItem: MediaItem?,
        reason: Int,
    ) {
        super.onMediaItemTransition(mediaItem, reason)
        // Vibra: settle or clear pending P3 outcome when queue changes or auto-advances.
        val nextId = mediaItem?.mediaId
        val pendingOnTransition = pendingDjOutcome
        if (pendingOnTransition != null && nextId != pendingOnTransition.incomingMediaId) {
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                pendingDjOutcome = null
                djPreferenceStore.record(pendingOnTransition.observation, app.vibra.dj.DjTransitionOutcome.COMPLETED)
            } else {
                // Queue replaced (e.g. playQueue()) or manual jump without discontinuity: never leak stale outcome.
                pendingDjOutcome = null
            }
        }
        signalPlaybackFadeStateChanged()
        if (microFadeController.isFadingOutToPauseOrStop) {
            val wasStop = microFadeController.phase == app.vibra.playback.AudioFadePhase.FADING_OUT_TO_STOP
            microFadeController.cancel { applyEffectiveVolumeImmediately() }
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                player.playWhenReady = false
                if (wasStop) {
                    player.stop()
                }
            }
        }
        resetExternalUpgradeScopeForTrack(mediaItem?.mediaId)
        val previousId = playbackAttempts.state.value.mediaId
        val previousMeta = currentMediaMetadata.value
        if (previousMeta?.isPodcast == true && previousMeta.id != mediaItem?.mediaId) {
            val prevDurationMs =
                if (lastTrackedPodcastId == previousMeta.id && lastTrackedPodcastDurationMs > 0L) {
                    lastTrackedPodcastDurationMs
                } else {
                    previousMeta.duration.takeIf { it > 0 }?.times(1_000L) ?: 0L
                }
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                podcastProgressStore.get().markCompleted(previousMeta.id, prevDurationMs)
            } else if (lastTrackedPodcastId == previousMeta.id) {
                podcastProgressStore.get().recordProgress(previousMeta.id, lastTrackedPodcastPositionMs, prevDurationMs)
            }
        }
        val previousLocalUri = algoLastLocalUri
        algoLastLocalUri =
            mediaItem?.localConfiguration?.uri?.takeIf {
                it.scheme.equals("file", ignoreCase = true) || it.scheme.equals("content", ignoreCase = true)
            }
        playbackErrorRecoveryJob?.cancel()
        playbackErrorRecoveryJob = null
        nextStreamPreloadScheduleJob?.cancel()
        nextStreamPreloadScheduleJob = null
        playbackRecoveryBackoff.onTrackChanged(mediaItem?.mediaId)
        waitingForNetworkConnection.value = false
        pendingNetworkRecoverySnapshot = null
        previousId?.let { resolveAudioStream.invalidate(it, StreamPurpose.PLAYBACK) }
        playbackAttempts.begin(mediaItem?.mediaId)

        // Vibra: the play-time counter still belongs to the track that is leaving.
        if (algo.active) {
            algo.signals.onTransition(
                currentHistoryPlayedMs(),
                app.vibra.algo.signal.fallbackCause(reason),
                mediaItem?.metadata,
            )
            if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) steerAfterTransition()
            // Vibra: measure local BPM & psychoacoustic energy on cached/local tracks even when Auto DJ is off.
            if (previousId != null &&
                previousMeta?.isPodcast != true &&
                app.vibra.power.PowerSave.level.value == app.vibra.power.PowerSaveLevel.OFF &&
                algoAudioAnalysisJob?.isActive != true
            ) {
                val decoder = djWindowDecoder
                if (decoder != null) {
                    val durMs = previousMeta?.duration?.takeIf { it > 0 }?.times(1_000L)
                    algoAudioAnalysisJob =
                        scope.launch(Dispatchers.IO) {
                            runCatching {
                                decoder.analyzeForAlgoIfCached(previousId, previousLocalUri, durMs)
                            }
                        }
                }
            }
        }

        if (sleepTimer.pauseWhenSongEnd) {
            pauseFromSleepTimer()
            return
        }

        crossfadeSuppressedMediaId = null

        beginHistorySession(mediaItem?.mediaId, forceNew = true)

        // Vibra: silently prefetch ONLY the single immediate next hybrid track (`i + 1`) in queue.
        val nextIndex = player.nextMediaItemIndex
        val nextMetadata =
            if (nextIndex != androidx.media3.common.C.INDEX_UNSET && nextIndex in 0 until player.mediaItemCount) {
                player.getMediaItemAt(nextIndex).metadata
            } else {
                null
            }
        if (nextMetadata != null && app.vibra.hybrid.HybridIds.isHybridTrackId(nextMetadata.id)) {
            hybridTrackPlaybackResolver.get().prefetchNext(nextMetadata)
        }


        val timelineEmpty = player.currentTimeline.isEmpty || player.mediaItemCount == 0 || player.currentMediaItem == null
        currentMediaMetadata.value = if (timelineEmpty) null else (mediaItem?.metadata ?: player.currentMetadata)
        syncTrackedPodcastSnapshot()
        updatePodcastProgressTicker(player.isPlaying)

        updateWidget()

        scrobbleManager?.onSongStop()

        // Auto-load more from queue if available
        if (!suppressAutoPlayback &&
            !timelineEmpty &&
            currentMediaMetadata.value?.isPodcast != true &&
            autoLoadMoreCached &&
            reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT &&
            player.mediaItemCount - player.currentMediaItemIndex <= 5 &&
            currentQueue.hasNextPage() &&
            player.repeatMode == REPEAT_MODE_OFF &&
            nextPageJob?.isActive != true
        ) {
            val pagingQueue = currentQueue
            val generation = queueLoadGeneration
            val initialLoad = queueLoadJob
            nextPageJob = scope.launch(SilentHandler) {
                // A preload transition can arrive before getInitialStatus has finished.
                initialLoad?.join()
                if (generation != queueLoadGeneration || currentQueue !== pagingQueue || !pagingQueue.hasNextPage()) return@launch
                val mediaItems =
                    pagingQueue
                        .nextPage()
                        .filterPlaybackContent(
                            hideExplicit = hideExplicitCached,
                            hideVideo = hideVideoCached,
                        )
                if (generation != queueLoadGeneration || currentQueue !== pagingQueue) return@launch
                // Vibra: the engine's own queue has no item to skip; a radio page is curated first.
                var page = if (pagingQueue is app.vibra.algo.steer.AlgoManaged) mediaItems else mediaItems.drop(1)
                if (algo.active && app.vibra.algo.steer.queueKindOf(pagingQueue) == app.vibra.algo.signal.QueueKind.RADIO) {
                    page =
                        algo.steering.curatePage(page, queuedSongIds())
                            .filterPlaybackContent(hideExplicitCached, hideVideoCached)
                    if (generation != queueLoadGeneration || currentQueue !== pagingQueue) return@launch
                }
                if (player.playbackState != STATE_IDLE) {
                    player.addMediaItems(page)
                } else {

                }
            }
        }

        if (!suppressAutoPlayback &&
            !timelineEmpty &&
            autoLoadMoreCached &&
            reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT &&
            player.repeatMode == REPEAT_MODE_OFF &&
            player.mediaItemCount - player.currentMediaItemIndex <= 3 &&
            queueLoadJob?.isActive != true &&
            shuffleExpandJob?.isActive != true &&
            !currentQueue.hasNextPage()
        ) {
            onInfiniteQueueEnabled()
        }

        if (player.playWhenReady && player.playbackState == Player.STATE_READY && player.currentMetadata?.isPodcast != true) {
            scrobbleManager?.onSongStart(player.currentMetadata, duration = player.duration)
        }

        transitionSaveQueueJob?.cancel()
        transitionSaveQueueJob =
            scope.launch {
                delay(300L)
                saveQueueToDisk()
            }

        if (!isCrossfading) {
            scheduleCrossfade()
        }
    }

    private fun isCurrentPlaybackItemLocal(currentMediaMetadata: MediaMetadata): Boolean =
        currentSong.value?.song?.isLocal == true ||
            currentMediaMetadata.id.trim().isLocalMediaId() ||
            player.currentMediaItem
                ?.localConfiguration
                ?.uri
                ?.shouldBypassPlayerCache() == true

    override fun onPlaybackStateChanged(
        @Player.State playbackState: Int,
    ) {
        super.onPlaybackStateChanged(playbackState)
        signalPlaybackFadeStateChanged()

        updateHistoryTrackingPlaybackState()
        if (playbackState == Player.STATE_ENDED || playbackState == Player.STATE_IDLE) {
            if (microFadeController.isFadingOutToPauseOrStop) {
                val wasStop = microFadeController.phase == app.vibra.playback.AudioFadePhase.FADING_OUT_TO_STOP
                microFadeController.cancel { applyEffectiveVolumeImmediately() }
                player.playWhenReady = false
                if (wasStop) {
                    player.stop()
                }
            } else if (microFadeController.phase == app.vibra.playback.AudioFadePhase.FADING_IN) {
                microFadeController.cancel { applyEffectiveVolumeImmediately() }
            }
            if (playbackState == Player.STATE_ENDED) {
                persistCurrentPodcastProgress(forceCompleted = true)
                // Vibra: settle pending P3 outcome when the last track in a queue finishes naturally.
                settlePendingDjOutcomeIfPlayed(forceCompleteForMediaId = player.currentMediaItem?.mediaId)
            } else {
                persistCurrentPodcastProgress(forceCompleted = false)
            }
            updatePodcastProgressTicker(false)
            downloadedUpgradeCheckJob?.cancel()
            downloadedUpgradeCheckJob = null
            enqueueCurrentHistorySessionForFinalization()
            if (!isCrossfading || playbackState == Player.STATE_IDLE) {
                cancelCrossfade(resetVolume = true, resetPauseAtEnd = true)
            }
            if (playbackState == Player.STATE_ENDED &&
                !suppressAutoPlayback &&
                player.currentMetadata?.isPodcast != true &&
                dataStore.get(AutoLoadMoreKey, true) &&
                player.repeatMode == REPEAT_MODE_OFF &&
                player.currentMediaItem != null
            ) {
                onInfiniteQueueEnabled()
            }
        } else if (playbackState == Player.STATE_READY) {
            scheduleCrossfade()
        }

        updateWidget()

        scope.launch {
            saveQueueToDisk()

        }
    }

    override fun onPlayWhenReadyChanged(
        playWhenReady: Boolean,
        reason: Int,
    ) {
        super.onPlayWhenReadyChanged(playWhenReady, reason)
        signalPlaybackFadeStateChanged()
        if (playWhenReady) {
            audioFocusState.onPlaybackResumed()
        } else if (microFadeController.isFadingIn || microFadeController.isFadingOutToPauseOrStop) {
            microFadeController.cancel { applyEffectiveVolumeImmediately() }
        }
        // Vibra: ignore programmatic pauses initiated for transient/delayed audio focus loss.
        val isUserPause =
            !playWhenReady &&
                reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST &&
                audioFocusState.onUserRequestPauseCallback()
        if (isUserPause) {
            waitingForNetworkConnection.value = false
            pendingNetworkRecoverySnapshot = null
        }
        // Vibra: a user pause cancels recovery; a terminal pause keeps the final error latched.
        if (isUserPause &&
            playbackAttempts.state.value.phase == PlaybackAttemptPhase.RECOVERING
        ) {
            playbackErrorRecoveryJob?.cancel()
            player.currentMediaItem?.mediaId?.let { resolveAudioStream.invalidate(it, StreamPurpose.PLAYBACK) }
            playbackAttempts.cancel()
        } else if (playWhenReady && player.currentMediaItem != null &&
            (
                playbackAttempts.state.value.phase == PlaybackAttemptPhase.FAILED ||
                    (playbackAttempts.state.value.phase == PlaybackAttemptPhase.IDLE && player.playbackState == Player.STATE_IDLE)
            )
        ) {
            retryPlayback()
        }
        if (playWhenReady && !isCrossfading) {
            scheduleCrossfade()
        } else if (!playWhenReady && !isCrossfading) {
            crossfadeTriggerJob?.cancel()
            crossfadeTriggerJob = null
            if (::dualDeckPlayer.isInitialized) {
                dualDeckPlayer.resetToSingleDeck()
            }
        }
    }

    override fun onPlaybackParametersChanged(playbackParameters: androidx.media3.common.PlaybackParameters) {
        super.onPlaybackParametersChanged(playbackParameters)
        // Vibra: DualDeckPlayer isolates userPlaybackParameters from transient DJ speed ratios.
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        super.onIsPlayingChanged(isPlaying)
        signalPlaybackFadeStateChanged()
        if (!isPlaying) {
            persistCurrentPodcastProgress(forceCompleted = false)
        } else {
            syncTrackedPodcastSnapshot()
        }
        updatePodcastProgressTicker(isPlaying)
        if (isPlaying && !isCrossfading) {
            scheduleCrossfade()
        }
        updateAudiblePlaybackRecovery()

        updateWidget()
        // Vibra: a downloaded update waits for the music to stop before installing.
        app.vibra.update.VibraUpdates.onPlaybackChanged(isPlaying)
    }

    // Vibra: refresh official widgets when track metadata or artwork URI updates asynchronously.
    override fun onMediaMetadataChanged(mediaMetadata: androidx.media3.common.MediaMetadata) {
        super.onMediaMetadataChanged(mediaMetadata)
        updateWidget()
    }

    private fun scheduleNextStreamPreload() {
        nextStreamPreloadScheduleJob?.cancel()
        nextStreamPreloadScheduleJob = null
        val configuration = playbackPreloadConfiguration
        if (configuration == null || !configuration.enabled || player.playbackState != Player.STATE_READY) {
            cancelNextStreamPreloadIfCreated()
            return
        }
        val delayMs =
            app.vibra.playback.NextTrackPreloadTrigger.delayUntilTriggerMs(
                positionMs = player.currentPosition,
                durationMs = player.duration,
                playbackSpeed = player.playbackParameters.speed,
            )
        when {
            delayMs == null || delayMs <= 0L -> updateNextStreamPreload()
            player.isPlaying -> {
                nextStreamPreloadScheduleJob =
                    scope.launch {
                        delay(delayMs)
                        if (player.playbackState == Player.STATE_READY) {
                            updateNextStreamPreload()
                        }
                    }
            }
            else -> Unit
        }
    }

    private fun updateNextStreamPreload() {
        val configuration = playbackPreloadConfiguration
        if (configuration == null || !configuration.enabled || player.playbackState != Player.STATE_READY) {
            cancelNextStreamPreloadIfCreated()
            return
        }

        val nextMediaItemIndex = player.nextMediaItemIndex
        if (nextMediaItemIndex == C.INDEX_UNSET ||
            nextMediaItemIndex == player.currentMediaItemIndex ||
            nextMediaItemIndex !in 0 until player.mediaItemCount
        ) {
            cancelNextStreamPreloadIfCreated()
            return
        }

        val nextMediaItem = player.getMediaItemAt(nextMediaItemIndex)
        val nextMediaId =
            (nextMediaItem.localConfiguration?.customCacheKey ?: nextMediaItem.mediaId)
                .trim()
                .takeIf(String::isNotEmpty)
        val currentMediaId =
            player.currentMediaItem
                ?.let { mediaItem -> mediaItem.localConfiguration?.customCacheKey ?: mediaItem.mediaId }
                ?.trim()
                ?.takeIf(String::isNotEmpty)
        val nextUri = nextMediaItem.localConfiguration?.uri
        if (nextMediaId == null ||
            nextMediaId == currentMediaId ||
            nextMediaId.isLocalMediaId() ||
            nextUri == null ||
            nextUri.shouldBypassYouTubeResolver()
        ) {
            cancelNextStreamPreloadIfCreated()
            return
        }

        val nextExternalQuery =
            if (externalSourceRouter.hasActiveAudioSources()) {
                buildExternalQueryForMediaItem(nextMediaItem, nextMediaId)
            } else {
                null
            }
        val allowExternalPrefetch =
            nextExternalQuery != null &&
                (!downloadCache.isFullyCached(nextMediaId) || (upgradeDownloadedQualityOnWifi && isNetworkCurrentlyUnmetered()))

        nextStreamPreloaderCreated = true
        nextStreamPreloader.get().updateTarget(
            request =
                AudioStreamRequest(
                    mediaId = nextMediaId,
                    playlistId = null,
                    quality = configuration.quality,
                    networkMetered = isLowDataModeActive(),
                    purpose = StreamPurpose.PLAYBACK,
                    authState = configuration.authState,
                    pinnedFormatId = null,
                    // Vibra: the upcoming song must retain its exact video ID as well.
                    allowCatalogReplacement = false,
                    // Vibra: skips the video request in battery saver or when player artwork video is disabled.
                    artworkVideo =
                        playerArtworkVideoEnabledCached &&
                            !hideVideoCached &&
                            PowerSave.level.value == PowerSaveLevel.OFF &&
                            (nextMediaItem.metadata?.isMusicVideo == true || nextMediaItem.metadata?.isPodcast == true) &&
                            !isLowDataModeActive(),
                ),
            externalQuery = nextExternalQuery,
            allowExternalPrefetch = allowExternalPrefetch,
        )
    }

    override fun onEvents(
        player: Player,
        events: Player.Events,
    ) {
        if (events.containsAny(
                Player.EVENT_PLAYBACK_STATE_CHANGED,
                Player.EVENT_IS_PLAYING_CHANGED,
                Player.EVENT_MEDIA_ITEM_TRANSITION,
                Player.EVENT_POSITION_DISCONTINUITY,
                Player.EVENT_PLAYBACK_PARAMETERS_CHANGED,
                Player.EVENT_TIMELINE_CHANGED,
                Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                Player.EVENT_REPEAT_MODE_CHANGED,
            )
        ) {
            scheduleNextStreamPreload()
            // Vibra: edits, shuffle and seeks can change the widget without a media transition.
            if (events.containsAny(
                    Player.EVENT_TIMELINE_CHANGED,
                    Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                    Player.EVENT_POSITION_DISCONTINUITY,
                ) && app.vibra.widget.QueueWidget.ids(applicationContext).isNotEmpty()
            ) {
                updateWidget()
            }
        }
        if (events.containsAny(
                Player.EVENT_MEDIA_ITEM_TRANSITION,
                Player.EVENT_TIMELINE_CHANGED,
                Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                Player.EVENT_REPEAT_MODE_CHANGED,
            )
        ) {
            requestOfficialAudioSubstitution()
        }
        val currentMediaId = player.currentMediaItem?.mediaId
        if (currentMediaId == null && currentHistoryMediaId != null) {
            beginHistorySession(null, forceNew = true)
        } else if (currentHistoryMediaId == null && currentMediaId != null) {
            beginHistorySession(currentMediaId)
        }
        if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) ||
            (player.playerError == null && events.contains(Player.EVENT_POSITION_DISCONTINUITY))
        ) {
            playbackErrorRecoveryJob?.cancel()
            playbackErrorRecoveryJob = null
        }
        if (
            (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) && player.playbackState == Player.STATE_READY) ||
            (events.contains(Player.EVENT_IS_PLAYING_CHANGED) && player.isPlaying) ||
            // Vibra: gapless transitions can keep both isPlaying and STATE_READY unchanged.
            events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)
        ) {
            if (player.isPlaying || (player.playbackState == Player.STATE_READY && !player.playWhenReady)) {
                currentMediaId?.let { id ->
                    playbackRecoveryBackoff.onPlaybackRecovered(id)
                    playbackAttempts.current(id)?.let {
                        playbackAttempts.ready(it.id, id, SystemClock.elapsedRealtime())
                    }
                    refreshActivePlaybackQualityAsync(id)
                    if (player.isPlaying) {
                        maybeScheduleDownloadedWifiUpgrade(id)
                    }
                }
            }
            ensureAudiblePlaybackVolume("player_event")
        }
        if (events.containsAny(
                Player.EVENT_PLAYBACK_STATE_CHANGED,
                Player.EVENT_PLAY_WHEN_READY_CHANGED,
                Player.EVENT_IS_PLAYING_CHANGED,
            )
        ) {
            updateAudiblePlaybackRecovery()
        }
        if (events.contains(Player.EVENT_MEDIA_METADATA_CHANGED)) {
            currentMediaMetadata.value = player.currentMetadata
        }
        if (events.containsAny(
                Player.EVENT_PLAYBACK_STATE_CHANGED,
                Player.EVENT_PLAY_WHEN_READY_CHANGED,
                Player.EVENT_IS_PLAYING_CHANGED,
            )
        ) {
            updateHistoryTrackingPlaybackState()
        }
        if (events.contains(Player.EVENT_DEVICE_VOLUME_CHANGED)) {
            handleDeviceMuteStateChanged()
        }
        if (pauseOnDeviceMuteEnabled && events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED) && this.player.playWhenReady && isDeviceMutedNow()) {
            handleDeviceMuteStateChanged(playbackRequestedWhileMuted = true)
        }
        if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) &&
            (this.player.playbackState == Player.STATE_IDLE || this.player.playbackState == Player.STATE_ENDED)
        ) {
            wasAutoPausedByDeviceMute = false
            unregisterMuteRecoveryObserver()
            updateAudiblePlaybackRecovery()
        }
        if (pauseOnDeviceMuteEnabled &&
            events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) &&
            this.player.playWhenReady &&
            isDeviceMutedNow()
        ) {
            handleDeviceMuteStateChanged(playbackRequestedWhileMuted = true)
        }
        if (events.containsAny(
                Player.EVENT_PLAYBACK_STATE_CHANGED,
                Player.EVENT_PLAY_WHEN_READY_CHANGED,
            )
        ) {
            if (player.playWhenReady && shouldKeepAudioEffectSessionOpen()) {
                ensureAudioFocusForActivePlayback()
            }
            if (player.playWhenReady) {
                ensureForegroundPlaybackService()
            }
            if (hasResumablePlaybackNotification()) {
                cancelIdleStop()
            } else {
                scheduleStopIfIdle()
            }
        }

        if (events.containsAny(EVENT_TIMELINE_CHANGED, EVENT_POSITION_DISCONTINUITY)) {
            currentMediaMetadata.value = player.currentMetadata
        }
        if (events.contains(EVENT_TIMELINE_CHANGED) && !isCrossfading) {
            scheduleCrossfade()
        }
        if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) {
            currentMediaMetadata.value = player.currentMetadata
        }

        // Single unified ListenBrainz playing_now follow-up: checks cached prefs BEFORE querying Room
        // so default (disabled) installations do 0 SQLite queries per playback event.
        if (events.containsAny(
                EVENT_TIMELINE_CHANGED,
                EVENT_POSITION_DISCONTINUITY,
                Player.EVENT_PLAYBACK_STATE_CHANGED,
                Player.EVENT_PLAY_WHEN_READY_CHANGED,
                Player.EVENT_IS_PLAYING_CHANGED,
                Player.EVENT_MEDIA_ITEM_TRANSITION,
            )
        ) {
            val currentMetadata = player.currentMetadata
            if (currentMetadata?.isPodcast != true) {
                val currentMediaId = player.currentMediaItem?.mediaId
                val currentDuration = player.duration
                val currentPosition = player.currentPosition
                ioScope.launch {
                    try {
                        val lbEnabled = dataStore.get(ListenBrainzEnabledKey, false)
                        if (!lbEnabled) return@launch
                        val lbToken = dataStore.get(ListenBrainzTokenKey, "")
                        val historyPaused = dataStore.get(PauseListenHistoryKey, false)
                        if (lbToken.isNullOrBlank() || historyPaused) return@launch
                        val song = if (currentMediaId != null) database.song(currentMediaId).first() else null
                        val finalSong =
                            resolveScrobbleSong(
                                dbSong = song,
                                mediaMetadata = currentMetadata,
                                durationMs = currentDuration,
                            ) ?: return@launch
                        ListenBrainzManager.submitPlayingNow(
                            this@MusicService,
                            lbToken,
                            finalSong,
                            currentPosition,
                        )
                    } catch (e: Exception) {
                        Timber.tag("MusicService").v(e, "ListenBrainz playing_now submit failed")
                    }
                }
            }
        }

        if (events.containsAny(Player.EVENT_IS_PLAYING_CHANGED)) {
            // Scrobble: Track play/pause state
            if (player.currentMetadata?.isPodcast != true) {
                scrobbleManager?.onPlayerStateChanged(player.isPlaying, player.currentMetadata, duration = player.duration)
            }
        }

        // Persist queue on play/pause so a force-stop right after pausing still restores the correct position
        if (events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED) && player.mediaItemCount > 0) {
            scope.launch(SilentHandler) {
                saveQueueToDisk()

            }
        }
    }

    override fun onPositionDiscontinuity(
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int,
    ) {
        super.onPositionDiscontinuity(oldPosition, newPosition, reason)
        val isSeekDiscontinuity =
            reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT
        val oldMeta = oldPosition.mediaItem?.metadata
        if (oldMeta?.isPodcast == true && oldMeta.id != newPosition.mediaItem?.mediaId) {
            val durMs = oldMeta.duration.takeIf { it > 0 }?.times(1_000L) ?: lastTrackedPodcastDurationMs
            if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                podcastProgressStore.get().markCompleted(oldMeta.id, durMs)
            } else {
                podcastProgressStore.get().recordProgress(oldMeta.id, oldPosition.positionMs, durMs)
            }
        } else if (isSeekDiscontinuity) {
            persistCurrentPodcastProgress(forceCompleted = false)
        }
        if (isSeekDiscontinuity && isCrossfading && instantSmartCommitJob?.isActive != true) {
            // Vibra: P3 observe mid-mix skip/seek abort as a soft negative hint.
            recordMidMixSkipIfActive()
            cancelCrossfade(resetVolume = true, resetPauseAtEnd = true)
        } else if (isSeekDiscontinuity) {
            // Vibra: P3 observe intro rewind (< 2.5 s) or immediate post-transition skip.
            observePostTransitionSeek(oldPosition, newPosition)
        } else if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
            settlePendingDjOutcomeIfPlayed(forceCompleteForMediaId = oldPosition.mediaItem?.mediaId)
        }
        if (!isCrossfading) {
            scheduleCrossfade()
        }
    }

    private fun recordMidMixSkipIfActive() {
        val obs = activeDjObservation ?: return
        activeDjObservation = null
        if (crossfadeProgress in 0.08f..0.95f) {
            djPreferenceStore.record(obs, app.vibra.dj.DjTransitionOutcome.SKIPPED_DURING_MIX)
        }
    }

    private fun settlePendingDjOutcomeIfPlayed(
        forceCompleteForMediaId: String? = null,
    ) {
        val pending = pendingDjOutcome ?: return
        val currentId = if (::player.isInitialized) player.currentMediaItem?.mediaId else null
        if (forceCompleteForMediaId != null && forceCompleteForMediaId == pending.incomingMediaId) {
            pendingDjOutcome = null
            djPreferenceStore.record(pending.observation, app.vibra.dj.DjTransitionOutcome.COMPLETED)
            return
        }
        if (currentId != pending.incomingMediaId) {
            // Unrelated track is now playing: discard abandoned outcome instead of falsely completing it.
            pendingDjOutcome = null
            return
        }
        val playedMs = (player.currentPosition - pending.handoverPositionMs).coerceAtLeast(0L)
        if (playedMs >= 10_000L) {
            pendingDjOutcome = null
            djPreferenceStore.record(pending.observation, app.vibra.dj.DjTransitionOutcome.COMPLETED)
        }
    }

    private fun observePostTransitionSeek(
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
    ) {
        val pending = pendingDjOutcome ?: return
        val oldId = oldPosition.mediaItem?.mediaId
        val newId = newPosition.mediaItem?.mediaId
        val playedMs = (oldPosition.positionMs - pending.handoverPositionMs).coerceAtLeast(0L)
        when {
            oldId == pending.incomingMediaId &&
                newId == pending.incomingMediaId &&
                playedMs <= 14_000L &&
                oldPosition.positionMs >= 3_500L &&
                newPosition.positionMs <= 2_500L &&
                pending.observation.introSkippedMs >= 3_000L -> {
                pendingDjOutcome = null
                djPreferenceStore.record(pending.observation, app.vibra.dj.DjTransitionOutcome.INTRO_REWIND)
            }

            oldId == pending.incomingMediaId && newId != pending.incomingMediaId -> {
                pendingDjOutcome = null
                when {
                    playedMs <= 8_000L ->
                        djPreferenceStore.record(pending.observation, app.vibra.dj.DjTransitionOutcome.SKIPPED_RIGHT_AFTER)
                    playedMs >= 10_000L ->
                        djPreferenceStore.record(pending.observation, app.vibra.dj.DjTransitionOutcome.COMPLETED)
                    // 8..10 s abandon: neutral discard, never leaks onto subsequent tracks.
                }
            }

            oldId != pending.incomingMediaId && newId != pending.incomingMediaId -> {
                pendingDjOutcome = null
            }

            playedMs >= 10_000L -> {
                pendingDjOutcome = null
                djPreferenceStore.record(pending.observation, app.vibra.dj.DjTransitionOutcome.COMPLETED)
            }
        }
    }

    override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
        updateNotification()
        if (shuffleModeEnabled) {
            applyCurrentFirstShuffleOrder()
        }

        // Save state when shuffle mode changes - must be on Main thread to access player
        scope.launch {
            saveQueueToDisk()

        }
        if (!isCrossfading) {
            scheduleCrossfade()
        }
    }

    override fun onRepeatModeChanged(repeatMode: Int) {
        updateNotification()
        scope.launch {
            dataStore.edit { settings ->
                settings[RepeatModeKey] = repeatMode
            }
        }

        // Save state when repeat mode changes - must be on Main thread to access player
        scope.launch {
            saveQueueToDisk()

        }
        if (!isCrossfading) {
            scheduleCrossfade()
        }
    }

    override fun onPlayerError(error: PlaybackException) {
        super.onPlayerError(error)
        val snapshot = capturePlaybackRecoverySnapshot() ?: return
        val attempt = playbackAttempts.current(snapshot.mediaId) ?: if (player.playWhenReady) {
            playbackAttempts.begin(snapshot.mediaId)
        } else return
        if (attempt.phase == PlaybackAttemptPhase.FAILED || attempt.phase == PlaybackAttemptPhase.IDLE) return
        playbackErrorRecoveryJob?.cancel()
        playbackErrorRecoveryJob = scope.launch { handlePlaybackError(error, snapshot, attempt.id) }
    }

    fun bypassPlaybackCacheForDebug(mediaIds: List<String>) {
        // Vibra: exercise real network recovery without deleting the emulator's cached songs.
        if (BuildConfig.DEBUG) cacheBypassMediaIds.addAll(mediaIds)
    }

    /** Vibra: explicit retry starts a new identity and the full chain, at the saved time. */
    fun retryPlayback() {
        val snapshot = capturePlaybackRecoverySnapshot() ?: return
        playbackErrorRecoveryJob?.cancel()
        playbackErrorRecoveryJob = null
        playbackRecoveryBackoff.reset()
        waitingForNetworkConnection.value = false
        pendingNetworkRecoverySnapshot = null
        resolveAudioStream.invalidate(snapshot.mediaId, StreamPurpose.PLAYBACK)
        YTPlayerUtils.invalidateCachedStreamUrls(snapshot.mediaId)
        playbackAttempts.begin(snapshot.mediaId)
        preparePlaybackFromSnapshot(snapshot.copy(playWhenReady = true))
    }

    private suspend fun handlePlaybackError(error: PlaybackException, snapshot: PlaybackRecoverySnapshot, attemptId: Long) {
        val mediaId = snapshot.mediaId
        if (!playbackAttempts.isCurrent(attemptId, mediaId) || player.currentMediaItem?.mediaId != mediaId) return

        // Resilient rollback: if an active hot-swapped external stream fails (403, timeout, decoder error),
        // roll back immediately to the reliable anchor (local download or InnerTube) at the exact saved position
        // and latch this instance as non-upgradable to prevent ping-pong loops.
        val failedUpgrade = externalUpgradeSession.consumeForRollback(mediaId)
        if (failedUpgrade != null) {
            Timber.tag(TAG).w(
                error,
                "External upgraded stream (%s) failed for %s; rolling back to %s at %dms",
                failedUpgrade.sourceId,
                mediaId,
                failedUpgrade.anchor,
                snapshot.positionMs,
            )
            externalSourceRouter.reportExternalPlaybackFailure(failedUpgrade.sourceId)
            externalSourceRouter.markRollbackBlocked(mediaId)
            refreshActivePlaybackQualityAsync(mediaId)
            val rolledBack =
                if (::dualDeckPlayer.isInitialized && !isCastConnected()) {
                    dualDeckPlayer.hotSwapCurrentItemAt(snapshot.positionMs, playWhenReady = true)
                } else {
                    preparePlaybackFromSnapshot(snapshot.copy(playWhenReady = true))
                }
            if (rolledBack) return
        }
        // Also handle an immediate (non-hot-swapped) external stream failure by tripping its breaker and falling back.
        val activeExternal = externalSourceRouter.activeStreamInfo.value[mediaId]
        if (activeExternal != null && !mediaId.startsWith(app.vibra.playback.ExternalAwareMediaSourceFactory.EXT_PREFIX)) {
            externalSourceRouter.reportExternalPlaybackFailure(activeExternal.sourceId)
            externalSourceRouter.markRollbackBlocked(mediaId)
            externalUpgradeSession.markBlockedForCurrentInstance(mediaId)
            refreshActivePlaybackQualityAsync(mediaId)
            if (::dualDeckPlayer.isInitialized && !isCastConnected() &&
                dualDeckPlayer.hotSwapCurrentItemAt(snapshot.positionMs, playWhenReady = true)
            ) {
                return
            }
        }

        // Vibra: if a substituted official audio track failed, fall back to the original music video before generic recovery.
        if (restoreOfficialAudioSource()) return

        val local = mediaId.isLocalMediaId() ||
            player.currentMediaItem?.localConfiguration?.uri?.shouldBypassPlayerCache() == true
        val downloaded = withContext(Dispatchers.IO) {
            !local && runCatching { downloadCache.isFullyCached(mediaId) }.getOrDefault(false)
        }
        if (!playbackAttempts.isCurrent(attemptId, mediaId) || player.currentMediaItem?.mediaId != mediaId) return
        var cause: Throwable? = error
        var contentRestricted = false
        var cacheCorrupted = false
        while (cause != null) {
            if (cause is YTPlayerUtils.LoginRequiredForPlaybackException) contentRestricted = true
            if (cause is Cache.CacheException) cacheCorrupted = true
            cause = cause.cause
        }
        val classification = app.vibra.playback.PlaybackErrorClassifier.classify(error)
        if (classification.isExpiredOrRejectedStream) {
            classification.rejectedStreamUrl?.let(resolveAudioStream::reportRejectedStream)
            resolveAudioStream.invalidateSession()
        }
        if (!local && !downloaded && !contentRestricted &&
            error.errorCode < PlaybackException.ERROR_CODE_DRM_UNSPECIFIED
        ) {
            if (!isNetworkCurrentlyConnected()) {
                // Keep service alive and resume automatically from the exact position when connectivity returns.
                pendingNetworkRecoverySnapshot = snapshot.copy(playWhenReady = true)
                waitingForNetworkConnection.value = true
                return
            }
            val backoffDelayMs = playbackRecoveryBackoff.nextBackoffDelayMs(mediaId)
            val next =
                if (backoffDelayMs != null) {
                    playbackAttempts.advance(
                        attemptId,
                        mediaId,
                        YouTube.currentPlaybackAuthState().hasLoginCookie,
                        SystemClock.elapsedRealtime(),
                    )
                } else {
                    null
                }
            if (next != null && backoffDelayMs != null) {
                val isTransientTransport =
                    !classification.isExpiredOrRejectedStream &&
                        !cacheCorrupted &&
                        (classification.isTransientTransport || error.isTransientNetworkFailure())
                if (next.stage == app.vibra.playback.PlaybackStage.REFRESHED &&
                    !classification.isExpiredOrRejectedStream &&
                    !isTransientTransport
                ) {
                    resolveAudioStream.invalidateSession()
                }
                // Never splice a new provider/representation into previously cached native bytes,
                // but keep playerCache usable when merely re-opening a refreshed native URL after a transport drop.
                if (next.stage != app.vibra.playback.PlaybackStage.REFRESHED ||
                    classification.isExpiredOrRejectedStream ||
                    cacheCorrupted
                ) {
                    cacheBypassMediaIds.add(mediaId)
                }
                cancelNextStreamPreloadIfCreated()
                cancelCrossfade(resetVolume = true, resetPauseAtEnd = true)
                resolveAudioStream.invalidate(mediaId, StreamPurpose.PLAYBACK)
                YTPlayerUtils.invalidateCachedStreamUrls(mediaId)
                delay(backoffDelayMs)
                if (playbackAttempts.isCurrent(attemptId, mediaId) && player.currentMediaItem?.mediaId == mediaId) {
                    preparePlaybackFromSnapshot(snapshot.copy(playWhenReady = true))
                }
                return
            }
        }
        // Errors stay latched until retry, dismissal or an explicit track change; no automatic skip.
        waitingForNetworkConnection.value = false
        pendingNetworkRecoverySnapshot = null
        playbackAttempts.fail(attemptId, mediaId, if (contentRestricted || local || downloaded) error else PlaybackException(
            getString(R.string.vibra_playback_final_error), app.vibra.playback.PlaybackSourcesExhausted(), error.errorCode,
        ))
        player.pause()
    }

    private suspend fun trimPlayerCacheToBytes(limitBytes: Long) {
        if (limitBytes <= 0L) return

        withContext(Dispatchers.IO) {
            val cacheDir = StorageLocationRepository.cacheDirectory(this@MusicService, StorageFolderKind.SONG_CACHE)
            val currentSpace = runCatching { playerCache.cacheSpace }.getOrNull() ?: 0L
            var totalBytes = if (currentSpace > 0L) currentSpace else cacheDir.directorySizeBytes()
            if (totalBytes <= limitBytes) return@withContext

            data class Candidate(
                val key: String,
                val lastTouchTimestamp: Long,
                val sizeBytes: Long,
            )

            val candidates =
                runCatching {
                    playerCache.keys
                        .mapNotNull { key ->
                            runCatching {
                                val spans = playerCache.getCachedSpans(key)
                                if (spans.isEmpty()) return@runCatching null
                                val oldestTouch = spans.minOf { it.lastTouchTimestamp }
                                val sizeBytes = spans.sumOf { it.length }
                                Candidate(key = key, lastTouchTimestamp = oldestTouch, sizeBytes = sizeBytes)
                            }.getOrNull()
                        }.sortedBy { it.lastTouchTimestamp }
                }.getOrNull().orEmpty()

            for (candidate in candidates) {
                if (totalBytes <= limitBytes) break
                val removedSize = candidate.sizeBytes.coerceAtLeast(0L)
                runCatching { playerCache.removeResource(candidate.key) }
                totalBytes -= removedSize
            }
        }
    }

    private fun createPlayerCacheDataSourceFactory(cacheWriteEnabled: Boolean): CacheDataSource.Factory =
        CacheDataSource
            .Factory()
            .setCache(playerCache)
            .setUpstreamDataSourceFactory(createResolvedUpstreamDataSourceFactory())
            .apply {
                if (!cacheWriteEnabled) {
                    setCacheWriteDataSinkFactory(null)
                }
            }.setFlags(FLAG_IGNORE_CACHE_ON_ERROR)

    private fun createDataSourceFactory(): DataSource.Factory {
        val downloadedFactory =
            CacheDataSource.Factory()
                .setCache(downloadCache)
                .setCacheWriteDataSinkFactory(null)
        val completePlayerCacheFactory =
            CacheDataSource.Factory()
                .setCache(playerCache)
                .setCacheWriteDataSinkFactory(null)
        val streamingFactory = DataSource.Factory {
            createPlayerCacheDataSourceFactory(
                cacheWriteEnabled = !isLowDataModeActive(),
            ).createDataSource()
        }
        val directFactory = createResolvedUpstreamDataSourceFactory()

        return DataSource.Factory {
            SchemeRoutingDataSource { dataSpec ->
                val mediaId = dataSpec.key
                if (mediaId != null && playbackAttempts.current(mediaId)?.stage?.let {
                        it != PlaybackStage.DIRECT && it != PlaybackStage.REFRESHED
                    } == true
                ) {
                    cacheBypassMediaIds.add(mediaId)
                }
                val route =
                    app.vibra.playback.LocalFirstDataSourceRouter.select(
                        uriScheme = dataSpec.uri.scheme,
                        mediaId = mediaId,
                        isDownloadComplete = { id -> downloadCache.isFullyCached(id) },
                        isPlayerCacheComplete = { id -> playerCache.isFullyCached(id) },
                        isCacheBypassed = { id -> id in cacheBypassMediaIds },
                    )
                when (route) {
                    app.vibra.playback.LocalFirstSourceRoute.LOCAL_URI -> directFactory
                    app.vibra.playback.LocalFirstSourceRoute.COMPLETE_DOWNLOAD -> downloadedFactory
                    app.vibra.playback.LocalFirstSourceRoute.COMPLETE_PLAYER_CACHE -> {
                        if (mediaId != null) {
                            database.getFormatByIdBlocking(mediaId)?.let { format ->
                                format.toCastMimeType()?.let { castMimeTypeCache.put(mediaId, it) }
                                audioNormalizationFactorCache[mediaId] =
                                    calculateAudioNormalizationFactor(format, normalizeAudio = true)
                            }
                        }
                        completePlayerCacheFactory
                    }
                    app.vibra.playback.LocalFirstSourceRoute.DIRECT_STREAMING -> directFactory
                    app.vibra.playback.LocalFirstSourceRoute.CACHED_STREAMING -> {
                        if (mediaId != null) {
                            database.getFormatByIdBlocking(mediaId)?.let { format ->
                                format.toCastMimeType()?.let { castMimeTypeCache.put(mediaId, it) }
                                audioNormalizationFactorCache[mediaId] =
                                    calculateAudioNormalizationFactor(format, normalizeAudio = true)
                            }
                            scope.launch(Dispatchers.IO) { recoverSong(mediaId) }
                        }
                        streamingFactory
                    }
                }
            }
        }
    }

    private fun Cache.isFullyCached(mediaId: String): Boolean {
        val contentLength = ContentMetadata.getContentLength(getContentMetadata(mediaId))
        return contentLength > 0L && isCached(mediaId, 0L, contentLength)
    }

    private fun createResolvedUpstreamDataSourceFactory(): DataSource.Factory {
        val httpFactory = OkHttpDataSource.Factory(playbackHttpClient)
        val chunkedFactory = DataSource.Factory {
            ChunkedDataSource(httpFactory.createDataSource(), CHUNK_LENGTH)
        }
        val mediaFactory = DefaultDataSource.Factory(this, chunkedFactory)
        return ResolvingDataSource.Factory(mediaFactory, ::resolvePlaybackDataSpec)
    }

    private fun String?.toCastMimeType(): String? {
        val normalized = this?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val baseType = normalized.substringBefore(';').trim()
        return normalized.takeIf {
            baseType.contains('/') && !baseType.endsWith("/*")
        }
    }

    private fun FormatEntity.toCastMimeType(): String? {
        val normalizedMimeType = mimeType.toCastMimeType() ?: return null
        val normalizedCodecs = codecs.trim()
        return if (normalizedCodecs.isEmpty() || normalizedMimeType.contains("codecs=", ignoreCase = true)) {
            normalizedMimeType
        } else {
            "$normalizedMimeType; codecs=\"$normalizedCodecs\""
        }
    }

    private fun resolveMediaItemForCast(
        mediaItem: MediaItem,
        blocking: Boolean,
    ): MediaItem {
        val localConfiguration = mediaItem.localConfiguration ?: return mediaItem
        val uri = localConfiguration.uri
        if (uri.shouldBypassYouTubeResolver()) return mediaItem
        val mediaId = localConfiguration.customCacheKey ?: mediaItem.mediaId
        val lowDataModeActive = isLowDataModeActive()
        val request =
            AudioStreamRequest(
                mediaId = mediaId,
                quality = if (lowDataModeActive) AudioQuality.LOW else audioQuality,
                networkMetered = lowDataModeActive,
                purpose = StreamPurpose.PLAYBACK,
                authState = YouTube.currentPlaybackAuthState(),
            )
        val resolved =
            if (blocking) {
                resolveAudioStream.resolveBlocking(request)
            } else {
                resolveAudioStream.peek(request) ?: return mediaItem
            }
        val resolvedMimeType =
            localConfiguration.mimeType.toCastMimeType()
                ?: castMimeTypeCache.get(mediaId)
                ?: resolved.castMimeType()
        return mediaItem
            .buildUpon()
            .setUri(resolved.url)
            .apply { resolvedMimeType?.let(::setMimeType) }
            .build()
    }

    private fun ResolvedAudioStream.castMimeType(): String? =
        if (codecs.isBlank()) mimeType.toCastMimeType() else "$mimeType; codecs=\"$codecs\"".toCastMimeType()

    /**
     * Vibra: resolves [mediaId]'s music video picture for the player when no playback
     * resolution has (audio served from the cache needs none). Low priority, best effort.
     */
    fun requestArtworkVideo(mediaId: String) {
        // Vibra: no decorative video streams while disabled, in low-data mode, or in battery saver.
        if (!playerArtworkVideoEnabledCached || hideVideoCached || isLowDataModeActive() || PowerSave.level.value != PowerSaveLevel.OFF) return
        ioScope.launch {
            runCatching {
                resolveAudioStream.preload(
                    AudioStreamRequest(
                        mediaId = mediaId,
                        quality = audioQuality,
                        networkMetered = false,
                        purpose = StreamPurpose.PLAYBACK,
                        authState = YouTube.currentPlaybackAuthState(),
                        artworkVideo = playerArtworkVideoEnabledCached && !hideVideoCached && PowerSave.level.value == PowerSaveLevel.OFF,
                    ),
                )
            }.onFailure { if (it is CancellationException) throw it }
        }
    }

    /**
     * Vibra: reloads the current queue item at the same position when the user overrides
     * its local-file match in the song dialog so the change takes effect immediately.
     */
    fun reprepareTrackIfCurrent(mediaId: String) {
        scope.launch {
            val currentItem = player.currentMediaItem ?: return@launch
            if (currentItem.mediaId != mediaId) return@launch
            if (isCastConnected() || !::dualDeckPlayer.isInitialized) return@launch
            val resumePositionMs = player.currentPosition.coerceAtLeast(0L)
            val wasPlaying = player.playWhenReady
            resetExternalUpgradeScopeForTrack(mediaId)
            if (dualDeckPlayer.phase == app.vibra.dj.playback.DualDeckPhase.IDLE_SINGLE) {
                dualDeckPlayer.abortPreBufferedQualityHotSwap()
            }
            externalSourceRouter.consumeHotSwapStream(mediaId)
            externalSourceRouter.clearStreamInfo(mediaId)
            localPlaybackMatchTracker.clear(mediaId)
            dualDeckPlayer.hotSwapCurrentItemAt(
                positionMs = resumePositionMs,
                playWhenReady = wasPlaying,
            )
            refreshActivePlaybackQualityAsync(mediaId)
        }
    }

    /**
     * Vibra: captures a live runtime telemetry snapshot for the Stats for nerds card inside Details.
     * Reads player state on Main and cache stats on Dispatchers.IO.
     */
    suspend fun capturePlaybackStatsSnapshot(mediaId: String): app.vibra.playback.PlaybackStatsSnapshot? {
        val currentItem = player.currentMediaItem ?: return null
        if (currentItem.mediaId != mediaId) return null

        val activeAudioFormat =
            player.currentTracks.groups
                .asSequence()
                .filter { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
                .flatMap { group ->
                    (0 until group.length).asSequence()
                        .filter { group.isTrackSelected(it) }
                        .map { group.getTrackFormat(it) }
                }
                .firstOrNull()
        val bitDepth =
            when (activeAudioFormat?.pcmEncoding) {
                C.ENCODING_PCM_16BIT -> 16
                C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 24
                C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN, C.ENCODING_PCM_FLOAT -> 32
                else -> if (lastDecodedMediaId == mediaId) lastDecodedBitDepth else null
            }
        val sampleRateHz =
            activeAudioFormat?.sampleRate?.takeIf { it > 0 }
                ?: if (lastDecodedMediaId == mediaId) lastDecodedSampleRateHz else null
        val bitrateKbps =
            (activeAudioFormat?.bitrate?.takeIf { it > 0 }
                ?: if (lastDecodedMediaId == mediaId) lastDecodedBitrateBps else null)?.div(1_000)
        val channelCount = activeAudioFormat?.channelCount?.takeIf { it > 0 }
        val decoderCodec = activeAudioFormat?.codecs?.takeIf { it.isNotBlank() }
        val decoderMime = activeAudioFormat?.sampleMimeType ?: activeAudioFormat?.containerMimeType

        val positionMs = player.currentPosition.coerceAtLeast(0L)
        val durationMs = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
        val bufferedPositionMs = player.bufferedPosition.coerceAtLeast(positionMs)
        val bufferedPercentage = player.bufferedPercentage.coerceIn(0, 100)
        val playbackParams = player.playbackParameters
        val audioSessionId = localPlayer.audioSessionId
        val playbackStateLabel =
            when (player.playbackState) {
                Player.STATE_IDLE -> "IDLE"
                Player.STATE_BUFFERING -> "BUFFERING"
                Player.STATE_READY -> "READY"
                Player.STATE_ENDED -> "ENDED"
                else -> "UNKNOWN"
            }
        val playWhenReady = player.playWhenReady
        val attempt = playbackAttempts.state.value
        val activeLocalMatch = localPlaybackMatchTracker.activeFor(mediaId)
        val activeExt = externalSourceRouter.activeStreamInfo.value[mediaId]
        val uriScheme =
            if (activeLocalMatch != null) {
                "content"
            } else {
                currentItem.localConfiguration?.uri?.scheme
            }
        val cacheKey = currentItem.localConfiguration?.customCacheKey?.takeIf { it.isNotBlank() } ?: mediaId
        val normEnabled = audioNormalizationEnabled
        val normFactor = if (normEnabled) (audioNormalizationFactorCache[mediaId] ?: normalizeFactor.value) else 1f
        val qualityState = _activePlaybackQuality.value?.takeIf { it.mediaId == mediaId }

        val (route, cachedBytes) =
            withContext(Dispatchers.IO) {
                val selectedRoute =
                    app.vibra.playback.LocalFirstDataSourceRouter.select(
                        uriScheme = uriScheme,
                        mediaId = cacheKey,
                        isDownloadComplete = { id -> runCatching { downloadCache.isFullyCached(id) }.getOrDefault(false) },
                        isPlayerCacheComplete = { id -> runCatching { playerCache.isFullyCached(id) }.getOrDefault(false) },
                        isCacheBypassed = { id -> id in cacheBypassMediaIds },
                    )
                val bytes =
                    when (selectedRoute) {
                        app.vibra.playback.LocalFirstSourceRoute.LOCAL_URI -> 0L
                        app.vibra.playback.LocalFirstSourceRoute.COMPLETE_DOWNLOAD ->
                            runCatching { downloadCache.getCachedBytes(cacheKey, 0L, Long.MAX_VALUE) }.getOrDefault(0L)
                        else ->
                            runCatching { playerCache.getCachedBytes(cacheKey, 0L, Long.MAX_VALUE) }.getOrDefault(0L)
                    }
                selectedRoute to bytes.coerceAtLeast(0L)
            }

        val sourceLabel =
            when {
                activeLocalMatch != null -> getString(R.string.vibra_local_match_source_label)
                activeExt != null -> activeExt.sourceLabel
                mediaId.isLocalMediaId() -> getString(R.string.vibra_local_match_source_label)
                qualityState != null -> qualityState.sourceLabel
                route == app.vibra.playback.LocalFirstSourceRoute.COMPLETE_DOWNLOAD -> "Offline"
                else -> "YouTube Music"
            }

        return app.vibra.playback.PlaybackStatsSnapshot(
            mediaId = mediaId,
            sourceLabel = sourceLabel,
            deliveryRouteLabel = route.name,
            decoderCodec = decoderCodec ?: qualityState?.codec,
            decoderMimeType = decoderMime,
            sampleRateHz = sampleRateHz ?: qualityState?.sampleRateHz,
            bitDepth = bitDepth ?: qualityState?.bitDepth,
            channelCount = channelCount,
            bitrateKbps = bitrateKbps ?: qualityState?.bitrateKbps,
            positionMs = positionMs,
            durationMs = durationMs,
            bufferedPositionMs = bufferedPositionMs,
            bufferedPercentage = bufferedPercentage,
            cachedBytes = cachedBytes,
            cacheKey = cacheKey,
            audioSessionId = audioSessionId,
            speed = playbackParams.speed,
            pitch = playbackParams.pitch,
            normalizationEnabled = normEnabled,
            normalizationFactor = normFactor,
            playbackStateLabel = playbackStateLabel,
            playWhenReady = playWhenReady,
            attemptStageLabel = attempt.stage.name,
            attemptCount = attempt.id.toInt().coerceAtLeast(0),
            lastErrorSummary = player.playerError?.errorCodeName,
            matchedLocalTitle = activeLocalMatch?.localTitle,
            matchedLocalManual = activeLocalMatch?.isManual,
        )
    }

    // Vibra: whether [mediaId] is a music video or YouTube podcast episode whose picture the player can show.
    private fun supportsArtworkVideo(mediaId: String): Boolean {
        val current = currentMediaMetadata.value?.takeIf { it.id == mediaId }
        if (current != null) return current.isMusicVideo || current.isPodcast
        val dbSong = database.getSongByIdBlocking(mediaId)?.song
        return dbSong?.isMusicVideo == true || dbSong?.isPodcast == true
    }

    private fun syncTrackedPodcastSnapshot() {
        val meta = currentMediaMetadata.value
        if (meta?.isPodcast != true) {
            lastTrackedPodcastId = null
            lastTrackedPodcastPositionMs = 0L
            lastTrackedPodcastDurationMs = 0L
            return
        }
        lastTrackedPodcastId = meta.id
        lastTrackedPodcastPositionMs = player.currentPosition.coerceAtLeast(0L)
        val playerDuration = player.duration.takeIf { it != C.TIME_UNSET && it > 0L }
        lastTrackedPodcastDurationMs =
            playerDuration ?: meta.duration.takeIf { it > 0 }?.times(1_000L) ?: lastTrackedPodcastDurationMs
    }

    private fun persistCurrentPodcastProgress(forceCompleted: Boolean) {
        val meta = currentMediaMetadata.value?.takeIf { it.isPodcast } ?: return
        syncTrackedPodcastSnapshot()
        if (forceCompleted) {
            podcastProgressStore.get().markCompleted(meta.id, lastTrackedPodcastDurationMs)
        } else {
            podcastProgressStore.get().recordProgress(meta.id, lastTrackedPodcastPositionMs, lastTrackedPodcastDurationMs)
        }
    }

    private fun updatePodcastProgressTicker(playing: Boolean) {
        podcastProgressTickerJob?.cancel()
        podcastProgressTickerJob = null
        if (!playing || currentMediaMetadata.value?.isPodcast != true) return
        podcastProgressTickerJob =
            scope.launch {
                while (true) {
                    delay(moe.rukamori.archivetune.podcast.PodcastProgressPolicy.SAVE_INTERVAL_MS)
                    if (!player.isPlaying || currentMediaMetadata.value?.isPodcast != true) break
                    persistCurrentPodcastProgress(forceCompleted = false)
                }
            }
    }

    private fun resolvePlaybackDataSpec(dataSpec: DataSpec): DataSpec {
        if (dataSpec.uri.shouldBypassYouTubeResolver()) {
            return dataSpec
        }
        val mediaId = dataSpec.key ?: return dataSpec
        if (playbackAttempts.current(mediaId)?.stage?.let { it != PlaybackStage.DIRECT } == true) {
            cacheBypassMediaIds.add(mediaId)
        }
        val storedFormat = database.getFormatByIdBlocking(mediaId)
        storedFormat?.let { format ->
            format.toCastMimeType()?.let { castMimeTypeCache.put(mediaId, it) }
            audioNormalizationFactorCache[mediaId] = calculateAudioNormalizationFactor(format, normalizeAudio = true)
        }
        val cachedMetadata =
            if (mediaId !in cacheBypassMediaIds && playerCache.getCachedSpans(mediaId).isNotEmpty()) {
                playerCache.getContentMetadata(mediaId)
            } else {
                null
            }
        val pinnedFormatId = cachedMetadata?.let { metadata ->
            metadata.get(PLAYBACK_FORMAT_ID_METADATA_KEY, -1L).toInt().takeIf { it > 0 }
                ?: storedFormat?.itag?.takeIf { it > 0 }
        }

        val lowDataModeActive = isLowDataModeActive()
        var resolvedRequestHeaders: Map<String, String> = emptyMap()
        val playbackData =
            runCatching {
                resolveAudioStream
                    .resolveBlocking(
                        AudioStreamRequest(
                            mediaId = mediaId,
                            quality = if (lowDataModeActive) AudioQuality.LOW else audioQuality,
                            networkMetered = lowDataModeActive,
                            purpose = StreamPurpose.PLAYBACK,
                            authState = YouTube.currentPlaybackAuthState(),
                            pinnedFormatId = pinnedFormatId,
                            allowCatalogReplacement = false,
                            // Vibra: also skips the video resolution when player artwork video is disabled.
                            artworkVideo =
                                playerArtworkVideoEnabledCached &&
                                    !hideVideoCached &&
                                    PowerSave.level.value == PowerSaveLevel.OFF &&
                                    !lowDataModeActive &&
                                    supportsArtworkVideo(mediaId),
                        ),
                    ).also { resolved ->
                        resolvedRequestHeaders = resolved.requestHeaders
                    }.toPlaybackData(mediaId)
            }.getOrElse { throwable ->
                if (throwable is CancellationException) throw throwable
                when {
                    throwable is YTPlayerUtils.InvalidPlaybackLoginContextException -> {
                        throw IOException(
                            getString(R.string.playback_requires_youtube_music_login_refresh),
                            throwable,
                        )
                    }

                    throwable is YTPlayerUtils.LoginRequiredForPlaybackException -> {
                        throw IOException(
                            getString(R.string.playback_requires_youtube_music_confirmation),
                            throwable,
                        )
                    }

                    throwable is YTPlayerUtils.BotDetectionPlaybackException -> {
                        throw IOException(
                            getString(R.string.error_no_stream),
                            throwable,
                        )
                    }

                    throwable is YTPlayerUtils.BadStreamPlayerResponseException -> {
                        throw DataSourceException(
                            getString(R.string.error_no_stream),
                            throwable,
                            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                        )
                    }

                    throwable is PlaybackException -> {
                        throw DataSourceException(
                            throwable.message,
                            throwable,
                            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                        )
                    }

                    throwable.isNetworkConnectionFailure() -> {
                        throw DataSourceException(
                            getString(R.string.playback_error_no_internet),
                            throwable,
                            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                        )
                    }

                    throwable.isRequestTimeout() -> {
                        throw DataSourceException(
                            getString(R.string.error_timeout),
                            throwable,
                            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
                        )
                    }

                    throwable is IOException -> throw throwable

                    else -> {
                        throw DataSourceException(
                            getString(R.string.playback_error_unknown),
                            throwable,
                            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                        )
                    }
                }
            }

        val nonNullPlayback =
            requireNotNull(playbackData) {
                getString(R.string.playback_error_unknown)
            }
        nonNullPlayback.playbackTracking
            ?.remotePlaybackTrackingUrl()
            ?.let { remotePlaybackTrackingUrlCache[mediaId] = it }
        val format = nonNullPlayback.format
        format.mimeType.toCastMimeType()?.let { castMimeTypeCache.put(mediaId, it) }
        val loudnessDb = nonNullPlayback.audioConfig?.loudnessDb ?: storedFormat?.loudnessDb
        val perceptualLoudnessDb =
            nonNullPlayback.audioConfig?.perceptualLoudnessDb ?: storedFormat?.perceptualLoudnessDb
        val resolvedContentLength =
            format.contentLength?.takeIf { it > 0L } ?: 0L
        val resolvedCodecs =
            format.mimeType
                .substringAfter("codecs=", "")
                .removeSurrounding("\"")
                .substringBefore("\"")
                .ifBlank { storedFormat?.codecs.orEmpty() }
        val cachedContentLength = cachedMetadata?.let(ContentMetadata::getContentLength)
        if (cachedMetadata != null &&
            ((pinnedFormatId != null && format.itag != pinnedFormatId) ||
                (cachedContentLength != null && cachedContentLength > 0L &&
                    resolvedContentLength > 0L && cachedContentLength != resolvedContentLength))
        ) {
            throw Cache.CacheException("Cached audio does not match the resolved stream")
        }
        if (mediaId !in cacheBypassMediaIds) {
            val mutations = ContentMetadataMutations()
                .set(PLAYBACK_FORMAT_ID_METADATA_KEY, format.itag.toLong())
            if (resolvedContentLength > 0L) {
                ContentMetadataMutations.setContentLength(mutations, resolvedContentLength)
            }
            playerCache.applyContentMetadataMutations(mediaId, mutations)
        }

        Timber
            .tag(
                "AudioNormalization",
            ).d("Storing format for $mediaId with loudnessDb: $loudnessDb, perceptualLoudnessDb: $perceptualLoudnessDb")
        if (loudnessDb == null && perceptualLoudnessDb == null) {
            Timber.tag("AudioNormalization").w("No loudness data available from YouTube for video: $mediaId")
        }

        val formatEntity =
            FormatEntity(
                id = mediaId,
                itag = format.itag.takeIf { it > 0 } ?: storedFormat?.itag ?: -1,
                mimeType = format.mimeType.split(";")[0],
                codecs = resolvedCodecs,
                bitrate = format.bitrate.takeIf { it > 0 } ?: storedFormat?.bitrate ?: 0,
                sampleRate = format.audioSampleRate ?: storedFormat?.sampleRate,
                contentLength = resolvedContentLength,
                loudnessDb = loudnessDb,
                perceptualLoudnessDb = perceptualLoudnessDb,
                playbackUrl =
                    nonNullPlayback.playbackTracking?.videostatsPlaybackUrl?.baseUrl
                        ?: storedFormat?.playbackUrl,
            )
        val resolvedNormalizationFactor = calculateAudioNormalizationFactor(formatEntity, normalizeAudio = true)
        audioNormalizationFactorCache[mediaId] = resolvedNormalizationFactor
        scope.launch {
            if (currentMediaMetadata.value?.id == mediaId &&
                dataStore.get(AudioNormalizationKey, true)
            ) {
                normalizeFactor.value = resolvedNormalizationFactor
            }
        }

        database.query {
            upsert(
                formatEntity,
            )
        }
        scope.launch(Dispatchers.IO) { recoverSong(mediaId, nonNullPlayback) }

        val streamUrl = nonNullPlayback.streamUrl

        val resolvedDataSpec =
            dataSpec
                .buildUpon()
                .setUri(streamUrl.toUri())
                .setHttpRequestHeaders(dataSpec.httpRequestHeaders + resolvedRequestHeaders)
                .build()
        if (resolvedContentLength > 0L && dataSpec.position == resolvedContentLength) {
            return resolvedDataSpec.buildUpon().setLength(C.LENGTH_UNSET.toLong()).build()
        }
        val remainingLength = (resolvedContentLength - dataSpec.position).takeIf { it > 0L }
        val length = remainingLength?.let { remaining ->
            if (dataSpec.length == C.LENGTH_UNSET.toLong()) remaining else minOf(dataSpec.length, remaining)
        }
        return length?.let { resolvedDataSpec.subrange(0L, it) } ?: resolvedDataSpec
    }

    private fun Uri.shouldBypassYouTubeResolver(): Boolean {
        val normalizedScheme = scheme?.lowercase(Locale.US)
        return normalizedScheme == "content" ||
            normalizedScheme == "file" ||
            normalizedScheme == "android.resource" ||
            normalizedScheme == "http" ||
            normalizedScheme == "https"
    }

    private fun Uri.shouldBypassPlayerCache(): Boolean {
        val normalizedScheme = scheme?.lowercase(Locale.US)
        return normalizedScheme == "content" ||
            normalizedScheme == "file" ||
            normalizedScheme == "android.resource"
    }

    private fun deviceSupportsMimeType(mimeType: String): Boolean =
        runCatching {
            val codecList = MediaCodecList(MediaCodecList.ALL_CODECS)
            codecList.codecInfos.any { info ->
                !info.isEncoder && info.supportedTypes.any { it.equals(mimeType, ignoreCase = true) }
            }
        }.getOrDefault(false)

    private fun createMediaSourceFactory(): androidx.media3.exoplayer.source.MediaSource.Factory {
        val baseFactory = DefaultMediaSourceFactory(
            createDataSourceFactory(),
            DefaultExtractorsFactory(),
        ).setLoadErrorHandlingPolicy(PlaybackLoadErrorPolicy())
        // Vibra: route eligible items through enabled external audio modules before YouTube.
        return app.vibra.playback.ExternalAwareMediaSourceFactory(
            context = applicationContext,
            baseFactory = baseFactory,
            router = externalSourceRouter,
            database = database,
            baseOkHttpClient = mediaOkHttpClient,
            isMetered = ::isLowDataModeActive,
            isLocallyAvailable = { mediaId ->
                downloadCache.isFullyCached(mediaId) ||
                    (mediaId !in cacheBypassMediaIds &&
                        (!isNetworkCurrentlyConnected() || !externalSourceRouter.hasActiveAudioSources()) &&
                        playerCache.isFullyCached(mediaId))
            },
            backgroundUpgradeScope = { mediaId -> externalUpgradeScopes.scopeFor(mediaId) },
            onLateExternalStreamReady = ::onLateExternalStreamReady,
            hybridTrackResolver = hybridTrackPlaybackResolver.get(),
            onHybridTrackResolved = { hybridTrackId, resolvedVideoId ->
                scope.launch(Dispatchers.Main) {
                    if (currentMediaMetadata.value?.id == hybridTrackId && currentHistoryMediaId == null) {
                        beginHistorySession(resolvedVideoId, forceNew = false)
                    }
                }
            },
            localPlaybackOverrideStore = localPlaybackOverrideStore,
            localPlaybackMatchTracker = localPlaybackMatchTracker,
            isPreferLocalFilesEnabled = { preferLocalFilesCached },
            onLocalFileMatched = { matchedMediaId ->
                scope.launch(Dispatchers.Main) {
                    if (player.currentMediaItem?.mediaId == matchedMediaId) {
                        refreshActivePlaybackQualityAsync(matchedMediaId)
                    }
                }
            },
        )
    }

    private class SchemeRoutingDataSource(
        private val selectFactory: (DataSpec) -> DataSource.Factory,
    ) : DataSource {
        private val transferListeners = mutableListOf<TransferListener>()
        private var delegate: DataSource? = null

        override fun addTransferListener(transferListener: TransferListener) {
            transferListeners += transferListener
            delegate?.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val selectedFactory = selectFactory(dataSpec)
            val selectedDataSource = selectedFactory.createDataSource()
            transferListeners.forEach(selectedDataSource::addTransferListener)
            delegate = selectedDataSource
            return selectedDataSource.open(dataSpec)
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
    }

    // Vibra: preload incoming track FormatEntity into audioNormalizationFactorCache before transitions.
    private fun preloadAudioNormalizationFactor(mediaId: String) {
        if (!audioNormalizationEnabled || mediaId.isBlank()) return
        if (audioNormalizationFactorCache.containsKey(mediaId)) return
        ioScope.launch {
            val format = runCatching { database.format(mediaId).first() }.getOrNull() ?: return@launch
            resolveAudioNormalizationFactor(mediaId, format, normalizeAudio = true)
        }
    }

    // Vibra: delegate skip-silence preference to DualDeckPlayer (automatically bypassed during transitions).
    private fun applyEffectiveSkipSilence() {
        if (::dualDeckPlayer.isInitialized) {
            dualDeckPlayer.setSkipSilenceEnabled(userSkipSilenceEnabled)
        }
    }

    private fun updateAudioOffload(
        @Suppress("UNUSED_PARAMETER") enabled: Boolean,
    ) {
        // Keep hardware audio offload disabled while DjDeckDspProcessor sits in DefaultAudioSink
        // to avoid OEM offload-sleep glitches, HAL underruns, and normalization bypasses.
        if (::dualDeckPlayer.isInitialized) {
            dualDeckPlayer.setAudioOffloadEnabled(false)
        }
    }

    private fun createPrimaryLoadControl(): DefaultLoadControl = buildPrimaryLoadControl()

    private fun createRenderersFactory(
        deckIndex: Int = 0,
    ) =
        object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ) = DefaultAudioSink
                .Builder(context)
                .setEnableFloatOutput(false)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .setAudioProcessorChain(
                    DefaultAudioSink.DefaultAudioProcessorChain(
                        SilenceSkippingAudioProcessor(
                            1_500_000L,
                            0.35f,
                            500_000L,
                            10,
                            150.toShort(),
                        ),
                        SonicAudioProcessor(),
                        deckDspProcessors[deckIndex],
                        deckEqProcessors[deckIndex], // Vibra: in-process 10-band EQ DSP
                    ),
                ).build()
        }

    override fun onPlaybackStatsReady(
        eventTime: AnalyticsListener.EventTime,
        playbackStats: PlaybackStats,
    ) {
        val mediaItem = eventTime.timeline.getWindow(eventTime.windowIndex, Timeline.Window()).mediaItem
        val mediaId = mediaItem.mediaId
        val thresholdMs = historyThresholdMs()
        val pendingSession = popPendingHistoryFinalization(mediaId)
        val alreadyPersistedForSession = pendingSession?.eventId != null || pendingSession?.remoteRegistered == true
        val reachedHistoryThreshold =
            playbackStats.totalPlayTimeMs >= thresholdMs &&
                !dataStore.get(PauseListenHistoryKey, false)
        val shouldPersistHistory = alreadyPersistedForSession || reachedHistoryThreshold
        val fallbackMetadata = mediaItem.metadata

        if (shouldPersistHistory) {
            ioScope.launch {
                val pendingResult =
                    pendingSession?.let { session ->
                        historyRecordingJobs[session.sessionToken]
                            ?.let { deferred ->
                                awaitHistoryWorkOrNull({ deferred.await() }, ::reportException)
                            }?.let { result ->
                                session.copy(
                                    eventId = result.eventId ?: session.eventId,
                                    remoteRegistered = session.remoteRegistered || result.remoteRegistered,
                                )
                            }
                            ?: session
                    }

                val eventId =
                    pendingResult?.eventId ?: insertPlaybackHistoryEvent(
                        mediaId = mediaId,
                        playTimeMs = playbackStats.totalPlayTimeMs,
                        mediaMetadata = fallbackMetadata,
                    )

                if (eventId != null) {
                    runCatching {
                        database.updateEventPlayTime(eventId, playbackStats.totalPlayTimeMs)
                    }.onFailure(::reportException)
                }

                runHistoryTransactionOrReport(
                    block = {
                    database.withTransaction {
                        incrementTotalPlayTime(mediaId, playbackStats.totalPlayTimeMs)
                    }
                    },
                    reportException = ::reportException,
                )

                if (pendingResult?.remoteRegistered != true) {
                    registerRemotePlaybackHistory(mediaId)
                }
            }

            if (fallbackMetadata?.isPodcast != true) {
                ioScope.launch {
                    try {
                        val song =
                            database.song(mediaId).first()
                                ?: return@launch
                        if (song.song.isPodcast) return@launch

                        val lbEnabled = dataStore.get(ListenBrainzEnabledKey, false)
                        val lbToken = dataStore.get(ListenBrainzTokenKey, "")
                        val historyPaused = dataStore.get(PauseListenHistoryKey, false)
                        if (lbEnabled && !lbToken.isNullOrBlank() && !historyPaused) {
                            val endMs = System.currentTimeMillis()
                            val startMs = endMs - playbackStats.totalPlayTimeMs
                            try {
                                ListenBrainzManager.submitFinished(this@MusicService, lbToken, song, startMs, endMs)
                            } catch (ie: Exception) {
                                Timber.tag("MusicService").v(ie, "ListenBrainz finished submit failed")
                            }
                        }
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    private fun resolveScrobbleSong(
        dbSong: Song?,
        mediaMetadata: MediaMetadata?,
        durationMs: Long,
    ): Song? {
        if (mediaMetadata?.isPodcast == true || dbSong?.song?.isPodcast == true) return null
        val metadataSong = mediaMetadata?.let { createTransientSongFromMedia(it) }
        val song =
            when {
                dbSong == null -> metadataSong
                metadataSong == null -> dbSong
                else -> dbSong.withScrobbleMetadata(metadataSong)
            }

        return song.withResolvedScrobbleDuration(durationMs)
    }

    private fun Song.withScrobbleMetadata(metadataSong: Song): Song {
        val resolvedArtists =
            metadataSong.artists
                .takeIf { metadataArtists ->
                    metadataArtists.any { it.hasRemoteScrobbleId() }
                }?.map { metadataArtist ->
                    val persistedArtist =
                        artists.firstOrNull { artist ->
                            artist.id == metadataArtist.id || artist.channelId == metadataArtist.id
                        }
                    metadataArtist.copy(
                        thumbnailUrl = metadataArtist.thumbnailUrl ?: persistedArtist?.thumbnailUrl,
                        channelId = metadataArtist.channelId ?: persistedArtist?.channelId,
                    )
                } ?: artists

        return copy(
            song =
                song.copy(
                    thumbnailUrl = song.thumbnailUrl ?: metadataSong.song.thumbnailUrl,
                    albumId = song.albumId ?: metadataSong.song.albumId,
                    albumName = song.albumName ?: metadataSong.song.albumName,
                ),
            artists = resolvedArtists,
            album = album ?: metadataSong.album,
        )
    }

    private fun Song?.withResolvedScrobbleDuration(durationMs: Long): Song? {
        val song = this ?: return null
        if (song.song.duration > 0 || durationMs <= 0) return song
        val durationSeconds =
            (durationMs / 1000L)
                .coerceAtLeast(1L)
                .coerceAtMost(Int.MAX_VALUE.toLong())
                .toInt()
        return song.copy(song = song.song.copy(duration = durationSeconds))
    }

    private fun ArtistEntity.hasRemoteScrobbleId(): Boolean = channelId.isRemoteScrobbleId() || id.isRemoteScrobbleId()

    private fun String?.isRemoteScrobbleId(): Boolean {
        val id = this?.trim()?.takeIf { it.isNotBlank() } ?: return false
        return !id.isLocalMediaId() &&
            !id.startsWith("LOCAL_ARTIST_") &&
            !id.startsWith("LA") &&
            !id.contains("privately_owned_artist", ignoreCase = true)
    }

    // Create a transient Song object from current Player MediaMetadata when the DB doesn't have it.
    private fun createTransientSongFromMedia(media: MediaMetadata): Song {
        val songEntity =
            SongEntity(
                id = media.id,
                title = media.title,
                duration = media.duration,
                thumbnailUrl = media.thumbnailUrl,
                albumId = media.album?.id,
                albumName = media.album?.title,
                explicit = media.explicit,
                isMusicVideo = media.isMusicVideo,
                isPodcast = media.isPodcast,
                isLocal = media.id.isLocalMediaId(),
            )

        val artists =
            media.artists.map { artist ->
                ArtistEntity(
                    id = artist.id ?: "LA_unknown_${artist.name}",
                    name = artist.name,
                    thumbnailUrl = artist.thumbnailUrl,
                    isLocal = artist.id == null || artist.id.isLocalMediaId(),
                )
            }

        val album =
            media.album?.let { alb ->
                AlbumEntity(
                    id = alb.id,
                    playlistId = null,
                    title = alb.title,
                    year = null,
                    thumbnailUrl = media.thumbnailUrl,
                    themeColor = null,
                    songCount = 1,
                    duration = media.duration,
                    isLocal = media.id.isLocalMediaId(),
                )
            }

        return Song(
            song = songEntity,
            artists = artists,
            album = album,
            format = null,
        )
    }

    private inline fun <reified T> readPersistentObject(fileName: String): T? {
        val persistentFile = filesDir.resolve(fileName)
        if (!persistentFile.exists() || !persistentFile.isFile) return null

        return synchronized(persistentStateLock) {
            runCatching {
                persistentFile.inputStream().use { fis ->
                    ObjectInputStream(fis).use { input ->
                        val payload = input.readObject()
                        check(payload is T) { "Unexpected persistent payload type for $fileName" }
                        payload
                    }
                }
            }.onFailure {
                Timber.tag(TAG).w(it, "Failed to read persistent file: $fileName")
            }.getOrNull()
        }
    }

    private fun clearPersistedQueueFiles() {
        persistentSaveGeneration.incrementAndGet()
        QueuePersistenceWriter.get(filesDir).clear()
        app.vibra.widget.VibraWidgetUpdater.clearPersistedPlayback(applicationContext)
    }

    private fun MediaItem.toPersistableMetadata(): moe.rukamori.archivetune.models.MediaMetadata? {
        val tagged = metadata
        if (tagged != null) return tagged.copy(userQueued = isUserQueued())

        val id =
            mediaId
                .trim()
                .ifBlank {
                    localConfiguration
                        ?.uri
                        ?.toString()
                        ?.trim()
                        .orEmpty()
                }.takeIf { it.isNotBlank() } ?: return null

        val title =
            mediaMetadata.title
                ?.toString()
                ?.trim()
                .takeIf { !it.isNullOrBlank() }
                ?: id

        val artistText =
            mediaMetadata.artist
                ?.toString()
                ?.trim()
                .takeIf { !it.isNullOrBlank() }
                ?: mediaMetadata.subtitle
                    ?.toString()
                    ?.trim()
                    .takeIf { !it.isNullOrBlank() }

        val artists =
            artistText
                ?.split(",")
                ?.mapNotNull { it.trim().takeIf(String::isNotBlank) }
                ?.map { name ->
                    moe.rukamori.archivetune.models.MediaMetadata
                        .Artist(id = null, name = name)
                }.orEmpty()

        val thumbnailUrl = mediaMetadata.artworkUri?.toString()
        val albumTitle =
            mediaMetadata.albumTitle
                ?.toString()
                ?.trim()
                .takeIf { !it.isNullOrBlank() }
        val album =
            albumTitle?.let { titleValue ->
                moe.rukamori.archivetune.models.MediaMetadata
                    .Album(id = titleValue, title = titleValue)
            }

        return moe.rukamori.archivetune.models.MediaMetadata(
            id = id,
            title = title,
            artists = artists,
            duration = -1,
            userQueued = isUserQueued(),
            thumbnailUrl = thumbnailUrl,
            album = album,
            explicit = false,
            liked = false,
            likedDate = null,
            inLibrary = null,
        )
    }

    private fun checkpointPlayback() {
        if (app.vibra.playback.TaskClearQueueRestorePolicy.shouldSkipCheckpoint(shouldRestorePersistedQueueOnBind)) return
        if (!::player.isInitialized || !queueRestoreCompleted.value || isRestoringPersistentState || isHydratingRestoredQueue) return
        val logical = player as? ProgressivePlayer ?: return
        if (logical.isPreparingSource) return
        if (logical.mediaItemCount == 0) {
            QueuePersistenceWriter.get(filesDir).clear()
            return
        }
        val state = PersistPlayerState(player.playWhenReady, player.repeatMode, player.shuffleModeEnabled,
            playerVolume.value, player.currentPosition, player.currentMediaItemIndex, player.playbackState)
        val continuation = currentQueue.toPersistQueue(queueTitle, emptyList(), 0, 0L)
        QueuePersistenceWriter.get(filesDir).submit(QueueContentV2(content = logical.queue.content, continuation = continuation),
            logical.queue.currentUid, state)
    }

    private suspend fun saveQueueToDisk() = withContext(Dispatchers.Main.immediate) { checkpointPlayback() }

    // Vibra: preserve QueueContentV2 across stop-on-task-clear and restore on rebind.
    fun stopForTaskClear() {
        if (isServiceDestroyed) return
        val hadQueueOrRestore =
            app.vibra.playback.TaskClearQueueRestorePolicy.shouldPreserveOnTaskClear(
                alreadyPendingRestore = shouldRestorePersistedQueueOnBind,
                mediaItemCount = if (::player.isInitialized) player.mediaItemCount else 0,
                isRestoreJobActive = persistentQueueRestoreJob?.isActive == true,
                isRestoringPersistentState = isRestoringPersistentState,
                isHydratingRestoredQueue = isHydratingRestoredQueue,
                hasPersistedQueueOnDisk = hasPersistedQueueOnDisk(),
            )
        if (::player.isInitialized && player.mediaItemCount > 0) {
            transitionSaveQueueJob?.cancel()
            transitionSaveQueueJob = null
            checkpointPlayback()
        }
        if (::sleepTimer.isInitialized) {
            sleepTimer.clear()
        }
        shouldRestorePersistedQueueOnBind = hadQueueOrRestore
        runCatching { stopAndClearPlayback(clearPersistentState = false) }
        stopAfterSaveJob?.cancel()
        stopAfterSaveJob =
            scope.launch {
                runCatching { QueuePersistenceWriter.get(filesDir).flush() }
                stopForegroundAndSelfImmediately()
            }
    }

    override fun onDestroy() {
        val preserveWidgetTrack =
            shouldRestorePersistedQueueOnBind ||
                (::player.isInitialized && player.mediaItemCount > 0) ||
                persistentQueueRestoreJob?.isActive == true ||
                isRestoringPersistentState ||
                isHydratingRestoredQueue ||
                !queueRestoreCompleted.value
        if (!shouldRestorePersistedQueueOnBind && ::player.isInitialized && player.mediaItemCount > 0) {
            runCatching { checkpointPlayback() }
        }
        isServiceDestroyed = true
        persistentQueueRestoreJob?.cancel()
        persistentQueueRestoreJob = null
        pendingWidgetCommandJob?.cancel()
        pendingWidgetCommandJob = null
        stopAfterSaveJob?.cancel()
        stopAfterSaveJob = null
        officialAudioSubstitutionJob?.cancel()
        officialAudioSubstitutionJob = null
        officialAudioSubstitutionPending = false
        runCatching { persistCurrentPodcastProgress(forceCompleted = false) }
        podcastProgressTickerJob?.cancel()
        podcastProgressTickerJob = null
        app.vibra.update.VibraUpdates.onPlaybackChanged(false) // Vibra
        widgetBestCoverJob?.cancel() // Vibra
        widgetBestCoverJob = null // Vibra
        widgetObservedKey = null // Vibra
        app.vibra.widget.VibraWidgetUpdater.onServiceDestroyed(
            context = applicationContext,
            preserveLastTrack = preserveWidgetTrack,
        ) // Vibra
        binder.release()
        vibraEqualizerEngine.setCastActive(false) // Vibra
        sponsorBlockPlaybackController.detach()

        super.onDestroy()
        playbackAttempts.state.value.mediaId?.let { resolveAudioStream.invalidate(it, StreamPurpose.PLAYBACK) }
        playbackAttempts.cancel()
        playbackErrorRecoveryJob?.cancel()
        nextStreamPreloadScheduleJob?.cancel()
        nextStreamPreloadScheduleJob = null
        cancelQualityHotSwap()
        downloadedUpgradeCheckJob?.cancel()
        downloadedUpgradeCheckJob = null
        activePlaybackQualityRefreshJob?.cancel()
        activePlaybackQualityRefreshJob = null
        if (::mediaNotificationProvider.isInitialized) {
            mediaNotificationProvider.clearLatestNotification()
        }
        externalUpgradeScopes.cancelAll()
        externalUpgradeSession.reset()
        playbackRecoveryBackoff.reset()
        microFadeController.cancel()
        effectiveVolumeRampJob?.cancel()
        effectiveVolumeRampJob = null
        cancelCrossfade(resetVolume = false, resetPauseAtEnd = true)
        djCachePreWarmer?.cancelActiveAsync()
        djCachePreWarmer = null
        djWindowDecoder?.clear()
        djWindowDecoder = null
        algoAudioAnalysisJob?.cancel()
        algoAudioAnalysisJob = null
        algo.steering.djCompatibilityLookup = null
        algo.steering.djPlaylistLookahead = null
        // Vibra: settle and flush any pending P3 preference state off the Main Thread.
        settlePendingDjOutcomeIfPlayed()
        djPreferenceStore.flushOnShutdown()
        audioRouteRecoveryJob?.cancel()
        if (audioDeviceCallbackRegistered) {
            audioManager.unregisterAudioDeviceCallback(audioDeviceCallback)
            audioDeviceCallbackRegistered = false
        }
        unregisterBluetoothReceiver()
        unregisterMuteRecoveryObserver()
        try {
            connectivityObserver.unregister()
        } catch (_: Exception) {
        }
        abandonAudioFocus()
        try {
            closeAudioEffectSession()
        } catch (_: Exception) {
        }
        try {
            transitionSaveQueueJob?.cancel()
            transitionSaveQueueJob = null
            if (player.mediaItemCount > 0) {
                checkpointPlayback()
            }
        } catch (_: Exception) {
        }
        mediaLibrarySessionCallback.release()
        try {
            mediaSession.release()
        } catch (_: Exception) {
        }
        try {
            if (::dualDeckPlayer.isInitialized) {
                dualDeckPlayer.removeListener(audioEffectPlayerListener)
            }
            (player as? app.vibra.playback.ProgressivePlayer)?.onTransport = null // Vibra: drop service capture.
            player.removeListener(this)
            player.removeListener(sleepTimer)
            player.release()
        } catch (_: Exception) {
        }
        if (::castPlaybackRepository.isInitialized) {
            castPlaybackRepository.releasePlayer()
        }
        cancelNextStreamPreloadIfCreated()
        scopeJob.cancel()
    }

    override fun onBind(intent: Intent?): android.os.IBinder? {
        boundClientCount++
        cancelIdleStop()
        val result = super.onBind(intent) ?: binder
        if (player.mediaItemCount > 0 && player.currentMediaItem != null) {
            shouldRestorePersistedQueueOnBind = false
            currentMediaMetadata.value = player.currentMetadata
            scope.launch {
                delay(50)
                updateNotification()
            }
        } else if (
            app.vibra.playback.TaskClearQueueRestorePolicy.shouldRestoreOnClientBind(
                shouldRestorePersistedQueueOnBind = shouldRestorePersistedQueueOnBind,
                mediaItemCount = player.mediaItemCount,
                hasCurrentMediaItem = player.currentMediaItem != null,
                isAppClientBind = result === binder,
            )
        ) {
            shouldRestorePersistedQueueOnBind = false
            restorePersistedStateFromDisk()
        }
        return result
    }

    override fun onUnbind(intent: Intent?): Boolean {
        boundClientCount = (boundClientCount - 1).coerceAtLeast(0)
        scheduleStopIfIdle()
        return super.onUnbind(intent)
    }

    override fun onRebind(intent: Intent?) {
        boundClientCount++
        cancelIdleStop()
        if (player.mediaItemCount > 0 && player.currentMediaItem != null) {
            shouldRestorePersistedQueueOnBind = false
        } else if (
            app.vibra.playback.TaskClearQueueRestorePolicy.shouldRestoreOnClientBind(
                shouldRestorePersistedQueueOnBind = shouldRestorePersistedQueueOnBind,
                mediaItemCount = player.mediaItemCount,
                hasCurrentMediaItem = player.currentMediaItem != null,
                isAppClientBind = intent?.action == null,
            )
        ) {
            shouldRestorePersistedQueueOnBind = false
            restorePersistedStateFromDisk()
        }
        super.onRebind(intent)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        runCatching { persistCurrentPodcastProgress(forceCompleted = false) }
        super.onTaskRemoved(rootIntent)

        val stopMusicOnTaskClearEnabled = dataStore.get(StopMusicOnTaskClearKey, false)

        try {
            if (stopMusicOnTaskClearEnabled) {
                stopForTaskClear()
                return
            }

            transitionSaveQueueJob?.cancel()
            transitionSaveQueueJob = null
            if (player.mediaItemCount > 0) {
                checkpointPlayback()
            }
        } catch (_: Exception) {
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = mediaSession

    private fun handleMediaNotificationDismissed(intent: Intent) {
        // Vibra: never execute caller-supplied PendingIntents from exported Intent extras;
        // validate the per-session token and consume only the in-memory Media3 delete PendingIntent.
        if (!::mediaNotificationProvider.isInitialized) return
        val token = intent.getStringExtra(EXTRA_MEDIA_NOTIFICATION_DISMISS_TOKEN)
        val notificationId = intent.getIntExtra(EXTRA_MEDIA_NOTIFICATION_ID, NOTIFICATION_ID)
        val originalDeleteIntent = mediaNotificationProvider.consumeDeleteIntent(notificationId, token) ?: return

        runCatching {
            originalDeleteIntent.send()
        }.onFailure {
        }
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        // Vibra: handle notification dismiss before mutating service start state or entering foreground.
        if (intent?.action == ACTION_MEDIA_NOTIFICATION_DISMISSED) {
            handleMediaNotificationDismissed(intent)
            return START_NOT_STICKY
        }

        isPlaybackServiceStarted = true
        enterForegroundForStartCommand()
        if (!hasResumablePlaybackNotification()) {
            scheduleStopIfIdle()
        }
        when (intent?.action) {
            "moe.rukamori.archivetune.WIDGET_PLAY_PAUSE" -> {
                // Vibra: harden background toggle from official widgets (await cold-start restore if needed).
                runAfterQueueReadyForWidgetCommand {
                    if (player.mediaItemCount > 0) {
                        togglePlayPauseWithMicroFade()
                        true
                    } else {
                        false
                    }
                }
            }

            "moe.rukamori.archivetune.WIDGET_SKIP_NEXT" -> {
                runAfterQueueReadyForWidgetCommand {
                    if (player.hasNextMediaItem()) {
                        player.seekToNext()
                        player.prepare()
                        player.play()
                        true
                    } else {
                        false
                    }
                }
            }

            "moe.rukamori.archivetune.WIDGET_SKIP_PREV" -> {
                runAfterQueueReadyForWidgetCommand {
                    if (player.hasPreviousMediaItem()) {
                        player.seekToPrevious()
                        player.prepare()
                        player.play()
                        true
                    } else {
                        false
                    }
                }
            }

            app.vibra.widget.VibraWidgetActionReceiver.SERVICE_ACTION_SELECT_QUEUE_ITEM -> {
                val targetIndex = intent.getIntExtra(app.vibra.widget.QueueWidget.INDEX, -1)
                val targetId = intent.getStringExtra(app.vibra.widget.QueueWidget.ID)
                runAfterQueueReadyForWidgetCommand {
                    val selected = app.vibra.widget.QueueWidget.select(player, targetIndex, targetId)
                    if (selected) updateWidget()
                    selected
                }
            }

            // Vibra: instant Quick Picks speed-dial widget playback (single track radio or shuffled mix).
            // Defer cancelIdleStop() until a non-empty queue is confirmed so invalid/empty taps never strand FGS.
            app.vibra.widget.VibraWidgetActionReceiver.SERVICE_ACTION_PLAY_QUICK_PICK -> {
                handleWidgetPlayQuickPick(intent)
            }

            app.vibra.widget.VibraWidgetActionReceiver.SERVICE_ACTION_PLAY_QUICK_PICKS_SHUFFLE -> {
                handleWidgetPlayQuickPicksShuffle()
            }
        }
        super.onStartCommand(intent, flags, startId)
        return START_NOT_STICKY
    }

    // Vibra: execute widget transport/queue taps immediately when live, or after cold-start/task-clear restore.
    private fun runAfterQueueReadyForWidgetCommand(action: () -> Boolean) {
        if (::player.isInitialized && player.mediaItemCount > 0) {
            if (action()) cancelIdleStop() else scheduleStopIfIdle()
            return
        }
        if (shouldRestorePersistedQueueOnBind) {
            shouldRestorePersistedQueueOnBind = false
            restorePersistedStateFromDisk()
        }
        pendingWidgetCommandJob?.cancel()
        pendingWidgetCommandJob =
            scope.launch {
                val restored =
                    kotlinx.coroutines.withTimeoutOrNull(4_000L) {
                        queueRestoreCompleted.first { it }
                    } != null
                val handled =
                    restored &&
                        ::player.isInitialized &&
                        player.mediaItemCount > 0 &&
                        action()
                if (handled) {
                    cancelIdleStop()
                } else {
                    scheduleStopIfIdle()
                }
            }
    }

    // Vibra: resolves a tapped Quick Picks widget track from Room (or Intent metadata fallback) and starts playback.
    private fun handleWidgetPlayQuickPick(intent: Intent) {
        val songId =
            intent.getStringExtra(app.vibra.widget.VibraWidgetActionReceiver.EXTRA_SONG_ID)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: run {
                    // Vibra: schedule idle stop when Quick Pick intent lacks a valid songId.
                    scheduleStopIfIdle()
                    return
                }
        val fallbackTitle =
            intent.getStringExtra(app.vibra.widget.VibraWidgetActionReceiver.EXTRA_SONG_TITLE).orEmpty()
        val fallbackArtist =
            intent.getStringExtra(app.vibra.widget.VibraWidgetActionReceiver.EXTRA_SONG_ARTIST).orEmpty()
        val fallbackArt =
            intent.getStringExtra(app.vibra.widget.VibraWidgetActionReceiver.EXTRA_SONG_ARTWORK_URL)
        val fallbackAlbumId =
            intent.getStringExtra(app.vibra.widget.VibraWidgetActionReceiver.EXTRA_SONG_ALBUM_ID)
        val fallbackAlbumTitle =
            intent.getStringExtra(app.vibra.widget.VibraWidgetActionReceiver.EXTRA_SONG_ALBUM_TITLE)
        val fallbackDuration =
            intent.getIntExtra(app.vibra.widget.VibraWidgetActionReceiver.EXTRA_SONG_DURATION_SEC, -1)
        val fallbackExplicit =
            intent.getBooleanExtra(app.vibra.widget.VibraWidgetActionReceiver.EXTRA_SONG_EXPLICIT, false)

        ensureScopesActive()
        scope.launch(Dispatchers.IO) {
            val blockedIds = loadBlockedArtistIds()
            val blockedNames =
                runCatching { database.algo.blockedArtistNames().mapTo(HashSet()) { it.name } }
                    .getOrDefault(emptySet())
            val dbSong = runCatching { database.song(songId).first() }.getOrNull()
            val normalizedBlockedNames =
                app.vibra.widget.VibraQuickPicksSelector.normalizeBlockedArtistNames(blockedNames)
            val isBlocked =
                if (dbSong != null && dbSong.artists.isNotEmpty()) {
                    dbSong.artists.any { it.blockedAt != null || it.id in blockedIds }
                } else {
                    app.vibra.widget.VibraQuickPicksSelector.isArtistNameBlocked(fallbackArtist, normalizedBlockedNames)
                }
            if (isBlocked) {
                app.vibra.widget.VibraQuickPicksWidgetUpdater.onBlockedArtistsChanged(applicationContext)
                withContext(Dispatchers.Main) {
                    scheduleStopIfIdle()
                }
                return@launch
            }
            val queue: Queue =
                if (dbSong != null && dbSong.song.isLocal) {
                    ListQueue(
                        title = getString(R.string.quick_picks),
                        items = listOf(dbSong.toMediaItem()),
                    )
                } else {
                    val metadata =
                        dbSong?.toMediaMetadata()
                            ?: MediaMetadata(
                                id = songId,
                                title = fallbackTitle.ifBlank { songId },
                                artists =
                                    fallbackArtist
                                        .split(",")
                                        .map(String::trim)
                                        .filter(String::isNotEmpty)
                                        .map { MediaMetadata.Artist(id = null, name = it) },
                                duration = fallbackDuration,
                                thumbnailUrl = fallbackArt,
                                album =
                                    fallbackAlbumId?.takeIf { it.isNotBlank() }?.let { albId ->
                                        MediaMetadata.Album(albId, fallbackAlbumTitle.orEmpty())
                                    },
                                explicit = fallbackExplicit,
                            )
                    YouTubeQueue.radio(metadata)
                }
            withContext(Dispatchers.Main) {
                // Vibra: cancel idle shutdown only once a valid Quick Pick queue is ready to start.
                cancelIdleStop()
                playQueue(queue, playWhenReady = true)
            }
        }
    }

    // Vibra: starts a shuffled queue from the persisted Quick Picks widget pool (works offline too).
    private fun handleWidgetPlayQuickPicksShuffle() {
        ensureScopesActive()
        scope.launch(Dispatchers.IO) {
            val blockedIds = loadBlockedArtistIds()
            val blockedNames =
                runCatching { database.algo.blockedArtistNames().mapTo(HashSet()) { it.name } }
                    .getOrDefault(emptySet())
            val snapshot = app.vibra.widget.VibraQuickPicksStore.getSnapshot(applicationContext)
            val dbSongsById =
                if (snapshot.items.isNotEmpty()) {
                    runCatching { database.getSongsByIds(snapshot.items.map { it.songId }).associateBy { it.id } }
                        .getOrDefault(emptyMap())
                } else {
                    emptyMap()
                }
            val allowedSnapshotItems =
                snapshot.items.filterNot { item ->
                    val dbSong = dbSongsById[item.songId]
                    dbSong?.artists?.any { it.blockedAt != null || it.id in blockedIds } == true ||
                        app.vibra.widget.VibraQuickPicksSelector.isWidgetItemBlocked(item, blockedIds, blockedNames)
                }
            val shuffledItems = allowedSnapshotItems.shuffled()
            if (shuffledItems.isEmpty()) {
                val fallbackSongs =
                    runCatching {
                        database
                            .quickPicks()
                            .first()
                            .filter { song ->
                                !song.song.isPodcast &&
                                    song.artists.none { it.blockedAt != null || it.id in blockedIds }
                            }.shuffled()
                            .take(12)
                    }.getOrDefault(emptyList())
                if (fallbackSongs.isEmpty()) {
                    withContext(Dispatchers.Main) {
                        // Vibra: schedule idle stop when Quick Picks pool and DB fallback are both empty.
                        scheduleStopIfIdle()
                    }
                    return@launch
                }
                val queue =
                    ListQueue(
                        title = getString(R.string.quick_picks),
                        items = fallbackSongs.map { it.toMediaItem() },
                    )
                withContext(Dispatchers.Main) {
                    // Vibra: cancel idle shutdown only once a non-empty fallback queue is ready to start.
                    cancelIdleStop()
                    playQueue(queue, playWhenReady = true)
                }
                return@launch
            }
            val mediaItems =
                shuffledItems.map { item ->
                    dbSongsById[item.songId]?.toMediaItem()
                        ?: MediaMetadata(
                            id = item.songId,
                            title = item.title,
                            artists =
                                item.artist
                                    .split(",")
                                    .map(String::trim)
                                    .filter(String::isNotEmpty)
                                    .let { names ->
                                        val alignedIds = item.artistIds.takeIf { it.size == names.size }
                                        names.mapIndexed { idx, name ->
                                            MediaMetadata.Artist(id = alignedIds?.get(idx), name = name)
                                        }
                                    },
                            duration = item.durationSec,
                            thumbnailUrl = item.artworkUrl ?: item.fallbackArtworkUrl,
                            album =
                                item.albumId?.takeIf { it.isNotBlank() }?.let { albId ->
                                    MediaMetadata.Album(albId, item.albumTitle.orEmpty())
                                },
                            explicit = item.isExplicit,
                        ).toMediaItem()
                }
            val queue =
                ListQueue(
                    title = getString(R.string.quick_picks),
                    items = mediaItems,
                )
            withContext(Dispatchers.Main) {
                // Vibra: cancel idle shutdown only once a non-empty shuffled queue is ready to start.
                cancelIdleStop()
                playQueue(queue, playWhenReady = true)
            }
        }
    }

    // ── Widget Support ────────────────────────────────────────────────────────────

    // Vibra: publish playback changes and the best available cover to the player widgets.
    fun updateWidget() {
        val mediaItem = player.currentMediaItem
        val exoMeta = mediaItem?.mediaMetadata
        val baseMeta =
            currentMediaMetadata.value?.takeIf { it.id == mediaItem?.mediaId }
                ?: mediaItem?.metadata
        val richMeta = enrichWidgetMetadataFromCurrentSong(baseMeta, mediaItem?.mediaId)
        val registry = if (::metadataEnrichmentRegistry.isInitialized) metadataEnrichmentRegistry else null
        val rawFallback =
            richMeta?.thumbnailUrl?.takeIf { it.isNotBlank() }
                ?: exoMeta?.artworkUri?.toString()?.takeIf { it.isNotBlank() }
        val preferredUrl =
            app.vibra.player.resolvePreferredCoverUrl(
                metadata = richMeta,
                enrichmentRegistry = registry,
                fallbackUrl = rawFallback,
            )
        val fallbackUrl =
            rawFallback?.takeIf { it != preferredUrl }
                ?: exoMeta?.artworkUri?.toString()?.takeIf { it.isNotBlank() && it != preferredUrl }
        val title =
            richMeta?.title?.takeIf { it.isNotBlank() }
                ?: exoMeta?.title?.toString()
        val artist =
            richMeta?.resolvedArtistLine()?.takeIf { it.isNotBlank() }
                ?: exoMeta?.artist?.toString()
        app.vibra.widget.VibraWidgetUpdater.schedulePlaybackUpdate(
            context = applicationContext,
            mediaId = mediaItem?.mediaId,
            title = title,
            artist = artist,
            artworkUri = preferredUrl?.toUri(),
            fallbackArtworkUri = fallbackUrl?.toUri(),
            isPlaying = player.isPlaying,
            hasTrack = mediaItem != null,
            player = player, // Vibra: capture the live queue only for installed 4x4 widgets.
            artistIds = richMeta?.artists?.mapNotNull { it.id?.trim()?.takeIf(String::isNotEmpty) }.orEmpty(),
            preserveLastTrack = shouldRestorePersistedQueueOnBind,
        )
        // Vibra: keep adaptive Quick Picks widget in sync with active track & recent listens.
        app.vibra.widget.VibraQuickPicksWidgetUpdater.onPlaybackTrackChanged(
            context = applicationContext,
            activeMediaId = mediaItem?.mediaId,
        )
        observeBestCoverForWidget(richMeta)
    }

    // Vibra: supplement missing album metadata on MediaItem with the live Room song row when available.
    private fun enrichWidgetMetadataFromCurrentSong(
        metadata: MediaMetadata?,
        mediaId: String?,
    ): MediaMetadata? {
        if (metadata == null || metadata.album != null || mediaId.isNullOrBlank()) return metadata
        val dbSong = currentSong.value?.takeIf { it.id == mediaId } ?: return metadata
        val albumId = dbSong.album?.id ?: dbSong.song.albumId
        val albumTitle = dbSong.album?.title ?: dbSong.song.albumName
        if (albumId.isNullOrBlank() && albumTitle.isNullOrBlank()) return metadata
        return metadata.copy(
            album = MediaMetadata.Album(id = albumId.orEmpty(), title = albumTitle.orEmpty()),
        )
    }

    // Vibra: observe async SongCovers & MetadataEnrichmentRegistry upgrades for the active widget track.
    private fun observeBestCoverForWidget(metadata: MediaMetadata?) {
        if (metadata == null || !app.vibra.widget.VibraWidgetUpdater.hasInstalledWidgets(applicationContext)) {
            widgetBestCoverJob?.cancel()
            widgetBestCoverJob = null
            widgetObservedKey = null
            return
        }
        val key = "${metadata.id}|${metadata.album?.id.orEmpty()}|${metadata.album?.title.orEmpty()}"
        if (widgetObservedKey == key && widgetBestCoverJob?.isActive == true) return

        widgetBestCoverJob?.cancel()
        widgetObservedKey = key
        val registry = if (::metadataEnrichmentRegistry.isInitialized) metadataEnrichmentRegistry else null
        val albumKey =
            metadata.album?.id
                ?.takeIf { it.isNotBlank() }
                ?.let { app.vibra.metadata.MetadataNormalization.albumEntityKey(it) }
        val albumAlias =
            metadata.album?.title
                ?.takeIf { it.isNotBlank() }
                ?.let { albumTitle ->
                    app.vibra.metadata.MetadataNormalization.albumLookupAlias(
                        metadata.artists.firstOrNull()?.name.orEmpty(),
                        albumTitle,
                    )
                }
        val initialEnriched =
            if (registry != null && (albumKey != null || albumAlias != null)) {
                registry.peekImageUrl(albumKey, albumAlias)
            } else {
                null
            }
        widgetBestCoverJob =
            scope.launch(Dispatchers.IO) {
                if (initialEnriched == null && metadata.isMusicVideo && app.vibra.player.SongCovers.cached(metadata.id) == null) {
                    launch {
                        val cover =
                            try {
                                app.vibra.player.SongCovers.coverFor(metadata)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                null
                            }
                        if (!cover.isNullOrBlank()) {
                            withContext(Dispatchers.Main) {
                                if (player.currentMediaItem?.mediaId == metadata.id) {
                                    updateWidget()
                                }
                            }
                        }
                    }
                }

                if (registry != null && (albumKey != null || albumAlias != null)) {
                    launch {
                        var lastSeen = initialEnriched
                        registry.observeImageUrl(albumKey, albumAlias).collect { enrichedUrl ->
                            if (!enrichedUrl.isNullOrBlank() && enrichedUrl != lastSeen) {
                                lastSeen = enrichedUrl
                                withContext(Dispatchers.Main) {
                                    if (player.currentMediaItem?.mediaId == metadata.id) {
                                        updateWidget()
                                    }
                                }
                            }
                        }
                    }

                    val albumId = metadata.album?.id?.takeIf { it.isNotBlank() }
                    val albumTitle = metadata.album?.title?.takeIf { it.isNotBlank() }
                    val artistName = metadata.artists.firstOrNull()?.name?.takeIf { it.isNotBlank() }
                    if (
                        !metadata.isPodcast &&
                        !metadata.id.isLocalMediaId() &&
                        albumId != null &&
                        albumTitle != null &&
                        artistName != null
                    ) {
                        launch {
                            try {
                                registry.enrichAlbum(
                                    albumId = albumId,
                                    albumTitle = albumTitle,
                                    artistName = artistName,
                                    includeMotion = false,
                                )
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                            }
                        }
                    }
                }
            }
    }

    class MusicBinder internal constructor(service: MusicService) : Binder() {
        @Volatile
        private var serviceReference: MusicService? = service
        private val destroyListenersLock = Any()
        private var released = false
        private val destroyListeners = mutableListOf<() -> Unit>()

        val isAlive: Boolean
            get() = serviceReference != null

        val service: MusicService
            get() = checkNotNull(serviceReference) { "MusicService has been destroyed" }

        // Vibra: notify bound/recently-unbound clients when the service destroys itself so they
        // can clear PlayerConnection and avoid leaking MusicService while Activity is stopped.
        fun addOnDestroyListener(listener: () -> Unit): Boolean {
            val alreadyReleased =
                synchronized(destroyListenersLock) {
                    if (released) {
                        true
                    } else {
                        destroyListeners.add(listener)
                        false
                    }
                }
            if (alreadyReleased) {
                listener()
            }
            return !alreadyReleased
        }

        fun removeOnDestroyListener(listener: () -> Unit) {
            synchronized(destroyListenersLock) {
                destroyListeners.remove(listener)
            }
        }

        internal fun release() {
            serviceReference = null
            val listenersToNotify =
                synchronized(destroyListenersLock) {
                    if (released) return
                    released = true
                    destroyListeners.toList().also { destroyListeners.clear() }
                }
            listenersToNotify.forEach { it() }
        }
    }

    companion object {
        const val ROOT = "root"
        const val HOME = "home"
        const val LIBRARY = "library"
        const val HOME_QUICK_PICKS = "home_quick_picks"
        const val HOME_FORGOTTEN_FAVORITES = "home_forgotten_favorites"
        const val HOME_KEEP_LISTENING = "home_keep_listening"
        const val HOME_SUGGESTED_SONGS = "home_suggested_songs"
        const val HOME_MIXES_AND_RADIOS = "home_mixes_and_radios"
        const val QUICK_PICKS = "quick_picks"
        const val RECENT = "recent"
        const val LIKED = "liked"
        const val DOWNLOADED = "downloaded"
        const val SONG = "song"
        const val ARTIST = "artist"
        const val ALBUM = "album"
        const val PLAYLIST = "playlist"
        const val ONLINE_PLAYLIST = "online_playlist"

        private const val TAG = "MusicService"
        private const val INFINITE_QUEUE_MAX_BOOTSTRAP_PAGES = 3
        private const val DISCORD_HOLD_TIMEOUT_MS = 7_000L
        private const val MAX_OFFICIAL_AUDIO_SOURCES = 64
        private const val OFFICIAL_AUDIO_CURRENT_ITEM_SWAP_WINDOW_MS = 5_000L
        const val CHANNEL_ID = "music_channel_01"
        const val ACTION_MEDIA_NOTIFICATION_DISMISSED =
            "moe.rukamori.archivetune.action.MEDIA_NOTIFICATION_DISMISSED"
        // Vibra: opaque per-session token and notification id used to authorize in-memory delete PendingIntent lookup.
        internal const val EXTRA_MEDIA_NOTIFICATION_DISMISS_TOKEN =
            "moe.rukamori.archivetune.extra.MEDIA_NOTIFICATION_DISMISS_TOKEN"
        internal const val EXTRA_MEDIA_NOTIFICATION_ID =
            "moe.rukamori.archivetune.extra.MEDIA_NOTIFICATION_ID"
        const val NOTIFICATION_ID = 888
        const val ERROR_CODE_NO_STREAM = 1000001
        private const val PLAYBACK_FORMAT_ID_METADATA_KEY = "archivetune_playback_format_id"
        const val CHUNK_LENGTH = 2 * 1024 * 1024L
        const val PERSISTENT_QUEUE_FILE = "persistent_queue.data"
        const val PERSISTENT_AUTOMIX_FILE = "persistent_automix.data"
        const val PERSISTENT_PLAYER_STATE_FILE = "persistent_player_state.data"
        const val AUDIO_ROUTE_CHANGE_DEBOUNCE_MS = 350L
        const val AUDIO_ROUTE_RECOVERY_MIN_INTERVAL_MS = 1_500L
        const val AUDIO_ROUTE_RECOVERY_RESUME_DELAY_MS = 150L
        const val DEVICE_MUTE_PLAYBACK_NOTICE_INTERVAL_MS = 1_200L
        const val QUEUE_LOAD_ERROR_TOAST_INTERVAL_MS = 1_500L
        const val MIN_AUDIO_FOCUS_VOLUME_FACTOR = 0.2f
        const val MIN_AUDIO_NORMALIZATION_FACTOR = 0.25f
        const val MAX_AUDIO_NORMALIZATION_FACTOR = 1.414f
        const val EFFECTIVE_VOLUME_RAMP_FRAME_MS = 16L
        const val EFFECTIVE_VOLUME_RAMP_UP_MS = 350L
        const val EFFECTIVE_VOLUME_RAMP_DOWN_MS = 180L
        const val EFFECTIVE_VOLUME_RAMP_MIN_DELTA = 0.015f
        const val MIN_CROSSFADE_DURATION_MS = 500L
        const val CROSSFADE_END_GUARD_MS = 150L
        const val AUTO_DJ_CANVAS_FADE_LEAD_MS = 2_200L
        // Vibra: start preloading incoming music-video square album cover ahead of AutoDJ.
        const val AUTO_DJ_COVER_PRELOAD_LEAD_MS = 20_000L
        const val AUTO_DJ_CANVAS_FADE_CANCEL_HYSTERESIS_MS = 2_800L
        const val CROSSFADE_PREPARE_AHEAD_MS = 30_000L
        const val CROSSFADE_READY_TIMEOUT_MS = 5_000L
        const val CROSSFADE_START_BUFFER_MARGIN_MS = 5_000L
        const val CROSSFADE_MIN_BUFFER_BEFORE_START_MS = 5_000L
        const val CROSSFADE_MAX_BUFFER_BEFORE_START_MS = 12_500L
        const val PRIMARY_MIN_BUFFER_MS = 20_000
        const val PRIMARY_MAX_BUFFER_MS = 75_000
        const val PRIMARY_BUFFER_FOR_PLAYBACK_MS = 750
        const val PRIMARY_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 2_500
        const val PRIMARY_TARGET_BUFFER_BYTES = 20 * 1024 * 1024

        internal fun buildPrimaryLoadControl(): DefaultLoadControl =
            DefaultLoadControl
                .Builder()
                .setBufferDurationsMs(
                    PRIMARY_MIN_BUFFER_MS,
                    PRIMARY_MAX_BUFFER_MS,
                    PRIMARY_BUFFER_FOR_PLAYBACK_MS,
                    PRIMARY_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
                ).setTargetBufferBytes(PRIMARY_TARGET_BUFFER_BYTES)
                .setPrioritizeTimeOverSizeThresholds(false)
                .build()
        const val CROSSFADE_FRAME_MS = 32L
        const val MIN_AUDIBLE_EFFECTIVE_VOLUME = 0.01f
        const val STUCK_MUTED_VOLUME_EPSILON = 0.001f
        const val AUDIBLE_PLAYBACK_VOLUME_CHECK_MS = 2_000L
    }
}

internal suspend fun <T> awaitHistoryWorkOrNull(
    block: suspend () -> T,
    reportException: (Throwable) -> Unit,
): T? =
    try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (exception: Exception) {
        reportException(exception)
        null
    }

internal suspend fun runHistoryTransactionOrReport(
    block: suspend () -> Unit,
    reportException: (Throwable) -> Unit,
) {
    try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: SQLException) {
    } catch (exception: Exception) {
        reportException(exception)
    }
}

// Vibra: isolate blocking Room/cache lookups on ioDispatcher while keeping player/state access on caller (Main).
internal suspend fun resolveLocalOrNativePlaybackQuality(
    mediaId: String,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    loadFormatAndDownloaded: () -> Pair<FormatEntity?, Boolean>,
    isStillCurrentAndNotExternal: () -> Boolean,
    sourceLabelOverride: String? = null,
    decodedBitDepth: Int? = null,
    decodedSampleRateHz: Int? = null,
    decodedBitrateBps: Int? = null,
    onResolved: (app.vibra.playback.ActivePlaybackQualityState) -> Unit,
) {
    val (format, downloaded) = withContext(ioDispatcher) { loadFormatAndDownloaded() }
    if (isStillCurrentAndNotExternal()) {
        val baseState =
            app.vibra.playback.ActivePlaybackQualityState.fromLocalOrNative(
                mediaId = mediaId,
                format = format,
                isDownloadedLocal = downloaded,
                sourceLabelOverride = sourceLabelOverride,
                decodedBitDepth = decodedBitDepth,
                decodedSampleRateHz = decodedSampleRateHz,
                decodedBitrateBps = decodedBitrateBps,
            )
        onResolved(baseState)
    }
}
