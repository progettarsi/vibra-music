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
import androidx.compose.animation.SizeTransform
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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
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
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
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
import app.vibra.ui.components.shadowBleedFor
import app.vibra.ui.components.vibraOuterShadow
import app.vibra.ui.components.vibraUnboundedShadowLayer
import app.vibra.ui.haptics.VibraHaptics
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.LiquidSheetState
import app.vibra.ui.motion.LiquidSpeed
import app.vibra.ui.motion.TapBounce
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.VibraPressScale
import app.vibra.ui.motion.vibraPressScale
import app.vibra.ui.motion.interactiveSurface
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.motion.rememberTapBounce
import app.vibra.ui.motion.tapBounceInput
import app.vibra.ui.motion.tapBounceLayer
import app.vibra.ui.player.LocalPlayerStyleSpec
import app.vibra.ui.player.MiniNowPlaying
import app.vibra.ui.player.artworkInMiniPlayer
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
import moe.rukamori.archivetune.models.resolvedArtistLine
import moe.rukamori.archivetune.ui.utils.resize

enum class DockMode { Browse, Search }

enum class SearchPhase { Idle, Typing, Results }

/** What the leading (left) dock button shows. */
@Immutable
sealed interface DockLeading {
    @Immutable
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

    internal var searchImpactNonce by mutableIntStateOf(0)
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
        val normalized = app.vibra.search.normalizeSearchWhitespace(rawQuery)
        if (normalized.isEmpty()) return
        query = TextFieldValue(normalized, TextRange(normalized.length))
        submittedQuery = normalized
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

    fun triggerSearchLandingImpact() {
        searchImpactNonce += 1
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

    internal fun restorePersistedState(
        mode: DockMode,
        queryText: String,
        selectionStart: Int,
        selectionEnd: Int,
        submittedQuery: String,
        searchPhase: SearchPhase,
    ) {
        val clampedStart = selectionStart.coerceIn(0, queryText.length)
        val clampedEnd = selectionEnd.coerceIn(0, queryText.length)
        this.mode = mode
        this.query = TextFieldValue(queryText, TextRange(clampedStart, clampedEnd))
        this.submittedQuery = submittedQuery
        this.searchPhase = searchPhase
    }

    companion object {
        val Saver: Saver<VibraDockState, Any> =
            listSaver(
                save = { state ->
                    listOf(
                        state.mode.name,
                        state.query.text,
                        state.query.selection.start,
                        state.query.selection.end,
                        state.submittedQuery,
                        state.searchPhase.name,
                    )
                },
                restore = { saved ->
                    val modeName = saved.getOrNull(0) as? String
                    val queryText = (saved.getOrNull(1) as? String).orEmpty()
                    val selStart = (saved.getOrNull(2) as? Int) ?: queryText.length
                    val selEnd = (saved.getOrNull(3) as? Int) ?: queryText.length
                    val submitted = (saved.getOrNull(4) as? String).orEmpty()
                    val phaseName = saved.getOrNull(5) as? String
                    val restoredMode =
                        DockMode.entries.firstOrNull { it.name == modeName } ?: DockMode.Browse
                    val restoredPhase =
                        SearchPhase.entries.firstOrNull { it.name == phaseName } ?: SearchPhase.Idle
                    VibraDockState().apply {
                        restorePersistedState(
                            mode = restoredMode,
                            queryText = queryText,
                            selectionStart = selStart,
                            selectionEnd = selEnd,
                            submittedQuery = submitted,
                            searchPhase = restoredPhase,
                        )
                    }
                },
            )
    }
}

@Composable
fun rememberVibraDockState(): VibraDockState =
    rememberSaveable(saver = VibraDockState.Saver) { VibraDockState() }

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
            text = track.resolvedArtistLine(),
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
    onLeadingButtonBounds: (Rect?) -> Unit = {},
    onSearchButtonBounds: (Rect?) -> Unit = {},
    miniPlayerOnly: Boolean = false,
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
    val hideSidePills = scrubbing || (miniPlayerOnly && !searching)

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
    // Critically damped, zero-bounce progress states driving the single-pass Dock Layout.
    val dockLayoutSpec = VibraMotion.dockSearch<Float>()
    val searchProgressState =
        animateFloatAsState(
            targetValue = if (searching) 1f else 0f,
            animationSpec = dockLayoutSpec,
            label = "dockSearchProgress",
        )
    val confirmProgressState =
        animateFloatAsState(
            targetValue = if (confirming) 1f else 0f,
            animationSpec = dockLayoutSpec,
            label = "dockConfirmProgress",
        )
    val sideHiddenProgressState =
        animateFloatAsState(
            targetValue = if (hideSidePills) 1f else 0f,
            animationSpec = dockLayoutSpec,
            label = "dockSideHiddenProgress",
        )
    val searchProgress: () -> Float = { searchProgressState.value }

    // Conditional glass rim on Leading pill: hidden when showing a profile photo in Browse so the
    // avatar fills 100% of the circle, smoothly restored for Settings, missing photo, or Search `X`.
    val hasProfilePhoto = leading is DockLeading.Profile && !leading.avatarUrl.isNullOrBlank()
    val browseBorderAlphaState =
        animateFloatAsState(
            targetValue = if (hasProfilePhoto) 0f else 1f,
            animationSpec = Liquid.effects(LiquidSpeed.Fast),
            label = "dockLeadingBorderAlpha",
        )
    val surfaceStrokeColor = VibraTheme.colors.surfaceStroke

    // Impact squash (0.93 -> 1) + 5 dp outward nudge on siblings (read only in graphicsLayer)
    val impactAnim = remember { Animatable(0f) }
    LaunchedEffect(state.impactNonce) {
        if (state.impactNonce > 0 && !reducedMotion) {
            impactAnim.snapTo(1f)
            impactAnim.animateTo(0f, VibraMotion.landSpec(false))
        }
    }

    // Search pill elastic bounce on Mood return flight landing (read only in graphicsLayer)
    val searchImpactAnim = remember { Animatable(0f) }
    LaunchedEffect(state.searchImpactNonce) {
        if (state.searchImpactNonce > 0 && !reducedMotion) {
            searchImpactAnim.snapTo(1f)
            searchImpactAnim.animateTo(0f, VibraMotion.landSpec(false))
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

    val isSearchMorphing by remember { derivedStateOf { searchProgressState.value in 0.005f..0.995f } }
    val isConfirmMorphing by remember { derivedStateOf { confirmProgressState.value in 0.005f..0.995f } }
    val isSideHiddenMorphing by remember { derivedStateOf { sideHiddenProgressState.value in 0.005f..0.995f } }
    val isScrubExpanded by remember { derivedStateOf { scrubExpandState.value > 0.01f } }
    val isImpactActive by remember { derivedStateOf { impactAnim.value > 0.01f } }
    val isSearchImpactActive by remember { derivedStateOf { searchImpactAnim.value > 0.01f } }
    val isMorphing =
        isSearchMorphing ||
            isConfirmMorphing ||
            isSideHiddenMorphing ||
            confirming ||
            scrubbing ||
            isScrubExpanded ||
            isImpactActive ||
            isSearchImpactActive

    val showLeadingBrowse by remember { derivedStateOf { searchProgressState.value < 0.99f } }
    val showLeadingClose by remember { derivedStateOf { searchProgressState.value > 0.01f } }
    val searchPillHidden = confirming || hideSidePills

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val dockWidthPx = with(density) { maxWidth.toPx() }
        val sideExitSlidePx = with(density) { (VibraDimens.DockHeight + VibraDimens.DockGap + VibraDimens.Gutter).toPx() }
        val miniPlayerOriginInRoot = remember { DockOffsetHolder() }

        DisposableEffect(hideSidePills, searching) {
            if (hideSidePills || searching) {
                onLeadingButtonBounds(null)
                onSearchButtonBounds(null)
            }
            onDispose {
                onLeadingButtonBounds(null)
                onSearchButtonBounds(null)
            }
        }
        DisposableEffect(confirming) {
            if (confirming) onSearchButtonBounds(null)
            onDispose {}
        }

        val dockShadowBleed = shadowBleedFor(VibraElevation.Level2)

        // Single-pass zero-Lookahead Layout: computes exact 3-pill bounds from critically damped
        // progress states with zero double-measure, zero overshoot, and zero per-frame recomposition.
        Layout(
            modifier = Modifier.fillMaxWidth().height(VibraDimens.DockHeight),
            content = {
                // ── Leading pill: Profile / Settings in Browse, morphs smoothly into × in Search ──
                val closeSearchDesc = stringResource(R.string.vibra_close_search)
                val browseLeadingDesc =
                    stringResource(if (leading is DockLeading.Settings) R.string.settings else R.string.account)
                val leadingInteractionSource = remember { MutableInteractionSource() }
                val leadingBounce = rememberTapBounce()
                Box(
                    modifier =
                        Modifier
                            .layoutId("leading")
                            .then(if (hideSidePills) Modifier.clearAndSetSemantics {} else Modifier)
                            .vibraUnboundedShadowLayer(bleed = dockShadowBleed) {
                                val layoutAlpha =
                                    DockTransitionMath.leadingLayoutAlpha(
                                        sideHiddenProgress = sideHiddenProgressState.value,
                                        searchProgress = searchProgressState.value,
                                    )
                                val exitPose =
                                    DockTransitionMath.dockSideExitPose(
                                        playerProgress = playerProgress(),
                                        slideDistancePx = sideExitSlidePx,
                                        isLeading = true,
                                    )
                                translationX = -5.dp.toPx() * impactAnim.value + exitPose.translationXPx
                                scaleX = exitPose.scale
                                scaleY = exitPose.scale
                                alpha = layoutAlpha * exitPose.alpha
                            }.tapBounceLayer(leadingBounce)
                            .vibraOuterShadow(VibraElevation.Level2, CircleShape, isMorphing = isMorphing)
                            .vibraGlassSurface(
                                shape = CircleShape,
                                blurRadius = VibraBlurTokens.DockBlur,
                                tint = VibraTheme.colors.floatingSurface,
                                fallbackTint = VibraTheme.colors.floatingSurfaceFallback,
                                strokeColor = Color.Transparent,
                            ).drawWithCache {
                                val strokeWidthPx = 1.dp.toPx()
                                val strokeStyle = Stroke(width = strokeWidthPx)
                                val borderRadius = (size.minDimension - strokeWidthPx).coerceAtLeast(0f) * 0.5f
                                onDrawWithContent {
                                    drawContent()
                                    val borderAlpha = maxOf(browseBorderAlphaState.value, searchProgressState.value).coerceIn(0f, 1f)
                                    if (borderAlpha > 0.001f) {
                                        drawCircle(
                                            color = surfaceStrokeColor.copy(alpha = surfaceStrokeColor.alpha * borderAlpha),
                                            radius = borderRadius,
                                            style = strokeStyle,
                                        )
                                    }
                                }
                            }.onPlaced { coords ->
                                if (!searching && !hideSidePills && searchProgressState.value < 0.01f && coords.isAttached) {
                                    onLeadingButtonBounds(coords.boundsInWindow())
                                }
                            }.clip(CircleShape)
                            .tapBounceInput(leadingBounce, enabled = !hideSidePills)
                            .clickable(
                                interactionSource = leadingInteractionSource,
                                indication = ripple(),
                                enabled = !hideSidePills,
                                role = Role.Button,
                            ) {
                                haptics.press()
                                if (searching) state.closeSearch() else onLeadingClick()
                            }.semantics {
                                contentDescription = if (searching) closeSearchDesc else browseLeadingDesc
                            },
                    contentAlignment = Alignment.Center,
                ) {
                    if (showLeadingBrowse) {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        val morph =
                                            DockTransitionMath.leadingMorphPose(
                                                searchProgress = searchProgressState.value,
                                                rotateBrowseIcon = !hasProfilePhoto,
                                            )
                                        alpha = morph.browseAlpha
                                        scaleX = morph.browseScale
                                        scaleY = morph.browseScale
                                        rotationZ = morph.browseRotationDeg
                                    },
                            contentAlignment = Alignment.Center,
                        ) {
                            DockLeadingContent(leading = leading)
                        }
                    }
                    if (showLeadingClose) {
                        Icon(
                            painter = painterResource(VibraIcons.Close),
                            contentDescription = null,
                            tint = VibraNoir.Accent,
                            modifier =
                                Modifier
                                    .size(24.dp)
                                    .graphicsLayer {
                                        val morph =
                                            DockTransitionMath.leadingMorphPose(
                                                searchProgress = searchProgressState.value,
                                                rotateBrowseIcon = false,
                                            )
                                        alpha = morph.closeAlpha
                                        scaleX = morph.closeScale
                                        scaleY = morph.closeScale
                                        rotationZ = morph.closeRotationDeg
                                    },
                        )
                    }
                }

                // ── Mini-player pill (retracts into 60 dp Play/Pause circle during Search,
                //    expands rightward over Search for Undo confirmation, or full width for Scrub) ──
                val miniBounce = rememberTapBounce()
                Box(
                    modifier =
                        Modifier
                            .layoutId("mini")
                            .zIndex(if (scrubbing || isScrubExpanded || confirming || isConfirmMorphing) 1f else 0f)
                            .vibraUnboundedShadowLayer(bleed = dockShadowBleed) {
                                val impactScale = 1f - 0.07f * impactAnim.value
                                scaleX = impactScale
                                scaleY = impactScale * (1f + ScrubVerticalScaleBoost * scrubExpandState.value)
                                alpha = DockTransitionMath.dockMiniPlayerShellAlpha(playerProgress())
                            }.tapBounceLayer(miniBounce)
                            .vibraOuterShadow(VibraElevation.Level2, CircleShape, isMorphing = isMorphing)
                            .vibraGlassSurface(
                                shape = CircleShape,
                                blurRadius = VibraBlurTokens.DockBlur,
                                tint = VibraTheme.colors.floatingSurface,
                                fallbackTint = VibraTheme.colors.floatingSurfaceFallback,
                            ).onPlaced { coords ->
                                miniPlayerOriginInRoot.value = coords.positionInRoot()
                                if (!scrubbing &&
                                    scrubExpandState.value < 0.01f &&
                                    !searching &&
                                    searchProgressState.value < 0.01f &&
                                    !confirming &&
                                    confirmProgressState.value < 0.01f
                                ) {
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
                            searchProgress = searchProgress,
                            swipe = swipe,
                            scrub = scrub,
                            bounce = miniBounce,
                            canSeek = canSeek,
                            dockWidthPx = { dockWidthPx },
                            pillOriginInRoot = { miniPlayerOriginInRoot.value },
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

                // ── Search pill (expands leftward cleanly on searchProgress 0 -> 1;
                //    slides smoothly off right at fixed 60 dp width during Undo / Scrub / Settings) ──
                val searchBounce = rememberTapBounce()
                Box(
                    modifier =
                        Modifier
                            .layoutId("search")
                            .then(if (searchPillHidden) Modifier.clearAndSetSemantics {} else Modifier)
                            .vibraUnboundedShadowLayer(bleed = dockShadowBleed) {
                                val layoutAlpha =
                                    DockTransitionMath.searchLayoutAlpha(
                                        confirmProgress = confirmProgressState.value,
                                        sideHiddenProgress = sideHiddenProgressState.value,
                                        searchProgress = searchProgressState.value,
                                    )
                                val exitPose =
                                    DockTransitionMath.dockSideExitPose(
                                        playerProgress = playerProgress(),
                                        slideDistancePx = sideExitSlidePx,
                                        isLeading = false,
                                    )
                                val bounce = searchImpactAnim.value
                                val searchScale = (1f - 0.10f * bounce) * exitPose.scale
                                translationX = 5.dp.toPx() * impactAnim.value + exitPose.translationXPx
                                scaleX = searchScale
                                scaleY = searchScale
                                alpha = layoutAlpha * exitPose.alpha
                            }.tapBounceLayer(searchBounce)
                            .vibraOuterShadow(VibraElevation.Level2, CircleShape, isMorphing = isMorphing)
                            .vibraGlassSurface(
                                shape = CircleShape,
                                blurRadius = VibraBlurTokens.DockBlur,
                                tint = VibraTheme.colors.floatingSurface,
                                fallbackTint = VibraTheme.colors.floatingSurfaceFallback,
                            ).onPlaced { coords ->
                                if (!searching && !searchPillHidden && searchProgressState.value < 0.01f && coords.isAttached) {
                                    onSearchButtonBounds(coords.boundsInWindow())
                                }
                            },
                ) {
                    DockSearch(
                        state = state,
                        haptics = haptics,
                        onSearch = onSearch,
                        searchProgress = searchProgress,
                        pillBounce = searchBounce,
                        enabled = !searchPillHidden,
                    )
                }
            },
        ) { measurables, constraints ->
            val pillSizePx = VibraDimens.DockHeight.roundToPx()
            val gapPx = VibraDimens.DockGap.roundToPx()
            val totalW = constraints.maxWidth.coerceAtLeast(pillSizePx)
            val geom =
                DockTransitionMath.computeLayout(
                    totalWidthPx = totalW,
                    pillSizePx = pillSizePx,
                    gapPx = gapPx,
                    searchProgress = searchProgressState.value,
                    confirmProgress = confirmProgressState.value,
                    sideHiddenProgress = sideHiddenProgressState.value,
                )
            val leadingPlaceable =
                measurables.first { it.layoutId == "leading" }.measure(Constraints.fixed(geom.leadingWidth, pillSizePx))
            val miniPlaceable =
                measurables.first { it.layoutId == "mini" }.measure(Constraints.fixed(geom.miniWidth, pillSizePx))
            val searchPlaceable =
                measurables.first { it.layoutId == "search" }.measure(Constraints.fixed(geom.searchWidth, pillSizePx))
            layout(totalW, pillSizePx) {
                leadingPlaceable.placeRelative(geom.leadingX, 0)
                searchPlaceable.placeRelative(geom.searchX, 0)
                miniPlaceable.placeRelative(geom.miniX, 0)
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
            val haptics = rememberVibraHaptics()
            val undoInteraction = remember { MutableInteractionSource() }
            val undoPressed by undoInteraction.collectIsPressedAsState()
            Text(
                text = confirmation.undoLabel,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = VibraNoir.Accent,
                modifier =
                    Modifier
                        .vibraPressScale(undoPressed, VibraPressScale.Card)
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = undoInteraction,
                            indication = null,
                            role = Role.Button,
                            onClick = {
                                haptics.press()
                                onUndo()
                            },
                        )
                        .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun DockLeadingContent(leading: DockLeading) {
    val avatarFlight = LocalAvatarFlight.current
    val leadingFadeSpec = VibraMotion.fadeFast<Float>()
    AnimatedContent(
        targetState = leading,
        contentKey = { it is DockLeading.Settings },
        transitionSpec = {
            (fadeIn(leadingFadeSpec) togetherWith fadeOut(leadingFadeSpec)).using(SizeTransform(clip = false))
        },
        label = "dockLeading",
    ) { slot ->
        when (slot) {
            is DockLeading.Profile ->
                if (!slot.avatarUrl.isNullOrBlank()) {
                    VibraArtwork(
                        url = slot.avatarUrl,
                        shape = CircleShape,
                        sizePx = 180,
                        fallbackIcon = VibraIcons.User,
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    alpha = if (avatarFlight?.flying() == true) 0f else 1f
                                },
                    )
                } else {
                    Icon(
                        painter = painterResource(VibraIcons.User),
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
    searchProgress: () -> Float,
    swipe: MiniPlayerSwipe,
    scrub: MiniPlayerScrub,
    bounce: TapBounce,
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
        titleScroll.reset()
    }

    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val cancelVerticalPx = with(density) { ScrubCancelDistance.toPx() }
    val swipeSpring = Liquid.spatial<Float>(LiquidSpeed.Default)
    var pillWidthPx by remember { mutableFloatStateOf(0f) }
    val latestOnSkipNext by androidx.compose.runtime.rememberUpdatedState(onSkipNext)
    val latestOnSkipPrevious by androidx.compose.runtime.rememberUpdatedState(onSkipPrevious)
    val latestCanSkipNext by androidx.compose.runtime.rememberUpdatedState(nowPlaying.canSkipNext)
    val latestCanSkipPrevious by androidx.compose.runtime.rememberUpdatedState(nowPlaying.canSkipPrevious)
    val latestOnSeekToFraction by androidx.compose.runtime.rememberUpdatedState(onSeekToFraction)
    val latestPlaybackProgress by androidx.compose.runtime.rememberUpdatedState(playbackProgress)
    val latestDockWidthPx by androidx.compose.runtime.rememberUpdatedState(dockWidthPx)
    val latestPillOriginInRoot by androidx.compose.runtime.rememberUpdatedState(pillOriginInRoot)

    LaunchedEffect(compact) {
        if (compact && swipe.offsetPx != 0f) swipe.reset()
    }
    androidx.compose.runtime.DisposableEffect(swipe, scrub, playerSheet) {
        onDispose {
            if (swipe.offsetPx != 0f) swipe.reset()
            if (scrub.active) scrub.end()
            playerSheet.settleIfDragged(0f)
        }
    }

    val showProgressBar by remember(searchProgress) {
        derivedStateOf { DockTransitionMath.miniPlayerDetailsAlpha(searchProgress()) > 0.01f }
    }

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
            compact -> stringResource(if (nowPlaying.isPlaying) R.string.pause else R.string.play)
            else -> stringResource(R.string.vibra_open_player)
        }

    val miniInteractionSource = remember { MutableInteractionSource() }
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .onSizeChanged { pillWidthPx = it.width.toFloat() }
                .clip(CircleShape)
                .tapBounceInput(bounce, enabled = !scrub.active)
                .clickable(
                    interactionSource = miniInteractionSource,
                    indication = if (scrub.active) null else ripple(),
                    role = Role.Button,
                ) {
                    if (scrub.active) return@clickable
                    haptics.press()
                    when {
                        !hasMedia -> onStartForYouMix()
                        nowPlaying.hasError -> onRetryPlayback()
                        compact -> onPlayPause()
                        else -> playerSheet.expand()
                    }
                }.semantics { contentDescription = openDescription }
                .pointerInput(compact, hasMedia, seekEnabled) {
                    if (compact || !hasMedia) return@pointerInput
                    val touchSlop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var lockedAxis = MiniPlayerDragAxis.NONE
                        var enteredScrub = false
                        var slop: PointerInputChange? = null

                        if (seekEnabled) {
                            val result =
                                withTimeoutOrNull(ScrubHoldTimeoutMs) {
                                    awaitTouchSlopOrCancellation(down.id) { change, over ->
                                        lockedAxis = MiniPlayerGestureMath.lockAxisAfterSlop(over.x, over.y)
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
                                    lockedAxis = MiniPlayerGestureMath.lockAxisAfterSlop(over.x, over.y)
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
                        var verticalTickFired = false
                        swipe.raw = 0f
                        if (lockedAxis == MiniPlayerDragAxis.HORIZONTAL) swipe.startDrag()
                        var completed = false
                        try {
                            drag(dragStart.id) { change ->
                                tracker.addPosition(change.uptimeMillis, change.position)
                                val delta = change.positionChange()
                                change.consume()
                                if (lockedAxis == MiniPlayerDragAxis.HORIZONTAL) {
                                    swipe.raw += delta.x
                                    val effectiveWidth = pillWidthPx.takeIf { it > 0f } ?: latestDockWidthPx().coerceAtLeast(1f)
                                    val hasTarget = if (swipe.raw < 0f) latestCanSkipNext else latestCanSkipPrevious
                                    val pulled =
                                        MiniPlayerGestureMath.computeHorizontalPull(
                                            rawDeltaPx = swipe.raw,
                                            pillWidthPx = effectiveWidth,
                                            hasTargetInDirection = hasTarget,
                                        )
                                    swipe.dragTo(pulled)
                                    val beyond =
                                        MiniPlayerGestureMath.isBeyondCommitThreshold(
                                            offsetPx = pulled,
                                            pillWidthPx = effectiveWidth,
                                            hasTargetInDirection = hasTarget,
                                        )
                                    if (beyond != crossed) {
                                        crossed = beyond
                                        if (beyond) haptics.tick()
                                    }
                                } else {
                                    playerSheet.dragBy(delta.y)
                                    if (!verticalTickFired &&
                                        playerSheet.progress >= MiniPlayerGestureMath.VERTICAL_EXPAND_HAPTIC_PROGRESS
                                    ) {
                                        verticalTickFired = true
                                        haptics.tick()
                                    }
                                }
                            }
                            completed = true
                        } finally {
                            if (lockedAxis == MiniPlayerDragAxis.HORIZONTAL) {
                                if (completed) {
                                    val velocity = tracker.calculateVelocity().x
                                    val effectiveWidth = pillWidthPx.takeIf { it > 0f } ?: latestDockWidthPx().coerceAtLeast(1f)
                                    val forward = swipe.offsetPx < 0f
                                    val hasTarget = if (forward) latestCanSkipNext else latestCanSkipPrevious
                                    val committed =
                                        MiniPlayerGestureMath.shouldCommitHorizontalSwipe(
                                            offsetPx = swipe.offsetPx,
                                            velocityPxPerSec = velocity,
                                            pillWidthPx = effectiveWidth,
                                            hasTargetInDirection = hasTarget,
                                        )
                                    if (committed) {
                                        if (!crossed) haptics.tick()
                                        swipe.lastDirection = if (forward) -1 else 1
                                        if (forward) latestOnSkipNext() else latestOnSkipPrevious()
                                    }
                                    swipe.settleToRest(scope, swipeSpring, initialVelocity = velocity * 0.25f)
                                } else {
                                    swipe.settleToRest(scope, swipeSpring, initialVelocity = 0f)
                                }
                            } else {
                                val velocityY = if (completed) tracker.calculateVelocity().y else 0f
                                playerSheet.settleIfDragged(velocityY)
                            }
                        }
                    }
                },
    ) {
        if (hasMedia && metadata != null && showProgressBar) {
            val showingScrub = scrub.active && !scrub.cancelled
            MiniPlayerProgressBar(
                trackId = metadata.id,
                artworkUrl = metadata.thumbnailUrl,
                progress = { if (showingScrub) scrub.fraction else playbackProgress() },
                scrubbing = showingScrub,
                alpha = {
                    DockTransitionMath.miniPlayerDetailsAlpha(searchProgress()) *
                        DockTransitionMath.miniPlayerProgressLandingAlpha(playerProgress())
                },
                modifier = Modifier.matchParentSize(),
            )
        }
        Row(
            modifier =
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val offset = swipe.offsetPx
                        translationX = offset
                        alpha = MiniPlayerGestureMath.computeDragAlpha(offset, pillWidthPx)
                    }.padding(horizontal = MiniPlayerGeometry.CookieInset),
            verticalAlignment = Alignment.CenterVertically,
        ) {
        Box(
            modifier =
                Modifier
                    .size(MiniPlayerGeometry.CookieSize)
                    .graphicsLayer {
                        alpha =
                            if (!hasMedia || metadata == null || artworkInMiniPlayer(playerProgress())) {
                                1f
                            } else {
                                0f
                            }
                    },
            contentAlignment = Alignment.Center,
        ) {
            if (!hasMedia || metadata == null) {
                // Empty state: #1F1F21 circle + Vibra wave logo
                Box(
                    modifier =
                        Modifier
                            .matchParentSize()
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
            } else {
                val playerStyle = LocalPlayerStyleSpec.current
                val isCircularMini = playerStyle.isCircularMiniPlayer
                // Active media cover: Vibra keeps Cookie12Sided, Classic uses static CircleShape matching ArtworkFlightScene.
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
                    spinActive = { !isCircularMini && artworkInMiniPlayer(playerProgress()) },
                    circularStatic = isCircularMini,
                    morphPlayPauseIcon = playerStyle.morphPlayPauseIcon,
                    modifier = Modifier.graphicsLayer { alpha = if (nowPlaying.isOfflineUnavailable) 0.45f else 1f },
                )
                when {
                    nowPlaying.hasError -> {
                        Box(
                            modifier =
                                Modifier
                                    .matchParentSize()
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.45f)),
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
        }

        val slide = Liquid.spatial<IntOffset>()
        val fadeInSpec = Liquid.effects<Float>()
        val fadeOutSpec = Liquid.effects<Float>(LiquidSpeed.Fast)
        AnimatedContent(
            targetState = metadata.takeIf { hasMedia },
            contentKey = { it?.id },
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
                        alpha =
                            if (playerProgress() > 0.001f) {
                                0f
                            } else {
                                DockTransitionMath.miniPlayerDetailsAlpha(searchProgress())
                            }
                    }.semantics {
                        if (compact) hideFromAccessibility()
                    },
        ) { track ->
            Column(modifier = Modifier.fillMaxWidth()) {
                VibraMarquee(
                    text = track?.title ?: stringResource(R.string.vibra_tap_to_play),
                    style = MaterialTheme.typography.titleMedium,
                    color = VibraNoir.Accent.copy(alpha = if (track != null && nowPlaying.isOfflineUnavailable) 0.45f else 1f),
                    modifier = Modifier.fillMaxWidth(),
                    scroll = track?.let { current -> titleScroll.takeIf { current.id == metadata?.id } },
                    paused = { playerSheet.isOpenOrOpening || searchProgress() > 0.01f },
                    home = { MiniPlayerGeometry.titleHome(playerProgress()) },
                )
                val subtitle =
                    when {
                        track == null -> stringResource(R.string.vibra_start_for_you_mix)
                        nowPlaying.hasError -> stringResource(R.string.vibra_tap_to_retry)
                        nowPlaying.isOfflineUnavailable -> stringResource(R.string.vibra_not_available_offline)
                        showBuffering -> stringResource(R.string.vibra_loading)
                        else -> track.resolvedArtistLine()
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
    val glowReachPx = with(density) { ProgressGlowBlur.toPx() }
    val tipSpanPx = with(density) { ProgressTipSpan.toPx() }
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
                    0xEBFFFFFF.toInt(),
                    0x8CFFFFFF.toInt(),
                    0x24FFFFFF,
                    0x00FFFFFF,
                ),
                floatArrayOf(0f, 0.30f, 0.62f, 0.85f, 1f),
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
                    0x1AFFFFFF,
                    0x73FFFFFF,
                    0xE0FFFFFF.toInt(),
                    0xFFFFFFFF.toInt(),
                ),
                floatArrayOf(0f, 0.35f, 0.62f, 0.80f, 1f),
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
                .vibraDamageBoundary(),
    ) {
        val visibilityAlpha = alpha().coerceIn(0f, 1f)
        val fraction = animated.value.coerceIn(0f, 1f)
        if (visibilityAlpha <= 0.001f || fraction <= 0.001f || size.width <= 0f || size.height <= 0f) return@Canvas

        val emphasis = scrubEmphasisState.value.coerceIn(0f, 1.15f)
        val barHeightPx = baseBarHeightPx + (scrubBarHeightPx - baseBarHeightPx) * emphasis
        val glowBandHeight = barHeightPx + glowReachPx * (1f + 0.45f * emphasis)
        val topY = (size.height - glowBandHeight).coerceAtLeast(0f)
        val progressWidth =
            DockTransitionMath.miniPlayerProgressWidthPx(
                fraction = fraction,
                pillWidthPx = size.width,
                pillHeightPx = size.height,
            )
        val tipSpan = (tipSpanPx * (1f + 0.35f * emphasis)).coerceAtLeast(1f)
        val tipStart = (progressWidth - tipSpan * 0.45f).coerceAtLeast(0f)
        val tipEnd = (progressWidth + tipSpan * 0.55f).coerceAtMost(size.width)
        val edgeAlpha = DockTransitionMath.miniPlayerProgressEdgeAlpha(fraction)
        val peakAlpha = (0.88f + 0.12f * emphasis).coerceIn(0f, 1f)

        paint.alpha = (255f * peakAlpha * edgeAlpha * visibilityAlpha).roundToInt().coerceIn(0, 255)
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
    searchProgress: () -> Float,
    pillBounce: TapBounce,
    enabled: Boolean = true,
) {
    val searching = state.mode == DockMode.Search
    val reducedMotion = rememberReducedMotion()
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val showTextField by remember(searching, searchProgress) {
        derivedStateOf { searching || searchProgress() > 0.05f }
    }

    LaunchedEffect(searching) {
        if (searching && state.searchPhase != SearchPhase.Results) {
            if (!reducedMotion) {
                withTimeoutOrNull(260L) {
                    snapshotFlow { searchProgress() }.first { it >= KeyboardAfterReveal }
                }
            }
            withFrameNanos {}
            runCatching { focusRequester.requestFocus() }
            keyboard?.show()
        } else if (!searching) {
            focusManager.clearFocus(force = true)
            keyboard?.hide()
        }
    }

    Row(modifier = Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        if (showTextField) {
            BasicTextField(
                value = state.query,
                onValueChange = { if (searching) state.onQueryChanged(app.vibra.search.sanitizeSearchInput(it, MaxQueryLength)) },
                enabled = searching && enabled,
                readOnly = !searching,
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
                        .padding(start = 16.dp, end = 0.dp)
                        .graphicsLayer {
                            alpha =
                                if (reducedMotion) {
                                    if (searching) 1f else 0f
                                } else {
                                    DockTransitionMath.searchFieldRevealAlpha(searchProgress())
                                }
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

        if (searching && state.query.text.isNotEmpty()) {
            val clearDesc = stringResource(R.string.vibra_clear_search)
            val clearInteractionSource = remember { MutableInteractionSource() }
            Box(
                modifier =
                    Modifier
                        .size(48.dp)
                        .graphicsLayer {
                            alpha =
                                if (reducedMotion) {
                                    1f
                                } else {
                                    DockTransitionMath.searchFieldRevealAlpha(searchProgress())
                                }
                        }.interactiveSurface(
                            shape = CircleShape,
                            enabled = enabled,
                            interactionSource = clearInteractionSource,
                        ) {
                            haptics.press()
                            state.onQueryChanged(androidx.compose.ui.text.input.TextFieldValue())
                            runCatching { focusRequester.requestFocus() }
                            keyboard?.show()
                        }.semantics { contentDescription = clearDesc },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(VibraIcons.Close),
                    contentDescription = null,
                    tint = VibraNoir.Secondary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        val actionDesc = stringResource(R.string.search)
        DockIcon(
            icon = VibraIcons.Search,
            description = actionDesc,
            haptics = haptics,
            width = if (searching) 48.dp else VibraDimens.DockHeight,
            height = if (searching) 48.dp else VibraDimens.DockHeight,
            modifier = Modifier.padding(end = if (searching) 6.dp else 0.dp),
            pillBounce = if (!searching) pillBounce else null,
            enabled = enabled,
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
    pillBounce: TapBounce? = null,
    enabled: Boolean = true,
    hapticOnClick: Boolean = true,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val clickAction = {
        if (hapticOnClick) haptics.press()
        onClick()
    }
    Box(
        modifier =
            modifier
                .size(width = width, height = height)
                .then(
                    if (pillBounce != null) {
                        Modifier
                            .clip(CircleShape)
                            .tapBounceInput(pillBounce, enabled = enabled)
                            .clickable(
                                interactionSource = interactionSource,
                                indication = ripple(),
                                enabled = enabled,
                                role = Role.Button,
                                onClick = clickAction,
                            )
                    } else {
                        Modifier.interactiveSurface(
                            CircleShape,
                            enabled = enabled,
                            interactionSource = interactionSource,
                            onClick = clickAction,
                        )
                    },
                ).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        val swap = rememberGlyphSwapSpecs()
        AnimatedContent(
            targetState = icon,
            transitionSpec = { swap.transform(0.5f).using(SizeTransform(clip = false)) },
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

private class DockOffsetHolder(
    var value: Offset = Offset.Zero,
)

private const val KeyboardAfterReveal = 0.85f
private const val MaxQueryLength = 200
private val ProgressGlowBlur = 2.5.dp
private val ProgressTipSpan = 6.dp
private val ProgressGlowThickness = 2.dp
private val ScrubProgressGlowThickness = 3.5.dp
private const val ScrubHoldTimeoutMs = 280L
private const val ScrubHapticSteps = 40
private const val ScrubVerticalScaleBoost = 0.06f
private val ScrubCancelDistance = 68.dp
