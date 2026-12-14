/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import android.content.Context
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import app.vibra.ui.motion.VibraMotion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import app.vibra.ui.motion.rememberReducedMotion
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.playback.ChunkedDataSource
import moe.rukamori.archivetune.playback.MusicService
import moe.rukamori.archivetune.playback.stream.ArtworkVideoStream
import moe.rukamori.archivetune.playback.stream.ArtworkVideoStreams
import okhttp3.OkHttpClient

/*
 * ─────────────────────────────────────────────────────────────────────────────────────
 *  ARTWORK VIDEO — a music video playing in place of the cover
 * ─────────────────────────────────────────────────────────────────────────────────────
 *
 *  When the track is a music video the engine resolves, with its audio, a light
 *  video-only stream (ArtworkVideoStreams). The cover layer then plays it on top of the
 *  cover image: muted, centre-cropped like a cover, and following the audio player
 *  (play/pause, seeks, speed). Drift beyond DriftToleranceMillis is corrected by a seek
 *  that lands a little ahead of the audio and waits for it there (see align).
 *
 *  Cost is kept to the settled player: the video player is built only once the sheet is
 *  fully open, pauses while the queue, the lyrics or another app cover it, and is
 *  released when the sheet closes. Until its first frame, or if anything fails, the cover
 *  image underneath simply stays.
 *
 *  The backdrop follows the video frame by frame: the cover's content, video included, is
 *  drawn a second time, small and blurred, by LiveCoverExtension (no pixel is read back).
 * ─────────────────────────────────────────────────────────────────────────────────────
 */

/**
 * The picture of [metadata]'s music video while [enabled], once the engine has resolved one
 * (else null). If the track's own resolution brought none (its audio came from the cache),
 * [request] asks for it after a moment.
 */
@Composable
fun rememberArtworkVideoStream(
    metadata: MediaMetadata,
    enabled: Boolean,
    request: (mediaId: String) -> Unit,
    allowFallbackRequest: Boolean = true,
): ArtworkVideoStream? {
    val supportsVideo = metadata.isMusicVideo || metadata.isPodcast
    if (!supportsVideo || !enabled) return null
    val stream by remember(metadata.id) { ArtworkVideoStreams.stream(metadata.id) }.collectAsStateWithLifecycle(null)
    val current by rememberUpdatedState(stream)
    LaunchedEffect(metadata.id, allowFallbackRequest) {
        if (!allowFallbackRequest) return@LaunchedEffect
        delay(RequestDelayMillis)
        if (current == null) request(metadata.id)
    }
    return stream
}

/** The current track's video while it shows a picture: the live backdrop shares its reveal. */
@Stable
class CurrentArtworkVideo {
    internal var playback by mutableStateOf<ArtworkVideoPlayback?>(null)
}

/** One video stream played into one surface (see the file header). */
@Stable
internal class ArtworkVideoPlayback(
    private val context: Context,
    val stream: ArtworkVideoStream,
    private val source: (ArtworkVideoStream) -> MediaSource = ::mediaSource,
) {
    var player by mutableStateOf<ExoPlayer?>(null)
        private set
    var hasFrame by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set

    /** 0 → 1 while the video, and the live backdrop with it, dissolve in over the cover. */
    val reveal = Animatable(0f)

    // Wakes the sync loop early: the audio played, paused, jumped or changed speed, or the
    // video became ready after a seek.
    private val nudge = Channel<Unit>(Channel.CONFLATED)

    // How far ahead of the audio a seek lands (see align); grows when seeks take longer.
    private var seekLead = InitialSeekLeadMillis
    private var seeking = false

    /** Builds the player while [prepareWhen] holds (releasing it after parking), then keeps it following [master] while [active] holds. */
    suspend fun follow(
        master: Player,
        active: () -> Boolean,
        prepareWhen: () -> Boolean = active,
    ) = coroutineScope {
        val listener =
            object : Player.Listener {
                override fun onEvents(
                    player: Player,
                    events: Player.Events,
                ) {
                    if (events.containsAny(
                            Player.EVENT_IS_PLAYING_CHANGED,
                            Player.EVENT_POSITION_DISCONTINUITY,
                            Player.EVENT_PLAYBACK_PARAMETERS_CHANGED,
                            Player.EVENT_MEDIA_ITEM_TRANSITION,
                        )
                    ) {
                        nudge.trySend(Unit)
                    }
                }
            }
        snapshotFlow(prepareWhen).collectLatest { wanted ->
            if (!wanted) {
                player?.playWhenReady = false
                delay(ParkDelayMillis)
                if (player != null) {
                    hasFrame = false
                    seeking = false
                    release()
                }
                return@collectLatest
            }
            if (failed) return@collectLatest
            // It starts where the audio will be once it is ready, so its first frame — the one
            // the cover dissolves into — is already the right one (not the video's opening).
            val video = player ?: build(startAt = master.currentPosition + if (master.isPlaying) seekLead else 0L).also {
                seeking = master.isPlaying
                player = it
            }
            snapshotFlow(active).collectLatest { activeNow ->
                if (!activeNow || failed) {
                    video.playWhenReady = false
                    return@collectLatest
                }
                master.addListener(listener)
                try {
                    while (!failed) {
                        val wait = align(video, master, true)
                        if (wait == Long.MAX_VALUE) {
                            nudge.receive()
                        } else {
                            withTimeoutOrNull(wait) { nudge.receive() }
                        }
                    }
                } finally {
                    master.removeListener(listener)
                    video.playWhenReady = false
                }
            }
        }
    }

    fun release() {
        val existing = player
        player = null
        hasFrame = false
        seeking = false
        existing?.release()
    }

    /**
     * Brings the video to the audio's position and play state; returns how long until the
     * next check. A seek takes a moment (download, decode from a keyframe) while the audio
     * keeps going, so a playing seek lands [seekLead] ahead and the video waits there,
     * paused, for the audio to arrive — then both run together.
     */
    private fun align(
        video: ExoPlayer,
        master: Player,
        active: Boolean,
    ): Long {
        if (!active || master.currentMediaItem?.mediaId != stream.mediaId) {
            video.playWhenReady = false
            return SyncIntervalMillis
        }
        val speed = master.playbackParameters.speed
        if (video.playbackParameters.speed != speed) video.setPlaybackSpeed(speed)
        val target = master.currentPosition
        val playing = master.isPlaying
        val duration = video.duration
        // A video shorter than its audio rests on its last frame.
        if (duration != C.TIME_UNSET && target >= duration - DriftToleranceMillis) {
            video.playWhenReady = false
            return if (playing) SyncIntervalMillis else Long.MAX_VALUE
        }
        if (video.playbackState == Player.STATE_BUFFERING) {
            video.playWhenReady = false
            return SyncIntervalMillis
        }
        val ahead = video.currentPosition - target
        if (seeking && ahead < -DriftToleranceMillis) seekLead = (seekLead * 3 / 2).coerceAtMost(MaxSeekLeadMillis)
        seeking = false
        val lead = if (playing) seekLead else 0L
        if (ahead < -DriftToleranceMillis || ahead > lead + DriftToleranceMillis) {
            video.playWhenReady = false
            video.seekTo(target + lead)
            seeking = playing
            return SyncIntervalMillis
        }
        if (playing && ahead > DriftToleranceMillis) {
            // Landed ahead: hold the frame until the audio gets there.
            video.playWhenReady = false
            return (ahead / speed).toLong()
        }
        video.playWhenReady = playing
        return if (playing) SyncIntervalMillis else Long.MAX_VALUE
    }

    @OptIn(UnstableApi::class)
    private fun build(startAt: Long): ExoPlayer =
        ExoPlayer
            .Builder(context)
            .setLoadControl(
                DefaultLoadControl
                    .Builder()
                    .setBufferDurationsMs(MinBufferMillis, MaxBufferMillis, StartBufferMillis, StartBufferMillis)
                    .build(),
            ).build()
            .apply {
                volume = 0f
                addListener(
                    object : Player.Listener {
                        override fun onRenderedFirstFrame() {
                            if (player !== this@apply || failed) return
                            hasFrame = true
                        }

                        override fun onPlaybackStateChanged(playbackState: Int) {
                            if (player !== this@apply) return
                            nudge.trySend(Unit)
                        }

                        override fun onPlayerError(error: PlaybackException) {
                            if (player !== this@apply) return
                            failed = true
                            hasFrame = false
                            ArtworkVideoStreams.markFailed(stream.mediaId)
                        }
                    },
                )
                setMediaSource(source(stream), startAt)
                prepare()
            }
}

/**
 * [stream] playing over the cover image, centre-cropped to the layer's box. [active] says
 * when it may play (it is built the first time it holds); [visibility] fades it with the
 * sheet; [current], for the current track only, lets the live backdrop dissolve with it.
 */
@Composable
internal fun ArtworkVideoSurface(
    stream: ArtworkVideoStream,
    master: Player,
    active: () -> Boolean,
    visibility: () -> Float,
    current: CurrentArtworkVideo?,
    pictureAspect: Float? = null,
    modifier: Modifier = Modifier,
    source: (ArtworkVideoStream) -> MediaSource = ::mediaSource,
    prepareWhen: () -> Boolean = active,
    displayed: Boolean = true,
    onLoading: () -> Unit = {},
    onFirstFrame: () -> Unit = {},
    onFailed: () -> Unit = {},
    onParked: () -> Unit = {},
) {
    val context = LocalContext.current.applicationContext
    val playback = remember(stream) { ArtworkVideoPlayback(context, stream, source) }
    val latestOnLoading by rememberUpdatedState(onLoading)
    val latestOnFirstFrame by rememberUpdatedState(onFirstFrame)
    val latestOnFailed by rememberUpdatedState(onFailed)
    val latestOnParked by rememberUpdatedState(onParked)
    DisposableEffect(playback) {
        onDispose {
            playback.release()
            latestOnParked()
        }
    }
    // The layer stays the same while it turns from current to fading: read the latest rule.
    val currentActive by rememberUpdatedState(active)
    val currentPrepare by rememberUpdatedState(prepareWhen)
    val currentVisibility by rememberUpdatedState(visibility)
    LaunchedEffect(playback, master) { playback.follow(master, { currentActive() }, { currentPrepare() }) }
    LaunchedEffect(playback, playback.player, playback.hasFrame, playback.failed) {
        when {
            playback.failed -> latestOnFailed()
            playback.hasFrame -> latestOnFirstFrame()
            playback.player != null -> latestOnLoading()
            else -> latestOnParked()
        }
    }
    val shown = displayed && playback.hasFrame && !playback.failed
    if (current != null) {
        DisposableEffect(current, playback, shown) {
            if (shown) current.playback = playback
            onDispose { if (current.playback === playback) current.playback = null }
        }
    }
    // The cover dissolves into the video once its first frame is on the surface.
    val animationsDisabled = rememberReducedMotion()
    LaunchedEffect(playback, shown) {
        val target = if (shown) 1f else 0f
        if (animationsDisabled || (shown && currentVisibility() <= 0.001f)) {
            // Un frame pronto prima di metà apertura attende dietro la stessa curva del foglio.
            playback.reveal.snapTo(target)
        } else {
            playback.reveal.animateTo(target, VibraMotion.dissolveSpec(reducedMotion = false))
        }
    }
    val video = playback.player ?: return
    val bandZoom = videoBandZoom(stream.aspectRatio, pictureAspect)
    key(video) {
        AndroidView(
            factory = { viewContext -> TextureView(viewContext).also(video::setVideoTextureView) },
            onRelease = video::clearVideoTextureView,
            modifier =
                modifier
                    .centreCrop(stream.aspectRatio)
                    .graphicsLayer {
                        alpha = playback.reveal.value * visibility()
                        scaleX = bandZoom
                        scaleY = bandZoom
                    },
        )
    }
}

/** Measures the content to cover the incoming box at [aspectRatio], centred (the box clips it). */
private fun Modifier.centreCrop(aspectRatio: Float): Modifier =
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

@OptIn(UnstableApi::class)
private fun mediaSource(stream: ArtworkVideoStream): ProgressiveMediaSource {
    val http = OkHttpDataSource.Factory(VideoHttp.client).setDefaultRequestProperties(stream.requestHeaders)
    // googlevideo throttles long open-ended reads: the same chunked requests as the audio.
    val chunked = DataSource.Factory { ChunkedDataSource(http.createDataSource(), MusicService.CHUNK_LENGTH) }
    return ProgressiveMediaSource.Factory(chunked).createMediaSource(MediaItem.fromUri(stream.url))
}

private object VideoHttp {
    val client: OkHttpClient by lazy {
        OkHttpClient
            .Builder()
            .proxy(YouTube.streamOkHttpProxy)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }
}

/** How long the track's own resolution is given to bring the video before asking for it. */
private const val RequestDelayMillis = 1_500L

/** Time the closed/backgrounded video player stays warm before releasing its MediaCodec decoder. */
private const val ParkDelayMillis = 2_000L

/** How often the video is checked against the audio (events also trigger a check). */
private const val SyncIntervalMillis = 500L

/** Drift between video and audio tolerated before a seek; below it lips still read in sync. */
private const val DriftToleranceMillis = 250L

/** How far ahead of a playing audio a seek first lands, and at most (see align). */
private const val InitialSeekLeadMillis = 600L
private const val MaxSeekLeadMillis = 3_000L

private const val MinBufferMillis = 4_000
private const val MaxBufferMillis = 15_000
private const val StartBufferMillis = 500

/** The cover dissolving into the video (and the cover's backdrop into the live one). */
private const val RevealMillis = 900
