/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package moe.rukamori.archivetune.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vibra.ui.components.*
import app.vibra.ui.theme.VibraNoir
import kotlinx.coroutines.delay
import moe.rukamori.archivetune.R

// Vibra: every engine dialog renders inside the bottom-anchored Noir glass sheet with
// stacked inner glass sections, crisp stroke outlines, and unified pill actions.
@Composable
fun DefaultDialog(
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
  icon: (@Composable () -> Unit)? = null,
  title: (@Composable () -> Unit)? = null,
  buttons: (@Composable RowScope.() -> Unit)? = null,
  horizontalAlignment: Alignment.Horizontal = Alignment.Start,
  contentScrollable: Boolean = false,
  constrainContentHeight: Boolean = false,
  content: @Composable ColumnScope.() -> Unit,
) {
  VibraDialog(
    onDismissRequest = onDismiss,
    modifier = modifier,
    contentPadding = PaddingValues(0.dp),
    groupContent = false,
  ) {
    Column(
      modifier = Modifier.fillMaxWidth(),
      verticalArrangement = Arrangement.spacedBy(VibraDialogTokens.SectionGap),
    ) {
      if (icon != null || title != null) {
        Row(
          modifier = Modifier.fillMaxWidth().vibraDialogParallax(tier = 0).padding(horizontal = 6.dp, vertical = 2.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          if (icon != null) {
            Box(
              modifier =
                Modifier
                  .size(42.dp)
                  .clip(CircleShape)
                  .background(VibraNoir.BadgeFill, CircleShape)
                  .border(1.dp, VibraNoir.SurfaceStroke, CircleShape),
              contentAlignment = Alignment.Center,
            ) {
              CompositionLocalProvider(LocalContentColor provides VibraNoir.Accent) {
                icon()
              }
            }
          }
          if (title != null) {
            CompositionLocalProvider(LocalContentColor provides VibraNoir.Accent) {
              ProvideTextStyle(
                MaterialTheme.typography.titleMedium.copy(
                  fontSize = 19.sp,
                  lineHeight = 24.sp,
                  fontWeight = FontWeight.SemiBold,
                  color = VibraNoir.Accent,
                )
              ) {
                Box(Modifier.weight(1f)) { title() }
              }
            }
          }
        }
      }

      val scrollState = if (contentScrollable) rememberScrollState() else null
      VibraDialogSection(
        modifier =
          (if (contentScrollable || constrainContentHeight) Modifier.weight(1f, fill = false)
            else Modifier)
            .fillMaxWidth()
            .vibraDialogParallax(tier = 1),
      ) {
        Column(
          horizontalAlignment = horizontalAlignment,
          verticalArrangement = Arrangement.spacedBy(12.dp),
          modifier =
            Modifier
              .fillMaxWidth()
              .then(
                if (scrollState != null) {
                  Modifier
                    .vibraScrollEdgeFade(
                      canScrollBackward = scrollState.canScrollBackward,
                      canScrollForward = scrollState.canScrollForward,
                    )
                    .verticalScroll(scrollState)
                } else {
                  Modifier
                }
              )
              .padding(16.dp),
        ) {
          val readableBody = Color.White.copy(alpha = 0.86f)
          CompositionLocalProvider(LocalContentColor provides readableBody) {
            ProvideTextStyle(
              MaterialTheme.typography.bodyLarge.copy(
                fontSize = 15.5.sp,
                lineHeight = 22.sp,
                color = readableBody,
              )
            ) {
              content()
            }
          }
        }
      }

      if (buttons != null) {
        Row(
          modifier = Modifier.fillMaxWidth().vibraDialogParallax(tier = 2),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) buttonRow@{
          CompositionLocalProvider(LocalDialogActionModifier provides Modifier.weight(1f)) {
            this@buttonRow.buttons()
          }
        }
      }
    }
  }
}

@Composable
fun ActionPromptDialog(
  title: String? = null,
  titleBar: @Composable (RowScope.() -> Unit)? = null,
  onDismiss: () -> Unit,
  onConfirm: () -> Unit,
  onReset: (() -> Unit)? = null,
  onCancel: (() -> Unit)? = null,
  content: @Composable ColumnScope.() -> Unit = {},
) {
  VibraDialog(
    onDismissRequest = onDismiss,
    groupContent = false,
    contentPadding = PaddingValues(0.dp),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth(),
      verticalArrangement = Arrangement.spacedBy(VibraDialogTokens.SectionGap),
    ) {
      if (titleBar != null) {
        Row(
          modifier = Modifier.fillMaxWidth().vibraDialogParallax(tier = 0).padding(horizontal = 4.dp, vertical = 2.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          titleBar()
        }
      } else if (title != null) {
        VibraDialogHeader(title = title, modifier = Modifier.vibraDialogParallax(tier = 0))
      }

      VibraDialogSection(
        modifier = Modifier.weight(1f, fill = false).fillMaxWidth().vibraDialogParallax(tier = 1),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
      ) {
        val readableBody = Color.White.copy(alpha = 0.86f)
        CompositionLocalProvider(LocalContentColor provides readableBody) {
          ProvideTextStyle(
            MaterialTheme.typography.bodyLarge.copy(
              fontSize = 15.5.sp,
              lineHeight = 22.sp,
              color = readableBody,
            )
          ) {
            content()
          }
        }
      }

      Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().vibraDialogParallax(tier = 2),
      ) {
        if (onReset != null) {
          VibraDialogButton(onClick = onReset, modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.reset), maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
        }
        if (onCancel != null) {
          VibraDialogButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
            Text(stringResource(android.R.string.cancel), maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
        }
        VibraDialogButton(onClick = onConfirm, primary = true, modifier = Modifier.weight(1f)) {
          Text(stringResource(android.R.string.ok), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
      }
    }
  }
}

@Composable
fun ListDialog(
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
  content: LazyListScope.() -> Unit,
) {
  val listState = rememberLazyListState()
  VibraDialog(
    onDismissRequest = onDismiss,
    modifier = modifier,
    groupContent = false,
    contentPadding = PaddingValues(0.dp),
  ) {
    VibraDialogSection(
      modifier = Modifier.weight(1f, fill = false).fillMaxWidth().vibraDialogParallax(tier = 1),
      contentPadding = PaddingValues(VibraDialogTokens.RowInset),
    ) {
      LazyColumn(
        state = listState,
        modifier =
          Modifier
            .fillMaxWidth()
            .vibraScrollEdgeFade(
              canScrollBackward = listState.canScrollBackward,
              canScrollForward = listState.canScrollForward,
            ),
        content = content,
      )
    }
  }
}

@Composable
fun InfoLabel(text: String) =
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier.padding(horizontal = 8.dp),
  ) {
    Icon(
      painter = painterResource(id = R.drawable.ic_solar_info_circle),
      contentDescription = null,
      tint = VibraNoir.Secondary,
      modifier = Modifier.padding(4.dp).size(18.dp),
    )
    Text(
      text = text,
      style = MaterialTheme.typography.bodySmall,
      color = VibraNoir.Muted,
      modifier = Modifier.padding(horizontal = 4.dp),
    )
  }

@Composable
fun TextFieldDialog(
  modifier: Modifier = Modifier,
  icon: (@Composable () -> Unit)? = null,
  title: (@Composable () -> Unit)? = null,
  initialTextFieldValue: TextFieldValue = TextFieldValue(), // legacy
  textFieldValue: String? = null,
  onTextFieldValueChange: ((String) -> Unit)? = null,
  placeholder: @Composable (() -> Unit)? = null,
  singleLine: Boolean = true,
  autoFocus: Boolean = false,
  enabled: Boolean = true,
  dismissOnDone: Boolean = true,
  maxLines: Int = if (singleLine) 1 else 10,
  keyboardOptions: KeyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
  visualTransformation: VisualTransformation = VisualTransformation.None,
  isInputValid: (String) -> Boolean = { it.isNotEmpty() },
  onDone: (String) -> Unit = {},
  // new multi-field support
  textFields: List<Pair<String, TextFieldValue>>? = null,
  onTextFieldsChange: ((Int, TextFieldValue) -> Unit)? = null,
  onDoneMultiple: ((List<String>) -> Unit)? = null,
  onDismiss: () -> Unit,
  extraContent: (@Composable () -> Unit)? = null,
) {
  val legacyFieldState = remember { mutableStateOf(initialTextFieldValue) }
  val currentLegacyValue = textFieldValue ?: legacyFieldState.value.text

  val focusRequester = remember { FocusRequester() }

  LaunchedEffect(Unit) {
    if (autoFocus) {
      delay(300)
      focusRequester.requestFocus()
    }
  }

  // Single-layer input layout (no redundant nested glass card around the text field)
  VibraDialog(
    onDismissRequest = onDismiss,
    modifier = modifier,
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
          if (icon != null) {
            Box(
              modifier =
                Modifier
                  .size(42.dp)
                  .clip(CircleShape)
                  .background(VibraNoir.BadgeFill, CircleShape)
                  .border(1.dp, VibraNoir.SurfaceStroke, CircleShape),
              contentAlignment = Alignment.Center,
            ) {
              CompositionLocalProvider(LocalContentColor provides VibraNoir.Accent) { icon() }
            }
          }
          if (title != null) {
            CompositionLocalProvider(LocalContentColor provides VibraNoir.Accent) {
              ProvideTextStyle(
                MaterialTheme.typography.titleMedium.copy(
                  fontSize = 18.sp,
                  lineHeight = 23.sp,
                  fontWeight = FontWeight.SemiBold,
                  color = VibraNoir.Accent,
                )
              ) {
                Box(Modifier.weight(1f)) { title() }
              }
            }
          }
        }
      }

      Column(
        modifier =
          Modifier
            .weight(1f, fill = false)
            .fillMaxWidth()
            .vibraDialogParallax(tier = 1)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        if (textFields != null) {
          textFields.forEachIndexed { index, (label, value) ->
            androidx.compose.material3.OutlinedTextField(
              value = value,
              onValueChange = { onTextFieldsChange?.invoke(index, it) },
              placeholder = { Text(label) },
              enabled = enabled,
              singleLine = singleLine,
              maxLines = maxLines,
              shape = VibraDialogTokens.SectionShape,
              colors = vibraOutlinedTextFieldColors(),
              keyboardOptions = keyboardOptions,
              visualTransformation = visualTransformation,
              keyboardActions =
                KeyboardActions(
                  onDone = {
                    val areFieldsValid = textFields.all { isInputValid(it.second.text) }
                    if (enabled && areFieldsValid && onDoneMultiple != null) {
                      onDoneMultiple(textFields.map { it.second.text })
                      if (dismissOnDone) {
                        onDismiss()
                      }
                    }
                  }
                ),
              modifier =
                Modifier.fillMaxWidth()
                  .then(if (index == 0) Modifier.focusRequester(focusRequester) else Modifier),
            )
          }
        } else {
          androidx.compose.material3.OutlinedTextField(
            value = currentLegacyValue,
            onValueChange = { value ->
              if (onTextFieldValueChange != null) {
                onTextFieldValueChange(value)
              } else {
                legacyFieldState.value = TextFieldValue(value)
              }
            },
            placeholder = placeholder,
            enabled = enabled,
            singleLine = singleLine,
            maxLines = maxLines,
            shape = VibraDialogTokens.SectionShape,
            colors = vibraOutlinedTextFieldColors(),
            keyboardOptions = keyboardOptions,
            visualTransformation = visualTransformation,
            keyboardActions =
              KeyboardActions(
                onDone = {
                  if (enabled && isInputValid(currentLegacyValue)) {
                    onDone(currentLegacyValue)
                    if (dismissOnDone) {
                      onDismiss()
                    }
                  }
                }
              ),
            modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
          )
        }

        extraContent?.invoke()
      }

      val isValid =
        textFields?.all { isInputValid(it.second.text) } ?: isInputValid(currentLegacyValue)
      VibraDialogFooter(
        primaryLabel = stringResource(android.R.string.ok),
        modifier = Modifier.vibraDialogParallax(tier = 2),
        onPrimaryClick = {
          if (textFields != null && onDoneMultiple != null) {
            onDoneMultiple(textFields.map { it.second.text })
          } else {
            onDone(currentLegacyValue)
          }
          if (dismissOnDone) {
            onDismiss()
          }
        },
        primaryEnabled = enabled && isValid,
        secondaryLabel = stringResource(android.R.string.cancel),
        onSecondaryClick = onDismiss,
      )
    }
  }
}

@Composable
fun EditPlaylistDialog(
  initialName: String,
  onDismiss: () -> Unit,
  onSave: (name: String) -> Unit,
  playlistId: String? = null,
  initialCoverUri: String? = null,
  onChangeCover: (() -> Unit)? = null,
  onRemoveCover: (() -> Unit)? = null,
) {
  val (savedStyle, setSavedStyle) =
    moe.rukamori.archivetune.utils.rememberPreference(
      app.vibra.ui.components.playlistCoverStyleKey(playlistId.orEmpty()),
      app.vibra.ui.components.PlaylistCoverStyle.Rounded.name,
    )
  var selectedStyle by rememberSaveable(playlistId) { mutableStateOf(savedStyle) }
  val saveStyle = { if (playlistId != null) setSavedStyle(selectedStyle) }
  val keyboardController = LocalSoftwareKeyboardController.current

  var nameField by
    rememberSaveable(stateSaver = TextFieldValue.Saver) {
      mutableStateOf(TextFieldValue(initialName, TextRange(initialName.length)))
    }

  val canSave by remember { derivedStateOf { nameField.text.isNotBlank() } }

  VibraDialog(
    onDismissRequest = onDismiss,
    groupContent = false,
    contentPadding = PaddingValues(0.dp),
  ) {
    Column(
      Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      if (playlistId != null || onChangeCover != null || onRemoveCover != null) {
        PlaylistCoverHeroEditor(
          coverUri = initialCoverUri,
          selectedStyle = parsePlaylistCoverStyle(selectedStyle),
          onStyleChange = { selectedStyle = it.name },
          onPickCover = onChangeCover,
          onRemoveCover = onRemoveCover,
          modifier = Modifier.padding(top = 6.dp),
        )
      } else {
        ControlSheetHeader(
          stringResource(R.string.edit_playlist),
          initialName,
          R.drawable.ic_solar_pen,
        )
      }

      val nameLabel = stringResource(R.string.playlist_name)
      androidx.compose.material3.OutlinedTextField(
        value = nameField,
        onValueChange = { nameField = it },
        singleLine = true,
        placeholder = { Text(nameLabel) },
        shape = VibraDialogTokens.SectionShape,
        colors = vibraOutlinedTextFieldColors(),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions =
          KeyboardActions(
            onDone = {
              if (!canSave) return@KeyboardActions
              keyboardController?.hide()
              saveStyle()
              onSave(nameField.text.trim())
              onDismiss()
            }
          ),
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = nameLabel },
      )

      VibraDialogFooter(
        primaryLabel = stringResource(R.string.save),
        onPrimaryClick = {
          keyboardController?.hide()
          saveStyle()
          onSave(nameField.text.trim())
          onDismiss()
        },
        primaryEnabled = canSave,
        secondaryLabel = stringResource(android.R.string.cancel),
        onSecondaryClick = onDismiss,
      )
    }
  }
}
