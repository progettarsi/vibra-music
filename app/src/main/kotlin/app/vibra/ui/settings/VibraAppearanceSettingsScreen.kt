/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.settings

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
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
import app.vibra.ui.theme.SmoothCornerShape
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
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
import app.vibra.canvas.CanvasEnabledKey
import app.vibra.widget.VibraWidgetConfig
import app.vibra.widget.VibraWidgetConfigActivity
import app.vibra.widget.VibraWidgetStore
import app.vibra.widget.VibraWidgetSurfaceMode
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
import moe.rukamori.archivetune.constants.HidePlayerStatusBarKey
import moe.rukamori.archivetune.constants.HideVideoKey
import moe.rukamori.archivetune.constants.PlayerArtworkVideoEnabledKey
import moe.rukamori.archivetune.constants.HomeShowSectionTitlesKey
import moe.rukamori.archivetune.constants.HomeStyle
import moe.rukamori.archivetune.constants.HomeStyleKey
import moe.rukamori.archivetune.constants.PureBlackKey
import moe.rukamori.archivetune.constants.SurfaceStrokeEnabledKey
import moe.rukamori.archivetune.constants.UseSystemLanguageKey
import moe.rukamori.archivetune.settings.AppLocaleApplier
import moe.rukamori.archivetune.utils.isLowRamDevice
import moe.rukamori.archivetune.utils.rememberEnumPreference
import moe.rukamori.archivetune.utils.rememberPreference

private val HomePreviewFrameShape = SmoothCornerShape(14.dp)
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
    val (homeStyle, setHomeStyle) = rememberEnumPreference(HomeStyleKey, HomeStyle.VIBRA)
    val (showSectionTitles, setShowSectionTitles) = rememberPreference(HomeShowSectionTitlesKey, false)

    val (useSystemLanguage, setUseSystemLanguage) = rememberPreference(UseSystemLanguageKey, true)
    val (appLanguage, setAppLanguage) = rememberPreference(AppLanguageKey, "en")
    val (pureBlack, setPureBlack) = rememberPreference(PureBlackKey, false)
    val (surfaceStrokeEnabled, setSurfaceStrokeEnabled) = rememberPreference(SurfaceStrokeEnabledKey, false)
    val (roundingMode, setRoundingMode) = rememberEnumPreference(RoundingModeKey, RoundingMode.AUTOMATIC)
    val (disableAnimations, setDisableAnimations) = rememberPreference(DisableAnimationsKey, context.isLowRamDevice())
    val (enableHaptics, setEnableHaptics) = rememberPreference(EnableHapticFeedbackKey, true)
    val (canvasEnabled, setCanvasEnabled) = rememberPreference(CanvasEnabledKey, true)
    val (playerArtworkVideoEnabled, setPlayerArtworkVideoEnabled) =
        rememberPreference(PlayerArtworkVideoEnabledKey, true)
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
            VibraSettingsCard {
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.canvas_enabled),
                        subtitle = stringResource(R.string.canvas_enabled_desc),
                        checked = canvasEnabled,
                        onCheckedChange = setCanvasEnabled,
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

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
