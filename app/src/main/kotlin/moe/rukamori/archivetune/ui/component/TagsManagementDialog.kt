/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

@file:OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package moe.rukamori.archivetune.ui.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.toColorInt
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vibra.ui.components.VibraDialog
import app.vibra.ui.components.VibraDialogDivider
import app.vibra.ui.components.VibraDialogFooter
import app.vibra.ui.components.VibraDialogHeader
import app.vibra.ui.components.VibraDialogOptionRow
import app.vibra.ui.components.VibraDialogPillBadge
import app.vibra.ui.components.VibraDialogPillButton
import app.vibra.ui.components.VibraDialogSection
import app.vibra.ui.components.VibraDialogTokens
import app.vibra.ui.components.VibraFieldShape
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.components.vibraOutlinedTextFieldColors
import app.vibra.ui.motion.VibraIconButton as IconButton
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.clickable
import app.vibra.ui.theme.VibraNoir
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.viewmodels.PlaylistTagColorPickerState
import moe.rukamori.archivetune.viewmodels.PlaylistTagEditorState
import moe.rukamori.archivetune.viewmodels.PlaylistTagUiModel
import moe.rukamori.archivetune.viewmodels.PlaylistTagsScreenState
import moe.rukamori.archivetune.viewmodels.PlaylistTagsViewModel

@Composable
fun TagsManagementDialog(
    onDismiss: () -> Unit,
    viewModel: PlaylistTagsViewModel = hiltViewModel(),
) {
    val screenState by viewModel.screenState.collectAsStateWithLifecycle()
    val editorState by viewModel.editorState.collectAsStateWithLifecycle()
    val colorPickerState by viewModel.colorPickerState.collectAsStateWithLifecycle()

    (editorState as? PlaylistTagEditorState.Visible)?.let { editor ->
        AddEditTagDialog(
            editor = editor,
            onNameChange = viewModel::updateEditorName,
            onColorClick = viewModel::openEditorColorPicker,
            onDismiss = viewModel::dismissEditor,
            onSave = viewModel::saveEditor,
        )
    }

    (colorPickerState as? PlaylistTagColorPickerState.Visible)?.let { colorPicker ->
        PlaylistTagColorPickerDialog(
            colorPicker = colorPicker,
            onDismiss = viewModel::dismissColorPicker,
            onColorSelected = viewModel::selectColor,
        )
    }

    VibraDialog(
        onDismissRequest = onDismiss,
        groupContent = false,
        contentPadding = PaddingValues(0.dp),
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        TagsManagementContent(
            state = screenState,
            onAddTag = viewModel::openCreateEditor,
            onEditTag = viewModel::openEditEditor,
            onChangeColor = viewModel::openTagColorPicker,
            onDeleteTag = viewModel::deleteTag,
            onDismiss = onDismiss,
        )
    }
}

@Composable
private fun TagsManagementContent(
    state: PlaylistTagsScreenState,
    onAddTag: () -> Unit,
    onEditTag: (String) -> Unit,
    onChangeColor: (String) -> Unit,
    onDeleteTag: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val countBadge = (state as? PlaylistTagsScreenState.Success)?.tags?.size?.toString()
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(VibraDialogTokens.SectionGap),
    ) {
        VibraDialogHeader(
            title = stringResource(R.string.manage_tags),
            subtitle = stringResource(R.string.manage_playlist_tags_desc),
            iconRes = R.drawable.ic_solar_magic_wand,
            trailing = countBadge?.let { count -> { VibraDialogPillBadge(label = count) } },
        )

        when (state) {
            PlaylistTagsScreenState.Loading -> {
                VibraDialogSection(contentPadding = PaddingValues(28.dp)) {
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
                VibraDialogSection(contentPadding = PaddingValues(24.dp)) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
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
                            textAlign = TextAlign.Center,
                        )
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
                VibraDialogSection(
                    modifier = Modifier.weight(1f, fill = false),
                    contentPadding = PaddingValues(vertical = 4.dp),
                ) {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                    ) {
                        itemsIndexed(
                            items = state.tags,
                            key = { _, tag -> tag.id },
                            contentType = { _, _ -> "tag_management_row" },
                        ) { index, tag ->
                            if (index > 0) VibraDialogDivider(startIndent = 44.dp)
                            val editClick = remember(tag.id, onEditTag) { { onEditTag(tag.id) } }
                            val colorClick = remember(tag.id, onChangeColor) { { onChangeColor(tag.id) } }
                            val deleteClick = remember(tag.id, onDeleteTag) { { onDeleteTag(tag.id) } }
                            EditableTagRow(
                                tag = tag,
                                onEdit = editClick,
                                onChangeColor = colorClick,
                                onDelete = deleteClick,
                            )
                        }
                    }
                }
            }
        }

        VibraDialogFooter(
            primaryLabel = stringResource(R.string.add_tag),
            onPrimaryClick = onAddTag,
            primaryIconRes = R.drawable.ic_solar_add,
            secondaryLabel = stringResource(R.string.close),
            onSecondaryClick = onDismiss,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@Composable
private fun EditableTagRow(
    tag: PlaylistTagUiModel,
    onEdit: () -> Unit,
    onChangeColor: () -> Unit,
    onDelete: () -> Unit,
) {
    val swatchColor = rememberTagColor(tag.color)
    VibraDialogOptionRow(
        title = tag.name,
        onClick = onEdit,
        leading = {
            Box(
                modifier =
                    Modifier
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(swatchColor, CircleShape)
                        .border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape),
            )
        },
        trailing = {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                IconButton(onClick = onChangeColor, modifier = Modifier.size(38.dp)) {
                    Icon(
                        painter = painterResource(R.drawable.ic_solar_palette),
                        contentDescription = stringResource(R.string.choose_color),
                        tint = VibraNoir.Muted,
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(38.dp)) {
                    Icon(
                        painter = painterResource(R.drawable.ic_solar_trash),
                        contentDescription = stringResource(R.string.delete),
                        tint = VibraNoir.Danger,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        },
    )
}

@Composable
private fun AddEditTagDialog(
    editor: PlaylistTagEditorState.Visible,
    onNameChange: (String) -> Unit,
    onColorClick: () -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val title =
        if (editor.tagId == null) {
            stringResource(R.string.add_tag)
        } else {
            stringResource(R.string.edit_tag)
        }

    VibraDialog(
        onDismissRequest = onDismiss,
        groupContent = false,
        contentPadding = PaddingValues(0.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(VibraDialogTokens.SectionGap),
        ) {
            VibraDialogHeader(
                title = title,
                iconRes = if (editor.tagId == null) R.drawable.ic_solar_add else R.drawable.ic_solar_pen,
            )

            VibraDialogSection(contentPadding = PaddingValues(14.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = editor.name,
                        onValueChange = onNameChange,
                        label = { Text(text = stringResource(R.string.tag_name)) },
                        singleLine = true,
                        shape = VibraFieldShape,
                        colors = vibraOutlinedTextFieldColors(),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions =
                            KeyboardActions(
                                onDone = {
                                    if (!editor.canSave) return@KeyboardActions
                                    keyboardController?.hide()
                                    onSave()
                                },
                            ),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    VibraDialogOptionRow(
                        title = stringResource(R.string.tag_color),
                        subtitle = stringResource(R.string.tap_to_change_color),
                        onClick = onColorClick,
                        leading = {
                            PlaylistTagColorSwatch(
                                color = editor.color,
                                selected = true,
                                sizeDp = 32.dp,
                            )
                        },
                        trailing = {
                            Icon(
                                painter = painterResource(R.drawable.ic_solar_palette),
                                contentDescription = null,
                                tint = VibraNoir.Secondary,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                    )
                }
            }

            VibraDialogFooter(
                primaryLabel = stringResource(R.string.save),
                onPrimaryClick = {
                    keyboardController?.hide()
                    onSave()
                },
                primaryEnabled = editor.canSave,
                secondaryLabel = stringResource(android.R.string.cancel),
                onSecondaryClick = onDismiss,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
private fun PlaylistTagColorPickerDialog(
    colorPicker: PlaylistTagColorPickerState.Visible,
    onDismiss: () -> Unit,
    onColorSelected: (String) -> Unit,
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
                title = stringResource(R.string.choose_color),
                iconRes = R.drawable.ic_solar_palette,
            )

            VibraDialogSection(contentPadding = PaddingValues(16.dp)) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    colorPicker.colors.forEach { color ->
                        val colorClick = remember(color, onColorSelected) { { onColorSelected(color) } }
                        PlaylistTagColorSwatch(
                            color = color,
                            selected = color == colorPicker.selectedColor,
                            onClick = colorClick,
                        )
                    }
                }
            }

            VibraDialogPillButton(
                onClick = onDismiss,
                primary = false,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(text = stringResource(android.R.string.cancel))
            }
        }
    }
}

@Composable
private fun PlaylistTagColorSwatch(
    color: String,
    selected: Boolean,
    sizeDp: androidx.compose.ui.unit.Dp = 44.dp,
    onClick: (() -> Unit)? = null,
) {
    val swatchColor = rememberTagColor(color)
    val animatedSize by animateDpAsState(
        targetValue = if (selected) sizeDp + 4.dp else sizeDp,
        animationSpec = VibraMotion.expand(),
        label = "tagColorSwatchSize",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) VibraNoir.Accent else Color.White.copy(alpha = 0.2f),
        animationSpec = VibraMotion.screen(),
        label = "tagColorSwatchBorder",
    )

    Box(
        modifier =
            Modifier
                .size(animatedSize)
                .clip(CircleShape)
                .background(swatchColor, CircleShape)
                .border(if (selected) 2.5.dp else 1.dp, borderColor, CircleShape)
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Box(
                modifier =
                    Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(VibraNoir.Back.copy(alpha = 0.72f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_solar_check),
                    contentDescription = null,
                    tint = VibraNoir.Accent,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

@Composable
private fun rememberTagColor(color: String): Color {
    val fallback = VibraNoir.Accent
    return remember(color, fallback) {
        runCatching { Color(color.toColorInt()) }.getOrDefault(fallback)
    }
}
