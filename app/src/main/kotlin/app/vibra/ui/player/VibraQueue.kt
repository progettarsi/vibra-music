/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player.REPEAT_MODE_ALL
import androidx.media3.common.Player.REPEAT_MODE_OFF
import androidx.media3.common.Player.REPEAT_MODE_ONE
import app.vibra.domain.playback.PlaybackFacade
import app.vibra.playback.QueueEntry
import app.vibra.ui.components.EdgePosition
import app.vibra.ui.components.LocalVibraBlurStack
import app.vibra.ui.components.LocalVibraSharedBlur
import app.vibra.ui.components.ProvideVibraBlurStack
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.VibraEdgeFade
import app.vibra.ui.components.rememberQuantizedEdgeBlur
import app.vibra.ui.components.rememberVibraSharedBlurLayer
import app.vibra.ui.components.vibraSharedBlurSource
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.LiquidSheetState
import app.vibra.ui.motion.LiquidSpeed
import app.vibra.ui.motion.clickable
import app.vibra.ui.motion.combinedClickable
import app.vibra.ui.motion.reorderWobble
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.ui.player.QueueDragInfo
import moe.rukamori.archivetune.ui.player.logicalDragDestinationFor
import moe.rukamori.archivetune.utils.makeTimeString
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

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
    onTopEdgeFractionChange: (Float) -> Unit = {},
) {
    val resources = LocalResources.current
    val haptics = rememberVibraHaptics()
    val toastHost = app.vibra.ui.components.LocalVibraToastHost.current
    val queueWindows by connection.queueRows.collectAsStateWithLifecycle()
    val currentIndex by connection.currentWindowIndex.collectAsStateWithLifecycle()
    val queueTitle by connection.queueTitle.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val pullToClose = remember(queueSheet) { PullToCloseConnection(queueSheet) }

    var visibleWindows by remember { mutableStateOf(queueWindows) }
    var drag by remember { mutableStateOf<QueueDragInfo?>(null) }

    val reorderState =
        rememberReorderableLazyListState(lazyListState = listState) { from, to ->
            val fromIndex = visibleWindows.indexOfFirst { it.uid == from.key }
            val toIndex = visibleWindows.indexOfFirst { it.uid == to.key }
            if (fromIndex == -1 || toIndex == -1) return@rememberReorderableLazyListState
            val draggedUid = drag?.draggedItemUid ?: visibleWindows[fromIndex].uid
            visibleWindows =
                visibleWindows.toMutableList().apply { add(toIndex, removeAt(fromIndex)) }
            drag = QueueDragInfo(draggedUid, logicalDragDestinationFor(visibleWindows, toIndex))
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
        visibleWindows = queueWindows
    }

    val currentUid = queueWindows.getOrNull(currentIndex)?.uid
    val currentRowIndex = visibleWindows.indexOfFirst { it.uid == currentUid }
    val currentEntry = if (currentRowIndex >= 0) visibleWindows[currentRowIndex] else null
    val userEnd =
        if (currentRowIndex < 0) {
            -1
        } else {
            var end = currentRowIndex + 1
            while (end < visibleWindows.size && visibleWindows[end].metadata.userQueued) end++
            end
        }
    val userQueuedEntries =
        if (currentRowIndex >= 0 && userEnd > currentRowIndex + 1) {
            visibleWindows.subList(currentRowIndex + 1, userEnd)
        } else {
            emptyList()
        }
    val contextEntries =
        if (currentRowIndex >= 0 && userEnd < visibleWindows.size) {
            visibleWindows.subList(userEnd, visibleWindows.size)
        } else {
            emptyList()
        }

    val onRemoveEntry: (QueueEntry) -> Unit = { window ->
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
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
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
                            enabled = { openProgress() > 0.001f },
                            frozen = { openProgress() < 0.995f || queueSheet.isDragging },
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
                        NowPlayingGlassCard(
                            entry = currentEntry,
                            openProgress = openProgress,
                            isClosing = isClosingQueue,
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
                                    Modifier.longPressDraggableHandle(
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
                                    Modifier.longPressDraggableHandle(
                                        onDragStarted = { haptics.longPress() },
                                    ),
                            )
                        }
                    }
                }
            }
        }

        // Unified VIBRA v2 top & bottom progressive scroll blur sampling queueSharedBlur
        // (2-band graduated optical blur on API 33+ HIGH, downscaled masked blur on LOW, Haze fallback on API < 31)
        // plus floating Shuffle · Repeat · Sleep Timer buttons sharing the exact same blur pass.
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
            val bottomEdgeBlur =
                rememberQuantizedEdgeBlur { bottomEdgeFractionState.value * overlayEdgeAlpha() }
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

@Composable
private fun NowPlayingGlassCard(
    entry: QueueEntry,
    openProgress: () -> Float,
    isClosing: () -> Boolean,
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
                }.clip(shape)
                .background(PlayerGlassTokens.CardSurface, shape)
                .border(1.dp, PlayerGlassTokens.Stroke, shape)
                .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VibraArtwork(
            url = metadata.thumbnailUrl,
            shape = radii.glassThumbShape,
            sizePx = SmallArtworkPx,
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QueueGlassRow(
    window: QueueEntry,
    isDragging: Boolean,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
    dragHandleModifier: Modifier = Modifier,
) {
    val metadata = window.metadata
    val dismissState =
        rememberSwipeToDismissBoxState(
            confirmValueChange = { value ->
                if (value == SwipeToDismissBoxValue.EndToStart) {
                    onRemove()
                    true
                } else {
                    false
                }
            },
        )
    val reorderLabel = stringResource(R.string.vibra_reorder)
    val interactionSource = remember(window.uid) { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val lift by
        animateFloatAsState(
            targetValue = if (isDragging) 1f else 0f,
            animationSpec = Liquid.spatial(LiquidSpeed.Fast),
            label = "queueRowLift",
        )
    val radii = app.vibra.ui.theme.LocalVibraRadii.current
    val rowShape = radii.glassRowShape
    val rowBg by animateColorAsState(
        targetValue =
            when {
                isDragging -> Color(0xFF26262E).copy(alpha = 0.90f)
                pressed -> Color.White.copy(alpha = 0.08f)
                else -> Color.Transparent
            },
        animationSpec = Liquid.effects(),
        label = "queueRowBg",
    )
    val rowStroke by animateColorAsState(
        targetValue = if (isDragging) Color.White.copy(alpha = 0.24f) else Color.Transparent,
        animationSpec = Liquid.effects(),
        label = "queueRowStroke",
    )
    val highlightBleed = 10.dp

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        enableDismissFromEndToStart = true,
        modifier =
            modifier.layout { measurable, constraints ->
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
                layout(reportedWidth, placeable.height) {
                    placeable.place(-bleedPx, 0)
                }
            },
        backgroundContent = {
            if (dismissState.dismissDirection != SwipeToDismissBoxValue.Settled) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .clip(rowShape)
                            .background(Color(0xFFD93848).copy(alpha = 0.72f))
                            .padding(end = 22.dp),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Icon(
                        painter = painterResource(VibraIcons.Trash),
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        },
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        val scale = 1f + 0.03f * lift
                        scaleX = scale
                        scaleY = scale
                        shadowElevation = 14.dp.toPx() * lift
                        shape = rowShape
                        clip = false
                    }.clip(rowShape)
                    .background(rowBg, rowShape)
                    .then(
                        if (rowStroke.alpha > 0.001f) {
                            Modifier.border(1.2.dp, rowStroke, rowShape)
                        } else {
                            Modifier
                        },
                    ).combinedClickable(
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = onClick,
                    ).padding(horizontal = highlightBleed, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VibraArtwork(
                url = metadata.thumbnailUrl,
                shape = radii.glassThumbShape,
                sizePx = SmallArtworkPx,
                modifier =
                    dragHandleModifier
                        .size(44.dp)
                        .semantics { contentDescription = reorderLabel },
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
            if (metadata.duration > 0) {
                Spacer(Modifier.width(10.dp))
                Text(
                    text = makeTimeString(metadata.duration * 1000L),
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = PlayerGlassTokens.MutedInk,
                    maxLines = 1,
                )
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
