/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.AudioQuality
import moe.rukamori.archivetune.constants.AudioQualityKey
import moe.rukamori.archivetune.utils.rememberEnumPreference
import moe.rukamori.archivetune.viewmodels.PlaybackPerformanceSettingsUiState
import moe.rukamori.archivetune.viewmodels.PlaybackPerformanceSettingsViewModel

/**
 * Streaming quality settings screen (Figma `03 · Settings / Streaming quality`, Node 59222:5401).
 */
@Composable
fun VibraStreamingQualityScreen(
    navController: NavController,
    playbackPerformanceViewModel: PlaybackPerformanceSettingsViewModel = hiltViewModel(),
) {
    val (audioQuality, setAudioQuality) = rememberEnumPreference(AudioQualityKey, AudioQuality.AUTO)
    val perfState by playbackPerformanceViewModel.uiState.collectAsStateWithLifecycle()
    val lowDataMode = (perfState as? PlaybackPerformanceSettingsUiState.Success)?.data?.lowDataModeEnabled ?: false
    val preloadNextSong = (perfState as? PlaybackPerformanceSettingsUiState.Success)?.data?.preloadNextSongEnabled ?: true

    VibraSettingsScaffold(
        title = stringResource(R.string.vibra_settings_streaming_quality),
        onBack = { navController.navigateUp() },
    ) {
        item(key = "audio_quality_group", contentType = "section") {
            VibraSettingsSectionHeader(
                title = stringResource(R.string.vibra_settings_on_wifi),
                topPadding = 2.dp,
            )
            VibraSettingsCard {
                row {
                    VibraSettingsRadioRow(
                        title = stringResource(R.string.vibra_quality_automatic),
                        subtitle = stringResource(R.string.vibra_quality_automatic_desc),
                        selected = audioQuality == AudioQuality.AUTO,
                        onClick = { setAudioQuality(AudioQuality.AUTO) },
                    )
                }
                row {
                    VibraSettingsRadioRow(
                        title = stringResource(R.string.vibra_quality_low),
                        subtitle = stringResource(R.string.vibra_quality_low_desc),
                        selected = audioQuality == AudioQuality.LOW,
                        onClick = { setAudioQuality(AudioQuality.LOW) },
                    )
                }
                row {
                    VibraSettingsRadioRow(
                        title = stringResource(R.string.vibra_quality_high),
                        subtitle = stringResource(R.string.vibra_quality_high_desc),
                        selected = audioQuality == AudioQuality.HIGH,
                        onClick = { setAudioQuality(AudioQuality.HIGH) },
                    )
                }
                row {
                    VibraSettingsRadioRow(
                        title = stringResource(R.string.vibra_quality_highest),
                        subtitle = stringResource(R.string.vibra_quality_highest_desc),
                        selected = audioQuality == AudioQuality.HIGHEST,
                        onClick = { setAudioQuality(AudioQuality.HIGHEST) },
                    )
                }
            }
        }

        item(key = "mobile_data_group", contentType = "section") {
            VibraSettingsSectionHeader(title = stringResource(R.string.vibra_settings_on_mobile_data))
            VibraSettingsCard {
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
                        title = stringResource(R.string.preload_next_song_title),
                        subtitle = stringResource(R.string.vibra_settings_preload_desc),
                        checked = preloadNextSong,
                        onCheckedChange = playbackPerformanceViewModel::onPreloadNextSongChange,
                    )
                }
            }
            VibraSettingsFooterNote(text = stringResource(R.string.vibra_settings_quality_footnote))
        }
    }
}
