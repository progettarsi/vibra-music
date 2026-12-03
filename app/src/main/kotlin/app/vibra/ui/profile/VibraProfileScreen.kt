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
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import app.vibra.ui.motion.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.ui.components.EdgePosition
import app.vibra.ui.components.LocalVibraHazeState
import app.vibra.ui.components.LocalVibraSharedBlur
import app.vibra.ui.components.VibraBlurRegion
import app.vibra.ui.components.rememberVibraSharedBlurLayer
import app.vibra.ui.components.vibraSharedBlurSource
import app.vibra.ui.components.LocalVibraModalHost
import app.vibra.ui.components.MediaCardKind
import app.vibra.ui.components.ProvideVibraBlurStack
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.VibraAlbumCover
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.VibraBlurredHeader
import app.vibra.ui.components.VibraEdgeFade
import app.vibra.ui.components.VibraElevation
import app.vibra.ui.components.VibraGlassIconButton
import app.vibra.ui.components.VibraGlassPillButton
import app.vibra.ui.components.VibraGridLinkCard
import app.vibra.ui.components.VibraLikedSongsCoverUri
import app.vibra.ui.components.VibraMarquee
import app.vibra.ui.components.VibraModalEntry
import app.vibra.ui.components.VibraPrimaryWhiteButton
import app.vibra.ui.components.VibraPullToRefresh
import app.vibra.ui.components.rememberQuantizedEdgeBlur
import app.vibra.ui.components.rememberVibraCollapsibleHeaderState
import app.vibra.ui.components.vibraCollapsibleHeaderPointerWatcher
import app.vibra.ui.components.vibraCollapsibleHeaderSpacer
import app.vibra.ui.components.vibraGlassCard
import app.vibra.ui.components.vibraGlassSurface
import app.vibra.ui.detail.VibraAutoDjBlurCrossfade
import app.vibra.ui.detail.VibraRevealTokens
import app.vibra.ui.components.vibraOuterShadow
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.home.HomeSongEntry
import app.vibra.ui.home.HomeSongsCard
import app.vibra.ui.library.LibraryData
import app.vibra.ui.library.VibraLibraryViewModel
import app.vibra.ui.library.rememberLibraryData
import app.vibra.ui.motion.LiquidSpeed
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.rememberLiquidMorphShape
import app.vibra.ui.navigation.rememberVibraItemActions
import app.vibra.ui.shell.VibraRoutes
import app.vibra.ui.shell.avatarFlightSource
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import java.text.NumberFormat
import kotlin.math.roundToInt
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.home.HomeAction
import moe.rukamori.archivetune.home.HomeScreenState
import moe.rukamori.archivetune.ui.screens.LOGIN_ROUTE
import moe.rukamori.archivetune.ui.screens.Screens
import moe.rukamori.archivetune.utils.makeTimeString
import moe.rukamori.archivetune.viewmodels.HomeViewModel

/*
 * ─────────────────────────────────────────────────────────────────────────────────────
 *  PROFILE (Figma 58773:1706, 59227:5537 edit, 59227:5613 connect, 59227:5677 account)
 * ─────────────────────────────────────────────────────────────────────────────────────
 *   • 2-tier sibling Haze architecture (backdropHaze -> glass cards, scrollFeedHaze -> topbar).
 *   • Profile Page: 107 dp shaped avatar + 36 sp Bold name, Connect + Edit buttons (53 dp),
 *     Quick Statistics bento (146 dp), Large Grid Library bento (176 dp + VibraGridLinkCard),
 *     and +songs grouped glass card.
 *   • Profile · edit: inline in-place transition with dimmed lower feed, Cancel/Save, 120 dp
 *     avatar + photo picker, Name glass field, and 6-shape Figma selector.
 *   • Profile · connect / account: bottom-anchored frosted glass dialogs via VibraModalHost.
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
    val topArtists by pageData.weekTopArtist.collectAsStateWithLifecycle()
    val weekSongs by pageData.weekSongs.collectAsStateWithLifecycle()
    val streakDays by pageData.streakDays.collectAsStateWithLifecycle()
    val library = rememberLibraryData(pageData)

    val bottomPadding = LocalPlayerAwareWindowInsets.current.asPaddingValues().calculateBottomPadding()
    val topPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val signedIn = accountName.isNotBlank()
    val effectiveName = style.customName.ifBlank { accountName }.ifBlank { stringResource(R.string.vibra_guest) }
    val effectiveAvatar = style.customAvatarUri.ifBlank { accountImage }

    var editing by rememberSaveable { mutableStateOf(false) }
    var showConnectModal by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val homeState by homeViewModel.screenState.collectAsStateWithLifecycle()
    val refreshing = (homeState as? HomeScreenState.Success)?.uiState?.isRefreshing == true

    val openStats = { if (!editing) navController.navigate(VibraRoutes.Stats) }
    val topArtist = topArtists.firstOrNull()
    val weekMinutes =
        remember(weekSongs) {
            (weekSongs.sumOf { it.timeListened ?: 0L } / 60_000L).toInt()
        }

    BackHandler(enabled = editing) { editing = false }

    if (showConnectModal) {
        if (signedIn) {
            ProfileAccountModal(
                accountName = effectiveName,
                avatarUrl = effectiveAvatar,
                onDismiss = { showConnectModal = false },
                onSwitchAccount = {
                    showConnectModal = false
                    navController.navigate(LOGIN_ROUTE)
                },
                onImportSpotify = {
                    showConnectModal = false
                    navController.navigate("settings/account")
                },
                onRestoreBackup = {
                    showConnectModal = false
                    navController.navigate("settings/backup_restore")
                },
                onDisconnect = {
                    showConnectModal = false
                    navController.navigate("settings/account")
                },
            )
        } else {
            ProfileConnectModal(
                onDismiss = { showConnectModal = false },
                onYouTubeSignIn = {
                    showConnectModal = false
                    navController.navigate(LOGIN_ROUTE)
                },
                onSpotifyConnect = {
                    showConnectModal = false
                    navController.navigate("settings/account")
                },
                onRestoreBackup = {
                    showConnectModal = false
                    navController.navigate("settings/backup_restore")
                },
            )
        }
    }

    val scrollFeedHaze = app.vibra.ui.components.rememberScreenHazeSource()
    val backdropBlur = rememberVibraSharedBlurLayer("ProfileBackdrop")
    val screenChromeBlur = rememberVibraSharedBlurLayer("ProfileChrome", region = VibraBlurRegion.TopStrip(200.dp))
    val morphDistance = 176.dp
    val headerState =
        rememberVibraCollapsibleHeaderState(
            listState = listState,
            morphDistance = morphDistance,
            enabled = !editing,
        )
    val contentDimAlpha by animateFloatAsState(
        targetValue = if (editing) 0.28f else 1f,
        animationSpec = VibraMotion.dialog(),
        label = "profileEditDim",
    )

    val heroAboveFeed by remember(headerState, editing) {
        derivedStateOf { !editing && headerState.progress < 0.015f }
    }
    val showBehindHero by remember(headerState, editing) {
        derivedStateOf { !editing && headerState.progress < 0.42f }
    }

    val backColor = VibraTheme.colors.back
    CompositionLocalProvider(LocalVibraHazeState provides scrollFeedHaze) {
        BoxWithConstraints(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(backColor)
                    .vibraCollapsibleHeaderPointerWatcher(headerState),
        ) {
            val viewportWidth = maxWidth

            // Layer 0 + 0.5 + 1 recorded ONCE into screenChromeBlur for Layer 2 TopBar
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .vibraSharedBlurSource(screenChromeBlur),
            ) {
            // Layer 0 (zIndex = 0f): Blurred avatar backdrop melting into Noir #171717
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .zIndex(0f)
                        .vibraSharedBlurSource(
                            layer = backdropBlur,
                            frozen = { headerState.progress >= 0.999f },
                        ),
            ) {
                val headerAvatarUrls = remember(effectiveAvatar) { listOf(effectiveAvatar) }
                val headerFallbackGradient = remember(backColor) { listOf(Color(0xFF393C5A), backColor) }
                VibraBlurredHeader(
                    imageUrls = headerAvatarUrls,
                    height = 390.dp,
                    tintAlpha = 0.36f,
                    blurRadius = 28,
                    fallbackGradientColors = headerFallbackGradient,
                )
            }

            // Layer 0.5: Hero Connect/Edit action row sampling shared backdropBlur
            if (showBehindHero) {
                val density = LocalDensity.current
                val gutterPx = with(density) { VibraDimens.Gutter.toPx() }
                val statusTopPx = with(density) { topPadding.toPx() }
                val actionsStartY = statusTopPx + with(density) { 187.dp.toPx() }
                val actionsEndY = actionsStartY - with(density) { 26.dp.toPx() }
                val actionsInteractive by remember(headerState) { derivedStateOf { headerState.progress < 0.08f } }
                val behindHeroBlurEnabled by remember(headerState) { derivedStateOf { headerState.progress < 0.40f } }
                CompositionLocalProvider(LocalVibraSharedBlur provides backdropBlur) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .zIndex(if (heroAboveFeed) 1.5f else 0f),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier =
                            Modifier
                                .offset {
                                    val t = headerState.progress.coerceIn(0f, 1f)
                                    IntOffset(gutterPx.roundToInt(), lerpFloat(actionsStartY, actionsEndY, t).roundToInt())
                                }.graphicsLayer {
                                    val t = headerState.progress.coerceIn(0f, 1f)
                                    alpha = (1f - t * 2.6f).coerceIn(0f, 1f)
                                },
                    ) {
                        VibraGlassPillButton(
                            text = if (signedIn) stringResource(R.string.account) else stringResource(R.string.vibra_connect),
                            icon = VibraIcons.Login,
                            height = 53.dp,
                            iconSize = 20.dp,
                            useRealBlur = behindHeroBlurEnabled,
                            interactive = actionsInteractive,
                            onClick = { showConnectModal = true },
                        )
                        VibraGlassIconButton(
                            icon = VibraIcons.PenBold,
                            contentDescription = stringResource(R.string.vibra_edit_profile),
                            size = 53.dp,
                            iconSize = 20.dp,
                            useRealBlur = behindHeroBlurEnabled,
                            interactive = actionsInteractive,
                            onClick = { editing = true },
                        )
                    }
                }
                }
            }

            // Layer 1 (zIndex = 1f): Scrolling profile feed sampling shared backdropBlur
            CompositionLocalProvider(LocalVibraSharedBlur provides backdropBlur) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .zIndex(1f),
            ) {
                VibraPullToRefresh(
                    isRefreshing = refreshing && !editing,
                    onRefresh = { homeViewModel.onAction(HomeAction.Refresh) },
                ) { travel, _ ->
                    LazyColumn(
                        state = listState,
                        userScrollEnabled = !editing,
                        contentPadding =
                            PaddingValues(
                                start = VibraDimens.Gutter,
                                end = VibraDimens.Gutter,
                                top = topPadding,
                                bottom = bottomPadding + 20.dp,
                            ),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .nestedScroll(headerState.nestedScrollConnection)
                                .then(travel),
                    ) {
                        // 1. Dynamic header spacer in view mode (0 recompositions!), or inline Profile · edit
                        item(key = "profile_header") {
                            VibraAutoDjBlurCrossfade(
                                targetState = editing,
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.TopCenter,
                                maxBlur = VibraRevealTokens.SubtleBlur,
                                drift = VibraRevealTokens.SubtleDrift,
                                durationMs = VibraRevealTokens.FastCrossfadeDurationMs,
                            ) { isEditing ->
                                if (isEditing) {
                                    ProfileEditHeaderSection(
                                        style = style,
                                        avatarUrl = effectiveAvatar,
                                        initialName = effectiveName,
                                        onCancel = { editing = false },
                                        onSaved = { editing = false },
                                    )
                                } else {
                                    Spacer(
                                        Modifier
                                            .fillMaxWidth()
                                            .vibraCollapsibleHeaderSpacer(
                                                state = headerState,
                                                compactHeight = 72.dp,
                                                morphDistance = morphDistance,
                                            ),
                                    )
                                }
                            }
                        }

                        // 2. Quick Statistics Bento (146 dp — Figma 58771:1371)
                        item(key = "profile_quick_stats") {
                            QuickStatisticsBento(
                                topArtistName = topArtist?.title ?: stringResource(R.string.vibra_no_favourite_yet),
                                topArtistThumb = topArtist?.thumbnailUrl,
                                topArtistMinutes = ((topArtist?.timeListened ?: 0) / 60_000.0).roundToInt(),
                                weekMinutes = weekMinutes,
                                streakDays = streakDays,
                                enabled = !editing,
                                onClick = openStats,
                                modifier = Modifier.graphicsLayer { alpha = contentDimAlpha },
                            )
                        }

                        // 3. Large Grid Library Bento (176 dp — Figma 59500:7189 + VibraGridLinkCard)
                        item(key = "profile_library_bento") {
                            ProfileLibraryBento(
                                library = library,
                                enabled = !editing,
                                navController = navController,
                                modifier = Modifier.graphicsLayer { alpha = contentDimAlpha },
                            )
                        }

                        // 4. +songs grouped glass card (NO section header above — exact Figma 1:1)
                        val profileSongs = library.onRepeat.ifEmpty { library.likedSongs }.take(6)
                        if (profileSongs.isNotEmpty()) {
                            item(key = "profile_songs_card") {
                                val entries =
                                    remember(profileSongs) {
                                        profileSongs.mapIndexed { index, song ->
                                            HomeSongEntry(
                                                id = song.id,
                                                title = song.song.title,
                                                artist = song.artists.joinToString { it.name },
                                                duration =
                                                    song.song.duration
                                                        .takeIf { it > 0 }
                                                        ?.let { makeTimeString(it * 1000L) },
                                                artworkUrl = song.song.thumbnailUrl,
                                                onClick = { if (!editing) actions.playSongs(profileSongs, index, null) },
                                                onLongClick = { if (!editing) actions.showMenu(song) },
                                                isExplicit = song.song.explicit,
                                            )
                                        }
                                    }
                                HomeSongsCard(
                                    songs = entries,
                                    modifier = Modifier.graphicsLayer { alpha = contentDimAlpha },
                                )
                            }
                        }
                    }
                }
        }
        }
        }

            // Layer 2 (zIndex = 2f): Choreographed Morphing Profile Header
            if (!editing) {
                CompositionLocalProvider(LocalVibraSharedBlur provides screenChromeBlur) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .zIndex(2f),
                ) {
                    MorphingProfileHeader(
                        viewportWidth = viewportWidth,
                        topPadding = topPadding,
                        style = style,
                        effectiveName = effectiveName,
                        effectiveAvatar = effectiveAvatar,
                        scrollProgress = { headerState.progress.coerceIn(0f, 1f) },
                        onBack = { navController.navigateUp() },
                        onExpandToHero = { headerState.expandToHero() },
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
    onBack: () -> Unit,
    onExpandToHero: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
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

    var backWidthPx by remember { mutableIntStateOf(0) }
    var titleWidthPx by remember { mutableIntStateOf(0) }
    var titleHeightPx by remember { mutableIntStateOf(0) }

    val endTitleScale = 15f / 22f // 22 sp Bold in hero -> 15 sp in structured TopBar rail
    val collapsedGapPx = with(density) { 8.dp.toPx() }
    val minSlotGapPx = with(density) { 12.dp.toPx() }

    // Computed exact 3-slot horizontal coordinates on the TopBar rail (centered when room allows,
    // strictly cleared by 12 dp from compacted `< Back` circle and right gutter for longer usernames).
    val compactBackPx = with(density) { VibraDimens.TopBarButtonHeight.toPx() }
    val minGroupX = gutterPx + compactBackPx + minSlotGapPx
    val availableCenterW = (viewportWidthPx - gutterPx - minGroupX).coerceAtLeast(64f)
    val maxScaledTitleW = (availableCenterW - collapsedAvatarSizePx - collapsedGapPx).coerceAtLeast(48f)
    val collapsedGroupW = collapsedAvatarSizePx + collapsedGapPx + (titleWidthPx * endTitleScale).coerceAtMost(maxScaledTitleW)
    val maxGroupX = (viewportWidthPx - gutterPx - collapsedGroupW).coerceAtLeast(minGroupX)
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

    val outline = rememberLiquidMorphShape(target = style.shape.polygon, speed = LiquidSpeed.Slow)
    val topBarInteractive by remember(scrollProgress) {
        derivedStateOf { scrollProgress() > 0.5f }
    }

    Box(modifier = modifier.fillMaxWidth()) {
        val topEdgeBlur = rememberQuantizedEdgeBlur(scrollProgress)
        // Masked hardware top edge blur & 6-stop smooth fade dissolving scrolled cards behind TopBar
        VibraEdgeFade(
            edge = EdgePosition.Top,
            height = topPadding + VibraBlurTokens.TopEdgeFadeReach,
            visibilityAlpha = scrollProgress,
        )

        // Slot 1 (Left): `< Back` glass pill that compacts to 48 dp circle on scroll
        Box(
            modifier =
                Modifier
                    .onSizeChanged { backWidthPx = it.width }
                    .offset {
                        IntOffset(gutterPx.roundToInt(), railTopPx.roundToInt())
                    },
        ) {
            ProvideVibraBlurStack(addedBlur = topEdgeBlur) {
                app.vibra.ui.components.VibraCollapsibleGlassPillButton(
                    text = stringResource(R.string.vibra_back),
                    icon = VibraIcons.Back,
                    onClick = onBack,
                    collapseProgress = scrollProgress,
                    expandedHeight = VibraDimens.TopBarButtonHeight,
                    compactSize = VibraDimens.TopBarButtonHeight,
                    iconSize = 18.dp,
                    useRealBlur = true,
                )
            }
        }

        // Morphing Avatar: 107 dp hero -> 28 dp on TopBar rail beside username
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
                    }.avatarFlightSource(url = effectiveAvatar, shape = style.shape.polygon)
                    .clip(outline)
                    .background(Color(0xFF26262A))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        enabled = topBarInteractive,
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
                    painter = painterResource(R.drawable.person),
                    contentDescription = null,
                    tint = VibraNoir.Accent,
                    modifier = Modifier.size(44.dp),
                )
            }
        }

        // Morphing Username: 22 sp Bold (compact enough for longer names) -> 15 sp in TopBar rail
        VibraMarquee(
            text = effectiveName,
            style =
                MaterialTheme.typography.headlineMedium.copy(
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 26.sp,
                ),
            color = VibraNoir.Accent,
            modifier =
                Modifier
                    .widthIn(max = titleMaxWidth)
                    .onSizeChanged {
                        titleWidthPx = it.width
                        titleHeightPx = it.height
                    }.graphicsLayer {
                        val t = scrollProgress().coerceIn(0f, 1f)
                        transformOrigin = TransformOrigin(0f, 0.5f)
                        translationX = lerpFloat(titleStartX, titleEndX, t)
                        translationY = lerpFloat(titleStartY, titleEndY, t)
                        val s = lerpFloat(1f, endTitleScale, t)
                        scaleX = s
                        scaleY = s
                    }.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        enabled = topBarInteractive,
                        onClick = onExpandToHero,
                    ).semantics { heading() },
        )
    }
}

private fun lerpFloat(
    start: Float,
    end: Float,
    fraction: Float,
): Float = start + (end - start) * fraction

@Composable
private fun ProfileEditHeaderSection(
    style: ProfileStyleState,
    avatarUrl: String?,
    initialName: String,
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
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp),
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
                onClick = onCancel,
                height = VibraDimens.TopBarButtonHeight,
                useRealBlur = true,
            )
            VibraPrimaryWhiteButton(
                text = stringResource(R.string.save),
                onClick = {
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
                        painter = painterResource(R.drawable.person),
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
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = launchPhotoPicker)
                    .padding(horizontal = 12.dp, vertical = 2.dp),
        )

        // Name glass field (Figma Node 59227:5601)
        val fieldShape = app.vibra.ui.theme.LocalVibraRadii.current.glassCardShape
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

        // Avatar shape selector (Figma Node 59320:5770 — 6 shapes in single row)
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
                    val slotShape = app.vibra.ui.theme.LocalVibraRadii.current.glassRowShape
                    Box(
                        modifier =
                            Modifier
                                .size(48.dp)
                                .clip(slotShape)
                                .background(if (selected) Color.White.copy(alpha = 0.16f) else Color.Transparent)
                                .then(
                                    if (selected) {
                                        Modifier.border(1.2.dp, Color.White.copy(alpha = 0.50f), slotShape)
                                    } else {
                                        Modifier
                                    },
                                ).clickable {
                                    haptics.press()
                                    draftShape = shape
                                },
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

@Composable
private fun QuickStatisticsBento(
    topArtistName: String,
    topArtistThumb: String?,
    topArtistMinutes: Int,
    weekMinutes: Int,
    streakDays: Int,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cardShape = app.vibra.ui.theme.LocalVibraRadii.current.glassCardShape
    val artistShape = MaterialShapes.Cookie9Sided.toShape()
    val formattedTotal = remember(topArtistMinutes) { NumberFormat.getIntegerInstance().format(topArtistMinutes) }

    Row(
        modifier = modifier.fillMaxWidth().height(146.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Left wide card: Your #1
        Box(modifier = Modifier.weight(0.685f).fillMaxHeight()) {
            app.vibra.ui.motion.ExpansionSourceHost { expansionMod ->
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .then(expansionMod)
                            .vibraGlassCard(shape = cardShape)
                            .clickable(enabled = enabled, role = Role.Button, expansionShape = cardShape, onClick = onClick)
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier.size(94.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (topArtistThumb != null) {
                        VibraArtwork(
                            url = topArtistThumb,
                            shape = artistShape,
                            sizePx = SmallArtworkPx,
                            modifier = Modifier.size(94.dp),
                        )
                    } else {
                        Box(
                            modifier = Modifier.size(94.dp).clip(artistShape).background(Color(0xFF28282C)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.person),
                                contentDescription = null,
                                tint = VibraNoir.Secondary,
                                modifier = Modifier.size(30.dp),
                            )
                        }
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.vibra_profile_your_number_one),
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium),
                        color = Color.White.copy(alpha = 0.70f),
                        maxLines = 1,
                    )
                    Text(
                        text = topArtistName,
                        style =
                            MaterialTheme.typography.headlineSmall.copy(
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold,
                                fontStyle = FontStyle.Italic,
                                lineHeight = 27.sp,
                            ),
                        color = VibraNoir.Accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (topArtistMinutes > 0) {
                        Text(
                            text = stringResource(R.string.vibra_profile_min_total, formattedTotal),
                            style =
                                MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 14.sp,
                                    fontStyle = FontStyle.Italic,
                                ),
                            color = Color.White.copy(alpha = 0.70f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        }
        }

        // Right stacked: Listening + Streak
        Column(
            modifier = Modifier.weight(0.315f).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                app.vibra.ui.motion.ExpansionSourceHost { expansionMod ->
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .then(expansionMod)
                                .vibraGlassCard(shape = cardShape)
                                .clickable(enabled = enabled, role = Role.Button, expansionShape = cardShape, onClick = onClick)
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = stringResource(R.string.vibra_listening_summary),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                                color = Color.White.copy(alpha = 0.70f),
                                maxLines = 1,
                            )
                            Text(
                                text = "$weekMinutes",
                                style =
                                    MaterialTheme.typography.headlineSmall.copy(
                                        fontSize = 24.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontStyle = FontStyle.Italic,
                                        lineHeight = 26.sp,
                                    ),
                                color = VibraNoir.Accent,
                                textAlign = TextAlign.Center,
                            )
                            Text(
                                text = stringResource(R.string.vibra_min_this_week),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                                color = Color.White.copy(alpha = 0.70f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                app.vibra.ui.motion.ExpansionSourceHost { expansionMod ->
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .then(expansionMod)
                                .vibraGlassCard(shape = cardShape)
                                .clickable(enabled = enabled, role = Role.Button, expansionShape = cardShape, onClick = onClick)
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = stringResource(R.string.vibra_profile_streak),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                                color = Color.White.copy(alpha = 0.70f),
                                maxLines = 1,
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    painter = painterResource(VibraIcons.Fire),
                                    contentDescription = null,
                                    tint = if (streakDays > 0) VibraNoir.Accent else VibraNoir.Secondary,
                                    modifier = Modifier.size(17.dp),
                                )
                                Text(
                                    text = "$streakDays",
                                    style =
                                        MaterialTheme.typography.headlineSmall.copy(
                                            fontSize = 24.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontStyle = FontStyle.Italic,
                                            lineHeight = 26.sp,
                                        ),
                                    color = VibraNoir.Accent,
                                )
                            }
                            Text(
                                text = stringResource(R.string.vibra_days_in_a_row),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                                color = Color.White.copy(alpha = 0.70f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileLibraryBento(
    library: LibraryData,
    enabled: Boolean,
    navController: NavController,
    modifier: Modifier = Modifier,
) {
    val openLibrary = { if (enabled) navController.navigate(Screens.Library.route) }
    val firstPlaylist = library.playlists.firstOrNull()
    val primaryTitle = firstPlaylist?.playlist?.name ?: stringResource(R.string.liked)
    val primaryThumb =
        firstPlaylist?.thumbnails?.firstOrNull()
            ?: if (library.likedSongs.isNotEmpty()) VibraLikedSongsCoverUri else null
    val primaryClick: () -> Unit = {
        if (enabled) {
            if (firstPlaylist != null) {
                navController.navigate("local_playlist/${firstPlaylist.id}")
            } else {
                navController.navigate("auto_playlist/liked")
            }
        }
    }

    val smallArtUrls =
        remember(library) {
            buildList {
                library.playlists.drop(1).forEach { pl ->
                    pl.thumbnails.firstOrNull()?.let { add(it to { navController.navigate("local_playlist/${pl.id}") }) }
                }
                library.albums.forEach { album ->
                    album.album.thumbnailUrl?.let { add(it to { navController.navigate("album/${album.id}") }) }
                }
                if (library.likedSongs.isNotEmpty() && firstPlaylist != null) {
                    add(VibraLikedSongsCoverUri to { navController.navigate("auto_playlist/liked") })
                }
            }
        }
    val cell1 = smallArtUrls.getOrNull(0)
    val cell2 = smallArtUrls.getOrNull(1)
    val linkUrls =
        remember(library) {
            (library.playlists.flatMap { it.thumbnails } + library.albums.mapNotNull { it.album.thumbnailUrl })
                .distinct()
                .drop(2)
                .take(2)
                .ifEmpty { listOf(primaryThumb, cell1?.first) }
        }

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Left square 1:1 (176 dp scale): Primary Playlist / Liked Songs
        VibraAlbumCover(
            title = primaryTitle,
            subtitle = null,
            artworkUrl = primaryThumb,
            onClick = primaryClick,
            kind = MediaCardKind.Playlist,
            compact = false,
            cornerRadius = VibraDimens.GlassRadius,
            titleSize = 16.sp,
            modifier = Modifier.weight(1f),
        )

        // Right 1:1 column: top 2 compact covers + bottom wide `grid · link` ("Your library ->")
        Column(
            modifier = Modifier.weight(1f).aspectRatio(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().weight(1f),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                VibraAlbumCover(
                    title = "",
                    subtitle = null,
                    artworkUrl = cell1?.first,
                    onClick = { if (enabled) (cell1?.second?.invoke() ?: openLibrary()) },
                    kind = MediaCardKind.Album,
                    compact = true,
                    cornerRadius = VibraDimens.GlassRadius,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
                VibraAlbumCover(
                    title = "",
                    subtitle = null,
                    artworkUrl = cell2?.first,
                    onClick = { if (enabled) (cell2?.second?.invoke() ?: openLibrary()) },
                    kind = MediaCardKind.Album,
                    compact = true,
                    cornerRadius = VibraDimens.GlassRadius,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
            VibraGridLinkCard(
                label = stringResource(R.string.vibra_your_library),
                onClick = openLibrary,
                artworkUrls = linkUrls,
                cornerRadius = VibraDimens.GlassRadius,
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        }
    }
}

@Composable
private fun ProfileConnectModal(
    onDismiss: () -> Unit,
    onYouTubeSignIn: () -> Unit,
    onSpotifyConnect: () -> Unit,
    onRestoreBackup: () -> Unit,
) {
    val modalHost = LocalVibraModalHost.current ?: return
    val logoBoxShape = app.vibra.ui.theme.adaptiveRoundedCornerShape(13.dp)

    DisposableEffect(Unit) {
        modalHost.show(
            VibraModalEntry(
                id = "profile_connect",
                alignment = Alignment.BottomCenter,
                onDismiss = onDismiss,
                content = {
                    app.vibra.ui.components.VibraDialogSheet {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(app.vibra.ui.components.VibraDialogTokens.SectionGap),
                        ) {
                            // Header
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier =
                                        Modifier
                                            .size(52.dp)
                                            .clip(logoBoxShape)
                                            .background(VibraTheme.colors.back)
                                            .border(1.dp, VibraNoir.SurfaceStroke, logoBoxShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        painter = painterResource(VibraIcons.VibraLogo),
                                        contentDescription = null,
                                        tint = VibraNoir.Accent,
                                        modifier = Modifier.size(width = 34.dp, height = 24.dp),
                                    )
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.vibra_profile_connect_title),
                                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
                                        color = VibraNoir.Accent,
                                    )
                                    Text(
                                        text = stringResource(R.string.vibra_profile_connect_subtitle),
                                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium),
                                        color = VibraNoir.Muted,
                                    )
                                }
                            }

                            // Methods stacked glass group
                            app.vibra.ui.components.VibraDialogSection(
                                contentPadding = PaddingValues(vertical = 4.dp),
                            ) {
                                ModalConnectRow(
                                    icon = VibraIcons.Headphones,
                                    title = stringResource(R.string.vibra_profile_ytm_title),
                                    subtitle = stringResource(R.string.vibra_profile_ytm_subtitle),
                                    onClick = onYouTubeSignIn,
                                )
                                ModalDivider(startInset = 68.dp)
                                ModalConnectRow(
                                    icon = VibraIcons.MusicNote,
                                    title = stringResource(R.string.vibra_profile_spotify_title),
                                    subtitle = stringResource(R.string.vibra_profile_spotify_subtitle),
                                    onClick = onSpotifyConnect,
                                )
                                ModalDivider(startInset = 68.dp)
                                ModalConnectRow(
                                    icon = VibraIcons.Folder,
                                    title = stringResource(R.string.vibra_profile_backup_title),
                                    subtitle = stringResource(R.string.vibra_profile_backup_subtitle),
                                    onClick = onRestoreBackup,
                                )
                            }

                            // Cancel stacked glass pill
                            app.vibra.ui.components.VibraDialogPillButton(
                                onClick = onDismiss,
                                primary = false,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(text = stringResource(android.R.string.cancel))
                            }
                        }
                    }
                },
            ),
        )
        onDispose { modalHost.dismiss("profile_connect") }
    }
}

@Composable
private fun ProfileAccountModal(
    accountName: String,
    avatarUrl: String?,
    onDismiss: () -> Unit,
    onSwitchAccount: () -> Unit,
    onImportSpotify: () -> Unit,
    onRestoreBackup: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val modalHost = LocalVibraModalHost.current ?: return

    DisposableEffect(accountName, avatarUrl) {
        modalHost.show(
            VibraModalEntry(
                id = "profile_account",
                alignment = Alignment.BottomCenter,
                onDismiss = onDismiss,
                content = {
                    app.vibra.ui.components.VibraDialogSheet {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(app.vibra.ui.components.VibraDialogTokens.SectionGap),
                        ) {
                            // Header
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                VibraArtwork(
                                    url = avatarUrl,
                                    shape = CircleShape,
                                    sizePx = SmallArtworkPx,
                                    fallbackIcon = R.drawable.person,
                                    modifier = Modifier.size(52.dp).border(1.dp, VibraNoir.SurfaceStroke, CircleShape),
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = accountName,
                                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
                                        color = VibraNoir.Accent,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = stringResource(R.string.vibra_profile_connected_ytm),
                                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium),
                                        color = VibraNoir.Muted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }

                            // Options stacked glass group
                            app.vibra.ui.components.VibraDialogSection(
                                contentPadding = PaddingValues(vertical = 4.dp),
                            ) {
                                ModalOptionRow(
                                    title = stringResource(R.string.vibra_profile_switch_account),
                                    subtitle = null,
                                    showChevron = true,
                                    titleColor = VibraNoir.Accent,
                                    onClick = onSwitchAccount,
                                )
                                ModalDivider(startInset = 16.dp)
                                ModalOptionRow(
                                    title = stringResource(R.string.vibra_profile_import_spotify),
                                    subtitle = stringResource(R.string.vibra_profile_import_spotify_sub),
                                    showChevron = true,
                                    titleColor = VibraNoir.Accent,
                                    onClick = onImportSpotify,
                                )
                                ModalDivider(startInset = 16.dp)
                                ModalOptionRow(
                                    title = stringResource(R.string.vibra_profile_restore_backup),
                                    subtitle = stringResource(R.string.vibra_profile_restore_backup_sub),
                                    showChevron = true,
                                    titleColor = VibraNoir.Accent,
                                    onClick = onRestoreBackup,
                                )
                                ModalDivider(startInset = 16.dp)
                                ModalOptionRow(
                                    title = stringResource(R.string.vibra_profile_disconnect),
                                    subtitle = null,
                                    showChevron = false,
                                    titleColor = VibraNoir.Danger,
                                    onClick = onDisconnect,
                                )
                            }
                        }
                    }
                },
            ),
        )
        onDispose { modalHost.dismiss("profile_account") }
    }
}

@Composable
private fun ModalConnectRow(
    @DrawableRes icon: Int,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    val iconShape = app.vibra.ui.theme.adaptiveRoundedCornerShape(13.dp)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onClick)
                .padding(start = 12.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(44.dp).clip(iconShape).background(VibraNoir.SurfaceStroke),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = VibraNoir.Accent,
                modifier = Modifier.size(22.dp),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                color = VibraNoir.Accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium),
                color = Color.White.copy(alpha = 0.55f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            painter = painterResource(VibraIcons.ChevronRight),
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.65f),
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun ModalOptionRow(
    title: String,
    subtitle: String?,
    showChevron: Boolean,
    titleColor: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(56.dp)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(start = 16.dp, end = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                color = titleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium),
                    color = Color.White.copy(alpha = 0.55f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (showChevron) {
            Icon(
                painter = painterResource(VibraIcons.ChevronRight),
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.65f),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun ModalDivider(startInset: androidx.compose.ui.unit.Dp) {
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(start = startInset)
                .height(0.5.dp)
                .background(VibraNoir.HairlineDivider),
    )
}
