/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.modules.core.DeclarativePlayerSkinModule
import app.vibra.modules.core.DiagnosticsCapability
import app.vibra.modules.core.ExternalTrackQuery
import app.vibra.modules.core.FieldKind
import app.vibra.modules.core.ModuleHealth
import app.vibra.modules.core.ModuleOrigin
import app.vibra.modules.core.ServerListCapability
import app.vibra.modules.core.SignInCapability
import app.vibra.modules.core.VibraModuleRegistry
import app.vibra.modules.mochy.ModuleSignInActivity
import app.vibra.modules.mochy.MochyDexLoader
import app.vibra.modules.security.ModuleUrlGuard
import app.vibra.ui.player.localizedSubtitle
import app.vibra.ui.components.ConfirmSeverity
import app.vibra.ui.components.VibraChip
import app.vibra.ui.components.VibraConfirmDialog
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.components.vibraOutlinedTextFieldColors
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.settings.VibraSettingsActionButton
import app.vibra.ui.settings.VibraSettingsCard
import app.vibra.ui.settings.VibraSettingsInfoBanner
import app.vibra.ui.settings.VibraSettingsRow
import app.vibra.ui.settings.VibraSettingsScaffold
import app.vibra.ui.settings.VibraSettingsSectionHeader
import app.vibra.ui.settings.VibraSettingsSliderRow
import app.vibra.ui.settings.VibraSettingsSwitchRow
import app.vibra.ui.settings.VibraSettingsTokens
import app.vibra.ui.theme.LocalVibraContentSurfaceTint
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraTheme
import app.vibra.ui.theme.resolveContentGlassColor
import app.vibra.ui.theme.resolveContentGlassStroke
import moe.rukamori.archivetune.R

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ModuleDetailScreen(
    navController: NavController,
    moduleId: String,
    viewModel: ModulesViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val haptics = rememberVibraHaptics()
    val colors = VibraTheme.colors
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    val lastRouteNotes by viewModel.lastRouteNotes.collectAsStateWithLifecycle()
    val allSkinSettings by viewModel.skinSettings.collectAsStateWithLifecycle()
    val mochyPlayerModsEnabled by viewModel.mochyPlayerModsEnabled.collectAsStateWithLifecycle()
    val diagnosticSteps by viewModel.diagnosticSteps.collectAsStateWithLifecycle()
    val isDiagnosing by viewModel.isDiagnosing.collectAsStateWithLifecycle()

    val entry = entries.firstOrNull { it.id == moduleId }
    if (entry == null) {
        VibraSettingsScaffold(
            title = stringResource(R.string.vibra_modules_title),
            onBack = navController::navigateUp,
        ) {
            item(key = "not_found") {
                VibraSettingsInfoBanner(
                    text = stringResource(R.string.vibra_modules_not_found),
                    isError = false,
                )
            }
        }
        return
    }

    var showRemoveConfirm by rememberSaveable { mutableStateOf(false) }
    var serverInput by remember { mutableStateOf("") }
    var serverError by remember { mutableStateOf<String?>(null) }

    val signInLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.StartActivityForResult(),
        ) {
            viewModel.refresh()
            viewModel.verifyHealth(moduleId)
        }

    val mod = entry.module
    val signInCap = mod as? SignInCapability
    val serverCap = mod as? ServerListCapability
    val diagCap = mod as? DiagnosticsCapability
    val providedSkins =
        remember(entry, moduleId) {
            (mod as? DeclarativePlayerSkinModule)?.skins ?: viewModel.skinsForModule(moduleId)
        }

    if (showRemoveConfirm) {
        VibraConfirmDialog(
            title = stringResource(R.string.vibra_modules_remove),
            body = stringResource(R.string.vibra_modules_remove_confirm, mod.info.name),
            confirmLabel = stringResource(R.string.vibra_modules_remove),
            severity = ConfirmSeverity.Destructive,
            onConfirm = {
                haptics.confirm()
                showRemoveConfirm = false
                viewModel.remove(moduleId)
                navController.navigateUp()
            },
            onDismiss = { showRemoveConfirm = false },
        )
    }

    VibraSettingsScaffold(
        title = mod.info.name,
        onBack = navController::navigateUp,
    ) {
        item(key = "header", contentType = "summary") {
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
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val author = mod.info.author?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                Text(
                    text = "v${mod.info.version}$author",
                    style = VibraSettingsTokens.RowValueStyle,
                    color = colors.muted,
                )
                if (mod.info.description.isNotBlank()) {
                    Text(
                        text = mod.info.description,
                        style = VibraSettingsTokens.RowSubtitleStyle,
                        color = colors.accent.copy(alpha = 0.86f),
                    )
                }
                val originDesc =
                    when (val o = entry.origin) {
                        is ModuleOrigin.BuiltIn -> stringResource(R.string.vibra_modules_origin_builtin)
                        is ModuleOrigin.WebUrl -> ModuleUrlGuard.redactUrl(o.baseUrl)
                        is ModuleOrigin.QuickJsIndex -> ModuleUrlGuard.redactUrl(o.indexUrl)
                        is ModuleOrigin.MochyCodeZip ->
                            "${o.fileName} (${MochyDexLoader.formatFingerprint(o.certSha256).take(23)}…)"
                        is ModuleOrigin.MochySkinZip -> o.fileName
                        is ModuleOrigin.GitHubRelease -> "github.com/${o.owner}/${o.repo} (${o.tag})"
                    }
                Text(
                    text = originDesc,
                    style = VibraSettingsTokens.FooterNoteStyle,
                    color = colors.secondary,
                )

                lastRouteNotes[moduleId]?.takeIf { it.isNotBlank() }?.let { note ->
                    Text(
                        text = note,
                        style = VibraSettingsTokens.RowSubtitleStyle,
                        color = colors.accent,
                    )
                }

                val skinMod = mod as? DeclarativePlayerSkinModule
                if (skinMod != null && skinMod.ignoredFeatures.isNotEmpty()) {
                    Text(
                        text =
                            stringResource(
                                R.string.vibra_modules_ignored_features,
                                skinMod.ignoredFeatures.joinToString(", "),
                            ),
                        style = VibraSettingsTokens.FooterNoteStyle,
                        color = colors.muted,
                    )
                } else if (entry.uiStripped) {
                    Text(
                        text = stringResource(R.string.vibra_modules_ui_stripped_notice),
                        style = VibraSettingsTokens.FooterNoteStyle,
                        color = colors.muted,
                    )
                }
            }
        }

        val isBetaGatedSkinModule = mod is DeclarativePlayerSkinModule && !mochyPlayerModsEnabled
        if (isBetaGatedSkinModule) {
            item(key = "beta_gate_notice", contentType = "notice") {
                Spacer(Modifier.height(12.dp))
                VibraSettingsInfoBanner(
                    title = stringResource(R.string.vibra_modules_skin_beta_off_installed_title),
                    text = stringResource(R.string.vibra_modules_skin_beta_off_banner),
                    isError = true,
                )
                Spacer(Modifier.height(10.dp))
                VibraSettingsActionButton(
                    text = stringResource(R.string.vibra_modules_open_advanced_settings),
                    primary = false,
                    onClick = {
                        haptics.press()
                        navController.navigate("settings/advanced")
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        if (providedSkins.isNotEmpty() && mochyPlayerModsEnabled) {
            item(key = "player_skins", contentType = "section") {
                VibraSettingsSectionHeader(title = stringResource(R.string.vibra_player_mochy_mods_title))
                VibraSettingsCard {
                    providedSkins.forEach { skin ->
                        row {
                            VibraSettingsRow(
                                title = skin.displayName.ifBlank { skin.id },
                                subtitle = skin.localizedSubtitle(),
                                showChevron = false,
                                onClick = {
                                    haptics.press()
                                    navController.navigate("settings/appearance")
                                },
                            )
                        }
                    }
                    row {
                        VibraSettingsRow(
                            title = stringResource(R.string.vibra_modules_open_appearance),
                            iconRes = VibraIcons.PaletteOutline,
                            onClick = {
                                haptics.press()
                                navController.navigate("settings/appearance")
                            },
                        )
                    }
                }
            }
        }

        if (signInCap?.signInSpec != null) {
            item(key = "account", contentType = "section") {
                VibraSettingsSectionHeader(title = stringResource(R.string.account))
                VibraSettingsCard(hasLeadingIcons = true) {
                    row {
                        val statusLabel =
                            when (val h = entry.health) {
                                is ModuleHealth.Ok -> h.detail ?: stringResource(R.string.vibra_modules_status_ready)
                                is ModuleHealth.Expired -> h.reason
                                else -> stringResource(R.string.vibra_modules_status_signin)
                            }
                        val isSignedIn = entry.health is ModuleHealth.Ok
                        VibraSettingsRow(
                            title =
                                if (isSignedIn) {
                                    stringResource(R.string.vibra_modules_sign_out)
                                } else {
                                    stringResource(R.string.login)
                                },
                            subtitle = statusLabel,
                            iconRes = if (isSignedIn) VibraIcons.UserPlus else VibraIcons.Login,
                            showChevron = false,
                            onClick = {
                                if (isSignedIn) {
                                    viewModel.signOut(moduleId)
                                } else {
                                    signInLauncher.launch(ModuleSignInActivity.intent(context, moduleId))
                                }
                            },
                        )
                    }
                }
            }
        }

        if (mod.choices.isNotEmpty()) {
            item(key = "choices", contentType = "section") {
                val screenTint = LocalVibraContentSurfaceTint.current
                val cardFill = resolveContentGlassColor(colors.contentGlassFallback, screenTint)
                val cardStroke = resolveContentGlassStroke(colors.surfaceStroke, screenTint)
                VibraSettingsSectionHeader(title = stringResource(R.string.options))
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
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    mod.choices.forEach { choice ->
                        Text(
                            text = choice.label,
                            style = VibraSettingsTokens.RowTitleStyle,
                            color = colors.accent,
                        )
                        val current = entry.picks[choice.id] ?: choice.options.firstOrNull()?.id
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            choice.options.forEach { opt ->
                                VibraChip(
                                    label = opt.label,
                                    selected = opt.id == current,
                                    onClick = {
                                        haptics.tick()
                                        viewModel.setPick(moduleId, choice.id, opt.id)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        if (mod.fields.isNotEmpty() && !isBetaGatedSkinModule) {
            item(key = "fields", contentType = "section") {
                VibraSettingsSectionHeader(title = stringResource(R.string.settings))
                VibraSettingsCard {
                    mod.fields.forEach { field ->
                        val liveSkinValue =
                            if (mod is DeclarativePlayerSkinModule) {
                                allSkinSettings[moduleId]?.get(field.id)
                            } else {
                                null
                            }
                        val value = liveSkinValue ?: entry.fieldValues[field.id] ?: field.default
                        row {
                            when (field.kind) {
                                FieldKind.TOGGLE -> {
                                    VibraSettingsSwitchRow(
                                        title = field.label,
                                        subtitle = field.description.ifBlank { null },
                                        checked = value.equals("true", true),
                                        onCheckedChange = { checked ->
                                            viewModel.setField(moduleId, field.id, checked.toString())
                                        },
                                    )
                                }

                                FieldKind.SELECT -> {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Text(
                                            text = field.label,
                                            style = VibraSettingsTokens.RowTitleStyle,
                                            color = colors.accent,
                                        )
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            field.options.forEach { opt ->
                                                VibraChip(
                                                    label = opt.label,
                                                    selected = opt.id == value,
                                                    onClick = {
                                                        haptics.tick()
                                                        viewModel.setField(moduleId, field.id, opt.id)
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }

                                FieldKind.SLIDER -> {
                                    val r = field.range
                                    val num = value.toFloatOrNull() ?: r?.start ?: 0f
                                    if (r != null) {
                                        val isIntStep = r.step == 1f
                                        val fmt: (Float) -> String = { v ->
                                            if (isIntStep) {
                                                kotlin.math.round(v).toInt().toString()
                                            } else {
                                                val rounded = kotlin.math.round(v * 100f) / 100f
                                                if (rounded % 1f == 0f) rounded.toInt().toString() else rounded.toString()
                                            }
                                        }
                                        val clamped = num.coerceIn(r.start, r.end)
                                        VibraSettingsSliderRow(
                                            title = field.label,
                                            valueLabel = fmt(clamped),
                                            value = clamped,
                                            valueRange = r.start..r.end,
                                            onValueChange = { next ->
                                                viewModel.setField(moduleId, field.id, fmt(next))
                                            },
                                            minLabel = fmt(r.start),
                                            maxLabel = fmt(r.end),
                                            snapToInt = isIntStep,
                                        )
                                    }
                                }

                                FieldKind.TEXT -> {
                                    var draft by remember(value) { mutableStateOf(value) }
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        OutlinedTextField(
                                            value = draft,
                                            onValueChange = {
                                                draft = it
                                                viewModel.setField(moduleId, field.id, it)
                                            },
                                            label = { Text(field.label) },
                                            placeholder = if (field.hint.isNotBlank()) ({ Text(field.hint) }) else null,
                                            singleLine = true,
                                            colors = vibraOutlinedTextFieldColors(),
                                            shape = VibraSettingsTokens.InnerButtonShape,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (serverCap != null) {
            item(key = "servers", contentType = "section") {
                VibraSettingsSectionHeader(title = stringResource(R.string.vibra_modules_servers))
                VibraSettingsCard {
                    serverCap.servers.forEach { srv ->
                        row {
                            VibraSettingsRow(
                                title = srv.name,
                                subtitle = ModuleUrlGuard.redactUrl(srv.url),
                                showChevron = false,
                                trailing =
                                    if (!srv.builtIn) {
                                        {
                                            Box(
                                                modifier =
                                                    Modifier
                                                        .size(36.dp)
                                                        .clip(CircleShape)
                                                        .clickable { viewModel.removeServer(moduleId, srv.url) },
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(
                                                    painter = painterResource(VibraIcons.Trash),
                                                    contentDescription = null,
                                                    tint = colors.danger,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            }
                                        }
                                    } else {
                                        null
                                    },
                            )
                        }
                    }
                    row {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedTextField(
                                value = serverInput,
                                onValueChange = {
                                    serverInput = it
                                    serverError = null
                                },
                                singleLine = true,
                                placeholder = { Text("https://…") },
                                colors = vibraOutlinedTextFieldColors(),
                                shape = VibraSettingsTokens.InnerButtonShape,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            VibraSettingsActionButton(
                                text = stringResource(R.string.vibra_modules_add_short),
                                iconRes = VibraIcons.AddCircle,
                                primary = true,
                                enabled = serverInput.isNotBlank(),
                                onClick = {
                                    viewModel.addServer(moduleId, serverInput) { err ->
                                        if (err == null) serverInput = "" else serverError = err
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            serverError?.let { err ->
                                Text(
                                    text = err,
                                    style = VibraSettingsTokens.RowSubtitleStyle,
                                    color = colors.danger,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (diagCap != null) {
            item(key = "diagnostics", contentType = "section") {
                VibraSettingsSectionHeader(title = stringResource(R.string.vibra_modules_diagnostics))
                VibraSettingsCard {
                    row {
                        VibraSettingsRow(
                            title = stringResource(R.string.vibra_modules_test),
                            iconRes = VibraIcons.Restart,
                            showChevron = false,
                            enabled = !isDiagnosing,
                            onClick = {
                                viewModel.runDiagnostics(
                                    moduleId,
                                    ExternalTrackQuery(
                                        title = "Blinding Lights",
                                        artists = listOf("The Weeknd"),
                                        durationMs = 200_000L,
                                    ),
                                )
                            },
                            trailing =
                                if (isDiagnosing) {
                                    { VibraLoadingIndicator(modifier = Modifier.size(20.dp)) }
                                } else {
                                    null
                                },
                        )
                    }
                    diagnosticSteps.forEach { step ->
                        row {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                when (step.ok) {
                                    true ->
                                        Icon(
                                            painter = painterResource(VibraIcons.Check),
                                            contentDescription = null,
                                            tint = colors.accent,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    false ->
                                        Icon(
                                            painter = painterResource(VibraIcons.DangerTriangle),
                                            contentDescription = null,
                                            tint = colors.danger,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    null -> VibraLoadingIndicator(modifier = Modifier.size(16.dp))
                                }
                                Text(
                                    text = "${step.name}: ${step.detail}",
                                    style = VibraSettingsTokens.RowSubtitleStyle,
                                    color = colors.accent.copy(alpha = 0.85f),
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
        }

        if (VibraModuleRegistry.isRemovableOrigin(entry.origin)) {
            item(key = "remove", contentType = "action") {
                Spacer(Modifier.height(18.dp))
                VibraSettingsActionButton(
                    text = stringResource(R.string.vibra_modules_remove),
                    iconRes = VibraIcons.Trash,
                    destructive = true,
                    onClick = { showRemoveConfirm = true },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
