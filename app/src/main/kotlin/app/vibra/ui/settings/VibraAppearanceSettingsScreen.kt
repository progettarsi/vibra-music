/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.settings

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import app.vibra.ui.theme.SmoothCornerShape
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.canvas.AlbumMotionEnabledKey
import app.vibra.canvas.CanvasEnabledKey
import app.vibra.canvas.CanvasFormatPriority
import app.vibra.canvas.CanvasFormatPriorityKey
import app.vibra.modules.core.PlayerSkinsEntryPoint
import app.vibra.ui.player.PlayerPlayButtonStyle
import app.vibra.ui.player.PlayerSeekBarStyle
import app.vibra.ui.player.PlayerSkipAnimationKey
import app.vibra.ui.player.PlayerSkipAnimationMode
import app.vibra.ui.player.PlayerSkinList
import app.vibra.ui.player.PlayerStyleSpec
import app.vibra.ui.player.PlayerTransportButtonStyle
import app.vibra.ui.player.localizedSubtitle
import app.vibra.ui.player.resolveHighContrastOnColor
import app.vibra.widget.VibraWidgetConfig
import dagger.hilt.android.EntryPointAccessors
import app.vibra.widget.VibraWidgetConfigActivity
import app.vibra.widget.VibraWidgetStore
import app.vibra.widget.VibraWidgetSurfaceMode
import app.vibra.ui.components.VibraRenderMode
import app.vibra.ui.components.VibraRenderModePreference
import app.vibra.ui.components.rememberVibraRenderMode
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.LiquidSpeed
import app.vibra.ui.theme.RoundingMode
import app.vibra.ui.theme.RoundingModeKey
import app.vibra.ui.theme.VibraSans
import app.vibra.ui.theme.VibraTheme
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.AppLanguageKey
import moe.rukamori.archivetune.constants.DisableAnimationsKey
import moe.rukamori.archivetune.constants.EnableHapticFeedbackKey
import moe.rukamori.archivetune.constants.EnableMochyPlayerModsKey
import moe.rukamori.archivetune.constants.HidePlayerStatusBarKey
import moe.rukamori.archivetune.constants.HideVideoKey
import moe.rukamori.archivetune.constants.PlayerArtworkVideoEnabledKey
import moe.rukamori.archivetune.constants.HomeShowSectionTitlesKey
import moe.rukamori.archivetune.constants.HomeStyle
import moe.rukamori.archivetune.constants.HomeStyleKey
import moe.rukamori.archivetune.constants.PlayerStyle
import moe.rukamori.archivetune.constants.PlayerStyleKey
import moe.rukamori.archivetune.constants.PureBlackKey
import moe.rukamori.archivetune.constants.RenderModePreferenceKey
import moe.rukamori.archivetune.constants.SurfaceStrokeEnabledKey
import moe.rukamori.archivetune.constants.UseSystemLanguageKey
import moe.rukamori.archivetune.settings.AppLocaleApplier
import moe.rukamori.archivetune.utils.isLowRamDevice
import moe.rukamori.archivetune.utils.rememberEnumPreference
import moe.rukamori.archivetune.utils.rememberPreference

private val HomePreviewFrameShape = SmoothCornerShape(14.dp)
private val PlayerPreviewFrameShape = RoundedCornerShape(14.dp)
private val HomePreviewGlowViolet = Color(0xFF9E66FF)
private val HomePreviewGlowBlue = Color(0xFF5379FF)

/**
 * Appearance settings screen (Figma `07 · Settings / Appearance`, Node 59223:5364).
 * Features a visual side-by-side layout selector (`vibra` vs `Classic`) with miniature
 * Noir wireframes, plus distinct real switches for Canvas & Hide videos.
 */
@Composable
fun VibraAppearanceSettingsScreen(
    navController: NavController,
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val playerSkinRegistry =
        remember(appContext) {
            EntryPointAccessors
                .fromApplication(appContext, PlayerSkinsEntryPoint::class.java)
                .playerSkinRegistry()
        }
    val (mochyPlayerModsEnabled, _) = rememberPreference(EnableMochyPlayerModsKey, false)
    LaunchedEffect(playerSkinRegistry, mochyPlayerModsEnabled) {
        playerSkinRegistry.setBetaEnabled(mochyPlayerModsEnabled)
        if (mochyPlayerModsEnabled) {
            playerSkinRegistry.ensureHydrated()
        }
    }
    val externalPlayerSkins by playerSkinRegistry.skins.collectAsStateWithLifecycle()
    val effectiveExternalSkins = if (mochyPlayerModsEnabled) externalPlayerSkins else emptyList()
    val externalPlayerSkinList = remember(effectiveExternalSkins) { PlayerSkinList(effectiveExternalSkins) }
    val (homeStyle, setHomeStyle) = rememberEnumPreference(HomeStyleKey, HomeStyle.VIBRA)
    val (playerStyleRaw, setPlayerStyleRaw) = rememberPreference(PlayerStyleKey, PlayerStyle.VIBRA.name)
    val activePlayerStyle =
        remember(playerStyleRaw, effectiveExternalSkins) {
            PlayerStyleSpec.fromStoredSelection(playerStyleRaw, effectiveExternalSkins)
        }
    val (showSectionTitles, setShowSectionTitles) = rememberPreference(HomeShowSectionTitlesKey, false)

    val (useSystemLanguage, setUseSystemLanguage) = rememberPreference(UseSystemLanguageKey, true)
    val (appLanguage, setAppLanguage) = rememberPreference(AppLanguageKey, "en")
    val (pureBlack, setPureBlack) = rememberPreference(PureBlackKey, false)
    val (renderModePrefRaw, setRenderModePrefRaw) =
        rememberPreference(RenderModePreferenceKey, VibraRenderModePreference.AUTO.name)
    val renderModePref =
        remember(renderModePrefRaw) {
            VibraRenderModePreference.fromStoredValue(renderModePrefRaw)
        }
    val renderMode = rememberVibraRenderMode()
    val (surfaceStrokeEnabled, setSurfaceStrokeEnabled) =
        rememberPreference(SurfaceStrokeEnabledKey, defaultValue = renderMode == VibraRenderMode.LITE)
    val (roundingMode, setRoundingMode) = rememberEnumPreference(RoundingModeKey, RoundingMode.AUTOMATIC)
    val (disableAnimations, setDisableAnimations) = rememberPreference(DisableAnimationsKey, context.isLowRamDevice())
    val (enableHaptics, setEnableHaptics) = rememberPreference(EnableHapticFeedbackKey, true)
    val (canvasEnabled, setCanvasEnabled) = rememberPreference(CanvasEnabledKey, true)
    val (albumMotionEnabled, setAlbumMotionEnabled) = rememberPreference(AlbumMotionEnabledKey, true)
    val (canvasPriorityRaw, setCanvasPriorityRaw) =
        rememberPreference(CanvasFormatPriorityKey, CanvasFormatPriority.AUTO.storedValue)
    val canvasPriority = remember(canvasPriorityRaw) { CanvasFormatPriority.fromStoredValue(canvasPriorityRaw) }
    val (playerArtworkVideoEnabled, setPlayerArtworkVideoEnabled) =
        rememberPreference(PlayerArtworkVideoEnabledKey, true)
    val (playerSkipAnimationRaw, setPlayerSkipAnimationRaw) =
        rememberPreference(PlayerSkipAnimationKey, PlayerSkipAnimationMode.ELASTIC_SEAM.transitionId)
    val playerSkipAnimationMode =
        remember(playerSkipAnimationRaw) {
            PlayerSkipAnimationMode.fromStoredValue(playerSkipAnimationRaw)
        }
    val (hidePlayerStatusBar, setHidePlayerStatusBar) =
        rememberPreference(HidePlayerStatusBarKey, false)
    val (hideVideo, setHideVideo) = rememberPreference(HideVideoKey, false)
    val widgetConfig by
        remember(context) { VibraWidgetStore.observeConfig(context) }
            .collectAsStateWithLifecycle(initialValue = VibraWidgetConfig())
    val widgetSurfaceLabel =
        when (widgetConfig.surfaceMode) {
            VibraWidgetSurfaceMode.TRANSLUCENT_BLUR -> stringResource(R.string.vibra_widget_mode_blur_title)
            VibraWidgetSurfaceMode.NOIR_SOLID -> stringResource(R.string.vibra_widget_mode_solid_title)
            VibraWidgetSurfaceMode.DYNAMIC_SOLID -> stringResource(R.string.vibra_widget_mode_dynamic_title)
        }

    var showLanguageDialog by rememberSaveable { mutableStateOf(false) }
    var showRoundingDialog by rememberSaveable { mutableStateOf(false) }
    var showCanvasPriorityDialog by rememberSaveable { mutableStateOf(false) }

    val canvasPriorityLabel =
        when (canvasPriority) {
            CanvasFormatPriority.AUTO -> stringResource(R.string.canvas_format_priority_auto)
            CanvasFormatPriority.APPLE_TALL -> stringResource(R.string.canvas_format_priority_apple_tall)
            CanvasFormatPriority.FULLSCREEN_CANVAS -> stringResource(R.string.canvas_format_priority_spotify)
            CanvasFormatPriority.SQUARE_COVER -> stringResource(R.string.canvas_format_priority_square)
        }

    val selectedLanguageCode = if (useSystemLanguage) "SYSTEM" else appLanguage.ifBlank { "en" }
    val languageLabel =
        when (selectedLanguageCode) {
            "SYSTEM" -> stringResource(R.string.system_default)
            "it" -> "Italiano"
            "en" -> "English"
            else -> selectedLanguageCode.uppercase()
        }

    val roundingLabel =
        when (roundingMode) {
            RoundingMode.AUTOMATIC -> stringResource(R.string.vibra_rounding_automatic)
            RoundingMode.CLASSIC -> stringResource(R.string.vibra_rounding_classic)
        }

    if (showCanvasPriorityDialog) {
        VibraSettingsSingleChoiceDialog(
            title = stringResource(R.string.canvas_format_priority_title),
            options =
                listOf(
                    VibraSettingsOption(CanvasFormatPriority.AUTO, stringResource(R.string.canvas_format_priority_auto)),
                    VibraSettingsOption(CanvasFormatPriority.APPLE_TALL, stringResource(R.string.canvas_format_priority_apple_tall)),
                    VibraSettingsOption(CanvasFormatPriority.FULLSCREEN_CANVAS, stringResource(R.string.canvas_format_priority_spotify)),
                    VibraSettingsOption(CanvasFormatPriority.SQUARE_COVER, stringResource(R.string.canvas_format_priority_square)),
                ),
            selected = canvasPriority,
            onSelect = { selected ->
                setCanvasPriorityRaw(selected.storedValue)
                showCanvasPriorityDialog = false
            },
            onDismiss = { showCanvasPriorityDialog = false },
        )
    }

    if (showLanguageDialog) {
        VibraSettingsSingleChoiceDialog(
            title = stringResource(R.string.vibra_settings_language),
            options =
                listOf(
                    VibraSettingsOption("SYSTEM", stringResource(R.string.system_default)),
                    VibraSettingsOption("en", "English"),
                    VibraSettingsOption("it", "Italiano"),
                ),
            selected = selectedLanguageCode,
            onSelect = { code ->
                if (code == "SYSTEM") {
                    setUseSystemLanguage(true)
                    setAppLanguage("SYSTEM")
                    context.findActivity()?.let { act ->
                        if (AppLocaleApplier.apply(act, null)) act.recreate()
                    }
                } else {
                    setUseSystemLanguage(false)
                    setAppLanguage(code)
                    context.findActivity()?.let { act ->
                        if (AppLocaleApplier.apply(act, code)) act.recreate()
                    }
                }
            },
            onDismiss = { showLanguageDialog = false },
            cancelLabel = stringResource(android.R.string.cancel),
        )
    }

    if (showRoundingDialog) {
        VibraSettingsSingleChoiceDialog(
            title = stringResource(R.string.vibra_rounding_title),
            options =
                listOf(
                    VibraSettingsOption(
                        RoundingMode.AUTOMATIC,
                        stringResource(R.string.vibra_rounding_automatic),
                        stringResource(R.string.vibra_rounding_description),
                    ),
                    VibraSettingsOption(
                        RoundingMode.CLASSIC,
                        stringResource(R.string.vibra_rounding_classic),
                    ),
                ),
            selected = roundingMode,
            onSelect = setRoundingMode,
            onDismiss = { showRoundingDialog = false },
            cancelLabel = stringResource(android.R.string.cancel),
        )
    }

    VibraSettingsScaffold(
        title = stringResource(R.string.appearance),
        onBack = { navController.navigateUp() },
    ) {
        item(key = "home_section", contentType = "section") {
            VibraSettingsSectionHeader(
                title = stringResource(R.string.vibra_settings_section_home),
                topPadding = 2.dp,
            )
            HomeStyleVisualPicker(
                selected = homeStyle,
                onSelect = setHomeStyle,
            )
            Spacer(modifier = Modifier.height(10.dp))
            VibraSettingsCard {
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.vibra_home_show_section_titles_title),
                        subtitle = stringResource(R.string.vibra_home_show_section_titles_desc),
                        checked = showSectionTitles,
                        onCheckedChange = setShowSectionTitles,
                        enabled = homeStyle == HomeStyle.VIBRA,
                    )
                }
            }
        }

        item(key = "interface_section", contentType = "section") {
            VibraSettingsSectionHeader(title = stringResource(R.string.vibra_settings_section_interface))
            VibraSettingsCard {
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.vibra_settings_language),
                        value = languageLabel,
                        onClick = { showLanguageDialog = true },
                    )
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.pure_black),
                        subtitle = stringResource(R.string.vibra_settings_pure_black_desc),
                        checked = pureBlack,
                        onCheckedChange = setPureBlack,
                    )
                }
                row {
                    val renderModeAutoLabel = stringResource(R.string.vibra_settings_render_mode_auto)
                    val renderModeFullLabel = stringResource(R.string.vibra_settings_render_mode_full)
                    val renderModeLiteLabel = stringResource(R.string.vibra_settings_render_mode_lite)
                    val renderModeOptions =
                        remember(renderModeAutoLabel, renderModeFullLabel, renderModeLiteLabel) {
                            listOf(
                                VibraRenderModePreference.AUTO to renderModeAutoLabel,
                                VibraRenderModePreference.FULL to renderModeFullLabel,
                                VibraRenderModePreference.LITE to renderModeLiteLabel,
                            )
                        }
                    val renderModeDescription =
                        when (renderModePref) {
                            VibraRenderModePreference.AUTO ->
                                stringResource(R.string.vibra_settings_render_mode_auto_desc)
                            VibraRenderModePreference.FULL ->
                                stringResource(R.string.vibra_settings_render_mode_full_desc)
                            VibraRenderModePreference.LITE ->
                                stringResource(R.string.vibra_settings_render_mode_lite_desc)
                        }
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = stringResource(R.string.vibra_settings_render_mode_title),
                            style = VibraSettingsTokens.RowTitleStyle,
                            color = VibraTheme.colors.accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier =
                                Modifier.padding(
                                    start = VibraSettingsTokens.RowPaddingStart,
                                    end = VibraSettingsTokens.RowPaddingEnd,
                                    top = VibraSettingsTokens.RowPaddingVertical,
                                    bottom = 6.dp,
                                ),
                        )
                        VibraSettingsSegmentedRow(
                            options = renderModeOptions,
                            selected = renderModePref,
                            onSelect = { mode -> setRenderModePrefRaw(mode.name) },
                            description = renderModeDescription,
                        )
                    }
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.vibra_settings_surface_stroke_title),
                        subtitle = stringResource(R.string.vibra_settings_surface_stroke_desc),
                        checked = surfaceStrokeEnabled,
                        onCheckedChange = setSurfaceStrokeEnabled,
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.vibra_rounding_title),
                        subtitle = stringResource(R.string.vibra_rounding_description),
                        value = roundingLabel,
                        onClick = { showRoundingDialog = true },
                    )
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.vibra_reduce_motion),
                        subtitle = stringResource(R.string.vibra_reduce_motion_desc),
                        checked = disableAnimations,
                        onCheckedChange = setDisableAnimations,
                    )
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.haptics),
                        checked = enableHaptics,
                        onCheckedChange = setEnableHaptics,
                    )
                }
            }
        }

        item(key = "player_visuals_section", contentType = "section") {
            VibraSettingsSectionHeader(title = stringResource(R.string.player))
            PlayerStyleVisualPicker(
                selectedStorageKey = activePlayerStyle.storageKey,
                externalSkins = externalPlayerSkinList,
                onSelectStorageKey = setPlayerStyleRaw,
            )
            Spacer(modifier = Modifier.height(10.dp))
            VibraSettingsCard {
                row(visible = mochyPlayerModsEnabled) {
                    VibraSettingsRow(
                        title = stringResource(R.string.vibra_player_mochy_mods_title),
                        subtitle = stringResource(R.string.vibra_player_mochy_mods_desc),
                        value =
                            if (effectiveExternalSkins.isEmpty()) {
                                stringResource(R.string.vibra_player_mochy_mods_import)
                            } else {
                                pluralStringResource(
                                    R.plurals.vibra_player_mochy_skins_count,
                                    effectiveExternalSkins.size,
                                    effectiveExternalSkins.size,
                                )
                            },
                        onClick = { navController.navigate("settings/modules") },
                    )
                }
                row {
                    val skipElasticLabel = stringResource(R.string.vibra_settings_player_skip_anim_elastic)
                    val skipParallaxLabel = stringResource(R.string.vibra_settings_player_skip_anim_parallax)
                    val skipAnimationOptions =
                        remember(skipElasticLabel, skipParallaxLabel) {
                            listOf(
                                PlayerSkipAnimationMode.ELASTIC_SEAM to skipElasticLabel,
                                PlayerSkipAnimationMode.PARALLAX to skipParallaxLabel,
                            )
                        }
                    val elasticSupported =
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            renderMode == VibraRenderMode.FULL
                    val skipAnimationDesc =
                        when {
                            playerSkipAnimationMode == PlayerSkipAnimationMode.PARALLAX ->
                                stringResource(R.string.vibra_settings_player_skip_anim_parallax_desc)
                            !elasticSupported ->
                                stringResource(R.string.vibra_settings_player_skip_anim_elastic_fallback_desc)
                            else ->
                                stringResource(R.string.vibra_settings_player_skip_anim_elastic_desc)
                        }
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = stringResource(R.string.vibra_settings_player_skip_anim_title),
                            style = VibraSettingsTokens.RowTitleStyle,
                            color = VibraTheme.colors.accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier =
                                Modifier.padding(
                                    start = VibraSettingsTokens.RowPaddingStart,
                                    end = VibraSettingsTokens.RowPaddingEnd,
                                    top = VibraSettingsTokens.RowPaddingVertical,
                                    bottom = 6.dp,
                                ),
                        )
                        VibraSettingsSegmentedRow(
                            options = skipAnimationOptions,
                            selected = playerSkipAnimationMode,
                            onSelect = { mode -> setPlayerSkipAnimationRaw(mode.transitionId) },
                            description = skipAnimationDesc,
                        )
                    }
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.canvas_enabled),
                        subtitle = stringResource(R.string.canvas_enabled_desc),
                        checked = canvasEnabled,
                        onCheckedChange = setCanvasEnabled,
                    )
                }
                row(visible = canvasEnabled) {
                    VibraSettingsRow(
                        title = stringResource(R.string.canvas_format_priority_title),
                        subtitle = stringResource(R.string.canvas_format_priority_desc),
                        value = canvasPriorityLabel,
                        onClick = { showCanvasPriorityDialog = true },
                    )
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.album_motion_enabled),
                        subtitle = stringResource(R.string.album_motion_enabled_desc),
                        checked = albumMotionEnabled,
                        onCheckedChange = setAlbumMotionEnabled,
                    )
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.vibra_settings_player_artwork_video_title),
                        subtitle = stringResource(R.string.vibra_settings_player_artwork_video_desc),
                        checked = playerArtworkVideoEnabled,
                        onCheckedChange = setPlayerArtworkVideoEnabled,
                    )
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.vibra_settings_hide_player_status_bar_title),
                        subtitle = stringResource(R.string.vibra_settings_hide_player_status_bar_desc),
                        checked = hidePlayerStatusBar,
                        onCheckedChange = setHidePlayerStatusBar,
                    )
                }
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.vibra_settings_hide_videos_title),
                        subtitle = stringResource(R.string.vibra_settings_hide_videos_desc),
                        checked = hideVideo,
                        onCheckedChange = setHideVideo,
                    )
                }
            }
        }

        item(key = "widgets_section", contentType = "section") {
            VibraSettingsSectionHeader(title = stringResource(R.string.vibra_widget_settings_section))
            VibraSettingsCard {
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.vibra_widget_settings_row_title),
                        subtitle = stringResource(R.string.vibra_widget_settings_row_subtitle),
                        value = widgetSurfaceLabel,
                        onClick = {
                            context.startActivity(VibraWidgetConfigActivity.intent(context))
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeStyleVisualPicker(
    selected: HomeStyle,
    onSelect: (HomeStyle) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        HomeStylePreviewCard(
            style = HomeStyle.VIBRA,
            title = stringResource(R.string.vibra_home_style_vibra),
            subtitle = stringResource(R.string.vibra_home_style_vibra_short),
            isSelected = selected == HomeStyle.VIBRA,
            onClick = { onSelect(HomeStyle.VIBRA) },
            modifier = Modifier.weight(1f),
        )
        HomeStylePreviewCard(
            style = HomeStyle.CLASSIC,
            title = stringResource(R.string.vibra_home_style_classic),
            subtitle = stringResource(R.string.vibra_home_style_classic_short),
            isSelected = selected == HomeStyle.CLASSIC,
            onClick = { onSelect(HomeStyle.CLASSIC) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun HomeStylePreviewCard(
    style: HomeStyle,
    title: String,
    subtitle: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VibraTheme.colors
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = Liquid.spatial(LiquidSpeed.Fast),
        label = "homeStyleCardPress",
    )
    val borderColor by animateColorAsState(
        targetValue = if (isSelected) colors.accent.copy(alpha = 0.85f) else colors.surfaceStroke,
        animationSpec = Liquid.effects(LiquidSpeed.Fast),
        label = "homeStyleBorder",
    )
    val cardFill by animateColorAsState(
        targetValue = if (isSelected) Color(0xFF1E1E22).copy(alpha = 0.92f) else colors.surface,
        animationSpec = Liquid.effects(LiquidSpeed.Fast),
        label = "homeStyleFill",
    )
    val previewStrokeColor by animateColorAsState(
        targetValue = if (isSelected) Color.White.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.08f),
        animationSpec = Liquid.effects(LiquidSpeed.Fast),
        label = "homeStylePreviewStroke",
    )

    Column(
        modifier =
            modifier
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                }.clip(VibraSettingsTokens.CardShape)
                .background(cardFill, VibraSettingsTokens.CardShape)
                .border(
                    width = if (isSelected) 1.5.dp else 1.dp,
                    color = borderColor,
                    shape = VibraSettingsTokens.CardShape,
                ).semantics { this.selected = isSelected }
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.RadioButton,
                ) {
                    if (!isSelected) {
                        haptics.confirm()
                        onClick()
                    } else {
                        haptics.press()
                    }
                }.padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 12.dp),
    ) {
        HomeLayoutWireframePreview(
            style = style,
            isSelected = isSelected,
            strokeColor = previewStrokeColor,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(150.dp),
        )

        Spacer(modifier = Modifier.height(11.dp))

        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title,
                style =
                    TextStyle(
                        fontFamily = VibraSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.5.sp,
                        lineHeight = 19.sp,
                    ),
                color = colors.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            VibraSettingsRadio(selected = isSelected)
        }

        Text(
            text = subtitle,
            style =
                TextStyle(
                    fontFamily = VibraSans,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp,
                    lineHeight = 15.5.sp,
                ),
            color = colors.secondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 3.dp),
        )
    }
}

/**
 * Miniature Noir wireframe preview of Vibra Bento vs Classic home layouts.
 * Drawn via `drawWithCache` (zero per-frame allocations, zero live blur, decorative semantics cleared).
 */
@Composable
private fun HomeLayoutWireframePreview(
    style: HomeStyle,
    isSelected: Boolean,
    strokeColor: Color,
    modifier: Modifier = Modifier,
) {
    val activeAlpha = if (isSelected) 1f else 0.72f
    Box(
        modifier =
            modifier
                .clearAndSetSemantics {}
                .clip(HomePreviewFrameShape)
                .background(Color(0xFF0A0A0D), HomePreviewFrameShape)
                .border(0.75.dp, strokeColor, HomePreviewFrameShape)
                .drawWithCache {
                    val w = size.width
                    val h = size.height
                    val pad = w * 0.075f
                    val innerW = w - pad * 2f
                    val gap = w * 0.04f

                    val topAuraBrush =
                        Brush.radialGradient(
                            colorStops =
                                arrayOf(
                                    0.0f to HomePreviewGlowViolet.copy(alpha = 0.24f * activeAlpha),
                                    0.55f to HomePreviewGlowBlue.copy(alpha = 0.08f * activeAlpha),
                                    1.0f to Color.Transparent,
                                ),
                            center = Offset(w * 0.38f, h * 0.28f),
                            radius = w * 0.75f,
                        )
                    val bentoHeroBrush =
                        Brush.linearGradient(
                            colors =
                                listOf(
                                    HomePreviewGlowViolet.copy(alpha = 0.36f * activeAlpha),
                                    HomePreviewGlowBlue.copy(alpha = 0.20f * activeAlpha),
                                    Color(0xFF1A1A22),
                                ),
                            start = Offset(pad, h * 0.20f),
                            end = Offset(pad + innerW * 0.56f, h * 0.72f),
                        )
                    val surfaceSoft = Color.White.copy(alpha = 0.09f * activeAlpha)
                    val surfaceMed = Color.White.copy(alpha = 0.14f * activeAlpha)
                    val lineBright = Color.White.copy(alpha = 0.76f * activeAlpha)
                    val lineMuted = Color.White.copy(alpha = 0.28f * activeAlpha)
                    val dockFill = Color.White.copy(alpha = 0.12f * activeAlpha)
                    val dockHighlight = Color.White.copy(alpha = 0.52f * activeAlpha)

                    onDrawBehind {
                        // Top miniature header
                        val headerY = h * 0.095f
                        if (style == HomeStyle.VIBRA) {
                            // Subtle Bento top atmospheric glow
                            drawRect(brush = topAuraBrush)

                            // Mini brand mark + Play pill
                            drawRoundRect(
                                color = lineBright,
                                topLeft = Offset(pad, headerY),
                                size = Size(innerW * 0.24f, h * 0.042f),
                                cornerRadius = CornerRadius(h * 0.02f),
                            )
                            drawRoundRect(
                                color = Color.White.copy(alpha = 0.85f * activeAlpha),
                                topLeft = Offset(w - pad - innerW * 0.26f, headerY - h * 0.008f),
                                size = Size(innerW * 0.26f, h * 0.060f),
                                cornerRadius = CornerRadius(h * 0.03f),
                            )

                            // Editorial For You asymmetric Bento mosaic
                            val bentoTop = h * 0.21f
                            val bentoH = h * 0.42f
                            val leftW = innerW * 0.53f
                            val rightW = innerW - leftW - gap
                            val rightX = pad + leftW + gap
                            val cardR = CornerRadius(w * 0.075f)

                            // Large hero Bento card (left)
                            drawRoundRect(
                                brush = bentoHeroBrush,
                                topLeft = Offset(pad, bentoTop),
                                size = Size(leftW, bentoH),
                                cornerRadius = cardR,
                            )
                            // Micro title & subtitle inside hero card
                            drawRoundRect(
                                color = lineBright,
                                topLeft = Offset(pad + leftW * 0.12f, bentoTop + bentoH * 0.66f),
                                size = Size(leftW * 0.62f, h * 0.028f),
                                cornerRadius = CornerRadius(4f),
                            )
                            drawRoundRect(
                                color = lineMuted,
                                topLeft = Offset(pad + leftW * 0.12f, bentoTop + bentoH * 0.78f),
                                size = Size(leftW * 0.44f, h * 0.022f),
                                cornerRadius = CornerRadius(4f),
                            )

                            // Two stacked Bento cards (right)
                            val rightH = (bentoH - gap) / 2f
                            drawRoundRect(
                                color = surfaceMed,
                                topLeft = Offset(rightX, bentoTop),
                                size = Size(rightW, rightH),
                                cornerRadius = cardR,
                            )
                            drawRoundRect(
                                color = lineBright.copy(alpha = 0.45f * activeAlpha),
                                topLeft = Offset(rightX + rightW * 0.14f, bentoTop + rightH * 0.65f),
                                size = Size(rightW * 0.58f, h * 0.022f),
                                cornerRadius = CornerRadius(3f),
                            )
                            drawRoundRect(
                                color = surfaceSoft,
                                topLeft = Offset(rightX, bentoTop + rightH + gap),
                                size = Size(rightW, rightH),
                                cornerRadius = cardR,
                            )
                            drawCircle(
                                color = Color.White.copy(alpha = 0.24f * activeAlpha),
                                radius = rightH * 0.24f,
                                center = Offset(rightX + rightW * 0.34f, bentoTop + rightH + gap + rightH * 0.46f),
                            )

                            // Secondary strip below Bento
                            val row2Top = bentoTop + bentoH + gap
                            val row2H = h * 0.12f
                            val halfW = (innerW - gap) / 2f
                            drawRoundRect(
                                color = surfaceSoft,
                                topLeft = Offset(pad, row2Top),
                                size = Size(halfW, row2H),
                                cornerRadius = CornerRadius(w * 0.055f),
                            )
                            drawRoundRect(
                                color = surfaceSoft,
                                topLeft = Offset(pad + halfW + gap, row2Top),
                                size = Size(halfW, row2H),
                                cornerRadius = CornerRadius(w * 0.055f),
                            )
                        } else {
                            // Classic layout: Greeting + Filter chips
                            drawRoundRect(
                                color = lineBright,
                                topLeft = Offset(pad, headerY),
                                size = Size(innerW * 0.48f, h * 0.044f),
                                cornerRadius = CornerRadius(4f),
                            )
                            val chipY = h * 0.18f
                            val chipH = h * 0.052f
                            val chipW1 = innerW * 0.28f
                            val chipW2 = innerW * 0.32f
                            val chipW3 = innerW * 0.24f
                            drawRoundRect(
                                color = surfaceMed,
                                topLeft = Offset(pad, chipY),
                                size = Size(chipW1, chipH),
                                cornerRadius = CornerRadius(chipH / 2f),
                            )
                            drawRoundRect(
                                color = surfaceSoft,
                                topLeft = Offset(pad + chipW1 + gap * 0.7f, chipY),
                                size = Size(chipW2, chipH),
                                cornerRadius = CornerRadius(chipH / 2f),
                            )
                            drawRoundRect(
                                color = surfaceSoft,
                                topLeft = Offset(pad + chipW1 + chipW2 + gap * 1.4f, chipY),
                                size = Size(chipW3, chipH),
                                cornerRadius = CornerRadius(chipH / 2f),
                            )

                            // Quick Picks 2x2 compact rows
                            val qpTop = h * 0.28f
                            val qpW = (innerW - gap) / 2f
                            val qpH = h * 0.105f
                            for (r in 0..1) {
                                for (c in 0..1) {
                                    val x = pad + c * (qpW + gap)
                                    val y = qpTop + r * (qpH + gap * 0.7f)
                                    drawRoundRect(
                                        color = surfaceSoft,
                                        topLeft = Offset(x, y),
                                        size = Size(qpW, qpH),
                                        cornerRadius = CornerRadius(w * 0.04f),
                                    )
                                    val thumb = qpH * 0.68f
                                    drawRoundRect(
                                        color = surfaceMed,
                                        topLeft = Offset(x + qpH * 0.16f, y + qpH * 0.16f),
                                        size = Size(thumb, thumb),
                                        cornerRadius = CornerRadius(w * 0.025f),
                                    )
                                    drawRoundRect(
                                        color = lineMuted,
                                        topLeft = Offset(x + thumb + qpH * 0.32f, y + qpH * 0.38f),
                                        size = Size(qpW - thumb - qpH * 0.48f, h * 0.020f),
                                        cornerRadius = CornerRadius(3f),
                                    )
                                }
                            }

                            // Horizontal carousel shelf (3 square covers, 3rd peeking off edge)
                            val shelfLabelY = h * 0.545f
                            drawRoundRect(
                                color = lineMuted,
                                topLeft = Offset(pad, shelfLabelY),
                                size = Size(innerW * 0.34f, h * 0.024f),
                                cornerRadius = CornerRadius(3f),
                            )
                            val coverTop = h * 0.595f
                            val coverSize = innerW * 0.34f
                            for (i in 0..2) {
                                val cx = pad + i * (coverSize + gap)
                                drawRoundRect(
                                    color = if (i == 0) surfaceMed else surfaceSoft,
                                    topLeft = Offset(cx, coverTop),
                                    size = Size(coverSize, coverSize * 0.72f),
                                    cornerRadius = CornerRadius(w * 0.05f),
                                )
                            }
                        }

                        // Universal Vibra Dock at the bottom of both previews
                        val dockH = h * 0.095f
                        val dockY = h - pad * 0.9f - dockH
                        val circleSize = dockH
                        val pillX = pad + circleSize + gap * 0.7f
                        val pillW = innerW - (circleSize + gap * 0.7f) * 2f
                        drawCircle(
                            color = dockFill,
                            radius = circleSize / 2f,
                            center = Offset(pad + circleSize / 2f, dockY + dockH / 2f),
                        )
                        drawRoundRect(
                            color = dockFill,
                            topLeft = Offset(pillX, dockY),
                            size = Size(pillW, dockH),
                            cornerRadius = CornerRadius(dockH / 2f),
                        )
                        drawRoundRect(
                            color = dockHighlight,
                            topLeft = Offset(pillX + pillW * 0.24f, dockY + dockH * 0.38f),
                            size = Size(pillW * 0.42f, dockH * 0.24f),
                            cornerRadius = CornerRadius(dockH * 0.12f),
                        )
                        drawCircle(
                            color = dockFill,
                            radius = circleSize / 2f,
                            center = Offset(w - pad - circleSize / 2f, dockY + dockH / 2f),
                        )
                    }
                },
    )
}

@Composable
private fun PlayerStyleVisualPicker(
    selectedStorageKey: String,
    externalSkins: PlayerSkinList,
    onSelectStorageKey: (String) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PlayerStylePreviewCard(
                spec = PlayerStyleSpec.Vibra,
                title = stringResource(R.string.vibra_player_style_vibra),
                subtitle = stringResource(R.string.vibra_player_style_vibra_short),
                isSelected = selectedStorageKey == PlayerStyleSpec.Vibra.storageKey,
                onClick = { onSelectStorageKey(PlayerStyleSpec.Vibra.storageKey) },
                modifier = Modifier.weight(1f),
            )
            PlayerStylePreviewCard(
                spec = PlayerStyleSpec.Classic,
                title = stringResource(R.string.vibra_player_style_classic),
                subtitle = stringResource(R.string.vibra_player_style_classic_short),
                isSelected = selectedStorageKey == PlayerStyleSpec.Classic.storageKey,
                onClick = { onSelectStorageKey(PlayerStyleSpec.Classic.storageKey) },
                modifier = Modifier.weight(1f),
            )
        }
        externalSkins.items.chunked(2).forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                pair.forEach { skin ->
                    PlayerStylePreviewCard(
                        spec = skin,
                        title = skin.displayName.ifBlank { skin.id },
                        subtitle = skin.localizedSubtitle(),
                        isSelected = selectedStorageKey == skin.storageKey,
                        onClick = { onSelectStorageKey(skin.storageKey) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (pair.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun PlayerStylePreviewCard(
    spec: PlayerStyleSpec,
    title: String,
    subtitle: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VibraTheme.colors
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val pressScaleState =
        animateFloatAsState(
            targetValue = if (pressed) 0.97f else 1f,
            animationSpec = Liquid.spatial(LiquidSpeed.Fast),
            label = "playerStyleCardPress",
        )
    val borderColor by animateColorAsState(
        targetValue = if (isSelected) colors.accent.copy(alpha = 0.85f) else colors.surfaceStroke,
        animationSpec = Liquid.effects(LiquidSpeed.Fast),
        label = "playerStyleBorder",
    )
    val cardFill by animateColorAsState(
        targetValue = if (isSelected) Color(0xFF1E1E22).copy(alpha = 0.92f) else colors.surface,
        animationSpec = Liquid.effects(LiquidSpeed.Fast),
        label = "playerStyleFill",
    )
    val previewStrokeColor by animateColorAsState(
        targetValue = if (isSelected) Color.White.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.08f),
        animationSpec = Liquid.effects(LiquidSpeed.Fast),
        label = "playerStylePreviewStroke",
    )

    Column(
        modifier =
            modifier
                .graphicsLayer {
                    val s = pressScaleState.value
                    scaleX = s
                    scaleY = s
                }.clip(VibraSettingsTokens.CardShape)
                .background(cardFill, VibraSettingsTokens.CardShape)
                .border(
                    width = if (isSelected) 1.5.dp else 1.dp,
                    color = borderColor,
                    shape = VibraSettingsTokens.CardShape,
                ).semantics { this.selected = isSelected }
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.RadioButton,
                ) {
                    if (!isSelected) {
                        haptics.confirm()
                        onClick()
                    } else {
                        haptics.press()
                    }
                }.padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 12.dp),
    ) {
        PlayerStyleWireframePreview(
            spec = spec,
            isSelected = isSelected,
            strokeColor = previewStrokeColor,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(150.dp),
        )

        Spacer(modifier = Modifier.height(11.dp))

        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title,
                style =
                    TextStyle(
                        fontFamily = VibraSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.5.sp,
                        lineHeight = 19.sp,
                    ),
                color = colors.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            VibraSettingsRadio(selected = isSelected)
        }

        Text(
            text = subtitle,
            style =
                TextStyle(
                    fontFamily = VibraSans,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp,
                    lineHeight = 15.5.sp,
                ),
            color = colors.secondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 3.dp),
        )
    }
}

/**
 * Miniature Noir wireframe preview of any [PlayerStyleSpec] (built-in `vibra`, `Classic`, or
 * declarative Mochy player skins). Hybrid 1B compliant (`RoundedCornerShape`), `drawWithCache`
 * pre-built static paths (0 alloc/frame, 0 live blur).
 */
@Composable
private fun PlayerStyleWireframePreview(
    spec: PlayerStyleSpec,
    isSelected: Boolean,
    strokeColor: Color,
    modifier: Modifier = Modifier,
) {
    val activeAlpha = if (isSelected) 1f else 0.72f
    Box(
        modifier =
            modifier
                .clearAndSetSemantics {}
                .clip(PlayerPreviewFrameShape)
                .background(Color(0xFF0A0A0D), PlayerPreviewFrameShape)
                .border(0.75.dp, strokeColor, PlayerPreviewFrameShape)
                .drawWithCache {
                    val w = size.width
                    val h = size.height
                    val pad = w * 0.095f
                    val innerW = w - pad * 2f
                    val baseAccent = spec.fixedAccentColorArgb?.let { Color(it) } ?: HomePreviewGlowViolet
                    val accentColor = baseAccent.copy(alpha = 0.92f * activeAlpha)
                    val accentOnGlyph = resolveHighContrastOnColor(baseAccent).copy(alpha = activeAlpha)
                    val whiteFill = Color.White.copy(alpha = 0.94f * activeAlpha)
                    val darkGlyph = Color(0xFF14141A).copy(alpha = activeAlpha)
                    val trackMuted = Color.White.copy(alpha = 0.22f * activeAlpha)
                    val btnGlass = Color.White.copy(alpha = 0.13f * activeAlpha)
                    val plainGlyphDot = Color.White.copy(alpha = 0.72f * activeAlpha)
                    val lineBright = Color.White.copy(alpha = 0.80f * activeAlpha)
                    val lineMuted = Color.White.copy(alpha = 0.34f * activeAlpha)

                    val coverBrush =
                        Brush.verticalGradient(
                            colorStops =
                                arrayOf(
                                    0.0f to baseAccent.copy(alpha = 0.44f * activeAlpha),
                                    0.42f to HomePreviewGlowBlue.copy(alpha = 0.24f * activeAlpha),
                                    0.66f to Color(0xFF0A0A0D),
                                    1.0f to Color(0xFF0A0A0D),
                                ),
                        )

                    val seekY = h * 0.655f
                    val seekEndX = pad + innerW
                    val playedFrac = 0.56f
                    val thumbX = pad + innerW * playedFrac
                    val strokePx = (h * 0.024f).coerceAtLeast(2f)
                    val waveStroke = Stroke(width = strokePx, cap = StrokeCap.Round)

                    // Pre-build static wave & 12-lobe cookie paths only when used by this spec (0 alloc/frame).
                    val playY = h * 0.815f
                    val playR = h * 0.095f
                    val playCx = w * 0.5f
                    val wavePath =
                        if (spec.seekBarStyle == PlayerSeekBarStyle.WAVY_VIBRA) {
                            Path().apply {
                                val endX = (thumbX - w * 0.045f).coerceAtLeast(pad + 2f)
                                val amp = h * 0.017f
                                val waveLen = innerW * 0.18f
                                moveTo(pad, seekY)
                                val steps = 28
                                for (i in 1..steps) {
                                    val x = pad + (endX - pad) * (i.toFloat() / steps)
                                    val ramp = ((x - pad) / waveLen).coerceAtMost(1f)
                                    val y = seekY + amp * ramp * sin(((x - pad) / waveLen) * 2f * PI.toFloat())
                                    lineTo(x, y)
                                }
                            }
                        } else {
                            null
                        }

                    val cookiePath =
                        if (spec.playButtonStyle == PlayerPlayButtonStyle.COOKIE_ACCENT) {
                            Path().apply {
                                val samples = 72
                                for (i in 0 until samples) {
                                    val theta = (i.toFloat() / samples) * (2f * PI.toFloat())
                                    val r = playR * (0.91f + 0.09f * cos(12f * theta))
                                    val px = playCx + r * cos(theta)
                                    val py = playY + r * sin(theta)
                                    if (i == 0) moveTo(px, py) else lineTo(px, py)
                                }
                                close()
                            }
                        } else {
                            null
                        }

                    // Pre-build pause bars inside Play button.
                    val isPlainPlay = spec.playButtonStyle == PlayerPlayButtonStyle.PLAIN_GLYPH
                    val barW = playR * if (isPlainPlay) 0.30f else 0.24f
                    val barH = playR * if (isPlainPlay) 0.90f else 0.72f
                    val barGap = playR * if (isPlainPlay) 0.22f else 0.18f
                    val barCorner = CornerRadius(barW * 0.5f)
                    val playGlyphColor =
                        when (spec.playButtonStyle) {
                            PlayerPlayButtonStyle.COOKIE_ACCENT,
                            PlayerPlayButtonStyle.CIRCLE_ACCENT -> accentOnGlyph
                            PlayerPlayButtonStyle.CIRCLE_CONTRAST -> darkGlyph
                            PlayerPlayButtonStyle.PLAIN_GLYPH -> whiteFill
                        }
                    val seekFill =
                        if (spec.fixedAccentColorArgb != null) {
                            accentColor
                        } else if (spec.seekBarStyle == PlayerSeekBarStyle.APPLE_LINE) {
                            whiteFill
                        } else {
                            accentColor
                        }

                    onDrawBehind {
                        // Full-bleed atmospheric artwork top dissolving into Noir canvas
                        drawRect(brush = coverBrush)

                        // Subtle top-left & top-right mini TopBar dots
                        val topBarY = h * 0.10f
                        val topDotR = h * 0.035f
                        drawCircle(color = btnGlass, radius = topDotR, center = Offset(pad + topDotR, topBarY))
                        drawCircle(color = btnGlass, radius = topDotR, center = Offset(w - pad - topDotR, topBarY))

                        // Track title & artist lines
                        drawRoundRect(
                            color = lineBright,
                            topLeft = Offset(pad, h * 0.46f),
                            size = Size(innerW * 0.62f, h * 0.040f),
                            cornerRadius = CornerRadius(h * 0.02f),
                        )
                        drawRoundRect(
                            color = lineMuted,
                            topLeft = Offset(pad, h * 0.525f),
                            size = Size(innerW * 0.40f, h * 0.028f),
                            cornerRadius = CornerRadius(h * 0.014f),
                        )

                        // Progress bar: WAVY_VIBRA, APPLE_LINE, or SLIM_LINE
                        when (spec.seekBarStyle) {
                            PlayerSeekBarStyle.WAVY_VIBRA -> {
                                if (wavePath != null) {
                                    drawPath(path = wavePath, color = seekFill, style = waveStroke)
                                }
                                val thumbW = w * 0.024f
                                val thumbH = h * 0.072f
                                drawRoundRect(
                                    color = seekFill,
                                    topLeft = Offset(thumbX - thumbW * 0.5f, seekY - thumbH * 0.5f),
                                    size = Size(thumbW, thumbH),
                                    cornerRadius = CornerRadius(thumbW * 0.5f),
                                )
                                val restStart = thumbX + w * 0.045f
                                if (restStart < seekEndX) {
                                    drawLine(
                                        color = trackMuted,
                                        start = Offset(restStart, seekY),
                                        end = Offset(seekEndX, seekY),
                                        strokeWidth = strokePx * 0.72f,
                                        cap = StrokeCap.Round,
                                    )
                                }
                            }

                            PlayerSeekBarStyle.APPLE_LINE -> {
                                val capsuleH = h * 0.036f
                                val capsuleTop = seekY - capsuleH * 0.5f
                                val capsuleR = CornerRadius(capsuleH * 0.5f)
                                drawRoundRect(
                                    color = trackMuted,
                                    topLeft = Offset(pad, capsuleTop),
                                    size = Size(innerW, capsuleH),
                                    cornerRadius = capsuleR,
                                )
                                drawRoundRect(
                                    color = seekFill,
                                    topLeft = Offset(pad, capsuleTop),
                                    size = Size(innerW * playedFrac, capsuleH),
                                    cornerRadius = capsuleR,
                                )
                            }

                            PlayerSeekBarStyle.SLIM_LINE -> {
                                val slimH = h * 0.024f
                                val slimTop = seekY - slimH * 0.5f
                                val slimR = CornerRadius(slimH * 0.5f)
                                drawRoundRect(
                                    color = trackMuted,
                                    topLeft = Offset(pad, slimTop),
                                    size = Size(innerW, slimH),
                                    cornerRadius = slimR,
                                )
                                drawRoundRect(
                                    color = seekFill,
                                    topLeft = Offset(pad, slimTop),
                                    size = Size(innerW * playedFrac, slimH),
                                    cornerRadius = slimR,
                                )
                                drawCircle(
                                    color = seekFill,
                                    radius = h * 0.034f,
                                    center = Offset(thumbX, seekY),
                                )
                            }
                        }

                        // Flanking transport buttons (GLASS_CIRCLE vs PLAIN_GLYPH)
                        val innerOffset = innerW * 0.25f
                        val outerOffset = innerW * 0.44f
                        if (spec.transportButtonStyle == PlayerTransportButtonStyle.PLAIN_GLYPH) {
                            val dotR = h * 0.030f
                            drawCircle(color = plainGlyphDot, radius = dotR, center = Offset(playCx - outerOffset, playY))
                            drawCircle(color = plainGlyphDot, radius = dotR * 1.15f, center = Offset(playCx - innerOffset, playY))
                            drawCircle(color = plainGlyphDot, radius = dotR * 1.15f, center = Offset(playCx + innerOffset, playY))
                            drawCircle(color = plainGlyphDot, radius = dotR, center = Offset(playCx + outerOffset, playY))
                        } else {
                            val sideR = h * 0.062f
                            drawCircle(color = btnGlass, radius = sideR, center = Offset(playCx - outerOffset, playY))
                            drawCircle(color = btnGlass, radius = sideR, center = Offset(playCx - innerOffset, playY))
                            drawCircle(color = btnGlass, radius = sideR, center = Offset(playCx + innerOffset, playY))
                            drawCircle(color = btnGlass, radius = sideR, center = Offset(playCx + outerOffset, playY))
                        }

                        // Central Play/Pause button
                        when (spec.playButtonStyle) {
                            PlayerPlayButtonStyle.COOKIE_ACCENT -> {
                                if (cookiePath != null) drawPath(path = cookiePath, color = accentColor)
                            }
                            PlayerPlayButtonStyle.CIRCLE_CONTRAST -> {
                                drawCircle(color = whiteFill, radius = playR, center = Offset(playCx, playY))
                            }
                            PlayerPlayButtonStyle.CIRCLE_ACCENT -> {
                                drawCircle(color = accentColor, radius = playR, center = Offset(playCx, playY))
                            }
                            PlayerPlayButtonStyle.PLAIN_GLYPH -> Unit
                        }

                        // Contrasting Pause glyph inside Play button
                        drawRoundRect(
                            color = playGlyphColor,
                            topLeft = Offset(playCx - barGap * 0.5f - barW, playY - barH * 0.5f),
                            size = Size(barW, barH),
                            cornerRadius = barCorner,
                        )
                        drawRoundRect(
                            color = playGlyphColor,
                            topLeft = Offset(playCx + barGap * 0.5f, playY - barH * 0.5f),
                            size = Size(barW, barH),
                            cornerRadius = barCorner,
                        )
                    }
                },
    )
}

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
