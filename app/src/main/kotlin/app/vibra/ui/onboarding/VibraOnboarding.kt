/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.vibra.ui.onboarding

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vibra.ui.components.VibraGlassCard
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.components.VibraLogoMark
import app.vibra.ui.components.VibraPrimaryWhiteButton
import app.vibra.ui.components.VibraRadio
import app.vibra.ui.components.VibraRenderMode
import app.vibra.ui.components.VibraSwitch
import app.vibra.ui.components.rememberVibraRenderMode
import app.vibra.ui.components.rememberVibraSharedBlurLayer
import app.vibra.ui.components.vibraSharedBlurSource
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.VibraPressScale
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.motion.vibraPressScale
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraShapes
import app.vibra.ui.theme.VibraTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.HomeStyle
import moe.rukamori.archivetune.constants.HomeStyleKey
import moe.rukamori.archivetune.utils.rememberPreference

/** Plain mutable anchor holder (zero Compose recompositions when layout bounds update). */
private class OnboardingBoundsHolder {
    var welcomeLogoBounds: Rect? = null
    var letsGoBounds: Rect? = null
}

/**
 * Noir Moderno v2 Onboarding — Option B (5 steps + first-launch cinematic intro):
 * 0. First-launch Intro -> full-screen zoomed looping video + translucent blurred VIBRA logo -> zoom-out into UI
 * 1. Welcome     -> Logo + atmospheric video/fallback + "→ Continue"
 * 2. Import      -> YouTube Music, Spotify, Restore from backup + adaptive Skip / Continue CTA
 * 3. Permissions -> Optional Notifications + Music on this phone switches (with Settings & ON_RESUME sync)
 * 4. ChooseHome  -> Side-by-side "vibra" vs "Classic" wireframes (synced with DataStore HomeStyleKey)
 * 5. HowItWorks  -> Dynamic Card 1 (VIBRA vs Classic) + Card 2 (3-module Dock) + "▶ Let's go" morph
 */
@Composable
fun VibraOnboarding(
    viewModel: VibraOnboardingViewModel,
    onSignInYouTube: () -> Unit,
    onSignInSpotify: () -> Unit,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
    onRestoreBackup: () -> Unit = {},
    onLaunchHome: (startBounds: Rect?, target: OnboardingMorphTarget, homeStyle: HomeStyle) -> Unit = { _, _, _ ->
        onFinished()
    },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptics = rememberVibraHaptics()
    val reducedMotion = rememberReducedMotion()
    val renderMode = rememberVibraRenderMode()
    var savedHomeStyle by rememberPreference(HomeStyleKey, HomeStyle.VIBRA.name)
    val boundsHolder = remember { OnboardingBoundsHolder() }

    // Keep ViewModel HomeStyle synchronized with persisted DataStore (e.g. after restoring a backup in Step 2).
    LaunchedEffect(savedHomeStyle) {
        val persisted = HomeStyle.entries.firstOrNull { it.name == savedHomeStyle } ?: HomeStyle.VIBRA
        viewModel.syncInitialHomeStyle(persisted)
    }

    // ── First-launch cinematic intro state ──────────────────────────────────────────────────────
    val shouldPlayIntro = !state.introCompleted && !reducedMotion && state.step == OnboardingStep.Welcome
    var introPhase by remember {
        mutableStateOf(
            if (shouldPlayIntro) OnboardingIntroPhase.Holding else OnboardingIntroPhase.Completed,
        )
    }
    val introZoomProgress = remember { Animatable(if (shouldPlayIntro) 0f else 1f) }
    val introBreathClock = remember { mutableFloatStateOf(0f) }
    val introBlurRefreshTick = remember { mutableIntStateOf(0) }
    var firstVideoFrameReady by remember { mutableStateOf(false) }
    var skipHoldRequested by remember { mutableStateOf(false) }

    val introSharedBlur = rememberVibraSharedBlurLayer("OnboardingIntro", minCaptureIntervalMs = 32L)
    DisposableEffect(introSharedBlur) {
        onDispose { introSharedBlur.discard() }
    }
    LaunchedEffect(introPhase) {
        if (introPhase == OnboardingIntroPhase.Completed) {
            introSharedBlur.discard()
        }
    }

    // Immediately bypass intro if ReducedMotion is enabled or user already advanced past Welcome.
    LaunchedEffect(reducedMotion, state.step, state.introCompleted) {
        if ((reducedMotion || state.step != OnboardingStep.Welcome || state.introCompleted) &&
            introPhase != OnboardingIntroPhase.Completed
        ) {
            introZoomProgress.snapTo(1f)
            introPhase = OnboardingIntroPhase.Completed
            viewModel.markIntroCompleted()
        }
    }

    // Gentle logo breath + 30 Hz draw-phase refresh pulse for live video backdrop blur strictly while Holding.
    val animateIntroHold = introPhase == OnboardingIntroPhase.Holding && !reducedMotion
    LaunchedEffect(animateIntroHold, renderMode) {
        if (!animateIntroHold) return@LaunchedEffect
        var startNanos = 0L
        var lastBlurTickNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                if (startNanos == 0L) startNanos = frameNanos
                introBreathClock.floatValue = (frameNanos - startNanos) / 1_000_000_000f
                if (renderMode == VibraRenderMode.FULL && (frameNanos - lastBlurTickNanos) >= 32_000_000L) {
                    lastBlurTickNanos = frameNanos
                    introBlurRefreshTick.intValue += 1
                }
            }
        }
    }

    // Orchestrate: wait for live video frame (bounded) -> calm hold (tappable to skip) -> smooth zoom-out -> Completed.
    LaunchedEffect(shouldPlayIntro) {
        if (!shouldPlayIntro) {
            if (!state.introCompleted) viewModel.markIntroCompleted()
            return@LaunchedEffect
        }
        withTimeoutOrNull(OnboardingIntroMath.INTRO_FIRST_FRAME_TIMEOUT_MS) {
            snapshotFlow { firstVideoFrameReady || skipHoldRequested }.first { it }
        }
        if (!skipHoldRequested) {
            withTimeoutOrNull(OnboardingIntroMath.INTRO_HOLD_MS) {
                snapshotFlow { skipHoldRequested }.first { it }
            }
        }
        if (introPhase == OnboardingIntroPhase.Completed) return@LaunchedEffect
        introPhase = OnboardingIntroPhase.ZoomingOut
        introZoomProgress.animateTo(
            targetValue = 1f,
            animationSpec =
                tween(
                    durationMillis = OnboardingIntroMath.INTRO_ZOOM_OUT_DURATION_MS,
                    easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f),
                ),
        )
        introPhase = OnboardingIntroPhase.Completed
        viewModel.markIntroCompleted()
    }

    // ── Permissions state (refreshed automatically on ON_RESUME after returning from Settings) ──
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

    DisposableEffect(lifecycleOwner, context, notificationPermission, audioPermission) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    val notifNow =
                        notificationPermission == null ||
                            ContextCompat.checkSelfPermission(context, notificationPermission) ==
                            PackageManager.PERMISSION_GRANTED
                    notificationsGranted = notifNow
                    if (notifNow) notificationsDenied = false

                    val musicNow =
                        ContextCompat.checkSelfPermission(context, audioPermission) == PackageManager.PERMISSION_GRANTED
                    musicGranted = musicNow
                    if (musicNow) musicDenied = false
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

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
    val fadeFastSpec = VibraMotion.fadeFast<Float>()
    val introOverlayVisible = introPhase != OnboardingIntroPhase.Completed && state.step == OnboardingStep.Welcome
    val introInteractiveReached by remember { derivedStateOf { introZoomProgress.value >= 0.72f } }
    val bottomBarInteractive = !introOverlayVisible || introInteractiveReached
    val density = LocalDensity.current
    val ctaDriftPx = with(density) { 26.dp.toPx() }

    Box(modifier = modifier.fillMaxSize()) {
        // Layer 0: Looping atmospheric video + optional API 31+ shared blur capture strictly during intro.
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .vibraSharedBlurSource(
                        layer = introSharedBlur,
                        enabled = { introOverlayVisible && renderMode == VibraRenderMode.FULL },
                        frozen = { introPhase == OnboardingIntroPhase.ZoomingOut },
                    ).drawWithContent {
                        if (introPhase == OnboardingIntroPhase.Holding && renderMode == VibraRenderMode.FULL) {
                            @Suppress("UNUSED_VARIABLE")
                            val pulse = introBlurRefreshTick.intValue
                        }
                        drawContent()
                    },
        ) {
            OnboardingBackgroundLayer(
                isWelcomeStep = state.step == OnboardingStep.Welcome,
                videoScale = {
                    if (state.step == OnboardingStep.Welcome && introPhase != OnboardingIntroPhase.Completed) {
                        OnboardingIntroMath.videoScale(introZoomProgress.value)
                    } else {
                        1f
                    }
                },
                scrimAlpha = {
                    if (state.step == OnboardingStep.Welcome && introPhase != OnboardingIntroPhase.Completed) {
                        OnboardingIntroMath.scrimAlpha(introZoomProgress.value)
                    } else {
                        1f
                    }
                },
                onFirstFrameRendered = { firstVideoFrameReady = true },
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Layer 1: Foreground onboarding UI (emerges smoothly during zoom-out on Step 1).
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = VibraDimens.Gutter),
        ) {
            AnimatedVisibility(
                visible = state.step != OnboardingStep.Welcome,
                enter = fadeIn(fadeSpec) + expandVertically(expandFrom = Alignment.Top),
                exit = fadeOut(fadeFastSpec) + shrinkVertically(shrinkTowards = Alignment.Top),
            ) {
                OnboardingTopProgress(
                    steps = state.steps,
                    current = state.step,
                    onBack = {
                        haptics.press()
                        viewModel.back()
                    },
                )
            }
            if (state.step == OnboardingStep.Welcome) {
                Spacer(Modifier.height(12.dp))
            }

            AnimatedContent(
                targetState = state.step,
                transitionSpec = {
                    if (reducedMotion) {
                        fadeIn(snap()) togetherWith fadeOut(snap())
                    } else {
                        val direction = if (state.back) -1 else 1
                        (slideInHorizontally(slideSpec) { it / 4 * direction } + fadeIn(fadeSpec)) togetherWith
                            (slideOutHorizontally(slideSpec) { -it / 4 * direction } + fadeOut(fadeSpec))
                    }.using(SizeTransform(clip = false))
                },
                label = "onboardingScene",
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) { step ->
                when (step) {
                    OnboardingStep.Welcome ->
                        WelcomeScene(
                            reducedMotion = reducedMotion,
                            introOverlayVisible = introOverlayVisible,
                            introUiReveal = {
                                if (introPhase == OnboardingIntroPhase.Completed) {
                                    1f
                                } else {
                                    OnboardingIntroMath.uiRevealProgress(introZoomProgress.value)
                                }
                            },
                            onLogoBounds = { rect -> boundsHolder.welcomeLogoBounds = rect },
                        )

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

                    OnboardingStep.Permissions ->
                        PermissionsScene(
                            notificationsRuntimeRequired = notificationPermission != null,
                            notificationsGranted = notificationsGranted,
                            notificationsDenied = notificationsDenied,
                            musicGranted = musicGranted,
                            musicDenied = musicDenied,
                            onToggleNotifications = {
                                haptics.press()
                                if (notificationPermission == null) return@PermissionsScene
                                if (notificationsGranted || notificationsDenied) {
                                    openAppSettings(context)
                                } else {
                                    notificationsLauncher.launch(notificationPermission)
                                }
                            },
                            onToggleMusic = {
                                haptics.press()
                                if (musicGranted || musicDenied) {
                                    openAppSettings(context)
                                } else {
                                    musicLauncher.launch(audioPermission)
                                }
                            },
                        )

                    OnboardingStep.ChooseHome ->
                        ChooseHomeScene(
                            selected = state.selectedHomeStyle,
                            onSelect = { style ->
                                haptics.press()
                                savedHomeStyle = style.name
                                viewModel.setHomeStyle(style)
                            },
                        )

                    OnboardingStep.HowItWorks ->
                        HowItWorksScene(
                            selectedHomeStyle = state.selectedHomeStyle,
                        )
                }
            }

            OnboardingBottomBar(
                step = state.step,
                state = state,
                interactive = bottomBarInteractive,
                onSkipImport = {
                    haptics.press()
                    viewModel.next()
                },
                onPrimary = {
                    when (state.step) {
                        OnboardingStep.ChooseHome -> {
                            savedHomeStyle = state.selectedHomeStyle.name
                            viewModel.next()
                        }
                        OnboardingStep.HowItWorks -> {
                            savedHomeStyle = state.selectedHomeStyle.name
                            onLaunchHome(boundsHolder.letsGoBounds, state.launchMorphTarget, state.selectedHomeStyle)
                        }
                        else -> viewModel.next()
                    }
                },
                onLetsGoBounds = { rect -> boundsHolder.letsGoBounds = rect },
                modifier =
                    Modifier.graphicsLayer {
                        if (state.step == OnboardingStep.Welcome && introPhase != OnboardingIntroPhase.Completed) {
                            val ui = OnboardingIntroMath.uiRevealProgress(introZoomProgress.value)
                            alpha = ui
                            translationY = (1f - ui) * ctaDriftPx
                            val s = 0.96f + 0.04f * ui
                            transformOrigin = TransformOrigin.Center
                            scaleX = s
                            scaleY = s
                        }
                    },
            )
        }

        // Layer 2: Centered semi-transparent blurred-glass VIBRA logo during first-launch intro.
        if (introOverlayVisible) {
            OnboardingIntroLogoOverlay(
                phase = introPhase,
                zoomProgress = { introZoomProgress.value },
                breathClockSeconds = { introBreathClock.floatValue },
                welcomeLogoBounds = { boundsHolder.welcomeLogoBounds },
                sharedBlur = introSharedBlur,
                onTapSkipHold = { skipHoldRequested = true },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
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

@Composable
private fun OnboardingTopProgress(
    steps: List<OnboardingStep>,
    current: OnboardingStep,
    onBack: () -> Unit,
) {
    val colors = VibraTheme.colors
    val activeIdx = steps.indexOf(current).coerceAtLeast(0)
    val backInteraction = remember { MutableInteractionSource() }
    val backPressed by backInteraction.collectIsPressedAsState()
    val stepDescription = stringResource(R.string.vibra_onb_step, activeIdx + 1, steps.size)
    val fillSpec = VibraMotion.fadeDefault<Color>()

    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 48 dp minimum accessible touch target wrapping the sleek 40 dp glass Back pill.
        Box(
            modifier =
                Modifier
                    .heightIn(min = 48.dp)
                    .clickable(
                        interactionSource = backInteraction,
                        indication = null,
                        role = Role.Button,
                        onClick = onBack,
                    ),
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(
                modifier =
                    Modifier
                        .height(40.dp)
                        .vibraPressScale(backPressed, VibraPressScale.Card)
                        .clip(VibraShapes.Pill)
                        .background(if (backPressed) colors.tappedSurface else colors.surface)
                        .border(1.dp, colors.surfaceStroke, VibraShapes.Pill)
                        .padding(start = 10.dp, end = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    painter = painterResource(VibraIcons.Back),
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(R.string.back_button_desc),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.accent,
                    maxLines = 1,
                )
            }
        }

        Row(
            modifier =
                Modifier
                    .weight(1f)
                    .clearAndSetSemantics { contentDescription = stepDescription },
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            steps.forEachIndexed { idx, _ ->
                val filled = idx <= activeIdx
                val segmentColorState =
                    animateColorAsState(
                        targetValue = if (filled) colors.accent else colors.hairlineDivider,
                        animationSpec = fillSpec,
                        label = "onboardingProgressSegment_$idx",
                    )
                Box(
                    modifier =
                        Modifier
                            .weight(1f)
                            .height(3.dp)
                            .clip(VibraShapes.Pill)
                            .drawBehind { drawRect(segmentColorState.value) },
                )
            }
        }
    }
}

@Composable
private fun WelcomeScene(
    reducedMotion: Boolean,
    introOverlayVisible: Boolean,
    introUiReveal: () -> Float,
    onLogoBounds: (Rect) -> Unit,
) {
    val colors = VibraTheme.colors
    val density = LocalDensity.current
    val driftPx = with(density) { 24.dp.toPx() }
    val revisitReveal = remember { Animatable(if (reducedMotion || introOverlayVisible) 1f else 0f) }

    LaunchedEffect(Unit) {
        if (!reducedMotion && !introOverlayVisible) {
            revisitReveal.animateTo(
                targetValue = 1f,
                animationSpec = VibraMotion.revealOnEnterSpec(reducedMotion = false),
            )
        } else {
            revisitReveal.snapTo(1f)
        }
    }

    val appName = stringResource(R.string.app_name)
    val prefix = stringResource(R.string.vibra_onboarding_welcome_prefix)

    // BoxWithConstraints + verticalScroll guarantees zero clipping even on compact phones or high font scales.
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = maxHeight)
                    .verticalScroll(rememberScrollState())
                    .padding(top = 28.dp, bottom = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Top VIBRA logo mark — kept at alpha 0 while the intro glass logo flies onto its exact bounds.
            Box(
                modifier =
                    Modifier
                        .onGloballyPositioned { coords ->
                            val rect = coords.boundsInRoot()
                            if (!rect.isEmpty) onLogoBounds(rect)
                        }.graphicsLayer {
                            if (introOverlayVisible) {
                                alpha = 0f
                            } else {
                                val p = revisitReveal.value
                                alpha = p
                                val s = 0.94f + 0.06f * p
                                scaleX = s
                                scaleY = s
                            }
                        }.semantics { contentDescription = appName },
            ) {
                VibraLogoMark(
                    state = null,
                    color = colors.accent,
                    width = WelcomeLogoWidthDp,
                    height = WelcomeLogoHeightDp,
                )
            }

            Spacer(Modifier.height(28.dp))

            // Lower-third editorial headline + calm subtitle above the thumb-zone CTA.
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            val p = if (introOverlayVisible) introUiReveal() else revisitReveal.value
                            alpha = p
                            translationY = (1f - p) * driftPx
                            val s = 0.97f + 0.03f * p
                            transformOrigin = TransformOrigin.Center
                            scaleX = s
                            scaleY = s
                        },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text =
                        buildAnnotatedString {
                            withStyle(SpanStyle(color = colors.accent, fontWeight = FontWeight.Bold)) {
                                append(OnboardingIntroMath.formatWelcomeHeadlinePrefix(prefix))
                            }
                            withStyle(
                                SpanStyle(
                                    color = colors.accent,
                                    fontWeight = FontWeight.Bold,
                                    fontStyle = FontStyle.Italic,
                                ),
                            ) {
                                append("vibra")
                            }
                        },
                    style =
                        MaterialTheme.typography.displaySmall.copy(
                            fontSize = 36.sp,
                            lineHeight = 42.sp,
                            letterSpacing = (-0.6).sp,
                        ),
                    textAlign = TextAlign.Center,
                )

                Text(
                    text = stringResource(R.string.vibra_onboarding_welcome_body),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.muted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
            }
        }
    }
}

@Composable
private fun ImportScene(
    state: OnboardingUiState,
    onYouTube: () -> Unit,
    onSpotify: () -> Unit,
    onRestoreBackup: () -> Unit,
) {
    val colors = VibraTheme.colors
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 10.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.vibra_onboarding_import_title),
            style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold),
            color = colors.accent,
        )
        Text(
            text = stringResource(R.string.vibra_onboarding_import_body),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.secondary,
        )

        Spacer(Modifier.height(4.dp))

        ImportSourceCard(
            title = stringResource(R.string.vibra_onb_account_youtube),
            subtitle = stringResource(R.string.vibra_onb_account_youtube_note),
            iconRes = VibraIcons.UserCircle,
            connected = state.youTubeConnected,
            loading = state.loadingYouTube,
            actionLabel = stringResource(R.string.vibra_connect),
            connectedLabel = stringResource(R.string.vibra_onb_account_connected),
            onClick = onYouTube,
        )

        ImportSourceCard(
            title = stringResource(R.string.vibra_onb_account_spotify),
            subtitle = stringResource(R.string.vibra_onb_account_spotify_note),
            iconRes = VibraIcons.MusicNoteBold,
            connected = state.spotifyConnected,
            loading = state.loadingSpotify,
            actionLabel = stringResource(R.string.vibra_connect),
            connectedLabel = stringResource(R.string.vibra_onb_account_connected),
            onClick = onSpotify,
        )

        ImportSourceCard(
            title = stringResource(R.string.vibra_onboarding_restore_backup),
            subtitle = stringResource(R.string.vibra_onboarding_restore_backup_desc),
            iconRes = VibraIcons.CloudUpload,
            connected = state.backupRestored,
            loading = false,
            actionLabel = stringResource(R.string.vibra_onboarding_restore_action),
            connectedLabel = stringResource(R.string.vibra_onboarding_backup_restored),
            onClick = onRestoreBackup,
        )

        Spacer(Modifier.height(6.dp))

        Text(
            text = stringResource(R.string.vibra_onboarding_import_honest_note),
            style = MaterialTheme.typography.bodySmall,
            color = colors.secondary,
            lineHeight = 18.sp,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

private enum class ImportBadgeState { Loading, Connected, Idle }

@Composable
private fun ImportSourceCard(
    title: String,
    subtitle: String,
    iconRes: Int,
    connected: Boolean,
    loading: Boolean,
    actionLabel: String,
    connectedLabel: String,
    onClick: () -> Unit,
) {
    val colors = VibraTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val strokeColor by animateColorAsState(
        targetValue = if (connected) colors.accent.copy(alpha = 0.45f) else colors.surfaceStroke,
        animationSpec = VibraMotion.fadeDefault(),
        label = "importCardStroke",
    )
    val badgeState =
        when {
            loading -> ImportBadgeState.Loading
            connected -> ImportBadgeState.Connected
            else -> ImportBadgeState.Idle
        }
    val fadeInSpec = VibraMotion.fadeDefault<Float>()
    val fadeOutSpec = VibraMotion.fadeFast<Float>()
    val isInteractive = !loading && !connected

    VibraGlassCard(
        shape = VibraShapes.Large,
        fill = if (pressed && isInteractive) colors.tappedSurface else colors.surface,
        stroke = strokeColor,
        modifier =
            Modifier
                .fillMaxWidth()
                .vibraPressScale(pressed && isInteractive, VibraPressScale.Row)
                .clip(VibraShapes.Large)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    enabled = isInteractive,
                    role = Role.Button,
                    onClick = onClick,
                ),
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
                        .background(colors.badgeFill),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.accent,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.secondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            AnimatedContent(
                targetState = badgeState,
                transitionSpec = { fadeIn(fadeInSpec) togetherWith fadeOut(fadeOutSpec) },
                label = "importBadgeState",
            ) { state ->
                when (state) {
                    ImportBadgeState.Loading -> VibraLoadingIndicator(Modifier.size(22.dp))
                    ImportBadgeState.Connected ->
                        Surface(
                            shape = VibraShapes.Pill,
                            color = colors.accent,
                            contentColor = colors.onAccent,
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
                                    text = connectedLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                )
                            }
                        }
                    ImportBadgeState.Idle ->
                        Surface(
                            shape = VibraShapes.Pill,
                            color = colors.badgeFill,
                            contentColor = colors.accent,
                            border = BorderStroke(1.dp, colors.surfaceStroke),
                        ) {
                            Text(
                                text = actionLabel,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                }
            }
        }
    }
}

@Composable
private fun PermissionsScene(
    notificationsRuntimeRequired: Boolean,
    notificationsGranted: Boolean,
    notificationsDenied: Boolean,
    musicGranted: Boolean,
    musicDenied: Boolean,
    onToggleNotifications: () -> Unit,
    onToggleMusic: () -> Unit,
) {
    val colors = VibraTheme.colors
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 10.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = stringResource(R.string.vibra_onboarding_permissions_title),
            style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold),
            color = colors.accent,
        )
        Text(
            text = stringResource(R.string.vibra_onboarding_permissions_body),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.secondary,
        )

        Spacer(Modifier.height(4.dp))

        VibraGlassCard(
            shape = VibraShapes.Large,
            stroke = colors.surfaceStroke,
            modifier = Modifier.fillMaxWidth(),
        ) {
            PermissionToggleRow(
                title = stringResource(R.string.vibra_onboarding_perm_notifications),
                subtitle =
                    when {
                        !notificationsRuntimeRequired -> stringResource(R.string.vibra_onboarding_perm_always_on)
                        notificationsDenied && !notificationsGranted ->
                            stringResource(R.string.vibra_onboarding_perm_denied)
                        else -> stringResource(R.string.vibra_onboarding_perm_notifications_desc)
                    },
                iconRes = VibraIcons.Bell,
                checked = notificationsGranted,
                enabled = notificationsRuntimeRequired,
                onToggle = onToggleNotifications,
            )

            HorizontalDivider(
                thickness = 1.dp,
                color = colors.hairlineDivider,
                modifier = Modifier.padding(horizontal = 16.dp),
            )

            PermissionToggleRow(
                title = stringResource(R.string.vibra_onboarding_perm_music),
                subtitle =
                    if (musicDenied && !musicGranted) {
                        stringResource(R.string.vibra_onboarding_perm_denied)
                    } else {
                        stringResource(R.string.vibra_onboarding_perm_music_desc)
                    },
                iconRes = VibraIcons.Folder,
                checked = musicGranted,
                enabled = true,
                onToggle = onToggleMusic,
            )
        }

        Text(
            text = stringResource(R.string.vibra_onboarding_permissions_note),
            style = MaterialTheme.typography.bodySmall,
            color = colors.secondary,
            lineHeight = 18.sp,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

@Composable
private fun PermissionToggleRow(
    title: String,
    subtitle: String,
    iconRes: Int,
    checked: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
) {
    val colors = VibraTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .vibraPressScale(pressed && enabled, VibraPressScale.Row)
                .toggleable(
                    value = checked,
                    enabled = enabled,
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Switch,
                    onValueChange = { onToggle() },
                ).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(colors.badgeFill),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = colors.accent.copy(alpha = if (enabled) 1f else 0.65f),
                modifier = Modifier.size(20.dp),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = colors.accent.copy(alpha = if (enabled) 1f else 0.72f),
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.secondary,
            )
        }
        // Pass onCheckedChange = null so the outer Row owns the single TalkBack Switch node.
        VibraSwitch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
        )
    }
}

@Composable
private fun ChooseHomeScene(
    selected: HomeStyle,
    onSelect: (HomeStyle) -> Unit,
) {
    val colors = VibraTheme.colors
    val fadeInSpec = VibraMotion.fadeDefault<Float>()
    val fadeOutSpec = VibraMotion.fadeFast<Float>()

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 10.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = stringResource(R.string.vibra_onboarding_home_title),
            style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold),
            color = colors.accent,
        )
        Text(
            text = stringResource(R.string.vibra_onboarding_home_body),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.secondary,
        )

        Spacer(Modifier.height(4.dp))

        // Side-by-side clean Noir wireframe cards: vibra vs Classic
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            HomeStyleWireframeCard(
                title = stringResource(R.string.vibra_home_style_vibra),
                selected = selected == HomeStyle.VIBRA,
                isEditorial = true,
                onClick = { onSelect(HomeStyle.VIBRA) },
                modifier = Modifier.weight(1f),
            )
            HomeStyleWireframeCard(
                title = stringResource(R.string.vibra_home_style_classic),
                selected = selected == HomeStyle.CLASSIC,
                isEditorial = false,
                onClick = { onSelect(HomeStyle.CLASSIC) },
                modifier = Modifier.weight(1f),
            )
        }

        // Dynamic subtitle reflecting the currently chosen HomeStyle
        AnimatedContent(
            targetState = selected,
            transitionSpec = { fadeIn(fadeInSpec) togetherWith fadeOut(fadeOutSpec) },
            label = "homeStyleDynamicDescription",
        ) { style ->
            Text(
                text =
                    stringResource(
                        if (style == HomeStyle.VIBRA) {
                            R.string.vibra_home_style_vibra_desc
                        } else {
                            R.string.vibra_home_style_classic_desc
                        },
                    ),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.muted,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun HomeStyleWireframeCard(
    title: String,
    selected: Boolean,
    isEditorial: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VibraTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val strokeColor by animateColorAsState(
        targetValue = if (selected) colors.accent else colors.surfaceStroke,
        animationSpec = VibraMotion.fadeDefault(),
        label = "homeStyleCardStroke",
    )
    val fillColor by animateColorAsState(
        targetValue =
            when {
                pressed -> colors.tappedSurface
                selected -> colors.tappedSurface
                else -> colors.surface
            },
        animationSpec = VibraMotion.fadeFast(),
        label = "homeStyleCardFill",
    )

    VibraGlassCard(
        shape = VibraShapes.Large,
        fill = fillColor,
        stroke = strokeColor,
        modifier =
            modifier
                .vibraPressScale(pressed, VibraPressScale.Card)
                .clip(VibraShapes.Large)
                .selectable(
                    selected = selected,
                    interactionSource = interaction,
                    indication = null,
                    role = Role.RadioButton,
                    onClick = onClick,
                ),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Faithful miniature phone wireframe (purely decorative)
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(172.dp)
                        .clip(VibraShapes.Medium)
                        .background(colors.back.copy(alpha = 0.85f))
                        .border(1.dp, colors.hairlineDivider, VibraShapes.Medium)
                        .padding(10.dp)
                        .clearAndSetSemantics {},
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                // Centered top logo mark bar
                Box(
                    modifier =
                        Modifier
                            .align(Alignment.CenterHorizontally)
                            .size(width = 20.dp, height = 5.dp)
                            .clip(VibraShapes.Pill)
                            .background(colors.accent.copy(alpha = 0.7f)),
                )

                if (isEditorial) {
                    // VIBRA Hero: atmospheric "For You" block + Play glass circle
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(64.dp)
                                .clip(VibraShapes.Small)
                                .background(colors.surfaceFallback)
                                .border(1.dp, colors.hairlineDivider, VibraShapes.Small)
                                .padding(8.dp),
                    ) {
                        Column(
                            modifier = Modifier.align(Alignment.BottomStart),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(width = 44.dp, height = 8.dp)
                                    .clip(VibraShapes.Pill)
                                    .background(colors.accent.copy(alpha = 0.85f)),
                            )
                            Box(
                                Modifier
                                    .size(width = 30.dp, height = 4.dp)
                                    .clip(VibraShapes.Pill)
                                    .background(colors.muted.copy(alpha = 0.55f)),
                            )
                        }
                        Box(
                            modifier =
                                Modifier
                                    .align(Alignment.BottomEnd)
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(colors.badgeFill)
                                    .border(1.dp, colors.surfaceStroke, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(VibraIcons.Play),
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(9.dp),
                            )
                        }
                    }

                    // 3 Quick Access tiles
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        repeat(3) {
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(28.dp)
                                    .clip(VibraShapes.ExtraSmall)
                                    .background(colors.badgeFill),
                            )
                        }
                    }

                    // Bento wide card
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .clip(VibraShapes.Small)
                            .background(colors.surfaceStroke),
                    )
                } else {
                    // Classic Home: Greeting + chips + 2×3 quick picks + carousel
                    Box(
                        Modifier
                            .size(width = 58.dp, height = 8.dp)
                            .clip(VibraShapes.Pill)
                            .background(colors.accent.copy(alpha = 0.85f)),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(
                            Modifier
                                .size(width = 24.dp, height = 10.dp)
                                .clip(VibraShapes.Pill)
                                .background(colors.accent.copy(alpha = 0.7f)),
                        )
                        repeat(2) {
                            Box(
                                Modifier
                                    .size(width = 26.dp, height = 10.dp)
                                    .clip(VibraShapes.Pill)
                                    .background(colors.badgeFill),
                            )
                        }
                    }
                    // 2×3 quick picks grid
                    repeat(3) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            repeat(2) {
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .height(17.dp)
                                        .clip(VibraShapes.ExtraSmall)
                                        .background(colors.badgeFill),
                                )
                            }
                        }
                    }
                    // Carousel row below
                    Row(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        repeat(3) {
                            Box(
                                Modifier
                                    .weight(1f)
                                    .fillMaxSize()
                                    .clip(VibraShapes.ExtraSmall)
                                    .background(colors.surfaceStroke),
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = title,
                    style =
                        MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontStyle = if (isEditorial) FontStyle.Italic else FontStyle.Normal,
                        ),
                    color = colors.accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                // onClick = null so the card itself owns the single RadioButton accessibility node.
                VibraRadio(
                    selected = selected,
                    onClick = null,
                )
            }
        }
    }
}

@Composable
private fun HowItWorksScene(
    selectedHomeStyle: HomeStyle,
) {
    val colors = VibraTheme.colors

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 10.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.vibra_onboarding_how_title),
            style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold),
            color = colors.accent,
        )
        Text(
            text = stringResource(R.string.vibra_onboarding_how_body),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.secondary,
        )

        Spacer(Modifier.height(2.dp))

        // Card 1 — Dynamic based on Step 4 HomeStyle choice (VIBRA vs Classic)
        if (selectedHomeStyle == HomeStyle.VIBRA) {
            HowItWorksVibraHeroCard()
        } else {
            HowItWorksClassicHomeCard()
        }

        // Card 2 — One dock, everywhere (3 modules + 3 generous non-truncating micro-labels)
        HowItWorksDockCard()
    }
}

@Composable
private fun HowItWorksVibraHeroCard() {
    val colors = VibraTheme.colors
    VibraGlassCard(
        shape = VibraShapes.Large,
        stroke = colors.surfaceStroke,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Faithful miniature For You Hero: dark graded surface + subtle mosaic + real glass Play button
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(112.dp)
                        .clip(VibraShapes.Medium)
                        .background(colors.back)
                        .border(1.dp, colors.hairlineDivider, VibraShapes.Medium)
                        .drawWithCache {
                            val glow =
                                Brush.radialGradient(
                                    0.0f to colors.accent.copy(alpha = 0.14f),
                                    0.6f to colors.surfaceFallback.copy(alpha = 0.55f),
                                    1.0f to Color.Transparent,
                                    center = Offset(size.width * 0.74f, size.height * 0.44f),
                                    radius = size.maxDimension * 0.65f,
                                )
                            onDrawBehind { drawRect(brush = glow) }
                        }.padding(14.dp)
                        .clearAndSetSemantics {},
            ) {
                // Subtle muted 3×2 cover mosaic suggestion in background
                Column(
                    modifier = Modifier.align(Alignment.CenterStart),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    repeat(2) { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            repeat(3) { col ->
                                val tone = if ((row + col) % 2 == 0) colors.badgeFill else colors.surfaceStroke
                                Box(
                                    modifier =
                                        Modifier
                                            .size(34.dp)
                                            .clip(VibraShapes.ExtraSmall)
                                            .background(tone)
                                            .border(1.dp, colors.hairlineDivider, VibraShapes.ExtraSmall),
                                )
                            }
                        }
                    }
                }

                // Authentic circular frosted glass Play button (matching VibraHomeScreen Hero)
                Box(
                    modifier =
                        Modifier
                            .align(Alignment.CenterEnd)
                            .size(54.dp)
                            .clip(CircleShape)
                            .background(colors.surface)
                            .border(1.dp, colors.surfaceStroke, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(VibraIcons.Play),
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.vibra_onboarding_how_vibra_card_title),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.accent,
                )
                Text(
                    text = stringResource(R.string.vibra_onboarding_how_vibra_card_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.secondary,
                    lineHeight = 18.sp,
                )
            }
        }
    }
}

@Composable
private fun HowItWorksClassicHomeCard() {
    val colors = VibraTheme.colors
    VibraGlassCard(
        shape = VibraShapes.Large,
        stroke = colors.surfaceStroke,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Faithful miniature Classic Home preview: filter chips + 2×3 quick picks grid
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(VibraShapes.Medium)
                        .background(colors.back)
                        .border(1.dp, colors.hairlineDivider, VibraShapes.Medium)
                        .padding(12.dp)
                        .clearAndSetSemantics {},
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        Modifier
                            .size(width = 36.dp, height = 14.dp)
                            .clip(VibraShapes.Pill)
                            .background(colors.accent.copy(alpha = 0.85f)),
                    )
                    repeat(3) {
                        Box(
                            Modifier
                                .size(width = 42.dp, height = 14.dp)
                                .clip(VibraShapes.Pill)
                                .background(colors.badgeFill)
                                .border(1.dp, colors.hairlineDivider, VibraShapes.Pill),
                        )
                    }
                }
                repeat(3) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        repeat(2) {
                            Row(
                                modifier =
                                    Modifier
                                        .weight(1f)
                                        .height(22.dp)
                                        .clip(VibraShapes.ExtraSmall)
                                        .background(colors.surface)
                                        .border(1.dp, colors.hairlineDivider, VibraShapes.ExtraSmall)
                                        .padding(horizontal = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    Modifier
                                        .size(12.dp)
                                        .clip(VibraShapes.ExtraSmall)
                                        .background(colors.badgeFill),
                                )
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .height(5.dp)
                                        .clip(VibraShapes.Pill)
                                        .background(colors.muted.copy(alpha = 0.45f)),
                                )
                            }
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.vibra_onboarding_how_classic_card_title),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.accent,
                )
                Text(
                    text = stringResource(R.string.vibra_onboarding_how_classic_card_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.secondary,
                    lineHeight = 18.sp,
                )
            }
        }
    }
}

@Composable
private fun HowItWorksDockCard() {
    val colors = VibraTheme.colors
    VibraGlassCard(
        shape = VibraShapes.Large,
        stroke = colors.surfaceStroke,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(VibraShapes.Medium)
                        .background(colors.back)
                        .border(1.dp, colors.hairlineDivider, VibraShapes.Medium)
                        .padding(horizontal = 12.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Authentic 3-module Dock: [Profile Avatar] [Miniplayer Pill] [Search]
                Row(
                    modifier = Modifier.fillMaxWidth().clearAndSetSemantics {},
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .size(46.dp)
                                .clip(CircleShape)
                                .background(colors.floatingSurface)
                                .border(1.dp, colors.surfaceStroke, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(VibraIcons.UserCircle),
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(19.dp),
                        )
                    }

                    Row(
                        modifier =
                            Modifier
                                .weight(1f)
                                .height(46.dp)
                                .clip(VibraShapes.Pill)
                                .background(colors.floatingSurface)
                                .border(1.dp, colors.surfaceStroke, VibraShapes.Pill)
                                .padding(horizontal = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(colors.badgeFill),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(VibraIcons.Play),
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth(0.72f)
                                    .height(6.dp)
                                    .clip(VibraShapes.Pill)
                                    .background(colors.accent.copy(alpha = 0.78f)),
                            )
                            Box(
                                Modifier
                                    .fillMaxWidth(0.45f)
                                    .height(4.dp)
                                    .clip(VibraShapes.Pill)
                                    .background(colors.secondary.copy(alpha = 0.65f)),
                            )
                        }
                    }

                    Box(
                        modifier =
                            Modifier
                                .size(46.dp)
                                .clip(CircleShape)
                                .background(colors.floatingSurface)
                                .border(1.dp, colors.surfaceStroke, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(VibraIcons.Search),
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }

                // 3 balanced micro-labels aligned under each Dock module with generous room for Italian & font scaling
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.vibra_onboarding_dock_label_library),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                        color = colors.secondary,
                        textAlign = TextAlign.Start,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(0.30f).padding(start = 2.dp),
                    )
                    Text(
                        text = stringResource(R.string.vibra_onboarding_dock_label_player),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                        color = colors.secondary,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(0.40f),
                    )
                    Text(
                        text = stringResource(R.string.vibra_onboarding_dock_label_search),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                        color = colors.secondary,
                        textAlign = TextAlign.End,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(0.30f).padding(end = 4.dp),
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.vibra_onboarding_how_dock_title),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.accent,
                )
                Text(
                    text = stringResource(R.string.vibra_onboarding_how_dock_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.secondary,
                    lineHeight = 18.sp,
                )
            }
        }
    }
}

@Composable
private fun OnboardingBottomBar(
    step: OnboardingStep,
    state: OnboardingUiState,
    interactive: Boolean,
    onSkipImport: () -> Unit,
    onPrimary: () -> Unit,
    onLetsGoBounds: (Rect) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VibraTheme.colors
    val fadeInSpec = VibraMotion.fadeDefault<Float>()
    val fadeOutSpec = VibraMotion.fadeFast<Float>()

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(top = 12.dp, bottom = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (step == OnboardingStep.Import) {
            // Adaptive anti-friction CTA:
            // - 0 sources active -> text-only Skip with zero background
            // - >= 1 source active -> primary white pill "→ Continue"
            AnimatedContent(
                targetState = state.importCtaMode,
                transitionSpec = { fadeIn(fadeInSpec) togetherWith fadeOut(fadeOutSpec) },
                label = "importAdaptiveCta",
                modifier = Modifier.fillMaxWidth(),
            ) { mode ->
                when (mode) {
                    OnboardingImportCtaMode.SKIP_TEXT -> {
                        val skipInteraction = remember { MutableInteractionSource() }
                        val skipPressed by skipInteraction.collectIsPressedAsState()
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = VibraDimens.PillButtonHeight)
                                    .vibraPressScale(skipPressed, VibraPressScale.Card)
                                    .clip(VibraShapes.Pill)
                                    .clickable(
                                        interactionSource = skipInteraction,
                                        indication = null,
                                        enabled = interactive,
                                        role = Role.Button,
                                        onClick = onSkipImport,
                                    ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.vibra_onboarding_skip),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.muted,
                            )
                        }
                    }

                    OnboardingImportCtaMode.CONTINUE_PILL -> {
                        VibraPrimaryWhiteButton(
                            text = stringResource(R.string.vibra_onboarding_continue),
                            onClick = { if (interactive) onPrimary() },
                            icon = VibraIcons.ArrowRight,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        } else {
            val isLaunch = step == OnboardingStep.HowItWorks
            val label =
                if (isLaunch) {
                    stringResource(R.string.vibra_onboarding_lets_go)
                } else {
                    stringResource(R.string.vibra_onboarding_continue)
                }
            val icon = if (isLaunch) VibraIcons.Play else VibraIcons.ArrowRight
            VibraPrimaryWhiteButton(
                text = label,
                onClick = { if (interactive) onPrimary() },
                icon = icon,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .then(
                            if (isLaunch) {
                                Modifier.onGloballyPositioned { coords ->
                                    val rect = coords.boundsInRoot()
                                    if (!rect.isEmpty) onLetsGoBounds(rect)
                                }
                            } else {
                                Modifier
                            },
                        ),
            )
        }
    }
}
