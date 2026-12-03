/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.dock

import android.content.Context
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.PorterDuff
import android.graphics.Shader
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vibra.ui.components.MarqueeScroll
import app.vibra.ui.components.PlayerArtworkPx
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.VibraElevation
import app.vibra.ui.components.VibraMarquee
import app.vibra.ui.components.VibraPlayButton
import app.vibra.ui.components.rememberArtworkColors
import app.vibra.ui.components.vibraDamageBoundary
import app.vibra.ui.components.vibraGlassSurface
import app.vibra.ui.components.vibraOuterShadow
import app.vibra.ui.haptics.VibraHaptics
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.LiquidScope
import app.vibra.ui.motion.LiquidSheetState
import app.vibra.ui.motion.LiquidSpeed
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.interactiveSurface
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.player.MiniNowPlaying
import app.vibra.ui.player.artworkInMiniPlayer
import app.vibra.ui.shell.DockAvatarSize
import app.vibra.ui.shell.LocalAvatarFlight
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.runtime.withFrameNanos
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.ui.utils.resize

enum class DockMode { Browse, Search }

enum class SearchPhase { Idle, Typing, Results }

/** What the leading (left) dock button shows. */
sealed interface DockLeading {
    data class Profile(val avatarUrl: String?) : DockLeading
    data object Settings : DockLeading
}

@Immutable
data class DockConfirmation(
    val id: Int,
    val message: String,
    val undoLabel: String?,
    val announcement: String,
    val onUndo: (() -> Unit)?,
)

/** Hoisted dock state, owned by the app shell. */
@Stable
class VibraDockState {
    var mode by mutableStateOf(DockMode.Browse)
        private set

    var query by mutableStateOf(TextFieldValue())

    var searchPhase by mutableStateOf(SearchPhase.Idle)
        private set

    var submittedQuery by mutableStateOf("")
        private set

    internal var confirmation by mutableStateOf<DockConfirmation?>(null)
        private set

    internal var impactNonce by mutableIntStateOf(0)
        private set

    private var confirmationCounter = 0

    fun openSearch(initialQuery: String = "") {
        query = TextFieldValue(initialQuery, TextRange(initialQuery.length))
        searchPhase = if (initialQuery.isBlank()) SearchPhase.Idle else SearchPhase.Typing
        mode = DockMode.Search
    }

    fun onQueryChanged(newValue: TextFieldValue) {
        query = newValue
        if (mode == DockMode.Search) {
            searchPhase = if (newValue.text.isBlank()) SearchPhase.Idle else SearchPhase.Typing
        }
    }

    fun submitSearch(rawQuery: String = query.text) {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return
        query = TextFieldValue(trimmed, TextRange(trimmed.length))
        submittedQuery = trimmed
        searchPhase = SearchPhase.Results
    }

    fun closeSearch() {
        mode = DockMode.Browse
        query = TextFieldValue()
        submittedQuery = ""
        searchPhase = SearchPhase.Idle
    }

    fun triggerLandingImpact() {
        impactNonce += 1
    }

    fun showUndoConfirmation(
        message: String,
        undoLabel: String?,
        announcement: String,
        onUndo: (() -> Unit)?,
    ) {
        confirmationCounter += 1
        confirmation =
            DockConfirmation(
                id = confirmationCounter,
                message = message,
                undoLabel = undoLabel,
                announcement = announcement,
                onUndo = onUndo,
            )
    }

    internal fun clearConfirmation(id: Int) {
        if (confirmation?.id == id) confirmation = null
    }
}

val LocalVibraDockState = androidx.compose.runtime.staticCompositionLocalOf<VibraDockState?> { null }

/** Geometry of the cookie inside the 60 dp mini-player pill; the player's cover flies from it. */
object MiniPlayerGeometry {
    val CookieInset = 6.dp
    val CookieSize = 48.dp

    val TextStart = 10.dp
    val TextEnd = 14.dp

    fun cookieIn(
        pill: Rect,
        insetPx: Float,
        sizePx: Float,
    ): Rect = Rect(pill.left + insetPx, pill.top + insetPx, pill.left + insetPx + sizePx, pill.top + insetPx + sizePx)

    const val TitleCrossfadeStart = 0.12f

    fun titleHome(progress: Float): Float = (progress / TitleCrossfadeStart).coerceIn(0f, 1f)
}

@Composable
fun MiniPlayerTrackText(
    track: MediaMetadata,
    modifier: Modifier = Modifier,
    scroll: MarqueeScroll? = null,
    followScroll: Boolean = false,
    scrollPaused: () -> Boolean = { false },
    scrollHome: () -> Float = { 0f },
) {
    Column(modifier = modifier) {
        VibraMarquee(
            text = track.title,
            style = MaterialTheme.typography.titleMedium,
            color = VibraNoir.Accent,
            modifier = Modifier.fillMaxWidth(),
            scroll = scroll,
            follow = followScroll,
            paused = scrollPaused,
            home = scrollHome,
        )
        Text(
            text = track.artists.joinToString { it.name },
            style = MaterialTheme.typography.labelSmall,
            color = VibraNoir.Secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Universal 70 dp Noir glass dock (Figma "dock" 58770:1007):
 * - Browse:   [Avatar 70dp] [Miniplayer pill] [Search 70dp]
 * - Profile:  [Settings 70dp] [Miniplayer pill] [Search 70dp]
 * - Search:   [× 70dp] [Miniplayer circle 70dp] [Search pill expanded leftward]
 * - Confirm:  [Avatar 70dp] [Miniplayer widened rightward over Search: "Added to queue · Undo"]
 */
@Composable
fun VibraDock(
    state: VibraDockState,
    nowPlaying: MiniNowPlaying,
    leading: DockLeading,
    playerSheet: LiquidSheetState,
    playerProgress: () -> Float,
    onLeadingClick: () -> Unit,
    onPlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onStartForYouMix: () -> Unit,
    onRetryPlayback: () -> Unit,
    onSearch: (String) -> Unit,
    onMiniPlayerBounds: (Rect) -> Unit,
    miniTitleScroll: MarqueeScroll,
    modifier: Modifier = Modifier,
    playbackProgress: () -> Float = { 0f },
    canSeek: Boolean = false,
    onSeekToFraction: (Float) -> Unit = {},
) {
    val haptics = rememberVibraHaptics()
    val reducedMotion = rememberReducedMotion()
    val context = LocalContext.current
    val view = LocalView.current
    val searching = state.mode == DockMode.Search
    val confirming = state.confirmation != null && !searching
    val swipe = remember { MiniPlayerSwipe() }
    val scrub = remember { MiniPlayerScrub() }
    val scrubbing = scrub.active && !searching && !confirming

    LaunchedEffect(searching, confirming, nowPlaying.hasMedia) {
        if ((searching || confirming || !nowPlaying.hasMedia) && scrub.active) {
            scrub.end()
        }
    }

    val scrubExpandState =
        animateFloatAsState(
            targetValue = if (scrubbing) 1f else 0f,
            animationSpec = Liquid.spatial(LiquidSpeed.Default),
            label = "dockScrubExpand",
        )
    val sideAlphaState =
        animateFloatAsState(
            targetValue = if (scrubbing) 0f else 1f,
            animationSpec = Liquid.effects(LiquidSpeed.Fast),
            label = "dockSideAlpha",
        )

    // Impact squash (0.93 -> 1) + 5 dp outward nudge on siblings (read only in graphicsLayer)
    val impactAnim = remember { Animatable(0f) }
    LaunchedEffect(state.impactNonce) {
        if (state.impactNonce > 0 && !reducedMotion) {
            impactAnim.snapTo(1f)
            impactAnim.animateTo(0f, VibraMotion.landSpec(false))
        }
    }

    // Confirmation timeout (1600 ms, or TalkBack recommended timeout)
    val activeConfirmation = state.confirmation
    LaunchedEffect(activeConfirmation?.id) {
        val conf = activeConfirmation ?: return@LaunchedEffect
        view.announceForAccessibility(conf.announcement)
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        val timeoutMs =
            if (am?.isTouchExplorationEnabled == true && android.os.Build.VERSION.SDK_INT >= 29) {
                am.getRecommendedTimeoutMillis(1600, AccessibilityManager.FLAG_CONTENT_CONTROLS or AccessibilityManager.FLAG_CONTENT_TEXT)
                    .toLong()
            } else {
                1600L
            }
        delay(timeoutMs)
        state.clearConfirmation(conf.id)
    }

    var searchMorphing by remember { mutableStateOf(false) }
    var previousSearching by remember { mutableStateOf(searching) }
    LaunchedEffect(searching) {
        if (searching != previousSearching) {
            previousSearching = searching
            searchMorphing = true
            delay(380L)
            searchMorphing = false
        }
    }

    val isScrubExpanded by remember { derivedStateOf { scrubExpandState.value > 0.01f } }
    val isImpactActive by remember { derivedStateOf { impactAnim.value > 0.01f } }
    val isMorphing = searchMorphing || confirming || scrubbing || isScrubExpanded || isImpactActive

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val dockWidthPx = with(density) { maxWidth.toPx() }
        val openSearchWidthPx =
            with(density) { (maxWidth - (VibraDimens.DockHeight + VibraDimens.DockGap) * 2).toPx() }
        val closedSearchWidthPx = with(density) { VibraDimens.DockHeight.toPx() }
        var miniPlayerOriginInRoot by remember { mutableStateOf(Offset.Zero) }

        LiquidScope {
            Row(
                modifier = Modifier.fillMaxWidth().height(VibraDimens.DockHeight),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // ── Leading pill: Profile / Settings in Browse, × in Search ───────────
                // Slides smoothly out to the left while the mini-player expands for scrubbing.
                Box(
                    modifier =
                        Modifier
                            .fillMaxHeight()
                            .layout { measurable, constraints ->
                                val pillSizePx = VibraDimens.DockHeight.roundToPx()
                                val gapPx = VibraDimens.DockGap.roundToPx()
                                val placeable =
                                    measurable.measure(
                                        constraints.copy(minWidth = pillSizePx, maxWidth = pillSizePx),
                                    )
                                val reportedWidth = if (scrubbing) 0 else pillSizePx + gapPx
                                layout(reportedWidth, placeable.height) {
                                    val x = if (scrubbing) -(pillSizePx + gapPx) else 0
                                    placeable.placeRelative(x, 0)
                                }
                            },
                ) {
                    Box(
                        modifier =
                            Modifier
                                .liquid(LiquidSpeed.Default)
                                .graphicsLayer {
                                    translationX = -5.dp.toPx() * impactAnim.value
                                    alpha = sideAlphaState.value
                                }.fillMaxSize()
                                .vibraOuterShadow(VibraElevation.Level2, CircleShape, isMorphing = isMorphing)
                                .vibraGlassSurface(
                                    shape = CircleShape,
                                    blurRadius = VibraBlurTokens.DockBlur,
                                    tint = VibraTheme.colors.floatingSurface,
                                    fallbackTint = VibraTheme.colors.floatingSurfaceFallback,
                                ),
                    ) {
                        if (searching) {
                            val closeSearchDesc = stringResource(R.string.vibra_close_search)
                            Box(
                                modifier =
                                    Modifier
                                        .fillMaxSize()
                                        .interactiveSurface(CircleShape) {
                                            haptics.press()
                                            state.closeSearch()
                                        }.semantics { contentDescription = closeSearchDesc },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painter = painterResource(VibraIcons.Close),
                                    contentDescription = null,
                                    tint = VibraNoir.Accent,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                        } else {
                            DockLeadingButton(leading = leading, haptics = haptics, onClick = onLeadingClick)
                        }
                    }
                }

                // ── Mini-player pill (expands over Search during Undo confirmation,
                //    or across the full dock during hold-and-slide scrubbing) ──────────
                Box(
                    modifier =
                        Modifier
                            .zIndex(if (scrubbing || isScrubExpanded) 1f else 0f)
                            .liquid(LiquidSpeed.Default)
                            .graphicsLayer {
                                val impactScale = 1f - 0.07f * impactAnim.value
                                scaleX = impactScale
                                scaleY = impactScale * (1f + ScrubVerticalScaleBoost * scrubExpandState.value)
                            }.offset { IntOffset(swipe.offsetPx.roundToInt(), 0) }
                            .fillMaxHeight()
                            .then(
                                when {
                                    searching -> Modifier.width(VibraDimens.DockHeight)
                                    else -> Modifier.weight(1f)
                                },
                            ).vibraOuterShadow(VibraElevation.Level2, CircleShape, isMorphing = isMorphing)
                            .vibraGlassSurface(
                                shape = CircleShape,
                                blurRadius = VibraBlurTokens.DockBlur,
                                tint = VibraTheme.colors.floatingSurface,
                                fallbackTint = VibraTheme.colors.floatingSurfaceFallback,
                            )
                            .onPlaced { coords ->
                                miniPlayerOriginInRoot = coords.positionInRoot()
                                if (!scrubbing && scrubExpandState.value < 0.01f) {
                                    onMiniPlayerBounds(coords.boundsInRoot())
                                }
                            },
                ) {
                    if (confirming && activeConfirmation != null) {
                        DockUndoPillContent(
                            confirmation = activeConfirmation,
                            onUndo = {
                                activeConfirmation.onUndo?.invoke()
                                state.clearConfirmation(activeConfirmation.id)
                            },
                        )
                    } else {
                        MiniPlayer(
                            nowPlaying = nowPlaying,
                            compact = searching,
                            swipe = swipe,
                            scrub = scrub,
                            canSeek = canSeek,
                            dockWidthPx = { dockWidthPx },
                            pillOriginInRoot = { miniPlayerOriginInRoot },
                            playerSheet = playerSheet,
                            playerProgress = playerProgress,
                            playbackProgress = playbackProgress,
                            titleScroll = miniTitleScroll,
                            haptics = haptics,
                            onPlayPause = onPlayPause,
                            onSkipNext = onSkipNext,
                            onSkipPrevious = onSkipPrevious,
                            onSeekToFraction = onSeekToFraction,
                            onStartForYouMix = onStartForYouMix,
                            onRetryPlayback = onRetryPlayback,
                        )
                    }
                }

                // ── Search pill (hidden while Undo confirmation widens miniplayer;
                //    slides smoothly out to the right while scrubbing) ────────────────
                if (!confirming) {
                    var searchWidthPx by remember { mutableIntStateOf(0) }
                    Box(
                        modifier =
                            Modifier
                                .fillMaxHeight()
                                .then(
                                    if (searching) {
                                        Modifier.weight(1f).padding(start = VibraDimens.DockGap)
                                    } else {
                                        Modifier.layout { measurable, constraints ->
                                            val pillSizePx = VibraDimens.DockHeight.roundToPx()
                                            val gapPx = VibraDimens.DockGap.roundToPx()
                                            val placeable =
                                                measurable.measure(
                                                    constraints.copy(minWidth = pillSizePx, maxWidth = pillSizePx),
                                                )
                                            val reportedWidth = if (scrubbing) 0 else pillSizePx + gapPx
                                            layout(reportedWidth, placeable.height) {
                                                placeable.placeRelative(gapPx, 0)
                                            }
                                        }
                                    },
                                ),
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .liquid(LiquidSpeed.Default)
                                    .graphicsLayer {
                                        translationX = 5.dp.toPx() * impactAnim.value
                                        alpha = if (searching) 1f else sideAlphaState.value
                                    }.fillMaxSize()
                                    .vibraOuterShadow(VibraElevation.Level2, CircleShape, isMorphing = isMorphing)
                                    .vibraGlassSurface(
                                        shape = CircleShape,
                                        blurRadius = VibraBlurTokens.DockBlur,
                                        tint = VibraTheme.colors.floatingSurface,
                                        fallbackTint = VibraTheme.colors.floatingSurfaceFallback,
                                    )
                                    .onSizeChanged { searchWidthPx = it.width },
                        ) {
                            DockSearch(
                                state = state,
                                haptics = haptics,
                                onSearch = onSearch,
                                reveal = {
                                    ((searchWidthPx - closedSearchWidthPx) / (openSearchWidthPx - closedSearchWidthPx).coerceAtLeast(1f))
                                        .coerceIn(0f, 1f)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DockUndoPillContent(
    confirmation: DockConfirmation,
    onUndo: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = confirmation.message,
            style = MaterialTheme.typography.titleSmall,
            color = VibraNoir.Accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (confirmation.undoLabel != null && confirmation.onUndo != null) {
            Text(
                text = confirmation.undoLabel,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = VibraNoir.Accent,
                modifier =
                    Modifier
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onUndo)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun DockLeadingButton(
    leading: DockLeading,
    haptics: VibraHaptics,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val avatarFlight = LocalAvatarFlight.current
    val description =
        stringResource(if (leading is DockLeading.Settings) R.string.settings else R.string.account)
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .interactiveSurface(CircleShape, interactionSource = interactionSource) {
                    haptics.press()
                    onClick()
                }.semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = leading,
            contentKey = { it is DockLeading.Settings },
            transitionSpec = {
                fadeIn(tween(150)) togetherWith fadeOut(tween(150))
            },
            label = "dockLeading",
        ) { slot ->
            when (slot) {
                is DockLeading.Profile ->
                    if (slot.avatarUrl != null) {
                        VibraArtwork(
                            url = slot.avatarUrl,
                            shape = CircleShape,
                            sizePx = 180,
                            fallbackIcon = R.drawable.person,
                            modifier =
                                Modifier
                                    .size(DockAvatarSize)
                                    .border(1.dp, VibraNoir.SurfaceStroke, CircleShape)
                                    .graphicsLayer {
                                        alpha = if (avatarFlight?.flying() == true) 0f else 1f
                                    },
                        )
                    } else {
                        Icon(
                            painter = painterResource(R.drawable.person),
                            contentDescription = null,
                            tint = VibraNoir.Accent,
                            modifier = Modifier.size(26.dp),
                        )
                    }

                DockLeading.Settings ->
                    Icon(
                        painter = painterResource(VibraIcons.Settings),
                        contentDescription = null,
                        tint = VibraNoir.Accent,
                        modifier = Modifier.size(26.dp),
                    )
            }
        }
    }
}

@Stable
private class MiniPlayerSwipe {
    var offsetPx by mutableFloatStateOf(0f)
        private set

    private val anim = Animatable(0f)
    private var settleJob: Job? = null
    var lastDirection by mutableIntStateOf(-1)
    var raw = 0f

    fun startDrag() {
        settleJob?.cancel()
        settleJob = null
    }

    fun dragTo(value: Float) {
        offsetPx = value
    }

    fun reset() {
        settleJob?.cancel()
        settleJob = null
        offsetPx = 0f
    }

    fun settleToRest(
        scope: CoroutineScope,
        spec: FiniteAnimationSpec<Float>,
        initialVelocity: Float,
    ) {
        settleJob?.cancel()
        settleJob =
            scope.launch {
                anim.snapTo(offsetPx)
                anim.animateTo(0f, spec, initialVelocity = initialVelocity) { offsetPx = value }
            }
    }
}

@Stable
private class MiniPlayerScrub {
    var active by mutableStateOf(false)
        private set

    var cancelled by mutableStateOf(false)
        private set

    var fraction by mutableFloatStateOf(0f)
        private set

    fun begin(initialFraction: Float) {
        fraction = initialFraction.coerceIn(0f, 1f)
        cancelled = false
        active = true
    }

    fun update(targetFraction: Float) {
        fraction = targetFraction.coerceIn(0f, 1f)
    }

    fun markCancelled(value: Boolean) {
        cancelled = value
    }

    fun end() {
        active = false
        cancelled = false
    }
}

@Composable
private fun MiniPlayer(
    nowPlaying: MiniNowPlaying,
    compact: Boolean,
    swipe: MiniPlayerSwipe,
    scrub: MiniPlayerScrub,
    canSeek: Boolean,
    dockWidthPx: () -> Float,
    pillOriginInRoot: () -> Offset,
    playerSheet: LiquidSheetState,
    playerProgress: () -> Float,
    playbackProgress: () -> Float,
    titleScroll: MarqueeScroll,
    haptics: VibraHaptics,
    onPlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSeekToFraction: (Float) -> Unit,
    onStartForYouMix: () -> Unit,
    onRetryPlayback: () -> Unit,
) {
    val hasMedia = nowPlaying.hasMedia
    val metadata = nowPlaying.metadata
    val seekEnabled = canSeek && hasMedia && !compact && !nowPlaying.hasError && !nowPlaying.isOfflineUnavailable

    // Buffering indicator only appears after 300 ms so fast connections never flash
    var showBuffering by remember { mutableStateOf(false) }
    LaunchedEffect(nowPlaying.isBuffering, metadata?.id) {
        if (nowPlaying.isBuffering) {
            delay(300L)
            showBuffering = true
        } else {
            showBuffering = false
        }
    }
    // Always reset the shared marquee scroll when the track changes, even while the mini-player
    // text is hidden (e.g. Search mode), so neither the pill nor FlyingMiniText inherits a stale offset.
    LaunchedEffect(metadata?.id, metadata?.title) {
        titleScroll.offset.snapTo(0f)
    }

    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val maxPullPx = with(density) { MaxPull.toPx() }
    val cancelVerticalPx = with(density) { ScrubCancelDistance.toPx() }
    val swipeSpring = Liquid.spatial<Float>(LiquidSpeed.Default)
    val latestOnSkipNext by androidx.compose.runtime.rememberUpdatedState(onSkipNext)
    val latestOnSkipPrevious by androidx.compose.runtime.rememberUpdatedState(onSkipPrevious)
    val latestOnSeekToFraction by androidx.compose.runtime.rememberUpdatedState(onSeekToFraction)
    val latestPlaybackProgress by androidx.compose.runtime.rememberUpdatedState(playbackProgress)
    val latestDockWidthPx by androidx.compose.runtime.rememberUpdatedState(dockWidthPx)
    val latestPillOriginInRoot by androidx.compose.runtime.rememberUpdatedState(pillOriginInRoot)

    LaunchedEffect(compact) {
        if (compact && swipe.offsetPx != 0f) swipe.reset()
    }

    val detailsAlpha by animateFloatAsState(
        targetValue = if (compact) 0f else 1f,
        animationSpec = Liquid.effects(LiquidSpeed.Fast),
        label = "miniPlayerDetails",
    )

    val imageLoader = SingletonImageLoader.get(LocalPlatformContext.current)
    val platformContext = LocalPlatformContext.current
    LaunchedEffect(metadata?.thumbnailUrl) {
        metadata?.thumbnailUrl?.let { url ->
            imageLoader.enqueue(
                ImageRequest
                    .Builder(platformContext)
                    .data(url.resize(PlayerArtworkPx, PlayerArtworkPx))
                    .size(PlayerArtworkPx, PlayerArtworkPx)
                    .build(),
            )
        }
    }

    val openDescription =
        when {
            !hasMedia -> stringResource(R.string.vibra_tap_to_play)
            nowPlaying.hasError -> stringResource(R.string.vibra_tap_to_retry)
            else -> stringResource(R.string.vibra_open_player)
        }

    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .interactiveSurface(CircleShape) {
                    if (scrub.active) return@interactiveSurface
                    haptics.press()
                    when {
                        !hasMedia -> onStartForYouMix()
                        nowPlaying.hasError -> onRetryPlayback()
                        else -> playerSheet.expand()
                    }
                }.semantics { contentDescription = openDescription }
                .pointerInput(compact, hasMedia, seekEnabled) {
                    if (compact || !hasMedia) return@pointerInput
                    val touchSlop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var horizontal = false
                        var enteredScrub = false
                        var slop: PointerInputChange? = null

                        if (seekEnabled) {
                            val result =
                                withTimeoutOrNull(ScrubHoldTimeoutMs) {
                                    awaitTouchSlopOrCancellation(down.id) { change, over ->
                                        horizontal = abs(over.x) > abs(over.y)
                                        change.consume()
                                    }
                                }
                            if (result != null) {
                                slop = result
                            } else {
                                val stillDown = currentEvent.changes.any { it.id == down.id && it.pressed }
                                if (!stillDown) return@awaitEachGesture
                                enteredScrub = true
                            }
                        } else {
                            slop =
                                awaitTouchSlopOrCancellation(down.id) { change, over ->
                                    horizontal = abs(over.x) > abs(over.y)
                                    change.consume()
                                } ?: return@awaitEachGesture
                        }

                        if (enteredScrub) {
                            val startFraction = latestPlaybackProgress().coerceIn(0f, 1f)
                            val initialLocal =
                                currentEvent.changes.firstOrNull { it.id == down.id }?.position ?: down.position
                            val anchorRoot = latestPillOriginInRoot() + initialLocal
                            scrub.begin(startFraction)
                            haptics.longPress()

                            var movedEnough = false
                            var cancelled = false
                            var lastHapticBucket = (startFraction * ScrubHapticSteps).roundToInt()

                            try {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    change.consume()
                                    if (!change.pressed) break

                                    val fingerRoot = latestPillOriginInRoot() + change.position
                                    val dx = fingerRoot.x - anchorRoot.x
                                    val dy = fingerRoot.y - anchorRoot.y
                                    if (abs(dx) > touchSlop * 0.5f) movedEnough = true

                                    val nowCancelled = dy < -cancelVerticalPx
                                    if (nowCancelled != cancelled) {
                                        cancelled = nowCancelled
                                        scrub.markCancelled(cancelled)
                                        if (cancelled) {
                                            haptics.reject()
                                        } else {
                                            haptics.threshold()
                                        }
                                    }

                                    if (!cancelled) {
                                        val widthPx = latestDockWidthPx().coerceAtLeast(1f)
                                        val target = (startFraction + dx / widthPx).coerceIn(0f, 1f)
                                        scrub.update(target)
                                        val bucket = (target * ScrubHapticSteps).roundToInt()
                                        if (bucket != lastHapticBucket) {
                                            lastHapticBucket = bucket
                                            haptics.tick()
                                        }
                                    }
                                }
                            } finally {
                                val shouldCommit = !cancelled && movedEnough
                                val commitFraction = scrub.fraction
                                scrub.end()
                                if (shouldCommit) {
                                    haptics.gestureEnd()
                                    latestOnSeekToFraction(commitFraction)
                                }
                            }
                            return@awaitEachGesture
                        }

                        val dragStart = slop ?: return@awaitEachGesture
                        val tracker = VelocityTracker()
                        var crossed = false
                        swipe.raw = 0f
                        if (horizontal) swipe.startDrag()
                        drag(dragStart.id) { change ->
                            tracker.addPosition(change.uptimeMillis, change.position)
                            val delta = change.positionChange()
                            change.consume()
                            if (horizontal) {
                                swipe.raw += delta.x
                                val pulled = sign(swipe.raw) * maxPullPx * (1f - exp(-abs(swipe.raw) / maxPullPx))
                                swipe.dragTo(pulled)
                                val beyond = abs(pulled) > maxPullPx * CommitFraction
                                if (beyond != crossed) {
                                    crossed = beyond
                                    if (beyond) haptics.threshold()
                                }
                            } else {
                                playerSheet.dragBy(delta.y)
                            }
                        }
                        if (horizontal) {
                            val velocity = tracker.calculateVelocity().x
                            val committed =
                                crossed || (abs(velocity) > SkipFlingVelocity && abs(swipe.offsetPx) > maxPullPx * 0.25f)
                            if (committed) {
                                haptics.gestureEnd()
                                val forward = swipe.offsetPx < 0
                                swipe.lastDirection = if (forward) -1 else 1
                                if (forward) latestOnSkipNext() else latestOnSkipPrevious()
                            }
                            swipe.settleToRest(scope, swipeSpring, initialVelocity = velocity * 0.2f)
                        } else {
                            playerSheet.settle(tracker.calculateVelocity().y)
                        }
                    }
                },
    ) {
        if (hasMedia && metadata != null && detailsAlpha > 0.01f) {
            val showingScrub = scrub.active && !scrub.cancelled
            MiniPlayerProgressBar(
                trackId = metadata.id,
                artworkUrl = metadata.thumbnailUrl,
                progress = { if (showingScrub) scrub.fraction else playbackProgress() },
                scrubbing = showingScrub,
                alpha = { if (playerProgress() > 0.001f) 0f else detailsAlpha },
                modifier = Modifier.matchParentSize(),
            )
        }
        Row(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = MiniPlayerGeometry.CookieInset),
            verticalAlignment = Alignment.CenterVertically,
        ) {
        if (!hasMedia || metadata == null) {
            // Empty state: #1F1F21 circle + Vibra wave logo
            Box(
                modifier =
                    Modifier
                        .size(MiniPlayerGeometry.CookieSize)
                        .clip(CircleShape)
                        .background(Color(0xFF1F1F21)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(VibraIcons.VibraLogo),
                    contentDescription = null,
                    tint = VibraNoir.Accent,
                    modifier = Modifier.size(28.dp),
                )
            }
            if (detailsAlpha > 0.01f) {
                Column(
                    modifier =
                        Modifier
                            .weight(1f)
                            .padding(start = MiniPlayerGeometry.TextStart, end = MiniPlayerGeometry.TextEnd)
                            .graphicsLayer { alpha = detailsAlpha },
                ) {
                    Text(
                        text = stringResource(R.string.vibra_tap_to_play),
                        style = MaterialTheme.typography.titleMedium,
                        color = VibraNoir.Accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(R.string.vibra_start_for_you_mix),
                        style = MaterialTheme.typography.labelSmall,
                        color = VibraNoir.Secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            return@Row
        }

        // Active media cover: keeps VibraPlayButton (Cookie12Sided) so untouched ArtworkFlightScene has 0 snap!
        Box(
            modifier =
                Modifier
                    .size(MiniPlayerGeometry.CookieSize)
                    .graphicsLayer { alpha = if (artworkInMiniPlayer(playerProgress())) 1f else 0f },
            contentAlignment = Alignment.Center,
        ) {
            VibraPlayButton(
                isPlaying = nowPlaying.isPlaying,
                isBuffering = showBuffering,
                onClick = {
                    if (!scrub.active) {
                        if (nowPlaying.hasError) onRetryPlayback() else onPlayPause()
                    }
                },
                artworkUrl = metadata.thumbnailUrl,
                size = MiniPlayerGeometry.CookieSize,
                spinActive = { artworkInMiniPlayer(playerProgress()) },
                modifier = Modifier.graphicsLayer { alpha = if (nowPlaying.isOfflineUnavailable) 0.45f else 1f },
            )
            when {
                nowPlaying.hasError -> {
                    Box(
                        modifier = Modifier.matchParentSize().clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "!",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = VibraNoir.Accent,
                        )
                    }
                }

                nowPlaying.isOfflineUnavailable -> {
                    Icon(
                        painter = painterResource(VibraIcons.Offline),
                        contentDescription = null,
                        tint = VibraNoir.Accent,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        if (detailsAlpha > 0.01f) {
            val slide = Liquid.spatial<IntOffset>()
            val fadeInSpec = Liquid.effects<Float>()
            val fadeOutSpec = Liquid.effects<Float>(LiquidSpeed.Fast)
            AnimatedContent(
                targetState = metadata,
                contentKey = { it.id },
                transitionSpec = {
                    val from = swipe.lastDirection
                    (slideInHorizontally(slide) { -from * it / 3 } + fadeIn(fadeInSpec)) togetherWith
                        (slideOutHorizontally(slide) { from * it / 3 } + fadeOut(fadeOutSpec))
                },
                label = "miniPlayerTrack",
                modifier =
                    Modifier
                        .weight(1f)
                        .padding(start = MiniPlayerGeometry.TextStart, end = MiniPlayerGeometry.TextEnd)
                        .graphicsLayer {
                            alpha = if (playerProgress() > 0.001f) 0f else detailsAlpha
                        },
            ) { track ->
                Column(modifier = Modifier.fillMaxWidth()) {
                    VibraMarquee(
                        text = track.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = VibraNoir.Accent.copy(alpha = if (nowPlaying.isOfflineUnavailable) 0.45f else 1f),
                        modifier = Modifier.fillMaxWidth(),
                        scroll = titleScroll.takeIf { track.id == metadata.id },
                        paused = { playerSheet.isOpenOrOpening },
                        home = { MiniPlayerGeometry.titleHome(playerProgress()) },
                    )
                    val subtitle =
                        when {
                            nowPlaying.hasError -> stringResource(R.string.vibra_tap_to_retry)
                            nowPlaying.isOfflineUnavailable -> stringResource(R.string.vibra_not_available_offline)
                            showBuffering -> stringResource(R.string.vibra_loading)
                            else -> track.artists.joinToString { it.name }
                        }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = VibraNoir.Secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        }
    }
}

/**
 * Soft cover-coloured progress glow hugging the bottom edge of the mini-player pill.
 *
 * Uses a pure-GPU feathered [ComposeShader] (horizontal cover gradient with soft leading-tip
 * taper multiplied by a smooth Gaussian-like vertical falloff) — visually identical to a blurred
 * ribbon with ZERO per-frame `BlurMaskFilter` mask uploads, ZERO FBOs, and damage-isolated inside
 * [vibraDamageBoundary]. Position updates are read only in the draw phase.
 */
@Composable
private fun MiniPlayerProgressBar(
    trackId: String,
    artworkUrl: String?,
    progress: () -> Float,
    scrubbing: Boolean,
    alpha: () -> Float,
    modifier: Modifier = Modifier,
) {
    val rawColors = rememberArtworkColors(url = artworkUrl, fallback = MaterialTheme.colorScheme.primary)
    val glowIntColors =
        remember(rawColors) {
            val lifted = rawColors.map { liftForProgressGlow(it).toArgb() }
            when (lifted.size) {
                0 -> intArrayOf(0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt())
                1 -> intArrayOf(lifted[0], lifted[0])
                else -> lifted.toIntArray()
            }
        }
    val animated = remember(trackId) { Animatable(progress().coerceIn(0f, 1f)) }
    val seekSpec = Liquid.spatial<Float>(LiquidSpeed.Fast)
    val scrubEmphasisState =
        animateFloatAsState(
            targetValue = if (scrubbing) 1f else 0f,
            animationSpec = Liquid.spatial(LiquidSpeed.Fast),
            label = "miniProgressScrubEmphasis",
        )
    val density = LocalDensity.current
    val blurPx = with(density) { ProgressGlowBlur.toPx() }
    val baseBarHeightPx = with(density) { ProgressGlowThickness.toPx() }
    val scrubBarHeightPx = with(density) { ScrubProgressGlowThickness.toPx() }
    val paint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG) }
    val colorShader =
        remember(glowIntColors) {
            LinearGradient(
                0f,
                0f,
                1f,
                0f,
                glowIntColors,
                null,
                Shader.TileMode.CLAMP,
            )
        }
    val tipMaskShader =
        remember {
            LinearGradient(
                0f,
                0f,
                1f,
                0f,
                intArrayOf(
                    0xFFFFFFFF.toInt(),
                    0xF2FFFFFF.toInt(),
                    0x99FFFFFF.toInt(),
                    0x2EFFFFFF,
                    0x00FFFFFF,
                ),
                floatArrayOf(0f, 0.25f, 0.55f, 0.80f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
    val verticalFalloffShader =
        remember {
            LinearGradient(
                0f,
                0f,
                0f,
                1f,
                intArrayOf(
                    0x00FFFFFF,
                    0x1FFFFFFF,
                    0x66FFFFFF,
                    0xCCFFFFFF.toInt(),
                    0xFFFFFFFF.toInt(),
                ),
                floatArrayOf(0f, 0.28f, 0.56f, 0.82f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
    val colorMatrix = remember { android.graphics.Matrix() }
    val tipMatrix = remember { android.graphics.Matrix() }
    val verticalMatrix = remember { android.graphics.Matrix() }
    val combinedShader =
        remember(colorShader, tipMaskShader, verticalFalloffShader) {
            ComposeShader(
                ComposeShader(colorShader, tipMaskShader, PorterDuff.Mode.DST_IN),
                verticalFalloffShader,
                PorterDuff.Mode.DST_IN,
            )
        }

    LaunchedEffect(trackId, scrubbing) {
        snapshotFlow { progress().coerceIn(0f, 1f) }.collectLatest { target ->
            if (scrubbing) {
                animated.snapTo(target)
                return@collectLatest
            }
            val delta = abs(target - animated.value)
            when {
                delta < 0.0005f -> Unit
                delta < 0.05f -> animated.animateTo(target, tween(durationMillis = 250, easing = LinearEasing))
                else -> animated.animateTo(target, seekSpec)
            }
        }
    }

    Canvas(
        modifier =
            modifier
                .clearAndSetSemantics { }
                .graphicsLayer { this.alpha = alpha() }
                .vibraDamageBoundary(),
    ) {
        val fraction = animated.value.coerceIn(0f, 1f)
        if (fraction <= 0.001f || size.width <= 0f || size.height <= 0f) return@Canvas

        val emphasis = scrubEmphasisState.value.coerceIn(0f, 1.15f)
        val barHeightPx = baseBarHeightPx + (scrubBarHeightPx - baseBarHeightPx) * emphasis
        val glowBandHeight = barHeightPx + blurPx * 1.45f
        val topY = (size.height - glowBandHeight).coerceAtLeast(0f)
        val progressWidth = size.width * fraction
        val tipSpan = (blurPx * 1.55f).coerceAtLeast(1f)
        val tipStart = (progressWidth - tipSpan * 0.45f).coerceAtLeast(0f)
        val tipEnd = (progressWidth + tipSpan * 0.55f).coerceAtMost(size.width)
        val edgeAlpha = (fraction / 0.02f).coerceIn(0f, 1f)
        val peakAlpha = (0.85f + 0.15f * emphasis).coerceIn(0f, 1f)

        paint.alpha = (255f * peakAlpha * edgeAlpha).roundToInt().coerceIn(0, 255)
        colorMatrix.setScale(progressWidth.coerceAtLeast(1f), 1f)
        colorShader.setLocalMatrix(colorMatrix)

        tipMatrix.reset()
        tipMatrix.setScale((tipEnd - tipStart).coerceAtLeast(1f), 1f)
        tipMatrix.postTranslate(tipStart, 0f)
        tipMaskShader.setLocalMatrix(tipMatrix)

        verticalMatrix.reset()
        verticalMatrix.setScale(1f, (size.height - topY).coerceAtLeast(1f))
        verticalMatrix.postTranslate(0f, topY)
        verticalFalloffShader.setLocalMatrix(verticalMatrix)

        paint.shader = combinedShader
        drawIntoCanvas { canvas ->
            canvas.nativeCanvas.drawRect(
                0f,
                topY,
                tipEnd,
                size.height,
                paint,
            )
        }
    }
}

/** Keeps very dark (e.g. near-black) cover swatches legible against the dark dock pill. */
private fun liftForProgressGlow(color: Color): Color {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(color.toArgb(), hsl)
    if (hsl[2] < 0.34f) hsl[2] = 0.34f + (hsl[2] / 0.34f) * 0.10f
    return Color(ColorUtils.HSLToColor(hsl))
}

@Composable
private fun DockSearch(
    state: VibraDockState,
    haptics: VibraHaptics,
    onSearch: (String) -> Unit,
    reveal: () -> Float,
) {
    val searching = state.mode == DockMode.Search
    val reducedMotion = rememberReducedMotion()
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    LaunchedEffect(searching) {
        if (searching) {
            if (!reducedMotion) {
                withTimeoutOrNull(220L) {
                    snapshotFlow { reveal() }.first { it > KeyboardAfterReveal }
                }
            }
            withFrameNanos {}
            runCatching { focusRequester.requestFocus() }
            keyboard?.show()
        } else {
            keyboard?.hide()
        }
    }

    Row(modifier = Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        if (searching) {
            BasicTextField(
                value = state.query,
                onValueChange = { if (it.text.length <= MaxQueryLength) state.onQueryChanged(it) },
                singleLine = true,
                textStyle = MaterialTheme.typography.titleMedium.copy(color = VibraNoir.Accent),
                cursorBrush = SolidColor(VibraNoir.Accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions =
                    KeyboardActions(
                        onSearch = {
                            keyboard?.hide()
                            onSearch(state.query.text)
                        },
                    ),
                modifier =
                    Modifier
                        .weight(1f)
                        .padding(start = 20.dp, end = 4.dp)
                        .graphicsLayer {
                            alpha = if (reducedMotion) 1f else ((reveal() - 0.50f) / 0.50f).coerceIn(0f, 1f)
                        }.focusRequester(focusRequester),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (state.query.text.isEmpty()) {
                            Text(
                                text = stringResource(R.string.vibra_search_short_hint),
                                style = MaterialTheme.typography.bodyLarge,
                                color = VibraNoir.Secondary,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Clip,
                            )
                        }
                        inner()
                    }
                },
            )
        } else {
            Spacer(Modifier.weight(1f))
        }

        val actionDesc = stringResource(R.string.search)
        DockIcon(
            icon = VibraIcons.Search,
            description = actionDesc,
            haptics = haptics,
            width = if (searching) 58.dp else VibraDimens.DockHeight,
            height = VibraDimens.DockHeight,
            onClick = {
                when {
                    !searching -> {
                        haptics.toggle(on = true)
                        state.openSearch()
                    }

                    state.query.text.isNotBlank() -> {
                        keyboard?.hide()
                        onSearch(state.query.text)
                    }

                    else -> {
                        runCatching { focusRequester.requestFocus() }
                        keyboard?.show()
                    }
                }
            },
            hapticOnClick = searching,
        )
    }
}

@Composable
private fun DockIcon(
    icon: Int,
    description: String,
    haptics: VibraHaptics,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 44.dp,
    height: Dp = width,
    hapticOnClick: Boolean = true,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier =
            modifier
                .size(width = width, height = height)
                .interactiveSurface(CircleShape, interactionSource = interactionSource) {
                    if (hapticOnClick) haptics.press()
                    onClick()
                }.semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        val swap = rememberGlyphSwapSpecs()
        AnimatedContent(
            targetState = icon,
            transitionSpec = { swap.transform(0.5f) },
            label = "dockIcon",
        ) { glyph ->
            Icon(
                painter = painterResource(glyph),
                contentDescription = null,
                tint = VibraNoir.Accent,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

private class GlyphSwapSpecs(
    private val enterScale: FiniteAnimationSpec<Float>,
    private val fadeInSpec: FiniteAnimationSpec<Float>,
    private val fadeOutSpec: FiniteAnimationSpec<Float>,
    private val exitScale: FiniteAnimationSpec<Float>,
) {
    fun transform(scale: Float): ContentTransform =
        (fadeIn(fadeInSpec) + scaleIn(enterScale, initialScale = scale)) togetherWith
            (fadeOut(fadeOutSpec) + scaleOut(exitScale, targetScale = scale))
}

@Composable
private fun rememberGlyphSwapSpecs(): GlyphSwapSpecs {
    val enterScale = Liquid.spatial<Float>()
    val fadeInSpec = Liquid.effects<Float>()
    val fadeOutSpec = Liquid.effects<Float>(LiquidSpeed.Fast)
    val exitScale = Liquid.effects<Float>()
    return remember(enterScale, fadeInSpec, fadeOutSpec, exitScale) {
        GlyphSwapSpecs(enterScale, fadeInSpec, fadeOutSpec, exitScale)
    }
}

private val MaxPull = 40.dp
private const val CommitFraction = 0.62f
private const val SkipFlingVelocity = 1400f
private const val KeyboardAfterReveal = 0.55f
private const val MaxQueryLength = 200
private val ProgressGlowBlur = 7.dp
private val ProgressGlowThickness = 3.dp
private val ScrubProgressGlowThickness = 6.dp
private const val ScrubHoldTimeoutMs = 280L
private const val ScrubHapticSteps = 40
private const val ScrubVerticalScaleBoost = 0.06f
private val ScrubCancelDistance = 68.dp
