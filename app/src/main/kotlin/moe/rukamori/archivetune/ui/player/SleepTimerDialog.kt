/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.ui.player

import android.text.format.DateFormat
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selectableGroup
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vibra.ui.components.*
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import java.util.Date
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.R

/** The panel's blocks in reading order; the opening reveals each one on its own. */
enum class SleepTimerBlock {
  Header,
  Readout,
  Slider,
  Presets,
  Actions,
}

private const val SleepTimerMinMinutes = 1
private const val SleepTimerMaxMinutes = 180

/**
 * Inverse-exponential velocity sensitivity for the precision sleep-timer dial:
 * - Slow drags (`< 150 px/s`) give fine 1-minute control (`~0.022–0.03 min/px`).
 * - Fast drags scale exponentially (`up to ~0.48 min/px`) to sweep the full 1–180 min range effortlessly.
 * Dragging the ruler left (`deltaPx < 0`) advances time forward (natural physical dial feel).
 */
internal fun sleepTimerDragDeltaMinutes(deltaPx: Float, speedPxPerSec: Float): Float {
  if (!deltaPx.isFinite() || deltaPx == 0f) return 0f
  val speedNorm = (abs(speedPxPerSec).coerceAtLeast(0f) / 1400f).coerceIn(0f, 1f)
  val minutesPerPx = 0.022f * exp(speedNorm * 3.1f)
  return -deltaPx * minutesPerPx
}

/**
 * Modern Noir sleep timer panel with a wide precision horizontal dial whose sensitivity scales
 * inversely & exponentially with drag velocity (slow = surgical 1-min steps, fast = wide sweep),
 * four concentric quick-preset tiles, and thumb-friendly start / end-of-song pills.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SleepTimerPanel(
  onConfirm: (Int) -> Unit,
  onEndOfSong: () -> Unit,
  modifier: Modifier = Modifier,
  block: (SleepTimerBlock) -> Modifier = { Modifier },
  icon: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(18.dp),
) {
  val scope = rememberCoroutineScope()
  val haptics = rememberVibraHaptics()
  val dialValue = remember { Animatable(30f) }
  var lastTickMinute by remember { mutableIntStateOf(30) }
  var isDragging by remember { mutableStateOf(false) }

  val minutes = dialValue.value.roundToInt().coerceIn(SleepTimerMinMinutes, SleepTimerMaxMinutes)

  fun jumpToPreset(target: Int) {
    val clamped = target.coerceIn(SleepTimerMinMinutes, SleepTimerMaxMinutes)
    haptics.press()
    lastTickMinute = clamped
    scope.launch {
      dialValue.animateTo(clamped.toFloat(), VibraMotion.expandSpec(false))
    }
  }

  val context = LocalContext.current
  var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
  LaunchedEffect(Unit) {
    while (true) {
      delay(15_000)
      now = System.currentTimeMillis()
    }
  }
  val stopsAt =
    remember(now, minutes) {
      DateFormat.getTimeFormat(context).format(Date(now + minutes * 60_000L))
    }
  val largeText = LocalDensity.current.fontScale >= 1.3f
  val badgeShape = VibraDialogTokens.BadgeShape
  val sectionShape = VibraDialogTokens.SectionShape

  Column(
    modifier = modifier.fillMaxWidth().padding(contentPadding),
    verticalArrangement = Arrangement.spacedBy(VibraDialogTokens.SectionGap),
  ) {
    // 1. Header: stopwatch icon badge + title + live stop clock
    Row(
      block(SleepTimerBlock.Header).fillMaxWidth().padding(horizontal = 2.dp, vertical = 2.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Box(
        modifier =
          Modifier
            .size(46.dp)
            .clip(badgeShape)
            .background(VibraNoir.BadgeFill, badgeShape)
            .border(1.dp, VibraNoir.SurfaceStroke, badgeShape),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          painterResource(VibraIcons.Stopwatch),
          null,
          icon.size(22.dp),
          tint = VibraNoir.Accent,
        )
      }
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          stringResource(R.string.sleep_timer),
          fontSize = 18.sp,
          lineHeight = 23.sp,
          fontWeight = FontWeight.SemiBold,
          color = VibraNoir.Accent,
        )
        Text(
          stringResource(R.string.vibra_timer_stops_at, stopsAt),
          style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
          color = VibraNoir.Muted,
        )
      }
    }

    // 2. Wide tactile precision dial surface (scroll left/right with inverse exponential precision)
    VibraDialogSection(
      modifier = block(SleepTimerBlock.Slider),
      shape = sectionShape,
      useRealBlur = LocalVibraModalHost.current != null,
    ) {
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .pointerInput(Unit) {
              var smoothedSpeed = 0f
              var lastUptimeMs = 0L
              var lastHapticMs = 0L
              detectHorizontalDragGestures(
                onDragStart = {
                  isDragging = true
                  smoothedSpeed = 0f
                  lastUptimeMs = 0L
                  lastHapticMs = 0L
                },
                onDragEnd = {
                  isDragging = false
                  scope.launch {
                    val snapped = dialValue.value.roundToInt().coerceIn(SleepTimerMinMinutes, SleepTimerMaxMinutes)
                    dialValue.animateTo(snapped.toFloat(), VibraMotion.pressSpecFallback())
                  }
                },
                onDragCancel = { isDragging = false },
                onHorizontalDrag = { change, dragAmount ->
                  change.consume()
                  val nowMs = change.uptimeMillis
                  val dtSec =
                    if (lastUptimeMs > 0L && nowMs > lastUptimeMs) {
                      ((nowMs - lastUptimeMs) / 1000f).coerceIn(0.004f, 0.1f)
                    } else {
                      0.016f
                    }
                  lastUptimeMs = nowMs
                  val instantSpeed = abs(dragAmount) / dtSec
                  smoothedSpeed = smoothedSpeed * 0.65f + instantSpeed * 0.35f

                  val deltaMin = sleepTimerDragDeltaMinutes(dragAmount, smoothedSpeed)
                  val next =
                    (dialValue.value + deltaMin)
                      .coerceIn(SleepTimerMinMinutes.toFloat(), SleepTimerMaxMinutes.toFloat())
                  val nextInt = next.roundToInt()
                  if (nextInt != lastTickMinute) {
                    val prev = lastTickMinute
                    lastTickMinute = nextInt
                    val lo = minOf(prev, nextInt)
                    val hi = maxOf(prev, nextInt)
                    val crossedTallLine =
                      (lo..hi).any { m ->
                        m != prev &&
                          (m % 15 == 0 || m == SleepTimerMinMinutes || m == SleepTimerMaxMinutes)
                      }
                    val crossedMediumLine =
                      !crossedTallLine && (lo..hi).any { m -> m != prev && m % 5 == 0 }
                    val elapsedHaptic = nowMs - lastHapticMs
                    when {
                      crossedTallLine && elapsedHaptic >= 14L -> {
                        haptics.dialDetent()
                        lastHapticMs = nowMs
                      }
                      crossedMediumLine && elapsedHaptic >= 16L -> {
                        haptics.dialMajorTick()
                        lastHapticMs = nowMs
                      }
                      elapsedHaptic >= 18L -> {
                        haptics.dialTick()
                        lastHapticMs = nowMs
                      }
                    }
                  }
                  scope.launch { dialValue.snapTo(next) }
                },
              )
            }
            .padding(top = 16.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        // Large numeric readout + subtle range / drag cue
        Row(
          modifier = block(SleepTimerBlock.Readout).fillMaxWidth().padding(horizontal = 18.dp),
          verticalAlignment = Alignment.Bottom,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          val hours = minutes / 60
          val remMin = minutes % 60
          Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
          ) {
            if (hours > 0) {
              Text(
                text = "$hours",
                fontSize = 36.sp,
                lineHeight = 38.sp,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = "tnum"),
                color = VibraNoir.Accent,
              )
              Text(
                text = "h",
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                color = VibraNoir.Muted,
                modifier = Modifier.padding(bottom = 5.dp),
              )
              if (remMin > 0) {
                Spacer(Modifier.width(2.dp))
                Text(
                  text = remMin.toString().padStart(2, '0'),
                  fontSize = 36.sp,
                  lineHeight = 38.sp,
                  fontWeight = FontWeight.Bold,
                  style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = "tnum"),
                  color = VibraNoir.Accent,
                )
                Text(
                  text = "min",
                  fontSize = 16.sp,
                  fontWeight = FontWeight.Medium,
                  color = VibraNoir.Muted,
                  modifier = Modifier.padding(bottom = 5.dp),
                )
              }
            } else {
              Text(
                text = "$minutes",
                fontSize = 36.sp,
                lineHeight = 38.sp,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = "tnum"),
                color = VibraNoir.Accent,
              )
              Text(
                text = "min",
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                color = VibraNoir.Muted,
                modifier = Modifier.padding(bottom = 5.dp),
              )
            }
          }

          Text(
            text = stringResource(R.string.vibra_menu_duration),
            style = MaterialTheme.typography.labelMedium,
            color = if (isDragging) VibraNoir.Accent else VibraNoir.Secondary,
            modifier = Modifier.padding(bottom = 6.dp),
          )
        }

        // Precision graduated ruler/arc dial canvas
        PrecisionTimerRuler(
          currentMinutes = dialValue.value,
          isDragging = isDragging,
          modifier = Modifier.fillMaxWidth().height(72.dp),
        )

        // Subtle min / max scale labels
        Row(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = "1 min",
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = VibraNoir.Secondary,
          )
          Text(
            text = "3 h",
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = VibraNoir.Secondary,
          )
        }
      }
    }

    // 3. Four concentric quick-preset tiles (15 / 30 / 45 / 60 min)
    FlowRow(
      block(SleepTimerBlock.Presets).fillMaxWidth().semantics { selectableGroup() },
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
      maxItemsInEachRow = if (largeText) 2 else 4,
    ) {
      listOf(15, 30, 45, 60).forEach { preset ->
        val selected = minutes == preset
        val tileShape = VibraDialogTokens.QuickTileShape
        val textColor by animateColorAsState(
          targetValue = if (selected) VibraNoir.OnAccent else VibraNoir.Accent,
          animationSpec = VibraMotion.screen(),
          label = "timerPresetText",
        )
        val unitColor by animateColorAsState(
          targetValue = if (selected) VibraNoir.OnAccent.copy(alpha = 0.72f) else VibraNoir.Secondary,
          animationSpec = VibraMotion.screen(),
          label = "timerPresetUnit",
        )
        val surfaceMod =
          if (selected) {
            Modifier.clip(tileShape).background(VibraNoir.Accent, tileShape)
          } else if (LocalVibraModalHost.current != null) {
            Modifier.vibraGlassSurface(
              shape = tileShape,
              blurRadius = VibraBlurTokens.SurfaceBlur,
              tint = VibraNoir.Surface,
              strokeColor = VibraNoir.SurfaceStroke,
            )
          } else {
            Modifier.vibraGlassCard(shape = tileShape)
          }

        Column(
          modifier =
            Modifier
              .weight(1f)
              .heightIn(min = 66.dp)
              .then(surfaceMod)
              .semantics {
                role = Role.RadioButton
                this.selected = selected
              }
              .clickable { jumpToPreset(preset) }
              .padding(horizontal = 6.dp, vertical = 12.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.Center,
        ) {
          Text(
            text = preset.toString(),
            style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp, fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.SemiBold,
            color = textColor,
            maxLines = 1,
          )
          Text(
            text = "min",
            style = MaterialTheme.typography.labelSmall,
            color = unitColor,
            maxLines = 1,
          )
        }
      }
    }

    // 4. Bottom actions: End of song + Start timer
    val endOfSong: @Composable (Modifier) -> Unit = { buttonModifier ->
      VibraDialogPillButton(
        onClick = onEndOfSong,
        primary = false,
        modifier = buttonModifier,
      ) {
        Icon(painterResource(VibraIcons.MusicNote), null, Modifier.size(18.dp))
        Text(
          stringResource(R.string.end_of_song),
          textAlign = TextAlign.Center,
          maxLines = 1,
        )
      }
    }
    val start: @Composable (Modifier) -> Unit = { buttonModifier ->
      VibraDialogPillButton(
        onClick = { onConfirm(minutes) },
        primary = true,
        modifier = buttonModifier,
      ) {
        Text(
          stringResource(R.string.vibra_menu_start_timer),
          textAlign = TextAlign.Center,
          maxLines = 1,
        )
      }
    }
    if (largeText) {
      Column(
        block(SleepTimerBlock.Actions).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        start(Modifier.fillMaxWidth())
        endOfSong(Modifier.fillMaxWidth())
      }
    } else {
      Row(
        block(SleepTimerBlock.Actions).fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        endOfSong(Modifier.weight(1f))
        start(Modifier.weight(1f))
      }
    }
  }
}

/**
 * Hardware-light Canvas precision dial: graduated minute ticks arranged along a subtle curved
 * perspective plane that glides smoothly beneath a crisp centered white needle.
 */
@Composable
private fun PrecisionTimerRuler(
  currentMinutes: Float,
  isDragging: Boolean,
  modifier: Modifier = Modifier,
) {
  Canvas(modifier = modifier) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return@Canvas

    val centerX = w * 0.5f
    val baselineY = h * 0.84f
    val pxPerMinute = 11.dp.toPx()
    val halfSpanMinutes = (w * 0.5f / pxPerMinute).toInt() + 2
    val centerInt = floor(currentMinutes).toInt()
    val minTick = (centerInt - halfSpanMinutes).coerceAtLeast(SleepTimerMinMinutes)
    val maxTick = (centerInt + halfSpanMinutes).coerceAtMost(SleepTimerMaxMinutes)

    val thinStroke = 1.2.dp.toPx()
    val mediumStroke = 1.7.dp.toPx()
    val majorStroke = 2.1.dp.toPx()
    val arcDropPx = 12.dp.toPx()

    for (m in minTick..maxTick) {
      val dx = (m - currentMinutes) * pxPerMinute
      val x = centerX + dx
      if (x < -4f || x > w + 4f) continue

      val distNorm = (abs(dx) / (w * 0.5f)).coerceIn(0f, 1f)
      // Smooth cosine curve for both vertical arc lift and edge fade (inspired by Wove / precision dial refs)
      val arcFactor = cos(distNorm * (Math.PI.toFloat() * 0.5f)).coerceIn(0f, 1f)
      val edgeAlpha = (arcFactor * arcFactor).coerceIn(0.08f, 1f)

      val isMajor = m % 15 == 0 || m == SleepTimerMinMinutes
      val isMedium = m % 5 == 0
      val baseHeight =
        when {
          isMajor -> h * 0.54f
          isMedium -> h * 0.37f
          else -> h * 0.22f
        }
      val tickHeight = baseHeight * (0.62f + 0.38f * arcFactor)
      val yBottom = baselineY + (1f - arcFactor) * arcDropPx
      val yTop = (yBottom - tickHeight).coerceAtLeast(4f)

      val tickAlpha =
        when {
          isMajor -> 0.86f * edgeAlpha
          isMedium -> 0.56f * edgeAlpha
          else -> 0.32f * edgeAlpha
        }
      drawLine(
        color = Color.White.copy(alpha = tickAlpha),
        start = Offset(x, yTop),
        end = Offset(x, yBottom),
        strokeWidth =
          when {
            isMajor -> majorStroke
            isMedium -> mediumStroke
            else -> thinStroke
          },
        cap = StrokeCap.Round,
      )
    }

    // Center luminous white indicator needle
    val needleWidth = (if (isDragging) 3.dp else 2.5.dp).toPx()
    val glowWidth = 8.dp.toPx()
    val needleTop = h * 0.08f
    val needleBottom = baselineY + 4.dp.toPx()
    drawLine(
      color = Color.White.copy(alpha = if (isDragging) 0.22f else 0.12f),
      start = Offset(centerX, needleTop),
      end = Offset(centerX, needleBottom),
      strokeWidth = glowWidth,
      cap = StrokeCap.Round,
    )
    drawLine(
      color = VibraNoir.Accent,
      start = Offset(centerX, needleTop),
      end = Offset(centerX, needleBottom),
      strokeWidth = needleWidth,
      cap = StrokeCap.Round,
    )
  }
}

private fun VibraMotion.pressSpecFallback() =
  androidx.compose.animation.core.spring<Float>(dampingRatio = 0.85f, stiffness = 700f)
