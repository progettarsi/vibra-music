/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.lyrics

import android.os.Build
import android.util.LruCache
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import app.vibra.ui.motion.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.invisibleToUser
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.LiquidSpeed
import app.vibra.ui.motion.LyricsMinimumDurationScale
import com.mocharealm.accompanist.lyrics.core.model.ISyncedLine
import com.mocharealm.accompanist.lyrics.core.model.SyncedLyrics
import com.mocharealm.accompanist.lyrics.core.model.karaoke.KaraokeAlignment
import com.mocharealm.accompanist.lyrics.core.model.karaoke.KaraokeLine
import com.mocharealm.accompanist.lyrics.core.model.karaoke.KaraokeSyllable
import com.mocharealm.accompanist.lyrics.core.model.synced.SyncedLine
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import app.vibra.ui.motion.rememberReducedMotion
import moe.rukamori.archivetune.R

/*
 * ─────────────────────────────────────────────────────────────────────────────────────
 *  VIBRA LYRICS LIST — synced lyrics, word by word, without per-frame work on the list
 * ─────────────────────────────────────────────────────────────────────────────────────
 *
 *  Plain text moved and shaded by graphics layers (a third-party karaoke view that rendered
 *  every line into fresh bitmaps per frame was what made the lyrics crawl):
 *
 *   • the sung line sits in the middle of the list and the text glides to the next one,
 *     the lines below following one after another (LyricsFollow);
 *   • lines fade and soften with their distance from the sung one; the sung line's words
 *     light up one by one, drawn with a per-word gradient in the draw phase, so the text is
 *     never re-laid out or recomposed while it is sung;
 *   • a line that becomes active keeps its brightness: only its words light up, and when
 *     it is over they fade back down (no flash in between);
 *   • dragging the text lets the reader browse it sharp; three seconds after the last touch
 *     it glides back to the line being sung. Tapping a line plays from there.
 * ─────────────────────────────────────────────────────────────────────────────────────
 */

/**
 * @param currentPosition playback position in ms on the lyrics' clock (read off-composition).
 * @param onLineClicked a line was tapped; returns true when playback seeks to it, which also
 *   brings the text back to following.
 */
@Composable
internal fun VibraLyricsList(
    lyrics: SyncedLyrics,
    currentPosition: () -> Int,
    textColor: Color,
    textStyle: TextStyle,
    accompanimentStyle: TextStyle,
    showTranslation: Boolean,
    selectedIndices: Set<Int>,
    onLineClicked: (Int, ISyncedLine) -> Boolean,
    onLinePressed: (Int, ISyncedLine) -> Unit,
    modifier: Modifier = Modifier,
    entrance: LyricsEntrance? = null,
    openProgress: () -> Float = { 1f },
    topInset: Dp = 0.dp,
    horizontalPadding: Dp = 0.dp,
    topEdgeHeight: Dp = 96.dp,
    bottomEdgeHeight: Dp = 148.dp,
    onEdgeFractionsChange: ((top: Float, bottom: Float) -> Unit)? = null,
) {
    val lines = lyrics.lines
    val hasDuet =
        remember(lines) {
            lines.any { (it as? KaraokeLine)?.alignment == KaraokeAlignment.End }
        }
    val position = rememberUpdatedState(currentPosition)
    val latestEntrance = rememberUpdatedState(entrance)
    val revealRows = entrance?.shouldReveal == true
    val waitingForRows = revealRows && entrance?.rowRanks == null
    val scope = rememberCoroutineScope()
    // The active line is known before the first frame, so a list opened mid-song never shows
    // its beginning for an instant.
    val follow =
        remember(lines) {
            val starts = IntArray(lines.size) { lines[it].start }
            LyricsFollow(starts = starts, initialActive = lineAt(starts, position.value()), scope = scope)
        }
    val listState = remember(lines) { LazyListState() }
    val specs =
        FollowSpecs(
            rise = Liquid.lyricsSpatial(),
            settle = Liquid.container(minimumDurationScale = LyricsMinimumDurationScale),
            fade = Liquid.lyricsEffects(),
            focus = Liquid.container(minimumDurationScale = LyricsMinimumDurationScale),
            cascade = !rememberReducedMotion(),
        )
    val density = LocalDensity.current
    val topInsetPx = with(density) { topInset.toPx() }
    val topEdgePx = with(density) { topEdgeHeight.toPx() }
    val bottomEdgePx = with(density) { bottomEdgeHeight.toPx() }
    val edgeRampPx = with(density) { 28.dp.toPx() }
    val selecting = selectedIndices.isNotEmpty()
    val latestSelecting = rememberUpdatedState(selecting)
    SideEffect {
        follow.specs = specs
        follow.centerBiasPx = topInsetPx * 0.5f
    }

    val latestOnEdgeFractionsChange = rememberUpdatedState(onEdgeFractionsChange)
    val edgeFractionsState =
        remember(listState, topEdgePx, bottomEdgePx, edgeRampPx) {
            derivedStateOf {
                val info = listState.layoutInfo
                val items = info.visibleItemsInfo
                if (items.isEmpty() || info.viewportSize.height <= 0) {
                    return@derivedStateOf 0f to 0f
                }
                val viewportH = info.viewportSize.height.toFloat()
                val first = items.first()
                val topFrac =
                    if (first.index > 0) {
                        1f
                    } else {
                        val firstTop = (first.offset - info.viewportStartOffset).toFloat()
                        val effectiveTopEnd = minOf(topEdgePx, viewportH * 0.45f)
                        ((effectiveTopEnd - firstTop) / edgeRampPx).coerceIn(0f, 1f)
                    }
                val last = items.last()
                val bottomFrac =
                    if (last.index < info.totalItemsCount - 1) {
                        1f
                    } else {
                        val lastBottom = (last.offset - info.viewportStartOffset + last.size).toFloat()
                        val fadeZoneStart = viewportH - minOf(bottomEdgePx, viewportH * 0.48f)
                        ((lastBottom - fadeZoneStart) / edgeRampPx).coerceIn(0f, 1f)
                    }
                topFrac to bottomFrac
            }
        }
    LaunchedEffect(edgeFractionsState) {
        snapshotFlow { edgeFractionsState.value }.collect { (top, bottom) ->
            latestOnEdgeFractionsChange.value?.invoke(top, bottom)
        }
    }

    LaunchedEffect(follow, selecting) {
        if (selecting) follow.startBrowsing() else follow.stopBrowsing()
    }

    LaunchedEffect(follow) {
        snapshotFlow { position.value() }.collect { follow.onPosition(it) }
    }
    LaunchedEffect(follow, listState) {
        listState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start) follow.startBrowsing()
        }
    }
    // Back to the sung line once the text has rested, untouched, for a while.
    LaunchedEffect(follow, listState) {
        snapshotFlow { !latestSelecting.value && follow.browsing && !follow.touching && !listState.isScrollInProgress }
            .collectLatest { resting ->
                if (resting) {
                    delay(ResyncAfterMillis)
                    follow.stopBrowsing()
                }
            }
    }

    BoxWithConstraints(
        modifier =
            modifier
                .fillMaxSize()
                .pointerInput(follow) {
                    // Observes fingers without consuming them: scrolling and taps stay the list's.
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        follow.touching = true
                        try {
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                            } while (event.changes.any { it.pressed })
                        } finally {
                            follow.touching = false
                        }
                    }
                },
    ) {
        // Placement without animation on opening and whenever the height changes.
        LaunchedEffect(follow, constraints.maxHeight) {
            follow.drive(listState) {
                val currentEntrance = latestEntrance.value
                val reveal = currentEntrance?.shouldReveal == true
                if (reveal) currentEntrance.onPlaced(listState.layoutInfo)
                reveal
            }
        }
        val half = maxHeight / 2
        val topPad = maxOf(half + topInset / 2, topInset + 32.dp)
        val bottomPad = maxOf(half, 128.dp)
        LazyColumn(
            state = listState,
            userScrollEnabled = !waitingForRows,
            // Half the height at both ends: the first and the last line can rest in the readable middle
            // and scroll completely clear of both top & bottom scroll blurs and the share overlay.
            contentPadding =
                PaddingValues(
                    start = horizontalPadding,
                    end = horizontalPadding,
                    top = topPad,
                    bottom = bottomPad,
                ),
            modifier =
                Modifier
                    .fillMaxSize()
                    .semantics { if (waitingForRows) invisibleToUser() }
                    .graphicsLayer { alpha = follow.visibility.value },
        ) {
            itemsIndexed(lines, key = { index, line -> "${line.start}:$index" }) { index, line ->
                LyricLine(
                    line = line,
                    index = index,
                    distance = lineDistance(index, follow.active),
                    deltaFromActive = index - follow.active,
                    hasDuet = hasDuet,
                    openProgress = openProgress,
                    follow = follow,
                    position = position.value,
                    textColor = textColor,
                    textStyle = textStyle,
                    accompanimentStyle = accompanimentStyle,
                    showTranslation = showTranslation,
                    selected = index in selectedIndices,
                    onClick = { if (onLineClicked(index, line)) follow.seekedTo(index) },
                    onLongClick = { onLinePressed(index, line) },
                    revealModifier = if (revealRows) entrance.rowModifier(index) else Modifier,
                    enabled = !waitingForRows,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LyricLine(
    line: ISyncedLine,
    index: Int,
    distance: Int,
    deltaFromActive: Int,
    hasDuet: Boolean,
    openProgress: () -> Float,
    follow: LyricsFollow,
    position: () -> Int,
    textColor: Color,
    textStyle: TextStyle,
    accompanimentStyle: TextStyle,
    showTranslation: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    revealModifier: Modifier,
    enabled: Boolean,
) {
    val active = distance == 0
    val isInstrumental = line.isInstrumentalBreak()
    val lit =
        animateFloatAsState(
            targetValue = if (active) 1f else 0f,
            // Sung words fade back down more slowly than a line lights up.
            animationSpec = if (active) Liquid.lyricsEffects() else Liquid.lyricsEffects(LiquidSpeed.Slow),
            label = "lyricLit",
        )
    val dim = animateFloatAsState(lineDim(distance), Liquid.lyricsEffects(), label = "lyricDim")
    val blur = animateFloatAsState(lineBlurDp(distance), Liquid.lyricsEffects(), label = "lyricBlur")
    val scale = animateFloatAsState(if (active) 1f else InactiveScale, Liquid.lyricsSpatial(), label = "lyricScale")
    // What is not lit: the depth dimming, evened out while the reader browses.
    val base = { if (selected) 1f else lerp(dim.value, BrowseDim, follow.focus.value) }
    val glow = { lerp(base(), 1f, lit.value) }

    val endAligned = (line as? KaraokeLine)?.alignment == KaraokeAlignment.End
    val align = if (endAligned) TextAlign.End else TextAlign.Start
    val duetStartPad = if (!selected && hasDuet && endAligned) DuetIndentStart else if (selected) 14.dp else 4.dp
    val duetEndPad = if (!selected && hasDuet && !endAligned && !isInstrumental) DuetIndentEnd else if (selected) 14.dp else 4.dp
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .then(revealModifier)
                // Single RenderNode per row: translation applies after pivot scaling, and
                // lyricBlurEffect returns the same cached RenderEffect instance while resting.
                .graphicsLayer {
                    clip = false
                    // Progressive entrance from active verse -> immediate next verse -> outward.
                    // Uses live `deltaFromActive`, so mid-animation verse transitions stay seamless.
                    val open = openProgress().coerceIn(0f, 1f)
                    val revealFactor =
                        if (open >= 0.999f) {
                            1f
                        } else {
                            val rank =
                                when {
                                    deltaFromActive == 0 -> 0
                                    deltaFromActive == 1 -> 1
                                    deltaFromActive == -1 -> 2
                                    deltaFromActive > 1 -> (deltaFromActive + 1).coerceAtMost(7)
                                    else -> (-deltaFromActive + 2).coerceAtMost(7)
                                }
                            val start = if (rank == 0) 0.08f else 0.24f + (rank - 1) * 0.075f
                            val t = ((open - start) / 0.36f).coerceIn(0f, 1f)
                            t * t * (3f - 2f * t)
                        }
                    val openScale = if (deltaFromActive == 0) lerp(0.88f, 1f, revealFactor) else 1f
                    val openDy = if (deltaFromActive == 0) 0f else (1f - revealFactor) * (if (deltaFromActive > 0) 18.dp.toPx() else -12.dp.toPx())
                    // Subtle micro-lift as a vocal line becomes active.
                    val activeLift = if (isInstrumental) 0f else -ActiveLiftDp.toPx() * lit.value
                    alpha = revealFactor
                    translationY = follow.offset(index) + openDy + activeLift
                    scaleX = scale.value * openScale
                    scaleY = scale.value * openScale
                    transformOrigin = TransformOrigin(if (endAligned) 1f else 0f, 0.5f)
                    renderEffect =
                        if (selected) null else lyricBlurEffect((blur.value * (1f - follow.focus.value)).dp.toPx())
                }.background(
                    if (selected) Color.White.copy(alpha = 0.14f) else Color.Transparent,
                    app.vibra.ui.theme.adaptiveRoundedCornerShape(18.dp),
                ).semantics { this.selected = selected }
                .combinedClickable(
                    enabled = enabled,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClick,
                    onLongClickLabel = stringResource(R.string.vibra_lyrics_select_verse),
                    onLongClick = onLongClick,
                    // The gap between lines is part of each line, so there is nowhere to tap in vain.
                ).padding(start = duetStartPad, end = duetEndPad, top = LineGap / 2, bottom = LineGap / 2),
    ) {
        if (isInstrumental) {
            InstrumentalDots(
                start = line.start,
                end = line.end,
                color = textColor,
                base = base,
                lit = { lit.value },
                position = position,
            )
            return@Column
        }
        val activeStyle =
            remember(textStyle, textColor, active) {
                if (active) {
                    textStyle.copy(
                        shadow = Shadow(
                            color = textColor.copy(alpha = 0.28f),
                            offset = Offset.Zero,
                            blurRadius = 18f,
                        ),
                    )
                } else {
                    textStyle
                }
            }
        val syllables = (line as? KaraokeLine)?.syllables
        if (!syllables.isNullOrEmpty()) {
            SungText(
                syllables = syllables,
                style = activeStyle,
                color = textColor,
                align = align,
                base = base,
                lit = { lit.value },
                position = position,
            )
        } else {
            Text(
                text = line.plainText(),
                style = activeStyle,
                color = textColor,
                textAlign = align,
                modifier = Modifier.fillMaxWidth().graphicsLayer { alpha = glow() },
            )
        }
        val backing = (line as? KaraokeLine.MainKaraokeLine)?.accompanimentLines.orEmpty()
        val translation = line.translationText()?.takeIf { showTranslation && it.isNotBlank() }
        if (backing.isNotEmpty() || translation != null) {
            Column(modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                backing.forEach { accompaniment ->
                    val bgSyllables = accompaniment.syllables
                    if (bgSyllables.isNotEmpty()) {
                        SungText(
                            syllables = bgSyllables,
                            style = accompanimentStyle,
                            color = textColor.copy(alpha = SecondaryAlpha),
                            align = align,
                            base = base,
                            lit = {
                                val lineLit = lit.value
                                if (lineLit <= 0.001f) {
                                    0f
                                } else {
                                    val now = position()
                                    val fadeIn = ((now - (accompaniment.start - 180)) / 240f).coerceIn(0f, 1f)
                                    val fadeOut = (((accompaniment.end + 300) - now) / 300f).coerceIn(0f, 1f)
                                    lineLit * minOf(fadeIn, fadeOut)
                                }
                            },
                            position = position,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    } else {
                        Text(
                            text = accompaniment.syllables.joinToString("") { it.content },
                            style = accompanimentStyle,
                            color = textColor,
                            textAlign = align,
                            modifier = Modifier.fillMaxWidth().padding(top = 2.dp).graphicsLayer { alpha = SecondaryAlpha * glow() },
                        )
                    }
                }
                if (translation != null) {
                    Text(
                        text = translation,
                        style = accompanimentStyle,
                        color = textColor,
                        textAlign = align,
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp).graphicsLayer { alpha = SecondaryAlpha * glow() },
                    )
                }
            }
        }
    }
}

/**
 * Apple Music-style 3-dot instrumental break indicator, animated entirely in the draw phase:
 * each dot fills across its third of [start]‥[end] with a gentle breathing pulse, then shrinks
 * smoothly right before the next verse begins.
 */
@Composable
private fun InstrumentalDots(
    start: Int,
    end: Int,
    color: Color,
    base: () -> Float,
    lit: () -> Float,
    position: () -> Int,
) {
    Canvas(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(28.dp),
    ) {
        val litValue = lit()
        val baseAlpha = base() * 0.55f
        val dotRadius = 5.5.dp.toPx()
        val dotSpacing = 18.dp.toPx()
        val centerY = size.height / 2f

        if (litValue <= 0.001f) {
            val inactiveRadius = dotRadius * 0.8f
            val inactiveColor = color.copy(alpha = color.alpha * baseAlpha)
            for (i in 0 until 3) {
                drawCircle(
                    color = inactiveColor,
                    radius = inactiveRadius,
                    center = Offset(dotRadius + i * dotSpacing, centerY),
                )
            }
            return@Canvas
        }

        val now = position()
        val exitScale = instrumentalExitScale(start, end, now)
        val breathe = 1f + 0.08f * sin((now - start).toDouble() / 420.0 * PI).toFloat()
        val groupScale = lerp(0.8f, breathe * exitScale, litValue)
        for (i in 0 until 3) {
            val dotAlpha = lerp(baseAlpha, instrumentalDotAlpha(i, start, end, now), litValue)
            val dotScale = groupScale * lerp(0.88f, 1.08f, ((dotAlpha - 0.28f) / 0.72f).coerceIn(0f, 1f))
            drawCircle(
                color = color.copy(alpha = color.alpha * dotAlpha * exitScale.coerceAtLeast(0.15f)),
                radius = dotRadius * dotScale,
                center = Offset(dotRadius + i * dotSpacing, centerY),
            )
        }
    }
}

/**
 * A word-synced line. Laid out once; in the draw phase each visual row is painted with a
 * horizontal gradient that holds every word at its own brightness — from [base] up to full
 * as the word is sung (times [lit], which fades the line back down when it is over). The
 * position is only read while the line is lit, so the other lines never redraw for it.
 */
@Composable
private fun SungText(
    syllables: List<KaraokeSyllable>,
    style: TextStyle,
    color: Color,
    align: TextAlign,
    base: () -> Float,
    lit: () -> Float,
    position: () -> Int,
    modifier: Modifier = Modifier,
) {
    val words = remember(syllables) { SungWords(syllables) }
    Text(
        text = words.text,
        style = style,
        color = color,
        textAlign = align,
        onTextLayout = words::onLayout,
        modifier =
            modifier.fillMaxWidth().drawWithContent {
                val layout = words.layout
                if (layout == null) drawContent() else words.draw(this, layout, color, base(), lit(), position)
            },
    )
}

/** Where each word of a sung line is, row by row, once the line is laid out. */
private class SungWords(
    private val syllables: List<KaraokeSyllable>,
) {
    val text = syllables.joinToString("") { it.content }
    var layout: TextLayoutResult? = null
        private set
    private var rows: List<List<WordSpan>> = emptyList()
    private var rowCaches: Array<RowBrushCache?> = emptyArray()

    fun onLayout(result: TextLayoutResult) {
        layout = result
        rows = wordRows(result)
        rowCaches = arrayOfNulls(rows.size)
    }

    fun draw(
        scope: DrawScope,
        layout: TextLayoutResult,
        color: Color,
        base: Float,
        lit: Float,
        position: () -> Int,
    ) = with(scope) {
        if (lit <= 0.001f) {
            drawText(layout, color = color.copy(alpha = color.alpha * base))
            return@with
        }
        val now = position()
        val width = size.width.coerceAtLeast(1f)
        val lastRow = layout.lineCount - 1
        for (row in 0..lastRow) {
            val spans = rows.getOrNull(row).orEmpty()
            // Generous bands: glyphs that reach past their row (accents, italics) stay whole.
            val top = if (row == 0) -size.height else layout.getLineTop(row)
            val bottom = if (row == lastRow) size.height * 2f else layout.getLineBottom(row)
            clipRect(left = -width, top = top, right = width * 2f, bottom = bottom) {
                drawText(layout, brush = rowBrush(row, spans, color, base, lit, now, width))
            }
        }
    }

    /**
     * Smooth left-to-right karaoke wipe across each word on a visual row (falls back to a single
     * [SolidColor] when the whole row is uniformly unlit or fully sung).
     */
    private fun rowBrush(
        row: Int,
        spans: List<WordSpan>,
        color: Color,
        base: Float,
        lit: Float,
        position: Int,
        width: Float,
    ): Brush {
        if (spans.isEmpty()) return SolidColor(color.copy(alpha = color.alpha * base))
        val cache =
            rowCaches.getOrNull(row)
                ?: RowBrushCache(spans.size).also { if (row in rowCaches.indices) rowCaches[row] = it }
        val fills = cache.scratch
        var changed = cache.brush == null || cache.color != color || cache.width != width || cache.base != base || cache.lit != lit
        var allZero = true
        var allFull = true
        for (i in spans.indices) {
            val word = syllables[spans[i].syllable]
            val f = wordFill(word.start, word.end, position)
            if (f != fills[i]) {
                fills[i] = f
                changed = true
            }
            if (f > 0.001f) allZero = false
            if (f < 0.999f) allFull = false
        }
        if (!changed) return cache.brush!!
        val litAlpha = lerp(base, 1f, lit)
        val brush =
            when {
                allZero -> SolidColor(color.copy(alpha = color.alpha * base))
                allFull -> SolidColor(color.copy(alpha = color.alpha * litAlpha))
                else -> {
                    val stops = cache.stops
                    stops.clear()
                    var last = 0f
                    fun stop(
                        x: Float,
                        alpha: Float,
                    ) {
                        last = (x / width).coerceIn(last, 1f)
                        stops += last to color.copy(alpha = color.alpha * alpha)
                    }
                    val firstAlpha = if (fills[0] >= 0.999f) litAlpha else base
                    stop(0f, firstAlpha)
                    for (i in spans.indices) {
                        val span = spans[i]
                        val f = fills[i]
                        when {
                            f <= 0.001f -> {
                                stop(span.left, base)
                                stop(span.right, base)
                            }
                            f >= 0.999f -> {
                                stop(span.left, litAlpha)
                                stop(span.right, litAlpha)
                            }
                            else -> {
                                val spanWidth = (span.right - span.left).coerceAtLeast(1f)
                                val feather = minOf(spanWidth * 0.35f, 24f).coerceAtLeast(1f)
                                val sweep = lerp(span.left - feather, span.right + feather, f)
                                val featherStart = sweep - feather
                                val featherEnd = sweep + feather
                                val leftAlpha = lerp(litAlpha, base, ((span.left - featherStart) / (2f * feather)).coerceIn(0f, 1f))
                                val rightAlpha = lerp(litAlpha, base, ((span.right - featherStart) / (2f * feather)).coerceIn(0f, 1f))
                                stop(span.left, leftAlpha)
                                if (featherStart > span.left && featherStart < span.right) {
                                    stop(featherStart, litAlpha)
                                }
                                if (featherEnd > span.left && featherEnd < span.right) {
                                    stop(featherEnd, base)
                                }
                                stop(span.right, rightAlpha)
                            }
                        }
                    }
                    val lastAlpha = if (fills[spans.lastIndex] >= 0.999f) litAlpha else base
                    stop(width, lastAlpha)
                    Brush.horizontalGradient(*stops.toTypedArray(), startX = 0f, endX = width)
                }
            }
        cache.color = color
        cache.width = width
        cache.base = base
        cache.lit = lit
        cache.brush = brush
        return brush
    }

    private class RowBrushCache(spanCount: Int) {
        val scratch = FloatArray(spanCount) { Float.NaN }
        val stops = ArrayList<Pair<Float, Color>>(spanCount * 4 + 2)
        var color: Color = Color.Unspecified
        var width: Float = Float.NaN
        var base: Float = Float.NaN
        var lit: Float = Float.NaN
        var brush: Brush? = null
    }

    private fun wordRows(result: TextLayoutResult): List<List<WordSpan>> {
        val rows = List(result.lineCount) { ArrayList<WordSpan>() }
        val length = result.layoutInput.text.length
        var offset = 0
        syllables.forEachIndexed { index, syllable ->
            val start = offset
            val end = (offset + syllable.content.length).coerceAtMost(length)
            offset = end
            if (end <= start) return@forEachIndexed
            val firstRow = result.getLineForOffset(start)
            val lastRow = result.getLineForOffset(end - 1)
            for (row in firstRow..lastRow) {
                val from = if (row == firstRow) start else result.getLineStart(row)
                val to = if (row == lastRow) end else result.getLineEnd(row)
                if (to <= from) continue
                val head = result.getBoundingBox(from)
                val tail = result.getBoundingBox(to - 1)
                rows[row] += WordSpan(index, minOf(head.left, tail.left), maxOf(head.right, tail.right))
            }
        }
        rows.forEach { row -> row.sortBy { it.left } }
        return rows
    }
}

/** The part of word [syllable] that lies on one visual row, in px. */
private class WordSpan(
    val syllable: Int,
    val left: Float,
    val right: Float,
)

/**
 * Shared quantized blur cache across all lyric rows, so inactive lines at the same distance
 * reuse the same [RenderEffect] instance without per-row allocations.
 */
private val LyricBlurCache = LruCache<Int, RenderEffect>(32)

private fun lyricBlurEffect(px: Float): RenderEffect? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !px.isFinite()) return null
    val key = (px * 4f).roundToInt()
    val rounded = key / 4f
    if (rounded < MinBlurPx) return null
    return LyricBlurCache.get(key)
        ?: BlurEffect(rounded, rounded, TileMode.Decal).also { LyricBlurCache.put(key, it) }
}

private fun ISyncedLine.isInstrumentalBreak(): Boolean =
    this is SyncedLine && content.isEmpty() && end > start

private fun ISyncedLine.plainText(): String =
    when (this) {
        is KaraokeLine -> syllables.joinToString("") { it.content }
        is SyncedLine -> content
        else -> ""
    }

private fun ISyncedLine.translationText(): String? =
    when (this) {
        is KaraokeLine -> translation
        is SyncedLine -> translation
        else -> null
    }

private val LineGap = 18.dp
private val ActiveLiftDp = 2.dp
private val DuetIndentStart = 36.dp
private val DuetIndentEnd = 28.dp
private const val InactiveScale = 0.94f

/** Brightness of every line that is not lit while the reader browses: even, and easy to read. */
private const val BrowseDim = 0.62f

/** Backing vocals and translations, relative to their line. */
private const val SecondaryAlpha = 0.7f
private const val MinBlurPx = 0.5f
private const val ResyncAfterMillis = 3_000L
