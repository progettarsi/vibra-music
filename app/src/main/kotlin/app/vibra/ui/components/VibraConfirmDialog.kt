/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import moe.rukamori.archivetune.R

enum class ConfirmSeverity {
    /** Full red #FF6B6B for irreversible data loss (Delete playlist, Remove all downloads). */
    Destructive,

    /** Soft rose #FF9E9E for medium actions (Clear search/listen history, Reset personalization). */
    Moderate,

    /** Neutral white/glass for reversible actions (Disconnect account). */
    Reversible,
}

/**
 * Unified Noir glass confirmation dialog (Figma "dialog confirm" 58808:1418).
 * Hosted inside [LocalVibraModalHost] (same-window blur 14 + 45% scrim + VibraMotion.dialog).
 */
@Composable
fun VibraConfirmDialog(
    title: String,
    body: String,
    confirmLabel: String,
    severity: ConfirmSeverity,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    cancelLabel: String = stringResource(android.R.string.cancel),
    iconRes: Int = VibraIcons.DangerTriangle,
) {
    val modalHost = LocalVibraModalHost.current
    if (modalHost != null) {
        val entryId = "confirm_${title.hashCode()}"
        DisposableEffect(entryId, title, body, confirmLabel, severity) {
            modalHost.show(
                VibraModalEntry(
                    id = entryId,
                    onDismiss = onDismiss,
                    content = {
                        ConfirmDialogCard(
                            title = title,
                            body = body,
                            confirmLabel = confirmLabel,
                            cancelLabel = cancelLabel,
                            severity = severity,
                            iconRes = iconRes,
                            onConfirm = {
                                modalHost.dismiss(entryId)
                                onConfirm()
                            },
                            onDismiss = {
                                modalHost.dismiss(entryId)
                                onDismiss()
                            },
                        )
                    },
                ),
            )
            onDispose { modalHost.dismiss(entryId) }
        }
    } else {
        androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
            ConfirmDialogCard(
                title = title,
                body = body,
                confirmLabel = confirmLabel,
                cancelLabel = cancelLabel,
                severity = severity,
                iconRes = iconRes,
                onConfirm = onConfirm,
                onDismiss = onDismiss,
            )
        }
    }
}

@Composable
private fun ConfirmDialogCard(
    title: String,
    body: String,
    confirmLabel: String,
    cancelLabel: String,
    severity: ConfirmSeverity,
    iconRes: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val radii = LocalVibraRadii.current
    val badgeBg =
        when (severity) {
            ConfirmSeverity.Destructive -> VibraNoir.DangerContainer
            ConfirmSeverity.Moderate -> VibraNoir.DangerSoft.copy(alpha = 0.16f)
            ConfirmSeverity.Reversible -> Color(0x1AFFFFFF)
        }
    val iconTint =
        when (severity) {
            ConfirmSeverity.Destructive -> VibraNoir.Danger
            ConfirmSeverity.Moderate -> VibraNoir.DangerSoft
            ConfirmSeverity.Reversible -> VibraNoir.Accent
        }

    Column(
        modifier =
            Modifier
                .widthIn(max = 360.dp)
                .fillMaxWidth()
                .vibraGlassSurface(shape = radii.glassCardShape, blurRadius = VibraBlurTokens.SurfaceBlur)
                .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ProvideVibraBlurStack(
            addedBlur = VibraBlurTokens.SurfaceBlur,
            addedTint = VibraNoir.Surface,
        ) {
            Box(
                modifier =
                    Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(badgeBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(26.dp),
                )
            }

            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = VibraNoir.Accent,
                textAlign = TextAlign.Center,
            )

            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = VibraNoir.Secondary,
                textAlign = TextAlign.Center,
            )

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                VibraGlassPillButton(
                    text = cancelLabel,
                    icon = null,
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                )
                when (severity) {
                    ConfirmSeverity.Destructive ->
                        VibraDangerButton(
                            text = confirmLabel,
                            onClick = onConfirm,
                            containerColor = VibraNoir.Danger,
                            modifier = Modifier.weight(1f),
                        )

                    ConfirmSeverity.Moderate ->
                        VibraDangerButton(
                            text = confirmLabel,
                            onClick = onConfirm,
                            containerColor = VibraNoir.DangerSoft,
                            modifier = Modifier.weight(1f),
                        )

                    ConfirmSeverity.Reversible ->
                        VibraPrimaryWhiteButton(
                            text = confirmLabel,
                            onClick = onConfirm,
                            modifier = Modifier.weight(1f),
                        )
                }
            }
        }
    }
}
