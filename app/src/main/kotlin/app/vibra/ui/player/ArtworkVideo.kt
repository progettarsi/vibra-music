/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import android.content.Context
import android.os.Build
import android.os.SystemClock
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
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import app.vibra.ui.components.VibraRenderMode
import app.vibra.ui.components.rememberVibraRenderMode
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.rememberReducedMotion
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.playback.ChunkedDataSource
import moe.rukamori.archivetune.playback.MusicService
import moe.rukamori.archivetune.playback.stream.ArtworkVideoStream
import moe.rukamori.archivetune.playback.stream.ArtworkVideoStreams
import moe.rukamori.archivetune.playback.stream.ArtworkVideoVariant
import okhttp3.OkHttpClient

/*
 * ─────────────────────────────────────────────────────────────────────────────────────
 *  ARTWORK VIDEO — a music video playing in place of the cover
 * ─────────────────────────────────────────────────────────────────────────────────────
 *
 *  When the track is a music video the engine resolves, with its audio, an ascending
 *  ladder of light video-only tiers (ArtworkVideoStreams). Playback always fast-starts
 *  on the lightest tier behind the static cover, verifies sustained native smoothness
 *  via ArtworkVideoHealthMonitor before dissolving in, and returns smoothly to the cover
 *  on any stall, rebuffer, seek, or player reopen.
 *
 *  Once sustained smoothness, buffer health, and measured throughput headroom are proven,
 *  ArtworkVideoQualityController pre-warms the next tier in a hidden standby decoder
 *  underneath the active surface and crossfades atomically with zero stutter or ping-pong.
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

/** One bound ExoPlayer instance paired with its own sync & real-time smoothness monitor. */
@Stable
internal class ArtworkVideoSlot(
    val id: Long,
    val tier: Int,
    val variant: ArtworkVideoVariant,
    val player: ExoPlayer,
    val sync: ArtworkVideoSyncController = ArtworkVideoSyncController(),
    val health: ArtworkVideoHealthMonitor = ArtworkVideoHealthMonitor(),
) {
    @Volatile
    var hasFirstFrame: Boolean = false

    @Volatile
    var failed: Boolean = false
}

/** One video stream played into one (or temporarily two during upgrade) surfaces. */
@Stable
internal class ArtworkVideoPlayback(
    private val context: Context,
    val stream: ArtworkVideoStream,
    private val customSource: ((ArtworkVideoStream) -> MediaSource)? = null,
) {
    private val variants: List<ArtworkVideoVariant> = stream.orderedVariants
    private val quality = ArtworkVideoQualityController(variants)
    private val bandwidth = ArtworkVideoBandwidthEstimator()

    var activeSlot by mutableStateOf<ArtworkVideoSlot?>(null)
        private set
    var standbySlot by mutableStateOf<ArtworkVideoSlot?>(null)
        private set
    var isSmoothlyVisible by mutableStateOf(false)
        private set
    var isWarmingUp by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set

    val player: ExoPlayer?
        get() = activeSlot?.player

    /** 0 → 1 while the verified smooth video, and the live backdrop with it, dissolve in over the cover. */
    val reveal = Animatable(0f)

    /** 0 → 1 while an upgraded standby surface dissolves cleanly under the outgoing active surface. */
    val swapProgress = Animatable(0f)

    // Wakes the sync loop early: audio state changes, video state changes, or swap completion.
    private val nudge = Channel<Unit>(Channel.CONFLATED)
    private var swapJob: Job? = null

    @OptIn(UnstableApi::class)
    private val transferListener =
        object : TransferListener {
            override fun onTransferInitializing(
                source: DataSource,
                dataSpec: DataSpec,
                isNetwork: Boolean,
            ) = Unit

            override fun onTransferStart(
                source: DataSource,
                dataSpec: DataSpec,
                isNetwork: Boolean,
            ) {
                if (isNetwork) bandwidth.onTransferStart(SystemClock.elapsedRealtime())
            }

            override fun onBytesTransferred(
                source: DataSource,
                dataSpec: DataSpec,
                isNetwork: Boolean,
                bytesTransferred: Int,
            ) {
                if (isNetwork) bandwidth.onBytesTransferred(SystemClock.elapsedRealtime(), bytesTransferred)
            }

            override fun onTransferEnd(
                source: DataSource,
                dataSpec: DataSpec,
                isNetwork: Boolean,
            ) {
                if (isNetwork) bandwidth.onTransferEnd(SystemClock.elapsedRealtime())
            }
        }

    /** Builds the player while [prepareWhen] holds (releasing after parking), keeping it synced while [active] holds. */
    suspend fun follow(
        masterProvider: () -> Player?,
        active: () -> Boolean,
        prepareWhen: () -> Boolean = active,
        allowUpgrades: () -> Boolean = { true },
    ) = coroutineScope {
        val listener =
            object : Player.Listener {
                override fun onEvents(
                    player: Player,
                    events: Player.Events,
                ) {
                    if (events.contains(Player.EVENT_POSITION_DISCONTINUITY)) {
                        activeSlot?.sync?.onMasterDiscontinuity()
                        standbySlot?.sync?.onMasterDiscontinuity()
                    }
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
        snapshotFlow { prepareWhen() && masterProvider() != null }.collectLatest { wanted ->
            if (!wanted) {
                cancelSwapAndStandby()
                isSmoothlyVisible = false
                isWarmingUp = false
                activeSlot?.let { slot ->
                    slot.player.playWhenReady = false
                    slot.health.reset()
                }
                quality.onActiveHealth(SystemClock.elapsedRealtime(), isHealthy = false, failure = VideoHealthFailure.NONE)
                delay(ParkDelayMillis)
                if (activeSlot != null) {
                    releaseForPark()
                }
                return@collectLatest
            }
            if (failed) return@collectLatest
            val master = masterProvider() ?: return@collectLatest
            ensureActiveSlot(master)
            snapshotFlow { active() && masterProvider() === master }.collectLatest { activeNow ->
                if (!activeNow || failed) {
                    cancelSwapAndStandby()
                    isSmoothlyVisible = false
                    isWarmingUp = false
                    activeSlot?.let { slot ->
                        slot.player.playWhenReady = false
                        slot.health.reset()
                    }
                    quality.onActiveHealth(SystemClock.elapsedRealtime(), isHealthy = false, failure = VideoHealthFailure.NONE)
                    return@collectLatest
                }
                val currentSlot = ensureActiveSlot(master)
                // Reopening always verifies smooth playback behind the cover before revealing.
                isSmoothlyVisible = false
                isWarmingUp = true
                currentSlot.health.reset()
                currentSlot.sync.onResume()
                master.addListener(listener)
                try {
                    while (!failed) {
                        val slot = ensureActiveSlot(master)
                        val wait = tick(slot, master, allowUpgrades = allowUpgrades(), scope = this)
                        if (wait == Long.MAX_VALUE) {
                            nudge.receive()
                        } else {
                            withTimeoutOrNull(wait) { nudge.receive() }
                        }
                    }
                } finally {
                    master.removeListener(listener)
                    cancelSwapAndStandby()
                    isSmoothlyVisible = false
                    isWarmingUp = false
                    activeSlot?.let { slot ->
                        slot.player.playWhenReady = false
                        slot.health.reset()
                    }
                }
            }
        }
    }

    fun release() {
        cancelSwapAndStandby()
        val existing = activeSlot
        activeSlot = null
        isSmoothlyVisible = false
        isWarmingUp = false
        bandwidth.reset()
        existing?.player?.release()
    }

    private fun releaseForPark() {
        cancelSwapAndStandby()
        val existing = activeSlot
        activeSlot = null
        isSmoothlyVisible = false
        isWarmingUp = false
        quality.onParked()
        existing?.player?.release()
    }

    private fun ensureActiveSlot(master: Player): ArtworkVideoSlot {
        activeSlot?.let { return it }
        val startAt = computeStartPosition(master)
        val tier = quality.currentTier
        return createSlot(tier = tier, startAt = startAt, isStandby = false).also {
            activeSlot = it
        }
    }

    private fun computeStartPosition(master: Player): Long =
        (master.currentPosition + if (master.isPlaying) InitialSeekLeadMillis else 0L).coerceAtLeast(0L)

    private fun tick(
        slot: ArtworkVideoSlot,
        master: Player,
        allowUpgrades: Boolean,
        scope: kotlinx.coroutines.CoroutineScope,
    ): Long {
        val nowMs = SystemClock.elapsedRealtime()
        val mediaMatches = master.currentMediaItem?.mediaId == stream.mediaId
        val masterPlaying = master.isPlaying
        val masterPositionMs = master.currentPosition
        val masterSpeed = master.playbackParameters.speed

        // Active decoder failed: step down to tier 0 cleanly if upgraded, else mark track failed.
        if (slot.failed) {
            cancelSwapAndStandby()
            isSmoothlyVisible = false
            if (slot.tier > 0) {
                quality.onActiveHealth(nowMs, isHealthy = false, failure = VideoHealthFailure.BUFFERING_STALL)
                rebuildActiveAtTier(tier = quality.currentTier, master = master)
                return WarmupCheckIntervalMillis
            } else {
                failed = true
                isWarmingUp = false
                ArtworkVideoStreams.markFailed(stream.mediaId)
                return Long.MAX_VALUE
            }
        }

        val activeDecision = alignSlot(slot, master, mediaMatches, masterPlaying, masterSpeed, masterPositionMs, nowMs)
        if (activeDecision.seekToMs != null) {
            // Seeking always hides the video behind the cover until fresh smooth frames resume.
            slot.health.reset()
            isSmoothlyVisible = false
        }

        val activeVideoPos = slot.player.currentPosition
        val activeDuration = slot.player.duration
        val activeBufferAhead = (slot.player.bufferedPosition - activeVideoPos).coerceAtLeast(0L)
        val activeAbsDrift = abs(activeVideoPos - masterPositionMs)

        val healthSnapshot =
            slot.health.evaluate(
                nowMs = nowMs,
                active = true,
                mediaMatches = mediaMatches,
                seekInFlight = slot.sync.isSeekInFlight,
                masterPlaying = masterPlaying,
                absDriftMs = activeAbsDrift,
                bufferedAheadMs = activeBufferAhead,
                videoPositionMs = activeVideoPos,
                videoDurationMs = activeDuration,
                videoPlaybackState = slot.player.playbackState,
            )

        isSmoothlyVisible = healthSnapshot.isHealthy
        isWarmingUp = !healthSnapshot.isHealthy && mediaMatches && !failed

        when (val healthAction = quality.onActiveHealth(nowMs, healthSnapshot.isHealthy, healthSnapshot.failure)) {
            QualityAction.None -> Unit
            QualityAction.AbortStandby -> cancelSwapAndStandby()
            is QualityAction.StepDownTo -> {
                cancelSwapAndStandby()
                rebuildActiveAtTier(tier = healthAction.targetTier, master = master)
                return WarmupCheckIntervalMillis
            }
            is QualityAction.StartPrewarm, is QualityAction.CommitSwap -> Unit
        }

        // Advance standby pre-warming or evaluate safe upgrade eligibility.
        val currentStandby = standbySlot
        if (currentStandby != null) {
            if (quality.state is QualityUpgradeState.Prewarming || quality.state is QualityUpgradeState.Swapping) {
                val standbyDecision =
                    alignSlot(currentStandby, master, mediaMatches, masterPlaying, masterSpeed, masterPositionMs, nowMs)
                if (standbyDecision.seekToMs != null) {
                    currentStandby.health.reset()
                }
                if (quality.state is QualityUpgradeState.Prewarming) {
                    val standbyPos = currentStandby.player.currentPosition
                    val standbyBufferAhead = (currentStandby.player.bufferedPosition - standbyPos).coerceAtLeast(0L)
                    val standbyAbsDrift = abs(standbyPos - masterPositionMs)
                    val standbyHealth =
                        currentStandby.health.evaluate(
                            nowMs = nowMs,
                            active = true,
                            mediaMatches = mediaMatches,
                            seekInFlight = currentStandby.sync.isSeekInFlight,
                            masterPlaying = masterPlaying,
                            absDriftMs = standbyAbsDrift,
                            bufferedAheadMs = standbyBufferAhead,
                            videoPositionMs = standbyPos,
                            videoDurationMs = currentStandby.player.duration,
                            videoPlaybackState = currentStandby.player.playbackState,
                        )
                    when (
                        quality.evaluateStandby(
                            nowMs = nowMs,
                            standbyHealthy = standbyHealth.isHealthy,
                            standbyAbsDriftMs = standbyAbsDrift,
                            standbyFailed = currentStandby.failed,
                        )
                    ) {
                        QualityAction.AbortStandby -> cancelSwapAndStandby()
                        is QualityAction.CommitSwap -> startSeamlessSwap(currentStandby, scope)
                        else -> Unit
                    }
                }
            }
        } else if (healthSnapshot.isHealthy && allowUpgrades && customSource == null) {
            val remainingTrackMs =
                if (activeDuration != C.TIME_UNSET && activeDuration > 0L) {
                    (activeDuration - masterPositionMs).coerceAtLeast(0L)
                } else {
                    C.TIME_UNSET
                }
            val upgradeAction =
                quality.evaluateUpgrade(
                    nowMs = nowMs,
                    allowUpgrades = true,
                    activeHealthy = true,
                    masterPlaying = masterPlaying,
                    activeBufferAheadMs = activeBufferAhead,
                    remainingTrackMs = remainingTrackMs,
                    estimatedBitrateBps = bandwidth.estimatedBitrateBps,
                )
            if (upgradeAction is QualityAction.StartPrewarm) {
                val startAt = computeStartPosition(master)
                standbySlot = createSlot(tier = upgradeAction.targetTier, startAt = startAt, isStandby = true)
            }
        }

        return when {
            !masterPlaying && activeDecision.nextCheckDelayMs == Long.MAX_VALUE -> Long.MAX_VALUE
            !healthSnapshot.isHealthy || standbySlot != null -> minOf(activeDecision.nextCheckDelayMs, WarmupCheckIntervalMillis)
            else -> minOf(activeDecision.nextCheckDelayMs, HealthWatchIntervalMillis)
        }
    }

    private fun alignSlot(
        slot: ArtworkVideoSlot,
        master: Player,
        mediaMatches: Boolean,
        masterPlaying: Boolean,
        masterSpeed: Float,
        masterPositionMs: Long,
        nowMs: Long,
    ): ArtworkVideoSyncDecision {
        val video = slot.player
        val decision =
            slot.sync.evaluate(
                nowMs = nowMs,
                active = true,
                mediaMatches = mediaMatches,
                masterPlaying = masterPlaying,
                masterSpeed = masterSpeed,
                masterPositionMs = masterPositionMs,
                videoPositionMs = video.currentPosition,
                videoDurationMs = video.duration,
                videoPlaybackState = video.playbackState,
                hasFirstFrame = slot.hasFirstFrame,
            )
        if (abs(video.playbackParameters.speed - decision.playbackSpeed) > SpeedEpsilon) {
            video.setPlaybackSpeed(decision.playbackSpeed)
        }
        decision.seekToMs?.let { targetMs ->
            video.seekTo(targetMs)
        }
        if (video.playWhenReady != decision.playWhenReady) {
            video.playWhenReady = decision.playWhenReady
        }
        return decision
    }

    private fun startSeamlessSwap(
        incoming: ArtworkVideoSlot,
        scope: kotlinx.coroutines.CoroutineScope,
    ) {
        if (swapJob?.isActive == true) return
        swapJob =
            scope.launch {
                swapProgress.snapTo(0f)
                swapProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = SwapDissolveMillis, easing = FastOutSlowInEasing),
                )
                val outgoing = activeSlot
                if (standbySlot === incoming && !incoming.failed && isSmoothlyVisible) {
                    activeSlot = incoming
                    standbySlot = null
                    swapProgress.snapTo(0f)
                    quality.onSwapCompleted(SystemClock.elapsedRealtime())
                    outgoing?.player?.release()
                    nudge.trySend(Unit)
                } else {
                    swapProgress.snapTo(0f)
                }
            }
    }

    private fun rebuildActiveAtTier(
        tier: Int,
        master: Player,
    ) {
        val previous = activeSlot
        isSmoothlyVisible = false
        val startAt = computeStartPosition(master)
        activeSlot = createSlot(tier = tier, startAt = startAt, isStandby = false)
        previous?.player?.release()
    }

    private fun cancelSwapAndStandby() {
        swapJob?.cancel()
        swapJob = null
        val existingStandby = standbySlot
        standbySlot = null
        existingStandby?.player?.release()
    }

    @OptIn(UnstableApi::class)
    private fun createSlot(
        tier: Int,
        startAt: Long,
        isStandby: Boolean,
    ): ArtworkVideoSlot {
        val variant = quality.variantAt(tier)
        val slotId = NextSlotId.incrementAndGet()
        val startBuffer = if (tier == 0) FastStartBufferMillis else HighTierStartBufferMillis
        val rebuffer = if (tier == 0) FastRebufferMillis else HighTierRebufferMillis
        val minBuffer = if (tier == 0) FastMinBufferMillis else HighTierMinBufferMillis
        val maxBuffer = if (tier == 0) FastMaxBufferMillis else HighTierMaxBufferMillis

        val renderersFactory =
            DefaultRenderersFactory(context)
                .setEnableDecoderFallback(true)
                .apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        forceEnableMediaCodecAsynchronousQueueing()
                    }
                }
        val exo =
            ExoPlayer
                .Builder(context, renderersFactory)
                .setSeekParameters(SeekParameters.CLOSEST_SYNC)
                .setLoadControl(
                    DefaultLoadControl
                        .Builder()
                        .setBufferDurationsMs(minBuffer, maxBuffer, startBuffer, rebuffer)
                        .build(),
                ).build()

        val slot = ArtworkVideoSlot(id = slotId, tier = tier, variant = variant, player = exo)
        slot.sync.onInitialSeekStarted(SystemClock.elapsedRealtime())

        exo.apply {
            volume = 0f
            videoChangeFrameRateStrategy = C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
            trackSelectionParameters =
                trackSelectionParameters
                    .buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .build()
            setVideoFrameMetadataListener { _, _, _, _ ->
                slot.health.onFrameRendered(SystemClock.elapsedRealtime())
            }
            addAnalyticsListener(
                object : AnalyticsListener {
                    override fun onDroppedVideoFrames(
                        eventTime: AnalyticsListener.EventTime,
                        droppedFrames: Int,
                        elapsedMs: Long,
                    ) {
                        slot.health.onFramesDropped(SystemClock.elapsedRealtime(), droppedFrames)
                    }
                },
            )
            addListener(
                object : Player.Listener {
                    override fun onRenderedFirstFrame() {
                        val isOwner = if (isStandby) standbySlot === slot else activeSlot === slot
                        if (!isOwner || slot.failed) return
                        slot.hasFirstFrame = true
                        nudge.trySend(Unit)
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        val isOwner = if (isStandby) standbySlot === slot else activeSlot === slot
                        if (!isOwner) return
                        nudge.trySend(Unit)
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        slot.failed = true
                        nudge.trySend(Unit)
                    }
                },
            )
            val mediaSource = buildMediaSource(variant)
            setMediaSource(mediaSource, startAt)
            prepare()
        }
        return slot
    }

    @OptIn(UnstableApi::class)
    private fun buildMediaSource(variant: ArtworkVideoVariant): MediaSource {
        customSource?.let { provider ->
            return provider(
                stream.copy(
                    url = variant.url,
                    mimeType = variant.mimeType,
                    width = variant.width,
                    height = variant.height,
                ),
            )
        }
        return mediaSource(
            url = variant.url,
            requestHeaders = stream.requestHeaders,
            transferListener = transferListener,
        )
    }

    private companion object {
        val NextSlotId = AtomicLong(0L)
    }
}

internal data class ArtworkVideoSyncDecision(
    val playWhenReady: Boolean,
    val playbackSpeed: Float,
    val seekToMs: Long?,
    val nextCheckDelayMs: Long,
)

/**
 * Pure sync controller keeping the muted artwork video locked to the master audio player without
 * seek-thrashing. Small/medium drift (<= [SoftSyncMaxDriftMillis]) is absorbed smoothly via
 * playback speed modulation; hard seeks are reserved for real jumps and rate-limited by cooldown.
 */
internal class ArtworkVideoSyncController {
    private var correctingSpeed = false
    private var seekInFlight = false
    private var lastSeekAtMs = Long.MIN_VALUE

    val isSeekInFlight: Boolean
        get() = seekInFlight

    fun onInitialSeekStarted(nowMs: Long) {
        seekInFlight = true
        lastSeekAtMs = nowMs
        correctingSpeed = false
    }

    fun onMasterDiscontinuity() {
        lastSeekAtMs = Long.MIN_VALUE
        seekInFlight = false
    }

    fun onResume() {
        if (!seekInFlight) {
            lastSeekAtMs = Long.MIN_VALUE
        }
        correctingSpeed = false
    }

    fun reset() {
        correctingSpeed = false
        seekInFlight = false
        lastSeekAtMs = Long.MIN_VALUE
    }

    fun evaluate(
        nowMs: Long,
        active: Boolean,
        mediaMatches: Boolean,
        masterPlaying: Boolean,
        masterSpeed: Float,
        masterPositionMs: Long,
        videoPositionMs: Long,
        videoDurationMs: Long,
        videoPlaybackState: Int,
        hasFirstFrame: Boolean,
    ): ArtworkVideoSyncDecision {
        val safeSpeed = masterSpeed.coerceAtLeast(0.25f)
        if (!active || !mediaMatches) {
            return ArtworkVideoSyncDecision(
                playWhenReady = false,
                playbackSpeed = safeSpeed,
                seekToMs = null,
                nextCheckDelayMs = SyncIntervalMillis,
            )
        }
        if (videoDurationMs != C.TIME_UNSET && masterPositionMs >= videoDurationMs - SyncDeadbandMillis) {
            return ArtworkVideoSyncDecision(
                playWhenReady = false,
                playbackSpeed = safeSpeed,
                seekToMs = null,
                nextCheckDelayMs = if (masterPlaying) SyncIntervalMillis else Long.MAX_VALUE,
            )
        }
        if (seekInFlight &&
            ((videoPlaybackState == Player.STATE_READY && hasFirstFrame) ||
                (lastSeekAtMs != Long.MIN_VALUE && nowMs - lastSeekAtMs >= SeekInFlightTimeoutMillis))
        ) {
            seekInFlight = false
        }
        // Never pause playWhenReady while buffering: let ExoPlayer resume on the exact frame its
        // buffer threshold is met, then gently rate-match any small drift without flushing buffers.
        if (videoPlaybackState == Player.STATE_BUFFERING || videoPlaybackState == Player.STATE_IDLE) {
            return ArtworkVideoSyncDecision(
                playWhenReady = masterPlaying,
                playbackSpeed = safeSpeed,
                seekToMs = null,
                nextCheckDelayMs = SyncIntervalMillis,
            )
        }

        val driftMs = videoPositionMs - masterPositionMs
        val absDriftMs = abs(driftMs)
        val cooldownReady = lastSeekAtMs == Long.MIN_VALUE || nowMs - lastSeekAtMs >= HardSeekCooldownMillis

        if (!masterPlaying) {
            correctingSpeed = false
            if (absDriftMs > PausedSeekToleranceMillis && !seekInFlight && cooldownReady) {
                seekInFlight = true
                lastSeekAtMs = nowMs
                val targetMs = clampToDuration(masterPositionMs, videoDurationMs)
                return ArtworkVideoSyncDecision(
                    playWhenReady = false,
                    playbackSpeed = safeSpeed,
                    seekToMs = targetMs,
                    nextCheckDelayMs = SyncIntervalMillis,
                )
            }
            return ArtworkVideoSyncDecision(
                playWhenReady = false,
                playbackSpeed = safeSpeed,
                seekToMs = null,
                nextCheckDelayMs = Long.MAX_VALUE,
            )
        }

        if (absDriftMs > SoftSyncMaxDriftMillis && !seekInFlight && cooldownReady) {
            seekInFlight = true
            lastSeekAtMs = nowMs
            correctingSpeed = false
            val targetMs = clampToDuration(masterPositionMs + InitialSeekLeadMillis, videoDurationMs)
            return ArtworkVideoSyncDecision(
                playWhenReady = true,
                playbackSpeed = safeSpeed,
                seekToMs = targetMs,
                nextCheckDelayMs = SyncIntervalMillis,
            )
        }

        if (absDriftMs <= SyncSettledMillis) {
            correctingSpeed = false
        } else if (absDriftMs >= SyncDeadbandMillis) {
            correctingSpeed = true
        }

        if (!correctingSpeed) {
            return ArtworkVideoSyncDecision(
                playWhenReady = true,
                playbackSpeed = safeSpeed,
                seekToMs = null,
                nextCheckDelayMs = SyncIntervalMillis,
            )
        }

        val adjustedSpeed =
            if (driftMs < 0L) {
                val boost = (absDriftMs / 1_000f * SpeedCorrectionSlope).coerceIn(MinSpeedCorrection, MaxSpeedBoost)
                safeSpeed * (1f + boost)
            } else {
                val slowdown = (absDriftMs / 1_000f * SpeedCorrectionSlope).coerceIn(MinSpeedCorrection, MaxSpeedSlowdown)
                (safeSpeed * (1f - slowdown)).coerceAtLeast(0.25f)
            }
        return ArtworkVideoSyncDecision(
            playWhenReady = true,
            playbackSpeed = adjustedSpeed,
            seekToMs = null,
            nextCheckDelayMs = SoftSyncIntervalMillis,
        )
    }

    private fun clampToDuration(
        positionMs: Long,
        durationMs: Long,
    ): Long {
        val clampedMin = positionMs.coerceAtLeast(0L)
        return if (durationMs != C.TIME_UNSET && durationMs > 0L) {
            clampedMin.coerceAtMost((durationMs - SyncDeadbandMillis).coerceAtLeast(0L))
        } else {
            clampedMin
        }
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
    masterKey: Any?,
    masterProvider: () -> Player?,
    active: () -> Boolean,
    visibility: () -> Float,
    current: CurrentArtworkVideo?,
    pictureAspect: Float? = null,
    modifier: Modifier = Modifier,
    source: ((ArtworkVideoStream) -> MediaSource)? = null,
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
    val currentMaster by rememberUpdatedState(masterProvider)
    val currentActive by rememberUpdatedState(active)
    val currentPrepare by rememberUpdatedState(prepareWhen)
    val currentVisibility by rememberUpdatedState(visibility)
    val renderMode = rememberVibraRenderMode()
    val animationsDisabled = rememberReducedMotion()
    val upgradesAllowed by rememberUpdatedState(renderMode != VibraRenderMode.LITE && !animationsDisabled)

    LaunchedEffect(playback, masterKey) {
        playback.follow(
            masterProvider = { currentMaster() },
            active = { currentActive() },
            prepareWhen = { currentPrepare() },
            allowUpgrades = { upgradesAllowed },
        )
    }
    LaunchedEffect(playback, playback.activeSlot, playback.isSmoothlyVisible, playback.failed) {
        when {
            playback.failed -> latestOnFailed()
            playback.isSmoothlyVisible -> latestOnFirstFrame()
            playback.activeSlot != null -> latestOnLoading()
            else -> latestOnParked()
        }
    }
    val shown = displayed && playback.isSmoothlyVisible && !playback.failed
    if (current != null) {
        DisposableEffect(current, playback, shown) {
            if (shown) current.playback = playback
            onDispose { if (current.playback === playback) current.playback = null }
        }
    }
    // Dissolve smoothly between cover and video only when smoothness is verified.
    LaunchedEffect(playback, shown) {
        val target = if (shown) 1f else 0f
        if (animationsDisabled || (shown && currentVisibility() <= 0.001f)) {
            playback.reveal.snapTo(target)
        } else {
            playback.reveal.animateTo(target, VibraMotion.dissolveSpec(reducedMotion = false))
        }
    }

    val activeSlot = playback.activeSlot ?: return
    val standbySlot = playback.standbySlot
    val slots =
        if (standbySlot != null) {
            listOf(standbySlot, activeSlot)
        } else {
            listOf(activeSlot)
        }
    val bandZoom = videoBandZoom(activeSlot.variant.aspectRatio, pictureAspect)

    Box(
        modifier =
            modifier
                .centreCrop(activeSlot.variant.aspectRatio)
                .graphicsLayer {
                    scaleX = bandZoom
                    scaleY = bandZoom
                },
    ) {
        slots.forEach { slot ->
            key(slot.id) {
                val isPrimary = slot === activeSlot
                AndroidView(
                    factory = { viewContext -> TextureView(viewContext).also(slot.player::setVideoTextureView) },
                    onRelease = slot.player::clearVideoTextureView,
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .zIndex(if (isPrimary) 1f else 0f)
                            .graphicsLayer {
                                val sheetVis = currentVisibility()
                                val baseReveal = playback.reveal.value * sheetVis
                                alpha =
                                    if (isPrimary) {
                                        val swapFade = if (standbySlot != null) 1f - playback.swapProgress.value else 1f
                                        val visibleAlpha = baseReveal * swapFade
                                        if (visibleAlpha > 0.001f) {
                                            visibleAlpha
                                        } else if (playback.isWarmingUp && sheetVis > 0.001f) {
                                            // Keep HWUI draining SurfaceTexture frames (<1/255, invisible)
                                            // so MediaCodec BufferQueue never stalls during warm-up.
                                            WarmupAlpha
                                        } else {
                                            0f
                                        }
                                    } else {
                                        // Standby lives underneath the opaque active TextureView so
                                        // its SurfaceTexture drains freely and reveals seamlessly on swap.
                                        if (baseReveal > 0.001f) baseReveal else 0f
                                    }
                            },
                )
            }
        }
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
private fun mediaSource(
    url: String,
    requestHeaders: Map<String, String>,
    transferListener: TransferListener? = null,
): ProgressiveMediaSource {
    val knownContentLength = parseContentLengthFromUrl(url)
    val http =
        OkHttpDataSource
            .Factory(VideoHttp.client)
            .setDefaultRequestProperties(requestHeaders)
            .apply { if (transferListener != null) setTransferListener(transferListener) }
    // googlevideo throttles long open-ended reads: attach known clen so ChunkedDataSource chunks every 2 MB.
    val chunked = DataSource.Factory { ChunkedDataSource(http.createDataSource(), MusicService.CHUNK_LENGTH) }
    val resolved =
        ResolvingDataSource.Factory(chunked) { dataSpec ->
            resolveArtworkVideoDataSpec(dataSpec, knownContentLength)
        }
    return ProgressiveMediaSource.Factory(resolved).createMediaSource(MediaItem.fromUri(url))
}

internal fun parseContentLengthFromUrl(url: String): Long? =
    ClenQueryRegex.find(url)?.groupValues?.getOrNull(1)?.toLongOrNull()?.takeIf { it > 0L }

internal fun resolveArtworkVideoLength(
    position: Long,
    requestedLength: Long,
    knownContentLength: Long?,
): Long {
    if (knownContentLength == null || knownContentLength <= 0L || position < 0L || position >= knownContentLength) {
        return requestedLength
    }
    val remaining = knownContentLength - position
    return if (requestedLength == C.LENGTH_UNSET.toLong()) {
        remaining
    } else {
        minOf(requestedLength, remaining)
    }
}

@OptIn(UnstableApi::class)
internal fun resolveArtworkVideoDataSpec(
    dataSpec: DataSpec,
    knownContentLength: Long?,
): DataSpec {
    val length = resolveArtworkVideoLength(dataSpec.position, dataSpec.length, knownContentLength)
    return if (length == dataSpec.length) dataSpec else dataSpec.subrange(0L, length)
}

private val ClenQueryRegex = Regex("""(?:[?&])clen=(\d+)""")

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
private const val ParkDelayMillis = 10_000L

/** How often the video is checked against the audio at steady state (events also trigger a check). */
private const val SyncIntervalMillis = 500L

/** Health watchdog cadence while smoothly visible so stalls hide back to cover promptly. */
private const val HealthWatchIntervalMillis = 250L

/** Responsive check cadence while warming up behind the cover or pre-warming an upgrade tier. */
private const val WarmupCheckIntervalMillis = 120L

/** Faster cadence while gently modulating playback speed so convergence settles cleanly. */
private const val SoftSyncIntervalMillis = 250L

/** Drift below which video and audio are considered in lip-sync (no speed modulation). */
private const val SyncDeadbandMillis = 120L

/** Hysteresis exit threshold once speed modulation is active. */
private const val SyncSettledMillis = 60L

/** Maximum drift absorbed smoothly via playback speed before resorting to a keyframe seek. */
private const val SoftSyncMaxDriftMillis = 3_500L

/** Tolerance before seeking a paused video to match a paused master position. */
private const val PausedSeekToleranceMillis = 500L

/** Minimum interval between automatic hard seeks (bypassed on explicit master discontinuities). */
private const val HardSeekCooldownMillis = 3_000L

/** Safety timeout to clear an in-flight seek flag if the decoder stalls unexpectedly. */
private const val SeekInFlightTimeoutMillis = 2_500L

/** Modest lead applied to a playing seek target to offset keyframe fetch latency. */
private const val InitialSeekLeadMillis = 500L

/** Rate-matching PLL bounds: imperceptible speed modulation that preserves smooth 24/30/60 fps. */
private const val SpeedCorrectionSlope = 0.12f
private const val MinSpeedCorrection = 0.04f
private const val MaxSpeedBoost = 0.20f
private const val MaxSpeedSlowdown = 0.18f
private const val SpeedEpsilon = 0.005f

/** Crossfade duration when promoting a verified higher-resolution standby surface. */
private const val SwapDissolveMillis = 220

/**
 * Non-zero alpha (< 0.5/255, rounds to 0 in 8-bit framebuffer) used strictly during hidden
 * warm-up so Android HWUI does not cull TextureView.updateTexImage() and stall MediaCodec.
 */
private const val WarmupAlpha = 0.0015f

private const val FastMinBufferMillis = 6_000
private const val FastMaxBufferMillis = 12_000
private const val FastStartBufferMillis = 1_200
private const val FastRebufferMillis = 1_800

private const val HighTierMinBufferMillis = 8_000
private const val HighTierMaxBufferMillis = 15_000
private const val HighTierStartBufferMillis = 1_800
private const val HighTierRebufferMillis = 2_500
