/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vibra.ui.detail.VibraAutoDjBlurCrossfade
import app.vibra.ui.detail.VibraRevealTokens
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.profile.PeriodRhythm
import app.vibra.ui.profile.VibraStatsAnalytics
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraTheme
import moe.rukamori.archivetune.R

/**
 * Compact, interactive Listening Rhythm card (VIBRA v2):
 * - Tight vertical cadence (64 dp pill-bar zone, zero wasted dead space).
 * - Dynamic `#1` accent pill bars with animated heights on period changes and a visible
 *   minimum pill (`6 dp`) for 0-minute days.
 * - Tap any bar to inspect that day's exact listening total inline in the header; tapping
 *   again returns to the period peak highlight.
 * - Single-line bottom summary strip (`Tracks · Artists · New`).
 */
@Composable
fun CompactRhythmChart(
    rhythm: PeriodRhythm,
    accentColor: () -> Color,
    tracksCount: Int,
    artistsCount: Int,
    discoveriesCount: Int,
    resetSelectionKey: Any?,
    modifier: Modifier = Modifier,
) {
    val colors = VibraTheme.colors
    val cardShape = LocalVibraRadii.current.glassCardShape
    val haptics = rememberVibraHaptics()

    var selectedIndex by remember { mutableIntStateOf(-1) }
    LaunchedEffect(resetSelectionKey) {
        selectedIndex = -1
    }

    val bars = rhythm.bars
    val maxMinutes = remember(bars) { (bars.maxOfOrNull { it.minutes } ?: 0).coerceAtLeast(1) }
    val activeIdx = if (selectedIndex in bars.indices) selectedIndex else rhythm.peakIndex
    val activeBar = bars.getOrNull(activeIdx)
    val peakPrefix = stringResource(R.string.vibra_stats_peak)
    val todayLabel = stringResource(R.string.vibra_stats_today)

    val detailText =
        if (activeBar != null && (selectedIndex in bars.indices || activeBar.minutes > 0)) {
            val dayName = if (activeBar.isToday) todayLabel else activeBar.detailLabel
            val duration = VibraStatsAnalytics.formatCompactDuration(activeBar.minutes)
            if (selectedIndex in bars.indices) "$dayName · $duration" else "$peakPrefix · $dayName · $duration"
        } else {
            null
        }

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .vibraGlassCard(
                    shape = cardShape,
                    fill = colors.surface,
                    stroke = colors.surfaceStroke,
                ).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.Start),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.vibra_stats_listening_rhythm),
                style =
                    MaterialTheme.typography.bodySmall.copy(
                        fontSize = 13.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontStyle = FontStyle.Normal,
                        platformStyle = RhythmNoFontPadding,
                    ),
                color = colors.muted,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            VibraAutoDjBlurCrossfade(
                targetState = RhythmDetailSnapshot(resetSelectionKey, detailText),
                contentAlignment = Alignment.CenterEnd,
                drift = 0.dp,
                durationMs = VibraRevealTokens.FastCrossfadeDurationMs,
                contentKey = { "${it.periodKey}_${it.detailText.orEmpty()}" },
            ) { snap ->
                val text = snap.detailText
                if (text != null) {
                    Text(
                        text = text,
                        style =
                            MaterialTheme.typography.labelSmall.copy(
                                fontSize = 12.sp,
                                lineHeight = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontStyle = FontStyle.Normal,
                                fontFeatureSettings = "tnum",
                                platformStyle = RhythmNoFontPadding,
                            ),
                        color = colors.accent,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        val density = LocalDensity.current
        // Keep bounded height scaled with fontScale so `weight(1f)` bar slots never collapse inside LazyColumn.
        val barZoneHeight = 64.dp + with(density) { 16.sp.toDp() } + 8.dp
        Row(
            modifier = Modifier.fillMaxWidth().height(barZoneHeight),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            bars.forEachIndexed { idx, bar ->
                val isHighlighted = idx == activeIdx && (selectedIndex == idx || bar.minutes > 0)
                val targetFraction =
                    if (bar.minutes <= 0) {
                        0f
                    } else {
                        (bar.minutes.toFloat() / maxMinutes.toFloat()).coerceIn(0.16f, 1f)
                    }
                val animatedFractionState =
                    animateFloatAsState(
                        targetValue = targetFraction,
                        animationSpec = VibraMotion.screen(),
                        label = "rhythmBar_$idx",
                    )
                val cd = "${bar.detailLabel}: ${VibraStatsAnalytics.formatCompactDuration(bar.minutes)}"
                Column(
                    modifier =
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Button,
                                onClick = {
                                    haptics.press()
                                    selectedIndex = if (selectedIndex == idx) -1 else idx
                                },
                            ).semantics(mergeDescendants = true) { contentDescription = cd },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Bottom,
                ) {
                    Box(
                        modifier =
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .drawBehind {
                                    val barW = (size.width * 0.44f).coerceIn(10.dp.toPx(), 18.dp.toPx())
                                    val minH = 6.dp.toPx()
                                    val frac = animatedFractionState.value
                                    val barH =
                                        if (frac <= 0.001f) {
                                            minH
                                        } else {
                                            (size.height * frac).coerceAtLeast(minH)
                                        }
                                    val left = (size.width - barW) * 0.5f
                                    val top = size.height - barH
                                    val radius = barW * 0.5f
                                    val barColor =
                                        when {
                                            bar.minutes <= 0 && !isHighlighted -> Color.White.copy(alpha = 0.11f)
                                            isHighlighted -> accentColor()
                                            else -> accentColor().copy(alpha = 0.36f)
                                        }
                                    drawRoundRect(
                                        color = barColor,
                                        topLeft = Offset(left, top),
                                        size = Size(barW, barH),
                                        cornerRadius = CornerRadius(radius, radius),
                                    )
                                },
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = bar.shortLabel,
                        style =
                            MaterialTheme.typography.labelSmall.copy(
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                fontWeight = if (isHighlighted || bar.isToday) FontWeight.Bold else FontWeight.Medium,
                                fontStyle = FontStyle.Normal,
                                platformStyle = RhythmNoFontPadding,
                            ),
                        color = if (isHighlighted || bar.isToday) colors.accent else colors.secondary,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }

        HorizontalDivider(
            thickness = 1.dp,
            color = colors.hairlineDivider,
        )

        val summarySnap =
            remember(resetSelectionKey, tracksCount, artistsCount, discoveriesCount) {
                RhythmSummarySnapshot(
                    periodKey = resetSelectionKey,
                    tracksCount = tracksCount,
                    artistsCount = artistsCount,
                    discoveriesCount = discoveriesCount,
                )
            }
        VibraAutoDjBlurCrossfade(
            targetState = summarySnap,
            contentAlignment = Alignment.Center,
            drift = 0.dp,
            durationMs = VibraRevealTokens.FastCrossfadeDurationMs,
            contentKey = { it.periodKey },
            modifier = Modifier.fillMaxWidth(),
        ) { snap ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RhythmInlineMetric(
                    value = snap.tracksCount,
                    label = stringResource(R.string.vibra_stat_tracks),
                    modifier = Modifier.weight(1f, fill = false),
                )
                RhythmSummaryDot()
                RhythmInlineMetric(
                    value = snap.artistsCount,
                    label = stringResource(R.string.vibra_stat_artists),
                    modifier = Modifier.weight(1f, fill = false),
                )
                RhythmSummaryDot()
                RhythmInlineMetric(
                    value = snap.discoveriesCount,
                    label = stringResource(R.string.vibra_stats_new_short),
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
        }
    }
}

@Immutable
private data class RhythmDetailSnapshot(
    val periodKey: Any?,
    val detailText: String?,
)

@Immutable
private data class RhythmSummarySnapshot(
    val periodKey: Any?,
    val tracksCount: Int,
    val artistsCount: Int,
    val discoveriesCount: Int,
)

private val RhythmNoFontPadding = PlatformTextStyle(includeFontPadding = false)

@Composable
private fun RhythmInlineMetric(
    value: Int,
    label: String,
    modifier: Modifier = Modifier,
) {
    val colors = VibraTheme.colors
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = "$value",
            style =
                MaterialTheme.typography.titleSmall.copy(
                    fontSize = 14.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.Bold,
                    fontStyle = FontStyle.Normal,
                    fontFeatureSettings = "tnum",
                    platformStyle = RhythmNoFontPadding,
                ),
            color = colors.accent,
            maxLines = 1,
            softWrap = false,
        )
        Text(
            text = label,
            style =
                MaterialTheme.typography.labelSmall.copy(
                    fontSize = 12.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.Medium,
                    fontStyle = FontStyle.Normal,
                    platformStyle = RhythmNoFontPadding,
                ),
            color = colors.secondary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RhythmSummaryDot() {
    Box(
        modifier =
            Modifier
                .width(3.dp)
                .height(3.dp)
                .clip(CircleShape)
                .background(VibraTheme.colors.secondary.copy(alpha = 0.55f)),
    )
}
