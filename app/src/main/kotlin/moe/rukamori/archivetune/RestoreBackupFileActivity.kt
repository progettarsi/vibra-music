/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune

import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import app.vibra.backup.VibraAutoBackupImportHost
import app.vibra.ui.components.LocalVibraModalHost
import app.vibra.ui.components.VibraModalHost
import app.vibra.ui.components.rememberVibraModalHostState
import app.vibra.ui.theme.VibraTheme
import dagger.hilt.android.AndroidEntryPoint
import moe.rukamori.archivetune.ui.theme.ArchiveTuneTheme
import moe.rukamori.archivetune.viewmodels.BackupRestoreViewModel

@AndroidEntryPoint
class RestoreBackupFileActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent?.data
        if (uri == null) {
            Toast.makeText(this, R.string.restore_file_not_found, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        setContent {
            ArchiveTuneTheme(darkTheme = true) {
                val modalHostState = rememberVibraModalHostState()
                val viewModel: BackupRestoreViewModel = hiltViewModel()
                var pendingUri by rememberSaveable { mutableStateOf<Uri?>(uri) }

                LaunchedEffect(viewModel) {
                    viewModel.restoreTerminalEvent.collect {
                        finish()
                    }
                }

                CompositionLocalProvider(LocalVibraModalHost provides modalHostState) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .background(VibraTheme.colors.back),
                    ) {
                        VibraModalHost(state = modalHostState)
                        VibraAutoBackupImportHost(
                            pendingUri = pendingUri,
                            viewModel = viewModel,
                            modalIdPrefix = "restore_file_activity",
                            onClearPendingUri = { pendingUri = null },
                            onDismissed = { finish() },
                        )
                    }
                }
            }
        }
    }
}
