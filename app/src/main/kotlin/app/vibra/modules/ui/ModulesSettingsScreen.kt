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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import app.vibra.ui.theme.VibraShapes
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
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
import app.vibra.ui.components.VibraDialogButton
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.components.vibraOutlinedTextFieldColors
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.settings.VibraSettingsActionButton
import app.vibra.ui.settings.VibraSettingsCard
import app.vibra.ui.settings.VibraSettingsFooterNote
import app.vibra.ui.settings.VibraSettingsInfoBanner
import app.vibra.ui.settings.VibraSettingsModalSheet
import app.vibra.ui.settings.VibraSettingsScaffold
import app.vibra.ui.settings.VibraSettingsSectionHeader
import app.vibra.ui.settings.VibraSettingsSwitch
import app.vibra.ui.settings.VibraSettingsSwitchRow
import app.vibra.ui.settings.VibraSettingsTokens
import app.vibra.ui.theme.LocalVibraContentSurfaceTint
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraTheme
import app.vibra.ui.theme.resolveContentGlassColor
import app.vibra.ui.theme.resolveContentGlassStroke
import coil3.compose.AsyncImage
import moe.rukamori.archivetune.R

@Composable
fun ModulesSettingsScreen(
    navController: NavController,
    viewModel: ModulesViewModel = hiltViewModel(),
) {
    val haptics = rememberVibraHaptics()
    val colors = VibraTheme.colors
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    val playbackOrder by viewModel.playbackOrder.collectAsStateWithLifecycle()
    val youtubeEnabled by viewModel.youtubeEnabled.collectAsStateWithLifecycle()
    val separateDownloadOrder by viewModel.separateDownloadOrder.collectAsStateWithLifecycle()
    val lastRouteNotes by viewModel.lastRouteNotes.collectAsStateWithLifecycle()
    val mochyPlayerModsEnabled by viewModel.mochyPlayerModsEnabled.collectAsStateWithLifecycle()
    val addState by viewModel.addState.collectAsStateWithLifecycle()

    var showAddSheet by rememberSaveable { mutableStateOf(false) }

    val zipPicker =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocument(),
        ) { uri: Uri? ->
            if (uri != null) {
                showAddSheet = true
                viewModel.inspectZip(uri)
            }
        }

    val priorityAudioModulesById =
        remember(entries) {
            entries
                .filter {
                    ModuleCapability.AUDIO_SOURCE in it.module.capabilities &&
                        VibraModuleRegistry.shouldSlotAudioModule(it.origin, it.enabled)
                }
                .associateBy { it.id }
        }
    val orderedAudioIds =
        remember(playbackOrder, priorityAudioModulesById) {
            playbackOrder.filter { it == VibraModuleRegistry.YOUTUBE_ID || it in priorityAudioModulesById }
        }

    if (showAddSheet) {
        AddModuleSheet(
            state = addState,
            mochyPlayerModsEnabled = mochyPlayerModsEnabled,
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
            onOpenAdvancedSettings = {
                showAddSheet = false
                viewModel.resetAddState()
                navController.navigate("settings/advanced")
            },
        )
    }

    VibraSettingsScaffold(
        title = stringResource(R.string.vibra_modules_title),
        onBack = navController::navigateUp,
    ) {
        if (priorityAudioModulesById.isNotEmpty()) {
            item(key = "priority_section", contentType = "section") {
                VibraSettingsSectionHeader(
                    title = stringResource(R.string.vibra_modules_priority_title),
                    topPadding = 2.dp,
                )
                VibraSettingsCard {
                    orderedAudioIds.forEachIndexed { index, id ->
                        val isYoutube = id == VibraModuleRegistry.YOUTUBE_ID
                        val name = if (isYoutube) "YouTube Music" else priorityAudioModulesById[id]?.module?.info?.name ?: id
                        row {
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
                    }
                    row {
                        VibraSettingsSwitchRow(
                            title = stringResource(R.string.vibra_modules_separate_download_order),
                            checked = separateDownloadOrder,
                            onCheckedChange = viewModel::setSeparateDownloadOrder,
                        )
                    }
                }
                VibraSettingsFooterNote(text = stringResource(R.string.vibra_modules_priority_desc))
            }
        }

        item(key = "installed_section", contentType = "section") {
            VibraSettingsSectionHeader(
                title = stringResource(R.string.vibra_modules_installed_title),
                topPadding = if (priorityAudioModulesById.isEmpty()) 2.dp else VibraSettingsTokens.SectionTopSpacing,
            )
            if (entries.isEmpty()) {
                val screenTint = LocalVibraContentSurfaceTint.current
                val emptyFill = resolveContentGlassColor(colors.contentGlassFallback, screenTint)
                val emptyStroke = resolveContentGlassStroke(colors.surfaceStroke, screenTint)
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(VibraSettingsTokens.CardShape)
                            .background(emptyFill, VibraSettingsTokens.CardShape)
                            .then(
                                if (emptyStroke.alpha > 0f) {
                                    Modifier.border(1.dp, emptyStroke, VibraSettingsTokens.CardShape)
                                } else {
                                    Modifier
                                },
                            ).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        painter = painterResource(VibraIcons.Tuning),
                        contentDescription = null,
                        tint = colors.muted,
                        modifier = Modifier.size(30.dp),
                    )
                    Text(
                        text = stringResource(R.string.vibra_modules_empty_title),
                        style = VibraSettingsTokens.RowTitleStyle,
                        color = colors.accent,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = stringResource(R.string.vibra_modules_empty_desc),
                        style = VibraSettingsTokens.RowSubtitleStyle,
                        color = colors.muted,
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                val hasDisabledSkinModules =
                    !mochyPlayerModsEnabled &&
                        entries.any { it.module.info.ecosystem == ModuleEcosystem.MOCHY_SKIN }
                if (hasDisabledSkinModules) {
                    VibraSettingsInfoBanner(
                        text = stringResource(R.string.vibra_modules_skin_beta_off_banner),
                        isError = false,
                        modifier =
                            Modifier
                                .padding(bottom = 12.dp)
                                .clickable { navController.navigate("settings/advanced") },
                    )
                }
                VibraSettingsCard {
                    entries.forEach { entry ->
                        row {
                            InstalledModuleRow(
                                entry = entry,
                                mochyPlayerModsEnabled = mochyPlayerModsEnabled,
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
        }

        item(key = "add_module_cta", contentType = "action") {
            Spacer(Modifier.height(18.dp))
            VibraSettingsActionButton(
                text = stringResource(R.string.vibra_modules_add),
                iconRes = VibraIcons.AddCircle,
                primary = true,
                onClick = {
                    viewModel.resetAddState()
                    showAddSheet = true
                },
                modifier = Modifier.fillMaxWidth(),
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
    val colors = VibraTheme.colors
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            painter = painterResource(if (isYoutube) VibraIcons.MusicNote else VibraIcons.Tuning),
            contentDescription = null,
            tint = colors.accent.copy(alpha = 0.90f),
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = name,
            style = VibraSettingsTokens.RowTitleStyle,
            color = colors.accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (isYoutube) {
            VibraSettingsSwitch(
                checked = youtubeEnabled,
                onCheckedChange = onToggleYoutube,
            )
        }
        Box(
            modifier =
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .alpha(if (canMoveUp) 1f else 0.30f)
                    .clickable(enabled = canMoveUp, onClick = onMoveUp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(VibraIcons.ChevronDown),
                contentDescription = null,
                tint = colors.accent,
                modifier =
                    Modifier
                        .size(18.dp)
                        .graphicsLayer { rotationZ = 180f },
            )
        }
        Box(
            modifier =
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .alpha(if (canMoveDown) 1f else 0.30f)
                    .clickable(enabled = canMoveDown, onClick = onMoveDown),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(VibraIcons.ChevronDown),
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun InstalledModuleRow(
    entry: InstalledModuleEntry,
    mochyPlayerModsEnabled: Boolean,
    routeNote: String?,
    onOpen: () -> Unit,
    onToggle: (Boolean) -> Unit,
) {
    val colors = VibraTheme.colors
    val isBetaGatedSkin = entry.module.info.ecosystem == ModuleEcosystem.MOCHY_SKIN && !mochyPlayerModsEnabled
    val ecosystemLabel =
        when (entry.module.info.ecosystem) {
            ModuleEcosystem.MOCHY_CODE -> "Mochy Code"
            ModuleEcosystem.MOCHY_WEB -> "Mochy Web"
            ModuleEcosystem.MOCHY_SKIN -> "Mochy Skin"
            ModuleEcosystem.BITCHORD_ADDON -> "BitChord Addon"
            ModuleEcosystem.BITCHORD_QUICKJS -> "BitChord JS"
            ModuleEcosystem.BUILT_IN -> stringResource(R.string.vibra_modules_origin_builtin)
        }
    val statusText =
        if (isBetaGatedSkin) {
            stringResource(R.string.vibra_modules_skin_beta_off_status)
        } else {
            when (val h = entry.health) {
                is ModuleHealth.Ok -> h.detail ?: stringResource(R.string.vibra_modules_status_ready)
                ModuleHealth.SignInRequired -> stringResource(R.string.vibra_modules_status_signin)
                is ModuleHealth.Expired -> h.reason
                is ModuleHealth.Unreachable -> h.reason
                is ModuleHealth.Rejected -> h.reason
                ModuleHealth.BitChordExclusiveAuth -> stringResource(R.string.vibra_modules_status_bitchord_auth)
                ModuleHealth.BlockedUiOnly -> stringResource(R.string.vibra_modules_ui_blocked_short)
                ModuleHealth.BlockedAudioFxOnly -> stringResource(R.string.vibra_modules_audio_fx_blocked)
            }
        }

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpen)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .size(42.dp)
                    .clip(VibraShapes.Small)
                    .background(colors.badgeFill),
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
                    painter = painterResource(VibraIcons.Tuning),
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = entry.module.info.name,
                style = VibraSettingsTokens.RowTitleStyle,
                color = colors.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "$ecosystemLabel · $statusText",
                style = VibraSettingsTokens.RowSubtitleStyle,
                color = if (entry.health.isUsable) colors.muted else colors.danger,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!routeNote.isNullOrBlank()) {
                Text(
                    text = routeNote,
                    style = VibraSettingsTokens.FooterNoteStyle,
                    color = colors.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        VibraSettingsSwitch(
            checked = if (isBetaGatedSkin) false else entry.enabled,
            enabled = !isBetaGatedSkin,
            onCheckedChange = onToggle,
        )
    }
}

@Composable
private fun AddModuleSheet(
    state: AddModuleState,
    mochyPlayerModsEnabled: Boolean,
    onDismiss: () -> Unit,
    onCheckUrl: (String) -> Unit,
    onPickZip: () -> Unit,
    onInstall: (FormatDetector.DetectionResult) -> Unit,
    onInstalledDone: () -> Unit,
    onOpenAdvancedSettings: () -> Unit,
) {
    var urlInput by remember { mutableStateOf("") }

    LaunchedEffect(state) {
        if (state is AddModuleState.Installed) {
            onInstalledDone()
        }
    }
    if (state is AddModuleState.Installed) return

    if (state is AddModuleState.InstalledDisabledBeta) {
        VibraSettingsModalSheet(
            id = "add_module_sheet_beta_disabled",
            title = stringResource(R.string.vibra_modules_skin_beta_off_installed_title),
            onDismiss = onInstalledDone,
            scrollable = false,
            footer = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    VibraDialogButton(
                        onClick = onOpenAdvancedSettings,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            stringResource(R.string.vibra_modules_open_advanced_settings),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    VibraDialogButton(
                        onClick = onInstalledDone,
                        primary = true,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(android.R.string.ok), maxLines = 1)
                    }
                }
            },
        ) {
            VibraSettingsInfoBanner(
                text = stringResource(R.string.vibra_modules_skin_beta_off_installed_body, state.moduleName),
                isError = true,
            )
        }
        return
    }

    VibraSettingsModalSheet(
        id = "add_module_sheet",
        title = stringResource(R.string.vibra_modules_add),
        subtitle = stringResource(R.string.vibra_modules_add_hint),
        onDismiss = onDismiss,
        scrollable = true,
        footer = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                VibraDialogButton(
                    onClick = onPickZip,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        stringResource(R.string.vibra_modules_import_zip),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                VibraDialogButton(
                    onClick = { onCheckUrl(urlInput) },
                    primary = true,
                    enabled = urlInput.isNotBlank() && state !is AddModuleState.Checking,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.vibra_modules_check), maxLines = 1)
                }
            }
        },
    ) {
        OutlinedTextField(
            value = urlInput,
            onValueChange = { urlInput = it },
            singleLine = true,
            placeholder = { Text("https://…") },
            modifier = Modifier.fillMaxWidth(),
            shape = VibraSettingsTokens.InnerButtonShape,
            colors = vibraOutlinedTextFieldColors(),
        )

        AnimatedVisibility(visible = state is AddModuleState.Checking) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                VibraLoadingIndicator(modifier = Modifier.size(20.dp))
                Text(
                    text = stringResource(R.string.loading),
                    style = VibraSettingsTokens.RowSubtitleStyle,
                    color = VibraTheme.colors.muted,
                )
            }
        }

        if (state is AddModuleState.Error) {
            VibraSettingsInfoBanner(
                text = state.message,
                isError = true,
            )
        }

        if (state is AddModuleState.Preview) {
            PreviewConfirmationCard(
                detection = state.detection,
                mochyPlayerModsEnabled = mochyPlayerModsEnabled,
                onInstall = { onInstall(state.detection) },
            )
        }
    }
}

@Composable
private fun PreviewConfirmationCard(
    detection: FormatDetector.DetectionResult,
    mochyPlayerModsEnabled: Boolean,
    onInstall: () -> Unit,
) {
    val colors = VibraTheme.colors
    val screenTint = LocalVibraContentSurfaceTint.current
    val cardFill = resolveContentGlassColor(colors.contentGlassFallback, screenTint)
    val cardStroke = resolveContentGlassStroke(colors.surfaceStroke, screenTint)
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(VibraSettingsTokens.CardShape)
                .background(cardFill, VibraSettingsTokens.CardShape)
                .then(
                    if (cardStroke.alpha > 0f) {
                        Modifier.border(1.dp, cardStroke, VibraSettingsTokens.CardShape)
                    } else {
                        Modifier
                    },
                ).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        when (detection) {
            is FormatDetector.DetectionResult.ReadyHttp -> {
                Text(detection.name, style = VibraSettingsTokens.RowTitleStyle, color = colors.accent)
                val capLabels = detection.capabilities.map { capabilityLabel(it) }.distinct().joinToString(", ")
                Text(
                    text = "v${detection.version} · $capLabels",
                    style = VibraSettingsTokens.RowSubtitleStyle,
                    color = colors.muted,
                )
                val uiExt = detection.strippedUi
                if (uiExt?.hasDeclarativePlayerSkin == true) {
                    Text(
                        text =
                            if (mochyPlayerModsEnabled) {
                                pluralStringResource(
                                    R.plurals.vibra_player_mochy_skins_count,
                                    uiExt.playerSkins.size,
                                    uiExt.playerSkins.size,
                                )
                            } else {
                                stringResource(R.string.vibra_modules_skin_beta_off_hybrid_note)
                            },
                        style = VibraSettingsTokens.FooterNoteStyle,
                        color = if (mochyPlayerModsEnabled) colors.accent else colors.muted,
                    )
                }
                if (uiExt?.hasIgnoredOrBlockedUi == true) {
                    IgnoredUiDetailsNote(
                        ignoredFeatures = uiExt.ignoredFeatures,
                        rejectedSurfaceCount = uiExt.rejectedSurfaceCount,
                    )
                }
                if (detection.bitchordAuthRequired) {
                    Text(
                        text = stringResource(R.string.vibra_modules_status_bitchord_auth),
                        style = VibraSettingsTokens.FooterNoteStyle,
                        color = colors.danger,
                    )
                }
            }

            is FormatDetector.DetectionResult.ReadyPlayerSkin -> {
                Text(detection.name, style = VibraSettingsTokens.RowTitleStyle, color = colors.accent)
                val skinSummary =
                    pluralStringResource(
                        R.plurals.vibra_player_mochy_skins_count,
                        detection.skins.size,
                        detection.skins.size,
                    )
                Text(
                    text = "v${detection.version} · $skinSummary",
                    style = VibraSettingsTokens.RowSubtitleStyle,
                    color = colors.muted,
                )
                val names = detection.skins.joinToString(", ") { it.displayName.ifBlank { it.id } }
                if (names.isNotBlank()) {
                    Text(
                        text = names,
                        style = VibraSettingsTokens.FooterNoteStyle,
                        color = colors.accent.copy(alpha = 0.85f),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!mochyPlayerModsEnabled) {
                    VibraSettingsInfoBanner(
                        text = stringResource(R.string.vibra_modules_skin_beta_off_preview_warning),
                        isError = true,
                    )
                } else {
                    Text(
                        text = stringResource(R.string.vibra_modules_skin_safe_notice),
                        style = VibraSettingsTokens.FooterNoteStyle,
                        color = colors.muted,
                    )
                }
                if (detection.ignoredFeatures.isNotEmpty() || detection.rejectedSurfaceCount > 0) {
                    IgnoredUiDetailsNote(
                        ignoredFeatures = detection.ignoredFeatures,
                        rejectedSurfaceCount = detection.rejectedSurfaceCount,
                    )
                }
            }

            is FormatDetector.DetectionResult.ReadyQuickJsIndex -> {
                Text(detection.name, style = VibraSettingsTokens.RowTitleStyle, color = colors.accent)
                Text(
                    text = "QuickJS Index · ${detection.moduleCount} modules",
                    style = VibraSettingsTokens.RowSubtitleStyle,
                    color = colors.muted,
                )
            }

            is FormatDetector.DetectionResult.ReadyMochyCode -> {
                Text(detection.name, style = VibraSettingsTokens.RowTitleStyle, color = colors.accent)
                Text(
                    text = "v${detection.version} · ${detection.inspectedApk.packageName}",
                    style = VibraSettingsTokens.RowSubtitleStyle,
                    color = colors.muted,
                )
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(VibraSettingsTokens.InnerButtonShape)
                            .background(colors.accent.copy(alpha = 0.06f), VibraSettingsTokens.InnerButtonShape)
                            .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.vibra_modules_dex_warning),
                        style = VibraSettingsTokens.SectionHeaderStyle,
                        color = colors.accent,
                    )
                    Text(
                        text = "Entry: ${detection.inspectedApk.entryClass}",
                        style = VibraSettingsTokens.RowSubtitleStyle,
                        color = colors.accent.copy(alpha = 0.80f),
                    )
                    Text(
                        text = "SHA-256: ${MochyDexLoader.formatFingerprint(detection.inspectedApk.certSha256)}",
                        style = VibraSettingsTokens.FooterNoteStyle,
                        color = colors.muted,
                    )
                }
                val codeUi = detection.strippedUi
                if (codeUi?.hasDeclarativePlayerSkin == true) {
                    Text(
                        text =
                            if (mochyPlayerModsEnabled) {
                                pluralStringResource(
                                    R.plurals.vibra_player_mochy_skins_count,
                                    codeUi.playerSkins.size,
                                    codeUi.playerSkins.size,
                                )
                            } else {
                                stringResource(R.string.vibra_modules_skin_beta_off_hybrid_note)
                            },
                        style = VibraSettingsTokens.FooterNoteStyle,
                        color = if (mochyPlayerModsEnabled) colors.accent else colors.muted,
                    )
                }
                if (codeUi?.hasIgnoredOrBlockedUi == true) {
                    IgnoredUiDetailsNote(
                        ignoredFeatures = codeUi.ignoredFeatures,
                        rejectedSurfaceCount = codeUi.rejectedSurfaceCount,
                    )
                }
            }

            else -> Unit
        }

        VibraSettingsActionButton(
            text = stringResource(R.string.vibra_modules_install),
            primary = true,
            onClick = onInstall,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun capabilityLabel(capability: ModuleCapability): String =
    when (capability) {
        ModuleCapability.AUDIO_SOURCE -> stringResource(R.string.vibra_modules_cap_audio)
        ModuleCapability.LYRICS -> stringResource(R.string.vibra_modules_cap_lyrics)
        ModuleCapability.METADATA -> stringResource(R.string.vibra_modules_cap_metadata)
        ModuleCapability.ANIMATED_ARTWORK -> stringResource(R.string.canvas_section)
        ModuleCapability.PLAYER_SKIN -> stringResource(R.string.vibra_modules_cap_player_skin)
        ModuleCapability.UI_MODIFICATION,
        ModuleCapability.AUDIO_PROCESSOR -> capability.name
    }

@Composable
private fun IgnoredUiDetailsNote(
    ignoredFeatures: Set<String>,
    rejectedSurfaceCount: Int,
) {
    val colors = VibraTheme.colors
    if (rejectedSurfaceCount > 0) {
        Text(
            text = pluralStringResource(R.plurals.vibra_modules_rejected_surfaces, rejectedSurfaceCount, rejectedSurfaceCount),
            style = VibraSettingsTokens.FooterNoteStyle,
            color = colors.danger,
        )
    }
    if (ignoredFeatures.isNotEmpty()) {
        Text(
            text = stringResource(R.string.vibra_modules_ignored_features, ignoredFeatures.joinToString(", ")),
            style = VibraSettingsTokens.FooterNoteStyle,
            color = colors.muted,
        )
    } else if (rejectedSurfaceCount == 0) {
        Text(
            text = stringResource(R.string.vibra_modules_ui_stripped_notice),
            style = VibraSettingsTokens.FooterNoteStyle,
            color = colors.muted,
        )
    }
}

/** Row used inside OnlineSearchResult for direct external catalog search hits. */
@Composable
fun ExternalCatalogTrackRow(
    track: ExternalCatalogTrack,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VibraTheme.colors
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier
                    .size(50.dp)
                    .clip(VibraShapes.Small)
                    .background(colors.badgeFill),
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
                Icon(
                    painter = painterResource(VibraIcons.MusicNote),
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        Spacer(Modifier.width(12.dp))

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = track.title,
                style = VibraSettingsTokens.RowTitleStyle,
                color = colors.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta =
                listOfNotNull(
                    track.artist.ifBlank { null },
                    track.moduleName.ifBlank { null },
                    track.qualityLabel.ifBlank { null },
                ).joinToString(" · ")
            Text(
                text = meta,
                style = VibraSettingsTokens.RowSubtitleStyle,
                color = colors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
