/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.detail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.vibra.ui.components.VibraDialog
import app.vibra.ui.components.VibraGlassCard
import app.vibra.ui.components.VibraRadio
import app.vibra.ui.theme.VibraNoir
import moe.rukamori.archivetune.R

/**
 * Formats the editorial summary footer shown below the main tracklist card (`"7 songs · 24 min"`).
 */
@Composable
fun rememberDetailSummaryText(
    songCount: Int,
    totalDurationSeconds: Long,
): String {
    val countText = pluralStringResource(R.plurals.n_song, songCount, songCount)
    val durationText =
        if (totalDurationSeconds > 0L) {
            val totalMinutes = ((totalDurationSeconds + 30L) / 60L).toInt().coerceAtLeast(1)
            val hours = totalMinutes / 60
            val minutes = totalMinutes % 60
            when {
                hours == 0 -> stringResource(R.string.vibra_detail_duration_min, totalMinutes)
                minutes == 0 -> stringResource(R.string.vibra_detail_duration_hr, hours)
                else -> stringResource(R.string.vibra_detail_duration_hr_min, hours, minutes)
            }
        } else {
            null
        }
    return listOfNotNull(countText.takeIf { songCount > 0 }, durationText).joinToString(" · ")
}

/**
 * Compact Noir sort dialog used by Playlist screens when triggered from the top-right `⋯` menu.
 */
@Composable
fun <T : Enum<T>> VibraDetailSortDialog(
    options: List<T>,
    selected: T,
    sortDescending: Boolean,
    showDirectionToggle: Boolean = true,
    labelRes: (T) -> Int,
    onSelectOption: (T) -> Unit,
    onToggleDirection: () -> Unit,
    onDismiss: () -> Unit,
) {
    VibraDialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.vibra_detail_sort),
                    style = MaterialTheme.typography.headlineSmall,
                    color = VibraNoir.Accent,
                )
                if (showDirectionToggle) {
                    Row(
                        modifier =
                            Modifier
                                .clickable(role = Role.Button) { onToggleDirection() }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            painter = painterResource(if (sortDescending) R.drawable.arrow_downward else R.drawable.arrow_upward),
                            contentDescription = null,
                            tint = VibraNoir.Accent,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text =
                                stringResource(
                                    if (sortDescending) R.string.sort_descending else R.string.sort_ascending,
                                ),
                            style = MaterialTheme.typography.labelLarge,
                            color = VibraNoir.Muted,
                        )
                    }
                }
            }

            VibraGlassCard(modifier = Modifier.fillMaxWidth()) {
                options.forEach { option ->
                    val isCurrent = option == selected
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clickable(role = Role.RadioButton) {
                                    onSelectOption(option)
                                    onDismiss()
                                }.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        VibraRadio(selected = isCurrent, onClick = null)
                        Text(
                            text = stringResource(labelRes(option)),
                            style =
                                MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                            color = if (isCurrent) VibraNoir.Accent else VibraNoir.Muted,
                        )
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
        }
    }
}

/** Single action row inside [VibraDetailOptionsDialog]. */
data class DetailOptionItem(
    val label: String,
    @androidx.annotation.DrawableRes val icon: Int,
    val onClick: () -> Unit,
    val destructive: Boolean = false,
)

/** Compact Noir options dialog for system/Spotify playlist `⋯` overflow menus. */
@Composable
fun VibraDetailOptionsDialog(
    title: String,
    options: List<DetailOptionItem>,
    onDismiss: () -> Unit,
) {
    VibraDialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                color = VibraNoir.Accent,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            VibraGlassCard(modifier = Modifier.fillMaxWidth()) {
                options.forEach { option ->
                    val tint = if (option.destructive) VibraNoir.Danger else VibraNoir.Accent
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clickable(role = Role.Button) {
                                    onDismiss()
                                    option.onClick()
                                }.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Icon(
                            painter = painterResource(option.icon),
                            contentDescription = null,
                            tint = tint,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = option.label,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium),
                            color = tint,
                        )
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
        }
    }
}
