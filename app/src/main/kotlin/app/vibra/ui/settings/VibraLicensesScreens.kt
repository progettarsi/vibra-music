/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.settings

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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.ui.components.GroupedItemPosition
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.components.vibraGlassItems
import app.vibra.ui.components.vibraGroupedGlassItem
import app.vibra.ui.theme.LocalVibraContentSurfaceTint
import app.vibra.ui.theme.VibraTheme
import app.vibra.ui.theme.resolveContentGlassColor
import app.vibra.ui.theme.resolveContentGlassStroke
import com.google.common.collect.ImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.viewmodels.AboutViewModel

private const val LastWaveCreditsUrl = "https://clashgram.org"

/** GPL-3.0, third-party libraries and fonts, behind "Open source licenses". */
@Composable
fun VibraOpenSourceLicensesScreen(navController: NavController) {
    val uriHandler = LocalUriHandler.current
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
                row {
                    VibraSettingsRow(
                        title = "LastWave Lyrics",
                        subtitle = "clashgram.org",
                        onClick = { uriHandler.openUri(LastWaveCreditsUrl) },
                    )
                }
            }
        }
    }
}

@Composable
fun VibraThirdPartyLicensesScreen(
    navController: NavController,
    viewModel: AboutViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = VibraTheme.colors
    val screenTint = LocalVibraContentSurfaceTint.current
    val itemFill = resolveContentGlassColor(colors.contentGlassFallback, screenTint)
    val itemStroke = resolveContentGlassStroke(colors.surfaceStroke, screenTint)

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
                vibraGlassItems(
                    items = state.licenses,
                    key = { index, license -> "${index}_${license.name}_${license.version.orEmpty()}" },
                    contentType = { _, _ -> "license_row" },
                ) { _, license, position ->
                    val meta =
                        listOfNotNull(
                            license.version?.takeIf { it.isNotBlank() },
                            license.licenses?.takeIf { it.isNotBlank() },
                        ).joinToString(" · ")
                    VibraSettingsRow(
                        title = license.name,
                        subtitle = meta.ifBlank { null },
                        showChevron = false,
                        modifier =
                            Modifier.vibraGroupedGlassItem(
                                position = position,
                                fill = itemFill,
                                stroke = itemStroke,
                            ),
                    )
                }
            }
        }
    }
}

@Composable
fun VibraFontLicensesScreen(navController: NavController) {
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
fun VibraLicenseTextScreen(
    navController: NavController,
    kind: String,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val colors = VibraTheme.colors
    val screenTint = LocalVibraContentSurfaceTint.current
    val itemFill = resolveContentGlassColor(colors.contentGlassFallback, screenTint)
    val itemStroke = resolveContentGlassStroke(colors.surfaceStroke, screenTint)

    val (title, asset) =
        when (kind) {
            "google-sans" -> "Google Sans Flex — OFL 1.1" to "OFL-GoogleSansFlex.txt"
            "roboto" -> "Roboto — OFL 1.1" to "OFL-Roboto.txt"
            else -> "GPL-3.0" to "GPL-3.0.txt"
        }
    val paragraphs by produceState<ImmutableList<String>>(ImmutableList.of(), asset, resources) {
        value =
            withContext(Dispatchers.IO) {
                val raw =
                    runCatching { context.assets.open("licenses/$asset").bufferedReader().use { it.readText() } }
                        .getOrElse { resources.getString(R.string.error_unknown) }
                val split =
                    raw
                        .replace("\r\n", "\n")
                        .split("\n\n")
                        .map { it.trimEnd() }
                        .filter { it.isNotEmpty() }
                ImmutableList.copyOf(if (split.isEmpty()) listOf(raw) else split)
            }
    }

    VibraSettingsScaffold(
        title = title,
        onBack = navController::navigateUp,
    ) {
        if (paragraphs.isEmpty()) {
            item(key = "license_loading") {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    VibraLoadingIndicator(modifier = Modifier.size(28.dp))
                }
            }
        } else {
            vibraGlassItems(
                items = paragraphs,
                key = { index, _ -> "para_$index" },
                contentType = { _, _ -> "license_paragraph" },
            ) { _, paragraph, position ->
                val topPad =
                    when (position) {
                        GroupedItemPosition.Single, GroupedItemPosition.First -> 16.dp
                        else -> 6.dp
                    }
                val bottomPad =
                    when (position) {
                        GroupedItemPosition.Single, GroupedItemPosition.Last -> 16.dp
                        else -> 6.dp
                    }
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .vibraGroupedGlassItem(
                                position = position,
                                fill = itemFill,
                                stroke = itemStroke,
                                showTopHairline = false,
                            ).padding(start = 16.dp, end = 16.dp, top = topPad, bottom = bottomPad),
                ) {
                    SelectionContainer {
                        Text(
                            text = paragraph,
                            style = VibraSettingsTokens.FooterNoteStyle.copy(fontFamily = FontFamily.Monospace),
                            color = colors.accent.copy(alpha = 0.86f),
                        )
                    }
                }
            }
        }
    }
}
