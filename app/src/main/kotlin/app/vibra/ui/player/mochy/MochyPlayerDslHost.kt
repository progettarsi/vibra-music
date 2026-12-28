/*
 * Vibra (2026) — Host bridging Vibra playback, lyrics, volume, custom menu, and sheets to MochyPlayerDslCanvas.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player.mochy

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.media.MediaRouter2
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Player.REPEAT_MODE_ALL
import androidx.media3.common.Player.REPEAT_MODE_ONE
import androidx.media3.exoplayer.offline.Download
import androidx.navigation.NavController
import app.vibra.domain.playback.PlaybackFacade
import app.vibra.modules.core.VibraPlayerSkinRegistry
import app.vibra.modules.mochy.skin.MochyBlock
import app.vibra.modules.mochy.skin.MochyConditionContext
import app.vibra.modules.mochy.skin.MochySkinDocument
import app.vibra.modules.mochy.skin.MochySkinPlayer
import app.vibra.ui.components.SleepTimerPanelState
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.LiquidSheetState
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.player.NowPlaying
import app.vibra.ui.player.rememberAddToPlaylistLauncher
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.LocalDatabase
import moe.rukamori.archivetune.LocalDownloadUtil
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.db.entities.LyricsEntity
import moe.rukamori.archivetune.db.entities.needsRemoteFetch
import moe.rukamori.archivetune.di.LyricsHelperEntryPoint
import moe.rukamori.archivetune.lyrics.LyricsEntry
import moe.rukamori.archivetune.lyrics.LyricsUtils
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.playback.removeSongDownload
import moe.rukamori.archivetune.playback.songShareUrl
import moe.rukamori.archivetune.playback.startSongDownload
import moe.rukamori.archivetune.ui.component.LocalMenuState
import moe.rukamori.archivetune.ui.menu.LyricsMenu
import moe.rukamori.archivetune.ui.menu.TempoPitchDialog
import moe.rukamori.archivetune.ui.utils.navigateToAlbum
import moe.rukamori.archivetune.ui.utils.navigateToArtist
import moe.rukamori.archivetune.utils.isLocalMediaId
import moe.rukamori.archivetune.utils.shareLocalAudio
import moe.rukamori.archivetune.viewmodels.LyricsRenderViewModel
import kotlin.math.roundToInt

private const val ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"

private enum class ActiveMochySubPage {
    NONE,
    LYRICS,
    QUEUE,
}

/**
 * Stateful Vibra bridge that feeds live playback state, synchronized lyrics, queue covers,
 * device volume, custom `player.menu` overlay, custom module sheets (`sheets`), and cover-slot
 * flight coordinates into [MochyPlayerDslCanvas].
 *
 * `MochyPlayerMenuOverlay`, `MochySkinCustomiseSheet`, and `EqualizerDialog` are strictly hosted
 * OUTSIDE `ScaledContent(factor)`.
 */
@Composable
internal fun MochyPlayerDslHost(
    document: MochySkinDocument,
    player: MochySkinPlayer,
    registry: VibraPlayerSkinRegistry,
    connection: PlaybackFacade,
    nowPlaying: NowPlaying,
    metadata: MediaMetadata,
    effectiveCoverUrl: String?,
    navController: NavController,
    sheet: LiquidSheetState,
    queueSheet: LiquidSheetState,
    timerPanel: SleepTimerPanelState,
    onShowLyrics: () -> Unit,
    onShowPlayerMenu: () -> Unit,
    onShowDetails: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSkipNext: () -> Unit,
    accentColor: Color,
    isCoveredByOverlay: Boolean,
    modifier: Modifier = Modifier,
    coverMotionOverlay: (@Composable (MochyBlock.CoverBlock) -> Unit)? = null,
    onCoverSlotMeasured: ((LayoutCoordinates, Float, Float, Float, Boolean) -> Unit)? = null,
    onClearCoverSlot: (() -> Unit)? = null,
    coverVisibilityAlpha: (() -> Float)? = null,
    onDslOverlayVisibleChange: ((Boolean) -> Unit)? = null,
    canCollapseByDrag: (() -> Boolean)? = null,
    onScrollAtTopChanged: ((Boolean) -> Unit)? = null,
) {
    val context = LocalContext.current
    val database = LocalDatabase.current
    val downloadUtil = LocalDownloadUtil.current
    val menuState = LocalMenuState.current
    val lyricsRenderViewModel: LyricsRenderViewModel = hiltViewModel()
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptics = rememberVibraHaptics()
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    val allSkinSettings by registry.settingsStore.allSettings.collectAsStateWithLifecycle()
    val effectiveSettings =
        remember(document.moduleId, document.settings, player.defaultSettingOverrides, allSkinSettings) {
            val overrides = allSkinSettings[document.moduleId].orEmpty()
            buildMap(document.settings.size + player.defaultSettingOverrides.size + overrides.size) {
                for (s in document.settings) {
                    put(s.key, s.defaultValue)
                }
                for ((k, v) in player.defaultSettingOverrides) {
                    put(k, v)
                }
                for ((k, v) in overrides) {
                    put(k, v)
                }
            }
        }

    var showDslMenu by rememberSaveable(document.moduleId, player.skinId) {
        mutableStateOf(false)
    }
    var showCustomiseSheet by rememberSaveable(document.moduleId, player.skinId) {
        mutableStateOf(false)
    }
    var showEqualizerDialog by rememberSaveable(document.moduleId, player.skinId) {
        mutableStateOf(false)
    }
    var showSpeedDialog by rememberSaveable(document.moduleId, player.skinId) {
        mutableStateOf(false)
    }
    var didRotateInSession by rememberSaveable { mutableStateOf(false) }
    var activeSubPage by rememberSaveable(document.moduleId, player.skinId) {
        mutableStateOf(ActiveMochySubPage.NONE)
    }
    var activeCustomSheetId by rememberSaveable(document.moduleId, player.skinId) {
        mutableStateOf<String?>(null)
    }
    var lastPresentedSubPage by remember(document.moduleId, player.skinId) {
        mutableStateOf(ActiveMochySubPage.NONE)
    }
    if (activeSubPage != ActiveMochySubPage.NONE) {
        lastPresentedSubPage = activeSubPage
    }

    LaunchedEffect(sheet) {
        snapshotFlow { sheet.isOpenOrOpening }
            .distinctUntilChanged()
            .collect { open ->
                if (!open) {
                    showDslMenu = false
                    showCustomiseSheet = false
                    showEqualizerDialog = false
                    showSpeedDialog = false
                    activeSubPage = ActiveMochySubPage.NONE
                    activeCustomSheetId = null
                    if (didRotateInSession) {
                        context.findActivity()?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                        didRotateInSession = false
                    }
                }
            }
    }
    DisposableEffect(Unit) {
        onDispose {
            val act = context.findActivity()
            if (didRotateInSession && act != null && !act.isChangingConfigurations) {
                act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                didRotateInSession = false
            }
        }
    }

    val activeCustomSheet = activeCustomSheetId?.let { document.sheets[it] }
    val nonSheetModalOpen = showDslMenu || showCustomiseSheet || showEqualizerDialog || showSpeedDialog
    val modalOverlayOpen = nonSheetModalOpen || activeCustomSheet != null
    val subPageOpen = activeSubPage != ActiveMochySubPage.NONE
    val anyDslOverlayOpen = modalOverlayOpen || subPageOpen

    BackHandler(enabled = activeCustomSheet != null) {
        activeCustomSheetId = null
    }
    BackHandler(enabled = subPageOpen && !modalOverlayOpen) {
        activeSubPage = ActiveMochySubPage.NONE
    }

    LaunchedEffect(anyDslOverlayOpen) {
        onDslOverlayVisibleChange?.invoke(anyDslOverlayOpen)
    }
    DisposableEffect(Unit) {
        onDispose { onDslOverlayVisibleChange?.invoke(false) }
    }

    val currentSong by connection.currentSong.collectAsStateWithLifecycle(initialValue = null)
    val activeQuality by connection.activePlaybackQuality.collectAsStateWithLifecycle()
    val queueTitle by connection.queueTitle.collectAsStateWithLifecycle()
    val queueRows by connection.queueRows.collectAsStateWithLifecycle()
    val currentWindowIndex by connection.currentWindowIndex.collectAsStateWithLifecycle()

    val scrubState = remember(metadata.id) { MochyScrubState() }
    val clock = remember { MochySkinClock() }
    val subPageClock = remember { MochySkinClock() }
    val customSheetClock = remember { MochySkinClock() }

    val audioManager =
        remember(context) {
            context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        }
    var volumeFraction by remember {
        mutableFloatStateOf(0.7f)
    }
    var outputDeviceLabel by remember {
        mutableStateOf("Speaker")
    }

    LaunchedEffect(context, audioManager, player.usesVolumeOrDevice, activeCustomSheet != null, sheet) {
        if ((!player.usesVolumeOrDevice && activeCustomSheet == null) || audioManager == null) return@LaunchedEffect
        snapshotFlow { sheet.isOpenOrOpening && !sheet.isDragging && sheet.progress >= 0.995f }
            .distinctUntilChanged()
            .collect { settled ->
                if (!settled) return@collect
                val (vol, dev) =
                    withContext(Dispatchers.Default) {
                        readMusicVolumeFraction(audioManager) to resolveOutputDeviceLabel(context)
                    }
                volumeFraction = vol
                outputDeviceLabel = dev

                val receiver =
                    object : BroadcastReceiver() {
                        override fun onReceive(
                            ctx: Context?,
                            intent: Intent?,
                        ) {
                            volumeFraction = readMusicVolumeFraction(audioManager)
                            outputDeviceLabel = resolveOutputDeviceLabel(context)
                        }
                    }
                val filter = IntentFilter(ACTION_VOLUME_CHANGED)
                val registered =
                    runCatching {
                        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
                        true
                    }.getOrDefault(false)
                try {
                    snapshotFlow { sheet.isOpenOrOpening }.first { !it }
                } finally {
                    if (registered) {
                        runCatching { context.unregisterReceiver(receiver) }
                    }
                }
            }
    }

    val needsLyricsPipeline = player.usesLyricsTokens || player.lyricsPage != null
    var currentLyricsEntity by remember(metadata.id) { mutableStateOf<LyricsEntity?>(null) }
    var lyricsSyncOffset by rememberSaveable(metadata.id) { mutableIntStateOf(0) }
    var parsedLyrics by remember(metadata.id) { mutableStateOf<List<LyricsEntry>>(emptyList()) }
    var plainLyricsLines by remember(metadata.id) { mutableStateOf<List<String>>(emptyList()) }
    var hasAnyLyrics by remember(metadata.id) { mutableStateOf(false) }
    var lyricsSnippet by remember(metadata.id) { mutableStateOf(MochyLyricsSnippet()) }
    val lyricClock =
        remember(parsedLyrics, plainLyricsLines) {
            val timed =
                parsedLyrics.mapIndexed { idx, entry ->
                    val words =
                        entry.words.orEmpty().map { w ->
                            MochyTimedWord(
                                startMs = (w.startTime * 1000.0).toLong().coerceAtLeast(entry.time),
                                endMs = (w.endTime * 1000.0).toLong().coerceAtLeast((w.startTime * 1000.0).toLong() + 1L),
                                text = w.text,
                            )
                        }
                    val lastWordEnd = words.lastOrNull()?.endMs
                    val nextStart = parsedLyrics.getOrNull(idx + 1)?.time
                    val endMs =
                        lastWordEnd?.takeIf { it > entry.time }
                            ?: nextStart?.takeIf { it > entry.time }
                            ?: (entry.time + MochyLyricClock.DEFAULT_LAST_LINE_MS)
                    val trans =
                        entry.providerTranslationText?.takeIf { it.isNotBlank() }
                            ?: entry.providerRomanizedText?.takeIf { it.isNotBlank() }
                            ?: entry.romanizedTextFlow.value?.takeIf { it.isNotBlank() }
                    MochyTimedLyric(
                        startMs = entry.time,
                        endMs = endMs,
                        text = entry.text,
                        translation = trans,
                        words = words,
                    )
                }
            MochyLyricClock(lines = timed, plainLines = plainLyricsLines)
        }

    val lyricsHelper =
        remember(context) {
            runCatching {
                EntryPointAccessors
                    .fromApplication(context.applicationContext, LyricsHelperEntryPoint::class.java)
                    .lyricsHelper()
            }.getOrNull()
        }
    val lyricsSubPageOpen = activeSubPage == ActiveMochySubPage.LYRICS
    LaunchedEffect(metadata.id, player.usesLyricsTokens, lyricsSubPageOpen, lyricsHelper, sheet) {
        if ((!lyricsSubPageOpen && !player.usesLyricsTokens) || metadata.isPodcast || lyricsHelper == null) return@LaunchedEffect
        if (!lyricsSubPageOpen) {
            snapshotFlow { sheet.isOpenOrOpening && !sheet.isDragging && sheet.progress >= 0.995f }
                .first { it }
            delay(180L)
        }
        try {
            val existing = withContext(Dispatchers.IO) { database.lyrics(metadata.id).first() }
            if (!existing.needsRemoteFetch()) return@LaunchedEffect
            val fetched = withContext(Dispatchers.IO) { lyricsHelper.getFetchedLyrics(metadata) }
            if (fetched.shouldPersist) {
                withContext(Dispatchers.IO) {
                    database.query {
                        saveFetchedLyrics(id = metadata.id, lyrics = fetched.lyrics)
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    LaunchedEffect(metadata.id, needsLyricsPipeline) {
        if (!needsLyricsPipeline || metadata.isPodcast) {
            currentLyricsEntity = null
            parsedLyrics = emptyList()
            plainLyricsLines = emptyList()
            hasAnyLyrics = false
            lyricsSnippet = MochyLyricsSnippet()
            return@LaunchedEffect
        }
        database.lyrics(metadata.id).collectLatest { entity ->
            currentLyricsEntity = entity
            val raw = entity?.lyrics.orEmpty()
            if (raw.isBlank() || raw == LyricsEntity.LYRICS_NOT_FOUND) {
                parsedLyrics = emptyList()
                plainLyricsLines = emptyList()
                hasAnyLyrics = false
                lyricsSnippet = MochyLyricsSnippet()
                return@collectLatest
            }
            val parsed =
                withContext(Dispatchers.Default) {
                    val trimmed = raw.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
                    when {
                        LyricsUtils.isTtml(trimmed) ->
                            runCatching { LyricsUtils.parseTtml(trimmed) }
                                .getOrDefault(emptyList())
                                .filter { it.text.isNotBlank() && !it.isInstrumental }
                                .sortedBy { it.time }
                        LyricsUtils.isLineSyncedLrc(trimmed) || trimmed.startsWith("[") ->
                            runCatching { LyricsUtils.parseLyrics(trimmed) }
                                .getOrDefault(emptyList())
                                .filter { it.text.isNotBlank() && !it.isInstrumental }
                                .sortedBy { it.time }
                        else -> emptyList()
                    }
                }
            val plain =
                if (parsed.isEmpty()) {
                    withContext(Dispatchers.Default) {
                        raw.lineSequence().map { it.trim() }.filter { it.isNotBlank() }.toList()
                    }
                } else {
                    emptyList()
                }
            parsedLyrics = parsed
            plainLyricsLines = plain
            hasAnyLyrics = parsed.isNotEmpty() || plain.isNotEmpty()
            if (parsed.isEmpty()) {
                val firstPlain = plain.firstOrNull().orEmpty()
                val secondPlain = plain.getOrNull(1).orEmpty()
                lyricsSnippet =
                    MochyLyricsSnippet(
                        hasLyrics = hasAnyLyrics,
                        currentLine = firstPlain,
                        nextLine = secondPlain,
                        lineIndex = if (firstPlain.isNotEmpty()) 0 else -1,
                    )
            }
        }
    }

    LaunchedEffect(
        metadata.id,
        connection,
        nowPlaying.isPlaying,
        isCoveredByOverlay,
        modalOverlayOpen,
        parsedLyrics,
        lyricClock,
        lyricsSyncOffset,
        hasAnyLyrics,
        lifecycleOwner,
        sheet,
    ) {
        fun sampleOnce() {
            if (connection.isDisposed) return
            val p = connection.player
            val rawDur =
                p.duration.takeIf { it > 0L && it != C.TIME_UNSET }
                    ?: metadata.duration.takeIf { it > 0 }?.times(1000L)
                    ?: 0L
            val pos = p.currentPosition.coerceAtLeast(0L)
            val speed = p.playbackParameters.speed
            scrubState.updatePlayback(positionMs = pos, durationMs = rawDur, speed = speed)

            if (parsedLyrics.isNotEmpty()) {
                val lyricsPos = (pos + lyricsSyncOffset).coerceAtLeast(0L)
                val idx = findCurrentLyricIndex(parsedLyrics, lyricsPos)
                val cur = parsedLyrics.getOrNull(idx)?.text.orEmpty()
                val next = parsedLyrics.getOrNull(idx + 1)?.text.orEmpty()
                val prev = parsedLyrics.getOrNull(idx - 1)?.text.orEmpty()
                val trans = lyricClock.lines.getOrNull(idx)?.translation.orEmpty()
                val curWord = lyricClock.currentWordText(lyricsPos)
                if (lyricsSnippet.lineIndex != idx ||
                    lyricsSnippet.currentLine != cur ||
                    lyricsSnippet.nextLine != next ||
                    lyricsSnippet.prevLine != prev ||
                    lyricsSnippet.translation != trans ||
                    lyricsSnippet.currentWord != curWord
                ) {
                    lyricsSnippet =
                        MochyLyricsSnippet(
                            hasLyrics = true,
                            currentLine = cur,
                            nextLine = next,
                            prevLine = prev,
                            translation = trans,
                            currentWord = curWord,
                            lineIndex = idx,
                        )
                }
            }
        }

        sampleOnce()
        snapshotFlow {
            sheet.isOpenOrOpening &&
                !sheet.isDragging &&
                sheet.progress >= 0.995f &&
                !isCoveredByOverlay &&
                !nonSheetModalOpen
        }
            .distinctUntilChanged()
            .collectLatest { settled ->
                if (!settled) return@collectLatest
                sampleOnce()
                if (!nowPlaying.isPlaying) return@collectLatest
                lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    while (true) {
                        sampleOnce()
                        delay(200L)
                    }
                }
            }
    }

    val prevMeta =
        remember(queueRows, currentWindowIndex) {
            queueRows.getOrNull(currentWindowIndex - 1)?.metadata
        }

    val upcoming =
        remember(queueRows, currentWindowIndex, player.usesUpcomingCovers) {
            if (queueRows.isEmpty()) {
                emptyList()
            } else {
                val startIdx = (currentWindowIndex + 1).coerceAtLeast(0)
                val limit = if (player.usesUpcomingCovers) 10 else 4
                queueRows
                    .drop(startIdx)
                    .take(limit)
                    .map { entry ->
                        val meta = entry.metadata
                        val durStr =
                            if (meta.duration > 0) formatTimeMMSS(meta.duration * 1000L) else ""
                        MochyUpcomingItem(
                            title = meta.title,
                            artist = meta.artists.joinToString(", ") { it.name },
                            lengthFormatted = durStr,
                            artworkUrl = meta.thumbnailUrl,
                        )
                    }
            }
        }

    val queueItems =
        remember(queueRows, currentWindowIndex) {
            if (queueRows.isEmpty()) {
                emptyList()
            } else {
                queueRows.mapIndexed { idx, entry ->
                    val meta = entry.metadata
                    val durStr = if (meta.duration > 0) formatTimeMMSS(meta.duration * 1000L) else ""
                    MochyQueueItem(
                        index = idx,
                        mediaId = meta.id,
                        title = meta.title,
                        artist = meta.artists.joinToString(", ") { it.name },
                        durationFormatted = durStr,
                        artworkUrl = meta.thumbnailUrl,
                        isCurrent = idx == currentWindowIndex,
                    )
                }
            }
        }

    val qualityForTrack = activeQuality?.takeIf { it.mediaId == metadata.id }
    val codecLabel = normalizeMochyCodec(qualityForTrack?.codec, qualityForTrack?.isLossless == true)
    val kbpsLabel = qualityForTrack?.bitrateKbps?.takeIf { it > 0 }?.toString() ?: "-"
    val sampleRateKhzLabel =
        qualityForTrack?.sampleRateHz?.takeIf { it > 0 }?.let { hz ->
            if (hz % 1000 == 0) {
                (hz / 1000).toString()
            } else {
                val tenths = ((hz / 100f).roundToInt() / 10f)
                tenths.toString().removeSuffix(".0")
            }
        } ?: "48"
    val bitsLabel =
        qualityForTrack?.bitDepth?.takeIf { it > 0 }?.toString()
            ?: if (qualityForTrack?.isLossless == true) "24" else "16"
    val queueFallbackTitle = stringResource(R.string.vibra_queue_title)
    val resolvedQueueTitle =
        queueTitle?.trim()?.takeIf { it.isNotEmpty() }
            ?: metadata.album?.title?.trim()?.takeIf { it.isNotEmpty() }
            ?: metadata.artists.joinToString(", ") { it.name }.takeIf { it.isNotBlank() }
            ?: queueFallbackTitle
    val yearLabel = (metadata.year ?: currentSong?.song?.year)?.takeIf { it > 0 }?.toString().orEmpty()

    val downloadRecord by
        remember(downloadUtil, metadata.id) {
            downloadUtil.getDownload(metadata.id)
        }.collectAsStateWithLifecycle(initialValue = null)
    val isDownloaded =
        downloadRecord?.state == Download.STATE_COMPLETED ||
            downloadRecord?.state == Download.STATE_DOWNLOADING ||
            downloadRecord?.state == Download.STATE_QUEUED

    val resolvedHasNext =
        remember(
            nowPlaying.canSkipNext,
            queueRows.size,
            currentWindowIndex,
            nowPlaying.repeatMode,
            nowPlaying.shuffleEnabled,
            metadata.id,
            connection,
        ) {
            nowPlaying.canSkipNext ||
                (currentWindowIndex >= 0 && currentWindowIndex + 1 < queueRows.size) ||
                (nowPlaying.repeatMode == REPEAT_MODE_ALL && queueRows.size > 1) ||
                (!connection.isDisposed && runCatching { connection.player.hasNextMediaItem() }.getOrDefault(false))
        }
    val resolvedHasPrevious =
        remember(
            nowPlaying.canSkipPrevious,
            queueRows.size,
            currentWindowIndex,
            nowPlaying.repeatMode,
            metadata.id,
            connection,
        ) {
            nowPlaying.canSkipPrevious ||
                currentWindowIndex > 0 ||
                (nowPlaying.repeatMode == REPEAT_MODE_ALL && queueRows.size > 1) ||
                (!connection.isDisposed && runCatching { connection.player.hasPreviousMediaItem() }.getOrDefault(false))
        }

    val snapshot =
        remember(
            metadata.id,
            metadata.title,
            metadata.artists,
            metadata.album?.title,
            effectiveCoverUrl,
            nowPlaying.isPlaying,
            currentSong?.song?.liked,
            currentSong?.song?.inLibrary,
            isDownloaded,
            nowPlaying.shuffleEnabled,
            nowPlaying.repeatMode,
            resolvedHasNext,
            resolvedHasPrevious,
            currentWindowIndex,
            queueRows.size,
            prevMeta,
            upcoming,
            queueItems,
            codecLabel,
            kbpsLabel,
            sampleRateKhzLabel,
            bitsLabel,
            resolvedQueueTitle,
            yearLabel,
            qualityForTrack?.isLossless,
            outputDeviceLabel,
            volumeFraction,
        ) {
            val isLossless = qualityForTrack?.isLossless == true
            val prevDur = prevMeta?.duration?.takeIf { it > 0 }?.let { formatTimeMMSS(it * 1000L) }.orEmpty()
            MochyRuntimeSnapshot(
                trackId = metadata.id,
                title = metadata.title,
                artist = metadata.artists.joinToString(", ") { it.name },
                album = metadata.album?.title.orEmpty(),
                artworkUrl = effectiveCoverUrl,
                isPlaying = nowPlaying.isPlaying,
                isLiked = currentSong?.song?.liked == true,
                isShuffle = nowPlaying.shuffleEnabled,
                isRepeatAll = nowPlaying.repeatMode == REPEAT_MODE_ALL,
                isRepeatOne = nowPlaying.repeatMode == REPEAT_MODE_ONE,
                hasNext = resolvedHasNext,
                hasPrevious = resolvedHasPrevious,
                queuePosition = (currentWindowIndex + 1).coerceAtLeast(1),
                queueSize = queueRows.size.coerceAtLeast(1),
                prevTitle = prevMeta?.title.orEmpty(),
                prevArtist = prevMeta?.artists?.joinToString(", ") { it.name }.orEmpty(),
                prevLengthFormatted = prevDur,
                prevArtworkUrl = prevMeta?.thumbnailUrl,
                upcoming = upcoming,
                queueItems = queueItems,
                codec = codecLabel,
                kbps = kbpsLabel,
                isLossless = isLossless,
                qualityLabel = if (isLossless) "Lossless" else "Lossy",
                deviceName = outputDeviceLabel,
                volumeFraction = volumeFraction,
                volumePercent = (volumeFraction * 100f).roundToInt().coerceIn(0, 100),
                queueTitle = resolvedQueueTitle,
                sampleRateKhz = sampleRateKhzLabel,
                bits = bitsLabel,
                year = yearLabel,
                inLibrary = currentSong?.song?.inLibrary != null,
                isDownloaded = isDownloaded,
            )
        }

    val hasCustomLyricsPage = player.lyricsPage != null
    val hasCustomQueuePage = player.queuePage != null
    val latestQueueRows by rememberUpdatedState(queueRows)
    val latestCurrentSong by rememberUpdatedState(currentSong)
    val latestLyricsEntity by rememberUpdatedState(currentLyricsEntity)
    val latestLandscape by rememberUpdatedState(landscape)
    val latestParsedLyrics by rememberUpdatedState(parsedLyrics)
    val latestLyricClock by rememberUpdatedState(lyricClock)
    val latestLyricsSyncOffset by rememberUpdatedState(lyricsSyncOffset)
    val showAddToPlaylist = rememberAddToPlaylistLauncher(metadata = metadata)
    val actions =
        remember(
            document.moduleId,
            document.settings,
            document.sheets,
            player.defaultSettingOverrides,
            hasCustomLyricsPage,
            hasCustomQueuePage,
            connection,
            downloadUtil,
            menuState,
            lyricsRenderViewModel,
            metadata,
            navController,
            sheet,
            queueSheet,
            timerPanel,
            onShowLyrics,
            onShowPlayerMenu,
            onShowDetails,
            onSkipPrevious,
            onSkipNext,
            showAddToPlaylist,
            audioManager,
        ) {
            val defaultByKey =
                buildMap(document.settings.size + player.defaultSettingOverrides.size) {
                    for (s in document.settings) put(s.key, s.defaultValue)
                    putAll(player.defaultSettingOverrides)
                }
            MochySkinActions(
                onPlayPause = {
                    if (!connection.isDisposed && connection.player.playbackState == Player.STATE_ENDED) {
                        connection.player.seekTo(0, 0L)
                        connection.player.playWhenReady = true
                    } else {
                        connection.togglePlayPause()
                    }
                },
                onPlay = {
                    if (!connection.isDisposed) connection.player.play()
                },
                onPause = {
                    if (!connection.isDisposed) connection.player.pause()
                },
                onNext = onSkipNext,
                onPrevious = onSkipPrevious,
                onLike = {
                    haptics.confirm()
                    connection.toggleLike()
                },
                onShuffle = {
                    val liveShuffle =
                        if (!connection.isDisposed) connection.player.shuffleModeEnabled else nowPlaying.shuffleEnabled
                    connection.setShuffleModeEnabled(!liveShuffle)
                },
                onRepeat = { connection.toggleRepeatMode() },
                onLyrics = {
                    if (hasCustomLyricsPage) {
                        activeSubPage = ActiveMochySubPage.LYRICS
                    } else {
                        onShowLyrics()
                    }
                },
                onLyricsOptions = {
                    showDslMenu = false
                    menuState.show {
                        LyricsMenu(
                            lyricsProvider = { latestLyricsEntity },
                            mediaMetadataProvider = { metadata },
                            lyricsSyncOffset = lyricsSyncOffset,
                            onLyricsSyncOffsetChange = { lyricsSyncOffset = it },
                            onDismiss = menuState::dismiss,
                            lyricsRenderViewModel = lyricsRenderViewModel,
                        )
                    }
                },
                onQueue = {
                    if (hasCustomQueuePage) {
                        activeSubPage = ActiveMochySubPage.QUEUE
                    } else {
                        queueSheet.expand()
                    }
                },
                onSelectQueueItem = { index ->
                    val entry = latestQueueRows.getOrNull(index)
                    if (entry != null) {
                        connection.seekToEntry(entry.uid)
                    } else if (!connection.isDisposed && index in 0 until connection.player.mediaItemCount) {
                        connection.player.seekToDefaultPosition(index)
                        connection.player.playWhenReady = true
                    }
                },
                onAddToPlaylist = showAddToPlaylist,
                onSleepTimer = { timerPanel.toggle() },
                onDownload = {
                    if (!metadata.id.isLocalMediaId()) {
                        val existingState = downloadUtil.downloads.value[metadata.id]?.state
                        val activeDownload =
                            existingState == Download.STATE_COMPLETED ||
                                existingState == Download.STATE_DOWNLOADING ||
                                existingState == Download.STATE_QUEUED
                        runCatching {
                            if (activeDownload) {
                                removeSongDownload(context = context, songId = metadata.id)
                            } else {
                                startSongDownload(
                                    context = context,
                                    database = database,
                                    mediaMetadata = metadata,
                                )
                            }
                        }
                    }
                },
                onShare = {
                    if (metadata.id.isLocalMediaId()) {
                        shareLocalAudio(context, metadata.id)
                    } else {
                        val intent =
                            Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, songShareUrl(metadata.id))
                            }
                        runCatching { context.startActivity(Intent.createChooser(intent, null)) }
                    }
                },
                onSongDetails = onShowDetails,
                onAlbum = {
                    metadata.album?.id?.takeIf { it.isNotBlank() }?.let { albumId ->
                        sheet.collapse()
                        navController.navigateToAlbum(albumId)
                    }
                },
                onArtist = {
                    metadata.artists.firstOrNull { !it.id.isNullOrBlank() }?.id?.let { artistId ->
                        sheet.collapse()
                        navController.navigateToArtist(artistId)
                    }
                },
                onMenu = {
                    showDslMenu = true
                },
                onOtherMenu = {
                    showDslMenu = false
                    onShowPlayerMenu()
                },
                onCustomise = {
                    showDslMenu = false
                    showCustomiseSheet = true
                },
                onEqualizer = {
                    showDslMenu = false
                    showEqualizerDialog = true
                },
                onSpeed = {
                    showDslMenu = false
                    showSpeedDialog = true
                },
                onOutput = {
                    var opened = false
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        opened =
                            runCatching { MediaRouter2.getInstance(context).showSystemOutputSwitcher() }
                                .getOrDefault(false)
                    }
                    if (!opened) {
                        opened =
                            runCatching {
                                val intent =
                                    Intent("com.android.systemui.action.LAUNCH_MEDIA_OUTPUT_DIALOG")
                                        .putExtra("package_name", context.packageName)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                context.startActivity(intent)
                                true
                            }.getOrDefault(false)
                    }
                    if (!opened) {
                        runCatching {
                            audioManager?.adjustStreamVolume(
                                AudioManager.STREAM_MUSIC,
                                AudioManager.ADJUST_SAME,
                                AudioManager.FLAG_SHOW_UI,
                            )
                        }
                    }
                },
                onRotate = {
                    context.findActivity()?.let { act ->
                        val targetLandscape = !latestLandscape
                        didRotateInSession = targetLandscape
                        act.requestedOrientation =
                            if (targetLandscape) {
                                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                            } else {
                                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                            }
                    }
                },
                onToggleLibrary = {
                    val song = latestCurrentSong?.song
                    if (song != null) {
                        database.query { update(song.toggleLibrary()) }
                    } else {
                        connection.toggleLike()
                    }
                },
                onRadio = {
                    connection.startRadioSeamlessly()
                },
                onVolumeStep = { direction ->
                    runCatching {
                        audioManager?.adjustStreamVolume(
                            AudioManager.STREAM_MUSIC,
                            direction,
                            AudioManager.FLAG_SHOW_UI,
                        )
                    }
                },
                onToggleMute = {
                    runCatching {
                        audioManager?.adjustStreamVolume(
                            AudioManager.STREAM_MUSIC,
                            AudioManager.ADJUST_TOGGLE_MUTE,
                            AudioManager.FLAG_SHOW_UI,
                        )
                    }
                },
                onNavigateSettings = {
                    sheet.collapse()
                    runCatching { navController.navigate("settings") }
                },
                onNavigateSearch = {
                    sheet.collapse()
                    runCatching { navController.navigate("search") }
                },
                onNavigateHome = {
                    sheet.collapse()
                    runCatching { navController.popBackStack("home", inclusive = false) }
                },
                onClose = { sheet.collapse() },
                onSeekTo = { targetMs ->
                    if (!connection.isDisposed) {
                        val p = connection.player
                        val dur =
                            p.duration.takeIf { it > 0L && it != C.TIME_UNSET }
                                ?: metadata.duration.takeIf { it > 0 }?.times(1000L)
                                ?: 0L
                        val clamped = targetMs.coerceAtLeast(0L).let { if (dur > 0L) it.coerceAtMost(dur) else it }
                        connection.seekTo(clamped)
                        scrubState.updatePlayback(positionMs = clamped, durationMs = dur, speed = p.playbackParameters.speed)
                        val lyrics = latestParsedLyrics
                        if (lyrics.isNotEmpty()) {
                            val clockRef = latestLyricClock
                            val lyricsPos = (clamped + latestLyricsSyncOffset).coerceAtLeast(0L)
                            val idx = findCurrentLyricIndex(lyrics, lyricsPos)
                            lyricsSnippet =
                                MochyLyricsSnippet(
                                    hasLyrics = true,
                                    currentLine = lyrics.getOrNull(idx)?.text.orEmpty(),
                                    nextLine = lyrics.getOrNull(idx + 1)?.text.orEmpty(),
                                    prevLine = lyrics.getOrNull(idx - 1)?.text.orEmpty(),
                                    translation = clockRef.lines.getOrNull(idx)?.translation.orEmpty(),
                                    currentWord = clockRef.currentWordText(lyricsPos),
                                    lineIndex = idx,
                                )
                        }
                    }
                },
                onSeekRelative = { deltaMs ->
                    if (!connection.isDisposed) {
                        val p = connection.player
                        val dur =
                            p.duration.takeIf { it > 0L && it != C.TIME_UNSET }
                                ?: metadata.duration.takeIf { it > 0 }?.times(1000L)
                                ?: 0L
                        val target = (p.currentPosition + deltaMs).coerceAtLeast(0L)
                        val clamped = if (dur > 0L) target.coerceAtMost(dur) else target
                        connection.seekTo(clamped)
                        scrubState.updatePlayback(positionMs = clamped, durationMs = dur, speed = p.playbackParameters.speed)
                        val lyrics = latestParsedLyrics
                        if (lyrics.isNotEmpty()) {
                            val clockRef = latestLyricClock
                            val lyricsPos = (clamped + latestLyricsSyncOffset).coerceAtLeast(0L)
                            val idx = findCurrentLyricIndex(lyrics, lyricsPos)
                            lyricsSnippet =
                                MochyLyricsSnippet(
                                    hasLyrics = true,
                                    currentLine = lyrics.getOrNull(idx)?.text.orEmpty(),
                                    nextLine = lyrics.getOrNull(idx + 1)?.text.orEmpty(),
                                    prevLine = lyrics.getOrNull(idx - 1)?.text.orEmpty(),
                                    translation = clockRef.lines.getOrNull(idx)?.translation.orEmpty(),
                                    currentWord = clockRef.currentWordText(lyricsPos),
                                    lineIndex = idx,
                                )
                        }
                    }
                },
                onVolumeChange = { frac ->
                    volumeFraction = frac.coerceIn(0f, 1f)
                    audioManager?.let { am ->
                        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                        val target = (volumeFraction * max).roundToInt().coerceIn(0, max)
                        runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0) }
                    }
                },
                onToggleSetting = { key ->
                    val defBool = defaultByKey[key]?.equals("true", ignoreCase = true) ?: false
                    registry.settingsStore.toggleSetting(document.moduleId, key, defBool)
                },
                onSetSetting = { key, value ->
                    if (value == null) {
                        val defBool = defaultByKey[key]?.equals("true", ignoreCase = true) ?: false
                        registry.settingsStore.toggleSetting(document.moduleId, key, defBool)
                    } else {
                        registry.settingsStore.setSetting(document.moduleId, key, value)
                    }
                },
                onOpenCustomSheet = { sheetId ->
                    showDslMenu = false
                    if (sheetId in document.sheets) {
                        activeCustomSheetId = sheetId
                    } else {
                        showCustomiseSheet = true
                    }
                },
            )
        }

    val menuConditionCtx =
        remember(
            snapshot.isPlaying,
            snapshot.isLiked,
            snapshot.isShuffle,
            snapshot.isRepeatAll,
            snapshot.isRepeatOne,
            snapshot.hasNext,
            snapshot.hasPrevious,
            landscape,
            lyricsSnippet.hasLyrics,
            lyricsSnippet.currentLine,
            snapshot.isLossless,
            snapshot.queueSize,
            snapshot.about,
            effectiveSettings,
        ) {
            MochyConditionContext(
                isPlaying = snapshot.isPlaying,
                isLiked = snapshot.isLiked,
                isShuffle = snapshot.isShuffle,
                isRepeatAll = snapshot.isRepeatAll,
                isRepeatOne = snapshot.isRepeatOne,
                hasNext = snapshot.hasNext,
                hasPrevious = snapshot.hasPrevious,
                isLandscape = landscape,
                hasLyrics = lyricsSnippet.hasLyrics,
                isLossless = snapshot.isLossless,
                settings = effectiveSettings,
                hasQueue = snapshot.queueSize > 1,
                hasAbout = snapshot.about.isNotBlank(),
                isSinging = lyricsSnippet.hasLyrics && snapshot.isPlaying && lyricsSnippet.currentLine.isNotBlank(),
            )
        }

    val subPageActions =
        remember(actions) {
            MochySkinActions(
                onPlayPause = actions.onPlayPause,
                onPlay = actions.onPlay,
                onPause = actions.onPause,
                onNext = actions.onNext,
                onPrevious = actions.onPrevious,
                onLike = actions.onLike,
                onShuffle = actions.onShuffle,
                onRepeat = actions.onRepeat,
                onLyrics = {
                    if (activeSubPage == ActiveMochySubPage.LYRICS) {
                        activeSubPage = ActiveMochySubPage.NONE
                    } else {
                        actions.onLyrics()
                    }
                },
                onLyricsOptions = actions.onLyricsOptions,
                onQueue = {
                    if (activeSubPage == ActiveMochySubPage.QUEUE) {
                        activeSubPage = ActiveMochySubPage.NONE
                    } else {
                        actions.onQueue()
                    }
                },
                onSelectQueueItem = actions.onSelectQueueItem,
                onAddToPlaylist = actions.onAddToPlaylist,
                onSleepTimer = actions.onSleepTimer,
                onDownload = actions.onDownload,
                onShare = actions.onShare,
                onSongDetails = actions.onSongDetails,
                onAlbum = actions.onAlbum,
                onArtist = actions.onArtist,
                onMenu = actions.onMenu,
                onOtherMenu = actions.onOtherMenu,
                onCustomise = actions.onCustomise,
                onEqualizer = actions.onEqualizer,
                onSpeed = actions.onSpeed,
                onOutput = actions.onOutput,
                onRotate = actions.onRotate,
                onToggleLibrary = actions.onToggleLibrary,
                onRadio = actions.onRadio,
                onVolumeStep = actions.onVolumeStep,
                onToggleMute = actions.onToggleMute,
                onNavigateSettings = actions.onNavigateSettings,
                onNavigateSearch = actions.onNavigateSearch,
                onNavigateHome = actions.onNavigateHome,
                onClose = { activeSubPage = ActiveMochySubPage.NONE },
                onSeekTo = actions.onSeekTo,
                onSeekRelative = actions.onSeekRelative,
                onVolumeChange = actions.onVolumeChange,
                onToggleSetting = actions.onToggleSetting,
                onSetSetting = actions.onSetSetting,
                onOpenCustomSheet = actions.onOpenCustomSheet,
            )
        }

    val customSheetActions =
        remember(actions) {
            MochySkinActions(
                onPlayPause = actions.onPlayPause,
                onPlay = actions.onPlay,
                onPause = actions.onPause,
                onNext = actions.onNext,
                onPrevious = actions.onPrevious,
                onLike = actions.onLike,
                onShuffle = actions.onShuffle,
                onRepeat = actions.onRepeat,
                onLyrics = {
                    activeCustomSheetId = null
                    actions.onLyrics()
                },
                onLyricsOptions = {
                    activeCustomSheetId = null
                    actions.onLyricsOptions()
                },
                onQueue = {
                    activeCustomSheetId = null
                    actions.onQueue()
                },
                onSelectQueueItem = actions.onSelectQueueItem,
                onAddToPlaylist = {
                    activeCustomSheetId = null
                    actions.onAddToPlaylist()
                },
                onSleepTimer = {
                    activeCustomSheetId = null
                    actions.onSleepTimer()
                },
                onDownload = actions.onDownload,
                onShare = {
                    activeCustomSheetId = null
                    actions.onShare()
                },
                onSongDetails = {
                    activeCustomSheetId = null
                    actions.onSongDetails()
                },
                onAlbum = {
                    activeCustomSheetId = null
                    actions.onAlbum()
                },
                onArtist = {
                    activeCustomSheetId = null
                    actions.onArtist()
                },
                onMenu = {
                    activeCustomSheetId = null
                    actions.onMenu()
                },
                onOtherMenu = {
                    activeCustomSheetId = null
                    actions.onOtherMenu()
                },
                onCustomise = {
                    activeCustomSheetId = null
                    actions.onCustomise()
                },
                onEqualizer = {
                    activeCustomSheetId = null
                    actions.onEqualizer()
                },
                onSpeed = {
                    activeCustomSheetId = null
                    actions.onSpeed()
                },
                onOutput = actions.onOutput,
                onRotate = {
                    activeCustomSheetId = null
                    actions.onRotate()
                },
                onToggleLibrary = actions.onToggleLibrary,
                onRadio = actions.onRadio,
                onVolumeStep = actions.onVolumeStep,
                onToggleMute = actions.onToggleMute,
                onNavigateSettings = {
                    activeCustomSheetId = null
                    actions.onNavigateSettings()
                },
                onNavigateSearch = {
                    activeCustomSheetId = null
                    actions.onNavigateSearch()
                },
                onNavigateHome = {
                    activeCustomSheetId = null
                    actions.onNavigateHome()
                },
                onClose = { activeCustomSheetId = null },
                onSeekTo = actions.onSeekTo,
                onSeekRelative = actions.onSeekRelative,
                onVolumeChange = actions.onVolumeChange,
                onToggleSetting = actions.onToggleSetting,
                onSetSetting = actions.onSetSetting,
                onOpenCustomSheet = actions.onOpenCustomSheet,
            )
        }

    val reducedMotion = rememberReducedMotion()
    val lyricsFallbackTitle = stringResource(R.string.vibra_lyrics)
    val coveredState = rememberUpdatedState(isCoveredByOverlay)
    val anyDslOverlayState = rememberUpdatedState(anyDslOverlayOpen)
    val modalOverlayState = rememberUpdatedState(modalOverlayOpen)
    val subPageOpenState = rememberUpdatedState(subPageOpen)
    val reducedMotionState = rememberUpdatedState(reducedMotion)

    val canTickMainCanvas =
        remember(sheet, coveredState, anyDslOverlayState, reducedMotionState) {
            {
                sheet.isOpenOrOpening &&
                    !sheet.isDragging &&
                    sheet.progress >= 0.995f &&
                    !coveredState.value &&
                    !anyDslOverlayState.value &&
                    !reducedMotionState.value
            }
        }
    val canTickSubPage =
        remember(sheet, coveredState, modalOverlayState, subPageOpenState, reducedMotionState) {
            {
                sheet.isOpenOrOpening &&
                    !sheet.isDragging &&
                    sheet.progress >= 0.995f &&
                    subPageOpenState.value &&
                    !coveredState.value &&
                    !modalOverlayState.value &&
                    !reducedMotionState.value
            }
        }
    val customSheetOpenState = rememberUpdatedState(activeCustomSheet != null)
    val nonSheetModalState = rememberUpdatedState(nonSheetModalOpen)
    val canTickCustomSheet =
        remember(sheet) {
            {
                sheet.isOpenOrOpening &&
                    !sheet.isDragging &&
                    sheet.progress >= 0.995f &&
                    customSheetOpenState.value &&
                    !coveredState.value &&
                    !nonSheetModalState.value &&
                    !reducedMotionState.value
            }
        }

    Box(modifier = modifier.fillMaxSize()) {
        MochyPlayerDslCanvas(
            document = document,
            player = player,
            settings = effectiveSettings,
            snapshot = snapshot,
            lyricsSnippet = lyricsSnippet,
            lyricClock = lyricClock,
            lyricsSyncOffsetMs = lyricsSyncOffset,
            scrubState = scrubState,
            clock = clock,
            actions = actions,
            accentColor = accentColor,
            canTickProvider = canTickMainCanvas,
            modifier = Modifier.fillMaxSize(),
            sheet = sheet,
            canCollapseByDrag = canCollapseByDrag,
            onScrollAtTopChanged = onScrollAtTopChanged,
            coverMotionOverlay = coverMotionOverlay,
            onCoverSlotMeasured = onCoverSlotMeasured,
            onClearCoverSlot = onClearCoverSlot,
            coverVisibilityAlpha = coverVisibilityAlpha,
        )

        val presentedKind = if (activeSubPage != ActiveMochySubPage.NONE) activeSubPage else lastPresentedSubPage
        val presentedSubPage =
            when (presentedKind) {
                ActiveMochySubPage.LYRICS -> player.lyricsPage
                ActiveMochySubPage.QUEUE -> player.queuePage
                ActiveMochySubPage.NONE -> null
            }
        val enterAnim =
            remember(reducedMotion) {
                if (reducedMotion) {
                    fadeIn(tween(0))
                } else {
                    fadeIn(tween(180)) + slideInVertically(tween(220)) { it / 16 }
                }
            }
        val exitAnim =
            remember(reducedMotion) {
                if (reducedMotion) {
                    fadeOut(tween(0))
                } else {
                    fadeOut(tween(150)) + slideOutVertically(tween(170)) { it / 16 }
                }
            }

        AnimatedVisibility(
            visible = subPageOpen && presentedSubPage != null,
            enter = enterAnim,
            exit = exitAnim,
            modifier = Modifier.fillMaxSize(),
        ) {
            if (presentedSubPage != null) {
                MochySubPageCanvas(
                    document = document,
                    player = player,
                    subPage = presentedSubPage,
                    fallbackTitle = if (presentedKind == ActiveMochySubPage.LYRICS) lyricsFallbackTitle else queueFallbackTitle,
                    settings = effectiveSettings,
                    snapshot = snapshot,
                    lyricsSnippet = lyricsSnippet,
                    lyricClock = lyricClock,
                    scrubState = scrubState,
                    clock = subPageClock,
                    actions = subPageActions,
                    accentColor = accentColor,
                    canTickProvider = canTickSubPage,
                    lyricsSyncOffsetMs = lyricsSyncOffset,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        // Module-defined custom bottom sheet (`manifest.sheets[id]`, e.g. MikuPixel `sound`).
        if (activeCustomSheet != null) {
            val sheetCorner = RoundedCornerShape(topStart = activeCustomSheet.corner.dp, topEnd = activeCustomSheet.corner.dp)
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = activeCustomSheet.dim))
                            .pointerInput(Unit) { detectTapGestures { activeCustomSheetId = null } }
                            .pointerInput(Unit) { detectVerticalDragGestures { change, _ -> change.consume() } },
                )
                val heightFrac = activeCustomSheet.heightFraction ?: 0.6f
                Box(
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .fillMaxHeight(heightFrac)
                            .clip(sheetCorner),
                ) {
                    MochySubPageCanvas(
                        document = document,
                        player = player,
                        subPage = activeCustomSheet.layout,
                        fallbackTitle = activeCustomSheet.id,
                        settings = effectiveSettings,
                        snapshot = snapshot,
                        lyricsSnippet = lyricsSnippet,
                        lyricClock = lyricClock,
                        scrubState = scrubState,
                        clock = customSheetClock,
                        actions = customSheetActions,
                        accentColor = accentColor,
                        canTickProvider = canTickCustomSheet,
                        isModalSheet = true,
                        lyricsSyncOffsetMs = lyricsSyncOffset,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        MochyPlayerMenuOverlay(
            open = showDslMenu,
            player = player,
            hasSkinSettings = document.settings.isNotEmpty(),
            bundleDirPath = document.bundleDirPath,
            accentColor = accentColor,
            conditionCtx = menuConditionCtx,
            settings = effectiveSettings,
            snapshot = snapshot,
            actions = actions,
            onOpenNativeMenu = onShowPlayerMenu,
            onDismiss = { showDslMenu = false },
        )

        // 1:1 Mochy-Music menu chevron trigger (OUTSIDE ScaledContent, ABOVE menu scrim so tap toggles cleanly).
        if (!subPageOpen && activeCustomSheet == null && player.menuButtonSpec.side != "hidden") {
            MochyMenuChevronButton(
                open = showDslMenu,
                player = player,
                bundleDirPath = document.bundleDirPath,
                accentColor = accentColor,
                settings = effectiveSettings,
                onToggle = { nextOpen -> showDslMenu = nextOpen },
            )
        }
    }

    if (showSpeedDialog) {
        TempoPitchDialog(
            onDismiss = { showSpeedDialog = false },
        )
    }

    if (showEqualizerDialog) {
        val localPlayerSessionId =
            moe.rukamori.archivetune.LocalPlayerConnection.current?.localPlayer?.audioSessionId ?: 0
        val openSystemEq =
            moe.rukamori.archivetune.ui.menu.rememberSystemEqualizerAction(localPlayerSessionId)
        moe.rukamori.archivetune.ui.menu.EqualizerDialog(
            onDismiss = { showEqualizerDialog = false },
            openSystemEqualizer = openSystemEq,
        )
    }

    if (showCustomiseSheet) {
        MochySkinCustomiseSheet(
            document = document,
            player = player,
            currentValues = effectiveSettings,
            onSetValue = { key, value ->
                registry.settingsStore.setSetting(document.moduleId, key, value)
            },
            onResetDefaults = {
                registry.settingsStore.resetModule(document.moduleId)
            },
            onDismiss = { showCustomiseSheet = false },
        )
    }
}

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

private fun readMusicVolumeFraction(audioManager: AudioManager?): Float {
    val am = audioManager ?: return 0.7f
    val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    if (max <= 0) return 0.7f
    val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
    return (cur.toFloat() / max.toFloat()).coerceIn(0f, 1f)
}

private fun findCurrentLyricIndex(
    entries: List<LyricsEntry>,
    positionMs: Long,
): Int {
    if (entries.isEmpty()) return -1
    var lo = 0
    var hi = entries.lastIndex
    var best = -1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        if (entries[mid].time <= positionMs + 120L) {
            best = mid
            lo = mid + 1
        } else {
            hi = mid - 1
        }
    }
    return best
}
