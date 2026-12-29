/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.tuner

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlinx.coroutines.delay

private val TunerPanelBg = Color(0xD9101216)
private val TunerPillBg = Color(0xCC12141A)
private val TunerBorder = Color(0x38FFFFFF)
private val TunerAccent = Color(0xFF7CE8A8)
private val TunerWarn = Color(0xFFFFB454)
private val TunerTextPrimary = Color(0xFFF4F6FA)
private val TunerTextMuted = Color(0xFFA8B0BD)
private val TunerChipBg = Color(0x22FFFFFF)
private val TunerChipActiveBg = Color(0x407CE8A8)

/**
 * Live floating tuning overlay (compiled strictly in `debug` and `uiFast` builds).
 * - Collapsed: discrete draggable pill anchored in the top-end corner.
 * - Expanded: compact semi-transparent panel with AGSL / Blur / Spring / Layout tabs,
 *   precise numeric readouts, Spring Replay, section/global Reset, instant Bypass, and
 *   Kotlin snippet export to clipboard.
 */
@Composable
fun UiTunerOverlay(
    state: UiTunerState,
    modifier: Modifier = Modifier,
    initiallyExpanded: Boolean = false,
) {
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    var activeSection by remember { mutableStateOf(UiTunerSection.AGSL) }
    var copiedFeedback by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val density = LocalDensity.current

    LaunchedEffect(copiedFeedback) {
        if (copiedFeedback) {
            delay(1500L)
            copiedFeedback = false
        }
    }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize().statusBarsPadding(),
    ) {
        val maxW = with(density) { maxWidth.toPx() }
        val maxH = with(density) { maxHeight.toPx() }
        var pillOffsetX by remember { mutableFloatStateOf(0f) }
        var pillOffsetY by remember { mutableFloatStateOf(0f) }

        if (!expanded) {
            val pillLimitX = (maxW - with(density) { 108.dp.toPx() }).coerceAtLeast(0f)
            val pillLimitY = (maxH - with(density) { 64.dp.toPx() }).coerceAtLeast(0f)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 56.dp, end = 12.dp)
                        .graphicsLayer {
                            translationX = pillOffsetX.coerceIn(-pillLimitX, 0f)
                            translationY = pillOffsetY.coerceIn(0f, pillLimitY)
                        }.clip(CircleShape)
                        .background(TunerPillBg)
                        .border(1.dp, TunerBorder, CircleShape)
                        .pointerInput(pillLimitX, pillLimitY) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                pillOffsetX = (pillOffsetX + dragAmount.x).coerceIn(-pillLimitX, 0f)
                                pillOffsetY = (pillOffsetY + dragAmount.y).coerceIn(0f, pillLimitY)
                            }
                        }.clickable { expanded = true }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
            ) {
                Box(
                    modifier =
                        Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    state.bypass -> TunerWarn
                                    state.hasAnyModification -> TunerAccent
                                    else -> TunerTextMuted
                                },
                            ),
                )
                Text(
                    text = if (state.bypass) "BYPASS" else "TUNER",
                    color = TunerTextPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                )
            }
        } else {
            Column(
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 10.dp, vertical = 12.dp)
                        .widthIn(max = 420.dp)
                        .fillMaxWidth()
                        .heightIn(max = maxHeight * 0.56f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(TunerPanelBg)
                        .border(1.dp, TunerBorder, RoundedCornerShape(16.dp))
                        .padding(10.dp),
            ) {
                // Header row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = state.title,
                        color = TunerTextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TunerActionChip(
                            label = if (state.bypass) "Bypass ON" else "Bypass",
                            active = state.bypass,
                            activeColor = TunerWarn.copy(alpha = 0.35f),
                            onClick = { state.bypass = !state.bypass },
                        )
                        TunerActionChip(
                            label = if (copiedFeedback) "Copiato" else "Copia Kotlin",
                            active = copiedFeedback,
                            onClick = {
                                copyToClipboard(context, state.title, state.exportKotlinSnippet())
                                copiedFeedback = true
                            },
                        )
                        TunerActionChip(
                            label = "×",
                            active = false,
                            onClick = { expanded = false },
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))

                // Tabs + Reset controls
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        UiTunerSection.entries.forEach { section ->
                            TunerActionChip(
                                label = section.title,
                                active = activeSection == section,
                                onClick = { activeSection = section },
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TunerActionChip(
                            label = "Reset",
                            active = false,
                            onClick = { state.resetSection(activeSection) },
                        )
                        TunerActionChip(
                            label = "All",
                            active = false,
                            onClick = { state.resetAll() },
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))

                // Scrollable controls body
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    when (activeSection) {
                        UiTunerSection.AGSL -> AgslSection(state)
                        UiTunerSection.BLUR -> BlurSection(state)
                        UiTunerSection.SPRING -> SpringSection(state)
                        UiTunerSection.LAYOUT -> LayoutSection(state)
                    }
                }
            }
        }
    }
}

@Composable
private fun AgslSection(state: UiTunerState) {
    if (state.shaderFloats.isEmpty() && state.shaderVec2s.isEmpty() && state.shaderColors.isEmpty()) {
        EmptySectionHint("Nessun uniform AGSL registrato")
        return
    }
    state.shaderFloats.forEach { p ->
        TunerSliderRow(
            label = p.label,
            valueText = String.format(Locale.US, "%.3f", p.effective(state.bypass)),
            value = p.value,
            range = p.range,
            enabled = !state.bypass,
            onValueChange = { p.setSnapped(it) },
        )
    }
    state.shaderVec2s.forEach { p ->
        TunerSliderRow(
            label = "${p.label}.x",
            valueText = String.format(Locale.US, "%.3f", p.effectiveX(state.bypass)),
            value = p.x,
            range = p.xRange,
            enabled = !state.bypass,
            onValueChange = { p.x = it },
        )
        TunerSliderRow(
            label = "${p.label}.y",
            valueText = String.format(Locale.US, "%.3f", p.effectiveY(state.bypass)),
            value = p.y,
            range = p.yRange,
            enabled = !state.bypass,
            onValueChange = { p.y = it },
        )
    }
    state.shaderColors.forEach { p ->
        ColorParamEditor(
            label = p.label,
            color = p.color,
            includeAlpha = p.includeAlpha,
            enabled = !state.bypass,
            onColorChange = { p.color = it },
        )
    }
}

@Composable
private fun BlurSection(state: UiTunerState) {
    if (state.blurPresets.isEmpty()) {
        EmptySectionHint("Nessun preset Blur registrato")
        return
    }
    state.blurPresets.forEach { preset ->
        Text(
            text = preset.name,
            color = TunerAccent,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
        )
        TunerSliderRow(
            label = "radius",
            valueText = String.format(Locale.US, "%.1f dp", preset.effectiveRadiusDp(state.bypass).value),
            value = preset.radiusDp.value,
            range = preset.radiusRange,
            enabled = !state.bypass,
            onValueChange = { preset.radiusDp = it.dp },
        )
        TunerSliderRow(
            label = "alpha",
            valueText = String.format(Locale.US, "%.3f", preset.effectiveAlpha(state.bypass)),
            value = preset.alpha,
            range = 0f..1f,
            enabled = !state.bypass,
            onValueChange = { preset.alpha = it },
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "tile",
                color = TunerTextMuted,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.width(34.dp),
            )
            BlurTileMode.entries.forEach { mode ->
                TunerActionChip(
                    label = mode.label,
                    active = preset.tileMode == mode,
                    onClick = { if (!state.bypass) preset.tileMode = mode },
                )
            }
        }
        ColorParamEditor(
            label = "${preset.name} tint",
            color = preset.tintColor,
            includeAlpha = true,
            enabled = !state.bypass,
            onColorChange = { preset.tintColor = it },
        )
    }
}

@Composable
private fun SpringSection(state: UiTunerState) {
    if (state.springParams.isEmpty()) {
        EmptySectionHint("Nessun parametro Spring registrato")
        return
    }
    state.springParams.forEach { s ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = s.name,
                color = TunerAccent,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace,
            )
            if (s.onReplay != null) {
                TunerActionChip(
                    label = "Replay",
                    active = true,
                    onClick = { s.replay() },
                )
            }
        }
        TunerSliderRow(
            label = "dampingRatio",
            valueText = String.format(Locale.US, "%.3f", s.effectiveDampingRatio(state.bypass)),
            value = s.dampingRatio,
            range = SpringParam.DampingRange,
            enabled = !state.bypass,
            onValueChange = { s.dampingRatio = it },
        )
        TunerSliderRow(
            label = "stiffness",
            valueText = String.format(Locale.US, "%.0f", s.effectiveStiffness(state.bypass)),
            value = s.stiffness,
            range = SpringParam.StiffnessRange,
            enabled = !state.bypass,
            onValueChange = { s.stiffness = it },
        )
    }
}

@Composable
private fun LayoutSection(state: UiTunerState) {
    if (state.floatParams.isEmpty() && state.dpParams.isEmpty() && state.intParams.isEmpty() && state.boolParams.isEmpty()) {
        EmptySectionHint("Nessun parametro Layout registrato")
        return
    }
    state.dpParams.forEach { p ->
        TunerSliderRow(
            label = p.name,
            valueText = String.format(Locale.US, "%.1f dp", p.effective(state.bypass).value),
            value = p.value.value,
            range = p.range,
            enabled = !state.bypass,
            onValueChange = { p.value = it.dp },
        )
    }
    state.floatParams.forEach { p ->
        TunerSliderRow(
            label = p.name,
            valueText = String.format(Locale.US, "%.3f", p.effective(state.bypass)),
            value = p.value,
            range = p.range,
            enabled = !state.bypass,
            onValueChange = { p.setSnapped(it) },
        )
    }
    state.intParams.forEach { p ->
        TunerSliderRow(
            label = p.name,
            valueText = p.effective(state.bypass).toString(),
            value = p.value.toFloat(),
            range = p.range.first.toFloat()..p.range.last.toFloat(),
            enabled = !state.bypass,
            onValueChange = { p.value = it.toInt().coerceIn(p.range.first, p.range.last) },
        )
    }
    state.boolParams.forEach { p ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = p.name,
                color = TunerTextPrimary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
            )
            Switch(
                checked = p.effective(state.bypass),
                onCheckedChange = { if (!state.bypass) p.value = it },
                enabled = !state.bypass,
                colors =
                    SwitchDefaults.colors(
                        checkedThumbColor = Color(0xFF0E1115),
                        checkedTrackColor = TunerAccent,
                    ),
            )
        }
    }
}

@Composable
private fun ColorParamEditor(
    label: String,
    color: Color,
    includeAlpha: Boolean,
    enabled: Boolean,
    onColorChange: (Color) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                color = TunerTextPrimary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
            )
            Box(
                modifier =
                    Modifier
                        .size(width = 28.dp, height = 14.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(color)
                        .border(1.dp, TunerBorder, RoundedCornerShape(4.dp)),
            )
        }
        TunerSliderRow(
            label = "R",
            valueText = String.format(Locale.US, "%.2f", color.red),
            value = color.red,
            range = 0f..1f,
            enabled = enabled,
            onValueChange = { onColorChange(color.copy(red = it)) },
        )
        TunerSliderRow(
            label = "G",
            valueText = String.format(Locale.US, "%.2f", color.green),
            value = color.green,
            range = 0f..1f,
            enabled = enabled,
            onValueChange = { onColorChange(color.copy(green = it)) },
        )
        TunerSliderRow(
            label = "B",
            valueText = String.format(Locale.US, "%.2f", color.blue),
            value = color.blue,
            range = 0f..1f,
            enabled = enabled,
            onValueChange = { onColorChange(color.copy(blue = it)) },
        )
        if (includeAlpha) {
            TunerSliderRow(
                label = "A",
                valueText = String.format(Locale.US, "%.2f", color.alpha),
                value = color.alpha,
                range = 0f..1f,
                enabled = enabled,
                onValueChange = { onColorChange(color.copy(alpha = it)) },
            )
        }
    }
}

@Composable
private fun TunerSliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    onValueChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                color = TunerTextPrimary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
            )
            Text(
                text = valueText,
                color = TunerAccent,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
            )
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().height(26.dp),
            colors =
                SliderDefaults.colors(
                    thumbColor = TunerAccent,
                    activeTrackColor = TunerAccent,
                    inactiveTrackColor = TunerChipBg,
                ),
        )
    }
}

@Composable
private fun TunerActionChip(
    label: String,
    active: Boolean,
    activeColor: Color = TunerChipActiveBg,
    onClick: () -> Unit,
) {
    Text(
        text = label,
        color = TunerTextPrimary,
        fontSize = 10.sp,
        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
        fontFamily = FontFamily.Monospace,
        modifier =
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(if (active) activeColor else TunerChipBg)
                .border(1.dp, if (active) TunerAccent.copy(alpha = 0.6f) else Color.Transparent, RoundedCornerShape(8.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 7.dp, vertical = 4.dp),
    )
}

@Composable
private fun EmptySectionHint(text: String) {
    Text(
        text = text,
        color = TunerTextMuted,
        fontSize = 11.sp,
        fontFamily = FontFamily.Monospace,
        modifier = Modifier.padding(vertical = 8.dp),
    )
}

private fun copyToClipboard(
    context: Context,
    label: String,
    text: String,
) {
    val cm = context.getSystemService(ClipboardManager::class.java) ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}
