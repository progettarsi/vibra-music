/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.spotify.SpotifyAccountCard
import app.vibra.ui.components.ConfirmSeverity
import app.vibra.ui.components.VibraConfirmDialog
import app.vibra.ui.components.VibraDialogButton
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.LiquidSpeed
import app.vibra.ui.theme.LocalVibraContentSurfaceTint
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraSans
import app.vibra.ui.theme.VibraTheme
import app.vibra.ui.theme.resolveContentGlassColor
import app.vibra.ui.theme.resolveContentGlassStroke
import coil3.compose.AsyncImage
import com.google.common.collect.ImmutableList
import java.util.UUID
import moe.rukamori.archivetune.App.Companion.forgetAccount
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.AccountChannelHandleKey
import moe.rukamori.archivetune.constants.AccountEmailKey
import moe.rukamori.archivetune.constants.AccountNameKey
import moe.rukamori.archivetune.constants.AccountSessionIndexKey
import moe.rukamori.archivetune.constants.DataSyncIdKey
import moe.rukamori.archivetune.constants.ForceSyncOnAccountSwitchKey
import moe.rukamori.archivetune.constants.InnerTubeCookieKey
import moe.rukamori.archivetune.constants.SavedAccountsKey
import moe.rukamori.archivetune.constants.SelectedYtmPlaylistsKey
import moe.rukamori.archivetune.constants.UseLoginForBrowse
import moe.rukamori.archivetune.constants.VisitorDataKey
import moe.rukamori.archivetune.constants.YtmSyncKey
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.utils.hasYouTubeLoginCookie
import moe.rukamori.archivetune.ui.screens.buildLoginRoute
import moe.rukamori.archivetune.utils.SavedAccount
import moe.rukamori.archivetune.utils.decodeSavedAccounts
import moe.rukamori.archivetune.utils.encodeSavedAccounts
import moe.rukamori.archivetune.utils.rememberPreference
import moe.rukamori.archivetune.viewmodels.AccountChannelUiModel
import moe.rukamori.archivetune.viewmodels.AccountChannelsState
import moe.rukamori.archivetune.viewmodels.HomeViewModel

private val AvatarSize = 60.dp

@Immutable
private data class SavedAccountCollection(
    val accounts: ImmutableList<SavedAccount>,
)

@Composable
fun VibraAccountSettingsScreen(
    navController: NavController,
    viewModel: HomeViewModel,
) {
    val context = LocalContext.current

    val accountLabel = stringResource(R.string.account)
    val generalLabel = stringResource(R.string.general)
    val loginLabel = stringResource(R.string.login)

    val (accountNamePref, _) = rememberPreference(AccountNameKey, "")
    val (accountEmail, _) = rememberPreference(AccountEmailKey, "")
    val (accountChannelHandle, _) = rememberPreference(AccountChannelHandleKey, "")
    val (innerTubeCookie, onInnerTubeCookieChange) = rememberPreference(InnerTubeCookieKey, "")
    val (visitorData, _) = rememberPreference(VisitorDataKey, "")
    val (dataSyncId, _) = rememberPreference(DataSyncIdKey, "")
    val (accountSessionIndex, _) = rememberPreference(AccountSessionIndexKey, -1)
    val (useLoginForBrowse, onUseLoginForBrowseChange) = rememberPreference(UseLoginForBrowse, true)
    val (ytmSync, onYtmSyncChange) = rememberPreference(YtmSyncKey, true)
    val (forceSyncOnAccountSwitch, onForceSyncOnAccountSwitchChange) =
        rememberPreference(ForceSyncOnAccountSwitchKey, false)
    val (selectedYtmPlaylists, _) = rememberPreference(SelectedYtmPlaylistsKey, "")
    val (savedAccountsJson, onSavedAccountsJsonChange) = rememberPreference(SavedAccountsKey, "")
    val savedAccounts =
        remember(savedAccountsJson) {
            SavedAccountCollection(ImmutableList.copyOf(decodeSavedAccounts(savedAccountsJson)))
        }

    val isLoggedIn =
        remember(innerTubeCookie) {
            hasYouTubeLoginCookie(innerTubeCookie)
        }

    LaunchedEffect(useLoginForBrowse) {
        YouTube.useLoginForBrowse = useLoginForBrowse
    }

    val accountNameFromViewModel by viewModel.accountName.collectAsStateWithLifecycle()
    val accountImageUrl by viewModel.accountImageUrl.collectAsStateWithLifecycle()
    val accountChannelsState by viewModel.accountChannelsState.collectAsStateWithLifecycle()
    val displayName =
        when {
            accountNameFromViewModel.isNotBlank() -> accountNameFromViewModel
            accountNamePref.isNotBlank() -> accountNamePref
            isLoggedIn -> accountLabel
            else -> loginLabel
        }
    val hasSwitchableChannels =
        (accountChannelsState as? AccountChannelsState.Success)
            ?.channels
            ?.items
            ?.size
            .let { (it ?: 0) > 1 }

    var showUnsavedAccountDialog by rememberSaveable { mutableStateOf(false) }
    var showAccountSwitcher by rememberSaveable { mutableStateOf(false) }
    var showLogoutConfirm by rememberSaveable { mutableStateOf(false) }

    val saveCurrentAccount: () -> Unit = {
        val existing = decodeSavedAccounts(savedAccountsJson)
        if (isLoggedIn && existing.none { it.innerTubeCookie == innerTubeCookie }) {
            val newAccount =
                SavedAccount(
                    id = UUID.randomUUID().toString(),
                    name = if (accountNameFromViewModel.isNotBlank()) accountNameFromViewModel else accountNamePref,
                    email = accountEmail,
                    channelHandle = accountChannelHandle,
                    innerTubeCookie = innerTubeCookie,
                    visitorData = visitorData,
                    dataSyncId = dataSyncId,
                    ytmSync = ytmSync,
                    selectedYtmPlaylists = selectedYtmPlaylists,
                    accountIndex = accountSessionIndex.takeIf { it >= 0 },
                )
            onSavedAccountsJsonChange(encodeSavedAccounts(existing + newAccount))
        }
    }

    val switchToAccount: (SavedAccount) -> Unit = { account ->
        viewModel.switchToAccount(
            account = account,
            forceSyncOnSwitch = forceSyncOnAccountSwitch,
        )
    }

    val switchToAccountChannel: (AccountChannelUiModel) -> Unit = { channel ->
        viewModel.switchToAccountChannel(
            channel = channel,
            forceSyncOnSwitch = forceSyncOnAccountSwitch,
        )
    }

    val removeAccount: (SavedAccount) -> Unit = { account ->
        val existing = decodeSavedAccounts(savedAccountsJson)
        onSavedAccountsJsonChange(encodeSavedAccounts(existing.filter { it.id != account.id }))
    }

    if (showLogoutConfirm) {
        VibraConfirmDialog(
            title = stringResource(R.string.action_logout),
            body = displayName,
            confirmLabel = stringResource(R.string.action_logout),
            severity = ConfirmSeverity.Reversible,
            onConfirm = {
                showLogoutConfirm = false
                onInnerTubeCookieChange("")
                forgetAccount(context, clearWebAuthSession = true)
            },
            onDismiss = { showLogoutConfirm = false },
        )
    }

    VibraSettingsScaffold(
        title = accountLabel,
        onBack = navController::navigateUp,
    ) {
        item(key = "ytm_summary", contentType = "summary") {
            AccountSummaryCard(
                isLoggedIn = isLoggedIn,
                accountName = displayName,
                accountEmail = accountEmail,
                accountHandle = accountChannelHandle,
                accountImageUrl = accountImageUrl,
                accountSwitcherEnabled =
                    isLoggedIn || savedAccounts.accounts.isNotEmpty() || hasSwitchableChannels,
                onPrimaryAction = {
                    if (isLoggedIn) {
                        navController.navigate("account")
                    } else {
                        navController.navigate(buildLoginRoute())
                    }
                },
                onSecondaryAction = { showLogoutConfirm = true },
                onOpenAccountSwitcher = { showAccountSwitcher = true },
            )
        }

        item(key = "spotify_section", contentType = "section") {
            SpotifyAccountCard()
        }

        item(key = "backup_shortcut_section", contentType = "section") {
            VibraSettingsSectionHeader(title = stringResource(R.string.backup_restore))
            VibraSettingsCard(hasLeadingIcons = true) {
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.vibra_profile_restore_backup),
                        subtitle = stringResource(R.string.vibra_profile_restore_backup_sub),
                        iconRes = VibraIcons.History,
                        onClick = { navController.navigate("settings/backup_restore") },
                    )
                }
            }
        }

        item(key = "ytm_general_section", contentType = "section") {
            AnimatedVisibility(
                visible = isLoggedIn,
                enter =
                    fadeIn(Liquid.effects(LiquidSpeed.Fast)) +
                        expandVertically(Liquid.spatial(LiquidSpeed.Default)),
                exit =
                    fadeOut(Liquid.effects(LiquidSpeed.Fast)) +
                        shrinkVertically(Liquid.spatial(LiquidSpeed.Fast)),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    VibraSettingsSectionHeader(title = generalLabel)
                    VibraSettingsCard(hasLeadingIcons = true) {
                        row {
                            VibraSettingsSwitchRow(
                                title = stringResource(R.string.more_content),
                                subtitle = stringResource(R.string.use_login_for_browse_desc),
                                iconRes = VibraIcons.AddCircle,
                                checked = useLoginForBrowse,
                                onCheckedChange = onUseLoginForBrowseChange,
                            )
                        }
                        row {
                            VibraSettingsSwitchRow(
                                title = stringResource(R.string.yt_sync),
                                iconRes = VibraIcons.Restart,
                                checked = ytmSync,
                                onCheckedChange = onYtmSyncChange,
                            )
                        }
                        row {
                            VibraSettingsSwitchRow(
                                title = stringResource(R.string.force_sync_on_switch_account),
                                subtitle = stringResource(R.string.force_sync_on_switch_account_desc),
                                iconRes = VibraIcons.Tuning,
                                checked = forceSyncOnAccountSwitch,
                                onCheckedChange = onForceSyncOnAccountSwitchChange,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAccountSwitcher) {
        AccountSwitcherSheet(
            isLoggedIn = isLoggedIn,
            savedAccounts = savedAccounts,
            activeInnerTubeCookie = innerTubeCookie,
            activeDataSyncId = dataSyncId,
            accountChannelsState = accountChannelsState,
            onSaveAccount = saveCurrentAccount,
            onSwitchAccount = switchToAccount,
            onSwitchAccountChannel = switchToAccountChannel,
            onRemoveAccount = removeAccount,
            onAddAnotherAccount = {
                showAccountSwitcher = false
                val isSaved = savedAccounts.accounts.any { it.innerTubeCookie == innerTubeCookie }
                if (isLoggedIn && !isSaved) {
                    showUnsavedAccountDialog = true
                } else {
                    navController.navigate(buildLoginRoute())
                }
            },
            onDismiss = { showAccountSwitcher = false },
        )
    }

    if (showUnsavedAccountDialog) {
        VibraSettingsModalSheet(
            id = "unsaved_account_dialog",
            title = stringResource(R.string.unsaved_account_dialog_title),
            onDismiss = { showUnsavedAccountDialog = false },
            scrollable = false,
            footer = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    VibraDialogButton(
                        primary = true,
                        onClick = {
                            showUnsavedAccountDialog = false
                            saveCurrentAccount()
                            navController.navigate(buildLoginRoute())
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(text = stringResource(R.string.unsaved_account_dialog_save_yes))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        VibraDialogButton(
                            onClick = { showUnsavedAccountDialog = false },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(text = stringResource(R.string.unsaved_account_dialog_cancel))
                        }
                        VibraDialogButton(
                            onClick = {
                                showUnsavedAccountDialog = false
                                navController.navigate(buildLoginRoute())
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(text = stringResource(R.string.unsaved_account_dialog_no_thanks))
                        }
                    }
                }
            },
        ) {
            Text(
                text = stringResource(R.string.unsaved_account_dialog_text),
                style = VibraSettingsTokens.RowSubtitleStyle,
                color = VibraTheme.colors.muted,
            )
        }
    }
}

@Composable
private fun AccountSummaryCard(
    isLoggedIn: Boolean,
    accountName: String,
    accountEmail: String,
    accountHandle: String,
    accountImageUrl: String?,
    accountSwitcherEnabled: Boolean,
    onPrimaryAction: () -> Unit,
    onSecondaryAction: () -> Unit,
    onOpenAccountSwitcher: () -> Unit,
) {
    val colors = VibraTheme.colors
    val screenTint = LocalVibraContentSurfaceTint.current
    val cardBackground = resolveContentGlassColor(colors.contentGlassFallback, screenTint)
    val cardStroke = resolveContentGlassStroke(colors.surfaceStroke, screenTint)
    val subtitle =
        when {
            !isLoggedIn -> stringResource(R.string.vibra_settings_not_connected)
            accountHandle.isNotBlank() && accountEmail.isNotBlank() -> "$accountHandle · $accountEmail"
            accountEmail.isNotBlank() -> accountEmail
            accountHandle.isNotBlank() -> accountHandle
            else -> stringResource(R.string.vibra_settings_ytm_connected)
        }

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(VibraSettingsTokens.CardShape)
                .background(cardBackground, VibraSettingsTokens.CardShape)
                .then(
                    if (cardStroke.alpha > 0f) {
                        Modifier.border(1.dp, cardStroke, VibraSettingsTokens.CardShape)
                    } else {
                        Modifier
                    },
                ).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier =
                    Modifier
                        .size(AvatarSize)
                        .clip(CircleShape)
                        .background(colors.badgeFill),
                contentAlignment = Alignment.Center,
            ) {
                if (isLoggedIn && !accountImageUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = accountImageUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        painter = painterResource(VibraIcons.UserPlus),
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = accountName,
                    style =
                        TextStyle(
                            fontFamily = VibraSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 18.sp,
                            lineHeight = 22.sp,
                        ),
                    color = colors.accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = VibraSettingsTokens.RowSubtitleStyle,
                    color = colors.muted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (isLoggedIn) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                VibraSettingsActionButton(
                    text = stringResource(R.string.account),
                    onClick = onPrimaryAction,
                    primary = true,
                    modifier = Modifier.weight(1f),
                )
                if (accountSwitcherEnabled) {
                    VibraSettingsActionButton(
                        text = stringResource(R.string.saved_accounts),
                        onClick = onOpenAccountSwitcher,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            VibraSettingsActionButton(
                text = stringResource(R.string.action_logout),
                onClick = onSecondaryAction,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                VibraSettingsActionButton(
                    text = stringResource(R.string.login),
                    iconRes = VibraIcons.Login,
                    onClick = onPrimaryAction,
                    primary = true,
                    modifier = Modifier.weight(1f),
                )
                if (accountSwitcherEnabled) {
                    VibraSettingsActionButton(
                        text = stringResource(R.string.saved_accounts),
                        onClick = onOpenAccountSwitcher,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun AccountSwitcherSheet(
    isLoggedIn: Boolean,
    savedAccounts: SavedAccountCollection,
    activeInnerTubeCookie: String,
    activeDataSyncId: String,
    accountChannelsState: AccountChannelsState,
    onSaveAccount: () -> Unit,
    onSwitchAccount: (SavedAccount) -> Unit,
    onSwitchAccountChannel: (AccountChannelUiModel) -> Unit,
    onRemoveAccount: (SavedAccount) -> Unit,
    onAddAnotherAccount: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = VibraTheme.colors
    val accountChannels =
        (accountChannelsState as? AccountChannelsState.Success)
            ?.channels
            ?.items
            .orEmpty()
            .takeIf { it.size > 1 }
            .orEmpty()
    val isCurrentSaved = savedAccounts.accounts.any { it.innerTubeCookie == activeInnerTubeCookie }

    VibraSettingsModalSheet(
        id = "account_switcher_sheet",
        title = stringResource(R.string.saved_accounts),
        onDismiss = onDismiss,
        scrollable = true,
        footer = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (isLoggedIn && !isCurrentSaved) {
                    VibraDialogButton(
                        onClick = onSaveAccount,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.save_current_account))
                    }
                }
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
                        onClick = onAddAnotherAccount,
                        primary = true,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.add_another_account))
                    }
                }
            }
        },
    ) {
        if (accountChannels.isNotEmpty()) {
            VibraSettingsSectionHeader(
                title = stringResource(R.string.youtube_channels),
                topPadding = 2.dp,
            )
            VibraSettingsCard {
                accountChannels.forEach { channel ->
                    val isActive = channel.dataSyncId == activeDataSyncId
                    val subtitle = channel.channelHandle.ifBlank { channel.byline }.ifBlank { null }
                    row {
                        VibraSettingsRow(
                            title = channel.name,
                            subtitle = subtitle,
                            showChevron = false,
                            onClick = {
                                if (!isActive) onSwitchAccountChannel(channel)
                                onDismiss()
                            },
                            trailing =
                                if (isActive) {
                                    {
                                        Icon(
                                            painter = painterResource(VibraIcons.Check),
                                            contentDescription = null,
                                            tint = colors.accent,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                } else {
                                    null
                                },
                        )
                    }
                }
            }
        }

        VibraSettingsSectionHeader(
            title = stringResource(R.string.saved_accounts),
            topPadding = if (accountChannels.isNotEmpty()) 12.dp else 2.dp,
        )
        VibraSettingsCard {
            if (savedAccounts.accounts.isEmpty()) {
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.no_saved_accounts),
                        enabled = false,
                        showChevron = false,
                    )
                }
            } else {
                savedAccounts.accounts.forEach { account ->
                    val isActive = account.innerTubeCookie == activeInnerTubeCookie
                    row {
                        VibraSettingsRow(
                            title = account.name.ifBlank { account.email },
                            subtitle = account.email.ifBlank { null },
                            showChevron = false,
                            onClick = {
                                if (!isActive) onSwitchAccount(account)
                                onDismiss()
                            },
                            trailing = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    if (isActive) {
                                        Icon(
                                            painter = painterResource(VibraIcons.Check),
                                            contentDescription = null,
                                            tint = colors.accent,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                    Box(
                                        modifier =
                                            Modifier
                                                .size(36.dp)
                                                .clip(CircleShape)
                                                .clickable { onRemoveAccount(account) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            painter = painterResource(VibraIcons.Trash),
                                            contentDescription = stringResource(R.string.remove_account),
                                            tint = colors.danger,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}
