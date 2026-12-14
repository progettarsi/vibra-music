/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.AppBarHeight

/**
 * Floating Noir glass topbar aligned 1:1 to Figma "topbar" (Node 59121:3769):
 * - Left: optional 48 dp glass `< Back` pill (or icon-only circle when [showBackLabel] is false),
 *   or custom [leadingContent] (e.g. official Vibra logo on Homepage scrolled)
 * - Center: naked centered title (+ optional 28 dp cover, NO pill wrapper!), smoothly revealed
 *   via [scrollProgress] in graphicsLayer (0 recompositions per scroll frame)
 * - Right: optional contextual glass button ([trailingContent] or 48 dp glass `⋯` circle)
 * - Backed by progressive top fade ([VibraEdgeFade]) controlled by [scrollProgress]
 */
@Composable
fun VibraFloatingTopBar(
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    title: String = "",
    artworkUrl: String? = null,
    @DrawableRes leadingGlyphRes: Int? = null,
    leadingDotColor: (() -> Color)? = null,
    artworkShape: Shape = app.vibra.ui.theme.adaptiveRoundedCornerShape(8.dp),
    showBackLabel: Boolean = true,
    titleStyle: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.titleMedium,
    scrollProgress: () -> Float = { 0f },
    onMoreClick: (() -> Unit)? = null,
    moreContentDescription: String = stringResource(R.string.vibra_more),
    leadingContent: (@Composable () -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
    showTopFadeOnScroll: Boolean = true,
) {
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(modifier = modifier.fillMaxWidth()) {
        if (showTopFadeOnScroll) {
            VibraEdgeFade(
                edge = EdgePosition.Top,
                height = statusTop + VibraBlurTokens.TopEdgeFadeReach,
                visibilityAlpha = scrollProgress,
            )
        }
        // Structured 3-slot TopBar rail (48 dp height, 12 dp minimum inter-slot clearance,
        // optically centered title+cover clamped strictly inside available left/right bounds).
        val topEdgeBlur = if (showTopFadeOnScroll) rememberQuantizedEdgeBlur(scrollProgress) else 0.dp
        ProvideVibraBlurStack(addedBlur = topEdgeBlur) {
        Layout(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = VibraDimens.Gutter, vertical = 10.dp)
                    .height(VibraDimens.TopBarButtonHeight),
            content = {
                Box(modifier = Modifier.layoutId("left")) {
                    when {
                        leadingContent != null -> leadingContent()
                        onBack != null && showBackLabel ->
                            VibraCollapsibleGlassPillButton(
                                text = stringResource(R.string.vibra_back),
                                icon = VibraIcons.Back,
                                onClick = onBack,
                                collapseProgress = scrollProgress,
                                expandedHeight = VibraDimens.TopBarButtonHeight,
                                compactSize = VibraDimens.TopBarButtonHeight,
                                iconSize = 18.dp,
                                useRealBlur = true,
                            )
                        onBack != null ->
                            VibraGlassIconButton(
                                icon = VibraIcons.Back,
                                contentDescription = stringResource(R.string.vibra_back),
                                onClick = onBack,
                                size = VibraDimens.TopBarButtonHeight,
                                iconSize = 20.dp,
                                useRealBlur = true,
                            )
                    }
                }

                Box(modifier = Modifier.layoutId("center")) {
                    if (title.isNotEmpty()) {
                        Row(
                            modifier =
                                Modifier.graphicsLayer {
                                    val p = scrollProgress().coerceIn(0f, 1f)
                                    alpha = p
                                    translationY = (1f - p) * 6.dp.toPx()
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            when {
                                artworkUrl != null -> {
                                    VibraArtwork(
                                        url = artworkUrl,
                                        shape = artworkShape,
                                        sizePx = SmallArtworkPx,
                                        participateInExpansionFlight = false,
                                        modifier = Modifier.size(28.dp),
                                    )
                                }

                                leadingGlyphRes != null -> {
                                    androidx.compose.material3.Icon(
                                        painter = androidx.compose.ui.res.painterResource(leadingGlyphRes),
                                        contentDescription = null,
                                        tint = VibraNoir.Accent,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }

                                leadingDotColor != null -> {
                                    Box(
                                        modifier =
                                            Modifier
                                                .size(8.dp)
                                                .clearAndSetSemantics {}
                                                .drawBehind {
                                                    drawCircle(color = leadingDotColor())
                                                },
                                    )
                                }
                            }
                            VibraMarquee(
                                text = title,
                                style = titleStyle,
                                color = VibraNoir.Accent,
                                paused = { scrollProgress() < 0.05f },
                                modifier = Modifier.semantics { heading() },
                            )
                        }
                    }
                }

                Box(modifier = Modifier.layoutId("right")) {
                    when {
                        trailingContent != null -> trailingContent()
                        onMoreClick != null ->
                            VibraGlassIconButton(
                                icon = VibraIcons.MenuDots,
                                contentDescription = moreContentDescription,
                                onClick = onMoreClick,
                                size = VibraDimens.TopBarButtonHeight,
                                iconSize = 20.dp,
                                useRealBlur = true,
                            )
                    }
                }
            },
        ) { measurables, constraints ->
            val loose = constraints.copy(minWidth = 0, minHeight = 0)
            val leftPlaceable = measurables.first { it.layoutId == "left" }.measure(loose)
            val rightPlaceable = measurables.first { it.layoutId == "right" }.measure(loose)

            val gapPx = 12.dp.roundToPx()
            val totalW = constraints.maxWidth
            val minCenterX = if (leftPlaceable.width > 0) leftPlaceable.width + gapPx else 0
            val maxCenterX = totalW - (if (rightPlaceable.width > 0) rightPlaceable.width + gapPx else 0)
            val maxCenterW = (maxCenterX - minCenterX).coerceAtLeast(0)

            val centerPlaceable =
                measurables
                    .first { it.layoutId == "center" }
                    .measure(loose.copy(maxWidth = maxCenterW))

            val barH = constraints.maxHeight
            layout(totalW, barH) {
                leftPlaceable.placeRelative(0, (barH - leftPlaceable.height) / 2)
                rightPlaceable.placeRelative(totalW - rightPlaceable.width, (barH - rightPlaceable.height) / 2)
                if (centerPlaceable.width > 0) {
                    val idealX = (totalW - centerPlaceable.width) / 2
                    val maxX = (maxCenterX - centerPlaceable.width).coerceAtLeast(minCenterX)
                    val centerX = idealX.coerceIn(minCenterX, maxX)
                    centerPlaceable.placeRelative(centerX, (barH - centerPlaceable.height) / 2)
                }
            }
        }
        }
    }
}

/** Compatibility topbar used by engine screens that reserve [AppBarHeight]. */
@Composable
fun VibraTopBar(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(AppBarHeight)
                .padding(horizontal = VibraDimens.Gutter),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            VibraGlassPillButton(
                text = stringResource(R.string.vibra_back),
                icon = VibraIcons.Back,
                onClick = onBack,
                height = VibraDimens.TopBarButtonHeight,
                iconSize = 18.dp,
                useRealBlur = true,
            )
        }
        if (title.isNotEmpty()) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = VibraNoir.Accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    Modifier
                        .padding(start = 12.dp)
                        .semantics { heading() },
            )
        }
    }
}

/** Hosts an engine screen with a [VibraTopBar] drawn over its reserved app-bar area. */
@Composable
fun WithVibraTopBar(
    title: String,
    onBack: (() -> Unit)?,
    content: @Composable BoxScope.() -> Unit,
) {
    Box {
        content()
        VibraTopBar(title = title, onBack = onBack, modifier = Modifier.align(Alignment.TopStart))
    }
}

/** Soft fade + progressive edge blur at the top of scrolling screens. */
@Composable
fun TopScrim(modifier: Modifier = Modifier) {
    val color = VibraTheme.colors.back
    val status = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(modifier = modifier.fillMaxWidth()) {
        VibraEdgeFade(
            edge = EdgePosition.Top,
            height = status + 56.dp,
            backColor = color,
        )
    }
}
