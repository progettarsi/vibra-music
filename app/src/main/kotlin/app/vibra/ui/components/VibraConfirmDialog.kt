/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme

enum class ConfirmSeverity {
    /** Full red #FF6B6B for irreversible data loss (Delete playlist, Remove all downloads). */
    Destructive,

    /** Soft rose #FF9E9E for medium actions (Clear search/listen history, Reset personalization). */
    Moderate,

    /** Neutral white/glass for reversible actions (Disconnect account). */
    Reversible,
}

/**
 * Unified Noir glass confirmation popup anchored at the bottom (Group 1 Stitch + DESIGN.md §7/§9).
 * Hosted inside [LocalVibraModalHost] with focus scrim blur (`14 dp`), outer shell blur (`34 dp`),
 * flat Layer 2 body surface (`nestedSurface`), and calibrated severity button.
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
                    alignment = Alignment.BottomCenter,
                    onDismiss = onDismiss,
                    content = {
                        ConfirmDialogSheet(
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
            ConfirmDialogSheet(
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
private fun ConfirmDialogSheet(
    title: String,
    body: String,
    confirmLabel: String,
    cancelLabel: String,
    severity: ConfirmSeverity,
    iconRes: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val badgeBg =
        when (severity) {
            ConfirmSeverity.Destructive -> VibraNoir.DangerContainer
            ConfirmSeverity.Moderate -> VibraNoir.DangerSoft.copy(alpha = 0.16f)
            ConfirmSeverity.Reversible -> VibraNoir.BadgeFill
        }
    val iconTint =
        when (severity) {
            ConfirmSeverity.Destructive -> VibraNoir.Danger
            ConfirmSeverity.Moderate -> VibraNoir.DangerSoft
            ConfirmSeverity.Reversible -> VibraNoir.Accent
        }

    VibraDialogSheet {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(VibraDialogTokens.SectionGap),
        ) {
            VibraDialogHeader(
                title = title,
                modifier = Modifier.vibraDialogParallax(tier = 0),
                iconRes = iconRes,
                iconTint = iconTint,
                iconContainerColor = badgeBg,
            )

            if (body.isNotBlank()) {
                val bodyShape = VibraDialogTokens.SectionShape
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .vibraDialogParallax(tier = 1)
                            .clip(bodyShape)
                            .background(VibraTheme.colors.nestedSurface, bodyShape)
                            .padding(horizontal = 18.dp, vertical = 16.dp),
                ) {
                    Text(
                        text = body,
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 23.sp),
                        color = Color.White.copy(alpha = 0.86f),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().vibraDialogParallax(tier = 2).padding(top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                VibraDialogPillButton(
                    onClick = onDismiss,
                    primary = false,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(text = cancelLabel, maxLines = 1)
                }
                when (severity) {
                    ConfirmSeverity.Destructive ->
                        VibraDialogPillButton(
                            onClick = onConfirm,
                            primary = true,
                            destructive = true,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(text = confirmLabel, maxLines = 1)
                        }

                    ConfirmSeverity.Moderate ->
                        VibraDialogPillButton(
                            onClick = onConfirm,
                            primary = true,
                            containerColorOverride = VibraNoir.DangerSoft,
                            contentColorOverride = Color(0xFF1A0909),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(text = confirmLabel, maxLines = 1)
                        }

                    ConfirmSeverity.Reversible ->
                        VibraDialogPillButton(
                            onClick = onConfirm,
                            primary = true,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(text = confirmLabel, maxLines = 1)
                        }
                }
            }
        }
    }
}
