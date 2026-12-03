/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3Api::class)

package app.vibra.ui.settings

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.ui.components.VibraDialogButton
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.LiquidSpeed
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraSans
import app.vibra.ui.theme.VibraTheme
import app.vibra.update.VibraUpdates
import kotlinx.coroutines.CancellationException
import moe.rukamori.archivetune.BuildConfig
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.ui.component.MarkdownText

private const val VibraRepoUrl = "https://github.com/progettarsi/vibra-music"
private const val VibraIssuesUrl = "https://github.com/progettarsi/vibra-music/issues"

/**
 * About settings screen (Figma `10 · Settings / About`, Node 59227:5405):
 * - Compact hero with the continuously animated multi-shader Vibra wave ([VibraShaderWaveHero]);
 *   tapping the wave is a hidden Easter egg that bounces and skips to the next shader.
 * - Zero duplicate metadata, zero wasted whitespace: Version & Updates card, Links card, and compact footer.
 */
@Composable
fun VibraAboutSettingsScreen(
    navController: NavController,
) {
    val uriHandler = LocalUriHandler.current
    val haptics = rememberVibraHaptics()
    val colors = VibraTheme.colors
    var showNotes by rememberSaveable { mutableStateOf(false) }

    val manual by VibraUpdates.manualCheck.collectAsStateWithLifecycle()
    val background by VibraUpdates.state.collectAsStateWithLifecycle()

    val statusText =
        stringResource(
            when (manual) {
                VibraUpdates.CheckStatus.Checking -> R.string.vibra_update_checking
                VibraUpdates.CheckStatus.UpToDate -> R.string.vibra_update_current
                VibraUpdates.CheckStatus.Ready -> R.string.vibra_update_ready
                VibraUpdates.CheckStatus.Failed -> R.string.vibra_update_check_failed
                VibraUpdates.CheckStatus.Unavailable -> R.string.vibra_update_check_unavailable
                VibraUpdates.CheckStatus.Idle ->
                    when (background) {
                        is VibraUpdates.State.Ready -> R.string.vibra_update_ready
                        is VibraUpdates.State.Downloading -> R.string.vibra_update_downloading
                        VibraUpdates.State.Idle -> R.string.vibra_update_check_hint
                    }
            },
        )

    val isUpdateReady = manual == VibraUpdates.CheckStatus.Ready || background is VibraUpdates.State.Ready
    val badgeLabel =
        when {
            manual == VibraUpdates.CheckStatus.Checking -> stringResource(R.string.vibra_update_checking)
            isUpdateReady -> stringResource(R.string.vibra_update_ready)
            else -> stringResource(R.string.vibra_settings_up_to_date)
        }

    val shortVersion =
        remember {
            BuildConfig.VERSION_NAME.split('.').take(2).joinToString(".")
        }

    if (showNotes) {
        VibraAboutPatchNotesSheet(
            version = BuildConfig.VERSION_NAME,
            onDismiss = { showNotes = false },
        )
    }

    VibraSettingsScaffold(
        title = stringResource(R.string.about),
        showHeroTitle = false,
        onBack = { navController.navigateUp() },
    ) {
        item(key = "about_hero", contentType = "about_hero") {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, bottom = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                VibraShaderWaveHero()
            }
        }

        item(key = "updates_card", contentType = "updates_card") {
            val checking = manual == VibraUpdates.CheckStatus.Checking
            val ctaInteraction = remember { MutableInteractionSource() }
            val ctaPressed by ctaInteraction.collectIsPressedAsState()
            val ctaScale by animateFloatAsState(
                targetValue = if (ctaPressed && !checking) 0.98f else 1f,
                animationSpec = Liquid.spatial(LiquidSpeed.Fast),
                label = "aboutCtaScale",
            )

            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(VibraSettingsTokens.CardShape)
                        .background(colors.surface, VibraSettingsTokens.CardShape)
                        .border(1.dp, colors.surfaceStroke, VibraSettingsTokens.CardShape)
                        .padding(16.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.vibra_about_version, BuildConfig.VERSION_NAME),
                            style =
                                TextStyle(
                                    fontFamily = VibraSans,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 18.sp,
                                    lineHeight = 22.5.sp,
                                ),
                            color = colors.accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = statusText,
                            style = VibraSettingsTokens.RowSubtitleStyle,
                            color = colors.accent.copy(alpha = 0.55f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Row(
                        modifier =
                            Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(colors.accent.copy(alpha = 0.10f))
                                .padding(start = 10.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(if (isUpdateReady) colors.accent else colors.accent.copy(alpha = 0.72f)),
                        )
                        Text(
                            text = badgeLabel,
                            style =
                                TextStyle(
                                    fontFamily = VibraSans,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    lineHeight = 16.sp,
                                ),
                            color = colors.accent.copy(alpha = 0.90f),
                            maxLines = 1,
                        )
                    }
                }

                // "What's new in X.Y" inner glass button (height 48 dp, r = 13 dp)
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .clip(VibraSettingsTokens.InnerButtonShape)
                            .background(colors.accent.copy(alpha = 0.05f), VibraSettingsTokens.InnerButtonShape)
                            .border(0.75.dp, colors.hairlineDivider, VibraSettingsTokens.InnerButtonShape)
                            .clickable {
                                haptics.press()
                                showNotes = true
                            }.padding(start = 14.dp, end = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.vibra_settings_whats_new, shortVersion),
                        style =
                            TextStyle(
                                fontFamily = VibraSans,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp,
                                lineHeight = 19.sp,
                            ),
                        color = colors.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        painter = painterResource(VibraIcons.ChevronRight),
                        contentDescription = null,
                        tint = colors.secondary,
                        modifier = Modifier.size(VibraSettingsTokens.ChevronSize),
                    )
                }

                // Primary white CTA ("Check for updates", height 48 dp, r = 13 dp)
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .graphicsLayer {
                                scaleX = ctaScale
                                scaleY = ctaScale
                            }.clip(VibraSettingsTokens.InnerButtonShape)
                            .background(if (checking) colors.accent.copy(alpha = 0.70f) else colors.accent)
                            .clickable(
                                interactionSource = ctaInteraction,
                                indication = null,
                                enabled = !checking,
                            ) {
                                haptics.press()
                                VibraUpdates.checkNow()
                            },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text =
                            if (checking) {
                                stringResource(R.string.vibra_update_checking)
                            } else {
                                stringResource(R.string.vibra_settings_check_updates)
                            },
                        style =
                            TextStyle(
                                fontFamily = VibraSans,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp,
                                lineHeight = 19.sp,
                            ),
                        color = colors.onAccent,
                    )
                }
            }
        }

        item(key = "links_card", contentType = "links_card") {
            Spacer(modifier = Modifier.height(12.dp))
            VibraSettingsCard {
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.vibra_settings_send_feedback),
                        onClick = { uriHandler.openUri(VibraIssuesUrl) },
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.vibra_about_source_code),
                        onClick = { uriHandler.openUri(VibraRepoUrl) },
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.vibra_settings_legal),
                        subtitle = stringResource(R.string.vibra_settings_legal_desc),
                        onClick = { navController.navigate("settings/about/open-source") },
                    )
                }
            }
        }

        item(key = "about_footer", contentType = "about_footer") {
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = stringResource(R.string.vibra_settings_made_with_care),
                style =
                    TextStyle(
                        fontFamily = VibraSans,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.5.sp,
                        lineHeight = 16.sp,
                    ),
                color = colors.accent.copy(alpha = 0.40f),
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            // GPL-3.0 §5: visible attribution to ArchiveTune
            Text(
                text = stringResource(R.string.about_vibra_attribution),
                style =
                    TextStyle(
                        fontFamily = VibraSans,
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.5.sp,
                        lineHeight = 15.sp,
                    ),
                color = colors.accent.copy(alpha = 0.34f),
                textAlign = TextAlign.Center,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
            )
        }
    }
}

@Composable
private fun VibraAboutPatchNotesSheet(
    version: String,
    onDismiss: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val colors = VibraTheme.colors
    var notes by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(version) {
        try {
            notes = VibraUpdates.releaseNotes(version)
            failed = notes == null
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            failed = true
        }
    }
    VibraSettingsModalSheet(
        id = "about_patch_notes_$version",
        title = stringResource(R.string.vibra_about_notes_title, version),
        onDismiss = onDismiss,
        scrollable = true,
        footer = {
            if (failed) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    VibraDialogButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(android.R.string.cancel))
                    }
                    VibraDialogButton(
                        onClick = { uriHandler.openUri("$VibraRepoUrl/releases/tag/v$version") },
                        primary = true,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.vibra_about_notes_open))
                    }
                }
            } else {
                VibraDialogButton(
                    onClick = onDismiss,
                    primary = true,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(android.R.string.ok))
                }
            }
        },
    ) {
        val text = notes
        when {
            text != null ->
                MarkdownText(
                    markdown = text,
                    style =
                        TextStyle(
                            fontFamily = VibraSans,
                            fontWeight = FontWeight.Medium,
                            fontSize = 14.5.sp,
                            lineHeight = 21.sp,
                        ),
                    color = colors.accent.copy(alpha = 0.85f),
                    font = R.font.vibra_google_sans_flex,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            failed ->
                Text(
                    text = stringResource(R.string.vibra_about_notes_failed),
                    style = VibraSettingsTokens.RowSubtitleStyle,
                    color = colors.muted,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            else ->
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    VibraLoadingIndicator()
                }
        }
    }
}
