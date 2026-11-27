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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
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
    artworkShape: Shape = RoundedCornerShape(8.dp),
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
                height = statusTop + 116.dp,
                modifier = Modifier.graphicsLayer { alpha = scrollProgress().coerceIn(0f, 1f) },
            )
        }
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = VibraDimens.Gutter, vertical = 10.dp)
                    .height(VibraDimens.TopBarButtonHeight),
        ) {
            // Left slot
            Box(modifier = Modifier.align(Alignment.CenterStart)) {
                when {
                    leadingContent != null -> leadingContent()
                    onBack != null && showBackLabel ->
                        VibraGlassPillButton(
                            text = stringResource(R.string.vibra_back),
                            icon = VibraIcons.Back,
                            onClick = onBack,
                            height = VibraDimens.TopBarButtonHeight,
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

            // Center slot: naked cover + title (no glass pill around title, matching Figma 1:1)
            if (title.isNotEmpty()) {
                Row(
                    modifier =
                        Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 96.dp)
                            .graphicsLayer {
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
                    }
                    Text(
                        text = title,
                        style = titleStyle,
                        color = VibraNoir.Accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() },
                    )
                }
            }

            // Right slot: contextual action
            Box(modifier = Modifier.align(Alignment.CenterEnd)) {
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
    val color = VibraNoir.Back
    val status = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(modifier = modifier.fillMaxWidth()) {
        VibraEdgeFade(
            edge = EdgePosition.Top,
            height = status + 56.dp,
            backColor = color,
        )
    }
}
