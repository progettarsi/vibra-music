/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.dj.AutoDjStyle
import app.vibra.dj.TransitionSection
import app.vibra.dj.TransitionSectionPolicy
import app.vibra.playback.AudioMicroFadeController
import app.vibra.ui.components.VibraDialogButton
import app.vibra.ui.motion.LiquidSpeed
import app.vibra.ui.motion.effects
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.motion.spatial
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.AudioNormalizationKey
import moe.rukamori.archivetune.constants.AudioQuality
import moe.rukamori.archivetune.constants.AudioQualityKey
import moe.rukamori.archivetune.constants.AutoDjEnabledKey
import moe.rukamori.archivetune.constants.AutoDjStyleKey
import moe.rukamori.archivetune.constants.AutoLoadMoreKey
import moe.rukamori.archivetune.constants.AutoStartOnBluetoothKey
import moe.rukamori.archivetune.constants.CrossfadeDurationKey
import moe.rukamori.archivetune.constants.CrossfadeEnabledKey
import moe.rukamori.archivetune.constants.CrossfadeGaplessKey
import moe.rukamori.archivetune.constants.DeviceMutePlaybackRecoveryVolumeKey
import moe.rukamori.archivetune.constants.PauseOnDeviceMuteKey
import moe.rukamori.archivetune.constants.PlaybackFadeDurationKey
import moe.rukamori.archivetune.constants.PlaybackFadeEnabledKey
import moe.rukamori.archivetune.constants.PreferLocalFilesForPlaybackKey
import moe.rukamori.archivetune.constants.SkipSilenceKey
import moe.rukamori.archivetune.constants.StopMusicOnTaskClearKey
import moe.rukamori.archivetune.constants.TransitionSectionsKey
import moe.rukamori.archivetune.ui.menu.EqualizerDialog
import moe.rukamori.archivetune.ui.menu.TempoPitchDialog
import moe.rukamori.archivetune.utils.rememberEnumPreference
import moe.rukamori.archivetune.utils.rememberPreference
import moe.rukamori.archivetune.viewmodels.PlaybackPerformanceSettingsUiState
import moe.rukamori.archivetune.viewmodels.PlaybackPerformanceSettingsViewModel

/**
 * Playback & transitions settings screen (Figma `02 · Settings / Playback`, Node 59222:5298).
 * Preserves Auto DJ <-> Crossfade mutual exclusion, TransitionSectionsKey, and RecoveryVolumeKey.
 */
@Composable
fun VibraPlaybackSettingsScreen(
    navController: NavController,
    playbackPerformanceViewModel: PlaybackPerformanceSettingsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val playerConnection = LocalPlayerConnection.current
    val perfState by playbackPerformanceViewModel.uiState.collectAsStateWithLifecycle()
    val lowDataMode = (perfState as? PlaybackPerformanceSettingsUiState.Success)?.data?.lowDataModeEnabled ?: false

    val (audioQuality) = rememberEnumPreference(AudioQualityKey, AudioQuality.AUTO)
    val (preferLocalFiles, setPreferLocalFiles) = rememberPreference(PreferLocalFilesForPlaybackKey, false)
    val (autoDjEnabled, setAutoDjEnabled) = rememberPreference(AutoDjEnabledKey, false)
    val (autoDjStyleKey, setAutoDjStyleKey) = rememberPreference(AutoDjStyleKey, AutoDjStyle.DEFAULT.key)
    val autoDjStyle = remember(autoDjStyleKey) { AutoDjStyle.fromPreferenceKey(autoDjStyleKey) }
    val (crossfadeEnabled, setCrossfadeEnabled) = rememberPreference(CrossfadeEnabledKey, false)
    val (crossfadeDuration, setCrossfadeDuration) = rememberPreference(CrossfadeDurationKey, 6f)
    val (crossfadeGapless, setCrossfadeGapless) = rememberPreference(CrossfadeGaplessKey, true)
    val (playbackFadeEnabled, setPlaybackFadeEnabled) = rememberPreference(PlaybackFadeEnabledKey, true)
    val (playbackFadeDuration, setPlaybackFadeDuration) =
        rememberPreference(PlaybackFadeDurationKey, AudioMicroFadeController.PLAYBACK_FADE_DEFAULT_SECONDS)
    val (transitionSectionKeys, setTransitionSectionKeys) =
        rememberPreference(TransitionSectionsKey, TransitionSectionPolicy.DEFAULT_ENABLED_KEYS)

    val (audioNormalization, setAudioNormalization) = rememberPreference(AudioNormalizationKey, true)
    val (skipSilence, setSkipSilence) = rememberPreference(SkipSilenceKey, false)
    val (autoLoadMore, setAutoLoadMore) = rememberPreference(AutoLoadMoreKey, true)
    val (autoStartBluetooth, setAutoStartBluetooth) = rememberPreference(AutoStartOnBluetoothKey, false)
    val (pauseOnMute, setPauseOnMute) = rememberPreference(PauseOnDeviceMuteKey, false)
    val (recoveryVolume, setRecoveryVolume) = rememberPreference(DeviceMutePlaybackRecoveryVolumeKey, 0)
    val (stopOnClear, setStopOnClear) = rememberPreference(StopMusicOnTaskClearKey, false)

    var showEqualizerDialog by rememberSaveable { mutableStateOf(false) }
    var showTempoDialog by rememberSaveable { mutableStateOf(false) }
    var showSectionsDialog by rememberSaveable { mutableStateOf(false) }

    val reducedMotion = rememberReducedMotion()
    val motionScheme = MaterialTheme.motionScheme
    val styleEnterTransition =
        remember(reducedMotion, motionScheme) {
            if (reducedMotion) {
                EnterTransition.None
            } else {
                expandVertically(
                    animationSpec = motionScheme.spatial(LiquidSpeed.Default),
                    expandFrom = Alignment.Top,
                ) + fadeIn(animationSpec = motionScheme.effects(LiquidSpeed.Fast))
            }
        }
    val styleExitTransition =
        remember(reducedMotion, motionScheme) {
            if (reducedMotion) {
                ExitTransition.None
            } else {
                shrinkVertically(
                    animationSpec = motionScheme.effects(LiquidSpeed.Default),
                    shrinkTowards = Alignment.Top,
                ) + fadeOut(animationSpec = motionScheme.effects(LiquidSpeed.Fast))
            }
        }
    val smoothLabel = stringResource(R.string.vibra_auto_dj_style_smooth_title)
    val dynamicLabel = stringResource(R.string.vibra_auto_dj_style_dynamic_title)
    val impactLabel = stringResource(R.string.vibra_auto_dj_style_impact_title)
    val autoDjStyleOptions =
        remember(smoothLabel, dynamicLabel, impactLabel) {
            listOf(
                AutoDjStyle.SMOOTH to smoothLabel,
                AutoDjStyle.DYNAMIC to dynamicLabel,
                AutoDjStyle.IMPACT to impactLabel,
            )
        }
    val autoDjStyleDescription =
        when (autoDjStyle) {
            AutoDjStyle.SMOOTH -> stringResource(R.string.vibra_auto_dj_style_smooth_desc)
            AutoDjStyle.DYNAMIC -> stringResource(R.string.vibra_auto_dj_style_dynamic_desc)
            AutoDjStyle.IMPACT -> stringResource(R.string.vibra_auto_dj_style_impact_desc)
        }

    val selectedSections = remember(transitionSectionKeys) {
        TransitionSectionPolicy.fromPreferenceKeys(transitionSectionKeys)
    }

    if (showEqualizerDialog) {
        val openSystemEq =
            moe.rukamori.archivetune.ui.menu.rememberSystemEqualizerAction(
                playerConnection?.localPlayer?.audioSessionId ?: 0,
            )
        EqualizerDialog(
            onDismiss = { showEqualizerDialog = false },
            openSystemEqualizer = openSystemEq,
        )
    }
    if (showTempoDialog && playerConnection != null) {
        TempoPitchDialog(onDismiss = { showTempoDialog = false })
    }
    if (showSectionsDialog) {
        TransitionSectionsDialog(
            selected = selectedSections,
            onSave = { next ->
                setTransitionSectionKeys(TransitionSectionPolicy.toPreferenceKeys(next))
                showSectionsDialog = false
            },
            onDismiss = { showSectionsDialog = false },
        )
    }

    val qualityValue =
        when (audioQuality) {
            AudioQuality.AUTO -> stringResource(R.string.vibra_quality_automatic)
            AudioQuality.LOW -> stringResource(R.string.vibra_quality_low)
            AudioQuality.HIGH -> stringResource(R.string.vibra_quality_high)
            AudioQuality.HIGHEST -> stringResource(R.string.vibra_quality_highest)
        }

    VibraSettingsScaffold(
        title = stringResource(R.string.vibra_settings_group_playback),
        onBack = { navController.navigateUp() },
    ) {
        item(key = "quality_section", contentType = "section") {
            VibraSettingsSectionHeader(
                title = stringResource(R.string.vibra_settings_section_quality),
                topPadding = 2.dp,
            )
            VibraSettingsCard {
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.vibra_settings_streaming_quality),
                        value = qualityValue,
                        onClick = { navController.navigate("settings/streaming_quality") },
                    )
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.low_data_mode_title),
                        subtitle = stringResource(R.string.low_data_mode_description),
                        checked = lowDataMode,
                        onCheckedChange = playbackPerformanceViewModel::onLowDataModeChange,
                    )
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.vibra_settings_prefer_local_files_title),
                        subtitle = stringResource(R.string.vibra_settings_prefer_local_files_desc),
                        checked = preferLocalFiles,
                        onCheckedChange = setPreferLocalFiles,
                    )
                }
            }
        }

        item(key = "transitions_section", contentType = "section") {
            VibraSettingsSectionHeader(title = stringResource(R.string.vibra_settings_section_transitions))
            VibraSettingsCard {
                row {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        VibraSettingsSwitchRow(
                            title = stringResource(R.string.vibra_settings_auto_dj_title),
                            subtitle = stringResource(R.string.vibra_settings_auto_dj_desc),
                            checked = autoDjEnabled,
                            onCheckedChange = { enabled ->
                                setAutoDjEnabled(enabled)
                                if (enabled && crossfadeEnabled) setCrossfadeEnabled(false)
                            },
                        )
                        AnimatedVisibility(
                            visible = autoDjEnabled,
                            enter = styleEnterTransition,
                            exit = styleExitTransition,
                        ) {
                            VibraSettingsSegmentedRow(
                                options = autoDjStyleOptions,
                                selected = autoDjStyle,
                                onSelect = { style -> setAutoDjStyleKey(style.key) },
                                description = autoDjStyleDescription,
                            )
                        }
                    }
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.vibra_settings_crossfade),
                        checked = crossfadeEnabled,
                        onCheckedChange = { enabled ->
                            setCrossfadeEnabled(enabled)
                            if (enabled && autoDjEnabled) setAutoDjEnabled(false)
                        },
                    )
                }
                row {
                    val secs = crossfadeDuration.roundToInt().coerceIn(0, 12)
                    VibraSettingsSliderRow(
                        title = stringResource(R.string.vibra_settings_duration),
                        valueLabel = stringResource(R.string.vibra_settings_seconds_short, secs),
                        value = secs.toFloat(),
                        valueRange = 0f..12f,
                        onValueChange = { setCrossfadeDuration(it.coerceIn(0f, 12f)) },
                        minLabel = stringResource(R.string.vibra_settings_seconds_short, 0),
                        maxLabel = stringResource(R.string.vibra_settings_seconds_short, 12),
                        enabled = crossfadeEnabled && !autoDjEnabled,
                    )
                }
                row(visible = crossfadeEnabled || autoDjEnabled) {
                    VibraSettingsRow(
                        title = stringResource(R.string.vibra_transition_sections_title),
                        subtitle = stringResource(R.string.vibra_transition_sections_description),
                        value = pluralStringResource(R.plurals.n_selected, selectedSections.size, selectedSections.size),
                        onClick = { showSectionsDialog = true },
                    )
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.vibra_settings_gapless_title),
                        subtitle = stringResource(R.string.vibra_settings_gapless_desc),
                        checked = crossfadeGapless,
                        onCheckedChange = setCrossfadeGapless,
                    )
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.vibra_settings_playback_fade_title),
                        subtitle = stringResource(R.string.vibra_settings_playback_fade_desc),
                        checked = playbackFadeEnabled,
                        onCheckedChange = setPlaybackFadeEnabled,
                    )
                }
                row {
                    val locale = LocalLocale.current.platformLocale
                    val tenths =
                        (playbackFadeDuration.takeIf { it.isFinite() } ?: AudioMicroFadeController.PLAYBACK_FADE_DEFAULT_SECONDS)
                            .let { (it * 10f).roundToInt().coerceIn(2, 20) }
                    val secs = tenths / 10f
                    VibraSettingsSliderRow(
                        title = stringResource(R.string.vibra_settings_duration),
                        valueLabel = String.format(locale, "%.1f s", secs),
                        value = tenths.toFloat(),
                        valueRange = 2f..20f,
                        onValueChange = { nextTenths ->
                            setPlaybackFadeDuration(nextTenths.roundToInt().coerceIn(2, 20) / 10f)
                        },
                        minLabel = String.format(locale, "%.1f s", AudioMicroFadeController.PLAYBACK_FADE_MIN_SECONDS),
                        maxLabel = String.format(locale, "%.1f s", AudioMicroFadeController.PLAYBACK_FADE_MAX_SECONDS),
                        enabled = playbackFadeEnabled,
                    )
                }
            }
        }

        item(key = "sound_section", contentType = "section") {
            VibraSettingsSectionHeader(title = stringResource(R.string.vibra_settings_section_sound))
            VibraSettingsCard {
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.vibra_settings_normalize_volume),
                        checked = audioNormalization,
                        onCheckedChange = setAudioNormalization,
                    )
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.skip_silence),
                        checked = skipSilence,
                        onCheckedChange = setSkipSilence,
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.equalizer),
                        onClick = { showEqualizerDialog = true },
                    )
                }
                row(visible = playerConnection != null) {
                    val liveSpeed =
                        remember(playerConnection, showTempoDialog) {
                            playerConnection?.player?.playbackParameters?.speed ?: 1f
                        }
                    val speedText =
                        if (abs(liveSpeed - liveSpeed.roundToInt()) < 0.01f) {
                            "${liveSpeed.roundToInt()}×"
                        } else {
                            String.format(Locale.US, "%.2f×", liveSpeed).replace("0×", "×")
                        }
                    VibraSettingsRow(
                        title = stringResource(R.string.vibra_settings_default_speed),
                        value = speedText,
                        onClick = { showTempoDialog = true },
                    )
                }
            }
        }

        item(key = "queue_section", contentType = "section") {
            VibraSettingsSectionHeader(title = stringResource(R.string.vibra_settings_section_queue))
            VibraSettingsCard {
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.vibra_settings_autoplay_title),
                        subtitle = stringResource(R.string.vibra_settings_autoplay_desc),
                        checked = autoLoadMore,
                        onCheckedChange = setAutoLoadMore,
                    )
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.auto_start_on_bluetooth),
                        subtitle = stringResource(R.string.auto_start_on_bluetooth_desc),
                        checked = autoStartBluetooth,
                        onCheckedChange = setAutoStartBluetooth,
                    )
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.pause_on_device_mute),
                        subtitle = stringResource(R.string.pause_on_device_mute_desc),
                        checked = pauseOnMute,
                        onCheckedChange = setPauseOnMute,
                    )
                }
                row(visible = pauseOnMute) {
                    val label =
                        if (recoveryVolume <= 0) {
                            stringResource(R.string.device_mute_recovery_volume_disabled)
                        } else {
                            "$recoveryVolume%"
                        }
                    VibraSettingsSliderRow(
                        title = stringResource(R.string.device_mute_recovery_volume),
                        valueLabel = label,
                        value = recoveryVolume.toFloat().coerceIn(0f, 100f),
                        valueRange = 0f..100f,
                        onValueChange = { setRecoveryVolume(it.roundToInt().coerceIn(0, 100)) },
                        minLabel = stringResource(R.string.vibra_settings_off),
                        maxLabel = "100%",
                    )
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.stop_music_on_task_clear),
                        checked = stopOnClear,
                        onCheckedChange = setStopOnClear,
                    )
                }
            }
        }
    }
}

@Composable
private fun TransitionSectionsDialog(
    selected: Set<TransitionSection>,
    onSave: (Set<TransitionSection>) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember(selected) { mutableStateOf(selected) }
    VibraSettingsModalSheet(
        id = "transition_sections_dialog",
        title = stringResource(R.string.vibra_transition_sections_title),
        onDismiss = onDismiss,
        scrollable = true,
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
                    onClick = { onSave(draft) },
                    primary = true,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(android.R.string.ok))
                }
            }
        },
    ) {
        VibraSettingsCard {
            TransitionSection.entries.forEach { section ->
                row {
                    val label =
                        when (section) {
                            TransitionSection.ALBUMS -> stringResource(R.string.vibra_transition_section_albums)
                            TransitionSection.PLAYLISTS -> stringResource(R.string.vibra_transition_section_playlists)
                            TransitionSection.RADIO_AND_FOR_YOU -> stringResource(R.string.vibra_transition_section_radio)
                            TransitionSection.QUEUE_AND_SINGLES -> stringResource(R.string.vibra_transition_section_queue)
                        }
                    VibraSettingsSwitchRow(
                        title = label,
                        checked = section in draft,
                        onCheckedChange = { checked ->
                            draft = if (checked) draft + section else draft - section
                        },
                    )
                }
            }
        }
    }
}
