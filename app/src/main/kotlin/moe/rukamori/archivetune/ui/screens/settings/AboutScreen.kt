/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.settings.VibraSettingsActionButton
import app.vibra.ui.settings.VibraSettingsCard
import app.vibra.ui.settings.VibraSettingsInfoBanner
import app.vibra.ui.settings.VibraSettingsRow
import app.vibra.ui.settings.VibraSettingsScaffold
import app.vibra.ui.settings.VibraSettingsTokens
import app.vibra.ui.theme.VibraTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.viewmodels.AboutViewModel

/** GPL-3.0, third-party libraries and fonts, behind "Open source licenses". */
@Composable
fun OpenSourceLicensesScreen(navController: NavController) {
    VibraSettingsScaffold(
        title = stringResource(R.string.vibra_about_open_source),
        onBack = navController::navigateUp,
    ) {
        item(key = "open_source_card", contentType = "section") {
            VibraSettingsCard {
                row {
                    VibraSettingsRow(
                        title = "GPL-3.0",
                        onClick = { navController.navigate("settings/about/license/gpl") },
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.about_third_party_licenses),
                        onClick = { navController.navigate("settings/about/licenses") },
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.about_font_licenses),
                        subtitle = "SIL Open Font License 1.1",
                        onClick = { navController.navigate("settings/about/fonts") },
                    )
                }
            }
        }
    }
}

@Composable
fun ThirdPartyLicensesScreen(
    navController: NavController,
    viewModel: AboutViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    VibraSettingsScaffold(
        title = stringResource(R.string.about_third_party_licenses),
        onBack = navController::navigateUp,
    ) {
        when {
            state.loading -> {
                item(key = "licenses_loading") {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        VibraLoadingIndicator(modifier = Modifier.size(32.dp))
                    }
                }
            }

            state.failed -> {
                item(key = "licenses_error") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        VibraSettingsInfoBanner(
                            text = stringResource(R.string.error_unknown),
                            isError = true,
                        )
                        VibraSettingsActionButton(
                            text = stringResource(R.string.retry),
                            primary = true,
                            onClick = viewModel::retry,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            else -> {
                item(key = "licenses_list", contentType = "section") {
                    VibraSettingsCard {
                        state.licenses.forEach { license ->
                            val meta =
                                listOfNotNull(
                                    license.version?.takeIf { it.isNotBlank() },
                                    license.licenses?.takeIf { it.isNotBlank() },
                                ).joinToString(" · ")
                            row {
                                VibraSettingsRow(
                                    title = license.name,
                                    subtitle = meta.ifBlank { null },
                                    showChevron = false,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun FontLicensesScreen(navController: NavController) {
    VibraSettingsScaffold(
        title = stringResource(R.string.about_font_licenses),
        onBack = navController::navigateUp,
    ) {
        item(key = "font_licenses_card", contentType = "section") {
            VibraSettingsCard {
                row {
                    VibraSettingsRow(
                        title = "Google Sans Flex",
                        subtitle = "SIL Open Font License 1.1",
                        onClick = { navController.navigate("settings/about/license/google-sans") },
                    )
                }
                row {
                    VibraSettingsRow(
                        title = "Roboto / Roboto Italic",
                        subtitle = "SIL Open Font License 1.1",
                        onClick = { navController.navigate("settings/about/license/roboto") },
                    )
                }
            }
        }
    }
}

@Composable
fun LicenseTextScreen(
    navController: NavController,
    kind: String,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val colors = VibraTheme.colors
    val (title, asset) =
        when (kind) {
            "google-sans" -> "Google Sans Flex — OFL 1.1" to "OFL-GoogleSansFlex.txt"
            "roboto" -> "Roboto — OFL 1.1" to "OFL-Roboto.txt"
            else -> "GPL-3.0" to "GPL-3.0.txt"
        }
    val license by produceState("", asset) {
        value =
            withContext(Dispatchers.IO) {
                runCatching { context.assets.open("licenses/$asset").bufferedReader().use { it.readText() } }
                    .getOrElse { resources.getString(R.string.error_unknown) }
            }
    }

    VibraSettingsScaffold(
        title = title,
        onBack = navController::navigateUp,
    ) {
        item(key = "license_text_card", contentType = "license_text") {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(VibraSettingsTokens.CardShape)
                        .background(colors.surface, VibraSettingsTokens.CardShape)
                        .border(1.dp, colors.surfaceStroke, VibraSettingsTokens.CardShape)
                        .padding(16.dp),
            ) {
                if (license.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        VibraLoadingIndicator(modifier = Modifier.size(28.dp))
                    }
                } else {
                    SelectionContainer {
                        Text(
                            text = license,
                            style = VibraSettingsTokens.FooterNoteStyle.copy(fontFamily = FontFamily.Monospace),
                            color = colors.accent.copy(alpha = 0.86f),
                        )
                    }
                }
            }
        }
    }
}
