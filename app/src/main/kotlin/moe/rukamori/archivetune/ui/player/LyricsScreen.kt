/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package moe.rukamori.archivetune.ui.player

import android.content.res.Configuration
import android.graphics.Bitmap
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import app.vibra.ui.lyrics.VibraLiveSyncOffsetBar
import app.vibra.ui.lyrics.rememberLegacyLyricsCardSaver
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.C
import androidx.media3.common.Player.STATE_BUFFERING
import androidx.media3.common.Player.STATE_READY
import androidx.navigation.NavController
import moe.rukamori.archivetune.db.entities.needsRemoteFetch
import app.vibra.ui.components.ArtworkAccent
import app.vibra.ui.components.ArtworkAtmosphere
import app.vibra.ui.components.VibraGlyphButton
import app.vibra.ui.components.VibraPlayButton
import app.vibra.ui.components.VibraSeekBar
import app.vibra.ui.components.rememberPlayerAccent
import app.vibra.ui.player.PlayerSubScreenTopBar
import app.vibra.ui.player.PlayerTopBarTotalHeight
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import dagger.hilt.android.EntryPointAccessors
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.LocalDatabase
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.EnableHapticFeedbackKey
import moe.rukamori.archivetune.constants.LyricsMode
import moe.rukamori.archivetune.extensions.togglePlayPause
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.ui.component.LocalMenuState
import moe.rukamori.archivetune.ui.component.LyricsEnhanced
import moe.rukamori.archivetune.ui.component.LyricsV2
import moe.rukamori.archivetune.ui.menu.LyricsMenu
import moe.rukamori.archivetune.utils.makeTimeString
import moe.rukamori.archivetune.utils.rememberPreference
import moe.rukamori.archivetune.viewmodels.LyricsRenderScreenState
import moe.rukamori.archivetune.viewmodels.LyricsRenderViewModel

@Composable
fun LyricsScreen(
    mediaMetadata: MediaMetadata,
    onBackClick: () -> Unit,
    navController: NavController,
    lyricsSyncOffset: Int,
    onLyricsSyncOffsetChange: (Int) -> Unit,
    onQueueClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    backHandlerEnabled: Boolean = true,
    // Vibra: when set, the lyrics are part of the player — no backdrop and no controls of
    // their own; they end this far above the navigation bar, where the player keeps its
    // slider and transport (and those stay touchable).
    embeddedControlsInset: Dp? = null,
    lyricsRenderViewModel: LyricsRenderViewModel = hiltViewModel(),
    paneActive: Boolean = true,
    openProgress: () -> Float = { 1f },
    showTopBar: Boolean = true,
    onRegisterMoreAction: (((() -> Unit)?) -> Unit)? = null,
    onTopEdgeFractionChange: (Float) -> Unit = {},
) {
    val playerConnection = LocalPlayerConnection.current ?: return
    val context = LocalContext.current
    val menuState = LocalMenuState.current
    val database = LocalDatabase.current
    val view = LocalView.current

    val playbackState by playerConnection.playbackState.collectAsStateWithLifecycle()
    val isPlaying by playerConnection.isPlaying.collectAsStateWithLifecycle()
    val canSkipPrevious by playerConnection.canSkipPrevious.collectAsStateWithLifecycle()
    val canSkipNext by playerConnection.canSkipNext.collectAsStateWithLifecycle()
    val currentLyrics by playerConnection.currentLyrics.collectAsStateWithLifecycle(initialValue = null)
    val lyricsSnapshot by lyricsRenderViewModel.state.collectAsStateWithLifecycle()
    val lyricsRenderState = lyricsSnapshot.forMedia(mediaMetadata.id)

    val (enableHapticFeedback) = rememberPreference(EnableHapticFeedbackKey, true)
    val lyricsMode = LyricsMode.ENHANCED
    val saveLegacy = rememberLegacyLyricsCardSaver()
    val embedded = embeddedControlsInset != null
    // Vibra: reuse the Player's already-extracted accent when embedded instead of running a duplicate palette job.
    val accent =
        if (embedded) {
            app.vibra.ui.player.LocalPlayerAccent.current
        } else {
            rememberPlayerAccent(mediaMetadata.thumbnailUrl)
        }

    val haptics = app.vibra.ui.haptics.rememberVibraHaptics()
    val hapticClick =
        remember(haptics) {
            {
                haptics.press()
            }
        }
    val lyricsHelper =
        remember(context) {
            EntryPointAccessors
                .fromApplication(
                    context.applicationContext,
                    moe.rukamori.archivetune.di.LyricsHelperEntryPoint::class.java,
                ).lyricsHelper()
    }

    LaunchedEffect(mediaMetadata.id, currentLyrics?.lyrics) {
        if (mediaMetadata.isPodcast) return@LaunchedEffect
        if (!currentLyrics.needsRemoteFetch()) return@LaunchedEffect
        try {
            val existingLyrics =
                withContext(Dispatchers.IO) {
                    database.lyrics(mediaMetadata.id).first()
                }
            if (!existingLyrics.needsRemoteFetch()) return@LaunchedEffect

            val fetched =
                withContext(Dispatchers.IO) {
                    lyricsHelper.getFetchedLyrics(mediaMetadata)
                }
            if (fetched.shouldPersist) {
                withContext(Dispatchers.IO) {
                    database.query {
                        saveFetchedLyrics(
                            id = mediaMetadata.id,
                            lyrics = fetched.lyrics,
                        )
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    val positionState = remember(mediaMetadata.id) { mutableLongStateOf(0L) }
    val durationState = remember(mediaMetadata.id) { mutableLongStateOf(C.TIME_UNSET) }
    var sliderPosition by remember(mediaMetadata.id) { mutableStateOf<Long?>(null) }

    val lyricsDurationMs = durationState.longValue.takeIf { it != C.TIME_UNSET } ?: 0L
    LaunchedEffect(mediaMetadata.id, lyricsDurationMs) {
        lyricsRenderViewModel.bind(mediaMetadata.id, lyricsDurationMs)
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    // Vibra: key on playerConnection and read activePlayerOrNull so MusicService/Player is not retained across disposal.
    LaunchedEffect(lifecycleOwner, playerConnection, playbackState, mediaMetadata.id, embedded, isPlaying) {
        if (playbackState != STATE_READY && playbackState != STATE_BUFFERING) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            snapshotFlow { !playerConnection.isDisposed }.collectLatest { active ->
                if (!active) return@collectLatest
                val initialPlayer = playerConnection.activePlayerOrNull ?: return@collectLatest
                positionState.longValue = initialPlayer.currentPosition.coerceAtLeast(0L)
                durationState.longValue = initialPlayer.duration
                if (embedded || !isPlaying) return@collectLatest
                while (isActive) {
                    delay(250)
                    val activePlayer = playerConnection.activePlayerOrNull ?: break
                    positionState.longValue = activePlayer.currentPosition.coerceAtLeast(0L)
                    durationState.longValue = activePlayer.duration
                }
            }
        }
    }

    var showLiveSyncOffset by remember(mediaMetadata.id) { mutableStateOf(false) }
    // Vibra: increments when the user picks "Share verses" in LyricsMenu.
    var shareSelectionTrigger by remember(mediaMetadata.id) { mutableIntStateOf(0) }
    val latestOnLyricsSyncOffsetChange by rememberUpdatedState(onLyricsSyncOffsetChange)

    LaunchedEffect(mediaMetadata.id, currentLyrics?.syncOffsetMs) {
        val persisted = currentLyrics?.syncOffsetMs ?: return@LaunchedEffect
        latestOnLyricsSyncOffsetChange(persisted)
    }

    val persistSyncOffset =
        remember(mediaMetadata.id, database) {
            { offset: Int ->
                val clamped = offset.coerceIn(-5000, 5000)
                latestOnLyricsSyncOffsetChange(clamped)
                database.query {
                    updateLyricsSyncOffset(mediaMetadata.id, clamped)
                }
            }
        }

    val showLyricsMenu = {
        menuState.show {
            LyricsMenu(
                lyricsProvider = { currentLyrics },
                mediaMetadataProvider = { mediaMetadata },
                lyricsSyncOffset = lyricsSyncOffset,
                onLyricsSyncOffsetChange = persistSyncOffset,
                onDismiss = menuState::dismiss,
                lyricsRenderViewModel = lyricsRenderViewModel,
                onOpenLiveSyncOffset = { showLiveSyncOffset = true },
                // Vibra: only expose verse share selection in Enhanced mode where LyricsEnhanced consumes the trigger.
                onStartShareSelection =
                    if (lyricsMode == LyricsMode.ENHANCED) {
                        { shareSelectionTrigger++ }
                    } else {
                        null
                    },
            )
        }
    }
    val latestShowLyricsMenu by rememberUpdatedState(showLyricsMenu)
    DisposableEffect(onRegisterMoreAction) {
        onRegisterMoreAction?.invoke { latestShowLyricsMenu() }
        onDispose { onRegisterMoreAction?.invoke(null) }
    }

    val isLoading = playbackState == STATE_BUFFERING || sliderPosition != null
    val orientation = LocalConfiguration.current.orientation
    val seekTo = { position: Long ->
        playerConnection.seekTo(position)
        positionState.longValue = position
    }
    val controls: @Composable (Modifier) -> Unit = { controlsModifier ->
        VibraLyricsControls(
            positionProvider = { positionState.longValue },
            durationProvider = { durationState.longValue },
            isPlaying = isPlaying,
            isLoading = isLoading,
            canSkipPrevious = canSkipPrevious,
            canSkipNext = canSkipNext,
            accent = accent,
            onScrub = { fraction ->
                sliderPosition = fraction?.let { (it * durationState.longValue.coerceAtLeast(0L)).toLong() }
            },
            onSeek = { fraction ->
                seekTo((fraction * durationState.longValue.coerceAtLeast(0L)).toLong())
                sliderPosition = null
            },
            onPreviousClick = {
                hapticClick()
                playerConnection.seekToPrevious()
            },
            onPlayPauseClick = playerConnection::togglePlayPause,
            onNextClick = {
                hapticClick()
                playerConnection.seekToNext()
            },
            modifier = controlsModifier,
        )
    }

    BackHandler(enabled = showLiveSyncOffset) { showLiveSyncOffset = false }
    BackHandler(enabled = backHandlerEnabled && !showLiveSyncOffset, onBack = onBackClick)

    // Vibra: preserve top inset when the player hides the system status bar.
    val statusTop = app.vibra.ui.player.rememberStableStatusBarTopDp()
    val topBarInset = statusTop + PlayerTopBarTotalHeight

    androidx.compose.runtime.CompositionLocalProvider(
        app.vibra.ui.theme.LocalVibraContentSurfaceTint provides accent.color,
    ) {
    Box(
        modifier =
            if (embedded) {
                modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(bottom = embeddedControlsInset)
            } else {
                modifier.fillMaxSize()
            },
    ) {
        if (!embedded) ArtworkAtmosphere(url = mediaMetadata.thumbnailUrl, dim = 0.45f, modifier = Modifier.fillMaxSize())

        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .consumeUnhandledPointerInput(),
        )

        if (orientation == Configuration.ORIENTATION_LANDSCAPE) {
            Row(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .then(if (embedded) Modifier else Modifier.windowInsetsPadding(WindowInsets.navigationBars))
                        .padding(horizontal = 36.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LyricsPane(
                    lyricsMode = lyricsMode,
                    saveLegacy = saveLegacy,
                    exportTint = accent.color,
                    lyricsState = lyricsRenderState,
                    paneActive = paneActive,
                    openProgress = openProgress,
                    sliderPositionProvider = { sliderPosition },
                    lyricsSyncOffset = lyricsSyncOffset,
                    topInset = topBarInset,
                    horizontalPadding = 0.dp,
                    onTopEdgeFractionChange = onTopEdgeFractionChange,
                    shareSelectionTrigger = shareSelectionTrigger,
                    modifier =
                        Modifier
                            .weight(1.15f)
                            .fillMaxHeight()
                            .padding(end = 32.dp),
                )
                controls(
                    Modifier
                        .weight(0.85f)
                        .widthIn(max = 420.dp),
                )
            }
        } else if (embedded) {
            // Full-bleed lyrics behind PlayerUnifiedTopBar (identical to VibraQueuePanel).
            LyricsPane(
                lyricsMode = lyricsMode,
                saveLegacy = saveLegacy,
                exportTint = accent.color,
                lyricsState = lyricsRenderState,
                paneActive = paneActive,
                openProgress = openProgress,
                sliderPositionProvider = { sliderPosition },
                lyricsSyncOffset = lyricsSyncOffset,
                topInset = topBarInset,
                horizontalPadding = VibraDimens.Gutter,
                onTopEdgeFractionChange = onTopEdgeFractionChange,
                shareSelectionTrigger = shareSelectionTrigger,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.navigationBars),
            ) {
                LyricsPane(
                    lyricsMode = lyricsMode,
                    saveLegacy = saveLegacy,
                    exportTint = accent.color,
                    lyricsState = lyricsRenderState,
                    paneActive = paneActive,
                    openProgress = openProgress,
                    sliderPositionProvider = { sliderPosition },
                    lyricsSyncOffset = lyricsSyncOffset,
                    topInset = if (showTopBar) topBarInset else 0.dp,
                    horizontalPadding = VibraDimens.Gutter,
                    onTopEdgeFractionChange = onTopEdgeFractionChange,
                    shareSelectionTrigger = shareSelectionTrigger,
                    modifier =
                        Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                )
                controls(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = VibraDimens.Gutter, vertical = 16.dp),
                )
            }
        }

        if (showTopBar) {
            PlayerSubScreenTopBar(
                onBack = onBackClick,
                title = mediaMetadata.title,
                artworkUrl = mediaMetadata.thumbnailUrl,
                onMoreClick = showLyricsMenu,
                moreContentDescription = stringResource(R.string.more_options),
                modifier =
                    Modifier
                        .align(Alignment.TopCenter)
                        .graphicsLayer {
                            val p = ((openProgress() - 0.50f) / 0.45f).coerceIn(0f, 1f)
                            alpha = p
                        },
            )
        }

        AnimatedVisibility(
            visible = showLiveSyncOffset,
            enter = fadeIn(Liquid.effects()) + slideInVertically(Liquid.spatial()) { it / 2 },
            exit = fadeOut(Liquid.effects()) + slideOutVertically(Liquid.spatial()) { it / 2 },
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .then(if (embedded) Modifier else Modifier.windowInsetsPadding(WindowInsets.navigationBars))
                    .padding(horizontal = 16.dp, vertical = if (embedded) 10.dp else 120.dp),
        ) {
            VibraLiveSyncOffsetBar(
                offsetMs = lyricsSyncOffset,
                onOffsetChange = persistSyncOffset,
                onClose = { showLiveSyncOffset = false },
            )
        }
    }
    }
}

/** The lyrics themselves; unified VIBRA v2 top/bottom progressive blur & dissolve live in [LyricsEnhanced]. */
@Composable
private fun LyricsPane(
    lyricsMode: LyricsMode,
    saveLegacy: suspend (Bitmap, String) -> Unit,
    exportTint: Color,
    lyricsState: LyricsRenderScreenState,
    sliderPositionProvider: () -> Long?,
    lyricsSyncOffset: Int,
    paneActive: Boolean,
    openProgress: () -> Float = { 1f },
    topInset: Dp = 0.dp,
    horizontalPadding: Dp = VibraDimens.Gutter,
    onTopEdgeFractionChange: (Float) -> Unit = {},
    shareSelectionTrigger: Int = 0,
    modifier: Modifier = Modifier,
) {
    val legacyV2EdgeModifier =
        if (lyricsMode == LyricsMode.V2) {
            Modifier
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithCache {
                    val edgeMask =
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            EdgeFade to Color.Black,
                            1f - EdgeFade to Color.Black,
                            1f to Color.Transparent,
                        )
                    onDrawWithContent {
                        drawContent()
                        drawRect(
                            brush = edgeMask,
                            blendMode = BlendMode.DstIn,
                        )
                    }
                }.padding(horizontal = horizontalPadding)
        } else {
            Modifier
        }
    LyricsContent(
        lyricsMode = lyricsMode,
        saveLegacy = saveLegacy,
        exportTint = exportTint,
        lyricsState = lyricsState,
        sliderPositionProvider = sliderPositionProvider,
        lyricsSyncOffset = lyricsSyncOffset,
        paneActive = paneActive,
        openProgress = openProgress,
        topInset = topInset,
        horizontalPadding = horizontalPadding,
        onTopEdgeFractionChange = onTopEdgeFractionChange,
        shareSelectionTrigger = shareSelectionTrigger,
        modifier = modifier,
        lyricsListModifier = legacyV2EdgeModifier,
        textColor = Color.White,
    )
}

/**
 * Progress and transport, the same components as the player: the thin wavy slider and
 * the cookie play button in the cover's accent, flanked by the skip glyphs.
 */
@Composable
private fun VibraLyricsControls(
    positionProvider: () -> Long,
    durationProvider: () -> Long,
    isPlaying: Boolean,
    isLoading: Boolean,
    canSkipPrevious: Boolean,
    canSkipNext: Boolean,
    accent: ArtworkAccent,
    onScrub: (Float?) -> Unit,
    onSeek: (Float) -> Unit,
    onPreviousClick: () -> Unit,
    onPlayPauseClick: () -> Unit,
    onNextClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Vibra: respect active PlayerStyleSpec (vibra, Classic, or declarative Mochy skin) in landscape/standalone lyrics.
    val playerStyle = app.vibra.ui.player.LocalPlayerStyleSpec.current
    val isWavy = playerStyle.seekBarStyle == app.vibra.ui.player.PlayerSeekBarStyle.WAVY_VIBRA
    val isAppleLine = playerStyle.seekBarStyle == app.vibra.ui.player.PlayerSeekBarStyle.APPLE_LINE
    val fixedAccent = playerStyle.fixedAccentColorArgb?.let { Color(it) }
    val resolvedAccentColor = fixedAccent ?: accent.color
    val resolvedAccentOn =
        remember(fixedAccent, accent.on) {
            fixedAccent?.let { app.vibra.ui.player.resolveHighContrastOnColor(it) } ?: accent.on
        }
    val isCookiePlay = playerStyle.usesCookiePlayButton
    val isPlainPlay = playerStyle.playButtonStyle == app.vibra.ui.player.PlayerPlayButtonStyle.PLAIN_GLYPH
    val playContainerColor =
        when (playerStyle.playButtonStyle) {
            app.vibra.ui.player.PlayerPlayButtonStyle.COOKIE_ACCENT,
            app.vibra.ui.player.PlayerPlayButtonStyle.CIRCLE_ACCENT -> resolvedAccentColor
            app.vibra.ui.player.PlayerPlayButtonStyle.CIRCLE_CONTRAST -> Color.White
            app.vibra.ui.player.PlayerPlayButtonStyle.PLAIN_GLYPH -> Color.Transparent
        }
    val playContentColor =
        when (playerStyle.playButtonStyle) {
            app.vibra.ui.player.PlayerPlayButtonStyle.COOKIE_ACCENT,
            app.vibra.ui.player.PlayerPlayButtonStyle.CIRCLE_ACCENT -> resolvedAccentOn
            app.vibra.ui.player.PlayerPlayButtonStyle.CIRCLE_CONTRAST -> app.vibra.ui.theme.VibraNoir.OnAccent
            app.vibra.ui.player.PlayerPlayButtonStyle.PLAIN_GLYPH -> Color.White
        }
    val resolvedSeekFill =
        remember(fixedAccent, isAppleLine, resolvedAccentColor) {
            when {
                fixedAccent != null ->
                    app.vibra.ui.player.resolvePlainGlyphAccentTint(
                        fixedAccent,
                        app.vibra.ui.theme.VibraNoir.Back,
                    )
                isAppleLine -> Color.White
                else -> resolvedAccentColor
            }
        }
    var scrubFraction by remember { mutableStateOf<Float?>(null) }
    val validDuration = { durationProvider().takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L }
    Column(modifier = modifier) {
        VibraSeekBar(
            fraction = {
                val duration = validDuration()
                val scrub = scrubFraction
                when {
                    scrub != null -> scrub
                    duration > 0L -> (positionProvider().toFloat() / duration).coerceIn(0f, 1f)
                    else -> 0f
                }
            },
            durationMs = validDuration,
            onScrub = {
                scrubFraction = it
                onScrub(it)
            },
            onSeek = onSeek,
            trackColor = Color.White.copy(alpha = 0.24f),
            fillColor = resolvedSeekFill,
            wavy = isWavy && isPlaying,
            style = playerStyle.seekBarStyle,
        )
        VibraLyricsTimeRow(
            positionProvider = positionProvider,
            durationProvider = validDuration,
            scrubFraction = { scrubFraction },
        )
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VibraGlyphButton(
                icon = VibraIcons.RewindBack,
                contentDescription = stringResource(R.string.vibra_skip_previous),
                onClick = onPreviousClick,
                enabled = canSkipPrevious,
                tint = Color.White,
                size = 56.dp,
                iconSize = 26.dp,
            )
            VibraPlayButton(
                isPlaying = isPlaying,
                isBuffering = isLoading,
                onClick = onPlayPauseClick,
                size = 68.dp,
                containerColor = playContainerColor,
                contentColor = playContentColor,
                morphToCircleWhenPaused = isCookiePlay,
                spinActive = { isCookiePlay },
                circularStatic = !isCookiePlay,
                plainGlyphOnly = isPlainPlay,
                iconSize = if (isPlainPlay) 38.dp else 68.dp * 0.40f,
                morphPlayPauseIcon = playerStyle.morphPlayPauseIcon,
            )
            VibraGlyphButton(
                icon = VibraIcons.RewindForward,
                contentDescription = stringResource(R.string.vibra_skip_next),
                onClick = onNextClick,
                enabled = canSkipNext,
                tint = Color.White,
                size = 56.dp,
                iconSize = 26.dp,
            )
        }
    }
}

/** Isolated time labels so position ticks never recompose the lyrics transport buttons. */
@Composable
private fun VibraLyricsTimeRow(
    positionProvider: () -> Long,
    durationProvider: () -> Long,
    scrubFraction: () -> Float?,
) {
    val duration = durationProvider()
    val position = scrubFraction()?.let { (it * duration).toLong() } ?: positionProvider()
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(text = makeTimeString(position), style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.64f))
        Spacer(modifier = Modifier.weight(1f))
        Text(
            text = if (duration > 0L) "-" + makeTimeString((duration - position).coerceAtLeast(0L)) else "",
            style = MaterialTheme.typography.labelMedium,
            color = Color.White.copy(alpha = 0.64f),
        )
    }
}

/** Share of the lyrics pane's height over which lines fade in/out at the edges (the only edge fade). */
private const val EdgeFade = 0.1f

@Composable
private fun LyricsContent(
    lyricsMode: LyricsMode,
    saveLegacy: suspend (Bitmap, String) -> Unit,
    exportTint: Color,
    lyricsState: LyricsRenderScreenState,
    sliderPositionProvider: () -> Long?,
    lyricsSyncOffset: Int,
    textColor: Color,
    paneActive: Boolean,
    openProgress: () -> Float = { 1f },
    topInset: Dp = 0.dp,
    horizontalPadding: Dp = VibraDimens.Gutter,
    onTopEdgeFractionChange: (Float) -> Unit = {},
    shareSelectionTrigger: Int = 0,
    modifier: Modifier = Modifier,
    lyricsListModifier: Modifier = Modifier,
) {
    when (lyricsMode) {
        LyricsMode.V2 -> {
            LyricsV2(
                lyricsState = lyricsState,
                sliderPositionProvider = sliderPositionProvider,
                lyricsSyncOffset = lyricsSyncOffset,
                modifier = modifier.then(lyricsListModifier),
                textColorOverride = textColor,
            )
        }

        LyricsMode.ENHANCED -> {
            LyricsEnhanced(
                lyricsState = lyricsState,
                saveLegacy = saveLegacy,
                exportTint = exportTint,
                sliderPositionProvider = sliderPositionProvider,
                lyricsSyncOffset = lyricsSyncOffset,
                modifier = modifier,
                lyricsListModifier = lyricsListModifier,
                textColorOverride = textColor,
                paneActive = paneActive,
                openProgress = openProgress,
                topInset = topInset,
                horizontalPadding = horizontalPadding,
                onTopEdgeFractionChange = onTopEdgeFractionChange,
                shareSelectionTrigger = shareSelectionTrigger,
            )
        }
    }
}
