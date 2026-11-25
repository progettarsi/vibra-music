/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.ui.menu.EqualizerDialog
import moe.rukamori.archivetune.ui.menu.TempoPitchDialog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.google.common.collect.ImmutableList
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.AudioNormalizationKey
import moe.rukamori.archivetune.constants.AudioQuality
import moe.rukamori.archivetune.constants.AudioQualityKey
import moe.rukamori.archivetune.constants.AutoStartOnBluetoothKey
import moe.rukamori.archivetune.constants.AutoDjEnabledKey
import moe.rukamori.archivetune.constants.CrossfadeDurationKey
import moe.rukamori.archivetune.constants.CrossfadeEnabledKey
import moe.rukamori.archivetune.constants.CrossfadeGaplessKey
import moe.rukamori.archivetune.constants.TransitionSectionsKey
import moe.rukamori.archivetune.constants.DeviceMutePlaybackRecoveryVolumeKey
import moe.rukamori.archivetune.constants.HISTORY_DURATION_DEFAULT
import moe.rukamori.archivetune.constants.HistoryDuration
import moe.rukamori.archivetune.constants.PauseOnDeviceMuteKey
import moe.rukamori.archivetune.constants.SeekExtraSeconds
import moe.rukamori.archivetune.constants.SkipSilenceKey
import moe.rukamori.archivetune.constants.StopMusicOnTaskClearKey
import moe.rukamori.archivetune.sponsorblock.DEFAULT_SPONSOR_BLOCK_API_URL
import moe.rukamori.archivetune.ui.component.CrossfadeSliderPreference
import moe.rukamori.archivetune.ui.component.EnumListPreference
import moe.rukamori.archivetune.ui.component.IconButton
import moe.rukamori.archivetune.ui.component.MultiSelectListPreference
import moe.rukamori.archivetune.ui.component.NumberPickerPreference
import moe.rukamori.archivetune.ui.component.PreferenceEntry
import moe.rukamori.archivetune.ui.component.PreferenceGroup
import moe.rukamori.archivetune.ui.component.PreferenceGroupScope
import moe.rukamori.archivetune.ui.component.SliderPreference
import moe.rukamori.archivetune.ui.component.SwitchPreference
import moe.rukamori.archivetune.ui.component.TextFieldDialog
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.utils.rememberEnumPreference
import moe.rukamori.archivetune.utils.rememberPreference
import moe.rukamori.archivetune.viewmodels.PlaybackPerformanceSettingsUiState
import moe.rukamori.archivetune.viewmodels.PlaybackPerformanceSettingsViewModel
import moe.rukamori.archivetune.viewmodels.SponsorBlockCategoryUiModel
import moe.rukamori.archivetune.viewmodels.SponsorBlockSettingsScreenState
import moe.rukamori.archivetune.viewmodels.SponsorBlockSettingsViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerSettings(navController: NavController, advanced: Boolean = false) {
    val playbackPerformanceSettingsViewModel: PlaybackPerformanceSettingsViewModel =
        hiltViewModel()
    val playbackPerformanceSettingsState by
        playbackPerformanceSettingsViewModel.uiState.collectAsStateWithLifecycle()
    val onLowDataModeChange =
        remember(playbackPerformanceSettingsViewModel) {
            playbackPerformanceSettingsViewModel::onLowDataModeChange
        }
    val onPreloadNextSongChange =
        remember(playbackPerformanceSettingsViewModel) {
            playbackPerformanceSettingsViewModel::onPreloadNextSongChange
        }
    val onPlaybackPerformanceRetry =
        remember(playbackPerformanceSettingsViewModel) {
            playbackPerformanceSettingsViewModel::retry
        }
    val sponsorBlockSettingsViewModel: SponsorBlockSettingsViewModel = hiltViewModel()
    val sponsorBlockSettingsState by
        sponsorBlockSettingsViewModel.uiState.collectAsStateWithLifecycle()
    val onSponsorBlockEnabledChange =
        remember(sponsorBlockSettingsViewModel) {
            sponsorBlockSettingsViewModel::onEnabledChange
        }
    val onSponsorBlockCategorySheetOpen =
        remember(sponsorBlockSettingsViewModel) {
            sponsorBlockSettingsViewModel::onCategorySheetOpen
        }
    val onSponsorBlockCategorySheetDismiss =
        remember(sponsorBlockSettingsViewModel) {
            sponsorBlockSettingsViewModel::onCategorySheetDismiss
        }
    val onSponsorBlockCategoryCheckedChange =
        remember(sponsorBlockSettingsViewModel) {
            sponsorBlockSettingsViewModel::onCategoryOptionCheckedChange
        }
    val onSponsorBlockCategorySelectionConfirm =
        remember(sponsorBlockSettingsViewModel) {
            sponsorBlockSettingsViewModel::onCategorySelectionConfirm
        }
    val onSponsorBlockApiUrlEditorOpen =
        remember(sponsorBlockSettingsViewModel) {
            sponsorBlockSettingsViewModel::onApiUrlEditorOpen
        }
    val onSponsorBlockApiUrlEditorDismiss =
        remember(sponsorBlockSettingsViewModel) {
            sponsorBlockSettingsViewModel::onApiUrlEditorDismiss
        }
    val onSponsorBlockApiUrlDraftChange =
        remember(sponsorBlockSettingsViewModel) {
            sponsorBlockSettingsViewModel::onApiUrlDraftChange
        }
    val onSponsorBlockApiUrlConfirm =
        remember(sponsorBlockSettingsViewModel) {
            sponsorBlockSettingsViewModel::onApiUrlConfirm
        }
    val onSponsorBlockRetry =
        remember(sponsorBlockSettingsViewModel) {
            sponsorBlockSettingsViewModel::retry
        }
    val (powerAuto, setPowerAuto) = rememberPreference(moe.rukamori.archivetune.constants.VibraPowerSaveAutoKey, false)
    val (powerThreshold, setPowerThreshold) = rememberPreference(moe.rukamori.archivetune.constants.VibraPowerSaveThresholdKey, 20)
    val (powerMode, setPowerMode) = rememberEnumPreference(moe.rukamori.archivetune.constants.VibraPowerSaveModeKey, app.vibra.power.PowerSaveMode.NORMAL)
    val (audioQuality, onAudioQualityChange) =
        rememberEnumPreference(
            AudioQualityKey,
            defaultValue = AudioQuality.AUTO,
        )

    val (skipSilence, onSkipSilenceChange) =
        rememberPreference(
            SkipSilenceKey,
            defaultValue = false,
        )
    val (audioNormalization, onAudioNormalizationChange) =
        rememberPreference(
            AudioNormalizationKey,
            defaultValue = true,
        )

    val (seekExtraSeconds, onSeekExtraSeconds) =
        rememberPreference(
            SeekExtraSeconds,
            defaultValue = false,
        )

    val (pauseOnDeviceMute, onPauseOnDeviceMuteChange) =
        rememberPreference(
            PauseOnDeviceMuteKey,
            defaultValue = false,
        )
    val (
        deviceMutePlaybackRecoveryVolume,
        onDeviceMutePlaybackRecoveryVolumeChange,
    ) =
        rememberPreference(
            DeviceMutePlaybackRecoveryVolumeKey,
            defaultValue = 0,
        )
    val (autoStartOnBluetooth, onAutoStartOnBluetoothChange) =
        rememberPreference(
            AutoStartOnBluetoothKey,
            defaultValue = false,
        )
    val (stopMusicOnTaskClear, onStopMusicOnTaskClearChange) =
        rememberPreference(
            StopMusicOnTaskClearKey,
            defaultValue = false,
        )
    val (historyDuration, onHistoryDurationChange) =
        rememberPreference(
            HistoryDuration,
            defaultValue = HISTORY_DURATION_DEFAULT,
        )

    val (crossfadeEnabled, onCrossfadeEnabledChange) =
        rememberPreference(
            CrossfadeEnabledKey,
            defaultValue = false,
        )
    val (crossfadeDurationSeconds, onCrossfadeDurationSecondsChange) =
        rememberPreference(
            CrossfadeDurationKey,
            defaultValue = 5f,
        )
    val (crossfadeGapless, onCrossfadeGaplessChange) =
        rememberPreference(
            CrossfadeGaplessKey,
            defaultValue = true,
        )
    val (autoDjEnabled, onAutoDjEnabledChange) =
        rememberPreference(
            AutoDjEnabledKey,
            defaultValue = false,
        )
    val (transitionSectionKeys, onTransitionSectionKeysChange) =
        rememberPreference(
            TransitionSectionsKey,
            defaultValue = app.vibra.dj.TransitionSectionPolicy.DEFAULT_ENABLED_KEYS,
        )
    var showTransitionSectionsSheet by rememberSaveable { mutableStateOf(false) }
    var draftTransitionSections by remember(transitionSectionKeys) {
        mutableStateOf(app.vibra.dj.TransitionSectionPolicy.fromPreferenceKeys(transitionSectionKeys))
    }

    SponsorBlockApiUrlDialog(
        state = sponsorBlockSettingsState,
        onValueChange = onSponsorBlockApiUrlDraftChange,
        onConfirm = onSponsorBlockApiUrlConfirm,
        onDismiss = onSponsorBlockApiUrlEditorDismiss,
    )

    val connection = LocalPlayerConnection.current
    val context = LocalContext.current
    var showEqualizer by rememberSaveable { mutableStateOf(false) }
    var showSpeed by rememberSaveable { mutableStateOf(false) }
    if (showSpeed) TempoPitchDialog(onDismiss = { showSpeed = false })
    if (showEqualizer) EqualizerDialog(onDismiss = { showEqualizer = false }, openSystemEqualizer = {
        val intent = android.content.Intent(android.media.audiofx.AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).apply {
            putExtra(android.media.audiofx.AudioEffect.EXTRA_AUDIO_SESSION, connection?.localPlayer?.audioSessionId ?: 0)
            putExtra(android.media.audiofx.AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
            putExtra(android.media.audiofx.AudioEffect.EXTRA_CONTENT_TYPE, android.media.audiofx.AudioEffect.CONTENT_TYPE_MUSIC)
        }
        if (intent.resolveActivity(context.packageManager) != null) context.startActivity(intent)
    })

    Scaffold(containerColor = androidx.compose.material3.MaterialTheme.colorScheme.background,
        topBar = {
            moe.rukamori.archivetune.ui.component.EnginePageTopBar(title = stringResource(if (advanced) R.string.settings_advanced else R.string.settings_playback_audio), navigationIcon = {
                    IconButton(
                        onClick = navController::navigateUp,
                        onLongClick = navController::backToMain,
                    ) {
                        Icon(
                            painterResource(R.drawable.arrow_back),
                            contentDescription = null,
                        )
                    }
                })
        },
    ) { innerPadding ->
        val topPadding = innerPadding.calculateTopPadding()

        Column(
            Modifier
                .padding(top = topPadding)
                .windowInsetsPadding(LocalPlayerAwareWindowInsets.current.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .verticalScroll(rememberScrollState())
                .padding(bottom = SettingsDimensions.ScreenBottomPadding),
        ) {
            if (!advanced) PreferenceGroup(title = stringResource(R.string.vibra_power_save)) {
                item {
                    SwitchPreference(title = { Text(stringResource(R.string.vibra_power_save_auto)) },
                        checked = powerAuto, onCheckedChange = setPowerAuto)
                }
                item {
                    moe.rukamori.archivetune.ui.component.ListPreference(
                        title = { Text(stringResource(R.string.vibra_power_save_threshold)) },
                        selectedValue = powerThreshold, values = listOf(10, 15, 20, 30, 50),
                        valueText = { stringResource(R.string.vibra_power_save_below, it) },
                        onValueSelected = setPowerThreshold, isEnabled = powerAuto,
                    )
                }
                item {
                    moe.rukamori.archivetune.ui.component.ListPreference(
                        title = { Text(stringResource(R.string.vibra_power_save_mode)) },
                        selectedValue = powerMode, values = app.vibra.power.PowerSaveMode.entries.toList(),
                        valueText = { stringResource(if (it == app.vibra.power.PowerSaveMode.NORMAL) R.string.vibra_power_save_normal else R.string.vibra_power_save_max) },
                        valueDescription = { stringResource(if (it == app.vibra.power.PowerSaveMode.NORMAL) R.string.vibra_power_save_normal_description else R.string.vibra_power_save_max_description) },
                        onValueSelected = setPowerMode, isEnabled = powerAuto,
                    )
                }
            }
            PreferenceGroup(title = stringResource(R.string.player)) {
                item(visible = !advanced) {
                    PreferenceEntry(title = { Text(stringResource(R.string.equalizer)) },
                        onClick = { showEqualizer = true })
                }
                item(visible = !advanced) {
                    PreferenceEntry(title = { Text(stringResource(R.string.settings_playback_speed)) },
                        isEnabled = connection != null, onClick = { showSpeed = true })
                }

                item(visible = !advanced) {
                    EnumListPreference(
                        title = { Text(stringResource(R.string.audio_quality)) },
                        icon = { Icon(painterResource(R.drawable.graphic_eq), null) },
                        selectedValue = audioQuality,
                        onValueSelected = onAudioQualityChange,
                        valueText = {
                            when (it) {
                                AudioQuality.HIGHEST -> stringResource(R.string.audio_quality_max)
                                AudioQuality.HIGH -> stringResource(R.string.audio_quality_high)
                                AudioQuality.AUTO -> stringResource(R.string.audio_quality_auto)
                                AudioQuality.LOW -> stringResource(R.string.audio_quality_low)
                            }
                        },
                    )
                }

                if (advanced) {
                playbackPerformancePreferences(
                    state = playbackPerformanceSettingsState,
                    onLowDataModeChange = onLowDataModeChange,
                    onPreloadNextSongChange = onPreloadNextSongChange,
                    onRetry = onPlaybackPerformanceRetry,
                )
                }

                item(visible = advanced) {
                    SliderPreference(
                        title = { Text(stringResource(R.string.history_duration)) },
                        icon = { Icon(painterResource(R.drawable.history), null) },
                        value = historyDuration,
                        onValueChange = onHistoryDurationChange,
                    )
                }

                item(visible = !advanced) {
                    SwitchPreference(
                        title = { Text(stringResource(R.string.vibra_auto_dj_title)) },
                        description = stringResource(R.string.vibra_auto_dj_description),
                        icon = { Icon(painterResource(R.drawable.equalizer), null) },
                        checked = autoDjEnabled,
                        onCheckedChange = { enabled ->
                            onAutoDjEnabledChange(enabled)
                            if (enabled && crossfadeEnabled) {
                                onCrossfadeEnabledChange(false)
                            }
                        },
                    )
                }

                item(visible = !advanced) {
                    SwitchPreference(
                        title = { Text(stringResource(R.string.audio_crossfade_title)) },
                        description = stringResource(R.string.audio_crossfade_description),
                        icon = { Icon(painterResource(R.drawable.animation), null) },
                        checked = crossfadeEnabled,
                        onCheckedChange = { enabled ->
                            onCrossfadeEnabledChange(enabled)
                            if (enabled && autoDjEnabled) {
                                onAutoDjEnabledChange(false)
                            }
                        },
                    )
                }

                item(visible = !advanced) {
                    CrossfadeSliderPreference(
                        valueSeconds = crossfadeDurationSeconds,
                        onValueChange = onCrossfadeDurationSecondsChange,
                        isEnabled = crossfadeEnabled && !autoDjEnabled,
                    )
                }

                item(visible = !advanced) {
                    val selectedSections =
                        remember(transitionSectionKeys) {
                            app.vibra.dj.TransitionSectionPolicy.fromPreferenceKeys(transitionSectionKeys)
                        }
                    val allSections =
                        remember {
                            ImmutableList.copyOf(app.vibra.dj.TransitionSection.entries)
                        }
                    val draftList =
                        remember(draftTransitionSections) {
                            ImmutableList.copyOf(draftTransitionSections)
                        }
                    MultiSelectListPreference(
                        title = { Text(stringResource(R.string.vibra_transition_sections_title)) },
                        description = stringResource(R.string.vibra_transition_sections_description),
                        icon = { Icon(painterResource(R.drawable.queue_music), null) },
                        values = allSections,
                        checkedValues = draftList,
                        selectionText =
                            androidx.compose.ui.res.pluralStringResource(
                                R.plurals.n_selected,
                                selectedSections.size,
                                selectedSections.size,
                            ),
                        valueText = { section ->
                            when (section) {
                                app.vibra.dj.TransitionSection.ALBUMS ->
                                    stringResource(R.string.vibra_transition_section_albums)
                                app.vibra.dj.TransitionSection.PLAYLISTS ->
                                    stringResource(R.string.vibra_transition_section_playlists)
                                app.vibra.dj.TransitionSection.RADIO_AND_FOR_YOU ->
                                    stringResource(R.string.vibra_transition_section_radio)
                                app.vibra.dj.TransitionSection.QUEUE_AND_SINGLES ->
                                    stringResource(R.string.vibra_transition_section_queue)
                            }
                        },
                        isBottomSheetVisible = showTransitionSectionsSheet,
                        onOpen = {
                            draftTransitionSections = selectedSections
                            showTransitionSectionsSheet = true
                        },
                        onDismiss = { showTransitionSectionsSheet = false },
                        onValueCheckedChange = { section, checked ->
                            draftTransitionSections =
                                if (checked) draftTransitionSections + section else draftTransitionSections - section
                        },
                        onConfirm = {
                            onTransitionSectionKeysChange(
                                app.vibra.dj.TransitionSectionPolicy.toPreferenceKeys(draftTransitionSections),
                            )
                            showTransitionSectionsSheet = false
                        },
                        isEnabled = crossfadeEnabled || autoDjEnabled,
                    )
                }

                item(visible = !advanced) {
                    SwitchPreference(
                        title = { Text(stringResource(R.string.crossfade_gapless_title)) },
                        description = stringResource(R.string.crossfade_gapless_description),
                        icon = { Icon(painterResource(R.drawable.fast_forward), null) },
                        checked = crossfadeGapless,
                        onCheckedChange = onCrossfadeGaplessChange,
                        isEnabled = crossfadeEnabled || autoDjEnabled,
                    )
                }

                item(visible = !advanced) {
                    SwitchPreference(
                        title = { Text(stringResource(R.string.skip_silence)) },
                        icon = { Icon(painterResource(R.drawable.fast_forward), null) },
                        checked = skipSilence,
                        onCheckedChange = onSkipSilenceChange,
                    )
                }

                item(visible = !advanced) {
                    SwitchPreference(
                        title = { Text(stringResource(R.string.audio_normalization)) },
                        icon = { Icon(painterResource(R.drawable.volume_up), null) },
                        checked = audioNormalization,
                        onCheckedChange = onAudioNormalizationChange,
                    )
                }

                item(visible = advanced) {
                    SwitchPreference(
                        title = { Text(stringResource(R.string.seek_seconds_addup)) },
                        description = stringResource(R.string.seek_seconds_addup_description),
                        icon = { Icon(painterResource(R.drawable.arrow_forward), null) },
                        checked = seekExtraSeconds,
                        onCheckedChange = onSeekExtraSeconds,
                    )
                }

                item(visible = advanced) {
                    SwitchPreference(
                        title = { Text(stringResource(R.string.pause_on_device_mute)) },
                        description = stringResource(R.string.pause_on_device_mute_desc),
                        icon = { Icon(painterResource(R.drawable.volume_off), null) },
                        checked = pauseOnDeviceMute,
                        onCheckedChange = onPauseOnDeviceMuteChange,
                    )
                }

                item(visible = advanced && pauseOnDeviceMute) {
                    val context = LocalContext.current
                    val disabledLabel = stringResource(R.string.device_mute_recovery_volume_disabled)
                    val recoveryVolumeText =
                        remember(context, disabledLabel) {
                            { value: Int ->
                                if (value == 0) {
                                    disabledLabel
                                } else {
                                    context.getString(R.string.percentage_format, value)
                                }
                            }
                        }
                    NumberPickerPreference(
                        title = { Text(stringResource(R.string.device_mute_recovery_volume)) },
                        icon = { Icon(painterResource(R.drawable.volume_up), null) },
                        value = deviceMutePlaybackRecoveryVolume,
                        onValueChange = onDeviceMutePlaybackRecoveryVolumeChange,
                        minValue = 0,
                        maxValue = 100,
                        valueText = recoveryVolumeText,
                        isEnabled = pauseOnDeviceMute,
                    )
                }

                item(visible = advanced) {
                    SwitchPreference(
                        title = { Text(stringResource(R.string.auto_start_on_bluetooth)) },
                        description = stringResource(R.string.auto_start_on_bluetooth_desc),
                        icon = { Icon(painterResource(R.drawable.bluetooth), null) },
                        checked = autoStartOnBluetooth,
                        onCheckedChange = onAutoStartOnBluetoothChange,
                    )
                }
            }

            if (advanced) {
            PreferenceGroup(title = stringResource(R.string.sponsor_block_group)) {
                sponsorBlockPreferences(
                    state = sponsorBlockSettingsState,
                    onEnabledChange = onSponsorBlockEnabledChange,
                    onCategorySheetOpen = onSponsorBlockCategorySheetOpen,
                    onCategorySheetDismiss = onSponsorBlockCategorySheetDismiss,
                    onCategoryCheckedChange = onSponsorBlockCategoryCheckedChange,
                    onCategorySelectionConfirm = onSponsorBlockCategorySelectionConfirm,
                    onApiUrlEditorOpen = onSponsorBlockApiUrlEditorOpen,
                    onRetry = onSponsorBlockRetry,
                )
            }
            }

            if (advanced) {
            PreferenceGroup(title = stringResource(R.string.misc)) {
                item {
                    SwitchPreference(
                        title = { Text(stringResource(R.string.stop_music_on_task_clear)) },
                        icon = { Icon(painterResource(R.drawable.clear_all), null) },
                        checked = stopMusicOnTaskClear,
                        onCheckedChange = onStopMusicOnTaskClearChange,
                    )
                }

            }
            }
        }
    }
}

@Composable
private fun SponsorBlockApiUrlDialog(
    state: SponsorBlockSettingsScreenState,
    onValueChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val data = (state as? SponsorBlockSettingsScreenState.Success)?.data ?: return
    if (!data.isApiUrlEditorVisible) return
    val isInputValid =
        remember(data.isApiUrlDraftValid) {
            { _: String -> data.isApiUrlDraftValid }
        }
    val confirmValue =
        remember(onConfirm) {
            { _: String -> onConfirm() }
        }

    TextFieldDialog(
        title = { Text(stringResource(R.string.sponsor_block_api_url)) },
        textFieldValue = data.apiUrlDraft,
        onTextFieldValueChange = onValueChange,
        keyboardOptions =
            KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Done,
            ),
        isInputValid = isInputValid,
        dismissOnDone = false,
        onDone = confirmValue,
        onDismiss = onDismiss,
    )
}

private fun PreferenceGroupScope.sponsorBlockPreferences(
    state: SponsorBlockSettingsScreenState,
    onEnabledChange: (Boolean) -> Unit,
    onCategorySheetOpen: () -> Unit,
    onCategorySheetDismiss: () -> Unit,
    onCategoryCheckedChange: (SponsorBlockCategoryUiModel, Boolean) -> Unit,
    onCategorySelectionConfirm: () -> Unit,
    onApiUrlEditorOpen: () -> Unit,
    onRetry: () -> Unit,
) {
    val data = (state as? SponsorBlockSettingsScreenState.Success)?.data
    val controlsEnabled = data != null
    val configurationEnabled = controlsEnabled && data?.enabled == true
    val categoryOptions = data?.categoryOptions ?: EMPTY_SPONSOR_BLOCK_CATEGORY_OPTIONS
    val draftCategoryOptions = data?.draftCategoryOptions ?: EMPTY_SPONSOR_BLOCK_CATEGORY_OPTIONS

    item {
        SwitchPreference(
            title = { Text(stringResource(R.string.sponsor_block_use)) },
            icon = { Icon(painterResource(R.drawable.block), null) },
            checked = data?.enabled ?: false,
            onCheckedChange = onEnabledChange,
            isEnabled = controlsEnabled,
        )
    }

    item {
        val selectedCount = data?.selectedCategoryOptions?.size ?: 0
        MultiSelectListPreference(
            title = { Text(stringResource(R.string.sponsor_block_categories)) },
            description = stringResource(R.string.sponsor_block_categories_desc),
            icon = { Icon(painterResource(R.drawable.fast_forward), null) },
            values = categoryOptions,
            checkedValues = draftCategoryOptions,
            selectionText =
                androidx.compose.ui.res.pluralStringResource(
                    R.plurals.n_selected,
                    selectedCount,
                    selectedCount,
                ),
            valueText = { option -> stringResource(option.labelRes) },
            isBottomSheetVisible = data?.isCategorySheetVisible == true,
            onOpen = onCategorySheetOpen,
            onDismiss = onCategorySheetDismiss,
            onValueCheckedChange = onCategoryCheckedChange,
            onConfirm = onCategorySelectionConfirm,
            isEnabled = configurationEnabled,
        )
    }

    item {
        PreferenceEntry(
            title = { Text(stringResource(R.string.sponsor_block_api_url)) },
            description = data?.apiUrl ?: DEFAULT_SPONSOR_BLOCK_API_URL,
            icon = { Icon(painterResource(R.drawable.link), null) },
            onClick = onApiUrlEditorOpen,
            isEnabled = configurationEnabled,
        )
    }

    if (state is SponsorBlockSettingsScreenState.Error) {
        item {
            PreferenceEntry(
                title = { Text(stringResource(R.string.retry)) },
                description = stringResource(state.messageRes),
                onClick = onRetry,
            )
        }
    }
}

private val EMPTY_SPONSOR_BLOCK_CATEGORY_OPTIONS: ImmutableList<SponsorBlockCategoryUiModel> =
    ImmutableList.of()

private fun PreferenceGroupScope.playbackPerformancePreferences(
    state: PlaybackPerformanceSettingsUiState,
    onLowDataModeChange: (Boolean) -> Unit,
    onPreloadNextSongChange: (Boolean) -> Unit,
    onRetry: () -> Unit,
) {
    val data = (state as? PlaybackPerformanceSettingsUiState.Success)?.data

    val lowDataModeEnabled = data?.lowDataModeEnabled ?: false
    val preloadNextSongEnabled = data?.preloadNextSongEnabled ?: false
    val lowDataModeControlEnabled =
        when (state) {
            PlaybackPerformanceSettingsUiState.Loading,
            is PlaybackPerformanceSettingsUiState.Error -> false
            PlaybackPerformanceSettingsUiState.Empty,
            is PlaybackPerformanceSettingsUiState.Success -> true
        }
    val preloadNextSongControlEnabled =
        lowDataModeControlEnabled && (data?.preloadNextSongAvailable ?: true)

    item {
        SwitchPreference(
            title = { Text(stringResource(R.string.low_data_mode_title)) },
            description = stringResource(R.string.low_data_mode_description),
            icon = { Icon(painterResource(R.drawable.android_cell), null) },
            checked = lowDataModeEnabled,
            onCheckedChange = onLowDataModeChange,
            isEnabled = lowDataModeControlEnabled,
        )
    }

    item {
        SwitchPreference(
            title = { Text(stringResource(R.string.preload_next_song_title)) },
            description = stringResource(R.string.preload_next_song_warning),
            icon = { Icon(painterResource(R.drawable.error), null) },
            checked = preloadNextSongEnabled,
            onCheckedChange = onPreloadNextSongChange,
            isEnabled = preloadNextSongControlEnabled,
        )
    }

    if (state is PlaybackPerformanceSettingsUiState.Error) {
        item {
            PreferenceEntry(
                title = { Text(stringResource(R.string.retry)) },
                description = stringResource(R.string.error_unknown),
                onClick = onRetry,
            )
        }
    }
}
