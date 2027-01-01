/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package moe.rukamori.archivetune

import app.vibra.ui.components.LocalRealBlurHardwareAllowed
import app.vibra.ui.components.LocalVibraBlurTier
import app.vibra.ui.components.LocalVibraHazeState
import app.vibra.ui.components.LocalVibraModalHost
import app.vibra.ui.components.LocalVibraRenderMode
import app.vibra.ui.components.LocalVibraSharedBlur
import app.vibra.ui.components.VibraBlurPolicy
import app.vibra.ui.components.VibraModalHost
import app.vibra.ui.components.VibraRenderMode
import app.vibra.ui.components.VibraRenderModePreference
import app.vibra.ui.components.discardAllSharedBlurLayers
import app.vibra.ui.components.rememberFrameProbeDowngraded
import app.vibra.ui.components.rememberVibraModalHostState
import app.vibra.ui.components.rememberVibraSharedBlurLayer
import app.vibra.ui.components.toLegacyBlurTier
import app.vibra.ui.components.vibraSharedBlurSource
import app.vibra.ui.motion.vibraControlFeedback
import app.vibra.ui.shell.LocalQueueFlight
import app.vibra.ui.shell.QueueFlightController
import app.vibra.ui.theme.LocalVibraColors
import app.vibra.ui.theme.VibraDarkColors
import dev.chrisbanes.haze.rememberHazeState
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.OpenableColumns
import android.view.Choreographer
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsetsAnimation
import android.view.WindowManager
import android.webkit.MimeTypeMap
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ComposeView
import androidx.core.graphics.Insets as CoreInsets
import androidx.core.view.ViewCompat
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import app.vibra.ui.components.VibraAlertDialog as AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.datastore.preferences.core.edit
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata.MEDIA_TYPE_MUSIC
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.vibra.ui.components.VibraDialogButton
import app.vibra.ui.shell.VibraAppShell
import app.vibra.ui.shell.VibraShellController
import com.valentinilk.shimmer.LocalShimmerTheme
import dagger.hilt.android.AndroidEntryPoint
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.constants.AppFontPreference
import moe.rukamori.archivetune.constants.CustomFontUriKey
import moe.rukamori.archivetune.constants.CustomThemeColorKey
import moe.rukamori.archivetune.constants.DarkModeDefault
import moe.rukamori.archivetune.constants.DarkModeKey
import moe.rukamori.archivetune.constants.DisableAnimationsKey
import moe.rukamori.archivetune.constants.DisableScreenshotKey
import moe.rukamori.archivetune.constants.EnableHapticFeedbackKey
import moe.rukamori.archivetune.constants.FontPreferenceKey
import moe.rukamori.archivetune.constants.PureBlackKey
import moe.rukamori.archivetune.constants.SurfaceStrokeEnabledKey
import moe.rukamori.archivetune.constants.StopMusicOnTaskClearKey
import moe.rukamori.archivetune.constants.UseSystemFontKey
import moe.rukamori.archivetune.constants.UseSystemLanguageKey
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.extensions.toMediaItem
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import moe.rukamori.archivetune.musicrecognition.ACTION_MUSIC_RECOGNITION
import moe.rukamori.archivetune.musicrecognition.MusicRecognitionRoute
import moe.rukamori.archivetune.musicrecognition.openMusicRecognition
import moe.rukamori.archivetune.onboarding.OnboardingScreenState
import moe.rukamori.archivetune.onboarding.OnboardingViewModel
import moe.rukamori.archivetune.playback.DownloadUtil
import moe.rukamori.archivetune.playback.MusicService
import moe.rukamori.archivetune.playback.MusicService.MusicBinder
import moe.rukamori.archivetune.playback.PlayerConnection
import moe.rukamori.archivetune.playback.queues.ListQueue
import moe.rukamori.archivetune.playback.queues.Queue
import moe.rukamori.archivetune.playback.queues.YouTubeQueue
import moe.rukamori.archivetune.ui.component.BottomSheetMenu
import moe.rukamori.archivetune.ui.component.BottomSheetPage
import moe.rukamori.archivetune.ui.component.LocalBottomSheetPageState
import moe.rukamori.archivetune.ui.component.LocalMenuState
import moe.rukamori.archivetune.ui.component.NetworkStatusBanner
import moe.rukamori.archivetune.ui.component.shimmer.ShimmerTheme
import moe.rukamori.archivetune.ui.screens.LOGIN_URL_ARGUMENT
import moe.rukamori.archivetune.ui.screens.LoginScreen
import moe.rukamori.archivetune.ui.screens.Screens
import moe.rukamori.archivetune.ui.screens.buildLoginRoute
import app.vibra.power.PowerSave
import app.vibra.power.PowerSaveLevel
import app.vibra.ui.motion.LocalAmbientMotion
import app.vibra.ui.motion.LocalReducedMotion
import app.vibra.ui.motion.VibraNavTransitions
import moe.rukamori.archivetune.spotify.SpotifyOnboardingLogin
import app.vibra.ui.onboarding.VibraOnboarding
import app.vibra.ui.onboarding.VibraOnboardingViewModel
import app.vibra.widget.VibraWidgetActionReceiver
import app.vibra.ui.theme.VibraTheme
import moe.rukamori.archivetune.ui.screens.settings.DarkMode
import moe.rukamori.archivetune.ui.theme.DefaultThemeColor
import moe.rukamori.archivetune.ui.utils.navigateToAlbum
import moe.rukamori.archivetune.ui.utils.navigateToArtist
import moe.rukamori.archivetune.utils.PreferenceStore
import moe.rukamori.archivetune.utils.SyncUtils
import moe.rukamori.archivetune.utils.dataStore
import moe.rukamori.archivetune.utils.get
import moe.rukamori.archivetune.utils.isLowRamDevice
import moe.rukamori.archivetune.utils.rememberEnumPreference
import moe.rukamori.archivetune.utils.rememberPreference
import moe.rukamori.archivetune.utils.reportException
import moe.rukamori.archivetune.settings.AppLocaleApplier
import moe.rukamori.archivetune.viewmodels.BackupCategory
import moe.rukamori.archivetune.viewmodels.BackupRestoreViewModel
import moe.rukamori.archivetune.viewmodels.HomeViewModel
import moe.rukamori.archivetune.viewmodels.NetworkBannerViewModel

@Suppress("DEPRECATION", "ASSIGNED_BUT_NEVER_ACCESSED_VARIABLE")
@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject
    lateinit var database: MusicDatabase

    @Inject
    lateinit var downloadUtil: DownloadUtil

    @Inject
    lateinit var syncUtils: SyncUtils

    @Inject
    lateinit var libraryFacade: app.vibra.domain.library.LibraryFacade

    @Inject
    lateinit var settingsRepository: app.vibra.domain.settings.SettingsRepository

    @Inject
    lateinit var metadataEnrichmentRegistry: app.vibra.metadata.MetadataEnrichmentRegistry

    @Inject
    lateinit var networkStateMonitor: app.vibra.network.NetworkStateMonitor

    private lateinit var navController: NavHostController
    private var shellControllerRef: VibraShellController? = null
    private var pendingIntent: Intent? = null
    private var pendingDeepLinkQueue: Queue? = null
    private var pendingVoiceSearchQuery: String? = null
    private var pendingBackupRestoreUri by mutableStateOf<Uri?>(null)

    private var playerConnection by mutableStateOf<PlayerConnection?>(null)
    private var activeMusicBinder: MusicBinder? = null
    private var activeBinderDestroyListener: (() -> Unit)? = null
    private var isMusicServiceBound = false
    private var pendingDeferredMusicBindCallback: Choreographer.FrameCallback? = null
    // Vibra: coordinate status bar hiding between Year in Music (full-bleed) and full Player (spacing-preserving).
    private var hideStatusBarForYearInMusic = false
    private var hideStatusBarForPlayer = false
    private var immersiveStatusBarsHidden = false
    private var preserveStatusBarSpacing = false
    private var pendingStatusBarRestore = false
    private var lastNonZeroStatusBarInsets: CoreInsets = CoreInsets.NONE
    private var lastGeometryOrientation = Configuration.ORIENTATION_UNDEFINED
    private var lastGeometryWidthDp = Configuration.SCREEN_WIDTH_DP_UNDEFINED
    private var lastGeometryHeightDp = Configuration.SCREEN_HEIGHT_DP_UNDEFINED
    private var lastGeometryDensityDpi = Configuration.DENSITY_DPI_UNDEFINED
    private val activeStatusBarAnimations = HashSet<Any>()
    private var stableInsetsContainer: StableStatusBarInsetsContainer? = null
    private val clearPendingStatusBarRestoreRunnable =
        Runnable {
            if (!hideStatusBarForPlayer && !hideStatusBarForYearInMusic && activeStatusBarAnimations.isEmpty()) {
                pendingStatusBarRestore = false
                preserveStatusBarSpacing = false
                stableInsetsContainer?.let(ViewCompat::requestApplyInsets)
            }
        }
    private var initialRouteResolved = false

    private fun clearBinderDestroyListener() {
        val binder = activeMusicBinder
        val listener = activeBinderDestroyListener
        activeMusicBinder = null
        activeBinderDestroyListener = null
        if (binder != null && listener != null) {
            binder.removeOnDestroyListener(listener)
        }
    }

    private fun markInitialRouteResolved() {
        if (!initialRouteResolved) {
            initialRouteResolved = true
            window?.decorView?.postInvalidateOnAnimation()
        }
    }

    private val serviceConnection =
        object : ServiceConnection {
            override fun onServiceConnected(
                name: ComponentName?,
                service: IBinder?,
            ) {
                isMusicServiceBound = true
                if (service is MusicBinder && !database.isClosed && service.isAlive) {
                    // Vibra: release any previous connection and observe service destruction so
                    // idle-stopped MusicService instances are never retained while stopped.
                    clearBinderDestroyListener()
                    playerConnection?.release()
                    val connection = PlayerConnection(this@MainActivity, service, database, lifecycleScope)
                    playerConnection = connection
                    val onServiceDestroyed = {
                        runOnUiThread {
                            connection.release()
                            if (playerConnection === connection) {
                                playerConnection = null
                            }
                            if (activeMusicBinder === service) {
                                activeMusicBinder = null
                                activeBinderDestroyListener = null
                            }
                        }
                    }
                    activeMusicBinder = service
                    activeBinderDestroyListener = onServiceDestroyed
                    service.addOnDestroyListener(onServiceDestroyed)
                    playPendingDeepLinkQueueIfReady()
                    playPendingVoiceSearchIfReady()
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                isMusicServiceBound = false
                clearBinderDestroyListener()
                playerConnection?.release()
                playerConnection = null
            }
        }

    private fun playPendingDeepLinkQueueIfReady() {
        val pending = pendingDeepLinkQueue ?: return
        val connection = playerConnection?.takeUnless { it.isDisposed } ?: return
        pendingDeepLinkQueue = null
        connection.playQueue(pending)
    }

    private fun playPendingVoiceSearchIfReady() {
        val query = pendingVoiceSearchQuery ?: return
        val connection = playerConnection?.takeUnless { it.isDisposed } ?: return
        pendingVoiceSearchQuery = null
        connection.playFromVoiceSearch(query)
    }

    private fun intentRequiresImmediateMusicService(intent: Intent?): Boolean {
        if (intent == null) return false
        if (intent.action == "android.media.action.MEDIA_PLAY_FROM_SEARCH") return true
        if (intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE) return true
        if (intent.getBooleanExtra(EXTRA_OPEN_PLAYER, false)) return true
        if (!intent.getStringExtra(EXTRA_WIDGET_SERVICE_ACTION).isNullOrBlank()) return true
        if (intent.type?.startsWith("audio/", ignoreCase = true) == true) return true
        if (intent.data != null) return true
        if (!intent.extras?.getString(Intent.EXTRA_TEXT).isNullOrBlank()) return true
        return false
    }

    private fun isOverlayOrDeepLinkIntent(intent: Intent?): Boolean =
        intent != null &&
            (
                intent.action == ACTION_SEARCH ||
                    intent.getBooleanExtra(EXTRA_OPEN_PLAYER, false) ||
                    intent.getStringExtra(EXTRA_WIDGET_SERVICE_ACTION) in ALLOWED_WIDGET_SERVICE_ACTIONS ||
                    !intent.getStringExtra("navigate_to").isNullOrBlank() ||
                    isBackupUri(intent.data) ||
                    intent.data != null ||
                    intent.extras?.getString(Intent.EXTRA_TEXT)?.firstWebLink() != null
            )

    private fun isColdStartHomeReadyNow(
        homeViewModel: HomeViewModel,
        homeAnchors: app.vibra.ui.shell.VibraHomeAnchors,
    ): Boolean =
        homeViewModel.screenState.value !is moe.rukamori.archivetune.home.HomeScreenState.Loading &&
            !homeAnchors.mobileFeedPending.value

    private fun bindMusicService() {
        if (isMusicServiceBound) return
        isMusicServiceBound =
            bindService(
                Intent(this, MusicService::class.java),
                serviceConnection,
                Context.BIND_AUTO_CREATE,
            )
        playPendingDeepLinkQueueIfReady()
    }

    private fun cancelDeferredMusicServiceBind() {
        val callback = pendingDeferredMusicBindCallback ?: return
        pendingDeferredMusicBindCallback = null
        Choreographer.getInstance().removeFrameCallback(callback)
    }

    private fun scheduleDeferredMusicServiceBind() {
        if (isMusicServiceBound || pendingDeferredMusicBindCallback != null) return
        val callback =
            Choreographer.FrameCallback {
                pendingDeferredMusicBindCallback = null
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && !isMusicServiceBound) {
                    bindMusicService()
                }
            }
        pendingDeferredMusicBindCallback = callback
        Choreographer.getInstance().postFrameCallback(callback)
    }

    override fun onStart() {
        super.onStart()
        val highestRate = window.decorView.display?.supportedModes?.maxOfOrNull { it.refreshRate } ?: 0f
        window.attributes = window.attributes.apply { preferredRefreshRate = highestRate }
        val needsImmediateService =
            playerConnection != null ||
                pendingDeepLinkQueue != null ||
                pendingVoiceSearchQuery != null ||
                intentRequiresImmediateMusicService(pendingIntent ?: intent)
        if (needsImmediateService) {
            cancelDeferredMusicServiceBind()
            bindMusicService()
        } else {
            // Vibra: defer MusicService bind past first frame on normal launcher cold start so
            // ExoPlayer/MediaSession creation never competes with TTID / first paint.
            scheduleDeferredMusicServiceBind()
        }
    }

    override fun onResume() {
        super.onResume()
        networkStateMonitor.recheckNow("activity_resume")
    }

    private fun safeUnbindMusicService() {
        if (!isMusicServiceBound) return
        try {
            unbindService(serviceConnection)
        } catch (e: IllegalArgumentException) {
        } catch (e: Exception) {
            reportException(e)
        } finally {
            isMusicServiceBound = false
        }
    }

    override fun onStop() {
        cancelDeferredMusicServiceBind()
        // Release GPU RenderNode/FBO VRAM immediately when moving to background (even if service isn't bound).
        discardAllSharedBlurLayers()
        // Vibra: detach player listener and jobs on stop without nulling playerConnection so
        // the UI keeps its state (no flash on return) while MusicService can still idle-stop.
        playerConnection?.dispose()
        if (!isMusicServiceBound) {
            super.onStop()
            return
        }
        safeUnbindMusicService()
        super.onStop()
    }

    override fun onDestroy() {
        cancelDeferredMusicServiceBind()
        val shouldStopOnTaskClear =
            if (!isFinishing) {
                false
            } else {
                dataStore.get(StopMusicOnTaskClearKey, false)
            }

        if (shouldStopOnTaskClear) {
            playerConnection
                ?.takeUnless { it.isDisposed }
                ?.let { conn -> runCatching { conn.service.stopForTaskClear() } }
            safeUnbindMusicService()
            stopService(Intent(this, MusicService::class.java))
        }
        clearBinderDestroyListener()
        playerConnection?.release()
        safeUnbindMusicService()
        playerConnection = null
        stableInsetsContainer?.removeCallbacks(clearPendingStatusBarRestoreRunnable)
        activeStatusBarAnimations.clear()

        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Vibra: only reset pre-R fallback insets when window geometry/density changes (not on uiMode dark/light toggles).
        val geometryChanged =
            newConfig.orientation != lastGeometryOrientation ||
                newConfig.screenWidthDp != lastGeometryWidthDp ||
                newConfig.screenHeightDp != lastGeometryHeightDp ||
                newConfig.densityDpi != lastGeometryDensityDpi
        if (geometryChanged) {
            lastGeometryOrientation = newConfig.orientation
            lastGeometryWidthDp = newConfig.screenWidthDp
            lastGeometryHeightDp = newConfig.screenHeightDp
            lastGeometryDensityDpi = newConfig.densityDpi
            lastNonZeroStatusBarInsets = CoreInsets.NONE
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && immersiveStatusBarsHidden) {
            updateImmersiveStatusBar()
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleApplier.wrap(newBase))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (::navController.isInitialized) {
            handleIntent(intent, navController)
        } else {
            pendingIntent = intent
        }
    }

    @SuppressLint("UnusedMaterial3ScaffoldPaddingParameter")
    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app.vibra.startup.SplashExit.install(this, isReady = { initialRouteResolved })
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_LTR
        WindowCompat.setDecorFitsSystemWindows(window, false)
        // Vibra: keep edge-to-edge cutout overlap permanent on API 28-34 so hiding the status bar
        // in the player never shrinks the window frame below the notch/punch-hole.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.attributes =
                window.attributes.apply {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes =
                window.attributes.apply {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
        }
        resources.configuration.let { cfg ->
            lastGeometryOrientation = cfg.orientation
            lastGeometryWidthDp = cfg.screenWidthDp
            lastGeometryHeightDp = cfg.screenHeightDp
            lastGeometryDensityDpi = cfg.densityDpi
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }

        lifecycleScope.launch(Dispatchers.IO) {
            runCatching {
                val prefs = dataStore.data.first()
                val useSystemLanguage = prefs[UseSystemLanguageKey] ?: true
                val storedLanguage =
                    prefs[moe.rukamori.archivetune.constants.AppLanguageKey]
                        ?.takeIf { it.isNotBlank() && it != "SYSTEM" }
                if (useSystemLanguage) {
                    val hasLegacyStoredLocale =
                        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU &&
                            getSharedPreferences("app_locale", Context.MODE_PRIVATE)
                                .getString("language_tag", null) != null
                    if (storedLanguage == null && !hasLegacyStoredLocale) {
                        false to null
                    } else {
                        true to null
                    }
                } else {
                    true to (storedLanguage ?: "en")
                }
            }.onSuccess { (shouldApply, languageTag) ->
                if (!shouldApply) return@onSuccess
                withContext(Dispatchers.Main) {
                    if (AppLocaleApplier.apply(this@MainActivity, languageTag)) {
                        recreate()
                    }
                }
            }
        }

        lifecycleScope.launch(Dispatchers.IO) {
            dataStore.data
                .map { it[DisableScreenshotKey] ?: false }
                .distinctUntilChanged()
                .collectLatest {
                    withContext(Dispatchers.Main) {
                        if (it) {
                            window.setFlags(
                                WindowManager.LayoutParams.FLAG_SECURE,
                                WindowManager.LayoutParams.FLAG_SECURE,
                            )
                        } else {
                            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                        }
                    }
                }
        }

        val appFontFamilyResolver = (application as App).fontFamilyResolver
        val composeView = ComposeView(this).apply {
            setContent {
            CompositionLocalProvider(LocalFontFamilyResolver provides appFontFamilyResolver) {
            LaunchedEffect(Unit) {
                androidx.compose.runtime.withFrameNanos { }
                androidx.compose.runtime.withFrameNanos { }
                app.vibra.startup.StartupWork.firstFrame()
            }

            var checkedRestoreRedownload by rememberSaveable { mutableStateOf(false) }
            LaunchedEffect(playerConnection != null) {
                if (checkedRestoreRedownload || playerConnection == null) return@LaunchedEffect
                checkedRestoreRedownload = true
                delay(500)

                try {
                    val redownload = withContext(Dispatchers.IO) {
                        dataStore.data.first()[moe.rukamori.archivetune.constants.RedownloadOnRestoreKey] ?: false
                    }
                    if (redownload) {
                        if (database.isClosed) return@LaunchedEffect
                        val downloaded = withContext(Dispatchers.IO) {
                            database.downloadedSongsList()
                        }
                        if (downloaded.isNotEmpty()) {
                            downloaded.forEach { song ->
                                val downloadRequest = androidx.media3.exoplayer.offline.DownloadRequest
                                    .Builder(song.id, song.id.toUri())
                                    .setCustomCacheKey(song.id)
                                    .setData(song.title.toByteArray())
                                    .build()
                                androidx.media3.exoplayer.offline.DownloadService.sendAddDownload(
                                    this@MainActivity,
                                    moe.rukamori.archivetune.playback.ExoDownloadService::class.java,
                                    downloadRequest,
                                    false,
                                )
                            }
                            withContext(Dispatchers.Main) {
                                Toast.makeText(this@MainActivity, "Re-downloading ${downloaded.size} offline songs...", Toast.LENGTH_LONG).show()
                            }
                        }
                        withContext(Dispatchers.IO) {
                            dataStore.edit { prefs ->
                                prefs[moe.rukamori.archivetune.constants.RedownloadOnRestoreKey] = false
                            }
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    moe.rukamori.archivetune.utils.reportException(e)
                }

            }

            // Use remembered instances so the same state object is used everywhere.
            val bottomSheetPageState =
                remember {
                    moe.rukamori.archivetune.ui.component
                        .BottomSheetPageState()
                }
            val menuState =
                remember {
                    moe.rukamori.archivetune.ui.component
                        .MenuState()
                }

            val defaultDisableAnimations = remember(this@MainActivity) { applicationContext.isLowRamDevice() }
            val userDisabledAnimations by rememberPreference(
                DisableAnimationsKey,
                defaultValue = defaultDisableAnimations,
            )
            // Battery saver (app.vibra.power): Normal stops ambient motion (LocalAmbientMotion),
            // Max turns every animation off, exactly like the "disable animations" setting.
            val powerSaveLevel by PowerSave.level.collectAsStateWithLifecycle()
            val disableAnimations = userDisabledAnimations || powerSaveLevel == PowerSaveLevel.MAX
            val fontPreference by rememberEnumPreference(FontPreferenceKey, defaultValue = AppFontPreference.DEFAULT)
            val customFontUri by rememberPreference(CustomFontUriKey, defaultValue = "")
            val legacyUseSystemFont by rememberPreference(UseSystemFontKey, defaultValue = false)
            val useDarkTheme = true
            val pureBlackEnabled by rememberPreference(PureBlackKey, defaultValue = false)
            val pureBlack = pureBlackEnabled && useDarkTheme
            // Vibra: compute static render mode before VibraTheme so LITE defaults surface borders ON
            // unless the user explicitly overrides SurfaceStrokeEnabledKey in Appearance settings.
            val renderModePreferenceRaw by rememberPreference(
                moe.rukamori.archivetune.constants.RenderModePreferenceKey,
                defaultValue = VibraRenderModePreference.AUTO.name,
            )
            val renderModePreference =
                remember(renderModePreferenceRaw) {
                    VibraRenderModePreference.fromStoredValue(renderModePreferenceRaw)
                }
            val isLowRamDevice = remember(this@MainActivity) { applicationContext.isLowRamDevice() }
            val staticRenderMode =
                VibraBlurPolicy.resolveDeviceRenderMode(
                    reducedMotion = disableAnimations,
                    isLowRamDevice = isLowRamDevice,
                    powerSaveActive = powerSaveLevel != PowerSaveLevel.OFF,
                    probeDowngraded = false,
                    preference = renderModePreference,
                )
            val staticSurfaceStrokeEnabled by rememberPreference(
                SurfaceStrokeEnabledKey,
                defaultValue = staticRenderMode == VibraRenderMode.LITE,
            )

            LaunchedEffect(legacyUseSystemFont) {
                if (!legacyUseSystemFont) return@LaunchedEffect
                val preferences = dataStore.data.first()
                if (preferences[FontPreferenceKey] == null) {
                    dataStore.edit { it[FontPreferenceKey] = AppFontPreference.SYSTEM.name }
                }
            }

            VibraTheme(
                darkTheme = useDarkTheme,
                pureBlack = pureBlack,
                surfaceStrokeEnabled = staticSurfaceStrokeEnabled,
                disableAnimations = disableAnimations,
                fontPreference = fontPreference,
                customFontUri = customFontUri,
            ) {
                val isDatabaseClosed by database.isClosedFlow.collectAsStateWithLifecycle()
                if (isDatabaseClosed) {
                    SideEffect { markInitialRouteResolved() }
                    androidx.compose.foundation.layout.Box(
                        androidx.compose.ui.Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background),
                    )
                    return@VibraTheme
                }

                val navController = rememberNavController()
                val onboardingViewModel: OnboardingViewModel = hiltViewModel()
                val onboardingState by onboardingViewModel.screenState.collectAsStateWithLifecycle()
                var showOnboardingLogin by rememberSaveable { mutableStateOf(false) }
                // Until the stored "onboarding done" flag is read, hold the Android 12+ system
                // splash via PreDraw and render the matching Noir frosted-glass logo placeholder
                // as a zero-flash fallback for API < 31 or timeout.
                if (onboardingState == OnboardingScreenState.Loading) {
                    app.vibra.ui.components.VibraBrandLaunchPlaceholder()
                    return@VibraTheme
                }
                val shouldShowOnboarding =
                    when (val state = onboardingState) {
                        OnboardingScreenState.Loading -> false
                        OnboardingScreenState.Empty -> true
                        is OnboardingScreenState.Error -> false
                        is OnboardingScreenState.Success -> state.uiState.shouldShowOnboarding
                    }

                val homeViewModel: HomeViewModel = hiltViewModel()
                val homeAnchors = remember { app.vibra.ui.shell.VibraHomeAnchors() }
                val onboardingLaunchTransition = remember { app.vibra.ui.onboarding.OnboardingLaunchTransitionController() }
                val brandLoaderScope = rememberCoroutineScope()
                val brandLoaderController =
                    remember(brandLoaderScope) {
                        app.vibra.ui.components.VibraBrandLoaderController(brandLoaderScope)
                    }
                var coldStartBrandLoaderHandled by rememberSaveable { mutableStateOf(false) }

                val haptic = LocalHapticFeedback.current
                val (enableHapticFeedback) = rememberPreference(EnableHapticFeedbackKey, true)
                val customHaptic =
                    remember(haptic, enableHapticFeedback) {
                        object : HapticFeedback {
                            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                                if (enableHapticFeedback) {
                                    haptic.performHapticFeedback(hapticFeedbackType)
                                }
                            }
                        }
                    }

                val playbackFacade =
                    remember(playerConnection) {
                        playerConnection?.let { app.vibra.domain.playback.PlayerConnectionPlaybackFacade(it) }
                    }

                val probeDowngraded =
                    rememberFrameProbeDowngraded(
                        enabled =
                            renderModePreference == VibraRenderModePreference.AUTO &&
                                staticRenderMode == VibraRenderMode.FULL &&
                                !shouldShowOnboarding,
                    )
                val renderMode =
                    if (
                        renderModePreference == VibraRenderModePreference.AUTO &&
                        probeDowngraded &&
                        staticRenderMode == VibraRenderMode.FULL
                    ) {
                        VibraRenderMode.LITE
                    } else {
                        staticRenderMode
                    }
                // Vibra: reflect runtime probeDowngraded LITE transition in surfaceStroke default too.
                val effectiveSurfaceStrokeEnabled by rememberPreference(
                    SurfaceStrokeEnabledKey,
                    defaultValue = renderMode == VibraRenderMode.LITE,
                )
                val resolvedVibraColors =
                    remember(pureBlack, effectiveSurfaceStrokeEnabled) {
                        VibraDarkColors.pureBlack(pureBlack).surfaceStroke(effectiveSurfaceStrokeEnabled)
                    }
                val blurTier = renderMode.toLegacyBlurTier()
                val realBlurHardwareAllowed = renderMode == VibraRenderMode.FULL
                val animatorDurationScale =
                    brandLoaderScope.coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
                val rootReducedMotion =
                    VibraNavTransitions.isReducedMotion(
                        animationsDisabled = disableAnimations,
                        powerSaveMax = powerSaveLevel == PowerSaveLevel.MAX,
                        animatorDurationScale = animatorDurationScale,
                    )

                // Observe Home readiness off-composition (0 root recompositions) to gate VibraBrandLoader
                // strictly on real loading, including Mobile VIBRA's async AlgoHomeViewModel composition.
                LaunchedEffect(homeViewModel, homeAnchors, brandLoaderController) {
                    kotlinx.coroutines.flow
                        .combine(
                            homeViewModel.screenState,
                            homeAnchors.mobileFeedPending,
                        ) { state, mobileFeedPending ->
                            state !is moe.rukamori.archivetune.home.HomeScreenState.Loading && !mobileFeedPending
                        }.distinctUntilChanged()
                        .collect { ready ->
                            brandLoaderController.onHomeReadyChanged(ready)
                        }
                }

                if (shouldShowOnboarding) {
                    val onboardingModalHostState = rememberVibraModalHostState()
                    val onboardingModalBackdropBlur =
                        rememberVibraSharedBlurLayer("OnboardingModalRoot", minCaptureIntervalMs = 32L)
                    LaunchedEffect(onboardingModalBackdropBlur, onboardingModalHostState) {
                        snapshotFlow { onboardingModalHostState.isActiveOrAnimating }
                            .distinctUntilChanged()
                            .collect { active ->
                                if (!active) onboardingModalBackdropBlur.discard()
                            }
                    }
                    CompositionLocalProvider(
                        LocalVibraColors provides resolvedVibraColors,
                        LocalVibraRenderMode provides renderMode,
                        LocalVibraBlurTier provides blurTier,
                        LocalRealBlurHardwareAllowed provides realBlurHardwareAllowed,
                        LocalVibraModalHost provides onboardingModalHostState,
                        app.vibra.ui.shell.LocalVibraHomeAnchors provides homeAnchors,
                        app.vibra.ui.haptics.LocalVibraHapticsEnabled provides enableHapticFeedback,
                        LocalHapticFeedback provides customHaptic,
                        LocalAnimationsDisabled provides disableAnimations,
                        LocalReducedMotion provides rootReducedMotion,
                        LocalAmbientMotion provides (powerSaveLevel == PowerSaveLevel.OFF),
                    ) {
                        val onboardingReducedMotion = app.vibra.ui.motion.rememberReducedMotion()
                        SideEffect {
                            markInitialRouteResolved()
                            brandLoaderController.updateEnvironment(
                                reducedMotion = onboardingReducedMotion,
                                anchors = homeAnchors,
                            )
                        }

                        // Vibra onboarding (app.vibra.ui.onboarding). The sign-in screens take its
                        // place while open; its state lives in an activity-scoped ViewModel, so it
                        // resumes where it was when they close.
                        val vibraOnboarding: VibraOnboardingViewModel = hiltViewModel()
                        val forYouViewModel: app.vibra.ui.home.ForYouViewModel = hiltViewModel()
                        val backupRestoreViewModel: moe.rukamori.archivetune.viewmodels.BackupRestoreViewModel = hiltViewModel()

                        // Silent background For You preview preload as soon as onboarding advances
                        // past Step 1 or connects/imports a source so Home's For You block is ready.
                        LaunchedEffect(vibraOnboarding, homeViewModel, forYouViewModel) {
                            vibraOnboarding.state
                                .map { it.forYouPreloadEpoch }
                                .distinctUntilChanged()
                                .collect { epoch ->
                                    if (epoch <= 0) return@collect
                                    if (epoch > 1) {
                                        homeViewModel.onAction(moe.rukamori.archivetune.home.HomeAction.Refresh)
                                    }
                                    val ui =
                                        (homeViewModel.screenState.value as? moe.rukamori.archivetune.home.HomeScreenState.Success)
                                            ?.uiState
                                    forYouViewModel.updatePreview(ui, forceRegenerate = epoch > 1)
                                }
                        }
                        LaunchedEffect(vibraOnboarding, homeViewModel, forYouViewModel) {
                            homeViewModel.screenState.collect { state ->
                                if (vibraOnboarding.state.value.forYouPreloadEpoch > 0 &&
                                    state is moe.rukamori.archivetune.home.HomeScreenState.Success
                                ) {
                                    forYouViewModel.updatePreview(state.uiState)
                                }
                            }
                        }

                        var pendingOnboardingBackupUri by remember { mutableStateOf<Uri?>(null) }
                        val activeOnboardingBackupUri = pendingOnboardingBackupUri ?: pendingBackupRestoreUri
                        val restoreBackupLauncher =
                            androidx.activity.compose.rememberLauncherForActivityResult(
                                androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
                            ) { uri ->
                                if (uri != null) {
                                    pendingOnboardingBackupUri = uri
                                }
                            }
                        var showOnboardingSpotify by rememberSaveable { mutableStateOf(false) }

                        Box(modifier = Modifier.fillMaxSize()) {
                            Box(
                                modifier =
                                    Modifier
                                        .fillMaxSize()
                                        .vibraSharedBlurSource(
                                            layer = onboardingModalBackdropBlur,
                                            enabled = { onboardingModalHostState.isActiveOrAnimating },
                                            frozen = { onboardingModalHostState.isAnimatingOut },
                                        ),
                            ) {
                                if (showOnboardingLogin) {
                                    CompositionLocalProvider(
                                        LocalPlayerAwareWindowInsets provides WindowInsets.systemBars,
                                    ) {
                                        LoginScreen(
                                            navController = navController,
                                            onLoginComplete = {
                                                showOnboardingLogin = false
                                                vibraOnboarding.onYouTubeSignedIn()
                                            },
                                            onNavigateBack = { showOnboardingLogin = false },
                                        )
                                    }
                                } else {
                                    VibraOnboarding(
                                        viewModel = vibraOnboarding,
                                        onSignInYouTube = { showOnboardingLogin = true },
                                        onSignInSpotify = { showOnboardingSpotify = true },
                                        onRestoreBackup = { restoreBackupLauncher.launch(arrayOf("*/*")) },
                                        onFinished = onboardingViewModel::complete,
                                        onLaunchHome = {
                                            val currentState = homeViewModel.screenState.value
                                            val homeReadyNow =
                                                currentState !is moe.rukamori.archivetune.home.HomeScreenState.Loading
                                            coldStartBrandLoaderHandled = true
                                            onboardingViewModel.complete()
                                            val loaderActivated =
                                                brandLoaderController.startOnboardingExit(
                                                    homeReadyNow = homeReadyNow,
                                                    reducedMotion = rootReducedMotion,
                                                )
                                            if (loaderActivated) {
                                                onboardingLaunchTransition.cancel()
                                            } else {
                                                onboardingLaunchTransition.launch(
                                                    reducedMotion = onboardingReducedMotion,
                                                )
                                            }
                                        },
                                    )
                                    // Spotify imports artists and playlists: its sign-in sheet opens over
                                    // the onboarding, which then marks Spotify as connected.
                                    if (showOnboardingSpotify) {
                                        SpotifyOnboardingLogin(
                                            onDismiss = { showOnboardingSpotify = false },
                                            onConnected = {
                                                showOnboardingSpotify = false
                                                vibraOnboarding.onSpotifySignedIn()
                                            },
                                        )
                                    }
                                }
                            }

                            CompositionLocalProvider(LocalVibraSharedBlur provides onboardingModalBackdropBlur) {
                                VibraModalHost(state = onboardingModalHostState)
                            }

                            app.vibra.backup.VibraAutoBackupImportHost(
                                pendingUri = activeOnboardingBackupUri,
                                viewModel = backupRestoreViewModel,
                                modalIdPrefix = "onboarding_backup",
                                onClearPendingUri = {
                                    pendingOnboardingBackupUri = null
                                    pendingBackupRestoreUri = null
                                },
                                onNativeRestoreStarted = { vibraOnboarding.onBackupRestoreStarted() },
                                onNativeRestoreFailed = { vibraOnboarding.onBackupRestoreFailed() },
                                onExternalImportFinished = { success ->
                                    if (success) {
                                        vibraOnboarding.onBackupRestoreStarted()
                                    }
                                },
                            )
                        }
                    }
                    return@VibraTheme
                }

                // ── Vibra shell ───────────────────────────────────────────────────────
                // The legacy scaffold (top app bar, navigation bar/rail and bottom-sheet
                // player) is replaced by the Vibra shell (app.vibra.ui.shell). Engine
                // screens, services, intents and composition locals are unchanged.
                DisposableEffect(navController) {
                    this@MainActivity.navController = navController
                    onDispose {}
                }
                val networkBannerViewModel: NetworkBannerViewModel = hiltViewModel()
                val dockState = app.vibra.ui.dock.rememberVibraDockState()
                val shellController = remember(dockState) { VibraShellController(dock = dockState) }
                DisposableEffect(shellController) {
                    shellControllerRef = shellController
                    onDispose {
                        if (shellControllerRef === shellController) shellControllerRef = null
                    }
                }
                val startDestination =
                    when {
                        intent?.action == ACTION_MUSIC_RECOGNITION -> MusicRecognitionRoute
                        intent?.action == ACTION_LIBRARY -> app.vibra.ui.shell.VibraRoutes.Profile
                        else -> Screens.Home.route
                    }

                // Vibra: resolve the Opzione B Signature Cold-Start gate synchronously on the first
                // shell composition so markInitialRouteResolved() releases SplashExit on Frame 1
                // instead of burning an extra LaunchedEffect recomposition pass.
                if (!coldStartBrandLoaderHandled) {
                    coldStartBrandLoaderHandled = true
                    val launchIntent = pendingIntent ?: intent
                    val launchedIntoOverlayOrDeepLink = isOverlayOrDeepLinkIntent(launchIntent)
                    val onHomeRoute = startDestination == Screens.Home.route
                    if (onHomeRoute && !launchedIntoOverlayOrDeepLink) {
                        brandLoaderController.updateEnvironment(
                            reducedMotion = rootReducedMotion,
                            anchors = homeAnchors,
                        )
                        brandLoaderController.startColdStartGate(
                            homeReadyNow = isColdStartHomeReadyNow(homeViewModel, homeAnchors),
                            reducedMotion = rootReducedMotion,
                        )
                    }
                }

                // Deep links, shared links, voice search, and launcher shortcuts.
                var launchSearchActionHandled by rememberSaveable { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    val initialIntent = pendingIntent ?: intent
                    pendingIntent = null
                    handleIntent(initialIntent, navController)
                    if (initialIntent?.action == ACTION_SEARCH && !launchSearchActionHandled) {
                        launchSearchActionHandled = true
                        initialIntent.action = null
                        shellController.openSearch()
                    }
                }

                val appHazeState = rememberHazeState()
                val modalHostState = rememberVibraModalHostState()
                val modalBackdropBlur = rememberVibraSharedBlurLayer("ModalRoot", minCaptureIntervalMs = 32L)
                LaunchedEffect(modalBackdropBlur, modalHostState, brandLoaderController) {
                    snapshotFlow {
                        modalHostState.isActiveOrAnimating || brandLoaderController.needsBackdropBlur
                    }.distinctUntilChanged().collect { active ->
                        if (!active) modalBackdropBlur.discard()
                    }
                }
                val queueFlight = remember { QueueFlightController() }
                val likedSongIdsState =
                    remember(database, isDatabaseClosed) {
                        if (database.isClosed) {
                            kotlinx.coroutines.flow.emptyFlow()
                        } else {
                            try {
                                // Vibra: Room invalidates on unrelated song updates too. Compare large sets off Main.
                                database.likedSongIds()
                                    .map { it.toHashSet() }
                                    .distinctUntilChanged()
                                    .flowOn(Dispatchers.Default)
                            } catch (e: IllegalStateException) {
                                if (database.isClosed) kotlinx.coroutines.flow.emptyFlow() else throw e
                            }
                        }
                    }.collectAsStateWithLifecycle(initialValue = emptySet())
                // Vibra: observe transition-only downloadStates (not byte progress ticks) so track status rows don't churn at ~1 Hz.
                val downloadsState = downloadUtil.downloadStates.collectAsStateWithLifecycle()
                val trackStatusStore =
                    remember(likedSongIdsState, downloadsState) {
                        app.vibra.ui.components.VibraTrackStatusStore(likedSongIdsState, downloadsState)
                    }

                CompositionLocalProvider(
                    LocalVibraColors provides resolvedVibraColors,
                    LocalVibraHazeState provides appHazeState,
                    LocalVibraRenderMode provides renderMode,
                    LocalVibraBlurTier provides blurTier,
                    LocalRealBlurHardwareAllowed provides realBlurHardwareAllowed,
                    LocalVibraModalHost provides modalHostState,
                    LocalQueueFlight provides queueFlight,
                    app.vibra.ui.shell.LocalVibraHomeAnchors provides homeAnchors,
                    app.vibra.ui.components.LocalVibraTrackStatus provides trackStatusStore,
                    app.vibra.ui.components.LocalMetadataEnrichment provides metadataEnrichmentRegistry,
                    app.vibra.ui.haptics.LocalVibraHapticsEnabled provides enableHapticFeedback,
                    LocalHapticFeedback provides customHaptic,
                    LocalAnimationsDisabled provides disableAnimations,
                    LocalReducedMotion provides rootReducedMotion,
                    LocalAmbientMotion provides (powerSaveLevel == PowerSaveLevel.OFF),
                    LocalDatabase provides database,
                    LocalContentColor provides if (pureBlack) Color.White else contentColorFor(MaterialTheme.colorScheme.surface),
                    LocalPlayerConnection provides playerConnection,
                    app.vibra.domain.playback.LocalPlaybackFacade provides playbackFacade,
                    app.vibra.domain.library.LocalLibraryFacade provides libraryFacade,
                    app.vibra.domain.settings.LocalSettingsRepository provides settingsRepository,
                    LocalDownloadUtil provides downloadUtil,
                    LocalShimmerTheme provides ShimmerTheme,
                    LocalSyncUtils provides syncUtils,
                    moe.rukamori.archivetune.ui.component.LocalBottomSheetPageState provides bottomSheetPageState,
                    moe.rukamori.archivetune.ui.component.LocalMenuState provides menuState,
                ) {
                    val shellReducedMotion = app.vibra.ui.motion.rememberReducedMotion()
                    val splashGateReady = coldStartBrandLoaderHandled
                    SideEffect {
                        brandLoaderController.updateEnvironment(
                            reducedMotion = shellReducedMotion,
                            anchors = homeAnchors,
                        )
                        if (splashGateReady) {
                            markInitialRouteResolved()
                        }
                    }
                    val frameRateMod =
                        if (powerSaveLevel == PowerSaveLevel.OFF && !disableAnimations) {
                            Modifier.preferredFrameRate(FrameRateCategory.High)
                        } else {
                            Modifier
                        }
                    Box(modifier = Modifier.fillMaxSize().then(frameRateMod)) {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        val p = onboardingLaunchTransition.revealProgress.floatValue
                                        if (p < 0.999f) {
                                            val s = app.vibra.ui.onboarding.OnboardingRevealMath.homeScale(p)
                                            scaleX = s
                                            scaleY = s
                                        }
                                    }
                                    .vibraSharedBlurSource(
                                        layer = modalBackdropBlur,
                                        enabled = { modalHostState.isActiveOrAnimating || brandLoaderController.needsBackdropBlur },
                                        frozen = { modalHostState.isAnimatingOut || brandLoaderController.isFlyingOut },
                                    ),
                        ) {
                            MainNavShellHost(
                                navController = navController,
                                connection = playbackFacade,
                                homeViewModel = homeViewModel,
                                shellController = shellController,
                                startDestination = startDestination,
                                disableAnimations = disableAnimations,
                                pureBlack = pureBlack,
                            )

                            BottomSheetMenu(
                                state = LocalMenuState.current,
                            )

                            BottomSheetPage(
                                state = LocalBottomSheetPageState.current,
                            )
                        }

                        NetworkStatusBannerHost(
                            viewModel = networkBannerViewModel,
                            modifier =
                                Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(
                                        top = app.vibra.ui.player.rememberStableStatusBarTopDp() + 8.dp,
                                        start = 16.dp,
                                        end = 16.dp,
                                    )
                                    .zIndex(10f),
                        )

                        CompositionLocalProvider(LocalVibraSharedBlur provides modalBackdropBlur) {
                            VibraModalHost(state = modalHostState)
                            app.vibra.ui.components.VibraBrandLoaderOverlay(controller = brandLoaderController)
                            app.vibra.ui.onboarding.OnboardingLaunchTransitionOverlay(
                                controller = onboardingLaunchTransition,
                            )
                        }

                        var hasIntentBackupFlow by remember { mutableStateOf(false) }
                        if (pendingBackupRestoreUri != null) hasIntentBackupFlow = true
                        if (hasIntentBackupFlow) {
                            val intentBackupRestoreViewModel: BackupRestoreViewModel = hiltViewModel()
                            app.vibra.backup.VibraAutoBackupImportHost(
                                pendingUri = pendingBackupRestoreUri,
                                viewModel = intentBackupRestoreViewModel,
                                modalIdPrefix = "intent_backup",
                                onClearPendingUri = { pendingBackupRestoreUri = null },
                            )
                        }
                    }
                }
            }
            }
        }
        }
        val container =
            StableStatusBarInsetsContainer(this).apply {
                addView(
                    composeView,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
            }
        stableInsetsContainer = container
        setContentView(container)
    }

    /**
     * Isolates [NavHostController.currentBackStackEntryAsState] from [MainActivity]'s root
     * composition so route changes never recompose the app-level CompositionLocalProvider or overlays.
     */
    @Composable
    private fun MainNavShellHost(
        navController: NavHostController,
        connection: app.vibra.domain.playback.PlaybackFacade?,
        homeViewModel: HomeViewModel,
        shellController: VibraShellController,
        startDestination: String,
        disableAnimations: Boolean,
        pureBlack: Boolean,
    ) {
        val navBackStackEntry by navController.currentBackStackEntryAsState()
        val currentRoute = navBackStackEntry?.destination?.route

        // Year in Music is an immersive story: hide the status bar there.
        val isYearInMusicScreen = currentRoute?.startsWith("year_in_music") == true
        LaunchedEffect(isYearInMusicScreen) {
            setYearInMusicStatusBarHidden(isYearInMusicScreen)
        }

        // Engine screens request the search UI through their saved state.
        val openSearchFromRoute =
            navBackStackEntry
                ?.savedStateHandle
                ?.getStateFlow("openSearch", false)
                ?.collectAsStateWithLifecycle()
        LaunchedEffect(openSearchFromRoute?.value) {
            if (openSearchFromRoute?.value == true) {
                navBackStackEntry?.savedStateHandle?.set("openSearch", false)
                shellController.openSearch()
            }
        }

        VibraAppShell(
            navController = navController,
            currentRoute = currentRoute,
            connection = connection,
            homeViewModel = homeViewModel,
            controller = shellController,
            startDestination = startDestination,
            disableAnimations = disableAnimations,
            pureBlack = pureBlack,
            onPlayerStatusBarHiddenChanged = ::setPlayerStatusBarHidden,
        )
    }

    private fun isBackupUri(uri: Uri?): Boolean {
        if (uri == null) return false
        val path = uri.lastPathSegment?.lowercase(Locale.US)
        return path?.endsWith(".backup") == true || uri.toString().lowercase(Locale.US).endsWith(".backup")
    }

    private fun handleIntent(
        intent: Intent?,
        navController: NavHostController,
    ) {
        if (intent == null) return
        // Vibra: fallback dispatch for Quick Picks widget actions if Android 12+ blocked background FGS start.
        val widgetServiceAction = intent.getStringExtra(EXTRA_WIDGET_SERVICE_ACTION)
        if (!widgetServiceAction.isNullOrBlank()) {
            intent.removeExtra(EXTRA_WIDGET_SERVICE_ACTION)
            if (widgetServiceAction in ALLOWED_WIDGET_SERVICE_ACTIONS) {
                runCatching {
                    val serviceIntent =
                        Intent(widgetServiceAction).setClass(this, MusicService::class.java).apply {
                            if (widgetServiceAction == VibraWidgetActionReceiver.SERVICE_ACTION_PLAY_QUICK_PICK) {
                                intent.getStringExtra(VibraWidgetActionReceiver.EXTRA_SONG_ID)?.let {
                                    putExtra(VibraWidgetActionReceiver.EXTRA_SONG_ID, it)
                                }
                                intent.getStringExtra(VibraWidgetActionReceiver.EXTRA_SONG_TITLE)?.let {
                                    putExtra(VibraWidgetActionReceiver.EXTRA_SONG_TITLE, it)
                                }
                                intent.getStringExtra(VibraWidgetActionReceiver.EXTRA_SONG_ARTIST)?.let {
                                    putExtra(VibraWidgetActionReceiver.EXTRA_SONG_ARTIST, it)
                                }
                                intent.getStringExtra(VibraWidgetActionReceiver.EXTRA_SONG_ARTWORK_URL)?.let {
                                    putExtra(VibraWidgetActionReceiver.EXTRA_SONG_ARTWORK_URL, it)
                                }
                                intent.getStringExtra(VibraWidgetActionReceiver.EXTRA_SONG_ALBUM_ID)?.let {
                                    putExtra(VibraWidgetActionReceiver.EXTRA_SONG_ALBUM_ID, it)
                                }
                                intent.getStringExtra(VibraWidgetActionReceiver.EXTRA_SONG_ALBUM_TITLE)?.let {
                                    putExtra(VibraWidgetActionReceiver.EXTRA_SONG_ALBUM_TITLE, it)
                                }
                                if (intent.hasExtra(VibraWidgetActionReceiver.EXTRA_SONG_DURATION_SEC)) {
                                    putExtra(
                                        VibraWidgetActionReceiver.EXTRA_SONG_DURATION_SEC,
                                        intent.getIntExtra(VibraWidgetActionReceiver.EXTRA_SONG_DURATION_SEC, -1),
                                    )
                                }
                                if (intent.hasExtra(VibraWidgetActionReceiver.EXTRA_SONG_EXPLICIT)) {
                                    putExtra(
                                        VibraWidgetActionReceiver.EXTRA_SONG_EXPLICIT,
                                        intent.getBooleanExtra(VibraWidgetActionReceiver.EXTRA_SONG_EXPLICIT, false),
                                    )
                                }
                            }
                        }
                    startService(serviceIntent)
                }.onFailure { reportException(it) }
                shellControllerRef?.openPlayer()
            }
            return
        }
        // Vibra: tapping cover/metadata on a home screen widget opens directly onto the active player.
        if (intent.getBooleanExtra(EXTRA_OPEN_PLAYER, false)) {
            intent.removeExtra(EXTRA_OPEN_PLAYER)
            shellControllerRef?.openPlayer()
            return
        }
        intent.getStringExtra("navigate_to")?.takeIf { it.isNotBlank() }?.let { route ->
            if (isAllowedInternalNavigationRoute(route)) {
                runCatching {
                    navController.navigate(route) {
                        launchSingleTop = true
                    }
                }.onFailure { reportException(it) }
            }
            intent.removeExtra("navigate_to")
            return
        }
        val dataUri = intent.data
        if (isBackupUri(dataUri)) {
            pendingBackupRestoreUri = dataUri
            return
        }
        if (intent.action == ACTION_MUSIC_RECOGNITION) {
            navController.openMusicRecognition(0L)
            return
        }

        if (intent.action == "android.media.action.MEDIA_PLAY_FROM_SEARCH") {
            val query =
                (
                    intent.getStringExtra("query")
                        ?: intent.getStringExtra("android.intent.extra.TITLE")
                        ?: ""
                ).trim()
            if (query.isNotBlank()) {
                pendingVoiceSearchQuery = query
                startMusicServiceSafely()
                playPendingVoiceSearchIfReady()
            }
            return
        }
        if (handleExternalAudioIntent(intent)) {
            return
        }
        handleDeepLinkIntent(intent, navController)
    }

    private fun handleExternalAudioIntent(intent: Intent): Boolean {
        val incomingUris =
            buildList {
                intent.data?.let(::add)
                when (intent.action) {
                    Intent.ACTION_SEND -> {
                        IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let(::add)
                    }

                    Intent.ACTION_SEND_MULTIPLE -> {
                        addAll(
                            IntentCompat
                                .getParcelableArrayListExtra(
                                    intent,
                                    Intent.EXTRA_STREAM,
                                    Uri::class.java,
                                ).orEmpty(),
                        )
                    }
                }
            }.distinct()

        if (incomingUris.isEmpty()) return false

        val fallbackMimeType = intent.type
        val playableUris =
            incomingUris.filter { uri ->
                val mimeType = contentResolver.getType(uri)
                mimeType.isAudioMimeType() || fallbackMimeType.isAudioMimeType() || uri.hasAudioExtension()
            }
        if (playableUris.isEmpty()) return false

        pendingDeepLinkQueue = ListQueue(items = playableUris.map(::toExternalAudioMediaItem))
        startMusicServiceSafely()
        playPendingDeepLinkQueueIfReady()
        return true
    }

    private fun toExternalAudioMediaItem(uri: Uri): MediaItem {
        val mediaId = uri.toString()
        val title = resolveExternalAudioTitle(uri)
        val metadata =
            moe.rukamori.archivetune.models.MediaMetadata(
                id = mediaId,
                title = title,
                artists = emptyList(),
                duration = -1,
            )
        return MediaItem
            .Builder()
            .setMediaId(mediaId)
            .setUri(uri)
            .setTag(metadata)
            .setMediaMetadata(
                androidx.media3.common.MediaMetadata
                    .Builder()
                    .setTitle(title)
                    .setIsPlayable(true)
                    .setMediaType(MEDIA_TYPE_MUSIC)
                    .build(),
            ).build()
    }

    private fun resolveExternalAudioTitle(uri: Uri): String {
        val displayName =
            runCatching {
                contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    val columnIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (columnIndex >= 0 && cursor.moveToFirst()) cursor.getString(columnIndex) else null
                }
            }.getOrNull()
        return displayName
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment
                ?.substringAfterLast('/')
                ?.substringBefore('?')
                ?.trim()
                ?.takeIf { it.isNotBlank() }
            ?: getString(R.string.unknown)
    }

    private fun String?.isAudioMimeType(): Boolean = this?.startsWith("audio/", ignoreCase = true) == true

    private fun Uri.hasAudioExtension(): Boolean {
        val extension = MimeTypeMap.getFileExtensionFromUrl(toString()).orEmpty()
        val normalized = extension.lowercase(Locale.US)
        return normalized in setOf("aac", "flac", "m4a", "mp3", "ogg", "opus", "wav", "webm")
    }

    private fun handleDeepLinkIntent(
        intent: Intent,
        navController: NavHostController,
    ) {
        val rawUri = intent.data ?: intent.extras?.getString(Intent.EXTRA_TEXT)?.firstWebLink()?.toUri() ?: return
        val uri = rawUri.normalizeYouTubeAppUri() ?: return
        if (!uri.isHierarchical) return
        val coroutineScope = lifecycleScope

        val authority = uri.authority?.lowercase()
        if (uri.scheme.equals("archivetune", ignoreCase = true) && authority == "login") {
            navController.navigate(buildLoginRoute(uri.getQueryParameter(LOGIN_URL_ARGUMENT)))
            return
        }

        when (val path = uri.pathSegments.firstOrNull()) {
            "playlist" -> {
                uri.getQueryParameter("list")?.trim()?.takeIf { it.isNotEmpty() }?.let { rawPlaylistId ->
                    // Vibra: strip optional VL prefix from shared playlist links before routing.
                    val playlistId =
                        app.vibra.library.normalizeRemotePlaylistBrowseId(rawPlaylistId).ifBlank { rawPlaylistId }
                    if (playlistId.startsWith("OLAK5uy_")) {
                        coroutineScope.launch {
                            YouTube
                                .albumSongs(playlistId)
                                .onSuccess { songs ->
                                    songs.firstOrNull()?.album?.id?.let { browseId ->
                                        navController.navigateToAlbum(browseId)
                                    }
                                }.onFailure { reportException(it) }
                        }
                    } else {
                        navController.navigate("online_playlist/${Uri.encode(playlistId)}")
                    }
                }
            }

            "browse" -> {
                uri.lastPathSegment?.let { browseId ->
                    navController.navigateToAlbum(browseId)
                }
            }

            "channel", "c" -> {
                uri.lastPathSegment?.let { artistId ->
                    navController.navigateToArtist(artistId)
                }
            }

            else -> {
                val videoId =
                    when {
                        path == "watch" -> uri.getQueryParameter("v")
                        path == "embed" || path == "v" -> uri.pathSegments.getOrNull(1)
                        uri.host.equals("youtu.be", ignoreCase = true) -> path
                        else -> null
                    }?.trim()?.takeIf { it.isNotEmpty() }
                val playlistId =
                    uri.getQueryParameter("list")?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
                        // Vibra: normalize optional VL prefix on watch?list= links too.
                        app.vibra.library.normalizeRemotePlaylistBrowseId(raw).ifBlank { raw }
                    }
                val shouldShufflePlaylist = uri.requestsShuffledPlayback()

                videoId?.let { vid ->
                    if (playlistId != null) {
                        pendingDeepLinkQueue = YouTubeQueue(WatchEndpoint(videoId = vid, playlistId = playlistId))
                        startMusicServiceSafely()
                        playPendingDeepLinkQueueIfReady()
                        return
                    }
                    coroutineScope.launch {
                        val resolvedSong =
                            withContext(Dispatchers.IO) {
                                YouTube.queue(listOf(vid))
                            }.onFailure {
                                reportException(it)
                            }.getOrNull()
                                ?.let { queued -> queued.firstOrNull { it.id == vid } ?: queued.firstOrNull() }

                        pendingDeepLinkQueue =
                            resolvedSong?.let { song -> ListQueue(items = listOf(song.toMediaItem())) }
                                ?: YouTubeQueue(WatchEndpoint(videoId = vid))
                        startMusicServiceSafely()
                        playPendingDeepLinkQueueIfReady()
                    }
                    return
                }

                if (path == "watch" && !playlistId.isNullOrBlank()) {
                    coroutineScope.launch {
                        val result =
                            withContext(Dispatchers.IO) {
                                YouTube.playlist(playlistId)
                            }

                        result
                            .onSuccess { playlistPage ->
                                val endpoint =
                                    when {
                                        shouldShufflePlaylist -> {
                                            playlistPage.playlist.shuffleEndpoint
                                                ?: playlistPage.playlist.playEndpoint
                                        }

                                        else -> {
                                            playlistPage.playlist.playEndpoint
                                                ?: playlistPage.playlist.shuffleEndpoint
                                        }
                                    }

                                endpoint?.let {
                                    pendingDeepLinkQueue = YouTubeQueue.playlist(it)
                                    startMusicServiceSafely()
                                    playPendingDeepLinkQueueIfReady()
                                } ?: navController.navigate("online_playlist/${Uri.encode(playlistId)}")
                            }.onFailure {
                                reportException(it)
                            }
                    }
                }
            }
        }
    }

    private fun isAllowedInternalNavigationRoute(route: String): Boolean =
        route.startsWith("music_recognition/details/")

    private fun String.firstWebLink(): String? =
        split(WhitespaceRegex).firstOrNull { token ->
            token.startsWith("https://", ignoreCase = true) || token.startsWith("http://", ignoreCase = true)
        } ?: trim().takeIf { it.isNotEmpty() }

    private fun Uri.normalizeYouTubeAppUri(): Uri? {
        val isYouTubeAppScheme =
            scheme.equals("vnd.youtube", ignoreCase = true) || scheme.equals("vnd.youtube.launch", ignoreCase = true)
        if (!isYouTubeAppScheme) return this
        val videoId =
            schemeSpecificPart
                ?.removePrefix("//")
                ?.substringBefore('?')
                ?.substringBefore('#')
                ?.substringBefore('/')
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: return null
        val playlistId =
            schemeSpecificPart
                ?.substringAfter('?', "")
                ?.substringBefore('#')
                ?.split('&')
                ?.firstNotNullOfOrNull { param ->
                    val key = param.substringBefore('=')
                    if (key == "list") param.substringAfter('=', "").takeIf { it.isNotBlank() } else null
                }
        return Uri
            .Builder()
            .scheme("https")
            .authority("www.youtube.com")
            .path("watch")
            .appendQueryParameter("v", videoId)
            .apply { if (playlistId != null) appendQueryParameter("list", playlistId) }
            .build()
    }

    private fun android.net.Uri.requestsShuffledPlayback(): Boolean {
        val value = getQueryParameter("shuffle")?.trim()?.lowercase(Locale.US) ?: return false
        return value == "1" || value == "true"
    }

    private fun startMusicServiceSafely() {
        runCatching { startService(Intent(this, moe.rukamori.archivetune.playback.MusicService::class.java)) }
            .onFailure { reportException(it) }
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && !isMusicServiceBound) {
            cancelDeferredMusicServiceBind()
            bindMusicService()
        }
    }

    // Vibra: intercepts window insets & API 30+ inset animations before Compose's WindowInsetsHolder
    // so hiding/showing the status bar for the full player never collapses or snaps top spacing.
    private inner class StableStatusBarInsetsContainer(context: Context) : FrameLayout(context) {
        override fun dispatchApplyWindowInsets(insets: android.view.WindowInsets): android.view.WindowInsets {
            val compat = WindowInsetsCompat.toWindowInsetsCompat(insets, this)
            val adjusted = stabilizeStatusBarInsetsIfNeeded(compat)
            return super.dispatchApplyWindowInsets(adjusted.toWindowInsets() ?: insets)
        }

        @RequiresApi(Build.VERSION_CODES.R)
        override fun dispatchWindowInsetsAnimationPrepare(animation: WindowInsetsAnimation) {
            if ((animation.typeMask and android.view.WindowInsets.Type.statusBars()) != 0) {
                activeStatusBarAnimations.add(animation)
                removeCallbacks(clearPendingStatusBarRestoreRunnable)
            }
            super.dispatchWindowInsetsAnimationPrepare(animation)
        }

        @RequiresApi(Build.VERSION_CODES.R)
        override fun dispatchWindowInsetsAnimationProgress(
            insets: android.view.WindowInsets,
            runningAnimations: MutableList<WindowInsetsAnimation>,
        ): android.view.WindowInsets {
            val compat = WindowInsetsCompat.toWindowInsetsCompat(insets, this)
            val adjusted = stabilizeStatusBarInsetsIfNeeded(compat)
            return super.dispatchWindowInsetsAnimationProgress(
                adjusted.toWindowInsets() ?: insets,
                runningAnimations,
            )
        }

        @RequiresApi(Build.VERSION_CODES.R)
        override fun dispatchWindowInsetsAnimationEnd(animation: WindowInsetsAnimation) {
            super.dispatchWindowInsetsAnimationEnd(animation)
            if (activeStatusBarAnimations.remove(animation) &&
                activeStatusBarAnimations.isEmpty() &&
                pendingStatusBarRestore &&
                !hideStatusBarForPlayer &&
                !hideStatusBarForYearInMusic
            ) {
                removeCallbacks(clearPendingStatusBarRestoreRunnable)
                pendingStatusBarRestore = false
                preserveStatusBarSpacing = false
                ViewCompat.requestApplyInsets(this)
            }
        }
    }

    private fun stabilizeStatusBarInsetsIfNeeded(compat: WindowInsetsCompat): WindowInsetsCompat {
        val visibleStatus = compat.getInsets(WindowInsetsCompat.Type.statusBars())
        val ignoringVisStatus = compat.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.statusBars())
        val isApi30Plus = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        val referenceStatus =
            when {
                visibleStatus.top > 0 && visibleStatus.top >= ignoringVisStatus.top -> visibleStatus
                ignoringVisStatus.top > 0 -> ignoringVisStatus
                !isApi30Plus && lastNonZeroStatusBarInsets.top > 0 -> lastNonZeroStatusBarInsets
                else -> visibleStatus
            }
        if (visibleStatus.top > 0 && visibleStatus.top >= ignoringVisStatus.top) {
            lastNonZeroStatusBarInsets = visibleStatus
        }
        // Keep spacing locked while hidden AND throughout the entire restore animation (never clear
        // during the pre-animation dispatchApplyWindowInsets target pass on API 30+).
        if (!preserveStatusBarSpacing || hideStatusBarForYearInMusic) return compat
        if (referenceStatus.top <= visibleStatus.top) return compat

        // Setting Type.statusBars() alone preserves navigationBars/ime untouched while
        // automatically keeping Type.systemBars() top inset at full status bar height.
        return WindowInsetsCompat.Builder(compat)
            .setInsets(WindowInsetsCompat.Type.statusBars(), referenceStatus)
            .setVisible(WindowInsetsCompat.Type.statusBars(), true)
            .build()
    }

    // Vibra: combine Year in Music and Player hide-status-bar requests so closing one never overrides the other.
    private fun setYearInMusicStatusBarHidden(hidden: Boolean) {
        if (hideStatusBarForYearInMusic == hidden) return
        hideStatusBarForYearInMusic = hidden
        stableInsetsContainer?.removeCallbacks(clearPendingStatusBarRestoreRunnable)
        if (hidden) {
            pendingStatusBarRestore = false
            preserveStatusBarSpacing = false
        } else if (hideStatusBarForPlayer) {
            pendingStatusBarRestore = false
            preserveStatusBarSpacing = true
        }
        updateImmersiveStatusBar()
        stableInsetsContainer?.let(ViewCompat::requestApplyInsets)
    }

    private fun setPlayerStatusBarHidden(hidden: Boolean) {
        if (hideStatusBarForPlayer == hidden) return
        hideStatusBarForPlayer = hidden
        val container = stableInsetsContainer
        container?.removeCallbacks(clearPendingStatusBarRestoreRunnable)
        if (hidden) {
            pendingStatusBarRestore = false
            if (!hideStatusBarForYearInMusic) {
                // Lock spacing BEFORE hiding the bar so neither the player nor the underlying screen ever drops to 0.
                preserveStatusBarSpacing = true
            }
        } else if (preserveStatusBarSpacing && !hideStatusBarForYearInMusic) {
            // Keep spacing locked until dispatchWindowInsetsAnimationEnd finishes restoring the status bar,
            // with a bounded fallback timeout for API < 30, animator_duration_scale = 0, or freeform windows.
            pendingStatusBarRestore = true
            container?.postDelayed(clearPendingStatusBarRestoreRunnable, STATUS_BAR_RESTORE_FALLBACK_MS)
        }
        updateImmersiveStatusBar()
    }

    private fun updateImmersiveStatusBar() {
        val shouldHide = hideStatusBarForYearInMusic || hideStatusBarForPlayer
        setStatusBarsHidden(
            hidden = shouldHide,
            extendIntoCutout = hideStatusBarForYearInMusic,
        )
    }

    private fun setStatusBarsHidden(
        hidden: Boolean,
        extendIntoCutout: Boolean = true,
    ) {
        immersiveStatusBarsHidden = hidden
        val controller = WindowCompat.getInsetsController(window, window.decorView)

        if (hidden) {
            if (extendIntoCutout || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                @Suppress("DEPRECATION")
                window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            } else {
                @Suppress("DEPRECATION")
                window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            }
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.statusBars())
        } else {
            @Suppress("DEPRECATION")
            window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
            controller.show(WindowInsetsCompat.Type.statusBars())
        }
    }

    companion object {
        private const val STATUS_BAR_RESTORE_FALLBACK_MS = 450L
        const val ACTION_SEARCH = "moe.rukamori.archivetune.action.SEARCH"
        const val ACTION_LIBRARY = "moe.rukamori.archivetune.action.LIBRARY"
        const val EXTRA_OPEN_PLAYER = "app.vibra.extra.OPEN_PLAYER"
        const val EXTRA_WIDGET_SERVICE_ACTION = "app.vibra.extra.WIDGET_SERVICE_ACTION"
        // Vibra: allowlist of MusicService actions permitted via EXTRA_WIDGET_SERVICE_ACTION.
        private val ALLOWED_WIDGET_SERVICE_ACTIONS =
            setOf(
                VibraWidgetActionReceiver.SERVICE_ACTION_PLAY_QUICK_PICK,
                VibraWidgetActionReceiver.SERVICE_ACTION_PLAY_QUICK_PICKS_SHUFFLE,
            )
        private val WhitespaceRegex = Regex("\\s+")
    }
}

@Composable
private fun NetworkStatusBannerHost(
    viewModel: NetworkBannerViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.bannerState.collectAsStateWithLifecycle()
    NetworkStatusBanner(state = state, modifier = modifier)
}

val LocalDatabase = staticCompositionLocalOf<MusicDatabase> { error("No database provided") }
val LocalPlayerConnection =
    staticCompositionLocalOf<PlayerConnection?> { error("No PlayerConnection provided") }
val LocalPlayerAwareWindowInsets =
    compositionLocalOf<WindowInsets> { error("No WindowInsets provided") }
val LocalDownloadUtil = staticCompositionLocalOf<DownloadUtil> { error("No DownloadUtil provided") }
val LocalSyncUtils = staticCompositionLocalOf<SyncUtils> { error("No SyncUtils provided") }
