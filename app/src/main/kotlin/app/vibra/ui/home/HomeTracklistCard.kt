/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalFoundationApi::class)

package app.vibra.ui.home

import app.vibra.ui.theme.VibraIcons
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable as foundationCombinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.Shape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.sharedTapBounce
import app.vibra.ui.motion.vibraPressBackground
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraShapes
import app.vibra.ui.theme.VibraTheme
import moe.rukamori.archivetune.R

/**
 * Open 3-track Home list rendered directly on the dark app canvas (no outer boxed container):
 * - Aligns artwork left edge and duration right edge flush with `VibraDimens.Gutter` (`20.dp`),
 *   using `12.dp` item padding + `8.dp` row inset so pressed `tappedSurface` pills breathe cleanly.
 * - Each row: `48.dp` artwork (`VibraShapes.Small`, native hardware `RoundedCornerShape`), Title,
 *   muted Artist, optional right-aligned duration (omitted when null).
 * - Zero `MoreVert` overflow icons (tap plays, long-press opens contextual menu).
 */
@Composable
internal fun HomeTracklistCard(
    block: HomeBlock.GroupedTracklist,
    showSectionTitles: Boolean,
    onTrackClick: (HomeItemTarget) -> Unit,
    onTrackLongClick: (HomeItemTarget) -> Unit,
    onBrowse: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (block.tracks.isEmpty()) return
    val thumbShape: Shape = VibraShapes.Small
    val rowPressShape: Shape = VibraShapes.HomeSmallCard

    HomeBlockSectionWrapper(
        header = block.sectionHeader,
        showSectionTitles = showSectionTitles,
        onBrowse = onBrowse,
        headerHorizontalPadding = 8.dp,
        modifier = modifier,
    ) {
        val visibleTracks = block.tracks.take(3)
        val reserveDurationColumn = visibleTracks.any { !it.durationText.isNullOrBlank() }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            visibleTracks.forEach { track ->
                HomeTrackRow(
                    track = track,
                    thumbShape = thumbShape,
                    rowPressShape = rowPressShape,
                    reserveDurationColumn = reserveDurationColumn,
                    onClick = { onTrackClick(track.target) },
                    onLongClick = { onTrackLongClick(track.target) },
                )
            }
        }
    }
}

@Composable
private fun HomeTrackRow(
    track: HomeTrackRowModel,
    thumbShape: Shape,
    rowPressShape: Shape,
    reserveDurationColumn: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = VibraTheme.colors
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val nowPlayingTrack = app.vibra.ui.components.LocalNowPlayingTrack.current
    val trackMediaId = track.target.songMediaIdOrNull()
    val isCurrentTrack = nowPlayingTrack.isCurrentTrack(trackMediaId)
    val isPlayingCurrent = isCurrentTrack && nowPlayingTrack.isPlaying
    val activeAccentColor =
        if (isCurrentTrack) app.vibra.ui.components.vibraNowPlayingAccentColor() else VibraNoir.Accent
    val offlineAvailability = app.vibra.network.LocalOfflineAvailability.current
    val offlineAlpha =
        if (track.target.isAvailableOffline(offlineAvailability)) {
            1f
        } else {
            app.vibra.network.OfflineTapGuard.UNAVAILABLE_OFFLINE_ALPHA
        }

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(60.dp)
                .sharedTapBounce(true)
                .foundationCombinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    hapticFeedbackEnabled = false,
                    role = Role.Button,
                    onClick = {
                        haptics.press()
                        onClick()
                    },
                    onLongClick = {
                        onLongClick()
                    },
                ).then(
                    if (offlineAlpha < 0.999f) {
                        Modifier.graphicsLayer { alpha = offlineAlpha }
                    } else {
                        Modifier
                    },
                ).vibraPressBackground(
                    interactionSource = interactionSource,
                    pressedColor = colors.tappedSurface,
                    shape = rowPressShape,
                ).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier
                    .size(VibraDimens.RowThumbnail)
                    .clip(thumbShape)
                    .background(HomeCoverTileFallbackFill, thumbShape)
                    .border(0.75.dp, colors.cardHairlineStroke, thumbShape),
            contentAlignment = Alignment.Center,
        ) {
            VibraArtwork(
                url = track.artworkUrl,
                shape = RectangleShape,
                contentDescription = track.title,
                sizePx = SmallArtworkPx,
                fallbackIcon = VibraIcons.MusicNote,
                participateInExpansionFlight = false,
                modifier = Modifier.size(VibraDimens.RowThumbnail),
            )
            if (isCurrentTrack) {
                Box(
                    modifier =
                        Modifier
                            .size(VibraDimens.RowThumbnail)
                            .background(Color.Black.copy(alpha = 0.52f)),
                    contentAlignment = Alignment.Center,
                ) {
                    app.vibra.ui.components.VibraNowPlayingEqualizer(
                        isPlaying = isPlayingCurrent,
                        color = activeAccentColor,
                        size = 16.dp,
                    )
                }
            }
        }

        Spacer(Modifier.width(12.dp))

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = track.title,
                style =
                    MaterialTheme.typography.bodyLarge.copy(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 19.sp,
                    ),
                color = activeAccentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (track.artist.isNotBlank()) {
                Text(
                    text = track.artist,
                    style =
                        MaterialTheme.typography.bodySmall.copy(
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            lineHeight = 16.sp,
                        ),
                    color = colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (reserveDurationColumn) {
            Spacer(Modifier.width(10.dp))
            Text(
                text = track.durationText.orEmpty(),
                style =
                    MaterialTheme.typography.bodySmall.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        lineHeight = 16.sp,
                        fontFeatureSettings = "tnum",
                    ),
                color = colors.muted,
                maxLines = 1,
                textAlign = TextAlign.End,
                modifier = Modifier.widthIn(min = 36.dp),
            )
        }
    }
}
