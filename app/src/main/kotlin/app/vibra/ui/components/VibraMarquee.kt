/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import app.vibra.ui.motion.rememberReducedMotion

/**
 * Single-line text that scrolls only when it does not fit (mini-player and player titles).
 *
 * Behaviour:
 *  - Fits: plain text, no fades, no motion.
 *  - Overflows: rests for [initialDelayMillis], then scrolls at about [velocity] (easing
 *    in and out, so it never jerks into motion) until a second copy (after [gap]) reaches
 *    the start, rests again, and so on.
 *  - Edge fades are dynamic: the trailing fade is shown whenever text continues past the
 *    edge; the leading fade grows with the distance the text has travelled (it is fully on
 *    only once a whole fade width has slid under the edge) and shrinks the same way as the
 *    copy arrives — so a still title is never cut on the left and the fade never pops.
 *
 * Fades are alpha masks (DstOut on an offscreen layer), so they work on any background.
 *
 * Two copies of one text can share a [scroll]: one drives it, the other ([follow]) only
 * shows it, so swapping one copy for the other mid-scroll never jumps. [paused] holds the
 * scroll where it is (it resumes from there). [home] draws the text that fraction of the
 * way back to its start (by the shorter way: the copy sits exactly where the start was),
 * so a gesture can bring it home step by step; once paused and fully home, the scroll is
 * reset to the start for good.
 */
@Composable
fun VibraMarquee(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight? = null,
    fadeWidth: Dp = 20.dp,
    gap: Dp = 56.dp,
    velocity: Dp = 26.dp,
    initialDelayMillis: Long = 2_200,
    scroll: MarqueeScroll? = null,
    follow: Boolean = false,
    driveWhenIdle: Boolean = false,
    paused: () -> Boolean = { false },
    home: () -> Float = { 0f },
) {
    val density = LocalDensity.current
    val animationsDisabled =
        rememberReducedMotion() ||
            !LocalChromeBlurEnabled.current ||
            LocalSharedBlurFrozen.current ||
            !app.vibra.ui.motion.LocalAmbientMotion.current
    var textWidth by remember { mutableIntStateOf(0) }
    var containerWidth by remember { mutableIntStateOf(0) }
    val ownProgress = remember(text) { Animatable(0f) }
    val progress = scroll?.progress ?: ownProgress
    val currentProgress by rememberUpdatedState(progress)
    val gapPx = with(density) { gap.toPx() }
    val overflow by remember { derivedStateOf { textWidth > containerWidth && containerWidth > 0 } }
    val isPaused by rememberUpdatedState(paused)
    val homeFraction by rememberUpdatedState(home)
    // Primary (non-following) marquees advertise when they are actively driving [scroll],
    // so narrower followers with [driveWhenIdle] = true can sync when the primary overflows
    // and seamlessly drive the marquee themselves when the primary fits without scrolling.
    val isLeader = scroll != null && !follow && overflow && !animationsDisabled
    DisposableEffect(scroll, isLeader) {
        if (isLeader) {
            scroll.acquireDriver()
            onDispose { scroll.releaseDriver() }
        } else {
            onDispose {}
        }
    }
    val shouldFollow = follow && (!driveWhenIdle || scroll?.isDriven == true)
    // Where the text is drawn: the shared cycle progress mapped to this copy's travel, pulled
    // [home] of the way back to the start. Always 0f when the text fits (prevents a stale shared
    // MarqueeScroll from pushing a short title off-screen when no second copy is placed).
    val shownOffset = {
        resolveMarqueeShownOffsetForProgress(
            rawProgress = currentProgress.value,
            textWidth = textWidth,
            containerWidth = containerWidth,
            gapPx = gapPx,
            homeFraction = homeFraction(),
        )
    }

    LaunchedEffect(text, overflow, textWidth, animationsDisabled, progress, shouldFollow) {
        if (shouldFollow) return@LaunchedEffect
        progress.snapTo(0f)
        if (!overflow || animationsDisabled) return@LaunchedEffect
        val travel = textWidth + gapPx
        // The eased curve averages ~15 % slower than linear; stretch to keep the speed.
        val durationMs = (travel / with(density) { velocity.toPx() } * 1150f).roundToInt().coerceAtLeast(1)
        snapshotFlow { isPaused() }.collectLatest { pausedNow ->
            if (pausedNow) {
                snapshotFlow { homeFraction() >= 1f }.first { it }
                progress.snapTo(0f)
                return@collectLatest
            }
            if (progress.value != 0f) {
                // Resumed mid-scroll: carry on from there.
                val left = ((1f - progress.value) * durationMs).roundToInt().coerceAtLeast(1)
                progress.animateTo(1f, tween(left, easing = MarqueeEasing))
                progress.snapTo(0f)
            }
            while (true) {
                delay(initialDelayMillis)
                progress.animateTo(1f, tween(durationMs, easing = MarqueeEasing))
                // The copy now sits exactly where the original started: jumping back is invisible.
                progress.snapTo(0f)
            }
        }
    }

    Layout(
        content = {
            Text(
                text = text,
                style = style,
                color = color,
                fontWeight = fontWeight,
                maxLines = 1,
                softWrap = false,
            )
            Text(
                text = text,
                style = style,
                color = color,
                fontWeight = fontWeight,
                maxLines = 1,
                softWrap = false,
                // Always measured and placed (see the layout block); simply skipped in draw while
                // the text fits, so the node tree is identical in every layout pass without
                // allocating extra child RenderNodes.
                modifier =
                    Modifier.drawWithContent {
                        if (textWidth > containerWidth && containerWidth > 0) {
                            drawContent()
                        }
                    },
            )
        },
        modifier =
            modifier
                // Keep a single static semantics node so scrolling marquee text never triggers
                // per-frame accessibility boundUpdates / getAllUncoveredSemanticsNodes on Main Thread.
                .clearAndSetSemantics { contentDescription = text }
                // Clip via canvas clipRect (no extra hardware graphicsLayer/RenderNode), avoiding
                // Compose 1.13 / Android 36+ stale hardware clip bounds when mounted inside
                // AnimatedContent, VibraAutoDjBlurCrossfade, or LookaheadScope transitions.
                .clipToBounds()
                .drawWithCache {
                    val fadePx =
                        if (size.width > 0f && size.height > 0f) {
                            fadeWidth.toPx().coerceAtMost(size.width / 3f)
                        } else {
                            0f
                        }
                    val leadingBrush =
                        if (fadePx > 0f) {
                            Brush.horizontalGradient(
                                0f to Color.Black,
                                1f to Color.Transparent,
                                startX = 0f,
                                endX = fadePx,
                            )
                        } else {
                            null
                        }
                    val trailingBrush =
                        if (fadePx > 0f) {
                            Brush.horizontalGradient(
                                0f to Color.Transparent,
                                1f to Color.Black,
                                startX = size.width - fadePx,
                                endX = size.width,
                            )
                        } else {
                            null
                        }
                    val trailingTopLeft = Offset(size.width - fadePx, 0f)
                    val fadeSize = Size(fadePx, size.height)
                    val layerBounds = Rect(Offset.Zero, size)
                    val layerPaint = Paint()
                    onDrawWithContent {
                        // Read in draw: follows the scroll without recomposing, and uses this
                        // frame's measured widths (a copy that has just appeared is right at once).
                        val overflowing = textWidth > containerWidth && containerWidth > 0
                        if (!overflowing) {
                            drawContent()
                            return@onDrawWithContent
                        }
                        val dx = shownOffset()
                        val canvas = drawContext.canvas
                        canvas.saveLayer(layerBounds, layerPaint)
                        try {
                            if (dx != 0f) {
                                translate(left = dx) {
                                    this@onDrawWithContent.drawContent()
                                }
                            } else {
                                drawContent()
                            }
                            if (leadingBrush != null && trailingBrush != null) {
                                val travelled = -dx
                                val remaining = textWidth + gapPx - travelled
                                val leadingFade = (minOf(travelled, remaining) / fadePx).coerceIn(0f, 1f)
                                if (leadingFade > 0f) {
                                    drawRect(
                                        brush = leadingBrush,
                                        size = fadeSize,
                                        alpha = leadingFade,
                                        blendMode = BlendMode.DstOut,
                                    )
                                }
                                drawRect(
                                    brush = trailingBrush,
                                    topLeft = trailingTopLeft,
                                    size = fadeSize,
                                    blendMode = BlendMode.DstOut,
                                )
                            }
                        } finally {
                            canvas.restore()
                        }
                    }
                },
    ) { measurables, constraints ->
        val free = constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity)
        val first = measurables[0].measure(free)
        val boundedContainerWidth = if (constraints.hasBoundedWidth) constraints.maxWidth else first.width
        // Both copies are measured and placed unconditionally. Measuring the second one only on
        // overflow crashed inside a LookaheadScope (the Dock's LiquidScope): the lookahead pass
        // (final bounds) and the approach pass (animated bounds) disagree on "overflowing" while
        // the width animates, so a child got placed in one pass without having been measured in
        // the other ("LookaheadDelegate has not been measured yet").
        val second = measurables[1].measure(free)
        // Only the real (non-lookahead) pass publishes the widths: they describe what is drawn.
        if (!isLookingAhead) {
            textWidth = first.width
            containerWidth = boundedContainerWidth
        }
        val width = constraints.constrainWidth(first.width)
        val gapInt = gapPx.roundToInt()
        layout(width, first.height) {
            // Translation lives in drawWithCache (draw phase, no relayout, no nested child layers).
            first.place(0, 0)
            second.place(first.width + gapInt, 0)
        }
    }
}

/**
 * Pure offset resolution for [VibraMarquee]:
 * - Always returns `0f` when the text fits (or before bounds are measured) so a stale shared
 *   [MarqueeScroll] can never shift a short title off-screen.
 * - Clamps [rawOffset] to `[-travel, 0f]` so a wider previous track's scroll offset can never
 *   push both copies past the container when switching tracks or following a shared scroll.
 */
internal fun resolveMarqueeShownOffset(
    rawOffset: Float,
    textWidth: Int,
    containerWidth: Int,
    gapPx: Float,
    homeFraction: Float,
): Float {
    if (textWidth <= containerWidth || containerWidth <= 0) return 0f
    val travel = textWidth + gapPx
    if (travel <= 0f) return 0f
    val raw = rawOffset.coerceIn(-travel, 0f)
    val pull = homeFraction.coerceIn(0f, 1f)
    if (pull == 0f) return raw
    val start = if (raw < -travel / 2f) -travel else 0f
    return raw + (start - raw) * pull
}

/**
 * Maps a shared normalized cycle [rawProgress] (`0f..1f` of one `textWidth + gap` cycle) to this
 * marquee's pixel translation, keeping marquees at different font sizes or widths strictly in phase.
 */
internal fun resolveMarqueeShownOffsetForProgress(
    rawProgress: Float,
    textWidth: Int,
    containerWidth: Int,
    gapPx: Float,
    homeFraction: Float,
): Float {
    if (textWidth <= containerWidth || containerWidth <= 0) return 0f
    val travel = textWidth + gapPx
    if (travel <= 0f) return 0f
    return resolveMarqueeShownOffset(
        rawOffset = -rawProgress.coerceIn(0f, 1f) * travel,
        textWidth = textWidth,
        containerWidth = containerWidth,
        gapPx = gapPx,
        homeFraction = homeFraction,
    )
}

/**
 * Scroll position (`0f..1f` normalized cycle progress) shared by multiple copies of one marquee,
 * including copies with different font sizes or container widths; see [VibraMarquee].
 */
@Stable
class MarqueeScroll {
    internal val progress = Animatable(0f)
    private var activeDrivers by mutableIntStateOf(0)

    /** `true` while a primary (non-following) marquee is overflowing and driving [progress]. */
    val isDriven: Boolean
        get() = activeDrivers > 0

    internal fun acquireDriver() {
        activeDrivers++
    }

    internal fun releaseDriver() {
        activeDrivers = (activeDrivers - 1).coerceAtLeast(0)
    }

    suspend fun reset() {
        progress.snapTo(0f)
    }
}

/** Gentle ease-in-out (sine-like) for the scroll loop. */
private val MarqueeEasing = CubicBezierEasing(0.37f, 0f, 0.63f, 1f)
