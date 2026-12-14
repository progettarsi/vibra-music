/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package moe.rukamori.archivetune.ui.screens.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.navigation.NavController
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.ui.component.IconButton
import moe.rukamori.archivetune.ui.utils.appBarScrollBehavior
import moe.rukamori.archivetune.ui.utils.backToMain

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    navController: NavController,
) {
    val context = LocalContext.current
    val isAndroid12OrLater = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val listState = rememberLazyListState()

    val storagePermission =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    val notificationPermission =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.POST_NOTIFICATIONS
        } else {
            null
        }

    var isStorageGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, storagePermission) == PackageManager.PERMISSION_GRANTED,
        )
    }

    var isNotificationGranted by remember {
        mutableStateOf(
            notificationPermission == null ||
                ContextCompat.checkSelfPermission(context, notificationPermission) == PackageManager.PERMISSION_GRANTED,
        )
    }

    val permissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions(),
        ) { result ->
            isStorageGranted = result[storagePermission] == true || isStorageGranted
            if (notificationPermission != null) {
                isNotificationGranted = result[notificationPermission] == true || isNotificationGranted
            }
        }

    val scrollBehavior = appBarScrollBehavior()
    val shouldShowPermissionHint = !isStorageGranted || !isNotificationGranted
    val settingsGroups = buildSettingsGroups(navController, isAndroid12OrLater, context)

    Scaffold(
        modifier =
            Modifier
                .fillMaxSize()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            moe.rukamori.archivetune.ui.component.EnginePageTopBar(title = stringResource(R.string.settings), navigationIcon = {
                    IconButton(
                        onClick = navController::navigateUp,
                        onLongClick = navController::backToMain,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_solar_alt_arrow_left),
                            contentDescription = stringResource(R.string.back_button_desc),
                        )
                    }
                }, scrollBehavior = scrollBehavior)
        },
    ) { innerPadding ->
        LazyColumn(
            state = listState,
            modifier =
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(
                        LocalPlayerAwareWindowInsets.current.only(
                            WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
                        ),
                    ),
            contentPadding =
                PaddingValues(
                    top = innerPadding.calculateTopPadding(),
                    bottom = SettingsDimensions.ScreenBottomPadding,
                ),
        ) {
            item(key = "account_header", contentType = "settings_account_header") {
                SettingsAccountHeaderCard(
                    onClick = { navController.navigate("settings/account") },
                    modifier = Modifier
                        .padding(horizontal = SettingsDimensions.ScreenHorizontalPadding)
                        .padding(bottom = SettingsDimensions.SectionSpacing),
                )
            }

            if (shouldShowPermissionHint) {
                item(key = "permission", contentType = "settings_banner") {
                    SettingsPermissionBanner(
                        onRequestPermission = {
                            val toRequest =
                                buildList {
                                    if (!isStorageGranted) add(storagePermission)
                                    if (!isNotificationGranted && notificationPermission != null) {
                                        add(notificationPermission)
                                    }
                                }
                            if (toRequest.isNotEmpty()) {
                                permissionLauncher.launch(toRequest.toTypedArray())
                            }
                        },
                        modifier =
                            Modifier
                                .padding(horizontal = SettingsDimensions.ScreenHorizontalPadding)
                                .padding(bottom = SettingsDimensions.SectionSpacing),
                    )
                }
            }

            settingsGroups.forEachIndexed { groupIndex, group ->
                if (groupIndex > 0) {
                    item(
                        key = "settings_group_spacing_$groupIndex",
                        contentType = "settings_group_spacing",
                    ) {
                        Spacer(modifier = Modifier.height(SettingsDimensions.SectionSpacing))
                    }
                }

                itemsIndexed(
                    items = group.items,
                    key = { _, item -> item.key },
                    contentType = { _, _ -> "settings_segment" },
                ) { index, settingsItem ->
                    SettingsSegmentedItem(
                        item = settingsItem,
                        index = index,
                        count = group.items.size,
                        modifier =
                            Modifier
                                .padding(horizontal = SettingsDimensions.SegmentedGroupHorizontalPadding)
                                .padding(
                                    bottom =
                                        if (index < group.items.lastIndex) {
                                            SettingsDimensions.SegmentedItemGap
                                        } else {
                                            0.dp
                                        },
                                ),
                    )
                }
            }
        }
    }
}

// Vibra: Noir account summary card at top of Settings
@Composable
private fun SettingsAccountHeaderCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (accountName) = moe.rukamori.archivetune.utils.rememberPreference(
        moe.rukamori.archivetune.constants.AccountNameKey,
        "",
    )
    val (accountEmail) = moe.rukamori.archivetune.utils.rememberPreference(
        moe.rukamori.archivetune.constants.AccountEmailKey,
        "",
    )
    val (innerTubeCookie) = moe.rukamori.archivetune.utils.rememberPreference(
        moe.rukamori.archivetune.constants.InnerTubeCookieKey,
        "",
    )
    val isSignedIn = remember(innerTubeCookie) {
        moe.rukamori.archivetune.innertube.utils.hasYouTubeLoginCookie(innerTubeCookie)
    }
    val displayName = accountName.ifBlank { stringResource(R.string.account) }
    val statusText = if (isSignedIn) {
        accountEmail.ifBlank { stringResource(R.string.yt_sync) }
    } else {
        stringResource(R.string.login)
    }
    val shape = app.vibra.ui.theme.VibraShapes.Large

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(app.vibra.ui.theme.VibraNoir.Surface, shape)
            .border(1.dp, app.vibra.ui.theme.VibraNoir.SurfaceStroke, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(app.vibra.ui.theme.VibraNoir.SurfaceFallback),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_solar_user_circle),
                contentDescription = null,
                tint = app.vibra.ui.theme.VibraNoir.Accent,
                modifier = Modifier.size(22.dp),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            androidx.compose.material3.Text(
                text = displayName,
                style = MaterialTheme.typography.titleMedium,
                color = app.vibra.ui.theme.VibraNoir.Accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            androidx.compose.material3.Text(
                text = statusText,
                style = MaterialTheme.typography.bodySmall,
                color = app.vibra.ui.theme.VibraNoir.Secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            painter = painterResource(app.vibra.ui.theme.VibraIcons.ArrowRight),
            contentDescription = null,
            tint = app.vibra.ui.theme.VibraNoir.Muted,
            modifier = Modifier.size(18.dp),
        )
    }
}
