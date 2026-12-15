/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalCoilApi::class)

package app.vibra.ui.settings

import android.os.StatFs
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import app.vibra.ui.theme.VibraShapes
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.ui.components.ConfirmSeverity
import app.vibra.ui.components.VibraConfirmDialog
import app.vibra.ui.theme.VibraSans
import app.vibra.ui.theme.VibraTheme
import coil3.annotation.ExperimentalCoilApi
import coil3.imageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.MaxImageCacheSizeKey
import moe.rukamori.archivetune.constants.MaxSongCacheSizeKey
import moe.rukamori.archivetune.constants.SmartTrimmerKey
import moe.rukamori.archivetune.extensions.directorySizeBytes
import moe.rukamori.archivetune.extensions.tryOrNull
import moe.rukamori.archivetune.storage.StorageFolderKind
import moe.rukamori.archivetune.storage.StorageLocationKind
import moe.rukamori.archivetune.storage.StorageLocationRepository
import moe.rukamori.archivetune.ui.utils.formatFileSize
import moe.rukamori.archivetune.utils.rememberPreference
import moe.rukamori.archivetune.viewmodels.StorageSettingsScreenState
import moe.rukamori.archivetune.viewmodels.StorageSettingsViewModel

/**
 * Downloads & storage settings screen (Figma `05 · Settings / Downloads`, Node 59222:5540
 * + `Conferma · Remove all downloads`, Node 59488:6784).
 */
@Composable
fun VibraDownloadsSettingsScreen(
    navController: NavController,
    viewModel: StorageSettingsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val imageDiskCache = context.imageLoader.diskCache
    val playerCache = LocalPlayerConnection.current?.service?.playerCache
    val downloadCache = LocalPlayerConnection.current?.service?.downloadCache
    val screenState by viewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel, context, resources) {
        viewModel.effects.collect { effect ->
            Toast.makeText(context, resources.getString(effect.messageResId), Toast.LENGTH_SHORT).show()
        }
    }

    val downloadCacheDir = remember(context) {
        StorageLocationRepository.cacheDirectory(context, StorageFolderKind.DOWNLOADS)
    }
    val playerCacheDir = remember(context) {
        StorageLocationRepository.cacheDirectory(context, StorageFolderKind.SONG_CACHE)
    }

    val (smartTrimmer, setSmartTrimmer) = rememberPreference(SmartTrimmerKey, false)
    val (maxSongCacheSize, setMaxSongCacheSize) = rememberPreference(MaxSongCacheSizeKey, 1024)
    val (maxImageCacheSize, setMaxImageCacheSize) = rememberPreference(MaxImageCacheSizeKey, 512)

    var downloadBytes by remember { mutableLongStateOf(0L) }
    var songCacheBytes by remember { mutableLongStateOf(0L) }
    var imageCacheBytes by remember { mutableLongStateOf(0L) }
    var freeBytes by remember { mutableLongStateOf(0L) }

    var showRemoveDownloadsConfirm by rememberSaveable { mutableStateOf(false) }
    var showClearCacheConfirm by rememberSaveable { mutableStateOf(false) }
    var showSongCacheLimitDialog by rememberSaveable { mutableStateOf(false) }
    var showImageCacheLimitDialog by rememberSaveable { mutableStateOf(false) }
    var showLocationDialog by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(downloadCache, playerCache, imageDiskCache) {
        while (isActive) {
            withContext(Dispatchers.IO) {
                downloadBytes =
                    maxOf(
                        downloadCache?.cacheSpace ?: 0L,
                        tryOrNull { downloadCacheDir.directorySizeBytes() } ?: 0L,
                    )
                songCacheBytes =
                    maxOf(
                        playerCache?.cacheSpace ?: 0L,
                        tryOrNull { playerCacheDir.directorySizeBytes() } ?: 0L,
                    )
                imageCacheBytes = imageDiskCache?.size ?: 0L
                freeBytes =
                    tryOrNull {
                        StatFs(context.filesDir.absolutePath).availableBytes
                    } ?: 0L
            }
            delay(1500)
        }
    }

    val totalCacheBytes = songCacheBytes + imageCacheBytes
    val totalVibraBytes = downloadBytes + totalCacheBytes
    val successModel = (screenState as? StorageSettingsScreenState.Success)?.model
    val isBusy = successModel?.cacheClear != null || successModel?.migration != null

    val storageLocationLabel =
        when (successModel?.folder?.kind) {
            StorageLocationKind.REMOVABLE ->
                successModel.folder.volumeLabel ?: stringResource(R.string.storage_location_removable)
            else -> stringResource(R.string.storage_location_internal)
        }

    val cacheLimitValues = remember { listOf(0, 128, 256, 512, 1024, 2048, 4096, 8192, -1) }
    val imageLimitValues = remember { listOf(0, 128, 256, 512, 1024, 2048, 4096) }

    if (showClearCacheConfirm) {
        VibraConfirmDialog(
            title = stringResource(R.string.vibra_settings_clear_cache),
            body = stringResource(R.string.vibra_settings_legend_cache, formatFileSize(totalCacheBytes)),
            confirmLabel = stringResource(R.string.vibra_confirm_clear_action),
            severity = ConfirmSeverity.Moderate,
            onConfirm = {
                showClearCacheConfirm = false
                if (songCacheBytes > 0L) viewModel.clearSongCache(showFeedback = true)
                if (imageCacheBytes > 0L) viewModel.clearImageCache(showFeedback = songCacheBytes == 0L)
            },
            onDismiss = { showClearCacheConfirm = false },
        )
    }

    if (showRemoveDownloadsConfirm) {
        VibraConfirmDialog(
            title = stringResource(R.string.vibra_confirm_remove_downloads_title),
            body = stringResource(R.string.vibra_confirm_remove_downloads_body, formatFileSize(downloadBytes)),
            confirmLabel = stringResource(R.string.vibra_confirm_remove_action),
            severity = ConfirmSeverity.Destructive,
            onConfirm = {
                showRemoveDownloadsConfirm = false
                viewModel.clearDownloads()
            },
            onDismiss = { showRemoveDownloadsConfirm = false },
        )
    }

    if (showSongCacheLimitDialog) {
        VibraSettingsSingleChoiceDialog(
            title = stringResource(R.string.max_song_cache_size),
            options = cacheLimitValues.map { mb -> VibraSettingsOption(mb, formatCacheLimitMb(mb)) },
            selected = maxSongCacheSize,
            onSelect = setMaxSongCacheSize,
            onDismiss = { showSongCacheLimitDialog = false },
            cancelLabel = stringResource(android.R.string.cancel),
        )
    }

    if (showImageCacheLimitDialog) {
        VibraSettingsSingleChoiceDialog(
            title = stringResource(R.string.max_image_cache_size),
            options = imageLimitValues.map { mb -> VibraSettingsOption(mb, formatCacheLimitMb(mb)) },
            selected = maxImageCacheSize,
            onSelect = setMaxImageCacheSize,
            onDismiss = { showImageCacheLimitDialog = false },
            cancelLabel = stringResource(android.R.string.cancel),
        )
    }

    if (showLocationDialog && successModel != null) {
        val options =
            buildList {
                successModel.storageOptions.forEach { loc ->
                    val name =
                        when (loc.kind) {
                            StorageLocationKind.INTERNAL -> resources.getString(R.string.storage_location_internal)
                            StorageLocationKind.REMOVABLE -> loc.volumeLabel ?: resources.getString(R.string.storage_location_removable)
                        }
                    add(
                        VibraSettingsOption(
                            value = loc.id,
                            title = name,
                            subtitle = resources.getString(R.string.storage_location_free, formatFileSize(loc.availableBytes)),
                        ),
                    )
                }
            }
        VibraSettingsSingleChoiceDialog(
            title = stringResource(R.string.storage_folder),
            options = options,
            selected = successModel.folder.selectedOptionId,
            onSelect = { id ->
                viewModel.chooseStorageLocation(id)
                viewModel.applyStorageLocationSelection()
            },
            onDismiss = { showLocationDialog = false },
            cancelLabel = stringResource(android.R.string.cancel),
        )
    }

    VibraSettingsScaffold(
        title = stringResource(R.string.vibra_settings_downloads),
        onBack = { navController.navigateUp() },
    ) {
        item(key = "storage_overview", contentType = "storage_overview") {
            DownloadsStorageOverviewCard(
                totalUsed = formatFileSize(totalVibraBytes),
                downloadsBytes = downloadBytes,
                cacheBytes = totalCacheBytes,
                freeBytes = freeBytes,
            )
        }

        item(key = "downloads_section", contentType = "section") {
            VibraSettingsSectionHeader(title = stringResource(R.string.vibra_settings_downloads))
            VibraSettingsCard {
                row(visible = successModel != null && successModel.storageOptions.size > 1) {
                    VibraSettingsRow(
                        title = stringResource(R.string.storage_folder),
                        value = storageLocationLabel,
                        enabled = !isBusy,
                        onClick = { showLocationDialog = true },
                    )
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.smart_trimmer),
                        subtitle = stringResource(R.string.smart_trimmer_description),
                        checked = smartTrimmer,
                        onCheckedChange = setSmartTrimmer,
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.max_song_cache_size),
                        value = formatCacheLimitMb(maxSongCacheSize),
                        onClick = { showSongCacheLimitDialog = true },
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.max_image_cache_size),
                        value = formatCacheLimitMb(maxImageCacheSize),
                        onClick = { showImageCacheLimitDialog = true },
                    )
                }
            }
        }

        item(key = "storage_actions", contentType = "section") {
            VibraSettingsSectionHeader(title = stringResource(R.string.storage))
            VibraSettingsCard {
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.vibra_settings_clear_cache),
                        value = formatFileSize(totalCacheBytes),
                        showChevron = false,
                        enabled = !isBusy && totalCacheBytes > 0L,
                        onClick = { showClearCacheConfirm = true },
                    )
                }
                row {
                    VibraSettingsDestructiveRow(
                        title = stringResource(R.string.vibra_settings_remove_all_downloads),
                        enabled = !isBusy && downloadBytes > 0L,
                        onClick = { showRemoveDownloadsConfirm = true },
                    )
                }
            }
        }
    }
}

/**
 * Figma-exact Storage Overview Card (`05 · Settings / Downloads`, Node 59222:5540):
 * - Header: `24 sp SemiBold` total + `14 sp 60%` "used by vibra"
 * - Segmented 10 dp bar (`r = 5 dp`): Downloads `#FFFFFF 95%`, gap 2 dp, Cache `#FFFFFF 45%`, track `#FFFFFF 10%`
 * - Legend: 3 dots (8 dp) with `12.5 sp 70%` labels
 */
@Composable
private fun DownloadsStorageOverviewCard(
    totalUsed: String,
    downloadsBytes: Long,
    cacheBytes: Long,
    freeBytes: Long,
) {
    val colors = VibraTheme.colors
    val totalSpace = (downloadsBytes + cacheBytes + freeBytes).coerceAtLeast(1L)
    val downloadsFraction = (downloadsBytes.toFloat() / totalSpace.toFloat()).coerceIn(0f, 1f)
    val cacheFraction = (cacheBytes.toFloat() / totalSpace.toFloat()).coerceIn(0f, (1f - downloadsFraction).coerceAtLeast(0f))
    // Keep tiny non-zero segments visually perceptible without distorting larger allocations
    val displayDl = if (downloadsBytes > 0L) downloadsFraction.coerceAtLeast(0.03f) else 0f
    val displayCache = if (cacheBytes > 0L) cacheFraction.coerceAtLeast(0.02f).coerceAtMost((1f - displayDl).coerceAtLeast(0f)) else 0f
    val displayFree = (1f - displayDl - displayCache).coerceAtLeast(0f)

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(VibraSettingsTokens.CardShape)
                .background(colors.surface, VibraSettingsTokens.CardShape)
                .border(1.dp, colors.surfaceStroke, VibraSettingsTokens.CardShape)
                .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = totalUsed,
                style =
                    TextStyle(
                        fontFamily = VibraSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 24.sp,
                        lineHeight = 30.sp,
                    ),
                color = colors.accent,
            )
            Text(
                text = stringResource(R.string.vibra_settings_used_by_vibra),
                style = VibraSettingsTokens.RowValueStyle,
                color = colors.muted,
                modifier = Modifier.padding(bottom = 3.dp),
            )
        }

        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(VibraShapes.Pill)
                    .background(colors.accent.copy(alpha = 0.10f)),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (displayDl > 0f) {
                Box(
                    modifier =
                        Modifier
                            .weight(displayDl)
                            .fillMaxHeight()
                            .background(colors.accent.copy(alpha = 0.95f)),
                )
            }
            if (displayCache > 0f) {
                Box(
                    modifier =
                        Modifier
                            .weight(displayCache)
                            .fillMaxHeight()
                            .background(colors.accent.copy(alpha = 0.45f)),
                )
            }
            if (displayFree > 0f) {
                Spacer(modifier = Modifier.weight(displayFree))
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StorageLegendDot(
                color = colors.accent.copy(alpha = 0.95f),
                text = stringResource(R.string.vibra_settings_legend_downloads, formatFileSize(downloadsBytes)),
                modifier = Modifier.weight(1f, fill = false),
            )
            StorageLegendDot(
                color = colors.accent.copy(alpha = 0.45f),
                text = stringResource(R.string.vibra_settings_legend_cache, formatFileSize(cacheBytes)),
                modifier = Modifier.weight(1f, fill = false),
            )
            StorageLegendDot(
                color = colors.accent.copy(alpha = 0.14f),
                text = stringResource(R.string.vibra_settings_legend_free, formatFileSize(freeBytes)),
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

@Composable
private fun StorageLegendDot(
    color: Color,
    text: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(color),
        )
        Text(
            text = text,
            style =
                TextStyle(
                    fontFamily = VibraSans,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp,
                    lineHeight = 15.sp,
                ),
            color = VibraTheme.colors.accent.copy(alpha = 0.70f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun formatCacheLimitMb(mb: Int): String =
    when {
        mb < 0 -> stringResource(R.string.unlimited)
        mb == 0 -> stringResource(R.string.disable)
        mb >= 1024 -> "${mb / 1024} GB"
        else -> "$mb MB"
    }
