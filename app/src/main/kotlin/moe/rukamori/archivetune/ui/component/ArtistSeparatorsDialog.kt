/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package moe.rukamori.archivetune.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.vibra.ui.components.VibraDialog
import app.vibra.ui.components.VibraDialogFooter
import app.vibra.ui.components.VibraDialogHeader
import app.vibra.ui.components.VibraDialogPillBadge
import app.vibra.ui.components.VibraDialogPillButton
import app.vibra.ui.components.VibraDialogSection
import app.vibra.ui.components.VibraDialogTokens
import app.vibra.ui.components.VibraFieldShape
import app.vibra.ui.components.vibraOutlinedTextFieldColors
import app.vibra.ui.motion.clickable
import app.vibra.ui.theme.VibraNoir
import moe.rukamori.archivetune.R

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ArtistSeparatorsDialog(
    currentSeparators: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    val separatorsList =
        remember(currentSeparators) {
            currentSeparators.toList().map { it.toString() }.toMutableStateList()
        }
    var newSymbolInput by remember { mutableStateOf("") }

    fun addSymbol() {
        val sym = newSymbolInput
        if (sym.isNotEmpty() && !separatorsList.contains(sym)) {
            separatorsList.add(sym)
        }
        newSymbolInput = ""
    }

    val sampleMetadata = "Kairo Vance, Luna & Solis; Nova"
    val previewArtists =
        remember(separatorsList.toList()) {
            if (separatorsList.isEmpty()) {
                listOf(sampleMetadata)
            } else {
                val pattern = "[${Regex.escape(separatorsList.joinToString(""))}]".toRegex()
                sampleMetadata.split(pattern).map { it.trim() }.filter { it.isNotEmpty() }
            }
        }

    VibraDialog(
        onDismissRequest = onDismiss,
        groupContent = false,
        contentPadding = PaddingValues(0.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(VibraDialogTokens.SectionGap),
        ) {
            VibraDialogHeader(
                title = stringResource(R.string.artist_separators),
                iconRes = R.drawable.ic_solar_user,
            )

            // Removable separator chips + inline symbol input
            VibraDialogSection(contentPadding = PaddingValues(14.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        separatorsList.forEach { symbol ->
                            SeparatorChip(
                                symbol = symbol,
                                onRemove = { separatorsList.remove(symbol) },
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = newSymbolInput,
                            onValueChange = { if (it.length <= 1) newSymbolInput = it },
                            placeholder = { Text(stringResource(R.string.enter_symbol)) },
                            singleLine = true,
                            shape = VibraFieldShape,
                            colors = vibraOutlinedTextFieldColors(),
                            modifier = Modifier.weight(1f),
                        )
                        VibraDialogPillButton(
                            onClick = ::addSymbol,
                            enabled = newSymbolInput.isNotEmpty(),
                            primary = false,
                            height = 48.dp,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_solar_add),
                                contentDescription = stringResource(R.string.add_symbol),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            // Live parsing preview (inspired by Stitch #19)
            VibraDialogSection(contentPadding = PaddingValues(14.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "\"$sampleMetadata\"",
                        style = MaterialTheme.typography.bodySmall,
                        color = VibraNoir.Secondary,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        previewArtists.forEach { artist ->
                            VibraDialogPillBadge(label = artist)
                        }
                    }
                }
            }

            VibraDialogFooter(
                primaryLabel = stringResource(R.string.save),
                onPrimaryClick = { onSave(separatorsList.joinToString("")) },
                secondaryLabel = stringResource(android.R.string.cancel),
                onSecondaryClick = onDismiss,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
private fun SeparatorChip(
    symbol: String,
    onRemove: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.08f), CircleShape)
                .border(1.dp, VibraNoir.SurfaceStroke, CircleShape)
                .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "\"$symbol\"",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = VibraNoir.Accent,
        )
        Spacer(modifier = Modifier.width(6.dp))
        Box(
            modifier =
                Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.12f), CircleShape)
                    .clickable(onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_solar_close),
                contentDescription = null,
                tint = VibraNoir.Muted,
                modifier = Modifier.size(13.dp),
            )
        }
    }
}
