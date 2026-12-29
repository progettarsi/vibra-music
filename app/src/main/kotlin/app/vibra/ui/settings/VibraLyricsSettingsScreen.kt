/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.settings

import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.navigation.NavController
import app.vibra.ui.components.ConfirmSeverity
import app.vibra.ui.components.VibraConfirmDialog
import app.vibra.ui.components.VibraDialogButton
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.EnableBetterLyricsKey
import moe.rukamori.archivetune.constants.EnableKugouKey
import moe.rukamori.archivetune.constants.EnableLastWaveLyricsKey
import moe.rukamori.archivetune.constants.EnableLrcLibKey
import moe.rukamori.archivetune.constants.EnableSimpMusicLyricsKey
import moe.rukamori.archivetune.constants.EnableUnisonLyricsKey
import moe.rukamori.archivetune.constants.EnableYouLyPlusLyricsKey
import moe.rukamori.archivetune.constants.LyricsClickKey
import moe.rukamori.archivetune.constants.LyricsProviderOrderKey
import moe.rukamori.archivetune.constants.LyricsRomanizeChineseKey
import moe.rukamori.archivetune.constants.LyricsRomanizeHindiKey
import moe.rukamori.archivetune.constants.LyricsRomanizeJapaneseKey
import moe.rukamori.archivetune.constants.LyricsRomanizeKoreanKey
import moe.rukamori.archivetune.constants.LyricsRomanizeOtherLanguagesKey
import moe.rukamori.archivetune.constants.LyricsScrollKey
import moe.rukamori.archivetune.constants.PreferredLyricsProvider
import moe.rukamori.archivetune.constants.ShowLyricsKey
import moe.rukamori.archivetune.constants.TranslateLyricsKey
import moe.rukamori.archivetune.constants.deserializeLyricsProviderOrder
import moe.rukamori.archivetune.utils.rememberPreference
import moe.rukamori.archivetune.viewmodels.ContentSettingsViewModel

/**
 * Lyrics settings screen (Figma `06 · Settings / Lyrics`, Node 59222:5612).
 */
@Composable
fun VibraLyricsSettingsScreen(
    navController: NavController,
    viewModel: ContentSettingsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val (showLyrics, setShowLyrics) = rememberPreference(ShowLyricsKey, true)
    val (lyricsScroll, setLyricsScroll) = rememberPreference(LyricsScrollKey, true)
    val (lyricsClick, setLyricsClick) = rememberPreference(LyricsClickKey, true)
    val (translateLyrics, setTranslateLyrics) = rememberPreference(TranslateLyricsKey, false)

    val (romJp, setRomJp) = rememberPreference(LyricsRomanizeJapaneseKey, true)
    val (romKr, setRomKr) = rememberPreference(LyricsRomanizeKoreanKey, true)
    val (romZh, setRomZh) = rememberPreference(LyricsRomanizeChineseKey, false)
    val (romHi, setRomHi) = rememberPreference(LyricsRomanizeHindiKey, false)
    val (romOther, setRomOther) = rememberPreference(LyricsRomanizeOtherLanguagesKey, false)

    val (providerOrderStr, setProviderOrderStr) = rememberPreference(LyricsProviderOrderKey, "")
    val (enableLrclib, setEnableLrclib) = rememberPreference(EnableLrcLibKey, true)
    val (enableBetterLyrics, setEnableBetterLyrics) = rememberPreference(EnableBetterLyricsKey, true)
    val (enableYouLyPlus, setEnableYouLyPlus) = rememberPreference(EnableYouLyPlusLyricsKey, true)
    val (enableLastWave, setEnableLastWave) = rememberPreference(EnableLastWaveLyricsKey, true)
    val (enableSimpMusic, setEnableSimpMusic) = rememberPreference(EnableSimpMusicLyricsKey, true)
    val (enableKugou, setEnableKugou) = rememberPreference(EnableKugouKey, true)
    val (enableUnison, setEnableUnison) = rememberPreference(EnableUnisonLyricsKey, true)

    var showRomanizeDialog by rememberSaveable { mutableStateOf(false) }
    var showProvidersDialog by rememberSaveable { mutableStateOf(false) }
    var showClearCacheConfirm by rememberSaveable { mutableStateOf(false) }

    val romanizeActiveCount = listOf(romJp, romKr, romZh, romHi, romOther).count { it }
    val romanizeSummary =
        if (romanizeActiveCount == 0) {
            stringResource(R.string.vibra_settings_off)
        } else {
            "$romanizeActiveCount"
        }

    val orderedProviders = remember(providerOrderStr) { deserializeLyricsProviderOrder(providerOrderStr) }
    val providerSummary =
        if (providerOrderStr.isBlank()) {
            stringResource(R.string.vibra_quality_automatic)
        } else {
            orderedProviders.firstOrNull()?.name?.lowercase()?.replace('_', ' ')?.replaceFirstChar { it.uppercase() }
                ?: stringResource(R.string.vibra_quality_automatic)
        }

    if (showClearCacheConfirm) {
        val clearLyricsCacheLabel = stringResource(R.string.clear_lyrics_cache)
        VibraConfirmDialog(
            title = clearLyricsCacheLabel,
            body = stringResource(R.string.clear_lyrics_cache_confirm),
            confirmLabel = stringResource(R.string.vibra_confirm_clear_action),
            severity = ConfirmSeverity.Moderate,
            onConfirm = {
                showClearCacheConfirm = false
                viewModel.clearLyricsCache()
                Toast.makeText(context, clearLyricsCacheLabel, Toast.LENGTH_SHORT).show()
            },
            onDismiss = { showClearCacheConfirm = false },
        )
    }

    if (showRomanizeDialog) {
        LyricsModalSheet(
            id = "lyrics_romanize_dialog",
            title = stringResource(R.string.vibra_settings_romanization),
            onDismiss = { showRomanizeDialog = false },
        ) {
            VibraSettingsCard {
                row { VibraSettingsSwitchRow(stringResource(R.string.lyrics_romanize_japanese), romJp, setRomJp) }
                row { VibraSettingsSwitchRow(stringResource(R.string.lyrics_romanize_korean), romKr, setRomKr) }
                row { VibraSettingsSwitchRow(stringResource(R.string.lyrics_romanize_chinese), romZh, setRomZh) }
                row { VibraSettingsSwitchRow(stringResource(R.string.lyrics_romanize_hindi), romHi, setRomHi) }
                row { VibraSettingsSwitchRow(stringResource(R.string.lyrics_romanize_other_languages), romOther, setRomOther) }
            }
        }
    }

    if (showProvidersDialog) {
        LyricsModalSheet(
            id = "lyrics_providers_dialog",
            title = stringResource(R.string.vibra_settings_lyrics_provider),
            onDismiss = { showProvidersDialog = false },
        ) {
            VibraSettingsCard {
                row { VibraSettingsSwitchRow("Better Lyrics", enableBetterLyrics, setEnableBetterLyrics) }
                row { VibraSettingsSwitchRow("YouLy+", enableYouLyPlus, setEnableYouLyPlus) }
                row {
                    VibraSettingsSwitchRow(
                        title = "LastWave",
                        subtitle = "clashgram.org",
                        checked = enableLastWave,
                        onCheckedChange = setEnableLastWave,
                    )
                }
                row { VibraSettingsSwitchRow("LRCLIB", enableLrclib, setEnableLrclib) }
                row { VibraSettingsSwitchRow("SimpMusic", enableSimpMusic, setEnableSimpMusic) }
                row { VibraSettingsSwitchRow("KuGou", enableKugou, setEnableKugou) }
                row { VibraSettingsSwitchRow("Unison", enableUnison, setEnableUnison) }
                row(visible = providerOrderStr.isNotBlank()) {
                    VibraSettingsRow(
                        title = stringResource(R.string.vibra_settings_reset_provider_order),
                        showChevron = false,
                        onClick = { setProviderOrderStr("") },
                    )
                }
            }
        }
    }

    VibraSettingsScaffold(
        title = stringResource(R.string.lyrics),
        onBack = { navController.navigateUp() },
    ) {
        // Top display group (no section header, matching Figma 59222:5612)
        item(key = "display_group", contentType = "section") {
            VibraSettingsCard {
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.vibra_settings_show_lyrics_player),
                        subtitle = stringResource(R.string.vibra_settings_show_lyrics_player_desc),
                        checked = showLyrics,
                        onCheckedChange = setShowLyrics,
                    )
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.lyrics_auto_scroll),
                        checked = lyricsScroll,
                        onCheckedChange = setLyricsScroll,
                    )
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.lyrics_click_change),
                        checked = lyricsClick,
                        onCheckedChange = setLyricsClick,
                    )
                }
            }
        }

        item(key = "text_group", contentType = "section") {
            VibraSettingsSectionHeader(title = stringResource(R.string.vibra_settings_section_text))
            VibraSettingsCard {
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.vibra_settings_translation),
                        checked = translateLyrics,
                        onCheckedChange = setTranslateLyrics,
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.ai_integration),
                        subtitle = stringResource(R.string.vibra_settings_ai_translation_desc),
                        onClick = { navController.navigate("settings/ai_integration") },
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.vibra_settings_romanization),
                        value = romanizeSummary,
                        onClick = { showRomanizeDialog = true },
                    )
                }
            }
        }

        item(key = "source_group", contentType = "section") {
            VibraSettingsSectionHeader(title = stringResource(R.string.vibra_settings_section_source))
            VibraSettingsCard {
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.vibra_settings_lyrics_provider),
                        value = providerSummary,
                        onClick = { showProvidersDialog = true },
                    )
                }
                row {
                    VibraSettingsDestructiveRow(
                        title = stringResource(R.string.clear_lyrics_cache),
                        onClick = { showClearCacheConfirm = true },
                    )
                }
            }
            VibraSettingsFooterNote(text = stringResource(R.string.vibra_settings_lyrics_footnote))
        }
    }
}

@Composable
private fun LyricsModalSheet(
    id: String,
    title: String,
    onDismiss: () -> Unit,
    body: @Composable () -> Unit,
) {
    VibraSettingsModalSheet(
        id = id,
        title = title,
        onDismiss = onDismiss,
        scrollable = true,
        footer = {
            VibraDialogButton(
                onClick = onDismiss,
                primary = true,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(android.R.string.ok))
            }
        },
    ) {
        body()
    }
}
