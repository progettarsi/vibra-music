/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player.REPEAT_MODE_ALL
import androidx.media3.common.Player.REPEAT_MODE_OFF
import androidx.media3.common.Player.REPEAT_MODE_ONE
import app.vibra.domain.playback.PlaybackFacade
import app.vibra.metadata.MetadataEnrichmentRegistry
import app.vibra.playback.QueueEntry
import app.vibra.player.SongCovers
import app.vibra.player.resolvePreferredCoverUrl
import app.vibra.ui.components.EdgePosition
import app.vibra.ui.components.LocalMetadataEnrichment
import app.vibra.ui.components.LocalVibraBlurStack
import app.vibra.ui.components.LocalVibraSecondarySharedBlur
import app.vibra.ui.components.LocalVibraSharedBlur
import app.vibra.ui.components.MarqueeScroll
import app.vibra.ui.components.ProvideVibraBlurStack
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.VibraEdgeFade
import app.vibra.ui.components.VibraElevation
import app.vibra.ui.components.VibraGlassRole
import app.vibra.ui.components.VibraMarquee
import app.vibra.ui.components.rememberQuantizedEdgeBlur
import app.vibra.ui.components.rememberVibraSharedBlurLayer
import app.vibra.ui.components.vibraGlassSurface
import app.vibra.ui.components.vibraOuterShadow
import app.vibra.ui.components.vibraSharedBlurSource
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.LiquidSheetState
import app.vibra.ui.motion.LiquidSpeed
import app.vibra.ui.motion.clickable
import app.vibra.ui.motion.combinedClickable
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.motion.reorderWobble
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraTheme
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.ui.player.QueueDragInfo
import moe.rukamori.archivetune.ui.player.logicalDragDestinationFor
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

internal class QueueSections(
    val current: QueueEntry?,
    val requested: List<QueueEntry>,
    val upcoming: List<QueueEntry>,
)

internal fun queueSections(rows: List<QueueEntry>, index: Int, uid: Long?): QueueSections {
    // Drag previews can move the selected occurrence before the service commits the order.
    val at =
        when {
            uid == null -> -1
            rows.getOrNull(index)?.uid == uid -> index
            else -> rows.indexOfFirst { it.uid == uid }
        }
    if (at < 0) return QueueSections(null, emptyList(), emptyList())
    var end = at + 1
    while (end < rows.size && rows[end].metadata.userQueued) end++
    return QueueSections(rows[at], rows.subList(at + 1, end), rows.subList(end, rows.size))
}

/**
 * Redesigned Queue overlay sitting directly over the player's blurred cover backdrop:
 * - Full-bleed scrollable queue list extending behind both the persistent Player TopBar and the
 *   floating `Shuffle · Repeat · Sleep Timer` action row
 * - Shares `playerHazeState` (`zIndex = 2f`, zero nested HazeState) so both edge blur strips and
 *   the floating controls (`15 + 20 = 35 dp` stacked blur via [ProvideVibraBlurStack]) refract
 *   both the player backdrop and scrolling queue rows in a single GPU pass
 * - DP-calibrated top & bottom `DstIn` fades with zero-alpha edge buffers so rows dissolve
 *   completely before reaching either viewport boundary
 * - Clean, gap-free drag-to-reorder preserving the tactile wobble animation
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VibraQueuePanel(
    connection: PlaybackFacade,
    nowPlaying: NowPlaying,
    queueSheet: LiquidSheetState,
    openProgress: () -> Float,
    bottomControlsInset: Dp,
    shown: () -> Boolean,
    modifier: Modifier = Modifier,
    currentArtworkUrl: String? = null,
    titleScroll: MarqueeScroll? = null,
    onTopEdgeFractionChange: (Float) -> Unit = {},
) {
    val resources = LocalResources.current
    val haptics = rememberVibraHaptics()
    val toastHost = app.vibra.ui.components.LocalVibraToastHost.current
    val enrichmentRegistry = LocalMetadataEnrichment.current
    val queueWindows by connection.queueRows.collectAsStateWithLifecycle()
    val currentIndex by connection.currentWindowIndex.collectAsStateWithLifecycle()
    val queueTitle by connection.queueTitle.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val pullToClose = remember(queueSheet) { PullToCloseConnection(queueSheet) }

    var visibleWindows by remember { mutableStateOf(queueWindows) }
    var dragBuffer by remember { mutableStateOf<ArrayList<QueueEntry>?>(null) }
    var dragIndexByUid by remember { mutableStateOf<HashMap<Long, Int>?>(null) }
    var dragRevision by remember { mutableIntStateOf(0) }
    var drag by remember { mutableStateOf<QueueDragInfo?>(null) }

    val reorderState =
        rememberReorderableLazyListState(lazyListState = listState) { from, to ->
            val fromUid = from.key as? Long ?: return@rememberReorderableLazyListState
            val toUid = to.key as? Long ?: return@rememberReorderableLazyListState
            val buffer =
                dragBuffer ?: ArrayList(visibleWindows).also { created ->
                    dragBuffer = created
                    visibleWindows = created
                }
            val indexMap =
                dragIndexByUid ?: HashMap<Long, Int>(buffer.size * 4 / 3 + 1).also { created ->
                    buffer.forEachIndexed { idx, entry -> created[entry.uid] = idx }
                    dragIndexByUid = created
                }
            val fromIndex = indexMap[fromUid] ?: return@rememberReorderableLazyListState
            val toIndex = indexMap[toUid] ?: return@rememberReorderableLazyListState
            if (fromIndex == toIndex) return@rememberReorderableLazyListState
            val draggedUid = drag?.draggedItemUid ?: buffer[fromIndex].uid
            // Shift in place via set() only (zero O(N) list copy, zero ArrayList modCount bump
            // so existing subList views remain safe until recomposition reads dragRevision).
            val moved = buffer[fromIndex]
            if (fromIndex < toIndex) {
                for (i in fromIndex until toIndex) {
                    val shifted = buffer[i + 1]
                    buffer[i] = shifted
                    indexMap[shifted.uid] = i
                }
            } else {
                for (i in fromIndex downTo toIndex + 1) {
                    val shifted = buffer[i - 1]
                    buffer[i] = shifted
                    indexMap[shifted.uid] = i
                }
            }
            buffer[toIndex] = moved
            indexMap[moved.uid] = toIndex
            drag = QueueDragInfo(draggedUid, logicalDragDestinationFor(buffer, toIndex))
            dragRevision++
            haptics.tick()
        }

    LaunchedEffect(queueWindows, reorderState.isAnyItemDragging) {
        if (reorderState.isAnyItemDragging) return@LaunchedEffect
        drag?.let { completed ->
            drag = null
            if (connection.commitLogicalDrag(queueWindows, completed)) {
                haptics.gestureEnd()
                return@LaunchedEffect
            }
        }
        dragBuffer = null
        dragIndexByUid = null
        visibleWindows = queueWindows
    }

    val currentUid = queueWindows.getOrNull(currentIndex)?.uid
    val sections = remember(visibleWindows, dragRevision, currentIndex, currentUid) {
        queueSections(visibleWindows, currentIndex, currentUid)
    }
    val currentEntry = sections.current
    val userQueuedEntries = sections.requested
    val contextEntries = sections.upcoming

    val onRemoveEntry: (QueueEntry) -> Boolean = { window ->
        val removal = connection.removeQueueEntries(listOf(window))
        if (removal != null) {
            haptics.confirm()
            if (toastHost != null) {
                toastHost.show(
                    text = resources.getString(R.string.vibra_removed_from_queue, window.metadata.title),
                    iconRes = VibraIcons.Trash,
                    actionLabel = resources.getString(R.string.undo),
                    onAction = { connection.restoreQueueItems(removal) },
                    onDismissed = { connection.discardQueueRemoval(removal) },
                )
            } else {
                connection.discardQueueRemoval(removal)
            }
            true
        } else {
            false
        }
    }

    val onClearUserQueue: () -> Unit = {
        if (userQueuedEntries.isNotEmpty()) {
            val entriesToRemove = userQueuedEntries.toList()
            val removal = connection.removeQueueEntries(entriesToRemove)
            if (removal != null) {
                haptics.confirm()
                if (toastHost != null) {
                    toastHost.show(
                        text = resources.getString(R.string.vibra_queue_cleared),
                        iconRes = VibraIcons.Trash,
                        actionLabel = resources.getString(R.string.undo),
                        onAction = { connection.restoreQueueItems(removal) },
                        onDismissed = { connection.discardQueueRemoval(removal) },
                    )
                } else {
                    connection.discardQueueRemoval(removal)
                }
            }
        }
    }

    val density = LocalDensity.current
    val statusTop = rememberStableStatusBarTopDp()
    val topBarInset = statusTop + PlayerTopBarTotalHeight
    val topFadeEnd = topBarInset + QueueTopFadeExtra
    val topZeroEnd = maxOf(statusTop + 14.dp, 18.dp)
    val topFadeRampPx = with(density) { 28.dp.toPx() }
    val bottomFadePxTarget = with(density) { QueueBottomFadeHeight.toPx() }
    val bottomFadeRampPx = with(density) { 28.dp.toPx() }
    val actionRisePx = with(density) { 28.dp.toPx() }

    // Continuous scroll-driven top & bottom edge fades & blurs (zero recompositions during scroll,
    // zero GPU work at rest when items don't enter either edge zone).
    val topEdgeFractionState =
        remember(listState, topFadeRampPx) {
            derivedStateOf {
                if (listState.firstVisibleItemIndex > 0) {
                    1f
                } else {
                    (listState.firstVisibleItemScrollOffset / topFadeRampPx).coerceIn(0f, 1f)
                }
            }
        }
    val bottomEdgeFractionState =
        remember(listState, bottomFadePxTarget, bottomFadeRampPx) {
            derivedStateOf {
                val info = listState.layoutInfo
                val last = info.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf 0f
                if (listState.canScrollForward) return@derivedStateOf 1f
                val viewportH = info.viewportSize.height.toFloat()
                if (viewportH <= 0f) return@derivedStateOf 0f
                val lastBottom = (last.offset - info.viewportStartOffset + last.size).toFloat()
                val fadeZoneStart = viewportH - minOf(bottomFadePxTarget, viewportH * 0.48f)
                ((lastBottom - fadeZoneStart) / bottomFadeRampPx).coerceIn(0f, 1f)
            }
        }
    val latestOnTopEdgeChange by rememberUpdatedState(onTopEdgeFractionChange)
    LaunchedEffect(topEdgeFractionState) {
        snapshotFlow { topEdgeFractionState.value }.collect { latestOnTopEdgeChange(it) }
    }
    DisposableEffect(Unit) {
        onDispose { latestOnTopEdgeChange(0f) }
    }

    val queueSharedBlur = rememberVibraSharedBlurLayer("PlayerQueue", minCaptureIntervalMs = 32L)
    val blurStack = LocalVibraBlurStack.current
    val isClosingQueue = { !queueSheet.isDragging && queueSheet.target < 0.5f }
    val overlayEdgeAlpha = { QueueTransitionMath.listContentAlpha(openProgress(), isClosingQueue()) }

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .navigationBarsPadding()
                .padding(bottom = bottomControlsInset),
    ) {
        // Outer edge-dissolve fades ONLY the sharp drawn copy via strip-only saveLayer while the inner
        // vibraSharedBlurSource captures 100% full-opacity rows into queueSharedBlur.
        val contentLayer = rememberGraphicsLayer()
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val topEndPx = minOf(topFadeEnd.toPx(), size.height * 0.45f).coerceAtLeast(1f).roundToInt().toFloat()
                        val zeroStop = (topZeroEnd.toPx() / topEndPx).coerceIn(0.08f, 0.50f)
                        val midStop = ((statusTop + 34.dp).toPx() / topEndPx).coerceIn(zeroStop + 0.04f, 0.70f)
                        val lowerStop = ((statusTop + 56.dp).toPx() / topEndPx).coerceIn(midStop + 0.04f, 0.85f)
                        val softStop = ((statusTop + 82.dp).toPx() / topEndPx).coerceIn(lowerStop + 0.04f, 0.96f)
                        val topFadeSize = Size(size.width, topEndPx)
                        val topRect = Rect(0f, 0f, size.width, topEndPx)
                        val fullTopFadeBrush =
                            Brush.verticalGradient(
                                0.00f to Color.Transparent,
                                zeroStop to Color.Transparent,
                                midStop to Color.White.copy(alpha = 0.12f),
                                lowerStop to Color.White.copy(alpha = 0.42f),
                                softStop to Color.White.copy(alpha = 0.78f),
                                1.00f to Color.White,
                                startY = 0f,
                                endY = topEndPx,
                            )
                        var lastTopAlpha = Float.NaN
                        var cachedRampTopBrush: Brush? = null

                        // Deep bottom fade across the floating-buttons zone with a zero-alpha buffer
                        // before the bottom boundary so clipped rows can never peek through.
                        val bottomFadePx = minOf(QueueBottomFadeHeight.toPx(), size.height * 0.48f).coerceAtLeast(1f)
                        val bottomStartY = (size.height - bottomFadePx).coerceAtLeast(0f).roundToInt().toFloat()
                        val safeBottomStartY = bottomStartY.coerceAtLeast(topEndPx)
                        val bottomTopLeft = Offset(0f, safeBottomStartY)
                        val bottomFadeSize = Size(size.width, (size.height - safeBottomStartY).coerceAtLeast(0f))
                        val bottomRect = Rect(0f, safeBottomStartY, size.width, size.height)
                        val fullBottomFadeBrush =
                            Brush.verticalGradient(
                                0.00f to Color.White,
                                0.22f to Color.White.copy(alpha = 0.90f),
                                0.44f to Color.White.copy(alpha = 0.62f),
                                0.62f to Color.White.copy(alpha = 0.30f),
                                0.76f to Color.White.copy(alpha = 0.09f),
                                0.86f to Color.Transparent,
                                1.00f to Color.Transparent,
                                startY = safeBottomStartY,
                                endY = size.height,
                            )
                        var lastBottomAlpha = Float.NaN
                        var cachedRampBottomBrush: Brush? = null
                        val layerPaint = Paint()

                        onDrawWithContent {
                            val topAlpha = topEdgeFractionState.value
                            val bottomAlpha = bottomEdgeFractionState.value
                            val needsFade =
                                QueueTransitionMath.shouldApplyEdgeMask(
                                    openProgress = openProgress(),
                                    isClosing = isClosingQueue(),
                                    topEdgeFraction = topAlpha,
                                    bottomEdgeFraction = bottomAlpha,
                                )
                            if (!needsFade || size.width < 1f || size.height < 1f) {
                                drawContent()
                                return@onDrawWithContent
                            }

                            contentLayer.record { this@onDrawWithContent.drawContent() }
                            val hasTop = topAlpha > 0.005f
                            val hasBottom = bottomAlpha > 0.005f
                            val midTop = if (hasTop) topEndPx else 0f
                            val midBottom = if (hasBottom) safeBottomStartY else size.height
                            if (midBottom > midTop) {
                                clipRect(left = 0f, top = midTop, right = size.width, bottom = midBottom) {
                                    drawLayer(contentLayer)
                                }
                            }
                            if (hasTop && topEndPx > 0f) {
                                val topBrush =
                                    if (topAlpha >= 0.999f) {
                                        fullTopFadeBrush
                                    } else if (cachedRampTopBrush != null && topAlpha == lastTopAlpha) {
                                        cachedRampTopBrush!!
                                    } else {
                                        Brush.verticalGradient(
                                            0.00f to Color.White.copy(alpha = 1f - topAlpha),
                                            zeroStop to Color.White.copy(alpha = 1f - topAlpha),
                                            midStop to Color.White.copy(alpha = 1f - topAlpha * 0.88f),
                                            lowerStop to Color.White.copy(alpha = 1f - topAlpha * 0.58f),
                                            softStop to Color.White.copy(alpha = 1f - topAlpha * 0.22f),
                                            1.00f to Color.White,
                                            startY = 0f,
                                            endY = topEndPx,
                                        ).also {
                                            lastTopAlpha = topAlpha
                                            cachedRampTopBrush = it
                                        }
                                    }
                                drawContext.canvas.saveLayer(topRect, layerPaint)
                                try {
                                    clipRect(left = 0f, top = 0f, right = size.width, bottom = topEndPx) {
                                        drawLayer(contentLayer)
                                        drawRect(
                                            brush = topBrush,
                                            topLeft = Offset.Zero,
                                            size = topFadeSize,
                                            blendMode = BlendMode.DstIn,
                                        )
                                    }
                                } finally {
                                    drawContext.canvas.restore()
                                }
                            }
                            if (hasBottom && size.height > safeBottomStartY) {
                                val bottomBrush =
                                    if (bottomAlpha >= 0.999f) {
                                        fullBottomFadeBrush
                                    } else if (cachedRampBottomBrush != null && bottomAlpha == lastBottomAlpha) {
                                        cachedRampBottomBrush!!
                                    } else {
                                        Brush.verticalGradient(
                                            0.00f to Color.White,
                                            0.22f to Color.White.copy(alpha = 1f - bottomAlpha * 0.10f),
                                            0.44f to Color.White.copy(alpha = 1f - bottomAlpha * 0.38f),
                                            0.62f to Color.White.copy(alpha = 1f - bottomAlpha * 0.70f),
                                            0.76f to Color.White.copy(alpha = 1f - bottomAlpha * 0.91f),
                                            0.86f to Color.White.copy(alpha = 1f - bottomAlpha),
                                            1.00f to Color.White.copy(alpha = 1f - bottomAlpha),
                                            startY = safeBottomStartY,
                                            endY = size.height,
                                        ).also {
                                            lastBottomAlpha = bottomAlpha
                                            cachedRampBottomBrush = it
                                        }
                                    }
                                drawContext.canvas.saveLayer(bottomRect, layerPaint)
                                try {
                                    clipRect(left = 0f, top = safeBottomStartY, right = size.width, bottom = size.height) {
                                        drawLayer(contentLayer)
                                        drawRect(
                                            brush = bottomBrush,
                                            topLeft = bottomTopLeft,
                                            size = bottomFadeSize,
                                            blendMode = BlendMode.DstIn,
                                        )
                                    }
                                } finally {
                                    drawContext.canvas.restore()
                                }
                            }
                        }
                    },
        ) {
            LazyColumn(
                state = listState,
                modifier =
                    Modifier
                        .fillMaxSize()
                        .vibraSharedBlurSource(
                            layer = queueSharedBlur,
                            enabled = { QueueTransitionMath.listContentAlpha(openProgress(), isClosingQueue()) > 0.005f },
                            frozen = { queueSheet.isDragging },
                        ).nestedScroll(pullToClose),
                contentPadding =
                    PaddingValues(
                        start = VibraDimens.Gutter,
                        end = VibraDimens.Gutter,
                        top = topBarInset + 8.dp,
                        bottom = QueueBottomContentPadding,
                    ),
            ) {
                if (currentEntry != null) {
                    item(key = "header_now_playing", contentType = "section_header") {
                        QueueSectionHeader(
                            title = stringResource(R.string.vibra_now_playing),
                            topPadding = 2.dp,
                            modifier = Modifier.queueCascade(openProgress, isClosingQueue, rank = 0),
                        )
                    }
                    item(key = "now_playing_card_${currentEntry.uid}", contentType = "now_playing") {
                        val nowPlayingArtworkUrl =
                            resolveQueueNowPlayingArtworkUrl(
                                entryMetadata = currentEntry.metadata,
                                resolvedNowPlayingMetadata = nowPlaying.metadata,
                                activePlayerCoverUrl = currentArtworkUrl,
                                enrichmentRegistry = enrichmentRegistry,
                            )
                        NowPlayingGlassCard(
                            entry = currentEntry,
                            artworkUrl = nowPlayingArtworkUrl,
                            openProgress = openProgress,
                            isClosing = isClosingQueue,
                            titleScroll = titleScroll,
                        )
                    }
                }

                if (userQueuedEntries.isNotEmpty()) {
                    item(key = "header_user_queue", contentType = "section_header") {
                        QueueSectionHeader(
                            title = stringResource(R.string.vibra_next_in_queue),
                            actionLabel = stringResource(R.string.vibra_clear),
                            onActionClick = onClearUserQueue,
                            topPadding = 20.dp,
                            modifier = Modifier.queueCascade(openProgress, isClosingQueue, rank = 1),
                        )
                    }
                    items(
                        count = userQueuedEntries.size,
                        key = { idx -> userQueuedEntries[idx].uid },
                        contentType = { "queue_row" },
                    ) { idx ->
                        val entry = userQueuedEntries[idx]
                        ReorderableItem(reorderState, key = entry.uid) { isDragging ->
                            QueueGlassRow(
                                window = entry,
                                isDragging = isDragging,
                                modifier =
                                    Modifier
                                        .padding(vertical = 1.dp)
                                        .zIndex(if (isDragging) 10f else 0f)
                                        .queueCascade(openProgress, isClosingQueue, rank = (idx + 2).coerceAtMost(8))
                                        .reorderWobble(
                                            active = reorderState.isAnyItemDragging && !isDragging,
                                            seed = idx,
                                        ),
                                onClick = {
                                    haptics.press()
                                    connection.seekToEntry(entry.uid)
                                },
                                onRemove = { onRemoveEntry(entry) },
                                dragHandleModifier =
                                    Modifier.draggableHandle(
                                        onDragStarted = { haptics.longPress() },
                                    ),
                            )
                        }
                    }
                }

                if (contextEntries.isNotEmpty()) {
                    val baseRank = (if (userQueuedEntries.isNotEmpty()) userQueuedEntries.size + 2 else 1).coerceAtMost(6)
                    item(key = "header_context_queue", contentType = "section_header") {
                        val label =
                            queueTitle
                                ?.takeIf { it.isNotBlank() }
                                ?.let { stringResource(R.string.vibra_queue_next_from, it) }
                                ?: stringResource(R.string.vibra_queue_next)
                        QueueSectionHeader(
                            title = label,
                            topPadding = 20.dp,
                            modifier = Modifier.queueCascade(openProgress, isClosingQueue, rank = baseRank),
                        )
                    }
                    items(
                        count = contextEntries.size,
                        key = { idx -> contextEntries[idx].uid },
                        contentType = { "queue_row" },
                    ) { idx ->
                        val entry = contextEntries[idx]
                        ReorderableItem(reorderState, key = entry.uid) { isDragging ->
                            QueueGlassRow(
                                window = entry,
                                isDragging = isDragging,
                                modifier =
                                    Modifier
                                        .padding(vertical = 1.dp)
                                        .zIndex(if (isDragging) 10f else 0f)
                                        .queueCascade(openProgress, isClosingQueue, rank = (baseRank + 1 + idx).coerceAtMost(9))
                                        .reorderWobble(
                                            active = reorderState.isAnyItemDragging && !isDragging,
                                            seed = idx + 100,
                                        ),
                                onClick = {
                                    haptics.press()
                                    connection.seekToEntry(entry.uid)
                                },
                                onRemove = { onRemoveEntry(entry) },
                                dragHandleModifier =
                                    Modifier.draggableHandle(
                                        onDragStarted = { haptics.longPress() },
                                    ),
                            )
                        }
                    }
                }
            }
        }

        // Unified VIBRA v2 top & bottom progressive scroll blur sampling queueSharedBlur
        // (2-band graduated optical blur on API 33+ HIGH, downscaled masked blur on LOW, Haze fallback on API < 31).
        androidx.compose.runtime.CompositionLocalProvider(LocalVibraSharedBlur provides queueSharedBlur) {
            VibraEdgeFade(
                edge = EdgePosition.Top,
                height = topFadeEnd,
                backColor = blurStack.backgroundColor,
                visibilityAlpha = { topEdgeFractionState.value * overlayEdgeAlpha() },
                topScrimAlphaScale = 0f,
                enableBlur = true,
                fadeOuterEdge = true,
                modifier = Modifier.align(Alignment.TopCenter),
            )
            VibraEdgeFade(
                edge = EdgePosition.Bottom,
                height = QueueBottomBlurHeight,
                backColor = blurStack.backgroundColor,
                visibilityAlpha = { bottomEdgeFractionState.value * overlayEdgeAlpha() },
                bottomScrimAlphaScale = 0f,
                enableBlur = true,
                fadeOuterEdge = true,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
        // Floating Shuffle · Repeat · Sleep Timer buttons composite BOTH the live parent
        // playerSharedBlur (100% opaque luminous ArtworkAtmosphere) AND synchronized
        // queueSharedBlur (scrolling queue rows over transparent background) with stacked
        // optical blur (bottomEdgeBlur + SurfaceBlur) so they refract cleanly over VibraEdgeFade.
        val bottomEdgeBlur =
            rememberQuantizedEdgeBlur { bottomEdgeFractionState.value * overlayEdgeAlpha() }
        androidx.compose.runtime.CompositionLocalProvider(LocalVibraSecondarySharedBlur provides queueSharedBlur) {
            ProvideVibraBlurStack(addedBlur = bottomEdgeBlur) {
                QueueActionRow(
                    nowPlaying = nowPlaying,
                    connection = connection,
                    shown = shown,
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .graphicsLayer {
                                val eased = QueueTransitionMath.actionRowAlpha(openProgress(), isClosingQueue())
                                alpha = eased
                                translationY = (1f - eased) * actionRisePx * 0.5f
                            }.padding(bottom = 14.dp),
                )
            }
        }
    }
}

/**
 * Pure, JVM-testable choreography for the Queue overlay so list rows & headers never double up
 * against the Player's flying cover/title/artist during open or close:
 * - Opening (`0f -> 1f`): list stays strictly invisible (`0f`) while `openProgress <= 0.78f`
 *   (cover/title translation phase), then fades in cleanly over `0.78f..1.00f`.
 * - Closing (`1f -> 0f`): list fades out FIRST over `1.00f -> 0.72f` before the Player's
 *   cover/title glide back to center.
 */
internal object QueueTransitionMath {
    const val OPEN_REVEAL_START: Float = 0.78f
    const val CLOSE_HIDE_END: Float = 0.72f
    const val FLYING_TITLE_FADE_START: Float = 0.54f
    const val FLYING_TITLE_FADE_END: Float = 0.76f

    fun listContentAlpha(
        openProgress: Float,
        isClosing: Boolean,
    ): Float {
        val p = openProgress.coerceIn(0f, 1f)
        val threshold = if (isClosing) CLOSE_HIDE_END else OPEN_REVEAL_START
        if (p <= threshold) return 0f
        val normalized = ((p - threshold) / (1f - threshold)).coerceIn(0f, 1f)
        return smootherstep(normalized)
    }

    fun rowAlpha(
        openProgress: Float,
        isClosing: Boolean,
        rank: Int,
    ): Float {
        val p = openProgress.coerceIn(0f, 1f)
        if (isClosing) {
            return listContentAlpha(p, isClosing = true)
        }
        val stagger = (rank.coerceIn(0, 8) * 0.012f)
        val start = (OPEN_REVEAL_START + stagger).coerceAtMost(0.88f)
        if (p <= start) return 0f
        val normalized = ((p - start) / (1f - start)).coerceIn(0f, 1f)
        return smootherstep(normalized)
    }

    fun actionRowAlpha(
        openProgress: Float,
        isClosing: Boolean,
    ): Float {
        val p = openProgress.coerceIn(0f, 1f)
        val threshold = if (isClosing) CLOSE_HIDE_END else 0.76f
        if (p <= threshold) return 0f
        return smootherstep(((p - threshold) / (1f - threshold)).coerceIn(0f, 1f))
    }

    /** Opacity of the Player's flying title/artist during Queue open/close (strictly 0 by 0.76f). */
    fun flyingPlayerTitleAlpha(openProgress: Float): Float {
        val p = openProgress.coerceIn(0f, 1f)
        if (p <= FLYING_TITLE_FADE_START) return 1f
        if (p >= FLYING_TITLE_FADE_END) return 0f
        val t = (p - FLYING_TITLE_FADE_START) / (FLYING_TITLE_FADE_END - FLYING_TITLE_FADE_START)
        return 1f - smootherstep(t)
    }

    /**
     * Single source of truth gating BOTH `CompositingStrategy.Offscreen` and `BlendMode.DstIn`
     * edge fade draws so `DstIn` never executes directly against the parent Player backdrop while
     * the Queue list is still hidden during opening/closing.
     */
    fun shouldApplyEdgeMask(
        openProgress: Float,
        isClosing: Boolean,
        topEdgeFraction: Float,
        bottomEdgeFraction: Float,
    ): Boolean =
        listContentAlpha(openProgress, isClosing) > 0.005f &&
            (topEdgeFraction > 0.005f || bottomEdgeFraction > 0.005f)
}

/** Layer-phase entrance/exit for Queue headers & rows synchronized after cover/title flight (zero recomposition). */
private fun Modifier.queueCascade(
    openProgress: () -> Float,
    isClosing: () -> Boolean,
    rank: Int,
): Modifier =
    graphicsLayer {
        val eased = QueueTransitionMath.rowAlpha(openProgress(), isClosing(), rank)
        alpha = eased
        translationY = (1f - eased) * 10.dp.toPx()
    }

@Composable
private fun QueueSectionHeader(
    title: String,
    topPadding: Dp,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(top = topPadding, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false).semantics { heading() },
        )
        if (actionLabel != null && onActionClick != null) {
            Text(
                text = actionLabel,
                style = MaterialTheme.typography.bodyMedium,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = PlayerGlassTokens.MutedInk,
                modifier =
                    Modifier
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onActionClick)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

/**
 * Resolves the artwork URL for the Queue's "Now Playing" card so it matches
 * [PlayerUnifiedTopBar] (when Lyrics are open) using priority: album cover > video cover.
 */
internal fun resolveQueueNowPlayingArtworkUrl(
    entryMetadata: MediaMetadata,
    resolvedNowPlayingMetadata: MediaMetadata?,
    activePlayerCoverUrl: String? = null,
    peekEnrichedAlbumUrl: (albumKey: String?, albumAlias: String?) -> String? = { _, _ -> null },
    peekCachedSongCover: (mediaId: String) -> String? = SongCovers::cached,
): String? {
    val matchesActive = resolvedNowPlayingMetadata?.id == entryMetadata.id
    if (matchesActive) {
        val preferred =
            resolvePreferredCoverUrl(
                metadata = resolvedNowPlayingMetadata,
                peekEnrichedAlbumUrl = peekEnrichedAlbumUrl,
                fallbackUrl = activePlayerCoverUrl ?: entryMetadata.thumbnailUrl,
                peekCachedSongCover = peekCachedSongCover,
            )
        if (!activePlayerCoverUrl.isNullOrBlank() &&
            preferred == resolvedNowPlayingMetadata?.thumbnailUrl
        ) {
            return activePlayerCoverUrl
        }
        return preferred
    }
    return resolvePreferredCoverUrl(
        metadata = entryMetadata,
        peekEnrichedAlbumUrl = peekEnrichedAlbumUrl,
        fallbackUrl = entryMetadata.thumbnailUrl,
        peekCachedSongCover = peekCachedSongCover,
    )
}

internal fun resolveQueueNowPlayingArtworkUrl(
    entryMetadata: MediaMetadata,
    resolvedNowPlayingMetadata: MediaMetadata?,
    activePlayerCoverUrl: String? = null,
    enrichmentRegistry: MetadataEnrichmentRegistry?,
): String? =
    resolveQueueNowPlayingArtworkUrl(
        entryMetadata = entryMetadata,
        resolvedNowPlayingMetadata = resolvedNowPlayingMetadata,
        activePlayerCoverUrl = activePlayerCoverUrl,
        peekEnrichedAlbumUrl = { albumKey, albumAlias -> enrichmentRegistry?.peekImageUrl(albumKey, albumAlias) },
    )

@Composable
private fun NowPlayingGlassCard(
    entry: QueueEntry,
    artworkUrl: String?,
    openProgress: () -> Float,
    isClosing: () -> Boolean,
    titleScroll: MarqueeScroll? = null,
) {
    val metadata = entry.metadata
    val radii = app.vibra.ui.theme.LocalVibraRadii.current
    val shape = radii.glassCardShape
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    val t = QueueTransitionMath.listContentAlpha(openProgress(), isClosing())
                    alpha = t
                    translationY = (1f - t) * 8.dp.toPx()
                }.vibraGlassSurface(
                    shape = shape,
                    blurRadius = VibraBlurTokens.SurfaceBlur,
                    role = VibraGlassRole.Content,
                ).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VibraArtwork(
            url = artworkUrl,
            shape = radii.glassThumbShape,
            sizePx = SmallArtworkPx,
            entityKey = metadata.id,
            modifier = Modifier.size(44.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            VibraMarquee(
                text = metadata.title,
                style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp),
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                scroll = titleScroll,
                follow = titleScroll != null,
                driveWhenIdle = true,
                paused = { openProgress() < 0.05f },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = metadata.artists.joinToString { it.name },
                style = MaterialTheme.typography.bodySmall,
                fontSize = 13.sp,
                color = PlayerGlassTokens.SecondaryInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(12.dp))
        OutlinedCookieIndicator(size = 26.dp, color = Color.White)
    }
}

/**
 * Pure, JVM-testable kinematics for Queue row swipe-to-remove:
 * - Red danger capsule emerges strictly from the right edge (never bleeding behind the transparent row)
 * - Trash icon fades, scales, and slides smoothly in from the right side, with an armed pop past threshold
 * - Non-saveable state guarantees re-added / undone songs with the same `uid` always start settled at `0f`
 */
internal object QueueSwipeMath {
    const val THRESHOLD_FRACTION: Float = 0.34f
    const val POST_THRESHOLD_RESISTANCE: Float = 0.84f
    const val HYSTERESIS_FACTOR: Float = 0.86f
    const val ICON_BASE_SCALE_MIN: Float = 0.48f
    const val ICON_ARMED_SCALE_BOOST: Float = 0.16f
    const val ICON_ARMED_TILT_DEG: Float = -8f

    fun commitThresholdPx(
        rowWidthPx: Float,
        minPx: Float,
        maxPx: Float,
    ): Float {
        if (rowWidthPx <= 0f) return minPx
        return (rowWidthPx * THRESHOLD_FRACTION).coerceIn(minPx, maxPx)
    }

    fun applyDragDelta(
        currentOffsetPx: Float,
        deltaPx: Float,
        rowWidthPx: Float,
        thresholdPx: Float,
    ): Float {
        val maxPull = rowWidthPx.coerceAtLeast(thresholdPx)
        val effectiveDelta =
            if (deltaPx < 0f && -currentOffsetPx > thresholdPx) {
                deltaPx * POST_THRESHOLD_RESISTANCE
            } else {
                deltaPx
            }
        return (currentOffsetPx + effectiveDelta).coerceIn(-maxPull, 0f)
    }

    fun shouldCommitDismiss(
        offsetPx: Float,
        velocityPxPerSec: Float,
        thresholdPx: Float,
        flingVelocityPxPerSec: Float,
        minFlingDistancePx: Float,
    ): Boolean {
        val dragPx = (-offsetPx).coerceAtLeast(0f)
        if (dragPx >= thresholdPx) return true
        return velocityPxPerSec <= -flingVelocityPxPerSec && dragPx >= minFlingDistancePx
    }

    fun revealWidthPx(
        dragPx: Float,
        gapPx: Float,
    ): Float {
        if (dragPx <= 0f) return 0f
        val effectiveGap = if (gapPx <= 0f) 0f else gapPx * (dragPx / (gapPx * 4f)).coerceIn(0f, 1f)
        return (dragPx - effectiveGap).coerceAtLeast(0f)
    }

    fun revealAlpha(
        dragPx: Float,
        thresholdPx: Float,
    ): Float {
        if (dragPx <= 0f) return 0f
        val ramp = (thresholdPx * 0.35f).coerceAtLeast(1f)
        return smootherstep((dragPx / ramp).coerceIn(0f, 1f))
    }

    fun iconAlpha(
        dragPx: Float,
        startPx: Float,
        fullPx: Float,
    ): Float {
        if (dragPx <= startPx) return 0f
        val span = (fullPx - startPx).coerceAtLeast(1f)
        return smootherstep(((dragPx - startPx) / span).coerceIn(0f, 1f))
    }

    fun iconScale(
        dragPx: Float,
        startPx: Float,
        fullPx: Float,
        armedProgress: Float,
    ): Float {
        val t = iconAlpha(dragPx, startPx, fullPx)
        val base = ICON_BASE_SCALE_MIN + (1f - ICON_BASE_SCALE_MIN) * t
        return base + ICON_ARMED_SCALE_BOOST * armedProgress.coerceIn(0f, 1f)
    }

    fun iconSlideOffsetPx(
        dragPx: Float,
        startPx: Float,
        fullPx: Float,
        maxSlidePx: Float,
    ): Float {
        val t = iconAlpha(dragPx, startPx, fullPx)
        return (1f - t) * maxSlidePx
    }

    fun iconCenterFromRightPx(
        revealWidthPx: Float,
        restingInsetPx: Float,
    ): Float {
        if (revealWidthPx <= 0f) return 0f
        val halfReveal = revealWidthPx * 0.5f
        val extra = (revealWidthPx - restingInsetPx * 2f).coerceAtLeast(0f) * 0.14f
        return minOf(halfReveal, restingInsetPx + extra)
    }

    fun rowSwipeAlpha(
        dragPx: Float,
        rowWidthPx: Float,
    ): Float {
        if (rowWidthPx <= 0f || dragPx <= 0f) return 1f
        val fraction = (dragPx / rowWidthPx).coerceIn(0f, 1f)
        if (fraction <= 0.55f) return 1f
        val t = ((fraction - 0.55f) / 0.45f).coerceIn(0f, 1f)
        return (1f - smootherstep(t) * 0.85f).coerceIn(0f, 1f)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QueueGlassRow(
    window: QueueEntry,
    isDragging: Boolean,
    onClick: () -> Unit,
    onRemove: () -> Boolean,
    modifier: Modifier = Modifier,
    dragHandleModifier: Modifier = Modifier,
) {
    val metadata = window.metadata
    val haptics = rememberVibraHaptics()
    val reducedMotion = rememberReducedMotion()
    val scope = rememberCoroutineScope()
    val latestOnRemove by rememberUpdatedState(onRemove)
    val density = LocalDensity.current

    // Non-saveable swipe state keyed strictly on `window.uid`:
    // when an entry is removed and later restored (Undo) with the same uid, it always starts
    // fresh and settled at 0f instead of restoring a stale EndToStart state.
    val offsetPx = remember(window.uid) { Animatable(0f) }
    val collapseFactor = remember(window.uid) { Animatable(1f) }
    val exitFade = remember(window.uid) { Animatable(1f) }
    var rowWidthPx by remember(window.uid) { mutableFloatStateOf(0f) }
    var dragAccumulatorPx by remember(window.uid) { mutableFloatStateOf(0f) }
    var isDismissing by remember(window.uid) { mutableStateOf(false) }
    var isArmed by remember(window.uid) { mutableStateOf(false) }

    val armedProgressState =
        animateFloatAsState(
            targetValue = if (isArmed) 1f else 0f,
            animationSpec = Liquid.spatial(LiquidSpeed.Fast),
            label = "queueSwipeArmed",
        )

    LaunchedEffect(isDragging) {
        if (isDragging && !isDismissing && offsetPx.value != 0f) {
            isArmed = false
            dragAccumulatorPx = 0f
            offsetPx.snapTo(0f)
        }
    }

    val minThresholdPx = with(density) { 96.dp.toPx() }
    val maxThresholdPx = with(density) { 156.dp.toPx() }
    val flingVelocityPx = with(density) { 820.dp.toPx() }
    val minFlingDistancePx = with(density) { 36.dp.toPx() }
    val revealGapPx = with(density) { 8.dp.toPx() }
    val iconStartPx = with(density) { 16.dp.toPx() }
    val iconFullPx = with(density) { 64.dp.toPx() }
    val iconMaxSlidePx = with(density) { 18.dp.toPx() }
    val iconRestingInsetPx = with(density) { 32.dp.toPx() }
    val iconHalfSizePx = with(density) { 10.dp.toPx() }

    val draggableState =
        rememberDraggableState { delta ->
            if (isDragging || isDismissing) return@rememberDraggableState
            val threshold = QueueSwipeMath.commitThresholdPx(rowWidthPx, minThresholdPx, maxThresholdPx)
            val next = QueueSwipeMath.applyDragDelta(dragAccumulatorPx, delta, rowWidthPx, threshold)
            dragAccumulatorPx = next
            val dragPx = -next
            if (!isArmed && dragPx >= threshold) {
                isArmed = true
                haptics.tick()
            } else if (isArmed && dragPx < threshold * QueueSwipeMath.HYSTERESIS_FACTOR) {
                isArmed = false
                haptics.tick()
            }
            scope.launch(start = CoroutineStart.UNDISPATCHED) { offsetPx.snapTo(next) }
        }

    val reorderLabel = stringResource(R.string.vibra_reorder)
    val interactionSource = remember(window.uid) { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val liftState =
        animateFloatAsState(
            targetValue = if (isDragging) 1f else 0f,
            animationSpec = Liquid.spatial(LiquidSpeed.Fast),
            label = "queueRowLift",
        )
    val showDragSurface by remember(window.uid, isDragging) {
        derivedStateOf { isDragging || liftState.value > 0.001f }
    }
    val radii = app.vibra.ui.theme.LocalVibraRadii.current
    val rowShape = radii.glassRowShape
    val cornerRadiusDp = radii.glassRow
    val vibraColors = VibraTheme.colors
    val dangerBright = vibraColors.mixRed
    val dangerDeep = remember(dangerBright) { lerp(dangerBright, Color(0xFF7A1022), 0.38f) }
    val dangerBorderBase = vibraColors.dangerSoft

    val pressedBg by animateColorAsState(
        targetValue = if (pressed && !isDragging) vibraColors.nestedTapped else Color.Transparent,
        animationSpec = Liquid.effects(),
        label = "queueRowPressedBg",
    )
    val handleTint by animateColorAsState(
        targetValue = if (isDragging) Color.White else PlayerGlassTokens.SecondaryInk,
        animationSpec = Liquid.effects(),
        label = "queueHandleTint",
    )
    val highlightBleed = 10.dp

    Box(
        modifier =
            modifier
                .layout { measurable, constraints ->
                    val bleedPx = highlightBleed.roundToPx()
                    val widenedMax =
                        if (constraints.hasBoundedWidth) {
                            constraints.maxWidth + bleedPx * 2
                        } else {
                            constraints.maxWidth
                        }
                    val widenedMin =
                        if (constraints.hasBoundedWidth) {
                            (constraints.minWidth + bleedPx * 2).coerceAtMost(widenedMax)
                        } else {
                            constraints.minWidth
                        }
                    val placeable =
                        measurable.measure(
                            constraints.copy(minWidth = widenedMin, maxWidth = widenedMax),
                        )
                    val reportedWidth =
                        if (constraints.hasBoundedWidth) {
                            constraints.maxWidth
                        } else {
                            (placeable.width - bleedPx * 2).coerceAtLeast(0)
                        }
                    val factor = collapseFactor.value.coerceIn(0f, 1f)
                    val reportedHeight = (placeable.height * factor).roundToInt()
                    layout(reportedWidth, reportedHeight) {
                        if (reportedHeight > 0) {
                            if (factor < 0.999f) {
                                placeable.placeWithLayer(-bleedPx, 0) { clip = true }
                            } else {
                                placeable.place(-bleedPx, 0)
                            }
                        }
                    }
                }.onSizeChanged { size ->
                    rowWidthPx = size.width.toFloat()
                }.draggable(
                    state = draggableState,
                    orientation = Orientation.Horizontal,
                    enabled = !isDragging && !isDismissing,
                    onDragStarted = {
                        dragAccumulatorPx = offsetPx.value
                        scope.launch(start = CoroutineStart.UNDISPATCHED) { offsetPx.stop() }
                    },
                    onDragStopped = { velocity ->
                        if (isDismissing) return@draggable
                        val threshold =
                            QueueSwipeMath.commitThresholdPx(rowWidthPx, minThresholdPx, maxThresholdPx)
                        val commit =
                            QueueSwipeMath.shouldCommitDismiss(
                                offsetPx = dragAccumulatorPx,
                                velocityPxPerSec = velocity,
                                thresholdPx = threshold,
                                flingVelocityPxPerSec = flingVelocityPx,
                                minFlingDistancePx = minFlingDistancePx,
                            )
                        if (commit) {
                            isDismissing = true
                            isArmed = true
                            scope.launch {
                                val targetX = -rowWidthPx.coerceAtLeast(minThresholdPx)
                                if (reducedMotion) {
                                    offsetPx.snapTo(targetX)
                                    exitFade.snapTo(0f)
                                    collapseFactor.snapTo(0f)
                                } else {
                                    offsetPx.animateTo(
                                        targetValue = targetX,
                                        initialVelocity = velocity.coerceAtMost(0f),
                                        animationSpec = spring(dampingRatio = 0.96f, stiffness = 540f),
                                    )
                                    coroutineScope {
                                        launch {
                                            exitFade.animateTo(
                                                targetValue = 0f,
                                                animationSpec = spring(dampingRatio = 1f, stiffness = 680f),
                                            )
                                        }
                                        launch {
                                            collapseFactor.animateTo(
                                                targetValue = 0f,
                                                animationSpec = spring(dampingRatio = 0.96f, stiffness = 560f),
                                            )
                                        }
                                    }
                                }
                                val removed = latestOnRemove()
                                if (!removed) {
                                    isDismissing = false
                                    isArmed = false
                                    dragAccumulatorPx = 0f
                                    exitFade.snapTo(1f)
                                    if (reducedMotion) {
                                        collapseFactor.snapTo(1f)
                                        offsetPx.snapTo(0f)
                                    } else {
                                        collapseFactor.animateTo(
                                            targetValue = 1f,
                                            animationSpec = spring(dampingRatio = 0.92f, stiffness = 480f),
                                        )
                                        offsetPx.animateTo(
                                            targetValue = 0f,
                                            animationSpec = spring(dampingRatio = 0.88f, stiffness = 480f),
                                        )
                                    }
                                }
                            }
                        } else {
                            isArmed = false
                            dragAccumulatorPx = 0f
                            scope.launch {
                                if (reducedMotion) {
                                    offsetPx.snapTo(0f)
                                } else {
                                    offsetPx.animateTo(
                                        targetValue = 0f,
                                        initialVelocity = velocity,
                                        animationSpec = spring(dampingRatio = 0.86f, stiffness = 520f),
                                    )
                                }
                            }
                        }
                    },
                ),
    ) {
        val swipeVisible by remember(window.uid) {
            derivedStateOf { offsetPx.value < -0.5f || isDismissing }
        }
        // Emerging right-side danger capsule & scaling/sliding trash icon (mounted only while
        // swiping so resting/scrolling Queue rows allocate 0 extra graphicsLayers or vector icons).
        if (swipeVisible) {
        Box(
            modifier =
                Modifier
                    .matchParentSize()
                    .clearAndSetSemantics {}
                    .drawWithCache {
                        val targetCornerPx = cornerRadiusDp.toPx()
                        val strokeWidthPx = 1.dp.toPx()
                        val strokeStyle = Stroke(width = strokeWidthPx)
                        val dangerBrush =
                            Brush.horizontalGradient(
                                0.00f to dangerDeep,
                                0.65f to dangerBright,
                                1.00f to dangerBright,
                                startX = 0f,
                                endX = size.width.coerceAtLeast(1f),
                            )
                        onDrawBehind {
                            val dragPx = (-offsetPx.value).coerceAtLeast(0f)
                            if (dragPx <= 0.5f) return@onDrawBehind
                            val fade = exitFade.value.coerceIn(0f, 1f)
                            if (fade <= 0.005f) return@onDrawBehind
                            val revealW = QueueSwipeMath.revealWidthPx(dragPx, revealGapPx).coerceAtMost(size.width)
                            if (revealW <= 1f) return@onDrawBehind
                            val threshold =
                                QueueSwipeMath.commitThresholdPx(size.width, minThresholdPx, maxThresholdPx)
                            val revealAlpha = QueueSwipeMath.revealAlpha(dragPx, threshold) * fade
                            val armed = armedProgressState.value
                            val fillAlpha = revealAlpha * (0.76f + 0.16f * armed)
                            val borderAlpha = revealAlpha * (0.22f + 0.24f * armed)
                            val r = minOf(targetCornerPx, revealW * 0.5f, size.height * 0.5f)
                            val cornerRadius = CornerRadius(r, r)
                            val left = (size.width - revealW).coerceAtLeast(0f)
                            val pillSize = Size(revealW, size.height)
                            drawRoundRect(
                                brush = dangerBrush,
                                topLeft = Offset(left, 0f),
                                size = pillSize,
                                cornerRadius = cornerRadius,
                                alpha = fillAlpha,
                            )
                            val inset = strokeWidthPx * 0.5f
                            if (revealW > strokeWidthPx * 2f && size.height > strokeWidthPx * 2f) {
                                val innerR = (r - inset).coerceAtLeast(0f)
                                drawRoundRect(
                                    color = dangerBorderBase.copy(alpha = borderAlpha),
                                    topLeft = Offset(left + inset, inset),
                                    size = Size(revealW - strokeWidthPx, size.height - strokeWidthPx),
                                    cornerRadius = CornerRadius(innerR, innerR),
                                    style = strokeStyle,
                                )
                            }
                        }
                    },
            contentAlignment = Alignment.CenterEnd,
        ) {
            Icon(
                painter = painterResource(VibraIcons.Trash),
                contentDescription = null,
                tint = Color.White,
                modifier =
                    Modifier
                        .size(20.dp)
                        .graphicsLayer {
                            val dragPx = (-offsetPx.value).coerceAtLeast(0f)
                            val fade = exitFade.value.coerceIn(0f, 1f)
                            val iconA = QueueSwipeMath.iconAlpha(dragPx, iconStartPx, iconFullPx) * fade
                            alpha = iconA
                            if (iconA <= 0.005f) return@graphicsLayer
                            val revealW = QueueSwipeMath.revealWidthPx(dragPx, revealGapPx)
                            val centerFromRight =
                                QueueSwipeMath.iconCenterFromRightPx(revealW, iconRestingInsetPx)
                            val slideIn =
                                QueueSwipeMath.iconSlideOffsetPx(dragPx, iconStartPx, iconFullPx, iconMaxSlidePx)
                            // Aligned CenterEnd: icon's right edge starts at container's right edge,
                            // so shifting by -(centerFromRight - iconHalfSizePx) centers it inside the pill.
                            translationX = -(centerFromRight - iconHalfSizePx).coerceAtLeast(0f) + slideIn
                            val exitScale = 0.82f + 0.18f * fade
                            val armed = armedProgressState.value
                            val s =
                                QueueSwipeMath.iconScale(dragPx, iconStartPx, iconFullPx, armed) * exitScale
                            scaleX = s
                            scaleY = s
                            rotationZ = QueueSwipeMath.ICON_ARMED_TILT_DEG * armed
                        },
            )
        }
        }

        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        val lift = liftState.value
                        val scale = 1f + 0.03f * lift
                        scaleX = scale
                        scaleY = scale
                        translationX = offsetPx.value
                        val dragPx = (-offsetPx.value).coerceAtLeast(0f)
                        alpha = QueueSwipeMath.rowSwipeAlpha(dragPx, rowWidthPx)
                        clip = false
                    }.then(
                        if (showDragSurface) {
                            Modifier.vibraOuterShadow(
                                elevation = VibraElevation.Level4,
                                shape = rowShape,
                                alphaProvider = { liftState.value },
                            )
                        } else {
                            Modifier
                        },
                    ),
        ) {
            // Mounted only while lifted/settling so resting and scrolling rows pay 0 blur/shadow cost.
            if (showDragSurface) {
                Box(
                    modifier =
                        Modifier
                            .matchParentSize()
                            .graphicsLayer { alpha = liftState.value }
                            .vibraGlassSurface(
                                shape = rowShape,
                                blurRadius = VibraBlurTokens.SurfaceBlur,
                                tint = vibraColors.contentGlassTapped,
                                role = VibraGlassRole.Content,
                            ),
                )
            }

            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(rowShape)
                        .background(pressedBg, rowShape)
                        .combinedClickable(
                            interactionSource = interactionSource,
                            indication = null,
                            bounce = false,
                            onClick = {
                                if (!isDismissing && offsetPx.value > -2f) {
                                    onClick()
                                }
                            },
                        ).padding(horizontal = highlightBleed, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
            val enrichmentRegistry = LocalMetadataEnrichment.current
            val artworkUrl =
                remember(
                    metadata.id,
                    metadata.thumbnailUrl,
                    metadata.isMusicVideo,
                    metadata.album?.id,
                    metadata.album?.title,
                    enrichmentRegistry,
                ) {
                    resolvePreferredCoverUrl(
                        metadata = metadata,
                        enrichmentRegistry = enrichmentRegistry,
                    )
                }
            VibraArtwork(
                url = artworkUrl,
                shape = radii.glassThumbShape,
                sizePx = SmallArtworkPx,
                entityKey = metadata.id,
                modifier = Modifier.size(44.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = metadata.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                app.vibra.ui.components.VibraTrackSubtitleRow(
                    subtitle = metadata.artists.joinToString { it.name },
                    songId = metadata.id,
                    isExplicit = metadata.explicit,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                    color = PlayerGlassTokens.SecondaryInk,
                )
            }
            Spacer(Modifier.width(4.dp))
            Box(
                modifier =
                    dragHandleModifier
                        .size(width = 36.dp, height = 44.dp)
                        .semantics { contentDescription = reorderLabel },
                contentAlignment = Alignment.CenterEnd,
            ) {
                Icon(
                    painter = painterResource(VibraIcons.DragHandle),
                    contentDescription = null,
                    tint = handleTint,
                    modifier = Modifier.size(20.dp),
                )
            }
            }
        }
    }
}

@Composable
private fun QueueActionRow(
    nowPlaying: NowPlaying,
    connection: PlaybackFacade,
    shown: () -> Boolean,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberVibraHaptics()
    val repeatLabel =
        when (nowPlaying.repeatMode) {
            REPEAT_MODE_ALL -> R.string.vibra_repeat_all
            REPEAT_MODE_ONE -> R.string.vibra_repeat_one
            else -> R.string.vibra_repeat_off
        }
    val repeatIcon =
        if (nowPlaying.repeatMode == REPEAT_MODE_ONE) VibraIcons.RepeatOne else VibraIcons.Repeat
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayerCircleButton(
            icon = VibraIcons.Shuffle,
            contentDescription =
                stringResource(if (nowPlaying.shuffleEnabled) R.string.vibra_shuffle_on else R.string.vibra_shuffle_off),
            active = nowPlaying.shuffleEnabled,
            size = 54.dp,
            iconSize = 22.dp,
            role = VibraGlassRole.Content,
            onClick = {
                val enable = !nowPlaying.shuffleEnabled
                haptics.toggle(on = enable)
                connection.setShuffleModeEnabled(enable)
            },
        )
        PlayerCircleButton(
            icon = repeatIcon,
            contentDescription = stringResource(repeatLabel),
            active = nowPlaying.repeatMode != REPEAT_MODE_OFF,
            size = 54.dp,
            iconSize = 22.dp,
            role = VibraGlassRole.Content,
            onClick = {
                haptics.tick()
                connection.toggleRepeatMode()
            },
        )
        QueueSleepTimerButton(
            timer = connection.sleepTimer,
            shown = shown,
        )
    }
}

private class PullToCloseConnection(private val sheet: LiquidSheetState) : NestedScrollConnection {
    private val pulled: Boolean
        get() = sheet.progress < 0.999f

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || available.y >= 0f || !pulled) return Offset.Zero
        sheet.dragBy(available.y)
        return Offset(0f, available.y)
    }

    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource,
    ): Offset {
        if (source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
        sheet.dragBy(available.y * PullResistance)
        return Offset(0f, available.y)
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (!pulled) return Velocity.Zero
        sheet.settle(available.y)
        return available
    }

    override suspend fun onPostFling(
        consumed: Velocity,
        available: Velocity,
    ): Velocity {
        sheet.settleIfDragged(0f)
        return Velocity.Zero
    }
}

private const val PullResistance = 0.6f
private val QueueCardRadius = 22.dp
private val QueueRowRadius = 18.dp
private val QueueTopFadeExtra = 44.dp
private val QueueBottomFadeHeight = 148.dp
private val QueueBottomBlurHeight = 148.dp
private val QueueBottomContentPadding = 124.dp
