/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

@file:OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package moe.rukamori.archivetune.ui.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.toColorInt
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vibra.ui.components.VibraDialog
import app.vibra.ui.components.VibraDialogFooter
import app.vibra.ui.components.VibraDialogHeader
import app.vibra.ui.components.VibraDialogOptionRow
import app.vibra.ui.components.VibraDialogPillBadge
import app.vibra.ui.components.VibraDialogPillButton
import app.vibra.ui.components.VibraDialogSection
import app.vibra.ui.components.VibraDialogTokens
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.theme.VibraNoir
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.viewmodels.PlaylistTagPlaylistUiModel
import moe.rukamori.archivetune.viewmodels.PlaylistTagUiModel
import moe.rukamori.archivetune.viewmodels.PlaylistTagsScreenState
import moe.rukamori.archivetune.viewmodels.PlaylistTagsViewModel

@Composable
fun AssignTagsDialog(
    playlistId: String,
    onDismiss: () -> Unit,
    viewModel: PlaylistTagsViewModel = hiltViewModel(),
) {
    LaunchedEffect(playlistId) {
        viewModel.setPlaylistId(playlistId)
    }

    val state by viewModel.screenState.collectAsStateWithLifecycle()
    val managementVisible by viewModel.managementVisible.collectAsStateWithLifecycle()

    if (managementVisible) {
        TagsManagementDialog(
            onDismiss = viewModel::dismissManagement,
            viewModel = viewModel,
        )
    }

    (state as? PlaylistTagsScreenState.Success)
        ?.takeIf { success -> success.isBulkAssignVisible }
        ?.let { success ->
            AssignTagsToPlaylistsDialog(
                state = success,
                onDismiss = viewModel::dismissBulkAssign,
                onTagToggle = viewModel::toggleBulkTag,
                onPlaylistToggle = viewModel::toggleBulkPlaylist,
                onSave = { viewModel.saveBulkAssignments(onSaved = viewModel::dismissBulkAssign) },
            )
        }

    VibraDialog(
        onDismissRequest = onDismiss,
        groupContent = false,
        contentPadding = PaddingValues(0.dp),
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        AssignTagsContent(
            state = state,
            onManageTags = viewModel::openManagement,
            onAssignToPlaylists = viewModel::openBulkAssign,
            onTagToggle = viewModel::toggleTagSelection,
            onDismiss = onDismiss,
            onSave = { viewModel.saveSelectedPlaylistTags(onSaved = onDismiss) },
        )
    }
}

@Composable
private fun AssignTagsContent(
    state: PlaylistTagsScreenState,
    onManageTags: () -> Unit,
    onAssignToPlaylists: () -> Unit,
    onTagToggle: (String) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
) {
    val selectedBadge =
        (state as? PlaylistTagsScreenState.Success)?.let { success ->
            pluralStringResource(
                R.plurals.n_selected,
                success.selectedTagIds.size,
                success.selectedTagIds.size,
            )
        }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(VibraDialogTokens.SectionGap),
    ) {
        VibraDialogHeader(
            title = stringResource(R.string.assign_tags),
            iconRes = R.drawable.ic_solar_magic_wand,
            trailing = selectedBadge?.let { badge -> { VibraDialogPillBadge(label = badge) } },
        )

        when (state) {
            PlaylistTagsScreenState.Loading -> {
                VibraDialogSection(contentPadding = PaddingValues(24.dp)) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        VibraLoadingIndicator(modifier = Modifier.size(32.dp))
                        Text(
                            text = stringResource(R.string.loading),
                            style = MaterialTheme.typography.bodySmall,
                            color = VibraNoir.Secondary,
                        )
                    }
                }
            }

            PlaylistTagsScreenState.Empty -> {
                VibraDialogSection(contentPadding = PaddingValues(20.dp)) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_solar_magic_wand),
                            contentDescription = null,
                            tint = VibraNoir.Secondary,
                            modifier = Modifier.size(30.dp),
                        )
                        Text(
                            text = stringResource(R.string.no_tags_available),
                            style = MaterialTheme.typography.bodyMedium,
                            color = VibraNoir.Muted,
                        )
                        VibraDialogPillButton(onClick = onManageTags, primary = false, height = 42.dp) {
                            Text(text = stringResource(R.string.manage_tags))
                        }
                    }
                }
            }

            is PlaylistTagsScreenState.Error -> {
                VibraDialogSection(
                    contentPadding = PaddingValues(16.dp),
                    strokeColor = VibraNoir.Danger.copy(alpha = 0.35f),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_solar_danger_triangle_bold),
                            contentDescription = null,
                            tint = VibraNoir.Danger,
                            modifier = Modifier.size(22.dp),
                        )
                        Text(
                            text = stringResource(state.messageResId),
                            style = MaterialTheme.typography.bodyMedium,
                            color = VibraNoir.Danger,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            is PlaylistTagsScreenState.Success -> {
                // Stitch #15 inspired chip selector inside stacked glass section
                VibraDialogSection(contentPadding = PaddingValues(14.dp)) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.tags.forEach { tag ->
                            val selected = tag.id in state.selectedTagIds
                            AssignTagChip(
                                tag = tag,
                                selected = selected,
                                onClick = { onTagToggle(tag.id) },
                            )
                        }
                    }
                }
            }
        }

        // Secondary quick tools row (Manage tags / Bulk assign)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            VibraDialogPillButton(
                onClick = onManageTags,
                primary = false,
                height = 42.dp,
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = stringResource(R.string.manage_tags),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            VibraDialogPillButton(
                onClick = onAssignToPlaylists,
                enabled = state is PlaylistTagsScreenState.Success,
                primary = false,
                height = 42.dp,
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = stringResource(R.string.assign_tags_to_playlists),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        VibraDialogFooter(
            primaryLabel = stringResource(R.string.save),
            onPrimaryClick = onSave,
            primaryEnabled = state is PlaylistTagsScreenState.Success,
            secondaryLabel = stringResource(android.R.string.cancel),
            onSecondaryClick = onDismiss,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@Composable
private fun AssignTagChip(
    tag: PlaylistTagUiModel,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val haptics = rememberVibraHaptics()
    val swatchColor = rememberTagColor(tag.color)
    val bgColor by animateColorAsState(
        targetValue = if (selected) VibraNoir.Accent else Color.White.copy(alpha = 0.07f),
        animationSpec = VibraMotion.screen(),
        label = "assignTagChipBg",
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) VibraNoir.OnAccent else VibraNoir.Accent,
        animationSpec = VibraMotion.screen(),
        label = "assignTagChipText",
    )

    Row(
        modifier =
            Modifier
                .clip(CircleShape)
                .background(bgColor, CircleShape)
                .border(1.dp, if (selected) Color.Transparent else VibraNoir.SurfaceStroke, CircleShape)
                .clickable(role = Role.Checkbox) {
                    haptics.toggle(!selected)
                    onClick()
                }
                .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (selected) {
            Icon(
                painter = painterResource(R.drawable.ic_solar_check),
                contentDescription = null,
                tint = textColor,
                modifier = Modifier.size(15.dp),
            )
        } else {
            Box(
                modifier =
                    Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(swatchColor, CircleShape),
            )
        }
        Text(
            text = tag.name,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AssignTagsToPlaylistsDialog(
    state: PlaylistTagsScreenState.Success,
    onDismiss: () -> Unit,
    onTagToggle: (String) -> Unit,
    onPlaylistToggle: (String) -> Unit,
    onSave: () -> Unit,
) {
    val selectedBadge =
        pluralStringResource(
            R.plurals.n_selected,
            state.selectedBulkPlaylistIds.size,
            state.selectedBulkPlaylistIds.size,
        )

    VibraDialog(
        onDismissRequest = onDismiss,
        groupContent = false,
        contentPadding = PaddingValues(0.dp),
        openExpanded = true,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(VibraDialogTokens.SectionGap),
        ) {
            VibraDialogHeader(
                title = stringResource(R.string.assign_tags_to_playlists),
                iconRes = R.drawable.ic_solar_magic_wand,
                trailing = { VibraDialogPillBadge(label = selectedBadge) },
            )

            VibraDialogSection(contentPadding = PaddingValues(12.dp)) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    state.tags.forEach { tag ->
                        AssignTagChip(
                            tag = tag,
                            selected = tag.id in state.selectedBulkTagIds,
                            onClick = { onTagToggle(tag.id) },
                        )
                    }
                }
            }

            VibraDialogSection(
                modifier = Modifier.weight(1f, fill = false),
                contentPadding = PaddingValues(vertical = 4.dp),
            ) {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
                ) {
                    items(
                        items = state.playlists,
                        key = { playlist -> playlist.id },
                        contentType = { "bulk_playlist_row" },
                    ) { playlist ->
                        AssignPlaylistRow(
                            playlist = playlist,
                            selected = playlist.id in state.selectedBulkPlaylistIds,
                            onClick = { onPlaylistToggle(playlist.id) },
                        )
                    }
                }
            }

            VibraDialogFooter(
                primaryLabel = stringResource(R.string.save),
                onPrimaryClick = onSave,
                primaryEnabled = state.selectedBulkPlaylistIds.isNotEmpty() && state.selectedBulkTagIds.isNotEmpty(),
                secondaryLabel = stringResource(android.R.string.cancel),
                onSecondaryClick = onDismiss,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
private fun AssignPlaylistRow(
    playlist: PlaylistTagPlaylistUiModel,
    selected: Boolean,
    onClick: () -> Unit,
) {
    VibraDialogOptionRow(
        title = playlist.name,
        subtitle = pluralStringResource(R.plurals.n_song, playlist.songCount, playlist.songCount),
        iconRes = R.drawable.ic_solar_list,
        onClick = onClick,
        trailing = {
            Box(
                modifier =
                    Modifier
                        .size(24.dp)
                        .then(
                            if (selected) Modifier.background(VibraNoir.Accent, CircleShape)
                            else Modifier.border(1.5.dp, VibraNoir.Secondary, CircleShape),
                        ),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Icon(
                        painter = painterResource(R.drawable.ic_solar_check),
                        contentDescription = null,
                        tint = VibraNoir.OnAccent,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        },
    )
}

@Composable
private fun rememberTagColor(color: String): Color {
    val fallback = VibraNoir.Accent
    return remember(color, fallback) {
        runCatching { Color(color.toColorInt()) }.getOrDefault(fallback)
    }
}
