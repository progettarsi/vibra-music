/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalFoundationApi::class)

package app.vibra.ui.detail

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vibra.ui.components.GroupedItemPosition
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.VibraCheckbox
import app.vibra.ui.components.VibraGlassRole
import app.vibra.ui.components.VibraSkeletonBox
import app.vibra.ui.components.VibraTrackSubtitleRow
import app.vibra.ui.components.rememberSkeletonAlphaState
import app.vibra.ui.components.vibraGlassSurface
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.LiquidSpeed
import app.vibra.ui.motion.VibraPressScale
import app.vibra.ui.motion.vibraPressScale
import app.vibra.ui.theme.LocalVibraContentSurfaceTint
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme
import app.vibra.ui.theme.resolveContentGlassColor
import app.vibra.ui.theme.resolveContentGlassStroke
import moe.rukamori.archivetune.R

/** Max item count rendered inside a single unified real-blur [VibraTracklistGlassCard]. */
const val UnifiedGlassTracklistThreshold = 8

/**
 * Optical horizontal inset compensating for the semicircular caps (`r = 25 dp`) of the 50 dp
 * `CircleShape` hero action pills so track thumbnails and durations align visually with them.
 */
val DetailTrackOpticalInset: Dp = 6.dp

/** Leading slot of a track row inside Album & Playlist grouped glass cards. */
@Immutable
sealed interface DetailTrackLeading {
    /** Playlist row: 44 dp rounded square cover thumbnail. */
    @Immutable
    data class Thumbnail(
        val artworkUrl: String?,
        @DrawableRes val fallbackIcon: Int = VibraIcons.MusicNote,
        val entityKey: String? = null,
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
    val cardShape = app.vibra.ui.theme.LocalVibraRadii.current.glassCardShape
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .vibraGlassSurface(
                    shape = cardShape,
                    blurRadius = VibraBlurTokens.SurfaceBlur,
                    role = VibraGlassRole.Content,
                )
                .padding(7.dp),
        content = content,
    )
}

/**
 * Track row content used both inside short grouped cards ([VibraTracklistGlassCard], e.g.
 * suggestions) and as container-free rows via [VibraDetailTrackRow] in Album / Playlist / Artist
 * tracklists.
 */
@Composable
fun VibraDetailTrackRowContent(
    title: String,
    subtitle: String,
    leading: DetailTrackLeading,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    songId: String? = null,
    durationText: String? = null,
    isExplicit: Boolean = false,
    isLiked: Boolean? = null,
    downloadState: Int? = null,
    isActive: Boolean = false,
    isPlaying: Boolean = false,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    isDragging: Boolean = false,
    enabled: Boolean = true,
    horizontalPadding: Dp = 10.dp,
    startPadding: Dp = horizontalPadding,
    endPadding: Dp = horizontalPadding,
    onLongClick: (() -> Unit)? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
) {
    val haptics = rememberVibraHaptics()
    val colors = VibraTheme.colors
    val screenTint = LocalVibraContentSurfaceTint.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val radii = app.vibra.ui.theme.LocalVibraRadii.current
    val innerShape = radii.glassRowShape
    val thumbShape = radii.glassThumbShape

    val lift by animateFloatAsState(
        targetValue = if (isDragging) 1f else 0f,
        animationSpec = Liquid.spatial(LiquidSpeed.Fast),
        label = "detailTrackRowLift",
    )
    val innerBg by animateColorAsState(
        targetValue =
            when {
                isDragging -> resolveContentGlassColor(colors.contentGlassFallback, screenTint)
                isSelected && pressed -> colors.nestedTapped.copy(alpha = 0.16f)
                isSelected -> colors.nestedTapped
                pressed -> colors.nestedTapped
                isActive -> colors.nestedSurface
                else -> Color.Transparent
            },
        animationSpec = Liquid.effects(),
        label = "detailTrackRowBg",
    )
    val rowStroke by animateColorAsState(
        targetValue =
            when {
                isDragging ->
                    resolveContentGlassStroke(colors.surfaceStroke, screenTint)
                        .takeIf { it.alpha > 0f } ?: colors.hairlineDivider
                isSelected -> resolveContentGlassStroke(colors.surfaceStroke, screenTint)
                else -> Color.Transparent
            },
        animationSpec = Liquid.effects(),
        label = "detailTrackRowStroke",
    )

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = VibraDimens.RowHeight)
                .vibraPressScale(pressed = pressed && enabled && !isDragging, scale = VibraPressScale.Row)
                .graphicsLayer {
                    if (lift > 0.001f) {
                        val s = 1f + 0.025f * lift
                        scaleX = s
                        scaleY = s
                        shadowElevation = 14.dp.toPx() * lift
                        shape = innerShape
                        clip = false
                    }
                }.clip(innerShape)
                .background(innerBg)
                .then(
                    if (rowStroke.alpha > 0.001f) {
                        Modifier.border(1.dp, rowStroke, innerShape)
                    } else {
                        Modifier
                    },
                ).combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    enabled = enabled,
                    role = if (isSelectionMode) Role.Checkbox else Role.Button,
                    onClick = {
                        if (isSelectionMode) haptics.tick() else haptics.press()
                        onClick()
                    },
                    onLongClick =
                        onLongClick?.let { long ->
                            {
                                haptics.longPress()
                                long()
                            }
                        },
                ).padding(start = startPadding, end = endPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (leading) {
            is DetailTrackLeading.Thumbnail -> {
                val hairlineStroke = app.vibra.ui.theme.VibraTheme.colors.cardHairlineStroke
                Box(
                    modifier =
                        Modifier
                            .size(44.dp)
                            .clip(thumbShape)
                            .then(
                                if (hairlineStroke.alpha > 0f) {
                                    Modifier.border(0.75.dp, hairlineStroke, thumbShape)
                                } else {
                                    Modifier
                                },
                            ),
                    contentAlignment = Alignment.Center,
                ) {
                    VibraArtwork(
                        url = leading.artworkUrl,
                        shape = thumbShape,
                        sizePx = SmallArtworkPx,
                        fallbackIcon = leading.fallbackIcon,
                        entityKey = leading.entityKey,
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (isActive) {
                        val activeColor = app.vibra.ui.components.vibraNowPlayingAccentColor()
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = 0.52f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            app.vibra.ui.components.VibraNowPlayingEqualizer(
                                isPlaying = isPlaying,
                                color = activeColor,
                                size = 16.dp,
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
                        app.vibra.ui.components.VibraNowPlayingEqualizer(
                            isPlaying = isPlaying,
                            color = app.vibra.ui.components.vibraNowPlayingAccentColor(),
                            size = 15.dp,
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
            val titleColor =
                when {
                    !enabled -> VibraNoir.Secondary
                    isActive -> app.vibra.ui.components.vibraNowPlayingAccentColor()
                    else -> VibraNoir.Accent
                }
            Text(
                text = title,
                style =
                    MaterialTheme.typography.titleMedium.copy(
                        fontSize = 15.5.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                color = titleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            VibraTrackSubtitleRow(
                subtitle = subtitle,
                songId = songId,
                isExplicit = isExplicit,
                isLiked = isLiked,
                downloadState = downloadState,
                textStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp, lineHeight = 16.sp),
                color = VibraNoir.Secondary,
            )
        }

        if (isSelectionMode) {
            VibraCheckbox(checked = isSelected, onCheckedChange = null)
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
 * Container-free Noir track row for dedicated song lists (Playlists, Albums, Artist "All songs").
 *
 * Aligns artwork/track numbers flush with the page [VibraDimens.Gutter] while letting active,
 * pressed, selected, and dragged pill highlights bleed 8 dp outward for balanced visual breathing.
 */
@Composable
fun VibraDetailTrackRow(
    title: String,
    subtitle: String,
    leading: DetailTrackLeading,
    position: GroupedItemPosition,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    songId: String? = null,
    durationText: String? = null,
    isExplicit: Boolean = false,
    isLiked: Boolean? = null,
    downloadState: Int? = null,
    isActive: Boolean = false,
    isPlaying: Boolean = false,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    isDragging: Boolean = false,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
) {
    @Suppress("UNUSED_VARIABLE")
    val ignoredPosition = position
    val highlightBleed = 8.dp
    val opticalStartInset =
        when (leading) {
            is DetailTrackLeading.Thumbnail -> DetailTrackOpticalInset
            is DetailTrackLeading.Number -> 0.dp
        }
    val opticalEndInset = DetailTrackOpticalInset

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .layout { measurable, constraints ->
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
    ) {
        VibraDetailTrackRowContent(
            title = title,
            subtitle = subtitle,
            leading = leading,
            onClick = onClick,
            songId = songId,
            durationText = durationText,
            isExplicit = isExplicit,
            isLiked = isLiked,
            downloadState = downloadState,
            isActive = isActive,
            isPlaying = isPlaying,
            isSelectionMode = isSelectionMode,
            isSelected = isSelected,
            isDragging = isDragging,
            enabled = enabled,
            startPadding = highlightBleed + opticalStartInset,
            endPadding = highlightBleed + opticalEndInset,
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
    val alphaState = rememberSkeletonAlphaState()
    val alphaProvider: () -> Float = { alphaState.value }
    val radii = app.vibra.ui.theme.LocalVibraRadii.current
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (showHeroPlaceholder) {
            Spacer(Modifier.height(if (isAlbum) 136.dp else 108.dp))
            VibraSkeletonBox(alphaProvider, Modifier.fillMaxWidth(0.56f).height(34.dp), CircleShape)
            VibraSkeletonBox(alphaProvider, Modifier.fillMaxWidth(0.42f).height(14.dp), CircleShape)
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                VibraSkeletonBox(alphaProvider, Modifier.width(106.dp).height(53.dp), CircleShape)
                VibraSkeletonBox(alphaProvider, Modifier.size(53.dp), CircleShape)
                Spacer(Modifier.weight(1f))
                VibraSkeletonBox(alphaProvider, Modifier.width(108.dp).height(53.dp), CircleShape)
            }
            Spacer(Modifier.height(4.dp))
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
        ) {
            repeat(7) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(VibraDimens.RowHeight)
                            .padding(
                                start = if (isAlbum) 0.dp else DetailTrackOpticalInset,
                                end = DetailTrackOpticalInset,
                            ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (isAlbum) {
                        Box(
                            modifier = Modifier.width(28.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            VibraSkeletonBox(alphaProvider, Modifier.width(18.dp).height(14.dp), CircleShape)
                        }
                    } else {
                        VibraSkeletonBox(alphaProvider, Modifier.size(44.dp), radii.glassThumbShape)
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        VibraSkeletonBox(alphaProvider, Modifier.fillMaxWidth(0.54f).height(14.dp), CircleShape)
                        VibraSkeletonBox(alphaProvider, Modifier.fillMaxWidth(0.32f).height(11.dp), CircleShape)
                    }
                    VibraSkeletonBox(alphaProvider, Modifier.width(32.dp).height(12.dp), CircleShape)
                }
            }
        }
    }
}
