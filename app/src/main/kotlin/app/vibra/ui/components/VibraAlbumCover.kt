/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalFoundationApi::class)

package app.vibra.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.combinedClickable
import app.vibra.ui.motion.expansionElement
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.ui.utils.YtimgResizePolicy

/** Distinguishes media items on square/circular covers and places a type icon before visible titles. */
enum class MediaCardKind {
    Song,
    Album,
    Playlist,
    Artist,
    Podcast,
    ;

    @get:DrawableRes
    val badgeIconRes: Int
        get() =
            when (this) {
                Song -> VibraIcons.MusicNote
                Album -> VibraIcons.Album
                Playlist -> VibraIcons.List
                Artist -> VibraIcons.User
                Podcast -> VibraIcons.Mic
            }

    @get:DrawableRes
    val defaultFallbackIcon: Int
        get() =
            when (this) {
                Song -> VibraIcons.MusicNote
                Album -> VibraIcons.Album
                Playlist -> VibraIcons.Playlist
                Artist -> VibraIcons.User
                Podcast -> VibraIcons.Mic
            }
}

/**
 * Unified 1:1 cover component matching Figma "new album cover" (Node 59439:8363):
 * - Artists render with a circular cover ([CircleShape]); Albums, Playlists, and Songs use
 *   rounded squares ([cornerRadius] = 22 dp at screen level, 11–12 dp when nested inside glass cards).
 * - [compact] = false: bottom dark gradient + media-type icon before the title + 1-line subtitle.
 * - [compact] = true: full-bleed cover + 1 dp hairline stroke only.
 */
@Composable
fun VibraAlbumCover(
    title: String,
    subtitle: String?,
    artworkUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    kind: MediaCardKind = MediaCardKind.Album,
    compact: Boolean = false,
    cornerRadius: Dp = app.vibra.ui.theme.LocalVibraRadii.current.glassCard,
    titleSize: TextUnit = 16.sp,
    titleWeight: FontWeight = FontWeight.SemiBold,
    @DrawableRes fallbackIcon: Int = kind.defaultFallbackIcon,
    showTypeBadge: Boolean = true,
    aspectRatio: Float = 1f,
) {
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val isArtist = kind == MediaCardKind.Artist
    val shape: Shape = remember(isArtist, cornerRadius) {
        if (isArtist) CircleShape else app.vibra.ui.theme.VibraShapes.adaptive(cornerRadius)
    }

    Box(
        modifier =
            modifier
                .aspectRatio(aspectRatio)
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    expansionShape = shape,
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
                ).clip(shape)
                .background(Color(0xFF202024), shape),
    ) {
        VibraArtwork(
            url = artworkUrl,
            shape = RectangleShape,
            contentDescription = title.takeIf { it.isNotBlank() },
            sizePx = if (compact) SmallArtworkPx else if (aspectRatio > 1.2f) 640 else 480,
            fallbackIcon = fallbackIcon,
            ytimgResizePolicy = if (aspectRatio != 1f) YtimgResizePolicy.PreserveOriginal else YtimgResizePolicy.AllowAnyAspect,
            modifier = Modifier.fillMaxSize(),
        )

        val isLikedCover = isLikedSongsArtworkUrl(artworkUrl)
        if (!compact && title.isNotBlank()) {
            val isDenseOverlay = titleSize.value <= 13f
            val overlayHorizontalPadding =
                when {
                    isDenseOverlay && isArtist -> 14.dp
                    isDenseOverlay -> 8.dp
                    isArtist -> 18.dp
                    else -> 14.dp
                }
            val overlayVerticalPadding =
                when {
                    isDenseOverlay && isArtist -> 10.dp
                    isDenseOverlay -> 7.dp
                    isArtist -> 14.dp
                    else -> 12.dp
                }
            val iconSize =
                when {
                    titleSize.value >= 20f -> 16.dp
                    isDenseOverlay -> 11.dp
                    else -> 13.dp
                }
            val iconSpacing = if (isDenseOverlay) 4.dp else 5.dp
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(CoverBottomScrim),
            )
            Column(
                modifier =
                    Modifier
                        .align(if (isArtist) Alignment.BottomCenter else Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(
                            horizontal = overlayHorizontalPadding,
                            vertical = overlayVerticalPadding,
                        ),
                horizontalAlignment = if (isArtist) Alignment.CenterHorizontally else Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                val titleTextStyle =
                    MaterialTheme.typography.titleMedium.copy(
                        fontSize = titleSize,
                        fontWeight = titleWeight,
                        lineHeight = (titleSize.value + if (isDenseOverlay) 3f else 4f).sp,
                    )
                if (showTypeBadge) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement =
                            if (isArtist) {
                                Arrangement.spacedBy(iconSpacing, Alignment.CenterHorizontally)
                            } else {
                                Arrangement.spacedBy(iconSpacing)
                            },
                    ) {
                        val badgeIcon = if (isLikedCover) VibraIcons.HeartFilled else kind.badgeIconRes
                        Icon(
                            painter = painterResource(badgeIcon),
                            contentDescription = null,
                            tint = VibraNoir.Accent.copy(alpha = 0.88f),
                            modifier = Modifier.size(iconSize),
                        )
                        Text(
                            text = title,
                            style = titleTextStyle,
                            color = VibraNoir.Accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = if (isArtist) TextAlign.Center else TextAlign.Start,
                            modifier = Modifier.expansionElement(title, "title"),
                        )
                    }
                } else {
                    Text(
                        text = title,
                        style = titleTextStyle,
                        color = VibraNoir.Accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = if (isArtist) TextAlign.Center else TextAlign.Start,
                        modifier = Modifier.expansionElement(title, "title"),
                    )
                }
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 15.sp),
                        color = VibraNoir.Muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = if (isArtist) TextAlign.Center else TextAlign.Start,
                    )
                }
            }
        }

        // Crisp 1 dp perimeter stroke on top of artwork + scrim
        val coverStroke = app.vibra.ui.theme.VibraTheme.colors.surfaceStroke
        if (coverStroke.alpha > 0f) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .border(1.dp, coverStroke, shape),
            )
        }
    }
}

private val CoverBottomScrim =
    Brush.verticalGradient(
        0.0f to Color.Transparent,
        0.45f to Color.Transparent,
        0.78f to Color(0x99000000),
        1.0f to Color(0xE6000000),
    )
