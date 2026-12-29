/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.ui.components.ConfirmSeverity
import app.vibra.ui.components.VibraChip
import app.vibra.ui.components.VibraConfirmDialog
import app.vibra.ui.components.VibraDialogButton
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.components.vibraOutlinedTextFieldColors
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraTheme
import kotlin.math.roundToInt
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.LastFmProvider
import moe.rukamori.archivetune.viewmodels.LastFmLoginDialogUiModel
import moe.rukamori.archivetune.viewmodels.LastFmServiceEditorUiModel
import moe.rukamori.archivetune.viewmodels.LastFmSettingsScreenState
import moe.rukamori.archivetune.viewmodels.LastFmSettingsUiModel
import moe.rukamori.archivetune.viewmodels.LastFmSettingsViewModel
import moe.rukamori.archivetune.viewmodels.LastFmTimingEditorUiModel
import moe.rukamori.archivetune.viewmodels.LastFmTimingSetting

@Composable
fun VibraLastFmSettingsScreen(
    navController: NavController,
    viewModel: LastFmSettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var showLogoutConfirm by rememberSaveable { mutableStateOf(false) }

    val successModel = (state as? LastFmSettingsScreenState.Success)?.model

    if (showLogoutConfirm && successModel?.isLoggedIn == true) {
        VibraConfirmDialog(
            title = stringResource(R.string.action_logout),
            body = successModel.username.ifBlank { stringResource(R.string.lastfm_integration) },
            confirmLabel = stringResource(R.string.action_logout),
            severity = ConfirmSeverity.Reversible,
            onConfirm = {
                showLogoutConfirm = false
                viewModel.logout()
            },
            onDismiss = { showLogoutConfirm = false },
        )
    }

    if (successModel != null) {
        LastFmLoginDialog(
            model = successModel,
            dialog = successModel.loginDialog,
            onDismiss = viewModel::dismissLoginDialog,
            onUsernameChange = viewModel::updateLoginUsername,
            onPasswordChange = viewModel::updateLoginPassword,
            onLogin = viewModel::login,
        )
        LastFmServiceEditorDialog(
            editor = successModel.serviceEditor,
            onDismiss = viewModel::dismissServiceEditor,
            onProviderChange = viewModel::updateServiceProvider,
            onCustomEndpointChange = viewModel::updateCustomEndpoint,
            onApiKeyOverrideChange = viewModel::updateApiKeyOverride,
            onSecretOverrideChange = viewModel::updateSecretOverride,
            onSave = viewModel::saveServiceEditor,
        )
        LastFmTimingEditorDialog(
            editor = successModel.timingEditor,
            onDismiss = viewModel::dismissTimingEditor,
            onMinTrackDurationChange = viewModel::updateTimingMinTrackDuration,
            onDelayPercentChange = viewModel::updateTimingDelayPercent,
            onDelaySecondsChange = viewModel::updateTimingDelaySeconds,
            onSave = viewModel::saveTimingEditor,
        )
    }

    VibraSettingsScaffold(
        title = stringResource(R.string.lastfm_integration),
        onBack = navController::navigateUp,
    ) {
        when (val current = state) {
            LastFmSettingsScreenState.Loading -> {
                item(key = "lastfm_loading") {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        VibraLoadingIndicator(modifier = Modifier.size(32.dp))
                    }
                }
            }

            LastFmSettingsScreenState.Empty -> Unit

            is LastFmSettingsScreenState.Error -> {
                item(key = "lastfm_error") {
                    VibraSettingsInfoBanner(
                        text = stringResource(current.messageResId),
                        isError = true,
                    )
                }
            }

            is LastFmSettingsScreenState.Success -> {
                val model = current.model

                item(key = "lastfm_service_section", contentType = "section") {
                    val providerName = stringResource(model.provider.titleResId())
                    val endpointDescription =
                        if (model.endpointValid) {
                            model.resolvedEndpoint
                        } else {
                            stringResource(R.string.lastfm_endpoint_invalid)
                        }
                    VibraSettingsSectionHeader(
                        title = stringResource(R.string.lastfm_service),
                        topPadding = 2.dp,
                    )
                    VibraSettingsCard(hasLeadingIcons = true) {
                        row {
                            VibraSettingsRow(
                                title = stringResource(R.string.lastfm_service_provider),
                                subtitle = endpointDescription,
                                value = providerName,
                                iconRes = VibraIcons.Radio,
                                onClick = viewModel::openServiceEditor,
                            )
                        }
                        row {
                            VibraSettingsRow(
                                title = stringResource(R.string.lastfm_api_credentials),
                                subtitle =
                                    if (model.apiKeyOverride.isBlank() && model.secretOverride.isBlank()) {
                                        stringResource(R.string.lastfm_api_credentials_default)
                                    } else {
                                        stringResource(R.string.lastfm_api_credentials_custom)
                                    },
                                iconRes = VibraIcons.ShieldOutline,
                                onClick = viewModel::openServiceEditor,
                            )
                        }
                    }
                }

                if (model.canLogin || model.isLoggedIn) {
                    item(key = "lastfm_account_section", contentType = "section") {
                        VibraSettingsSectionHeader(title = stringResource(R.string.account))
                        VibraSettingsCard(hasLeadingIcons = true) {
                            row {
                                VibraSettingsRow(
                                    title =
                                        if (model.isLoggedIn) {
                                            model.username
                                        } else {
                                            stringResource(R.string.not_logged_in)
                                        },
                                    value =
                                        if (model.isLoggedIn) {
                                            stringResource(R.string.action_logout)
                                        } else {
                                            stringResource(R.string.action_login)
                                        },
                                    iconRes = if (model.isLoggedIn) VibraIcons.UserPlus else VibraIcons.Login,
                                    enabled = model.isLoggedIn || model.canLogin,
                                    onClick = {
                                        if (model.isLoggedIn) {
                                            showLogoutConfirm = true
                                        } else {
                                            viewModel.openLoginDialog()
                                        }
                                    },
                                )
                            }
                        }
                    }
                }

                item(key = "lastfm_options_section", contentType = "section") {
                    VibraSettingsSectionHeader(title = stringResource(R.string.options))
                    VibraSettingsCard {
                        row {
                            VibraSettingsSwitchRow(
                                title = stringResource(R.string.enable_scrobbling),
                                checked = model.scrobblingEnabled,
                                onCheckedChange = viewModel::setScrobblingEnabled,
                                enabled = model.canEnableScrobbling,
                            )
                        }
                        row {
                            VibraSettingsSwitchRow(
                                title = stringResource(R.string.lastfm_now_playing),
                                checked = model.nowPlayingEnabled,
                                onCheckedChange = viewModel::setNowPlayingEnabled,
                                enabled = model.canEnableScrobbling && model.scrobblingEnabled,
                            )
                        }
                    }
                }

                item(key = "lastfm_timing_section", contentType = "section") {
                    VibraSettingsSectionHeader(title = stringResource(R.string.scrobbling_configuration))
                    VibraSettingsCard {
                        row {
                            VibraSettingsRow(
                                title = stringResource(R.string.scrobble_min_track_duration),
                                value = stringResource(R.string.duration_seconds_short, model.minTrackDurationSeconds),
                                onClick = { viewModel.openTimingEditor(LastFmTimingSetting.MIN_TRACK_DURATION) },
                            )
                        }
                        row {
                            VibraSettingsRow(
                                title = stringResource(R.string.scrobble_delay_percent),
                                value =
                                    stringResource(
                                        R.string.percent_format,
                                        (model.scrobbleDelayPercent * 100).roundToInt(),
                                    ),
                                onClick = { viewModel.openTimingEditor(LastFmTimingSetting.DELAY_PERCENT) },
                            )
                        }
                        row {
                            VibraSettingsRow(
                                title = stringResource(R.string.scrobble_delay_minutes),
                                value = stringResource(R.string.duration_seconds_short, model.scrobbleDelaySeconds),
                                onClick = { viewModel.openTimingEditor(LastFmTimingSetting.DELAY_SECONDS) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LastFmLoginDialog(
    model: LastFmSettingsUiModel,
    dialog: LastFmLoginDialogUiModel,
    onDismiss: () -> Unit,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onLogin: () -> Unit,
) {
    if (!dialog.visible) return

    VibraSettingsModalSheet(
        id = "lastfm_login_dialog",
        title = stringResource(R.string.login),
        onDismiss = { if (!dialog.isLoggingIn) onDismiss() },
        scrollable = false,
        footer = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                VibraDialogButton(
                    onClick = onDismiss,
                    enabled = !dialog.isLoggingIn,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.cancel))
                }
                VibraDialogButton(
                    primary = true,
                    onClick = onLogin,
                    enabled =
                        !dialog.isLoggingIn &&
                            model.canLogin &&
                            dialog.username.isNotBlank() &&
                            dialog.password.isNotBlank(),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.login))
                }
            }
        },
    ) {
        OutlinedTextField(
            value = dialog.username,
            onValueChange = onUsernameChange,
            label = { Text(stringResource(R.string.username)) },
            singleLine = true,
            enabled = !dialog.isLoggingIn,
            colors = vibraOutlinedTextFieldColors(),
            shape = VibraSettingsTokens.InnerButtonShape,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = dialog.password,
            onValueChange = onPasswordChange,
            label = { Text(stringResource(R.string.password)) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            enabled = !dialog.isLoggingIn,
            colors = vibraOutlinedTextFieldColors(),
            shape = VibraSettingsTokens.InnerButtonShape,
            modifier = Modifier.fillMaxWidth(),
        )

        dialog.errorMessageResId?.let { messageResId ->
            Text(
                text = stringResource(messageResId),
                color = VibraTheme.colors.danger,
                style = VibraSettingsTokens.RowSubtitleStyle,
            )
        }

        if (dialog.isLoggingIn) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                VibraLoadingIndicator(modifier = Modifier.size(22.dp))
                Text(
                    text = stringResource(R.string.logging_in),
                    style = VibraSettingsTokens.RowSubtitleStyle,
                    color = VibraTheme.colors.muted,
                )
            }
        }
    }
}

@Composable
private fun LastFmServiceEditorDialog(
    editor: LastFmServiceEditorUiModel,
    onDismiss: () -> Unit,
    onProviderChange: (LastFmProvider) -> Unit,
    onCustomEndpointChange: (String) -> Unit,
    onApiKeyOverrideChange: (String) -> Unit,
    onSecretOverrideChange: (String) -> Unit,
    onSave: () -> Unit,
) {
    if (!editor.visible) return

    VibraSettingsModalSheet(
        id = "lastfm_service_editor_dialog",
        title = stringResource(R.string.lastfm_service),
        onDismiss = { if (!editor.isSaving) onDismiss() },
        scrollable = true,
        footer = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                VibraDialogButton(
                    onClick = onDismiss,
                    enabled = !editor.isSaving,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
                VibraDialogButton(
                    primary = true,
                    onClick = onSave,
                    enabled = !editor.isSaving,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(android.R.string.ok))
                }
            }
        },
    ) {
        Text(
            text = stringResource(R.string.lastfm_service_provider),
            style = VibraSettingsTokens.SectionHeaderStyle,
            color = VibraTheme.colors.muted,
        )
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val providers = remember { LastFmProvider.entries.toList() }
            providers.forEach { provider ->
                VibraChip(
                    label = stringResource(provider.titleResId()),
                    selected = editor.provider == provider,
                    onClick = { if (!editor.isSaving) onProviderChange(provider) },
                )
            }
        }

        if (editor.showCustomEndpoint) {
            OutlinedTextField(
                value = editor.customEndpoint,
                onValueChange = onCustomEndpointChange,
                label = { Text(stringResource(R.string.lastfm_custom_endpoint)) },
                singleLine = true,
                isError = editor.errorMessageResId == R.string.lastfm_endpoint_invalid,
                enabled = !editor.isSaving,
                colors = vibraOutlinedTextFieldColors(),
                shape = VibraSettingsTokens.InnerButtonShape,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (editor.showApiCredentials) {
            OutlinedTextField(
                value = editor.apiKeyOverride,
                onValueChange = onApiKeyOverrideChange,
                label = { Text(stringResource(R.string.lastfm_api_key_override)) },
                singleLine = true,
                enabled = !editor.isSaving,
                colors = vibraOutlinedTextFieldColors(),
                shape = VibraSettingsTokens.InnerButtonShape,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = editor.secretOverride,
                onValueChange = onSecretOverrideChange,
                label = { Text(stringResource(R.string.lastfm_secret_override)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                enabled = !editor.isSaving,
                colors = vibraOutlinedTextFieldColors(),
                shape = VibraSettingsTokens.InnerButtonShape,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = stringResource(R.string.lastfm_api_credentials_hint),
                style = VibraSettingsTokens.FooterNoteStyle,
                color = VibraTheme.colors.muted,
            )
        }

        editor.errorMessageResId?.let { messageResId ->
            Text(
                text = stringResource(messageResId),
                color = VibraTheme.colors.danger,
                style = VibraSettingsTokens.RowSubtitleStyle,
            )
        }
    }
}

@Composable
private fun LastFmTimingEditorDialog(
    editor: LastFmTimingEditorUiModel,
    onDismiss: () -> Unit,
    onMinTrackDurationChange: (Int) -> Unit,
    onDelayPercentChange: (Float) -> Unit,
    onDelaySecondsChange: (Int) -> Unit,
    onSave: () -> Unit,
) {
    val setting = editor.setting ?: return

    VibraSettingsModalSheet(
        id = "lastfm_timing_editor_${setting.name}",
        title = stringResource(setting.titleResId()),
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
                    onClick = onSave,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(android.R.string.ok))
                }
            }
        },
    ) {
        VibraSettingsCard {
            row {
                when (setting) {
                    LastFmTimingSetting.MIN_TRACK_DURATION -> {
                        VibraSettingsSliderRow(
                            title = stringResource(R.string.scrobble_min_track_duration),
                            valueLabel = stringResource(R.string.duration_seconds_short, editor.minTrackDurationSeconds),
                            value = editor.minTrackDurationSeconds.toFloat(),
                            valueRange = 10f..60f,
                            onValueChange = { onMinTrackDurationChange(it.roundToInt()) },
                            minLabel = stringResource(R.string.duration_seconds_short, 10),
                            maxLabel = stringResource(R.string.duration_seconds_short, 60),
                        )
                    }

                    LastFmTimingSetting.DELAY_PERCENT -> {
                        val pct = (editor.scrobbleDelayPercent * 100f).roundToInt().coerceIn(30, 95)
                        VibraSettingsSliderRow(
                            title = stringResource(R.string.scrobble_delay_percent),
                            valueLabel = stringResource(R.string.percent_format, pct),
                            value = pct.toFloat(),
                            valueRange = 30f..95f,
                            onValueChange = { onDelayPercentChange(it / 100f) },
                            minLabel = stringResource(R.string.percent_format, 30),
                            maxLabel = stringResource(R.string.percent_format, 95),
                        )
                    }

                    LastFmTimingSetting.DELAY_SECONDS -> {
                        VibraSettingsSliderRow(
                            title = stringResource(R.string.scrobble_delay_minutes),
                            valueLabel = stringResource(R.string.duration_seconds_short, editor.scrobbleDelaySeconds),
                            value = editor.scrobbleDelaySeconds.toFloat(),
                            valueRange = 30f..360f,
                            onValueChange = { onDelaySecondsChange(it.roundToInt()) },
                            minLabel = stringResource(R.string.duration_seconds_short, 30),
                            maxLabel = stringResource(R.string.duration_seconds_short, 360),
                        )
                    }
                }
            }
        }
    }
}

@StringRes
private fun LastFmProvider.titleResId(): Int =
    when (this) {
        LastFmProvider.LASTFM -> R.string.lastfm_provider_lastfm
        LastFmProvider.LIBREFM -> R.string.lastfm_provider_librefm
        LastFmProvider.CUSTOM -> R.string.lastfm_provider_custom
    }

@StringRes
private fun LastFmTimingSetting.titleResId(): Int =
    when (this) {
        LastFmTimingSetting.MIN_TRACK_DURATION -> R.string.scrobble_min_track_duration
        LastFmTimingSetting.DELAY_PERCENT -> R.string.scrobble_delay_percent
        LastFmTimingSetting.DELAY_SECONDS -> R.string.scrobble_delay_minutes
    }
