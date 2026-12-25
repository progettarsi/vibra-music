/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)

package app.vibra.ui.profile

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.ui.components.CompactRhythmChart
import app.vibra.ui.detail.VibraAutoDjBlurCrossfade
import app.vibra.ui.detail.VibraRevealTokens
import app.vibra.ui.motion.VibraPressScale
import app.vibra.ui.motion.vibraPressScale
import app.vibra.ui.components.LocalVibraHazeState
import app.vibra.ui.components.LocalVibraSharedBlur
import app.vibra.ui.components.OrganicAccentBackdrop
import app.vibra.ui.components.OrganicArtistAvatar
import app.vibra.ui.components.ProvideVibraBlurStack
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.StatsAmbientGlow
import app.vibra.ui.components.StatsKpiTile
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraBlurRegion
import app.vibra.ui.components.VibraCollapsibleGlassPillButton
import app.vibra.ui.components.VibraFloatingTopBar
import app.vibra.ui.components.VibraMessageCard
import app.vibra.ui.components.VibraSectionHeader
import app.vibra.ui.components.VibraSkeletonBox
import app.vibra.ui.components.VibraSongRowSkeleton
import app.vibra.ui.components.VibraTrackSubtitleRow
import app.vibra.ui.components.rememberQuantizedEdgeBlur
import app.vibra.ui.components.rememberScreenHazeSource
import app.vibra.ui.components.rememberSkeletonAlphaState
import app.vibra.ui.components.rememberStatsAccentState
import app.vibra.ui.components.rememberVibraSharedBlurLayer
import app.vibra.ui.components.vibraGlassCard
import app.vibra.ui.components.vibraSharedBlurSource
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.home.HomeCoverBottomScrimBrush
import app.vibra.ui.library.VibraStatsViewModel
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.navigation.rememberVibraItemActions
import app.vibra.ui.shell.LocalPageFlight
import app.vibra.ui.shell.LocalStatsFlight
import app.vibra.ui.shell.StatsCardBounds
import app.vibra.ui.shell.StatsOpeningSeed
import app.vibra.ui.shell.StatsTransitionChoreography
import app.vibra.ui.theme.LocalVibraContentSurfaceTint
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraDisplay
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraTheme
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.AccountNameKey
import moe.rukamori.archivetune.db.entities.Album
import moe.rukamori.archivetune.db.entities.Artist
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.ui.utils.navigateToArtist
import moe.rukamori.archivetune.utils.rememberPreference

/** Selectable time ranges. */
enum class StatsPeriod(
    @StringRes val label: Int,
    val days: Long?,
) {
    Week(R.string.vibra_period_week, 7),
    Month(R.string.vibra_period_month, 30),
    Year(R.string.vibra_period_year, 365),
    AllTime(R.string.vibra_period_all, null),
}

@Immutable
private data class HeroKpiSnapshot(
    val period: StatsPeriod,
    val isLoading: Boolean,
    val topArtistId: String?,
    val topArtistName: String,
    val topArtistThumb: String?,
    val topArtistMinutes: Int,
    val listeningMinutes: Int,
    val streakDays: Int,
)

@Immutable
private data class TopSongsPreviewSnapshot(
    val period: StatsPeriod,
    val songs: List<Song>,
    val playCounts: Map<String, Int>,
)

@Immutable
private data class TopArtistsSnapshot(
    val period: StatsPeriod,
    val artists: List<Artist>,
)

@Immutable
private data class TopAlbumsSnapshot(
    val period: StatsPeriod,
    val albums: List<Album>,
)

@Composable
fun VibraStatsScreen(navController: NavController) {
    val actions = rememberVibraItemActions(navController)
    val stats: VibraStatsViewModel = hiltViewModel()
    val selectedPeriod by stats.period.collectAsStateWithLifecycle()
    val uiState by stats.uiState.collectAsStateWithLifecycle()

    val profileStyle = rememberProfileStyle()
    val (accountName) = rememberPreference(AccountNameKey, "")
    val effectiveUserName = profileStyle.customName.ifBlank { accountName }
    val haptics = rememberVibraHaptics()
    var showWrappedExport by rememberSaveable { mutableStateOf(false) }
    var songsExpanded by rememberSaveable(selectedPeriod) { mutableStateOf(false) }
    val saveLegacyWrapped = rememberLegacyStatsWrappedSaver()

    val pageFlight = LocalPageFlight.current
    val statsFlight = LocalStatsFlight.current
    val windowSize = LocalWindowInfo.current.containerSize

    val openingSeed = statsFlight?.profileSeed
    val useOpeningSeed = uiState.isLoading && selectedPeriod == StatsPeriod.Week && openingSeed != null
    val noFavouriteLabel = stringResource(R.string.vibra_no_favourite_yet)
    val periodLabel = stringResource(uiState.period.label)

    // Atomic #1 artist snapshot paired strictly with uiState.period & artistId (zero cross-period bleed).
    val topArtistSnap = uiState.topArtist
    val effectiveTopArtistId = if (useOpeningSeed) openingSeed.topArtistId else topArtistSnap?.artistId
    val effectiveTopArtistName =
        if (useOpeningSeed) {
            openingSeed.topArtistName
        } else {
            topArtistSnap?.name ?: noFavouriteLabel
        }
    val effectiveTopArtistThumb =
        if (useOpeningSeed) {
            openingSeed.topArtistThumb
        } else {
            topArtistSnap?.imageUrl
        }
    val effectiveTopArtistMinutes =
        if (useOpeningSeed) {
            openingSeed.topArtistMinutes
        } else {
            topArtistSnap?.minutes ?: 0
        }
    val effectiveMinutes = if (useOpeningSeed) openingSeed.listeningMinutes else uiState.totalMinutes
    val effectiveStreak = if (useOpeningSeed) openingSeed.streakDays else uiState.streakDays

    val hasAnyContent = !uiState.isEmpty && (useOpeningSeed || !uiState.isLoading)
    val colors = VibraTheme.colors
    val backColor = colors.back
    val accentColorState =
        rememberStatsAccentState(
            artworkUrl = effectiveTopArtistThumb,
            hasData = hasAnyContent && (effectiveMinutes > 0 || !effectiveTopArtistThumb.isNullOrBlank()),
            backdropColor = backColor,
        )
    val glowIntensityState =
        animateFloatAsState(
            targetValue = if (uiState.isEmpty) 0f else 1f,
            animationSpec = VibraMotion.screen(),
            label = "statsGlowIntensity",
        )

    val topPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottomPadding = LocalPlayerAwareWindowInsets.current.asPaddingValues().calculateBottomPadding()
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    val triggerPx = remember(density) { with(density) { 80.dp.toPx() } }
    val glowFadePx = remember(density) { with(density) { 260.dp.toPx() } }

    // Scroll progress read only in derivedStateOf / draw / graphicsLayer (zero recompositions on scroll).
    val topBarScrollProgressState =
        remember(listState, triggerPx) {
            derivedStateOf {
                val first = listState.layoutInfo.visibleItemsInfo.firstOrNull()
                when {
                    first == null -> 0f
                    first.index > 0 -> 1f
                    else -> (-first.offset / triggerPx).coerceIn(0f, 1f)
                }
            }
        }
    val glowScrollProgressState =
        remember(listState, glowFadePx) {
            derivedStateOf {
                val first = listState.layoutInfo.visibleItemsInfo.firstOrNull()
                when {
                    first == null -> 0f
                    first.index > 1 -> 1f
                    first.index == 1 -> ((-first.offset + triggerPx) / glowFadePx).coerceIn(0f, 1f)
                    else -> (-first.offset / glowFadePx).coerceIn(0f, 1f)
                }
            }
        }
    val topBarScrollProgress: () -> Float = { topBarScrollProgressState.value }
    val glowScrollProgress: () -> Float = { glowScrollProgressState.value }

    // Single-pass shared blur architecture (AGENTS.md §1 / DESIGN.md §7)
    val scrollFeedHaze = rememberScreenHazeSource()
    val screenChromeBlur = rememberVibraSharedBlurLayer("StatsChrome", region = VibraBlurRegion.TopStrip(200.dp), minCaptureIntervalMs = 32L)

    val heroSnapshot =
        remember(
            uiState.period,
            useOpeningSeed,
            uiState.isLoading,
            effectiveTopArtistId,
            effectiveTopArtistName,
            effectiveTopArtistThumb,
            effectiveTopArtistMinutes,
            effectiveMinutes,
            effectiveStreak,
        ) {
            HeroKpiSnapshot(
                period = uiState.period,
                isLoading = uiState.isLoading && !useOpeningSeed,
                topArtistId = effectiveTopArtistId,
                topArtistName = effectiveTopArtistName,
                topArtistThumb = effectiveTopArtistThumb,
                topArtistMinutes = effectiveTopArtistMinutes,
                listeningMinutes = effectiveMinutes,
                streakDays = effectiveStreak,
            )
        }

    val liveFlightSnapshot =
        remember(heroSnapshot, periodLabel) {
            StatsOpeningSeed(
                topArtistId = heroSnapshot.topArtistId,
                topArtistName = heroSnapshot.topArtistName,
                topArtistThumb = heroSnapshot.topArtistThumb,
                topArtistMinutes = heroSnapshot.topArtistMinutes,
                listeningMinutes = heroSnapshot.listeningMinutes,
                streakDays = heroSnapshot.streakDays,
                periodLabel = periodLabel,
            )
        }

    val onBackClick = remember(navController) { { navController.navigateUp(); Unit } }
    val onOpenRecap =
        remember(haptics) {
            {
                haptics.press()
                showWrappedExport = true
            }
        }
    val onSelectPeriod: (StatsPeriod) -> Unit = remember(stats) { stats::select }
    val statusBarTopPx = remember(density, topPadding) { with(density) { topPadding.toPx() } }
    val statsEnterProgress: () -> Float = { pageFlight?.statsEnterProgress() ?: 1f }
    // On a StatsMorph forward open, lower body alpha is 0f until t > 0.42f (~115 ms): staging
    // lower LazyColumn inflation across Frame 1 (rhythm) and Frame 2 (songs/artists/albums)
    // keeps Frame 0 lightweight while completing mount well before statsLowerAlpha > 0f.
    var lowerBodyStage by remember { androidx.compose.runtime.mutableIntStateOf(if (statsEnterProgress() >= 0.5f) 2 else 0) }
    LaunchedEffect(Unit) {
        if (lowerBodyStage < 2) {
            withFrameNanos { }
            lowerBodyStage = 1
            withFrameNanos { }
            lowerBodyStage = 2
        }
    }
    val upperChoreographyMod =
        Modifier.graphicsLayer {
            val t = statsEnterProgress()
            if (t >= 0.999f) {
                translationY = 0f
                alpha = 1f
            } else {
                translationY = -20.dp.toPx() * StatsTransitionChoreography.statsUpperOffsetFraction(t)
                alpha = StatsTransitionChoreography.statsUpperAlpha(t)
            }
        }
    val lowerChoreographyMod =
        Modifier.graphicsLayer {
            val t = statsEnterProgress()
            if (t >= 0.999f) {
                translationY = 0f
                alpha = 1f
            } else {
                translationY = 38.dp.toPx() * StatsTransitionChoreography.statsLowerOffsetFraction(t)
                alpha = StatsTransitionChoreography.statsLowerAlpha(t)
            }
        }

    CompositionLocalProvider(LocalVibraHazeState provides scrollFeedHaze) {
        Box(
            modifier =
                Modifier
                    .fillMaxSize(),
        ) {
            // Layer 0 + 1 recorded ONCE into screenChromeBlur (TopStrip) for Layer 2 TopBar glass;
            // frozen while in flight so open/close transitions never pay a live GPU blur pass at 120 Hz.
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .vibraSharedBlurSource(
                            layer = screenChromeBlur,
                            frozen = { statsEnterProgress() < 0.98f },
                        ),
            ) {
                // Layer 0: Dynamic AGSL / Canvas ambient glow (bounded top strip, 0 recompositions)
                StatsAmbientGlow(
                    accentColor = { accentColorState.value },
                    glowIntensity = { glowIntensityState.value },
                    scrollProgress = glowScrollProgress,
                    backColor = backColor,
                    modifier =
                        Modifier
                            .align(Alignment.TopCenter)
                            .zIndex(0f)
                            .graphicsLayer {
                                val t = statsEnterProgress()
                                alpha = if (t >= 0.999f) 1f else StatsTransitionChoreography.statsGlowAlpha(t)
                            },
                )

                // Layer 1: Single virtualized LazyColumn (LocalVibraSharedBlur = null inside source!)
                // Scoped helper reads accentColorState.value only inside Layer 1 so accent animations
                // never recompose VibraStatsScreen, StatsAmbientGlow, or VibraFloatingTopBar.
                StatsContentTintScope(accentColorState = accentColorState) {
                    LazyColumn(
                        state = listState,
                        contentPadding =
                            PaddingValues(
                                start = VibraDimens.Gutter,
                                end = VibraDimens.Gutter,
                                top = topPadding + 74.dp,
                                bottom = bottomPadding + 24.dp,
                            ),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier.fillMaxSize().zIndex(1f),
                    ) {
                        // 1. Clean Title (enters directionally from above during Profile <-> Stats morph)
                        item(key = "stats_title", contentType = "title") {
                            Text(
                                text = stringResource(R.string.vibra_your_stats),
                                style =
                                    MaterialTheme.typography.displaySmall.copy(
                                        fontStyle = FontStyle.Normal,
                                    ),
                                color = colors.accent,
                                modifier =
                                    upperChoreographyMod
                                        .semantics { heading() },
                            )
                        }

                        // 2. Dark glass segmented control with spring-sliding active indicator
                        item(key = "stats_period", contentType = "period_control") {
                            StatsPeriodSegmentedControl(
                                selected = selectedPeriod,
                                accentColor = { accentColorState.value },
                                onSelect = onSelectPeriod,
                                modifier = upperChoreographyMod,
                            )
                        }

                        // 3. Hero #1 (shared morph target) + 2-up Listening & Streak KPI row (staggered cascade)
                        item(key = "stats_hero_kpi", contentType = "hero_kpi") {
                            StatsHeroAndKpiSection(
                                snapshot = heroSnapshot,
                                accentColor = { accentColorState.value },
                                liveFlightSnapshot = liveFlightSnapshot,
                                windowSize = windowSize,
                                statusBarTopPx = statusBarTopPx,
                                isAtTopOfList = { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 },
                                statsEnterProgress = statsEnterProgress,
                                onOpenArtist = { artistId -> navController.navigateToArtist(artistId) },
                            )
                        }

                        // 4. Lower body: staged across lightweight frames during opening morph
                        if (lowerBodyStage == 0) {
                            // Mounted after Frame 3 while lowerChoreographyMod alpha is still 0f.
                        } else if (uiState.isLoading && !useOpeningSeed) {
                            item(key = "stats_loading_skeleton", contentType = "skeleton") {
                                StatsLowerSkeleton(modifier = lowerChoreographyMod)
                            }
                        } else if (uiState.isEmpty) {
                            item(key = "stats_empty", contentType = "empty") {
                                val screenTitle = stringResource(R.string.vibra_your_stats)
                                val emptyTitle =
                                    StatsTextPolicy.deduplicateHeaderAndBody(
                                        headerText = screenTitle,
                                        candidateBodyTitle = stringResource(R.string.vibra_stats_empty_title),
                                        fallbackBodyTitle = stringResource(R.string.vibra_stats_empty_title),
                                    )
                                VibraAutoDjBlurCrossfade(
                                    targetState = uiState.period,
                                    drift = 0.dp,
                                    durationMs = VibraRevealTokens.FastCrossfadeDurationMs,
                                    modifier = lowerChoreographyMod.fillMaxWidth(),
                                ) {
                                    VibraMessageCard(
                                        title = emptyTitle,
                                        body = stringResource(R.string.vibra_stats_empty),
                                    )
                                }
                            }
                        } else {
                            // 4a. Compact interactive Listening Rhythm + Tracks · Artists · New
                            // Mounted in place across period switches so the 7 bar heights morph smoothly
                            // via VibraMotion.screen() in drawBehind while header & metrics crossfade cleanly.
                            item(key = "stats_rhythm", contentType = "rhythm") {
                                Box(modifier = lowerChoreographyMod.fillMaxWidth()) {
                                    if (uiState.isLoading) {
                                        StatsRhythmSkeleton()
                                    } else {
                                        CompactRhythmChart(
                                            rhythm = uiState.rhythm,
                                            accentColor = { accentColorState.value },
                                            tracksCount = uiState.periodCounters.tracksPlayed.takeIf { it > 0 } ?: uiState.songs.size,
                                            artistsCount = uiState.artists.size,
                                            discoveriesCount = uiState.periodCounters.newDiscoveries,
                                            resetSelectionKey = uiState.period,
                                        )
                                    }
                                }
                            }

                            // 4b. Top Songs v2 (mounted at stage 2 so Frame 0..5 stay locked inside 8.33 ms)
                            if (lowerBodyStage >= 2 && uiState.songs.isNotEmpty()) {
                                val hasMoreSongs = uiState.songs.size > TopSongsPreviewCount
                                item(key = "stats_songs_hdr", contentType = "section_header") {
                                    VibraSectionHeader(
                                        title = stringResource(R.string.vibra_top_songs),
                                        actionLabel =
                                            if (hasMoreSongs) {
                                                stringResource(
                                                    if (songsExpanded) R.string.vibra_show_less else R.string.vibra_see_all,
                                                )
                                            } else {
                                                null
                                            },
                                        onActionClick =
                                            if (hasMoreSongs) {
                                                {
                                                    haptics.press()
                                                    songsExpanded = !songsExpanded
                                                }
                                            } else {
                                                null
                                            },
                                        modifier = lowerChoreographyMod.padding(top = 4.dp),
                                    )
                                }

                                // Single VibraAutoDjBlurCrossfade for Top 5 (max 1 FBO on period switch!)
                                item(key = "stats_songs_top5", contentType = "songs_top5") {
                                    val previewSnap =
                                        remember(uiState.period, uiState.songs, uiState.playCounts) {
                                            TopSongsPreviewSnapshot(
                                                period = uiState.period,
                                                songs = uiState.songs.take(TopSongsPreviewCount),
                                                playCounts = uiState.playCounts,
                                            )
                                        }
                                    VibraAutoDjBlurCrossfade(
                                        targetState = previewSnap,
                                        drift = 0.dp,
                                        durationMs = VibraRevealTokens.FastCrossfadeDurationMs,
                                        contentKey = { it.period },
                                        modifier = lowerChoreographyMod.fillMaxWidth(),
                                    ) { snap ->
                                        Column(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            snap.songs.forEachIndexed { idx, song ->
                                                StatsTrackRowV2(
                                                    rank = idx + 1,
                                                    song = song,
                                                    plays = snap.playCounts[song.id] ?: 0,
                                                    accentColor = { accentColorState.value },
                                                    onClick = { actions.playSongs(uiState.songs, idx, null) },
                                                    onLongClick = { actions.showMenu(song) },
                                                )
                                            }
                                        }
                                    }
                                }

                                // Virtualized extra rows (6..20) when expanded — zero per-row Gaussian blur FBO
                                if (songsExpanded && uiState.songs.size > TopSongsPreviewCount) {
                                    val extraSongs = uiState.songs.drop(TopSongsPreviewCount)
                                    itemsIndexed(
                                        items = extraSongs,
                                        key = { _, song -> "st_song_extra_${uiState.period.name}_${song.id}" },
                                        contentType = { _, _ -> "song_row" },
                                    ) { extraIdx, song ->
                                        val globalIdx = TopSongsPreviewCount + extraIdx
                                        StatsTrackRowV2(
                                            rank = globalIdx + 1,
                                            song = song,
                                            plays = uiState.playCounts[song.id] ?: 0,
                                            accentColor = { accentColorState.value },
                                            onClick = { actions.playSongs(uiState.songs, globalIdx, null) },
                                            onLongClick = { actions.showMenu(song) },
                                            modifier =
                                                lowerChoreographyMod.animateItem(
                                                    fadeInSpec = VibraMotion.listFadeIn(),
                                                    fadeOutSpec = VibraMotion.listFadeOut(),
                                                    placementSpec = VibraMotion.listPlacement(),
                                                ),
                                        )
                                    }
                                }
                            } else if (lowerBodyStage >= 2 && uiState.isLoading) {
                                item(key = "stats_songs_skel", contentType = "songs_skeleton") {
                                    StatsSongsSkeleton(modifier = lowerChoreographyMod)
                                }
                            }

                            // 4c. Top Artists (clean circular avatars + name + compact listening time)
                            if (lowerBodyStage >= 2 && uiState.artists.isNotEmpty()) {
                                item(key = "stats_artists_hdr", contentType = "section_header") {
                                    VibraSectionHeader(
                                        title = stringResource(R.string.vibra_top_artists),
                                        modifier = lowerChoreographyMod.padding(top = 4.dp),
                                    )
                                }
                                item(key = "stats_artists_row", contentType = "artists_row") {
                                    val artistsSnap =
                                        remember(uiState.period, uiState.artists) {
                                            TopArtistsSnapshot(uiState.period, uiState.artists)
                                        }
                                    VibraAutoDjBlurCrossfade(
                                        targetState = artistsSnap,
                                        drift = 0.dp,
                                        durationMs = VibraRevealTokens.FastCrossfadeDurationMs,
                                        contentKey = { it.period },
                                        modifier = lowerChoreographyMod.fillMaxWidth(),
                                    ) { snap ->
                                        LazyRow(
                                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            items(
                                                items = snap.artists,
                                                key = { "st_ar_${it.id}" },
                                                contentType = { "artist_circle" },
                                            ) { artist ->
                                                StatsTopArtistCircle(
                                                    artist = artist,
                                                    onClick = { navController.navigateToArtist(artist.id) },
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            // 4d. Top Albums (Bento 1 large + 2 small full-bleed, zero dark outer frames)
                            if (lowerBodyStage >= 2 && uiState.albums.isNotEmpty()) {
                                item(key = "stats_albums_hdr", contentType = "section_header") {
                                    VibraSectionHeader(
                                        title = stringResource(R.string.vibra_top_albums),
                                        modifier = lowerChoreographyMod.padding(top = 4.dp),
                                    )
                                }
                                item(key = "stats_albums_bento", contentType = "albums_bento") {
                                    val albumsSnap =
                                        remember(uiState.period, uiState.albums) {
                                            TopAlbumsSnapshot(uiState.period, uiState.albums)
                                        }
                                    VibraAutoDjBlurCrossfade(
                                        targetState = albumsSnap,
                                        drift = 0.dp,
                                        durationMs = VibraRevealTokens.FastCrossfadeDurationMs,
                                        contentKey = { it.period },
                                        modifier = lowerChoreographyMod.fillMaxWidth(),
                                    ) { snap ->
                                        StatsTopAlbumsBento(
                                            albums = snap.albums,
                                            onOpenAlbum = { album -> navController.navigate("album/${album.id}") },
                                            onLongPressAlbum = { album -> actions.showMenu(album) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Layer 2: Sticky TopBar (`< Back` left, title + accent dot center, symmetric `Recap` right)
            CompositionLocalProvider(LocalVibraSharedBlur provides screenChromeBlur) {
                val topEdgeBlur = rememberQuantizedEdgeBlur(topBarScrollProgress)
                VibraFloatingTopBar(
                    onBack = onBackClick,
                    title = stringResource(R.string.vibra_your_stats),
                    leadingDotColor = { accentColorState.value },
                    scrollProgress = topBarScrollProgress,
                    trailingContent = {
                        if (!uiState.isLoading && !uiState.isEmpty) {
                            ProvideVibraBlurStack(addedBlur = topEdgeBlur) {
                                VibraCollapsibleGlassPillButton(
                                    text = stringResource(R.string.vibra_stats_recap),
                                    icon = VibraIcons.Share,
                                    onClick = onOpenRecap,
                                    collapseProgress = topBarScrollProgress,
                                    expandedHeight = VibraDimens.TopBarButtonHeight,
                                    compactSize = VibraDimens.TopBarButtonHeight,
                                    iconSize = 18.dp,
                                    useRealBlur = true,
                                )
                            }
                        }
                    },
                    modifier =
                        Modifier
                            .align(Alignment.TopCenter)
                            .zIndex(2f)
                            .then(upperChoreographyMod),
                )
            }
        }
    }

    if (showWrappedExport) {
        val fallbackGenre = stringResource(R.string.vibra_wrapped_genre_fallback)
        val initialContent =
            remember(uiState.artists, uiState.songs, uiState.topArtist, effectiveMinutes, uiState.topGenre, effectiveUserName, fallbackGenre) {
                StatsWrappedContent(
                    topArtists = uiState.artists.take(5).map { it.artist.name },
                    topSongs = uiState.songs.take(5).map { it.song.title },
                    minutesListened = effectiveMinutes,
                    topGenre = uiState.topGenre?.takeIf { it.isNotBlank() } ?: fallbackGenre,
                    artistPortraitUrl = uiState.topArtist?.imageUrl ?: uiState.artists.firstOrNull()?.thumbnailUrl ?: uiState.songs.firstOrNull()?.song?.thumbnailUrl,
                    userName = effectiveUserName,
                )
            }
        StatsWrappedExportDialog(
            initialContent = initialContent,
            resolvePortraitUrl = stats::resolveTopArtistPortraitUrl,
            resolveTopGenre = stats::resolveTopGenreForExport,
            onDismiss = { showWrappedExport = false },
            saveLegacy = saveLegacyWrapped,
        )
    }
}

/**
 * Dark-glass segmented control for [StatsPeriod] with a spring-animated sliding active pill
 * drawn purely in `drawBehind` (0 recompositions during slide, zero flat white chips).
 */
@Composable
private fun StatsPeriodSegmentedControl(
    selected: StatsPeriod,
    accentColor: () -> Color,
    onSelect: (StatsPeriod) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VibraTheme.colors
    val haptics = rememberVibraHaptics()
    val entries = StatsPeriod.entries
    val selectedIdx = entries.indexOf(selected).coerceAtLeast(0)
    val animatedIndexState =
        animateFloatAsState(
            targetValue = selectedIdx.toFloat(),
            animationSpec = VibraMotion.screen(),
            label = "statsSegmentSlide",
        )

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .height(44.dp)
                .vibraGlassCard(shape = CircleShape)
                .padding(4.dp)
                .drawBehind {
                    val count = entries.size.coerceAtLeast(1)
                    val segW = size.width / count.toFloat()
                    val left = segW * animatedIndexState.value
                    val radius = size.height * 0.5f
                    val tint = accentColor()
                    // Subtle glass-elevated pill tinted delicately by the #1 accent
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.14f),
                        topLeft = Offset(left, 0f),
                        size = Size(segW, size.height),
                        cornerRadius = CornerRadius(radius, radius),
                    )
                    drawRoundRect(
                        color = tint.copy(alpha = 0.24f),
                        topLeft = Offset(left, 0f),
                        size = Size(segW, size.height),
                        cornerRadius = CornerRadius(radius, radius),
                    )
                },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        entries.forEach { period ->
            val isSelected = period == selected
            val textColor by animateColorAsState(
                targetValue = if (isSelected) colors.accent else colors.muted,
                animationSpec = VibraMotion.fadeDefault(),
                label = "segmentText_${period.name}",
            )
            Box(
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .semantics { this.selected = isSelected }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Tab,
                            onClick = {
                                if (!isSelected) {
                                    haptics.tick()
                                    onSelect(period)
                                }
                            },
                        )
                        .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(period.label),
                    style =
                        MaterialTheme.typography.labelLarge.copy(
                            fontSize = 12.5.sp,
                            lineHeight = 16.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            fontStyle = FontStyle.Normal,
                            platformStyle = StatsNoFontPadding,
                        ),
                    color = textColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Hero `#1` card + 2-up Listening & Streak KPI tiles, reporting resting window bounds to
 * [LocalStatsFlight] for seamless 3-card spatial morphing with Profile.
 *
 * The 3 glass card shells stay rock-solid across period switches (zero card-border doubling,
 * zero vertical jump, stable `StatsFlight` window bounds) while inner Hero `#1` and `Listening`
 * contents crossfade cleanly via [VibraAutoDjBlurCrossfade] with `drift = 0.dp` and explicit
 * [StatsPeriod] keys.
 */
@Composable
private fun StatsHeroAndKpiSection(
    snapshot: HeroKpiSnapshot,
    accentColor: () -> Color,
    liveFlightSnapshot: StatsOpeningSeed,
    windowSize: androidx.compose.ui.unit.IntSize,
    statusBarTopPx: Float,
    isAtTopOfList: () -> Boolean,
    statsEnterProgress: () -> Float,
    onOpenArtist: (String) -> Unit,
) {
    val density = LocalDensity.current
    val pageFlight = LocalPageFlight.current
    val statsFlight = LocalStatsFlight.current
    val boundsHolder = remember { arrayOfNulls<Rect>(3) }

    fun publishIfReady() {
        val h = boundsHolder[0] ?: return
        val l = boundsHolder[1] ?: return
        val s = boundsHolder[2] ?: return
        val bounds = StatsCardBounds(h, l, s)
        if (bounds.isValid()) {
            statsFlight?.publishStatsTargets(
                bounds = bounds,
                snapshot = liveFlightSnapshot,
                windowSize = windowSize,
                accentColor = accentColor,
                statusBarTopPx = statusBarTopPx,
                densityPx = density.density,
                fontScale = density.fontScale,
                isAtTopOfList = isAtTopOfList(),
            )
        }
    }

    LaunchedEffect(liveFlightSnapshot) {
        publishIfReady()
    }

    DisposableEffect(statsFlight, pageFlight) {
        onDispose { statsFlight?.clearStatsTargetsIfIdle(statsEntryId = pageFlight?.entryId) }
    }

    if (snapshot.isLoading) {
        StatsHeroKpiSkeleton()
        return
    }

    val colors = VibraTheme.colors
    val cardShape = LocalVibraRadii.current.glassCardShape
    val heroEyebrowLabel =
        StatsTextPolicy.heroEyebrow(
            badgeLabel = stringResource(R.string.vibra_stats_number_one),
            titleLabel = stringResource(R.string.vibra_profile_your_number_one),
        )
    val daysPlural = pluralStringResource(R.plurals.vibra_stats_days_count, snapshot.streakDays, snapshot.streakDays)
    val consecutiveDaysPlural = pluralStringResource(R.plurals.vibra_stats_consecutive_days, snapshot.streakDays)
    val (streakValueText, streakSubtitleText) =
        StatsTextPolicy.streakCardPresentation(
            streakDays = snapshot.streakDays,
            compact = false,
            daysPlural = daysPlural,
            consecutiveDaysPlural = consecutiveDaysPlural,
        )

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Hero #1 Artist card: fixed 126 dp min-height, CenterStart alignment, backdrop isolated
        // via matchParentSize() so it never inflates card height or shifts inner content upward.
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 126.dp)
                    .onGloballyPositioned { coords ->
                        val rest = pageFlight?.restBoundsInWindow(coords) ?: coords.boundsInWindow()
                        boundsHolder[0] = rest
                        publishIfReady()
                    }
                    .graphicsLayer {
                        alpha = if (statsFlight?.isFlying() == true) 0f else 1f
                    }
                    .vibraGlassCard(shape = cardShape)
                    .then(
                        if (snapshot.topArtistId != null) {
                            Modifier.clickable(role = Role.Button) { onOpenArtist(snapshot.topArtistId) }
                        } else {
                            Modifier
                        },
                    ),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(modifier = Modifier.matchParentSize()) {
                OrganicAccentBackdrop(
                    accentColor = accentColor,
                    fillAlpha = 0.22f,
                    strokeAlpha = 0.34f,
                    modifier =
                        Modifier
                            .align(Alignment.CenterEnd)
                            .requiredSize(144.dp)
                            .graphicsLayer { translationX = 28.dp.toPx() },
                )
            }
            VibraAutoDjBlurCrossfade(
                targetState = snapshot,
                contentAlignment = Alignment.CenterStart,
                drift = 0.dp,
                durationMs = VibraRevealTokens.FastCrossfadeDurationMs,
                contentKey = { StatsPeriodContentPolicy.heroContentKey(it.period, it.isLoading) },
                modifier = Modifier.fillMaxWidth(),
            ) { state ->
                val compactArtistDuration = VibraStatsAnalytics.formatCompactDuration(state.topArtistMinutes)
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 126.dp)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    OrganicArtistAvatar(
                        artworkUrl = state.topArtistThumb,
                        size = 84.dp,
                        sizePx = SmallArtworkPx,
                        entityKey = state.topArtistId ?: state.topArtistName,
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                modifier =
                                    Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .drawBehind {
                                            drawRect(accentColor())
                                        },
                            )
                            Text(
                                text = heroEyebrowLabel,
                                style =
                                    MaterialTheme.typography.labelMedium.copy(
                                        fontSize = 13.sp,
                                        lineHeight = 16.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontStyle = FontStyle.Normal,
                                        platformStyle = StatsNoFontPadding,
                                    ),
                                color = colors.muted,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        val isTopArtistPlaceholder = state.topArtistId == null && state.topArtistMinutes <= 0
                        Text(
                            text = state.topArtistName,
                            style =
                                if (isTopArtistPlaceholder) {
                                    MaterialTheme.typography.bodyLarge.copy(
                                        fontSize = 16.sp,
                                        lineHeight = 20.sp,
                                        fontWeight = FontWeight.Medium,
                                        fontStyle = FontStyle.Normal,
                                        platformStyle = StatsNoFontPadding,
                                    )
                                } else {
                                    MaterialTheme.typography.headlineSmall.copy(
                                        fontFamily = VibraDisplay,
                                        fontSize = 23.sp,
                                        lineHeight = 26.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontStyle = FontStyle.Normal,
                                        platformStyle = StatsNoFontPadding,
                                    )
                                },
                            color = if (isTopArtistPlaceholder) colors.secondary else colors.accent,
                            maxLines = if (isTopArtistPlaceholder) 2 else 1,
                            softWrap = isTopArtistPlaceholder,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (state.topArtistMinutes > 0) {
                            Text(
                                text = compactArtistDuration,
                                style =
                                    MaterialTheme.typography.bodySmall.copy(
                                        fontSize = 13.sp,
                                        lineHeight = 16.sp,
                                        fontWeight = FontWeight.Medium,
                                        fontStyle = FontStyle.Normal,
                                        fontFeatureSettings = "tnum",
                                        platformStyle = StatsNoFontPadding,
                                    ),
                                color = colors.secondary,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        // 2-up KPI Bento: glides smoothly up beneath the Hero protagonist (zero collision!)
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
                    .graphicsLayer {
                        val t = statsEnterProgress()
                        if (t >= 0.999f) {
                            translationY = 0f
                            scaleX = 1f
                            scaleY = 1f
                            alpha = 1f
                        } else {
                            val offset = StatsTransitionChoreography.statsKpiOffsetFraction(t)
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin.Center
                            translationY = 26.dp.toPx() * offset
                            val s = 1f - 0.05f * offset
                            scaleX = s
                            scaleY = s
                            alpha = StatsTransitionChoreography.statsKpiAlpha(t)
                        }
                    },
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier =
                    Modifier
                        .weight(1f)
                        .heightIn(min = 112.dp)
                        .fillMaxHeight()
                        .onGloballyPositioned { coords ->
                            val rest = pageFlight?.restBoundsInWindow(coords) ?: coords.boundsInWindow()
                            boundsHolder[1] = rest
                            publishIfReady()
                        }
                        .vibraGlassCard(shape = cardShape),
                contentAlignment = Alignment.CenterStart,
            ) {
                VibraAutoDjBlurCrossfade(
                    targetState = snapshot,
                    contentAlignment = Alignment.CenterStart,
                    drift = 0.dp,
                    durationMs = VibraRevealTokens.FastCrossfadeDurationMs,
                    contentKey = { StatsPeriodContentPolicy.listeningTileContentKey(it.period, it.isLoading) },
                    modifier = Modifier.fillMaxWidth(),
                ) { state ->
                    StatsKpiTile(
                        label = stringResource(R.string.vibra_listening_summary),
                        value = VibraStatsAnalytics.formatCompactDuration(state.listeningMinutes),
                        subtitle = stringResource(state.period.label),
                        compact = false,
                        showContainer = false,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 112.dp),
                    )
                }
            }
            StatsKpiTile(
                label = stringResource(R.string.vibra_profile_streak),
                value = streakValueText,
                subtitle = streakSubtitleText,
                leadingIcon = VibraIcons.Fire,
                iconTint = if (snapshot.streakDays > 0) accentColor() else colors.secondary,
                compact = false,
                modifier =
                    Modifier
                        .weight(1f)
                        .heightIn(min = 112.dp)
                        .fillMaxHeight()
                        .onGloballyPositioned { coords ->
                            val rest = pageFlight?.restBoundsInWindow(coords) ?: coords.boundsInWindow()
                            boundsHolder[2] = rest
                            publishIfReady()
                        },
            )
        }
    }
}

/**
 * Containerless VIBRA v2 Top Song row:
 * - Full-width without outer box container.
 * - Left rank (`1..20`, `#1` highlighted in dynamic accent color), clean rounded square cover
 *   (`glassThumbShape`, zero thick frame), clean right play count only (zero `...` button).
 * - Tap plays queue; long-press opens the standard contextual bottom sheet.
 */
@Composable
private fun StatsTrackRowV2(
    rank: Int,
    song: Song,
    plays: Int,
    accentColor: () -> Color,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VibraTheme.colors
    val radii = LocalVibraRadii.current
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val bgColor by animateColorAsState(
        targetValue = if (pressed) colors.tappedSurface else Color.Transparent,
        animationSpec = VibraMotion.fadeFast(),
        label = "statsTrackBg",
    )
    val artistsLine = remember(song.artists) { song.artists.joinToString { it.name } }

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = VibraDimens.RowHeight)
                .clip(radii.glassRowShape)
                .background(bgColor)
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = {
                        haptics.press()
                        onClick()
                    },
                    onLongClick = {
                        haptics.longPress()
                        onLongClick()
                    },
                )
                .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier.width(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "$rank",
                style =
                    MaterialTheme.typography.titleSmall.copy(
                        fontSize = 15.sp,
                        fontWeight = if (rank == 1) FontWeight.Bold else FontWeight.SemiBold,
                        fontStyle = FontStyle.Normal,
                        fontFeatureSettings = "tnum",
                    ),
                color = if (rank == 1) accentColor() else colors.secondary,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }

        VibraArtwork(
            url = song.song.thumbnailUrl,
            shape = radii.glassThumbShape,
            sizePx = SmallArtworkPx,
            entityKey = song.id,
            modifier = Modifier.size(44.dp),
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = song.song.title,
                style =
                    MaterialTheme.typography.titleMedium.copy(
                        fontSize = 15.5.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontStyle = FontStyle.Normal,
                    ),
                color = colors.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            VibraTrackSubtitleRow(
                subtitle = artistsLine,
                songId = song.id,
                isExplicit = song.song.explicit,
            )
        }

        if (plays > 0) {
            Text(
                text = pluralStringResource(R.plurals.vibra_play_count, plays, plays),
                style =
                    MaterialTheme.typography.bodySmall.copy(
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        fontStyle = FontStyle.Normal,
                        fontFeatureSettings = "tnum",
                    ),
                color = colors.secondary,
                maxLines = 1,
            )
        }
    }
}

/** Clean circular artist tile with artist name and compact listening time below. */
@Composable
private fun StatsTopArtistCircle(
    artist: Artist,
    onClick: () -> Unit,
) {
    val colors = VibraTheme.colors
    val minutes = remember(artist.timeListened) { VibraStatsAnalytics.msToMinutes(artist.timeListened?.toLong() ?: 0L) }
    val durationLabel = remember(minutes) { if (minutes > 0) VibraStatsAnalytics.formatCompactDuration(minutes) else null }

    Column(
        modifier =
            Modifier
                .width(86.dp)
                .clip(LocalVibraRadii.current.glassCardShape)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val resolvedArtistThumb =
            app.vibra.ui.components.rememberEnrichedArtworkUrl(
                entityKey = app.vibra.metadata.MetadataNormalization.artistEntityKey(artist.id),
                fallbackUrl = artist.thumbnailUrl,
                lookupAlias = app.vibra.metadata.MetadataNormalization.artistLookupAlias(artist.artist.name),
            )
        VibraArtwork(
            url = resolvedArtistThumb,
            shape = CircleShape,
            sizePx = SmallArtworkPx,
            fallbackIcon = VibraIcons.User,
            entityKey = artist.id,
            modifier = Modifier.size(76.dp),
        )
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = artist.artist.name,
                style =
                    MaterialTheme.typography.labelMedium.copy(
                        fontSize = 13.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontStyle = FontStyle.Normal,
                        platformStyle = StatsNoFontPadding,
                    ),
                color = colors.accent,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
            if (durationLabel != null) {
                Text(
                    text = durationLabel,
                    style =
                        MaterialTheme.typography.labelSmall.copy(
                            fontSize = 11.5.sp,
                            lineHeight = 14.sp,
                            fontWeight = FontWeight.Medium,
                            fontStyle = FontStyle.Normal,
                            fontFeatureSettings = "tnum",
                            platformStyle = StatsNoFontPadding,
                        ),
                    color = colors.secondary,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/**
 * Top Albums Bento (1 large left + 2 stacked right), built with fixed-height `Row`/`Column`
 * weights (zero `BoxWithConstraints` / `SubcomposeLayout` in `LazyColumn`), hardware
 * `RoundedCornerShape` (Hybrid 1B), full-bleed covers with zero dark outer frames, and
 * readable bottom scrim.
 */
@Composable
private fun StatsTopAlbumsBento(
    albums: List<Album>,
    onOpenAlbum: (Album) -> Unit,
    onLongPressAlbum: (Album) -> Unit,
) {
    val radii = LocalVibraRadii.current
    val leadShape = radii.glassCardShape
    val secondaryShape = radii.homeSmallCardShape
    val gap = 8.dp

    when (albums.size) {
        0 -> Unit
        1 -> {
            val solo = albums[0]
            StatsAlbumCoverTile(
                album = solo,
                shape = leadShape,
                artworkSizePx = 640,
                titleSizeSp = 19f,
                showSubtitle = true,
                onClick = { onOpenAlbum(solo) },
                onLongClick = { onLongPressAlbum(solo) },
                modifier = Modifier.fillMaxWidth().height(190.dp),
            )
        }
        2 -> {
            Row(
                modifier = Modifier.fillMaxWidth().height(176.dp),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                albums.forEach { album ->
                    StatsAlbumCoverTile(
                        album = album,
                        shape = secondaryShape,
                        artworkSizePx = 440,
                        titleSizeSp = 15.5f,
                        showSubtitle = true,
                        onClick = { onOpenAlbum(album) },
                        onLongClick = { onLongPressAlbum(album) },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
            }
        }
        else -> {
            val lead = albums[0]
            val second = albums[1]
            val third = albums[2]
            Row(
                modifier = Modifier.fillMaxWidth().height(216.dp),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                StatsAlbumCoverTile(
                    album = lead,
                    shape = leadShape,
                    artworkSizePx = 540,
                    titleSizeSp = 18f,
                    showSubtitle = true,
                    onClick = { onOpenAlbum(lead) },
                    onLongClick = { onLongPressAlbum(lead) },
                    modifier = Modifier.weight(1.32f).fillMaxHeight(),
                )
                Column(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    StatsAlbumCoverTile(
                        album = second,
                        shape = secondaryShape,
                        artworkSizePx = 360,
                        titleSizeSp = 14.5f,
                        showSubtitle = false,
                        onClick = { onOpenAlbum(second) },
                        onLongClick = { onLongPressAlbum(second) },
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                    StatsAlbumCoverTile(
                        album = third,
                        shape = secondaryShape,
                        artworkSizePx = 360,
                        titleSizeSp = 14.5f,
                        showSubtitle = false,
                        onClick = { onOpenAlbum(third) },
                        onLongClick = { onLongPressAlbum(third) },
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun StatsAlbumCoverTile(
    album: Album,
    shape: Shape,
    artworkSizePx: Int,
    titleSizeSp: Float,
    showSubtitle: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val artistSubtitle = remember(album.artists) { album.artists.joinToString { it.name } }

    Box(
        modifier =
            modifier
                .vibraPressScale(pressed, VibraPressScale.Card)
                .clip(shape)
                .background(Color(0xFF161619))
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = {
                        haptics.press()
                        onClick()
                    },
                    onLongClick = {
                        haptics.longPress()
                        onLongClick()
                    },
                ),
    ) {
        val resolvedAlbumThumb =
            app.vibra.ui.components.rememberEnrichedArtworkUrl(
                entityKey = app.vibra.metadata.MetadataNormalization.albumEntityKey(album.id),
                fallbackUrl = album.album.thumbnailUrl,
                lookupAlias =
                    app.vibra.metadata.MetadataNormalization.albumLookupAlias(
                        album.artists.firstOrNull()?.name.orEmpty(),
                        album.album.title,
                    ),
            )
        VibraArtwork(
            url = resolvedAlbumThumb,
            shape = shape,
            sizePx = artworkSizePx,
            fallbackIcon = VibraIcons.Album,
            entityKey = album.id,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(HomeCoverBottomScrimBrush)
                    .clearAndSetSemantics {},
        )
        Column(
            modifier =
                Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = album.album.title,
                style =
                    MaterialTheme.typography.titleMedium.copy(
                        fontFamily = VibraDisplay,
                        fontSize = titleSizeSp.sp,
                        lineHeight = (titleSizeSp + 3f).sp,
                        fontWeight = FontWeight.Bold,
                        fontStyle = FontStyle.Normal,
                    ),
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (showSubtitle && artistSubtitle.isNotBlank()) {
                Text(
                    text = artistSubtitle,
                    style =
                        MaterialTheme.typography.bodySmall.copy(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            fontStyle = FontStyle.Normal,
                        ),
                    color = Color.White.copy(alpha = 0.76f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun StatsHeroKpiSkeleton() {
    val alphaState = rememberSkeletonAlphaState()
    val alphaProvider: () -> Float = { alphaState.value }
    val cardShape = LocalVibraRadii.current.glassCardShape
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        VibraSkeletonBox(alphaProvider, Modifier.fillMaxWidth().height(126.dp), cardShape)
        Row(
            modifier = Modifier.fillMaxWidth().height(104.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            VibraSkeletonBox(alphaProvider, Modifier.weight(1f).fillMaxHeight(), cardShape)
            VibraSkeletonBox(alphaProvider, Modifier.weight(1f).fillMaxHeight(), cardShape)
        }
    }
}

@Composable
private fun StatsRhythmSkeleton() {
    val alphaState = rememberSkeletonAlphaState()
    val alphaProvider: () -> Float = { alphaState.value }
    VibraSkeletonBox(alphaProvider, Modifier.fillMaxWidth().height(166.dp), LocalVibraRadii.current.glassCardShape)
}

@Composable
private fun StatsSongsSkeleton(modifier: Modifier = Modifier) {
    val alphaState = rememberSkeletonAlphaState()
    val alphaProvider: () -> Float = { alphaState.value }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(TopSongsPreviewCount) {
            VibraSongRowSkeleton(alphaProvider)
        }
    }
}

@Composable
private fun StatsLowerSkeleton(modifier: Modifier = Modifier) {
    val alphaState = rememberSkeletonAlphaState()
    val alphaProvider: () -> Float = { alphaState.value }
    val radii = LocalVibraRadii.current
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        VibraSkeletonBox(alphaProvider, Modifier.fillMaxWidth().height(166.dp), radii.glassCardShape)
        VibraSkeletonBox(alphaProvider, Modifier.width(120.dp).height(24.dp), CircleShape)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(TopSongsPreviewCount) {
                VibraSongRowSkeleton(alphaProvider)
            }
        }
        VibraSkeletonBox(alphaProvider, Modifier.width(130.dp).height(24.dp), CircleShape)
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            repeat(4) {
                VibraSkeletonBox(alphaProvider, Modifier.size(76.dp), CircleShape)
            }
        }
        VibraSkeletonBox(alphaProvider, Modifier.width(130.dp).height(24.dp), CircleShape)
        Row(
            modifier = Modifier.fillMaxWidth().height(216.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            VibraSkeletonBox(alphaProvider, Modifier.weight(1.32f).fillMaxHeight(), radii.glassCardShape)
            Column(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                VibraSkeletonBox(alphaProvider, Modifier.weight(1f).fillMaxWidth(), radii.homeSmallCardShape)
                VibraSkeletonBox(alphaProvider, Modifier.weight(1f).fillMaxWidth(), radii.homeSmallCardShape)
            }
        }
    }
}

@Composable
private fun StatsContentTintScope(
    accentColorState: State<Color>,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalVibraSharedBlur provides null,
        LocalVibraContentSurfaceTint provides accentColorState.value,
        content = content,
    )
}

private val StatsNoFontPadding = PlatformTextStyle(includeFontPadding = false)
private const val TopSongsPreviewCount = 5
