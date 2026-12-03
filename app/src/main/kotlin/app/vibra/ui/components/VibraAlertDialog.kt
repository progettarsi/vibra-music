/*
 * Vibra (2026) — adaptive dialog compatibility for inherited application flows.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import app.vibra.ui.theme.VibraNoir

enum class DialogActionStyle {
  Confirm,
  Dismiss,
}

val LocalDialogActionStyle = compositionLocalOf<DialogActionStyle?> { null }
val LocalDialogActionModifier = compositionLocalOf<Modifier> { Modifier }

/** Keeps the engine's slots and callbacks while giving every alert the unified bottom glass sheet. */
@Composable
fun VibraAlertDialog(
  onDismissRequest: () -> Unit,
  confirmButton: @Composable () -> Unit,
  modifier: Modifier = Modifier,
  dismissButton: (@Composable () -> Unit)? = null,
  icon: (@Composable () -> Unit)? = null,
  title: (@Composable () -> Unit)? = null,
  text: (@Composable () -> Unit)? = null,
  shape: Shape = VibraDialogTokens.SectionShape,
  containerColor: Color = VibraNoir.Surface,
  iconContentColor: Color = VibraNoir.Accent,
  titleContentColor: Color = VibraNoir.Accent,
  textContentColor: Color = Color.White.copy(alpha = 0.86f),
  tonalElevation: Dp = 0.dp,
  properties: DialogProperties = DialogProperties(),
) {
  VibraDialog(
    onDismissRequest = onDismissRequest,
    modifier = modifier,
    properties = properties,
    contentPadding = PaddingValues(0.dp),
    groupContent = false,
  ) {
    Column(
      modifier = Modifier.fillMaxWidth(),
      verticalArrangement = Arrangement.spacedBy(VibraDialogTokens.SectionGap),
    ) {
      if (icon != null || title != null) {
        Row(
          modifier = Modifier.fillMaxWidth().vibraDialogParallax(tier = 0).padding(horizontal = 4.dp, vertical = 2.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          icon?.let {
            Box(
              modifier =
                Modifier
                  .size(42.dp)
                  .clip(CircleShape)
                  .background(VibraNoir.BadgeFill, CircleShape)
                  .border(1.dp, VibraNoir.SurfaceStroke, CircleShape),
              contentAlignment = Alignment.Center,
            ) {
              CompositionLocalProvider(LocalContentColor provides iconContentColor) {
                it()
              }
            }
          }
          title?.let {
            Box(Modifier.weight(1f)) {
              CompositionLocalProvider(LocalContentColor provides titleContentColor) {
                ProvideTextStyle(
                  MaterialTheme.typography.titleMedium.copy(
                    fontSize = 18.sp,
                    lineHeight = 23.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = titleContentColor,
                  )
                ) {
                  it()
                }
              }
            }
          }
        }
      }

      if (text != null) {
        Column(
          modifier =
            Modifier
              .weight(1f, fill = false)
              .fillMaxWidth()
              .vibraDialogParallax(tier = 1)
              .vibraGlassSurface(
                shape = shape,
                blurRadius = VibraBlurTokens.SurfaceBlur,
                tint = containerColor,
              )
              .padding(horizontal = 18.dp, vertical = 16.dp),
        ) {
          CompositionLocalProvider(LocalContentColor provides textContentColor) {
            ProvideTextStyle(
              MaterialTheme.typography.bodyLarge.copy(
                fontSize = 15.5.sp,
                lineHeight = 22.sp,
                color = textContentColor,
              )
            ) {
              text()
            }
          }
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth().vibraDialogParallax(tier = 2),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        if (dismissButton != null) {
          Box(Modifier.weight(1f)) {
            CompositionLocalProvider(
              LocalDialogActionStyle provides DialogActionStyle.Dismiss,
              LocalDialogActionModifier provides Modifier.fillMaxWidth(),
            ) {
              dismissButton()
            }
          }
        }
        Box(Modifier.weight(1f)) {
          CompositionLocalProvider(
            LocalDialogActionStyle provides DialogActionStyle.Confirm,
            LocalDialogActionModifier provides Modifier.fillMaxWidth(),
          ) {
            confirmButton()
          }
        }
      }
    }
  }
}

/** Compatibility for custom dialog bodies; platform file/auth/share windows are excluded. */
@Composable
fun VibraWindowDialog(
  onDismissRequest: () -> Unit,
  properties: DialogProperties = DialogProperties(),
  content: @Composable () -> Unit,
) {
  VibraDialog(
    onDismissRequest = onDismissRequest,
    properties = properties,
    contentPadding = PaddingValues(0.dp),
    groupContent = false,
  ) {
    content()
  }
}

/** Custom alert bodies share the unified bottom glass sheet too. */
@Composable
fun VibraBasicAlertDialog(
  onDismissRequest: () -> Unit,
  modifier: Modifier = Modifier,
  properties: DialogProperties = DialogProperties(),
  content: @Composable () -> Unit,
) {
  VibraDialog(
    onDismissRequest = onDismissRequest,
    modifier = modifier,
    properties = properties,
    contentPadding = PaddingValues(0.dp),
    groupContent = false,
  ) {
    content()
  }
}
