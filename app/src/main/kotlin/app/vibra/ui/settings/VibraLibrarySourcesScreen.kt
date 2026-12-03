/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.modules.ui.ModulesViewModel
import app.vibra.spotify.SpotifyAccountCard
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.AccountNameKey
import moe.rukamori.archivetune.constants.InnerTubeCookieKey
import moe.rukamori.archivetune.constants.ListenBrainzEnabledKey
import moe.rukamori.archivetune.constants.ListenBrainzTokenKey
import moe.rukamori.archivetune.constants.LocalSongsIncludedFoldersKey
import moe.rukamori.archivetune.constants.LocalSongsMinDurationSecondsKey
import moe.rukamori.archivetune.innertube.utils.hasYouTubeLoginCookie
import moe.rukamori.archivetune.spotify.SpotifyAccountViewModel
import moe.rukamori.archivetune.utils.rememberPreference

/**
 * Library & sources settings screen (Figma `04 · Settings / Library & sources`, Node 59222:5472):
 * YouTube Music, Spotify sync/import, External modules, Local files, and Last.fm / ListenBrainz scrobbling.
 */
@Composable
fun VibraLibrarySourcesScreen(
    navController: NavController,
    spotifyViewModel: SpotifyAccountViewModel = hiltViewModel(),
    modulesViewModel: ModulesViewModel = hiltViewModel(),
) {
    val (accountName) = rememberPreference(AccountNameKey, "")
    val (innerTubeCookie) = rememberPreference(InnerTubeCookieKey, "")
    val isYouTubeSignedIn = remember(innerTubeCookie) { hasYouTubeLoginCookie(innerTubeCookie) }

    val spotifyState by spotifyViewModel.uiState.collectAsStateWithLifecycle()
    val installedModules by modulesViewModel.entries.collectAsStateWithLifecycle()

    val (includedFolders) = rememberPreference(LocalSongsIncludedFoldersKey, emptySet())
    val (minDurationSec, setMinDurationSec) = rememberPreference(LocalSongsMinDurationSecondsKey, 60)

    val (listenBrainzEnabled, setListenBrainzEnabled) = rememberPreference(ListenBrainzEnabledKey, false)
    val (listenBrainzToken, setListenBrainzToken) = rememberPreference(ListenBrainzTokenKey, "")
    var showListenBrainzTokenDialog by rememberSaveable { mutableStateOf(false) }
    var expandSpotifyCard by rememberSaveable { mutableStateOf(false) }

    if (showListenBrainzTokenDialog) {
        VibraSettingsTextFieldDialog(
            id = "listenbrainz_token_dialog",
            title = stringResource(R.string.set_listenbrainz_token),
            initialValue = listenBrainzToken,
            onConfirm = { token -> setListenBrainzToken(token.trim()) },
            onDismiss = { showListenBrainzTokenDialog = false },
        )
    }

    val ytmSubtitle =
        if (isYouTubeSignedIn) {
            stringResource(R.string.vibra_settings_signed_in_as, accountName.ifBlank { "YouTube Music" })
        } else {
            stringResource(R.string.vibra_settings_not_connected)
        }

    val spotifySubtitle =
        if (spotifyState.isAuthenticated) {
            spotifyState.accountName.takeIf { it.isNotBlank() }?.let { stringResource(R.string.spotify_connected_as, it) }
                ?: stringResource(R.string.vibra_settings_connected)
        } else {
            stringResource(R.string.vibra_settings_import_spotify_desc)
        }

    val modulesValue =
        if (installedModules.isNotEmpty()) installedModules.size.toString() else stringResource(R.string.vibra_settings_none)

    VibraSettingsScaffold(
        title = stringResource(R.string.vibra_settings_library_sources),
        onBack = { navController.navigateUp() },
    ) {
        item(key = "sources_section", contentType = "section") {
            VibraSettingsSectionHeader(
                title = stringResource(R.string.vibra_settings_section_sources),
                topPadding = 2.dp,
            )
            VibraSettingsCard {
                row {
                    VibraSettingsRow(
                        title = "YouTube Music",
                        subtitle = ytmSubtitle,
                        onClick = { navController.navigate("settings/account") },
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.vibra_settings_import_spotify),
                        subtitle = spotifySubtitle,
                        value = if (spotifyState.isAuthenticated) stringResource(R.string.vibra_settings_connected) else null,
                        onClick = { expandSpotifyCard = !expandSpotifyCard },
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.vibra_modules_title),
                        subtitle = stringResource(R.string.vibra_settings_modules_desc),
                        value = modulesValue,
                        onClick = { navController.navigate("settings/modules") },
                    )
                }
            }
            if (expandSpotifyCard) {
                Spacer(modifier = Modifier.height(10.dp))
                SpotifyAccountCard(viewModel = spotifyViewModel)
            }
        }

        item(key = "local_files_section", contentType = "section") {
            VibraSettingsSectionHeader(title = stringResource(R.string.vibra_settings_section_local_files))
            VibraSettingsCard {
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.vibra_settings_local_songs),
                        subtitle = stringResource(R.string.vibra_settings_local_songs_desc),
                        value = if (includedFolders.isNotEmpty()) includedFolders.size.toString() else null,
                        onClick = { navController.navigate("local_songs") },
                    )
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.vibra_settings_hide_short_audio),
                        subtitle = stringResource(R.string.vibra_settings_hide_short_audio_desc),
                        checked = minDurationSec >= 60,
                        onCheckedChange = { hide -> setMinDurationSec(if (hide) 60 else 0) },
                    )
                }
            }
        }

        item(key = "scrobbling_section", contentType = "section") {
            VibraSettingsSectionHeader(title = stringResource(R.string.scrobbling))
            VibraSettingsCard {
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.lastfm_integration),
                        onClick = { navController.navigate("settings/lastfm") },
                    )
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.listenbrainz_scrobbling),
                        subtitle = stringResource(R.string.listenbrainz_scrobbling_description),
                        checked = listenBrainzEnabled,
                        onCheckedChange = { enabled ->
                            setListenBrainzEnabled(enabled)
                            if (enabled && listenBrainzToken.isBlank()) {
                                showListenBrainzTokenDialog = true
                            }
                        },
                    )
                }
                row(visible = listenBrainzEnabled) {
                    VibraSettingsRow(
                        title = stringResource(R.string.edit_listenbrainz_token),
                        value = if (listenBrainzToken.isNotBlank()) "••••" else stringResource(R.string.vibra_settings_not_set),
                        onClick = { showListenBrainzTokenDialog = true },
                    )
                }
            }
        }
    }
}
