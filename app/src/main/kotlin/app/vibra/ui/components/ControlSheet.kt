/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.ui.components

import app.vibra.ui.theme.VibraIcons
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraShapes
import moe.rukamori.archivetune.R

/** Compact Noir title header shared by control panels (Equalizer, Tempo/Pitch, Create/Edit Playlist). */
@Composable
fun ControlSheetHeader(
  title: String,
  subtitle: String,
  icon: Int,
  shape: Shape = VibraShapes.Card,
  trailing: @Composable () -> Unit = {},
) {
  VibraDialogHeader(
    title = title,
    subtitle = subtitle.takeIf { it.isNotBlank() },
    iconRes = icon,
    trailing = trailing,
  )
}

/** A Noir slider row with crisp glass decrement/increment targets. */
@Composable
fun ControlSliderRow(
  value: Float,
  onValueChange: (Float) -> Unit,
  valueRange: ClosedFloatingPointRange<Float>,
  onDecrease: () -> Unit,
  onIncrease: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  steps: Int = 0,
  onValueChangeFinished: (() -> Unit)? = null,
  label: String = "",
  valueLabel: String? = null,
) {
  val haptics = rememberVibraHaptics()
  Row(
    modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    val decEnabled = enabled && value > valueRange.start
    Box(
      modifier =
        Modifier
          .size(38.dp)
          .clip(CircleShape)
          .background(Color.White.copy(alpha = if (decEnabled) 0.08f else 0.03f), CircleShape)
          .border(1.dp, VibraNoir.SurfaceStroke, CircleShape)
          .clickable(enabled = decEnabled, role = Role.Button) {
            haptics.tick()
            onDecrease()
          },
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        painterResource(VibraIcons.MinusCircle),
        stringResource(R.string.vibra_menu_decrease),
        tint = VibraNoir.Accent.copy(alpha = if (decEnabled) 1f else 0.35f),
        modifier = Modifier.size(18.dp),
      )
    }
    ReferenceSlider(
      value = value,
      onValueChange = onValueChange,
      valueRange = valueRange,
      steps = steps,
      enabled = enabled,
      onValueChangeFinished = onValueChangeFinished,
      label = label,
      valueLabel = valueLabel,
      modifier = Modifier.weight(1f),
    )
    val incEnabled = enabled && value < valueRange.endInclusive
    Box(
      modifier =
        Modifier
          .size(38.dp)
          .clip(CircleShape)
          .background(Color.White.copy(alpha = if (incEnabled) 0.08f else 0.03f), CircleShape)
          .border(1.dp, VibraNoir.SurfaceStroke, CircleShape)
          .clickable(enabled = incEnabled, role = Role.Button) {
            haptics.tick()
            onIncrease()
          },
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        painterResource(VibraIcons.Add),
        stringResource(R.string.vibra_menu_increase),
        tint = VibraNoir.Accent.copy(alpha = if (incEnabled) 1f else 0.35f),
        modifier = Modifier.size(18.dp),
      )
    }
  }
}

/** Two joined Noir mode choices (e.g. semitones / multiplier). */
@Composable
fun ControlModeChoice(label: String, selected: Boolean, first: Boolean, onClick: () -> Unit) {
  val haptics = rememberVibraHaptics()
  val shape =
    app.vibra.ui.theme.adaptiveRoundedCornerShape(
      topStart = if (first) 14.dp else 4.dp,
      bottomStart = if (first) 14.dp else 4.dp,
      topEnd = if (first) 4.dp else 14.dp,
      bottomEnd = if (first) 4.dp else 14.dp,
    )
  Box(
    modifier =
      Modifier
        .clip(shape)
        .background(if (selected) VibraNoir.Accent else Color.White.copy(alpha = 0.07f), shape)
        .border(1.dp, if (selected) Color.Transparent else VibraNoir.SurfaceStroke, shape)
        .semantics {
          role = Role.RadioButton
          this.selected = selected
        }
        .clickable {
          haptics.press()
          onClick()
        }
        .padding(horizontal = 12.dp, vertical = 8.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = label,
      fontSize = 13.sp,
      fontWeight = FontWeight.SemiBold,
      color = if (selected) VibraNoir.OnAccent else VibraNoir.Accent,
    )
  }
}
