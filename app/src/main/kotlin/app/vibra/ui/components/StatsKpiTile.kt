/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vibra.ui.motion.rememberTapBounce
import app.vibra.ui.motion.tapBounceInput
import app.vibra.ui.motion.tapBounceLayer
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraDisplay
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme

private val NoFontPaddingPlatformStyle = PlatformTextStyle(includeFontPadding = false)

/**
 * Shared dark-glass KPI tile reused across Profile (`QuickStatisticsBento`, [compact] = true),
 * Your Stats v2 (`Hero + KPI Bento`, [compact] = false), and `StatsFlightOverlay` ([showContainer] = false).
 *
 * Strictly sans-serif (`FontStyle.Normal`, tabular numerals `"tnum"`), hardware-analytic
 * [RoundedCornerShape] (Hybrid 1B), and unified [VibraTheme.colors] tokens.
 */
@Composable
fun StatsKpiTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    @DrawableRes leadingIcon: Int? = null,
    iconTint: Color = VibraNoir.Accent,
    valueColor: Color = VibraTheme.colors.accent,
    compact: Boolean = false,
    showContainer: Boolean = true,
    onClick: (() -> Unit)? = null,
    clickEnabled: Boolean = true,
) {
    val cardShape = LocalVibraRadii.current.glassCardShape
    val colors = VibraTheme.colors
    val bounce = if (onClick != null) rememberTapBounce() else null
    val containerMod =
        if (showContainer) {
            Modifier.vibraGlassCard(shape = cardShape)
        } else {
            Modifier
        }
    val clickMod =
        if (onClick != null && bounce != null) {
            Modifier
                .tapBounceInput(bounce, enabled = clickEnabled)
                .clickable(enabled = clickEnabled, role = Role.Button, onClick = onClick)
        } else {
            Modifier
        }

    Box(
        modifier =
            modifier
                .tapBounceLayer(if (clickEnabled) bounce else null)
                .then(containerMod)
                .then(clickMod)
                .padding(
                    horizontal = if (compact) 10.dp else 16.dp,
                    vertical = if (compact) 8.dp else 12.dp,
                ),
        contentAlignment = if (compact) Alignment.Center else Alignment.CenterStart,
    ) {
        if (compact) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
            ) {
                Text(
                    text = label,
                    style =
                        MaterialTheme.typography.labelSmall.copy(
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontStyle = FontStyle.Normal,
                            platformStyle = NoFontPaddingPlatformStyle,
                        ),
                    color = colors.muted,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (leadingIcon != null) {
                        Icon(
                            painter = painterResource(leadingIcon),
                            contentDescription = null,
                            tint = iconTint,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    Text(
                        text = value,
                        style =
                            MaterialTheme.typography.headlineSmall.copy(
                                fontFamily = VibraDisplay,
                                fontSize = 19.sp,
                                lineHeight = 22.sp,
                                fontWeight = FontWeight.Bold,
                                fontStyle = FontStyle.Normal,
                                fontFeatureSettings = "tnum",
                                platformStyle = NoFontPaddingPlatformStyle,
                            ),
                        color = valueColor,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style =
                            MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.5.sp,
                                lineHeight = 13.sp,
                                fontWeight = FontWeight.Medium,
                                fontStyle = FontStyle.Normal,
                                platformStyle = NoFontPaddingPlatformStyle,
                            ),
                        color = colors.secondary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (leadingIcon != null) {
                        Icon(
                            painter = painterResource(leadingIcon),
                            contentDescription = null,
                            tint = iconTint,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Text(
                        text = label,
                        style =
                            MaterialTheme.typography.bodySmall.copy(
                                fontSize = 13.sp,
                                lineHeight = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontStyle = FontStyle.Normal,
                                platformStyle = NoFontPaddingPlatformStyle,
                            ),
                        color = colors.muted,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = value,
                    style =
                        MaterialTheme.typography.headlineMedium.copy(
                            fontFamily = VibraDisplay,
                            fontSize = 28.sp,
                            lineHeight = 32.sp,
                            fontWeight = FontWeight.Bold,
                            fontStyle = FontStyle.Normal,
                            fontFeatureSettings = "tnum",
                            platformStyle = NoFontPaddingPlatformStyle,
                        ),
                    color = valueColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style =
                            MaterialTheme.typography.labelSmall.copy(
                                fontSize = 12.sp,
                                lineHeight = 15.sp,
                                fontWeight = FontWeight.Medium,
                                fontStyle = FontStyle.Normal,
                                platformStyle = NoFontPaddingPlatformStyle,
                            ),
                        color = colors.secondary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
