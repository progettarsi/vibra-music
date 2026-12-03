/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.ui.screens.settings

import android.content.Intent
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.ui.settings.VibraSettingsCard
import app.vibra.ui.settings.VibraSettingsOption
import app.vibra.ui.settings.VibraSettingsRow
import app.vibra.ui.settings.VibraSettingsScaffold
import app.vibra.ui.settings.VibraSettingsSectionHeader
import app.vibra.ui.settings.VibraSettingsSingleChoiceDialog
import app.vibra.ui.settings.VibraSettingsSwitchRow
import app.vibra.ui.settings.VibraSettingsTextFieldDialog
import app.vibra.ui.theme.VibraIcons
import java.util.Locale
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.ContentCountryKey
import moe.rukamori.archivetune.constants.ContentLanguageKey
import moe.rukamori.archivetune.constants.CountryCodeToName
import moe.rukamori.archivetune.constants.HideExplicitKey
import moe.rukamori.archivetune.constants.LanguageCodeToName
import moe.rukamori.archivetune.constants.PlaylistSuggestionSource
import moe.rukamori.archivetune.constants.PlaylistSuggestionSourceKey
import moe.rukamori.archivetune.constants.QuickPicks
import moe.rukamori.archivetune.constants.QuickPicksKey
import moe.rukamori.archivetune.constants.SYSTEM_DEFAULT
import moe.rukamori.archivetune.constants.TopSize
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.utils.rememberEnumPreference
import moe.rukamori.archivetune.utils.rememberPreference
import moe.rukamori.archivetune.viewmodels.AiContentFilterSettingsEffect
import moe.rukamori.archivetune.viewmodels.AiContentFilterSettingsState
import moe.rukamori.archivetune.viewmodels.ContentSettingsViewModel

@Composable
fun AdvancedContentSettings(
    navController: NavController,
    viewModel: ContentSettingsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val aiContentFilterState by viewModel.aiContentFilterState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(viewModel, context) {
        viewModel.aiContentFilterEffects.collect { effect ->
            when (effect) {
                is AiContentFilterSettingsEffect.ShowMessage -> {
                    snackbarHostState.showSnackbar(resources.getString(effect.messageResId))
                }

                is AiContentFilterSettingsEffect.OpenUrl -> {
                    context.startActivity(Intent(Intent.ACTION_VIEW, effect.url.toUri()))
                }
            }
        }
    }

    val (contentLanguage, onContentLanguageChange) = rememberPreference(key = ContentLanguageKey, defaultValue = "system")
    val (contentCountry, onContentCountryChange) = rememberPreference(key = ContentCountryKey, defaultValue = "system")
    val (playlistSuggestionSource, onPlaylistSuggestionSourceChange) =
        rememberEnumPreference(
            key = PlaylistSuggestionSourceKey,
            defaultValue = PlaylistSuggestionSource.BOTH,
        )
    val (hideExplicit, onHideExplicitChange) = rememberPreference(key = HideExplicitKey, defaultValue = false)
    val (lengthTop, onLengthTopChange) = rememberPreference(key = TopSize, defaultValue = "50")
    val (quickPicks, onQuickPicksChange) = rememberEnumPreference(key = QuickPicksKey, defaultValue = QuickPicks.QUICK_PICKS)

    var showLanguageDialog by rememberSaveable { mutableStateOf(false) }
    var showCountryDialog by rememberSaveable { mutableStateOf(false) }
    var showSuggestionSourceDialog by rememberSaveable { mutableStateOf(false) }
    var showTopLengthDialog by rememberSaveable { mutableStateOf(false) }
    var showQuickPicksDialog by rememberSaveable { mutableStateOf(false) }

    val systemDefaultLabel = stringResource(R.string.system_default)
    val languageLabel = LanguageCodeToName.getOrElse(contentLanguage) { systemDefaultLabel }
    val countryLabel = CountryCodeToName.getOrElse(contentCountry) { systemDefaultLabel }
    val suggestionSourceLabel =
        when (playlistSuggestionSource) {
            PlaylistSuggestionSource.PLAYLIST_TITLE -> stringResource(R.string.playlist_suggestion_source_title)
            PlaylistSuggestionSource.PLAYLIST_CONTENT -> stringResource(R.string.playlist_suggestion_source_content)
            PlaylistSuggestionSource.BOTH -> stringResource(R.string.playlist_suggestion_source_both)
        }
    val quickPicksLabel =
        when (quickPicks) {
            QuickPicks.QUICK_PICKS -> stringResource(R.string.quick_picks)
            QuickPicks.LAST_LISTEN -> stringResource(R.string.last_song_listened)
            QuickPicks.DONT_SHOW -> stringResource(R.string.dont_show)
        }

    if (showLanguageDialog) {
        val codes = remember { listOf(SYSTEM_DEFAULT) + LanguageCodeToName.keys.toList() }
        VibraSettingsSingleChoiceDialog(
            title = stringResource(R.string.content_language),
            options = codes.map { code -> VibraSettingsOption(code, LanguageCodeToName.getOrElse(code) { systemDefaultLabel }) },
            selected = contentLanguage,
            onSelect = { newValue ->
                val locale = Locale.getDefault()
                val languageTag = locale.toLanguageTag().replace("-Hant", "")
                YouTube.locale =
                    YouTube.locale.copy(
                        hl =
                            newValue.takeIf { it != SYSTEM_DEFAULT }
                                ?: locale.language.takeIf { it in LanguageCodeToName }
                                ?: languageTag.takeIf { it in LanguageCodeToName }
                                ?: "en",
                    )
                onContentLanguageChange(newValue)
            },
            onDismiss = { showLanguageDialog = false },
        )
    }

    if (showCountryDialog) {
        val codes = remember { listOf(SYSTEM_DEFAULT) + CountryCodeToName.keys.toList() }
        VibraSettingsSingleChoiceDialog(
            title = stringResource(R.string.content_country),
            options = codes.map { code -> VibraSettingsOption(code, CountryCodeToName.getOrElse(code) { systemDefaultLabel }) },
            selected = contentCountry,
            onSelect = { newValue ->
                val locale = Locale.getDefault()
                YouTube.locale =
                    YouTube.locale.copy(
                        gl =
                            newValue.takeIf { it != SYSTEM_DEFAULT }
                                ?: locale.country.takeIf { it in CountryCodeToName }
                                ?: "US",
                    )
                onContentCountryChange(newValue)
            },
            onDismiss = { showCountryDialog = false },
        )
    }

    if (showSuggestionSourceDialog) {
        VibraSettingsSingleChoiceDialog(
            title = stringResource(R.string.you_might_like_source),
            options =
                listOf(
                    VibraSettingsOption(
                        PlaylistSuggestionSource.PLAYLIST_TITLE,
                        stringResource(R.string.playlist_suggestion_source_title),
                    ),
                    VibraSettingsOption(
                        PlaylistSuggestionSource.PLAYLIST_CONTENT,
                        stringResource(R.string.playlist_suggestion_source_content),
                    ),
                    VibraSettingsOption(
                        PlaylistSuggestionSource.BOTH,
                        stringResource(R.string.playlist_suggestion_source_both),
                    ),
                ),
            selected = playlistSuggestionSource,
            onSelect = onPlaylistSuggestionSourceChange,
            onDismiss = { showSuggestionSourceDialog = false },
        )
    }

    if (showTopLengthDialog) {
        VibraSettingsTextFieldDialog(
            id = "advanced_top_length",
            title = stringResource(R.string.top_length),
            initialValue = lengthTop,
            keyboardType = KeyboardType.Number,
            validator = { it.toIntOrNull()?.let { num -> num > 0 } == true },
            onConfirm = onLengthTopChange,
            onDismiss = { showTopLengthDialog = false },
        )
    }

    if (showQuickPicksDialog) {
        VibraSettingsSingleChoiceDialog(
            title = stringResource(R.string.set_quick_picks),
            options =
                listOf(
                    VibraSettingsOption(QuickPicks.QUICK_PICKS, stringResource(R.string.quick_picks)),
                    VibraSettingsOption(QuickPicks.LAST_LISTEN, stringResource(R.string.last_song_listened)),
                    VibraSettingsOption(QuickPicks.DONT_SHOW, stringResource(R.string.dont_show)),
                ),
            selected = quickPicks,
            onSelect = onQuickPicksChange,
            onDismiss = { showQuickPicksDialog = false },
        )
    }

    VibraSettingsScaffold(
        title = stringResource(R.string.settings_advanced_content),
        onBack = navController::navigateUp,
        bottomOverlay = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(LocalPlayerAwareWindowInsets.current.only(WindowInsetsSides.Bottom))
                        .padding(16.dp),
            )
        },
    ) {
        item(key = "general_section", contentType = "section") {
            VibraSettingsSectionHeader(
                title = stringResource(R.string.general),
                topPadding = 2.dp,
            )
            VibraSettingsCard {
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.content_language),
                        value = languageLabel,
                        onClick = { showLanguageDialog = true },
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.content_country),
                        value = countryLabel,
                        onClick = { showCountryDialog = true },
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.you_might_like_source),
                        value = suggestionSourceLabel,
                        onClick = { showSuggestionSourceDialog = true },
                    )
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.hide_explicit),
                        checked = hideExplicit,
                        onCheckedChange = onHideExplicitChange,
                    )
                }
            }
        }

        if (aiContentFilterState != AiContentFilterSettingsState.Empty) {
            item(key = "ai_filter_section", contentType = "section") {
                VibraSettingsSectionHeader(title = stringResource(R.string.ai_content_filter))
                VibraSettingsCard(hasLeadingIcons = true) {
                    when (val state = aiContentFilterState) {
                        AiContentFilterSettingsState.Loading -> {
                            row {
                                VibraSettingsRow(
                                    title = stringResource(R.string.ai_content_filter),
                                    subtitle = stringResource(R.string.loading),
                                    iconRes = VibraIcons.ShieldOutline,
                                    enabled = false,
                                    showChevron = false,
                                )
                            }
                        }

                        AiContentFilterSettingsState.Empty -> Unit

                        is AiContentFilterSettingsState.Error -> {
                            row {
                                VibraSettingsRow(
                                    title = stringResource(R.string.ai_content_filter),
                                    subtitle = stringResource(state.messageResId),
                                    iconRes = VibraIcons.DangerTriangle,
                                    onClick = viewModel::refreshAiContentFilter,
                                )
                            }
                        }

                        is AiContentFilterSettingsState.Success -> {
                            val model = state.model
                            row {
                                VibraSettingsSwitchRow(
                                    title = stringResource(R.string.ai_content_filter_hide),
                                    subtitle = stringResource(R.string.ai_content_filter_hide_summary),
                                    iconRes = VibraIcons.ShieldOutline,
                                    checked = model.enabled,
                                    onCheckedChange = viewModel::setAiContentFilterEnabled,
                                )
                            }
                            row {
                                VibraSettingsSwitchRow(
                                    title = stringResource(R.string.ai_content_filter_moderate),
                                    subtitle = stringResource(R.string.ai_content_filter_moderate_summary),
                                    iconRes = VibraIcons.Tuning,
                                    checked = model.includeModerateConfidence,
                                    onCheckedChange = viewModel::setAiContentFilterIncludeModerate,
                                    enabled = model.enabled,
                                )
                            }
                            row {
                                VibraSettingsRow(
                                    title = stringResource(R.string.ai_content_filter_update),
                                    subtitle =
                                        if (model.refreshing) {
                                            stringResource(R.string.loading)
                                        } else {
                                            stringResource(
                                                R.string.ai_content_filter_list_counts,
                                                model.blocklistCount,
                                                model.warnlistCount,
                                            )
                                        },
                                    iconRes = VibraIcons.Restart,
                                    showChevron = false,
                                    enabled = !model.refreshing,
                                    onClick = viewModel::refreshAiContentFilter,
                                )
                            }
                            row {
                                VibraSettingsRow(
                                    title = stringResource(R.string.ai_content_filter_source),
                                    subtitle = stringResource(R.string.ai_content_filter_source_summary),
                                    iconRes = VibraIcons.InfoCircle,
                                    onClick = viewModel::openAiContentFilterSource,
                                )
                            }
                        }
                    }
                }
            }
        }

        item(key = "misc_section", contentType = "section") {
            VibraSettingsSectionHeader(title = stringResource(R.string.misc))
            VibraSettingsCard {
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.top_length),
                        value = lengthTop,
                        onClick = { showTopLengthDialog = true },
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.set_quick_picks),
                        value = quickPicksLabel,
                        onClick = { showQuickPicksDialog = true },
                    )
                }
            }
        }
    }
}
