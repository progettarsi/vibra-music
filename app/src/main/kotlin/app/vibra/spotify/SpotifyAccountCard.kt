/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.spotify

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.ShowSpotifyPlaylistsKey
import moe.rukamori.archivetune.constants.SpotifyBilateralSyncKey
import moe.rukamori.archivetune.constants.SpotifyMirrorRemovalsKey
import moe.rukamori.archivetune.spotify.SpotifyAccountViewModel
import moe.rukamori.archivetune.ui.component.PreferenceEntry
import moe.rukamori.archivetune.ui.component.PreferenceGroup
import moe.rukamori.archivetune.ui.component.SwitchPreference
import moe.rukamori.archivetune.ui.screens.settings.SpotifyLoginSheet
import moe.rukamori.archivetune.ui.screens.settings.spotifyAccountPreferences
import moe.rukamori.archivetune.utils.rememberPreference

@Composable
fun SpotifyAccountCard(viewModel: SpotifyAccountViewModel = hiltViewModel()) {
    val (showPlaylists) = rememberPreference(ShowSpotifyPlaylistsKey, true)
    val (bilateralSync) = rememberPreference(SpotifyBilateralSyncKey, true)
    val (mirrorRemovals) = rememberPreference(SpotifyMirrorRemovalsKey, false)
    val account by viewModel.uiState.collectAsStateWithLifecycle()
    val sync by viewModel.syncState.collectAsStateWithLifecycle()
    var login by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(account.isAuthenticated) { if (account.isAuthenticated) login = false }

    PreferenceGroup(title = "Spotify") {
        spotifyAccountPreferences(account, showPlaylists, { login = true }, viewModel::setShowPlaylists, viewModel::syncAll, viewModel::logout)
        if (account.isAuthenticated) {
            item {
                SwitchPreference(
                    title = { Text(stringResource(R.string.vibra_spotify_bilateral_sync_title)) },
                    description = stringResource(R.string.vibra_spotify_bilateral_sync_description),
                    checked = bilateralSync,
                    onCheckedChange = viewModel::setBilateralSync,
                )
            }
            if (bilateralSync) {
                item {
                    SwitchPreference(
                        title = { Text(stringResource(R.string.vibra_spotify_mirror_removals_title)) },
                        description = stringResource(R.string.vibra_spotify_mirror_removals_description),
                        checked = mirrorRemovals,
                        onCheckedChange = viewModel::setMirrorRemovals,
                    )
                }
            }
            if (sync.sessionExpired) {
                item {
                    PreferenceEntry(
                        title = { Text(stringResource(R.string.vibra_spotify_session_expired_title)) },
                        description = stringResource(R.string.vibra_spotify_session_expired_description),
                        onClick = { login = true },
                    )
                }
            }
            if (sync.massRemovalWarning != null) {
                item {
                    PreferenceEntry(
                        title = { Text(stringResource(R.string.vibra_spotify_mass_removal_title)) },
                        description = stringResource(R.string.vibra_spotify_mass_removal_description),
                        onClick = viewModel::confirmMassRemovalAndSync,
                    )
                }
            }
            item {
                val baseStatus =
                    buildString {
                        if (sync.running) {
                            append(stringResource(R.string.vibra_spotify_sync_running))
                            if (sync.phase.isNotBlank() && sync.phase != "idle") append(" [${sync.phase}]")
                            if (sync.total > 0) append(" (${sync.processed}/${sync.total})")
                            append(" · ")
                        }
                        append(stringResource(R.string.vibra_spotify_sync_status, sync.processed, sync.imported, sync.unmatched, sync.errors))
                        if (sync.pendingOutbound > 0) {
                            append(" · ")
                            append(stringResource(R.string.vibra_spotify_pending_outbound, sync.pendingOutbound))
                        }
                        if (sync.lastCompleted > 0) {
                            append("\n")
                            append(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(sync.lastCompleted)))
                        }
                    }
                PreferenceEntry(
                    title = { Text(stringResource(R.string.vibra_spotify_sync_all)) },
                    description = baseStatus,
                    onClick = viewModel::syncAll,
                    isEnabled = !sync.running,
                )
            }
        }
    }
    if (account.errorMessage != null) Text(stringResource(R.string.vibra_spotify_connection_error))
    if (login) SpotifyLoginSheet(onDismiss = { login = false }, onCookiesCaptured = viewModel::connectWithCookies)
}
