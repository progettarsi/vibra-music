/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.spotify

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vibra.ui.components.ConfirmSeverity
import app.vibra.ui.components.VibraConfirmDialog
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.settings.VibraSettingsCard
import app.vibra.ui.settings.VibraSettingsInfoBanner
import app.vibra.ui.settings.VibraSettingsRow
import app.vibra.ui.settings.VibraSettingsSectionHeader
import app.vibra.ui.settings.VibraSettingsSwitchRow
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraTheme
import java.text.DateFormat
import java.util.Date
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.ShowSpotifyPlaylistsKey
import moe.rukamori.archivetune.constants.SpotifyBilateralSyncKey
import moe.rukamori.archivetune.constants.SpotifyMirrorRemovalsKey
import moe.rukamori.archivetune.spotify.SpotifyAccountViewModel
import moe.rukamori.archivetune.utils.rememberPreference

@Composable
fun SpotifyAccountCard(
    viewModel: SpotifyAccountViewModel = hiltViewModel(),
    showHeader: Boolean = true,
) {
    val (showPlaylists) = rememberPreference(ShowSpotifyPlaylistsKey, true)
    val (bilateralSync) = rememberPreference(SpotifyBilateralSyncKey, true)
    val (mirrorRemovals) = rememberPreference(SpotifyMirrorRemovalsKey, false)
    val account by viewModel.uiState.collectAsStateWithLifecycle()
    val sync by viewModel.syncState.collectAsStateWithLifecycle()
    var login by rememberSaveable { mutableStateOf(false) }
    var showLogoutConfirm by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(account.isAuthenticated) { if (account.isAuthenticated) login = false }

    if (showLogoutConfirm) {
        VibraConfirmDialog(
            title = stringResource(R.string.action_logout),
            body =
                if (account.accountName.isNotBlank()) {
                    stringResource(R.string.spotify_connected_as, account.accountName)
                } else {
                    stringResource(R.string.spotify_account)
                },
            confirmLabel = stringResource(R.string.action_logout),
            severity = ConfirmSeverity.Reversible,
            onConfirm = {
                showLogoutConfirm = false
                viewModel.logout()
            },
            onDismiss = { showLogoutConfirm = false },
        )
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (showHeader) {
            VibraSettingsSectionHeader(title = "Spotify")
        }

        VibraSettingsCard {
            if (!account.isAuthenticated) {
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.spotify_connect),
                        subtitle = stringResource(R.string.spotify_not_connected),
                        iconRes = R.drawable.ic_solar_spotify,
                        enabled = !account.isLoading,
                        onClick = { login = true },
                        trailing =
                            if (account.isLoading) {
                                {
                                    VibraLoadingIndicator(
                                        modifier = Modifier.size(22.dp),
                                        color = VibraTheme.colors.accent,
                                    )
                                }
                            } else {
                                null
                            },
                    )
                }
            } else {
                row {
                    val statusSubtitle =
                        when {
                            account.isLoading -> stringResource(R.string.spotify_loading_library)
                            account.playlistCount > 0 ->
                                stringResource(R.string.spotify_available_count, account.playlistCount)
                            else -> stringResource(R.string.spotify_no_sources)
                        }
                    VibraSettingsRow(
                        title =
                            if (account.accountName.isNotBlank()) {
                                stringResource(R.string.spotify_connected_as, account.accountName)
                            } else {
                                stringResource(R.string.spotify_account)
                            },
                        subtitle = statusSubtitle,
                        iconRes = R.drawable.ic_solar_spotify,
                        showChevron = false,
                        trailing = {
                            AnimatedVisibility(visible = account.isLoading) {
                                VibraLoadingIndicator(
                                    modifier = Modifier.size(22.dp),
                                    color = VibraTheme.colors.accent,
                                )
                            }
                        },
                    )
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.spotify_show_playlist),
                        subtitle = stringResource(R.string.spotify_show_playlist_desc),
                        checked = showPlaylists,
                        onCheckedChange = viewModel::setShowPlaylists,
                        enabled = !account.isLoading,
                    )
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.vibra_spotify_bilateral_sync_title),
                        subtitle = stringResource(R.string.vibra_spotify_bilateral_sync_description),
                        checked = bilateralSync,
                        onCheckedChange = viewModel::setBilateralSync,
                        enabled = !account.isLoading,
                    )
                }
                row(visible = bilateralSync) {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.vibra_spotify_mirror_removals_title),
                        subtitle = stringResource(R.string.vibra_spotify_mirror_removals_description),
                        checked = mirrorRemovals,
                        onCheckedChange = viewModel::setMirrorRemovals,
                        enabled = !account.isLoading,
                    )
                }
                row(visible = sync.sessionExpired) {
                    VibraSettingsRow(
                        title = stringResource(R.string.vibra_spotify_session_expired_title),
                        subtitle = stringResource(R.string.vibra_spotify_session_expired_description),
                        titleColor = VibraTheme.colors.danger,
                        onClick = { login = true },
                    )
                }
                row(visible = sync.massRemovalWarning != null) {
                    VibraSettingsRow(
                        title = stringResource(R.string.vibra_spotify_mass_removal_title),
                        subtitle = stringResource(R.string.vibra_spotify_mass_removal_description),
                        titleColor = VibraTheme.colors.danger,
                        onClick = viewModel::confirmMassRemovalAndSync,
                    )
                }
                row {
                    val baseStatus =
                        buildString {
                            if (sync.running) {
                                append(stringResource(R.string.vibra_spotify_sync_running))
                                if (sync.phase.isNotBlank() && sync.phase != "idle") append(" [${sync.phase}]")
                                if (!sync.currentPlaylist.isNullOrBlank()) append(" · ${sync.currentPlaylist}")
                                if (sync.total > 0) append(" (${sync.processed}/${sync.total})")
                                append(" · ")
                            }
                            append(
                                stringResource(
                                    R.string.vibra_spotify_sync_status,
                                    sync.processed,
                                    sync.imported,
                                    sync.unmatched,
                                    sync.errors,
                                ),
                            )
                            if (sync.pendingOutbound > 0) {
                                append(" · ")
                                append(stringResource(R.string.vibra_spotify_pending_outbound, sync.pendingOutbound))
                            }
                            if (sync.lastCompleted > 0) {
                                append("\n")
                                append(DateFormat.getDateTimeInstance().format(Date(sync.lastCompleted)))
                            }
                        }
                    VibraSettingsRow(
                        title = stringResource(R.string.vibra_spotify_sync_all),
                        subtitle = baseStatus,
                        iconRes = VibraIcons.Restart,
                        showChevron = false,
                        enabled = !sync.running,
                        onClick = viewModel::syncAll,
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.action_logout),
                        showChevron = false,
                        enabled = !account.isLoading,
                        onClick = { showLogoutConfirm = true },
                    )
                }
            }
        }

        if (account.errorMessage != null) {
            VibraSettingsInfoBanner(
                text = stringResource(R.string.vibra_spotify_connection_error),
                isError = true,
            )
        }
    }

    if (login) {
        SpotifyLoginSheet(
            onDismiss = { login = false },
            onCookiesCaptured = viewModel::connectWithCookies,
        )
    }
}
