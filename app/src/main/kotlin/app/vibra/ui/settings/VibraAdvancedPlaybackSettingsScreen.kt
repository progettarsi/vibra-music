/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.ui.components.VibraDialogButton
import app.vibra.ui.components.vibraOutlinedTextFieldColors
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraTheme
import com.google.common.collect.ImmutableList
import kotlin.math.roundToInt
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.HISTORY_DURATION_DEFAULT
import moe.rukamori.archivetune.constants.HistoryDuration
import moe.rukamori.archivetune.constants.PlayVideoAsOfficialAudioKey
import moe.rukamori.archivetune.constants.SeekExtraSeconds
import moe.rukamori.archivetune.sponsorblock.DEFAULT_SPONSOR_BLOCK_API_URL
import moe.rukamori.archivetune.utils.rememberPreference
import moe.rukamori.archivetune.viewmodels.SponsorBlockCategoryUiModel
import moe.rukamori.archivetune.viewmodels.SponsorBlockSettingsScreenState
import moe.rukamori.archivetune.viewmodels.SponsorBlockSettingsViewModel

/**
 * Advanced playback & SponsorBlock settings (`settings/advanced/playback`).
 * Deduplicated against [VibraPlaybackSettingsScreen] and [VibraStreamingQualityScreen].
 */
@Composable
fun VibraAdvancedPlaybackSettingsScreen(
    navController: NavController,
    sponsorBlockViewModel: SponsorBlockSettingsViewModel = hiltViewModel(),
) {
    val sponsorBlockState by sponsorBlockViewModel.uiState.collectAsStateWithLifecycle()

    val (historyDuration, onHistoryDurationChange) =
        rememberPreference(
            HistoryDuration,
            defaultValue = HISTORY_DURATION_DEFAULT,
        )
    val (seekExtraSeconds, onSeekExtraSeconds) =
        rememberPreference(
            SeekExtraSeconds,
            defaultValue = false,
        )
    val (playVideoAsOfficialAudio, onPlayVideoAsOfficialAudio) =
        rememberPreference(
            PlayVideoAsOfficialAudioKey,
            defaultValue = false,
        )

    val sbData = (sponsorBlockState as? SponsorBlockSettingsScreenState.Success)?.data
    val sbControlsEnabled = sbData != null
    val sbConfigEnabled = sbControlsEnabled && sbData?.enabled == true
    val sbCategories = sbData?.categoryOptions ?: EMPTY_SPONSOR_BLOCK_CATEGORY_OPTIONS
    val sbDraftCategories = sbData?.draftCategoryOptions ?: EMPTY_SPONSOR_BLOCK_CATEGORY_OPTIONS

    if (sbData?.isCategorySheetVisible == true) {
        VibraSettingsModalSheet(
            id = "sponsorblock_categories_sheet",
            title = stringResource(R.string.sponsor_block_categories),
            subtitle = stringResource(R.string.sponsor_block_categories_desc),
            onDismiss = sponsorBlockViewModel::onCategorySheetDismiss,
            scrollable = true,
            footer = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    VibraDialogButton(
                        onClick = sponsorBlockViewModel::onCategorySheetDismiss,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(android.R.string.cancel))
                    }
                    VibraDialogButton(
                        primary = true,
                        onClick = sponsorBlockViewModel::onCategorySelectionConfirm,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(android.R.string.ok))
                    }
                }
            },
        ) {
            VibraSettingsCard {
                sbCategories.forEach { option ->
                    val checked = option in sbDraftCategories
                    row {
                        VibraSettingsSwitchRow(
                            title = stringResource(option.labelRes),
                            checked = checked,
                            onCheckedChange = { isChecked ->
                                sponsorBlockViewModel.onCategoryOptionCheckedChange(option, isChecked)
                            },
                        )
                    }
                }
            }
        }
    }

    if (sbData?.isApiUrlEditorVisible == true) {
        VibraSettingsModalSheet(
            id = "sponsorblock_api_url_dialog",
            title = stringResource(R.string.sponsor_block_api_url),
            onDismiss = sponsorBlockViewModel::onApiUrlEditorDismiss,
            scrollable = false,
            footer = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    VibraDialogButton(
                        onClick = sponsorBlockViewModel::onApiUrlEditorDismiss,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(android.R.string.cancel))
                    }
                    VibraDialogButton(
                        primary = true,
                        enabled = sbData.isApiUrlDraftValid,
                        onClick = sponsorBlockViewModel::onApiUrlConfirm,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(android.R.string.ok))
                    }
                }
            },
        ) {
            OutlinedTextField(
                value = sbData.apiUrlDraft,
                onValueChange = sponsorBlockViewModel::onApiUrlDraftChange,
                singleLine = true,
                keyboardOptions =
                    androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done,
                    ),
                colors = vibraOutlinedTextFieldColors(),
                shape = VibraSettingsTokens.InnerButtonShape,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    VibraSettingsScaffold(
        title = stringResource(R.string.settings_playback_audio),
        onBack = navController::navigateUp,
    ) {
        item(key = "advanced_playback_section", contentType = "section") {
            VibraSettingsSectionHeader(
                title = stringResource(R.string.player),
                topPadding = 2.dp,
            )
            VibraSettingsCard {
                row {
                    val secs = historyDuration.coerceIn(0, 60)
                    VibraSettingsSliderRow(
                        title = stringResource(R.string.history_duration),
                        valueLabel = stringResource(R.string.vibra_settings_seconds_short, secs),
                        value = secs.toFloat(),
                        valueRange = 0f..60f,
                        onValueChange = { onHistoryDurationChange(it.roundToInt()) },
                        minLabel = stringResource(R.string.vibra_settings_seconds_short, 0),
                        maxLabel = stringResource(R.string.vibra_settings_seconds_short, 60),
                    )
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.seek_seconds_addup),
                        subtitle = stringResource(R.string.seek_seconds_addup_description),
                        checked = seekExtraSeconds,
                        onCheckedChange = onSeekExtraSeconds,
                    )
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.vibra_play_video_as_official_audio),
                        subtitle = stringResource(R.string.vibra_play_video_as_official_audio_desc),
                        checked = playVideoAsOfficialAudio,
                        onCheckedChange = onPlayVideoAsOfficialAudio,
                    )
                }
            }
        }

        item(key = "sponsorblock_section", contentType = "section") {
            VibraSettingsSectionHeader(title = stringResource(R.string.sponsor_block_group))
            VibraSettingsCard(hasLeadingIcons = true) {
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.sponsor_block_use),
                        iconRes = VibraIcons.ShieldOutline,
                        checked = sbData?.enabled ?: false,
                        onCheckedChange = sponsorBlockViewModel::onEnabledChange,
                        enabled = sbControlsEnabled,
                    )
                }
                row {
                    val selectedCount = sbData?.selectedCategoryOptions?.size ?: 0
                    VibraSettingsRow(
                        title = stringResource(R.string.sponsor_block_categories),
                        subtitle = stringResource(R.string.sponsor_block_categories_desc),
                        value = pluralStringResource(R.plurals.n_selected, selectedCount, selectedCount),
                        iconRes = VibraIcons.List,
                        enabled = sbConfigEnabled,
                        onClick = sponsorBlockViewModel::onCategorySheetOpen,
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.sponsor_block_api_url),
                        subtitle = sbData?.apiUrl ?: DEFAULT_SPONSOR_BLOCK_API_URL,
                        iconRes = VibraIcons.Radio,
                        enabled = sbConfigEnabled,
                        onClick = sponsorBlockViewModel::onApiUrlEditorOpen,
                    )
                }
                row(visible = sponsorBlockState is SponsorBlockSettingsScreenState.Error) {
                    val err = sponsorBlockState as? SponsorBlockSettingsScreenState.Error
                    if (err != null) {
                        VibraSettingsRow(
                            title = stringResource(R.string.retry),
                            subtitle = stringResource(err.messageRes),
                            iconRes = VibraIcons.DangerTriangle,
                            titleColor = VibraTheme.colors.danger,
                            onClick = sponsorBlockViewModel::retry,
                        )
                    }
                }
            }
        }
    }
}

private val EMPTY_SPONSOR_BLOCK_CATEGORY_OPTIONS: ImmutableList<SponsorBlockCategoryUiModel> =
    ImmutableList.of()
