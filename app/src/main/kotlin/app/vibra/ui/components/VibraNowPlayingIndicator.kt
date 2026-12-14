/*
 * Vibra (2026) — zero-jank Now Playing tracklist indicator & GPU-light micro-equalizer.
 * Isolated strictly on (mediaId, isPlaying) with distinctUntilChanged() so playback
 * position ticks (currentPositionMs) never recompose tracklist rows.
 * Compliant with 120 Hz rules: single-Canvas drawRoundRect, clearAndSetSemantics {},
 * zero BlurMaskFilter, and infinite transition fully unmounted while paused.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.theme.VibraDarkColors
import app.vibra.ui.theme.VibraTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Monochrome Noir accent for the active track title and 3-bar micro-equalizer.
 */
val VibraNowPlayingAccent: Color = VibraDarkColors.accent

/**
 * Resolves the Now Playing highlight color for titles and the 3-bar micro-equalizer
 * using the monochrome VIBRA Noir accent.
 */
@Composable
fun vibraNowPlayingAccentColor(): Color = VibraTheme.colors.accent

/**
 * Minimal, immutable playback identity key for tracklists.
 * Deliberately excludes `currentPositionMs` and `durationMs` so track rows never recompose
 * on playback progress ticks.
 */
@Immutable
data class NowPlayingTrackKey(
    val mediaId: String?,
    val isPlaying: Boolean,
) {
    fun isCurrentTrack(trackId: String?): Boolean = trackId != null && mediaId == trackId

    companion object {
        val None = NowPlayingTrackKey(mediaId = null, isPlaying = false)
    }
}

/**
 * Pure selector isolating [NowPlayingTrackKey] from any richer playback state stream
 * (including streams carrying `currentPositionMs`).
 */
fun <T> Flow<T>.selectNowPlayingTrackKey(
    mediaIdOf: (T) -> String?,
    isPlayingOf: (T) -> Boolean,
): Flow<NowPlayingTrackKey> =
    map { NowPlayingTrackKey(mediaId = mediaIdOf(it), isPlaying = isPlayingOf(it)) }
        .distinctUntilChanged()

/**
 * Pure combinator for separate `mediaId` and `isPlaying` flows, deduplicated via
 * [distinctUntilChanged] so downstream tracklist collectors stay idle during progress ticks.
 */
fun combineNowPlayingTrackKey(
    mediaIdFlow: Flow<String?>,
    isPlayingFlow: Flow<Boolean>,
): Flow<NowPlayingTrackKey> =
    combine(
        mediaIdFlow.distinctUntilChanged(),
        isPlayingFlow.distinctUntilChanged(),
    ) { mediaId, isPlaying ->
        NowPlayingTrackKey(mediaId = mediaId, isPlaying = isPlaying)
    }.distinctUntilChanged()

/**
 * Provided by [app.vibra.ui.shell.VibraAppShell] so any track row (Home, Album, Playlist,
 * Search, Stats, Queue) can render Now Playing state without subscribing to position ticks.
 */
val LocalNowPlayingTrack = compositionLocalOf { NowPlayingTrackKey.None }

/**
 * GPU-light 3-bar pill micro-equalizer drawn in a single [Canvas] pass (`drawRoundRect`).
 *
 * - While [isPlaying] is `true` (and reduced motion is off), mounts an asynchronous
 *   3-bar `rememberInfiniteTransition` read strictly in the draw phase (0 recompositions/frame).
 * - While [isPlaying] is `false`, completely unmounts the infinite transition and renders
 *   static minimal bars (0 frame wakeups / 0 battery drain when paused).
 */
@Composable
fun VibraNowPlayingEqualizer(
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    color: Color = vibraNowPlayingAccentColor(),
    size: Dp = 16.dp,
) {
    val ambientAllowed =
        LocalChromeBlurEnabled.current &&
            !LocalSharedBlurFrozen.current &&
            app.vibra.ui.motion.LocalAmbientMotion.current
    val animate = isPlaying && !rememberReducedMotion() && ambientAllowed
    if (animate) {
        AnimatedEqualizerCanvas(
            color = color,
            modifier = modifier.size(size),
        )
    } else {
        StaticEqualizerCanvas(
            color = color,
            modifier = modifier.size(size),
        )
    }
}

@Composable
private fun AnimatedEqualizerCanvas(
    color: Color,
    modifier: Modifier,
) {
    val transition = rememberInfiniteTransition(label = "vibraNowPlayingEq")
    val bar0 =
        transition.animateFloat(
            initialValue = 0.24f,
            targetValue = 0.94f,
            animationSpec =
                infiniteRepeatable(
                    animation = tween(durationMillis = 480, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
            label = "eqBar0",
        )
    val bar1 =
        transition.animateFloat(
            initialValue = 0.88f,
            targetValue = 0.28f,
            animationSpec =
                infiniteRepeatable(
                    animation = tween(durationMillis = 620, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
            label = "eqBar1",
        )
    val bar2 =
        transition.animateFloat(
            initialValue = 0.34f,
            targetValue = 0.84f,
            animationSpec =
                infiniteRepeatable(
                    animation = tween(durationMillis = 540, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
            label = "eqBar2",
        )

    Canvas(modifier = modifier.vibraDamageBoundary().clearAndSetSemantics {}) {
        drawThreePillBars(
            color = color,
            h0 = bar0.value,
            h1 = bar1.value,
            h2 = bar2.value,
        )
    }
}

@Composable
private fun StaticEqualizerCanvas(
    color: Color,
    modifier: Modifier,
) {
    Canvas(modifier = modifier.vibraDamageBoundary().clearAndSetSemantics {}) {
        drawThreePillBars(
            color = color,
            h0 = 0.30f,
            h1 = 0.50f,
            h2 = 0.36f,
        )
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawThreePillBars(
    color: Color,
    h0: Float,
    h1: Float,
    h2: Float,
) {
    val barWidth = (size.width * 0.22f).coerceAtLeast(1.5f)
    val gap = ((size.width - barWidth * 3f) * 0.5f).coerceAtLeast(1f)
    val corner = CornerRadius(barWidth * 0.5f, barWidth * 0.5f)
    val maxBarHeight = size.height

    drawSinglePillBar(color, 0, h0, barWidth, gap, corner, maxBarHeight)
    drawSinglePillBar(color, 1, h1, barWidth, gap, corner, maxBarHeight)
    drawSinglePillBar(color, 2, h2, barWidth, gap, corner, maxBarHeight)
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSinglePillBar(
    color: Color,
    index: Int,
    fraction: Float,
    barWidth: Float,
    gap: Float,
    corner: CornerRadius,
    maxBarHeight: Float,
) {
    val barH = (maxBarHeight * fraction).coerceAtLeast(barWidth)
    val x = index * (barWidth + gap)
    val y = maxBarHeight - barH
    drawRoundRect(
        color = color,
        topLeft = Offset(x, y),
        size = Size(barWidth, barH),
        cornerRadius = corner,
    )
}
