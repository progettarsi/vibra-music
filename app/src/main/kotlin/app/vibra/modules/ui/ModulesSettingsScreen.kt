/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.modules.core.ExternalCatalogTrack
import app.vibra.modules.core.FormatDetector
import app.vibra.modules.core.InstalledModuleEntry
import app.vibra.modules.core.ModuleCapability
import app.vibra.modules.core.ModuleEcosystem
import app.vibra.modules.core.ModuleHealth
import app.vibra.modules.core.VibraModuleRegistry
import app.vibra.modules.mochy.MochyDexLoader
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.clickable
import app.vibra.ui.theme.adaptiveRoundedCornerShape
import coil3.compose.AsyncImage
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.ui.component.EnginePageTopBar
import moe.rukamori.archivetune.ui.component.IconButton
import moe.rukamori.archivetune.ui.screens.settings.SettingsDimensions
import moe.rukamori.archivetune.ui.utils.backToMain

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModulesSettingsScreen(
    navController: NavController,
    viewModel: ModulesViewModel = hiltViewModel(),
) {
    val haptics = rememberVibraHaptics()
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    val playbackOrder by viewModel.playbackOrder.collectAsStateWithLifecycle()
    val youtubeEnabled by viewModel.youtubeEnabled.collectAsStateWithLifecycle()
    val separateDownloadOrder by viewModel.separateDownloadOrder.collectAsStateWithLifecycle()
    val lastRouteNotes by viewModel.lastRouteNotes.collectAsStateWithLifecycle()
    val addState by viewModel.addState.collectAsStateWithLifecycle()

    var showAddSheet by remember { mutableStateOf(false) }

    val zipPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            showAddSheet = true
            viewModel.inspectZip(uri)
        }
    }

    val audioModulesById = remember(entries) {
        entries.filter { ModuleCapability.AUDIO_SOURCE in it.module.capabilities }.associateBy { it.id }
    }
    val orderedAudioIds = remember(playbackOrder, audioModulesById) {
        playbackOrder.filter { it == VibraModuleRegistry.YOUTUBE_ID || it in audioModulesById }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            EnginePageTopBar(
                title = stringResource(R.string.vibra_modules_title),
                navigationIcon = {
                    IconButton(
                        onClick = navController::navigateUp,
                        onLongClick = navController::backToMain,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.arrow_back),
                            contentDescription = stringResource(R.string.back_button_desc),
                        )
                    }
                },
            )
        },
        bottomBar = {
            // Primary action lives in the bottom thumb zone per DESIGN.md.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(
                        LocalPlayerAwareWindowInsets.current.only(
                            WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
                        ),
                    )
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Button(
                    onClick = {
                        haptics.press()
                        viewModel.resetAddState()
                        showAddSheet = true
                    },
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp),
                ) {
                    Icon(painterResource(R.drawable.add), contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.vibra_modules_add), fontWeight = FontWeight.SemiBold)
                }
            }
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = innerPadding.calculateTopPadding() + 8.dp,
                bottom = innerPadding.calculateBottomPadding() + 24.dp,
                start = SettingsDimensions.ScreenHorizontalPadding,
                end = SettingsDimensions.ScreenHorizontalPadding,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (audioModulesById.isNotEmpty()) {
                item(key = "priority_header") {
                    SectionHeading(
                        title = stringResource(R.string.vibra_modules_priority_title),
                        subtitle = stringResource(R.string.vibra_modules_priority_desc),
                    )
                }

                itemsIndexed(
                    items = orderedAudioIds,
                    key = { _, id -> "prio_$id" },
                ) { index, id ->
                    val isYoutube = id == VibraModuleRegistry.YOUTUBE_ID
                    val name = if (isYoutube) "YouTube Music" else audioModulesById[id]?.module?.info?.name ?: id
                    PriorityRow(
                        name = name,
                        isYoutube = isYoutube,
                        youtubeEnabled = youtubeEnabled,
                        canMoveUp = index > 0,
                        canMoveDown = index < orderedAudioIds.lastIndex,
                        onMoveUp = {
                            haptics.tick()
                            val mutable = orderedAudioIds.toMutableList()
                            val prev = mutable[index - 1]
                            mutable[index - 1] = mutable[index]
                            mutable[index] = prev
                            viewModel.setPlaybackOrder(mutable)
                        },
                        onMoveDown = {
                            haptics.tick()
                            val mutable = orderedAudioIds.toMutableList()
                            val next = mutable[index + 1]
                            mutable[index + 1] = mutable[index]
                            mutable[index] = next
                            viewModel.setPlaybackOrder(mutable)
                        },
                        onToggleYoutube = { enabled ->
                            haptics.toggle(enabled)
                            viewModel.setYouTubeEnabled(enabled)
                        },
                    )
                }

                item(key = "dl_order_toggle") {
                    Surface(
                        shape = adaptiveRoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.vibra_modules_separate_download_order),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            Switch(
                                checked = separateDownloadOrder,
                                onCheckedChange = {
                                    haptics.toggle(it)
                                    viewModel.setSeparateDownloadOrder(it)
                                },
                            )
                        }
                    }
                }
            }

            item(key = "installed_header") {
                Spacer(Modifier.height(4.dp))
                SectionHeading(
                    title = stringResource(R.string.vibra_modules_installed_title),
                    subtitle = null,
                )
            }

            if (entries.isEmpty()) {
                item(key = "empty_modules") {
                    Surface(
                        shape = adaptiveRoundedCornerShape(24.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.discover_tune),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(32.dp),
                            )
                            Text(
                                text = stringResource(R.string.vibra_modules_empty_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = stringResource(R.string.vibra_modules_empty_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                items(entries, key = { "mod_${it.id}" }) { entry ->
                    InstalledModuleCard(
                        entry = entry,
                        routeNote = lastRouteNotes[entry.id],
                        onOpen = {
                            haptics.press()
                            navController.navigate("settings/modules/${Uri.encode(entry.id)}")
                        },
                        onToggle = { enabled ->
                            haptics.toggle(enabled)
                            viewModel.setEnabled(entry.id, enabled)
                        },
                    )
                }
            }
        }
    }

    if (showAddSheet) {
        AddModuleSheet(
            state = addState,
            onDismiss = {
                showAddSheet = false
                viewModel.resetAddState()
            },
            onCheckUrl = { url ->
                haptics.press()
                viewModel.inspectUrl(url)
            },
            onPickZip = {
                haptics.press()
                zipPicker.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
            },
            onInstall = { detection ->
                haptics.confirm()
                viewModel.confirmInstall(detection)
            },
            onInstalledDone = {
                showAddSheet = false
                viewModel.resetAddState()
            },
        )
    }
}

@Composable
private fun SectionHeading(title: String, subtitle: String?) {
    Column(
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PriorityRow(
    name: String,
    isYoutube: Boolean,
    youtubeEnabled: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onToggleYoutube: (Boolean) -> Unit,
) {
    Surface(
        shape = adaptiveRoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(if (isYoutube) R.drawable.music_note else R.drawable.tune),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (isYoutube) {
                Switch(checked = youtubeEnabled, onCheckedChange = onToggleYoutube)
                Spacer(Modifier.width(4.dp))
            }
            IconButton(onClick = onMoveUp, onLongClick = {}, enabled = canMoveUp) {
                Icon(painterResource(R.drawable.arrow_upward), contentDescription = null, modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onMoveDown, onLongClick = {}, enabled = canMoveDown) {
                Icon(painterResource(R.drawable.arrow_downward), contentDescription = null, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun InstalledModuleCard(
    entry: InstalledModuleEntry,
    routeNote: String?,
    onOpen: () -> Unit,
    onToggle: (Boolean) -> Unit,
) {
    val ecosystemLabel = when (entry.module.info.ecosystem) {
        ModuleEcosystem.MOCHY_CODE -> "Mochy Code"
        ModuleEcosystem.MOCHY_WEB -> "Mochy Web"
        ModuleEcosystem.BITCHORD_ADDON -> "BitChord Addon"
        ModuleEcosystem.BITCHORD_QUICKJS -> "BitChord JS"
    }
    val statusText = when (val h = entry.health) {
        is ModuleHealth.Ok -> h.detail ?: stringResource(R.string.vibra_modules_status_ready)
        ModuleHealth.SignInRequired -> stringResource(R.string.vibra_modules_status_signin)
        is ModuleHealth.Expired -> h.reason
        is ModuleHealth.Unreachable -> h.reason
        is ModuleHealth.Rejected -> h.reason
        ModuleHealth.BitChordExclusiveAuth -> stringResource(R.string.vibra_modules_status_bitchord_auth)
        ModuleHealth.BlockedUiOnly -> stringResource(R.string.vibra_modules_ui_blocked_short)
        ModuleHealth.BlockedAudioFxOnly -> "Audio FX blocked"
    }

    Surface(
        shape = adaptiveRoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(adaptiveRoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                val iconUrl = entry.module.info.iconUrl
                if (!iconUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = iconUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        painter = painterResource(R.drawable.discover_tune),
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }

            Spacer(Modifier.width(12.dp))

            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = entry.module.info.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "$ecosystemLabel · $statusText",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (entry.health.isUsable) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!routeNote.isNullOrBlank()) {
                    Text(
                        text = routeNote,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Switch(checked = entry.enabled, onCheckedChange = onToggle)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddModuleSheet(
    state: AddModuleState,
    onDismiss: () -> Unit,
    onCheckUrl: (String) -> Unit,
    onPickZip: () -> Unit,
    onInstall: (FormatDetector.DetectionResult) -> Unit,
    onInstalledDone: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var urlInput by remember { mutableStateOf("") }

    if (state is AddModuleState.Installed) {
        onInstalledDone()
        return
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(R.string.vibra_modules_add),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = stringResource(R.string.vibra_modules_add_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            OutlinedTextField(
                value = urlInput,
                onValueChange = { urlInput = it },
                singleLine = true,
                placeholder = { Text("https://…") },
                modifier = Modifier.fillMaxWidth(),
                shape = adaptiveRoundedCornerShape(16.dp),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onPickZip,
                    shape = CircleShape,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.vibra_modules_import_zip), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Button(
                    onClick = { onCheckUrl(urlInput) },
                    enabled = urlInput.isNotBlank() && state !is AddModuleState.Checking,
                    shape = CircleShape,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.vibra_modules_check), maxLines = 1)
                }
            }

            AnimatedVisibility(visible = state is AddModuleState.Checking) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    VibraLoadingIndicator(modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.loading), style = MaterialTheme.typography.bodyMedium)
                }
            }

            if (state is AddModuleState.Error) {
                Surface(
                    shape = adaptiveRoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = state.message,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }

            if (state is AddModuleState.Preview) {
                PreviewConfirmationCard(
                    detection = state.detection,
                    onInstall = { onInstall(state.detection) },
                )
            }
        }
    }
}

@Composable
private fun PreviewConfirmationCard(
    detection: FormatDetector.DetectionResult,
    onInstall: () -> Unit,
) {
    Surface(
        shape = adaptiveRoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, adaptiveRoundedCornerShape(20.dp)),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when (detection) {
                is FormatDetector.DetectionResult.ReadyHttp -> {
                    Text(detection.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        text = "v${detection.version} · ${detection.capabilities.joinToString(", ") { it.name }}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (detection.strippedUi != null) {
                        Text(
                            text = stringResource(R.string.vibra_modules_ui_stripped_notice),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                    if (detection.bitchordAuthRequired) {
                        Text(
                            text = stringResource(R.string.vibra_modules_status_bitchord_auth),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                is FormatDetector.DetectionResult.ReadyQuickJsIndex -> {
                    Text(detection.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        text = "QuickJS Index · ${detection.moduleCount} modules",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                is FormatDetector.DetectionResult.ReadyMochyCode -> {
                    Text(detection.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        text = "v${detection.version} · ${detection.inspectedApk.packageName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Surface(
                        shape = adaptiveRoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = stringResource(R.string.vibra_modules_dex_warning),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "Entry: ${detection.inspectedApk.entryClass}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                text = "SHA-256: ${MochyDexLoader.formatFingerprint(detection.inspectedApk.certSha256)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (detection.strippedUi != null) {
                        Text(
                            text = stringResource(R.string.vibra_modules_ui_stripped_notice),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                }
                else -> Unit
            }

            Button(
                onClick = onInstall,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.vibra_modules_install), fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** Row used inside OnlineSearchResult for direct external catalog search hits. */
@Composable
fun ExternalCatalogTrackRow(
    track: ExternalCatalogTrack,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(50.dp)
                .clip(adaptiveRoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer),
            contentAlignment = Alignment.Center,
        ) {
            if (!track.artworkUrl.isNullOrBlank()) {
                AsyncImage(
                    model = track.artworkUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(painterResource(R.drawable.music_note), contentDescription = null, modifier = Modifier.size(22.dp))
            }
        }

        Spacer(Modifier.width(12.dp))

        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = listOfNotNull(
                track.artist.ifBlank { null },
                track.moduleName.ifBlank { null },
                track.qualityLabel.ifBlank { null },
            ).joinToString(" · ")
            Text(
                text = meta,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
