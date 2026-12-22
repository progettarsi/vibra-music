/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.vibra.ui.settings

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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.modules.ui.ModulesViewModel
import app.vibra.ui.haptics.rememberVibraHaptics
import moe.rukamori.archivetune.spotify.SpotifyAccountViewModel
import app.vibra.ui.profile.rememberProfileStyle
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraSans
import app.vibra.ui.theme.VibraTheme
import coil3.compose.AsyncImage
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.BuildConfig
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.AccountNameKey
import moe.rukamori.archivetune.constants.AudioNormalizationKey
import moe.rukamori.archivetune.constants.AudioQuality
import moe.rukamori.archivetune.constants.AudioQualityKey
import moe.rukamori.archivetune.constants.AutoDjEnabledKey
import moe.rukamori.archivetune.constants.CrossfadeDurationKey
import moe.rukamori.archivetune.constants.CrossfadeEnabledKey
import moe.rukamori.archivetune.constants.InnerTubeCookieKey
import moe.rukamori.archivetune.constants.ShowLyricsKey
import moe.rukamori.archivetune.extensions.directorySizeBytes
import moe.rukamori.archivetune.extensions.tryOrNull
import moe.rukamori.archivetune.innertube.utils.hasYouTubeLoginCookie
import moe.rukamori.archivetune.storage.StorageFolderKind
import moe.rukamori.archivetune.storage.StorageLocationRepository
import moe.rukamori.archivetune.ui.menu.EqualizerDialog
import moe.rukamori.archivetune.ui.utils.formatFileSize
import moe.rukamori.archivetune.utils.rememberEnumPreference
import moe.rukamori.archivetune.utils.rememberPreference
import moe.rukamori.archivetune.viewmodels.HomeViewModel

/**
 * Main Settings screen (Figma `01 · Settings`, Node 59219:5226):
 * Account Hero Card + 3 Figma groups (Playback, Library, App) + compact Advanced card below scroll.
 */
@Composable
fun VibraSettingsScreen(
    navController: NavController,
    homeViewModel: HomeViewModel,
    spotifyViewModel: SpotifyAccountViewModel = hiltViewModel(),
    modulesViewModel: ModulesViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val playerConnection = LocalPlayerConnection.current
    val haptics = rememberVibraHaptics()
    val profileStyle = rememberProfileStyle()

    val (ytAccountName) = rememberPreference(AccountNameKey, "")
    val (innerTubeCookie) = rememberPreference(InnerTubeCookieKey, "")
    val accountImageUrl by homeViewModel.accountImageUrl.collectAsStateWithLifecycle()
    val isYouTubeConnected = remember(innerTubeCookie) { hasYouTubeLoginCookie(innerTubeCookie) }

    val spotifyState by spotifyViewModel.uiState.collectAsStateWithLifecycle()
    val accountName = ytAccountName.ifBlank { spotifyState.accountName }
    val installedModules by modulesViewModel.entries.collectAsStateWithLifecycle()
    val connectedSourcesCount =
        (if (isYouTubeConnected) 1 else 0) +
            (if (spotifyState.isAuthenticated) 1 else 0) +
            installedModules.size

    val (audioQuality) = rememberEnumPreference(AudioQualityKey, AudioQuality.AUTO)
    val (crossfadeEnabled) = rememberPreference(CrossfadeEnabledKey, false)
    val (crossfadeDuration) = rememberPreference(CrossfadeDurationKey, 6f)
    val (autoDjEnabled) = rememberPreference(AutoDjEnabledKey, false)
    val (audioNormalization, setAudioNormalization) = rememberPreference(AudioNormalizationKey, true)
    val (showLyrics) = rememberPreference(ShowLyricsKey, true)

    var showEqualizerDialog by rememberSaveable { mutableStateOf(false) }

    var downloadBytes by remember { mutableLongStateOf(0L) }
    LaunchedEffect(context) {
        downloadBytes =
            withContext(Dispatchers.IO) {
                val dir = StorageLocationRepository.cacheDirectory(context, StorageFolderKind.DOWNLOADS)
                tryOrNull { dir.directorySizeBytes() } ?: 0L
            }
    }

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
        mutableStateOf(ContextCompat.checkSelfPermission(context, storagePermission) == PackageManager.PERMISSION_GRANTED)
    }
    var isNotificationGranted by remember {
        mutableStateOf(
            notificationPermission == null ||
                ContextCompat.checkSelfPermission(context, notificationPermission) == PackageManager.PERMISSION_GRANTED,
        )
    }
    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            isStorageGranted = result[storagePermission] == true || isStorageGranted
            if (notificationPermission != null) {
                isNotificationGranted = result[notificationPermission] == true || isNotificationGranted
            }
        }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer =
            androidx.lifecycle.LifecycleEventObserver { _, event ->
                if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                    isStorageGranted =
                        ContextCompat.checkSelfPermission(context, storagePermission) == PackageManager.PERMISSION_GRANTED
                    isNotificationGranted =
                        notificationPermission == null ||
                            ContextCompat.checkSelfPermission(context, notificationPermission) == PackageManager.PERMISSION_GRANTED
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val shouldShowPermissionBanner = !isStorageGranted || !isNotificationGranted

    if (showEqualizerDialog) {
        EqualizerDialog(
            onDismiss = { showEqualizerDialog = false },
            openSystemEqualizer = {
                val intent =
                    android.content.Intent(android.media.audiofx.AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).apply {
                        putExtra(android.media.audiofx.AudioEffect.EXTRA_AUDIO_SESSION, playerConnection?.localPlayer?.audioSessionId ?: 0)
                        putExtra(android.media.audiofx.AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
                        putExtra(android.media.audiofx.AudioEffect.EXTRA_CONTENT_TYPE, android.media.audiofx.AudioEffect.CONTENT_TYPE_MUSIC)
                    }
                if (intent.resolveActivity(context.packageManager) != null) context.startActivity(intent)
            },
        )
    }

    val displayName =
        profileStyle.customName.ifBlank {
            accountName.ifBlank { stringResource(R.string.account) }
        }
    val avatarModel = profileStyle.customAvatarUri.ifBlank { accountImageUrl.orEmpty() }.ifBlank { null }
    val accountStatus =
        when {
            isYouTubeConnected && spotifyState.isAuthenticated ->
                stringResource(R.string.vibra_settings_accounts_connected)
            isYouTubeConnected ->
                stringResource(R.string.vibra_settings_ytm_connected)
            spotifyState.isAuthenticated ->
                stringResource(R.string.vibra_settings_spotify_connected)
            else ->
                stringResource(R.string.vibra_settings_not_connected)
        }

    val qualityValue =
        when (audioQuality) {
            AudioQuality.AUTO -> stringResource(R.string.vibra_quality_automatic)
            AudioQuality.LOW -> stringResource(R.string.vibra_quality_low)
            AudioQuality.HIGH -> stringResource(R.string.vibra_quality_high)
            AudioQuality.HIGHEST -> stringResource(R.string.vibra_quality_highest)
        }

    val transitionsValue =
        when {
            autoDjEnabled -> stringResource(R.string.vibra_settings_auto_dj_short)
            crossfadeEnabled -> stringResource(R.string.vibra_settings_seconds_short, crossfadeDuration.roundToInt())
            else -> stringResource(R.string.vibra_settings_off)
        }

    val sourcesValue =
        if (connectedSourcesCount > 0) {
            stringResource(R.string.vibra_settings_n_connected, connectedSourcesCount)
        } else {
            stringResource(R.string.vibra_settings_none)
        }

    val downloadsValue =
        if (downloadBytes > 0L) formatFileSize(downloadBytes) else stringResource(R.string.vibra_settings_empty_size)

    val lyricsValue =
        if (showLyrics) stringResource(R.string.vibra_settings_synced) else stringResource(R.string.vibra_settings_off)

    VibraSettingsScaffold(
        title = stringResource(R.string.settings),
        onBack = { navController.navigateUp() },
    ) {
        item(key = "account_card", contentType = "account_card") {
            SettingsAccountHeroCard(
                name = displayName,
                subtitle = accountStatus,
                avatarModel = avatarModel,
                avatarShape = profileStyle.shape.polygon.toShape(),
                onClick = {
                    haptics.press()
                    navController.navigate("settings/account")
                },
            )
        }

        if (shouldShowPermissionBanner) {
            item(key = "permissions_banner", contentType = "permissions_banner") {
                Spacer(modifier = Modifier.height(14.dp))
                VibraSettingsCard(hasLeadingIcons = true) {
                    row {
                        VibraSettingsRow(
                            title = stringResource(R.string.permissions_title),
                            subtitle = stringResource(R.string.permissions_subtitle),
                            subtitleMaxLines = 5,
                            iconRes = VibraIcons.ShieldOutline,
                            value = stringResource(R.string.allow),
                            onClick = {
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
                        )
                    }
                }
            }
        }

        // Group 1: Playback
        item(key = "section_playback", contentType = "section") {
            VibraSettingsSectionHeader(title = stringResource(R.string.vibra_settings_group_playback))
            VibraSettingsCard(hasLeadingIcons = true) {
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.vibra_settings_streaming_quality),
                        iconRes = VibraIcons.Headphones,
                        value = qualityValue,
                        onClick = { navController.navigate("settings/streaming_quality") },
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.vibra_settings_playback_transitions),
                        iconRes = VibraIcons.MusicNote,
                        value = transitionsValue,
                        onClick = { navController.navigate("settings/player") },
                    )
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.vibra_settings_normalize_volume),
                        iconRes = VibraIcons.VolumeLoud,
                        checked = audioNormalization,
                        onCheckedChange = setAudioNormalization,
                    )
                }
                row(visible = playerConnection != null) {
                    VibraSettingsRow(
                        title = stringResource(R.string.equalizer),
                        iconRes = VibraIcons.Tuning,
                        onClick = { showEqualizerDialog = true },
                    )
                }
            }
        }

        // Group 2: Library
        item(key = "section_library", contentType = "section") {
            VibraSettingsSectionHeader(title = stringResource(R.string.vibra_settings_group_library))
            VibraSettingsCard(hasLeadingIcons = true) {
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.vibra_settings_library_sources),
                        iconRes = VibraIcons.Folder,
                        value = sourcesValue,
                        onClick = { navController.navigate("settings/library_sources") },
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.vibra_settings_downloads),
                        iconRes = VibraIcons.Download,
                        value = downloadsValue,
                        onClick = { navController.navigate("settings/storage") },
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.lyrics),
                        iconRes = VibraIcons.LyricsBubble,
                        value = lyricsValue,
                        onClick = { navController.navigate("settings/lyrics") },
                    )
                }
            }
        }

        // Group 3: App
        item(key = "section_app", contentType = "section") {
            VibraSettingsSectionHeader(title = stringResource(R.string.vibra_settings_group_app))
            VibraSettingsCard(hasLeadingIcons = true) {
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.appearance),
                        iconRes = VibraIcons.PaletteOutline,
                        onClick = { navController.navigate("settings/appearance") },
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.vibra_settings_notifications),
                        iconRes = VibraIcons.BellOutline,
                        onClick = { navController.navigate("settings/notifications") },
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.vibra_settings_privacy),
                        iconRes = VibraIcons.ShieldOutline,
                        onClick = { navController.navigate("settings/privacy") },
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.backup_restore),
                        iconRes = VibraIcons.History,
                        onClick = { navController.navigate("settings/backup_restore") },
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.about),
                        iconRes = VibraIcons.InfoCircle,
                        value = BuildConfig.VERSION_NAME,
                        onClick = { navController.navigate("settings/about") },
                    )
                }
            }
        }

        // Group 4: Compact Advanced card below the fold
        item(key = "section_advanced", contentType = "section") {
            Spacer(modifier = Modifier.height(18.dp))
            VibraSettingsCard(hasLeadingIcons = true) {
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.settings_advanced),
                        subtitle = stringResource(R.string.vibra_settings_advanced_subtitle),
                        iconRes = VibraIcons.Speedometer,
                        onClick = { navController.navigate("settings/advanced") },
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsAccountHeroCard(
    name: String,
    subtitle: String,
    avatarModel: String?,
    avatarShape: androidx.compose.ui.graphics.Shape,
    onClick: () -> Unit,
) {
    val colors = VibraTheme.colors
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(VibraSettingsTokens.CardShape)
                .background(colors.surface, VibraSettingsTokens.CardShape)
                .border(1.dp, colors.surfaceStroke, VibraSettingsTokens.CardShape)
                .clickable(onClick = onClick)
                .padding(start = 10.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .size(52.dp)
                    .clip(avatarShape)
                    .background(colors.badgeFill),
            contentAlignment = Alignment.Center,
        ) {
            if (avatarModel != null) {
                AsyncImage(
                    model = avatarModel,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    painter = painterResource(VibraIcons.UserPlus),
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(24.dp),
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = name,
                style =
                    TextStyle(
                        fontFamily = VibraSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 17.sp,
                        lineHeight = 21.sp,
                    ),
                color = colors.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = VibraSettingsTokens.RowValueStyle,
                color = colors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Icon(
            painter = painterResource(VibraIcons.ChevronRight),
            contentDescription = null,
            tint = colors.secondary,
            modifier = Modifier.size(VibraSettingsTokens.ChevronSize),
        )
    }
}
