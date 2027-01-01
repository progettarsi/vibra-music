/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3Api::class)

package app.vibra.ui.shell

import android.app.Activity
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.navArgument
import app.vibra.domain.library.currentLibraryFacade
import app.vibra.domain.playback.PlaybackFacade
import app.vibra.domain.settings.rememberVibraSetting
import app.vibra.modules.core.PlayerSkinsEntryPoint
import dagger.hilt.android.EntryPointAccessors
import app.vibra.ui.components.EdgePosition
import app.vibra.ui.components.LocalChromeBlurEnabled
import app.vibra.ui.components.LocalScreenHazeSourceRegistry
import app.vibra.ui.components.LocalVibraBlurStack
import app.vibra.ui.components.LocalVibraHazeState
import app.vibra.ui.components.LocalVibraModalHost
import app.vibra.ui.components.LocalVibraSharedBlur
import app.vibra.ui.components.MarqueeScroll
import app.vibra.ui.components.ScreenHazeSourceRegistry
import app.vibra.ui.components.VibraBlurRegion
import app.vibra.ui.components.VibraBlurStackContext
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.VibraEdgeFade
import app.vibra.ui.components.VibraRenderMode
import app.vibra.ui.components.rememberRealBlurEnabled
import app.vibra.ui.components.rememberVibraRenderMode
import app.vibra.ui.components.rememberVibraSharedBlurLayer
import app.vibra.ui.components.vibraSharedBlurSource
import app.vibra.ui.dock.DockLeading
import app.vibra.ui.dock.DockMode
import app.vibra.ui.dock.VibraDock
import app.vibra.ui.dock.VibraDockState
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.LiquidSheetState
import app.vibra.ui.motion.LiquidSpeed
import app.vibra.ui.motion.LocalPlaybackSpin
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.VibraNavTransitions
import app.vibra.ui.motion.rememberLiquidSheetState
import app.vibra.ui.motion.rememberPlaybackSpin
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.motion.rememberScreenCorners
import app.vibra.ui.player.MiniNowPlaying
import app.vibra.ui.player.PlayerSystemBarState
import app.vibra.ui.player.LocalPlayerStyleSpec
import app.vibra.ui.player.PlayerStyleSpec
import app.vibra.ui.player.VibraPlayerSheet
import app.vibra.ui.player.collectMiniNowPlaying
import app.vibra.ui.profile.VibraProfileScreen
import app.vibra.ui.theme.LocalVibraLayoutMetrics
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme
import app.vibra.ui.theme.VibraWidthClass
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.constants.AppBarHeight
import moe.rukamori.archivetune.constants.EnableMochyPlayerModsKey
import moe.rukamori.archivetune.constants.HomeStyle
import moe.rukamori.archivetune.constants.EnableMochyPlayerModsKey
import moe.rukamori.archivetune.constants.HomeStyleKey
import moe.rukamori.archivetune.constants.PlayerStyle
import moe.rukamori.archivetune.constants.PlayerStyleKey
import moe.rukamori.archivetune.constants.HidePlayerStatusBarKey
import moe.rukamori.archivetune.constants.PauseSearchHistoryKey
import moe.rukamori.archivetune.musicrecognition.MusicRecognitionDetailsRoute
import moe.rukamori.archivetune.musicrecognition.MusicRecognitionRoute
import moe.rukamori.archivetune.ui.screens.LOGIN_ROUTE
import moe.rukamori.archivetune.ui.screens.navigationBuilder
import moe.rukamori.archivetune.ui.screens.search.onlineSearchResultRoute
import androidx.lifecycle.viewModelScope
import moe.rukamori.archivetune.ui.utils.appBarScrollBehavior
import moe.rukamori.archivetune.ui.utils.navigateToAlbum
import moe.rukamori.archivetune.ui.utils.navigateToArtist
import moe.rukamori.archivetune.viewmodels.HomeViewModel

/** Routes added by Vibra on top of the engine's navigation graph. */
object VibraRoutes {
    const val Profile = "vibra_profile"
    const val Stats = "vibra_stats"
    const val MoodPattern = "vibra_mood/{moodId}"

    fun mood(moodId: String): String = "vibra_mood/${android.net.Uri.encode(moodId)}"
}

/**
 * Hoistable requests the hosting activity can make (deep links / shortcuts).
 */
class VibraShellController(
    internal val dock: VibraDockState = VibraDockState(),
) {
    private val _openPlayerSignal = kotlinx.coroutines.flow.MutableStateFlow(0L)
    internal val openPlayerSignal: kotlinx.coroutines.flow.StateFlow<Long> = _openPlayerSignal

    /** Opens the dock search, e.g. for the "Search" launcher shortcut. */
    fun openSearch(initialQuery: String = "") = dock.openSearch(initialQuery)

    /** Expands the active full player sheet, e.g. when tapping a VIBRA home screen widget. */
    fun openPlayer() {
        _openPlayerSignal.value += 1L
    }
}

/**
 * The Vibra application frame.
 *
 *   ┌─────────────────────────────┐
 *   │  NavHost (engine + Vibra    │  ← every screen, edge-to-edge
 *   │  screens)                   │
 *   │                             │
 *   │  search overlay (on demand) │  ← rises behind the dock while searching
 *   │                             │
 *   │  ( ☺ )( ✿ mini-player )( 🔍 )│  ← floating liquid dock
 *   └─────────────────────────────┘
 *     full player: grows out of the mini-player pill and covers everything.
 *
 * The shell owns no playback state: everything flows from [connection].
 */
/** Plain holder for bounds read only inside pointerInput (never invalidates composition). */
private class BoundsHolder {
    var rect: Rect? = null
}

@Composable
fun VibraAppShell(
    navController: NavHostController,
    currentRoute: String?,
    connection: PlaybackFacade?,
    homeViewModel: HomeViewModel,
    controller: VibraShellController,
    startDestination: String,
    disableAnimations: Boolean,
    pureBlack: Boolean,
    modifier: Modifier = Modifier,
    onPlayerStatusBarHiddenChanged: (Boolean) -> Unit = {},
) {
    val liveSearch: moe.rukamori.archivetune.viewmodels.OnlineSearchSuggestionViewModel = androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel()
    val dock = controller.dock
    val playerSheet = rememberLiquidSheetState()
    val playerSystemBars = remember { PlayerSystemBarState() }
    // Kept as State holders without `by` delegation so updates in onPlaced never recompose the shell.
    val miniPlayerBounds = remember { mutableStateOf<Rect?>(null) }
    val miniTitleScroll = remember { MarqueeScroll() }
    // Every page goes back the way it came: into the element it was opened from, or to
    // the right (see PageMotion). Taps on the player or the search overlay never count.
    val pageMotion = remember { PageMotion() }
    DisposableEffect(pageMotion) { onDispose { pageMotion.disposeExpansion() } }
    val reducedMotion = rememberReducedMotion()
    val screenCorners = rememberScreenCorners().pixels(LocalDensity.current)
    val view = LocalView.current
    val containerSize = LocalWindowInfo.current.containerSize
    val maxOriginCornerPx = with(LocalDensity.current) { MaxOriginCorner.toPx() }
    SideEffect {
        pageMotion.ownerView = view
        pageMotion.window = containerSize
        pageMotion.maxOriginCornerPx = maxOriginCornerPx
    }
    val leadingButtonBounds = remember { BoundsHolder() }
    val searchButtonBounds = remember { BoundsHolder() }
    // The profile picture flies between the profile page and the dock button (AvatarFlight).
    val avatarFlight = remember { AvatarFlight() }
    val moodFlight = remember { MoodFlightController() }
    val statsFlight = remember { StatsFlightController() }
    val animationsEnabled = !disableAnimations && !reducedMotion
    SideEffect {
        pageMotion.statsFlight = statsFlight
        pageMotion.moodFlight = moodFlight
        statsFlight.morphEnabled = animationsEnabled
        if (!animationsEnabled) {
            statsFlight.cancelFlight()
        }
        statsFlight.onWindowSizeChanged(containerSize)
    }
    val shellOffset = remember { mutableStateOf(Offset.Zero) }
    val route = currentRoute
    val library = currentLibraryFacade()
    val pauseSearchHistory by rememberVibraSetting(PauseSearchHistoryKey, defaultValue = false)
    val isSettingsRoute = route == SettingsRoute || route?.startsWith("$SettingsRoute/") == true
    val playlistArg =
        if (route?.startsWith("auto_playlist/") == true) {
            navController.currentBackStackEntry?.arguments?.getString("playlist")
        } else {
            null
        }
    val isCompactDockRoute = isSettingsRoute || isLibrarySubScreenRoute(route, playlistArg)
    @Suppress("StateFlowValueCalledInComposition")
    val hasActiveMedia by
        remember(connection) {
            connection?.mediaMetadata?.map { it != null }?.distinctUntilChanged() ?: flowOf(false)
        }.collectAsStateWithLifecycle(initialValue = connection?.mediaMetadata?.value != null)
    // Screens that own the whole display hide the dock; Settings and Library sub-screens
    // hide it when idle and reduce it to the standalone expanded mini-player pill while
    // media is active (avoiding duplicate Search buttons and recursive Profile navigation).
    val isFullScreenRoute = route != null && (route in FullScreenRoutes || route.startsWith(LoginRoutePrefix))
    val dockVisible =
        !isFullScreenRoute &&
            (!isCompactDockRoute || hasActiveMedia || dock.mode == DockMode.Search)
    val miniPlayerOnly = isCompactDockRoute && dock.mode != DockMode.Search
    val shellContext = LocalContext.current.applicationContext
    val playerSkinRegistry =
        remember(shellContext) {
            EntryPointAccessors
                .fromApplication(shellContext, PlayerSkinsEntryPoint::class.java)
                .playerSkinRegistry()
        }
    val mochyPlayerModsEnabled by rememberVibraSetting(EnableMochyPlayerModsKey, defaultValue = false)
    val playerStyleName by rememberVibraSetting(PlayerStyleKey, defaultValue = PlayerStyle.VIBRA.name)
    LaunchedEffect(mochyPlayerModsEnabled, playerStyleName, playerSkinRegistry) {
        playerSkinRegistry.setBetaEnabled(mochyPlayerModsEnabled)
        if (mochyPlayerModsEnabled && playerStyleName.startsWith(PlayerStyleSpec.MOCHY_PREFIX)) {
            playerSkinRegistry.ensureHydrated()
        }
    }
    val externalPlayerSkins by playerSkinRegistry.skins.collectAsStateWithLifecycle()
    val effectiveExternalSkins = if (mochyPlayerModsEnabled) externalPlayerSkins else emptyList()
    val playerStyleSpec =
        remember(playerStyleName, effectiveExternalSkins) {
            PlayerStyleSpec.fromStoredSelection(playerStyleName, effectiveExternalSkins)
        }
    val spinActive by remember(dockVisible, playerSheet, playerStyleSpec) {
        derivedStateOf {
            (!playerStyleSpec.isCircularMiniPlayer && dockVisible) ||
                (playerStyleSpec.usesPlaybackSpin && playerSheet.isOpenOrOpening)
        }
    }
    val spin = rememberPlaybackSpin(if (spinActive) connection?.isPlaying else null)

    // Content insets = system bars + (top) the engine's app-bar slot + (bottom) the dock
    // and its margins, so lists never end under the dock.
    val contentInsets =
        WindowInsets.systemBars
            .add(
                WindowInsets(
                    top = AppBarHeight,
                    bottom = if (dockVisible) VibraDimens.DockHeight + VibraDimens.DockBottomMargin + 16.dp else 0.dp,
                ),
            )

    SystemBarsForPlayer(
        sheet = playerSheet,
        playerBars = playerSystemBars,
        hasPlayer = connection != null && hasActiveMedia,
        onStatusBarHiddenChanged = onPlayerStatusBarHiddenChanged,
    )

    val openPlayerSignal by controller.openPlayerSignal.collectAsStateWithLifecycle()
    var lastHandledOpenPlayerSignal by remember { androidx.compose.runtime.mutableLongStateOf(0L) }
    LaunchedEffect(openPlayerSignal, hasActiveMedia) {
        if (openPlayerSignal > lastHandledOpenPlayerSignal && hasActiveMedia) {
            lastHandledOpenPlayerSignal = openPlayerSignal
            if (dock.mode == DockMode.Search) dock.closeSearch()
            playerSheet.expand()
        }
    }

    // Folding the search away on navigation (back closes it from inside the overlay).
    LaunchedEffect(route) { if (dock.mode == DockMode.Search && route?.startsWith("search/") == true) dock.closeSearch() }

    val searchUrlActions =
        app.vibra.ui.navigation.rememberVibraItemActions(
            navController = navController,
            scope = liveSearch.viewModelScope,
        )
    val submitSearch: (String) -> Unit = { raw ->
        liveSearch.cancel()
        val query = app.vibra.search.normalizeSearchWhitespace(raw)
        if (query.isNotEmpty()) {
            val urlTarget = app.vibra.search.parseSearchUrl(query)
            val handledUrl =
                when (urlTarget) {
                    is app.vibra.search.SearchUrlTarget.Video -> {
                        if (connection != null) {
                            searchUrlActions.playWatchEndpoint(
                                moe.rukamori.archivetune.innertube.models.WatchEndpoint(
                                    videoId = urlTarget.videoId,
                                    playlistId = urlTarget.playlistId,
                                ),
                            )
                            playerSheet.collapse()
                            true
                        } else {
                            false
                        }
                    }

                    is app.vibra.search.SearchUrlTarget.Playlist -> {
                        if (urlTarget.playlistId.startsWith("OLAK5uy_")) {
                            liveSearch.viewModelScope.launch {
                                val albumBrowseId =
                                    withContext(Dispatchers.IO) {
                                        moe.rukamori.archivetune.innertube.YouTube
                                            .albumSongs(urlTarget.playlistId)
                                            .getOrNull()
                                            ?.firstOrNull()
                                            ?.album
                                            ?.id
                                    }
                                if (!albumBrowseId.isNullOrBlank()) {
                                    navController.navigateToAlbum(albumBrowseId)
                                } else {
                                    navController.navigate("online_playlist/${android.net.Uri.encode(urlTarget.playlistId)}")
                                }
                            }
                        } else {
                            navController.navigate("online_playlist/${android.net.Uri.encode(urlTarget.playlistId)}")
                        }
                        playerSheet.collapse()
                        true
                    }

                    is app.vibra.search.SearchUrlTarget.Browse -> {
                        searchUrlActions.openBrowseEndpoint(urlTarget.browseId)
                        playerSheet.collapse()
                        true
                    }

                    is app.vibra.search.SearchUrlTarget.Channel -> {
                        navController.navigateToArtist(urlTarget.channelId)
                        playerSheet.collapse()
                        true
                    }

                    null -> false
                }
            if (handledUrl) {
                dock.closeSearch()
            } else {
                if (!pauseSearchHistory) library.recordSearchQuery(query)
                playerSheet.collapse()
                dock.submitSearch(query)
            }
        }
    }

    val appHazeState = LocalVibraHazeState.current
    val modalHost = LocalVibraModalHost.current
    val searchFeedHaze = rememberHazeState()
    val appSharedBlur = rememberVibraSharedBlurLayer("AppShell", region = VibraBlurRegion.BottomStrip(220.dp), minCaptureIntervalMs = 32L)
    val searchBackdropBlur = rememberVibraSharedBlurLayer("SearchBackdrop")
    val searchFeedSharedBlur = rememberVibraSharedBlurLayer("SearchFeed", minCaptureIntervalMs = 32L)
    LaunchedEffect(dock.mode) {
        if (dock.mode != DockMode.Search) {
            liveSearch.cancel()
            searchBackdropBlur.discard()
            searchFeedSharedBlur.discard()
        }
    }
    val screenHazeRegistry = remember { ScreenHazeSourceRegistry() }
    val queueFlight = LocalQueueFlight.current
    // Keep scroll-fade and background chrome blur alive throughout the player open/close transition;
    // only pause background GPU blur once the full player completely occludes the screen.
    // (VibraPlayerSheet provides its own LocalChromeBlurEnabled = true while open.)
    val chromeBlurEnabled by remember(playerSheet) {
        derivedStateOf { !(playerSheet.isExpanded && playerSheet.progress >= 0.999f) }
    }
    // Dock alpha reaches 0f at progress >= 0.5f; detach Dock & Bottom EdgeFade GPU blurs once invisible.
    val dockChromeBlurEnabled by remember(playerSheet) {
        derivedStateOf { chromeBlurEnabled && playerSheet.progress < 0.52f }
    }

    val glassToast = remember { app.vibra.ui.components.VibraGlassToastController() }
    val shellHaptics = app.vibra.ui.haptics.rememberVibraHaptics()
    val bottomScrimOverlayHost = remember { BottomScrimOverlayHost() }

    val hasBottomOverlay by remember(bottomScrimOverlayHost, isFullScreenRoute, dock, route) {
        derivedStateOf {
            !isFullScreenRoute &&
                dock.mode != DockMode.Search &&
                bottomScrimOverlayHost.entries.any { entry ->
                    entry.pageFlight != null || entry.route == route
                }
        }
    }

    ProvideReactiveShellLocals(
        homeViewModel = homeViewModel,
        connection = connection,
    ) {
    CompositionLocalProvider(
        LocalPlaybackSpin provides if (playerStyleSpec.usesPlaybackSpin) spin else null,
        LocalPlayerStyleSpec provides playerStyleSpec,
        LocalAvatarFlight provides avatarFlight,
        LocalMoodFlight provides moodFlight,
        LocalStatsFlight provides statsFlight,
        LocalChromeBlurEnabled provides chromeBlurEnabled,
        LocalScreenHazeSourceRegistry provides screenHazeRegistry,
        app.vibra.ui.dock.LocalVibraDockState provides dock,
        app.vibra.ui.components.LocalVibraToastHost provides glassToast,
        app.vibra.ui.haptics.LocalVibraHaptics provides shellHaptics,
        LocalBottomScrimOverlayHost provides bottomScrimOverlayHost,
    ) {
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .onPlaced {
                    val pos = it.positionInWindow()
                    if (shellOffset.value != pos) shellOffset.value = pos
                }.background(VibraTheme.colors.back),
    ) {
        // ── Content (single-pass shared RenderNode blur source for Dock & Bottom EdgeFade) ──
        // Fallback Haze source stays strictly above screen Layer 1 (zIndex = 1.5f) and disabled
        // on API 31+ where VibraSharedBlurLayer handles every foreground glass consumer in 1 pass.
        val shellHazeMod =
            if (appHazeState != null && screenHazeRegistry.activeCount == 0 && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                Modifier.hazeSource(state = appHazeState, zIndex = 1.5f)
            } else {
                Modifier
            }
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .vibraSharedBlurSource(
                        layer = searchBackdropBlur,
                        enabled = { dock.mode == DockMode.Search },
                        frozen = { true },
                    )
                    .vibraSharedBlurSource(
                        layer = appSharedBlur,
                        enabled = { (dockVisible || hasBottomOverlay) && dockChromeBlurEnabled && dock.mode != DockMode.Search },
                        frozen = { modalHost?.isActiveOrAnimating == true || playerSheet.isOpenOrOpening },
                    )
                    .then(shellHazeMod),
        ) {
            CompositionLocalProvider(
                LocalPlayerAwareWindowInsets provides contentInsets,
                LocalPageMotion provides pageMotion,
                LocalShellOffset provides { shellOffset.value },
                LocalVibraSharedBlur provides null,
            ) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .then(
                                if (!chromeBlurEnabled || dock.mode == DockMode.Search) {
                                    Modifier.clearAndSetSemantics { hideFromAccessibility() }
                                } else {
                                    Modifier
                                },
                            )
                            .graphicsLayer {
                                val p = playerSheet.progress
                                if (p >= 0.999f) {
                                    // Player is 100% opaque full screen: skip drawing background pages.
                                    alpha = 0f
                                    return@graphicsLayer
                                }
                                alpha = 1f
                                val scale = VibraNavTransitions.overlayUnderScale(p, reducedMotion)
                                if (scale < 0.9999f) {
                                    transformOrigin = TransformOrigin.Center
                                    scaleX = scale
                                    scaleY = scale
                                    shape = RoundedRectClip(Rect(Offset.Zero, size), screenCorners)
                                    clip = true
                                }
                            },
                ) {
                    VibraNavHost(
                        navController = navController,
                        homeViewModel = homeViewModel,
                        startDestination = startDestination,
                        pageMotion = pageMotion.takeUnless { disableAnimations || reducedMotion },
                    )
                }
            }
        }

        // The flight belongs to the page and stays below search, the dock and the player.
        app.vibra.ui.motion.ExpansionOverlay(pageMotion.expansion, offset = { shellOffset.value })

        // ── Profile <-> Stats 3-card spatial morph (0-Lookahead graphicsLayer above pages, below dock) ─
        StatsFlightOverlay(
            controller = statsFlight,
            shellOffset = { shellOffset.value },
        )

        // ── Search overlay: clean Noir darkening scrim (0 full-screen blur pass; foreground
        //    chips, edge fades & Dock share ONE downscaled blurred pass over searchFeedSharedBlur) ──
        AnimatedVisibility(
            visible = dock.mode == DockMode.Search,
            enter = fadeIn(VibraMotion.dockSearch()) + slideInVertically(VibraMotion.dockSearch()) { it / 28 },
            exit = fadeOut(VibraMotion.dockSearch()) + slideOutVertically(VibraMotion.dockSearch()) { it / 32 },
            modifier = Modifier.fillMaxSize(),
        ) {
            val imeVisible = WindowInsets.isImeVisible
            val keyboard = LocalSoftwareKeyboardController.current
            BackHandler(enabled = dock.mode == DockMode.Search) {
                if (imeVisible) {
                    keyboard?.hide()
                } else {
                    dock.closeSearch()
                }
            }
            val renderMode = rememberVibraRenderMode()
            val searchBackColor = VibraTheme.colors.back
            val searchScrimColor = Color.Black.copy(alpha = 0.84f)
            val searchBackdropMod =
                if (renderMode == VibraRenderMode.LITE) {
                    // LITE mode: opaque Noir backdrop with a subtle static vertical ambient wash
                    // (zero GPU blur, zero sharp Home ghosting behind Search).
                    val topAmbient =
                        if (searchBackColor == Color.Black) Color(0xFF0A0A0E) else Color(0xFF13131A)
                    val searchAmbientBrush =
                        remember(searchBackColor, topAmbient) {
                            androidx.compose.ui.graphics.Brush.verticalGradient(
                                0.00f to topAmbient,
                                0.36f to searchBackColor,
                                1.00f to searchBackColor,
                            )
                        }
                    Modifier.background(searchAmbientBrush)
                } else {
                    Modifier.background(searchScrimColor)
                }
            Box(
                Modifier
                    .fillMaxSize()
                    .then(searchBackdropMod),
            ) {
                app.vibra.ui.components.ProvideVibraBlurStack(
                    addedBlur = 0.dp,
                    addedTint = if (renderMode == VibraRenderMode.LITE) Color.Transparent else searchScrimColor,
                    backgroundColor = searchBackColor,
                ) {
                    app.vibra.ui.search.VibraSearchLayer(
                        dock = dock,
                        navController = navController,
                        onSubmitQuery = submitSearch,
                        onDismiss = dock::closeSearch,
                        bottomDockPadding = VibraDimens.DockHeight + VibraDimens.DockBottomMargin,
                        isActive = dock.mode == DockMode.Search,
                        isTransitioning = { transition.isRunning },
                        searchFeedHaze = searchFeedHaze,
                        searchBackdropBlur = searchBackdropBlur,
                        searchFeedSharedBlur = searchFeedSharedBlur,
                        suggestionViewModel = liveSearch,
                    )
                }
            }
        }

        // ── Bottom edge fade (pure backColor gradient, zero blur behind Dock) ────────
        // Home uses a taller reach (+64 dp) over pure black on Mobile VIBRA so scrolling tracklists
        // clear completely behind the floating Dock; other screens keep a tighter +44 dp reach so
        // floating Library/Profile chips above the Dock stay bright and unobstructed.
        AnimatedVisibility(
            visible = (dockVisible || hasBottomOverlay) && dock.mode != DockMode.Search,
            enter = fadeIn(Liquid.effects()),
            exit = fadeOut(Liquid.effects()),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            val navBarHeight = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            val isHomeRoute = route == null || route == moe.rukamori.archivetune.ui.screens.Screens.Home.route
            val homeStyleName by rememberVibraSetting(HomeStyleKey, defaultValue = HomeStyle.VIBRA.name)
            val widthClass = LocalVibraLayoutMetrics.current.widthClass
            val isMobileVibraHome =
                isHomeRoute &&
                    homeStyleName == HomeStyle.VIBRA.name &&
                    widthClass != VibraWidthClass.EXPANDED
            val isClassicHome = isHomeRoute && homeStyleName == HomeStyle.CLASSIC.name
            val extraReach =
                when {
                    isClassicHome -> 80.dp
                    isHomeRoute -> 64.dp
                    else -> 104.dp
                }
            val edgeHeight = navBarHeight + VibraDimens.DockBottomMargin + VibraDimens.DockHeight + extraReach
            VibraEdgeFade(
                edge = EdgePosition.Bottom,
                height = edgeHeight,
                backColor = if (isMobileVibraHome) Color.Black else VibraTheme.colors.back,
                bottomScrimAlphaScale = 1f,
            )
        }

        // ── Floating screen overlay rendered ABOVE the bottom scrim and BELOW the Dock ──
        // Isolated in a dedicated leaf composable so playerSheet.isOpenOrOpening and overlay
        // z-ordering updates never recompose VibraAppShell's root.
        if (hasBottomOverlay) {
            BottomScrimOverlaysHost(
                host = bottomScrimOverlayHost,
                navController = navController,
                route = route,
                playerSheet = playerSheet,
                contentInsets = contentInsets,
                appHazeState = appHazeState,
                appSharedBlur = appSharedBlur,
                chromeBlurEnabled = chromeBlurEnabled,
                dockChromeBlurEnabled = dockChromeBlurEnabled,
                screenCorners = screenCorners,
                reducedMotion = reducedMotion,
                disableAnimations = disableAnimations,
            )
        }

        // ── Dock (standalone 32 dp glass blur over pure backColor bottom gradient) ────
        // Keep horizontal & bottom margins inside AnimatedVisibility content (plus top shadow bleed)
        // so fadeIn/fadeOut offscreen layers never clip the Dock pills' Level2 outer shadows.
        AnimatedVisibility(
            visible = dockVisible,
            enter = slideInVertically(Liquid.spatial()) { it * 2 } + fadeIn(Liquid.effects()),
            exit = slideOutVertically(Liquid.spatial()) { it * 2 } + fadeOut(Liquid.effects()),
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)),
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(
                            start = VibraDimens.Gutter,
                            end = VibraDimens.Gutter,
                            top = 36.dp,
                            bottom = VibraDimens.DockBottomMargin,
                        ),
            ) {
            val dockHaze = if (dock.mode == DockMode.Search) searchFeedHaze else appHazeState
            val dockSharedBlur = if (dock.mode == DockMode.Search) searchFeedSharedBlur else appSharedBlur
            val dockBackColor = VibraTheme.colors.back
            val dockBlurStack =
                remember(dockBackColor) {
                    VibraBlurStackContext(
                        accumulatedBlur = 0.dp,
                        backgroundColor = dockBackColor,
                    )
                }
            val homeAnchors = LocalVibraHomeAnchors.current
            CompositionLocalProvider(
                LocalVibraHazeState provides dockHaze,
                LocalVibraSharedBlur provides dockSharedBlur,
                LocalVibraBlurStack provides dockBlurStack,
                LocalChromeBlurEnabled provides dockChromeBlurEnabled,
            ) {
                VibraDockHost(
                    dock = dock,
                    connection = connection,
                    homeViewModel = homeViewModel,
                    route = route,
                    miniPlayerOnly = miniPlayerOnly,
                    playerSheet = playerSheet,
                    navController = navController,
                    onSearch = submitSearch,
                    onMiniPlayerBounds = { rect ->
                        if (miniPlayerBounds.value != rect) miniPlayerBounds.value = rect
                        homeAnchors?.updateDockMiniPlayer(rect)
                        playerSheet.dragRangePx = rect.top.coerceAtLeast(1f)
                    },
                    onLeadingButtonBounds = { rect -> leadingButtonBounds.rect = rect },
                    onPrepareProfileOrigin = { pageMotion.prepareDockAvatarOrigin(leadingButtonBounds.rect) },
                    onSearchButtonBounds = { rect -> searchButtonBounds.rect = rect },
                    miniTitleScroll = miniTitleScroll,
                )
            }
            }
        }

        // ── Reusable Dark Glass feedback toast pill cleanly above the floating dock & player ──
        val playerToastOverlay = playerSheet.isOpenOrOpening
        CompositionLocalProvider(
            LocalVibraHazeState provides if (playerToastOverlay) null else appHazeState,
            LocalVibraSharedBlur provides if (playerToastOverlay) null else appSharedBlur,
            LocalChromeBlurEnabled provides if (playerToastOverlay) false else dockChromeBlurEnabled,
        ) {
            app.vibra.ui.components.VibraGlassToastHost(
                controller = glassToast,
                dockVisible = dockVisible,
                playerExpanded = playerToastOverlay,
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .zIndex(3.0f),
            )
        }

        // ── Add-to-Queue cover flight (above pages & dock, below full player) ─────────
        if (queueFlight != null) {
            val density = LocalDensity.current
            val insetPx = with(density) { app.vibra.ui.dock.MiniPlayerGeometry.CookieInset.toPx() }
            val sizePx = with(density) { app.vibra.ui.dock.MiniPlayerGeometry.CookieSize.toPx() }
            QueueFlightOverlay(
                controller = queueFlight,
                miniPlayerCoverBounds = {
                    miniPlayerBounds.value?.let { pill ->
                        app.vibra.ui.dock.MiniPlayerGeometry.cookieIn(pill, insetPx, sizePx)
                    }
                },
                shellOffset = { shellOffset.value },
            )
        }

        // ── Mood entry & return flight (0-Lookahead graphicsLayer above pages/dock, below player) ─
        MoodFlightOverlay(
            controller = moodFlight,
            searchButtonBounds = {
                if (dockVisible && dock.mode != DockMode.Search) searchButtonBounds.rect else null
            },
            shellOffset = { shellOffset.value },
        )

        // ── Profile picture in flight (above pages and dock, below the player) ───────────
        AvatarFlightOverlay(flight = avatarFlight, shellOffset = { shellOffset.value })

        // ── Full player (zIndex = 2f; captured automatically by MainActivity's modalBackdropBlur) ─
        if (connection != null) {
            val playerHazeMod =
                if (appHazeState != null && Build.VERSION.SDK_INT < Build.VERSION_CODES.S && modalHost?.isActiveOrAnimating == true && playerSheet.isOpenOrOpening) {
                    Modifier.hazeSource(state = appHazeState, zIndex = 2f)
                } else {
                    Modifier
                }
            VibraPlayerSheet(
                sheet = playerSheet,
                collapsedBounds = { miniPlayerBounds.value },
                miniTitleScroll = miniTitleScroll,
                connection = connection,
                navController = navController,
                modifier = Modifier.zIndex(2f).then(playerHazeMod),
                systemBars = playerSystemBars,
            )
        }

        // ── Update ready, when Android needs a tap to install it (see VibraUpdates) ─────
        VibraUpdatePrompt()
    }
    }
    }
}

/**
 * Dedicated leaf composable hosting shell-level bottom-scrim overlays (e.g. Profile/Library,
 * Downloads, and History filter chips) so `playerSheet.isOpenOrOpening`, `currentEntryId`,
 * and reactive `PageFlight.isTopOverlay()` z-ordering never recompose [VibraAppShell] itself.
 */
@Composable
private fun BottomScrimOverlaysHost(
    host: BottomScrimOverlayHost,
    navController: NavHostController,
    route: String?,
    playerSheet: LiquidSheetState,
    contentInsets: WindowInsets,
    appHazeState: dev.chrisbanes.haze.HazeState?,
    appSharedBlur: app.vibra.ui.components.VibraSharedBlurLayer,
    chromeBlurEnabled: Boolean,
    dockChromeBlurEnabled: Boolean,
    screenCorners: app.vibra.ui.theme.WindowCornerPixels,
    reducedMotion: Boolean,
    disableAnimations: Boolean,
) {
    val currentEntryId by
        remember(navController) {
            navController.currentBackStackEntryFlow
                .map { it.id }
                .distinctUntilChanged()
        }.collectAsStateWithLifecycle(initialValue = navController.currentBackStackEntry?.id)
    val activeBottomOverlays =
        host.entries.filter { entry ->
            entry.pageFlight != null || entry.route == route
        }
    if (activeBottomOverlays.isEmpty()) return

    val overlayBackColor = VibraTheme.colors.back
    val overlayBlurStack =
        remember(overlayBackColor) {
            VibraBlurStackContext(
                accumulatedBlur = 0.dp,
                backgroundColor = overlayBackColor,
            )
        }
    val playerBlocking = playerSheet.isOpenOrOpening
    CompositionLocalProvider(
        LocalPlayerAwareWindowInsets provides contentInsets,
        LocalVibraHazeState provides appHazeState,
        LocalVibraSharedBlur provides appSharedBlur,
        LocalVibraBlurStack provides overlayBlurStack,
        LocalChromeBlurEnabled provides dockChromeBlurEnabled,
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .then(if (!chromeBlurEnabled) Modifier.clearAndSetSemantics {} else Modifier)
                    .graphicsLayer {
                        val p = playerSheet.progress
                        if (p >= 0.999f) {
                            alpha = 0f
                            return@graphicsLayer
                        }
                        alpha = (1f - p * 2f).coerceIn(0f, 1f)
                        val scale = VibraNavTransitions.overlayUnderScale(p, reducedMotion)
                        if (scale < 0.9999f) {
                            transformOrigin = TransformOrigin.Center
                            scaleX = scale
                            scaleY = scale
                            shape = RoundedRectClip(Rect(Offset.Zero, size), screenCorners)
                            clip = true
                        }
                    },
        ) {
            activeBottomOverlays.forEach { entry ->
                androidx.compose.runtime.key(entry.key) {
                    val flight = entry.pageFlight
                    val interactive =
                        isBottomOverlayEntryActive(
                            entry = entry,
                            currentRoute = route,
                            currentEntryId = currentEntryId,
                        ) && !playerBlocking
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .zIndex(if (flight?.isTopOverlay() != false) 1f else 0f)
                                .then(if (!interactive) Modifier.clearAndSetSemantics {} else Modifier)
                                .graphicsLayer {
                                    if (flight != null && !disableAnimations) {
                                        with(flight) {
                                            applyContainerPose(
                                                screenCorners = screenCorners,
                                                reducedMotion = reducedMotion,
                                                fadeUnderneath = true,
                                            )
                                        }
                                    }
                                },
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        if (flight != null && !disableAnimations) {
                                            with(flight) {
                                                applyOriginContentPose(reducedMotion = reducedMotion)
                                            }
                                        }
                                    },
                        ) {
                            entry.content(this, interactive)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Resolves whether [entry] belongs to the active foreground destination, preferring the unique
 * [NavBackStackEntry.id] (`entry.pageFlight.entryId`) over the route pattern so concurrent
 * parameterized routes (e.g. `auto_playlist/{playlist}` for Liked vs Downloads) never collide.
 */
internal fun isBottomOverlayEntryActive(
    entry: BottomScrimOverlayEntry,
    currentRoute: String?,
    currentEntryId: String?,
): Boolean =
    if (entry.pageFlight != null && currentEntryId != null) {
        entry.pageFlight.entryId == currentEntryId
    } else {
        entry.route == currentRoute
    }

/**
 * Isolates reactive shell CompositionLocals (`LocalOfflineAvailability`, `LocalNowPlayingTrack`)
 * into a dedicated recomposition boundary so play/pause, track skips, and download completions
 * never recompose `VibraAppShell` itself. While online (`!isOffline`), `downloadedIds` is not
 * subscribed to at all (0 recompositions per completed download).
 */
@Composable
private fun ProvideReactiveShellLocals(
    homeViewModel: HomeViewModel,
    connection: PlaybackFacade?,
    content: @Composable () -> Unit,
) {
    @Suppress("StateFlowValueCalledInComposition")
    val isOffline by remember(homeViewModel) {
        homeViewModel.networkStatus
            .map { it.isOffline }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = homeViewModel.networkStatus.value.isOffline)
    val offlineAvailability =
        if (isOffline) {
            val downloadedIds by homeViewModel.completedDownloadIds.collectAsStateWithLifecycle()
            remember(downloadedIds) {
                app.vibra.network.OfflineAvailabilityState(
                    isOffline = true,
                    downloadedIds = downloadedIds,
                )
            }
        } else {
            app.vibra.network.OfflineAvailabilityState.Online
        }
    @Suppress("StateFlowValueCalledInComposition")
    val nowPlayingTrack by
        remember(connection) {
            if (connection != null) {
                app.vibra.ui.components.combineNowPlayingTrackKey(
                    mediaIdFlow = connection.resolvedMediaMetadata.map { it?.id },
                    isPlayingFlow = connection.isPlaying,
                )
            } else {
                flowOf(app.vibra.ui.components.NowPlayingTrackKey.None)
            }
        }.collectAsStateWithLifecycle(
            initialValue =
                app.vibra.ui.components.NowPlayingTrackKey(
                    mediaId = connection?.resolvedMediaMetadata?.value?.id,
                    isPlaying = connection?.isPlaying?.value == true,
                ),
        )
    CompositionLocalProvider(
        app.vibra.network.LocalOfflineAvailability provides offlineAvailability,
        app.vibra.ui.components.LocalNowPlayingTrack provides nowPlayingTrack,
        content = content,
    )
}

/** Isolates mini-player playback and avatar observation so changes only recompose the dock. */
@Composable
private fun VibraDockHost(
    dock: VibraDockState,
    connection: PlaybackFacade?,
    homeViewModel: HomeViewModel,
    route: String?,
    miniPlayerOnly: Boolean,
    playerSheet: LiquidSheetState,
    navController: NavHostController,
    onSearch: (String) -> Unit,
    onMiniPlayerBounds: (Rect) -> Unit,
    onLeadingButtonBounds: (Rect?) -> Unit,
    onPrepareProfileOrigin: () -> Unit,
    onSearchButtonBounds: (Rect?) -> Unit,
    miniTitleScroll: MarqueeScroll,
) {
    val nowPlaying = connection?.collectMiniNowPlaying() ?: MiniNowPlaying.Empty
    val dockPosition =
        connection?.let { conn ->
            app.vibra.ui.player.rememberPlaybackPosition(
                connection = conn,
                isPlaying = nowPlaying.isPlaying,
                mediaId = nowPlaying.metadata?.id,
                active = { nowPlaying.hasMedia && dock.mode != DockMode.Search && !playerSheet.isOpenOrOpening },
            )
        }
    val metadataDurationMs = (nowPlaying.metadata?.duration ?: 0).coerceAtLeast(0) * 1000L
    val effectiveDurationMs: () -> Long = {
        val playerDuration = dockPosition?.progress?.durationMs ?: 0L
        if (playerDuration > 0L) playerDuration else metadataDurationMs
    }
    val canSeek by remember(dockPosition, metadataDurationMs) {
        derivedStateOf { effectiveDurationMs() > 0L }
    }
    val accountImageUrl by homeViewModel.accountImageUrl.collectAsStateWithLifecycle()
    val profileStyle = app.vibra.ui.profile.rememberProfileStyle()
    val effectiveAvatarUrl = profileStyle.customAvatarUri.ifBlank { accountImageUrl }
    val isProfileRoute =
        route == VibraRoutes.Profile || route == moe.rukamori.archivetune.ui.screens.Screens.Library.route
    VibraDock(
        state = dock,
        nowPlaying = nowPlaying,
        leading =
            if (isProfileRoute) {
                DockLeading.Settings
            } else {
                DockLeading.Profile(effectiveAvatarUrl)
            },
        playerSheet = playerSheet,
        playerProgress = { playerSheet.progress },
        playbackProgress = {
            val pos = dockPosition?.progress
            when {
                pos == null -> 0f
                pos.durationMs > 0L -> pos.fraction
                metadataDurationMs > 0L -> (pos.positionMs.toFloat() / metadataDurationMs.toFloat()).coerceIn(0f, 1f)
                else -> 0f
            }
        },
        canSeek = canSeek,
        onSeekToFraction = { fraction ->
            val durationMs = effectiveDurationMs()
            if (durationMs > 0L) {
                val targetMs = kotlin.math.round(durationMs * fraction.coerceIn(0f, 1f).toDouble()).toLong()
                dockPosition?.updateOptimistic(targetMs, durationMs)
                connection?.seekTo(targetMs)
            }
        },
        onLeadingClick = {
            // Never stack profile → settings → profile → …: if the destination is
            // already in the back stack, go back to it instead of pushing a copy, so
            // back always reads settings → profile → home.
            val target = if (isProfileRoute) SettingsRoute else VibraRoutes.Profile
            if (!navController.popBackStack(target, inclusive = false)) {
                if (target == VibraRoutes.Profile) {
                    onPrepareProfileOrigin()
                }
                navController.navigate(target) { launchSingleTop = true }
            }
        },
        onPlayPause = { connection?.togglePlayPause() },
        onSkipNext = { connection?.seekToNext() },
        onSkipPrevious = { connection?.seekToPrevious() },
        onStartForYouMix = { connection?.startRadioSeamlessly() },
        onRetryPlayback = { connection?.retryPlayback() },
        onSearch = onSearch,
        onMiniPlayerBounds = onMiniPlayerBounds,
        onLeadingButtonBounds = onLeadingButtonBounds,
        onSearchButtonBounds = onSearchButtonBounds,
        miniTitleScroll = miniTitleScroll,
        miniPlayerOnly = miniPlayerOnly,
    )
}

/**
 * Gradient behind the dock: transparent at the top, ~95 % background at the bottom edge,
 * covering the navigation bar, the dock and [DockScrimReach] above it.
 */
@Composable
private fun DockScrim(color: Color) {
    val navigationBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(navigationBar + VibraDimens.DockBottomMargin + VibraDimens.DockHeight + DockScrimReach)
                .background(
                    Brush.verticalGradient(
                        0f to color.copy(alpha = 0f),
                        // Dense enough that text scrolling under the dock is hidden, not half-read.
                        0.4f to color.copy(alpha = 0.7f),
                        1f to color.copy(alpha = 0.96f),
                    ),
                ),
    )
}

private val DockScrimReach = 56.dp

/**
 * The engine navigation graph with Vibra's routes. The NavHost plays no transition itself:
 * it tells [pageMotion] which page moves and how, and every page draws that in its
 * PageFrame (null [pageMotion]: animations are off, pages switch at once).
 */
@Composable
private fun VibraNavHost(
    navController: NavHostController,
    homeViewModel: HomeViewModel,
    startDestination: String,
    pageMotion: PageMotion?,
) {
    // The engine screens expect collapsing app-bar behaviours; Vibra keeps them so every
    // inherited screen scrolls exactly as before.
    val topAppBarScrollBehavior = appBarScrollBehavior()

    NavHost(
        navController = navController,
        startDestination = startDestination,
        enterTransition = {
            pageMotion?.forward(from = initialState, to = targetState)
            EnterTransition.None
        },
        exitTransition = {
            pageMotion?.forward(from = initialState, to = targetState)
            ExitTransition.None
        },
        popEnterTransition = {
            pageMotion?.pop(from = initialState, to = targetState, predictive = false)
            EnterTransition.None
        },
        popExitTransition = {
            pageMotion?.pop(from = initialState, to = targetState, predictive = false)
            ExitTransition.None
        },
        predictivePopEnterTransition = {
            pageMotion?.pop(from = initialState, to = targetState, predictive = true)
            EnterTransition.None
        },
        predictivePopExitTransition = {
            pageMotion?.pop(from = initialState, to = targetState, predictive = true)
            ExitTransition.None
        },
        // No size modifier on purpose: engine screens emit their TopAppBar as a sibling of
        // the content; under fixed (fillMaxSize) constraints that transparent bar would be
        // stretched over the whole screen and swallow every touch (the "dead" artist page).
        // The nested-scroll hookup is what the engine's collapsing top bars expect.
        modifier = Modifier.nestedScroll(topAppBarScrollBehavior.nestedScrollConnection),
    ) {
        navigationBuilder(
            navController = navController,
            scrollBehavior = topAppBarScrollBehavior,
            homeViewModel = homeViewModel,
        )
        composable(route = VibraRoutes.Profile) {
            VibraProfileScreen(navController = navController, homeViewModel = homeViewModel)
        }
        composable(route = VibraRoutes.Stats) {
            app.vibra.ui.profile.VibraStatsScreen(navController = navController)
        }
        composable(
            route = VibraRoutes.MoodPattern,
            arguments =
                listOf(
                    navArgument("moodId") { type = NavType.StringType },
                ),
        ) {
            app.vibra.ui.mood.VibraMoodScreen(navController = navController)
        }
    }
}

/**
 * While the player is open its system bar icons follow the cover's top/bottom brightness
 * (dark icons on white/bright covers, light icons on dark covers); restore the theme default
 * when it closes or while the queue sheet takes over.
 */
@Composable
private fun SystemBarsForPlayer(
    sheet: LiquidSheetState,
    playerBars: PlayerSystemBarState,
    hasPlayer: Boolean,
    onStatusBarHiddenChanged: (Boolean) -> Unit,
) {
    // Read here, not in the shell: the switch then recomposes only this leaf composable.
    val expanded = hasPlayer && sheet.isExpanded
    val playerCoversStatusBar by
        remember(sheet, hasPlayer) {
            derivedStateOf { hasPlayer && sheet.isExpanded && sheet.progress >= 0.85f }
        }
    val hidePlayerStatusBar by rememberVibraSetting(HidePlayerStatusBarKey, defaultValue = false)
    val lightStatus = playerBars.lightStatusBar
    val lightNav = playerBars.lightNavigationBar
    val view = LocalView.current
    val darkTheme = isSystemInDarkTheme() || MaterialTheme.colorScheme.background.luminanceIsDark()
    val latestOnStatusBarHiddenChanged by androidx.compose.runtime.rememberUpdatedState(onStatusBarHiddenChanged)
    LaunchedEffect(playerCoversStatusBar, hidePlayerStatusBar) {
        latestOnStatusBarHiddenChanged(playerCoversStatusBar && hidePlayerStatusBar)
    }
    DisposableEffect(Unit) {
        onDispose { latestOnStatusBarHiddenChanged(false) }
    }
    if (view.isInEditMode) return
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        val controller = WindowCompat.getInsetsController(window, view)
        controller.isAppearanceLightStatusBars = if (expanded && lightStatus != null) lightStatus else !darkTheme
        controller.isAppearanceLightNavigationBars = if (expanded && lightNav != null) lightNav else !darkTheme
    }
}

private fun Color.luminanceIsDark(): Boolean = (0.2126f * red + 0.7152f * green + 0.0722f * blue) < 0.5f

/** Corner radius of a page shrunk into a row or card (pills and circles keep theirs). */
private val MaxOriginCorner = 28.dp

/** Root of the engine's settings graph (opened from the profile's dock button). */
private const val SettingsRoute = "settings"

/**
 * Library & Profile utility sub-screens that use the compact Settings-style dock (expanded
 * mini-player pill only, hiding the Profile & Search side buttons so there is no
 * duplicate Search action or recursive Profile navigation).
 *
 * Media detail playlist screens (`online_playlist/`, `local_playlist/`, `spotify_playlist/`,
 * `auto_playlist/liked`, `cache_playlist/`, `top_playlist/`, `spotify_liked_songs`) are
 * intentionally excluded so playlists opened from Home, Search, or Profile keep the full
 * 3-pill dock consistently.
 */
private val LibrarySubScreenRoutes =
    setOf(
        "history",
        "local_songs",
        "account",
        VibraRoutes.Stats,
    )

internal fun isLibrarySubScreenRoute(
    route: String?,
    playlistArg: String? = null,
): Boolean {
    if (route == null) return false
    if (route in LibrarySubScreenRoutes) return true
    return route.startsWith("auto_playlist/") && playlistArg == "downloaded"
}

/** Routes where the dock would get in the way of a full-display experience. */
private val FullScreenRoutes = setOf("year_in_music?year={year}", MusicRecognitionRoute, MusicRecognitionDetailsRoute)
private const val LoginRoutePrefix = LOGIN_ROUTE

@androidx.compose.runtime.Stable
internal class BottomScrimOverlayEntry(
    val key: String,
    val route: String,
    val pageFlight: PageFlight?,
    val content: @Composable androidx.compose.foundation.layout.BoxScope.(interactive: Boolean) -> Unit,
)

/**
 * Shell-level overlay host rendered above the bottom scrim (`VibraEdgeFade(EdgePosition.Bottom)`)
 * and below the floating Dock, so screen-owned floating controls (like Library category filter
 * chips) sit cleanly in front of the scrim while sharing the shell's single-pass blur and
 * following their owning [PageFrame]'s clip/scale transition poses.
 */
@androidx.compose.runtime.Stable
class BottomScrimOverlayHost {
    internal val entries = androidx.compose.runtime.mutableStateListOf<BottomScrimOverlayEntry>()

    fun set(
        route: String,
        pageFlight: PageFlight? = null,
        overlay: @Composable androidx.compose.foundation.layout.BoxScope.(interactive: Boolean) -> Unit,
    ) {
        val key = pageFlight?.entryId ?: route
        val entry = BottomScrimOverlayEntry(key = key, route = route, pageFlight = pageFlight, content = overlay)
        val existingIndex = entries.indexOfFirst { it.key == key }
        if (existingIndex >= 0) {
            entries[existingIndex] = entry
        } else {
            entries.add(entry)
        }
    }

    fun clear(
        route: String,
        pageFlight: PageFlight? = null,
    ) {
        val key = pageFlight?.entryId ?: route
        entries.removeAll { it.key == key }
    }
}

val LocalBottomScrimOverlayHost =
    androidx.compose.runtime.staticCompositionLocalOf<BottomScrimOverlayHost?> { null }
