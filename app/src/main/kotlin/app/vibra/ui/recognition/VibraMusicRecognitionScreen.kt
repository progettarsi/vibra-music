/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package app.vibra.ui.recognition

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.graphics.shapes.Morph
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import app.vibra.ui.components.VibraFloatingTopBar
import app.vibra.ui.components.VibraGlassPillButton
import app.vibra.ui.components.VibraGlassRole
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.components.VibraPrimaryWhiteButton
import app.vibra.ui.components.rememberShapeTracingLoaderState
import app.vibra.ui.components.shapeTracingLoader
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.LiquidMorphShape
import app.vibra.ui.motion.LiquidSpeed
import app.vibra.ui.motion.VibraPressScale
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.motion.vibraPressScale
import app.vibra.ui.settings.VibraSettingsTokens
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraShapes
import app.vibra.ui.theme.VibraTheme
import app.vibra.ui.theme.resolveContentGlassColor
import app.vibra.ui.theme.resolveContentGlassStroke
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.musicrecognition.navigateToMusicRecognitionDetails
import moe.rukamori.archivetune.ui.screens.search.onlineSearchResultRoute
import moe.rukamori.archivetune.viewmodels.MusicRecognitionErrorUi
import moe.rukamori.archivetune.viewmodels.MusicRecognitionEvent
import moe.rukamori.archivetune.viewmodels.MusicRecognitionScreenState
import moe.rukamori.archivetune.viewmodels.MusicRecognitionViewModel
import moe.rukamori.archivetune.viewmodels.RecognitionPhaseUi

@Composable
fun VibraMusicRecognitionScreen(
    navController: NavHostController,
    modifier: Modifier = Modifier,
    viewModel: MusicRecognitionViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptic = rememberVibraHaptics()
    val screenState by viewModel.screenState.collectAsStateWithLifecycle()
    val latestScreenState by rememberUpdatedState(screenState)
    val historySheetState by viewModel.historySheetState.collectAsStateWithLifecycle()
    val settingsState by viewModel.settingsState.collectAsStateWithLifecycle()
    val historyModalSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    val settingsModalSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    var hasRequestedMicPermission by rememberSaveable { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner, context, viewModel) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    val granted =
                        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                            PackageManager.PERMISSION_GRANTED
                    if (granted) {
                        hasRequestedMicPermission = false
                        val currentError = (latestScreenState as? MusicRecognitionScreenState.Error)?.error
                        if (currentError == MusicRecognitionErrorUi.PermissionRequired) {
                            viewModel.onMicrophonePermissionResult(true)
                        }
                    }
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            hasRequestedMicPermission = !granted
            viewModel.onMicrophonePermissionResult(granted)
        }

    LaunchedEffect(viewModel, context, navController, haptic) {
        viewModel.events.collect { event ->
            when (event) {
                MusicRecognitionEvent.RequestMicrophonePermission -> {
                    val granted =
                        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                            PackageManager.PERMISSION_GRANTED
                    if (granted) {
                        hasRequestedMicPermission = false
                        viewModel.onMicrophonePermissionResult(true)
                    } else {
                        val activity = context.findActivity()
                        val permanentlyDenied =
                            hasRequestedMicPermission &&
                                activity != null &&
                                !ActivityCompat.shouldShowRequestPermissionRationale(
                                    activity,
                                    Manifest.permission.RECORD_AUDIO,
                                )
                        if (permanentlyDenied) {
                            openAppSettings(context)
                        } else {
                            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }
                }

                MusicRecognitionEvent.RecognitionStarted -> {
                    haptic.longPress()
                }

                is MusicRecognitionEvent.Search -> {
                    navController.navigate(onlineSearchResultRoute(event.query))
                }

                is MusicRecognitionEvent.OpenUri -> {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(event.uri))
                    if (intent.resolveActivity(context.packageManager) != null) {
                        context.startActivity(intent)
                    }
                }

                is MusicRecognitionEvent.NavigateToDetails -> {
                    navController.navigateToMusicRecognitionDetails(event.track)
                }
            }
        }
    }

    val colors = VibraTheme.colors
    val isListening = (screenState as? MusicRecognitionScreenState.Loading)?.phase == RecognitionPhaseUi.Listening
    val reducedMotion = rememberReducedMotion()

    BoxWithConstraints(
        modifier =
            modifier
                .fillMaxSize()
                .background(colors.back),
    ) {
        val useWideLayout = maxWidth >= 600.dp

        RecognitionAmbientPulse(
            active = isListening,
            reducedMotion = reducedMotion,
            modifier = Modifier.fillMaxSize(),
        )

        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(92.dp))

            val enterFade = Liquid.effects<Float>(LiquidSpeed.Default)
            val enterScale = Liquid.spatial<Float>(LiquidSpeed.Default)
            val exitFade = Liquid.effects<Float>(LiquidSpeed.Fast)
            val exitScale = Liquid.spatial<Float>(LiquidSpeed.Fast)
            val stateTransitionSpec =
                remember(enterFade, enterScale, exitFade, exitScale) {
                    (fadeIn(enterFade) + scaleIn(enterScale, initialScale = 0.95f))
                        .togetherWith(fadeOut(exitFade) + scaleOut(exitScale, targetScale = 0.97f))
                }

            Box(
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = VibraDimens.Gutter),
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(
                    targetState = screenState,
                    contentKey = MusicRecognitionScreenState::contentKey,
                    transitionSpec = { stateTransitionSpec },
                    label = "vibraRecognitionState",
                    modifier = Modifier.widthIn(max = if (useWideLayout) 840.dp else 520.dp),
                ) { state ->
                    when (state) {
                        is MusicRecognitionScreenState.Empty -> {
                            RecognitionCenterHero(
                                phase = null,
                                reducedMotion = reducedMotion,
                                onListen = viewModel::onListenRequested,
                                onCancel = viewModel::onCancelRecognition,
                            )
                        }

                        is MusicRecognitionScreenState.Loading -> {
                            RecognitionCenterHero(
                                phase = state.phase,
                                reducedMotion = reducedMotion,
                                onListen = viewModel::onListenRequested,
                                onCancel = viewModel::onCancelRecognition,
                            )
                        }

                        is MusicRecognitionScreenState.Error -> {
                            RecognitionErrorCard(
                                error = state.error,
                                onListen = viewModel::onListenRequested,
                                onAllowPermission = viewModel::onListenRequested,
                            )
                        }

                        is MusicRecognitionScreenState.Success -> {
                            VibraRecognitionResultContent(
                                track = state.track,
                                useWideLayout = useWideLayout,
                                onListenAgain = viewModel::onListenRequested,
                                onSearch = { viewModel.onTrackSearchRequested(state.track.searchQuery) },
                                onOpenUri = viewModel::onExternalUriRequested,
                            )
                        }
                    }
                }
            }

            // Bottom thumb-zone rail: History & Settings (DESIGN.md §4)
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = VibraDimens.Gutter, vertical = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                VibraGlassPillButton(
                    text = stringResource(R.string.music_recognition_history),
                    icon = VibraIcons.History,
                    onClick = { viewModel.onHistoryVisibilityChanged(true) },
                    height = 48.dp,
                    iconSize = 18.dp,
                    useRealBlur = false,
                    role = VibraGlassRole.Content,
                )
                VibraGlassPillButton(
                    text = stringResource(R.string.music_recognition_settings),
                    icon = VibraIcons.Settings,
                    onClick = { viewModel.onSettingsVisibilityChanged(true) },
                    height = 48.dp,
                    iconSize = 18.dp,
                    useRealBlur = false,
                    role = VibraGlassRole.Content,
                )
            }
        }

        VibraFloatingTopBar(
            onBack = { navController.navigateUp() },
            title = stringResource(R.string.music_recognition),
            scrollProgress = { 1f },
            showTopFadeOnScroll = false,
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }

    if (historySheetState.visible) {
        VibraRecognitionHistorySheet(
            state = historySheetState,
            sheetState = historyModalSheetState,
            onDismiss = { viewModel.onHistoryVisibilityChanged(false) },
            onQueryChange = viewModel::onHistoryQueryChanged,
            onSearch = viewModel::onTrackSearchRequested,
            onOpenUri = viewModel::onExternalUriRequested,
        )
    }

    if (settingsState.visible) {
        VibraRecognitionSettingsSheet(
            state = settingsState,
            sheetState = settingsModalSheetState,
            onDismiss = { viewModel.onSettingsVisibilityChanged(false) },
            onBackgroundRecognitionEnabledChange = viewModel::onBackgroundRecognitionEnabledChanged,
        )
    }
}

@Composable
private fun RecognitionAmbientPulse(
    active: Boolean,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val glowColor = VibraTheme.colors.accent
    val activeAlphaState =
        animateFloatAsState(
            targetValue = if (active) 1f else 0f,
            animationSpec = Liquid.effects(LiquidSpeed.Default),
            label = "recognitionGlowAlpha",
        )
    val pulseTransition = rememberInfiniteTransition(label = "recognitionPulse")
    val pulseScaleState =
        if (active && !reducedMotion) {
            pulseTransition.animateFloat(
                initialValue = 0.92f,
                targetValue = 1.14f,
                animationSpec =
                    infiniteRepeatable(
                        animation = tween(durationMillis = 1_600, easing = LinearEasing),
                        repeatMode = RepeatMode.Reverse,
                    ),
                label = "recognitionPulseScale",
            )
        } else {
            remember { androidx.compose.runtime.mutableFloatStateOf(1f) }
        }

    Box(
        modifier =
            modifier
                .clearAndSetSemantics {}
                .graphicsLayer {
                    val a = activeAlphaState.value
                    alpha = 0.35f + 0.65f * a
                    val s = if (active && !reducedMotion) pulseScaleState.value else 1f
                    scaleX = s
                    scaleY = s
                }.drawWithCache {
                    val radius = size.minDimension * 0.58f
                    val center = Offset(size.width * 0.5f, size.height * 0.44f)
                    val brush =
                        if (radius > 0f) {
                            Brush.radialGradient(
                                0.00f to glowColor.copy(alpha = 0.16f),
                                0.45f to glowColor.copy(alpha = 0.06f),
                                0.80f to glowColor.copy(alpha = 0.015f),
                                1.00f to Color.Transparent,
                                center = center,
                                radius = radius,
                            )
                        } else {
                            null
                        }
                    onDrawBehind {
                        if (brush != null) drawCircle(brush = brush, radius = radius, center = center)
                    }
                },
    )
}

@Composable
private fun RecognitionCenterHero(
    phase: RecognitionPhaseUi?,
    reducedMotion: Boolean,
    onListen: () -> Unit,
    onCancel: () -> Unit,
) {
    val colors = VibraTheme.colors
    val haptics = rememberVibraHaptics()
    val isLoading = phase != null
    val isListening = phase == RecognitionPhaseUi.Listening
    val isProcessing = phase == RecognitionPhaseUi.Processing

    val morph = remember { Morph(MaterialShapes.Circle, MaterialShapes.Cookie9Sided) }
    val morphProgressState =
        animateFloatAsState(
            targetValue = if (isLoading) 1f else 0f,
            animationSpec = Liquid.spatial(LiquidSpeed.Default),
            label = "recognitionHeroMorph",
        )
    val startShape = remember(morph) { LiquidMorphShape(morph, 0f) }
    val endShape = remember(morph) { LiquidMorphShape(morph, 1f) }
    val loaderShape =
        remember(morph, morphProgressState) {
            LiquidMorphShape(morph, progressProvider = { morphProgressState.value })
        }
    val loaderState = rememberShapeTracingLoaderState(active = isListening)

    val spinTransition = rememberInfiniteTransition(label = "recognitionSpin")
    val spinDegState =
        if (isListening && !reducedMotion) {
            spinTransition.animateFloat(
                initialValue = 0f,
                targetValue = 360f,
                animationSpec =
                    infiniteRepeatable(
                        animation = tween(durationMillis = 12_000, easing = LinearEasing),
                        repeatMode = RepeatMode.Restart,
                    ),
                label = "recognitionSpinDeg",
            )
        } else {
            remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
        }

    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val heroTitle =
        when (phase) {
            RecognitionPhaseUi.Listening -> stringResource(R.string.music_recognition_listening)
            RecognitionPhaseUi.Processing -> stringResource(R.string.music_recognition_processing)
            null -> stringResource(R.string.music_recognition_tap_to_listen)
        }

    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .size(196.dp)
                    .vibraPressScale(pressed, VibraPressScale.Card)
                    .graphicsLayer {
                        rotationZ = spinDegState.value
                        val p = morphProgressState.value
                        shape =
                            when {
                                p <= 0.001f -> startShape
                                p >= 0.999f -> endShape
                                else -> loaderShape
                            }
                        clip = true
                    }.background(if (isLoading) colors.accent else colors.badgeFill)
                    .shapeTracingLoader(
                        state = loaderState,
                        shape = loaderShape,
                        color = VibraNoir.OnAccent,
                        strokeWidth = 4.dp,
                        insetStroke = true,
                    ).clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        role = Role.Button,
                    ) {
                        haptics.confirm()
                        if (isLoading) onCancel() else onListen()
                    },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer { rotationZ = -spinDegState.value },
                contentAlignment = Alignment.Center,
            ) {
                if (isProcessing) {
                    VibraLoadingIndicator(
                        modifier = Modifier.size(64.dp),
                        color = VibraNoir.OnAccent,
                    )
                } else {
                    Icon(
                        painter = painterResource(if (isListening) VibraIcons.Soundwave else VibraIcons.Mic),
                        contentDescription = heroTitle,
                        tint = if (isLoading) VibraNoir.OnAccent else colors.accent,
                        modifier = Modifier.size(60.dp),
                    )
                }
            }
        }

        Text(
            text = heroTitle,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = colors.accent,
            textAlign = TextAlign.Center,
        )

        if (isLoading) {
            VibraGlassPillButton(
                text = stringResource(R.string.cancel),
                icon = VibraIcons.Close,
                onClick = onCancel,
                height = 50.dp,
                iconSize = 18.dp,
                useRealBlur = false,
                role = VibraGlassRole.Content,
            )
        } else {
            VibraPrimaryWhiteButton(
                text = stringResource(R.string.music_recognition_tap_to_listen),
                icon = VibraIcons.Mic,
                onClick = onListen,
                height = 54.dp,
            )
        }
    }
}

@Composable
private fun RecognitionErrorCard(
    error: MusicRecognitionErrorUi,
    onListen: () -> Unit,
    onAllowPermission: () -> Unit,
) {
    val colors = VibraTheme.colors
    val isPermissionError = error == MusicRecognitionErrorUi.PermissionRequired
    val title =
        when (error) {
            MusicRecognitionErrorUi.PermissionRequired -> stringResource(R.string.music_recognition_permission_title)
            MusicRecognitionErrorUi.NoMatch -> stringResource(R.string.music_recognition_no_match)
            else -> stringResource(R.string.music_recognition_error)
        }
    val message =
        when (error) {
            MusicRecognitionErrorUi.PermissionRequired -> stringResource(R.string.music_recognition_permission_desc)
            MusicRecognitionErrorUi.SignatureFailed -> stringResource(R.string.music_recognition_signature_failed)
            MusicRecognitionErrorUi.RecordingFailed,
            MusicRecognitionErrorUi.RecognitionFailed,
            -> stringResource(R.string.music_recognition_recognition_failed)
            MusicRecognitionErrorUi.NoMatch -> null
        }

    val cardShape = VibraShapes.ExtraLarge
    val cardBg = resolveContentGlassColor(colors.contentGlassFallback, Color.Unspecified)
    val cardStroke = resolveContentGlassStroke(colors.surfaceStroke, Color.Unspecified)

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(cardShape)
                .background(cardBg, cardShape)
                .then(if (cardStroke.alpha > 0f) Modifier.border(1.dp, cardStroke, cardShape) else Modifier)
                .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(if (isPermissionError) colors.badgeFill else VibraNoir.DangerContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(if (isPermissionError) VibraIcons.Mic else VibraIcons.Search),
                contentDescription = null,
                tint = if (isPermissionError) colors.accent else VibraNoir.Danger,
                modifier = Modifier.size(30.dp),
            )
        }

        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = colors.accent,
            textAlign = TextAlign.Center,
        )

        message?.let {
            Text(
                text = it,
                style = VibraSettingsTokens.RowSubtitleStyle,
                color = colors.muted,
                textAlign = TextAlign.Center,
            )
        }

        Spacer(Modifier.height(4.dp))

        VibraPrimaryWhiteButton(
            text =
                stringResource(
                    if (isPermissionError) {
                        R.string.music_recognition_permission_action
                    } else {
                        R.string.music_recognition_listen_again
                    },
                ),
            icon = if (isPermissionError) VibraIcons.Mic else VibraIcons.Restart,
            onClick = if (isPermissionError) onAllowPermission else onListen,
            height = 50.dp,
        )
    }
}

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

private fun openAppSettings(context: Context) {
    runCatching {
        val intent =
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}

private enum class RecognitionContentKey {
    Empty,
    Listening,
    Processing,
    Success,
    Error,
}

private fun MusicRecognitionScreenState.contentKey(): RecognitionContentKey =
    when (this) {
        is MusicRecognitionScreenState.Empty -> RecognitionContentKey.Empty
        is MusicRecognitionScreenState.Loading ->
            when (phase) {
                RecognitionPhaseUi.Listening -> RecognitionContentKey.Listening
                RecognitionPhaseUi.Processing -> RecognitionContentKey.Processing
            }
        is MusicRecognitionScreenState.Success -> RecognitionContentKey.Success
        is MusicRecognitionScreenState.Error -> RecognitionContentKey.Error
    }
