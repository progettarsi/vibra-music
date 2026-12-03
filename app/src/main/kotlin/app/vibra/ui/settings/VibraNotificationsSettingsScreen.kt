/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.navigation.NavController
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.EnableUpdateNotificationKey
import moe.rukamori.archivetune.utils.rememberPreference

/**
 * Notifications settings screen (Figma `08 · Settings / Notifications`, Node 59223:5421).
 * Exposes only real wired notifications (playback controls, app updates, Android system channels).
 */
@Composable
fun VibraNotificationsSettingsScreen(
    navController: NavController,
) {
    val context = LocalContext.current
    val (enableUpdateNotification, setEnableUpdateNotification) =
        rememberPreference(EnableUpdateNotificationKey, true)

    val notificationPermission =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.POST_NOTIFICATIONS
        } else {
            null
        }
    var isPermissionGranted by remember {
        mutableStateOf(
            notificationPermission == null ||
                ContextCompat.checkSelfPermission(context, notificationPermission) == PackageManager.PERMISSION_GRANTED,
        )
    }
    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            isPermissionGranted = granted
        }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer =
            androidx.lifecycle.LifecycleEventObserver { _, event ->
                if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                    isPermissionGranted =
                        notificationPermission == null ||
                            ContextCompat.checkSelfPermission(context, notificationPermission) == PackageManager.PERMISSION_GRANTED
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun openSystemNotificationSettings() {
        val intent =
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
        runCatching { context.startActivity(intent) }
    }

    VibraSettingsScaffold(
        title = stringResource(R.string.vibra_settings_notifications),
        onBack = { navController.navigateUp() },
    ) {
        // System card without section header (matching Figma 59223:5421)
        item(key = "playback_notif_card", contentType = "section") {
            VibraSettingsCard {
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.vibra_settings_notif_playback),
                        subtitle = stringResource(R.string.vibra_settings_notif_playback_desc),
                        value = stringResource(R.string.vibra_settings_always_on),
                        showChevron = false,
                        onClick = ::openSystemNotificationSettings,
                    )
                }
            }
        }

        item(key = "updates_section", contentType = "section") {
            VibraSettingsSectionHeader(title = stringResource(R.string.vibra_settings_section_updates))
            VibraSettingsCard {
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.vibra_settings_notif_updates),
                        subtitle = stringResource(R.string.vibra_settings_notif_updates_desc),
                        checked = enableUpdateNotification,
                        onCheckedChange = setEnableUpdateNotification,
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.vibra_settings_notif_system_channels),
                        subtitle =
                            if (isPermissionGranted) {
                                stringResource(R.string.vibra_settings_notif_channels_desc)
                            } else {
                                stringResource(R.string.permissions_subtitle)
                            },
                        value =
                            if (isPermissionGranted) {
                                stringResource(R.string.vibra_settings_allowed)
                            } else {
                                stringResource(R.string.allow)
                            },
                        onClick = {
                            if (!isPermissionGranted && notificationPermission != null) {
                                permissionLauncher.launch(notificationPermission)
                            } else {
                                openSystemNotificationSettings()
                            }
                        },
                    )
                }
            }
            VibraSettingsFooterNote(text = stringResource(R.string.vibra_settings_notif_footnote))
        }
    }
}
