/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.theme.VibraTheme
import kotlin.math.abs
import kotlin.math.roundToInt

/** A real vertical gesture target: no rotated layout or inverted touch coordinates. */
@Composable
fun EqualizerBandControl(
  value: Int,
  minimum: Int,
  maximum: Int,
  label: String,
  valueLabel: String,
  enabled: Boolean,
  onValueChange: (Int) -> Unit,
  onFinished: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var draft by remember { mutableFloatStateOf(value.toFloat()) }
  var dragging by remember { mutableStateOf(false) }
  LaunchedEffect(value, dragging) { if (!dragging) draft = value.toFloat() }
  val latestValue by rememberUpdatedState(value)
  val change by rememberUpdatedState(onValueChange)
  val finish by rememberUpdatedState(onFinished)
  val haptics = rememberVibraHaptics()
  val range = minimum.toFloat()..maximum.toFloat()
  val update: (Float) -> Unit = { rawNext ->
    val next = rawNext.coerceIn(range)
    val previousLevel = draft.roundToInt()
    val nextLevel = next.roundToInt()
    draft = next
    if (nextLevel != previousLevel) {
      if ((previousLevel < 0 && nextLevel >= 0) || (previousLevel > 0 && nextLevel <= 0)) {
        haptics.tick()
      }
      change(nextLevel)
    }
  }
  val colors = VibraTheme.colors
  val activeColor = colors.accent
  val trackColor = colors.badgeFill
  val valueTextColor =
    when {
      !enabled -> colors.secondary.copy(alpha = colors.secondary.alpha * 0.65f)
      draft.roundToInt() != 0 -> colors.accent
      else -> colors.muted
    }
  val frequencyTextColor =
    if (enabled) colors.secondary else colors.secondary.copy(alpha = colors.secondary.alpha * 0.6f)
  Column(
    modifier,
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(
      text = valueLabel,
      style = MaterialTheme.typography.labelSmall,
      fontWeight = FontWeight.SemiBold,
      color = valueTextColor,
      fontSize = 12.sp,
      lineHeight = 16.sp,
      maxLines = 1,
    )
    Canvas(
      Modifier.width(48.dp)
        .height(120.dp)
        .semantics {
          contentDescription = "$label Hz"
          stateDescription = "$valueLabel dB"
          progressBarRangeInfo = ProgressBarRangeInfo(draft, range)
          if (!enabled) disabled()
          setProgress {
            if (enabled) {
              update(it)
              finish()
              true
            } else false
          }
        }
        .pointerInput(enabled, minimum, maximum) {
          if (!enabled) return@pointerInput
          awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val startX = down.position.x
            val startY = down.position.y
            val touchSlop = viewConfiguration.touchSlop
            var verticalLocked = false
            var horizontalAborted = false
            var moved = false
            try {
              while (true) {
                val event = awaitPointerEvent()
                val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!pointer.pressed) {
                  if (!moved && !horizontalAborted) {
                    val target =
                      maximum - (pointer.position.y / size.height.coerceAtLeast(1)) * (maximum - minimum)
                    update(target)
                    finish()
                  } else if (verticalLocked) {
                    dragging = false
                    finish()
                  }
                  break
                }
                val totalDx = abs(pointer.position.x - startX)
                val totalDy = abs(pointer.position.y - startY)
                if (!verticalLocked && !horizontalAborted) {
                  if (totalDy >= touchSlop * 0.5f && totalDy >= totalDx) {
                    verticalLocked = true
                    moved = true
                    dragging = true
                    draft = latestValue.toFloat()
                    val target =
                      maximum - (pointer.position.y / size.height.coerceAtLeast(1)) * (maximum - minimum)
                    update(target)
                    pointer.consume()
                  } else if (totalDx > touchSlop && totalDx > totalDy * 1.25f) {
                    horizontalAborted = true
                    break
                  }
                } else if (verticalLocked) {
                  val target =
                    maximum - (pointer.position.y / size.height.coerceAtLeast(1)) * (maximum - minimum)
                  update(target)
                  pointer.consume()
                }
              }
            } finally {
              if (dragging) {
                dragging = false
                finish()
              }
            }
          }
        }
    ) {
      val activeAlpha = if (enabled) 1f else 0.35f
      val inactiveTrack = trackColor.copy(alpha = trackColor.alpha * if (enabled) 1f else 0.6f)
      val width = 14.dp.toPx()
      val x = (size.width - width) / 2f
      val fraction = ((draft - minimum) / (maximum - minimum).coerceAtLeast(1)).coerceIn(0f, 1f)
      val y = size.height * (1f - fraction)
      val gap = 4.dp.toPx()
      if (y > gap)
        drawRoundRect(
          inactiveTrack,
          Offset(x, 0f),
          Size(width, y - gap),
          CornerRadius(width / 2),
        )
      if (y + gap < size.height)
        drawRoundRect(
          activeColor.copy(alpha = activeAlpha),
          Offset(x, y + gap),
          Size(width, size.height - y - gap),
          CornerRadius(width / 2),
        )
      drawRoundRect(
        activeColor.copy(alpha = activeAlpha),
        Offset(
          (size.width - 26.dp.toPx()) / 2,
          (y - 2.dp.toPx()).coerceIn(0f, size.height - 4.dp.toPx()),
        ),
        Size(26.dp.toPx(), 4.dp.toPx()),
        CornerRadius(2.dp.toPx()),
      )
    }
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      fontWeight = FontWeight.Medium,
      color = frequencyTextColor,
      fontSize = 12.sp,
      lineHeight = 16.sp,
      maxLines = 1,
    )
  }
}
