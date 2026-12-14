/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import android.os.SystemClock
import app.vibra.ui.motion.ambientMotionAllowed
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.LiquidSpeed
import app.vibra.ui.motion.detectOwnedHorizontalDragGestures
import app.vibra.ui.theme.VibraDimens
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.flow.collectLatest
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.utils.makeTimeString

/**
 * The player's progress bar: a thin M3 Expressive slider (Figma "playing menu MD3").
 *
 * Look: the played part is a soft wave while music plays ([wavy]) and flattens into a
 * line when paused or held; a short vertical thumb marks the position; the rest of the
 * track is a thinner line after a small gap.
 *
 * Interaction model:
 *  - Touch anywhere on the 36 dp tall hit area to grab; the line thickens and the thumb
 *    grows with a spatial spring so it is obvious the bar is "held".
 *  - While scrubbing, a light haptic tick marks every 10 % so position can be felt.
 *  - Release commits the seek once (no seeking storm while dragging).
 *  - TalkBack: exposed as an adjustable progress bar with a time description.
 *
 * @param scrubbing reports the in-progress fraction (null when idle) so callers can
 *        update the time labels live.
 */
private data class PendingTap(
    val target: Float,
    val token: Int,
    val atMs: Long,
)

private data class SeekTarget(
    val dragging: Boolean,
    val dragFraction: Float,
    val fraction: Float,
    val pendingTap: PendingTap?,
)

@Composable
fun VibraSeekBar(
    fraction: () -> Float,
    durationMs: () -> Long,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onScrub: (Float?) -> Unit = {},
    trackColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    fillColor: Color = MaterialTheme.colorScheme.primary,
    fillBrush: Brush? = null,
    fillBrushProvider: (() -> Brush?)? = null,
    thickness: Dp = VibraDimens.ProgressTrack,
    wavy: Boolean = false,
    waveMoving: () -> Boolean = { true },
) {
    val haptics = rememberVibraHaptics()
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var tapToken by remember { mutableIntStateOf(0) }
    var pendingTap by remember { mutableStateOf<PendingTap?>(null) }
    val latestFraction by rememberUpdatedState(fraction)
    val latestDurationMs by rememberUpdatedState(durationMs)
    val latestOnSeek by rememberUpdatedState(onSeek)
    val latestOnScrub by rememberUpdatedState(onScrub)

    val animatedFraction = remember { Animatable(fraction().coerceIn(0f, 1f)) }
    val tapSpec = Liquid.spatial<Float>(LiquidSpeed.Fast)
    val glideSpec = Liquid.effects<Float>(LiquidSpeed.Slow)
    LaunchedEffect(animatedFraction) {
        snapshotFlow {
            val tap = pendingTap?.takeIf { SystemClock.uptimeMillis() - it.atMs < TapSeekWindowMillis }
            SeekTarget(
                dragging = dragging,
                dragFraction = dragFraction,
                // Freeze external sample changes while a tap-seek spring is in flight so 250 ms ticks
                // do not cancel and restart the spring mid-animation.
                fraction = tap?.target ?: latestFraction().coerceIn(0f, 1f),
                pendingTap = tap,
            )
        }.collectLatest { state ->
            when {
                state.dragging -> {
                    pendingTap = null
                    animatedFraction.snapTo(state.dragFraction)
                }

                state.pendingTap != null -> {
                    animatedFraction.animateTo(state.pendingTap.target, tapSpec)
                    if (pendingTap?.token == state.pendingTap.token) pendingTap = null
                }

                else -> {
                    if (pendingTap != null) pendingTap = null
                    val target = state.fraction
                    val current = animatedFraction.value
                    val backwards = target < current - BackwardsSnapThreshold
                    val largeJump = abs(target - current) > LargeJumpSnapThreshold
                    if (backwards || largeJump) {
                        animatedFraction.snapTo(target)
                    } else {
                        animatedFraction.animateTo(target, glideSpec)
                    }
                }
            }
        }
    }
    // Keep as State<T> without `by` delegation so values are read only in the Canvas draw pass.
    val trackHeightState =
        animateDpAsState(
            targetValue = if (dragging) thickness * 2 else thickness,
            animationSpec = Liquid.spatial(LiquidSpeed.Fast),
            label = "seekThickness",
        )
    // The wave is ambient motion: flat in battery saver too.
    val animationsDisabled = !ambientMotionAllowed
    val waveOn = wavy && !dragging && !animationsDisabled
    val amplitudeState =
        animateFloatAsState(
            targetValue = if (waveOn) 1f else 0f,
            animationSpec = Liquid.spatial(LiquidSpeed.Slow),
            label = "seekWave",
        )
    // Sync wave phase with the Play button's 12-lobe cookie rotation (24 s / 12 = 2 s per wave cycle)
    // so the wave undulation and cookie spin move in unified visual rhythm.
    val sharedSpin = app.vibra.ui.motion.LocalPlaybackSpin.current
    val fallbackPhase = remember { Animatable(0f) }
    val moving by rememberUpdatedState(waveMoving)
    LaunchedEffect(waveOn, sharedSpin) {
        if (!waveOn || sharedSpin != null) return@LaunchedEffect
        snapshotFlow { moving() }.collectLatest { movingNow ->
            while (movingNow) {
                if (fallbackPhase.value >= 1f) fallbackPhase.snapTo(0f)
                val remaining = ((1f - fallbackPhase.value) * WavePeriodMillis).roundToInt().coerceAtLeast(1)
                fallbackPhase.animateTo(1f, tween(remaining, easing = LinearEasing))
            }
        }
    }
    val currentPhase: () -> Float = {
        if (sharedSpin != null) {
            // 360° / 12 lobes = 30° per full wave cycle -> identical 2.0 s period as 1 lobe of the Play cookie.
            // Gate sharedSpin.degrees behind moving() so a parked/closed seek bar stops redrawing at 60–120 fps.
            val degrees = if (moving()) sharedSpin.degrees else 0f
            (degrees / 30f) % 1f
        } else {
            if (moving()) fallbackPhase.value else 0f
        }
    }
    val seekLabel = stringResource(R.string.vibra_seek)

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(36.dp)
                .semantics {
                    val shown = if (dragging) dragFraction else latestFraction().coerceIn(0f, 1f)
                    val duration = latestDurationMs().coerceAtLeast(0L)
                    contentDescription = seekLabel
                    stateDescription = makeTimeString((shown * duration).toLong())
                    progressBarRangeInfo = ProgressBarRangeInfo(shown, 0f..1f)
                    setProgress { target ->
                        latestOnSeek(target.coerceIn(0f, 1f))
                        true
                    }
                }.pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val target = (offset.x / size.width).coerceIn(0f, 1f)
                        haptics.press()
                        tapToken++
                        pendingTap = PendingTap(target = target, token = tapToken, atMs = SystemClock.uptimeMillis())
                        latestOnSeek(target)
                    }
                }.pointerInput(Unit) {
                    var lastDecile = -1
                    detectOwnedHorizontalDragGestures(
                        onDragStart = { offset ->
                            pendingTap = null
                            dragging = true
                            dragFraction = (offset.x / size.width).coerceIn(0f, 1f)
                            lastDecile = (dragFraction * 10).toInt()
                            haptics.longPress()
                            latestOnScrub(dragFraction)
                        },
                        onHorizontalDrag = { change, delta ->
                            change.consume()
                            dragFraction = (dragFraction + delta / size.width).coerceIn(0f, 1f)
                            val decile = (dragFraction * 10).toInt()
                            if (decile != lastDecile) {
                                lastDecile = decile
                                haptics.tick()
                            }
                            latestOnScrub(dragFraction)
                        },
                        onDragEnd = {
                            haptics.gestureEnd()
                            latestOnSeek(dragFraction)
                            dragging = false
                            latestOnScrub(null)
                        },
                        onDragCancel = {
                            dragging = false
                            latestOnScrub(null)
                        },
                    )
                },
        contentAlignment = Alignment.Center,
    ) {
        val wavePath = remember { Path() }
        var lastWaveStrokeWidth = remember { Float.NaN }
        var cachedWaveStroke: Stroke? = remember { null }
        Canvas(
            modifier =
                Modifier
                    .fillMaxSize()
                    .vibraDamageBoundary()
                    .clearAndSetSemantics {},
        ) {
            val stroke = trackHeightState.value.toPx()
            val cy = size.height / 2f
            val thumbX = size.width * animatedFraction.value
            val thumbWidth = ThumbWidth.toPx()
            val gap = ThumbGap.toPx()
            val activeBrush = fillBrushProvider?.invoke() ?: fillBrush
            // Remaining track: thinner, after a gap from the thumb.
            val restStart = thumbX + thumbWidth / 2f + gap
            if (restStart < size.width) {
                drawLine(
                    color = trackColor,
                    start = Offset(restStart, cy),
                    end = Offset(size.width - stroke * 0.35f, cy),
                    strokeWidth = stroke * 0.7f,
                    cap = StrokeCap.Round,
                )
            }
            // Played part: a line that ripples into a wave while playing, phase-locked to Play spin.
            val playedEnd = thumbX - thumbWidth / 2f - gap
            if (playedEnd > stroke / 2f) {
                val amp = WaveAmplitude.toPx() * amplitudeState.value
                if (amp <= 0.01f) {
                    if (activeBrush != null) {
                        drawLine(
                            brush = activeBrush,
                            start = Offset(stroke / 2f, cy),
                            end = Offset(playedEnd, cy),
                            strokeWidth = stroke,
                            cap = StrokeCap.Round,
                        )
                    } else {
                        drawLine(
                            color = fillColor,
                            start = Offset(stroke / 2f, cy),
                            end = Offset(playedEnd, cy),
                            strokeWidth = stroke,
                            cap = StrokeCap.Round,
                        )
                    }
                } else {
                    val wavePhase = currentPhase()
                    val wavelength = WaveLength.toPx()
                    wavePath.reset()
                    wavePath.moveTo(stroke / 2f, cy)
                    var x = stroke / 2f
                    val step = 3.dp.toPx()
                    while (x < playedEnd) {
                        x = (x + step).coerceAtMost(playedEnd)
                        // The wave fades in from the start so the line begins flat.
                        val ramp = (x / wavelength).coerceAtMost(1f)
                        val y = cy + amp * ramp * sin((x / wavelength - wavePhase) * 2f * PI.toFloat())
                        wavePath.lineTo(x, y)
                    }
                    val waveStroke =
                        cachedWaveStroke?.takeIf { lastWaveStrokeWidth == stroke }
                            ?: Stroke(width = stroke, cap = StrokeCap.Round).also {
                                lastWaveStrokeWidth = stroke
                                cachedWaveStroke = it
                            }
                    if (activeBrush != null) {
                        drawPath(wavePath, brush = activeBrush, style = waveStroke)
                    } else {
                        drawPath(wavePath, color = fillColor, style = waveStroke)
                    }
                }
            }
            // Thumb: classic Vibra short rounded bar.
            val thumbHeight = (ThumbHeight.toPx() + (stroke - thickness.toPx()) * 2f).coerceAtMost(size.height)
            if (activeBrush != null) {
                drawRoundRect(
                    brush = activeBrush,
                    topLeft = Offset(thumbX - thumbWidth / 2f, cy - thumbHeight / 2f),
                    size = Size(thumbWidth, thumbHeight),
                    cornerRadius = CornerRadius(thumbWidth / 2f),
                )
            } else {
                drawRoundRect(
                    color = fillColor,
                    topLeft = Offset(thumbX - thumbWidth / 2f, cy - thumbHeight / 2f),
                    size = Size(thumbWidth, thumbHeight),
                    cornerRadius = CornerRadius(thumbWidth / 2f),
                )
            }
        }
    }
}

private val ThumbWidth = 4.dp
private val ThumbHeight = 18.dp
private val ThumbGap = 4.dp
private val WaveAmplitude = 3.dp
private val WaveLength = 28.dp
private const val WavePeriodMillis = 2_000
private const val TapSeekWindowMillis = 500L
private const val BackwardsSnapThreshold = 0.02f
private const val LargeJumpSnapThreshold = 0.15f
