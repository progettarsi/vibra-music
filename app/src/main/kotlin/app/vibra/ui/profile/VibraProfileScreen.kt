/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)

package app.vibra.ui.profile

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.ui.components.LocalVibraModalHost
import app.vibra.ui.components.RowBackground
import app.vibra.ui.components.RowDurationText
import app.vibra.ui.components.RowSubtitleText
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraBlurredHeader
import app.vibra.ui.components.VibraFloatingTopBar
import app.vibra.ui.components.VibraGlassCard
import app.vibra.ui.components.VibraGlassPillButton
import app.vibra.ui.components.VibraModalEntry
import app.vibra.ui.components.VibraPrimaryWhiteButton
import app.vibra.ui.components.VibraPullToRefresh
import app.vibra.ui.components.VibraRow
import app.vibra.ui.components.VibraSectionHeader
import app.vibra.ui.components.VibraTextField
import app.vibra.ui.components.vibraGlassCard
import app.vibra.ui.components.vibraGlassItems
import app.vibra.ui.components.vibraGroupedGlassItem
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.library.VibraLibraryViewModel
import app.vibra.ui.library.rememberLibraryData
import app.vibra.ui.motion.LiquidSpeed
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.rememberLiquidMorphShape
import app.vibra.ui.navigation.rememberVibraItemActions
import app.vibra.ui.shell.VibraRoutes
import app.vibra.ui.shell.avatarFlightSource
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTextStyles
import kotlin.math.roundToInt
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.home.HomeAction
import moe.rukamori.archivetune.home.HomeScreenState
import moe.rukamori.archivetune.ui.screens.LOGIN_ROUTE
import moe.rukamori.archivetune.ui.screens.Screens
import moe.rukamori.archivetune.utils.makeTimeString
import moe.rukamori.archivetune.viewmodels.HomeViewModel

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
    var editing by rememberSaveable { mutableStateOf(false) }
    var showConnectModal by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val homeState by homeViewModel.screenState.collectAsStateWithLifecycle()
    val refreshing = (homeState as? HomeScreenState.Success)?.uiState?.isRefreshing == true

    val openStats = { navController.navigate(VibraRoutes.Stats) }
    val topArtist = topArtists.firstOrNull()
    val weekMinutes = (weekSongs.sumOf { it.timeListened ?: 0L } / 60_000L).toInt()
    val radii = LocalVibraRadii.current
    val profileAccent = style.color.takeIf { it != app.vibra.ui.theme.VibraPalette.Seed } ?: VibraNoir.Accent

    if (showConnectModal) {
        ProfileConnectModal(
            signedIn = signedIn,
            accountName = accountName,
            onDismiss = { showConnectModal = false },
            onYouTubeSignIn = {
                showConnectModal = false
                navController.navigate(LOGIN_ROUTE)
            },
            onOpenAccounts = {
                showConnectModal = false
                navController.navigate("settings/account")
            },
            onOpenBackup = {
                showConnectModal = false
                navController.navigate("settings/backup_restore")
            },
        )
    }

    Box(modifier = Modifier.fillMaxSize().background(VibraNoir.Back)) {
        // Pre-blurred avatar header melting into #171717
        VibraBlurredHeader(
            imageUrls = listOf(accountImage),
            height = 300.dp,
            fallbackGradientColors = listOf(profileAccent.copy(alpha = 0.22f), VibraNoir.Back),
        )

        VibraPullToRefresh(
            isRefreshing = refreshing,
            onRefresh = { homeViewModel.onAction(HomeAction.Refresh) },
        ) { travel, _ ->
            LazyColumn(
                state = listState,
                contentPadding =
                    PaddingValues(
                        start = VibraDimens.Gutter,
                        end = VibraDimens.Gutter,
                        top = topPadding + 78.dp,
                        bottom = bottomPadding + 20.dp,
                    ),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = travel.fillMaxSize(),
            ) {
                // Horizontal identity row: [Shaped Avatar 76dp] + [Name 36sp Bold]
                item(key = "profile_identity") {
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            val outline = rememberLiquidMorphShape(target = style.shape.polygon, speed = LiquidSpeed.Slow)
                            Box(
                                modifier =
                                    Modifier
                                        .size(76.dp)
                                        .avatarFlightSource(url = accountImage, shape = style.shape.polygon)
                                        .clip(outline)
                                        .background(Color(0xFF26262A)),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (accountImage != null) {
                                    VibraArtwork(
                                        url = accountImage,
                                        shape = androidx.compose.ui.graphics.RectangleShape,
                                        sizePx = 360,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    Icon(
                                        painter = painterResource(R.drawable.person),
                                        contentDescription = null,
                                        tint = VibraNoir.Accent,
                                        modifier = Modifier.size(34.dp),
                                    )
                                }
                            }
                            Text(
                                text = accountName.ifBlank { stringResource(R.string.vibra_guest) },
                                style = MaterialTheme.typography.displaySmall,
                                color = VibraNoir.Accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).semantics { heading() },
                            )
                        }

                        // Action row: [ -> Connect ] [ Edit ]
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            VibraGlassPillButton(
                                text = if (signedIn) stringResource(R.string.account) else stringResource(R.string.vibra_connect),
                                icon = VibraIcons.Login,
                                onClick = { showConnectModal = true },
                            )
                            VibraGlassPillButton(
                                text = stringResource(R.string.edit),
                                icon = VibraIcons.PenBold,
                                onClick = { editing = true },
                            )
                        }
                    }
                }

                // QuickStatistics Bento (58771:1371)
                item(key = "profile_quick_stats") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        // Left wide card: Your #1
                        VibraGlassCard(
                            modifier =
                                Modifier
                                    .weight(1.15f)
                                    .height(172.dp)
                                    .clickable(role = Role.Button, onClick = openStats),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxSize().padding(14.dp),
                                verticalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = stringResource(R.string.vibra_your_number_one),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = VibraNoir.Secondary,
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    val artistShape = MaterialShapes.Cookie9Sided.toShape()
                                    if (topArtist?.thumbnailUrl != null) {
                                        VibraArtwork(
                                            url = topArtist.thumbnailUrl,
                                            shape = artistShape,
                                            sizePx = SmallArtworkPx,
                                            modifier = Modifier.size(56.dp),
                                        )
                                    } else {
                                        Box(
                                            modifier = Modifier.size(56.dp).clip(artistShape).background(Color(0xFF28282C)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                painter = painterResource(R.drawable.star),
                                                contentDescription = null,
                                                tint = VibraNoir.Secondary,
                                                modifier = Modifier.size(22.dp),
                                            )
                                        }
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = topArtist?.title ?: stringResource(R.string.vibra_no_favourite_yet),
                                            style = MaterialTheme.typography.titleMedium,
                                            color = VibraNoir.Accent,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        val mins = ((topArtist?.timeListened ?: 0) / 60_000.0).roundToInt()
                                        if (mins > 0) {
                                            Text(
                                                text = pluralStringResource(R.plurals.vibra_minutes_total, mins, mins),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = VibraNoir.Secondary,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Right stacked: Listening + Streak
                        Column(
                            modifier = Modifier.weight(0.85f),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            VibraGlassCard(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .height(81.dp)
                                        .clickable(role = Role.Button, onClick = openStats),
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    Text(
                                        text = "$weekMinutes",
                                        style = VibraTextStyles.StatNumber.copy(fontSize = MaterialTheme.typography.headlineSmall.fontSize),
                                        color = VibraNoir.Accent,
                                    )
                                    Text(
                                        text = stringResource(R.string.vibra_min_this_week),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = VibraNoir.Secondary,
                                        maxLines = 1,
                                    )
                                }
                            }

                            VibraGlassCard(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .height(81.dp)
                                        .clickable(role = Role.Button, onClick = openStats),
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Icon(
                                            painter = painterResource(VibraIcons.Fire),
                                            contentDescription = null,
                                            tint = if (streakDays > 0) VibraNoir.ChargeHigh else VibraNoir.Secondary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Text(
                                            text = "$streakDays",
                                            style = VibraTextStyles.StatNumber.copy(fontSize = MaterialTheme.typography.headlineSmall.fontSize),
                                            color = VibraNoir.Accent,
                                        )
                                    }
                                    Text(
                                        text = stringResource(R.string.vibra_days_in_a_row),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = VibraNoir.Secondary,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }

                // Library Preview Bento + "Your library ->" (accented with ProfileColor per DESIGN.md §9 #4)
                item(key = "profile_library_bento") {
                    val previewUrls =
                        remember(library) {
                            (library.playlists.flatMap { it.thumbnails } + library.likedSongs.mapNotNull { it.song.thumbnailUrl })
                                .distinct()
                                .take(3)
                        }
                    Row(
                        modifier = Modifier.fillMaxWidth().height(156.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        // Big left cover
                        VibraArtwork(
                            url = previewUrls.getOrNull(0),
                            shape = radii.glassCardShape,
                            sizePx = 420,
                            fallbackIcon = R.drawable.library_music,
                            modifier =
                                Modifier
                                    .weight(1f)
                                    .height(156.dp)
                                    .clickable { navController.navigate(Screens.Library.route) },
                        )
                        // Right column: 2 small covers + "Your library ->" button
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().height(76.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                VibraArtwork(
                                    url = previewUrls.getOrNull(1),
                                    shape = radii.glassTileShape,
                                    sizePx = SmallArtworkPx,
                                    fallbackIcon = R.drawable.queue_music,
                                    modifier = Modifier.weight(1f).height(76.dp),
                                )
                                VibraArtwork(
                                    url = previewUrls.getOrNull(2),
                                    shape = radii.glassTileShape,
                                    sizePx = SmallArtworkPx,
                                    fallbackIcon = R.drawable.album,
                                    modifier = Modifier.weight(1f).height(76.dp),
                                )
                            }
                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .height(70.dp)
                                        .vibraGlassCard(
                                            shape = radii.glassCardShape,
                                            fill = profileAccent.copy(alpha = if (style.color != app.vibra.ui.theme.VibraPalette.Seed) 0.18f else 0.08f),
                                        ).clickable { navController.navigate(Screens.Library.route) }
                                        .padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = stringResource(R.string.vibra_your_library),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = VibraNoir.Accent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Icon(
                                    painter = painterResource(VibraIcons.ArrowRight),
                                    contentDescription = null,
                                    tint = VibraNoir.Accent,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }

                // On repeat / recent songs
                if (library.onRepeat.isNotEmpty()) {
                    item(key = "profile_repeat_hdr") {
                        VibraSectionHeader(title = stringResource(R.string.vibra_on_repeat))
                    }
                    vibraGlassItems(
                        items = library.onRepeat.take(6),
                        key = { _, s -> "prof_rep_${s.id}" },
                    ) { index, song, pos ->
                        VibraRow(
                            title = song.song.title,
                            background = RowBackground.None,
                            thumbnail = {
                                VibraArtwork(
                                    url = song.song.thumbnailUrl,
                                    shape = radii.glassThumbShape,
                                    sizePx = SmallArtworkPx,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            },
                            subtitle = { RowSubtitleText(song.artists.joinToString { it.name }) },
                            trailing = {
                                song.song.duration.takeIf { it > 0 }?.let { RowDurationText(makeTimeString(it * 1000L)) }
                            },
                            bounceOnTap = true,
                            interactionModifier =
                                Modifier.combinedClickable(
                                    onClick = { actions.playSongs(library.onRepeat, index, null) },
                                    onLongClick = { actions.showMenu(song) },
                                ),
                            modifier = Modifier.fillMaxWidth().vibraGroupedGlassItem(pos),
                        )
                    }
                }
            }
        }

        // Floating < Back topbar (dock leading turns into Settings on this screen)
        val density = androidx.compose.ui.platform.LocalDensity.current
        val triggerPx = with(density) { 80.dp.toPx() }
        VibraFloatingTopBar(
            onBack = { navController.navigateUp() },
            title = accountName.ifBlank { stringResource(R.string.vibra_guest) },
            artworkUrl = accountImage,
            artworkShape = CircleShape,
            scrollProgress = {
                val first = listState.layoutInfo.visibleItemsInfo.firstOrNull()
                if (first == null) 0f
                else if (first.index > 0) 1f
                else (-first.offset / triggerPx).coerceIn(0f, 1f)
            },
            modifier = Modifier.align(Alignment.TopCenter),
        )

        // In-place Profile · edit transition
        AnimatedVisibility(
            visible = editing,
            enter = fadeIn(VibraMotion.dialog()),
            exit = fadeOut(VibraMotion.dialog()),
        ) {
            InPlaceProfileEditOverlay(
                style = style,
                avatarUrl = accountImage,
                initialName = accountName,
                onDismiss = { editing = false },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InPlaceProfileEditOverlay(
    style: ProfileStyleState,
    avatarUrl: String?,
    initialName: String,
    onDismiss: () -> Unit,
) {
    val haptics = rememberVibraHaptics()
    val radii = LocalVibraRadii.current
    var draftShape by remember { mutableStateOf(style.shape) }
    var draftColor by remember { mutableStateOf(style.color) }
    var draftName by remember { mutableStateOf(initialName) }
    val previewOutline = rememberLiquidMorphShape(target = draftShape.polygon, speed = LiquidSpeed.Slow)

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.88f))
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = VibraDimens.Gutter, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        // Top bar: [Cancel] ... [Save]
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VibraGlassPillButton(
                text = stringResource(android.R.string.cancel),
                icon = null,
                onClick = onDismiss,
                height = VibraDimens.TopBarButtonHeight,
            )
            VibraPrimaryWhiteButton(
                text = stringResource(R.string.save),
                onClick = {
                    style.setShape(draftShape)
                    style.setColor(draftColor)
                    onDismiss()
                },
                height = VibraDimens.TopBarButtonHeight,
            )
        }

        // Centered enlarged avatar + GalleryEdit badge
        Box(contentAlignment = Alignment.BottomEnd) {
            Box(
                modifier =
                    Modifier
                        .size(132.dp)
                        .clip(previewOutline)
                        .background(Color(0xFF26262A)),
                contentAlignment = Alignment.Center,
            ) {
                if (avatarUrl != null) {
                    VibraArtwork(
                        url = avatarUrl,
                        shape = androidx.compose.ui.graphics.RectangleShape,
                        sizePx = 480,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        painter = painterResource(R.drawable.person),
                        contentDescription = null,
                        tint = VibraNoir.Accent,
                        modifier = Modifier.size(54.dp),
                    )
                }
            }
            Box(
                modifier =
                    Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(VibraNoir.Accent),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(VibraIcons.GalleryEdit),
                    contentDescription = stringResource(R.string.vibra_change_photo),
                    tint = VibraNoir.OnAccent,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        VibraTextField(
            value = draftName,
            onValueChange = { draftName = it },
            placeholder = stringResource(R.string.vibra_guest),
        )

        // Avatar shape selector (6 shapes)
        VibraGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = stringResource(R.string.vibra_profile_shape),
                    style = MaterialTheme.typography.titleMedium,
                    color = VibraNoir.Accent,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ProfileShape.entries.take(6).forEach { shape ->
                        val selected = shape == draftShape
                        val itemShape = shape.polygon.toShape()
                        Box(
                            modifier =
                                Modifier
                                    .size(52.dp)
                                    .clip(radii.glassTileShape)
                                    .background(if (selected) VibraNoir.Accent.copy(alpha = 0.16f) else Color(0xFF222226))
                                    .border(
                                        width = if (selected) 1.5.dp else 1.dp,
                                        color = if (selected) VibraNoir.Accent else VibraNoir.SurfaceStroke,
                                        shape = radii.glassTileShape,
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
                                        .background(if (selected) VibraNoir.Accent else VibraNoir.Secondary),
                            )
                        }
                    }
                }
            }
        }

        // Contextual profile accent color (DESIGN.md §9 #4)
        VibraGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = stringResource(R.string.vibra_profile_colour),
                    style = MaterialTheme.typography.titleMedium,
                    color = VibraNoir.Accent,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ProfileColors.forEach { colour ->
                        val selected = colour == draftColor
                        Box(
                            modifier =
                                Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(colour)
                                    .border(
                                        width = if (selected) 2.5.dp else 1.dp,
                                        color = if (selected) VibraNoir.Accent else VibraNoir.SurfaceStroke,
                                        shape = CircleShape,
                                    ).clickable {
                                        haptics.press()
                                        draftColor = colour
                                    },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileConnectModal(
    signedIn: Boolean,
    accountName: String,
    onDismiss: () -> Unit,
    onYouTubeSignIn: () -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenBackup: () -> Unit,
) {
    val modalHost = LocalVibraModalHost.current
    val radii = LocalVibraRadii.current
    if (modalHost != null) {
        DisposableEffect(signedIn, accountName) {
            modalHost.show(
                VibraModalEntry(
                    id = "profile_connect",
                    onDismiss = onDismiss,
                    content = {
                        Column(
                            modifier =
                                Modifier
                                    .widthIn(max = 360.dp)
                                    .fillMaxWidth()
                                    .vibraGlassCard(radii.glassCardShape, fill = Color(0xCC171717))
                                    .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = if (signedIn) accountName else stringResource(R.string.vibra_connect),
                                style = MaterialTheme.typography.titleLarge,
                                color = VibraNoir.Accent,
                            )
                            VibraGlassPillButton(
                                text = if (signedIn) stringResource(R.string.account) else stringResource(R.string.login),
                                icon = VibraIcons.Login,
                                onClick = if (signedIn) onOpenAccounts else onYouTubeSignIn,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            VibraGlassPillButton(
                                text = stringResource(R.string.vibra_onboarding_restore_backup),
                                icon = VibraIcons.Restart,
                                onClick = onOpenBackup,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    },
                ),
            )
            onDispose { modalHost.dismiss("profile_connect") }
        }
    }
}
