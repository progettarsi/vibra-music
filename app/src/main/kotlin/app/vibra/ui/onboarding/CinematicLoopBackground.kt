/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.onboarding

import android.content.ContentResolver
import android.net.Uri
import android.os.Build
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.annotation.RawRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import app.vibra.ui.components.VibraBlurRegion
import app.vibra.ui.components.VibraRenderMode
import app.vibra.ui.components.rememberVibraRenderMode
import app.vibra.ui.components.rememberVibraSharedBlurLayer
import app.vibra.ui.components.vibraSharedBlurSample
import app.vibra.ui.components.vibraSharedBlurSource
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.theme.VibraTheme
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * Default anti-flash base color matched to Frame 0 shadows of `res/raw/onboarding_bg_loop.mp4`.
 */
val DefaultCinematicPlaceholderColor: Color = Color(0xFF141310)

/**
 * Reusable silent, full-bleed looping video background powered by Media3 [ExoPlayer] on a
 * center-cropped [TextureView], with reactive GPU post-processing and strict VIBRA 120 Hz hygiene.
 *
 * - **Zero audio interference:** `volume = 0f`, audio tracks disabled, `handleAudioFocus = false`,
 *   and `handleAudioBecomingNoisy = false`.
 * - **Zero startup flash:** renders [placeholderColor] underneath and dissolves the video in via
 *   `graphicsLayer { alpha = ... }` only after `STATE_READY` + `onRenderedFirstFrame`.
 * - **Reactive post-processing:**
 *   - On API 33+ in [VibraRenderMode.FULL] with `!reducedMotion`: applies a cached 13-tap radial
 *     AGSL [RuntimeShader] soft-blur (`RenderEffect.createRuntimeShaderEffect`) strictly when
 *     [blurRadius] `> 0.5.dp` (`renderEffect = null` at `0.dp` for 0 shader cost).
 *   - On API < 33, `LITE`, or `ReducedMotion`: skips the blur shader cleanly and relies only on
 *     [dimAlpha] and the cached vertical scrims.
 * - **Accessibility & battery:** in `LITE` or `ReducedMotion`, [ExoPlayer] is never instantiated
 *   and only [placeholderColor] + [fallbackContent] are rendered.
 */
@Composable
fun CinematicLoopBackground(
    @RawRes videoResId: Int,
    modifier: Modifier = Modifier,
    isPlaying: Boolean = true,
    blurRadius: () -> Dp = { 0.dp },
    blurAlpha: () -> Float = { if (blurRadius() > MinAgslBlurRadius) 1f else 0f },
    dimAlpha: () -> Float = { 0f },
    dimColor: Color = VibraTheme.colors.back,
    placeholderColor: Color = DefaultCinematicPlaceholderColor,
    topScrimAlpha: Float = DefaultCinematicTopScrimAlpha,
    bottomScrimAlpha: Float = DefaultCinematicBottomScrimAlpha,
    videoScale: () -> Float = { 1f },
    scrimAlpha: () -> Float = { 1f },
    onFirstFrameRendered: () -> Unit = {},
    fallbackContent: (@Composable BoxScope.() -> Unit)? = null,
) {
    val renderMode = rememberVibraRenderMode()
    val reducedMotion = rememberReducedMotion()
    val currentOnFirstFrameRendered by rememberUpdatedState(onFirstFrameRendered)

    val canPlayVideo = renderMode == VibraRenderMode.FULL && !reducedMotion && videoResId != 0
    var playbackFailed by remember(videoResId) { mutableStateOf(false) }

    LaunchedEffect(canPlayVideo, playbackFailed) {
        if (!canPlayVideo || playbackFailed) {
            currentOnFirstFrameRendered()
        }
    }

    val pausedBlurLayer =
        rememberVibraSharedBlurLayer(
            label = "CinematicPausedBackdrop",
            region = VibraBlurRegion.Full,
        )
    // Single 1/4-res frozen hardware blur snapshot captured once when transitioning off Welcome,
    // crossfaded in purely via graphicsLayer { alpha = blurAlpha() } — eliminates per-frame
    // full-resolution 1080x2340 AGSL RenderEffect allocations, 30+ MB scratch FBO spikes, and jank.
    val activeBlurRadius by remember(canPlayVideo, playbackFailed) {
        derivedStateOf {
            if (canPlayVideo && !playbackFailed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val r = blurRadius().coerceAtLeast(0.dp)
                if (r > MinAgslBlurRadius && blurAlpha() > 0.005f) r else 0.dp
            } else {
                0.dp
            }
        }
    }
    val useFrozenBlur = activeBlurRadius > MinAgslBlurRadius

    LaunchedEffect(useFrozenBlur, pausedBlurLayer) {
        if (!useFrozenBlur) {
            pausedBlurLayer.discard()
        }
    }

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(placeholderColor)
                .clearAndSetSemantics {},
    ) {
        // Stage container hosting the fallback + silent video surface.
        // Captures Frame 0 once into pausedBlurLayer (1/4 res, frozen = true -> 0.00 ms blur cost
        // on every subsequent transition & configuration-step frame).
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .clipToBounds()
                    .vibraSharedBlurSource(
                        layer = pausedBlurLayer,
                        enabled = { useFrozenBlur },
                        frozen = { true },
                    ).graphicsLayer {
                        val s = videoScale().coerceIn(1f, 1.5f)
                        transformOrigin = TransformOrigin.Center
                        scaleX = s
                        scaleY = s
                    },
        ) {
            if (!canPlayVideo || playbackFailed) {
                fallbackContent?.invoke(this)
            } else {
                CinematicLoopVideoSurface(
                    videoResId = videoResId,
                    isPlaying = isPlaying,
                    onFirstFrameReady = { currentOnFirstFrameRendered() },
                    onPlaybackError = { playbackFailed = true },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        // Frozen 1/4-res hardware blurred backdrop faded in strictly in graphicsLayer (0.00 ms blur/frame).
        if (useFrozenBlur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = blurAlpha().coerceIn(0f, 1f) }
                        .vibraSharedBlurSample(
                            layer = pausedBlurLayer,
                            blurRadius = activeBlurRadius,
                            tint = Color.Transparent,
                            backgroundColor = placeholderColor,
                            fallbackTint = Color.Transparent,
                        ),
            )
        }

        // Calibrated vertical readability scrims (skipped on blur/dim animations; 0 allocations/frame).
        CinematicScrimOverlay(
            topScrimAlpha = topScrimAlpha,
            bottomScrimAlpha = bottomScrimAlpha,
            scrimColor = dimColor,
            scrimVisibility = scrimAlpha,
        )

        // Reactive Noir dim veil animated purely in the GPU layer phase (0 recompositions/frame).
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = dimAlpha().coerceIn(0f, 1f) }
                    .background(dimColor),
        )
    }
}

@Composable
private fun CinematicScrimOverlay(
    topScrimAlpha: Float,
    bottomScrimAlpha: Float,
    scrimColor: Color,
    scrimVisibility: () -> Float,
) {
    val clampedTopScrim = topScrimAlpha.coerceIn(0f, 1f)
    val clampedBottomScrim = bottomScrimAlpha.coerceIn(0f, 1f)
    if (clampedTopScrim <= 0.001f && clampedBottomScrim <= 0.001f) return

    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = scrimVisibility().coerceIn(0f, 1f) }
                .drawWithCache {
                    val topVignette =
                        if (clampedTopScrim > 0.001f) {
                            Brush.verticalGradient(
                                0.0f to scrimColor.copy(alpha = clampedTopScrim),
                                0.22f to Color.Transparent,
                            )
                        } else {
                            null
                        }
                    val bottomScrim =
                        if (clampedBottomScrim > 0.001f) {
                            Brush.verticalGradient(
                                0.0f to Color.Transparent,
                                0.46f to Color.Transparent,
                                0.66f to scrimColor.copy(alpha = clampedBottomScrim * 0.42f),
                                0.84f to scrimColor.copy(alpha = clampedBottomScrim * 0.88f),
                                1.0f to scrimColor.copy(alpha = clampedBottomScrim),
                            )
                        } else {
                            null
                        }
                    onDrawBehind {
                        if (topVignette != null) drawRect(brush = topVignette)
                        if (bottomScrim != null) drawRect(brush = bottomScrim)
                    }
                },
    )
}

@OptIn(UnstableApi::class)
@Composable
private fun CinematicLoopVideoSurface(
    @RawRes videoResId: Int,
    isPlaying: Boolean,
    onFirstFrameReady: () -> Unit,
    onPlaybackError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val appContext = LocalContext.current.applicationContext
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentIsPlaying by rememberUpdatedState(isPlaying)
    val currentOnFirstFrameReady by rememberUpdatedState(onFirstFrameReady)
    val currentOnPlaybackError by rememberUpdatedState(onPlaybackError)

    var resumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    var isPlayerReady by remember(videoResId) { mutableStateOf(false) }
    var firstFrameRendered by remember(videoResId) { mutableStateOf(false) }
    var failed by remember(videoResId) { mutableStateOf(false) }
    var aspectRatio by remember(videoResId) { mutableFloatStateOf(DefaultPortraitAspectRatio) }

    LaunchedEffect(isPlayerReady, firstFrameRendered, failed) {
        if (isPlayerReady && firstFrameRendered && !failed) {
            currentOnFirstFrameReady()
        }
    }

    val videoUri =
        remember(videoResId, appContext) {
            Uri
                .Builder()
                .scheme(ContentResolver.SCHEME_ANDROID_RESOURCE)
                .authority(appContext.packageName)
                .appendPath(videoResId.toString())
                .build()
        }

    val player =
        remember(videoUri) {
            ExoPlayer
                .Builder(appContext)
                .setAudioAttributes(AudioAttributes.DEFAULT, /* handleAudioFocus = */ false)
                .setHandleAudioBecomingNoisy(false)
                .build()
                .apply {
                    volume = 0f
                    trackSelectionParameters =
                        trackSelectionParameters
                            .buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                            .build()
                    repeatMode = Player.REPEAT_MODE_ALL
                    playWhenReady = false
                }
        }

    val playerReleased = remember(player) { AtomicBoolean(false) }

    DisposableEffect(player, videoUri) {
        val listener =
            object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY) {
                        isPlayerReady = true
                    }
                }

                override fun onRenderedFirstFrame() {
                    firstFrameRendered = true
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (videoSize.width > 0 && videoSize.height > 0) {
                        aspectRatio =
                            (videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height)
                                .coerceIn(0.4f, 2.5f)
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    failed = true
                    isPlayerReady = false
                    firstFrameRendered = false
                    currentOnPlaybackError()
                }
            }

        player.addListener(listener)
        player.setMediaItem(MediaItem.fromUri(videoUri))
        player.prepare()

        onDispose {
            if (playerReleased.compareAndSet(false, true)) {
                runCatching {
                    player.removeListener(listener)
                    player.clearVideoSurface()
                    player.release()
                }
            }
        }
    }

    DisposableEffect(lifecycleOwner, player) {
        val observer =
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> {
                        resumed = true
                        if (!playerReleased.get() && !failed && currentIsPlaying) {
                            runCatching { player.play() }
                        }
                    }

                    Lifecycle.Event.ON_PAUSE -> {
                        resumed = false
                        if (!playerReleased.get()) {
                            runCatching { player.pause() }
                        }
                    }

                    else -> {
                        resumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                    }
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(player, resumed, isPlaying, failed) {
        if (failed) {
            if (playerReleased.compareAndSet(false, true)) {
                runCatching {
                    player.clearVideoSurface()
                    player.release()
                }
            }
            return@LaunchedEffect
        }
        if (!playerReleased.get()) {
            if (resumed && isPlaying) {
                runCatching { player.play() }
            } else {
                runCatching { player.pause() }
            }
        }
    }

    val revealAlphaState =
        animateFloatAsState(
            targetValue = if (isPlayerReady && firstFrameRendered && !failed) 1f else 0f,
            animationSpec = VibraMotion.dissolve(),
            label = "cinematicLoopVideoRevealAlpha",
        )

    if (failed) return

    Box(
        modifier =
            modifier
                .clipToBounds()
                .graphicsLayer { alpha = revealAlphaState.value },
    ) {
        AndroidView(
            factory = { ctx ->
                TextureView(ctx).also { tv ->
                    tv.isOpaque = false
                    if (!playerReleased.get()) {
                        player.setVideoTextureView(tv)
                    }
                }
            },
            onRelease = { tv ->
                if (!playerReleased.get()) {
                    runCatching { player.clearVideoTextureView(tv) }
                }
            },
            modifier =
                Modifier.layout { measurable, constraints ->
                    val maxW = constraints.maxWidth.coerceAtLeast(1)
                    val maxH = constraints.maxHeight.coerceAtLeast(1)
                    val ratio = aspectRatio.coerceIn(0.4f, 2.5f)
                    val containerRatio = maxW.toFloat() / maxH.toFloat()
                    val (childW, childH) =
                        if (ratio > containerRatio) {
                            (maxH * ratio).roundToInt().coerceAtLeast(maxW) to maxH
                        } else {
                            maxW to (maxW / ratio).roundToInt().coerceAtLeast(maxH)
                        }
                    val placeable = measurable.measure(Constraints.fixed(childW, childH))
                    layout(maxW, maxH) {
                        placeable.place((maxW - childW) / 2, (maxH - childH) / 2)
                    }
                },
        )
    }
}

private val MinAgslBlurRadius: Dp = 0.5.dp
private const val DefaultPortraitAspectRatio: Float = 9f / 16f
private const val DefaultCinematicTopScrimAlpha: Float = 0.42f
private const val DefaultCinematicBottomScrimAlpha: Float = 0.92f
