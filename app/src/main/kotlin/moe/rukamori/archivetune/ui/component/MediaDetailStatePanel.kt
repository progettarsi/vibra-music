/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.ui.component

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.vibra.ui.components.VibraPrimaryWhiteButton
import app.vibra.ui.theme.LocalVibraContentSurfaceTint
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraTheme
import app.vibra.ui.theme.resolveContentGlassColor
import app.vibra.ui.theme.resolveContentGlassStroke

// Vibra: Noir Moderno state panel (empty/error) for Album, Podcast, Artist & Playlist detail screens.
@Composable
internal fun MediaDetailStatePanel(
    title: String,
    description: String,
    @DrawableRes iconRes: Int? = null,
    @DrawableRes imageRes: Int? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = VibraTheme.colors
    val radii = LocalVibraRadii.current
    val screenTint = LocalVibraContentSurfaceTint.current
    val cardFill = resolveContentGlassColor(colors.contentGlassFallback, screenTint)
    val cardStroke = resolveContentGlassStroke(colors.surfaceStroke, screenTint)
    val cardShape = radii.glassCardShape

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier =
                Modifier
                    .widthIn(max = 400.dp)
                    .padding(horizontal = 20.dp)
                    .clip(cardShape)
                    .background(cardFill, cardShape)
                    .then(
                        if (cardStroke.alpha > 0f) {
                            Modifier.border(1.dp, cardStroke, cardShape)
                        } else {
                            Modifier
                        },
                    ).padding(horizontal = 24.dp, vertical = 28.dp),
        ) {
            when {
                imageRes != null -> {
                    Image(
                        painter = painterResource(imageRes),
                        contentDescription = null,
                        modifier = Modifier.size(120.dp),
                    )
                }

                iconRes != null -> {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier =
                            Modifier
                                .size(64.dp)
                                .clip(CircleShape)
                                .background(colors.badgeFill, CircleShape),
                    ) {
                        Icon(
                            painter = painterResource(iconRes),
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }
            }

            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = colors.accent,
                textAlign = TextAlign.Center,
            )

            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.muted,
                textAlign = TextAlign.Center,
            )

            if (actionLabel != null && onAction != null) {
                Spacer(modifier = Modifier.height(4.dp))
                VibraPrimaryWhiteButton(
                    text = actionLabel,
                    onClick = onAction,
                )
            }
        }
    }
}
