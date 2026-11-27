/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.modules.core.DiagnosticsCapability
import app.vibra.modules.core.ExternalTrackQuery
import app.vibra.modules.core.FieldKind
import app.vibra.modules.core.ModuleHealth
import app.vibra.modules.core.ModuleOrigin
import app.vibra.modules.core.ServerListCapability
import app.vibra.modules.core.SignInCapability
import app.vibra.modules.mochy.ModuleSignInActivity
import app.vibra.modules.mochy.MochyDexLoader
import app.vibra.modules.security.ModuleUrlGuard
import app.vibra.ui.components.VibraAlertDialog
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.theme.adaptiveRoundedCornerShape
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.ui.component.EnginePageTopBar
import moe.rukamori.archivetune.ui.component.IconButton
import moe.rukamori.archivetune.ui.screens.settings.SettingsDimensions
import moe.rukamori.archivetune.ui.utils.backToMain

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ModuleDetailScreen(
    navController: NavController,
    moduleId: String,
    viewModel: ModulesViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val haptics = rememberVibraHaptics()
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    val lastRouteNotes by viewModel.lastRouteNotes.collectAsStateWithLifecycle()
    val diagnosticSteps by viewModel.diagnosticSteps.collectAsStateWithLifecycle()
    val isDiagnosing by viewModel.isDiagnosing.collectAsStateWithLifecycle()

    val entry = entries.firstOrNull { it.id == moduleId }
    if (entry == null) {
        Scaffold(
            topBar = {
                EnginePageTopBar(
                    title = stringResource(R.string.vibra_modules_title),
                    onBack = { navController.navigateUp() },
                )
            },
        ) { padding ->
            Column(Modifier.padding(padding).padding(20.dp)) {
                Text(stringResource(R.string.vibra_modules_not_found))
            }
        }
        return
    }

    var showRemoveConfirm by remember { mutableStateOf(false) }
    var serverInput by remember { mutableStateOf("") }
    var serverError by remember { mutableStateOf<String?>(null) }

    val signInLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) {
        viewModel.refresh()
        viewModel.verifyHealth(moduleId)
    }

    val mod = entry.module
    val signInCap = mod as? SignInCapability
    val serverCap = mod as? ServerListCapability
    val diagCap = mod as? DiagnosticsCapability

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            EnginePageTopBar(
                title = mod.info.name,
                navigationIcon = {
                    IconButton(
                        onClick = navController::navigateUp,
                        onLongClick = navController::backToMain,
                    ) {
                        Icon(painterResource(R.drawable.arrow_back), contentDescription = stringResource(R.string.back_button_desc))
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = innerPadding.calculateTopPadding() + 8.dp,
                bottom = 36.dp,
                start = SettingsDimensions.ScreenHorizontalPadding,
                end = SettingsDimensions.ScreenHorizontalPadding,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "header") {
                Surface(
                    shape = adaptiveRoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(mod.info.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        val author = mod.info.author?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                        Text("v${mod.info.version}$author", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (mod.info.description.isNotBlank()) {
                            Text(mod.info.description, style = MaterialTheme.typography.bodyMedium)
                        }
                        val originDesc = when (val o = entry.origin) {
                            is ModuleOrigin.WebUrl -> ModuleUrlGuard.redactUrl(o.baseUrl)
                            is ModuleOrigin.QuickJsIndex -> ModuleUrlGuard.redactUrl(o.indexUrl)
                            is ModuleOrigin.MochyCodeZip -> "${o.fileName} (${MochyDexLoader.formatFingerprint(o.certSha256).take(23)}…)"
                            is ModuleOrigin.GitHubRelease -> "github.com/${o.owner}/${o.repo} (${o.tag})"
                        }
                        Text(originDesc, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                        lastRouteNotes[moduleId]?.takeIf { it.isNotBlank() }?.let { note ->
                            Text(
                                text = note,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }

                        if (entry.uiStripped) {
                            Text(
                                text = stringResource(R.string.vibra_modules_ui_stripped_notice),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                    }
                }
            }

            if (signInCap?.signInSpec != null) {
                item(key = "account") {
                    Surface(
                        shape = adaptiveRoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.account), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                val label = when (val h = entry.health) {
                                    is ModuleHealth.Ok -> h.detail ?: stringResource(R.string.vibra_modules_status_ready)
                                    is ModuleHealth.Expired -> h.reason
                                    else -> stringResource(R.string.vibra_modules_status_signin)
                                }
                                Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (entry.health is ModuleHealth.Ok) {
                                OutlinedButton(
                                    onClick = {
                                        haptics.press()
                                        viewModel.signOut(moduleId)
                                    },
                                    shape = CircleShape,
                                ) {
                                    Text(stringResource(R.string.vibra_modules_sign_out))
                                }
                            } else {
                                Button(
                                    onClick = {
                                        haptics.press()
                                        signInLauncher.launch(ModuleSignInActivity.intent(context, moduleId))
                                    },
                                    shape = CircleShape,
                                ) {
                                    Text(stringResource(R.string.login))
                                }
                            }
                        }
                    }
                }
            }

            if (mod.choices.isNotEmpty()) {
                item(key = "choices") {
                    Surface(
                        shape = adaptiveRoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            mod.choices.forEach { choice ->
                                Text(choice.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                val current = entry.picks[choice.id] ?: choice.options.firstOrNull()?.id
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    choice.options.forEach { opt ->
                                        FilterChip(
                                            selected = opt.id == current,
                                            onClick = {
                                                haptics.tick()
                                                viewModel.setPick(moduleId, choice.id, opt.id)
                                            },
                                            label = { Text(opt.label) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (mod.fields.isNotEmpty()) {
                item(key = "fields") {
                    Surface(
                        shape = adaptiveRoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            mod.fields.forEach { field ->
                                val value = entry.fieldValues[field.id] ?: field.default
                                when (field.kind) {
                                    FieldKind.TOGGLE -> {
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            Column(Modifier.weight(1f)) {
                                                Text(field.label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                                                if (field.description.isNotBlank()) {
                                                    Text(field.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                }
                                            }
                                            Switch(
                                                checked = value.equals("true", true),
                                                onCheckedChange = {
                                                    haptics.toggle(it)
                                                    viewModel.setField(moduleId, field.id, it.toString())
                                                },
                                            )
                                        }
                                    }
                                    FieldKind.SELECT -> {
                                        Text(field.label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            field.options.forEach { opt ->
                                                FilterChip(
                                                    selected = opt.id == value,
                                                    onClick = {
                                                        haptics.tick()
                                                        viewModel.setField(moduleId, field.id, opt.id)
                                                    },
                                                    label = { Text(opt.label) },
                                                )
                                            }
                                        }
                                    }
                                    FieldKind.SLIDER -> {
                                        val r = field.range
                                        val num = value.toFloatOrNull() ?: r?.start ?: 0f
                                        Text("${field.label}: $value", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                                        if (r != null) {
                                            Slider(
                                                value = num.coerceIn(r.start, r.end),
                                                onValueChange = { viewModel.setField(moduleId, field.id, it.toString()) },
                                                valueRange = r.start..r.end,
                                            )
                                        }
                                    }
                                    FieldKind.TEXT -> {
                                        var draft by remember(value) { mutableStateOf(value) }
                                        OutlinedTextField(
                                            value = draft,
                                            onValueChange = {
                                                draft = it
                                                viewModel.setField(moduleId, field.id, it)
                                            },
                                            label = { Text(field.label) },
                                            placeholder = if (field.hint.isNotBlank()) ({ Text(field.hint) }) else null,
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = adaptiveRoundedCornerShape(14.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (serverCap != null) {
                item(key = "servers") {
                    Surface(
                        shape = adaptiveRoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Servers", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            serverCap.servers.forEach { srv ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(srv.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(ModuleUrlGuard.redactUrl(srv.url), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    if (!srv.builtIn) {
                                        IconButton(onClick = { viewModel.removeServer(moduleId, srv.url) }, onLongClick = {}) {
                                            Icon(painterResource(R.drawable.delete), contentDescription = null)
                                        }
                                    }
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = serverInput,
                                    onValueChange = { serverInput = it; serverError = null },
                                    singleLine = true,
                                    placeholder = { Text("https://…") },
                                    modifier = Modifier.weight(1f),
                                    shape = adaptiveRoundedCornerShape(14.dp),
                                )
                                Button(
                                    onClick = {
                                        viewModel.addServer(moduleId, serverInput) { err ->
                                            if (err == null) serverInput = "" else serverError = err
                                        }
                                    },
                                    enabled = serverInput.isNotBlank(),
                                    shape = CircleShape,
                                ) {
                                    Text(stringResource(R.string.vibra_modules_add_short))
                                }
                            }
                            if (serverError != null) {
                                Text(serverError!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }

            if (diagCap != null) {
                item(key = "diagnostics") {
                    Surface(
                        shape = adaptiveRoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = stringResource(R.string.vibra_modules_diagnostics),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedButton(
                                    onClick = {
                                        haptics.press()
                                        viewModel.runDiagnostics(
                                            moduleId,
                                            ExternalTrackQuery(
                                                title = "Blinding Lights",
                                                artists = listOf("The Weeknd"),
                                                durationMs = 200_000L,
                                            ),
                                        )
                                    },
                                    enabled = !isDiagnosing,
                                    shape = CircleShape,
                                ) {
                                    if (isDiagnosing) {
                                        VibraLoadingIndicator(modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                    }
                                    Text(stringResource(R.string.vibra_modules_test))
                                }
                            }
                            diagnosticSteps.forEach { step ->
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    when (step.ok) {
                                        true -> Icon(painterResource(R.drawable.check), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                                        false -> Icon(painterResource(R.drawable.error), contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
                                        null -> VibraLoadingIndicator(modifier = Modifier.size(16.dp))
                                    }
                                    Text("${step.name}: ${step.detail}", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }

            item(key = "remove") {
                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = {
                        haptics.press()
                        showRemoveConfirm = true
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(painterResource(R.drawable.delete), contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.vibra_modules_remove))
                }
            }
        }
    }

    if (showRemoveConfirm) {
        VibraAlertDialog(
            onDismissRequest = { showRemoveConfirm = false },
            title = { Text(stringResource(R.string.vibra_modules_remove)) },
            text = { Text(stringResource(R.string.vibra_modules_remove_confirm, mod.info.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        haptics.confirm()
                        showRemoveConfirm = false
                        viewModel.remove(moduleId)
                        navController.navigateUp()
                    },
                ) {
                    Text(stringResource(R.string.vibra_modules_remove), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRemoveConfirm = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
}
