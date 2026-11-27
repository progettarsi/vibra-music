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
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraNoir
import moe.rukamori.archivetune.R

/**
 * Unified 1:1 square cover component matching Figma "new album cover" (Node 59439:8363):
 * - Applies uniformly to albums, playlists, and songs wherever they appear as square tiles.
 * - [compact] = false: overlaid title + subtitle at bottom-start over a bottom-half black fade.
 * - [compact] = true: full-bleed cover + 1 dp hairline stroke only (nested Bento / QuickGrid cells).
 * - [cornerRadius] follows container nesting: 22 dp at screen level, 11–12 dp when nested inside a glass card.
 */
@Composable
fun VibraAlbumCover(
    title: String,
    subtitle: String?,
    artworkUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    compact: Boolean = false,
    cornerRadius: Dp = VibraDimens.GlassRadius,
    titleSize: TextUnit = 16.sp,
    titleWeight: FontWeight = FontWeight.SemiBold,
    @DrawableRes fallbackIcon: Int = R.drawable.album,
) {
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = VibraMotion.press(),
        label = "albumCoverScale",
    )
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }

    Box(
        modifier =
            modifier
                .aspectRatio(1f)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clip(shape)
                .background(Color(0xFF202024), shape)
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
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
                ),
    ) {
        VibraArtwork(
            url = artworkUrl,
            shape = RectangleShape,
            sizePx = if (compact) SmallArtworkPx else 480,
            fallbackIcon = fallbackIcon,
            modifier = Modifier.fillMaxSize(),
        )

        if (!compact && title.isNotBlank()) {
            // Bottom-half dark scrim matching Figma's multiply gradient to pure black
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.0f to Color.Transparent,
                                0.45f to Color.Transparent,
                                0.78f to Color(0x99000000),
                                1.0f to Color(0xE6000000),
                            ),
                        ),
            )
            Column(
                modifier =
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = title,
                    style =
                        MaterialTheme.typography.titleMedium.copy(
                            fontSize = titleSize,
                            fontWeight = titleWeight,
                            lineHeight = (titleSize.value + 4f).sp,
                        ),
                    color = VibraNoir.Accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 15.sp),
                        color = VibraNoir.Muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Crisp 1 dp 10% white inner perimeter stroke (always on top of image + scrim)
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .border(1.dp, VibraNoir.SurfaceStroke, shape),
        )
    }
}
