/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.detail

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected as semanticsSelected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.VibraDialog
import app.vibra.ui.components.VibraDialogDivider
import app.vibra.ui.components.VibraDialogHeader
import app.vibra.ui.components.VibraDialogOptionRow
import app.vibra.ui.components.VibraDialogSection
import app.vibra.ui.components.VibraDialogTokens
import app.vibra.ui.components.vibraGlassSurface
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.theme.VibraIcons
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
 * Compact Noir sort popup with explicit two-tier UX hierarchy:
 * 1. Clean title header (`Ordina`)
 * 2. Full-width 2-segment direction selector (`Crescente` / `Decrescente`) — immediately obvious and 1-tap toggleable
 * 3. Grouped criteria card below with luminous selected state + trailing checkmark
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
    val haptics = rememberVibraHaptics()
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
                title = stringResource(R.string.vibra_detail_sort),
                iconRes = VibraIcons.List,
            )

            // Tier 1: Explicit full-width direction quick-actions
            if (showDirectionToggle) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SortDirectionSegment(
                        label = stringResource(R.string.sort_ascending),
                        iconRes = VibraIcons.ArrowUp,
                        selected = !sortDescending,
                        onClick = {
                            if (sortDescending) {
                                haptics.toggle(true)
                                onToggleDirection()
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                    SortDirectionSegment(
                        label = stringResource(R.string.sort_descending),
                        iconRes = VibraIcons.ArrowDown,
                        selected = sortDescending,
                        onClick = {
                            if (!sortDescending) {
                                haptics.toggle(true)
                                onToggleDirection()
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // Tier 2: Category criteria card (exact 6 dp concentric inset all around)
            VibraDialogSection(contentPadding = PaddingValues(VibraDialogTokens.RowInset)) {
                options.forEachIndexed { index, option ->
                    val isCurrent = option == selected
                    if (index > 0 && !isCurrent && options[index - 1] != selected) {
                        VibraDialogDivider(startIndent = 48.dp)
                    }
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clip(VibraDialogTokens.RowShape)
                                .background(if (isCurrent) Color.White.copy(alpha = 0.08f) else Color.Transparent)
                                .semantics { this.semanticsSelected = isCurrent }
                                .clickable(role = Role.RadioButton) {
                                    haptics.press()
                                    onSelectOption(option)
                                    onDismiss()
                                }
                                .heightIn(min = VibraDialogTokens.RowMinHeight)
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        // Monochrome Noir radio button on the left of the option title
                        Box(
                            modifier =
                                Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .border(
                                        width = if (isCurrent) 2.dp else 1.5.dp,
                                        color = if (isCurrent) VibraNoir.Accent else Color.White.copy(alpha = 0.30f),
                                        shape = CircleShape,
                                    ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isCurrent) {
                                Box(
                                    modifier =
                                        Modifier
                                            .size(10.dp)
                                            .clip(CircleShape)
                                            .background(VibraNoir.Accent, CircleShape),
                                )
                            }
                        }
                        Text(
                            text = stringResource(labelRes(option)),
                            style =
                                MaterialTheme.typography.bodyLarge.copy(
                                    fontSize = 15.sp,
                                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                            color = if (isCurrent) VibraNoir.Accent else VibraNoir.Muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SortDirectionSegment(
    label: String,
    @androidx.annotation.DrawableRes iconRes: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val contentColor by animateColorAsState(
        targetValue = if (selected) VibraNoir.OnAccent else VibraNoir.Muted,
        animationSpec = VibraMotion.screen(),
        label = "sortDirContent",
    )
    val shape = VibraDialogTokens.QuickTileShape
    val surfaceMod =
        if (selected) {
            Modifier.clip(shape).background(VibraNoir.Accent, shape)
        } else {
            Modifier.vibraGlassSurface(
                shape = shape,
                blurRadius = VibraBlurTokens.SurfaceBlur,
                tint = VibraNoir.Surface,
                strokeColor = VibraNoir.SurfaceStroke,
            )
        }

    Row(
        modifier =
            modifier
                .heightIn(min = 46.dp)
                .then(surfaceMod)
                .semantics { this.semanticsSelected = selected }
                .clickable(role = Role.RadioButton, onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.5.sp),
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Single action row inside [VibraDetailOptionsDialog]. */
data class DetailOptionItem(
    val label: String,
    @androidx.annotation.DrawableRes val icon: Int,
    val onClick: () -> Unit,
    val destructive: Boolean = false,
)

/** Compact Noir options popup for system/Spotify playlist `⋯` overflow menus. */
@Composable
fun VibraDetailOptionsDialog(
    title: String,
    options: List<DetailOptionItem>,
    onDismiss: () -> Unit,
) {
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
                title = title,
                iconRes = VibraIcons.MenuDots,
            )
            VibraDialogSection(contentPadding = PaddingValues(vertical = 4.dp)) {
                options.forEachIndexed { index, option ->
                    if (index > 0) VibraDialogDivider(startIndent = 46.dp)
                    VibraDialogOptionRow(
                        title = option.label,
                        iconRes = option.icon,
                        destructive = option.destructive,
                        onClick = {
                            onDismiss()
                            option.onClick()
                        },
                    )
                }
            }
        }
    }
}
