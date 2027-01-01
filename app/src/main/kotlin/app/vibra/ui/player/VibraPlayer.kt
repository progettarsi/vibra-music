/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.vibra.ui.player

import android.net.Uri
import android.os.Build
import androidx.activity.compose.PredictiveBackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import app.vibra.ui.motion.clickable
import androidx.compose.foundation.clickable as foundationClickable
import app.vibra.ui.motion.interactiveSurface
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.media3.common.Player
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import dagger.hilt.android.EntryPointAccessors
import app.vibra.modules.core.PlayerSkinsEntryPoint
import app.vibra.ui.player.mochy.MochyPlayerDslHost
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.circle
import androidx.graphics.shapes.rectangle
import androidx.graphics.shapes.toPath
import android.graphics.Path as AndroidPath
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.asComposePath
import kotlin.math.PI
import kotlin.math.sin
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.C
import androidx.media3.common.Player.REPEAT_MODE_ALL
import androidx.media3.common.Player.REPEAT_MODE_OFF
import androidx.media3.common.Player.REPEAT_MODE_ONE
import androidx.navigation.NavController
import app.vibra.canvas.CanvasArtwork
import app.vibra.canvas.CanvasEnabledKey
import app.vibra.canvas.CanvasFormatPriority
import app.vibra.canvas.CanvasFormatPriorityKey
import app.vibra.canvas.CanvasRepository
import app.vibra.domain.playback.PlaybackFacade
import app.vibra.domain.settings.rememberVibraSetting
import app.vibra.hybrid.isHybridTrackId
import app.vibra.playback.ExternalAwareMediaSourceFactory
import app.vibra.player.resolvePreferredCoverUrl
import app.vibra.ui.motion.LocalAmbientMotion
import moe.rukamori.archivetune.constants.HideVideoKey
import moe.rukamori.archivetune.constants.PlayerArtworkVideoEnabledKey
import app.vibra.ui.motion.ambientMotionAllowed
import app.vibra.ui.components.ArtworkAccent
import app.vibra.ui.components.ArtworkAtmosphere
import app.vibra.ui.components.LocalChromeBlurEnabled
import app.vibra.ui.components.LocalMetadataEnrichment
import app.vibra.ui.components.LocalVibraBlurStack
import app.vibra.ui.components.LocalVibraModalHost
import app.vibra.ui.components.rememberVibraModalMorphTrigger
import app.vibra.ui.components.LocalVibraHazeState
import app.vibra.ui.components.LocalVibraSharedBlur
import app.vibra.ui.components.MarqueeScroll
import app.vibra.ui.components.PlayerArtworkPx
import app.vibra.ui.components.ProvideVibraBlurStack
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraBlurStackContext
import app.vibra.ui.components.VibraGlassRole
import app.vibra.ui.components.VibraGlyphButton
import app.vibra.ui.components.VibraMarquee
import app.vibra.ui.components.VibraPlayButton
import app.vibra.ui.components.VibraSeekBar
import app.vibra.ui.components.rememberPlayerAccent
import app.vibra.ui.components.rememberQuantizedEdgeBlur
import app.vibra.ui.components.rememberVibraSharedBlurLayer
import app.vibra.ui.components.vibraSharedBlurSource
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import app.vibra.ui.detail.blurBleedFor
import app.vibra.ui.detail.cachedClampedBlurEffect
import app.vibra.ui.detail.vibraUnboundedBlurLayer
import app.vibra.ui.detail.rememberMediaDetailPalette
import app.vibra.ui.dock.MiniPlayerGeometry
import app.vibra.ui.dock.MiniPlayerTrackText
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.LiquidMorphShape
import app.vibra.ui.motion.LiquidSheetState
import app.vibra.ui.motion.LiquidSpeed
import app.vibra.ui.motion.detectOwnedHorizontalDragGestures
import app.vibra.ui.motion.LocalPlaybackSpin
import app.vibra.ui.motion.nudge
import app.vibra.ui.motion.rememberLiquidNudge
import app.vibra.ui.motion.rememberLiquidSheetState
import app.vibra.ui.motion.rememberScreenCorners
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.theme.LocalVibraContentSurfaceTint
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraTextStyles
import moe.rukamori.archivetune.extensions.metadata
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.models.resolvePodcastArtists
import moe.rukamori.archivetune.models.toMediaMetadata
import moe.rukamori.archivetune.playback.SleepTimer
import moe.rukamori.archivetune.playback.stream.ArtworkVideoStream
import moe.rukamori.archivetune.ui.component.LocalBottomSheetPageState
import moe.rukamori.archivetune.ui.component.LocalMenuState
import moe.rukamori.archivetune.ui.menu.PlayerMenu
import moe.rukamori.archivetune.ui.player.LyricsScreen
import moe.rukamori.archivetune.ui.player.PlaybackErrorDialog
import app.vibra.ui.components.SleepTimerOverlay
import app.vibra.ui.components.SleepTimerPanelState
import moe.rukamori.archivetune.ui.player.toPlaybackErrorInfo
import moe.rukamori.archivetune.ui.screens.buildLoginRoute
import moe.rukamori.archivetune.ui.utils.ShowMediaInfo
import moe.rukamori.archivetune.ui.utils.navigateToArtist
import moe.rukamori.archivetune.utils.isLocalMediaId
import moe.rukamori.archivetune.utils.makeTimeString
import android.graphics.RenderEffect as FrameworkRenderEffect
import android.graphics.Shader as FrameworkShader

/*
 * ─────────────────────────────────────────────────────────────────────────────────────
 *  FULL PLAYER (Figma "playerScreen" 55:592 + "queueOpen" 74:416, Apple-Music-like
 *  atmosphere)
 * ─────────────────────────────────────────────────────────────────────────────────────
 *
 *  The player is the mini-player, grown. One LiquidSheetState (0 = pill, 1 = full screen)
 *  drives three layers, all on a critically damped container spring (no bounce):
 *
 *   1. CONTAINER  the pill's rect grows to the window; its corner radius goes from the
 *                 pill's stadium to the *display's own* corner radius, so the open player
 *                 lines up with the physical screen instead of turning square.
 *   2. COVER      a single artwork element flies from the mini-player's cookie to its slot
 *                 in the player, morphing cookie → square and un-spinning from the cookie's
 *                 current angle. It is the only cover on screen, so there is never a
 *                 cross-fade between two copies. In portrait the slot is full-bleed (as wide
 *                 as the screen, from its top edge, Apple Music / Koda) and the cover's lower
 *                 part dissolves into the backdrop, under the title.
 *   3. TITLE      the mini-player's title/artists are redrawn at the very same spot and
 *                 fly (translating and scaling) to the player's title, cross-fading into
 *                 it on the way: the text travels instead of blinking out and back in.
 *   4. CONTENT    top bar and controls fade in during the second half of the growth.
 *
 *  Closed, the player is not torn down: it stays composed, parked off screen and undrawn,
 *  with its cover decoded and its backdrop baked, so opening is the closing played
 *  backwards. (Building it in the first frame of the opening stalled the drag for a few
 *  hundred ms.) While parked nothing in it ticks: position, wave, marquee and spin wait.
 *
 *  Opening the queue lays a sheet *over* the player while the player recedes (scales down,
 *  dims and, on Android 12+, blurs slightly) — the iOS "card behind a card" depth cue.
 *
 *  Colours come from the current cover only: the backdrop is its palette and every accent
 *  (play button, slider, active toggles) is its most colourful tone ([artworkAccent]), both
 *  cross-faded quickly when the track changes.
 * ─────────────────────────────────────────────────────────────────────────────────────
 */

/**
 * System bar icon polarity reported by the open player to the app shell.
 * `null` hands control back to the app theme (e.g. while the queue sheet is open);
 * `true` means a bright cover edge (dark system icons); `false` means dark backdrop (white icons).
 */
@Stable
class PlayerSystemBarState {
    var lightStatusBar by mutableStateOf<Boolean?>(false)
    var lightNavigationBar by mutableStateOf<Boolean?>(false)
}

/** Whether the cover's top / bottom edge is bright enough that ink drawn on it must turn dark. */
@Stable
private class PlayerLightState {
    var top by mutableStateOf(false)
    var bottom by mutableStateOf(false)
}

/**
 * Hosts the full player above the app content. While collapsed it stays composed but
 * parked: off screen, undrawn, out of reach of touches and with nothing ticking, so the
 * opening starts from a ready player (see the overview above).
 *
 * @param collapsedBounds the mini-player pill in root coordinates (morph origin).
 * @param miniTitleScroll the mini-player title's scroll, followed by its flying copy.
 */
@Composable
fun VibraPlayerSheet(
    sheet: LiquidSheetState,
    collapsedBounds: () -> Rect?,
    connection: PlaybackFacade,
    navController: NavController,
    miniTitleScroll: MarqueeScroll,
    modifier: Modifier = Modifier,
    systemBars: PlayerSystemBarState? = null,
) {
    // Always mounted ahead of the warm-up gate so an error on the very first track is surfaced.
    PlaybackErrorHost(connection = connection, navController = navController, sheet = sheet)

    // Observe only media presence above the gate, seeded from the live value so a PlayerConnection
    // swap on foreground return never emits a false frame that would collapse an open player.
    @Suppress("StateFlowValueCalledInComposition")
    val hasMedia by
        remember(connection) {
            connection.mediaMetadata.map { it != null }.distinctUntilChanged()
        }.collectAsStateWithLifecycle(initialValue = connection.mediaMetadata.value != null)
    // Built a moment after there is something to play, out of the way of the first screen
    // (or right away if the player is opened before that).
    var warm by remember { mutableStateOf(false) }
    LaunchedEffect(hasMedia) {
        if (!hasMedia) return@LaunchedEffect
        delay(WarmUpDelayMillis)
        warm = true
    }
    if (!warm && !sheet.isOpenOrOpening) return
    val nowPlaying = connection.collectNowPlaying()
    val rawMetadata = nowPlaying.metadata
    if (rawMetadata == null) {
        // The queue was cleared while the player was open: fold back into the dock.
        if (sheet.isOpenOrOpening) LaunchedEffect(Unit) { sheet.collapse() }
        return
    }
    val enrichmentRegistry = LocalMetadataEnrichment.current
    val skipController = remember { PlayerSkipTransitionController() }
    val skipAnimationPrefRaw by rememberVibraSetting(
        PlayerSkipAnimationKey,
        defaultValue = PlayerSkipAnimationMode.ELASTIC_SEAM.transitionId,
    )
    val preferredSkipTransition =
        remember(skipAnimationPrefRaw) {
            PlayerSkipTransitions.byId(PlayerSkipAnimationMode.fromStoredValue(skipAnimationPrefRaw).transitionId)
        }
    val skipScope = rememberCoroutineScope()
    val coverHandoff = remember { CoverHandoff() }
    // Immediate optimistic skip target so tapping Next/Prev updates cover, bleed/backdrop,
    // title/artist, and accent atomically on Frame 0 before audio buffering completes.
    var optimisticSkip by remember { mutableStateOf<MediaMetadata?>(null) }
    LaunchedEffect(rawMetadata.id) {
        val target = optimisticSkip
        if (target != null && (rawMetadata.id == target.id || !skipController.tracksMediaId(rawMetadata.id))) {
            optimisticSkip = null
        }
    }
    LaunchedEffect(optimisticSkip?.id) {
        if (optimisticSkip != null) {
            delay(1_200L)
            optimisticSkip = null
        }
    }
    val metadata = optimisticSkip ?: rawMetadata
    val resolveSkipMetadata: (MediaMetadata) -> MediaMetadata = { target ->
        val preferredCover = resolvePreferredCoverUrl(target, enrichmentRegistry, fallbackUrl = target.thumbnailUrl)
        if (!preferredCover.isNullOrBlank() && preferredCover != target.thumbnailUrl) {
            target.copy(thumbnailUrl = preferredCover)
        } else {
            target
        }
    }

    val queueSheet =
        rememberLiquidSheetState(
            spec =
                Liquid.container(
                    minimumDurationScale = 0.85f,
                    stiffness = QueueSheetStiffness,
                    visibilityThreshold = 0.001f,
                ),
        )
    // The sleep timer opens inside the player, out of its button (see SleepTimerOverlay).
    val timerPanel = remember { SleepTimerPanelState() }
    var lyricsVisible by rememberSaveable { mutableStateOf(false) }
    // 0 = player, 1 = lyrics. The player turns into the lyrics view: the last two rows
    // sink out at the bottom (slider and transport stay and serve the lyrics), cover,
    // title and top bar rise away, and the lyrics come down from the top.
    val lyricsState =
        animateFloatAsState(
            targetValue = if (lyricsVisible) 1f else 0f,
            animationSpec = Liquid.container(minimumDurationScale = app.vibra.ui.motion.LyricsMinimumDurationScale),
            label = "lyricsTransition",
        )
    val lyrics = { lyricsState.value }
    // Closed, the player forgets its queue and lyrics: it always reopens on the player.
    LaunchedEffect(sheet, queueSheet) {
        snapshotFlow { sheet.isOpenOrOpening }.collect { open ->
            if (!open) {
                queueSheet.snapTo(0f)
                lyricsVisible = false
            }
        }
    }

    val modalHost = LocalVibraModalHost.current
    val playerStyle = LocalPlayerStyleSpec.current
    val appContext = LocalContext.current.applicationContext
    val skinRegistry =
        remember(appContext) {
            EntryPointAccessors
                .fromApplication(appContext, PlayerSkinsEntryPoint::class.java)
                .playerSkinRegistry()
        }
    val skinRegistryRevision by skinRegistry.revision.collectAsState()
    var activeDslDoc by remember(playerStyle.sourceModuleId, playerStyle.hasDslLayout) {
        mutableStateOf(
            if (playerStyle.hasDslLayout && playerStyle.sourceModuleId != null) {
                skinRegistry.peekDslDocument(playerStyle.sourceModuleId)
            } else {
                null
            },
        )
    }
    LaunchedEffect(playerStyle.sourceModuleId, playerStyle.hasDslLayout, skinRegistryRevision) {
        val modId = playerStyle.sourceModuleId
        activeDslDoc =
            if (playerStyle.hasDslLayout && modId != null) {
                skinRegistry.loadDslDocument(modId)
            } else {
                null
            }
    }
    val activeDslPlayer =
        remember(activeDslDoc, playerStyle.id) {
            activeDslDoc?.playerForSkinId(playerStyle.id)
        }
    val isDslSkinActive = activeDslDoc != null && activeDslPlayer != null
    val dslBackgroundColor =
        remember(activeDslPlayer?.background?.colorArgb) {
            activeDslPlayer?.background?.colorArgb?.let(::Color) ?: Color(0xFF141414)
        }

    var dslOverlayOpen by remember { mutableStateOf(false) }
    var dslScrollAtTop by remember(activeDslPlayer?.skinId) { mutableStateOf(true) }
    LaunchedEffect(isDslSkinActive, sheet) {
        if (!isDslSkinActive) {
            dslScrollAtTop = true
            return@LaunchedEffect
        }
        snapshotFlow { sheet.isOpenOrOpening }
            .distinctUntilChanged()
            .collect { open -> if (!open) dslScrollAtTop = true }
    }

    PlayerBackHandlers(
        sheet = sheet,
        queueSheet = queueSheet,
        lyricsVisible = { lyricsVisible },
        timerOpen = { timerPanel.isOpen },
        modalOpen = { modalHost?.isVisible == true || dslOverlayOpen },
    )
    // A closing player takes the timer panel with it.
    LaunchedEffect(sheet.isExpanded) { if (!sheet.isExpanded) timerPanel.close() }

    val screenCorners = rememberScreenCorners()
    val rawScreenCornerPixels = screenCorners.pixels(LocalDensity.current)
    val fallbackScreenCornerPx = with(LocalDensity.current) { PlayerTransitionMath.FALLBACK_SCREEN_CORNER_DP.dp.toPx() }
    val screenCornerPixels =
        remember(rawScreenCornerPixels, fallbackScreenCornerPx) {
            PlayerTransitionMath.resolvePlayerScreenCorners(rawScreenCornerPixels, fallbackScreenCornerPx)
        }
    val vibraColors = app.vibra.ui.theme.VibraTheme.colors
    val miniPlayerOpaqueColor =
        remember(vibraColors.back, vibraColors.floatingSurface) {
            app.vibra.ui.components
                .compositeOverlayTint(vibraColors.back, vibraColors.floatingSurface)
                .copy(alpha = 1f)
        }
    val closingStrokeColor = vibraColors.surfaceStroke
    val spin = LocalPlaybackSpin.current
    // Hoisted ahead of backdrop/accent so a track skip keeps cover, baked extension, radial wash,
    // and accent strictly lockstep-synchronized until BOTH incoming artwork and bleed backdrop are ready.
    val backdropBaker = rememberBackdropBaker()
    var tunerRebakeTick by remember { mutableIntStateOf(0) }
    @Suppress("StateFlowValueCalledInComposition")
    val autoDjMeta by
        remember(connection) {
            connection.autoDjTransition.map { it.copy(progress = 0f, paused = false) }.distinctUntilChanged()
        }.collectAsStateWithLifecycle(
            initialValue = connection.autoDjTransition.value.copy(progress = 0f, paused = false),
        )
    val autoDjController = rememberAutoDjVisualController(connection.autoDjTransition)
    val activeTransition = autoDjController.renderedTransition
    val coverPin = remember { AutoDjCoverPinState() }
    var canvasOpaqueForMediaId by remember { mutableStateOf<String?>(null) }
    var motionMediaOpaqueForMediaId by remember { mutableStateOf<String?>(null) }
    val motionMediaOpaque = motionMediaOpaqueForMediaId == metadata.id
    val outgoingThumbnailOverride =
        remember(activeTransition?.transitionId) {
            val outgoingId = activeTransition?.outgoingMediaId
            if (outgoingId != null && coverPin.pinnedMediaId == outgoingId) {
                coverPin.pinnedUrl
            } else {
                null
            }
        }
    val effectiveCoverUrl =
        coverPin.resolve(
            currentMediaId = metadata.id,
            resolvedUrl = metadata.thumbnailUrl,
            activeTransitionMediaId = activeTransition?.incomingMediaId,
            activeTransitionUrl = activeTransition?.incomingThumbnailUrl,
        )
    SideEffect {
        val incomingId = activeTransition?.incomingMediaId
        val incomingUrl = activeTransition?.incomingThumbnailUrl
        val committedIncoming =
            !incomingId.isNullOrBlank() &&
                !incomingUrl.isNullOrBlank() &&
                (
                    metadata.id == incomingId ||
                        autoDjMeta.resolution == app.vibra.domain.playback.AutoDjTransitionResolution.COMPLETED ||
                        autoDjMeta.resolution == app.vibra.domain.playback.AutoDjTransitionResolution.SETTLE_TO_INCOMING
                )
        if (committedIncoming) {
            coverPin.pin(incomingId!!, incomingUrl!!)
        } else if (coverPin.shouldClearOnTrackChange(metadata.id, transitionVisible = autoDjController.isVisible)) {
            coverPin.clear()
        }
    }
    val crossfadeFrame =
        rememberCoverCrossfade(
            url = effectiveCoverUrl,
            handoff = coverHandoff,
            backdropBaker = backdropBaker,
            suppressCrossfade = autoDjController.isVisible || motionMediaOpaque,
            mediaId = metadata.id,
        )
    val coverCrossfade = crossfadeFrame.state
    val fadingUrl = crossfadeFrame.fadingUrl
    val pendingSkipOutgoingUrl by
        remember(skipController) {
            derivedStateOf { skipController.pendingOutgoingUrl }
        }
    val useFadingBackdrop by
        remember(fadingUrl, coverCrossfade, pendingSkipOutgoingUrl) {
            derivedStateOf {
                pendingSkipOutgoingUrl != null || (fadingUrl != null && coverCrossfade.fadingAlpha() >= 0.999f)
            }
        }
    val visualBackdropUrl =
        when {
            pendingSkipOutgoingUrl != null -> pendingSkipOutgoingUrl
            useFadingBackdrop && fadingUrl != null -> fadingUrl
            else -> effectiveCoverUrl
        }
    val detailPalette = rememberMediaDetailPalette(visualBackdropUrl, tintStrength = 0.62f)
    val effectiveBackdropColor =
        rememberCoverCrop(visualBackdropUrl)?.plainBottom?.takeIf { it.weight > 0.35f }?.color
            ?: detailPalette.baseColor
    val accent = rememberPlayerAccent(visualBackdropUrl, backdropColor = effectiveBackdropColor)
    val autoDjOutgoingUrl =
        outgoingThumbnailOverride
            ?: coverPin.pinnedUrl.takeIf {
                activeTransition == null &&
                    (autoDjMeta.approaching || autoDjMeta.active) &&
                    coverPin.pinnedMediaId == autoDjMeta.outgoingMediaId
            }
            ?: activeTransition?.outgoingThumbnailUrl
            ?: autoDjMeta.outgoingThumbnailUrl.takeIf { autoDjMeta.approaching || autoDjMeta.active }
    val autoDjIncomingUrl =
        activeTransition?.incomingThumbnailUrl
            ?: autoDjMeta.incomingThumbnailUrl.takeIf { autoDjMeta.approaching || autoDjMeta.active }
    val autoDjOutgoingAccent =
        if (autoDjOutgoingUrl != null) {
            rememberPlayerAccent(autoDjOutgoingUrl, backdropColor = effectiveBackdropColor)
        } else {
            accent
        }
    val autoDjIncomingAccent =
        if (autoDjIncomingUrl != null) {
            rememberPlayerAccent(autoDjIncomingUrl, backdropColor = effectiveBackdropColor)
        } else {
            accent
        }
    val autoDjAccentBrushCache =
        remember(autoDjOutgoingAccent.color, autoDjIncomingAccent.color) {
            var lastStep = -1
            var cached: Brush? = null
            { blend: Float ->
                val step = (blend.coerceIn(0f, 1f) * 120f).roundToInt()
                val current = cached
                if (current != null && step == lastStep) {
                    current
                } else {
                    lastStep = step
                    AutoDjTransitionKinematics
                        .blendedAccentBrush(
                            outgoing = autoDjOutgoingAccent.color,
                            incoming = autoDjIncomingAccent.color,
                            accentBlend = step / 120f,
                        ).also { cached = it }
                }
            }
        }
    val autoDjAccentBrushProvider: (() -> Brush?)? =
        if (autoDjController.isVisible) {
            {
                val t = autoDjController.renderedTransition
                if (t == null) {
                    null
                } else {
                    val frame =
                        autoDjController.sampleFrame(
                            durationMs = t.durationMs,
                            floatAmpFraction = 0f,
                        )
                    autoDjAccentBrushCache(frame.accentBlend)
                }
            }
        } else {
            null
        }

    // Dedicated single-pass shared blur layer for the open Player so every control (TopBar,
    // Transport, Bottom Row, Lyrics) samples ONE downscaled GPU texture (0 cost when parked or static).
    val playerHazeState = rememberHazeState()
    val playerSharedBlur = rememberVibraSharedBlurLayer("PlayerBackdrop", minCaptureIntervalMs = 32L)
    val playerTitleScroll = remember { MarqueeScroll() }
    LaunchedEffect(metadata.id, metadata.title) {
        playerTitleScroll.reset()
    }
    LaunchedEffect(playerSharedBlur, sheet) {
        snapshotFlow { sheet.isOpenOrOpening }
            .distinctUntilChanged()
            .collect { open ->
                if (!open) playerSharedBlur.discard()
            }
    }
    val playerBlurStack = remember(effectiveBackdropColor) { VibraBlurStackContext(backgroundColor = effectiveBackdropColor) }

    // Bright covers (a white sleeve) flip the free ink — title, artists, times — to near-black so
    // the contrast holds; the glass buttons stay dark with white icons. Set from inside the layout
    // below, where orientation, Canvas and lyrics are known.
    val playerLight = remember { PlayerLightState() }
    val palette = rememberPlayerPalette(light = playerLight.bottom)

    val playerChromeBlurEnabled by
        remember(sheet, isDslSkinActive, queueSheet, lyricsVisible, lyricsState) {
            derivedStateOf {
                if (isDslSkinActive &&
                    !queueSheet.isOpenOrOpening &&
                    !lyricsVisible &&
                    lyricsState.value <= 0.001f
                ) {
                    false
                } else {
                    sheet.isOpenOrOpening && sheet.progress > 0.35f
                }
            }
        }

    CompositionLocalProvider(
        LocalPlayerAccent provides accent,
        LocalPlayerPalette provides palette,
        LocalSleepTimerPanel provides timerPanel,
        LocalVibraHazeState provides playerHazeState,
        LocalVibraSharedBlur provides playerSharedBlur,
        LocalChromeBlurEnabled provides playerChromeBlurEnabled,
        LocalVibraBlurStack provides playerBlurStack,
        LocalVibraContentSurfaceTint provides accent.color,
    ) {
        BoxWithConstraints(
            modifier =
                modifier
                    .fillMaxSize()
                    .onPlaced { timerPanel.buttonLayer = it }
                    // Parked two widths to the right while closed: no touches reach it there.
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        layout(placeable.width, placeable.height) {
                            placeable.place(if (sheet.isOpenOrOpening) 0 else placeable.width * 2, 0)
                        }
                    }.graphicsLayer { alpha = if (sheet.isOpenOrOpening) 1f else 0f },
        ) {
            val density = LocalDensity.current
            val fullHeightPx = constraints.maxHeight.toFloat()
            val fullWidthPx = constraints.maxWidth.toFloat()
            val cookieInsetPx = with(density) { MiniPlayerGeometry.CookieInset.toPx() }
            val cookieSizePx = with(density) { MiniPlayerGeometry.CookieSize.toPx() }
            val textStartPx = with(density) { MiniPlayerGeometry.TextStart.toPx() }
            val textEndPx = with(density) { MiniPlayerGeometry.TextEnd.toPx() }
            val fallbackOrigin = Rect(0f, fullHeightPx - 200f, fullWidthPx, fullHeightPx - 120f)
            val origin = { collapsedBounds() ?: fallbackOrigin }
            val cookieOrigin = { MiniPlayerGeometry.cookieIn(origin(), cookieInsetPx, cookieSizePx) }
            // sheet.dragRangePx is updated in VibraAppShell.onMiniPlayerBounds; queueSheet tracks fullHeightPx here.
            SideEffect {
                queueSheet.dragRangePx = fullHeightPx * 0.8f
            }
            // Landscape phones get a two-pane player (artwork | controls).
            val landscape = maxWidth > maxHeight
            val pillCorner = VibraDimens.DockHeight / 2
            val pillCornerPx = with(density) { pillCorner.toPx() }
            val strokeWidthPx = with(density) { 1.dp.toPx() }
            val statusTopPx = rememberStableStatusBarTopPx().toFloat()
            val containerBounds: () -> Rect = {
                playerContainerRect(origin(), Rect(0f, 0f, fullWidthPx, fullHeightPx), sheet.progress)
            }
            val halfBounds = playerContainerRect(origin(), Rect(0f, 0f, fullWidthPx, fullHeightPx), 0.5f)
            val flightStartRounding =
                PlayerTransitionMath.flightStartCornerRounding(
                    pillCornerPx = pillCornerPx,
                    screenCorners = screenCornerPixels,
                    containerMaxSideAtHalfPx = maxOf(halfBounds.width, halfBounds.height),
                )
            val containerCornerPxAtHalf =
                PlayerTransitionMath
                    .containerCornerRadiiPx(
                        screenCorners = screenCornerPixels,
                        pillCornerPx = pillCornerPx,
                        containerWidthPx = halfBounds.width,
                        containerHeightPx = halfBounds.height,
                        progress = 0.5f,
                    ).let { c -> (c.topLeft + c.topRight + c.bottomRight + c.bottomLeft) * 0.25f }

            // ── Unified clipped Player container (p < 0.9999f): clips backdrop, artwork,
            //    controls, BottomRow, TopBar, Queue, and Lyrics to one continuous shape while
            //    leaving clip = false at rest (p == 1f) so unbounded SleepTimer blur stays intact. ──
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val p = sheet.progress.coerceIn(0f, 1f)
                            clip = p < 0.9999f
                            if (clip) {
                                shape =
                                    PlayerContainerShape(
                                        bounds = containerBounds(),
                                        corners = screenCornerPixels,
                                        from = pillCornerPx,
                                        progress = p,
                                    )
                            }
                        }.drawWithContent {
                            drawContent()
                            val p = sheet.progress.coerceIn(0f, 1f)
                            val borderAlpha = PlayerTransitionMath.closingBorderAlpha(p)
                            if (borderAlpha > 0.001f) {
                                val bounds = containerBounds()
                                val halfStroke = strokeWidthPx * 0.5f
                                val insetBounds =
                                    Rect(
                                        left = bounds.left + halfStroke,
                                        top = bounds.top + halfStroke,
                                        right = (bounds.right - halfStroke).coerceAtLeast(bounds.left + halfStroke),
                                        bottom = (bounds.bottom - halfStroke).coerceAtLeast(bounds.top + halfStroke),
                                    )
                                val rr =
                                    screenCornerPixels.roundRect(
                                        rect = insetBounds,
                                        from = (pillCornerPx - halfStroke).coerceAtLeast(0f),
                                        progress = p,
                                    )
                                drawOutline(
                                    outline = Outline.Rounded(rr),
                                    color = closingStrokeColor.copy(alpha = closingStrokeColor.alpha * borderAlpha),
                                    style = Stroke(width = strokeWidthPx),
                                )
                            }
                        },
            ) {
            // ── 1. Surface backdrop: full-size Box inside clipped container (0 Brush realloc/frame) ──
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .then(
                            if (sheet.isOpenOrOpening && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                                Modifier.hazeSource(state = playerHazeState, zIndex = 0f)
                            } else {
                                Modifier
                            },
                        ).drawWithCache {
                            val primaryGlow1 =
                                Brush.radialGradient(
                                    colors = listOf(detailPalette.primaryGlow.copy(alpha = 0.34f), Color.Transparent),
                                    center = Offset(size.width * 0.50f, size.width * 0.92f),
                                    radius = (size.width * 0.98f).coerceAtLeast(1f),
                                )
                            val secondaryGlow =
                                Brush.radialGradient(
                                    colors = listOf(detailPalette.secondaryGlow.copy(alpha = 0.24f), Color.Transparent),
                                    center = Offset(size.width * 0.16f, size.height * 0.68f),
                                    radius = (size.width * 0.88f).coerceAtLeast(1f),
                                )
                            val primaryGlow2 =
                                Brush.radialGradient(
                                    colors = listOf(detailPalette.primaryGlow.copy(alpha = 0.18f), Color.Transparent),
                                    center = Offset(size.width * 0.86f, size.height * 0.84f),
                                    radius = (size.width * 0.80f).coerceAtLeast(1f),
                                )
                            onDrawBehind {
                                val p = sheet.progress.coerceIn(0f, 1f)
                                val fillAlpha = PlayerTransitionMath.backdropFillAlpha(p)
                                if (fillAlpha > 0.001f) {
                                    val targetBase = if (isDslSkinActive) dslBackgroundColor else detailPalette.baseColor
                                    val blendedBase =
                                        lerpColor(
                                            miniPlayerOpaqueColor,
                                            targetBase,
                                            PlayerTransitionMath.surfaceColorBlend(p),
                                        )
                                    drawRect(color = blendedBase, alpha = fillAlpha)
                                    if (!isDslSkinActive) {
                                        val washAlpha = PlayerTransitionMath.radialWashAlpha(p) * fillAlpha
                                        if (washAlpha > 0.001f) {
                                            drawRect(brush = primaryGlow1, alpha = washAlpha)
                                            drawRect(brush = secondaryGlow, alpha = washAlpha)
                                            drawRect(brush = primaryGlow2, alpha = washAlpha)
                                        }
                                    }
                                }
                            }
                        },
            )

            // ── 2 + 3. Player foreground: the scene stays still, only the interface recedes ──
            // Where the cover lands, measured in the foreground's own space. The interface (which
            // holds the slots) is scaled while the queue is open, so it is measured only at rest.
            val geometry = remember { SlotGeometry() }
            val animationsDisabled = rememberReducedMotion()
            val isFullRenderMode =
                app.vibra.ui.components.rememberVibraRenderMode() == app.vibra.ui.components.VibraRenderMode.FULL
            val skipStackEnabled =
                !landscape &&
                    !isDslSkinActive &&
                    !autoDjController.isVisible
            val activeSkipTransition =
                remember(preferredSkipTransition, landscape, isFullRenderMode, animationsDisabled) {
                    if (landscape) {
                        PlayerSkipTransitions.FlatSlide
                    } else {
                        PlayerSkipTransitions.resolveForRuntime(
                            preferred = preferredSkipTransition,
                            sdkInt = Build.VERSION.SDK_INT,
                            isFullRenderMode = isFullRenderMode,
                            reducedMotion = animationsDisabled,
                        )
                    }
                }
            LaunchedEffect(skipStackEnabled, activeSkipTransition.id) {
                if (!skipStackEnabled || skipController.isStackAnimating) skipController.clear()
            }
            LaunchedEffect(sheet.isOpenOrOpening, activeSkipTransition.requiresAgslShader) {
                if (sheet.isOpenOrOpening && activeSkipTransition.requiresAgslShader) {
                    SkipSeamShaderPool.warmUp(count = 2)
                }
            }
            LaunchedEffect(effectiveCoverUrl, metadata.id) {
                if (skipController.isStackAnimating && !skipController.matchesInitiatedTrack(effectiveCoverUrl, metadata.id)) {
                    skipController.clear()
                }
            }
            val buttonSkipTouchYFraction: () -> Float = {
                val rect = geometry.rectOf(geometry.cover)
                if (rect != null && fullHeightPx > 1f) {
                    (rect.center.y / fullHeightPx).coerceIn(0.15f, 0.85f)
                } else {
                    0.36f
                }
            }
            val launchSkipTransition: (
                outgoingUrl: String?,
                outgoingMediaId: String?,
                targetMeta: MediaMetadata,
                direction: Int,
                initialProgress: Float,
                initialVelocity: Float,
                touchYFraction: Float,
                initialBulgeNorm: Float?,
                awaitReady: Boolean,
            ) -> Unit = { outgoingUrl, outgoingMediaId, targetMeta, direction, initialProgress, initialVelocity, touchYFraction, initialBulgeNorm, awaitReady ->
                if (skipStackEnabled) {
                    coverCrossfade.cancelActiveTransition()
                    coverHandoff.fromSwipe = true
                    skipController.beginSkip(
                        scope = skipScope,
                        outgoingUrl = outgoingUrl,
                        outgoingMediaId = outgoingMediaId,
                        incomingUrl = targetMeta.thumbnailUrl,
                        incomingMediaId = targetMeta.id,
                        direction = direction,
                        initialProgress = initialProgress,
                        initialVelocity = initialVelocity,
                        touchYFraction = touchYFraction,
                        initialBulgeNorm = initialBulgeNorm,
                        awaitReady = awaitReady,
                        reducedMotion = animationsDisabled,
                        transition = activeSkipTransition,
                        crossfade = coverCrossfade,
                        backdropBaker = backdropBaker.takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.S },
                    )
                }
            }
            val onSkipNextAtomic: () -> Unit = {
                if (!connection.isDisposed) {
                    val nextMeta = connection.player.resolveSkipTargetMetadata(forward = true, activeMediaId = metadata.id)
                    if (nextMeta != null && nextMeta.id != metadata.id) {
                        val resolved = resolveSkipMetadata(nextMeta)
                        launchSkipTransition(
                            effectiveCoverUrl,
                            metadata.id,
                            resolved,
                            1,
                            0f,
                            0f,
                            buttonSkipTouchYFraction(),
                            null,
                            true,
                        )
                        optimisticSkip = resolved
                    }
                    connection.seekToNext()
                }
            }
            val onSkipPreviousAtomic: () -> Unit = {
                if (!connection.isDisposed) {
                    val player = connection.player
                    val willJumpToPrevious = player.currentPosition <= player.maxSeekToPreviousPosition || optimisticSkip != null
                    if (willJumpToPrevious) {
                        val prevMeta = player.resolveSkipTargetMetadata(forward = false, activeMediaId = metadata.id)
                        if (prevMeta != null && prevMeta.id != metadata.id) {
                            val resolved = resolveSkipMetadata(prevMeta)
                            launchSkipTransition(
                                effectiveCoverUrl,
                                metadata.id,
                                resolved,
                                -1,
                                0f,
                                0f,
                                buttonSkipTouchYFraction(),
                                null,
                                true,
                            )
                            optimisticSkip = resolved
                        }
                    }
                    connection.seekToPrevious()
                }
            }
            val onCommitSwipe: (
                forward: Boolean,
                initialProgress: Float,
                normalizedVelocity: Float,
                touchYFraction: Float,
                initialBulgeNorm: Float,
            ) -> Unit =
                { forward, initialProgress, normalizedVelocity, touchYFraction, initialBulgeNorm ->
                    if (!connection.isDisposed) {
                        val targetMeta = connection.player.resolveSkipTargetMetadata(forward = forward, activeMediaId = metadata.id)
                        if (targetMeta != null && targetMeta.id != metadata.id) {
                            val resolved = resolveSkipMetadata(targetMeta)
                            if (skipStackEnabled) {
                                launchSkipTransition(
                                    effectiveCoverUrl,
                                    metadata.id,
                                    resolved,
                                    if (forward) 1 else -1,
                                    initialProgress,
                                    normalizedVelocity,
                                    touchYFraction,
                                    initialBulgeNorm,
                                    false,
                                )
                            } else {
                                skipController.cancelDrag()
                                coverHandoff.fromSwipe = true
                            }
                            optimisticSkip = resolved
                        } else {
                            skipController.cancelDrag()
                            coverHandoff.fromSwipe = true
                        }
                        connection.skipBySwipe(forward)
                    }
                }
            val coverSwipeGesture =
                rememberCoverSwipeGesture(
                    controller = skipController,
                    nowPlaying = nowPlaying,
                    connection = connection,
                    crossfade = coverCrossfade,
                    viewportHeightPx = fullHeightPx,
                    gestureTopPx = { geometry.rectOf(geometry.video ?: geometry.cover)?.top ?: 0f },
                    reducedMotion = animationsDisabled,
                    onCommitSwipe = onCommitSwipe,
                )
            // The pages a swipe reveals: the previous and next tracks' covers, prefetched.
            // Keyed on O(1) neighbourMedia rather than full queueRows so queue mutations elsewhere
            // never recompose the player sheet root.
            val metadataEnrichment = LocalMetadataEnrichment.current
            val neighbourMedia by connection.neighbourMedia.collectAsStateWithLifecycle()
            val (previousCover, nextCover) =
                remember(
                    connection,
                    metadataEnrichment,
                    rawMetadata.id,
                    neighbourMedia,
                    metadata.id,
                    nowPlaying.canSkipNext,
                    nowPlaying.canSkipPrevious,
                    nowPlaying.shuffleEnabled,
                    nowPlaying.repeatMode,
                ) {
                    if (connection.isDisposed) {
                        null to null
                    } else if (metadata.id == rawMetadata.id) {
                        val prev =
                            neighbourMedia.previous?.let { prevMeta ->
                                resolvePreferredCoverUrl(
                                    metadata = prevMeta,
                                    enrichmentRegistry = metadataEnrichment,
                                    fallbackUrl = prevMeta.thumbnailUrl,
                                )
                            }
                        val next =
                            neighbourMedia.next?.let { nextMeta ->
                                resolvePreferredCoverUrl(
                                    metadata = nextMeta,
                                    enrichmentRegistry = metadataEnrichment,
                                    fallbackUrl = nextMeta.thumbnailUrl,
                                )
                            }
                        prev to next
                    } else {
                        connection.player.neighbourArtwork(activeMediaId = metadata.id) { key, alias ->
                            metadataEnrichment?.peekImageUrl(key, alias)
                        }
                    }
                }
            if (sheet.isOpenOrOpening || autoDjMeta.approaching || autoDjController.isVisible) {
                PrefetchCovers(listOf(previousCover, nextCover, autoDjOutgoingUrl, autoDjIncomingUrl))
            }
            // Deterministic `Cover ↔ Video ↔ Canvas` visual state machine:
            // - Cover stays rendered underneath at all times until the active motion surface
            //   confirms `FIRST_FRAME_READY` for `metadata.id` (zero black flashes, zero stale callbacks).
            // - Switching tracks resets readiness immediately on Frame 0; decode/network errors
            //   fall back silently to Canvas or Cover without interrupting audio.
            val ambient = ambientMotionAllowed
            val canvasSettingEnabled by rememberVibraSetting(CanvasEnabledKey, defaultValue = true)
            val canvasPriorityRaw by rememberVibraSetting(
                CanvasFormatPriorityKey,
                defaultValue = CanvasFormatPriority.AUTO.storedValue,
            )
            val canvasFormatPriority = remember(canvasPriorityRaw) { CanvasFormatPriority.fromStoredValue(canvasPriorityRaw) }
            val playerArtworkVideoEnabled by rememberVibraSetting(PlayerArtworkVideoEnabledKey, defaultValue = true)
            val songsOnly by rememberVibraSetting(HideVideoKey, defaultValue = false)
            val videoArtworkAllowed = playerArtworkVideoEnabled && !songsOnly
            val visualMachine = remember { PlayerVisualStateMachine() }
            val rawVisualState by visualMachine.state.collectAsStateWithLifecycle()
            val canvasLookup = rememberCanvasLookup(metadata, enabled = !isDslSkinActive && sheet.isOpenOrOpening && ambient)
            val rawCanvasArtwork = canvasForSurface(canvas = canvasLookup.artwork, mediaId = metadata.id, ambientAllowed = ambient)
            // Metadata-only prefetch for the next track in queue (zero video decoders started).
            val lowDataActive = moe.rukamori.archivetune.utils.rememberLowDataModeActive()
            LaunchedEffect(
                connection,
                metadata.id,
                nowPlaying.shuffleEnabled,
                nowPlaying.repeatMode,
                sheet.isOpenOrOpening,
                ambient,
                canvasSettingEnabled,
                canvasFormatPriority,
                lowDataActive,
            ) {
                if (!sheet.isOpenOrOpening || !ambient || !canvasSettingEnabled || lowDataActive) {
                    return@LaunchedEffect
                }
                kotlinx.coroutines.delay(1_500L)
                val activePlayer = connection.activePlayerOrNull ?: return@LaunchedEffect
                val nextIdx = activePlayer.nextMediaItemIndex
                val nextMeta =
                    if (nextIdx != androidx.media3.common.C.INDEX_UNSET && nextIdx < activePlayer.mediaItemCount) {
                        activePlayer.getMediaItemAt(nextIdx).metadata
                    } else {
                        null
                    }
                if (nextMeta != null && nextMeta.id != metadata.id) {
                    val prefetchJob = CanvasRepository.shared.prefetch(nextMeta, canvasFormatPriority)
                    try {
                        prefetchJob?.join()
                    } finally {
                        prefetchJob?.cancel()
                    }
                }
            }
            val visualState =
                if (rawVisualState.mediaId == metadata.id) {
                    rawVisualState
                } else {
                    PlayerVisualState(
                        mediaId = metadata.id,
                        ambientAllowed = ambient,
                        canvasEnabled = canvasSettingEnabled,
                        videoEnabled = videoArtworkAllowed,
                    )
                }
            val rawArtworkVideo =
                rememberArtworkVideoStream(
                    metadata = metadata,
                    enabled = !isDslSkinActive && sheet.isOpenOrOpening && ambient && videoArtworkAllowed,
                    request = connection::requestArtworkVideo,
                    allowFallbackRequest =
                        canvasLookup.settled &&
                            (rawCanvasArtwork == null || visualState.userPreference == PlayerVisualPreference.VIDEO),
                )
            SideEffect {
                visualMachine.onMediaChanged(metadata.id)
                visualMachine.onPolicyChanged(
                    ambientAllowed = ambient,
                    canvasEnabled = canvasSettingEnabled,
                    videoEnabled = videoArtworkAllowed,
                )
                visualMachine.onCanvasAvailability(
                    mediaId = metadata.id,
                    available = rawCanvasArtwork != null,
                    settled = canvasLookup.settled,
                )
                visualMachine.onVideoAvailability(
                    mediaId = metadata.id,
                    available = rawArtworkVideo != null,
                )
            }
            val canvasArtwork = rawCanvasArtwork?.takeIf { visualState.shouldPrepareCanvas && it.mediaId == metadata.id }
            val artworkVideo = rawArtworkVideo?.takeIf { visualState.shouldPrepareVideo && it.mediaId == metadata.id }
            val currentVideo = remember { CurrentArtworkVideo() }
            // A vertical Canvas runs full screen behind the controls (portrait) unless the user
            // chose Square Cover mode; every other clip lives inside the 1:1 cover container.
            val screenCanvas = canvasArtwork?.takeIf { it.shouldRenderFullScreen(canvasFormatPriority, landscape) }
            val coverCanvas = canvasArtwork?.takeIf { screenCanvas == null }
            val screenCanvasShowing = screenCanvas != null && visualState.displayedMode == PlayerVisualMode.CANVAS
            val lightCrop = rememberCoverCrop(visualBackdropUrl)
            val queueOpen = queueSheet.isExpanded
            val dslLightBars = isDslSkinActive && dslBackgroundColor.luminance() > 0.55f
            val lightTop =
                if (isDslSkinActive) {
                    !lyricsVisible && !queueOpen && dslLightBars
                } else {
                    !landscape && !screenCanvasShowing && !lyricsVisible && !queueOpen && lightCrop?.lightTop == true
                }
            val lightBottom =
                if (isDslSkinActive) {
                    !lyricsVisible && !queueOpen && dslLightBars
                } else {
                    !landscape && !screenCanvasShowing && !lyricsVisible && !queueOpen && lightCrop?.lightBottom == true
                }
            SideEffect {
                playerLight.top = lightTop
                playerLight.bottom = lightBottom
                systemBars?.lightStatusBar = if (queueOpen) null else lightTop
                systemBars?.lightNavigationBar = if (queueOpen) null else lightBottom
            }
            // Portrait artwork & video share an invariant 1:1 cover slot so switching tracks,
            // swiping across songs/videos, loading Canvas, or animating lyrics never changes
            // cover aspect ratio, zoom, or backdrop geometry.
            val hasExpandedMotionMedia = false
            val queueProgress = { queueSheet.progress.coerceIn(0f, 1f) }
            val overlayMode = { maxOf(lyrics(), queueProgress()) }
            val lyricsComposed by remember { derivedStateOf { lyricsState.value > 0.001f } }
            // The cover's content (image and video in landscape), drawn a second time, blurred,
            // as the live backdrop (see LiveCoverExtension), plus the dedicated portrait video layer.
            val coverContent = rememberGraphicsLayer()
            val videoContent = rememberGraphicsLayer()
            // Hoisted before FlyingCover and UnifiedCoverField so both share the exact GraphicsLayer
            // on Frame 0 without mutating a SnapshotStateMap during composition. Including active
            // skipController outgoing URLs keeps their sharp GraphicsLayers hot on Frame 0 (zero flash).
            val skipOutgoingUrls =
                if (!landscape) skipController.outgoingLayers.mapNotNull { it.url } else emptyList()
            val activeUrls =
                remember(effectiveCoverUrl, fadingUrl, skipOutgoingUrls) {
                    buildList {
                        effectiveCoverUrl?.let { add(it) }
                        fadingUrl?.takeIf { it != effectiveCoverUrl }?.let { add(it) }
                        skipOutgoingUrls.forEach { if (it !in this) add(it) }
                    }
                }
            val activeLayerList =
                activeUrls.map { layerUrl ->
                    key(layerUrl) { rememberGraphicsLayer() }
                }
            val activeLayerReadyList =
                activeUrls.map { layerUrl ->
                    key(layerUrl) { remember { mutableStateOf(false) } }
                }
            val artworkLayers =
                remember(activeUrls, activeLayerList) {
                    LinkedHashMap<String, GraphicsLayer>(activeUrls.size).apply {
                        activeUrls.forEachIndexed { index, layerUrl ->
                            put(layerUrl, activeLayerList[index])
                        }
                    }
                }
            val artworkLayerReady =
                remember(activeUrls, activeLayerReadyList) {
                    LinkedHashMap<String, androidx.compose.runtime.MutableState<Boolean>>(activeUrls.size).apply {
                        activeUrls.forEachIndexed { index, layerUrl ->
                            put(layerUrl, activeLayerReadyList[index])
                        }
                    }
                }
            val artworkFlight = remember { PlayerArtworkFlight() }
            val isMiniCircular = playerStyle.isCircularMiniPlayer
            val unifiedFlight = !landscape && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            val flightFrame = {
                artworkFlight.sample(sheet.progress, if (!isMiniCircular && sheet.isOpenOrOpening) spin?.degrees ?: 0f else 0f)
            }
            val cropTail =
                remember(sheet) {
                    derivedStateOf(structuralEqualityPolicy()) {
                        closingCrop(1f - sheet.progress.coerceIn(0f, 1f))
                    }
                }
            val unifiedSurface = { unifiedFlight }
            val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
            val realBlurEnabled = app.vibra.ui.components.rememberRealBlurEnabled()
            val videoVisibility = { if (unifiedFlight) flightFrame().videoOpacity else ((sheet.progress - VideoFadeStart) / (1f - VideoFadeStart)).coerceIn(0f, 1f) }
            // Keep live Canvas/video running behind Queue & Lyrics when real GPU blur is active
            // (so the blurred live motion stays alive); pause under overlays only in PowerSave / reducedMotion.
            val videoAllowed = {
                lifecycleState.isAtLeast(Lifecycle.State.RESUMED) &&
                    (realBlurEnabled || overlayMode() < 0.98f)
            }
            // The decoder is kept while the player is open: the queue and the lyrics only pause it
            // (releasing it made closing them rebuild the player on the main thread).
            val videoPrepare = { sheet.isOpenOrOpening && lifecycleState.isAtLeast(Lifecycle.State.RESUMED) }
            val videoActive = {
                (if (unifiedFlight) videoVisibility() > 0.001f else sheet.progress >= 0.999f) && videoAllowed()
            }
            val swipeSide by remember { derivedStateOf { kotlin.math.sign(skipController.dragOffsetPx) } }
            // Captured when the swipe starts: the neighbours change as soon as the swipe has
            // switched track, but the page on screen must stay the one that slid in.
            val revealed = remember(swipeSide) { if (swipeSide < 0f) nextCover else if (swipeSide > 0f) previousCover else null }
            var coverSlot by remember { mutableStateOf<Rect?>(null) }
            var videoSlot by remember { mutableStateOf<Rect?>(null) }
            var titleSlot by remember { mutableStateOf<Rect?>(null) }
            var dslCoverSlot by remember(activeDslPlayer?.skinId, landscape) {
                mutableStateOf<MochyCoverSlot?>(null)
            }
            SideEffect {
                if (!isDslSkinActive) {
                    geometry.dslCover = null
                    if (dslCoverSlot != null) dslCoverSlot = null
                }
            }
            val measureSlot = measure@{
                // The interface is scaled down while the queue is open: slots measured now would
                // be the receded ones and the cover (which stays still) would follow them.
                if (queueSheet.progress > 0.001f) return@measure
                if (!isDslSkinActive) {
                    geometry.rectOf(geometry.cover)?.let { coverSlot = it }
                    geometry.rectOf(geometry.video)?.let { videoSlot = it }
                    geometry.rectOf(geometry.title)?.let { titleSlot = it }
                }
                if (isDslSkinActive && !lyricsVisible) {
                    val allowMeasure =
                        dslCoverSlot == null ||
                            (!sheet.isDragging && (sheet.progress <= 0.001f || sheet.progress >= 0.999f))
                    if (allowMeasure) {
                        geometry.rectOf(geometry.dslCover)?.let { rect ->
                            val atFullOpen = !sheet.isDragging && sheet.progress >= 0.999f
                            val expW = geometry.dslCoverExpectedWidthPx
                            val expH = geometry.dslCoverExpectedHeightPx
                            val matchesValidRect =
                                rect.width >= 48f &&
                                    rect.height >= 48f &&
                                    (
                                        atFullOpen ||
                                            ((expW <= 1f || abs(rect.width - expW) <= 2f) && (expH <= 1f || abs(rect.height - expH) <= 2f))
                                    )
                            if (matchesValidRect) {
                                val prev = dslCoverSlot
                                val changed =
                                    prev == null ||
                                        abs(prev.rectInPlayer.left - rect.left) > 0.5f ||
                                        abs(prev.rectInPlayer.top - rect.top) > 0.5f ||
                                        abs(prev.rectInPlayer.width - rect.width) > 0.5f ||
                                        abs(prev.rectInPlayer.height - rect.height) > 0.5f ||
                                        abs(prev.cornerPx - geometry.dslCoverCornerPx) > 0.5f ||
                                        prev.isCircle != geometry.dslCoverIsCircle
                                if (changed) {
                                    dslCoverSlot =
                                        MochyCoverSlot(
                                            rectInPlayer = rect,
                                            cornerPx = geometry.dslCoverCornerPx,
                                            isCircle = geometry.dslCoverIsCircle,
                                        )
                                }
                            }
                        }
                    }
                }
            }
            // A slot that moved while the queue was open (another track, another title length) is
            // measured again as soon as the interface is back at full size.
            LaunchedEffect(queueSheet) {
                snapshotFlow { queueSheet.progress <= 0.001f }.collect { atRest -> if (atRest) measureSlot() }
            }
            // Where the mini-player draws its track text (see MiniPlayer in VibraDock), read lazily.
            val miniText = {
                val o = origin()
                val c = cookieOrigin()
                Rect(
                    left = c.right + textStartPx,
                    top = o.top,
                    right = o.right - cookieInsetPx - textEndPx,
                    bottom = o.bottom,
                )
            }
            LaunchedEffect(isDslSkinActive, coverSlot, fullWidthPx, fullHeightPx, effectiveCoverUrl, tunerRebakeTick) {
                if (isDslSkinActive) return@LaunchedEffect
                val slot = coverSlot ?: return@LaunchedEffect
                val size = IntSize(fullWidthPx.toInt(), fullHeightPx.toInt())
                val titleY = titleSlot?.top ?: (slot.bottom + slot.height * 0.06f)
                if (!backdropBaker.hasBaked(effectiveCoverUrl)) {
                    snapshotFlow { sheet.isDragging }.first { !it }
                    if (sheet.progress < 0.999f) {
                        delay(if (sheet.isOpenOrOpening) 70L else 250L)
                    }
                }
                backdropBaker.bake(slot = slot, size = size, urls = listOf(effectiveCoverUrl), titleY = titleY)
            }
            LaunchedEffect(isDslSkinActive, coverSlot, fullWidthPx, fullHeightPx, effectiveCoverUrl, previousCover, nextCover) {
                if (isDslSkinActive) return@LaunchedEffect
                val slot = coverSlot ?: return@LaunchedEffect
                val size = IntSize(fullWidthPx.toInt(), fullHeightPx.toInt())
                val titleY = titleSlot?.top ?: (slot.bottom + slot.height * 0.06f)
                // Pre-bake neighbours once the player is settled and no swipe/skip transition is
                // actively animating so GPU blur bursts never land on a moving frame.
                snapshotFlow {
                    sheet.progress >= 1f &&
                        !sheet.isDragging &&
                        !skipController.isActive &&
                        !coverCrossfade.isParallaxActive()
                }.collectLatest { settled ->
                    if (!settled) return@collectLatest
                    delay(NeighbourBakeDelayMillis)
                    backdropBaker.bake(slot = slot, size = size, urls = listOf(effectiveCoverUrl, nextCover, previousCover), titleY = titleY)
                }
            }
            // Closed, only the current backdrop is kept.
            val currentUrl by rememberUpdatedState(effectiveCoverUrl)
            LaunchedEffect(backdropBaker) {
                snapshotFlow { sheet.isOpenOrOpening }.collect { open -> if (!open) backdropBaker.retainOnly(currentUrl) }
            }
            LaunchedEffect(queueSheet.isOpenOrOpening, lyricsVisible, effectiveCoverUrl) {
                if (queueSheet.isOpenOrOpening || lyricsVisible) {
                    backdropBaker.ensureBlurred(effectiveCoverUrl)
                }
            }
            // Pre-bake outgoing & incoming backdrops as soon as an AutoDJ transition approaches so both
            // unified decks have their blurred full-screen backdrops ready at frame 0.
            LaunchedEffect(
                isDslSkinActive,
                coverSlot,
                fullWidthPx,
                fullHeightPx,
                autoDjMeta.approaching,
                autoDjMeta.active,
                autoDjController.isVisible,
                autoDjOutgoingUrl,
                autoDjIncomingUrl,
            ) {
                if (isDslSkinActive) return@LaunchedEffect
                val slot = coverSlot ?: return@LaunchedEffect
                if (!autoDjMeta.approaching && !autoDjMeta.active && !autoDjController.isVisible) return@LaunchedEffect
                val size = IntSize(fullWidthPx.toInt(), fullHeightPx.toInt())
                val titleY = titleSlot?.top ?: (slot.bottom + slot.height * 0.06f)
                backdropBaker.bake(
                    slot = slot,
                    size = size,
                    urls = listOfNotNull(autoDjOutgoingUrl, autoDjIncomingUrl),
                    titleY = titleY,
                )
            }
            val suppressMotionMedia = !landscape && (autoDjMeta.approaching || autoDjController.isVisible)
            val canvasDjAlphaState =
                animateFloatAsState(
                    targetValue = if (suppressMotionMedia) 0f else 1f,
                    animationSpec = if (animationsDisabled) snap() else spring(dampingRatio = 1f, stiffness = 110f),
                    label = "autoDjCanvasFade",
                )
            val canvasDjAlpha = { canvasDjAlphaState.value }
            LaunchedEffect(metadata.id, suppressMotionMedia, visualState.displayedMode) {
                if (suppressMotionMedia || canvasOpaqueForMediaId != metadata.id || visualState.displayedMode != PlayerVisualMode.CANVAS) {
                    canvasOpaqueForMediaId = null
                }
                if (suppressMotionMedia || motionMediaOpaqueForMediaId != metadata.id || visualState.displayedMode == PlayerVisualMode.COVER) {
                    motionMediaOpaqueForMediaId = null
                }
            }
            val latestVisualState by rememberUpdatedState(visualState)
            val hasPendingCoverUpgrade = coverPin.hasPendingUpgrade(metadata.id, metadata.thumbnailUrl)
            // Only runs in the rare case where a higher-quality cover arrived after Deck B began spinning:
            // keep Deck B's cover pinned until Video or Canvas is 100% opaque on the fully open sheet,
            // then release silently behind it.
            LaunchedEffect(metadata.id, hasPendingCoverUpgrade, suppressMotionMedia) {
                if (!hasPendingCoverUpgrade || suppressMotionMedia) return@LaunchedEffect
                snapshotFlow {
                    if (sheet.progress < 0.999f || videoVisibility() < 0.999f || canvasDjAlpha() < 0.999f) {
                        false
                    } else {
                        val state = latestVisualState
                        val activeVideo = currentVideo.playback
                        val videoOpaque =
                            state.mediaId == metadata.id &&
                                state.displayedMode == PlayerVisualMode.VIDEO &&
                                activeVideo?.stream?.mediaId == metadata.id &&
                                activeVideo.reveal.value >= 0.999f
                        val canvasOpaque =
                            state.mediaId == metadata.id &&
                                state.displayedMode == PlayerVisualMode.CANVAS &&
                                canvasOpaqueForMediaId == metadata.id
                        videoOpaque || canvasOpaque
                    }
                }.first { it }
                motionMediaOpaqueForMediaId = metadata.id
                coverPin.clear()
            }
            val scaledPlayerTitleSize =
                app.vibra.ui.theme.VibraDynamicType
                    .scaled(VibraTextStyles.PlayerTitle, density.fontScale)
                    .fontSize.value
            val titleFlight =
                TitleFlight(
                    miniText = miniText,
                    slot = { titleSlot?.takeIf { !landscape } },
                    progress = { sheet.progress.coerceIn(0f, 1f) },
                    scale = scaledPlayerTitleSize / MaterialTheme.typography.titleMedium.fontSize.value,
                )
            val dslCollapseDragAllowed = { !queueSheet.isOpenOrOpening && !lyricsVisible && !dslOverlayOpen }
            val playerDragAllowed = { dslCollapseDragAllowed() && (!isDslSkinActive || dslScrollAtTop) }
            val menuState = LocalMenuState.current
            val bottomSheetPageState = LocalBottomSheetPageState.current
            val moreMorphTrigger =
                rememberVibraModalMorphTrigger(
                    triggerId = PlayerMoreMorphOriginId,
                    triggerIcon = {
                        Icon(
                            painter = painterResource(VibraIcons.MenuDots),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                )
            val showPlayerDetails = {
                bottomSheetPageState.show { ShowMediaInfo(metadata.id) }
            }
            val showPlayerMenu = {
                timerPanel.close()
                menuState.show(morphOrigin = moreMorphTrigger.captureOrigin()) {
                    PlayerMenu(
                        mediaMetadata = metadata,
                        navController = navController,
                        onCollapsePlayer = sheet::collapse,
                        onShowDetailsDialog = showPlayerDetails,
                        onDismiss = menuState::dismiss,
                        visualState = visualState,
                        onSelectVisualPreference = visualMachine::selectPreference,
                    )
                }
            }
            // Under the sleep timer the whole player softens a little (see SleepTimerOverlay). Each
            // part blurs on its own layer: the cover field, the Canvas, the interface, the bottom row.
            val timerBlur = with(density) { TimerBlur.toPx() }
            val timerBlurRadius = { timerBlur * timerPanel.progress.value }
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .onPlaced {
                            geometry.foreground = it
                            measureSlot()
                        }
                        .draggable(
                            orientation = Orientation.Vertical,
                            enabled = sheet.isInteractive,
                            // Read when a drag happens, not in composition: opening the queue must not
                            // recompose the whole player on the animation's first frame.
                            state = rememberDraggableState { delta -> if (playerDragAllowed()) sheet.dragBy(delta) },
                            onDragStopped = { velocity -> sheet.settleIfDragged(velocity) },
                        ),
            ) {
                // Layer P0b: Cover / Video / Portrait Canvas / AutoDJ / Overlay dim captured ONCE
                // into playerSharedBlur so all foreground Player & Lyrics controls share 1 blurred pass.
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .vibraSharedBlurSource(
                                layer = playerSharedBlur,
                                enabled = {
                                    sheet.isOpenOrOpening &&
                                        playerChromeBlurEnabled &&
                                        !skipController.isActive &&
                                        !coverCrossfade.isParallaxActive() &&
                                        (
                                            !isDslSkinActive ||
                                                queueSheet.isOpenOrOpening ||
                                                lyricsVisible ||
                                                lyricsComposed
                                        )
                                },
                                frozen = {
                                    sheet.progress < 0.995f ||
                                        sheet.isDragging
                                },
                            ),
                ) {
                val dslDoc = activeDslDoc
                val dslPlayer = activeDslPlayer
                if (dslDoc != null && dslPlayer != null) {
                    VibraPlayerDslStage(
                        document = dslDoc,
                        player = dslPlayer,
                        skinRegistry = skinRegistry,
                        connection = connection,
                        nowPlaying = nowPlaying,
                        metadata = metadata,
                        effectiveCoverUrl = effectiveCoverUrl,
                        navController = navController,
                        sheet = sheet,
                        queueSheet = queueSheet,
                        timerPanel = timerPanel,
                        lyricsVisible = lyricsVisible,
                        lyricsComposed = lyricsComposed,
                        onToggleLyrics = {
                            queueSheet.collapse()
                            lyricsVisible = !lyricsVisible
                        },
                        onShowPlayerMenu = showPlayerMenu,
                        onShowDetails = showPlayerDetails,
                        onSkipPrevious = onSkipPreviousAtomic,
                        onSkipNext = onSkipNextAtomic,
                        accentColor = accent.color,
                        realBlurEnabled = realBlurEnabled,
                        timerBlurRadius = timerBlurRadius,
                        overlayMode = overlayMode,
                        cookieOrigin = cookieOrigin,
                        dslCoverSlot = dslCoverSlot,
                        spin = spin,
                        isMiniCircular = isMiniCircular,
                        onCoverSlotMeasured = { coords, expW, expH, cornerPx, isCircle ->
                            geometry.dslCover = coords
                            geometry.dslCoverExpectedWidthPx = expW
                            geometry.dslCoverExpectedHeightPx = expH
                            geometry.dslCoverCornerPx = cornerPx
                            geometry.dslCoverIsCircle = isCircle
                            measureSlot()
                        },
                        onClearCoverSlot = {
                            geometry.dslCover = null
                            if (dslCoverSlot != null) dslCoverSlot = null
                        },
                        onDslOverlayVisibleChange = { dslOverlayOpen = it },
                        canCollapseByDrag = dslCollapseDragAllowed,
                        onScrollAtTopChanged = { dslScrollAtTop = it },
                    )
                } else {
                // Full-bleed closing backdrop spanning 100% of the unified PlayerContainerShape width
                // while ArtworkFlightScene detaches leftward into the Miniplayer cookie (p < 0.55f),
                // eliminating any right-side vertical cutoff band.
                if (!landscape && unifiedFlight) {
                    val closingBaked = backdropBaker.bitmap(visualBackdropUrl)
                    if (closingBaked != null) {
                        androidx.compose.foundation.Canvas(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        val p = sheet.progress.coerceIn(0f, 1f)
                                        val closingAlpha =
                                            if (p >= 0.55f) 0f else PlayerTransitionMath.closingFullBleedBackdropAlpha(p)
                                        alpha = closingAlpha
                                        if (closingAlpha > 0.001f) {
                                            val c = containerBounds()
                                            val scale = maxOf(c.width / size.width.coerceAtLeast(1f), c.height / size.height.coerceAtLeast(1f))
                                            transformOrigin = TransformOrigin(0f, 0f)
                                            scaleX = scale
                                            scaleY = scale
                                            translationX = c.center.x - (size.width * 0.5f) * scale
                                            translationY = c.center.y - (size.height * 0.5f) * scale
                                        }
                                    },
                        ) {
                            if (sheet.progress >= 0.55f || sheet.progress <= 0.08f) return@Canvas
                            drawImage(
                                image = closingBaked,
                                srcSize = IntSize(closingBaked.width, closingBaked.height),
                                dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                            )
                        }
                    }
                }
                ArtworkFlightScene(
                    slot = coverSlot ?: cookieOrigin(),
                    cookie = cookieOrigin,
                    source = coverContent,
                    frame = { if (unifiedFlight) flightFrame() else ArtworkFlightFrame(sheet.progress, 0f, videoVisibility(), 0f) },
                    container = containerBounds,
                    enabled = unifiedFlight,
                    startCornerRounding = flightStartRounding,
                    containerCornerPxAtHalf = containerCornerPxAtHalf,
                    circularTarget = isMiniCircular,
                ) {
                    val backdropVisibility = { if (unifiedSurface()) 1f else ((sheet.progress - 0.25f) / 0.6f).coerceIn(0f, 1f) }
                    val dragTowardAllowedNeighbour by
                        remember(skipController, nowPlaying.canSkipNext, nowPlaying.canSkipPrevious, landscape) {
                            derivedStateOf {
                                !landscape &&
                                    (
                                        (skipController.dragOffsetPx < 0f && nowPlaying.canSkipNext) ||
                                            (skipController.dragOffsetPx > 0f && nowPlaying.canSkipPrevious)
                                    )
                            }
                        }
                    val isSkipStackActive = !landscape && skipController.isStackAnimating
                    val outgoingSwipeOffset: () -> Float = {
                        if (!landscape) {
                            skipController
                                .poseForCurrent(
                                    viewportWidthPx = fullWidthPx,
                                    dragTowardAllowedNeighbour = dragTowardAllowedNeighbour,
                                    transition = activeSkipTransition,
                                    density = density.density,
                                    reducedMotion = animationsDisabled,
                                ).containerTranslationX
                        } else {
                            skipController.dragOffsetPx
                        }
                    }

                    // Until the slot is measured (first frame) the cover waits on the cookie itself.
                    // On portrait API 31+ (`unifiedSurface == true`), FlyingCover records `artworkLayers`
                    // and `contentLayer` at canonical 1:1 coordinates without drawing directly to screen.
                    // On portrait API < 31 (`unifiedFlight == false`), zIndex(1.5f) keeps the incoming
                    // cover above Slot 0 outgoing pages and Slot 1's backdrop, yet below Slot 2's preview.
                    FlyingCover(
                        url = effectiveCoverUrl,
                        from = cookieOrigin,
                        to = coverSlot ?: cookieOrigin(),
                        progress = { sheet.progress.coerceIn(0f, 1f) },
                        // Parked or Classic circular, the spin is not read, so it does not redraw the cover.
                        startRotation = { if (!isMiniCircular && sheet.isOpenOrOpening) spin?.degrees ?: 0f else 0f },
                        circularTarget = isMiniCircular,
                        fullBleed = !landscape,
                        unifiedSurface = unifiedSurface,
                        cropProgress = { cropTail.value },
                        titleY = titleSlot?.top,
                        swipeOffset = outgoingSwipeOffset,
                        lyrics = overlayMode,
                        fadingUrl = fadingUrl,
                        fadingAlpha = coverCrossfade::fadingAlpha,
                        onCoverDrawn = coverCrossfade::onCoverDrawn,
                        // Portrait videos render in their own taller slot (below the title midpoint)
                        // inside Slot 1 so static covers and CoverExtension stay invariant 1:1 square.
                        video = artworkVideo.takeIf { landscape },
                        canvas = coverCanvas,
                        canvasLayer = { layerCanvas, current ->
                            CanvasSurface(
                                canvas = layerCanvas,
                                // A Canvas keeps looping while the audio is paused: only visibility, lifecycle, and state machine stop it.
                                active = {
                                    current &&
                                        videoActive() &&
                                        canvasDjAlpha() > 0.01f &&
                                        visualMachine.current.mediaId == layerCanvas.mediaId &&
                                        visualMachine.current.shouldPrepareCanvas
                                },
                                prepareWhen = {
                                    current &&
                                        videoPrepare() &&
                                        visualMachine.current.mediaId == layerCanvas.mediaId &&
                                        visualMachine.current.shouldPrepareCanvas
                                },
                                visibility = { videoVisibility() * canvasDjAlpha() },
                                displayed = !current || visualState.displayedMode == PlayerVisualMode.CANVAS,
                                onLoading = { visualMachine.onSurfaceLoading(layerCanvas.mediaId, PlayerVisualMode.CANVAS) },
                                onFirstFrame = { visualMachine.onFirstFrameRendered(layerCanvas.mediaId, PlayerVisualMode.CANVAS) },
                                onRevealed = { if (current) canvasOpaqueForMediaId = layerCanvas.mediaId },
                                onFailed = { visualMachine.onSurfaceFailed(layerCanvas.mediaId, PlayerVisualMode.CANVAS) },
                                onParked = { visualMachine.onSurfaceParked(layerCanvas.mediaId, PlayerVisualMode.CANVAS) },
                                modifier = Modifier.fillMaxSize(),
                            )
                        },
                        contentLayer = coverContent,
                        artworkLayers = artworkLayers,
                        artworkLayerReady = artworkLayerReady,
                        retainedArtworkUrls = skipOutgoingUrls,
                        videoLayer = { video, current, pictureAspect ->
                            ArtworkVideoSurface(
                                stream = video,
                                masterKey = connection,
                                masterProvider = { connection.activePlayerOrNull },
                                active = {
                                    current &&
                                        videoActive() &&
                                        canvasDjAlpha() > 0.01f &&
                                        visualMachine.current.mediaId == video.mediaId &&
                                        visualMachine.current.shouldPrepareVideo
                                },
                                prepareWhen = {
                                    current &&
                                        videoPrepare() &&
                                        visualMachine.current.mediaId == video.mediaId &&
                                        visualMachine.current.shouldPrepareVideo
                                },
                                visibility = { videoVisibility() * canvasDjAlpha() },
                                current = currentVideo.takeIf { current },
                                pictureAspect = pictureAspect,
                                displayed = !current || visualState.displayedMode == PlayerVisualMode.VIDEO,
                                onLoading = { visualMachine.onSurfaceLoading(video.mediaId, PlayerVisualMode.VIDEO) },
                                onFirstFrame = { visualMachine.onFirstFrameRendered(video.mediaId, PlayerVisualMode.VIDEO) },
                                onFailed = { visualMachine.onSurfaceFailed(video.mediaId, PlayerVisualMode.VIDEO) },
                                onParked = { visualMachine.onSurfaceParked(video.mediaId, PlayerVisualMode.VIDEO) },
                                modifier = Modifier.fillMaxSize(),
                            )
                        },
                        contentDescription = metadata.title,
                        rerecord = { timerBlurRadius() + canvasDjAlpha() },
                        modifier = if (!landscape && !unifiedFlight) Modifier.zIndex(1.5f) else Modifier,
                    )

                    // ── Slot 0 (underneath): Stacked outgoing pages (buttons + committed swipes) ──
                    val isSkipLayerOpaque: (String?) -> Boolean = { layerUrl ->
                        layerUrl != null &&
                            backdropVisibility() >= 0.999f &&
                            backdropBaker.bitmap(layerUrl) != null
                    }
                    if (!landscape && skipController.outgoingLayers.isNotEmpty()) {
                        skipController.outgoingLayers.forEachIndexed { outgoingIndex, outgoingLayer ->
                            key(outgoingLayer.id) {
                                SkipTransitionPageBox(
                                    poseProvider = {
                                        skipController.poseForOutgoing(
                                            outgoingIndex = outgoingIndex,
                                            viewportWidthPx = fullWidthPx,
                                            dragTowardAllowedNeighbour = dragTowardAllowedNeighbour,
                                            transition = activeSkipTransition,
                                            density = density.density,
                                            reducedMotion = animationsDisabled,
                                            isUrlOpaque = isSkipLayerOpaque,
                                            dragPreviewUrl = revealed,
                                        )
                                    },
                                    hasDimScrim = activeSkipTransition.usesDimScrim,
                                    modifier = Modifier.zIndex(0f),
                                ) {
                                    SkipTransitionPageContent(
                                        url = outgoingLayer.url,
                                        backdropBaker = backdropBaker,
                                        backdropVisibility = backdropVisibility,
                                        overlayMode = overlayMode,
                                        coverSlot = coverSlot,
                                        titleTop = titleSlot?.top,
                                        artworkLayer = outgoingLayer.url?.let { artworkLayers[it] },
                                        ready = {
                                            outgoingLayer.url?.let { artworkLayerReady[it]?.value != false } ?: true
                                        },
                                        timerBlurRadius = timerBlurRadius,
                                    )
                                }
                            }
                        }
                    }

                    // ── Slot 1 (middle): Current track page (unified pose for rest / swipe / stacked skip) ──
                    SkipTransitionPageBox(
                        poseProvider = {
                            if (landscape) {
                                SkipPagePose.Identity
                            } else {
                                skipController.poseForCurrent(
                                    viewportWidthPx = fullWidthPx,
                                    dragTowardAllowedNeighbour = dragTowardAllowedNeighbour,
                                    transition = activeSkipTransition,
                                    density = density.density,
                                    reducedMotion = animationsDisabled,
                                    isUrlOpaque = isSkipLayerOpaque,
                                    dragPreviewUrl = revealed,
                                )
                            }
                        },
                        hasDimScrim = activeSkipTransition.usesDimScrim,
                        modifier = Modifier.zIndex(1f),
                    ) {
                        if (!landscape) {
                            CoverExtension(
                                url = effectiveCoverUrl,
                                baker = backdropBaker,
                                visibility = backdropVisibility,
                                // After a completed swipe or stacked skip transition the incoming page is already on screen.
                                dissolve = { fadingUrl != null && !isSkipStackActive },
                                overlay = overlayMode,
                                fadingUrl = if (isSkipStackActive) null else fadingUrl,
                                fadingAlpha = if (isSkipStackActive) null else coverCrossfade::fadingAlpha,
                            )
                            LiveCoverExtension(
                                video = currentVideo,
                                content = videoContent,
                                url = effectiveCoverUrl,
                                slot = videoSlot ?: coverSlot,
                                titleY = titleSlot?.top,
                                visibility = { backdropVisibility() * videoVisibility() * canvasDjAlpha() },
                                videoMix = { currentVideo.playback?.reveal?.value ?: 0f },
                                overlay = overlayMode,
                                videoOnlyContent = true,
                                mediaId = metadata.id,
                            )
                            // No artwork (often a local file): the backdrop has nothing to continue,
                            // so the cover's place gets a music note instead of staying empty.
                            if (effectiveCoverUrl == null) {
                                coverSlot?.let { slot ->
                                    NoArtworkMark(slot = slot, visibility = backdropVisibility, offsetX = { 0f })
                                }
                            }
                            val slot = coverSlot
                            if (slot != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                // Each image keeps its own warp while the complete fields dissolve.
                                activeUrls.forEach { layerUrl ->
                                    if (isSkipStackActive && layerUrl != effectiveCoverUrl) return@forEach
                                    key(layerUrl) {
                                        artworkLayers[layerUrl]?.let { layer ->
                                            val readyState = artworkLayerReady[layerUrl]
                                            UnifiedCoverField(
                                                content = layer,
                                                slot = slot,
                                                titleY = titleSlot?.top ?: (slot.bottom + slot.height * 0.06f),
                                                crop = rememberCoverCrop(layerUrl),
                                                visibility = {
                                                    val layerAlpha =
                                                        if (isSkipStackActive) {
                                                            1f
                                                        } else if (layerUrl == effectiveCoverUrl) {
                                                            if (fadingUrl != null && fadingUrl != effectiveCoverUrl) {
                                                                smootherstep(((1f - coverCrossfade.fadingAlpha()) / 0.12f).coerceIn(0f, 1f))
                                                            } else {
                                                                1f
                                                            }
                                                        } else {
                                                            coverCrossfade.fadingAlpha()
                                                        }
                                                    layerAlpha * (1f - overlayMode())
                                                },
                                                blurRadius = timerBlurRadius,
                                                ready = { readyState?.value != false },
                                            )
                                        }
                                    }
                                }
                            }
                            val portraitVideoRect = videoSlot ?: coverSlot
                            if (artworkVideo != null && portraitVideoRect != null) {
                                key(artworkVideo.mediaId) {
                                    PortraitArtworkVideoHost(
                                            video = artworkVideo,
                                            slot = portraitVideoRect,
                                            videoContent = videoContent,
                                            currentVideo = currentVideo,
                                            pictureAspect = cachedCoverCrop(effectiveCoverUrl)?.contentAspectRatio,
                                            masterKey = connection,
                                            masterProvider = { connection.activePlayerOrNull },
                                            active = {
                                                videoActive() &&
                                                    canvasDjAlpha() > 0.01f &&
                                                    visualMachine.current.mediaId == artworkVideo.mediaId &&
                                                    visualMachine.current.shouldPrepareVideo
                                            },
                                            prepareWhen = {
                                                videoPrepare() &&
                                                    visualMachine.current.mediaId == artworkVideo.mediaId &&
                                                    visualMachine.current.shouldPrepareVideo
                                            },
                                            visibility = { videoVisibility() * canvasDjAlpha() },
                                            displayed = visualState.displayedMode == PlayerVisualMode.VIDEO,
                                            overlay = overlayMode,
                                            blurRadius = timerBlurRadius,
                                            rerecord = { timerBlurRadius() + canvasDjAlpha() },
                                            onLoading = { visualMachine.onSurfaceLoading(artworkVideo.mediaId, PlayerVisualMode.VIDEO) },
                                            onFirstFrame = { visualMachine.onFirstFrameRendered(artworkVideo.mediaId, PlayerVisualMode.VIDEO) },
                                            onFailed = { visualMachine.onSurfaceFailed(artworkVideo.mediaId, PlayerVisualMode.VIDEO) },
                                            onParked = { visualMachine.onSurfaceParked(artworkVideo.mediaId, PlayerVisualMode.VIDEO) },
                                        )
                                    }
                                }
                            }
                            // A vertical Canvas, in the scene: it shrinks into the mini-player and grows back with the
                            // cover and the backdrop (the cover's still image takes over in the cookie).
                            screenCanvas?.let { fullCanvas ->
                                key(fullCanvas.mediaId) {
                                    CanvasSurface(
                                        canvas = fullCanvas,
                                        portrait = true,
                                        overlayProgress = overlayMode,
                                        // Pause decoder immediately when player closes or mode switches (while keeping decoder warm until park delay).
                                        active = {
                                            sheet.isOpenOrOpening &&
                                                videoAllowed() &&
                                                canvasDjAlpha() > 0.01f &&
                                                visualMachine.current.mediaId == fullCanvas.mediaId &&
                                                visualMachine.current.shouldPrepareCanvas
                                        },
                                        prepareWhen = {
                                            videoPrepare() &&
                                                visualMachine.current.mediaId == fullCanvas.mediaId &&
                                                visualMachine.current.shouldPrepareCanvas
                                        },
                                        // The scene already hides everything while the cookie is the mini-player.
                                        visibility = { (if (unifiedFlight) 1f else videoVisibility()) * canvasDjAlpha() },
                                        displayed = visualState.displayedMode == PlayerVisualMode.CANVAS,
                                        onLoading = { visualMachine.onSurfaceLoading(fullCanvas.mediaId, PlayerVisualMode.CANVAS) },
                                        onFirstFrame = { visualMachine.onFirstFrameRendered(fullCanvas.mediaId, PlayerVisualMode.CANVAS) },
                                        onRevealed = { canvasOpaqueForMediaId = fullCanvas.mediaId },
                                        onFailed = { visualMachine.onSurfaceFailed(fullCanvas.mediaId, PlayerVisualMode.CANVAS) },
                                        onParked = { visualMachine.onSurfaceParked(fullCanvas.mediaId, PlayerVisualMode.CANVAS) },
                                        // Moves together with Slot 1 during swipe and button-skip parallax.
                                        modifier =
                                            Modifier.fillMaxSize().graphicsLayer {
                                                renderEffect = timerBlurEffect(timerBlurRadius())
                                            },
                                    )
                                }
                        }
                    }

                    // ── Slot 2 (on top): Live interactive swipe preview (promotes into Slot 1 on commit) ──
                    if (!landscape && dragTowardAllowedNeighbour) {
                        key(swipeSide, revealed) {
                            SkipTransitionPageBox(
                                poseProvider = {
                                    skipController.poseForDragPreview(
                                        viewportWidthPx = fullWidthPx,
                                        transition = activeSkipTransition,
                                        density = density.density,
                                        reducedMotion = animationsDisabled,
                                    )
                                },
                                hasDimScrim = false,
                                modifier = Modifier.zIndex(2f),
                            ) {
                                SkipTransitionPageContent(
                                    url = revealed,
                                    backdropBaker = backdropBaker,
                                    backdropVisibility = backdropVisibility,
                                    overlayMode = overlayMode,
                                    coverSlot = coverSlot,
                                    titleTop = titleSlot?.top,
                                    artworkLayer = null,
                                    ready = { true },
                                    timerBlurRadius = timerBlurRadius,
                                )
                            }
                        }
                    }
                }
                if (autoDjController.isVisible && !landscape) {
                    coverSlot?.let { slot ->
                        AutoDjTransitionOverlay(
                            controller = autoDjController,
                            coverSlot = slot,
                            titleY = titleSlot?.top,
                            backdropBaker = backdropBaker,
                            outgoingAccent = autoDjOutgoingAccent,
                            incomingAccent = autoDjIncomingAccent,
                            screenCorners = screenCornerPixels,
                            visibility = { ((sheet.progress - 0.5f) / 0.5f).coerceIn(0f, 1f) * (1f - overlayMode()) },
                            timerBlurRadius = timerBlurRadius,
                            outgoingThumbnailOverride = outgoingThumbnailOverride,
                        )
                    }
                }
                if (!landscape) {
                    PlayerBottomScrimGrain(
                        slot = coverSlot,
                        visibility = { ((sheet.progress - 0.25f) / 0.6f).coerceIn(0f, 1f) * (1f - smootherstep(overlayMode())) },
                    )
                    // Unified adaptive OKLCH tint + light dark scrim shared identically by BOTH Queue and Lyrics
                    // over the live-blurred Canvas / artwork backdrop (degrades cleanly when realBlurEnabled == false).
                    val coverDim by animateFloatAsState(
                        targetValue = lightCrop?.dim ?: 0f,
                        animationSpec = VibraMotion.dissolve(),
                        label = "overlayBackdropDim",
                    )
                    val overlayVeilSource = lightCrop?.bottomDominant ?: detailPalette.baseColor
                    val overlayScrim =
                        remember(overlayVeilSource, coverDim, realBlurEnabled) {
                            resolveOverlayBackdropScrim(
                                sourceColor = overlayVeilSource,
                                coverDim = coverDim,
                                realBlurEnabled = realBlurEnabled,
                            )
                        }
                    Box(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = smootherstep(overlayMode()) }
                            .drawBehind {
                                drawRect(overlayScrim.tintColor)
                                drawRect(Color.Black.copy(alpha = overlayScrim.darkAlpha))
                            },
                    )
                }
                } // end else (native cover/backdrop branch)
                }

                // Foreground player interface + shared persistent SeekBar & Transport Deck.
                if (!isDslSkinActive) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            renderEffect = if (realBlurEnabled) timerBlurEffect(timerBlurRadius()) else null
                        },
                ) {
                    PlayerContent(
                        connection = connection,
                        nowPlaying = nowPlaying,
                        metadata = metadata,
                        navController = navController,
                        sheet = sheet,
                        queueSheet = queueSheet,
                        landscape = landscape,
                        expandedMotionMedia = hasExpandedMotionMedia,
                        onShowLyrics = {
                            queueSheet.collapse()
                            lyricsVisible = !lyricsVisible
                        },
                        onCoverSlot = { slot ->
                            geometry.cover = slot
                            measureSlot()
                        },
                        onVideoSlot = { slot ->
                            geometry.video = slot
                            measureSlot()
                        },
                        onTitleSlot = { slot ->
                            geometry.title = slot
                            measureSlot()
                        },
                        titleFlight = titleFlight,
                        titleScroll = playerTitleScroll,
                        coverGesture = coverSwipeGesture,
                        lyricsProgress = lyrics,
                        queueProgress = queueProgress,
                        overlayMode = overlayMode,
                        autoDjController = autoDjController,
                        autoDjAccentBrushProvider = autoDjAccentBrushProvider,
                        containerBounds = containerBounds,
                        viewportHeightPx = fullHeightPx,
                        onSkipPrevious = onSkipPreviousAtomic,
                        onSkipNext = onSkipNextAtomic,
                        backdropColor = effectiveBackdropColor,
                    )

                    FlyingMiniText(metadata = metadata, flight = titleFlight, sheet = sheet, scroll = miniTitleScroll)
                }
                }
            }

            // ── Queue: transparent glass overlay over the blurred cover backdrop ────────────
            val queueTopEdgeFraction = remember { mutableFloatStateOf(0f) }
            val lyricsTopEdgeFraction = remember { mutableFloatStateOf(0f) }
            var lyricsMoreAction by remember { mutableStateOf<(() -> Unit)?>(null) }
            if (queueSheet.isOpenOrOpening) {
                val effectiveQueueNowPlaying =
                    if (optimisticSkip != null) nowPlaying.copy(metadata = metadata) else nowPlaying
                VibraQueuePanel(
                    connection = connection,
                    nowPlaying = effectiveQueueNowPlaying,
                    queueSheet = queueSheet,
                    openProgress = queueProgress,
                    bottomControlsInset = if (isDslSkinActive) 0.dp else LyricsControlsInset,
                    shown = { sheet.isOpenOrOpening && queueSheet.isOpenOrOpening },
                    currentArtworkUrl = effectiveCoverUrl,
                    titleScroll = playerTitleScroll,
                    onTopEdgeFractionChange = { queueTopEdgeFraction.floatValue = it },
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = PlayerTransitionMath.overlaySubScreenAlpha(sheet.progress)
                                renderEffect = timerBlurEffect(timerBlurRadius())
                            },
                )
            }

            // Bottom row (Shuffle · Up next pill · Repeat), visible on the main Player screen.
            if (!landscape && !isDslSkinActive) {
                val bottomRowGlassEnabled by
                    remember(queueSheet, lyricsState) {
                        derivedStateOf { maxOf(lyricsState.value, queueSheet.progress) < 0.98f }
                    }
                PlayerBottomRow(
                    nowPlaying = nowPlaying,
                    currentMediaId = metadata.id,
                    connection = connection,
                    queueSheet = queueSheet,
                    onOpenQueue = {
                        lyricsVisible = false
                        queueSheet.expand()
                    },
                    glassBlurEnabled = bottomRowGlassEnabled,
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .vibraUnboundedBlurLayer(bleed = blurBleedFor(TimerBlur)) {
                                val o = overlayMode()
                                val pose =
                                    PlayerTransitionMath.bottomRowPose(
                                        progress = sheet.progress,
                                        containerBottomPx = containerBounds().bottom,
                                        viewportHeightPx = fullHeightPx,
                                    )
                                transformOrigin = TransformOrigin(0.5f, 1f)
                                alpha = pose.alpha * (1f - o * 1.6f).coerceIn(0f, 1f)
                                scaleX = pose.scale
                                scaleY = pose.scale
                                translationY = pose.translationYPx + o * BottomRowSink.toPx()
                                renderEffect = timerUnboundedBlurEffect(timerBlurRadius())
                            }.navigationBarsPadding()
                            .padding(
                                horizontal = app.vibra.ui.tuner.PlayerUiTunerBridge.effectiveControlsPaddingH(VibraDimens.Gutter),
                                vertical = 18.dp,
                            ),
                )
            }

            if (lyricsVisible || lyricsComposed) {
                var lyricsSyncOffset by rememberSaveable(metadata.id) { mutableIntStateOf(0) }
                LyricsScreen(
                    mediaMetadata = metadata,
                    paneActive = lyricsVisible,
                    openProgress = lyrics,
                    onBackClick = { lyricsVisible = false },
                    navController = navController,
                    lyricsSyncOffset = lyricsSyncOffset,
                    onLyricsSyncOffsetChange = { lyricsSyncOffset = it },
                    onQueueClick = {
                        lyricsVisible = false
                        queueSheet.expand()
                    },
                    // Portrait reuses the player's own slider and transport (landscape and DSL skins
                    // keep the lyrics screen's own controls).
                    embeddedControlsInset = if (landscape || isDslSkinActive) null else LyricsControlsInset,
                    showTopBar = false,
                    onRegisterMoreAction = { lyricsMoreAction = it },
                    onTopEdgeFractionChange = { lyricsTopEdgeFraction.floatValue = it },
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = PlayerTransitionMath.overlaySubScreenAlpha(sheet.progress)
                            },
                )
            }

            // ── Persistent unified TopBar across Player, Queue, and Lyrics ──────────────────
            // Isolated into its own recomposition scope so Queue/Lyrics scroll edge-blur steps
            // never recompose the full VibraPlayerSheet tree.
            val showUnifiedTopBar =
                !isDslSkinActive ||
                    queueSheet.isOpenOrOpening ||
                    lyricsVisible ||
                    lyricsComposed
            if (showUnifiedTopBar) {
            PlayerUnifiedTopBarHost(
                queueEdgeFraction = { if (queueSheet.isOpenOrOpening) queueTopEdgeFraction.floatValue * queueProgress() else 0f },
                lyricsEdgeFraction = { if (lyricsVisible || lyricsComposed) lyricsTopEdgeFraction.floatValue * lyrics() else 0f },
                lyricsProgress = lyrics,
                queueProgress = queueProgress,
                lyricsVisible = lyricsVisible,
                queueOpen = queueSheet.isOpenOrOpening,
                trackId = metadata.id,
                trackTitle = metadata.title,
                trackArtworkUrl = effectiveCoverUrl,
                titleScroll = playerTitleScroll,
                onLeftClick = {
                    when {
                        lyricsVisible -> lyricsVisible = false
                        queueSheet.isOpenOrOpening -> queueSheet.collapse()
                        else -> sheet.collapse()
                    }
                },
                onMoreClick = {
                    if (lyricsVisible) {
                        (lyricsMoreAction ?: showPlayerMenu)()
                    } else {
                        showPlayerMenu()
                    }
                },
                moreButtonModifier = moreMorphTrigger.triggerModifier,
                modifier =
                    Modifier
                        .align(Alignment.TopCenter)
                        .vibraUnboundedBlurLayer(bleed = blurBleedFor(TimerBlur)) {
                            val pose =
                                PlayerTransitionMath.topBarPose(
                                    progress = sheet.progress,
                                    containerTopPx = containerBounds().top,
                                    statusTopPx = statusTopPx,
                                )
                            transformOrigin = TransformOrigin(0.5f, 0f)
                            alpha = pose.alpha
                            scaleX = pose.scale
                            scaleY = pose.scale
                            translationY = pose.translationYPx
                            renderEffect = timerUnboundedBlurEffect(timerBlurRadius())
                        },
            )
            }
            } // end unified clipped Player container

            // ── Sleep timer: its button grows into the panel, over a softened, lightly dimmed player ──
            Box(
                Modifier.fillMaxSize().drawBehind {
                    val t = timerPanel.progress.value.coerceIn(0f, 1f)
                    if (t > 0f) drawRect(Color.Black.copy(alpha = TimerScrim * t))
                },
            )
            SleepTimerOverlay(
                state = timerPanel,
                seed = accent.color,
                onConfirm = { minutes ->
                    connection.startSleepTimer(minutes)
                    timerPanel.close()
                },
                onEndOfSong = {
                    connection.startSleepTimer(-1)
                    timerPanel.close()
                },
                modifier = Modifier.fillMaxSize(),
            )
            app.vibra.ui.tuner.VibraPlayerTunerOverlayHost(
                sheet = sheet,
                isPlayerVisible = sheet.isOpenOrOpening,
                onRequestRebake = {
                    backdropBaker.invalidateForTuner()
                    tunerRebakeTick++
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** Back: close lyrics → close queue → collapse player, each with predictive preview (the sleep
 *  timer panel handles its own, see SleepTimerOverlay). */
private data object PlayerMoreMorphOriginId

private data object PlayerAddMorphOriginId

@Composable
private fun PlayerBackHandlers(
    sheet: LiquidSheetState,
    queueSheet: LiquidSheetState,
    lyricsVisible: () -> Boolean,
    timerOpen: () -> Boolean,
    modalOpen: () -> Boolean,
) {
    PredictiveBackHandler(
        enabled = sheet.isExpanded && !queueSheet.isOpenOrOpening && !lyricsVisible() && !timerOpen() && !modalOpen(),
    ) { events ->
        try {
            events.collect { sheet.previewBack(it.progress) }
            sheet.collapse()
        } catch (cancelled: CancellationException) {
            if (sheet.isExpanded) sheet.expand()
            throw cancelled
        }
    }
    PredictiveBackHandler(enabled = queueSheet.isExpanded && !modalOpen()) { events ->
        try {
            events.collect { queueSheet.previewBack(it.progress) }
            queueSheet.collapse()
        } catch (cancelled: CancellationException) {
            if (queueSheet.isExpanded) queueSheet.expand()
            throw cancelled
        }
    }
}

/** Measured geometry of an active Mochy DSL skin's `CoverBlock` in player-foreground coordinates. */
@Immutable
private data class MochyCoverSlot(
    val rectInPlayer: Rect,
    val cornerPx: Float,
    val isCircle: Boolean,
)

/** Layout coordinates of the slots the flying elements land in (set from onPlaced). */
private class SlotGeometry {
    var foreground: LayoutCoordinates? = null
    var cover: LayoutCoordinates? = null
    var video: LayoutCoordinates? = null
    var title: LayoutCoordinates? = null
    var dslCover: LayoutCoordinates? = null
    var dslCoverExpectedWidthPx: Float = 0f
    var dslCoverExpectedHeightPx: Float = 0f
    var dslCoverCornerPx: Float = 0f
    var dslCoverIsCircle: Boolean = false

    /** [slot]'s rect in foreground space, once both are attached. */
    fun rectOf(slot: LayoutCoordinates?): Rect? {
        val parent = foreground?.takeIf { it.isAttached } ?: return null
        val child = slot?.takeIf { it.isAttached } ?: return null
        // La maschera animata dei controlli non deve ridimensionare le coordinate canoniche.
        return parent.localBoundingBoxOf(child, clipBounds = false)
    }
}

@Composable
private fun PlayerUnifiedTopBarHost(
    queueEdgeFraction: () -> Float,
    lyricsEdgeFraction: () -> Float,
    lyricsProgress: () -> Float,
    queueProgress: () -> Float,
    lyricsVisible: Boolean,
    queueOpen: Boolean,
    trackId: String?,
    trackTitle: String,
    trackArtworkUrl: String?,
    titleScroll: MarqueeScroll,
    onLeftClick: () -> Unit,
    onMoreClick: () -> Unit,
    moreButtonModifier: Modifier,
    modifier: Modifier = Modifier,
) {
    val topBarEdgeBlur =
        rememberQuantizedEdgeBlur {
            maxOf(queueEdgeFraction(), lyricsEdgeFraction())
        }
    ProvideVibraBlurStack(addedBlur = topBarEdgeBlur) {
        PlayerUnifiedTopBar(
            contentAlpha = { 1f },
            lyricsProgress = lyricsProgress,
            queueProgress = queueProgress,
            lyricsVisible = lyricsVisible,
            queueOpen = queueOpen,
            trackId = trackId,
            trackTitle = trackTitle,
            trackArtworkUrl = trackArtworkUrl,
            titleScroll = titleScroll,
            onLeftClick = onLeftClick,
            onMoreClick = onMoreClick,
            moreButtonModifier = moreButtonModifier,
            modifier = modifier,
        )
    }
}

/**
 * Shared path of the title while the player opens: from the mini-player text ([miniText],
 * vertically centred in the pill) to the player's title block ([slot]), growing by [scale]
 * (player title size / mini title size). Both texts follow the same path and scale from
 * their top-start corner; only their opacity differs, so the eye sees one moving text.
 */
private class TitleFlight(
    val miniText: () -> Rect,
    val slot: () -> Rect?,
    val progress: () -> Float,
    val scale: Float,
) {
    /** 0 = mini text fully visible, 1 = player title fully visible. */
    fun crossfade(): Float = ((progress() - TitleCrossfadeStart) / (TitleCrossfadeEnd - TitleCrossfadeStart)).coerceIn(0f, 1f)
}

/**
 * The mini-player's text, redrawn in the player and flown towards the title. It shows the
 * mini-player's own scroll position ([scroll]), so the hand-over never jumps, and exists
 * only while it can be seen (open or opening, before the cross-fade is over).
 */
@Composable
private fun FlyingMiniText(
    metadata: MediaMetadata,
    flight: TitleFlight,
    sheet: LiquidSheetState,
    scroll: MarqueeScroll,
) {
    val visible by remember(sheet) { derivedStateOf { sheet.isOpenOrOpening && sheet.progress < TitleCrossfadeEnd } }
    if (!visible) return
    MiniPlayerTrackText(
        track = metadata,
        scroll = scroll,
        followScroll = true,
        scrollHome = { MiniPlayerGeometry.titleHome(flight.progress()) },
        modifier =
            Modifier
                .layout { measurable, _ ->
                    val mini = flight.miniText()
                    val width = mini.width.toInt().coerceAtLeast(1)
                    val placeable = measurable.measure(Constraints(minWidth = width, maxWidth = width))
                    layout(placeable.width, placeable.height) {
                        placeable.place(
                            mini.left.toInt(),
                            (mini.center.y - placeable.height / 2f).toInt(),
                        )
                    }
                }.graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0f)
                    alpha = 1f - flight.crossfade()
                    val slot = flight.slot() ?: return@graphicsLayer
                    val mini = flight.miniText()
                    val p = flight.progress()
                    val top = mini.center.y - size.height / 2f
                    translationX = (slot.left - mini.left) * p
                    translationY = (slot.top - top) * p
                    val scale = lerp(1f, flight.scale, p)
                    scaleX = scale
                    scaleY = scale
                },
    )
}

/**
 * The one cover on screen while the player is open: flies [from] the mini-player cookie
 * [to] its slot, morphing cookie → rounded square and un-spinning to upright. It keeps the
 * cookie's dimming at first and clears it on the way, and shows the mini-player's (already
 * cached) small cover until the large one is decoded, so it never blinks empty.
 */
@Composable
private fun FlyingCover(
    url: String?,
    from: () -> Rect,
    to: Rect,
    progress: () -> Float,
    startRotation: () -> Float,
    circularTarget: Boolean = false,
    fullBleed: Boolean,
    unifiedSurface: () -> Boolean,
    cropProgress: () -> Float,
    titleY: Float?,
    swipeOffset: () -> Float,
    lyrics: () -> Float,
    fadingUrl: String?,
    fadingAlpha: () -> Float,
    onCoverDrawn: (String?) -> Unit,
    video: ArtworkVideoStream?,
    canvas: CanvasArtwork?,
    canvasLayer: @Composable (canvas: CanvasArtwork, current: Boolean) -> Unit,
    contentLayer: GraphicsLayer,
    artworkLayers: Map<String, GraphicsLayer>,
    artworkLayerReady: Map<String, androidx.compose.runtime.MutableState<Boolean>> = emptyMap(),
    retainedArtworkUrls: List<String> = emptyList(),
    videoLayer: @Composable (video: ArtworkVideoStream, current: Boolean, pictureAspect: Float?) -> Unit,
    contentDescription: String,
    // Read while recording: the cover layers are recorded again while it changes (see timerBlurRadius).
    rerecord: () -> Float = { 0f },
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    // Remember each layer's video/canvas in SideEffect (retaining both current and fading URLs)
    // so the outgoing fading layer keeps its media through the entire crossfade without mutating
    // maps during composition.
    val savedVideos = remember { HashMap<String, ArtworkVideoStream>() }
    val savedCanvases = remember { HashMap<String, CanvasArtwork>() }
    SideEffect {
        if (url != null) {
            if (video != null) savedVideos[url] = video else savedVideos.remove(url)
            if (canvas != null) savedCanvases[url] = canvas else savedCanvases.remove(url)
        }
        val active = setOfNotNull(url, fadingUrl)
        savedVideos.keys.retainAll(active)
        savedCanvases.keys.retainAll(active)
    }
    val videoFor: (String) -> ArtworkVideoStream? = { layerUrl ->
        if (layerUrl == url) video else savedVideos[layerUrl]
    }
    val canvasFor: (String) -> CanvasArtwork? = { layerUrl ->
        if (layerUrl == url) canvas else savedCanvases[layerUrl]
    }
    val coverCorner = app.vibra.ui.theme.adaptiveRadius(CoverCorner)
    val cornerPx = if (fullBleed) 0f else with(density) { coverCorner.toPx() }
    val morph =
        remember(to.width, cornerPx) {
            val rounding = (cornerPx / to.width.coerceAtLeast(1f)).coerceIn(0f, 0.5f)
            Morph(
                MaterialShapes.Cookie12Sided,
                RoundedPolygon.rectangle(width = 1f, height = 1f, centerX = 0.5f, centerY = 0.5f, rounding = CornerRounding(rounding)),
            )
        }
    val finalShape =
        if (fullBleed) {
            RectangleShape
        } else {
            remember(coverCorner) { app.vibra.ui.theme.ContinuousRoundedCornerShape(coverCorner) }
        }
    val circularFlightRing =
        remember(cornerPx) {
            CircularCoverFlightRing(targetCornerPx = cornerPx)
        }
    val coverCrop = rememberCoverCrop(url)

    Box(
        modifier =
            modifier
                .clearAndSetSemantics {}
                .layout { measurable, _ ->
                    val rect = if (unifiedSurface()) to else lerp(from(), to, progress())
                    val placeable =
                        measurable.measure(
                            Constraints.fixed(rect.width.toInt().coerceAtLeast(1), rect.height.toInt().coerceAtLeast(1)),
                        )
                    layout(placeable.width, placeable.height) {
                        placeable.place(rect.left.toInt(), rect.top.toInt())
                    }
                }.graphicsLayer {
                    // Nel volo comune questa superficie resta ferma e alla misura canonica.
                    val p = if (unifiedSurface()) 1f else progress()
                    shape =
                        when {
                            p >= 0.999f -> finalShape
                            circularTarget -> circularFlightRing.next(p)
                            else -> {
                                // Solo il percorso di apertura precedente usa il suo arco breve.
                                val spun = startRotation() % 30f
                                val unspin = if (spun > 15f) spun - 30f else spun
                                LiquidMorphShape(morph, p, unspin * (1f - p))
                            }
                        }
                    clip = true
                    // Cover and backdrop are one page: it slides whole, at full opacity.
                    translationX = swipeOffset()
                    // Opening the lyrics, the cover stays put and blurs into its own backdrop
                    // (moving and fading it over the backdrop's copy looked like a ghost).
                    val l = lyrics()
                    renderEffect =
                        if (fullBleed && l > 0.01f) {
                            cachedClampedBlurEffect(l * LyricsCoverBlur.toPx())
                        } else {
                            null
                        }
                    alpha = if (fullBleed) 1f - ((l - 0.6f) / 0.4f).coerceIn(0f, 1f) else 1f - l
                    if (!fullBleed) shadowElevation = 18.dp.toPx() * p
                }.then(
                    // As the cover lands its top and bottom dissolve into the backdrop, which
                    // continues the cover (CoverExtension) — one image, not two.
                    // Skip the Offscreen DstIn wrapper when UnifiedCoverField owns rendering (unifiedSurface).
                    if (fullBleed && !unifiedSurface()) Modifier.coverEdgeFade(
                        edge = { 1f - progress() },
                        bottomScrim = {
                            val unified = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                                smoothstep((progress() - 0.85f) / 0.15f) else 0f
                            (coverCrop?.bottomScrim ?: 0f) * (1f - unified)
                        },
                        titleFraction = { titleY?.let { (it - to.top) / to.height } ?: 1.06f },
                        lightBottom = { coverCrop?.lightBottom == true },
                        bottomScrimColor = { lightScrimColor(coverCrop?.plainBottom) },
                    ) else Modifier,
                ),
    ) {
        // One keyed layer per cover (its image, and its video if any): after a track change the
        // previous layer keeps what it shows and stays on top (fully opaque until the new cover
        // is drawn), then dissolves with a light blur. Keys keep each layer's state when the
        // order changes. They are recorded into [contentLayer], which the live backdrop draws
        // again.
        val fadePaint = remember { Paint() }
        Box(
            Modifier
                .fillMaxSize()
                .drawWithContent {
                    // Coordinate canoniche durante tutto il volo: il campo non deve conservare
                    // la matrice della mini-copertina quando il layer diventa grande.
                    rerecord()
                    val drawnSize = size
                    val canonical = IntSize(to.width.roundToInt().coerceAtLeast(1), to.height.roundToInt().coerceAtLeast(1))
                    contentLayer.record(canonical) {
                        scale(canonical.width / drawnSize.width, canonical.height / drawnSize.height, Offset.Zero) {
                            this@drawWithContent.drawContent()
                        }
                    }
                    val unified = if (unifiedSurface()) 1f else if (fullBleed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) smoothstep((progress() - 0.85f) / 0.15f) else 0f
                    if (unified < 0.999f) {
                        if (unified > 0f) {
                            fadePaint.alpha = 1f - unified
                            drawContext.canvas.saveLayer(Rect(Offset.Zero, drawnSize), fadePaint)
                        }
                        scale(drawnSize.width / canonical.width, drawnSize.height / canonical.height, Offset.Zero) {
                            drawLayer(contentLayer)
                        }
                        if (unified > 0f) drawContext.canvas.restore()
                    }
                },
        ) {
            // A track without artwork (often a local file) shows the themed placeholder, not
            // an empty backdrop.
            val isFullRenderMode = app.vibra.ui.components.rememberVibraRenderMode() == app.vibra.ui.components.VibraRenderMode.FULL
            if (url == null) app.vibra.ui.components.ArtworkPlaceholder(VibraIcons.MusicNote)
            val renderUrls =
                remember(url, fadingUrl, retainedArtworkUrls) {
                    buildList {
                        url?.let { add(it) }
                        fadingUrl?.takeIf { it != url }?.let { add(it) }
                        retainedArtworkUrls.forEach { if (it !in this) add(it) }
                    }
                }
            renderUrls.forEach { layerUrl ->
                key(layerUrl) {
                    val sourceLayer = artworkLayers[layerUrl] ?: rememberGraphicsLayer()
                    val readyState = artworkLayerReady[layerUrl]
                    val isCurrent = layerUrl == url
                    val isFading = !isCurrent && layerUrl == fadingUrl
                    val isRetainedOnly = !isCurrent && !isFading
                    val layerCrop = rememberCoverCrop(layerUrl)
                    val zoom = remember(layerUrl, layerCrop) { cachedCoverZoom(layerUrl) }
                    var imageLoaded by remember { mutableStateOf(false) }
                    LaunchedEffect(imageLoaded, layerCrop, isCurrent) {
                        if (imageLoaded && layerCrop != null && isCurrent) onCoverDrawn(layerUrl)
                    }
                    Box(
                        Modifier
                            .fillMaxSize()
                            .then(
                                if (isFading) {
                                    Modifier.graphicsLayer {
                                        val a = fadingAlpha()
                                        alpha = a
                                        val radius = if (isFullRenderMode) (1f - a) * CrossfadeBlur.toPx() else 0f
                                        renderEffect = if (radius > 0.5f) cachedClampedBlurEffect(radius) else null
                                    }
                                } else {
                                    Modifier
                                },
                            ),
                    ) {
                        Box(Modifier.fillMaxSize().drawWithContent {
                            rerecord()
                            sourceLayer.record { this@drawWithContent.drawContent() }
                            if (!isRetainedOnly) {
                                drawLayer(sourceLayer)
                            }
                            if (readyState != null && !readyState.value && sourceLayer.size.width > 0 && sourceLayer.size.height > 0) {
                                readyState.value = true
                            }
                        }) {
                        VibraArtwork(
                            url = layerUrl,
                            shape = RectangleShape,
                            sizePx = PlayerArtworkPx,
                            placeholderSizePx = SmallArtworkPx,
                            entityKey = layerUrl,
                            contentDescription = if (isCurrent) contentDescription else null,
                            onLoaded = { imageLoaded = true },
                            modifier =
                                Modifier.fillMaxSize().graphicsLayer {
                                    // A letterboxed thumbnail is enlarged past its black bands, so
                                    // the sharp cover shows the same square as its backdrop.
                                    // Il mini-player usa la foto originale, comprese eventuali bande.
                                    val original = if (unifiedSurface()) cropProgress() else 0f
                                    scaleX = lerp(zoom.scale, 1f, original)
                                    scaleY = scaleX
                                    translationX = zoom.shiftX * size.width * (1f - original)
                                    translationY = zoom.shiftY * size.height * (1f - original)
                                },
                        )
                        if (!isRetainedOnly) {
                            canvasFor(layerUrl)?.let { layerCanvas -> key(layerCanvas.mediaId) { canvasLayer(layerCanvas, isCurrent) } }
                            videoFor(layerUrl)?.let { layerVideo -> key(layerVideo.mediaId) { videoLayer(layerVideo, isCurrent, cachedCoverCrop(layerUrl)?.contentAspectRatio) } }
                        }
                        }
                    }
                }
            }
        }
        // The mini-player dims its cookie under the play glyph; clear that on the way up.
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind { drawRect(Color.Black, alpha = if (unifiedSurface()) 0f else CookieDim * (1f - progress()).coerceIn(0f, 1f)) },
        )
    }
}

/** Top bar, cover slot, title, live lyrics preview, progress, and 5-button transport deck. */
@Composable
private fun PlayerContent(
    connection: PlaybackFacade,
    nowPlaying: NowPlaying,
    metadata: MediaMetadata,
    navController: NavController,
    sheet: LiquidSheetState,
    queueSheet: LiquidSheetState,
    landscape: Boolean,
    expandedMotionMedia: Boolean,
    onShowLyrics: () -> Unit,
    onCoverSlot: (LayoutCoordinates) -> Unit,
    onVideoSlot: (LayoutCoordinates) -> Unit,
    onTitleSlot: (LayoutCoordinates) -> Unit,
    titleFlight: TitleFlight,
    titleScroll: MarqueeScroll,
    coverGesture: Modifier,
    lyricsProgress: () -> Float,
    queueProgress: () -> Float,
    overlayMode: () -> Float,
    autoDjController: AutoDjVisualController,
    autoDjAccentBrushProvider: (() -> Brush?)? = null,
    containerBounds: () -> Rect,
    viewportHeightPx: Float,
    onSkipPrevious: () -> Unit,
    onSkipNext: () -> Unit,
    backdropColor: Color,
) {
    val density = LocalDensity.current

    val riseModifier =
        Modifier.graphicsLayer {
            val pose =
                PlayerTransitionMath.controlsPose(
                    progress = sheet.progress,
                    containerBottomPx = containerBounds().bottom,
                    viewportHeightPx = viewportHeightPx,
                )
            transformOrigin = TransformOrigin(0.5f, 1f)
            alpha = pose.alpha
            scaleX = pose.scale
            scaleY = pose.scale
            translationY = pose.translationYPx
            // In Lyrics and Queue, the shared SeekBar + 5-button Transport Deck glides down to rest
            // cleanly above the navigation bar as the bottom row sinks away.
            if (!landscape) translationY += overlayMode() * ControlsSink.toPx()
        }

    val layoutDirection = LocalLayoutDirection.current
    val motionAllowed = ambientMotionAllowed
    val title: @Composable () -> Unit = {
        val statusTopPx = rememberStableStatusBarTopPx().toFloat()
        val baseTitleModifier =
            Modifier
                .onPlaced(onTitleSlot)
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0f)
                    val slot = titleFlight.slot()
                    val l = lyricsProgress().coerceIn(0f, 1f)
                    val q = queueProgress().coerceIn(0f, 1f)
                    if (slot == null) {
                        alpha = if (landscape || titleFlight.progress() >= 0.99f) 1f else 0f
                        translationX = 0f
                        translationY = 0f
                        scaleX = 1f
                        scaleY = 1f
                        return@graphicsLayer
                    }
                    val rest = 1f - titleFlight.progress()
                    val mini = titleFlight.miniText()
                    val miniTop = mini.center.y - size.height / titleFlight.scale / 2f
                    var tx = (mini.left - slot.left) * rest
                    var ty = (miniTop - slot.top) * rest
                    var sc = lerp(1f / titleFlight.scale, 1f, titleFlight.progress())
                    var a = titleFlight.crossfade()

                    if (!landscape && l > 0.001f) {
                        // Lyrics opening: title rises & fades strictly BEFORE TopBar title enters
                        // (zero simultaneous double-title collision, see LyricsTitleTransitionMath).
                        val eased = smootherstep(l)
                        val targetY = statusTopPx + 22.dp.toPx()
                        val targetX = (slot.width * 0.30f).coerceAtLeast(64.dp.toPx())
                        tx += targetX * eased
                        ty += (targetY - slot.top) * eased
                        sc *= lerp(1f, 0.56f, eased)
                        a *= LyricsTitleTransitionMath.flyingTitleAlpha(l)
                    } else if (!landscape && q > 0.001f) {
                        // Queue opening: title glides smoothly into the "Now playing" card title slot
                        // and finishes fading strictly before QueueTransitionMath.OPEN_REVEAL_START (0.78f).
                        val eased = smootherstep(q)
                        val targetY = statusTopPx + 126.dp.toPx()
                        val targetX = 70.dp.toPx()
                        tx += targetX * eased
                        ty += (targetY - slot.top) * eased
                        sc *= lerp(1f, 0.52f, eased)
                        a *= QueueTransitionMath.flyingPlayerTitleAlpha(q)
                    }

                    alpha = a
                    translationX = tx
                    translationY = ty
                    scaleX = sc
                    scaleY = sc
                }
        val renderedDj = autoDjController.renderedTransition
        if (renderedDj != null && !landscape) {
            val outTitle = renderedDj.outgoingTitle.ifBlank { metadata.title }
            val outArtists = renderedDj.outgoingArtists.ifEmpty { metadata.artists }
            val inTitle = renderedDj.incomingTitle.ifBlank { metadata.title }
            val inArtists = renderedDj.incomingArtists.ifEmpty { metadata.artists }
            val incomingInteractive = metadata.id == renderedDj.incomingMediaId
            val sameTitle = outTitle == inTitle
            val sameArtists =
                outArtists.size == inArtists.size &&
                    outArtists.indices.all { i -> outArtists[i].name == inArtists[i].name }
            val rtlSign = if (layoutDirection == LayoutDirection.Rtl) -1f else 1f

            if (sameTitle && sameArtists) {
                PlayerTitleBlock(
                    title = metadata.title,
                    artists = metadata.artists,
                    navController = navController,
                    sheet = sheet,
                    metadata = metadata,
                    connection = connection,
                    titleScroll = titleScroll,
                    isPodcast = metadata.isPodcast,
                    modifier = baseTitleModifier,
                )
            } else {
                // Option A: Deck-synced horizontal masked glide with staggered Title -> Artist handoff.
                // Clipped cleanly to slot bounds so ±22 dp horizontal motion never bleeds into margins,
                // and skips artist animation when both consecutive tracks share the exact same artist(s).
                Box(modifier = baseTitleModifier.fillMaxWidth().clipToBounds()) {
                    PlayerTitleBlock(
                        title = outTitle,
                        artists = outArtists,
                        navController = navController,
                        sheet = sheet,
                        metadata = metadata.takeIf { !incomingInteractive },
                        connection = connection.takeIf { !incomingInteractive },
                        titleScroll = if (!incomingInteractive) titleScroll else null,
                        interactive = !incomingInteractive,
                        modifier = Modifier.zIndex(if (incomingInteractive) 0f else 1f),
                        titleModifier =
                            Modifier.graphicsLayer {
                                if (sameTitle) {
                                    alpha = if (incomingInteractive) 0f else 1f
                                    return@graphicsLayer
                                }
                                val line =
                                    autoDjController
                                        .sampleFrame(
                                            durationMs = renderedDj.durationMs,
                                            floatAmpFraction = 0f,
                                        ).outgoingTitle.title
                                transformOrigin = TransformOrigin(if (rtlSign > 0f) 0f else 1f, 0.5f)
                                alpha = line.alpha
                                translationX = if (motionAllowed) line.translationXDp.dp.toPx() * rtlSign else 0f
                                val scLine = if (motionAllowed) line.scale else 1f
                                scaleX = scLine
                                scaleY = scLine
                            },
                        artistModifier =
                            Modifier.graphicsLayer {
                                if (sameArtists) {
                                    alpha = if (incomingInteractive) 0f else 1f
                                    return@graphicsLayer
                                }
                                val line =
                                    autoDjController
                                        .sampleFrame(
                                            durationMs = renderedDj.durationMs,
                                            floatAmpFraction = 0f,
                                        ).outgoingTitle.artist
                                transformOrigin = TransformOrigin(if (rtlSign > 0f) 0f else 1f, 0.5f)
                                alpha = line.alpha
                                translationX = if (motionAllowed) line.translationXDp.dp.toPx() * rtlSign else 0f
                                val scLine = if (motionAllowed) line.scale else 1f
                                scaleX = scLine
                                scaleY = scLine
                            },
                    )
                    PlayerTitleBlock(
                        title = inTitle,
                        artists = inArtists,
                        navController = navController,
                        sheet = sheet,
                        metadata = metadata.takeIf { incomingInteractive },
                        connection = connection.takeIf { incomingInteractive },
                        titleScroll = if (incomingInteractive) titleScroll else null,
                        interactive = incomingInteractive,
                        modifier = Modifier.zIndex(if (incomingInteractive) 1f else 0f),
                        titleModifier =
                            Modifier.graphicsLayer {
                                if (sameTitle) {
                                    alpha = if (incomingInteractive) 1f else 0f
                                    return@graphicsLayer
                                }
                                val line =
                                    autoDjController
                                        .sampleFrame(
                                            durationMs = renderedDj.durationMs,
                                            floatAmpFraction = 0f,
                                        ).incomingTitle.title
                                transformOrigin = TransformOrigin(if (rtlSign > 0f) 0f else 1f, 0.5f)
                                alpha = line.alpha
                                translationX = if (motionAllowed) line.translationXDp.dp.toPx() * rtlSign else 0f
                                val scLine = if (motionAllowed) line.scale else 1f
                                scaleX = scLine
                                scaleY = scLine
                            },
                        artistModifier =
                            Modifier.graphicsLayer {
                                if (sameArtists) {
                                    alpha = if (incomingInteractive) 1f else 0f
                                    return@graphicsLayer
                                }
                                val line =
                                    autoDjController
                                        .sampleFrame(
                                            durationMs = renderedDj.durationMs,
                                            floatAmpFraction = 0f,
                                        ).incomingTitle.artist
                                transformOrigin = TransformOrigin(if (rtlSign > 0f) 0f else 1f, 0.5f)
                                alpha = line.alpha
                                translationX = if (motionAllowed) line.translationXDp.dp.toPx() * rtlSign else 0f
                                val scLine = if (motionAllowed) line.scale else 1f
                                scaleX = scLine
                                scaleY = scLine
                            },
                    )
                }
            }
        } else {
            PlayerTitleBlock(
                title = metadata.title,
                artists = metadata.artists,
                navController = navController,
                sheet = sheet,
                metadata = metadata,
                connection = connection,
                titleScroll = titleScroll,
                isPodcast = metadata.isPodcast,
                modifier = baseTitleModifier,
            )
        }
    }
    val showLyricsPreview by app.vibra.domain.settings.rememberVibraSetting(
        moe.rukamori.archivetune.constants.ShowLyricsKey,
        defaultValue = true,
    )
    val lyricsPreview: @Composable () -> Unit = {
        if (showLyricsPreview) {
            val lyricsDriftPx = with(density) { 36.dp.toPx() }
            LiveLyricsPreviewRow(
                metadata = metadata,
                connection = connection,
                active = { sheet.isOpenOrOpening && overlayMode() < 0.05f },
                onClick = onShowLyrics,
                topSpacing = if (landscape) 4.dp else 6.dp,
                modifier =
                    Modifier.graphicsLayer {
                        val l = lyricsProgress().coerceIn(0f, 1f)
                        val q = queueProgress().coerceIn(0f, 1f)
                        // In landscape the parent column already applies riseModifier (avoid double transform).
                        val sheetPose =
                            if (landscape) {
                                PlayerChromePose(alpha = 1f, translationYPx = 0f, scale = 1f)
                            } else {
                                PlayerTransitionMath.lyricsPreviewPose(sheet.progress, lyricsDriftPx)
                            }
                        transformOrigin = TransformOrigin(0f, 0.5f)
                        if (l > 0.001f) {
                            // Lyrics opening: the inline preview bar expands & rises into the active verse.
                            val eased = smootherstep(l)
                            val sc = lerp(1f, 1.32f, eased) * sheetPose.scale
                            scaleX = sc
                            scaleY = sc
                            translationY = -eased * 136.dp.toPx() + sheetPose.translationYPx
                            alpha = sheetPose.alpha * (1f - smootherstep(((l - 0.14f) / 0.36f).coerceIn(0f, 1f)))
                        } else {
                            scaleX = sheetPose.scale
                            scaleY = sheetPose.scale
                            alpha = sheetPose.alpha * (1f - q * 2.2f).coerceIn(0f, 1f)
                            translationY = -q * 24.dp.toPx() + sheetPose.translationYPx
                        }
                    },
            )
        }
    }
    val controls: @Composable ColumnScope.() -> Unit = {
        PlayerControls(
            connection = connection,
            nowPlaying = nowPlaying,
            metadata = metadata,
            compact = landscape,
            shown = { sheet.isOpenOrOpening },
            autoDjAccentBrushProvider = autoDjAccentBrushProvider,
            onSkipPrevious = onSkipPrevious,
            onSkipNext = onSkipNext,
            backdropColor = backdropColor,
        )
    }

    val controlsPaddingH = app.vibra.ui.tuner.PlayerUiTunerBridge.effectiveControlsPaddingH(VibraDimens.Gutter)

    if (landscape) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .stableStatusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = controlsPaddingH),
        ) {
            Spacer(Modifier.height(PlayerTopBarTotalHeight))
            Row(
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(
                    Modifier
                        .aspectRatio(1f)
                        .onPlaced(onCoverSlot)
                        .fillMaxHeight(0.9f)
                        .then(coverGesture),
                )
                Spacer(Modifier.width(28.dp))
                Column(
                    modifier =
                        riseModifier
                            .weight(1f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.Center,
                ) {
                    title()
                    lyricsPreview()
                    controls()
                    Spacer(Modifier.height(12.dp))
                    PlayerBottomRow(
                        nowPlaying = nowPlaying,
                        connection = connection,
                        queueSheet = queueSheet,
                        onOpenQueue = queueSheet::expand,
                    )
                }
            }
        }
    } else {
        // Full-bleed cover/video slot starting at y = 0 (very top of the screen, no top gap).
        // Standard covers stay 1:1 square; videos and the horizontal-swipe hit zone both extend
        // to a few dp below the title's midpoint in the same layout pass so coverSlot is exact
        // on Frame 0 while swipe-to-skip stays easy to reach for every track.
        val titleStyle =
            app.vibra.ui.theme.VibraDynamicType.scaled(
                VibraTextStyles.PlayerTitle,
                density.fontScale,
            )
        val titleLineHeightPx = with(density) { titleStyle.lineHeight.toPx() }
        val videoBelowTitleMidPx = with(density) { VideoBottomBelowTitleMid.toPx() }
        Layout(
            modifier = Modifier.fillMaxSize(),
            content = {
                Spacer(Modifier.onPlaced(onCoverSlot))
                Spacer(coverGesture.onPlaced(onVideoSlot))
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = controlsPaddingH),
                ) {
                    title()
                    lyricsPreview()
                    Column(modifier = riseModifier) { controls() }
                    // Room for the bottom row (54 dp pill + 36 dp vertical margins).
                    Spacer(Modifier.height(90.dp))
                }
            },
        ) { measurables, constraints ->
            val bottomPlaceable =
                measurables[2].measure(
                    constraints.copy(
                        minWidth = constraints.maxWidth,
                        minHeight = 0,
                    ),
                )
            val coverHeightPx =
                portraitCoverSlotHeightPx(
                    containerWidthPx = constraints.maxWidth,
                    containerHeightPx = constraints.maxHeight,
                    bottomColumnHeightPx = bottomPlaceable.height,
                    titleLineHeightPx = titleLineHeightPx,
                    videoBelowTitleMidPx = videoBelowTitleMidPx,
                    expandedMotionMedia = expandedMotionMedia,
                )
            val swipeZoneHeightPx =
                portraitVideoSlotHeightPx(
                    containerHeightPx = constraints.maxHeight,
                    bottomColumnHeightPx = bottomPlaceable.height,
                    titleLineHeightPx = titleLineHeightPx,
                    belowTitleMidPx = videoBelowTitleMidPx,
                )
            val coverWidthPx = constraints.maxWidth.coerceAtLeast(1)
            val coverPlaceable =
                measurables[0].measure(
                    Constraints.fixed(
                        width = coverWidthPx,
                        height = coverHeightPx,
                    ),
                )
            val swipeZonePlaceable =
                measurables[1].measure(
                    Constraints.fixed(
                        width = coverWidthPx,
                        height = swipeZoneHeightPx,
                    ),
                )
            layout(constraints.maxWidth, constraints.maxHeight) {
                coverPlaceable.placeRelative(0, 0)
                swipeZonePlaceable.placeRelative(0, 0)
                bottomPlaceable.placeRelative(0, (constraints.maxHeight - bottomPlaceable.height).coerceAtLeast(0))
            }
        }
    }
}

/**
 * Swipe the cover sideways to change track: it follows the finger, and past a third of
 * its width (or with a fling) promotes directly into [PlayerSkipTransitionController] with the
 * finger's current progress & velocity — sharing the exact same stack and spring as Next/Previous
 * buttons and allowing consecutive overlapping swipes with zero input lockout.
 */
@Composable
private fun rememberCoverSwipeGesture(
    controller: PlayerSkipTransitionController,
    nowPlaying: NowPlaying,
    connection: PlaybackFacade,
    crossfade: CoverCrossfade,
    viewportHeightPx: Float,
    gestureTopPx: () -> Float,
    reducedMotion: Boolean,
    onCommitSwipe: (
        forward: Boolean,
        initialProgress: Float,
        normalizedVelocity: Float,
        touchYFraction: Float,
        initialBulgeNorm: Float,
    ) -> Unit,
): Modifier {
    val haptics = rememberVibraHaptics()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dragBulgeRefPx = ElasticSeamTokens.DRAG_BULGE_REF_DP * density.density
    val canNext by rememberUpdatedState(nowPlaying.canSkipNext)
    val canPrevious by rememberUpdatedState(nowPlaying.canSkipPrevious)
    val latestViewportHeightPx by rememberUpdatedState(viewportHeightPx)
    val latestGestureTopPx by rememberUpdatedState(gestureTopPx)
    val latestReducedMotion by rememberUpdatedState(reducedMotion)
    val latestOnCommitSwipe by rememberUpdatedState(onCommitSwipe)
    return Modifier.pointerInput(connection, dragBulgeRefPx) {
        val tracker = VelocityTracker()
        var crossed = false
        var activeDrag = false
        fun toTouchYFraction(localY: Float): Float {
            val h = latestViewportHeightPx.coerceAtLeast(1f)
            return ((latestGestureTopPx() + localY) / h).coerceIn(0f, 1f)
        }
        detectOwnedHorizontalDragGestures(
            onDragStart = { startPos ->
                activeDrag = controller.startDrag(touchYFraction = toTouchYFraction(startPos.y))
                if (activeDrag) {
                    crossfade.cancelActiveTransition()
                    tracker.resetTracking()
                    crossed = false
                }
            },
            onDragEnd = {
                if (!activeDrag) return@detectOwnedHorizontalDragGestures
                activeDrag = false
                val width = size.width.toFloat().coerceAtLeast(1f)
                val velocity = tracker.calculateVelocity().x
                val offset = controller.dragOffsetPx
                val forward = offset < 0f
                val allowed = if (forward) canNext else canPrevious
                val committed =
                    SkipTransitionStackMath.shouldCommitSwipe(
                        offsetPx = offset,
                        velocityPxPerSec = velocity,
                        viewportWidthPx = width,
                        crossedThreshold = crossed,
                        allowed = allowed,
                        flingVelocityThreshold = SwipeFlingVelocity,
                    )
                if (!committed) {
                    controller.settleDragToRest(
                        scope = scope,
                        spec = VibraMotion.skipDragCancelSpec(reducedMotion = latestReducedMotion),
                        initialVelocity = velocity,
                        reducedMotion = latestReducedMotion,
                    )
                } else {
                    haptics.gestureEnd()
                    val startProgress = (abs(offset) / width).coerceIn(0f, 1f)
                    val velocityInSkipDirection = if (forward) -velocity else velocity
                    val normalizedVelocity = (velocityInSkipDirection / width).coerceAtLeast(0f)
                    latestOnCommitSwipe(
                        forward,
                        startProgress,
                        normalizedVelocity,
                        controller.dragTouchYFraction,
                        controller.dragBulgeNorm,
                    )
                }
            },
            onDragCancel = {
                if (!activeDrag) return@detectOwnedHorizontalDragGestures
                activeDrag = false
                controller.settleDragToRest(
                    scope = scope,
                    spec = VibraMotion.skipDragCancelSpec(reducedMotion = latestReducedMotion),
                    reducedMotion = latestReducedMotion,
                )
            },
        ) { change, dragAmount ->
            if (!activeDrag) return@detectOwnedHorizontalDragGestures
            change.consume()
            tracker.addPosition(change.uptimeMillis, change.position)
            val forward = controller.dragOffsetPx + dragAmount < 0f
            val resistance = if (if (forward) canNext else canPrevious) 1f else 0.25f
            val next = controller.dragOffsetPx + dragAmount * resistance
            val beyond = abs(next) > size.width * SwipeCommitFraction && resistance == 1f
            if (beyond != crossed) {
                crossed = beyond
                if (beyond) haptics.threshold()
            }
            val yFrac = toTouchYFraction(change.position.y)
            val bulgeNorm =
                if (resistance == 1f) {
                    SkipTransitionStackMath.rubberBandBulgeNorm(
                        rawDeltaPx = next,
                        referenceSpanPx = dragBulgeRefPx,
                    )
                } else {
                    0f
                }
            controller.dragTo(
                value = next,
                touchYFraction = yFrac,
                bulgeNorm = bulgeNorm,
            )
        }
    }
}

/**
 * Shared layer-phase wrapper applying any [SkipPagePose] (translation, scale, pivot, alpha, clip,
 * optional clamped global blur, optional API 33+ curved seam AGSL shader, and dim scrim)
 * identically to stacked outgoing pages, the current page, and live swipe previews.
 */
@Composable
private fun SkipTransitionPageBox(
    poseProvider: () -> SkipPagePose,
    modifier: Modifier = Modifier,
    hasDimScrim: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val seamHolder = remember { SkipSeamRenderEffectHolder() }
    androidx.compose.runtime.DisposableEffect(seamHolder) {
        onDispose { seamHolder.recycle() }
    }
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .graphicsLayer {
                    val pose = poseProvider()
                    translationX = pose.containerTranslationX
                    translationY = pose.containerTranslationY
                    alpha = pose.alpha
                    clip = pose.clipContainer
                    val seam = pose.seamEffect
                    renderEffect =
                        if (seam != null) {
                            seamHolder.buildEffect(seam, size.width, size.height)
                        } else {
                            null
                        }
                },
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val pose = poseProvider()
                        translationX = pose.contentTranslationX
                        if (pose.contentScaleX != 1f || pose.contentScaleY != 1f) {
                            transformOrigin = TransformOrigin(pose.pivotX, pose.pivotY)
                            scaleX = pose.contentScaleX
                            scaleY = pose.contentScaleY
                        } else {
                            scaleX = 1f
                            scaleY = 1f
                        }
                        renderEffect =
                            if (pose.contentBlurRadiusPx > 0.5f) {
                                cachedClampedBlurEffect(pose.contentBlurRadiusPx)
                            } else {
                                null
                            }
                    },
            content = content,
        )
        if (hasDimScrim) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .clearAndSetSemantics {}
                        .drawBehind {
                            val dim = poseProvider().dimAlpha
                            if (dim > 0.001f) drawRect(Color.Black, alpha = dim)
                        },
            )
        }
    }
}

/** Shared cover + backdrop content for any stacked outgoing or swipe-preview page. */
@Composable
private fun SkipTransitionPageContent(
    url: String?,
    backdropBaker: BackdropBaker,
    backdropVisibility: () -> Float,
    overlayMode: () -> Float,
    coverSlot: Rect?,
    titleTop: Float?,
    artworkLayer: GraphicsLayer?,
    ready: () -> Boolean,
    timerBlurRadius: () -> Float,
) {
    CoverExtension(
        url = url,
        baker = backdropBaker,
        visibility = backdropVisibility,
        dissolve = { false },
        overlay = overlayMode,
    )
    if (url == null) {
        coverSlot?.let { slot ->
            NoArtworkMark(slot = slot, visibility = backdropVisibility, offsetX = { 0f })
        }
    } else if (coverSlot != null) {
        if (artworkLayer != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            key(url) {
                UnifiedCoverField(
                    content = artworkLayer,
                    slot = coverSlot,
                    titleY = titleTop ?: (coverSlot.bottom + coverSlot.height * 0.06f),
                    crop = rememberCoverCrop(url),
                    visibility = { 1f - overlayMode() },
                    blurRadius = timerBlurRadius,
                    ready = ready,
                )
            }
        } else {
            NeighbourCover(
                url = url,
                slot = coverSlot,
                offsetX = { 0f },
                titleY = titleTop,
            )
        }
    }
}

/** A large note centred in the cover's slot, in the player's text colour (no box around it). */
@Composable
private fun NoArtworkMark(
    slot: Rect,
    visibility: () -> Float,
    offsetX: () -> Float,
) {
    val density = LocalDensity.current
    val palette = LocalPlayerPalette.current
    Box(
        Modifier
            .offset { IntOffset(slot.left.roundToInt(), slot.top.roundToInt()) }
            .size(with(density) { slot.width.toDp() }, with(density) { slot.height.toDp() })
            .graphicsLayer {
                translationX = offsetX()
                alpha = visibility()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(VibraIcons.MusicNote),
            contentDescription = null,
            tint = palette.onBackdrop.copy(alpha = 0.55f),
            modifier = Modifier.fillMaxSize(0.36f),
        )
    }
}

/** Title and artists; the title block the mini-player text flies into. */
@Composable
private fun PlayerTitleBlock(
    title: String,
    artists: List<MediaMetadata.Artist>,
    navController: NavController,
    sheet: LiquidSheetState,
    modifier: Modifier = Modifier,
    metadata: MediaMetadata? = null,
    connection: PlaybackFacade? = null,
    titleScroll: MarqueeScroll? = null,
    isPodcast: Boolean = false,
    interactive: Boolean = true,
    titleModifier: Modifier = Modifier,
    artistModifier: Modifier = Modifier,
) {
    val palette = LocalPlayerPalette.current
    Column(modifier = modifier.fillMaxWidth()) {
        VibraMarquee(
            text = title,
            style = app.vibra.ui.theme.VibraDynamicType.scaled(VibraTextStyles.PlayerTitle, LocalDensity.current.fontScale),
            color = palette.onBackdrop,
            modifier = titleModifier.fillMaxWidth(),
            scroll = titleScroll,
            // Closing, it is drawn back to its start before it cross-fades into the mini-player
            // text, which rests there.
            paused = { !sheet.isExpanded },
            home = { ((1f - sheet.progress) / (1f - TitleCrossfadeEnd)).coerceIn(0f, 1f) },
        )
        ResolvedPlayerArtists(
            artists = artists,
            metadata = metadata,
            connection = connection,
            sheet = sheet,
            interactive = interactive,
            modifier = artistModifier,
            onArtist = { id ->
                sheet.collapse()
                if (isPodcast && id.startsWith("MPSP")) {
                    navController.navigate("podcast/${Uri.encode(id)}")
                } else {
                    navController.navigateToArtist(id)
                }
            },
        )
    }
}

/**
 * Isolated leaf composable so DB/remote artist ID enrichment recomposes only the artist line
 * (zero recompositions on [PlayerTitleBlock], [VibraMarquee], or [PlayerContent]).
 */
@Composable
private fun ResolvedPlayerArtists(
    artists: List<MediaMetadata.Artist>,
    metadata: MediaMetadata?,
    connection: PlaybackFacade?,
    sheet: LiquidSheetState,
    onArtist: (String) -> Unit,
    modifier: Modifier = Modifier,
    interactive: Boolean = true,
) {
    val resolvedArtists =
        if (metadata != null && connection != null) {
            val libraryFallback by
                remember(connection, metadata.id) {
                    connection.currentSong
                        .map { song ->
                            if (song?.song?.id != metadata.id) {
                                null
                            } else {
                                val mapped =
                                    song.artists.map { artist ->
                                        MediaMetadata.Artist(
                                            id = artist.id.takeIf { it.isNotBlank() },
                                            name = artist.name,
                                            thumbnailUrl = artist.thumbnailUrl,
                                        )
                                    }
                                val albumId =
                                    song.album?.id?.takeIf { it.isNotBlank() }
                                        ?: song.song.albumId?.takeIf { it.isNotBlank() }
                                Triple(mapped, albumId, song.song.isLocal)
                            }
                        }.distinctUntilChanged()
                }.collectAsStateWithLifecycle(initialValue = null)

            val libraryArtists = libraryFallback?.first.orEmpty()
            val libraryAlbumId = libraryFallback?.second
            val isLocalMedia = libraryFallback?.third == true || metadata.id.isLocalMediaId()

            var fetchedArtists by remember(metadata.id) { mutableStateOf<List<MediaMetadata.Artist>?>(null) }
            val localResolved =
                remember(metadata, artists, libraryArtists, libraryAlbumId) {
                    resolvePlayerArtists(
                        metadata = metadata,
                        artists = artists,
                        libraryArtists = libraryArtists,
                        fetchedArtists = emptyList(),
                        libraryAlbumId = libraryAlbumId,
                    )
                }
            val needsRemote =
                remember(metadata, localResolved, isLocalMedia) {
                    needsRemoteArtistResolution(
                        metadata = metadata,
                        resolvedArtists = localResolved,
                        isLocalMedia = isLocalMedia,
                    )
                }
            LaunchedEffect(metadata.id, needsRemote, sheet.isOpenOrOpening) {
                if (!sheet.isOpenOrOpening || !needsRemote || fetchedArtists != null) return@LaunchedEffect
                val resolved =
                    withContext(Dispatchers.IO) {
                        YouTube
                            .queue(listOf(metadata.id))
                            .getOrNull()
                            ?.firstOrNull()
                            ?.toMediaMetadata()
                            ?.artists
                    }
                fetchedArtists = resolved.orEmpty()
            }
            remember(metadata, artists, libraryArtists, fetchedArtists, libraryAlbumId) {
                resolvePlayerArtists(
                    metadata = metadata,
                    artists = artists,
                    libraryArtists = libraryArtists,
                    fetchedArtists = fetchedArtists.orEmpty(),
                    libraryAlbumId = libraryAlbumId,
                )
            }
        } else {
            artists
        }

    PlayerArtists(
        artists = resolvedArtists,
        onArtist = onArtist,
        modifier = modifier,
        interactive = interactive,
    )
}

internal fun resolvePlayerArtists(
    metadata: MediaMetadata,
    artists: List<MediaMetadata.Artist> = metadata.artists,
    libraryArtists: List<MediaMetadata.Artist>,
    fetchedArtists: List<MediaMetadata.Artist>,
    libraryAlbumId: String? = null,
): List<MediaMetadata.Artist> {
    val base =
        resolvePodcastArtists(
            isPodcast = metadata.isPodcast,
            artists = artists,
            fallbackShowName = metadata.album?.title ?: metadata.albumArtist,
            fallbackShowId =
                metadata.album?.id?.takeIf { it.isNotBlank() }
                    ?: libraryAlbumId?.takeIf { it.isNotBlank() },
        )
    if (metadata.isPodcast) return base

    val validLibrary = libraryArtists.filter { !it.id.isNullOrBlank() && it.name.isNotBlank() }
    val validFetched = fetchedArtists.filter { !it.id.isNullOrBlank() && it.name.isNotBlank() }

    if (base.isEmpty()) {
        return validLibrary.ifEmpty { validFetched }
    }
    if (base.all { !it.id.isNullOrBlank() }) {
        return base
    }
    if (base.none { !it.id.isNullOrBlank() }) {
        return when {
            validLibrary.isNotEmpty() -> validLibrary
            validFetched.isNotEmpty() -> validFetched
            else -> base
        }
    }

    val fallbackIdByName = HashMap<String, String>(validLibrary.size + validFetched.size)
    validFetched.forEach { artist ->
        val id = artist.id ?: return@forEach
        fallbackIdByName.putIfAbsent(artist.name.trim().lowercase(Locale.ROOT), id)
    }
    validLibrary.forEach { artist ->
        val id = artist.id ?: return@forEach
        fallbackIdByName[artist.name.trim().lowercase(Locale.ROOT)] = id
    }
    return base.map { artist ->
        if (!artist.id.isNullOrBlank()) {
            artist
        } else {
            val resolvedId = fallbackIdByName[artist.name.trim().lowercase(Locale.ROOT)]
            if (resolvedId != null) artist.copy(id = resolvedId) else artist
        }
    }
}

internal fun needsRemoteArtistResolution(
    metadata: MediaMetadata,
    resolvedArtists: List<MediaMetadata.Artist>,
    isLocalMedia: Boolean,
): Boolean {
    if (
        isLocalMedia ||
        metadata.isPodcast ||
        metadata.id.isBlank() ||
        metadata.id.isHybridTrackId() ||
        metadata.id.startsWith(ExternalAwareMediaSourceFactory.EXT_PREFIX)
    ) {
        return false
    }
    return resolvedArtists.isEmpty() || resolvedArtists.any { it.id.isNullOrBlank() }
}

/** Artists as separate links: each name opens its own page, not always the first one. */
@Composable
private fun PlayerArtists(
    artists: List<MediaMetadata.Artist>,
    onArtist: (String) -> Unit,
    modifier: Modifier = Modifier,
    interactive: Boolean = true,
) {
    val haptics = rememberVibraHaptics()
    val currentHaptics by rememberUpdatedState(haptics)
    val currentOnArtist by rememberUpdatedState(onArtist)
    // A file without artist tags still gets its line, so the title never stands alone.
    val unknownArtist = stringResource(R.string.unknown_artist)
    val palette = LocalPlayerPalette.current
    val linkStyles =
        remember(palette.onBackdropMuted, palette.onBackdrop) {
            TextLinkStyles(
                style = SpanStyle(color = palette.onBackdropMuted, textDecoration = TextDecoration.None),
                pressedStyle = SpanStyle(color = palette.onBackdrop, textDecoration = TextDecoration.None),
            )
        }
    val text =
        remember(artists, unknownArtist, interactive, linkStyles) {
            buildAnnotatedString {
                if (artists.none { it.name.isNotBlank() }) append(unknownArtist)
                artists.forEachIndexed { index, artist ->
                    if (index > 0) append(", ")
                    val id = artist.id?.takeIf { it.isNotBlank() }
                    if (id == null || !interactive) {
                        append(artist.name)
                    } else {
                        withLink(
                            LinkAnnotation.Clickable(tag = id, styles = linkStyles) {
                                currentHaptics.press()
                                currentOnArtist(id)
                            },
                        ) { append(artist.name) }
                    }
                }
            }
        }
    Text(
        text = text,
        style = app.vibra.ui.theme.VibraDynamicType.scaled(VibraTextStyles.PlayerArtist, LocalDensity.current.fontScale),
        color = palette.onBackdropMuted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

/** Isolated progress bar + time labels so 250 ms position ticks never recompose [PlayerControls]. */
@Composable
private fun PlayerProgressSection(
    connection: PlaybackFacade,
    isPlaying: Boolean,
    mediaId: String?,
    fillColor: Color,
    backdropColor: Color,
    fillBrushProvider: (() -> Brush?)? = null,
    shown: () -> Boolean,
) {
    val playerStyle = LocalPlayerStyleSpec.current
    val palette = LocalPlayerPalette.current
    val isWavy = playerStyle.seekBarStyle == PlayerSeekBarStyle.WAVY_VIBRA
    val isAppleLine = playerStyle.seekBarStyle == PlayerSeekBarStyle.APPLE_LINE
    val fixedAccent = playerStyle.fixedAccentColorArgb?.let { Color(it) }
    val resolvedFillColor =
        remember(fixedAccent, backdropColor, isAppleLine, palette.onBackdrop, fillColor) {
            when {
                fixedAccent != null -> resolvePlainGlyphAccentTint(fixedAccent, backdropColor)
                isAppleLine -> palette.onBackdrop
                else -> fillColor
            }
        }
    val position = rememberPlaybackPosition(connection, isPlaying, mediaId, active = { shown() && !connection.isDisposed })
    var scrubFraction by remember { mutableStateOf<Float?>(null) }

    VibraSeekBar(
        fraction = { scrubFraction ?: position.progress.fraction },
        durationMs = { position.progress.durationMs },
        onScrub = { scrubFraction = it },
        onSeek = { fraction ->
            val targetMs = (fraction * position.progress.durationMs).toLong()
            position.updateOptimistic(targetMs)
            connection.seekTo(targetMs)
        },
        trackColor = if (isWavy) Color.Black.copy(alpha = 0.30f) else palette.onBackdrop.copy(alpha = 0.24f),
        fillColor = resolvedFillColor,
        fillBrushProvider = if (isWavy && fixedAccent == null) fillBrushProvider else null,
        wavy = isWavy && isPlaying,
        waveMoving = shown,
        style = playerStyle.seekBarStyle,
    )
    PlaybackTimeRow(
        progress = { position.progress },
        scrubFraction = { scrubFraction },
    )
}

@Composable
private fun PlaybackTimeRow(
    progress: () -> PlaybackProgress,
    scrubFraction: () -> Float?,
) {
    val current = progress()
    val scrub = scrubFraction()
    val palette = LocalPlayerPalette.current
    Row(modifier = Modifier.fillMaxWidth()) {
        val shownMs = scrub?.let { (it * current.durationMs).toLong() } ?: current.positionMs
        Text(
            text = makeTimeString(shownMs),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = palette.onBackdrop.copy(alpha = 0.90f),
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = if (current.durationMs > 0) makeTimeString(current.durationMs) else "",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = palette.onBackdrop.copy(alpha = 0.90f),
        )
    }
}

/**
 * Shared persistent control deck across Player, Lyrics, and Queue:
 * wavy SeekBar + time labels + 5-button transport row (Add to playlist · Prev · PLAY/PAUSE · Next · Like).
 */
@Composable
private fun PlayerControls(
    connection: PlaybackFacade,
    nowPlaying: NowPlaying,
    metadata: MediaMetadata,
    compact: Boolean,
    shown: () -> Boolean,
    autoDjAccentBrushProvider: (() -> Brush?)? = null,
    onSkipPrevious: () -> Unit = connection::seekToPrevious,
    onSkipNext: () -> Unit = connection::seekToNext,
    backdropColor: Color = app.vibra.ui.theme.VibraNoir.Back,
) {
    val haptics = rememberVibraHaptics()
    val rawAccent = LocalPlayerAccent.current
    val palette = LocalPlayerPalette.current
    val playerStyle = LocalPlayerStyleSpec.current
    val accent =
        remember(rawAccent, playerStyle.fixedAccentColorArgb) {
            val fixedArgb = playerStyle.fixedAccentColorArgb
            if (fixedArgb != null) {
                val fixedColor = Color(fixedArgb)
                ArtworkAccent(color = fixedColor, on = resolveHighContrastOnColor(fixedColor))
            } else {
                rawAccent
            }
        }
    val plainTransport = playerStyle.transportButtonStyle == PlayerTransportButtonStyle.PLAIN_GLYPH
    val timerPanel = LocalSleepTimerPanel.current
    val addMorphTrigger =
        rememberVibraModalMorphTrigger(
            triggerId = PlayerAddMorphOriginId,
            triggerIcon = {
                Icon(
                    painter = painterResource(VibraIcons.AddCircle),
                    contentDescription = null,
                    tint = if (plainTransport) palette.onBackdrop else Color.White,
                    modifier = Modifier.size(23.dp),
                )
            },
        )
    val showAddToPlaylist =
        rememberAddToPlaylistLauncher(
            metadata = metadata,
            morphOriginProvider = addMorphTrigger::captureOrigin,
        )

    Spacer(Modifier.height(8.dp))

    // ── Progress ────────────────────────────────────────────────────────────────────
    PlayerProgressSection(
        connection = connection,
        isPlaying = nowPlaying.isPlaying,
        mediaId = metadata.id,
        fillColor = accent.color,
        backdropColor = backdropColor,
        fillBrushProvider = autoDjAccentBrushProvider,
        shown = shown,
    )

    Spacer(Modifier.height(if (compact) 8.dp else 16.dp))

    // ── Transport: add to playlist · previous · PLAY/PAUSE · next · like ────────────
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        if (plainTransport) {
            VibraGlyphButton(
                icon = VibraIcons.AddCircle,
                contentDescription = stringResource(R.string.add_to_playlist),
                onClick = {
                    timerPanel?.close()
                    showAddToPlaylist()
                },
                size = TransportButton,
                iconSize = 24.dp,
                tint = palette.onBackdrop,
                modifier = addMorphTrigger.triggerModifier,
            )
        } else {
            PlayerCircleButton(
                icon = VibraIcons.AddCircle,
                contentDescription = stringResource(R.string.add_to_playlist),
                onClick = {
                    haptics.press()
                    timerPanel?.close()
                    showAddToPlaylist()
                },
                size = TransportButton,
                iconSize = 23.dp,
                role = VibraGlassRole.Content,
                modifier = addMorphTrigger.triggerModifier,
            )
        }
        SkipButton(
            icon = VibraIcons.RewindBack,
            contentDescription = stringResource(R.string.vibra_skip_previous),
            enabled = nowPlaying.canSkipPrevious,
            towardsEnd = false,
            plainGlyph = plainTransport,
            plainTint = palette.onBackdrop,
            onClick = onSkipPrevious,
        )
        val playContainerColor =
            when (playerStyle.playButtonStyle) {
                PlayerPlayButtonStyle.COOKIE_ACCENT,
                PlayerPlayButtonStyle.CIRCLE_ACCENT -> accent.color
                PlayerPlayButtonStyle.CIRCLE_CONTRAST -> palette.onBackdrop
                PlayerPlayButtonStyle.PLAIN_GLYPH -> Color.Transparent
            }
        val playContentColor =
            when (playerStyle.playButtonStyle) {
                PlayerPlayButtonStyle.COOKIE_ACCENT,
                PlayerPlayButtonStyle.CIRCLE_ACCENT -> accent.on
                PlayerPlayButtonStyle.CIRCLE_CONTRAST -> palette.onBackdropContrast
                PlayerPlayButtonStyle.PLAIN_GLYPH -> palette.onBackdrop
            }
        val isCookiePlay = playerStyle.usesCookiePlayButton
        val isPlainPlay = playerStyle.playButtonStyle == PlayerPlayButtonStyle.PLAIN_GLYPH
        VibraPlayButton(
            isPlaying = nowPlaying.isPlaying,
            isBuffering = nowPlaying.isBuffering,
            onClick = connection::togglePlayPause,
            size = TransportPlayButton,
            containerColor = playContainerColor,
            containerBrushProvider =
                if (isCookiePlay && playerStyle.fixedAccentColorArgb == null) {
                    autoDjAccentBrushProvider
                } else {
                    null
                },
            contentColor = playContentColor,
            morphToCircleWhenPaused = isCookiePlay,
            spinActive = { isCookiePlay && shown() },
            circularStatic = !isCookiePlay,
            plainGlyphOnly = isPlainPlay,
            iconSize = if (isPlainPlay) 40.dp else TransportPlayButton * 0.40f,
            morphPlayPauseIcon = playerStyle.morphPlayPauseIcon,
        )
        SkipButton(
            icon = VibraIcons.RewindForward,
            contentDescription = stringResource(R.string.vibra_skip_next),
            enabled = nowPlaying.canSkipNext,
            towardsEnd = true,
            plainGlyph = plainTransport,
            plainTint = palette.onBackdrop,
            onClick = onSkipNext,
        )
        PlayerLikeButton(
            connection = connection,
            metadata = metadata,
            accentColor = accent.color,
            backdropColor = backdropColor,
            plainTransport = plainTransport,
            onBackdrop = palette.onBackdrop,
        )
    }
}

/**
 * Isolated Like button leaf: collects only the distinct liked boolean from Room so unrelated
 * SongEntity mutations (play time, download state, etc.) never recompose [PlayerControls].
 */
@Composable
private fun PlayerLikeButton(
    connection: PlaybackFacade,
    metadata: MediaMetadata,
    accentColor: Color,
    backdropColor: Color,
    plainTransport: Boolean,
    onBackdrop: Color,
) {
    val haptics = rememberVibraHaptics()
    val dbLikedState by
        remember(connection) {
            connection.currentSong
                .map { it?.song?.liked }
                .distinctUntilChanged()
        }.collectAsStateWithLifecycle(initialValue = null)
    val dbLiked = dbLikedState ?: metadata.liked
    // Optimistic local state so tapping Like responds in 0 ms while offline DB save + online sync run.
    var optimisticLiked by remember(metadata.id) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(dbLiked) {
        if (optimisticLiked == dbLiked) optimisticLiked = null
    }
    LaunchedEffect(optimisticLiked) {
        if (optimisticLiked != null) {
            delay(2_500L)
            optimisticLiked = null
        }
    }
    val liked = optimisticLiked ?: dbLiked
    val toastHost = app.vibra.ui.components.LocalVibraToastHost.current
    val likedToastMsg = stringResource(R.string.vibra_toast_liked)
    val unlikedToastMsg = stringResource(R.string.vibra_toast_unliked)
    val favouriteColors =
        remember(accentColor, backdropColor, liked) {
            resolveFavouriteButtonColors(
                accentColor = accentColor,
                backdropColor = backdropColor,
                liked = liked,
            )
        }
    val onToggleLike: () -> Unit = {
        val nextLiked = !liked
        optimisticLiked = nextLiked
        haptics.toggle(on = nextLiked)
        connection.toggleLike()
        toastHost?.show(
            text = if (nextLiked) likedToastMsg else unlikedToastMsg,
            iconRes = if (nextLiked) VibraIcons.HeartFilled else VibraIcons.Heart,
        )
    }
    if (plainTransport) {
        val plainHeartTint =
            remember(accentColor, backdropColor, liked, onBackdrop) {
                if (liked) {
                    resolvePlainGlyphAccentTint(accentColor, backdropColor)
                } else {
                    onBackdrop
                }
            }
        VibraGlyphButton(
            icon = if (liked) VibraIcons.HeartFilled else VibraIcons.Heart,
            contentDescription = stringResource(if (liked) R.string.vibra_unlike else R.string.vibra_like),
            size = TransportButton,
            iconSize = 24.dp,
            tint = plainHeartTint,
            haptic = false,
            onClick = onToggleLike,
        )
    } else {
        PlayerCircleButton(
            icon = if (liked) VibraIcons.HeartFilled else VibraIcons.Heart,
            contentDescription = stringResource(if (liked) R.string.vibra_unlike else R.string.vibra_like),
            active = liked,
            activeIconTint = favouriteColors.iconTint,
            inactiveContainer = favouriteColors.containerFill,
            size = TransportButton,
            iconSize = 22.dp,
            role = VibraGlassRole.Content,
            onClick = onToggleLike,
        )
    }
}

/** Previous/next: a press also leans the button towards the side it skips to. */
@Composable
private fun SkipButton(
    @DrawableRes icon: Int,
    contentDescription: String,
    enabled: Boolean,
    towardsEnd: Boolean,
    plainGlyph: Boolean = false,
    plainTint: Color = OnBackdrop,
    onClick: () -> Unit,
) {
    val haptics = rememberVibraHaptics()
    val lean = rememberLiquidNudge()
    val nudgeModifier = Modifier.nudge(lean, shift = if (towardsEnd) SkipLean else -SkipLean)
    if (plainGlyph) {
        VibraGlyphButton(
            icon = icon,
            contentDescription = contentDescription,
            enabled = enabled,
            size = TransportButton,
            iconSize = 28.dp,
            tint = plainTint,
            modifier = nudgeModifier,
            onClick = {
                lean.kick()
                onClick()
            },
        )
    } else {
        PlayerCircleButton(
            icon = icon,
            contentDescription = contentDescription,
            enabled = enabled,
            size = TransportButton,
            iconSize = 22.dp,
            role = VibraGlassRole.Content,
            modifier = nudgeModifier,
            onClick = {
                haptics.press()
                lean.kick()
                onClick()
            },
        )
    }
}

/**
 * Sleep timer: a round button that, while a timer runs, grows leftwards into a pill
 * showing the time left (or "End of song"). Tapping a running timer cancels it; otherwise
 * the button grows into the timer panel (see SleepTimerOverlay), which stands in for it
 * while it is open.
 */
@Composable
internal fun SleepTimerButton(
    timer: SleepTimer,
    shown: () -> Boolean = { true },
) {
    val panel = LocalSleepTimerPanel.current ?: remember { SleepTimerPanelState() }
    val haptics = rememberVibraHaptics()
    val accent = LocalPlayerAccent.current
    val active = timer.isActive
    val endOfSong = stringResource(R.string.end_of_song)
    val latestShown by rememberUpdatedState(shown)
    val lifecycleOwner = LocalLifecycleOwner.current
    val label by produceState(initialValue = "", lifecycleOwner, timer.triggerTime, timer.pauseWhenSongEnd) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            snapshotFlow { latestShown() }.collectLatest { visible ->
                if (!visible) return@collectLatest
                while (true) {
                    value =
                        when {
                            timer.triggerTime > 0 -> makeTimeString((timer.triggerTime - System.currentTimeMillis()).coerceAtLeast(0L))
                            timer.pauseWhenSongEnd -> endOfSong
                            else -> ""
                        }
                    if (timer.triggerTime <= 0) break
                    delay(1_000)
                }
            }
        }
    }
    val content by animateColorAsState(if (active) accent.color else OnBackdrop, Liquid.effects(), label = "sleepContent")
    // The panel's surface leaves from and lands on these colours.
    SideEffect {
        panel.buttonColor = BackdropContainer
        panel.buttonContentColor = content
    }
    val interactionSource = remember { MutableInteractionSource() }
    val description = stringResource(if (active) R.string.vibra_sleep_timer_active else R.string.sleep_timer)
    val onTimerPress: () -> Unit = {
        if (timer.isActive) {
            timer.clear()
            panel.close()
            haptics.toggle(on = false)
        } else {
            haptics.press()
            panel.toggle()
        }
    }
    Row(
        modifier =
            Modifier
                .onPlaced { panel.button = it }
                // While the panel is out, its surface is the button.
                .graphicsLayer { alpha = if (panel.progress.value > 0f) 0f else 1f }
                .height(44.dp)
                .defaultMinSize(minWidth = 44.dp)
                .interactiveSurface(CircleShape, BackdropContainer, interactionSource = interactionSource, onClick = onTimerPress)
                .semantics { contentDescription = description }
                .animateContentSize(Liquid.spatial())
                .padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(painter = painterResource(VibraIcons.MoonSleep), contentDescription = null, tint = content, modifier = Modifier.size(20.dp))
        if (active && label.isNotEmpty()) {
            Spacer(Modifier.width(6.dp))
            Text(text = label, style = MaterialTheme.typography.labelLarge, color = content, maxLines = 1)
        }
    }
}

/**
 * Bottom row on the main Player screen:
 * Shuffle circle · "Up next" glass pill (with next track thumbnail & title) · Repeat circle.
 */
@Composable
private fun PlayerBottomRow(
    nowPlaying: NowPlaying,
    connection: PlaybackFacade,
    queueSheet: LiquidSheetState,
    onOpenQueue: () -> Unit,
    modifier: Modifier = Modifier,
    currentMediaId: String? = nowPlaying.metadata?.id,
    glassBlurEnabled: Boolean = true,
) {
    val haptics = rememberVibraHaptics()
    val neighbourMedia by connection.neighbourMedia.collectAsStateWithLifecycle()
    val nextTrack =
        remember(connection, neighbourMedia, nowPlaying.metadata?.id, currentMediaId, nowPlaying.shuffleEnabled, nowPlaying.canSkipNext) {
            if (connection.isDisposed) {
                null
            } else {
                val candidate = neighbourMedia.next
                if (candidate != null && currentMediaId != null && candidate.id == currentMediaId) {
                    val player = connection.player
                    val nextIdx = player.nextMediaItemIndex
                    val timeline = player.currentTimeline
                    val afterNext =
                        if (nextIdx != C.INDEX_UNSET && !timeline.isEmpty && nextIdx < timeline.windowCount) {
                            timeline.getNextWindowIndex(nextIdx, player.repeatMode, player.shuffleModeEnabled)
                        } else {
                            C.INDEX_UNSET
                        }
                    if (afterNext != C.INDEX_UNSET && afterNext < player.mediaItemCount) {
                        player.getMediaItemAt(afterNext).metadata
                    } else {
                        candidate
                    }
                } else {
                    candidate
                }
            }
        }
    val source =
        nowPlaying.queueTitle?.takeIf { it.isNotBlank() }
            ?: nowPlaying.metadata?.album?.title
            ?: stringResource(R.string.vibra_queue_title)
    val repeatLabel =
        when (nowPlaying.repeatMode) {
            REPEAT_MODE_ALL -> R.string.vibra_repeat_all
            REPEAT_MODE_ONE -> R.string.vibra_repeat_one
            else -> R.string.vibra_repeat_off
        }
    val repeatIcon =
        if (nowPlaying.repeatMode == REPEAT_MODE_ONE) VibraIcons.RepeatOne else VibraIcons.Repeat

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PlayerCircleButton(
            icon = VibraIcons.Shuffle,
            contentDescription =
                stringResource(if (nowPlaying.shuffleEnabled) R.string.vibra_shuffle_on else R.string.vibra_shuffle_off),
            active = nowPlaying.shuffleEnabled,
            size = 54.dp,
            iconSize = 22.dp,
            useRealBlur = glassBlurEnabled,
            role = VibraGlassRole.Content,
            onClick = {
                val enable = !nowPlaying.shuffleEnabled
                haptics.toggle(on = enable)
                connection.setShuffleModeEnabled(enable)
            },
        )
        UpNextGlassPill(
            nextTrack = nextTrack,
            fallbackSource = source,
            onClick = {
                if (queueSheet.isExpanded) queueSheet.collapse() else onOpenQueue()
            },
            useRealBlur = glassBlurEnabled,
            modifier = Modifier.weight(1f),
        )
        PlayerCircleButton(
            icon = repeatIcon,
            contentDescription = stringResource(repeatLabel),
            active = nowPlaying.repeatMode != REPEAT_MODE_OFF,
            size = 54.dp,
            iconSize = 22.dp,
            useRealBlur = glassBlurEnabled,
            role = VibraGlassRole.Content,
            onClick = {
                haptics.tick()
                connection.toggleRepeatMode()
            },
        )
    }
}

/** Translucent round button for use on the player backdrop (Apple Music style). */
@Composable
private fun BackdropCircleButton(
    @DrawableRes icon: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
    size: Dp = 50.dp,
    iconScale: Float = 0.44f,
    container: Color = BackdropContainer,
) {
    val accent = LocalPlayerAccent.current
    val interactionSource = remember { MutableInteractionSource() }
    val content by animateColorAsState(
        targetValue = if (active) accent.color else OnBackdrop,
        animationSpec = Liquid.effects(),
        label = "backdropButtonContent",
    )
    Box(
        modifier =
            modifier
                .size(size)
                .graphicsLayer { alpha = if (enabled) 1f else 0.4f }
                .interactiveSurface(
                    shape = CircleShape,
                    containerColor = container,
                    enabled = enabled,
                    interactionSource = interactionSource,
                    onClick = onClick,
                ).semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painter = painterResource(icon), contentDescription = null, tint = content, modifier = Modifier.size(size * iconScale))
    }
}

/** Translucent labelled pill for the player backdrop. */
@Composable
private fun BackdropPill(
    @DrawableRes icon: Int,
    text: String,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier =
            Modifier
                .height(44.dp)
                .interactiveSurface(CircleShape, BackdropContainer, interactionSource = interactionSource, onClick = onClick)
                .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painter = painterResource(icon), contentDescription = null, tint = OnBackdrop, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(text = text, style = MaterialTheme.typography.labelLarge, color = OnBackdrop)
    }
}

/** Shows the engine's playback-error dialog (retry / sign in) while the player is open. */
@Composable
private fun PlaybackErrorHost(
    connection: PlaybackFacade,
    navController: NavController,
    sheet: LiquidSheetState,
) {
    if (!sheet.isOpenOrOpening) return
    val error by connection.error.collectAsStateWithLifecycle()
    val haptics = rememberVibraHaptics()
    val activeError = error ?: return
    val info = remember(activeError) { activeError.toPlaybackErrorInfo() }
    LaunchedEffect(activeError) { haptics.reject() }
    PlaybackErrorDialog(
        error = activeError,
        showLoginAction = info.loginRecoveryUrl != null,
        onRetry = connection::retryPlayback,
        onNext = if (connection.hasNextMediaItem()) connection::seekToNext else null,
        onClose = connection::dismissPlaybackError,
        onLogin = {
            connection.dismissPlaybackError()
            sheet.collapse()
            navController.navigate(buildLoginRoute(info.loginRecoveryUrl)) { launchSingleTop = true }
        },
    )
}

/* Colours on the artwork backdrop: always light, whatever the app theme (the backdrop is
 * a dimmed colour field), with translucent containers instead of tonal fills. */
private val OnBackdrop = Color.White
private val OnBackdropMuted = Color.White.copy(alpha = 0.64f)
private val BackdropContainer = Color.White.copy(alpha = 0.14f)

/**
 * Foreground ink on the player backdrop. Text and free icons flip to near-black over bright
 * covers; the glass buttons stay dark with white icons, so contrast holds constant.
 */
@Immutable
internal data class PlayerPalette(
    val onBackdrop: Color,
    val onBackdropMuted: Color,
    val onBackdropContrast: Color = app.vibra.ui.theme.VibraNoir.OnAccent,
)

@Composable
private fun rememberPlayerPalette(light: Boolean): PlayerPalette {
    val spec = Liquid.effects<Color>()
    val onBackdrop by animateColorAsState(if (light) DarkBackdropInk else OnBackdrop, spec, label = "onBackdrop")
    val onBackdropMuted by animateColorAsState(
        if (light) DarkBackdropInk.copy(alpha = 0.64f) else OnBackdropMuted,
        spec,
        label = "onBackdropMuted",
    )
    val onBackdropContrast by animateColorAsState(
        if (light) Color.White else app.vibra.ui.theme.VibraNoir.OnAccent,
        spec,
        label = "onBackdropContrast",
    )
    return PlayerPalette(
        onBackdrop = onBackdrop,
        onBackdropMuted = onBackdropMuted,
        onBackdropContrast = onBackdropContrast,
    )
}

/**
 * Isolated DSL player stage extracted from `VibraPlayerSheet`'s `BoxWithConstraints` lambda to
 * keep ART bytecode verification clean and isolate `dslSheetVisible` recompositions.
 */
@Composable
private fun VibraPlayerDslStage(
    document: app.vibra.modules.mochy.skin.MochySkinDocument,
    player: app.vibra.modules.mochy.skin.MochySkinPlayer,
    skinRegistry: app.vibra.modules.core.VibraPlayerSkinRegistry,
    connection: app.vibra.domain.playback.PlaybackFacade,
    nowPlaying: NowPlaying,
    metadata: MediaMetadata,
    effectiveCoverUrl: String?,
    navController: NavController,
    sheet: LiquidSheetState,
    queueSheet: LiquidSheetState,
    timerPanel: SleepTimerPanelState,
    lyricsVisible: Boolean,
    lyricsComposed: Boolean,
    onToggleLyrics: () -> Unit,
    onShowPlayerMenu: () -> Unit,
    onShowDetails: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSkipNext: () -> Unit,
    accentColor: Color,
    realBlurEnabled: Boolean,
    timerBlurRadius: () -> Float,
    overlayMode: () -> Float,
    cookieOrigin: () -> Rect,
    dslCoverSlot: MochyCoverSlot?,
    spin: app.vibra.ui.motion.PlaybackSpin?,
    isMiniCircular: Boolean,
    onCoverSlotMeasured: (LayoutCoordinates, Float, Float, Float, Boolean) -> Unit,
    onClearCoverSlot: () -> Unit,
    onDslOverlayVisibleChange: (Boolean) -> Unit,
    canCollapseByDrag: () -> Boolean,
    onScrollAtTopChanged: (Boolean) -> Unit,
) {
    MochyPlayerDslHost(
        document = document,
        player = player,
        registry = skinRegistry,
        connection = connection,
        nowPlaying = nowPlaying,
        metadata = metadata,
        effectiveCoverUrl = effectiveCoverUrl,
        navController = navController,
        sheet = sheet,
        queueSheet = queueSheet,
        timerPanel = timerPanel,
        onShowLyrics = onToggleLyrics,
        onShowPlayerMenu = onShowPlayerMenu,
        onShowDetails = onShowDetails,
        onSkipPrevious = onSkipPrevious,
        onSkipNext = onSkipNext,
        accentColor = accentColor,
        isCoveredByOverlay = queueSheet.isOpenOrOpening || lyricsVisible || timerPanel.isOpen,
        onCoverSlotMeasured = onCoverSlotMeasured,
        onClearCoverSlot = onClearCoverSlot,
        coverVisibilityAlpha = {
            PlayerTransitionMath.dslCoverHandoffAlpha(
                progress = sheet.progress,
                hasSlot = dslCoverSlot != null,
            )
        },
        onDslOverlayVisibleChange = onDslOverlayVisibleChange,
        canCollapseByDrag = canCollapseByDrag,
        onScrollAtTopChanged = onScrollAtTopChanged,
        modifier =
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = PlayerTransitionMath.overlaySubScreenAlpha(sheet.progress)
                    renderEffect = if (realBlurEnabled) timerBlurEffect(timerBlurRadius()) else null
                },
    )
    dslCoverSlot?.let { targetSlot ->
        DslFlyingCover(
            url = effectiveCoverUrl,
            from = cookieOrigin,
            to = targetSlot,
            progress = { sheet.progress.coerceIn(0f, 1f) },
            overlayMode = overlayMode,
            startRotation = { if (!isMiniCircular) spin?.degrees ?: 0f else 0f },
            circularMiniPlayer = isMiniCircular,
        )
    }
    if (queueSheet.isOpenOrOpening || lyricsVisible || lyricsComposed) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = smootherstep(overlayMode()) }
                .drawBehind {
                    drawRect(Color.Black.copy(alpha = if (realBlurEnabled) 0.52f else 0.84f))
                },
        )
    }
}

/**
 * Zero-allocation 120 Hz flying cover overlay for Mochy DSL skins: morphs continuously from the
 * MiniPlayer's Cookie/Circle silhouette into the DSL `CoverBlock`'s exact measured rect and corner
 * radius during open/close, reading `spin?.degrees` strictly while in flight (`0.001f < p < 0.999f`).
 */
@Composable
private fun DslFlyingCover(
    url: String?,
    from: () -> Rect,
    to: MochyCoverSlot,
    progress: () -> Float,
    overlayMode: () -> Float,
    startRotation: () -> Float,
    circularMiniPlayer: Boolean,
) {
    val targetRect = to.rectInPlayer
    val targetW = targetRect.width.roundToInt().coerceAtLeast(1)
    val targetH = targetRect.height.roundToInt().coerceAtLeast(1)
    val targetWFloat = targetW.toFloat()
    val targetHFloat = targetH.toFloat()
    val minSide = minOf(targetRect.width, targetRect.height).coerceAtLeast(1f)
    val cookieRing =
        remember(minSide, to.cornerPx, to.isCircle) {
            val targetPolygon =
                if (to.isCircle) {
                    RoundedPolygon.circle(numVertices = 12, radius = 0.5f, centerX = 0.5f, centerY = 0.5f)
                } else {
                    val rounding = (to.cornerPx / minSide).coerceIn(0f, 0.5f)
                    RoundedPolygon.rectangle(
                        width = 1f,
                        height = 1f,
                        centerX = 0.5f,
                        centerY = 0.5f,
                        rounding = CornerRounding(rounding),
                    )
                }
            DslCookieFlightRing(
                morph = Morph(MaterialShapes.Cookie12Sided, targetPolygon),
                startBounds = MaterialShapes.Cookie12Sided.calculateBounds(),
                endBounds = targetPolygon.calculateBounds(),
            )
        }
    val circularRing =
        remember(to.cornerPx, to.isCircle) {
            DslCircularFlightRing(targetCornerPx = to.cornerPx, targetIsCircle = to.isCircle)
        }

    // Measure VibraArtwork ONCE at canonical target size and drive flight purely via GPU
    // graphicsLayer translation + scale (0 re-measures, 0 re-layouts, 0 shadow tessellation at 120 Hz).
    Box(
        modifier =
            Modifier
                .clearAndSetSemantics {}
                .layout { measurable, _ ->
                    val placeable = measurable.measure(Constraints.fixed(targetW, targetH))
                    layout(placeable.width, placeable.height) {
                        placeable.place(0, 0)
                    }
                }
                .graphicsLayer {
                    val p = progress()
                    val a = PlayerTransitionMath.dslFlyingCoverAlpha(p, overlayMode())
                    alpha = a
                    if (a <= 0.001f) {
                        clip = false
                        return@graphicsLayer
                    }
                    val rect = lerp(from(), targetRect, p)
                    transformOrigin = TransformOrigin(0f, 0f)
                    translationX = rect.left
                    translationY = rect.top
                    scaleX = (rect.width / targetWFloat).coerceAtLeast(0.01f)
                    scaleY = (rect.height / targetHFloat).coerceAtLeast(0.01f)
                    shape =
                        if (circularMiniPlayer) {
                            circularRing.next(p)
                        } else {
                            val spun = startRotation() % 30f
                            val unspin = if (spun > 15f) spun - 30f else spun
                            cookieRing.next(p, unspin * (1f - p))
                        }
                    clip = true
                },
    ) {
        VibraArtwork(
            url = url,
            shape = RectangleShape,
            sizePx = PlayerArtworkPx,
            placeholderSizePx = SmallArtworkPx,
            entityKey = url,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/** 3-slot pre-allocated `Outline.Generic` morph ring (0 Path/Matrix allocations per frame at 120 Hz). */
private class DslCookieFlightRing(
    morph: Morph,
    startBounds: FloatArray,
    endBounds: FloatArray,
) {
    private val slots = Array(3) { DslCookieFlightShape(morph, startBounds, endBounds) }
    private var cursor = 0

    fun next(
        progress: Float,
        rotationDeg: Float,
    ): Shape {
        cursor = (cursor + 1) % slots.size
        return slots[cursor].apply {
            this.progress = progress
            this.rotationDeg = rotationDeg
        }
    }
}

private class DslCookieFlightShape(
    private val morph: Morph,
    private val startBounds: FloatArray,
    private val endBounds: FloatArray,
) : Shape {
    private val androidPath = AndroidPath()
    private val composePath = androidPath.asComposePath()
    private val boundsScratch = FloatArray(4)
    private val matrix = Matrix()

    var progress: Float = 0f
    var rotationDeg: Float = 0f

    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val p = progress.coerceIn(0f, 1f)
        androidPath.rewind()
        morph.toPath(progress = p, path = androidPath)
        for (i in 0..3) {
            boundsScratch[i] = startBounds[i] + (endBounds[i] - startBounds[i]) * p
        }
        val bw = (boundsScratch[2] - boundsScratch[0]).coerceAtLeast(1e-3f)
        val bh = (boundsScratch[3] - boundsScratch[1]).coerceAtLeast(1e-3f)
        matrix.apply {
            reset()
            translate(size.width * 0.5f, size.height * 0.5f)
            if (rotationDeg != 0f) rotateZ(rotationDeg)
            translate(-size.width * 0.5f, -size.height * 0.5f)
            scale(size.width / bw, size.height / bh)
            translate(-boundsScratch[0], -boundsScratch[1])
        }
        composePath.transform(matrix)
        return Outline.Generic(composePath)
    }
}

/** 3-slot pre-allocated hardware `Outline.Rounded` flight ring for circular MiniPlayer → DSL cover. */
private class DslCircularFlightRing(
    targetCornerPx: Float,
    targetIsCircle: Boolean,
) {
    private val slots = Array(3) { DslCircularFlightShape(targetCornerPx, targetIsCircle) }
    private var cursor = 0

    fun next(progress: Float): Shape {
        cursor = (cursor + 1) % slots.size
        return slots[cursor].apply { this.progress = progress }
    }
}

private class DslCircularFlightShape(
    private val targetCornerPx: Float,
    private val targetIsCircle: Boolean,
) : Shape {
    var progress: Float = 0f

    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val p = progress.coerceIn(0f, 1f)
        val rx =
            PlayerTransitionMath.dslFlightCornerRadiusPx(
                progress = p,
                rectMinDimPx = size.width,
                targetCornerPx = targetCornerPx,
                targetIsCircle = targetIsCircle,
            )
        val ry =
            PlayerTransitionMath.dslFlightCornerRadiusPx(
                progress = p,
                rectMinDimPx = size.height,
                targetCornerPx = targetCornerPx,
                targetIsCircle = targetIsCircle,
            )
        return Outline.Rounded(
            RoundRect(
                left = 0f,
                top = 0f,
                right = size.width,
                bottom = size.height,
                cornerRadius = CornerRadius(rx, ry),
            ),
        )
    }
}

/**
 * 3-slot hardware-analytic `Outline.Rounded` fallback flight ring (Circle -> target corner) for
 * Classic style. Rotating pre-allocated slots guarantees Compose's `OutlineResolver` observes a
 * distinct `Shape` reference each frame with zero per-frame allocations.
 */
private class CircularCoverFlightRing(
    targetCornerPx: Float,
) {
    private val slots = Array(3) { CircularCoverFlightShape(targetCornerPx) }
    private var cursor = 0

    fun next(progress: Float): Shape {
        cursor = (cursor + 1) % slots.size
        return slots[cursor].apply { this.progress = progress }
    }
}

private class CircularCoverFlightShape(
    private val targetCornerPx: Float,
) : Shape {
    var progress: Float = 0f

    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val p = progress.coerceIn(0f, 1f)
        val circleR = size.minDimension * 0.5f
        val r = lerp(circleR, targetCornerPx.coerceIn(0f, circleR), p)
        return Outline.Rounded(
            RoundRect(
                left = 0f,
                top = 0f,
                right = size.width,
                bottom = size.height,
                cornerRadius = CornerRadius(r, r),
            ),
        )
    }
}

private val DarkBackdropInk = Color(0xFF141218)

private val DefaultPlayerPalette = PlayerPalette(onBackdrop = OnBackdrop, onBackdropMuted = OnBackdropMuted)

/** Adaptive ink for the current player backdrop. */
internal val LocalPlayerPalette = compositionLocalOf { DefaultPlayerPalette }

/** Dark veil behind buttons that sit on the cover itself (top bar); deeper on bright covers. */
private val CoverScrim = Color.Black.copy(alpha = 0.28f)

/** Accent taken from the current cover; see [rememberPlayerAccent]. */
internal val LocalPlayerAccent = compositionLocalOf { ArtworkAccent(Color.White, Color.Black) }

/** The sleep timer panel of this player, shared with its button. */
internal val LocalSleepTimerPanel = staticCompositionLocalOf<SleepTimerPanelState?> { null }

/** The four outer transport controls are 54 dp circles; the central Play/Pause morph button is 70 dp. */
private val TransportButton = 54.dp
private val TransportPlayButton = 70.dp
private val SkipLean = 7.dp

/** Cover swipe: share of the cover's width that commits a skip, and fling speed (px/s). */
private const val SwipeCommitFraction = 0.33f
private const val SwipeFlingVelocity = 1_200f

/*
 * Player → Lyrics / Queue:
 * The bottom row (90 dp reserved) sinks out, while the persistent control deck (SeekBar + TimeRow
 * + 5-button Transport = 148 dp) glides down 72 dp to rest 18 dp above the navigation bar.
 * Both Lyrics and Queue end 166 dp above the navigation bar so they never collide with the SeekBar.
 */
private val ControlsSink = 72.dp
private val BottomRowSink = 110.dp
private val LyricsControlsInset = 166.dp
private val LyricsCoverBlur = 44.dp
private const val LyricsBackdropDim = 0.34f
private val LyricsDrop = 72.dp
private const val QueueSheetStiffness = 130f

/** Blur the previous cover reaches while it dissolves after a track change. */
private val CrossfadeBlur = 18.dp

private val CoverCorner = 28.dp

/** Opacity of the black veil on the mini-player cookie (see VibraPlayButton). */
private const val CookieDim = 0.32f

/** Opening progress over which the mini-player text hands over to the player title. */
private const val TitleCrossfadeStart = MiniPlayerGeometry.TitleCrossfadeStart

/** How long after there is something to play the closed player is built (see VibraPlayerSheet). */
private const val WarmUpDelayMillis = 1_200L

/** How long the player rests open and idle before neighbouring tracks' backdrops are baked. */
private const val NeighbourBakeDelayMillis = 180L

private const val TitleCrossfadeEnd = 0.55f

/** Sheet progress below which a music video has given way to the cover again (closing). */
private const val VideoFadeStart = 0.85f

/** Extra vertical reach below the title's midpoint for portrait videos in the open player. */
internal val VideoBottomBelowTitleMid = 6.dp

/**
 * Computes the portrait cover/video slot height in pixels.
 * Always keeps a stable 1:1 square (`width × width`, capped to the viewport) across songs,
 * music videos, podcasts, and Canvas lookups so switching tracks, swiping, or animating
 * inline lyrics never triggers aspect-ratio/zoom jumps or backdrop geometry invalidation.
 */
internal fun portraitCoverSlotHeightPx(
    containerWidthPx: Int,
    containerHeightPx: Int,
    bottomColumnHeightPx: Int,
    titleLineHeightPx: Float,
    videoBelowTitleMidPx: Float,
    expandedMotionMedia: Boolean,
): Int {
    val safeHeight = containerHeightPx.coerceAtLeast(1)
    return containerWidthPx.coerceIn(1, safeHeight)
}

/**
 * Portrait music-video host positioned in [slot] (extending from y = 0 to just below the title's
 * midpoint) while keeping static covers and [CoverExtension] invariant 1:1 square underneath.
 * Records un-faded video frames into [videoContent] for [LiveCoverExtension] and dissolves the
 * bottom edge smoothly into the backdrop via [coverOpacity].
 */
@Composable
private fun PortraitArtworkVideoHost(
    video: ArtworkVideoStream,
    slot: Rect,
    videoContent: GraphicsLayer,
    currentVideo: CurrentArtworkVideo,
    pictureAspect: Float?,
    masterKey: Any?,
    masterProvider: () -> Player?,
    active: () -> Boolean,
    prepareWhen: () -> Boolean,
    visibility: () -> Float,
    displayed: Boolean,
    overlay: () -> Float,
    blurRadius: () -> Float,
    rerecord: () -> Float,
    onLoading: () -> Unit,
    onFirstFrame: () -> Unit,
    onFailed: () -> Unit,
    onParked: () -> Unit,
) {
    val focused = rememberGraphicsLayer()
    val maskStops =
        remember {
            Array(65) { i ->
                val f = i / 64f
                f to Color.Black.copy(alpha = coverOpacity(f))
            }
        }
    var cachedMaskHeight by remember { mutableFloatStateOf(Float.NaN) }
    var cachedMaskBrush by remember { mutableStateOf<Brush?>(null) }
    var lastPlayback by remember { mutableStateOf<ArtworkVideoPlayback?>(null) }
    val activePlayback = currentVideo.playback
    SideEffect {
        if (activePlayback != null && activePlayback.stream.mediaId == video.mediaId) {
            lastPlayback = activePlayback
        }
    }

    Box(
        modifier =
            Modifier
                .clearAndSetSemantics {}
                .layout { measurable, _ ->
                    val width = slot.width.roundToInt().coerceAtLeast(1)
                    val height = slot.height.roundToInt().coerceAtLeast(1)
                    val placeable = measurable.measure(Constraints.fixed(width, height))
                    layout(width, height) {
                        placeable.place(slot.left.roundToInt(), slot.top.roundToInt())
                    }
                }.graphicsLayer {
                    clip = true
                }.drawWithContent {
                    rerecord()
                    val canonical =
                        IntSize(
                            slot.width.roundToInt().coerceAtLeast(1),
                            slot.height.roundToInt().coerceAtLeast(1),
                        )
                    val playbackRef =
                        currentVideo.playback?.takeIf { it.stream.mediaId == video.mediaId }
                            ?: lastPlayback
                    val effectiveReveal = (playbackRef?.reveal?.value ?: 0f) * visibility()
                    val overlayAmount = overlay().coerceIn(0f, 1f)
                    val recordedLive = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && effectiveReveal > 0.001f
                    if (recordedLive) {
                        videoContent.record(canonical) {
                            this@drawWithContent.drawContent()
                        }
                    }
                    if (effectiveReveal <= 0.001f) {
                        // Hidden warm-up pass (WarmupAlpha < 0.5/255): always draw directly without
                        // an offscreen mask buffer so HWUI drains TextureView frames even behind Queue/Lyrics.
                        drawContent()
                    } else if (overlayAmount < 0.999f) {
                        val maskBrush =
                            if (cachedMaskBrush != null && cachedMaskHeight == size.height) {
                                cachedMaskBrush!!
                            } else {
                                Brush.verticalGradient(
                                    colorStops = maskStops,
                                    startY = 0f,
                                    endY = size.height,
                                ).also {
                                    cachedMaskHeight = size.height
                                    cachedMaskBrush = it
                                }
                            }
                        focused.compositingStrategy =
                            androidx.compose.ui.graphics.layer.CompositingStrategy.Offscreen
                        focused.alpha = 1f - overlayAmount
                        focused.renderEffect = timerBlurEffect(blurRadius())
                        focused.record(canonical) {
                            if (recordedLive) {
                                drawLayer(videoContent)
                            } else {
                                this@drawWithContent.drawContent()
                            }
                            drawRect(
                                brush = maskBrush,
                                size = size,
                                blendMode = BlendMode.DstIn,
                            )
                        }
                        drawLayer(focused)
                    }
                },
    ) {
        ArtworkVideoSurface(
            stream = video,
            masterKey = masterKey,
            masterProvider = masterProvider,
            active = active,
            prepareWhen = prepareWhen,
            visibility = visibility,
            current = currentVideo,
            pictureAspect = pictureAspect,
            displayed = displayed,
            onLoading = onLoading,
            onFirstFrame = onFirstFrame,
            onFailed = onFailed,
            onParked = onParked,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/**
 * Computes the portrait music-video slot height in pixels.
 * Extends from the top of the screen down to a few dp below the vertical midpoint of the title
 * line while standard covers remain 1:1 square in [portraitCoverSlotHeightPx].
 */
internal fun portraitVideoSlotHeightPx(
    containerHeightPx: Int,
    bottomColumnHeightPx: Int,
    titleLineHeightPx: Float,
    belowTitleMidPx: Float,
): Int =
    portraitSwipeZoneHeightPx(
        containerHeightPx = containerHeightPx,
        bottomColumnHeightPx = bottomColumnHeightPx,
        titleLineHeightPx = titleLineHeightPx,
        belowTitleMidPx = belowTitleMidPx,
    )

/**
 * Computes the portrait horizontal-swipe hit zone height in pixels.
 * Always extends down to a few dp below the vertical midpoint of the title line — even for
 * standard 1:1 artwork — so track-skip gestures are effortless without encroaching on the
 * clickable artist links below the title.
 */
internal fun portraitSwipeZoneHeightPx(
    containerHeightPx: Int,
    bottomColumnHeightPx: Int,
    titleLineHeightPx: Float,
    belowTitleMidPx: Float,
): Int {
    val safeHeight = containerHeightPx.coerceAtLeast(1)
    val titleTopPx = (safeHeight - bottomColumnHeightPx).coerceAtLeast(0)
    val targetPx = (titleTopPx + titleLineHeightPx * 0.5f + belowTitleMidPx).roundToInt()
    return targetPx.coerceIn(1, safeHeight)
}

/** Quantized caches of timer blur RenderEffects (0.5 px step) to avoid per-frame allocations. */
private val TimerBlurCache = android.util.LruCache<Int, androidx.compose.ui.graphics.RenderEffect>(32)
private val TimerUnboundedBlurCache = android.util.LruCache<Int, androidx.compose.ui.graphics.RenderEffect>(32)

/** The light blur behind the open sleep timer for full-bleed layers (TileMode.CLAMP); none below 0.5 px or before Android 12. */
internal fun timerBlurEffect(radiusPx: Float): androidx.compose.ui.graphics.RenderEffect? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !radiusPx.isFinite() || radiusPx <= 0.5f) return null
    val key = (radiusPx * 2f).roundToInt()
    TimerBlurCache.get(key)?.let { return it }
    val quantized = key / 2f
    return FrameworkRenderEffect
        .createBlurEffect(quantized, quantized, FrameworkShader.TileMode.CLAMP)
        .asComposeRenderEffect()
        .also { TimerBlurCache.put(key, it) }
}

/** The light blur behind the open sleep timer for floating chrome (TopBar, BottomRow) using TileMode.DECAL so no rectangular edge is visible. */
internal fun timerUnboundedBlurEffect(radiusPx: Float): androidx.compose.ui.graphics.RenderEffect? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !radiusPx.isFinite() || radiusPx <= 0.5f) return null
    val key = (radiusPx * 2f).roundToInt()
    TimerUnboundedBlurCache.get(key)?.let { return it }
    val quantized = key / 2f
    return FrameworkRenderEffect
        .createBlurEffect(quantized, quantized, FrameworkShader.TileMode.DECAL)
        .asComposeRenderEffect()
        .also { TimerUnboundedBlurCache.put(key, it) }
}

/** Blur of the player behind the open sleep timer: enough to set the panel apart, the cover still reads. */
private val TimerBlur = 8.dp

/** Black veil behind the open sleep timer (very light). */
private const val TimerScrim = 0.18f
