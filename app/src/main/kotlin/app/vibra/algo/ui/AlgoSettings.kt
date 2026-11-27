/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.ui

import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vibra.algo.AlgoEnabledKey
import app.vibra.algo.AlgoExternalKey
import app.vibra.algo.InspectorRow
import app.vibra.algo.work.AlgoEntryPoint
import app.vibra.ui.components.VibraAlertDialog
import app.vibra.ui.components.VibraDialogButton
import dagger.hilt.android.EntryPointAccessors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.BuildConfig
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.ui.component.PreferenceEntry
import moe.rukamori.archivetune.ui.component.PreferenceGroup
import moe.rukamori.archivetune.ui.component.SwitchPreference
import moe.rukamori.archivetune.utils.rememberPreference

/** The engine's settings: on or off, whether it may ask online services, and a fresh start. */
@Composable
fun AlgoSettingsGroup() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val engine =
        remember {
            EntryPointAccessors.fromApplication(context.applicationContext, AlgoEntryPoint::class.java).algoEngine()
        }
    val (enabled, onEnabledChange) = rememberPreference(AlgoEnabledKey, true)
    val (external, onExternalChange) = rememberPreference(AlgoExternalKey, true)
    var confirmReset by remember { mutableStateOf(false) }
    val rows by engine.inspector.collectAsStateWithLifecycle()
    val resetDone = stringResource(R.string.vibra_algo_reset_done)
    val inspectorEmpty = stringResource(R.string.vibra_algo_inspector_empty)

    LaunchedEffect(enabled) { if (enabled) engine.warm() }

    PreferenceGroup(title = stringResource(R.string.vibra_algo_title)) {
        item {
            SwitchPreference(
                title = { Text(stringResource(R.string.vibra_algo_enabled)) },
                description = stringResource(R.string.vibra_algo_enabled_summary),
                checked = enabled,
                onCheckedChange = onEnabledChange,
            )
        }
        item {
            SwitchPreference(
                title = { Text(stringResource(R.string.vibra_algo_external)) },
                description = stringResource(R.string.vibra_algo_external_summary),
                checked = external,
                onCheckedChange = onExternalChange,
                isEnabled = enabled,
            )
        }
        item {
            PreferenceEntry(
                title = { Text(stringResource(R.string.vibra_algo_reset)) },
                description = stringResource(R.string.vibra_algo_reset_summary),
                onClick = { confirmReset = true },
            )
        }
        // The inspector is a tuning aid, not a feature: it only exists in debug builds.
        if (BuildConfig.DEBUG) {
            item {
                PreferenceEntry(
                    title = { Text(stringResource(R.string.vibra_algo_inspector)) },
                    description = if (rows.isEmpty()) inspectorEmpty else rows.take(12).joinToString("\n", transform = ::describe),
                )
            }
        }
    }

    if (confirmReset) {
        VibraAlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text(stringResource(R.string.vibra_algo_reset)) },
            text = { Text(stringResource(R.string.vibra_algo_reset_confirm)) },
            dismissButton = {
                VibraDialogButton(onClick = { confirmReset = false }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
            confirmButton = {
                VibraDialogButton(
                    onClick = {
                        confirmReset = false
                        scope.launch {
                            engine.reset()
                            Toast.makeText(context, resetDone, Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    destructive = true,
                ) {
                    Text(stringResource(R.string.vibra_algo_reset))
                }
            },
        )
    }
}

private fun describe(row: InspectorRow): String {
    val time = SimpleDateFormat("HH:mm", Locale.ROOT).format(Date(row.at))
    val played = "${row.playedMs / 1000}s" + if (row.durationMs > 0) "/${row.durationMs / 1000}s" else ""
    val fresh = if (row.discovery) " · new" else ""
    val bpm = row.bpm?.let { " · ${it.toInt()}bpm" }.orEmpty()
    val energy = row.energy?.let { " · E${(it * 100).toInt()}" }.orEmpty()
    val ctx = if (row.contextTags.isEmpty()) "" else " · ${row.contextTags.joinToString(",") { it.removePrefix("ctx:") }}"
    return "$time  ${row.title.take(26)} — ${row.outcome.name.lowercase()} · ${row.source.name.lowercase()} · $played$fresh$bpm$energy$ctx"
}
