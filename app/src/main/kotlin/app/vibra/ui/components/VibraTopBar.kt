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
 * Floating Noir glass topbar (shadowless, Figma "topbar"):
 * - Left: 48 dp glass `< Back` pill
 * - Center: compact pill (28 dp cover/logo + 16 sp SemiBold title) revealed on scroll via
 *   [scrollProgress] in graphicsLayer (0 recompositions per scroll frame)
 * - Right: optional 48 dp glass `⋯` menu circle
 */
@Composable
fun VibraFloatingTopBar(
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    title: String = "",
    artworkUrl: String? = null,
    @DrawableRes leadingGlyphRes: Int? = null,
    artworkShape: Shape = RoundedCornerShape(8.dp),
    scrollProgress: () -> Float = { 0f },
    onMoreClick: (() -> Unit)? = null,
    moreContentDescription: String = stringResource(R.string.vibra_more),
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = VibraDimens.Gutter, vertical = 10.dp)
                .height(VibraDimens.TopBarButtonHeight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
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
        } else {
            Spacer(Modifier.width(48.dp))
        }

        if (title.isNotEmpty()) {
            Row(
                modifier =
                    Modifier
                        .weight(1f, fill = false)
                        .padding(horizontal = 8.dp)
                        .graphicsLayer {
                            val p = scrollProgress().coerceIn(0f, 1f)
                            alpha = p
                            translationY = (1f - p) * 8.dp.toPx()
                        }.height(VibraDimens.TopBarButtonHeight)
                        .vibraGlassSurface(shape = CircleShape, blurRadius = 20.dp)
                        .padding(horizontal = 14.dp),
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
                    style = MaterialTheme.typography.titleMedium,
                    color = VibraNoir.Accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
            }
        } else {
            Spacer(Modifier.weight(1f))
        }

        if (onMoreClick != null) {
            VibraGlassIconButton(
                icon = VibraIcons.MenuDots,
                contentDescription = moreContentDescription,
                onClick = onMoreClick,
                size = VibraDimens.TopBarButtonHeight,
                iconSize = 20.dp,
                useRealBlur = true,
            )
        } else {
            Spacer(Modifier.width(48.dp))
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
