/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.lyrics

import app.vibra.ui.theme.VibraIcons
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.VibraGlassRole
import app.vibra.ui.components.vibraGlassSurface
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.theme.VibraNoir
import java.util.Locale
import moe.rukamori.archivetune.R

private const val MinSyncOffsetMs = -5000
private const val MaxSyncOffsetMs = 5000

/**
 * Compact floating glass pill anchored over the lyrics so the user can fine-tune sync offset
 * while watching the active line move in real time.
 */
@Composable
internal fun VibraLiveSyncOffsetBar(
    offsetMs: Int,
    onOffsetChange: (Int) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberVibraHaptics()
    fun step(delta: Int) {
        val next = (offsetMs + delta).coerceIn(MinSyncOffsetMs, MaxSyncOffsetMs)
        if (next != offsetMs) {
            haptics.tick()
            onOffsetChange(next)
        }
    }

    Row(
        modifier =
            modifier
                .heightIn(min = 50.dp)
                .vibraGlassSurface(
                    shape = CircleShape,
                    blurRadius = VibraBlurTokens.SurfaceBlur,
                    tint = Color.Unspecified,
                    strokeColor = VibraNoir.SurfaceStroke,
                    role = VibraGlassRole.Content,
                ).padding(horizontal = 8.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SyncStepChip(label = "-0.5s", onClick = { step(-500) })
        SyncStepChip(label = "-0.1s", onClick = { step(-100) })

        Box(
            modifier =
                Modifier
                    .clip(CircleShape)
                    .clickable(role = Role.Button) {
                        if (offsetMs != 0) {
                            haptics.press()
                            onOffsetChange(0)
                        }
                    }.padding(horizontal = 10.dp, vertical = 6.dp)
                    .widthIn(min = 54.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = formatSyncOffsetSeconds(offsetMs),
                color = if (offsetMs == 0) Color.White.copy(alpha = 0.72f) else Color.White,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }

        SyncStepChip(label = "+0.1s", onClick = { step(100) })
        SyncStepChip(label = "+0.5s", onClick = { step(500) })

        Box(
            modifier =
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button) {
                        haptics.press()
                        onClose()
                    },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(VibraIcons.Check),
                contentDescription = stringResource(android.R.string.ok),
                tint = Color.White,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun SyncStepChip(
    label: String,
    onClick: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.9f),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

private fun formatSyncOffsetSeconds(offsetMs: Int): String =
    when {
        offsetMs == 0 -> "0.0s"
        offsetMs > 0 -> String.format(Locale.US, "+%.1fs", offsetMs / 1000f)
        else -> String.format(Locale.US, "%.1fs", offsetMs / 1000f)
    }
