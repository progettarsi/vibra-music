/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)

package app.vibra.ui.profile

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.ui.components.RowBackground
import app.vibra.ui.components.RowDurationText
import app.vibra.ui.components.RowSubtitleText
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraChip
import app.vibra.ui.components.VibraFloatingTopBar
import app.vibra.ui.components.VibraGlassCard
import app.vibra.ui.components.VibraMessageCard
import app.vibra.ui.components.VibraRow
import app.vibra.ui.components.VibraSectionHeader
import app.vibra.ui.detail.VibraRevealTokens
import app.vibra.ui.detail.vibraBlurRevealOnChange
import app.vibra.ui.components.vibraGlassCard
import app.vibra.ui.components.vibraGlassItems
import app.vibra.ui.components.vibraGroupedGlassItem
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.library.VibraStatsViewModel
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.interactiveSurface
import app.vibra.ui.navigation.rememberVibraItemActions
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme
import app.vibra.ui.theme.VibraTextStyles
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.AccountNameKey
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

@Composable
fun VibraStatsScreen(navController: NavController) {
    val actions = rememberVibraItemActions(navController)
    val stats: VibraStatsViewModel = hiltViewModel()
    val period by stats.period.collectAsStateWithLifecycle()
    val artists by stats.artists.collectAsStateWithLifecycle()
    val songs by stats.songs.collectAsStateWithLifecycle()
    val songStats by stats.songStats.collectAsStateWithLifecycle()
    val albums by stats.albums.collectAsStateWithLifecycle()
    val streakDays by stats.streakDays.collectAsStateWithLifecycle()
    val weeklyRhythm by stats.weeklyRhythm.collectAsStateWithLifecycle()
    val periodCounters by stats.periodCounters.collectAsStateWithLifecycle()
    val topGenre by stats.topGenre.collectAsStateWithLifecycle()

    val profileStyle = rememberProfileStyle()
    val (accountName) = rememberPreference(AccountNameKey, "")
    val effectiveUserName = profileStyle.customName.ifBlank { accountName }
    val haptics = rememberVibraHaptics()
    var showWrappedExport by rememberSaveable { mutableStateOf(false) }
    val saveLegacyWrapped = rememberLegacyStatsWrappedSaver()

    val playCounts = remember(songStats) { songStats.associate { it.id to it.songCountListened } }
    val totalMinutes = (songStats.sumOf { it.timeListened ?: 0L } / 60_000L).toInt()
    val shownMinutes by animateIntAsState(totalMinutes, animationSpec = VibraMotion.screen(), label = "statsMinutes")
    val shownStreak by animateIntAsState(streakDays, animationSpec = VibraMotion.screen(), label = "statsStreak")

    val topPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottomPadding = LocalPlayerAwareWindowInsets.current.asPaddingValues().calculateBottomPadding()
    val listState = rememberLazyListState()
    val radii = LocalVibraRadii.current

    // Charge color progression (DESIGN.md §9 #2)
    val listenChargeColor by animateColorAsState(
        targetValue = VibraStatsAnalytics.chargeColor((totalMinutes / 1000f).coerceIn(0f, 1f)),
        animationSpec = VibraMotion.screen(),
        label = "listenCharge",
    )
    val streakChargeColor by animateColorAsState(
        targetValue = VibraStatsAnalytics.chargeColor((streakDays / 14f).coerceIn(0f, 1f)),
        animationSpec = VibraMotion.screen(),
        label = "streakCharge",
    )

    Box(Modifier.fillMaxSize().background(VibraTheme.colors.back)) {
        LazyColumn(
            state = listState,
            contentPadding =
                PaddingValues(
                    start = VibraDimens.Gutter,
                    end = VibraDimens.Gutter,
                    top = topPadding + 76.dp,
                    bottom = bottomPadding + 20.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "stats_title") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.vibra_your_stats),
                        style = MaterialTheme.typography.displaySmall,
                        color = VibraNoir.Accent,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        text = stringResource(period.label),
                        style = MaterialTheme.typography.bodySmall,
                        color = VibraNoir.Secondary,
                    )
                }
            }

            item(key = "stats_period") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(StatsPeriod.entries, key = { it.name }) { item ->
                        VibraChip(
                            label = stringResource(item.label),
                            selected = item == period,
                            onClick = { stats.select(item) },
                        )
                    }
                }
            }

            // 2-up Listening & Streak glass cards
            item(key = "stats_bento_top") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    VibraGlassCard(modifier = Modifier.weight(1f)) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.vibra_listening_summary),
                                style = MaterialTheme.typography.bodySmall,
                                color = VibraNoir.Muted,
                            )
                            Text(
                                text = "$shownMinutes",
                                style = app.vibra.ui.theme.VibraDynamicType.scaled(VibraTextStyles.StatNumber, androidx.compose.ui.platform.LocalDensity.current.fontScale),
                                color = listenChargeColor,
                            )
                            Text(
                                text = pluralStringResource(R.plurals.vibra_minutes_total, totalMinutes, totalMinutes),
                                style = MaterialTheme.typography.labelSmall,
                                color = VibraNoir.Secondary,
                                maxLines = 1,
                            )
                        }
                    }

                    VibraGlassCard(modifier = Modifier.weight(1f)) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    painter = painterResource(VibraIcons.Fire),
                                    contentDescription = null,
                                    tint = streakChargeColor,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = "Streak",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = VibraNoir.Muted,
                                )
                            }
                            Text(
                                text = "$shownStreak",
                                style = app.vibra.ui.theme.VibraDynamicType.scaled(VibraTextStyles.StatNumber, androidx.compose.ui.platform.LocalDensity.current.fontScale),
                                color = streakChargeColor,
                            )
                            Text(
                                text = stringResource(R.string.vibra_days_in_a_row),
                                style = MaterialTheme.typography.labelSmall,
                                color = VibraNoir.Secondary,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            val statsEmpty = songStats.isEmpty() && weeklyRhythm.totalMinutes == 0
            val statsRevealKey = "${period.name}_$statsEmpty"

            if (statsEmpty) {
                item(key = "stats_empty") {
                    VibraMessageCard(
                        title = stringResource(R.string.vibra_your_stats),
                        body = stringResource(R.string.vibra_stats_empty),
                        modifier =
                            Modifier.vibraBlurRevealOnChange(
                                triggerKey = statsRevealKey,
                                maxBlur = VibraRevealTokens.SubtleBlur,
                                drift = VibraRevealTokens.SubtleDrift,
                                durationMs = VibraRevealTokens.FastRevealDurationMs,
                            ),
                    )
                }
            } else {
                // Wrapped recap export card
                item(key = "stats_wrapped_export") {
                    WrappedExportCard(
                        periodLabel = stringResource(period.label),
                        topArtistThumbUrl = artists.firstOrNull()?.thumbnailUrl ?: songs.firstOrNull()?.song?.thumbnailUrl,
                        onClick = {
                            haptics.press()
                            showWrappedExport = true
                        },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .vibraBlurRevealOnChange(
                                    triggerKey = statsRevealKey,
                                    maxBlur = VibraRevealTokens.SubtleBlur,
                                    drift = VibraRevealTokens.SubtleDrift,
                                    durationMs = VibraRevealTokens.FastRevealDurationMs,
                                ),
                    )
                }

                // WEEKLY RHYTHM 7-bar card + 3 counters
                item(key = "stats_weekly_rhythm") {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .vibraBlurRevealOnChange(
                                    triggerKey = statsRevealKey,
                                    maxBlur = VibraRevealTokens.SubtleBlur,
                                    drift = VibraRevealTokens.SubtleDrift,
                                    durationMs = VibraRevealTokens.FastRevealDurationMs,
                                ),
                    ) {
                        WeeklyRhythmCard(
                            rhythm = weeklyRhythm,
                            tracksCount = periodCounters.tracksPlayed.takeIf { it > 0 } ?: songStats.size,
                            artistsCount = artists.size,
                            discoveriesCount = periodCounters.newDiscoveries,
                        )
                    }
                }

                if (songs.isNotEmpty()) {
                    item(key = "stats_songs_hdr") {
                        VibraSectionHeader(title = stringResource(R.string.vibra_top_songs))
                    }
                    vibraGlassItems(
                        items = songs,
                        key = { _, s -> "st_song_${s.id}" },
                    ) { index, song, pos ->
                        val plays = playCounts[song.id] ?: 0
                        VibraRow(
                            title = song.song.title,
                            background = RowBackground.None,
                            thumbnail = {
                                VibraArtwork(
                                    url = song.song.thumbnailUrl,
                                    shape = radii.glassThumbShape,
                                    sizePx = SmallArtworkPx,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            },
                            subtitle = {
                                app.vibra.ui.components.VibraTrackSubtitleRow(
                                    subtitle = song.artists.joinToString { it.name },
                                    songId = song.id,
                                    isExplicit = song.song.explicit,
                                )
                            },
                            trailing = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    if (plays > 0) {
                                        RowDurationText(pluralStringResource(R.plurals.vibra_play_count, plays, plays))
                                    }
                                    Text(
                                        text = "%02d".format(index + 1),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (index == 0) VibraNoir.Accent else VibraNoir.Secondary,
                                    )
                                }
                            },
                            bounceOnTap = true,
                            interactionModifier =
                                Modifier.combinedClickable(
                                    onClick = { actions.playSongs(songs, index, null) },
                                    onLongClick = { actions.showMenu(song) },
                                ),
                            modifier = Modifier.fillMaxWidth().vibraGroupedGlassItem(pos),
                        )
                    }
                }

                if (artists.isNotEmpty()) {
                    item(key = "stats_artists_hdr") {
                        VibraSectionHeader(title = stringResource(R.string.vibra_top_artists))
                    }
                    item(key = "stats_artists_row") {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(artists, key = { "st_ar_${it.id}" }) { artist ->
                                Column(
                                    modifier =
                                        Modifier
                                            .width(92.dp)
                                            .clip(radii.glassCardShape)
                                            .clickable { navController.navigateToArtist(artist.id) }
                                            .padding(4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    VibraArtwork(
                                        url = artist.thumbnailUrl,
                                        shape = CircleShape,
                                        sizePx = SmallArtworkPx,
                                        fallbackIcon = R.drawable.person,
                                        modifier = Modifier.size(76.dp),
                                    )
                                    Text(
                                        text = artist.artist.name,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = VibraNoir.Accent,
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }

                if (albums.isNotEmpty()) {
                    item(key = "stats_albums_hdr") {
                        VibraSectionHeader(title = stringResource(R.string.vibra_top_albums))
                    }
                    item(key = "stats_albums_row") {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(albums, key = { "st_al_${it.id}" }) { album ->
                                Column(
                                    modifier =
                                        Modifier
                                            .width(132.dp)
                                            .vibraGlassCard(radii.glassCardShape)
                                            .clickable { navController.navigate("album/${album.id}") }
                                            .padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    VibraArtwork(
                                        url = album.album.thumbnailUrl,
                                        shape = radii.glassTileShape,
                                        sizePx = SmallArtworkPx,
                                        fallbackIcon = R.drawable.album,
                                        modifier = Modifier.size(112.dp),
                                    )
                                    Text(
                                        text = album.album.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = VibraNoir.Accent,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        val density = androidx.compose.ui.platform.LocalDensity.current
        val triggerPx = with(density) { 80.dp.toPx() }
        VibraFloatingTopBar(
            onBack = { navController.navigateUp() },
            title = stringResource(R.string.vibra_your_stats),
            scrollProgress = {
                val first = listState.layoutInfo.visibleItemsInfo.firstOrNull()
                if (first == null) 0f
                else if (first.index > 0) 1f
                else (-first.offset / triggerPx).coerceIn(0f, 1f)
            },
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }

    if (showWrappedExport) {
        val fallbackGenre = stringResource(R.string.vibra_wrapped_genre_fallback)
        val initialContent =
            remember(artists, songs, totalMinutes, topGenre, effectiveUserName, fallbackGenre) {
                StatsWrappedContent(
                    topArtists = artists.take(5).map { it.artist.name },
                    topSongs = songs.take(5).map { it.song.title },
                    minutesListened = totalMinutes,
                    topGenre = topGenre?.takeIf { it.isNotBlank() } ?: fallbackGenre,
                    artistPortraitUrl = artists.firstOrNull()?.thumbnailUrl ?: songs.firstOrNull()?.song?.thumbnailUrl,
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

@Composable
private fun WrappedExportCard(
    periodLabel: String,
    topArtistThumbUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val radii = LocalVibraRadii.current
    val cardShape = radii.glassCardShape
    val coral = Color(0xFFF89791)
    val darkBase = Color(0xFF1D1D1D)
    val bgBrush =
        remember {
            Brush.linearGradient(
                colors =
                    listOf(
                        Color(0xFF282022),
                        Color(0xFF1D1D1D),
                        Color(0xFF1B2421),
                        Color(0xFF1E222D),
                    ),
            )
        }
    val strokeBrush =
        remember {
            Brush.linearGradient(
                colors =
                    listOf(
                        Color(0x70F89791),
                        Color(0x5504CE80),
                        Color(0x664C88F6),
                    ),
            )
        }
    val miniRibbonBrush =
        remember {
            Brush.linearGradient(
                colors =
                    listOf(
                        Color(0xFFA64A4C),
                        Color(0xFF04CE80),
                        Color(0xFF4C88F6),
                    ),
            )
        }

    Row(
        modifier =
            modifier
                .interactiveSurface(
                    shape = cardShape,
                    containerColor = darkBase,
                    onClick = onClick,
                )
                .background(bgBrush, cardShape)
                .border(1.dp, strokeBrush, cardShape)
                .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Compact 9:16 miniature preview of the exported card
        Box(
            modifier =
                Modifier
                    .size(width = 48.dp, height = 76.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(darkBase)
                    .border(0.75.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
                    .clearAndSetSemantics {},
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(30.dp)
                        .background(miniRibbonBrush),
            )
            Column(
                modifier = Modifier.fillMaxSize().padding(top = 5.dp, start = 5.dp, end = 5.dp, bottom = 5.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                VibraArtwork(
                    url = topArtistThumbUrl,
                    shape = RectangleShape,
                    sizePx = SmallArtworkPx,
                    fallbackIcon = R.drawable.person,
                    modifier = Modifier.size(26.dp),
                )
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Box(Modifier.fillMaxWidth(0.9f).height(2.dp).background(coral, CircleShape))
                            Box(Modifier.fillMaxWidth(0.7f).height(2.dp).background(coral.copy(alpha = 0.8f), CircleShape))
                            Box(Modifier.fillMaxWidth(0.8f).height(2.dp).background(coral.copy(alpha = 0.65f), CircleShape))
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Box(Modifier.fillMaxWidth(0.85f).height(2.dp).background(coral, CircleShape))
                            Box(Modifier.fillMaxWidth(0.95f).height(2.dp).background(coral.copy(alpha = 0.8f), CircleShape))
                            Box(Modifier.fillMaxWidth(0.65f).height(2.dp).background(coral.copy(alpha = 0.65f), CircleShape))
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(5.dp).background(coral, CircleShape))
                        Box(Modifier.width(16.dp).height(2.dp).background(coral, CircleShape))
                    }
                }
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = "WRAPPED · ${periodLabel.uppercase()}",
                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.9.sp),
                fontWeight = FontWeight.Bold,
                color = coral,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.vibra_wrapped_card_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.vibra_wrapped_card_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.70f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Box(
            modifier =
                Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(coral),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(VibraIcons.Share),
                contentDescription = null,
                tint = darkBase,
                modifier = Modifier.size(19.dp),
            )
        }
    }
}

@Composable
private fun WeeklyRhythmCard(
    rhythm: WeeklyRhythm,
    tracksCount: Int,
    artistsCount: Int,
    discoveriesCount: Int,
) {
    val maxMin = (rhythm.minutesByDay.maxOrNull() ?: 0).coerceAtLeast(1)
    val dayLabels = listOf("M", "T", "W", "T", "F", "S", "S")
    VibraGlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = stringResource(R.string.vibra_weekly_rhythm),
                style = app.vibra.ui.theme.VibraDynamicType.scaled(VibraTextStyles.Eyebrow, androidx.compose.ui.platform.LocalDensity.current.fontScale),
                color = VibraNoir.Secondary,
            )

            Row(
                modifier = Modifier.fillMaxWidth().height(92.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                rhythm.minutesByDay.forEachIndexed { idx, minutes ->
                    val targetFraction = if (minutes <= 0) 0.08f else (minutes.toFloat() / maxMin).coerceIn(0.14f, 1f)
                    val animatedFraction by animateFloatAsState(
                        targetValue = targetFraction,
                        animationSpec = VibraMotion.screen(),
                        label = "bar_$idx",
                    )
                    val isPeak = idx == rhythm.peakDayIndex
                    Column(
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Bottom,
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                            contentAlignment = Alignment.BottomCenter,
                        ) {
                            Box(
                                modifier =
                                    Modifier
                                        .fillMaxWidth(0.55f)
                                        .fillMaxHeight(animatedFraction)
                                        .clip(
                                            app.vibra.ui.theme.adaptiveRoundedCornerShape(
                                                topStart = 8.dp,
                                                topEnd = 8.dp,
                                                bottomStart = 4.dp,
                                                bottomEnd = 4.dp,
                                            ),
                                        )
                                        .background(if (isPeak) VibraNoir.Accent else Color(0x40FFFFFF)),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = dayLabels[idx],
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isPeak) VibraNoir.Accent else VibraNoir.Secondary,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                CounterColumn(label = stringResource(R.string.vibra_stat_tracks), value = tracksCount)
                CounterColumn(label = stringResource(R.string.vibra_stat_artists), value = artistsCount)
                CounterColumn(label = stringResource(R.string.vibra_stat_discoveries), value = discoveriesCount)
            }
        }
    }
}

@Composable
private fun CounterColumn(
    label: String,
    value: Int,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = "$value",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = VibraNoir.Accent,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = VibraNoir.Secondary,
        )
    }
}
