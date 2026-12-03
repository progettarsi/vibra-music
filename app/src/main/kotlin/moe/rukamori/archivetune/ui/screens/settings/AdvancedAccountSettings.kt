/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import app.vibra.ui.settings.VibraSettingsCard
import app.vibra.ui.settings.VibraSettingsFooterNote
import app.vibra.ui.settings.VibraSettingsRow
import app.vibra.ui.settings.VibraSettingsScaffold
import app.vibra.ui.settings.VibraSettingsSectionHeader
import app.vibra.ui.settings.VibraSettingsTextFieldDialog
import app.vibra.ui.theme.VibraIcons
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.AccountChannelHandleKey
import moe.rukamori.archivetune.constants.AccountEmailKey
import moe.rukamori.archivetune.constants.AccountNameKey
import moe.rukamori.archivetune.constants.DataSyncIdKey
import moe.rukamori.archivetune.constants.InnerTubeCookieKey
import moe.rukamori.archivetune.constants.VisitorDataKey
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.utils.hasYouTubeLoginCookie
import moe.rukamori.archivetune.utils.PreferenceStore
import moe.rukamori.archivetune.utils.dataStore
import moe.rukamori.archivetune.utils.putInnerTubeCookie
import moe.rukamori.archivetune.utils.putLegacyPoToken
import moe.rukamori.archivetune.utils.rememberPreference

@Composable
fun AdvancedAccountSettings(navController: NavController) {
    val context = LocalContext.current
    val (accountNamePref, onAccountNameChange) = rememberPreference(AccountNameKey, "")
    val (accountEmail, onAccountEmailChange) = rememberPreference(AccountEmailKey, "")
    val (accountChannelHandle, onAccountChannelHandleChange) = rememberPreference(AccountChannelHandleKey, "")
    val (innerTubeCookie, _) = rememberPreference(InnerTubeCookieKey, "")
    val onInnerTubeCookieChange: (String) -> Unit = { value ->
        PreferenceStore.launchEdit(context.dataStore) { putInnerTubeCookie(value) }
    }
    val (visitorData, onVisitorDataChange) = rememberPreference(VisitorDataKey, "")
    val (dataSyncId, onDataSyncIdChange) = rememberPreference(DataSyncIdKey, "")
    var showTokenEditor by rememberSaveable { mutableStateOf(false) }
    val onLegacyPoTokenChange: (String) -> Unit = { value ->
        PreferenceStore.launchEdit(context.dataStore) { putLegacyPoToken(value) }
    }

    if (showTokenEditor) {
        val initialText =
            """
            ***INNERTUBE COOKIE*** =$innerTubeCookie
            ***VISITOR DATA*** =$visitorData
            ***DATASYNC ID*** =$dataSyncId
            ***PO TOKEN*** =${YouTube.poToken.orEmpty()}
            ***ACCOUNT NAME*** =$accountNamePref
            ***ACCOUNT EMAIL*** =$accountEmail
            ***ACCOUNT CHANNEL HANDLE*** =$accountChannelHandle
            """.trimIndent()

        VibraSettingsTextFieldDialog(
            id = "advanced_token_editor",
            title = stringResource(R.string.advanced_login),
            initialValue = initialText,
            singleLine = false,
            validator = { hasYouTubeLoginCookie(it) },
            supportingNote = stringResource(R.string.token_adv_login_description),
            onConfirm = { data ->
                data.split("\n").forEach { line ->
                    when {
                        line.startsWith("***INNERTUBE COOKIE*** =") ->
                            onInnerTubeCookieChange(line.substringAfter("="))
                        line.startsWith("***VISITOR DATA*** =") ->
                            onVisitorDataChange(line.substringAfter("="))
                        line.startsWith("***DATASYNC ID*** =") ->
                            onDataSyncIdChange(line.substringAfter("="))
                        line.startsWith("***PO TOKEN*** =") ->
                            onLegacyPoTokenChange(line.substringAfter("="))
                        line.startsWith("***ACCOUNT NAME*** =") ->
                            onAccountNameChange(line.substringAfter("="))
                        line.startsWith("***ACCOUNT EMAIL*** =") ->
                            onAccountEmailChange(line.substringAfter("="))
                        line.startsWith("***ACCOUNT CHANNEL HANDLE*** =") ->
                            onAccountChannelHandleChange(line.substringAfter("="))
                    }
                }
            },
            onDismiss = { showTokenEditor = false },
        )
    }

    VibraSettingsScaffold(
        title = stringResource(R.string.advanced_login),
        onBack = navController::navigateUp,
    ) {
        item(key = "advanced_account_section", contentType = "section") {
            VibraSettingsSectionHeader(
                title = stringResource(R.string.account),
                topPadding = 2.dp,
            )
            VibraSettingsCard(hasLeadingIcons = true) {
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.advanced_login),
                        subtitle = stringResource(R.string.token_adv_login_description),
                        iconRes = VibraIcons.Login,
                        onClick = { showTokenEditor = true },
                    )
                }
            }
            VibraSettingsFooterNote(text = stringResource(R.string.token_adv_login_description))
        }
    }
}
