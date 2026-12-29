/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

@file:OptIn(
    ExperimentalFoundationApi::class,
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
)

package moe.rukamori.archivetune.ui.component

// Vibra: independent radii follow the global rounding style.
import app.vibra.ui.theme.adaptiveRoundedCornerShape

import android.app.Activity
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import app.vibra.ui.motion.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.graphics.toArgb
import kotlin.math.roundToInt
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.invisibleToUser
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import app.vibra.ui.components.EdgePosition
import app.vibra.ui.components.LocalVibraBlurStack
import app.vibra.ui.components.LocalVibraSharedBlur
import app.vibra.ui.components.ProvideVibraBlurStack
import app.vibra.ui.components.VibraEdgeFade
import app.vibra.ui.components.artworkAccent
import app.vibra.ui.components.rememberQuantizedEdgeBlur
import app.vibra.ui.components.rememberVibraSharedBlurLayer
import app.vibra.ui.components.vibraSharedBlurSource
import app.vibra.ui.lyrics.LyricsEntrance
import app.vibra.ui.lyrics.LyricsCardContent
import app.vibra.ui.lyrics.LyricsCardContentSaver
import app.vibra.ui.lyrics.LyricsCardVerse
import app.vibra.ui.lyrics.LyricsExportDialog
import app.vibra.ui.lyrics.LyricsSelectionBar
import app.vibra.ui.lyrics.MaxExportVerses
import app.vibra.ui.lyrics.VibraLyricsList
import app.vibra.ui.lyrics.VibraLyricsSkeleton
import app.vibra.ui.lyrics.buildLyricsCardSubtitle
import app.vibra.ui.lyrics.copyLyricsTextToClipboard
import app.vibra.ui.lyrics.rememberLyricsEntrance
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.LiquidSpeed
import app.vibra.ui.theme.VibraDimens
import com.mocharealm.accompanist.lyrics.core.model.ISyncedLine
import com.mocharealm.accompanist.lyrics.core.model.SyncedLyrics
import com.mocharealm.accompanist.lyrics.core.model.karaoke.KaraokeAlignment
import com.mocharealm.accompanist.lyrics.core.model.karaoke.KaraokeLine
import com.mocharealm.accompanist.lyrics.core.model.karaoke.KaraokeSyllable
import com.mocharealm.accompanist.lyrics.core.model.synced.SyncedLine
import kotlin.math.roundToInt
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import moe.rukamori.archivetune.LocalAnimationsDisabled
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.PlayerBackgroundStyle
import moe.rukamori.archivetune.constants.PlayerBackgroundStyleKey
import moe.rukamori.archivetune.lyrics.LyricsEntry
import moe.rukamori.archivetune.lyrics.LyricsSourceFormat
import moe.rukamori.archivetune.lyrics.LyricsSyncType
import moe.rukamori.archivetune.lyrics.LyricsTextDirection
import moe.rukamori.archivetune.lyrics.LyricsUtils.providedTranslationTextForEntry
import moe.rukamori.archivetune.lyrics.WordTimestamp
import moe.rukamori.archivetune.lyrics.toLyricsEntries
import moe.rukamori.archivetune.ui.theme.rememberArchiveTuneLyricsFontFamily
import moe.rukamori.archivetune.utils.rememberEnumPreference
import moe.rukamori.archivetune.viewmodels.LyricsRenderScreenState
import moe.rukamori.archivetune.viewmodels.LyricsRenderViewModel

private const val LRC_LEAD_MS = 300L
private const val MIN_KARAOKE_SYLLABLE_DURATION_MS = 1
private val LyricsTopFadeExtra = 44.dp
private val LyricsBottomFadeHeight = 148.dp
private val LyricsBottomBlurHeight = 148.dp
private val LyricsPlainBottomContentPadding = 128.dp

@Composable
fun LyricsEnhanced(
    lyricsState: LyricsRenderScreenState,
    sliderPositionProvider: () -> Long?,
    lyricsSyncOffset: Int,
    saveLegacy: suspend (Bitmap, String) -> Unit,
    exportTint: Color,
    modifier: Modifier = Modifier,
    textColorOverride: Color? = null,
    lyricsListModifier: Modifier = Modifier,
    lyricsRenderViewModel: LyricsRenderViewModel = hiltViewModel(),
    paneActive: Boolean = true,
    openProgress: () -> Float = { 1f },
    topInset: Dp = 0.dp,
    horizontalPadding: Dp = VibraDimens.Gutter,
    onTopEdgeFractionChange: (Float) -> Unit = {},
    // Vibra: incremented from LyricsMenu to immediately enter verse share selection.
    shareSelectionTrigger: Int = 0,
) {
    val playerConnection = LocalPlayerConnection.current ?: return
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val mediaMetadata by playerConnection.mediaMetadata.collectAsStateWithLifecycle()
    val isPlaying by playerConnection.isPlaying.collectAsStateWithLifecycle()

    val preparedLyrics = (lyricsState as? LyricsRenderScreenState.Success)?.lyrics
    val preferences = preparedLyrics?.preferences
    val lyricsClick = preferences?.clickEnabled ?: true
    val lyricsTextSize = preferences?.textSizeSp ?: 26f

    val lyricsFontFamily = rememberArchiveTuneLyricsFontFamily()

    val playerBackground by rememberEnumPreference(PlayerBackgroundStyleKey, PlayerBackgroundStyle.DEFAULT)
    val textColor =
        textColorOverride ?: if (playerBackground == PlayerBackgroundStyle.DEFAULT) {
            MaterialTheme.colorScheme.onBackground
        } else {
            Color.White
        }

    val showTranslations =
        preparedLyrics?.hasTranslations == true && preferences?.showTranslations == true
    val showPhonetics =
        preparedLyrics?.lines?.any { line -> line.romanizedText != null || line.phonetics.isNotEmpty() } == true
    val baseLayoutDirection = LocalLayoutDirection.current
    val lyricsLayoutDirection =
        remember(preparedLyrics?.lines, baseLayoutDirection) {
            if (preparedLyrics?.lines?.firstOrNull { line -> line.text.isNotBlank() }?.direction == LyricsTextDirection.RTL) {
                LayoutDirection.Rtl
            } else {
                baseLayoutDirection
            }
        }
    val lyricsSessionKey =
        remember(mediaMetadata?.id, preparedLyrics?.lines) {
            mediaMetadata?.id.orEmpty() to preparedLyrics?.lines?.map { line -> line.id }
        }

    val isSynced = preparedLyrics?.syncType != null && preparedLyrics.syncType != LyricsSyncType.PLAIN
    val isWordSyncedFormat = preparedLyrics?.syncType == LyricsSyncType.WORD

    val lyricsEntries: List<LyricsEntry> =
        remember(preparedLyrics) {
            preparedLyrics?.toLyricsEntries().orEmpty()
        }

    val romanizationMap =
        remember(preparedLyrics) {
            preparedLyrics
                ?.lines
                ?.mapIndexed { index, line ->
                    val phonetics = MutableList<String?>(line.main.words.size) { null }
                    line.phonetics.forEach { phonetic ->
                        if (phonetic.wordIndex in phonetics.indices) {
                            phonetics[phonetic.wordIndex] = phonetic.text
                        }
                    }
                    index to if (phonetics.any { it != null }) phonetics else listOf(line.romanizedText)
                }?.toMap()
                .orEmpty()
        }
    val syncedLyrics =
        remember(lyricsEntries, isWordSyncedFormat, romanizationMap) {
            buildSyncedLyrics(lyricsEntries, isWordSyncedFormat, romanizationMap)
        }

    val leadMs =
        if (isWordSyncedFormat || preparedLyrics?.sourceFormat == LyricsSourceFormat.TTML) 0L else LRC_LEAD_MS

    val latestSliderPositionProvider = rememberUpdatedState(sliderPositionProvider)
    val latestLyricsSyncOffset = rememberUpdatedState(lyricsSyncOffset)
    val latestLeadMs = rememberUpdatedState(leadMs)
    val playbackPositionMs = lyricsRenderViewModel.playbackPositionMs.collectAsStateWithLifecycle()
    val plainLyricsListState = key(lyricsSessionKey) { rememberLazyListState() }

    var selectedIndices by remember(lyricsSessionKey) { mutableStateOf(emptySet<Int>()) }
    // Vibra: persist open export preview across track changes and screen rotation.
    var preview by rememberSaveable(stateSaver = LyricsCardContentSaver) { mutableStateOf<LyricsCardContent?>(null) }
    val selecting = selectedIndices.isNotEmpty()
    BackHandler(enabled = selecting && preview == null) { selectedIndices = emptySet() }

    fun toggleVerse(index: Int) {
        selectedIndices = when {
            index in selectedIndices -> selectedIndices - index
            selectedIndices.size < MaxExportVerses -> selectedIndices + index
            else -> {
                Toast.makeText(
                    context,
                    context.getString(R.string.max_selection_limit, MaxExportVerses),
                    Toast.LENGTH_SHORT,
                ).show()
                selectedIndices
            }
        }
    }

    // Vibra: observe !playerConnection.isDisposed and activePlayerOrNull so MusicService/Player is never retained across disposal.
    LaunchedEffect(playerConnection, lyricsRenderViewModel) {
        snapshotFlow { !playerConnection.isDisposed }.collectLatest { active ->
            if (!active) return@collectLatest
            val activePlayer = playerConnection.activePlayerOrNull ?: return@collectLatest
            val listener =
                object : Player.Listener {
                    override fun onEvents(player: Player, events: Player.Events) {
                        if (
                            events.contains(Player.EVENT_POSITION_DISCONTINUITY) ||
                            events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) ||
                            events.contains(Player.EVENT_IS_PLAYING_CHANGED) ||
                            events.contains(Player.EVENT_PLAYBACK_PARAMETERS_CHANGED)
                        ) {
                            lyricsRenderViewModel.onPlaybackPositionChanged(
                                latestSliderPositionProvider.value() ?: player.currentPosition,
                            )
                        }
                    }
                }
            activePlayer.addListener(listener)
            try {
                awaitCancellation()
            } finally {
                activePlayer.removeListener(listener)
            }
        }
    }

    LaunchedEffect(playerConnection, lifecycleOwner, lyricsRenderViewModel, isSynced, paneActive, isPlaying) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            snapshotFlow { !playerConnection.isDisposed }.collectLatest { active ->
                if (!active) return@collectLatest
                val initialPlayer = playerConnection.activePlayerOrNull ?: return@collectLatest
                lyricsRenderViewModel.onPlaybackPositionChanged(
                    latestSliderPositionProvider.value() ?: initialPlayer.currentPosition,
                )
                if (!isSynced || !paneActive) return@collectLatest
                if (!isPlaying) {
                    snapshotFlow { latestSliderPositionProvider.value() }.collect { sliderPosition ->
                        if (sliderPosition != null) {
                            lyricsRenderViewModel.onPlaybackPositionChanged(sliderPosition)
                        }
                    }
                    return@collectLatest
                }
                while (isActive) {
                    withFrameNanos {
                        val activePlayer = playerConnection.activePlayerOrNull ?: return@withFrameNanos
                        val sliderPosition = latestSliderPositionProvider.value()
                        lyricsRenderViewModel.onPlaybackFrame(
                            positionMs = sliderPosition ?: activePlayer.currentPosition,
                            sampleTimeNanos = SystemClock.elapsedRealtimeNanos(),
                            playbackSpeed = activePlayer.playbackParameters.speed,
                            isAdvancing = activePlayer.isPlaying && sliderPosition == null,
                            durationMs = activePlayer.duration,
                        )
                    }
                }
            }
        }
    }

    val playbackSyncPosition: () -> Int =
        remember(playbackPositionMs) {
            {
                (
                    playbackPositionMs.value +
                        latestLyricsSyncOffset.value.toLong() +
                        latestLeadMs.value
                ).coerceIn(0L, Int.MAX_VALUE.toLong())
                    .toInt()
            }
        }
    val activity = context as? Activity
    DisposableEffect(Unit) {
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    val normalTextStyle =
        MaterialTheme.typography.headlineMedium.copy(
            fontSize = lyricsTextSize.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = lyricsFontFamily ?: MaterialTheme.typography.headlineMedium.fontFamily,
        )
    val accompanimentTextStyle =
        MaterialTheme.typography.titleLarge.copy(
            fontSize = (lyricsTextSize * 0.82f).sp,
            fontFamily = lyricsFontFamily ?: MaterialTheme.typography.titleLarge.fontFamily,
        )
    val plainLyrics =
        remember(lyricsEntries, isSynced) {
            PlainLyrics(
                items =
                    if (isSynced) {
                        emptyList()
                    } else {
                        lyricsEntries.mapIndexedNotNull { index, entry ->
                            entry.text.trim().takeIf(String::isNotBlank)?.let { text ->
                                // Vibra: preserve per-line translation for plain-lyrics export cards.
                                val translation =
                                    providedTranslationTextForEntry(entry)?.trim()?.takeIf(String::isNotEmpty)
                                PlainLyricLine(index = index, text = text, translation = translation)
                            }
                        }
                    },
            )
        }
    // Vibra: menu-triggered share selection pre-selects the active synced line or first non-blank verse,
    // remembering the last handled trigger so composition recreation never re-opens selection.
    var lastHandledShareTrigger by rememberSaveable(mediaMetadata?.id) { mutableIntStateOf(shareSelectionTrigger) }
    LaunchedEffect(shareSelectionTrigger) {
        if (shareSelectionTrigger <= lastHandledShareTrigger) return@LaunchedEffect
        lastHandledShareTrigger = shareSelectionTrigger
        if (selectedIndices.isNotEmpty()) return@LaunchedEffect
        val initialIndex =
            if (isSynced) {
                val pos = playbackSyncPosition()
                val lines = syncedLyrics.lines
                lines
                    .indexOfLast { line ->
                        line.lineText().isNotBlank() && pos in line.start..line.end
                    }.takeIf { it >= 0 }
                    ?: lines
                        .indexOfLast { line ->
                            line.lineText().isNotBlank() && line.start <= pos
                        }.takeIf { it >= 0 }
                    ?: lines.indexOfFirst { it.lineText().isNotBlank() }.takeIf { it >= 0 }
            } else {
                plainLyrics.items.firstOrNull { it.text.isNotBlank() }?.index
            }
        if (initialIndex != null) {
            selectedIndices = setOf(initialIndex)
        }
    }
    fun selectedCard(): LyricsCardContent? {
        val metadata = mediaMetadata ?: return null
        val sortedIndices = selectedIndices.sorted()
        var prevIndex: Int? = null
        val verses =
            if (isSynced) {
                sortedIndices.mapNotNull { index ->
                    val line = syncedLyrics.lines.getOrNull(index) ?: return@mapNotNull null
                    val text = line.lineText().trim().takeIf(String::isNotEmpty) ?: return@mapNotNull null
                    // Vibra: mark a gap only when at least one non-empty lyric line lies between selected verses.
                    val hasGapBefore =
                        prevIndex?.let { prev ->
                            ((prev + 1) until index).any { between ->
                                syncedLyrics.lines.getOrNull(between)?.lineText()?.isNotBlank() == true
                            }
                        } == true
                    prevIndex = index
                    LyricsCardVerse(
                        text = text,
                        translation = line.lineTranslation(),
                        hasGapBefore = hasGapBefore,
                    )
                }
            } else {
                val plainByIndex = plainLyrics.items.associateBy { it.index }
                sortedIndices.mapNotNull { index ->
                    val item = plainByIndex[index] ?: return@mapNotNull null
                    val text = item.text.trim().takeIf(String::isNotEmpty) ?: return@mapNotNull null
                    val hasGapBefore =
                        prevIndex?.let { prev ->
                            plainLyrics.items.any { it.index in (prev + 1) until index && it.text.isNotBlank() }
                        } == true
                    prevIndex = index
                    LyricsCardVerse(
                        text = text,
                        translation = item.translation,
                        hasGapBefore = hasGapBefore,
                    )
                }
            }
        if (verses.isEmpty()) return null
        return LyricsCardContent(
            title = metadata.title,
            // Vibra: artist primary, album fallback only if artist is blank.
            subtitle = buildLyricsCardSubtitle(metadata.artists.map { it.name }, metadata.album?.title),
            coverUrl = metadata.thumbnailUrl,
            verses = verses,
            rawCoverColor = exportTint.toArgb(),
        )
    }

    // Vibra: loading, lyrics and "not found" cross-fade; a view on its way out keeps its own
    // lines, so the old song's lyrics fade instead of vanishing when the track changes.
    val lyricsView: LyricsView =
        when {
            lyricsState is LyricsRenderScreenState.Loading -> LyricsView.Loading
            lyricsState !is LyricsRenderScreenState.Success -> LyricsView.Missing
            isSynced && syncedLyrics.lines.isEmpty() -> LyricsView.Missing
            !isSynced && plainLyrics.items.isEmpty() -> LyricsView.Missing
            !isSynced -> LyricsView.Plain(plainLyrics, lyricsSessionKey)
            else -> LyricsView.Synced(syncedLyrics, lyricsSessionKey, lyricsLayoutDirection)
        }
    val loading = lyricsView == LyricsView.Loading
    val hasLyrics = lyricsView is LyricsView.Plain || lyricsView is LyricsView.Synced
    val entrance = rememberLyricsEntrance(mediaMetadata?.id, paneActive, loading, hasLyrics)
    val animationsDisabled = LocalAnimationsDisabled.current
    val viewEnter = Liquid.lyricsEffects<Float>(LiquidSpeed.Slow)
    val viewExit = Liquid.lyricsEffects<Float>(LiquidSpeed.Fast)

    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val topFadeEnd = topInset + LyricsTopFadeExtra
    val topZeroEnd = if (topInset > 0.dp) maxOf(statusTop + 14.dp, 18.dp) else 14.dp
    val topEdgeFractionState = remember { mutableFloatStateOf(0f) }
    val bottomEdgeFractionState = remember { mutableFloatStateOf(0f) }
    val latestOnTopEdgeChange by rememberUpdatedState(onTopEdgeFractionChange)

    LaunchedEffect(hasLyrics) {
        if (!hasLyrics) {
            topEdgeFractionState.floatValue = 0f
            bottomEdgeFractionState.floatValue = 0f
        }
    }
    LaunchedEffect(topEdgeFractionState) {
        snapshotFlow { topEdgeFractionState.floatValue }.collect { latestOnTopEdgeChange(it) }
    }
    DisposableEffect(Unit) {
        onDispose { latestOnTopEdgeChange(0f) }
    }

    val lyricsSharedBlur = rememberVibraSharedBlurLayer("PlayerLyrics", minCaptureIntervalMs = 32L)
    val blurStack = LocalVibraBlurStack.current
    val overlayEdgeAlpha = { ((openProgress() - 0.14f) / 0.50f).coerceIn(0f, 1f) }
    val onEdgeFractionsUpdate: (Float, Float) -> Unit =
        remember {
            { top, bottom ->
                topEdgeFractionState.floatValue = top
                bottomEdgeFractionState.floatValue = bottom
            }
        }

    // Root Box (never Column): entering/exiting share selection mode overlays LyricsSelectionBar
    // over the bottom of the lyrics with ZERO viewport resize, ZERO top-edge shift, ZERO scroll jump.
    val contentLayer = rememberGraphicsLayer()
    Box(modifier.fillMaxSize()) {
        // Outer edge-dissolve fades ONLY the sharp drawn copy via strip-only saveLayer while the inner
        // vibraSharedBlurSource records 100% full-opacity lyrics into lyricsSharedBlur.
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .then(lyricsListModifier)
                    .drawWithCache {
                        val topEndPx = minOf(topFadeEnd.toPx(), size.height * 0.45f).coerceAtLeast(1f).roundToInt().toFloat()
                        val zeroStop = (topZeroEnd.toPx() / topEndPx).coerceIn(0.08f, 0.50f)
                        val midStop = ((topZeroEnd + 20.dp).toPx() / topEndPx).coerceIn(zeroStop + 0.04f, 0.70f)
                        val lowerStop = ((topZeroEnd + 42.dp).toPx() / topEndPx).coerceIn(midStop + 0.04f, 0.85f)
                        val softStop = ((topZeroEnd + 68.dp).toPx() / topEndPx).coerceIn(lowerStop + 0.04f, 0.96f)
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

                        val bottomFadePx = minOf(LyricsBottomFadeHeight.toPx(), size.height * 0.48f).coerceAtLeast(1f)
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
                            val topAlpha = topEdgeFractionState.floatValue
                            val bottomAlpha = bottomEdgeFractionState.floatValue
                            val needsFade = topAlpha > 0.005f || bottomAlpha > 0.005f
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
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .vibraSharedBlurSource(
                            layer = lyricsSharedBlur,
                            enabled = { openProgress() > 0.001f && paneActive },
                        ),
            ) {
                AnimatedContent(
                    targetState = lyricsView,
                    transitionSpec = {
                        // Vibra: the skeleton and the first visible verses own this handoff.
                        val transition =
                            if (initialState == LyricsView.Loading || animationsDisabled) {
                                EnterTransition.None togetherWith ExitTransition.None
                            } else {
                                fadeIn(viewEnter) togetherWith fadeOut(viewExit)
                            }
                        transition using null
                    },
                    contentKey = { view -> view.key },
                    contentAlignment = Alignment.Center,
                    label = "lyricsView",
                    modifier = Modifier.fillMaxSize(),
                ) { view ->
                    when (view) {
                        LyricsView.Loading -> Unit

                        LyricsView.Missing -> LyricsMissing(textColor = textColor)

                        is LyricsView.Plain -> {
                            val isCurrent = view.session == lyricsSessionKey
                            PlainLyricsView(
                                lines = view.lyrics,
                                listState = plainLyricsListState,
                                selectedIndices = if (isCurrent) selectedIndices else emptySet(),
                                textColor = textColor,
                                textStyle = normalTextStyle,
                                onLineClicked = { index ->
                                    if (isCurrent && selecting) toggleVerse(index)
                                },
                                onLinePressed = { index ->
                                    if (isCurrent) toggleVerse(index)
                                },
                                modifier = Modifier.fillMaxSize(),
                                entrance = entrance.takeIf { view.key == lyricsView.key },
                                topInset = topInset,
                                horizontalPadding = horizontalPadding,
                                topEdgeHeight = topFadeEnd,
                                bottomEdgeHeight = LyricsBottomFadeHeight,
                                onEdgeFractionsChange = if (isCurrent) onEdgeFractionsUpdate else null,
                            )
                        }

                        is LyricsView.Synced -> {
                            val isCurrent = view.session == lyricsSessionKey
                            CompositionLocalProvider(LocalLayoutDirection provides view.direction) {
                                key(view.session, view.lyrics) {
                                    VibraLyricsList(
                                        lyrics = view.lyrics,
                                        currentPosition = playbackSyncPosition,
                                        selectedIndices = if (isCurrent) selectedIndices else emptySet(),
                                        onLineClicked = { index, line ->
                                            when {
                                                !isCurrent -> false
                                                selecting -> {
                                                    if (line.lineText().isNotBlank()) toggleVerse(index)
                                                    false
                                                }
                                                lyricsClick && line.start >= 0 -> {
                                                    // Vibra: map lyric timestamp back to player timeline across SponsorBlock skips.
                                                    val activePlayer = playerConnection.activePlayerOrNull
                                                    if (activePlayer != null) {
                                                        val maxDur =
                                                            activePlayer.duration.takeIf {
                                                                it > 0L && it != androidx.media3.common.C.TIME_UNSET
                                                            } ?: Long.MAX_VALUE
                                                        activePlayer.seekTo(
                                                            lyricsRenderViewModel.toPlayerPositionMs(
                                                                line.start.toLong(),
                                                                maxDur,
                                                            ),
                                                        )
                                                        true
                                                    } else {
                                                        false
                                                    }
                                                }
                                                else -> false
                                            }
                                        },
                                        onLinePressed = { index, line ->
                                            if (isCurrent && line.lineText().isNotBlank()) toggleVerse(index)
                                        },
                                        textColor = textColor,
                                        textStyle = normalTextStyle,
                                        accompanimentStyle = accompanimentTextStyle,
                                        showTranslation = showTranslations,
                                        modifier = Modifier.fillMaxSize(),
                                        entrance = entrance.takeIf { view.key == lyricsView.key },
                                        openProgress = openProgress,
                                        topInset = topInset,
                                        horizontalPadding = horizontalPadding,
                                        topEdgeHeight = topFadeEnd,
                                        bottomEdgeHeight = LyricsBottomFadeHeight,
                                        onEdgeFractionsChange = if (isCurrent) onEdgeFractionsUpdate else null,
                                    )
                                }
                            }
                        }
                    }
                }
                if (entrance.shown && (loading || hasLyrics)) {
                    VibraLyricsSkeleton(
                        entrance = entrance,
                        color = textColor,
                        textSize = normalTextStyle.fontSize,
                        loading = loading,
                        modifier = Modifier.padding(horizontal = horizontalPadding),
                    )
                }
            }
        }

        // Unified VIBRA v2 top & bottom progressive scroll blur + floating share/selection overlay
        // aligned identically to VibraQueuePanel's bottom action row (zero layout jump!).
        CompositionLocalProvider(LocalVibraSharedBlur provides lyricsSharedBlur) {
            VibraEdgeFade(
                edge = EdgePosition.Top,
                height = topFadeEnd,
                backColor = blurStack.backgroundColor,
                visibilityAlpha = { topEdgeFractionState.floatValue * overlayEdgeAlpha() },
                topScrimAlphaScale = 0f,
                enableBlur = true,
                fadeOuterEdge = true,
                modifier = Modifier.align(Alignment.TopCenter),
            )
            VibraEdgeFade(
                edge = EdgePosition.Bottom,
                height = LyricsBottomBlurHeight,
                backColor = blurStack.backgroundColor,
                visibilityAlpha = { bottomEdgeFractionState.floatValue * overlayEdgeAlpha() },
                bottomScrimAlphaScale = 0f,
                enableBlur = true,
                fadeOuterEdge = true,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
            val bottomEdgeBlur =
                rememberQuantizedEdgeBlur { bottomEdgeFractionState.floatValue * overlayEdgeAlpha() }
            ProvideVibraBlurStack(addedBlur = bottomEdgeBlur) {
                AnimatedVisibility(
                    visible = selecting,
                    enter = fadeIn(Liquid.effects()) + slideInVertically(Liquid.spatial()) { it / 2 },
                    exit = fadeOut(Liquid.effects()) + slideOutVertically(Liquid.spatial()) { it / 2 },
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .padding(bottom = 14.dp),
                ) {
                    LyricsSelectionBar(
                        selectedCount = selectedIndices.size,
                        maxCount = MaxExportVerses,
                        onCancel = { selectedIndices = emptySet() },
                        onCopyText = {
                            selectedCard()?.asPlainText(includeTranslation = showTranslations)?.let { text ->
                                copyLyricsTextToClipboard(context, text)
                                Toast.makeText(context, R.string.vibra_lyrics_copied, Toast.LENGTH_SHORT).show()
                                selectedIndices = emptySet()
                            }
                        },
                        onPreview = { preview = selectedCard() },
                    )
                }
            }
        }
    }

    preview?.let { content ->
        LyricsExportDialog(
            content = content,
            // Taken once when the card opens, so the preview is not redrawn while the accent fades.
            accent = remember(content) { artworkAccent(exportTint) },
            defaultIncludeTranslation = showTranslations && content.hasTranslations,
            onDismiss = { preview = null },
            saveLegacy = saveLegacy,
        )
    }
}

@Immutable
private data class PlainLyrics(
    val items: List<PlainLyricLine>,
)

/** What the lyrics pane shows; the lines travel with it (see the cross-fade in LyricsEnhanced). */
@Immutable
private sealed interface LyricsView {
    /** Identity for the cross-fade: a new song's lyrics are a new view, a re-prepared one is not. */
    val key: Any

    data object Loading : LyricsView {
        override val key: Any get() = this
    }

    data object Missing : LyricsView {
        override val key: Any get() = this
    }

    data class Plain(
        val lyrics: PlainLyrics,
        val session: Any,
    ) : LyricsView {
        override val key: Any get() = "plain" to session
    }

    data class Synced(
        val lyrics: SyncedLyrics,
        val session: Any,
        val direction: LayoutDirection,
    ) : LyricsView {
        override val key: Any get() = "synced" to session
    }
}

@Composable
private fun LyricsMissing(textColor: Color) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = stringResource(R.string.lyrics_not_found),
            style = MaterialTheme.typography.bodyLarge,
            color = textColor.copy(alpha = 0.6f),
            textAlign = TextAlign.Center,
        )
    }
}

@Immutable
private data class PlainLyricLine(
    val index: Int,
    val text: String,
    val translation: String? = null,
)

@Composable
private fun PlainLyricsView(
    lines: PlainLyrics,
    listState: LazyListState,
    selectedIndices: Set<Int>,
    textColor: Color,
    textStyle: TextStyle,
    onLineClicked: (Int) -> Unit,
    onLinePressed: (Int) -> Unit,
    modifier: Modifier = Modifier,
    entrance: LyricsEntrance? = null,
    topInset: Dp = 0.dp,
    horizontalPadding: Dp = VibraDimens.Gutter,
    topEdgeHeight: Dp = 96.dp,
    bottomEdgeHeight: Dp = LyricsBottomFadeHeight,
    onEdgeFractionsChange: ((top: Float, bottom: Float) -> Unit)? = null,
) {
    val reveal = entrance?.takeIf { it.shouldReveal }
    val waitingForRows = reveal != null && reveal.rowRanks == null
    LaunchedEffect(reveal, listState) {
        if (reveal != null && reveal.rowRanks == null) {
            val layout = snapshotFlow { listState.layoutInfo }.first { it.visibleItemsInfo.isNotEmpty() }
            reveal.onPlaced(layout)
        }
    }
    val density = LocalDensity.current
    val topEdgePx = with(density) { topEdgeHeight.toPx() }
    val bottomEdgePx = with(density) { bottomEdgeHeight.toPx() }
    val edgeRampPx = with(density) { 28.dp.toPx() }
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
                val topFrac =
                    if (listState.firstVisibleItemIndex > 0) {
                        1f
                    } else {
                        (listState.firstVisibleItemScrollOffset / edgeRampPx).coerceIn(0f, 1f)
                    }
                val last = items.last()
                val bottomFrac =
                    if (listState.canScrollForward || last.index < info.totalItemsCount - 1) {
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
    val contentPadding =
        remember(topInset, horizontalPadding) {
            PaddingValues(
                start = horizontalPadding,
                top = maxOf(topInset + 16.dp, 24.dp),
                end = horizontalPadding,
                bottom = LyricsPlainBottomContentPadding,
            )
        }

    LazyColumn(
        state = listState,
        modifier = modifier.semantics { if (waitingForRows) invisibleToUser() },
        userScrollEnabled = !waitingForRows,
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        itemsIndexed(
            items = lines.items,
            key = { _, line -> line.index },
            contentType = { _, _ -> "plain_lyric_line" },
        ) { index, line ->
            PlainLyricLineItem(
                line = line,
                selected = line.index in selectedIndices,
                textColor = textColor,
                textStyle = textStyle,
                onLineClicked = onLineClicked,
                onLinePressed = onLinePressed,
                modifier = reveal?.rowModifier(index) ?: Modifier,
                enabled = !waitingForRows,
            )
        }
    }
}

@Composable
private fun PlainLyricLineItem(
    line: PlainLyricLine,
    selected: Boolean,
    textColor: Color,
    textStyle: TextStyle,
    onLineClicked: (Int) -> Unit,
    onLinePressed: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Text(
        text = line.text,
        style = textStyle,
        color = textColor,
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .background(
                    if (selected) Color.White.copy(alpha = 0.20f) else Color.Transparent,
                    app.vibra.ui.theme.VibraShapes.Medium,
                ).semantics { this.selected = selected }
                .combinedClickable(
                    enabled = enabled,
                    onClick = { onLineClicked(line.index) },
                    onLongClickLabel = stringResource(R.string.vibra_lyrics_select_verse),
                    onLongClick = { onLinePressed(line.index) },
                ).padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

private fun ISyncedLine.lineText(): String =
    when (this) {
        is KaraokeLine -> syllables.joinToString("") { it.content }
        is SyncedLine -> content
        else -> ""
    }

// Vibra: extract trimmed translation from synced/karaoke lines for lyrics export cards.
private fun ISyncedLine.lineTranslation(): String? =
    when (this) {
        is KaraokeLine -> translation
        is SyncedLine -> translation
        else -> null
    }?.trim()?.takeIf(String::isNotEmpty)

private fun List<WordTimestamp>.toKaraokeSyllables(phonetics: List<String?>): List<KaraokeSyllable> =
    mapIndexed { index, word ->
        val start = word.startTime.toMilliseconds()
        val end = word.endTime.toMilliseconds()

        KaraokeSyllable(
            content = word.text,
            start = start,
            end = end.coerceAtLeast(start + MIN_KARAOKE_SYLLABLE_DURATION_MS),
            phonetic = phonetics.getOrNull(index),
        )
    }

private fun Double.toMilliseconds(): Int = (this * 1000.0).roundToInt().coerceAtLeast(0)

private fun buildSyncedLyrics(
    entries: List<LyricsEntry>,
    isWordSynced: Boolean,
    romanizationMap: Map<Int, List<String?>>,
): SyncedLyrics {
    if (entries.isEmpty()) return SyncedLyrics(emptyList())
    val lines = mutableListOf<ISyncedLine>()

    entries.forEachIndexed { index, entry ->
        if (entry.time < 0L) return@forEachIndexed
        if (entry.isInstrumental) {
            val lineStart = entry.time.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
            val nextEntry = entries.getOrNull(index + 1)
            val lineEnd =
                when {
                    entry.durationMs > 0L -> (entry.time + entry.durationMs).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
                    nextEntry != null && nextEntry.time > entry.time -> nextEntry.time.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
                    else -> lineStart + 5000
                }
            if (lineEnd > lineStart) {
                lines.add(
                    SyncedLine(
                        content = "",
                        translation = null,
                        start = lineStart,
                        end = lineEnd,
                    ),
                )
            }
            return@forEachIndexed
        }
        if (entry.text.isBlank() && entry.words.isNullOrEmpty()) return@forEachIndexed

        if (isWordSynced && entry.words != null) {
            val translation = providedTranslationTextForEntry(entry)
            val mainWords = entry.words!!.filter { !it.isBackground }
            val bgWords = entry.words!!.filter { it.isBackground }
            val alignment =
                when (entry.agent?.lowercase()) {
                    "v2" -> KaraokeAlignment.End
                    else -> KaraokeAlignment.Start
                }

            val wordsForMain = if (mainWords.isNotEmpty()) mainWords else entry.words!!
            val wordPhonetics = romanizationMap[index] ?: emptyList()
            val mainSyllables = wordsForMain.toKaraokeSyllables(wordPhonetics)

            val lineStart = entry.time.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
            val lineEnd =
                if (entry.durationMs > 0L) {
                    (entry.time + entry.durationMs).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
                } else {
                    mainSyllables.maxOf(KaraokeSyllable::end)
                }
            if (lineEnd <= lineStart) return@forEachIndexed

            val accompanimentLines =
                if (mainWords.isNotEmpty() && bgWords.isNotEmpty()) {
                    val bgSyllables = bgWords.toKaraokeSyllables(emptyList())
                    val bgStart = bgSyllables.minOf(KaraokeSyllable::start)
                    val bgEnd = bgSyllables.maxOf(KaraokeSyllable::end)
                    if (bgEnd > bgStart) {
                        listOf(
                            KaraokeLine.AccompanimentKaraokeLine(
                                syllables = bgSyllables,
                                translation = null,
                                alignment = alignment,
                                start = bgStart,
                                end = bgEnd,
                                phonetic = null,
                            ),
                        )
                    } else {
                        null
                    }
                } else {
                    null
                }

            lines.add(
                KaraokeLine.MainKaraokeLine(
                    syllables = mainSyllables,
                    translation = translation,
                    alignment = alignment,
                    start = lineStart,
                    end = lineEnd,
                    phonetic = null,
                    accompanimentLines = accompanimentLines,
                ),
            )
        } else {
            val nextEntry = entries.getOrNull(index + 1)
            val lineEnd =
                if (entry.durationMs > 0L) {
                    (entry.time + entry.durationMs).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
                } else if (nextEntry != null && nextEntry.time > entry.time) {
                    val gap = nextEntry.time - entry.time
                    if (gap > 3000L) {
                        minOf((nextEntry.time - 1L).toInt(), (entry.time + 4000L).toInt())
                            .coerceAtLeast(entry.time.toInt() + 1)
                    } else {
                        (nextEntry.time - 1L).coerceAtLeast(entry.time + 1L).toInt()
                    }
                } else {
                    (entry.time + 4000L).toInt()
                }
            lines.add(
                buildLineSyncedLrcLine(
                    entry = entry,
                    romanizedText = romanizationMap[index]?.firstOrNull(),
                    start = entry.time.toInt(),
                    end = lineEnd,
                ),
            )
        }
    }

    return SyncedLyrics(lines = lines)
}

private fun buildLineSyncedLrcLine(
    entry: LyricsEntry,
    romanizedText: String?,
    start: Int,
    end: Int,
): ISyncedLine {
    val translation = providedTranslationTextForEntry(entry)
    val normalizedRomanizedText = romanizedText?.trim()?.takeIf { it.isNotEmpty() }

    if (normalizedRomanizedText == null) {
        return SyncedLine(
            content = entry.text,
            translation = translation,
            start = start,
            end = end,
        )
    }

    val syllables =
        buildWrappingKaraokeSyllables(
            content = entry.text,
            romanizedText = normalizedRomanizedText,
            start = start,
            end = end,
        )

    return KaraokeLine.MainKaraokeLine(
        syllables = syllables,
        translation = translation,
        alignment = KaraokeAlignment.Start,
        start = start,
        end = end,
    )
}

private fun buildWrappingKaraokeSyllables(
    content: String,
    romanizedText: String,
    start: Int,
    end: Int,
): List<KaraokeSyllable> {
    val contentUnits = content.toLyricsWrappingUnits().ifEmpty { listOf(content) }
    val phoneticWords = romanizedText.split(Regex("\\s+")).filter(String::isNotEmpty)
    val phoneticAnchorIndices =
        contentUnits.indices.filter { index ->
            contentUnits[index].any(Char::isLetterOrDigit)
        }
    val phoneticsByUnit = MutableList<String?>(contentUnits.size) { null }

    if (phoneticAnchorIndices.isNotEmpty()) {
        phoneticWords.forEachIndexed { wordIndex, word ->
            val anchorIndex = wordIndex * phoneticAnchorIndices.size / phoneticWords.size
            val unitIndex = phoneticAnchorIndices[anchorIndex]
            phoneticsByUnit[unitIndex] = listOfNotNull(phoneticsByUnit[unitIndex], word).joinToString(" ")
        }
    }

    val duration = (end - start).coerceAtLeast(contentUnits.size)
    return contentUnits.mapIndexed { index, unit ->
        val unitStart = start + (duration.toLong() * index / contentUnits.size).toInt()
        val unitEnd = start + (duration.toLong() * (index + 1) / contentUnits.size).toInt()
        KaraokeSyllable(
            content = unit,
            start = unitStart,
            end = unitEnd.coerceAtLeast(unitStart + MIN_KARAOKE_SYLLABLE_DURATION_MS),
            phonetic = phoneticsByUnit[index],
        )
    }
}
