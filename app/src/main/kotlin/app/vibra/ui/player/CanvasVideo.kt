/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.getSystemService
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import app.vibra.canvas.CanvasArtwork
import app.vibra.canvas.CanvasCacheStatus
import app.vibra.canvas.CanvasClipCache
import app.vibra.canvas.CanvasDiagnosticsStore
import app.vibra.canvas.CanvasEnabledKey
import app.vibra.canvas.CanvasFormatPriority
import app.vibra.canvas.CanvasFormatPriorityKey
import app.vibra.canvas.CanvasRepository
import app.vibra.canvas.toCanvasQuery
import app.vibra.domain.settings.rememberVibraSetting
import app.vibra.ui.components.rememberRealBlurEnabled
import app.vibra.ui.detail.cachedClampedBlurEffect
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.rememberReducedMotion
import com.google.common.collect.ImmutableList
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.utils.isLowDataModeActive

/*
 * ─────────────────────────────────────────────────────────────────────────────────────
 *  CANVAS VIDEO — a short looping clip dissolving in over the cover
 * ─────────────────────────────────────────────────────────────────────────────────────
 *
 *  Three independent layers (see app.vibra.canvas): discovery finds a clip for the track,
 *  this file plays it via a single reused ExoPlayer pool (CanvasVideoPool) that releases on
 *  ON_STOP / background / park, and the cover (FlyingCover) only hosts the surface. The still
 *  cover is always underneath and is the permanent fallback.
 *
 *  Unlike ArtworkVideo (a music video that follows the audio) a Canvas is a decorative loop:
 *  silent, no audio focus, no sync with the playback position. HLS/video renditions obey
 *  mobile/low-data bitrate & resolution caps without touching ArtworkVideo's adaptive ladder.
 * ─────────────────────────────────────────────────────────────────────────────────────
 */

/** Network-aware bitrate and resolution cap applied to Canvas / album motion HLS tracks. */
internal enum class CanvasBandwidthPolicy(
    val maxWidth: Int,
    val maxHeight: Int,
    val maxBitrateBps: Int,
    val isCapped: Boolean,
) {
    UNRESTRICTED(maxWidth = 1440, maxHeight = 1920, maxBitrateBps = 8_000_000, isCapped = false),
    MOBILE_METERED(maxWidth = 720, maxHeight = 960, maxBitrateBps = 2_500_000, isCapped = true),
    LOW_DATA(maxWidth = 540, maxHeight = 720, maxBitrateBps = 1_200_000, isCapped = true),
}

internal fun resolveCanvasBandwidthPolicy(context: Context): CanvasBandwidthPolicy {
    if (context.isLowDataModeActive()) return CanvasBandwidthPolicy.LOW_DATA
    val cm = context.getSystemService<ConnectivityManager>() ?: return CanvasBandwidthPolicy.UNRESTRICTED
    val active = cm.activeNetwork ?: return CanvasBandwidthPolicy.UNRESTRICTED
    val caps = cm.getNetworkCapabilities(active)
    val meteredOrCell =
        cm.isActiveNetworkMetered || caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
    return if (meteredOrCell) CanvasBandwidthPolicy.MOBILE_METERED else CanvasBandwidthPolicy.UNRESTRICTED
}

/**
 * Single reused ExoPlayer pool for Now Playing Canvas playback.
 * Reuses one dedicated hardware decoder across rapid track skips and guarantees full release on
 * ON_STOP / app background / trimMemory / sheet park. Main-thread confined (ExoPlayer contract).
 */
@OptIn(UnstableApi::class)
object CanvasVideoPool {
    private var sharedPlayer: ExoPlayer? = null
    private var currentOwner: Any? = null
    private var currentListener: Player.Listener? = null
    private var currentOnEvicted: (() -> Unit)? = null

    internal fun acquire(
        context: Context,
        owner: Any,
        listener: Player.Listener,
        policy: CanvasBandwidthPolicy,
        onEvicted: () -> Unit = {},
    ): ExoPlayer {
        val previousEvicted = if (currentOwner != null && currentOwner !== owner) currentOnEvicted else null
        val existing = sharedPlayer
        val player =
            if (existing != null) {
                currentListener?.let { existing.removeListener(it) }
                existing.playWhenReady = false
                existing.stop()
                existing.clearMediaItems()
                existing.clearVideoSurface()
                existing
            } else {
                ExoPlayer
                    .Builder(context.applicationContext)
                    .setMediaSourceFactory(DefaultMediaSourceFactory(CanvasClipCache.dataSourceFactory(context)))
                    .setLoadControl(
                        DefaultLoadControl
                            .Builder()
                            .setBufferDurationsMs(MinBufferMillis, MaxBufferMillis, StartBufferMillis, StartBufferMillis)
                            .build(),
                    ).build()
                    .apply {
                        volume = 0f
                        videoChangeFrameRateStrategy = C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
                        repeatMode = Player.REPEAT_MODE_ONE
                        playWhenReady = false
                    }.also { sharedPlayer = it }
            }
        player.trackSelectionParameters =
            player.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                .setMaxVideoSize(policy.maxWidth, policy.maxHeight)
                .setMaxVideoBitrate(policy.maxBitrateBps)
                .build()
        currentOwner = owner
        currentListener = listener
        currentOnEvicted = onEvicted
        previousEvicted?.invoke()
        player.addListener(listener)
        return player
    }

    internal fun detach(owner: Any, releaseNow: Boolean) {
        if (currentOwner !== owner) return
        val player = sharedPlayer
        currentListener?.let { player?.removeListener(it) }
        currentListener = null
        currentOwner = null
        currentOnEvicted = null
        if (player != null) {
            player.playWhenReady = false
            player.stop()
            player.clearMediaItems()
            player.clearVideoSurface()
            if (releaseNow) {
                sharedPlayer = null
                player.release()
            }
        }
    }

    /** Releases the pooled Canvas decoder immediately (called on process ON_STOP / trimMemory). */
    fun releaseAll() {
        val player = sharedPlayer ?: return
        val evicted = currentOnEvicted
        currentListener?.let { player.removeListener(it) }
        currentListener = null
        currentOwner = null
        currentOnEvicted = null
        sharedPlayer = null
        player.playWhenReady = false
        player.clearVideoSurface()
        player.release()
        evicted?.invoke()
    }
}

/** A track's Canvas lookup: the clip (if any) and whether the lookup is over (or waited on long enough). */
@Immutable
data class CanvasLookup(val artwork: CanvasArtwork?, val settled: Boolean)

/**
 * The Canvas for [metadata]'s track while [enabled], or null. The lookup starts at once and
 * independently of the cover (Coil) and of the audio; whatever the repository already knows is
 * returned at the first composition. A new track cancels the previous lookup, and a result is
 * only handed out for the media id it was found for.
 *
 * A music video waits for [CanvasLookup.settled] before its video starts: a Canvas comes first,
 * and the video must not start only to be swapped for it a moment later.
 */
@Composable
fun rememberCanvasLookup(
    metadata: MediaMetadata,
    enabled: Boolean,
    repository: CanvasRepository = CanvasRepository.shared,
): CanvasLookup {
    val context = LocalContext.current.applicationContext
    LaunchedEffect(context) {
        CanvasRepository.ensureDiskCache(context.cacheDir)
    }
    val query =
        remember(
            metadata.id,
            metadata.title,
            metadata.artists,
            metadata.album?.title,
            metadata.duration,
            metadata.spotifyTrackId,
            metadata.isPodcast,
            metadata.isMusicVideo,
        ) {
            metadata.toCanvasQuery()
        }
    // The Appearance-settings switch: off means no lookup and no request at all.
    val allowed by rememberVibraSetting(CanvasEnabledKey, defaultValue = true)
    val priorityRaw by rememberVibraSetting(CanvasFormatPriorityKey, defaultValue = CanvasFormatPriority.AUTO.storedValue)
    val priority = remember(priorityRaw) { CanvasFormatPriority.fromStoredValue(priorityRaw) }
    val identified = allowed && query != null
    var found by remember(metadata.id, priority) { mutableStateOf(query?.let { repository.cached(it, priority)?.artwork }) }
    var settled by remember(metadata.id, priority) { mutableStateOf(query?.let { repository.cached(it, priority) } != null) }
    LaunchedEffect(query, identified, enabled, priority) {
        if (!allowed) {
            found = null
            CanvasDiagnosticsStore.recordLookup(metadata.id, null, CanvasCacheStatus.DISABLED, 0L)
            return@LaunchedEffect
        }
        if (query == null) {
            found = null
            return@LaunchedEffect
        }
        // Closed player: keep what is known (it is ready when the player reopens), search nothing.
        if (!enabled) return@LaunchedEffect
        // A slow lookup does not hold a music video back for ever.
        val patience = launch {
            delay(MusicVideoPatienceMillis)
            settled = true
        }
        // Skipping through tracks must not fire a lookup per track.
        if (repository.cached(query, priority) == null) delay(LookupDebounceMillis)
        found = repository.canvasFor(query, priority)
        settled = true
        patience.cancel()
    }
    return CanvasLookup(
        artwork = found?.takeIf { identified && it.mediaId == metadata.id },
        settled = settled || !identified,
    )
}

/**
 * What the cover may show for [mediaId]: the Canvas, only if it was found for this very track and
 * ambient motion is allowed. A Canvas comes before the track's own music video (see
 * [musicVideoAllowed]).
 */
internal fun canvasForSurface(
    canvas: CanvasArtwork?,
    mediaId: String,
    ambientAllowed: Boolean,
): CanvasArtwork? = canvas?.takeIf { ambientAllowed && it.mediaId == mediaId }

/**
 * Whether a track's music video may play over its cover: motion allowed, videos not turned off
 * ("Songs only"), the Canvas lookup over and no Canvas found.
 */
internal fun musicVideoAllowed(
    ambientAllowed: Boolean,
    songsOnly: Boolean,
    canvas: CanvasLookup,
): Boolean = ambientAllowed && !songsOnly && canvas.settled && canvas.artwork == null

internal enum class CanvasStage { Idle, Preparing, Ready, Visible, Failed }

/**
 * The life of one Canvas on screen: Idle → Preparing → Ready (a frame was really rendered) →
 * Visible (the dissolve is done). Failure tries the alternate rendition once, then gives up for
 * good. Plain Kotlin, so the rules are tested without a device.
 */
@Stable
internal class CanvasPresentation(urls: List<String>) {
    private val urls = ImmutableList.copyOf(urls)
    var stage by mutableStateOf(CanvasStage.Idle)
        private set
    private var index = 0

    /** The rendition being played. */
    val url: String get() = urls[index]

    /** A player is built only when asked for, and only once. */
    fun prepare(requested: Boolean): Boolean {
        if (!requested || stage != CanvasStage.Idle) return false
        stage = CanvasStage.Preparing
        return true
    }

    /** The decoder rendered a frame; ExoPlayer merely being READY does not count. */
    fun firstFrame(): Boolean {
        if (stage != CanvasStage.Preparing) return false
        stage = CanvasStage.Ready
        return true
    }

    fun revealed() {
        if (stage == CanvasStage.Ready) stage = CanvasStage.Visible
    }

    /** True when the alternate rendition should now be tried. */
    fun failed(): Boolean {
        if (stage == CanvasStage.Idle || stage == CanvasStage.Failed) return false
        if (index < urls.lastIndex) {
            index++
            stage = CanvasStage.Preparing
            return true
        }
        stage = CanvasStage.Failed
        return false
    }

    /** The player was released while the sheet is closed; a failed Canvas stays failed. */
    fun park() {
        if (stage != CanvasStage.Failed) {
            stage = CanvasStage.Idle
            index = 0
        }
    }

    val showing: Boolean get() = stage == CanvasStage.Ready || stage == CanvasStage.Visible
}

/** A reveal jumps instead of dissolving when animations are off or the cover is not on screen yet. */
internal fun revealSnaps(animationsDisabled: Boolean, target: Float, surfaceVisibility: Float): Boolean =
    animationsDisabled || (target > 0f && surfaceVisibility <= 0.001f)

/** One Canvas clip played into one surface via the shared [CanvasVideoPool]. */
@Stable
internal class CanvasPlayback(
    private val context: Context,
    private val canvas: CanvasArtwork,
    portrait: Boolean = false,
) {
    private val presentation = CanvasPresentation(canvas.playbackUrls(portrait))
    private var activePolicy: CanvasBandwidthPolicy = CanvasBandwidthPolicy.UNRESTRICTED

    var player by mutableStateOf<ExoPlayer?>(null)
        private set
    var stage by mutableStateOf(CanvasStage.Idle)
        private set
    var aspectRatio by mutableStateOf(1f)
        private set

    /** 0 → 1 while the Canvas dissolves in over the cover. */
    val reveal = Animatable(0f)

    fun prepare(requested: Boolean) {
        if (!presentation.prepare(requested)) return
        stage = presentation.stage
        activePolicy = resolveCanvasBandwidthPolicy(context)
        val listener = listenerFor()
        val pooled =
            CanvasVideoPool.acquire(
                context = context,
                owner = this,
                listener = listener,
                policy = activePolicy,
                onEvicted = {
                    player = null
                    presentation.park()
                    stage = presentation.stage
                },
            )
        player = pooled
        pooled.setMediaItem(MediaItem.fromUri(presentation.url))
        pooled.prepare()
    }

    fun revealed() {
        presentation.revealed()
        stage = presentation.stage
    }

    /** The sheet has been closed or backgrounded: release the decoder; the cover is all that shows. */
    fun park() {
        release(releaseUnderlying = true)
        presentation.park()
        stage = presentation.stage
    }

    fun release(releaseUnderlying: Boolean = false) {
        if (player == null) return
        player = null
        CanvasVideoPool.detach(this, releaseNow = releaseUnderlying)
    }

    private fun listenerFor() =
        object : Player.Listener {
            override fun onRenderedFirstFrame() {
                if (player == null) return
                if (presentation.firstFrame()) stage = presentation.stage
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (player == null) return
                if (videoSize.width > 0 && videoSize.height > 0) {
                    aspectRatio = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                    CanvasDiagnosticsStore.recordPlaybackTelemetry(
                        mediaId = canvas.mediaId,
                        streamUrl = presentation.url,
                        width = videoSize.width,
                        height = videoSize.height,
                        codec = null,
                        meteredCapped = activePolicy.isCapped,
                    )
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                if (player == null) return
                val selectedVideoFormat =
                    tracks.groups
                        .asSequence()
                        .filter { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
                        .flatMap { group ->
                            (0 until group.length).asSequence().filter { group.isTrackSelected(it) }.map { group.getTrackFormat(it) }
                        }.firstOrNull()
                if (selectedVideoFormat != null) {
                    val codec = selectedVideoFormat.codecs ?: selectedVideoFormat.sampleMimeType?.substringAfter('/')
                    CanvasDiagnosticsStore.recordPlaybackTelemetry(
                        mediaId = canvas.mediaId,
                        streamUrl = presentation.url,
                        width = selectedVideoFormat.width.coerceAtLeast(0),
                        height = selectedVideoFormat.height.coerceAtLeast(0),
                        codec = codec,
                        meteredCapped = activePolicy.isCapped,
                    )
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val video = player ?: return
                if (presentation.failed()) {
                    stage = presentation.stage
                    video.setMediaItem(MediaItem.fromUri(presentation.url))
                    video.prepare()
                } else {
                    stage = presentation.stage
                    release(releaseUnderlying = false)
                }
            }
        }
}

/**
 * [canvas] playing over the cover image, centre-cropped to the layer's box. [prepareWhen] says
 * when its player may exist, [active] when it may run, [visibility] fades it with the sheet.
 * Transparent until a frame has been rendered; if anything fails it stays transparent.
 *
 * With [portrait] the vertical rendition fills the whole box (the player screen, behind the
 * controls) and a soft scrim keeps the controls readable over it; otherwise it is the cover's.
 */
@Composable
internal fun CanvasSurface(
    canvas: CanvasArtwork,
    active: () -> Boolean,
    prepareWhen: () -> Boolean,
    visibility: () -> Float,
    modifier: Modifier = Modifier,
    portrait: Boolean = false,
    overlayProgress: () -> Float = { 0f },
    displayed: Boolean = true,
    onLoading: () -> Unit = {},
    onFirstFrame: () -> Unit = {},
    onRevealed: () -> Unit = {},
    onFailed: () -> Unit = {},
    onParked: () -> Unit = {},
) {
    val context = LocalContext.current.applicationContext
    val playback = remember(canvas, portrait) { CanvasPlayback(context, canvas, portrait) }
    val latestOnLoading by rememberUpdatedState(onLoading)
    val latestOnFirstFrame by rememberUpdatedState(onFirstFrame)
    val latestOnRevealed by rememberUpdatedState(onRevealed)
    val latestOnFailed by rememberUpdatedState(onFailed)
    val latestOnParked by rememberUpdatedState(onParked)
    DisposableEffect(playback) {
        onDispose {
            // Detach without destroying the pooled player on track swap; ON_STOP/park releases it.
            playback.release(releaseUnderlying = false)
            latestOnParked()
        }
    }
    val currentActive by rememberUpdatedState(active)
    val currentPrepare by rememberUpdatedState(prepareWhen)
    val currentVisibility by rememberUpdatedState(visibility)
    val currentDisplayed by rememberUpdatedState(displayed)

    LaunchedEffect(playback) {
        snapshotFlow { currentPrepare() }.collectLatest { wanted ->
            if (wanted) {
                playback.prepare(true)
            } else {
                playback.player?.playWhenReady = false
                delay(ParkDelayMillis)
                playback.park()
            }
        }
    }
    // Paused whenever the cover is not settled in front or parked: no decoding for a hidden surface.
    LaunchedEffect(playback) {
        snapshotFlow { currentActive() && currentPrepare() && playback.player != null }.collect { running ->
            playback.player?.playWhenReady = running
        }
    }
    LaunchedEffect(playback, playback.stage) {
        when (playback.stage) {
            CanvasStage.Preparing -> latestOnLoading()
            CanvasStage.Ready, CanvasStage.Visible -> latestOnFirstFrame()
            CanvasStage.Failed -> latestOnFailed()
            CanvasStage.Idle -> latestOnParked()
        }
    }
    val shown = displayed && (playback.stage == CanvasStage.Ready || playback.stage == CanvasStage.Visible)
    val animationsDisabled = rememberReducedMotion()
    LaunchedEffect(playback, shown) {
        val target = if (shown) 1f else 0f
        if (revealSnaps(animationsDisabled, target, currentVisibility())) {
            playback.reveal.snapTo(target)
        } else {
            playback.reveal.animateTo(target, VibraMotion.dissolveSpec(reducedMotion = false))
        }
        if (shown) playback.revealed()
    }
    LaunchedEffect(playback) {
        snapshotFlow {
            currentDisplayed &&
                (playback.stage == CanvasStage.Ready || playback.stage == CanvasStage.Visible) &&
                playback.reveal.value >= 0.999f &&
                currentVisibility() >= 0.999f
        }.distinctUntilChanged().collect { opaque ->
            if (opaque) latestOnRevealed()
        }
    }
    val video = playback.player ?: return
    val realBlurEnabled = rememberRealBlurEnabled()
    key(playback, video) {
        // The video, recorded once so both the lower-half portrait blur and the unified Queue/Lyrics
        // 1/4-res live overlay blur draw the very same TextureView frames (0 extra decoding).
        val frames = rememberGraphicsLayer()
        val portraitBlurredLayer = rememberGraphicsLayer()
        val portraitMaskedLayer = rememberGraphicsLayer()
        val overlayBlurredLayer = rememberGraphicsLayer()
        val density = LocalDensity.current
        val portraitBlurSmallPx = with(density) { PortraitBlur.toPx() * OverlayCanvasBlurScale }
        val overlayBlurSmallPx = with(density) { OverlayCanvasBlur.toPx() * OverlayCanvasBlurScale }
        val portraitBlurEffect =
            remember(portraitBlurSmallPx, realBlurEnabled) {
                if (realBlurEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    cachedClampedBlurEffect(portraitBlurSmallPx)
                } else {
                    null
                }
            }
        val overlayBlurEffect =
            remember(overlayBlurSmallPx, realBlurEnabled) {
                if (realBlurEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    cachedClampedBlurEffect(overlayBlurSmallPx)
                } else {
                    null
                }
            }
        Box(modifier.clipToBounds().graphicsLayer { alpha = playback.reveal.value * currentVisibility() }) {
            Box(
                Modifier.fillMaxSize().drawWithContent {
                    if (portrait) frames.record { this@drawWithContent.drawContent() }
                    drawContent()
                },
            ) {
                AndroidView(
                    factory = { viewContext -> TextureView(viewContext).also(video::setVideoTextureView) },
                    onRelease = video::clearVideoTextureView,
                    modifier = Modifier.fillMaxSize().canvasCentreCrop(playback.aspectRatio),
                )
            }
            if (portrait) {
                // The lower part carries the title and the controls. The picture there blurs
                // progressively (from nothing, higher up, to PortraitBlur) and darkens a little,
                // as the cover's own backdrop does behind them. Skipped once full overlay blur takes over.
                if (portraitBlurEffect != null) {
                    Box(
                        Modifier.fillMaxWidth()
                            .fillMaxHeight(1f - PortraitBlurStart)
                            .align(Alignment.BottomCenter)
                            .graphicsLayer {
                                val restAlpha = (1f - overlayProgress().coerceIn(0f, 1f)).coerceIn(0f, 1f)
                                alpha = restAlpha
                                compositingStrategy = CompositingStrategy.Auto
                                // The clamped blur spreads the band's top row above its bounds (a smeared strip).
                                clip = true
                            }.drawWithCache {
                                val fadeEnd = (PortraitBlurFull - PortraitBlurStart) / (1f - PortraitBlurStart)
                                val maskBrush =
                                    Brush.verticalGradient(
                                        0f to Color.Transparent,
                                        fadeEnd to Color.Black,
                                    )
                                onDrawWithContent {
                                    if (overlayProgress() >= 0.995f) return@onDrawWithContent
                                    val sourceTop = size.height * PortraitBlurStart / (1f - PortraitBlurStart)
                                    val smallW = (size.width * OverlayCanvasBlurScale).roundToInt().coerceAtLeast(1)
                                    val smallH = (size.height * OverlayCanvasBlurScale).roundToInt().coerceAtLeast(1)
                                    portraitBlurredLayer.renderEffect = portraitBlurEffect
                                    portraitBlurredLayer.clip = true
                                    portraitMaskedLayer.clip = true
                                    // DstIn must mask only this 1/4-res layer, never the screen behind it.
                                    portraitMaskedLayer.compositingStrategy = androidx.compose.ui.graphics.layer.CompositingStrategy.Offscreen
                                    portraitBlurredLayer.record(IntSize(smallW, smallH)) {
                                        scale(OverlayCanvasBlurScale, Offset.Zero) {
                                            translate(top = -sourceTop) {
                                                drawLayer(frames)
                                            }
                                        }
                                    }
                                    portraitMaskedLayer.record(IntSize(smallW, smallH)) {
                                        drawLayer(portraitBlurredLayer)
                                        drawRect(
                                            brush = maskBrush,
                                            blendMode = BlendMode.DstIn,
                                        )
                                    }
                                    scale(1f / OverlayCanvasBlurScale, Offset.Zero) {
                                        drawLayer(portraitMaskedLayer)
                                    }
                                }
                            },
                    )
                }
                Box(
                    Modifier.fillMaxSize()
                        .graphicsLayer {
                            alpha = (1f - overlayProgress().coerceIn(0f, 1f)).coerceIn(0f, 1f)
                        }.drawWithCache {
                            val scrimBrush =
                                Brush.verticalGradient(
                                    PortraitBlurStart to Color.Transparent,
                                    PortraitBlurFull to Color.Black.copy(alpha = PortraitScrimAlpha),
                                    1f to Color.Black.copy(alpha = PortraitScrimAlpha),
                                )
                            onDrawBehind {
                                drawRect(brush = scrimBrush)
                            }
                        },
                )
                // Unified live 1/4-res GPU blur behind Queue & Lyrics (6.25% pixels, single cached
                // RenderEffect, smooth 0->1 crossfade with zero per-frame radius reallocations).
                if (overlayBlurEffect != null) {
                    Box(
                        Modifier.fillMaxSize()
                            .graphicsLayer {
                                alpha = smootherstep(overlayProgress().coerceIn(0f, 1f))
                            }.drawWithContent {
                                if (overlayProgress() <= 0.001f || size.width <= 1f || size.height <= 1f) {
                                    return@drawWithContent
                                }
                                val smallW = (size.width * OverlayCanvasBlurScale).roundToInt().coerceAtLeast(1)
                                val smallH = (size.height * OverlayCanvasBlurScale).roundToInt().coerceAtLeast(1)
                                overlayBlurredLayer.renderEffect = overlayBlurEffect
                                overlayBlurredLayer.record(IntSize(smallW, smallH)) {
                                    scale(OverlayCanvasBlurScale, Offset.Zero) {
                                        drawLayer(frames)
                                    }
                                }
                                scale(1f / OverlayCanvasBlurScale, Offset.Zero) {
                                    drawLayer(overlayBlurredLayer)
                                }
                            },
                    )
                }
            }
        }
    }
}

/** Measures the content to cover the incoming box at [aspectRatio], centred (the box clips it). */
private fun Modifier.canvasCentreCrop(aspectRatio: Float): Modifier =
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
        layout(width, height) { placeable.place((width - contentWidth) / 2, (height - contentHeight) / 2) }
    }

/** The cover dissolving into the Canvas, once its first frame is on the surface. */
private const val RevealMillis = 450

/** Under a full-screen Canvas: the blur and the darkening ramp up between these heights of the screen. */
private const val PortraitBlurStart = 0.52f
private const val PortraitBlurFull = 0.80f
private val PortraitBlur = 14.dp

/** Live blur radius and 1/4-res downscale behind Queue & Lyrics on portrait Canvas. */
private val OverlayCanvasBlur = 34.dp
private const val OverlayCanvasBlurScale = 0.25f

/** A light darkening for the controls; the blur does most of the work. */
private const val PortraitScrimAlpha = 0.32f

/** How long a closed sheet keeps the decoder, so reopening soon finds the Canvas ready and it can grow with the cover. */
private const val ParkDelayMillis = 15_000L

/** An uncached lookup waits this long, so skipping through the queue does not search every track. */
private const val LookupDebounceMillis = 250L

/** How long a music video waits for its Canvas lookup before it starts anyway. */
private const val MusicVideoPatienceMillis = 4_000L

private const val MinBufferMillis = 2_000
private const val MaxBufferMillis = 8_000
private const val StartBufferMillis = 500
