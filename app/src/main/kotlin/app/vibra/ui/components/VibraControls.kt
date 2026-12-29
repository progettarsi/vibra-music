/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.VibraPressScale
import app.vibra.ui.motion.vibraPressScale
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme

/**
 * 40 dp stadium filter chip (Figma Chip):
 * Selected = white #FFFFFF fill + dark #14141A text;
 * Unselected = Noir glass fill + #FFFFFF text.
 */
@Composable
fun VibraChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    useRealBlur: Boolean = false,
    blurRadius: Dp = VibraBlurTokens.SurfaceBlur,
    enabled: Boolean = true,
    useTickHaptic: Boolean = false,
    role: VibraGlassRole = VibraGlassRole.Content,
) {
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val selectedProgress by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = VibraMotion.screen(),
        label = "chipSelected",
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) VibraNoir.OnAccent else VibraNoir.Accent,
        animationSpec = VibraMotion.screen(),
        label = "chipText",
    )
    val vibraColors = VibraTheme.colors
    val screenTint = app.vibra.ui.theme.LocalVibraContentSurfaceTint.current
    val surfaceStroke =
        if (role == VibraGlassRole.Content) {
            app.vibra.ui.theme.resolveContentGlassStroke(vibraColors.surfaceStroke, screenTint)
        } else {
            vibraColors.surfaceStroke
        }
    val strokeAlpha = (1f - selectedProgress).coerceIn(0f, 1f)
    val baseSurfaceMod =
        if (useRealBlur) {
            val blurTint =
                if (role == VibraGlassRole.Content) {
                    if (pressed && enabled) vibraColors.contentGlassTapped else Color.Unspecified
                } else {
                    if (pressed && enabled) VibraNoir.TappedSurface else VibraNoir.Surface
                }
            Modifier.vibraGlassSurface(
                shape = CircleShape,
                blurRadius = blurRadius,
                tint = blurTint,
                strokeColor = Color.Transparent,
                enabled = useRealBlur && selectedProgress < 0.995f,
                role = role,
            )
        } else {
            val fallbackFill =
                if (role == VibraGlassRole.Content) {
                    val baseFill = if (pressed && enabled) vibraColors.contentGlassTapped else vibraColors.contentGlassFallback
                    app.vibra.ui.theme.resolveContentGlassColor(baseFill, screenTint)
                } else {
                    if (pressed && enabled) VibraNoir.TappedSurface else VibraNoir.Surface
                }
            Modifier
                .clip(CircleShape)
                .background(fallbackFill, CircleShape)
        }
    val surfaceMod =
        baseSurfaceMod
            .drawWithContent {
                if (selectedProgress > 0.001f) {
                    drawRect(VibraNoir.Accent.copy(alpha = selectedProgress))
                }
                drawContent()
            }
            .then(
                if (strokeAlpha > 0.001f && surfaceStroke.alpha > 0f) {
                    Modifier.border(
                        width = 1.dp,
                        color = surfaceStroke.copy(alpha = surfaceStroke.alpha * strokeAlpha),
                        shape = CircleShape,
                    )
                } else {
                    Modifier
                },
            )

    Box(
        modifier =
            modifier
                .heightIn(min = VibraDimens.ChipHeight)
                .vibraPressScale(pressed && enabled, VibraPressScale.Card)
                .then(surfaceMod)
                .then(
                    if (enabled) {
                        Modifier.clickable(
                            interactionSource = interactionSource,
                            indication = null,
                            role = Role.Tab,
                            onClick = {
                                if (useTickHaptic) haptics.tick() else haptics.press()
                                onClick()
                            },
                        )
                    } else {
                        Modifier
                    },
                ).padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = textColor,
            maxLines = 1,
        )
    }
}

/** Custom Noir 48×28 dp pill switch (Figma Switch 59225:5389). */
@Composable
fun VibraSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val haptics = rememberVibraHaptics()
    val trackColor by animateColorAsState(
        targetValue = if (checked) VibraNoir.Accent else Color(0xFF2C2C30),
        animationSpec = VibraMotion.screen(),
        label = "switchTrack",
    )
    val thumbColor by animateColorAsState(
        targetValue = if (checked) VibraNoir.OnAccent else VibraNoir.Muted,
        animationSpec = VibraMotion.screen(),
        label = "switchThumb",
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 23.dp else 3.dp,
        animationSpec = VibraMotion.expand(),
        label = "switchOffset",
    )
    val clickMod =
        if (onCheckedChange != null) {
            Modifier.clickable(enabled = enabled, role = Role.Switch) {
                haptics.toggle(!checked)
                onCheckedChange(!checked)
            }
        } else {
            Modifier
        }

    Box(
        modifier =
            modifier
                .size(width = 48.dp, height = 28.dp)
                .clip(CircleShape)
                .background(trackColor.copy(alpha = if (enabled) 1f else 0.45f))
                .then(clickMod),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier =
                Modifier
                    .offset(x = thumbOffset)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(thumbColor),
        )
    }
}

/** Monochrome 22 dp radio indicator (Figma Radio). */
@Composable
fun VibraRadio(
    selected: Boolean,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberVibraHaptics()
    val ringColor by animateColorAsState(
        targetValue = if (selected) VibraNoir.Accent else Color(0x40FFFFFF),
        animationSpec = VibraMotion.screen(),
        label = "radioRing",
    )
    val dotScale by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = VibraMotion.expand(),
        label = "radioDot",
    )
    val clickMod =
        if (onClick != null) {
            Modifier.clickable(role = Role.RadioButton) {
                haptics.press()
                onClick()
            }
        } else {
            Modifier
        }

    Box(
        modifier =
            modifier
                .size(22.dp)
                .clip(CircleShape)
                .border(2.dp, ringColor, CircleShape)
                .then(clickMod),
        contentAlignment = Alignment.Center,
    ) {
        if (dotScale > 0.01f) {
            Box(
                modifier =
                    Modifier
                        .size(10.dp)
                        .graphicsLayer {
                            scaleX = dotScale
                            scaleY = dotScale
                        }.clip(CircleShape)
                        .background(VibraNoir.Accent),
            )
        }
    }
}

/**
 * Monochrome 22 dp rounded-square checkbox for multi-selection.
 * Uses hardware-analytic [RoundedCornerShape] so it stays Hybrid 1B compliant inside LazyColumns.
 */
@Composable
fun VibraCheckbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberVibraHaptics()
    val shape = RoundedCornerShape(7.dp)
    val fillColor by animateColorAsState(
        targetValue = if (checked) VibraNoir.Accent else Color.Transparent,
        animationSpec = VibraMotion.screen(),
        label = "checkboxFill",
    )
    val borderColor by animateColorAsState(
        targetValue = if (checked) VibraNoir.Accent else Color(0x52FFFFFF),
        animationSpec = VibraMotion.screen(),
        label = "checkboxBorder",
    )
    val checkScale by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = VibraMotion.expand(),
        label = "checkboxMark",
    )
    val clickMod =
        if (onCheckedChange != null) {
            Modifier.clickable(role = Role.Checkbox) {
                haptics.tick()
                onCheckedChange(!checked)
            }
        } else {
            Modifier
        }

    Box(
        modifier =
            modifier
                .size(22.dp)
                .clip(shape)
                .background(fillColor)
                .border(1.75.dp, borderColor, shape)
                .then(clickMod),
        contentAlignment = Alignment.Center,
    ) {
        if (checkScale > 0.01f) {
            Icon(
                painter = painterResource(VibraIcons.Check),
                contentDescription = null,
                tint = VibraNoir.OnAccent,
                modifier =
                    Modifier
                        .size(14.dp)
                        .graphicsLayer {
                            scaleX = checkScale
                            scaleY = checkScale
                            alpha = checkScale.coerceIn(0f, 1f)
                        },
            )
        }
    }
}

/** 22 dp Noir glass text input field (Figma TextField 59341:6906). */
@Composable
fun VibraTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    maxLines: Int = if (singleLine) 1 else 4,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val shape = LocalVibraRadii.current.glassCardShape
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val unfocusedStroke = VibraTheme.colors.surfaceStroke
    val stroke by animateColorAsState(
        targetValue = if (focused) Color(0x4DFFFFFF) else unfocusedStroke,
        animationSpec = VibraMotion.screen(),
        label = "fieldStroke",
    )

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = 54.dp)
                .vibraGlassCard(shape = shape, fill = VibraNoir.Surface, stroke = stroke)
                .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (leading != null) leading()
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    style = MaterialTheme.typography.bodyLarge,
                    color = VibraNoir.Secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = singleLine,
                maxLines = maxLines,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = VibraNoir.Accent),
                cursorBrush = SolidColor(VibraNoir.Accent),
                interactionSource = interactionSource,
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (trailing != null) trailing()
    }
}

/** 24 sp Bold section header with optional "See all" trailing action. */
@Composable
fun VibraSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
) {
    val colors = VibraTheme.colors
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            color = colors.accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier =
                Modifier
                    .weight(1f, fill = false)
                    .semantics { heading() },
        )
        if (actionLabel != null && onActionClick != null) {
            Text(
                text = actionLabel,
                style = MaterialTheme.typography.bodySmall,
                color = colors.muted,
                modifier =
                    Modifier
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onActionClick)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}
