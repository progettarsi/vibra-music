/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.onboarding

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import app.vibra.ui.components.VibraRenderMode
import app.vibra.ui.components.rememberVibraRenderMode
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.theme.VibraTheme
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt
import moe.rukamori.archivetune.R

/**
 * Plug-and-play atmospheric background for Onboarding Step 1 (`Welcome`) and dimmed continuity
 * backdrop for Steps 2–5.
 *
 * - Runtime-checks `res/raw/onboarding_bg_loop` without any compile-time dependency on the MP4.
 * - When the raw video exists, [VibraRenderMode.FULL] is active, `!reducedMotion`, and Step 1 is
 *   visible: plays a silent looping `ExoPlayer` onto a center-cropped `TextureView` with audio
 *   tracks disabled and zero audio-focus acquisition.
 * - Otherwise (asset absent, `LITE`, `ReducedMotion`, or decode failure): renders a warm-dark Noir
 *   atmospheric gradient + subtle nature wash with zero live blur and zero per-frame allocations.
 */
@Composable
internal fun OnboardingBackgroundLayer(
    isWelcomeStep: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val renderMode = rememberVibraRenderMode()
    val reducedMotion = rememberReducedMotion()
    val backColor = VibraTheme.colors.back

    val rawVideoResId = remember(context) { resolveOnboardingLoopVideoResId(context) }
    val shouldPlayVideo =
        rawVideoResId != 0 &&
            isWelcomeStep &&
            renderMode == VibraRenderMode.FULL &&
            !reducedMotion

    val stageAlpha by animateFloatAsState(
        targetValue = if (isWelcomeStep) 1f else 0.16f,
        animationSpec = VibraMotion.screen(),
        label = "onboardingBackdropStageAlpha",
    )

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(backColor)
                .clearAndSetSemantics {},
    ) {
        // Warm-dark Noir atmospheric fallback (always underneath so first-frame handoff is seamless
        // and LITE / ReducedMotion / missing-MP4 paths look intentional and refined).
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = stageAlpha }
                    .drawWithCache {
                        val w = size.width.coerceAtLeast(1f)
                        val h = size.height.coerceAtLeast(1f)
                        val warmAmberWash =
                            Brush.radialGradient(
                                0.0f to Color(0xFF47362A).copy(alpha = 0.56f),
                                0.52f to Color(0xFF221B18).copy(alpha = 0.30f),
                                1.0f to Color.Transparent,
                                center = Offset(w * 0.52f, h * 0.28f),
                                radius = maxOf(w, h) * 0.72f,
                            )
                        val neutralSilverGlow =
                            Brush.radialGradient(
                                0.0f to Color(0xFFFFFFFF).copy(alpha = 0.11f),
                                0.55f to Color(0xFFA0A0AE).copy(alpha = 0.05f),
                                1.0f to Color.Transparent,
                                center = Offset(w * 0.24f, h * 0.18f),
                                radius = maxOf(w, h) * 0.52f,
                            )
                        onDrawBehind {
                            drawRect(brush = warmAmberWash)
                            drawRect(brush = neutralSilverGlow)
                        }
                    },
        )

        // Subtle photographic texture wash on Welcome (fades down on Steps 2–5).
        Image(
            painter = painterResource(R.drawable.vibra_onboarding_nature),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier =
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = if (renderMode == VibraRenderMode.LITE) stageAlpha * 0.26f else stageAlpha * 0.38f
                    },
        )

        // Plug-and-play silent looping video overlay (only when asset present + FULL + !reducedMotion).
        if (shouldPlayVideo) {
            OnboardingSilentVideoLoop(
                rawResId = rawVideoResId,
                reducedMotion = reducedMotion,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Bottom readability scrim & top vignette ensuring high contrast for logo, copy, and CTAs.
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val topVignette =
                            Brush.verticalGradient(
                                0.0f to backColor.copy(alpha = 0.52f),
                                0.26f to Color.Transparent,
                            )
                        val bottomReadabilityScrim =
                            Brush.verticalGradient(
                                0.0f to Color.Transparent,
                                0.44f to backColor.copy(alpha = 0.62f),
                                0.74f to backColor.copy(alpha = 0.94f),
                                1.0f to backColor,
                            )
                        onDrawBehind {
                            drawRect(brush = topVignette)
                            drawRect(brush = bottomReadabilityScrim)
                        }
                    },
        )
    }
}

/**
 * Safely resolves `res/raw/onboarding_bg_loop` at runtime. Returns `0` when the optional video
 * asset is not bundled so builds never fail at compile time.
 */
internal fun resolveOnboardingLoopVideoResId(context: Context): Int =
    runCatching {
        context.resources.getIdentifier(ONBOARDING_VIDEO_RAW_NAME, "raw", context.packageName)
    }.getOrDefault(0)

private const val ONBOARDING_VIDEO_RAW_NAME = "onboarding_bg_loop"

@OptIn(UnstableApi::class)
@Composable
private fun OnboardingSilentVideoLoop(
    rawResId: Int,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val appContext = LocalContext.current.applicationContext
    val lifecycleOwner = LocalLifecycleOwner.current
    var resumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, _ ->
                resumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var firstFrameRendered by remember(rawResId) { mutableStateOf(false) }
    var failed by remember(rawResId) { mutableStateOf(false) }
    var aspectRatio by remember(rawResId) { mutableFloatStateOf(9f / 16f) }
    val revealAlpha = remember(rawResId) { Animatable(0f) }

    val videoUri =
        remember(rawResId) {
            Uri.Builder()
                .scheme(ContentResolver.SCHEME_ANDROID_RESOURCE)
                .authority(appContext.packageName)
                .appendPath(rawResId.toString())
                .build()
        }

    val player =
        remember(videoUri) {
            ExoPlayer
                .Builder(appContext)
                .build()
                .apply {
                    volume = 0f
                    trackSelectionParameters =
                        trackSelectionParameters
                            .buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                            .build()
                    repeatMode = Player.REPEAT_MODE_ONE
                    playWhenReady = false
                    addListener(
                        object : Player.Listener {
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
                                firstFrameRendered = false
                            }
                        },
                    )
                    setMediaItem(MediaItem.fromUri(videoUri))
                    prepare()
                }
        }

    val playerReleased = remember(player) { AtomicBoolean(false) }

    DisposableEffect(player) {
        onDispose {
            if (playerReleased.compareAndSet(false, true)) {
                runCatching {
                    player.clearVideoSurface()
                    player.release()
                }
            }
        }
    }

    LaunchedEffect(player, resumed, failed) {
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
            player.playWhenReady = resumed
        }
    }

    LaunchedEffect(firstFrameRendered, failed, reducedMotion) {
        if (firstFrameRendered && !failed) {
            revealAlpha.animateTo(1f, VibraMotion.dissolveSpec(reducedMotion))
        } else {
            revealAlpha.snapTo(0f)
        }
    }

    if (failed) return

    Box(
        modifier =
            modifier
                .clipToBounds()
                .graphicsLayer { alpha = revealAlpha.value },
    ) {
        AndroidView(
            factory = { ctx ->
                TextureView(ctx).also { tv ->
                    player.setVideoTextureView(tv)
                }
            },
            onRelease = { tv ->
                runCatching { player.clearVideoTextureView(tv) }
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
