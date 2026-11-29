/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.detail

import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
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
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import app.vibra.canvas.CanvasClipCache
import app.vibra.canvas.CanvasEnabledKey
import app.vibra.domain.settings.rememberVibraSetting
import kotlin.math.roundToInt
import moe.rukamori.archivetune.LocalAnimationsDisabled

/**
 * Silent, looping animated artist portrait video (HLS `motionArtistSquare1x1` from Apple Music)
 * overlaid on top of the static hero portrait.
 *
 * - Never acquires audio focus and disables all audio tracks so music playback is untouched.
 * - Stays transparent until `onRenderedFirstFrame`, then melts in over the still portrait with
 *   a soft blur-dissolve + gentle scale settle (`10 dp -> 0 dp` blur, `1.025x -> 1.0x`), so the
 *   handoff from static photo to looping video has zero perceptible cut.
 * - Pauses automatically when scrolled out of view (`isActive() == false`) or backgrounded.
 */
@OptIn(UnstableApi::class)
@Composable
fun ArtistHeroVideoSurface(
    videoUrl: String?,
    isActive: () -> Boolean,
    modifier: Modifier = Modifier,
    onRenderedChanged: (Boolean) -> Unit = {},
) {
    val animationsDisabled = LocalAnimationsDisabled.current
    val canvasEnabled by rememberVibraSetting(CanvasEnabledKey, defaultValue = true)
    val allowed = !videoUrl.isNullOrBlank() && !animationsDisabled && canvasEnabled

    if (!allowed) {
        LaunchedEffect(Unit) { onRenderedChanged(false) }
        return
    }

    val appContext = LocalContext.current.applicationContext
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalDensity.current
    val maxBlurPx = with(density) { 10.dp.toPx() }
    val currentActive by rememberUpdatedState(isActive)
    val currentOnRendered by rememberUpdatedState(onRenderedChanged)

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

    var firstFrameRendered by remember(videoUrl) { mutableStateOf(false) }
    var failed by remember(videoUrl) { mutableStateOf(false) }
    var aspectRatio by remember(videoUrl) { mutableFloatStateOf(1f) }
    val reveal = remember(videoUrl) { Animatable(0f) }

    val player =
        remember(videoUrl) {
            ExoPlayer
                .Builder(appContext)
                .setMediaSourceFactory(DefaultMediaSourceFactory(CanvasClipCache.dataSourceFactory(appContext)))
                .setLoadControl(
                    DefaultLoadControl
                        .Builder()
                        .setBufferDurationsMs(MinBufferMillis, MaxBufferMillis, StartBufferMillis, StartBufferMillis)
                        .build(),
                ).build()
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
                    setMediaItem(MediaItem.fromUri(videoUrl))
                    prepare()
                }
        }

    DisposableEffect(player) {
        onDispose {
            currentOnRendered(false)
            player.release()
        }
    }

    LaunchedEffect(player, failed) {
        snapshotFlow { !failed && resumed && currentActive() }.collect { shouldPlay ->
            player.playWhenReady = shouldPlay
        }
    }

    LaunchedEffect(firstFrameRendered, failed) {
        val visible = firstFrameRendered && !failed
        currentOnRendered(visible)
        if (visible) {
            reveal.animateTo(1f, tween(RevealDurationMillis, easing = FastOutSlowInEasing))
        } else {
            reveal.snapTo(0f)
        }
    }

    if (failed) return

    key(player) {
        Box(
            modifier =
                modifier
                    .clipToBounds()
                    .graphicsLayer {
                        val t = reveal.value.coerceIn(0f, 1f)
                        alpha = t
                        val s = 1.025f - 0.025f * t
                        scaleX = s
                        scaleY = s
                        renderEffect = if (t < 0.995f) cachedDetailBlurEffect((1f - t) * maxBlurPx) else null
                    },
        ) {
            AndroidView(
                factory = { viewContext ->
                    TextureView(viewContext).also { view ->
                        view.isOpaque = false
                        player.setVideoTextureView(view)
                    }
                },
                onRelease = player::clearVideoTextureView,
                modifier = Modifier.fillMaxSize().heroPortraitCrop(aspectRatio),
            )
        }
    }
}

/**
 * Center-crops the video to cover the hero box, biased slightly upward (`0.32f` vertical bias)
 * so an artist's head and face stay framed above the lower gradient scrim.
 */
private fun Modifier.heroPortraitCrop(aspectRatio: Float): Modifier =
    layout { measurable, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val (contentWidth, contentHeight) =
            if (width.toFloat() / height.coerceAtLeast(1) < aspectRatio) {
                (height * aspectRatio).roundToInt() to height
            } else {
                width to (width / aspectRatio).roundToInt()
            }
        val placeable = measurable.measure(Constraints.fixed(contentWidth, contentHeight))
        val dx = (width - contentWidth) / 2
        val dy = ((height - contentHeight) * 0.32f).roundToInt()
        layout(width, height) { placeable.place(dx, dy) }
    }

private const val RevealDurationMillis = 620
private const val MinBufferMillis = 2_000
private const val MaxBufferMillis = 8_000
private const val StartBufferMillis = 500
