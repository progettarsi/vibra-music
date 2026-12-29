/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)

package app.vibra.ui.profile

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable as foundationClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.library.PinnedItemKind
import app.vibra.ui.components.EdgePosition
import app.vibra.ui.components.LocalVibraHazeState
import app.vibra.ui.components.LocalVibraSharedBlur
import app.vibra.ui.components.OrganicAccentBackdrop
import app.vibra.ui.components.OrganicArtistAvatar
import app.vibra.ui.components.ProvideVibraBlurStack
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.StatsKpiTile
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraBlurRegion
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.VibraBlurredHeader
import app.vibra.ui.components.VibraCollapsibleGlassPillButton
import app.vibra.ui.components.VibraEdgeFade
import app.vibra.ui.components.VibraGlassPillButton
import app.vibra.ui.components.VibraMarquee
import app.vibra.ui.components.VibraPrimaryWhiteButton
import app.vibra.ui.components.rememberQuantizedEdgeBlur
import app.vibra.ui.components.rememberRealBlurEnabled
import app.vibra.ui.components.rememberScreenHazeSource
import app.vibra.ui.components.rememberVibraCollapsibleHeaderState
import app.vibra.ui.components.rememberVibraSharedBlurLayer
import app.vibra.ui.components.vibraCollapsibleHeaderPointerWatcher
import app.vibra.ui.components.vibraCollapsibleHeaderSpacer
import app.vibra.ui.components.vibraGlassCard
import app.vibra.ui.components.vibraGlassSurface
import app.vibra.ui.components.vibraSharedBlurSource
import app.vibra.ui.detail.VibraRevealTokens
import app.vibra.ui.detail.blurBleedFor
import app.vibra.ui.detail.cachedDetailBlurEffect
import app.vibra.ui.detail.vibraUnboundedBlurLayer
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.library.VibraLibraryViewModel
import app.vibra.ui.library.rememberFullLibraryData
import app.vibra.ui.motion.LiquidSpeed
import app.vibra.ui.motion.TapBounceHost
import app.vibra.ui.motion.TapBounceHostContent
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.VibraPressScale
import app.vibra.ui.motion.clickable
import app.vibra.ui.motion.interactiveSurface
import app.vibra.ui.motion.rememberLiquidMorphShape
import app.vibra.ui.motion.tapBounceLayer
import app.vibra.ui.motion.vibraPressScale
import app.vibra.ui.navigation.rememberVibraItemActions
import app.vibra.ui.shell.LocalPageFlight
import app.vibra.ui.shell.LocalStatsFlight
import app.vibra.ui.shell.StatsCardBounds
import app.vibra.ui.shell.StatsOpeningSeed
import app.vibra.ui.shell.StatsTransitionChoreography
import app.vibra.ui.shell.VibraRoutes
import app.vibra.ui.shell.avatarFlightSource
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraDisplay
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.home.HomeScreenState
import moe.rukamori.archivetune.ui.component.CreatePlaylistDialog
import moe.rukamori.archivetune.viewmodels.HomeViewModel

/*
 * ─────────────────────────────────────────────────────────────────────────────────────
 *  PROFILE + INTEGRATED LIBRARY (Step 5B)
 * ─────────────────────────────────────────────────────────────────────────────────────
 *   • Single LazyVerticalGrid(2 columns) scroll container (120 Hz, zero nested lists).
 *   • Compact morphing header: `< Back` on TopBar left, icon-only `Edit` morphing into
 *     `Create (+)` on TopBar right when scrolling into Library, while `{Name} + avatar`
 *     blurs out upward and `"Library"` blurs in from below (TileMode.DECAL, unbounded).
 *   • Quick Statistics bento (Your #1, minutes listened, streak) with directional
 *     Profile <-> Stats choreography (upper exits up, Library exits down).
 *   • Integrated Personal Library with headerless customizable 2-column Pinned Shelf at the
 *     top (hidden at 0.dp when empty; long-press to enter scroll-safe in-place resize &
 *     reorder with anti-vertical aspect constraint height <= width * 1.15f), followed by the
 *     full filterable library and floating category chips above the Dock.
 * ─────────────────────────────────────────────────────────────────────────────────────
 */

@Composable
fun VibraProfileScreen(
    navController: NavController,
    homeViewModel: HomeViewModel,
) {
    val actions = rememberVibraItemActions(navController)
    val style = rememberProfileStyle()
    val accountName by homeViewModel.accountName.collectAsStateWithLifecycle()
    val accountImage by homeViewModel.accountImageUrl.collectAsStateWithLifecycle()
    val pageData: VibraLibraryViewModel = hiltViewModel()
    val listeningPresence by pageData.listeningPresence.collectAsStateWithLifecycle()
    val hasListeningStats = listeningPresence.hasListeningHistory
    val topArtists by pageData.weekTopArtist.collectAsStateWithLifecycle()
    val weekMinutes by pageData.weekMinutes.collectAsStateWithLifecycle()
    val streakDays = listeningPresence.streakDays
    val showQuickStats =
        ProfileScrollLogic.shouldShowQuickStats(
            hasListeningHistory = hasListeningStats,
            hasWeekTopArtist = topArtists.isNotEmpty(),
            weekMinutes = weekMinutes,
            streakDays = streakDays,
        )
    val library = rememberFullLibraryData(pageData)
    val shelf = rememberPinnedShelfController(library)

    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val bottomPadding = LocalPlayerAwareWindowInsets.current.asPaddingValues().calculateBottomPadding()
    val topPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val effectiveName = style.customName.ifBlank { accountName }.ifBlank { stringResource(R.string.vibra_guest) }
    val effectiveAvatar = style.customAvatarUri.ifBlank { accountImage }

    var editing by rememberSaveable { mutableStateOf(false) }
    var editSessionId by rememberSaveable { mutableIntStateOf(0) }
    var pinnedEditMode by rememberSaveable { mutableStateOf(false) }
    var selectedFilterName by rememberSaveable { mutableStateOf(ProfileLibraryFilter.All.name) }
    val selectedFilter =
        remember(selectedFilterName) {
            ProfileLibraryFilter.entries.firstOrNull { it.name == selectedFilterName } ?: ProfileLibraryFilter.All
        }
    var showCreatePlaylist by rememberSaveable { mutableStateOf(false) }

    val gridState = rememberLazyGridState()
    val homeState by homeViewModel.screenState.collectAsStateWithLifecycle()
    val refreshing = (homeState as? HomeScreenState.Success)?.uiState?.isRefreshing == true

    val pageFlight = LocalPageFlight.current
    val statsFlight = LocalStatsFlight.current
    val windowSize = LocalWindowInfo.current.containerSize
    val topArtist = topArtists.firstOrNull()
    val topArtistMinutes =
        remember(topArtist) {
            VibraStatsAnalytics.msToMinutes(topArtist?.timeListened?.toLong() ?: 0L)
        }
    val topArtistFallbackLabel = stringResource(R.string.vibra_no_favourite_yet)
    val weekPeriodLabel = stringResource(R.string.vibra_period_week)
    val resolvedTopArtistThumb =
        app.vibra.ui.components.rememberEnrichedArtworkUrl(
            entityKey = topArtist?.id?.let { app.vibra.metadata.MetadataNormalization.artistEntityKey(it) },
            fallbackUrl = topArtist?.thumbnailUrl,
            lookupAlias = topArtist?.title?.let { app.vibra.metadata.MetadataNormalization.artistLookupAlias(it) },
        )
    val statusBarTopPx = with(density) { topPadding.toPx() }
    val appContext = LocalContext.current.applicationContext
    val backColor = VibraTheme.colors.back
    LaunchedEffect(showQuickStats, resolvedTopArtistThumb) {
        if (showQuickStats) {
            pageData.prewarmWeekStatsSnapshot(
                context = appContext,
                topArtistArtworkUrl = resolvedTopArtistThumb,
            )
        }
    }
    // Keep ArtworkPalettes warm whenever the #1 artist thumbnail upgrades (e.g. Apple Music HD
    // portrait resolved after first Stats visit) so repeat opens never flash fallback blue.
    LaunchedEffect(resolvedTopArtistThumb) {
        val url = resolvedTopArtistThumb?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        if (app.vibra.performance.ArtworkPalettes.peek(url) == null) {
            app.vibra.performance.ArtworkPalettes.load(appContext, url)
        }
    }
    val openStats: (StatsCardBounds?) -> Unit = { bounds ->
        if (!editing) {
            pinnedEditMode = false
            val seedAccent =
                app.vibra.ui.components.peekStatsAccentColor(
                    artworkUrl = resolvedTopArtistThumb,
                    backdropColor = backColor,
                ) ?: Color(0xFF7D8FC7)
            statsFlight?.prepareOpenFromProfile(
                seed =
                    StatsOpeningSeed(
                        topArtistId = topArtist?.id,
                        topArtistName = topArtist?.title ?: topArtistFallbackLabel,
                        topArtistThumb = resolvedTopArtistThumb,
                        topArtistMinutes = topArtistMinutes,
                        listeningMinutes = weekMinutes,
                        streakDays = streakDays,
                        periodLabel = weekPeriodLabel,
                        accentColor = seedAccent,
                    ),
                bounds = bounds,
                windowSize = windowSize,
                statusBarTopPx = statusBarTopPx,
                densityPx = density.density,
                fontScale = density.fontScale,
                ownerEntryId = pageFlight?.entryId,
            )
            navController.navigate(VibraRoutes.Stats)
        }
    }

    val openShelfTarget: (ShelfTarget) -> Unit = { target ->
        if (!editing && !pinnedEditMode) {
            when (target.kind) {
                PinnedItemKind.Playlist -> navController.navigate("local_playlist/${target.id}")
                PinnedItemKind.Album -> navController.navigate("album/${target.id}")
                PinnedItemKind.Artist -> navController.navigate("artist/${target.id}")
                PinnedItemKind.Liked -> navController.navigate("auto_playlist/liked")
            }
        }
    }

    val focusManager = LocalFocusManager.current
    val enterEditMode: () -> Unit = {
        editSessionId += 1
        editing = true
    }
    val exitEditMode: () -> Unit = { editing = false }

    BackHandler(enabled = editing, onBack = exitEditMode)
    BackHandler(enabled = pinnedEditMode && !editing) { pinnedEditMode = false }

    LaunchedEffect(editing, shelf.placedTiles.isEmpty(), selectedFilter) {
        if (editing || shelf.placedTiles.isEmpty() || selectedFilter != ProfileLibraryFilter.All) {
            pinnedEditMode = false
        }
    }

    if (showCreatePlaylist) {
        CreatePlaylistDialog(
            onDismiss = { showCreatePlaylist = false },
        )
    }

    val scrollFeedHaze = rememberScreenHazeSource()
    val backdropBlur = rememberVibraSharedBlurLayer("ProfileBackdrop")
    val screenChromeBlur = rememberVibraSharedBlurLayer("ProfileChrome", region = VibraBlurRegion.TopStrip(200.dp), minCaptureIntervalMs = 32L)
    val compactHeaderHeight = 76.dp
    val morphDistance = 116.dp
    val headerState =
        rememberVibraCollapsibleHeaderState(
            gridState = gridState,
            morphDistance = morphDistance,
            enabled = !editing,
        )

    LaunchedEffect(editing) {
        if (editing) {
            if (gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0) {
                gridState.animateScrollToItem(0, 0)
            }
            headerState.animateTo(0f)
        } else {
            focusManager.clearFocus(force = true)
        }
    }

    val editProgressState =
        animateFloatAsState(
            targetValue = if (editing) 1f else 0f,
            animationSpec = VibraMotion.screen(),
            label = "profileEditProgress",
        )
    val quickStatsRevealState =
        animateFloatAsState(
            targetValue = if (showQuickStats) 1f else 0f,
            animationSpec = VibraMotion.screen(),
            label = "profileQuickStatsReveal",
        )
    // Synchronize background content dim with containerHeightFraction so lower cards stay dimmed
    // until Edit content has completely faded out before gliding back up.
    val contentDimAlpha: () -> Float = { ProfileEditTransitionMath.backgroundDimAlpha(editProgressState.value) }
    val statsExitProgress: () -> Float = { pageFlight?.statsExitProgress() ?: 0f }

    // Scroll-linked thresholds computed in derivedStateOf (0 per-frame recompositions)
    val hasLibraryContent = !library.isEmpty
    val libraryAnchorIndex =
        ProfileScrollLogic.computeLibraryAnchorIndex(
            pinnedTileCount = shelf.placedTiles.size,
            hasQuickStats = showQuickStats,
        )
    val compactHeaderHeightPxF = with(density) { compactHeaderHeight.toPx() }
    val compactHeaderHeightPx = compactHeaderHeightPxF.roundToInt()
    val morphDistancePx = with(density) { morphDistance.toPx() }
    val bottomDockPaddingPx = with(density) { bottomPadding.toPx().roundToInt() }
    var editPanelHeightPx by remember { mutableIntStateOf(0) }

    val inLibraryHeaderMode by remember(
        gridState,
        headerState,
        libraryAnchorIndex,
        compactHeaderHeightPx,
        hasLibraryContent,
        editing,
    ) {
        derivedStateOf {
            val layoutInfo = gridState.layoutInfo
            val anchorTopPx = layoutInfo.visibleItemsInfo.firstOrNull { it.key == "profile_lib_hdr" }?.offset?.y
            ProfileScrollLogic.computeLibraryHeaderActive(
                headerCollapseProgress = headerState.progress,
                libraryAnchorTopPx = anchorTopPx,
                compactHeaderHeightPx = compactHeaderHeightPx,
                firstVisibleItemIndex = gridState.firstVisibleItemIndex,
                libraryAnchorIndex = libraryAnchorIndex,
                hasLibraryContent = hasLibraryContent,
                editing = editing,
            )
        }
    }

    val libraryModeProgressState =
        animateFloatAsState(
            targetValue = if (inLibraryHeaderMode) 1f else 0f,
            animationSpec = VibraMotion.screen(),
            label = "profileLibraryHeaderSwap",
        )
    val onCreatePlaylistAction: () -> Unit = { if (!editing) showCreatePlaylist = true }

    val showFloatingChips by remember(
        gridState,
        libraryAnchorIndex,
        compactHeaderHeightPx,
        bottomDockPaddingPx,
        hasLibraryContent,
        editing,
        pinnedEditMode,
        selectedFilter,
    ) {
        derivedStateOf {
            val layoutInfo = gridState.layoutInfo
            val anchorTopPx = layoutInfo.visibleItemsInfo.firstOrNull { it.key == "profile_lib_hdr" }?.offset?.y
            ProfileScrollLogic.computeLibraryChipsVisible(
                viewportEndOffsetPx = layoutInfo.viewportEndOffset,
                bottomPaddingPx = bottomDockPaddingPx,
                compactHeaderHeightPx = compactHeaderHeightPx,
                libraryAnchorTopPx = anchorTopPx,
                firstVisibleItemIndex = gridState.firstVisibleItemIndex,
                libraryAnchorIndex = libraryAnchorIndex,
                hasLibraryContent = hasLibraryContent,
                editing = editing,
                pinnedEditMode = pinnedEditMode,
                hasActiveCategoryFilter = selectedFilter != ProfileLibraryFilter.All,
            )
        }
    }

    var lastKnownChipsVisible by rememberSaveable { mutableStateOf(false) }
    val hasGridMeasured by remember(gridState) {
        derivedStateOf { gridState.layoutInfo.visibleItemsInfo.isNotEmpty() }
    }
    val effectiveChipsVisible = if (hasGridMeasured) showFloatingChips else lastKnownChipsVisible
    SideEffect {
        if (hasGridMeasured && lastKnownChipsVisible != showFloatingChips) {
            lastKnownChipsVisible = showFloatingChips
        }
    }
    val chipsTransition = remember { MutableTransitionState(lastKnownChipsVisible) }
    // Read effectiveChipsVisible directly in composition so returning from Stats never pops chips
    // in late after LazyVerticalGrid's first layout pass (0 per-frame scroll recompositions).
    chipsTransition.targetState = effectiveChipsVisible

    val onSelectFilter: (ProfileLibraryFilter) -> Unit = { filter ->
        if (selectedFilter != filter) {
            selectedFilterName = filter.name
            if (gridState.firstVisibleItemIndex > libraryAnchorIndex) {
                scope.launch {
                    gridState.animateScrollToItem(libraryAnchorIndex)
                }
            }
        }
    }

    // Hoisted non-composable animation specs for SizeTransform and animateItem
    val metaSizeSpec = VibraMotion.screen<IntSize>()
    val itemPlacementSpec = VibraMotion.screen<IntOffset>()
    val itemFadeSpec = VibraMotion.screen<Float>()
    val realBlur = rememberRealBlurEnabled()
    val editBlurMaxPx = with(density) { VibraRevealTokens.RevealBlur.toPx() }
    val editBlurBleed = if (realBlur) blurBleedFor(VibraRevealTokens.RevealBlur) else 0.dp

    // On a StatsMorph return pop at top of Profile, the lower Library section is invisible
    // (`profileLowerAlpha == 0f`) until exit < 0.38f (~115 ms). Deferring its inflation by 1 frame
    // keeps Frame 0 of Close lightweight (< 8 ms) while finishing mount well before lower fade-in.
    var librarySectionMounted by remember {
        mutableStateOf(
            statsFlight?.isFlying() != true ||
                gridState.firstVisibleItemIndex > 0 ||
                gridState.firstVisibleItemScrollOffset > 0,
        )
    }
    LaunchedEffect(Unit) {
        if (!librarySectionMounted) {
            withFrameNanos { }
            librarySectionMounted = true
        }
    }

    CompositionLocalProvider(LocalVibraHazeState provides scrollFeedHaze) {
        BoxWithConstraints(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(backColor)
                    .vibraCollapsibleHeaderPointerWatcher(headerState),
        ) {
            val viewportWidth = maxWidth

            // Layer 0 + 1 recorded ONCE into screenChromeBlur (TopStrip); frozen during Stats morph
            // so closing/opening transitions never pay a live GPU blur pass per frame at 120 Hz.
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .vibraSharedBlurSource(
                            layer = screenChromeBlur,
                            frozen = { statsExitProgress() > 0.001f },
                        ),
            ) {
                // Layer 0 (zIndex = 0f): Blurred avatar backdrop melting into canvas (exits upward during Profile -> Stats)
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .zIndex(0f)
                            .graphicsLayer {
                                val exit = statsExitProgress()
                                if (exit <= 0.001f) {
                                    translationY = 0f
                                    alpha = 1f
                                } else {
                                    translationY = -56.dp.toPx() * StatsTransitionChoreography.profileUpperOffsetFraction(exit)
                                    alpha = StatsTransitionChoreography.profileUpperAlpha(exit)
                                }
                            }
                            .vibraSharedBlurSource(
                                layer = backdropBlur,
                                frozen = { (headerState.progress >= 0.999f && !refreshing) || statsExitProgress() > 0.001f },
                            ),
                ) {
                    val headerAvatarUrls = remember(effectiveAvatar) { listOf(effectiveAvatar) }
                    val headerFallbackGradient = remember(backColor) { listOf(Color(0xFF393C5A), backColor) }
                    VibraBlurredHeader(
                        imageUrls = headerAvatarUrls,
                        height = 350.dp,
                        tintAlpha = 0.36f,
                        blurRadius = 28,
                        fallbackGradientColors = headerFallbackGradient,
                    )
                }

                // Layer 1 (zIndex = 1f): Unified 2-column LazyVerticalGrid (Header, Stats, Pinned Shelf, Full Library)
                // Edit Profile is rendered as an overlay sibling while the grid translates purely in the GPU layer
                // phase (`graphicsLayer { translationY }`), keeping every visible item mounted and preventing
                // LazyVerticalGrid disposal/re-composition and `animateItem` cascades on Cancel/Save.
                CompositionLocalProvider(LocalVibraSharedBlur provides backdropBlur) {
                    val keepEditMounted by remember(editing, editProgressState) {
                        derivedStateOf {
                            ProfileEditTransitionMath.shouldKeepEditMounted(editing, editProgressState.value)
                        }
                    }
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .zIndex(1f),
                    ) {
                        // Pull-to-refresh is exclusive to Home.
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(2),
                            state = gridState,
                            userScrollEnabled = !editing,
                            contentPadding =
                                PaddingValues(
                                    start = VibraDimens.Gutter,
                                    end = VibraDimens.Gutter,
                                    top = topPadding,
                                    bottom = bottomPadding + VibraDimens.ChipHeight + 32.dp,
                                ),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(0.dp),
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        val p = editProgressState.value
                                        if (p <= ProfileEditTransitionMath.MountedEpsilon || editPanelHeightPx <= 0) {
                                            translationY = 0f
                                        } else {
                                            val hFrac = ProfileEditTransitionMath.containerHeightFraction(p)
                                            val spacerHeightPx =
                                                compactHeaderHeightPxF +
                                                    morphDistancePx * (1f - headerState.progress.coerceIn(0f, 1f))
                                            val pushDownPx = (editPanelHeightPx - spacerHeightPx).coerceAtLeast(0f)
                                            translationY = pushDownPx * hFrac
                                        }
                                    }
                                    .nestedScroll(headerState.nestedScrollConnection),
                        ) {
                            // 1. Dynamic collapsible header spacer (constant layout height during Edit open/close)
                            item(key = "profile_header", span = { GridItemSpan(2) }, contentType = "profile_header") {
                                Spacer(
                                    Modifier
                                        .fillMaxWidth()
                                        .vibraCollapsibleHeaderSpacer(
                                            state = headerState,
                                            compactHeight = compactHeaderHeight,
                                            morphDistance = morphDistance,
                                        ),
                                )
                            }

                            // 2. Quick Statistics Bento (3-card morph source for Profile <-> Stats;
                            // hidden until listening data exists, animating in smoothly on first data)
                            if (showQuickStats) {
                                item(key = "profile_quick_stats", span = { GridItemSpan(2) }, contentType = "quick_stats") {
                                    QuickStatisticsBento(
                                        topArtistId = topArtist?.id,
                                        topArtistName = topArtist?.title ?: topArtistFallbackLabel,
                                        topArtistThumb = resolvedTopArtistThumb,
                                        topArtistMinutes = topArtistMinutes,
                                        weekMinutes = weekMinutes,
                                        streakDays = streakDays,
                                        enabled = !editing && !pinnedEditMode,
                                        windowSize = windowSize,
                                        statsExitProgress = statsExitProgress,
                                        onClick = openStats,
                                        modifier =
                                            Modifier
                                                .animateItem(
                                                    fadeInSpec = null,
                                                    placementSpec = itemPlacementSpec,
                                                    fadeOutSpec = null,
                                                )
                                                .graphicsLayer {
                                                    val reveal = quickStatsRevealState.value.coerceIn(0f, 1f)
                                                    transformOrigin = TransformOrigin(0.5f, 0f)
                                                    val s = 0.96f + 0.04f * reveal
                                                    scaleX = s
                                                    scaleY = s
                                                    translationY = -10.dp.toPx() * (1f - reveal)
                                                    alpha = contentDimAlpha() * reveal
                                                },
                                    )
                                }
                            }

                            // 3. Full Filterable Personal Library (with headerless Pinned Shelf at the start)
                            if (librarySectionMounted) {
                                profileLibraryBrowserSection(
                                    library = library,
                                    shelf = shelf,
                                    hasQuickStats = showQuickStats,
                                    pinnedEditMode = pinnedEditMode,
                                    onEnterPinnedEditMode = { if (!editing) pinnedEditMode = true },
                                    onExitPinnedEditMode = { pinnedEditMode = false },
                                    selectedFilter = selectedFilter,
                                    onSelectFilter = onSelectFilter,
                                    enabled = !editing && !pinnedEditMode,
                                    pinnedEnabled = !editing,
                                    headerSwapProgress = { libraryModeProgressState.value },
                                    contentDimAlpha = contentDimAlpha,
                                    lowerExitProgress = statsExitProgress,
                                    viewportWidth = viewportWidth,
                                    itemPlacementSpec = itemPlacementSpec,
                                    itemFadeSpec = itemFadeSpec,
                                    metaSizeSpec = metaSizeSpec,
                                    navController = navController,
                                    actions = actions,
                                    onCreatePlaylist = onCreatePlaylistAction,
                                    onOpenShelfTarget = openShelfTarget,
                                    onOpenShelfMenu = { item -> if (!editing) actions.showMenu(item) },
                                )
                            }
                        }

                        // Edit Profile overlay: phased unbounded fade+blur controlled by `editProgressState`.
                        // Mounted outside LazyVerticalGrid so opening/cancelling Edit never alters grid layout
                        // height or disposes/recomposes lower profile cards.
                        if (keepEditMounted) {
                            val editSemanticsMod = if (editing) Modifier else Modifier.clearAndSetSemantics {}
                            Box(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .align(Alignment.TopCenter)
                                        .padding(
                                            top = topPadding,
                                            start = VibraDimens.Gutter,
                                            end = VibraDimens.Gutter,
                                        )
                                        .onSizeChanged { size ->
                                            if (size.height > 0) {
                                                editPanelHeightPx = size.height
                                            }
                                        }
                                        .then(editSemanticsMod)
                                        .vibraUnboundedBlurLayer(bleed = editBlurBleed) {
                                            val inT = ProfileEditTransitionMath.editContentAlpha(editProgressState.value)
                                            if (inT <= 0.001f) {
                                                alpha = 0f
                                                translationY = 10.dp.toPx()
                                                scaleX = 0.97f
                                                scaleY = 0.97f
                                                renderEffect = null
                                            } else {
                                                transformOrigin = TransformOrigin.Center
                                                alpha = inT
                                                translationY = 10.dp.toPx() * (1f - inT)
                                                val s = 0.97f + 0.03f * inT
                                                scaleX = s
                                                scaleY = s
                                                renderEffect =
                                                    if (realBlur && inT < 0.995f) {
                                                        cachedDetailBlurEffect((1f - inT) * editBlurMaxPx)
                                                    } else {
                                                        null
                                                    }
                                            }
                                        },
                            ) {
                                key(editSessionId) {
                                    ProfileEditHeaderSection(
                                        style = style,
                                        avatarUrl = effectiveAvatar,
                                        initialName = effectiveName,
                                        interactive = editing,
                                        onCancel = exitEditMode,
                                        onSaved = exitEditMode,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Layer 2a (zIndex = 2f): Choreographed Morphing Profile Header
            // Unmounts cleanly once Edit Profile transition completes; disables touch & semantics immediately when editing.
            val keepHeaderMounted by remember(editing, editProgressState) {
                derivedStateOf {
                    ProfileEditTransitionMath.shouldKeepViewHeaderMounted(editing, editProgressState.value)
                }
            }
            if (keepHeaderMounted) {
                CompositionLocalProvider(LocalVibraSharedBlur provides screenChromeBlur) {
                    val headerSemanticsMod = if (editing) Modifier.clearAndSetSemantics {} else Modifier
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .align(Alignment.TopCenter)
                                .zIndex(2f)
                                .then(headerSemanticsMod)
                                .graphicsLayer {
                                    val exit = statsExitProgress()
                                    if (exit <= 0.001f) {
                                        translationY = 0f
                                        alpha = 1f
                                    } else {
                                        translationY = -56.dp.toPx() * StatsTransitionChoreography.profileUpperOffsetFraction(exit)
                                        alpha = StatsTransitionChoreography.profileUpperAlpha(exit)
                                    }
                                }
                                .vibraUnboundedBlurLayer(bleed = editBlurBleed) {
                                    val headerAlpha = ProfileEditTransitionMath.viewHeaderAlpha(editProgressState.value)
                                    if (headerAlpha >= 0.999f) {
                                        alpha = 1f
                                        scaleX = 1f
                                        scaleY = 1f
                                        translationY = 0f
                                        renderEffect = null
                                    } else {
                                        val outT = (1f - headerAlpha).coerceIn(0f, 1f)
                                        transformOrigin = TransformOrigin.Center
                                        alpha = headerAlpha
                                        translationY = -10.dp.toPx() * outT
                                        val s = 1f - 0.04f * outT
                                        scaleX = s
                                        scaleY = s
                                        renderEffect =
                                            if (realBlur && outT > 0.005f && outT < 0.995f) {
                                                cachedDetailBlurEffect(outT * editBlurMaxPx)
                                            } else {
                                                null
                                            }
                                    }
                                },
                    ) {
                        MorphingProfileHeader(
                            viewportWidth = viewportWidth,
                            topPadding = topPadding,
                            style = style,
                            effectiveName = effectiveName,
                            effectiveAvatar = effectiveAvatar,
                            scrollProgress = { headerState.progress.coerceIn(0f, 1f) },
                            inLibraryMode = inLibraryHeaderMode,
                            libraryModeProgress = { libraryModeProgressState.value },
                            interactive = !editing,
                            pauseMarquee = { inLibraryHeaderMode || editing },
                            onBack = { navController.navigateUp() },
                            onEdit = enterEditMode,
                            onCreatePlaylist = onCreatePlaylistAction,
                            onExpandToHero = { headerState.expandToHero() },
                        )
                    }
                }
            }

            // Layer 2b: Floating Library Category Filter Chips right above the Dock (>= 1/3 viewport).
            // Hoisted into VibraAppShell's BottomScrimOverlayHost so the chips render IN FRONT of
            // the bottom edge scrim (and below the Dock) while sharing the shell's BottomStrip blur.
            val bottomScrimOverlayHost = app.vibra.ui.shell.LocalBottomScrimOverlayHost.current
            val latestBottomPadding by androidx.compose.runtime.rememberUpdatedState(bottomPadding)
            val latestSelectedFilter by androidx.compose.runtime.rememberUpdatedState(selectedFilter)
            val latestOnSelectFilter by androidx.compose.runtime.rememberUpdatedState(onSelectFilter)
            val latestChipsEnabled by androidx.compose.runtime.rememberUpdatedState(showFloatingChips && !editing && !pinnedEditMode)
            val latestStatsExitProgress by androidx.compose.runtime.rememberUpdatedState(statsExitProgress)

            if (bottomScrimOverlayHost != null) {
                androidx.compose.runtime.DisposableEffect(bottomScrimOverlayHost, pageFlight, chipsTransition) {
                    bottomScrimOverlayHost.set(VibraRoutes.Profile, pageFlight) { interactive ->
                        AnimatedVisibility(
                            visibleState = chipsTransition,
                            enter =
                                fadeIn(VibraMotion.dockSearch()) +
                                    slideInVertically(VibraMotion.dockSearch()) { it / 2 },
                            exit =
                                fadeOut(VibraMotion.fadeFast()) +
                                    slideOutVertically(VibraMotion.dockSearch()) { it / 2 },
                            modifier =
                                Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .padding(bottom = (latestBottomPadding - 6.dp).coerceAtLeast(10.dp))
                                    .graphicsLayer {
                                        val exit = latestStatsExitProgress()
                                        if (exit <= 0.001f) {
                                            translationY = 0f
                                            alpha = 1f
                                        } else {
                                            translationY = 68.dp.toPx() * StatsTransitionChoreography.profileLowerOffsetFraction(exit)
                                            alpha = StatsTransitionChoreography.profileLowerAlpha(exit)
                                        }
                                    },
                        ) {
                            ProfileFloatingLibraryFilterBar(
                                selectedFilter = latestSelectedFilter,
                                onSelectFilter = latestOnSelectFilter,
                                enabled = latestChipsEnabled && interactive,
                            )
                        }
                    }
                    onDispose { bottomScrimOverlayHost.clear(VibraRoutes.Profile, pageFlight) }
                }
            } else {
                AnimatedVisibility(
                    visibleState = chipsTransition,
                    enter =
                        fadeIn(VibraMotion.dockSearch()) +
                            slideInVertically(VibraMotion.dockSearch()) { it / 2 },
                    exit =
                        fadeOut(VibraMotion.fadeFast()) +
                            slideOutVertically(VibraMotion.dockSearch()) { it / 2 },
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .zIndex(2f)
                            .padding(bottom = (bottomPadding - 6.dp).coerceAtLeast(10.dp))
                            .graphicsLayer {
                                val exit = statsExitProgress()
                                if (exit <= 0.001f) {
                                    translationY = 0f
                                    alpha = 1f
                                } else {
                                    translationY = 68.dp.toPx() * StatsTransitionChoreography.profileLowerOffsetFraction(exit)
                                    alpha = StatsTransitionChoreography.profileLowerAlpha(exit)
                                }
                            },
                ) {
                    ProvideVibraBlurStack(addedBlur = 0.dp) {
                        ProfileFloatingLibraryFilterBar(
                            selectedFilter = selectedFilter,
                            onSelectFilter = onSelectFilter,
                            enabled = showFloatingChips && !editing && !pinnedEditMode,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MorphingProfileHeader(
    viewportWidth: Dp,
    topPadding: Dp,
    style: ProfileStyleState,
    effectiveName: String,
    effectiveAvatar: String?,
    scrollProgress: () -> Float,
    inLibraryMode: Boolean,
    libraryModeProgress: () -> Float,
    interactive: Boolean,
    pauseMarquee: () -> Boolean,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onCreatePlaylist: () -> Unit,
    onExpandToHero: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val realBlur = rememberRealBlurEnabled()
    val haptics = rememberVibraHaptics()
    val gutterPx = with(density) { VibraDimens.Gutter.toPx() }
    val viewportWidthPx = with(density) { viewportWidth.toPx() }
    val statusTopPx = with(density) { topPadding.toPx() }

    val avatarSize = 107.dp
    val avatarSizePx = with(density) { avatarSize.toPx() }
    val collapsedAvatarSizePx = with(density) { 28.dp.toPx() }
    val endAvatarScale = collapsedAvatarSizePx / avatarSizePx

    // Structured 48 dp TopBar rail midline (statusTop + 10 dp + 24 dp = statusTop + 34 dp)
    val railTopPx = statusTopPx + with(density) { 10.dp.toPx() }
    val railCenterY = railTopPx + with(density) { (VibraDimens.TopBarButtonHeight * 0.5f).toPx() }

    var titleWidthPx by remember { mutableIntStateOf(0) }
    var titleHeightPx by remember { mutableIntStateOf(0) }
    var libraryTitleWidthPx by remember { mutableIntStateOf(0) }
    var libraryTitleHeightPx by remember { mutableIntStateOf(0) }

    val endTitleScale = 15f / 22f // 22 sp Bold in hero -> 15 sp in structured TopBar rail
    val collapsedGapPx = with(density) { 8.dp.toPx() }
    val minSlotGapPx = with(density) { 12.dp.toPx() }

    // Exact 3-slot horizontal coordinates on the TopBar rail:
    // optically centered between compacted `< Back` (left 48 dp) and icon-only `Edit / +` (right 48 dp).
    val compactBtnPx = with(density) { VibraDimens.TopBarButtonHeight.toPx() }
    val minGroupX = gutterPx + compactBtnPx + minSlotGapPx
    val rightLimitX = viewportWidthPx - gutterPx - compactBtnPx - minSlotGapPx
    val availableCenterW = (rightLimitX - minGroupX).coerceAtLeast(64f)
    val maxScaledTitleW = (availableCenterW - collapsedAvatarSizePx - collapsedGapPx).coerceAtLeast(48f)
    val collapsedGroupW = collapsedAvatarSizePx + collapsedGapPx + (titleWidthPx * endTitleScale).coerceAtMost(maxScaledTitleW)
    val maxGroupX = (rightLimitX - collapsedGroupW).coerceAtLeast(minGroupX)
    val avatarEndX = ((viewportWidthPx - collapsedGroupW) * 0.5f).coerceIn(minGroupX, maxGroupX)
    val titleEndX = avatarEndX + collapsedAvatarSizePx + collapsedGapPx

    val avatarStartX = gutterPx
    val avatarStartY = statusTopPx + with(density) { 68.dp.toPx() }
    val avatarEndY = railCenterY - avatarSizePx * 0.5f

    val titleStartX = gutterPx + avatarSizePx + with(density) { 18.dp.toPx() }
    val titleMaxWidth =
        minOf(
            (viewportWidth - VibraDimens.Gutter * 2 - avatarSize - 18.dp).coerceAtLeast(120.dp),
            with(density) { (maxScaledTitleW / endTitleScale).toDp() }.coerceAtLeast(120.dp),
        )
    val titleStartY = avatarStartY + (avatarSizePx - titleHeightPx) * 0.5f
    val titleEndY = railCenterY - titleHeightPx * 0.5f

    val libraryTitleMaxWidth = with(density) { availableCenterW.toDp() }.coerceAtLeast(80.dp)
    val libraryTitleX = ((viewportWidthPx - libraryTitleWidthPx) * 0.5f).coerceIn(minGroupX, (rightLimitX - libraryTitleWidthPx).coerceAtLeast(minGroupX))
    val libraryTitleY = railCenterY - libraryTitleHeightPx * 0.5f

    val outline = rememberLiquidMorphShape(target = style.shape.polygon, speed = LiquidSpeed.Slow)
    val topBarInteractive by remember(scrollProgress, interactive) {
        derivedStateOf { interactive && scrollProgress() > 0.5f }
    }

    val swapBlurMax = VibraRevealTokens.SubtleBlur // 6.dp
    val swapBlurMaxPx = with(density) { swapBlurMax.toPx() }
    val swapBlurBleed = if (realBlur) blurBleedFor(swapBlurMax) else 0.dp
    val swapDriftPx = with(density) { 12.dp.toPx() }

    // Ensure layout bounds enclose the translated hero avatar (topPadding + 68 dp + 107 dp = 175 dp)
    // so parent graphicsLayer alpha fades during Profile <-> Stats transitions never clip the avatar
    // or username into an offscreen buffer smaller than the hero.
    Box(modifier = modifier.fillMaxWidth().heightIn(min = topPadding + 190.dp)) {
        val topEdgeBlur = rememberQuantizedEdgeBlur(scrollProgress)
        // Masked hardware top edge blur & smooth fade dissolving scrolled cards behind TopBar
        VibraEdgeFade(
            edge = EdgePosition.Top,
            height = topPadding + VibraBlurTokens.TopEdgeFadeReach,
            visibilityAlpha = scrollProgress,
        )

        // Slot 1 (Left): `< Back` glass pill that compacts to 48 dp circle on scroll
        Box(
            modifier =
                Modifier.offset {
                    IntOffset(gutterPx.roundToInt(), railTopPx.roundToInt())
                },
        ) {
            ProvideVibraBlurStack(addedBlur = topEdgeBlur) {
                VibraCollapsibleGlassPillButton(
                    text = stringResource(R.string.vibra_back),
                    icon = VibraIcons.Back,
                    onClick = onBack,
                    collapseProgress = scrollProgress,
                    expandedHeight = VibraDimens.TopBarButtonHeight,
                    compactSize = VibraDimens.TopBarButtonHeight,
                    iconSize = 18.dp,
                    enabled = interactive,
                    useRealBlur = true,
                )
            }
        }

        // Slot 3 (Right): Icon-only dark glass circular action button morphing `Edit` <-> `Create (+)`
        Box(
            modifier =
                Modifier
                    .align(Alignment.TopEnd)
                    .offset {
                        IntOffset((-gutterPx).roundToInt(), railTopPx.roundToInt())
                    },
        ) {
            ProvideVibraBlurStack(addedBlur = topEdgeBlur) {
                ProfileHeaderActionMorphButton(
                    inLibraryMode = inLibraryMode,
                    morphProgress = libraryModeProgress,
                    enabled = interactive,
                    onClick = {
                        if (inLibraryMode) {
                            haptics.confirm()
                            onCreatePlaylist()
                        } else {
                            haptics.tick()
                            onEdit()
                        }
                    },
                )
            }
        }

        // Morphing Avatar: outer graphicsLayer owns scroll morph (TransformOrigin(0f, 0.5f));
        // inner vibraUnboundedBlurLayer owns Library swap exit upward + unbounded blur (TileMode.DECAL).
        Box(
            modifier =
                Modifier
                    .size(avatarSize)
                    .graphicsLayer {
                        val t = scrollProgress().coerceIn(0f, 1f)
                        transformOrigin = TransformOrigin(0f, 0.5f)
                        translationX = lerpFloat(avatarStartX, avatarEndX, t)
                        translationY = lerpFloat(avatarStartY, avatarEndY, t)
                        val s = lerpFloat(1f, endAvatarScale, t)
                        scaleX = s
                        scaleY = s
                    }
                    .vibraUnboundedBlurLayer(bleed = swapBlurBleed) {
                        val libT = libraryModeProgress()
                        if (libT <= 0.001f) {
                            alpha = 1f
                            translationY = 0f
                            scaleX = 1f
                            scaleY = 1f
                            renderEffect = null
                        } else {
                            val outT = smootherstep((libT / 0.58f).coerceIn(0f, 1f))
                            transformOrigin = TransformOrigin.Center
                            alpha = (1f - outT).coerceIn(0f, 1f)
                            translationY = -swapDriftPx * outT
                            val s = 1f - 0.04f * outT
                            scaleX = s
                            scaleY = s
                            renderEffect =
                                if (realBlur && outT > 0.005f && outT < 0.995f) {
                                    cachedDetailBlurEffect(outT * swapBlurMaxPx)
                                } else {
                                    null
                                }
                        }
                    }
                    .avatarFlightSource(url = effectiveAvatar, shape = style.shape.polygon)
                    .clip(outline)
                    .background(Color(0xFF26262A))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        enabled = topBarInteractive && !inLibraryMode,
                        onClick = onExpandToHero,
                    ),
            contentAlignment = Alignment.Center,
        ) {
            if (effectiveAvatar != null) {
                VibraArtwork(
                    url = effectiveAvatar,
                    shape = RectangleShape,
                    sizePx = 360,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    painter = painterResource(VibraIcons.User),
                    contentDescription = null,
                    tint = VibraNoir.Accent,
                    modifier = Modifier.size(44.dp),
                )
            }
        }

        // Morphing Username: outer graphicsLayer preserves TransformOrigin(0f, 0.5f) scroll morph;
        // inner vibraUnboundedBlurLayer handles upward blur-exit; marquee pauses whenever hidden.
        Box(
            modifier =
                Modifier
                    .widthIn(max = titleMaxWidth)
                    .onSizeChanged {
                        titleWidthPx = it.width
                        titleHeightPx = it.height
                    }
                    .graphicsLayer {
                        val t = scrollProgress().coerceIn(0f, 1f)
                        transformOrigin = TransformOrigin(0f, 0.5f)
                        translationX = lerpFloat(titleStartX, titleEndX, t)
                        translationY = lerpFloat(titleStartY, titleEndY, t)
                        val s = lerpFloat(1f, endTitleScale, t)
                        scaleX = s
                        scaleY = s
                    }
                    .vibraUnboundedBlurLayer(bleed = swapBlurBleed) {
                        val libT = libraryModeProgress()
                        if (libT <= 0.001f) {
                            alpha = 1f
                            translationY = 0f
                            scaleX = 1f
                            scaleY = 1f
                            renderEffect = null
                        } else {
                            val outT = smootherstep((libT / 0.58f).coerceIn(0f, 1f))
                            transformOrigin = TransformOrigin.Center
                            alpha = (1f - outT).coerceIn(0f, 1f)
                            translationY = -swapDriftPx * outT
                            val s = 1f - 0.04f * outT
                            scaleX = s
                            scaleY = s
                            renderEffect =
                                if (realBlur && outT > 0.005f && outT < 0.995f) {
                                    cachedDetailBlurEffect(outT * swapBlurMaxPx)
                                } else {
                                    null
                                }
                        }
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        enabled = topBarInteractive && !inLibraryMode,
                        onClick = onExpandToHero,
                    )
                    .semantics { heading() },
        ) {
            VibraMarquee(
                text = effectiveName,
                style =
                    MaterialTheme.typography.headlineMedium.copy(
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 26.sp,
                    ),
                color = VibraNoir.Accent,
                paused = pauseMarquee,
            )
        }

        // Incoming Library Title in TopBar center slot: rises from below with unbounded de-blur to renderEffect = null
        Box(
            modifier =
                Modifier
                    .widthIn(max = libraryTitleMaxWidth)
                    .onSizeChanged {
                        libraryTitleWidthPx = it.width
                        libraryTitleHeightPx = it.height
                    }
                    .graphicsLayer {
                        translationX = libraryTitleX
                        translationY = libraryTitleY
                    }
                    .vibraUnboundedBlurLayer(bleed = swapBlurBleed) {
                        val libT = libraryModeProgress()
                        if (libT <= 0.001f) {
                            alpha = 0f
                            translationY = swapDriftPx
                            scaleX = 0.96f
                            scaleY = 0.96f
                            renderEffect = null
                        } else {
                            val inT = smootherstep(((libT - 0.22f) / 0.78f).coerceIn(0f, 1f))
                            transformOrigin = TransformOrigin.Center
                            alpha = inT
                            translationY = swapDriftPx * (1f - inT)
                            val s = 0.96f + 0.04f * inT
                            scaleX = s
                            scaleY = s
                            renderEffect =
                                if (realBlur && inT > 0.005f && inT < 0.995f) {
                                    cachedDetailBlurEffect((1f - inT) * swapBlurMaxPx)
                                } else {
                                    null
                                }
                        }
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        enabled = interactive && inLibraryMode,
                        onClick = onExpandToHero,
                    )
                    .then(if (inLibraryMode) Modifier.semantics { heading() } else Modifier.clearAndSetSemantics {}),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.filter_library),
                style =
                    MaterialTheme.typography.titleMedium.copy(
                        fontSize = 17.sp,
                        lineHeight = 21.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontStyle = FontStyle.Normal,
                    ),
                color = VibraNoir.Accent,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Icon-only circular dark glass TopBar action button (48 dp) that smoothly morphs its glyph
 * between `Edit` (pen) and `Create (+)` in the layer phase (`0` recompositions per frame).
 */
@Composable
private fun ProfileHeaderActionMorphButton(
    inLibraryMode: Boolean,
    morphProgress: () -> Float,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val fill = if (pressed && enabled) VibraNoir.TappedSurface else VibraNoir.Surface
    val cd = stringResource(if (inLibraryMode) R.string.vibra_menu_create else R.string.edit)
    val contentAlpha = if (enabled) 1f else 0.4f

    Box(
        modifier =
            modifier
                .size(VibraDimens.TopBarButtonHeight)
                .vibraPressScale(pressed && enabled, VibraPressScale.Icon)
                .vibraGlassSurface(
                    shape = CircleShape,
                    blurRadius = VibraBlurTokens.SurfaceBlur,
                    tint = fill,
                )
                .foundationClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick,
                )
                .semantics { contentDescription = cd },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(VibraIcons.PenBold),
            contentDescription = null,
            tint = VibraNoir.Accent.copy(alpha = contentAlpha),
            modifier =
                Modifier
                    .size(18.dp)
                    .graphicsLayer {
                        val t = morphProgress().coerceIn(0f, 1f)
                        val outT = smootherstep((t / 0.58f).coerceIn(0f, 1f))
                        alpha = (1f - outT).coerceIn(0f, 1f)
                        val s = lerpFloat(1f, 0.55f, outT)
                        scaleX = s
                        scaleY = s
                        rotationZ = -45f * outT
                    },
        )
        Icon(
            painter = painterResource(VibraIcons.Add),
            contentDescription = null,
            tint = VibraNoir.Accent.copy(alpha = contentAlpha),
            modifier =
                Modifier
                    .size(20.dp)
                    .graphicsLayer {
                        val t = morphProgress().coerceIn(0f, 1f)
                        val inT = smootherstep(((t - 0.20f) / 0.80f).coerceIn(0f, 1f))
                        alpha = inT.coerceIn(0f, 1f)
                        val s = lerpFloat(0.55f, 1f, inT)
                        scaleX = s
                        scaleY = s
                        rotationZ = 45f * (1f - inT)
                    },
        )
    }
}

private fun lerpFloat(
    start: Float,
    end: Float,
    fraction: Float,
): Float = start + (end - start) * fraction

private fun smootherstep(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return t * t * t * (t * (t * 6f - 15f) + 10f)
}

@Composable
private fun ProfileEditHeaderSection(
    style: ProfileStyleState,
    avatarUrl: String?,
    initialName: String,
    interactive: Boolean,
    onCancel: () -> Unit,
    onSaved: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = rememberVibraHaptics()
    var draftShape by remember { mutableStateOf(style.shape) }
    var draftName by remember { mutableStateOf(initialName) }
    var draftAvatarUri by remember { mutableStateOf(style.customAvatarUri) }
    var nameFocused by remember { mutableStateOf(false) }

    val previewAvatar = draftAvatarUri.ifBlank { avatarUrl }
    val previewOutline = rememberLiquidMorphShape(target = draftShape.polygon, speed = LiquidSpeed.Slow)

    val photoPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) {
                runCatching {
                    context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                draftAvatarUri = uri.toString()
            }
        }
    val launchPhotoPicker = {
        haptics.press()
        photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Topbar: [Cancel] ... [Save]
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VibraGlassPillButton(
                text = stringResource(android.R.string.cancel),
                icon = null,
                onClick = { if (interactive) onCancel() },
                height = VibraDimens.TopBarButtonHeight,
                interactive = interactive,
                useRealBlur = true,
            )
            VibraPrimaryWhiteButton(
                text = stringResource(R.string.save),
                onClick = {
                    if (!interactive) return@VibraPrimaryWhiteButton
                    style.setShape(draftShape)
                    style.setCustomName(draftName)
                    style.setCustomAvatarUri(draftAvatarUri)
                    onSaved()
                },
                height = VibraDimens.TopBarButtonHeight,
            )
        }

        // Centered 120 dp shaped avatar + 40 dp white edit pen badge
        Box(
            modifier =
                Modifier
                    .padding(top = 4.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        enabled = interactive,
                        role = Role.Button,
                        onClick = launchPhotoPicker,
                    ),
            contentAlignment = Alignment.TopEnd,
        ) {
            Box(
                modifier =
                    Modifier
                        .size(120.dp)
                        .clip(previewOutline)
                        .background(Color(0xFF26262A)),
                contentAlignment = Alignment.Center,
            ) {
                if (previewAvatar != null) {
                    VibraArtwork(
                        url = previewAvatar,
                        shape = RectangleShape,
                        sizePx = 480,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        painter = painterResource(VibraIcons.User),
                        contentDescription = null,
                        tint = VibraNoir.Accent,
                        modifier = Modifier.size(50.dp),
                    )
                }
            }
            Box(
                modifier =
                    Modifier
                        .offset(x = 6.dp, y = 30.dp)
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(VibraNoir.Accent)
                        .border(3.dp, Color(0xFF121214), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(VibraIcons.Pen),
                    contentDescription = stringResource(R.string.vibra_change_photo),
                    tint = Color(0xFF14141A),
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        Text(
            text = stringResource(R.string.vibra_change_photo),
            style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
            color = VibraNoir.Accent.copy(alpha = 0.82f),
            modifier =
                Modifier
                    .interactiveSurface(shape = CircleShape, enabled = interactive, role = Role.Button, onClick = launchPhotoPicker)
                    .padding(horizontal = 12.dp, vertical = 2.dp),
        )

        // Name glass field
        val fieldShape = LocalVibraRadii.current.glassCardShape
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .vibraGlassCard(
                        shape = fieldShape,
                        stroke = if (nameFocused) Color.White.copy(alpha = 0.60f) else VibraNoir.SurfaceStroke,
                    ).padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = stringResource(R.string.vibra_profile_name_label),
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
                color = Color.White.copy(alpha = 0.55f),
            )
            BasicTextField(
                value = draftName,
                onValueChange = { draftName = it },
                enabled = interactive,
                readOnly = !interactive,
                singleLine = true,
                textStyle =
                    MaterialTheme.typography.titleMedium.copy(
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = VibraNoir.Accent,
                    ),
                cursorBrush = SolidColor(VibraNoir.Accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth().onFocusChanged { nameFocused = it.isFocused },
            )
        }

        // Avatar shape selector (6 shapes in single row)
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .vibraGlassCard(shape = fieldShape)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.vibra_profile_avatar_shape),
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
                color = Color.White.copy(alpha = 0.55f),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FigmaEditProfileShapes.forEach { shape ->
                    val selected = shape == draftShape
                    val itemShape = shape.polygon.toShape()
                    val slotShape = LocalVibraRadii.current.glassRowShape
                    Box(
                        modifier =
                            Modifier
                                .size(48.dp)
                                .interactiveSurface(
                                    shape = slotShape,
                                    containerColor = if (selected) Color.White.copy(alpha = 0.16f) else Color.Transparent,
                                    enabled = interactive,
                                ) {
                                    haptics.press()
                                    draftShape = shape
                                }
                                .then(
                                    if (selected) {
                                        Modifier.border(1.2.dp, Color.White.copy(alpha = 0.50f), slotShape)
                                    } else {
                                        Modifier
                                    },
                                ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .size(28.dp)
                                    .clip(itemShape)
                                    .background(if (selected) VibraNoir.Accent else Color.White.copy(alpha = 0.52f)),
                        )
                    }
                }
            }
        }
    }
}

private val ProfileNoFontPadding = PlatformTextStyle(includeFontPadding = false)

@Composable
private fun QuickStatisticsBento(
    topArtistId: String?,
    topArtistName: String,
    topArtistThumb: String?,
    topArtistMinutes: Int,
    weekMinutes: Int,
    streakDays: Int,
    enabled: Boolean,
    windowSize: IntSize,
    statsExitProgress: () -> Float,
    onClick: (StatsCardBounds?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cardShape = LocalVibraRadii.current.glassCardShape
    val colors = VibraTheme.colors
    val pageFlight = LocalPageFlight.current
    val statsFlight = LocalStatsFlight.current
    val boundsHolder = remember { arrayOfNulls<Rect>(3) }

    fun currentBounds(): StatsCardBounds? {
        val h = boundsHolder[0] ?: return null
        val l = boundsHolder[1] ?: return null
        val s = boundsHolder[2] ?: return null
        return StatsCardBounds(h, l, s).takeIf { it.isValid() }
    }

    fun publishIfReady() {
        val b = currentBounds() ?: return
        statsFlight?.publishProfileBounds(b, windowSize, ownerEntryId = pageFlight?.entryId)
    }

    DisposableEffect(statsFlight, pageFlight) {
        onDispose { statsFlight?.clearProfileBoundsIfIdle(ownerEntryId = pageFlight?.entryId) }
    }

    val openAction = { onClick(currentBounds()) }
    val compactWeekDuration = remember(weekMinutes) { VibraStatsAnalytics.formatCompactDuration(weekMinutes) }
    val compactArtistDuration = remember(topArtistMinutes) { VibraStatsAnalytics.formatCompactDuration(topArtistMinutes) }
    val streakDaysPlural = pluralStringResource(R.plurals.vibra_stats_days_count, streakDays, streakDays)
    val consecutiveDaysPlural = pluralStringResource(R.plurals.vibra_stats_consecutive_days, streakDays)
    val (streakValue, streakSub) =
        StatsTextPolicy.streakCardPresentation(
            streakDays = streakDays,
            compact = true,
            daysPlural = streakDaysPlural,
            consecutiveDaysPlural = consecutiveDaysPlural,
        )
    val heroEyebrow =
        StatsTextPolicy.heroEyebrow(
            badgeLabel = stringResource(R.string.vibra_stats_number_one),
            titleLabel = stringResource(R.string.vibra_profile_your_number_one),
        )

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = 156.dp)
                .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Left wide card: Your #1 (sole spatial protagonist handing off to StatsFlightOverlay)
        TapBounceHost { heroBounce ->
        Box(
            modifier =
                Modifier
                    .weight(0.60f)
                    .fillMaxHeight()
                    .onGloballyPositioned { coords ->
                        boundsHolder[0] = pageFlight?.restBoundsInWindow(coords) ?: coords.boundsInWindow()
                        publishIfReady()
                    }
                    .graphicsLayer {
                        alpha = if (statsFlight?.isFlying() == true) 0f else 1f
                    }
                    .tapBounceLayer(if (enabled) heroBounce else null)
                    .vibraGlassCard(shape = cardShape)
                    .clickable(enabled = enabled, role = Role.Button, onClick = openAction),
            contentAlignment = Alignment.CenterStart,
        ) {
            TapBounceHostContent {
            OrganicAccentBackdrop(
                accentColor = { colors.accent },
                fillAlpha = 0.05f,
                strokeAlpha = 0.09f,
                modifier =
                    Modifier
                        .align(Alignment.CenterEnd)
                        .requiredSize(118.dp)
                        .graphicsLayer { translationX = 32.dp.toPx() },
            )
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OrganicArtistAvatar(
                    artworkUrl = topArtistThumb,
                    size = 84.dp,
                    sizePx = SmallArtworkPx,
                    entityKey = topArtistId ?: topArtistName,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = heroEyebrow,
                        style =
                            MaterialTheme.typography.labelLarge.copy(
                                fontSize = 13.sp,
                                lineHeight = 16.sp,
                                fontWeight = FontWeight.Medium,
                                fontStyle = FontStyle.Normal,
                                platformStyle = ProfileNoFontPadding,
                            ),
                        color = colors.muted,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val isTopArtistPlaceholder = topArtistId == null && topArtistMinutes <= 0
                    Text(
                        text = topArtistName,
                        style =
                            if (isTopArtistPlaceholder) {
                                MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    fontStyle = FontStyle.Normal,
                                    lineHeight = 18.sp,
                                    platformStyle = ProfileNoFontPadding,
                                )
                            } else {
                                MaterialTheme.typography.headlineSmall.copy(
                                    fontFamily = VibraDisplay,
                                    fontSize = 21.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontStyle = FontStyle.Normal,
                                    lineHeight = 24.sp,
                                    platformStyle = ProfileNoFontPadding,
                                )
                            },
                        color = if (isTopArtistPlaceholder) colors.secondary else colors.accent,
                        maxLines = if (isTopArtistPlaceholder) 3 else 1,
                        softWrap = isTopArtistPlaceholder,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (topArtistMinutes > 0) {
                        Text(
                            text = compactArtistDuration,
                            style =
                                MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 13.sp,
                                    lineHeight = 16.sp,
                                    fontWeight = FontWeight.Medium,
                                    fontStyle = FontStyle.Normal,
                                    fontFeatureSettings = "tnum",
                                    platformStyle = ProfileNoFontPadding,
                                ),
                            color = colors.secondary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            }
        }
        }

        // Right stacked: Listening + Streak (glide gently right & clear before Hero unfurls across)
        Column(
            modifier =
                Modifier
                    .weight(0.40f)
                    .fillMaxHeight()
                    .graphicsLayer {
                        val exit = statsExitProgress()
                        if (exit <= 0.001f) {
                            translationX = 0f
                            scaleX = 1f
                            scaleY = 1f
                            alpha = 1f
                        } else {
                            val offset = StatsTransitionChoreography.profileKpiOffsetFraction(exit)
                            transformOrigin = TransformOrigin.Center
                            translationX = 24.dp.toPx() * offset
                            val s = 1f - 0.07f * offset
                            scaleX = s
                            scaleY = s
                            alpha = StatsTransitionChoreography.profileKpiAlpha(exit)
                        }
                    },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StatsKpiTile(
                label = stringResource(R.string.vibra_listening_summary),
                value = compactWeekDuration,
                subtitle = stringResource(R.string.vibra_period_week),
                compact = true,
                onClick = openAction,
                clickEnabled = enabled,
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .onGloballyPositioned { coords ->
                            boundsHolder[1] = pageFlight?.restBoundsInWindow(coords) ?: coords.boundsInWindow()
                            publishIfReady()
                        },
            )

            StatsKpiTile(
                label = stringResource(R.string.vibra_profile_streak),
                value = streakValue,
                subtitle = streakSub,
                leadingIcon = VibraIcons.Fire,
                iconTint = if (streakDays > 0) colors.accent else colors.secondary,
                compact = true,
                onClick = openAction,
                clickEnabled = enabled,
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .onGloballyPositioned { coords ->
                            boundsHolder[2] = pageFlight?.restBoundsInWindow(coords) ?: coords.boundsInWindow()
                            publishIfReady()
                        },
            )
        }
    }
}
