/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package moe.rukamori.archivetune.ui.menu

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vibra.ui.components.VibraDialogButton
import app.vibra.ui.components.VibraDialogTokens
import app.vibra.ui.components.VibraWindowDialog as Dialog
import app.vibra.ui.settings.VibraSettingsTokens
import app.vibra.ui.theme.VibraSans
import app.vibra.ui.theme.VibraTheme

// Vibra: Noir Moderno styling using VibraTheme tokens and VibraDialogTokens geometry.
@Composable
fun LoadingScreen(
    isVisible: Boolean,
    value: Int,
    title: String? = null,
    stepText: String? = null,
    indeterminate: Boolean = false,
    cancelLabel: String? = null,
    onCancel: (() -> Unit)? = null,
) {
    if (isVisible) {
        val colors = VibraTheme.colors
        val shellShape = VibraDialogTokens.ShellShape
        val percent = value.coerceIn(0, 100)
        val cancelAction = onCancel
        val resolvedCancelLabel = cancelLabel?.takeIf(String::isNotBlank)
        Dialog(onDismissRequest = {}) {
            Column(
                modifier =
                    Modifier
                        .widthIn(min = 280.dp, max = 380.dp)
                        .padding(16.dp)
                        .clip(shellShape)
                        .background(colors.surfaceFallback, shellShape)
                        .then(
                            if (colors.surfaceStroke.alpha > 0f) {
                                Modifier.border(1.dp, colors.surfaceStroke, shellShape)
                            } else {
                                Modifier
                            },
                        ).padding(horizontal = 24.dp, vertical = 22.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (!title.isNullOrBlank()) {
                    Text(
                        text = title,
                        style =
                            TextStyle(
                                fontFamily = VibraSans,
                                fontWeight = FontWeight.Bold,
                                fontSize = 20.sp,
                                lineHeight = 26.sp,
                            ),
                        color = colors.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!stepText.isNullOrBlank()) {
                        Text(
                            text = stepText,
                            style = VibraSettingsTokens.RowSubtitleStyle,
                            color = colors.muted,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    if (indeterminate) {
                        LinearWavyProgressIndicator(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .height(6.dp),
                            color = colors.accent,
                            trackColor = colors.accent.copy(alpha = 0.14f),
                        )
                    } else {
                        LinearWavyProgressIndicator(
                            progress = { percent / 100f },
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .height(6.dp),
                            color = colors.accent,
                            trackColor = colors.accent.copy(alpha = 0.14f),
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "$percent%",
                        style = VibraSettingsTokens.RowTitleStyle,
                        color = colors.accent,
                    )
                    if (cancelAction != null && resolvedCancelLabel != null) {
                        VibraDialogButton(onClick = cancelAction) {
                            Text(text = resolvedCancelLabel)
                        }
                    }
                }
            }
        }
    }
}
