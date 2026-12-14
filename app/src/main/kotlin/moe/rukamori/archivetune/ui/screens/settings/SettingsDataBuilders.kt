/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.ui.screens.settings

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavController
import moe.rukamori.archivetune.R

@Composable
@Suppress("UNUSED_PARAMETER")
fun buildSettingsGroups(
    navController: NavController,
    isAndroid12OrLater: Boolean,
    context: Context,
): List<SettingsGroup> {
    val playbackTopics = listOf(
        Triple("player", R.drawable.ic_solar_music_note, R.string.settings_playback_audio),
        Triple("lyrics", R.drawable.ic_solar_chat_round, R.string.lyrics),
        Triple("modules", R.drawable.ic_solar_tuning_2, R.string.vibra_modules_title),
    )
    val libraryTopics = listOf(
        Triple("storage", R.drawable.ic_solar_sd_card, R.string.settings_downloads_storage),
        Triple("backup_restore", R.drawable.ic_solar_cloud_upload, R.string.backup_restore),
        Triple("privacy", R.drawable.ic_solar_shield, R.string.settings_privacy_history),
    )
    val appTopics = listOf(
        Triple("account", R.drawable.ic_solar_user_circle, R.string.account),
        Triple("homepage", R.drawable.ic_solar_home_bold, R.string.vibra_settings_homepage),
        Triple("appearance", R.drawable.ic_solar_palette, R.string.appearance),
        Triple("about", R.drawable.ic_solar_info_circle, R.string.about),
        Triple("advanced", R.drawable.ic_solar_tuning, R.string.settings_advanced),
    )
    @Composable
    fun toGroup(titleRes: Int, items: List<Triple<String, Int, Int>>) = SettingsGroup(
        title = stringResource(titleRes),
        items = items.map { (route, icon, title) ->
            SettingsItem(
                key = route,
                icon = painterResource(icon),
                title = stringResource(title),
                accentColor = MaterialTheme.colorScheme.onSurface,
                onClick = { navController.navigate("settings/$route") },
            )
        },
    )
    return listOf(
        toGroup(R.string.settings_playback_audio, playbackTopics),
        toGroup(R.string.settings_downloads_storage, libraryTopics),
        toGroup(R.string.settings, appTopics),
    )
}
