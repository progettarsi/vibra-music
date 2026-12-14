/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package moe.rukamori.archivetune.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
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
import app.vibra.ui.components.VibraDialogSection
import app.vibra.ui.components.VibraDialogTokens
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.theme.VibraNoir
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.viewmodels.PlaylistTagUiModel
import moe.rukamori.archivetune.viewmodels.PlaylistTagsScreenState
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

@Composable
fun PlaylistTagOrderDialog(
    state: PlaylistTagsScreenState,
    initialOrder: List<PlaylistTagUiModel>,
    onDismiss: () -> Unit,
    onConfirm: (List<PlaylistTagUiModel>) -> Unit,
) {
    val tags = remember(initialOrder) { mutableStateListOf(*initialOrder.toTypedArray()) }
    val lazyListState = rememberLazyListState()
    val reorderableState =
        rememberReorderableLazyListState(lazyListState) { from, to ->
            val tag = tags.removeAt(from.index)
            tags.add(to.index, tag)
        }
    val canConfirm = state is PlaylistTagsScreenState.Success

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
                title = stringResource(R.string.arrange_playlist_tags),
                iconRes = R.drawable.ic_solar_reorder,
            )

            VibraDialogSection(
                modifier = Modifier.weight(1f, fill = false),
                contentPadding = PaddingValues(8.dp),
            ) {
                when (state) {
                    PlaylistTagsScreenState.Loading -> {
                        VibraLoadingIndicator(
                            modifier = Modifier.align(Alignment.CenterHorizontally).padding(32.dp),
                        )
                    }

                    PlaylistTagsScreenState.Empty -> {
                        Text(
                            text = stringResource(R.string.no_tags_available),
                            color = VibraNoir.Secondary,
                            modifier = Modifier.padding(20.dp),
                        )
                    }

                    is PlaylistTagsScreenState.Error -> {
                        Text(
                            text = stringResource(state.messageResId),
                            color = VibraNoir.Danger,
                            modifier = Modifier.padding(20.dp),
                        )
                    }

                    is PlaylistTagsScreenState.Success -> {
                        LazyColumn(
                            state = lazyListState,
                            modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            itemsIndexed(
                                items = tags,
                                key = { _, tag -> tag.id },
                                contentType = { _, _ -> "playlist_tag_order_item" },
                            ) { index, tag ->
                                ReorderableItem(reorderableState, key = tag.id) { isDragging ->
                                    Row(
                                        modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .clip(VibraDialogTokens.RowShape)
                                                .background(
                                                    if (isDragging) Color.White.copy(alpha = 0.12f)
                                                    else Color.White.copy(alpha = 0.04f),
                                                )
                                                .border(
                                                    1.dp,
                                                    if (isDragging) Color.White.copy(alpha = 0.35f)
                                                    else VibraNoir.HairlineDivider,
                                                    VibraDialogTokens.RowShape,
                                                )
                                                .padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Text(
                                            text = "${index + 1}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = VibraNoir.Secondary,
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Text(
                                            text = tag.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (isDragging) FontWeight.SemiBold else FontWeight.Medium,
                                            color = VibraNoir.Accent,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Icon(
                                            painter = painterResource(R.drawable.ic_solar_reorder),
                                            contentDescription = null,
                                            tint = if (isDragging) VibraNoir.Accent else VibraNoir.Secondary,
                                            modifier = Modifier.size(20.dp).draggableHandle(),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            VibraDialogFooter(
                primaryLabel = stringResource(android.R.string.ok),
                onPrimaryClick = { onConfirm(tags.toList()) },
                primaryEnabled = canConfirm,
                secondaryLabel = stringResource(android.R.string.cancel),
                onSecondaryClick = onDismiss,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}
