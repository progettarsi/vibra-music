/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalFoundationApi::class)

package app.vibra.ui.detail

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vibra.ui.components.GroupedItemPosition
import app.vibra.ui.components.LocalVirtualizedGlassBackingActive
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.VibraRadio
import app.vibra.ui.components.VibraSkeletonBox
import app.vibra.ui.components.rememberSkeletonAlpha
import app.vibra.ui.components.vibraGlassSurface
import app.vibra.ui.components.vibraGroupedGlassItem
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.Liquid
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import moe.rukamori.archivetune.R

/** Max item count rendered inside a single unified real-blur [VibraTracklistGlassCard]. */
const val UnifiedGlassTracklistThreshold = 45

/** Leading slot of a track row inside Album & Playlist grouped glass cards. */
@Immutable
sealed interface DetailTrackLeading {
    /** Playlist row: 44 dp rounded square cover thumbnail. */
    @Immutable
    data class Thumbnail(
        val artworkUrl: String?,
        @DrawableRes val fallbackIcon: Int = R.drawable.music_note,
    ) : DetailTrackLeading

    /** Album / chart row: fixed-width centered track number (`1`, `2`, `3`…). */
    @Immutable
    data class Number(
        val trackNumber: Int,
    ) : DetailTrackLeading
}

/**
 * Single unified frosted glass tracklist container matching Figma "Superfici/Vetro" 1:1:
 * - Real Haze 2.0.1 Background Blur (`20 dp`) over the diffused cover backdrop (`backdropHaze`).
 * - Single continuous `1 dp` `#FFFFFF1A` perimeter stroke on `RoundedCornerShape(22 dp)`.
 * - Used for Albums, Recommended cards, and playlists up to [UnifiedGlassTracklistThreshold] tracks
 *   (1 GPU blur pass total, identical cost to `HomeSongsCard`).
 */
@Composable
fun VibraTracklistGlassCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val cardShape = remember { RoundedCornerShape(VibraDimens.GlassRadius) }
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .vibraGlassSurface(
                    shape = cardShape,
                    blurRadius = VibraBlurTokens.SurfaceBlur,
                )
                .padding(7.dp),
        content = content,
    )
}

/**
 * Naked track row content designed to live inside [VibraTracklistGlassCard] (or wrapped by
 * [VibraDetailTrackRow] for virtualized long lists).
 */
@Composable
fun VibraDetailTrackRowContent(
    title: String,
    subtitle: String,
    leading: DetailTrackLeading,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    durationText: String? = null,
    isExplicit: Boolean = false,
    isActive: Boolean = false,
    isPlaying: Boolean = false,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
) {
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val innerShape = remember { RoundedCornerShape(15.dp) }
    val thumbShape = remember { RoundedCornerShape(11.dp) }

    val innerBg by animateColorAsState(
        targetValue =
            when {
                isSelected -> Color.White.copy(alpha = 0.14f)
                pressed -> VibraNoir.TappedSurface
                isActive -> Color.White.copy(alpha = 0.08f)
                else -> Color.Transparent
            },
        animationSpec = Liquid.effects(),
        label = "detailTrackRowBg",
    )

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .height(VibraDimens.RowHeight)
                .clip(innerShape)
                .background(innerBg)
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    enabled = enabled,
                    role = Role.Button,
                    onClick = {
                        haptics.press()
                        onClick()
                    },
                    onLongClick =
                        onLongClick?.let { long ->
                            {
                                haptics.longPress()
                                long()
                            }
                        },
                ).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (leading) {
            is DetailTrackLeading.Thumbnail -> {
                Box(
                    modifier =
                        Modifier
                            .size(44.dp)
                            .clip(thumbShape)
                            .border(0.75.dp, VibraNoir.SurfaceStroke, thumbShape),
                    contentAlignment = Alignment.Center,
                ) {
                    VibraArtwork(
                        url = leading.artworkUrl,
                        shape = thumbShape,
                        sizePx = SmallArtworkPx,
                        fallbackIcon = leading.fallbackIcon,
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (isActive) {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = 0.48f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(if (isPlaying) VibraIcons.Pause else VibraIcons.Play),
                                contentDescription = null,
                                tint = VibraNoir.Accent,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            is DetailTrackLeading.Number -> {
                Box(
                    modifier = Modifier.width(28.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isActive) {
                        Icon(
                            painter = painterResource(if (isPlaying) VibraIcons.Pause else VibraIcons.Play),
                            contentDescription = null,
                            tint = VibraNoir.Accent,
                            modifier = Modifier.size(15.dp),
                        )
                    } else {
                        Text(
                            text = leading.trackNumber.toString(),
                            style =
                                MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    fontFeatureSettings = "tnum",
                                ),
                            color = VibraNoir.Secondary,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style =
                    MaterialTheme.typography.titleMedium.copy(
                        fontSize = 15.5.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                color = if (enabled) VibraNoir.Accent else VibraNoir.Secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank() || isExplicit) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (isExplicit) {
                        Icon(
                            painter = painterResource(R.drawable.explicit),
                            contentDescription = null,
                            tint = VibraNoir.Secondary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    if (subtitle.isNotBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp, lineHeight = 16.sp),
                            color = VibraNoir.Secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        if (isSelectionMode) {
            VibraRadio(selected = isSelected, onClick = null)
        } else if (trailingContent != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                content = trailingContent,
            )
        } else if (!durationText.isNullOrBlank()) {
            Text(
                text = durationText,
                style =
                    MaterialTheme.typography.bodySmall.copy(
                        fontSize = 12.5.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Medium,
                        fontFeatureSettings = "tnum",
                    ),
                color = VibraNoir.Accent.copy(alpha = 0.88f),
                maxLines = 1,
            )
        }
    }
}

/**
 * Virtualized Noir glass track row for long lists (> [UnifiedGlassTracklistThreshold] tracks)
 * and drag-to-reorder playlists. Uses exact `arcTo` grouped perimeter strokes ([vibraGroupedGlassItem])
 * over the diffused cover atmosphere at zero per-row live blur cost.
 */
@Composable
fun VibraDetailTrackRow(
    title: String,
    subtitle: String,
    leading: DetailTrackLeading,
    position: GroupedItemPosition,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    durationText: String? = null,
    isExplicit: Boolean = false,
    isActive: Boolean = false,
    isPlaying: Boolean = false,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
) {
    val topOuterPad = if (position == GroupedItemPosition.First || position == GroupedItemPosition.Single) 7.dp else 0.dp
    val bottomOuterPad = if (position == GroupedItemPosition.Last || position == GroupedItemPosition.Single) 7.dp else 0.dp
    val hasVirtualizedBacking = LocalVirtualizedGlassBackingActive.current

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .then(
                    if (hasVirtualizedBacking) {
                        Modifier
                    } else {
                        Modifier.vibraGroupedGlassItem(
                            position = position,
                            radius = VibraDimens.GlassRadius,
                            showTopHairline = false,
                        )
                    },
                ).padding(
                    start = 7.dp,
                    end = 7.dp,
                    top = topOuterPad,
                    bottom = bottomOuterPad,
                ),
    ) {
        VibraDetailTrackRowContent(
            title = title,
            subtitle = subtitle,
            leading = leading,
            onClick = onClick,
            durationText = durationText,
            isExplicit = isExplicit,
            isActive = isActive,
            isPlaying = isPlaying,
            isSelectionMode = isSelectionMode,
            isSelected = isSelected,
            enabled = enabled,
            onLongClick = onLongClick,
            trailingContent = trailingContent,
        )
    }
}

/**
 * Editorial summary line shown below the main tracklist card (e.g., `"7 songs · 24 min"`).
 */
@Composable
fun VibraMediaDetailFooter(
    text: String,
    modifier: Modifier = Modifier,
) {
    if (text.isBlank()) return
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Medium),
        color = VibraNoir.Muted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.padding(top = 14.dp, bottom = 6.dp),
    )
}

/**
 * Coherent Noir loading skeleton matching the final Playlist / Album layout (DESIGN.md §3).
 */
@Composable
fun VibraMediaDetailSkeleton(
    isAlbum: Boolean,
    showHeroPlaceholder: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val alpha = rememberSkeletonAlpha()
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (showHeroPlaceholder) {
            Spacer(Modifier.height(if (isAlbum) 136.dp else 108.dp))
            VibraSkeletonBox(Modifier.fillMaxWidth(0.56f).height(34.dp), CircleShape, alpha)
            VibraSkeletonBox(Modifier.fillMaxWidth(0.42f).height(14.dp), CircleShape, alpha)
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                VibraSkeletonBox(Modifier.width(106.dp).height(53.dp), CircleShape, alpha)
                VibraSkeletonBox(Modifier.size(53.dp), CircleShape, alpha)
                Spacer(Modifier.weight(1f))
                VibraSkeletonBox(Modifier.width(108.dp).height(53.dp), CircleShape, alpha)
            }
            Spacer(Modifier.height(4.dp))
        }

        val cardShape = remember { RoundedCornerShape(VibraDimens.GlassRadius) }
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .vibraGlassSurface(shape = cardShape, blurRadius = VibraBlurTokens.SurfaceBlur)
                    .padding(7.dp),
        ) {
                repeat(7) {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(VibraDimens.RowHeight)
                                .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (isAlbum) {
                            VibraSkeletonBox(Modifier.width(20.dp).height(14.dp), CircleShape, alpha)
                        } else {
                            VibraSkeletonBox(Modifier.size(44.dp), RoundedCornerShape(11.dp), alpha)
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            VibraSkeletonBox(Modifier.fillMaxWidth(0.54f).height(14.dp), CircleShape, alpha)
                            VibraSkeletonBox(Modifier.fillMaxWidth(0.32f).height(11.dp), CircleShape, alpha)
                        }
                        VibraSkeletonBox(Modifier.width(32.dp).height(12.dp), CircleShape, alpha)
                    }
                }
        }
    }
}
