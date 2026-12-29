/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import android.os.Build
import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.rememberReducedMotion
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import java.util.WeakHashMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.toSize
import androidx.media3.common.C
import androidx.media3.common.Player
import app.vibra.ui.components.PlayerArtworkPx
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.LiquidSpeed
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.SuccessResult
import coil3.toBitmap
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.extensions.metadata
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.ui.utils.resize

/*
 * ─────────────────────────────────────────────────────────────────────────────────────
 *  COVER STAGE — the player's cover and the backdrop that continues it
 * ─────────────────────────────────────────────────────────────────────────────────────
 *
 *  Sfondo: estensione continua dei bordi, con espansione laterale adattiva e nessun riflesso. Il blur è uniforme; il piano supera lo schermo anche sui formati alti.
 *  I lati a tinta unita continuano nel loro colore. Solo una fascia stretta ai bordi della
 *  copertina nitida sfuma nello sfondo, preservando scritte e composizione del quadrato.
 *  Lo scurimento inferiore segue la posizione misurata del titolo, non metà copertina.
 *
 *  Swipe: cover and backdrop are one page. While the cover is dragged sideways the
 *  neighbouring track's page (its backdrop and cover, prefetched) comes in from that
 *  side; once committed, the new track simply *is* that page — nothing slides twice.
 *
 *  Other track changes (buttons, end of a song): the old page stays fully on top of the
 *  new one until the new cover is actually drawn, then dissolves with a light blur
 *  (rememberCoverCrossfade) — the new cover never shows empty or blinks.
 * ─────────────────────────────────────────────────────────────────────────────────────
 */

/**
 * Pure resolution of `(previousIndex, nextIndex)` in a player timeline, accounting for a brief
 * optimistic skip (`activeMediaId` already moved 1 step ahead/behind while ExoPlayer finishes its
 * micro-fade). Prevents `nextCover` / `previousCover` from locking onto the current track.
 */
internal fun resolveNeighbourIndices(
    currentMediaId: String?,
    previousIndex: Int,
    previousMediaId: String?,
    nextIndex: Int,
    nextMediaId: String?,
    activeMediaId: String?,
    previousOf: (Int) -> Int,
    nextOf: (Int) -> Int,
): Pair<Int, Int> {
    if (activeMediaId == null || activeMediaId == currentMediaId) {
        return previousIndex to nextIndex
    }
    if (nextIndex != C.INDEX_UNSET && activeMediaId == nextMediaId) {
        return previousOf(nextIndex) to nextOf(nextIndex)
    }
    if (previousIndex != C.INDEX_UNSET && activeMediaId == previousMediaId) {
        return previousOf(previousIndex) to nextOf(previousIndex)
    }
    return previousIndex to nextIndex
}

/** Maps Media3's `REPEAT_MODE_ONE` to `REPEAT_MODE_OFF` for track-skip neighbour navigation. */
internal fun navigationRepeatMode(repeatMode: Int): Int =
    if (repeatMode == Player.REPEAT_MODE_ONE) Player.REPEAT_MODE_OFF else repeatMode

/** Covers of the tracks before and after the current one (null where there is none). */
fun Player.neighbourArtwork(
    activeMediaId: String? = null,
    peekEnrichedAlbumUrl: (albumKey: String?, albumAlias: String?) -> String? = { _, _ -> null },
): Pair<String?, String?> {
    fun mediaIdAt(index: Int): String? {
        if (index == C.INDEX_UNSET || index !in 0 until mediaItemCount) return null
        val item = getMediaItemAt(index)
        return item.metadata?.id ?: item.mediaId
    }
    fun at(index: Int): String? {
        if (index == C.INDEX_UNSET || index !in 0 until mediaItemCount) return null
        val item = getMediaItemAt(index)
        return app.vibra.player.resolvePreferredCoverUrl(
            metadata = item.metadata,
            peekEnrichedAlbumUrl = peekEnrichedAlbumUrl,
            fallbackUrl = item.mediaMetadata.artworkUri?.toString(),
        )
    }
    val timeline = currentTimeline
    val navRepeatMode = navigationRepeatMode(repeatMode)
    val baseIdx =
        resolveActiveWindowIndex(
            currentIndex = currentMediaItemIndex,
            activeMediaId = activeMediaId,
            maxSteps = SkipTransitionStackMath.MAX_OUTGOING_LAYERS + 1,
            mediaIdAt = ::mediaIdAt,
            previousOf = { idx ->
                if (!timeline.isEmpty && idx in 0 until timeline.windowCount) {
                    timeline.getPreviousWindowIndex(idx, navRepeatMode, shuffleModeEnabled)
                } else {
                    C.INDEX_UNSET
                }
            },
            nextOf = { idx ->
                if (!timeline.isEmpty && idx in 0 until timeline.windowCount) {
                    timeline.getNextWindowIndex(idx, navRepeatMode, shuffleModeEnabled)
                } else {
                    C.INDEX_UNSET
                }
            },
        )
    val prevIdx =
        if (!timeline.isEmpty && baseIdx in 0 until timeline.windowCount) {
            timeline.getPreviousWindowIndex(baseIdx, navRepeatMode, shuffleModeEnabled)
        } else {
            previousMediaItemIndex
        }
    val nextIdx =
        if (!timeline.isEmpty && baseIdx in 0 until timeline.windowCount) {
            timeline.getNextWindowIndex(baseIdx, navRepeatMode, shuffleModeEnabled)
        } else {
            nextMediaItemIndex
        }
    return at(prevIdx) to at(nextIdx)
}

/**
 * Resolves the window index corresponding to [activeMediaId] by walking up to [maxSteps] forward
 * or backward from [currentIndex] when rapid consecutive skips outpace ExoPlayer's micro-fade.
 */
internal fun resolveActiveWindowIndex(
    currentIndex: Int,
    activeMediaId: String?,
    maxSteps: Int,
    mediaIdAt: (Int) -> String?,
    previousOf: (Int) -> Int,
    nextOf: (Int) -> Int,
): Int {
    if (activeMediaId == null || currentIndex == C.INDEX_UNSET || mediaIdAt(currentIndex) == activeMediaId) {
        return currentIndex
    }
    var fwd = currentIndex
    var bwd = currentIndex
    for (i in 0 until maxSteps) {
        fwd = nextOf(fwd)
        if (fwd != C.INDEX_UNSET && mediaIdAt(fwd) == activeMediaId) return fwd
        bwd = previousOf(bwd)
        if (bwd != C.INDEX_UNSET && mediaIdAt(bwd) == activeMediaId) return bwd
    }
    return currentIndex
}

/**
 * Resolves the next (`forward = true`) or previous (`forward = false`) track's [MediaMetadata]
 * relative to [activeMediaId], walking up to [maxSteps] ahead/behind when rapid consecutive skips
 * outpace ExoPlayer's micro-fade transition.
 */
internal fun Player.resolveSkipTargetMetadata(
    forward: Boolean,
    activeMediaId: String?,
    maxSteps: Int = SkipTransitionStackMath.MAX_OUTGOING_LAYERS + 1,
): MediaMetadata? {
    val timeline = currentTimeline
    if (timeline.isEmpty || mediaItemCount == 0) return null
    val navRepeatMode = navigationRepeatMode(repeatMode)
    fun mediaIdAt(index: Int): String? {
        if (index == C.INDEX_UNSET || index !in 0 until mediaItemCount) return null
        val item = getMediaItemAt(index)
        return item.metadata?.id ?: item.mediaId
    }
    fun step(index: Int, dirForward: Boolean): Int {
        if (index == C.INDEX_UNSET || index !in 0 until timeline.windowCount) return C.INDEX_UNSET
        return if (dirForward) {
            timeline.getNextWindowIndex(index, navRepeatMode, shuffleModeEnabled)
        } else {
            timeline.getPreviousWindowIndex(index, navRepeatMode, shuffleModeEnabled)
        }
    }
    val baseIdx =
        resolveActiveWindowIndex(
            currentIndex = currentMediaItemIndex,
            activeMediaId = activeMediaId,
            maxSteps = maxSteps,
            mediaIdAt = ::mediaIdAt,
            previousOf = { idx -> step(idx, dirForward = false) },
            nextOf = { idx -> step(idx, dirForward = true) },
        )
    val targetIdx = step(baseIdx, dirForward = forward)
    if (targetIdx == C.INDEX_UNSET || targetIdx !in 0 until mediaItemCount) return null
    return getMediaItemAt(targetIdx).metadata
}

/** Loads the neighbours' covers in both sizes the stage draws, so a change never waits. */
@Composable
fun PrefetchCovers(urls: List<String?>) {
    val context = LocalPlatformContext.current
    LaunchedEffect(urls) {
        val loader = SingletonImageLoader.get(context)
        urls.filterNotNull().distinct().forEach { url ->
            loader.enqueue(
                ImageRequest
                    .Builder(context)
                    .data(url.resize(PlayerArtworkPx, PlayerArtworkPx))
                    .size(PlayerArtworkPx, PlayerArtworkPx)
                    .build(),
            )
            loader.enqueue(
                ImageRequest
                    .Builder(context)
                    .data(url.resize(SmallArtworkPx, SmallArtworkPx))
                    .size(SmallArtworkPx, SmallArtworkPx)
                    .build(),
            )
            loadCover(context, url)
        }
    }
}

/**
 * Set by the swipe gesture or Next/Previous skip buttons right before changing track:
 * - [fromSwipe]: the incoming page is already on screen, so the next cover change must not cross-fade again.
 * - [skipDirection]: `+1` (Next) or `-1` (Previous) to animate the track change with horizontal
 *   cover+backdrop parallax instead of a static cross-dissolve.
 */
class CoverHandoff {
    var fromSwipe = false
    var skipDirection = 0
}

/**
 * Single animated cover + backdrop layer participating in a [PlayerSkipTransitionController] stack.
 * Keyed by [id] so consecutive tracks from the same album (identical [url]) still stack cleanly.
 */
@Stable
internal class SkipTransitionLayer(
    val id: Long,
    val url: String?,
    val mediaId: String?,
    val direction: Int,
    initialProgress: Float,
    val touchYFraction: Float = 0.5f,
    initialBulgeNorm: Float = 0f,
) {
    val progressAnim = Animatable(initialProgress.coerceIn(0f, 1f))
    val progress: Float get() = progressAnim.value
    val bulgeNormAnim = Animatable(initialBulgeNorm.coerceIn(-1f, 1f))
    val bulgeNorm: Float get() = bulgeNormAnim.value
    var settled by mutableStateOf(initialProgress >= SkipTransitionStackMath.SETTLED_PROGRESS_EPSILON)
    var job: Job? = null
    var bulgeJob: Job? = null

    fun cancel() {
        job?.cancel()
        job = null
        bulgeJob?.cancel()
        bulgeJob = null
    }
}

/**
 * Unified, stackable controller for horizontal Player skip transitions — shared identically by
 * interactive swipes, Next/Previous buttons, and rapid overlapping skips.
 *
 * - Dragging writes [dragOffsetPx], [dragTouchYFraction], and [dragBulgeNorm] synchronously
 *   (zero coroutines per pointer event).
 * - Committing a swipe or tapping Next/Previous promotes the previous page into [outgoingLayers]
 *   (preserving its in-flight progress & coroutine) and launches a new [currentLayer] on top.
 * - Pose evaluation reads exclusively inside `graphicsLayer {}` / `drawBehind {}` (0 recompositions
 *   per frame, zero list allocations) via [PlayerSkipTransition].
 */
@Stable
internal class PlayerSkipTransitionController {
    val outgoingLayers = mutableStateListOf<SkipTransitionLayer>()
    var currentLayer by mutableStateOf<SkipTransitionLayer?>(null)
        private set
    var dragOffsetPx by mutableFloatStateOf(0f)
        private set
    var dragTouchYFraction by mutableFloatStateOf(0.5f)
        private set
    var dragBulgeNorm by mutableFloatStateOf(0f)
        private set

    private val dragAnim = Animatable(0f)
    private val dragBulgeAnim = Animatable(0f)
    private var dragSettleJob: Job? = null
    private var dragBulgeJob: Job? = null
    private var nextLayerId = 1L

    /** Last track initiated by this controller so external track changes (e.g. queue tap) clear cleanly. */
    internal var lastInitiatedUrl: String? = null
        private set
    internal var lastInitiatedMediaId: String? = null
        private set

    val isStackAnimating: Boolean
        get() = outgoingLayers.isNotEmpty() || currentLayer != null

    val isActive: Boolean
        get() = isStackAnimating || dragOffsetPx != 0f

    /** Outgoing URL to keep pinned for backdrop/accent while a new button-skip layer awaits Frame 0 readiness. */
    val pendingOutgoingUrl: String?
        get() = currentLayer?.takeIf { it.progress <= 0.001f }?.let { outgoingLayers.lastOrNull()?.url }

    fun startDrag(touchYFraction: Float = 0.5f): Boolean {
        dragSettleJob?.cancel()
        dragSettleJob = null
        dragBulgeJob?.cancel()
        dragBulgeJob = null
        dragTouchYFraction = touchYFraction.coerceIn(0f, 1f)
        if (dragOffsetPx == 0f) {
            dragBulgeNorm = 0f
        }
        return true
    }

    fun dragTo(
        value: Float,
        touchYFraction: Float = dragTouchYFraction,
        bulgeNorm: Float = dragBulgeNorm,
    ) {
        dragOffsetPx = value
        dragTouchYFraction = touchYFraction.coerceIn(0f, 1f)
        dragBulgeNorm = bulgeNorm.coerceIn(-1f, 1f)
    }

    fun settleDragToRest(
        scope: CoroutineScope,
        spec: FiniteAnimationSpec<Float>,
        initialVelocity: Float = 0f,
        reducedMotion: Boolean = false,
    ) {
        dragSettleJob?.cancel()
        val startOffset = dragOffsetPx
        val startSign = kotlin.math.sign(startOffset)
        dragSettleJob =
            scope.launch {
                if (startSign == 0f || reducedMotion) {
                    dragAnim.snapTo(0f)
                    dragOffsetPx = 0f
                    return@launch
                }
                dragAnim.snapTo(startOffset)
                var crossedZero = false
                try {
                    dragAnim.animateTo(0f, spec, initialVelocity = initialVelocity) {
                        val clamped = SkipTransitionStackMath.clampSettleWithoutZeroCross(startSign, value)
                        dragOffsetPx = clamped
                        if (clamped == 0f && value != 0f) {
                            crossedZero = true
                            throw kotlinx.coroutines.CancellationException("Drag settle reached zero")
                        }
                    }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    if (!crossedZero) throw cancelled
                    dragAnim.snapTo(0f)
                    dragOffsetPx = 0f
                }
            }
        dragBulgeJob?.cancel()
        if (dragBulgeNorm != 0f) {
            dragBulgeJob =
                scope.launch {
                    dragBulgeAnim.snapTo(dragBulgeNorm)
                    if (reducedMotion) {
                        dragBulgeAnim.snapTo(0f)
                        dragBulgeNorm = 0f
                    } else {
                        dragBulgeAnim.animateTo(
                            targetValue = 0f,
                            animationSpec =
                                VibraMotion.skipBulgeReturnSpec(
                                    reducedMotion = false,
                                    dampingRatio = ElasticSeamTokens.BULGE_RETURN_DAMPING,
                                    stiffness = ElasticSeamTokens.BULGE_RETURN_STIFFNESS,
                                ),
                        ) {
                            dragBulgeNorm = value
                        }
                    }
                }
        }
    }

    fun cancelDrag() {
        dragSettleJob?.cancel()
        dragSettleJob = null
        dragBulgeJob?.cancel()
        dragBulgeJob = null
        dragOffsetPx = 0f
        dragBulgeNorm = 0f
    }

    /**
     * Starts (or stacks) a horizontal skip transition atomically on Frame 0.
     * Used identically by Next/Previous button taps (`initialProgress = 0f`, `awaitReady = true`,
     * `initialBulgeNorm = null`) and committed interactive swipes (`initialProgress = dragProgress`,
     * `initialVelocity = fling`, `awaitReady = false`, `initialBulgeNorm = dragBulgeNorm`).
     */
    fun beginSkip(
        scope: CoroutineScope,
        outgoingUrl: String?,
        outgoingMediaId: String?,
        incomingUrl: String?,
        incomingMediaId: String?,
        direction: Int,
        initialProgress: Float = 0f,
        initialVelocity: Float = 0f,
        touchYFraction: Float = 0.42f,
        initialBulgeNorm: Float? = null,
        awaitReady: Boolean = true,
        reducedMotion: Boolean = false,
        transition: PlayerSkipTransition = PlayerSkipTransitions.Default,
        crossfade: CoverCrossfade? = null,
        backdropBaker: BackdropBaker? = null,
    ) {
        if (direction == 0) return
        cancelDrag()
        lastInitiatedUrl = incomingUrl
        lastInitiatedMediaId = incomingMediaId

        val existing = currentLayer
        if (existing != null) {
            if (existing.progress > 0.001f) {
                outgoingLayers.add(existing)
                trimOutgoingCap()
            } else {
                existing.cancel()
            }
        } else {
            outgoingLayers.add(
                SkipTransitionLayer(
                    id = nextLayerId++,
                    url = outgoingUrl,
                    mediaId = outgoingMediaId,
                    direction = 0,
                    initialProgress = 1f,
                ),
            )
            trimOutgoingCap()
        }

        val clampedStart = initialProgress.coerceIn(0f, 1f)
        val clampedTouchY = touchYFraction.coerceIn(0f, 1f)
        val startBulge = (initialBulgeNorm ?: 0f).coerceIn(-1f, 1f)
        val incoming =
            SkipTransitionLayer(
                id = nextLayerId++,
                url = incomingUrl,
                mediaId = incomingMediaId,
                direction = direction,
                initialProgress = clampedStart,
                touchYFraction = clampedTouchY,
                initialBulgeNorm = startBulge,
            )
        currentLayer = incoming
        incoming.job =
            scope.launch {
                if (awaitReady && !reducedMotion) {
                    withTimeoutOrNull(SkipReadyTimeoutMillis) {
                        snapshotFlow {
                            val coverReady = crossfade == null || crossfade.drawn == incomingUrl
                            val backdropReady =
                                backdropBaker == null || incomingUrl == null || backdropBaker.bitmap(incomingUrl) != null
                            coverReady && backdropReady
                        }.first { it }
                    }
                }
                if (reducedMotion) {
                    incoming.bulgeNormAnim.snapTo(0f)
                    incoming.progressAnim.snapTo(1f)
                } else {
                    if (transition.requiresAgslShader) {
                        incoming.bulgeJob?.cancel()
                        incoming.bulgeJob =
                            scope.launch {
                                val returnSpec =
                                    VibraMotion.skipBulgeReturnSpec(
                                        reducedMotion = false,
                                        dampingRatio = ElasticSeamTokens.BULGE_RETURN_DAMPING,
                                        stiffness = ElasticSeamTokens.BULGE_RETURN_STIFFNESS,
                                    )
                                if (initialBulgeNorm == null) {
                                    // Button-triggered skip: brief directional bow in travel direction,
                                    // then elastic spring release back to straight seam.
                                    val impulse =
                                        (if (direction > 0) -1f else 1f) * ElasticSeamTokens.BUTTON_BULGE_IMPULSE
                                    incoming.bulgeNormAnim.animateTo(
                                        targetValue = impulse,
                                        animationSpec =
                                            tween(
                                                durationMillis = ElasticSeamTokens.BUTTON_BULGE_IMPULSE_MS,
                                                easing = FastOutSlowInEasing,
                                            ),
                                    )
                                }
                                incoming.bulgeNormAnim.animateTo(
                                    targetValue = 0f,
                                    animationSpec = returnSpec,
                                )
                            }
                    }
                    incoming.progressAnim.animateTo(
                        targetValue = 1f,
                        animationSpec =
                            VibraMotion.skipTransitionSpec(
                                reducedMotion = false,
                                dampingRatio = transition.settleDampingRatio,
                                stiffness = transition.settleStiffness,
                            ),
                        initialVelocity = initialVelocity.coerceAtLeast(0f),
                    )
                }
                incoming.settled = true
                pruneSettledLayers(transition)
            }
    }

    fun matchesInitiatedTrack(
        url: String?,
        mediaId: String?,
    ): Boolean = (mediaId != null && mediaId == lastInitiatedMediaId) || (url != null && url == lastInitiatedUrl)

    /** True if [mediaId] belongs to any layer currently in-flight (prevents intermediate ExoPlayer emissions from aborting rapid stacked skips). */
    fun tracksMediaId(mediaId: String?): Boolean {
        if (mediaId == null) return false
        if (mediaId == lastInitiatedMediaId || currentLayer?.mediaId == mediaId) return true
        return outgoingLayers.any { it.mediaId == mediaId }
    }

    fun clear() {
        cancelDrag()
        outgoingLayers.forEach { it.cancel() }
        outgoingLayers.clear()
        currentLayer?.cancel()
        currentLayer = null
        lastInitiatedUrl = null
        lastInitiatedMediaId = null
    }

    fun poseForOutgoing(
        outgoingIndex: Int,
        viewportWidthPx: Float,
        dragTowardAllowedNeighbour: Boolean,
        transition: PlayerSkipTransition,
        density: Float = 1f,
        reducedMotion: Boolean = false,
        isUrlOpaque: (String?) -> Boolean = { false },
        dragPreviewUrl: String? = null,
    ): SkipPagePose =
        evaluateVirtualStack(
            targetIndex = outgoingIndex,
            viewportWidthPx = viewportWidthPx,
            dragTowardAllowedNeighbour = dragTowardAllowedNeighbour,
            transition = transition,
            density = density,
            reducedMotion = reducedMotion,
            isUrlOpaque = isUrlOpaque,
            dragPreviewUrl = dragPreviewUrl,
        )

    fun poseForCurrent(
        viewportWidthPx: Float,
        dragTowardAllowedNeighbour: Boolean,
        transition: PlayerSkipTransition,
        density: Float = 1f,
        reducedMotion: Boolean = false,
        isUrlOpaque: (String?) -> Boolean = { false },
        dragPreviewUrl: String? = null,
    ): SkipPagePose =
        evaluateVirtualStack(
            targetIndex = outgoingLayers.size,
            viewportWidthPx = viewportWidthPx,
            dragTowardAllowedNeighbour = dragTowardAllowedNeighbour,
            transition = transition,
            density = density,
            reducedMotion = reducedMotion,
            isUrlOpaque = isUrlOpaque,
            dragPreviewUrl = dragPreviewUrl,
        )

    fun poseForDragPreview(
        viewportWidthPx: Float,
        transition: PlayerSkipTransition,
        density: Float = 1f,
        reducedMotion: Boolean = false,
    ): SkipPagePose {
        val (p, dir) = SkipTransitionStackMath.swipeProgressAndDirection(dragOffsetPx, viewportWidthPx)
        if (dir == 0) return SkipPagePose.Identity
        return transition.incomingPose(
            progress = p,
            direction = dir,
            viewportWidthPx = viewportWidthPx,
            reducedMotion = reducedMotion,
            density = density,
            touchYFraction = dragTouchYFraction,
            bulgeNorm = dragBulgeNorm,
        )
    }

    private fun evaluateVirtualStack(
        targetIndex: Int,
        viewportWidthPx: Float,
        dragTowardAllowedNeighbour: Boolean,
        transition: PlayerSkipTransition,
        density: Float,
        reducedMotion: Boolean,
        isUrlOpaque: (String?) -> Boolean,
        dragPreviewUrl: String?,
    ): SkipPagePose {
        val outCount = outgoingLayers.size
        val hasDrag = dragOffsetPx != 0f
        val includeDragAsTransition = hasDrag && dragTowardAllowedNeighbour
        val totalCount = outCount + 1 + if (includeDragAsTransition) 1 else 0
        val (dragProgress, dragDir) =
            if (includeDragAsTransition) {
                SkipTransitionStackMath.swipeProgressAndDirection(dragOffsetPx, viewportWidthPx)
            } else {
                0f to 0
            }
        val activeCurrent = currentLayer
        val basePose =
            SkipTransitionStackMath.evaluateLayerPoseIndexed(
                layerIndex = targetIndex,
                layerCount = totalCount,
                progressAt = { idx ->
                    when {
                        idx < outCount -> outgoingLayers[idx].progress
                        idx == outCount -> activeCurrent?.progress ?: 1f
                        else -> dragProgress
                    }
                },
                directionAt = { idx ->
                    when {
                        idx < outCount -> outgoingLayers[idx].direction
                        idx == outCount -> activeCurrent?.direction ?: 0
                        else -> dragDir
                    }
                },
                touchYFractionAt = { idx ->
                    when {
                        idx < outCount -> outgoingLayers[idx].touchYFraction
                        idx == outCount -> activeCurrent?.touchYFraction ?: 0.5f
                        else -> dragTouchYFraction
                    }
                },
                bulgeNormAt = { idx ->
                    when {
                        idx < outCount -> outgoingLayers[idx].bulgeNorm
                        idx == outCount -> activeCurrent?.bulgeNorm ?: 0f
                        else -> dragBulgeNorm
                    }
                },
                isOpaqueAt = { idx ->
                    val layerUrl =
                        when {
                            idx < outCount -> outgoingLayers[idx].url
                            idx == outCount -> activeCurrent?.url
                            else -> dragPreviewUrl
                        }
                    isUrlOpaque(layerUrl)
                },
                transition = transition,
                viewportWidthPx = viewportWidthPx,
                density = density,
                reducedMotion = reducedMotion,
            )
        // Rubber-band feedback at queue bounds (dragOffsetPx already scaled by 0.25x resistance).
        return if (hasDrag && !dragTowardAllowedNeighbour && targetIndex == outCount) {
            basePose.copy(containerTranslationX = basePose.containerTranslationX + dragOffsetPx)
        } else {
            basePose
        }
    }

    private fun trimOutgoingCap() {
        while (outgoingLayers.size > SkipTransitionStackMath.MAX_OUTGOING_LAYERS) {
            outgoingLayers.removeAt(0).cancel()
        }
    }

    private fun pruneSettledLayers(transition: PlayerSkipTransition) {
        val top = currentLayer
        if (top != null && (top.settled || top.progress >= SkipTransitionStackMath.SETTLED_PROGRESS_EPSILON)) {
            if (transition.incomingOccludesBelowAtRest || outgoingLayers.all { it.settled || it.progress >= SkipTransitionStackMath.SETTLED_PROGRESS_EPSILON }) {
                outgoingLayers.forEach { it.cancel() }
                outgoingLayers.clear()
                currentLayer = null
                return
            }
        }
        if (transition.incomingOccludesBelowAtRest && outgoingLayers.size > 1) {
            var pruneFloor = 0
            for (i in outgoingLayers.lastIndex downTo 1) {
                val layer = outgoingLayers[i]
                if (layer.settled || layer.progress >= SkipTransitionStackMath.SETTLED_PROGRESS_EPSILON) {
                    pruneFloor = i
                    break
                }
            }
            if (pruneFloor > 0) {
                repeat(pruneFloor) {
                    outgoingLayers.removeAt(0).cancel()
                }
            }
        }
        if (currentLayer == null && outgoingLayers.isNotEmpty()) {
            outgoingLayers.forEach { it.cancel() }
            outgoingLayers.clear()
        }
    }
}

private const val SkipReadyTimeoutMillis = 450L

/** Frame-0 snapshot of a cover crossfade returned by [rememberCoverCrossfade]. */
@Immutable
data class CoverCrossfadeFrame(
    val state: CoverCrossfade,
    val fadingUrl: String?,
    val skipDirection: Int = 0,
)

/** The previous cover while it dissolves after a track change, and its opacity. */
@Stable
class CoverCrossfade internal constructor(
    internal var currentUrl: String?,
    internal var currentMediaId: String? = null,
) {
    internal var activeFadingUrl: String? = null
    internal var activeFadeToken: Int = 0
    internal var alphaOwnerToken: Int = 0
    internal var settledFadeToken by mutableIntStateOf(0)
    internal var activeIsSameTrackUpgrade: Boolean = false
    internal var activeSkipDirection: Int = 0
    internal val alpha = Animatable(0f)

    /** The URL whose large cover is on screen (see [onCoverDrawn]). */
    internal var drawn by mutableStateOf<String?>(null)

    /** 1 → 0 while the outgoing cover dissolves (read in draw); 1 until [LaunchedEffect] owns the new fade. */
    fun fadingAlpha(): Float = if (activeFadeToken != alphaOwnerToken) 1f else alpha.value

    /** True while a button-triggered horizontal parallax skip transition is actively animating. */
    fun isParallaxActive(): Boolean =
        activeSkipDirection != 0 && settledFadeToken < activeFadeToken && fadingAlpha() > 0.001f

    /** Immediately settles any active crossfade or button-skip parallax (e.g. when a swipe drag starts). */
    fun cancelActiveTransition() {
        settledFadeToken = activeFadeToken
        activeFadingUrl = null
        activeIsSameTrackUpgrade = false
        activeSkipDirection = 0
    }

    /** The player's cover reports that [url]'s image is on screen. */
    fun onCoverDrawn(url: String?) {
        drawn = url
    }

    /** Suspends until [url]'s cover is on screen, at most [timeoutMillis]. */
    suspend fun awaitDrawn(
        url: String?,
        timeoutMillis: Long = DrawnTimeoutMillis,
    ) {
        withTimeoutOrNull(timeoutMillis) { snapshotFlow { drawn }.first { it == url } }
    }
}

/**
 * Pure selection of the outgoing cover URL during a cover change.
 * Rejects stale [drawnUrl] values left over from earlier tracks (e.g. across a swipe handoff)
 * so a track change or same-track artwork upgrade can never flash an older song's cover.
 */
internal fun resolveOutgoingCrossfadeUrl(
    newUrl: String?,
    previousUrl: String?,
    drawnUrl: String?,
    activeFadingUrl: String?,
    fromSwipe: Boolean,
    suppressCrossfade: Boolean,
): String? {
    if (suppressCrossfade || newUrl == null || fromSwipe || previousUrl == null) return null
    val validDrawn = drawnUrl?.takeIf { it == previousUrl || it == activeFadingUrl }
    return validDrawn ?: activeFadingUrl ?: previousUrl
}

@Composable
fun rememberCoverCrossfade(
    url: String?,
    handoff: CoverHandoff,
    backdropBaker: BackdropBaker? = null,
    suppressCrossfade: Boolean = false,
    mediaId: String? = null,
): CoverCrossfadeFrame {
    val crossfade = remember { CoverCrossfade(url, mediaId) }
    val reducedMotion = rememberReducedMotion()
    val urlChanged = url != crossfade.currentUrl
    val mediaChanged = mediaId != null && mediaId != crossfade.currentMediaId
    val sameUrlButtonSkip =
        !urlChanged &&
            mediaChanged &&
            !suppressCrossfade &&
            !reducedMotion &&
            !handoff.fromSwipe &&
            handoff.skipDirection != 0 &&
            url != null
    val currentEffectiveFading =
        if (!suppressCrossfade && crossfade.settledFadeToken < crossfade.activeFadeToken) {
            crossfade.activeFadingUrl
        } else {
            null
        }
    // Pure Frame-0 derivation: old cover is already composed on top in the same frame the URL changes,
    // without mutating SnapshotState during composition.
    val effectiveFading =
        if (suppressCrossfade) {
            null
        } else if (urlChanged) {
            resolveOutgoingCrossfadeUrl(
                newUrl = url,
                previousUrl = crossfade.currentUrl,
                drawnUrl = crossfade.drawn,
                activeFadingUrl = currentEffectiveFading,
                fromSwipe = handoff.fromSwipe,
                suppressCrossfade = false,
            )
        } else if (sameUrlButtonSkip) {
            url
        } else {
            currentEffectiveFading
        }
    val effectiveToken =
        if ((urlChanged || sameUrlButtonSkip) && effectiveFading != null) {
            crossfade.activeFadeToken + 1
        } else {
            crossfade.activeFadeToken
        }
    val sameTrackUpgrade =
        if (urlChanged) {
            mediaId != null && mediaId == crossfade.currentMediaId && effectiveFading != null
        } else if (sameUrlButtonSkip) {
            false
        } else {
            crossfade.activeIsSameTrackUpgrade
        }
    val effectiveSkipDirection =
        if (suppressCrossfade || reducedMotion || effectiveFading == null) {
            0
        } else if (urlChanged || sameUrlButtonSkip) {
            if (!sameTrackUpgrade && !handoff.fromSwipe) handoff.skipDirection else 0
        } else if (crossfade.settledFadeToken < crossfade.activeFadeToken) {
            crossfade.activeSkipDirection
        } else {
            0
        }

    SideEffect {
        if (suppressCrossfade && crossfade.settledFadeToken < crossfade.activeFadeToken) {
            crossfade.settledFadeToken = crossfade.activeFadeToken
            crossfade.activeFadingUrl = null
            crossfade.activeIsSameTrackUpgrade = false
            crossfade.activeSkipDirection = 0
        }
        if (urlChanged || sameUrlButtonSkip) {
            if (handoff.fromSwipe && crossfade.drawn != url) {
                crossfade.drawn = null
            }
            crossfade.currentUrl = url
            crossfade.currentMediaId = mediaId
            crossfade.activeFadingUrl = effectiveFading
            crossfade.activeFadeToken = effectiveToken
            crossfade.activeIsSameTrackUpgrade = sameTrackUpgrade
            crossfade.activeSkipDirection = effectiveSkipDirection
            handoff.fromSwipe = false
            handoff.skipDirection = 0
        } else if (mediaChanged) {
            crossfade.currentMediaId = mediaId
            handoff.fromSwipe = false
            handoff.skipDirection = 0
        }
    }

    LaunchedEffect(url, effectiveToken, reducedMotion, suppressCrossfade) {
        if (suppressCrossfade) {
            crossfade.alpha.snapTo(0f)
            return@LaunchedEffect
        }
        if (effectiveFading == null || crossfade.settledFadeToken >= effectiveToken) return@LaunchedEffect
        crossfade.alpha.snapTo(1f)
        crossfade.alphaOwnerToken = effectiveToken
        // Wait atomically until BOTH the incoming cover and its baked bleed backdrop are ready
        // (0 ms for prefetched neighbours) so cover, previous cover, and bleed crossfade on the exact same frame.
        // For same-track artwork upgrades (e.g. SongCovers / enrichment), keep the already-drawn
        // sharp cover on top until the upgraded 1080px image is actually loaded (never dissolve to blank/blurry).
        if (sameTrackUpgrade) {
            snapshotFlow {
                val coverReady = crossfade.drawn == url
                val backdropReady = backdropBaker == null || url == null || backdropBaker.bitmap(url) != null
                coverReady && backdropReady
            }.first { it }
        } else {
            withTimeoutOrNull(DrawnTimeoutMillis) {
                snapshotFlow {
                    val coverReady = crossfade.drawn == url
                    val backdropReady = backdropBaker == null || url == null || backdropBaker.bitmap(url) != null
                    coverReady && backdropReady
                }.first { it }
            }
        }
        val backdropReadyAfterWait = backdropBaker == null || url == null || backdropBaker.bitmap(url) != null
        if (reducedMotion || (effectiveSkipDirection != 0 && !backdropReadyAfterWait)) {
            crossfade.alpha.snapTo(0f)
        } else if (effectiveSkipDirection != 0) {
            crossfade.alpha.animateTo(0f, VibraMotion.skipParallaxSpec(reducedMotion = false))
        } else {
            crossfade.alpha.animateTo(0f, VibraMotion.dissolveSpec(reducedMotion = false))
        }
        crossfade.settledFadeToken = effectiveToken
        crossfade.activeIsSameTrackUpgrade = false
        crossfade.activeSkipDirection = 0
    }
    return CoverCrossfadeFrame(
        state = crossfade,
        fadingUrl = effectiveFading,
        skipDirection = effectiveSkipDirection,
    )
}

/**
 * Dissolves a full-bleed cover's top and bottom into the backdrop. [edge] is the opacity
 * left at the very edges (1 while the cover is still flying in, 0 once it has landed).
 * [bottomScrim] segue la stessa rampa dello sfondo, ancorata al titolo misurato
 * ([titleFraction] rispetto alla copertina), anche se i controlli si sovrappongono al quadrato.
 *
 * The opacity follows a smootherstep curve sampled in [FadeSteps] stops: a linear ramp has a
 * visible start and end ("the mask"); an eased one has none.
 */
fun Modifier.coverEdgeFade(
    edge: () -> Float,
    bottomScrim: () -> Float = { 0f },
    titleFraction: () -> Float = { 1.06f },
    lightBottom: () -> Boolean = { false },
    bottomScrimColor: () -> Color = { Color.Black },
): Modifier {
    var lastEdge = Float.NaN
    var cachedEdgeBrush: Brush? = null
    var lastScrimHeight = Float.NaN
    var lastScrimAlpha = Float.NaN
    var lastTitleFraction = Float.NaN
    var lastLightBottom = false
    var lastScrimColor = Color.Unspecified
    var cachedScrimBrush: Brush? = null
    return graphicsLayer {
        // Offscreen buffer is only required for the BlendMode.DstIn edge fade (e < 1f);
        // bottomScrim uses normal SrcOver and skips entirely once edge reaches 1f.
        compositingStrategy = if (edge() >= 0.999f) CompositingStrategy.Auto else CompositingStrategy.Offscreen
    }.drawWithContent {
        drawContent()
        val e = edge()
        val scrim = bottomScrim() * (1f - e)
        if (e >= 0.999f && scrim <= 0.005f) return@drawWithContent
        if (scrim > 0.005f) {
            val tf = titleFraction()
            val light = lightBottom()
            val scrimColor = if (light) bottomScrimColor() else Color.Black
            val scrimBrush =
                if (
                    cachedScrimBrush != null &&
                    size.height == lastScrimHeight &&
                    scrim == lastScrimAlpha &&
                    tf == lastTitleFraction &&
                    light == lastLightBottom &&
                    scrimColor == lastScrimColor
                ) {
                    cachedScrimBrush!!
                } else {
                    val cover = Rect(Offset.Zero, size)
                    Brush.verticalGradient(
                        colorStops =
                            bottomScrimStops(
                                slot = cover,
                                height = size.height,
                                bottom = scrim,
                                titleY = size.height * tf,
                                light = light,
                                color = scrimColor,
                            ),
                    ).also {
                        lastScrimHeight = size.height
                        lastScrimAlpha = scrim
                        lastTitleFraction = tf
                        lastLightBottom = light
                        lastScrimColor = scrimColor
                        cachedScrimBrush = it
                    }
                }
            drawRect(scrimBrush)
        }
        if (e < 0.999f) {
            val edgeBrush =
                if (cachedEdgeBrush != null && e == lastEdge) {
                    cachedEdgeBrush!!
                } else {
                    Brush.verticalGradient(colorStops = edgeRamp { a -> Color.Black.copy(alpha = e + (1f - e) * a) }).also {
                        lastEdge = e
                        cachedEdgeBrush = it
                    }
                }
            drawRect(
                brush = edgeBrush,
                blendMode = BlendMode.DstIn,
            )
        }
    }
}

/**
 * Colour stops over the cover's height: [colour] of the cover's opacity a (1 across the crisp
 * upper ~86% from the very top edge, then dissolving smoothly across the bottom ~14% into the
 * Studio A+ OKLCH spatial backdrop).
 */
private inline fun edgeRamp(colour: (Float) -> Color): Array<Pair<Float, Color>> =
    Array(FadeSteps + 2) { i ->
        if (i == 0) {
            0f to colour(1f)
        } else {
            val f = (i - 1) / FadeSteps.toFloat()
            val pos = EdgeFadeBottom + f * (1f - EdgeFadeBottom)
            pos to colour(coverOpacity(pos))
        }
    }

/** Upper ~86% stays 100% crisp from the top edge; bottom ~14% dissolves smoothly (Studio A+). */
internal fun coverOpacity(fraction: Float): Float = when {
    fraction <= EdgeFadeBottom -> 1f
    else -> smootherstep((1f - fraction) / (1f - EdgeFadeBottom))
}

/** 0..1 → 0..1 with zero slope at both ends. */
internal fun smoothstep(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/** Like [smoothstep], with zero curvature at both ends too: no visible start or end of a ramp. */
internal fun smootherstep(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return t * t * t * (t * (t * 6f - 15f) + 10f)
}

/**
 * [url]'s analysis, if its cover was already analysed (it is, by the time the player shows
 * it: PrefetchCovers and the backdrop bake load it first); else null.
 */
fun cachedCoverCrop(url: String?): CoverCrop? = url?.let { CoverImages[it]?.second }

/**
 * How the sharp cover must be zoomed so it shows the same square as the backdrop: a
 * letterboxed thumbnail is enlarged past its black bands (scale > 1, centred on the
 * picture). Identity for ordinary covers or before the analysis is known.
 */
fun cachedCoverZoom(url: String?): CoverZoom {
    val (image, crop) = url?.let { CoverImages[it] } ?: return CoverZoom.None
    val plain = CoverCrop.centered(image.width, image.height).square
    if (crop.square == plain) return CoverZoom.None
    val scale = plain.width.toFloat() / crop.square.width
    return CoverZoom(
        scale = scale,
        // Shift (share of the cover's side) that brings the crop's centre to the middle.
        shiftX = (plain.center.x - crop.square.center.x) / plain.width.toFloat() * scale,
        shiftY = (plain.center.y - crop.square.center.y) / plain.height.toFloat() * scale,
    )
}

/** See [cachedCoverZoom]. */
@Immutable
data class CoverZoom(
    val scale: Float,
    val shiftX: Float,
    val shiftY: Float,
) {
    companion object {
        val None = CoverZoom(1f, 0f, 0f)
    }
}

/**
 * The backdrop continuing the cover (see the file header), drawn from the image [baker]
 * baked for [url]. [offsetX] moves it with the cover during a swipe.
 *
 * When the baked image changes (a new track) the old one stays until the new one exists,
 * then the two dissolve over [VibraMotion.dissolve] — unless [dissolve] says the new page is
 * already on screen (a completed swipe), in which case it simply takes over.
 * Android 12+ only (the bake uses the blur render effect); below it the colour field
 * underneath stays.
 */
@Composable
fun CoverExtension(
    url: String?,
    baker: BackdropBaker,
    visibility: () -> Float,
    modifier: Modifier = Modifier,
    offsetX: () -> Float = { 0f },
    dissolve: () -> Boolean = { true },
    overlay: () -> Float = { 0f },
    fadingUrl: String? = null,
    fadingAlpha: (() -> Float)? = null,
) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val baked = baker.bitmap(url)
    val bakedBlurred = baker.blurredBitmap(url)
    val syncOutgoing = if (fadingUrl != null && fadingAlpha != null) baker.bitmap(fadingUrl) else null
    val syncOutgoingBlurred = if (fadingUrl != null && fadingAlpha != null) baker.blurredBitmap(fadingUrl) else null
    val useSyncedClock = fadingUrl != null && fadingAlpha != null && (syncOutgoing != null || baked != null)

    var from by remember { mutableStateOf<ImageBitmap?>(null) }
    var to by remember { mutableStateOf(baked) }
    var fromBlurred by remember { mutableStateOf<ImageBitmap?>(null) }
    var toBlurred by remember { mutableStateOf(bakedBlurred) }
    val mix = remember { Animatable(1f) }
    val animationsDisabled = rememberReducedMotion()
    // Decided in the composition that changes the track (a swipe handoff resets dissolve() right
    // after), and also respects a live switch to direct handoff when button-skip parallax activates
    // once the incoming backdrop finishes baking.
    val dissolveThisChange = remember(url) { dissolve() }
    val shouldDissolve = dissolveThisChange && dissolve()
    LaunchedEffect(baked, useSyncedClock, shouldDissolve) {
        if (baked == null || baked === to) return@LaunchedEffect
        val isInitialReveal = to == null
        if (useSyncedClock) {
            from = null
            fromBlurred = null
            to = baked
            toBlurred = baker.blurredBitmap(url)
            mix.snapTo(1f)
        } else if (!animationsDisabled && (isInitialReveal || shouldDissolve)) {
            from = to
            fromBlurred = toBlurred
            mix.snapTo(0f)
            to = baked
            toBlurred = baker.blurredBitmap(url)
            mix.animateTo(1f, VibraMotion.dissolveSpec(animationsDisabled))
            from = null
            fromBlurred = null
        } else {
            from = null
            fromBlurred = null
            to = baked
            toBlurred = baker.blurredBitmap(url)
            mix.snapTo(1f)
        }
    }
    if (!useSyncedClock && to == null && baked == null) return
    Canvas(
        modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = visibility()
                translationX = offsetX()
            },
    ) {
        val over = overlay()
        val syncAlpha = if (useSyncedClock) fadingAlpha else null
        if (syncAlpha != null) {
            // Atomic lockstep crossfade with CoverCrossfade: outgoing and incoming backdrops
            // move on the exact same Animatable clock and frame as the cover above them.
            val outAlpha = syncAlpha().coerceIn(0f, 1f)
            val inAlpha = (1f - outAlpha).coerceIn(0f, 1f)
            val outImg = syncOutgoing ?: to
            val inImg = baked
            if (outImg != null) drawStretched(outImg)
            if (inImg != null && inAlpha > 0.001f) drawStretched(inImg, alpha = inAlpha)
            if (over > 0.001f) {
                val outBlur = syncOutgoingBlurred ?: toBlurred
                val inBlur = bakedBlurred
                if (outBlur != null) drawStretched(outBlur, alpha = over)
                if (inBlur != null && inAlpha > 0.001f) drawStretched(inBlur, alpha = over * inAlpha)
            }
        } else if (!shouldDissolve && to != null && baked != null) {
            // Direct handoff (swipe or button parallax skip): draw the incoming baked backdrop
            // on Frame 0 before LaunchedEffect updates `to`, avoiding a 1-frame flash of the old track.
            drawStretched(baked)
            if (over > 0.001f) {
                bakedBlurred?.let { drawStretched(it, alpha = over) }
            }
        } else {
            // The new image fades in over the old one, which stays fully opaque below it.
            from?.let { drawStretched(it) }
            to?.let { drawStretched(it, alpha = mix.value) }
            // Behind lyrics and queue the whole field is heavily blurred (the cover must not show).
            if (over > 0.001f) {
                fromBlurred?.let { drawStretched(it, alpha = over) }
                toBlurred?.let { drawStretched(it, alpha = over * mix.value) }
            }
        }
    }
}

/** [image] (a backdrop baked at [BakeScale]) stretched over the whole canvas. */
private fun DrawScope.drawStretched(
    image: ImageBitmap,
    alpha: Float = 1f,
) = drawImage(
    image,
    srcSize = IntSize(image.width, image.height),
    dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
    alpha = alpha,
)

/**
 * Renders the backdrop of a cover once and keeps the picture, instead of blurring the cover
 * again on every frame. The blurs are the costly part of the player (three full-screen
 * blur passes per frame made the lyrics, which keep the player redrawing, run at a third
 * of the speed); a baked backdrop is one textured rectangle. Everything in it is blurred, so
 * it is made and kept at [BakeScale] of the screen and stretched back when drawn.
 *
 * Bakes are keyed by cover URL and valid for one slot and screen size; any change of
 * those (rotation, a different layout) drops them. They are made one at a time and the
 * last few are kept.
 */
@Stable
class BackdropBaker internal constructor(
    private val graphicsContext: GraphicsContext,
    private val density: Density,
    private val platformContext: PlatformContext,
) {
    private val baked = mutableStateMapOf<String, ImageBitmap>()
    private val bakedBlurred = mutableStateMapOf<String, ImageBitmap>()
    private val bakedGeneration = HashMap<String, Int>()
    private val bakedBlurredGeneration = HashMap<String, Int>()
    private val order = ArrayDeque<String>()
    private val mutex = Mutex()
    private val toneShader = StudioAToneShader()
    private var generation = 0
    private var geometry: QuantizedBakeGeometry? = null
    private var lastSlot: Rect? = null
    private var lastSize: IntSize? = null
    private var lastTitleY: Float = 0f

    // Studio A+ backdrop depends only on slot and screen bounds (not titleY, which shifts when
    // inline lyrics preview expands/collapses). Excluding titleY prevents redundant re-bakes.
    internal data class QuantizedBakeGeometry(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        val width: Int,
        val height: Int,
    ) {
        companion object {
            fun from(
                slot: Rect,
                size: IntSize,
            ): QuantizedBakeGeometry =
                QuantizedBakeGeometry(
                    left = slot.left.roundToInt(),
                    top = slot.top.roundToInt(),
                    right = slot.right.roundToInt(),
                    bottom = slot.bottom.roundToInt(),
                    width = size.width,
                    height = size.height,
                )
        }
    }

    fun hasBaked(url: String?): Boolean =
        url != null && baked.containsKey(url) && bakedGeneration[url] == generation

    /** The baked backdrop of [url], or null while it is being made. */
    fun bitmap(url: String?): ImageBitmap? = url?.let { baked[it] }

    /** The same backdrop with every level at full blur (behind lyrics and queue), or null while it is being made. */
    fun blurredBitmap(url: String?): ImageBitmap? = url?.let { bakedBlurred[it] }

    /** Marks cached bakes stale after a live UI tuner change without flashing empty. */
    fun invalidateForTuner() {
        generation++
        bakedGeneration.clear()
        bakedBlurredGeneration.clear()
    }

    /** Marks prior bakes stale on geometry change (without flashing empty) and re-bakes [urls]. */
    suspend fun bake(
        slot: Rect,
        size: IntSize,
        urls: List<String?>,
        titleY: Float = slot.bottom + slot.height * 0.06f,
    ) {
        if (size.width <= 0 || size.height <= 0 || slot.width <= 0f || slot.height <= 0f) return
        val nextGeometry = QuantizedBakeGeometry.from(slot, size)
        if (geometry != nextGeometry) {
            geometry = nextGeometry
            lastSlot = slot
            lastSize = size
            lastTitleY = titleY
            generation++
        }
        val wanted = urls.filterNotNull().distinct()
        wanted.forEach { url -> bakeOne(url, slot, size, titleY, keep = wanted) }
    }

    /** Drops every bake but [url]'s (the neighbours are not needed while the player is closed). */
    fun retainOnly(url: String?) {
        val candidates = (baked.keys + bakedBlurred.keys + order).distinct()
        candidates.filter { it != url }.forEach { other ->
            order.remove(other)
            baked.remove(other)
            bakedBlurred.remove(other)
            bakedGeneration.remove(other)
            bakedBlurredGeneration.remove(other)
        }
    }

    private suspend fun bakeOne(
        url: String,
        slot: Rect,
        size: IntSize,
        titleY: Float,
        keep: List<String>,
    ) {
        if (baked.containsKey(url) && bakedGeneration[url] == generation) return
        val started = generation
        val (image, crop) = loadCover(platformContext, url) ?: return
        val bitmap = mutex.withLock { render(image, crop, slot, size, titleY, levels = BackdropBlurLevels) }
        if (started != generation) return
        // Uploaded to the GPU now, not in the first frame that shows it.
        bitmap.prepareToDraw()
        baked[url] = bitmap
        bakedGeneration[url] = started
        order.remove(url)
        order.addLast(url)
        while (order.size > MaxBakes) {
            val oldest = order.firstOrNull { it !in keep } ?: break
            order.remove(oldest)
            baked.remove(oldest)
            bakedBlurred.remove(oldest)
            bakedGeneration.remove(oldest)
            bakedBlurredGeneration.remove(oldest)
        }
    }

    /** Bakes the full-blur variant only when Queue or Lyrics are opened. */
    suspend fun ensureBlurred(url: String?) {
        if (url == null || (bakedBlurred.containsKey(url) && bakedBlurredGeneration[url] == generation)) return
        val slot = lastSlot ?: return
        val size = lastSize ?: return
        val titleY = lastTitleY
        val started = generation
        val (image, crop) = loadCover(platformContext, url) ?: return
        val blurred =
            mutex.withLock {
                if (bakedBlurred.containsKey(url) && bakedBlurredGeneration[url] == started) return@withLock null
                render(image, crop, slot, size, titleY, levels = 1)
            } ?: return
        if (started != generation) return
        blurred.prepareToDraw()
        bakedBlurred[url] = blurred
        bakedBlurredGeneration[url] = started
    }

    /**
     * Copertina, flusso spaziale 2D a blur graduale e tone mapping OKLCH + velo inferiore
     * (Studio A+), composti una sola volta a [BakeScale]. Con [levels] = 1 tutto il campo ha il
     * blur massimo (dietro testi e coda).
     */
    private suspend fun render(
        image: ImageBitmap,
        crop: CoverCrop,
        slot: Rect,
        size: IntSize,
        titleY: Float,
        levels: Int,
    ): ImageBitmap {
        val pictureLayers = List(levels) { graphicsContext.createGraphicsLayer() }
        val toneLayer = graphicsContext.createGraphicsLayer()
        val root = graphicsContext.createGraphicsLayer()
        try {
            val small = IntSize((size.width * BakeScale).roundToInt().coerceAtLeast(1), (size.height * BakeScale).roundToInt().coerceAtLeast(1))
            val blur =
                with(density) {
                    (if (levels == 1) OverlayBackdropBlur else app.vibra.ui.tuner.PlayerUiTunerBridge.backdropBlurDp(BackdropBlur)).toPx()
                }
            root.record(density, LayoutDirection.Ltr, small) {
                drawBackdrop(
                    pictureLayers = pictureLayers,
                    toneLayer = toneLayer,
                    toneShader = toneShader,
                    slot = slot,
                    canvas = size.toSize(),
                    surfaceScale = BakeScale,
                    blur = blur,
                    plainTop = crop.plainTop,
                    topScrim = crop.topScrim,
                    titleY = titleY,
                    topSpread = crop.topSpread,
                    lightTop = crop.lightTop,
                    lightBottom = crop.lightBottom,
                    veilSource = crop.bottomDominant,
                    fullField = levels == 1,
                ) { rect, source ->
                    drawImage(
                        image,
                        srcOffset = IntOffset(
                            crop.square.left + (source.left * crop.square.width).toInt(),
                            crop.square.top + (source.top * crop.square.height).toInt(),
                        ),
                        srcSize = IntSize(
                            (source.width * crop.square.width).toInt().coerceAtLeast(1),
                            (source.height * crop.square.height).toInt().coerceAtLeast(1),
                        ),
                        dstOffset = rect.topLeft.round(),
                        dstSize = IntSize(
                            (rect.right.roundToInt() - rect.left.roundToInt()).coerceAtLeast(1),
                            (rect.bottom.roundToInt() - rect.top.roundToInt()).coerceAtLeast(1),
                        ),
                    )
                }
            }
            return root.toImageBitmap()
        } finally {
            pictureLayers.forEach { graphicsContext.releaseGraphicsLayer(it) }
            graphicsContext.releaseGraphicsLayer(toneLayer)
            graphicsContext.releaseGraphicsLayer(root)
        }
    }
}

/** Blur massimo (a distanza piena dalla copertina), espresso nello spazio dello schermo prima del rendering ridotto. */
internal val BackdropBlur = 96.dp

/** Calibrated overlay blur behind Queue & Lyrics: lush and recognizable without distracting from text. */
internal val OverlayBackdropBlur = 44.dp

/** Piani di blur progressivo Studio A+: raggio (quota di [BackdropBlur]) e fascia sotto la copertina in cui sfumano nel successivo. */
private val BlurLevelRadius = floatArrayOf(0.10f, 0.28f, 0.58f)
private val BlurLevelFadeStart = floatArrayOf(-0.02f, 0.06f, 0.20f)
private val BlurLevelFadeEnd = floatArrayOf(0.12f, 0.26f, 0.48f)

/** Numero di piani di blur che [drawBackdrop] usa: chi lo chiama ne fornisce altrettanti. */
internal const val BackdropBlurLevels = 4

/**
 * Lo sfondo Studio A+ sotto la copertina: la copertina resta nitida fino all'86% e intatta,
 * prosegue in un flusso spaziale 2D a progressive blur (senza riflesso specchiato) e passa in
 * un unico pass AGSL OKLCH (vibrance +30%, clamp percettivo L ≤ 0.28, velo quasi-flat dal basso
 * al 64% tinto dal bordo inferiore, micro-dithering OLED). Su API 31–32 usa un fallback OKLab.
 * [blur] arriva già in pixel: leggere la densità dentro GraphicsLayer.record annidati causa
 * StackOverflow. Copertine e video usano la stessa geometria, senza lettura dei frame dalla GPU.
 */
private val BackdropBlurEffectCache = LruCache<Int, BlurEffect>(24)

private fun tileModeOrdinal(tileMode: TileMode): Int =
    when (tileMode) {
        TileMode.Clamp -> 0
        TileMode.Decal -> 1
        TileMode.Mirror -> 2
        TileMode.Repeated -> 3
        else -> 0
    }

private fun cachedBackdropBlurEffect(
    radiusPx: Float,
    tileMode: TileMode = TileMode.Clamp,
): BlurEffect {
    val quantized = (radiusPx * 4f).roundToInt().coerceAtLeast(1)
    val key = (quantized shl 3) or tileModeOrdinal(tileMode)
    return BackdropBlurEffectCache.get(key)
        ?: BlurEffect(quantized / 4f, quantized / 4f, tileMode).also { BackdropBlurEffectCache.put(key, it) }
}

private data class BlurMaskBrushKey(
    val slotTop: Float,
    val slotBottom: Float,
    val canvasHeight: Float,
    val level: Int,
)

private val BlurMaskBrushCache = LruCache<BlurMaskBrushKey, Brush>(16)

private fun cachedBlurMaskBrush(
    slot: Rect,
    canvasHeight: Float,
    level: Int,
): Brush {
    val key = BlurMaskBrushKey(slot.top, slot.bottom, canvasHeight, level)
    return BlurMaskBrushCache.get(key)
        ?: Brush.verticalGradient(
            colorStops = blurMaskStops(slot, canvasHeight, level),
            startY = 0f,
            endY = canvasHeight,
        ).also { BlurMaskBrushCache.put(key, it) }
}

private data class ToneEffectCacheKey(
    val surfaceHeight: Float,
    val slotTop: Float,
    val slotHeight: Float,
    val sourceColor: Color,
    val lightBottom: Boolean,
    val fullField: Boolean,
    val tunerFingerprint: Long = 0L,
)

private val ToneRenderEffectCache = WeakHashMap<StudioAToneShader, Pair<ToneEffectCacheKey, RenderEffect>>()

private fun cachedToneRenderEffect(
    toneShader: StudioAToneShader,
    surfaceHeight: Float,
    slotTop: Float,
    slotHeight: Float,
    sourceColor: Color,
    lightBottom: Boolean,
    fullField: Boolean,
): RenderEffect? {
    val key =
        ToneEffectCacheKey(
            surfaceHeight,
            slotTop,
            slotHeight,
            sourceColor,
            lightBottom,
            fullField,
            app.vibra.ui.tuner.PlayerUiTunerBridge.fingerprint(),
        )
    synchronized(ToneRenderEffectCache) {
        ToneRenderEffectCache[toneShader]?.let { (cachedKey, effect) ->
            if (cachedKey == key) return effect
        }
    }
    val built =
        toneShader.buildRenderEffect(
            surfaceHeight = surfaceHeight,
            slotTop = slotTop,
            slotHeight = slotHeight,
            sourceColor = sourceColor,
            lightBottom = lightBottom,
            fullField = fullField,
        ) ?: return null
    synchronized(ToneRenderEffectCache) {
        ToneRenderEffectCache[toneShader] = key to built
    }
    return built
}

private data class TopScrimBrushKey(
    val slotTop: Float,
    val canvasHeight: Float,
    val top: Float,
    val color: Color,
)

private val TopScrimBrushCache = LruCache<TopScrimBrushKey, Brush>(8)

private data class PlainSideBrushKey(
    val isTop: Boolean,
    val startY: Float,
    val endY: Float,
    val color: Color,
    val weight: Float,
)

private val PlainSideBrushCache = LruCache<PlainSideBrushKey, Brush>(8)

internal fun DrawScope.drawBackdrop(
    pictureLayers: List<GraphicsLayer>,
    toneLayer: GraphicsLayer,
    toneShader: StudioAToneShader,
    slot: Rect,
    canvas: Size,
    surfaceScale: Float,
    blur: Float,
    plainTop: PlainEdge?,
    topScrim: Float,
    titleY: Float,
    topSpread: Float = 0.2f,
    lightTop: Boolean = false,
    lightBottom: Boolean = false,
    veilSource: Color = Color.Black,
    fullField: Boolean = false,
    picture: DrawScope.(Rect, Rect) -> Unit,
) = scale(surfaceScale, Offset.Zero) {
    val small = IntSize((canvas.width * surfaceScale).roundToInt().coerceAtLeast(1), (canvas.height * surfaceScale).roundToInt().coerceAtLeast(1))
    val blurTileMode = app.vibra.ui.tuner.PlayerUiTunerBridge.backdropBlurTileMode(TileMode.Clamp)
    val blurAlpha = app.vibra.ui.tuner.PlayerUiTunerBridge.backdropBlurAlpha(1f)
    val blurTint = app.vibra.ui.tuner.PlayerUiTunerBridge.backdropBlurTint(Color.Transparent)
    val last = pictureLayers.lastIndex
    pictureLayers.forEachIndexed { level, layer ->
        val radius = blur * surfaceScale * (if (level == last) 1f else BlurLevelRadius[level.coerceAtMost(BlurLevelRadius.lastIndex)])
        layer.compositingStrategy = androidx.compose.ui.graphics.layer.CompositingStrategy.Offscreen
        layer.renderEffect = cachedBackdropBlurEffect(radius, blurTileMode)
        layer.record(small) {
            scale(surfaceScale, Offset.Zero) {
                drawArtworkField(slot, canvas, topSpread, picture)
                // Ogni piano nitido vale dalla copertina in giù e cede al più sfocato; il più sfocato copre tutto.
                if (level < last) {
                    drawRect(
                        cachedBlurMaskBrush(slot, canvas.height, level),
                        size = canvas,
                        blendMode = BlendMode.DstIn,
                    )
                }
            }
        }
    }
    val toneEffect =
        cachedToneRenderEffect(
            toneShader = toneShader,
            surfaceHeight = small.height.toFloat(),
            slotTop = slot.top * surfaceScale,
            slotHeight = slot.height * surfaceScale,
            sourceColor = veilSource,
            lightBottom = lightBottom,
            fullField = fullField,
        )
    toneLayer.alpha = blurAlpha
    toneLayer.renderEffect = toneEffect
    toneLayer.record(small) {
        for (level in last downTo 0) drawLayer(pictureLayers[level])
        if (plainTop != null) {
            scale(surfaceScale, Offset.Zero) {
                drawPlainSides(slot, canvas, plainTop, null)
            }
        }
    }
    scale(1f / surfaceScale, Offset.Zero) { drawLayer(toneLayer) }
    if (blurTint.alpha > 0.001f) {
        drawRect(blurTint, size = canvas)
    }
    if (toneEffect == null) {
        drawFallbackStudioAVeil(
            slot = slot,
            canvas = canvas,
            source = veilSource,
            lightBottom = lightBottom,
            fullField = fullField,
        )
    }
    if (topScrim > 0.001f && slot.top > 0f) {
        drawBackdropScrims(
            slot = slot,
            canvas = canvas,
            top = topScrim,
            bottom = 0f,
            titleY = titleY,
            lightTop = lightTop,
            lightBottom = false,
            topColor = if (lightTop) lightScrimColor(plainTop) else Color.Black,
        )
    }
}

/** Opacità del piano [level]: 0 sopra la copertina, 1 fino all'inizio della sua fascia, poi 0 dove cede al successivo. */
private fun blurMaskStops(
    slot: Rect,
    height: Float,
    level: Int,
): Array<Pair<Float, Color>> {
    val from = slot.bottom + slot.height * BlurLevelFadeStart[level]
    val to = slot.bottom + slot.height * BlurLevelFadeEnd[level]
    val ys =
        buildList {
            add(0f)
            if (slot.top > 1f) add(slot.top - 1f)
            add(slot.top)
            for (i in 0..FadeSteps) add(from + (to - from) * i / FadeSteps)
            add(height)
        }
    return alphaStops(ys, height) { y -> if (y < slot.top) 0f else 1f - smootherstep((y - from) / (to - from)) }
}

/**
 * Il colore con cui il velo inferiore Studio A+ ancora la parte bassa del player: ricavato in
 * OKLab dal colore predominante del bordo inferiore (scurito a L = 0.13 con chroma preservata,
 * oppure pastello pulito sulle copertine chiare).
 */
internal fun CoverCrop.backdropTint(): Color = studioAVeilColor(bottomDominant, lightBottom)

/** A plain background's colour above and below the cover, reaching under the cover's dissolving edges. */
private fun DrawScope.drawPlainSides(
    slot: Rect,
    canvas: Size,
    top: PlainEdge?,
    bottom: PlainEdge?,
) {
    val overlap = slot.height * PlainOverlap
    // Anche dietro le lyrics il passaggio al colore pieno è morbido, senza rettangoli visibili.
    top?.let { edge ->
        val key = PlainSideBrushKey(true, slot.top, slot.top + overlap, edge.color, edge.weight)
        val brush =
            PlainSideBrushCache.get(key)
                ?: Brush.verticalGradient(
                    colors = listOf(edge.color.copy(alpha = edge.weight), edge.color.copy(alpha = 0f)),
                    startY = slot.top,
                    endY = slot.top + overlap,
                ).also { PlainSideBrushCache.put(key, it) }
        drawRect(brush, size = canvas)
    }
    bottom?.let { edge ->
        val key = PlainSideBrushKey(false, slot.bottom - overlap, slot.bottom, edge.color, edge.weight)
        val brush =
            PlainSideBrushCache.get(key)
                ?: Brush.verticalGradient(
                    colors = listOf(edge.color.copy(alpha = 0f), edge.color.copy(alpha = edge.weight)),
                    startY = slot.bottom - overlap,
                    endY = slot.bottom,
                ).also { PlainSideBrushCache.put(key, it) }
        drawRect(brush, size = canvas)
    }
}

/** Light veil colour: keeps warm/pastel plain covers tinted instead of bleaching them stark white. */
internal fun lightScrimColor(plain: PlainEdge?): Color =
    if (plain != null) lerp(plain.color, Color.White, 0.35f) else Color.White

/**
 * Veil where text sits, on a [canvas] with the cover at [slot]: [top] under the status
 * bar and [bottom] behind the title and controls (see [scrimAlpha]). Bright edges use a
 * gentle, wide light veil instead of a heavy dark band.
 */
internal fun DrawScope.drawBackdropScrims(
    slot: Rect,
    canvas: Size,
    top: Float,
    bottom: Float,
    titleY: Float,
    lightTop: Boolean = false,
    lightBottom: Boolean = false,
    topColor: Color = if (lightTop) Color.White else Color.Black,
    bottomColor: Color = if (lightBottom) Color.White else Color.Black,
) {
    if (top > 0.001f && slot.top > 0f) {
        val topKey = TopScrimBrushKey(slot.top, canvas.height, top, topColor)
        val topBrush =
            TopScrimBrushCache.get(topKey)
                ?: Brush.verticalGradient(
                    colorStops = topScrimStops(slot, canvas.height, top, topColor),
                    startY = 0f,
                    endY = canvas.height,
                ).also { TopScrimBrushCache.put(topKey, it) }
        drawRect(topBrush, size = canvas)
    }
    if (bottom > 0.001f) {
        drawRect(
            Brush.verticalGradient(
                colorStops = bottomScrimStops(slot, canvas.height, bottom, titleY, lightBottom, bottomColor),
                startY = 0f,
                endY = canvas.height,
            ),
            size = canvas,
        )
    }
}

/** Rampa più ampia dal profilo SVG, con intensità all'85% e ancora sul titolo misurato. */
internal fun scrimAlpha(
    y: Float,
    slot: Rect,
    height: Float,
    top: Float,
    bottom: Float,
    titleY: Float = slot.bottom + slot.height * 0.06f,
    lightBottom: Boolean = false,
): Float {
    val upper = topScrimAlpha(y, slot, top)
    val lower = bottomScrimAlpha(y, slot, height, bottom, titleY, lightBottom)
    return 1f - (1f - upper) * (1f - lower.coerceAtMost(1f))
}

private fun topScrimAlpha(
    y: Float,
    slot: Rect,
    top: Float,
): Float = if (slot.top > 0f) top * (1f - smootherstep(y / slot.top)) else 0f

private fun bottomScrimAlpha(
    y: Float,
    slot: Rect,
    height: Float,
    bottom: Float,
    titleY: Float,
    lightBottom: Boolean,
): Float {
    val title = titleY.coerceAtLeast(1f)
    return if (lightBottom) {
        val from = title - slot.height * LightBottomScrimLead
        val to = title + slot.height * LightBottomScrimTail
        bottom * smootherstep((y.coerceIn(0f, height) - from) / (to - from))
    } else {
        val from = title - slot.height * BottomScrimLead
        val to = title + slot.height * BottomScrimTail
        // Profilo dello SVG: crescita lenta all'inizio, senza gradini tra gli stop.
        bottom * BottomScrimOpacity * backdropGradient((y.coerceIn(0f, height) - from) / (to - from))
    }
}

private fun topScrimStops(
    slot: Rect,
    height: Float,
    top: Float,
    color: Color,
): Array<Pair<Float, Color>> {
    val ys =
        buildList {
            add(0f)
            if (slot.top > 0f) for (i in 0..FadeSteps) add(slot.top * i / FadeSteps)
            add(height)
        }
    return alphaStops(ys, height, color) { y -> topScrimAlpha(y, slot, top) }
}

private fun bottomScrimStops(
    slot: Rect,
    height: Float,
    bottom: Float,
    titleY: Float,
    light: Boolean,
    color: Color,
): Array<Pair<Float, Color>> {
    // Il titolo può stare fuori dalla superficie della copertina: non anticipare la rampa
    // tagliandone l'ancora al fondo del quadrato. Solo gli stop di disegno vengono limitati.
    val title = titleY.coerceAtLeast(1f)
    val lead = if (light) LightBottomScrimLead else BottomScrimLead
    val tail = if (light) LightBottomScrimTail else BottomScrimTail
    val from = title - slot.height * lead
    val to = title + slot.height * tail
    val ys =
        buildList {
            add(0f)
            for (i in 0..FadeSteps) add(from + (to - from) * i / FadeSteps)
            add(height)
        }
    return alphaStops(ys, height, color) { y -> bottomScrimAlpha(y, slot, height, bottom, titleY, light) }
}

/** Gradient stops over [height] with [color] of [alpha] at each of [ys] (kept within the canvas). */
private inline fun alphaStops(
    ys: List<Float>,
    height: Float,
    color: Color = Color.Black,
    alpha: (Float) -> Float,
): Array<Pair<Float, Color>> =
    ys
        .map { it.coerceIn(0f, height) }
        .distinct()
        .sorted()
        .map { y -> (y / height) to color.copy(alpha = alpha(y).coerceIn(0f, 1f)) }
        .toTypedArray()

/**
 * [url]'s analysis (see CoverAnalysis) once it is known, loading the cover if needed. Keyed on
 * the URL: a new cover never shows the previous one's analysis while its own loads.
 */
@Composable
fun rememberCoverCrop(url: String?): CoverCrop? {
    val context = LocalPlatformContext.current
    val crop = remember(url) { mutableStateOf(cachedCoverCrop(url)) }
    LaunchedEffect(url) {
        if (crop.value == null && url != null) crop.value = loadCover(context, url)?.second
    }
    return crop.value
}

@Composable
fun rememberBackdropBaker(): BackdropBaker {
    val graphicsContext = LocalGraphicsContext.current
    val density = LocalDensity.current
    val context = LocalPlatformContext.current
    return remember(graphicsContext, density, context) { BackdropBaker(graphicsContext, density, context) }
}

/** A neighbouring track's sharp cover at [slot], shifted by [offsetX] (swipe). */
@Composable
fun NeighbourCover(
    url: String,
    slot: Rect,
    offsetX: () -> Float,
    titleY: Float? = null,
) {
    key(url) {
        val density = LocalDensity.current
        val crop = rememberCoverCrop(url)
        val zoom = remember(url, crop) { cachedCoverZoom(url) }
        val content = rememberGraphicsLayer()
        var ready by remember { mutableStateOf(false) }
        Box(
            Modifier
                .offset { IntOffset(slot.left.roundToInt(), slot.top.roundToInt()) }
                .size(with(density) { slot.width.toDp() }, with(density) { slot.height.toDp() })
                .then(
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                        Modifier.coverEdgeFade(
                            edge = { 0f },
                            bottomScrim = { crop?.bottomScrim ?: 0f },
                            titleFraction = { titleY?.let { (it - slot.top) / slot.height } ?: 1.06f },
                            lightBottom = { crop?.lightBottom == true },
                            bottomScrimColor = { lightScrimColor(crop?.plainBottom) },
                        )
                    } else {
                        Modifier
                    },
                )
                .drawWithContent {
                    content.record { this@drawWithContent.drawContent() }
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) drawLayer(content)
                    if (!ready) ready = true
                },
        ) {
            VibraArtwork(
                url = url,
                shape = RectangleShape,
                sizePx = PlayerArtworkPx,
                placeholderSizePx = SmallArtworkPx,
                entityKey = url,
                modifier =
                    Modifier.fillMaxSize().graphicsLayer {
                        scaleX = zoom.scale
                        scaleY = zoom.scale
                        translationX = zoom.shiftX * size.width
                        translationY = zoom.shiftY * size.height
                    },
            )
        }
        if (ready && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            UnifiedCoverField(content, slot, titleY ?: (slot.bottom + slot.height * 0.06f), crop, { 1f }, offsetX)
        }
    }
}

/** Recent covers, already analysed (see CoverAnalysis), so neighbours and re-bakes are free. */
private object CoverImages {
    private val cache = LruCache<String, Pair<ImageBitmap, CoverCrop>>(8)
    private val locks = LruCache<String, Mutex>(16)

    operator fun get(url: String): Pair<ImageBitmap, CoverCrop>? = cache.get(url)

    /** One lock per cover: callers asking for it at the same time load and analyse it once. */
    fun lock(url: String): Mutex = synchronized(locks) { locks.get(url) ?: Mutex().also { locks.put(url, it) } }

    operator fun set(
        url: String,
        cover: Pair<ImageBitmap, CoverCrop>,
    ) {
        cache.put(url, cover)
    }

    fun trim() {
        cache.evictAll()
    }
}

/** Releases cached software cover bitmaps under memory pressure (called from [App.onTrimMemory]). */
internal fun trimCoverImages() {
    CoverImages.trim()
    BackdropBlurEffectCache.evictAll()
    BlurMaskBrushCache.evictAll()
    TopScrimBrushCache.evictAll()
    PlainSideBrushCache.evictAll()
    SkipSeamShaderPool.trim()
    synchronized(ToneRenderEffectCache) { ToneRenderEffectCache.clear() }
}

/**
 * Loads [url]'s small cover and analyses it (letterbox, plain sides, brightness). The image is
 * a software bitmap so its pixels can be read; the analysis runs off the main thread.
 */
private suspend fun loadCover(
    context: PlatformContext,
    url: String,
): Pair<ImageBitmap, CoverCrop>? {
    CoverImages[url]?.let { return it }
    return CoverImages.lock(url).withLock {
        CoverImages[url]?.let { return@withLock it }
        val request =
            ImageRequest
                .Builder(context)
                .data(url.resize(SmallArtworkPx, SmallArtworkPx))
                .size(SmallArtworkPx, SmallArtworkPx)
                .memoryCacheKey("$url#soft_$SmallArtworkPx")
                .allowHardware(false)
                .build()
        val result = SingletonImageLoader.get(context).execute(request) as? SuccessResult ?: return@withLock null
        val image = result.image.toBitmap().asImageBitmap()
        val crop =
            withContext(Dispatchers.Default) {
                val pixels = IntArray(image.width * image.height)
                if (runCatching { image.readPixels(pixels, 0, 0, image.width, image.height) }.isSuccess) {
                    analyzeCover(pixels, image.width, image.height)
                } else {
                    CoverCrop.centered(image.width, image.height)
                }
            }
        (image to crop).also { CoverImages[url] = it }
    }
}

/** Resolution of a baked backdrop relative to the screen (all of it is blurred). */
private const val BakeScale = 1f / 4f

/** La sfumatura inizia poco prima del titolo (un decimo del lato della copertina). */
private const val BottomScrimLead = 0.22f

/** La rampa prosegue sotto il titolo, invece di concentrarsi tutta prima del testo. */
private const val BottomScrimTail = 0.03f

/** Rampa molto più ampia e morbida per la velatura chiara sulle copertine bianche. */
private const val LightBottomScrimLead = 0.34f
private const val LightBottomScrimTail = 0.14f

/** How far (share of the cover's height) a plain side's colour reaches under the cover. */
private const val PlainOverlap = 0.3f

/** Longest wait for a new cover before the old one dissolves anyway. */
private const val DrawnTimeoutMillis = 1_200L

/** Backdrops kept (current, neighbours, and a couple of recent ones). */
private const val MaxBakes = 6

/** Stops per eased ramp (sampled finely enough to look continuous). */
private const val FadeSteps = 12

/** Where a full-bleed cover starts its silky bottom dissolve into the Studio A+ backdrop (86%). */
internal const val EdgeFadeBottom = 0.86f

/** Opacità relativa richiesta da Augusto; lo SVG guida la curva, non una tinta fissa. */
internal const val BottomScrimOpacity = 0.85f
