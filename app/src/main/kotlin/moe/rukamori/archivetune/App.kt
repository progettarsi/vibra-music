/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.vibra.diagnostics.VibraHealthLogger
import app.vibra.network.NetworkStateMonitor
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.request.CachePolicy
import coil3.memory.MemoryCache
import coil3.request.allowHardware
import coil3.request.crossfade
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.appicon.RestoreLauncherEntryUseCase
import moe.rukamori.archivetune.constants.*
import moe.rukamori.archivetune.downloads.DownloadedArtworkRepository
import moe.rukamori.archivetune.extensions.*
import moe.rukamori.archivetune.innertube.NetworkGatekeeper
import moe.rukamori.archivetune.innertube.PlaybackAuthState
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.YouTubeLocale
import moe.rukamori.archivetune.kugou.KuGou
import moe.rukamori.archivetune.lastfm.LastFM
import moe.rukamori.archivetune.playback.stream.YoutubeiStreamRepository
import moe.rukamori.archivetune.scrobbling.LastFmServiceConfig
import moe.rukamori.archivetune.storage.StorageFolderKind
import moe.rukamori.archivetune.storage.StorageLocationRepository
import moe.rukamori.archivetune.utils.PlaylistCoverInterceptor
import moe.rukamori.archivetune.utils.PreferenceStore
import moe.rukamori.archivetune.utils.ProxyUtils
import moe.rukamori.archivetune.utils.YTPlayerUtils
import moe.rukamori.archivetune.utils.clearPlaybackAuthSession
import moe.rukamori.archivetune.utils.clearPlaybackWebAuthSession
import moe.rukamori.archivetune.utils.dataStore
import moe.rukamori.archivetune.utils.get
import moe.rukamori.archivetune.utils.potoken.BotGuardTokenGenerator
import moe.rukamori.archivetune.utils.putAccountSessionIndex
import moe.rukamori.archivetune.utils.reportException
import moe.rukamori.archivetune.utils.toPlaybackAuthState
import okhttp3.Dns
import timber.log.Timber
import java.io.PrintWriter
import java.io.StringWriter
import java.net.Proxy
import java.util.*
import javax.inject.Inject
import kotlin.system.exitProcess

@HiltAndroidApp
class App :
    Application(),
    SingletonImageLoader.Factory {
    @Inject
    lateinit var downloadedArtworkRepository: DownloadedArtworkRepository

    @Inject
    lateinit var playlistCoverInterceptor: PlaylistCoverInterceptor

    @Inject
    lateinit var youtubeiStreamRepository: YoutubeiStreamRepository


    @Inject
    lateinit var restoreLauncherEntry: RestoreLauncherEntryUseCase

    @Inject
    lateinit var powerSaveController: app.vibra.power.PowerSaveController

    @Inject lateinit var libraryActions: app.vibra.library.LibraryActions
    // Vibra: created at start so it hears likes and has its profile loaded before the first track ends.
    @Inject lateinit var algo: app.vibra.algo.AlgoEngine
    @Inject lateinit var spotifySync: app.vibra.spotify.SpotifySyncRepository

    @Inject lateinit var listeningHistoryImporter: dagger.Lazy<app.vibra.stats.ListeningHistoryImporter>

    @Inject lateinit var resolveAudioStream: moe.rukamori.archivetune.playback.stream.ResolveAudioStreamUseCase

    @Inject lateinit var networkStateMonitor: NetworkStateMonitor

    @Inject lateinit var detailPageCache: app.vibra.cache.DetailPageCache

    private val applicationScope =
        CoroutineScope(
            SupervisorJob() + Dispatchers.Main + VibraHealthLogger.exceptionHandler("App"),
        )

    @Volatile private var lastBackgroundedElapsedMs: Long = 0L

    @Volatile private var isInitialized = false

    private fun currentProcessName(): String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Application.getProcessName()
        } else {
            val pid = android.os.Process.myPid()
            val activityManager = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            activityManager
                ?.runningAppProcesses
                ?.firstOrNull { it.pid == pid }
                ?.processName
        }

    @OptIn(DelicateCoroutinesApi::class)
    override fun onCreate() {
        super.onCreate()
        instance = this
        if (currentProcessName()?.endsWith(":crash") == true) {
            if (BuildConfig.DEBUG) Timber.plant(Timber.DebugTree())
            return
        }
        // Vibra: ensure OkHttp/InnerTube connections are never blocked by the legacy gatekeeper interceptor.
        NetworkGatekeeper.setConnectionBlocked(false)
        wireResilienceHooks()
        app.vibra.startup.StartupOptions.configure(this)
        BotGuardTokenGenerator.initialize(this)
        PreferenceStore.start(this)
        spotifySync.start()
        libraryActions.start(this)
        algo.warm()
        LeakCanaryController.initialize(this)
        if (BuildConfig.DEBUG) Timber.plant(Timber.DebugTree())
        app.vibra.startup.StartupWork.mark("startup_${app.vibra.startup.StartupOptions.label}")
        try {
            Timber.plant(
                moe.rukamori.archivetune.utils
                    .GlobalLogTree(),
            )
        } catch (_: Exception) {
        }

        initializeCriticalSync()
        initializeDeferredAsync()
        initializeLauncherEntry()
        // Vibra: checks for a newer release when the app comes to the foreground.
        if (BuildConfig.DEVICE != "automotive") app.vibra.update.VibraUpdates.start(this)
    }

    private fun wireResilienceHooks() {
        YouTube.healthLogger = { category, message -> VibraHealthLogger.info(category, message) }
        YouTube.onRealTrafficSuccess = { networkStateMonitor.reportRealTrafficSuccess() }
        YouTube.onVisitorDataRefreshed = { cookieSnapshot, freshVisitorData ->
            applicationScope.launch(Dispatchers.IO) {
                runCatching {
                    dataStore.edit { settings ->
                        val persistedCookie = settings.toPlaybackAuthState().cookie
                        if (persistedCookie == cookieSnapshot) {
                            settings[VisitorDataKey] = freshVisitorData
                        }
                    }
                }.onFailure { error ->
                    if (error is CancellationException) throw error
                    VibraHealthLogger.warn("INNERTUBE", "Failed to persist healed visitorData", error)
                }
            }
        }

        moe.rukamori.archivetune.spotify.Spotify.healthLogger = { category, message ->
            VibraHealthLogger.info(category, message)
        }
        moe.rukamori.archivetune.spotify.Spotify.onRealTrafficSuccess = {
            networkStateMonitor.reportRealTrafficSuccess()
        }

        // Vibra: attach persistent 2-level Canvas & album motion caches (dedicated cacheDir files, never settings DataStore).
        app.vibra.canvas.CanvasRepository.ensureDiskCache(cacheDir)
        app.vibra.canvas.AlbumMotionRepository.ensureDiskCache(cacheDir)

        ProcessLifecycleOwner.get().lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStop(owner: LifecycleOwner) {
                    lastBackgroundedElapsedMs = SystemClock.elapsedRealtime()
                    // Vibra: zero active Canvas video decoding while app is backgrounded or screen off.
                    app.vibra.ui.player.CanvasVideoPool.releaseAll()
                    applicationScope.launch(Dispatchers.IO) {
                        BotGuardTokenGenerator.onAppBackgrounded()
                    }
                }

                override fun onStart(owner: LifecycleOwner) {
                    networkStateMonitor.recheckNow("process_foreground")
                    val backgroundedAt = lastBackgroundedElapsedMs
                    if (backgroundedAt > 0L) {
                        lastBackgroundedElapsedMs = 0L
                        val elapsedMs = (SystemClock.elapsedRealtime() - backgroundedAt).coerceAtLeast(0L)
                        if (elapsedMs >= BACKGROUND_EVICT_THRESHOLD_MS) {
                            applicationScope.launch(Dispatchers.IO) {
                                YouTube.evictConnections("foreground_resume_${elapsedMs}ms")
                                moe.rukamori.archivetune.spotify.Spotify.evictConnections("foreground_resume_${elapsedMs}ms")
                                BotGuardTokenGenerator.onForegroundResume(elapsedMs)
                            }
                            networkStateMonitor.notifyForegroundResume(elapsedMs)
                        }
                    }
                }
            },
        )

        applicationScope.launch(Dispatchers.IO) {
            networkStateMonitor.networkRouteChanges.collect { routeHandle ->
                YouTube.evictConnections("network_route_$routeHandle")
                moe.rukamori.archivetune.spotify.Spotify.evictConnections("network_route_$routeHandle")
            }
        }
    }

    private fun initializeLauncherEntry() {
        if (BuildConfig.DEVICE == "automotive") return
        applicationScope.launch(Dispatchers.IO) {
            try {
                restoreLauncherEntry()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                Timber.e(error, "Unable to restore launcher entry")
                reportException(error)
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        youtubeiStreamRepository.trimMemory(level)
        app.vibra.performance.ArtworkPalettes.trim()
        detailPageCache.trim()
        app.vibra.ui.player.trimCoverImages()
        app.vibra.ui.components.trimOuterShadowCache()
        app.vibra.ui.components.trimBlurredHeaderCache()
        app.vibra.ui.components.trimSharedBlurCaches()
        app.vibra.widget.VibraWidgetArtworkLoader.trimMemory() // Vibra
        if (level >= TRIM_MEMORY_UI_HIDDEN || level == TRIM_MEMORY_RUNNING_CRITICAL) {
            app.vibra.ui.components.discardAllSharedBlurLayers()
            app.vibra.ui.player.CanvasVideoPool.releaseAll() // Vibra
            applicationScope.launch(Dispatchers.IO) {
                BotGuardTokenGenerator.onAppBackgrounded()
            }
        }
    }

    private fun initializeCriticalSync() {
        val locale = Locale.getDefault()
        val languageTag = locale.toLanguageTag().replace("-Hant", "")
        YouTube.locale =
            YouTubeLocale(
                gl = locale.country.takeIf { it in CountryCodeToName } ?: "US",
                hl =
                    locale.language.takeIf { it in LanguageCodeToName }
                        ?: languageTag.takeIf { it in LanguageCodeToName }
                        ?: "en",
            )
        if (languageTag == "zh-TW") {
            KuGou.useTraditionalChinese = true
        }
        LastFM.initialize(
            apiKey = BuildConfig.LASTFM_API_KEY,
            secret = BuildConfig.LASTFM_SECRET,
        )
    }

    private fun initializeDeferredAsync() {
        applicationScope.launch(Dispatchers.IO) {
            try {
                if (app.vibra.startup.StartupOptions.deferred) {
                    app.vibra.startup.StartupWork.optional("resolver_prewarm") { youtubeiStreamRepository.preWarm() }
                } else app.vibra.startup.StartupWork.trace("resolver_prewarm") { youtubeiStreamRepository.preWarm() }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (throwable: Throwable) {
                Timber.tag("YoutubeiResolver").w(throwable, "youtubei.js runtime prewarm failed")
            }

            // Warm Primary's in-memory player from YoutubeiDiskCache (0 network, ~10 ms),
            // schedule the 6h-TTL silent player-id refresh on an isolated disposable QuickJS
            // runtime, and pre-warm BotGuard in parallel so the first Play never waits on AST parsing.
            applicationScope.launch(Dispatchers.IO) {
                try {
                    youtubeiStreamRepository.preWarmPlayer()
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (throwable: Throwable) {
                    Timber.tag("YoutubeiResolver").w(throwable, "youtubei.js player disk prewarm failed")
                }
            }
            applicationScope.launch(Dispatchers.IO) {
                try {
                    youtubeiStreamRepository.refreshPlayerInBackgroundIfNeeded()
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (throwable: Throwable) {
                    Timber.tag("YoutubeiResolver").w(throwable, "youtubei.js silent player refresh failed")
                }
            }
            applicationScope.launch(Dispatchers.IO) {
                try {
                    BotGuardTokenGenerator.preWarm()
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (throwable: Throwable) {
                    Timber.tag("BotGuardTokenGen").w(throwable, "BotGuard prewarm failed")
                }
            }
        }

        applicationScope.launch(Dispatchers.IO) {
            try {
                val prefs = dataStore.data.first()

                prefs[ContentCountryKey]?.takeIf { it != SYSTEM_DEFAULT }?.let { country ->
                    YouTube.locale = YouTube.locale.copy(gl = country)
                }
                prefs[ContentLanguageKey]?.takeIf { it != SYSTEM_DEFAULT }?.let { lang ->
                    YouTube.locale = YouTube.locale.copy(hl = lang)
                }

                val lastFmConfig = LastFmServiceConfig.fromPreferences(prefs)
                lastFmConfig.apply(prefs[LastFMSessionKey])
                if (lastFmConfig.initialized && !prefs[LastFMUsernameKey].isNullOrBlank()) {
                    applicationScope.launch(Dispatchers.IO) {
                        app.vibra.startup.StartupWork.optional("lastfm_history_sync") {
                            listeningHistoryImporter.get().importLastFmHistory()
                        }
                    }
                }

                ProxyUtils.applyYouTubeProxy(
                    enabled = prefs[ProxyEnabledKey] == true,
                    type = prefs[ProxyTypeKey].toEnum(defaultValue = Proxy.Type.HTTP),
                    host = prefs[ProxyHostKey],
                    port = prefs[ProxyPortKey],
                    username = prefs[ProxyUsernameKey],
                    password = prefs[ProxyPasswordKey],
                )
                YouTube.streamBypassProxy = YouTube.proxy != null && prefs[StreamBypassProxyKey] == true

                if (prefs[UseLoginForBrowse] != false) {
                    YouTube.useLoginForBrowse = true
                }

                isInitialized = true
            } catch (e: Exception) {
                Timber.e(e, "Error during deferred initialization")
                reportException(e)
            }
        }

        applicationScope.launch(Dispatchers.IO) {
            dataStore.data
                .map {
                    Triple(
                        it[EnableDnsOverHttpsKey] ?: false,
                        it[DnsOverHttpsProviderKey] ?: "Cloudflare",
                        it[stringPreferencesKey("customDnsUrl")] ?: "https://",
                    )
                }.distinctUntilChanged()
                .collect { (enabled, provider, customUrl) ->
                    if (enabled) {
                        val dnsProviderUrls =
                            mapOf(
                                "Google" to "https://dns.google/dns-query",
                                "Cloudflare" to "https://cloudflare-dns.com/dns-query",
                                "AdGuard" to "https://dns.adguard.com/dns-query",
                                "Quad9" to "https://dns.quad9.net/dns-query",
                            )
                        val url = if (provider == "Custom") customUrl else dnsProviderUrls[provider]
                        if (!url.isNullOrBlank() && url.startsWith("https://")) {
                            runCatching {
                                YouTube.dns = YouTube.createDnsOverHttps(url)
                            }
                        } else {
                            YouTube.dns = Dns.SYSTEM
                        }
                    } else {
                        YouTube.dns = Dns.SYSTEM
                    }
                }
        }

        applicationScope.launch(Dispatchers.IO) {
            var observedAuthState = YouTube.currentPlaybackAuthState()
            dataStore.data
                .map { it.toPlaybackAuthState() }
                .distinctUntilChanged()
                .collect { authState ->
                    YouTube.authState = authState
                    val resolvedAuthState = YouTube.currentPlaybackAuthState()
                    if (resolvedAuthState.requiresPlaybackCacheInvalidationFrom(observedAuthState)) {
                        resolveAudioStream.clear()
                        BotGuardTokenGenerator.onAuthStateChanged()
                        YTPlayerUtils.clearPlaybackAuthCaches()
                        youtubeiStreamRepository.resetSessions()
                        resolveAudioStream.consumePendingSoftReset()
                        // If the WebView was released while backgrounded (e.g. external 2FA during login),
                        // re-warm it immediately in background; no-op if already warm.
                        applicationScope.launch(Dispatchers.IO) {
                            runCatching { BotGuardTokenGenerator.preWarm() }
                        }
                    }
                    observedAuthState = resolvedAuthState
                }
        }

        applicationScope.launch(Dispatchers.IO) {
            dataStore.data
                .map { it.toPlaybackAuthState().visitorData }
                .distinctUntilChanged()
                .collect { visitorData ->
                    if (!visitorData.isNullOrBlank()) return@collect
                    YouTube
                        .visitorData()
                        .onFailure {
                            reportException(it)
                        }.getOrNull()
                        ?.also { newVisitorData ->
                            dataStore.edit { settings ->
                                settings[VisitorDataKey] = newVisitorData
                            }
                        }
                }
        }

        applicationScope.launch(Dispatchers.IO) {
            dataStore.data
                .map { preferences ->
                    preferences
                        .toPlaybackAuthState()
                        .takeIf { it.hasLoginCookie && it.accountIndex == null }
                        ?.cookie
                }.distinctUntilChanged()
                .collectLatest { cookie ->
                    if (cookie == null) return@collectLatest
                    val accountIndex =
                        YouTube
                            .accountSessionIndex(PlaybackAuthState(cookie = cookie))
                            .onFailure { failure ->
                                if (failure is CancellationException) throw failure
                                reportException(failure)
                            }.getOrNull()
                            ?: return@collectLatest
                    dataStore.edit { settings ->
                        val persisted = settings.toPlaybackAuthState()
                        if (persisted.cookie == cookie && persisted.accountIndex == null) {
                            settings.putAccountSessionIndex(accountIndex)
                        }
                    }
                }
        }

        if (BuildConfig.DEVICE != "automotive") {
            try {
                Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                    try {
                        val sw = StringWriter()
                        val pw = PrintWriter(sw)
                        throwable.printStackTrace(pw)
                        val stack = sw.toString()

                        val intent =
                            Intent(this@App, DebugActivity::class.java).apply {
                                putExtra(DebugActivity.EXTRA_STACK_TRACE, stack)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                            }
                        startActivity(intent)
                        try {
                            Thread.sleep(100)
                        } catch (_: InterruptedException) {
                        }
                    } catch (e: Exception) {
                        reportException(e)
                    } finally {
                        android.os.Process.killProcess(android.os.Process.myPid())
                        exitProcess(2)
                    }
                }
            } catch (e: Exception) {
                reportException(e)
            }
        }
        applicationScope.launch(Dispatchers.IO) {
            dataStore.data
                .map { prefs ->
                    LastFmServiceConfig.fromPreferences(prefs) to prefs[LastFMSessionKey]
                }.distinctUntilChanged()
                .collect { (serviceConfig, sessionKey) ->
                    serviceConfig.apply(sessionKey)
                }
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        val imageCacheConfig = resolveImageDiskCacheConfig(dataStore[MaxImageCacheSizeKey])

        val diskCache =
            DiskCache
                .Builder()
                .directory(StorageLocationRepository.cacheDirectory(this, StorageFolderKind.IMAGE_CACHE))
                .maxSizeBytes(imageCacheConfig.maxSizeBytes)
                .build()

        return ImageLoader
            .Builder(this)
            .crossfade(true)
            .allowHardware(Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(context, 0.20)
                    .build()
            }
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCache(diskCache)
            .diskCachePolicy(imageCacheConfig.policy)
            .components {
                add(playlistCoverInterceptor)
                add(downloadedArtworkRepository.coilMapper())
            }
            .build()
    }

    companion object {
        private const val BACKGROUND_EVICT_THRESHOLD_MS: Long = 30_000L

        lateinit var instance: App
            private set

        fun forgetAccount(
            context: Context,
            clearWebAuthSession: Boolean = true,
        ) {
            if (clearWebAuthSession) {
                clearPlaybackWebAuthSession(context)
            }
            val scope = if (::instance.isInitialized) instance.applicationScope else CoroutineScope(SupervisorJob() + Dispatchers.IO)
            scope.launch(Dispatchers.IO) {
                context.dataStore.edit { settings ->
                    settings.clearPlaybackAuthSession()
                }
            }
        }
    }
}

internal data class ImageDiskCacheConfig(
    val policy: CachePolicy,
    val maxSizeBytes: Long,
)

internal const val MAX_IMAGE_DISK_CACHE_BYTES: Long = 2L * 1024L * 1024L * 1024L

internal fun resolveImageDiskCacheConfig(maxImageCacheSizeMb: Int?): ImageDiskCacheConfig {
    val sizeMb = maxImageCacheSizeMb ?: 512
    if (sizeMb == 0) return ImageDiskCacheConfig(policy = CachePolicy.DISABLED, maxSizeBytes = 1L)
    if (sizeMb < 0) return ImageDiskCacheConfig(policy = CachePolicy.ENABLED, maxSizeBytes = MAX_IMAGE_DISK_CACHE_BYTES)
    val bytesPerMb = 1024L * 1024L
    val safeSizeMb = sizeMb.toLong().coerceAtMost(MAX_IMAGE_DISK_CACHE_BYTES / bytesPerMb)
    return ImageDiskCacheConfig(policy = CachePolicy.ENABLED, maxSizeBytes = safeSizeMb * bytesPerMb)
}
