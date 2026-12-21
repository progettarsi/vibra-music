/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.settings

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.ui.components.VibraDialogButton
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.components.vibraGlassItems
import app.vibra.ui.components.vibraGroupedGlassItem
import app.vibra.ui.components.vibraOutlinedTextFieldColors
import app.vibra.ui.theme.LocalVibraContentSurfaceTint
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraTheme
import app.vibra.ui.theme.resolveContentGlassColor
import app.vibra.ui.theme.resolveContentGlassStroke
import com.google.common.collect.ImmutableList
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.ai.AiModelOption
import moe.rukamori.archivetune.constants.AiApiValidationStatus
import moe.rukamori.archivetune.constants.AiProvider
import moe.rukamori.archivetune.viewmodels.AiIntegrationSettingsScreenState
import moe.rukamori.archivetune.viewmodels.AiIntegrationSettingsViewModel
import moe.rukamori.archivetune.viewmodels.AiSettingsEditorField
import moe.rukamori.archivetune.viewmodels.AiSettingsEditorUiModel

private val AiProviderOptions =
    ImmutableList.of(
        AiProvider.GEMINI,
        AiProvider.CHATGPT,
        AiProvider.OPENROUTER,
        AiProvider.CUSTOM,
        AiProvider.NONE,
    )

@Composable
fun VibraAiIntegrationSettingsScreen(
    navController: NavController,
    viewModel: AiIntegrationSettingsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val screenState by viewModel.state.collectAsStateWithLifecycle()
    var showProviderDialog by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(viewModel, context, resources) {
        viewModel.events.collect { messageResId ->
            Toast.makeText(context, resources.getString(messageResId), Toast.LENGTH_SHORT).show()
        }
    }

    val successModel = (screenState as? AiIntegrationSettingsScreenState.Success)?.model

    if (showProviderDialog && successModel != null) {
        val providerOptions =
            AiProviderOptions.map { provider ->
                VibraSettingsOption(provider, provider.label())
            }
        VibraSettingsSingleChoiceDialog(
            title = stringResource(R.string.ai_provider),
            options = providerOptions,
            selected = successModel.provider,
            onSelect = viewModel::selectProvider,
            onDismiss = { showProviderDialog = false },
        )
    }

    successModel?.apiTestError?.let { details ->
        AiApiTestErrorDialog(
            details = details,
            onClose = viewModel::dismissApiTestError,
        )
    }

    if (successModel?.editor?.visible == true) {
        AiSettingsEditorDialog(
            editor = successModel.editor,
            onValueChange = viewModel::updateEditorValue,
            onDismiss = viewModel::dismissEditor,
            onSave = viewModel::saveEditor,
        )
    }

    if (successModel?.modelPicker?.visible == true) {
        AiModelPickerDialog(
            selectedModel = successModel.selectedModel,
            filteredModels = successModel.modelPicker.filteredModels,
            searchQuery = successModel.modelPicker.searchQuery,
            onSearchQueryChange = viewModel::updateModelSearchQuery,
            onModelSelected = viewModel::selectModel,
            onDismiss = viewModel::dismissModelPicker,
        )
    }

    VibraSettingsScaffold(
        title = stringResource(R.string.ai_integration),
        onBack = navController::navigateUp,
    ) {
        when (val state = screenState) {
            AiIntegrationSettingsScreenState.Loading -> {
                item(key = "ai_loading") {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        VibraLoadingIndicator(modifier = Modifier.size(32.dp))
                    }
                }
            }

            AiIntegrationSettingsScreenState.Empty -> Unit

            is AiIntegrationSettingsScreenState.Error -> {
                item(key = "ai_error") {
                    VibraSettingsInfoBanner(
                        text = stringResource(state.messageResId),
                        isError = true,
                    )
                }
            }

            is AiIntegrationSettingsScreenState.Success -> {
                val model = state.model

                item(key = "ai_provider_section", contentType = "section") {
                    val modelDescription =
                        when {
                            model.isFetchingModels && model.availableModels.isEmpty() ->
                                stringResource(R.string.ai_model_loading)
                            model.availableModels.isEmpty() && !model.canFetchModels ->
                                stringResource(R.string.ai_model_api_key_required)
                            model.availableModels.isEmpty() ->
                                stringResource(R.string.ai_model_fetch_hint)
                            model.selectedModel.isBlank() ->
                                stringResource(R.string.ai_model_not_selected)
                            else ->
                                model.availableModels.firstOrNull { it.id == model.selectedModel }?.displayName
                                    ?: model.selectedModel
                        }
                    VibraSettingsSectionHeader(
                        title = stringResource(R.string.ai_provider_settings),
                        topPadding = 2.dp,
                    )
                    VibraSettingsCard(hasLeadingIcons = true) {
                        row {
                            VibraSettingsRow(
                                title = stringResource(R.string.ai_provider),
                                subtitle = stringResource(R.string.ai_provider_desc),
                                value = model.provider.label(),
                                iconRes = VibraIcons.Tuning,
                                onClick = { showProviderDialog = true },
                            )
                        }
                        row(visible = model.provider == AiProvider.CUSTOM) {
                            VibraSettingsRow(
                                title = stringResource(R.string.ai_custom_endpoint),
                                subtitle = model.customEndpoint.ifBlank { null },
                                iconRes = VibraIcons.Radio,
                                onClick = { viewModel.openEditor(AiSettingsEditorField.CUSTOM_ENDPOINT) },
                            )
                        }
                        row {
                            VibraSettingsRow(
                                title = stringResource(R.string.ai_api_key),
                                subtitle =
                                    if (model.apiKey.isBlank()) {
                                        stringResource(R.string.ai_api_key_missing)
                                    } else {
                                        stringResource(R.string.ai_api_key_configured)
                                    },
                                iconRes = VibraIcons.ShieldOutline,
                                enabled = model.provider != AiProvider.NONE,
                                onClick = { viewModel.openEditor(AiSettingsEditorField.API_KEY) },
                            )
                        }
                        row(visible = model.provider != AiProvider.NONE && model.provider != AiProvider.CUSTOM) {
                            VibraSettingsRow(
                                title = stringResource(R.string.ai_model),
                                subtitle = modelDescription,
                                iconRes = VibraIcons.List,
                                enabled = model.canUseModelPicker,
                                showChevron = false,
                                onClick =
                                    if (model.canUseModelPicker && model.availableModels.isNotEmpty()) {
                                        viewModel::openModelPicker
                                    } else if (model.canFetchModels) {
                                        viewModel::fetchModels
                                    } else {
                                        null
                                    },
                                trailing = {
                                    if (model.isFetchingModels) {
                                        VibraLoadingIndicator(modifier = Modifier.size(22.dp))
                                    } else {
                                        Box(
                                            modifier =
                                                Modifier
                                                    .size(36.dp)
                                                    .clip(CircleShape)
                                                    .background(VibraTheme.colors.accent.copy(alpha = 0.08f))
                                                    .clickable(
                                                        enabled = model.canFetchModels,
                                                        onClick = viewModel::fetchModels,
                                                    ),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                painter = painterResource(VibraIcons.Restart),
                                                contentDescription = stringResource(R.string.ai_fetch_models),
                                                tint =
                                                    VibraTheme.colors.accent.copy(
                                                        alpha = if (model.canFetchModels) 0.90f else 0.35f,
                                                    ),
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                },
                            )
                        }
                        row(visible = model.provider == AiProvider.CUSTOM) {
                            VibraSettingsRow(
                                title = stringResource(R.string.ai_model),
                                subtitle = model.customModel.ifBlank { null },
                                iconRes = VibraIcons.List,
                                onClick = { viewModel.openEditor(AiSettingsEditorField.CUSTOM_MODEL) },
                            )
                        }
                        row {
                            val testIcon =
                                when {
                                    model.validationStatus == AiApiValidationStatus.SUCCESS -> VibraIcons.Check
                                    model.validationStatus == AiApiValidationStatus.FAILED -> VibraIcons.DangerTriangle
                                    else -> VibraIcons.Restart
                                }
                            val statusText =
                                if (model.isTesting) {
                                    stringResource(R.string.ai_api_testing)
                                } else {
                                    model.validationStatus.label()
                                }
                            VibraSettingsRow(
                                title = stringResource(R.string.ai_test_api),
                                subtitle = statusText,
                                iconRes = testIcon,
                                titleColor =
                                    if (model.validationStatus == AiApiValidationStatus.FAILED) {
                                        VibraTheme.colors.danger
                                    } else {
                                        VibraTheme.colors.accent
                                    },
                                enabled = model.canTestApi,
                                showChevron = false,
                                onClick = viewModel::testApi,
                                trailing =
                                    if (model.isTesting) {
                                        { VibraLoadingIndicator(modifier = Modifier.size(22.dp)) }
                                    } else {
                                        null
                                    },
                            )
                        }
                    }
                }

                model.errorMessage?.let { message ->
                    item(key = "ai_error_banner") {
                        Box(modifier = Modifier.padding(top = 12.dp)) {
                            VibraSettingsInfoBanner(
                                text = message,
                                isError = true,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AiApiTestErrorDialog(
    details: String,
    onClose: () -> Unit,
) {
    val colors = VibraTheme.colors
    val screenTint = LocalVibraContentSurfaceTint.current
    val boxStroke = resolveContentGlassStroke(colors.surfaceStroke, screenTint)
    VibraSettingsModalSheet(
        id = "ai_api_test_error",
        title = stringResource(R.string.ai_api_test_failed),
        onDismiss = onClose,
        scrollable = true,
        footer = {
            VibraDialogButton(
                primary = true,
                onClick = onClose,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(android.R.string.ok))
            }
        },
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(VibraSettingsTokens.InnerButtonShape)
                    .background(colors.accent.copy(alpha = 0.06f), VibraSettingsTokens.InnerButtonShape)
                    .then(
                        if (boxStroke.alpha > 0f) {
                            Modifier.border(1.dp, boxStroke, VibraSettingsTokens.InnerButtonShape)
                        } else {
                            Modifier
                        },
                    ).padding(14.dp),
        ) {
            SelectionContainer {
                Text(
                    text = details,
                    style = VibraSettingsTokens.RowSubtitleStyle.copy(fontFamily = FontFamily.Monospace),
                    color = colors.accent.copy(alpha = 0.88f),
                )
            }
        }
    }
}

@Composable
private fun AiSettingsEditorDialog(
    editor: AiSettingsEditorUiModel,
    onValueChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
) {
    val field = editor.field ?: return
    val titleResId =
        when (field) {
            AiSettingsEditorField.API_KEY -> R.string.ai_api_key
            AiSettingsEditorField.CUSTOM_ENDPOINT -> R.string.ai_custom_endpoint
            AiSettingsEditorField.CUSTOM_MODEL -> R.string.ai_model
        }
    val visualTransformation =
        remember(field) {
            if (field == AiSettingsEditorField.API_KEY) {
                PasswordVisualTransformation()
            } else {
                VisualTransformation.None
            }
        }

    VibraSettingsModalSheet(
        id = "ai_editor_${field.name}",
        title = stringResource(titleResId),
        onDismiss = onDismiss,
        scrollable = false,
        footer = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                VibraDialogButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
                VibraDialogButton(
                    primary = true,
                    enabled = editor.canSave,
                    onClick = onSave,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.save))
                }
            }
        },
    ) {
        OutlinedTextField(
            value = editor.value,
            onValueChange = onValueChange,
            singleLine = true,
            isError = editor.errorMessageResId != null,
            visualTransformation = visualTransformation,
            keyboardOptions =
                KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    imeAction = ImeAction.Done,
                ),
            label = { Text(stringResource(titleResId)) },
            supportingText =
                editor.errorMessageResId?.let { errRes ->
                    {
                        Text(
                            text = stringResource(errRes),
                            color = VibraTheme.colors.danger,
                        )
                    }
                },
            colors = vibraOutlinedTextFieldColors(),
            shape = VibraSettingsTokens.InnerButtonShape,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun AiModelPickerDialog(
    selectedModel: String,
    filteredModels: ImmutableList<AiModelOption>,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onModelSelected: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = VibraTheme.colors
    val screenTint = LocalVibraContentSurfaceTint.current
    val itemFill = resolveContentGlassColor(colors.contentGlassFallback, screenTint)
    val itemStroke = resolveContentGlassStroke(colors.surfaceStroke, screenTint)

    VibraSettingsModalSheet(
        id = "ai_model_picker",
        title = stringResource(R.string.ai_model),
        onDismiss = onDismiss,
        scrollable = false,
        footer = {
            VibraDialogButton(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(android.R.string.cancel))
            }
        },
    ) {
        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            singleLine = true,
            placeholder = {
                Text(
                    text = stringResource(R.string.ai_model_search),
                    style = VibraSettingsTokens.RowValueStyle,
                    color = colors.secondary,
                )
            },
            leadingIcon = {
                Icon(
                    painter = painterResource(VibraIcons.Search),
                    contentDescription = null,
                    tint = colors.muted,
                    modifier = Modifier.size(18.dp),
                )
            },
            trailingIcon =
                if (searchQuery.isNotBlank()) {
                    {
                        Box(
                            modifier =
                                Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .clickable { onSearchQueryChange("") },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(VibraIcons.Close),
                                contentDescription = stringResource(R.string.clear),
                                tint = colors.muted,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                } else {
                    null
                },
            colors = vibraOutlinedTextFieldColors(),
            shape = VibraSettingsTokens.InnerButtonShape,
            modifier = Modifier.fillMaxWidth(),
        )

        if (filteredModels.isEmpty()) {
            Text(
                text = stringResource(R.string.ai_model_no_results),
                style = VibraSettingsTokens.RowSubtitleStyle,
                color = colors.muted,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
            )
        } else {
            LazyColumn(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
            ) {
                vibraGlassItems(
                    items = filteredModels,
                    key = { _, model -> model.id },
                    contentType = { _, _ -> "ai_model" },
                ) { _, model, position ->
                    VibraSettingsRadioRow(
                        title = model.displayName,
                        subtitle = if (model.displayName != model.id) model.id else null,
                        selected = model.id == selectedModel,
                        onClick = { onModelSelected(model.id) },
                        modifier =
                            Modifier.vibraGroupedGlassItem(
                                position = position,
                                fill = itemFill,
                                stroke = itemStroke,
                            ),
                    )
                }
            }
        }
    }
}

@Composable
private fun AiProvider.label(): String =
    when (this) {
        AiProvider.CHATGPT -> stringResource(R.string.ai_provider_openai)
        AiProvider.GEMINI -> stringResource(R.string.ai_provider_gemini)
        AiProvider.OPENROUTER -> stringResource(R.string.ai_provider_openrouter)
        AiProvider.CUSTOM -> stringResource(R.string.custom)
        AiProvider.NONE -> stringResource(R.string.ai_provider_none)
    }

@Composable
private fun AiApiValidationStatus.label(): String =
    when (this) {
        AiApiValidationStatus.UNKNOWN -> stringResource(R.string.ai_api_status_unknown)
        AiApiValidationStatus.SUCCESS -> stringResource(R.string.ai_api_status_success)
        AiApiValidationStatus.FAILED -> stringResource(R.string.ai_api_status_failed)
    }
