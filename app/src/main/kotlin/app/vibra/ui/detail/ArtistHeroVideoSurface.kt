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
import androidx.datastore.preferences.core.Preferences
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
import app.vibra.ui.components.rememberRealBlurEnabled
import app.vibra.ui.player.resolveCanvasBandwidthPolicy
import kotlin.math.roundToInt
import app.vibra.ui.motion.rememberReducedMotion

/**
 * Silent, looping animated hero video (Apple Music artist portrait or album motion artwork, or
 * Tidal album `videoCover`) overlaid on top of the static hero image.
 *
 * - Never acquires audio focus and disables all audio tracks so music playback is untouched.
 * - Stays transparent until `onRenderedFirstFrame`, then melts in over the still image with
 *   a soft blur-dissolve + gentle scale settle (`10 dp -> 0 dp` blur, `1.025x -> 1.0x`), so the
 *   handoff from static artwork to looping video has zero perceptible cut.
 * - Falls back once to [fallbackVideoUrl] if the primary rendition fails to decode/play.
 * - Pauses automatically when scrolled out of view (`isActive() == false`) or backgrounded.
 */
@OptIn(UnstableApi::class)
@Composable
fun ArtistHeroVideoSurface(
    videoUrl: String?,
    isActive: () -> Boolean,
    modifier: Modifier = Modifier,
    fallbackVideoUrl: String? = null,
    verticalBias: Float = 0.32f,
    settingKey: Preferences.Key<Boolean> = CanvasEnabledKey,
    onRenderedChanged: (Boolean) -> Unit = {},
) {
    val animationsDisabled = rememberReducedMotion()
    val motionSettingEnabled by rememberVibraSetting(settingKey, defaultValue = true)
    val allowed = !videoUrl.isNullOrBlank() && !animationsDisabled && motionSettingEnabled

    if (!allowed) {
        LaunchedEffect(Unit) { onRenderedChanged(false) }
        return
    }

    val appContext = LocalContext.current.applicationContext
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalDensity.current
    val realBlur = rememberRealBlurEnabled()
    val maxBlurPx = with(density) { 10.dp.toPx() }
    val currentActive by rememberUpdatedState(isActive)
    val currentOnRendered by rememberUpdatedState(onRenderedChanged)

    var started by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    var resumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, _ ->
                started = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                resumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Release decoder completely on ON_STOP / background so zero video decoding runs off-screen.
    if (!started) {
        LaunchedEffect(Unit) { currentOnRendered(false) }
        return
    }

    var activeUrl by remember(videoUrl, fallbackVideoUrl) { mutableStateOf(videoUrl) }
    var triedFallback by remember(videoUrl, fallbackVideoUrl) { mutableStateOf(false) }
    val currentUrl = activeUrl ?: return

    var firstFrameRendered by remember(currentUrl) { mutableStateOf(false) }
    var failed by remember(currentUrl) { mutableStateOf(false) }
    var aspectRatio by remember(currentUrl) { mutableFloatStateOf(1f) }
    val reveal = remember(currentUrl) { Animatable(0f) }

    val player =
        remember(currentUrl) {
            val policy = resolveCanvasBandwidthPolicy(appContext)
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
                    videoChangeFrameRateStrategy = C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
                    trackSelectionParameters =
                        trackSelectionParameters
                            .buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                            .setMaxVideoSize(policy.maxWidth, policy.maxHeight)
                            .setMaxVideoBitrate(policy.maxBitrateBps)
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
                                val next = fallbackVideoUrl?.takeIf { !triedFallback && it.isNotBlank() && it != currentUrl }
                                if (next != null) {
                                    triedFallback = true
                                    firstFrameRendered = false
                                    activeUrl = next
                                } else {
                                    failed = true
                                    firstFrameRendered = false
                                }
                            }
                        },
                    )
                    setMediaItem(MediaItem.fromUri(currentUrl))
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
                        renderEffect = if (realBlur && t < 0.995f) cachedClampedBlurEffect((1f - t) * maxBlurPx) else null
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
                modifier = Modifier.fillMaxSize().heroPortraitCrop(aspectRatio, verticalBias),
            )
        }
    }
}

/**
 * Center-crops the video to cover the hero box, using [verticalBias] (`0.32f` for artist portraits
 * so head and face stay above the lower gradient scrim, `0.5f` for centered album covers).
 */
private fun Modifier.heroPortraitCrop(
    aspectRatio: Float,
    verticalBias: Float,
): Modifier =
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
        val dy = ((height - contentHeight) * verticalBias).roundToInt()
        layout(width, height) { placeable.place(dx, dy) }
    }

private const val RevealDurationMillis = 620
private const val MinBufferMillis = 2_000
private const val MaxBufferMillis = 8_000
private const val StartBufferMillis = 500
