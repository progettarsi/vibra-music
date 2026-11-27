/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.vibra.ui.onboarding

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraGlassCard
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.components.VibraPrimaryWhiteButton
import app.vibra.ui.components.VibraRadio
import app.vibra.ui.components.VibraSwitch
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.rememberLiquidMorphShape
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.HomeStyle
import moe.rukamori.archivetune.constants.HomeStyleKey
import moe.rukamori.archivetune.utils.rememberPreference

/**
 * Noir v2 Onboarding — single continuous stage across:
 * Welcome → Import → [PickArtists] → Permissions → HowItWorks → ChooseHome.
 */
@Composable
fun VibraOnboarding(
    viewModel: VibraOnboardingViewModel,
    onSignInYouTube: () -> Unit,
    onSignInSpotify: () -> Unit,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
    onRestoreBackup: () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val haptics = rememberVibraHaptics()
    val reducedMotion = rememberReducedMotion()
    var savedHomeStyle by rememberPreference(HomeStyleKey, HomeStyle.VIBRA.name)

    val notificationPermission =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.POST_NOTIFICATIONS
        } else {
            null
        }
    val audioPermission =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    var notificationsGranted by remember {
        mutableStateOf(
            notificationPermission == null ||
                ContextCompat.checkSelfPermission(context, notificationPermission) == PackageManager.PERMISSION_GRANTED,
        )
    }
    var notificationsDenied by remember { mutableStateOf(false) }

    var musicGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, audioPermission) == PackageManager.PERMISSION_GRANTED,
        )
    }
    var musicDenied by remember { mutableStateOf(false) }

    val notificationsLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            notificationsGranted = granted
            notificationsDenied = !granted
        }
    val musicLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            musicGranted = granted
            musicDenied = !granted
        }

    BackHandler(enabled = state.step != OnboardingStep.Welcome, onBack = viewModel::back)

    val slideSpec = VibraMotion.screen<IntOffset>()
    val fadeSpec = VibraMotion.screen<Float>()

    Box(
        modifier = modifier.fillMaxSize().background(VibraNoir.Back),
    ) {
        // Backlit nature backdrop on Welcome fading smoothly into #171717
        val backdropAlpha by animateFloatAsState(
            targetValue = if (state.step == OnboardingStep.Welcome) 0.42f else 0.08f,
            animationSpec = VibraMotion.screen(),
            label = "onbBackdropAlpha",
        )
        Image(
            painter = painterResource(R.drawable.vibra_onboarding_nature),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().alpha(backdropAlpha),
        )
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            0.55f to VibraNoir.Back.copy(alpha = 0.72f),
                            0.85f to VibraNoir.Back,
                        ),
                    ),
        )

        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = VibraDimens.Gutter),
        ) {
            if (state.step != OnboardingStep.Welcome) {
                OnboardingTopProgress(
                    steps = state.steps,
                    current = state.step,
                    onBack = {
                        haptics.press()
                        viewModel.back()
                    },
                    onSkip = {
                        haptics.press()
                        viewModel.next()
                    },
                    showSkip = state.step == OnboardingStep.Import || state.step == OnboardingStep.PickArtists || state.step == OnboardingStep.Permissions,
                )
            } else {
                Spacer(Modifier.height(16.dp))
            }

            AnimatedContent(
                targetState = state.step,
                transitionSpec = {
                    if (reducedMotion) {
                        fadeIn(snap()) togetherWith fadeOut(snap())
                    } else {
                        val direction = if (viewModel.state.value.back) -1 else 1
                        (slideInHorizontally(slideSpec) { it / 4 * direction } + fadeIn(fadeSpec)) togetherWith
                            (slideOutHorizontally(slideSpec) { -it / 4 * direction } + fadeOut(fadeSpec))
                    }.using(SizeTransform(clip = false))
                },
                label = "onboardingScene",
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) { step ->
                when (step) {
                    OnboardingStep.Welcome -> WelcomeScene(reducedMotion = reducedMotion)
                    OnboardingStep.Import ->
                        ImportScene(
                            state = state,
                            onYouTube = {
                                haptics.press()
                                onSignInYouTube()
                            },
                            onSpotify = {
                                haptics.press()
                                onSignInSpotify()
                            },
                            onRestoreBackup = {
                                haptics.press()
                                onRestoreBackup()
                            },
                        )
                    OnboardingStep.PickArtists ->
                        PickArtistsScene(
                            state = state,
                            onToggle = { id ->
                                haptics.press()
                                viewModel.toggleArtist(id)
                            },
                        )
                    OnboardingStep.Permissions ->
                        PermissionsScene(
                            notificationsGranted = notificationsGranted,
                            notificationsDenied = notificationsDenied,
                            musicGranted = musicGranted,
                            musicDenied = musicDenied,
                            onToggleNotifications = {
                                haptics.press()
                                if (notificationPermission != null && !notificationsGranted) {
                                    notificationsLauncher.launch(notificationPermission)
                                }
                            },
                            onToggleMusic = {
                                haptics.press()
                                if (!musicGranted) {
                                    musicLauncher.launch(audioPermission)
                                }
                            },
                        )
                    OnboardingStep.HowItWorks -> HowItWorksScene()
                    OnboardingStep.ChooseHome ->
                        ChooseHomeScene(
                            selected = state.selectedHomeStyle,
                            onSelect = { style ->
                                haptics.press()
                                savedHomeStyle = style.name
                                viewModel.setHomeStyle(style)
                            },
                        )
                }
            }

            OnboardingBottomBar(
                step = state.step,
                state = state,
                onSkip = {
                    haptics.press()
                    viewModel.next()
                },
                onPrimary = {
                    haptics.press()
                    when (state.step) {
                        OnboardingStep.PickArtists -> viewModel.followSelected()
                        OnboardingStep.ChooseHome -> {
                            savedHomeStyle = state.selectedHomeStyle.name
                            onFinished()
                        }
                        else -> viewModel.next()
                    }
                },
            )
        }
    }
}

@Composable
private fun OnboardingTopProgress(
    steps: List<OnboardingStep>,
    current: OnboardingStep,
    onBack: () -> Unit,
    onSkip: () -> Unit,
    showSkip: Boolean,
) {
    val activeIdx = steps.indexOf(current).coerceAtLeast(0)
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(VibraNoir.Surface)
                    .border(1.dp, VibraNoir.SurfaceStroke, CircleShape)
                    .clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(VibraIcons.Back),
                contentDescription = stringResource(R.string.back_button_desc),
                tint = VibraNoir.Accent,
                modifier = Modifier.size(18.dp),
            )
        }

        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            steps.forEachIndexed { idx, _ ->
                val filled = idx <= activeIdx
                Box(
                    modifier =
                        Modifier
                            .weight(1f)
                            .height(3.dp)
                            .clip(CircleShape)
                            .background(if (filled) VibraNoir.Accent else VibraNoir.SurfaceStroke),
                )
            }
        }

        if (showSkip) {
            Text(
                text = stringResource(R.string.vibra_onboarding_skip),
                style = MaterialTheme.typography.labelLarge,
                color = VibraNoir.Secondary,
                modifier =
                    Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onSkip)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        } else {
            Spacer(Modifier.width(40.dp))
        }
    }
}

@Composable
private fun WelcomeScene(reducedMotion: Boolean) {
    val drawProgress = remember { Animatable(if (reducedMotion) 1f else 0f) }
    LaunchedEffect(reducedMotion) {
        if (reducedMotion) {
            drawProgress.snapTo(1f)
        } else {
            drawProgress.snapTo(0f)
            drawProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 1800, easing = FastOutSlowInEasing),
            )
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(bottom = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(1f))

        // Self-drawing Vibra wave mark via PathMeasure
        Canvas(modifier = Modifier.size(136.dp)) {
            val w = size.width
            val h = size.height
            val fullPath =
                Path().apply {
                    moveTo(w * 0.14f, h * 0.62f)
                    cubicTo(w * 0.24f, h * 0.18f, w * 0.34f, h * 0.18f, w * 0.42f, h * 0.60f)
                    cubicTo(w * 0.48f, h * 0.90f, w * 0.54f, h * 0.88f, w * 0.60f, h * 0.46f)
                    cubicTo(w * 0.66f, h * 0.14f, w * 0.74f, h * 0.16f, w * 0.80f, h * 0.56f)
                    cubicTo(w * 0.83f, h * 0.70f, w * 0.86f, h * 0.66f, w * 0.88f, h * 0.50f)
                }
            val measure = PathMeasure().apply { setPath(fullPath, false) }
            val segment = Path()
            measure.getSegment(0f, measure.length * drawProgress.value, segment, true)
            drawPath(
                path = segment,
                color = VibraNoir.Accent,
                style =
                    Stroke(
                        width = w * 0.085f,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
            )
        }

        Spacer(Modifier.height(28.dp))

        val prefix = stringResource(R.string.vibra_onboarding_welcome_prefix)
        Text(
            text =
                buildAnnotatedString {
                    withStyle(SpanStyle(color = VibraNoir.Secondary, fontWeight = FontWeight.Medium)) {
                        append(prefix)
                    }
                    withStyle(
                        SpanStyle(
                            color = VibraNoir.Accent,
                            fontWeight = FontWeight.Bold,
                            fontStyle = FontStyle.Italic,
                        ),
                    ) {
                        append("vibra")
                    }
                },
            style = MaterialTheme.typography.displaySmall.copy(fontSize = 34.sp, lineHeight = 40.sp),
            textAlign = TextAlign.Center,
        )

        Spacer(Modifier.height(12.dp))

        Text(
            text = stringResource(R.string.vibra_onboarding_welcome_body),
            style = MaterialTheme.typography.bodyLarge,
            color = VibraNoir.Secondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp),
        )

        Spacer(Modifier.weight(1.2f))
    }
}

@Composable
private fun ImportScene(
    state: OnboardingUiState,
    onYouTube: () -> Unit,
    onSpotify: () -> Unit,
    onRestoreBackup: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = stringResource(R.string.vibra_onboarding_import_title),
            style = MaterialTheme.typography.headlineLarge,
            color = VibraNoir.Accent,
        )
        Text(
            text = stringResource(R.string.vibra_onboarding_import_body),
            style = MaterialTheme.typography.bodyMedium,
            color = VibraNoir.Secondary,
        )
        Spacer(Modifier.height(6.dp))

        ImportSourceCard(
            title = stringResource(R.string.vibra_onb_account_youtube),
            subtitle = stringResource(R.string.vibra_onb_account_youtube_note),
            iconRes = R.drawable.account,
            connected = state.youTubeConnected,
            loading = state.loadingYouTube,
            onClick = onYouTube,
        )

        ImportSourceCard(
            title = stringResource(R.string.vibra_onb_account_spotify),
            subtitle = stringResource(R.string.vibra_onb_account_spotify_note),
            iconRes = VibraIcons.MusicNoteBold,
            connected = state.spotifyConnected,
            loading = state.loadingSpotify,
            onClick = onSpotify,
        )

        ImportSourceCard(
            title = stringResource(R.string.vibra_onboarding_restore_backup),
            subtitle = stringResource(R.string.vibra_onboarding_restore_backup_desc),
            iconRes = R.drawable.backup,
            connected = state.backupRestored,
            loading = false,
            onClick = onRestoreBackup,
        )
    }
}

@Composable
private fun ImportSourceCard(
    title: String,
    subtitle: String,
    iconRes: Int,
    connected: Boolean,
    loading: Boolean,
    onClick: () -> Unit,
) {
    val radii = LocalVibraRadii.current
    VibraGlassCard(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(radii.glassCardShape)
                .clickable(enabled = !loading, onClick = onClick),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier =
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(VibraNoir.SurfaceFallback),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(iconRes),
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
                    style = MaterialTheme.typography.titleMedium,
                    color = VibraNoir.Accent,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = VibraNoir.Secondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            when {
                loading -> VibraLoadingIndicator(Modifier.size(22.dp))
                connected ->
                    Surface(
                        shape = CircleShape,
                        color = VibraNoir.Accent,
                        contentColor = VibraNoir.OnAccent,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                painter = painterResource(VibraIcons.Check),
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = stringResource(R.string.vibra_onb_account_connected),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                else ->
                    Surface(
                        shape = CircleShape,
                        color = VibraNoir.SurfaceFallback,
                        contentColor = VibraNoir.Accent,
                        border = androidx.compose.foundation.BorderStroke(1.dp, VibraNoir.SurfaceStroke),
                    ) {
                        Text(
                            text = stringResource(R.string.vibra_connect),
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
            }
        }
    }
}

@Composable
private fun PickArtistsScene(
    state: OnboardingUiState,
    onToggle: (String) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(R.string.vibra_onboarding_pick_artists_title),
            style = MaterialTheme.typography.headlineLarge,
            color = VibraNoir.Accent,
        )
        Text(
            text = stringResource(R.string.vibra_onboarding_pick_artists_body),
            style = MaterialTheme.typography.bodyMedium,
            color = VibraNoir.Secondary,
        )

        when {
            state.loadingDiscoverArtists -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    VibraLoadingIndicator(Modifier.size(32.dp))
                }
            }
            state.artists.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = stringResource(R.string.vibra_onb_artists_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = VibraNoir.Muted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 24.dp),
                    )
                }
            }
            else -> {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(state.artists, key = { it.id }) { artist ->
                        val selected = artist.id in state.selectedArtists
                        val avatarShape =
                            rememberLiquidMorphShape(
                                target = if (selected) MaterialShapes.Cookie9Sided else MaterialShapes.Circle,
                            )
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier =
                                Modifier
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable { onToggle(artist.id) }
                                    .padding(4.dp),
                        ) {
                            Box(
                                modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                                contentAlignment = Alignment.BottomEnd,
                            ) {
                                VibraArtwork(
                                    url = artist.thumbnailUrl,
                                    shape = avatarShape,
                                    sizePx = 240,
                                    fallbackIcon = R.drawable.artist,
                                    modifier =
                                        Modifier
                                            .fillMaxSize()
                                            .then(
                                                if (selected) {
                                                    Modifier.border(2.dp, VibraNoir.Accent, avatarShape)
                                                } else {
                                                    Modifier
                                                },
                                            ),
                                )
                                if (selected) {
                                    Box(
                                        modifier =
                                            Modifier
                                                .size(26.dp)
                                                .clip(CircleShape)
                                                .background(VibraNoir.Accent),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            painter = painterResource(VibraIcons.Check),
                                            contentDescription = null,
                                            tint = VibraNoir.OnAccent,
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                }
                            }
                            Text(
                                text = artist.name,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) VibraNoir.Accent else VibraNoir.Secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionsScene(
    notificationsGranted: Boolean,
    notificationsDenied: Boolean,
    musicGranted: Boolean,
    musicDenied: Boolean,
    onToggleNotifications: () -> Unit,
    onToggleMusic: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = stringResource(R.string.vibra_onboarding_permissions_title),
            style = MaterialTheme.typography.headlineLarge,
            color = VibraNoir.Accent,
        )
        Text(
            text = stringResource(R.string.vibra_onboarding_permissions_body),
            style = MaterialTheme.typography.bodyMedium,
            color = VibraNoir.Secondary,
        )
        Spacer(Modifier.height(6.dp))

        PermissionRowCard(
            title = stringResource(R.string.vibra_onboarding_perm_notifications),
            subtitle =
                if (notificationsDenied && !notificationsGranted) {
                    stringResource(R.string.vibra_onboarding_perm_denied)
                } else {
                    stringResource(R.string.vibra_onboarding_perm_notifications_desc)
                },
            iconRes = VibraIcons.Bell,
            checked = notificationsGranted,
            onToggle = onToggleNotifications,
        )

        PermissionRowCard(
            title = stringResource(R.string.vibra_onboarding_perm_music),
            subtitle =
                if (musicDenied && !musicGranted) {
                    stringResource(R.string.vibra_onboarding_perm_denied)
                } else {
                    stringResource(R.string.vibra_onboarding_perm_music_desc)
                },
            iconRes = VibraIcons.Folder,
            checked = musicGranted,
            onToggle = onToggleMusic,
        )
    }
}

@Composable
private fun PermissionRowCard(
    title: String,
    subtitle: String,
    iconRes: Int,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    val radii = LocalVibraRadii.current
    VibraGlassCard(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(radii.glassCardShape)
                .clickable(onClick = onToggle),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier =
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(VibraNoir.SurfaceFallback),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = VibraNoir.Accent,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = VibraNoir.Accent,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = VibraNoir.Secondary,
                )
            }
            VibraSwitch(
                checked = checked,
                onCheckedChange = { onToggle() },
            )
        }
    }
}

@Composable
private fun HowItWorksScene() {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = stringResource(R.string.vibra_onboarding_how_title),
            style = MaterialTheme.typography.headlineLarge,
            color = VibraNoir.Accent,
        )
        Text(
            text = stringResource(R.string.vibra_onboarding_how_body),
            style = MaterialTheme.typography.bodyMedium,
            color = VibraNoir.Secondary,
        )

        // Miniature For You card preview
        VibraGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(VibraNoir.MixRed, VibraNoir.MixGreen, VibraNoir.MixPurple).forEach { tint ->
                        Box(
                            modifier =
                                Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(tint.copy(alpha = 0.25f))
                                    .border(1.dp, VibraNoir.SurfaceStroke, RoundedCornerShape(10.dp)),
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.vibra_for_you),
                    style = MaterialTheme.typography.headlineSmall,
                    color = VibraNoir.Accent,
                )
                Row(
                    modifier =
                        Modifier
                            .clip(CircleShape)
                            .background(VibraNoir.Accent)
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        painter = painterResource(VibraIcons.Play),
                        contentDescription = null,
                        tint = VibraNoir.OnAccent,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = stringResource(R.string.play),
                        style = MaterialTheme.typography.labelLarge,
                        color = VibraNoir.OnAccent,
                    )
                }
            }
        }

        // Miniature Floating Glass Dock preview
        VibraGlassCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier =
                        Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(CircleShape)
                            .background(VibraNoir.SurfaceFallback)
                            .border(1.dp, VibraNoir.SurfaceStroke, CircleShape)
                            .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(VibraNoir.SurfaceStroke),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(VibraIcons.MusicNote),
                            contentDescription = null,
                            tint = VibraNoir.Accent,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Text(
                        text = stringResource(R.string.vibra_let_the_vibe_flow),
                        style = MaterialTheme.typography.labelLarge,
                        color = VibraNoir.Secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    modifier =
                        Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(VibraNoir.SurfaceFallback)
                            .border(1.dp, VibraNoir.SurfaceStroke, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(VibraIcons.Search),
                        contentDescription = null,
                        tint = VibraNoir.Accent,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Box(
                    modifier =
                        Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(VibraNoir.SurfaceFallback)
                            .border(1.dp, VibraNoir.SurfaceStroke, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.account),
                        contentDescription = null,
                        tint = VibraNoir.Accent,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ChooseHomeScene(
    selected: HomeStyle,
    onSelect: (HomeStyle) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = stringResource(R.string.vibra_onboarding_home_title),
            style = MaterialTheme.typography.headlineLarge,
            color = VibraNoir.Accent,
        )
        Text(
            text = stringResource(R.string.vibra_onboarding_home_body),
            style = MaterialTheme.typography.bodyMedium,
            color = VibraNoir.Secondary,
        )
        Spacer(Modifier.height(4.dp))

        HomeStyleChoiceCard(
            title = stringResource(R.string.vibra_home_style_vibra),
            description = stringResource(R.string.vibra_home_style_vibra_desc),
            selected = selected == HomeStyle.VIBRA,
            isEditorial = true,
            onClick = { onSelect(HomeStyle.VIBRA) },
        )

        HomeStyleChoiceCard(
            title = stringResource(R.string.vibra_home_style_classic),
            description = stringResource(R.string.vibra_home_style_classic_desc),
            selected = selected == HomeStyle.CLASSIC,
            isEditorial = false,
            onClick = { onSelect(HomeStyle.CLASSIC) },
        )
    }
}

@Composable
private fun HomeStyleChoiceCard(
    title: String,
    description: String,
    selected: Boolean,
    isEditorial: Boolean,
    onClick: () -> Unit,
) {
    val radii = LocalVibraRadii.current
    VibraGlassCard(
        stroke = if (selected) VibraNoir.Accent else VibraNoir.SurfaceStroke,
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(radii.glassCardShape)
                .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Wireframe thumbnail
            Column(
                modifier =
                    Modifier
                        .size(width = 64.dp, height = 76.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(VibraNoir.SurfaceFallback)
                        .border(1.dp, VibraNoir.SurfaceStroke, RoundedCornerShape(12.dp))
                        .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (isEditorial) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(26.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(VibraNoir.Accent.copy(alpha = 0.28f)),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(
                            Modifier
                                .weight(1f)
                                .height(22.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(VibraNoir.SurfaceStroke),
                        )
                        Box(
                            Modifier
                                .weight(1f)
                                .height(22.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(VibraNoir.SurfaceStroke),
                        )
                    }
                } else {
                    Box(
                        Modifier
                            .fillMaxWidth(0.65f)
                            .height(8.dp)
                            .clip(CircleShape)
                            .background(VibraNoir.Accent.copy(alpha = 0.35f)),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        repeat(2) {
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(14.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(VibraNoir.SurfaceStroke),
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        repeat(2) {
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(22.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(VibraNoir.SurfaceStroke),
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = VibraNoir.Accent,
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = VibraNoir.Secondary,
                )
            }

            VibraRadio(
                selected = selected,
                onClick = onClick,
            )
        }
    }
}

@Composable
private fun OnboardingBottomBar(
    step: OnboardingStep,
    state: OnboardingUiState,
    onSkip: () -> Unit,
    onPrimary: () -> Unit,
) {
    val primaryLabel =
        when (step) {
            OnboardingStep.PickArtists ->
                when (val count = state.selectedArtists.size) {
                    0 -> stringResource(R.string.vibra_onboarding_continue)
                    1 -> stringResource(R.string.vibra_onb_artists_follow_one)
                    else -> stringResource(R.string.vibra_onb_artists_follow, count)
                }
            OnboardingStep.ChooseHome -> stringResource(R.string.vibra_onboarding_lets_go)
            else -> stringResource(R.string.vibra_onboarding_continue)
        }

    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (step == OnboardingStep.Import) {
            Text(
                text = stringResource(R.string.vibra_onboarding_skip),
                style = MaterialTheme.typography.titleSmall,
                color = VibraNoir.Secondary,
                modifier =
                    Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onSkip)
                        .padding(horizontal = 18.dp, vertical = 14.dp),
            )
        }
        VibraPrimaryWhiteButton(
            text = primaryLabel,
            onClick = onPrimary,
            icon = if (step == OnboardingStep.ChooseHome) null else VibraIcons.ArrowRight,
            modifier = Modifier.weight(1f),
        )
    }
}
