/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.TapBounceHost
import app.vibra.ui.motion.TapBounceHostContent
import app.vibra.ui.motion.noTapBounce
import app.vibra.ui.motion.tapBounceInput
import app.vibra.ui.motion.tapBounceLayer
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.LocalVibraRowShapes
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraRowShapes

/**
 * How a song row paints its container (Figma "Canzone" component variants).
 */
enum class RowBackground {
    /** `BG=Default`: rounded surface-container card (playlists, queue). */
    Card,

    /** `BG=noBack`: no container (album track lists, rows inside home cards). */
    None,
}

/**
 * The Vibra song row — the single row implementation used everywhere: Vibra screens, the
 * queue, and (through `ListItem` in Items.kt) every list inherited from the engine.
 *
 *   [ thumb ]  Title (title-large, medium)                trailing (e.g. 3:00, ⋮)
 *              subtitle (label-medium, on-surface-variant)
 *
 * The click/long-click modifier from the caller is applied *inside* the rounded clip so
 * ripples follow the card shape. The active (now playing) row tints to the secondary
 * container with an effects spring. With [bounceOnTap] (song rows) a tap gives the row a light
 * bounce; taps on the trailing controls don't.
 */
@Composable
fun VibraRow(
    title: String,
    thumbnail: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    interactionModifier: Modifier = Modifier,
    subtitle: (@Composable RowScope.() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
    isActive: Boolean = false,
    isPlaying: Boolean = false,
    background: RowBackground = RowBackground.Card,
    bounceOnTap: Boolean = false,
    containerInset: androidx.compose.ui.unit.Dp? = null,
    onThumbnailBounds: ((androidx.compose.ui.geometry.Rect) -> Unit)? = null,
) {
    val radii = LocalVibraRadii.current
    val nested = remember(radii, containerInset) {
        containerInset?.let { VibraRowShapes(radii.inset(radii.card, it)) }
    }
    val rowClipShape = nested?.container ?: radii.glassRowShape
    val thumbClipShape = nested?.thumbnail ?: radii.glassThumbShape
    val containerColor by animateColorAsState(
        targetValue =
            when {
                isActive -> app.vibra.ui.theme.VibraNoir.TappedSurface
                background == RowBackground.Card -> app.vibra.ui.theme.VibraNoir.Surface
                else -> Color.Transparent
            },
        animationSpec = Liquid.effects(),
        label = "rowContainer",
    )
    val activeAccentColor = if (isActive) vibraNowPlayingAccentColor() else app.vibra.ui.theme.VibraNoir.Accent
    val effectiveIsPlaying =
        if (isActive) {
            isPlaying || LocalNowPlayingTrack.current.isPlaying
        } else {
            false
        }
    val titleColor = activeAccentColor
    val secondaryColor = app.vibra.ui.theme.VibraNoir.Secondary

    // The row owns the bounce and return-landing transform of the caller's click modifier:
    // both scale outside the rounded clip and background, so card, ripple and content move as one.
    app.vibra.ui.motion.ExpansionSourceHost { expansionMod ->
        TapBounceHost { bounce ->
            Row(
                modifier =
                    modifier
                        .then(expansionMod)
                        .tapBounceLayer(bounce)
                        .clip(rowClipShape)
                        .background(containerColor)
                        .then(if (bounceOnTap && bounce != null) Modifier.tapBounceInput(bounce) else Modifier)
                        .then(interactionModifier)
                        .heightIn(min = VibraDimens.RowHeight)
                        .padding(start = 8.dp, end = 12.dp, top = 7.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TapBounceHostContent {
                    val thumbBoundsMod =
                        if (onThumbnailBounds != null) {
                            Modifier.onPlaced { onThumbnailBounds(it.boundsInRoot()) }
                        } else {
                            Modifier
                        }
                    Box(
                        modifier =
                            Modifier
                                .size(VibraDimens.RowThumbnail)
                                .then(thumbBoundsMod)
                                .clip(thumbClipShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (nested == null) thumbnail()
                        else CompositionLocalProvider(LocalVibraRowShapes provides nested, content = thumbnail)
                        if (isActive) {
                            Box(
                                modifier =
                                    Modifier
                                        .size(VibraDimens.RowThumbnail)
                                        .background(Color.Black.copy(alpha = 0.52f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                VibraNowPlayingEqualizer(
                                    isPlaying = effectiveIsPlaying,
                                    color = activeAccentColor,
                                    size = 16.dp,
                                )
                            }
                        }
                    }

                    Column(
                        modifier =
                            Modifier
                                .weight(1f)
                                .padding(horizontal = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            color = titleColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (subtitle != null) {
                            CompositionLocalProvider(LocalContentColor provides secondaryColor) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    content = subtitle,
                                )
                            }
                        }
                    }

                    CompositionLocalProvider(LocalContentColor provides secondaryColor) {
                        Row(
                            modifier = if (bounce != null) Modifier.noTapBounce(bounce) else Modifier,
                            verticalAlignment = Alignment.CenterVertically,
                            content = trailing,
                        )
                    }
                }
            }
        }
    }
}

/** Plain subtitle text in the row's label style (13 sp Medium Secondary). */
@Composable
fun RowSubtitleText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = LocalContentColor.current,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Duration on the trailing edge (13 sp Medium Secondary). */
@Composable
fun RowDurationText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = LocalContentColor.current,
        maxLines = 1,
        modifier = Modifier.padding(start = 8.dp),
    )
}
